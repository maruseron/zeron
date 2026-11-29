# Standard-Library Scopedness Audit

| Field | Value |
| --- | --- |
| Status | Partially adopted — section 1 is implemented |
| Updated | 2026-11-29 |
| Applies to | [ZEP-0160](../../zeps/ZEP-0160.md), [ZEP-0161](../../zeps/ZEP-0161.md), [ZEP-0185](../../zeps/ZEP-0185.md), [ZEP-0158](../../zeps/ZEP-0158.md) |

## Purpose

`scoped` is now enforced end to end: parameters, locals, sealing, returns, branch joins, closures,
raised-effect payloads, contract requirements and defaults, and extension methods. No standard
library declaration uses it yet. This inventory lists the declarations that would gain real safety
from the marker, so a follow-up release can adopt it deliberately instead of mechanically.

Every entry below is a *candidate*. Adopting one is a source-level API change for callers and a
`STANDARD_LIBRARY_API_VERSION` bump, so the rows are ordered by value, not by file order.

## 1. Disposable handles and their disposal path

`zeron.resource.Disposable` is `mut dispose(): Unit performs DisposeFailure`. A sealed handle may
already call it only if the requirement is scoped, which it is not yet.

| Declaration | File | Marker |
| --- | --- | --- |
| `Disposable.dispose` | `zeron/resource/disposable.zn` | `scoped mut fn dispose` |
| `ConcurrentScope.dispose`, `ConcurrentBlock.dispose` | `zeron/concurrent/concurrent_scope.zn`, `concurrent.zn` | `scoped mut fn dispose` |
| `TextWriter.dispose`, `TextReader.dispose` | `zeron/io/text/text.zn` | `scoped mut fn dispose` |
| stream wrapper `dispose` | `zeron/io/streams.zn` | `scoped mut fn dispose` |
| `LogSink.dispose` and forwarding sinks | `zeron/log/log_sink.zn` | `scoped mut fn dispose` |
| buffered reader/writer `close` | `zeron/buffer/buffer.zn` | `scoped mut fn close` |
| `Stream.close`, stage wrappers, `Generator.close`, `Iterator.close` | `zeron/collections/stream.zn`, `generator.zn`, `iterator.zn` | `scoped mut fn close` |

Adopted: `Disposable.dispose` and every implementer above now declare `scoped mut dispose`. Member
values read through `this` stay unscoped, so a disposal body can still call host `close()` and
`flush()`; reads through an alias stay sealed, and `scoped` results remain the way to publish a
receiver-tied view. The remaining rows in this section (`close` on the generic collection types) wait
for ZEP-0162, because scoped methods on generic contracts are rejected.

Making disposal scoped is the highest-value change: a `using` body or a future resource block
receives a sealed handle, and today it cannot call `dispose()` through the sealed value at all.

## 2. Receiver-tied views

A helper that hands out a view of a resource-owned object should return a receiver-tied result, so
the view cannot outlive the handle.

| Declaration | File | Marker |
| --- | --- | --- |
| `TextReader.lines`, `TextWriter.buffer` (if exposed) | `zeron/io/text/text.zn` | `scoped fn ... : scoped &...` |
| `Stream.source`, iterator accessors that expose the backing runtime | `zeron/collections/stream.zn`, `generator.zn` | receiver-tied accessor instead of an ordinary one |
| `HttpResponse.body`, `HttpResponseBody` readers | `zeron/net/http_response.zn`, `http_response_body.zn` | `scoped fn body(): scoped &HttpResponseBody` |
| `Buffer` slices and `ByteBuffer` views | `zeron/buffer/buffer.zn` | `scoped fn` returning `scoped &...` |
| `Cell`/`Cell`-like holders that expose their stored reference | `zeron/lang/cell.zn` | scoped accessor, once ZEP-0162 admits generic containers |

## 3. Reader/writer style methods on handles

Once the receiver is sealed, every operation on it must be scoped for the block form to be usable:

| Declaration | File | Marker |
| --- | --- | --- |
| `TextReader.readLine`, `readAll`, `read`, `TextWriter.write`, `writeLine`, `flush` | `zeron/io/text/text.zn` | `scoped fn` / `scoped mut fn` |
| stream `read`/`write`/`flush` | `zeron/io/streams.zn` | `scoped fn` / `scoped mut fn` |
| `Generator.next`, `Iterator.next`, `Stream` iteration entry points | `zeron/collections/generator.zn`, `iterator.zn`, `stream.zn` | `scoped mut fn next` |
| `Buffer` read/write/cursor methods | `zeron/buffer/buffer.zn` | `scoped fn` / `scoped mut fn` |
| parser cursors (`Toml`, `Xml`, `Json` readers) | `zeron/parsers/toml/toml.zn`, `xml/xml.zn`, `serialization/json/json.zn` | `scoped fn` on the cursor type |

## 4. Callbacks that must not retain the argument

A `scoped` *parameter* is the marker for a callback or visitor that is promised not to store what it
is given. These are consumers whose contract is currently upheld only by convention:

| Declaration | File | Marker |
| --- | --- | --- |
| `Iterable.forEach`, `fold`, `Stream.map`/`filter` sinks (when the argument is a handle) | `zeron/collections/iterable.zn`, `stream.zn` | `scoped` on the element/handle parameter |
| `LogSink.emit`, `write` (a sink must not retain the record's buffer) | `zeron/log/log_sink.zn` | `scoped &Record` parameter |
| `HttpClient.send` request/response streaming callbacks | `zeron/net/http_client.zn` | `scoped` on the streaming parameter |
| `Task`/`Scope` body callbacks that run inside a lifetime | `zeron/concurrent/task.zn`, `concurrent_scope.zn` | scoped parameter once the block form lands |

## 5. Contract surfaces

- `Disposable` — add `scoped mut fn dispose` once every implementer is updated. Implementers must
  strengthen together because the requirement may not be weakened.
- `Sink` (`zeron/collections/`), `Iterator`, `Stream` — add scoped requirements only when the
  generic admissibility rules land ([ZEP-0162](../../zeps/ZEP-0162.md)); scoped generic contracts
  are deliberately rejected today.
- Extension methods are the cheap way to try a scoped signature without changing a class:
  e.g. `extension TextReader { public scoped fn readLineOrEmpty(): String }` is a safe first step.

## Deliberately out of scope

- `external`/Java declarations (`src/main/resources/stdlib/java/**`, `zeron/*_runtime.zn`): scoped
  parameters cannot cross the host boundary.
- Constructors, properties, globals, and statics: the modifier is not allowed there in this slice.
- Generic containers and generic contracts: deferred to ZEP-0162.
- `using` itself: unchanged until [ZEP-0158](../../zeps/ZEP-0158.md) is accepted and implements the
  expression-valued block.
