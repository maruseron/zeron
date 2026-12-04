# Effect Type Safety and Aliases

| Field | Value |
| --- | --- |
| Status | Active |
| ZEPs | [ZEP-0190](../../zeps/ZEP-0190.md), [ZEP-0191](../../zeps/ZEP-0191.md), [ZEP-0201](../../zeps/ZEP-0201.md) |

## Mission

Reduce the semantic and soundness burden of effect identity while preserving a concise way to name
common effect rows. Evaluate general transparent aliases separately from nominal newtypes in a
low-priority proposal so that grouping effects does not require subtype dispatch or blur type
identity.

## Parts

| Part | ZEP | Scope | Depends on | Status | Shipped |
| --- | --- | --- | --- | --- | --- |
| 1 | [ZEP-0190](../../zeps/ZEP-0190.md) | Remove user-declared effect subtyping while retaining explicit top `Effect` handling | — | Ready | — |
| 2 | [ZEP-0191](../../zeps/ZEP-0191.md) | Add closed, finite named effect-row aliases for exact effect sets | Coordinate with part 1 | Ready | — |
| 3 | [ZEP-0201](../../zeps/ZEP-0201.md) | Explore general transparent type aliases, separate from row aliases and nominal newtypes | Part 2 (design relationship only) | Deferred | — |

## Sequencing

Parts 1 and 2 are implemented and Ready; they were implemented together because removal of `under`
needs a supported way to name repeated exact effect sets, and the closed row alias supplies it.
Part 3 is a lower-priority split from the original ZEP-0191 scope. It is deferred, has no
implementation commitment, and is not nominated in the active release plan.

Row aliases provide a migration path for repeated effect sets, but hard removal of `under` does not
technically require aliases: callers can also spell out exact effects. Implementation and migration
guidance for parts 1 and 2 landed together; selection is a release-plan decision and no future
version is assigned here.

## Out of scope

- Changing ordinary class inheritance or contract conformance.
- Weakening guarded or unguarded newtype identity and construction.
- Replacing effect-row polymorphism or introducing a new function color.
- Assigning release versions before the designs and implementations are accepted.

