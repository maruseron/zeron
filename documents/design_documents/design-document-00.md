# Language Design Notes 00: Zeron design features overview

## Contents

- [Names, Packages, and Imports](#names-packages-and-imports)
- [Types](#types)
- [Variables](#variables)
- [Functions](#functions)
- [Generic functions](#generic-functions)
- [Type-class witnesses](design-document-15_type-class-witnesses-and-generic-bounds.md)
- [Simplest program](#sidetrack-simplest-zeron-program)
- [Higher order functions and Lambdas](#higher-order-functions-and-lambdas)
- [Control flow](#control-flow)
- [Error handling](#error-handling)
- [Ranges and Iterables](#ranges-and-iterables)
- [Classes](#classes)
- [Contracts and witnesses](#contracts-and-witnesses)
- [Products, data classes, sums, and newtypes](#products-data-classes-sums-and-newtypes)
- [Models](#models)
- [Extensions](#extensions)
- [Pattern matching](#pattern-matching)
- [Equality, ordering, and operators](#equality-ordering-and-operators)
- [Annotations](#annotations)
- [Typed raised effects](#typed-raised-effects)
- [Scoped and affine values](design-document-22_scoped-and-affine-resources.md)
- [Container admissibility and one-shot collections](design-document-23_container-admissibility-and-one-shot-collections.md)
- [Automated theorem proving and SMT support](design-document-24_theorem-solving-and-smt-support.md) (exploration)
- [Multi-platform code generation and the compiler architecture](design-document-25_multi-platform-codegen-and-compiler-architecture.md) (exploration)
- [Threads, channels, and nodes: what may cross?](design-document-27_thread-safety-channels-and-distribution.md) (exploration)
- [Inflection, lexical specialization, and grammaticalized evolution](design-document-28_inflection-lexical-specialization-and-language-evolution.md) (exploration)
- [Panic semantics](design-document-29_panic-semantics.md)
- [Standard-library paradigm and layering](design-document-31_standard-library-paradigm-and-layering.md)
- [Resource management](#resource-management)

## Languages to review for alternatives (from should influence most to least)

Java, Haskell (PureScript or Lean preferable), Rust, Scala, Swift, Kotlin, Ruby, Groovy, TypeScript, OCaml, C#, F#, Zig, Haxe, Julia, CoffeeScript (see until!)

### Current implementation and roadmap

#### Implemented foundations

- Core scalar types, `Unit`, function declarations, and type inference for ordinary bindings and
    function results.
- `Int` decimal, binary (`0b`), octal (`0o`), and hexadecimal (`0x`) integer literals, with digit
    separators (`_`) allowed only between digits. `Long` literals use the `L` suffix and support the
    same integer radices; decimal leading zeroes remain decimal. Existing signed 32-bit `Int` and
    signed 64-bit `Long` ranges, arithmetic, bitwise and shift operators, plus checked
    `Long.toInt(): Option<Int>` and widening `Int.toLong()` conversions remain unchanged.
- Custom numeric literal suffixes are explicitly imported providers declared as class members. A
    suffix declaration maps its supported literal categories (`integer` and/or `decimal`) to public
    named constructor factories, optionally receiving the exact token spelling as a `string`; the
    sign in a negative literal is a separate unary operator. The bundled arbitrary-precision
    `Integer` uses an integer suffix that preserves the exact literal value.
- Arithmetic operators resolve through single-purpose capability contracts: `Additive`,
    `Subtractive`, `Negatable`, `Multiplicative`, and `Divisible`. The `zeron.numeric` hierarchy
    builds on them with `Numeric`, `Integral`, `Fractional`, and `Floating` evidence for numeric
    conversions and operations. Unsuffixed literals convert from exact integer or rational carriers
    when an expected type is available; otherwise their defaults remain `Int` and `Float`. Numeric
    capabilities do not imply algebraic laws such as associativity or identity.
- `zeron.time.Duration` provides signed nanoseconds with checked arithmetic; `Instant` uses a
    monotonic clock for elapsed-time measurement, and `Clock` is the injectable source of those
    instants (`Clock.system()` or `Clock.fixed(instant)`). `Timestamp` represents an absolute
    wall-clock point as epoch seconds plus nanoseconds, and `WallClock` is the injectable wall-clock
    source (`WallClock.system()` or `WallClock.fixed(timestamp)`). There is no implicit conversion
    between the monotonic and wall-clock domains.
- Remainder for `Int`, `Long`, and `Float`, 32-bit `Int` and 64-bit `Long` bitwise and shift operators,
    and their variable-only
    compound assignments. `++`/`--` are not part of the language; use `+= 1` or `-= 1`.
- Built-in `Any` as a non-null top type: non-null values widen to `Any`, nullable values and `null`
    widen to `Any?`; supported type tests and checked/safe casts are implemented.
- Generic top-level functions with explicit return types, call-site type inference or explicit type
    arguments, recursive substitution, and erased JVM lowering.
- Generic functions accept and return callback values involving type parameters; generated bridge
    methods adapt concrete lambda shapes to and from erased callback interfaces.
- Higher-order function calls and lambda values, including zero- and multi-parameter lambdas.
- Nominal classes and contracts with private fields, declaration-ordered field initialization,
    canonical construction, methods, static conformance checking, and contract dispatch.
- Nominal effect payload classes (including generic and response-typed effects), declared
    `performs` rows and aliases, `perform` expressions, named and anonymous handlers, and typed
    expression handlers. Calls propagate effects until handled or declared; `Result` remains an
    ordinary value type. See [typed raised effects](design-document-13_typed-raised-effects.md).
- Synchronous lexical `using` scopes over `zeron.resource.Disposable`, with reverse-order cleanup,
    primary-failure preservation, and observable suppressed outcomes.
- Explicitly imported extension methods for Zeron classes, contracts, and nominal sums. Extensions resolve
    statically, lower to receiver-first static functions, and cannot access private members.
    Ordinary callable names are unique rather than overloaded; extensions may share a name for
    different receiver types and resolve only by receiver applicability, with overlap reported as
    ambiguous. Instance and contract-default methods take precedence over same-named extensions.
    Mutating extensions require `&T`.
- Generic classes and contracts with invariant defaults and checked declaration-site covariance,
    inferred or explicit constructor arguments, member substitution, declaration-site conformance,
    raw JVM erasure, erased-signature bridges, and callback adaptation across erased nominal fields
    and members. Use-site `in` and `out` projections are implemented for supported Zeron and Java
    generic types; see [ZEP-0052](../zeps/ZEP-0052.md).
- Fixed-size `Array<T>` values with non-empty and contextually typed empty literals, indexed reads
  and writes, and a `length` property; writes require a mutable reference view.
- `for` loops over arrays, inline integer ranges, and user-defined types conforming to the bundled
    `Iterable<T>` and `Iterator<T>` contracts. Arrays retain specialized lowering; ranges are
    ordinary `zeron.ranges.IntRange` values and use protocol dispatch.
- Callable `zeron.io.print` and `zeron.io.println` standard-library functions, implemented as
    ordinary Zeron functions through the curated Java external-class facade. The former print
    statement syntax has been removed.
- A lexical `zeron.fs.Path` value with path composition, filesystem queries and mutations, plus
    whole-file UTF-8 text reading and writing through `zeron.io.text`. I/O failures are typed effects;
    writer cleanup uses `Disposable`.
- `zeron.lang.Option<T>` as the nominal sum `Some(value: T) | None`. Cases are constructed and
    matched through `Option.Some(value)` and `Option<T>.None()`. Public extension operations provide
    `isSome`, `getOr`, `getOrCompute`, `fold`, `map`, and `filter`.
- `zeron.collections.Step<T>` as the iterator result sum `Yield(value: T) | Done`.
    `Iterator<T>.next()` returns `Step<T>`, keeping iterator exhaustion distinct from optional
    values, including `Option.Some(null)`.
- Higher-kinded `Functor<F<_>>`, `Applicative<F<_>>`, `Monad<F<_>>`, `Filterable<F<_>>`, and
    `Foldable<F<_>>` contracts in `zeron.control`. `Stream` is a once-valued class with affine
    `Functor` and `Filterable` witnesses and a stream-specific `flatMap` extension; its
    `Applicative`/`Monad` adoption is deferred pending receiverless constructor variants. `Option`
    and `Result` provide `Applicative`, `Monad`, and `Foldable` witnesses. `ArrayList` and intrinsic
    `Array` expose eager `foldLeft` terminal operations through `Foldable` without eager mapping or
    filtering pipelines.
- `zeron.lang.Result<T, E>` as the nominal sum `Ok(value: T) | Err(error: E)`, constructed with
    `Result.Ok(value)` / `Result.Err(error)` or the `Result.ok` / `Result.err` factories. Its `fold`,
    `map`, `mapError`, and `andThen` operations compose explicit error values. No propagation
    operator or source-level exception handling is introduced.
- Exhaustive `match` expressions over non-null sealed contracts, sum types, and opted-in concrete
    class roots. Cases name permitted classes or sum cases, may bind the whole value with `as`, use
    declared class-defined extractor or public-property patterns with nested or ignored outputs, and
    combine patterns with OR alternatives. Pattern guards and refutation continue to later arms and do
    not count toward exhaustiveness; a final unguarded `_` may cover remaining variants. The legacy
    one-public-property form remains compatible; see
    [design-document-16](design-document-16_patterns-and-pattern-matching.md).
- Compiled Zeron libraries can be packaged as JARs and loaded from either JARs or class directories;
    consumers validate both API-index schema and standard-library API compatibility.
- Initial Java classpath interop for public constructors and methods, including expanded varargs
    calls with supported component types. Explicit directory/JAR roots are searched in order, with
    runtime-version-aware multi-release JAR lookup. Public JDK class metadata is discovered directly
    from exported system-module packages, without class initialization or default imports. Arbitrary
    Java field reads and mutable-instance writes support public declared fields with mapped
    descriptors; static writes and final-field writes are rejected. Java methods support `Object[]`,
    `int[]`, `long[]`, `double[]`, and `boolean[]` parameters/results; Zeron array arguments are
    shallow-copied at the boundary, while typed reference arrays other than `Object[]`, `float[]`,
    `short[]`, `char[]`, and multidimensional arrays remain unsupported.
- Checked exceptions declared by Java methods are rejected for direct interop calls. External
    facades may opt into explicit checked-exception-to-effect mappings; unchecked exceptions and
    `Error`s continue to propagate unchanged, and Java constructors with checked exceptions are not
    yet supported.
- Binding reassignment as a declaration property: `let` bindings are immutable and `let mut`
    bindings may be reassigned.
- Reference mutation capability (`&T`) is distinct from binding reassignment and is enforced for
    arrays, functions, and class/contract views.
- Basic nullable types: a non-null value can be widened to `T?`, and `null` can initialize an
    explicitly nullable binding or parameter.
- Single-expression function bodies and inclusive integer range expressions, whose endpoints may be
    any `Int` expression (`0..values.length - 1`).
- For-expressions use ordered `for`, `let`, and `if` clauses followed by exactly one final result
    clause. `yield expression` produces a lazy `Stream<T>`; `collect expression into sink` eagerly
    adds each projected value to a mutable `Sink<T>` and returns that sink. Generators nest in
    lexical, depth-first order, and bindings are visible to subsequent clauses. A lazy comprehension
    evaluates its outer source expression when constructed and evaluates per-element clauses only as
    traversal requests values; it does not guarantee that a source is replayable. Eager collection
    evaluates the outer source and sink once before traversal. `Stream<T>` methods such as `map`,
    `filter`, `flatMap`, `take`, and `drop` remain ordinary library operations and can be composed
    with the resulting stream. Fusion is not a semantic guarantee.
- Data classes, product types, sum types, and guarded newtypes are implemented. Data classes and
    products provide nominal groupings with read-only components; sums provide a closed set of cases
    used by exhaustive matching; newtypes give a carrier a distinct nominal identity and may enforce
    a validator. Product and sum parameters support declaration-site covariance where safe; newtype
    parameters remain invariant.
- Sealed contracts close their direct implementation set with `permits`, enabling exhaustive matches
    over the permitted classes. Nominal `Self` expands in class bodies and late-binds in contract
    results. Default contract methods, applied contract composition with `requires`, contract
    derivation, and non-nominal witnesses are implemented.
- Declaration and member annotations with typed arguments and target validation are implemented,
    including `MAPPING` annotations on model clauses.
- `model` declarations map a nominal type's properties to external names without changing the type;
    a model is a named singleton value carrying its mapping and constant contract-property values.
- Rank-2 polymorphic function types and generic lambdas, receiver function types, property and
    callable references, and generic named-function eta-expansion are implemented. Function types
    carry raised effects, and handler types are first-class values.
- Generic projections include checked covariant declarations, `out`/`in` use-site projections,
    `F<*>`, anonymous existentials, and `reified` parameters and descriptors. Branch-scoped opening
    patterns such as `value is Box<let T>` refine the true branch.
- Nullable flow typing, safe navigation, `!!`, `matches`, checked and safe casts, and branch-scoped
    opening patterns are implemented; refinement remains limited to supported stable paths.
- User-defined indexing resolves through `Index<K, V>` and `MutableIndex<K, V>`, including indexed
    assignment through a mutable receiver. Intrinsic arrays keep their dedicated path.
- `scoped` values and receiver methods, affine `once` bindings and consuming methods, and `borrow`
    methods are implemented. `admits scoped`, `admits once`, `admits immutable`, `admits nullable`,
    and `admits mutable` constrain generic arguments.
- Effect declarations support exact identity, generic payloads, response types with tail-resumptive
  handlers, named and anonymous handler values, finite effect-row aliases, and polymorphic effect
  rows. There is no user-declared effect subtyping.
- Collection abstractions are contracts (`List`, `Map`, `Set`, `Iterable`, `Iterator`, `Stream`) with
  standard implementations such as `ArrayList`, `HashMap`, `IdentityHashMap`, `SortedMap`,
  `HashSet`, `SortedSet`, `ArrayDeque`, `ConsList`, `LinkedList`, and `PriorityQueue`.
- The standard library also provides JSON and typed serialization, HTTP, text and binary I/O,
  regular expressions, logging, testing support, clocks and durations, and structured concurrency
  over virtual threads.

#### Prototypes and partial support

- Safe immutable let-bound lambdas with unannotated parameters generalize into bounded rank-1 or
    rank-2 schemes. Operator inference derives per-operator capability bounds (`Additive`,
    `Subtractive`, `Negatable`, `Multiplicative`, `Divisible`, `Comparable`, or `Display` for
    `String + T`), and an invoked parameter infers its function shape from the call. Numeric or
    aggregate evidence is retained when an operand is a literal. Mutable bindings, nested schemes,
    and effect-kinded binders are not generalized.
- Lambdas are reusable first-class values and lower to generated function-shape interfaces. Named
    functions can be used as values when an expected function type is available; generic named
    functions specialize explicitly, contextually, or by eta-expansion into a fully polymorphic
    expected type. Lambdas capture immutable bindings by value, but cannot implicitly capture and
    mutate reassignable local bindings.
- Nullable descriptors and basic `T`/`T?` assignments exist. Flow refinement for direct local and
    parameter null/type tests in statement branches, `if` expressions, and short-circuit Boolean
    conditions is implemented, including safe navigation, `!!`, and `matches`. Checked and safe casts
    are implemented for supported targets. Loop exits join condition-false and `break` paths;
    loop-written bindings are conservatively invalidated at assignments, and loop-header facts
    converge across backedges; `for` retains its zero-iteration path. See
    [design-document-08](design-document-08_flow-typing-type-tests-and-casts.md).
    Refinement does not generally apply to properties, array slots, or globals, and broader nullable
    collection behavior remains limited.
- Generic functions and methods support multiple contract bounds per type parameter. Checked
    declaration-site covariance, `out`/`in` use-site projections, `F<*>`, anonymous existentials,
    branch-scoped opening patterns, and `reified` descriptors are implemented. Rank-2 function types
    and generic lambdas are supported, so a function value can be applied at several types; mutable
    polymorphic bindings, generic SAM implementations, rank-3 values, explicit `forall`, and partial
    specialization remain unsupported. Applied contract bounds are supported on generic functions,
    methods, classes, and contracts; class and contract evidence is carried through instances for
    member and default-method dispatch. Higher-kinded evidence and non-nominal witness dispatch are
    implemented. Generic witness overlap analysis remains incomplete. See
    [design-document-15](design-document-15_type-class-witnesses-and-generic-bounds.md) and
    [design-document-19](design-document-19_generic-type-system.md).
    Generic callback adaptation works across top-level functions, specialized function references,
    and nominal members; broader shape coverage and adapter reuse remain.
- Class-defined extractor patterns, nested patterns, OR-patterns, literal patterns, product and
    data-class destructuring, public-property patterns, and direct concrete-class roots are
    implemented. Nullable scrutinees are not yet supported; see
    [design-document-16](design-document-16_patterns-and-pattern-matching.md).

#### Implemented features with limits and remaining proposals

- **Planned — method delegation:** allow a wrapper method to forward its parameters and result to a receiver method
    reference, such as `get(index: Int): T` delegating to `contents::get`. Define this as a distinct
    forwarding form, not as a function-reference value or a change to `=` expression bodies; syntax,
    generic substitution, and receiver mutability rules remain to be designed.
- **Implemented with limits — default parameters:** they are implemented separately from field initializers. They may appear only on a
    trailing parameter suffix; positional calls supply a prefix, and each omitted default is evaluated
    once per call, left to right, in declaration scope; explicit arguments (including `null`) remain
    ordinary call-site arguments. Defaults may refer to earlier parameters, while function values
    retain the full-arity type. Functions, class methods, contract methods, and
    signature-only external functions use generated shorter-arity JVM wrappers. Contract defaults
    belong to the contract and are available through contract- and implementing-class-typed calls;
    implementations provide only the full-arity method. Compiled-library APIs record minimum arity.
    Defaults on named/canonical constructors and curated external-class methods remain deferred.
- **Implemented in a curated slice — external declarations:** typed signature-only external
    functions and explicit external-class facades are supported for registered JVM targets. Facades
    expose selected Java constructors, methods, and properties; unrestricted Java declarations and
    inherited-member discovery remain out of scope. See the
    [intrinsic and external binding roadmap](design-document-12_intrinsics-and-external-bindings.md).
- **Implemented — native sums, nominal products, and guarded newtypes.** Direct-carrier newtype
    lowering and discriminated unions beyond native sums and sealed contracts remain deferred; see
    [design-document-14](design-document-14_sum-product-types-and-newtypes.md).
- **Implemented — collection contracts, mutable and persistent collection implementations, and
    for-expressions.** `List`, `Map`, and `Set` are contracts with capability contracts for
    sequencing, random access, mutation, reversal, sorting, and building. `ArrayList`, `LinkedList`,
    `ArrayDeque`, `ConsList`, `HashMap`, `IdentityHashMap`, `SortedMap`, `HashSet`, and `SortedSet`
    are standard implementations; `PriorityQueue` provides ordered retrieval. Additional immutable
    collection types remain planned.
- **Implemented — safe navigation (`?.`), null coalescing (`??`), null-fallback assignment (`??=`),
    and explicit reference identity (`===`).** Value equality uses `Eq<T>` evidence, and custom
    relational comparisons use `Comparable<T>` and `Ordering`. See the
    [small language features discussion](design-document-10_small-miscelaneous.md) and the
    [equality and hashing design](design-document-17_structural-equality-and-hashing.md).
- **Implemented with limits — one trailing `T...` parameter** is supported on functions, class methods, contract methods, and
    signature-only external functions. Its body type and full function-value parameter type are
    `Array<T>`; direct calls pack the positional arguments after fixed parameters, while indirect
    function-value calls take one array argument. Trailing defaults may precede the variadic
    parameter and apply only to fixed parameters; positional arguments fill fixed parameters first,
    then become variadic elements. Compiled-library metadata preserves the variadic marker.
    Spreading an array or `Iterable` into the final variadic parameter with `...` is implemented for
    direct function, method, and named-constructor calls; see [guide 06](../../guide/06-functions.md).
    Canonical `new` constructors derive their parameters from fields and do not take variadics, and
    curated external-class methods remain deferred. Named constructors are static factories and
    accept the same variadic parameters and spread calls as functions. The bundled
    `zeron.collections.ArrayList<T>.of(elements: T...)` factory provides a standard example.
- **Implemented — trailing-lambda syntax:** one block lambda may follow a call, as in `repeat(3) {
    index -> println(index) }`, with parentheses optional when the lambda is the only argument
    (`run { initialize() }`). Parameters use unparenthesized comma-separated names. An arrowless
    trailing block is interpreted by the expected function type, using the implicit `it` parameter
    for a unary callback and the zero-parameter form for a `() -> T` callback. Ordinary
    parenthesized lambdas remain available. Multiple trailing lambdas per call remain out of scope.
- **Implemented — anonymous objects** can explicitly implement named contracts for one-off adapters
    and test doubles. Anonymous record values remain excluded because they would introduce
    structural typing.
- **Planned — pattern assignment and derived creation.**
- **Implemented with limits — typed raised effects:** callable `performs` clauses and effect rows,
    function and handler types, `perform` expressions, generic effects with exact applied identity,
    response-typed effects with tail-resumptive `k.resume(value)` handlers, named and anonymous
    handler values, finite `effect alias` rows, `Effect` as the explicit catch-all, and
    `handle (...) with { case Effect [as value] -> ...; }`. Property patterns, catch-all cases beyond
    `Effect`, effects in top-level initializers, binder-dependent rows, and automatic Java-exception
    conversion remain unsupported. Entry-point `main` may declare effects like any other callable;
    the `Main<A>` interpreter may narrow its effect row. See
    [design-document-13](design-document-13_typed-raised-effects.md) for semantics and next steps.
- **Implemented — `do` notation** for sequencing short-circuiting `Option`/`Result` values and other
    monadic contexts. A block mixes ordinary `let` clauses, `let name <- expression` binds, `yield
    expression` for the success value, and guard-only `if (condition);` clauses; a final expression
    may instead already produce the monadic value. A bind short-circuits on the constructor's failure
    case, and every bind in a block must use the same constructor and, for `Result`, the same error
    type. Write `do<Option<_>>` or `do<Result<_, E>>` to state the constructor explicitly; a block
    with no binds must declare one. Guards lower to `Filterable`, run only after the preceding steps
    succeed, and require a preceding bind. This sequences value-level failures and does not handle
    declared `performs` effects. See [guide 19](../../guide/19-option-and-result.md) and
    [ZEP-0111](../zeps/ZEP-0111.md).
- **Implemented — generic admissibility markers:** parameters admit non-null, read-only,
    non-affine arguments by default; `nullable`, `mutable`, `immutable`, `scoped`, `once`, and
    `effect` opt in independently, with `effect` exclusive and enabling exact generic effect
    propagation with runtime checks at generic perform sites. `scoped` and `once` admit qualified
    arguments only in containers that opt in, and `immutable` requires derived deep immutability.
    These markers do not enable handler cases on unresolved type parameters. Numeric operators use
    explicit capability and `Numeric<T>`/`Fractional<T>` contract bounds as described in
    [ZEP-0071](../zeps/ZEP-0071.md); a closed-set `numeric` marker is not part of the design.
    `Stable<T>` for hash-key admissibility was rejected in
    [ZEP-0014](../zeps/ZEP-0014.md); reconsider it only if a sound, useful guarantee can be enforced.
- **Low priority proposal — type-predicate return types** such as `isSome(): this is Option.Some`, which connect a
    successful Boolean check to flow refinement of a stable receiver. Define how predicate bodies
    are verified so the refinement is sound, which receivers may be narrowed, and how generic
    arguments are preserved despite runtime erasure before using this for `Result`.
- **Implemented — pipe operators** ([ZEP-0186](../zeps/ZEP-0186.md)): `value .> stage` applies a
    unary stage, `value ./> stage` maps it through `Functor`, `value .?> stage` filters it through
    `Filterable`, and `value .>> stage` binds it through `Monad`. A stage is a placeholder expression
    using `_` or a unary function; stages evaluate left to right and share one left-associative
    precedence level between `??` and `or`. A stage may also name an extension or instance member
    without its receiver (`String::trim`, `Option.map(f)`). See
    [guide 05](../../guide/05-expressions-and-control-flow.md).

---

### Names, Packages, and Imports

Package headers, qualified nominal identities, selective and wildcard imports, aliases, and
public/package visibility are implemented. Imports may also select `witness` declarations and
`suffix` providers by name. Named namespaces are reopenable compile-time groups of functions,
immutable values, and named handlers within a package; qualified member access and individual member
imports are supported. Namespace values use ordinary top-level initialization rules and have no
special constant syntax or folding guarantee. Packages define declaration identity, while namespaces
group declarations without runtime identity. Namespace sealing is deferred. Imports are compile-time
name bindings, not runtime loading. Project discovery, library artifacts, and Java interop are covered in
[design-document-11](design-document-11_compilation-libraries-and-host-integration.md); intrinsic
bindings are covered in [design-document-12](design-document-12_intrinsics-and-external-bindings.md).
Source-level name resolution is specified in
[design-document-09](design-document-09_namespaces-packages-and-imports.md).

### Types

Every expression and binding is assigned a `TypeDescriptor` during resolution. A descriptor is the
language's static type identity; it is separate from the JVM representation chosen by the compiler.
Some descriptors are source types, while others (`Infer` and `Null`) are internal tools and cannot
be written as ordinary declared types.

#### Built-in types

| Type | Meaning | Current status |
| --- | --- | --- |
| `Never` | Bottom type: an expression that does not produce a value or return normally. | Supported; abortive `perform` expressions have type `Never` and participate in branch joining, handling, and reachability analysis. A response-typed `perform` has its effect's response type instead. |
| `Any` | Top type for all non-null values. | Implicit widening is implemented; it lowers to JVM `Object`. `Any?` also accepts nullable values and `null`. `is`-based narrowing and checked/safe casts are implemented for supported targets. |
| `Unit` | The single unit value, used when a computation has no useful result. | Supported as a type; the `()` literal is distinct from `Never`. A source result that is exactly non-nullable `Unit` lowers to JVM `void`, and materialized positions use a shared non-null `zeron.lang.Unit` singleton ([ZEP-0198](../zeps/ZEP-0198.md)). |
| `Int` | Integer values. | Supported. |
| `Long` | Long values. | Supported. |
| `Char` | One Unicode scalar value, represented as an integer at runtime. | Supported; single-quoted literals and explicit scalar-aware String operations are available. |
| `Float` | Floating-point values. | Supported. |
| `Boolean` | Truth values. | Supported. |
| `String` | Immutable text values backed by `java.lang.String`. | Supported; existing length, search, and substring operations use UTF-16 code-unit indices. Explicit `codePoint*` operations use Unicode scalar indices and replace lone surrogates with U+FFFD; strict variants return `Result<_, UnicodeError>`. `String` provides `Eq`, `Hashable`, and `Comparable`; ordering is by UTF-16 code unit and is not locale-sensitive. |

#### Internal and nominal types

- `Infer` marks a type that resolution has not determined yet. It is not a user-declarable type.
- `Null` is the internal type of the `null` literal, not a type users can declare. It is assignable
  to a nullable type, but a binding initialized only with `null` needs an explicit nullable
  annotation, such as `let value: Int? = null;`.
- Class, contract, data-class, product, sum, and newtype declarations resolve to package-qualified
  nominal types across the current compilation set. Module-qualified identity remains future work.
- `Self` names the enclosing applied class type inside a class and is late-bound in a contract
  result. `Effect` is the top effect value and the explicit handler catch-all; it is distinct from
  `Any`.

#### Function types

Function types are structural signatures consisting of an ordered parameter list and a return type:

```zeron
(Int, String) -> Boolean
() -> Unit
```

The function's source name is not part of its structural shape. Function types may also carry
raised effects (`(Int) -> String performs NotFound`), a receiver (`Builder.() -> Unit`), or a leading
binder list that makes them rank-2 (`<T> (T) -> T`). Lambdas can be stored in bindings and passed to
or returned from functions; parameter types come from an expected function type or from the lambda
body, and generic lambdas infer their binders from annotated parameters. Lambdas may capture
immutable bindings by value, including references to shared heap objects, but may not implicitly
capture reassignable local bindings. The compiler lowers function shapes to generated JVM
interfaces, but those generated names are not the language-level type identity. See
[design-document-03](design-document-03_lambda-lowering.md) and
[guide 14](../../guide/14-lambdas-and-function-values.md).

#### Nullable types

`T?` describes values of `T` together with `null`. Nullability wraps one non-nullable base type;
applying `?` to an already-nullable type or to the internal `Null` type is not allowed.

The current assignment rules allow `T` to widen to `T?`, and allow `null` to initialize `T?`. A
nullable local or parameter can be used as non-null after a proven null check; an `Any` value can be
refined by a supported `is` test in statement branches and `if` expressions. `value!!` asserts
non-nullness and produces the non-null type, failing at runtime when the value is null. A `matches`
test checks a value against a pattern, and an opening pattern such as `value is Box<let T>` introduces
branch-scoped binders. Refinement does not apply to properties, array slots, or globals, and facts
after an `if` expression reflect the join of both branches. Nullable operands still require proof
before ordinary use; see
the [flow-typing, type-test, and cast design](design-document-08_flow-typing-type-tests-and-casts.md).
Nullable primitive types have boxed JVM representations, while their source-level identity remains
distinct from the non-nullable type.

`Any` is the non-null top type and accepts implicit widening from every non-null source type,
including `Unit`; scalar values are boxed as needed. `Any?` accepts all source types, including
nullable types and `null`, while `Any?` cannot implicitly narrow to `Any` or another specific type.
All materialized Unit values use a shared generated `zeron.lang.Unit` singleton, so widening Unit to `Any`
preserves the non-null distinction from `null`. Declarations and shapes whose result is exactly `Unit`
use JVM `void`; a use that needs a material value loads the singleton at that site
([ZEP-0198](../zeps/ZEP-0198.md)). Conditional `is` tests are implemented for supported runtime
types. `as T` performs a checked cast whose failure propagates as a JVM runtime exception; `as? T`
returns null on mismatch or null. Casts to erased generic, array-element, and function-shape types
are not supported.

#### Type modifiers and compound or structural types

The following summarizes the current type syntax. Some forms have limits noted in the linked design
documents rather than being unrestricted features.

```text
Nullable type:       Type?
Function type:       (Type, ...) -> Type
Receiver function:   Type.(Type, ...) -> Type
Rank-2 function:     <T> (T) -> T
Effectful function:  (Type) -> Type performs Effect
Generic type:        Type<Argument, ...>
Array type:          Array<Type>
Mutable reference:   &Type
Indexed access:      receiver[key], receiver[key] = value
Discriminated union: type Type = A | B
Product type:        type Type = (a: A, b: B)
Newtype:             newtype Type = Carrier [where predicate]
```

Nullable, function, receiver-function, rank-2, effectful, generic, array, reference, product, sum,
and newtype types have working language-level representations. Generic functions and invariant
generic classes/contracts support type parameters, substitution, and erased JVM lowering. Generic
top-level function callbacks have bridge adaptation. Callback values crossing generic nominal
member boundaries are also adapted through generated helpers and erased contract bridges; broader
shape coverage remains follow-up work. `Array<T>` is an implemented built-in invariant type
constructor with its own descriptor, not a user-defined generic class; literals, indexing, and
`.length` are supported. Empty literals require an expected array type, and
`zeron.internal.generateArray` initializes every slot through an index callback. The `Type[]`
spelling remains a syntax proposal; native sums, products, and newtypes are implemented with the
limits described in [design-document-14](design-document-14_sum-product-types-and-newtypes.md).
Use-site projection, star views, anonymous existentials, and `reified` descriptors are implemented
with the limits in [design-document-19](design-document-19_generic-type-system.md).
Mutable-reference capability (`&Type`) is preserved in resolved
types and enforced for array-slot writes, function-view projection, class member mutation, and
mutable-to-read-only projections. User-defined indexing resolves through `Index<K, V>` and
`MutableIndex<K, V>`; intrinsic arrays keep their dedicated path.

---

### Variables

In Zeron, a variable is a binding from a name to a value. A binding may omit
its initializer only when it has an explicit nullable type.

#### Variable declaration

Current variable declaration syntax:

```zeron
let mut accumulator = 0;
let ITERATION_LIMIT = 16;
```

#### Variable type inference

Zeron can infer types for variable declarations whenever the initialization
expression is resolvable to a well-formed type. If this is not possible,
the types should be explicitly stated:

```zeron
let mut currentHighest: Person? = null;
```

#### Binding declaration grammar

```text
BindingDeclaration ::= "let" [Mutability] Identifier [TypeAnnotation] [Initializer] ";"
Mutability         ::= "mut"
TypeAnnotation     ::= ":" Type
Initializer        ::= "=" Expression
```

If a type annotation is omitted, the initializer must provide an inferable type; a bare `null`
initializer therefore requires an explicit nullable annotation. If the initializer is omitted, the
type annotation must be nullable. `mut` makes the binding reassignable; it does not modify the type.

---

### Functions

In Zeron, functions are arbitrarily invocable pieces of logic bound to
a name.

#### Function declaration

Function declarations use `fn` with either a block body or an expression body:

```zeron
fn multiply(a: Int, b: Int): Int {
    return a * b;
}

fn product(a: Int, b: Int): Int = a * b;
```

#### Invocation

In Zeron, functions invocations follow the C syntax convention:

```zeron
multiply(a, b);
```

#### Function return type inference

An expression body without a return annotation infers the result type from that expression:

```zeron
// inferred as (String) -> String
fn greeting(name: String) = "Hello, " + name;
```

A block body without a return annotation has type `Unit`; write the return type when a block body
returns a value on its completing paths.

#### Function declaration grammar

```text
FunctionDeclaration ::= [Visibility] "fn" Identifier [TypeParameters] "(" [ParameterList] ")"
                        [ReturnAnnotation] [PerformsClause] FunctionBody
ParameterList       ::= Parameter ("," Parameter)*
Parameter           ::= Identifier ":" Type [Variadic] [Default]
Variadic            ::= "..."
Default             ::= "=" Expression
ReturnAnnotation    ::= ":" Type
PerformsClause      ::= "performs" Type ("," Type)*
FunctionBody        ::= "=" Expression ";" | Block
Block               ::= "{" Statement* "}"
```

Every parameter has an explicit type annotation. The return annotation is optional: an expression
body without one infers its return type, while a block body without one has type `Unit`. When a
return annotation is present, the resolver checks an expression body against that type. The `=`
form is the single-expression body syntax; `->` is used in function types and lambdas, not as an
alternative named-function body delimiter. Only one trailing parameter may be variadic, and trailing
parameters may declare defaults. An `external fn` declaration provides a typed signature without a
body. Class methods use a related form without `fn`; they may be visibility-marked and may be
`mut`, `scoped`, or `once`. Top-level and static functions can carry annotations, and contracts can
declare default methods.

#### Generic functions

See the [generic type system status and roadmap](design-document-19_generic-type-system.md) for
current generic features, limitations, acceptance criteria, and roadmap.

Generic functions declare type parameters after the name and require an explicit return type:

```zeron
fn identity<T>(value: T): T = value;
fn apply<T, R>(value: T, transform: (T) -> R): R = transform(value);

identity(42);                  // infer T as Int
identity<String>("zeron");    // explicit type argument
```

Type parameters are scoped to the declaration and may appear recursively in parameter, return,
array, nullable, reference, and function types. Direct calls infer substitutions from arguments;
explicit type arguments are available when inference is underconstrained. Lambdas receive their
contextual parameter types after known substitutions are applied, and their body results can infer
remaining type variables. Generic functions require annotated returns so their schemes are known
before body resolution.

Unbounded type parameters are opaque in function bodies. A contract-bounded parameter can call that
contract's non-mutating methods; arithmetic operators on user-defined types require the matching
capability evidence (`Additive<T>`, `Subtractive<T>`, `Negatable<T>`, `Multiplicative<T>`,
`Divisible<T>`, or an aggregate such as `Numeric<T>` or `Fractional<T>`). Built-in primitive
arithmetic retains intrinsic dispatch, and numeric evidence does not imply algebraic laws. Other
type-specific operations still need their own contracts or constraints.

Type parameters are invariant by default, covariant with checked `out`, and may constrain their
admissible arguments through markers such as `nullable`, `mutable`, `immutable`, `scoped`, `once`,
and `effect`. Use-site `out` and `in` projections, `F<*>`, anonymous existentials, and `reified`
parameters are implemented.
Generic named functions can be used as function values by explicit specialization, a fully
constraining expected function type, or eta-expansion into a rank-2 type. Generic lambdas and rank-2
function values are implemented; mutable polymorphic bindings, rank-3 values, explicit `forall`, and
partial specialization remain unsupported.

At runtime, type parameters erase to `Object`; direct callback parameters/results and specialized
function references crossing between erased and concrete function shapes use generated bridge
helpers. Nested callbacks, nullable callback values, and mutable function views are adapted
recursively; broader primitive/reference combinations and bridge-reuse coverage remain. Contract
bounds are supported on generic functions, methods, classes, and contracts. Class and contract
evidence is carried through instances for member and default-method dispatch. See the
[generic type system roadmap](design-document-19_generic-type-system.md).

---

### Sidetrack: simplest Zeron program

A minimal program using the standard output function is:

```zeron
fn main() = println("Hello world");
```

---

### Higher order functions and Lambdas

Zeron supports higher-order functions that receive function values. Lambdas and named functions can
be passed directly when an expected function type is available. Generic named functions may also be
specialized explicitly:

```zeron
import zeron.io.println;

fn doSomething(number: Int, action: (Int) -> Unit) {
    action(number);
}

doSomething(5, item -> {
    if (item % 2 == 0) println(item);
});

fn identity<T>(value: T): T = value;
let intIdentity: (Int) -> Int = identity::<Int>;
let stringIdentity: (String) -> String = identity;
```

#### Lambda syntax

```text
LambdaExpression             ::= SingleParameterLambda | ParenthesizedLambda | GenericLambda
SingleParameterLambda        ::= Identifier "->" LambdaBody
ParenthesizedLambda          ::= "(" [LambdaParameterList] ")" "->" LambdaBody
GenericLambda                ::= "<" TypeParameter ("," TypeParameter)* ">"
                                 "(" [LambdaParameterList] ")" "->" LambdaBody
LambdaParameterList          ::= LambdaParameter ("," LambdaParameter)*
LambdaParameter              ::= Identifier [":" Type]
LambdaBody                   ::= Expression | Block
Block                        ::= "{" Statement* "}"
```

Lambda parameter types are inferred from the body or an expected function type, and annotations may
constrain them. The bare form is available only for a single parameter; parentheses are required for
zero or multiple parameters and for generic lambdas. An expression body consists of one expression;
a block body contains statements and uses `return` when it returns a value. Lambdas can be stored
and returned as values and capture immutable bindings by value; capturing a reassignable local
binding is rejected. Shared mutation can be performed through a captured mutable reference to a heap
object.

A trailing lambda may follow a call: `repeat(3) { index -> println(index) }`. Parentheses are
optional when the lambda is the only argument. An arrowless trailing block is interpreted by the
expected function type: it is zero-parameter for a `() -> T` callback and may use the implicit `it`
for a unary callback, while callbacks with multiple parameters must name them. Receiver functions
such as `Builder.() -> Unit` add a typed receiver context, and property references
(`Type::property`) and callable references (`(Type::method)(...)`) are ordinary values. See
[guide 14](../../guide/14-lambdas-and-function-values.md).

### Control Flow

An `if` statement evaluates a Boolean condition and executes exactly one branch. Its `else` branch
is optional. `return` inside a selected branch exits the current function immediately. Names such as
`isMalformed`, `Response.error`, and `Json.from` in this example are illustrative APIs, not built-in
language features.

```zeron
if (isMalformed(uri)) {
    return Response.error("URI is malformed: " + uri);
} else {
    return Response.success(Json.from(uri));
}
```

`if` is also an expression. In this form, each branch produces a value, and the resolver requires
the branch types to agree. The selected branch supplies the expression's value; nested `else if`
expressions can represent a multi-way choice.

```zeron
let x = if (n < 0) then 0 else n;

let x =      if (n <  0) then "negative" 
        else if (n == 0) then "zero"
        else if (n >  0) then "positive";
```

A brace block in expression position is a value block. It ends with exactly one `yield` clause, and
the yielded expression becomes the block's value; the same braces in statement position remain an
ordinary statement block of type `Unit`.

```zeron
let total = {
    let subtotal = first + second;
    yield subtotal * 2;
};
```

`while` is a pre-test loop: it checks the condition before each iteration, so the body may run zero
times. The condition must have type `Boolean`.

```zeron
let mut next = iterator.next();
while (next matches Step.Yield(_)) {
    match (next) {
        case Step.Yield(value) -> consume(value);
        case Step.Done() -> ();
    }
    next = iterator.next();
}
```

`until` expresses the inverse stopping condition. The body runs while its condition is false and
stops once that condition becomes true; like `while`, it may run zero times.

```zeron
import zeron.io.println;

let mut i = 0;
until (i == 5) {
    println(i);
    i += 1;
}
```

`loop` has no condition and therefore continues indefinitely unless control leaves the loop, for
example with `break;` or by returning from the function. `break;` exits the innermost enclosing
loop. `continue;` starts the next iteration of the innermost loop: it rechecks the condition for
`while`, `until`, and `loop`, or advances the element/range before checking again for `for`. Neither
statement can cross a function or lambda boundary. These constructs are compiled to JVM control
flow, and loop conditions must have type `Boolean`.

```zeron
loop {
    let value = waitForRequest();
    consume(value);
}
```

### Error handling

`zeron.lang.Result<T, E>` represents recoverable failures as ordinary values. Its sum cases `Ok` and
`Err` can be constructed directly or through `Result.ok`/`Result.err`, consumed with exhaustive
matching or `fold`, and composed explicitly with `map`, `mapError`, and `andThen`. It is a `Monad`
over its success type and a `Foldable` that combines an `Ok` payload while leaving the accumulator
unchanged for `Err`. `do` notation sequences short-circuiting `Option` and `Result` values and other
monadic contexts using `<-` binds; there is no `?`-style propagation operator. `using` provides
synchronous lexical resource cleanup; it does not catch arbitrary Java exceptions or make `Result`
interoperate with raised effects.

For now, scanner/parser and resolver failures are compile-time diagnostics that stop code generation.
Runtime exceptions from generated JVM code propagate to the host caller; Zeron does not catch or
translate them or automatically convert them to `Err`. This is the current runtime boundary behavior,
not a source-level recovery mechanism. Nullable values represent absence only when that is the intended
meaning, not general errors. Values such as `Response.error(...)` remain ordinary API-level values.

### Ranges and Iterables

`for` supports `Array<T>` values, `zeron.ranges.IntRange` values, and values conforming to the bundled
`Iterable<T>` contract. The loop evaluates its iterable expression once, binds an immutable element
name, and supports `break` and `continue`. Arrays use dedicated index-based lowering. Integer range
literals construct ordinary `IntRange` values whose `next()` returns `zeron.collections.Step<Int>`
through contract dispatch. `Step.Done()` signals exhaustion; `Step.Yield(value)` carries an element.
Ranges are inclusive, choose an ascending or descending unit step from their endpoints, and do not
increment after yielding the final endpoint, avoiding integer overflow.

#### Range syntax

You can create a Range with the `..`  operator:

```zeron
let oneThroughTen = 1..10;
```

#### Iterables

The `for` form binds an immutable name for each value:

```zeron
let mut accumulator = 0;
for (let i in 1..10) {
    accumulator += i;
}
```

The parser requires `let` in the loop header. Empty array literals require a contextual `Array<T>`
type. Range values can be stored and iterated later like any other iterable.

#### Making an iterable

`Iterator<T>` and `Iterable<T>` are ordinary generic contracts in package `zeron.collections`.
`Iterator<T>` exposes `mut next(): Step<T>`, and `Iterable<T>` supplies `forEach` and `stream()`
defaults. The collection layer is organized as contracts plus standard implementations: `List<T>`
requires `Iterable` and `Sized`; `Map<K, V>` requires iteration over `Pair<K, V>` and exposes
`containsKey`, `get`, and `keyIterator`; `Set<T>` requires iteration and exposes `contains`.
Further capability contracts cover random access, sequencing, mutation, reversal, sorting,
building, and indexing. The
`for` protocol recognizes only the fully-qualified `zeron.collections.Iterable<T>` contract; a
same-named contract in another package
does not make a type iterable. A custom iterable imports and implements these public contracts
through ordinary class conformance; arrays retain specialized lowering and ranges use ordinary
protocol dispatch.

`Stream<T>` is a once-valued `once class`; its `map`, `flatMap`, `filter`, `take`, `drop`,
`dropWhile`, and `takeWhile` operators are lazy and consume a stream binding at most once. The
flat-map form that accepts `(T) -> once Stream<R>` traverses each returned stream before advancing
the source; `flatMapIterable` remains available for replayable iterables. Negative `take`/`drop`
counts behave like zero. Terminal operations `forEach`, `fold`, `count`, `any`, and `all` consume
the sequence, with `any` and `all` short-circuiting. Stream adapter iterators are
anonymous `Iterator<T>` contract objects whose mutable traversal state belongs to each iterator
instance. `Stream.fromArray` adapts arrays to `Iterable<T>`, while `ArrayIterator` is a public
array-backed iterator; direct array `for` loops keep their specialized index-based lowering.
For-expressions over arrays likewise retain direct array iteration in the collected form, while an
uncollected expression builds a lazy stream.

The standard library's `generator<T> { ... }` builds a repeatable `GeneratorSource<T>` from a body
that emits values with `perform Yield<T>(value)`. The compiler lowers the body to a one-shot
`Generator<T>` cursor that suspends after each yield and resumes on the next pull. The body may leave
only `Yield<T>` and cleanup failures; other effects must be handled inside it. See
[guide 46](../../guide/46-generators-and-iteration.md).

`ArrayList<T>` is the standard growable list and also implements `Index<Int, T>` and
`MutableIndex<Int, T>`. `ArrayList<T>.empty()` creates an empty list,
`ArrayList<T>.of(elements...)` creates one from its arguments, and `fromArray(values)` copies an
array. Read operations (`size`, `isEmpty`, `at`, and iteration) are available through the list,
sized, random-access, and iterator contracts; structural mutations (`add`, `insert`, `replaceAt`,
`removeAt`, and `clear`) require a mutable receiver. Assigning a mutable list reference to a
`List<T>` variable gives a read-only view of the same list. `LinkedList`, `ArrayDeque`, and
`ConsList` provide other list and deque implementations, including persistent construction with
`ConsList`.

`HashMap<K with kh: Hashable<K>, V>`, `IdentityHashMap<K, V>`, and
`SortedMap<K with ko: Comparable<K>, V>` implement `Map`. Defaulted `HashMap<K, V>`,
`HashSet<T>`, `SortedMap<K, V>`, and `SortedSet<T>` spellings use canonical owner-scoped
evidence; explicitly indexed spellings such as `HashMap<K with kh, V>` preserve a chosen witness,
and same-witness operations require matching indexes. `Hashable<T>` entails `Eq<T>`.
`IdentityHashMap` compares keys by reference identity, `Map<K, V>` and `Set<T>` remain unindexed
existential views, and the public `HashMap.fromOperations` constructor is removed.
The hash-based maps provide `empty` and `of`
constructors, while every map provides `empty`; all maps expose `size`, `isEmpty`, `containsKey`,
`get`, iteration over `Pair<K, V>`, and mutation through `put`, `remove`, and `clear` on a mutable
receiver. The hash-based maps also provide `putIfAbsent`. `get` and `remove` return `Option<V>`, and
`put` returns the previous value as an `Option<V>`, so a stored nullable value is distinct from an
absent key. `HashSet<T with kt: Hashable<T>>` and
`SortedSet<T with ks: Comparable<T>>` implement `Set`, with canonical defaulting when the
witness is omitted. They provide `contains`, `add`, `remove`, and `clear`, with `add` and `remove`
reporting whether the collection changed. `PriorityQueue<T>` orders `Comparable` elements and
supports `add`, `poll`, `peek`, and `remove`.

`HashMap` supports nullable keys and elements through nullable `Hashable` evidence. Iteration order
is unspecified except where an ordered implementation documents it. Lookup and updates are expected
constant time on average for hash-based collections, with linear worst-case behavior under heavy
collisions. Keys must retain equality- and hash-relevant state while stored; mutating such state can
make a key unreachable.

```zeron
package geometry;

import zeron.collections.Iterable;

public class PersonList is Iterable<Person> {
    people: Array<Person>;
    public constructor new;
    public iterator(): &Iterator<Person> = ...;
}
```

### Classes

Classes are nominal reference types with object identity. A class has private fields, one canonical
constructor that initializes every field in declaration order, and methods with explicit visibility
and return types. Fields may have fixed initializers; these are evaluated during construction and
are not overrideable constructor defaults. Only fields without initializers become canonical
constructor parameters, in declaration order. Initializers may contain literals, operators, and
reads of earlier fields, but not calls, writes, or lambdas. The canonical constructor is public by
default; an explicit private declaration can restrict direct construction. Implemented named
constructors are static factory methods with expression or block bodies and an implicit `&Class`
result:

```zeron
class Person {
    name: String;
    age: Int;
    private constructor new;
    public readAge(): Int = this.age;
    public constructor fromName(name: String) = Person.new(name, 0);
    public mut birthday(): Unit {
        this.age = this.age + 1;
    }
}

let person = Person.fromName("Ada");
```

Construction initializes every field and auto-property exactly once. Omitting a canonical
declaration synthesizes a public constructor; `private constructor new;` restricts direct
construction. Fields remain private. Visibility-marked properties generate getters, and `mut`
properties also generate setters; custom accessors use explicitly declared backing fields. Named
factories have no `this`; block bodies must return `&Class` on every normal path, and all object
allocation still goes through canonical `new`. Contracts describe instance behavior and do not
require named factories; generic construction uses higher-kinded evidence or an explicit factory.
Methods and properties provide the instance API. Contracts can require method signatures and
read-only or writable properties; the source design permits multiple declaration-site conformances,
checked statically, and calls through contract-typed references use interface dispatch, including
when a class conforms to multiple contracts. Default contract methods, static contract methods, and
applied contract composition with `requires` are implemented. Classes may declare `static fn`
companion functions and `pattern` declarations for custom extraction. `Self` names the enclosing
applied class type, and annotation applications may precede declarations and members. Separate
`implement` declarations and class inheritance remain deferred. Data classes, product types, sum
types, and newtypes are distinct declaration forms described below.

```zeron
class PersonList is Iterable<Person> { ... }
```

#### Mutability

Binding mutability and reference mutation capability are independent. `let mut` allows a name to be
rebound; it does not grant permission to mutate the referenced object. A plain `T` is a read-only
view, while `&T` is a mutable view. An immutable binding may hold an `&T`, and a reassignable binding
may hold a read-only `T`.

Methods that mutate their receiver are marked `mut`; calling them, or a setter that mutates state,
requires a mutable receiver view. A newly constructed object has a mutable reference view (`&T`),
which may be projected to read-only `T`; the reverse conversion is not implicit. `&T` does not imply
exclusive access or borrow checking: aliases may observe mutations.

```zeron
class Person {
    age: Int;
    public constructor new;
    public mut grow(): Unit {
        this.age = this.age + 1;
    }
}

fn growPerson(person: &Person): Unit {
    person.grow();
}
```

#### Scoped and affine values

`scoped` and `once` are declaration attributes rather than types. A `scoped` parameter, receiver, or
result keeps a value tied to its origin: it cannot be stored, captured by an escaping lambda, returned
as an ordinary value, or passed through a raised-effect payload, and only `scoped` members are
callable through it. Classes and contracts may declare `scoped fn` and `scoped mut fn`, including
`scoped Self` results. A `once` binding is affine: it may be consumed at most once on any execution
path, may initialize only an immutable `let`, and is sealed to `once` and `borrow` members. `borrow`
methods observe without consuming. These attributes compose as `scoped once`. The full model, including
origins, sealing, conformance, and API-index metadata, is in
[design-document-22](design-document-22_scoped-and-affine-resources.md); container admissibility,
normalization, joins, and one-shot collections are in
[design-document-23](design-document-23_container-admissibility-and-one-shot-collections.md). See also
[guide 08](../../guide/08-references-and-mutation.md) and [guide 13](../../guide/13-generics.md).

### Contracts and witnesses

Contracts describe required instance behavior and may declare method signatures, read-only or
writable properties, default methods, static methods, and type parameters. A class conforms at its
declaration with `is`, and multiple conformances are checked statically; calls through a
contract-typed reference use interface dispatch. A contract may require other contracts with
`requires`, compose applied bounds, and redeclare an inherited method with a narrower return type
when the parameters and effects remain exact. A `sealed contract` closes its direct implementation
set with a non-empty `permits` list, enabling exhaustive matching.

Generic bounds may name contracts or higher-kinded constructors (`F<_>`). Evidence can come from
nominal conformance, a `witness` declaration, a `delegating` witness, contract derivation, or a
built-in instance. Witnesses may be non-nominal and may implement higher-kinded defaults. Deriving a
contract generates a structural witness for products, data classes, sums, and newtypes under the
rules in [guide 38](../../guide/38-contract-derivation.md). Contract and witness dispatch uses hidden
evidence at erased generic boundaries. See
[design-document-15](design-document-15_type-class-witnesses-and-generic-bounds.md) and
[design-document-19](design-document-19_generic-type-system.md).

### Products, data classes, sums, and newtypes

Zeron's algebraic data types are declared with `type`, `data class`, and `newtype`:

```zeron
public type Position = (x: Int, y: Int);
public data class Point(x: Int, y: Int) deriving Hashable { }
public type Shape = Circle(radius: Float) | Square(side: Float) | Point;
public newtype UserId = String where value != "";
```

- A product type groups fixed, named, read-only components into a nominal value.
- A data class keeps canonical components while allowing methods, auxiliary fields, and initializer
  blocks. Its components define structural equality and positional destructuring; `Hashable`
  derivation is optional.
- A sum type declares a closed set of cases, each with optional payloads and optionally its own
  type parameters. Sum and product parameters may be checked covariant with `out`; newtype
  parameters are invariant.
- A newtype gives a carrier a distinct nominal identity. A guarded newtype exposes checked `new` and
  `tryNew`; the validator may be elided when the compiler proves it.

Products, sums, and newtypes accept annotations with the corresponding targets. There is no
transparent type alias: `type MyInt = Int;` is a one-case sum, not an alias for `Int`. See
[design-document-14](design-document-14_sum-product-types-and-newtypes.md) and
[guide 17](../../guide/17-sum-types-and-products.md).

### Models

A `model` maps a nominal type's properties to names in an external representation without changing
the type or constructing it. It is declared against a contract that requires `zeron.lang.Model<T>`:

```zeron
public contract SqlModel<T admits nullable + mutable> requires Model<T> {
    property tableName: String;
}

public model UserSql is SqlModel<User> {
    tableName = "users";
    name -> "user_name";
    age  -> "user_age";
}
```

A model is a named singleton value, not a type. `property -> "external"` maps a readable property;
`property = value` assigns a constant contract property. A model may map only some properties, and
one type may have several models. A consumer reads a mapped property with `field.get(value)`;
`Field.writer` is present when the property has an accessible setter. Models expose mapping metadata
through `Model<T>`; they do not enable reflection over unmapped members. See
[design-document-14](design-document-14_sum-product-types-and-newtypes.md) and
[guide 34](../../guide/34-model-declarations.md).

### Extensions

An `extension` adds methods or read-only properties to an existing Zeron class, contract, or nominal
sum. Extensions are explicitly imported, resolve statically, and lower to receiver-first static
functions. They cannot access private members. Ordinary callable names are unique rather than
overloaded; extensions may share a name for different receiver types and resolve only by receiver
applicability, with overlapping applicability reported as ambiguous. Instance and contract-default
methods take precedence over same-named extensions. A mutating extension requires `&T`; an extension
property declares a getter and cannot declare an initializer, setter, or `mut`. Extensions may be
generic; a non-generic extension may declare `scoped` methods, while scoped methods on generic
extensions are deferred. See [guide 12](../../guide/12-extensions.md).

### Pattern matching

`match` expressions are exhaustive over non-null sealed contracts, sum types, and opted-in concrete
class roots. Arms support class cases, literal patterns, product and data-class destructuring, public
property patterns, declared `pattern` extractors with optional `when` conditions, nested patterns,
OR alternatives, whole-value aliases with `as`, and guards with `if`. A refuted pattern or a failed
guard continues to later arms; only an unguarded irrefutable pattern contributes to exhaustiveness,
and a final unguarded `_` may cover remaining cases. `is` performs a type test, `is not` negates it,
`matches` tests a value against a pattern, and `as`/`as?` perform checked or nullable casts. Opening
patterns such as `value is Box<let T>` introduce branch-scoped binders. Nullable scrutinees are not
yet supported. See [design-document-16](design-document-16_patterns-and-pattern-matching.md) and
[guide 18](../../guide/18-pattern-matching.md).

### Equality, ordering, and operators

Value equality uses `Eq<T>` evidence; `!=` negates the same comparison, and `===` is explicit
reference identity. Nullable values use lifted equality. Ordering uses `Comparable<T>`, whose
`compareTo` returns `Ordering.Less`, `Ordering.Equal`, or `Ordering.Greater`. Structural equality is
provided for supported products, data classes, and sums; `Hashable<T>` entails `Eq<T>`, returns a
64-bit `Long`, and can be derived explicitly.

Arithmetic operators are gated by single-purpose capabilities: `Additive<T>` for `+`,
`Subtractive<T>` for `-`, `Negatable<T>` for unary `-`, `Multiplicative<T>` for `*`,
`Divisible<T>` for `/`, and `Comparable<T>` for relational operators. `Numeric<T>` requires the
arithmetic capabilities and adds `abs`, `signum`, and `fromInteger`; `Fractional<T>` adds
`Divisible<T>` and `reciprocal`. `Index<K, V>` and `MutableIndex<K, V>` gate indexing. The compiler
does not infer numeric bounds or mixed-type promotion, and the capabilities do not imply algebraic
laws. See [design-document-17](design-document-17_structural-equality-and-hashing.md),
[guide 21](../../guide/21-equality-and-ordering.md), and [guide 31](../../guide/31-operator-overloading.md).

### Annotations

Annotations are declared with typed parameters and allowed targets, then applied with `@` before a
declaration or member:

```zeron
public annotation Entity on CLASS;
public annotation Generated(strategy: String = "default") on FIELD, PROPERTY, DATA_COMPONENT;

@Entity
public class User {
    @Generated(strategy = "identity")
    public property id: Int;
}
```

Supported targets include `CLASS`, `CONTRACT`, `FUNCTION`, `METHOD`, `CONSTRUCTOR`, `FIELD`,
`PROPERTY`, `DATA_COMPONENT`, `PARAMETER`, `PRODUCT`, `PRODUCT_COMPONENT`, `SUM`, `SUM_CASE`,
`NEWTYPE`, and `MAPPING`. Applications may be stacked, arguments may be positional or named, and
annotations are compile-time metadata: the compiler validates them but does not execute code in
response. Public annotation definitions and applications on exported API are recorded in the API
index. See [guide 11](../../guide/11-packages-namespaces-and-imports.md#declaration-annotations).

### Typed raised effects

An effect declaration names a nominal payload class. It may declare type parameters, conform to
contracts, declare a `responds` response type, and derive contracts. A `performs` clause lists the
effects a callable may let escape, and a function type can carry the same effects:

```zeron
public effect NotFound {
    public property path: String;
}

public effect Ask<T> responds T {}

public effect alias FileErrors = { NotFound, PermissionDenied };

fn read(path: String): String performs NotFound = perform NotFound.new(path);

fn question(): String performs Ask<String> =
    "Hello, " + perform Ask<String>() + "!";

fn answered(): String = handle (question()) with {
    case Ask<String>, k -> k.resume("Ada");
};

fn readOrEmpty(path: String): String = handle (read(path)) with {
    case NotFound as failure -> "";
};
```

Effects match by exact identity, including exact type arguments for generic effects. There is no
user-declared effect subtyping: `under` is not part of the language, and `Effect` is the only effect
supertype. `performs Effect` permits any effect to escape, and an unguarded, irrefutable
`case Effect` handles every raised effect. A finite `effect alias` abbreviates a set of exact effects
in `performs` clauses, function types, and handler sets; it has no runtime identity.

An abortive effect's `perform` has type `Never`. A response-typed effect's `perform` has the
response type, and a handler case may bind a resume token and call `k.resume(value)` in tail
position; only tail-resumptive handlers are implemented. A non-`Unit` `main` has two effect
boundaries: producing its value, and interpreting it through `Main<A>.run`, whose contract declares
`performs Effect` and may be narrowed by a pure witness. `Result<T, E>` remains an ordinary value and
is not implicitly translated to or from raised effects.

Every raised effect in a callable body must either appear in its `performs` clause or be handled by
an enclosing expression handler. A handler catches only its listed effects; unmatched raised effects
continue to the next handler or caller. Handler arms are expressions, and their raised effects remain
visible to the enclosing callable. The handler's result type includes the protected expression's
normal result and the arm results. Named and anonymous handlers are first-class immutable values, and
handler types are written `Result ~> {Handled}` with an optional `performs` set. Generic callbacks can
quantify over an effect row with `E admits effect...`; rows are compile-time only. See
[design-document-13](design-document-13_typed-raised-effects.md) and
[guide 22](../../guide/22-raised-effects.md) for compatibility, runtime, and roadmap details.

### Resource management

Statement-style `using` scopes acquire one or more `&T` values conforming to
`zeron.resource.Disposable`, dispose them in reverse order, and preserve a primary failure while
attempting every cleanup. `Disposable.dispose` is `scoped mut`, so a sealed handle can release itself.
`DisposeFailure` is a typed raised effect carrying `cause`, `bodyFailure`, and `suppressed`, and
handlers may bind suppressed cleanup outcomes with `with suppressed as name`. The construct is
synchronous and does not implicitly return a block's final expression.

Standard-library block entry points such as `TextReader.open(path) { ... }`,
`TextWriter.create(path) { ... }`, `File.read(path) { ... }`, and `HttpClient.use(config) { ... }`
combine resource acquisition with a sealed receiver block: only `scoped` members are callable through
the receiver, property reads are rejected, and the handle cannot escape. See the
[resource-management guide](../../guide/26-resource-management.md) and
[guide 27](../../guide/27-file-system-and-text-io.md).
