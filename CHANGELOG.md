# Changelog

## [0.13.0] - 2026, 29 DEC

### Compatibility and migration

- Effect handler resume bindings `, k` are now ordinary typed case arguments of type
  `Cont<R, T>`, resolved by normal lexical scoping and member lookup (ZEP-0261). Guards no longer
  see `k`, locals and parameters can shadow it, `k.resume(value)` has result type `T` at every
  handler level, and `k` may be stored, passed, or called through `cancel`/`isDone` when the
  handler uses level 3. Direct reuse after `resume` is rejected by the moved-declaration set; the
  old tail-only token diagnostics are replaced by member, scope, type, capture-eligibility, and
  consuming-use diagnostics.
- `Stream` is now a `once class`. Stream-producing APIs (`source.stream()`, `Array.stream()`,
  `StreamBuilder.build()`, `String.codePoints()`, `String.split()`, `String.splitWhitespace()`,
  `String.lines()`, and stream extensions) return `once Stream` values, and stream operators consume
  their receiver. `String.codePointsStrict()` and `String.splitRegex()` return
  `Result<Iterable<...>, Error>` so the successful payload can be stored and replayed. Migrate
  function parameters and results that carry a `Stream` to `once Stream` when ownership is passed
  through.
- `Stream` no longer implements `Applicative<Stream<_>>` or `Monad<Stream<_>>`. Use for-expressions,
  the stream `flatMap` extension, or the other stream-specific operations instead of
  `do<Stream<_>>` and generic `Applicative`/`Monad` code. The receiverless `pure` design gap is
  recorded in draft ZEP-0267; affine `Functor` and `Filterable` remain available.
- Receiver-context variants are accepted in explicit witness methods and higher-kinded
  implementation blocks, and `Disposable` now declares `scoped mut dispose` and `once mut dispose`
  variants. Context-suffixed JVM names are used for non-ordinary variants, and the standard-library
  runtime invokes the scoped cleanup variant.
- `Option` and `Result` replace `getOrElse` with eager `getOr` and lazy `getOrCompute(...)` taking a
  fallback thunk. Standard-library, test, guide, and sample-program call sites are migrated.
- The separate `ScopedIterable`, `ScopedRandomAccess`, `ScopedSized`, `ScopedSequenced`,
  `ScopedList`, `ScopedSet`, and `ScopedMap` refinement contracts are removed. The base collection
  contracts (`Iterable`, `RandomAccess`, `Sized`, `Sequenced`, `List`, `Set`, `Map`) declare
  ordinary and scoped receiver-context variants instead, and the view classes implement the base
  contracts through the scoped variants. Existing user views must implement the base contracts.
- ZEP-0241 adds optional `related` and `explanation` fields to version-1 diagnostics JSON without
  a schema bump; consumers that ignore unknown fields are unaffected. `zeron explain --json`
  starts a separate version-1 explanation document, and `zeron check` adds a command with exit
  statuses 0/1/2. No source-language, runtime, or API-index changes are included.
- The standard-library API advances from 33 to 35. Version 34 adds filesystem and process
  breadth and adopts the receiver-context, one-shot stream, and option/collection surface changes
  in this cycle; version 35 adopts evidence-indexed type parameters on the hash-based and sorted
  collections (ZEP-0233). The API-index schema advances from 33 to 39:
  schema 34 records whether the canonical constructor is a `once` constructor, schema 35 adds
  receiver-context variant metadata for contract and class exports, schema 36 adds class-level
  `once` and `scoped` constructor guarantee flags alongside effective per-constructor `once` flags,
  schema 37 adds optional return-refinement encodings to function and method exports, schema 38
  adds the checked `immutable` class declaration commitment flag, and schema 39 adds witness-binder
  metadata and applied witness references. Schemas 33 through 38 remain readable; missing flags,
  variant metadata, return refinements, the commitment flag, and witness metadata read as ordinary
  construction, no class-level constructor guarantee, the single ordinary variant, no postcondition
  fact, no immutable-class commitment, and no witness binders or applied witnesses. Rebuild
  compiled standard libraries and their API indexes.
- Evidence-indexed type parameters add `T with w: Contract` binders and `T with w` applications.
  Unindexed generic applications remain valid and default to canonical evidence, while explicit
  non-canonical witnesses have nominal identity and forward only to the same contract and target.
  `HashMap`, `HashSet`, `SortedMap`, and `SortedSet` now bind and preserve their `Hashable` or
  `Comparable` witnesses; same-witness operations require matching witness indexes, while `Map` and
  `Set` remain unindexed existential views. Rebuild compiled libraries and API indexes, and move
  explicit witness selections to matching witness applications where same-witness operations are
  required (ZEP-0232, ZEP-0233).
- `zeron.io.Reader` and `zeron.io.Writer` operations are `scoped mut`, so receiver-tied views can
  use them without escaping their owner.
- `Path.extension()` is a valid member name even though `extension` remains a declaration keyword.
  The grammar accepts `extension` as a member name; no new token or keyword was added.
- The bytecode-quality baseline is refreshed for the added standard-library and runtime-support
  classes, entry argument recording, and the evidence-indexed collection operations (ZEP-0233).

### Tooling

- ZEP-0240: added the repository-owned agent task evaluation harness as standalone JDK 25 source
  tooling under `evaluation/`, with no compiler, runtime, standard-library, or shipped `zeron` CLI
  change. Five public version-1 tasks cover authoring, diagnostic repair, API exploration, lowering
  inspection with an explicit pre-inspector variant, and workflow setup. The headless runner
  supports external agent commands, deterministic stub validation, normalized version-1 transcript
  replay, capability probing, fresh fixture and grading copies, harness-owned trusted checks,
  wrapper-observed invocations and durations, provenance-tagged optional token data with missing
  values kept `null`, timeouts with process-tree termination, explicit trials, and a version-1
  result schema with closed outcomes. Added baseline/compare commands with cohort and task-hash
  compatibility checks, committed the initial `0.12.0` stub-agent baseline, and documented the
  manifest, runner, transcript, result, comparison, and non-sandbox boundaries in
  `documents/developer_guides/agent-evaluation-harness.md` and `evaluation/README.md`.
- ZEP-0246: added `zeron dump bytecode <class-file|directory|jar>` with `--class <binary-name>`,
  `--method <name>`, `--json`, and `--show-hidden`. The inspector reads class files structurally
  with the JDK class-file API without loading, initializing, or invoking inspected classes. It
  classifies declared members, generated property accessors, synthetic helpers, bridges, function
  shapes and adapters, lambda bodies, witness and evidence scaffolding, bootstrap support, nestmate
  accessors, and unrecognized members; hides recognized compiler plumbing by default with hidden
  counts by category and total; maps classes and members from existing class-file debug metadata,
  project analysis, or API-index metadata with explicit declaration, catalog, line-only, and
  unavailable statuses; and emits deterministic text or a schema-version-1 JSON document with a
  separate classification version. Existing `zeron dump` behavior and a literal `bytecode` path
  (as `./bytecode`) are preserved.
- ZEP-0241: completed the unified diagnostic record and machine-readable explanations. Terminal
  rendering, `--diagnostics json`, and language-server diagnostics now share one record with
  optional labeled related locations (published as LSP `relatedInformation`) and a minimal
  catalog explanation summary. Diagnostics schema version 1 adds optional `related` and
  `explanation` fields additively; incomplete locations and empty labels are omitted and producer
  order is preserved. Added `zeron explain --json` with its independently versioned schema
  (`schemaVersion`, `code`, `title`, `summary`, `body`, `relatedCodes`); human output is unchanged
  and unknown codes remain invocation errors. Added `zeron check` for one file or standard input,
  running the complete front end over the target and dependency closure without bytecode,
  generated sources, API indexes, reports, or `dist/` changes. It resolves the nearest manifest by
  walking up from the file or current directory for stdin, checks standalone files with the
  standard library and relative imports, honors manifest warning policy and shared warning flags,
  writes human and JSON diagnostics to standard error, and exits 0/1/2. Updated the command
  metadata/reference, diagnostics guide, and focused JSON, explanation, check, and LSP tests. No
  new diagnostic codes or message/repair changes.

### Standard library

- Stream and contract cleanup migrated to receiver-context variants. `Functor`, `Applicative`,
  `Monad`, `Filterable` (`mapFilter`, `filter`, `compact`), and `Disposable` declare affine
  receiver-context variants alongside ordinary equivalents. `Stream` is a `once class` with affine
  `Functor`/`Filterable` witnesses, explicit affine `filter` and `compact`, and a stream-specific
  `flatMap` extension; the temporary `filter` extension was removed. HKT default helpers and
  evidence selection are variant-aware, and `Pipe` lowering no longer consumes an affine receiver
  twice during expected-type resolution.
- Hardened collection, stream, and option behavior. `Stream.ap` iterates its value source once and
  re-iterates its function source per value; streams open their source cursor lazily on first pull
  while still closing or cancelling abandoned cursors; `Collector` implementations and
  `StringJoiner` are one-shot and panic if reused after finish; `Stream` flat-map and terminal
  loops share implementations; nested indexing failures forward their complete message; and
  `HashTable.replaceEntry`/`removeEntry` update entry links directly. `Option`/`Result` now expose
  eager `getOr` and lazy `getOrCompute`.
- ZEP-0214: documented the 1.0 resource-management contract in the resource-management guide,
  including `DisposeFailure` fields, suppression precedence and `with suppressed as`, the
  no-suspension rule for `dispose`, the standard-library coverage checklist for every public
  `Disposable` class and requiring contract, and the deferred boundaries for async disposal,
  ownership/borrowing, exit-time cleanup and shutdown hooks, GC finalizers, Java `AutoCloseable`
  adapters, and a `use` expression. Added acceptance validation; no compiler or runtime semantics
  changed.
- ZEP-0249: expanded `zeron.fs.Path` with lexical helpers (`resolveSibling`, `relativeTo`,
  `extension`, `fileNameWithoutExtension`, `startsWith`, `endsWith`), `realPath`, metadata and
  link metadata with wall-clock `Timestamp` values, symbolic-link creation and inspection,
  `copyTo`, `moveTo`, `deleteTreeIfExists`, and host/caller temporary paths. Added whole-file
  `readBytes` and `writeBytes` helpers, `WriteMode` (`Create`, `CreateNew`, `Truncate`, `Append`),
  and `openWriterMode`/`openTextWriterMode`. Copy and move relocate links as links, recursive
  copy/delete never follow directory links, and atomic moves fail instead of falling back. Updated
  the file-system guide and stdlib runtime suite.
- ZEP-0250: expanded `zeron.process` with current-process `processId` and `arguments`, an
  `environment.snapshot` copy, immutable `Command` configuration (arguments, working directory,
  environment replacement/overrides/removals, `StandardInput`), inherited-stdio `run`, captured
  `capture` with concurrent stdout/stderr draining, and scoped streaming `Process` handles with
  receiver-tied writer/reader views, `waitFor`, timeout-aware `waitForDuration`, liveness, ID,
  and termination controls. Added `ProcessFailure` with portable kinds and `ProcessOutput`;
  nonzero exits stay ordinary data. Updated the guide, workstream, release candidate records, and
  stdlib runtime suite; added process guide chapter.

### Scoped resources

- ZEP-0259: added class-level constructor result guarantees (`once class`, `scoped class`, and
  `scoped once class`). A `once class` makes every constructor and the eligible implicit canonical
  constructor affine (omitted `once` inherits; redundant explicit `once` is formatted away); a
  `scoped class` requires at least one `admits scoped` type parameter, rejects implicit canonical
  and source-free explicit constructors, and enforces the ZEP-0237 unique-source equation on every
  constructor; `scoped once class` combines both in canonical `scoped once` order without
  per-constructor `scoped` keywords. Updated the grammar, parser, formatter, ANSI/TextMate
  highlighters, constructor resolution, constructor references, and API-index schema 36 (recording
  class-level guarantee flags and effective per-constructor `once` flags with consistency checks,
  while keeping the relative relation signature-derived). Data classes, effect classes, external
  classes, and standard-library adoption remain out of scope.

### Project builds

- ZEP-0247: added `[dependencies].java-build-sources` for project-local Java source roots compiled
  by manifest `build`, `run`, and `test` commands. The in-process JDK compiler runs before Zeron
  resolution with annotation processing disabled and writes classes to `<target-output>/java`.
  That generated directory leads the effective Java classpath for resolution, runtime launch,
  tests, and `@CompileFailure` fixtures; target cleaning preserves it across the build. Missing or
  non-directory roots and roots overlapping target output directories are rejected. Java compiler
  errors report source path, line, column, and message with new diagnostic `ZR4002`, fail with
  status 70 before Zeron compilation, and appear in JSON diagnostics. `java-sources` remains
  navigation-only. The language server adds `java-build-sources` navigation roots and existing
  generated Java class directories. Updated the manifest metadata/reference and guides; added
  focused manifest, build, test, diagnostics, classpath-precedence, and language-server tests.

### Compiler and language work

- ZEP-0251: added uniform effect handling to `match` with `case performs` effect arms after all
  value arms. Effect arms share the handler modifier tail (`as`, guards, `with suppressed as`,
  `, k`), reject mixed-effect OR-patterns, require at least one value case, and report a dedicated
  arm-order error. Abortive effect arms produce the match result alongside value arms; tail-resumptive
  arms use the typed `Cont<R, S>` case argument and accept only the single tail `k.resume(value)`
  policy form, with other continuation uses rejected at the use with a pointer to inline `handle`.
  The protected region is scrutinee evaluation only: value guards, pattern conditions, arm bodies,
  effect guards, and resume arguments run outside the frame. Effect-arm dispatch follows existing
  handler identity/dominance and coverage rules, shadowed same-label cases are errors, closed-row
  dead cases warn (open and unknown rows do not), and row accounting subtracts fully handled fixed
  labels while preserving row variables. The formatter and language-server completion preserve
  effect-case grouping and recover `k.` completion in match effect arms. No new runtime carrier,
  dispatch protocol, generated shape, or library-index record is added.
- ZEP-0261: made the `, k` handler case binding an immutable typed case argument of type
  `Cont<R, T>`, where `R` is the effect response and `T` is the protected expression type
  (including `Never`). Nameable `Cont<R, T>` maps to `zeron.runtime.Cont`, is invariant in both
  parameters, and declares `resume(R): T` (a consuming `once` method), `cancel(): Unit performs
  DisposeFailure`, and `isDone(): Boolean`. `k.resume`, `k.cancel`, and `k.isDone` now resolve
  through normal member lookup, argument checking, expected-type flow, and effect rows; the
  name-keyed token map and member-call interception are removed. The binding is visible only in
  the arm body after the guard, follows normal lexical shadowing, and is selected for tail-resume
  lowering versus level 3 from resolved uses of the symbol. Direct second `resume` is rejected by
  the moved-declaration set, while aliases and boundaries keep the runtime one-shot check.
  Continuation-capture restrictions for `dispose` and handler literals report a targeted error at
  the forcing use. `Cont` appears in API-index and separate-compilation signatures only when a
  public signature uses it; the standard-library API is unchanged. Language-server completion
  suggests the case argument in the arm body and `resume`, `cancel`, and `isDone` after `k.`,
  including while the member access is incomplete.
- ZEP-0232: added evidence-indexed type parameters. Class, function, and method type parameters can
  declare witness binders with `T with w: Contract` (including `canonical` binders and repeated
  `with` binders), and applications attach witnesses with `T with w`. Omitting a witness defaults to
  canonical selection; canonical binders and defaulted applications share one canonical index, while
  distinct arbitrary binders have distinct nominal identity. Binder variables forward only to the
  same contract and target (canonical to arbitrary, not arbitrary to canonical), generic calls infer
  and forward witness indexes, and HKT applications require canonical evidence. Indexed parameters
  are invariant, wildcards cannot carry witnesses, use-site contracts are rejected, runtime `is` and
  `as?` tests reject witness indexes, and the index is erased from fields and JVM descriptors; the
  unindexed contract remains the forgetful existential view. Added binder metadata and applied
  witness references to `TypeFormatter`, public-member metadata, and API-index schema 39 (older
  schemas read witnesses as absent).
- ZEP-0233: adopted evidence-indexed type parameters in the standard collections. `HashMap`,
  `HashSet`, `SortedMap`, and `SortedSet` bind their `Hashable` or `Comparable` witnesses, while
  defaulted spellings such as `HashMap<K, V>` remain canonical applications and explicit spellings
  such as `HashMap<K with kh, V>` preserve a chosen witness. Same-witness operations (`putAll`,
  `merge`, `HashSet.fromMap`, set `addAll`/`union`, `keySet`, and witness-preserving views and
  iterators) require matching witness indexes, and mixing witnesses is rejected. `Map` and `Set`
  stay unindexed existential views; `IdentityHashMap` remains unindexed; `HashMap.fromOperations`
  remains absent. Added binder-aware declaration self types, receiver and constructor witness-index
  forwarding, canonical-default compatibility for unresolved declaration signatures, and a
  self-substitution guard. The standard-library API version advances to 35; the API-index schema
  stays 39.
- ZEP-0260: added checked immutable class declarations. The contextual `immutable` modifier is
  valid after visibility and before constructor guarantees and `data`/`class` on ordinary and data
  classes, with canonical order `immutable` before `once`/`scoped` and ZR2069 for duplicate,
  misplaced, or unsupported-target modifiers. The declaration is checked against the existing
  ZEP-0196 deep-immutability derivation with no extra rules; ZR2068 reports a non-parameter
  structural refutation at the modifier with related labels at the offending field, member,
  property, or component. Conditional generic declarations and classes with open contract
  surfaces are accepted while `admits immutable` behavior, derived facts, descriptors, runtime
  behavior, and effect rows are unchanged. The API index adds only the class-level commitment flag
  in schema 38. Updated the parser, AST, formatter and highlighter coverage, LSP/class display,
  API-index dump, grammar, and classes guide. Standard-library adoption remains follow-up work.
- ZEP-0256: added return type refinements and postconditions. A function, instance method, or
  static function with a body and explicit return type accepts an optional `where` predicate after
  the return type and before `performs`, with `it` denoting the result and parameter-only
  predicates allowed. The compiler proves the predicate at every normal return and expression-body
  result using scalar facts, parameter-refinement entries, and visible recursive or imported
  postconditions, rejects provably false or unproven returns with ZR2062/ZR2063, and emits no
  runtime exit check or new exception path. Observations are limited to immutable scalar results,
  array or string `.length`, immutable scalar parameters and parameter `.length`, constants, and
  predicate functions; elements, fields, getters, call results, `this`, type or null tests,
  `Float`, and newtype result carriers are rejected (ZR2065–ZR2067). Direct calls transfer the
  postcondition to a fresh immutable local only when every referenced argument term is stable,
  and function-value use remains allowed without the fact. Public return predicates export through
  API-index schema 37 with closed positional encodings; older metadata yields no fact. Excluded
  targets receive ZR2064. Updated the parser, resolver/proof and flow-fact transfer, diagnostics,
  API index and dump, formatter, ANSI/TextMate highlighters, LSP hover/signature/completion, the
  grammar, and the functions guide.

