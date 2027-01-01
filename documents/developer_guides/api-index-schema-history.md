# API index schema history

The binary API index is stored at `META-INF/zeron/api-v<API_INDEX_SCHEMA_VERSION>.bin`. Its schema
version is independent of the compiler artifact version and of `STANDARD_LIBRARY_API_VERSION`; see
[`ZEP-0012.md`](../zeps/ZEP-0012.md). Every change to the serialized format increments
`API_INDEX_SCHEMA_VERSION` in [`ZeronVersions.java`](../../src/main/java/com/maruseron/zeron/domain/ZeronVersions.java)
and is recorded in [`CHANGELOG.md`](../../CHANGELOG.md).

This page reconstructs the schema history from the repository's git history. The current series
started on 2026-10-16, when `756cad35` restructured the source tree and reset the counter from the
pre-constant legacy value 27 to 1. Before that reset, the index filename was hardcoded as
`api-vN.bin`; those legacy numbers are a separate sequence.

## Current schema series

"Main-line" rows are values actually set on the first-parent history. "Agent-branch intermediate"
rows are values that appeared only in agent session/checkpoint commits and were later folded into a
main-line schema or release; they never corresponded to a release tag. A dash in the release column
means the value was superseded before a tagged release; the feature shipped in the next tagged
release unless noted.

