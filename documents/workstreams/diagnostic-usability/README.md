# Diagnostic Usability

| Field | Value |
| --- | --- |
| Status | Proposed |
| ZEPs | [ZEP-0193](../../zeps/ZEP-0193.md) |

## Mission

Make compiler diagnostics more actionable by connecting stable rule explanations to contextual,
compiler-supported repair suggestions in terminal and editor workflows.

## Parts

| Part | ZEP | Scope | Depends on | Status | Shipped |
| --- | --- | --- | --- | --- | --- |
| 1 | [ZEP-0193](../../zeps/ZEP-0193.md) | Add structured, contextual repair suggestions to diagnostics | — | Draft | — |

## Sequencing

The part is a Draft. It builds on the existing diagnostic help and LSP quick-fix mechanism, but
implementation should first settle suggestion applicability, edit validity, and how alternatives are
presented. It has no release assignment.

## Out of scope

- Changing language semantics or diagnostic-code identity.
- Applying edits without an explicit user action.
- A general-purpose refactoring framework.
- Assigning a release version before design and implementation are accepted.

