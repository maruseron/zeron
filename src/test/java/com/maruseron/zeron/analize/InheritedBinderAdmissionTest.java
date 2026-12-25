package com.maruseron.zeron.analize;

import com.maruseron.zeron.CompiledStandardLibraryFixture;

import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.compile.CompilationService;
import com.maruseron.zeron.scan.Scanner;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class InheritedBinderAdmissionTest {
    @Test
    public void admitsMutableReferencesForReceiverFixedReadOnlyBinders() {
        assertNoErrors("""
                import zeron.control.Filterable;
                import zeron.control.Foldable;
                import zeron.control.Functor;

                public data class Point(label: String) {}

                fn labelAll<F<_>: Functor<F>>(points: F<&Point>): F<String> =
                    points.map(point -> point.label);

                fn countAll<F<_>: Foldable<F>>(values: F<&Point>): Int = values.count();

                fn labelIf<F<_>: Filterable<F>>(values: F<&Point>, prefix: String): F<&Point> =
                    values.filter(point -> point.label.startsWith(prefix));
                """);
    }

    @Test
    public void rejectsExplicitMutableReferenceTypeArguments() {
        assertErrorContaining("""
                import zeron.control.Functor;

                public class Point {
                    public property label: String;
                    public constructor new;
                }

                fn labelAll<F<_>: Functor<F>>(points: F<&Point>): F<String> =
                    points.map<&Point, String>(point -> point.label);
                """, "does not admit mutable-reference");
    }

    private static void assertNoErrors(final String source) {
        final var result = resolve(source);
        assertTrue(result.errors().toString(), result.errors().isEmpty());
    }

    private static void assertErrorContaining(final String source, final String fragment) {
        final var result = resolve(source);
        assertFalse("Expected a resolution error for: " + source, result.errors().isEmpty());
        assertTrue("Expected an error containing '" + fragment + "' but got: " + result.errors(),
                result.errors().toString().contains(fragment));
    }

    private static ResolutionResult resolve(final String source) {
        final var service = CompiledStandardLibraryFixture.forCompilationUnits(List.of(parse(source)),
                "Main", "", List.of(), true, List.of());
        return service.resolveWithDiagnostics();
    }

    private static CompilationUnit parse(final String source) {
        return Parser.of(Scanner.from(source, "Inherited.zn").scanTokens())
                .parseCompilationUnit("Inherited.zn");
    }
}
