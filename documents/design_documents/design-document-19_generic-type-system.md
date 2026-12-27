# Generic Type System: Current Semantics and Roadmap

## Status and scope

This document is the current cross-cutting overview of Zeron's generic type system. It consolidates
implemented features, known limitations, acceptance criteria, and a roadmap. Detailed feature
decisions remain in their respective ZEPs and design documents; this document does not replace them.

The generic system is intentionally bounded rather than a complete implementation of System F or a
general-purpose constraint solver. Source-level generic identities are preserved for checking and
library metadata, while JVM method descriptors erase type parameters unless a bridge or hidden
evidence parameter is required.

Pattern matching has its own design document. Generic arguments are not generally runtime
discriminators: an unknown or erased scrutinee cannot be narrowed to a specific generic
application by a pattern. The explicit exception is a descriptor-backed source (a closed
application, a `reified` parameter, or a reified anonymous existential), which ZEP-0122 permits
to use top-level applied patterns and ZEP-0104 permits to use exact `is`/`as?` tests. An explicit
safe projected view may still be used for a raw-class test, with the binding retaining that
projection. See
[design-document-16_patterns-and-pattern-matching.md](design-document-16_patterns-and-pattern-matching.md).

## Current model

Generic parameters are scoped to their declarations. Resolution substitutes source-level type
arguments through callable, nominal, nullable, reference, array, and function descriptors. Calls
infer substitutions from supported argument shapes and contextual information, validate bounds, and
retain the resolved source types for subsequent checking. The compiler emits erased JVM
representations and uses casts, boxing, unboxing, generated function adapters, or hidden evidence
where required.

ZEP-0109 adds a source-level rank-2 universal: a function type may quantify its own binders, as in
`<T> (T) -> T`, and a binder-prefixed lambda introduces such a value. Rank-2 function types compare
up to alpha-renaming with identical bounds and markers. A bare generic named function reference
eta-expands when the expected function type is fully polymorphic, and each application instantiates
the value's binders independently. The first implementation slice supports unbounded, non-reified
values through the existing erased function shape; binders that need hidden evidence or runtime
descriptors are diagnosed until the adapter ABI lands.

ZEP-0232 adds source-level evidence-indexed type parameters for classes, functions, and methods.
A binder `T with w: Contract` declares a named witness parameter and `T with w` applies it; the
index participates in source-level type identity (with canonical defaulting by omission and
alpha-equivalence for binder variables), forwards through generic declarations and calls, and is
erased from runtime descriptors and fields. Indexed parameters are invariant, wildcards cannot
carry witnesses, and runtime `is`/`as?` tests reject indexed applications. API-index schema 39
preserves binders and applied witnesses across separate compilation. ZEP-0233 later adopts the
binders in the standard hash-based and sorted collections while keeping defaulted spellings
canonical.

Unannotated generic parameters are invariant. Generic classes, contracts, sums, and products may
declare checked covariant parameters with `out`; use-site `out T` and `in T` projections provide
restricted views of invariant types. These mechanisms are distinct and are specified in
[ZEP-0051](../zeps/ZEP-0051.md), [ZEP-0052](../zeps/ZEP-0052.md), and
[ZEP-0113](../zeps/ZEP-0113.md). Projections over sum and product applications remain rejected.
The star view `F<*>` is sugar
for `F<out Any?>`; `F<: bounds + markers>` instead introduces a method-local hidden type parameter
with inherited bound evidence and an optional runtime descriptor. ZEP-0104 restricts the second
form to direct callable-parameter arguments and implicitly packs call-site arguments into it.
ZEP-0105 adds branch-scoped opening for those views: a direct `if` or `while` condition such as
`box is Box<let T>` introduces a fresh binder for the true branch and refines the tested binding to
`Box<T>`. Binders inherit bounds, evidence, descriptors, or a known concrete argument from the
source type; opening never synthesizes evidence. A total pattern makes the false path unreachable.

Contract bounds retain applied arguments during source checking even when their JVM representation
is erased. Generic functions, methods, classes, and contracts use the implemented contract-bound
and hidden-evidence model described in
[design-document-15_type-class-witnesses-and-generic-bounds.md](design-document-15_type-class-witnesses-and-generic-bounds.md).
Higher-kinded constructor bounds are the first-order subset specified by
[ZEP-0019](../zeps/ZEP-0019.md).

