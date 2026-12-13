# Design document 26 — Container arc implementation plan

This page is the implementation home for the coordinated container-admissibility arc:
[ZEP-0224](../zeps/ZEP-0224.md), [ZEP-0225](../zeps/ZEP-0225.md),
[ZEP-0226](../zeps/ZEP-0226.md), [ZEP-0227](../zeps/ZEP-0227.md),
[ZEP-0235](../zeps/ZEP-0235.md), [ZEP-0236](../zeps/ZEP-0236.md),
[ZEP-0237](../zeps/ZEP-0237.md), and [ZEP-0238](../zeps/ZEP-0238.md).
The ZEPs own the semantics; this page owns the order, the shared model, and the file touch points so
the slices land against one stable surface. It is a work plan, not a second design.

## Why one home

The eight ZEPs share four mechanisms, and changing any one of them alone desynchronizes the others:

- the member-shape boundary in `AdmittedContainerRules`, which every slice widens;
- the function-type parameter mode (`once`, then `borrow`), which the transformation and filter
  slices both consume;
- origin metadata in `ScopedFlow`/`AffinityFlow` and the empty/join rules, which mutation,
  filtering, equations, and adoption all build on;
- the API-index encoding of qualifiers and parameter modes.

Implementing them in a different order would either widen the boundary twice or change the index
schema twice. This page fixes one order and one encoding.

## Order

The order follows the dependency graph in the scoped-resources workstream, not the ZEP numbers:

1. **Part 12 — [ZEP-0224](../zeps/ZEP-0224.md): scoped transformations and equality.**
   Callback positions and callback result qualifiers on the read-only multi-element fixture,
   independent and derived `map`/`flatMap`, `fold`/`forEach` as `borrow`, and same-qualifier
   same-origin equality with `contains`.
2. **Part 17 — [ZEP-0235](../zeps/ZEP-0235.md): affine function parameters.**
   Invariant `once` parameter-flag comparison, the separate `AffineList<T admits once>` fixture,
   construction promotion, and consuming transformations.
3. **Part 13 — [ZEP-0225](../zeps/ZEP-0225.md): mutable containers and variance.**
   The mutable admitted shape and origin-checked writes, declaration-site `out` with the qualifier
   gate, and projection composition.
4. **Part 14 — [ZEP-0226](../zeps/ZEP-0226.md): joins and empty origins.**
   Cross-origin joins with a fresh token, promotion, base-directed joins, empty-container origins,
   and the deferred mutable empty/`clear`/removal forms.
5. **Parts 18 and 19 — [ZEP-0236](../zeps/ZEP-0236.md) and [ZEP-0237](../zeps/ZEP-0237.md).**
   `borrow` function parameters and `filter`; relative equations, free-function scoped returns,
   per-position container origins, and the combinators. These can proceed side by side once parts
   14 and 17 are stable.
6. **Part 15 — [ZEP-0227](../zeps/ZEP-0227.md), then part 20 — [ZEP-0238](../zeps/ZEP-0238.md).**
   Generic scoped methods and the standard-library sum/cursor types, then the refinement contracts
   and read-only views for the mutable collections.

Part 7 ([ZEP-0197](../zeps/ZEP-0197.md)) consumes the result and stays last.

## Shared model

### Member-shape boundary

`AdmittedContainerRules` keeps the read-only single-slot and multi-element branches. Each slice adds
one explicit shape check instead of a generic exception:

- part 12 adds `contains(value: T): Boolean` and the callback-taking transformation set whose
  result is either an ordinary scalar (`fold`/`forEach`) or the container's own type parameterized
  only by member type parameters (`map`/`flatMap`);
- part 17 adds the affine branch on the separate `AffineList` fixture;
- part 13 adds the mutable branch (`mut fn put(value: T): Unit`, `borrow` reads only);
- parts 15 and 20 add the observation, cursor, and carrier categories.

The boundary never infers provenance from a body. A shape outside the current slice is rejected with
`ZR2047` and a message that names the owning proposal.

### Function-type parameter mode

`FunctionDescriptor` already carries `scoped` parameter flags and `once` parameter flags. Part 17
compares the `once` flags invariantly in `TypeCompatibility.functionParametersAccept`. Part 18 adds
`borrow` as a third mutually exclusive mode and replaces the parallel boolean lists with one
per-parameter mode enumeration, with an API-index schema bump. Until part 18, `borrow` is a method
modifier only.

### Origins and the parser

Origins stay compiler-internal. The parser reads the inner writable form and normalizes to the
canonical outer form; `scoped T` over a relative `admits scoped` type parameter is the derived form
and is admitted with part 12's expected-type selection. `scoped Any` and `once Any` do not exist
in any slice.

### Diagnostics

`ZR2041` stays the general scoped-value escape/use error, `ZR2045` the affine one, `ZR2046` the
unadmitted qualified argument, and `ZR2047` the unsupported admitted-container member. Part 14 adds
`ZR2048 INVALID_SCOPED_RELATIONSHIP` for mixed-origin construction, an empty value that cannot adopt
a required origin, a joined origin used as write authority or `scoped Self`, and a relative result
with no or multiple source parameters. The catalog entry and
`src/main/resources/errorcode/ZR2048.md` exist already so later slices can route to it.

## File touch points by slice

