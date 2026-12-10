# Release Plan — 0.11.0

| Field | Value |
| ----- | ----- |
| Status | Planning |
| Target version | 0.11.0 (working target; no parts selected) |
| Release date | — |
| Release lead | — |
| Last reviewed | 2026-12-09 |

| Theme | Stabilization, soundness, and developer tooling. Prioritize correctness gaps in effect handling, flow-fact invalidation, mutability, and class-pattern totality; complete the accepted interactive REPL; begin a tightly bounded bytecode-quality slice; and evaluate a corrective numeric/operator slice plus lint tooling alongside the scoped-resources candidates. |

## Candidates

Candidates are not selected scope. Draft designs must be accepted, implementation completed, and
dependencies satisfied before a part can be selected for release.

| Workstream | Part | ZEP | Disposition | Depends on | Next gate | Owner |
| ---------- | ---- | --- | ----------- | ---------- | --------- | ----- |
| [Effect type safety and aliases](../workstreams/effect-type-simplification/README.md) | 1 | [ZEP-0190](../zeps/ZEP-0190.md) | Candidate | — | Implementation landed: exact effect identity, the `under` migration diagnostic, and the schema-21 index revision, covered by focused tests. Next gate is release selection at scope freeze. | — |
| [Effect type safety and aliases](../workstreams/effect-type-simplification/README.md) | 2 | [ZEP-0191](../zeps/ZEP-0191.md) | Candidate | Coordinate with part 1 | Implementation landed: closed, finite row aliases in every row position plus imports, API-index export, formatter, highlighters, and hover. Next gate is release selection at scope freeze, paired with part 1. | — |
| [Diagnostic usability](../workstreams/diagnostic-usability/README.md) | 1 | [ZEP-0193](../zeps/ZEP-0193.md) | Candidate | — | Implementation landed: structured suggestions, derived preferred state, edit validation and stale-edit dropping, terminal and LSP rendering, and the optional version-1 JSON field. Next gate is release selection at scope freeze. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 5 | [ZEP-0158](../zeps/ZEP-0158.md) | Candidate | Parts 1-3 (shipped) | Implementation landed: `TextReader.open`, `TextWriter.create`, and `HttpClient.use` block entry points, exercised by runtime and compiler tests. Next gate is release selection at scope freeze. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 6 | [ZEP-0162](../zeps/ZEP-0162.md) | Candidate | Parts 2 and 3 (shipped) | Implementation landed: targeted `ZR2041` diagnostics for scoped type arguments, instantiations, arrays, type parameters, function types, and host signatures, with the negative matrix. Next gate is release selection at scope freeze. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 8 | [ZEP-0202](../zeps/ZEP-0202.md) | Candidate | Parts 2, 3, 6, and 10 | Implementation landed: `admits scoped`/`admits once`, inner-form parsing and normalization, constructor introduction, `get`/`isEmpty` receiver views, the single-slot member boundary (`ZR2047`), unadmitted-argument diagnostics (`ZR2046`), contract marker matching, and schema-25 API-index encoding, covered by `AdmittedContainerTest`. Next gate is release selection at scope freeze. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 10 | [ZEP-0222](../zeps/ZEP-0222.md) | Candidate | Parts 2 and 3 (shipped) | Implementation landed: `once`/`borrow` declaration modifiers with canonical `scoped once` order, affinity flags on `FunctionDescriptor` and the schema-24 API index, the moved-declaration flow with branch promotion and the loop rule, sealing to `once`/`borrow` members, and contract, default, override, and extension matching, covered by `OnceValueTest`. Next gate is release selection at scope freeze. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 11 | [ZEP-0223](../zeps/ZEP-0223.md) | Candidate | Part 8 (ZEP-0202) | Implementation landed: the read-only multi-element `FrozenList` fixture, scoped-only multi-element member boundary, non-empty construction, `at`/`first`/`last` element views, `size`/`isEmpty` observations, mixed-origin construction rejection, and schema-25 API-index round trips, covered by `AdmittedContainerTest`. Next gate is release selection at scope freeze. | - |
| [Pattern matching and destructuring](../workstreams/pattern-matching/README.md) | 1 | [ZEP-0216](../zeps/ZEP-0216.md) | Candidate | — | Implementation landed: total class-pattern coverage across nested, named, applied-identity, and handler roots, direct class roots, and public patterns in member discovery, covered by `PatternTotalityTest` and the member-discovery tests. Next gate is release selection at scope freeze. | — |
| [Numeric surface](../workstreams/numeric-surface/README.md) | 6 | [ZEP-0217](../zeps/ZEP-0217.md) | Candidate | Reconciled with numeric-surface part 1; part 6 may land independently | Implementation landed: signed boundary folding before range checks, `L` boundary enforcement, `ZR1004` for out-of-range literals, nullable base-type conversion, and literal-domain diagnostics in case patterns. Next gate is release selection at scope freeze. | — |
| [Numeric surface](../workstreams/numeric-surface/README.md) | 7 | [ZEP-0218](../zeps/ZEP-0218.md) | Candidate | Numeric-surface parts 1–3 (design coordination) | Implementation landed: the suffix provider model with declared input forms, explicit sign policy, and schema-23 API-index records of origin, input, and sign, plus the standard-library and guide updates. Next gate is release selection at scope freeze. | — |
| [Operator capabilities](../workstreams/operator-capabilities/README.md) | 1 | [ZEP-0219](../zeps/ZEP-0219.md) | Candidate | — | Implementation landed: per-operator `Additive`/`Subtractive`/`Negatable`/`Multiplicative`/`Divisible` capabilities, `Numeric` and `Fractional` as aggregates, and the migration diagnostic for redeclared members. Next gate is release selection at scope freeze. | — |
| [Operator capabilities](../workstreams/operator-capabilities/README.md) | 2 | [ZEP-0220](../zeps/ZEP-0220.md) | Candidate | Operator-capabilities part 1 | Implementation landed: `Index`/`MutableIndex` with a partially applied witness search, a mutating `set` and reference-receiver witnesses, the standard indexing failure helper, and nominal adoption by `ArrayList`, `HashMap`, `SortedMap`, and `IdentityHashMap`. Next gate is release selection at scope freeze. | — |
| [Lambda inference](../workstreams/lambda-inference/README.md) | 1 | [ZEP-0228](../zeps/ZEP-0228.md) | Candidate | Operator-capabilities part 1 for the capability stage; callable stage independent | Implementation landed: per-operator capability bounds, the numeric-literal guard, `String + T` through `Display`, and callable-parameter generalization that instantiates at the use site from arguments, an expected type, or explicit type arguments. Next gate is release selection at scope freeze. | — |
| [Lint coverage and configuration](../workstreams/lint-coverage/README.md) | 1 | [ZEP-0221](../zeps/ZEP-0221.md) | Candidate | ZEP-0115 (shipped) | Implemented the registry and accepted lint inventory with manifest/CLI levels and staged conservative rule analyses. | — |
| [Static verification](../workstreams/static-verification/README.md) | 8 | [ZEP-0195](../zeps/ZEP-0195.md) | Candidate | Parts 1 and 3 (shipped) | Implementation landed: call-boundary invalidation keeps binding-value and `Length` facts, drops heap observations, and routes the exemption through the derived immutability query. Next gate is release selection at scope freeze; closure and host-boundary execution tests are still missing. | — |
| [Static verification](../workstreams/static-verification/README.md) | 9 | [ZEP-0196](../zeps/ZEP-0196.md) | Candidate | Parts 1, 3, and 8 | Implementation landed: derivation, `admits immutable`, diagnostics, pinned tri-state facts, complete field exports, the fact-semantics version, and external requirement edges in schema 22. Focused separate-compilation tests pass; next gate is release selection at scope freeze. | — |
| [Interactive REPL](../workstreams/interactive-repl/README.md) | 1 | [ZEP-0194](../zeps/ZEP-0194.md) | Candidate | - | Implementation landed: parser-backed completeness and unit spans, submission source maps with user/generated/library provenance, `:warnings user\|all\|summary\|off`, user-span suggestion rendering, JLine 4 terminal rendering, and non-interactive prompt suppression. Next gate is release selection at scope freeze. | - |
| [Interactive REPL](../workstreams/interactive-repl/README.md) | 2 | [ZEP-0194](../zeps/ZEP-0194.md) | Candidate | Part 1 | Implementation landed: synthetic session unit with persistent `fn`/type/contract declarations, semicolon-separated snippets, forward-reference activation, declaration and `let` redefinition, unified import/value/declaration providers, import replacement by simple name, kind-changing redefinition, resolution-backed dependencies, and stale-value exclusion. Next gate is release selection at scope freeze. | - |
| [Interactive REPL](../workstreams/interactive-repl/README.md) | 3 | [ZEP-0194](../zeps/ZEP-0194.md) | Candidate | Part 2 | Implementation landed: local JVM subprocess agent with versioned handshake and typed frames, stream forwarding, generation class loaders, agent-owned values, type-generation invalidation, bounded value trees, Ctrl-C interruption with forced recovery, crash invalidation, and `:reset`. Next gate is release selection at scope freeze. | - |
| [Interactive REPL](../workstreams/interactive-repl/README.md) | 4 | [ZEP-0194](../zeps/ZEP-0194.md) | Candidate | Parts 1-3 | Implementation landed: `:type`/`:t`, `:info`/`:i`, `:kind`/`:k`, `:list`, `:drop`, typed `$n` scratch results with `it`, dependency-aware scratch invalidation, typed output, and command/name/member completion. Next gate is release selection at scope freeze. | - |
| [Interactive REPL](../workstreams/interactive-repl/README.md) | 5 | [ZEP-0194](../zeps/ZEP-0194.md) | Candidate | Parts 1-4 | Implementation landed: `zeron repl --script` transcript execution with 0/1/2 statuses, `> `/`... ` prompts, exact transcript tests, and the completed REPL guide with deferred limitations. Next gate is release selection at scope freeze. | - |
| [Bytecode quality](../workstreams/bytecode-quality/README.md) | 1 | [ZEP-0095](../zeps/ZEP-0095.md) | Candidate | — | Implemented: the committed corpus and source-mode baseline harness with link-only verification and determinism, `static final` constant top-level fields without per-read initialization checks, the array bounds-check peephole, string-concatenation flattening, and compound string concatenation. Remaining: compiled-mode measurement, the generated matrix, redundant casts/null checks, typed extractor carriers, and statically known `using`. The direct derived equality/hashing stage moved to part 11 (ZEP-0203, Draft), which is not nominated. | — |
| [Bytecode quality](../workstreams/bytecode-quality/README.md) | 6 | [ZEP-0183](../zeps/ZEP-0183.md) | Candidate | Part 1; coordinate with part 5 | Implementation landed: the label, restart, selected-pattern, and fallback rules, the measured gate, and the 2026-12-08 criterion revision. `auto` now selects the direct form for eligible unguarded matches, the restart form stays forced-only, and the corpus baseline is unaffected. Next gate is release selection at scope freeze. | — |
| [Bytecode quality](../workstreams/bytecode-quality/README.md) | 8 | [ZEP-0198](../zeps/ZEP-0198.md) | Candidate | Part 1; coordinate with part 9 | Implementation landed: canonical `void` result lowering across declarations, statements, contracts, lambdas, shapes, adapters, host bindings, and schema-26 libraries. All nine stages are implemented; focused rank-2, callback, iterable, extension, and collection-indexing tests pass. Next gate is release selection at scope freeze. | — |
| [Bytecode quality](../workstreams/bytecode-quality/README.md) | 9 | [ZEP-0199](../zeps/ZEP-0199.md) | Candidate | Part 1; coordinate with parts 4, 5, and 8 | Implementation landed: owning-unit lambda placement, one canonical adapter set per build, demand-driven `Object` shapes with the index bridge flag, and `Lambda$V3$` shape names with build-wide and provider-index collision checks. The recorded shape name and the bridge flag share schema 27 with part 8's canonical `void` result. Next gate is release selection at scope freeze. | — |

