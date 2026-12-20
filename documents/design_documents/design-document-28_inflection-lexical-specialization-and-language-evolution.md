# Inflection, Lexical Specialization, and Grammaticalized Evolution

| Field | Value |
| ----- | ----- |
| Status | Exploration / discussion draft. Not an approved design and not a commitment to implement |
| Updated | 2026-12-19 |
| Scope | A linguistic model for when a semantic distinction should be a named type or an inflection; a lexical-first staging rule; a promotion and demotion test; cardinality, effect, and totality as a worked example; and a grammaticalization-based model for source migration and diagnostics |
| Applies to | [design-document-04](design-document-04_mutability.md), [design-document-13](design-document-13_typed-raised-effects.md), [design-document-15](design-document-15_type-class-witnesses-and-generic-bounds.md), [design-document-19](design-document-19_generic-type-system.md), [design-document-22](design-document-22_scoped-and-affine-resources.md), [design-document-23](design-document-23_container-admissibility-and-one-shot-collections.md), [ZEP-0114](../zeps/ZEP-0114.md), [ZEP-0115](../zeps/ZEP-0115.md), [ZEP-0193](../zeps/ZEP-0193.md) |

## 1. The question

This document began as a personal thesis: that a native language shapes a language designer's
instincts, and that Spanish in particular explains a preference for inflection over lexical
specialization. The strong form of that thesis does not survive contact with the evidence. A language
is not a costume, and Zeron should not be designed to look like Spanish. What survives is weaker and
more useful: a native grammar supplies **category templates and questions**, not constraints. A
pro-drop language makes agreement and omission conspicuous; a language with rich aspect makes the
difference between a process and its result conspicuous; a history of grammaticalization makes the
staging of language change conspicuous. The thesis is not "Zeron is Spanish"; it is "language change
is a source of design mechanisms worth stealing."

That leads to two questions this document explores:

1. **Representation.** When should a semantic distinction be carried by a distinct named type (a
   lexeme), and when should it be carried by an inflection on an existing type or callable?
2. **Evolution.** How should a language introduce, spread, and retire a construct without breaking
   the programs and habits that already exist?

The short answers are:

- **Lexical first.** A distinction earns an inflection only after a named representation exists, is
  used, and proves that the common case can be recovered by inference. Inflection abbreviates a
  lexeme; it does not replace the need for one.
- **Inflection is agreement, not a second declaration.** It is justified when a declaration marks a
  closed, orthogonal feature and a use site can omit it because the feature is recoverable. A marker
  that must be repeated everywhere is an argument in disguise.
- **Evolve by niche loss, not by edict.** Change succeeds when the old form stops being useful in a
  domain, the new form takes over that domain, and tooling can perform the reanalysis. A global
  warning without a machine fix is prescriptivism: it produces noise and defense, not adoption.
- **A migration diagnostic should carry its own inference.** If the compiler cannot infer and apply
  the replacement form, it should wait or degrade scope, not fail the build.

## 2. What is borrowed from linguistics

The vocabulary is used precisely, because loose analogy produces loose design.

| Term | Meaning here | Design analogue |
| --- | --- | --- |
| **Lexeme** | A lexical item with its own meaning and paradigm | A named type or constructor, such as `Stream<T>` |
| **Derivation** | Creates a new lexeme, often changing category | A new type for "a sequence of values"; nominalization of "yields" |
| **Inflection** | A form of the same lexeme along a closed dimension | A qualifier or surface form on an existing type |
| **Paradigm** | The closed set of forms for one dimension | The forms of a sequence: bounded, unbounded, unknown |
| **Agreement** | A feature marked on one element because another element carries it | A qualifier that is explicit in a declaration and recoverable at use sites |
| **Pro-drop** | Omission of a pronoun licensed by agreement | Omission of a type or qualifier licensed by declaration and inference |
| **Grammaticalization** | A lexical item becomes a grammatical marker, often through a cline | Named type → surface sugar → compiler qualifier |
| **Layering** | Old and new forms coexist in different niches or registers | Explicit form as the escape hatch; inflected form for the common case |
| **Open class** | Productive, freely extended | User-declared effects, ordinary types, functions |
| **Closed class** | Small, fixed, paradigmatic | `scoped`, `once`, `mut`; a three-valued cardinality |

The strong Whorfian claim — that the language you speak determines the designs you can conceive —
is rejected. The weak claim is accepted: a native language tunes attention. Spanish makes agreement
and omission, aspect, clitic climbing, and the derivation/inflection boundary salient. Those are
useful lenses. They become design constraints only when the resulting construct passes the tests in
§5, not because they resemble a natural-language category.

