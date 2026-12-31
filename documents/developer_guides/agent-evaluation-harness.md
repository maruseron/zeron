# Agent Task Evaluation Harness

The repository-owned agent evaluation harness measures how effectively an agent command completes
representative Zeron work with the installed toolchain. It implements
[ZEP-0240](../zeps/ZEP-0240.md) and is advisory tooling: it is not a shipped `zeron` command, does
not change the compiler or standard library, and does not gate releases or CI on model output.

## Boundary and isolation

- **Not a sandbox.** Each trial starts from a fresh temporary copy of the task fixture, so
  repository VCS metadata (`.git`) and prior build outputs (`dist/`, `target/`, `build/`) are not
  copied. This is filesystem isolation only. There is no network isolation, process isolation,
  container, or filesystem sandbox. Do not run untrusted agent commands under the harness.
- **Trusted checks.** Check logic, trusted test files, and task-owned baselines live in the task
  definition directory, outside the agent-writable fixture copy. After the agent exits, the
  harness makes a separate grading copy (without build outputs) and injects trusted assets there.
  Agent edits to workspace tests or manifests do not change trusted checks.
- **Fresh trial.** Every trial gets its own workspace, grading copy, wrapper log, and invocation
  index. There are no silent retries; repeated trials use an explicit `--trials` count and a
  `trialIndex` starting at `0`.
- **Explicit toolchain.** Pass the measured toolchain with `--zeron PATH` or put `zeron` on the
  runner environment's `PATH`. The harness resolves the path, records it, probes capabilities, and
  puts a wrapper shim ahead of the toolchain in the agent's `PATH`.

## Layout

| Path | Purpose |
| --- | --- |
| `evaluation/taskset.json` | Suite manifest with `schemaVersion: 1`, `taskSetVersion`, and ordered task IDs |
| `evaluation/tasks/<id>/task.json` | Versioned task manifest |
| `evaluation/tasks/<id>/prompt.md` | Public task prompt (copied to the trial `prompt.txt`) |
| `evaluation/tasks/<id>/fixture/` | Starting fixture copied fresh for every trial |
| `evaluation/tasks/<id>/trusted/` | Trusted test or check files injected only into grading copies |
| `evaluation/baselines/<release>/<cohort>.json` | Committed baseline summary with reproduction command |
| `evaluation/src/main/java/com/maruseron/zeron/evaluation/AgentEval.java` | Single-file JDK 25 source runner |
| `evaluation/src/main/java/com/maruseron/zeron/evaluation/AgentEvalWrapper.java` | Wrapper helper compiled once per run |

Run the harness directly with the JDK source launcher; it has no Maven build step:

```sh
java evaluation/src/main/java/com/maruseron/zeron/evaluation/AgentEval.java --help
java evaluation/src/main/java/com/maruseron/zeron/evaluation/AgentEval.java run \
  --zeron /path/to/zeron --agent /path/to/agent --trials 3 \
  --result target/agent-eval-result.json
```

Default suite root is `evaluation/`; pass `--suite DIR` for another task set. `--task ID` restricts
a run to one task for development. `--artifacts DIR` selects the artifact root (default
`target/agent-eval`). Each run creates a unique `run-...` subdirectory and writes per-trial prompt,
stdout/stderr, wrapper log, workspace, and grading copies there. `--result FILE` writes the result
atomically; without it the result is printed to standard output.

### Prompt and agent command contract

For `--agent CMD [--agent-arg ...]`:

- The working directory is the trial workspace.
- The prompt is written to `prompt.txt` next to the trial workspace; `ZERON_EVAL_PROMPT_FILE`
  holds that file's path, and `ZERON_EVAL_PROMPT` holds its text.
- `ZERON_EVAL_WORKSPACE` is the trial workspace path.
- The environment is filtered to the task's `allowedEnvironment` plus the harness variables.
  `PATH` mode is task-controlled: `inherited` prepends the wrapper shim directory to the inherited
  `PATH`; `toolchain-only` exposes only the shim directory plus the JDK `bin` directory needed to
  run the wrapper helper.
- A nonzero agent exit is `client_error`, not task failure. Exceeding `runnerSeconds` is `timeout`;
  the process tree is terminated and a timeout outcome is recorded.

`--stub-agent pass|broken|tamper` runs the deterministic built-in stub for harness validation
(`pass` writes the expected solution, `broken` writes a deliberately wrong solution, `tamper` edits
workspace-only checks or tests). Stub runs pin schema and outcomes; timing fields vary.

`--transcript FILE` replays a normalized event log instead of running an agent. A transcript is not
a vendor transcript; raw client logs are not accepted.

## Task manifest

