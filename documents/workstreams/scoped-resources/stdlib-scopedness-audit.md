# Standard-Library Scopedness Audit

| Field | Value |
| --- | --- |
| Status | Partially adopted — the disposal path and the file, text-handle, and HTTP block entry points are implemented; collection and stream surfaces remain |
| Updated | 2026-12-12 |
| Applies to | [ZEP-0160](../../zeps/ZEP-0160.md), [ZEP-0161](../../zeps/ZEP-0161.md), [ZEP-0185](../../zeps/ZEP-0185.md), [ZEP-0158](../../zeps/ZEP-0158.md); follow-up adoption in [ZEP-0197](../../zeps/ZEP-0197.md), [ZEP-0227](../../zeps/ZEP-0227.md), and [ZEP-0238](../../zeps/ZEP-0238.md) |

## Purpose

`scoped` is now enforced end to end: parameters, locals, sealing, returns, branch joins, closures,
raised-effect payloads, contract requirements and defaults, and extension methods. The disposal
path, the text I/O handle surface, and the HTTP response body adopt it in this cycle. This inventory
lists the declarations that would gain real safety from the marker, so a follow-up release can
adopt the rest deliberately instead of mechanically.

Every entry below is a *candidate*. Adopting one is a source-level API change for callers and a
`STANDARD_LIBRARY_API_VERSION` bump, so the rows are ordered by value, not by file order.

## 1. Disposable handles and their disposal path

`zeron.resource.Disposable` is `mut dispose(): Unit performs DisposeFailure`. A sealed handle may
call it only if the requirement is scoped; the requirement and its implementers now are.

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
receiver-tied view. The remaining rows in this section (`close` on the generic collection types) are
scheduled with the one-shot stream work in [ZEP-0197](../../zeps/ZEP-0197.md) and the standard-library
adoption in [ZEP-0227](../../zeps/ZEP-0227.md), now that the generic admissibility mechanism from
[ZEP-0202](../../zeps/ZEP-0202.md) and [ZEP-0222](../../zeps/ZEP-0222.md) has shipped.

Making disposal scoped is the highest-value change: a `using` body or resource block receives a
sealed handle, and before the change it could not call `dispose()` through the sealed value at all.

## 2. Receiver-tied views

A helper that hands out a view of a resource-owned object should return a receiver-tied result, so
the view cannot outlive the handle.

| Declaration | File | Marker |
| --- | --- | --- |
| `TextReader.source` (adopted); `TextReader.lines` remains | `zeron/io/text/text.zn` | `scoped fn source(): scoped &Reader` |
| `Stream.source`, iterator accessors that expose the backing runtime | `zeron/collections/stream.zn`, `generator.zn` | receiver-tied accessor instead of an ordinary one |
| `HttpResponse.body` (adopted) | `zeron/net/http_response.zn` | `scoped fn body(): scoped &Reader` |
| `File.bytes`, `File.text` (adopted) | `zeron/fs/file.zn` | `scoped fn ... : scoped &...` |
| `Buffer` slices and `ByteBuffer` views | `zeron/buffer/buffer.zn` | `scoped fn` returning `scoped &...` |
| `Cell`/`Cell`-like holders that expose their stored reference | `zeron/lang/cell.zn` | scoped accessor now that [ZEP-0202](../../zeps/ZEP-0202.md) admits generic containers |

Adopted, with one rule added while wiring the disposal path: a `scoped` method may return a
receiver-owned member read as a `scoped` result (`this.textValue`), while an ordinary read of the
same member through a sealed receiver stays rejected. That keeps views such as `File.text()` and
`TextReader.source()` available inside a resource block without making the field itself readable.
A nested lambda that resolves `this` to a block receiver declared by an enclosing lambda is
rejected as an escape; it must declare its own receiver to be a valid receiver lambda.

## 3. Reader/writer style methods on handles

Once the receiver is sealed, every operation on it must be scoped for the block form to be usable:

| Declaration | File | Marker |
| --- | --- | --- |
| `TextReader.readAll`, `TextWriter.write`, `TextWriter.flush` (adopted); `readLine`, `read` remain | `zeron/io/text/text.zn` | `scoped fn` / `scoped mut fn` |
| `HttpClient.send` (adopted as a scoped method so `HttpClient.use` blocks can call it); streaming parameters remain | `zeron/net/http_client.zn` | `scoped fn` |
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

- `Disposable` — adopted: the requirement and every implementer are `scoped mut fn dispose`. Implementers must
  strengthen together because the requirement may not be weakened.
- `Sink` (`zeron/collections/`), `Iterator`, `Stream` — add scoped requirements with the one-shot
  stream work ([ZEP-0197](../../zeps/ZEP-0197.md)) and standard-library adoption
  ([ZEP-0227](../../zeps/ZEP-0227.md), [ZEP-0238](../../zeps/ZEP-0238.md)); the generic admissibility
  mechanism shipped in [ZEP-0202](../../zeps/ZEP-0202.md) and [ZEP-0222](../../zeps/ZEP-0222.md).
- Extension methods are the cheap way to try a scoped signature without changing a class:
  e.g. `extension TextReader { public scoped fn readLineOrEmpty(): String }` is a safe first step.

## Deliberately out of scope

- `external`/Java declarations (`src/main/resources/stdlib/java/**`, `zeron/*_runtime.zn`): scoped
  parameters cannot cross the host boundary.
- Constructors, properties, globals, and statics: the modifier is not allowed there in this slice.
- Standard-library adoption of generic containers and contracts: [ZEP-0227](../../zeps/ZEP-0227.md)
  and [ZEP-0238](../../zeps/ZEP-0238.md); the admissibility mechanism shipped in
  [ZEP-0202](../../zeps/ZEP-0202.md).
- `using` itself: the statement form remains unchanged; the expression-valued block shipped through
  [ZEP-0158](../../zeps/ZEP-0158.md).
