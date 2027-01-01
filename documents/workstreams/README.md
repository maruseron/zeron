# Zeron Workstreams

Workstreams are the project's planning layer. They group related ZEPs by durable concern instead of
by a future version. A release is an event that may include parts from several workstreams; it is
not a container for unfinished scope. See [ZEP-0176](../zeps/ZEP-0176.md) for the process decision.

## Model

- A **workstream** has one stable slug, one folder, and one `README.md`.
- A **workstream** is a durable home for more than a one- or two-part concern; small concerns attach
  to an existing workstream instead of creating a new page.
- A **part** is an independently scoped, independently shippable slice with a stable workstream-local
  number.
- A **ZEP** records a design decision. ZEP numbers stay global and permanent in
  [`documents/zeps/`](../zeps/).
- A **release plan** is the temporary, release-scoped view of candidates and selected work. The
  active plan is [`documents/releases/current.md`](../releases/current.md); see
  [ZEP-0179](../zeps/ZEP-0179.md).
- A **release** records published artifacts. Historical releases are summarized in the release
  ledger below and in the [ZEP tracker](../zeps/ZEP.md).

Each workstream page owns its mission, scope, part table, dependencies, statuses, and ZEP links. This
central page owns only the cross-workstream rollup and the release ledger. There are no per-workstream
tracker files and no future version assignments.

Part statuses are `Draft`, `Accepted`, `Ready`, `Shipped`, and `Deferred`. Workstream statuses are
`Proposed`, `Active`, `Paused`, and `Complete`. A workstream can span releases, and a release can ship
only some of its parts.

## Workstream index

