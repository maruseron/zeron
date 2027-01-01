# Equality and ordering
<- [Previous: Higher-kinded abstractions](30-higher-kinded-abstractions.md) | [Guide index](README.md) | [Next: Operator overloading](31-operator-overloading.md) ->

Most Zeron types cannot use comparison operators automatically. A class does not become
comparable just because it has fields, and the compiler does not guess how two values should be
compared. Scalar types have a few built-in operations: `Int` and `Float` can be compared for
equality and order, while `Boolean` and `String` support equality. `String` has other useful
operations, such as `startsWith` and `contains`, but it does not get the relational operators
`<`, `<=`, `>`, and `>=` by default.

For other types, Zeron uses contracts to make comparison behavior explicit. The standard library
defines `Eq<T>` for equality and `Comparable<T>` for ordering. These capabilities are separate:
equality does not imply an ordering, and ordering does not imply equality.

`Float.NaN` names the IEEE not-a-number value. `Float.isNaN()` and `Float.isFinite()` classify
floating-point values. NaN compares equal to NaN under Zeron's value-equality rule, but every
relational comparison involving NaN is false. `Float.sign` returns `Option<Int>` and is `None` for
NaN; positive and negative zero both have sign `Some(0)`.

## Equality with `Eq<T>`

`Eq<T>` describes how to compare two values of the same type for value equality. Its single method
is `eq(other: T): Boolean`. The operators `==` and `!=` use this evidence; `!=` is the negation of
the same equality comparison.

Built-in equality is available for `Int`, `Float`, `Boolean`, `String`, and `Unit`. Other types
need an applicable `Eq<T>` implementation, provided by nominal conformance, a witness, or
structural equality for supported product and sum types. For example, a generic function must
declare that requirement:

```zeron
import zeron.lang.Eq;

fn same<T: Eq<T>>(left: T, right: T): Boolean = left == right;
```

The bound lets the function compare its `T` values without knowing which concrete type was chosen.
Without applicable evidence, equality on that type is a compile-time error. Zeron does not fall
back to Java's `Object.equals` or to object identity. Use `===` when the question is whether two
references point to the same object; it is distinct from value equality and is not available for
scalar values.

Nullable values use lifted equality: two nulls are equal, one null and one non-null value are not,
and two non-null values are compared using `Eq<T>` for their underlying type. Structural equality
for products compares their components; for sums, values must first be from the same case, then
their payloads are compared. Hashing is a separate capability: `Hashable<T>` requires `Eq<T>`.
The standard library supports it for scalar types and nullable values, and generic code can require
it with a bound. `Hashable.hash()` returns a 64-bit `Long`; built-in, nullable, and derived values
all use full-width 64-bit hashing, and hash collections mix the full value before choosing a bucket.
Products, sums, classes, and newtypes can opt into derived `Eq` and `Hashable` implementations;
derivation is explicit, not automatic. See [Contract derivation](./38-contract-derivation.md) for
the declaration rules, participating components, and generic requirements. `Map` and `Set` describe
the unbounded contracts, while `HashMap` and `HashSet` bind `Hashable` witnesses. The defaulted
spellings `HashMap<K, V>` and `HashSet<T>` use canonical `Hashable` evidence; a named witness uses
the indexed spelling `HashMap<K with kh, V>` or `HashSet<T with kt>`, and same-witness operations
require matching indexes. A named witness cannot satisfy a canonical bound, so use a `default`
witness, nominal conformance, or derivation for keys captured by defaulted collection types. Keys
must not be mutated in ways that change their equality or hash while stored.

## Ordering with `Comparable<T>`

The relational operators `<`, `<=`, `>`, and `>=` express ordering. `Int` and `Float` use their
built-in numeric comparisons. A custom type can opt in by providing `Comparable<T>`, whose
`compareTo(other: T): Ordering` method returns one of `Ordering.Less`, `Ordering.Equal`, or
`Ordering.Greater`.

For example, a `Rank` compares itself with another `Rank` by comparing its numeric value:

```zeron
import zeron.lang.Comparable;
import zeron.lang.Ordering;

class Rank is Comparable<Rank> {
    public property value: Int;
    public constructor new;

    public compareTo(other: Rank): Ordering =
        if (this.value < other.value) then Ordering.Less()
        else if (this.value > other.value) then Ordering.Greater()
        else Ordering.Equal();
}
```

The standard library provides canonical `Comparable` evidence for `Int`, `Long`, `Float`, `Char`,
`Boolean`, `String`, `Integer`, and `Rational`. Defaulted `SortedSet` and `SortedMap` applications
use canonical `Comparable`; a named ordering uses `SortedSet<T with ks>` or `SortedMap<K with ko, V>`.
`PriorityQueue` keeps an ordinary `Comparable` bound. `String` orders by Unicode code unit through the host
`String.compareTo`, which is the same order as `Eq<String>` and `Hashable<String>` and is not a
locale-sensitive collation. `Char` orders by code point, `false` comes before `true`, and `Float`
orders by `Double.compare`, matching `Eq<Float>` and `Hashable<Float>`: `NaN` is equal to itself and
orders after every other value, and `-0.0` orders before `0.0`.

Once this implementation is in scope, code can use `Rank` values with the relational operators.
`<` is true for `Less`; `<=` is true for `Less` or `Equal`; `>` is true for `Greater`; and `>=`
is true for `Greater` or `Equal`. A generic function using these operators must state the same capability as a bound:

```zeron
fn comesBefore<T: Comparable<T>>(left: T, right: T): Boolean = left < right;
```

Equality and ordering use evidence selected according to the same scope and ambiguity rules as
other witnesses. The
[equality and hashing design](../documents/design_documents/design-document-17_structural-equality-and-hashing.md)
describes the current evidence rules, supported types, and limitations.

<- [Previous: Higher-kinded abstractions](30-higher-kinded-abstractions.md) | [Guide index](README.md) | [Next: Operator overloading](31-operator-overloading.md) ->