## 3. Inflection is agreement, not declaration

The working maxim is:

> Richer semantics must balance the extra ceremony with reasonably proportional inference. The more
> information a declaration carries, the less information its usage needs to assert. A semantic
> construct that does not facilitate pro-drop — and does not close a critical soundness gap — should
> be suspected.

The linguistic reading is exact. Agreement is obligatory on the head and recoverable on the
dependent; that is what licenses omission. An inflection that does not license omission is decorative
morphology. In a type system it is worse than decorative: it is a tax on every declaration and a new
source of diagnostics without a corresponding reduction at call sites.

This yields an asymmetry to use as a test:

- **If the use site must restate the marker**, the feature is actually an argument. It should be a
  type parameter, not a qualifier.
- **If the use site cannot recover the marker from the declaration and context**, the feature is
  actually unstated information. It should be an explicit argument, not an inferred qualifier.
- **If neither is true**, the marker is genuine agreement: the declaration carries it, the use site
  omits it, and inference recovers it. That is the only case where inflection is cheaper than a type.

## 4. Lexical first: the staging rule

The central proposal is a staging rule, not a list of keywords:

```
lexical representation  →  surface sugar  →  qualifier
(open, precise)            (ergonomic)       (closed, defaultable)
```

Each stage must satisfy three requirements before the next is considered:

1. **A lexeme exists.** There is a named type or explicit form that carries the semantics without
   inference. It is the denotation of the inflected form.
2. **The expansion is total.** Every inflected form has a canonical, deterministic expansion into the
   lexical form. If the expansion cannot be written, the inflection has no specification.
3. **The lexical form remains the oracle and the escape hatch.** It is what documentation, error
   explanations, and generated interfaces use. The inflected form is an abbreviation, not a second
   semantics.

The natural-language analogue is grammaticalization, and the requirements mirror its constraints: a
grammatical morpheme is derived from a lexical item, its meaning is a bleached version of that item,
and the lexical source remains available in the lexicon. The design warning is the same: **semantic
bleaching is the failure mode.** If `ongoing` loses the precise cardinality, laziness, replay, and
effect meaning of its backing type, the qualifier is no longer an abbreviation; it is a new, vaguer
language that happens to share a word with the old one.

The unit of design is the **paradigm**, not the word. A paradigm is a closed dimension with a small
set of forms and a default. `scoped`, `once`, and `mut` are cells in an ownership/affinity paradigm.
Cardinality is a three-cell paradigm. Effects are not a paradigm: user-declared effects form an open,
structural row, so `performs` is a structural construct, not an inflection.

Two registers should be expected to coexist indefinitely, as they do in natural languages. The
explicit form serves precision, diagnostics, generated code, and unusual cases; the inflected form
serves the common case. The goal is not to eliminate the explicit form. The goal is to make the
common case shorter without making the uncommon case impossible.

## 5. The promotion and demotion test

A distinction may be promoted from lexical to inflected when all of the following hold:

- **Expansion.** The lexical expansion is writable and deterministic.
- **Closed.** The dimension has a small, fixed set of values. A growing set is a type parameter.
- **Orthogonal.** The dimension is independent of existing qualifiers. Syncretism is cheap in
  natural language and expensive in a type checker; one axis per position.
- **Defaultable.** The unmarked form has a clear default, and inference recovers the marked form at
  the sites that need it.
- **Proportional.** The marker removes more tokens at use sites than it adds at declarations. If it
  merely moves the same information, it is notation, not abstraction.
- **Generic-safe.** The construct does not force every user-written generic to take a new parameter.
  If `fn f<T, C>(xs: Seq<T, C>)` becomes mandatory, the qualifier has de-grammaticalized; it is a type
  again.
- **Explainable.** Diagnostics can state the expansion and the inference in one sentence.

A construct should be **demoted back to a type parameter** when any of these appears:

- It needs to be passed explicitly through user generics.
- It must be restated at most call sites.
- Its values keep growing or interact combinatorially with other dimensions.
- Its errors require invoking several inference rules to explain.
- It is common but not *recoverable*: frequency alone is not enough.

This is the discipline that keeps inflection from becoming a second, less precise type system.

## 6. Worked example: cardinality, effects, and totality

The sequence family is the best test case because it exposes all three dimensions at once: how many
values a producer yields, whether consuming them performs effects, and whether the producer
terminates.

