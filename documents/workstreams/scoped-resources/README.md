# Scoped Resources

| Field | Value |
| --- | --- |
| Status | Active |
| ZEPs | [ZEP-0184](../../zeps/ZEP-0184.md), [ZEP-0160](../../zeps/ZEP-0160.md), [ZEP-0161](../../zeps/ZEP-0161.md), [ZEP-0185](../../zeps/ZEP-0185.md), [ZEP-0158](../../zeps/ZEP-0158.md), [ZEP-0162](../../zeps/ZEP-0162.md), [ZEP-0197](../../zeps/ZEP-0197.md), [ZEP-0202](../../zeps/ZEP-0202.md), [ZEP-0214](../../zeps/ZEP-0214.md), [ZEP-0222](../../zeps/ZEP-0222.md), [ZEP-0223](../../zeps/ZEP-0223.md), [ZEP-0224](../../zeps/ZEP-0224.md), [ZEP-0225](../../zeps/ZEP-0225.md), [ZEP-0226](../../zeps/ZEP-0226.md), [ZEP-0227](../../zeps/ZEP-0227.md) |

## Mission

Add non-escaping scoped values and expression-valued resource blocks without introducing lifetime
annotations, manual close calls, or an ownership system. Scoped values must compose with the
response-typed effects, structured concurrency, and continuation semantics shipped in `0.9.0`.

## Parts

| Part | ZEP | Scope | Depends on | Status | Shipped |
| --- | --- | --- | --- | --- | --- |
| 1 | [ZEP-0184](../../zeps/ZEP-0184.md) | Nominal `Self` in class bodies and contract results | — | Shipped | `0.10.0` |
| 2 | [ZEP-0160](../../zeps/ZEP-0160.md) | `scoped` non-escape attribute, origin tokens, sealing, and escape checking | 1 | Shipped | `0.10.0` |
| 3 | [ZEP-0161](../../zeps/ZEP-0161.md) | Class `scoped fn` / `scoped mut fn`, explicit `scoped Self` results, and sealing call rules | 1, 2 | Shipped | `0.10.0` |
| 4 | [ZEP-0185](../../zeps/ZEP-0185.md) | Scoped contract requirements and defaults, overrides, and extension methods | 1, 2, 3 | Shipped | `0.10.0` |
| 5 | [ZEP-0158](../../zeps/ZEP-0158.md) | Expression-valued resource blocks with scoped receivers | 1, 2, 3 | Ready | — |
| 6 | [ZEP-0162](../../zeps/ZEP-0162.md) | Version-1 rejection boundary for scoped generics, containers, arrays, and type parameters | 2, 3 | Ready | — |
| 7 | [ZEP-0197](../../zeps/ZEP-0197.md) | One-shot `Stream` and `Iterator` lifetime surface: `once` methods, `Stream.close`, cursor results, and terminal sealing | 8, 10, 11, 12, 15 | Draft | — |
| 8 | [ZEP-0202](../../zeps/ZEP-0202.md) | Read-only single-slot generic admissibility: `admits scoped`/`admits once`, normalization, introduction/elimination, receiver views, and API-index encoding | 2, 3, 6, 10 | Ready | - |
| 9 | [ZEP-0214](../../zeps/ZEP-0214.md) | Resource-management contract for 1.0: synchronous lexical scope, standard-library entry-point coverage, and explicit async/ownership boundaries | 1–6 | Draft | - |
| 10 | [ZEP-0222](../../zeps/ZEP-0222.md) | `once` affinity attribute, consuming and `borrow` methods, moved-set flow, and the version-1 type-position boundary | 2–3 | Ready | - |
| 11 | [ZEP-0223](../../zeps/ZEP-0223.md) | Read-only multi-element fixture: `FrozenList` element reads, indexed access, non-empty construction, observations, and receiver views | 8 | Ready | - |
| 12 | [ZEP-0224](../../zeps/ZEP-0224.md) | Transformations and structural equality: callback result origins, single-slot consumption rules, and scoped comparison | 11 | Draft | - |
| 13 | [ZEP-0225](../../zeps/ZEP-0225.md) | Mutable containers, write origin checks, declaration-site covariance, and use-site projections | 11 | Draft | - |
| 14 | [ZEP-0226](../../zeps/ZEP-0226.md) | Cross-origin and affine joins, internal tops, parameter-to-result equations, empty-container origins, and multi-parameter/multi-source containers | 11–13 | Draft | - |
| 15 | [ZEP-0227](../../zeps/ZEP-0227.md) | Standard-library container adoption: `Option`, `Iterable`/`Iterator`/`Step`, contract markers, and receiver-tied cursors | 11-14 | Draft | - |

## Sequencing

Parts 1–4 shipped in `0.10.0`: part 1 supplies the receiver name, part 2 the non-escape
attribute and escape checker, part 3 class receiver methods and receiver-tied results, and part 4
the same semantics for contracts, defaults, overrides, and extensions. Each is independently
reviewable and testable, and part 1 is generally useful outside this workstream.

