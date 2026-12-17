# Blog Post Ideas: The Zeron Implementation Journey

Working list of candidate posts on language design and the Zeron implementation
journey. Each entry has a hook, the underlying design tension, and the repo
artifacts to mine when drafting.

## 0. The immutability story (anchor post / two-part arc)

**Titles:** "Why `Stable<T>` couldn't be checked" → "What we can prove instead";
or "Mutation, aliases, and the promise we couldn't keep."

**Why it's strong:** it has all three ingredients of a good implementation-journey
post — a failed abstraction (`Stable<T>`), a concrete adversarial mechanism
(aliases), and a principled retreat (a derived, observational property).

Suggested two-part framing:

1. **Why `Stable<T>` couldn't be checked** — `ZEP-0014` (Rejected): a shallow
   immutable view is not evidence that reachable state is stable when mutable
   aliases exist. `&T` grants permission to mutate; it does not prove exclusive
   access. This is what Java language architects were complaining about for so
   long about escaping.
2. **What we can prove instead** — `ZEP-0195` (sound flow-fact invalidation
   across calls) and `ZEP-0196` (compiler-derived deep immutability): a type is
   deeply immutable when no code can change observable state after construction
   and no mutable view escapes — derived from declarations and construction
   rules, not asserted by callers. Includes the greatest-fixpoint treatment of
   recursive types, the syntactic construction window, conservative exclusion
   of `&`-exposing members, and `admits immutable` as a check against derived
   facts. Also cover the remaining work: no deep-copy-on-construction yet, no
   freeze, no `Send`/`Sync`-style shareability, open contracts conservatively
   excluded.

**Transferable lesson:** syntactic read-only views are unsound evidence in an
aliasing language; the honest compromise is a derived deep property with a
narrow, well-defined guarantee, plus an explicit frontier of what is still open.

**Artifacts:** `ZEP-0014`, `ZEP-0195`, `ZEP-0196`, `design-document-04_mutability.md`,
`design-document-17_structural-equality-and-hashing.md`.

## 1. Agentic ergonomics as a first-class toolchain surface

**Why it's interesting:** an emergent language has no installed base of priors,
and agents are how many people will first touch it. The thesis is not "we added
JSON" — it is that discoverability and repairability for non-human users are
toolchain design surfaces.

Angles:

- **First contact is a discovery problem.** `zeron help --json` as a one-step
  canonical manifest generated from the command registry so docs can't drift
  from the parser (`ZEP-0242`) — same single-source-of-truth theme as
  diagnostics.
- **The priors problem.** Agents apply habits from Rust/Java/TS; a short curated
  guidance block in setup correction matters because advisory lints arrive too
  late. What does "bundled language guidance" for agents look like?
- **One semantic core, many adapters.** LSP, CLI queries, daemon, and MCP all
  sit on a headless, protocol-independent query service instead of four
  divergent implementations (`ZEP-0243`). Editor tooling as an API first, LSP as
  an adapter.
- **The design tension.** Making the toolchain machine-legible without ruining
  human `--help` or coupling to one vendor's config format; resident daemon and
  session model (`ZEP-0244`); MCP adapter (`ZEP-0245`); unified machine-readable
  diagnostic record (`ZEP-0241`).
- **Bigger essay angle:** "Ergonomics is a language feature, and its user is
  increasingly not human" — optimizing for discoverability and repairability
  rather than familiarity.

**Note:** based on `ZEP-0241`–`ZEP-0245`; may also draw on the separate
discussion about agentic ergonomics not captured in the repo.

## 2. Removing a feature for soundness: effect subtyping

**Hook:** we deleted `under`. Effect hierarchies look obviously desirable until
composed with response-typed effects and one-shot continuations: a parent effect
and child effect can have different `responds` types, so a handler selected
through the parent view can resume with a value the child's perform site cannot
accept — a runtime failure in a statically accepted program.

Other costs: row canonicalization and subeffect inclusion with transitive
ancestry, handler coverage/exhaustiveness across separately compiled libraries,
payload projection, generic applied ancestry.

**Resolution:** exact effect identity plus named effect-row aliases
(`ZEP-0191`) for the common grouping use case.

**Transferable lesson:** feature cost lives in the interactions, not the feature;
aliases are often a better 80% answer than subtyping. Also a good "what we chose
not to build" story.

**Artifacts:** `ZEP-0190`, `ZEP-0191`, `ZEP-0005`, `ZEP-0118`.

## 3. Algebraic effects on the JVM, and the moment `raise` died for `perform`

Two complementary angles:

- **The semantic journey:** typed raised effects (`design-document-13`) through
  named and first-class handlers, response-typed effects, deep handlers,
  one-shot continuations, loom-backed continuations, and cancellation. Why the
  vocabulary moved from exceptions to `perform`/`handle`, and what a handler
  type like `R ~> {E1, E2}` buys you.
- **Erased runtime, precise types:** exact applied identity for generic effects
  through a payload-carried `ZEP-0015` descriptor despite JVM erasure.

**Artifacts:** `design-document-13_typed-raised-effects.md`,
`design-document-21_suspendable-effects-and-one-shot-continuations.md`,
`ZEP-0118`, `ZEP-0119`, `ZEP-0190`.

## 4. Lifetimes without a lifetime system: `scoped`, `once`, `borrow`

**Core design bet:** `scoped` and `once` are declaration attributes with flow
consequences, not type constructors. Same JVM descriptor, no wrapper, no subtype
edge, no variance algebra; non-escape is a property of the binding, at-most-once
a property of the use.

**Honest costs:** sealing is conservative, origins don't join freely, and
container-level admissibility (`admits scoped` / `admits once`) plus joins and
equations had to arrive later.

**Natural contrast with the immutability post:** both ask what a compiler can
prove soundly without ownership.

**Title ideas:** "Non-escaping values on a JVM without adding lifetimes";
"Attributes, not types."

**Artifacts:** `design-document-22_scoped-and-affine-resources.md`,
`design-document-23_container-admissibility-and-one-shot-collections.md`,
`ZEP-0160`, `ZEP-0161`, `ZEP-0185`, `ZEP-0222`, `ZEP-0223`, `ZEP-0224`,
`ZEP-0225`, `ZEP-0235`, `ZEP-0236`, `ZEP-0237`, `ZEP-0238`.

## 5. Bounded generics: admissibility markers and no general solver

**Thesis:** you can get a lot of expressiveness by choosing a small closed set
of checkable properties and good diagnostics instead of a general constraint
solver — the cost is predictable conservative rejections.

Threads to pull:

- Admissibility markers `admits nullable`, `mut`, `scoped`, `once`,
  `immutable`, `effect`, and their boundary semantics.
- Invariant by default, opt-in `out` covariance, use-site `out T`/`in T`
  projections, and the interaction of qualifiers with variance in mutable
  containers.
- Contract bounds with hidden evidence; rank-2 polymorphic function types;
  deliberately no common-supertype inference, no result-type-only inference, no
  arbitrary overload search.
- Connect to the immutability post: `admits immutable` is a property that is
  *derived*, not asserted.

**Artifacts:** `design-document-19_generic-type-system.md`,
`design-document-15_type-class-witnesses-and-generic-bounds.md`,
`design-document-23`, `ZEP-0010`, `ZEP-0051`, `ZEP-0052`, `ZEP-0055`,
`ZEP-0062`, `ZEP-0109`, `ZEP-0113`, `ZEP-0225`.

## 6. Function shapes, erased generics, and hidden evidence on the JVM

**Most "implementation journey" of the set** — will resonate with people
building compilers on managed runtimes.

- One SAM interface per canonical content-hashed `FunctionShapeKey`; 16-hex
  content prefix in emitted names (`Lambda$V3$...`); the digest is identity,
  the readable part is diagnostic only.
- `LambdaMetafactory` everywhere; static helpers for lambda bodies; canonical
  adapters per build; captures by value and the immutable-capture policy.
- Rank-2 polymorphic function values with hidden evidence and `reified`
  descriptor slots; distinct shape key encoding for hidden slots.
- `Unit`-as-`void` and canonical `void` ABI change (`ZEP-0198`), shape-name
  versioning separate from shape-identity versioning, and separate-compilation
  preservation in the library index.
- The decision points where "expressive" and "JVM-shaped" collided, and what
  the ABI/index had to record to stay honest.

**Artifacts:** `design-document-03_lambda-lowering.md`, `ZEP-0109`,
`ZEP-0134`, `ZEP-0148`, `ZEP-0150`, `ZEP-0198`, `ZEP-0199`,
`LambdaCompilationPlan.java`, `RuntimeSupportEmitter.java`.

## 7. Sound flow facts across calls (sequel to the immutability post)

**Hook:** the compiler can elide a runtime validator using a proof, so a stale
fact is a soundness hole, not just a missed optimization.

- Predicate/fact IR and guarded-newtype construction (`ZEP-0138`, `ZEP-0139`,
  `ZEP-0140`).
- Call-boundary invalidation (`ZEP-0195`) and the three-way taxonomy:
  binding-value facts, type-intrinsic facts, heap-observation facts.
