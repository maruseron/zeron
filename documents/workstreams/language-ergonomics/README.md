# Language Ergonomics

| Field | Value |
| --- | --- |
| Status | Active |
| ZEPs | [ZEP-0085](../../zeps/ZEP-0085.md), [ZEP-0089](../../zeps/ZEP-0089.md), [ZEP-0145](../../zeps/ZEP-0145.md), [ZEP-0163](../../zeps/ZEP-0163.md), [ZEP-0167](../../zeps/ZEP-0167.md), [ZEP-0168](../../zeps/ZEP-0168.md), [ZEP-0170](../../zeps/ZEP-0170.md), [ZEP-0186](../../zeps/ZEP-0186.md), [ZEP-0229](../../zeps/ZEP-0229.md), [ZEP-0230](../../zeps/ZEP-0230.md), [ZEP-0239](../../zeps/ZEP-0239.md), [ZEP-0255](../../zeps/ZEP-0255.md) |

## Mission

Remove small sources of friction in type checking, inference, and contract inheritance without
introducing a new subsystem. Each part should be independently understandable, independently
shippable, and justified by a concrete program that currently requires an avoidable workaround.

This workstream is for contained language smoothing. Larger programs such as static verification,
resource scoping, and bytecode representation changes have their own workstreams.

## Parts

| Part | ZEP | Scope | Depends on | Status | Shipped |
| --- | --- | --- | --- | --- | --- |
| 1 | [ZEP-0163](../../zeps/ZEP-0163.md) | Admit mutable-reference receivers for inherited read-only generic method binders without changing the element type | — | Shipped | `0.10.0` |
| 2 | [ZEP-0167](../../zeps/ZEP-0167.md) | Separate capability requirements from allowed instantiations in generic type arguments | — | Rejected | — |
| 3 | [ZEP-0168](../../zeps/ZEP-0168.md) | Allow covariant return refinement in a contract redeclaration and reuse the class-side bridge | — | Shipped | `0.10.0` |
| 4 | [ZEP-0085](../../zeps/ZEP-0085.md) | Default inferred bindings to read-only projections and add explicit `mut` preservation of a mutable view | — | Rejected | — |
| 5 | [ZEP-0186](../../zeps/ZEP-0186.md) | Add apply, mapping, filtering, and bind pipe operators with a scoped subject placeholder, zero-argument extension references, and argument-bearing extension calls; syntax-only, with no new runtime or type-system subsystem | — | Shipped | `0.10.0` |
| 6 | [ZEP-0170](../../zeps/ZEP-0170.md) | Warn when a comprehension-shaped `do` block targets concrete `Stream<_>` where a `for` expression is clearer; advisory only | — | Shipped | `0.10.0` |
| 7 | [ZEP-0229](../../zeps/ZEP-0229.md) | Type-directed aggregate literals: bracket literals take their shape from one independently fixed expected type, with product and data-class construction through the canonical constructor and structural sequence opt-in through a public canonical variadic `of` constructor or companion factory | - | Shipped | `0.12.0` |
| 8 | [ZEP-0230](../../zeps/ZEP-0230.md) | Aggregate patterns: bracket patterns for nominal products and data classes, plus exact-length and trailing-rest array destructuring as a new match-eligible root, mirroring aggregate literals | Part 7 | Shipped | `0.12.0` |
| 9 | [ZEP-0089](../../zeps/ZEP-0089.md) | Explicit unchecked casts: explore a deliberately unsafe `as!`-style cast for interop or migration boundaries where the compiler cannot prove a conversion; spelling and semantics unsettled | — | Draft | — |
| 10 | [ZEP-0145](../../zeps/ZEP-0145.md) | Unified namespace and extension container: make the namespace the single source container for functions, immutable values, extensions, and extension properties, keeping extension blocks as sugar and preserving dispatch, imports, and JVM owners | — | Draft | — |
| 11 | [ZEP-0239](../../zeps/ZEP-0239.md) | Let-binder syntax for anonymous existentials: replace colon-and-underscore spellings with `let` binders while preserving bounds, `admits` markers, descriptor semantics, packing, and position restrictions | — | Draft | — |
| 12 | [ZEP-0255](../../zeps/ZEP-0255.md) | Universal provider-qualified invocation and receiver-call equivalence: give extension, contract, and HKT receiver-dot calls an explicit qualified spelling with one selection and ambiguity model; no unqualified UFCS | Part 10 | Draft | — |

## Sequencing

The parts were designed independently. Parts 1, 3, 5, and 6 shipped in `0.10.0`; parts 2 and 4
are `Rejected`. Parts 7 and 8 were accepted on 2026-12-12 and add aggregate literal construction and
the matching aggregate pattern dual; part 8 depends on part 7 so the two spellings stay aligned.
Part 7 shipped in `0.12.0`; its implementation landed on 2026-12-21. Part 8's implementation and
focused tests landed on 2026-12-21, and the part shipped in `0.12.0` as well. Parts 9–12 were
attached on 2026-12-22 as `Draft` proposals after a tracker-attachment review. Parts 10 and 12 are
nominated as candidates in the active release plan; parts 9 and 11 remain unscheduled and
un-nominated. Part 12 depends on part 10 for the namespace container.

Additional small proposals can join this workstream when they share the same test: the change is
independently shippable, has a concrete ergonomics benefit, and does not introduce a new language
subsystem.

## Boundaries

- Not a general redesign of generics, contracts, or inference.
- Not a place for effects, scoped resources, or static verification; those concerns have their own
  workstreams.
- Numeric literal, unit, suffix, and operator design belongs to the
  [numeric surface](../numeric-surface/README.md) workstream.
- Aggregate literal and aggregate pattern syntax live here as one matched pair. Class-pattern
  semantics, direct roots, and coverage stay with
  [pattern matching and destructuring](../pattern-matching/README.md).
- No part should be treated as `Ready` until its design is accepted and its implementation and
  separate-compilation checks are complete.
