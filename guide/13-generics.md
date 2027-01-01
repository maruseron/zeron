# Generics
<- [Previous: Extensions](12-extensions.md) | [Guide index](README.md) | [Next: Lambdas and function values](14-lambdas-and-function-values.md) ->

Suppose you want a function that returns the first item in an array. You could write one version
for integers and another for strings:

```zeron
fn firstInt(values: Array<Int>): Int = values[0];
fn firstString(values: Array<String>): String = values[0];
```

Both functions do the same job. If you wrote a separate version for every type, you would repeat
the same logic many times. Generics let one declaration work with different types while keeping
track of which type is used.

## A function that works with different types

Write a type parameter in angle brackets after the function name. Use it in the parameter and
result types wherever those types should match:

```zeron
// read "first of T"
fn first<T>(values: Array<T>): T = values[0];
```

Here, `T` is a name for the type chosen at each use. If `values` is an `Array<Int>`, the result is
an `Int`. If it is an `Array<String>`, the result is a `String`. The same function body works for
both without losing the connection between the array's element type and the result type.

When you call `first`, Zeron can usually work out `T` from the argument:

```zeron
let numbers = [10, 20, 30];
let firstNumber = first(numbers);
```

Here, `T` is `Int`, so `firstNumber` is an `Int`. You can also write the type argument yourself
when it helps make the choice clear:

```zeron
let firstWord = first<String>(["hello", "world"]);
```

These `first` examples assume the array has at least one item.

## Types that keep track of their contents

Classes and contracts can also have type parameters. This is useful when the objects they describe
store or provide values of a type chosen by the code using them:

```zeron
contract Source<T> {
    value(): T;
}

class Box<T> is Source<T> {
    item: T;

    public value(): T = this.item;
}
```

`Box<T>` stores one value of type `T`, and its `value` method returns that same type. Its contract
also uses `T`, so a class implementing `Source<Int>` must provide an `Int` value, while one
implementing `Source<String>` must provide a `String`.

The type argument is part of the type you use:

```zeron
let count: Box<Int> = Box<Int>.new(3);
let title: Box<String> = Box<String>.new("Guide");
```

The first box contains an integer and the second contains a string. Their types help prevent
accidentally using the wrong kind of value.

## Extensions can be generic too

An extension can name a type parameter and use it in the type it extends. This lets one extension
work with arrays of many different element types:

```zeron
public extension<T> Array<T> {
    public fn firstOr(fallback: T): T {
        if (this.length == 0) return fallback;
        return this[0];
    }
}
```

The `T` in `Array<T>` is the element type, and the fallback must have that same type. This
extension can be used with an integer array and an integer fallback, or a string array and a string
fallback.

## Functions inside generic declarations

A method can use the type parameter of its class. It can also introduce another type parameter of
its own:

```zeron
class Box<T> {
    item: T;

    public apply<R>(converter: Converter<T, R>): R = 
        converter.convert(this.item);
}
```

`T` comes from `Box<T>` and describes the value stored in the box. `R` belongs to `apply` and
describes the result of the supplied function. For example, a `Box<Int>` can use `apply` with a
function that turns its integer into a string, giving a `String` result. The type parameters
describe two different roles without limiting the method to one particular pair of types.

An extension method can do the same. For example, an array extension may use `T` for the element
type and introduce `R` for a result type:

```zeron
public extension<T> Array<T> {
    public fn fold<R>(initial: R, combiner: Combiner<T, R>): R {
        let mut result = combiner.start(initial);
        for (let item in this) result = combiner.combine(item);
        return result;
    }
}
```

The array provides values of type `T`, while `R` is the type of the running result. An integer
array, for example, can be folded into a string by choosing `R` as `String`.

## Mutable-reference type arguments

Generic parameters admit read-only, non-null types by default. A mutable reference such as `&Box`
is rejected unless the parameter opts in with an `admits` clause:

```zeron
fn inspect<T>(value: T): Unit = ();
fn preserveMutableView<T admits mutable>(value: T): T = value;
```

The `mutable` marker controls which type arguments are admissible; it does not give the generic
function permission to mutate its value. Mutation still requires a mutable reference and an
operation that supports mutation. The `nullable` marker independently permits nullable arguments,
so `T admits nullable + mutable` accepts both nullable types and mutable-reference types. Ordinary
contract bounds stay in the `:` list, so `T: Render admits nullable` combines both.

