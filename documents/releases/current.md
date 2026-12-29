# Release Plan — 0.13.0

| Field | Value |
| ----- | ----- |
| Status | Stabilization |
| Target version | 0.13.0 |
| Release date | — |
| Release lead | Marcelo Rodríguez |
| Last reviewed | 2026-12-29 |
| Theme | Container follow-through, platform breadth, verification postconditions, and explicit type commitments |

## Candidates

The Ready candidates below are selected for the frozen scope, with dependencies satisfied. All
seventeen workstream parts (filesystem breadth, process breadth, local Java source compilation,
bytecode-quality part 1, qualified constructors, receiver-context contract variants, class-level
constructor result guarantees, the resource-management contract, return refinements, checked
immutable class declarations, the unified diagnostic record and check path, evidence-indexed type
parameters, evidence-indexed collection adoption, typed resume-token case arguments, uniform
effect handling in `match`, the Zeron-aware bytecode inspector, and the agent task evaluation
harness) are `Ready` and selected.
Model metadata and numeric-surface work are deliberately not nominated for this review.

| Workstream | Part | ZEP | Disposition | Depends on | Next gate | Owner |
| ---------- | ---- | --- | ----------- | ---------- | --------- | ----- |
| [Library breadth](../workstreams/library-breadth/README.md) | 10 | [ZEP-0249](../zeps/ZEP-0249.md) | Selected | ZEP-0248 (shipped) | Implemented 2026-12-23; workstream part is `Ready`. Release validation. | — |
| [Library breadth](../workstreams/library-breadth/README.md) | 11 | [ZEP-0250](../zeps/ZEP-0250.md) | Selected | — | Implemented 2026-12-23; workstream part is `Ready`. Release validation. | — |
| [Java interop](../workstreams/java-interop/README.md) | 2 | [ZEP-0247](../zeps/ZEP-0247.md) | Selected | — | Implemented 2026-12-23; workstream part is `Ready`. Release validation. | — |
| [Bytecode quality and optimization](../workstreams/bytecode-quality/README.md) | 1 | [ZEP-0095](../zeps/ZEP-0095.md) | Selected | — | Implemented 2026-12-24; compiled-mode measurement, generated matrix, and remaining stage 3 peepholes landed. Workstream part is `Ready`. Release validation. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 21 | [ZEP-0252](../zeps/ZEP-0252.md) | Selected | Parts 1–3, 10, and 19 (shipped) | Implemented 2026-12-24; `once` constructor qualifier, relative-origin constructor equation, constructor-reference result modes, and API-index schema 34 landed. Workstream part is `Ready`. Release validation. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 22 | [ZEP-0253](../zeps/ZEP-0253.md) | Selected | Parts 4, 10, and 18 (shipped) | Implemented 2026-12-24; receiver-context contract variants, exact-first selection, required/supported slot metadata, context-suffixed JVM names, and API-index schema 35 landed. Workstream part is `Ready`. Release validation. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 23 | [ZEP-0259](../zeps/ZEP-0259.md) | Selected | ZEP-0252 (part 21) | Implemented 2026-12-24; class-level `once`, `scoped`, and `scoped once` constructor guarantees, effective constructor checking, formatter canonicalization, and API-index schema 36 landed. Workstream part is `Ready`. Release validation. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 9 | [ZEP-0214](../zeps/ZEP-0214.md) | Selected | Parts 1–7 and 15 (shipped) | Implemented 2026-12-24; resource-management guide, standard-library coverage checklist, deferred boundaries, and acceptance validation landed. Workstream part is `Ready`. Release validation. | — |
| [Static newtype verification](../workstreams/static-verification/README.md) | 10 | [ZEP-0256](../zeps/ZEP-0256.md) | Selected | Part 7 (shipped) | Implemented 2026-12-25; `where` return refinements and postconditions, static proof and stable-term call-result facts, tooling, and API-index schema 37 landed. Workstream part is `Ready`. Release validation. | — |
| [Static newtype verification](../workstreams/static-verification/README.md) | 11 | [ZEP-0260](../zeps/ZEP-0260.md) | Selected | Part 9 (shipped) | Implemented 2026-12-25; contextual `immutable` modifier for ordinary and data classes, existing-derivation check with ZR2068 related causes, ZR2069 modifier diagnostics, tooling, and API-index schema 38 commitment flag landed. Workstream part is `Ready`. Release validation. | — |
| [Diagnostic usability](../workstreams/diagnostic-usability/README.md) | 2 | [ZEP-0241](../zeps/ZEP-0241.md) | Selected | — | Implemented 2026-12-25; unified diagnostic record with labeled related locations and explanation summaries, additive JSON fields, `zeron explain --json`, LSP `relatedInformation`, and no-artifact single-file/stdin `zeron check` landed. Workstream part is `Ready`. Release validation. | — |
| [Witness coherence](../workstreams/witness-coherence/README.md) | 2 | [ZEP-0232](../zeps/ZEP-0232.md) | Selected | Part 1 (shipped) | Implemented 2026-12-27; evidence-indexed type parameters with `T with w` binders and applications, canonical defaulting, nominal witness identity, forwarding, erasure, runtime-test rejection, and API-index schema 39 landed. Workstream part is `Ready`. Release validation. | — |
| [Witness coherence](../workstreams/witness-coherence/README.md) | 3 | [ZEP-0233](../zeps/ZEP-0233.md) | Selected | Parts 1 and 2 | Implemented 2026-12-27; indexed `HashMap`, `HashSet`, `SortedMap`, and `SortedSet` adoption, same-witness operations, canonical-default builders, existential views, and standard-library API version 35 landed. Workstream part is `Ready`. Release validation. | — |
| [Pattern matching and destructuring](../workstreams/pattern-matching/README.md) | 2 | [ZEP-0251](../zeps/ZEP-0251.md) | Selected | ZEP-0261 | Implemented 2026-12-28; `case performs` effect cases in `match`, typed resume case argument, scrutinee-only protection, abortive result cases, tail-resumptive policy cases, arm-order and dead-case diagnostics landed. Workstream part is `Ready`. Release validation. | — |
| [Pattern matching and destructuring](../workstreams/pattern-matching/README.md) | 3 | [ZEP-0261](../zeps/ZEP-0261.md) | Selected | — | Implemented 2026-12-28; typed `Cont<R, T>` case arguments, normal method-call resolution for `k.resume`, post-resolution level selection, lexical scoping, nameable `Cont<R, T>`, and consuming `resume` landed. Workstream part is `Ready`. Release validation. | — |
| [Bytecode quality and optimization](../workstreams/bytecode-quality/README.md) | 12 | [ZEP-0246](../zeps/ZEP-0246.md) | Selected | — | Implemented 2026-12-29; structural class-file inspection, generated-member classification, explicit mapping degradation, hidden counts, and deterministic text/JSON output landed. Workstream part is `Ready`. Release validation. | — |
| [Test infrastructure](../workstreams/test-infrastructure/README.md) | 3 | [ZEP-0240](../zeps/ZEP-0240.md) | Selected | - | Implemented 2026-12-29; public versioned tasks, harness-owned trusted checks, the standalone headless runner with wrapper observation and transcript replay, the version-1 result contract, committed baselines, and documentation landed. Workstream part is `Ready`. Release validation. | — |

