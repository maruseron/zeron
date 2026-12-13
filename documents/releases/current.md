# Release Plan — unassigned

| Field | Value |
| ----- | ----- |
| Status | Planning |
| Target version | unassigned |
| Release date | — |
| Release lead | — |
| Last reviewed | 2026-12-12 |

| Theme | Container completeness, evidence coherence, and quality closeout: finish the container-admissibility arc and one-shot streams, complete the bytecode-quality measurement baseline, ship contained aggregate syntax and canonical witness capture, and carry the proof program from flow facts to call-site preconditions. |

## Candidates

The slate below is the initial candidate set; further parts may be nominated as their designs advance.
No part is `Ready` yet, so nothing is selected. ZEP-0095 is the closest to selection because only its
compiled-mode measurement and generated matrix remain.

| Workstream | Part | ZEP | Disposition | Depends on | Next gate | Owner |
| ---------- | ---- | --- | ----------- | ---------- | --------- | ----- |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 12 | [ZEP-0224](../zeps/ZEP-0224.md) | Candidate | Part 11 (shipped) | Design accepted 2026-12-10; implement callback result qualifiers, expected-type selection, `borrow` folds, and same-origin comparison with focused tests. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 17 | [ZEP-0235](../zeps/ZEP-0235.md) | Candidate | Parts 11 (shipped) and 12 | Design accepted 2026-12-11; implement function-type `once` parameter compatibility, the separate `AffineList` fixture and normalization, construction promotion, and consuming transformations with at-most-once transfer tests. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 18 | [ZEP-0236](../zeps/ZEP-0236.md) | Candidate | Parts 11 (shipped), 12, 14, and 17 | Design accepted 2026-12-11; implement the `borrow` parameter mode with call-scoped capture, pure predicates, empty derived results, affine transfer/drop, and the stream predicate contract. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 13 | [ZEP-0225](../zeps/ZEP-0225.md) | Candidate | Part 11 (shipped); sequenced after parts 12 and 17 | Design accepted 2026-12-11; implement the mutable admitted shape and receiver-tied write origin checks, declaration-site `out` with the qualifier gate, projection composition, and the API-index schema revision. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 14 | [ZEP-0226](../zeps/ZEP-0226.md) | Candidate | Parts 11–13 | Design accepted 2026-12-11; implement cross-origin and affine joins without a top type, scope promotion, base-directed joins, empty-container origins, and the deferred mutable empty, `clear`, and removal forms. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 19 | [ZEP-0237](../zeps/ZEP-0237.md) | Candidate | Parts 11–14 | Design accepted 2026-12-11; implement free-function scoped returns through relative type parameters, the equation derivation and call-result binding, per-position container origins, multi-source combinators, and per-position qualifier encoding in the API index. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 20 | [ZEP-0238](../zeps/ZEP-0238.md) | Candidate | Parts 11–15 and 19 | Design accepted 2026-12-12; implement refinement contracts, per-collection views, the base-and-refinement `for` protocol, view lifetime rules, and `Set`/`Map`/`Pair` adoption, with the release-wide API version review. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 15 | [ZEP-0227](../zeps/ZEP-0227.md) | Candidate | Parts 11–14 and 18 | Design accepted 2026-12-12; implement generic scoped methods, borrowed properties, the shape categories, `Option`/`Step`, and `Iterator`/`Generator` cursors, with the release-wide API version review. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 7 | [ZEP-0197](../zeps/ZEP-0197.md) | Candidate | Parts 8, 10, and 11 (shipped); parts 12, 15, 17, 18, and 20 in this plan; parts 13, 14, and 19 transitively | Design accepted 2026-12-12; implement the runtime one-shot lifecycle now, while the static surface and selection wait for the completed container arc. | — |
| [Bytecode quality](../workstreams/bytecode-quality/README.md) | 1 | [ZEP-0095](../zeps/ZEP-0095.md) | Candidate | — | Complete the remaining compiled-mode measurement and the generated matrix, then mark the part `Ready` for selection. | — |
| [Language ergonomics](../workstreams/language-ergonomics/README.md) | 7 | [ZEP-0229](../zeps/ZEP-0229.md) | Candidate | - | Design accepted 2026-12-12; implement independently-fixed expected-type bracket literals for nominal products, data classes, and marker-opt-in sequences, with array literals and overload selection unchanged. | - |
| [Language ergonomics](../workstreams/language-ergonomics/README.md) | 8 | [ZEP-0230](../zeps/ZEP-0230.md) | Candidate | Language-ergonomics part 7 | Design accepted 2026-12-12; implement product and data-class bracket patterns, the `Array<T>` match root, exact-length arrays, and trailing-rest destructuring. | — |
| [Witness coherence](../workstreams/witness-coherence/README.md) | 1 | [ZEP-0231](../zeps/ZEP-0231.md) | Candidate | Coordinates with [ZEP-0203](../zeps/ZEP-0203.md) | Accept the canonical-evidence design, then implement the `canonical` bound qualifier, scope-independent provider selection, prerequisite closure, and `HashMap`/hash-collection adoption. | — |
| [Static newtype verification](../workstreams/static-verification/README.md) | 4 | [ZEP-0141](../zeps/ZEP-0141.md) | Candidate | Parts 1 and 3 (shipped) | Accept the predicate-function design, then implement predicate functions and call-site fact transfer with focused fact tests. | — |
| [Static newtype verification](../workstreams/static-verification/README.md) | 5 | [ZEP-0142](../zeps/ZEP-0142.md) | Candidate | Parts 1 and 3 (shipped) | Accept the interval design, then implement interval and difference-bound facts over stable terms. | — |
| [Static newtype verification](../workstreams/static-verification/README.md) | 6 | [ZEP-0143](../zeps/ZEP-0143.md) | Candidate | Part 5 | Accept the range design, then implement `IntRange` bounds, half-open ranges, and loop facts. | — |
| [Static newtype verification](../workstreams/static-verification/README.md) | 7 | [ZEP-0144](../zeps/ZEP-0144.md) | Candidate | Parts 4–6 | Accept the parameter-refinement design, then implement `where` preconditions, call-site obligations, stable entry facts, the runtime backstop, and exported predicates. | — |