- ZEP-0253: added receiver-context contract variants. A contract may declare same-named operation
  variants keyed by the existing receiver qualifications (`ordinary`, `borrow`, `once`, `scoped`,
  and `scoped once`) for requirements and defaults, with one declaration per operation and context
  (`mut` stays orthogonal). Calls select the exact receiver context first, then the fixed fallback
  order `borrow`, `ordinary`, `scoped`, `once`, `scoped once`, and reject ties. Classes and generic
  callables record supported and required variant slots separately; defaults contribute through a
  per-context dependency fixed point and cycles without an explicit implementation are rejected.
  Non-ordinary variants use stable JVM suffixes `$borrow`, `$once`, `$scoped`, and `$scoped$once`
  while ordinary variants keep their unsuffixed names. Contract bridges, default dispatch, witness
  lookup, and API-index schema 35 carry the variant metadata. Ad-hoc class same-name families that
  do not satisfy a contract remain rejected. Standard-library adoption of `Filterable`, `Stream`,
  and guards stays follow-up work; `STANDARD_LIBRARY_API_VERSION` stays 34.

- ZEP-0252: added qualified constructors. Explicit canonical and named constructors accept an
  optional `once` result qualifier, so construction yields a fresh affine value with sealing,
  immutable-`let` binding, moved-set tracking, and the existing storage, capture, array, effect,
  and ordinary-result restrictions. Constructor signatures apply the ZEP-0237 relative-origin
  equation without a `scoped constructor` keyword: one source parameter inherits its origin, zero
  mentioning parameters remain independent and unscoped, and ambiguous declarations report
  ZR2048. A `once` constructor with a scoped source produces a `scoped once` result. The parser,
  formatter, highlighter, constructor descriptors, callable references, and API index carry the
  result flag; constructor references preserve the result mode invariantly. `scoped`, `nullable`,
  `readonly`, duplicate qualifiers, and data-class, effect, and host `once` constructors are
  rejected. Standard-library adoption remains follow-up work.
- ZEP-0095: completed the bytecode-quality baseline and local emission cleanup. The harness now
  measures source and compiled standard-library modes separately, generates matrix variants from a
  committed manifest into a temporary directory, links every emitted class, checks deterministic
  output, and records user, standard-library, support, and runtime classes separately. Emission
  now skips `checkcast` when the static JVM type already guarantees the target while keeping
  required null checks, uses typed pattern result carriers for same-compilation legacy extractors
  with the legacy `Object[]` helper retained for compiled libraries, keeps statically known `using`
  resources in locals with per-arity `ResourceSupport.dispose$N` overloads while retaining the
  array path for dynamic counts, and minimizes compound-assignment temporaries. Source behavior,
  evaluation order, exceptions, and library compatibility are unchanged. Stage 4 remains owned by
  ZEP-0203.

## [0.12.0] - 2026, 22 DEC

### Compatibility and migration

- The API-index schema advances from 27 to 33, and the standard-library API advances from 27 to 33.
  Schema 28 records the mutable container shape, its write member, and element variance; schema 29
  encodes one parameter-mode byte per parameter; schema 30 adds the `borrow` property flag; schema 31
  adds public predicate encodings; schema 32 adds per-parameter refinement encodings; and schema 33
  adds one `canonical` flag per exported bound. Earlier schemas read missing flags as ordinary
  bounds. Schemas 12–20 remain rejected; schema 9 remains readable as the legacy
  reference-returning `Unit` ABI.
- Rebuild compiled libraries and their API indexes. The standard-library API progression is 28
  (admissibility surface), 29 (read-only views and one-shot streams), 30 (`IntRange` metadata and
  half-open ranges), 31 (`List.of` and `Set.of`), 32 (canonical collection bounds), and 33
  (wall-clock time).
- `HashMap.fromOperations` is removed. Use `HashMap.empty`, `HashMap.of`, or build the map with
  `put`; internal `HashTable.fromOperations` stays available for `IdentityHashMap`.
- `Stream` is a one-shot pipeline. It no longer implements `Iterable` or `Foldable`; pipeline and
  terminal operators live in the explicitly imported `zeron.collections.Stream.*` extension module,
  `flatMapIterable` replaces the `Iterable`-returning `flatMap`, and terminals consume or close the
  cursor on every exit. Migrate callers that iterated a `Stream`, and move any chain built on the
  removed `flatMap` to `flatMapIterable`.
- Parameter refinements add `where` preconditions and mandatory entry checks on public and
  externally callable functions. A call that cannot prove the predicate now needs a guard or a
  snapshot pattern; add one rather than disabling the refinement.
- Aggregate literals and bracket patterns add context-directed syntax; uncontextualized literals
  and inferred bindings are unchanged. `[ ... ]` needs an independently fixed expected type for
  construction, is rejected for maps, and reaches a contract target only through a companion `of`
  factory such as `List.of` or `Set.of`. A contract without one, such as `Iterable<T>`, rejects the
  literal, so pass a typed `Array<T>` binding or the appropriate factory. Bracket patterns match
  products, data classes, and `Array<T>` only.
- `canonical` bounds are soft for source compatibility: unqualified bounds continue to accept any
  witness, while the standard-library hash-based and ordered collections now require canonical
  evidence and reject named witnesses, imports, and `using witness` selections. A forwarding
  declaration whose parameter flows into a canonical requirement must repeat `canonical` on its
  own bound.

### Compiler and language work

- ZEP-0231: added the soft `canonical` qualifier on contract bounds. Canonical selection considers
  only owner-scoped providers (intrinsics, nominal conformance, derived evidence, `default`
  witnesses and bundles, class-scoped `implementation` blocks), resolves prerequisites canonically,
  decides derived canonicality after substitution, and rejects named witnesses, imports,
  `using witness`, and call-site selection. The obligation propagates through generic forwarding;
  diagnostics reuse `ZR2038`, `ZR2037`, and `ZR2002`. Updated parser, formatter, `TypeFormatter`,
  highlighter, TextMate grammar, public-member metadata, LSP hover/completion/signature surfaces,
  and API-index schema 33 (one flag per exported bound; older schemas read bounds as ordinary).
  Standard-library API version 32 adopts canonical bounds on `HashMap`, `HashSet`, `SortedMap`,
  `SortedSet`, their views, builders, collectors, and `memoize`; `Map` and `Set` stay unqualified,
  and the public `HashMap.fromOperations` constructor is removed while internal
  `HashTable.fromOperations` remains for `IdentityHashMap`. Updated the grammar, design references,
  guides, error explanations, and focused compiler/API/LSP tests.
- ZEP-0230: added aggregate bracket patterns. `[ ... ]` matches a nominal product or data class
  as its canonical product pattern, with the same arity, component typing, aliases, nesting, and
  totality as `Product(...)`/`DataClass(...)`. `Array<T>` is now a match-eligible open root:
  exact-length patterns test length and extract elements, nested patterns compose, and a trailing
  `...rest` binds a fresh, writable `&Array<T>` tail (`[...rest]` is total). Coverage stays
  conservative and never infers length partitions across cases. Collections, `ByteArray`, map
  patterns, and `let` destructuring are rejected. Bracket patterns work in nested positions and
  effect-handler property patterns; same-effect handler cases now retain source order. Updated the
  grammar, guide, pattern design document, syntax highlighter checks, and focused tests.
- ZEP-0229 stages 1–3: added type-directed aggregate literals. Where the expected type is fixed
  independently of the literal, `[ ... ]` constructs nominal products through their canonical
  constructor, data classes through their canonical components, and nominal collections through a
  public variadic `of` constructor. Opt-in is structural: fixed-arity or private `of` members and
  ordinary `of` methods do not qualify. Contract targets use companion `List.of` and `Set.of`
  factories whose result types have variadic `of` constructors; the standard-library API version
  advances to 31. Map and map-like targets are rejected. Arrays keep their intrinsic path and
  exact-element rule, and uncontextualized literals, inferred bindings, and overload selection are
  unchanged. Added diagnostic `ZR2061` with a dedicated explanation, guide documentation, and
  resolution, codegen, and separate-compilation tests.
- ZEP-0144 stages 1–6: added parameter type refinements with single-expression `where`
  preconditions on function, method, and static-function parameters. Predicates are normalized to
  closed scalar fact formulas over the parameter, earlier parameters, `Length`, and
  literal-initialized constants; direct acyclic predicate-function calls expand at declaration
  time. Call sites prove the substituted predicate with fact and interval queries, reject provably
  false and unguarded unproven calls with facts and a guard quick fix, and permit guard, snapshot,
  range-loop, and missing-metadata patterns. Callee entry facts stay valid across unrelated writes,
  array mutation, and nested calls. Public and externally callable refined functions emit a
  mandatory entry check before body effects using the shared `zeron.runtime.ValidationException`,
  with no raw values in the message; private functions elide the check only when all calls are
  proven and the function is not exported or used as a value. Refined function values are rejected.
  Public predicates export through API-index schema 32 with an encoding version. Added diagnostics
  `ZR2054`–`ZR2060` and warning `ZR3065`, hover, signature help, completion summaries, guard quick
  fixes, and guide documentation. Standard-library adoption is not included.
- ZEP-0143 stages 1–6: added the half-open range spelling `..<` with longest-match scanning,
the same precedence and right-associativity as `..`, formatter and highlighter support, and
lowering to `IntRange.halfOpen`. `IntRange` now exposes read-only `start`, `end`, `step`, and
`exclusive` properties, and `IntIterator` carries exclusivity while keeping the public inclusive
constructors; the standard-library API version advances to 30. Recognized `for..in` loops over the
nominal `zeron.ranges.IntRange` type snapshot the evaluated range, inject per-iteration bounds at
body start, prove half-open and explicitly directed inclusive bounds, use no unsafe index bounds
for dynamic inclusive ranges such as `0..values.length - 1`, and show range facts or unavailable
notes on hover. Stage 7 extensions remain deferred.
- ZEP-0141 stages 1–6: added `predicate fn` declarations. A predicate has an expression body in the
  scalar fact IR, supports multiple parameters, guarded-newtype carriers, and `.length` observations,
  expands direct calls to other predicates acyclically, and transfers the normalized formula on the
  true path of conditions and its exact negation on the false path. Non-stable arguments still call
  the predicate without transferring a fact, function-value calls transfer no fact, and predicate
  calls do not invalidate facts. Public predicates export their normalized closed formula through
  API-index schema 31; package-local predicates stay unexported, and missing or unknown encodings
  degrade to ordinary Boolean functions. Added diagnostics `ZR2050`–`ZR2053`, formatter,
  highlighter, completion, hover (source and normalized formula), grammar, and guide coverage.
  Standard-library predicate adoption (stage 7) is deferred.
- ZEP-0142 stages 1–6: added the resolver-internal interval and difference-bound fact backend over
  `Int` terms, including `Length(path)` and overflow-safe arithmetic terms such as
  `values.length - 1`. The dense difference-bound matrix seeds intrinsic `Int` bounds, closes
  transitively with non-wrapping wide constants, detects negative cycles as unreachable paths,
  answers derived comparisons and entailment queries with strong three-valued results, and keeps
  `Long` and unformable terms at `UNKNOWN`. Branch joins use hull and difference-bound joins;
  loops widen after 3 backedge joins; tracked terms are capped at 24 with deterministic eviction;
  and per-context query results are cached. No diagnostic or API-index change; source arithmetic
  terms form only when current bounds exclude overflow. Stage 7 precision extensions are deferred.
- Canonical witness evidence now travels with its target type. Default witnesses, derived
  witnesses, and class-scoped `implementation` blocks activate whenever the target declaration is
  reachable, including through a fully qualified type name or an inferred value from an imported
  API, without importing the owner type. Named witnesses and extensions remain import-scoped. In
  particular, `Stream` methods from its `Functor`/`Monad` conformances such as `map` work without
  `import zeron.collections.Stream;`, while Stream-specific extensions still require
  `import zeron.collections.Stream.*;`.
- ZEP-0197 stages 1-4: `Stream` is now a one-shot pipeline with a private cursor and lifecycle
  state. Terminal extensions claim, consume, and close the cursor on every exit; `close` is
  effect-free and idempotent while `dispose`/`cancel` report cleanup failure. `Stream` no longer
  implements `Iterable` or `Foldable`, inherent pipeline and terminal members are removed,
  witnesses dispatch through internal helpers, and the moved operators live in the explicitly
  imported `zeron.collections.Stream.*` extension module (`flatMapIterable` replaces the old
  `Iterable`-returning `flatMap`). Standard-library sources and tests are migrated.
- ZEP-0238 read-only views and fail-fast cursors. `ArrayList`, `ArrayDeque`, `LinkedList`,
  `ConsList`, `HashSet`, `SortedSet`, `HashMap`, and `SortedMap` expose live read-only views through
  `view()` factories that implement the scoped refinement contracts, with scoped `Pair` components
  for maps. API-index round trips preserve the refinement contracts, view results, scoped
  `iterator`, and per-position qualifiers. Structural mutation of a viewed mutable collection now
  invalidates active cursors: the next `next()` call panics with `A collection was modified during
  iteration.`; value replacement at an existing slot or key does not invalidate a cursor.
- ZEP-0197 stages 5-7: the one-shot stream surface. Stream extension operators and terminals are
  `once` methods, `isClosed` is a `borrow` inspection, `close` is `scoped mut`, and the
  `zeron.collections.Stream.*` `filter` extension borrows each pulled element. The lifecycle state
  machine is shared internally with `Generator` while keeping the distinct stream panic messages.
  Guides document views, live/fail-fast iteration, and the one-shot stream migration. The
  standard-library API version advances once to 29 for the combined ZEP-0238 and ZEP-0197 surface.
- The `ZR3022` warning now explains that `let mut` controls reassignment rather than mutation
  permission, and that mutation permission comes from `&T`. When the local's type is already a
  mutable reference such as `&Array<Int>`, the warning names that type and notes that `let mut`
  only allows reassigning the name. The `ZR3022` explanation adds the common `let mut x: &T`
  misconception, its fix, and the Rust prior that motivates it.
- Fixed code generation for a `let`-bound rank-2 generic lambda with contract-bounded or
  `reified` binders passed as a function value. The binding is now emitted as its polymorphic
  function value instead of being treated as a rank-1 constrained-lambda template, so its
  per-application evidence and descriptor slots keep the declared shape.
- ZEP-0227 standard-library admissibility surface. Scoped methods are accepted on generic classes,
  contracts, and extensions, with receiver-tied `scoped` results and conformance checks. Admitted
  containers gain observation/borrow properties, closed `Option`/`Step` carrier returns,
  receiver-tied cursor returns, transformation callbacks, and cursor-state mutators (`next`,
  effect-free `close`, and `DisposeFailure`-only `cancel`). `Option`, `Step`, `Iterator`, and
  `Generator` adopt the scoped markers; `Option` extensions are callable on scoped options, pattern
  binding binds scoped payloads, and the unscoped control witnesses reject scoped options with a
  targeted diagnostic. The API index moves to schema version 30 with the `borrow` property flag
  and the standard-library API version advances to 28.
- ZEP-0236 `borrow` function parameters and container filtering. A function or method parameter may
  now be declared `borrow T` (or `borrow once T` for an at-most-once element view). Lending does not
  consume the caller's binding, and the borrowed value cannot be stored, returned, raised, consumed,
  or passed to an ordinary or `once` parameter. A lambda that captures a borrowed value becomes
  call-scoped and may only be invoked or lent during the call. Parameter modes compare invariantly
  with the safe `(borrow T) -> U` to `(T) -> U` edge, and contracts, overrides, lambdas, and receiver
  function types agree on the mode. Admitted multi-element containers accept `filter` with the
  derived result: an ordinary pure predicate for plain/scoped elements and a
  `(borrow once T) -> Boolean` predicate on affine containers, with empty derived results. The API
  index moves to schema version 29 and encodes one parameter-mode byte per parameter; external host
  signatures reject `borrow`.
- Fixed formatter spacing for declaration and parameter annotations. `@` now binds directly to the
  annotation name, so canonical form preserves `@Test`, `@Ignore(reason = ...)`, and stacked
  annotations instead of emitting `@ Test`.
- Split the generated test runner into per-test helpers and grouped runner functions. Suites with
  many tests no longer place the entire run in `main()` and exceed the JVM 64KB method-size limit.
  Output order, ignored-test reporting, failure records, and fail-fast behavior are preserved.
- Fixed `matches` payload bindings for primitive types. A `Char` or `Byte` payload in an `if` or
  `while` condition is now initialized with its zero value instead of `null`, so the generated
  method passes verification.
- Fixed equality between a sum value and a written case constructor. `kind == Kind.Second()` now
  compares the sum values through the constructor result instead of rejecting the reference-typed
  operand as a type mismatch.
- Removed the redundant-condition warning that fired for every `if` comparison against a literal.
  The rule now reports only fact-backed constant conditions.
- ZEP-0224 scoped container transformations and equality. A read-only multi-element container that
  stores an `Array<T>` now admits `map`, `flatMap`, `fold`, `forEach`, and `contains(value: T)`.
  `scoped T` and a `scoped` function-type result parse over a relative `admits scoped` type
  parameter, so the derived callback shape is writable. The expected result type selects the derived
  (scoped) or independent overload. Container equality derives from one element `Eq<T>` evidence,
  and `==`/`!=` between scoped containers and a `contains` argument have a static same-origin
  precondition. `==`/`!=` on an admitted container lowers to a generated element-wise helper that
  compares stored `T` and `Array<T>` components through the element `Eq<T>` evidence.
- ZEP-0235 stage 1 affine function parameters. Function-type compatibility compares the `once`
  parameter mode invariantly in both directions, including through reference wrappers and receiver
  function types. Receiver function-type parameter lists now parse `scoped` and `once` markers, and
  newtype shape rebuilding preserves the affinity flags.
- ZEP-0235 stage 2 affine multi-element fixture. An `admits once` container with a public variadic
  factory is checked as a multi-element fixture instead of a single slot. Element accessors consume
  an affine receiver, construction from a mixed plain/affine argument set promotes to an affine
  result, and a named constructor may declare the construction-only `once T...` form. The inner
  `AffineList<once T>` source form is the writable spelling of the canonical `once AffineList<T>`.
- ZEP-0235 stage 3 consuming transformations. `AffineList` admits independent and derived
  `map`/`flatMap`, `fold`, and `forEach` when each consumes the receiver and passes the element to a
  `once` callback. A plain callback, a plain receiver, and `contains` on an affine container stay
  rejected.
- ZEP-0235 structural-observation rejection. Structural equality, derived `Eq`, and derived
  `Hashable` on a multi-element affine container now report their own diagnostic, ZR2049. Both
  observations would read every element without consuming it.
