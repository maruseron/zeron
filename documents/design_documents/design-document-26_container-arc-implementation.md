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

`FunctionDescriptor` carries `scoped` parameter flags and a per-parameter `ParameterMode` list.
Part 17 compared the `once` flags invariantly in `TypeCompatibility.functionParametersAccept`.
Part 18 adds `borrow` as a third mutually exclusive mode, replaces the parallel `once` boolean list
with the mode enumeration plus a `borrow once` marker, and bumps the API-index schema to 29.
`borrow` is now both a method modifier and a parameter mode.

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
- Part 19 (ZEP-0237): stages 1-3 landed. A free function's return is admissible when its result
mentions a relative type parameter with exactly one source parameter; zero or two mentioners report
ZR2048. The body accepts the candidate parameter's origin, and a plain call records the result origin
from the candidate argument. The affine half also landed: an `admits once` relative result returns an
affine value through the result. A foreign-origin body rejection is not separately expressible: the
unique source parameter is the only way to obtain the type, so a mismatch has no body to write. The
scoped escape half is verified: `ScopedFlow.originOf` computes a relative call's origin on demand, so
returning `identity(file)` from a function with an unscoped result reports the ordinary escape error.
Stage 4 started: `GenericDescriptor` stores one qualifier per type argument (`Map<scoped K, scoped V>`),
the parser accepts a second qualified argument on a multi-argument application, and the canonical
single-parameter form still compares equal to a substituted application. Position-aware element
detection and the construction checks landed too: `ContainerQualifiers.elementPosition` answers the
declared position a member returns, so `get(index: Int): V` reads the value position; the scoped flow
keeps one origin per position and checks each construction argument against its own declared position
(a variadic tail binds to its element position), while two origins in one position still report
ZR2048. A construction whose positions disagree keeps an opaque container origin. `TypeFormatter`
prints a qualifier per position and `TypeSubstitution` keeps the position lists. The `Map` fixture
stays blocked on the rule widening below.

Stage 4 completed the multi-parameter surface. `AdmittedContainerRules` collects every admitted
parameter, and a declaration with more than one admitted parameter is checked by
`validateMultiParameter`: every position is element-bearing, a member may take one position and
return another (the `Map.get(key)` lookup) but not more than one position or the position it returns,
and a callback, a collection result, or a derived element type stays rejected. A multi-parameter
affine container and a mutable multi-parameter container stay rejected, so the write rule remains
one-write for a single position. `TypeResolver` checks a qualifier against the parameter at its own
position, `TypeCompatibility` compares per-position qualifiers, and a scoped key argument to a lookup
is accepted because the key is compared rather than stored. The read-only `Map` fixture is admitted,
the value position carries the value's origin, and a qualified argument on an unqualified position
reports ZR2046.

Stage 5 landed: a read-only multi-element container admits the two multi-source combinators `concat`
and `zip`. Each takes one container of the same element and returns the container. `concat` joins
the two input origins with the ZEP-0226 rule, so a differing pair records a fresh token; `zip`
pairs elements positionally, so both inputs must share one origin and a mismatch reports ZR2048. An
input with no origin is the empty case, so the other input's origin is the answer. Only the two
names are admitted; another member that takes the container stays rejected, and the affine shapes
stay out because combining them needs a transfer rule. The call-site origin replaces the ordinary
result origin for these calls, so `let joined = first.concat(second)` keeps the joined origin and an
element read from it cannot escape. A combinator body may return a fresh instance of its own
container built from the receiver and its one container argument; `ScopedFlow.checkReturn` accepts
that construction, while the call site keeps the joined or equal origin. The fixture therefore shows
working bodies rather than a placeholder.

Stage 6 landed: the API index writes one qualifier byte per type argument, so a multi-parameter
application such as `Map<scoped K, scoped V>` keeps each position's `scoped`/`once` origin across
separate compilation. Bit 0 is `scoped` and bit 1 is `once`; the canonical single-parameter form
still carries its qualifier in the outer flags and writes zeros in the position bytes, so both
construction paths compare equal. The encoding shares schema 28 with the part 13 variance meaning,
and `AdmittedContainerTest` round-trips both-qualified, key-only, value-only, and `once` positions.
All six stages of part 19 are landed.

