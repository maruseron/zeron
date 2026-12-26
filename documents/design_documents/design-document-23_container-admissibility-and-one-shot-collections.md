# Container Admissibility and One-Shot Collections

| Field | Value |
| ----- | ----- |
| Status | Implemented. Single-slot and multi-element read-only admissibility, normalization, receiver-conditional views, `borrow` parameters, container `filter`, mutable containers, joins, equations, views, and one-shot streams are implemented across the standard library |
| Updated | 2026-12-16 |
| Applies to | [ZEP-0162](../zeps/ZEP-0162.md), [ZEP-0202](../zeps/ZEP-0202.md), [ZEP-0223](../zeps/ZEP-0223.md), [ZEP-0224](../zeps/ZEP-0224.md), [ZEP-0225](../zeps/ZEP-0225.md), [ZEP-0226](../zeps/ZEP-0226.md), [ZEP-0227](../zeps/ZEP-0227.md), [ZEP-0234](../zeps/ZEP-0234.md), [ZEP-0235](../zeps/ZEP-0235.md), [ZEP-0236](../zeps/ZEP-0236.md), [ZEP-0237](../zeps/ZEP-0237.md), [ZEP-0238](../zeps/ZEP-0238.md), [ZEP-0197](../zeps/ZEP-0197.md) |

## Purpose

[design-document-22](design-document-22_scoped-and-affine-resources.md) defines `scoped` and `once`
as attributes on bindings. That model is sufficient for a single value. It is not sufficient for a
container: `Box<scoped T>` must not leak an unscoped element, and a container of affine values must
not duplicate them.

This document records the design that extends the attribute model to containers, and the one-shot
collection surface that consumes it. It is the cross-cutting record for the container-admissibility
arc and for `Stream` as a one-shot pipeline.

The proposals remain authoritative:

- [ZEP-0202](../zeps/ZEP-0202.md) — single-slot admissibility, normalization, receiver views.
- [ZEP-0223](../zeps/ZEP-0223.md) — multi-element read-only access.
- [ZEP-0224](../zeps/ZEP-0224.md) — transformations, folds, and same-origin equality.
- [ZEP-0225](../zeps/ZEP-0225.md) — mutable containers, covariance, use-site projections.
- [ZEP-0226](../zeps/ZEP-0226.md) — cross-origin joins and empty-container origins.
- [ZEP-0227](../zeps/ZEP-0227.md) — standard-library admissibility and cursor contracts.
- [ZEP-0234](../zeps/ZEP-0234.md) — shape stability, `Slot`, and `Snapshot`.
- [ZEP-0235](../zeps/ZEP-0235.md) — multi-element affinity and consuming transformations.
- [ZEP-0236](../zeps/ZEP-0236.md) — `borrow` parameters and filtering.
- [ZEP-0237](../zeps/ZEP-0237.md) — origin equations and multi-parameter containers.
- [ZEP-0238](../zeps/ZEP-0238.md) — read-only views for mutable collections.
- [ZEP-0197](../zeps/ZEP-0197.md) — one-shot `Stream` pipelines.

## The problem

Putting `scoped` on a container type does not by itself stop `get()` from returning an unscoped
element, and duplicating a container of affine values duplicates those values. The version-1 boundary
in [ZEP-0162](../zeps/ZEP-0162.md) therefore rejected scoped generic instantiations and containers
outright.

Lifting that rejection safely needs three things:

1. **Admissibility.** A declaration must opt in before it may receive a qualified argument, and it
   must preserve the qualifier through its members.
2. **Normalization.** A qualified element argument must become a qualifier on the container as a
   whole, so the type has one canonical identity.
3. **A member rule.** Element-returning members must be rewritten at the call site to the receiver's
   origin or affinity, without inferring provenance from arbitrary bodies.

The design deliberately studies these on purpose-built fixtures first, then adopts them in the
standard library. That keeps each slice reviewable and avoids committing the public API before the
soundness rules are settled.

## Admissibility markers

A type parameter opts in with the [ZEP-0123](../zeps/ZEP-0123.md) clause:

```zeron
contract Box<T admits scoped> {
    fn get(): T;
}

contract Cell<T admits once> {
    fn get(): T;
}
```