## Selected scope

The frozen scope selects 17 `Ready` parts with satisfied dependencies:

- Library-breadth parts 10–11 (ZEP-0249 and ZEP-0250).
- Java-interop part 2 (ZEP-0247).
- Bytecode-quality parts 1 and 12 (ZEP-0095 and ZEP-0246).
- Scoped-resources parts 9 and 21–23 (ZEP-0214, ZEP-0252, ZEP-0253, and ZEP-0259).
- Static-verification parts 10–11 (ZEP-0256 and ZEP-0260).
- Diagnostic-usability part 2 (ZEP-0241).
- Witness-coherence parts 2–3 (ZEP-0232 and ZEP-0233).
- Pattern-matching parts 2–3 (ZEP-0251 and ZEP-0261).
- Test-infrastructure part 3 (ZEP-0240).

The release carries one consolidated API-index progression from schema 33 to 39: schema 34 adds
constructor `once` flags (ZEP-0252), schema 35 adds receiver-context variant metadata (ZEP-0253),
schema 36 adds class-level constructor guarantee flags (ZEP-0259), schema 37 adds optional return
refinement encodings (ZEP-0256), schema 38 adds the checked `immutable` class commitment flag
(ZEP-0260), and schema 39 adds witness-binder metadata and applied witness references (ZEP-0232).
The standard-library API progression is 33 to 35: version 34 covers filesystem and process breadth
and the receiver-context, one-shot stream, and collection/option surface changes in this cycle,
and version 35 adopts evidence-indexed collections (ZEP-0233). Older-readable schemas keep the
degradation rules recorded in the schema history.

