# Bytecode Quality and Optimization

| Field | Value |
| --- | --- |
| Status | Proposed |
| ZEPs | [ZEP-0095](../../zeps/ZEP-0095.md), [ZEP-0096](../../zeps/ZEP-0096.md), [ZEP-0180](../../zeps/ZEP-0180.md), [ZEP-0181](../../zeps/ZEP-0181.md), [ZEP-0182](../../zeps/ZEP-0182.md), [ZEP-0183](../../zeps/ZEP-0183.md), [ZEP-0187](../../zeps/ZEP-0187.md), [ZEP-0198](../../zeps/ZEP-0198.md), [ZEP-0199](../../zeps/ZEP-0199.md), [ZEP-0200](../../zeps/ZEP-0200.md) |

## Mission

Reduce generated class count, class size, allocation, and dispatch overhead without changing Zeron
source semantics, separate compilation, Java interop, or deterministic output. The workstream owns
the compiler's emission-quality program and its measurable quality baseline.

## Parts

| Part | ZEP | Scope | Depends on | Status | Shipped |
| --- | --- | --- | --- | --- | --- |
| 1 | [ZEP-0095](../../zeps/ZEP-0095.md) | Bytecode quality baseline and local emission cleanup: corpus, gates, top-level initialization, local peepholes, and direct derived equality/hashing | — | Draft | — |
| 2 | [ZEP-0096](../../zeps/ZEP-0096.md) | Primitive specialization: primitive arrays, specialized entry points, collection storage, and compact evidence | 1 | Draft | — |
| 3 | [ZEP-0180](../../zeps/ZEP-0180.md) | Witness-interface evidence passing: witness interfaces, witness classes, evidence dictionaries, HKT and derived-witness migration, and the evidence ABI | 1; coordinates with 2 | Draft | — |
| 4 | [ZEP-0181](../../zeps/ZEP-0181.md) | Bootstrapped constants and shared bytecode runtime: condy witness constants, indy witness factories, bootstrap ABI, and the shared hidden-class bootstrap | 3 | Draft | — |
| 5 | [ZEP-0182](../../zeps/ZEP-0182.md) | Hidden-class anonymous constants: object literals, handler values, named handler declarations, class-byte embedding, and named/lambda fallbacks | 4 | Draft | — |
| 6 | [ZEP-0183](../../zeps/ZEP-0183.md) | Switch-bootstrapped match dispatch: `SwitchBootstraps.typeSwitch` top-level labels, restart protocol, selected-pattern emission, and chain fallback | 1; coordinates with 5 | Draft | — |
| 7 | [ZEP-0187](../../zeps/ZEP-0187.md) | Concrete instance dispatch to static nestmate methods: scoping remaining `invokevirtual` sites and a static+nestmate lowering for the class-owned subset | 1; coordinates with 3 | Draft | — |
| 8 | [ZEP-0198](../../zeps/ZEP-0198.md) | `Unit` as `void` at JVM boundaries: declaration and statement lowering, shape distinction, materialization rules, adapters, and the compiled-library compatibility rule | 1 | Draft | — |
| 9 | [ZEP-0199](../../zeps/ZEP-0199.md) | Lambda, function-shape, and adapter emission: owning-unit placement, demand-driven `Object` shapes, canonical adapters, shortened shape names, and shape ABI | 1; coordinates with 4 and 5 | Draft | — |
| 10 | [ZEP-0200](../../zeps/ZEP-0200.md) | Direct evidence inlining for statically known witnesses: concrete witness calls, boxing and `MethodHandle` removal, and the interaction with the erased and specialized paths | 1 and 3; coordinates with 2 | Draft | — |

## Sequencing

Part 1 owns the shared baseline, corpus, measurement harness, and the non-ABI local cleanup:
top-level initialization, local peepholes, and direct derived equality/hashing. It is the
measurement basis for every other part. The 2026-12-02 split moved `Unit`, lambda/shape, and
evidence-inlining work to parts 8–10 and recorded direct-carrier newtypes as delivered by
ZEP-0070 and ZEP-0129.