## Selected scope

No parts are selected. Selection will happen only after the release scope is reviewed against
readiness, dependencies, and the stabilization goal.

## Explicit exclusions

- Model metadata work.
- Push-producer exploration (ZEP-0188 and ZEP-0189). The one-shot stream part (scoped-resources
  part 7, ZEP-0197) is **not** nominated: its static surface needs the multi-element and
  transformation slices 11-12 (ZEP-0223 and ZEP-0224) plus standard-library adoption (part 15,
  ZEP-0227), so it belongs to the release plan that carries those slices.
- Scoped-resources parts 12-15 (ZEP-0224, ZEP-0225, ZEP-0226, and ZEP-0227) are not nominated. Part 12
  is the first candidate for the next plan after part 11 lands; parts 13-15 are later follow-ups.
- Numeric-surface parts 1–5 are not nominated; only corrective part 6 (ZEP-0217) and provider part 7
  (ZEP-0218) are candidates.
- Bytecode-quality part 2 (ZEP-0096), parts 3–5 (ZEP-0180–0182), part 7 (ZEP-0187), part 10
  (ZEP-0200), and part 11 (ZEP-0203) are not nominated. Primitive specialization and the
  witness/bootstrap tracks are larger representation changes; ZEP-0187 remains exploratory, and
  ZEP-0200 and ZEP-0203 depend on the witness-interface and specialization paths.
