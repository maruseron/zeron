# Threads, Channels, and Nodes: What May Cross?

| Field | Value |
| ----- | ----- |
| Status | Exploration / discussion draft. Not an approved design and not a commitment to implement |
| Updated | 2026-12-14 |
| Scope | A shared crossing model for thread transfer, channel payloads, and distributed messages; the isolation, synchronization, effect, memory-model, wire-format, and failure questions that model exposes |
| Applies to | [design-document-04](design-document-04_mutability.md), [design-document-11](design-document-11_compilation-libraries-and-host-integration.md), [design-document-13](design-document-13_typed-raised-effects.md), [design-document-15](design-document-15_type-class-witnesses-and-generic-bounds.md), [design-document-19](design-document-19_generic-type-system.md), [design-document-21](design-document-21_suspendable-effects-and-one-shot-continuations.md), [design-document-22](design-document-22_scoped-and-affine-resources.md), [design-document-23](design-document-23_container-admissibility-and-one-shot-collections.md), [design-document-24](design-document-24_theorem-solving-and-smt-support.md), [design-document-25](design-document-25_multi-platform-codegen-and-compiler-architecture.md), [ZEP-0002](../zeps/ZEP-0002.md), [ZEP-0112](../zeps/ZEP-0112.md), [ZEP-0118](../zeps/ZEP-0118.md), [ZEP-0119](../zeps/ZEP-0119.md), [ZEP-0196](../zeps/ZEP-0196.md), [ZEP-0222](../zeps/ZEP-0222.md), [ZEP-0235](../zeps/ZEP-0235.md), [ZEP-0236](../zeps/ZEP-0236.md) |

## 1. The question

Threads, channels, and nodes look like three features. They are one question asked at three
boundaries:

> **What may cross?**

- A **thread boundary** asks whether two threads may reach the same object. The cost of a wrong
  answer is a data race, torn reads, stale values, and impossible-to-reproduce corruption.
- A **channel boundary** asks whether the sender may keep the value after sending it, and whether
  the receiver gets a copy or an alias. The cost of a wrong answer is an alias that mutates a value
  already in flight, or a message that is silently shared rather than moved.
- A **node boundary** asks what can be serialized, what code will deserialize it, and what identity
  survives. The cost of a wrong answer is silent schema mismatch, unreplayable closure state, or a
  remote handle that pretends to be a local object.

The same value can be safe at one boundary and unsafe at another. The useful matrix is:

| Tier | Across threads | Across channels | Across nodes |
| --- | --- | --- | --- |
| Shareable: deeply immutable | Share freely | By reference (in-process) | By value |
| Shareable: guarded by a trusted handle | Share through the handle | Share the handle in-process | Remote handle, messaging only |
| Shareable: `immutable` function value | Share with checked captures | Share with checked captures | Entry index plus wire-checked captures |
| Affine / `once` | Transfer, if isolated | Move | Consume |
| Scoped | Borrow in scope | Never | Never |
| Everything else | Not safe | Not safe | Not safe |

The shareable rows are one derived property with three shapes. A mutex, an atomic, or a concurrent
collection has a mutable shape and is still safe to share because every access goes through an
operation the compiler trusts. A class is **shareable** when every reachable stored field is either
deeply immutable or such a guarded handle; an `immutable` function value is the capture-checked shape
of the same idea. Deep immutability is then the special case with no guarded fields and no captures,
not a separate row in the model. §5 defines the derivation; §8 defines the handles.

The short answer is:

- **Derive one crossing property, `shareable`, with deep immutability as its strongest case.** A
  class is shareable when every stored field is deeply immutable or a guarded handle, no unguarded
  mutable view escapes, and no receiver mutation happens outside construction. A class with a
  `Mutex` field can be shareable without being immutable.
- **Make shareability JVM-sound with final-field emission and a happens-before handoff.** This is
  cheap and independent of the rest of the arc.
- **Do not call `once` isolation.** Zeron's `once` is an at-most-once *binding* discipline. It is
  necessary for a move and not sufficient for safe transfer of a mutable object graph. Isolation
  must be a separate, derived property if Zeron ever wants Pony `iso`-like transfer.
- **Treat mutable sharing as a small, audited synchronization surface, and make its construction
  safe.** A `Mutex<T>.new(existing)` is another isolation problem; a fresh-creation form such as
  `Mutex.from { Cell.new(0) }` avoids an alias to the protected state from the start.
- **Make function values part of the crossing model.** A closure with mutable captures cannot be
  handed to a task, a channel, or a wire format. An illustrative `immutable (A -> B)` qualifier that
  requires no `&` parameters and no mutable captures is the missing type-level demand for job
  payloads and deterministic entry-point shipping.
- **Regulate global state instead of requiring purity.** Any mutable global or static reachable from
  a concurrent program must be immutable-shaped or guarded. That closes the "non-`mut` method reads
  a `Cell` global" hole without turning the concurrency arc into a purity proof.
- **Build channels on structured tasks before building an actor runtime.** ZEP-0112 already provides
  lifetime, join, cancellation, and effect capture. Channels are the data path; actors and cowns are
  scheduling and ownership models layered on top, not prerequisites.
- **Add an explicit move-capture to structured spawn.** A capture is an alias and is correctly not
  movable; handing an endpoint to a child must consume the parent's binding and create a fresh
  child-local binding. Otherwise channel endpoints and `close` cannot be expressed.
- **Do not inherit handler stacks across `spawn`.** Effects cross a task boundary as captured
  outcomes, not as dynamically scoped handlers. Capabilities that a child needs should be passed
  explicitly; structured lifetime is not the same thing as dynamic scope.
- **Put retry safety on operations, not on purity.** A `RemoteLookup` can be safely retried even
  when the surrounding function is not pure. An idempotent marker or deduplication key on the effect
  operation, carried through the effect-witness machinery, is the right attachment point.
- **Do not serialize closures implicitly.** Distribute named, indexed entry points plus serialized
  captures. Verify code identity at the connection boundary, derive wire shape from declared shape,
  and make partial failure part of the programming model.

This document explores the alternatives and a staged path. It deliberately stops short of a
concrete ZEP. If the direction is pursued, it should be split into proposal-sized slices: a
shareability-crossing slice, a synchronization-handle slice, a structured move-capture slice, a
channel slice, a function-payload slice, and a distribution slice. Distribution in particular is
large enough that it should not be allowed to define the local concurrency model by accident.

## 2. What Zeron has today

The existing foundation is stronger than a typical "add threads later" starting point:

| Foundation | What it provides | Why it matters here |
| --- | --- | --- |
| Derived deep immutability ([ZEP-0196](../zeps/ZEP-0196.md)) | A greatest-fixpoint property over classes, contracts, sums, products, generics, and intrinsics | The strongest case of the crossing property, already derived and sound without ownership |
| `scoped` ([ZEP-0160](../zeps/ZEP-0160.md), [design-document-22](design-document-22_scoped-and-affine-resources.md)) | Non-escaping values with origin tokens, sealing, and receiver-tied results | The lifetime half of safe borrowing, but not a thread-safety proof |
| `once` / `borrow` ([ZEP-0222](../zeps/ZEP-0222.md), [ZEP-0235](../zeps/ZEP-0235.md), [ZEP-0236](../zeps/ZEP-0236.md)) | At-most-once binding use, moved-declaration sets, non-consuming observation | The consumption half of a channel send, but not object uniqueness |
| Structured concurrency ([ZEP-0112](../zeps/ZEP-0112.md)) | `ConcurrentScope`, `Task<T, E>`, join, cancel, deadlines, effect capture at task boundaries | The runtime and lifetime model for spawn; no new suspension syntax required |
| Typed raised effects ([design-document-13](design-document-13_typed-raised-effects.md), [ZEP-0118](../zeps/ZEP-0118.md)) | Nominal carriers, rows, handlers, response types, tail-resumptive resumption | A candidate channel-operation model and a natural RPC boundary |
| Continuations ([design-document-21](design-document-21_suspendable-effects-and-one-shot-continuations.md), [ZEP-0119](../zeps/ZEP-0119.md)) | One-shot `Cont`, cancellation, owner-thread confinement in v1 | Explains why handler state does not travel freely across threads |
| `Cell<T>` ([ZEP-0002](../zeps/ZEP-0002.md)) | Explicit shared mutable state, unsynchronized | The motivating counterexample: sharing a cell is not sharing it safely |
| JVM reference backend ([design-document-25](design-document-25_multi-platform-codegen-and-compiler-architecture.md)) | Java class files, virtual threads, Java interop | The first memory model and the first place a proof obligation becomes real |

The limits are equally clear:

- no `Send`/`Sync`-style crossing marker, no channel type, no `Mutex`, no atomic types, no wire
  format, and no remote reference model;
- `&T` is permission to mutate, not proof of exclusive access; there is no ownership or alias
  analysis ([design-document-04](design-document-04_mutability.md));
- `once` is a binding-level use rule, not object linearity, uniqueness, or an isolation proof;
- `scoped` prevents escape, but does not prevent two aliases from being used concurrently inside the
  same scope;
- deep immutability is derived but is not yet consumed by a shareability rule, and ordinary class
  fields are not emitted as `final` by the current class-file emitter;
- function types do not expose their captures, so a function value cannot yet be trusted with a
  task, a channel, or a wire format;
- mutable globals and statics are not regulated, so a non-`mut` method can still reach unsynchronized
  shared state;
- `ConcurrentScope` captures effects at task boundaries and re-raises them at join, which is not the
  same as giving the child the parent's handler stack;
- continuations are owner-thread confined in v1, so cross-thread resumption is not a foundation to
  build on yet;
- Java interop and `unsafe` can always create an unchecked shared object; the trust model must say
  so rather than pretend the language encloses it.