`admits scoped` means the declaration may receive a scoped type argument and must preserve its
origin. `admits once` means it may receive an affine type argument and must preserve its affinity. A
declaration without the marker rejects a qualified argument.

The marker is order-insensitive with the existing markers; the formatter prints `nullable`,
`mutable`, effect markers, `scoped`, then `once`. It is per type parameter: a generic method needs
its own marker only for its own type parameters, not for parameters inherited from its class.

The marker admits both qualified and unqualified substitutions, so a generic body is checked under
the **relative qualifier assumption**: `T` may be scoped or affine with an unnameable relative
origin. At an unqualified instantiation the relative qualifier erases; because the body was checked
under the stronger assumption, it stays sound, though it may be over-restrictive.

Because the marker changes what a declaration may accept and return, it participates in method
identity and override compatibility. An implementation may not silently add, drop, or change a
marker to satisfy a contract.

## Normalization and receiver-conditional views

A qualified element argument makes the container qualified. The canonical form moves the qualifier
outward:

```text
Box<scoped<o> T>       =>  scoped<o> Box<T>
Box<once T>            =>  once Box<T>
FrozenList<scoped<o> T> =>  scoped<o> FrozenList<T>
AffineList<once T>      =>  once AffineList<T>
```

Only the inner form is writable source; the formatter emits the inner form so its output reparses.
The outer form is the internal canonical representation used by the API index and normalized type
identity. `scoped<o>` is meta-notation for "scoped with origin `o`", not source syntax.

Member lookup is receiver-conditional:

| Receiver | Element-returning member | Non-element observation |
| --- | --- | --- |
| `Box<T>` | `T` | `borrow` |
| `scoped<o> Box<T>` | `scoped<o> T` | `borrow` |
| `once Box<T>` | `once` method returning `once T` | `borrow` |
| `scoped once Box<T>` | `once` method returning `scoped once T` | `borrow` |

Consuming an affine container transfers its element; it does not discharge the element's affinity.
The declaration body is checked against the unqualified view; the qualified view is applied at the
call site. Because admitted member shapes are restricted, the view needs no general provenance
analysis.

For admitted containers, the restricted member shape and the receiver-conditional view replace the
ordinary sealing rule: every element-returning member is rewritten to a scoped result, and the
remaining members cannot return or store the element. The container is still non-escaping, but its
ordinary observations stay callable.

## Admitted shapes

### Read-only single slot

The first slice admits only a read-only single-slot container:

```zeron
class Box<T admits scoped + once> {
    private let value: T;
    new(value: T) { this.value = value; }
    fn get(): T = this.value;
    borrow fn isEmpty(): Boolean = false;
}
```

The shape rules are part of the slice: exactly one element slot; no public write, remove, or replace
member; no member that returns a collection, iterator, cursor, or function; no callback-taking member;
no member that constructs an unrelated `T`. `get` returns the slot; `isEmpty` is an independent
`borrow` observation. `Box` is a test fixture, not a standard-library type.

### Read-only multi-element

The second slice admits a read-only multi-element shape:

```zeron
class FrozenList<T admits scoped> {
    constructor of(first: T, rest: T...);
    borrow fn size(): Int;
    borrow fn isEmpty(): Boolean;
    borrow fn at(index: Int): T;
    borrow fn first(): T;
    borrow fn last(): T;
}
```

`FrozenList` is non-empty by construction so `first`/`last` have no empty case; `at` panics when out
of range. It admits only `scoped`, because reading one element does not consume it, so a naively
typed read would duplicate an at-most-once value. Cursors, `contains`, transformations, and writes
are owned by later slices.

### Mutable containers

A mutable container is a separate shape, not a relaxation of the read-only one:

```zeron
class ScopedBuffer<T admits scoped> {
    mut fn put(value: T): Unit;
    borrow fn get(index: Int): T;
    borrow fn size(): Int;
}
```

- exactly one element type parameter, declared `admits scoped`;
- exactly one write member, `mut fn put(value: T): Unit`, accepting the element and returning nothing;
- element-producing members only as `borrow fn … : T`;
- no member that takes and returns an element, and no `clear`/`remove` until the empty-origin rule;
- no public `mut` field or property; private mutable storage is allowed;
- construction from at least one element, so the container never starts empty.

