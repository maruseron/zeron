# Scoped and Affine Resources

| Field | Value |
| ----- | ----- |
| Status | Implemented for scoped parameters, receivers, contracts, extensions, resource blocks, and binding-level `once`/`borrow`; container-level composition is specified in [design-document-23](design-document-23_container-admissibility-and-one-shot-collections.md) |
| Updated | 2026-12-12 |
| Applies to | [ZEP-0160](../zeps/ZEP-0160.md), [ZEP-0161](../zeps/ZEP-0161.md), [ZEP-0185](../zeps/ZEP-0185.md), [ZEP-0158](../zeps/ZEP-0158.md), [ZEP-0162](../zeps/ZEP-0162.md), [ZEP-0222](../zeps/ZEP-0222.md), [ZEP-0223](../zeps/ZEP-0223.md), [ZEP-0235](../zeps/ZEP-0235.md), [ZEP-0236](../zeps/ZEP-0236.md), [ZEP-0237](../zeps/ZEP-0237.md), [ZEP-0214](../zeps/ZEP-0214.md) |

## Purpose

This document is the cross-cutting design record for Zeron's non-escaping values (`scoped`) and
at-most-once bindings (`once`/`borrow`). It gathers the model that the individual proposals
implement, explains how the pieces compose, and states what is still open.

The proposals remain authoritative for their own surfaces:

- [ZEP-0160](../zeps/ZEP-0160.md) defines scoped parameters, origin tokens, sealing, and escape
  checking.
- [ZEP-0161](../zeps/ZEP-0161.md) defines `scoped fn` receivers and receiver-tied results.
- [ZEP-0185](../zeps/ZEP-0185.md) defines scoped contract requirements, defaults, and extensions.
- [ZEP-0158](../zeps/ZEP-0158.md) defines expression-valued resource blocks.
- [ZEP-0222](../zeps/ZEP-0222.md) defines the binding-mode model of `once` and `borrow`.
- [ZEP-0235](../zeps/ZEP-0235.md) defines affine function parameters and consuming transformations.
- [ZEP-0236](../zeps/ZEP-0236.md) defines `borrow` parameters and the filtering contract.

Container admissibility, normalization, joins, equations, and one-shot collections build on this
document and are recorded in
[design-document-23](design-document-23_container-admissibility-and-one-shot-collections.md).

## Why these are attributes, not types

The central design decision is that `scoped` and `once` are **declaration attributes** with flow
consequences, not type constructors:

- `scoped &File` and `&File` share a JVM descriptor; no wrapper is allocated and no hidden parameter
  is added.
- `once Stream<T>` and `Stream<T>` share a descriptor; the moved state is compile-time flow state.
- There is no `scoped T <: T`, no `T <: once T`, no scoped/affine top, and no general region or
  lifetime algebra.

This avoids adding a descriptor to every exhaustive switch, a subtyping edge, variance, per-origin
join lattices, or origin identity in the API index. The non-escape property is a property of the
**binding**, and at-most-once is a property of the **use**, so both live in flow analysis.

The cost is conservative checking: a scoped value is sealed to `scoped` members, and an affine value
is sealed to `once`/`borrow` members. The alternative — a full ownership or lifetime system — is
explicitly out of scope.

## The scoped model

### Surface and canonical form

`scoped` is a contextual modifier in parameter, receiver, and `scoped fn` result positions:

```zeron
fn inspect(file: scoped &File): Long = file.checksum();

fn open<T>(path: String, body: (scoped &File).() -> T): T;

public class File {
    public scoped fn readerView(): scoped &Reader = this.reader;
    public scoped mut fn readLine(): String = ...;
}
```

The canonical spelling is `scoped &T?`: `scoped` outermost, then `?`, then `&`. `scoped` is not
written in an ordinary local annotation; a local acquires the attribute from its initializer.
Version 1 restricts the base type to a non-generic nominal class or contract (optionally under `&`
and/or `?`) and, on a `scoped fn` result, `Self`. Generic instantiations were later admitted through
the admissibility markers; that is
[design-document-23](design-document-23_container-admissibility-and-one-shot-collections.md).

### Origin tokens

Every scoped value carries an internal origin token. Tokens are compiler-internal: never written in
source, reified, or serialized. They support identity comparison only — no subtyping, join, top, or
variance between tokens.