## 3. The crossing matrix, read carefully

The matrix is about **access**, not type names. A type can be conditionally shareable
(`Box<T>`), and a generic declaration must state what it requires. The tier is a property of the
instantiated static type and of the binding mode at the crossing point.

The first three rows are one **shareable** tier; deep immutability is its strongest and simplest case,
and an `immutable` function value is its capture-checked form.
A class whose state is protected by a `Mutex` field is mutable in shape but still safe to reach from
multiple threads. It belongs in the same tier for thread sharing, even though it is not deeply
immutable. §5 defines the derived property; §8 defines the guarded handles that participate in it.

### 3.1 Shareable: deeply immutable, or guarded

A deeply immutable value has no post-construction writes and no mutable view into its state.
Sharing it across threads is safe for data access. Sending it through an in-process channel can be
by reference because every participant sees the same immutable graph. Sending it across a node
boundary is by value because the remote process cannot share the object identity; it needs a codec.

A shareable value may also contain guarded handles. The class's own fields are still final and
unmodified after construction; mutation happens behind a `Mutex`, atomic, or concurrent collection,
and every access goes through that handle. The class is shareable by reference, but it is not deeply
immutable.

There is an important qualification: shareability makes the **reachable object graph** safe to
reach from multiple threads. It does not prove that an arbitrary method is pure. A non-`mut` method
can still perform I/O or take a lock; those operations may interleave, and logical races remain. It
does, however, exclude the unsynchronized mutable state that causes a data race. The rule that closes
the remaining global-state hole is in §5.6: mutable globals and statics must be immutable-shaped or
guarded.

### 3.2 Affine / `once`

An affine value is used at most once in a binding. Transferring it across a thread or channel is
sound only if **nothing outside the moved graph can reach its mutable interior**. Affinity alone
does not establish that condition. A sender can have another alias, a `&T` can exist in a field, a
container can hold the same object, or the receiver can retain a reference that the sender still
reaches through a different path. `once` rules out reuse through the moved binding; it does not rule
out aliasing.

This is why the table says "transfer, if isolated" rather than "transfer." The isolation condition
is the hard part, and §6 treats it separately.

### 3.3 Scoped

A scoped value may not escape its origin. It cannot be sent through a channel or a node boundary
because the receiver can outlive the origin and because the origin is process-local. It can be
borrowed by a child task only when the child is structurally guaranteed to finish before the origin
ends. That is "borrow in scope", not general cross-thread sharing. It also does not by itself prevent
two threads from accessing the same mutable object at the same time; scope controls lifetime, not
mutual exclusion.

### 3.4 Everything else

An ordinary mutable value is not safe to cross any boundary without copying, transfer, or a guard.
The language can reject the direct case, but Java interop, `unsafe`, reflection, and host callbacks
can still publish it. The honest model is: the compiler checks Zeron-level boundaries; the runtime
and the trust boundary document where a host can defeat the check.

### 3.5 Handles and guards inside the shareable row

A synchronization handle is mutable in shape but safe to share because its operations are the
synchronization. It is not deeply immutable, and it is not affine. It participates in the shareable
row through the derived property, while the temporary permission it hands out has its own rules:

| Shape | Across threads | Across channels | Across nodes |
| --- | --- | --- | --- |
| Handle (mutex, atomic, concurrent collection) | Share through the handle | Share the handle in-process | Remote handle, messaging only |
| Guard (an acquired lock or borrow of a guarded cell) | Scoped to the acquiring task | Never | Never |

A mutex is shareable; the *permission to mutate what it protects* is scoped. That distinction is the
whole design: the handle is long-lived and shareable, the guard is temporary and non-escaping. The
derived property in §5.2 is what admits the handle as a field of an otherwise immutable class, so
there is no separate crossing row to add.

## 4. Data-race freedom and its theorem shape

The usual theorem is:

> Every object that is reachable by more than one thread is either immutable, owned by one thread
> at a time, or accessed only through a synchronization discipline.

Each branch maps to a Zeron mechanism:

| Branch | Zeron mechanism | Status |
| --- | --- | --- |
| No writes after publication | Derived `shareable`, with deep immutability as the special case | Immutability derivation exists; guarded fields, the crossing rule, and final-field emission do not |
| One thread at a time | Isolated transfer or a moved value | `once` exists; isolation does not |
| Mutual exclusion | A trusted synchronization handle with safe construction | No surface yet |
| Not shared | Scoped confinement or no escape | Lifetime model exists; thread rules need work |
| Ambient global state | Immutable-shaped or guarded, or the program cannot spawn | Rule proposed in §5.6 |

The theorem is about **conflicting accesses** and **happens-before**. It does not prove absence of
logical races (check-then-act, lost updates, lock-order deadlocks), and it does not make compound
operations atomic. A data-race-free program can still be wrong. Zeron should be explicit about that
boundary: the compiler can promise no low-level data race for the fragment it checks; it cannot
promise that a channel protocol, a lock protocol, or a distributed workflow is correct.

The compiler also cannot inspect every body. Java interop, `unsafe`, host callbacks, and reflective
access are outside the proof. The design should therefore be a **checked island** with a visible
trust boundary, not a claim that all Zeron programs are data-race-free.

## 5. The shareable property: deep immutability is one case

### 5.1 What is already there

[ZEP-0196](../zeps/ZEP-0196.md) derives deep immutability automatically:

- no `mut` method or writable property;
- no field assignment outside construction;
- no escape of `&this` from construction;
- no member or property exposes a mutable view of receiver state;
- every field is deeply immutable by declared type;
- sealed contracts require every implementation; open contracts and imported host types are
  conservatively not immutable;
- generics are conditional (`Box<T>` is immutable exactly when `T` is);
- recursive types use a greatest fixpoint;
- the intrinsic table classifies scalars, `String`, arrays, `&T`, products, sums, newtypes,
  synchronization handles, and host types explicitly.

That is the right seed, but it is not the right final property. A class with a `Mutex<Int>` field
and no other state is safe to share and is not deeply immutable. The crossing boundary should use a
derived property that admits guarded fields, then treat deep immutability as the special case with
no guarded fields.

### 5.2 The derived crossing property

Call the property **`shareable`** for now; the name is provisional. A class is shareable when:

- every stored field is deeply immutable or a **guarded handle** (a compiler-trusted `Mutex`,
  atomic, or concurrent collection);
- no field is written outside construction;
- no `mut` receiver method or writable property mutates the object's own fields; methods may mutate
  state behind a guarded handle, because that mutation is the handle's contract;
- no member or property exposes an unguarded mutable view (`&T`, an array, a raw `Cell`, or a guard
  that can escape);
- the constructor does not accept an alias to unguarded mutable state that is stored in a field;
- every implementation is known for a sealed contract; open contracts and imported host types are
  conservatively not shareable.

The property is a greatest fixpoint over stored field types, contract-required members, and the
member result types that could expose mutable state. Recursive fields are assumed shareable and then
refuted. Generic types are conditional: `Box<T>` is shareable exactly when `T` is; a declaration that
needs the property requires `admits shareable`, the same way `admits immutable` works today.

Deep immutability is the subset where:

- there are no guarded handles, or every guarded handle is unreachable through the public surface;
- no operation can mutate protected state through the object.

The practical difference is:

| Shape | Deeply immutable | Shareable | May be reached from several threads |
| --- | --- | --- | --- |
| `class Reading { let ... }` with immutable fields | Yes | Yes | Yes |
| `class Counter { let count: Mutex<Int>; fn bump() ... }` | No | Yes | Yes |
| `class Cache { let entries: Cell<Map>; ... }` | No | No | No |
| `class Buffer { let data: Array<Int>; ... }` | No | No | No |

A `shareable` type may still have methods that perform I/O, log, or block; that is logical
interleaving, not a data race. A method may also lock a guarded field and mutate its contents. What
it may not do is reach unguarded mutable state through a field, a global, a capture, or an escaped
guard.

The property must not become an unchecked `Send` marker. `admits shareable` is a check against
derived facts, not a promise by the caller. A library that publishes a shareable type exports the
derived fact and its fact-semantics version; a missing or mismatched fact reads as "not shareable."
This is the same decision ZEP-0196 made against reviving `Stable<T>`.

### 5.3 What must become true on the JVM

`Shareable` is a language property. On the JVM it is only a safe-publication property if the emitted
object obeys the Java Memory Model's final-field rules:

- fields of a shareable class should be emitted as `final` where the class-file format allows it,
  including fields that hold guarded handles;
- the constructor must not publish `this` before construction completes;
- the receiver must not be handed to another thread, stored in a static, or captured by an escaping
  closure during construction;
- the handoff must establish a happens-before edge (task start/join, a `j.u.c` queue, a channel, a
  volatile write, or final-field semantics for a properly constructed object).

The first two are language-level obligations that ZEP-0196 already reasons about, but the current
class-file emitter does not mark ordinary class fields `final`: it emits private fields and relies
on source-level write rules. A shareable class has no writes to its own fields after construction, so
final emission is safe for exactly that subset and should be treated as part of the crossing
contract, not as an optimization. Value/product/newtype payload fields are already emitted final;
ordinary class fields are the gap.

Final fields are not a substitute for immutability of the referent. A final field that points to a
mutable object publishes the reference safely but not the object's state. The derivation's
"immutable or guarded handle" condition is what closes that gap: an unguarded mutable referent is
not allowed.

### 5.4 What shareability does not cover

- **Host values.** Imported Java types are conservatively not shareable; a curated immutable or
  synchronized facade is a trust decision, not a derived fact.
- **Lazy caching.** A hidden cache that writes a field after construction disqualifies the type. A
  safe cache must be a guarded handle or an immutable snapshot published atomically, not a "benign"
  data race.
