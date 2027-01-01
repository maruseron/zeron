package com.maruseron.zeron.cli;

import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.diagnostic.DiagnosticCode;
import com.maruseron.zeron.diagnostic.LintConfiguration;
import com.maruseron.zeron.diagnostic.LintGroup;
import com.maruseron.zeron.diagnostic.LintLevel;
import com.maruseron.zeron.diagnostic.LintPolicy;
import com.maruseron.zeron.diagnostic.LintRegistry;
import com.maruseron.zeron.domain.ZeronVersions;
import com.maruseron.zeron.project.ProjectManifest;
import com.maruseron.zeron.project.StandardLibraryMode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

final class CliParser {
    private CliParser() {}

    static ParseResult parse(final String... args) {
        try {
            return parseInvocation(args);
        } catch (final java.nio.file.InvalidPathException exception) {
            return invalid("Invalid path '" + exception.getInput() + "'.");
        }
    }

    private static ParseResult parseInvocation(final String... args) {
        if (args.length > 0) {
            switch (args[0]) {
                case "version" -> {
                    if (args.length != 1) return invalid("Usage: zeron version");
                    return parsed(new Version());
                }
                case "--version" -> {
                    if (args.length != 1) return invalid("Usage: zeron --version");
                    return parsed(new Version());
                }
                case "init" -> {
                    if (args.length != 1) return invalid("Usage: zeron init");
                    return parsed(new Initialize());
                }
                case "build", "run", "test" -> {
                    return parseProjectCommand(args);
                }
                case "check" -> {
                    return parseCheckCommand(args);
                }
                case "repl" -> {
                    return parseReplCommand(args);
                }
                case "fmt" -> {
                    return parseFormatCommand(args);
                }
                case "lsp" -> {
                    return parseLspCommand(args);
                }
                case "explain" -> {
                    return parseExplainCommand(args);
                }
                case "help" -> {
                    if (args.length > 2) return invalid("Usage: zeron help [command|flag]");
                    final var topic = args.length == 2 ? Optional.of(args[1]) : Optional.<String>empty();
                    if (topic.isPresent() && !CliHelp.hasTopic(topic.get())) {
                        return invalid("Unknown help topic: " + topic.get());
                    }
                    return parsed(new Help(topic));
                }
                case "dump" -> {
                    if (args.length > 1 && args[1].equals("bytecode")) {
                        return parseDumpBytecode(args);
                    }
                    var compact = false;
                    final var positional = new ArrayList<String>();
                    for (var index = 1; index < args.length; index++) {
                        if (args[index].equals("--compact")) {
                            if (compact) return invalid("Option '--compact' may only be specified once.");
                            compact = true;
                        } else {
                            positional.add(args[index]);
                        }
                    }
                    if (!positional.isEmpty() && positional.getFirst().equals("--stdlib")) {
                        if (positional.size() > 2) {
                            return invalid("Usage: zeron dump --stdlib [package]");
                        }
                        final var packageName = positional.size() == 2 ? positional.get(1) : null;
                        if (packageName != null
                                && !packageName.matches("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)*")) {
                            return invalid("Standard-library package must be a dot-separated package name.");
                        }
                        return parsed(new DumpStandardLibrary(Optional.ofNullable(packageName), compact));
                    }
                    if (positional.size() != 1) {
                        return invalid("Usage: zeron dump <api-index|class-directory|library.jar>");
                    }
                    final var source = Paths.get(positional.getFirst());
                    final var sourceError = dumpSourceError(source);
                    if (sourceError.isPresent()) return invalid(sourceError.get());
                    return parsed(new Dump(source, compact));
                }
                default -> {}
            }
        }
        return parseStandalone(args);
    }

