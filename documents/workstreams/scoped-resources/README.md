# Scoped Resources

| Field | Value |
| --- | --- |
| Status | Active |
| ZEPs | [ZEP-0184](../../zeps/ZEP-0184.md), [ZEP-0160](../../zeps/ZEP-0160.md), [ZEP-0161](../../zeps/ZEP-0161.md), [ZEP-0185](../../zeps/ZEP-0185.md), [ZEP-0158](../../zeps/ZEP-0158.md), [ZEP-0162](../../zeps/ZEP-0162.md), [ZEP-0197](../../zeps/ZEP-0197.md), [ZEP-0202](../../zeps/ZEP-0202.md), [ZEP-0214](../../zeps/ZEP-0214.md), [ZEP-0222](../../zeps/ZEP-0222.md) |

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
| 7 | [ZEP-0197](../../zeps/ZEP-0197.md) | One-shot `Stream` and `Iterator` lifetime surface: `once` methods, `Stream.close`, cursor results, and terminal sealing | 8, 10 | Draft | — |
| 8 | [ZEP-0202](../../zeps/ZEP-0202.md) | Origin- and affinity-preserving generic admissibility: `admits scoped` and `admits once`, normalization, member results, joins, and variance | 2, 3, 6, 10 | Deferred | - |
| 9 | [ZEP-0214](../../zeps/ZEP-0214.md) | Resource-management contract for 1.0: synchronous lexical scope, standard-library entry-point coverage, and explicit async/ownership boundaries | 1–6 | Draft | - |
| 10 | [ZEP-0222](../../zeps/ZEP-0222.md) | `once` affinity attribute, consuming and `borrow` methods, moved-bit flow, and the version-1 type-position boundary | 2–3 | Draft | - |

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

Part 8 is the future type-level design for both qualifiers: `admits scoped` and `admits once`,
container normalization, the scoped member-result rewrite and the affine consuming-member rule,
variance, joins, and API-index encoding. It extends [ZEP-0202](../../zeps/ZEP-0202.md) in place so the
shared mechanism is specified once. It is deferred, has no release commitment, and is not nominated in
the active release plan. The accepted version-1 boundary in part 6 remains in force until part 8 is
accepted and implemented.

Part 7 is the one-shot `Stream` redesign in [ZEP-0197](../../zeps/ZEP-0197.md). Its runtime lifecycle
and terminal-closing semantics land independently, but its static surface adopts the `once`
terminal/operator methods from part 10 and the scoped `Stream.close` and cursor results from part 8.
The full part therefore cannot begin until parts 10 and 8 are ready. The runtime lifecycle remains the
backstop for aliases, fields, abandonment, and non-local uses; `once` is binding-level affinity, not
object-level uniqueness.

Part 10 is the attribute-level first slice of `once`, the affinity sibling of `scoped`. It covers
parameters, receivers, methods, results, immutable locals, sealing, contracts, extensions, and the
version-1 type-position boundary, enforced by a per-binding moved bit. Because affinity has no origin,
it can allow `once Stream<T>` and `once` methods on generic classes without waiting for part 8. The
type-level completion — `admits once`, `Box<once T> => once Box<T>`, variance, and API-index encoding
— ships in part 8, and that completion is also what finally makes `scoped once Stream<T>` writable. Version 1 is binding-level affinity with the [ZEP-0197](../../zeps/ZEP-0197.md)
runtime lifecycle as the backstop, not object-level uniqueness or exactly-once consumption.

## Out of scope

- General ownership or lifetime annotations.
- Escaping resource handles or storing them in containers.
- Automatic disposal of arbitrary values without a scoped receiver.
- Implementing the deferred generic admissibility design before a concrete need exists.
