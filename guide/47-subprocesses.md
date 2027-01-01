# Subprocesses and process environment
<- [Previous: File system and text I/O](27-file-system-and-text-io.md) | [Guide index](README.md) | [Next: Binary data](44-binary-data.md) ->

`zeron.process` runs child processes without a shell and inspects the current process without
allowing process-global environment or working-directory mutation. The program and arguments are
passed directly to the host launcher, so shell syntax requires explicitly launching `sh`, `cmd`,
or another shell.

## Current process

`workingDirectory()` returns the current process working directory, `exit(status)` exits, and
`processId()` returns the current process ID as `Long`. `arguments()` returns an ordered copy of the
entry arguments, available to library code that does not receive `main` arguments directly.
`zeron.env.lookup(name)` reads one environment variable, and `zeron.env.snapshot()` returns a copied
`HashMap<String, String>` of the environment at call time. Key case sensitivity follows the host;
the snapshot is not live and changes to it do not affect the host environment.

```zeron
import zeron.env.snapshot;
import zeron.process.arguments;
import zeron.process.processId;

fn describeProcess(): String {
    let values = snapshot();
    let count = arguments().length;
    return processId().toString() + " args=" + count.toString()
        + " entries=" + values.size.toString();
}
```

## `Command`

`Command.of(program, arguments)` creates an immutable description. Configuration methods return a
new command and leave the original unchanged:

- `withArgument(argument)` and `withArguments(arguments)` append arguments;
- `withWorkingDirectory(directory)` sets the child working directory;
- `withInheritedEnvironment()` restores inheritance with no overrides or removals;
- `withEnvironment(environment)` replaces the environment;
- `withEnvironmentEntry(name, value)` adds or overrides one entry;
- `withoutEnvironmentEntry(name)` removes one entry;
- `withStandardInput(input)` selects `StandardInput.Inherit()`, `StandardInput.Closed()`, or
  `StandardInput.Supplied(value)`.

The default environment and working directory are inherited. Construction validates structural
inputs but does not require the program or working directory to exist; lookup failures occur at
spawn time and raise `ProcessFailure`.

## Execution forms

`Command.run()` inherits standard input, output, and error, waits for completion, and returns the
child exit code. `Command.capture()` returns a `ProcessOutput` containing `exitCode`, `stdout`, and
`stderr` as `ByteArray` values. Capture drains both output pipes concurrently so neither pipe can
deadlock when it fills.

```zeron
import zeron.process.Command;
import zeron.process.ProcessFailure;

fn version(): String performs ProcessFailure {
    let output = Command.of("tool", ["--version"])
        .withEnvironmentEntry("LANG", "C")
        .capture();
    return output.exitCode.toString() + ":" + output.stdout.length.toString();
}
```

Nonzero exit codes are ordinary data in both forms; they are not `ProcessFailure`.

`Command.start()` returns a scoped `Process` handle for streaming:

- `standardInput(): scoped &Writer`, `standardOutput(): scoped &Reader`, and
  `standardError(): scoped &Reader` return receiver-tied stream views;
- `waitFor()` waits for completion and returns the exit code;
- `waitForDuration(timeout)` returns `Option<Int>` with `None` when the child is still running;
  a timed-out wait does not kill the child;
- `isAlive()`, `id()`, `destroy()`, and `destroyForcibly()` provide lifecycle control.

Use the handle in a `using` scope. Disposing it closes owned pipe handles, terminates a child that
is still running, and makes a bounded effort to reap it. Stream reads and writes use the existing
`Reader`/`Writer` contracts and raise `IoFailure`; lifecycle operations raise `ProcessFailure`.

```zeron
import zeron.internal.allocateByteArray;
import zeron.io.IoFailure;
import zeron.io.Reader;
import zeron.process.Command;
import zeron.process.Process;
import zeron.process.ProcessFailure;
import zeron.resource.DisposeFailure;

fn runStreamed(): Unit performs ProcessFailure, IoFailure, DisposeFailure {
    using (let process: &Process = Command.of("tool", ["--stream"]).start()) {
        let output: &Reader = process.standardOutput();
        let buffer = allocateByteArray(4096);
        let count = output.read(buffer, 0, buffer.length);
        if (count.getOr(0) > 0) process.waitFor();
    }
}
```

## Failures

`ProcessFailure` carries a portable `kind` (`ProgramNotFound`, `PermissionDenied`, `SpawnFailure`,
`WaitFailure`, `TerminationFailure`, or `Other`), a `message`, and an optional Java `IOException`
cause. Missing programs, permission failures, and invalid working directories fail at spawn time
with `ProcessFailure`. The standard library does not provide shell parsing, detached processes,
pseudo-terminals, job control, or process-wide working-directory and environment mutation.

<- [Previous: File system and text I/O](27-file-system-and-text-io.md) | [Guide index](README.md) | [Next: Binary data](44-binary-data.md) ->
