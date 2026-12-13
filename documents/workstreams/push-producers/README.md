# Effectful Iteration and Push Producers

| Field | Value |
| --- | --- |
| Status | Proposed |
| ZEPs | [ZEP-0188](../../zeps/ZEP-0188.md), [ZEP-0189](../../zeps/ZEP-0189.md), [ZEP-0197](../../zeps/ZEP-0197.md) |

## Mission

Explore a unified iteration and production model in which pure, effectful, and asynchronous sources
compose without separate function colors or parallel collection ecosystems. Keep the existing pure
iteration design authoritative until the proposals resolve the effect-row, handler-scope, and
lifecycle questions.

## Parts

| Part | ZEP | Scope | Depends on | Status | Shipped |
| --- | --- | --- | --- | --- | --- |
| 1 | [ZEP-0188](../../zeps/ZEP-0188.md) | Explore a unified effect-aware iteration and stream protocol | — | Draft | — |
| 2 | [ZEP-0189](../../zeps/ZEP-0189.md) | Explore effectful and asynchronous push producers on the shared protocol | 1 | Draft | — |
| 3 | [ZEP-0197](../../zeps/ZEP-0197.md) | One-shot stream pipelines, terminal-close semantics, and extension operators | — | Accepted | — |

## Sequencing

Part 1 establishes the protocol boundary and the requirement that pure sources remain the empty-row
case of ordinary functions. Part 2 depends on that exploration because producer effects, delivery,
and lifecycle must compose with the shared protocol rather than create a separate API family. Part 3
narrows the current `Stream` to one-shot, terminal-closing consumption ahead of the unified protocol,
so it can land independently of parts 1 and 2 while staying compatible with their direction. Part 3's
design was accepted on 2026-12-12: terminal-only consumption is the first slice, `IterableOnce` with
`for` is a follow-up, `close` stays effect-free while `dispose`/`cancel` report cleanup failure, and
every pipeline-building or terminal operator is `once` with only inspection marked `borrow`. Parts 1
and 2 remain Draft; no part assigns implementation scope or a release.

## Out of scope

- Reopening or changing the current iteration policy before a proposal is accepted.
- A new async/suspend function category.
- A complete reactive-programming or event-processing library.
- Replacing structured concurrency, `Task`, or the existing generator implementation.