- **Arrays and mutable containers.** `Array<T>` is not shareable even when `T` is; a shared array
  needs a guard or a frozen/copy boundary.
- **Function values with captures.** Function values are not classified by type derivation today;
  captures are not part of the function type. §5.5 treats them separately.
- **Logical races.** A shareable object can still lose updates, deadlock, or observe stale
  application state. The property only rules out low-level data races on the reachable graph.
- **Host callbacks and `unsafe`.** These can publish anything; they are outside the checked island.

### 5.5 Function values and job payloads

A function value is the missing crossing case. Spawning a task, sending a job to a worker, and
shipping a named entry point all need to know what a closure captures. Today the capture set is not
part of the function type, so a field or parameter of function type cannot be trusted.

The explorable surface is an `immutable` qualifier on function types and lambda literals:

```zeron
fn submit<T>(executor: &Executor, job: immutable () -> T): Task<T, Never>;

let job: immutable (Reading) -> Summary = (reading) => summarize(reading);
```

The qualifier is checked at the closure creation point and at every assignment:

- no `&T` parameters or mutable receiver;
- no mutable captures, no `scoped` captures, and no captures of `Cell` or raw arrays;
- every capture must itself be shareable or immutable;
- the function value is shareable, so it may be passed to a child, stored in a shareable field, or
  sent in-process as long as the receiving operation demands the qualifier;
- the body may still perform effects on guarded state, I/O, or logging. The qualifier promises
  capture safety, not purity.

This is not the same as the `immutable` property of a class. It is an attribute on a function type,
like `scoped` and `once` are attributes on bindings, and it should be exported in the API index as a
function-type qualifier. A function value that does not carry it can still be used locally or moved
under a separate isolation rule; it cannot cross a boundary that demands capture safety.

The distribution payoff is concrete. If a call site demands `immutable (A) -> B` and a wire codec
for the captures, a closure can be represented as a deterministic lifted entry index plus
wire-checked captures. The call site's type is what makes "no implicit closure serialization"
enforceable: without the qualifier and the codec, serialization is rejected rather than guessed
from the object graph. The identical-artifact handshake then verifies that the entry index means the
same code on both nodes.

The open question is whether the qualifier belongs on the function type, on the lambda's capture
list, or both. The important constraint is that it must be visible in a signature; a property known
only at the lambda literal cannot be relied on by a generic job API.

### 5.6 Global state

The remaining hole in the "immutable values are safe to share" argument is ambient global state. A
non-`mut` method on an immutable object can still read a mutable static, a top-level `let mut`, or a
`Cell` in a module. Purity would close the hole, but it is much stronger than the crossing model
needs and would drag the concurrency arc into the verification arc.

The cheaper rule is:

> Any mutable global or static reachable from a concurrent program must be immutable-shaped or a
> guarded handle.

Consequences:

- a top-level immutable `let` is fine;
- a top-level `Mutex` or atomic is fine; access goes through its operations;
- a top-level `Cell`, `Array`, mutable map, or `let mut` binding is rejected when the program can
  spawn, send, or receive;
- class `static` fields follow the same rule;
- a library exports the crossing classification of its globals in the API index; a host static from
  Java is opaque and treated as unguarded unless a curated facade says otherwise.

The check can be program-level (reject the first `spawn`/channel operation when an unguarded mutable
global is reachable) or package-level (reject the declaration outright in a concurrent profile). The
first is more permissive and lets a single-threaded program keep ordinary globals; the second is
easier to explain. Either way, the rule is about global declarations, not about proving every method
pure.

A method that reads a guarded global must still acquire its guard. A method that reads an immutable
global is safe. A method that calls `println` may interleave with other output, but that is not a data
race on Zeron state. This is enough for the data-race theorem without a purity proof.

## 6. Tier two: `once`, isolation, and the Pony comparison

### 6.1 What `once` actually is

[ZEP-0222](../zeps/ZEP-0222.md) defines `once` as a binding mode:

- a value produced by a `once` context may initialize an immutable `let` binding;
- the binding starts unconsumed;
- a consuming operation marks it consumed, and every later use is rejected;
- moving with `let b = a` consumes `a`;
- fields, properties, globals, array elements, scoped values, and captured variables are not movable;
- consumption is local to a callable and is not inferred from a textual use count;
- `borrow` observes without consuming;
- branches and loops make the analysis conservative.

The "captured variables are not movable" rule is about ordinary closure capture: a capture is an
alias, not a move, so moving it would leave the original binding usable. It does not forbid an
explicit move into a structured child. A spawn form that says `move tx` consumes the binding at the
spawn site and gives the child a fresh local binding; that is a move, not a capture. §12.3 develops
the surface, and the appendix uses it.

That is an **affine use discipline**. It is not object uniqueness, not linear ownership, and not a
proof that no other alias exists.

### 6.2 The `iso` comparison

Pony's `iso` is a reference capability with a stronger invariant: an `iso` reference is the only
external reference to its object graph, and when it is consumed the receiver obtains the same
isolation. Gordon et al. make a related argument for uniqueness and reference immutability: unique
references can be transferred, while immutable references can be shared, and the combination gives
safe parallelism without a global lock.

Zeron's `once` is closer to "this binding may be used at most once" than to "this reference is the
only path into the graph." The differences matter:

| Question | Pony `iso` | Zeron `once` |
| --- | --- | --- |
| Is there another alias? | No, by capability discipline | Not asked |
| Can the sender retain a path? | No | Yes, through another binding or field |
| Does a move transfer uniqueness? | Yes | Only the binding; not the graph |
| Is the rule checked interprocedurally? | Yes, through capabilities | No, local moved set |
| What happens on abandonment? | Runtime/GC handles reachability | No static guarantee; runtime backstop needed |

So the answer to "is `once T` isolation or just a single-use binding?" is: **just a single-use
binding.** It is the consumption half of a transfer, not the isolation half.

### 6.3 How Zeron could represent "nothing else reaches this graph"

There are four credible options.

**A. Immutable-only transfer.** Do not transfer mutable graphs at all. A channel can send deeply
immutable values by reference (in-process) and by value (remote). A `once` sender binding can be
consumed to close a channel, but the payload is immutable. This is the smallest sound slice and the
recommended first one.

**B. Derive an `isolated` property.** Add a property analogous to deep immutability, but for
"no external mutable alias reaches this object graph." A first slice could restrict it to a freshly
constructed root whose mutable fields are not exposed by `&`-returning members, whose constructor
does not receive shareable mutable aliases, and whose static type contains no `&T`, array, function,
or host value. That is deliberately narrow. The derivation is harder than immutability because it is
an existential/alias property; the compiler must reason about construction and escape, not only
field types. It is a real language extension, not a hidden mode of `once`.

**C. A `unique`/`iso` declaration mode with a checked construction discipline.** The programmer marks
a type or a constructor as isolated, and the checker enforces the conditions. This is more
expressive than B but starts to resemble an ownership system, which Zeron has deliberately avoided.
It should be justified by a concrete need, not by analogy to Rust.

**D. Runtime isolation checking.** Maintain ownership tokens or a handoff registry, and panic on a
second access. This can serve as a backstop, like the one-shot continuation lifecycle, but it is not
a static safety proof and it adds runtime cost and failure modes. It is useful for `unsafe` wrappers,
not as the primary semantics.

The design should not smuggle B, C, or D into the meaning of `once`. If a future `isolated` property
lands, a `transfer<T>` bound can require it. Until then, a channel that accepts mutable payloads
should say "this operation is only safe if the caller has established isolation" only in an
`unsafe` API, not in checked code.

### 6.4 Where affinity still pays

Even without isolation, `once` is useful:

- closing a channel endpoint is a consuming operation;
- handing an endpoint to another task consumes the sender's binding through an explicit move-capture;
- a one-shot protocol token (a reply slot, a cancellation token, a lease) can be consumed exactly
  once;
- a channel's `send` can consume an affine *message wrapper* even when the payload is shared
  immutable data.

The important correction is that a send should not be sold as "the sender's binding is consumed, so
the send is safe." Consuming the sender's binding is necessary for a move; it is not sufficient for
isolation. It is also not sufficient to make ordinary capture a move: a closure capture is still an
alias. Only a dedicated move-capture form may consume the binding.

## 7. Tier three: scoped values and structured lifetime

### 7.1 Borrow in scope

A scoped value has an origin and may not escape it. A child task can use one only when the child is
guaranteed to finish before the origin ends. Structured concurrency supplies exactly that guarantee:
a `ConcurrentScope` is closed before its enclosing `using` block exits, and closing joins or cancels
every task.

That gives a narrow cross-thread rule:

- a scoped value may be captured by an **inline** child body whose scope is statically the enclosing
  structured scope;
- the child must be joined or cancelled before the origin ends;
- the capture may not be stored, returned, sent through a channel, or moved to a non-structured task;
- the child may not let the value escape through another closure or a field.

The current `scoped` model rejects capture by escaping closures. A structured spawn is a special
case where the closure is known not to escape the scope. That needs a spawn form that is syntactically
tied to its scope, in the same spirit as resource blocks, rather than an arbitrary function value
passed to `start`.

### 7.2 Lifetime is not synchronization

This is the most important composition test in the whole arc. Suppose a `Store` effect's handler owns
a `Cell<Map>`. A child inside the same structured scope captures a `scoped` view of the cell. The
child and the parent are now both allowed to use the cell, and `scoped` does not prevent them from
doing so concurrently. The result is a data race even though the lifetime is sound.

The correct rules are:

- if the child uses the **effect**, the handler runs on the owning thread (or under a scheduler that
  serializes it), and the cell stays private to the handler;
