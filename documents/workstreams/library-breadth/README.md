# Library Breadth

| Field | Value |
| --- | --- |
| Status | Active |
| ZEPs | [ZEP-0066](../../zeps/ZEP-0066.md), [ZEP-0067](../../zeps/ZEP-0067.md), [ZEP-0152](../../zeps/ZEP-0152.md), [ZEP-0153](../../zeps/ZEP-0153.md), [ZEP-0154](../../zeps/ZEP-0154.md), [ZEP-0155](../../zeps/ZEP-0155.md), [ZEP-0156](../../zeps/ZEP-0156.md), [ZEP-0157](../../zeps/ZEP-0157.md), [ZEP-0248](../../zeps/ZEP-0248.md), [ZEP-0249](../../zeps/ZEP-0249.md), [ZEP-0250](../../zeps/ZEP-0250.md), [ZEP-0274](../../zeps/ZEP-0274.md), [ZEP-0275](../../zeps/ZEP-0275.md) |

## Mission

Guarantee a standard-library surface reasonable for an application language without widening compiler
or runtime semantics. Library breadth is an ongoing concern: new capabilities are additive,
independently useful, and validated against the existing build and API index. Shipped parts
establish the current surface; additional capabilities and coverage gaps continue as new numbered
parts of this workstream.

## Parts

| Part | ZEP | Scope | Depends on | Status | Shipped |
| --- | --- | --- | --- | --- | --- |
| 1 | [ZEP-0066](../../zeps/ZEP-0066.md) | TOML parser | — | Shipped | `0.9.0` |
| 2 | [ZEP-0067](../../zeps/ZEP-0067.md) | XML parser | — | Shipped | `0.9.0` |
| 3 | [ZEP-0152](../../zeps/ZEP-0152.md) | Random generation and shuffling | — | Shipped | `0.9.0` |
| 4 | [ZEP-0153](../../zeps/ZEP-0153.md) | Descriptive statistics | — | Shipped | `0.9.0` |
| 5 | [ZEP-0154](../../zeps/ZEP-0154.md) | Ordered collections | — | Shipped | `0.9.0` |
| 6 | [ZEP-0155](../../zeps/ZEP-0155.md) | Binary buffers and encodings | — | Shipped | `0.9.0` |
| 7 | [ZEP-0156](../../zeps/ZEP-0156.md) | Text formatting and regular expressions | — | Shipped | `0.9.0` |
| 8 | [ZEP-0157](../../zeps/ZEP-0157.md) | Collection building APIs | — | Shipped | `0.9.0` |
| 9 | [ZEP-0248](../../zeps/ZEP-0248.md) | Minimal wall-clock `Timestamp` and `WallClock` | — | Shipped | `0.12.0` |
| 10 | [ZEP-0249](../../zeps/ZEP-0249.md) | Filesystem metadata, mutation, temporary paths, symlinks, binary I/O, and writer modes | 9 | Shipped | `0.13.0` |
| 11 | [ZEP-0250](../../zeps/ZEP-0250.md) | Subprocess execution, process handles, environment snapshots, and argument access | – | Shipped | `0.13.0` |
| 12 | [ZEP-0274](../../zeps/ZEP-0274.md) | Unified collection accumulation and builder capabilities | – | Draft | – |
| 13 | [ZEP-0275](../../zeps/ZEP-0275.md) | Collector-based transducers and read-only folds | 12 | Draft | – |

The parts were independent and shipped together in `0.9.0` to avoid repeated release overhead.
Later standard-library additions belong here as new numbered parts; they do not require a separate
workstream.

## Current focus

Parts 1–8 shipped in `0.9.0`. Part 9 shipped in `0.12.0`: minimal wall-clock `Timestamp`
and `WallClock` advanced the standard-library API version to 33. Parts 10–11 shipped in `0.13.0`:
filesystem breadth and process breadth advance the standard-library API version to 34. Filesystem
metadata depends on the wall-clock `Timestamp`; process work does not. Parts 12–13 are drafted:
part 12 consolidates the overlapping accumulation and builder surfaces, and part 13 builds
collector-based transducers and read-only folds on the consolidated collector protocol.
