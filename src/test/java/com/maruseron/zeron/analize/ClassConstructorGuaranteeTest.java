package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.ParseResult;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.compile.ZeronLibraryIndexBuilder;
import com.maruseron.zeron.domain.ZeronLibraryIndex;
import com.maruseron.zeron.scan.Scanner;

import org.junit.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/// ZEP-0259: class-level constructor result guarantees (`once`, `scoped`, and `scoped once`).
public final class ClassConstructorGuaranteeTest {
    private static final String IMPLICIT_STREAM = """
            once class Stream {
                public once fn drain(): Unit = ();
                public borrow fn isOpen(): Boolean = true;
                public measure(): Long = 0L;
            }
            """;

    private static final String VIEW_SUPPORT = """
            class File {
                public constructor new;
            }
            contract ScopedView<T admits scoped> {
                borrow fn size(): Int;
                scoped fn size(): Int;
            }
            class FrozenList<T admits scoped> {
                head: T;
                tail: Array<T>;

                private constructor new;

                public constructor of(first: T, rest: T...) = FrozenList.new(first, rest);
                public borrow fn at(index: Int): T = this.head;
            }
            """;

    @Test
    public void parsesClassLevelGuaranteesAndEffectiveConstructorFlags() {
        final var declarations = parse("""
                public once class Stream {
                    public constructor new;
                    public constructor of(value: Int) = Stream.new();
                    public once constructor redundant(value: Int) = Stream.new();
                }
                public scoped class View<T admits scoped> {
                    source: FrozenList<T>;
                    private constructor new;
                    public constructor from(source: FrozenList<scoped T>) = View<T>.new(source);
                }
                public scoped once class OnceView<T admits scoped> {
                    source: FrozenList<T>;
                    private constructor new;
                    public constructor from(source: FrozenList<scoped T>) = OnceView<T>.new(source);
                }
                """);
        final var stream = findClass(declarations, "Stream");
        assertTrue(stream.onceConstructors());
        assertFalse(stream.scopedConstructors());
        assertTrue(stream.constructor().onceResult());
        assertFalse(stream.constructor().implicit());
        assertTrue(stream.canonicalConstructorOnceResult());
        assertTrue(stream.namedConstructors().stream()
                .allMatch(constructor -> constructor.typeDescriptor().onceResult()));

        final var view = findClass(declarations, "View");
        assertFalse(view.onceConstructors());
        assertTrue(view.scopedConstructors());
        assertFalse(view.canonicalConstructorOnceResult());
        assertFalse(view.namedConstructors().getFirst().typeDescriptor().onceResult());

        final var onceView = findClass(declarations, "OnceView");
        assertTrue(onceView.onceConstructors());
        assertTrue(onceView.scopedConstructors());
        assertTrue(onceView.canonicalConstructorOnceResult());
        assertTrue(onceView.namedConstructors().getFirst().typeDescriptor().onceResult());
    }

