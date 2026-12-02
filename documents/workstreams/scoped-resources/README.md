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
| 1 | [ZEP-0184](../../zeps/ZEP-0184.md) | Nominal `Self` in class bodies and contract results | — | Ready | — |
| 2 | [ZEP-0160](../../zeps/ZEP-0160.md) | `scoped` non-escape attribute, origin tokens, sealing, and escape checking | 1 | Ready | — |
| 3 | [ZEP-0161](../../zeps/ZEP-0161.md) | Class `scoped fn` / `scoped mut fn`, explicit `scoped Self` results, and sealing call rules | 1, 2 | Ready | — |
| 4 | [ZEP-0185](../../zeps/ZEP-0185.md) | Scoped contract requirements and defaults, overrides, and extension methods | 1, 2, 3 | Ready | — |
| 5 | [ZEP-0158](../../zeps/ZEP-0158.md) | Expression-valued resource blocks with scoped receivers | 1, 2, 3 | Accepted | — |
| 6 | [ZEP-0162](../../zeps/ZEP-0162.md) | Generic admissibility for scoped values beyond the first slice | 2, 3, 5 | Draft | — |
| 7 | [ZEP-0197](../../zeps/ZEP-0197.md) | Scoped follow-up for one-shot `Stream` and `Iterator` lifetimes | 6 | Draft | — |

## Sequencing

Parts 1–4 are implemented and `Ready`: part 1 supplies the receiver name, part 2 the non-escape
attribute and escape checker, part 3 class receiver methods and receiver-tied results, and part 4
the same semantics for contracts, defaults, overrides, and extensions. Each is independently
reviewable and testable, and part 1 is generally useful outside this workstream. Parts 1–4 were
selected at the 0.10.0 scope freeze on 2026-12-02; selection is not a version assignment.

Part 5 is the first user-visible consumer: an expression-valued resource block whose receiver is a
scoped `&File`. Its compiler surface and the `File.read` entry point are implemented. It remains
`Accepted` rather than `Ready` because further standard-library entry points for readers, writers,
and other `Disposable` values are missing. It was dropped from the 0.10.0 plan on 2026-12-02 and can
be retaken once those entry points land. Its cleanup rules must agree with the shipped concurrency
and resumption semantics.

Part 6 records the deliberate rejection of scoped type arguments and container scoping in the first
slice. It is a later design and is not required for parts 1–5. Promoting scopedness from an
attribute to a type-level qualifier is the prerequisite for that work.

Part 7 is the scoped half of the one-shot `Stream` redesign in
[ZEP-0197](../../zeps/ZEP-0197.md). It cannot begin until part 6 admits generic scoped receivers and
`admits scoped`; ZEP-0197's one-shot and terminal-closing semantics land independently, so this part
only adds scoped `Stream.close`, cursor results, and terminal-call sealing after generic scoping
exists.

## Out of scope

- General ownership or lifetime annotations.
- Escaping resource handles or storing them in containers.
- Automatic disposal of arbitrary values without a scoped receiver.
