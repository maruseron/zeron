package com.maruseron.zeron.cli;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Shared command, option, and manifest-schema metadata. Runtime help and the generated reference
 * chapters both render from this description so adding a flag or manifest key cannot leave the
 * checked-in documentation silently stale.
 */
final class CliMetadata {
    private CliMetadata() {}

    record Command(String name, String synopsis, String summary, List<String> optionNames, String details) {
        Command {
            optionNames = List.copyOf(optionNames);
        }
    }

    record Option(
            String name,
            String shortName,
            String valuePlaceholder,
            Set<String> commands,
            String summary,
            String details) {
        Option {
            commands = Set.copyOf(commands);
            if (shortName == null) shortName = "";
        }

        String synopsis() {
            final var flag = name + (valuePlaceholder.isEmpty() ? "" : " <" + valuePlaceholder + ">");
            return shortName.isEmpty() ? flag : flag + ", " + shortName;
        }
    }

    record ManifestTable(String name, String summary, List<ManifestKey> keys) {
        ManifestTable {
            keys = List.copyOf(keys);
        }
    }

    record ManifestKey(
            String table,
            String name,
            String type,
            String defaultValue,
            String required,
            String description,
            String constraints) {}

    static final List<Command> COMMANDS = List.of(
            new Command(
                    "version",
                    "zeron version",
                    "Print the running Zeron distribution version.",
                    List.of(),
                    "The alias 'zeron --version' has the same behavior."),
            new Command(
                    "repl",
                    "zeron repl [--script <file>] [--debug]",
                    "Start the interactive REPL or execute a transcript.",
                    List.of("--script", "--debug"),
                    "With no arguments, 'zeron' starts the same prompt. With --script, reads a "
                            + "transcript file, executes its inputs, suppresses prompts and color, and does "
                            + "not compare expected output. It exits 0 when every submission is accepted, "
                            + "1 when a submission is rejected or its evaluation fails, and 2 for usage, "
                            + "transcript-format, or execution-agent startup failure. Transcript lines "
                            + "beginning with '>' start a submission, '...' continues one, '#' is a comment, "
                            + "and other lines are treated as expected output and ignored."),
            new Command(
                    "init",
                    "zeron init",
                    "Create a starter manifest and entry source.",
                    List.of(),
                    "Writes zeron.toml and src/main.zn in the current directory and refuses "
                            + "to overwrite either file."),
            new Command(
                    "build",
                    "zeron build [<target>] [options]",
                    "Compile the selected project target without launching it.",
                    List.of(
                            "--manifest",
                            "--debug",
                            "--deny-warnings",
                            "--no-deny-warnings",
                            "--no-warnings",
                            "--lint",
                            "--diagnostics"),
                    "With no target name, selects [project].default-target, or the implicit project target "
                            + "described by [project].entry and [project].output."),
            new Command(
                    "run",
                    "zeron run [<target>] [options]",
                    "Compile and launch the selected project target.",
                    List.of(
                            "--manifest",
                            "--debug",
                            "--deny-warnings",
                            "--no-deny-warnings",
                            "--no-warnings",
                            "--lint",
                            "--diagnostics"),
                    "Uses the same target resolution and warning policy as 'zeron build', then launches the "
                            + "generated main class from that target's output directory."),
            new Command(
                    "test",
                    "zeron test [<target>] [options]",
                    "Build and run the selected test target's generated runner.",
                    List.of(
                            "--manifest",
                            "--debug",
                            "--deny-warnings",
                            "--no-deny-warnings",
                            "--no-warnings",
                            "--lint",
                            "--filter",
                            "--list",
                            "--fail-fast",
                            "--diagnostics",
                            "--report"),
                    "Selects a target with kind = \"test\", or synthesizes an implicit test target when "
                            + "none exists. The generated runner reports each test and exits with its status. "
                            + "Tests marked @CompileFailure run through the host compiler after the runner."),
            new Command(
                    "check",
                    "zeron check [--manifest <file>] [--diagnostics json] [--deny-warnings | --no-deny-warnings] [--no-warnings] [<file> | -]",
                    "Check one source file or standard input through the compiler front end.",
                    List.of("--manifest", "--diagnostics", "--deny-warnings", "--no-deny-warnings", "--no-warnings"),
                    "Analyzes the target and its dependency closure without writing bytecode, generated "
                            + "sources, API indexes, or reports. Without --manifest, the nearest zeron.toml is "
                            + "found by walking up from the checked file's directory or, for standard input, the "
                            + "current directory. A named file without a manifest is checked standalone with the "
                            + "standard library and relative imports; standard input requires a project manifest "
                            + "or project root. Human and JSON diagnostics go to standard error, standard output "
                            + "stays empty, and exit status is 0 without errors, 1 with errors or denied warnings, "
                            + "and 2 for invocation, manifest, or I/O errors."),
            new Command(
                    "fmt",
                    "zeron fmt [--check] [<file-or-directory>...]",
                    "Format selected sources or the project's source roots.",
                    List.of("--check"),
                    "With no paths, discovers .zn files under the source roots in ./zeron.toml."),
            new Command(
                    "lsp",
                    "zeron lsp [--manifest <file>] [--stdio] [--debug]",
                    "Start the language server over stdio.",
                    List.of("--manifest", "--stdio", "--debug"),
                    "Does not take a target; analysis and formatting use the project-wide source set."),
            new Command(
                    "explain",
                    "zeron explain [--json] <ZR0000>",
                    "Print the bundled explanation for a diagnostic code.",
                    List.of("--json"),
                    "With --json, prints an independently versioned JSON document carrying code, title, "
                            + "summary, body, and relatedCodes. Human output is unchanged without the flag."),
            new Command(
                    "dump",
                    "zeron dump [--compact] <api-index|class-directory|library.jar>\n"
                            + "       zeron dump --stdlib [--compact] [package]\n"
                            + "       zeron dump bytecode <class-file|directory|jar> [--class <binary-name>] "
                            + "[--method <name>] [--json] [--show-hidden]",
                    "Print a public API index or inspect JVM class files.",
                    List.of("--stdlib", "--compact", "--class", "--method", "--json", "--show-hidden"),
                    "The optional --stdlib package filter accepts a dot-separated package name. "
                            + "--compact omits JVM owner and initialization owner details. The bytecode subcommand "
                            + "reads class files structurally without loading them, hides recognized compiler "
                            + "plumbing by default, and reports hidden counts; use --show-hidden to expand them. "
                            + "A literal path named bytecode is disambiguated as ./bytecode."),
            new Command("help", "zeron help [command|option]", "Show command and option help.", List.of(), ""));

