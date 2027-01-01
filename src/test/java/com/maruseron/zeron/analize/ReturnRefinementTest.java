package com.maruseron.zeron.analize;

import com.maruseron.zeron.CompiledStandardLibraryFixture;
import com.maruseron.zeron.ast.ParseResult;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.compile.ZeronLibraryIndexBuilder;
import com.maruseron.zeron.domain.ZeronLibraryIndex;
import com.maruseron.zeron.scan.Scanner;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public final class ReturnRefinementTest {
    @Test
    public void resolvesReturnRefinementsAcrossEligibleForms() {
        resolves("""
                fn abs(value: Int): Int where it >= 0 =
                    if (value < 0) then -value else value;
                """);
        resolves("""
                predicate fn isNonNegative(value: Int) = value >= 0;
                fn fromParam(value: Int where isNonNegative(value)): Int where it >= 0 {
                    return value;
                }
                """);
        resolves("""
                fn clamp(value: Int, low: Int, high: Int where low <= high): Int where low <= it and it <= high {
                    if (value < low) {
                        return low;
                    }
                    if (value > high) {
                        return high;
                    }
                    return value;
                }
                """);
        resolves("""
                fn parameterOnly(value: Int where value >= 0): Int where value >= 0 = value;
                fn arrayLength(items: Array<Int>): Int where it == items.length = items.length;
                fn identityArray(items: Array<Int>): Array<Int> where it.length == items.length = items;
                fn shadowed(it: Int): Int where it >= 0 = 0;
                """);
        resolves("""
                fn nonNegative(value: Int): Int where it >= 0 =
                    if (value < 0) then 0 else value;

                fn relayed(value: Int): Int where it >= 0 {
                    let result = nonNegative(value);
                    return result;
                }

                fn atLeast(value: Int): Int where it >= value =
                    if (value < 0) then 0 else value;

                fn relayedConstant(): Int where it >= 0 {
                    let result = atLeast(0);
                    return result;
                }

                fn recursive(n: Int): Int where it >= 0 {
                    if (n <= 0) {
                        return 0;
                    }
                    return recursive(n - 1);
                }

                fn mutuallyFirst(n: Int): Int where it >= 0 {
                    if (n <= 0) {
                        return 0;
                    }
                    return mutuallySecond(n - 1);
                }

                fn mutuallySecond(n: Int): Int where it >= 0 {
                    if (n <= 0) {
                        return 0;
                    }
                    return mutuallyFirst(n - 1);
                }

                fn increment(value: Int where 0 <= value and value <= 10): Int where it >= 1 =
                    value + 1;
                """);
        resolves("""
                class Box {
                    public constructor new;
                    public nonNegative(value: Int): Int where it >= 0 =
                        if (value < 0) then 0 else value;
                    public static fn zero(): Int where it == 0 = 0;
                }
                """);
    }

    @Test
    public void reportsReturnRefinementDiagnostics() {
        assertCode("ZR2062", """
                fn bad(value: Int): Int where it >= 0 = value;
                """);
        assertCode("ZR2063", """
                fn bad(): Int where it > 0 = 0;
                """);
        assertCode("ZR2064", """
                fn bad(value: Int) where it == value = value;
                """);
        assertCode("ZR2064", """
                predicate fn bad(value: Int): Boolean where it = value > 0;
                """);
        assertCode("ZR2064", """
                contract Bad {
                    value(): Int where it >= 0;
                }
                """);
        assertCode("ZR2064", """
                external fn bad(value: Int): Int where it >= 0;
                """);
        assertCode("ZR2064", """
                class Box {
                    public constructor new;
                    public constructor named(value: Int) where it >= 0 = Box.new();
                }
                """);
        assertCode("ZR2064", """
                extension Int {
                    public fn bad(): Int where it >= 0 = this;
                }
                """);
        assertCode("ZR2065", """
                fn helper(value: Int): Boolean = value >= 0;
                fn bad(value: Int): Int where helper(value) = value;
                """);
        assertCode("ZR2066", """
                fn bad(items: Array<Int>, index: Int): Int where items[index] == it =
                    items[index];
                """);
        assertCode("ZR2066", """
                public newtype Positive = Int where value > 0;
                fn bad(value: Positive): Positive where it > 0 = value;
                """);
        assertCode("ZR2067", """
                class Box {
                    public constructor new;
                    public bad(): Int where this != 0 = 0;
                }
                """);
        assertCode("ZR2062", """
                fn like(value: Int): Int where it == value - value = 0;
                fn guarded(): Int where it >= 0 {
                    let mut mutable = 5;
                    let result = like(mutable);
                    return result;
                }
                """);
    }

    @Test
    public void exportsImportsAndReconstructsReturnRefinements() {
        final var parsed = parse("""
                package refinements;
                public fn nonNegative(value: Int): Int where it >= 0 =
                    if (value < 0) then 0 else value;
                public class Box {
                    public constructor new;
                    public nonNegative(value: Int): Int where it >= 0 =
                        if (value < 0) then 0 else value;
                }
                """);
        assertTrue(parsed.diagnostics().toString(), parsed.diagnostics().isEmpty());
        final var unit = parsed.compilationUnit();
        final var index = ZeronLibraryIndexBuilder.fromCompilation(
                List.of(unit),
                _ -> "refinements",
                function -> function.typeDescriptor(),
                value -> value.type(),
                _ -> "refinements",
                "refinements",
                true,
                _ -> null,
                List.of(),
                _ -> null,
                _ -> List.of(),
                function -> "encoded:" + function.name().lexeme());
        final var path = Path.of("target", "return-refinement-index-" + UUID.randomUUID() + ".bin");
        try {
            index.writeTo(path);
            final var loaded = ZeronLibraryIndex.readFrom(path);
            final var function = loaded.declarations().stream()
                    .filter(ZeronLibraryIndex.FunctionExport.class::isInstance)
                    .map(ZeronLibraryIndex.FunctionExport.class::cast)
                    .filter(export -> export.qualifiedName().equals("refinements.nonNegative"))
                    .findFirst()
                    .orElseThrow();
            assertEquals("encoded:nonNegative", function.returnEncoding());
            final var classExport = loaded.declarations().stream()
                    .filter(ZeronLibraryIndex.ClassExport.class::isInstance)
                    .map(ZeronLibraryIndex.ClassExport.class::cast)
                    .filter(export -> export.qualifiedName().equals("refinements.Box"))
                    .findFirst()
                    .orElseThrow();
            assertEquals(
                    "encoded:nonNegative",
                    classExport.methods().stream()
                            .filter(method -> method.name().equals("nonNegative"))
                            .findFirst()
                            .orElseThrow()
                            .returnEncoding());
            final var reconstructed = ZeronLibraryIndexBuilder.toCompilationUnits(loaded, "refinement-api").stream()
                    .flatMap(metadata -> metadata.declarations().stream())
                    .filter(com.maruseron.zeron.ast.Stmt.FunctionDeclaration.class::isInstance)
                    .map(com.maruseron.zeron.ast.Stmt.FunctionDeclaration.class::cast)
                    .filter(declaration -> declaration.name().lexeme().endsWith("nonNegative"))
                    .toList();
            assertTrue(reconstructed.stream()
                    .anyMatch(declaration -> declaration.returnRefinement() != null
                            && "encoded:nonNegative"
                                    .equals(declaration.returnRefinement().encoding())));
        } catch (final Exception failure) {
            throw new AssertionError(failure);
        } finally {
            try {
                Files.deleteIfExists(path);
            } catch (final Exception ignored) {
                // Best-effort cleanup for a test artifact.
            }
        }
    }

    @Test
    public void importedMetadataProvesConsumerReturnRefinements() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "returnlibrary" + suffix;
        final var libraryOutput = Files.createTempDirectory(Path.of("target"), "zeron-return-library-");
        final var clientOutput = Files.createTempDirectory(Path.of("target"), "zeron-return-client-");
        try {
            final var library = parse("""
                    package %s;
                    public fn nonNegative(value: Int): Int where it >= 0 =
                        if (value < 0) then 0 else value;
                    """.formatted(libraryPackage)).compilationUnit();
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
                    .filter(ZeronLibraryIndex.FunctionExport.class::isInstance)
                    .map(ZeronLibraryIndex.FunctionExport.class::cast)
                    .filter(function -> function.qualifiedName().equals(libraryPackage + ".nonNegative"))
                    .findFirst()
                    .orElseThrow();
            assertNotNull(exported.returnEncoding());
            final var client = parse("""
                    package client%s;
                    import %s.nonNegative;
                    public fn relay(value: Int): Int where it >= 0 {
                        let result = nonNegative(value);
                        return result;
                    }
                    """.formatted(suffix, libraryPackage)).compilationUnit();
            final var clientCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(client),
                    "client" + suffix + ".Main",
                    "client" + suffix,
                    List.of(index),
                    true,
                    List.of(),
                    clientOutput);
            final var resolution = clientCompiler.resolveWithDiagnostics();
            assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());
            clientCompiler.compile();
        } finally {
            deleteTree(libraryOutput);
            deleteTree(clientOutput);
            deleteTree(Path.of("dist"));
        }
    }

    private static void resolves(final String source) {
        final var parsed = parse(source);
        assertTrue(source + " -> " + parsed.diagnostics(), parsed.diagnostics().isEmpty());
        final var result = new ResolutionService()
                .resolveWithDiagnostics(parsed.compilationUnit().declarations());
        assertTrue(source + " -> " + result.errors(), result.errors().isEmpty());
    }

    private static void assertCode(final String code, final String source) {
        final var parsed = parse(source);
        final var result = new ResolutionService()
                .resolveWithDiagnostics(parsed.compilationUnit().declarations());
        assertTrue(
                source + " -> " + parsed.diagnostics() + result.errors(),
                parsed.diagnostics().stream()
                                .anyMatch(error -> error.code().toString().equals(code))
                        || result.errors().stream()
                                .anyMatch(error -> error.code().toString().equals(code)));
    }

    private static ParseResult parse(final String source) {
        return Parser.of(Scanner.from(source, "return-refinement.zn").scanTokens())
                .parseCompilationUnitWithDiagnostics("return-refinement.zn");
    }

    private static void deleteTree(final Path root) {
        if (root == null || !Files.exists(root)) return;
        try (final var paths = Files.walk(root)) {
            for (final var path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (final Exception ignored) {
            // Best-effort cleanup for test artifacts.
        }
    }
}
