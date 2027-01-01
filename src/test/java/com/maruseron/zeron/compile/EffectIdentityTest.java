package com.maruseron.zeron.compile;

import com.maruseron.zeron.CompiledStandardLibraryFixture;
import com.maruseron.zeron.analize.ResolutionService;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.ast.StandardLibrary;
import com.maruseron.zeron.domain.ZeronLibraryIndex;
import com.maruseron.zeron.scan.Scanner;

import org.junit.Test;

import java.io.DataOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class EffectIdentityTest {
    @Test
    public void handlerCasesMatchExactIdentityAndTheExplicitTopEffect() throws Exception {
        final var packageName = "effectIdentity" + suffix();
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-effect-identity-");
        final var unit = parse("Main.zn", """
                package %s;
                public effect Parent {
                    public property name: String;
                }
                public effect Child {
                    public property name: String;
                    public property code: Int;
                }
                fn handleChild(): Int = handle (perform Child.new("child", 3)) with {
                    case Child as child -> child.code;
                };
                fn catchAll(): String = handle (perform Child.new("child", 3)) with {
                    case Effect -> "caught";
                };
                """.formatted(packageName));
        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(unit), packageName + ".Main", packageName, List.of(), true, List.of(), output);
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
                final var main = loader.loadClass(packageName + ".Main");
                assertEquals(3, main.getMethod("handleChild").invoke(null));
                assertEquals("caught", main.getMethod("catchAll").invoke(null));
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void parentCaseNoLongerCoversAFormerChild() {
        assertDiagnostic("""
                effect Parent { property name: String; }
                effect Child { property name: String; }
                fn partial(): Int = handle (perform Child.new("child")) with {
                    case Parent -> 1;
                };
                """, "Undeclared raised effects");
    }

    @Test
    public void underIsRejectedWithAMigrationDiagnostic() {
        assertParseDiagnostic("""
                effect Parent {}
                effect Child under Parent {}
                """, "exact identity");
        assertParseDiagnostic("""
                class Ordinary {}
                effect NotAnEffect under Ordinary {}
                """, "exact identity");
    }

    private static void assertParseDiagnostic(final String source, final String expectedMessage) {
        final var result = Parser.of(Scanner.from(source, "Diagnostic.zn").scanWithDiagnostics())
                .parseCompilationUnitWithDiagnostics("Diagnostic.zn");
        assertTrue(
                "Expected a parse diagnostic containing: " + expectedMessage + " but got " + result.diagnostics(),
                result.diagnostics().stream()
                        .anyMatch(diagnostic -> diagnostic.message().contains(expectedMessage)));
    }

    @Test
    public void effectRowAliasesExpandToExactEffects() throws Exception {
        final var packageName = "effectAlias" + suffix();
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-effect-alias-");
        final var unit = parse("Main.zn", """
                package %s;
                public effect FileNotFound {
                    public property path: String;
                }
                public effect PermissionDenied {
                    public property path: String;
                }
                public effect alias FileErrors = { FileNotFound, PermissionDenied };
                public effect alias Repeated = { FileNotFound, FileNotFound };
                public effect alias Everything = { FileNotFound, Effect };
                public fn read(): String performs FileErrors = perform FileNotFound.new("/missing");
                fn once(): String performs Repeated = perform FileNotFound.new("/once");
                fn handleBoth(): String = handle (read()) with {
                    case FileNotFound as failure -> failure.path;
                    case PermissionDenied as failure -> failure.path;
                };
                fn handleEverything(): String = handle (read()) with {
                    case Effect -> "everything";
                };
                fn accepts(callback: () -> String performs FileErrors): String performs FileErrors {
                    return callback();
                }
                """.formatted(packageName));
        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(unit), packageName + ".Main", packageName, List.of(), true, List.of(), output);
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
                final var main = loader.loadClass(packageName + ".Main");
                assertEquals("/missing", main.getMethod("handleBoth").invoke(null));
                assertEquals("everything", main.getMethod("handleEverything").invoke(null));
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void aliasExpansionIsExactAndPartialCoverageIsRejected() {
        assertDiagnostic("""
                effect FileNotFound {}
                effect PermissionDenied {}
                effect alias FileErrors = { FileNotFound, PermissionDenied };
                fn read(): String performs FileErrors = perform FileNotFound.new();
                fn narrow(): String performs FileNotFound = read();
                """, "PermissionDenied");
        assertDiagnostic("""
                effect FileNotFound {}
                effect PermissionDenied {}
                effect alias FileErrors = { FileNotFound, PermissionDenied };
                fn read(): String performs FileErrors = perform FileNotFound.new();
                fn partial(): String = handle (read()) with {
                    case FileNotFound -> "/missing";
                };
                """, "Undeclared raised effects");
    }

    @Test
    public void invalidAliasDeclarationsAreRejected() {
        assertDiagnostic("""
                effect First {}
                effect Second {}
                effect alias A = { B };
                effect alias B = { A };
                """, "Effect-row alias cycle");
        assertDiagnostic("""
                effect alias FileErrors = { Missing };
                """, "is not a declared effect type");
        assertDiagnostic("""
                effect FileNotFound {}
                effect alias FileErrors = { FileNotFound };
                fn misuse(value: FileErrors): Int = 1;
                """, "effect-row alias");
        assertDiagnostic("""
                effect FileNotFound {}
                effect alias FileErrors = { FileNotFound };
                fn misuse(): Int = handle (perform FileNotFound.new()) with {
                    case FileErrors -> 1;
                };
                """, "cannot be handler cases");
    }

    @Test
    public void publicAliasesAreExportedAndImportedThroughTheLibraryIndex() throws Exception {
        final var suffix = suffix();
        final var libraryPackage = "aliasLibrary" + suffix;
        final var appPackage = "aliasClient" + suffix;
        final var libraryOutput = Files.createTempDirectory(Path.of("target"), "zeron-alias-library-");
        final var appOutput = Files.createTempDirectory(Path.of("target"), "zeron-alias-client-");
        final var library = parse("Library.zn", """
                package %s;
                public effect FileNotFound {}
                public effect PermissionDenied {}
                public effect alias FileErrors = { FileNotFound, PermissionDenied };
                public fn fail(): String performs FileErrors = perform FileNotFound.new();
                """.formatted(libraryPackage));
        try {
            final var libraryCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(library),
                    libraryPackage + ".Library",
                    libraryPackage,
                    List.of(),
                    true,
                    List.of(),
                    libraryOutput);
            libraryCompiler.resolve();
            libraryCompiler.compile();

            final var index = ZeronLibraryIndex.readFromDirectory(libraryOutput);
            final var exported = index.declarations().stream()
                    .filter(ZeronLibraryIndex.EffectAliasExport.class::isInstance)
                    .map(ZeronLibraryIndex.EffectAliasExport.class::cast)
                    .findFirst()
                    .orElseThrow();
            assertEquals(libraryPackage + ".FileErrors", exported.qualifiedName());
            assertEquals(2, exported.expansion().size());

            final var app = parse("Main.zn", """
                    package %s;
                    import %s.FileErrors;
                    import %s.FileNotFound;
                    import %s.PermissionDenied;
                    import %s.fail;
                    fn handled(): String performs FileErrors = handle (fail()) with {
                        case FileNotFound -> "missing";
                        case PermissionDenied -> "denied";
                    };
                    """.formatted(
                            appPackage, libraryPackage, libraryPackage, libraryPackage, libraryPackage));
            final var appCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(app), appPackage + ".Main", appPackage, List.of(index), true, List.of(), appOutput);
            appCompiler.resolve();
            appCompiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {
                        appOutput.toUri().toURL(), libraryOutput.toUri().toURL()
                    },
                    getClass().getClassLoader())) {
                final var main = loader.loadClass(appPackage + ".Main");
                assertEquals("missing", main.getMethod("handled").invoke(null));
            }
        } finally {
            deleteTree(libraryOutput);
            deleteTree(appOutput);
        }
    }

    @Test
    public void ancestryBearingIndexSchemasAreRejected() throws Exception {
        final var path = Files.createTempFile(Path.of("target"), "zeron-index-v20-", ".bin");
        try {
            try (final var output = new DataOutputStream(Files.newOutputStream(path))) {
                output.writeInt(0x5A415049);
                output.writeInt(20);
                output.writeInt(StandardLibrary.API_VERSION);
                output.writeInt(0);
            }
            var rejected = false;
            try {
                ZeronLibraryIndex.readFrom(path);
            } catch (final java.io.IOException exception) {
                rejected = true;
                assertTrue(exception.getMessage().contains("Unsupported Zeron library index version"));
            }
            assertTrue("A schema-20 index must be rejected, not partially read.", rejected);
        } finally {
            Files.deleteIfExists(path);
        }
    }

    private static void assertDiagnostic(final String source, final String expectedMessage) {
        final var unit = parse("Diagnostic.zn", source);
        final var errors = new ResolutionService()
                .resolveUnitsWithDiagnostics(List.of(unit))
                .errors();
        assertTrue(
                "Expected a diagnostic containing: " + expectedMessage + " but got " + errors,
                errors.stream().anyMatch(error -> error.message().contains(expectedMessage)));
    }

    private static String suffix() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private static CompilationUnit parse(final String sourcePath, final String source) {
        return Parser.of(Scanner.from(source, sourcePath).scanTokens()).parseCompilationUnit(sourcePath);
    }

    private static void deleteTree(final Path path) throws Exception {
        if (!Files.exists(path)) return;
        try (final var paths = Files.walk(path)) {
            for (final var item : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(item);
            }
        }
    }
}
