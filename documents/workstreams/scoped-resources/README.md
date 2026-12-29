# Scoped Resources

| Field | Value |
| --- | --- |
| Status | Active |
| ZEPs | [ZEP-0184](../../zeps/ZEP-0184.md), [ZEP-0160](../../zeps/ZEP-0160.md), [ZEP-0161](../../zeps/ZEP-0161.md), [ZEP-0185](../../zeps/ZEP-0185.md), [ZEP-0158](../../zeps/ZEP-0158.md), [ZEP-0162](../../zeps/ZEP-0162.md), [ZEP-0197](../../zeps/ZEP-0197.md), [ZEP-0202](../../zeps/ZEP-0202.md), [ZEP-0214](../../zeps/ZEP-0214.md), [ZEP-0222](../../zeps/ZEP-0222.md), [ZEP-0223](../../zeps/ZEP-0223.md), [ZEP-0224](../../zeps/ZEP-0224.md), [ZEP-0225](../../zeps/ZEP-0225.md), [ZEP-0226](../../zeps/ZEP-0226.md), [ZEP-0227](../../zeps/ZEP-0227.md), [ZEP-0234](../../zeps/ZEP-0234.md), [ZEP-0235](../../zeps/ZEP-0235.md), [ZEP-0236](../../zeps/ZEP-0236.md), [ZEP-0237](../../zeps/ZEP-0237.md), [ZEP-0238](../../zeps/ZEP-0238.md), [ZEP-0252](../../zeps/ZEP-0252.md), [ZEP-0253](../../zeps/ZEP-0253.md), [ZEP-0259](../../zeps/ZEP-0259.md), [ZEP-0267](../../zeps/ZEP-0267.md), [ZEP-0273](../../zeps/ZEP-0273.md) |

## Mission

Add non-escaping scoped values and expression-valued resource blocks without introducing
user-facing lifetime annotations, general move semantics, manual close calls, or a runtime ownership
model. Scoped values must compose with the response-typed effects, structured concurrency, and
continuation semantics shipped in `0.9.0`.

## Scope and terminology

Origins are compiler-internal metadata attached to expressions and declarations; they are not source
types. No source-level lifetime, region, or origin syntax is required today, and whether to add
user-facing origin syntax remains an open decision.

`once` is at-most-once binding affinity, and `borrow` is a read-only lending mode. Together they add
targeted compiler rules for consuming and inspecting values; they do not add general move semantics,
linear or exactly-once types, or a user-visible ownership/borrowing calculus. Scoped values prevent
escape; they are not ownership.

## Direction

The workstream's original goal was shipping scoped resource handles, including the scoped
lambda-handle and resource-block forms; it is complete: parts 1–6 shipped the resource model across
`0.10.0` and `0.11.0`. The current end goal is the one-shot `Stream` and
`Iterator` lifetime surface in part 7 ([ZEP-0197](../../zeps/ZEP-0197.md)). Parts 8–20 supply the
container-admissibility arc that the static stream surface needs; part 9 is the separate 1.0 resource
contract.

Part 7 is therefore intentionally the final execution step even though it carries the number 7. Part
numbers follow ZEP allocation order, not execution order.

## Parts