| Workstream | Status | Parts | Current focus |
| --- | --- | --- | --- |
| [Effect control and concurrency](effect-control/README.md) | Complete | 10 shipped | Released in `0.9.0`; no open parts |
| [Effect type safety and aliases](effect-type-simplification/README.md) | Active | 2 shipped, 3 draft, 1 deferred | Remove unsafe effect ancestry and add closed effect-row aliases; general transparent type aliases are deferred ([ZEP-0190](../zeps/ZEP-0190.md), [ZEP-0191](../zeps/ZEP-0191.md), [ZEP-0201](../zeps/ZEP-0201.md)); row-polymorphic derived witnesses ([ZEP-0099](../zeps/ZEP-0099.md)), canonical effect payloads ([ZEP-0177](../zeps/ZEP-0177.md)), and exact generic effect-variable propagation ([ZEP-0178](../zeps/ZEP-0178.md)) are drafted |
| [Failure forms and generic handlers](failure-forms/README.md) | Proposed | 1 accepted, 4 draft | Generic reusable effect handlers and factories accepted ([ZEP-0263](../zeps/ZEP-0263.md)); establish effects as active failure and `Result` as passive reification ([ZEP-0264](../zeps/ZEP-0264.md)), migrate the standard library ([ZEP-0265](../zeps/ZEP-0265.md)), remove the monadic pipe operators ([ZEP-0266](../zeps/ZEP-0266.md)), and unify runtime panic carriers ([ZEP-0262](../zeps/ZEP-0262.md)) |
| [Effectful iteration and push producers](push-producers/README.md) | Proposed | 3 draft | Explore one compositional protocol for pure, effectful, and asynchronous producers ([ZEP-0188](../zeps/ZEP-0188.md), [ZEP-0189](../zeps/ZEP-0189.md)) and one-shot streams ([ZEP-0197](../zeps/ZEP-0197.md)) |
| [Higher-kinded abstractions](higher-kinded-abstractions/README.md) | Proposed | 1 draft | Explore multiple varying type slots for category-like contracts ([ZEP-0192](../zeps/ZEP-0192.md)) |
| [Diagnostic usability](diagnostic-usability/README.md) | Active | 2 shipped, 1 draft | Contextual repair suggestions shipped in `0.11.0` ([ZEP-0193](../zeps/ZEP-0193.md)); the unified diagnostic record, machine-readable explanations, and lightweight checking shipped in `0.13.0` ([ZEP-0241](../zeps/ZEP-0241.md)); the functional migration model of scope degradation and machine reanalysis remains drafted ([ZEP-0258](../zeps/ZEP-0258.md)) |
| [Lint coverage and configuration](lint-coverage/README.md) | Active | 1 shipped | Expand advisory lint coverage with per-project and per-target levels ([ZEP-0221](../zeps/ZEP-0221.md)) |
| [Interactive REPL](interactive-repl/README.md) | Active | 6 shipped | Warning control, snippet session, execution agent, introspection, compiled standard-library reuse, and transcript validation ([ZEP-0194](../zeps/ZEP-0194.md)) |
| [Standard-library layering](standard-library-layering/README.md) | Proposed | 6 draft | Adopt a paradigm and layering policy for the bundled standard library ([ZEP-0276](../zeps/ZEP-0276.md)), then align collection fold/traversal ([ZEP-0277](../zeps/ZEP-0277.md)), function-package helpers ([ZEP-0278](../zeps/ZEP-0278.md)), functional codec values ([ZEP-0279](../zeps/ZEP-0279.md)), stream pipelines ([ZEP-0280](../zeps/ZEP-0280.md)), and one-shot cursor lifecycles ([ZEP-0281](../zeps/ZEP-0281.md)) |
| [Library breadth](library-breadth/README.md) | Active | 11 shipped, 2 draft | Ongoing standard-library surface for application development; initial parts shipped in `0.9.0`, wall-clock time shipped in `0.12.0` ([ZEP-0248](../zeps/ZEP-0248.md)), and filesystem and process breadth shipped in `0.13.0` ([ZEP-0249](../zeps/ZEP-0249.md), [ZEP-0250](../zeps/ZEP-0250.md)); accumulation-surface consolidation and collector-based transducers/folds are drafted ([ZEP-0274](../zeps/ZEP-0274.md), [ZEP-0275](../zeps/ZEP-0275.md)) |
| [Test infrastructure](test-infrastructure/README.md) | Active | 3 shipped | Per-test timing, JSON reports, and JSON diagnostics shipped in `0.10.0` ([ZEP-0175](../zeps/ZEP-0175.md)); the agent task evaluation harness shipped in `0.13.0` ([ZEP-0240](../zeps/ZEP-0240.md)) |
| [Model metadata and mapping](model-metadata/README.md) | Active | 1 shipped, 4 open | `MAPPING` clause annotations shipped in `0.10.0`; consumption and adapters await model-system coordination ([ZEP-0091](../zeps/ZEP-0091.md), [ZEP-0097](../zeps/ZEP-0097.md), [ZEP-0101](../zeps/ZEP-0101.md)) |
| [Scoped resources](scoped-resources/README.md) | Active | 22 shipped, 3 draft | `Self`, scoped values, receiver methods, and contract/extension forms shipped in `0.10.0` ([ZEP-0184](../zeps/ZEP-0184.md), [ZEP-0160](../zeps/ZEP-0160.md), [ZEP-0161](../zeps/ZEP-0161.md), [ZEP-0185](../zeps/ZEP-0185.md)); the version-1 generic rejection boundary and `once` shipped in `0.11.0` ([ZEP-0162](../zeps/ZEP-0162.md), [ZEP-0222](../zeps/ZEP-0222.md)); read-only single-slot and multi-element admissibility shipped in `0.11.0` ([ZEP-0202](../zeps/ZEP-0202.md), [ZEP-0223](../zeps/ZEP-0223.md)); scoped transformations, affine function parameters, mutable containers, origin joins, the equation and combination surface, `borrow` filtering, the standard-library admissibility surface, read-only views, and the one-shot `Stream`/`Iterator` lifetime surface shipped in `0.12.0` ([ZEP-0224](../zeps/ZEP-0224.md), [ZEP-0235](../zeps/ZEP-0235.md), [ZEP-0225](../zeps/ZEP-0225.md), [ZEP-0226](../zeps/ZEP-0226.md), [ZEP-0237](../zeps/ZEP-0237.md), [ZEP-0236](../zeps/ZEP-0236.md), [ZEP-0227](../zeps/ZEP-0227.md), [ZEP-0238](../zeps/ZEP-0238.md), [ZEP-0197](../zeps/ZEP-0197.md)); the shape-stable index and snapshot surface remains drafted ([ZEP-0234](../zeps/ZEP-0234.md)); the 1.0 resource contract shipped in `0.13.0` ([ZEP-0214](../zeps/ZEP-0214.md)); qualified constructors shipped in `0.13.0` ([ZEP-0252](../zeps/ZEP-0252.md)); receiver-context contract variants shipped in `0.13.0` ([ZEP-0253](../zeps/ZEP-0253.md)); class-level constructor result guarantees for `once`, `scoped`, and `scoped once` shipped in `0.13.0` ([ZEP-0259](../zeps/ZEP-0259.md)); affine `Applicative` and receiverless constructor variants are drafted ([ZEP-0267](../zeps/ZEP-0267.md)); shared default bodies for contract variants are drafted ([ZEP-0273](../zeps/ZEP-0273.md)) |
| [Continuation tooling](continuation-tooling/README.md) | Proposed | 2 open | Portable continuation backend and debug metadata ([ZEP-0172](../zeps/ZEP-0172.md), [ZEP-0173](../zeps/ZEP-0173.md)) |
| [Java interop](java-interop/README.md) | Active | 1 shipped, 1 draft | Local Java source compilation shipped in `0.13.0` for project builds ([ZEP-0247](../zeps/ZEP-0247.md)); remaining interop inventory stays open ([ZEP-0149](../zeps/ZEP-0149.md)) |
| [Bytecode quality and optimization](bytecode-quality/README.md) | Active | 5 shipped, 7 draft | Quality baseline and local cleanup ([ZEP-0095](../zeps/ZEP-0095.md)) and the Zeron-aware bytecode inspector ([ZEP-0246](../zeps/ZEP-0246.md)) shipped in `0.13.0`; earlier shipped emission work covers `Unit`-as-`void`, lambda and shape emission, direct evidence inlining, primitive specialization, witness-interface evidence, bootstrap runtime, hidden anonymous values, and match/instance dispatch; remaining optimization parts are drafted ([ZEP-0096](../zeps/ZEP-0096.md), [ZEP-0180](../zeps/ZEP-0180.md), [ZEP-0181](../zeps/ZEP-0181.md), [ZEP-0182](../zeps/ZEP-0182.md), [ZEP-0183](../zeps/ZEP-0183.md), [ZEP-0187](../zeps/ZEP-0187.md), [ZEP-0198](../zeps/ZEP-0198.md), [ZEP-0199](../zeps/ZEP-0199.md), [ZEP-0200](../zeps/ZEP-0200.md), [ZEP-0203](../zeps/ZEP-0203.md)) |
| [Static newtype verification](static-verification/README.md) | Active | 11 shipped | Fact IR, checked construction, and comparison/refined-type facts shipped in `0.10.0` ([ZEP-0138](../zeps/ZEP-0138.md), [ZEP-0139](../zeps/ZEP-0139.md), [ZEP-0140](../zeps/ZEP-0140.md)); sound call invalidation ([ZEP-0195](../zeps/ZEP-0195.md)) and derived deep immutability ([ZEP-0196](../zeps/ZEP-0196.md)) shipped in `0.11.0`; predicate functions ([ZEP-0141](../zeps/ZEP-0141.md)), interval and difference-bound facts ([ZEP-0142](../zeps/ZEP-0142.md)), range-loop facts ([ZEP-0143](../zeps/ZEP-0143.md)), and parameter refinements ([ZEP-0144](../zeps/ZEP-0144.md)) shipped in `0.12.0` (stages 1–6; follow-ups deferred); return refinements ([ZEP-0256](../zeps/ZEP-0256.md)) and checked immutable class declarations ([ZEP-0260](../zeps/ZEP-0260.md)) shipped in `0.13.0` |
| [Language ergonomics](language-ergonomics/README.md) | Active | 6 shipped, 2 rejected, 4 draft | Aggregate literal construction and aggregate patterns shipped in `0.12.0` ([ZEP-0229](../zeps/ZEP-0229.md), [ZEP-0230](../zeps/ZEP-0230.md)); newly attached drafts cover unchecked casts ([ZEP-0089](../zeps/ZEP-0089.md)), the unified namespace and extension container ([ZEP-0145](../zeps/ZEP-0145.md)), existential let-binders ([ZEP-0239](../zeps/ZEP-0239.md)), and provider-qualified invocation ([ZEP-0255](../zeps/ZEP-0255.md)) |
| [Witness coherence](witness-coherence/README.md) | Active | 3 shipped | Canonical evidence capture for `HashMap` and the collections shipped in `0.12.0` ([ZEP-0231](../zeps/ZEP-0231.md)); evidence-indexed type parameters ([ZEP-0232](../zeps/ZEP-0232.md)) and evidence-indexed collection adoption ([ZEP-0233](../zeps/ZEP-0233.md)) shipped in `0.13.0` |
| [Pattern matching and destructuring](pattern-matching/README.md) | Active | 3 shipped, 2 draft | Sound class-pattern totality, direct class roots, and public patterns in member discovery ([ZEP-0216](../zeps/ZEP-0216.md)); uniform effect handling in `match` with scrutinee-only protection and abortive/tail-resumptive effect cases ([ZEP-0251](../zeps/ZEP-0251.md)) and typed resume-token case arguments ([ZEP-0261](../zeps/ZEP-0261.md)) shipped in `0.13.0`; drafted closed taxonomies through intermediate sum types ([ZEP-0268](../zeps/ZEP-0268.md)) and sealed contract hierarchies ([ZEP-0269](../zeps/ZEP-0269.md)) |
| [Value semantics and representation](value-semantics/README.md) | Proposed | 3 draft | Establish identity-free value semantics for products, sums, newtypes, and data classes ([ZEP-0270](../zeps/ZEP-0270.md)), explicit behavior-bearing `value class` declarations ([ZEP-0271](../zeps/ZEP-0271.md)), and a future JDK 28/Valhalla value-class backend with representation-independent metadata and ABI policy ([ZEP-0272](../zeps/ZEP-0272.md)) |
| [Numeric surface](numeric-surface/README.md) | Active | 2 shipped, 5 open | Literal stabilization and the suffix-provider foundation are implemented; contextual construction, units, newtype suffixes, heterogeneous operators, and widening remain open ([ZEP-0217](../zeps/ZEP-0217.md), [ZEP-0218](../zeps/ZEP-0218.md), [ZEP-0075](../zeps/ZEP-0075.md), [ZEP-0074](../zeps/ZEP-0074.md), [ZEP-0044](../zeps/ZEP-0044.md), [ZEP-0045](../zeps/ZEP-0045.md), [ZEP-0046](../zeps/ZEP-0046.md)) |
| [Operator capabilities](operator-capabilities/README.md) | Active | 2 shipped | One capability per operator symbol, plus indexing capabilities that the bundled collections implement ([ZEP-0219](../zeps/ZEP-0219.md), [ZEP-0220](../zeps/ZEP-0220.md)) |
| [Lambda inference](lambda-inference/README.md) | Active | 1 shipped | Capability operator inference and callable-parameter inference for immutable local `let` lambdas ([ZEP-0228](../zeps/ZEP-0228.md)) |
| [Dependency and build model](dependency-build-model/README.md) | Proposed | 5 draft | Library identity, lockfile resolution, incremental builds, reproducibility, and migration ([ZEP-0206](../zeps/ZEP-0206.md), [ZEP-0207](../zeps/ZEP-0207.md), [ZEP-0208](../zeps/ZEP-0208.md), [ZEP-0209](../zeps/ZEP-0209.md), [ZEP-0210](../zeps/ZEP-0210.md)) |
| [Toolchain and distribution](toolchain-distribution/README.md) | Proposed | 11 draft | Distribution, language-server workspaces, performance gates, debugging, security, self-describing agent surfaces, headless query service, resident daemon, MCP adapter, generated standard-library reference, and the 1.0 compatibility contract ([ZEP-0204](../zeps/ZEP-0204.md), [ZEP-0211](../zeps/ZEP-0211.md), [ZEP-0212](../zeps/ZEP-0212.md), [ZEP-0213](../zeps/ZEP-0213.md), [ZEP-0215](../zeps/ZEP-0215.md), [ZEP-0242](../zeps/ZEP-0242.md), [ZEP-0243](../zeps/ZEP-0243.md), [ZEP-0244](../zeps/ZEP-0244.md), [ZEP-0245](../zeps/ZEP-0245.md), [ZEP-0159](../zeps/ZEP-0159.md), [ZEP-0205](../zeps/ZEP-0205.md)) |