    static final List<Option> OPTIONS = List.of(
            new Option(
                    "--manifest",
                    "",
                    "file",
                    Set.of("build", "run", "test", "lsp", "check"),
                    "Select the project manifest.",
                    "Defaults to zeron.toml in the current directory for build, run, test, and lsp. For "
                            + "check, the nearest zeron.toml is found by walking up from the checked file's "
                            + "directory or, for standard input, the current directory. Paths inside the manifest "
                            + "resolve relative to the manifest file."),
            new Option(
                    "--debug",
                    "-d",
                    "",
                    Set.of("build", "run", "test", "lsp", "repl"),
                    "Print compiler traces.",
                    "Writes parser, resolver, and compiler traces to stderr. The short alias is -d."),
            new Option(
                    "--deny-warnings",
                    "",
                    "",
                    Set.of("build", "run", "test", "check"),
                    "Treat reported warnings as a failed build.",
                    "Reports warnings normally, then fails after the stage completes when any warning was "
                            + "produced. Overrides [build].deny-warnings and a target's deny-warnings setting."),
            new Option(
                    "--no-deny-warnings",
                    "",
                    "",
                    Set.of("build", "run", "test", "check"),
                    "Allow warnings without failing the build.",
                    "Overrides [build].deny-warnings and a target's deny-warnings setting. Cannot be combined "
                            + "with --deny-warnings."),
            new Option(
                    "--no-warnings",
                    "",
                    "",
                    Set.of("build", "run", "test", "check"),
                    "Hide warning diagnostics.",
                    "Errors still print, and collected warnings still participate in --deny-warnings. "
                            + "Deny-level lints are errors and remain visible."),
            new Option(
                    "--lint",
                    "",
                    "rule|group=level",
                    Set.of("build", "run", "test"),
                    "Override one lint rule or group level.",
                    "Repeatable. The left side is a known ZR#### lint code or a group name "
                            + "(correctness, stylistic, pedantic); the right side is allow, warn, or deny. A "
                            + "command-line override outranks target and project configuration. Duplicate keys, "
                            + "unknown codes, unknown groups, and invalid levels are usage errors. Standalone "
                            + "compilation accepts the same option."),
            new Option(
                    "--script",
                    "",
                    "file",
                    Set.of("repl"),
                    "Execute a REPL transcript instead of reading the terminal.",
                    "The transcript format uses '>' input lines, '...' continuation lines, '#' "
                            + "comments, and ignores other lines as expected output. Prompts and color are "
                            + "suppressed, and expected output is not compared. See guide/49-the-repl-in-depth.md."),
            new Option(
                    "--root",
                    "",
                    "dir",
                    Set.of(),
                    "Add a standalone project source root.",
                    "Repeatable. Standalone project compilation requires both --root and --entry."),
            new Option(
                    "--entry",
                    "",
                    "source.zn",
                    Set.of(),
                    "Select the standalone project entry source.",
                    "Resolved relative to the first --root."),
            new Option(
                    "--library",
                    "",
                    "path",
                    Set.of(),
                    "Add a Zeron library directory or JAR.",
                    "Repeatable. Project builds configure libraries in zeron.toml instead."),
            new Option(
                    "--java-classpath",
                    "",
                    "path",
                    Set.of(),
                    "Add a Java class directory or JAR.",
                    "Repeatable. Project builds configure Java roots in zeron.toml instead."),
            new Option(
                    "--stdlib",
                    "",
                    "source|compiled",
                    Set.of(),
                    "Select the standard-library mode for direct compilation.",
                    "Project builds select this in [platform].stdlib instead. With 'zeron dump --stdlib', "
                            + "the same flag prints the bundled index; an optional package name filters its output."),
            new Option(
                    "--jar-output",
                    "",
                    "file.jar",
                    Set.of(),
                    "Package compiler output as a Zeron library JAR.",
                    "Also accepted with --build-stdlib."),
            new Option(
                    "--build-stdlib",
                    "",
                    "dir",
                    Set.of(),
                    "Compile the bundled standard library.",
                    "Writes a class directory and optionally packages it with --jar-output."),
            new Option(
                    "--stdio",
                    "",
                    "",
                    Set.of("lsp"),
                    "Use the default stdio transport.",
                    "Explicitly selects the transport used by language clients."),
            new Option(
                    "--check",
                    "",
                    "",
                    Set.of("fmt"),
                    "Report formatting differences without modifying files.",
                    "The command exits unsuccessfully when a selected file differs from canonical style."),
            new Option(
                    "--filter",
                    "",
                    "pattern",
                    Set.of("test"),
                    "Run only tests whose fully qualified name contains the pattern.",
                    "Applies to ordinary and compile-failure tests. Matching is a plain substring test, "
                            + "so a package or namespace selects every test in that group. Put a file's tests in "
                            + "a file-local namespace to select that file by name."),
            new Option(
                    "--list",
                    "",
                    "",
                    Set.of("test"),
                    "Print the discovered tests without running them.",
                    "Marks ignored tests and compile-failure tests, then prints the discovered total."),
            new Option(
                    "--report",
                    "",
                    "path|-",
                    Set.of("test"),
                    "Write the versioned JSON test report to a file, or to standard output with '-'.",
                    "With '-', human progress lines move to standard error so standard output carries "
                            + "only the report. The report replaces an existing file atomically."),
            new Option(
                    "--diagnostics",
                    "",
                    "json",
                    Set.of("build", "check", "run", "test"),
                    "Emit compiler diagnostics as a versioned JSON document on standard error.",
                    "Suppresses human-formatted diagnostics and keeps exit status unchanged. Only 'json' "
                            + "is accepted in this version; the document is emitted on every normal completion, "
                            + "including with an empty diagnostics array. For 'zeron check', standard output stays "
                            + "empty and the document's command is 'check'."),
            new Option(
                    "--json",
                    "",
                    "",
                    Set.of("explain", "dump"),
                    "Emit a machine-readable explanation or bytecode document.",
                    "For explain, prints an independently versioned JSON document on standard output with "
                            + "schemaVersion, code, title, summary, body, and relatedCodes. For dump bytecode, "
                            + "prints the versioned bytecode document instead of text. Human output is unchanged "
                            + "without the flag."),
            new Option(
                    "--class",
                    "",
                    "binary-name",
                    Set.of("dump"),
                    "Select one class by JVM binary name.",
                    "Applies to dump bytecode. Names use the form pkg.Outer$Nested; without this option all "
                            + "classes in the target are inspected in deterministic binary-name order."),
            new Option(
                    "--method",
                    "",
                    "name",
                    Set.of("dump"),
                    "Filter bytecode members by JVM method name.",
                    "Applies to dump bytecode across every selected class. All matching overloads are shown "
                            + "with their descriptors; no overload is silently selected."),
            new Option(
                    "--show-hidden",
                    "",
                    "",
                    Set.of("dump"),
                    "Expand default-hidden generated bytecode members.",
                    "Applies to dump bytecode. Includes synthetic helpers, bridges, shape adapters, lambda "
                            + "bodies, witness and evidence scaffolding, bootstrap support, and nestmate accessors."),
            new Option(
                    "--fail-fast",
                    "",
                    "",
                    Set.of("test"),
                    "Stop after the first failing test.",
                    "Remaining ordinary tests are skipped, and a runner failure also skips the "
                            + "compile-failure phase."));