- Static-verification proposals beyond ZEP-0195 and ZEP-0196 unless the scope is deliberately
  revisited.

## Dependencies and risks

- ZEP-0190 is a source and compiled-library compatibility change. Its migration and API-index
  behavior are decided and implemented: reject schema 12–21, keep only the new schema plus the
  pre-`under` legacy version already supported by the reader, and remove `underEffects` from the new
  schema. Both parts are implemented, and the standard-library API advanced to 25; the API-index
  schema is now 22 because ZEP-0196 added field and fact metadata. The remaining gate for both is
  release selection.
  ZEP-0191 is implemented with closed, finite rows only; general transparent aliases, aliases as
  bare effect-row type arguments, and parameterized or open aliases are out of scope for this
  release.
- ZEP-0193 adds tooling without changing language semantics or diagnostic identity. The additive
  schema behavior is settled: version 1 gains an optional `suggestions` array, pinned by a golden
  fixture. Implementation must not mark every action preferred, must drop stale or invalid edits
  instead of throwing, and must keep cross-file edits out of the first slice.
- Static-verification part 8 is accepted as defense in depth: shipped facts are already over stable
  scalar observations, so the implementation must add conservative call invalidation and the
  intrinsic-carrier eligibility seed without changing current program behavior. Part 9 then
  generalizes eligibility with derived deep immutability; part 8 does not block on it.
