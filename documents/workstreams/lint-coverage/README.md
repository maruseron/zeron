# Lint Coverage and Configuration

| Field | Value |
| --- | --- |
| Status | Active |
| ZEPs | [ZEP-0221](../../zeps/ZEP-0221.md) |

## Mission

Expand Zeron's advisory lint coverage while giving projects deterministic, per-target control over
which rules run and at what level. Lints stay advisory by default, reuse the diagnostic catalog and
explanation resources, and never change program meaning.

## Parts

| Part | ZEP | Scope | Depends on | Status | Shipped |
| --- | --- | --- | --- | --- | --- |
| 1 | [ZEP-0221](../../zeps/ZEP-0221.md) | Lint registry, manifest and command-line levels, and staged rule inventory | [ZEP-0115](../../zeps/ZEP-0115.md) (shipped) | Shipped | `0.11.0` |

## Sequencing

The proposal is a single design covering the registry, configuration surface, and a staged rule
inventory. Implementation starts with the registry, level resolution, and migration of the existing
`ZR3010`–`ZR3021` warnings with unchanged defaults. Individual rules then land in independently
reviewable slices, with stylistic and pedantic rules off by default. The first concrete addition is
the never-reassigned `let mut` warning (`ZR3022`), which does not depend on new flow analysis: the
resolver already tracks assignment targets separately from other mutable uses.

Rules that cannot stay conservative around closures, effects, `using`, resource ownership, task
observation, floating-point identities, or host calls ship `allow` by default or wait rather than
produce noisy warnings.

## Out of scope

- Auto-fixes and code actions; [ZEP-0193](../../zeps/ZEP-0193.md) owns repair suggestions.
- Source-level suppression attributes or comment directives, including a future `@Allow` or
  `@SuppressWarnings` annotation. `let _ =` is a value discard, not a warning-silencer.
- A `forbid` level, per-file policy, or external lint plugin system.
- Trojan-source and bidirectional-text validation, which remains a non-configurable security check.
- The `@Deprecated` annotation and public-documentation requirements that enable future rules.
- A naming-convention policy; the naming-convention rule has no code until that policy exists.
- Assigning a release version before implementation is selected in the active release plan.