| Origin | Introduced by | Ends when |
| --- | --- | --- |
| parameter | A scoped parameter at a call | The callee returns |
| local | An immutable local initialized from a scoped value | The local's scope ends |
| receiver | A `scoped fn` receiver | The receiver's scope ends |
| block | A resource-block receiver | The block exits |

A scoped parameter is origin-polymorphic at the call site: the callee receives a fresh abstract
token for that position, so two scoped parameters have distinct tokens even when the caller passes
the same value twice. The callee cannot combine them, join them, or return either as a receiver-tied
result. A local inherits its initializer's token; a receiver-tied result carries the receiver's token.

There is no `scoped Any` and no synthesized scoped type. A join that would need one is rejected and
names the two origins. Cross-origin joins of ordinary scoped values are not part of this model; the
container-level join rule is in
[design-document-23](design-document-23_container-admissibility-and-one-shot-collections.md).

### Flow and sealing

Inside a body, a value is scoped when it is a scoped parameter, a resource-block receiver, a local
initialized from a scoped expression or restricted receiver, or a receiver-tied result of a `scoped`
method.

A scoped value may initialize only an immutable `let` binding. The binding inherits the token and is
itself sealed. A `var` initialized from a scoped value, and reassignment of a scoped binding, are
rejected to avoid a flow merge between tokens.

A scoped value is **sealed**. It may be used only as:

- the receiver of a `scoped` method;
- an argument to a `scoped` parameter, including a scoped receiver parameter of a function value;
- the scrutinee of a null or type test, and an operand of referential equality (`===`, `!==`);
- a cast that preserves the attribute;
- the initializer of an immutable local.

Every other use is rejected: reading a field or property, indexing, iterating, spreading, calling an
ordinary or extension method, passing it to an unscoped parameter or constructor, or handing it to a
host call. The reason is uniform: any ordinary member can retain its receiver, return an alias, or
publish it through a field, and the compiler cannot inspect every body.

An `if`, `when`, or `match` expression is scoped only when every branch is scoped with the same token.
A branch that produces an ordinary value cannot be joined with a scoped branch; two scoped branches
with different tokens are rejected.

### Escape positions

A scoped value may not be returned from a free function, lambda, or block that outlives the token;
assigned to an ordinary local, parameter, or field; stored in a global, static, array, tuple, or
generic container; captured by an escaping closure or stored as a function value; raised as an
effect payload or mentioned in an effect row; used as a type argument, reified type, annotation, or
host argument; boxed into `Any`; or exposed through an unscoped result.

A cast that keeps the attribute does not launder the value: `as Contract` still produces a sealed
value. The diagnostic names the value, the origin, and the escape path.

### The receiver inside its own declaration

A `scoped fn` receiver is not a sealed `scoped T` value. Inside its own declaration, `this` keeps
ordinary member access and carries only a non-escape restriction; a local initialized from `this` is
a scoped value and is sealed.

This is the deliberate asymmetry: a method body needs the type's own members, while a caller holding
a scoped value must not be able to reach them. The check is on the receiver value at the boundary,
not a proof about the object graph. Calls to ordinary members of the same receiver are trusted
internal implementation, so a library author can still publish the receiver from inside the type.
The feature catches accidental returns, stores, captures, and unscoped argument passing.

### Resource blocks

A resource block is a call whose trailing receiver lambda receives a scoped block origin:

```zeron
fn firstLine(path: String): String raises IoFailure + DisposeFailure =
    File.open(path) { readLine() };
```

The block's receiver is sealed with a block origin; only `scoped` members are callable through it,
and the receiver cannot escape the block. A block that tries to return the receiver is rejected
because the block result type is unscoped. The block argument must be an inline receiver-lambda
literal; passing a stored receiver function is rejected so the block is never materialized and is
invoked exactly once. `scoped` does not imply exactly-once by itself — the inline-literal rule
supplies the multiplicity guarantee for the block form.

Acquisition is left-to-right, disposal right-to-left. Disposal runs on normal completion, `return`,
`break`/`continue` targeting an enclosing construct, raised effects, and host exceptions. A `return`
inside a scoped block is rejected because it would cross the disposal boundary. Cleanup failure is
reported through `DisposeFailure`, which preserves `bodyFailure` and `suppressed` when both the body
and cleanup fail.

