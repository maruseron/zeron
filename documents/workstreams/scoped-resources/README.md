# Scoped Resources

| Field | Value |
| --- | --- |
| Status | Active |
| ZEPs | [ZEP-0184](../../zeps/ZEP-0184.md), [ZEP-0160](../../zeps/ZEP-0160.md), [ZEP-0161](../../zeps/ZEP-0161.md), [ZEP-0185](../../zeps/ZEP-0185.md), [ZEP-0158](../../zeps/ZEP-0158.md), [ZEP-0162](../../zeps/ZEP-0162.md), [ZEP-0197](../../zeps/ZEP-0197.md), [ZEP-0202](../../zeps/ZEP-0202.md), [ZEP-0214](../../zeps/ZEP-0214.md) |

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
| 7 | [ZEP-0197](../../zeps/ZEP-0197.md) | Scoped follow-up for one-shot `Stream` and `Iterator` lifetimes | 8 | Draft | — |
| 8 | [ZEP-0202](../../zeps/ZEP-0202.md) | Origin-preserving generic admissibility: `admits scoped`, normalization, member results, and variance | 2, 3, 6 | Deferred | - |
| 9 | [ZEP-0214](../../zeps/ZEP-0214.md) | Resource-management contract for 1.0: synchronous lexical scope, standard-library entry-point coverage, and explicit async/ownership boundaries | 1–6 | Draft | - |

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

Part 8 is the future type-level design: `admits scoped`, container normalization, member-result
rewriting, variance, joins, and API-index encoding. It is deferred, has no release commitment, and
is not nominated in the active release plan. The accepted version-1 boundary in part 6 remains in
force until part 8 is accepted and implemented.

Part 7 is the scoped half of the one-shot `Stream` redesign in
[ZEP-0197](../../zeps/ZEP-0197.md). It cannot begin until part 8 admits generic scoped receivers and
`admits scoped`; ZEP-0197's one-shot and terminal-closing semantics land independently, so this part
only adds scoped `Stream.close`, cursor results, and terminal-call sealing after generic scoping
exists.

## Out of scope

- General ownership or lifetime annotations.
- Escaping resource handles or storing them in containers.
- Automatic disposal of arbitrary values without a scoped receiver.
- Implementing the deferred generic admissibility design before a concrete need exists.
