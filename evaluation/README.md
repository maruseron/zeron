# Zeron Agent Task Evaluation Harness

This directory holds the repository-owned evaluation suite defined by
[ZEP-0240](../documents/zeps/ZEP-0240.md). It is evaluation tooling, not a shipped `zeron`
subcommand and not a security or network sandbox.

Full usage, task manifest, transcript, result schema, and comparison rules are in
[`documents/developer_guides/agent-evaluation-harness.md`](../documents/developer_guides/agent-evaluation-harness.md).

Quick check from the repository root with a real `zeron` launcher:

```sh
java evaluation/src/main/java/com/maruseron/zeron/evaluation/AgentEval.java run \
  --zeron /path/to/zeron --stub-agent pass --trials 1 \
  --result target/agent-eval-result.json
```

The suite is [`taskset.json`](./taskset.json). Public task fixtures, prompts, and trusted checks
are under [`tasks/`](./tasks/), and the initial recorded baseline cohort is
[`baselines/0.12.0/stub-agent-deterministic-v1.json`](./baselines/0.12.0/stub-agent-deterministic-v1.json).