Higher-kinded contracts may provide receiver-based or receiverless non-static default operations.
Their bodies can use the declaring contract's operations and operations from its transitive
`requires` graph. Explicit implementations override defaults; unrelated inherited defaults require
an explicit implementation to resolve the conflict. Defaults are compiled as static helpers on the
contract artifact and remain available to separately compiled clients. See
[ZEP-0078](../zeps/ZEP-0078.md).

Generic type parameters admit non-null, read-only arguments by default. `T admits nullable` explicitly
permits nullable arguments, and `T admits mutable` permits mutable-reference arguments without granting
mutation operations to the generic body. `nullable` and `mut` may be combined; `effect` is exclusive
with both and restricts a parameter to effect types for exact propagation through `perform` and
`performs`. A mutable view of an effect value is normalized to its nominal effect identity rather than
propagated as part of the effect type. Generic perform sites perform a runtime marker check because
type arguments erase on the JVM.
Mutable admissibility is checked at each generic argument boundary; nested generic applications
enforce their own parameter policies.

`admits scoped` and `admits once` extend the same admissibility framework to non-escaping and
at-most-once type arguments. A declaration may receive a scoped or affine argument only when the
corresponding parameter opts in. A generic body is checked under the relative qualifier assumption:
the argument may be qualified with an unnameable relative origin or affinity, and the body must be
sound for the stronger case. A qualified element argument normalizes to a qualifier on the container
as a whole (`Box<scoped T> => scoped Box<T>`), and element-returning members are rewritten at the
call site to the receiver's origin or affinity. The container stays invariant until a no-leak proof
for covariance is established. See
[design-document-23](design-document-23_container-admissibility-and-one-shot-collections.md) for the
container rules and [design-document-22](design-document-22_scoped-and-affine-resources.md) for the
underlying value model.

Inside a generic body a value of type `T admits nullable` is possibly null and opaque, because the
declaration admits arguments such as `String?` and substitution is erased. Member access,
contract-bound operations, operators, iteration, indexing, and passing it to a parameter whose type
does not admit `null` (including `Any`) require a non-null region established by a `null` check,
including the early-exit form. Safe navigation yields a nullable result, `!!` asserts non-nullness,
and an assignment ends the refinement. Call-site substitution is unaffected: `T` is replaced by the
argument the caller supplies, so `T = String` keeps a non-null result. The diagnostic is `ZR2025`,
and no run-time null check is inserted.

Imported Java generic parameters retain their existing
nullable- and mutable-admitting behavior because Java declarations do not provide reliable
nullability or capability metadata.

## Feature and limitation matrix