- if the child captures the **cell directly**, the cell must be a synchronization handle (a mutex or
  an atomic), or the capture must be rejected;
- structured lifetime prevents use-after-free, not concurrent access.

This is why `scoped` and effects compose only when the effect boundary is respected. The cleanest
model is: the handler owns its state; clients hold a capability to perform operations, not a raw
reference to the state. A capability can be passed explicitly to a child; the raw cell cannot.

### 7.3 Channels and nodes

A scoped value cannot cross a channel because the receiver may outlive the origin, and it cannot
cross a node because the origin token is process-local and not serializable. Even a "send and wait
for acknowledgement" protocol is not enough: the receiver may retain the value after the
acknowledgement unless the type system tracks the return path. Scoped borrowing across a node is a
different feature (a distributed lease or session), not a case of the local `scoped` attribute.

## 8. The guarded tier: mutable shape, safe sharing

### 8.1 Why a separate tier is needed

A counter, a cache, a connection pool, and a work queue are mutable and must be shared. Deep
immutability cannot express them, and `once` cannot express them because they are used repeatedly.
The only sound option is to make the synchronization operation the interface.

### 8.2 Shape of the surface

Illustrative, not proposed syntax:

```zeron
class Mutex<T> {
    public fn lock(): scoped Guard<T>;
    public fn withLock<R>(body: (scoped &T) -> R): R;

    public constructor ofImmutable<T admits immutable>(value: T): Mutex<T>;
    public constructor from<T>(build: () -> T): Mutex<T>;   // build is an inline fresh-creation block
}

class AtomicInt {
    public fn get(): Int;
    public mut fn increment(): Int;
    public mut fn compareAndSet(expected: Int, update: Int): Boolean;
}
```

The handle is shareable. The guard is scoped to the acquiring block and cannot escape, be captured by
an escaping closure, be sent through a channel, or be stored. `withLock` is the safer primitive
because it makes the guard's lifetime lexical; `lock()` plus a `using` block is the lower-level form.
A guard may expose `&T` only through scoped operations; a plain `&T` that escapes the guard would
defeat the whole design.

The mutex itself must not be deep-immutable by derivation: its state changes. It is shareable because
the compiler knows the synchronization contract, not because its fields are immutable. ZEP-0196's
intrinsic table already calls out synchronization handles as "shareable but not immutable"; this
document is where that distinction becomes a crossing rule.

### 8.3 Construction is an isolation problem

The guarded tier is not independent of isolation. `Mutex<T>.new(init)` is only sound if nothing
outside the mutex still holds an alias to `init`'s mutable state. If the caller passes a `Cell` that
another thread can reach, the mutex protects one path, not the object graph.

The cheap first deliverable is to make the protected state **inside** the mutex:

```zeron
let counter = Mutex.from { Cell.new(0) };
```

`Mutex.from` takes an inline block that constructs the protected value. The block may capture only
deeply immutable values or values moved into it; it may not capture a `Cell`, an array, a mutable
global, or a `&T`. The resulting state has no external alias because it did not exist before the
block ran. `Mutex.ofImmutable` is the other safe constructor: an immutable value may be shared with
the mutex without an ownership question.

`Mutex.new(existingMutableValue)` is therefore either rejected or `unsafe`. It is the same isolation
problem as a mutable channel payload, hidden inside a constructor. The first slice should avoid it,
and the open question of a general `isolated` property should not be allowed to leak into the
"Mutex is safe" claim.

This gives the guarded tier a small, honest construction story:

| Constructor | Requires | Why it is sound |
| --- | --- | --- |
| `Mutex.ofImmutable(value)` | `T admits immutable` | Immutable state has no mutable alias problem |
| `Mutex.from { ... }` | Inline block with no mutable captures, fresh result | Protected state is created inside and never aliased |
| `Mutex.new(existingMutableValue)` | `unsafe` or a future `isolated` proof | Rejected in checked code until isolation exists |

The same rule applies to concurrent collections and to a user class with a `Mutex` field: the field
must be initialized through a safe constructor, and the class must not retain another alias to the
protected state.

### 8.4 Who may assert it

The marker must be a **compiler-known fact**, not a user promise. Three levels are possible:

1. **Compiler intrinsic.** `Mutex`, `AtomicInt`, `AtomicReference`, and curated concurrent
   collections are recognized by the compiler and exported in the intrinsic table. Their methods are
   the only public operations.
2. **Audited standard-library metadata.** A library type may declare a synchronization contract, but
   the fact is carried in signed/verified metadata and the declaration is reviewed like an
   intrinsic. A consumer treats missing or untrusted metadata as "not shareable."
3. **`unsafe` wrapper.** A user wraps a Java concurrent type and asserts that the wrapper is safe.
   The wrapper's methods are opaque; the compiler does not attempt to verify the claim. This is the
   escape hatch, not the default.

What should **not** happen is a general `shareable` declaration that any class can assert. That
would repeat the `Stable<T>` mistake: an unchecked promise that silently invalidates every
consumer's safety argument.

### 8.5 The open questions

- Is a lock reentrant, non-reentrant, or configurable? Reentrancy makes deadlock analysis harder but
  matches Java monitors.
- Does a lock poison on failure, as Rust's `Mutex` does, or stay usable? Poisoning is useful for
  invariants but adds a failure path to every lock.
- Are guards `scoped` values, `borrow` parameters, or a new mode? The existing scoped/borrow model can
  probably express them, but the interaction with `withLock` needs a concrete design.
- Are atomics a closed set of scalar operations, or a generic `Atomic<T>` with compare-and-swap on
  references? A closed set is easier to verify and port; a generic one needs identity semantics and
  ABA reasoning.
- Do concurrent collections admit `T` that is merely shareable, or must `T` be immutable for iteration
  and snapshot views? A concurrent map can hold a mutable value safely only if every access is through
  the map's operations; exposing an element by reference defeats it.

## 9. The JMM contract

### 9.1 Safe publication is a handoff property

Java's final-field semantics give a strong guarantee: if an object is properly constructed and `this`
does not escape, a thread that sees a reference to the object sees the initialized final fields,
even without synchronization. The guarantee does not extend to non-final fields, to mutable objects
reachable through final fields, or to a constructor that leaks `this`.

But a Zeron program should not rely on "seeing a reference through a data race" at all. Every
crossing should go through a happens-before edge:

| Handoff | Happens-before source |
| --- | --- |
| Task start | `Thread.start` / executor submission |
| Task join | `Future.get` / join / scope close |
| Channel send/receive | The channel's queue or lock protocol |
| Concurrent collection | The collection's documented operations |
| Shared immutable value | Final-field freeze plus a proper handoff |
| Raw `Cell` | None; not safe |

`ConcurrentScope` should document and test that task start and join provide the edge. A channel must
use a `j.u.c` queue or equivalent lock/volatile protocol; a channel implemented over a plain array
plus a sleep loop would not satisfy the contract.

### 9.2 What the compiler should promise

For a derived shareable class:

- fields are `final` in the emitted class file, including fields that hold guarded handles;
- `this` does not escape construction;
- the canonical constructor completes before the value is published;
- the type's derived fact is exported with its version.

A deeply immutable class is the special case with no guarded fields.

For a mutable transferable value (if isolation lands):

- the handoff provides a happens-before edge;
- the sender has no remaining alias into the moved graph;
- the receiver does not obtain a mutable alias to an object the sender still owns.

For a guarded value:

- the handle's operations are the only way to reach the protected state;
- guards are scoped and cannot escape.

The last two are much stronger than anything the current compiler promises. They should be stated as
future obligations, not as today's behavior.

### 9.3 Other backends

The language property should be "safe under the target memory model", not "safe because of the JMM."
A Wasm threads backend, a JS single-threaded backend, and a native backend each need their own
mapping. The JVM is the reference because it is the first backend and because its memory model is
well specified. A backend that cannot provide the required handoff semantics must reject the
feature or provide a different guarantee; it must not silently weaken the language contract.

## 10. Channels

### 10.1 Payload tier

A channel's send signature should carry the crossing rule, not hide it. Two designs are plausible.

**Design A: one channel type with an admissibility bound.**

```zeron
class Chan<T>;

fn send<T admits shareable>(ch: &Sender<T>, value: T);
fn sendMoved<T admits isolated>(ch: &Sender<T>, value: once T);
```

**Design B: separate channel types for sharing and moving.**

```zeron
class SharedChan<T admits shareable>;
class MoveChan<T admits isolated>;
```

Design A keeps one endpoint family but conflates two very different runtime strategies: sharing a
reference versus transferring ownership. Design B makes the strategy visible in the type and avoids
a single `send` whose meaning depends on a bound. The exploration recommendation is B or a variant
with an explicit mode argument, because "share" and "move" have different failure modes and different
remote behavior.

The bound must not be a single `transferable` that means "shareable or isolated." Those are not the
same property, and code that handles one should not accidentally accept the other. `shareable`
already covers immutable and guarded values; isolation is the separate mutable-transfer branch. If a
unified bound is desired for ergonomics, it should be a sum of capabilities with an explicit branch,
not a boolean marker.

### 10.2 Endpoints are affine

A channel is opened as one object and split into a send half and a receive half. Splitting consumes
the channel; the halves are moved rather than copied. `close` consumes the sender. A receive half
observes end-of-stream after all senders close.

The natural mapping to Zeron is:

- `Chan<T>` is consumed by `split`;
- `Sender<T>` and `Receiver<T>` are `once` bindings;
- `send` takes `borrow &Sender<T>` and does not consume it, so many sends are allowed;
- `recv` takes `borrow &Receiver<T>` and does not consume it;
- `close` takes `once Sender<T>` and consumes it;
- an endpoint cannot be duplicated because no clone operation is exposed and a `once` binding cannot
  be passed to an ordinary reusable parameter.

