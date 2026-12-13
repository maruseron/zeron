# Automated Theorem Proving and SMT Support: A Design Exploration

| Field | Value |
| ----- | ----- |
| Status | Exploration / discussion draft. Not an approved design and not a commitment to implement |
| Updated | 2026-12-12 |
| Scope | Specification surface, verification-condition generation, SMT backend selection, heap reasoning, inductive types, and the build-versus-adopt decision |
| Applies to | [ZEP-0138](../zeps/ZEP-0138.md), [ZEP-0139](../zeps/ZEP-0139.md), [ZEP-0140](../zeps/ZEP-0140.md), [ZEP-0141](../zeps/ZEP-0141.md), [ZEP-0142](../zeps/ZEP-0142.md), [ZEP-0143](../zeps/ZEP-0143.md), [ZEP-0144](../zeps/ZEP-0144.md), [ZEP-0195](../zeps/ZEP-0195.md), [ZEP-0196](../zeps/ZEP-0196.md) |

## 1. The question

Zeron already carries a small, hand-built fact engine: scalar predicates, stable paths, comparison
facts, guarded-newtype invariants, call invalidation, and derived deep immutability. Could Zeron grow
from "facts about a few stable paths" into a real theorem-proving surface, and if so, should it build
an SMT solver and heap reasoning engine or adopt an existing one?

The short answer is:

- **Adopt an SMT solver; do not build one.** Z3 is the best default candidate for Zeron's logic.
  A competitive SMT core is an operating-system-scale engineering undertaking, out of proportion to a
  language this size.
- **Build the part that is actually Zeron-specific:** the specification surface, the
  verification-condition generator, the purity/frame boundary, the SMT encoding, and the
  source-to-counterexample mapping. That is where the engineering work and nearly all of the design
  risk live.
- **Do not attempt a general mutable-heap theorem prover yet.** Zeron has shared mutable state and
  no ownership or borrow discipline. Full separation-logic reasoning without an ownership boundary
  would be either unsound or unusable. Start with immutable values and stable paths, add explicit
  dynamic frames later, and treat permission-based heap logics as a later option gated on a language
  decision.
- **Build the prerequisites first:** a purity boundary, a real specification syntax, quantifiers,
  recursive/inductive datatypes, and termination checking. Without those, an SMT backend has little
  to prove.

This document explores the alternatives and a staged path. It deliberately stops
short of a concrete ZEP; if the direction is pursued, it should be split into proposal-sized slices
alongside the existing [static-verification workstream](../workstreams/static-verification/README.md).

## 2. What Zeron has today

The current foundation is stronger than a typical "no verification yet" starting point:

| Foundation | What it provides | Why it matters here |
| --- | --- | --- |
| Scalar fact IR ([ZEP-0138](../zeps/ZEP-0138.md)) | Typed terms, comparison atoms, Boolean formulas, normalization, three-valued decisions, constant evaluation, a trust model, versioned encoding | This is a seed VC/spec language, not a throwaway |
| Predicate functions ([ZEP-0141](../zeps/ZEP-0141.md)) | `predicate fn` declarations whose bodies are restricted to the fact IR and transfer facts at direct call sites | A natural place to grow quantifiers and recursive predicates |
| Parameter refinements ([ZEP-0144](../zeps/ZEP-0144.md)) | `param: T where formula` preconditions with caller obligations and a runtime backstop | A first contract surface |
| Interval and range facts ([ZEP-0142](../zeps/ZEP-0142.md), [ZEP-0143](../zeps/ZEP-0143.md)) | Difference-bound reasoning and loop facts, still draft | The beginning of arithmetic reasoning |
| Guarded newtypes ([ZEP-0139](../zeps/ZEP-0139.md)) | Checked construction, validator-backed invariants, exported predicate blobs | Reusable invariants with cross-library metadata |
| Call invalidation ([ZEP-0195](../zeps/ZEP-0195.md)) | Conservative fact preservation across mutation and unknown calls | The honesty baseline any heap reasoning must preserve |
| Deep immutability ([ZEP-0196](../zeps/ZEP-0196.md)) | A derived, greatest-fixpoint property over classes, contracts, sums, products, and generics | A sound fragment for heap reads without ownership |

The limits are equally clear:

- no postconditions, loop invariants, termination measures, or proof obligations for ordinary
  functions;
- no quantifiers, recursive predicates, or induction;
- no mutable-heap reasoning; facts stop at stable paths, array/string lengths, and immutable
  observations;
