# Release Plan — 0.12.0

| Field | Value |
| ----- | ----- |
| Status | Stabilization |
| Target version | 0.12.0 |
| Release date | — |
| Release lead | — |
| Last reviewed | 2026-12-22 |
| Theme | Complete the container-admissibility arc and one-shot streams, land the static-verification predicate and refinement chain, ship aggregate literal and pattern syntax, adopt canonical witnesses, and add minimal wall-clock time for library breadth. |

## Candidates

The Ready candidates below are selected for the frozen scope, with dependencies satisfied. All
seventeen parts are `Ready`; ZEP-0095 is dropped because its remaining compiled-mode measurement and
generated matrix are incomplete.

| Workstream | Part | ZEP | Disposition | Depends on | Next gate | Owner |
| ---------- | ---- | --- | ----------- | ---------- | --------- | ----- |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 12 | [ZEP-0224](../zeps/ZEP-0224.md) | Selected | Part 11 (shipped) | Implementation landed 2026-12-12: scoped transformations, derived/independent result selection, and same-origin structural equality. Release validation. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 17 | [ZEP-0235](../zeps/ZEP-0235.md) | Selected | Parts 11 (shipped) and 12 (selected) | Implementation landed 2026-12-13: affine function parameters, the `AffineList` fixture, consuming transformations, and index round trips. Release validation. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 18 | [ZEP-0236](../zeps/ZEP-0236.md) | Selected | Part 11 (shipped); parts 12, 14, and 17 (selected) | Implementation landed 2026-12-16: `borrow` parameters, container `filter`, and schema 29 parameter-mode encoding. Release validation. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 13 | [ZEP-0225](../zeps/ZEP-0225.md) | Selected | Part 11 (shipped); parts 12 and 17 (selected) | Implementation landed 2026-12-13: mutable containers, origin-checked writes, declaration-site variance, and projections. Release validation. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 14 | [ZEP-0226](../zeps/ZEP-0226.md) | Selected | Part 11 (shipped) and parts 12–13 (selected) | Implementation landed 2026-12-13: cross-origin joins, scope promotion, empty-container origins, and mutable emptying. Release validation. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 19 | [ZEP-0237](../zeps/ZEP-0237.md) | Selected | Part 11 (shipped) and parts 12–14 (selected) | Implementation landed 2026-12-13: origin equations, per-parameter container origins, multi-source combinators, and per-position qualifier bytes. Release validation. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 20 | [ZEP-0238](../zeps/ZEP-0238.md) | Selected | Part 11 (shipped), parts 12–15, 18, and 19 (selected) | Implementation landed 2026-12-18: live read-only views, scoped `Pair` components, and fail-fast cursors. Release validation. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 15 | [ZEP-0227](../zeps/ZEP-0227.md) | Selected | Part 11 (shipped), parts 12–14, and part 18 (selected) | Implementation landed 2026-12-16: the standard-library admissibility surface and the schema-30 `borrow` property flag. Release validation. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 7 | [ZEP-0197](../zeps/ZEP-0197.md) | Selected | Parts 8, 10, and 11 (shipped); parts 12–15 and 17–20 (selected) | Implementation landed 2026-12-18: the one-shot `Stream` pipeline, `once`/`borrow` extension operators, and terminal sealing. Release validation. | — |
| [Language ergonomics](../workstreams/language-ergonomics/README.md) | 7 | [ZEP-0229](../zeps/ZEP-0229.md) | Selected | — | Implementation landed 2026-12-21: type-directed bracket literals for products, data classes, and structurally opted-in sequences, with `List.of`/`Set.of` at standard-library API 31. Release validation. | — |
| [Language ergonomics](../workstreams/language-ergonomics/README.md) | 8 | [ZEP-0230](../zeps/ZEP-0230.md) | Selected | Language-ergonomics part 7 | Implementation landed 2026-12-21: bracket patterns for products and data classes plus exact-length and trailing-rest array destructuring. Release validation. | — |
| [Witness coherence](../workstreams/witness-coherence/README.md) | 1 | [ZEP-0231](../zeps/ZEP-0231.md) | Selected | Coordinates with [ZEP-0203](../zeps/ZEP-0203.md) | Implementation landed 2026-12-22: owner-scoped canonical selection, canonical prerequisites and derived closure, schema-33 per-bound flags, and collection adoption. Release validation. | — |
| [Static newtype verification](../workstreams/static-verification/README.md) | 4 | [ZEP-0141](../zeps/ZEP-0141.md) | Selected | Parts 1 and 3 (shipped) | Implementation landed 2026-12-19: predicate functions, the scalar fact IR, call-site transfer, and schema-31 public predicate encodings. Release validation. | — |
| [Static newtype verification](../workstreams/static-verification/README.md) | 5 | [ZEP-0142](../zeps/ZEP-0142.md) | Selected | Parts 1 and 3 (shipped) | Implementation landed 2026-12-20: the interval and difference-bound backend with deterministic widening and a 24-term cap. Release validation. | — |
| [Static newtype verification](../workstreams/static-verification/README.md) | 6 | [ZEP-0143](../zeps/ZEP-0143.md) | Selected | Part 5 | Implementation landed 2026-12-20: `..<`, `IntRange` metadata, range-loop facts, and standard-library API 30. Release validation. | — |
| [Static newtype verification](../workstreams/static-verification/README.md) | 7 | [ZEP-0144](../zeps/ZEP-0144.md) | Selected | Parts 4–6 | Implementation landed 2026-12-21: `where` parameter refinements, call-site preconditions, mandatory entry checks, and schema-32 refinement encodings. Release validation. | — |
| [Library breadth](../workstreams/library-breadth/README.md) | 9 | [ZEP-0248](../zeps/ZEP-0248.md) | Selected | — | Implementation landed 2026-12-22: `zeron.time.Timestamp` and `WallClock` with runtime support and standard-library API 33. Release validation. | — |

