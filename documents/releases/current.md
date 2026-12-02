# Release Plan: 0.10.0

| Field | Value |
| --- | --- |
| Target version | `0.10.0` (working target; not assigned to any part) |
| Status | Scope frozen |
| Theme | Model metadata, scoped resources, language ergonomics, static verification, and test reporting |
| Release lead | — |
| Last reviewed | 2026-12-02 |

This plan records release-scoped intent only. Workstream pages own part status and dependencies; the
[ZEP tracker](../zeps/ZEP.md) owns proposal status and published history. A candidate is not a
commitment to ship. See [ZEP-0179](../zeps/ZEP-0179.md) and the [release-plan policy](./README.md).

## Candidates

| Part | ZEP | Workstream | Next gate | Depends on | Owner | Last reviewed | Disposition |
| --- | --- | --- | --- | --- | --- | --- | --- |
| scoped-resources 1 | [ZEP-0184](../zeps/ZEP-0184.md) | [Scoped resources](../workstreams/scoped-resources/README.md) | — | — | — | 2026-12-02 | Selected |
| scoped-resources 2 | [ZEP-0160](../zeps/ZEP-0160.md) | [Scoped resources](../workstreams/scoped-resources/README.md) | — | scoped-resources 1 | — | 2026-12-02 | Selected |
| scoped-resources 3 | [ZEP-0161](../zeps/ZEP-0161.md) | [Scoped resources](../workstreams/scoped-resources/README.md) | — | scoped-resources 1–2 | — | 2026-12-02 | Selected |
| scoped-resources 4 | [ZEP-0185](../zeps/ZEP-0185.md) | [Scoped resources](../workstreams/scoped-resources/README.md) | — | scoped-resources 1–3 | — | 2026-12-02 | Selected |
| model-metadata 2 | [ZEP-0097](../zeps/ZEP-0097.md) | [Model metadata](../workstreams/model-metadata/README.md) | — | — | — | 2026-12-02 | Selected |
| language-ergonomics 1 | [ZEP-0163](../zeps/ZEP-0163.md) | [Language ergonomics](../workstreams/language-ergonomics/README.md) | — | — | — | 2026-12-02 | Selected |
| language-ergonomics 3 | [ZEP-0168](../zeps/ZEP-0168.md) | [Language ergonomics](../workstreams/language-ergonomics/README.md) | — | — | — | 2026-12-02 | Selected |
| language-ergonomics 5 | [ZEP-0186](../zeps/ZEP-0186.md) | [Language ergonomics](../workstreams/language-ergonomics/README.md) | — | — | — | 2026-12-02 | Selected |
| language-ergonomics 6 | [ZEP-0170](../zeps/ZEP-0170.md) | [Language ergonomics](../workstreams/language-ergonomics/README.md) | — | — | — | 2026-12-02 | Selected |
| test-infrastructure 2 | [ZEP-0175](../zeps/ZEP-0175.md) | [Test infrastructure](../workstreams/test-infrastructure/README.md) | — | test-infrastructure 1 (shipped) | — | 2026-12-02 | Selected |
| static-verification 1 | [ZEP-0138](../zeps/ZEP-0138.md) | [Static verification](../workstreams/static-verification/README.md) | — | — | — | 2026-12-02 | Selected |
| static-verification 2 | [ZEP-0139](../zeps/ZEP-0139.md) | [Static verification](../workstreams/static-verification/README.md) | — | static-verification 1 | — | 2026-12-02 | Selected |
| static-verification 3 | [ZEP-0140](../zeps/ZEP-0140.md) | [Static verification](../workstreams/static-verification/README.md) | — | static-verification 1 | — | 2026-12-02 | Selected |