- no general purity guarantee. Raised effects describe control flow, not side effects
  ([design-document-13](design-document-13_typed-raised-effects.md)); witness and validator bodies
  are not promised pure ([design-document-15](design-document-15_type-class-witnesses-and-generic-bounds.md));
  `println` can have no declared effect and still be impure;
- no ghost or specification-only code, no `old`/`result`, no frame clauses;
- no inductive datatype declarations beyond the current sums/products/newtypes, and no termination
  checker.

ZEP-0138 explicitly excludes "a general SMT solver, arbitrary theorem proving, or complete predicate
decidability." This document explores going beyond that boundary; it does not retroactively widen
ZEP-0138.

## 3. Four levels of "theorem solving"

The phrase covers very different commitments. It helps to separate them.

| Level | Shape | Examples | Fit for Zeron |
| --- | --- | --- | --- |
| L0. Fact propagation | Flow-sensitive facts over a tiny logic, no solver | Today's ZEP-0138 engine | Shipped, keep |
| L1. Auto-active verification | Specs (`requires`/`ensures`/invariants), VC generation, SMT discharge | Dafny, Why3, Boogie/Viper, Liquid Haskell | **Recommended target** |
| L2. Proof language | Lemmas, induction, triggers, ghost proofs, possibly interactive goals | F*, Dafny lemmas, Coq/Lean tactics | Selective additions after L1 |
| L3. Dependently typed proof assistant | Types and proofs in one language, Curry–Howard | Coq, Agda, Lean, Idris | Out of scope |

Zeron is not dependently typed, targets the JVM with erasure, and values a small trusted kernel.
L3 would be a different language. L2 is useful but should follow L1, because lemmas and induction only
matter once there are proof obligations to discharge. L1 is the realistic destination: specifications
are written in Zeron, verification conditions are generated, and an SMT solver discharges the easy
majority while the rest become explicit, auditable obligations.

## 4. The logic the solver must handle

A useful Zeron verification logic is many-sorted first-order logic with theories:

- linear integer and real arithmetic;
- Booleans, equality, uninterpreted functions;
- fixed-size bitvectors if `Int`/`Long` overflow must be modeled exactly;
- strings and regular-language constraints (Z3 supports these, but they are slower and less
  predictable);
- algebraic datatypes for sums, products, and inductive types;
- arrays for the heap encoding;
- quantifiers for invariants such as "every element is ordered" or "all nodes are reachable";
- recursive function definitions for pure structural functions.

Z3 covers all of these, with important caveats:

- **Quantifiers are heuristic.** Z3 is complete for many decidable fragments but not for arbitrary
  quantified formulas. Triggers and lemma instantiation become part of the specification design.
- **Induction is not automatic.** Structural induction over a recursive datatype must be supplied as
  explicit proof steps, induction principles, or instantiation schemas.
- **Nonlinear arithmetic is incomplete.** Keep the default fragment linear unless a feature
  explicitly accepts the risk.
- **Heap reasoning is not a built-in theory.** Arrays and uninterpreted functions can encode a heap,
  but frame axioms, reachability, and separation must be generated by the VC layer.

These caveats matter more than the choice of solver. Any backend has them.

## 5. Backend choice

### 5.1 Z3

Z3 is the strongest default candidate:

- mature support for linear arithmetic, bitvectors, arrays, algebraic datatypes, strings, and
  uninterpreted functions;
- model and unsat-core production, which is what makes counterexamples and "which fact was missing?"
  diagnostics possible;
- incremental `push`/`pop`, useful for per-obligation queries and caching;
- official Java bindings plus a stable SMT-LIB 2.6 textual interface;
- MIT license, which is compatible with the project's distribution model;
- very wide adoption, so integration knowledge and bug reports are easy to find.

Alternatives worth naming:

| Solver | Strengths | Why not first |
| --- | --- | --- |
| CVC5 | Strong all-round SMT, good strings/quantifiers, permissive license | Less Java/industry tooling around it than Z3; still a fine second backend |
| Alt-Ergo | Designed for Why3-style program verification | Narrower theory coverage; usually paired with Why3 |
| Yices 2 | Fast linear arithmetic and bitvectors | Fewer datatype/string features; smaller ecosystem |
| cvc5/Z3 combination | Portfolio robustness | Doubles integration, packaging, and determinism work |

The design should keep a **solver-neutral VC IR** so a second backend remains possible. The first
backend can be Z3 without making Z3 types leak into the compiler.

