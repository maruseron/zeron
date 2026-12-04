# Toolchain and Distribution

| Field | Value |
| --- | --- |
| Status | Proposed |
| ZEPs | [ZEP-0204](../../zeps/ZEP-0204.md), [ZEP-0211](../../zeps/ZEP-0211.md), [ZEP-0212](../../zeps/ZEP-0212.md), [ZEP-0213](../../zeps/ZEP-0213.md), [ZEP-0215](../../zeps/ZEP-0215.md) |
| Readiness gates | R2, R8, R9, R10, R12, C1 in [Zeron 1.0 readiness](../../readiness/1.0.md) |

## Mission

Make Zeron installable, diagnosable, and productive in an editor. The workstream owns the release
archive and launcher contract, environment reporting, the language server's workspace model,
performance measurement, and source-level debugging. It does not own language semantics, dependency
resolution, or build caching.

The current release is a local Windows-only prototype, the language server is single-project, there
is no performance gate, and there is no debugger. Those are the tooling gaps that separate a
compiler that works from a toolchain that a team can adopt.

## Parts

| Part | ZEP | Scope | Depends on | Status | Shipped |
| --- | --- | --- | --- | --- | --- |
| 1 | [ZEP-0204](../../zeps/ZEP-0204.md) | Portable archive layout, versioned install prefixes, unified launchers, legal and SBOM metadata, and environment reporting | — | Draft | — |
| 2 | [ZEP-0211](../../zeps/ZEP-0211.md) | Multi-root and multi-project language-server workspace model, project ownership, reload, and cross-project navigation | — | Draft | — |
| 3 | [ZEP-0212](../../zeps/ZEP-0212.md) | Compiler and toolchain performance corpus, metrics, baselines, regression gates, and reporting | —; coordinates with part 2 and dependency-build-model part 3 | Draft | — |
| 4 | [ZEP-0213](../../zeps/ZEP-0213.md) | Debug information, source maps, DAP server, stepping, locals, restricted evaluation, and editor launch | 1, 2 | Draft | — |
| 5 | [ZEP-0215](../../zeps/ZEP-0215.md) | Security policy, threat model, vulnerability response, dependency integrity, and release provenance | 1; coordinates with dependency-build-model parts 2–4 | Draft | — |

## Sequencing

Part 1 is the first gate: a versioned, verifiable installation gives every other tool a stable
place to live and a stable launcher to start from. It also supplies the environment report that
support and CI need.

Part 2 extends the language server to the workspace shapes users actually open. It should use the
project and dependency model from the dependency-build-model workstream rather than inventing a
second one.

Part 3 measures the compiler, the build cache, and the language server. It can begin once part 2 has
a multi-project workspace to measure, but its corpus and baseline can be established earlier.

Part 4 is the conditional 1.0 gate. It depends on the launcher contract and the workspace model, and
it must document continuation, effect-handler, and generated-frame limitations rather than imply
full debugging support. It may ship after 1.0 with a recorded waiver.

Part 5 states the security contract and response process. It depends on the distribution and
artifact work for provenance, checksums, SBOMs, and dependency verification. It does not introduce a
sandbox; it states the trust boundary and makes release integrity part of the policy.

## Boundaries

- No source-language, runtime, or generated-program ABI changes.
- No dependency fetching, lockfile, or build-cache design; those belong to the dependency-build-model
  workstream.
- No general refactoring or code-action framework; diagnostic repair suggestions remain a separate
  concern.
- No profiling of generated programs; performance here means compiler and toolchain throughput.
- A hosted registry and a bundled runtime are outside this workstream and outside 1.0.

## Status

Part 1 and parts 2–4 are Draft. No part is a release candidate, and none is selected into the
active release plan. The distribution prototype exists but does not satisfy part 1's exit criteria.
