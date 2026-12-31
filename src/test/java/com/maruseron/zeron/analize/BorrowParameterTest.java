package com.maruseron.zeron.analize;

import com.maruseron.zeron.CompiledStandardLibraryFixture;
import com.maruseron.zeron.ast.ParseResult;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.domain.ParameterMode;
import com.maruseron.zeron.domain.ZeronLibraryIndex;
import com.maruseron.zeron.scan.Scanner;

import org.junit.Test;

import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/// ZEP-0236: `borrow` parameter modes, call-time lending and sealing, call-scoped closures,
/// function-mode compatibility, and container filtering.
public final class BorrowParameterTest {
    private static final String BOX = """
            class Box {
                value: Int;
                public constructor new;
                public borrow fn read(): Int = this.value;
                public once fn take(): Int = this.value;
            }
            fn observe(box: borrow Box): Int = box.read();
            """;

    @Test
    public void lendingLeavesTheCallerBindingUsable() {
        assertNoResolutionErrors(BOX + """
                fn use(box: Box): Int {
                    let observed = observe(box);
                    let taken = box.take();
                    return observed + taken;
                }
                """);
    }

    @Test
    public void rejectsBorrowingAConsumedBinding() {
        assertResolutionErrorContaining(BOX + """
                fn use(box: Box): Int {
                    let taken = box.take();
                    return observe(box);
                }
                """, "already consumed and cannot be borrowed");
    }

    @Test
    public void rejectsSealingViolationsInsideABorrowedParameter() {
        assertResolutionErrorContaining(BOX + """
                class Holder {
                    box: Box;
                    public constructor new;
                }
                fn leak(box: borrow Box): Box = box;
                """, "cannot be returned");
        assertResolutionErrorContaining(BOX + """
                class Holder {
                    box: Box;
                    public constructor new;
                    public mut store(box: Box): Unit { this.box = box; }
                }
                fn leak(box: borrow Box, holder: &Holder): Unit = holder.store(box);
                """, "cannot be passed to an ordinary parameter");
        assertResolutionErrorContaining(BOX + """
                fn consume(box: once Box): Int = box.take();
                fn leak(box: borrow Box): Int = consume(box);
                """, "cannot be passed to a 'once' parameter");
        assertResolutionErrorContaining(BOX + """
                fn leak(box: borrow Box): Int = box.take();
                """, "cannot be consumed");
    }

    @Test
    public void allowsOrdinaryObservationAndMutationThroughABorrowedReference() {
        assertNoResolutionErrors(BOX + """
                fn readOnly(box: borrow Box): Int = box.read();
                """);
        assertNoResolutionErrors("""
                class Counter {
                    count: Int = 0;
                    public constructor new;
                    public mut bump(): Unit { this.count = this.count + 1; }
                    public borrow fn value(): Int = this.count;
                }
                fn bump(counter: borrow &Counter): Unit = counter.bump();
                fn use(counter: &Counter): Int {
                    bump(counter);
                    return counter.value();
                }
                """);
        assertResolutionErrorContaining("""
                class Counter {
                    count: Int = 0;
                    public constructor new;
                    public mut bump(): Unit { this.count = this.count + 1; }
                }
                fn leak(counter: borrow &Counter): &Counter = counter;
                """, "cannot be returned");
    }

    @Test
    public void callScopedClosureMayBeInvokedAndLentButNotEscape() {
        final var prefix = """
                class Box {
                    public constructor new;
                    public borrow fn isOpen(): Boolean = true;
                }
                fn runPredicate(predicate: (Int) -> Boolean): Boolean = predicate(0);
                fn guard(predicate: borrow (Int) -> Boolean): Boolean = predicate(0);
                class Holder {
                    predicate: (Int) -> Boolean?;
                    public constructor new;
                    public mut store(predicate: (Int) -> Boolean): Unit {
                        this.predicate = predicate;
                    }
                }
                """;
        assertNoResolutionErrors(prefix + """
                fn use(box: borrow Box, holder: &Holder): Boolean {
                    let closure: (Int) -> Boolean = (ignored) -> box.isOpen();
                    let direct = closure(0);
                    let lent = guard(closure);
                    holder.store((ignored) -> ignored > 0);
                    return direct and lent;
                }
                """);
        assertResolutionErrorContaining(prefix + """
                fn leak(box: borrow Box): (Int) -> Boolean {
                    let closure: (Int) -> Boolean = (ignored) -> box.isOpen();
                    return closure;
                }
                """, "call-scoped");
        assertResolutionErrorContaining(prefix + """
                fn leak(box: borrow Box): Boolean {
                    let closure: (Int) -> Boolean = (ignored) -> box.isOpen();
                    return runPredicate(closure);
                }
                """, "call-scoped");
        assertResolutionErrorContaining(prefix + """
                fn leak(box: borrow Box, holder: &Holder): Unit {
                    holder.store((ignored) -> box.isOpen());
                }
                """, "call-scoped");
    }

