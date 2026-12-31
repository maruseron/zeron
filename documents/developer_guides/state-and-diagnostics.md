# State ownership and diagnostics

Compiler phases must be reentrant: resolving or compiling one unit must not depend on, or mutate,
state left behind by another unit, another compilation, or the CLI invocation. Diagnostics,
warnings, lint findings, editor analyses, and test runs all rely on this boundary.

These rules are normative for Java code under `src/main/java/`. They complement
[`architecture-boundaries.md`](./architecture-boundaries.md) and
[`diagnostics-and-error-codes.md`](./diagnostics-and-error-codes.md).

Use **follow** for rules that reviewers should enforce, **prefer** for the normal choice, and
**avoid** for patterns that need a stated reason in review. Existing violations listed under
"Migration debt" are not precedent; remove them when touching the code instead of adding new ones.

## State ownership

Follow these rules:

- **One context per run.** All mutable state for a scan, parse, resolution, or compilation lives
  in the per-run object created by the service for that run (`ResolutionContext`,
  `CompilationContext`, or a focused per-run collaborator). Pass it explicitly to phase modules.
- **No mutable static state in phases.** `scan`, `ast`, `domain`, `verify`, `analize`, `compile`,
  `api`, and `lsp` must not declare mutable static fields, static counters, or static maps that
  are reset per compilation. This includes caches keyed by AST identity, newtype registries,
  synthetic-name counters, warning lists, and debug flags.
- **Static is for immutable values.** `static final` constants, immutable lookup tables, and
  immutable registries constructed once are allowed when they are never mutated after class
  initialization. A static memoization cache is allowed only for a pure function of immutable
  keys, thread-safe, and never cleared for correctness; prefer a cache in the per-run context.
- **The CLI boundary owns presentation and policy.** `Zeron`, `Repl`, and LSP server wiring own
  exit codes, output streams, colors, JSON versus human rendering, warning display policy,
  lint policy parsing, and debug switches. Pass the effective policy into compilation as an
  option; return the findings in the result. Do not read or mutate CLI globals from a phase.
- **No phase depends on `Zeron`.** No package in the phase layers may import
  `com.maruseron.zeron.Zeron` or call its static diagnostic, warning, lint, debug, or source-cache
  methods.
- **Results are snapshots.** A result record or returned diagnostics list must be immutable or
  copied when returned; it must not reference a mutable static collection that a later run could
  change.
- **Concurrent runs are supported.** Resolution and compilation services must be safe to call
  concurrently in one JVM (the language server, tests, and evaluation harness may do so). Any
  shared object that is not immutable is a bug even if current CLI use is sequential.

## Diagnostics flow

Follow these rules:

- **Detect where the source construct is visible.** Report a user-facing diagnostic in the phase
  that can point at the construct, with a catalogued entry (`DiagnosticCatalog`) and the phase's
  diagnostic code range. Never construct a `ZR####` code string at a call site.
- **Record into the run.** Scanner/parser diagnostics go into the scan/parse result; resolver
  diagnostics go into `ResolutionContext.diagnostics` and appear in `ResolutionResult.errors`;
  compiler diagnostics go into the compilation result. The CLI and language server render those
  results.
- **Diagnose, do not print.** Phases must not print diagnostics to `System.out` or `System.err`,
  set static error flags, call `System.exit`, or write output files to report a user error.
- **Warnings and lint are per-run data.** Collect warnings, lint errors, and their de-duplication
  keys in the per-run context or a per-run diagnostics collector, not in a static list. The
  effective lint policy is passed in as an option and applied by the phase that emits the lint.
- **Abort through one policy point, and recover at declaration boundaries.** Stop
  declaration-local resolution with `ResolutionError` when continuing would be unsound; catch it
  at the declaration boundary, record it, and continue with other declarations where the resolver
  can recover. Route aborts through the single resolution-error policy point on the per-run
  diagnostics object (`ResolutionDiagnostics.abort`). Do not add new direct
  `throw new ResolutionError` sites; rethrowing a caught error is allowed. Legacy
  `domain.SymbolTable` calls still go through `Zeron.resolutionError` until that domain debt moves.
- **Abort is cheap.** `ResolutionError` does not capture a stack trace, because resolution uses it
  as control flow. Do not enable stack capture on abort paths.
- **Probes do not throw.** Speculative checks (overload or extension applicability, imported
  metadata decoding, optional conversions) return a not-found result instead of throwing
  `ResolutionError`. Throw only when the caller must report the failure.
- **Prefer reporting independent errors.** When recovery is safe, record each independent
  diagnostic so a user sees the full set instead of aborting on the first one. Do not weaken
  soundness or invent facts to continue after an unrecoverable failure.
- **One rendering path.** The CLI, REPL, LSP, `--json` output, and `zeron explain` consume the
  same `Diagnostic`/`ResolutionResult` data; do not duplicate formatting or severity policy in a
  phase.

## Exceptions and output

