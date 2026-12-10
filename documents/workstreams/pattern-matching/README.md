# Pattern Matching and Destructuring

| Field | Value |
| --- | --- |
| Status | Active |
| ZEPs | [ZEP-0216](../../zeps/ZEP-0216.md) |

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

## Sequencing

Part 1 begins with the release-blocking totality defect, then completes direct class roots and the
member surface. The coverage work and tooling changes can land after the soundness fix, but they stay
in the same part because they share the definition of a total class-pattern case.

## Boundaries

- No new pattern syntax or root kinds.
- No partition inference across refutable patterns.
- No match-dispatch or bytecode-emission work; use
  [ZEP-0183](../../zeps/ZEP-0183.md) and the bytecode-quality workstream for that.
- No class inheritance or open class roots.
- Future proposals for broader coverage inference, additional pattern forms, or a redesigned
  extractor model can join this workstream as separate parts.
