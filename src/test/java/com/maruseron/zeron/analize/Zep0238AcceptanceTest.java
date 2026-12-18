package com.maruseron.zeron.analize;

import com.maruseron.zeron.StandardLibrary;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.scan.Scanner;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/// ZEP-0238 validation: scoped refinement contracts, view shapes, and the base-plus-refinement
/// `for` protocol.
public final class Zep0238AcceptanceTest {
    private static final String FILE = """
            class File {
                public constructor new;
                public scoped fn size(): Long = 1L;
            }
            """;

    @Test
    public void acceptsTheRefinementContractFamily() {
        assertNoResolutionErrors("""
                contract ScopedBag<T admits mutable + scoped> {
                    scoped fn iterator(): scoped &zeron.collections.Iterator<T>;
                }
                contract ScopedAt<T admits mutable + scoped> {
                    at(index: Int): zeron.lang.Option<T>;
                }
                contract ScopedCounted<T admits mutable + scoped> requires ScopedBag<T> {
                    property size: Int;
                }
                contract ScopedSequence<T admits mutable + scoped>
                    requires ScopedBag<T> + ScopedCounted<T> { }
                contract ScopedEnds<T admits mutable + scoped> {
                    first(): zeron.lang.Option<T>;
                    last(): zeron.lang.Option<T>;
                }
                """);
    }

    @Test
    public void rejectsMutatingMembersAndElementPublishingOnRefinements() {
        assertResolutionErrorContaining("""
                contract ScopedBag<T admits mutable + scoped> {
                    mut add(value: T): Boolean;
                }
                """, "a mutating member");
        assertResolutionErrorContaining("""
                contract ScopedBag<T admits mutable + scoped> {
                    property head: T;
                }
                """, "an element-publishing property");
        assertResolutionErrorContaining("""
                contract ScopedBag<T admits mutable + scoped> {
                    get(): T;
                }
                """, "outside the scoped read surface");
        assertResolutionErrorContaining("""
                contract ScopedBag<T admits mutable + scoped> {
                    keepAll(): ScopedBag<T>;
                }
                """, "outside the scoped read surface");
    }

    @Test
    public void acceptsCarrierCursorAndCallbackReadMembers() {
        assertNoResolutionErrors("""
                contract ScopedBag<T admits mutable + scoped> {
                    scoped fn iterator(): scoped &zeron.collections.Iterator<T>;
                }
                contract ScopedReads<T admits mutable + scoped> {
                    at(index: Int): zeron.lang.Option<T>;
                    first(): zeron.lang.Option<T>;
                    contains(value: T): Boolean;
                    forEach(action: (scoped T) -> Unit): Unit;
                    fold<R admits mutable>(initial: R, combine: (R, scoped T) -> R): R;
                }
                """);
        assertResolutionErrorContaining("""
                contract ScopedReads<T admits mutable + scoped> {
                    forEach(action: (T) -> Unit): Unit;
                }
                """, "outside the scoped read surface");
    }

    @Test
    public void acceptsAViewAndRejectsWritesThroughIt() {
        assertNoResolutionErrors(FILE + """
                contract ScopedBag<T admits mutable + scoped> {
                    scoped fn iterator(): scoped &zeron.collections.Iterator<T>;
                }
                class ArrayListView<T admits mutable + scoped> is ScopedBag<T> {
                    source: Array<T>;
                    cursor: &zeron.collections.Iterator<T>;
                    private constructor new;
                    public constructor of(
                        source: Array<T>,
                        cursor: &zeron.collections.Iterator<T>
                    ) = ArrayListView<T>.new(source, cursor);
                    public scoped fn iterator(): scoped &zeron.collections.Iterator<T> =
                        this.cursor;
                }
                """);
        assertResolutionErrorContaining(FILE + """
                contract ScopedBag<T admits mutable + scoped> {
                    scoped fn iterator(): scoped &zeron.collections.Iterator<T>;
                }
                class ArrayListView<T admits mutable + scoped> is ScopedBag<T> {
                    source: Array<T>;
                    cursor: &zeron.collections.Iterator<T>;
                    private constructor new;
                    public constructor of(
                        source: Array<T>,
                        cursor: &zeron.collections.Iterator<T>
                    ) = ArrayListView<T>.new(source, cursor);
                    public scoped fn iterator(): scoped &zeron.collections.Iterator<T> =
                        this.cursor;
                    public mut add(value: T): Boolean = false;
                }
                """, "a mutating member");
        assertResolutionErrorContaining(FILE + """
                contract ScopedBag<T admits mutable + scoped> {
                    scoped fn iterator(): scoped &zeron.collections.Iterator<T>;
                }
                class ArrayListView<T admits mutable + scoped> is ScopedBag<T> {
                    source: Array<T>;
                    cursor: &zeron.collections.Iterator<T>;
                    private constructor new;
                    public constructor of(
                        source: Array<T>,
                        cursor: &zeron.collections.Iterator<T>
                    ) = ArrayListView<T>.new(source, cursor);
                    public scoped fn iterator(): scoped &zeron.collections.Iterator<T> =
                        this.cursor;
                    public get(): T = this.source[0];
                }
                """, "publishes the element");
    }