| Part | Milestone | ZEP | Scope | Depends on | Status | Shipped |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | A | [ZEP-0184](../../zeps/ZEP-0184.md) | Nominal `Self` in class bodies and contract results | — | Shipped | `0.10.0` |
| 2 | A | [ZEP-0160](../../zeps/ZEP-0160.md) | `scoped` non-escape attribute, origin tokens, sealing, and escape checking | 1 | Shipped | `0.10.0` |
| 3 | A | [ZEP-0161](../../zeps/ZEP-0161.md) | Class `scoped fn` / `scoped mut fn`, explicit `scoped Self` results, and sealing call rules | 1, 2 | Shipped | `0.10.0` |
| 4 | A | [ZEP-0185](../../zeps/ZEP-0185.md) | Scoped contract requirements and defaults, overrides, and extension methods | 1, 2, 3 | Shipped | `0.10.0` |
| 5 | A | [ZEP-0158](../../zeps/ZEP-0158.md) | Expression-valued resource blocks with scoped receivers | 1, 2, 3 | Shipped | `0.11.0` |
| 6 | A | [ZEP-0162](../../zeps/ZEP-0162.md) | Version-1 rejection boundary for scoped generics, containers, arrays, and type parameters | 2, 3 | Shipped | `0.11.0` |
| 7 | F | [ZEP-0197](../../zeps/ZEP-0197.md) | One-shot `Stream` and `Iterator` lifetime surface: `once` methods, `Stream.close`, cursor results, and terminal sealing | 8, 10, 11, 12, 15, 17, 18, 20 (plus 13, 14, 19 transitively) | Shipped | `0.12.0` |
| 8 | B | [ZEP-0202](../../zeps/ZEP-0202.md) | Read-only single-slot generic admissibility: `admits scoped`/`admits once`, normalization, introduction/elimination, receiver views, and API-index encoding | 2, 3, 6, 10 | Shipped | `0.11.0` |
| 9 | A | [ZEP-0214](../../zeps/ZEP-0214.md) | Resource-management contract for 1.0: synchronous lexical scope, standard-library entry-point coverage, and explicit async/ownership boundaries | 1-7 and 15 (shipped) | Shipped | `0.13.0` |
| 10 | B | [ZEP-0222](../../zeps/ZEP-0222.md) | `once` affinity attribute, consuming and `borrow` methods, moved-set flow, and the version-1 type-position boundary | 2–3 | Shipped | `0.11.0` |
| 11 | B | [ZEP-0223](../../zeps/ZEP-0223.md) | Read-only multi-element fixture: `FrozenList` element reads, indexed access, non-empty construction, observations, and receiver views | 8 | Shipped | `0.11.0` |
| 12 | C | [ZEP-0224](../../zeps/ZEP-0224.md) | Scoped transformations and structural equality: callback result qualifiers, derived and independent results, `borrow` folds, and same-origin comparison | 11 | Shipped | `0.12.0` |
| 13 | D | [ZEP-0225](../../zeps/ZEP-0225.md) | Mutable containers, write origin checks, declaration-site covariance, and use-site projections | 11, 12, 17 | Shipped | `0.12.0` |
| 14 | D | [ZEP-0226](../../zeps/ZEP-0226.md) | Cross-origin and affine joins without a top type, scope promotion, base-directed joins, empty-container origins, and the deferred mutable empty, `clear`, and removal forms | 11–13 | Shipped | `0.12.0` |
| 15 | E | [ZEP-0227](../../zeps/ZEP-0227.md) | Standard-library admissibility surface: scoped generic methods, cursor/observation/carrier shapes, `Option`/`Step`/`Iterator`/`Generator`, and empty cases | 11–14, 18 | Shipped | `0.12.0` |
| 16 | E | [ZEP-0234](../../zeps/ZEP-0234.md) | Container index surface: `shapes stable`, `Slot<E>` values, and immutable snapshot views | 13, 15, 20 | Draft | — |
| 17 | C | [ZEP-0235](../../zeps/ZEP-0235.md) | Affine function parameters and consuming transformations: function-type `once` parameters, the `AffineList` fixture, multi-element affinity, and at-most-once element transfer | 11, 12 | Shipped | `0.12.0` |
| 18 | C | [ZEP-0236](../../zeps/ZEP-0236.md) | `borrow` function parameters and container filtering: read-only predicates, derived empty results, affine transfer/drop, and the one-shot stream predicate contract | 11, 12, 14, 17 | Shipped | `0.12.0` |
| 19 | D | [ZEP-0237](../../zeps/ZEP-0237.md) | Origin equations, free-function scoped returns, per-parameter container origins, multi-source combinators, and per-position qualifier encoding in the API index | 11–14 | Shipped | `0.12.0` |
| 20 | E | [ZEP-0238](../../zeps/ZEP-0238.md) | Read-only views for mutable collections: view contracts, `Iterable`/`Sized`/`List` adoption, the `for` protocol, and `Set`/`Map`/`Pair` | 11–15, 19 | Shipped | `0.12.0` |
| 21 | G | [ZEP-0252](../../zeps/ZEP-0252.md) | Qualified constructors: `once` constructor qualifier, relative-origin construction through the ZEP-0237 signature equation, and independent source-free construction | 1–3, 10, 19 | Shipped | `0.13.0` |
| 22 | H | [ZEP-0253](../../zeps/ZEP-0253.md) | Receiver-context contract variants: same-name contract defaults and implementations selected by existing receiver qualification, per-context conformance, and one-shot `Filterable` support | 4, 10, 18 | Shipped | `0.13.0` |
| 23 | G | [ZEP-0259](../../zeps/ZEP-0259.md) | Class-level constructor result guarantees: absolute `once`, all-constructor relative `scoped`, and combined `scoped once` classes without ordinary opt-outs | 21 | Shipped | `0.13.0` |
| 24 | I | [ZEP-0267](../../zeps/ZEP-0267.md) | Affine `Applicative` and receiverless constructor variants: result-context selection for `pure` and other receiverless operations | 22, 23 | Draft | — |
| 25 | I | [ZEP-0273](../../zeps/ZEP-0273.md) | Shared default bodies for contract variants: explicit variant-family default blocks elaborated once per variant, with per-variant dependencies, evidence slots, and JVM methods | 22 (24 for receiverless result variants) | Draft | — |