A write into `scoped<o> ScopedBuffer<T>` accepts only a value whose origin is `o`. The resolved
admitted write call is the one place where the receiver's origin is exempt from ordinary sealing, and
only when the origins are equal. Mutable affine containers stay rejected: a mutable container can be
observed without consuming it, which contradicts at-most-once element transfer.

## Transformations and equality

A transformation on a scoped container produces a container whose qualifier follows the callback's
**declared** result, not an inferred property of the body:

```text
map(f: (scoped T) -> scoped U) on scoped<o> FrozenList<T>  =>  scoped<o> FrozenList<U>
map(f: (scoped T) -> U)        on scoped<o> FrozenList<T>  =>  FrozenList<U>
map(f: (T)        -> U)        on FrozenList<T>            =>  FrozenList<U>
```

- **Derived.** A callback returning `scoped U` produces a scoped container tied to the receiver's
  origin.
- **Independent.** A callback returning plain `U` produces an unscoped container free to escape.

The expected result type selects between the two shapes; the callback body is never inspected to
decide. `flatMap` follows the same rule one level down. `fold` and `forEach` are `borrow`
observations, and `size`/`isEmpty` never return the element.

Affine transformations mirror the scoped set with an affine callback and the same derived/independent
selection:

```text
once fn map<U>(f: (once T) -> U): AffineList<U>          // independent
once fn map<U>(f: (once T) -> once U): once AffineList<U> // derived
```

`filter` requires `borrow`, because the predicate must observe an element without consuming it and
then keep or drop it. Its result is always derived from the receiver, including when it keeps no
elements.

Structural equality on admitted containers is derived from a single `Eq<T>` evidence for the element
type. Scoped containers compare only with a container of the same qualifier and the same origin.
`scoped<o> FrozenList<T> == scoped<p> FrozenList<T>` for `o != p`, and
`scoped<o> FrozenList<T> == FrozenList<T>`, are rejected statically. There is no runtime origin
identity check and no silent widening to `false`. `contains(value)` uses the same evidence and the
same same-origin precondition. No hashing guard is added: a scoped container cannot escape its
scope, so hashing it inside the scope cannot expose an origin-dependent value after the scope ends.

## Variance, projections, and the qualifier gate

Read-only scoped containers may be covariant in the element through the existing declaration-site
mechanism:

```zeron
class Box<out T admits scoped> { borrow fn get(): T; borrow fn isEmpty(): Boolean; }
class FrozenList<out T admits scoped> { … }
```

`scoped<o> Box<A>` is then a subtype of `scoped<o> Box<B>` when `A <: B`, for the same origin `o`.
The no-leak proof is that covariance widens reads only; there is no location that could receive a `B`
where an `A` is expected. A write member, or a member exposing `&T`, puts the element in a
contravariant or invariant position, so `out` is rejected by the existing position validator.

Container variance and qualifier variance stay separate:

- a container may be covariant in its element while remaining invariant in its qualifier;
- `scoped<o> C<A>` is never a subtype of `C<A>` or of `scoped<p> C<A>` for `o != p`;
- `once` qualifiers gain no subtype edge.

A new qualifier gate beside the flow checker decides container substitutability at assignment,
argument passing, return, and initialization. `TypeCompatibility.canAssign` is not changed: it
compares the base type and arguments and ignores the qualifier. The gate works in two steps: it first
requires the qualifiers to match exactly (`scoped<o>` to `scoped<o>`; `once` adds no subtype edge),
then hands the element comparison — including declared `out` covariance — to `canAssign`. This is why
the two variances can be proved separately.

Use-site `out T` and `in T` projections already ship. This design specifies only their composition
with scoped containers: projections are allowed in parameters and results; `in` is forbidden in
result position; `in` on a scoped container is rejected because a write-only projection carries no
origin authority; and `out` preserves the origin.

## Joins, empty origins, and equations

### Cross-origin joins

A cross-origin join keeps the ordinary base type and records a fresh origin token:

```text
if cond then scoped<o> T else scoped<p> T  =>  scoped<q> T
```