ZEPs that are not listed here remain ordinary unscheduled proposals in the [ZEP tracker](../zeps/ZEP.md).
They can join a workstream when a part is recorded for them.

The durable conditions a series must satisfy before it is declared ready are recorded in
[`documents/readiness/`](../readiness/README.md). Readiness gates do not select release scope; the
active release plan does.

## Release plans

The active [release plan](../releases/current.md) owns candidate and selected release scope, the
release theme, cross-workstream dependencies, and release-local tasks. It does not change workstream
part status. A candidate is not selected until its part is `Ready` and its dependencies are
satisfied. See [ZEP-0179](../zeps/ZEP-0179.md) for the process.

## Release ledger

The ledger records what shipped. It does not assign future versions. Releases before the workstream
model are recorded as legacy release sets and link to their detailed ZEP history. Published release
plans are archived under [`documents/releases/`](../releases/) and are linked from the corresponding
row when available.

| Release | Date | Workstream parts | Notes |
| --- | --- | --- | --- |
| `0.13.0` | 2026-12-29 | Library breadth parts 10–11; Java interop part 2; bytecode quality parts 1 and 12; scoped resources parts 9 and 21–23; static verification parts 10–11; diagnostic usability part 2; witness coherence parts 2–3; pattern matching parts 2–3; test infrastructure part 3 | 17 ZEPs shipped across 17 workstream parts; [archived release plan](../releases/0.13.0.md); [ZEP release record](../zeps/ZEP.md) |
| `0.12.0` | 2026-12-22 | Scoped resources parts 7, 12–15, and 17–20; static verification parts 4–7; language ergonomics parts 7–8; witness coherence part 1; library breadth part 9 | 17 ZEPs shipped across 17 workstream parts; [archived release plan](../releases/0.12.0.md); [ZEP release record](../zeps/ZEP.md) |
| `0.11.0` | 2026-12-10 | Effect type safety parts 1–2; diagnostic usability part 1; scoped resources parts 5, 6, 8, 10, and 11; pattern matching part 1; numeric surface parts 6–7; operator capabilities parts 1–2; lambda inference part 1; lint coverage part 1; static verification parts 8–9; interactive REPL parts 1–6; bytecode quality parts 6, 8, and 9 | 21 ZEPs shipped across 26 parts; [archived release plan](../releases/0.11.0.md); [ZEP release record](../zeps/ZEP.md) |
| `0.10.0` | 2026-12-02 | Scoped resources parts 1–4; model metadata part 2; language ergonomics parts 1, 3, 5, and 6; test infrastructure part 2; static verification parts 1–3 | 13 ZEPs shipped; [archived release plan](../releases/0.10.0.md); [ZEP release record](../zeps/ZEP.md) |
| `0.9.0` | 2026-11-25 | Effect control parts 1–10; library breadth parts 1–8; test infrastructure part 1 | 19 ZEPs; [release record](../zeps/ZEP.md#090--effect-control-and-response-typing) |
| `0.8.0` | 2026-11-20 | Legacy release set | 25 ZEPs; [release record](../zeps/ZEP.md#080--normalization-and-nominal-implementation) |
| `0.7.0` | 2026-11-14 | Legacy release set | 15 ZEPs; [release record](../zeps/ZEP.md#070--type-identity-reification-and-type-bounds) |
| `0.6.0` | — | Legacy release set | 25 ZEPs; [tracker](../zeps/ZEP.md) |

## Creating a workstream

A workstream is a durable home, not a container for a single proposal. Create a new workstream only
when the concern already has, or is credibly expected to grow to, more than two independently
shippable parts.

Do not create a workstream for a one- or two-part concern: it adds a permanent page without adding
durable planning value, and it makes the index noisy. Record the ZEP as usual and attach it as a
numbered part of an existing workstream whose mission fits. Contained type-checking, inference,
literal, and contract smoothing belongs to [language ergonomics](language-ergonomics/README.md);
numeric literals and operators belong to [numeric surface](numeric-surface/README.md); pattern
semantics and coverage belong to [pattern matching](pattern-matching/README.md). If no existing
workstream fits, the ZEP may remain outside the workstream layer.

This applies to new pages. Existing small workstream pages remain valid, and their parts may be
folded into a fitting concern when the page is next touched. See
[ZEP-0176](../zeps/ZEP-0176.md#workstream-creation-threshold) for the process decision.

## Maintaining a workstream

When adding or changing work:

1. Add the ZEP to the part table, or create a new numbered part if the slice is independently
   shippable.
2. Update the part status and dependency notes in the workstream page.
3. Update the central index rollup and current focus when they change.
4. Keep the ZEP tracker's proposal status current; do not assign a future release version there.
5. Nominate release candidates through [`documents/releases/current.md`](../releases/current.md),
   not by adding a release column to the workstream part table.
6. At release time, mark shipped parts and ZEP rows with the published version and add the ledger
   entry.

Use `Ready` only when implementation is complete and dependencies are satisfied. Use `Shipped` only
after the release is published.
