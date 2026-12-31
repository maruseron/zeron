package com.maruseron.zeron.analize;

import com.maruseron.zeron.CompiledStandardLibraryFixture;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.scan.Scanner;

import org.junit.Test;

import java.util.UUID;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/// ZEP-0227 validation: generic scoped methods, borrow observations, carrier/cursor shapes, and
/// cursor-state mutators.
public final class Zep0227AcceptanceTest {
    @Test
    public void acceptsGenericScopedReceiverTiedMethodsAndConformance() {
        assertNoResolutionErrors("""
                class Reader {
                    public constructor new;
                    public scoped fn size(): Long = 1L;
                }
                class Box<T> {
                    reader: &Reader;
                    private constructor new;
                    public constructor of(reader: &Reader) = Box.new(reader);
                    public scoped fn view(): scoped &Reader = this.reader;
                }
                contract Counted<T> {
                    scoped fn count(): Long;
                }
                class CountBox<T> is Counted<T> {
                    public constructor new;
                    public scoped fn count(): Long = 0L;
                }
                extension <T> Array<T> {
                    public scoped fn probe(): Long = 0L;
                }
                """);
    }

    @Test
    public void acceptsBorrowPropertyObservationsAndRejectsElementPublishing() {
        assertNoResolutionErrors("""
                class File {
                    public constructor new;
                }
                class Box<T admits scoped> {
                    head: T;
                    tail: Array<T>;
                    private constructor new;
                    public constructor of(first: T, rest: T...) = Box.new(first, rest);
                    public borrow property size: Int = 1;
                    public borrow fn first(): T = this.head;
                }
                fn use(box: Box<scoped File>): Int = box.size;
                """);
        assertResolutionErrorContaining("""
                class File {
                    public constructor new;
                }
                class Box<T admits scoped> {
                    head: T;
                    tail: Array<T>;
                    private constructor new;
                    public constructor of(first: T, rest: T...) = Box.new(first, rest);
                    public property item: T = this.head;
                }
                """, "element-publishing property");
    }

    @Test
    public void acceptsCursorShapesAndRejectsEffectfulCloseOrForeignCarriers() {
        assertNoResolutionErrors("""
                effect DisposeFailure {}
                type Step<T admits nullable + mutable + scoped> =
                      Yield(value: T)
                    | Done;
                contract Cursor<T admits nullable + mutable + scoped> {
                    scoped fn isDone(): Boolean;
                    scoped mut next(): Step<T>;
                    scoped mut close(): Unit;
                    scoped mut cancel(): Unit performs DisposeFailure;
                }
                """);
        assertResolutionErrorContaining("""
                effect DisposeFailure {}
                contract BadCursor<T admits nullable + mutable + scoped> {
                    scoped fn isDone(): Boolean;
                    scoped mut next(): Option<T>;
                    scoped mut close(): Unit performs DisposeFailure;
                }
                """, "a mutating member");
        assertResolutionErrorContaining("""
                type Wrapper<T admits scoped> = Wrap(value: T);
                class Box<T admits scoped> {
                    head: T;
                    tail: Array<T>;
                    private constructor new;
                    public constructor of(first: T, rest: T...) = Box.new(first, rest);
                    public next(): Wrapper<T> = Wrapper.Wrap(this.head);
                }
                """, "returns a derived element type");
    }

    @Test
    public void compilesScopedOptionExtensionsWithIndependentResults() {
        final var source = """
                import zeron.lang.Option;
                class File {
                    public constructor new;
                    public scoped fn size(): Long = 1L;
                }
                fn mapped(option: Option<scoped File>): Option<Long> =
                    option.map(file -> file.size());
                fn folded(option: Option<scoped File>): Long =
                    option.fold(file -> file.size(), () -> 0L);
                """;
        CompiledStandardLibraryFixture.compilationService(
                        parse(source),
                        "Zep0227Option" + UUID.randomUUID().toString().replace("-", ""))
                .resolve();
    }

    private static void assertNoResolutionErrors(final String source) {
        final var result = new ResolutionService().resolveWithDiagnostics(parse(source));
        assertTrue(result.errors().toString(), result.errors().isEmpty());
    }

    private static void assertResolutionErrorContaining(final String source, final String fragment) {
        final var result = new ResolutionService().resolveWithDiagnostics(parse(source));
        final var messages = result.errors().toString();
        assertFalse(
                "Expected a resolution error for: " + source, result.errors().isEmpty());
        assertTrue("Expected an error containing '" + fragment + "' but got: " + messages, messages.contains(fragment));
    }

    private static java.util.List<com.maruseron.zeron.ast.Stmt> parse(final String source) {
        return Parser.of(Scanner.from(source).scanTokens())
                .parseCompilationUnitWithDiagnostics("test.zn")
                .compilationUnit()
                .declarations();
    }
}
