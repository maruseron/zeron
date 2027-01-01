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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/// ZEP-0252: qualified constructors and relative-origin construction.
public final class QualifiedConstructorTest {
    private static final String STREAM = """
            class Stream {
                public once constructor new;
                public once fn drain(): Unit = ();
                public borrow fn isOpen(): Boolean = true;
                public measure(): Long = 0L;
            }
            """;

    private static final String VIEW = """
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
            class FrozenListView<T admits scoped> is ScopedView<T> {
                source: FrozenList<T>;

                private constructor new;

                public constructor from(source: FrozenList<scoped T>) =
                    FrozenListView<T>.new(source);

                public once constructor onceFrom(source: FrozenList<scoped T>, offset: Int) =
                    FrozenListView<T>.new(source);

                public borrow fn size(): Int = 1;
            }
            """;

    @Test
    public void parsesOnceCanonicalAndNamedConstructors() {
        final var declarations = parse("""
                public class Stream {
                    public once constructor new;
                    public once constructor of(value: Int) = Stream.new();
                }
                """);
        final var stream = (Stmt.ClassDecl) declarations.stream()
                .filter(Stmt.ClassDecl.class::isInstance)
                .findFirst()
                .orElseThrow();
        assertTrue(stream.constructor().onceResult());
        assertTrue(stream.canonicalConstructorOnceResult());
        final var named = stream.namedConstructors().getFirst();
        assertTrue(named.typeDescriptor().onceResult());
    }

    @Test
    public void rejectsInvalidConstructorQualifiersAndTargets() {
        assertParseError("class Stream { public scoped constructor new; }");
        assertParseError("class Stream { public nullable constructor new; }");
        assertParseError("class Stream { public readonly constructor new; }");
        assertParseError("class Stream { public once once constructor new; }");
        assertParseError("class Stream { public once constructor of(); public once constructor of(value: Int); }");
        assertParseError("""
                class Payload {
                    public once constructor new;
                }
                effect Failure {
                    public once constructor new;
                }
                """);
        assertParseError("""
                public external class Thing = "java.lang.Object" {
                    public once constructor new();
                }
                """);
        assertParseError("""
                data class Point(x: Int, y: Int) {
                    public once constructor new;
                }
                """);
    }

    @Test
    public void onceConstructionStartsAffineAndMovesOnce() {
        assertNoResolutionErrors(STREAM + """
                fn run(): Unit {
                    let stream = Stream.new();
                    let alias = stream;
                    alias.drain();
                }
                """);
        assertResolutionErrorContaining(STREAM + """
                fn run(): Unit {
                    let stream = Stream.new();
                    let alias = stream;
                    stream.drain();
                }
                """, "already consumed");
        assertResolutionErrorContaining(STREAM + """
                fn run(): Unit {
                    let stream = Stream.new();
                    let mut kept = stream;
                }
                """, "immutable 'let'");
        assertResolutionErrorContaining(STREAM + """
                fn take(value: Stream): Unit = ();
                fn run(): Unit = take(Stream.new());
                """, "ordinary argument");
        assertResolutionErrorContaining(STREAM + """
                fn run(): Unit {
                    let stream = Stream.new();
                    stream.measure();
                }
                """, "is neither");
        assertResolutionErrorContaining(STREAM + """
                fn run(): Unit {
                    let stream = Stream.new();
                    let action: () -> Unit = () -> stream.drain();
                }
                """, "cannot be captured");
        assertResolutionErrorContaining(STREAM + """
                let global: Stream = Stream.new();
                """, "cannot be stored");
        assertResolutionErrorContaining(STREAM + """
                fn leak(): Stream = Stream.new();
                """, "ordinary result");
        assertNoResolutionErrors(STREAM + """
                fn acquire(): once Stream = Stream.new();
                fn run(): Unit {
                    let stream = acquire();
                    stream.drain();
                }
                """);
    }

    @Test
    public void namedOnceConstructorsRequireAFreshConstructionRootAndPreserveDelegation() {
        assertNoResolutionErrors("""
                class Token {
                    private constructor new;
                    public once constructor of() = Token.new();
                    public once constructor copy(token: Token) = Token.new();
                }
                """);
        assertResolutionErrorContaining("""
                class Token {
                    public once constructor new;
                    public once constructor from(token: Token) = token;
                }
                """, "fresh instance");
        assertResolutionErrorContaining("""
                class Token {
                    public once constructor new;
                    public constructor copy() = Token.new();
                }
                """, "ordinary result");
        assertResolutionErrorContaining("""
                class Token {
                    public once constructor new;
                    public once constructor from(value: Token) =
                        if (true) then Token.new() else value;
                }
                """, "fresh instance");
    }

    @Test
    public void relativeConstructorInheritsTheUniqueScopedSourceAndComposesWithOnce() {
        assertNoResolutionErrors(VIEW + """
                fn use(file: scoped File): Unit {
                    let list = FrozenList.of(file);
                    let view = FrozenListView.from(list);
                    view.size();
                }
                """);
        assertNoResolutionErrors(VIEW + """
                fn use(file: scoped File): Unit {
                    let list = FrozenList.of(file);
                    let view = FrozenListView.onceFrom(list, 1);
                    let alias = view;
                    alias.size();
                }
                """);
        assertResolutionErrorContaining(VIEW + """
                fn use(file: scoped File): Unit {
                    let list = FrozenList.of(file);
                    let view = FrozenListView.onceFrom(list, 1);
                    let alias = view;
                    view.size();
                }
                """, "already consumed");
        assertResolutionErrorContaining(VIEW + """
                fn leak(file: scoped File): FrozenListView<scoped File> {
                    let list = FrozenList.of(file);
                    return FrozenListView.from(list);
                }
                """, "escapes through the return type");
        assertResolutionErrorContaining(VIEW + """
                class Bad<T admits scoped> is ScopedView<T> {
                    first: FrozenList<scoped T>;
                    second: FrozenList<scoped T>;
                    private constructor new;
                    public constructor from(source: FrozenList<scoped T>) =
                        Bad<T>.new();
                    public borrow fn size(): Int = 1;
                }
                """, "ambiguous");
    }