`task.json` is versioned by `schemaVersion: 1` plus the task's own `version`. Required fields:

| Field | Meaning |
| --- | --- |
| `schemaVersion` | Must be `1` |
| `id` | Stable task ID matching the directory name |
| `version` | Task version integer; bump when acceptance criteria change |
| `title` | Human-readable title |
| `prompt` | Prompt file path relative to the task directory |
| `fixture` | Fixture directory path relative to the task directory |
| `capabilities` | Capabilities the task requires (`zeron-compiler`, `zeron-check`, `zeron-dump-bytecode`, `zeron-query`, `zeron-agent-surface`) |
| `toolchain` | `command` (default `zeron`) and `observe` subcommands used for wrapper observation |
| `allowedEnvironment` | Environment variable names passed to the agent and checks |
| `environment` | `{ "path": "inherited" \| "toolchain-only" }`; `path` defaults to `inherited` if omitted |
| `timeouts` | `runnerSeconds` and `checkSeconds` positive integers |
| `checks` | Deterministic harness-owned checks |
| `answerFile` | Optional structured answer path relative to the workspace |
| `requiredObserved` | Optional toolchain subcommands that must appear in wrapper observations |
| `variants` | Optional explicit capability variants |

Check kinds:

- `fileExists`: `paths` relative to workspace/grading copy.
- `fileContains`: `path` and exact `text`.
- `json`: `path`, `required` top-level keys, optional `equals` (exact values), `startsWith`, and
  `contains` (string or array containment). Missing or malformed files fail.
- `command`: `argv` with `{zeron}` substituted by the resolved toolchain path, optional `inject`
  list (`from` relative to task directory, `to` relative to grading copy), `expectExit`,
  `expectStdoutContains`, `expectStderrContains`, and `timeoutSeconds`. Checks run in the grading
  copy; command timeouts terminate the process tree and fail the check.

`variants` entries have `id`, `requires` (replaces the base capability list), and optional
`prompt`, `checks`, and `requiredObserved` overrides. Auto-selection tries the base first, then
variants in manifest order, choosing the first whose capabilities are available. `--variant ID`
selects explicitly (`base` is the base task). A missing base capability with no selectable variant
records `missing_capability`; a fallback criterion is always a separate versioned variant, never a
silent weakening of the base task.

Each result and baseline records a SHA-256 `taskHash` over the task manifest, prompt, fixture, and
trusted files, plus a suite `taskSet` version and hash. Hashes normalize CRLF line endings to LF so
they are stable across repository checkouts. Changing any task file changes its hash; comparisons
reject mismatched task versions/hashes.

### Capability probes

The harness probes declared capabilities before running a task:

- `zeron-compiler`: `zeron version`
- `zeron-check`: `zeron help check`
- `zeron-dump-bytecode`: `zeron help dump` mentions `dump bytecode`
- `zeron-query`: `zeron help query`
- `zeron-agent-surface`: `zeron help agent`

Unknown capability names are reported unavailable without a probe. Probe outputs are recorded in
the result's `capabilities` array.

## Transcript format

Version 1 transcript files are JSON:

```json
{
  "schemaVersion": 1,
  "taskId": "inspect-lowering",
  "taskVersion": 1,
  "variant": "base",
  "events": [
    {"type": "write", "path": "answer.json", "content": "{\"lambdaMethod\":\"$lambda$0\"}\n"},
    {"type": "delete", "path": "stale.txt"},
    {"type": "command", "argv": ["zeron", "build", "--manifest", "zeron.toml"], "timeoutSeconds": 30}
  ]
}
```

- `schemaVersion` must be `1`; other versions are rejected as invocation errors (exit 2).
- `taskId`, `taskVersion`, and `variant`, when present, must match the selected task.
- Event paths must be relative and must not escape the workspace; `write` creates parents and writes
  UTF-8 content, `delete` removes a file or directory tree, and `command` runs with the workspace as
  working directory under the task runner timeout.
- Use the declared toolchain command name (for example `zeron`) in `command` events to invoke the
  observation shim and record wrapper invocations. Invoking a raw executable path directly is
  executed but not logged by the shim.

## Outcomes and scoring

Closed outcome vocabulary:

| Outcome | Meaning | Scored in pass rate |
| --- | --- | --- |
| `passed` | All harness-owned checks passed | Yes |
| `failed` | At least one check failed | Yes |
| `timeout` | Agent or task execution exceeded its timeout and the process tree was terminated | Yes |
| `missing_capability` | Required capability absent; task was not run | No |
| `client_error` | Agent command exited nonzero, crashed, or failed to launch | No |
| `harness_error` | Harness infrastructure failure | No |

