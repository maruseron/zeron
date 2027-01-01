# Resource management
<- [Previous: Raised effects](22-raised-effects.md) | [Guide index](README.md) | [Next: Structured concurrency](43-structured-concurrency.md) ->

Use a lexical `using` scope for a resource that must be disposed when control leaves a block. A
resource implements `zeron.resource.Disposable`; the bundled contract declares a mutating
`dispose(): Unit performs DisposeFailure` operation.

```zeron
using (let file: &File = File.from(openReader(path))) {
    read(file);
}
```

`using` is a statement, not an expression: it has no block result. Functions that need to return a
value use an explicit `return`. Effects from resource initializers, the body, and disposal remain in
the enclosing callable's effect set, so they must be handled or declared with `performs`.

## Scopes own task lifetimes

A concurrent scope is itself a `Disposable` resource. Open it in a `using` block, start tasks in it,
and let the closing join bound their lifetimes:

```zeron
using (let scope = ConcurrentScope.open()) {
    let first = scope.start(() -> load(1));
    let second = scope.start(() -> load(2));
    scope.join();
    return first.value() + second.value();
}
```

Closing the scope joins every task, so no task outlives the block. Cancelling the scope interrupts
its tasks before that join, and `using` cleanup inside a task still runs as the task unwinds. When a
task body and a resource disposal both fail, the body's effect stays primary and the cleanup
failures are suppressed, using the same precedence as synchronous code. The
[structured concurrency guide](43-structured-concurrency.md) covers effects, cancellation, and
deadlines.

## Mutable resource views

Disposal can mutate the resource, so each binding must have a mutable reference type (`&T`) whose
type conforms to `Disposable`. A `using` binding that is not a mutable reference to a conforming
`Disposable` type is a resolution error. The binding itself is immutable: `let mut` is not needed to
dispose or reassign a resource.

## Scoped receivers and disposal

`Disposable` declares `scoped mut dispose` and `once mut dispose` variants, and the bundled
implementers provide the applicable variants. A resource held as a sealed `scoped` value, such as
the receiver of a resource block, can therefore release itself while the same handle still cannot
be returned, stored, captured, or passed to an unscoped parameter. A one-shot resource such as
`Stream` consumes its binding when disposed. The resolver also rejects a resource block whose receiver lambda is
not written inline at the call site. See [references and mutation](08-references-and-mutation.md)
for the scoped-value escape checks.

Scoped values remain rejected in generic, array, type-parameter, function-type, and host positions
that do not opt in, using the version-1 rejection boundary and diagnostics recorded in
[ZEP-0162](../documents/zeps/ZEP-0162.md).

## Standard-library entry points

The standard library provides managed block entry points that acquire a resource, run a sealed
receiver block, and dispose the resource on exit:

| Entry point | Purpose |
| ----------- | ------- |
| `File.read` | Read a file within a managed file handle |
| `TextReader.open` | Read text with a managed reader |
| `TextWriter.create` | Write text with a managed writer |
| `HttpClient.use` | Perform HTTP requests with a managed client |

Their operations are the `scoped` members of the handle, such as `readAll`, `write`, and `send`. See
[file system and text I/O](27-file-system-and-text-io.md) for the file and text forms.

`ConcurrentScope.open` is a structured-concurrency resource factory rather than a sealed-receiver
block entry point: it produces a `Disposable` scope value that is used directly with `using` (or
through the concurrent scope helpers) and joins or cancels its tasks when closed.

Existing entry points are required and stable in the 1.x line. Adding new block entry points is
additive; removing or changing an existing one is a breaking change under the compatibility contract.

### Standard-library coverage checklist

Every public class that conforms to `Disposable` and every public contract that requires it is
classified below. The internal non-public `Disposable` implementations and helpers (`FileByteReader`,
`FileByteWriter`, `ProcessByteReader`, `ProcessByteWriter`, `ConcurrentBlock`, `StreamCursorGuard`,
`ConsoleSink`, and `FilteredSink`) are not public API; they live inside the entry points, owning
handles, scopes, and pipelines listed here.

| Type or contract | Kind | Lifetime path |
| ---------------- | ---- | ------------- |
| `File` | Class | Managed block through `File.read`; a direct `File.from(reader)` handle is used with `using`. `bytes()` and `text()` are receiver-tied views. |
| `TextReader` | Class | Managed block through `TextReader.open`; direct handles from `TextReader.fromReader` or `openTextReader` are used with `using`. `source()` is a receiver-tied view. |
| `TextWriter` | Class | Managed block through `TextWriter.create`; direct handles from `TextWriter.fromWriter`, `openTextWriter`, or `openTextWriterMode` are used with `using`. `writeText` and `writeBytes` use an internal `using` scope. |
| `HttpClient` | Class | Managed block through `HttpClient.use`; a direct `HttpClient.fromConfig` handle is used with `using`. |
| `HttpResponse` | Class | Direct handle returned by `HttpClient.send`, used with `using`. `body()` is a receiver-tied view, and disposing the response disposes its body. |
| `HttpResponseBody` | Class | Direct handle through `HttpResponseBody.from(response)` or the receiver-tied `HttpResponse.body()` view; it implements `Reader`. Dispose it through its owning response or its own `using` scope. |
| `Process` | Class | Direct handle returned by `Command.start()` or constructed through `Process.from(runtime)`, used with `using`. Disposing closes owned pipes and terminates and reaps a running child. Standard-input/output/error streams are receiver-tied views. |
| `ConcurrentScope` | Class | Resource factory opened by `ConcurrentScope.open`, `openManual`, `openWith`, or `openManualWith`, used directly with `using` or through the concurrent helpers. Disposing joins every task and cancels as needed. |
| `Stream` | Class | Pipeline value built from a source; terminal operations claim and close the cursor on every exit. A retained stream is closed by `using`, `close`, `cancel`, or `dispose`; all paths are idempotent and one-shot. |
| `Reader` | Contract requiring `Disposable` | Byte-reader contract. Direct streams from `openReader` are used with `using`; receiver-tied views from `File.bytes`, `HttpResponse.body`, and `Process.standardOutput`/`standardError` are disposed by their owner. Public `HttpResponseBody` and the internal file and process readers implement it. |
| `Writer` | Contract requiring `Disposable` | Byte-writer contract. Direct streams from `openWriter` or `openWriterMode` are used with `using`; text writer factories return `TextWriter` handles whose `using` or managed block disposes the wrapped writer. The receiver-tied `Process.standardInput` view is disposed by its owner, and `writeBytes` uses an internal `using` scope. |
| `LogSink` | Contract requiring `Disposable` | Direct handle from `LogSink.console` or the `minLevel` wrapper, used with `using` when the caller owns its lifetime. Disposal delegates to a wrapped sink and is a no-op for the console sink. |