| Slice | Primary files |
| --- | --- |
| 12 | `AdmittedContainerRules`, `ScopedFlow`, `ContainerQualifiers`, `TypeCompatibility` (equality precondition) |
| 17 | `TypeCompatibility.functionParametersAccept`, `Parser` (`AffineList` normalization), `AffinityFlow`, `AdmittedContainerRules` |
| 13 | `AdmittedContainerRules`, `ScopedFlow` (write exemption), `TypeCompatibility` (qualifier gate), `VariancePositionValidator` |
| 14 | `ScopedFlow.joinBranchOrigins`, `AffinityFlow.joinBranchResults`, empty-origin adoption |
| 18 | `Parser.matchBindingMarkers`, `FunctionDescriptor`, `TypeCompatibility`, `AffinityFlow`, `ZeronLibraryIndex` |
| 19 | `DeclarationResolver`, `ScopedFlow.checkReturn`, `AffinityFlow.checkReturn`, `CallResolver`, `ContainerQualifiers` |
| 15, 20 | `src/main/resources/stdlib/`, `AdmittedContainerRules`, `ZeronLibraryIndex`, `ZeronVersions` |

## Status

- Part 12 (ZEP-0224): implementation landed at the analysis and runtime level. The independent and
  derived transformation shapes are admitted, `scoped T`/`scoped U` over relative parameters parse,
  expected-type selection chooses the shape, `fold`/`forEach`/`map` calls resolve on the fixture, and
  container equality derives from one `Eq<T>` element evidence with a static same-origin precondition
  for `==`/`!=` and `contains`. The `ZR2048` diagnostic is catalogued.
- Runtime equality: each admitted scoped container gets a generated `$zeron$eq(owner, owner,
  MethodHandle)` helper that compares stored `T` and `Array<T>` components in declaration order. The
  call site adapts the element `Eq<T>` handle to the erased `(Object, Object) -> boolean` shape, so
  reference elements use a checkcast and primitive elements would box. Only scoped-admitting
  containers with element-bearing storage qualify; structural equality and hashing on a multi-element
  affine container report ZR2049.
- The primitive-element gap is fixed: a named constructor with a variadic parameter now converts its
  fixed arguments against the factory's erased shape, so `AffineList.of(20)` boxes the element and
  compiles. The runtime equality test still uses reference elements.
- Part 17 (ZEP-0235): stages 1-4 landed. Function-type compatibility compares the `once` parameter
  mode invariantly in both directions, including through reference wrappers and receiver function
  types; receiver function-type parameter lists parse the binding markers, and newtype shape
  rebuilding keeps the affinity flags. Stage 2 admits `AffineList<T admits once>` with a public
  variadic factory as a multi-element fixture, consumes element accessors through an affine
  receiver, promotes mixed construction to an affine result, and allows the construction-only
  `once T...` form on a named constructor. Stage 3 admits the independent and derived
  `map`/`flatMap`, `fold`, and `forEach` shapes: the transformation consumes the receiver, its
  element callback parameter is `once`, and a plain callback, a plain receiver, or `contains` stays
  rejected. Structural equality, derived `Eq`, and derived `Hashable` on a multi-element affine
  container report ZR2049. A consuming `map` and `forEach` call compiles and runs. The library index
  round-trips the element and callback modes, and the functions and collections guides describe the
  parameter mode and the result split.
- Part 13 (ZEP-0225): stages 1-4 landed. A `T admits scoped` class with one
  `mut put(value: T): Unit` is admitted as a mutable container; the write requires a sealed `&` view
  and a same-origin argument, rejects unscoped and affine arguments, and the shape rejects `clear`,
  `remove`, a second write, a mutable property, and a mutable affine container. Declaration-site
  `out T` is accepted on read-only admitted shapes, and the new qualifier gate in
  `TypeCompatibility.ensureAssignable` rejects an assignment that changes `scoped` or `once` on the
  same container. Stage 3 rejects an `in` projection in result position and on a scoped container,
  and the admitted write body may store its own parameter; a compiled write through the sealed `&`
  view runs and its effect is observable. Stage 4 moves the API-index schema to version 28; the
  index round-trips the mutable shape, its write member, the `admits scoped` marker, and a covariant
  `out` parameter. A same-origin covariance test covers both directions.
- Part 14 (ZEP-0226): stages 1-4 landed. A cross-origin join records one fresh origin token, a
  mixed scoped/unscoped join promotes to the scoped origin, and an affine branch keeps `once`.
  Mixed-origin container construction stays strict and reports ZR2048. A zero-argument `empty`
  constructor is admitted, an empty value adopts the expected scope at its use site, and a local
  bound to the unqualified type cannot enter a scoped use. A mutable container admits an empty
  factory, `mut fn clear(): Unit`, and removal that returns the element's empty form under the
  receiver's origin. Stage 5 routes a non-adoptable empty write value to ZR2048. Stage 6 is the
  documentation and validation pass. All six stages are landed. The validation list is covered:
  cross-origin joins (including the escape half), mixed promotion, affine `once`, empty adoption,
  origin-free locals, empty-with-non-empty joins, mutable emptying and removal (static and runtime),
  and the `scoped Any` parse rejection. The API index needs no change: the schema stays at 28 and the
  index round-trip test passes. Base-directed joins use the existing common-parent relation and add
  no origin code of their own.
- Parts 18, 19, 15, and 20: designs accepted; implementation not started.
