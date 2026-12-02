# Scoped Resources

| Field | Value |
| --- | --- |
| Status | Active |
| ZEPs | [ZEP-0184](../../zeps/ZEP-0184.md), [ZEP-0160](../../zeps/ZEP-0160.md), [ZEP-0161](../../zeps/ZEP-0161.md), [ZEP-0185](../../zeps/ZEP-0185.md), [ZEP-0158](../../zeps/ZEP-0158.md), [ZEP-0162](../../zeps/ZEP-0162.md), [ZEP-0197](../../zeps/ZEP-0197.md) |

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
| 5 | [ZEP-0158](../../zeps/ZEP-0158.md) | Expression-valued resource blocks with scoped receivers | 1, 2, 3, 6 | Accepted | — |
| 6 | [ZEP-0162](../../zeps/ZEP-0162.md) | Generic admissibility for scoped values beyond the first slice | 2, 3 | Draft | — |
| 7 | [ZEP-0197](../../zeps/ZEP-0197.md) | Scoped follow-up for one-shot `Stream` and `Iterator` lifetimes | 6 | Draft | — |

## Sequencing

Parts 1–4 shipped in `0.10.0`: part 1 supplies the receiver name, part 2 the non-escape
attribute and escape checker, part 3 class receiver methods and receiver-tied results, and part 4
the same semantics for contracts, defaults, overrides, and extensions. Each is independently
reviewable and testable, and part 1 is generally useful outside this workstream.

Part 5 is the first user-visible consumer: an expression-valued resource block whose receiver is a
scoped `&File`. Its compiler surface and the `File.read` entry point are implemented. It remains
`Accepted` rather than `Ready` because further standard-library entry points for readers, writers,
and other `Disposable` values are missing. Some of those generic entry points require the scoped
admissibility defined by part 6. Part 5 can become `Ready` after part 6 and the remaining entry
points are implemented and validated. It was dropped from the 0.10.0 plan on 2026-12-02. Its cleanup
rules must agree with the shipped concurrency and resumption semantics.

Part 6 defines scoped type-level admissibility and origin-preserving generic behavior. The initial
`File.read` entry point does not require it, but some remaining resource-library entry points do.
Part 6 depends on the shipped scoped attribute and receiver-method semantics (parts 2 and 3), not on
completion of part 5.

Part 7 is the scoped half of the one-shot `Stream` redesign in
[ZEP-0197](../../zeps/ZEP-0197.md). It cannot begin until part 6 admits generic scoped receivers and
`admits scoped`; ZEP-0197's one-shot and terminal-closing semantics land independently, so this part
only adds scoped `Stream.close`, cursor results, and terminal-call sealing after generic scoping
exists.

## Out of scope

- General ownership or lifetime annotations.
- Escaping resource handles or storing them in containers.
- Automatic disposal of arbitrary values without a scoped receiver.
