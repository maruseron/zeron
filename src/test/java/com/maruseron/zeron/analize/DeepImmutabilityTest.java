package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.scan.Scanner;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/// Derived deep immutability and the `admits immutable` marker (ZEP-0195, ZEP-0196).
public final class DeepImmutabilityTest {
    private static final String FREEZE = """
            fn freeze<T admits immutable>(value: T): T = value;
            """;

    @Test
    public void acceptsIntrinsicsAndImmutableClasses() {
        assertNoErrors(FREEZE + """
                class Point {
                    x: Int;
                    y: Int;
                    public constructor new;
                }
                fn number(): Int = freeze(1);
                fn text(): String = freeze("value");
                fn point(): Point = freeze(Point.new(1, 2));
                """);
    }

    @Test
    public void rejectsMutatingMembersAndMutableViews() {
        assertErrorContaining(FREEZE + """
                class Counter {
                    value: Int;
                    public constructor new;
                    public mut bump(): Unit = ();
                }
                fn use(): Counter = freeze(Counter.new(0));
                """, "member 'bump' is mutating");
        assertErrorContaining(FREEZE + """
                class View {
                    public constructor new;
                }
                class Holder {
                    view: &View;
                    public constructor new;
                }
                fn use(view: &View): Holder = freeze(Holder.new(view));
                """, "field 'view'");
    }

    @Test
    public void rejectsArraysAndFunctionValues() {
        assertErrorContaining(FREEZE + """
                fn use(values: Array<Int>): Array<Int> = freeze(values);
                """, "array exposes mutable slots");
        assertErrorContaining(FREEZE + """
                fn use(action: () -> Unit): Unit = freeze(action);
                """, "may capture mutable state");
    }

    @Test
    public void derivesRecursiveAndConditionalGenericTypes() {
        assertNoErrors(FREEZE + """
                class ConsNode {
                    value: Int;
                    next: ConsNode?;
                    public constructor new;
                }
                class Box<T> {
                    value: T;
                    public constructor new;
                }
                fn node(): ConsNode = freeze(ConsNode.new(1, null));
                fn boxed(): Box<Int> = freeze(Box.new(1));
                """);
        assertErrorContaining(FREEZE + """
                class Box<T> {
                    value: T;
                    public constructor new;
                }
                class Mutable {
                    value: Int;
                    public constructor new;
                    public mut bump(): Unit = ();
                }
                fn use(box: Box<Mutable>): Box<Mutable> = freeze(box);
                """, "type argument 'Mutable' is not deeply immutable");
    }

    @Test
    public void derivesSealedContractsAndRejectsOpenOnes() {
        assertNoErrors(FREEZE + """
                sealed contract Point permits Coordinate {
                    x(): Int;
                }
                class Coordinate is Point {
                    value: Int;
                    public constructor new;
                    public x(): Int = this.value;
                }
                fn use(point: Point): Point = freeze(point);
                """);
        assertErrorContaining(FREEZE + """
                contract Shape {
                    area(): Int;
                }
                fn use(shape: Shape): Shape = freeze(shape);
                """, "open contract");
    }

    @Test
    public void rejectsInvalidMarkerCombinations() {
        assertParseError("fn bad<T admits immutable + mutable>(value: T): T = value;");
        assertParseError("fn bad<T admits immutable + immutable>(value: T): T = value;");
    }

    private static void assertNoErrors(final String source) {
        final var result = new ResolutionService().resolveWithDiagnostics(parse(source));
        assertTrue(result.errors().toString(), result.errors().isEmpty());
    }

    private static void assertErrorContaining(final String source, final String fragment) {
        final var result = new ResolutionService().resolveWithDiagnostics(parse(source));
        final var messages = result.errors().toString();
        assertFalse("Expected an error containing '" + fragment + "' but got: " + messages,
                result.errors().isEmpty());
        assertTrue("Expected an error containing '" + fragment + "' but got: " + messages,
                messages.contains(fragment));
    }

    private static void assertParseError(final String source) {
        final var diagnostics = Parser.of(Scanner.from(source).scanTokens())
                .parseCompilationUnitWithDiagnostics("test.zn").diagnostics();
        assertFalse("Expected a parse diagnostic for: " + source, diagnostics.isEmpty());
    }

    private static List<Stmt> parse(final String source) {
        return Parser.of(Scanner.from(source).scanTokens())
                .parseCompilationUnit("test.zn").declarations();
    }
}
