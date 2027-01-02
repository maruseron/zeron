# The REPL in depth
<- [Previous: Bytecode inspector](48-bytecode-inspector.md) | [Guide index](README.md) | [Next: Why unit?](35-why-unit.md) ->

The [REPL chapter](03-the-repl.md) introduces the prompt as a place to try expressions and
bindings. This chapter records the session model, commands, execution behavior, and limits for
readers who want the details.

Interactive input uses `> ` for a new submission and `... ` for a continuation line. Both prompts
are suppressed when input is not a terminal, and `zeron repl --script` suppresses them as well.

Each non-`Unit` expression result produces a numbered scratch result such as `$1`. Use the number
in a later top-level expression or `let` initializer, or use `it` for the latest result unless you
have a binding named `it`. Scratch references are not allowed inside nested function, lambda, or
member bodies. A `Unit` result prints nothing and does not consume a scratch number. `:type`/`:t`
reports an expression's inferred type without evaluating it or consuming a scratch number; its
argument can also use scratch references.

Bindings and imports remain available in later submissions:

```text
> let answer = 40 + 2
> answer
$1: Int = 42
```

The REPL prints values for expressions but does not treat every declaration as a value to display.
Use a follow-up expression to inspect the result of a binding or call. For example, define a
`let`-bound function value in one submission and call it in the next:

```text
> let square: (Int) -> Int = (n: Int) -> n * n
> square(6)
$1: Int = 36
```

Top-level `fn`, type, contract, and similar declarations are persistent. A function can be called
from later submissions, and a type can be used in later bindings. A declaration that refers to a
name not yet declared stays pending and activates when the provider arrives. Redeclaring a
function or type replaces the earlier declaration and reports dependent snippets as stale; reassign
or resubmit them deliberately. A persistent function cannot capture an interactive `let` binding,
so pass values as parameters or move shared behavior into a source file.

Use `let mut` for a binding that you intend to reassign. Imports entered at the prompt are also
persistent; to use a library type, import it before the expression that refers to it. Imports,
bindings, and declarations share one session name space, so a later import with the same simple
name or a declaration that takes an existing name replaces the old provider. Snippets that depended
on the replaced name are reported as stale. Stale declarations keep their recorded type, but stale
values are no longer injected into later submissions, and the REPL does not replay either kind
automatically. Redeclaring an existing binding replaces its value, and the new initializer can
still read the previous value. A stale binding can be redefined fresh without exposing its old
value.

For example, after importing `zeron.collections.ArrayList`, you can create a list in one
submission, then inspect its `size` or call one of its read operations in another. Use a collected
for-expression when you want to build a list from an iterable.

A failed submission reports its diagnostic without ending the session, so you can correct the
input and continue. Multiline declarations can be entered as a single submission; the prompt waits
while the input is syntactically incomplete. A pasted block is split into snippets at top-level
semicolons and evaluated in source order, so declarations and expressions can share one paste. This
is still the Zeron compiler and runtime, not a separate scripting language, so ordinary typing,
visibility, imports, and language limitations apply.

Each session uses the installed compiled standard library and its API index when available, rather
than recompiling standard-library sources with every submission. The execution agent receives that
library on its classpath; the JVM loads classes as submitted code needs them. Source checkouts and
installations without a compatible compiled library retain the bundled-source fallback.

Submitted code runs in a separate local JVM that inherits the prompt's working directory,
environment, and classpath. The prompt itself never loads generated classes or holds submitted
values. Pressing Ctrl-C during evaluation interrupts the submission; if it does not stop within a
second, the execution JVM is terminated. Live values then become stale and must be redefined, but
the prompt and declarations remain usable. Replacing a type, class, contract, or effect starts a
new runtime generation and also invalidates existing values. Values are shown as bounded trees:
large collections and strings are truncated with a marker, repeated objects become references, and
types without display evidence render as opaque nodes.

The prompt provides `:help` for commands, `:reset` to clear declarations and values and start a
fresh execution JVM, and `:quit` to leave. `:reset` retains the warning mode and in-memory command
history. Inspect the session with `:type`/`:t <expression>`, `:info`/`:i <name>`, `:kind`/`:k
<type>`, and `:list`; remove an active snippet, name, or scratch result with `:drop
<snippet|group|name|$n>`. Mutually recursive declarations share a compilation group shown by
`:list`; dropping that group removes all its member snippets. Tab completion offers command names,
visible names, scratch references, and members after `.` from a session value or expression's
static type, including inherited methods from bundled standard-library contracts. Completing a
member replaces only the member name and preserves its receiver. By default it shows warnings from
your own submissions and hides warnings produced by the generated wrapper and by library units.
`:warnings` prints the current mode, and `:warnings user`, `all`, `summary`, or `off` selects what
is displayed. The mode changes presentation only, not what the compiler checks. When input is not a
terminal, the prompt is not printed. It evaluates Zeron expressions; it is not a JavaScript-style
shell, and names still need to be imported if they are not in scope. For example, to use the
standard-library `ArrayList`, first enter `import zeron.collections.ArrayList;`. Collected
for-expressions can then use that type as a collector, as shown in
[subject 16](16-for-expressions.md).

## Scripted transcripts

`zeron repl --script <file>` executes the input lines of a transcript without prompts or color. A
line beginning with `>` starts a submission, `...` continues the previous submission, `#` is a
comment, and every other line is expected output. The command ignores expected output rather than
comparing it; the test suite performs exact transcript comparison. A continuation line without an
input line, or a submission that ends while the parser still expects more input, is a
transcript-format error.

The command exits `0` when every submission is accepted, `1` when a submission is rejected or its
evaluation fails, and `2` for usage errors, transcript-format errors, or execution-agent startup
failure. `zeron repl` without `--script` starts the ordinary interactive prompt.

## Session limits and deferred behavior

Values are rendered with a default depth of 6, at most 200 nodes, 12 entries per collection and 100
total, 120-character strings, 64 KiB of serialized output, 250 ms per value, and 1 s per submission.
A soft display timeout abandons rendering and keeps the execution agent. A dependency change never
replays a value-producing submission: compiled dependents become stale, evaluated values survive
unless their type or provenance contains a replaced type, and replacing a type starts a new runtime
generation that invalidates old instances.

The REPL does not implement REPL-only weak type variables, typed holes, persistent command history,
sandboxing, interactive standard input, live project or classpath reloading, or remote execution
agents. Underconstrained types require an explicit annotation, submitted code receives end-of-input
on standard input, and project or classpath changes require a new session. Submitted code runs with
the same filesystem, network, and process access as `zeron run`.

Use the REPL for short experiments: check a type, try a library operation, or evaluate a small
expression before placing it in a project. Declarations and values live only for the current REPL
session; put reusable program behavior in source files when you want it to be built and shipped
with the project.

<- [Previous: Bytecode inspector](48-bytecode-inspector.md) | [Guide index](README.md) | [Next: Why unit?](35-why-unit.md) ->