A contract method's receiver fixes its own binders. When a read-only binder is solved from the
receiver's argument, a top-level mutable reference is admitted even though the binder has no
`admits mutable`: for `points: F<&Point>`, `points.map(...)` solves `A` as `&Point`, and the lambda
receives a read-only view. The admission stops at the receiver position. Ordinary arguments, nested
arguments such as `F<Option<&Point>>`, nullable receivers, and explicit type arguments keep the
ordinary rule, so `points.map<&Point, String>(...)` is still rejected.

The `immutable` marker requires an argument the compiler derives as deeply immutable; it is a check
against derived facts, not an author assertion. Classes with a `mut` member, a writable property, an
`&`-exposing member, or a mutable field are rejected, as are arrays, mutable references, function
values, open contracts, and imported host types:

```zeron
fn freezeFrame<T admits immutable>(value: Box<T>): Box<T> = value;
```

`Box<Int>` is accepted and `Box<&Point>` is not. The marker combines with `nullable`, but not with
`mutable` or `effect`.

Derived facts are pinned in a compiled library's API index, so a consumer checks the library's
recorded classification instead of re-deriving it from the exported declarations. Conditional facts
keep references to types defined in other libraries as explicit dependencies; a missing or
version-mismatched fact is treated as not immutable, never as an assertion.

## Scoped and affine type arguments

A `scoped` or `once` value normally cannot be stored in a generic container, because the container's
members could publish or duplicate it. A declaration opts in per type parameter:

```zeron
class Box<T admits scoped + once> {
    value: T;

    public constructor new;

    public get(): T = this.value;
    public borrow fn isEmpty(): Boolean = false;
}
```

A generic class, contract, or extension may declare `scoped` methods: the receiver supplies the
origin, and a `scoped` result must be derived from the receiver. An admitted container observation
may be written `borrow property` when it returns a scalar result; a property that publishes the
element, returns a reference to it, or has a setter stays rejected.

Write the qualifier on the element argument: `Box<scoped T>` or `Box<once T>`. The compiler
normalizes it to a qualifier on the container, so the container is non-escaping or affine as a
whole. A declaration that does not opt in rejects a qualified argument with `ZR2046`.

The admitted shape is deliberately narrow. A scoped-only container may keep read-only storage and
expose several element views, including an indexed one, plus observations that neither take nor
return the element, such as a `borrow fn size()`:

```zeron
class FrozenList<T admits scoped> {
    head: T;
    rest: Array<T>;

    private constructor new;

    public constructor of(first: T, rest: T...) = FrozenList.new(first, rest);

    public borrow fn size(): Int = this.rest.length + 1;
    public borrow fn isEmpty(): Boolean = false;
    public borrow fn at(index: Int): T = this.head;
    public borrow fn first(): T = this.head;
    public borrow fn last(): T = this.head;
}
```

Every public constructor or factory must take at least one element directly, so the container is
never empty and every read has an element and an origin. A qualified receiver rewrites each
element view to a scoped element; `size` and `isEmpty` stay ordinary observations. A container that
declares `admits once` stays single-slot: it has one immutable slot, a constructor that takes the
element, `get`, and non-element observations. Constructing an affine container moves the element
into it, and `get` consumes the container. Mutating, collection-returning, cursor-returning,
callback-taking, transforming, and empty-construction shapes are rejected with `ZR2047`, and
mixing elements from different origins in one construction is rejected. A generic method opts in
the same way, so `fn take<T admits once>(value: T)` accepts an affine argument, and its body checks
`T` under the relative qualifier assumption. A qualified container cannot be stored in a field or
property, named in an effect, or reified, because none of those positions can preserve the flow
promise. Transformations, equality, mutation, variance, joins, and standard-library adoption are
implemented in the collection guides and in [collections and iteration](15-collections-and-iteration.md).

A declaration may opt several parameters in. Each admitted parameter is one element position, and a
member may take one position and return another, which is what a map lookup needs:

```zeron
public class Map<K admits scoped, V admits scoped> {
    key: K;
    value: V;

    public constructor new;

    public borrow fn get(key: K): V = this.value;
    public borrow fn size(): Int = 1;
}
```

Write one qualifier for each position: `Map<scoped File, scoped File>`. The key position and the
value position keep independent origins, so a map built from a key of one scope and a value of
another scope is accepted. `get` returns the value position, so its result carries the value's
origin. An unqualified position rejects a qualified argument, and every position must appear in the
storage, so no position is ever empty. A callback, a collection result, a member that takes more
than one element position, and a member that returns the position it takes stay rejected with
`ZR2047`.