### 5.2 Textual SMT-LIB or JNI?

Two integration styles:

1. **Subprocess + SMT-LIB text.** Generate a query, run `z3` with a timeout, parse `sat`/`unsat`/
   `unknown` and the model. Advantages: process isolation, easy timeouts and memory limits, no native
   library packaging, deterministic solver invocation, language-agnostic, easy to log and replay.
   Disadvantages: process startup cost, text serialization cost, model parsing, harder incremental
   use across many queries.
2. **JNI/Java bindings.** Advantages: lower per-query overhead and direct incremental APIs.
   Disadvantages: native binaries per OS/architecture, JNI crash risk in the compiler process,
   harder sandboxing, version coupling, and a larger trusted surface.

**Recommendation:** start with the subprocess/SMT-LIB path for safety, reproducibility, and simple
distribution. Add a persistent process with `push`/`pop` if per-query cost dominates. Treat JNI as a
later performance option, not the first integration.

### 5.3 Solver versioning and reproducibility

Verification results must be reproducible enough to trust:

- pin an exact Z3 version and record it in proof artifacts and CI;
- set explicit timeouts, memory limits, random seeds, and `unknown` policy;
- never treat a timeout or `unknown` as a proof;
- cache obligations by normalized VC hash and solver version;
- keep the generated SMT-LIB for failed or disputed obligations so a human can replay it;
- do not silently upgrade the solver in a way that changes accepted programs without a release note.

## 6. Build versus adopt

### 6.1 Building an SMT solver

A production SMT solver needs DPLL(T), congruence closure, simplex and difference-bound arithmetic,
bitvector solving, array theory, datatype theory, quantifier instantiation, model construction,
unsat cores, incremental solving, proof production, and continuous performance tuning. Z3 represents
decades of work by a dedicated team. A from-scratch implementation that is merely "good enough for
Zeron's first proofs" would still be an enormous, open-ended project and would be worse than Z3 at
exactly the moments users need it most: a hard quantified invariant, a large datatype, an arithmetic
corner case.

**Conclusion:** building the SMT core is not a serious option. The only defensible "build" is a
specialized decision procedure for a very small fragment, which Zeron already has in ZEP-0138 and
should keep as a fast path rather than replace.

### 6.2 Building the heap reasoning engine

This is a separate decision, and it is where most of the engineering work sits.

| Heap approach | What it requires | Fit |
| --- | --- | --- |
| Immutable fragment only | Stable paths, deep immutability, no aliasing | Excellent first step |
| Dynamic frames | Explicit `reads`/`modifies`, frame axioms, heap encoding | Best general fit for Zeron's aliasing |
| Separation logic / permissions | Ownership/permission discipline, `acc` predicates, frame inference | Powerful but needs a language-level discipline |
| Own separation-logic engine | All of the above plus a solver extension | Not recommended |
| Adopt Viper/Boogie heap front-end | Translation into a foreign IR, foreign heap model | Worth evaluating after dynamic frames |

Zeron's `&T` is a capability, not ownership, and the language explicitly does not promise uniqueness
or borrow checking ([design-document-04](design-document-04_mutability.md),
[design-document-22](design-document-22_scoped-and-affine-resources.md)). Facts currently avoid this by
only observing things that cannot change during a call. A general heap prover cannot avoid it: it must
know what a method may read and write, and it must know when two references may alias.

Without a frame discipline, a prover must either:

- assume no aliasing (unsound), or
- havoc the whole heap at every call (useless), or
- restrict specifications to deeply immutable values (sound but narrow).

The honest path is the third, then explicit dynamic frames:

```zeron
fn sum(values: read Array<Int>): Int
    reads values
    ensures result == sumOf(values, 0, values.length);

mut fn push(values: &List<Int>, value: Int)
    modifies values
    ensures values.size == old(values.size) + 1;
```

`reads` and `modifies` state a frame; `old` names the pre-state. A call to a function with no frame
clause is opaque and havocs whatever the caller's specification allows. This is verbose, but it is
sound and it matches Zeron's existing "read-only is not a snapshot" rule. Permission-based separation
logic could later be layered on a future ownership or `frozen` capability, but it should not be
assumed now.

### 6.3 Adopting a verification framework