`q` is opaque, not a nameable type. Its escape set is the intersection of the escape sets of `o` and
`p`, so the joined value is usable only where both contributing origins are usable. `q` is recorded
in flow state, cannot be written in source, cannot satisfy `scoped Self`, and is not exported by the
API index.

- Same origin: keep it and join only the base types.
- Different origins: use a fresh token with the intersecting escape set.
- No common enclosing scope: the join is well formed but the intersection is empty, so every escape
  or write attempt is rejected by the ordinary escape check.
- A joined origin grants no new authority: it cannot be written through, returned as `scoped Self`,
  or used to acquire capabilities from either contributor.

When one branch is scoped and the other is not, the join is scoped and uses the scoped branch's
origin. Dropping the qualifier would let the scoped branch escape. Adding it only restricts the
unscoped branch, which is always sound. Affinity joins independently: a join is affine when any
branch is affine.

### Empty containers

An empty container has no element from which to derive an origin:

- `None`, `List.empty()`, `FrozenList.empty()`, `ScopedBuffer.empty()`, and analogous fixture forms
  are origin-polymorphic: they carry no origin until a use site supplies one.
- The origin is adopted once, at the immediate use site — the expression that consumes the empty
  value.
- A local bound from an empty container stays origin-free.
- An empty value used where an origin is required but none can be adopted is rejected.
- Joining an empty branch with a non-empty one promotes: the non-empty origin wins.
- A filtered, cleared, or otherwise derived empty result stays tied to its receiver's origin.

This rule is what makes `None` and empty lists usable. It does not make a selection predicate safe;
that needs `borrow`.

### Equations

A free function's result is tied to a parameter when the result type mentions an admitted relative
type parameter and exactly one source parameter mentions it as well:

```zeron
fn identity<T admits scoped>(value: T): T;
fn firstOf<T admits scoped>(values: FrozenList<scoped T>): T;
```

The result inherits the argument's origin only when the argument has one; an unscoped argument yields
an unscoped result. Exactly one source parameter must mention the relative parameter: zero means the
function would invent an origin, and more than one is ambiguous, so both are rejected. Candidate
selection uses the relative type parameter, not every scoped parameter, so an unrelated
`scoped File` does not compete.

A multi-parameter container carries one qualifier per declared admitted parameter:
`Map<scoped K, scoped V>`. The canonical outer form `scoped Map<K, V>` cannot express two origins, so
the generic application stores a per-position qualifier list aligned with its type arguments. The
outer flag remains the canonical single-parameter form. `Map` is the fixture; the rule is per declared
admitted parameter, not a fixed arity.

`concat` joins the two element origins; `zip` requires equal origins because a joined origin would
lose the guarantee that both sides came from the same place. Affine inputs are out of scope for the
combinators until a transfer rule exists.

## One-shot streams and cursors

`Stream<T>` is a one-shot lazy pipeline rather than a replayable `Iterable` view.
A stream owns a single cursor; terminal operations claim and consume it, and a second consumption is
a programming error (panic), not a raised effect. Reuse as an effect would contaminate the row of
every consumer, while the condition is a caller defect. The runtime lifecycle remains the backstop
for aliases, fields, and abandonment.

The source passed to `Stream.from` remains a replayable `Iterable`; a caller who wants another pass
builds a new stream from the source. `Stream` stops conforming to `Iterable` and `Foldable`, because a
one-shot pipeline cannot honor a reusable-structure contract. Structure-preserving operations come
from the static witnesses (`Functor`, `Monad`, `Applicative`, `Filterable`); stream-specific
operators move to extension methods so the core class stays small.

Every terminal operation closes the cursor on all exits: normal completion, short-circuit,
`return`/`break`, raised effects, and host exceptions. `Stream.close()` is `mut`, idempotent, and
effect-free in the first slice, becoming `scoped mut` with the static surface. Terminal-only
consumption is the accepted first form; an `IterableOnce<T>` follow-up makes `for` consume the source
through `once`/moved-set with a non-mut `iterator()`, falling back to an internal state cell only if
the lowering cannot express that. Cleanup failure is reported through an effectful `dispose`/`cancel`
path, not by making `close` effectful.