- ZEP-0235 stage 3 lowering. A consuming `map` or `forEach` call on `AffineList` compiles and runs.
  The element moves into the callback, and the callback result becomes the mapped element. `map`
  and `forEach` also walk a real multi-cell chain, so a three-element list maps to three cells and
  visits each element once.
- Fixed argument conversion for a named constructor with a variadic parameter. A primitive element
  passed to a generic factory such as `AffineList.of(20)` is now boxed against the factory's erased
  parameter, instead of leaving an `int` where the parameter is `Object`.
- Fixed variadic holder packing for a named constructor factory. An element whose stored existential
  needs a holder, such as `ArrayList.of(Box.new(Text.new()))` assigned to
  `ArrayList<Box<: Render>>`, is now packed before it reaches the factory's erased `Object[]`, so the
  stored element reads back through its holder instead of failing a cast.
- ZEP-0235 stage 4 index and guides. The library index round-trips the `admits once` element and the
  `once` callback parameter mode. The functions and collections guides describe the parameter mode,
  the independent/derived result split, and the structural-observation rule.
- ZEP-0225 stage 1 mutable containers. A `T admits scoped` class with one `mut put(value: T): Unit`
  is admitted as a mutable container. The write accepts only a value with the receiver's origin and
  only through a sealed `&` view; foreign, unscoped, and affine writes are rejected. `clear`,
  `remove`, a second write, a mutable property, and a mutable affine container are rejected.
- ZEP-0225 stage 2 variance. A read-only admitted container accepts declaration-site `out T`, and the
  new qualifier gate rejects an assignment that changes `scoped` or `once` on the same container.
- ZEP-0225 stage 3 projections and write lowering. A write through the sealed `&` view runs: `put`
  stores the element and its effect is observable. The admitted write body may store its own
  parameter. An `in` projection is rejected in result position and on a scoped container, because a
  write-only view carries no origin authority.
- ZEP-0225 stage 4 index revision. The API-index schema moves to version 28. The index round-trips
  the mutable shape, its write member, the `admits scoped` marker, and a covariant `out` parameter.
  A same-origin covariance test covers the accepted widening and the rejected reverse direction.
  The collections and generics guides describe mutable containers, origin-checked writes, element
  covariance, and the qualifier and projection rules.
- ZEP-0226 stages 1-2 joins and promotion. An `if` or `match` that joins values from different
  origins now produces one local value; the joined value cannot escape either contributing scope.
  A join that mixes a scoped and an unscoped branch promotes to the scoped origin, and an affine
  branch keeps `once`. Mixed-origin container construction stays rejected and now reports ZR2048.
- ZEP-0226 stage 3 empty factories. A public zero-argument `empty` constructor is admitted on an
  admitted container. An empty value adopts the expected scope at its immediate use site, and a
  local bound to the unqualified type cannot later enter a scoped context.
- ZEP-0226 stage 4 mutable emptying. A mutable scoped container admits a zero-argument `empty`
  factory, `mut fn clear(): Unit`, and a removal that returns the element's empty form. `clear` and
  removal keep the receiver's origin and need a sealed `&` view; a removed element cannot escape.
- ZEP-0226 stage 5. An empty value that cannot adopt a write's origin reports ZR2048 instead of
  ZR2041. A runtime test clears a mutable buffer and removes one element, and both calls return 0.
- ZEP-0237 stages 1-3. A free function's result now follows the unique source parameter that
  mentions its relative `admits scoped` type parameter. `identity<T admits scoped>(value: T): T`
  returns a scoped result for a scoped argument and an unscoped result for an unscoped one. A result
  with no source parameter, or with two, reports ZR2048. A plain call records the result origin from
  the candidate argument. The affine half also landed: an `admits once` relative result lets the
  returned value leave through the result, so `fn identityOnce<T admits once>(value: T): T = value`
  is accepted. A relative call result now reaches the escape check: `fn leak(file: scoped File): File
  = identity(file)` reports the ordinary escape error.
- ZEP-0237 stage 4, first part. A generic application keeps one qualifier per type argument, so
  `Map<scoped File, scoped File>` parses with both positions scoped. The canonical
  single-parameter form keeps its outer flag and compares equal to a substituted application.
- ZEP-0237 stage 4 position-aware reads and construction. A member's declared return type now
  selects its type-parameter position, so `get(index: Int): V` on a two-parameter container reads the
  value position and keeps that position's origin. An element-returning member on an unqualified
  position stays an ordinary read. Construction binds each argument to its own declared position: a
  two-parameter constructor accepts a key and a value from independent origins, two origins in one
  position still report ZR2048, and a construction whose positions disagree keeps an opaque origin.
  The source form prints a qualifier per position, and a substitution keeps the position lists.
- ZEP-0237 stage 4 multi-parameter containers. A declaration may admit several parameters, and each
  one is a separate element position. A read-only multi-parameter container admits one lookup that
  takes one position and returns another, such as `get(key: K): V`, together with accessors that
  return a position without taking one. A callback, a collection result, a member that takes more
  than one position, and a member that returns the position it takes report ZR2047. The resolver
  checks each qualifier against the parameter at its own position, and the assignability gate
  compares the per-position qualifiers, so a qualified argument on an unqualified position reports
  ZR2046. The generics guide and the ZR2047 page describe the shape.
- ZEP-0237 stage 5 multi-source combinators. A read-only multi-element container admits `concat`
  and `zip`, each taking one container of the same element and returning the container. `concat`
  joins the two input origins, so a pair from different origins records a fresh token that matches
  neither. `zip` pairs elements positionally, so both inputs must share one origin and a mismatch
  reports ZR2048. An input with no origin, such as an empty container, leaves the other input's
  origin. A combinator body may return a fresh instance of its own container built from the receiver
  and its one argument; the return check accepts that construction, and the call site keeps the
  combination origin. Only the two names are admitted, and the affine shapes stay out. The
  collections guide and the ZR2048 page describe the rules.
- ZEP-0237 stage 6 API-index position lists. A generic application now writes one qualifier byte per
  type argument, so a multi-parameter container such as `Map<scoped K, scoped V>` keeps each
  position's `scoped`/`once` origin across separate compilation. The canonical single-parameter form
  still encodes its qualifier in the outer flags and writes zeros in the position bytes, so existing
  programs compare equal. The encoding shares schema 28, whose comment now records both the variance
  meaning and the per-position qualifiers. `AdmittedContainerTest` round-trips both-qualified,
  key-only, value-only, and `once` positions.
- ZEP-0226 complete. The generics and collections guides describe joins, promotion, empty values, and
  mutable emptying. The API index is unchanged (schema 28).

### Standard library

- ZEP-0248: added wall-clock `zeron.time.Timestamp` and `zeron.time.WallClock`. `Timestamp`
  stores epoch seconds and a validated nanosecond adjustment in `0..999_999_999`, with factories
  for milliseconds, seconds, and seconds plus nanoseconds, checked `plus`, `minus`, and
  `elapsedSince`, `Comparable`/`Eq`/`Hashable`, and canonical UTC ISO-8601 `Display`. `WallClock`
  provides `system()` and `fixed(timestamp)`; `Timestamp.now()` samples the host wall clock.
  Runtime `TimeSupport` renders canonical UTC text, and the standard-library API version advances
  to 33 with no API-index schema change. Updated the time guide, design overview, ZEP and
  workstream records, and focused time tests.

### Tooling

- Added bundled agent guidance and a capability registry. `agent/guidance.md` records the
  corrections that matter most for AI agents, starting with `let mut` versus mutation permission,
  and `agent/capabilities.txt` maps an intent to the Zeron facility and guide chapter that serves it,
  including rank-2 generic values, higher-kinded abstractions, raised effects, and scoped or affine
  values. The `guide/` chapters now ship as toolchain resources so every registry entry resolves in
  an installed build; `AgentGuidanceTest` checks the registry, its guides, and the shipped guidance.

## [0.11.0] - 2026, 10 DEC

### Compatibility and migration

- The API-index schema advances from 20 to 27, and the standard-library API advances from 24 to 27.
  Schema 21 carried the pinned deep-immutability marker; schema 22 adds exported field lists and
  pinned immutability facts; schema 23 records numeric literal-suffix input forms, sign modes, and
  their origin; schema 24 records the `once` and `borrow` affinity flags of exported signatures;
  schema 25 records `admits scoped` / `admits once` on type parameters and the qualified-container
  flags of generic applications; schema 26 carries the canonical `void` `Unit` result ABI; schema 27
  adds the exported function-shape table with the `Object`-super-interface flag. Indexes that predate
  the current schema (12 through 26) are rejected with a rebuild diagnostic rather than partially
  read; schema 9 remains readable as the pre-`under` reference.
- `Unit` results at JVM boundaries (ZEP-0198) now emit `void` when the source result is exactly
  non-nullable `Unit`: declarations, contract methods and defaults, function shapes, lambdas, and
  host `void` bindings use `V`, statement positions carry no `pop`, and the singleton is loaded only
  at erased or host positions. The API-index schema advances to 26 and function-shape keys use the
  `zeron-function-shape-v3` encoding, so compiled libraries and generated shape classes must be
  rebuilt once. Schema 9 remains readable, but a schema-9 index that exports a `Unit` result is
  rejected because the older reference-returning ABI cannot be mixed with the canonical form.
- Arithmetic operators now require per-operator capability contracts instead of the `Numeric`
  aggregate: `Additive`, `Subtractive`, `Negatable`, `Multiplicative`, and `Divisible` for `+`, `-`,
  unary `-`, `*`, and `/`; `Numeric` and `Fractional` require those capabilities. A user-defined
  `witness Numeric<T>` must move `add`, `subtract`, `multiply`, and `negate` onto the capability
  witnesses; redeclaring an inherited member is an error. `/` on `Integer` is now rejected because
  no `Divisible<Integer>` witness exists.
- User-declared effect subtyping with `under` was removed. Effects now match by exact identity,
  including exact applied type arguments for generic effects, and `under` reports a targeted
  migration diagnostic. Replace an effect hierarchy with a named effect-row alias, list the
  concrete effects in each handler, and keep an explicit `case Effect` for an intentional
  catch-all. Shared payload data belongs in a common data type; shared behavior belongs in a
  common contract and helper.

### Compiler and language work

- Lambda bodies, template factories, and function-reference helpers now emit in their declaring
  holder, class, contract, effect, or HKT default owner instead of the entry holder (ZEP-0199
  stage 1). A lambda in its declaring class accesses private members directly; other classes keep
  the existing nest and cross-package bridge rule. Shape names and the library index are unchanged.
- Function adapters are canonical per build (ZEP-0199 stage 2): the key includes the erased source
  and target shapes, both result forms, and hidden-slot arity, and the name is derived from that key
  rather than discovery order. Each distinct plain or nullable adapter is emitted once in the entry
  holder, and every call site names that holder explicitly. Shape names and the library index are
  unchanged.
- `Object` shapes are demand-driven (ZEP-0199 stage 3): a typed function shape receives the
  `Object`-shaped super-interface and boxing bridge only when the compilation actually crosses into
  its canonical `Object` form. A provider that already emitted the shape records the flag in the
  library index; a consumer upcasts when the flag is set and otherwise emits the deterministic
  `Object` shape and a local adapter. Hidden-slot shapes never carry a bridge. The API-index schema
  and standard-library API advance to 27 with the new shape table.
- Extension calls on a function-typed newtype no longer adapt the receiver to the substituted
  shape. The receiver is converted to the extension's erased declared parameter, so `IO<Int>.run()`
  passes the `() -> Object` value the callee invokes instead of a `() -> Int` value that only
  implements the typed shape. This surfaced once `Object` bridges became demand-driven; the typed
  shape's upcast bridge still covers the typed-to-`Object` direction.
- Shape interface names are shortened (ZEP-0199 stage 4) to
  `zeron.runtime.Lambda$V3$<readable>$<16 hex>`, a bounded readable signature plus a 16-hex content
  prefix of the canonical encoding. The rendered-name format version is separate from the canonical
  shape encoding, so renaming a shape does not change shape identity. The library index records each
  provider shape's rendered name; a build rejects a name that collides with another shape or with a
  provider-index name, and rejects a provider name that disagrees with this compiler's rendering. The
  shape table keeps schema 27 because stages 3 and 4 ship in the same cycle.
- Lint configuration is available (ZEP-0221, stage 1). The existing `ZR3010`–`ZR3021` warnings are
  now a registry-backed lint layer with `allow`, `warn`, and `deny` levels. Projects configure group
  and rule levels in `[lints]` and `[targets.<name>.lints]`, and `--lint <rule-or-group>=<level>`
  overrides both. Defaults, codes, messages, and spans are unchanged; `deny` reports an
  error-severity diagnostic without aborting later analysis and exits with status 71. ZEP-0221's
  accepted lint inventory is registered, cataloged, and routed through the lint policy. The shipped
  analyses include never-reassigned mutable locals, unused declarations and parameters, conservative
  expression and statement shapes, nullable/disposable lifetime probes, effect-handler shapes,
  private API leaks, and the stylistic/pedantic rule family.
- Class patterns now compute totality soundly across every match root: nested class patterns, named
  patterns, applied generic identities, and effect-handler arm completeness share one predicate, and
  an opted-in concrete class is a direct root. Public patterns appear in member discovery and
  completion as `name(...)` members.
- Numeric literals and literal patterns are stabilized: signed boundaries fold before range
  checking, `L` requires a boundary, out-of-range values report `ZR1004` instead of crashing, and a
  literal-pattern case names the domains it accepts.
- Numeric literal suffixes are declared through a provider model: a factory names its input form
  (`text`, `string`, `int32`, `int64`, `float64`, `exact`), sign handling is explicit, and the API
  index records the origin, input, and sign of every exported suffix.
- `[]` and `[]=` work for user-defined types through `zeron.lang.Index<K, V>` and
  `MutableIndex<K, V>`. Intrinsic arrays keep their intrinsic path and bounds behavior; other types
  resolve through a partially applied witness search, and a missing key raises the standard indexing
  failure. `MutableIndex.set` is mutating, so indexed assignment requires a mutable receiver, and a
  witness implements it with an explicit reference receiver. `ArrayList<T>`, `HashMap<K, V>`,
  `SortedMap<K, V>`, and `IdentityHashMap<K, V>` implement the capabilities directly, and
  `zeron.lang.indexingFailure<V>` raises the shared failure from a `fetch` that must produce a value.
- `once` values, consuming methods, and binding affinity are implemented (ZEP-0222). `once` and
  `borrow` are contextual declaration modifiers before parameters, receivers, results, and methods,
  and compose with `scoped` as `scoped once`. A `once` binding is affine: it may be consumed at most
  once on a path. A uniform moved-declaration set tracks consumption, so a plain local used by a
  consuming call is also rejected on reuse; a conditional that joins an affine branch is affine; a
  binding declared outside a loop cannot be consumed inside it. Affine values are sealed to `once`
  and `borrow` members, may initialize only an immutable `let`, may leave only through a `once`
  result, and cannot be stored, captured, indexed, iterated, or raised as an effect payload. The
  flags are recorded in the API index and honored by contracts, defaults, overrides, and extensions;
  host signatures reject them; type-level `once` for an admitted container arrives with ZEP-0202
  below.
