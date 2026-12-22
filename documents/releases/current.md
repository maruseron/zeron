# Release Plan — unassigned

| Field | Value |
| ----- | ----- |
| Status | Planning |
| Target version | unassigned |
| Release date | — |
| Release lead | — |
| Last reviewed | 2026-12-22 |

| Theme | Container completeness, evidence coherence, and quality closeout: finish the container-admissibility arc and one-shot streams, complete the bytecode-quality measurement baseline, ship contained aggregate syntax and canonical witness capture, carry the proof program from flow facts to call-site preconditions, and add minimal wall-clock time for library breadth. |

## Candidates

The slate below is the initial candidate set; further parts may be nominated as their designs advance.
Nine scoped-resources parts are `Ready` and nothing is selected yet. ZEP-0095 is close to selection
because only its compiled-mode measurement and generated matrix remain. ZEP-0248 is implemented
and `Ready`; its minimal wall-clock surface adds low-risk library breadth that unblocks later
filesystem metadata work.

| Workstream | Part | ZEP | Disposition | Depends on | Next gate | Owner |
| ---------- | ---- | --- | ----------- | ---------- | --------- | ----- |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 12 | [ZEP-0224](../zeps/ZEP-0224.md) | Candidate | Part 11 (shipped) | Implementation landed 2026-12-12; `Ready` and eligible for selection. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 17 | [ZEP-0235](../zeps/ZEP-0235.md) | Candidate | Parts 11 (shipped) and 12 (Ready) | Implementation landed 2026-12-13; `Ready` and eligible for selection. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 18 | [ZEP-0236](../zeps/ZEP-0236.md) | Candidate | Part 11 (shipped); parts 12, 14, and 17 (Ready) | Implementation landed 2026-12-16; `Ready` and eligible for selection. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 13 | [ZEP-0225](../zeps/ZEP-0225.md) | Candidate | Part 11 (shipped); parts 12 and 17 (Ready) | Implementation landed 2026-12-13; `Ready` and eligible for selection. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 14 | [ZEP-0226](../zeps/ZEP-0226.md) | Candidate | Part 11 (shipped) and parts 12–13 (Ready) | Implementation landed 2026-12-13; `Ready` and eligible for selection. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 19 | [ZEP-0237](../zeps/ZEP-0237.md) | Candidate | Part 11 (shipped) and parts 12–14 (Ready) | Implementation landed 2026-12-13; `Ready` and eligible for selection. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 20 | [ZEP-0238](../zeps/ZEP-0238.md) | Candidate | Part 11 (shipped), parts 12–15, 18, and 19 (Ready) | Implementation landed 2026-12-18; `Ready` and eligible for selection. API version consolidated to 29 with part 7. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 15 | [ZEP-0227](../zeps/ZEP-0227.md) | Candidate | Part 11 (shipped), parts 12–14, and part 18 (Ready) | Implementation landed 2026-12-16; `Ready` and eligible for selection. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 7 | [ZEP-0197](../zeps/ZEP-0197.md) | Candidate | Parts 8, 10, and 11 (shipped); parts 12–15 and 17–20 (Ready) | Implementation landed 2026-12-18; `Ready` and eligible for selection. API version consolidated to 29 with part 20. | — |
| [Bytecode quality](../workstreams/bytecode-quality/README.md) | 1 | [ZEP-0095](../zeps/ZEP-0095.md) | Candidate | — | Complete the remaining compiled-mode measurement and the generated matrix, then mark the part `Ready` for selection. | — |
| [Language ergonomics](../workstreams/language-ergonomics/README.md) | 7 | [ZEP-0229](../zeps/ZEP-0229.md) | Candidate | - | Implementation landed 2026-12-21; `Ready` and eligible for selection. Type-directed bracket literals cover products, data classes, and structurally opted-in sequences; standard-library API version 31 adds `List.of` and `Set.of`. | — |
| [Language ergonomics](../workstreams/language-ergonomics/README.md) | 8 | [ZEP-0230](../zeps/ZEP-0230.md) | Candidate | Language-ergonomics part 7 | Implementation landed 2026-12-21; `Ready` and eligible for selection. Bracket patterns cover product/data classes through canonical patterns and `Array<T>` exact-length and trailing-rest destructuring; no standard-library API change. | — |
| [Witness coherence](../workstreams/witness-coherence/README.md) | 1 | [ZEP-0231](../zeps/ZEP-0231.md) | Candidate | Coordinates with [ZEP-0203](../zeps/ZEP-0203.md) | Implementation landed 2026-12-22; `Ready` and eligible for selection. Uniform `canonical` bound obligations, owner-scoped selection with canonical prerequisites and derived closure, and standard-library adoption (`HashMap`, `HashSet`, `SortedMap`, `SortedSet`, views/builders, `HashMap.fromOperations` removal). API-index schema 33 adds per-bound canonical flags; standard-library API version 32. | — |
| [Static newtype verification](../workstreams/static-verification/README.md) | 4 | [ZEP-0141](../zeps/ZEP-0141.md) | Candidate | Parts 1 and 3 (shipped) | Implementation landed 2026-12-19; `Ready` and eligible for selection. API-index schema 31 adds public predicate encodings; standard-library API version unchanged (stage 7 deferred). | — |
| [Static newtype verification](../workstreams/static-verification/README.md) | 5 | [ZEP-0142](../zeps/ZEP-0142.md) | Candidate | Parts 1 and 3 (shipped) | Implementation landed 2026-12-20; `Ready` and eligible for selection. Resolver-internal interval and difference-bound backend with fixed defaults of 24 tracked terms and widening after 3 backedge joins; no API-index change (stage 7 deferred). | — |
| [Static newtype verification](../workstreams/static-verification/README.md) | 6 | [ZEP-0143](../zeps/ZEP-0143.md) | Candidate | Part 5 | Implementation landed 2026-12-20; `Ready` and eligible for selection. Standard-library API version 30 adds read-only `IntRange` metadata and `halfOpen`; nominal range-loop facts and hover notes are implemented (stage 7 deferred). | — |
| [Static newtype verification](../workstreams/static-verification/README.md) | 7 | [ZEP-0144](../zeps/ZEP-0144.md) | Candidate | Parts 4–6 | Implementation landed 2026-12-21; `Ready` and eligible for selection. API-index schema 32 adds per-parameter refinement encodings; standard-library API version unchanged (standard-library adoption deferred). | — |
| [Library breadth](../workstreams/library-breadth/README.md) | 9 | [ZEP-0248](../zeps/ZEP-0248.md) | Candidate | — | Implementation landed 2026-12-22; `Ready` and eligible for selection. Adds `zeron.time.Timestamp` and `WallClock`; standard-library API version 33 with no API-index schema change. | — |

