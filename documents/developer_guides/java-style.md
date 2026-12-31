# Java source conventions

These conventions are normative for Java source under `src/main/java/`,
`src/test/java/`, `src/continuation/java/`, and `evaluation/src/main/java/`. Zeron source under
`src/main/resources/stdlib/`, `sample_programs/`, and documentation examples follows
[`style-conventions.md`](./style-conventions.md) instead.

This document owns Java layout, imports, declarations, documentation, and naming. Package layers
and allowed dependencies belong to
[`architecture-boundaries.md`](./architecture-boundaries.md); per-run state, diagnostic flow, and
exception policy belong to [`state-and-diagnostics.md`](./state-and-diagnostics.md). Test layout
and verification commands belong to [`testing-and-verification.md`](./testing-and-verification.md).

Use **follow** for rules that reviewers should enforce, **prefer** for the normal choice, and
**avoid** for patterns that need a stated reason in review. Existing code predates these rules:
new code follows them, and touched code is migrated when the change is scoped. Do not reformat
unrelated lines in the same change.

## Formatting and layout

Follow these rules:

- Use UTF-8 source files with the repository's line-ending convention; do not mix line endings
  within a file.
- Indent with four spaces. Do not use tabs.
- Put opening braces on the same line as the declaration or control keyword
  (`if (...) {`, `class Name {`). Do not put a space before `)` or `;`, and do not omit the space
  before `{`.
- One statement per line. Do not chain declarations on one line.
- Keep lines at or below 100 characters where practical and never exceed 120 characters except
  for long string literals, import lines, URLs, or generated-looking data tables.
- Put one blank line between methods and between logical groups of fields. Do not leave trailing
  whitespace.
- Keep files to one primary top-level type. A file named after a type contains that type and its
  closest nested companions.

Formatting is automated with Palantir Java Format (four-space indentation, 120-column limit)
through Spotless, with explicit non-wildcard imports, `importOrder`, `removeUnusedImports`, and
`forbidWildcardImports`. Do not run a repository-wide formatter. Use the lazy checklist workflow:

- `documents/developer_guides/java-formatting-checklist.txt` lists Java files already formatted.
- Whenever you change Java, run `scripts/format-changed.ps1`. It formats changed Java files and adds
  newly formatted files to the checklist.
- Run `scripts/format-changed.ps1 -Check` (or let PR CI run it) to verify that every changed Java
  file is on the checklist and passes `spotless:check`.

Wildcard imports are not auto-fixable; replace them with explicit imports before adding a file to the
checklist.

## Imports

Follow these rules:

- Do not use wildcard imports (`import java.util.*;` or `import com.maruseron.zeron.domain.*;`).
- Do not use a fully qualified type name when the type can be imported and is used more than
  once. Never write `java.util.Set` in a file that already imports `Set`.
- Order imports in groups separated by one blank line:
  1. Project imports (`com.maruseron.zeron.*` and `zeron.*`), sorted lexicographically.
  2. Third-party imports (`org.*`, etc.), sorted lexicographically.
  3. JDK imports (`java.*`, `javax.*`), sorted lexicographically.
  4. Static imports, sorted lexicographically.

  Use explicit static imports, not static wildcard imports.
- Keep imports for removed code out of the file. Do not rely on the IDE to clean imports after a
  change; check the diff.

## Declarations and types

Follow these rules:

- Mark local variables and parameters `final` unless they are reassigned or require mutation.
  Use `final var` for a local when the initializer makes the type obvious; use an explicit type
  when the type is part of the contract, when the right-hand side is ambiguous, or for fields,
  constants, and method signatures.
- Use the narrowest visibility that works: `private` by default, package-private for
  implementation collaboration, and `public` only for cross-package entry points or shared API.
  Do not add a public member without a caller that needs it.
- Prefer records for immutable data carriers, sealed interfaces with records for closed
  variants, and enums for closed sets of constants. Do not add mutable fields to a record.
- Use pattern matching and exhaustive `switch` for sealed hierarchies. Do not add a catch-all
  `default` to a switch over a sealed type unless an open case is deliberate; missing dispatch
  should fail compilation so the compiler lists the sites to update.
- Use `switch` expressions for value selection and `switch` statements for control flow; keep
  arm bodies as expressions where they are small and readable.
- Target stable Java 25. Do not use preview features or features newer than the project's target.
- Prefer returning early over deeply nested branches, and prefer a named local over a repeated
  complex expression. Use `Optional`, empty collections, and result types where the existing API
  already uses them; do not introduce a new `null` convention.

## Documentation and comments

Follow these rules:

- Use `///` Markdown doc comments for doc comments on top-level types, cross-package API,
  service entry points, and any non-obvious contract. Use `//` for implementation notes.