Part 5 is the first user-visible consumer: an expression-valued resource block whose receiver is a
scoped `&File`. Its compiler surface, the `File.read` entry point, and the text reader, text writer,
and HTTP client entry points are implemented and validated. The entry points are per-type APIs; they
do not require generic scoped admissibility, and they reuse the cycle's standard-library API version
rather than bumping it again. It was dropped from the 0.10.0 plan on 2026-12-02; its cleanup rules
agree with the shipped concurrency and resumption semantics.

Part 6 is the version-1 rejection boundary. It is implemented as targeted diagnostics for scoped type
arguments, generic instantiations, arrays, type parameters, function types, and external (host)
signatures, plus a complete negative matrix and the allowed generic-function forms. Effect rows and
annotation values cannot express a scoped type syntactically, so they need no separate check. It does
not block part 5.

Part 8 is the first type-level slice: read-only single-slot admissibility. It defines `admits scoped`
and `admits once`, the relative-origin body check, the normalizations `Box<scoped<o> T> =>
scoped<o> Box<T>` and `Box<once T> => once Box<T>`, constructor introduction, `get`/`isEmpty`
elimination, the receiver-conditional member view, invariant containers, and API-index encoding. It is
deliberately limited to one slot and one element accessor so the hard parts — relative origins,
receiver-conditional views, introduction/elimination, and API-index identity — are proved before the
surface grows. It was accepted on 2026-12-06 and implemented on 2026-12-07; the parser, type model, flow
checks, diagnostics, API-index schema 25, `Box<T>` fixture, and focused tests are in place. Part 6's
version-1 boundary now applies only to declarations that do not opt in: an admitted single-slot
container accepts `Box<scoped T>` / `Box<once T>`, while arrays, higher-kinded applications, host
signatures, and unadmitted parameters keep the targeted rejections. Part 8 remains a candidate in
the active release plan until selection.

Part 7 is the one-shot `Stream` redesign in [ZEP-0197](../../zeps/ZEP-0197.md). Its runtime lifecycle
and terminal-closing semantics land independently, but its static surface adopts the `once`
terminal/operator methods from part 10, the scoped `Stream.close`, cursor results, and element
normalization from parts 8 and 11, and scoped callback transformations from part 12. The full part
therefore cannot begin until parts 10, 8, 11, and 12 are ready. The runtime lifecycle remains the
backstop for aliases, fields, abandonment, and non-local uses; `once` is binding-level affinity, not
object-level uniqueness.

Part 10 is the attribute-level first slice of `once`, the affinity sibling of `scoped`. It covers
parameters, receivers, methods, results, immutable locals, sealing, contracts, extensions, and the
version-1 type-position boundary, enforced by a per-declaration moved set that also tracks plain
locals consumed by a `once` context. Version 1 models `once` as a binding mode with explicit `borrow`
methods and no subtype edge. Because affinity has no origin, it can allow `once Stream<T>` and `once`
methods on generic classes without waiting for part 8. The type-level completion — `admits once`,
`Box<once T> => once Box<T>`, receiver views, and API-index encoding — landed in part 8
(ZEP-0202, 2026-12-07), and that completion is also what finally makes `scoped once Stream<T>`
writable for an admitted single-slot container. Version 1 is binding-level
affinity with the [ZEP-0197](../../zeps/ZEP-0197.md) runtime lifecycle as the backstop, not object-level
uniqueness or exactly-once consumption. [ZEP-0222](../../zeps/ZEP-0222.md) was accepted on 2026-12-06;
the part is `Accepted` until implementation lands.

Parts 11-15 continue the container-admissibility arc after part 8. Part 11 ([ZEP-0223](../../zeps/ZEP-0223.md))
adds read-only multi-element access on the `FrozenList` fixture. It was implemented on 2026-12-07:
the scoped-only multi-element member boundary, indexed and bounded element views, non-empty
construction, mixed-origin rejection, and API-index round trips are covered by
`AdmittedContainerTest`, and no standard-library signature changed. Part 12 ([ZEP-0224](../../zeps/ZEP-0224.md))
adds transformations and structural equality. Part 13 ([ZEP-0225](../../zeps/ZEP-0225.md)) adds mutable
containers, covariance, and projections. Part 14 ([ZEP-0226](../../zeps/ZEP-0226.md)) adds joins, tops,
equations, empty-container origins, and multi-parameter/multi-source containers. Part 11 is nominated in the active release plan;
parts 12–14 are future parts with no release nomination. Part 15 ([ZEP-0227](../../zeps/ZEP-0227.md)) adopts
`Option` and the `Iterable`/`Iterator`/`Step` hierarchy, including receiver-tied cursors, after
parts 11-14. The sequence is deliberately staged: read access, then observation/transformation, then
writing/substitutability, then relationships, then standard-library adoption.

## Out of scope

- General ownership or lifetime annotations.
- Escaping resource handles or storing them in containers.
- Automatic disposal of arbitrary values without a scoped receiver.
- Implementing the full generic-admissibility arc before the staged slices validate the mechanism.