| Framework | What you get | What you take on |
| --- | --- | --- |
| Z3 directly | Solver only | You build specs, VC generation, heap encoding, diagnostics |
| Boogie | VC generation, maps, polymorphism, mature heap encoding patterns | Translate Zeron into Boogie; foreign IR; different type system |
| Viper | Separation-logic heap, permissions, verification server | Adopt a permission discipline Zeron does not have; translation and tooling |
| Why3 | WhyML, VC generation, multiple solvers, extraction | Another language and module system; JVM interop is outside its model |
| Dafny | A full verification-aware language | Not an embedding target for Zeron |
| Lean/Coq | Interactive proofs | A different programming model and trusted kernel |

**Recommendation:** Z3 directly, with a Zeron-owned VC IR. Re-evaluate Boogie or Viper if mutable-heap
verification becomes the dominant use case and the dynamic-frame encoding becomes unmanageable. Do not
adopt Why3 or a proof assistant as the primary path.

## 7. The missing prerequisite: a purity boundary

Theorem proving needs to know what an expression may observe and change. Zeron has no such boundary
today, and this is the single biggest language gap.

A minimal design has three pieces:

1. **`pure fn`.** No raised effects, no allocation, no mutable reads or writes, no host calls, no
   `unsafe`. Deterministic and referentially transparent. A pure function may be used in
   specifications and may be unfolded by the VC generator. Predicate functions are already pure by
   construction; this generalizes the idea.
2. **Read and write frames.** `reads root, root.field` and `modifies root` on functions and methods. A
   frame is part of the callable's contract and is exported in library metadata. A function without a
   frame is opaque to heap reasoning.
3. **Deep immutability as the default read-only heap.** Types that derive deeply immutable
   ([ZEP-0196](../zeps/ZEP-0196.md)) can be read freely. A `read T` view is not enough for a snapshot;
   the deep-immutability property is the evidence that no alias can change the value.

Open sub-questions:

- Is `pure` a declaration attribute, an effect-row marker, or both? It is not the same as an empty
  `performs` row: `println` has no raised effect and is impure.
- Are frames explicit on every spec-bearing callable, or inferred for private ones and required at
  module boundaries?
- Does `scoped`/`once` participate in frames? A scoped value cannot escape, which is useful, but it is
  not uniqueness. `once` says at-most-once use, not exclusive access.
- How do `unsafe`, Java interop, reflection, and host callbacks enter the trust model? The default
  should be "opaque, may read or write anything, no frame".

Without this boundary, a heap prover cannot be sound. With it, the first useful heap fragment is
small: pure functions over deeply immutable values, plus explicit frames for the rest.

## 8. The specification surface

The predicate language is a good seed, but it needs to grow into a specification language. The
following is illustrative, not proposed syntax.

### 8.1 Contracts

```zeron
fn binarySearch(values: read Array<Int>, target: Int): Int
    requires isSorted(values)
    ensures result == -1 or values[result] == target
    decreases values.length;

mut fn push(values: &List<Int>, value: Int)
    modifies values
    ensures values.size == old(values.size) + 1
    ensures values.last() == value;
```

Needed pieces:

- `requires` (precondition), `ensures` (postcondition), `decreases` (termination measure);
- `old(expr)` and `result` (or a named result binding);
- `reads`/`modifies` frames;
- loop `invariant` and `decreases` clauses;
- method and class invariants, and contract-level specifications inherited by implementations;
- `assert` and `assume` as ghost statements, with `assume` audited;
- `ghost` variables and functions, erased at runtime;
- `lemma fn` or `proof` blocks for induction and arithmetic facts that the solver cannot find alone;
- `trusted`/`axiom` as an explicit, audited escape hatch, never the default.

### 8.2 Predicate expansion

The current predicate body is deliberately tiny. A specification language needs at least:

- `forall`/`exists` with explicit triggers or patterns;
- `implies`/`iff` and `if-then-else` expressions;
- `let` bindings;
- datatype constructors, discriminators, and pattern matching (`match`);
- recursive predicates (`isSorted`, `contains`, `isTree`) with termination evidence;
- array reads and `length` under a stable or framed receiver;
- string length, equality, and concatenation;
- map/set membership and subset as uninterpreted functions with named axioms;
- bitvector operations for exact overflow semantics if `Int`/`Long` are modeled at bit width;
- uninterpreted functions for library abstractions, with exported axioms;
- `choose`/witness support for counterexamples, or at least model-value reporting.

The important design rule is to extend the **existing** predicate/fact language rather than create a
second specification language. Two languages would drift, and the compiler would need two normalizers,
two serializers, and two trust stories.

### 8.3 Effects and exceptions in specs