This uses `borrow` for repeated use and `once` for the consuming close, which is exactly the
distinction ZEP-0222 already draws. The endpoint is affine in the protocol sense, not "one send and
then dead."

Handing an endpoint to a child task is the place where the model needs a new form. An ordinary
closure capture is an alias; it must not consume the parent's binding, and if it did the parent
would still have a path. A structured spawn therefore needs an explicit **move-capture**:

```zeron
let (tx, rx) = split(...);
scope.startInline(move tx) { sender -> ... };
// `tx` is consumed here; the child owns `sender` and nothing else aliases it.
```

The child gets a fresh local binding with the endpoint's affinity. The parent cannot use `tx` after
the spawn, and the child's `close(sender)` consumes the child's binding. This is a move, not a
capture, and it should be expressed syntactically so the moved set is obvious. Passing the endpoint
as a normal parameter to the spawned body is the other acceptable form; the rule is that the handoff
must consume the parent binding and create a new one in the child.

The same rule applies to passing an endpoint to an ordinary helper: the helper parameter must be
`once` if it takes ownership, or `borrow` if it only sends or receives. A plain reusable
`Receiver<T>` parameter would let the caller keep using the endpoint after the helper returns. That
is exactly why the appendix's collector takes `once Receiver<Reading>` and is called with
`move rx`; a `borrow` parameter would be right only if the caller retained and closed the endpoint.

The channel's internal queue is a synchronization handle even when the endpoints are affine. It is
shared by both halves and its operations establish the happens-before edge. That is the same
trusted-handle fact described in §8.4, so channels cannot be built before the handle mechanism
exists; the stage order in §15 lands the handles first and the channel API after them.

The subtlety is that `once` is still not linear. A sender can be abandoned without closing. That is
a resource leak, not a memory-safety bug, but it can leave a receiver blocked forever. Structured
scopes, `using`, cancellation, and a runtime close-on-scope-exit backstop are needed. The compiler
should not pretend it can prove that every endpoint is closed.

### 10.3 Bounded by default

A channel has a capacity. The default should be bounded and small; an unbounded channel should be an
explicit choice, because unbounded queues turn backpressure into memory exhaustion.

Three send behaviors are possible:

- **Block** until there is room. Natural under structured concurrency on virtual threads; it makes
  backpressure the default.
- **Fail** with a `Full` result or effect. Useful for latency-sensitive code and for protocols that
  prefer shedding load.
- **Drop** or replace. Useful for telemetry and latest-value channels; dangerous as a default.

The first slice should block by default, expose non-blocking `trySend`/`tryRecv`, and require an
explicit policy for drop/replace. Close semantics need the same precision: what happens to buffered
messages, what a send after close does, and whether close is idempotent. A reasonable default is that
close drains or rejects according to a documented policy, and a send after close is an error rather
than a silent drop.

### 10.4 Multiple senders and multiple receivers

A single-producer/single-consumer channel is the easiest to reason about and the best first slice.
For multiple producers, either:

- the channel is internally synchronized and its endpoints are shareable (not `once`), with
  reference-counted close; or
- the user serializes access through one owner and passes messages to it; or
- the library provides an explicit `cloneSender` operation with a matching close count.

These have different close semantics and different backpressure behavior. The design should choose
one for the first slice and state it, rather than letting a generic `Sender` be copied implicitly.

### 10.5 Session types

Affine endpoints are the first step toward session types. A session type describes a protocol:
send an `Int`, then receive a `String`, then close. Honda et al. and the Rust `session-types` line of
work show how typestate can check protocols, not just payloads. Zeron's `once` bindings and generic
endpoint states could encode a small protocol:

```zeron
// illustrative: the endpoint's type parameter advances with each operation
let s0: Sender<Int, Open> = ...;
let s1: Sender<String, AwaitingReply> = send(s0, 42);
```

This is a substantial extension. It requires linear or affine endpoint state, a way to express
protocol choice (`offer`/`select`), and a runtime backstop for abandonment. It is worth keeping in
mind because it changes the channel design, but it should not be a prerequisite for a safe payload
channel. The first milestone is "the payload crosses safely"; the second is "the protocol is
well-typed."

## 11. Channel operations as an effect

### 11.1 The appeal

Channels as ordinary library calls over blocking virtual threads are simple and fit ZEP-0112. But an
effect-based channel has real advantages:

- the scheduler is a handler, so blocking, non-blocking, and deterministic test schedulers share one
  surface;
- channel operations appear in the effect row, so a function that may block is visible;
- a distributed runtime can forward `(operation, arguments)` to a remote handler while keeping the
  continuation local;
- a non-blocking runtime can suspend instead of consuming a virtual thread.

OCaml 5's effects and Koka's effect handlers are the obvious reference points. Zeron already has
nominal carriers, rows, response types, and tail-resumptive handlers, so the surface is plausible.

### 11.2 The costs

- Every sender's row gains `Chan<T>`; this is the color problem in a different form, although it is
  abstractable by handlers.
- A blocking receive is a general resumable operation if the handler must wait for a value. ZEP-0119
  restricts cross-thread resumption in v1; the handler must run on the owner thread, and a callback
  must wake it.
- The handler stack is dynamically scoped. A child task does not automatically inherit it (§12), so
  a channel effect in a child has nowhere to go unless the child is given a handler or the effect is
  captured and re-raised at join.
- Handler dispatch and continuation capture have costs; the continuation document already measured
  per-pull costs and rejected some backends for generator yields.
- Backpressure and close semantics become part of the effect contract, not just a library detail.

### 11.3 Recommendation

Start with **library channels** over `ConcurrentScope` and a `j.u.c` queue. The blocking virtual
thread is the suspension mechanism, which is already shipped and has no descriptor cost. Then add an
effectful channel layer over the same runtime when a concrete need appears: a non-blocking scheduler,
a deterministic test runtime, or a distributed forwarding model. Do not make the effect the only
channel API before its resumption and handler-inheritance semantics are settled.

This mirrors the continuation decision: use the simple blocking path where it works, and keep the
effectful path for the cases that justify its cost.

## 12. Spawn, handlers, and confinement

### 12.1 Three inheritance models

A spawned child can relate to its parent's handlers in three ways:

1. **Inherit the handler stack.** The child sees the same dynamic handlers. This is convenient but
   dangerous: handler state is now reachable from two threads, and the handler's owner-thread
   assumptions are broken. It also makes a `Store` cell concurrently accessible unless the handler
   itself synchronizes.
2. **Start empty; capture effects at the boundary.** This is the ZEP-0112 model. The child's raised
   effects are captured as the task outcome and re-raised at the join. The parent handles them after
   the child finishes, not while it runs. This is safe but not interactive.
3. **Pass capabilities explicitly.** The child receives the handles it needs: a channel endpoint, a
   read-only snapshot, a remote service reference, or a `Mutex` handle. This is the Eio/Pony style:
   capabilities are values, not ambient dynamic scope.

The recommendation is **(2) as the default, with (3) for interaction**. A child may raise effects;
they cross the boundary as captured outcomes. A child that needs to interact with a service while it
runs gets an explicit capability. Structured lifetime gives the child a place to live; it does not
give it the parent's handlers.

### 12.2 Confinement across spawn

A `scoped` value is confined to its origin. A child can use one only if it is structurally inside
the same origin. That is a lifetime rule, not a capability rule. The `Store` example shows the
difference:

- the handler owns a `Cell<Map>`;
- the child either performs `Store` operations (handled by the owning handler, serialized) or receives
  a `Mutex<Cell<Map>>` capability;
- a raw `scoped &Cell<Map>` capture is rejected, because it would let the child mutate the cell
  concurrently with the handler.

If the child is inside the structured scope and the cell is only touched by the handler, the effect
path is safe. If the child directly touches the cell, the cell must be a synchronization handle. The
`scoped` attribute answers "where may this value go?"; the guarded tier answers "who may touch it at
the same time?"

### 12.3 Structured spawn: scoped borrow and move-capture

The practical shape is a scope-bound block, not an arbitrary stored lambda:

```zeron
using (scope = ConcurrentScope.open()) {
    scope.startInline {
        let total = compute(scopedInput);   // scoped borrow allowed inside the scope
        send(resultChannel, total);         // explicit shareable capability
    }
}
```

The inline form lets the compiler see the capture set and tie it to the scope. A stored
`() -> T` value passed to a generic `start` cannot prove that the closure does not outlive the
origin. The resource-block precedent already uses an inline receiver-lambda for exactly this reason.
The same rule should apply to scoped captures in tasks.

The other form is an explicit move-capture, which is how an endpoint is handed to a child:

```zeron
using (scope = ConcurrentScope.open()) {
    let (tx, rx) = split(...);
    scope.startInline(move tx) { sender =>
        for (reading in source) send(sender, reading);
        close(sender);
    };
    collect(move rx, sink);
}
```

The two forms answer different questions:

| Form | Binding effect | Use |
| --- | --- | --- |
| ordinary inline capture | Child borrows within the scope; parent keeps its binding | `scoped` values, immutable snapshots, shareable handles |
| `move` capture | Parent binding is consumed; child gets a fresh binding | Affine endpoint, one-shot token, job payload ownership |
| `immutable` function value | Shareable closure with checked captures | Stored job, executor submission, remote entry point plus captures |

A normal capture is not a move and must not be treated as one. The move form is a small extension to
structured spawn, not a relaxation of lambda capture, and it should update the parent's moved set at
the spawn expression. The child's parameter is then an ordinary local with the appropriate affinity;
`close(sender)` consumes the child's binding, not the parent's.

