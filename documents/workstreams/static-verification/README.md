# Static Newtype Verification

| Field | Value |
| --- | --- |
| Status | Active |
| ZEPs | [ZEP-0138](../../zeps/ZEP-0138.md), [ZEP-0139](../../zeps/ZEP-0139.md), [ZEP-0140](../../zeps/ZEP-0140.md), [ZEP-0141](../../zeps/ZEP-0141.md), [ZEP-0142](../../zeps/ZEP-0142.md), [ZEP-0143](../../zeps/ZEP-0143.md), [ZEP-0144](../../zeps/ZEP-0144.md), [ZEP-0195](../../zeps/ZEP-0195.md), [ZEP-0196](../../zeps/ZEP-0196.md) |

## Mission

Make guarded newtypes and value invariants statically usable. The compiler should carry proven facts
about values, accept checked construction when a predicate is known to hold, and report a clear
failure when it is not. The workstream builds one shared predicate and fact representation rather
than adding independent ad-hoc checks.

## Parts

| Part | ZEP | Scope | Depends on | Status | Shipped |
| --- | --- | --- | --- | --- | --- |
| 1 | [ZEP-0138](../../zeps/ZEP-0138.md) | Scalar predicate and fact IR, normalization, three-valued decisions, reachability, constant evaluation, trust boundary, and index encoding | — | Ready | — |
| 2 | [ZEP-0139](../../zeps/ZEP-0139.md) | Checked `new` for guarded newtypes with constant proof, stable validators, and `ValidationException` runtime fallback | 1 | Ready | — |
| 3 | [ZEP-0140](../../zeps/ZEP-0140.md) | Comparison facts and type-intrinsic newtype facts in flow typing | 1 | Ready | — |
| 4 | [ZEP-0141](../../zeps/ZEP-0141.md) | Predicate functions and call-site fact transfer | 1, 3 | Draft | — |
| 5 | [ZEP-0142](../../zeps/ZEP-0142.md) | Interval and difference-bound facts over stable terms | 1, 3 | Draft | — |
| 6 | [ZEP-0143](../../zeps/ZEP-0143.md) | `IntRange` bounds, half-open ranges, and loop facts | 5 | Draft | — |
| 7 | [ZEP-0144](../../zeps/ZEP-0144.md) | Parameter refinements and call-site preconditions | 3, 4, 5, 6 | Draft | — |
| 8 | [ZEP-0195](../../zeps/ZEP-0195.md) | Sound invalidation of flow facts across mutating or unknown calls | 1, 3 | Draft | — |
| 9 | [ZEP-0196](../../zeps/ZEP-0196.md) | Derived deep immutability as the evidence for type-intrinsic exemption eligibility | 1, 3, 8 | Draft | — |

## Sequencing

Parts 1–3 are implemented: the scalar fact IR, checked construction, and comparison with
type-intrinsic flow facts. Part 4 and part 5 consume the fact IR and comparison facts; part 6
supplies range-loop facts; part 7 is the capstone and should not become `Ready` until the fact
stores, predicate metadata, interval proofs, and range facts are stable. Part 8 closes the
call-invalidation gap in part 3 and must define conservative behavior for aliases and unknown call
effects without treating `&T` as exclusive ownership. Part 9 supplies the derived deep-immutability
predicate that part 8 needs to grant a type-intrinsic exemption soundly.

The parts are dependency-ordered and can ship incrementally. Parts 1–3 were selected for the 0.10.0
release at the scope freeze on 2026-12-02; parts 4–9 remain `Draft` and are not in this release.
Selection does not assign a version, and recording the workstream does not imply that all parts ship
together.

## Boundaries

- This is not a general refinement-type system.
- The workstream does not promise bounds-check elimination; interval reasoning is an internal
  analysis backend.
- Runtime validation remains the fallback where a proof is unavailable.
- Predicate serialization and compiled-library metadata are part of the design, not an afterthought.

## Current focus

Parts 1–3 are selected for 0.10.0. Parts 4–9 stay `Draft` until their designs are accepted;
predicate functions ([ZEP-0141](../../zeps/ZEP-0141.md)) and interval facts
([ZEP-0142](../../zeps/ZEP-0142.md)) extend the fact engine, range-loop facts
([ZEP-0143](../../zeps/ZEP-0143.md)) and parameter refinements
([ZEP-0144](../../zeps/ZEP-0144.md)) build on those foundations, sound call invalidation
([ZEP-0195](../../zeps/ZEP-0195.md)) protects existing proofs across mutation, and derived deep
immutability ([ZEP-0196](../../zeps/ZEP-0196.md)) supplies the eligibility evidence that
invalidation relies on.
