# Diagnostic Usability

| Field | Value |
| --- | --- |
| Status | Active |
| ZEPs | [ZEP-0193](../../zeps/ZEP-0193.md) |

## Mission

Make compiler diagnostics more actionable by connecting stable rule explanations to contextual,
compiler-supported repair suggestions in terminal and editor workflows.

## Parts

| Part | ZEP | Scope | Depends on | Status | Shipped |
| --- | --- | --- | --- | --- | --- |
| 1 | [ZEP-0193](../../zeps/ZEP-0193.md) | Add structured, contextual repair suggestions to diagnostics | — | Accepted | — |

## Sequencing

The part is accepted. It builds on the existing diagnostic help and LSP quick-fix mechanism.
Implementation should introduce the separate suggestion/edit model, derive preferred state centrally,
validate edits and drop stale ones, and add the optional version-1 JSON field. It has no release
assignment; the active release plan records candidate scope.

## Out of scope

- Changing language semantics or diagnostic-code identity.
- Applying edits without an explicit user action.
- A general-purpose refactoring framework.
- Cross-file edits, fuzzy ranking, and suggestion localization in the first slice.
- Assigning a release version before implementation is selected in the active release plan.