    @Test
    public void implicitCanonicalConstructorInOnceClassIsAffine() {
        final var declarations = parse(IMPLICIT_STREAM);
        final var stream = findClass(declarations, "Stream");
        assertTrue(stream.constructor().implicit());
        assertTrue(stream.constructor().onceResult());
        assertTrue(stream.canonicalConstructorOnceResult());

        assertNoResolutionErrors(IMPLICIT_STREAM + """
                fn run(): Unit {
                    let stream = Stream.new();
                    let alias = stream;
                    alias.drain();
                }
                """);
        assertResolutionErrorContaining(IMPLICIT_STREAM + """
                fn run(): Unit {
                    let stream = Stream.new();
                    let alias = stream;
                    stream.drain();
                }
                """, "already consumed");
        assertResolutionErrorContaining(IMPLICIT_STREAM + """
                fn run(): Unit {
                    let stream = Stream.new();
                    let mut kept = stream;
                }
                """, "immutable 'let'");
        assertResolutionErrorContaining(IMPLICIT_STREAM + """
                fn take(value: Stream): Unit = ();
                fn run(): Unit = take(Stream.new());
                """, "ordinary argument");
        assertResolutionErrorContaining(IMPLICIT_STREAM + """
                fn run(): Unit {
                    let stream = Stream.new();
                    stream.measure();
                }
                """, "is neither");
        assertResolutionErrorContaining(IMPLICIT_STREAM + """
                fn run(): Unit {
                    let stream = Stream.new();
                    let action: () -> Unit = () -> stream.drain();
                }
                """, "cannot be captured");
        assertResolutionErrorContaining(IMPLICIT_STREAM + """
                let global: Stream = Stream.new();
                """, "cannot be stored");
        assertResolutionErrorContaining(IMPLICIT_STREAM + """
                fn leak(): Stream = Stream.new();
                """, "ordinary result");
        assertNoResolutionErrors(IMPLICIT_STREAM + """
                fn run(): Unit {
                    let make: () -> once Stream = Stream::new;
                    let stream = make();
                    stream.drain();
                }
                """);
        assertResolutionErrorContaining(IMPLICIT_STREAM + """
                fn run(): Unit {
                    let make: () -> Stream = Stream::new;
                }
                """, "Expected");
    }

    @Test
    public void onceClassAppliesToEveryNamedAndPrivateConstructorAndChecksFreshness() {
        assertNoResolutionErrors("""
                once class Token {
                    private constructor new;
                    public constructor of() = Token.new();
                    public once constructor redundant() = Token.new();
                    public borrow fn read(): Int = 1;
                    public once fn close(): Unit = ();
                }
                fn run(): Unit {
                    let token = Token.of();
                    let alias = token;
                    alias.close();
                    let make: () -> once Token = Token::of;
                    make().close();
                }
                """);
        assertResolutionErrorContaining("""
                once class Token {
                    public constructor new;
                    public constructor of() = Token.new();
                    public once fn close(): Unit = ();
                }
                fn run(): Unit {
                    let token = Token.of();
                    let alias = token;
                    token.close();
                }
                """, "already consumed");
        assertResolutionErrorContaining("""
                once class Token {
                    public constructor new;
                    public constructor identity(token: Token) = token;
                }
                """, "fresh instance");
        assertResolutionErrorContaining("""
                once class Token {
                    private constructor new;
                    public once fn close(): Unit = ();
                    public leak(): Token = Token.new();
                }
                """, "ordinary result");
        assertResolutionErrorContaining("""
                once class Token {
                    private constructor new;
                    public once fn close(): Unit = ();
                    public useAfterMove(): Unit {
                        let token = Token.new();
                        let alias = token;
                        token.close();
                    }
                }
                """, "already consumed");
        assertResolutionErrorContaining("""
                once class Token {
                    public constructor new;
                    public constructor of() = Token.new();
                }
                fn run(): Unit {
                    let make: () -> Token = Token::of;
                }
                """, "Expected");
    }

    @Test
    public void onceClassComposesWithRelativeOriginConstructors() {
        assertNoResolutionErrors(VIEW_SUPPORT + """
                once class OnceView<T admits scoped> is ScopedView<T> {
                    source: FrozenList<T>;
                    private constructor new;
                    public constructor from(source: FrozenList<scoped T>) = OnceView<T>.new(source);
                    public borrow fn size(): Int = 1;
                }
                fn scopedUse(file: scoped File): Unit {
                    let list = FrozenList.of(file);
                    let view = OnceView.from(list);
                    let alias = view;
                    alias.size();
                }
                fn plainUse(file: File): once OnceView<File> {
                    let list = FrozenList.of(file);
                    return OnceView.from(list);
                }
                """);
        assertResolutionErrorContaining(VIEW_SUPPORT + """
                once class OnceView<T admits scoped> is ScopedView<T> {
                    source: FrozenList<T>;
                    private constructor new;
                    public constructor from(source: FrozenList<scoped T>) = OnceView<T>.new(source);
                    public borrow fn size(): Int = 1;
                }
                fn leak(file: scoped File): once OnceView<scoped File> {
                    let list = FrozenList.of(file);
                    return OnceView.from(list);
                }
                """, "escapes through the return type");
    }