- Read-only single-slot generic admissibility is implemented (ZEP-0202). A type parameter opts in
  with `admits scoped` or `admits once`, and only an opted-in container accepts a qualified element
  argument. The writable source form is the inner `Box<scoped T>` / `Box<once T>`; it normalizes to
  the internal outer form `scoped<o> Box<T>` / `once Box<T>`, which the API index records and the
  formatter prints back as the inner form. The slice admits one immutable slot, a constructor, `get`,
  and independent `borrow` observations; mutating, collection-returning, callback-taking, and other
  element-returning members are rejected. Construction introduces the qualifier (a scoped argument
  ties the container to the argument's origin; an affine argument moves into the container), and
  `get` eliminates it (a scoped receiver yields a scoped element, an affine receiver is consumed and
  yields an affine element). Admissibility markers participate in contract conformance. Other
  container shapes remain in ZEP-0223 through ZEP-0227.
- Read-only multi-element generic admissibility is implemented (ZEP-0223). A scoped-only admitted
  container may store several elements and expose several element views, including indexed access,
  while keeping the receiver-conditional view: every element-returning member yields a scoped
  element from a scoped receiver, and non-element observations such as `size` and `isEmpty` stay
  callable. Construction still moves an affine element into a single-slot container, but a
  multi-element container rejects `admits once`, requires at least one direct element at every
  public construction entry point, and rejects mixing elements from different origins. Callbacks,
  collection and cursor returns, transformations, and writes remain outside the read-only surface.
  The purpose-built `FrozenList<T>` fixture lives in tests; no standard-library signature changes
  and the API-index schema stays at 25.
- `String` provides `Comparable<String>`, so `<`, `<=`, `>`, and `>=` order strings by Unicode code
  unit through the host `String.compareTo`, and `String` keys work with `SortedMap`, `SortedSet`,
  `PriorityQueue`, `sorted`, and `sort`. The order agrees with `Eq<String>` and `Hashable<String>` and
  is not locale-sensitive.
- `Float`, `Char`, and `Boolean` provide `Comparable`, so ordered collections accept them as element
  and key types. `Float` orders by `Double.compare` and therefore agrees with `Eq<Float>` and
  `Hashable<Float>` (`NaN` equal to itself and after every other value, `-0.0` before `0.0`); `Char`
  orders by code point; `false` orders before `true`.
- Let-bound lambda inference now derives per-operator capability bounds, keeps the aggregate bound
  when an operand is a numeric literal, follows `String + T` through `Display`, and infers the shape
  of an invoked parameter from the call. The resulting scheme instantiates at use sites from argument
  types, an expected function type, or explicit type arguments.
- Added the ZEP-0183 match-dispatch policy as `[build].match-dispatch = "auto" | "chain" |
  "type-switch"`. `type-switch` forces the bootstrapped `SwitchBootstraps.typeSwitch` lowering for
  eligible reference-root matches, preserving arm order, duplicate labels, OR alternatives, guards,
  nested refutation, applied identity, and null/no-match behavior. A direct no-restart form is used
  when every arm is unguarded and every selected alternative is total after its label test; otherwise
  the restart protocol runs. `auto` now lowers eligible unguarded matches to the direct form by
  default, after the measured size criterion was revised to a bounded increase: a call site adds a
  fixed bootstrap constant-pool block per class (~343 bytes) plus ~10 bytes per label, and the direct
  form returns fewer instructions, about half the branches, and stack-map frames within one of the
  chain at parity throughput. `auto` never selects the restart form, which is 1.35–1.52× slower and
  stays behind `type-switch`; `chain` forces the old lowering. Literal and primitive
  roots, arrays, function shapes, newtypes, holder-backed existentials, and non-denotable labels keep
  the chain.
- Advanced interactive REPL part 1 (ZEP-0194). Submissions now use parser-backed completeness with a
  tri-state result and top-level unit spans, and the evaluator maps diagnostics and suggestion edits
  from generated scaffolding back to user coordinates. Generated and library warnings are hidden by
  default, `:warnings user|all|summary|off` controls warning presentation with per-submission dedupe,
  and suggestions render as terminal help against user spans. The prompt adds a JLine 4 terminal
  adapter with in-memory history, keeps a plain reader for non-interactive input, and suppresses
  prompts when input is not a terminal. JLine 4 prefers the FFM terminal provider and fails over
  cleanly when the runtime denies native access. The distribution launchers pass
  `--enable-native-access=ALL-UNNAMED`, and the shaded executable JAR carries the matching
  `Enable-Native-Access` manifest attribute, so JLine's native access does not emit the JDK 24+
  restricted-method warning.
- Advanced interactive REPL part 2 with the session foundation. A snippet registry now builds one
  synthetic unit from persistent top-level `fn`, type, contract, and similar declarations, so later
  submissions can call them. Forward-referenced declarations wait as pending and activate when the
  provider arrives, redeclaring a declaration replaces it and reports dependents stale, and `let`
  bindings can be redefined with the previous value visible to the new initializer. Imports, values,
  and declarations share one session registry: replacing an import by simple name or changing a
  name between a declaration and a value replaces the old provider, value initializers record
  resolution-backed dependencies, and stale values are excluded from later wrappers and reported
  rather than silently reused. A stale binding can be redefined fresh without exposing its old
  value. A pasted block is split at depth-zero semicolons and evaluated in source order. Package and
  namespace submissions are rejected with a targeted message.
- Advanced interactive REPL part 3 with the execution-agent boundary. Production sessions now run
  submitted code in a local JVM subprocess. A magic/version handshake, length-prefixed typed frames,
  and a dedicated pipe keep the front end from loading generated classes or holding submitted
  values; user output and error arrive as ordered stream frames. The agent owns one generation
  class loader and its live value map, creates a new generation when an existing runtime type is
  replaced, and marks live values stale. Ctrl-C requests interruption and terminates
  the agent after a one-second grace period; crashes discard live values and are recovered without
  replaying submissions. `:reset` restarts the agent, clears session declarations and values, and
  retains warning mode and command history. Expression results arrive as bounded value trees with
  cycle references, depth/node/entry/string limits, and explicit truncation markers; `Display`
  evidence supplies leaf text when available and arbitrary objects remain opaque.
- Advanced interactive REPL part 4 with introspection, scratch values, and completion. Successful
  non-`Unit` expressions now become compiler-typed `$n` scratch results, with `it` aliasing the
  latest result unless a user binding shadows it. Output is formatted as `$n: Type = <value tree>`.
  `:type`/`:t` reports an expression's inferred type without evaluating it or consuming a scratch
  number, and `$n`/`it` are available to `:type` and top-level submissions. `:info`/`:i` reports a
  binding, declaration, import, or scratch origin and type/signature; `:kind`/`:k` reports type
  constructor arity; `:list` shows snippet compilation-group membership; and `:drop` removes a
  snippet, atomic compilation group, active name, or `$n`, returning dependents to unresolved or
  stale. Mutually recursive declarations share a strongly connected compilation group, while
  independent declarations remain separate. Scratch dependencies participate in drop invalidation,
  and references are rejected in nested function, lambda, and member bodies. JLine completion now
  covers command names, visible session names, scratch references, keywords, and direct or
  inherited members of session-declared and bundled standard-library types, including members on
  call-expression receivers; insertion preserves the receiver and replaces only the member name.
  Default warning presentation hides generated and library warnings
  without printing suppression-count notices. Adding a new type no longer invalidates unrelated
  live values; replacing an existing declaration that changes runtime types still starts a fresh
  generation. `:help` presents commands on separate lines.
- Advanced interactive REPL part 5 with transcripts and the completed guide. `zeron repl` accepts
  `--script <file>` and executes `>` input lines, `...` continuations, and `#` comments while
  treating other lines as expected output that it does not compare. Prompts and color are suppressed
  for scripts, and the command exits `0` when every submission is accepted, `1` when a submission is
  rejected or its evaluation fails, and `2` for usage, transcript-format, or execution-agent startup
  failure. The interactive prompts are now `> ` and `... `, the REPL guide documents the implemented
  commands, session limits, no-replay and type-generation rules, and the deferred list, and exact
  transcript tests compare captured output and exit status in the harness.
- The REPL now resolves the installed standard-library API index once per session and compiles
  submissions against it instead of bundling standard-library sources repeatedly. The execution
  agent adds the compiled library to its classpath; missing or incompatible installations continue
  to use the bundled-source fallback.
- Implemented ZEP-0193's suggestion model. Diagnostics can carry structured repair suggestions with
  a title, rationale, one or more edits, and a `determined` or `candidate` applicability; help notes
  are prose-only again, and preferred state is derived as exactly one determined suggestion.
  Generated contract and witness stubs are determined suggestions, and an unqualified sum case
  outside its match offers one candidate per visible sum. The terminal formatter prints each title
  and rationale with a bounded preview for a single short determined edit; the language server
  applies all edits of one suggestion in one `TextDocumentEdit`, honors `context.only`, never marks
  alternatives preferred, and drops stale or invalid suggestions instead of throwing. The version-1
  diagnostics document gains an optional `suggestions` array.
- Implemented ZEP-0190. Effect declarations no longer accept `under`; effect rows, handler cases,
  coverage, and dispatch use exact effect identity, while `performs Effect` and an unguarded,
  irrefutable `case Effect` remain the only catch-all. Generated effect payloads no longer encode
  user ancestry through JVM superclasses or marker interfaces, and the library index no longer
  carries `under` edges or effective inherited payload shapes.
- Implemented ZEP-0191. `effect alias Name = { ... };` declares a closed, finite effect row that
  expands transparently in `performs` clauses, function types, and handler-type sets. Members are
  resolved to exact effects, de-duplicated, `Effect`-absorbed, and cycle-checked at declaration
  time; handler cases remain concrete. Public aliases are exported through the API index with their
  expanded rows, and alias names never participate in type identity or runtime dispatch. Hovering an
  alias, at its declaration or at a row that names it, shows the name with its expanded row. Bare
  aliases in effect-row type arguments and parameterized or open aliases remain follow-up work.
- Implemented ZEP-0158's remaining standard-library entry points. `TextReader.open(path) { ... }`,
  `TextWriter.create(path) { ... }`, and `HttpClient.use(config) { ... }` acquire a resource, run a
  sealed receiver block, and dispose it on exit; `HttpClient.send` is now `scoped`, so it stays
  callable through the sealed client. `File.read` keeps its existing shape.
- Implemented ZEP-0195. A potentially effectful call — one with a `&` receiver or argument, an
  indirect call, a host or unsafe boundary, or any call without an established purity summary —
  now invalidates heap-observation flow facts, including member observations. Binding-value facts
  (root non-nullness and runtime class) and `Length` over an unchanged root survive, so checked
  construction never elides a validator from a stale proof. Every type-intrinsic fact exemption
  now routes its eligibility through one internal immutability query in addition to the existing
  scalar-carrier check, so future carriers cannot bypass it.
- Implemented ZEP-0196. Deep immutability is derived from intrinsic, newtype, product, sum,
  generic, class, and sealed-contract declarations, with a greatest fixpoint for recursive types;
  arrays, mutable references, function values, open contracts, and imported host types are
  conservatively not immutable. `admits immutable` requires a derived deeply immutable explicit or
  inferred type argument and names the member, field, or type argument that refuted the property; it
  combines with `nullable` but not with `mutable` or `effect`. Public types now carry pinned
  tri-state facts and their complete field lists in the API index, together with a fact-semantics
  version; conditional facts record declaration-parameter indices and external type references
  rather than flattened dependency results, so a dependency upgrade cannot leave a stale
  "immutable" assertion. Consumers use the pinned facts and never re-derive library types; a
  missing or version-mismatched fact reads as not immutable.
- Implemented ZEP-0162's version-1 boundary. A `scoped` marker in a type argument, generic
  instantiation, array, type parameter, function type, or external (host) signature is rejected with
  a targeted `ZR2041` diagnostic that names the position and the escape it would allow, instead of a
  generic syntax error. Concrete scoped parameters inside generic functions keep working.
- Implemented ZEP-0216's class-pattern stabilization. Totality analysis now keeps a class test or
  applied-identity test refutable when a named pattern follows it, so a non-exhaustive match is   no longer accepted as total; effect-handler completeness uses the corrected result. Direct class
  roots work for generic and non-generic classes, and public patterns appear in member discovery
  from both source and library-index declarations.
- Implemented ZEP-0217's numeric literal stabilization. Malformed integer literals report their
  literal-domain diagnostic instead of crashing the parser, negative `Int` literal patterns resolve,
  signed boundaries are folded before the range check so `Int.MIN_VALUE` and the `Long` boundary are
  writable and `1L2` is rejected as one malformed literal, and an out-of-range literal or literal
  pattern reports `ZR1004` rather than reaching emission. `ZR1004` is retitled "Numeric literal out
  of range" and covers scanning, parsing, pattern, and suffix-input ranges, and a nullable expected
  type converts an unsuffixed literal to its non-null base type.
- Implemented ZEP-0218's suffix provider model. The built-in `L` suffix and library-declared
  suffixes share one resolution path; suffixes may be owned by classes and newtypes, declared input
  forms select the exact-value or string channel, and an explicit sign policy decides whether a
  suffix sees the sign. Public suffixes export their origin, input forms, and sign mode through the
  schema-23 index records.
- Implemented ZEP-0220's indexing capabilities. `receiver[key]` resolves through `Index<K, V>` and
  `receiver[key] = value` through `MutableIndex<K, V>`, with the key and value types inferred from
  the receiver and key expression. Intrinsic arrays and byte arrays keep their highest-precedence
  behavior, a missing capability is a static error, and a runtime miss raises the same
  `IndexOutOfBoundsException` family as array indexing. `ArrayList`, `HashMap`, `SortedMap`, and
  `IdentityHashMap` adopt the new capabilities; `set` is available only through a mutable receiver.
- Implemented ZEP-0228's lambda inference expansion. A `let`-bound lambda now infers the per-operator
  capabilities (`Additive`, `Subtractive`, `Negatable`, `Multiplicative`, `Divisible`) instead of
  the aggregate `Numeric`/`Fractional` bound, and operator inference is skipped when an operand is a
  literal so the literal keeps its contextual default. `String + T` resolves through `Display`, and
  an unannotated parameter that the body invokes infers a function type from the call arguments,
  the expected type, or explicit type arguments.

### Language server

- Hover evidence is split by contract and rendered as a `zeron-hover` fence instead of a Markdown
  list. A closed set of standard contracts that nearly every type carries (`Decode`, `Encode`,
  `Codec`, `Shape`, `Display`, `Eq`, `Hashable`, `Comparable`, `Main`, and the arithmetic and
  index-operator contracts) collapses into a `+N more` details block, while the other witnesses
  visible from the current file stay in the open `**Evidence:**` fence. A hover with only standard
  evidence shows just the collapsed block, and a fully project-derived type now leads with its
  distinctive contracts.
- Hovering a value whose type mentions a bounded type parameter lists the parameter's constraints
  again. The value line keeps its own type and only the constraint note is added.
- Hovering a contract requirement at its own declaration no longer resolves to a delegating
  witness's synthesized implementation, so the requirement keeps its signature and documentation.
- A Java member declared by an external facade now hovers as just the facade declaration. The call
  site's positional signature and the host binary signature are suppressed because the facade
  already carries the source parameter names and source type names. A member without a facade keeps
  its binary signature, and a call site without a facade keeps its call-site shape.

## [0.10.0] - 2026, 2 DEC

### Compatibility and migration

- The API-index schema advances from 19 to 20, and the standard-library API advances from 23 to 24.
  Regenerate compiled library indexes and use the matching standard-library index when upgrading
  the compiler.

### Compiler and language work

- Implemented ZEP-0097's `MAPPING` annotation target. Annotation declarations may list `MAPPING`,
  field-mapping clauses in a `model` body may carry annotations, and an application on a parent
  contract assignment is rejected. Clause applications validate through the existing annotation
  rules (target, arguments, one application per annotation, and a public annotation for a public
  model), are carried into resolved mapping metadata, and are exported for public models under
  API-index schema 20; the generated `Model<T>` descriptor is unchanged.
- Implemented the ZEP-0138 scalar predicate and fact IR, and the ZEP-0140 comparison facts built on
  it. Conditions over `Int`, `Long`, `Boolean`, and `String` stable paths now carry normalized
  comparison formulas through `and`, `or`, `not`, `if`, and `while`; false paths retain the negated
  formula, joins intersect the fact sets, and assignment invalidates every fact that mentions the
  written path or a path beneath it. Array and string lengths are immutable structural terms. A
  guarded newtype with a stable validator contributes its predicate as a type-intrinsic fact. The
  indexed API gains schema 19 with a closed, versioned predicate blob on guarded-newtype exports;
  an unknown encoding version is treated as an absent predicate, and the `validated` marker remains
  for compatibility.
- Implemented ZEP-0139 checked construction. A guarded newtype now exposes a public `new` in
  addition to `tryNew`; the argument and validator are each evaluated once, a constant-true or
  fact-proven call elides the runtime check, a provably false call is reported as `ZR2043` on a
  reachable path, and a dynamic failure raises the host-visible
  `zeron.runtime.ValidationException`, which extends `IllegalArgumentException` and omits the raw
  value. A validator fault propagates unchanged. `tryNew` keeps its `Option` result, and an imported
  guarded newtype whose library does not export its predicate rejects `new` with `ZR2044` instead of
  accepting an unchecked value, and a `tryNew` call that can only produce `None` reports warning
  `ZR3021`.
- Split the `ZR2015` fallback code into dedicated diagnostics. Effect declarations and rows now
  report `ZR2029`, numeric literal suffix declarations `ZR2030`, standard-library protocol
  contracts `ZR2031`, incomplete contract implementations `ZR2032`, derived contract witnesses
  `ZR2033`, and top-level value declarations `ZR2034`; `matches` restrictions report `ZR2010` and
  `ZR2015` is now retitled "Invalid declaration shape". Sealed-contract declaration checks report
  `ZR1110` from both parsing and resolution, and suffix duplicate rules report `ZR2030`. Misrouted
  diagnostics moved with them: unknown values in assignments now report `ZR2001`, ambiguous names
  `ZR2002`, generic external functions `ZR2024`, and literal range checks during typing `ZR2014`.
- Split the remaining broad resolution codes. `ZR2005` now covers generic application and
  projection; opening patterns and existential types report `ZR2035`, reified type use `ZR2036`,
  contract witness declarations `ZR2037`, missing or ambiguous witnesses `ZR2038`, and effect rows
  `ZR2029`. Effect handler and dispose rules moved from `ZR1108` to `ZR2039`, annotations to
  `ZR2040`, and scoped-value flow from `ZR1108`/`ZR2009` to `ZR2041`. Pattern rules moved from
  `ZR2008` to `ZR2042`, leaving `ZR2008` as "Invalid match expression"; sealed-contract declaration
  checks report `ZR1110`. Inference hints in `ZR2005` moved to `ZR2022`/`ZR2023`.
- Implemented the pipe operators from ZEP-0186: `.>` applies a unary stage, `./>` maps through
  `Functor`, `.?>` filters through `Filterable`, and `.>>` binds through `Monad`. A stage is either
  a placeholder expression using `_` or a unary function, and the operators share one
  left-associative precedence level between `??` and `or`. Lowering uses a temporary binding for
  the placeholder apply form and the existing witness-dispatched `map`, `filter` and `flatMap`
  calls otherwise. The scanner, formatter spacing, syntax highlighter, and grammar reference carry
  the new tokens. A pipe stage may also omit its receiver for a visible extension or instance
  member: zero-argument references use `Type::member` (`String::trim`), and argument-bearing calls
  use `Type.member(args)` (`Option.map(f)`); both are stage-only forms.
- Implemented ZEP-0184's nominal `Self`. A class body expands `Self` to the enclosing nominal type
  applied to its own type parameters, including under `&`, `?`, arrays, and generic arguments;
  extensions and top-level declarations reject it. Contracts accept `Self` only as a complete
  result, optionally under `&` or `?`, substitute the final implementing class at conformance, and
  erase the result to the contract type in generated interfaces. Contract defaults type `this` as
  the contract receiver and may return it as `Self`. The API index records the self result marker
  under schema version 18.
- Implemented ZEP-0160 scoped values and ZEP-0161 scoped receiver methods. Parameters of functions,
  methods, lambdas, and function types accept `scoped &T?`; immutable locals inherit the origin,
  and returns, assignments, field writes, argument passing, iteration, indexing, and ordinary member
  access reject an escape. Conditional and `match` results keep one origin, so a scoped branch cannot
  be joined with an ordinary or differently-originated value, and a lambda capture or raised-effect
  payload that carries a scoped value is rejected. Scoped values are sealed to `scoped` methods. Classes may declare
  `scoped fn` and `scoped mut fn`, whose `this` keeps internal member access but cannot escape;
  `scoped Self` results are receiver-tied. The API index reuses schema version 18 for the parameter,
  receiver, and result flags, and the runtime descriptor is unchanged.
- Implemented the compiler surface of ZEP-0158. Receiver function types accept a scoped receiver,
  `(scoped &File).() -> T`, and a trailing block argument against such a parameter runs with the
  resource as a sealed block receiver: only `scoped` members are callable through it, field and
  property reads are rejected, the receiver cannot be returned, and a block that is not written
  inline at the call site is rejected. `DisposeFailure` grows `bodyFailure` and `suppressed`
  alongside `cause`, and the standard-library construction sites pass them. `Disposable.dispose`
  and every implementer are now `scoped mut dispose`, so a sealed handle can release itself while
  member values read through `this` stay usable for host interop. Standard-library block entry
  points follow in the standard-library section below.
- Implemented ZEP-0185. Contract requirements and defaults accept `scoped fn` and `scoped mut fn`;
  a class implementation may strengthen the receiver or parameter flags but cannot weaken them, and
  the result flag must match exactly. A scoped default types `this` as receiver-tied, so
  `scoped Self` is the canonical view and plain `Self` is an escape, and a scoped result must derive
  from `this`. Ordinary extensions accept scoped methods whose receiver is the first parameter;
  `scoped` on contract properties, static members, generic contracts or extensions, and
  `scoped extension` containers is rejected. The API index reuses the existing flag encoding.
- Implemented ZEP-0163. A contract method's receiver fixes its read-only binders to the receiver's
  own argument, so `F<&Point>` solves `A` as `&Point` for `map`, `filter`, `count`, and other
  inherited members instead of widening it to `Point`. The admission applies only to the receiver
  position: arguments, nested arguments such as `F<Option<&Point>>`, nullable receivers, and
  explicit type arguments keep the ordinary rule.
- Implemented ZEP-0168. A contract that requires another contract may redeclare an inherited
  method with a narrower return type. The redeclaration is checked against every inherited
  declaration, parameters, effects, mutability, defaults, and variadic shape stay exact, and the
  existing class-side bridge supplies the inherited descriptor. Without a redeclaration, inherited
  declarations must still match exactly.
- Implemented ZEP-0170. A comprehension-shaped `do` block whose constructor resolves to the
  concrete `Stream<_>` reports warning ZR3020, which recommends a for-expression with `yield`.
  `Option`, `Result`, constructor-generic blocks, and blocks that end in a monadic expression are
  unaffected. The `for`/`do` boundary is now documented in the for-expression guide.
- Scoped methods may publish receiver-owned member reads as `scoped` results, so
  `scoped fn text(): scoped &TextReader = this.textValue;` hands out a receiver-tied view while an
  ordinary field or property read through a sealed receiver stays rejected. A nested lambda that
  captures a block receiver now reports an escape unless it declares its own receiver: `this` inside
  a receiver-less lambda that resolves to the enclosing block receiver is rejected.

### Standard library

- Added `zeron.fs.File`, an open file handle over `zeron.io.Reader`. `File.read(path) { file -> ... }`
  opens the file, runs the block with a sealed `scoped &File` receiver, and disposes the handle when
  the block exits. `readAll()` reads the remaining bytes as UTF-8, and `bytes()`/`text()` publish
  receiver-tied views of the underlying readers. `zeron.fs.Path` imports `java.io.File` under an
  alias because the new class owns the simple name.
- Adopted scopedness in the text layer and in HTTP responses. `TextReader.readAll` and
  `TextWriter.write`/`flush` are `scoped mut`, `TextReader.source()` publishes a receiver-tied
  `&Reader`, and `HttpResponse.body` became `scoped fn body(): scoped &Reader`. These declarations
  are API-index changes, so the release that ships them bumps `STANDARD_LIBRARY_API_VERSION` once
  for the cycle.

### Language server

- Hover, completion, signature help, and definition now work inside bundled standard-library
  sources opened in a read-only preview after go-to-definition. The workspace scans bundled sources
  into its snapshot, indexes their compilation units for requests that target a bundled document,
  and accepts the preview in the open-document set while ignoring edits to it. This works in both
  `stdlib = "source"` and `stdlib = "compiled"` modes; in compiled mode the parsed bundled sources
  back previews without joining the compilation, and a project hover on an effect names its bundled
  declaration instead of showing only a definition link.
- Hover renders the `scoped` modifier on class methods, contract requirements and defaults, and
  extension methods, and on scoped parameters, scoped results, and `this` inside a scoped method.
- Hover no longer repeats itself: an external function shows its declared signature instead of a
  parameterless variant, the Java binding line, and the declaration; repeated lines collapse; a
  `type: ...` line is dropped when a field, value, or parameter line already states the type; and an
  unconstrained `type parameter T` note is omitted.

### Tooling

- `zeron build`, `zeron run`, and `zeron test` accept `--diagnostics json`, which writes the
  version-1 diagnostics document to standard error and suppresses human-formatted diagnostics. The
  document is emitted on every normal completion, including with an empty array. Test runs now print
  each executed test's wall-clock duration in the human output, and `zeron test --report <path>|-`
  writes the version-1 JSON test report, replacing the destination atomically. The bundled standard
  library gains the internal `com.maruseron.zeron.runtime.test.TestRecordWriter` binding used by the
  generated runner, so the standard-library API version advances to 24.
- `zeron dump` renders documentation beneath the declaration it documents, including class,
  contract, sum, and product members and namespace headers, and no longer emits runs of blank lines
  between declarations. `zeron dump [--compact]` and `zeron dump --stdlib [--compact] [package]`
  accept a compact mode that omits JVM owner and initialization owner details while keeping
  signatures, members, and documentation.

## [0.9.0] - 2026, 25 NOV

### Standard library

- Added the ZEP-0152–ZEP-0157 library modules. `zeron.random` provides seeded xoshiro256**
  generation, bounded values, `pick`, and `shuffle`; `zeron.math.Statistics` provides population and
  sample descriptive statistics; `zeron.collections` adds `PriorityQueue`, `SortedSet`, `SortedMap`,
  and receiver-lambda builders; `zeron.buffer` adds byte buffers and readers, endianness, LEB128
  varints, bit helpers, and checked hex/Base64 codecs; and `zeron.text` adds `Formatter` and a
  compiled `Regex` wrapper with typed errors, groups, iteration, and replacement. Ordered maps and
  sets currently use sorted parallel arrays, so insertion and removal are `O(n)` rather than the
  proposed red–black-tree cost.
- Added the ZEP-0066 TOML parser and ZEP-0067 XML parser. `zeron.parsers.toml` exposes ordered
  tables and a typed value/diagnostic model over `tomlj`; `zeron.parsers.xml` exposes namespaced
  elements, attributes, direct text, and children with DOCTYPE and external-resource access
  disabled.
- Added the ZEP-0171 concurrency surface. `ConcurrentScope` is fail-fast by default, `openManual`
  and `openManualWith` preserve caller-coordinated failure handling, `dispose` is effect-free, and
  `concurrent`/`concurrentWith` run a read-only receiver body with the blocking `Await` handler and
  cancel-and-join leftovers on exit. Task cancellation causes and failure observation are tracked,
  siblings are cancelled by the first genuine failure, and an unobserved failure is reported at
  close.
- Added the `Filterable` contract and its standard implementations. `zeron.control.Filterable`
  provides the `mapFilter` primitive plus derived `filter` and `compact`; `Option` and `Stream`
  supply default witnesses, with `Stream.mapFilter` filtering lazily and preserving element order.
  `Result<_, E>` deliberately has no default witness.
- Extended `zeron.test` with `@CompileFailure` and the `assertContains`, `assertNotContains`,
  `assertStartsWith`, `assertEndsWith`, `assertGreaterThan`, and `assertLessThan` helpers.
  `STANDARD_LIBRARY_API_VERSION` is now 23 for this `0.9.0` cycle's public library additions.
- Migrated the standard library's Java runtime tests to the Zeron suite in `stdlib-tests/`. Its
  `stdlib-runtime` target compiles the bundled sources with `stdlib = "source"` and runs 147 tests
  plus three `@CompileFailure` fixtures covering `Option`, `Result`, `Cell`, strings, math and
  statistics, collections and builders, streams, for-expressions, buffers, randomness, text
  formatting and regular expressions, generators, and ranges. The parity map in
  `documents/developer_guides/stdlib-suite-parity.md` records every removed Java test and the
  assertions that deliberately stay Java, and `scripts/release.ps1` runs the suite with the packaged
  launcher.
- `Formatter.format` now reports `MissingArgument(index)` for a sequential `{}` field that has no
  argument left, matching its documented error model. An explicit index beyond the argument array
  still reports `IndexOutOfRange(index)`.
- Removed the `MonadPlus` contract. It bundled `Alternative` and `Monad` without operations of its
  own; because Zeron has no structural contract checking, generic code obtained nothing from the
  name over an intersection bound. Use `Alternative<M> + Monad<M>` directly.
- Implemented the ZEP-0169 compile-failure runner. A test target may configure
  `compile-failure-roots`; those fixtures are excluded from the suite compilation, and each
  `@CompileFailure(fixture, code, message)` is compiled on its own in process after the generated
  runner finishes, matching the reported diagnostics and cleaning up its output directory. A fixture
  that compiles, is missing, or fails internally is reported as a failed test. `zeron test` gained
  `--filter`, `--list`, and `--fail-fast`; the generated runner now prints a failed assertion's
  message and the summary reports a distinct error count. A JSON report, per-test timing, and JSON
  diagnostics remain pending under ZEP-0175.

### Compiler and language work

- Added the ZEP-0174 `if (condition);` guard clause to `do` blocks. A guard filters the preceding
  generator through witness-dispatched `Filterable.filter` before that bind's `map`/`flatMap`, so a
  false guard skips the rest of the path — including later binds, locals, and the `yield`
  expression — and `Stream` guards stay lazy. A guarded block requires `Filterable<F>` in addition
  to `Monad<F>`. Guards must follow a bind and precede the bind group's plain `let` locals; guards
  before the first bind and in bind-free `do<C<_>>` blocks are rejected, and the condition must be
  an effect-free `Boolean`. Higher-kinded bounds now keep one parameter descriptor whose bounds are
  published after parsing, so chained bound-dispatched calls such as `S<_>: Monad<S> + Filterable<S>`
  resolve against a constrained parameter. Editor surfaces also recognize `responds`: the terminal
  highlighter and TextMate grammar color it only in an effect response clause, the language server
  offers it as a keyword completion, and an effect's hover detail shows its declared response type.
- Added the ZEP-0119 pull-generator surface and cleanup rules. `zeron.collections` gains
  `Generator<T>` (an `Iterator<T>` with `cancel` and `isDone`), a replayable `GeneratorSource<T>`,
  and `generator<T>(body)`. A body suspends at each `perform Yield<T>(...)` and resumes on the next
  pull; `cancel` stops it with explicit `DisposeFailure`, while `close` is the quiet path. Open
  generic effect applications are accepted in function types, so `body` is a typed
  `() -> Unit performs Yield<T>, DisposeFailure` value and the direct `generator<Int> { ... }`
  trailing-lambda form infers `T`. The body's cleanup effect is delivered through `cancel()` or
  logged by `close()`, leaving `next()` effect-free. `Iterator<T>` gains an idempotent
  `close` default, and `for` plus the `Stream` adapters now close the cursor they own on exhaustion,
  `break`, `return`, and exceptional exit. `Cont` gains source-level `isDone` and `cancel`; `GeneratorSupport` drives the provider session
  without the level-2 frame. `DisposeGuard` rejects `Await` performs and new continuations during
  `dispose`, and a `dispose` implementation cannot declare `Await` or install a continuation-capturing
  handler. `STANDARD_LIBRARY_API_VERSION` is now 22.
- Completed the remaining ZEP-0119 runtime work. A level-3 handler case whose body is exactly
  `k.resume(value)`, or a block whose yielded value is that call, now lowers to a tail-resume
  transfer: the case frame is discarded and `Level3Support` drives the body and later cases from one
  loop, so a user-written handler keeps a bounded stack across suspensions. Each `handle` also owns
  a generation token that invalidates every `Cont` it created when the handle exits, and task
  cancellation now reaches a suspended continuation through `CancellationSupport`: `Task.cancel` and
  scope cancellation set a private token, the continuation unwinds its `using` cleanup in LIFO order,
  and `Task.value()` raises a `CancellationException` with cleanup failures suppressed. A task
  cancelled before its body starts does not run it.
- Added the ZEP-0119 suspension-boundary runtime check. `zeron.runtime.SuspensionGuard` records a
  thread-local host-region depth; a level-3 or generator frame snapshots that depth when installed,
  and suspension is rejected with `BoundaryException` when host regions were entered afterwards. The
  compiler marks a Java call that hands a Zeron callback to host code with `enter`/`exit` in a
  `try`/`finally`, covering synchronous Java, JNI, and native callbacks, while a handler installed
  inside the callback still suspends. `DisposeGuard` remains the stricter cleanup marker.
- Added `ZR3019`, a warning on a direct `Task.value()` join whose task effect row is concretely empty.
  The join bypasses `Await`, so an enclosing handler cannot apply its waiting policy; `await(task)`
  is the async-facing spelling. Tasks with a non-empty row keep re-raising their effects from
  `value()` and are not reported.
- Completed ZEP-0166 open generic effect applications. Effect applications such as `Yield<T>` now
  infer their arguments structurally from lambdas and function values, including nested forms like
  `Failure<Array<T>>`, and nested applied effects keep their identity through substitution. The
  existing API-index type-parameter reference encoding preserves the open application across
  separate compilation, so no schema bump was required. `generator` uses this path for its typed
  body, and a separately compiled client can infer `T` from the same exported signature.
- Enforced the immutable-capture rule for explicitly typed lambdas. A lambda passed to a typed
  function parameter now rejects reassignable local captures just like an inferred lambda, closing
  a path that previously skipped capture validation. Mutable object references remain the supported
  way to share state.
- Fixed `continue` inside a `for` loop over an intrinsic array. The array-loop emitter now records
  the iterator depth expected by break/continue cleanup, so such loops compile instead of failing
  with a missing-loop-state error.
- Added the ZEP-0119 continuation-provider gate. `zeron.runtime.ContinuationProvider` is a
  backend-neutral boundary; the Loom implementation lives in the isolated `src/continuation/java`
  source set and is compiled with the internal `jdk.internal.vm` export. `-Dzeron.continuation.backend`
  accepts `auto`, `a`, or `b`: `auto` uses A when the export is present and otherwise reaches the
  placeholder owned by ZEP-0172, while explicit A fails with a launcher hint. The distribution
  launchers and `zeron run`'s generated-program process pass the export; plain `java -jar` must
  carry it for A. The portable compiler-managed backend is now a separate unscheduled proposal
  (ZEP-0172), not a fallback in ZEP-0119.
  `zeron.runtime.Cont<R, T>` adds the one-shot lifecycle wrapper with owner confinement, terminal
  states, idempotent cancellation, and stack-trace delegation. `zeron.runtime.Level3Support` adds the
  perform-to-`Cont` runtime bridge: a perform suspends the A session, the owner constructs the `Cont`
  for the handler, and later suspensions re-enter the same handler. The compiler now lowers a
  general resuming `handle` case to that frame: `k` is a `zeron.runtime.Cont<Response, T>`, a case
  may do work around `k.resume`, and the resume drives the protected body and returns its result.
  Exact-tail cases keep the level-2 lowering and do not capture continuations. Storing a
  continuation and resuming it through its inferred type works. The cancellation token, the
  runtime `dispose` marker, and the generator surface are now implemented as described above.
- Corrected newtype subtyping. A newtype is now covariant with its carrier in read positions, so
  `table == "users"`, passing a `UserId` where an `Int` is expected, returning it as the carrier,
  and string-concatenating it are all valid without an accessor. The write direction stays nominal:
  a carrier value is still rejected where the newtype is expected, and construction goes through
  `.new` or the validating `tryNew`. The synthetic `.value` accessor is gone, including for
  function-shaped newtypes, which are now invoked directly through their carrier
  (`Doubler.new(f)(21)` and `formatter(record)`). The now-redundant `HttpMethod.value` and
  `HttpUri.value` standard-library accessors are removed, so callers pass those newtypes directly
  where a `String` is expected. This is a source-level correction of the direct-carrier
  representation from ZEP-0070; the runtime representation is unchanged.
- Unqualified sum case construction is now limited to the arms of a match over a concrete sum.
  Patterns, guards, and the constructed values on the right side of an arm may omit the sum
  qualifier, while `Some(42)`, `None()`, and similar constructions anywhere else require the
  qualified form such as `Option.Some(42)`. This narrows the context-resolved spelling accepted by
  ZEP-0128 and keeps unqualified case names from acting as package-level values.
- Implemented ZEP-0118 response-typed effects and tail-resumptive handlers. An effect may declare
  `responds R`; `perform` then has type `R`, and an inline `handle` case may bind a resume token
  with `case Ask<Int>, k -> k.resume(8);`. The handler answer returns directly to the perform site
  through
  a synchronous thread-local handler frame with no continuation capture, while effects without a
  response and cases without a token keep the existing abortive behavior. The standard library
  gains `Ask<T>`, `Yield<T>`, and `Log`; compiled-library API metadata stores response types under
  schema 17 and reads older indexes as abortive, and `STANDARD_LIBRARY_API_VERSION` is now 20.
  Stored or captured resume tokens, non-tail resumption, resuming cases in named or first-class
  handler values, and generic or row-variable responding performs are rejected or remain
  unsupported; general continuations are ZEP-0119.
- Implemented ZEP-0147 by replacing `raise` and `raises` with `perform` and `performs`. Effect
  operations are now written `perform Effect.new(...)`, and callable signatures, function types,
  handler types, and contracts use `performs`. There are no aliases: old spellings produce
  targeted migration diagnostics, while a member named `raise` such as `IoFailure.raise(...)`
  remains an ordinary constructor call. Runtime carriers, effect identity, and library-index
  metadata are unchanged.
- Implemented ZEP-0123 admissibility clauses and leading reification. Ordinary contract bounds
  remain after `:`, while admissibility markers move to `admits`: `T: Render admits nullable`,
  `T admits mutable`, and `E admits effect...`. Anonymous existentials accept the same split,
  including `Box<reified _: Render admits nullable>` and marker-only `Box<: admits nullable>`.
  `reified` is now a leading capability (`reified T`), and legacy marker spellings such as
  `T: mut` or `T: nullable` produce migration diagnostics. Response constraints remain the
  `Responds<R>` bound, and effect markers do not take response type arguments.
- Renamed the structured-concurrency entry point from `zeron.concurrent.Scope` to
  `zeron.concurrent.ConcurrentScope`. `Scope` was overloaded with lexical scopes and `using`
  blocks; the noun ending in `Scope` reads as the concurrency type in context, while the
  `using (let scope = ConcurrentScope.open())` declaration keeps the local short. `Task`, `spawn`,
  cancellation, and the runtime support classes are otherwise unchanged.
- Implemented ZEP-0112 structured concurrency on virtual threads. `zeron.concurrent.ConcurrentScope` opens a
  `using`-scoped lifetime over virtual threads (or an injected `ExecutorService`), starts
  `Task<T, E>` handles, and joins or cancels them on close; `Task.value()` blocks and re-raises the
  task body's captured effects at the join point, so the caller's `performs` row covers them.
  Cancellation interrupts running tasks before the closing join, deadlines request cancellation,
  and `using` cleanup inside a task keeps the normal primary-effect/suppressed-failure precedence.
  The compiler now preserves substituted effects on generic member calls and records effects for
  member calls resolved as arguments. This is a standard-library and runtime addition: no
  suspension syntax, task monad, compiler transform, or runtime ABI change.
- Implemented ZEP-0165 by unifying the async surface on `Task`. `zeron.concurrent.Future` and
  `FutureImpl` are removed; `spawn(scope, body)` now returns `&Task<T, {E}>`, and `await(task)`
  accepts a `Task<T, E>` and reads it through `Task.value()`. The handle keeps `value()`,
  `isDone()`, `isCancelled()`, and `mut cancel()`, and a scope still owns every task it starts.
  Source needs no `async`/`await` keyword, suspend modifier, wrapper return type, or second handle
  type.
- Implemented ZEP-0164's interceptable await policy. `zeron.concurrent.Await` is a non-generic
  effect that responds `Unit` and carries a `Completion`; `await(task)` performs `Await`, then
  returns `task.value()`, so the value comes from the typed handle rather than an effect response.
  `blocking(body)` installs the default waiting handler for explicit boundaries, and the generated
  program entry installs the same host-side frame so `main` can await without declaring `Await`.
  Because the effect no longer returns the value, there is no erased join and no unchecked recovery
  cast. Outside the entry point, a function that awaits must declare `Await` in its `performs` row
  or handle it; task-body awaits are not resumable in this slice. The entry launch is covered in a
  child process, and the `Task`/`spawn`/`await` surface round-trips through the API index.
  `STANDARD_LIBRARY_API_VERSION` is 22 for this unreleased cycle.
- Fixed syntax highlighting after the `perform`/`performs` and `admits`/leading-`reified` syntax
  changes. The TextMate grammar recognizes the new keywords, data-class `performs` headers, and
  admissibility markers; the ANSI highlighter applies the same contextual rules.
- Stopped reporting `ZR3017` shadowing warnings for compiler-generated anonymous-object capture
  bindings. Resolving an object expression no longer makes captured locals such as `l` and `r` in
  the standard library look like user-authored shadowing.

### Standard library

- Completed the standard-library style pass. `Json` value operations now live in the `Json`
  namespace (`Json.parse`, `Json.stringify`, `Json.build`, `Json.model`, `Json.emptyArray`,
  `Json.emptyObject`), constructors that adapt an existing value use `from`
  (`HttpClient.fromConfig`, `TextWriter.fromWriter`, `TextReader.fromReader`, `HashSet.fromMap`,
  `HashMap.fromOperations`, `HashTable.fromOperations`, `StringJoiner.fromConfig`,
  `Logger.fromClock`), and `String.at` is the canonical character accessor with `charAt` retained
  as a compatibility bridge. `Ordering` cases are now `Less`, `Equal`, and `Greater`. `AnyField`
  is a product, and `Field` and `Vector2` are data classes. `Option` gains `flatMap`, and
  `Array.fold` is canonical with `foldLeft` as the `Foldable` bridge. The concurrent-scope source
  file follows the `snake_case` convention. `STANDARD_LIBRARY_API_VERSION` stays 22 because this
  remained part of the same 0.9.0 API cycle.

## [0.8.0] - 2026, 20 NOV

### Compiler and language work

- Added value-producing block expressions from ZEP-0146. A brace block in expression position ends
  with one final `yield` and produces that value, so `let total = { let subtotal = a + b; yield
  subtotal * 2; };` works without a helper function. A block in statement position keeps its `Unit`
  meaning, so `if` branches, loop bodies, `using` bodies, and function bodies do not change. The
  emitter writes the statements and the value inline with no closure or runtime ABI, the parser
  rejects a missing or non-final `yield`, and the formatter indents the form.
- Added spread arguments for variadic parameters from ZEP-0151. `f(...values)` forwards an existing
  `Array<E>` to the variadic parameter without repacking it, or expands any other `Iterable<E>`
  through the existing iteration protocol into the packed array. A call allows one spread, as its
  final argument, its element type participates in generic inference, and a nullable operand is
  rejected. The feature adds no runtime representation or API-index field.
- Fixed the formatter dropping the space before an array literal, which turned `let values = [1];`
  into `let values =[1];` and joined a literal to the preceding comma.
- Contract methods that declare no receiver can be called on a constructor name when its witness
  is active, so `Option.pure(5)` and `Result<Int, String>.pure(5)` dispatch through the
  `Applicative` implementation's `pure` with no receiver. A `do` block with no `let name <-` bind
  now lifts unit with that `pure` and maps its remaining clauses over the result, so
  `do<Option<_>> { let base = 4; yield base * 2; }` is valid; the declared constructor fixes any
  argument the witness leaves open, such as `E` in `do<Result<_, String>>`.
- `do` blocks now accept plain `let` bindings before the first bind clause. The leading bindings
  are lowered into a lambda that encloses the monadic chain, so they run before the first step and
  constructor inference still comes from the first `<-` bind. The option/result guide documents the
  form.
- Class `static fn` declarations are now emitted, and `static fn`s and named constructors satisfy
  contract methods that the contract does not mark `static`, including through type-class evidence
  and type-level calls such as `T.create(...)`.
- Contract-conformance and array-slot mutation diagnostics now point at the class contract clause
  and the assignment operator instead of a synthetic identifier at the start of the file.
- Fixed a generic call followed by a trailing lambda. `invokeWith<Int> { 42 }` now parses as a
  call with explicit type arguments plus a trailing lambda; previously the block was parsed as a
  value block and reported `ZR1101`, which blocked `buildList<Int> { add(1); }`-style builders.
- Implemented ZEP-0136 witness bundles and coherent prerequisite evidence. `witness bundle`
  declarations group members for one target, named bundles are selection-only, `default witness
  bundle` members are ambient canonical evidence, and selecting a bundle shadows an ambient default
  for the same applied contract and target as a unit. Bundle members are registered through the
  existing witness machinery, so owner-directed dispatch and the hidden-evidence ABI are unchanged.
- Implemented ZEP-0137 explicit witness selection. `using witness (Provider, ...) { ... }` activates
  named bundles or standalone witnesses lexically, and a direct call may carry a single-invocation
  `with witness (Provider, ...)` clause. Selected evidence forwards through generic calls and lambda
  captures, and the block restores the previous selection on exit.
- Implemented ZEP-0063 standard-library testing APIs. `zeron.test` provides `@Test`, `@Ignore`, the
  `TestFailure` effect, and the assertion functions; `zeron test` discovers annotated top-level
  tests in project test roots, generates a deterministic runner, and reports failures and skips
  with a status exit. The manifest gains `[project].test-roots` and `[targets.<name>].kind`.
- String literals now support escape sequences. The scanner decodes `\\`, `\"`, `\'`, `\n`, `\r`,
  `\t`, and braced scalar escapes such as `\u{1F600}` before the value reaches the program, so
  strings can contain newlines, tabs, quotes, backslashes, and arbitrary Unicode scalars. Character
  literals share the same escape set and now also accept `\"`. Strings may still span lines, and a
  backslash immediately before a line break continues the string on the next source line without
  adding a line break to the value. An invalid escape reports the new `ZR1007` diagnostic, and the
  grammar reference and strings guide document the sequences.
- Implemented ZEP-0050 Java host-access trust boundary. Direct Java invocations, constructors, and
  field accesses now require an explicit `unsafe` expression; curated `external class` and
  `external fn` facades remain trusted and unchanged. Under `unsafe`, checked Java exceptions may
  escape without a mapping and add no raised effect, while Zeron effects raised inside the operand
  still escape normally. Public `static final` fields with a class-file `ConstantValue` are exempt.
  The scanner, parser, formatter, ANSI highlighter, TextMate grammar, language-server keyword
  completion, guides, and compiler diagnostics were updated, and direct JDK calls in the standard
  library migrated to `unsafe`.
- Implemented ZEP-0148 Java SAM conversion. An effect-free Zeron lambda or top-level function
  reference now implements an explicitly written Java functional interface at direct Java calls,
  curated facades, and Zeron function parameters, including compiled-library signatures. The
  resolver discovers the single abstract method from class-file metadata, including inherited and
  classpath interfaces, substitutes the interface's type arguments, and defers callback arguments
  during Java overload selection. Lowering reuses `LambdaMetafactory` with the Java interface as
  the call-site type, so no runtime class, generated interface, or API-index field is added.
  Converted callbacks must have an empty `raises` row, and Java nullability, callback lifetime, and
  thread-safety limitations are documented in the Java interoperability guide.
- Implemented ZEP-0132 nullable safe-cast correction. `as?` now always produces a nullable result,
  and a nullable target such as `value as? T?` is normalized to `T?` before runtime-test validation
  and emission. The runtime test uses the non-null base `T`, a null or mismatched source yields
  null, and member access still requires a null check or safe navigation.
- Implemented ZEP-0134 invocation of function-valued expressions. An argument list may follow any
  non-null function-valued expression, so curried calls, call results, groupings, conditionals,
  indexed values, function-valued properties, and trailing-lambda results can be invoked directly.
  The callee is evaluated once before its arguments, generic and rank-2 values reuse the existing
  evidence and reified-slot lowering, and effects from the callee expression and invocation are
  both tracked. Named, member, constructor, and generic calls keep their existing paths, and no
  runtime or API-index ABI changed.
- Implemented ZEP-0150 safe invocation of nullable function values. `couldBeNull?.()` evaluates the
  callee once, skips argument evaluation and produces `null` when it is null, and otherwise invokes
  the function value with the existing shape-interface lowering. The result is nullable, generic and
  rank-2 values reuse their normal instantiation, receiver functions remain receiver-call syntax,
  and no runtime or API-index ABI changed.
- Implemented ZEP-0131 chained flow refinement and implicit receiver access. `is` and `matches`
  facts transfer through composed `and`, `or`, and `not` conditions; `matches` payload bindings are
  available in later operands and the successful branch, with OR alternatives checked for
  compatible binding sets. Refinement now covers stable read-only member paths rooted at locals,
  parameters, or `this`, including final fields, stored read-only properties, and sum payloads,
  while mutable members, array slots, call results, and custom getters stay unrefined. Unqualified
  field and property reads resolve to the implicit `this` receiver as a fallback after lexical and
  top-level lookup, including in contract defaults; implicit writes remain rejected. The language
  server now completes and hovers implicit receiver members and chained `matches` payload bindings,
  including bindings before their first use.
- Receiver lambdas now accept unqualified writes to the receiver's public `mut` properties when
the receiver is mutable. `value = 42` resolves as `this.value = 42`; read-only receivers and
non-`mut` properties continue to use the normal access diagnostics.
- Closed four implementation gaps around existing features. `do` blocks accept a final
  monad-valued expression in place of `yield`, avoiding nested monadic results. Entry-point
  selection uses the resolved return type, so `fn main() = println("...")` infers `Unit` and its
  host-boundary effects without an explicit annotation. Handler results unify with the protected
  result through their common assignable parent, allowing a non-null arm to handle a nullable
  computation. Synthetic witness helpers for newtype targets now resolve representation context,
  emit carrier descriptors, and omit nonexistent newtype names from generic signatures.
- Implemented ZEP-0129 unary products versus arbitrary-valued newtypes. Products remain at two or
  more components, while single-value shapes use ZEP-0070 direct-representation newtypes. Carrier
  resolution now recurses through function types and generic applications, extension declarations
  resolve `this` and newtype-typed parameters to their carriers, and generic function-carrier
  returns adapt between erased function shapes. Function-shaped newtypes and their generic
  extensions also work across separate compilation.
- Implemented ZEP-0128 sum-type parameter bounds and case-local type parameters. Sum parameters
  accept contract and marker bounds, cases may declare marker-bounded existential parameters such
  as `Bind<B>`, construction infers or accepts complete explicit case-local arguments, and matching
  opens them through branch-local `let` binders. Unqualified case construction and patterns resolve
  through the expected sum or a unique visible case name while ordinary values continue to shadow
  case names. Public library metadata now records case-local parameters and sum bounds, advancing
  the API index schema to `16`; the standard-library API version is unchanged.
- Extended the ZEP-0128 bound rules to product type parameters, with checking performed on the
  generated product class. `deriving` now resolves qualified contract names and import aliases
  through the same import table as other type references. Generic-arity and unary-product
  diagnostics now describe the actual problem, and the grammar and guides document effect headers,
  deriving names, product bounds, and the nullary-sum alias trap.
- Implemented ZEP-0098 annotation targets for native products and sums. `PRODUCT`,
  `PRODUCT_COMPONENT`, `SUM`, `SUM_CASE`, and `NEWTYPE` applications parse and validate through the
  existing annotation rules, remain metadata-only, and survive the library index for public
  declarations. Annotation consumption remains separate.
- Implemented ZEP-0113 declaration-site covariance for sums and products. Generic `type`
  declarations accept checked `out` parameters over read-only payloads and components, reject
  unsafe references, arrays, mutable positions, effects, and invariant derived contracts, and
  reject use-site projections over ADT applications. `Option`, `Result`, and `Pair` are now
  covariant; generated class names, JVM descriptors, equality, and hashing are unchanged.
- Implemented ZEP-0070 generic and nominal newtype representations. Newtypes may bind type
  parameters and use any statically known representation, including classes, products, sums,
  function types, and Java external classes. Newtypes now lower directly to their carrier: the
  wrapper class, backing field, and `.value` accessor are gone, and `this` plus newtype-typed
  parameters are the representation inside newtype-owned extensions, witnesses, and namespace
  bodies. Runtime type tests and casts targeting a newtype are rejected. Newtype library metadata
  records type parameters and representation types, advancing the API index schema to `15` and the
  standard-library API to `17`.
- Added ZEP-0127 data-class positional patterns. A data class can be destructured at the match root
  and in nested positions using its canonical components in declaration order; auxiliary and computed
  properties are excluded. Generic patterns accept a complete applied type or infer it from the
  scrutinee. Canonical components are readable by any declaration that can name the data class even
  when the class itself is not `public`, and refutable applied cases with the same identity no
  longer make later cases unreachable.
- Added `ZR3018`, a warning for public functions and public methods on public classes that return
  `T?`, with guidance to return `Option<T>` or `Result<T, _>` instead; package-private classes and
  private methods remain quiet. Class-body method and implementation-block analysis now participates in
  nullability, mutable-projection, and unused-function warnings, so a free function referenced from
  a class body counts as used and mutable-reference arguments forwarded to other functions count as
  mutable uses. Parameters of contract-implemented methods no longer receive the unnecessary
  mutable-projection warning, and iterability now follows transitive contract requirements.
- Named constructors may satisfy a static contract requirement when their parameters match and
  their `&T` return is compatible with a readonly `T` or mutable `&T` requirement. Named-constructor
  evidence is selected before contract-interface projection, so a conforming class supplies its own
  static implementation instead of an unusable interface handle.
- Added ZEP-0126 compiler-owned `Main<A>` entry values. A top-level `main` may return `Unit`, `Int`,
  `Result<Unit, E>`, or another type with one applicable `Main<A>` witness; the generated launcher
  evaluates `main` and then calls `Main<A>.run`. `Main<Int>` treats `0` as normal completion and
  exits otherwise, while `Result` failures print through the new `System.err` binding and exit with
  status `1`. Missing or ambiguous entry evidence is diagnosed at `main`.
- `zeron.io.print`, `println`, `readln`, and `prompt` are now ordinary effectful functions that
  raise `IoFailure`; the `IO` action monad and its `Main<IO<Unit>>` witness were removed. The
  standard `zeron.control` contracts no longer admit mutable-reference operation arguments; the
  `Option`, `Result`, `Stream`, `List`, and array instances use unbounded operation parameters, while
  those types keep their own admissibility rules. Advanced the
  standard-library API version to `15`.
- Added ZEP-0124 and ZEP-0125 nominal static contract implementation and optional higher-kinded
  implementation blocks. A class's `is` conformance now satisfies static requirements through public
  class `static fn` declarations or `static fn` entries in a first-order `implementation` block;
  explicit entries win, defaults fill the remainder, and a witness cannot replace a nominally
  conforming class. HKT conformances no longer require an implementation block: omitting it matches
  public instance methods for receiver operations and public class static functions for receiverless
  operations, while explicit blocks remain authoritative. Both paths share one deterministic
  signature matcher and need no API-index schema change.
- Added ZEP-0135 witness provision and owner-directed dispatch. A witness now provides only the
  contract it declares; each prerequisite in a `requires` chain resolves to its own canonical
  provider, preferring `default` evidence and otherwise a unique named provider. Operations dispatch
  through the contract that declares them, so `map` comes from `Functor`, `pure` and `ap` from
  `Applicative`, and `flatMap` from `Monad`, even when several sibling witnesses share those
  ancestors. Child witnesses may no longer redeclare inherited operations; the compiler rejects
  them with a strict diagnostic and no migration window. Split the `Option`, `Result`, `Stream`, and
  numeric standard-library witness chains and class implementation blocks one contract at a time,
  and advanced the standard-library API version to `16`.
- Fixed code generation for function-shaped newtypes. A newtype's `value` member is its
  representation, so a call such as `formatter.value(record)` now invokes the carrier directly
  instead of emitting a call to a synthetic newtype class that is never generated. Non-generic
  function newtypes such as `zeron.log.LogFormatter` compile and run without a missing-class error.

### Tooling and project configuration

- Added `textDocument/signatureHelp` to the language server, including parameter labels and the
  active argument, and advertise `(` and `,` as trigger characters. Hovering the closing parenthesis
  of a function-valued expression invocation now shows its function type, and both hover and
  signature help cover safe invocation.
- Fixed TextMate highlighting so a character literal containing a double quote (`'"'`) no longer
  starts a double-quoted string, and escaped quotes inside strings no longer end them early.
- Added ZEP-0117 declarative project targets and generated CLI/manifest references. `zeron.toml`
  accepts `[build].deny-warnings`, `[targets.<name>]` entries with optional `entry`, `output`, and
  `deny-warnings`, and `[project].default-target`. `zeron build [<target>]` and `zeron run
  [<target>]` select a target, resolve manifest policy and command-line overrides, and launch from
  the target's output directory while retaining one project-wide source and dependency universe.
  Command, option, and manifest-schema metadata now drive `zeron help` and the generated
  `guide/39-command-reference.md` and `guide/40-manifest-reference.md` chapters; a test fails when
  the checked-in pages are stale. No language, runtime, standard-library, or API-index compatibility
  changes are expected.

### Standard library

- Added `String.splitWhitespace()`, which splits on runs of Unicode whitespace, ignores leading and
  trailing whitespace, and returns `Stream<String>`.
- Added default `Sortable` and `InPlaceSortable` witnesses. `ArrayList` and `LinkedList` support
  both a sorted copy (`sorted`, `sortedBy(compare)`) and in-place sorting (`sort`,
  `sortBy(compare)`), while the persistent `ConsList` supports the sorted copy only. The shared
  implementation is an unstable heapsort with `O(1)` extra space over an `ArrayList` buffer.
- Added `Stream.sortedBy(compare)`, a stateful intermediate operation that buffers each traversal,
  sorts it, and yields the elements in order.
- Added `Path.list()` and `Path.walk()`. `list` returns a directory's immediate children and
  `walk` returns the starting path plus every descendant; both return `Array<Path>` and raise
  `IoFailure` when the filesystem cannot be read.
- Implemented ZEP-0130 standard-library-owned intrinsic declarations and its `String` inventory.
  Intrinsic types keep compiler-owned identity, while `zeron.lang.string` now owns the public
  operations: `split` (literal text, including a one-character separator), `splitRegex` returning
  `Result<Stream<String>, RegexError>`, `lines`, `charAt`/`at`, locale-independent `toLowerCase`
  and `toUpperCase`, `trim`/`trimStart`/`trimEnd`, `isBlank`, literal `replace`, and `toInt`/
  `toFloat`. Multi-value results are `Stream<String>` so they compose with the existing stream
  operations. `StringJoiner` is the reusable joining collector and `String.join` delegates to it.
  `zeron.collections.Collector<T, R>` now names the value-level collector capability, with `add` and
  `finish`; `Stream.collect` builds a collector from an initial accumulator, a step, and a
  conversion, `Stream.collectWith` drives an already-built collector, and `Collector.of` supplies
  the canonical `CollectorImpl` for ad-hoc strategies. The `Collector` namespace also provides
  concrete collectors: `toArrayList`, `toLinkedList`, `toConsList`, `toHashMap`, `toHashSet`, and
  the `Numeric<T>`-generic `summing`. The higher-kinded collection-construction
  capability keeps its members under the clearer name `CollectionBuilder<C<_>>`. The platform
  primitives live in `zeron.runtime.StringUnicode`, no intrinsic ID was added, and the
  standard-library API version advanced to `18`.
- Added the `zeron.log` logging API. `Level` supplies severity ordering and display text,
  `Record` carries a monotonic time, level, logger name, message, structured `Value` fields, and an
  optional cause, and `LogSink` exposes filtering plus a flush hook. `LogSink.console` and the
  `LogSink.minLevel` extension return mutable sinks so filters can be layered, while `Logger` adds
  named children, copied context maps, `isEnabled`, and `flush`. `LogFormatter.plain` renders the
  level, logger, message, and structured fields with escaping for nested lists and text. Sinks,
  formatters, and loggers are supplied explicitly, so tests can record or replace output.
- Added `zeron.time.Clock` for injectable monotonic time. `Clock.system()` samples the same
  monotonic source as `Instant.now()`, and `Clock.fixed(instant)` always reports the supplied
  instant for deterministic tests; `Logger.withClock` accepts either. Wall-clock timestamps remain
  outside `zeron.time` per ZEP-0011.

## [0.7.0] - 2026, 13 NOV

### Compiler and language work

- Added ZEP-0109 rank-2 polymorphism. Function types and lambdas accept a leading binder list
  (`<T: Bound, U> (T, U) -> R`), generic lambdas check bidirectionally against expected polymorphic
  types and infer their own binders from annotated parameters, and polymorphic function types
  compare up to alpha-renaming. Bare generic named function references eta-expand to a fully
  constraining polymorphic type, and each application instantiates the value's binders. Unbounded,
  non-reified values use the existing erased function shape; bounded and `reified` values use a
  distinct `FunctionShapeKey` with hidden evidence and descriptor slots supplied at each
  application. Effect-kinded binders and binder-dependent effect rows remain follow-up work. The
  2026-11-13 benchmark records 3.63–3.81 ns/field for an `Int`-returning bounded callback and
  4.17–5.09 ns/field for the model-shaped `Unit` callback, both at 15.5 B/field, against 0.52–0.72
  ns/field direct; polymorphic callback signatures, including bounded and `reified` binders,
  survive the library API index and separate compilation.
- Added the first ZEP-0106 stored-existential slice. Fields, locals, array elements, collection
  elements, and nested type arguments accept `<: Bound>` and `reified` anonymous existentials,
  using the conditional `Exists1`–`Exists3`/`ExistsN` holder ABI when a descriptor or evidence
  must survive storage and keeping marker-only storage erased. Packing resolves descriptors and
  evidence, stored reads restore the hidden tokens, holders compare by payload identity, and
  API-index schema 14 records the stored binder and its slot metadata. `ArrayList` construction,
  mutation, reads, iteration, nested collections, and separately compiled collection fields retain
  per-element holders. An array-backed model-field prototype stores one evidence group per field;
  its 2026-11-13 cost pass records 24 B/field and sub-nanosecond traversal overhead, so the model
  API stays unchanged. The ZEP-0109 callback comparison is also recorded at 4.17–5.09 ns/field for
  the model-shaped callback, still slower than holder traversal, so no `Model` change is warranted.
- Added generic effect payloads with closed applied identity from ZEP-0005. `effect Failure<T>` may
  be declared and used as `Failure<Int>` in `raise`, `raises`, and handler cases; applications are
  invariant, fully written, and closed. Generic payloads carry one cached ZEP-0015 descriptor
  through canonical and named constructors, and handlers compare the erased payload class plus the
  exact descriptor before binding. `case Effect` still catches any application, while non-generic
  effects remain descriptor-free. Separately compiled libraries preserve applied identities through
  the existing schema-13 index. Generic propagation through type variables, effect-variable
  handlers, omitted handler arguments, wildcards, applied ancestry, and generic `external` effects
  remain deferred.
- Added runtime applied-type match patterns from ZEP-0122. A `match` over a descriptor-backed
  value now distinguishes closed class and product applications such as `Box<Int>` and
  `Box<String>` instead of stopping at the erased class test. Roots may be closed applications,
  reified type parameters, or reified anonymous existentials; non-reified parameters, `Any`, star
  views, projections, and wildcard targets are rejected. A statically identical target remains
  total without a descriptor test, a different closed target is rejected as statically impossible,
  and refutable applied roots require a wildcard or statically total fallback. Matching compares
  the shared ZEP-0015 descriptor before casting, binding, or destructuring, supports aliases and
  class/product component patterns, and keys coverage by the full applied identity. Sum-case and
  sealed-contract patterns keep their existing static semantics, and no descriptor field is added
  to ordinary classes.
- A `Codec<T, E>` bound is now satisfied by available `Encode<T, {E}>` and `Decode<T, {E}>`
  evidence when no dedicated `Codec` witness exists. This makes the built-in directional codecs
  for `Int`, `Boolean`, `String`, and `Float` usable through `Codec` directly, while the declared
  `Codec` contract still requires both capabilities.
- Added branch-scoped existential opening from ZEP-0105. A direct `if` or `while` condition may
  use `C<let T>`, and every argument of the applied class or contract target must be a binder.
  The true branch sees a fresh rigid `T` in local type annotations and generic calls; the tested
  binding is refined to the opened application, and a source type already known to be that
  application makes the pattern total so its false path is unreachable. Binders inherit bounds,
  contract evidence, reified descriptors, or a known concrete argument from the source type,
  while star views and raw `Any` tests invent no evidence.   Returning or assigning a type that
  mentions an opened binder outside the branch is rejected. Composed and `in` openings are
  diagnosed, mixed and nested forms are implemented by ZEP-0116, and the form adds no API-index or
  runtime ABI. Remaining opening, escape, result-position, and variance work is tracked in
  ZEP-0116.
- Extended branch-scoped existential opening with ZEP-0116. Opening patterns now accept mixed
  exact/open arguments such as `Pair<Int, let V>`, nested applications such as `Box<Box<let T>>`,
  and the `else if` and value-producing `if` placements. Exact arguments must be statically
  justified by the source application, binders are restricted to invariant positions, and a raw
  `Any` test cannot invent bounds or evidence. Returns, outer assignments, and raised-effect types
  that mention an escaping binder are rejected. Mixed and nested patterns reuse the descriptors
  already required by the pattern and add no runtime or API-index ABI; composed `and`/`or`
  openings, binder-declared bounds, `in` projections, result positions, escape approximation, and
  variance changes remain unsupported.
- Added named witnesses, default witnesses, and explicit witness imports from ZEP-0114. A witness
  may be declared as `witness Name<T>: Contract for Target`, with normal `public` visibility and a
  separate package-scoped name namespace; `delegating` combines with either named or anonymous
  form. `import witness pkg.Name;`, aliases, and `import witness pkg.*;` activate named public
  witnesses without importing types, functions, values, or extensions, while a plain `import pkg.*;`
  keeps activating every exported witness. A `default witness Contract for Target` is unnamed: its
  identity is the contract/target pair and the compiler derives its index key. It must be declared
  in the target type's file, or in the canonical package for an intrinsic target, takes its
  visibility from the target, and is activated by the target type's own scope (the current package,
  an explicit type import, or a package star import) rather than by a witness import or a fully
  qualified type name. Intrinsic defaults are always active. The
  same-package orphan rule is removed for every witness form; overlap and ambiguity checks are
  unchanged. Public named witnesses are exported under their source names; unnamed defaults use a
  generated reserved index key and the default marker, and package-local witnesses and defaults of
  non-public targets are omitted from the API index (schema 13). Anonymous witnesses remain source-compatible for the migration
  release and now emit the ZEP-0115 deprecation warning. Class-scoped `implementation` blocks are
  canonical evidence for their owner type: importing the type, explicitly or through a package
  star import, activates the block's HKT witness without requiring the whole package.