Later work adopts the class-level `once` guarantee for `Stream` and moves its remaining affine
operations to receiver-context variants of `Functor` and `Filterable`. `Applicative` and `Monad`
adoption remains deferred while receiverless `pure` has no variant selection model (ZEP-0267).

At the ZEP-0197 stage, `once` is the consuming mode on a stream binding, not a qualifier that
selects a one-shot variant: every stream is one-shot at runtime. `once` terminal and operator methods make a second consumption
a moved-bit error, `borrow` methods inspect without consuming, and `scoped` supplies confinement
for close and cursor-returning entry points.

Cursors participate in the same model. `Iterator<T admits scoped>` and `Generator<T admits scoped>`
declare `scoped mut fn next(): Step<T>`, `scoped mut fn close(): Unit`, and a generator
`cancel(): Unit performs DisposeFailure`. The result of `next` is a `Step` at the cursor's origin:
`Step.Yield` carries the element at that origin, and `Step.Done` takes the empty-origin rule. The
cursor reference itself is `scoped &Iterator<T>`, tied to the producer. `Option` and `Step` adopt
`admits scoped` and remain replayable carriers, not one-shot pipelines.

## Read-only views, shape stability, and snapshots

A read-only view is a type that stores a receiver-tied reference to a mutable collection and
implements the scoped collection contracts. Iteration, indexing, size, and `Option`-returning
accessors read through the reference; no member accepts or removes an element. A view of an
`ArrayList<T>` is passed to a scoped parameter as a `scoped` implementer, so the callee sees only
reads and the element origin is the view's origin. The mutable class keeps its unadmitted parameter
and exposes a factory returning the view with a receiver-tied result.

The base collection contracts (`Iterable<T>`, `Sized<T>`, `List<T>`, `RandomAccess<T>`,
`Sequenced<T>`, `Set<T>`, and `Map<K, V>`) declare ordinary and scoped receiver-context variants.
Per-collection view classes such as `ArrayListView` and `ConsListView` implement the base contracts
through the scoped variants, while the mutable classes implement the ordinary variants. Each
implemented operation states its variant directly: an unmarked method is ordinary, and `scoped fn`
is scoped. An omitted variant is unsupported. Scoped defaults depend on the scoped `iterator`
variant, and ordinary defaults depend on the ordinary `iterator` variant, so a mutable collection
receives only the ordinary defaults and a view receives only the scoped defaults. A tool or
consumer that implements a contract parameter may omit `admits scoped`; the scoped variants then
remain unsupported on that class. The view factory is receiver-tied, for
example `scoped fn view(): scoped ArrayListView<T>`, and returns the view by value in the first slice.
A view does not borrow the receiver: `borrow` is a per-call parameter mode, not a lifetime mechanism.
The `scoped` result is the lifetime mechanism, views are live rather than snapshots, structural
mutation invalidates cursors, and `Snapshot` is the stable-iteration answer.

Shape stability is orthogonal to admissibility. A type is **shape-stable** when, after construction,
its length and the identity of its slots cannot change. `Array`, `String`, `ConsList`, and
`Snapshot` are shape-stable; `List`/`Iterable`/`Sized` as contracts, `ArrayList`, `LinkedList`, and
read-only views of mutable collections are not. A class or contract opts in with a `shapes stable`
clause, which requires a nominal implementation and is closed to external implementors.

`Slot<E>` is a small immutable `(position, size)` value produced only by a shape-stable receiver.
`receiver[slot]` and `receiver[slot] = value` require a shape-stable receiver with the same element
type; the size obligation is discharged by the fact solver or a single O(1) comparison. A mutable
collection never produces a slot and must `snapshot()` or use `at`/`set` instead.

`snapshot()` is defined for every `Sized` implementation: a content-stable receiver returns a re-view
with no copy; a mutable or content-mutable receiver returns a copy taken at the call. A snapshot is
shape-stable and content-stable, so slots derived from it stay valid. Snapshots preserve qualifiers:
`scoped<o> FrozenList<T>.snapshot()` yields `scoped<o> Snapshot<T>`. A snapshot of an affine
container is rejected until per-element consumption exists.

## API index and separate compilation

The index records:

- `admits scoped` and `admits once` on each opted-in type parameter;
- scoped and `once` modifiers on parameter, receiver, and result positions;
- relative origin markers (`receiver`, `parameter`, `block`) rather than local identities;
- the normalized outer form of an admitted container, including the element qualifier, plus the
  per-position qualifier list for multi-parameter applications;
- the declared variance flag and the mutable admitted shape;
- cursor relationships and the adopted sum-type markers;
- the `shapes stable` marker, `slot`/`slotAt`/`snapshot` members, and their element types.

A consumer without the markers records a rejection, not silent erasure. `API_INDEX_SCHEMA_VERSION`
is bumped once per release cycle and coordinated with [ZEP-0190](../zeps/ZEP-0190.md).
`STANDARD_LIBRARY_API_VERSION` advances when a standard-library signature adopts a marker or the
stream surface changes.

## Current status

| Area | State | Notes |
| --- | --- | --- |
| `admits scoped` / `admits once` | Implemented | Markers, relative-qualifier body checking, identity/override rules |
| Single-slot read-only (`Box`) | Implemented | Normalization, introduction/elimination, receiver view |
| Multi-element read-only (`FrozenList`) | Implemented in `0.11.0` | Accessors, bounded observations, non-empty construction |
| Transformations and same-origin equality | Accepted | [ZEP-0224](../zeps/ZEP-0224.md) |
| Mutable containers and covariance | Accepted | [ZEP-0225](../zeps/ZEP-0225.md) |
| Joins and empty origins | Accepted | [ZEP-0226](../zeps/ZEP-0226.md) |
| Equations and multi-parameter containers | Accepted | [ZEP-0237](../zeps/ZEP-0237.md) |
| Standard-library adoption and cursors | Implemented | [ZEP-0227](../zeps/ZEP-0227.md); `Option`/`Step`/`Iterator`/`Generator`, API schema 30, stdlib API 28 |
| Multi-element affinity and `borrow` | Accepted | [ZEP-0235](../zeps/ZEP-0235.md), [ZEP-0236](../zeps/ZEP-0236.md) |
| Shape stability, `Slot`, `Snapshot` | Draft | [ZEP-0234](../zeps/ZEP-0234.md) |
| Read-only views | Accepted | [ZEP-0238](../zeps/ZEP-0238.md) |
| One-shot streams | Accepted (current end goal) | [ZEP-0197](../zeps/ZEP-0197.md) |

## Non-goals

- Accepting qualified arguments without an explicit admissibility marker.
- Automatically qualifying every container of a qualified value.
- A general origin-equation or lifetime surface; equations are derived from relative type parameters.
- Runtime origin identity, runtime variance checks, or a runtime scoped/affine descriptor.
- Per-element affinity tracking on read operations, or mutable affine containers.
- Replacing `Iterator`, `Step`, `Collector`, `CollectionBuilder`, or the collection contracts as part
  of the stream redesign.

## Open questions

- Should `fold` admit a scoped accumulator, making the result derived, or does that need a separate
  derived-accumulator rule?
- Should `contains` accept a compatible but different origin, or is strict same-origin permanent?

The stream, view, and parameter-mode questions are settled: terminal-only stream consumption with an
`IterableOnce` follow-up, effect-free `close` with effectful `dispose`/`cancel`, scoped refinement
contracts with per-collection views, and the `borrow`/ordinary parameter-mode edge from
[ZEP-0236](../zeps/ZEP-0236.md).

## References

- [design-document-22](design-document-22_scoped-and-affine-resources.md) — the scoped and affine
  value model.
- [design-document-04](design-document-04_mutability.md) — reference views and mutation.
- [design-document-06](design-document-06_intrinsic-arrays.md) — intrinsic collection models.
- [design-document-11](design-document-11_compilation-libraries-and-host-integration.md) — API
  index and separate compilation.
- [design-document-17](design-document-17_structural-equality-and-hashing.md) — structural equality.
- [design-document-19](design-document-19_generic-type-system.md) — generic admissibility and
  variance.
- [design-document-20](design-document-20_collection-contracts-v4.md) — collection contracts and the
  historical replayable-stream discussion.
- [design-document-21](design-document-21_suspendable-effects-and-one-shot-continuations.md) —
  one-shot continuations and generators.