A handle whose lifecycle is a pipeline rather than a block uses `once` instead: the terminals of a
one-shot stream consume their receiver, and `borrow` members inspect it without consuming it. A
class can also make construction itself produce a sealed `once` value with a `once constructor`; see
[classes and constructors](09-classes-and-constructors.md). The
one-shot stream `filter` contract borrows each pulled element for its pure predicate, so a rejected
  element can be dropped and a kept element yielded safely. See
  [references and mutation](08-references-and-mutation.md) for the affinity rules, and
  [collections and iteration](15-collections-and-iteration.md) for the one-shot stream surface. `Option`, `Step`, `Iterator`, and `Generator` preserve `scoped`
elements; a sealed cursor exposes scoped `next`, `close`, and `cancel`, with `Step.Done` and
`Option.None` taking an origin at the use site. `Iterable`, the `for` protocol, and the concrete
mutable collections use read-only `view()` factories: a view implements the base collection
contracts through their scoped variants, uses a receiver-tied cursor in `for`, and cannot outlive
its source. Structural
mutation invalidates active view cursors.

## Multiple resources and cleanup order

Bindings are acquired left-to-right. Each successfully acquired resource is disposed exactly once
in reverse order when the scope exits, including on `return`, `break`, or `continue`. If a later
initializer fails, already acquired resources are still disposed in reverse order.

```zeron
using (
    let input: &Input = Input.open(path),
    let output: &Output = Output.create(destination)
) {
    copy(input, output);
}
```

If acquisition or the body fails, that failure remains primary. Cleanup is attempted for every
acquired resource, and cleanup failures are attached as suppressed outcomes rather than replacing
the primary failure. If the body completes normally but disposal fails, the first cleanup failure
becomes primary and later cleanup failures are suppressed.

The standard `DisposeFailure` effect carries three payload fields: `cause: Any?` for the original
host failure, `bodyFailure: Any?` for the unhandled block or body value when cleanup also failed,
and `suppressed: Array<Any?>` for earlier cleanup failures from nested scopes. The raising disposal
method supplies these values. When cleanup fails after a primary body failure, `using` also attaches
the cleanup outcomes to that primary failure, where handlers observe them through the suppressed
binding described below. Unchecked Java exceptions and `Error`s are not translated; they propagate
unchanged as the primary failure when thrown by the body or disposal.

Cleanup is synchronous and must not block or suspend. While a `dispose` call runs, performing `Await`
or entering a new continuation is a runtime error. The resolver rejects an `Await` perform, an
`Await` entry in a `dispose` effect row, and a `handle` in a method named `dispose` that captures a
continuation (a resuming case that uses `Cont<R, T>` beyond an exact tail `k.resume(value)` call);
arbitrary blocking work is not statically prohibited by this rule. Wait for a task outside cleanup
and dispose only what is already finished.

## Observing suppressed cleanup failures

An effect handler may opt into the cleanup outcomes associated with its caught effect:

```zeron
fn closeAndReport(resource: &Resource): Int =
    handle (run(resource)) with {
        case OperationFailure with suppressed as cleanupFailures ->
            cleanupFailures.length;
    };
```

The optional `with suppressed as name` clause appears after a case's optional guard and before
`->`. The binding is immutable and has type `Array<Any?>`; entries are suppressed effect values or
unchecked throwable objects, in cleanup order. It is empty when no cleanup failed. It is available
only on handler arms that request it.

## Deferred boundaries

The 1.0 resource-management contract is synchronous and lexical. These forms are explicitly
outside it:

- **Asynchronous disposal.** There is no `disposeAsync`, and cleanup cannot await or suspend.
  Structured-concurrency scopes are the 1.0 answer for asynchronous lifetimes; a future proposal
  must define async disposal cancellation, ordering, and effect composition.
- **General ownership and borrowing.** There are no move semantics, linear types, region inference,
  or ownership type system. `once` binding affinity, `borrow` parameters, and scoped values are
  targeted forms and do not change lexical cleanup.
- **Exit-time cleanup and shutdown hooks.** A resource still open when the process exits is not
  guaranteed to be disposed by the runtime, including when `zeron.process.exit` is called from
  inside a `using` block, which does not run the remaining lexical cleanup. No runtime shutdown
  hook or GC finalizer provides cleanup; programs that need durable release must dispose resources
  lexically.
- **Java `AutoCloseable` bridging.** A general bridge is not part of 1.0. Explicit adapters may be
  proposed separately.
- **A `use` expression.** `using` remains the shipped statement form; there is no implicit close or
  expression-valued replacement committed for 1.x.

<- [Previous: Raised effects](22-raised-effects.md) | [Guide index](README.md) | [Next: Structured concurrency](43-structured-concurrency.md) ->
