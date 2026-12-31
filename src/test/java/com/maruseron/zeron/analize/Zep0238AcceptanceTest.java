package com.maruseron.zeron.analize;

import com.maruseron.zeron.CompiledStandardLibraryFixture;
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
    public void rejectsMutatingMembersAndElementPublishingOnScopedContracts() {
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
                    scoped fn iterator(): scoped &zeron.collections.Iterator<T>;
                    get(): T;
                }
                """, "outside the scoped read surface");
        assertResolutionErrorContaining("""
                contract ScopedBag<T admits mutable + scoped> {
                    scoped fn iterator(): scoped &zeron.collections.Iterator<T>;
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
                    scoped fn iterator(): scoped &zeron.collections.Iterator<T>;
                    leak(action: (T) -> T): T;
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
    public void acceptsBothReceiverVariantsOnOneContract() {
        assertNoResolutionErrors(FILE + """
                contract Bag<T admits mutable + scoped> {
                    iterator(): &zeron.collections.Iterator<T>;
                    scoped fn iterator(): scoped &zeron.collections.Iterator<T>;
                }
                class Both<T admits mutable + scoped> is Bag<T> {
                    cursor: &zeron.collections.Iterator<T>;
                    public constructor new;
                    public iterator(): &zeron.collections.Iterator<T> = this.cursor;
                    public scoped fn iterator(): scoped &zeron.collections.Iterator<T> =
                        this.cursor;
                }
                """);
    }

    @Test
    public void acceptsTheForProtocolOverScopedIteration() {
        assertNoResolutionErrors(FILE + """
                fn total(values: zeron.collections.Iterable<scoped File>): Long {
                    let mut sum = 0L;
                    for (let item in values) {
                        sum = sum + item.size();
                    }
                    return sum;
                }
                """);
        assertResolutionErrorContaining(FILE + """
                fn leak(values: zeron.collections.Iterable<scoped File>): File {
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
                import zeron.collections.List;
                class File {
                    public constructor new;
                    public scoped fn size(): Long = 1L;
                }
                fn total(values: List<scoped File>): Long {
                    let mut sum = 0L;
                    for (let item in values) {
                        sum = sum + item.size();
                    }
                    return sum + values.fold(0L, (acc, item) -> acc + item.size());
                }
                fn hasLarge(values: List<scoped File>): Boolean =
                    values.any(item -> item.size() > 10L);
                fn allPositive(values: List<scoped File>): Boolean =
                    values.all(item -> item.size() > 0L);
                fn countValues(values: List<scoped File>): Int = values.count();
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
    public void resolvesSetAndMapViewsThroughTheScopedSurface() {
        assertNoResolutionErrors("""
                import zeron.collections.HashMap;
                import zeron.collections.HashSet;
                import zeron.collections.SortedMap;
                import zeron.collections.SortedSet;
                fn useSet(values: HashSet<Int>): Int {
                    let view = values.view();
                    let mut total = 0;
                    for (let item in view) total += item;
                    if (view.contains(1)) total += 1;
                    return total + view.size;
                }
                fn orderedSet(values: SortedSet<Int>): Int {
                    let view = values.view();
                    let first = view.first();
                    let last = view.last();
                    let size = view.size;
                    return size;
                }
                fn useMap(entries: HashMap<Int, String>): Int {
                    let view = entries.view();
                    let mut count = 0;
                    for (let entry in view) {
                        let key = entry.fst;
                        let value = entry.snd;
                        count += 1;
                    }
                    if (view.containsKey(1)) count += 1;
                    let found = view.get(1);
                    if (found.isSome()) count += 1;
                    return count;
                }
                fn orderedMap(entries: SortedMap<Int, String>): Int {
                    let view = entries.view();
                    let first = view.first();
                    let last = view.last();
                    let key = view.firstKey();
                    return view.size;
                }
                """);
        assertResolutionErrorContaining("""
                import zeron.collections.HashSet;
                fn tamper(values: HashSet<Int>): Boolean {
                    let view = values.view();
                    return view.add(1);
                }
                """, "Unknown method: 'add'");
        assertResolutionErrorContaining("""
                import zeron.collections.HashMap;
                fn tamper(entries: HashMap<Int, String>): Unit {
                    let view = entries.view();
                    view.put(1, "no");
                }
                """, "Unknown method: 'put'");
    }

    @Test
    public void resolvesViewMapAndFilterWithReceiverTiedResults() {
        assertNoResolutionErrors("""
                import zeron.collections.ArrayList;
                import zeron.collections.ArrayDeque;
                import zeron.collections.LinkedList;
                import zeron.collections.ConsList;
                class File {
                    public constructor new;
                    public scoped fn size(): Long = 1L;
                }
                fn transformList(list: ArrayList<File>): Long {
                    let view = list.view();
                    let filtered = view.filter(f -> f.size() > 0L);
                    return filtered.fold(0L, (acc, f) -> acc + f.size());
                }
                fn countMapped(list: ArrayList<File>): Int {
                    let view = list.view();
                    return view.map(f -> f.size()).count();
                }
                fn transformDeque(values: ArrayDeque<File>): Int {
                    let view = values.view();
                    let mapped = view.map(f -> f.size());
                    let filtered = view.filter(f -> f.size() > 0L);
                    return filtered.count() + mapped.size;
                }
                fn transformLinked(values: LinkedList<File>): Int {
                    let view = values.view();
                    return view.filter(f -> f.size() > 0L).count();
                }
                fn transformCons(values: ConsList<File>): Int {
                    let view = values.view();
                    let mapped = view.map(f -> f.size());
                    return mapped.filter(size -> size > 0L).count();
                }
                """);
        assertResolutionErrorContaining("""
                import zeron.collections.ArrayList;
                import zeron.collections.ArrayListView;
                class File {
                    public constructor new;
                    public scoped fn size(): Long = 1L;
                }
                fn leakFilter(list: ArrayList<File>): ArrayListView<File> {
                    let view = list.view();
                    return view.filter(f -> f.size() > 0L);
                }
                """, "escapes through the return type");
        assertResolutionErrorContaining("""
                import zeron.collections.HashMap;
                fn leakValue(entries: HashMap<Int, String>): String {
                    let view = entries.view();
                    for (let entry in view) return entry.snd;
                    return "";
                }
                """, "escapes through the return type");
    }

    @Test
    public void compilesAndRunsSetAndMapViews() throws Exception {
        final var suffix = java.util.UUID.randomUUID().toString().replace("-", "");
        final var program = "Zep0238Maps" + suffix;
        final var source = """
                import zeron.collections.HashMap;
                import zeron.collections.HashSet;
                fn sumSet(values: HashSet<Int>): Int {
                    let view = values.view();
                    let mut total = 0;
                    for (let item in view) total += item;
                    if (view.contains(1)) total += 10;
                    return total + view.size;
                }
                fn sumMap(entries: HashMap<Int, String>): Int {
                    let view = entries.view();
                    let mut total = 0;
                    for (let entry in view) total += entry.fst;
                    if (view.containsKey(2)) total += 100;
                    if (view.get(2).isSome()) total += 1000;
                    return total;
                }
                fn makeAndRun(): Int {
                    let set = HashSet<Int>.empty();
                    set.add(1);
                    set.add(2);
                    let map = HashMap<Int, String>.empty();
                    map.put(1, "a");
                    map.put(2, "bb");
                    return sumSet(set) * 10000 + sumMap(map);
                }
                """;
        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    java.util.List.of(parseUnit(source)), program, "");
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {java.nio.file.Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                final var generated = loader.loadClass(program);
                org.junit.Assert.assertEquals(
                        151103, generated.getMethod("makeAndRun").invoke(null));
            }
        } finally {
            java.nio.file.Files.deleteIfExists(java.nio.file.Path.of("dist", program + ".class"));
        }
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
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    java.util.List.of(parseUnit(source)), program, "");
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {java.nio.file.Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                final var generated = loader.loadClass(program);
                assertTrue(java.util.Arrays.toString(generated.getMethods()).contains("makeAndSum"));
                org.junit.Assert.assertEquals(
                        15, generated.getMethod("makeAndSum").invoke(null));
            }
        } finally {
            java.nio.file.Files.deleteIfExists(java.nio.file.Path.of("dist", program + ".class"));
        }
    }

    @Test
    public void viewCursorsFailFastOnStructuralMutation() throws Exception {
        final var suffix = java.util.UUID.randomUUID().toString().replace("-", "");
        final var program = "Zep0238Mutation" + suffix;
        final var source = """
                import zeron.collections.ArrayDeque;
                import zeron.collections.ArrayList;
                import zeron.collections.HashMap;
                import zeron.collections.HashSet;
                import zeron.collections.LinkedList;
                import zeron.collections.SortedMap;
                import zeron.collections.SortedSet;

                fn mutateArrayList(): Int {
                    let values = ArrayList<Int>.of(1, 2, 3);
                    let view = values.view();
                    let mut total = 0;
                    for (let value in view) {
                        total += value;
                        values.add(4);
                    }
                    return total;
                }

                fn mutateArrayDeque(): Int {
                    let values = ArrayDeque<Int>.of(1, 2, 3);
                    let view = values.view();
                    let mut total = 0;
                    for (let value in view) {
                        total += value;
                        values.add(4);
                    }
                    return total;
                }

                fn mutateLinkedList(): Int {
                    let values = LinkedList<Int>.of(1, 2, 3);
                    let view = values.view();
                    let mut total = 0;
                    for (let value in view) {
                        total += value;
                        values.add(4);
                    }
                    return total;
                }

                fn mutateHashSet(): Int {
                    let values = HashSet<Int>.of(1, 2, 3);
                    let view = values.view();
                    let mut total = 0;
                    for (let value in view) {
                        total += value;
                        values.add(4);
                    }
                    return total;
                }

                fn mutateSortedSet(): Int {
                    let values = SortedSet<Int>.empty();
                    values.add(1);
                    values.add(2);
                    values.add(3);
                    let view = values.view();
                    let mut total = 0;
                    for (let value in view) {
                        total += value;
                        values.add(4);
                    }
                    return total;
                }

                fn mutateHashMap(): Int {
                    let values = HashMap<Int, String>.empty();
                    values.put(1, "a");
                    values.put(2, "b");
                    values.put(3, "c");
                    let view = values.view();
                    let mut total = 0;
                    for (let entry in view) {
                        total += entry.fst;
                        values.put(4, "d");
                    }
                    return total;
                }

                fn mutateSortedMap(): Int {
                    let values = SortedMap<Int, String>.empty();
                    values.put(1, "a");
                    values.put(2, "b");
                    values.put(3, "c");
                    let view = values.view();
                    let mut total = 0;
                    for (let entry in view) {
                        total += entry.fst;
                        values.put(4, "d");
                    }
                    return total;
                }

                fn mutateBaseIterator(): Int {
                    let values = ArrayList<Int>.of(1, 2, 3);
                    let mut total = 0;
                    for (let value in values) {
                        total += value;
                        values.add(4);
                    }
                    return total;
                }

                fn replaceWithoutMutation(): Int {
                    let values = ArrayList<Int>.of(1, 2, 3);
                    let view = values.view();
                    let mut total = 0;
                    for (let value in view) {
                        total += value;
                        if (value == 1) values.set(1, 9);
                    }
                    return total;
                }
                """;
        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    java.util.List.of(parseUnit(source)), program, "");
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {java.nio.file.Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                final var generated = loader.loadClass(program);
                for (final var method : java.util.List.of(
                        "mutateArrayList",
                        "mutateArrayDeque",
                        "mutateLinkedList",
                        "mutateHashSet",
                        "mutateSortedSet",
                        "mutateHashMap",
                        "mutateSortedMap",
                        "mutateBaseIterator")) {
                    final var failure = org.junit.Assert.assertThrows(
                            java.lang.reflect.InvocationTargetException.class,
                            () -> generated.getMethod(method).invoke(null));
                    assertTrue(method + ": " + failure.getCause(), failure.getCause() instanceof IllegalStateException);
                    org.junit.Assert.assertEquals(
                            method,
                            "A collection was modified during iteration.",
                            failure.getCause().getMessage());
                }
                org.junit.Assert.assertEquals(
                        13, generated.getMethod("replaceWithoutMutation").invoke(null));
            }
        } finally {
            java.nio.file.Files.deleteIfExists(java.nio.file.Path.of("dist", program + ".class"));
        }
    }

    @Test
    public void stdlibProvidesMergedCollectionContractsWithScopedViews() {
        assertNoResolutionErrors("""
                import zeron.collections.Iterable;
                import zeron.collections.List;
                import zeron.collections.RandomAccess;
                import zeron.collections.Sequenced;
                import zeron.collections.Sized;
                fn sizeOf<T admits mutable + scoped>(values: List<T>): Int = values.size;
                fn firstOf(values: Sequenced<Int>): zeron.lang.Option<Int> =
                    values.first();
                fn atOf(values: RandomAccess<Int>): zeron.lang.Option<Int> =
                    values.at(0);
                fn iterate(values: Iterable<scoped Int>): Int {
                    let mut total = 0;
                    for (let item in values) total += item;
                    return total;
                }
                fn sized(values: Sized<Int>): Int = values.size;
                """);
    }

    private static void assertNoResolutionErrors(final String source) {
        final var result =
                CompiledStandardLibraryFixture.resolveUnitsWithDiagnostics(java.util.List.of(parseUnit(source)));
        assertTrue(result.errors().toString(), result.errors().isEmpty());
    }

    private static void assertResolutionErrorContaining(final String source, final String fragment) {
        final var result =
                CompiledStandardLibraryFixture.resolveUnitsWithDiagnostics(java.util.List.of(parseUnit(source)));
        final var messages = result.errors().toString();
        assertFalse(
                "Expected a resolution error for: " + source, result.errors().isEmpty());
        assertTrue("Expected an error containing '" + fragment + "' but got: " + messages, messages.contains(fragment));
    }

    private static com.maruseron.zeron.ast.CompilationUnit parseUnit(final String source) {
        return Parser.of(Scanner.from(source).scanTokens())
                .parseCompilationUnitWithDiagnostics("test.zn")
                .compilationUnit();
    }
}
