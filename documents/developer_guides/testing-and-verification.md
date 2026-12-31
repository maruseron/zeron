# Testing and verification

This page covers where tests live, which test shape to use, and how to verify a change without
running the full suite for every edit.

The suite currently takes roughly **9 minutes**, so treat `mvn test` as the final gate, not the
inner loop. PR CI runs the formatting checklist check and the full test suite on `windows-latest`.

## Test layout

Tests mirror the compiler phases. Put a test next to the layer you changed.

| Package | Covers | Typical style |
| --- | --- | --- |
| `com.maruseron.zeron.scan` | Scanner and source positions | Token/span assertions |
| `com.maruseron.zeron.ast` (root tests) | Parsing and parser diagnostics | `Scanner` + `Parser` |
| `com.maruseron.zeron.analize` | Resolution, typing, flow, effects, generics | Resolve source strings, assert diagnostics or resolved types |
| `com.maruseron.zeron.compile` | Bytecode emission and execution | Compile to a temp directory, load and invoke with reflection |
| `com.maruseron.zeron.diagnostic` | Catalog, formatting, highlighting | Resource and string assertions |
| `com.maruseron.zeron.domain` | Descriptors, shape keys, Java signatures | Pure unit assertions |
| `com.maruseron.zeron.lsp` | Workspace analysis and LSP features | Temp project + protocol objects |
| `com.maruseron.zeron.runtime` | Runtime helpers (`json`, numeric values) | Direct unit tests |
| `com.maruseron.zeron.api` | Public member discovery | Catalog assertions |
| `com.maruseron.zeron.fixtures` | Java classes used by interop tests | Not tests |

Root-level tests cover the CLI, projects, the REPL, the standard library, and the formatter.

Standard-library runtime behavior lives in the Zeron suite under [`stdlib-tests/`](../../stdlib-tests/)
rather than in Java tests. See [`stdlib-suite-parity.md`](./stdlib-suite-parity.md) for the file map,
the command line, and the list of assertions that deliberately stay on the Java side.

There is no `src/test/resources` tree. Java fixtures live under `fixtures/`, canonical Zeron source
fixtures and non-source test baselines live under `src/test/fixtures/` (including the architecture
legacy baseline under `src/test/fixtures/architecture/`), and generated Zeron projects are written
to temporary directories.

`ArchitectureBoundariesTest` parses the Java source tree and fails on new architecture or state-rule
violations. It compares the current violation set with
`src/test/fixtures/architecture/legacy-baseline.txt`; remove a baseline line when the violation is
fixed.

## Three test shapes

### 1. Resolution test (fastest, most common)

Parse a source string and assert on diagnostics or resolved types. This is the default for
type-system work.

```java
final var unit = Parser.of(Scanner.from("""
        fn invalid(value: Widget?): Int = value.read();
        """).scanTokens()).parseCompilationUnit("src/main.zn");

final var result = new ResolutionService().resolveUnitsWithDiagnostics(List.of(unit));

assertEquals(1, result.errors().size());
assertEquals("ZR2013", result.errors().getFirst().code().toString());
```

Assert the code and a stable fragment of the message, not the whole sentence.

### 2. Compilation test (behavior)

Use `CompilationService` to resolve and compile, then load the generated classes and invoke them.
Assert behavior, not bytecode, unless the JVM shape is the requirement.

### 3. Bytecode inspection

When interface names, descriptors, or shape identity matter, read the generated class files or
inspect them with `javap`. See
[`generated-artifacts-and-release.md`](./generated-artifacts-and-release.md).

The bytecode-quality corpus under `src/test/fixtures/bytecode-quality` is measured by
`BytecodeQualityBaselineTest`, which compiles each canonical fixture and each generated matrix
variant from `matrix.tsv` in source and compiled standard-library modes, links every emitted
class, checks determinism, and compares the recorded metrics with `baseline.properties`. Generated
matrix sources are written to a temporary directory and are not committed. Regenerate the
baseline only with `-Dzeron.bytecode.baseline.update=true` after reviewing the metric changes.

## Running tests

```powershell
# Full suite: final gate only, ~9 minutes
.\mvnw.cmd test

# One class
.\mvnw.cmd test -Dtest=FlowTypingTest

# One method
.\mvnw.cmd test -Dtest=FlowTypingTest#refinesNullableAndAnyValuesAcrossBranches

# Several classes
.\mvnw.cmd test -Dtest=FlowTypingTest,GenericFunctionTest

# Format changed Java files and update the checklist
powershell -ExecutionPolicy Bypass -File scripts/format-changed.ps1

# Verify changed Java files are listed and formatted
powershell -ExecutionPolicy Bypass -File scripts/format-changed.ps1 -Check
```

