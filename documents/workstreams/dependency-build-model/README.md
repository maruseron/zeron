# Dependency and Build Model

| Field | Value |
| --- | --- |
| Status | Proposed |
| ZEPs | [ZEP-0206](../../zeps/ZEP-0206.md), [ZEP-0207](../../zeps/ZEP-0207.md), [ZEP-0208](../../zeps/ZEP-0208.md), [ZEP-0209](../../zeps/ZEP-0209.md), [ZEP-0210](../../zeps/ZEP-0210.md) |
| Readiness gates | R3, R4, R5, R6, R7 in [Zeron 1.0 readiness](../../readiness/1.0.md) |

## Mission

Make library consumption and builds reproducible, incremental, and migratable. The workstream owns
library identity, dependency resolution and locking, build caching, deterministic output, and
format migration. It does not host a package registry and does not turn dependencies into
executable build scripts.

The current model is local-path only and recompiles the whole project. That is adequate for an
internal repository but not for a 1.0 toolchain: a project cannot pin a third-party library, a
clean build is not verifiable, and a format change becomes a manual repair. These parts close that
gap while keeping the existing local-path workflow valid.

## Parts

| Part | ZEP | Scope | Depends on | Status | Shipped |
| --- | --- | --- | --- | --- | --- |
| 1 | [ZEP-0206](../../zeps/ZEP-0206.md) | Library coordinate, artifact metadata, compatibility declarations, immutability, and local-path identity | — | Draft | — |
| 2 | [ZEP-0207](../../zeps/ZEP-0207.md) | Versioned requirements, deterministic resolution, `zeron.lock`, offline and locked builds, and the package cache | 1 | Draft | — |
| 3 | [ZEP-0208](../../zeps/ZEP-0208.md) | Build graph fingerprints, cache layers, invalidation, concurrent-build safety, and `zeron clean` | 1; coordinates with 2 | Draft | — |
| 4 | [ZEP-0209](../../zeps/ZEP-0209.md) | Deterministic class files, archives, lockfiles, and SBOMs; double-build verification | 1; coordinates with 2 and 3 | Draft | — |
| 5 | [ZEP-0210](../../zeps/ZEP-0210.md) | Manifest and lockfile migration, `zeron migrate`, format support windows, and asset rebuild guidance | 1, 2 | Draft | — |

## Sequencing

Part 1 defines what a library is. Nothing else can lock, cache, or migrate an artifact until its
identity and metadata are settled.

Part 2 builds resolution and the lockfile on that identity. It is the first user-visible capability:
a project can declare a versioned dependency and rebuild it offline. Part 3 then makes repeated
builds fast, and part 4 makes their output verifiable. Part 3 and part 4 must agree on the
fingerprint and emission rules; a cache entry that is not byte-identical to a clean build is
invalid.

Part 5 follows the formats established by parts 1 and 2. It can start once the manifest and
lockfile shapes are stable, even while resolution internals are still being implemented.

## Boundaries

- A hosted registry, publishing service, and namespace authority are outside this workstream. The
  artifact and resolver contract must be stable before a registry is useful.
- Arbitrary dependency build scripts are outside this workstream. Dependencies are data.
- Java classpath entries remain explicit local paths; this workstream does not lock or fetch them.
- Remote or distributed build caches are outside this workstream.
- Source-language semantics and generated-program ABI are not changed here, except where
  deterministic naming requires coordination with bytecode-quality work.

## Status

All five parts are Draft. No part is a release candidate, and none is selected into the active
release plan. Acceptance should proceed in order, with gate evidence recorded in
[Zeron 1.0 readiness](../../readiness/1.0.md).