| Area | Current state | Limits and follow-up |
| ---- | ------------- | -------------------- |
| Generic functions and methods | Implemented. Calls accept explicit type arguments or infer them from supported arguments and contextual lambdas. Generic method signatures compose with receiver substitutions. | No general subtype solver or overload search. A type variable left unresolved by supported constraints requires an explicit argument. Expected result types alone do not generally infer function-call type arguments. |
| Generic classes and contracts | Implemented. Type arguments are substituted through members, constructors, conformance, and library metadata. Constructor calls can use argument and expected-type constraints. | No implicit raw view. Inference is bounded and does not compute an arbitrary common supertype. Standalone class references and later statements do not provide constraints. |
| Declaration-site variance | Implemented for checked covariance using `out` on classes, contracts, sums, and products; unannotated parameters remain invariant. Unsafe positions are rejected. | Declaration-site contravariance is not part of the implemented model. Arrays, mutable references, writable properties, mutable fields, and generic effects retain their documented invariance rules; use-site projections over ADT applications are rejected. |
| Use-site projections | Implemented for `out T` and `in T` generic applications, including supported imported Java generic signatures and wildcard mappings. | Capture is limited to the supported member-resolution model. Raw Java types, generic arrays, and unsupported Java signature forms remain unsupported. |
| Contract bounds and witnesses | Applied contract bounds, multiple bounds in supported declarations, HKT constructor-family evidence, and non-nominal witnesses are implemented. | Mutating bound calls require a mutable receiver view and admissible arguments; `T admits mutable` admits mutable-reference arguments but grants no operations. Generic functions still require explicit `Numeric<T>`, `Fractional<T>`, or `Comparable<T>` bounds; ZEP-0133, shipped in `0.8.0`, infers numeric or comparison bounds for eligible typeless `let`-bound lambdas. The witness solver rejects overlaps it can identify; complete generic-pattern overlap analysis remains follow-up hardening. |
| Higher-kinded abstractions | The first-order constructor kind `F<_>`, constructor bounds, associated evidence, and receiver-based or receiverless non-static default operations are implemented. Default bodies can use operations from their contract's transitive `requires` graph and are available across compiled-library boundaries. | Static HKT defaults, unrestricted higher-kinded polymorphism, and type-level computation are not supported. Unrelated inherited defaults need an explicit implementation to resolve conflicts. |
| Generic function values | Generic named functions can be explicitly specialized or specialized from a fully constraining expected function type. A constrained rank-1 scheme is implemented for supported immutable `let` lambda initializers. ZEP-0109 implements rank-2 polymorphic function types, generic lambdas, alpha-equivalent assignment, eta-expansion of generic named functions, per-application instantiation, the hidden-slot adapter ABI for bounded and `reified` binders, and separate-compilation preservation. | Mutable polymorphic bindings, generic SAM implementations, nested schemes, rank-3 values, explicit `forall`, partial function specialization, and arbitrary lambda-valued expressions remain unsupported; effect-kinded binders and binder-dependent effect rows are deferred. |
| Type inference | Bounded structural inference is implemented for functions, methods, constructors, arrays, function types, and supported variance/projection contexts. Conflicts and unresolved variables are diagnosed. | Inference is not a general-purpose constraint solver. Inference from result types alone and common-supertype inference are not general features. Exact variance/projection inference boundaries should be maintained by tests as the implementation evolves. |
| Java generic interoperability | Supported class/member signatures, generic methods and constructors, supported bounds, wildcard projections, explicit/inferred method arguments, and erased invocation are implemented by ZEP-0048. | Raw types, generic arrays, unsupported bounds/signatures, generic `throws` variables, and inherited-member discovery remain unsupported. Java callback/SAM conversion is implemented for effect-free lambdas and top-level function references under ZEP-0148; implicit conversion of stored function values remains unsupported. |
| Generic admissibility markers | Implemented in ZEP-0010, ZEP-0055, and ZEP-0062. Nullable and mutable-reference arguments are rejected by default; `nullable` and `mut` opt in independently, while `effect` is exclusive. `admits scoped` and `admits once` opt in to non-escaping and at-most-once arguments, with relative-qualifier body checking and container normalization. The API index preserves all markers. Values of a `nullable` parameter are checked as possibly null inside the generic body, where a `null` check must refine them before member, bound, operator, iteration, or non-null argument use. | Unresolved generic handler cases and open generic effect applications remain unsupported; closed applications are implemented by ZEP-0005. Numeric operations use explicit `Numeric<T>` and `Fractional<T>` bounds; a closed-set `numeric` marker is not part of the design. Scoped/affine container variance, joins, equations, and standard-library adoption remain staged in [design-document-23](design-document-23_container-admissibility-and-one-shot-collections.md). |
| Generic runtime tests | Statically justified `is` and `as?` targets for Zeron generic classes/contracts are implemented without reification. Safe `out Any?` views from `Any`/`Any?` retain their projection. Reified values and type parameters support exact applied-type tests through ZEP-0015 descriptor equality, including arrays and nullable/mutable distinctions. ZEP-0122 applies the same test to top-level `match` patterns on descriptor-backed class/product roots. | Ambiguous covariant applications, checked `as`, and Java generic relationship proofs remain unsupported. Exact tests require a describable source and target; function types, projections, captures, and non-reified variables do not qualify. |
| Pattern-scoped opening | Implemented by ZEP-0105 for direct `if`/`while` conditions and extended by ZEP-0116 with mixed exact/open patterns, nested opening, and the `else if` and value-producing `if` placements. `C<let T>` introduces branch-scoped binders, refines the tested binding, inherits source bounds/evidence/descriptors, and rejects returns, outer assignments, and raised-effect types that would leak a binder. Exact arguments must be statically justified, binders are limited to invariant positions, and mixed/nested patterns add no runtime ABI. | Composed `and`/`or` conditions, binder-declared bounds, `in` projections, result positions, escape approximation, and variance remain outside the accepted design. Stored existentials are implemented separately by ZEP-0106. |
| Runtime representation | Generic methods use erased JVM descriptors. The compiler inserts boundary casts and boxing/unboxing, emits callback adapters, and passes hidden contract evidence where needed. Parameters marked `reified` additionally receive an `AppliedTypeDescriptor` as a hidden argument, after any evidence slots. Source-level generic signatures and reification markers remain in class metadata and the versioned Zeron API index. Unbounded rank-2 function values reuse the ordinary erased SAM shape; bounded and `reified` values use a distinct shape key with hidden evidence and descriptor slots, supplied at each application. The API index preserves function-type binders, bounds, and `reified` markers, so imported rank-2 signatures restore their hidden counts before checking. | Applied type arguments are not generally reified. JVM class identity alone cannot distinguish `C<A>` from `C<B>` unless the declaration opts in. Class and contract type parameters cannot be reified. Binder-dependent effect rows remain unimplemented. |
| Runtime type identity | `reified` parameters, constant descriptors at monomorphic sites, composed descriptors for generic forwarding, and reified function values are implemented by ZEP-0015. Descriptors cover nominal applications, arrays, nullability, and mutability; structural equality ignores library packaging. ZEP-0104 reified anonymous existentials and reified type parameters can carry exact applied descriptors, ZEP-0005 generic effect payloads carry the descriptor for exact closed-application identity, and ZEP-0122 uses it for ordinary applied `match` patterns. | Generic propagation through effect variables, effect-variable handlers, omitted handler arguments, wildcard applications, nested applied match patterns, and applied ancestry remain deferred. Function types cannot be reified; ZEP-0106 implements stored existentials in fields, locals, array and collection elements, and nested type arguments. Result-position existentials remain unsupported by ZEP-0105, ZEP-0106, and ZEP-0116 and need a future proposal; runtime contract-bound tests belong to ZEP-0108. |

