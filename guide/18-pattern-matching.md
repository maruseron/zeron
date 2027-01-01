# Pattern matching
<- [Previous: Products, data classes, and sum types](17-sum-types-and-products.md) | [Guide index](README.md) | [Next: Option and Result](19-option-and-result.md) ->

Programs often need to make a decision based on what kind of value they have. Zeron provides
type-test operators for simple checks, and `match` expressions for describing several possible
cases in one place.

## Testing a value's type

Use `is` to test whether a value has a particular type:

```zeron
fn incrementIfInt(value: Any): Int = if (value is Int) then value + 1 else 0;
```

When the test succeeds, Zeron knows that `value` has the tested type in that branch. `is` is useful
for a single check, but a series of different checks quickly becomes repetitive: each test needs
the value again, and each branch needs its own expression.

For a sum type, `matches` can test one case and make its payloads available when the test succeeds:

```zeron
fn circleRadius(shape: Shape): Float =
    if (shape matches Shape.Circle(radius)) then radius else 0.0;
```

`matches` can be an operand of `and`, `or`, and `not` in an `if` or `while` condition, including
in an `if` expression. Parentheses may group the test. Payload bindings are available only on the
successful-match path:

```zeron
type Option<T> = Some(value: T) | None;

fn valueOrZero(option: Option<Int>): Int =
    if (not (option matches Option.Some(value))) then 0 else value;

fn positive(option: Option<Int>): Int =
    if (option matches Option.Some(value) and value > 0) then value else 0;
```

A binding introduced in the left operand of `and` is visible in the right operand and in the
combined true branch; it is not visible in the false branch or after the condition. In an `or`
condition, every alternative must bind the same names with compatible types, and the bindings are
available only on the joined successful path:

```zeron
type Outcome = Success(value: Int) | Failure(value: Int) | Empty;

fn valueOrZero(outcome: Outcome): Int =
    if (outcome matches Outcome.Success(value) or outcome matches Outcome.Failure(value))
    then value else 0;
```

The tests may also refine stable read-only members, not only bare locals. A local, parameter, or
`this` root followed by final fields, stored read-only properties, or sum payloads keeps its
refinement through the chain:

```zeron
type Tree = Leaf(value: Int) | Branch(left: Tree, right: Tree);

fn leftIsLeaf(tree: Tree): Boolean =
    if (tree is Tree.Branch and tree.left is Tree.Leaf)
    then tree.left.value > 0 else false;
```

Mutable fields, mutable properties, array slots, call results, and custom getters do not refine a
later read; bind such a value to a local first.

When a branch rules out all but one sum case, the remaining case's payload properties are available
on that branch:

```zeron
fn valueOrZero(option: Option<Int>): Int {
    if (option matches Option.None()) { return 0; }
    return option.value;
}
```

This negative refinement is limited to `matches` tests on closed sum types. It does not apply to
`is` tests or open class hierarchies. Use a `match` expression for several alternatives or more
involved conditions.

## Choosing a case with `match`

A `match` expression lists the cases to consider. It checks them from top to bottom, selects the
first one that matches, and produces that case's result:

```zeron
fn describe(value: Int): String = match (value) {
    case 0 -> "zero";
    case _ -> "number";
};
```