    private static ParseResult parseDumpBytecode(final String[] args) {
        var json = false;
        var showHidden = false;
        String className = null;
        String methodName = null;
        String target = null;
        for (var index = 2; index < args.length; index++) {
            final var argument = args[index];
            if (argument.equals("--json") || argument.startsWith("--json=")) {
                if (json) return invalid("The dump bytecode --json option may only be specified once.");
                if (argument.contains("=")) return invalid("Option '--json' does not take a value.");
                json = true;
            } else if (argument.equals("--show-hidden")) {
                if (showHidden) return invalid("The dump bytecode --show-hidden option may only be specified once.");
                showHidden = true;
            } else if (argument.equals("--class") || argument.startsWith("--class=")) {
                if (className != null) return invalid("The dump bytecode --class option may only be specified once.");
                if (argument.startsWith("--class=")) {
                    className = argument.substring("--class=".length());
                } else {
                    if (++index >= args.length)
                        return invalid("dump bytecode --class requires a JVM binary class name.");
                    className = args[index];
                }
                if (className.isBlank() || className.startsWith("-")) {
                    return invalid("dump bytecode --class requires a JVM binary class name.");
                }
            } else if (argument.equals("--method") || argument.startsWith("--method=")) {
                if (methodName != null) return invalid("The dump bytecode --method option may only be specified once.");
                if (argument.startsWith("--method=")) {
                    methodName = argument.substring("--method=".length());
                } else {
                    if (++index >= args.length) return invalid("dump bytecode --method requires a JVM method name.");
                    methodName = args[index];
                }
                if (methodName.isBlank() || methodName.startsWith("-")) {
                    return invalid("dump bytecode --method requires a JVM method name.");
                }
            } else if (argument.startsWith("-") && !argument.equals("-")) {
                return invalid("Unknown dump bytecode option: " + argument);
            } else if (target != null) {
                return invalid("Usage: zeron dump bytecode <class-file|directory|jar> "
                        + "[--class <binary-name>] [--method <name>] [--json] [--show-hidden]");
            } else {
                target = argument;
            }
        }
        if (target == null) {
            return invalid("Usage: zeron dump bytecode <class-file|directory|jar> "
                    + "[--class <binary-name>] [--method <name>] [--json] [--show-hidden]");
        }
        final var targetPath = Paths.get(target);
        if (!Files.exists(targetPath)) {
            return invalid("Bytecode target must be an existing class file, directory, or JAR: " + targetPath);
        }
        if (Files.isDirectory(targetPath)) {
            if (!Files.isReadable(targetPath)) {
                return invalid("Bytecode target directory is not readable: " + targetPath);
            }
        } else if (Files.isRegularFile(targetPath)) {
            if (!Files.isReadable(targetPath)) {
                return invalid("Bytecode target file is not readable: " + targetPath);
            }
        } else {
            return invalid("Bytecode target must be an existing class file, directory, or JAR: " + targetPath);
        }
        return parsed(new DumpBytecode(
                targetPath, Optional.ofNullable(className), Optional.ofNullable(methodName), json, showHidden));
    }

    private static ParseResult parseExplainCommand(final String[] args) {
        var json = false;
        String codeValue = null;
        for (var index = 1; index < args.length; index++) {
            final var argument = args[index];
            if (argument.equals("--json")) {
                if (json) return invalid("The explain --json option may only be specified once.");
                json = true;
            } else if (argument.startsWith("-")) {
                return invalid("Unknown explain option: " + argument);
            } else if (codeValue != null) {
                return invalid("Usage: zeron explain [--json] <ZR0000>");
            } else {
                codeValue = argument;
            }
        }
        if (codeValue == null) return invalid("Usage: zeron explain [--json] <ZR0000>");
        if (!codeValue.matches("ZR[0-9]{4}")) {
            return invalid("Diagnostic codes must use the form ZR0000.");
        }
        final var code = new DiagnosticCode(codeValue);
        if (DiagnosticCatalog.find(code).isEmpty()) {
            return invalid("Unknown Zeron diagnostic code: " + code);
        }
        return parsed(new Explain(codeValue, json));
    }

    private static ParseResult parseCheckCommand(final String[] args) {
        Optional<Path> manifest = Optional.empty();
        Boolean denyWarnings = null;
        var denyWarningsSpecified = false;
        var noDenyWarningsSpecified = false;
        var noWarnings = false;
        var jsonDiagnostics = false;
        String input = null;
        for (var index = 1; index < args.length; index++) {
            final var argument = args[index];
            if (argument.equals("--manifest")) {
                if (++index >= args.length) return invalid("check --manifest requires a TOML file.");
                manifest = Optional.of(Paths.get(args[index]));
            } else if (argument.equals("--diagnostics")) {
                if (++index >= args.length) {
                    return invalid("--diagnostics requires a format; only 'json' is supported.");
                }
                if (!args[index].equals("json")) return invalid("--diagnostics must be 'json'.");
                if (jsonDiagnostics) return invalid("The --diagnostics option may only be specified once.");
                jsonDiagnostics = true;
            } else if (argument.equals("--deny-warnings")) {
                if (denyWarningsSpecified) {
                    return invalid("The --deny-warnings option may only be specified once.");
                }
                if (noDenyWarningsSpecified) {
                    return invalid("The --deny-warnings and --no-deny-warnings options cannot be combined.");
                }
                denyWarningsSpecified = true;
                denyWarnings = true;
            } else if (argument.equals("--no-deny-warnings")) {
                if (noDenyWarningsSpecified) {
                    return invalid("The --no-deny-warnings option may only be specified once.");
                }
                if (denyWarningsSpecified) {
                    return invalid("The --deny-warnings and --no-deny-warnings options cannot be combined.");
                }
                noDenyWarningsSpecified = true;
                denyWarnings = false;
            } else if (argument.equals("--no-warnings")) {
                if (noWarnings) return invalid("The --no-warnings option may only be specified once.");
                noWarnings = true;
            } else if (argument.startsWith("-") && !argument.equals("-")) {
                return invalid("Unknown check option: " + argument);
            } else if (input != null) {
                return invalid("Usage: zeron check [options] [<file> | -]");
            } else {
                input = argument;
            }
        }
        if (input != null && !input.equals("-")) {
            final var sourcePath = Paths.get(input);
            final var fileError = readableFileError(sourcePath, "Source file");
            if (fileError.isPresent()) return invalid(fileError.get());
            if (!sourcePath.getFileName().toString().endsWith(".zn")) {
                return invalid("Source file must have a .zn extension: " + sourcePath);
            }
        }
        if (manifest.isPresent()) {
            final var manifestError = readableFileError(manifest.get(), "Project manifest");
            if (manifestError.isPresent()) return invalid(manifestError.get());
            if (!manifest.get()
                    .getFileName()
                    .toString()
                    .toLowerCase(Locale.ROOT)
                    .endsWith(".toml")) {
                return invalid("Project manifest must have a .toml extension: " + manifest.get());
            }
            try {
                ProjectManifest.load(manifest.get());
            } catch (final IOException exception) {
                return invalid("Unable to read project manifest " + manifest.get() + ": " + exception.getMessage());
            } catch (final IllegalArgumentException exception) {
                return invalid(exception.getMessage());
            }
        }
        return parsed(new Check(Optional.ofNullable(input), manifest, jsonDiagnostics, denyWarnings, noWarnings));
    }