- **User errors are diagnostics.** Invalid source, invalid project configuration, and failed
  requirements that a user can fix are reported as catalogued diagnostics. Do not throw a runtime
  exception or print a raw message for them.
- **Internal invariants are exceptions.** Use `IllegalStateException` or `IllegalArgumentException`
  only for violated programmer invariants or invalid API arguments that cannot be diagnosed from
  source. Include a message that states the invariant and the offending value or context when it
  is safe to print.
- **No bare throws in new code.** Do not add message-less
  `throw new IllegalArgumentException();` or `throw new IllegalStateException();`. Existing bare
  throws migrate when the surrounding code is touched.
- **Debug tracing is opt-in and injected.** Pass a debug flag, sink, or callback through the run
  context/options instead of calling static `Zeron.debug` from a phase. Debug output goes to
  stderr or the provided sink, never to LSP stdout.
- **No output or exits in phase packages.** `scan`, `ast`, `domain`, `verify`, `analize`,
  `compile`, and `api` must not call `System.out`, `System.err`, or `System.exit`. LSP may write
  fatal server/protocol errors to stderr, but never to stdout.

## Migration debt

These global-state and CLI-coupled patterns exist today and must not be extended. Remove the
relevant part when touching the code.

| Current pattern | Evidence | Target |
| --- | --- | --- |
| `Zeron` global diagnostic, warning, lint, and debug state | 13 mutable static flags and 6 static mutable collections in `Zeron.java`; 9 `Zeron.resolutionError` calls (only legacy `domain.SymbolTable`), 56 `Zeron.lint` calls, and 13 `Zeron.debug` calls | Move flags/warnings/lint into the per-run context or CLI invocation object; resolution aborts already route through per-run `ResolutionDiagnostics.abort` and stay cheap; move the remaining `SymbolTable` policy point and lint/debug calls into per-run handles |
| `analize` imports `Zeron` | 8 of 66 resolver files; also `Parser`, `Scanner`, `SymbolTable`, and `BytecodeEmitter` | Route diagnostics through the phase result/context; remove the imports |
| Global warnings consumed by resolution and compilation | `Resolver` passes `Zeron.warnings()` into `ResolutionResult`; `Compiler` reads `Zeron.warnings()` and calls `Zeron.setLintPolicy` | Return warnings/lint from the context; pass lint policy as an option |
| Global newtype registry | `domain/NewtypeRepresentations.REPRESENTATIONS` static map, cleared by `ResolutionService.resolveUnitsWithDiagnostics` | Store registrations in `ResolutionContext`/`ResolutionResult` |
| Global synthetic scope counters | `analize/Resolver.LAMBDA_TYPE_SCOPES`, `analize/LambdaConstraintCollector.SCOPES`, `domain/CapturedTypeDescriptor.NEXT_ID`, `domain/JavaGenericSignatureParser.SCOPE_IDS`, `domain/TypeParameterDescriptor.NEXT_SCOPE_ID`, `domain/ZeronLibraryIndex.READ_SCOPE_IDS` | Allocate scope and synthetic IDs in the per-run context |
| Global AST flatten cache | `ast/NamespaceMembers.FLATTEN_CACHE` static map and `FLATTEN_QUEUE` static queue | Keep only if pure, immutable-keyed, and thread-safe; otherwise move to the per-run context |
| Static REPL warning mode | `Repl.warningsMode` | Pass through REPL state or a per-session object |
| Commented-out debug calls and debug calls in hot phases | `DeclarationEmitter`, `ZeronLibraryIndexDump`, parser/resolver/emitter debug calls | Delete commented-out code; thread debug through options/sink |
| Static diagnostic explanation cache | `diagnostic/DiagnosticExplanations.CACHE` | Keep only as a pure, immutable-keyed, thread-safe memoization cache that is never cleared for correctness |

`ArchitectureBoundariesTest` records existing mutable static state in
`src/test/fixtures/architecture/legacy-baseline.txt` and fails on new entries; remove baseline entries
as the state moves into per-run objects.

## Review checklist

- [ ] No new mutable static field, static map, or per-run counter was added to a phase package.
- [ ] New mutable state is owned by `ResolutionContext`, `CompilationContext`, or another
      per-run object.
- [ ] No phase imports or calls `Zeron`; CLI policy is passed in through options.
- [ ] New user-facing failures use a catalogued diagnostic with the correct code range.
- [ ] No new message-less runtime exception was added.
- [ ] No printing, `System.exit`, or static flag mutation was added to a phase package.
- [ ] Concurrent resolution/compilation in one JVM would not share mutable state through the new
      code.

## Related

- [`architecture-boundaries.md`](./architecture-boundaries.md) — package layers and allowed dependencies.
- [`architecture-migration.md`](./architecture-migration.md) — migration process stages, baseline counts, and track status.
- [`diagnostics-and-error-codes.md`](./diagnostics-and-error-codes.md) — catalog entries, explanations, and severities.
- [`java-style.md`](./java-style.md) — source formatting, imports, and documentation rules.
- [`change-surface-map.md`](./change-surface-map.md) — task-to-files routing.
