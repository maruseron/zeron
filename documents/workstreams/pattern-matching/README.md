# Pattern Matching and Destructuring

| Field | Value |
| --- | --- |
| Status | Active |
| ZEPs | [ZEP-0216](../../zeps/ZEP-0216.md), [ZEP-0251](../../zeps/ZEP-0251.md), [ZEP-0261](../../zeps/ZEP-0261.md) |

## Mission

Keep Zeron's pattern-matching surface sound, predictable, and discoverable. This workstream owns the
coverage rules shared by `match` and effect handlers, user-declared class patterns, positional
destructuring, and the tooling and documentation that describe them.

The concern is the semantics and usability of patterns, not their bytecode lowering. Match dispatch
emission remains in the [bytecode-quality](../bytecode-quality/README.md) workstream.

## Parts

| Part | ZEP | Scope | Depends on | Status | Shipped |
| --- | --- | --- | --- | --- | --- |
| 1 | [ZEP-0216](../../zeps/ZEP-0216.md) | Stabilize class patterns: sound totality across roots, named patterns, nested patterns, applied identities, and effect handlers; complete direct class roots; expose public patterns in member discovery; correct documentation and tracking | — | Shipped | `0.11.0` |
| 2 | [ZEP-0251](../../zeps/ZEP-0251.md) | Add uniform effect handling in `match`: both `case performs` effect cases and value cases in one dispatch, with scrutinee-only protection, abortive result cases, and existing tail-resumptive resume cases | [ZEP-0261](../../zeps/ZEP-0261.md) | Accepted | — |
| 3 | [ZEP-0261](../../zeps/ZEP-0261.md) | Formalize resume-token case arguments: typed `Cont<R, T>` case binding for `k`, normal method-call resolution for `k.resume`, post-resolution level selection, and lexical scoping | — | Accepted | — |

## Sequencing

Part 1 begins with the release-blocking totality defect, then completes direct class roots and the
member surface. The coverage work and tooling changes can land after the soundness fix, but they stay
in the same part because they share the definition of a total class-pattern case.

Part 2 is an additive proposal that reuses part 1's class-pattern and handler coverage rules plus
the effect handler model. It is limited to `match` expressions; it does not change handler utilities
or value coverage. Part 2 depends on part 3 for typed resume-token case arguments: match effect
cases accept only the tail-resumptive policy arm, while part 3 defines the shared `k` binding and
`k.resume` method-call rules for handler cases.

Part 3 is the shared handler-case typing prerequisite attached on 2026-12-22. It formalizes `, k`
as a typed `Cont<R, T>` case argument, makes `k.resume(value)` an ordinary method call, and selects
tail-resume versus general level 3 after resolution. Its design was accepted on 2026-12-22.

## Boundaries

- No new pattern syntax or root kinds. Effect-case labels added by part 2 are a `match` outcome
  form using handler-style patterns, not a new pattern root.
- Part 3 changes handler case-argument typing and scoping, not pattern syntax, coverage rules, or
  effect identity.
- No partition inference across refutable patterns.
- No match-dispatch or bytecode-emission work; use
  [ZEP-0183](../../zeps/ZEP-0183.md) and the bytecode-quality workstream for that.
- No class inheritance or open class roots.
- Future proposals for broader coverage inference, additional pattern forms, or a redesigned
  extractor model can join this workstream as separate parts.