    @Test
    public void rejectsImplementingBothBaseAndRefinementContracts() {
        assertResolutionErrorContaining(FILE + """
                contract BaseBag<T admits mutable> {
                    iterator(): &zeron.collections.Iterator<T>;
                }
                contract ScopedBaseBag<T admits mutable + scoped> {
                    scoped fn iterator(): scoped &zeron.collections.Iterator<T>;
                }
                class Both<T admits mutable + scoped>
                    is BaseBag<T>, ScopedBaseBag<T> {
                    cursor: &zeron.collections.Iterator<T>;
                    public constructor new;
                    public iterator(): &zeron.collections.Iterator<T> = this.cursor;
                    public scoped fn iterator(): scoped &zeron.collections.Iterator<T> =
                        this.cursor;
                }
                """, "cannot implement both base contract");
    }

    @Test
    public void acceptsTheForProtocolOverTheScopedRefinement() {
        assertNoResolutionErrors(FILE + """
                fn total(values: zeron.collections.ScopedIterable<scoped File>): Long {
                    let mut sum = 0L;
                    for (let item in values) {
                        sum = sum + item.size();
                    }
                    return sum;
                }
                """);
        assertResolutionErrorContaining(FILE + """
                fn leak(values: zeron.collections.ScopedIterable<scoped File>): File {
                    for (let item in values) {
                        return item;
                    }
                    return null;
                }
                """, "escapes through the return type");
    }

    @Test
    public void keepsTheBaseIterableLoopUnscoped() {
        assertNoResolutionErrors("""
                class Source is zeron.collections.Iterable<Int> {
                    cursor: &zeron.collections.Iterator<Int>;
                    public constructor of(cursor: &zeron.collections.Iterator<Int>) =
                        Source.new(cursor);
                    public iterator(): &zeron.collections.Iterator<Int> = this.cursor;
                }
                fn total(values: Source): Int {
                    let mut sum = 0;
                    for (let item in values) {
                        sum = sum + item;
                    }
                    return sum;
                }
                """);
    }

    @Test
    public void resolvesTheStdlibViewsThroughTheScopedSurface() {
        assertNoResolutionErrors("""
                import zeron.collections.ArrayList;
                import zeron.collections.ScopedList;
                class File {
                    public constructor new;
                    public scoped fn size(): Long = 1L;
                }
                fn total(values: ScopedList<scoped File>): Long {
                    let mut sum = 0L;
                    for (let item in values) {
                        sum = sum + item.size();
                    }
                    return sum + values.fold(0L, (acc, item) -> acc + item.size());
                }
                fn hasLarge(values: ScopedList<scoped File>): Boolean =
                    values.any(item -> item.size() > 10L);
                fn allPositive(values: ScopedList<scoped File>): Boolean =
                    values.all(item -> item.size() > 0L);
                fn countValues(values: ScopedList<scoped File>): Int = values.count();
                fn fromList(list: ArrayList<File>): Long {
                    let view = list.view();
                    return total(view);
                }
                fn fromView(list: ArrayList<File>): Long {
                    let view = list.view();
                    let mut sum = 0L;
                    for (let item in view) {
                        sum = sum + item.size();
                    }
                    return sum;
                }
                """);
        assertResolutionErrorContaining("""
                import zeron.collections.ArrayList;
                class File {
                    public constructor new;
                }
                fn tamper(list: ArrayList<File>): Boolean {
                    let view = list.view();
                    return view.add(File.new());
                }
                """, "Unknown method: 'add'");
        assertResolutionErrorContaining("""
                import zeron.collections.ArrayList;
                import zeron.collections.ArrayListView;
                class File {
                    public constructor new;
                }
                fn escape(list: ArrayList<File>): ArrayListView<File> {
                    let view = list.view();
                    return view;
                }
                """, "escapes through the return type");
    }

