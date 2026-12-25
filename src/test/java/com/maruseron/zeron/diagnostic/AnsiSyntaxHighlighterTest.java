package com.maruseron.zeron.diagnostic;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AnsiSyntaxHighlighterTest {
    @Test
    public void highlightsCurrentLiteralAndKeywordTokens() {
        final var highlighted = AnsiSyntaxHighlighter.highlight(
                "'x' 42L object throws unsafe using");

        assertTrue(highlighted.contains(AnsiColor.apply("'x'", "32")));
        assertTrue(highlighted.contains(AnsiColor.apply("42L", "36")));
        assertTrue(highlighted.contains(AnsiColor.apply("object", "35")));
        assertTrue(highlighted.contains(AnsiColor.apply("throws", "35")));
        assertTrue(highlighted.contains(AnsiColor.apply("unsafe", "35")));
        assertTrue(highlighted.contains(AnsiColor.apply("using", "35")));
    }

    @Test
    public void keepsHighlightingAfterCharacterLiteralContainingDoubleQuote() {
        final var highlighted = AnsiSyntaxHighlighter.highlight(
                "let quote: Char = '\"'; let text = \"ok\";");

        assertTrue(highlighted.contains(AnsiColor.apply("'\"'", "32")));
        assertTrue(highlighted.contains(AnsiColor.apply("\"ok\"", "32")));
        assertEquals(2, occurrences(highlighted, AnsiColor.apply("let", "35")));
    }

    @Test
    public void highlightsRangeOperatorsWithExpressionEndpoints() {
        final var highlighted = AnsiSyntaxHighlighter.highlight("""
                for (let index in 0..values.length - 1) {
                    consume(start .. end);
                }
                """);

        assertEquals(2, occurrences(highlighted, AnsiColor.apply("..", "33")));
        assertTrue(highlighted.contains(AnsiColor.apply("0", "36")));
        assertTrue(highlighted.contains("values"));
        assertTrue(highlighted.contains("length"));
    }

    @Test
    public void highlightsAnnotationDeclarationsApplicationsAndCodeModelTypes() {
        final var highlighted = AnsiSyntaxHighlighter.highlight("""
                annotation Example on PARAMETER;
                fn consume(@Example model: CodeModel<CodeNode>): CodeType = model.root().sourceType();
                """);

        assertTrue(highlighted.contains(AnsiColor.apply("annotation", "35")));
        assertTrue(highlighted.contains(AnsiColor.apply("Example", "35")));
        assertTrue(highlighted.contains(AnsiColor.apply("CodeModel", "36")));
        assertTrue(highlighted.contains(AnsiColor.apply("CodeNode", "36")));
        assertTrue(highlighted.contains(AnsiColor.apply("CodeType", "36")));
    }

    @Test
    public void highlightsContextualKeywordsInTheirSyntaxPositions() {
        final var highlighted = AnsiSyntaxHighlighter.highlight("""
                class Record deriving Eq, Hashable {
                    public property value: Int {
                        get = 1;
                    }
                }
                fn handled(): Int = handle (identity(1)) with {
                    case Failure(error) with suppressed as failures -> 0;
                }
                """);

        assertTrue(highlighted.contains(AnsiColor.apply("deriving", "35")));
        assertTrue(highlighted.contains(AnsiColor.apply("get", "35")));
        assertEquals(2, occurrences(highlighted, AnsiColor.apply("with", "35")));
    }

    @Test
    public void highlightsEffectHierarchiesAndSoftKeywordsContextually() {
        final var highlighted = AnsiSyntaxHighlighter.highlight("""
                public effect IoFailure under IOError, Retryable {}
                public effect alias FileErrors = { FileNotFound, PermissionDenied };
                public newtype Positive = Int where value > 0;
                fn present(option: Option<Int>): Boolean = option matches Option.Some(value);
                let where = 2;
                let matches = 3;
                """);

        assertEquals(1, occurrences(highlighted, AnsiColor.apply("under", "35")));
        assertEquals(1, occurrences(highlighted, AnsiColor.apply("alias", "35")));
        assertEquals(1, occurrences(highlighted, AnsiColor.apply("where", "35")));
        assertEquals(1, occurrences(highlighted, AnsiColor.apply("matches", "35")));
    }

    @Test
    public void highlightsUseSiteProjectionKeywords() {
        final var highlighted = AnsiSyntaxHighlighter.highlight("""
                let producers: Box<out Animal> = source;
                let consumers: Box<in Dog> = sink;
                """);

        assertTrue(highlighted.contains(AnsiColor.apply("out", "35")));
        assertTrue(highlighted.contains(AnsiColor.apply("in", "35")));
    }

    @Test
    public void highlightsAdmissibilityClausesAndReifiedCapabilities() {
        final var highlighted = AnsiSyntaxHighlighter.highlight("""
                public effect IoFailure {}
                fn resolveEffects<E admits effect, T: Display admits nullable + mutable>(value: T): String =
                    value.toString();
                fn resolveRows<E admits effect...>(value: Int): Int = value;
                fn classify<reified T>(box: Box<reified _:>): Int = 1;
                let nullable = 1;
                """);
        assertEquals(3, occurrences(highlighted, AnsiColor.apply("admits", "35")));
        assertEquals(3, occurrences(highlighted, AnsiColor.apply("effect", "35")));
        assertTrue(highlighted.contains(AnsiColor.apply("...", "33")));
        assertEquals(1, occurrences(highlighted, AnsiColor.apply("nullable", "35")));
        assertEquals(1, occurrences(highlighted, AnsiColor.apply("mutable", "35")));
        assertEquals(2, occurrences(highlighted, AnsiColor.apply("reified", "35")));
    }

    @Test
    public void highlightsRespondsOnlyAsAnEffectResponseClause() {
        final var highlighted = AnsiSyntaxHighlighter.highlight("""
                public effect Ask<T> responds T {}
                public effect Log responds Unit deriving Eq;
                let responds = 1;
                """);

        assertEquals(2, occurrences(highlighted, AnsiColor.apply("responds", "35")));
        assertFalse(highlighted.contains(AnsiColor.apply("responds", "35") + " = 1"));
    }

    @Test
    public void leavesAdmitsAndReifiedAsIdentifiersOutsideTheirSyntaxPositions() {
        final var highlighted = AnsiSyntaxHighlighter.highlight("""
                let admits = 1;
                let reified = 2;
                """);

        assertFalse(highlighted.contains(AnsiColor.apply("admits", "35")));
        assertFalse(highlighted.contains(AnsiColor.apply("reified", "35")));
    }

    @Test
    public void highlightsYieldAndCollectOnlyAsForExpressionResults() {
        final var highlighted = AnsiSyntaxHighlighter.highlight("""
                let lazy = for item in items yield item;
                let eager = for item in items collect item into sink;
                let yield = 1;
                let collect = 2;
                """);

        assertEquals(1, occurrences(highlighted, AnsiColor.apply("yield", "35")));
        assertEquals(1, occurrences(highlighted, AnsiColor.apply("collect", "35")));
        assertEquals(1, occurrences(highlighted, AnsiColor.apply("into", "35")));
        assertFalse(highlighted.contains(AnsiColor.apply("yield", "35") + " ="));
        assertFalse(highlighted.contains(AnsiColor.apply("collect", "35") + " ="));
    }

    @Test
    public void highlightsDoYieldAndContractRequiresContextually() {
        final var highlighted = AnsiSyntaxHighlighter.highlight("""
                public contract Hashable<T> requires Eq<T> {}
                fn load(items: Array<Int>): Int = do {
                    let first <- items;
                    yield first;
                };
                let requires = 1;
                let yield = 2;
                """);

        assertEquals(1, occurrences(highlighted, AnsiColor.apply("requires", "35")));
        assertEquals(1, occurrences(highlighted, AnsiColor.apply("yield", "35")));
    }

    @Test
    public void highlightsNamedAndAnonymousHandlerSyntaxContextually() {
        final var highlighted = AnsiSyntaxHighlighter.highlight("""
                public handler Named { case Failure(_) -> ""; }
                let inline = handler { case Failure(_) -> ""; };
                fn apply(value: String ~> {Failure} performs {}): String =
                    handle (perform Failure.new()) with value;
                """);

        assertEquals(2, occurrences(highlighted, AnsiColor.apply("handler", "35")));
        assertTrue(highlighted.contains(AnsiColor.apply("with", "35")));
        assertTrue(highlighted.contains(AnsiColor.apply("performs", "35")));
        assertTrue(highlighted.contains(AnsiColor.apply("~", "33") + AnsiColor.apply(">", "33")));
    }

    @Test
    public void highlightsHigherKindedImplementationBlocksContextually() {
        final var highlighted = AnsiSyntaxHighlighter.highlight("""
                class Box<A> {
                    implementation Functor<Box<_>> {
                        fn map<A, B>(this: Box<A>, transform: (A) -> B): Box<B> = this;
                    }
                    delegating implementation Functor<Box<_>> {}
                }
                let implementation = 1;
                let delegating = 1;
                """);

        assertEquals(2, occurrences(highlighted, AnsiColor.apply("implementation", "35")));
        assertEquals(1, occurrences(highlighted, AnsiColor.apply("delegating", "35")));
    }

    @Test
    public void highlightsAggregatePatternBracketsAndRestEllipsis() {
        final var highlighted = AnsiSyntaxHighlighter.highlight("""
                fn sum(values: Array<Int>): Int = match (values) {
                    case [head, ...rest] -> head;
                    case [only] -> only;
                };
                """);

        assertEquals(2, occurrences(highlighted, AnsiColor.apply("[", "33")));
        assertEquals(2, occurrences(highlighted, AnsiColor.apply("]", "33")));
        assertEquals(1, occurrences(highlighted, AnsiColor.apply("...", "33")));
    }

    @Test
    public void highlightsDataClassesAndTheirInitializerBlocks() {
        final var highlighted = AnsiSyntaxHighlighter.highlight("""
                public effect Failure {}
                data class Point(x: Int) {
                    Point performs Failure {}
                }
                """);

        assertTrue(highlighted.contains(AnsiColor.apply("data", "35")));
        assertTrue(highlighted.contains(AnsiColor.apply("performs", "35")));
        assertEquals(1, occurrences(highlighted, AnsiColor.apply("Point", "36")));
    }

    @Test
    public void leavesOutAsAnIdentifierOutsideTypeProjections() {
        final var highlighted = AnsiSyntaxHighlighter.highlight("""
                let out = 1;
                fn read(out: Int): Int = out;
                """);

        assertFalse(highlighted.contains(AnsiColor.apply("out", "35")));
    }

    @Test
    public void highlightsNumericSuffixSyntaxContextually() {
        final var highlighted = AnsiSyntaxHighlighter.highlight("""
                import suffix sample.Meter.m;
                class Meter {
                    suffix m {
                        integer: string fromText;
                    }
                }
                fn value(): Int = 5m;
                """);

        assertEquals(2, occurrences(highlighted, AnsiColor.apply("suffix", "35")));
        assertTrue(highlighted.contains(AnsiColor.apply("integer", "35")));
        assertTrue(highlighted.contains(AnsiColor.apply("string", "35")));
        assertTrue(highlighted.contains(AnsiColor.apply("5", "36")));
        assertTrue(highlighted.contains(AnsiColor.apply("m", "36")));
    }

    @Test
    public void leavesContextualWordsAsIdentifiersOutsideTheirSyntaxPositions() {
        final var highlighted = AnsiSyntaxHighlighter.highlight("""
                let deriving = 1;
                let handler = 0;
                let with = 2;
                let get = 3;
                let suffix = 4;
                let integer: Int = 5;
                let decimal: Float = 6.0;
                let string: String = "text";
                fn notAHandler(): Unit = call() with { };
                """);

        assertFalse(highlighted.contains(AnsiColor.apply("deriving", "35")));
        assertFalse(highlighted.contains(AnsiColor.apply("handler", "35")));
        assertFalse(highlighted.contains(AnsiColor.apply("with", "35")));
        assertFalse(highlighted.contains(AnsiColor.apply("get", "35")));
        assertFalse(highlighted.contains(AnsiColor.apply("suffix", "35")));
        assertFalse(highlighted.contains(AnsiColor.apply("integer", "35")));
        assertFalse(highlighted.contains(AnsiColor.apply("decimal", "35")));
        assertFalse(highlighted.contains(AnsiColor.apply("string", "35")));
    }

    @Test
    public void highlightsScopedMarkersInModifierAndTypePositions() {
        final var highlighted = AnsiSyntaxHighlighter.highlight("""
                class File {
                    public scoped fn size(): Long = 1L;
                    public scoped mut fn advance(): Unit = ();
                }
                fn take(body: (scoped &File).() -> Long): scoped File = null;
                let scoped = 1;
                """);

        assertEquals(4, occurrences(highlighted, AnsiColor.apply("scoped", "35")));
    }

    @Test
    public void highlightsOnceOnlyBeforeAConstructorInConstructorPosition() {
        final var highlighted = AnsiSyntaxHighlighter.highlight("""
                class Stream {
                    public once constructor new;
                    public once constructor of(value: Int) = Stream.new(value);
                }
                let once = 1;
                """);

        assertEquals(2, occurrences(highlighted, AnsiColor.apply("once", "35")));
        assertFalse(highlighted.contains(AnsiColor.apply("once", "35") + " ="));
    }

    @Test
    public void highlightsCanonicalOnlyAsABoundQualifier() {
        final var highlighted = AnsiSyntaxHighlighter.highlight("""
                fn hash<K: canonical Hashable<K> + canonical Eq<K>>(key: K): Long = 1L;
                let canonical = 2;
                """);

        assertEquals(2, occurrences(highlighted, AnsiColor.apply("canonical", "35")));
        assertFalse(highlighted.contains(AnsiColor.apply("canonical", "35") + " ="));
    }

    @Test
    public void highlightsClassLevelConstructorGuaranteesContextually() {
        final var highlighted = AnsiSyntaxHighlighter.highlight("""
                once class Stream {}
                scoped class View<T admits scoped> {}
                scoped once class OnceView<T admits scoped> {}
                let once = 1;
                let scoped = 2;
                """);

        assertEquals(2, occurrences(highlighted, AnsiColor.apply("once", "35")));
        assertEquals(4, occurrences(highlighted, AnsiColor.apply("scoped", "35")));
        assertFalse(highlighted.contains(AnsiColor.apply("once", "35") + " ="));
        assertFalse(highlighted.contains(AnsiColor.apply("scoped", "35") + " ="));
    }

    @Test
    public void highlightsConstructorGuaranteesBeforeMisplacedImmutableModifier() {
        final var highlighted = AnsiSyntaxHighlighter.highlight("""
                once immutable class Stream {}
                scoped immutable class View {}
                scoped once immutable class Both {}
                """);

        assertEquals(2, occurrences(highlighted, AnsiColor.apply("once", "35")));
        assertEquals(2, occurrences(highlighted, AnsiColor.apply("scoped", "35")));
        assertEquals(3, occurrences(highlighted, AnsiColor.apply("immutable", "35")));
    }

    @Test
    public void highlightsImmutableClassModifierAndAdmissibilityMarkerContextually() {
        final var highlighted = AnsiSyntaxHighlighter.highlight("""
                public immutable class Point {}
                public immutable once class Stream {}
                public immutable data class Coordinate(x: Int) {}
                fn freeze<T admits immutable>(value: T): T = value;
                let immutable = 1;
                """);

        assertEquals(4, occurrences(highlighted, AnsiColor.apply("immutable", "35")));
        assertFalse(highlighted.contains(AnsiColor.apply("immutable", "35") + " ="));
    }

    private static int occurrences(final String source, final String value) {
        var count = 0;
        var index = source.indexOf(value);
        while (index >= 0) {
            count++;
            index = source.indexOf(value, index + value.length());
        }
        return count;
    }
}