## Selected scope

No parts are selected yet. Scoped-resources parts 12, 13, 14, 15, 17, 18, 19, 20, and 7 are
`Ready` and eligible for selection, static-verification parts 4, 5, 6, and 7 are `Ready`,
language-ergonomics parts 7 and 8 are `Ready`, and witness-coherence part 1 is `Ready`.
Parts 20 and 7 landed on 2026-12-18 and share the combined standard-library API version 29;
static-verification part 6 advances the standard-library API version to 30 for `IntRange` metadata
and `halfOpen`. Parameter refinements (part 7) landed on 2026-12-21 with API-index schema 32 and
no standard-library API change; aggregate literals (language-ergonomics part 7) also landed on
2026-12-21 and advance the standard-library API version to 31 for `List.of` and `Set.of`.
Aggregate patterns (language-ergonomics part 8) landed on 2026-12-21 and are `Ready` with no
standard-library or API-index change. Canonical witness capture (ZEP-0231) landed on 2026-12-22
with API-index schema 33 and standard-library API version 32, and is `Ready`. Library-breadth part
9 (ZEP-0248) landed on 2026-12-22 and is `Ready`; standard-library API version 33 adds wall-clock
time with no API-index schema change.

## Dependencies and risks

- Scoped resources parts 12–15 and 17–20 form a dependency arc over the shipped read-only
  slices. Parts 12, 17, 13, 14, 18, and 19 have landed and are `Ready`: part 12 supplied scoped
  transformations and comparison, part 17 added the affine callback mode, part 13 the mutable write
  boundary, part 14 the joins and empty origins, part 18 the `borrow` predicate and `filter` on the
  empty-origin rule and the affine fixture, and part 19 the equation, multi-parameter, and
  combinator surface.   Part 19 was split from part 14; it waits for part 14 and part 20 depends on
  it. Part 15 defines the standard-library admissibility
  surface and adopts the sum and cursor types; part 20 adopts the collection hierarchy through
  read-only views. Parts 15 and 20 are `Ready`, and the standard-library API version 29 consolidates
  their surface with part 7.