- Do not add new `/** ... */` HTML-style doc blocks. When a file already uses `///` or is being
  substantially edited, migrate its existing block doc comments to `///` in the same scoped
  change; do not mix both styles in a file you are editing.
- Document what the type or method guarantees, not what the signature already says: purpose,
  receiver/ownership expectations, ordering or unit assumptions, failure modes, raised-effect
  mapping for runtime helpers, and non-obvious invariants. Keep doc comments accurate when
  behavior changes.
- Reference a ZEP (`ZEP-####`) only when the decision is not obvious from the code and the
  reference helps a maintainer find the rationale. A ZEP reference must accompany an explanation,
  not replace one.
- Do not commit commented-out code. Delete it; version history preserves it. Bare `TODO` or
  `FIXME` comments must be tied to a current workstream or ZEP; do not leave open-ended notes in
  new code.
- Keep examples in comments consistent with the current spelling and behavior; do not teach an
  older form without saying so.

## Naming

Follow these rules:

- Types, contracts, and namespaces: `PascalCase`. Methods, parameters, fields, and locals:
  `camelCase`. Constants: `SCREAMING_SNAKE_CASE`. Packages: lowercase dotted names.
- Write acronyms as words in new identifiers: `CliParser`, `LspFeatures`, `SamResolver`,
  `HktDefaultSupport`, `Json`. Do not introduce `CLIParser`, `LSPFeatures`, or `JSON`.
- Name by domain responsibility: `DeclarationResolver`, `BytecodeEmitter`, `TypeCompatibility`.
  Avoid vague names such as `Helper`, `Util`, `Manager`, or `Processor` unless the type really
  is a generic utility and cannot be named by its domain role.
- The package spelling `analize` is established; do not create an `analyze` package. See
  [`registries-and-modules.md`](./registries-and-modules.md).
- Test classes end in `Test`; helper, fixture, probe, and benchmark classes are named by their
  role, not `*Test`. Test method names describe the behavior being asserted, not the
  implementation step.

## Exceptions and output

These rules overlap [`state-and-diagnostics.md`](./state-and-diagnostics.md) and apply to all
Java code:

- Do not add message-less `throw new IllegalArgumentException();` or
  `throw new IllegalStateException();`. State the violated invariant and the offending value or
  context when it is safe to do so.
- User-facing failures in compiler or tooling code are catalogued diagnostics with a `ZR####`
  code, not runtime exceptions or printed messages.
- Do not use `System.out` or `System.err` in compiler phase packages. CLI/REPL output belongs at
  the composition boundary; LSP writes only fatal startup/protocol errors to stderr and never to
  stdout. Debug tracing goes through an explicit option or sink.

## Tests

Tests follow the same formatting and import rules. JUnit 4 is the established framework. Prefer
explicit static imports for assertions (`import static org.junit.Assert.assertEquals;`) over
qualified `Assert.assertEquals(...)` calls, and migrate a touched test file to the chosen style
when the change already edits that file. Keep shared compiler/test setup in a reusable helper
rather than adding another copy of a parse or compile helper. See
[`testing-and-verification.md`](./testing-and-verification.md) for test placement and commands.

## Fixtures and generated code

- Java interop fixture classes under `src/test/java/com/maruseron/zeron/fixtures/` mirror the
  Java APIs they bind; keep their names and signatures aligned with the fixture contract.
- Generated output under `target/` and `dist/` is not source. Never edit it, and do not reformat
  it as part of a source change.

## Review checklist

- [ ] Formatting follows the layout rules; no tabs, trailing whitespace, or unrelated reformatting.
- [ ] Imports are explicit, grouped, ordered, and free of wildcards and redundant qualified names.
- [ ] Locals and parameters are `final` unless mutated; `var` is used only for obvious local
      initializers.
- [ ] Visibility is minimal and new records/sealed types are immutable.
- [ ] New documentation uses `///`, explains contracts rather than restating signatures, and does
      not mix doc styles or leave commented-out code or bare TODOs.
- [ ] New identifiers follow the naming and requirement-acronym rules.
- [ ] No message-less runtime exception, no phase printing, and no `System.exit` outside CLI.
- [ ] Test changes follow the same style and use static assertion imports.

## Related

- [`architecture-boundaries.md`](./architecture-boundaries.md) — Java package layers and dependency rules.
- [`architecture-migration.md`](./architecture-migration.md) — migration process stages, baseline counts, and track status.
- [`state-and-diagnostics.md`](./state-and-diagnostics.md) — per-run state, diagnostics, and exceptions.
- [`style-conventions.md`](./style-conventions.md) — Zeron naming, API, and data-modeling conventions.
- [`testing-and-verification.md`](./testing-and-verification.md) — test layout and focused runs.
- [`change-surface-map.md`](./change-surface-map.md) — task-to-files routing.
