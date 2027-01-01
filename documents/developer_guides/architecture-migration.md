# Java architecture and state migration

| Field | Value |
| --- | --- |
| Status | Active migration tracker |
| Scope | Java layer boundaries, state ownership, diagnostics flow, formatting, build, and CI enforcement |
| Last updated | 2027-01-01 |
| Authoritative baseline | [`src/test/fixtures/architecture/legacy-baseline.txt`](../../src/test/fixtures/architecture/legacy-baseline.txt) |
| Authoritative formatting list | [`java-formatting-checklist.txt`](./java-formatting-checklist.txt) |

This document tracks the migration from the current codebase to the rules in
[`architecture-boundaries.md`](./architecture-boundaries.md),
[`state-and-diagnostics.md`](./state-and-diagnostics.md), and
[`java-style.md`](./java-style.md). It is a status document, not a parallel source of truth: the
checked-in baseline and formatting checklist define the exact current debt. Update this page whenever
the baseline count, a stage, or a migration track changes.

## Process stages

| Stage | Goal | Status | Evidence / exit criterion |
| --- | --- | --- | --- |
| 0. Audit | Measure current layering, state, diagnostics, formatting, and build gaps | Complete | Baseline counts recorded below; migration debt documented in the three guides |
| 1. Rules | Make the target layers, state rules, and Java style normative | Complete | `architecture-boundaries.md`, `state-and-diagnostics.md`, and `java-style.md` linked from `AGENTS.md` and `NAVIGATION.md` |
| 2. Enforcement (local) | Make new violations and formatting drift fail locally | Complete | Architecture test, Spotless/checklist script, wrapper, and `.editorconfig` gate local changes through `ArchitectureBoundariesTest` and `scripts/format-changed.ps1 -Check` |
| 2b. Hosted CI gate | Run the enforcement checks in CI on every change | Blocked | `.github/workflows/ci.yml` is committed; the first CI run is blocked by a GitHub account billing lock, and the base-ref review for force-pushes is pending |
| 3. Debt reduction | Migrate existing code in scoped changes without expanding the baseline | In progress | Formatting checklist is active; baseline entries retire as fixes land |
| 4. Ratchet | Remove fixed baseline entries and keep rules current | In progress | `ArchitectureBoundariesTest` fails on stale baseline entries; remove entries as each fix lands |
| 5. Close | Empty the migration baseline and keep the rules enforced by stable tests and CI | Not started | Baseline contains no debt entries (only header or reviewed exceptions encoded in rules), all active Java files are formatted or listed, and CI gates changes |

Stage 2b stays open until the first CI run is green. Stages 3 and 4 depend only on the local
enforcement gates. Stage 5 requires stage 2b to be complete.

## Current snapshot

Source Java files in the formatting scope: **556** across `src/main/java`, `src/test/java`,
`src/continuation/java`, and `evaluation/src/main/java`.

| Measure | Count | Where tracked |
| --- | --- | --- |
| Architecture/state baseline entries | **2** | `legacy-baseline.txt` |
| Forbidden import entries | 0 | `legacy-baseline.txt` (`import\|...`) |
| Mutable static state entries in phase packages | 0 | `legacy-baseline.txt` (`static-state\|...`) |
| Root-package file entries | 2 | `legacy-baseline.txt` (`root-file\|...`; launcher and version metadata) |
| Bare invariant throw entries | 0 | `legacy-baseline.txt` (`bare-throw\|...`) |
| Phase output/exit entries | 0 | `legacy-baseline.txt` (`output\|...`) |
| Files on the formatting checklist | 272 / 556 | `java-formatting-checklist.txt` |

Baseline keys are deduplicated by file and rule kind, not by source occurrence. For example, one
`bare-throw` entry for a file represents one or more matching throw sites in that file. Formatting is
lazy: the 284 files not on the checklist are not required to be reformatted up front; a file is
formatted and added when it is changed.

## Migration tracks

### T1. Formatting and style

- **Status:** In progress (lazy ratchet active).
- **Baseline:** 284 Java files not yet on the formatting checklist; new Java files and touched files
  must use Palantir Java Format through Spotless.
- **Workflow:** Run `scripts/format-changed.ps1` after editing Java; `-Check` verifies changed files
  are listed and formatted.
- **Next work:** Add files to the checklist as they are touched or as formatting-only changes are
  reviewed; resolve wildcard imports before adding a file.

### T2. Layer imports

- **Status:** Complete; baseline at 0 entries.
- **Rules:** [`architecture-boundaries.md`](./architecture-boundaries.md).
- **Baseline breakdown:** no forbidden import entries remain.

