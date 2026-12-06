# Numeric Surface

| Field | Value |
| --- | --- |
| Status | Active |
| ZEPs | [ZEP-0044](../../zeps/ZEP-0044.md), [ZEP-0045](../../zeps/ZEP-0045.md), [ZEP-0046](../../zeps/ZEP-0046.md), [ZEP-0074](../../zeps/ZEP-0074.md), [ZEP-0075](../../zeps/ZEP-0075.md), [ZEP-0217](../../zeps/ZEP-0217.md), [ZEP-0218](../../zeps/ZEP-0218.md) |

## Mission

Make numeric literals, suffixes, units, and operators compositional and predictable without weakening
exact integer/rational semantics, explicit conversion rules, or the existing numeric hierarchy. The
workstream covers the source-facing numeric surface after ZEP-0043 and ZEP-0071.

## Parts

| Part | ZEP | Scope | Depends on | Status | Shipped |
| --- | --- | --- | --- | --- | --- |
| 1 | [ZEP-0075](../../zeps/ZEP-0075.md) | General contextual construction for unsuffixed numeric literals and expected-type propagation | — | Draft | — |
| 2 | [ZEP-0074](../../zeps/ZEP-0074.md) | Numeric literal suffixes that construct nominal newtype values | — | Draft | — |
| 3 | [ZEP-0044](../../zeps/ZEP-0044.md) | Unit literals, scaled units, dimensions, and exact conversion rules | — | Draft | — |
| 4 | [ZEP-0045](../../zeps/ZEP-0045.md) | Contract-based operators with different operand and result types | Operator capabilities part 1 | Draft | — |
| 5 | [ZEP-0046](../../zeps/ZEP-0046.md) | Bounded, destination-declared implicit widening for numeric expressions | Operator capabilities part 1 | Draft | — |
| 6 | [ZEP-0217](../../zeps/ZEP-0217.md) | Numeric literal crash fixes, signed boundaries, literal-pattern range checks, nullable base-type conversion, decimal overflow, and literal-domain diagnostics | Reconciled with part 1; may land independently | Accepted | — |
| 7 | [ZEP-0218](../../zeps/ZEP-0218.md) | Suffix provider model: one resolution path, nominal owners, category/input descriptors, sign policy, and API-index contract | Coordinate with parts 1–3 | Accepted | — |

## Sequencing

Parts 1 and 2 cover literal construction and should be designed against one shared resolution model.
Part 6 repairs shipped literal and literal-pattern behavior and may land independently. Its nullable
conversion rule is reconciled with part 1: it unwraps to the non-null base type and leaves general and
composite propagation to part 1.
Part 3 builds on the shipped custom suffix mechanism in ZEP-0043 and should be coordinated with the
literal-construction parts so unit suffixes do not become a separate, inconsistent grammar.
Part 7 defines the provider foundation for parts 1, 2, and 3; those parts should be designed against
its provider, category, input, sign, and precedence rules rather than adding parallel mechanisms.
Part 7 should land before any of them depend on model-level behavior it introduces.

Parts 4 and 5 share the operator design space. ZEP-0045 defines heterogeneous operator signatures;
ZEP-0046 defines widening from one operand type to another. Both build on the same-type capability
granularity in [operator capabilities part 1](../operator-capabilities/README.md). Their relationship
must be decided before either becomes `Ready`: they may be alternatives, complementary, or only one
may be adopted. No part is assigned to a release.

## Boundaries

- This does not replace the numeric hierarchy or exact `Integer`/`Rational` semantics in ZEP-0071.
- It does not introduce unbounded implicit conversion between established numeric types.
- It does not require a standard unit package or arbitrary compile-time code for units.
- Units, suffixes, and operators remain statically resolved and separately compilable.
- The suffix provider model in part 7 does not itself add units, newtype suffixes, or contextual
  construction; it defines the shared foundation those parts use.

## Current focus

Implement the accepted literal and literal-pattern stabilization in ZEP-0217 and the suffix provider
foundation in ZEP-0218 before parts 1–3 depend on them. Then review the literal-construction designs
in ZEP-0075 and ZEP-0074 against that provider model. After that, settle the relationship between
heterogeneous operators and implicit widening in ZEP-0045/ZEP-0046.
