package com.maruseron.zeron.analize;

import com.maruseron.zeron.CompiledStandardLibraryFixture;

import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.compile.CompilationService;
import com.maruseron.zeron.scan.Scanner;
import com.maruseron.zeron.scan.TokenType;
import org.junit.Test;

import java.math.BigInteger;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class NumericLiteralStabilizationTest {
    private static final String HUGE_DECIMAL =
            "99999999999999999999999999999999999999999999999999999999999999999999999999999999"
                    + "99999999999999999999999999999999999999999999999999999999999999999999999999999999"
                    + "99999999999999999999999999999999999999999999999999999999999999999999999999999999"
                    + "99999999999999999999999999999999999999999999999999999999999999999999999999999999"
                    + "99999999999999999999999999999999999999999999999999999999999999999999999999999999"
                    + "99999999999999999999999999999999999999999999999999999999999999999999999999999999"
                    + "99.0";

    @Test
    public void malformedNumericTokensRecoverWithTheExpectedRepresentation() {
        for (final var literal : List.of("0b102", "0xG", "1_", "1L2", "0x1L2", "1Lname")) {
            final var scanned = Scanner.from(literal, "Numeric.zn").scanWithDiagnostics();
            assertFalse(literal, scanned.diagnostics().isEmpty());
            assertEquals(literal, "ZR1006", scanned.diagnostics().getFirst().code().toString());
            for (final var token : scanned.tokens()) {
                if (token.type() == TokenType.INT || token.type() == TokenType.LONG) {
                    assertTrue(literal, token.literal() instanceof BigInteger);
                }
            }
            // Parsing an error-recovery token must not throw a class-cast exception first.
            Parser.of(scanned.tokens()).parse();
        }
    }

    @Test
    public void literalPatternsUseTheSignedRangeAndTheSupportedTypeSet() {
        final var accepted = parseUnit("""
                fn classify(value: Int): Int = match (value) {
                    case -1 -> 1;
                    case -2147483648 -> 2;
                    case 2147483647 -> 3;
                    case _ -> 0;
                };
                fn classifyLong(value: Long): Int = match (value) {
                    case -9223372036854775808L -> 1;
                    case _ -> 0;
                };
                fn classifyChar(value: Char): Int = match (value) {
                    case 'a' -> 1;
                    case _ -> 0;
                };
                """);
        assertTrue(accepted.diagnostics().toString(), accepted.diagnostics().isEmpty());

        final var outOfRange = parseUnit("""
                fn classify(value: Int): Int = match (value) {
                    case 2147483648 -> 0;
                    case _ -> 1;
                };
                """);
        assertEquals("ZR1004", outOfRange.diagnostics().getFirst().code().toString());
    }

    @Test
    public void directlyNegatedBoundaryLiteralsCompileAndRun() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "numericBoundary" + suffix;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-numeric-boundary-");
        final var unit = Parser.of(Scanner.from("""
                package %s;
                fn minInt(): Int = -2147483648;
                fn minIntHex(): Int = -0x80000000;
                fn minLong(): Long = -9223372036854775808;
                fn minLongSuffix(): Long = -9223372036854775808L;
                fn maxInt(): Int = 2147483647;
                fn classify(value: Int): Int = match (value) {
                    case -1 -> 1;
                    case -2147483648 -> 2;
                    case _ -> 0;
                };
                fn classifyNegative(): Int = classify(-1);
                fn classifyMinimum(): Int = classify(-2147483648);
                """.formatted(packageName), "Main.zn").scanTokens()).parseCompilationUnit("Main.zn");
        final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(List.of(unit),
                packageName + ".Main", packageName, List.of(), true, List.of(), output);
        final var resolution = compiler.resolveWithDiagnostics();
        assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());
        final var compilation = compiler.compileWithDiagnostics();
        assertTrue(compilation.diagnostics().toString(), compilation.successful());
        try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(new java.net.URL[]{output.toUri().toURL()},
                getClass().getClassLoader())) {
            final var main = loader.loadClass(packageName + ".Main");
            assertEquals(Integer.MIN_VALUE, main.getMethod("minInt").invoke(null));
            assertEquals(Integer.MIN_VALUE, main.getMethod("minIntHex").invoke(null));
            assertEquals(Long.MIN_VALUE, main.getMethod("minLong").invoke(null));
            assertEquals(Long.MIN_VALUE, main.getMethod("minLongSuffix").invoke(null));
            assertEquals(Integer.MAX_VALUE, main.getMethod("maxInt").invoke(null));
            assertEquals(1, main.getMethod("classifyNegative").invoke(null));
            assertEquals(2, main.getMethod("classifyMinimum").invoke(null));
        }
    }

    @Test
    public void nullableNumericTargetsReceiveContextualConversion() {
        assertResolves("""
                import zeron.numeric.Integer;
                import zeron.numeric.Rational;
                fn a(): Long? = 1;
                fn b(): Float? = 1;
                fn c(): Integer? = 1;
                fn d(): Rational? = 0.5;
                fn e(): Int? = 1;
                fn f(): Int? = 1 + 2;
                """);
    }

    @Test
    public void decimalLiteralsOutsideTheFiniteFloatRangeAreRejected() {
        final var overflow = resolve("""
                fn huge(): Float = %s;
                """.formatted(HUGE_DECIMAL));
        assertFalse(overflow.errors().toString(), overflow.errors().isEmpty());
        assertEquals("ZR1004", overflow.errors().getFirst().code().toString());

        assertResolves("""
                import zeron.numeric.Rational;
                fn exact(): Rational = %s;
                """.formatted(HUGE_DECIMAL));
    }

    private static void assertResolves(final String source) {
        final var resolution = resolve(source);
        assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());
    }

    private static ResolutionResult resolve(final String source) {
        final var unit = Parser.of(Scanner.from(source, "NumericLiteralProgram.zn")
                        .scanWithDiagnostics())
                .parseCompilationUnit("NumericLiteralProgram.zn");
        return CompiledStandardLibraryFixture.forCompilationUnits(
                        List.of(unit),
                        "NumericLiteralProgram", "")
                .resolveWithDiagnostics();
    }

    private static com.maruseron.zeron.ast.ParseResult parseUnit(final String source) {
        return Parser.of(Scanner.from(source, "NumericLiteralStabilizationTest.zn").scanWithDiagnostics())
                .parseCompilationUnitWithDiagnostics("NumericLiteralStabilizationTest.zn");
    }
}