All 13 candidates are implemented and `Ready` with satisfied dependencies, and all were selected at
the scope freeze on 2026-12-02. Scoped-resources parts 1–4 are the `Self`, scoped-value
attribute, class receiver, and contract/extension layers. Part 5 is `Accepted` and is not a candidate
here: it was dropped from this plan on 2026-12-02 because further standard-library entry points are
still missing. Model-metadata part 2 is `MAPPING`; parts 1 and 3 were dropped from this plan on
2026-12-02 because they need coordination with the model system. Static-verification parts 1–3 are
the fact IR, checked construction, and comparison facts; part 2 depends on part 1's IR and evaluator,
and part 3 depends on part 1's fact IR. Test-infrastructure part 2 builds on the shipped test split
and adds reporting rather than a new test model. Language-ergonomics parts 1, 3, 5, and 6 are
independent smoothing changes.

## Selected scope

All 13 candidates entered selected scope at the scope freeze on 2026-12-02. Every selected part is
`Ready` and every dependency is satisfied:

- **Scoped resources 1–4** ([ZEP-0184](../zeps/ZEP-0184.md), [ZEP-0160](../zeps/ZEP-0160.md),
  [ZEP-0161](../zeps/ZEP-0161.md), [ZEP-0185](../zeps/ZEP-0185.md)) — a dependency-ordered
  chain through the `Self` marker, scoped values, class receivers, and contracts/extensions.
- **Model metadata 2** ([ZEP-0097](../zeps/ZEP-0097.md)) — `MAPPING` clause annotations.
- **Language ergonomics 1, 3, 5, and 6** ([ZEP-0163](../zeps/ZEP-0163.md),
  [ZEP-0168](../zeps/ZEP-0168.md), [ZEP-0186](../zeps/ZEP-0186.md),
  [ZEP-0170](../zeps/ZEP-0170.md)) — four independent smoothing changes.
- **Test infrastructure 2** ([ZEP-0175](../zeps/ZEP-0175.md)) — reporting and timing, depending on
  the shipped part 1.
- **Static verification 1–3** ([ZEP-0138](../zeps/ZEP-0138.md),
  [ZEP-0139](../zeps/ZEP-0139.md), [ZEP-0140](../zeps/ZEP-0140.md)) — a dependency-ordered
  chain through the fact IR, checked construction, and comparison facts.

The selected subset is the full complement of `Ready` candidates: each workstream's selected slice
ends at its last `Ready` part, so no selected part reaches into `Draft` or `Accepted` work. Selection
does not assign `0.10.0` to any part; the ZEP tracker rows remain `Unscheduled` until publication.

## Dependencies and risks

- The full 13-part slate is selected. The release is small in feature count but spans five
  workstreams, so the main risk is review and stabilization bandwidth rather than incomplete work:
  every selected part is implemented and `Ready`, and each workstream's selected slice is complete
  through its last ready part.
- Scoped-resources parts 1–4 are implemented and `Ready`: `Self`, the scoped value attribute with sealing and
  escape checking, and class `scoped fn` / `scoped mut fn` receiver methods with `scoped Self`
  results. Part 4 is the implemented contract/default/override/extension layer. Part 5 is the
  resource block; its compiler surface and the `File.read` entry point are implemented, but further
  standard-library entry points are missing, so it is outside this plan. Generic and container
  scoping (ZEP-0162) is outside this plan.
- Model-metadata part 3’s core no longer depends on part 1: `via` names values rather than
  annotations. Only its reuse of adapters in serialization derivation waits for the annotation
  model.
- Static-verification parts 1–3 are implemented and selected. Part 2 normalizes through part 1's
  IR and evaluator, and part 3 (ZEP-0140) depends on part 1's fact IR and adds comparison and
  refined-type flow facts.
- Test-infrastructure part 2 builds on the shipped test split and adds reporting rather than a new
  test model.
- Language-ergonomics part 5 (`ZEP-0186`) is syntax-only and independent. It is implemented
  across the operators, placeholder stages, and function stages in the grammar, scanner, parser,
  resolver, lowering, formatter, highlighter, and tests, including the receiver-omitted `Type::member`
  and `Type.member(args)` stage forms. It adds a fourth language-ergonomics candidate without a new
  runtime or type-system subsystem.
- Language-ergonomics part 6 (`ZEP-0170`) is implemented as an advisory warning for
  comprehension-shaped concrete `Stream` targets in `do` blocks, with warning coverage in
  `DoNotationTest`. It is independent of part 5 and adds no runtime or lowering change.