## Selected scope

No parts are selected. The container, one-shot, and aggregate-syntax designs are now accepted, so the
remaining design gates are the witness-evidence and static-verification parts, not scope freeze.
The accepted container, stream, and aggregate designs still need their implementations and focused
tests before any of them can become `Ready`.

## Dependencies and risks

- Scoped resources parts 12–15 and 17–20 form a dependency arc over the shipped read-only
  slices. Part 12 is the first gate: its accepted design establishes callback result qualifiers
  and scoped comparison, and part 17 completes it with the affine callback mode before part 13's
  write origins and part 14's joins are designed against a stable transformation surface.
  Part 17 carries a higher number because numbers follow proposal allocation, not sequence; it is
  planned immediately after part 12. Part 13 accepted a design that defers empty construction,
  `clear`, and removal to part 14, so it does not depend on it and part 14 can build on a stable
  mutable boundary. Part 18 adds the `borrow` predicate and `filter` once part 14 supplies
  empty-container origins and part 17 supplies the affine fixture. Part 14's design was accepted
  and split on 2026-12-11: joins, promotion, and empty origins stay in part 14, while equations,
  free-function returns, multi-parameter containers, and combinators move to part 19, whose design
  was accepted on 2026-12-11; it waits for part 14 but does not block parts 15 or 18; part 20
  depends on it. Part 15 defines the admissibility surface and adopts the sum and cursor types;
  part 20 adopts the collection hierarchy through read-only views. Their designs were accepted on
  2026-12-12 and share one API-version review.
- Scoped-resources part 7 is intentionally last. Its static surface needs the multi-element reads from
  part 11 (shipped), scoped transformations from part 12, the affine callback mode from part 17, the
  `borrow` `filter` predicate from part 18, and standard-library adoption from parts 15 and 20. Its
  runtime one-shot lifecycle was accepted on 2026-12-12 and can land independently, but part 7
  should not select before the container arc lands.
