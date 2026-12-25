package com.maruseron.zeron.compile;

import com.maruseron.zeron.CompiledStandardLibraryFixture;

import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.scan.Scanner;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class PipeOperatorTest {
    @Test
    public void appliesFunctionsAndPlaceholdersFromLeftToRight() {
        assertNoErrors("""
                fn trim(text: String): String = text.trim();
                fn shout(text: String): String = text.toUpperCase();

                fn applied(text: String): String =
                    text .> trim .> shout .> _.replace(" ", "-");
                """);
    }

    @Test
    public void mapsFiltersAndBindsOverOption() {
        assertNoErrors("""
                fn size(text: String): Int = text.length();

                fn mapped(found: Option<String>): Option<Int> = found ./> size;
                fn mappedInline(found: Option<String>): Option<Int> = found ./> _.length();
                fn filtered(found: Option<String>): Option<String> =
                    found .?> _.length() > 0;
                fn lift(text: String): Option<Int> = Option.Some(text.length());

                fn bound(found: Option<String>): Option<Int> = found .>> lift;
                fn boundInline(found: Option<String>): Option<Int> =
                    found .>> Option.Some(_.length());
                """);
    }

    @Test
    public void dispatchesThroughHigherKindedBounds() {
        assertNoErrors("""
                import zeron.control.Filterable;
                import zeron.control.Functor;
                import zeron.control.Monad;

                fn mapWith<F<_>: Functor<F>, A, B>(value: F<A>, step: (A) -> B): F<B> =
                    value ./> step;

                fn filterWith<F<_>: Filterable<F>, A>(value: F<A>, predicate: (A) -> Boolean): F<A> =
                    value .?> predicate;

                fn bindWith<F<_>: Monad<F>, A, B>(value: F<A>, step: (A) -> F<B>): F<B> =
                    value .>> step;
                """);
    }

    @Test
    public void appliesExtensionAndMemberStagesWithTheReceiverOmitted() {
        assertNoErrors("""
                import zeron.collections.Stream;

                fn trimmed(text: String): String = text .> String::trim;
                fn trimmedAll(values: Stream<String>): Stream<String> =
                    values ./> String::trim;

                fn mapped(found: Option<String>): Option<String> =
                    found .> Option.map(text -> text.trim());
                """);
    }

    @Test
    public void keepsInstanceMemberReferencesOnTheFunctionPath() {
        assertNoErrors("""
                public class User {
                    public label(): String = "user";
                }

                fn label(user: User): String = user .> User::label;
                """);
    }

    @Test
    public void groupsStagesWithArithmeticInsideTheStage() {
        assertNoErrors("""
                fn adjust(value: Int): Int = value .> _ + 1 .> _ * 2;
                """);
    }

    @Test
    public void reportsAPlaceholderOutsideAPipeStage() {
        assertError("""
                fn stray(): Int = _;
                """);
    }

    private static void assertNoErrors(final String source) {
        final var result = resolve(source);
        assertTrue(result.errors().toString(), result.errors().isEmpty());
    }

    private static void assertError(final String source) {
        final var result = resolve(source);
        assertFalse("Expected a resolution error for: " + source, result.errors().isEmpty());
    }

    private static com.maruseron.zeron.analize.ResolutionResult resolve(final String source) {
        final var service = CompiledStandardLibraryFixture.forCompilationUnits(List.of(parse(source)),
                "Main", "", List.of(), true, List.of());
        return service.resolveWithDiagnostics();
    }

    private static CompilationUnit parse(final String source) {
        return Parser.of(Scanner.from(source, "Pipe.zn").scanTokens())
                .parseCompilationUnit("Pipe.zn");
    }
}