The table is a status summary, not a promise that every combination of implemented features has
already been tested. A feature is not complete merely because its basic syntax resolves; variance,
projections, bounds, inference, erasure, callbacks, and compiled-library boundaries must compose
soundly.

## Roadmap

Roadmap items are ordered by dependency and risk, not assigned release targets. A later step should
not be taken as a commitment to implement every deferred feature.

### 1. Stabilize and document the current system

- Keep this matrix aligned with the parser, resolver, compiler, and API-index behavior.
- Reconcile older feature documents with implemented declaration-site covariance, use-site
  projections, and Java generic method/constructor support.
- Maintain a focused conformance suite covering invariant, covariant, and projected applications;
  nested substitutions; applied bounds; generic constructors; callback adaptation; and separate
  compilation.
- Document the exact points where inference is intentionally insufficient and requires explicit
  type arguments.

### 2. Close soundness and composition gaps

- Test variance-position validation through nested generic types, function parameters/results,
  nullable and mutable-reference wrappers, properties, bounds, and contract implementations.
- Test the composition of declaration-site variance and use-site projections, including rejected
  unsafe reads or writes.
- Exercise inference against those assignability rules and ensure it neither invents a common
  supertype nor silently erases conflicting source-level constraints.
- Enforce the accepted static-only generic-pattern contract: generic arguments must be justified by
  the scrutinee's static type, and cases that differ only by erased generic arguments are not
  distinct runtime cases.
- Preserve ZEP-0053's entailment boundary with positive and negative tests for exact applied
  conformances, covariance through nested generic arguments, safe projections, and library-loaded
  declarations.
- Relax contract conformance from exact admissibility-marker equality to set inclusion, so an
  implementation may admit at least the capabilities its contract admits. Keep exact equality in
  function-shape and witness identity, and cover conformance plus separate compilation with tests.
  Inferred capability requirements remain rejected; see ZEP-0167's decision.
- Allow a contract redeclaration to narrow a method's return type under ZEP-0168, reusing the
  class-side synthetic bridge. Inherited-only refinement and interface bridges stay out of scope.
- Use the nominal `Self` result from ZEP-0184 for contract results, substituting the final
  implementing class at conformance. F-bounded use, `Self` in contract parameters, and nested self
  types remain deferred.

