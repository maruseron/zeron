# Operator overloading
<- [Previous: Equality and ordering](21-equality-and-ordering.md) | [Guide index](README.md) | [Next: Custom numeric literal suffixes](32-custom-numeric-literal-suffixes.md) ->

Each operator is gated by a single-purpose capability contract, so a type participates in exactly the
operators it supports. A similarly named method alone does not enable an operator.

| Operator | Required capability |
| --- | --- |
| `+` on two `T` | `Additive<T>` |
| `-` on two `T` | `Subtractive<T>` |
| unary `-` | `Negatable<T>` |
| `*` | `Multiplicative<T>` |
| `/` | `Divisible<T>` |
| `<`, `<=`, `>`, `>=` | `Comparable<T>` |
| `receiver[key]` | `Index<K, V>` |
| `receiver[key] = value` | `MutableIndex<K, V>` |

`Additive`, `Subtractive`, `Negatable`, `Multiplicative`, `Divisible`, and the indexing capabilities
live in `zeron.lang`. Generic code states the capability it needs:

```zeron
import zeron.lang.Additive;
import zeron.lang.Divisible;

fn sum<T: Additive<T>>(left: T, right: T): T = left + right;
fn halve<T: Divisible<T>>(value: T, divisor: T): T = value / divisor;
```

`Numeric<T>` remains the aggregate: it requires `Additive<T>`, `Subtractive<T>`, `Multiplicative<T>`,
and `Negatable<T>`, and adds `abs`, `signum`, and `fromInteger`. `Fractional<T>` requires
`Numeric<T>` and `Divisible<T>` and adds `reciprocal` and `fromRational`. A `Numeric<T>` bound
therefore exposes every arithmetic operator through those prerequisites.

Built-in `Int`, `Long`, and `Float` operations keep their intrinsic behavior and also provide the
capability witnesses, so they work in generic code. `String + T` keeps its display behavior.
Operands and results use the same type, and the compiler does not infer numeric bounds or mixed-type
promotions.

`/` is the one operator whose evidence is not universal across the numeric types: `Integer` deliberately
provides no `Divisible<Integer>` witness because its division is not closed. Use `quot`, `div`, or
`toRational()` and `Rational` instead; `/` on an `Integer` is a compile error rather than a silently
truncated quotient.

Numeric operators do not imply associativity, identity, inverse, commutativity, or other algebraic
laws. General algebraic abstractions can remain independent of the numeric hierarchy.

For the complete hierarchy, exact literal conversion, and built-in numeric types, see
[Numeric hierarchy and exact literals](33-numeric-hierarchy-and-exact-literals.md). For indexing
capabilities and their failure behavior, see
[Arrays and strings](07-arrays-and-strings.md#indexing-capabilities). The historical
[ZEP-0036](../documents/zeps/ZEP-0036.md) describes the original algebraic-operator design; its
operator mapping was superseded by [ZEP-0071](../documents/zeps/ZEP-0071.md) and then by
[ZEP-0219](../documents/zeps/ZEP-0219.md).

<- [Previous: Equality and ordering](21-equality-and-ordering.md) | [Guide index](README.md) | [Next: Custom numeric literal suffixes](32-custom-numeric-literal-suffixes.md) ->
