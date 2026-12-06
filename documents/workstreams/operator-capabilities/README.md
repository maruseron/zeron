# Operator Capabilities

| Field | Value |
| --- | --- |
| Status | Active |
| ZEPs | [ZEP-0219](../../zeps/ZEP-0219.md), [ZEP-0220](../../zeps/ZEP-0220.md) |

## Mission

Normalize operator syntax so each symbol is gated by a single-purpose capability instead of a broad
aggregate contract, keep the set of operators closed, and extend the same model to indexing. The goal
is to let domain types participate in the operators they actually support without opening arbitrary
operator overloading, implicit conversion, or user-defined precedence.

## Parts

| Part | ZEP | Scope | Depends on | Status | Shipped |
| --- | --- | --- | --- | --- | --- |
| 1 | [ZEP-0219](../../zeps/ZEP-0219.md) | One capability per arithmetic operator; `Numeric`/`Fractional` as aggregates; partial literal decoupling | — | Accepted | — |
| 2 | [ZEP-0220](../../zeps/ZEP-0220.md) | `Index`/`MutableIndex` capabilities for `[]` reads and writes; arrays stay intrinsic; runtime-checked miss semantics | Part 1 | Accepted | — |

## Sequencing

Part 1 establishes the capability-per-symbol pattern and the migration for the shipped
`Numeric`/`Fractional` mapping. Part 2 applies that pattern to indexing and should be designed against
part 1's evidence and diagnostic conventions rather than adding a separate dispatch path.

The heterogeneous operator and widening designs in the numeric-surface workstream
([ZEP-0045](../../zeps/ZEP-0045.md), [ZEP-0046](../../zeps/ZEP-0046.md)) build on part 1. They may
define additional contract shapes for differing operand and result types, but they must not change
the meaning of the same-type capabilities or reopen the operator symbol set.

Lambda inference part 1 ([ZEP-0228](../../zeps/ZEP-0228.md)) consumes the same capability table, so
its capability stage lands after part 1. Its callable-parameter stage is independent.

## Boundaries

- The operator set stays closed. No user-defined symbols, fixity, or precedence.
- Same-type operands remain the default; heterogeneous signatures and widening are separate ZEPs.
- No implicit conversion is introduced for operands, keys, or results.
- Contract conformance remains a capability claim, not a proof of algebraic laws.
- Indexing is added through a dedicated capability, not through a general operator-overloading
  facility.
- Intrinsic primitive arithmetic, `String +`, `Eq`, and `Comparable` retain their behavior.

## Current focus

Both designs are accepted. Implement the capability-per-symbol migration in part 1, then the
indexing capability in part 2. No part is assigned to a release; both are release-plan candidates.