## The affine model: `once` and `borrow`

### A binding mode, not a type qualifier

`once` marks a binding and its usage rule; it does not change the declared type. There is no
`once T <: T` or `T <: once T`. A plain value may be moved into a `once` parameter; an affine binding
may not be used where an ordinary reusable value is expected. A local acquires affinity from its
initializer or a move, not from an explicit annotation: `let s: once Stream<T> = ...` is rejected.

`borrow` is the non-consuming observation mode. It constrains the **binding**, not the pointee: a
`borrow &T` parameter may call `&T`'s mutating members and assign through it, but it may not move,
copy, or retain the reference itself.

### The moved set

A value produced by a `once` context may initialize only an immutable `let` binding. Such a binding
starts **unconsumed**; a consuming operation marks it **consumed**, and every later use on any path
is rejected. Moving it with `let b = a` consumes `a` and leaves `b` unconsumed.

The moved-declaration set is not limited to `once`-typed declarations. A plain local joins the set
when a consuming operation uses it:

```zeron
let s = Stream.from(source);   // plain local, not declared `once`
s.forEach(print);              // `forEach` is `once`; `s` becomes moved
s.forEach(print);              // rejected: `s` was consumed
```

Consumption is permitted only on a **movable place**: locals, parameters, temporaries, and the result
of a `once`-returning call. Fields, properties, globals, array elements, `scoped` or borrowed values,
captured variables, and anything reached through a borrow are not movable.

Consuming a binding consumes it even when the callee raises an effect or throws. The caller cannot
rely on the binding after handing it over. The moved-declaration set is local to a callable; it is
not interprocedural and is not inferred from textual use count — it records whether the single
permitted consumption has happened.

### Control flow

- **Branches:** only paths that reach the join are considered. If any reaching path consumes the
  binding, it is consumed after the join; a branch that does not consume leaves it conditionally
  available, so it is treated as consumed.
- **Branch results:** an `if` or `match` expression is affine if any contributing branch produces an
  affine value. A plain branch is promoted to affine at the result. Promotion is a restriction, not
  a type join, and adds no subtype edge.
- **Loops:** an affine binding declared outside a loop body cannot be consumed inside it, because
  the body may run more than once and the binding cannot be reinitialized between iterations. A
  binding declared inside the body is fresh per iteration and may be consumed within it.
- **Early exit:** `return`, `break`, `continue`, and raised effects consume on the path they take.
- **Tests and casts:** null and type tests preserve affinity; a cast that keeps affinity is allowed
  and no cast removes it.

### Consuming and borrowing operations

| Operation | Effect on the `once` binding |
| --- | --- |
| Pass to a `once` parameter | Consumes |
| Call a `once` method on the receiver | Consumes |
| `let b = a` | Moves; consumes `a` when `a` is affine |
| Return from a `once` result context | Consumes |
| Call a `borrow` method | Does not consume |
| Null test, type test, referential equality | Does not consume |
| Pass an affine value to an ordinary or `scoped`-only parameter | Rejected |
| Store an affine value in a field, property, global, array, or container | Rejected |
| Capture an affine value by a lambda or store it as a function value | Rejected |
| Raise an affine value as an effect payload | Rejected |
| Use an affine value as a type argument, reified type, annotation, or host argument | Rejected |

On a sealed affine value, only `once` and `borrow` members are callable, plus the permitted tests.
Ordinary methods are the default for ordinary values; without the sealing rule, no static affinity
promise would be meaningful.

### `once` and `borrow` on function types

A function type marks how the callee may use each parameter:

| Mode | Caller after the call | Callee may read | Callee may consume or move | Callee may retain, capture, or return |
| --- | --- | --- | --- | --- |
| ordinary `T` | keeps the binding | yes | no, unless `T` is `once` | yes, because `T` is reusable |
| `borrow T` | keeps the binding and its consumption state | yes | no | no |
| `once T` | binding is consumed | yes | yes, at most once | yes, within the call's ownership |

A function value with a `once` or `borrow` parameter is itself ordinary and reusable: each call
consumes or lends its own argument. `once` on the receiver of a receiver function type, and on a
function-type result or the value itself, is rejected; declare a `once` method instead.

