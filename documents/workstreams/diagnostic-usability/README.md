# Diagnostic Usability

| Field | Value |
| --- | --- |
| Status | Active |
| ZEPs | [ZEP-0193](../../zeps/ZEP-0193.md), [ZEP-0241](../../zeps/ZEP-0241.md) |

## Mission

Make compiler diagnostics more actionable by connecting stable rule explanations to contextual,
compiler-supported repair suggestions in terminal and editor workflows.

## Parts

| Part | ZEP | Scope | Depends on | Status | Shipped |
| --- | --- | --- | --- | --- | --- |
| 1 | [ZEP-0193](../../zeps/ZEP-0193.md) | Add structured, contextual repair suggestions to diagnostics | — | Shipped | `0.11.0` |
| 2 | [ZEP-0241](../../zeps/ZEP-0241.md) | Unified diagnostic record, labeled related locations, machine-readable explanations, and a lightweight single-file check path | — | Draft | — |

## Sequencing

The part shipped in `0.11.0`. The separate suggestion/edit model, centrally derived preferred
state, edit validation and stale-edit dropping, terminal rendering, LSP code actions, and the optional
version-1 JSON field are in place, with the generated contract and witness stubs plus the
unqualified sum-case candidates as the first contextual producers.

Part 2 is Draft. It completes the shared diagnostic record for terminal, JSON, and language-server
clients, adds machine-readable explanations and lightweight checking, and feeds the query service
and agent surfaces planned in the toolchain workstream. It depends on no open part and does not
change diagnostic codes or repair-generation rules established by part 1.

## Out of scope

- Changing language semantics or diagnostic-code identity.
- Transport-specific payloads, MCP tool shaping, and project query sessions, which belong to the
  toolchain workstream.
- Applying edits without an explicit user action.
- A general-purpose refactoring framework.
- Cross-file edits, fuzzy ranking, and suggestion localization in the first slice.
- Assigning a release version before implementation is selected in the active release plan.