Zeron's raised effects are control-flow, not purity, but they still affect verification:

- a call that may raise must satisfy the callee's precondition on every path and must establish the
  caller's postcondition on both normal and exceptional exits;
- `DisposeFailure` and cleanup ordering must be visible in postconditions if resource blocks are
  verified;
- continuation capture and one-shot resumption are hostile to naive Hoare reasoning and should be
  outside the first verified fragment;
- `scoped` lifetimes and `once` consumption need spec vocabulary if they are to be reasoned about
  (for example `consumes`/`unchanged`), or they stay outside the verified fragment initially.

## 9. Inductive types and recursion

Zeron has sums, products, newtypes, and direct self-recursive equality evidence, but not a general
inductive datatype declaration with structural recursion and induction. A theorem-proving surface
needs them.

Illustrative syntax:

```zeron
inductive Tree<T> {
    Leaf;
    Node(left: Tree<T>, value: T, right: Tree<T>);
}
```

Requirements:

- strict positivity for recursive occurrences;
- structural recursion and exhaustive pattern matching (exhaustiveness already exists for sums);
- a termination checker based on structural decrease, lexicographic measures, or `decreases`
  clauses;
- generated induction principles per datatype, with mutual induction for mutually recursive types;
- an SMT encoding as `declare-datatypes`, with recursive pure functions as `define-fun-rec` or
  guarded axioms;
- explicit induction lemmas where Z3 cannot find the instantiation;
- a decision about coinduction for infinite streams; it should stay out of the first fragment.

Note: the datatype declaration and SMT encoding are the simpler parts. The termination checker,
mutual recursion, and induction-principle generation are where the difficulty concentrates. Z3 will
not perform structural induction by itself.

## 10. Verification-condition generation

The VC generator is the Zeron-specific core and the main engineering work. It must handle:

- assignment and substitution, with heap-aware framing;
- `if`/`match` joins and path conditions;
- loops: invariant establishment, preservation, and termination;
- calls: precondition obligations, postcondition assumptions, frame havoc, and effect/exception
  exits;
- mutation through `&T`, arrays, fields, and properties, with alias-aware framing;
- `scoped`/`once` boundaries, or an explicit statement that they are outside the fragment;
- contract conformance and inherited specifications;
- `old`/`result` and ghost state;
- splitting large obligations and reporting which one failed;
- mapping a Z3 model back to source names for counterexamples;
- caching by normalized VC and solver version.

The trust boundary should be explicit:

| Component | Trust |
| --- | --- |
| Parser/resolver/type checker | Trusted, as today |
| VC generator | Trusted; must be small, reviewed, and heavily tested |
| SMT encoding | Trusted; soundness-critical |
| Z3 | Trusted oracle for `unsat`; never for `unknown` or timeout |
| User axioms/`trusted` | Audited, opt-in, visible in metadata |
| Runtime backstops | Preserved where a proof is unavailable |

Do not silently accept a proof because a solver said `unsat` for a malformed encoding. Differential
tests against hand-checked obligations and a small set of known-valid/known-invalid programs are
mandatory.

The dominant engineering work is **not the solver**. It is the specification surface, VC generation,
heap modeling, and validation. That is true whether the solver is Z3 or a home-grown one.

## 11. Recommended path

1. **Purity and frames first.** Define `pure`, `reads`, and `modifies`, and decide how they interact
   with effects, `scoped`/`once`, `unsafe`, and host interop. Without this, heap reasoning is not
   sound.
2. **Grow the predicate language.** Add quantifiers, `implies`, datatype patterns, recursive
   predicates, and `let`. Reuse the ZEP-0138 IR and serializer.
3. **Add inductive types and a termination checker.** Structural recursion and generated induction
   principles are prerequisites for useful proofs about lists, trees, and maps.
4. **Add specifications.** `requires`/`ensures`, `old`/`result`, loop invariants, `decreases`,
   contract inheritance, ghost code, and lemma declarations.
5. **Build a solver-neutral VC IR and a Z3 SMT-LIB backend.** Start as a subprocess. Keep the SMT-LIB
   and the model for every failed obligation.
6. **Verify the immutable fragment.** Scalars, strings, products, sums, newtypes, deeply immutable
   classes, pure functions. No mutable heap.
7. **Add dynamic frames for mutable state.** Explicit `reads`/`modifies`, frame axioms, heap encoding,
   alias-aware havoc. This is the first point where `&T` and shared mutation enter the verified
   fragment.