### 3. Finish rank-2 polymorphic values and decide on broader rank

- ZEP-0109 implements polymorphic function types, generic lambdas, alpha-equivalent checking,
  eta-expansion, per-application instantiation, the hidden-slot adapter ABI, and separate
  compilation.
- `FunctionShapeKey` includes hidden evidence/descriptor counts in a distinct polymorphic key, and
  calls, lambda helpers, and eta-expansion thread the slots per application instead of baking them
  into the stored closure.
- The versioned library API index records function-type binder lists, bounds, and `reified`
  markers; imported signatures are validated before checking so their hidden counts are restored.
- Keep generic SAM implementations out of this version; a generic lambda still cannot implement a
  contract whose single abstract method is generic.
- Evaluate rank-3 and nested schemes, polymorphic values beyond immutable `let` initializers and
  contextual arguments, mutable bindings, partial function specialization, and explicit `forall` as
  separate later use cases. Any extension must define capture, effects, bound/evidence selection,
  specialization identity, recursion, and separate-compilation behavior before implementation.
- Preserve the current monomorphic runtime representation of each specialized closure unless a
  feature explicitly requires another model.

### 4. Consider runtime reification separately

- Advance ZEP-0015 only for concrete behavior that cannot be expressed with static generic identity
  and erased runtime classes.
- Specify which source distinctions are observable, how type-variable identity is propagated
  through calls, how descriptors cross library boundaries, and what ABI/runtime overhead is
  accepted.
- Keep runtime type identity distinct from contract-witness evidence.

## Acceptance criteria

### Current-system conformance

- Every implemented generic feature has positive and negative tests for its stated boundary.
- Declaration-site variance and use-site projections agree across assignability, member access,
  method calls, constructors, bounds, and contract conformance.
- Generic inference is deterministic: valid constraints resolve consistently; conflicting or
  unresolved constraints produce diagnostics rather than permissive erased fallbacks.
- Type substitution preserves applied source identity recursively through supported descriptor
  forms, while erasure produces the JVM descriptors expected by generated bytecode.
- Generic callback arguments and results remain correct across inline calls, stored and returned
  values, nullable and mutable views, and erased nominal boundaries.
- The versioned library index preserves all generic metadata required for separately compiled
  clients; source-built and library-loaded uses resolve equivalently.
- Runtime behavior distinguishes applied generic types only through the explicit ZEP-0015
  descriptor, supplied by a reified parameter or anonymous existential, or by a closed constant
  application. Match and `is` tests use exact descriptor equality; no descriptor is stored on
  ordinary generic values. An unknown or erased scrutinee may be tested as a raw class only when
  the resulting binding has a statically sound projected view.

### Future extensions

- Each extension names motivating APIs and distinguishes admissibility constraints, behavioral
  contract bounds, inference rules, and runtime evidence.
- Its rules compose explicitly with variance, projections, nullability, bounds, callbacks, effects,
  and separate compilation where applicable.
- Compatibility, diagnostics, generated descriptors, API-index encoding, and runtime costs are
  specified before implementation.
- Acceptance tests cover both source resolution and emitted/runtime behavior; bytecode-sensitive
  changes verify erased descriptors and bridges.

## Related documents and proposals

- [Generic functions, historical implementation note](./design-document-07_generic-functions.md)
- [Classes and contracts](./design-document-05_classes-and-contracts.md)
- [Type-class witnesses and generic bounds](./design-document-15_type-class-witnesses-and-generic-bounds.md)
- [Patterns and pattern matching](./design-document-16_patterns-and-pattern-matching.md)
- [Java generic interoperability, ZEP-0048](../zeps/ZEP-0048.md)
- [Generic covariance, ZEP-0051](../zeps/ZEP-0051.md)
- [Use-site variance, ZEP-0052](../zeps/ZEP-0052.md)
- [Generic-aware runtime type tests and safe casts, ZEP-0053](../zeps/ZEP-0053.md)
- [Generic admissibility markers, ZEP-0010](../zeps/ZEP-0010.md)
- [General existential types and escape semantics, ZEP-0105](../zeps/ZEP-0105.md)
- [Runtime reification of generic type witnesses, ZEP-0015](../zeps/ZEP-0015.md)
