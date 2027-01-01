package com.maruseron.zeron.analize;

import com.maruseron.zeron.CompiledStandardLibraryFixture;
import com.maruseron.zeron.ast.ParseResult;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.compile.ZeronLibraryIndexBuilder;
import com.maruseron.zeron.domain.FunctionDescriptor;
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
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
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
                public constructor empty() = FrozenList.empty();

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

    /// ZEP-0225: the mutable scoped fixture. It exposes one element write, reads the element only
    /// through `borrow` members, and is constructed from at least one element.
    private static final String SCOPED_BUFFER = """
            class File {
                public constructor new;
            }
            class ScopedBuffer<T admits scoped> {
                head: T;
                tail: Array<T>;

                private constructor new;
                public constructor of(first: T, rest: T...) = ScopedBuffer.new(first, rest);

                public mut put(value: T): Unit { }
                public borrow fn get(index: Int): T = this.head;
                public borrow fn size(): Int = this.tail.length + 1;
            }
            """;

    /// ZEP-0237: a two-parameter fixture. The key position holds the several elements the
    /// multi-element shape requires, and the value position is the other admitted parameter.
    private static final String PAIR_LIST = """
            class File {
                public constructor new;
            }
            class PairList<K admits scoped, V admits scoped> {
                keys: Array<K>;
                value: V;

                private constructor new;

                public constructor of(key: K, value: V) = PairList.new([key], value);
                public constructor ofKeys(first: K, second: K, value: V)
                        = PairList.new([first, second], value);

                public borrow fn get(index: Int): V = this.value;
                public borrow fn size(): Int = this.keys.length;
            }
            """;

    /// ZEP-0237 stage 5: a read-only list with the two multi-source combinators. Each body builds a
    /// fresh container from the receiver's head and the argument's first element, so the body itself
    /// combines the two inputs while the call site assigns the joined or equal origin.
    private static final String COMBINING_LIST =
            listWithMembers("    public borrow fn concat(other: FrozenList<scoped T>): FrozenList<scoped T> {\n"
                    + "        return FrozenList.new(this.head, [other.first()]);\n"
                    + "    }\n"
                    + "    public borrow fn zip(other: FrozenList<scoped T>): FrozenList<scoped T> {\n"
                    + "        return FrozenList.new(this.head, [other.first()]);\n"
                    + "    }");

    private static String listWithMembers(final String members) {
        return """
                class File {
                    public constructor new;
                }
                class FrozenList<T admits scoped> {
                    head: T;
                    tail: Array<T>;

                    private constructor new;
                    public constructor of(first: T, rest: T...) = FrozenList.new(first, rest);
                    public constructor empty() = FrozenList.empty();
                """ + members + """

                    public borrow fn first(): T = this.head;
                }
                """;
    }

    /// ZEP-0237: the read-only two-parameter map fixture. The key position is the only lookup
    /// argument and the value position is the only lookup result.
    private static final String SCOPED_MAP = """
            class File {
                public constructor new;
            }
            class Map<K admits scoped, V admits scoped> {
                storedKey: K;
                value: V;

                public constructor new;

                public borrow fn get(key: K): V = this.value;
                public borrow fn size(): Int = 1;
                public borrow fn isEmpty(): Boolean = false;
            }
            """;

    private static String mapWithMembers(final String members) {
        return """
                class File {
                    public constructor new;
                }
                class Map<K admits scoped, V admits scoped> {
                    storedKey: K;
                    value: V;

                    public constructor new;
                """ + members + """

                    public borrow fn get(key: K): V = this.value;
                }
                """;
    }

    private static String mutableBuffer(final String members) {
        return """
                class File {
                    public constructor new;
                }
                class ScopedBuffer<T admits scoped> {
                    head: T;
                    tail: Array<T>;

                    private constructor new;
                    public constructor of(first: T, rest: T...) = ScopedBuffer.new(first, rest);
                    public mut put(value: T): Unit { }
                """ + members + """

                    public borrow fn get(index: Int): T = this.head;
                }
                """;
    }

    @Test
    public void parsesAdmissibilityMarkersIntoTypeParameters() {
        final var declarations = parse(BOX);
        final var box = (Stmt.ClassDecl) declarations.stream()
                .filter(Stmt.ClassDecl.class::isInstance)
                .filter(declaration ->
                        ((Stmt.ClassDecl) declaration).name().lexeme().equals("Box"))
                .findFirst()
                .orElseThrow();
        final var parameter = box.typeParameters().getFirst();
        assertTrue(parameter.admitsScopedArguments());
        assertTrue(parameter.admitsOnceArguments());
    }

    /// ZEP-0224: a callback over a relative `admits scoped` type parameter may carry the derived
    /// `scoped` marker on its parameter and on its result.
    @Test
    public void parsesDerivedCallbackQualifiers() {
        final var parsed = parse("""
                fn use<T admits scoped>(callback: (scoped T) -> scoped T): Unit = ();
                """);
        final var function = (Stmt.FunctionDeclaration) parsed.stream()
                .filter(Stmt.FunctionDeclaration.class::isInstance)
                .findFirst()
                .orElseThrow();
        final var callback =
                (FunctionDescriptor) function.typeDescriptor().parameters().getFirst();
        assertTrue(callback.isScopedParameter(0));
        assertTrue(callback.scopedResult());
        assertEquals("(scoped T) -> scoped T", TypeFormatter.format(callback));
    }

    @Test
    public void formatsTheInnerWritableForm() {
        final var type = TypeDescriptor.qualifiedGenericOf(
                TypeDescriptor.ofName("Box"), List.of(TypeDescriptor.ofInt()), true, false);
        assertEquals("Box<scoped Int>", TypeFormatter.format(type));
        final var once = TypeDescriptor.qualifiedGenericOf(
                TypeDescriptor.ofName("Box"), List.of(TypeDescriptor.ofInt()), false, true);
        assertEquals("Box<once Int>", TypeFormatter.format(once));
        final var both = TypeDescriptor.qualifiedGenericOf(
                TypeDescriptor.ofName("Box"), List.of(TypeDescriptor.ofInt()), true, true);
        assertEquals("Box<scoped once Int>", TypeFormatter.format(both));
        final var parsed = parse("""
                class Box<T admits scoped + once> {
                    value: T;
                    public constructor new;
                }
                fn take(box: Box<scoped once Int>): Unit = ();
                """);
        final var function = (Stmt.FunctionDeclaration) parsed.stream()
                .filter(Stmt.FunctionDeclaration.class::isInstance)
                .findFirst()
                .orElseThrow();
        final var container =
                (GenericDescriptor) function.typeDescriptor().parameters().getFirst();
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

    /// ZEP-0226: a join of containers from different origins is a local with a fresh token.
    @Test
    public void joinsContainersFromDifferentOrigins() {
        assertNoResolutionErrors(BOX + """
                fn pick(flag: Boolean, first: scoped File, second: scoped File): Unit {
                    let chosen = if (flag) then Box.new(first) else Box.new(second);
                }
                """);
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
        // ZEP-0226: the join of two separately constructed containers is accepted.
        assertNoResolutionErrors(FROZEN_LIST + """
                fn pick(flag: Boolean, first: scoped File, second: scoped File): Unit {
                    let list = if (flag) then FrozenList.of(first) else FrozenList.of(second);
                }
                """);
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

    /// ZEP-0235: the affine multi-element fixture stores a chain of cells, not an `Array<T>`.
    private static final String AFFINE_LIST = """
            class File {
                public constructor new;
            }
            class Cell<T> {
                value: T;
                next: Cell<T>?;
                public constructor new;
            }
            class AffineList<T admits once> {
                head: T;
                tail: Cell<T>?;

                private constructor new;
                public constructor of(first: T, rest: T...) = AffineList.new(first, null);

                public at(index: Int): T = this.head;
                public first(): T = this.head;
                public last(): T = this.head;
                public borrow fn size(): Int = 1;
                public borrow fn isEmpty(): Boolean = false;
            }
            """;

    @Test
    public void admitsTheAffineMultiElementFixture() {
        assertNoContainerShapeError(AFFINE_LIST);
        assertNoResolutionErrors(AFFINE_LIST);
    }

    /// ZEP-0225: the mutable scoped container is a separate admitted shape. A write accepts only a
    /// value with the receiver's origin, and a receiver-tied `get` result qualifies.
    @Test
    public void admitsTheMutableScopedContainer() {
        assertNoContainerShapeError(SCOPED_BUFFER);
        assertNoResolutionErrors(SCOPED_BUFFER + """
                fn write(file: scoped File): Unit {
                    let buffer: &ScopedBuffer<scoped File> = ScopedBuffer.of(file);
                    buffer.put(file);
                }
                fn rotate(buffer: &ScopedBuffer<scoped File>): Unit {
                    buffer.put(buffer.get(0));
                }
                """);
    }

    /// ZEP-0225 stage 2: a read-only admitted container may opt into element covariance with `out`.
    /// The qualifier stays invariant: a scoped container never becomes an unqualified one.
    @Test
    public void acceptsElementCovarianceAndGatesTheQualifier() {
        final var source = """
                contract Named { }
                class File is Named {
                    public constructor new;
                }
                class Box<out T admits scoped> {
                    property value: T;
                    private constructor new;
                    public constructor of(value: T) = Box.new(value);
                    public borrow fn get(): T = this.value;
                }
                """;
        assertNoResolutionErrors(source + """
                fn widen(file: scoped File): Unit {
                    let box: Box<scoped Named> = Box.of(file);
                }
                """);
        assertResolutionErrorContaining(source + """
                fn take(plain: Box<scoped File>): Unit = ();
                fn keep(file: File): Unit {
                    let box: Box<File> = Box.of(file);
                    take(box);
                }
                """, "same qualifier");
    }

    /// A write member puts the element in a contravariant position, so `out` is rejected.
    @Test
    public void rejectsCovarianceOnAMutableContainer() {
        assertResolutionErrorContaining("""
                class File {
                    public constructor new;
                }
                class ScopedBuffer<out T admits scoped> {
                    head: T;
                    public constructor new;
                    public mut put(value: T): Unit { }
                }
                """, "Covariant");
    }

    /// ZEP-0225 stage 3: projections compose with origins. `in` is rejected in result position and
    /// on a scoped container, because a write-only view carries no origin authority.
    /// ZEP-0225: two containers built from the same scoped value share one origin, so the covariant
    /// widening is accepted. The opposite direction is rejected.
    @Test
    public void acceptsSameOriginCovariance() {
        final var source = """
                contract Animal { }
                class Dog is Animal {
                    public constructor new;
                }
                class Box<out T admits scoped> {
                    property value: T;
                    private constructor new;
                    public constructor of(value: T) = Box.new(value);
                    public borrow fn get(): T = this.value;
                }
                """;
        assertNoResolutionErrors(source + """
                fn take(box: Box<scoped Animal>): Unit = ();
                fn widen(dog: scoped Dog): Unit {
                    let precise: Box<scoped Dog> = Box.of(dog);
                    take(precise);
                }
                """);
        assertResolutionErrorContaining(source + """
                fn take(box: Box<scoped Dog>): Unit = ();
                fn narrow(animal: scoped Animal): Unit {
                    let wide: Box<scoped Animal> = Box.of(animal);
                    take(wide);
                }
                """, "Expected");
    }

    /// ZEP-0226: a join of two origins produces a fresh token and stays usable as a local. A join
    /// that mixes a scoped and an unscoped branch promotes to the scoped origin.
    @Test
    public void joinsCrossOriginAndMixedBranches() {
        assertNoResolutionErrors(FROZEN_LIST + """
                fn pick(flag: Boolean, first: FrozenList<scoped File>,
                        second: FrozenList<scoped File>): Int {
                    let selected = if (flag) then first else second;
                    return selected.size();
                }
                fn promote(flag: Boolean, scopedPart: FrozenList<scoped File>,
                           plain: FrozenList<File>): Boolean {
                    let selected = if (flag) then scopedPart else plain;
                    return selected.isEmpty();
                }
                """);
    }

    /// ZEP-0226: an affine branch promotes the join, so the result stays affine.
    @Test
    public void joinsAnAffineBranchWithAPlainOne() {
        assertNoResolutionErrors(AFFINE_LIST + """
                fn pick(flag: Boolean, affine: once AffineList<File>,
                        plain: AffineList<File>): Int {
                    let chosen = if (flag) then affine else plain;
                    return chosen.size();
                }
                """);
    }

    /// ZEP-0226 stage 3: an `empty` factory is admitted, its value carries no origin, and a scoped
    /// parameter adopts it at the use site.
    @Test
    public void adoptsAnEmptyFactoryAtTheUseSite() {
        final var source = """
                class File {
                    public constructor new;
                }
                class FrozenList<T admits scoped> {
                    head: T;
                    tail: Array<T>;
                    private constructor new;
                    public constructor of(first: T, rest: T...) = FrozenList.new(first, rest);
                    public constructor empty() = FrozenList.empty();
                    public borrow fn size(): Int = this.tail.length + 1;
                    public borrow fn isEmpty(): Boolean = false;
                }
                """;
        assertNoContainerShapeError(source);
        assertNoResolutionErrors(source + """
                fn take(list: FrozenList<scoped File>): Unit = ();
                fn use(): Unit = take(FrozenList.empty());
                """);
        // A local bound to the unqualified type stays origin-free and cannot enter a scoped use.
        assertResolutionErrorContaining(source + """
                fn take(list: FrozenList<scoped File>): Unit = ();
                fn use(): Unit {
                    let empty: FrozenList<File> = FrozenList.empty();
                    take(empty);
                }
                """, "same qualifier");
    }

    /// ZEP-0226 stage 4: `clear` and removal keep the receiver's origin, need the sealed view, and
    /// the removed element cannot escape. An empty mutable factory is admitted.
    @Test
    public void emptiesAndRemovesFromAMutableContainer() {
        final var source = mutableBuffer("""
                    public constructor empty() = ScopedBuffer.empty();
                    public mut clear(): Unit { }
                    public mut remove(): T? = null;
                """);
        assertNoContainerShapeError(source);
        assertNoResolutionErrors(source + """
                fn clearIt(buffer: &ScopedBuffer<scoped File>): Unit = buffer.clear();
                """);
        assertResolutionErrorContaining(source + """
                fn clearIt(buffer: ScopedBuffer<scoped File>): Unit = buffer.clear();
                """, "mutable reference");
        assertResolutionErrorContaining(source + """
                fn takeOne(buffer: &ScopedBuffer<scoped File>): File? = buffer.remove();
                """, "escapes through the return type");
    }

    /// ZEP-0226 stage 5: an empty value that cannot adopt a required origin reports ZR2048, and a
    /// joined origin escapes only through the ordinary escape check.
    @Test
    public void routesNonAdoptableEmptyValuesAndJoinedEscapes() {
        assertResolutionErrorContaining(SCOPED_BUFFER + """
                class FrozenList<T admits scoped> {
                    head: T;
                    tail: Array<T>;
                    private constructor new;
                    public constructor of(first: T, rest: T...) = FrozenList.new(first, rest);
                    public constructor empty() = FrozenList.empty();
                }
                fn refill(buffer: &ScopedBuffer<scoped FrozenList<File>>): Unit {
                    buffer.put(FrozenList.empty());
                }
                """, "cannot adopt the required origin");
        assertResolutionErrorContaining(BOX + """
                fn leak(flag: Boolean, first: scoped File, second: scoped File): File {
                    let chosen = if (flag) then Box.new(first) else Box.new(second);
                    return chosen.get();
                }
                """, "escapes through the return type");
    }

    /// ZEP-0226 validation: an empty branch joined with a non-empty one takes the non-empty
    /// origin, and `scoped Any` has no source form.
    @Test
    public void joinsAnEmptyBranchIntoTheNonEmptyOrigin() {
        assertNoResolutionErrors(FROZEN_LIST + """
                fn keep(file: scoped File): Unit = ();
                fn use(flag: Boolean, file: scoped File): Unit {
                    let empty: FrozenList<scoped File> = FrozenList.empty();
                    let full = FrozenList.of(file);
                    let list = if (flag) then empty else full;
                    keep(list.at(0));
                }
                """);
        assertParseError("""
                fn take(value: scoped Any): Unit = ();
                """);
    }

    /// ZEP-0237 stage 1: a free function's result follows the unique source parameter that mentions
    /// the relative type parameter it names. Zero or two source parameters are rejected.
    @Test
    public void followsTheRelativeResultParameter() {
        assertNoResolutionErrors("""
                class File {
                    public constructor new;
                }
                fn identity<T admits scoped>(value: T): T = value;
                fn use(file: scoped File, plain: File): Unit {
                    let scopedSame = identity(file);
                    let plainSame = identity(plain);
                }
                """);
        assertNoResolutionErrors(FROZEN_LIST + """
                fn firstOf<T admits scoped>(values: FrozenList<scoped T>): T = values.first();
                """);
        assertResolutionErrorContaining("""
                fn invent<T admits scoped>(): T = null;
                """, "no parameter supplies it");
        assertResolutionErrorContaining("""
                fn pick<T admits scoped>(first: T, second: T): T = first;
                """, "more than one parameter");
    }

    /// ZEP-0237 stage 3, affine half: an `admits once` relative result lets the value leave, and a
    /// relative call result from another origin still fails the ordinary escape check.
    @Test
    public void followsTheRelativeAffineResultAndRejectsForeignOrigins() {
        assertNoResolutionErrors("""
                class File {
                    public constructor new;
                }
                fn identityOnce<T admits once>(value: T): T = value;
                fn use(file: once File): Unit {
                    let same = identityOnce(file);
                }
                """);
        // A relative scoped result stays a scoped value: the caller keeps the argument's origin.
        assertNoResolutionErrors("""
                class File {
                    public constructor new;
                }
                fn identity<T admits scoped>(value: T): T = value;
                fn use(file: scoped File): Unit {
                    let same = identity(file);
                    keep(same);
                }
                fn keep(value: scoped File): Unit = ();
                """);
        // The call result carries the argument's origin, so it cannot leave through an unscoped
        // result type.
        assertResolutionErrorContaining("""
                class File {
                    public constructor new;
                }
                fn identity<T admits scoped>(value: T): T = value;
                fn leak(file: scoped File): File {
                    return identity(file);
                }
                """, "escapes through the return type");
    }

    /// ZEP-0237 stage 4: a declared multi-parameter application keeps one qualifier per position.
    @Test
    public void parsesPerPositionQualifiers() {
        final var parsed = parse("""
                class File {
                    public constructor new;
                }
                class Map<K, V> {
                    key: K;
                    value: V;
                    public constructor new;
                }
                fn take(map: Map<scoped File, scoped File>): Unit = ();
                """);
        final var function = (Stmt.FunctionDeclaration) parsed.stream()
                .filter(Stmt.FunctionDeclaration.class::isInstance)
                .findFirst()
                .orElseThrow();
        final var type =
                (GenericDescriptor) function.typeDescriptor().parameters().getFirst();
        assertEquals(2, type.typeParameters().size());
        assertTrue(type.isScopedAt(0));
        assertTrue(type.isScopedAt(1));
        assertEquals("Map<scoped File, scoped File>", TypeFormatter.format(type));
    }

    /// ZEP-0237: `get` returns the value position, so the element view follows that position's
    /// origin instead of the key's.
    @Test
    public void readsTheValuePositionOfATwoParameterContainer() {
        assertNoResolutionErrors(PAIR_LIST + """
                fn keep(file: scoped File): Unit = ();
                fn use(pairs: PairList<scoped File, scoped File>): Unit {
                    keep(pairs.get(0));
                    let count = pairs.size();
                }
                """);
        assertResolutionErrorContaining(PAIR_LIST + """
                fn leak(pairs: PairList<scoped File, scoped File>): File = pairs.get(0);
                """, "escapes through the return type");
        // An unqualified value position is not an element view, so its read stays ordinary.
        assertNoResolutionErrors(PAIR_LIST + """
                fn plain(pairs: PairList<scoped File, File>): File = pairs.get(0);
                """);
    }

    @Test
    public void admitsTheReadOnlyMapFixture() {
        assertNoContainerShapeError(SCOPED_MAP);
        assertNoResolutionErrors(SCOPED_MAP + """
                fn take(map: Map<scoped File, scoped File>): Unit = ();
                fn partial(map: Map<scoped File, File>): Unit = ();
                """);
    }

    /// ZEP-0237: the lookup returns the value position, so its origin is the value's and not the
    /// key's.
    @Test
    public void tracksTheValueOriginOfAMapLookup() {
        assertNoResolutionErrors(SCOPED_MAP + """
                fn keep(file: scoped File): Unit = ();
                fn use(key: scoped File, value: scoped File): Unit {
                    let map = Map.new(key, value);
                    keep(map.get(key));
                    let count = map.size();
                }
                """);
        assertResolutionErrorContaining(SCOPED_MAP + """
                fn leak(map: Map<scoped File, scoped File>, key: scoped File): File {
                    return map.get(key);
                }
                """, "escapes through the return type");
        assertNoResolutionErrors(SCOPED_MAP + """
                fn plain(map: Map<scoped File, File>, key: scoped File): File = map.get(key);
                """);
    }

    @Test
    public void rejectsAPublishingOrTransformingMapMember() {
        assertResolutionErrorContaining(
                mapWithMembers("    public borrow fn values(): Array<V> = [this.value];"),
                "collection-returning member");
        assertResolutionErrorContaining(
                mapWithMembers("    public borrow fn putValue(value: V): Unit { }"),
                "takes an element without returning one");
        assertResolutionErrorContaining(
                mapWithMembers("    public borrow fn each(callback: (V) -> Int): Unit = ();"),
                "callback-taking member");
        assertResolutionErrorContaining(
                mapWithMembers("    public borrow fn both(k: K, v: V): V = this.value;"),
                "more than one element position");
        assertResolutionErrorContaining(
                mapWithMembers("    public borrow fn echo(key: K): K = this.storedKey;"),
                "returns the position it takes");
        assertResolutionErrorContaining("""
                class File {
                    public constructor new;
                }
                class HalfMap<K admits scoped, V admits scoped> {
                    storedKey: K;
                    public constructor new;
                }
                """, "requires at least one 'K' and 'V' element");
    }

    /// ZEP-0237: the resolver checks each qualified position against its own type parameter.
    @Test
    public void rejectsAQualifierOnAnUnqualifiedPosition() {
        final var source = """
                class File {
                    public constructor new;
                }
                class Partial<K, V admits scoped> {
                    storedKey: K;
                    value: V;
                    public constructor new;
                }
                """;
        assertResolutionErrorContaining(source + """
                fn take(partial: Partial<scoped File, File>): Unit = ();
                """, "does not admit a scoped type argument");
        assertNoResolutionErrors(source + """
                fn take(partial: Partial<File, scoped File>): Unit = ();
                """);
    }

    /// ZEP-0237 stage 5: `concat` joins the two input origins and `zip` requires them to match.
    @Test
    public void joinsOriginsWhenConcatenating() {
        assertNoResolutionErrors(COMBINING_LIST);
        assertNoResolutionErrors(COMBINING_LIST + """
                fn use(first: FrozenList<scoped File>, second: FrozenList<scoped File>): Unit {
                    let joined = first.concat(second);
                }
                """);
        assertNoResolutionErrors(COMBINING_LIST + """
                fn use(list: FrozenList<scoped File>): Unit {
                    let zipped = list.zip(list);
                }
                """);
    }

    @Test
    public void rejectsZipOfDifferentOrigins() {
        assertResolutionErrorContaining(COMBINING_LIST + """
                fn use(first: FrozenList<scoped File>, second: FrozenList<scoped File>): Unit {
                    let zipped = first.zip(second);
                }
                """, "both inputs must share a single origin");
    }

    /// ZEP-0226 and ZEP-0237 stage 5: an empty input has no origin, so `concat` takes the other
    /// input's origin and a later `zip` against that input is accepted.
    @Test
    public void usesTheNonEmptyOriginWhenConcatenating() {
        assertNoResolutionErrors(COMBINING_LIST + """
                fn use(second: FrozenList<scoped File>): Unit {
                    let empty: FrozenList<File> = FrozenList.empty();
                    let joined = empty.concat(second);
                    let zipped = joined.zip(second);
                }
                """);
        assertResolutionErrorContaining(COMBINING_LIST + """
                fn use(second: FrozenList<scoped File>, third: FrozenList<scoped File>): Unit {
                    let empty: FrozenList<File> = FrozenList.empty();
                    let joined = empty.concat(second);
                    let zipped = joined.zip(third);
                }
                """, "both inputs must share a single origin");
    }

    /// ZEP-0237 stage 5: the joined result keeps a fresh origin, so an element read from it cannot
    /// leave the enclosing scope.
    @Test
    public void rejectsEscapingAJoinedContainer() {
        assertResolutionErrorContaining(COMBINING_LIST + """
                fn leak(first: FrozenList<scoped File>, second: FrozenList<scoped File>): File {
                    let joined = first.concat(second);
                    return joined.first();
                }
                """, "escapes through the return type");
    }

    /// Only the two combinator names are accepted: another member that takes the same container
    /// stays rejected.
    @Test
    public void rejectsOtherMultiSourceMembers() {
        assertResolutionErrorContaining(
                listWithMembers(
                        "    public borrow fn combine(other: FrozenList<scoped T>): FrozenList<scoped T> = null;"),
                "takes the element");
    }

    /// ZEP-0237: construction checks each argument against its own position, so independent key and
    /// value origins are accepted while two origins in one position stay rejected.
    @Test
    public void checksConstructionPositionsIndependently() {
        assertNoResolutionErrors(PAIR_LIST + """
                fn make(key: scoped File, value: scoped File): Unit {
                    let pairs = PairList.of(key, value);
                }
                """);
        assertResolutionErrorContaining(PAIR_LIST + """
                fn make(first: scoped File, second: scoped File, value: scoped File): Unit {
                    let pairs = PairList.ofKeys(first, second, value);
                }
                """, "single origin");
    }

    @Test
    public void rejectsInProjectionsInResultsAndOnScopedContainers() {
        assertResolutionErrorContaining("""
                class File {
                    public constructor new;
                }
                class Plain<T> {
                    value: T;
                    public constructor new;
                }
                fn bad(): Plain<in File> = null;
                """, "result position");
        assertResolutionErrorContaining(SCOPED_BUFFER + """
                fn take(buffer: ScopedBuffer<scoped in File>): Unit = ();
                """, "scoped container");
    }

    @Test
    public void rejectsAForeignOrUnscopedWrite() {
        assertResolutionErrorContaining(SCOPED_BUFFER + """
                fn foreign(buffer: &ScopedBuffer<scoped File>, other: scoped File): Unit {
                    buffer.put(other);
                }
                """, "same-origin");
        assertResolutionErrorContaining(SCOPED_BUFFER + """
                fn unscoped(buffer: &ScopedBuffer<scoped File>, plain: File): Unit {
                    buffer.put(plain);
                }
                """, "unscoped value");
    }

    @Test
    public void requiresASealedViewForTheWrite() {
        assertResolutionErrorContaining(SCOPED_BUFFER + """
                fn readOnly(buffer: ScopedBuffer<scoped File>, file: scoped File): Unit {
                    buffer.put(file);
                }
                """, "mutable reference");
    }

    @Test
    public void rejectsUnsoundMutableContainerShapes() {
        assertResolutionErrorContaining(
                mutableBuffer("    public mut replaceAll(value: T): T = this.head;"), "not the element write");
        assertResolutionErrorContaining(
                mutableBuffer("    public mut remove(index: Int): T = this.head;"), "not the element write");
        assertResolutionErrorContaining(
                mutableBuffer("    public borrow fn replace(value: T): Unit { }"), "takes the element");
        assertResolutionErrorContaining(
                mutableBuffer("    public borrow fn all(): Array<T> = [this.head];"), "collection-returning member");
        assertResolutionErrorContaining(mutableBuffer("    public peek(): T = this.head;"), "not 'borrow'");
        assertResolutionErrorContaining(
                mutableBuffer("    public mut property current: T;"), "mutable field or property");
        assertResolutionErrorContaining("""
                class AffineBuffer<T admits once> {
                    head: T;
                    public constructor new;
                    public mut put(value: T): Unit { }
                }
                """, "mutable affine container");
        assertResolutionErrorContaining("""
                class File {
                    public constructor new;
                }
                class TwoBuffer<T admits scoped, U admits scoped> {
                    head: T;
                    public constructor new;
                    public mut put(value: T): Unit { }
                }
                """, "more than one element type parameter");
    }

    @Test
    public void normalizesAnInnerAffineArgumentToTheOuterForm() {
        final var declarations = parse("""
                class File {
                    public constructor new;
                }
                class AffineList<T admits once> {
                    head: T;
                    public constructor of(first: T) = null;
                }
                fn take(list: AffineList<once File>): Unit = ();
                """);
        final var take = declarations.stream()
                .filter(Stmt.FunctionDeclaration.class::isInstance)
                .map(Stmt.FunctionDeclaration.class::cast)
                .filter(function -> function.name().lexeme().equals("take"))
                .findFirst()
                .orElseThrow();
        final var applied =
                (GenericDescriptor) take.typeDescriptor().parameters().getFirst();
        assertTrue(applied.isOnce());
        assertEquals("AffineList<once File>", TypeFormatter.format(applied));
    }

    /// The receiver-conditional view: a `once AffineList<T>` receiver consumes through an element
    /// accessor and stays borrowable through `size`/`isEmpty`. A plain receiver keeps ordinary reads.
    @Test
    public void viewsAffineElementsThroughTheConsumingReceiver() {
        assertNoResolutionErrors(AFFINE_LIST + """
                fn consumeFirst(list: once AffineList<File>): once File = list.first();
                fn inspect(list: once AffineList<File>): Boolean = list.isEmpty();
                fn readFirst(list: AffineList<File>): File = list.first();
                """);
    }

    /// Construction promotion: one affine argument makes the result affine, while an all-plain
    /// construction stays plain. The consuming view then applies to the promoted value.
    @Test
    public void promotesMixedConstructionToAnAffineResult() {
        assertNoResolutionErrors(AFFINE_LIST + """
                fn make(first: once File, second: File): once AffineList<File> {
                    return AffineList.of(first, second);
                }
                """);
        assertResolutionErrorContaining(AFFINE_LIST + """
                fn use(first: once File, second: File): Unit {
                    let list = AffineList.of(first, second);
                    list.first();
                    list.first();
                }
                """, "already consumed");
    }

    @Test
    public void allowsTheVariadicOnceConstructionException() {
        assertNoContainerShapeError("""
                class File {
                    public constructor new;
                }
                class Cell<T> {
                    value: T;
                    next: Cell<T>?;
                    public constructor new;
                }
                class AffineList<T admits once> {
                    head: T;
                    tail: Cell<T>?;
                    private constructor new;
                    public constructor of(first: once T, rest: once T...) =
                        AffineList.new(first, null);
                    public first(): T = this.head;
                    public borrow fn size(): Int = 1;
                }
                """);
        assertParseError("""
                class File {
                    public constructor new;
                }
                fn collect(first: once File, rest: once File...): Unit = ();
                """);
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

    /// ZEP-0224: the derived shape pairs a `scoped` callback parameter and result with a scoped
    /// container result. `FrozenList<scoped R>` normalizes to the canonical `scoped FrozenList<R>`.
    @Test
    public void admitsTheDerivedTransformationShape() {
        final var parsed = parse("""
                class FrozenList<T admits scoped> {
                    head: T;
                    tail: Array<T>;

                    private constructor new;
                    public constructor of(first: T, rest: T...) = FrozenList.new(first, rest);

                    public map<R admits scoped>(transform: (scoped T) -> scoped R): FrozenList<scoped R> = null;
                    public flatMap<R admits scoped>(transform: (scoped T) -> FrozenList<scoped R>): FrozenList<scoped R> = null;
                }
                """);
        final var list = (Stmt.ClassDecl) parsed.stream()
                .filter(Stmt.ClassDecl.class::isInstance)
                .findFirst()
                .orElseThrow();
        final var map = list.methods().stream()
                .filter(method -> method.name().lexeme().equals("map"))
                .findFirst()
                .orElseThrow();
        final var mapCallback =
                (FunctionDescriptor) map.typeDescriptor().parameters().getFirst();
        assertTrue(mapCallback.isScopedParameter(0));
        assertTrue(mapCallback.scopedResult());
        final var mapResult = (GenericDescriptor) map.typeDescriptor().returnType();
        assertTrue(mapResult.isScoped());
        final var flatMap = list.methods().stream()
                .filter(method -> method.name().lexeme().equals("flatMap"))
                .findFirst()
                .orElseThrow();
        final var flatMapResult = (GenericDescriptor) flatMap.typeDescriptor().returnType();
        assertTrue(flatMapResult.isScoped());
        assertEquals(TypeFormatter.format(map.typeDescriptor().parameters().getFirst()), "(scoped T) -> scoped R");
    }

    /// ZEP-0224: the expected result type picks the derived or independent overload. A scoped
    /// expected container selects the scoped-returning member; an unscoped expected container leaves
    /// the choice to the existing first-match path.
    @Test
    public void selectsTheTransformationShapeFromTheExpectedQualifier() {
        final var parsed = parse("""
                class FrozenList<T admits scoped> {
                    head: T;
                    tail: Array<T>;

                    private constructor new;
                    public constructor of(first: T, rest: T...) = FrozenList.new(first, rest);

                    public map<R>(transform: (T) -> R): FrozenList<R> = null;
                    public map<R admits scoped>(transform: (scoped T) -> scoped R): FrozenList<scoped R> = null;
                }
                """);
        final var list = (Stmt.ClassDecl) parsed.stream()
                .filter(Stmt.ClassDecl.class::isInstance)
                .findFirst()
                .orElseThrow();
        final var scopedExpected = TypeDescriptor.qualifiedGenericOf(
                TypeDescriptor.ofName("FrozenList"), List.of(TypeDescriptor.ofInt()), true, false);
        final var derived = MemberInteropResolver.selectByExpectedQualifier(list.methods(), scopedExpected);
        assertNotNull(derived);
        final var derivedResult = (GenericDescriptor) derived.typeDescriptor().returnType();
        assertTrue(derivedResult.isScoped());
        final var plainExpected =
                TypeDescriptor.genericOf(TypeDescriptor.ofName("FrozenList"), List.of(TypeDescriptor.ofInt()));
        assertNull(MemberInteropResolver.selectByExpectedQualifier(list.methods(), plainExpected));
    }

    /// ZEP-0224: a scoped container compares only with the same origin, and `contains` accepts only
    /// a same-origin argument.
    @Test
    public void rejectsComparingScopedContainersFromDifferentOrigins() {
        assertResolutionErrorContaining(FROZEN_LIST + """
                fn compare(first: FrozenList<scoped File>, second: FrozenList<scoped File>): Boolean =
                    first == second;
                """, "same origin");
    }

    @Test
    public void rejectsContainsWithAForeignOriginArgument() {
        assertResolutionErrorContaining("""
                class File {
                    public constructor new;
                }
                class FrozenList<T admits scoped> {
                    head: T;
                    tail: Array<T>;
                    private constructor new;
                    public constructor of(first: T, rest: T...) = FrozenList.new(first, rest);
                    public borrow fn size(): Int = this.tail.length + 1;
                    public borrow fn first(): T = this.head;
                    public contains(value: T): Boolean = false;
                }
                fn use(list: FrozenList<scoped File>, file: scoped File): Boolean = list.contains(file);
                """, "same-origin 'contains' argument");
    }

    @Test
    public void acceptsContainsWithAReceiverDerivedArgument() {
        assertNoResolutionErrors("""
                class File {
                    public constructor new;
                }
                class FrozenList<T admits scoped> {
                    head: T;
                    tail: Array<T>;
                    private constructor new;
                    public constructor of(first: T, rest: T...) = FrozenList.new(first, rest);
                    public borrow fn size(): Int = this.tail.length + 1;
                    public borrow fn first(): T = this.head;
                    public contains(value: T): Boolean = false;
                }
                fn use(list: FrozenList<scoped File>): Boolean = list.contains(list.first());
                """);
    }

    /// ZEP-0224: container equality derives from one `Eq<T>` evidence for the element type, so a
    /// container of `Int` compares without a separate `Eq<FrozenList<Int>>` witness. `fold` and
    /// `forEach` are `borrow` observations and are callable on a scoped receiver.
    @Test
    public void comparesContainersWithElementEq() {
        final var source = "import zeron.lang.Eq;\n" + FROZEN_LIST + """
                fn same(first: FrozenList<Int>): Boolean = first == first;
                """;
        CompiledStandardLibraryFixture.compilationService(
                        parse(source),
                        "AdmittedEq" + UUID.randomUUID().toString().replace("-", ""))
                .resolve();
    }

    @Test
    public void callsFoldAndForEachOnAScopedContainer() {
        assertNoResolutionErrors("""
                class File {
                    public constructor new;
                }
                class FrozenList<T admits scoped> {
                    head: T;
                    tail: Array<T>;
                    private constructor new;
                    public constructor of(first: T, rest: T...) = FrozenList.new(first, rest);
                    public borrow fn size(): Int = this.tail.length + 1;
                    public borrow fn fold<A>(initial: A, combine: (A, T) -> A): A = initial;
                    public borrow fn forEach(action: (T) -> Unit): Unit = ();
                }
                fn use(list: FrozenList<scoped File>): Int {
                    list.forEach({ f -> () });
                    return list.fold(0, { count, f -> count });
                }
                """);
    }

    /// ZEP-0224 end to end: the independent `map` overload resolves on the fixture and the lambda
    /// is checked against its element callback type.
    @Test
    public void callsMapWithTheIndependentShape() {
        assertNoResolutionErrors("""
                class FrozenList<T admits scoped> {
                    head: T;
                    tail: Array<T>;
                    private constructor new;
                    public constructor of(first: T, rest: T...) = FrozenList.new(first, rest);
                    public map<R>(transform: (T) -> R): FrozenList<R> =
                        FrozenList.of(transform(this.head));
                }
                fn use(list: FrozenList<Int>): FrozenList<Int> = list.map({ value -> value + 1 });
                """);
    }

    /// ZEP-0235: each affine transformation consumes the receiver and hands the element to a `once`
    /// callback. The independent result stays plain; the derived `map` result stays affine.
    @Test
    public void admitsAndCallsTheAffineTransformations() {
        final var source = """
                class File {
                    public constructor new;
                }
                class Cell<T> {
                    value: T;
                    next: Cell<T>?;
                    public constructor new;
                }
                class AffineList<T admits once> {
                    head: T;
                    tail: Cell<T>?;
                    private constructor new;
                    public constructor of(first: T, rest: T...) = AffineList.new(first, null);
                    public first(): T = this.head;
                    public borrow fn size(): Int = 1;
                    public once fn map<U>(transform: (once T) -> U): AffineList<U> =
                        AffineList.of(transform(this.first()));
                    public once fn flatMap<U>(transform: (once T) -> AffineList<U>): AffineList<U> =
                        transform(this.first());
                    public once fn fold<A>(initial: A, combine: (A, once T) -> A): A =
                        combine(initial, this.first());
                    public once fn forEach(action: (once T) -> Unit): Unit =
                        action(this.first());
                }
                """;
        assertNoContainerShapeError(source);
        assertNoResolutionErrors(source + """
                fn mapOne(list: once AffineList<File>): AffineList<Int> = list.map((file) -> 1);
                fn expandOne(list: once AffineList<File>): AffineList<Int> =
                    list.flatMap((file) -> AffineList.of(1));
                fn count(list: once AffineList<File>): Int = list.fold(0, (sum, file) -> sum);
                fn visit(list: once AffineList<File>): Unit = list.forEach((file) -> ());
                """);
    }

    @Test
    public void callsTheDerivedAffineMapShape() {
        assertNoResolutionErrors("""
                class File {
                    public constructor new;
                }
                class Cell<T> {
                    value: T;
                    next: Cell<T>?;
                    public constructor new;
                }
                class AffineList<T admits once> {
                    head: T;
                    tail: Cell<T>?;
                    private constructor new;
                    public constructor of(first: T, rest: T...) = AffineList.new(first, null);
                    public first(): T = this.head;
                    public once fn map<U admits once>(transform: (once T) -> once U): AffineList<once U> =
                        AffineList.of(transform(this.first()));
                }
                fn keep(list: once AffineList<File>): AffineList<once File> =
                    list.map((file) -> file);
                """);
    }

    /// ZEP-0235 stage 3 lowering: the consuming `map` and `forEach` calls emit and run. The element
    /// moves into the callback, and the callback result becomes the mapped element.
    @Test
    public void lowersConsumingMapAndForEachCalls() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var container = "AffineRun" + suffix;
        final var program = "AffineRunMain" + suffix;
        final var source =
                """
                class Cell<T> {
                    value: T;
                    next: Cell<T>?;
                    public constructor new;
                }
                class %s<T admits once> {
                    head: T;
                    tail: Cell<T>?;
                    private constructor new;
                    public constructor of(first: T, rest: T...) = %s.new(first, null);
                    public first(): T = this.head;
                    public once fn map<U>(transform: (once T) -> U): %s<U> =
                        %s.of(transform(this.first()));
                    public once fn forEach(action: (once T) -> Unit): Unit =
                        action(this.first());
                }
                fn emit(value: once Int): Unit { }
                fn mapped(): Int {
                    let list: once %s<Int> = %s.of(20);
                    let doubled = list.map((value) -> value * 2);
                    return doubled.first();
                }
                fn visited(): Unit {
                    let list: once %s<Int> = %s.of(1);
                    list.forEach((value) -> emit(value));
                }
                """.formatted(container, container, container, container, container, container, container, container);
        try {
            final var compiler = com.maruseron.zeron.CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(parseWithDiagnostics(source).compilationUnit()), program, "");
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                final var generated = loader.loadClass(program);
                assertEquals(40, generated.getMethod("mapped").invoke(null));
                generated.getMethod("visited").invoke(null);
            }
        } finally {
            Files.deleteIfExists(Path.of("dist", program + ".class"));
            Files.deleteIfExists(Path.of("dist", container + ".class"));
            Files.deleteIfExists(Path.of("dist", "Cell.class"));
        }
    }

    /// ZEP-0235: `map` and `forEach` walk a real three-cell chain. Each element moves out of its
    /// cell once, and the mapped result keeps the same number of cells.
    @Test
    public void lowersAMultiCellMapAndForEachWalk() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var container = "AffineWalk" + suffix;
        final var program = "AffineWalkMain" + suffix;
        final var source = """
                class Cell<T> {
                    value: T;
                    next: Cell<T>?;
                    public constructor new;
                    public once fn take(): T = this.value;
                    public borrow fn rest(): Cell<T>? = this.next;
                }
                class %s<T admits once> {
                    head: T;
                    tail: Cell<T>?;
                    private constructor new;
                    public constructor of(first: T, rest: T...) = %s.new(first, null);
                    public constructor ofThree(first: T, second: T, third: T) =
                        %s.new(first, Cell.new(second, Cell.new(third, null)));
                    public first(): T = this.head;
                    public borrow fn size(): Int = 1 + countCells(this.tail);
                    public once fn map<U>(transform: (once T) -> U): %s<U> {
                        let rest = mapCell(this.tail, transform);
                        return %s.new(transform(this.first()), rest);
                    }
                    public once fn forEach(action: (once T) -> Unit): Unit {
                        let rest = this.tail;
                        action(this.first());
                        eachCell(rest, action);
                    }
                }
                fn countCells<T>(cell: Cell<T>?): Int =
                    if (cell == null) then 0 else 1 + countCells(cell.rest());
                fn mapCell<T, U>(cell: Cell<T>?, transform: (once T) -> U): Cell<U>? {
                    if (cell == null) return null;
                    let next = mapCell(cell.rest(), transform);
                    let value = cell.take();
                    return Cell.new(transform(value), next);
                }
                fn eachCell<T>(cell: Cell<T>?, action: (once T) -> Unit): Unit {
                    if (cell == null) return;
                    let next = cell.rest();
                    let value = cell.take();
                    action(value);
                    eachCell(next, action);
                }
                fn mappedHead(): String {
                    let list: once %s<String> = %s.ofThree("ada", "grace", "edsger");
                    let mapped = list.map((text) -> text + "!");
                    return mapped.first();
                }
                fn mappedSize(): Int {
                    let list: once %s<String> = %s.ofThree("ada", "grace", "edsger");
                    let mapped = list.map((text) -> text + "!");
                    return mapped.size();
                }
                fn visitedCount(): Int {
                    let counts: &Array<Int> = [0];
                    let list: once %s<String> = %s.ofThree("ada", "grace", "edsger");
                    list.forEach((text) -> { counts[0] = counts[0] + 1; });
                    return counts[0];
                }
                """.formatted(
                        container, container, container, container, container, container, container, container,
                        container, container, container);
        try {
            final var compiler = com.maruseron.zeron.CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(parseWithDiagnostics(source).compilationUnit()), program, "");
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                final var generated = loader.loadClass(program);
                assertEquals("ada!", generated.getMethod("mappedHead").invoke(null));
                assertEquals(3, generated.getMethod("mappedSize").invoke(null));
                assertEquals(3, generated.getMethod("visitedCount").invoke(null));
            }
        } finally {
            Files.deleteIfExists(Path.of("dist", program + ".class"));
            Files.deleteIfExists(Path.of("dist", container + ".class"));
            Files.deleteIfExists(Path.of("dist", "Cell.class"));
        }
    }

    /// ZEP-0225: a write through the sealed `&` view runs. `put` stores the element and counts the
    /// write, so the test observes both the call and its effect.
    @Test
    public void lowersAWriteThroughTheSealedView() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var container = "ScopedWrite" + suffix;
        final var program = "ScopedWriteMain" + suffix;
        final var source = """
                class %s<T admits scoped> {
                    head: T;
                    writes: Int = 0;
                    private constructor new;
                    public constructor of(first: T, rest: T...) = %s.new(first);
                    public borrow fn count(): Int = this.writes;
                    public mut put(value: T): Unit {
                        this.writes = this.writes + 1;
                        this.head = value;
                    }
                }
                fn write(text: scoped String): Int {
                    let buffer: &%s<scoped String> = %s.of(text);
                    buffer.put(text);
                    buffer.put(text);
                    return buffer.count();
                }
                """.formatted(container, container, container, container);
        try {
            final var compiler = com.maruseron.zeron.CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(parseWithDiagnostics(source).compilationUnit()), program, "");
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                final var generated = loader.loadClass(program);
                assertEquals(2, generated.getMethod("write", String.class).invoke(null, "ada"));
            }
        } finally {
            Files.deleteIfExists(Path.of("dist", program + ".class"));
            Files.deleteIfExists(Path.of("dist", container + ".class"));
        }
    }

    /// ZEP-0226 stage 4: `clear` and removal run in place. `clearThenCount` returns 0 and
    /// `removeThenCount` returns the count after one removal.
    @Test
    public void clearsAndRemovesInPlace() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var container = "ClearBuffer" + suffix;
        final var program = "ClearBufferMain" + suffix;
        final var source = """
                class %s<T admits scoped> {
                    head: T;
                    size: Int = 1;
                    private constructor new;
                    public constructor of(first: T, rest: T...) = %s.new(first);
                    public borrow fn count(): Int = this.size;
                    public mut put(value: T): Unit { }
                    public mut clear(): Unit { this.size = 0; }
                    public mut remove(): T? {
                        if (this.size == 0) {
                            return null;
                        }
                        this.size = this.size - 1;
                        return this.head;
                    }
                }
                fn clearThenCount(text: scoped String): Int {
                    let buffer: &%s<scoped String> = %s.of(text);
                    buffer.clear();
                    return buffer.count();
                }
                fn removeThenCount(text: scoped String): Int {
                    let buffer: &%s<scoped String> = %s.of(text);
                    let value = buffer.remove();
                    return buffer.count();
                }
                """.formatted(container, container, container, container, container, container);
        try {
            final var compiler = com.maruseron.zeron.CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(parseWithDiagnostics(source).compilationUnit()), program, "");
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                final var generated = loader.loadClass(program);
                assertEquals(
                        0, generated.getMethod("clearThenCount", String.class).invoke(null, "ada"));
                assertEquals(
                        0, generated.getMethod("removeThenCount", String.class).invoke(null, "ada"));
            }
        } finally {
            Files.deleteIfExists(Path.of("dist", program + ".class"));
            Files.deleteIfExists(Path.of("dist", container + ".class"));
        }
    }

    @Test
    public void selectsTheAffineTransformationShapeFromTheExpectedQualifier() {
        final var parsed = parse("""
                class AffineList<T admits once> {
                    head: T;
                    tail: Cell<T>?;
                    public constructor of(first: T, rest: T...) = null;
                    public once fn map<U>(transform: (once T) -> U): AffineList<U> = null;
                    public once fn map<U admits once>(transform: (once T) -> once U): AffineList<once U> = null;
                }
                """);
        final var list = (Stmt.ClassDecl) parsed.stream()
                .filter(Stmt.ClassDecl.class::isInstance)
                .findFirst()
                .orElseThrow();
        final var onceExpected = TypeDescriptor.qualifiedGenericOf(
                TypeDescriptor.ofName("AffineList"), List.of(TypeDescriptor.ofInt()), false, true);
        final var derived = MemberInteropResolver.selectByExpectedQualifier(list.methods(), onceExpected);
        assertNotNull(derived);
        assertTrue(((GenericDescriptor) derived.typeDescriptor().returnType()).isOnce());
        final var plainExpected =
                TypeDescriptor.genericOf(TypeDescriptor.ofName("AffineList"), List.of(TypeDescriptor.ofInt()));
        assertNull(MemberInteropResolver.selectByExpectedQualifier(list.methods(), plainExpected));
    }

    @Test
    public void rejectsUnsoundAffineTransformationShapes() {
        assertResolutionErrorContaining("""
                class File {
                    public constructor new;
                }
                class AffineList<T admits once> {
                    head: T;
                    tail: Cell<T>?;
                    public constructor of(first: T, rest: T...) = null;
                    public once fn map<U>(transform: (T) -> U): AffineList<U> = null;
                }
                """, "callback-taking member");
        assertResolutionErrorContaining("""
                class File {
                    public constructor new;
                }
                class AffineList<T admits once> {
                    head: T;
                    tail: Cell<T>?;
                    public constructor of(first: T, rest: T...) = null;
                    public map<U>(transform: (once T) -> U): AffineList<U> = null;
                }
                """, "callback-taking member");
        assertResolutionErrorContaining("""
                class File {
                    public constructor new;
                }
                class AffineList<T admits once> {
                    head: T;
                    tail: Cell<T>?;
                    public constructor of(first: T, rest: T...) = null;
                    public once fn contains(value: T): Boolean = false;
                }
                """, "equality observation");
    }

    /// ZEP-0235: structural equality and hashing read every element, which an affine element
    /// cannot allow. Both get one dedicated diagnostic, ZR2049.
    @Test
    public void rejectsStructuralEqualityAndHashingOnAnAffineContainer() {
        assertResolutionErrorContaining(AFFINE_LIST + """
                fn same(first: AffineList<once File>, second: AffineList<once File>): Boolean =
                    first == second;
                """, "affine container");
        assertResolutionErrorContaining("""
                class Cell<T> {
                    value: T;
                    next: Cell<T>?;
                    public constructor new;
                }
                class AffineList<T admits once> deriving Eq, Hashable {
                    head: T;
                    tail: Cell<T>?;
                    private constructor new;
                    public constructor of(first: T, rest: T...) = AffineList.new(first, null);
                }
                """, "multi-element affine container");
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
                    mut clear(): Unit { }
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
                    each(action: (T) -> T): T = action(this.value);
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
        assertNoResolutionErrors("""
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
        final var index = ZeronLibraryIndexBuilder.fromCompilation(
                List.of(unit),
                _ -> "admitted",
                function -> function.typeDescriptor(),
                value -> value.type(),
                _ -> "admitted",
                "admitted",
                true);
        final var path = Path.of("target", "admitted-index-" + UUID.randomUUID() + ".bin");
        try {
            index.writeTo(path);
            final var loaded = ZeronLibraryIndex.readFrom(path);
            final var box = loaded.declarations().stream()
                    .filter(ZeronLibraryIndex.ClassExport.class::isInstance)
                    .map(ZeronLibraryIndex.ClassExport.class::cast)
                    .filter(exported -> exported.qualifiedName().equals("admitted.Box"))
                    .findFirst()
                    .orElseThrow();
            assertTrue(box.typeParameters().getFirst().admitsScopedArguments());
            assertTrue(box.typeParameters().getFirst().admitsOnceArguments());
            final var take = loaded.declarations().stream()
                    .filter(ZeronLibraryIndex.FunctionExport.class::isInstance)
                    .map(ZeronLibraryIndex.FunctionExport.class::cast)
                    .filter(exported -> exported.qualifiedName().endsWith("take"))
                    .findFirst()
                    .orElseThrow();
            final var parameter =
                    (GenericDescriptor) take.signature().parameters().getFirst();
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
        final var index = ZeronLibraryIndexBuilder.fromCompilation(
                List.of(unit),
                _ -> "multi",
                function -> function.typeDescriptor(),
                value -> value.type(),
                _ -> "multi",
                "multi",
                true);
        final var path = Path.of("target", "multi-index-" + UUID.randomUUID() + ".bin");
        try {
            index.writeTo(path);
            final var loaded = ZeronLibraryIndex.readFrom(path);
            final var list = loaded.declarations().stream()
                    .filter(ZeronLibraryIndex.ClassExport.class::isInstance)
                    .map(ZeronLibraryIndex.ClassExport.class::cast)
                    .filter(exported -> exported.qualifiedName().equals("multi.FrozenList"))
                    .findFirst()
                    .orElseThrow();
            assertTrue(list.typeParameters().getFirst().admitsScopedArguments());
            assertFalse(list.typeParameters().getFirst().admitsOnceArguments());
            assertTrue(list.methods().stream().anyMatch(method -> method.name().equals("at")));
            assertTrue(list.methods().stream().anyMatch(method -> method.name().equals("first")));
            assertTrue(list.methods().stream().anyMatch(method -> method.name().equals("last")));
            final var take = loaded.declarations().stream()
                    .filter(ZeronLibraryIndex.FunctionExport.class::isInstance)
                    .map(ZeronLibraryIndex.FunctionExport.class::cast)
                    .filter(exported -> exported.qualifiedName().endsWith("take"))
                    .findFirst()
                    .orElseThrow();
            final var parameter =
                    (GenericDescriptor) take.signature().parameters().getFirst();
            assertTrue(parameter.isScoped());
        } finally {
            Files.deleteIfExists(path);
        }
    }

    /// ZEP-0237 stage 6: a multi-parameter application keeps one qualifier per declared position
    /// across an API-index round trip, so a separate compilation sees the same `scoped`/`once`
    /// positions as the provider.
    @Test
    public void libraryIndexRoundTripsPerPositionQualifiers() throws IOException {
        final var unit = parseWithDiagnostics("""
                package positions;
                public class File {
                    public constructor new;
                }
                public class Map<K admits scoped + once, V admits scoped + once> {
                    storedKey: K;
                    value: V;
                    public constructor new;
                    public borrow fn get(key: K): V = this.value;
                }
                public fn takeBoth(map: Map<scoped File, scoped File>): Unit = ();
                public fn takeKeyOnly(map: Map<scoped File, File>): Unit = ();
                public fn takeValueOnly(map: Map<File, scoped File>): Unit = ();
                public fn takeOnce(map: Map<once File, File>): Unit = ();
                """).compilationUnit();
        final var index = ZeronLibraryIndexBuilder.fromCompilation(
                List.of(unit),
                _ -> "positions",
                function -> function.typeDescriptor(),
                value -> value.type(),
                _ -> "positions",
                "positions",
                true);
        final var path = Path.of("target", "positions-index-" + UUID.randomUUID() + ".bin");
        try {
            index.writeTo(path);
            final var loaded = ZeronLibraryIndex.readFrom(path);
            final var both = parameterNamed(loaded, "takeBoth");
            assertEquals(2, both.scopedPositions().size());
            assertTrue(both.isScopedAt(0));
            assertTrue(both.isScopedAt(1));
            final var keyOnly = parameterNamed(loaded, "takeKeyOnly");
            assertTrue(keyOnly.isScopedAt(0));
            assertFalse(keyOnly.isScopedAt(1));
            final var valueOnly = parameterNamed(loaded, "takeValueOnly");
            assertFalse(valueOnly.isScopedAt(0));
            assertTrue(valueOnly.isScopedAt(1));
            final var once = parameterNamed(loaded, "takeOnce");
            assertTrue(once.isOnceAt(0));
            assertFalse(once.isOnceAt(1));
            assertFalse(once.isScopedAt(0));
        } finally {
            Files.deleteIfExists(path);
        }
    }

    private static GenericDescriptor parameterNamed(final ZeronLibraryIndex index, final String name) {
        final var function = index.declarations().stream()
                .filter(ZeronLibraryIndex.FunctionExport.class::isInstance)
                .map(ZeronLibraryIndex.FunctionExport.class::cast)
                .filter(exported -> exported.qualifiedName().endsWith(name))
                .findFirst()
                .orElseThrow();
        return (GenericDescriptor) function.signature().parameters().getFirst();
    }

    @Test
    public void libraryIndexRoundTripsAnAffineContainerAndItsCallbackModes() throws IOException {
        final var unit = parseWithDiagnostics("""
                package affinmulti;
                public class Cell<T> {
                    public constructor new;
                }
                public class AffineList<T admits once> {
                    head: T;
                    tail: Cell<T>?;
                    private constructor new;
                    public constructor of(first: T, rest: T...) = AffineList.new(first, null);
                    public first(): T = this.head;
                    public once fn map<U>(transform: (once T) -> U): AffineList<U> = null;
                }
                public fn take(list: AffineList<once Cell<Int>>): Unit = ();
                """).compilationUnit();
        final var index = ZeronLibraryIndexBuilder.fromCompilation(
                List.of(unit),
                _ -> "affinmulti",
                function -> function.typeDescriptor(),
                value -> value.type(),
                _ -> "affinmulti",
                "affinmulti",
                true);
        final var path = Path.of("target", "affinmulti-index-" + UUID.randomUUID() + ".bin");
        try {
            index.writeTo(path);
            final var loaded = ZeronLibraryIndex.readFrom(path);
            final var list = loaded.declarations().stream()
                    .filter(ZeronLibraryIndex.ClassExport.class::isInstance)
                    .map(ZeronLibraryIndex.ClassExport.class::cast)
                    .filter(exported -> exported.qualifiedName().equals("affinmulti.AffineList"))
                    .findFirst()
                    .orElseThrow();
            assertTrue(list.typeParameters().getFirst().admitsOnceArguments());
            final var map = list.methods().stream()
                    .filter(method -> method.name().equals("map"))
                    .findFirst()
                    .orElseThrow();
            assertTrue(map.signature().onceReceiver());
            final var callback =
                    (FunctionDescriptor) map.signature().parameters().getFirst();
            assertTrue(callback.isOnceParameter(0));
            final var take = loaded.declarations().stream()
                    .filter(ZeronLibraryIndex.FunctionExport.class::isInstance)
                    .map(ZeronLibraryIndex.FunctionExport.class::cast)
                    .filter(exported -> exported.qualifiedName().endsWith("take"))
                    .findFirst()
                    .orElseThrow();
            final var parameter =
                    (GenericDescriptor) take.signature().parameters().getFirst();
            assertTrue(parameter.isOnce());
        } finally {
            Files.deleteIfExists(path);
        }
    }

    /// ZEP-0225 stage 4: the index carries the mutable shape and the extended variance meaning.
    @Test
    public void libraryIndexRoundTripsTheMutableShapeAndVariance() throws IOException {
        final var unit = parseWithDiagnostics("""
                package mutableindex;
                public class File {
                    public constructor new;
                }
                public class ScopedBuffer<T admits scoped> {
                    head: T;
                    public constructor of(first: T, rest: T...) = ScopedBuffer.new(first);
                    public mut put(value: T): Unit { }
                    public borrow fn get(index: Int): T = this.head;
                }
                public class Box<out T admits scoped> {
                    public property value: T;
                    public constructor new;
                }
                """).compilationUnit();
        final var index = ZeronLibraryIndexBuilder.fromCompilation(
                List.of(unit),
                _ -> "mutableindex",
                function -> function.typeDescriptor(),
                value -> value.type(),
                _ -> "mutableindex",
                "mutableindex",
                true);
        final var path = Path.of("target", "mutableindex-" + UUID.randomUUID() + ".bin");
        try {
            index.writeTo(path);
            final var loaded = ZeronLibraryIndex.readFrom(path);
            final var buffer = loaded.declarations().stream()
                    .filter(ZeronLibraryIndex.ClassExport.class::isInstance)
                    .map(ZeronLibraryIndex.ClassExport.class::cast)
                    .filter(exported -> exported.qualifiedName().equals("mutableindex.ScopedBuffer"))
                    .findFirst()
                    .orElseThrow();
            assertTrue(buffer.typeParameters().getFirst().admitsScopedArguments());
            final var put = buffer.methods().stream()
                    .filter(method -> method.name().equals("put"))
                    .findFirst()
                    .orElseThrow();
            assertTrue(put.mutating());
            final var box = loaded.declarations().stream()
                    .filter(ZeronLibraryIndex.ClassExport.class::isInstance)
                    .map(ZeronLibraryIndex.ClassExport.class::cast)
                    .filter(exported -> exported.qualifiedName().equals("mutableindex.Box"))
                    .findFirst()
                    .orElseThrow();
            assertTrue(box.typeParameters().getFirst().admitsScopedArguments());
            assertEquals(
                    com.maruseron.zeron.domain.TypeParameterDescriptor.Variance.COVARIANT,
                    box.typeParameters().getFirst().variance());
        } finally {
            Files.deleteIfExists(path);
        }
    }

    /// ZEP-0238 stage 6: refinement contracts, view types, scoped `iterator`, and receiver-tied
    /// view factories survive an API-index round trip for separate compilation.
    @Test
    public void libraryIndexRoundTripsViewRefinements() throws IOException {
        final var unit = parseWithDiagnostics("""
                package viewindex;
                public class File {
                    public constructor new;
                }
                public contract ScopedBag<T admits mutable + scoped> {
                    scoped fn iterator(): scoped &zeron.collections.Iterator<T>;
                }
                public class BagView<T admits mutable + scoped> is ScopedBag<T> {
                    public constructor new;
                    public scoped fn iterator(): scoped &zeron.collections.Iterator<T> = null;
                }
                public class Bag<T> {
                    public constructor new;
                    public scoped fn view(): scoped BagView<T> = null;
                }
                public fn consume(view: ScopedBag<scoped File>): Unit = ();
                """).compilationUnit();
        final var index = ZeronLibraryIndexBuilder.fromCompilation(
                List.of(unit),
                _ -> "viewindex",
                function -> function.typeDescriptor(),
                value -> value.type(),
                _ -> "viewindex",
                "viewindex",
                true);
        final var path = Path.of("target", "viewindex-" + UUID.randomUUID() + ".bin");
        try {
            index.writeTo(path);
            final var loaded = ZeronLibraryIndex.readFrom(path);
            final var scopedBag = loaded.declarations().stream()
                    .filter(ZeronLibraryIndex.ContractExport.class::isInstance)
                    .map(ZeronLibraryIndex.ContractExport.class::cast)
                    .filter(exported -> exported.qualifiedName().equals("viewindex.ScopedBag"))
                    .findFirst()
                    .orElseThrow();
            assertTrue(scopedBag.typeParameters().getFirst().admitsScopedArguments());
            final var contractIterator = scopedBag.methods().stream()
                    .filter(method -> method.name().equals("iterator"))
                    .findFirst()
                    .orElseThrow();
            assertTrue(contractIterator.signature().scopedReceiver());
            assertTrue(contractIterator.signature().scopedResult());
            final var view = loaded.declarations().stream()
                    .filter(ZeronLibraryIndex.ClassExport.class::isInstance)
                    .map(ZeronLibraryIndex.ClassExport.class::cast)
                    .filter(exported -> exported.qualifiedName().equals("viewindex.BagView"))
                    .findFirst()
                    .orElseThrow();
            assertTrue(view.methods().stream()
                    .anyMatch(method -> method.name().equals("iterator")
                            && method.signature().scopedReceiver()
                            && method.signature().scopedResult()));
            final var bag = loaded.declarations().stream()
                    .filter(ZeronLibraryIndex.ClassExport.class::isInstance)
                    .map(ZeronLibraryIndex.ClassExport.class::cast)
                    .filter(exported -> exported.qualifiedName().equals("viewindex.Bag"))
                    .findFirst()
                    .orElseThrow();
            final var factory = bag.methods().stream()
                    .filter(method -> method.name().equals("view"))
                    .findFirst()
                    .orElseThrow();
            assertTrue(factory.signature().scopedReceiver());
            assertTrue(factory.signature().scopedResult());
            final var viewResult = (GenericDescriptor) factory.signature().returnType();
            assertEquals("BagView", viewResult.name());
            final var consume = loaded.declarations().stream()
                    .filter(ZeronLibraryIndex.FunctionExport.class::isInstance)
                    .map(ZeronLibraryIndex.FunctionExport.class::cast)
                    .filter(exported -> exported.qualifiedName().endsWith("consume"))
                    .findFirst()
                    .orElseThrow();
            assertTrue(((GenericDescriptor) consume.signature().parameters().getFirst()).isScoped());
        } finally {
            Files.deleteIfExists(path);
        }
    }

    @Test
    public void qualifiersDoNotChangeTheRuntimeDescriptor() {
        final var plain = TypeDescriptor.genericOf(TypeDescriptor.ofName("Box"), List.of(TypeDescriptor.ofString()));
        final var qualified = TypeDescriptor.qualifiedGenericOf(
                TypeDescriptor.ofName("Box"), List.of(TypeDescriptor.ofString()), true, true);
        assertEquals(TypeDescriptor.toJavaClassDesc(plain), TypeDescriptor.toJavaClassDesc(qualified));
        final var plainList =
                TypeDescriptor.genericOf(TypeDescriptor.ofName("FrozenList"), List.of(TypeDescriptor.ofString()));
        final var qualifiedList = TypeDescriptor.qualifiedGenericOf(
                TypeDescriptor.ofName("FrozenList"), List.of(TypeDescriptor.ofString()), true, false);
        assertEquals(TypeDescriptor.toJavaClassDesc(plainList), TypeDescriptor.toJavaClassDesc(qualifiedList));
    }

    /// ZEP-0224: `==` on an admitted container lowers to element-wise `Eq<T>` calls. The generated
    /// helper compares the stored `head: T` and `tail: Array<T>` components.
    @Test
    public void lowersContainerEqualityToElementComparison() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var container = "EqList" + suffix;
        final var program = "ContainerEqMain" + suffix;
        final var source = """
                import zeron.lang.Eq;
                class %s<T admits scoped> {
                    head: T;
                    tail: Array<T>;
                    private constructor new;
                    public constructor of(first: T, rest: T...) = %s.new(first, rest);
                    public borrow fn size(): Int = this.tail.length + 1;
                }
                fn same(): Boolean = %s.of("a", "b") == %s.of("a", "b");
                fn differs(): Boolean = %s.of("a", "b") == %s.of("a", "c");
                fn notSame(): Boolean = %s.of("a", "b") != %s.of("a", "c");
                fn headDiffers(): Boolean = %s.of("x", "b") == %s.of("a", "b");
                """.formatted(
                        container, container, container, container, container, container, container, container,
                        container, container);
        try {
            final var compiler = com.maruseron.zeron.CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(parseWithDiagnostics(source).compilationUnit()), program, "");
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                final var generated = loader.loadClass(program);
                assertEquals(Boolean.TRUE, generated.getMethod("same").invoke(null));
                assertEquals(Boolean.FALSE, generated.getMethod("differs").invoke(null));
                assertEquals(Boolean.TRUE, generated.getMethod("notSame").invoke(null));
                assertEquals(Boolean.FALSE, generated.getMethod("headDiffers").invoke(null));
            }
        } finally {
            Files.deleteIfExists(Path.of("dist", program + ".class"));
            Files.deleteIfExists(Path.of("dist", container + ".class"));
        }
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
        assertFalse("Unexpected admitted-container shape error: " + messages, messages.contains("may not declare"));
    }

    /// Asserts that resolution reported no diagnostic containing the fragment, which lets a test
    /// declare a combinator whose placeholder body reports an unrelated error.
    private static void assertNoDiagnosticContaining(final String source, final String fragment) {
        final var result = new ResolutionService().resolveWithDiagnostics(parse(source));
        final var messages = result.errors().toString();
        assertFalse("Unexpected diagnostic containing '" + fragment + "': " + messages, messages.contains(fragment));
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
        return parseWithDiagnostics(source).compilationUnit().declarations();
    }
}