| Schema | Bump commit | Date | Serialized change | Release / notes |
| ---: | --- | --- | --- | --- |
| 1 | `756cad35` | 2026-10-16 | Series baseline: new source layout and `ZeronVersions`; schema and standard-library API counters reset to 1. | Folded into the 0.3.0 cycle. |
| 2 | `861b2c6f` | 2026-10-18 | Auto-derived `Eq` / `Hashable`, anonymous objects, visibility changes, `Cell`, `Byte` / `ByteArray`, `Long`, UTF-8 I/O, `zeron.time`, and LSP metadata. | Tagged `0.3.0` (schema 2, stdlib 2). |
| 3 | `b23b1e85` | 2026-10-18 | Agent-branch intermediate: higher-kinded type-parameter flag and `AppliedConstructorDescriptor` / `TypeConstructorDescriptor` encodings (type kinds 18 and 19). | Folded into 0.4.0 (schema 5). |
| 4 | `4866c9cd` | 2026-10-18 | Agent-branch intermediate: witness method parameter names exported alongside witness methods. | Folded into 0.4.0 (schema 5). |
| 5 | `996e04bb` | 2026-10-19 | Repository snapshot for 0.4.0: carries the HKT/type-constructor and witness-parameter records together with higher-kinded abstractions, nominal sums and `Result`, `Char`, and related class/contract metadata. | Tagged `0.4.0` (schema 5, stdlib 5); `0.4.1` keeps schema 5. |
| 6 | `ff2b645b` | 2026-10-21 | Class-owned custom numeric literal-suffix declarations and factory mappings; declaration-site variance, use-site projections, and generic admissibility flags. | Tagged `0.5.0` (schema 6, stdlib 7). |
| 7 | `007fcdc0` | 2026-10-30 | Public `///` documentation records and transparent data-class metadata. | Shipped in `0.6.0` (released at schema 11). |
| 8 | `3ed307de` | 2026-10-20 | Agent-branch intermediate: `TypeProjectionDescriptor` encoding (type kind 21) for use-site variance projections. | Folded into the 0.6.0 schema; no tag. |
| 9 | `048b8b96` | 2026-11-02 | Typed declarative annotation definitions and applications; effect-row polymorphism metadata; runtime `CodeModel` surface. | Shipped in `0.6.0` (released at schema 11). Schema 9 stays readable as the legacy pre-`under` index format without function parameter names. |
| 10 | `c37ae277` | 2026-10-20 | Agent-branch intermediate: per-type-parameter nullable-argument and effect-kind flags. | Folded into the 0.6.0 schema; no tag. |
| 11 | `91030f8e` | 2026-11-08 | Function, method, and extension parameter names preserved in exports; 64-bit `Hashable.hash` returning `Long` and the full-width hashing ABI. Adds the legacy schema-9 reader for indexes without parameter names. | Tagged `0.6.0` (schema 11, stdlib 11). |
| 12 | - | - | Not set by any commit. The intermediate `under`-based effect-subtyping schema was folded into 13 at `707bdf4e`. | No tag; `ZEP-0190` treats schemas 12 through 20 as ancestry-bearing and incompatible. |
| 13 | `707bdf4e` | 2026-11-11 | Effect `under` edges exported; type-identity reification and runtime descriptors; named and default witnesses; static methods; method references; wildcard existentials and type-bound matching; warning diagnostics; canonical target mappings. | Shipped in the `0.7.0` cycle (released at schema 14). |
| 14 | `d693519c` | 2026-11-13 | Stored existentials / holder ABI and slot metadata; generic effect payloads; runtime applied-type match patterns. | Tagged `0.7.0` (schema 14, stdlib 14). |
| 15 | `8db30145` | 2026-11-16 | Generic and nominal newtypes: newtype type parameters and representation types; declaration-site covariance. | Shipped in `0.8.0` (released at schema 16). |
| 16 | `b32dc2b3` | 2026-11-16 | Bounded sums, case-local type parameters, and product type-parameter bounds. | Tagged `0.8.0` (schema 16, stdlib 19). |
| 17 | `44665eb5` | 2026-11-21 | Response-typed effects and single-prompt tail-resumptive handler metadata. | Tagged `0.9.0` (schema 17, stdlib 23). |
| 18 | `5f82ec04` | 2026-11-28 | Nominal `Self` result marker; also reused for scoped-value and receiver parameter/result flags and receiver-tied results (ZEP-0160 / ZEP-0161). | Shipped in `0.10.0` (released at schema 20). |
| 19 | `3737b2c7` | 2026-12-01 | Static-verification predicate and fact IR; guarded-newtype predicate encodings and checked-construction metadata. | Shipped in `0.10.0` (released at schema 20). |
| 20 | `51c565b2` | 2026-12-02 | Model mapping and field-annotation metadata (`ModelFieldExport` and `ModelFieldAnnotationExport`). | Tagged `0.10.0` (schema 20, stdlib 24). |
| 21 | `2270c142` | 2026-12-03 | Removal of exported effect `under` edges and public effect-row aliases (ZEP-0190); type-parameter immutable-argument admissibility marker (ZEP-0196, added in `bb113d4c` while the schema stayed 21). | Shipped in `0.11.0` (released at schema 27); schemas 12-20 are rejected. |
| 22 | `02bdb3ec` | 2026-12-04 | Exported class field lists (`FieldExport`), pinned deep-immutability facts (`ImmutabilityFactExport`), and `IMMUTABILITY_FACT_VERSION`. | Shipped in `0.11.0` (released at schema 27). |
| 23 | `731f312a` | 2026-12-06 | Numeric literal-suffix input forms, sign modes, and origin metadata. | Shipped in `0.11.0`. |
| 24 | `76133766` | 2026-12-07 | `once` and `borrow` affinity flags for exported signatures. | Shipped in `0.11.0`. |
| 25 | `65e33d7b` | 2026-12-07 | `admits scoped` / `admits once` on type parameters and qualified-container flags on generic applications (ZEP-0202). | Shipped in `0.11.0`. |
| 26 | `4833cdda` | 2026-12-09 | Canonical `void` `Unit` result ABI (ZEP-0198) and one function shape per key. A schema-9 index that exports a `Unit` result is rejected. | Shipped in `0.11.0`. |
| 27 | `385b7da4` | 2026-12-10 | ZEP-0199 function-shape table: provider rendered shape class name and the `Object`-super-interface / boxing-bridge flag. | Tagged `0.11.0` (schema 27, stdlib 27). |
| 28 | `a2942b09` | 2026-12-13 | ZEP-0225 mutable-container shape and variance: mutable admitted shape, write member, `admits scoped` marker, and covariant `out` parameter. The same schema 28 was reused by `6c34cc6e` (2026-12-15) for ZEP-0237 stage 6 per-position qualifier bytes. | Shipped in `0.12.0`. |
| 29 | `bffab31f` | 2026-12-16 | ZEP-0236 one parameter-mode byte per parameter (`ordinary` / `borrow` / `once`, carrying the `borrow once` bit), replacing the parallel once-flag list. | Shipped in `0.12.0`. |
| 30 | `ecf83d9b` | 2026-12-16 | ZEP-0227 `borrow` property flag. | Shipped in `0.12.0`; stdlib API 28. |
| 31 | `fd227769` | 2026-12-19 | ZEP-0141 public predicate encoding with an encoding version; missing or unknown encodings degrade to ordinary `Boolean` functions. | Shipped in `0.12.0`; stdlib API 29. |
| 32 | `4d4509c0` | 2026-12-21 | ZEP-0144 optional per-parameter refinement encodings on function, extension, and method exports. Schema 31 remains readable with absent refinement metadata. | Shipped in `0.12.0`; stdlib API 30 (`91936882` later advances stdlib to 31 without a schema bump). |
| 33 | `488965b1` | 2026-12-22 | ZEP-0231 per-bound `canonical` qualifier flag on exported type-parameter bounds; older indexes read every bound as ordinary. | Shipped in `0.12.0` (schema 33, stdlib 33); standard-library API 32 adopts canonical bounds on capturing collections and removes `HashMap.fromOperations`, and standard-library API 33 adds wall-clock `Timestamp` and `WallClock` (ZEP-0248). |
| 34 | `ee8f47a9` | 2026-12-24 | ZEP-0252 class exports record whether the canonical constructor is a `once` constructor. Named-constructor signatures already carry their `once` result flag; the relative-origin relation stays signature-derived. Schema 33 remains readable and reads the missing flag as ordinary. | Shipped in `0.13.0`; stdlib API 34. |
| 35 | `ad3976e5` | 2026-12-24 | ZEP-0253 receiver-context contract variants. Contract and class exports include `ReceiverVariantExport` records naming the operation, receiver context, JVM method name, default flag, and default dependency closure. Schema 34 remains readable and reads missing variant metadata as the single ordinary variant. | Shipped in `0.13.0`; stdlib API 34. |
| 36 | `389e0711` | 2026-12-24 | ZEP-0259 class-level constructor result guarantees. Class exports record class-level `once` and `scoped` guarantee flags alongside effective per-constructor `once` flags (with consistency checks); the relative-origin relation stays signature-derived. Schema 35 remains readable with both class flags false. | Shipped in `0.13.0`; stdlib API 34. |
| 37 | `e9919c4d` | 2026-12-25 | ZEP-0256 return refinements and postconditions: function and method exports record optional closed positional return-predicate encodings. Older schemas read no postcondition metadata. | Shipped in `0.13.0`; stdlib API 34. |
| 38 | `fb65e1b7` | 2026-12-25 | ZEP-0260 checked immutable class declarations: class exports record the declaration commitment flag. Older schemas read the commitment as absent while keeping derived deep-immutability facts. | Shipped in `0.13.0`; stdlib API 34. |
| 39 | `a84823b1` | 2026-12-27 | ZEP-0232 evidence-indexed type parameters: exported type parameters record witness binders and applied types record witness references; older schemas read witnesses as absent. | Shipped in `0.13.0`; standard-library API 35 arrives with ZEP-0233. |