`passRate` is `passed / (passed + failed + timeout)`, or `null` when no trials are scored.
Infrastructure outcomes are counted separately in `excludedFromPassRate` and `outcomes`.

## Metrics, provenance, and result schema

The result document has `schemaVersion: 1`, `kind: "zeron-agent-eval-result"`, suite and
environment metadata, `capabilities`, `results`, `aggregates`, and top-level `agent` metadata.
Environment metadata includes `sandbox: false` and path mode.

- **Wrapper-observed invocations** (`invocations.source: "wrapper"`) are authoritative: each item
  records sequence, command, subcommand, arguments, exit code, duration, and source. The shim logs
  to `ZERON_EVAL_WRAPPER_LOG`; the wrapper helper compiles once per run. `total`, `durationMillisSum`,
  and `bySubcommand` cover all observed calls, including check/build calls.
- **Client-reported data** is supplemental and tagged `source: "client_report"` (from
  `--client-report FILE`) or `source: "runner_option"` (from `--token-input/--token-output/--token-total`
  and `--client-id/--client-version/--model-id/--model-settings`). Wrapper and client-reported
  facts are never blended into one unlabeled number.
- **Tokens** are `null` when unavailable, never zero or estimated. Aggregates sum only available
  measurements and report `sum`, `measured`, `total`, `coverage`, and `sources`.
- **Timing**: wall clock, observed invocation duration sum, and check duration sum are reported
  separately per trial and in aggregates. No `model latency` or analogous subtraction is derived.
- **Artifacts**: per-trial workspace, grading, prompt, stdout/stderr, wrapper log, and transcript
  paths are recorded. Paths in JSON use forward slashes.
- **Cohort**: client ID/version, model ID/settings, and toolchain version identify comparable runs.
  Comparisons reject different cohorts.

A client-report file is supplemental JSON and may contain `client`, `model`, `tokens`
(`input`, `output`, `total`), `invocations`, and `toolCalls` (`name`, `durationMillis`). Missing
fields remain missing; the report never overrides wrapper observations.

## Baselines and comparison

Create a baseline summary from a repeated-trial result:

```sh
java evaluation/src/main/java/com/maruseron/zeron/evaluation/AgentEval.java baseline \
  --result target/result.json --output evaluation/baselines/0.12.0/stub-agent-deterministic-v1.json \
  --reproduction-command "java evaluation/src/main/java/com/maruseron/zeron/evaluation/AgentEval.java run --zeron zeron --stub-agent pass --trials 3 --result target/agent-eval-stub-result.json"
```

Baseline summaries use `schemaVersion: 1`, `kind: "zeron-agent-eval-baseline"`, cohort and task-set
identity, per-task outcome lists and counts, pass rate, median/min/max wall clock, observed
invocation counts and durations, check durations, token coverage, aggregates, and the exact
`reproductionCommand`. `--cohort ID` overrides the derived cohort ID.

Compare a new result to a baseline:

```sh
java evaluation/src/main/java/com/maruseron/zeron/evaluation/AgentEval.java compare \
  --baseline evaluation/baselines/0.12.0/stub-agent-deterministic-v1.json \
  --result target/result.json
```

`compare` checks task-set version/hash, cohort identity, and per-task version/hash. On a mismatch it
emits `comparable: false` with `reasons` and exits 2; no metrics are compared across cohorts or
changed tasks. On a match it reports per-task and aggregate before/after deltas for pass rate,
scored outcomes, wall clock, observed invocations, and check duration. There is no pass/fail
threshold and no CI gate.

The committed initial baseline is
`evaluation/baselines/0.12.0/stub-agent-deterministic-v1.json` (stub agent, deterministic-v1/pass,
toolchain `zeron 0.12.0`, 3 trials per task). Reproduce changes within the same task version and
cohort; when task criteria or versions change, add a new task version/hash and a new baseline.

### Adding focused tasks or variants

1. Add a task directory under `evaluation/tasks/<id>/` with `task.json`, prompt, fixture, and
   trusted assets, and add the ID to `evaluation/taskset.json` (bump `taskSetVersion` when the
   shared suite changes). Keep it small enough to run in minutes.
2. Bump the task's `version` and regenerate its baseline whenever its acceptance criteria change.
3. For a tooling proposal, add a focused task or explicit capability variant and run the same
   suite before/after. Report the before/after comparison only within the same task version and
   cohort, with the exact reproduction command; do not compare unrelated tasks or cohorts.

## Non-goals

The harness does not rank models, choose a default client, provide a hosted service or agent
runtime, isolate network access, grade prose, or measure compiler throughput. Compiler performance
belongs to ZEP-0212; correctness belongs to the Maven and standard-library suites.