Part 2 is deliberately separate because primitive-specialized representations and entry points are
ABI-changing. It follows part 1's quality baseline and measurement harness so specialization is
compared against the improved erased output.

Part 3 changes the erased evidence carrier from per-slot `MethodHandle` parameters to witness
interfaces and dictionaries. It follows the part 1 baseline and resolves the compact-evidence
representation left open by part 2. Part 3 and part 2 both affect the library index; their schema
changes must be consolidated under one `API_INDEX_SCHEMA_VERSION` and
`STANDARD_LIBRARY_API_VERSION` review in the same release cycle.

Part 4 owns the shared condy/indy bootstrap runtime for both witness linking and hidden-class
definition. It follows part 3 because witness constants are its first consumer, and it must not
define a second class-definition mechanism for part 5.

Part 5 lowers eligible object literals and handler values to hidden classes. It follows part 4 for
the bootstrap ABI and class-byte hooks. Object and handler lowering may land in separate stages, but
the named synthetic class and `LambdaMetafactory` remain the fallbacks throughout.

Part 6 is an emission-only match-dispatch change. It follows part 1's quality baseline and
measurement harness and coordinates with part 5 because hidden anonymous classes cannot be bootstrap
labels. It does not depend on parts 3–4 and does not extend the shared bootstrap runtime. String
roots, primitive roots, and nested decision trees remain separate future parts.

Part 7 is an emission-only instance-dispatch change. It follows part 1's baseline and coordinates
with part 3 because contract and interface dispatch must keep using the witness-interface path; it
does not depend on parts 4–6.

Part 8 changes `Unit` results to `void` at boundaries where the value cannot be observed. It
follows part 1 because the baseline and gates come first, and it requires its own library-index and
compiled-library compatibility review. It interacts with part 9's function-shape identity and with
part 10's evidence parameter materialization.

Part 9 moves lambda bodies to their owning unit, makes `Object` shapes demand-driven, canonicalizes
adapters, and shortens shape names. It follows part 1 and coordinates with part 4 for shared
runtime placement and part 5 for the hidden-class fallback. Shape identity changes interact with
part 8's shape distinction.

Part 10 inlines statically selected witnesses at concrete call sites. It follows part 3 because the
direct path is defined against the final witness-interface fallback, and it coordinates with part 2
when a specialized entry point is also available. The direct path remains the preferred emission
when it applies; the erased and specialized paths remain the fallbacks.

No part is assigned to a release.

## Boundaries

- Source behavior, evaluation order, exceptions, null checks, identity, mutability, and contract
  selection must not change.
- Compiled-library compatibility and separate compilation are part of every part's validation.
- This workstream does not add language features or library APIs; it changes how existing programs
  are emitted.
- Witness selection remains static. Evidence dictionaries and witness objects are passive carriers,
  not runtime lookup tables.
- Hidden classes are used only for anonymous values whose generated type does not escape into a
  method descriptor, field descriptor, stack-map frame, exported API, reified descriptor, or
  serialization metadata. The named synthetic class remains the fallback.
- Object literal instances and handler literal values are never shared across evaluations. Only a
  named handler declaration, which denotes one immutable value, may use a condy singleton.
- Match dispatch may use the JDK's `SwitchBootstraps.typeSwitch`, but a bootstrap label must be a
  named class. Match semantics, evaluation order, null and no-match behavior, and the no-match
  exception must not change.
- Quality thresholds and representation defaults remain open questions in the ZEPs.

## References

- [Class-file quality inventory](../../developer_guides/classfile-quality-inventory.md) — measured
  baseline and itemized opportunities.
- [ZEP-0012](../../zeps/ZEP-0012.md) — artifact and public release-series versioning.