- Completed the ZEP-0114 migration: standard-library canonical defaults are unnamed `default`
  declarations beside their target types or in the canonical package for an intrinsic target.
  `Int`/`Long` now get default `Integral` evidence, and `Float` gets default `Floating` evidence.
  Array `Foldable` evidence remains the named public `ArrayFoldable` witness, imported explicitly,
  so intrinsic evidence is not universally active. A default witness for a public target must use
  a public contract, and the standard-library API version is now 13. Member
  discovery reports default and class-scoped implementation evidence as evidence attached to a type
  rather than as callable members.
- Added warning-severity compiler diagnostics from ZEP-0115. Warnings share the existing catalog,
  formatter, and source spans but do not block a build; `--deny-warnings` turns them into a failed
  invocation after the stage completes, and `--no-warnings` hides warning output without changing
  the exit status. The initial set reports unused local variables, imports,
  and private functions, unreachable statements, unnecessary mutable projections, `while (true)`
  loops, shadowed locals, and deprecated anonymous witness declarations. Compiler results expose
  warnings separately from errors, and the language server publishes them with warning severity.
- Receiver-based calls to HKT contract methods that declare an explicit `this` parameter now
  subtract the receiver from the call's arity and argument positions. `value.map(...)` and
  `value.flatMap(...)` resolve on a constructor parameter bounded by `Monad<F>` instead of
  reporting an argument-count mismatch, and their evidence handles no longer repeat the receiver.
