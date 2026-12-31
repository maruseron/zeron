package com.maruseron.zeron.analize;

import com.maruseron.zeron.CompiledStandardLibraryFixture;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.domain.ResolutionError;
import com.maruseron.zeron.scan.Scanner;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class OperatorCapabilityTest {
    private static final String COUNTER = """
            import zeron.lang.Additive;
            class Counter {
                public property value: Int;
                public constructor new;
            }
            witness Additive<Counter> for Counter {
                fn add(other: Counter): Counter = Counter.new(this.value + other.value);
            }
            """;

    @Test
    public void additionIsAvailableWithoutTheOtherArithmeticCapabilities() {
        resolves(COUNTER + """
                fn total(left: Counter, right: Counter): Int = (left + right).value;
                """);
    }

    @Test
    public void subtractionRequiresItsOwnCapability() {
        assertTrue(rejected(COUNTER + "fn difference(left: Counter, right: Counter): Int = (left - right).value;")
                .getMessage()
                .contains("Subtractive"));
    }

    @Test
    public void multiplicationRequiresItsOwnCapability() {
        assertTrue(rejected(COUNTER + "fn product(left: Counter, right: Counter): Int = (left * right).value;")
                .getMessage()
                .contains("Multiplicative"));
    }

    @Test
    public void negationRequiresItsOwnCapability() {
        assertTrue(rejected(COUNTER + "fn inverted(value: Counter): Int = (-value).value;")
                .getMessage()
                .contains("Negatable"));
    }

    @Test
    public void arbitraryPrecisionIntegersRejectDivisionInsteadOfTruncating() {
        assertTrue(rejected("""
                import zeron.numeric.Integer;
                fn half(value: Integer): Integer = value / value;
                """).getMessage().contains("Divisible"));
    }

    @Test
    public void numericBoundsExposeEveryArithmeticCapabilityThroughTheirPrerequisites() {
        resolves("""
                import zeron.numeric.Numeric;
                fn combined<T: Numeric<T> admits mutable>(left: T, right: T): T =
                    (left + right) - (left * right) + -left;
                """);
    }

    @Test
    public void fractionalBoundsExposeDivisionThroughDivisible() {
        resolves("""
                import zeron.numeric.Fractional;
                fn ratio<T: Fractional<T> admits mutable>(left: T, right: T): T = left.divide(right);
                """);
    }

    @Test
    public void rationalsAndFloatsKeepDivision() {
        resolves("""
                import zeron.numeric.Rational;
                fn rationalRatio(left: Rational, right: Rational): Rational = left / right;
                fn floatRatio(left: Float, right: Float): Float = left / right;
                """);
    }

    private static void resolves(final String source) {
        CompiledStandardLibraryFixture.forCompilationUnits(List.of(unit(source)), "app.Main", "app")
                .resolve();
    }

    private static ResolutionError rejected(final String source) {
        return assertThrows(ResolutionError.class, () -> resolves(source));
    }

    private static CompilationUnit unit(final String source) {
        return Parser.of(Scanner.from(source, "Main.zn").scanTokens()).parseCompilationUnit("Main.zn");
    }
}