### 6.1 The sequence lexeme

A finite list and a potentially infinite sequence are different lexemes, not two qualifiers on one:

- `List<T>` is inductive: `μX. 1 + T×X`. Every value has a finite normal form, and `fold` terminates.
- `Stream<T>` is coinductive: `νX. T×X`. There is no terminal constructor; you observe or unfold.

`Stream<T>` already says "can be unbounded." `List<T>` structurally cannot be infinite. A named
sequence type expresses potential infinity through its eliminator, not through a tag. If `Stream`
offers an exhaustive terminal such as `toList`, it has smuggled an inductive eliminator into a
coinductive type; that is where the partiality comes from.

### 6.2 The cardinality refinement

If a static guarantee is wanted, it belongs on the sequence constructor as a closed refinement:

```
Seq<T, C>     C ∈ { Bounded, Unbounded, Unknown }
Bounded <: Unknown
Unbounded <: Unknown
```

The useful polarity is easy to miss. Exhaustive consumers need **Bounded**; the default is
**Unknown**; **Unbounded** is a positive producer guarantee. If the only verdicts are `Unbounded` and
`Unknown`, then `toList()` must be rejected on every stream, including `Stream.fromArray([1, 2, 3])`.
That is why the consumer-side key is `Bounded`, not `Unbounded`.

`Unbounded` can only be under-approximated. `filter` is the counterexample: an infinite source
filtered by a predicate may satisfy it finitely or infinitely, and no structural rule can decide.
This is a property of the operation, not a gap in inference, so the algebra must stay conservative.

| Operation | Result | Reason |
| --- | --- | --- |
| `take(n)`, `takeWhile`, `takeUntil`, `limit(n)` | `Bounded` | A finite observation is requested |
| `map(f)` | `C` preserved | Elementwise and total |
| `zip(bounded, x)` | `Bounded` | The shorter side bounds the result |
| `zip(unbounded, unbounded)` | `Unbounded` | Both sides are total |
| `filter(p)`, `dropWhile(p)` | `Unknown` | The predicate may accept finitely many positions |
| `flatMap(f)` | rule depends on source and range | A bounded source with a bounded range stays bounded |

The re-bounding methods are easy to express because their result does not depend on the receiver's
index. The **preserving** methods are the cost: `map` must be cardinality-polymorphic, and so must
every user generic that wants to keep the refinement. That is precisely the ceremony bill §5 warns
about. Until that polymorphism is justified by broad use, cardinality stays lexical.

### 6.3 What the marker says about the value

`Unbounded` says nothing about representation. The cursor, descriptor, ownership, aliasing, and
effect row are unchanged. It is an **extensional** property: the value denotes a total map from
positions to elements with no terminal observation. It constrains which eliminators are total; it
does not constrain construction or storage. This is why it does not belong in the same slot as
`scoped` (origin and escape) or `once` (affine flow state), which are representational and close
soundness gaps. Cardinality belongs with termination and partiality, next to `diverges`, not with
value qualifiers.

### 6.4 `ongoing` and deferred effects

`Stream<T>` is a one-shot lazy pipeline whose terminal operations close the cursor. If a lazy
sequence's callbacks may perform raised effects, the effect row has to live somewhere: either as a
second type argument threaded through every combinator (`Stream<T, E>`), or as an inflection on the
result.

This is the one version of `ongoing` that could earn its place. If `ongoing T performs E` means "the
effect happens during consumption, not during construction," and combinators preserve the row, then
the inflection removes a type parameter while closing a real soundness gap. Without that, `ongoing`
is a spelling of `Stream` with extra declaration ceremony and no pro-drop benefit.

Cardinality must also stay separate from **replay**. A lazy source can be one-shot; "ongoing" in the
colloquial sense suggests repeatability, which is an affinity question, not a cardinality or effect
question. Keep the dimensions apart.

### 6.5 `diverges` and productive infinity

`Unbounded` is not `diverges`. An infinite stream is productive codata: every observation yields. A
divergent loop never yields. Natural-language telicity makes the distinction vivid: unbounded is
atelic and productive; divergence fails to culminate. `take(n)` bounds the former and cannot rescue
the latter.

`diverges` is a totality property, not an ordinary effect. It has no handler in the usual sense. If it
is modeled as an effect row entry, every function above a server loop must repeat it and nothing is
gained. It should be inferred in bodies and surfaced only where a guarantee depends on it: totality
checks, compile-time evaluation, initialization, and contexts that promise termination. `Never` may
already carry the visible part of the signal.

