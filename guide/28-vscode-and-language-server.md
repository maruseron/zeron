# VS Code and the language server
<- [Previous: Testing with zeron.test](42-testing.md) | [Guide index](README.md) | [Next: Formatting and diagnostics](29-formatting-and-diagnostics.md) ->

The Zeron VS Code extension combines TextMate syntax highlighting with compiler-backed language
features. The language server provides diagnostics, completion, hover information, signature help,
definition navigation, and quick fixes for missing contract and witness members and unqualified sum
cases. Definitions in bundled
standard-library sources open in read-only virtual documents; project source files remain editable.

## Requirements

- For a source checkout, install JDK 25 or later and run `mvn compile`.
- Otherwise, install a Zeron 0.3.0 or later distribution and make `zeron` available on `PATH`.
- Open one Zeron project folder containing its `zeron.toml` manifest.

The extension prefers compiled classes from a Zeron checkout's `target/classes`, with runtime
dependencies from `target/dependency`. It searches the workspace folder and its parents. If no local
build is found, it starts `zeron lsp` from `PATH`. The language server currently supports one
project per VS Code workspace, not a multi-root workspace.

## Declaration documentation

Write consecutive `///` comments immediately before a declaration to show Markdown documentation
in hover:

```zeron
/// Parses a value without converting through Float.
public fn parseExact(value: String): Rational;
```

Place the comments before visibility or other declaration modifiers. A blank line or ordinary
comment breaks the documentation group. Hover shows documentation for declarations in the current
source and for public declarations loaded from compiled libraries. Private documentation is
available only while working from source; it is not included in compiled-library metadata. The
formatter preserves documentation comments.

## Hover presentation

Hover shows a declaration's documentation, type, and signature. Signatures carry parameter names from
the source declaration, including declarations loaded from compiled libraries. Type parameters show
their constraints at their declaration and at uses, for
example `type parameter T: Comparable<T> admits nullable`; a value whose type mentions a type parameter
lists the same information after its type. A model value is described by its declared contract, for
example `model UserSql: SqlModel<User>`, followed by its contract assignments and property mappings;
the compiler-generated implementation class is hidden because its name is not usable in source.
A type's evidence is listed under `**Evidence:**` as a `zeron-hover` fence. Standard contracts that
nearly every type carries (`Decode`, `Encode`, `Codec`, `Shape`, `Display`, `Eq`, `Hashable`,
`Comparable`, `Main`, and the arithmetic and index-operator contracts) collapse into a `+N more`
details block, while the other witnesses visible from the current file stay in the open fence, so a
hover still says that a type is a `List` or a `Monad` directly.
Nominal types use simple names throughout hover. A type or signature that does not fit a comfortable
line breaks at its first generic argument list or parameter list and lists one item per line. A
hover over a reference ends with a `Go to definition` link to the declaration that definition
navigation resolves, including Java and external declarations. Hovering a match case name describes
the sum case selected for the scrutinee and navigates to its declaration, even when a type with the
same name is visible in the project. Hovering the closing parenthesis of a call whose callee is a
function-valued expression, such as `makeCallback()(21)`, describes the invokable function value.

## Signature help

While writing a call, the language server shows the callable's parameter list and highlights the
argument at the cursor. It works for named functions, member calls, function-valued expression
calls, and safe invocation with `?.()`. Parentheses and commas trigger the request, and nested calls
are tracked independently.

## Java and external bindings

Hover and completion follow the same Java interop boundary the compiler resolves. A qualified Java
type shows its binary name and supported members; a member shows its Java signature and checked
exceptions, plus the Zeron external facade binding when one exposes it. Completion after a facade
type or value offers only the members that facade declares, since the resolver rejects the rest.

Definition on a Zeron external function or facade member opens that Zeron declaration. A direct Java
reference opens its Java source from the running JDK's `lib/src.zip`, from a `<name>-sources.jar`
beside a `java-classpath` JAR, from `[dependencies].java-sources`, or from a configured
`[dependencies].java-build-sources` directory. The language server also adds an existing generated
`<target-output>/java` directory to its Java analysis classpath, so locally compiled Java types
resolve after a build without listing that directory in `java-classpath`. Opening a workspace does
not compile Java sources. Archived sources open from a temporary cache with their original line
positions; without source it falls back to the external declaration, or reports no target. See
[Java interoperability](23-java-interoperability.md).

## Import completion and compiled libraries

Completion after `import` lists the public declarations of project packages and compiled libraries,
including the compiled standard library. Hover and completion describe catalog types with their
declaration kind and generic constraints, and definition on a bundled standard-library type opens
its bundled source declaration even when the project uses `stdlib = "compiled"`.

A bundled source opened this way is a read-only preview, but it still behaves like a source file
for queries: hover, completion, signature help, and definition work inside it, including navigation
to imports and members declared in other standard-library files. Edits are ignored because the
analyzed library unit comes from the bundled source.

Preview navigation works with both `stdlib = "source"` and `stdlib = "compiled"`. With a compiled
library, the definition opens the installed sources, the parsed sources still back hover and
definition inside the preview, and signature help is limited because the compiled library supplies
the call-site types.

Hover also shows `scoped` where the source declares it: on scoped methods, parameters, and results,
and on `this` inside a scoped method, so a sealed receiver's capabilities are visible at the use
site.

## Try the extension from a source checkout

From the repository root, install the extension's dependency and open a sample project in an
Extension Development Host:

```powershell
npm --prefix editors/vscode install
code --extensionDevelopmentPath=editors/vscode sample_programs/list_monad
```

The sample folder is a project with a manifest, so the language server can load its project
configuration. From a source checkout, run `mvn compile` after changing compiler sources to refresh
the local server. To use a different Zeron executable, set the VS Code setting
`zeron.server.path` to its command or path, then reload the window. The extension appends the `lsp`
subcommand itself.

## Troubleshooting

If language features do not start, check that the workspace root contains a valid `zeron.toml`,
that the local Maven build completed or the configured executable can be launched, and that Java is
available. Open the
**Zeron Language Server** output channel for startup errors. Syntax highlighting remains available
even when the server is missing or cannot start. If you opened a multi-root workspace, open the
Zeron project as the single workspace folder instead.

The extension does not currently provide formatting or refactoring features. Use the CLI formatter
described in [Formatting and diagnostics](29-formatting-and-diagnostics.md).

For extension-specific details, see the
[VS Code extension README](../editors/vscode/README.md).

<- [Previous: Testing with zeron.test](42-testing.md) | [Guide index](README.md) | [Next: Formatting and diagnostics](29-formatting-and-diagnostics.md) ->