- "Uncertainty falls back to a runtime check" as a design principle.
- Be explicit that this was defense-in-depth, not an observed miscompile —
  honesty about severity makes the post better.
- Derived deep immutability (`ZEP-0196`) as the eligibility evidence.

**Artifacts:** `ZEP-0138`, `ZEP-0139`, `ZEP-0140`, `ZEP-0195`, `ZEP-0196`.

## 8. Diagnostics and tooling as language design

**Thesis:** in a new language the diagnostic catalog *is* the onboarding
documentation, and error-message quality is a design surface with its own tests
and drift checks.

- Contextual repair suggestions in terminal and LSP (`ZEP-0193`).
- One explanation file per error code in `src/main/resources/errorcode/`, with
  first-line matching enforced and a generated index.
- Lint registry with per-project/per-target levels and staged conservative
  rules (`ZEP-0221`) — "how we avoid lint noise."
- Machine-readable diagnostic records and lightweight checking (`ZEP-0241`).

**Artifacts:** `ZEP-0193`, `ZEP-0221`, `ZEP-0241`,
`documents/developer_guides/diagnostics-and-error-codes.md`,
`DiagnosticCatalog.java`, `src/main/resources/errorcode/`.

## 9. REPL on a batch compiler

Lots of concrete obstacles that make a good implementation story:

- Synthetic session declarations, persistent declarations, redefinition, and
  unified import/value/decl providers.
- Dependency-aware invalidation of typed `$n` scratch results and stale-value
  exclusion.
- Subprocess execution agent with a versioned handshake, generation
  classloaders, and agent-owned values.
- Bounded value trees, interruption with forced recovery, crash invalidation,
  and `:reset`.
- Transcript validation and warning settings.

**Title idea:** "Making a whole-program compiler incremental enough to be a
REPL."

**Artifacts:** `ZEP-0194` and its six slices; `interactive-repl` workstream.

## 10. Meta-post: how the project says no

The decision-record process is unusually rich:

- Rejected `Stable<T>` (`ZEP-0014`), removed effect subtyping (`ZEP-0190`),
  deferred transparent type aliases (`ZEP-0201`).
- Workstreams vs release plans (`ZEP-0176`, `ZEP-0179`), readiness gates.
- "Decision records for a small language project, and the features we
  deliberately didn't build." Also a natural hub linking the technical posts
  above.

**Artifacts:** `documents/workstreams/README.md`,
`documents/releases/current.md`, `documents/zeps/ZEP.md`,
`documents/readiness/`.

## 11. Smaller, sharp design-essay candidates

- **Bounded inference as a policy, not a limitation** — lambda template
  specialization, expected-type propagation, why result-type-only inference is
  excluded (`ZEP-0228`, `ZEP-0003`).
- **Separate compilation as a language contract** — the compiled-library API
  index (`ZeronLibraryIndex`), metadata/marker preservation, rejecting
  incompatible index versions rather than silently dropping data
  (`design-document-11`, `design-document-24`? See API-index tests).
- **Instrument what you optimize** — bytecode-quality work; direct match form
  won on throughput and bytecode size, but the `SwitchBootstraps` path remains
  behind a compiler flag (`ZEP-0183`). Measurement over fashion.
- **Match/pattern dispatch with `invokedynamic` and bootstraps** — why
  pattern dispatch needs bootstrap machinery and what it costs (`ZEP-0183`,
  `ZEP-0203`, `ZEP-0246`).
- **Theorem solving / SMT support** — if design-document-24 lands, the story
  of integrating a solver into static verification.
- **Thread safety, channels, and distribution** — `design-document-27`, and
  whether deep immutability becomes the immutable case of shareability.
- **Multi-platform codegen and compiler architecture** —
  `design-document-25`; container ARC — `design-document-26`.

## Suggested series lineup

If run as a Zeron implementation-journey series, this order moves from semantics
to safety boundaries to ABI reality to tooling/process:

1. Immutability two-parter (items 0 and 7)
2. Agentic ergonomics / toolchain as language surface (item 1)
3. Scoped and affine resources without lifetimes (item 4)
4. Effect subtyping removal, then effects on the JVM (items 2 and 3)
5. Function shapes, hidden evidence, and bytecode reality (item 6)
6. Bounded generics and admissibility (item 5)
7. Diagnostics, then REPL — "the compiler meets users" (items 8 and 9)
8. How the project says no (item 10)

Each post can link to a ZEP or design doc and a concrete failure or trade-off
rather than explaining syntax.
