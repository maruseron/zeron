# Bytecode inspector
<- [Previous: Formatting and diagnostics](29-formatting-and-diagnostics.md) | [Guide index](README.md) | [Next: The REPL in depth](49-the-repl-in-depth.md) ->

`zeron dump bytecode` shows compiled classes as structured data, with Zeron classifications and
source mapping where metadata exists. It reads class files structurally with the JDK class-file
API. It never loads, initializes, or invokes the inspected classes, and it does not attach an
agent.

```text
zeron dump bytecode <class-file|directory|jar> [--class <binary-name>] [--method <name>]
                    [--json] [--show-hidden]
```

`bytecode` is a subcommand of `dump`. To inspect a path literally named `bytecode`, write
`./bytecode` so the existing `zeron dump <api-index|class-directory|library.jar>` form still
applies.

The target can be one class file, a class directory, or a library JAR. The command works without a
project. When a project manifest or Zeron API index is available, the inspector uses it to improve
Zeron mapping; otherwise the structural record is still shown and mapping is marked unavailable.

- `--class <binary-name>` selects one JVM binary name such as `pkg.Outer$Nested`. Without it, all
  classes in the target are inspected in deterministic binary-name order.
- `--method <name>` filters by JVM method name across the selected classes. Every matching overload
  is shown with its descriptor; the inspector never selects one silently.
- `--show-hidden` includes default-hidden compiler plumbing. There is no separate
  `--show-synthetic` option.
- `--json` prints the JSON document instead of text.

Successful output goes to standard output. Invocation, I/O, and malformed-input errors go to
standard error with a nonzero exit status. Output has no timestamps, uses stable ordering, and
uses `/` in paths on every platform.

## Classification

Classifications are a closed vocabulary for classification version 1. Unknown future values
should be ignored where possible. The inspector hides a member by default only when its
classification is in the default noise set. Declared members, explicitly Zeron-mapped members,
generated property accessors, data-class generated methods, and all unrecognized members stay
visible.

| Classification | Default | Meaning |
| --- | --- | --- |
| `declared_member` | visible | Source-declared class, member, or generated source-corresponding member such as data-class methods. |
| `property_accessor` | visible | Generated `$zeron$get$`, `$zeron$set$`, or `$zeron$property$` property accessor or backing field. |
| `unrecognized` | visible | A member or class the inspector does not recognize; it is never hidden or relabeled as compiler noise. |
| `synthetic_helper` | hidden | Synthetic helpers, and generated initialization, singleton, effect, or pattern-helper scaffolding. |
| `bridge_method` | hidden | JVM bridge methods. |
| `function_shape_interface` | hidden | Generated `zeron.runtime.Lambda$...` function-shape interfaces. |
| `function_shape_adapter` | hidden | Generated `$adapter$` and `$nullableAdapter$` methods. |
| `lambda_body` | hidden | Generated `$lambda$...` methods and `$zeron$capture$...` fields. |
| `witness_interface` | hidden | Generated witness interfaces. |
| `witness_class` | hidden | Generated witness classes, defaults holders, and witness/default helper methods. |
| `evidence_dictionary` | hidden | Generated evidence-dictionary classes or fields. |
| `bootstrap_support` | hidden | Generated bootstrap, constant-support, and template-factory classes or methods. |
| `nestmate_accessor` | hidden | Synthetic nestmate accessors such as `$zeron$lambda$read$`, `$zeron$lambda$write$`, and `$zeron$lambda$call$`. |

Hidden counts report a total, class and member totals, and counts by category in deterministic
order. They are present even for hidden entries omitted from the default view, so the effect of
`--show-hidden` is discoverable.

## Source mapping

Mapping uses only existing metadata:

- class-file `SourceFile`, `LineNumberTable`, and `LocalVariableTable` attributes;
- project manifest, project analysis catalog, and Zeron API-index metadata when available.

The inspector never infers a Zeron declaration from a generated name alone. Mapping degrades
explicitly and partially:

| `mapping.status` | `mapping.detail` | Meaning |
| --- | --- | --- |
| `declaration` | `declaration_span` | A Zeron declaration and source range map to the class or member. `origin` is `project_catalog`. |
| `catalog` | `catalog_metadata` | A declaration name maps from Zeron API-index or catalog metadata without a source range. `origin` is `catalog`. |
| `line` | `line_only` | Existing class-file debug metadata gives a source file and line only, not a Zeron declaration range. `origin` is `classfile_debug`. |
| `unavailable` | `unavailable` | No mapping exists. The structural record is still shown. |

Mapping fields in JSON are `status`, `detail`, `available`, `declaration`, `sourceUri`, `range`,
`line`, `origin`, and `sourceType`. `range` is an object with `start` and `end`, each carrying
`line`, `column`, and `offset`, or `null` when no source range exists.

## JSON output

JSON output is an independently versioned document. `schemaVersion` identifies the document
contract and is `1`; `classificationVersion` identifies the classification vocabulary and default
hidden set and is `1`. Adding a lowering category or changing the default hidden set bumps
`classificationVersion`. The schema version changes only when fields, types, or field meanings
change.

The top-level fields are:

- `schemaVersion`, `classificationVersion`;
- `target`: `kind` (`class-file`, `directory`, or `jar`) and normalized `path`;
- `filters`: `class`, `method`, and `showHidden`;
- `summary`: class, field, and method totals with shown and hidden counts;
- `hidden`: `total`, `classes`, `members`, and ordered `counts` entries (`category`, `count`);
- `classes`: visible class records in binary-name order, expanded when `--show-hidden` is set.

Each class record contains `name`, `binaryName`, `internalName`, `flags`, `access`,
`majorVersion`, `minorVersion`, `superclass`, `interfaces`, `sourceFile`, `signature`,
`deprecated`, `nestHost`, `nestMembers`, `enclosingMethod`, `innerClasses`,
`permittedSubclasses`, `annotations`, `bootstrapMethods`, `recordComponents`, `classification`,
`hidden`, `mapping`, and `fields` and `methods`. Field records add `descriptor`, `constantValue`,
and field annotations and mapping. Method records add `descriptor`, `exceptions`, `parameters`,
`defaultValue`, `maxStack`, `maxLocals`, `codeLength`, decoded `instructions` with resolved
operands and metadata details, `lineNumbers`, `localVariables`, `exceptionHandlers`, annotations,
and mapping.

The text view is deterministic and concise. It omits verbose per-instruction details that are
available in JSON, while still showing class structure, classifications, mapping, fields, methods,
debug metadata, and bytecode instructions.

<- [Previous: Formatting and diagnostics](29-formatting-and-diagnostics.md) | [Guide index](README.md) | [Next: The REPL in depth](49-the-repl-in-depth.md) ->
