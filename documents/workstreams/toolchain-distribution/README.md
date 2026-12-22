# Toolchain and Distribution

| Field | Value |
| --- | --- |
| Status | Proposed |
| ZEPs | [ZEP-0159](../../zeps/ZEP-0159.md), [ZEP-0204](../../zeps/ZEP-0204.md), [ZEP-0205](../../zeps/ZEP-0205.md), [ZEP-0211](../../zeps/ZEP-0211.md), [ZEP-0212](../../zeps/ZEP-0212.md), [ZEP-0213](../../zeps/ZEP-0213.md), [ZEP-0215](../../zeps/ZEP-0215.md), [ZEP-0242](../../zeps/ZEP-0242.md), [ZEP-0243](../../zeps/ZEP-0243.md), [ZEP-0244](../../zeps/ZEP-0244.md), [ZEP-0245](../../zeps/ZEP-0245.md) |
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
| 6 | [ZEP-0242](../../zeps/ZEP-0242.md) | Self-describing agent surface: generated `zeron help --json` manifest, help pointer, `zeron agent setup`, and project instruction and MCP configuration scaffolding | — | Draft | — |
| 7 | [ZEP-0243](../../zeps/ZEP-0243.md) | Headless project query service over `ProjectAnalysisWorkspace` and the catalog, plus a versioned CLI JSON query facade and language-server adapter parity | Diagnostic-usability part 2; coordinates with part 2 | Draft | — |
| 8 | [ZEP-0244](../../zeps/ZEP-0244.md) | Resident `zeron daemon` hosting the query service, local endpoint protocol, auto-spawn and idle lifecycle, workspace invalidation, and in-process fallback | 7; coordinates with parts 2, 3, and 5 | Draft | — |
| 9 | [ZEP-0245](../../zeps/ZEP-0245.md) | Read-only MCP adapter exposing compact task-shaped query tools over the query service, with daemon or in-process selection and initialized instructions | 7; coordinates with parts 6 and 8 | Draft | — |
| 10 | [ZEP-0159](../../zeps/ZEP-0159.md) | Generated standard-library reference: per-package pages from the public API index and `///` documentation, with deterministic output, link checks, and a stale-reference check mode | — | Draft | — |
| 11 | [ZEP-0205](../../zeps/ZEP-0205.md) | Zeron 1.0 compatibility and stability contract: public surfaces, compatibility rules, deprecation and removal windows, and implementation-detail boundaries | —; coordinates with the dependency-build-model workstream | Draft | — |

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

Parts 6–9 form an agent and automation tooling arc. Part 6 gives the installed toolchain a
discoverable, machine-readable front door and scaffolds project instructions and client
configuration; it can land independently. Part 7 extracts a stateless query service from the
language server and catalog and exposes it through a CLI JSON facade, and should land after
diagnostic-usability part 2 supplies the unified diagnostic record. Part 8 adds the resident daemon
on top of part 7 as an optimization and shared analysis authority; the in-process path remains
required. Part 9 is a thin MCP adapter over part 7 that may use part 8 when available. Part 7 is the
gate for parts 8 and 9; parts 6 and 7 can proceed in parallel, and part 9 does not need to wait for
the daemon to ship.

Parts 10 and 11 were attached on 2026-12-22 as `Draft` proposals after a tracker-attachment review;
neither is selected or nominated in the active release plan. Part 10 generates the standard-library
reference from the API index and declaration documentation. Part 11 states the 1.0 compatibility
contract across distribution, library identity, migration, security, and public toolchain
surfaces; it is cross-cutting and may ship as a policy record before the rest of the workstream.

## Boundaries

- No source-language, runtime, or generated-program ABI changes.
- No dependency fetching, lockfile, or build-cache design; those belong to the dependency-build-model
  workstream.
- No general refactoring or code-action framework; diagnostic repair suggestions remain a separate
  concern.
- No profiling of generated programs; performance here means compiler and toolchain throughput.
- A hosted registry and a bundled runtime are outside this workstream and outside 1.0.

## Status

Parts 1–11 are Draft. No part is a release candidate, and none is selected into the active release
plan. The distribution prototype exists but does not satisfy part 1's exit criteria. Parts 6–9 were
drafted on 2026-12-15 as the agent and automation tooling arc. Parts 10 and 11 were attached on
2026-12-22 from previously unattached active proposals.
