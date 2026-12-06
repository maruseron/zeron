# Release Plan — 0.11.0

| Field | Value |
| ----- | ----- |
| Status | Planning |
| Target version | 0.11.0 (working target; no parts selected) |
| Release date | — |
| Release lead | — |
| Last reviewed | 2026-12-05 |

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
| [Scoped resources](../workstreams/scoped-resources/README.md) | 7 | [ZEP-0197](../zeps/ZEP-0197.md) | Candidate | Parts 8 (ZEP-0202) and 10 (ZEP-0222); one-shot design accepted | Accept the one-shot model and terminal-closing design, then adopt `once` terminal/operator methods and the scoped `Stream.close`/cursor surface after parts 10 and 8. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 8 | [ZEP-0202](../zeps/ZEP-0202.md) | Candidate | Parts 2, 3, and 6 (shipped); part 10 | Accept the shared `scoped`/`once` type-level design and implement normalization, admissibility, variance, joins, and API-index encoding. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 10 | [ZEP-0222](../zeps/ZEP-0222.md) | Candidate | Parts 2 and 3 (shipped) | Accept the attribute-level `once` design, implement the moved-bit checker and consuming/`borrow` methods, then adopt on `Stream`. | — |
| [Pattern matching and destructuring](../workstreams/pattern-matching/README.md) | 1 | [ZEP-0216](../zeps/ZEP-0216.md) | Candidate | — | Accept the stabilization design and land the class-pattern totality fix, direct class roots, and public member-discovery surface. | — |
| [Numeric surface](../workstreams/numeric-surface/README.md) | 6 | [ZEP-0217](../zeps/ZEP-0217.md) | Candidate | Numeric-surface part 1 (reconciliation only; part 6 may land independently) | Reconcile the nullable contextual conversion with the literal-construction model, then implement the crash, signed-boundary, and literal-pattern range fixes. | — |
| [Numeric surface](../workstreams/numeric-surface/README.md) | 7 | [ZEP-0218](../zeps/ZEP-0218.md) | Candidate | Numeric-surface parts 1–3 (design coordination) | Accept the suffix provider model and land it before the literal-construction parts depend on it. | — |
| [Operator capabilities](../workstreams/operator-capabilities/README.md) | 1 | [ZEP-0219](../zeps/ZEP-0219.md) | Candidate | — | Accept the capability-per-symbol design and migrate the shipped `Numeric`/`Fractional` mapping. | — |
| [Operator capabilities](../workstreams/operator-capabilities/README.md) | 2 | [ZEP-0220](../zeps/ZEP-0220.md) | Candidate | Operator-capabilities part 1 | Accept the `Index`/`MutableIndex` design after part 1 and land it in tandem with ZEP-0219. | — |
| [Lint coverage and configuration](../workstreams/lint-coverage/README.md) | 1 | [ZEP-0221](../zeps/ZEP-0221.md) | Candidate | ZEP-0115 (shipped) | Accept the registry and configuration design, migrate the existing warnings, then stage the rule inventory. | — |
| [Static verification](../workstreams/static-verification/README.md) | 8 | [ZEP-0195](../zeps/ZEP-0195.md) | Candidate | Parts 1 and 3 (shipped) | Implementation landed: call-boundary invalidation keeps binding-value and `Length` facts, drops heap observations, and routes the exemption through the derived immutability query. Next gate is release selection at scope freeze; closure and host-boundary execution tests are still missing. | — |
| [Static verification](../workstreams/static-verification/README.md) | 9 | [ZEP-0196](../zeps/ZEP-0196.md) | Candidate | Parts 1, 3, and 8 | Implementation landed: derivation, `admits immutable`, diagnostics, pinned tri-state facts, complete field exports, the fact-semantics version, and external requirement edges in schema 22. Focused separate-compilation tests pass; next gate is release selection at scope freeze. | — |
| [Interactive REPL](../workstreams/interactive-repl/README.md) | 1 | [ZEP-0194](../zeps/ZEP-0194.md) | Candidate | - | Implementation landed: parser-backed completeness and unit spans, submission source maps with user/generated/library provenance, `:warnings user\|all\|summary\|off`, user-span suggestion rendering, JLine 4 terminal rendering, and non-interactive prompt suppression. Next gate is release selection at scope freeze. | - |
| [Interactive REPL](../workstreams/interactive-repl/README.md) | 2 | [ZEP-0194](../zeps/ZEP-0194.md) | Candidate | Part 1 | Implementation landed: synthetic session unit with persistent `fn`/type/contract declarations, semicolon-separated snippets, forward-reference activation, declaration and `let` redefinition, unified import/value/declaration providers, import replacement by simple name, kind-changing redefinition, resolution-backed dependencies, and stale-value exclusion. Next gate is release selection at scope freeze. | - |
| [Interactive REPL](../workstreams/interactive-repl/README.md) | 3 | [ZEP-0194](../zeps/ZEP-0194.md) | Candidate | Part 2 | Implementation landed: local JVM subprocess agent with versioned handshake and typed frames, stream forwarding, generation class loaders, agent-owned values, type-generation invalidation, bounded value trees, Ctrl-C interruption with forced recovery, crash invalidation, and `:reset`. Next gate is release selection at scope freeze. | - |
| [Interactive REPL](../workstreams/interactive-repl/README.md) | 4 | [ZEP-0194](../zeps/ZEP-0194.md) | Candidate | Parts 1-3 | Implementation landed: `:type`/`:t`, `:info`/`:i`, `:kind`/`:k`, `:list`, `:drop`, typed `$n` scratch results with `it`, dependency-aware scratch invalidation, typed output, and command/name/member completion. Next gate is release selection at scope freeze. | - |
| [Interactive REPL](../workstreams/interactive-repl/README.md) | 5 | [ZEP-0194](../zeps/ZEP-0194.md) | Candidate | Parts 1-4 | Complete documentation, `--script` execution, and transcript validation for the full REPL. | - |
| [Bytecode quality](../workstreams/bytecode-quality/README.md) | 1 | [ZEP-0095](../zeps/ZEP-0095.md) | Candidate | — | Implemented: the committed corpus and source-mode baseline harness with link-only verification and determinism, `static final` constant top-level fields without per-read initialization checks, the array bounds-check peephole, string-concatenation flattening, and compound string concatenation. Remaining: compiled-mode measurement, the generated matrix, redundant casts/null checks, typed extractor carriers, and statically known `using`. The direct derived equality/hashing stage moved to part 11 (ZEP-0203, Draft), which is not nominated. | — |
| [Bytecode quality](../workstreams/bytecode-quality/README.md) | 6 | [ZEP-0183](../zeps/ZEP-0183.md) | Candidate | Part 1; coordinate with part 5 | Implement the accepted label, restart, selected-pattern, target-profile, and fallback rules; keep the chain as default while measuring match size, linkage/startup cost, and throughput, and enable only if the corpus gate passes. | — |
| [Bytecode quality](../workstreams/bytecode-quality/README.md) | 8 | [ZEP-0198](../zeps/ZEP-0198.md) | Candidate | Part 1; coordinate with part 9 | Implement canonical `void` results and one shape per key, the schema-9 reference ABI mode, and cross-library validation; share one schema/API bump with the other accepted changes if this part is selected for the cycle. | — |
| [Bytecode quality](../workstreams/bytecode-quality/README.md) | 9 | [ZEP-0199](../zeps/ZEP-0199.md) | Candidate | Part 1; coordinate with parts 4, 5, and 8 | Implement owning-unit lambda placement, demand-driven `Object` shapes with the index bridge flag, one canonical adapter set per build, and 16-hex shape names with collision checks; coordinate the canonical `void` result and shared index bump with part 8, then measure class count, bytes, bridges, and adapter reuse. | — |

