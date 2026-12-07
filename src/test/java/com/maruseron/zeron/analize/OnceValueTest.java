package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.ParseResult;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.domain.ZeronLibraryIndex;
import com.maruseron.zeron.scan.Scanner;
import org.junit.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/// ZEP-0222: `once` values, consuming methods, and binding affinity.
public final class OnceValueTest {
    private static final String STREAM = """
            class Stream {
                public constructor new;
                public once fn drain(): Unit = ();
                public borrow fn isOpen(): Boolean = true;
                public measure(): Long = 0L;
            }
            """;

    @Test
    public void parsesAffinityMarkersIntoTheFunctionDescriptor() {
        final var declarations = parse(STREAM + """
                fn open(): once Stream = Stream.new();
                fn peek(stream: once Stream): once Stream = stream;
                """);

        final var stream = (Stmt.ClassDecl) declarations.stream()
                .filter(Stmt.ClassDecl.class::isInstance).findFirst().orElseThrow();
        final var drain = method(stream, "drain");
        final var isOpen = method(stream, "isOpen");
        final var count = method(stream, "measure");
        assertTrue(drain.typeDescriptor().onceReceiver());
        assertFalse(drain.typeDescriptor().borrowReceiver());
        assertFalse(drain.typeDescriptor().onceResult());
        assertTrue(isOpen.typeDescriptor().borrowReceiver());
        assertFalse(count.typeDescriptor().onceReceiver());

        final var open = (Stmt.FunctionDeclaration) declarations.stream()
                .filter(Stmt.FunctionDeclaration.class::isInstance).findFirst().orElseThrow();
        assertTrue(open.typeDescriptor().onceResult());

        final var peek = (Stmt.FunctionDeclaration) declarations.stream()
                .filter(Stmt.FunctionDeclaration.class::isInstance).skip(1).findFirst().orElseThrow();
        assertTrue(peek.typeDescriptor().isOnceParameter(0));
        assertTrue(peek.typeDescriptor().onceResult());
    }

    @Test
    public void acceptsSingleConsumptionAndBorrowedInspection() {
        assertNoResolutionErrors(STREAM + """
                fn run(stream: once Stream): Unit {
                    if (stream.isOpen()) stream.drain();
                }
                """);
    }

    @Test
    public void rejectsSecondConsumption() {
        assertResolutionErrorContaining(STREAM + """
                fn run(stream: once Stream): Unit {
                    stream.drain();
                    stream.drain();
                }
                """, "already consumed");
    }

    @Test
    public void rejectsUseAfterMoveElsewhere() {
        assertResolutionErrorContaining(STREAM + """
                fn run(stream: once Stream): Unit {
                    let next = stream;
                    stream.drain();
                }
                """, "already consumed");
    }

    @Test
    public void rejectsReuseOfAConsumedPlainLocal() {
        assertResolutionErrorContaining(STREAM + """
                fn run(): Unit {
                    let stream = Stream.new();
                    stream.drain();
                    if (stream.isOpen()) stream.drain();
                }
                """, "already consumed");
    }

    @Test
    public void rejectsAffineValueAsOrdinaryArgument() {
        assertResolutionErrorContaining(STREAM + """
                fn take(stream: Stream): Unit = ();
                fn run(stream: once Stream): Unit = take(stream);
                """, "ordinary argument");
    }

    @Test
    public void rejectsNonMovablePlaces() {
        assertResolutionErrorContaining(STREAM + """
                class Holder {
                    stream: Stream;
                    public constructor from(stream: Stream) = Holder.new(stream);
                    public drainField(): Unit = this.stream.drain();
                }
                """, "not movable");
        assertResolutionErrorContaining(STREAM + """
                fn drainFirst(streams: Array<Stream>): Unit = streams[0].drain();
                """, "not movable");
    }

    @Test
    public void rejectsStoredCapturedAndReassignableAffinity() {
        assertResolutionErrorContaining(STREAM + """
                class Holder {
                    stream: Stream;
                    public constructor from(stream: Stream) = Holder.new(stream);
                    public cache(stream: once Stream): Unit = this.stream = stream;
                }
                """, "cannot be stored");
        assertResolutionErrorContaining(STREAM + """
                fn run(stream: once Stream): Unit {
                    let action: () -> Unit = () -> stream.drain();
                }
                """, "cannot be captured");
        assertResolutionErrorContaining(STREAM + """
                fn run(stream: once Stream): Unit {
                    let mut kept = stream;
                }
                """, "immutable 'let'");
    }

    @Test
    public void rejectsConsumingAnOuterBindingInsideALoop() {
        assertResolutionErrorContaining(STREAM + """
                fn run(stream: once Stream, others: Array<Stream>): Unit {
                    for (let other in others) {
                        stream.drain();
                    }
                }
                """, "inside a loop");
    }

    @Test
    public void acceptsABindingDeclaredAndConsumedInsideOneIteration() {
        assertNoResolutionErrors(STREAM + """
                fn run(streams: Array<Stream>): Unit {
                    for (let stream in streams) {
                        stream.drain();
                    }
                }
                """);
    }

