# Static Newtype Verification

| Field | Value |
| --- | --- |
| Status | Active |
| ZEPs | [ZEP-0138](../../zeps/ZEP-0138.md), [ZEP-0139](../../zeps/ZEP-0139.md), [ZEP-0140](../../zeps/ZEP-0140.md), [ZEP-0141](../../zeps/ZEP-0141.md), [ZEP-0142](../../zeps/ZEP-0142.md), [ZEP-0143](../../zeps/ZEP-0143.md), [ZEP-0144](../../zeps/ZEP-0144.md), [ZEP-0195](../../zeps/ZEP-0195.md), [ZEP-0196](../../zeps/ZEP-0196.md), [ZEP-0256](../../zeps/ZEP-0256.md), [ZEP-0260](../../zeps/ZEP-0260.md) |

## Mission

Make guarded newtypes and value invariants statically usable. The compiler should carry proven facts
about values, accept checked construction when a predicate is known to hold, and report a clear
failure when it is not. The workstream builds one shared predicate and fact representation rather
than adding independent ad-hoc checks.

## Parts

| Part | ZEP | Scope | Depends on | Status | Shipped |
| --- | --- | --- | --- | --- | --- |
| 1 | [ZEP-0138](../../zeps/ZEP-0138.md) | Scalar predicate and fact IR, normalization, three-valued decisions, reachability, constant evaluation, trust boundary, and index encoding | — | Shipped | `0.10.0` |
| 2 | [ZEP-0139](../../zeps/ZEP-0139.md) | Checked `new` for guarded newtypes with constant proof, stable validators, and `ValidationException` runtime fallback | 1 | Shipped | `0.10.0` |
| 3 | [ZEP-0140](../../zeps/ZEP-0140.md) | Comparison facts and type-intrinsic newtype facts in flow typing | 1 | Shipped | `0.10.0` |
| 4 | [ZEP-0141](../../zeps/ZEP-0141.md) | Predicate functions and call-site fact transfer | 1, 3 | Shipped | `0.12.0` |
| 5 | [ZEP-0142](../../zeps/ZEP-0142.md) | Interval and difference-bound facts over stable terms | 1, 3 | Shipped | `0.12.0` |
| 6 | [ZEP-0143](../../zeps/ZEP-0143.md) | `IntRange` bounds, half-open ranges, and loop facts | 5 | Shipped | `0.12.0` |
| 7 | [ZEP-0144](../../zeps/ZEP-0144.md) | Parameter refinements and call-site preconditions | 3, 4, 5, 6 | Shipped | `0.12.0` |
| 8 | [ZEP-0195](../../zeps/ZEP-0195.md) | Sound invalidation of flow facts across mutating or unknown calls | 1, 3 | Shipped | `0.11.0` |
| 9 | [ZEP-0196](../../zeps/ZEP-0196.md) | Derived deep immutability as the evidence for type-intrinsic exemption eligibility | 1, 3, 8 | Shipped | `0.11.0` |
| 10 | [ZEP-0256](../../zeps/ZEP-0256.md) | Return refinements and postconditions | 7 | Ready | — |
| 11 | [ZEP-0260](../../zeps/ZEP-0260.md) | Checked immutable class declarations: explicit class-level commitment to the derived deep-immutability property, with a build failure on regression and an exported API fact | 9 | Ready | — |

## Sequencing

Parts 1–3 shipped in `0.10.0`: the scalar fact IR, checked construction, and comparison with
type-intrinsic flow facts. Parts 4–7 shipped in `0.12.0`: part 4 adds predicate functions and
call-site transfer (stages 1–6 landed, with standard-library adoption deferred); part 5 adds
interval and difference-bound facts (stages 1–6 landed, with precision extensions deferred); part 6
adds range-loop facts (stages 1–6 landed, with stage 7 deferred); and part 7 is the capstone
(stages 1–6 landed on 2026-12-21, consuming the stable fact stores, predicate metadata, interval
proofs, and range facts; full-suite release validation passed). Parts 8 and 9 shipped in `0.11.0`: part 8 closes the
call-invalidation gap in part 3 and defines conservative behavior for aliases and unknown call
effects without treating `&T` as exclusive ownership, and part 9 supplies the derived
deep-immutability predicate that generalizes the eligibility query seeded by part 8. Part 10
extends the ZEP-0144 `where` predicate language from parameter preconditions to return guarantees
and postconditions; its design was accepted on 2026-12-23, it depends on part 7, and it is not part
of the `0.12.0` release. It is declaration-only, statically proved with no runtime exit check, and
transfers call-result facts only for stable result and argument terms.

