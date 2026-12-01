# Interactive REPL

| Field | Value |
| --- | --- |
| Status | Proposed |
| ZEPs | [ZEP-0194](../../zeps/ZEP-0194.md) |

## Mission

Make the command-line REPL a reliable, compiler-backed environment for exploring Zeron. The
workstream owns persistent interactive session state, snippet diagnostics and dependencies,
introspection, completion, value presentation, and execution-agent lifecycle. It does not change
source-program semantics or turn the REPL into a separate scripting language.

## Parts

| Part | ZEP | Scope | Depends on | Status | Shipped |
| --- | --- | --- | --- | --- | --- |
| 1 | [ZEP-0194](../../zeps/ZEP-0194.md) | Replace the wrapper-based prompt with a stateful, introspective REPL and an isolated execution boundary | — | Draft | — |

## Sequencing

Part 1 is a Draft. Its implementation can be staged: first fix diagnostics and input completeness,
then add the compiler-backed session and dependency behavior, and then add the mandatory subprocess
execution agent, generation-based replacement, stale-value invalidation, bounded rendering,
introspection, and completion. Production execution must be isolated so Ctrl-C can stop runaway
code without terminating the prompt. Each stage must preserve ordinary Zeron source semantics and
leave the REPL usable if a submission fails.

The part has no release assignment. A release can select it only after the design is accepted, the
implementation is complete, and its dependencies are satisfied.

## Boundaries

- REPL commands and session conveniences are interactive tooling, not new language syntax unless a
  separate proposal establishes otherwise.
- Persistent session state and redefinition must not silently replay effectful submissions.
- Typed holes and proof-goal reporting are a future follow-up, not part of this workstream's initial
  scope.
- Dependency fetching, remote execution services, and a full IDE remain outside this concern.
