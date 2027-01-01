# Diagnostic Usability

| Field | Value |
| --- | --- |
| Status | Active |
| ZEPs | [ZEP-0193](../../zeps/ZEP-0193.md), [ZEP-0241](../../zeps/ZEP-0241.md), [ZEP-0258](../../zeps/ZEP-0258.md) |

## Mission

Make compiler diagnostics more actionable by connecting stable rule explanations to contextual,
compiler-supported repair suggestions in terminal and editor workflows, and support functional
migrations through scope degradation and machine reanalysis.

## Parts

| Part | ZEP | Scope | Depends on | Status | Shipped |
| --- | --- | --- | --- | --- | --- |
| 1 | [ZEP-0193](../../zeps/ZEP-0193.md) | Add structured, contextual repair suggestions to diagnostics | — | Shipped | `0.11.0` |
| 2 | [ZEP-0241](../../zeps/ZEP-0241.md) | Unified diagnostic record, labeled related locations, machine-readable explanations, and a lightweight single-file check path | — | Shipped | `0.13.0` |
| 3 | [ZEP-0258](../../zeps/ZEP-0258.md) | Functional migration model: classify migration diagnostics, degrade old forms to a reduced niche with boundary diagnostics, and apply deterministic, idempotent machine reanalysis where the replacement can be inferred | Coordinates with part 2 for diagnostic records and [ZEP-0193](../../zeps/ZEP-0193.md) for code actions | Draft | — |

## Sequencing

The part shipped in `0.11.0`. The separate suggestion/edit model, centrally derived preferred
state, edit validation and stale-edit dropping, terminal rendering, LSP code actions, and the optional
version-1 JSON field are in place, with the generated contract and witness stubs plus the
unqualified sum-case candidates as the first contextual producers.

Part 2 was accepted on 2026-12-23 and implemented on 2026-12-25. It completes the shared diagnostic
record for terminal, JSON, and language-server clients, adds related locations, a minimal
explanation summary, an independently versioned `zeron explain --json`, and single-file or stdin
`zeron check` with full front-end diagnostics and no generated artifacts. It depends on no open
part and does not change diagnostic codes or repair-generation rules established by part 1. The
part shipped in `0.13.0`.

Part 3 is Draft. It defines the migration diagnostic classes and the contracts for scope degradation
and machine reanalysis, generalizing the repair-suggestion model into deterministic, idempotent
migrations. It does not change shipped behavior on its own; each migration still needs its own
proposal and measurement. It coordinates with part 2 for diagnostic representation and with the
toolchain and distribution workstream if a CLI fix entry point is proposed. The part is a
candidate in the active release plan. Its first intended concrete pilot is an anonymous-witness
correction under a future revision of
[ZEP-0114](../../zeps/ZEP-0114.md); that pilot is currently low priority and needs its own
proposal. The model remains design-only until then.

## Out of scope

- Changing language semantics or diagnostic-code identity.
- Transport-specific payloads, MCP tool shaping, and project query sessions, which belong to the
  toolchain workstream.
- Applying edits without an explicit user action.
- A general-purpose refactoring framework.
- Cross-file edits, fuzzy ranking, and suggestion localization in the first slice.
- Assigning a release version before implementation is selected in the active release plan.