    @Test
    public void scopedClassEnforcesUniqueSourceAndRejectsImplicitOrSourceFreeConstructors() {
        assertNoResolutionErrors(VIEW_SUPPORT + """
                scoped class FrozenListView<T admits scoped> is ScopedView<T> {
                    source: FrozenList<T>;
                    private constructor new;
                    public constructor from(source: FrozenList<scoped T>) =
                        FrozenListView<T>.new(source);
                    public constructor fromOffset(source: FrozenList<scoped T>, offset: Int) =
                        FrozenListView<T>.new(source);
                    public borrow fn size(): Int = 1;
                }
                fn scopedUse(file: scoped File): Unit {
                    let list = FrozenList.of(file);
                    let view = FrozenListView.from(list);
                    view.size();
                }
                fn plainUse(file: File): FrozenListView<File> {
                    let list = FrozenList.of(file);
                    return FrozenListView.from(list);
                }
                """);
        assertResolutionErrorContaining(VIEW_SUPPORT + """
                scoped class FrozenListView<T admits scoped> is ScopedView<T> {
                    source: FrozenList<T>;
                    private constructor new;
                    public constructor from(source: FrozenList<scoped T>) =
                        FrozenListView<T>.new(source);
                    public borrow fn size(): Int = 1;
                }
                fn leak(file: scoped File): FrozenListView<scoped File> {
                    let list = FrozenList.of(file);
                    return FrozenListView.from(list);
                }
                """, "escapes through the return type");
        // Implicit canonical constructor rejected.
        assertResolutionErrorContaining(VIEW_SUPPORT + """
                scoped class ImplicitView<T admits scoped> is ScopedView<T> {
                    source: FrozenList<T>;
                    public constructor from(source: FrozenList<scoped T>) =
                        ImplicitView<T>.new(source);
                    public borrow fn size(): Int = 1;
                }
                """, "implicit canonical constructor");
        // Source-free explicit canonical constructor rejected.
        assertResolutionErrorContaining(VIEW_SUPPORT + """
                scoped class SourceFreeCanonical<T admits scoped> is ScopedView<T> {
                    count: Int;
                    private constructor new;
                    public constructor from(source: FrozenList<scoped T>) =
                        SourceFreeCanonical<T>.new(1);
                    public borrow fn size(): Int = this.count;
                }
                """, "source-free construction is not allowed");
        // Source-free named constructor rejected.
        assertResolutionErrorContaining(VIEW_SUPPORT + """
                scoped class SourceFreeNamed<T admits scoped> is ScopedView<T> {
                    source: FrozenList<T>;
                    private constructor new;
                    public constructor from(source: FrozenList<scoped T>) =
                        SourceFreeNamed<T>.new(source);
                    public constructor empty(source: FrozenList<scoped T>) =
                        SourceFreeNamed<T>.new(source);
                    public constructor independent() = SourceFreeNamed<T>.new(FrozenList.of(File.new()));
                    public borrow fn size(): Int = 1;
                }
                """, "source-free construction is not allowed");
        // Ambiguous two-source constructor rejected.
        assertResolutionErrorContaining(VIEW_SUPPORT + """
                scoped class AmbiguousView<T admits scoped> is ScopedView<T> {
                    source: FrozenList<T>;
                    private constructor new;
                    public constructor combine(first: FrozenList<scoped T>, second: FrozenList<scoped T>) =
                        AmbiguousView<T>.new(first);
                    public borrow fn size(): Int = 1;
                }
                """, "ambiguous");
        // Missing `admits scoped` rejected.
        assertResolutionErrorContaining("""
                scoped class MissingAdmits<T> {
                    value: T;
                    public constructor new;
                }
                """, "admits scoped");
    }

