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
| 1 | [ZEP-0193](../../zeps/ZEP-0193.md) | Add structured, contextual repair suggestions to diagnostics | — | Ready | — |

## Sequencing

The part is implemented and `Ready`. The separate suggestion/edit model, centrally derived preferred
state, edit validation and stale-edit dropping, terminal rendering, LSP code actions, and the optional
version-1 JSON field are in place, with the generated contract and witness stubs plus the
unqualified sum-case candidates as the first contextual producers. It has no release assignment; the
active release plan records candidate scope.

## Out of scope

- Changing language semantics or diagnostic-code identity.
- Applying edits without an explicit user action.
- A general-purpose refactoring framework.
- Cross-file edits, fuzzy ranking, and suggestion localization in the first slice.
- Assigning a release version before implementation is selected in the active release plan.