## Milestones

The workstream is grouped into five implementation milestones (A–E), the end consumer (F), and three follow-up milestones (G–I).

| Milestone | Name | Parts | Outcome | Current state |
| --- | --- | --- | --- | --- |
| A | Resources | 1–6, 9 | Scoped values, receivers, resource blocks, the version-1 boundary, and the 1.0 resource contract | Parts 1–6 and 9 shipped |
| B | Base admissibility | 8, 10, 11 | Single-slot and multi-element read-only admissibility, plus `once` binding affinity | Shipped in `0.11.0` |
| C | Transformations | 12, 17, 18 | Scoped transformations and equality, affine consuming transformations, and `borrow` predicates with filtering | Shipped in `0.12.0` |
| D | Mutation and joins | 13, 14, 19 | Mutable containers, variance and projections, joins and empty origins, and the equation and combinator surface | Shipped in `0.12.0` |
| E | Selection and adoption | 15, 16, 20 | Standard-library admissibility, the index and snapshot surface, and read-only views for mutable collections | Parts 15 and 20 shipped in `0.12.0`; part 16 remains Draft and is not nominated |
| F | End consumer | 7 | One-shot `Stream`/`Iterator` lifetime and static surface | Shipped in `0.12.0`; intentionally last |
| G | Constructor qualifiers | 21, 23 | General construction-result qualifiers and class-level constructor guarantees for `once`, `scoped`, and `scoped once` | Parts 21 and 23 shipped in `0.13.0` |
| H | Receiver-context contracts | 22 | Receiver-context contract variants and context-selected defaults | Shipped in `0.13.0` |
| I | Affine receiverless contracts and shared variant defaults | 24, 25 | Result-context variants for receiverless operations, affine `Applicative`/`Monad`, and shared default bodies for variant families | Parts 24 and 25 are Draft; design pending |

Milestones are concern groups, not strictly serial phases. The dependency graph gives the execution
order: part 12 → part 17 → part 13 → part 14 → parts 18 and 19 → part 15 → part 20 → part 7. Part 16
branches off after parts 13, 15, and 20 and is not on the part-7 path. For example, part 18 belongs to
the transformations milestone but waits for part 14 in mutation and joins, while part 13 in mutation
and joins waits for part 17 in transformations.

## Sequencing

### A. Resources

Parts 1–4 shipped in `0.10.0`: part 1 supplies the receiver name, part 2 the non-escape attribute
and escape checker, part 3 class receiver methods and receiver-tied results, and part 4 the same
semantics for contracts, defaults, overrides, and extensions. Each is independently reviewable and
testable, and part 1 is generally useful outside this workstream.

Part 5 is the first user-visible consumer: an expression-valued resource block whose receiver is a
scoped `&File`. Its compiler surface, the `File.read` entry point, and the text reader, text writer,
and HTTP client entry points are implemented and validated. The entry points are per-type APIs; they
do not require generic scoped admissibility, and they reuse the cycle's standard-library API version
rather than bumping it again. It was dropped from the 0.10.0 plan on 2026-12-02 and shipped in
0.11.0; its cleanup rules agree with the shipped concurrency and resumption semantics.