## Selected scope

The frozen scope selects 17 `Ready` parts with satisfied dependencies:

- Scoped-resources parts 12–15, 17–20, and 7 (ZEP-0224, ZEP-0225, ZEP-0226, ZEP-0227, ZEP-0235,
  ZEP-0236, ZEP-0237, ZEP-0238, and ZEP-0197).
- Static-verification parts 4–7 (ZEP-0141, ZEP-0142, ZEP-0143, and ZEP-0144).
- Language-ergonomics parts 7–8 (ZEP-0229 and ZEP-0230), witness-coherence part 1 (ZEP-0231), and
  library-breadth part 9 (ZEP-0248).

Parts 20 and 7 landed on 2026-12-18 and share standard-library API version 29. Static-verification
part 6 advances the standard-library API version to 30 for `IntRange` metadata and `halfOpen`.
Parameter refinements (part 7) landed on 2026-12-21 with API-index schema 32 and no standard-library
API change. Aggregate literals (language-ergonomics part 7) advanced the standard-library API
version to 31 for `List.of` and `Set.of`, and aggregate patterns (part 8) make no standard-library
or API-index change. Canonical witness capture (ZEP-0231) added API-index schema 33 and advanced the
standard-library API version to 32. Library-breadth part 9 (ZEP-0248) advanced the standard-library
API version to 33 for wall-clock time with no API-index schema change.

## Dependencies and risks

- Scoped resources parts 12–15 and 17–20 form a dependency arc over the shipped read-only
  slices. Parts 12, 17, 13, 14, 18, and 19 supply scoped transformations, affine callback mode,
  the mutable write boundary, joins and empty origins, the `borrow` predicate and `filter`, and the
  equation, multi-parameter, and combinator surface. Part 19 was split from part 14; it waits for
  part 14 and part 20 depends on it. Part 15 defines the standard-library admissibility surface and
  adopts the sum and cursor types; part 20 adopts the collection hierarchy through read-only views.
  The standard-library API version 29 consolidates their surface with part 7.
- Scoped-resources part 7 is intentionally last. Its static surface needs the multi-element reads
  from part 11 (shipped), scoped transformations from part 12, the affine callback mode from part
  17, the `borrow` `filter` predicate from part 18, and standard-library adoption from parts 15 and
  20. All of those parts are selected, so the container arc is complete.
- ZEP-0224, ZEP-0225, ZEP-0226, ZEP-0229, ZEP-0230, ZEP-0231, ZEP-0235, ZEP-0236, ZEP-0237,
  ZEP-0238, ZEP-0197, and ZEP-0248 are implemented and their parts are `Ready` and selected.
  Bytecode-quality part 1 (ZEP-0095) remains `Accepted` but is dropped from this plan because its
  compiled-mode measurement and generated matrix are incomplete; it contributes no release feature.
- ZEP-0248 adds the minimal `zeron.time.Timestamp` and `WallClock` surface with runtime support and
  advances only the standard-library API version to 33; compiler semantics and the API-index schema
  stay unchanged. ZEP-0249 (filesystem metadata) depends on it if that part is later nominated.
- ZEP-0229 and ZEP-0230 are one matched pair accepted together on 2026-12-12: the pattern spelling
  uses the same shape rules as the literal spelling. Both parts are selected, so the construction
  and destructuring surfaces stay consistent.