    static final List<ManifestTable> MANIFEST_TABLES = List.of(
            new ManifestTable(
                    "project",
                    "Project-wide source and output configuration.",
                    List.of(
                            new ManifestKey(
                                    "project",
                                    "entry",
                                    "string",
                                    "none",
                                    "required unless default-target supplies an entry through a target",
                                    "Entry source whose main is compiled and launched by the implicit project target.",
                                    "Must have a .zn extension and be under a configured source root."),
                            new ManifestKey(
                                    "project",
                                    "source-roots",
                                    "array of strings",
                                    "none",
                                    "required",
                                    "Directories included in the project source universe.",
                                    "At least one directory. Paths resolve relative to the manifest."),
                            new ManifestKey(
                                    "project",
                                    "output",
                                    "string",
                                    "dist",
                                    "optional",
                                    "Default generated-program directory and parent for named target outputs.",
                                    "Paths resolve relative to the manifest."),
                            new ManifestKey(
                                    "project",
                                    "default-target",
                                    "string",
                                    "none",
                                    "optional",
                                    "Target selected by build and run when no positional target is supplied.",
                                    "Must name an existing [targets.<name>] entry."),
                            new ManifestKey(
                                    "project",
                                    "test-roots",
                                    "array of strings",
                                    "[\"tests\"]",
                                    "optional",
                                    "Directories containing test sources compiled only by test targets.",
                                    "Must not overlap a source root."))),
            new ManifestTable(
                    "platform",
                    "Runtime platform configuration.",
                    List.of(new ManifestKey(
                            "platform",
                            "stdlib",
                            "string",
                            "automatic",
                            "optional",
                            "Standard-library mode.",
                            "One of source or compiled. Compiled never falls back silently."))),
            new ManifestTable(
                    "dependencies",
                    "Project-wide dependency roots.",
                    List.of(
                            new ManifestKey(
                                    "dependencies",
                                    "zeron-libraries",
                                    "array of strings",
                                    "[]",
                                    "optional",
                                    "Zeron library directories or JARs.",
                                    "Paths resolve relative to the manifest."),
                            new ManifestKey(
                                    "dependencies",
                                    "java-classpath",
                                    "array of strings",
                                    "[]",
                                    "optional",
                                    "Java class directories or JARs used for resolution and execution.",
                                    "Paths resolve relative to the manifest."),
                            new ManifestKey(
                                    "dependencies",
                                    "java-build-sources",
                                    "array of strings",
                                    "[]",
                                    "optional",
                                    "Project-local Java source directories compiled by manifest project builds.",
                                    "Each entry must be an existing directory and must not overlap a target output directory. Paths resolve relative to the manifest."),
                            new ManifestKey(
                                    "dependencies",
                                    "java-sources",
                                    "array of strings",
                                    "[]",
                                    "optional",
                                    "Attached Java source directories for editor navigation.",
                                    "Does not affect compilation. Paths resolve relative to the manifest."))),
            new ManifestTable(
                    "build",
                    "Typed compiler policy shared by all targets.",
                    List.of(
                            new ManifestKey(
                                    "build",
                                    "deny-warnings",
                                    "boolean",
                                    "false",
                                    "optional",
                                    "Treat reported warnings as a failed build after the stage completes.",
                                    "A target may override this setting; command-line options override both."),
                            new ManifestKey(
                                    "build",
                                    "match-dispatch",
                                    "string",
                                    "auto",
                                    "optional",
                                    "Select the match-dispatch lowering: auto, chain, or type-switch.",
                                    "auto lowers eligible unguarded matches to the bootstrapped direct "
                                            + "form and keeps the chain otherwise; chain forces the chain "
                                            + "and type-switch forces both bootstrapped forms."))),
            new ManifestTable(
                    "targets.<name>",
                    "Named application or test targets.",
                    List.of(
                            new ManifestKey(
                                    "targets.<name>",
                                    "kind",
                                    "string",
                                    "application",
                                    "optional",
                                    "Target kind: application or test.",
                                    "Test targets require test roots and forbid entry."),
                            new ManifestKey(
                                    "targets.<name>",
                                    "entry",
                                    "string",
                                    "[project].entry",
                                    "optional",
                                    "Entry source for an application target.",
                                    "Must have a .zn extension and be under a configured source root."),
                            new ManifestKey(
                                    "targets.<name>",
                                    "output",
                                    "string",
                                    "<project.output>/<name>",
                                    "optional",
                                    "Generated-program directory for this target.",
                                    "Effective target outputs must be distinct after normalization."),
                            new ManifestKey(
                                    "targets.<name>",
                                    "deny-warnings",
                                    "boolean",
                                    "[build].deny-warnings",
                                    "optional",
                                    "Per-target warning policy.",
                                    "Command-line options take precedence."),
                            new ManifestKey(
                                    "targets.<name>",
                                    "compile-failure-roots",
                                    "array of strings",
                                    "[]",
                                    "optional",
                                    "Directories holding deliberately invalid @CompileFailure fixtures.",
                                    "Only valid on a test target, and must not overlap a project source root."))),
            new ManifestTable(
                    "lints",
                    "Project-wide lint levels.",
                    List.of(
                            new ManifestKey(
                                    "lints",
                                    "correctness",
                                    "string",
                                    "rule default",
                                    "optional",
                                    "Default level for correctness rules without a specific rule entry.",
                                    "One of allow, warn, or deny."),
                            new ManifestKey(
                                    "lints",
                                    "stylistic",
                                    "string",
                                    "rule default",
                                    "optional",
                                    "Default level for stylistic rules without a specific rule entry.",
                                    "One of allow, warn, or deny."),
                            new ManifestKey(
                                    "lints",
                                    "pedantic",
                                    "string",
                                    "rule default",
                                    "optional",
                                    "Default level for pedantic rules without a specific rule entry.",
                                    "One of allow, warn, or deny."),
                            new ManifestKey(
                                    "lints",
                                    "rules.<ZR####>",
                                    "string",
                                    "rule default",
                                    "optional",
                                    "Per-rule lint level, for example [lints.rules] ZR3011 = \"warn\".",
                                    "The code must name a lint in this compiler; one of allow, warn, or deny."))),
            new ManifestTable(
                    "targets.<name>.lints",
                    "Per-target lint level overrides.",
                    List.of(
                            new ManifestKey(
                                    "targets.<name>.lints",
                                    "correctness",
                                    "string",
                                    "[lints].correctness",
                                    "optional",
                                    "Target-wide default for correctness rules.",
                                    "Outranks a project rule entry because the target scope is higher."),
                            new ManifestKey(
                                    "targets.<name>.lints",
                                    "stylistic",
                                    "string",
                                    "[lints].stylistic",
                                    "optional",
                                    "Target-wide default for stylistic rules.",
                                    "Outranks a project rule entry because the target scope is higher."),
                            new ManifestKey(
                                    "targets.<name>.lints",
                                    "pedantic",
                                    "string",
                                    "[lints].pedantic",
                                    "optional",
                                    "Target-wide default for pedantic rules.",
                                    "Outranks a project rule entry because the target scope is higher."),
                            new ManifestKey(
                                    "targets.<name>.lints",
                                    "rules.<ZR####>",
                                    "string",
                                    "[lints].rules",
                                    "optional",
                                    "Per-rule level for the selected target.",
                                    "The code must name a lint in this compiler; one of allow, warn, or deny."))));