Part 6 is the version-1 rejection boundary. It is implemented as targeted diagnostics for scoped type
arguments, generic instantiations, arrays, type parameters, function types, and external (host)
signatures, plus a complete negative matrix and the allowed generic-function forms. Effect rows and
annotation values cannot express a scoped type syntactically, so they need no separate check. It does
not block part 5.

Part 9 ([ZEP-0214](../../zeps/ZEP-0214.md)) is the 1.0 resource contract. Its design was accepted on
2026-12-23 after rebasing on the entry points and lifetime surface shipped in parts 5, 7, and 15. It
confirms the synchronous lexical `using`/`Disposable` model, the suppression model and no-suspension
rule, the managed block entry points separate from `ConcurrentScope.open`, and explicit deferral of
async disposal, general ownership/borrowing, exit-time cleanup and shutdown hooks, GC finalizers, a
general `AutoCloseable` bridge, and a `use` expression. The documentation and verification work
landed on 2026-12-24: the resource-management guide is the user-facing contract, its standard-library
coverage checklist classifies every public `Disposable` class and requiring contract with its
lifetime path (plus the internal helpers), `Zep0214AcceptanceTest` validates the contract and
enumerates the checklist against the bundled sources, the readiness trackers and release checklist
were updated, and the part shipped in `0.13.0`. No compiler or runtime semantics changed.

Follow-up scope is recorded rather than promised for 1.0: new managed block entry points are
additive work under ZEP-0205; asynchronous disposal needs a proposal defining cancellation,
ordering, and effect composition; general ownership/borrowing remains outside the targeted
`scoped`/`once`/`borrow` forms; exit-time cleanup or shutdown hooks are deliberately not added;
explicit Java `AutoCloseable` adapters may be proposed separately; and any `use` expression needs
its own proposal.

### B. Base admissibility

Part 8 is the first type-level slice: read-only single-slot admissibility. It defines `admits scoped`
and `admits once`, the relative-origin body check, the normalizations `Box<scoped<o> T> =>
scoped<o> Box<T>` and `Box<once T> => once Box<T>`, constructor introduction, `get`/`isEmpty`
elimination, the receiver-conditional member view, invariant containers, and API-index encoding. It is
deliberately limited to one slot and one element accessor so the hard parts — relative origins,
receiver-conditional views, introduction/elimination, and API-index identity — are proved before the
surface grows. It was accepted on 2026-12-06 and implemented on 2026-12-07; the parser, type model,
flow checks, diagnostics, API-index schema 25, `Box<T>` fixture, and focused tests are in place. Part 6's
version-1 boundary now applies only to declarations that do not opt in: an admitted single-slot
container accepts `Box<scoped T>` / `Box<once T>`, while arrays, higher-kinded applications, host
signatures, and unadmitted parameters keep the targeted rejections. Part 8 shipped in `0.11.0`.

Part 10 is the attribute-level first slice of `once`, the affinity sibling of `scoped`. It covers
parameters, receivers, methods, results, immutable locals, sealing, contracts, extensions, and the
version-1 type-position boundary, enforced by a per-declaration moved set that also tracks plain
locals consumed by a `once` context. Version 1 models `once` as a binding mode with explicit `borrow`
methods and no subtype edge. Because affinity has no origin, it can allow `once Stream<T>` and `once`
methods on generic classes without waiting for part 8. The type-level completion — `admits once`,
`Box<once T> => once Box<T>`, receiver views, and API-index encoding — landed in part 8
(ZEP-0202, 2026-12-07), and that completion is also what finally makes `scoped once Stream<T>`
writable for an admitted single-slot container. Version 1 is binding-level affinity with the
[ZEP-0197](../../zeps/ZEP-0197.md) runtime lifecycle as the backstop, not object-level uniqueness or
exactly-once consumption. [ZEP-0222](../../zeps/ZEP-0222.md) was accepted on 2026-12-06 and shipped in
`0.11.0`.