- **Done:** Moved `UnitLiteral`, `Width`, `IterationProtocol`, and `SinkProtocol` to `domain`, removing 6 baseline entries (5 forbidden imports and the root `UnitLiteral` entry). Moved the resolution-error policy point from `Zeron.resolutionError` into per-run `ResolutionDiagnostics.abort`; converted all 34 resolver files and removed 26 `analize -> Zeron` import entries. Moved parser, resolver, compiler, CLI, REPL, check, and LSP warnings, lint, and debug onto per-run `RunDiagnostics`; removed the 8 remaining `analize -> Zeron` entries, the `ast/Parser -> Zeron` entry, and the `compile/BytecodeEmitter -> Zeron` entry (baseline 106 -> 96 entries, forbidden imports 58 -> 48). Moved `ResolutionError` to `domain`, injected the abort callback into `domain.SymbolTable` from `ResolutionContext`, and removed `Zeron.resolutionError`; removed the `domain/SymbolTable -> Zeron` and `domain/SymbolTable -> analize.ResolutionError` entries (baseline 96 -> 94 entries, forbidden imports 48 -> 46). Resolved wildcard imports in the touched files. Removed the `scan -> root` entry by keeping scanner diagnostics only in `ScanResult`; `Scanner.scanTokens()` returns tokens without global reporting (baseline 94 -> 88 entries, forbidden imports 46 -> 45). Moved `ZeronVersions` to `domain`, updated its importers, release scripts, and doc links, and removed the two `ZeronVersions` import entries and its root-file entry (baseline 88 -> 85 entries, forbidden imports 45 -> 43). Moved `Bind` to `domain` with declaration ownership kept in `SymbolTable`, moved `ContractComposition` to `ast`, moved synthetic declarations to `ast.SyntheticNames`, and exposed receiver-variant names and evidence slot keys, HKT default helper types, receiver-context family queries, and `DefaultMethodSelection` through `ResolutionResult`; removed all 18 `compile -> analize` import entries and the `domain/SymbolTable -> analize.Bind` entry (baseline 85 -> 66 entries, forbidden imports 43 -> 24). Moved `StandardLibrary` to `ast`, split its API-version and bundled-source catalog metadata into `domain.StandardLibraryInfo`, and removed the `compile`, `domain`, and `lsp` root imports and the root-file entry (baseline 66 -> 62 entries, forbidden imports 24 -> 21). Moved `AnnotationTarget`, `LiteralSuffixCategory`, and `LiteralSuffixInput` to `domain`, made `SymbolTable<D>` generic over its declaration type, moved AST-facing library-index construction and reconstruction into `compile.ZeronLibraryIndexBuilder`, and made `NumericSuffixProvider` consume domain metadata only; removed all remaining `domain -> ast`, `domain -> verify`, and `domain -> analize` import entries (baseline 56 -> 44 entries, forbidden imports 21 -> 9).
- **Next work:** Keep new imports aligned with the target layer table.

### T3. State ownership and diagnostics flow

- **Status:** In progress; enforcement active.
- **Rules:** [`state-and-diagnostics.md`](./state-and-diagnostics.md).
- **Baseline mutable static entries in phase packages (0):** none.

`ast/NamespaceMembers.FLATTEN_CACHE` and `FLATTEN_QUEUE` are reviewed exceptions: synchronized,
weak identity-keyed memoization of flattened AST members, invalidated when AST mutations change the
result. The cache is a profiled hot path. `domain/NewtypeRepresentations.REPRESENTATIONS` is also a
reviewed exception: its profiled lookup is retained because it participates in carrier and JVM-type
interpretation; the process-global reset means overlapping resolution runs are not safe for
newtypes. `diagnostic/DiagnosticExplanations.CACHE` remains a reviewed pure, immutable-keyed,
thread-safe cache that is never cleared for correctness. `ArchitectureBoundariesTest` encodes these
exceptions.

- **Session ownership:** CLI flags, source-line cache, emitted diagnostics, and REPL warning mode are
  invocation/session-owned. LSP policy review found no global session-policy debt: project lint
  policy is immutable workspace configuration, and editor state belongs to the language-server
  instance. Dynamic client configuration remains unsupported and is a separate feature.
- **Error policy rework (hybrid):** Keep one failure policy point instead of `throw` at every
  site. Done: cheap aborts (`ResolutionError` skips stack capture), non-throwing probes
  (`JavaSamResolver.probe`, the `TypeUnifier.tryUnify` and `tryUnifyForInference` applicability
  checks, predicate parameter probing, and imported return-refinement metadata decoding;
  `RowInference` gained a probe solve), and the policy point moved from `Zeron.resolutionError`
  into per-run `ResolutionDiagnostics.abort`; resolver aborts now call `context.diagnostics.abort`.
  Parser, resolver, compiler, CLI, REPL, check, and LSP lint, warnings, and debug now use the
  per-run `diagnostic.RunDiagnostics` handle instead of `Zeron` globals. `ResolutionError` now
  lives in `domain`; `domain.SymbolTable` aborts through the injected callback from
  `ResolutionContext`, and `Zeron.resolutionError` is removed. Explicit failure returns for
  multiple independent diagnostics per declaration come later.
- **Done:** Moved type-parameter, lambda, capture, Java-signature, and library-index read scope
  counters to per-run `domain.ScopeIdAllocator` instances owned by the parser, resolution
  context, class path, and library-index read; removed the 6 counter baseline entries
  (baseline 62 -> 56 entries).
- **Done:** Kept the profiled `NamespaceMembers` flatten cache as a reviewed exception, ensured
  higher-kinded implementation mutations invalidate it, and removed its 2 state baseline entries
  (baseline 34 -> 32 entries; mutable static state 3 -> 1).