    @Test
    public void indexRoundTripsTheOnceConstructorFlag() throws IOException {
        final var parsed = parseWithDiagnostics("""
                package qualified;
                public class Stream {
                    public once constructor new;
                    public once constructor of(value: Int) = Stream.new();
                }
                """);
        assertTrue(parsed.diagnostics().isEmpty());
        final var unit = parsed.compilationUnit();
        final var index = ZeronLibraryIndexBuilder.fromCompilation(
                List.of(unit),
                _ -> "qualified",
                function -> function.typeDescriptor(),
                value -> value.type(),
                _ -> "qualified",
                "qualified",
                true);
        final var path = Path.of("target", "qualified-index-" + UUID.randomUUID() + ".bin");
        try {
            index.writeTo(path);
            final var loaded = ZeronLibraryIndex.readFrom(path);
            final var stream = loaded.declarations().stream()
                    .filter(ZeronLibraryIndex.ClassExport.class::isInstance)
                    .map(ZeronLibraryIndex.ClassExport.class::cast)
                    .filter(exported -> exported.qualifiedName().equals("qualified.Stream"))
                    .findFirst()
                    .orElseThrow();
            assertTrue(stream.canonicalConstructorOnce());
            assertEquals(1, stream.namedConstructors().size());
            assertTrue(stream.namedConstructors().getFirst().signature().onceResult());
        } finally {
            Files.deleteIfExists(path);
        }
    }

    @Test
    public void constructorReferencesPreserveTheOnceResultFlag() {
        assertNoResolutionErrors(STREAM + """
                fn run(): Unit {
                    let make: () -> once Stream = Stream::new;
                    let stream = make();
                    stream.drain();
                }
                """);
        assertResolutionErrorContaining(STREAM + """
                fn run(): Unit {
                    let make: () -> Stream = Stream::new;
                }
                """, "Expected");
        assertNoResolutionErrors("""
                class Token {
                    value: Int;
                    private constructor new;
                    public once constructor of(value: Int) = Token.new(value);
                }
                fn run(): Unit {
                    let make: (Int) -> once Token = Token::of;
                    let token = make(1);
                }
                """);
        assertResolutionErrorContaining("""
                class Token {
                    value: Int;
                    private constructor new;
                    public once constructor of(value: Int) = Token.new(value);
                }
                fn run(): Unit {
                    let make: (Int) -> Token = Token::of;
                }
                """, "Expected");
    }

    @Test
    public void onceConstructionFollowsBranchAndLoopAffinityRules() {
        assertNoResolutionErrors(STREAM + """
                fn run(flag: Boolean): Unit {
                    let stream = Stream.new();
                    if (flag) {
                        stream.drain();
                        return;
                    }
                    stream.drain();
                }
                """);
        assertResolutionErrorContaining(STREAM + """
                fn run(flag: Boolean): Unit {
                    let stream = Stream.new();
                    if (flag) stream.drain();
                    stream.drain();
                }
                """, "already consumed");
        assertResolutionErrorContaining(STREAM + """
                fn run(): Unit {
                    let stream = Stream.new();
                    for (let value in [1, 2]) {
                        stream.drain();
                    }
                }
                """, "inside a loop");
    }

    @Test
    public void onceConstructionCannotEnterArraysOrEffectPayloads() {
        assertResolutionErrorContaining(STREAM + """
                fn run(): Unit {
                    let streams = [Stream.new()];
                }
                """, "cannot be stored");
        assertResolutionErrorContaining(STREAM + """
                effect Leaked {
                    public property stream: Stream;
                }
                fn run(): Unit {
                    perform Leaked.new(Stream.new());
                }
                """, "ordinary argument");
    }

    @Test
    public void ordinaryConstructorsStayUnaffected() {
        assertNoResolutionErrors("""
                class Plain {
                    public constructor new;
                }
                fn run(): Unit {
                    let first = Plain.new();
                    let second = first;
                    let third = second;
                    let copy = third;
                }
                """);
        assertFalse(parse("""
                class Plain {
                    public constructor new;
                }
                """).stream()
                .filter(Stmt.ClassDecl.class::isInstance)
                .map(Stmt.ClassDecl.class::cast)
                .findFirst()
                .orElseThrow()
                .constructor()
                .onceResult());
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

    private static void assertParseError(final String source) {
        final var result = parseWithDiagnostics(source);
        assertFalse(
                "Expected a parse error for: " + source, result.diagnostics().isEmpty());
    }

    private static ParseResult parseWithDiagnostics(final String source) {
        return Parser.of(Scanner.from(source).scanTokens()).parseCompilationUnitWithDiagnostics("test.zn");
    }

    private static List<Stmt> parse(final String source) {
        final var result = parseWithDiagnostics(source);
        assertTrue(
                "Unexpected parse diagnostics: " + result.diagnostics(),
                result.diagnostics().isEmpty());
        return result.compilationUnit().declarations();
    }
}
