# Release Plan — 0.14.0

| Field | Value |
| ----- | ----- |
| Status | Planning |
| Target version | 0.14.0 |
| Release date | — |
| Release lead | Marcelo Rodríguez |
| Last reviewed | 2027-01-01 |
| Theme | Failure forms, closed hierarchies, value semantics, and runtime follow-through |

## Candidates

No candidate is `Ready` yet; all seventeen have `Candidate` dispositions and none is selected.
Model metadata, numeric-surface, exploratory concerns, and scoped-resources part 16 remain
deferred.

| Workstream | Part | ZEP | Disposition | Depends on | Next gate | Owner |
| ---------- | ---- | --- | ----------- | ---------- | --------- | ----- |
| [Failure forms and generic handlers](../workstreams/failure-forms/README.md) | 1 | [ZEP-0263](../zeps/ZEP-0263.md) | Candidate | - | Design accepted; implement generic handler declarations, factories, reified exact-identity selectors and row dispatch, directional row inference, and compiled-library metadata; declare `Ready`. | - |
| [Failure forms and generic handlers](../workstreams/failure-forms/README.md) | 2 | [ZEP-0264](../zeps/ZEP-0264.md) | Candidate | Part 1 (ZEP-0263) | Accept the design, including generalized `A ~> B {H}` handler types and deep `Cont<R, B>` continuation typing; implement the failure-form policy, reifying handlers, preferred `toResult` handler, and fallback viability gate; declare `Ready`. | — |
| [Failure forms and generic handlers](../workstreams/failure-forms/README.md) | 3 | [ZEP-0265](../zeps/ZEP-0265.md) | Candidate | Part 2 (ZEP-0264) | Accept the design; migrate the standard-library failure-form inventory to effectful cores and retained passive `Result` boundaries; declare `Ready`. | — |
| [Failure forms and generic handlers](../workstreams/failure-forms/README.md) | 4 | [ZEP-0266](../zeps/ZEP-0266.md) | Candidate | Part 3 (ZEP-0265) | Accept the design; remove `./>`, `.?>` and `.>>` while retaining `.>` and `do` notation; update grammar, tooling, and guides; declare `Ready`. | — |
| [Failure forms and generic handlers](../workstreams/failure-forms/README.md) | 5 | [ZEP-0262](../zeps/ZEP-0262.md) | Candidate | — | Accept the design; add `zeron.runtime.Panic`, migrate runtime helpers and compiler backstops, and update tests and guides; declare `Ready`. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 24 | [ZEP-0267](../zeps/ZEP-0267.md) | Candidate | Parts 22 and 23 (shipped) | Accept the design; implement result-context variants for receiverless contract and class operations, including affine `Applicative`/`Monad` support; declare `Ready`. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 25 | [ZEP-0273](../zeps/ZEP-0273.md) | Candidate | Part 22 (shipped); part 24 optional | Accept the design; implement grouped shared default bodies with per-variant elaboration, dependencies, and metadata; declare `Ready`. | — |
| [Pattern matching and destructuring](../workstreams/pattern-matching/README.md) | 4 | [ZEP-0268](../zeps/ZEP-0268.md) | Candidate | — | Accept the design; implement intermediate sum types, hierarchical constructors, and subtree match coverage; declare `Ready`. | — |
| [Pattern matching and destructuring](../workstreams/pattern-matching/README.md) | 5 | [ZEP-0269](../zeps/ZEP-0269.md) | Candidate | — | Accept the design; implement sealed child contracts, reciprocal refinement, transitive conformance, and hierarchical coverage; declare `Ready`. | — |
| [Value semantics and representation](../workstreams/value-semantics/README.md) | 1 | [ZEP-0270](../zeps/ZEP-0270.md) | Candidate | — | Accept the design; implement identity-free value semantics, value-kind metadata, and identity-erasure rules on JDK 25; declare `Ready`. | — |
| [Value semantics and representation](../workstreams/value-semantics/README.md) | 2 | [ZEP-0271](../zeps/ZEP-0271.md) | Candidate | Part 1 (ZEP-0270) | Accept the design; implement contextual `value class` declarations, derivation, sealed-hierarchy support, and API-index metadata; declare `Ready`. | — |
| [Effect type safety and aliases](../workstreams/effect-type-simplification/README.md) | 4 | [ZEP-0099](../zeps/ZEP-0099.md) | Candidate | — | Accept the design; implement row-polymorphic derived witnesses, inclusion matching, and compiled-library export; declare `Ready`. | — |
| [Effect type safety and aliases](../workstreams/effect-type-simplification/README.md) | 6 | [ZEP-0178](../zeps/ZEP-0178.md) | Candidate | - | Accept the design; implement unique protected-application inference and generic propagation (handler-parameter case selection is owned by ZEP-0263); declare `Ready`. | - |
| [Bytecode quality and optimization](../workstreams/bytecode-quality/README.md) | 11 | [ZEP-0203](../zeps/ZEP-0203.md) | Candidate | Part 1 (shipped); coordinates with part 10 | Accept the design; implement canonical component witness selection, the shared component evidence plan, and fallback metadata; declare `Ready`. | — |
| [Diagnostic usability](../workstreams/diagnostic-usability/README.md) | 3 | [ZEP-0258](../zeps/ZEP-0258.md) | Candidate | Part 2 (shipped) | Accept the design; adopt the migration model and land its first concrete pilot (an anonymous-witness correction under a future ZEP-0114 revision, currently low priority); declare `Ready`. | — |
| [Language ergonomics](../workstreams/language-ergonomics/README.md) | 10 | [ZEP-0145](../zeps/ZEP-0145.md) | Candidate | — | Accept the design; settle the open questions (annotation keys, qualified property getters, in-namespace blocks, `mut` alternative); implement unified namespace and extension members, block sugar, qualified calls, and tooling; declare `Ready`. | — |
| [Language ergonomics](../workstreams/language-ergonomics/README.md) | 12 | [ZEP-0255](../zeps/ZEP-0255.md) | Candidate | Part 10 (ZEP-0145) for the extension portion; contract/HKT core independent | Accept the design; settle the core-versus-extension split, pipe-stage interaction, and open questions; implement provider-qualified invocation for contracts, HKT operations, and extensions; declare `Ready`. | — |