- **Done:** Kept the profiled `NewtypeRepresentations` lookup as a reviewed exception rather than
  threading it through the broad analysis and emission call surface; removed its state baseline
  entry (baseline 32 -> 31 entries; mutable static state 1 -> 0).
- **Next work:** Continue the remaining T3 diagnostics-flow work. CLI, REPL, and LSP policy ownership
  have been reviewed; no unreviewed phase mutable static-state baseline entries remain.

### T4. Root package thinning

- **Status:** Complete; only the launcher facade and version metadata remain at root.
- **Rule:** Keep `com.maruseron.zeron` for composition and launcher wiring; put feature code in
  focused subpackages (`cli`, `repl`, `format`, `project`, `tooling`).
- **Baseline:** 2 intentional `root-file` entries in `legacy-baseline.txt`: `Zeron` and
  `ZeronVersion`.
- **Done:** Moved `StandardLibrary` out of the root package to `ast` and split its catalog metadata
  into `domain.StandardLibraryInfo`, removing the root-file entry and 3 root import entries
  (baseline 66 -> 62 entries).
- **Done:** Moved `CanonicalStyle` and `SourceFormatter` into `format`, removing their two root-file
  entries (baseline 31 -> 29).
- **Done:** Moved `ProjectManifest`, `ProjectJavaCompiler`, and `StandardLibraryMode` into `project`;
  extracted standard-library resolution and setup there, and injected the Java compiler's
  diagnostic/source-registration host. Removed 3 root-file entries (baseline 29 -> 26).
- **Done:** Moved CLI parsing, command runners, metadata, reporting, and bytecode tools into `cli`;
  moved the REPL and its agent/session support into `repl`. `CliApplication` now owns per-invocation
  state and implements the project-compiler and REPL host seams; root `Zeron` is only a launcher
  facade. Removed 24 root-file entries (baseline 26 -> 2). Keep only `Zeron` and `ZeronVersion` at
  root; do not add new root classes without review.

### T5. Exceptions, output, and diagnostics

- **Status:** Complete; no `bare-throw` or `output` baseline entries remain.
- **Rules:** [`state-and-diagnostics.md`](./state-and-diagnostics.md) and
  [`java-style.md`](./java-style.md).
- **Bare invariant throws:** none remain. `AnnotationResolver`, `BytecodeEmitter`, and
  `ConstantFolder` now give each invariant throw a message.
- **Output:** `lsp/LspServer.java` passes `System.out` to the language-server launcher as the
  JSON-RPC protocol transport. `ArchitectureBoundariesTest` allows this single reviewed exception;
  all other phase code stays free of output and exits.
- **Done:** Removed obsolete commented-out dump-output snippets. Active parser and emitter debug
  traces already use per-run `RunDiagnostics`; no additional debug-sink threading was needed.
- **Done:** Removed obsolete commented instrumentation from `compile/DeclarationEmitter`, replaced
  wildcard imports with explicit imports, and simplified the unnamed record pattern so the file can
  be formatted and included in the formatting checklist.
- **Done:** Reviewed LSP policy ownership. The workspace holds immutable project lint policy;
  diagnostics state and editor-session state are per analysis run or language-server instance.
  Dynamic client configuration is not implemented and is a separate feature, not migration debt.
  Preserve CLI/REPL presentation at their boundaries, keep phase packages free of output and exits,
  and reserve LSP stdout for JSON-RPC.

## Update procedure

1. Run the focused rule test and formatting check:
   ```powershell
   .\mvnw.cmd -q -Dtest=ArchitectureBoundariesTest test
   powershell -ExecutionPolicy Bypass -File scripts/format-changed.ps1 -Check
   ```
2. When a fix removes a violation, delete its line from `legacy-baseline.txt`; the test will fail
   until the stale entry is removed.
3. Refresh the counts in this document and mark the affected stage/track status.
4. Never add a baseline entry without review. If a pattern is an accepted exception, encode the
   exception in the rule and test and document it in the relevant guide instead of leaving it in the
   debt baseline.
5. Update the source guides when a rule or exception changes, and keep this tracker linked from the
   architecture, state, and style guides.

## Completion criteria

- `legacy-baseline.txt` contains no unreviewed debt entries.
- All active Java files are formatted and listed in `java-formatting-checklist.txt` (or the checklist
  check is replaced by a formatter gate over the full source set).
- Phase packages do not import root CLI state, declare mutable static state, print/exit, or add
  unwrapped invariant throws.
- Package dependencies follow the target layer table with no new cycles.
- PR CI runs the architecture test, formatting check, compile, and full test suite on every change.

## Related

- [`architecture-boundaries.md`](./architecture-boundaries.md) — target layers and dependency rules.
- [`state-and-diagnostics.md`](./state-and-diagnostics.md) — per-run state and diagnostic flow rules.
- [`java-style.md`](./java-style.md) — formatting, imports, declarations, and naming rules.
- [`testing-and-verification.md`](./testing-and-verification.md) — test commands and focused runs.
- [`change-surface-map.md`](./change-surface-map.md) — task-to-files routing.