Part 11 ([ZEP-0223](../../zeps/ZEP-0223.md)) adds read-only multi-element access on the `FrozenList`
fixture. It was implemented on 2026-12-07: the scoped-only multi-element member boundary, indexed and
bounded element views, non-empty construction, mixed-origin rejection, and API-index round trips are
covered by `AdmittedContainerTest`, and no standard-library signature changed. Part 11 shipped in
`0.11.0`.

### C. Transformations

Part 12 ([ZEP-0224](../../zeps/ZEP-0224.md)) adds scoped transformations and structural equality: the
callback sees the receiver's element view, its declared result qualifier selects a derived or
independent result, and scoped containers compare only with the same qualifier and origin. Its design
was accepted on 2026-12-10 and its implementation landed on 2026-12-12. `filter` defers to part 18,
and affine multi-element transformations defer to part 17. Part 12 shipped in `0.12.0`.

Part 17 ([ZEP-0235](../../zeps/ZEP-0235.md)) supplies that affine half with a separate `AffineList`
fixture: `once` parameters in function types, `AffineList<once T> => once AffineList<T>`, and
`map`/`flatMap`/`fold`/`forEach` with at-most-once element transfer. Its design was accepted on
2026-12-11 and its number is allocation order; it is sequenced immediately after part 12 and before
part 13 so the transformation surface settles once. Stages 1-4 landed on 2026-12-13: function-type
compatibility compares the `once` parameter mode invariantly, the `AffineList<T admits once>` fixture
is admitted with its consuming element views and construction rule, its consuming
`map`/`flatMap`/`fold`/`forEach` shapes resolve and lower, structural equality and hashing report
ZR2049, and the API index and guides carry the new modes. Part 17 shipped in `0.12.0`.

Part 18 ([ZEP-0236](../../zeps/ZEP-0236.md)) completes the selection surface: `borrow` function
parameters, the fixture's empty form, `filter` with a derived empty result, affine transfer/drop, and
the predicate contract that part 7's one-shot stream `filter` reuses. Its design was accepted on
2026-12-11, with the predicate pure and `borrow` confined to the affine fixture. It depends on part 14
for empty-container origins and part 17 for the affine fixture, and it must land before part 7. Its
implementation landed on 2026-12-16: `borrow` parses as a parameter mode, lending and call-scoped
capture reuse the sealing flow, parameter-mode compatibility and contract conformance compare the
mode with the safe `(borrow T) -> U` edge, admitted containers resolve and lower plain, scoped, and
affine `filter` shapes with derived empty results, and API-index schema 29 records one mode byte per
parameter. Part 18 shipped in `0.12.0`.

### D. Mutation and joins

Part 13 ([ZEP-0225](../../zeps/ZEP-0225.md)) adds mutable containers, covariance, and projections. Its
design was accepted on 2026-12-11: the mutable shape is separate from the read-only one, writes carry
the receiver's origin, declaration-site `out` plus a qualifier gate supplies covariance without
touching `canAssign`, and use-site projections already ship so only their scoped composition is new.
Empty construction, `clear`, and removal defer to part 14, keeping part 13 independent of it, and
mutable affine containers stay rejected. Stages 1-2 landed on 2026-12-13: the mutable shape and its
origin-checked write resolve, and declaration-site `out` with the qualifier gate is accepted. Stage 3
landed on 2026-12-13: a write through the sealed view runs, and `in` projections are rejected in
result position and on scoped containers. Stage 4 landed on 2026-12-13: the API-index schema moved
to version 28, and the index round-trips the mutable shape and the extended variance meaning. It was
sequenced after parts 12 and 17 and landed in four ordered stages: mutable shape and write view,
declaration-site `out` and the qualifier gate, projection composition, and the API-index revision.
Part 13 shipped in `0.12.0`.