- Part 18 (ZEP-0236): implementation landed. A parameter may carry the leading `borrow` mode,
  including `borrow once T`; modes are mutually exclusive as binding modes and invariant except
  that `(borrow T) -> U` is usable where `(T) -> U` is expected. Calls lend without consuming the
  caller binding, reject already-consumed values, and seal borrowed values against storage,
  return, raise, ordinary or `once` passing, and non-call-scoped capture; call-scoped closures
  propagate transitively. `once fn` and `borrow fn` methods use the same mode machinery, and
  external signatures reject `borrow`. `filter` is admitted on plain, scoped, and affine
  containers: ordinary pure predicates for plain and scoped receivers, `(borrow once T) -> Boolean`
  on affine receivers, derived results that preserve qualifier and origin, and affine filtering
  that moves kept elements and abandons dropped ones. The API index stores one parameter-mode byte
  per parameter and moves to schema 29. The grammar, guides, and TextMate grammar describe the
  parameter and method markers. All stages of part 18 are landed.
- Part 15 (ZEP-0227): implementation landed. Generic classes, contracts, and extensions accept
  `scoped` methods with receiver-tied results and conformance checks. Admitted shapes gain
  observation/borrow properties, closed `Option`/`Step` carrier returns, cursor references,
  transformation callbacks, and cursor-state mutators; properties reject element publication,
  references, and setters. `Option`, `Step`, `Iterator`, and `Generator` adopt the scoped markers,
  pattern binding carries the carrier origin, `Option` extensions work through scoped receivers,
  and unscoped control witnesses reject scoped options with a named diagnostic. The API index moves
  to schema 30 with the `borrow` property flag and the standard-library API version to 28.
- Part 20 (ZEP-0238): implementation landed on 2026-12-18, then adopted ZEP-0253 receiver-context
  contract variants to remove the separate `Scoped*` refinement contracts. The base collection
  contracts (`Iterable`, `Sized`, `RandomAccess`, `Sequenced`, `List`, `Set`, `Map`) declare
  ordinary and scoped variants, and views implement the base contracts through their scoped
  variants. Scoped `forEach`, `fold`, `any`, `all`, and `count` defaults depend on the scoped
  `iterator` variant; mutable collections support only the ordinary variants. Per-collection views
  and receiver-tied factories cover `ArrayList`, `ArrayDeque`, `LinkedList`, `ConsList`,
  `HashSet`, `SortedSet`, `HashMap`, and `SortedMap`, with receiver-tied `map` and `filter` on the
  sequence views. Concrete view receivers allow scalar observations, lookup and projection reads,
  and carrier origins while write members stay rejected. `AdmittedContainerTest` round-trips view
  contracts and scoped `iterator`, and `Zep0238AcceptanceTest` covers scoped iteration, view
  transforms, and structural mutation cursor invalidation across the viewed collections. Views
  and iterators are live and fail fast on structural changes with `A collection was modified during
  iteration.`; value replacement at an existing slot or key does not invalidate a cursor. Guides
  document the view surface and the fail-fast rule. The standard-library API version advances once
  to 29 together with part 7.
- Part 7 (ZEP-0197): implementation landed on 2026-12-18. Stages 1-4 supplied the one-shot
  runtime lifecycle, conformance removal, witness dispatch, and the `zeron.collections.Stream.*`
  extension module. Stage 5 audited and migrated `for`-over-stream call sites and guides. Stage 6
  consolidated the standard-library API version to 29 and documented the one-shot migration.
  Stage 7 marks stream extension operators and terminals `once`, makes `isClosed` a `borrow`
  inspection, makes `close` `scoped mut`, and gives `Stream.filter` the `borrow` predicate contract.
  The lifecycle state machine is shared internally with `Generator` through `OneShotLifecycle`
  while preserving the three exact stream panic messages. `once` constructors remain rejected by
  ZEP-0222, so stream constructors keep their plain result signatures.
- Follow-up Stream migration (ZEP-0253/ZEP-0259 adoption): `Stream` is now a `once class`, its
  consuming operations are `once`, and its `Functor`/`Filterable` implementations use affine
  receiver-context variants with explicit affine `filter`/`compact`. `Stream` no longer declares
  `Applicative` or `Monad`; receiverless `pure` has no variant model yet, which ZEP-0267 drafts.
