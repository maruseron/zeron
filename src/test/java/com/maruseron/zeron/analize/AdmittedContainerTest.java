package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.ParseResult;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.domain.GenericDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeFormatter;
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

/// ZEP-0202: `admits scoped` / `admits once`, container normalization, introduction and
/// elimination, and the read-only single-slot member boundary.
public final class AdmittedContainerTest {
    private static final String BOX = """
            class File {
                public constructor new;
            }
            class Box<T admits scoped + once> {
                value: T;

                public constructor new;

                public get(): T = this.value;
                public borrow fn isEmpty(): Boolean = false;
            }
            """;

    @Test
    public void parsesAdmissibilityMarkersIntoTypeParameters() {
        final var declarations = parse(BOX);
        final var box = (Stmt.ClassDecl) declarations.stream()
                .filter(Stmt.ClassDecl.class::isInstance)
                .filter(declaration -> ((Stmt.ClassDecl) declaration).name().lexeme().equals("Box"))
                .findFirst().orElseThrow();
        final var parameter = box.typeParameters().getFirst();
        assertTrue(parameter.admitsScopedArguments());
        assertTrue(parameter.admitsOnceArguments());
    }

    @Test
    public void formatsTheInnerWritableForm() {
        final var type = TypeDescriptor.qualifiedGenericOf(TypeDescriptor.ofName("Box"),
                List.of(TypeDescriptor.ofInt()), true, false);
        assertEquals("Box<scoped Int>", TypeFormatter.format(type));
        final var once = TypeDescriptor.qualifiedGenericOf(TypeDescriptor.ofName("Box"),
                List.of(TypeDescriptor.ofInt()), false, true);
        assertEquals("Box<once Int>", TypeFormatter.format(once));
        final var both = TypeDescriptor.qualifiedGenericOf(TypeDescriptor.ofName("Box"),
                List.of(TypeDescriptor.ofInt()), true, true);
        assertEquals("Box<scoped once Int>", TypeFormatter.format(both));
        final var parsed = parse("""
                class Box<T admits scoped + once> {
                    value: T;
                    public constructor new;
                }
                fn take(box: Box<scoped once Int>): Unit = ();
                """);
        final var function = (Stmt.FunctionDeclaration) parsed.stream()
                .filter(Stmt.FunctionDeclaration.class::isInstance).findFirst().orElseThrow();
        final var container = (GenericDescriptor) function.typeDescriptor().parameters().getFirst();
        assertTrue(container.isScoped());
        assertTrue(container.isOnce());
    }

    @Test
    public void acceptsUnqualifiedSubstitutionThroughTheSameDeclaration() {
        assertNoResolutionErrors(BOX + """
                fn unwrap(box: Box<Int>): Int = box.get();
                fn use(): Int = unwrap(Box.new(1));
                """);
    }

    @Test
    public void introducesAndEliminatesScopedContainers() {
        assertNoResolutionErrors(BOX + """
                fn keep(file: scoped File): Unit = ();
                fn use(file: scoped File): Unit {
                    let box = Box.new(file);
                    if (not box.isEmpty()) keep(box.get());
                }
                """);
    }

    @Test
    public void rejectsEscapingAScopedContainer() {
        assertResolutionErrorContaining(BOX + """
                fn leak(file: scoped File): Box<scoped File> = Box.new(file);
                """, "escapes through the return type");
    }

    @Test
    public void rejectsJoiningContainersFromDifferentOrigins() {
        assertResolutionErrorContaining(BOX + """
                fn pick(flag: Boolean, first: scoped File, second: scoped File): Unit {
                    let chosen = if (flag) then Box.new(first) else Box.new(second);
                }
                """, "single origin");
    }

    @Test
    public void consumesAnAffineContainerOnce() {
        assertResolutionErrorContaining(BOX + """
                fn run(file: once File): Unit {
                    let box = Box.new(file);
                    let first = box.get();
                    let second = box.get();
                }
                """, "already consumed");
        assertNoResolutionErrors(BOX + """
                fn run(file: once File): Unit {
                    let box = Box.new(file);
                    if (box.isEmpty()) {
                        let value = box.get();
                    }
                }
                """);
    }

    @Test
    public void movesTheAffineElementIntoTheContainer() {
        assertResolutionErrorContaining(BOX + """
                fn run(file: once File): Unit {
                    let box = Box.new(file);
                    keep(file);
                }
                fn keep(file: once File): Unit = ();
                """, "already consumed");
    }

    @Test
    public void rejectsUnadmittedQualifiedArguments() {
        assertResolutionErrorContaining("""
                class File {
                    public constructor new;
                }
                class Plain<T> {
                    value: T;
                    public constructor new;
                }
                fn take(box: Plain<scoped File>): Unit = ();
                """, "does not admit a scoped type argument");
        assertResolutionErrorContaining("""
                class Private {
                    public constructor new;
                }
                class Plain<T> {
                    value: T;
                    public constructor new;
                }
                fn take(box: Plain<once Private>): Unit = ();
                """, "does not admit an affine type argument");
    }

    @Test
    public void rejectsUnsupportedMemberShapes() {
        assertResolutionErrorContaining("""
                class Box<T admits scoped> {
                    value: T;
                    public constructor new;
                    get(): T = this.value;
                    mut replace(next: T): Unit { this.value = next; }
                }
                """, "mutating member");
        assertResolutionErrorContaining("""
                class Box<T admits scoped> {
                    value: T;
                    public constructor new;
                    get(): T = this.value;
                    all(): Array<T> = [this.value];
                }
                """, "collection-returning member");
        assertResolutionErrorContaining("""
                class Box<T admits scoped> {
                    value: T;
                    public constructor new;
                    get(): T = this.value;
                    each(action: (T) -> Unit): Unit = action(this.value);
                }
                """, "callback-taking member");
        assertResolutionErrorContaining("""
                class Box<T admits scoped> {
                    first: T;
                    second: T;
                    public constructor new;
                    get(): T = this.first;
                }
                """, "more than one slot");
        assertResolutionErrorContaining("""
                class Box<T admits once> {
                    value: T;
                    public constructor new;
                    view(): T = this.value;
                }
                """, "element-returning member other than 'get'");
    }

