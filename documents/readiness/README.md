# Zeron Readiness

This directory records the conditions a Zeron series must satisfy before it can be declared ready.
Readiness is a durable bar, not a release plan:

- A **readiness gate** states an outcome that must be true, why it matters, and what evidence
  closes it.
- A **release plan** in [`documents/releases/`](../releases/) selects the work that a specific
  release ships. It is temporary and version-scoped.
- A **workstream** in [`documents/workstreams/`](../workstreams/) owns the design and
  implementation parts that satisfy a gate.
- A **ZEP** in [`documents/zeps/`](../zeps/) records the design decision behind a gate.

A gate can be open for several releases. It closes only when its design is accepted, its
implementation has landed, and the recorded evidence exists. Closing a gate does not assign it to a
release, and nominating a release candidate does not close a gate.

## Series readiness

- [Zeron 1.0 readiness gates](./1.0.md)

## Maintaining readiness

1. Add a gate to the series page, or update its status and evidence.
2. Link the design record and the owning workstream part.
3. Do not move work into a release plan merely because a gate is open; release selection follows
   [ZEP-0179](../zeps/ZEP-0179.md).
4. Record a waiver explicitly, with the reason and the follow-up that retires it.
5. Re-review the gates at every scope freeze and after every major compatibility decision.