- Scoped-resources part 7 is intentionally last. Its static surface needs the multi-element reads from
  part 11 (shipped), scoped transformations from part 12 (Ready), the affine callback mode from part
  17 (Ready), the `borrow` `filter` predicate from part 18 (Ready), and standard-library adoption
  from parts 15 and 20. Its implementation landed on 2026-12-18 and the part is `Ready`; the
  container arc is complete, so part 7 is eligible for selection.
- ZEP-0095 is the accepted candidate whose part is not yet `Ready`.
  ZEP-0224, ZEP-0225, ZEP-0226, ZEP-0229, ZEP-0230, ZEP-0231, ZEP-0235, ZEP-0236, ZEP-0237, and
  ZEP-0248 are implemented and their parts are `Ready`. ZEP-0095's remaining work is measurement and the
  generated matrix, not compiler behavior; completing it closes the baseline that parts 2–5, 7, 10,
  and 11 reference. Aggregate literals, aggregate patterns, canonical witness capture, and wall-clock
  time landed on 2026-12-21 and 2026-12-22.
- ZEP-0248 is an implemented, independent library-breadth candidate and part 9 is `Ready`. It
  adds the minimal `zeron.time.Timestamp` and `WallClock` surface with runtime support and advances
  only the standard-library API version to 33; compiler semantics and the API-index schema stay
  unchanged. ZEP-0249 (filesystem metadata) depends on it if that part is later nominated.
- ZEP-0229 and ZEP-0230 are one matched pair accepted together on 2026-12-12: the pattern spelling uses
  the same shape rules as the literal spelling. Both parts are `Ready` after their 2026-12-21
  implementations, so the construction and destructuring surfaces stay consistent.
- ZEP-0231 shares the canonical selector with ZEP-0203, which remains Draft and belongs to the
  bytecode-quality workstream. The two must agree on scope-independent component selection; witness
  coherence should not introduce a second selector. ZEP-0231 was accepted on 2026-12-21 with the
  owner-scoped provider set (intrinsic, nominal, derived, `default`, class-scoped implementation
  blocks; named witnesses excluded), ZEP-0203's section 1 was aligned to the same set, and the
  implementation landed on 2026-12-22 with API-index schema 33 and standard-library API version 32.
- Static-verification parts 4–7 are a dependency chain, not four independent slices: predicate
  functions supply call-site transfer, intervals and range facts widen what the solver can prove, and
  part 7 is the capstone that turns those facts into parameter preconditions. Part 7 is `Ready`
  after the fact stores, predicate metadata, interval proofs, and range facts stabilized. The
  drafted index surface ([ZEP-0234](../zeps/ZEP-0234.md), not nominated) consumes part 7's
  obligations, so settling part 7 also unblocks that part if it is later nominated.
- No candidate currently requires a hard API-index break. The likely version pressure points are parts
  7, 15, and 20's standard-library adoption, ZEP-0144's exported parameter predicates, ZEP-0095's
  index measurements; ZEP-0231 already added API-index schema 33 with the per-bound canonical
  flag and advanced the standard-library API version to 32, and ZEP-0248 advanced the
  standard-library API version to 33 for `Timestamp` and `WallClock` with no index-schema change.
  Consolidate the remaining container and stream signature changes into one standard-library API
  version bump and review them together at scope freeze if they select. ZEP-0231's schema bump
  should be consolidated with ZEP-0232's witness-binder metadata if that follow-up is scheduled in
  the same cycle.
- The candidate list is expected to grow; re-review it at each checkpoint and drop or re-nominate
  anything that has not advanced.

## Release engineering

| Item | Status | Notes |
| ---- | ------ | ----- |
| Release notes | Not started | — |
| Version and API-index version review | In progress | Parts 15, 20, and 7 are consolidated into standard-library API version 29; static-verification part 4 adds API-index schema 31 with no standard-library API change, part 6 advances the standard-library API version to 30, static-verification part 7 advances API-index schema 32 with no standard-library API change, and language-ergonomics part 7 advances the standard-library API version to 31 for `List.of` and `Set.of`; language-ergonomics part 8 (aggregate patterns) makes no standard-library or API-index change. ZEP-0231 added a per-bound canonical flag in API-index schema 33 and advanced the standard-library API version to 32 for the adopted collection bounds and `HashMap.fromOperations` removal. ZEP-0248 advanced the standard-library API version to 33 for `Timestamp` and `WallClock` with no API-index schema change. |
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
