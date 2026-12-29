# Bytecode Quality and Optimization

| Field | Value |
| --- | --- |
| Status | Active |
| ZEPs | [ZEP-0095](../../zeps/ZEP-0095.md), [ZEP-0096](../../zeps/ZEP-0096.md), [ZEP-0180](../../zeps/ZEP-0180.md), [ZEP-0181](../../zeps/ZEP-0181.md), [ZEP-0182](../../zeps/ZEP-0182.md), [ZEP-0183](../../zeps/ZEP-0183.md), [ZEP-0187](../../zeps/ZEP-0187.md), [ZEP-0198](../../zeps/ZEP-0198.md), [ZEP-0199](../../zeps/ZEP-0199.md), [ZEP-0200](../../zeps/ZEP-0200.md), [ZEP-0203](../../zeps/ZEP-0203.md), [ZEP-0246](../../zeps/ZEP-0246.md) |

## Mission

Reduce generated class count, class size, allocation, and dispatch overhead without changing Zeron
source semantics, separate compilation, Java interop, or deterministic output. The workstream owns
the compiler's emission-quality program and its measurable quality baseline.

## Parts

| Part | ZEP | Scope | Depends on | Status | Shipped |
| --- | --- | --- | --- | --- | --- |
| 1 | [ZEP-0095](../../zeps/ZEP-0095.md) | Bytecode quality baseline and non-ABI local emission cleanup: corpus, gates, top-level initialization, and local peepholes | — | Shipped | `0.13.0` |
| 2 | [ZEP-0096](../../zeps/ZEP-0096.md) | Primitive specialization: primitive arrays, specialized entry points, collection storage, and compact evidence | 1 | Draft | — |
| 3 | [ZEP-0180](../../zeps/ZEP-0180.md) | Witness-interface evidence passing: witness interfaces, witness classes, evidence dictionaries, HKT and derived-witness migration, and the evidence ABI | 1; coordinates with 2 | Draft | — |
| 4 | [ZEP-0181](../../zeps/ZEP-0181.md) | Bootstrapped constants and shared bytecode runtime: condy witness constants, indy witness factories, bootstrap ABI, and the shared hidden-class bootstrap | 3 | Draft | — |
| 5 | [ZEP-0182](../../zeps/ZEP-0182.md) | Hidden-class anonymous constants: object literals, handler values, named handler declarations, class-byte embedding, and named/lambda fallbacks | 4 | Draft | — |
| 6 | [ZEP-0183](../../zeps/ZEP-0183.md) | Switch-bootstrapped match dispatch: `SwitchBootstraps.typeSwitch` top-level labels, restart protocol, selected-pattern emission, target profiles, measured enablement gate, and chain fallback | Coordinates with 5 | Shipped | `0.11.0` |
| 7 | [ZEP-0187](../../zeps/ZEP-0187.md) | Concrete instance dispatch to static nestmate methods: scoping remaining `invokevirtual` sites and a static+nestmate lowering for the class-owned subset | 1; coordinates with 3 | Draft | — |
| 8 | [ZEP-0198](../../zeps/ZEP-0198.md) | `Unit` as `void` at JVM boundaries: canonical declaration and statement lowering, one canonical shape per key, local materialization, adapters, and the compiled-library ABI rule | Coordinates with 9 | Shipped | `0.11.0` |
| 9 | [ZEP-0199](../../zeps/ZEP-0199.md) | Lambda, function-shape, and adapter emission: owning-unit placement, demand-driven `Object` shapes, canonical adapters, shortened shape names, and shape ABI | Coordinates with 4, 5, and 8 | Shipped | `0.11.0` |
| 10 | [ZEP-0200](../../zeps/ZEP-0200.md) | Direct evidence inlining for statically known witnesses: concrete witness calls, boxing and `MethodHandle` removal, and the interaction with the erased and specialized paths | 1 and 3; coordinates with 2 and 11 | Draft | — |
| 11 | [ZEP-0203](../../zeps/ZEP-0203.md) | Canonical witness selection for derived equality and hashing: scope-independent component selection, direct derived helper bodies, the index/fallback rule, and the shared component evidence plan | 1; coordinates with 10 | Draft | — |
| 12 | [ZEP-0246](../../zeps/ZEP-0246.md) | Zeron-aware bytecode inspector: structural class-file view, generated member classification, Zeron source mapping, deterministic text and JSON output | -; benefits from catalog source mapping | Shipped | `0.13.0` |

