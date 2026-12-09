# Interactive REPL

| Field | Value |
| --- | --- |
| Status | Active |
| ZEPs | [ZEP-0194](../../zeps/ZEP-0194.md) |

## Mission

Make the command-line REPL a reliable, compiler-backed environment for exploring Zeron. The
workstream owns persistent interactive session state, snippet diagnostics and dependencies,
introspection, completion, value presentation, and execution-agent lifecycle. It does not change
source-program semantics or turn the REPL into a separate scripting language.

## Parts

| Part | ZEP | Scope | Depends on | Status | Shipped |
| --- | --- | --- | --- | --- | --- |
| 1 | [ZEP-0194](../../zeps/ZEP-0194.md) | Diagnostic provenance, warning controls, suggestion rendering, terminal rendering, and parser-backed completeness and snippet boundaries | — | Ready | — |
| 2 | [ZEP-0194](../../zeps/ZEP-0194.md) | Synthetic session unit, snippet model, persistent top-level declarations, dependency tracking, forward-reference activation, and redefinition | 1 | Ready | — |
| 3 | [ZEP-0194](../../zeps/ZEP-0194.md) | Subprocess execution agent with versioned protocol, generation replacement, stale values, bounded value trees, interruption, and reset | 2 | Ready | — |
| 4 | [ZEP-0194](../../zeps/ZEP-0194.md) | Type, info, and kind queries, context-aware completion, `:list`/`:drop`, SCC compilation groups, scratch references, and typed output | 1–3 | Ready | — |
| 5 | [ZEP-0194](../../zeps/ZEP-0194.md) | REPL guide updates, `--script` execution, exact transcript validation, and labeled deferred limitations | 1–4 | Ready | — |
| 6 | [ZEP-0194](../../zeps/ZEP-0194.md) | Reuse the installed compiled standard-library index for submissions and link its runtime artifact in the execution agent | 2–3 | Ready | — |

## Sequencing

All six parts share one design record, [ZEP-0194](../../zeps/ZEP-0194.md), accepted on
2026-12-02 and finalized on 2026-12-03. Part 1 fixes diagnostics, warning control, parser-backed
completeness, and suggestion rendering first. Part 2 adds the synthetic session unit, snippet model,
forward-reference activation rules, and redefinition. Part 3 adds the mandatory subprocess execution
agent with the versioned protocol, generation replacement, and bounded rendering: production
execution must be isolated so Ctrl-C can stop runaway code without terminating the prompt. Part 4
adds introspection, completion, and session commands on top of the agent's types. Part 5 documents
the result, defines `--script`, and pins the behavior with exact transcript tests. Part 6 reuses the
installed compiled standard-library index and runtime artifact instead of recompiling bundled
sources for each submission.

Part 1 is `Ready`: it landed on 2026-12-04 with parser-backed completeness and unit boundaries,
user/generated/library diagnostic provenance, `:warnings` presentation modes, suggestion rendering,
and the JLine-backed terminal adapter. Part 2 is `Ready`: its first slice landed on 2026-12-04 with
the synthetic session unit, persistent analysis-only declarations, semicolon-separated snippets,
forward-reference activation, and declaration/`let` redefinition with stale reporting, and its
remaining slice landed on 2026-12-05. Imports, values, and declarations now share one session
registry, so replacing an import by its simple name or changing a name's provider kind replaces the
old provider and marks dependents stale. Value initializers record resolution-backed dependencies,
stale values are excluded from later generated wrappers, and a stale binding can be redefined fresh
without exposing its old value. Part 3 is `Ready`: it landed on 2026-12-05 with a local JVM
subprocess execution agent, a magic/version handshake over length-prefixed typed frames, separate
stream frames, generation class loaders, agent-owned live values, conservative type-generation
invalidation, bounded value trees with cycle and size markers, Ctrl-C interruption with a one-second
termination grace, crash recovery, and `:reset`. Part 4 is `Ready`: it landed on 2026-12-05 with
`:type`/`:t`, `:info`/`:i`, `:kind`/`:k`, `:list`, and `:drop`; compiler-typed `$n` scratch results
with the `it` alias; dependency-aware scratch invalidation; typed result output; and context-aware
completion for commands, session names, scratch references, and members of session-declared and
bundled standard-library types. The final slice assigns strongly connected declarations to atomic
compilation groups and rejects scratch references in nested function, lambda, and member bodies.
Part 5 is `Ready`: it landed on 2026-12-09 with `zeron repl --script` transcript execution, the
0/1/2 script exit statuses, `> `/`... ` interactive prompts, exact transcript tests, and guide
coverage of commands, limits, and deferred behavior. Part 6 is `Ready`: it resolves the installed standard-library index once
per session and adds its runtime artifact to the execution-agent classpath, while retaining the
bundled-source fallback for source checkouts and installations without a compatible artifact. Every
part is a candidate in the active release plan but none is selected scope. The workstream was dropped from the 0.10.0 plan on 2026-12-02 as too large for that slate,
and the plan records the drop. A later release plan can nominate the parts again. Each part must
preserve ordinary Zeron source semantics and leave the REPL usable if a submission fails.

## Boundaries

- REPL commands and session conveniences are interactive tooling, not new language syntax unless a
  separate proposal establishes otherwise.
- Persistent session state and redefinition must not silently replay effectful submissions.
- Typed holes and proof-goal reporting are a future follow-up, not part of this workstream's initial
  scope.
- Dependency fetching, remote execution services, and a full IDE remain outside this concern.