Use `mvn` instead of `.\mvnw.cmd` if you prefer an installed Maven; use `./mvnw` on Unix-like
shells. Add `-q` to reduce Maven noise when you only need the failure. Surefire splits the run across
four forks; class-level filtering is much faster than running everything.

Editor tests are separate:

```powershell
npm --prefix editors/vscode test
```

## Running the standard-library suite

The suite is separate from Maven and needs the compiled compiler plus its dependency classpath:

```powershell
mvn -q dependency:build-classpath -Dmdep.outputFile=target/cp.txt
$classpath = "target/classes;" + (Get-Content target/cp.txt -Raw).Trim()
Remove-Item -Recurse -Force dist -ErrorAction SilentlyContinue
java -cp $classpath com.maruseron.zeron.Zeron test --manifest stdlib-tests/zeron.toml stdlib-runtime
```

It currently takes roughly 10–15 seconds and is part of `scripts/release.ps1`.

## Working directories and project-root reads

Surefire runs four forked JVMs, each in `target/test-work-<n>` so that relative output such as
`dist/` does not race between tests. Two consequences:

- Tests that write output should write relative paths or temp directories under `target/`.
- Tests that must read repository files use
  [`TestPaths`](../../src/test/java/com/maruseron/zeron/TestPaths.java), which anchors to
  `zeron.test.project.root`. Do not use `Path.of(".")` for source-tree reads.

Prefer `TemporaryFolder` or `Files.createTempDirectory(Path.of("target"), "...")` for compilation
output.

## Before generating Zeron programs

Remove `dist/` before compiling Zeron source, including tests that generate programs:

```powershell
Remove-Item -Recurse -Force dist -ErrorAction SilentlyContinue
```

Stale classes and generated shape interfaces otherwise accumulate and can make a later run read
old output. Do not delete `target/` for this cleanup; that is Maven's build directory.

## Debugging a failure

- `zeron build|run --debug` prints parser, resolver, and compiler traces.
- `zeron explain ZR####` prints the bundled explanation for a diagnostic.
- `zeron dump --stdlib <package>` prints the public standard-library API.
- `zeron fmt --check <paths>` shows formatting drift without rewriting files.
- For generated code, inspect `dist/` with `javap -classpath dist`.

## Test hygiene

- Cover both accepted and rejected forms. Invalid input is where diagnostics regress.
- Assert diagnostic codes, not formatted terminal text; formatting is tested separately.
- Keep test names descriptive of the behavior, not the implementation.
- Do not assert on absolute paths, wall-clock time, or iteration order that the code does not
  guarantee.
- Do not weaken or delete an existing assertion to make a new behavior pass. If the assertion is
  now wrong, explain why in the change.

## Verification checklist

- [ ] Focused tests for the changed layer pass.
- [ ] `mvnw.cmd compile` passes (this also reveals missing exhaustive-switch cases).
- [ ] Changed Java files pass `scripts/format-changed.ps1 -Check`.
- [ ] Architecture boundary tests pass; stale legacy baseline entries are removed when fixed.
- [ ] Formatter and diagnostic catalog tests pass if either surface changed.
- [ ] `dist/` removed before any Zeron program generation.
- [ ] Full `mvnw.cmd test` run once before declaring a compiler or resolver change done.
- [ ] `BytecodeQualityBaselineTest` passes, or a reviewed baseline update is included, when emission changes.
- [ ] Editor tests run if the grammar or extension changed.

## Agent task evaluation harness

The repository-owned agent evaluation harness under [`evaluation/`](../../evaluation/README.md) is
advisory tooling for measuring agent tasks against the installed toolchain. It is not part of the
compiler test suite and does not gate releases. See
[`agent-evaluation-harness.md`](./agent-evaluation-harness.md) for its task manifest, runner,
transcript, result schema, baseline comparison, and non-sandbox boundary.

## Related

- [`agent-evaluation-harness.md`](./agent-evaluation-harness.md)
- [`architecture-boundaries.md`](./architecture-boundaries.md)
- [`architecture-migration.md`](./architecture-migration.md)
- [`java-style.md`](./java-style.md)
- [`state-and-diagnostics.md`](./state-and-diagnostics.md)
- [`compiler-changes.md`](./compiler-changes.md)
- [`change-surface-map.md`](./change-surface-map.md)
- [`generated-artifacts-and-release.md`](./generated-artifacts-and-release.md)