### 6.6 Verdict for the sequence family

- **Cardinality:** lexical for now. Build it as a library type with an explicit index, measure call
  sites, and consider a producer-only surface form later. Do not add a general value qualifier.
- **`ongoing`:** do not add it as a Stream alias. Prototype it only as a lazy result carrying a
  deferred effect row; promote it only if it removes effect threading in combinators and user code.
- **`diverges`:** do not add a propagating row qualifier. Prefer opt-in totality where a guarantee is
  actually consumed, with `Never` as the visible bottom type.

## 7. Grammaticalization as a migration model

Language change is not replacement by decree. It is gradual, usage-driven, and layered:

- Old and new forms coexist, often permanently in different niches.
- A form spreads when it becomes more useful in a domain, not when speakers are scolded.
- Analogy and reanalysis regularize; sound change erodes.
- The cline is periphrasis → clitic → affix, which is the same shape as lexical → sugar → qualifier.

The design translation is direct. An old form does not need to be deleted; it needs to **lose its
niche**. A new form does not need to be mandated; it needs to become the only useful choice in the
domain that matters. Migration tooling is the analogue of analogical leveling: it propagates the new
pattern mechanically, which is what makes the change tolerable.

A warning without a fix is the prescriptivist failure mode. It tells every author that the old form
is wrong, everywhere, without reducing the work of changing it. Under `--deny-warnings`, it is a
failing build for a preference. That is the opposite of proportional inference: all of the ceremony,
none of the recovery.

## 8. Diagnostics by function

Migration diagnostics should be classified by what they *do*, not only by severity:

| Kind | Function | Default effect | Example |
| --- | --- | --- | --- |
| **Correctness** | The program is ambiguous or unsound | Error; warning only where a policy opts in | A missing witness, an ambiguous selection |
| **Scope degradation** | The old form still works, but no longer in this domain | No build failure; diagnostic at the use site that lost resolution | An anonymous witness used across a file boundary |
| **Machine reanalysis** | The compiler can infer and apply the replacement | Opt-in rewrite (`zeron fix` or a code action) | Naming an anonymous witness, adding a witness import |
| **Migration hint** | The compiler can describe but not apply the change | Hint in the editor; summary in `check`, not a per-declaration warning | "This form will become file-local; name it to export it" |

The rule that ties the table together:

> **A migration diagnostic should carry its own inference.** If the compiler can infer the replacement
> form, it should offer or apply it. If it cannot, it should wait, degrade scope, or report at the
> boundary where the old form fails — not fail the build for incomplete adoption of a preference.

This separates preference from correctness. `--deny-warnings` should continue to fail on ambiguity and
unsoundness. It should not fail merely because a project has not finished adopting an optional form.

The current toolchain does not have a general `zeron fix` command. Repair suggestions and language
server code actions are the subject of [ZEP-0193](../zeps/ZEP-0193.md); a CLI entry point would be a
separate tooling decision. This document uses "machine reanalysis" for the capability and `zeron fix`
only as its prospective name.

## 9. Case study: unnamed witnesses

[ZEP-0114](../zeps/ZEP-0114.md) introduced named witness declarations and deprecated anonymous ones
with a replacement warning: anonymous witnesses remained package-scoped during the migration release,
continued to be exported under synthetic names, and were to be rejected one release later. The
warning names the replacement, but an automatic rewrite was not part of the shipped path. This is the
case that prompted the present document, and it is a clean example of the difference between a
normative and a functional migration.

### 9.1 Why the warning was the wrong instrument

The warning is **normative and global**. It fires on every anonymous declaration, whether or not
anything depends on the behavior that is being removed. Most anonymous witnesses are probably local
to the file or package that declares them; those uses are not the problem the change is trying to
solve. Warning on all of them asks every author to perform the same migration everywhere, at once,
with no machine assistance. Under `--deny-warnings`, the full test suite cannot recover until every
site is rewritten by hand, including sites that never needed a name.

The warning is also attached to the wrong site. The declaration is harmless where it is local. The
problem appears at a **use** that needs the witness to cross a file or package boundary. Warning on
the declaration points at the symptom, not at the decision.

### 9.2 A functional alternative

Instead of a loud deprecation, degrade the old form's scope and put the diagnostic where the new form
becomes necessary:

- An anonymous witness becomes **file-local**: it is visible to uses in its own file and no longer
  participates in package-wide activation or synthetic export.