If the child body is inline, the compiler can check scoped borrows and move-captures together. If the
body is stored as an `immutable () -> T`, it cannot carry a `scoped` capture, because the function
may outlive the origin even if this particular scope does not. That is the right restriction: scoped
borrowing is for inline structured work; shareable job payloads use the immutable qualifier.

## 13. Distribution

### 13.1 Code identity is the first problem

A remote call needs to execute code on another node. The JVM does not solve code identity: class
names, versions, and class loaders can differ, and shipping code is a security and versioning
problem. The options are:

| Option | What it requires | Fit |
| --- | --- | --- |
| Require identical deployed artifacts | A hash of the artifact and API metadata, verified at connection time | Best first step for controlled deployments |
| Ship class bytes | A class loader, bytecode verification, compatibility, and a large trusted surface | High risk; not a language feature |
| Named entry points + serialized captures | An entry-point registry, a code version, a wire format, and a handshake | Recommended |

The third option is the Cloud Haskell static-pointer approach: a remote closure is
`(entryPointId, codeVersion, captures)`, not arbitrary code. Spark's implicit closure serialization
is the cautionary tale: it captures more than the programmer expects, fails late, and couples
behavior to object graph shape. Zeron should not serialize closures implicitly.

The type-level precondition is §5.5's `immutable` function value: the call site demands a checked
capture set, and only such a value can be lowered to a deterministic entry index plus wire-checked
captures. Without the qualifier, a function value has no declared wire shape and is rejected rather
than guessed from the object graph. The handshake then verifies that the entry index means the same
code on both nodes; the index alone is an optimization, not an identity proof.

A connection handshake should compare:

- the entry-point set and its shape hash;
- the code/artifact version and the standard-library API version;
- the wire-format/schema version for every exchanged type;
- a capability or trust decision for the node.

A mismatch is a loud connection error, not a best-effort deserialization. This is the same principle
as the API index: source API and platform ABI are separate, versioned, and checked.

### 13.2 Wire shape derived from declared shape

A value that crosses a node boundary is serialized by value. The wire format should be derived from
the declared type shape, with an explicit codec/`Wire` witness for host or opaque types:

- products and data classes: fields in declaration order, with names and types;
- sums and newtypes: case tags and payloads;
- deeply immutable classes: their exported fields, if they are public enough to reconstruct;
- collections: element codec plus length;
- scalars and `String`: canonical encodings.

Types that cannot cross by value:

- `&T` and any mutable view;
- `scoped` and `once` bindings (a `once` payload can be consumed and serialized, but the binding
  itself is not a wire type);
- channels, mutexes, atomics, actors, and other identity-bearing values (they become remote handles);
- function values, unless represented as a named entry point plus captures;
- host values without a trusted codec.

Schema evolution is the hard part. A hash of the declared shape turns a silent mismatch into a loud
one, but it also rejects compatible changes. A workable rule is:

- each wire type has a stable name and a schema version;
- a shape hash is carried in the message header and checked against the receiver's expectation;
- additive optional fields with defaults are the only compatible change in the first slice;
- removing, reordering, or retyping a field is a new version, not an implicit change;
- the compiler never infers a codec from a class file alone; the codec is declared and exported.

### 13.3 Remote effects as RPC forwarding

A remote effect is a natural distribution primitive. The `perform` site sends `(effect identity,
arguments)` to a handler on another node; the handler returns a response; the continuation stays
local. This keeps resume one-shot and avoids shipping a captured stack.

The effect row becomes the protocol boundary:

```zeron
fn lookup(id: Id): User performs RemoteDb, NetworkFailure;
```

The local handler forwards the operation, awaits the response, and resumes locally. This is much
simpler than serializing a continuation, and it composes with the existing handler model. It also
makes the failure model explicit: `NetworkFailure` and `Timeout` are in the row, not hidden behind a
transparent remote call.

The limitation is that only the operation and arguments travel. A handler that needs to call back
into the caller's local state must do so through another message, not by shipping a closure.

### 13.4 Identity-bearing values become remote handles

A channel, mutex, actor, or cown cannot cross by value: its identity is the point. It should become a
remote handle that permits messaging only. Pony's `tag` capability is the right analogy: the holder
can send messages but cannot read or mutate the remote state directly.

```zeron
// illustrative: a remote service reference, not a local object
let service: Remote<StoreService> = connect(node, StoreService.entry);
service.put(key, value);   // a message, not a local field write
```

The handle should not pretend to be a local `&Store`. It has no synchronous property access, no
transparent aliasing, and no local `scoped` guard. It has operations with explicit failure and
latency. A local channel endpoint handed to another node is either a remote handle to a queue service
or a serialization error, not a transparent `Sender`.

### 13.5 Partial failure and operation-level idempotency

Distributed systems fail partially:

- a timeout does not mean the operation did not happen;
- a duplicate delivery is normal;
- a node can disappear with state that was never acknowledged;
- a retry can duplicate a side effect;
- a response can arrive after the caller has given up.

The type system can make these failures visible as effects, but it cannot make the underlying
uncertainty disappear. The default delivery model should be **at-least-once**, with explicit
idempotency or deduplication for retries. Exactly-once is a protocol property built from
at-least-once delivery plus durable deduplication state, not a language guarantee.

Retry safety belongs to the **operation**, not to the function that calls it. `enrich` in §20.4 is
not pure, but its `RemoteLookup` operation is naturally idempotent and may be retried safely. A
`RemoteIncrement` operation is not idempotent unless it carries a deduplication key. Attaching
retry-safety to `pure` on the enclosing function is both too strong and at the wrong granularity:
`pure` says the function has no effects, while retry safety says repeating this effect is harmless.

The natural surface is an idempotency marker on the effect operation, or an `Idempotent<E>` witness
consumed by the retry library:

```zeron
effect RemoteLookup is idempotent {
    public property sensor: String;
}

effect RemoteIncrement {                 // not idempotent by itself
    public property key: IdempotencyKey; // the key is what makes retries safe
    public property delta: Int;
}

fn withRetries<T, E admits idempotent>(op: () -> T performs E): T performs E, Timeout;
```

The marker or witness states a behavioral contract: repeating the operation with the same arguments
is equivalent to performing it once. It can be declared by the effect's author, checked for a
library-provided effect, or supplied as a witness when the operation is known idempotent. The effect
witness machinery ([design-document-15](design-document-15_type-class-witnesses-and-generic-bounds.md))
is a natural home because this is exactly a behavioral property that a type cannot infer from shape.
A deduplication key is the runtime complement for operations that are not naturally idempotent.

The design should therefore expose, not hide:

- `Timeout`, `NetworkFailure`, `NodeLost`, and `ProtocolError` as effects;
- an explicit retry policy, not an implicit retry inside the transport;
- an `idempotent` marker or witness on the operation, plus an idempotency/deduplication key where
  the operation has side effects;
- a supervisor/restart model outside the core language.

`pure` remains useful for verification (design-document-24), but it is not required for retry
safety and should not be used as a proxy for it.

## 14. The five questions

### 14.1 Is `once T` isolation or just a single-use binding?

A single-use binding. It prevents the moved binding from being used again, but it does not ask
whether another alias reaches the object graph. It is necessary for a transfer and not sufficient
for a safe transfer of mutable state. Isolation needs a separate derived property (or a checked
`unique`/`iso` mode) before Zeron can claim Pony-like transfer.

### 14.2 What marks a mutable shape as safe to share, and who may assert it?

A compiler-known synchronization contract on a `Mutex`, atomic, or concurrent-collection type. The
handle is shareable; the guard or operation is scoped. The fact comes from a compiler intrinsic or
audited library metadata. A user-asserted `shareable` modifier is not acceptable; `unsafe` can wrap
a host concurrency primitive, but the wrapper remains opaque and is not a checked language fact.

The handle is only half the answer. Its construction must not retain an alias to the protected
state: `Mutex.ofImmutable` and fresh creation such as `Mutex.from { Cell.new(0) }` are safe;
`Mutex.new(existingMutableValue)` needs isolation or `unsafe`. The derived `shareable` property is
what lets a user class with a `Mutex` field cross, even though it fails deep immutability.

### 14.3 Which primitive is primary: channels, actors/cowns, or structured tasks?

Structured tasks are primary because they already exist and they own lifetime, cancellation, and
join. Channels are the data path and should be the second layer. Actors and cowns are scheduling or
ownership models built on tasks and channels; they should not be the first primitive. Verona's
regions and cowns are a serious alternative for avoiding data races, but they imply a different
ownership model and a different runtime, not a small addition to the current language.

### 14.4 Do handlers inherit across spawn, or are capabilities passed explicitly?

Handlers do not inherit as a dynamic stack. Effects raised in a child are captured at the task
boundary and re-raised at the join, as ZEP-0112 specifies. A child that needs to interact while it
runs receives an explicit capability: a channel endpoint, a mutex handle, a read-only snapshot, or a
remote service reference. Structured lifetime is not dynamic scope.

### 14.5 Does the compiler promise final fields and safe publication for shareable types?

Not today. The derivation identifies the classes whose fields could be final, but the ordinary class
field emitter does not mark them `final`. That should become part of the crossing contract, and it
applies to shareable classes—including those with guarded-handle fields—not only to deeply immutable
ones. Safe publication is a property of the handoff: task start/join, channel send/receive, or a
`j.u.c` operation must provide a happens-before edge. The compiler should require the edge and the
runtime should test it; the compiler should not imply that an arbitrary shared reference is safely
published.

## 15. A staged path

### Stage 0: make the crossing property JVM-sound

- Emit `final` fields for classes that derive shareable—initially exactly the derived-immutable
  ones—and add `javap`/JMM tests.
- Document and test the happens-before edges in `ConcurrentScope` start, join, and cancel.
- Audit the intrinsic table and the API-index facts for crossing use.
- Add negative tests: mutable class, array field, `&`-exposing member, lazy cache, open contract,
  host type.