    @Test
    public void scopedClassAcceptsExplicitCanonicalConstructorWithUniqueSourceField() {
        assertNoResolutionErrors(VIEW_SUPPORT + """
                scoped class DirectView<T admits scoped> is ScopedView<T> {
                    source: FrozenList<T>;
                    public constructor new;
                    public borrow fn size(): Int = 1;
                }
                fn scopedUse(file: scoped File): Unit {
                    let list = FrozenList.of(file);
                    let view = DirectView<File>.new(list);
                    view.size();
                }
                fn plainUse(file: File): DirectView<File> {
                    let list = FrozenList.of(file);
                    return DirectView<File>.new(list);
                }
                """);
        assertResolutionErrorContaining(VIEW_SUPPORT + """
                scoped class DirectView<T admits scoped> is ScopedView<T> {
                    source: FrozenList<T>;
                    public constructor new;
                    public borrow fn size(): Int = 1;
                }
                fn leak(file: scoped File): DirectView<scoped File> {
                    let list = FrozenList.of(file);
                    return DirectView<File>.new(list);
                }
                """, "escapes through the return type");
    }

    @Test
    public void scopedOnceClassCombinesBothGuarantees() {
        assertNoResolutionErrors(VIEW_SUPPORT + """
                scoped once class ScopedOnceView<T admits scoped> is ScopedView<T> {
                    source: FrozenList<T>;
                    private constructor new;
                    public constructor from(source: FrozenList<scoped T>) =
                        ScopedOnceView<T>.new(source);
                    public once constructor redundant(source: FrozenList<scoped T>) =
                        ScopedOnceView<T>.new(source);
                    public borrow fn size(): Int = 1;
                }
                fn useScoped(file: scoped File): Unit {
                    let list = FrozenList.of(file);
                    let view = ScopedOnceView.from(list);
                    let alias = view;
                    alias.size();
                }
                fn usePlain(file: File): once ScopedOnceView<File> {
                    let list = FrozenList.of(file);
                    return ScopedOnceView.redundant(list);
                }
                """);
        assertResolutionErrorContaining(VIEW_SUPPORT + """
                scoped once class ScopedOnceView<T admits scoped> is ScopedView<T> {
                    source: FrozenList<T>;
                    private constructor new;
                    public constructor from(source: FrozenList<scoped T>) =
                        ScopedOnceView<T>.new(source);
                    public borrow fn size(): Int = 1;
                }
                fn useAfterMove(file: scoped File): Unit {
                    let list = FrozenList.of(file);
                    let view = ScopedOnceView.from(list);
                    let alias = view;
                    view.size();
                }
                """, "already consumed");
        assertResolutionErrorContaining(VIEW_SUPPORT + """
                scoped once class ScopedOnceView<T admits scoped> is ScopedView<T> {
                    source: FrozenList<T>;
                    private constructor new;
                    public constructor from(source: FrozenList<scoped T>) =
                        ScopedOnceView<T>.new(source);
                    public borrow fn size(): Int = 1;
                }
                fn leak(file: scoped File): once ScopedOnceView<scoped File> {
                    let list = FrozenList.of(file);
                    return ScopedOnceView.from(list);
                }
                """, "escapes through the return type");
    }

    @Test
    public void mixedClassWithoutClassMarkerAllowsIndependentAndQualifiedConstructors() {
        assertNoResolutionErrors(VIEW_SUPPORT + """
                class MixedView<T admits scoped> is ScopedView<T> {
                    source: FrozenList<T>?;
                    private constructor new;
                    public constructor empty() = MixedView<T>.new(null);
                    public constructor from(source: FrozenList<scoped T>) = MixedView<T>.new(source);
                    public once constructor onceFrom(source: FrozenList<scoped T>) = MixedView<T>.new(source);
                    public borrow fn size(): Int = 1;
                }
                fn useMixed(file: scoped File): MixedView<File> {
                    let list = FrozenList.of(file);
                    let view = MixedView.from(list);
                    view.size();
                    let onceView = MixedView.onceFrom(list);
                    onceView.size();
                    return MixedView<File>.empty();
                }
                """);
    }