- ZEP-0231 shares the canonical selector with ZEP-0203, which remains Draft and belongs to the
  bytecode-quality workstream. The two must agree on scope-independent component selection; witness
  coherence does not introduce a second selector. ZEP-0231 was accepted on 2026-12-21 with the
  owner-scoped provider set (intrinsic, nominal, derived, `default`, class-scoped implementation
  blocks; named witnesses excluded), and ZEP-0203's section 1 was aligned to the same set.
- Static-verification parts 4–7 are a dependency chain, not four independent slices: predicate
  functions supply call-site transfer, intervals and range facts widen what the solver can prove,
  and part 7 is the capstone that turns those facts into parameter preconditions. The drafted index
  surface ([ZEP-0234](../zeps/ZEP-0234.md), not nominated) consumes part 7's obligations, so
  settling part 7 also unblocks that part if it is later nominated.
- The release carries one consolidated API-index progression from schema 27 to 33 and one
  standard-library API progression from 27 to 33. Schema 28 adds the mutable container shape and
  variance; schema 29 adds one parameter-mode byte per parameter; schema 30 adds the `borrow`
  property flag; schema 31 adds public predicate encodings; schema 32 adds per-parameter refinement
  encodings; and schema 33 adds the per-bound `canonical` flag. Schemas 12–20 remain rejected, and
  schema 9 remains readable as the legacy reference-returning ABI. The standard-library progression
  is 28 (admissibility surface), 29 (views and one-shot streams), 30 (range metadata), 31
  (`List.of`/`Set.of`), 32 (canonical collection bounds), and 33 (wall-clock time).
- The candidate list is expected to reopen after publication; re-review it at each checkpoint and
  drop or re-nominate anything that has not advanced.

## Release engineering

| Item | Status | Notes |
| ---- | ------ | ----- |
| Release notes | Complete | The `0.12.0` changelog section is aligned with the frozen scope, adds the compatibility and migration summary, and omits ZEP-0095 work. |
| Version and API-index version review | Complete | `pom.xml` is `0.12.0`; API-index schema 33 and standard-library API 33 match `ZeronVersions`, the schema history, and the expected packaged `v33-api-v33` library index. |
| Migration and user documentation | Complete | Compatibility notes and the affected guides cover the one-shot `Stream` migration, `HashMap.fromOperations` removal, refinements and entry checks, `..<`, aggregate syntax, canonical bounds, views, and wall-clock time. |
| Packaging and smoke tests | Complete | `scripts/release.ps1` passed; the 0.12.0 archive and smoke tests passed, and its SHA-256 sidecar matches the archive. |
| Publication and post-release bookkeeping | Pending | Complete after publication. |

## Dropped or deferred

- Bytecode-quality part 1 (ZEP-0095) was dropped on 2026-12-22 because compiled-mode measurement
  and the generated matrix remain incomplete. The part remains `Accepted` and is deferred to a
  later release.
- Model metadata work is deferred. The `MAPPING` annotation slice shipped in `0.10.0`, but annotation
  consumption ([ZEP-0091](../zeps/ZEP-0091.md)), field adapters
  ([ZEP-0101](../zeps/ZEP-0101.md)), and the dependent model-system work are not nominated.
- Push-producer exploration ([ZEP-0188](../zeps/ZEP-0188.md) and
  [ZEP-0189](../zeps/ZEP-0189.md)) is deferred. The selected one-shot stream part
  (scoped-resources part 7, [ZEP-0197](../zeps/ZEP-0197.md)) does not require the general producer
  protocol.
- Numeric-surface parts 1–5 ([ZEP-0075](../zeps/ZEP-0075.md), [ZEP-0074](../zeps/ZEP-0074.md),
  [ZEP-0044](../zeps/ZEP-0044.md), [ZEP-0045](../zeps/ZEP-0045.md), and
  [ZEP-0046](../zeps/ZEP-0046.md)) are deferred. The shipped literal and suffix foundation from parts
  6–7 remains the stable surface for this cycle.
- Other unscheduled concerns — dependency and build model, toolchain and distribution, higher-kinded
  abstractions, continuation tooling, Java interop, transparent type aliases, and the drafted
  shape-stable index surface ([ZEP-0234](../zeps/ZEP-0234.md)) — are not nominated while the
  container, aggregate, verification, and witness work is in front.

## Publishing checklist

- [x] Freeze scope with only `Ready` parts and satisfied dependencies.
- [x] Complete release notes, migration guidance, and user documentation.
- [x] Review and consolidate API-index and standard-library API version changes.
- [x] Run `scripts/release.ps1` and verify packaged artifacts and checksums.
- [ ] Publish the release, archive this plan, and complete post-release bookkeeping.