### Compatibility notes

- Schema 9 (without function parameter names) is the long-lived readable legacy format. Schema 11
  keeps it readable; later releases still accept schema 9 as the pre-`under` reference, except that
  a schema-9 index exporting a `Unit` result cannot represent the schema-26 canonical `void` ABI.
- `ZEP-0190` rejects ancestry-bearing schemas 12 through 20 rather than trying to partially read
  effect `under` edges.
- Schema 31 remains readable by the schema-32 reader with refinement metadata treated as absent.
- Schema 32 and 31 remain readable by the schema-33 reader; absent per-bound canonical flags read as
  ordinary bounds, so old indexes never implicitly acquire canonical obligations.
- Schema 34 remains readable by the schema-35 reader; absent receiver-variant metadata reads as the
  single ordinary variant with its unsuffixed JVM name.
- Schema 35 remains readable by the schema-36 reader; absent class-level constructor guarantee flags
  read as false (ordinary class).
- Schemas 36 through 38 remain readable by the schema-39 reader; absent return refinements yield no
  postcondition fact, absent immutable-class commitments read as uncommitted while derived facts
  remain, and absent witness binders or applied witnesses read as unindexed declarations.
- The schema 28 -> 29 transition replaces parallel flag lists with per-parameter mode bytes, and
  schema 25 -> 26 changes a JVM result ABI, so those readers cannot reinterpret old records
  silently.

## Release tag mapping