Parameter modes are invariant between ordinary and `once`. `borrow` sits below both: a
`(borrow T) -> U` value is usable where `(T) -> U` is expected, but not the reverse, and nothing else
is relaxable. A lambda takes its modes from the expected function type; explicit inline mode
annotations on lambda parameters are not part of this slice.

A lambda may capture a borrowed value, but the resulting closure is **call-scoped**: it may be
invoked, and passed to a `borrow` parameter, during the call, and may not be stored, returned, raised,
or passed to an ordinary or `once` parameter. Sealing propagates transitively, which makes the
capture question decidable without asking whether a closure outlives a call.

## Composition: `scoped once`

`scoped` and `once` compose. The canonical order is `scoped once`, followed by the existing reference
and nullability order:

```text
scoped once &T?
```

`once scoped`, `scoped scoped`, and `once once` are rejected. The two axes are independent:

- `scoped` prevents escape through returns, fields, containers, captures, raised effects, and host
  boundaries.
- `once` adds the moved-declaration set and the consuming/borrowing distinction.

`once` seals on its own; it does not require the combined form. `scoped once` adds confinement on top
of affinity. Inside a `once` or `scoped` method, `this` starts unconsumed; inside a `scoped` method it
remains a restricted receiver rather than a sealed value, matching the receiver asymmetry above.

## Declarations and conformance

Scoped/affine flags are declaration metadata, not part of type equality. Conformance compares them
with a deliberate direction:

| Position | Requirement | Implementation | Allowed? | Reason |
| --- | --- | --- | --- | --- |
| receiver | scoped | scoped | Yes | Same restriction |
| receiver | scoped | unscoped | No | The implementation receiver could escape |
| receiver | unscoped | scoped | Yes | The implementation restricts itself further |
| parameter | scoped | scoped | Yes | The implementation accepts a sealed argument |
| parameter | scoped | unscoped | No | The implementation could retain a sealed argument |
| parameter | unscoped | scoped | Yes | Callers pass ordinary values; the implementation restricts itself |
| result | scoped | scoped | Yes | Both are receiver-tied |
| result | scoped | unscoped | No | The contract promises a receiver-tied view |
| result | unscoped | scoped | No | Callers expect an independent value |
| result | unscoped | unscoped | Yes | Same result |

Receiver and parameter flags are monotone in the safe direction: an implementation may add a
restriction but may not remove one. The result flag is exact. The same shape applies to `once` and
`borrow`: a `once`/`borrow` requirement may not be dropped, a `borrow` requirement must be satisfied
by a `borrow` implementation, and a `once` result must match exactly.

A contract `Self` result is substituted with the implementing final class, so
`scoped fn view(): scoped Self` requires a receiver-tied result of that class; a plain `Self` result
is an ordinary same-type result. Scoped methods are allowed on contract requirements, contract
defaults, class overrides, and extension methods. They are rejected on static receivers,
constructors, properties, setters, free functions, local functions, and `scoped extension`.

## Containers

A container of scoped or affine elements does not follow automatically from the attribute model:
`Box<scoped T>` must not expose an unscoped element, and a container of affine values must not
duplicate them. That requires admissibility markers, normalization, receiver-conditional member
views, joins, equations, and standard-library adoption.

Those rules are recorded in
[design-document-23](design-document-23_container-admissibility-and-one-shot-collections.md). The
short version:

- `admits scoped` / `admits once` opt a type parameter in.
- `Box<scoped T>` normalizes to `scoped Box<T>` internally, while source keeps the inner form.
- Element-returning members are rewritten at the call site to the receiver's origin or affinity.
- The container is invariant until a no-leak proof for covariance is established.
- Origins and affinity are static and never reified.

## Runtime and API index

There is no runtime representation change. `scoped &File` and `&File` have the same JVM descriptor;
`once Stream<T>` and `Stream<T>` do too. No wrapper, hidden parameter, origin identity, or moved
state is serialized.

The API index and separate-compilation metadata record:

- the `scoped` and `once` flag on each parameter and result position;
- the `scoped`, `once`, and `borrow` method modifiers;
- that a scoped result is receiver-tied (`receiver`) rather than an absolute origin identity;
- the `admits scoped` / `admits once` markers on type parameters;
- relative origin markers (`receiver`, `parameter`, `block`) and normalized container forms for
  admitted containers;
- the per-parameter mode enumeration (`ordinary`, `borrow`, `once`) used by function types;
- flag invariance for function signatures and the monotone rules for conformance.