## Selected scope

No parts are selected. Every candidate must be `Ready` with satisfied dependencies before scope
freeze.

## Dependencies and risks

- No candidate is `Ready` today; this plan is `Planning` and records nominations only. All seventeen
  candidates are `Draft` workstream parts.
- The failure-form arc is ordered: ZEP-0264 depends on ZEP-0263, ZEP-0265 on ZEP-0264, and
  ZEP-0266 on ZEP-0265. ZEP-0263 owns single-effect and row-parameter handler-case selection; it
  neither depends on ZEP-0178 (which retains omitted applied-argument inference and propagation) nor
  on ZEP-0099.
- ZEP-0262 is independent of the failure-form arc. It unifies the runtime carrier for
  Zeron-originated panics without changing effect rows, `Result`, host pass-through, or cleanup
  semantics.
- ZEP-0267 builds on shipped receiver-context and class/constructor guarantee work. ZEP-0273 depends
  on shipped part 22 and optionally uses ZEP-0267's receiverless result variants.
- ZEP-0268 and ZEP-0269 are independent closed-hierarchy proposals that share the hierarchical
  coverage model. ZEP-0270 supplies identity-free value semantics for those hierarchies; ZEP-0271
  depends on it.
- ZEP-0203 depends on shipped ZEP-0095 and coordinates with ZEP-0200. ZEP-0258 defines migration
  diagnostic contracts only; each concrete migration still needs its own proposal. Its first
  intended pilot is an anonymous-witness correction under a future revision of ZEP-0114, which is
  low priority; the model remains design-only until that migration is proposed.
- ZEP-0255 depends on ZEP-0145 for extension members and qualified extension calls. Its contract,
  HKT, nominal-reference, alias, and precedence core is independent of ZEP-0145 and should be split
  or deferred rather than held back if ZEP-0145 slips. ZEP-0255 must reconcile with shipped
  ZEP-0186 pipe stages and ZEP-0100 callable references, and coordinates with ZEP-0267 and ZEP-0273
  on contract operation identity.