- A use that needs the witness across a file boundary fails to resolve. The diagnostic there names
  the anonymous declaration, explains that the form is file-local, and offers the named replacement.
- The editor hint and any `zeron fix` rewrite attach to that use site. The compiler proposes a name
  derived from the contract and target, and the edit is deterministic.
- File-local uses continue to work indefinitely. The anonymous form keeps a niche; the named form
  owns the interface.

This is grammaticalization pressure rather than prohibition. The old form retreats to the local
register; the new form claims the exported register. No author is asked to change a declaration that
is working. The migration is concentrated at the boundary where the old form is genuinely
insufficient.

### 9.3 Why this is better, and what it costs

The benefits are proportional feedback and a machine-applicable target:

- No global warning noise; no `--deny-warnings` failure for a stylistic preference.
- The diagnostic appears where the author must make a decision.
- The rewrite is local and testable, because the affected sites are exactly the cross-file uses.
- The language keeps both registers, which is a stable equilibrium rather than a permanent
  deprecation debt.
- If the anonymous form is later removed, the surviving uses are already local and mechanically
  rewritable.

The costs are real and must be handled:

- **A silent scope contraction is worse than a warning if it is unexplained.** The use-site
  diagnostic is mandatory, not optional. It must name the declaration and the replacement.
- **Name generation can be ambiguous.** Two anonymous witnesses for the same contract and target in
  one file are already suspicious; the rewrite must refuse rather than guess, and the diagnostic must
  say why.
- **Activation changes can change selection.** Removing synthetic export from a package-wide
  anonymous witness can change which evidence is selected. The degradation must be specified in the
  visibility and activation rules, not discovered at runtime.
- **Variation can persist forever.** That is acceptable if the two registers have distinct scopes. It
  is not acceptable if the old form remains a silent alternative with the same reach.
- **The rewrite must be total and idempotent** for affected sites, or the hint is merely a warning
  with better manners.

### 9.4 What would need validating

Before revising ZEP-0114, measure the niche:

- How many anonymous witnesses are used across files or packages in the standard library, examples,
  and tests?
- How many of those uses would fail under file-local visibility, and how many would be rewritten
  mechanically?
- Are there cases where the anonymous form is required for activation and cannot be named, such as
  compiler-derived or default witnesses? (Those are already synthetic and should be excluded.)
- Does the proposed name derivation collide with witness names in the same package, and does the
  rewrite have a deterministic conflict policy?

If most anonymous witnesses are already local, the warning was misfiring on the majority and the
degradation is both smaller and more honest. If most are cross-file, the migration is real and the
fix must ship before the scope change, not after it.

This section is a retrospective and a candidate revision, not a change to shipped behavior. Reopening
ZEP-0114 would require its own proposal and migration plan.

## 10. Open questions

- Should the lexical-first rule and the promotion/demotion test become part of the ZEP template, or
  remain a design-document heuristic?
- Should migration hints have stable codes separate from warnings, so tooling can count adoption
  without failing builds?
- How should generated names be chosen for machine reanalysis, and where should collisions be
  reported: at the anonymous declaration, the use site, or both?
- Is permanent layering acceptable for every deprecated form, or should some forms have a scheduled
  removal once their niche is gone?
- When cardinality or effect facets are prototyped in the library, what usage threshold justifies
  promoting them to syntax? Frequency alone is not enough; recoverability is the gate.
- Can `zeron fix` be specified as a sequence of idempotent, independently testable migrations rather
  than a single rewrite engine?

## 11. References

- [design-document-04](design-document-04_mutability.md) — mutability and value qualifiers.
- [design-document-13](design-document-13_typed-raised-effects.md) — typed raised effects and rows.
- [design-document-15](design-document-15_type-class-witnesses-and-generic-bounds.md) — contracts,
  witnesses, and evidence.
- [design-document-19](design-document-19_generic-type-system.md) — generic admissibility and
  qualifier interaction.
- [design-document-22](design-document-22_scoped-and-affine-resources.md) — `scoped` and `once` as
  representational modes.
- [design-document-23](design-document-23_container-admissibility-and-one-shot-collections.md) —
  container qualifiers and one-shot collections.
- [ZEP-0114](../zeps/ZEP-0114.md) — named witnesses and the anonymous-witness migration.
- [ZEP-0115](../zeps/ZEP-0115.md) — warning-severity compiler diagnostics.
- [ZEP-0193](../zeps/ZEP-0193.md) — repair suggestions and language server code actions.