8. **Adopt library specifications and separate compilation.** Export contracts, axioms, and pure
   function definitions in the API index; make missing specs degrade soundly.
9. **Evaluate Boogie/Viper only if dynamic frames become the bottleneck.** Do not adopt a foreign heap
   model before the Zeron surface is stable.

Section 16 shows what this sequence looks like from the user's side, including the pure first fragment
and the fuller argument once frames exist.

Decision gates:

- If the first verification slice cannot produce useful proofs or the counterexamples are
  unintelligible, stop and keep the fact engine.
- If quantifier instability dominates, add triggers and induction lemmas before widening the logic.
- If frame annotations are too verbose for users, evaluate inference and then Viper-style permissions,
  not a custom heap prover.
- If JVM interop dominates the specification surface, restrict verification to a curated, pure
  boundary rather than trusting opaque host code.

## 12. Alternatives considered

- **Stay at L0.** Cheapest and lowest risk, but cannot express postconditions, loops, or heap
  invariants. It is a permanent ceiling, not a stepping stone.
- **Refinement types only (Liquid-style).** Good for scalar and immutable data, weak for mutable heap
  and concurrency, and still needs an SMT solver. It is a subset of L1, not a replacement.
- **Build a small custom SMT.** Tempting for control and determinism, but the theory combination and
  quantifier work is disproportionate. Keep the existing fast path, not a new solver.
- **Adopt Dafny/Why3 as the source language.** Rejected: it would replace Zeron's design rather than
  verify it.
- **Adopt a proof assistant.** Rejected for now: interactive proof, dependent types, and a different
  runtime model.
- **Runtime verification and property-based testing only.** Useful complements, especially for
  host-interop and `unsafe` boundaries, but not theorem proving.
- **Verify everything by default.** Rejected: annotation burden, build time, and solver unpredictability
  would make ordinary programs hostile. Verification should be opt-in per declaration, package, or
  build profile, with clear boundaries.

## 13. Risks

- **Soundness of the encoding.** A wrong heap or datatype encoding can prove false things. This is the
  top risk and the reason to keep the VC generator small and audited.
- **Trust leakage.** `unsafe`, Java interop, reflection, `assume`, and user axioms can silently
  invalidate proofs. They must be visible, opt-in, and reported.
- **Annotation burden.** Heap specifications are verbose without ownership. Dynamic frames may be
  rejected by users before the tool pays off.
- **Solver nondeterminism and timeouts.** A proof can appear or vanish with a version or seed change.
  Pin versions and treat `unknown` as failure.
- **Quantifier fragility.** Triggers are user-visible and easy to get wrong. Expect a learning curve
  and good diagnostics.
- **Native dependency packaging.** Z3 binaries per platform complicate distribution; the subprocess
  path mitigates this at a performance cost.
- **Build-time cost.** Verification can dominate CI. Cache, split, and make it opt-in.
- **Specification drift.** Contracts can diverge from implementations. Generated tests and runtime
  backstops help, but they do not replace review.
- **Security.** A subprocess solver processes untrusted formulas; sandbox it, limit memory/time, and
  do not run the compiler with elevated privileges.
- **Licensing and distribution.** Z3 is MIT, but bundled binaries, notices, and SBOM entries still
  need to be handled per the artifact policy.

## 14. Open questions

- Is verification opt-in per declaration, per module, per package, or per build profile?
- Is `pure` a declaration attribute, an effect-row concept, or a derived property? How is it
  distinguished from an empty `performs` row?
- Are frames explicit everywhere, or inferred for private code and required at module boundaries?
- Is the heap model dynamic frames, permissions, or an immutable-only fragment for the foreseeable
  future?
- Do `scoped` and `once` get specification vocabulary (`consumes`, `unchanged`, `borrowed`), or stay
  outside the verified fragment?
- Should specifications live in the API index and participate in separate compilation from day one?
- Should proofs be cached, checked into source control, or regenerated in CI?
- Should Z3 be bundled, discovered on `PATH`, or downloaded by a toolchain command?
- Should the solver be used only for proof, or also for optimization, bounds-check elimination, and
  dead-branch pruning? (ZEP-0138 deliberately promises no optimization.)
- What is the trusted computing base, and do we need proof certificates or a proof checker in
  addition to Z3's `unsat`?
- Should induction be automatic (generated principles) or lemma-based, or both?
- How do effects, exceptions, `DisposeFailure`, and cancellation appear in postconditions?
- Should the first milestone target one flagship verified library (for example a sorted-map or a
  parser) to prove the surface is usable?