Effect-kinded parameters use the exclusive `effect` marker after `admits` to accept effect types
for generic propagation. For the marker rules and nested generic boundaries, see the
[generic type-system design](../documents/design_documents/design-document-19_generic-type-system.md).

## Covariant declarations

Mark a type parameter `out` when the declaration only produces values of that type and never
stores or consumes them through a mutable position:

```zeron
public class Box<out T> {
    public property value: T;
    public constructor new;
}

fn widen(box: Box<Dog>): Box<Animal> = box;
```

The same rule applies to contracts, sums, and products. Read-only properties, product components,
and sum payloads may use a covariant parameter; mutable properties, writable references, arrays,
consuming parameters, and invariant derived contracts may not. Zeron checks every use rather than
trusting `out`, so an unsafe occurrence is an error at the declaration.

Use-site projections such as `Box<out Animal>` do not create covariance for sums or products; mark
the declaration instead. Standard `Option<T>`, `Result<T, E>`, and `Pair<A, B>` are covariant, so
`Option<Dog>` widens to `Option<Animal>` when `Dog` conforms to `Animal`.

An admitted container follows the same rule. Mark the element `out` only when the container is
read-only:

```zeron
public class FrozenList<out T admits scoped> {
    head: T;
    tail: Array<T>;
    private constructor new;
    public constructor of(first: T, rest: T...) = FrozenList.new(first, rest);
    public borrow fn first(): T = this.head;
}
```

`FrozenList<Dog>` then widens to `FrozenList<Animal>`. The element is covariant, but the qualifier
is not: a `scoped` container never becomes an unqualified one, and two different origins are never
interchangeable. The compiler checks the qualifier before it compares the element types.

A write member puts the element in a contravariant position, so a mutable container cannot declare
`out`. Use-site `in` projections are also restricted: they are allowed in parameters, but not in a
result position and not on a `scoped` container. A write-only view carries no scope of its own.

A free function can return a relative result. Write the result with the type parameter itself, and
mark that parameter `admits scoped`:

```zeron
fn identity<T admits scoped>(value: T): T = value;
fn firstOf<T admits scoped>(values: FrozenList<scoped T>): T = values.first();
```

The result takes the origin of the one parameter that mentions `T`. A scoped argument gives a scoped
result, and an unscoped argument gives an unscoped result. A result with no such parameter, or with
two, is rejected: the compiler cannot tell whose origin the result should carry.

Constructors follow the same equation directly on their signatures, with no `scoped constructor`
keyword. When a constructor result mentions a class parameter marked `admits scoped`, the unique
constructor parameter that mentions that parameter is the source, and the constructed result
inherits its origin. A constructor with no mentioning parameter constructs an independent unscoped
instance; a declaration with two or more mentioning parameters is rejected as ambiguous (`ZR2048`).
A `once constructor` composes with a scoped source to produce a `scoped once` result.

A join follows the same separation. When an `if` or `match` joins a `scoped` application with an
unqualified one, the result is scoped, so the qualifier is never dropped. When the branches come
from different origins, the result keeps one joined origin and cannot escape either contributing
scope. The element type still joins to the common parent, as an ordinary generic application does.

## Type erasure

Zeron checks generic types while building a program, but the JVM does not keep every generic type
argument as a separate runtime class. This is called **type erasure**. For example, `ArrayList<Int>` and
`ArrayList<String>` are both represented at runtime by the same `ArrayList` class; `Array<T>` is represented
as an array of JVM references.

As a result, generic code cannot ask at runtime which concrete type was used for `T` unless the
declaration opts in with a leading `reified` capability. The type parameter preserves type relationships
while Zeron checks the program, but it does not give the program a runtime type value to inspect.
Also, writing `T` alone does not say which operations are available on values of that type; a
generic function can only use operations justified by its declaration. Later chapters explain how
to describe such requirements.

## Star views and anonymous existentials

A star view is a read-only view of an unknown type argument. `Box<*>` is exactly
`Box<out Any?>`, so it adds no new type variable and supports no exact type test. The class must
admit the `Any?` projection argument, just as it would for the explicit projection:

```zeron
public class Box<T admits nullable> {
    public property value: T;
    public constructor new;
}

fn read(box: Box<*>): Any? = box.value;
```

When a parameter needs a specific, unknown argument with inherited contract evidence, write an
anonymous existential with `<: ...>`:

```zeron
public contract Render {
    render(): String;
}

fn describe(box: Box<: Render>): String = box.value.render();
```

At the call site the compiler implicitly packs the argument and infers the hidden type. The hidden
type does not appear in the source signature and does not consume an explicit call-site type
argument. Since `describe` chooses a different hidden type for each call, its second `Box`
parameter would be unrelated unless it shares a named type parameter: `fn compare(a: Box<: Render>,
ordered: Box<: Render>)` does not say the two arguments contain the same type.

Anonymous existentials are allowed in direct parameter positions and in stored positions: fields,
properties, locals, array and collection element types, and nested type arguments. A stored
existential keeps its hidden argument after the introducing call returns. The compiler uses a
holder only when there is runtime state to preserve, such as contract evidence or a `reified`
descriptor; marker-only storage keeps the erased payload. For example, each element of a
`ArrayList<Box<: Render>>` carries its own evidence, and the array and collection paths pack and
unpack that holder at their boundaries.

Stored existentials are rejected in results, receivers, lambda parameters, and function-type
parameters. `Array<*>` is also rejected because arrays do not accept projections. The model-field
API is unchanged; `AnyField`, `Model`, and property references do not expose stored existential
fields directly.

Add a leading `reified` when the hidden argument needs a runtime descriptor. Reified type parameters and
hidden arguments support exact applied-type tests:

```zeron
fn isIntBox<reified T>(value: T): Boolean = value is Box<Int>;
fn isReifiedIntBox(box: Box<reified _:>): Boolean = box is Box<Int>;
```

An exact test compares applied type descriptors, including array elements and nullable or mutable
markers. A null source is false. The test is available only when the source actually carries a
descriptor; an erased or projected source keeps the existing static generic test rules.
Result-position existentials and runtime contract-bound tests are separate proposals.

## Opening an anonymous argument

A star view or anonymous existential hides a type argument. To use that argument by name inside a
branch, open it with `let` in a direct `if` or `while` type test:

```zeron
public fn readSize(box: Box<*>): Int {
    if (box is Box<let T>) {
        let value: T = box.value;
        return sizeOf(box);
    }
    return 0;
}
```

`T` is a fresh branch-scoped type, not a recovered runtime type. On the true path the tested
binding has type `Box<T>`, and `T` can appear in branch-local annotations and generic calls. The
binder inherits what the source already carries: a bounded anonymous existential contributes its
bound and contract evidence, a reified anonymous existential contributes its descriptor, and a
known application such as `Box<Int>` makes `T` that argument. A star view or a raw `Any` test does
not invent evidence or a descriptor.

When the source is already the opened application, the pattern is total and the false branch is
unreachable. Otherwise the compiler performs the ordinary raw class test and both branches remain
possible.

The first version requires the opening test to be the direct condition, with every target argument
written as `let`. Mixed patterns such as `Pair<Int, let V>`, nested openings, composed conditions,
and `in` projections are rejected. The binder cannot escape the branch: returning it or assigning a
type that mentions it to an outer binding is an error. Remaining opening forms, escape contexts,
result-position existentials, and variance are tracked in ZEP-0116.

## Runtime type descriptors

A type parameter declared `reified` receives a runtime descriptor for its type argument. A reified
parameter can be forwarded to another declaration that requires runtime identity:

```zeron
public fn identity<reified T>(value: T): T = value;
public fn relay<reified T>(value: T): T = identity(value);
```

The capability is part of the declaration's ABI. Exported declarations must state it explicitly, so a
signature always determines which hidden descriptor arguments its implementation receives.
Private and local declarations infer the capability transitively from calls that require a descriptor.
At a call site with concrete types the compiler passes an interned constant; when the argument is
another reified type parameter it forwards the descriptor directly. Nested applications, arrays,
and nullability or mutability markers compose into a descriptor at the call site.

Class and contract type parameters cannot be reified, because instances and contract dispatch do
not carry those descriptors in this version. Effects also remain non-generic; generic effect
payloads are a separate proposal. Exact applied-type tests use the descriptor of a reified value or
type parameter, as described above.

## Naming conventions

Type parameter names are ordinary names chosen by the programmer. `T` is common when a
declaration has one simple type parameter; when there are several, names such as `E` for an
element type and `C` for a collection can make their different roles easier to follow.

<- [Previous: Extensions](12-extensions.md) | [Guide index](README.md) | [Next: Lambdas and function values](14-lambdas-and-function-values.md) ->
