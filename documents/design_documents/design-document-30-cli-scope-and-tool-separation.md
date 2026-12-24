# CLI Scope and Tool Separation

| Field | Value |
| ----- | ----- |
| Status | Draft; Option B is the preferred direction |
| Updated | 2026-12-24 |
| Applies to | [command reference](../../guide/39-command-reference.md), [project builds](../../guide/25-configuration-releases-and-roadmap.md), [libraries](../../guide/24-libraries-and-separate-compilation.md) |

## Purpose

The `zeron` command started as the compiler front end. It now also runs projects, tests, the
formatter, the language server, the REPL, diagnostics explanations, bytecode and API-index dumps,
stdlib builds, and release packaging. This document defines a smaller scope for `zeron` and
describes how to separate the other workflows without duplicating compiler logic.

## Current scope

| Area | Current commands or options | Main owner of the behavior |
| --- | --- | --- |
| Compile and check | `build`, `--check`, `--library` | Compiler |
| Run and test | `run`, `test`, `repl`, `--script` | Compiler and runtime |
| Source tools | `fmt`, `lsp` | Compiler services |
| Diagnostics | `explain`, warning flags | Compiler services |
| Inspection | `dump`, API-index readers | Compiler and index model |
| Project and release work | `init`, `--jar-output`, `--build-stdlib` | Project and release tooling |

## Problem: command semantic exhaustion

The command set is approaching **semantic exhaustion**: command names, flags, and defaults are
being asked to carry unrelated workflows.

- A command such as `build` means a quick compile, a library build, a stdlib build, or a release
  archive depending on its flags.
- Options with the same spelling have different meanings in different commands. Help and tests
  must explain the combination matrix instead of one clear contract.
- Commands with different release cycles live in the same executable. Release packaging changes
  can force a compiler CLI release, and compiler changes can alter release output.
- Advanced inspection commands are visible to new users even though they serve library authors
  and compiler debugging.
- The line between "compiler behavior" and "project policy" is unclear. Dependency resolution,
  packaging layout, and release naming are project rules, not language rules.

This is not mainly a problem of command count. It is a problem of mixed ownership. Each command
should have one clear job and one set of concepts.

## Principles

1. **`zeron` owns language behavior.** It compiles, checks, runs, tests, formats, and serves
   editor requests through compiler services.
2. **Other tools own project and release policy.** They call the compiler and read its outputs.
   They do not reimplement parsing, type checking, or bytecode generation.
3. **Advanced inspection is read-only and separate.** Inspector tools read class files and API
   indexes. They do not change compiler results.
4. **One implementation per operation.** A side tool calls shared library code or compiler
   commands. It does not keep a second copy of an algorithm.
5. **Default help stays small.** Advanced workflows are documented separately and do not crowd
   the normal build-run-test path.

## Recommended boundary

### Core: `zeron`

Keep these user workflows in the main command:

- `build`, `run`, `test`, and `check` (whether `check` is a command or a `build` option can be
  decided later).
- `fmt` and `lsp`, because editors need them and they depend directly on compiler services.
- `repl` and `--script` for direct program execution.
- `explain`, `version`, and `help`.
- Compiler inputs: manifest, source root, entry, library mode, Java classpath, stdlib location,
  warning policy, and debug output.

Move or remove these from the default surface:

- `init` and project scaffolding.
- Release archives, packaging layout, and publish steps.
- Stdlib distribution builds. The compiler still accepts a prebuilt stdlib; building and
  shipping one belongs to project tooling.
- Dependency and lockfile management.
- Bytecode dumps and API-index inspection.

### Side tool: project workflow

A separate tool, working name **`zeron-project`**, owns:

- Project creation and scaffolding.
- Dependency declaration, resolution, and lockfiles.
- Package building, release archives, and publishing.
- Standard-library distribution builds.

It uses the compiler as a service or calls `zeron build` with a defined output contract. Project
policy such as archive names, directory layout, and version tags lives here.

### Side tool: inspection

A separate tool, working name **`zeron-inspect`**, owns:

- API-index inspection for compiled libraries.
- Bytecode dumps and generated-member reports.
- Future read-only views such as shape tables or dependency summaries.

It reads the same binary formats and metadata as the compiler. It has no write path into compiler
state.

## Alternatives

### Option A: Keep one executable, hide advanced commands

Keep everything in `zeron`, but move advanced commands under a namespace such as
`zeron tool ...` and hide them from default help.

- Pro: one install and one release.
- Con: release and package policy still share the compiler executable and release cycle.
- Good as a short transition, not as the final boundary.

### Option B: Three executables with shared compiler services (preferred)

Split into `zeron` (core), `zeron-project` (project and release), and `zeron-inspect`
(inspection). All three use shared compiler and format libraries.

- Pro: clear ownership and separate release cycles.
- Pro: small default help and fewer flag combinations.
- Con: installation and documentation must explain three commands.
- Preferred direction. Make the side tools easy to find from `zeron help`, and keep the shared
  boundary small so the tools do not drift apart.

### Option C: Thin compiler plus external plugins

Expose stable compiler interfaces and let separate tools provide all project and inspection
workflows.

- Pro: maximum separation.
- Con: needs a stable plugin contract and versioning before the language has stabilized.
- Defer until the compiler service boundary is stable.

## Staged path

1. Document the core command contract and mark experimental or advanced options.
2. Hide advanced commands under a temporary `zeron tool` namespace and remove them from default
   help.
3. Move project/release code behind a shared library and expose `zeron-project`.
4. Move inspection code behind a shared library and expose `zeron-inspect`.
5. Keep only compatibility shims for one transition period, then remove them.

## Non-goals

- Changing Zeron language semantics or bytecode behavior.
- Adding a package registry or dependency protocol in this document.
- Requiring plugins before the core command boundary is stable.
- Making the side tools reimplement compiler rules.

## Open questions

- Should `fmt` and `lsp` stay in `zeron` long-term, or become a separate editor tool?
- Should `init` be a small built-in scaffold or fully owned by `zeron-project`?
- Which release commands need to stay available in CI images that ship only `zeron`?
- What stable output contract should the compiler expose to project and inspection tools?