Part 14 ([ZEP-0226](../../zeps/ZEP-0226.md)) adds joins, promotion, and empty-container origins without
a top type, and lifts part 13's deferred empty construction, `clear`, and removal. Its design was
accepted on 2026-12-11. Stages 1-3 landed on 2026-12-13: cross-origin joins produce one fresh token,
mixed scoped/unscoped joins promote, affinity joins keep `once`, mixed-origin construction reports
ZR2048, and an `empty` factory is admitted with use-site adoption of the expected scope. Stage 4
landed too: a mutable container admits an empty factory, `clear`, and removal under the receiver's
origin, and a non-adoptable empty write value reports ZR2048. Stage 6 closed the slice with the
documentation pass and the validation list: the API index is unchanged and keeps schema 28. Part 14
shipped in `0.12.0`.

Part 19 ([ZEP-0237](../../zeps/ZEP-0237.md)) adds origin equations, per-position qualifiers, and
multi-source combinators. Stages 1-3 landed on 2026-12-13: a free function's relative result follows
the unique source parameter, the body accepts that parameter's origin, a plain call records the
result origin, and zero or two source parameters report ZR2048. Stage 4 started: per-position
qualifiers are stored and `Map<scoped K, scoped V>` parses. Element detection and the construction
checks are position-aware, so a two-parameter `PairList` fixture reads its value position and accepts
independent key and value origins. The type-parameter rule is widened too: a declaration may admit
several parameters, the resolver checks each qualifier against its own position, and the read-only
`Map` fixture is admitted with a `get(key: K): V` lookup. Stage 5 landed on 2026-12-13: `concat`
joins the two input origins, `zip` requires one shared origin and reports ZR2048 otherwise, and an
empty input leaves the other input's origin. A combinator body now builds the combined container from
the receiver and its one argument; the return check accepts that construction and the call site keeps
the combination origin. Stage 6 landed on 2026-12-13: the API index writes one qualifier byte per type
argument, so a multi-parameter application keeps each position's `scoped`/`once` origin across
separate compilation, while the canonical single-parameter form keeps its qualifier in the outer
flags. The plan is recorded in
[design document 26](../../design_documents/design-document-26_container-arc-implementation.md).

Part 19 ([ZEP-0237](../../zeps/ZEP-0237.md)) was split from part 14 at acceptance. It carries the
parameter equation, free-function return, multi-parameter, and combinator surface, and its design was
accepted on 2026-12-11. Part 19 depends on part 14, does not block parts 15 or 18, and part 20 depends
on part 19. Part 19 shipped in `0.12.0`.

### E. Selection and adoption

Part 15 ([ZEP-0227](../../zeps/ZEP-0227.md)) defines the admissibility surface and adopts `Option`,
`Step`, `Iterator`, and `Generator` after parts 11–14 and 18. Its design was accepted on 2026-12-12:
observations may be non-mutating `borrow` properties, carrier returns stay a closed
`Option`/`Step` set, `Option` keeps payload covariance, `close` is effect-free and `cancel` is
effectful, and the control witnesses stay unscoped and unavailable for scoped options. Its implementation landed on 2026-12-16: parser and flow accept generic scoped methods with receiver-tied results, admitted shapes cover observations, carrier/cursor returns, callbacks, and cursor-state mutators, `Option`/`Step`/`Iterator`/`Generator` adopt the scoped markers and cursor contracts, and the API index moves to schema 30 with standard-library API version 28. Part 20
([ZEP-0238](../../zeps/ZEP-0238.md)) adopts `Iterable`/`Sized`/`List`, the `for` protocol, and the
concrete collections through read-only views after parts 15 and 19. Its design was accepted on
2026-12-12: scoped refinement contracts and per-collection view classes win, views do not borrow the
receiver and are live rather than snapshots, `for` accepts both base and refinement contracts,
`ConsList` direct construction is a follow-up, and `Map`/`SortedMap` adopt `Pair<scoped K, scoped V>`
with per-position qualifiers. Its implementation landed on 2026-12-18: all six stages are in place,
including the API-index round trips, live fail-fast view cursors, documentation, and the combined
standard-library API version 29. Parts 15 and 20 shipped in `0.12.0`.

Part 16 ([ZEP-0234](../../zeps/ZEP-0234.md)) adds the index surface on top of that hierarchy: the
`shapes stable` type property, `Slot<E>` values that carry a checked position and its size, and
`Snapshot<T>` for receivers whose shape can change. It depends on part 13 for the mutable container
boundary and parts 15 and 20 for the adopted standard-library types, and on
[ZEP-0144](../../zeps/ZEP-0144.md) for the fact-based size obligation; it does not require genuine
path-dependent types. It is not on part 7's critical path and is not part of the `0.12.0` release
plan.