    private static ParseResult parseReplCommand(final String[] args) {
        var debug = false;
        Path script = null;
        for (var index = 1; index < args.length; index++) {
            final var argument = args[index];
            if (argument.equals("--debug") || argument.equals("-d")) {
                if (debug) return invalid("The repl --debug option may only be specified once.");
                debug = true;
            } else if (argument.equals("--script")) {
                if (script != null) return invalid("The repl --script option may only be specified once.");
                if (++index >= args.length) return invalid("--script requires a transcript file.");
                script = Paths.get(args[index]);
            } else if (argument.startsWith("-")) {
                return invalid("Unknown repl option: " + argument);
            } else {
                return invalid("Usage: zeron repl [--script <file>]");
            }
        }
        if (script != null) {
            final var fileError = readableFileError(script, "REPL transcript");
            if (fileError.isPresent()) return invalid(fileError.get());
        }
        return parsed(new Repl(debug, Optional.ofNullable(script)));
    }

    private static ParseResult parseFormatCommand(final String[] args) {
        var check = false;
        final var paths = new ArrayList<Path>();
        for (var index = 1; index < args.length; index++) {
            final var argument = args[index];
            if (argument.equals("--check")) {
                if (check) return invalid("The fmt --check option may only be specified once.");
                check = true;
            } else if (argument.startsWith("-")) {
                return invalid("Unknown fmt option: " + argument);
            } else {
                paths.add(Paths.get(argument));
            }
        }
        return parsed(new Format(paths, check));
    }

