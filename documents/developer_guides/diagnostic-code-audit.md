# Diagnostic code audit: overused codes and split candidates

| Field | Value |
| ----- | ----- |
| Status | Audit / inventory |
| Scope | Emission sites for every `ZR####` code in `src/main/java` |
| Date | 2026-12-01 |
| Baseline | Branch `zeron-0.10.0`, 64 catalog entries, 920 emission sites |

This document measures how each diagnostic code is actually used, so split decisions can be made
from evidence rather than from the catalog titles. It is an audit, not an accepted design: no code
is renumbered or retired here. Adding a code is phase-local work; moving an existing site to a new
code changes a user-visible code and is therefore a breaking change (`CHANGELOG.md`) under
[`diagnostics-and-error-codes.md`](./diagnostics-and-error-codes.md#code-ranges).

## Implementation status

The counts and tables below record the pre-change baseline. Every split recommended here has since
been implemented. `ZR2015` retains declaration-shape rules and is titled "Invalid declaration
shape"; `ZR2029`–`ZR2034` carry the effect, suffix, protocol, contract-implementation, derivation,
and top-level families; `ZR2035`–`ZR2042` carry opening patterns, reified type use, witness
declarations, witness lookup, handler forms, annotations, scoped-value use, and patterns. `matches`
restrictions moved to `ZR2010`, sealed-contract declaration checks to `ZR1110`, and the misrouted
`ZR2012`, `ZR2003`, and `ZR1104` sites to their family codes. `ZR1004` literal-range sites are
retained by design under the literal-domain exception defined by
[ZEP-0217](../zeps/ZEP-0217.md). `ZR2008` is now "Invalid match expression".

## Method

1. Every `DiagnosticCatalog.<CONST>` reference in `src/main/java` was counted as one emission site.
   Test sources are excluded. Helper paths (`Resolver.entryError`, `AnnotationResolver.record`,
   `ResolutionDiagnostics.abort`) funnel many logical errors through one catalog reference, so the site
   counts below are a lower bound on how many distinct rules a code actually carries.
2. The message literal at each site was extracted and grouped by the language rule it enforces,
   then cross-checked against the surrounding resolver or parser code.
3. Counts are per site, not per unique message. Several codes repeat the same message from
   different call paths.

## Site counts

Codes above ten sites; the remaining thirty codes are listed in the appendix.

| Code | Title | Sites | Distinct rule families |
| --- | --- | --- | --- |
| `ZR2005` | Invalid generic use | 96 | 7 |
| `ZR1108` | Invalid declaration structure | 94 | 5 |
| `ZR2009` | Invalid member access | 89 | 6 |
| `ZR2015` | Invalid declaration or program structure | 67 | 10 |
| `ZR2008` | Invalid sealed contract or match | 53 | 4 |
| `ZR2002` | Duplicate or conflicting name | 47 | 5 |
| `ZR2006` | Argument or parameter count mismatch | 43 | 4 |
| `ZR2007` | Invalid Java interop binding | 38 | 3 |
| `ZR2012` | Mutation is not permitted | 34 | 3 |
| `ZR2003` | Invalid or conflicting import | 33 | 2 |
| `ZR2004` | Inaccessible declaration | 26 | 1 |
| `ZR2014` | Type mismatch | 25 | 5 |
| `ZR1105` | Invalid generic declaration | 24 | 2 |
| `ZR2010` | Invalid operator, cast, or type test | 23 | 2 |
| `ZR2001` | Name not found | 19 | 1 |
| `ZR2024` | Unsupported Java interop feature | 18 | 2 |
| `ZR1116` | Invalid contract member declaration | 18 | 2 |
| `ZR1101` | Expected syntax | 16 | 1 |
| `ZR2013` | Nullable value requires handling | 16 | 1 |

The distribution is the first finding: the five largest codes carry 399 of 920 sites (43%), and the
top ten carry 594 (65%). The catalog has 64 codes, but nearly two thirds of all diagnostics land in
ten of them.

## `ZR2015` — the case for a split

`ZR2015` was titled "Invalid declaration or program structure" and its explanation said it covered
"a semantic rule not covered by a more specific diagnostic family." That last clause was the design
defect: it was a fallback code with no rule of its own. Sixty-seven sites span ten unrelated
subsystems, and the sites are spread across eleven files in every resolution module.

| Rule family | Sites | Representative message | Proposed destination |
| --- | --- | --- | --- |
| Effect declaration and hierarchy | 16 | ``An effect cannot name itself as an effect supertype.`` / ``Effect supertypes form a cycle through `X`.`` / ``Undeclared raised effects: …`` / ``A performs clause may contain at most one effect-row variable.`` | New `ZR2029` "Invalid effect declaration" |
| Standard-library protocol contracts | 12 | ``Iterable contract must declare iterator().`` / ``Sink.add(T) must take a T.`` / ``Display must declare toString(): String.`` / ``The standard Eq<T> contract is not available.`` | New `ZR2031` "Standard-library protocol contract not satisfied" |
| Numeric literal suffix declarations | 10 | ``A numeric literal suffix must declare at least one factory.`` / ``An integer suffix factory must accept Int, Long, or String.`` | New `ZR2030` "Invalid numeric literal suffix" |
| Derived contract witnesses | 11 | ``Only products, sums, and transparent data classes can derive this contract.`` / ``Hashable derivation requires structural Eq derivation.`` | New `ZR2033` "Invalid derived contract witness" |
| Contract implementation completeness | 5 | ``Contract 'X' requires static method 'y', but this class provides no compatible public 'static fn' …`` | New `ZR2032` "Incomplete contract implementation" |
| `matches` operator restrictions | 3 | ``'matches' requires a nominal sum value.`` / ``'matches' requires one sum case pattern.`` | Existing `ZR2010` (operator/type test) |
| Top-level value declarations | 2 | ``Top-level values require an initializer.`` / ``Public top-level values must be immutable.`` | New `ZR2034` "Invalid top-level value declaration" |
| Property and data-class shape | 2 | ``A writable custom property requires a setter.`` / ``Data classes support auxiliary fields and computed properties, not stored properties.`` | Retained in `ZR2015` |
| Declaration shape, residual | 4 | ``A unary product is not supported…`` / ``Guarded newtypes require an immutable Int, Float, Boolean, or String representation.`` / ``Non-entry compilation-unit functions require an explicit return type.`` | Retained in `ZR2015` |
| Contract cycles | 1 | ``Contract requirements cannot contain a cycle.`` | Retained in `ZR2015` |
| Entry-point validation (helper) | 1 | Six `Resolver.entryError` call sites | Retained; consider `ZR1102` |

Consequences of the current arrangement:

- `zeron explain ZR2015` cannot teach the rule, because there is no single rule. The bundled page
  shows an uninitialized `let`, which is one of 67 sites and not even the most common one.
- The code crosses every phase boundary in resolution. Effect-row constraints inside type checking,
  derivation rules inside type-class evidence, and stdlib protocol checks all report the same code,
  so users cannot filter or suppress by concern.
- Two of the largest clusters (effects, stdlib protocols) have no other home in the catalog, while
  `ZR1110` (sealed contract declarations) and `ZR2016` (top-level cycles) prove that narrow codes
  are the established pattern.
- Splitting retains only 8 of 67 sites (12%) under `ZR2015`; those eight are genuine
  declaration-shape rules and would justify retitling the entry to "Invalid declaration shape".

### Suggested order for `ZR2015`

1. `ZR2029` effects — highest value: 16 sites, all in the effect subsystem, and none of them are
   declaration shape.
2. `ZR2031` stdlib protocols — 12 sites that a standard-library author needs to find directly.
3. `ZR2030` numeric suffixes — 10 sites, a self-contained feature with an existing explanation
   topic.
4. `ZR2033` derived witnesses — 11 sites, all in `TypeClassEvidence`; derivation has its own
   design document (`design-document-17`).
5. `ZR2032` and `ZR2034` are smaller but close the remaining gaps; then fold `matches` into
   `ZR2010` and retitle `ZR2015`.

## `ZR2005` — Invalid generic use

Ninety-six sites, seven rule families, and an overlap with two inference codes:

| Rule family | Approx. sites | Representative message |
| --- | --- | --- |
| Generic application, projection, and constructor arity | 14 | ``The Array type constructor expects one element type.`` / ``Only a higher-kinded type parameter can be applied.`` / ``Use-site projections are not supported for type constructors.`` |
| Opening patterns and existential types | 17 | ``An opening pattern type argument must be an exact type or a direct 'let' binder.`` / ``Anonymous existential requires a bound or marker.`` / ``A type bound to an opening pattern escapes its branch.`` |
| Type-parameter declaration capabilities (in the parser) | 14 | ``'reified' is a leading capability…`` / ``An effect-row type parameter cannot be reified.`` |
| HKT and witness target forms | 10 | ``Witness target must match the target type's complete type pattern.`` / ``Constructor patterns are only valid as HKT witness targets.`` |
| Effect-row rules | 8 | ``An effect row may contain at most one row variable.`` / ``Effect 'X' escapes its branch.`` |
| Inference-shape hints | 8 | ``A generic function value needs explicit type arguments or an expected function type.`` / ``Cannot infer type parameter 'T'.`` |
| Reified parameter usage | 6 | ``Function types cannot be reified in this version.`` |

`ZR2005` should become "generic application/projection" only. The opening-pattern cluster is flow
typing and belongs beside `ZR2010`; the parser cluster duplicates `ZR1105`; the inference hints
duplicate `ZR2022`. Roughly 40 of 96 sites are candidates to move without inventing a code at all.

## `ZR1108` — Invalid declaration structure

Ninety-four sites, but 85 are in `Parser` and are genuinely grammar-placement rules ("A variadic
parameter must be last", "The receiver parameter must be first", "Properties cannot be scoped").
The remaining sites are not parsing at all:

| Site | Message | Why it does not fit |
| --- | --- | --- |
| `ExpressionFlowResolver.java:940` | ``A dispose implementation cannot perform Await…`` | Effect semantics, resolved after parsing |
| `ExpressionFlowResolver.java:1547` | ``A dispose implementation cannot install a handler that captures a continuation…`` | Effect semantics |
| `ExpressionFlowResolver.java:1618` | ``Effect 'X' does not declare a response type, so its handler cannot resume.`` | Effect semantics |
| `ExpressionFlowResolver.java:1663`, `:1670`, `:1774` | Resuming-handler shape rules | Effect semantics |
| `ScopedFlow.java:240` | ``A scoped value cannot be stored in a global.`` | Scoped-value flow |
| `AnnotationResolver.java:332` (helper used by 11 call sites) | Every annotation error | Annotation validation |

Recommendation: new `ZR2037` "Invalid effect handler form" for the six handler/dispose rules, and
new `ZR2038` "Invalid annotation" for the annotation family (one code, eleven messages today).
That leaves `ZR1108` as a clean parser code with about 86 sites.

## `ZR2009` — Invalid member access

Eighty-nine sites across six families, of which two are not member access:

- Scoped-value flow rules (15 sites, all `ScopedFlow`): "A scoped value can only be used through
  'scoped' members", "A scoped block receiver cannot read field or property X". These are the
  `scoped` feature's rules, not member lookup. A `ZR2039` "Invalid scoped-value use" would match
  how `scoped` already has its own design surface.
- Type-class witness and member ambiguity (about 12 sites in `TypeClassEvidence` and
  `MemberInteropResolver`): "Ambiguous witness for contract X", "No HKT witness provides X",
  "Member is ambiguous across the type parameter's contract bounds". These belong with contract
  evidence, not with nominal member access.
- Continuation/resume protocol rules (about 6 sites): "'resume' expects exactly one response
  argument", "A continuation only provides 'resume', 'cancel', and 'isDone'".

The residual member/method/property lookup sites are cohesive and should keep the code.

## `ZR2008` and `ZR2006` — pattern and call families

`ZR2008` mixes sealed declaration checks (12 sites, all `DeclarationResolver`) with match
semantics (about 10), pattern type checking (about 18), applied generic patterns (about 8), and
OR-pattern rules (4). The sealed checks are already a parsing code in the parser (`ZR1110`), so
those twelve sites are a straight move to `ZR1110`; no new code is needed.

`ZR2006` is mostly call arity and is well named, but it also carries spread-argument rules (6 sites:
"Only a variadic parameter can receive a spread argument", "A call may contain at most one spread
argument") and pattern arity (7 sites: "Sum case expects N patterns", "Data-class pattern expects
N patterns"). Pattern arity belongs with the pattern code; spread rules would be cleaner as their
own code.

## Misclassified sites and duplicate messages

These are defects independent of any split; several can be fixed without a new code.

| Finding | Site | Detail |
| --- | --- | --- |
| Name resolution reported as a mutation error | `ExpressionFlowResolver.java:675` | ``Unknown value 'x'.`` uses `ZR2012`; it is `ZR2001` |
| Ambiguous names reported as import errors | `MemberInteropResolver.java:3356`, `:3383`, `:3413`, `:3494`, `:1592` | Ambiguous type/function/namespace/extension uses `ZR2003`, but no import is involved; `ZR2002` is the family |
| ~~Scanning code used during typing~~ | `ExpressionFlowResolver.java:202`, `:293`, `:300`, `:4302` | Superseded by [ZEP-0217](../zeps/ZEP-0217.md): literal value-range checks are a deliberate literal-domain exception, so resolver use of `ZR1004` is intended. |
| Interop-generics limitation in three codes | `Parser.java:1238` (`ZR1104`), `DeclarationRegistry.java:528` (`ZR2024`), `TypeResolver.java:337` (`ZR2007`) | The same "external functions cannot be generic" rule appears as three different codes |
| Same message, two codes | `Parser.java:1020` (`ZR1108`) and `StatementResolver.java:115` (`ZR2015`) | "Extensions can target only nominal Zeron types and supported built-in types." |
| Same message, two codes | `DeclarationResolver.java:830` (`ZR2015`) and `ImportResolver.java:156` (`ZR2003`) | "The built-in 'L' suffix is reserved." |
| Same message, two codes | `Parser.java:2554` (`ZR1110`) and `DeclarationResolver.java:327` (`ZR2008`) | "A sealed contract must declare at least one permitted class." |
| Same rule, three codes | `Parser.java:182` (`ZR1107`), `DeclarationResolver.java:826` (`ZR2002`), `:840` (`ZR2002`) | One-factory-per-suffix-category rule |
| Public top-level value rule in two codes | `Parser.java:1151` (`ZR1103`), `DeclarationRegistry.java:388` (`ZR2015`) | "Public top-level values must be immutable." |

## Documentation drift found during the audit

Both items below were found during the audit and have since been corrected:

- `diagnostics-and-error-codes.md` previously listed the resolution range as `2001`–`2026` and
  warnings as `3010`–`3017`, omitting `ZR2027`, `ZR2028`, and `ZR3020`. It now tracks the catalog's
  current ranges (`2001`–`2044` and `3001`, `3010`–`3021`).
- `DiagnosticCatalogTest` previously asserted 64 entries. It now asserts the current count, 81.
  Every new code still requires that number plus a new explanation resource, an `errors.md` line,
  and a title that matches the resource heading.

## Recommended sequence

1. Fix the misclassifications that need no new code: `ZR2012` → `ZR2001`, the ambiguous-name sites
   → `ZR2002`, the sealed-declaration cluster → `ZR1110`, and the duplicate messages (choose one
   code per rule). **Done.**
2. Split `ZR2015` into `ZR2029`–`ZR2034` as tabulated above. This is the highest-value change: it
   removes a fallback code, and every target family has owners already. **Done.**
3. Move `ZR2005` inference hints to `ZR2022` and its parser cluster to `ZR1105`; then decide
   whether opening/existential patterns warrant their own code. **Done:** hints moved to
   `ZR2022`/`ZR2023`, and openings report `ZR2035`.
4. Split `ZR1108` (handler/dispose and annotations) and `ZR2009` (scoped flow) only after the
   `ZR2015` work lands, to keep each change reviewable. **Done:** `ZR2039`, `ZR2040`, `ZR2041`, and
   the witness codes `ZR2037`/`ZR2038` now carry those families.

Because moving sites changes the code a user sees, each split needs a `CHANGELOG.md` entry and, if
the touched families are release-scoped, a workstream part. Adding a code and its explanation is
otherwise a routine change and does not need a ZEP.

## Appendix: codes with ten or fewer sites

| Code | Sites | Code | Sites |
| --- | --- | --- | --- |
| `ZR1107` | 10 | `ZR1113` | 3 |
| `ZR1106` | 10 | `ZR1102` | 2 |
| `ZR2022` | 9 | `ZR1115` | 2 |
| `ZR2017` | 9 | `ZR2016` | 2 |
| `ZR1112` | 9 | `ZR1111` | 2 |
| `ZR1104` | 9 | `ZR3001` | 2 |
| `ZR1004` | 8 | `ZR2018`, `ZR2019`, `ZR2011`, `ZR2020`, `ZR2026`, `ZR2027`, `ZR2028`, `ZR1114`, `ZR3010`–`ZR3020` | 1 each |
| `ZR2023` | 8 | `ZR1001`, `ZR1002`, `ZR1003`, `ZR1007`, `ZR1005` | 1 each |
| `ZR1109` | 8 | `ZR4001`, `ZR2021`, `ZR1110` | 3 |
| `ZR1006` | 7 | `ZR2025`, `ZR1103` | 4 |

Several single-site codes are deliberately narrow (`ZR2018`, `ZR2019`, `ZR2026`), which confirms
that splitting is consistent with the existing catalog rather than a departure from it.

## Related

- [`diagnostics-and-error-codes.md`](./diagnostics-and-error-codes.md)
- [`testing-and-verification.md`](./testing-and-verification.md)
