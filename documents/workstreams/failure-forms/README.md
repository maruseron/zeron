# Failure Forms and Generic Handlers

| Field | Value |
| --- | --- |
| Status | Proposed |
| ZEPs | [ZEP-0262](../../zeps/ZEP-0262.md), [ZEP-0263](../../zeps/ZEP-0263.md), [ZEP-0264](../../zeps/ZEP-0264.md), [ZEP-0265](../../zeps/ZEP-0265.md), [ZEP-0266](../../zeps/ZEP-0266.md) |

## Mission

Give Zeron one active failure form and one general way to reify it as passive data. Direct-style
raised effects are the default for fallible operations; `Result<T, E>` is passive storage for an
already-failed outcome or a failure treated as data. Make reusable effect handlers generic and
configurable, migrate the standard library to that split, and retire the monadic pipe operators
whose flagship purpose was the overlapping `Result`-pipeline idiom.

The workstream is designed as one coherent arc: removing the monadic pipes before generic handlers
and the failure-form migration exist would leave users without the replacement idioms. The parts
remain independently reviewable, but part 4 depends on parts 1–3 and the release plan should select
the arc together. The workstream also owns the shared runtime panic carrier that keeps panics
distinct from effects, `Result`, and host failures.

## Parts

| Part | ZEP | Scope | Depends on | Status | Shipped |
| --- | --- | --- | --- | --- | --- |
| 1 | [ZEP-0263](../../zeps/ZEP-0263.md) | Generic reusable effect handler declarations and handler factories over type, effect, and row parameters, with reified exact-identity selectors, row dispatch, directional row inference, and compatible compiled-library metadata | — | Accepted | — |
| 2 | [ZEP-0264](../../zeps/ZEP-0264.md) | Failure-form policy: effects as active failure, `Result` as passive storage, reifying handler declarations, general `A ~> B {H}` handler types and deep `Cont<R, B>` continuation typing, preferred declared `toResult` handler, and fallback viability gate | 1 | Draft | — |
| 3 | [ZEP-0265](../../zeps/ZEP-0265.md) | Standard-library failure-form migration: effectful cores for active failures, retained passive `Result` surfaces for data/callback/boundary uses, derived wrappers via reification | 2 | Draft | — |
| 4 | [ZEP-0266](../../zeps/ZEP-0266.md) | Hard removal of `./>`, `.?>` and `.>>`, retaining `.>` and its stage forms, `do` notation, and monadic witnesses | 3 | Draft | — |
| 5 | [ZEP-0262](../../zeps/ZEP-0262.md) | Shared runtime panic channel: one `zeron.runtime.Panic` carrier and factories for Zeron-originated panics, migrated runtime helpers and generated backstops, and stable panic kinds and fixed messages | — | Draft | — |

## Sequencing

Part 1 supplies the generic handler capability needed to declare a reusable `toResult`. Part 2 uses
it to introduce reifying handlers, the general `A ~> B {H}` handler type with `R ~> {H}` sugar for
`R ~> R {H}`, deep continuation typing as `Cont<R, B>`, and the failure-form policy; its preferred
spelling is `handle (expression) with toResult`, with the function fallback gated by an explicit
viability review of reusable effect handler declarations if the declared form cannot ship. Part 3 applies the
policy to the standard library using the handler surface and preserves passive `Result` only for
documented boundary roles. Part 4 removes the three witness-dispatched pipe operators last, after
the standard-library migration and replacement examples exist. Part 5
([ZEP-0262](../../zeps/ZEP-0262.md)) is independent of parts 1–4: it unifies the runtime carrier
for Zeron-originated panics without changing effect rows, `Result`, host pass-through, or cleanup
semantics. The active release plan records the candidates for this workstream; no part is assigned
a release version by this page.

## Out of scope

- Removing `Result`, `Option`, `do` notation, `for` expressions, or the `Functor`, `Filterable`,
  `Applicative`, `Monad`, and `Foldable` contracts and witnesses.
- Removing `.>` or its placeholder and extension-stage forms.
- Implicit conversion between `Result` and raised effects, automatic propagation, or a general
  monad-reification abstraction.
- Converting panics, unchecked host exceptions, cancellation, or cleanup outcomes into `Result`.
- Assigning a release version before design and implementation are accepted.