### F. End consumer

Part 7 is the one-shot `Stream` redesign in [ZEP-0197](../../zeps/ZEP-0197.md). Its runtime lifecycle
and terminal-closing semantics can be implemented independently, but its static surface adopts the
`once` terminal/operator methods from part 10, the scoped `Stream.close`, cursor results, and element
normalization from parts 8 and 11, scoped callback transformations from part 12, affine consuming
transformations from part 17, and the `borrow` `filter` predicate from part 18. Parts 15 and 20 supply
the standard-library admissibility and view surface that the scoped stream members target. Its design
was accepted on 2026-12-12: terminal-only consumption is the first slice, `IterableOnce` with `for` is
a follow-up, `close` stays effect-free and idempotent while `dispose`/`cancel` report cleanup failure,
reuse panics through a dedicated one-shot/illegal-state message, `Foldable<Stream<_>>` is dropped, and
every pipeline-building or terminal operator is `once` with only inspection marked `borrow`.

Part 7's direct prerequisites are parts 8, 10, 11, 12, 15, 17, 18, and 20. Because part 15 requires
parts 14 and 18, part 18 requires parts 14 and 17, part 14 requires part 13, and part 20 requires
parts 15 and 19, the end consumer also requires parts 13, 14, and 19 transitively. It does not require
part 16. Its implementation landed on 2026-12-18, and the part shipped in `0.12.0`:
stream extension operators and terminals are `once`, `isClosed` is a `borrow` inspection, `close` is
`scoped mut`, `filter` borrows each pulled element, and the lifecycle state machine is shared
internally with `Generator` through `OneShotLifecycle`. The standard-library API version 29
consolidates this surface with parts 15 and 20. Constructors keep their plain signatures because
ZEP-0222 rejects `once` on constructors; [ZEP-0252](../../zeps/ZEP-0252.md) adds the follow-up constructor qualifier mechanism.

The runtime lifecycle remains the backstop for aliases, fields, abandonment, and non-local uses; `once`
is binding-level affinity, not object-level uniqueness.

### G. Constructor qualifiers

Part 21 ([ZEP-0252](../../zeps/ZEP-0252.md)) adds `once` as the constructor result qualifier, so a
one-shot value is fresh and affine from the call site instead of starting as a copyable local.
Relative-origin construction uses [ZEP-0237](../../zeps/ZEP-0237.md)'s unique-input origin equation
directly on constructor signatures; there is no `scoped` constructor keyword, and a `once`
constructor with a unique scoped source produces a `scoped once` result. A constructor with zero
mentioning parameters constructs an independent unscoped value. `nullable`, `readonly`, data-class,
effect, and host constructor qualifiers remain excluded. It was implemented on 2026-12-24 and
shipped in `0.13.0`: the parser, formatter, highlighter, flow checks, constructor references, and
API-index schema 34 carry the flag, with schema 33 still readable. The part is not on the part-7
path; standard-library adoption, including `Stream` and view constructors, is follow-up work.

Part 23 ([ZEP-0259](../../zeps/ZEP-0259.md)) implements the class-level guarantees of part 21. A `once
class` makes every constructor and the eligible implicit canonical constructor affine; a `scoped
class` requires every constructor to satisfy the unique-source equation and rejects source-free
independent construction; `scoped once class` combines them. These are guarantees with no ordinary
opt-out, not overridable defaults. The guarantees share the class declaration slot, formatter order,
and API-index class flags, while the relative relation remains signature-derived. It was implemented
on 2026-12-24 and shipped in `0.13.0`: the parser, formatter, highlighter, constructor checks,
constructor references, and API-index schema 36 carry the flags, with schema 35 still readable.
Part 23 depends on part 21; standard-library adoption remains follow-up work.

### H. Receiver-context contract variants

