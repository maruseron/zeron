# Witness Coherence

| Field | Value |
| --- | --- |
| Status | Active |
| ZEPs | [ZEP-0231](../../zeps/ZEP-0231.md), [ZEP-0232](../../zeps/ZEP-0232.md), [ZEP-0233](../../zeps/ZEP-0233.md) |

## Mission

Make contract evidence coherent when it is captured beyond the scope in which it was selected, and
optionally make that choice visible in the type when code must relate values that share a witness.

The first part is the common-case policy: a declaration whose instances store evidence must select
canonical evidence, so the applied type determines the value's semantics. The later parts add an
opt-in evidence index for APIs that need more than one coherent witness, or that must require two
structures to use the same one. The work keeps runtime evidence erased and static dispatch intact.

## Parts

| Part | ZEP | Scope | Depends on | Status | Shipped |
| --- | --- | --- | --- | --- | --- |
| 1 | [ZEP-0231](../../zeps/ZEP-0231.md) | Canonical evidence capture: a `canonical` bound qualifier, scope-independent provider selection, canonical closure through prerequisites and derived evidence, and adoption by the hash-based and ordered collections (`HashMap`, `HashSet`, `SortedMap`, `SortedSet`, views and builders) | [ZEP-0203](../../zeps/ZEP-0203.md) shares the canonical selector | Shipped | `0.12.0` |
| 2 | [ZEP-0232](../../zeps/ZEP-0232.md) | Evidence-indexed type parameters: static witness binders on class and method type parameters, canonical defaulting, nominal witness identity, erasure, and the forgetful unindexed view | Part 1 for canonical defaulting; coordinates with [ZEP-0015](../../zeps/ZEP-0015.md) | Shipped | `0.13.0` |
| 3 | [ZEP-0233](../../zeps/ZEP-0233.md) | Evidence-indexed collection adoption: indexed `HashMap`, `HashSet`, `SortedMap`, and `SortedSet`, same-witness operations, canonical-default builders, and existential `Map`/`Set` views | Parts 1 and 2 | Shipped | `0.13.0` |

## Sequencing

Part 1 shipped in `0.12.0`. It fixes the practical `HashMap` coherence problem for key
types that have one reasonable hash/equality meaning, without new type-identity machinery; the
standard-library API version is 32 and API-index schema 33 carries per-bound canonical flags.

Part 2 is a separate, additive front-end feature. It is not required for the standard collections and
should proceed only when there is a concrete need for multiple coherent witnesses or for a same-witness
relationship in a signature. Its design was accepted on 2026-12-23 with the `T with w` declaration and
application spelling, canonical defaulting by omission, nominal arbitrary-witness identity, invariant
indexed parameters, and erased runtime representation. It was implemented on 2026-12-27, including
witness forwarding, erasure, runtime-test rejection, and API-index schema 39; the standard library is
unchanged. The workstream part shipped in `0.13.0`.

Part 3 applies part 2 to the standard collections. Its design was accepted on 2026-12-23. It was
implemented on 2026-12-27: indexed classes with canonical-defaulted applications, `HashSet` adopting
the map witness, same-witness operations on the indexed classes, canonical-default builders,
existential `Map`/`Set` views, witness-preserving views and iterators, and the unchanged unindexed
`IdentityHashMap`; public `HashMap.fromOperations` remains removed. The standard-library API version
is 35 and the API-index schema stays 39. The workstream part shipped in `0.13.0`. Indexed contracts,
witness-parameterized builders, a separate ordering contract, key transformation helpers, and
arbitrary-witness serialization remain follow-up work.

## Boundaries

- Not a general redesign of contract dispatch, generic bounds, or inference.
- Not a runtime witness-identity mechanism. Evidence stays erased; the witness index is a source-level
  refinement only.
- Not a replacement for the unbounded `Map<K, V>` and `Set<T>` abstractions. The unindexed contracts
  remain the existential views.
- Not a place for hash-law enforcement, key stability, or serialization guarantees. `Stable<T>` stays
  rejected by [ZEP-0014](../../zeps/ZEP-0014.md).
- Not a general dependent-type feature. The evidence binder is restricted to contract witnesses and
  the type parameters they constrain.
- No part becomes `Ready` until its design is accepted and its implementation, separate-compilation
  checks, and bytecode-identity checks are complete.