- Excluded this pass: the broad bytecode-quality program, the portable continuation backend, the Java
  interop inventory, and the later generic scoped layer. These need splitting or earlier
  dependencies before they are credible release candidates. The numeric-surface parts are deferred by
  priority, not readiness; see Dropped or deferred.
- Part 1 raises the API-index schema to 18 for the contract `Self` result marker. Scoped signature
  flags in parts 2–4 must reuse schema 18 rather than increment it again in this release cycle. The
  standard-library API version remains unchanged unless a bundled signature adopts `Self`.

## Release engineering

| Task | Owner | Status | Notes |
| --- | --- | --- | --- |
| Release notes | — | Complete | Dated 0.10.0 entry summarizes selected parts and records index/API migration. |
| Project version bump | — | Complete | Maven artifact version set to `0.10.0` following [ZEP-0012](../zeps/ZEP-0012.md). |
| API-index and standard-library version check | — | Complete | API-index schema 20 and standard-library API 24; each advanced once this cycle. |
| Packaging and launcher smoke tests | — | Complete | `scripts/release.ps1` passed the Maven and standard-library suites, launcher smoke tests, archive checks, and SHA-256 generation. |
| Migration and documentation review | — | Complete | User-facing changes and version migration are documented in the guide and release notes. |

## Dropped or deferred

- language-ergonomics 2 ([ZEP-0167](../zeps/ZEP-0167.md)) — dropped 2026-11-27. The design was
  rejected: requirements inferred from declaration bodies cannot capture escape, identity, or
  stability assumptions, and the motivating signatures already work through declared markers.
- language-ergonomics 4 ([ZEP-0085](../zeps/ZEP-0085.md)) — dropped 2026-11-27. Rejected: a read-only
  inference default makes capability a property of the binding site, breaks the shipped builder and
  iterator surfaces, and silently drops the view when a binding is copied.
- numeric-surface 1–3 ([ZEP-0075](../zeps/ZEP-0075.md), [ZEP-0074](../zeps/ZEP-0074.md), and
  [ZEP-0044](../zeps/ZEP-0044.md)) — dropped 2026-11-27. Not rejected: low-priority, back-burner
  proposals that mostly add construction conveniences rather than language power. Parts 1–3 share a
  literal-resolution and suffix model, so they are cheaper to design together outside a release
  cycle.
- interactive-repl 1 ([ZEP-0194](../zeps/ZEP-0194.md)) — dropped 2026-12-02. The workstream is a
  five-part effort spanning diagnostics, a session model, a subprocess agent, introspection, and
  transcript validation; that is too large for this slate. The design stays accepted in the
  workstream, and its parts can be re-nominated at a later checkpoint.
- scoped-resources 5 ([ZEP-0158](../zeps/ZEP-0158.md)) — dropped 2026-12-02. Its compiler surface and
  the `File.read` entry point are implemented, but the remaining standard-library entry points for
  readers, writers, and other `Disposable` values are not. The part is `Accepted`; retake it in a
  later plan once those entry points ship.
- model-metadata 1 ([ZEP-0091](../zeps/ZEP-0091.md)) and model-metadata 3 ([ZEP-0101](../zeps/ZEP-0101.md))
  — dropped 2026-12-02. Both change how the model system consumes metadata: annotation consumption
  adds contract `from` bindings and emitted values, and representation adapters add `via`, converter
  evidence, and generated field operations. They need coordination with ZEP-0079, ZEP-0092, ZEP-0093,
  and the factory work in ZEP-0102 before they are credible release candidates. The designs stay
  accepted in the workstream, and part 2 (`MAPPING`) is selected in this plan.

## Publishing checklist

- [x] Selected parts are `Ready` and dependencies are satisfied.
- [ ] Release notes and migration guidance are complete.
- [ ] Project, API-index, and standard-library versions are checked.
- [x] `scripts/release.ps1` completes and produces the expected archives.
- [ ] Workstream parts are marked `Shipped`.
- [ ] The release-ledger row and ZEP tracker rows match the published version.
- [ ] This plan is archived as `0.10.0.md` and `current.md` is reset to planning.