`API_INDEX_SCHEMA_VERSION` is bumped once per release cycle for the whole surface; scoped, `Self`,
affine, and container flags share the bump. `STANDARD_LIBRARY_API_VERSION` advances only when a
standard-library signature adopts a modifier or marker. Scoped and affine values do not cross the
host boundary: external declarations, Java methods/fields/constructors, SAM conversion, and `unsafe`
host access may not mention them, because a Java caller cannot honor the promise.

## Diagnostics

The scoped/affine surface uses these families:

| Code | Meaning |
| --- | --- |
| `ZR2041` | A scoped or affine value is used where the version-1 boundary rejects it: escape, storage, capture, host boundary, or a declaration that did not opt in |
| a moved-value family | A `once` binding is used after consumption, stored, captured, consumed inside a loop, or passed to a non-consuming parameter |
| `ZR2046` | A qualified type argument is supplied to a parameter that does not declare the matching `admits` marker |
| `ZR2047` | An admitted container exposes a member shape outside the admitted surface |
| `ZR2048` | An invalid scoped relationship: mixed-origin construction, an empty value that cannot adopt a required origin, or a joined origin used as write authority or `scoped Self` |

Diagnostics name the value or binding, the origin where relevant, and the escape or consumption
path. The compiler assigns the next free `ZR20xx` code when a new family lands and adds an
explanation page under `src/main/resources/errorcode/`.

## Current status

| Area | State | Notes |
| --- | --- | --- |
| Scoped parameters and locals | Implemented | Flow tokens, sealing, escape checking, `let`-only binding |
| `scoped fn` / `scoped mut fn` | Implemented | Receiver asymmetry, receiver-tied results, receiver stability |
| Scoped contracts and extensions | Implemented | Monotone receiver/parameter flags, exact result flag |
| Resource blocks | Implemented | Block origin, inline literal, LIFO disposal, `DisposeFailure` |
| Binding `once` and `borrow` | Implemented | Moved set, branch/loop rules, sealing |
| Affine function parameters | Implemented | Expected-type lambda acquisition, invariant modes |
| `borrow` parameters and call-scoped closures | Implemented | Safe subtyping edge from `borrow` to ordinary |
| `scoped once` composition | Implemented | Canonical `scoped once &T?` |
| Generic scoped methods | Deferred to container arc | [ZEP-0227](../zeps/ZEP-0227.md) |
| Containers | See design-document-23 | Admissibility, normalization, joins, equations |

## Non-goals

- A general move or ownership system, or linear/exactly-once types.
- General region inference, named lifetimes, or user-facing lifetime syntax. Whether to add any
  user-facing origin syntax remains an open question; the current model deliberately has none.
- Borrow checking of aliases, or uniqueness of a reference.
- Scoped/affine primitives, arrays, tuples, function values, effect rows, reified types, or host
  signatures.
- Runtime origin identity, runtime reuse checks, or a runtime ownership model. The one-shot stream
  lifecycle is a runtime backstop, not part of this static model.

## Open questions

- Should an explicit scoped local annotation be added, or should acquisition stay implicit from the
  initializer?
- Should a scoped value be allowed in a local `yield` or value block that stays within the same
  origin?
- Should free functions with one scoped parameter be allowed to declare receiver-tied results?
- Should `scoped` property getters be designed, or should receiver-tied properties remain `scoped fn`
  methods?
- Does the continuation escape question need a named scope token rather than this attribute?
- Should a user-facing lifetime or origin syntax ever be introduced, or is the attribute model the
  permanent surface?

## References

- [design-document-23](design-document-23_container-admissibility-and-one-shot-collections.md) —
  admissibility, normalization, joins, and one-shot collections.
- [design-document-04](design-document-04_mutability.md) — `&` as a capability, not ownership.
- [design-document-11](design-document-11_compilation-libraries-and-host-integration.md) — API
  index and separate compilation.
- [design-document-21](design-document-21_suspendable-effects-and-one-shot-continuations.md) —
  one-shot continuations and resource lifetime.
- [guide 08](../../guide/08-references-and-mutation.md) — reference views and mutation.
- [guide 13](../../guide/13-generics.md) — generics and admissibility.
- [guide 26](../../guide/26-resource-management.md) — resource management.