- Scoped-resources parts 5 and 6 are implemented; their next gate is selection. Parts 8, 10, and 11
  are candidates. Part 10 (ZEP-0222) is implemented and supplies the attribute-level `once` slice; part 8
  (ZEP-0202) is implemented and supplies the read-only single-slot type-level slice with schema 25;
  part 11 (ZEP-0223) is implemented and extends it to read-only multi-element access on the
  `FrozenList` fixture. Version-1 `once` is a binding mode with a
  uniform moved-declaration set and the runtime lifecycle as the backstop, not object-level uniqueness
  or exactly-once consumption. Part 5's entry points (`TextReader.open`, `TextWriter.create`,
  `HttpClient.use`) are per-type APIs and reuse the cycle's standard-library API version 25. Part 6
  adds targeted `ZR2041` diagnostics and a negative matrix, with no runtime descriptor or index change.
  Parts 12-15 (ZEP-0224-ZEP-0227) are later follow-ups and are not nominated; part 12 is the first
  candidate for the next plan. ZEP-0197 (part 7) is not nominated because its static surface depends
  on parts 11, 12, and 15; its runtime lifecycle and terminal-closing semantics remain independently
  designable, but the full part waits for the container arc and adoption.
- Pattern-matching part 1 (ZEP-0216) is the release-blocking class-pattern totality fix and also
  completes direct class roots and the public member-discovery surface. Numeric-surface part 6
  (ZEP-0217) repairs shipped literal behavior and is accepted: its nullable conversion unwraps to the
  non-null base type, and general propagation remains part 1. Part 7 (ZEP-0218) is accepted: its
  suffix-provider implementation should land before parts 1–3 depend on it; compiled libraries can
  move directly to the new index schema and be rebuilt together. Operator-capabilities parts 1
  and 2 (ZEP-0219 and ZEP-0220) share the capability-per-symbol mechanism and were accepted together
  on 2026-12-06; part 2 depends on part 1. Lambda inference part 1 (ZEP-0228) consumes the capability
  table and is accepted alongside it; its callable-parameter stage is independent. Lint coverage
  (ZEP-0221) is accepted tooling only, reuses the existing warning channel, and does not change
  program meaning. Scoped-resources parts 8, 10, and 11, pattern-matching part 1, numeric-surface
  parts 6 and 7, operator-capabilities parts 1 and 2, and lambda-inference part 1 are accepted; the
  rest are Draft and none is Ready. The next gate for each is implementation where accepted,
  otherwise design acceptance.
- The entire REPL is a five-part, sequential workstream. Completing it alongside the soundness work
  and bytecode quality may make this broader than a stabilization-heavy release. Reassess at scope
  freeze rather than treating this candidate slate as a commitment.
- ZEP-0095 is accepted and covers the non-ABI quality baseline and local cleanup. The committed
  source-mode baseline now enforces per-fixture non-regression and links every emitted class;
  compiled-mode measurement, the generated matrix, and target-specific `javap` assertions are still
  to come, and aggregate totals, allocation, and startup remain advisory. Derived equality/hashing
  keeps the current helper descriptors, so no index-schema or API-version bump is required.
  Top-level pruning is limited to compile-time constants and proven effect-free initializers, and
  array indexing promises an `IndexOutOfBoundsException` subtype. Stage 4 moved to ZEP-0203, which
  defines canonical component selection and the shared evidence plan; it is Draft and not
  nominated. ZEP-0198–ZEP-0200 own the `Unit`, shape/adapter, and direct-evidence work split from
  the original proposal.