    @Test
    public void rejectsQualifiedArgumentsOutsideContainerPositions() {
        assertParseError("""
                fn take(items: Array<scoped Int>): Unit = ();
                """);
        assertParseError("""
                fn take(items: Array<once Int>): Unit = ();
                """);
        assertParseError("""
                public external fn take(box: Box<scoped Int>): Unit;
                """);
        assertParseError("""
                class Box<T admits scoped> {
                    value: T;
                    public constructor new;
                }
                fn take(box: scoped Box<Int>): Unit = ();
                """);
    }

    @Test
    public void admitsQualifiedArgumentsForOptedInMethodTypeParameters() {
        assertNoResolutionErrors(BOX + """
                fn wrap<T admits scoped + once>(value: T): Unit = ();
                fn use(file: scoped once File): Unit = wrap(file);
                """);
        assertResolutionErrorContaining("""
                class File {
                    public constructor new;
                }
                fn wrap<T>(value: T): Unit = ();
                fn use(file: scoped File): Unit = wrap(file);
                """, "cannot be passed to an unscoped parameter");
    }

    @Test
    public void rejectsStoredQualifiedContainers() {
        assertResolutionErrorContaining(BOX + """
                class Holder {
                    box: Box<scoped File>;
                    public constructor new;
                }
                """, "cannot be stored in a field or property");
    }

    @Test
    public void matchesContractAdmissibilityMarkers() {
        assertNoResolutionErrors(BOX + """
                contract Readable<T admits scoped + once> {
                    get(): T;
                }
                class ReadableBox<T admits scoped + once> is Readable<T> {
                    value: T;
                    public constructor new;
                    public get(): T = this.value;
                }
                """);
        assertResolutionErrorContaining("""
                contract Readable<T admits scoped> {
                    get(): T;
                }
                class Shed<T> is Readable<T> {
                    value: T;
                    public constructor new;
                    get(): T = this.value;
                }
                """, "admissibility markers");
        assertResolutionErrorContaining("""
                contract Factory {
                    make<T admits scoped>(value: T): T;
                }
                class Impl is Factory {
                    public constructor new;
                    public make<T>(value: T): T = value;
                }
                """, "compatible public implementation");
    }

    @Test
    public void rejectsIncompatibleAdmissibilityMarkerCombinations() {
        assertParseError("""
                class Box<T admits immutable + scoped> {
                    value: T;
                    public constructor new;
                }
                """);
        assertParseError("""
                class Box<E admits effect + once> {
                    value: E;
                    public constructor new;
                }
                """);
    }

    @Test
    public void libraryIndexRoundTripsMarkersAndContainerFlags() throws IOException {
        final var unit = parseWithDiagnostics("""
                package admitted;
                public class File {
                    public constructor new;
                }
                public class Box<T admits scoped + once> {
                    value: T;
                    public constructor new;
                    public get(): T = this.value;
                    public borrow fn isEmpty(): Boolean = false;
                }
                public fn take(box: Box<scoped File>): Unit = ();
                """).compilationUnit();
        final var index = ZeronLibraryIndex.fromCompilation(List.of(unit),
                _ -> "admitted", function -> function.typeDescriptor(), value -> value.type(),
                _ -> "admitted", "admitted", true);
        final var path = Path.of("target", "admitted-index-" + UUID.randomUUID() + ".bin");
        try {
            index.writeTo(path);
            final var loaded = ZeronLibraryIndex.readFrom(path);
            final var box = loaded.declarations().stream()
                    .filter(ZeronLibraryIndex.ClassExport.class::isInstance)
                    .map(ZeronLibraryIndex.ClassExport.class::cast)
                    .filter(exported -> exported.qualifiedName().equals("admitted.Box"))
                    .findFirst().orElseThrow();
            assertTrue(box.typeParameters().getFirst().admitsScopedArguments());
            assertTrue(box.typeParameters().getFirst().admitsOnceArguments());
            final var take = loaded.declarations().stream()
                    .filter(ZeronLibraryIndex.FunctionExport.class::isInstance)
                    .map(ZeronLibraryIndex.FunctionExport.class::cast)
                    .filter(exported -> exported.qualifiedName().endsWith("take"))
                    .findFirst().orElseThrow();
            final var parameter = (GenericDescriptor) take.signature().parameters().getFirst();
            assertTrue(parameter.isScoped());
            assertFalse(parameter.isOnce());
        } finally {
            Files.deleteIfExists(path);
        }
    }

    @Test
    public void qualifiersDoNotChangeTheRuntimeDescriptor() {
        final var plain = TypeDescriptor.genericOf(TypeDescriptor.ofName("Box"),
                List.of(TypeDescriptor.ofString()));
        final var qualified = TypeDescriptor.qualifiedGenericOf(TypeDescriptor.ofName("Box"),
                List.of(TypeDescriptor.ofString()), true, true);
        assertEquals(TypeDescriptor.toJavaClassDesc(plain), TypeDescriptor.toJavaClassDesc(qualified));
    }

    private static void assertNoResolutionErrors(final String source) {
        final var result = new ResolutionService().resolveWithDiagnostics(parse(source));
        assertTrue(result.errors().toString(), result.errors().isEmpty());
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