    @Test
    public void joinsConsumptionAcrossBranches() {
        assertResolutionErrorContaining(STREAM + """
                fn run(flag: Boolean, stream: once Stream): Unit {
                    if (flag) stream.drain();
                    stream.drain();
                }
                """, "already consumed");
        assertResolutionErrorContaining(STREAM + """
                fn run(flag: Boolean, stream: once Stream): Unit {
                    if (flag) { stream.drain(); } else { stream.drain(); }
                    stream.drain();
                }
                """, "already consumed");
        assertNoResolutionErrors(STREAM + """
                fn run(stream: once Stream): Unit {
                    if (stream.isOpen()) {
                        stream.drain();
                        return;
                    }
                    stream.drain();
                }
                """);
    }

    @Test
    public void promotesMixedBranchResultsToAffine() {
        assertResolutionErrorContaining(STREAM + """
                fn pick(flag: Boolean, first: once Stream, second: Stream): Unit {
                    let chosen = if (flag) then first else second;
                    chosen.drain();
                    chosen.drain();
                }
                """, "already consumed");
    }

    @Test
    public void sealsOrdinaryMembersAndProperties() {
        assertResolutionErrorContaining(STREAM + """
                fn run(stream: once Stream): Unit {
                    stream.measure();
                }
                """, "is neither");
        assertResolutionErrorContaining("""
                class Labeled {
                    public property label: String;
                    public constructor new;
                }
                fn labelOf(labeled: once Labeled): String = labeled.label;
                """, "cannot read field or property");
    }

    @Test
    public void rejectsAffinityInTypeArgumentPositions() {
        assertParseError("""
                class Stream {
                    public constructor new;
                }
                class Box<T> {
                    public constructor new;
                }
                fn boxed(stream: Stream): Box<once Stream> = Box<once Stream>.new();
                """);
    }

    @Test
    public void matchesContractAndExtensionFlags() {
        assertNoResolutionErrors(STREAM + """
                contract Sink {
                    once fn drain(): Unit;
                    borrow fn isOpen(): Boolean;
                }
                class SinkImpl is Sink {
                    public constructor new;
                    public once fn drain(): Unit = ();
                    public borrow fn isOpen(): Boolean = true;
                }
                """);
        assertResolutionError(STREAM + """
                contract Sink {
                    once fn drain(): Unit;
                }
                class SinkImpl is Sink {
                    public constructor new;
                    public drain(): Unit = ();
                }
                """);
    }

    @Test
    public void rejectsAffinityOnHostSignatures() {
        assertParseError(STREAM + """
                public external fn drain(stream: once Stream): Unit;
                """);
        assertParseError(STREAM + """
                public external once fn drain(): Unit;
                """);
    }

    @Test
    public void libraryIndexRoundTripsAffinityFlags() throws IOException {
        final var unit = parseWithDiagnostics("""
                package affin;
                public class Stream {
                    public constructor new;
                    public once fn drain(): Unit = ();
                    public borrow fn isOpen(): Boolean = true;
                }
                public fn open(stream: once Stream): once Stream = stream;
                """).compilationUnit();
        final var index = ZeronLibraryIndex.fromCompilation(List.of(unit),
                _ -> "affin", function -> function.typeDescriptor(), value -> value.type(),
                _ -> "affin", "affin", true);
        final var path = Path.of("target", "affin-index-" + UUID.randomUUID() + ".bin");
        try {
            index.writeTo(path);
            final var loaded = ZeronLibraryIndex.readFrom(path);
            final var stream = loaded.declarations().stream()
                    .filter(ZeronLibraryIndex.ClassExport.class::isInstance)
                    .map(ZeronLibraryIndex.ClassExport.class::cast)
                    .filter(exported -> exported.qualifiedName().equals("affin.Stream"))
                    .findFirst().orElseThrow();
            final var drain = stream.methods().stream()
                    .filter(method -> method.name().equals("drain"))
                    .findFirst().orElseThrow();
            final var isOpen = stream.methods().stream()
                    .filter(method -> method.name().equals("isOpen"))
                    .findFirst().orElseThrow();
            assertTrue(drain.signature().onceReceiver());
            assertTrue(isOpen.signature().borrowReceiver());
        } finally {
            Files.deleteIfExists(path);
        }
    }

    private static Stmt.Method method(final Stmt.ClassDecl declaration, final String name) {
        return declaration.methods().stream()
                .filter(method -> method.name().lexeme().equals(name))
                .findFirst().orElseThrow();
    }

    private static void assertNoResolutionErrors(final String source) {
        final var result = new ResolutionService().resolveWithDiagnostics(parse(source));
        assertTrue(result.errors().toString(), result.errors().isEmpty());
    }

    private static void assertResolutionError(final String source) {
        final var result = new ResolutionService().resolveWithDiagnostics(parse(source));
        assertFalse("Expected a resolution error for: " + source, result.errors().isEmpty());
    }

    private static void assertResolutionErrorContaining(final String source, final String fragment) {
        final var result = new ResolutionService().resolveWithDiagnostics(parse(source));
        final var messages = result.errors().toString();
        assertFalse("Expected a resolution error for: " + source, result.errors().isEmpty());
        assertTrue("Expected an error containing '" + fragment + "' but got: " + messages,
                messages.contains(fragment));
    }

    private static void assertParseError(final String source) {
        final var result = parseWithDiagnostics(source);
        assertFalse("Expected a parse error for: " + source, result.diagnostics().isEmpty());
    }

    private static ParseResult parseWithDiagnostics(final String source) {
        return Parser.of(Scanner.from(source).scanTokens())
                .parseCompilationUnitWithDiagnostics("test.zn");
    }

    private static List<Stmt> parse(final String source) {
        return parseWithDiagnostics(source).compilationUnit().declarations();
    }
}
