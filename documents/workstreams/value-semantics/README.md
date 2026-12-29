# Value Semantics and Representation

| Field | Value |
| --- | --- |
| Status | Proposed |
| ZEPs | [ZEP-0270](../../zeps/ZEP-0270.md), [ZEP-0271](../../zeps/ZEP-0271.md), [ZEP-0272](../../zeps/ZEP-0272.md) |

## Mission

Make identity-free value semantics a stable, representation-independent part of Zeron before 1.0.
The workstream owns the semantic value-kind model, explicit behavior-bearing value declarations,
and the backend policy that allows a future JDK with finalized Valhalla value classes to replace
reference-class lowering without changing source behavior, API-index semantics, or library source
compatibility.

The workstream treats value semantics, immutability, and representation as separate concerns:
identity-free values do not require deep immutability, ordinary classes keep reference identity,
and JVM layout or boxing is never a source-level guarantee.

## Parts

| Part | ZEP | Scope | Depends on | Status | Shipped |
| --- | --- | --- | --- | --- | --- |
| 1 | [ZEP-0270](../../zeps/ZEP-0270.md) | Identity-free value semantics for products, sums including intermediate nodes, newtypes, and transparent data classes; identity erasure through supertypes; shallow stored-state immutability; semantic value-kind metadata | - | Draft | - |
| 2 | [ZEP-0271](../../zeps/ZEP-0271.md) | Explicit contextual `value class` declarations for behavior-bearing identity-free values, with final stored state, contracts and sealed-hierarchy leaves, derivation, and API-index metadata | Part 1 | Draft | - |
| 3 | [ZEP-0272](../../zeps/ZEP-0272.md) | Representation-independent backend planning and future JDK 28/Valhalla value-class target profile, flattening and boxing boundaries, profile-aware compiled-library ABI, Java interop contract, and migration validation | Parts 1 and 2; final JDK feature status | Draft | - |

## Sequencing

Part 1 is the semantic foundation and should land before the 1.0 compatibility freeze. It removes
observable identity from existing data kinds and establishes the metadata that a future backend
reads; it is implementable and shippable on the JDK 25 baseline. Part 2 is additive on top of part
1 and supplies the class-shaped behavior-bearing value form, including sealed contract
hierarchies from [ZEP-0269](../../zeps/ZEP-0269.md). It can be developed in parallel once part 1's
semantic model is stable.

Part 3 is deliberately deferred and representation-only. It does not gate 1.0, which remains on
JDK 25. It becomes actionable only when a JDK release with finalized value-class support is
available (JDK 28 if the feature ships there as expected). It coordinates with
[ZEP-0268](../../zeps/ZEP-0268.md) and ZEP-0269 for hierarchy shape, with
[ZEP-0070](../../zeps/ZEP-0070.md) for newtype carriers, and with the
[bytecode-quality workstream](../bytecode-quality/README.md) for emission profile, deterministic
bytecode, measurement, and separate generic/value-container specialization. Parts 1 and 2 are
candidates in the active release plan; part 3 remains deferred.

## Boundaries

- No ordinary class inheritance, open value classes, or open subtyping. Closed sealed contract
  hierarchies and intermediate sums remain the extension mechanisms.
- No implicit conversion of all immutable or final classes into value types, and no change to
  ordinary class identity, synchronization, resource ownership, or host interop.
- No deep-immutability requirement for value types; checked `immutable` declarations remain a
  separate commitment. No thread-safety or safe-publication guarantee.
- No source-level layout annotations, preview-JDK requirements, or conditional compilation for a
  backend. JDK 28/Valhalla is not a Zeron 1.0 dependency; compiled-library recompilation and
  profile compatibility are explicit consequences of the future backend.
- No guarantee of flattened layout, zero allocation, or specialized generics. Generic container
  specialization coordinates with the bytecode-quality specialization parts rather than being
  assumed from value-class support.
- No identity-sensitive Java interop guarantee; host boxes, JNI, monitors, weak references, and
  identity hashing are documented outside the value contract.
- No release-version prediction or dates tied to external JDK schedules in part tables or ZEP
  metadata.