No language syntax changes. This stage is worth doing even if no other stage ships.

### Stage 1: define the derived `shareable` property

- Specify the greatest fixpoint over stored fields, contract members, and exposed result types, with
  deep immutability as the special case. Until guarded handles exist, the property is exactly the
  derived immutability fact, so the compiler can implement the shape first and grow it later.
- Decide whether the bound is spelled `admits shareable`, reuses `admits immutable`, or becomes a
  library capability contract.
- Avoid `Send`-like terminology: "may cross" is a property of the operation, not a trait the value
  implements.
- Specify the error diagnostics: which value, which tier, which boundary, and which field or alias
  refuted the claim.

### Stage 2: trusted synchronization handles

The guarded tier must land before channels, because a channel's internal queue is a guarded handle
and the derived property needs guarded fields to have any content beyond immutability.

- `Mutex`, `AtomicInt`/`AtomicReference` or a closed atomic set, and a small concurrent collection.
- Safe construction first: `Mutex.ofImmutable` and `Mutex.from { ... }`; `Mutex.new(mutable)` is
  `unsafe` until isolation exists.
- Scoped guards, `withLock`, and a rule that a guard cannot escape or cross.
- API-index metadata for the synchronization fact and its version.
- Extend the derivation to accept guarded-handle fields and re-run the negative tests.
- `unsafe` wrapper guidance for Java concurrency.

### Stage 3: structured move-capture and scoped cross-spawn

Structured spawn needs the binding effects before channels can be expressed; a channel handoff is a
move, not a capture.

- Inline structured spawn with an explicit `move` capture list.
- Parent moved-set update at the spawn expression; child gets a fresh local binding.
- Inline scoped borrow that is rejected for stored closures that could outlive the origin.
- Prove that a scoped capture inside a scope does not automatically serialize access; require a
  guard or an effect boundary for mutable state.

### Stage 4: channels on structured tasks

- Single-producer/single-consumer, bounded by default, `once` endpoints, `borrow` send/receive.
- Endpoint ownership through `move` capture and `once` parameters; no plain reusable endpoint
  parameters that leave the sender usable after handoff.
- Blocking semantics on virtual threads; close and end-of-stream rules.
- Channel queue as a compiler-owned guarded handle from Stage 2.
- Tests for backpressure, cancellation, abandoned endpoints, and close races.

### Stage 5: isolation design

- Define the `isolated` property or declare that mutable transfer is out of scope.
- If defined, start with a narrow derivation and a runtime backstop for abandonment.
- Do not weaken `once` to mean isolation in the meantime.

### Stage 6: function values and job payloads

- An `immutable` function-type qualifier and its capture rules.
- A deterministic lifted entry index for closures that can be represented as code plus captures.
- Reject implicit closure serialization; accept only a declared qualifier plus a wire codec.
- Handshake requirement: the entry index must mean the same code on both nodes.

### Stage 7: effectful channels and remote effects

- A `Chan<T>` effect with a scheduler handler, starting with tail-resumptive blocking operations.
- General resumable receive only where ZEP-0119's continuation rules permit it.
- RPC forwarding for remote effects, with `Timeout`, `NetworkFailure`, and `NodeLost` in the row.

### Stage 8: wire format and code identity

- Derive codecs for products, sums, and shareable classes.
- Add shape hashes, schema versions, and a handshake.
- Named entry points plus captures; no implicit closure serialization.
- Remote handles for channels, locks, actors, and services.
- At-least-once delivery, operation-level idempotency markers, deduplication keys, and explicit retry
  policy.

### Stage 9: protocols

- Session types or typestate endpoints for channel protocols.
- Actors/cowns as a library model only if a concrete use case justifies them.
- Distributed supervision and durable deduplication as library layers.

### Decision gates

- If final-field emission changes generated ABI in a way separate compilation cannot absorb, stop
  and version the change before building channels on it.
- If the isolation derivation cannot be made sound without an ownership system, restrict mutable
  transfer permanently; shareable values still cross.
- If an effectful channel is slower or harder to reason about than library channels without a
  concrete non-blocking consumer, do not adopt it.
- If the wire format cannot reject mismatches loudly, do not ship distribution.
- If node identity and code identity cannot be verified, restrict distribution to identical
  artifacts and a closed deployment.

## 16. Alternatives considered

- **Actor-first runtime.** Attractive because actors avoid shared mutable state, but it introduces a
  new scheduler, mailbox semantics, supervision, and a handler-inheritance model before the channel
  and crossing rules are settled. It also duplicates structured concurrency.
- **Cown/region ownership (Verona).** A serious answer to data races, but it replaces Zeron's
  reference model with a different ownership discipline. It should be evaluated only if the
  immutable/guarded/channel approach proves insufficient.
- **Rust `Send`/`Sync` markers.** Familiar and compositional, but they are user-asserted unsafe
  traits, and Zeron has explicitly rejected unchecked stability assertions. A compiler-derived
  property is more in keeping with ZEP-0196.
- **Full Pony reference capabilities.** `iso`, `val`, `ref`, `box`, `tag`, `trn` solve more than
  Zeron needs, at the cost of a capability system that changes every reference. Zeron can borrow the
  `iso`/`val`/`tag` ideas without adopting the whole lattice.
- **Implicit closure serialization (Spark).** Convenient and dangerous: captures are larger than
  expected, failures are late, and code identity is implicit. Reject.
- **Ship class bytes.** Solves code identity by moving the problem to a class loader and a security
  boundary. Reject for the first distribution model.
- **Session types first.** Valuable, but they check protocols, not payload safety. Payload crossing
  must be sound before protocol typestate is meaningful.
- **Software transactional memory.** A different concurrency model with its own retry and
  contention semantics; not a natural fit for the current effect and channel direction.
- **Library-only, no language support.** Safe and cheap, but it cannot make `once`, `scoped`, and
  immutability interact with crossing boundaries, and every library would invent its own `Send`
  marker. The crossing rule belongs in the language model even if the runtime is a library.

## 17. Risks

- **False safety.** Calling `once` isolation, or claiming a shared value is data-race-free when its
  methods touch globals, would be worse than saying nothing.
- **Final-field omissions.** A derived-immutable class emitted without `final` fields may still be
  safe in practice but is not covered by the JMM contract the language claims.
- **Constructor leakage through interop.** A Java callback or `unsafe` store can publish `this`
  during construction even if Zeron code does not.
- **Mutable statics and globals.** Deep immutability does not cover them; concurrent method calls
  can still race.
- **Lock misuse.** Deadlock, lock-order inversion, reentrancy, poisoning, and guards escaping through
  a host call.
- **Scoped false confidence.** A scoped value inside a structured task is not automatically
  serialized; the design must keep lifetime and mutual exclusion separate.
- **Channel leaks.** Abandoned senders, receivers blocked forever, close races, buffered-message
  policy, and cancellation during a send.
- **Backpressure deadlocks.** A bounded channel can deadlock a task graph; the runtime needs
  cancellation and a way to observe blocked tasks.
- **Effect capture starvation.** A child that performs a response effect and waits for the parent can
  block until join; interactive effects need explicit capabilities.
- **Continuation confinement.** Cross-thread resumption is restricted in v1; a channel effect that
  assumes free resumption would be unsound.
- **Distribution version skew.** Code, API, and wire schema can drift independently; the handshake is
  the only defense.
- **Schema evolution.** Shape hashes reject both incompatible and compatible changes; a versioning
  policy is required before real deployment.
- **Duplicate delivery and side effects.** At-least-once is the honest default; exactly-once claims
  without durable deduplication are wrong.
- **Deserialization security.** Accepting arbitrary types or class bytes is a remote-code-execution
  surface. Restrict to known codecs and named entry points.
- **Portability.** The JMM proof does not automatically transfer to Wasm, JS, or native; each backend
  needs its own memory-model story.
- **Testing.** Concurrency bugs are nondeterministic; a deterministic scheduler, stress tests, and
  JMM/`jcstress`-style checks are needed, not just unit tests.

## 18. Open questions

- Is the crossing property a new `admits shareable` bound, an extension of `admits immutable`, or a
  library capability contract?
- Should `Send`-like terminology be avoided entirely in favor of "may cross this boundary"?
- Is the mutable-global rule a whole-program check at the first spawn/channel operation, or a
  package-level declaration rule in a concurrent profile?
- Can `once` remain a binding mode, or does transfer need a new `isolated`/`unique` mode?
- If isolation is derived, what is the smallest sound first slice, and how is abandonment handled?
- Are mutex guards `scoped` values, `borrow` parameters, or a new mode? Does `withLock` need a new
  block form?
- Is the synchronization fact a compiler intrinsic, signed library metadata, or both? How is it
  versioned?
- Does `unsafe` gain a shareability assertion, or is it only a host-interop wrapper?
- Are atomics a closed set or a generic `Atomic<T>`? What are the ABA and identity rules?
- Are channels single-producer/single-consumer first, or MPMC? How is close reference-counted?
- Is `send` blocking by default, and how is `Full`/`Closed` represented: result, effect, or panic?
- Does a channel operation belong in the effect row, or is it a library call over blocking virtual
  threads?
- Do handlers inherit across `spawn`? The recommendation is no, but the exact capability-passing
  surface is undecided.
- Does structured spawn permit scoped capture only for inline bodies? How is the inline form
  expressed without a new keyword?
- Does the derived `shareable` property need a purity rule for concurrent method calls, or is
  "share the reachable state, not the behavior" plus the mutable-global rule sufficient?
- Is the `immutable` function-type qualifier a separate attribute, or can it be derived from the
  capture set and exposed in the signature?
