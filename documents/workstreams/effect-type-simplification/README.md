# Effect Type Safety and Aliases

| Field | Value |
| --- | --- |
| Status | Proposed |
| ZEPs | [ZEP-0190](../../zeps/ZEP-0190.md), [ZEP-0191](../../zeps/ZEP-0191.md) |

## Mission

Reduce the semantic and soundness burden of effect identity while preserving a concise way to name
common effect rows. Evaluate transparent aliases separately from nominal newtypes so that grouping
effects does not require subtype dispatch or blur type identity.

## Parts

| Part | ZEP | Scope | Depends on | Status | Shipped |
| --- | --- | --- | --- | --- | --- |
| 1 | [ZEP-0190](../../zeps/ZEP-0190.md) | Remove user-declared effect subtyping while retaining explicit top `Effect` handling | — | Draft | — |
| 2 | [ZEP-0191](../../zeps/ZEP-0191.md) | Explore named effect-row aliases and whether to add general transparent type aliases | — | Draft | — |

## Sequencing

The proposals are independent at the design stage. Row aliases may provide a useful migration path
for repeated effect sets, but hard removal of `under` does not technically require aliases: callers
can also spell out exact effects. If both designs are accepted, coordinate their implementation and
migration guidance without assigning a future release.

## Out of scope

- Changing ordinary class inheritance or contract conformance.
- Weakening guarded or unguarded newtype identity and construction.
- Replacing effect-row polymorphism or introducing a new function color.
- Assigning release versions before the designs and implementations are accepted.

