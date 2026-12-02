# Release Plan — 0.11.0

| Field | Value |
| ----- | ----- |
| Status | Planning |
| Target version | 0.11.0 (working target; no parts selected) |
| Release date | — |
| Release lead | — |
| Last reviewed | 2026-12-02 |

| Theme | Stabilization, soundness, and developer tooling. Prioritize correctness gaps in effect handling, flow-fact invalidation, and mutability, while completing the accepted interactive REPL workstream and beginning a tightly bounded bytecode-quality slice. |

## Candidates

Candidates are not selected scope. Draft designs must be accepted, implementation completed, and
dependencies satisfied before a part can be selected for release.

| Workstream | Part | ZEP | Disposition | Depends on | Next gate | Owner |
| ---------- | ---- | --- | ----------- | ---------- | --------- | ----- |
| [Effect type safety and aliases](../workstreams/effect-type-simplification/README.md) | 1 | [ZEP-0190](../zeps/ZEP-0190.md) | Candidate | — | Accept the design and define source/library migration handling. | — |
| [Effect type safety and aliases](../workstreams/effect-type-simplification/README.md) | 2 | [ZEP-0191](../zeps/ZEP-0191.md) | Candidate | Coordinate with part 1 | Accept the design; settle the narrow effect-row alias scope separately from general transparent type aliases. | — |
| [Diagnostic usability](../workstreams/diagnostic-usability/README.md) | 1 | [ZEP-0193](../zeps/ZEP-0193.md) | Candidate | — | Accept the design; implement contextual suggestions in terminal and LSP workflows with safe edit validation. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 5 | [ZEP-0158](../zeps/ZEP-0158.md) | Candidate | Parts 1–3 (shipped), part 6 | Complete the remaining standard-library entry points after scoped admissibility lands, then validate. | — |
| [Scoped resources](../workstreams/scoped-resources/README.md) | 6 | [ZEP-0162](../zeps/ZEP-0162.md) | Candidate | Parts 2 and 3 (shipped) | Accept and implement scoped generic admissibility needed by the remaining resource entry points. | — |
| [Static verification](../workstreams/static-verification/README.md) | 8 | [ZEP-0195](../zeps/ZEP-0195.md) | Candidate | Parts 1 and 3 (shipped) | Accept the design and implement sound call-boundary fact invalidation with regression coverage. | — |
| [Static verification](../workstreams/static-verification/README.md) | 9 | [ZEP-0196](../zeps/ZEP-0196.md) | Candidate | Parts 1, 3, and 8 | Accept the design and implement derived deep immutability after part 8. | — |
| [Interactive REPL](../workstreams/interactive-repl/README.md) | 1 | [ZEP-0194](../zeps/ZEP-0194.md) | Candidate | — | Implement diagnostics, submission completeness, and snippet provenance. | — |
| [Interactive REPL](../workstreams/interactive-repl/README.md) | 2 | [ZEP-0194](../zeps/ZEP-0194.md) | Candidate | Part 1 | Implement the persistent session model and dependency-aware redefinition. | — |
| [Interactive REPL](../workstreams/interactive-repl/README.md) | 3 | [ZEP-0194](../zeps/ZEP-0194.md) | Candidate | Part 2 | Implement the subprocess execution agent and interruption/reset behavior. | — |
| [Interactive REPL](../workstreams/interactive-repl/README.md) | 4 | [ZEP-0194](../zeps/ZEP-0194.md) | Candidate | Parts 1–3 | Implement introspection, completion, and typed value rendering. | — |
| [Interactive REPL](../workstreams/interactive-repl/README.md) | 5 | [ZEP-0194](../zeps/ZEP-0194.md) | Candidate | Parts 1–4 | Complete documentation and transcript validation for the full REPL. | — |
| [Bytecode quality](../workstreams/bytecode-quality/README.md) | 1 | [ZEP-0095](../zeps/ZEP-0095.md) | Candidate | — | Establish the shared corpus and measured baseline, then accept the bounded non-ABI stage: top-level initialization, local peepholes, and direct derived equality/hashing. | — |
| [Bytecode quality](../workstreams/bytecode-quality/README.md) | 6 | [ZEP-0183](../zeps/ZEP-0183.md) | Candidate | Part 1; coordinate with part 5 | Accept the eligibility and fallback rules; measure match size, linkage/startup cost, and throughput against the corpus. | — |
| [Bytecode quality](../workstreams/bytecode-quality/README.md) | 8 | [ZEP-0198](../zeps/ZEP-0198.md) | Candidate | Part 1; coordinate with part 9 | Resolve the `Unit`/`void` compiled-library and API-index compatibility rule; coordinate shape and adapter handling with part 9. | — |
| [Bytecode quality](../workstreams/bytecode-quality/README.md) | 9 | [ZEP-0199](../zeps/ZEP-0199.md) | Candidate | Part 1; coordinate with parts 4, 5, and 8 | Accept the shape ABI and separate-compilation contract; measure class count, bytes, bridges, and adapter reuse. | — |