- Does a fresh-creation constructor such as `Mutex.from { ... }` need a new inline-block form, or can
  it reuse the existing receiver-lambda machinery?
- Should the compiler emit `final` fields for all classes that qualify, and how does that interact
  with separate compilation and generated ABI?
- Is there a place for a `freeze` operation that converts a mutable graph into an immutable one?
  Deep copy is currently out of scope.
- What is the distribution code-identity unit: source API, artifact hash, entry-point shape, or all
  three?
- How is the wire schema declared and versioned, and who owns compatibility?
- Is at-least-once the only delivery model, or is there a first-class exactly-once protocol library?
- How does a remote handle represent cancellation, timeouts, and node loss without pretending to be
  a local object?
- Should actors/cowns ever be a language primitive, or only a library over tasks and channels?
- Which of these questions must be answered before a channel library can ship, and which can wait
  for distribution?

## 19. Recommendation in one paragraph

Treat "what may cross?" as one derived property with several boundaries, not as three unrelated
features. Define `shareable` as a greatest fixpoint over reachable fields: deep immutability is the
special case, and a field that is a compiler-trusted guarded handle is equally acceptable. Make the
property JVM-sound first by emitting final fields, auditing construction escape, and requiring a
happens-before handoff. Add the trusted synchronization handles next, with construction that cannot
retain an alias (`Mutex.ofImmutable`, `Mutex.from { ... }`; `Mutex.new(mutable)` is `unsafe` until
isolation exists). Build structured move-capture before channels, because handing an endpoint to a
child is a move, not a capture; then build channels on the existing structured-concurrency runtime,
with `shareable` payloads, affine endpoints, bounded backpressure, and explicit close semantics. Add
an `immutable` function-value qualifier so closures with checked captures can be task and wire
payloads. Regulate mutable globals instead of requiring purity: they must be immutable-shaped or
guarded, or the program cannot spawn. Do not claim `once` is isolation; if mutable transfer is
wanted, design a separate `isolated` property and keep `once` honest in the meantime. Do not inherit
handler stacks across `spawn`; pass capabilities explicitly and keep structured lifetime separate
from mutual exclusion. For distribution, use named entry points plus serialized captures, verify
code identity at connection time, derive wire shapes with loud schema checks, turn identity-bearing
values into remote handles, and make at-least-once delivery, operation-level idempotency, and partial
failure part of the surface. The first useful milestone is deliberately narrow: `shareable` values
crossing a structured task or a bounded in-process channel without a data race. Everything else grows
from that.

## 20. Appendix: a worked program

This appendix is illustrative. The syntax is not proposed; it shows the intended shape of the
crossing rules end to end.

### 20.1 A deeply immutable message

```zeron
class Reading {
    let sensor: String;
    let celsius: Int;
    let takenAt: Instant;

    public constructor new;
}
```

If `Instant` is deeply immutable and `Reading` has no `mut` method, no field write outside
construction, and no `&`-exposing member, then `Reading` derives `shareable`; it also derives deeply
immutable, which is the special case with no guarded fields. It can be shared across threads, sent
by reference through an in-process channel, and serialized by value across a node.

### 20.2 A bounded channel and a structured consumer

```zeron
fn collect(readings: once Receiver<Reading>, sink: &List<Reading>) {
    while (true) {
        match (recv(readings)) {
            case Step.Value(reading) -> sink.add(reading);
            case Step.End -> return;
        }
    }
}

fn ingest(source: Source, sink: &List<Reading>): Unit {
    using (scope = ConcurrentScope.open()) {
        let (tx, rx) = split(Chan<Reading>.open(capacity = 64));
        scope.startInline(move tx) { sender =>
            for (reading in source) {
                send(sender, reading);      // blocks when the buffer is full
            }
            close(sender);                  // consumes the child's sender binding
        };
        collect(move rx, sink);             // consumes the parent's receiver binding
    }                                       // scope joins before the using block exits
}
```

The child receives `tx` by an explicit move, so the parent's binding is consumed and the child has a
fresh local `sender`; nothing aliases the endpoint. `collect` takes the receiver `once`, so passing
`move rx` consumes the parent's binding and the helper owns it through the loop. A plain
`Receiver<Reading>` parameter would let the caller keep using the endpoint after the helper returns,
which is exactly the alias the model forbids.

The channel is bounded, `close` consumes the child's sender, the receiver observes `End`, and the
structured scope guarantees that the child cannot outlive the sink. `source` is captured by ordinary
borrow; it must itself be `shareable` or a `scoped` value that lives for the scope. The payload is
`shareable`, so no isolation proof is needed.

### 20.3 Guarded mutable state

```zeron
fn count(readings: once Receiver<Reading>): Int {
    let counter = Mutex.ofImmutable(0);
    using (scope = ConcurrentScope.open()) {
        scope.startInline(move readings) { receiver =>
            while (true) {
                match (recv(receiver)) {
                    case Step.Value(_) -> counter.withLock { value -> value + 1 };
                    case Step.End -> return;
                }
            }
        };
    }
    return counter.withLock { value -> value };
}
```

`Mutex.ofImmutable(0)` is the safe constructor: an immutable `Int` has no mutable alias to hide.
For mutable protected state the example would use `Mutex.from { Cell.new(0) }`, not
`Mutex.new(existingCell)`, because the latter needs an isolation proof that does not exist yet.

The handle is `shareable`, so an ordinary capture by the child is fine. The guard is scoped to
`withLock` and cannot escape. The child and parent may both use the handle, but never the underlying
`Int` without the guard. `readings` is moved into the child, so the parent cannot receive from it
afterward.

### 20.4 A remote effect

```zeron
effect RemoteLookup is idempotent {
    public property sensor: String;
}

fn enrich(reading: Reading): Enriched performs RemoteLookup, Timeout, NodeLost {
    let calibration = perform RemoteLookup.new(reading.sensor);
    return Enriched.new(reading, calibration);
}
```

The `RemoteLookup` operation and its arguments travel; the continuation stays local. `enrich` is
effectful and not pure, but its lookup operation is marked `idempotent`, so a retry with the same
`sensor` is safe. A non-idempotent operation such as `RemoteIncrement` would need a deduplication key
instead, or no retry. `Timeout` and `NodeLost` are visible in the row, not hidden by the transport.

### 20.5 What stays outside the first island

The first island is `shareable` payloads, safe guarded-handle construction, structured tasks with
explicit move-capture, bounded in-process channels, and guarded mutable state. Outside it:

- mutable transfer without an isolation proof is rejected or `unsafe`;
- `Mutex.new(mutableValue)` is rejected until an isolation proof exists;
- scoped values cannot cross a channel or a node;
- functions with mutable captures cannot be sent; only an `immutable` function value with a declared
  wire codec can;
- handler stacks do not follow a child;
- host callbacks and `unsafe` can still publish data unsafely, and the trust boundary says so;
- remote distribution needs code identity, a wire schema, a failure model, and operation-level
  idempotency before it is safe.

This is a small island, but it is enough to prove the crossing model. The rest is a sequence of
proposal-sized extensions, not a single concurrency feature.

## 21. References

- [ZEP-0002](../zeps/ZEP-0002.md) — explicit shared mutable state in lambdas; unsynchronized `Cell`.
- [ZEP-0112](../zeps/ZEP-0112.md) — structured concurrency on virtual threads.
- [ZEP-0118](../zeps/ZEP-0118.md) — response-typed effects and tail-resumptive handlers.
- [ZEP-0119](../zeps/ZEP-0119.md) — one-shot continuations, cancellation, and owner-thread confinement.
- [ZEP-0196](../zeps/ZEP-0196.md) — derived deep immutability and immutability admissibility.
- [ZEP-0222](../zeps/ZEP-0222.md) — binding-level `once` and `borrow`.
- [ZEP-0235](../zeps/ZEP-0235.md) — affine function parameters and consuming transformations.
- [ZEP-0236](../zeps/ZEP-0236.md) — `borrow` parameters and call-scoped capture.
- [design-document-04](design-document-04_mutability.md) — `&T` as a capability, not ownership.
- [design-document-13](design-document-13_typed-raised-effects.md) — effects, handlers, and rows.
- [design-document-15](design-document-15_type-class-witnesses-and-generic-bounds.md) — type-class
  witnesses and where operation-level behavioral facts such as `idempotent` can live.
- [design-document-19](design-document-19_generic-type-system.md) — generic admissibility and variance.
- [design-document-21](design-document-21_suspendable-effects-and-one-shot-continuations.md) —
  continuations and cancellation.
- [design-document-22](design-document-22_scoped-and-affine-resources.md) — `scoped`, `once`, and
  `borrow` as contained modes, not ownership.
- [design-document-23](design-document-23_container-admissibility-and-one-shot-collections.md) —
  container admissibility and one-shot lifecycles.
- [design-document-24](design-document-24_theorem-solving-and-smt-support.md) — purity, frames, and
  the verification boundary.
- [design-document-25](design-document-25_multi-platform-codegen-and-compiler-architecture.md) —
  target-neutral compilation, capabilities, and platform ABIs.
- Gordon et al., "Uniqueness and Reference Immutability for Safe Parallelism" — the uniqueness and
  reference-immutability framing that informs the transfer discussion.
- Pony reference capabilities (`iso`, `val`, `tag`) — the capability analogy for isolation and
  remote handles.
- Verona regions and cowns — the ownership alternative considered in §16.
- Honda et al. on session types, and Rust's `session-types` line of work — the protocol typestate
  direction.
- Cloud Haskell static pointers and Spark closure serialization — the two cautionary tales for
  distributed code identity.
- OCaml 5 effects and Koka effect handlers — the channel-as-effect reference points.
- Eio — explicit capabilities and structured concurrency as prior art for spawn inheritance.