The first case matches an integer literal; the final `case _` is a wildcard for the rest of the
integer values. The `Any` type is useful with `is`, but it is not a valid `match` root. Likewise,
a wildcard does not make a non-sealed contract or an open class type a valid root.
A generic class or product root can also use exact applied patterns when its applied identity is
available at runtime; see [Matching applied types](#matching-applied-types) below. An ordinary
concrete class root still requires a supported literal test; the planned public-pattern opt-in for
direct class roots is described below.

The value being matched is evaluated once, and only the selected result is evaluated. Every case
must produce a compatible result type. Sealed contracts and sum types have a known set of
alternatives; products have one constructor; and literal matching is available for supported
concrete types. These root rules let the compiler check that a match is complete.

### Matching effects alongside values

A `match` can handle effects performed while evaluating its scrutinee in the same construct as
value dispatch. Write effect cases with `case performs` after all value cases:

```zeron
let answer = match (fetch(url)) {
    case String as body -> body;
    case performs Timeout -> "unavailable";
};
```

An effect case without a resume binding is abortive: it produces the match result directly and
shares the result type with value cases. A case for a responding effect may bind `, k` and use the
single tail-resumptive body `k.resume(value)`; that policy arm is result-neutral, resumes the
scrutinee, and lets normal completion enter value dispatch. Match effect cases accept only that
tail form; general continuation capture belongs to inline `handle`. Effect cases dispatch by exact
effect identity (or explicit `Effect`) under handler dominance, not top-to-bottom value-arm order.
The protected region is the scrutinee only, so effects from value-arm guards, pattern conditions,
value-arm bodies, effect guards, and arm bodies escape. Value cases must still cover the scrutinee
normally, and a `match` requires at least one value case. See the
[raised-effects guide](22-raised-effects.md#uniform-effect-handling-in-match) for modifiers,
`with suppressed`, row accounting, and diagnostics.

## Matching literals and products

Integer, Boolean, and String literals can be matched directly. Integer and String matches need a
wildcard or total pattern because their value domains are unbounded. Both Boolean literals can
cover the Boolean domain:

```zeron
fn describeFlag(value: Boolean): String = match (value) {
    case true -> "enabled";
    case false -> "disabled";
};

fn describeWord(value: String): String = match (value) {
    case "map" -> "transform";
    case _ -> "another operation";
};
```

Floating-point literal patterns are not supported. Literal patterns compare values directly; they
do not evaluate arbitrary expressions or call an `Eq<T>` witness.

Product types can be destructured positionally in declaration order. A component can itself be a
binding, `_`, a literal, or another supported nested pattern:

```zeron
type Point = (x: Int, y: Int);

fn location(point: Point): String = match (point) {
    case Point(0, 0) -> "origin";
    case Point(x, y) -> "another point";
};
```

A product case covers the root only if all its component patterns are total. Thus `Point(0, 0)`
alone is not exhaustive; a total pattern such as `Point(x, y)` or a wildcard is needed. Product
patterns can also be nested inside sum payloads and class-pattern outputs. The bracket spelling
`[x, y]` is equivalent to `Point(x, y)` for the same product type.

## Matching data classes

A data class can be matched positionally at the match root and in nested positions. The pattern
arity is the canonical component count, in declaration order, and auxiliary fields or computed
properties are never part of the pattern:

```zeron
data class Point(x: Int, y: Int) {}
data class Segment(start: Point, end: Point) {}

fn describe(point: Point): String = match (point) {
    case Point(0, 0) -> "origin";
    case Point(0, y) -> "on the y axis at " + y;
    case Point(x, y) -> "at " + x + ", " + y;
};

fn lengthSquared(segment: Segment): Int = match (segment) {
    case Segment(Point(x1, y1), Point(x2, y2)) ->
        (x2 - x1) * (x2 - x1) + (y2 - y1) * (y2 - y1);
};
```

Generic data-class patterns may spell the complete applied type or omit it. Omission adopts the
scrutinee's applied type; partial type-argument lists and wildcards are not accepted:

```zeron
data class Box<A admits mutable>(value: A) {}

fn classify(box: Box<Int>): String = match (box) {
    case Box<Int>(0) -> "zero";
    case Box<Int>(1) -> "one";
    case Box(other) -> "other " + other;
};
```

Coverage follows the product rule: the type test plus a total pattern over every canonical
component covers the root. A refutable component such as a literal makes the case refutable, so
later cases with the same applied identity remain reachable. Named patterns keep precedence: a
pattern written as `Type.name(...)` still resolves through the class-defined named-pattern path.
For data classes, `[x, y]` is equivalent to `Point(x, y)` and uses the same canonical components
and coverage rules.

## Aggregate patterns and arrays

A bracket pattern has the same shape as the scrutinee's static type. Against a product or data
class, `[ ... ]` is the canonical product pattern from the sections above; it cannot name
auxiliary fields or computed properties. Against `Array<T>`, an exact-length bracket pattern
tests the length and matches each element:

```zeron
fn describe(values: Array<Int>): String = match (values) {
    case [] -> "empty";
    case [only] -> "one: " + only;
    case [first, second] -> "two: " + first + ", " + second;
    case _ -> "many";
};
```

A trailing `...rest` binds the unmatched tail as a fresh, writable `&Array<T>`. The tail is copied,
so mutating it is not visible through the original array. `[...rest]` matches every array, while
leading-element patterns such as `[first, ...rest]` do not match an empty array. At most one rest
qualifier is allowed, and it must be last:

```zeron
fn sum(values: Array<Int>): Int = match (values) {
    case [] -> 0;
    case [head, ...tail] -> head + sum(tail);
    case [...rest] -> 0;
};
```

Array patterns compose with nesting, literals, guards, OR-patterns, and `as` aliases. Nested
brackets are interpreted against their own expected type, so `[[x, y], ...rest]` can destructure
an array of pairs. `Array<T>` is an open root: `[...rest]` or an unguarded wildcard is required to
complete a match, and the compiler does not infer that length cases such as `[]` and `[only]`
cover every array together. `ByteArray`, collections, map patterns, and `let [a, b] = values`
are not supported. Bracket patterns are available in `match`; effect-handler payload patterns
may use them inside an existing property pattern.

## Matching applied types

When a value's applied type identity is available at runtime, an applied class or product pattern
can distinguish its type arguments instead of testing only the erased class. The identity comes
from a closed application, a `reified` type parameter, or a reified anonymous existential:

```zeron
class Box<T> {
    public property value: T;
    public constructor new;
}

fn classify<reified T>(box: Box<T>): String = match (box) {
    case Box<Int> as boxed -> "integer: " + boxed.value;
    case Box<String>(value) -> "string: " + value;
    case _ -> "other box";
};
```

The erased `Box` test runs first, then the complete applied identity is compared before any cast or
binding. A failed identity test continues with the next case. An alias receives the matched
application, and a positional class pattern reads the class's public properties in declaration
order; product patterns read their components in the same order.

A target that is statically identical to the scrutinee application is total and needs no runtime
test. A different closed target is rejected as impossible. Reified roots are open-ended, so an
unguarded `case _` or a statically total applied case is required for a complete match; listing
`Box<Int>` and `Box<String>` is not exhaustive over every possible `Box<T>`. Duplicate exact cases
are rejected.

The distinction is available only when a descriptor exists. `Any`, a non-reified type parameter,
a star view such as `Box<*>`, a projection such as `Box<out Int>`, and a wildcard or projection in
the target cannot be used for applied discrimination. Nested applied patterns remain static in
this slice; only the top-level pattern selects by descriptor.

## Ignoring a part of a value

When a pattern can extract part of a value, use `_` for a part that does not matter. It means “match
this part, but do not give it a name.” For example, a disk match can ignore its radius:

```zeron
sealed contract DiskLike permits Disk {}

class Disk is DiskLike {
    public property radius: Float;
}

fn ignoreRadius(disk: DiskLike): Float = match (disk) {
    case Disk.radius(_) -> 0.0;
};
```

The meaning depends on where `_` appears: `case _` matches any remaining value, while `_` inside a
pattern ignores just that one extracted part. `Disk.radius` reads the public `radius` property;
property patterns are explained below. Named pattern bindings, such as `radius`, are immutable and
available only in their case.

## Adding a guard

Sometimes the value's shape is not enough to choose a result. Add an `if` guard after a pattern to
check an additional condition:

```zeron
fn positiveRadius(disk: DiskLike): Float = match (disk) {
    case Disk.radius(radius) if radius > 0.0 -> radius;
    case Disk.radius(_) -> 0.0;
};
```

The guard runs after the pattern matches and its bindings are available. If the guard is false,
`match` tries the next case. Guards must produce `Boolean`, and a guarded case does not count toward
complete coverage because its condition might fail.

## Matching public properties

Classes can be matched through their public properties. The property name identifies what to read,
and the pattern in parentheses describes the value to match or bind:

```zeron
fn radius(disk: DiskLike): Float = match (disk) {
    case Disk.radius(value) -> value;
};
```

The property must be public, and this form extracts one property at a time. A binding reads its
value without changing it; a nested pattern can describe a more specific shape. Property matching
uses the class's public interface rather than exposing its private fields. Pattern names and
property names must be distinct; a collision is rejected. Otherwise, a declared named pattern is
used when present, with the legacy single-property form retained as a compatibility fallback.

## Sealed contracts and permitted classes

A sealed contract has a closed set of conforming classes, listed in its `permits` clause. Each
permitted class must directly conform to the contract. Because the list is closed, a match can
handle each permitted class and let Zeron check that none has been missed:

```zeron
sealed contract Drawable permits Orb, Tile {}

class Orb is Drawable {
    public property radius: Float;
}

class Tile is Drawable {
    public property side: Float;
}

fn size(shape: Drawable): Float = match (shape) {
    case Orb.radius(radius) -> radius;
    case Tile.side(side) -> side;
};
```

For this check, a case counts only when it is unguarded and its pattern cannot fail. A final
unguarded wildcard can cover all remaining classes. A non-sealed contract, `Any`, or open class
type is not a valid match root, even with a wildcard.

## Matching sum types

A sum type already declares its complete set of cases. Match each case to handle the alternatives;
payload patterns bind the values carried by a case:

```zeron
fn label(shape: Shape): String = match (shape) {
    case Shape.Circle(radius) -> "circle";
    case Shape.Square(side) -> "square";
    case Shape.Point() -> "point";
};
```

Use `_` for payloads that are not needed, such as `Shape.Circle(_)`. A case without payloads is
written with empty parentheses. The compiler checks that every sum case is covered unless an
unguarded wildcard handles the remaining cases. Pattern bindings are immutable, and sum payloads
cannot be reassigned.

## Defining custom patterns

When a class needs to offer a useful way to break apart its value that is not just reading one
property, it can declare a named pattern. Its outputs specify the names and types that a match can
bind:

```zeron
sealed contract PairLike permits Pair {}

class Pair is PairLike {
    left: Int;
    right: Int;

    public pattern values(first: Int, second: Int) {
        first = this.left;
        second = this.right;
    }
}

fn total(pair: PairLike): Int = match (pair) {
    case Pair.values(first, second) -> first + second;
};
```

The class computes each output in the pattern body. A pattern may also have a `when` condition,
making it refutable: when the condition is false, that case does not match and the next case is
tried. Outputs, like other pattern bindings, are immutable in the matching case.

Patterns can be nested to describe values inside extracted outputs. Use a public-property pattern
when a property already expresses the data to inspect; define a custom pattern when the class
should provide a named, possibly multi-value or conditional way to expose its structure.

## Opting a class into root matching

Direct matching on a concrete class is planned as an opt-in. A class will opt in by declaring at
least one `public pattern`; no separate `matchable` modifier is planned. This enables matching on
that class's static type without requiring a literal test:

```zeron
fn total(pair: Pair): Int = match (pair) {
    case Pair.values(first, second) -> first + second;
};
```

This direct-class-root form is not yet supported by the compiler. Until it is implemented, match
class values through a sealed contract or use the currently supported literal-matching rules.
When implemented, only an unguarded total pattern or wildcard will establish complete coverage.
A pattern with `when`, a nested refutable pattern, or an arm guard will not count as total.
Declaring a public pattern will not make `Any`, non-sealed contracts, or open class roots valid;
classes are not treated as closed families of runtime alternatives.

Nullable scrutinees are not currently supported.

Use `is` for a single type check, `matches` for a simple sum-case test with payloads in an `if` or
`while` condition, and `match` when several alternatives need clear, ordered handling. See the
[pattern-matching design document](../documents/design_documents/design-document-16_patterns-and-pattern-matching.md)
for the current rules and limitations.

<- [Previous: Products, data classes, and sum types](17-sum-types-and-products.md) | [Guide index](README.md) | [Next: Option and Result](19-option-and-result.md) ->