## Dependencies and risks

- The plan is frozen for `0.13.0`; all seventeen nominated parts are selected and `Ready`.
- ZEP-0249, ZEP-0250, ZEP-0247, ZEP-0095, ZEP-0252, ZEP-0253, ZEP-0259, ZEP-0214, ZEP-0256,
  ZEP-0260, ZEP-0241, ZEP-0232, ZEP-0233, ZEP-0251, ZEP-0261, ZEP-0246, and ZEP-0240 are
  implemented and selected; their workstream parts are `Ready`, and dependency checks are
  satisfied.
- The low-risk core is ZEP-0249, ZEP-0250, ZEP-0247, ZEP-0095, ZEP-0252, ZEP-0253, ZEP-0259,
  ZEP-0214, ZEP-0256, ZEP-0260, ZEP-0241, ZEP-0251, ZEP-0261, ZEP-0246, and ZEP-0240.
  ZEP-0234 is deferred (see below).
- ZEP-0251 depends on ZEP-0261: match effect cases use the typed resume-token case argument defined
  by ZEP-0261, and ZEP-0251 accepts only tail-resumptive policy arms. ZEP-0261 implemented on
  2026-12-28, and ZEP-0251 implemented on 2026-12-28 with its workstream part `Ready`.
- ZEP-0259 is a direct class-level follow-up to ZEP-0252; its dependency on part 21 is satisfied.
  ZEP-0260, implemented on 2026-12-25, reuses ZEP-0196's
  derivation and is independent of ZEP-0259. Neither changes runtime representation, and neither
  includes standard-library adoption.
- ZEP-0232, the largest type-system item in the slate, was implemented on 2026-12-27 and its
  workstream part is `Ready`. ZEP-0233 was implemented on 2026-12-27 on top of that work, adopting
  the evidence-indexed binders in the standard collections; its workstream part is `Ready` and it
  remains a candidate for selection at scope freeze.
- Bytecode-quality part 11 (ZEP-0203) depends on ZEP-0095 and coordinates with the drafted ZEP-0200;
  it is the first alternate if a slot opens.

## Release engineering

| Item | Status | Notes |
| ---- | ------ | ----- |
| Release notes | Complete | The `0.13.0` changelog section is aligned with the frozen scope, includes the compatibility and migration summary, and covers all seventeen selected ZEPs. |
| Version and API-index version review | Complete | `pom.xml` is `0.13.0`; API-index schema 39 and standard-library API 35 match `ZeronVersions`, the schema history (schemas 34–39 recorded), and the expected packaged `v39-api-v35` library index. |
| Migration and user documentation | Complete | Compatibility notes cover resume case arguments, one-shot streams, receiver-context variants and contract cleanup, `Option`/`Result` `getOr` changes, evidence-indexed witness binders, diagnostics/check JSON, and the API-index/stdlib rebuild. Affected guides cover the selected features. |
| Packaging and smoke tests | Complete | `scripts/release.ps1` passed: 1734 Maven tests, the standard-library suite, launcher smoke tests with compiled and source standard libraries, archive entry checks, and the `zeron-0.13.0.zip` archive. The SHA-256 sidecar matches the archive (`87bac764928cc83ae83018179b87b594a8f37b4cd2537bb9a196ea13972da66b`). |
| Publication and post-release bookkeeping | Pending | Manual publication is pending because the tag-triggered Actions workflow is unavailable. Publish the staged archive and checksum, then archive this plan and mark the included parts and ZEP rows `Shipped` with `0.13.0`. |

