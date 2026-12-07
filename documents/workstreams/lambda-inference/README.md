# Lambda Inference

| Field | Value |
| --- | --- |
| Status | Active |
| ZEPs | [ZEP-0228](../../zeps/ZEP-0228.md) |

## Mission

Expand rank-1 constraint inference for immutable local `let`-bound lambdas so an inferred scheme
reflects the operations the body actually uses. The workstream covers capability-based operator
constraints, higher-order callable-parameter constraints, and later optional constraint sources that
fit the same local, deterministic model.

The goal is not a general Hindley–Milner engine. Each part must keep inference local, rank-1, and
explainable through source diagnostics, and must reuse the existing lambda resolution, evidence, and
lowering machinery.

## Parts

| Part | ZEP | Scope | Depends on | Status | Shipped |
| --- | --- | --- | --- | --- | --- |
| 1 | [ZEP-0228](../../zeps/ZEP-0228.md) | Capability operator inference for let-bound lambdas and callable-parameter inference from invocation shape | Operator-capabilities part 1 for the capability stage; the callable stage is independent | Ready | — |

## Sequencing

The capability stage follows [ZEP-0219](../../zeps/ZEP-0219.md): inferred operator bounds should use
the same capability contracts as direct operator resolution. Literal operands keep aggregate evidence
until literal construction gains its own capability in the numeric-surface workstream. Both stages
are implemented: an invoked parameter is generalized from the invocation's arguments and result, and
the scheme instantiates at the use site from argument types, an expected function type, or explicit
type arguments.

The callable-parameter stage is independent of the operator work. It extends the constraint collector
with a small unification graph and does not change the runtime function-shape model.

Follow-up sources such as equality, indexing, generic contract members, constructors, collection
literals, `Display` interpolation, and nullable coalescing stay outside part 1. They may join this
workstream when each has a concrete use case and an evidence-coverage review.

## Boundaries

- Rank-1 only. A parameter used at more than one type requires an explicit polymorphic annotation.
- Immutable local `let` only. Mutable bindings, fields, top-level bindings, and returned lambdas are
  not generalized.
- No effect polymorphism. Inferred callable parameters are pure; effectful callbacks need an
  annotation.
- No inference of references, `admits mutable`, or `admits nullable` from mutation or null use.
- No overload deferral, pattern-driven inference, recursive lambdas, or self-application.
- No runtime, ABI, or API-index change for inferred schemes; they remain local-only.

## Current focus

[ZEP-0228](../../zeps/ZEP-0228.md) part 1 is implemented and Ready for a release plan. Follow-up
constraint sources listed under Boundaries need a concrete use case before they join the workstream.