## Selected scope

No parts are selected. Selection will happen only after the release scope is reviewed against
readiness, dependencies, and the stabilization goal.

## Explicit exclusions

- Numeric surface work.
- Model metadata work.
- Push producers.
- Bytecode-quality part 2 (ZEP-0096), parts 3–5 (ZEP-0180–0182), part 7 (ZEP-0187), and part 10
  (ZEP-0200) are not nominated. Primitive specialization and the witness/bootstrap tracks are
  larger representation changes; ZEP-0187 remains exploratory, and ZEP-0200 depends on the
  witness-interface and specialization paths.
- Static-verification proposals beyond ZEP-0195 and ZEP-0196 unless the scope is deliberately
  revisited.

## Dependencies and risks

- ZEP-0190 is a source and compiled-library compatibility change. Its migration and API-index
  behavior must be explicit before selection. ZEP-0191 should stay focused on effect-row aliases
  unless a separate case is made for general transparent aliases.
- ZEP-0193 adds tooling without changing language semantics or diagnostic identity. If suggestions
  are serialized, settle the additive diagnostic-schema behavior alongside the existing structured
  diagnostics before selection.
- Static-verification part 9 depends on part 8. Part 8 can use conservative invalidation; part 9
  supplies the derived immutability evidence that recovers safe precision.
- Scoped-resources part 5 is accepted but not Ready. Its remaining standard-library entry points
  depend on the generic scoped admissibility in part 6; part 6 can proceed from the shipped parts 2
  and 3.
- The entire REPL is a five-part, sequential workstream. Completing it alongside the soundness work
  and bytecode quality may make this broader than a stabilization-heavy release. Reassess at scope
  freeze rather than treating this candidate slate as a commitment.
- ZEP-0095 now covers the non-ABI quality baseline and local cleanup. ZEP-0198–ZEP-0200 own the
  `Unit`, shape/adapter, and direct-evidence work split from the original proposal. Parts 8 and 9
  are candidates together because their shape and adapter rules interact; settle their compiled
  library and API-index compatibility before selection. Part 10 remains out because its witness
  and specialization prerequisites would broaden the release. Parts 8 and 9 remain candidates,
  not commitments; reconsider them against the release's versioning and stabilization budget at
  scope freeze.
- Do not nominate numeric surface, model metadata, or push producers for this release.

## Release engineering

| Item | Status | Notes |
| ---- | ------ | ----- |
| Release notes | Pending | Write after selected scope is frozen. |
| Version and API-index version review | Pending | Consolidate required schema and standard-library API changes before incrementing either version. |
| Migration and user documentation | Pending | Identify compatibility changes and update the affected guides after scope freeze. |
| Packaging and smoke tests | Pending | Run the standard release workflow after implementation and scope freeze. |
| Publication and post-release bookkeeping | Pending | Complete after publication. |

## Dropped or deferred

- Scoped-resources part 7 ([ZEP-0197](../zeps/ZEP-0197.md)) is deferred for this release; revisit
  after its one-shot stream and iterator lifetime design receives further consideration.
- Other explicit exclusions above have not been nominated as candidates.

## Publishing checklist

- [ ] Freeze scope with only `Ready` parts and satisfied dependencies.
- [ ] Complete release notes, migration guidance, and user documentation.
- [ ] Review and consolidate API-index and standard-library API version changes.
- [ ] Run `scripts/release.ps1` and verify packaged artifacts and checksums.
- [ ] Publish the release, archive this plan, and complete post-release bookkeeping.