## Sequencing

Part 1 shipped in `0.13.0` and owns the shared baseline, corpus, measurement harness, and the
non-ABI local cleanup: top-level initialization and local peepholes. Stage 4 of its original scope
moved to part 11 (ZEP-0203). Other parts use part 1's corpus and gate policy where relevant.
The 2026-12-02 split moved `Unit`, lambda/shape, and evidence-inlining work to parts 8–10 and
recorded direct-carrier newtypes as delivered by ZEP-0070 and ZEP-0129.

The stage-1 corpus and gate are complete: `src/test/fixtures/bytecode-quality` holds the canonical
fixtures, `matrix.tsv`, the matrix templates, and `baseline.properties`. `BytecodeQualityBaselineTest`
measures source and compiled standard-library modes separately, builds and indexes the compiled
standard library once per run, generates matrix variants into a temporary directory, links every
emitted class, checks deterministic class bytes, and enforces the committed non-regression
baseline with user, standard-library, support, and runtime classes counted separately. Stage 2
and stage 3 landed: constant top-level fields, string-concatenation flattening, array bounds-check
removal, static-type-guarded `checkcast` removal, typed legacy-extractor carriers with the legacy
`Object[]` path retained for separately compiled libraries and metadata, local-held statically
known `using` resources with per-arity `ResourceSupport.dispose$N` overloads, and minimized
compound-assignment temporaries. `BytecodePeepholeEmissionTest` holds the target-specific `javap`
and behavior assertions. Stage 4 of ZEP-0095 moved to part 11 (ZEP-0203), which owns canonical
witness selection, direct derived helper bodies, and the component evidence plan consumed by part
10.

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

Part 6 is accepted and is an emission-only match-dispatch change. Its dedicated measured gate is
complete, and it coordinates with part 5 because hidden anonymous classes cannot be bootstrap labels.
It does not depend on parts 1 or 3–4 and does not extend the shared bootstrap runtime.
The forced `type-switch` profile, the restart-form emitter, and the direct no-restart form are
implemented, and the part shipped in `0.11.0`. The measured gate first failed on size: one call site adds a
fixed bootstrap constant-pool block per class (~343 bytes) plus ~10 bytes per label, with ~2.5–3.5 ms
of extra first-call linkage and one hidden class per site. The direct form is otherwise the better
shape — 155 → 110 elements and 33 → 16 branches at 16 labels, frames within one of the chain, parity
throughput — so the ZEP-0183 size criterion was revised on 2026-12-08 from "smaller or neutral host
class" to a bounded per-class increase traded against those structural wins, and the gate passes on
the revised terms. `auto` now selects the direct form for plans that meet the label threshold, the
chain remains the fallback, and the restart form is 1.35–1.52× slower and stays forced-only. No
baseline value changes, because no corpus fixture contains an eligible match. The release-specific
validation completed before shipment. The compiler target profile keeps the chain for
ahead-of-time and native targets. String roots, primitive roots, and nested decision trees remain
separate future parts.

Part 7 is an emission-only instance-dispatch change. It follows part 1's baseline and coordinates
with part 3 because contract and interface dispatch must keep using the witness-interface path; it
does not depend on parts 4–6.

