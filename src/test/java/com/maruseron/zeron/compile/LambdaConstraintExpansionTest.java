package com.maruseron.zeron.compile;

import com.maruseron.zeron.CompiledStandardLibraryFixture;

import com.maruseron.zeron.StandardLibrary;
import com.maruseron.zeron.analize.ResolutionError;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.scan.Scanner;
import org.junit.Test;

import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class LambdaConstraintExpansionTest {
    private static final String HEADER = "package app;\n\n";

    private static final String SUM = """
            import zeron.lang.Additive;

            class Sum {
                public property total: Int;
                public constructor new;
            }

            witness Additive<Sum> for Sum {
                fn add(other: Sum): Sum = Sum.new(this.total + other.total);
            }
            """;

    @Test
    public void infersCapabilityBoundsForOperatorsWithoutLiterals() throws Exception {
        final var main = compileAndLoad(HEADER + SUM + """
                fn union(): Int {
                    let union = (a, b) -> a + b;
                    return union(Sum.new(2), Sum.new(3)).total;
                }
                """, "app.Union");
        assertEquals(5, main.getMethod("union").invoke(null));
    }

    @Test
    public void capabilityOnlyTypesRejectOperatorsTheyDoNotProvide() {
        final var error = assertThrows(ResolutionError.class, () -> resolve(HEADER + SUM + """
                fn product(): Int {
                    let product = (a, b) -> a * b;
                    return product(Sum.new(2), Sum.new(3)).total;
                }
                """));
        assertTrue(error.getMessage(), error.getMessage().contains("Multiplicative"));
    }

    @Test
    public void numericLiteralsKeepTheAggregateRequirement() throws Exception {
        final var main = compileAndLoad(HEADER + """
                fn literalOperand(): Int {
                    let increment = value -> value + 1;
                    return increment(41);
                }
                """, "app.Literal");
        assertEquals(42, main.getMethod("literalOperand").invoke(null));
        // The aggregate requirement means a capability-only type cannot carry a literal operand.
        final var error = assertThrows(ResolutionError.class, () -> resolve(HEADER + SUM + """
                fn literalOperand(): Int {
                    let increment = value -> value + 1;
                    return increment(Sum.new(41)).total;
                }
                """));
        assertTrue(error.getMessage(), error.getMessage().contains("Numeric"));
    }

    @Test
    public void stringOperandsInferDisplayAndStringReceivers() {
        // `String + T` reads T through `Display`; `T + String` fixes T to `String`.
        resolve(HEADER + """
                fn label(): String {
                    let label = x -> "value: " + x;
                    return label(7);
                }

                fn suffix(): String {
                    let suffix = x -> x + "!";
                    return suffix("hi");
                }
                """);
    }

    @Test
    public void callableParameterShapesInstantiateAtUseSites() throws Exception {
        final var main = compileAndLoad(HEADER + """
                fn double(x: Int): Int = x * 2;

                fn applyTwice(): Int {
                    let apply = (a, f) -> f(a);
                    return apply(21, double) * 2;
                }

                fn applyToLambda(): Int {
                    let apply = (a, f) -> f(a);
                    return apply(20, (x: Int) -> x + 1);
                }
                """, "app.Callable");
        assertEquals(84, main.getMethod("applyTwice").invoke(null));
        assertEquals(21, main.getMethod("applyToLambda").invoke(null));
    }

    @Test
    public void callableParameterShapesAcceptAnExpectedType() {
        resolve(HEADER + """
                fn double(x: Int): Int = x * 2;

                fn asValue(): Int {
                    let apply = (a, f) -> f(a);
                    let concrete: (Int, (Int) -> Int) -> Int = apply;
                    return concrete(21, double);
                }

                fn explicit(): Int {
                    let apply = (a, f) -> f(a);
                    return apply::<Int, Int>(21, double);
                }
                """);
    }

    @Test
    public void oneCallableParameterKeepsItsOwnBinder() throws Exception {
        // Only the invocation's argument and result nodes are generalized, so a single-parameter
        // shape instantiates from its argument's function type.
        final var main = compileAndLoad(HEADER + """
                fn increment(x: Int): Int = x + 1;

                fn invoke(): Int {
                    let call = f -> f(41);
                    return call(increment);
                }
                """, "app.Invoke");
        assertEquals(42, main.getMethod("invoke").invoke(null));
    }


    private static Class<?> compileAndLoad(final String source, final String className) throws Exception {
        final var unit = unit(source);
        // The default output directory also receives the generated function-shape interfaces.
        final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                List.of(unit), className, "app",
                List.of(), true);
        final var resolution = compiler.resolveWithDiagnostics();
        assertTrue("resolution: " + resolution.errors(), resolution.errors().isEmpty());
        final var compilation = compiler.compileWithDiagnostics();
        assertTrue("compile: " + compilation.errors(), compilation.successful());
        final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                new java.net.URL[]{Path.of("dist").toUri().toURL()},
                LambdaConstraintExpansionTest.class.getClassLoader());
        return loader.loadClass(className);
    }

    private static void resolve(final String source) {
        CompiledStandardLibraryFixture.forCompilationUnits(List.of(unit(source)),
                "app.Main", "app", List.of(), true).resolve();
    }

    private static CompilationUnit unit(final String source) {
        final var parsed = Parser.of(Scanner.from(source, "Main.zn").scanTokens())
                .parseCompilationUnitWithDiagnostics("Main.zn");
        if (!parsed.diagnostics().isEmpty()) throw new AssertionError(parsed.diagnostics().toString());
        return parsed.compilationUnit();
    }
}
