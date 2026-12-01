# Higher-Kinded Abstractions

| Field | Value |
| --- | --- |
| Status | Proposed |
| ZEPs | [ZEP-0192](../../zeps/ZEP-0192.md) |

## Mission

Extend Zeron's first-order higher-kinded contract model only when concrete abstractions require
additional constructor shape, while preserving static evidence dispatch and the existing unary HKT
surface.

## Parts

| Part | ZEP | Scope | Depends on | Status | Shipped |
| --- | --- | --- | --- | --- | --- |
| 1 | [ZEP-0192](../../zeps/ZEP-0192.md) | Explore multi-slot higher-kinded contract parameters, motivated by `Category<Hom<_, _>>` | — | Draft | — |

## Sequencing

The part is a Draft and does not assign implementation scope or a release. It extends the HKT
direction shipped by ZEP-0019 only if the motivating abstractions justify the additional kind,
inference, evidence, and metadata complexity.

## Out of scope

- Arbitrary higher-order kinds, runtime constructor values, or type-level computation.
- Changes to the existing unary HKT model before this proposal is accepted.
- A new function-composition operator or changes to value-pipe semantics.
- Assigning a release version before design and implementation are accepted.

