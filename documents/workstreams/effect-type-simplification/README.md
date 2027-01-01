# Effect Type Safety and Aliases

| Field | Value |
| --- | --- |
| Status | Active |
| ZEPs | [ZEP-0099](../../zeps/ZEP-0099.md), [ZEP-0177](../../zeps/ZEP-0177.md), [ZEP-0178](../../zeps/ZEP-0178.md), [ZEP-0190](../../zeps/ZEP-0190.md), [ZEP-0191](../../zeps/ZEP-0191.md), [ZEP-0201](../../zeps/ZEP-0201.md) |

## Mission

Reduce the semantic and soundness burden of effect identity while preserving a concise way to name
common effect rows. Evaluate general transparent aliases separately from nominal newtypes in a
low-priority proposal so that grouping effects does not require subtype dispatch or blur type
identity.

## Parts

| Part | ZEP | Scope | Depends on | Status | Shipped |
| --- | --- | --- | --- | --- | --- |
| 1 | [ZEP-0190](../../zeps/ZEP-0190.md) | Remove user-declared effect subtyping while retaining explicit top `Effect` handling | — | Shipped | `0.11.0` |
| 2 | [ZEP-0191](../../zeps/ZEP-0191.md) | Add closed, finite named effect-row aliases for exact effect sets | Coordinate with part 1 | Shipped | `0.11.0` |
| 3 | [ZEP-0201](../../zeps/ZEP-0201.md) | Explore general transparent type aliases, separate from row aliases and nominal newtypes | Part 2 (design relationship only) | Deferred | — |
| 4 | [ZEP-0099](../../zeps/ZEP-0099.md) | Row-polymorphic derived witnesses and inclusion matching: derived witnesses declare an effect-row parameter, and evidence selection matches rows by inclusion over exact effect identities, including constructor lower bounds and compiled-library export | — | Draft | — |
| 5 | [ZEP-0177](../../zeps/ZEP-0177.md) | Canonical effect payloads with derived behavior: replace the ordinary-class member model for effect payloads with an ordered immutable component list and derived behavior that adds no storage or writable state | — | Draft | — |
| 6 | [ZEP-0178](../../zeps/ZEP-0178.md) | Generic effect propagation and omitted applied-argument inference from a unique protected application, with coverage under exact effect identity; handler-parameter case selection is owned by [ZEP-0263](../../zeps/ZEP-0263.md) | — | Draft | — |

## Sequencing

Parts 1 and 2 shipped in `0.11.0`; they were implemented together because removal of `under`
needs a supported way to name repeated exact effect sets, and the closed row alias supplies it.
Part 3 is a lower-priority split from the original ZEP-0191 scope. It is deferred, has no
implementation commitment, and is not nominated in the active release plan.

Row aliases provide a migration path for repeated effect sets, but hard removal of `under` does not
technically require aliases: callers can also spell out exact effects. Implementation and migration
guidance for parts 1 and 2 landed together. Part 3 remains Deferred.

Parts 4–6 were attached on 2026-12-22 as `Draft` proposals after a tracker-attachment review; parts
4 and 6 are candidates in the active release plan, and part 5 is not nominated. Part 4's row inclusion is set inclusion over
exact effect identities and does not revive user-declared effect subtyping. Part 6 was revised on
2026-12-22 to remove its applied-ancestry dependency and stands independently under exact effect
identity; on 2027-01-01 its reified effect-variable handler cases moved to
[ZEP-0263](../../zeps/ZEP-0263.md), leaving omitted applied-argument inference and generic
propagation. Part 5 coordinates with effect-handler semantics from the effect-control workstream.

## Out of scope

- Changing ordinary class inheritance or contract conformance.
- Weakening guarded or unguarded newtype identity and construction.
- Replacing effect-row polymorphism or introducing a new function color.
- Assigning release versions before the designs and implementations are accepted.