- ZEP-0198 is implemented and Ready. Exact non-nullable `Unit` results become JVM `void`, with local
  `Unit.INSTANCE` materialization only at erased or host positions. The ABI is not use-dependent, so
  a caller that needs a material value always materializes it locally. The new index schema is a hard
  break for schemas 12–20; schema 9 remains readable as the old reference-returning ABI per artifact.
  If parts 8 and 9 are selected for 0.11.0, coordinate their schema change with the current schema
  22 and the standard-library API 25; further bumps are independent. Validation is structural (`V`
  descriptors, no statement `pop`, materialization
  only at erased or host sites) plus the ZEP-0095 per-fixture non-regression gate.
- Parts 8 and 9 remain candidates together because part 8's canonical `void` shape result and part
  9's placement, naming, and adapter rules touch the same shape ABI. ZEP-0199 is accepted: lambda
  bodies, method references, and template factories move to the declaring owner; `Object` shapes are
  demand-driven and the index records the bridge flag; adapters are canonical per build and emitted
  once; shape names use a 16-hex prefix with build-wide and index collision checks; the emitted name
  is indexed; and the change is a hard rebuild with no dual names. The remaining gate is
  implementation, one coordinated version bump, and measured non-regression. Part 10 remains out
  because its witness and specialization prerequisites would broaden the release. Parts 8 and 9 are
  candidates, not commitments; reconsider them against the release's versioning and stabilization
  budget at scope freeze.
- ZEP-0183 is implemented and part 6 is Ready. The bootstrapped match path runs behind a measured
  gate: a bounded per-fixture host growth (340 bytes per class), no aggregate corpus regression, and
  recorded hidden-class and linkage cost within the chosen threshold. The restart-form emitter, the
  direct no-restart form, and the `[build].match-dispatch` policy are implemented. The gate was run on
  2026-12-08 on both axes: a call site adds a fixed bootstrap constant-pool block per class
  (~343 bytes) plus ~10 bytes per label, against a direct form with 155 → 110 elements, 33 → 16
  branches, frames within one of the chain, and parity throughput. The size criterion was revised
  from "smaller or neutral host class" to a bounded 340-byte net increase per class, the gate passes
  on those terms, and `auto` now lowers eligible unguarded matches to the direct form; the chain
  remains the fallback. The restart form is 1.35–1.52× slower and stays behind
  `match-dispatch = "type-switch"`; first-call linkage costs ~2.5–3.5 ms more and each linked site
  adds one hidden class. The corpus baseline is unaffected, and the part is Ready pending release
  selection. Threshold tuning cannot change the size outcome because the cost does not depend on a
  label-count boundary. Ahead-of-time or native targets use the chain through the compiler target
  profile.
- Do not nominate model metadata or push-producer exploration (ZEP-0188 and ZEP-0189) for this
  release; numeric surface is limited to the corrective candidates ZEP-0217 and ZEP-0218.
- The expanded candidate slate is broader than the original stabilization theme. Treat these rows as
  nominations only, reassess the release budget at scope freeze, and do not select Draft parts.

## Release engineering

| Item | Status | Notes |
| ---- | ------ | ----- |
| Release notes | Pending | Write after selected scope is frozen. |
| Version and API-index version review | Pending | Confirm the schema 22 and standard-library API 25 changes selected for the release, and bump again only if a selected part adds another format change. |
| Migration and user documentation | Pending | Identify compatibility changes and update the affected guides after scope freeze. |
| Packaging and smoke tests | Pending | Run the standard release workflow after implementation and scope freeze. |
| Publication and post-release bookkeeping | Pending | Complete after publication. |

## Dropped or deferred

- No parts are dropped. Scoped-resources part 7 (ZEP-0197) was removed from the candidate list on
  2026-12-06: its static surface depends on parts 11, 12, and 15, so it moves to the release plan that
  carries those slices. Its runtime one-shot lifecycle remains designable independently.
- Scoped-resources parts 12-15 (ZEP-0224-ZEP-0227) are future parts with no nomination. Part 12 is the
  first candidate for the next plan once part 11 lands.
- Other explicit exclusions above have not been nominated as candidates.

## Publishing checklist

- [ ] Freeze scope with only `Ready` parts and satisfied dependencies.
- [ ] Complete release notes, migration guidance, and user documentation.
- [ ] Review and consolidate API-index and standard-library API version changes.
- [ ] Run `scripts/release.ps1` and verify packaged artifacts and checksums.
- [ ] Publish the release, archive this plan, and complete post-release bookkeeping.
