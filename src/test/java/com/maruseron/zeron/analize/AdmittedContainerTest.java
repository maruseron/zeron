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

/// ZEP-0202 and ZEP-0223: `admits scoped` / `admits once`, container normalization, introduction
/// and elimination, the read-only single-slot member boundary, and the multi-element `FrozenList`
/// read surface.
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

    /// ZEP-0223: a read-only multi-element fixture. The canonical constructor is private so the only
    /// public introduction form is `of`, which requires at least one element.
    private static final String FROZEN_LIST = """
            class File {
                public constructor new;
            }
            class FrozenList<T admits scoped> {
                head: T;
                tail: Array<T>;

                private constructor new;

                public constructor of(first: T, rest: T...) = FrozenList.new(first, rest);

                public borrow fn size(): Int = this.tail.length + 1;
                public borrow fn isEmpty(): Boolean = false;

                public borrow fn at(index: Int): T {
                    if (index == 0) {
                        return this.head;
                    }
                    return this.tail[index - 1];
                }

                public borrow fn first(): T = this.head;

                public borrow fn last(): T {
                    if (this.tail.length == 0) {
                        return this.head;
                    }
                    return this.tail[this.tail.length - 1];
                }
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
    public void readsElementsFromAMultiElementContainer() {
        assertNoResolutionErrors(FROZEN_LIST + """
                fn use(values: FrozenList<Int>): Int {
                    if (values.isEmpty()) return 0;
                    return values.at(0) + values.first() + values.last() + values.size();
                }
                """);
    }

    @Test
    public void preservesTheContainerOriginThroughEveryElementView() {
        assertNoResolutionErrors(FROZEN_LIST + """
                fn keep(file: scoped File): Unit = ();
                fn use(file: scoped File): Unit {
                    let list = FrozenList.of(file, file);
                    keep(list.at(0));
                    keep(list.first());
                    keep(list.last());
                    if (not list.isEmpty()) {
                        let count = list.size();
                    }
                }
                """);
    }

    @Test
    public void rejectsEscapingEveryScopedElementView() {
        assertResolutionErrorContaining(FROZEN_LIST + """
                fn leak(list: FrozenList<scoped File>): File = list.at(0);
                """, "escapes through the return type");
        assertResolutionErrorContaining(FROZEN_LIST + """
                fn leak(list: FrozenList<scoped File>): File = list.first();
                """, "escapes through the return type");
        assertResolutionErrorContaining(FROZEN_LIST + """
                fn leak(list: FrozenList<scoped File>): File = list.last();
                """, "escapes through the return type");
        assertNoResolutionErrors(FROZEN_LIST + """
                fn count(list: FrozenList<scoped File>): Int = list.size();
                fn empty(list: FrozenList<scoped File>): Boolean = list.isEmpty();
                """);
    }

    @Test
    public void rejectsMixedOriginMultiElementConstruction() {
        assertResolutionErrorContaining(FROZEN_LIST + """
                fn join(first: scoped File, second: scoped File): Unit {
                    let list = FrozenList.of(first, second);
                }
                """, "single origin");
        assertResolutionErrorContaining(FROZEN_LIST + """
                fn pick(flag: Boolean, first: scoped File, second: scoped File): Unit {
                    let list = if (flag) then FrozenList.of(first) else FrozenList.of(second);
                }
                """, "single origin");
    }

    @Test
    public void rejectsEscapingAScopedMultiElementContainer() {
        assertResolutionErrorContaining(FROZEN_LIST + """
                fn leak(file: scoped File): FrozenList<scoped File> = FrozenList.of(file);
                """, "escapes through the return type");
    }

    @Test
    public void requiresNonEmptyMultiElementConstruction() {
        assertResolutionErrorContaining(FROZEN_LIST + """
                fn empty(): Unit {
                    let list = FrozenList.of();
                }
                """, "Expected at least 1");
        assertResolutionErrorContaining("""
                class EmptyList<T admits scoped> {
                    items: Array<T>;
                    public constructor new;
                    public borrow fn size(): Int = 0;
                }
                fn make(): EmptyList<Int> = EmptyList.new([]);
                """, "empty constructor");
    }

    @Test
    public void rejectsMultiElementAffinity() {
        assertResolutionErrorContaining("""
                class FrozenOnce<T admits scoped + once> {
                    head: T;
                    tail: Array<T>;
                    public constructor new;
                    public get(): T = this.head;
                    public first(): T = this.head;
                }
                """, "more than one slot");
        assertResolutionErrorContaining("""
                class FrozenOnce<T admits once> {
                    items: Array<T>;
                    public constructor new;
                    public at(index: Int): T = this.items[index];
                }
                """, "slot that is not one immutable");
    }

    /// ZEP-0224 stage 1: the independent transformation and equality members are admitted on a
    /// read-only multi-element container. The callback sees the element and returns an ordinary
    /// value; `fold` and `forEach` are observations, and `contains` is the equality evidence.
    @Test
    public void admitsTheIndependentTransformationSurface() {
        assertNoContainerShapeError("""
                class File {
                    public constructor new;
                }
                class FrozenList<T admits scoped> {
                    head: T;
                    tail: Array<T>;

                    private constructor new;
                    public constructor of(first: T, rest: T...) = FrozenList.new(first, rest);

                    public borrow fn size(): Int = this.tail.length + 1;
                    public borrow fn isEmpty(): Boolean = false;
                    public borrow fn at(index: Int): T = this.head;

                    public contains(value: T): Boolean = false;
                    public map<R>(transform: (T) -> R): FrozenList<R> = null;
                    public flatMap<R>(transform: (T) -> FrozenList<R>): FrozenList<R> = null;
                    public fold<A>(initial: A, combine: (A, T) -> A): A = initial;
                    public forEach(action: (T) -> Unit): Unit = ();
                }
                """);
    }

    @Test
    public void rejectsTransformingOrCursorMembersOnAMultiElementContainer() {
        assertResolutionErrorContaining("""
                class FrozenList<T admits scoped> {
                    head: T;
                    public constructor new;
                    public all(): Array<T> = [this.head];
                }
                """, "collection-returning member");
        assertResolutionErrorContaining("""
                class FrozenList<T admits scoped> {
                    head: T;
                    public constructor new;
                    public cursor(): Iterator<T> = null;
                }
                """, "collection-returning member");
        assertResolutionErrorContaining("""
                class FrozenList<T admits scoped> {
                    head: T;
                    public constructor new;
                    public replaced(next: T): T = next;
                }
                """, "takes the element");
        assertResolutionErrorContaining("""
                class FrozenList<T admits scoped> {
                    head: T;
                    public constructor new;
                    public mut clear(): Unit { }
                }
                """, "mutating member");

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
                class Box<T admits scoped + once> {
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
    public void libraryIndexRoundTripsAMultiElementContainer() throws IOException {
        final var unit = parseWithDiagnostics("""
                package multi;
                public class File {
                    public constructor new;
                }
                public class FrozenList<T admits scoped> {
                    head: T;
                    tail: Array<T>;
                    private constructor new;
                    public constructor of(first: T, rest: T...) = FrozenList.new(first, rest);
                    public borrow fn size(): Int = this.tail.length + 1;
                    public borrow fn isEmpty(): Boolean = false;
                    public borrow fn at(index: Int): T = this.head;
                    public borrow fn first(): T = this.head;
                    public borrow fn last(): T = this.head;
                }
                public fn take(list: FrozenList<scoped File>): Unit = ();
                """).compilationUnit();
        final var index = ZeronLibraryIndex.fromCompilation(List.of(unit),
                _ -> "multi", function -> function.typeDescriptor(), value -> value.type(),
                _ -> "multi", "multi", true);
        final var path = Path.of("target", "multi-index-" + UUID.randomUUID() + ".bin");
        try {
            index.writeTo(path);
            final var loaded = ZeronLibraryIndex.readFrom(path);
            final var list = loaded.declarations().stream()
                    .filter(ZeronLibraryIndex.ClassExport.class::isInstance)
                    .map(ZeronLibraryIndex.ClassExport.class::cast)
                    .filter(exported -> exported.qualifiedName().equals("multi.FrozenList"))
                    .findFirst().orElseThrow();
            assertTrue(list.typeParameters().getFirst().admitsScopedArguments());
            assertFalse(list.typeParameters().getFirst().admitsOnceArguments());
            assertTrue(list.methods().stream().anyMatch(method -> method.name().equals("at")));
            assertTrue(list.methods().stream().anyMatch(method -> method.name().equals("first")));
            assertTrue(list.methods().stream().anyMatch(method -> method.name().equals("last")));
            final var take = loaded.declarations().stream()
                    .filter(ZeronLibraryIndex.FunctionExport.class::isInstance)
                    .map(ZeronLibraryIndex.FunctionExport.class::cast)
                    .filter(exported -> exported.qualifiedName().endsWith("take"))
                    .findFirst().orElseThrow();
            final var parameter = (GenericDescriptor) take.signature().parameters().getFirst();
            assertTrue(parameter.isScoped());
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
        final var plainList = TypeDescriptor.genericOf(TypeDescriptor.ofName("FrozenList"),
                List.of(TypeDescriptor.ofString()));
        final var qualifiedList = TypeDescriptor.qualifiedGenericOf(TypeDescriptor.ofName("FrozenList"),
                List.of(TypeDescriptor.ofString()), true, false);
        assertEquals(TypeDescriptor.toJavaClassDesc(plainList),
                TypeDescriptor.toJavaClassDesc(qualifiedList));
    }

    private static void assertNoResolutionErrors(final String source) {
        final var result = new ResolutionService().resolveWithDiagnostics(parse(source));
        assertTrue(result.errors().toString(), result.errors().isEmpty());
    }

    /// Asserts that resolution reported no admitted-container shape rejection, which lets a test
    /// declare transformation members whose bodies cannot be typed in isolation.
    private static void assertNoContainerShapeError(final String source) {
        final var result = new ResolutionService().resolveWithDiagnostics(parse(source));
        final var messages = result.errors().toString();
        assertFalse("Unexpected admitted-container shape error: " + messages,
                messages.contains("may not declare"));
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