    @Test
    public void resolvesViewsForEveryAdoptedMutableCollection() {
        assertNoResolutionErrors("""
                import zeron.collections.ArrayDeque;
                import zeron.collections.ConsList;
                import zeron.collections.LinkedList;
                fn sumDeque(values: ArrayDeque<Int>): Int {
                    let view = values.view();
                    let mut sum = 0;
                    for (let item in view) sum += item;
                    return sum;
                }
                fn sumLinked(values: LinkedList<Int>): Int {
                    let view = values.view();
                    let mut sum = 0;
                    for (let item in view) sum += item;
                    return sum;
                }
                fn sumCons(values: ConsList<Int>): Int {
                    let view = values.view();
                    let mut sum = 0;
                    for (let item in view) sum += item;
                    return sum;
                }
                """);
    }

    @Test
    public void compilesAndRunsAForLoopOverAnArrayListView() throws Exception {
        final var suffix = java.util.UUID.randomUUID().toString().replace("-", "");
        final var program = "Zep0238Run" + suffix;
        final var source = """
                import zeron.collections.ArrayList;
                fn sumView(list: ArrayList<Int>): Int {
                    let view = list.view();
                    let mut sum = 0;
                    for (let value in view) {
                        sum += value;
                    }
                    return sum + view.fold(0, (acc, value) -> acc + value) + view.count();
                }
                fn makeAndSum(): Int {
                    let list = ArrayList<Int>.of(1, 2, 3);
                    return sumView(list);
                }
                """;
        try {
            final var compiler = com.maruseron.zeron.compile.CompilationService
                    .forCompilationUnits(StandardLibrary.withBundledUnits(
                            java.util.List.of(parseUnit(source))), program, "");
            compiler.resolve();
            compiler.compile();
            try (final var loader = new java.net.URLClassLoader(
                    new java.net.URL[]{java.nio.file.Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                final var generated = loader.loadClass(program);
                assertTrue(java.util.Arrays.toString(generated.getMethods()).contains("makeAndSum"));
                org.junit.Assert.assertEquals(15,
                        generated.getMethod("makeAndSum").invoke(null));
            }
        } finally {
            java.nio.file.Files.deleteIfExists(java.nio.file.Path.of("dist", program + ".class"));
        }
    }

    @Test
    public void stdlibProvidesTheScopedRefinementFamily() {
        assertNoResolutionErrors("""
                import zeron.collections.ScopedIterable;
                import zeron.collections.ScopedList;
                import zeron.collections.ScopedRandomAccess;
                import zeron.collections.ScopedSequenced;
                import zeron.collections.ScopedSized;
                fn sizeOf<T admits mutable + scoped>(values: ScopedList<T>): Int = values.size;
                fn firstOf(values: ScopedSequenced<Int>): zeron.lang.Option<Int> =
                    values.first();
                fn atOf(values: ScopedRandomAccess<Int>): zeron.lang.Option<Int> =
                    values.at(0);
                """);
    }

    private static void assertNoResolutionErrors(final String source) {
        final var result = new ResolutionService().resolveUnitsWithDiagnostics(
                StandardLibrary.withBundledUnits(java.util.List.of(parseUnit(source))));
        assertTrue(result.errors().toString(), result.errors().isEmpty());
    }

    private static void assertResolutionErrorContaining(final String source, final String fragment) {
        final var result = new ResolutionService().resolveUnitsWithDiagnostics(
                StandardLibrary.withBundledUnits(java.util.List.of(parseUnit(source))));
        final var messages = result.errors().toString();
        assertFalse("Expected a resolution error for: " + source, result.errors().isEmpty());
        assertTrue("Expected an error containing '" + fragment + "' but got: " + messages,
                messages.contains(fragment));
    }

    private static com.maruseron.zeron.ast.CompilationUnit parseUnit(final String source) {
        return Parser.of(Scanner.from(source).scanTokens())
                .parseCompilationUnitWithDiagnostics("test.zn").compilationUnit();
    }
}