## Selected scope

No parts are selected. Selection will happen only after the release scope is reviewed against
readiness, dependencies, and the stabilization goal.

## Explicit exclusions

- Model metadata work.
- Push-producer exploration (ZEP-0188 and ZEP-0189). The one-shot stream part is nominated
  separately as scoped-resources part 7 (ZEP-0197).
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
- Scoped-resources parts 5 and 6 are implemented; their next gate is selection. Parts 7, 8, and 10
  are now candidates. Part 10 (ZEP-0222) supplies the attribute-level `once` slice; part 8
  (ZEP-0202) completes `scoped` and `once` type-level admissibility in place; part 7 (ZEP-0197)
  covers the one-shot `Stream` surface after parts 10 and 8. Version-1 `once` is binding-level affinity
  with the runtime lifecycle as the backstop, not object-level uniqueness or exactly-once
  consumption. Part 5's entry points (`TextReader.open`, `TextWriter.create`, `HttpClient.use`) are
  per-type APIs and reuse the cycle's standard-library API version 25. Part 6 adds targeted `ZR2041`
  diagnostics and a negative matrix, with no runtime descriptor or index change. ZEP-0197's one-shot
  and terminal-closing runtime semantics land independently, but its static surface adopts `once`
  from part 10 and the scoped close/cursor surface from part 8.
- Pattern-matching part 1 (ZEP-0216) is the release-blocking class-pattern totality fix and also
  completes direct class roots and the public member-discovery surface. Numeric-surface part 6
  (ZEP-0217) repairs shipped literal behavior and must reconcile its nullable contextual conversion
  with the part 1 construction model; part 7 (ZEP-0218) defines the suffix provider foundation and
  should land before parts 1–3 depend on it. Operator-capabilities parts 1 and 2 (ZEP-0219 and
  ZEP-0220) share the capability-per-symbol mechanism and should be reviewed together; part 2
  depends on part 1. Lint coverage (ZEP-0221) is tooling only, reuses the existing warning channel,
  and does not change program meaning. All are Draft and none is Ready; the next gate for each is
  design acceptance and implementation.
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
- ZEP-0198 is accepted. Exact non-nullable `Unit` results become JVM `void`, with local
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
- ZEP-0183 is accepted but part 6 is not Ready. Its bootstrapped match path stays behind a measured
  gate: per-fixture host-size non-regression, no aggregate corpus regression, and recorded
  hidden-class and linkage cost within the chosen threshold. The initial threshold is conservative
  (four distinct labels or six total labels), the direct form follows the restart form, and
  ahead-of-time or native targets use the chain through the compiler target profile. The restart-form
  emitter and the `[build].match-dispatch` policy are implemented; `auto` still resolves to the chain
  until the gate passes. If the gate fails, the feature remains opt-in or the part stays not Ready.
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

- No parts are dropped. Scoped-resources part 7 ([ZEP-0197](../zeps/ZEP-0197.md)) was previously
  deferred here; it is now nominated as a candidate as of 2026-12-05.
- Other explicit exclusions above have not been nominated as candidates.

## Publishing checklist

- [ ] Freeze scope with only `Ready` parts and satisfied dependencies.
- [ ] Complete release notes, migration guidance, and user documentation.
- [ ] Review and consolidate API-index and standard-library API version changes.
- [ ] Run `scripts/release.ps1` and verify packaged artifacts and checksums.
- [ ] Publish the release, archive this plan, and complete post-release bookkeeping.
