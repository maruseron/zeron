# Standard-Library Layering

| Field | Value |
| --- | --- |
| Status | Proposed |
| ZEPs | [ZEP-0276](../../zeps/ZEP-0276.md), [ZEP-0277](../../zeps/ZEP-0277.md), [ZEP-0278](../../zeps/ZEP-0278.md), [ZEP-0279](../../zeps/ZEP-0279.md), [ZEP-0280](../../zeps/ZEP-0280.md), [ZEP-0281](../../zeps/ZEP-0281.md) |

## Mission

Keep the bundled standard library's hybrid of algebraic contracts and imperative core protocols
intentional and reviewable. One stated core execution protocol serves each concern; algebraic
contracts are facades or witnesses over that core; adapters bridge representations instead of
forming parallel functional and imperative ecosystems.

The policy text is
[design-document-31](../../design_documents/design-document-31_standard-library-paradigm-and-layering.md).
This workstream covers policy adoption and the migrations that align existing public surfaces with
it. Packages stay concern-based; a global functional/imperative package split is out of scope.

## Parts

| Part | ZEP | Scope | Depends on | Status | Shipped |
| --- | --- | --- | --- | --- | --- |
| 1 | [ZEP-0276](../../zeps/ZEP-0276.md) | Adopt the standard-library paradigm and layering policy | – | Draft | – |
| 2 | [ZEP-0277](../../zeps/ZEP-0277.md) | Consolidate collection fold and traversal layering around `Iterable`/`Iterator` and a pure `Foldable` facade | – | Draft | – |
| 3 | [ZEP-0278](../../zeps/ZEP-0278.md) | Remove `Peekable` from `zeron.function` and document `memoize`'s hidden cache | – | Draft | – |
| 4 | [ZEP-0279](../../zeps/ZEP-0279.md) | Add a value-level functional codec facade over `Encoder`/`Decoder` | – | Draft | – |
| 5 | [ZEP-0280](../../zeps/ZEP-0280.md) | Implement stream operators and terminals over the transducer, fold, and collector core | 1, 2, ZEP-0274, ZEP-0275 | Draft | – |
| 6 | [ZEP-0281](../../zeps/ZEP-0281.md) | Unify one-shot pull cursor lifecycles across `Stream` and `Generator` | 5 | Draft | – |

## Sequencing

Part 1 is the policy adoption and has no code impact. Parts 2, 3, and 4 are independent drafts:
collection fold/traversal consolidation, function-package cleanup, and the additive codec facade.
Part 5 follows the collector/transducer drafts [ZEP-0274](../../zeps/ZEP-0274.md) and
[ZEP-0275](../../zeps/ZEP-0275.md) as well as the collection layering in part 2. Part 6 depends on
the stream pipeline implementation in part 5 and keeps lifecycle consolidation separate because it
touches one-shot, scoped, and cleanup semantics. No part is assigned a release version; candidate
scope belongs to the active release plan.

## Out of scope

- Splitting the standard library into global functional and imperative package trees.
- Requiring all public operations to be expressed through typeclasses.
- Migrating `Encoder`/`Decoder` away from the streaming core or turning `CanonicalValue` into the
  canonical model.
- Replacing `Sink`/`Collector` with a `Parser` abstraction or adding a general parser core before
  one is separately designed.
- Forcing `Task` into a pure monad facade.
- Assigning release versions to drafts.