    @Test
    public void comparesParameterModesWithTheSafeBorrowEdge() {
        assertNoResolutionErrors("""
                class Box {
                    public constructor new;
                }
                fn borrows(predicate: (borrow Box) -> Boolean): Unit = ();
                fn ordinary(predicate: (Box) -> Boolean): Unit = ();
                fn use(predicate: (borrow Box) -> Boolean): Unit {
                    ordinary(predicate);
                }
                """);
        assertResolutionErrorContaining("""
                class Box {
                    public constructor new;
                }
                fn borrows(predicate: (borrow Box) -> Boolean): Unit = ();
                fn use(predicate: (Box) -> Boolean): Unit {
                    borrows(predicate);
                }
                """, "'borrow'");
        assertResolutionErrorContaining("""
                class Box {
                    public constructor new;
                }
                fn borrows(predicate: (borrow Box) -> Boolean): Unit = ();
                fn use(predicate: (Box) -> Boolean): Unit {
                    borrows(predicate);
                }
                """, "invariant");
    }

    @Test
    public void contractAndOverrideMembersMustAgreeOnParameterModes() {
        assertNoResolutionErrors("""
                class Box {
                    public constructor new;
                }
                contract Reader {
                    read(box: borrow Box): Boolean;
                }
                class Impl is Reader {
                    public constructor new;
                    public read(box: borrow Box): Boolean = true;
                }
                """);
        assertResolutionErrorContaining("""
                class Box {
                    public constructor new;
                }
                contract Reader {
                    read(box: borrow Box): Boolean;
                }
                class Impl is Reader {
                    public constructor new;
                    public read(box: Box): Boolean = true;
                }
                """, "must also declare 'borrow'");
    }

    @Test
    public void acceptsAndCallsBorrowPredicateFilterShapes() {
        assertNoResolutionErrors("""
                class File {
                    public constructor new;
                }
                class FrozenList<T admits scoped> {
                    head: T;
                    tail: Array<T>;
                    private constructor new;
                    public constructor of(first: T, rest: T...) = FrozenList.new(first, rest);
                    public filter(predicate: (T) -> Boolean): FrozenList<T> =
                        FrozenList.of(this.head);
                }
                class AffineList<T admits once> {
                    head: T;
                    tail: Array<T>;
                    private constructor new;
                    public constructor of(first: T, rest: T...) = AffineList.new(first, rest);
                    public once fn filter(predicate: (borrow once T) -> Boolean): AffineList<T> =
                        AffineList.of(this.head);
                }
                fn filtered(list: FrozenList<File>): FrozenList<File> =
                    list.filter((file) -> true);
                fn affineFiltered(list: once AffineList<File>): AffineList<File> =
                    list.filter((file) -> true);
                """);
    }