    @Test
    public void rejectsInvalidOrderingDuplicatesAndUnsupportedClassKinds() {
        assertParseError("once scoped class Bad {}");
        assertParseError("once once class Bad {}");
        assertParseError("scoped scoped class Bad<T admits scoped> {}");
        assertParseError("once data class Point(x: Int, y: Int) {}");
        assertParseError("scoped data class Point<T admits scoped>(x: T) {}");
        assertParseError("once effect Failure {}");
        assertParseError("scoped effect Failure<T admits scoped> {}");
        assertParseError("public once external class Thing = \"java.lang.Object\" {}");
        assertParseError("public scoped external class Thing = \"java.lang.Object\" {}");
        assertParseError("""
                scoped class View<T admits scoped> {
                    public scoped constructor new;
                }
                """);
        // Contextual identifiers remain usable elsewhere.
        assertNoResolutionErrors("""
                fn run(): Int {
                    let once = 1;
                    let scoped = 2;
                    return once + scoped;
                }
                """);
    }

    @Test
    public void indexRoundTripsClassGuaranteeFlagsAndEffectiveConstructorOnceFlags() throws IOException {
        final var parsed = parseWithDiagnostics("""
                package guarantees;
                public once class Stream {
                    public constructor new;
                    public constructor of(value: Int) = Stream.new();
                }
                public scoped class FrozenList<T admits scoped> {
                    head: T;
                    public constructor new;
                }
                public scoped once class OnceView<T admits scoped> {
                    source: FrozenList<T>;
                    private constructor new;
                    public constructor from(source: FrozenList<scoped T>) = OnceView<T>.new(source);
                }
                """);
        assertTrue(parsed.diagnostics().toString(), parsed.diagnostics().isEmpty());
        final var unit = parsed.compilationUnit();
        final var index = ZeronLibraryIndexBuilder.fromCompilation(
                List.of(unit),
                _ -> "guarantees",
                function -> function.typeDescriptor(),
                value -> value.type(),
                _ -> "guarantees",
                "guarantees",
                true);
        final var path = Path.of("target", "class-guarantee-index-" + UUID.randomUUID() + ".bin");
        try {
            index.writeTo(path);
            final var loaded = ZeronLibraryIndex.readFrom(path);

            final var stream = findExport(loaded, "guarantees.Stream");
            assertTrue(stream.onceConstructors());
            assertFalse(stream.scopedConstructors());
            assertTrue(stream.canonicalConstructorOnce());
            assertTrue(stream.namedConstructors().getFirst().signature().onceResult());

            final var list = findExport(loaded, "guarantees.FrozenList");
            assertFalse(list.onceConstructors());
            assertTrue(list.scopedConstructors());
            assertFalse(list.canonicalConstructorOnce());

            final var view = findExport(loaded, "guarantees.OnceView");
            assertTrue(view.onceConstructors());
            assertTrue(view.scopedConstructors());
            assertFalse(view.canonicalConstructorPublic());
            assertTrue(view.canonicalConstructorOnce());
            assertTrue(view.namedConstructors().getFirst().signature().onceResult());
        } finally {
            Files.deleteIfExists(path);
        }
    }

