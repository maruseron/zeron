# Test Infrastructure

| Field | Value |
| --- | --- |
| Status | Active |
| ZEPs | [ZEP-0169](../../zeps/ZEP-0169.md), [ZEP-0175](../../zeps/ZEP-0175.md), [ZEP-0240](../../zeps/ZEP-0240.md) |

## Mission

Make the standard-library and compiler test suites reliable, diagnosable, and usable in automation.
The workstream owns test discovery and execution, compile-failure coverage, reporting formats, and
the diagnostics needed to interpret failures. It does not own the language features exercised by the
tests.

## Parts

| Part | ZEP | Scope | Depends on | Status | Shipped |
| --- | --- | --- | --- | --- | --- |
| 1 | [ZEP-0169](../../zeps/ZEP-0169.md) | Standard-library suite split, `@CompileFailure`, and parity tracking | — | Shipped | `0.9.0` |
| 2 | [ZEP-0175](../../zeps/ZEP-0175.md) | Per-test timing, JSON test reports, and `--diagnostics json` | 1 | Shipped | `0.10.0` |
| 3 | [ZEP-0240](../../zeps/ZEP-0240.md) | Agent task evaluation harness: representative Zeron tasks, headless runner, versioned results, and recorded baselines | — | Ready | — |

## Current focus

Part 2 shipped in `0.10.0`. The runner reports per-test durations, `--report` writes the version-1
JSON report atomically (or to standard output with `-`), and `--diagnostics json` emits the
version-1 diagnostics document. Parts 1 and 2 are now shipped.

Part 3 was accepted on 2026-12-23 and implemented on 2026-12-29; its workstream part is `Ready`.
It adds advisory, repository-owned, model-agnostic evaluation tooling with public versioned tasks,
harness-owned trusted checks, fresh fixture-copy isolation, wrapper-observed invocations and
durations, provenance-tagged optional token usage, and committed baseline cohorts so the tooling
proposals in the diagnostic-usability, toolchain-distribution, and bytecode-quality workstreams can
be compared against shared baselines. See
[`documents/developer_guides/agent-evaluation-harness.md`](../../developer_guides/agent-evaluation-harness.md).

## Boundaries

- Runtime test assertions and fixtures are part of the suite, but new language behavior belongs to
  the relevant feature workstream.
- CI configuration and local developer commands are in scope when they are needed to consume the
  report or select the suite.
- The agent task harness is advisory and lives here as reporting and automation infrastructure; it
  does not gate releases on model output or own the tooling surfaces it measures.
