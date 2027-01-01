# Standard-Library Paradigm and Layering Policy

| Field | Value |
| ----- | ----- |
| Status | Draft for adoption under [ZEP-0276](../zeps/ZEP-0276.md) |
| Updated | 2026-12-31 |
| Scope | Public surface, implementation layering, documentation, and review of the bundled standard library under `src/main/resources/stdlib/` |
| Related | [ZEP-0276](../zeps/ZEP-0276.md) — policy adoption and review checklist; [ZEP-0257](../zeps/ZEP-0257.md) — design-review policy style; [ZEP-0274](../zeps/ZEP-0274.md) — unified collection accumulation; [ZEP-0275](../zeps/ZEP-0275.md) — collector-based transducers and read-only folds; [ZEP-0277](../zeps/ZEP-0277.md) — collection fold and traversal layering; [ZEP-0278](../zeps/ZEP-0278.md) — function package cleanup; [ZEP-0279](../zeps/ZEP-0279.md) — value-level codec facade; [ZEP-0280](../zeps/ZEP-0280.md) — stream pipelines on the shared core; [ZEP-0281](../zeps/ZEP-0281.md) — one-shot cursor lifecycle consolidation |

## Purpose

Zeron's standard library deliberately mixes algebraic, typeclass-oriented abstractions with
imperative, resource-oriented implementations. That hybrid is a strength: a stream can have a pure
`Functor` facade over a one-shot cursor, and a codec can combine static `Encode`/`Decode` evidence
with a mutable streaming `Encoder`/`Decoder`.

The mixture becomes muddy when two abstractions claim the same role without saying which one is
the execution core and which is a facade, or when the same operation name means different things in
different layers. The resulting problems are architectural, not a reason to separate the library
into functional and imperative package trees.

This policy defines how standard-library concerns are layered: **one stated core execution protocol
per concern, declarative facades or witnesses over that core, and adapters instead of parallel
ecosystems.** Concern-based package organization stays intact.

## Non-goals

- Splitting the standard library into global `functional` and `imperative` package trees.
- Requiring every public operation to be expressed through a typeclass.
- Removing imperative, mutable, scoped, one-shot, or effectful core types.
- Forcing concrete utilities into abstract contracts when no useful polymorphism exists.
- Changing language semantics or the effect system.
- This policy does not apply to third-party libraries.

## Vocabulary

Every public standard-library declaration has one primary role. Its documentation should make that
role clear.

| Role | Description | Examples |
| --- | --- | --- |
| **Core protocol** | The canonical execution model for a concern. It fixes whether traversal is pull or push, reusable or one-shot, owned, borrowed, or scoped, and whether callbacks are pure or effect-row polymorphic. | `Iterator`/`Iterable` pull traversal; `Sink` reusable push mutation; `Collector` one-shot push accumulation; `Encoder`/`Decoder` streaming codecs; `Task` lifecycle |
| **Algebraic facade or witness** | Law-governed, usually pure evidence or operations defined over a core protocol. It may hide representation, but not introduce a second execution mechanism. | `Functor`/`Filterable` witnesses for `Stream` and `Option`; `Foldable` over collection traversal; `Encode`/`Decode` evidence over `Encoder`/`Decoder` |
| **Adapter or bridge** | Converts between a core protocol and another representation or facade without owning a second protocol. | A `Stream` built from an `Iterable`; a canonical tree bridge over streaming codecs; an iterator-backed `Foldable` witness |
| **Concrete extension** | Operations tied to a concrete type, representation, format, lifecycle, or performance characteristic. They do not need to be polymorphic. | `ArrayList` indexed access; stream `take`/`drop`/`sortedBy`; format-specific parser entry points; resource cleanup |

A declaration can be both an implementation of a core protocol and a concrete type, such as
`ArrayList`, but its documentation should still identify the role it plays at each public surface.

## Policy rules

### 1. Name the core protocol for each concern

Each concern has one canonical execution protocol. Its contract documentation states the protocol
dimensions that callers must know:

- pull or push;
- reusable or one-shot;
- mutable, immutable, borrowed, or scoped receiver;
- whether it owns or releases resources;
- whether callbacks are pure or carry an effect row;
- whether the operation is total, partial, or fallible.

If a concern grows a second protocol, the distinction must be explicit and justified. The default
response is to adapt the new surface to the existing core rather than maintain two parallel cores.

### 2. Algebraic contracts are facades over the core, not parallel implementations

A typeclass contract expresses laws and generic ways to combine values. Its instances should be
derived from, or delegate to, the concern's core protocol. A collection does not get one traversal
loop for `Iterable.fold`, another for `Foldable.foldLeft`, and another for a `Stream` terminal; it
gets one core traversal and thin facades over it.

Where the same name would appear in both a core protocol and an algebraic facade with different
semantics, the names or receivers must be distinct. The same name is reserved for operations with
the same meaning and law obligations. Purity, mutability, and effect rows belong in the signature,
not only in prose.

### 3. Make paradigm boundaries visible in signatures and documentation

Imperative state, mutation, and ownership must be visible in the contract signature:

- mutable receivers and callbacks use the language's mutability and reference forms;
- one-shot resources are marked `once` or otherwise carry explicit consumption semantics;
- borrowed and scoped values keep their qualifiers;
- effectful callbacks expose their effect rows;
- one-shot ordering constraints and cleanup behavior are documented where they are observable.

Pure-looking facades must not silently hide mutable protocol state. Hidden mutable state is
acceptable only inside a documented resource object or a performance wrapper whose observable
semantics match the declared signature and laws; the wrapper must not claim purity it does not have.

### 4. Prefer adapters and combinators to a second API stack

When a paradigm gap appears, add a thin surface over the existing core:

- A missing functional abstraction is a value-level facade or combinator layer over the imperative
  core, not a new encoder/parser/stream implementation.
- A missing imperative convenience is a concrete shell over the canonical model, not a redefinition
  of the algebra.
- If the convenience needs its own resource lifecycle, state is carried by a core protocol object
  and the elapsed lifecycle remains explicit.

A separate package or namespace is justified when the facade has its own vocabulary, laws, and
import boundary, not merely because it is more functional or more imperative. Examples that could
be justified are a codec-value namespace or a parser-combinator namespace layered over a pull
input core. A parallel `functional` or `imperative` tree is not justified.

### 5. Classify the public surface in documentation

Public contracts, classes, and namespace entry points should identify their role and core protocol
in doc comments or in the relevant guide chapter. The classification belongs with the declaration,
not only in an architecture document.

At minimum, documentation for a hybrid type such as `Stream` should state:

- what the core object is and how it is consumed;
- which operations come from algebraic witnesses;
- which operations are concrete extensions;
- why an operation is grouped with one layer rather than the other.

### 6. Consolidate existing overlap rather than extending it

Existing standard-library members are expendable and may be removed without a deprecation cycle.
When two public surfaces implement the same role, the response is to consolidate them around the
core, not to add aliases that preserve both indefinitely. A breaking consolidation follows the
standard-library API versioning and ZEP process and names the removed members explicitly.

### 7. Keep packages concern-based

Package names describe the domain, not the paradigm: `collections`, `control`, `serialization`,
`parsers`, `io`, `concurrent`, and so on. A paradigm split across package trees is rejected because
it duplicates hybrid types and forces adapters at the boundary.

A subpackage may separate a distinct facade vocabulary within a concern when the import boundary
is useful, for example a value-level codec or parser-combinator namespace. It must still depend on
the concern's core rather than reimplementing it.

## Applying the policy to the current standard library

| Concern | Core protocol | Facades and witnesses | Concrete extensions and bridges | Known alignment work |
| --- | --- | --- | --- | --- |
| Collections | `Iterable`/`Iterator` pull traversal; `Generator` as a cancellable one-shot cursor; `Sink`/`KeyedSink` reusable mutation; `Collector` one-shot push accumulation | `Foldable`, `Functor`, `Filterable`, `Reversible`, `Sortable`; collection proof witnesses | Indexed access, sorting utilities, collection-specific mutation helpers | Deduplicate `Iterable`/`Foldable`/`Array` fold operations; place `Stream` and `Generator` cursor machinery on one pull core |
| Streams | One-shot lazy pull pipeline over a source plus its cursor lifecycle | `Functor<Stream<_>>`, `Filterable<Stream<_>>` | `flatMap`, `take`, `drop`, `sortedBy`, collector and fold terminals | Implement pipeline stages and terminals over the transducer/collector core instead of bespoke `Iterable` stage classes |
| Control | No separate execution core; contracts describe laws and composition over values | `Semigroup`, `Monoid`, `Functor`, `Applicative`, `Monad`, `Alternative`, `Filterable`, `Foldable`, `Traversable`, `Comonad` | None required | Keep contracts pure and law-governed; do not use them as a place to hide mutable protocol state |
| Serialization | Streaming mutable `Encoder`/`Decoder` over the logical model | Static `Encode`/`Decode`/`Codec` evidence; shape metadata | `CanonicalValue` tree bridge; format-specific codecs | Add a value-level functional codec facade over `Encoder`/`Decoder`; classify the canonical tree as a bridge |
| Parsing | Format-specific parse entry points; no shared general parser protocol yet | None for generic parsing | XML and TOML parsers | If a general parser core is designed, make it a pull-input parser with explicit position/failure semantics; do not model it as `Sink` |
| Function assembly | Pure function combinators | Function-shape declarations | Debugging and caching helpers | Move or remove `Peekable` from the functional package; decide whether `memoize` belongs in a caching concern or remains a documented pure facade |
| Concurrency | `Task` lifecycle, completion, cancellation, waiting policy | `Completion` as an erased handler view | Scopes, channels, scheduling helpers | Keep lifecycle and cancellation in the core; add combinators without pretending `Task` is a pure monad requirement |
| I/O and resources | Effectful readers, writers, streams, and scoped handles | `Disposable` and other resource contracts | Format readers/writers and conversions | Keep effect rows, scoping, and cleanup visible; bridges may be pure only where no resource is hidden |

## Review checklist

Before adding or changing a public standard-library declaration, answer these questions in the ZEP
or review notes:

1. What is the concern's core protocol, and is this declaration playing the role of core, facade,
   adapter, or concrete extension?
2. Does the declaration duplicate an existing core operation or a facade operation? If so, which
   one is removed or delegated?
3. Are mutability, ownership, scoping, one-shot consumption, fallibility, and effect rows visible
   in the signature?
4. If the declaration claims an algebraic law or witness, what is its law statement and where is
   the operation derived from the core?
5. Does a functional gap justify an adapter/combinator over the core rather than a second stack?
6. Is the declaration in a concern package, and is the import boundary appropriate for its role?
7. If it replaces existing public surface, are the removed members named and the API version impact
   recorded?

## Adoption and evolution

This policy is a review and documentation rule, not a new compiler feature. It is adopted as a
design-review policy by [ZEP-0276](../zeps/ZEP-0276.md). Existing public surfaces are aligned
through the standard-library layering workstream and its separately tracked ZEPs; this document
does not silently change any shipped API. When a migration lands, the table above and the relevant
concern documentation are updated to record the resulting core and facade split.

Exceptions should be explicit in the declaration's documentation and, when they affect public
architecture, recorded in a ZEP. Recurring exceptions are evidence that the concern's core protocol
or the policy itself needs revision.