## 15. Recommendation in one paragraph

Adopt Z3 behind a Zeron-owned, solver-neutral verification-condition IR. Build the specification
surface, purity/frame boundary, datatype and termination support, VC generator, heap encoding, and
diagnostics; do not build an SMT solver or a general separation-logic engine. Start with pure
specifications over scalars, deeply immutable values, and simple inductive types, then add dynamic
frames for mutable state. Treat verification as an opt-in tool that complements the existing fact
engine and runtime backstops, not as a replacement for them. The first useful milestone is
deliberately narrow — pure specifications over scalars, deeply immutable values, and simple inductive
types — and the surface grows from there.

## 16. Appendix: a worked, opted-in program

This appendix shows the intended user-facing shape end to end. The syntax is illustrative, as in §8,
and the example deliberately spans the staged path: the first fragment is pure scalar reasoning, while
the sorting argument needs the dynamic frames of stage 7. It is here to make the surface concrete, not
to propose final syntax.

### 16.1 Turning verification on

```toml
# zeron.toml
[verify]
mode = "check"           # off | check | enforce
packages = ["app.sorting"]
timeout-ms = 5000
solver = "z3"            # pinned externally, recorded in the report
```

An `@verify` declaration marker selects individual declarations. `zeron verify [<target>]` runs the
obligations without a normal build; a normal build in `check` mode reports but does not fail, and
`enforce` fails the build on an unproved obligation. Unannotated code is opaque to the verifier.

### 16.2 The first fragment: a pure scalar claim

```zeron
pure fn clamp(value: Int, lo: Int, hi: Int): Int
    requires lo <= hi
    ensures lo <= result <= hi
    ensures result == lo or result == hi or result == value
{
    return if value < lo then lo
    else if value > hi then hi
    else value;
}
```

All three obligations are linear arithmetic over scalars, which Z3 discharges directly. There is no
heap, no quantifier, and no frame: this is the smallest useful verified unit, and it needs only the
`pure` attribute and `requires`/`ensures`.

### 16.3 A chain of claims: sortedness and permutation

Correctness of sorting is two claims—the result is ordered and it is a permutation of the input—and
the implementation is the place where they are combined. The predicates are pure and total:

```zeron
predicate fn sorted(xs: read Array<Int>, lo: Int, hi: Int): Bool
    requires 0 <= lo <= hi <= xs.length
{
    return forall i in lo..(hi - 1) { xs[i] <= xs[i + 1] };
}

predicate fn isPermutation(a: read Array<Int>, b: read Array<Int>): Bool
    requires a.length == b.length
{
    return sameMultiset(a, b);          // uninterpreted, with exported axioms
}
```

The implementation states the conclusion and the inductive invariant:

```zeron
@verify
mut fn insertionSort(xs: &Array<Int>)
    modifies xs
    ensures sorted(xs, 0, xs.length)
    ensures isPermutation(xs, old(xs))
{
    var i = 1;
    while i < xs.length
        invariant sorted(xs, 0, i)
        invariant isPermutation(xs, old(xs))
        decreases xs.length - i
    {
        insert(xs, i);          // its contract is the inductive step
        i += 1;
    }
}
```

The callee states the claim that makes the induction go through, with its own premises:

```zeron
mut fn insert(xs: &Array<Int>, i: Int)
    requires 1 <= i < xs.length
    requires sorted(xs, 0, i)
    modifies xs
    ensures sorted(xs, 0, i + 1)
    ensures isPermutation(xs, old(xs))
{
    // ...
}
```

Where the solver cannot find the instantiation itself, the user supplies the argument explicitly:

```zeron
lemma fn sortedPrefixExtends(xs: read Array<Int>, i: Int)
    requires 0 <= i < xs.length
    requires sorted(xs, 0, i)
    requires xs[i - 1] <= xs[i]
    ensures sorted(xs, 0, i + 1)
{
    // `sorted` unfolds to a quantified conjunction; the only new pair is (i-1, i).
    assert forall j in 0..(i - 1) { xs[j] <= xs[j + 1] };
}
```

### 16.4 The rhetorical mapping

The program reads as an argument because each surface construct is a move in one:

| Argument move | Zeron surface |
| --- | --- |
| "Assume …" | `requires`, predicate axioms, audited `trusted`/`axiom` |
| "By definition …" | `pure fn` / `predicate fn` bodies, unfolded by the VC generator |
| "Claim: …" | `lemma fn`, `assert` |
| "For an arbitrary …" | `forall` with a trigger |
| "By induction on …" | `decreases` plus a recursive lemma |
| "Therefore …" | `ensures`, loop `invariant` |
| "This is admitted, not proved." | `assume` and `trusted`, visible in metadata |

### 16.5 Reading the report

Each `assert`, `ensures`, invariant, and call-site `requires` becomes an obligation. The interesting
artifact is the report when one fails:

```text
verify insertionSort (app/sort.zn:18)
  proved    sorted(xs, 0, xs.length)        [invariant at exit]
  proved    isPermutation(xs, old(xs))      [by insert contract]
  unknown   sorted(xs, 0, i + 1)            [insert, app/sort.zn:31]
      counterexample: xs = [2, 1], i = 1
      missing fact:   xs[0] <= xs[1]
      smt:            build/verify/sort-31.smt2
```

`unknown` and timeouts are failures, not proofs (§5.3). The SMT-LIB and model are retained so a human
can replay the argument, and obligations are cached by normalized VC hash and pinned solver version.

### 16.6 What stays outside the island

The first verified fragment is pure functions over scalars, strings, deeply immutable values, and
simple inductive types; `reads`/`modifies` frames for shared mutation arrive later. Outside that
island the language behaves exactly as it does today:

- effectful code is checked at its boundary, but its internals are opaque;
- `unsafe`, Java interop, reflection, and callbacks have no frame and obscure facts by default;
- `scoped`/`once`, continuations, and `DisposeFailure` stay outside the fragment until they get
  specification vocabulary;
- runtime backstops remain, so an unproved obligation is a build finding rather than a semantic
  change.

Verification is therefore an **opted-in island of purity inside an effectful program**, not a
language-wide purity regime. Application code and `main` remain ordinary Zeron; only the argumentative
core pays the annotation price.

### 16.7 Today versus the exploration

Today the closest thing is a one-step argument: a guarded newtype or a parameter refinement, plus
predicate facts transferred at direct call sites.

```zeron
newtype Percent = Int where 0 <= value and value <= 100;

fn scale(n: Int where 0 <= n, factor: Percent): Int { ... }
```

The exploration adds the machinery that turns isolated facts into a proof: `requires`/`ensures`,
`old`/`result`, loop invariants and `decreases`, quantifiers and recursive predicates, inductive
datatypes and a termination checker, ghost code and lemmas, frames, and an SMT-backed VC generator.
The recommended order in §11 builds exactly in that sequence—purity and frames first, then the
predicate language, then datatypes and termination, then specifications and the solver.

## 17. References

- [ZEP-0138](../zeps/ZEP-0138.md) — predicate and fact IR.
- [ZEP-0139](../zeps/ZEP-0139.md) — checked newtype construction.
- [ZEP-0140](../zeps/ZEP-0140.md) — comparison and refined-type flow facts.
- [ZEP-0141](../zeps/ZEP-0141.md) — predicate functions.
- [ZEP-0142](../zeps/ZEP-0142.md) — interval and difference-bound facts.
- [ZEP-0143](../zeps/ZEP-0143.md) — range and loop facts.
- [ZEP-0144](../zeps/ZEP-0144.md) — parameter refinements.
- [ZEP-0195](../zeps/ZEP-0195.md) — call invalidation.
- [ZEP-0196](../zeps/ZEP-0196.md) — derived deep immutability.
- [ZEP-0012](../zeps/ZEP-0012.md) — artifact and API versioning.
- [Static verification workstream](../workstreams/static-verification/README.md) — the current,
  narrower roadmap.
- [design-document-04](design-document-04_mutability.md) — `&T` as a capability, not ownership.
- [design-document-13](design-document-13_typed-raised-effects.md) — effects are not purity.
- [design-document-14](design-document-14_sum-product-types-and-newtypes.md) — sums, products,
  newtypes, and validators.
- [design-document-15](design-document-15_type-class-witnesses-and-generic-bounds.md) — witnesses and
  purity boundaries.
- [design-document-19](design-document-19_generic-type-system.md) — generic admissibility and
  variance.
- [design-document-22](design-document-22_scoped-and-affine-resources.md) — `scoped`, `once`, and
  `borrow` as contained modes, not ownership.
- [design-document-23](design-document-23_container-admissibility-and-one-shot-collections.md) —
  container facts and one-shot lifecycles.