- Added `do` expressions from ZEP-0111. `do { let value <- source; yield expression; }` binds
  through the `Monad` witness of the first bind's constructor, lowers to ordinary `flatMap` and
  `map` call sites marked for witness dispatch, and works for `Option`, `Result<_, E>`, `Stream`,
  and library-defined constructors. Dispatch ignores instance methods of the same name, so
  `Stream`'s instance `flatMap`, which takes `(T) -> Iterable<R>`, does not collide with
  `Monad.flatMap` inside a block. A plain `let name = expression` clause after the first bind
  computes a local, a final `yield` is required, and an explicit `do<Option<_>>` or
  `do<Result<_, E>>` asserts the result constructor. The emitted code is the hand-written chain,
  so there is no runtime, index, or ABI change.
- Generic type parameters can opt into runtime applied-type identity with `T: reified`. Reified
  parameters receive an immutable `AppliedTypeDescriptor` as a hidden argument after type-class
  evidence; monomorphic call sites use interned constants and generic callers compose descriptors
  from their own reified parameters. The marker is preserved in the API index for exported
  functions, methods, extension methods, and contract methods, while private and
  local declarations infer it transitively. Reified generic function values specialize and
  capture the descriptor. Class and contract type parameters cannot be reified, and generic-effect
  work remains deferred to ZEP-0005. The API-index schema version is now 13; the standard-library
  API version remains 12.