- ZEP-0095, ZEP-0197, ZEP-0224, ZEP-0225, ZEP-0226, ZEP-0227, ZEP-0229, ZEP-0230, ZEP-0235,
  ZEP-0236, ZEP-0237, and ZEP-0238 are the accepted candidates. ZEP-0095's remaining work is
  measurement and the generated matrix, not compiler behavior; completing it closes the baseline that
  parts 2–5, 7, 10, and 11 reference. The other eleven need their implementations and focused tests,
  so they are not yet `Ready`; the container, stream, and aggregate designs accepted on 2026-12-12
  still need to land.
- ZEP-0229 and ZEP-0230 are one matched pair accepted together on 2026-12-12: the pattern spelling uses
  the same shape rules as the literal spelling. Part 8 remains sequenced after part 7 so the
  construction and destructuring surfaces land consistently. If the literal implementation slips,
  part 8 slips with it.
- ZEP-0231 shares the canonical selector with ZEP-0203, which remains Draft and belongs to the
  bytecode-quality workstream. The two must agree on scope-independent component selection; witness
  coherence should not introduce a second selector.
- Static-verification parts 4–7 are a dependency chain, not four independent slices: predicate
  functions supply call-site transfer, intervals and range facts widen what the solver can prove, and
  part 7 is the capstone that turns those facts into parameter preconditions. Part 7 must not select
  before the fact stores, predicate metadata, interval proofs, and range facts are stable. The
  drafted index surface ([ZEP-0234](../zeps/ZEP-0234.md), not nominated) consumes part 7's
  obligations, so settling part 7 also unblocks that part if it is later nominated.
- No candidate currently requires a hard API-index break. The likely version pressure points are parts
  7, 15, and 20's standard-library adoption, ZEP-0144's exported parameter predicates, and ZEP-0095's
  index measurements; consolidate the container and stream signature changes into one
  standard-library API version bump and review them together at scope freeze if they select.
- The candidate list is expected to grow; re-review it at each checkpoint and drop or re-nominate
  anything that has not advanced.

## Release engineering

| Item | Status | Notes |
| ---- | ------ | ----- |
| Release notes | Not started | — |
| Version and API-index version review | Not started | Recheck when parts 15, 20, and 7 and the static-verification predicate export land; consolidate the container and stream signature changes into one standard-library API version bump. |
| Migration and user documentation | Not started | — |
| Packaging and smoke tests | Not started | — |

## Dropped or deferred

- Model metadata work is deferred. The `MAPPING` annotation slice shipped in `0.10.0`, but annotation
  consumption ([ZEP-0091](../zeps/ZEP-0091.md)), field adapters
  ([ZEP-0101](../zeps/ZEP-0101.md)), and the dependent model-system work are not nominated.
- Push-producer exploration ([ZEP-0188](../zeps/ZEP-0188.md) and
  [ZEP-0189](../zeps/ZEP-0189.md)) is deferred. The one-shot stream part (scoped-resources part 7,
  [ZEP-0197](../zeps/ZEP-0197.md)) is in scope, but it does not require the general producer
  protocol.
- Numeric-surface parts 1–5 ([ZEP-0075](../zeps/ZEP-0075.md), [ZEP-0074](../zeps/ZEP-0074.md),
  [ZEP-0044](../zeps/ZEP-0044.md), [ZEP-0045](../zeps/ZEP-0045.md), and
  [ZEP-0046](../zeps/ZEP-0046.md)) are deferred. The shipped literal and suffix foundation from parts
  6–7 remains the stable surface for this cycle.
- Other unscheduled concerns — dependency and build model, toolchain and distribution, higher-kinded
  abstractions, continuation tooling, Java interop, transparent type aliases, and the drafted
  shape-stable index surface ([ZEP-0234](../zeps/ZEP-0234.md)) — are not nominated while the
  container, aggregate, and verification work is in front.

## Publishing checklist

- [ ] Freeze scope with only `Ready` parts and satisfied dependencies.
- [ ] Complete release notes, migration guidance, and user documentation.
- [ ] Review and consolidate API-index and standard-library API version changes.
- [ ] Run `scripts/release.ps1` and verify packaged artifacts and checksums.
- [ ] Publish the release, archive this plan, and complete post-release bookkeeping.