| Tag | Commit | Date | `API_INDEX_SCHEMA_VERSION` | `STANDARD_LIBRARY_API_VERSION` |
| --- | --- | --- | ---: | ---: |
| `v0.1.0-alpha` | `a66baeb4` | 2026-10-12 | legacy 24 (hardcoded, no `ZeronVersions`) | n/a |
| `v0.2.0-alpha` | `a0c37e4e` | 2026-10-13 | 27 | 20 |
| `0.2.0` | `505c6df4` | 2026-10-13 | 27 | 20 |
| `0.3.0` | `507244fc` | 2026-10-18 | 2 | 2 |
| `0.4.0` | `996e04bb` | 2026-10-19 | 5 | 5 |
| `0.4.1` | `6993cf18` | 2026-10-19 | 5 | 6 |
| `0.5.0` | `ff2b645b` | 2026-10-21 | 6 | 7 |
| `0.6.0` | `9f133ed2` | 2026-11-09 | 11 | 11 |
| `0.7.0` | `6ddd4173` | 2026-11-14 | 14 | 14 |
| `0.8.0` | `f1f089be` | 2026-11-20 | 16 | 19 |
| `0.9.0` | `bb2d7143` | 2026-11-25 | 17 | 23 |
| `0.10.0` | `5db5cc0d` | 2026-12-02 | 20 | 24 |
| `0.11.0` | `04fe4d6b` | 2026-12-10 | 27 | 27 |
| `0.12.0` | `ef0da3c8` | 2026-12-22 | 33 | 33 |
| `0.13.0` | `66a9c03d` | 2026-12-29 | 39 | 35 |

## Legacy pre-constant era

Before `ZeronVersions` was introduced on 2026-10-13, the index filename was written as a literal
`api-vN.bin` in the compiler and index loader. The values below are the first-parent transitions
reconstructed from those literals.

| Legacy value | Commit | Date | Main feature work accompanying the bump |
| ---: | --- | --- | --- |
| 2 | `549c9504` | 2026-10-03 | Refined intrinsics and external bindings first slice, Java interop additions, function-reference type instantiation, rank-1 lambda polymorphism. |
| 4 | `a6801bf2` | 2026-10-04 | Generic methods, settled iteration protocol, nullish coalescing and safe navigation, identity operator, implicit `this`, field initializers, auto-properties and custom accessors, covariant returns, default contract methods. |
| 5 | `9475b653` | 2026-10-04 | Star imports, project structure enforcement, standard-library features, sealed contracts. |
| 8 | `6cd748b1` | 2026-10-05 | `Result` type, lambda improvements, external classes, array de-intrinsification, namespaces. |
| 12 | `98e69629` | 2026-10-06 | Top-level immutable exports, default parameters, variadic source parameters. |
| 13 | `6582aa89` | 2026-10-06 | Extension methods first slice. |
| 14 | `ffe64fb1` | 2026-10-07 | Typed raised effects first slice. |
| 15 | `956a8ba9` | 2026-10-07 | Default imports and star imports for extensions; contract extension type-unification semantics. |
| 16 | `cac6fa55` | 2026-10-10 | Statically dispatched contract constructors; `for`-expressions with stream fusion for eagerly collected forms. |
| 18 | `2b320f48` | 2026-10-10 | Generic contract bounds, runtime generic reification for static factories, witness declarations. |
| 19 | `f2d8555b` | 2026-10-10 | Named custom patterns (total and partial) and or-patterns. |
| 20 | `a76843aa` | 2026-10-10 | Witnesses extended to support type classes. |
| 22 | `de187441` | 2026-10-11 | Structural equality and comparable contracts, contract composition, soft keyword support, compiler leakage fixes. |
| 24 | `55ce2e0b` | 2026-10-12 | Build script and bundled `bin`, restored REPL, expanded test coverage, product types and newtypes. |
| 27 | `a0c37e4e` | 2026-10-13 | `ZeronVersions` introduced at schema 27 / standard-library API 20; tagged `v0.2.0-alpha` and `0.2.0`. |

Agent session branches also used literal legacy values 1, 3, 6, 7, 9, 10, 11, 17, 23, 25, and 26
before they were folded into main-line values or the `ZeronVersions` constant. No commit used
legacy value 21.

## Reconstruction notes

- Main-line schema transitions were read from `ZeronVersions.java` on the first-parent history,
  with the legacy era reconstructed from the `api-vN.bin` literals in `ZeronLibraryIndex.java`.
- Branch-only values were found by walking `ZeronVersions.java` and `ZeronLibraryIndex.java`
  across `git log --all`; the agent checkpoint commits are not release history.
- Side-branch commit dates can predate the main-line commit that carries their feature because the
  work was later folded into a larger main commit. The schema column, not the side-commit date,
  gives the ordered version sequence.