- Added star views and anonymous existentials from ZEP-0104. `F<*>` is the read-only projection
  `F<out Any?>`, while `F<: bounds + markers>` introduces an unknown argument with upper bounds
  and optional `nullable`, `mut`, and `reified` markers. Anonymous existentials are accepted only
  as direct arguments of declared callable parameters, are packed implicitly, and forward bound
  evidence; they lower to hidden type parameters and are inferred rather than supplied as explicit
  call-site type arguments. Reified values and type parameters now support exact applied-type
  tests through ZEP-0015 descriptor equality, including arrays and nullability distinctions.
  Stored and result-position existentials, scoped opening, rank-2 function-type existentials, and
  contract-bound runtime tests remain separate proposals.
- `Type::name` references now cover instance and contract methods, constructors (`Type::new` and
  named constructors), and class-scoped static functions in addition to properties. A reference
  carries a stable `CallableId` (`owner#kind#name`), exposes `name`, `identity`, `id`, and a
  `callable` function value, compares by declaration identity, and converts implicitly to its
  function type. Generic callable references specialize through `::<...>` or a fully constraining
  expected function type. Bound references, extensions, witness methods, and static contract
  requirements are rejected.
- Ordinary classes can declare `static fn` members. A class-scoped static function is lowered to
  a function in the namespace sharing the class's simple name, so it is called through the class,
  follows namespace visibility and API-index rules, and remains available to separately compiled
  clients. Static functions cannot use `this` or instance state, cannot capture class type
  parameters, may declare their own generics, and may not share a name with an instance member or
  an applicable extension.
- Effects now support explicit effect-only subtyping with `under`, inherited payload
  redeclaration with canonical-constructor delegation, and the denotable top `Effect` from
  `zeron.lang`. Subeffects satisfy broader `raises` requirements and handler cases select the
  most-specific matching effect independent of source order; incomparable visible cases are a
  compile-time error, and a subtype added by a later library aborts dispatch with a runtime
  ambiguity error. Stateless effects are emitted as marker interfaces with generated
  implementations, payload-bearing effects as non-final classes whose single payload parent is the
  JVM superclass, and the library index records direct `under` edges. The API-index and
  standard-library API versions are now 12.
- Effect payload declarations now use the ordinary class member model: they may declare methods,
  implement contracts, and keep non-public payload properties. Effects remain non-generic, and
  contract conformance neither makes an ordinary class raisable nor turns a contract into a handler
  case.
- Generic call inference now sees through an argument's mutable-reference capability when the
  parameter is a read-only class type such as `Box<T>`, so `extract(Box.new(1))` type-checks. This
  restores the documented mutable-to-read-only projection; capability is still not a subtyping
  axis, so a read-only value cannot satisfy `&Box<T>`.

## [0.6.0] - 2026, 8 NOV

### Standard library

- `Hashable.hash` now returns a 64-bit `Long`, and built-in, nullable, and derived hashing all use
  full-width algorithms. `String` uses a 64-bit FNV-1a pass with final avalanche, `Long` retains all
  bits, and `Float` canonicalizes NaNs while distinguishing signed zero. Derived products, sums,
  classes, and newtypes use a shared order-sensitive combiner seeded by sum case; `HashMap` and
  `HashSet` mix the full hash with the Fibonacci constant before reducing it to a bucket index.
  This is a pre-1.0 breaking change to `Hashable.hash`, `Integer.hash`, `Rational.hash`, and
  `HashMap.withOperations`; the API-index and standard-library API versions are now 11. Int
  implementations receive the new `ZR2026` diagnostic.
- `Result<T, E>` now admits nullable type arguments for both parameters, as `Option<T>` already
  did, so a capability whose result mentions a nullable type can declare it directly.
- Added the effect-aware `Encode<T, E>`, `Decode<T, E>`, `Codec<T, E>`, and `Shape<T>` contracts to
  `zeron.serialization`, with the free `encode` and `decode` entry points and built-in codecs for
  `Int`, `Boolean`, `String`, and `Float` in `zeron.lang`. A codec declares the effects its
  operation raises, so streaming through a format that raises is tracked by the type system.
- Added the typed JSON adapter in `zeron.serialization.json.typed`: `parseAs<T>`, `stringifyAs<T>`,
  `decodeValue<T>`, and `encodeValue<T>` drive derived or hand-written `Encode` and `Decode`
  operations directly over the JSON value model. A tagged alternative is a single-member object (a
  payload-less case is JSON null), and maps report an error because JSON object keys are strings
  and the protocol has no map-key operation.
- Added the `Json` configuration value to `zeron.serialization.json` with its companion namespace.
  A configuration holds the number of spaces per indentation level and provides `encodeToString`,
  `encodeToStringWith` for model-selected fields, `encodeToValue`, `encodeToValueWith`,
  `decodeFromString`, `parseValue`, and `stringifyValue`. `Json.compact()` is the default,
  `Json.pretty(indent)` indents each nesting level, and the namespace functions
  `Json.encodeToString` and `Json.decodeFromString` delegate to the default.
- Added `PropertyRef.writer` and `Field.writer`, optional `(&T, V) -> Unit` functions that are
  present when the referenced or mapped property has an accessible setter.
- Renamed the collection classes to `ArrayList`, `HashSet`, and `HashMap`, and turned `List`, `Set`,
  and `Map` into contracts, so a function can accept any implementation. Added the `Sized`,
  `PositionalEditor`, `Removable`, `KeyedSink`, and `Clearable` capability contracts and split
  `Reversible` and `Sortable` into copying and in-place variants. `ArrayList.insert` now returns
  `Boolean` to report an out-of-range index.
- Moved the terminal operations onto `Iterable` as default methods: `forEach`, `fold`, `any`, and
  `all` are effect-row-polymorphic, and `count` and `isEmpty` work on any sequence. `Stream` repeats
  the row parameters on its overrides, and the hash-backed collections override `count` with their
  constant-time size. A generic call now binds only its own type parameters when inferring from
  arguments and leaves variance to assignability, so a broadly accepting callback such as
  `println` is accepted where a narrower function type is expected.
- Added baseline alternative implementations for the collection contracts: `LinkedList<T>` and
  `ArrayDeque<T>` are mutable deques, `ConsList<T>` is a persistent list, and `IdentityHashMap<K, V>`
  compares keys by reference identity without an `Eq` or `Hashable` bound. Added the `Deque<T>`
  capability contract and `System.identityHashCode` for identity-based hashing, and extracted the
  shared `HashTable` internals used by `HashMap` and `IdentityHashMap`.

### Language server

- Hovering a built-in type such as `Int`, `String`, or `Array<T>` now describes the intrinsic type
  and lists the evidence active in the current file. That includes compiler-provided `Display`,
  `Eq`, and `Hashable`, active default witnesses such as `Integral<Int>`, and explicitly imported
  named evidence such as `ArrayFoldable`.
- Hover, completion, and go-to-definition now cover Java interop and external bindings. Hover
  identifies the resolved Java binary type, constructor, method, or field with its supported
  signature and checked exceptions, together with the external facade binding when one exists.
  Each hover ends with a `Go to definition` link to the same location definition navigation uses,
  so the readable signature remains discoverable. Match case names hover and navigate as the sum
  case resolved for the scrutinee, instead of falling back to a same-named type elsewhere in scope.
  Completion offers only facade-declared members when a facade restricts the API, and otherwise the
  Java members that the interop resolver supports, keeping static and instance context and
  constructors distinct. Definition keeps Zeron external uses on their Zeron declarations and
  attaches direct Java references to a matching Java source file, discovering the running JDK's
  `lib/src.zip` and `<name>-sources.jar` sidecars beside `java-classpath` JARs and reading the new
  optional `[dependencies].java-sources` directories. Archived sources open from a temporary cache
  at their original line positions; without source, definition falls back to the external
  declaration or no target.