    static Optional<Command> command(final String name) {
        return COMMANDS.stream().filter(command -> command.name().equals(name)).findFirst();
    }

    static Optional<Option> option(final String nameOrAlias) {
        return OPTIONS.stream()
                .filter(option ->
                        option.name().equals(nameOrAlias) || option.shortName().equals(nameOrAlias))
                .findFirst();
    }

    static Set<String> helpTopics() {
        final var topics = new LinkedHashSet<String>();
        COMMANDS.forEach(command -> topics.add(command.name()));
        topics.add("--version");
        OPTIONS.forEach(option -> {
            topics.add(option.name());
            if (!option.shortName().isEmpty()) topics.add(option.shortName());
        });
        topics.add("manifest");
        return Set.copyOf(topics);
    }

    static String optionList(final Command command) {
        if (command.optionNames().isEmpty()) return "";
        return "Options: " + String.join(", ", command.optionNames());
    }

    static String tableSchemaSummary() {
        final var builder = new StringBuilder();
        for (final var table : MANIFEST_TABLES) {
            builder.append('[').append(table.name()).append("]\n");
            for (final var key : table.keys()) {
                builder.append("  ")
                        .append(key.name())
                        .append(" (")
                        .append(key.type())
                        .append(')')
                        .append(" — ")
                        .append(key.description())
                        .append('\n');
            }
        }
        return builder.toString();
    }
}
