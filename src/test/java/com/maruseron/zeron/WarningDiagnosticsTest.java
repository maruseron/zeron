package com.maruseron.zeron;

import com.maruseron.zeron.analize.ResolutionService;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.diagnostic.RunDiagnostics;
import com.maruseron.zeron.scan.Scanner;

import org.junit.Before;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class WarningDiagnosticsTest {
    @Before
    public void resetWarnings() {
        Zeron.beginReplSubmission();
    }

    @Test
    public void reportsUnusedCodeUnreachableStatementsAndWhileTrue() {
        final var diagnostics = new RunDiagnostics();
        final var library = parse("warningslib.zn", """
                package warningslib;
                public fn importedTarget(): Int = 1;
                """, diagnostics);
        final var consumer = parse("warnings.zn", """
                package warnings;
                import warningslib.importedTarget;

                fn unusedHelper(value: Int): Int {
                    let ignored = value;
                    return value;
                }

                fn flow(): Int {
                    return 1;
                    let dead = 2;
                }

                fn spin(): Int {
                    while (true) {
                        return 1;
                    }
                }

                fn main(): Int = 42;
                """, diagnostics);
        final var warnings = resolve(List.of(library, consumer), diagnostics);
        assertTrue(warnings.toString(), warnings.contains("ZR3012"));
        assertTrue(warnings.toString(), warnings.contains("ZR3011"));
        assertTrue(warnings.toString(), warnings.contains("ZR3013"));
        assertTrue(warnings.toString(), warnings.contains("ZR3014"));
        assertTrue(warnings.toString(), warnings.contains("ZR3016"));
        assertTrue(warnings.stream().noneMatch(code -> code.equals("ZR3010")));
    }

    @Test
    public void doesNotFlagOrdinaryLiteralComparisonsAsRedundant() {
        final var warnings = resolve("""
                fn isZero(value: Int): Boolean {
                    if (value == 0) return true;
                    return false;
                }
                fn classify(code: Int): Int {
                    if (code == 13) return 1;
                    return 0;
                }
                """);
        assertFalse(warnings.toString(), warnings.contains("ZR3026"));
    }

    @Test
    public void warnsWhenGuardedTryNewCanOnlyReturnNone() throws Exception {
        final var output = java.nio.file.Files.createTempDirectory("zeron-trynew-warning-");
        final var unit = parse("trynew-warning.zn", """
                package warnings;
                public newtype UserId = String where value != "";
                fn sample(): Boolean = match (UserId.tryNew("")) {
                    case Option.Some(_) -> true;
                    case Option.None() -> false;
                };
                """);
        final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                List.of(unit),
                "TryNewWarning" + java.util.UUID.randomUUID().toString().replace("-", ""),
                "warnings",
                List.of(),
                true,
                List.of(),
                output);
        try {
            final var resolution = compiler.resolveWithDiagnostics();
            assertTrue(
                    resolution.warnings().toString(),
                    resolution.warnings().stream()
                            .anyMatch(warning -> warning.code().toString().equals("ZR3021")));
        } finally {
            try (final var paths = java.nio.file.Files.walk(output)) {
                for (final var path :
                        paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                    java.nio.file.Files.deleteIfExists(path);
                }
            }
        }
    }

    @Test
    public void reportsShadowingAndUnnecessaryMutableProjection() {
        final var shadowing = resolve("""
                package warnings;
                fn shadow(value: Int): Int {
                    if (value > 0) {
                        let value = 42;
                        return value;
                    }
                    return value;
                }
                fn main(): Unit = ();
                """);
        assertTrue(shadowing.toString(), shadowing.contains("ZR3017"));

        final var projection = resolve("""
                package warnings;
                class Counter {
                    public property value: Int;
                    public constructor new;
                }
                fn peek(counter: &Counter): Int = counter.value;
                fn main(): Unit = ();
                """);
        assertTrue(projection.toString(), projection.contains("ZR3015"));
    }

    @Test
    public void reportsNullableReturnsAndTracksForwardedMutableArguments() {
        final var nullable = resolve("""
                package warnings;
                public fn maybeName(): String? {
                    if (true) return "name";
                    return null;
                }
                fn main(): Unit = ();
                """);
        assertTrue(nullable.toString(), nullable.contains("ZR3018"));

        final var projection = resolve("""
                package warnings;
                class Handle {
                    public constructor new;
                    public mut touch(): Unit = ();
                }
                fn mutate(subject: &Handle): Unit = subject.touch();
                fn forward(subject: &Handle): Unit = mutate(subject);
                fn main(): Unit = ();
                """);
        assertFalse(projection.toString(), projection.contains("ZR3015"));
    }

    @Test
    public void reportsNullableReturnsOnlyForPublicApi() {
        final var warnings = resolve("""
                package warnings;
                class PackagePrivate {
                    public constructor new;
                    public lookup(): String? = null;
                }
                public class Visible {
                    public constructor new;
                    public exposed(): String? = null;
                    private hidden(): String? = null;
                }
                fn main(): Unit = ();
                """);
        assertEquals(1L, warnings.stream().filter("ZR3018"::equals).count());
    }

    @Test
    public void functionReferencesInsideClassBodiesCountAsUses() {
        final var warnings = resolve("""
                package warnings;
                fn helper(value: Int): Int = value + 1;
                class Box {
                    public property value: Int;
                    public constructor new;
                    public constructor withTransform(transform: (Int) -> Int) =
                        Box.new(transform(1));
                    public constructor build() = Box.withTransform(helper);
                }
                fn main(): Unit = ();
                """);
        assertFalse(warnings.toString(), warnings.contains("ZR3013"));
    }

    @Test
    public void doesNotReportShadowingForImplicitReceivers() {
        final var warnings = resolve("""
                package warnings;

                contract Reader {
                    read(): Int;
                }
                class Box {
                    public property value: Int;
                    public constructor new;
                    public peek(): Int {
                        let reader = object: Reader {
                            public read(): Int = 1;
                        };
                        return reader.read();
                    }
                }
                fn main(): Unit = ();
                """);
        assertFalse(warnings.toString(), warnings.contains("ZR3017"));
    }

    @Test
    public void doesNotReportShadowingForAnonymousCaptureBindings() {
        final var warnings = resolve("""
                package warnings;

                contract Reader {
                    read(): Int;
                }
                class Box {
                    public peek(): Int {
                        let captured = 7;
                        let reader = object: Reader {
                            public read(): Int = captured;
                        };
                        return reader.read();
                    }
                }
                fn main(): Unit = ();
                """);
        assertFalse(warnings.toString(), warnings.contains("ZR3017"));
    }

    @Test
    public void anonymousWitnessWarnsWithoutFailingParsing() {
        final var diagnostics = new RunDiagnostics();
        final var parsed = Parser.of(Scanner.from("""
                class Box {
                    public constructor new;
                }
                witness Display for Box {
                    fn toString(): String = "box";
                }
                """, "witness-warning.zn").scanWithDiagnostics(), diagnostics)
                .parseCompilationUnitWithDiagnostics("witness-warning.zn");
        assertTrue(parsed.diagnostics().toString(), parsed.diagnostics().isEmpty());
        assertFalse(diagnostics.warnings().isEmpty());
        assertEquals("ZR3010", diagnostics.warnings().getFirst().code().toString());
        assertTrue(diagnostics.warnings().getFirst().helps().stream()
                .anyMatch(help -> help.message().contains("Name the witness")));
        assertEquals(
                DiagnosticCatalog.ANONYMOUS_WITNESS_DEPRECATED,
                DiagnosticCatalog.find(new com.maruseron.zeron.diagnostic.DiagnosticCode("ZR3010"))
                        .orElseThrow());
    }

    private static List<String> resolve(final String source) {
        final var diagnostics = new RunDiagnostics();
        return resolve(List.of(parse("warnings.zn", source, diagnostics)), diagnostics);
    }

    private static List<String> resolve(final List<CompilationUnit> units, final RunDiagnostics diagnostics) {
        final var result = new ResolutionService("warnings").resolveUnitsWithDiagnostics(units, diagnostics);
        assertTrue(result.errors().toString(), result.errors().isEmpty());
        return result.warnings().stream()
                .map(diagnostic -> diagnostic.code().toString())
                .toList();
    }

    private static CompilationUnit parse(final String sourcePath, final String source) {
        return parse(sourcePath, source, new RunDiagnostics());
    }

    private static CompilationUnit parse(
            final String sourcePath, final String source, final RunDiagnostics diagnostics) {
        return Parser.of(Scanner.from(source, sourcePath).scanTokens(), diagnostics)
                .parseCompilationUnit(sourcePath);
    }
}