Part 22 ([ZEP-0253](../../zeps/ZEP-0253.md)) implements receiver-context variants for contract
operations. A contract may declare one operation with different receiver qualifications
(`ordinary`, `borrow`, `once`, `scoped`, or `scoped once`) and one default per variant. Calls select
the variant by exact receiver context first and then a least-restrictive fallback, so
`Filterable<F<_>>` can offer ordinary `Option` filtering and affine `Stream` filtering in one
constraint without a `FilterableOnce` split. Implementations and generic callables record supported
and required receiver-context slots separately; non-ordinary variants use stable context-suffixed
JVM names (`$borrow`, `$once`, `$scoped`, `$scoped$once`) and witness slots. API-index schema 35
exports receiver-variant metadata, with schema 34 still readable. The parser and formatter use the
existing receiver qualification rules rather than a new mode, and the expression-level Stream
`filter` extension remains a temporary bridge. Standard-library adoption of `Filterable`, `Stream`,
and guards stays follow-up work; `STANDARD_LIBRARY_API_VERSION` stays 34. The part is not on the
part-7 path and shipped in `0.13.0`.

### I. Affine Applicative, receiverless variants, and shared defaults

Part 24 ([ZEP-0267](../../zeps/ZEP-0267.md)) records the remaining design gap exposed by adopting
receiver-context variants and class-level `once` guarantees in `Stream`. `Applicative.pure` is
receiverless, so it has no receiver context from which to select an affine variant. The draft
proposes result-context variants for receiverless contract and class operations, allowing a
once-valued constructor to eventually satisfy `Applicative` and `Monad` using only supported
variants. It is a Draft and does not restore `Applicative`/`Monad` conformance for the current
`Stream` migration. The part is a candidate in the active release plan.

Part 25 ([ZEP-0273](../../zeps/ZEP-0273.md)) addresses the default-body duplication exposed by the
same variant model: `Filterable`'s ordinary and affine `filter` and `compact` defaults currently
repeat identical bodies, and future receiverless `Applicative`/`Monad` defaults will do the same.
The draft proposes an explicit variant-family default grouping whose one body is elaborated once
per listed signature under that variant's receiver/parameter/result modes, producing the same
per-variant dependencies, evidence slots, and JVM methods as separate defaults. It depends on part
22 and optionally uses part 24's receiverless result variants; it does not change variant
signatures, selection, or conformance. The part is a candidate in the active release plan.

### Part numbering and sequencing artifact

Part numbers record ZEP allocation order, not execution order. This is why part 7 is the end consumer,
part 17 runs before part 13, and part 19 runs after part 14. The `Depends on` column lists direct
dependencies; the explicit execution order above is the critical path, while the milestone letters
group concerns rather than impose a second sequence.

### Design documents

Two cross-cutting design documents now record the model the parts implement:

- [design-document-22 — Scoped and Affine Resources](../../design_documents/design-document-22_scoped-and-affine-resources.md)
  covers origins, sealing, escape rules, `scoped`/`once`/`borrow` composition, contracts, resource
  blocks, conformance, and API-index metadata (parts 1–6, 10, 15).
- [design-document-23 — Container Admissibility and One-Shot Collections](../../design_documents/design-document-23_container-admissibility-and-one-shot-collections.md)
  covers `admits scoped`/`admits once`, normalization, receiver-conditional views, transformations,
  equality, joins, equations, variance, views, slots, snapshots, and the one-shot stream surface
  (parts 8, 11–20, and 7).

## Out of scope

- General move semantics, linear types, exactly-once types, or a user-facing ownership/borrowing
  system. `once` and `borrow` are contained compiler modes, not a general ownership model.
- User-facing lifetime or origin annotations. Origins are internal; a decision on source syntax
  remains open.
- Escaping resource handles or storing unscoped handles in containers.
- Automatic disposal of arbitrary values without a scoped receiver.
- Asynchronous disposal, guaranteed exit-time cleanup, shutdown hooks, GC finalizers, a general
  Java `AutoCloseable` bridge, or a `use` expression; all remain explicit deferred boundaries of the
  1.0 resource contract ([ZEP-0214](../../zeps/ZEP-0214.md)).
- Implementing the full generic-admissibility arc before the staged slices validate the mechanism.