- Compilation and project analysis with a compiled standard library or other compiled libraries
  no longer rescans every exported declaration for each library function when binding JVM
  owners. The lookup is indexed once per pass, so language-server diagnostics update in
  milliseconds instead of taking seconds on every edit, and builds no longer pay the same
  repeated cost.

### Compiler and language work

- Integer ranges now accept arbitrary `Int` expressions as endpoints instead of only integer
  literals, so `0..values.length - 1` and `start..end` compile. `..` is the lowest-precedence,
  right-associative operator and still constructs an inclusive `zeron.ranges.IntRange`; each
  endpoint is evaluated once when the range is created.
- Model declarations now track writable properties. Mapping a property with an accessible setter
  fills `Field.writer`, so a consumer can update an existing value through the model; `Model.field`
  forwards the writer that `PropertyRef` carries. Model tests cover writable and read-only mappings,
  writer use across separate compilation, and SQL-style and document-style consumers of one type.
- A model value can now be passed to a function expecting `Model<T>`, including through an
  intermediate contract such as `SqlModel<User>`; generic inference projects a class's contract
  arguments when matching a generic contract parameter. This fixes `jsonModel(UserWire, user)`
  rejecting the synthesized model implementation. The generated singleton's constructor is now
  public in bytecode so the compiled top-level value initializer can create it, fixing an
  `IllegalAccessError` when running a model program.
- A value whose type is a type parameter declared `T: nullable` is now treated as possibly null
  inside the generic body. Member access, contract-bound operations, operators, iteration, indexing,
  and passing the value where a non-null type is required are rejected until flow analysis proves it
  non-null; a branch or early exit on `null` refines it, an assignment invalidates that refinement,
  and safe navigation (`?.`) and the assertion `!!` remain available. The new diagnostic is `ZR2025`.
  `Sortable.sorted` and `InPlaceSortable.sort` no longer admit nullable elements, because
  `Comparable` defines no order for `null`.
- Derivation now generates streaming encode and decode operations for native products, native sums,
  and transparent data classes that derive `Encode`, `Decode`, or `Codec`, together with `Shape`
  metadata. Encoding writes fields and alternatives straight to the encoder, decoding reads fields
  by name and constructs the value through its canonical constructor, and a failure carries the
  component path that produced it. Unknown sum cases are decode errors, and a missing required
  field is reported rather than silently defaulted.
- Made the bundled compiled standard library the default for project and direct compilations.
  When the installed compiled library is incompatible with the compiler's API index, the default
  falls back to the bundled sources; explicit `compiled` mode still reports the mismatch. The
  installation location now honors the `zeron.home` property.

  `zeron` resolves `lib/zeron-stdlib-*.jar` from the installation, prefers an explicitly listed
  standard-library library, and falls back to bundled sources only when no artifact is available.
  `zeron init` selects `compiled` in installed distributions and `source` in source checkouts.
  `--stdlib source` and `[platform].stdlib = "source"` remain the explicit opt-in for
  standard-library development.

- Added `model` declarations: `model Name is Contract<T> { property -> "external"; property = constant; }`
  binds a singleton descriptor value that validates mapped properties through their identity,
  rejects duplicate and unknown mappings, and requires the parent contract's property assignments.
  The descriptor is backed by the new `zeron.lang.Model`, `zeron.lang.AnyField`, and
  `zeron.lang.Field` standard-library types. Public models are preserved in the API index, so a
  model from a compiled library can be imported, read, and passed as its contract.
- Added property references (`T::p`, such as `User::name`) with a new standard-library
  `PropertyRef<T, V>` value that exposes `get`, `name`, and a stable `identity`, converts
  implicitly to `T -> V`, and compares by declaration across separate compilations.
- Added typed declarative annotations with target and constant-argument validation, and preserved
  public annotation definitions and applications in API-index schema 9. Added runtime
  `CodeModel<F>` values for inspecting selected inline predicate lambdas.
- Added `PropertyId` to the standard library and a read-only `PropertyRef.id` whose `text()` equals
  `identity`. Replaced the `zeron.compiler` code-model API with sealed `CodeShape`, `CodeType`,
  `CodeLiteral`, and `ComparisonOperator` types, typed parameters and capture values, source
  locations, structural equality and hashing, and `selectedProperty`. A parameter of type
  `CodeModel<F>` selects model mode, and an argument may be written as a property-reference literal
  such as `User::name` as well as an inline lambda; an ordinary function type keeps the function
  value. The marker annotation originally proposed for this feature was retired.
- Added receiver-based and receiverless default operations to higher-kinded contracts, including
  compiled-library support and derived `Applicative.map2`, `Monad.flatten`, `Foldable.count`, `Foldable.isEmpty`,
  `Traversable.sequence`, and `Comonad.duplicate`.
- Required witness implementations for contracts with static method requirements, including
  inherited requirements; nominal class conformance now reports an error for these contracts.
- Added `delegating witness` declarations to forward compatible non-mutating instance requirements
  to public methods on the target class while keeping static and unmatched requirements explicit.
- Added `delegating implementation` blocks to forward compatible HKT receiver operations to
  public methods declared on the containing class, including methods with broader accepted
  parameter types and compatible return types.
- Replaced algebraic operator evidence with the `Numeric`, `Integral`, `Fractional`, and `Floating`
  hierarchy. Unsuffixed literals now retain exact values for expected-type conversion; the
  standard library provides arbitrary-precision `Integer` and exact `Rational` types.
- Added `///` declaration documentation comments, Markdown hover for source and compiled-library
  symbols, and public documentation records in API-index schema 7.
- Added transparent data classes with immutable canonical components, component-based structural
  equality, opt-in hashing, auxiliary-field initialization, and effect-aware construction.
  Compiled-library metadata preserves data-class shape and constructor effects. Added the
  serialization streaming protocol and aggregate `Encode`/`Decode`/`Codec` capability evidence;
  generated codec operations and typed format adapters remain pending. Bumped the API-index schema
  to 7 for data-class metadata.
- Loosened type substitution rules for generic calls to match general subtyping rules by allowing
  implicit narrowing from `&T` to `T` for type parameters not admitting mutable projections.
- Fixed a bug that would allow a field's mutating methods to be called from another method not
  marked as `mut`.
- Fixed a bug that would allow a mutable array field to be mutated from a non-mutating method.
- Fixed nested statement `if` bytecode generation when branches do not complete normally, avoiding
  invalid branch targets after returning branches.
- Fixed expected-type propagation through conditional expressions.
- Refined stable closed-sum values on the negative path of direct `matches` tests, including
  grouped and negated conditions.
- Fixed adapter discovery for witness helper calls.
- Registered function adapters for conversions in `return` statements and explicitly typed local
  initializers. A function or lambda returned where the declared type differs only by a reference
  wrapper on the result (such as `(&Decoder) -> &Result<T, E>` returned where
  `(&Decoder) -> Result<T, E>` is expected) now gets its bridge instead of failing at emission.
  Restores compilation of the bundled `zeron.serialization.decodeNamed`.
- Rejected function, method, extension-method, and default-contract-method bodies that can fall off
  the end without returning a value when the return type is not `Unit`, reporting `ZR2011` instead
  of emitting bytecode that fails verification. Bodies ending in `raise` or another expression of
  type `Never` are recognized as non-returning, and Unit or inferred-Unit bodies remain allowed.
- Expanded constant folding to cover Int `%`, bitwise operators, shifts, relational operators,
  grouping, and Boolean `and`, `or`, and `not` for constant literals. Unsupported operators and
  division or remainder by zero now fall back to normal emission instead of crashing the compiler
  with `IllegalStateException`.
- Emit runtime support classes on demand. After generating program classes, the compiler scans them
  for support-class references and copies only the referenced units plus their transitive
  dependencies. Programs that do not use HTTP, rationals, or big integers no longer carry those
  support classes, while effects, resources, equality/hashing, Unicode, Java arrays, and array
  iterables are still emitted when used.
- Fixed captured function types in generic lambdas, enabling the `zeron.function` combinators and predicates.
- Improved inference for generic function references in open expected types, allowing `flatMap(identity)` and
  `Monad.flatten` without explicit type arguments.
- Captured ambient type-class evidence in lambdas created inside generic functions.
- Added the postfix `!!` non-null assertion with a stable `NullPointerException` failure and
  support for nullable references and boxed primitives.
- Added explicitly typed lambda parameters, right-associative unary function types, trailing
  lambdas for final function-valued arguments, and implicit `it` for unary trailing lambdas.
- Added receiver function types and contextually typed receiver lambdas, including receiver-member
  lookup, qualified enclosing receivers, receiver-call invocation, and compiled-library metadata.
- Added effect-row polymorphism with `effect...` parameters, empty-row inference, nested callback
  bounds, conservative handler residuals, and compiled-library support.
- Made non-null `Array<T>` intrinsically compatible with `zeron.collections.Iterable<T>` using
  exact element types and a fresh, non-copying adapter per conversion; array loops stay intrinsic.

### Standard Library

- Documented the foundational APIs of `zeron.lang`, `zeron.numeric`, `zeron.collections`, and
  `zeron.control` with hover-visible `///` comments covering contracts, types, and public members.
- Added the `zeron.compiler.CodeModel<F>` API for typed predicate nodes, source types, and eager
  immutable capture values. Bumped the standard-library API version to 9.
- Enabled the `Sortable` higher-kinded contract with `sort`, `sorted`, and comparator-based operations.
- Made `zeron.lang.Display` non-generic; witness targets identify displayed types. Bumped the
  standard-library API version to 8.
- Broadened `zeron.collections.Stream.flatMap` to accept any `Iterable` result, allowing nested
  `for` generators over lists and other iterables to flatten lazily.
- Added `zeron.serialization.json` parsing, an ordered mutable JSON value model, exact number-lexeme
  preservation, checked integer conversion, and compact stringification with bounded parsing,
  Unicode validation, and source-positioned errors. Typed JSON codec integration remains pending
  type-directed serialization operations.
- Added the `zeron.function` package with general-purpose functional constructs, such as
  `identity`, `supply`, `constant`, `compose`, `pipe`, `flip`, partial application functions,
  predicates operators such as `negate`, `both` and `either`, a `memoize` function and a tap-like
  `Peekable` type class with a `peek` (tap) method.
- Added the numeric `Vector2` type with arithmetic operator support.
- Made all collections in `zeron.collections` null-hostile. Null support for `Array` remains.
- Made all type classes in `zeron.control` null-hostile.

### CLI and tooling

- Clear the configured output directory after resolution succeeds and before emitting bytecode, so
  stale classes from renamed lambdas or removed declarations no longer accumulate. Cleanup refuses
  unsafe targets: the filesystem root, the current directory, the user home, a directory containing
  `zeron.toml` or `.git`, an output path that is a file, and an output directory that contains a
  compilation source.
- Stopped offering compiler-generated witness helper definitions as completion candidates.
- Stopped offering completion suggestions while the cursor is inside line, documentation, or block
  comments.
- Wrapped long declaration-header clauses in the canonical formatter. `is`, `requires`, `permits`,
  and `deriving` clauses now break before the clause keyword when the flattened header exceeds the
  configured line width, with continuation entries aligned under the first entry.
- Fixed a bug that would override a contract method's signature with that of any available
  conformance witness for it.
- Expanded hints for LSP hovers.
- LSP hover now describes a model by its declared contract (`model UserWire: Model<User>`) instead
  of exposing the synthetic `$model` class, followed by its contract assignments and property
  mappings. Signatures include source parameter names, including for functions imported from
  compiled libraries, type parameters show their constraints at declarations and uses, and a value
  whose type mentions type parameters lists those constraints. Nominal types use simple names
  throughout hover, and long type and signature lines break at their first generic argument list or
  parameter list, one item per line. Function parameter names are preserved in API-index schema 10.
- Import completion after `import` now lists public declarations from compiled libraries, including
  the compiled standard library, instead of only source-project packages. Hover and completion use
  the public catalog's type kind and generic constraints, and definition opens the bundled source
  declaration for bundled standard-library types compiled from an artifact.

## [0.5.0] - 2026, 21 OCT

### Compiler and language work

- Added `is null` and `is not null` tests, including flow refinement for stable nullable bindings,
  while preserving existing type-test behavior.
- Added underscore digit separators and binary, octal, and hexadecimal integer prefixes. Literal
  validation reports malformed digits, separator placement, and out-of-range values.
- Added checked declaration-site covariance, use-site variance projections, and generic-aware
  runtime type tests and safe casts.
- Added generic admissibility markers: nullable and mutable-reference arguments are opt-in, while
  effect-kinded parameters support exact generic effect propagation.
- Added contract-based overloading for `+`, `*`, unary `-`, and binary `-` through explicit
  algebraic bounds and static contract evidence. Existing built-in arithmetic and string
  concatenation behavior remain unchanged.
- Added class-owned custom numeric literal suffixes with explicit suffix imports, aliases,
  category-specific constructor factories, lossless string input, and compiled-library metadata.
- Added clause-based for-expressions with lazy `yield` and eager `collect`.
- Added reusable named handlers and first-class typed-effect handler values, including structural
  handler types, anonymous handlers with immutable captures, and compiled-library metadata.
  Handler types may omit `raises {}` when handler cases raise no effects; explicit empty clauses
  remain accepted.
- Removed contract constructor requirements and witness factory mappings. The standard library now
  exposes `Collector<C<_>>` for generic collection construction and population, while `Sink<T>`
  remains the behavioral contract for existing sink values. `Collector.empty()` returns a mutable
  reference so the resulting collection can be populated through its mutating operation.
- Defined source-order-independent bounded member lookup: concrete methods and behavioral contract
  methods take precedence over HKT receiver operations, which remain available as a fallback.
- Made mutable-reference type arguments inadmissible for generic parameters by default. `T: mut`
  opts in without granting mutation operations; migrated standard-library APIs that carry mutable
  views and preserved the marker in compiled-library metadata.
- Added Java type and array mappings, supported Java generic signatures and projections, and
  checked-exception-to-effect mappings through explicit external declarations.
- Set the API-index schema version to 6 and the standard-library API version to 7.

### Standard Library

- Added a synchronous `zeron.net` HTTP client with request/response types, streaming response bodies,
  explicit timeouts and redirects, and typed failures.
- Added `zeron.collections.Step<T>` for iterator results, separating yielded values from exhaustion.
  Updated bundled iterators, stream pipelines, and `for`-loop lowering; `Option<T>` remains a
  general-purpose optional value.
- Added the `zeron.algebra` contracts `Add`, `Addition`, `Mult`, and `Multiplication`, with bundled
  witnesses for supported `Int`, `Long`, and `Float` operations. Updated the standard-library API
  version for the new public contracts.
- Added `zeron.math.BigInteger` as a custom-suffix proof of concept, including arbitrary-precision
  literal parsing and `Addition`/`Mult` implementations.

### CLI and tooling

- Added `zeron version` and `zeron --version`, reporting the version embedded in the running
  distribution without requiring a project manifest.
- Expanded terminal and VS Code syntax highlighting for current keywords, literal forms, and
  contextual `deriving`, handler `with`, and property `get` syntax.

## [0.4.1] - 2026, 19 OCT

### Compiler and language work

- Corrected generic witness overlap checking for higher-kinded types.

### CLI and tooling

- Open bundled standard-library definition targets as read-only virtual documents in the VS Code
  extension.
- Correct formatter handling for unary minus, keyword spacing, match cases, nested calls, and
  declaration layout.

### Standard Library

- Added read-only environment-variable lookup and current-process working-directory and exit APIs.

## [0.4.0] - 2026, 19 OCT

### Compiler and language work

- Added constraint-aware rank-1 generalization for local immutable let-bound lambdas, with inferred
  contract bounds and evidence-specialized closure caching.
- Added higher-kinded abstractions and declarative contracts, including standard-library support for
  `Stream`, `Option`, `List`, and intrinsic `Array`.
- Added nominal sum types and the `Result<T, E>` standard-library type, with structural equality and
  hashing support where derived.
- Added namespace-scoped wildcard imports for loading extensions and declarations.
- Added the Unicode-scalar `Char` type and strict String interoperation.
- Recognized `get` and `set` as soft keywords in property accessor positions.

### Standard Library

- Added `zeron.math` numeric extensions, constants, and Float special-value constants.
- Added higher-kinded collection operations and migrated `Result` to the sum-type representation.

### CLI and tooling

- Added the project-aware `zeron fmt` source formatter and non-mutating `--check` mode.
- Bundled standard-library source files in the release distribution for language-server navigation.
- Added the query-engine sample project.

## [0.3.0] - 2026, 18 OCT

### Compiler and language work

- Added opt-in `deriving Eq, Hashable` support for products, sums, classes, and newtypes.
- Added anonymous object expressions that implement explicitly listed contracts.
- Made visibility modifiers optional on class and effect methods and properties; omitted visibility
  now defaults to private, while public visibility remains explicit.
- Added the compiler-backed Zeron Language Server Protocol server with diagnostics, completion,
  hover, and definition navigation.

### Standard Library

- Added `zeron.lang.Cell<T>` for explicit shared mutable state captured by lambdas.
- Added byte and byte-array support, byte-oriented I/O with strict UTF-8 text adapters, signed
  64-bit `Long`, launcher argument forwarding, and monotonic elapsed-time APIs in `zeron.time`.

### CLI and tooling

- Added the public member-discovery API for querying source and compiled-library type members.
- Added a VS Code language client for launching and connecting to the Zeron language server.
- Set the minimum supported Java release to stable Java 25 and removed the preview-feature runtime
  requirement.

## [0.2.0] - 2026, 14 OCT

### Compiler and language work

- Added complete generic witness overlap checking across active source and compiled-library scopes.
  Conflicting witnesses are rejected when their target and fully applied contract patterns overlap.

## [0.2.0-alpha] - 2026, 13 OCT

### Compiler and language work

- Added literal pattern matching.
- Added resource scopes with automatic resource disposal.
- Expanded for-expressions with new operations.
- Expanded the typed raised effects boundary to better interface with Java facade classes.
- Expanded Java interop facades.
- Expanded lambda and runtime lowering.
- Expanded class and contract generic limitations to allow bounds. Conformance evidence is now
  lowered to an instance-carried `MethodHandle` for instance and default methods.

### Standard Library

- Added small filesystem and UTF-8 text I/O APIs under `zeron.fs.Path` and `zeron.io.text`, along
  with several `java.io` and `java.nio.file` features.

- Added `Hashable`, and the hash-based collections `Map` and `Set`.

### CLI and tooling

- Added the Apache-licensed VS Code TextMate grammar and terminal color support for compiler
  diagnostics and explanations.
- Added two new compiler commands: `help` and `dump`.

### Miscellaneous

- The `Display` implementation now documents the conventions intended for future derived
  `Display` implementations.
- The release packaging script now smoke-tests both embedded standard-library source mode and
  compiled standard-library mode.