    @Test
    public void lowersAffineFilterCopyAndDropPaths() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var container = "FilterList" + suffix;
        final var program = "FilterMain" + suffix;
        final var source = """
                class Cell<T> {
                    value: T;
                    next: Cell<T>?;
                    public constructor new;
                    public once fn take(): T = this.value;
                }
                class %s<T admits once> {
                    head: Cell<T>?;
                    count: Int;
                    private constructor new;
                    public constructor of(first: T, rest: T...) = %s.new(Cell.new(first, null), 1);
                    public constructor empty() = %s.new(null, 0);
                    public borrow fn size(): Int = this.count;
                    public borrow fn isEmpty(): Boolean = this.count == 0;
                    public once fn filter(predicate: (borrow once T) -> Boolean): %s<T> {
                        let cell = this.head;
                        if (cell == null) return %s.empty();
                        let value = cell.take();
                        if (predicate(value)) return %s.new(Cell.new(value, null), 1);
                        return %s.empty();
                    }
                }
                fn keptSize(): Int {
                    let list = %s.of(4);
                    let kept = list.filter((value) -> value > 0);
                    return kept.size();
                }
                fn droppedEmpty(): Boolean {
                    let list = %s.of(4);
                    let dropped = list.filter((value) -> value < 0);
                    return dropped.isEmpty();
                }
                """.formatted(
                        container, container, container, container, container, container, container, container,
                        container, container);
        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(parseWithDiagnostics(source).compilationUnit()), program, "");
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new URL[] {Path.of("dist").toUri().toURL()}, getClass().getClassLoader())) {
                final var generated = loader.loadClass(program);
                assertEquals(1, generated.getMethod("keptSize").invoke(null));
                assertEquals(true, generated.getMethod("droppedEmpty").invoke(null));
            }
        } finally {
            Files.deleteIfExists(Path.of("dist", program + ".class"));
            Files.deleteIfExists(Path.of("dist", container + ".class"));
            Files.deleteIfExists(Path.of("dist", "Cell.class"));
        }
    }

    @Test
    public void apiIndexRoundTripsPerParameterModes() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "borrowindex" + suffix;
        final var libraryOutput = Files.createTempDirectory(Path.of("target"), "zeron-borrow-index-");
        final var library = Parser.of(
                        Scanner.from("""
                package %s;
                public class Box {
                    public constructor new;
                }
                public fn keep(predicate: (borrow Box) -> Boolean, box: once Box): Boolean = true;
                public class AffineList<T admits once> {
                    head: T;
                    tail: Array<T>;
                    private constructor new;
                    public constructor of(first: T, rest: T...) = AffineList.new(first, rest);
                    public once fn filter(predicate: (borrow once T) -> Boolean): AffineList<T> =
                        AffineList.of(this.head);
                }
                """.formatted(libraryPackage)).scanTokens())
                .parseCompilationUnitWithDiagnostics("Library.zn");
        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(library.compilationUnit()),
                    libraryPackage + ".Api",
                    libraryPackage,
                    List.of(),
                    true,
                    List.of(),
                    libraryOutput);
            compiler.resolve();
            compiler.compile();
            final var index = ZeronLibraryIndex.readFromDirectory(libraryOutput);
            final var keep = index.declarations().stream()
                    .filter(ZeronLibraryIndex.FunctionExport.class::isInstance)
                    .map(ZeronLibraryIndex.FunctionExport.class::cast)
                    .filter(export -> export.qualifiedName().endsWith(".keep"))
                    .findFirst()
                    .orElseThrow();
            assertEquals(ParameterMode.ORDINARY, keep.signature().parameterMode(0));
            assertEquals(ParameterMode.ONCE, keep.signature().parameterMode(1));
            final var callback = (com.maruseron.zeron.domain.FunctionDescriptor)
                    keep.signature().parameters().getFirst();
            assertEquals(ParameterMode.BORROW, callback.parameterMode(0));
            final var container = index.declarations().stream()
                    .filter(ZeronLibraryIndex.ClassExport.class::isInstance)
                    .map(ZeronLibraryIndex.ClassExport.class::cast)
                    .filter(export -> export.qualifiedName().endsWith(".AffineList"))
                    .findFirst()
                    .orElseThrow();
            final var filter = container.methods().stream()
                    .filter(method -> method.name().equals("filter"))
                    .findFirst()
                    .orElseThrow();
            final var predicate = (com.maruseron.zeron.domain.FunctionDescriptor)
                    filter.signature().parameters().getFirst();
            assertEquals(ParameterMode.BORROW, predicate.parameterMode(0));
            assertTrue(predicate.isBorrowOnceParameter(0));
        } finally {
            deleteTree(Path.of("dist"));
            deleteTree(libraryOutput);
        }
    }

    @Test
    public void rejectsAnOrdinaryPredicateOnAnAffineContainer() {
        assertResolutionErrorContaining("""
                class File {
                    public constructor new;
                }
                class AffineList<T admits once> {
                    head: T;
                    tail: Array<T>;
                    private constructor new;
                    public constructor of(first: T, rest: T...) = AffineList.new(first, rest);
                    public once fn filter(predicate: (T) -> Boolean): AffineList<T> =
                        AffineList.of(this.head);
                }
                """, "requires a 'borrow' predicate");
    }

    @Test
    public void rejectsBorrowInExternalHostSignatures() {
        final var result = Parser.of(Scanner.from("""
                class Box {
                    public constructor new;
                }
                public external fn take(box: borrow Box): Unit;
                """).scanTokens()).parseCompilationUnitWithDiagnostics("test.zn");
        assertTrue(result.diagnostics().toString().contains("external (host) signature"));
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

    private static List<Stmt> parse(final String source) {
        return parseWithDiagnostics(source).compilationUnit().declarations();
    }

    private static ParseResult parseWithDiagnostics(final String source) {
        final ParseResult result =
                Parser.of(Scanner.from(source).scanTokens()).parseCompilationUnitWithDiagnostics("test.zn");
        assertTrue(result.diagnostics().toString(), result.diagnostics().isEmpty());
        return result;
    }

    private static void deleteTree(final Path path) throws Exception {
        if (!Files.exists(path)) return;
        try (final var entries = Files.walk(path)) {
            for (final var entry :
                    entries.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(entry);
            }
        }
    }
}