Part 11 ([ZEP-0260](../../zeps/ZEP-0260.md)) is the explicit class-level counterpart to part 9. It
lets an author mark an ordinary or data class `immutable` as a checked commitment to the existing
derived property: the class must satisfy the derivation, and a later mutable field, `mut` member,
writable property, or escaping `&` view becomes a build failure at the declaration. Its design was
accepted on 2026-12-23 and the implementation landed on 2026-12-25 for ordinary and data classes;
it reuses the derivation exactly, accepts conditional generic declarations, adds only a commitment
flag to the API index in schema 38, and does not create a second immutability semantics, a runtime
freeze, or a thread-safety guarantee. It depends on part 9 and is a `0.13.0` candidate;
standard-library adoption is follow-up work.

The parts are dependency-ordered and can ship incrementally. Parts 1–3 shipped in `0.10.0`; parts
8 and 9 shipped in `0.11.0`. Call invalidation and the single eligibility query are implemented, and
part 9's pinned tri-state facts, complete field exports, fact-semantics version, and external
requirement edges are implemented in schema 22. Focused tests cover derivation, separate
compilation, and consumer-side rejection; closure and host-boundary execution tests remain the
follow-up gap for part 8.

## Boundaries

- This is not a general refinement-type system.
- The workstream does not promise bounds-check elimination; interval reasoning is an internal
  analysis backend.
- Runtime validation remains the fallback where a proof is unavailable.
- Predicate serialization and compiled-library metadata are part of the design, not an afterthought.
- The flow fact engine is Zeron-specific: transfer, fact storage, stable paths, invalidation, joins,
  and type/null facts are not delegated to a solver. The replaceable part is the query/decision
  backend behind the `decide`/`entails` boundary over the normalized scalar fact IR, so a solver
  such as Z3 could replace the structural query backend without replacing flow analysis.
- This workstream does not commit to an SMT backend or a heap-reasoning engine.

## Related exploration

[design-document-24](../../design_documents/design-document-24_theorem-solving-and-smt-support.md)
explores what a full theorem-proving surface would require: a purity boundary, specification syntax,
inductive types and termination checking, verification-condition generation, and whether to adopt Z3
rather than build or buy a heap-reasoning engine. It is a discussion draft, not an accepted plan, and
does not change the scope or status of any part in this workstream.

## Current focus

Parts 1–3 shipped in `0.10.0`. Parts 4–7 shipped in `0.12.0`: part 4
([ZEP-0141](../../zeps/ZEP-0141.md)) stages 1–6
landed on 2026-12-19, with standard-library predicate adoption deferred; part 5
([ZEP-0142](../../zeps/ZEP-0142.md)) stages 1–6 landed on 2026-12-20, with fixed
defaults of 24 tracked terms and widening after 3 backedge joins and precision follow-ups
deferred; part 6
([ZEP-0143](../../zeps/ZEP-0143.md)) stages 1–6 landed on 2026-12-20 and add
`..<`, read-only `IntRange` metadata, standard-library API version 30, nominal snapshot loop facts,
and hover details, with stage 7 deferred; part 7
([ZEP-0144](../../zeps/ZEP-0144.md)) was accepted on 2026-12-20 and its stages 1–6 landed on
2026-12-21: parameter refinements, call-site obligations, stable entry facts, exported predicates
(schema 32), the mandatory runtime entry backstop, diagnostics, and tooling are implemented. Parts
8 and 9 shipped in `0.11.0`, including pinned
API-index facts for separate compilation. Part 10 ([ZEP-0256](../../zeps/ZEP-0256.md)) is accepted
and designs declaration-only return refinements and static postconditions using the `it` binder,
with stable-term call-result transfer and no runtime exit check; it depends on part 7 and is not
part of the current release plan. Interval facts
([ZEP-0142](../../zeps/ZEP-0142.md)) extend the fact engine, range-loop facts
([ZEP-0143](../../zeps/ZEP-0143.md)) and parameter refinements
([ZEP-0144](../../zeps/ZEP-0144.md)) build on those foundations, sound call invalidation
([ZEP-0195](../../zeps/ZEP-0195.md)) protects existing proofs across mutation, and derived deep
immutability ([ZEP-0196](../../zeps/ZEP-0196.md)) supplies the generalized eligibility evidence that
invalidation relies on. Part 11 ([ZEP-0260](../../zeps/ZEP-0260.md)) is implemented and ready for an
explicit `immutable` class commitment on ordinary and data classes, checked against the same
derivation and with a commitment flag in the API index.