## Dropped or deferred

- Model metadata work is deferred: annotation consumption ([ZEP-0091](../zeps/ZEP-0091.md)), field
  adapters ([ZEP-0101](../zeps/ZEP-0101.md)), and dependent model-system work
  ([ZEP-0102](../zeps/ZEP-0102.md), [ZEP-0103](../zeps/ZEP-0103.md)) are not nominated.
- Numeric-surface work is deferred: contextual construction ([ZEP-0075](../zeps/ZEP-0075.md)),
  nominal literal suffixes ([ZEP-0074](../zeps/ZEP-0074.md)), units ([ZEP-0044](../zeps/ZEP-0044.md)),
  heterogeneous operators ([ZEP-0045](../zeps/ZEP-0045.md)), and widening
  ([ZEP-0046](../zeps/ZEP-0046.md)) are not nominated.
- Exploratory and proposed concerns are not nominated: push producers
  ([ZEP-0188](../zeps/ZEP-0188.md), [ZEP-0189](../zeps/ZEP-0189.md)), higher-kinded abstractions
  ([ZEP-0192](../zeps/ZEP-0192.md)), continuation tooling ([ZEP-0172](../zeps/ZEP-0172.md),
  [ZEP-0173](../zeps/ZEP-0173.md)), the dependency/build model
  ([ZEP-0206](../zeps/ZEP-0206.md)–[ZEP-0210](../zeps/ZEP-0210.md)), and toolchain/distribution
  ([ZEP-0204](../zeps/ZEP-0204.md), [ZEP-0211](../zeps/ZEP-0211.md)–[ZEP-0215](../zeps/ZEP-0215.md),
  [ZEP-0242](../zeps/ZEP-0242.md)–[ZEP-0245](../zeps/ZEP-0245.md)).
- Other active drafts are not nominated at this review: the remaining Java interop inventory
  ([ZEP-0149](../zeps/ZEP-0149.md)), deferred type aliases ([ZEP-0201](../zeps/ZEP-0201.md)),
  bytecode-quality part 11 ([ZEP-0203](../zeps/ZEP-0203.md)), and the remaining bytecode-quality
  drafts.
- Scoped-resources part 16 ([ZEP-0234](../zeps/ZEP-0234.md), shape-stable collection indices and
  snapshot semantics) is deferred to a later cycle. Its motivation is ergonomic and proof-reuse
  value rather than a missing capability or release-blocking dependency: part 7 already shipped
  without it, existing indexing and immutable/persistent structures cover current use cases, and
  the design still has open questions spanning shape-stability conformance, variance, snapshot
  cost, and standard-library adoption. It remains a `Draft` and should be revisited when a concrete
  consumer or measured need justifies the type-system and standard-library work.

## Publishing checklist

- [x] Freeze scope with only `Ready` parts and satisfied dependencies.
- [x] Complete release notes, migration guidance, and user documentation.
- [x] Review and consolidate API-index and standard-library API version changes.
- [x] Confirm the resource-management contract in `guide/26-resource-management.md` still matches
  shipped behavior, the standard-library coverage checklist, and the deferred boundaries
  ([ZEP-0214](../zeps/ZEP-0214.md)).
- [x] Run `scripts/release.ps1` and verify packaged artifacts and checksums.
- [ ] Publish the release, archive this plan, and complete post-release bookkeeping.