    private static ParseResult parseProjectCommand(final String[] args) {
        final var launch = args[0].equals("run");
        final var testCommand = args[0].equals("test");
        var manifest = Paths.get("zeron.toml");
        var debug = false;
        Boolean denyWarnings = null;
        var denyWarningsSpecified = false;
        var noDenyWarningsSpecified = false;
        String targetName = null;
        var noWarnings = false;
        String testFilter = null;
        var listTests = false;
        var failFast = false;
        var jsonDiagnostics = false;
        String reportPath = null;
        final var lintOverrides = LintConfiguration.builder();
        final var lintKeys = new HashSet<String>();
        for (var index = 1; index < args.length; index++) {
            final var argument = args[index];
            if (argument.equals("--debug") || argument.equals("-d")) {
                debug = true;
            } else if (argument.equals("--filter")) {
                if (!testCommand) return invalid("--filter is only valid for 'zeron test'.");
                if (testFilter != null) return invalid("The --filter option may only be specified once.");
                if (++index >= args.length) return invalid("--filter requires a test-name pattern.");
                testFilter = args[index];
            } else if (argument.equals("--list")) {
                if (!testCommand) return invalid("--list is only valid for 'zeron test'.");
                if (listTests) return invalid("The --list option may only be specified once.");
                listTests = true;
            } else if (argument.equals("--fail-fast")) {
                if (!testCommand) return invalid("--fail-fast is only valid for 'zeron test'.");
                if (failFast) return invalid("The --fail-fast option may only be specified once.");
                failFast = true;
            } else if (argument.equals("--deny-warnings")) {
                if (denyWarningsSpecified) {
                    return invalid("The --deny-warnings option may only be specified once.");
                }
                if (noDenyWarningsSpecified) {
                    return invalid("The --deny-warnings and --no-deny-warnings options cannot be combined.");
                }
                denyWarningsSpecified = true;
                denyWarnings = true;
            } else if (argument.equals("--no-deny-warnings")) {
                if (noDenyWarningsSpecified) {
                    return invalid("The --no-deny-warnings option may only be specified once.");
                }
                if (denyWarningsSpecified) {
                    return invalid("The --deny-warnings and --no-deny-warnings options cannot be combined.");
                }
                noDenyWarningsSpecified = true;
                denyWarnings = false;
            } else if (argument.equals("--no-warnings")) {
                if (noWarnings) {
                    return invalid("The --no-warnings option may only be specified once.");
                }
                noWarnings = true;
            } else if (argument.equals("--report")) {
                if (!testCommand) return invalid("--report is only valid for 'zeron test'.");
                if (reportPath != null) {
                    return invalid("The --report option may only be specified once.");
                }
                if (++index >= args.length) {
                    return invalid("--report requires a file path or '-'.");
                }
                reportPath = args[index];
            } else if (argument.equals("--diagnostics")) {
                if (++index >= args.length) {
                    return invalid("--diagnostics requires a format; only 'json' is supported.");
                }
                if (!args[index].equals("json")) {
                    return invalid("--diagnostics must be 'json'.");
                }
                if (jsonDiagnostics) {
                    return invalid("The --diagnostics option may only be specified once.");
                }
                jsonDiagnostics = true;
            } else if (argument.equals("--lint")) {
                if (++index >= args.length) {
                    return invalid(args[0] + " --lint requires <rule-or-group>=<level>.");
                }
                final var lintError = addLintOverride(lintOverrides, lintKeys, args[index]);
                if (lintError.isPresent()) return invalid(lintError.get());
            } else if (argument.equals("--manifest")) {
                if (++index >= args.length) {
                    return invalid(args[0] + " --manifest requires a TOML file.");
                }
                manifest = Paths.get(args[index]);
            } else if (argument.startsWith("-")) {
                return invalid("Unknown " + args[0] + " option: " + argument);
            } else if (targetName != null) {
                return invalid(args[0] + " accepts at most one target name.");
            } else {
                targetName = argument;
            }
        }
        if (reportPath != null && listTests) {
            return invalid("--report cannot be combined with --list.");
        }
        final var manifestError = readableFileError(manifest, "Project manifest");
        if (manifestError.isPresent()) return invalid(manifestError.get());
        if (!manifest.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".toml")) {
            return invalid("Project manifest must have a .toml extension: " + manifest);
        }
        final ProjectManifest project;
        try {
            project = ProjectManifest.load(manifest);
        } catch (final IOException exception) {
            return invalid("Unable to read project manifest " + manifest + ": " + exception.getMessage());
        } catch (final IllegalArgumentException exception) {
            return invalid(exception.getMessage());
        }
        final ProjectManifest.ProjectTarget target;
        try {
            target = testCommand
                    ? project.selectTestTarget(Optional.ofNullable(targetName))
                    : project.selectTarget(Optional.ofNullable(targetName));
        } catch (final IllegalArgumentException exception) {
            return invalid(exception.getMessage());
        }
        if (launch && target.kind() == ProjectManifest.TargetKind.TEST) {
            return invalid("Target '" + target.displayName() + " is a test target; use 'zeron test' instead.");
        }
        final var projectPathError = projectPathError(project);
        if (projectPathError.isPresent()) return invalid(projectPathError.get());
        return parsed(new ProjectCommand(
                launch,
                testCommand,
                manifest,
                debug,
                Optional.ofNullable(targetName),
                project,
                target,
                denyWarnings,
                noWarnings,
                Optional.ofNullable(testFilter),
                listTests,
                failFast,
                jsonDiagnostics,
                Optional.ofNullable(reportPath),
                lintOverrides.build()));
    }

    private static ParseResult parseLspCommand(final String[] args) {
        final var projectArguments = new ArrayList<String>();
        projectArguments.add("build");
        var stdioSpecified = false;
        var manifestSpecified = false;
        var debugSpecified = false;
        var debug = false;
        for (var index = 1; index < args.length; index++) {
            if (args[index].equals("--stdio")) {
                if (stdioSpecified) return invalid("The lsp --stdio option may only be specified once.");
                stdioSpecified = true;
            } else {
                if (args[index].equals("--debug") || args[index].equals("-d")) {
                    if (debugSpecified) return invalid("The lsp --debug option may only be specified once.");
                    debugSpecified = true;
                    debug = true;
                }
                if (args[index].equals("--manifest")) manifestSpecified = true;
                projectArguments.add(args[index]);
            }
        }
        if (!manifestSpecified && !Files.exists(Path.of("zeron.toml"))) {
            for (var index = 1; index < args.length; index++) {
                if (!args[index].equals("--stdio") && !args[index].equals("--debug") && !args[index].equals("-d")) {
                    return invalid("Unknown build option: " + args[index]);
                }
            }
            return parsed(new LspCommand(Optional.empty(), debug));
        }
        final var projectArgs = projectArguments.toArray(String[]::new);
        final var result = parseProjectCommand(projectArgs);
        if (result instanceof InvalidArguments invalidArguments) return invalidArguments;
        final var project = (ProjectCommand) ((Parsed) result).invocation();
        if (project.targetName().isPresent()) {
            return invalid(
                    "lsp does not accept a target name: " + project.targetName().get());
        }
        if (project.jsonDiagnostics()) {
            return invalid("lsp does not accept --diagnostics.");
        }
        return parsed(new LspCommand(Optional.of(project.manifest()), debug));
    }

    private static Optional<String> projectPathError(final ProjectManifest project) {
        for (final var testRoot : project.testRoots()) {
            if (!Files.exists(testRoot)) continue;
            final var directoryError = readableDirectoryError(testRoot, "Project test root");
            if (directoryError.isPresent()) return directoryError;
        }
        for (final var sourceRoot : project.sourceRoots()) {
            final var directoryError = readableDirectoryError(sourceRoot, "Project source root");
            if (directoryError.isPresent()) return directoryError;
        }
        for (final var target : project.effectiveTargets()) {
            if (target.entry() != null) {
                final var entryDescription = target.implicit()
                        ? "Project entry source"
                        : "Project target '" + target.name() + "' entry source";
                final var entryError = readableFileError(target.entry(), entryDescription);
                if (entryError.isPresent()) return entryError;
            }
            final var outputDescription =
                    target.implicit() ? "Project output" : "Project target '" + target.name() + "' output";
            final var outputError = directoryOutputError(target.outputDirectory(), outputDescription);
            if (outputError.isPresent()) return outputError;
        }
        for (final var library : project.libraryRoots()) {
            final var libraryError = libraryRootError(library);
            if (libraryError.isPresent()) return libraryError;
        }
        for (final var root : project.javaClassPathRoots()) {
            final var classPathError = javaClassPathRootError(root);
            if (classPathError.isPresent()) return classPathError;
        }
        return Optional.empty();
    }

    private static ParseResult parseStandalone(final String[] args) {
        final var sourceFiles = new ArrayList<String>();
        final var sourceRoots = new ArrayList<Path>();
        final var libraryRoots = new ArrayList<Path>();
        final var javaClassPathRoots = new ArrayList<Path>();
        Path entry = null;
        Path standardLibraryOutput = null;
        Path jarOutput = null;
        var standardLibraryMode = StandardLibraryMode.DEFAULT;
        var debug = false;
        var denyWarnings = false;
        var noWarnings = false;
        final var lintOverrides = LintConfiguration.builder();
        final var lintKeys = new HashSet<String>();

        for (var index = 0; index < args.length; index++) {
            final var argument = args[index];
            if (argument.equals("--debug") || argument.equals("-d")) {
                debug = true;
            } else if (argument.equals("--deny-warnings")) {
                if (denyWarnings) {
                    return invalid("The --deny-warnings option may only be specified once.");
                }
                denyWarnings = true;
            } else if (argument.equals("--no-warnings")) {
                if (noWarnings) {
                    return invalid("The --no-warnings option may only be specified once.");
                }
                noWarnings = true;
            } else if (argument.equals("--lint")) {
                if (++index >= args.length) return invalid("--lint requires <rule-or-group>=<level>.");
                final var lintError = addLintOverride(lintOverrides, lintKeys, args[index]);
                if (lintError.isPresent()) return invalid(lintError.get());
            } else if (argument.equals("--root")) {
                if (++index >= args.length) return invalid("--root requires a directory.");
                sourceRoots.add(Paths.get(args[index]));
            } else if (argument.equals("--entry")) {
                if (++index >= args.length) return invalid("--entry requires a source file.");
                entry = Paths.get(args[index]);
            } else if (argument.equals("--library")) {
                if (++index >= args.length) return invalid("--library requires a class directory or JAR.");
                libraryRoots.add(Paths.get(args[index]));
            } else if (argument.equals("--java-classpath")) {
                if (++index >= args.length) return invalid("--java-classpath requires a class directory or JAR.");
                javaClassPathRoots.add(Paths.get(args[index]));
            } else if (argument.equals("--build-stdlib")) {
                if (++index >= args.length) return invalid("--build-stdlib requires an output directory.");
                standardLibraryOutput = Paths.get(args[index]);
            } else if (argument.equals("--jar-output")) {
                if (++index >= args.length) return invalid("--jar-output requires a JAR file.");
                jarOutput = Paths.get(args[index]);
            } else if (argument.equals("--run-class")) {
                return invalid("--run-class was replaced by 'zeron run [--manifest <path>]'.");
            } else if (argument.equals("--stdlib-jar")) {
                return invalid("--stdlib-jar is no longer supported; configure dependencies in zeron.toml.");
            } else if (argument.equals("--stdlib")) {
                if (++index >= args.length) return invalid("--stdlib requires 'source' or 'compiled'.");
                final var mode = args[index];
                if (mode.equals("source")) standardLibraryMode = StandardLibraryMode.SOURCE;
                else if (mode.equals("compiled")) standardLibraryMode = StandardLibraryMode.COMPILED;
                else return invalid("--stdlib must be 'source' or 'compiled'.");
            } else if (argument.startsWith("-")) {
                return invalid("Unknown option: " + argument);
            } else {
                sourceFiles.add(argument);
            }
        }

        if (standardLibraryOutput != null) {
            if (noWarnings) return invalid("--no-warnings requires compilation input.");
            if (!lintKeys.isEmpty()) return invalid("--lint requires compilation input.");
            if (entry != null
                    || !sourceRoots.isEmpty()
                    || !sourceFiles.isEmpty()
                    || !libraryRoots.isEmpty()
                    || !javaClassPathRoots.isEmpty()) {
                return invalid("--build-stdlib cannot be combined with source or library inputs.");
            }
            final var outputError = directoryOutputError(standardLibraryOutput, "Standard-library output");
            if (outputError.isPresent()) return invalid(outputError.get());
            if (jarOutput != null) {
                final var jarError = fileOutputError(jarOutput, "JAR output");
                if (jarError.isPresent()) return invalid(jarError.get());
                if (jarOutput
                        .toAbsolutePath()
                        .normalize()
                        .startsWith(standardLibraryOutput.toAbsolutePath().normalize())) {
                    return invalid("JAR output must not be inside the standard-library output directory.");
                }
            }
            return parsed(new BuildStandardLibrary(standardLibraryOutput, jarOutput, debug));
        }

        if (entry == null && sourceRoots.isEmpty() && sourceFiles.isEmpty()) {
            if (denyWarnings) return invalid("--deny-warnings requires compilation input.");
            if (noWarnings) return invalid("--no-warnings requires compilation input.");
            if (!lintKeys.isEmpty()) return invalid("--lint requires compilation input.");
            if (jarOutput != null) return invalid("--jar-output requires compilation input.");
            if (!libraryRoots.isEmpty()
                    || !javaClassPathRoots.isEmpty()
                    || standardLibraryMode == StandardLibraryMode.COMPILED) {
                return invalid("Library options require source files or a project entry.");
            }
            return parsed(new Repl(debug, Optional.empty()));
        }

        if (entry != null || !sourceRoots.isEmpty()) {
            if (entry == null || sourceRoots.isEmpty()) {
                return invalid("Project compilation requires both --root and --entry.");
            }
            if (!sourceFiles.isEmpty()) {
                return invalid("Project compilation cannot be combined with source file arguments.");
            }
        }
        for (final var sourceFile : sourceFiles) {
            final var sourcePath = Paths.get(sourceFile);
            final var fileError = readableFileError(sourcePath, "Source file");
            if (fileError.isPresent()) return invalid(fileError.get());
            if (!sourcePath.getFileName().toString().endsWith(".zn")) {
                return invalid("Source file must have a .zn extension: " + sourcePath);
            }
        }
        for (final var sourceRoot : sourceRoots) {
            final var directoryError = readableDirectoryError(sourceRoot, "Source root");
            if (directoryError.isPresent()) return invalid(directoryError.get());
        }
        if (entry != null) {
            final var absoluteRoots = sourceRoots.stream()
                    .map(path -> path.toAbsolutePath().normalize())
                    .toList();
            final var absoluteEntry = entry.isAbsolute()
                    ? entry.normalize()
                    : absoluteRoots.getFirst().resolve(entry).normalize();
            final var fileError = readableFileError(absoluteEntry, "Entry source");
            if (fileError.isPresent()) return invalid(fileError.get());
            if (!absoluteEntry.getFileName().toString().endsWith(".zn")) {
                return invalid("Entry source must have a .zn extension: " + entry);
            }
            if (absoluteRoots.stream().noneMatch(absoluteEntry::startsWith)) {
                return invalid("Entry source must be under a configured source root: " + entry);
            }
        }
        for (final var library : libraryRoots) {
            final var libraryError = libraryRootError(library);
            if (libraryError.isPresent()) return invalid(libraryError.get());
        }
        for (final var root : javaClassPathRoots) {
            final var classPathError = javaClassPathRootError(root);
            if (classPathError.isPresent()) return invalid(classPathError.get());
        }
        if (jarOutput != null) {
            final var outputError = fileOutputError(jarOutput, "JAR output");
            if (outputError.isPresent()) return invalid(outputError.get());
            final var collision = jarOutputInputConflict(jarOutput, sourceFiles, sourceRoots, entry, libraryRoots);
            if (collision.isPresent()) return invalid(collision.get());
        }
        return parsed(new Compile(
                sourceFiles,
                sourceRoots,
                entry,
                libraryRoots,
                javaClassPathRoots,
                standardLibraryMode,
                jarOutput,
                debug,
                denyWarnings,
                noWarnings,
                lintOverrides.build()));
    }

    private static Optional<String> addLintOverride(
            final LintConfiguration.Builder builder, final Set<String> keys, final String spec) {
        final var equals = spec.indexOf('=');
        if (equals <= 0 || equals == spec.length() - 1) {
            return Optional.of("--lint requires <rule-or-group>=<level>.");
        }
        final var key = spec.substring(0, equals).trim();
        final var value = spec.substring(equals + 1).trim();
        if (key.isEmpty() || value.isEmpty()) {
            return Optional.of("--lint requires <rule-or-group>=<level>.");
        }
        final var level = LintLevel.fromManifestName(value).orElse(null);
        if (level == null) {
            return Optional.of("Unknown lint level '" + value + "'; use allow, warn, or deny.");
        }
        if (key.matches("ZR[0-9]{4}")) {
            final var code = new DiagnosticCode(key);
            if (!LintRegistry.isLint(code)) {
                return Optional.of("Unknown lint code: " + key);
            }
            if (!keys.add(key)) return Optional.of("Duplicate --lint override for '" + key + "'.");
            builder.rule(code, level);
            return Optional.empty();
        }
        final var group = LintGroup.fromManifestName(key).orElse(null);
        if (group == null) {
            return Optional.of("Unknown lint rule or group: " + key);
        }
        if (!keys.add(group.manifestName())) {
            return Optional.of("Duplicate --lint override for '" + key + "'.");
        }
        builder.group(group, level);
        return Optional.empty();
    }

    private static Optional<String> readableFileError(final Path path, final String description) {
        if (!Files.isRegularFile(path)) {
            return Optional.of(description + " must be an existing file: " + path);
        }
        if (!Files.isReadable(path)) {
            return Optional.of(description + " is not readable: " + path);
        }
        return Optional.empty();
    }

    private static Optional<String> readableDirectoryError(final Path path, final String description) {
        if (!Files.isDirectory(path)) {
            return Optional.of(description + " must be an existing directory: " + path);
        }
        if (!Files.isReadable(path)) {
            return Optional.of(description + " is not readable: " + path);
        }
        return Optional.empty();
    }

    private static Optional<String> libraryRootError(final Path path) {
        if (Files.isDirectory(path)) {
            final var directoryError = readableDirectoryError(path, "Zeron library root");
            if (directoryError.isPresent()) return directoryError;
            final var index = path.resolve(ZeronVersions.API_INDEX_RELATIVE_PATH);
            return readableFileError(index, "API index in Zeron library root");
        }
        if (Files.isRegularFile(path)
                && path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")) {
            return readableFileError(path, "Zeron library JAR");
        }
        return Optional.of("Zeron library root must be an existing class directory or .jar file: " + path);
    }

    private static Optional<String> javaClassPathRootError(final Path path) {
        if (Files.isDirectory(path)) return readableDirectoryError(path, "Java classpath root");
        if (Files.isRegularFile(path)
                && path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")) {
            return readableFileError(path, "Java classpath JAR");
        }
        return Optional.of("Java classpath root must be an existing class directory or .jar file: " + path);
    }

    private static Optional<String> dumpSourceError(final Path path) {
        if (Files.isDirectory(path)) {
            final var index = path.resolve(ZeronVersions.API_INDEX_RELATIVE_PATH);
            return readableFileError(index, "API index in dump source");
        }
        if (!Files.isRegularFile(path)) {
            return Optional.of(
                    "Dump source must be an existing API index file, class directory, or library JAR: " + path);
        }
        final var fileName = path.getFileName().toString().toLowerCase(Locale.ROOT);
        if (!fileName.endsWith(".bin") && !fileName.endsWith(".jar")) {
            return Optional.of(
                    "Dump source must be an existing API index file, class directory, or library JAR: " + path);
        }
        return readableFileError(path, "Dump source");
    }

    private static Optional<String> directoryOutputError(final Path path, final String description) {
        if (Files.exists(path)) {
            if (!Files.isDirectory(path)) {
                return Optional.of(description + " must be a directory: " + path);
            }
            if (!Files.isWritable(path)) return Optional.of(description + " is not writable: " + path);
            return Optional.empty();
        }
        return writableAncestorError(path, description);
    }

    private static Optional<String> fileOutputError(final Path path, final String description) {
        final var fileName = path.getFileName();
        if (fileName == null || !fileName.toString().toLowerCase(Locale.ROOT).endsWith(".jar")) {
            return Optional.of(description + " must have a .jar extension: " + path);
        }
        if (Files.exists(path)) {
            if (!Files.isRegularFile(path)) {
                return Optional.of(description + " must be a file path: " + path);
            }
            if (!Files.isWritable(path)) {
                return Optional.of(description + " is not writable: " + path);
            }
        }
        return writableAncestorError(path, description);
    }

    private static Optional<String> writableAncestorError(final Path path, final String description) {
        var ancestor = path.toAbsolutePath().normalize().getParent();
        if (ancestor == null) return Optional.of(description + " must have a parent directory: " + path);
        while (ancestor != null && !Files.exists(ancestor)) ancestor = ancestor.getParent();
        if (ancestor == null || !Files.isDirectory(ancestor)) {
            return Optional.of(description + " parent must resolve to a directory: " + path);
        }
        if (!Files.isWritable(ancestor)) {
            return Optional.of(description + " parent directory is not writable: " + ancestor);
        }
        return Optional.empty();
    }

    private static Optional<String> jarOutputInputConflict(
            final Path jarOutput,
            final List<String> sourceFiles,
            final List<Path> sourceRoots,
            final Path entry,
            final List<Path> libraries) {
        final var output = jarOutput.toAbsolutePath().normalize();
        for (final var source : sourceFiles) {
            if (output.equals(Paths.get(source).toAbsolutePath().normalize())) {
                return Optional.of("JAR output must not replace a source file.");
            }
        }
        if (entry != null) {
            final var entryPath = entry.isAbsolute()
                    ? entry.normalize()
                    : sourceRoots
                            .getFirst()
                            .toAbsolutePath()
                            .normalize()
                            .resolve(entry)
                            .normalize();
            if (output.equals(entryPath)) {
                return Optional.of("JAR output must not replace the project entry.");
            }
        }
        for (final var root : sourceRoots) {
            if (output.equals(root.toAbsolutePath().normalize())) {
                return Optional.of("JAR output must not replace a project source root.");
            }
        }
        for (final var library : libraries) {
            if (output.equals(library.toAbsolutePath().normalize())) {
                return Optional.of("JAR output must not replace a library input.");
            }
        }
        return Optional.empty();
    }

    private static Parsed parsed(final Invocation invocation) {
        return new Parsed(invocation);
    }

    private static InvalidArguments invalid(final String message) {
        return new InvalidArguments(message);
    }

    sealed interface ParseResult permits Parsed, InvalidArguments {}

    record Parsed(Invocation invocation) implements ParseResult {}

    record InvalidArguments(String message) implements ParseResult {}

    sealed interface Invocation
            permits Version,
                    Initialize,
                    ProjectCommand,
                    LspCommand,
                    Explain,
                    Help,
                    Dump,
                    DumpBytecode,
                    DumpStandardLibrary,
                    BuildStandardLibrary,
                    Repl,
                    Compile,
                    Format,
                    Check {
        boolean debug();
    }

    record Version() implements Invocation {
        @Override
        public boolean debug() {
            return false;
        }
    }

    record Initialize() implements Invocation {
        @Override
        public boolean debug() {
            return false;
        }
    }

    record ProjectCommand(
            boolean launch,
            boolean testCommand,
            Path manifest,
            boolean debug,
            Optional<String> targetName,
            ProjectManifest project,
            ProjectManifest.ProjectTarget target,
            Boolean denyWarningsOverride,
            boolean noWarnings,
            Optional<String> testFilter,
            boolean listTests,
            boolean failFast,
            boolean jsonDiagnostics,
            Optional<String> reportPath,
            LintConfiguration lintOverrides)
            implements Invocation {
        ProjectCommand {
            targetName = targetName == null ? Optional.empty() : targetName;
            testFilter = testFilter == null ? Optional.empty() : testFilter;
            reportPath = reportPath == null ? Optional.empty() : reportPath;
            lintOverrides = lintOverrides == null ? LintConfiguration.EMPTY : lintOverrides;
        }

        public boolean denyWarnings() {
            return denyWarningsOverride != null ? denyWarningsOverride : target.denyWarnings();
        }

        public LintPolicy lintPolicy() {
            return new LintPolicy(List.of(lintOverrides, target.lints(), project.lints()));
        }
    }

    record LspCommand(Optional<Path> manifest, boolean debug) implements Invocation {}

    record Check(
            Optional<String> input,
            Optional<Path> manifest,
            boolean jsonDiagnostics,
            Boolean denyWarningsOverride,
            boolean noWarnings)
            implements Invocation {
        Check {
            input = input == null ? Optional.empty() : input;
            manifest = manifest == null ? Optional.empty() : manifest;
        }

        @Override
        public boolean debug() {
            return false;
        }
    }

    record Explain(String code, boolean json) implements Invocation {
        @Override
        public boolean debug() {
            return false;
        }
    }

    record Help(Optional<String> topic) implements Invocation {
        @Override
        public boolean debug() {
            return false;
        }
    }

    record Dump(Path source, boolean compact) implements Invocation {
        @Override
        public boolean debug() {
            return false;
        }
    }

    record DumpBytecode(
            Path target, Optional<String> className, Optional<String> methodName, boolean json, boolean showHidden)
            implements Invocation {
        DumpBytecode {
            className = className == null ? Optional.empty() : className;
            methodName = methodName == null ? Optional.empty() : methodName;
        }

        @Override
        public boolean debug() {
            return false;
        }
    }

    record DumpStandardLibrary(Optional<String> packageName, boolean compact) implements Invocation {
        @Override
        public boolean debug() {
            return false;
        }
    }

    record BuildStandardLibrary(Path outputDirectory, Path jarOutput, boolean debug) implements Invocation {}

    record Repl(boolean debug, Optional<Path> script) implements Invocation {
        Repl {
            script = script == null ? Optional.empty() : script;
        }
    }

    record Compile(
            List<String> sourceFiles,
            List<Path> sourceRoots,
            Path entry,
            List<Path> libraries,
            List<Path> javaClassPathRoots,
            StandardLibraryMode standardLibraryMode,
            Path jarOutput,
            boolean debug,
            boolean denyWarnings,
            boolean noWarnings,
            LintConfiguration lintOverrides)
            implements Invocation {
        Compile {
            sourceFiles = List.copyOf(sourceFiles);
            sourceRoots = List.copyOf(sourceRoots);
            libraries = List.copyOf(libraries);
            javaClassPathRoots = List.copyOf(javaClassPathRoots);
            lintOverrides = lintOverrides == null ? LintConfiguration.EMPTY : lintOverrides;
        }

        public LintPolicy lintPolicy() {
            return new LintPolicy(List.of(lintOverrides));
        }
    }

    record Format(List<Path> paths, boolean check) implements Invocation {
        Format {
            paths = List.copyOf(paths);
        }

        @Override
        public boolean debug() {
            return false;
        }
    }
}