Part 8 is implemented and changes `Unit` results to `void` whenever the source result is exactly
non-nullable `Unit`. Its structural ABI and interop tests, together with the existing source-mode
corpus check, are sufficient release gates; the unfinished ZEP-0095 measurement and generated matrix
are not prerequisites. A use that needs a material value emits the `void` call and then loads
`Unit.INSTANCE`, so the ABI does not depend on caller use or whole-program analysis. The new
library-index schema is the ABI marker and is a hard
break for schemas 12–20; schema 9 remains readable as the old reference-returning ABI per artifact.
The part's original schema and standard-library API bump was 25 → 26; the single-bump-per-cycle
rule was retired on 2026-12-08. Parts 8 and 9 shipped together in `0.11.0` with schema 27 and API 27.
Implementation is tracked as the nine stages recorded in
[ZEP-0198's implementation stages](../../zeps/ZEP-0198.md#implementation-stages). Stages 0-4
landed on 2026-12-08 and 2026-12-09: they record the `Unit` boundary in `UnitVoidAbiTest`, pin
`TypeDescriptor.isVoidResult` and `toJavaResultClassDesc`, add the `UnitAbi` policy and the
function-reference and entry-runner wiring, flip ordinary top-level functions and the entry to
`void`, and then flip class methods, class static functions, property setters, and extension methods
with their member-call and extension-call sites. Default-argument wrappers and variadic call sites
follow their declaration; generic or evidenced results keep the reference at the erased boundary,
contract methods and properties keep it until stage 5, and an HKT or cross-package lambda bridge
materializes the singleton when it keeps a reference descriptor. The stage 3 probe measured the
`minimal` fixture at -296 bytes with an unchanged class count, and the committed baseline still gates
the corpus. Stage 4 measures -1,924 bytes on both probed corpora with the `METHOD` surface toggled:
`minimal` moves 1,433,752 -> 1,431,828 (524 classes) and `collections` 1,556,946 -> 1,555,022 (529
classes), since the standard library carries the methods. It is verified by the
class/extension/setter assertions, `ClassContractTest`, and the 147-test standard-library suite.
`UnitCallThroughputProbe` finds steady-state parity (the small callee inlines) and about 1.2% less
time per call when inlining is disabled, so the stage is a size and descriptor cleanup rather than a
throughput win. Stages 5-8 landed on 2026-12-09 and complete the ABI: contract declarations,
defaults, implementations, property setters, and bridges flip together; a `Unit` shape declares
`invoke(…)V` with an Object-shaped bridge that loads the singleton; lambda implementations, template
factories, function values, handler applications, and adapters use the result form; a host `void`
binding emits a `void` wrapper and stops materializing; and the stage-8 index schema was 26 with
`FunctionShapeKey` v3. The coordinated release schema is 27. A schema-9 index that exports a `Unit`
result is rejected rather than mixed with the canonical ABI. On the committed corpus, bytes move
`minimal` 1,434,048 -> 1,431,226,
`lambdas` 1,434,498 -> 1,431,682, and `collections` 1,557,236 -> 1,554,420; `pop` moves 550 -> 407 and
552 -> 409. `unitInstance` rises 157 -> 197, the intended Object-bridge materialization, and is
recorded as the ZEP-0198 §7 trend rather than a hard cap. Part 8 shipped in `0.11.0` after stages 0-8
were implemented and the focused suite was verified by `UnitVoidAbiTest`, `ClassContractTest`,
`JavaInteropTest`, `FunctionShapeKeyTest`, `LambdaSyntaxTest`,
`ZeronLibraryIndexTest`, `LegacyUnitAbiTest`, `BytecodeQualityBaselineTest`, and the 147-test
standard-library suite. It interacts with part 9's shape identity, where one canonical shape per key
returns `void` and an Object-shaped bridge materializes the instance, and with part 10's evidence
parameter materialization.

Part 9 is implemented and shipped in `0.11.0`; it moves lambda bodies, method references, and template
factories to their declaring owner. Its focused shape, index, and collision checks plus the existing source-mode corpus
check are sufficient release gates; the unfinished ZEP-0095 measurement and generated matrix are not
prerequisites. It makes `Object` shapes demand-driven per compilation, records an `Object`-bridge
flag in the index, and lets a consumer upcast or emit the deterministic `Object` shape and a local
adapter. Adapters are canonical per build by shape identity and result form and are emitted once into
a deterministic holder; cross-artifact sharing waits for part 4. Shape names use a 16-hex prefix with
build-wide and index collision checks, and the emitted name is recorded in the index. It coordinates
with part 4 for shared runtime placement and part 5 for the hidden-class fallback.
Shape identity and naming interact with part 8's canonical `void` result: part 8 keeps one shape per
source key, and part 9 owns placement, demand, adapter deduplication, and shortened names. The change
was a hard rebuild; parts 8 and 9 shipped together in `0.11.0` with one coordinated version bump.
Stage 0 and stage 1 landed on 2026-12-09: `LambdaEmissionTest` records the
before-state, and lambda bodies, template factories, and function-reference helpers now emit in
their declaring holder, class, contract, effect, or HKT default owner with per-owner names. A
class-owned lambda reads its own private members directly; other classes keep the existing nest and
cross-package bridge rule. Stage 2 landed on the same date: adapters are keyed by erased shape
identity, result form, and hidden-slot arity; names come from that key; and each distinct adapter is
emitted once in the entry holder, which is emitted after every other holder and class. Nullable
adapters use the same canonical holder. Stage 3 landed on the same date: typed shapes carry the
`Object` super-interface and boxing bridge only when the compilation demands an erased conversion or
the provider index reports the bridge; hidden-slot shapes never carry one. A consumer of an unbridged
provider emits the deterministic `Object` shape and a local adapter, while a bridged provider lets it
upcast without an adapter. The index schema and standard-library API advance to 27 with a
function-shape table keyed by the canonical encoding and carrying the bridge flag. Shape names remain
unchanged; shortening stays with stage 4.

Part 10 inlines statically selected witnesses at concrete call sites. It follows part 3 because the
direct path is defined against the final witness-interface fallback, and it coordinates with part 2
when a specialized entry point is also available. The direct path remains the preferred emission
when it applies; the erased and specialized paths remain the fallbacks.

Part 12 is a read-only inspection tool and is independent of the emission and optimization parts. It
can proceed in parallel from the start, uses the compiler's emitted metadata and catalogs where
available, and changes no generated bytecode or ABI. Its design was accepted on 2026-12-23 as
`zeron dump bytecode` with JDK class-file parsing without class loading, deterministic text and
independently versioned JSON output, explicit mapping degradation, a versioned default noise set,
and no runtime hidden-class or Zeron entry-point resolution in the first slice.

Parts 6, 8, and 9 shipped in `0.11.0`; parts 1 and 12 shipped in `0.13.0`; part 11 is a candidate
in the active release plan; remaining parts have no release assignment.

## Boundaries

- Source behavior, evaluation order, exceptions, null checks, identity, mutability, and contract
  selection must not change.
- Compiled-library compatibility and separate compilation are part of every part's validation.
- This workstream does not add language features or library APIs; it changes how existing programs
  are emitted.
- Witness selection remains static. Evidence dictionaries and witness objects are passive carriers,
  not runtime lookup tables.
- Compiler-emitted hidden classes are used only for anonymous values whose generated type does not
  escape into a method descriptor, field descriptor, stack-map frame, exported API, reified
  descriptor, or serialization metadata. The named synthetic class remains the fallback. The
  JDK-generated `typeSwitch` decision class in part 6 is a runtime artifact, not an emitted Zeron
  class, and is covered by part 6's measured gate.
- Object literal instances and handler literal values are never shared across evaluations. Only a
  named handler declaration, which denotes one immutable value, may use a condy singleton.
- Match dispatch may use the JDK's `SwitchBootstraps.typeSwitch`, but a bootstrap label must be a
  named class. Match semantics, evaluation order, null and no-match behavior, and the no-match
  exception must not change.
- Part 1's quality-gate, corpus, and non-regression policy is decided. Thresholds and
  representation defaults for other parts remain open in their owning ZEPs.

## References

- [Class-file quality inventory](../../developer_guides/classfile-quality-inventory.md) — measured
  baseline and itemized opportunities.
- [ZEP-0012](../../zeps/ZEP-0012.md) — artifact and public release-series versioning.