    @Test
    public void rejectsInconsistentOnceClassExportInIndex() throws IOException {
        final var parsed = parseWithDiagnostics("""
                package guarantees;
                public once class Stream {
                    public constructor new;
                }
                """);
        assertTrue(parsed.diagnostics().toString(), parsed.diagnostics().isEmpty());
        final var index = ZeronLibraryIndexBuilder.fromCompilation(
                List.of(parsed.compilationUnit()),
                _ -> "guarantees",
                function -> function.typeDescriptor(),
                value -> value.type(),
                _ -> "guarantees",
                "guarantees",
                true);
        final var path = Path.of("target", "bad-guarantee-index-" + UUID.randomUUID() + ".bin");
        final var corrupted = Path.of("target", "bad-guarantee-index-corrupt-" + UUID.randomUUID() + ".bin");
        try {
            index.writeTo(path);
            final var bytes = Files.readAllBytes(path);
            // Locate the ClassExport boolean sequence: canonicalPublic(1), canonicalOnce(1),
            // onceConstructors(1), scopedConstructors(0) right after the empty contracts count (0).
            var flipped = false;
            for (var i = 0; i + 4 <= bytes.length; i++) {
                if (bytes[i] == 1
                        && bytes[i + 1] == 1
                        && bytes[i + 2] == 1
                        && bytes[i + 3] == 0
                        && i >= 4
                        && bytes[i - 4] == 0
                        && bytes[i - 3] == 0
                        && bytes[i - 2] == 0
                        && bytes[i - 1] == 0) {
                    bytes[i + 1] = 0;
                    flipped = true;
                    break;
                }
            }
            assertTrue("expected to locate class constructor flags in index bytes", flipped);
            Files.write(corrupted, bytes);
            assertThrows(IOException.class, () -> ZeronLibraryIndex.readFrom(corrupted));
        } finally {
            Files.deleteIfExists(path);
            Files.deleteIfExists(corrupted);
        }
    }

    private static Stmt.ClassDecl findClass(final List<Stmt> declarations, final String name) {
        return declarations.stream()
                .filter(Stmt.ClassDecl.class::isInstance)
                .map(Stmt.ClassDecl.class::cast)
                .filter(declaration -> declaration.name().lexeme().equals(name))
                .findFirst()
                .orElseThrow();
    }

    private static ZeronLibraryIndex.ClassExport findExport(final ZeronLibraryIndex index, final String name) {
        return index.declarations().stream()
                .filter(ZeronLibraryIndex.ClassExport.class::isInstance)
                .map(ZeronLibraryIndex.ClassExport.class::cast)
                .filter(exported -> exported.qualifiedName().equals(name))
                .findFirst()
                .orElseThrow();
    }

    private static List<Stmt> parse(final String source) {
        final var parsed = parseWithDiagnostics(source);
        assertTrue(parsed.diagnostics().toString(), parsed.diagnostics().isEmpty());
        return parsed.compilationUnit().declarations();
    }

    private static ParseResult parseWithDiagnostics(final String source) {
        return Parser.of(Scanner.from(source, "Test.zn").scanWithDiagnostics())
                .parseCompilationUnitWithDiagnostics("Test.zn");
    }

    private static void assertParseError(final String source) {
        final var parsed = parseWithDiagnostics(source);
        assertFalse("Expected parse error for:\n" + source, parsed.diagnostics().isEmpty());
    }

    private static void assertNoResolutionErrors(final String source) {
        final var parsed = parseWithDiagnostics(source);
        assertTrue(parsed.diagnostics().toString(), parsed.diagnostics().isEmpty());
        final var result = new ResolutionService().resolveUnitsWithDiagnostics(List.of(parsed.compilationUnit()));
        assertTrue(result.errors().toString(), result.errors().isEmpty());
    }

    private static void assertResolutionErrorContaining(final String source, final String expected) {
        final var parsed = parseWithDiagnostics(source);
        assertTrue(parsed.diagnostics().toString(), parsed.diagnostics().isEmpty());
        final var result = new ResolutionService().resolveUnitsWithDiagnostics(List.of(parsed.compilationUnit()));
        assertTrue(
                "Expected error containing '" + expected + "' but got: " + result.errors(),
                result.errors().stream().anyMatch(error -> error.message().contains(expected)));
    }
}
