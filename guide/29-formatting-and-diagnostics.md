# Formatting and diagnostics

Zeron includes a canonical source formatter and diagnostic explanations in its CLI. Run these
commands from a terminal in your project directory.

## Format source files

Run `zeron fmt` with no paths to format `.zn` files discovered under the source roots in the
current directory's `zeron.toml`:

```text
zeron fmt
```

You can instead select individual source files or directories:

```text
zeron fmt src/main.zn
zeron fmt src
```

The formatter writes the canonical formatting back to changed files. It is safe to run repeatedly:
formatting already formatted source does not change it.

To check formatting without changing files, use `--check`:

```text
zeron fmt --check
```

The command reports files that would be reformatted and exits unsuccessfully if any differ from
canonical style. This makes it suitable for a CI check. Explicit paths can also be checked:

```text
zeron fmt --check src
```

The formatter parses the source before rewriting it. If a file has syntax errors, it reports the
diagnostics and leaves that file unchanged; fix the source before formatting it.

## Understand compiler diagnostics

Build a project to see its compiler diagnostics:

```text
zeron build
```

Diagnostics include a code such as `ZR2014`. Use `zeron explain` to display the bundled explanation
for a code:

```text
zeron explain ZR2014
```

The explanation provides more context than the short diagnostic message. `zeron help fmt` and
`zeron help explain` show command usage. In VS Code, the language server publishes diagnostics as
you edit; see [VS Code and the language server](28-vscode-and-language-server.md).

Some diagnostics also carry a contextual repair suggestion, printed below the message with its
rationale: missing contract or witness members get the generated stubs, and an unqualified sum case
outside its match offers one qualification per visible sum. A single determined repair shows a short
replacement preview; alternatives are listed without a preferred choice, and `zeron build --verbose`
prints the full replacement text. In the language server these appear as quick fixes; an editor
applies one only when you choose it, and a stale suggestion is dropped rather than failing the
request.

## Warnings

Warnings use the same catalog codes and source spans as errors but do not block a build. The
initial warning set covers unused local variables, imports, and private functions (`ZR3011` to
`ZR3013`), unreachable statements (`ZR3014`), unnecessary mutable projections (`ZR3015`),
`while (true)` loops that can be written as `loop` (`ZR3016`), shadowed locals (`ZR3017`), and
nullable returns from public APIs (`ZR3018`), deprecated anonymous witness declarations
(`ZR3010`), and direct `Task.value()` joins (`ZR3019`); the nullable-return warning suggests
`Option<T>` or `Result<T, _>`, the anonymous-witness warning's help names the named form that
replaces the declaration, and the direct-join warning reports only tasks whose effect row is
concretely empty, where `await(task)` would perform `Await` first. The never-reassigned `let mut`
warning (`ZR3022`) states that `let mut` controls reassignment, not mutation permission, which comes
from the reference type.

Warnings are advisory by default. Pass `--deny-warnings` to `zeron build`, `zeron run`, or a direct
compilation to report the warnings and then fail the invocation if any were produced:

```text
zeron build --deny-warnings
```

Pass `--no-warnings` to hide warning output while keeping errors and the exit status unchanged:

```text
zeron build --no-warnings
```

`--no-warnings` only controls display. Warnings are still collected, so combining it with
`--deny-warnings` hides the text but still fails the invocation when a warning was produced.

The language server publishes warnings with warning severity, so editors can distinguish them from
errors without changing whether the document resolves.

## Lint levels and configuration

Warnings are lint rules with a stable `ZR####` identity, a group (`correctness`, `stylistic`, or
`pedantic`), and a built-in default level. Configure them per project in `zeron.toml`:

```toml
[lints]
correctness = "warn"
stylistic = "allow"

[lints.rules]
ZR3011 = "deny"
```

A target may override either layer with `[targets.<name>.lints]`, using the same group keys and a
nested `[targets.<name>.lints.rules]` table. The levels are:

- `allow` — the rule reports nothing and creates no diagnostic.
- `warn` — the rule reports a warning; `--deny-warnings` and `deny-warnings` can still fail the
  invocation after the stage completes.
- `deny` — the rule reports an error-severity diagnostic without throwing or aborting later
  diagnostics, and the invocation fails with status 71.

`--lint` is repeatable and accepts a known lint code or a group name:

```text
zeron build --lint ZR3011=allow --lint stylistic=warn
```

Precedence is highest first: `--lint`, the selected target's `[lints]`, the project `[lints]`, then
the rule's built-in default. Within one scope a rule entry outranks a group entry. Groups are bulk
defaults, so a rule keeps its built-in level when no applicable group entry names its group.
`--no-warnings` hides only warning-severity diagnostics; `deny` lints remain visible.

## Check the compiler version

Print the version of the running Zeron distribution from any directory, without a project manifest:

```text
zeron version
```

The `zeron --version` alias prints the same concise version string. Maven and packaged builds embed
the project version; raw classes without embedded version metadata report `zeron development`.