## Release engineering

| Item | Status | Notes |
| ---- | ------ | ----- |
| Release notes | Not started | — |
| Version and API-index version review | Not started | — |
| Migration and user documentation | Not started | — |
| Packaging and smoke tests | Not started | — |

## Dropped or deferred

- Model metadata work is deferred: annotation consumption ([ZEP-0091](../zeps/ZEP-0091.md)), field
  adapters ([ZEP-0101](../zeps/ZEP-0101.md)), and dependent model-system work
  ([ZEP-0102](../zeps/ZEP-0102.md), [ZEP-0103](../zeps/ZEP-0103.md)) are not nominated.
- Numeric-surface work is deferred: contextual construction ([ZEP-0075](../zeps/ZEP-0075.md)),
  nominal literal suffixes ([ZEP-0074](../zeps/ZEP-0074.md)), units ([ZEP-0044](../zeps/ZEP-0044.md)),
  heterogeneous operators ([ZEP-0045](../zeps/ZEP-0045.md)), and widening
  ([ZEP-0046](../zeps/ZEP-0046.md)) are not nominated.
- Scoped-resources part 16 ([ZEP-0234](../zeps/ZEP-0234.md), shape-stable collection indices and
  snapshot semantics) remains deferred; the design still has open shape-stability, variance,
  snapshot-cost, and adoption questions.
- Value-semantics part 3 ([ZEP-0272](../zeps/ZEP-0272.md), JDK 28 value-class backend migration) is
  deferred and must not be nominated until the required JDK value-class features are final and
  usable.
- Exploratory and remaining proposed concerns are not nominated: push producers
  ([ZEP-0188](../zeps/ZEP-0188.md), [ZEP-0189](../zeps/ZEP-0189.md)), higher-kinded abstractions
  ([ZEP-0192](../zeps/ZEP-0192.md)), continuation tooling ([ZEP-0172](../zeps/ZEP-0172.md),
  [ZEP-0173](../zeps/ZEP-0173.md)), the dependency/build model
  ([ZEP-0206](../zeps/ZEP-0206.md)–[ZEP-0210](../zeps/ZEP-0210.md)), and toolchain/distribution
  ([ZEP-0204](../zeps/ZEP-0204.md), [ZEP-0211](../zeps/ZEP-0211.md)–[ZEP-0215](../zeps/ZEP-0215.md),
  [ZEP-0242](../zeps/ZEP-0242.md)–[ZEP-0245](../zeps/ZEP-0245.md), [ZEP-0159](../zeps/ZEP-0159.md),
  [ZEP-0205](../zeps/ZEP-0205.md)).
- Other active drafts are not nominated at this review: the remaining Java interop inventory
  ([ZEP-0149](../zeps/ZEP-0149.md)), deferred type aliases ([ZEP-0201](../zeps/ZEP-0201.md)),
  canonical effect payloads ([ZEP-0177](../zeps/ZEP-0177.md)), the remaining bytecode-quality
  drafts ([ZEP-0096](../zeps/ZEP-0096.md), [ZEP-0180](../zeps/ZEP-0180.md),
  [ZEP-0181](../zeps/ZEP-0181.md), [ZEP-0182](../zeps/ZEP-0182.md),
  [ZEP-0187](../zeps/ZEP-0187.md), [ZEP-0200](../zeps/ZEP-0200.md)), and the remaining
  language-ergonomics drafts ([ZEP-0089](../zeps/ZEP-0089.md), [ZEP-0239](../zeps/ZEP-0239.md)).

## Publishing checklist

- [ ] Freeze scope with only `Ready` parts and satisfied dependencies.
- [ ] Complete release notes, migration guidance, and user documentation.
- [ ] Review and consolidate API-index and standard-library API version changes.
- [ ] Run `scripts/release.ps1` and verify packaged artifacts and checksums.
- [ ] Publish the release, archive this plan, and complete post-release bookkeeping.
