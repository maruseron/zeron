package com.maruseron.zeron;

import com.maruseron.zeron.analize.ResolutionError;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.compile.CompilationOptions;
import com.maruseron.zeron.compile.CompilationService;
import com.maruseron.zeron.domain.FunctionBindingRegistry;
import com.maruseron.zeron.domain.ZeronLibraryIndex;
import com.maruseron.zeron.diagnostic.Diagnostic;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.diagnostic.DiagnosticExplanations;
import com.maruseron.zeron.diagnostic.DiagnosticFormatter;
import com.maruseron.zeron.diagnostic.DiagnosticRecord;
import com.maruseron.zeron.diagnostic.ExplanationFormatter;
import com.maruseron.zeron.diagnostic.LintLevel;
import com.maruseron.zeron.diagnostic.LintPolicy;
import com.maruseron.zeron.diagnostic.LintRegistry;
import com.maruseron.zeron.diagnostic.TerminalColorSupport;
import com.maruseron.zeron.diagnostic.DiagnosticCode;
import com.maruseron.zeron.diagnostic.Severity;
import com.maruseron.zeron.diagnostic.SourcePosition;
import com.maruseron.zeron.diagnostic.SourceSpan;
import com.maruseron.zeron.domain.ZeronLibraryJar;
import com.maruseron.zeron.scan.Scanner;
import com.maruseron.zeron.scan.Token;
import zeron.runtime.ContinuationProviderLoader;

import java.io.File;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static java.lang.IO.println;

public class Zeron {
    private static final int USAGE_ERROR_EXIT_CODE = 64;
    private static final java.util.Set<String> STANDARD_LIBRARY_TYPES = java.util.Set.of(
            "zeron.collections.Iterator", "zeron.collections.Iterable", "zeron.collections.Sink",
            "zeron.ranges.IntIterator", "zeron.ranges.IntRange");

    static boolean hadError = false;
    static boolean hadResolutionError = false;
    static boolean hadCompilationError = false;
    private static boolean hadWarning = false;
    private static boolean hadLintError = false;
    private static boolean denyWarnings = false;
    private static boolean suppressWarnings = false;
    private static LintPolicy lintPolicy = LintPolicy.DEFAULT;
    private static final List<Diagnostic> warnings = new java.util.ArrayList<>();
    private static final List<Diagnostic> lintErrors = new java.util.ArrayList<>();
    private static final java.util.Set<String> lintErrorKeys = new java.util.HashSet<>();
    private static final List<Diagnostic> emittedDiagnostics = new java.util.ArrayList<>();
    private static boolean jsonDiagnostics = false;
    private static String diagnosticsCommand = "unknown";
    private static boolean humanToStderr = false;
    private static final java.util.Set<String> warningKeys = new java.util.HashSet<>();
    private static boolean debugEnabled;
    private static boolean replSession;

    static void setSuppressStageWarnings(final boolean suppress) {
        suppressWarnings = suppress;
    }
    private static final java.util.Map<String, List<String>> sourceLines = new java.util.HashMap<>();

    static void main(final String... args) throws IOException {
        final var exitCode = runCli(args);
        if (exitCode != 0) System.exit(exitCode);
    }

    public static int runCli(final String... args) throws IOException {
        hadError = false;
        hadResolutionError = false;
        hadCompilationError = false;
        hadWarning = false;
        hadLintError = false;
        denyWarnings = false;
        suppressWarnings = false;
        lintPolicy = LintPolicy.DEFAULT;
        warnings.clear();
        warningKeys.clear();
        lintErrors.clear();
        lintErrorKeys.clear();
        debugEnabled = false;
        replSession = false;
        sourceLines.clear();
        jsonDiagnostics = false;
        diagnosticsCommand = "unknown";
        emittedDiagnostics.clear();
        try {
            final var code = runCliInvocation(args);
            flushJsonDiagnostics();
            return code;
        } catch (final ResolutionError _) {
            return exitCode();
        } catch (final IllegalArgumentException exception) {
            System.err.println("error: " + exception.getMessage());
            return isCheckInvocation(args) ? 2 : USAGE_ERROR_EXIT_CODE;
        }
    }

    private static boolean isCheckInvocation(final String... args) {
        return args.length > 0 && args[0].equals("check");
    }

    private static int runCliInvocation(final String... args) throws IOException {
        final var parseResult = CliParser.parse(args);
        if (parseResult instanceof CliParser.InvalidArguments invalidArguments) {
            System.err.println("error: " + invalidArguments.message());
            if (isCheckInvocation(args)) return 2;
            return args.length > 0 && args[0].equals("repl")
                    ? Repl.SCRIPT_ERROR_EXIT_CODE : USAGE_ERROR_EXIT_CODE;
        }
        final var invocation = ((CliParser.Parsed) parseResult).invocation();
        debugEnabled = invocation.debug();
        if (invocation instanceof CliParser.ProjectCommand projectCommand) {
            setLintPolicy(projectCommand.lintPolicy());
        } else if (invocation instanceof CliParser.Compile compilationCommand) {
            setLintPolicy(compilationCommand.lintPolicy());
        }
        denyWarnings = invocation instanceof CliParser.ProjectCommand project && project.denyWarnings()
                || invocation instanceof CliParser.Compile compilation && compilation.denyWarnings()
                || invocation instanceof CliParser.Check check
                        && Boolean.TRUE.equals(check.denyWarningsOverride());
        suppressWarnings = invocation instanceof CliParser.ProjectCommand project && project.noWarnings()
                || invocation instanceof CliParser.Compile compilation && compilation.noWarnings()
                || invocation instanceof CliParser.Check check && check.noWarnings();
        if (invocation instanceof CliParser.ProjectCommand projectCommand
                && projectCommand.jsonDiagnostics()) {
            jsonDiagnostics = true;
            diagnosticsCommand = args[0];
        }
        if (invocation instanceof CliParser.Check check && check.jsonDiagnostics()) {
            jsonDiagnostics = true;
            diagnosticsCommand = args[0];
        }
        return switch (invocation) {
            case CliParser.Version _ -> {
                System.out.println("zeron " + ZeronVersion.current());
                yield 0;
            }
            case CliParser.Initialize _ -> initializeProject(Paths.get("."));
            case CliParser.ProjectCommand command -> runProjectCommand(command);
            case CliParser.Check command -> CheckCommand.run(command);
            case CliParser.Format command -> FormatCommandRunner.run(command);
            case CliParser.LspCommand command -> com.maruseron.zeron.lsp.LspServer.run(command.manifest());
            case CliParser.Explain explain -> explainDiagnostic(explain);
            case CliParser.Help help -> {
                CliHelp.print(help.topic());
                yield 0;
            }
            case CliParser.Dump dump -> {
                ZeronLibraryIndexDump.printSource(dump.source(), dump.compact());
                yield 0;
            }
            case CliParser.DumpBytecode dump -> BytecodeInspector.run(dump);
            case CliParser.DumpStandardLibrary dump -> {
                final var successful = ZeronLibraryIndexDump.dumpBundledStandardLibrary(
                        dump.packageName(), dump.compact());
                yield successful ? 0 : exitCode() == 0 ? 1 : exitCode();
            }
            case CliParser.BuildStandardLibrary build -> buildStandardLibraryCommand(build);
            case CliParser.Repl command -> runRepl(command);
            case CliParser.Compile compilation -> runCompilation(compilation);
        };
    }

    private static int buildStandardLibraryCommand(final CliParser.BuildStandardLibrary command)
            throws IOException {
        buildStandardLibrary(command.outputDirectory());
        if (command.jarOutput() != null && exitCode() == 0) {
            ZeronLibraryJar.write(command.outputDirectory(), command.jarOutput());
        }
        return exitCode();
    }

    private static int runRepl(final CliParser.Repl command) throws IOException {
        replSession = true;
        try {
            if (command.script().isPresent()) return Repl.runScript(command.script().get());
            Repl.runPrompt();
        } finally {
            replSession = false;
        }
        return exitCode();
    }

    private static int runCompilation(final CliParser.Compile command) throws IOException {
        final var outputDirectory = command.jarOutput() == null
                ? Paths.get("dist")
                : Files.createTempDirectory("zeron-jar-stage-");
        final var options = CompilationOptions.DEFAULT.withLintPolicy(command.lintPolicy());
        try {
            if (command.entry() != null) {
                runProject(command.sourceRoots(), command.entry(), command.libraries(),
                        command.javaClassPathRoots(), List.of(), command.standardLibraryMode(),
                        outputDirectory, options);
            } else {
                runFiles(command.sourceFiles(), command.libraries(), command.javaClassPathRoots(),
                        command.standardLibraryMode(), outputDirectory, options);
            }
            if (command.jarOutput() != null && exitCode() == 0) {
                ZeronLibraryJar.write(outputDirectory, command.jarOutput());
            }
            return exitCode();
        } finally {
            if (command.jarOutput() != null) deleteTree(outputDirectory);
        }
    }

    static int initializeProject(final Path projectDirectory) throws IOException {
        final var manifestPath = projectDirectory.resolve("zeron.toml");
        final var sourcePath = projectDirectory.resolve(Paths.get("src", "main.zn"));
        if (Files.exists(manifestPath) || Files.exists(sourcePath)) {
            throw new IllegalArgumentException("Cannot initialize project: zeron.toml or src/main.zn already exists.");
        }

        Files.createDirectories(sourcePath.getParent());
        final var standardLibraryMode = bundledStandardLibraryJar().isPresent() ? "compiled" : "source";
        var manifestCreated = false;
        try {
            Files.writeString(manifestPath, """
                    [project]
                    entry = "src/main.zn"
                    source-roots = ["src"]
                    output = "dist"

                    [platform]
                    stdlib = "%s"
                    """.formatted(standardLibraryMode), java.nio.file.StandardOpenOption.CREATE_NEW);
            manifestCreated = true;
            Files.writeString(sourcePath, """
                    fn main() {
                    }
                    """, java.nio.file.StandardOpenOption.CREATE_NEW);
        } catch (final IOException exception) {
            if (manifestCreated) Files.deleteIfExists(manifestPath);
            throw exception;
        }
        println("Initialized Zeron project with zeron.toml and src/main.zn.");
        return 0;
    }

    private static int runProjectCommand(final CliParser.ProjectCommand command) throws IOException {
        final var project = command.project();
        final var target = command.target();
        if (target.kind() == ProjectManifest.TargetKind.TEST) {
            return runTestCommand(command);
        }
        final var compilation = runProject(project.sourceRoots(), target.entry(),
                project.libraryRoots(), project.javaClassPathRoots(), project.javaBuildSourceRoots(),
                project.standardLibraryMode(), target.outputDirectory(),
                project.compilationOptions().withLintPolicy(command.lintPolicy()));
        if (compilation == null || exitCode() != 0) return exitCode();
        if (!command.launch()) return exitCode();
        return runGeneratedClass(compilation.mainClass(), target.outputDirectory(),
                compilation.libraryRoots(), compilation.javaClassPathRoots());
    }

    /// The result of preparing a test target: the compiled runner plus everything the host needs to
    /// compile `@CompileFailure` fixtures after the ordinary runner finishes.
    record TestProjectPreparation(ProjectCompilation compilation,
                                  List<TestRunner.DiscoveredTest> compileFailureTests,
                                  List<CompilationUnit> baseUnits,
                                  StandardLibrarySetup setup,
                                  List<Path> javaClassPathRoots,
                                  ProjectManifest.ProjectTarget target) {
        TestProjectPreparation {
            compileFailureTests = List.copyOf(compileFailureTests);
            baseUnits = List.copyOf(baseUnits);
            javaClassPathRoots = List.copyOf(javaClassPathRoots);
        }
    }

    private static int runTestCommand(final CliParser.ProjectCommand command) throws IOException {
        final var project = command.project();
        final var target = command.target();
        final var filter = command.testFilter().orElse(null);
        if (command.listTests()) {
            final var sources = readTestSources(project.sourceRoots(), project.testRoots(),
                    target.compileFailureRoots(), target.outputDirectory());
            if (hadError) return exitCode();
            final var tests = TestRunner.filter(TestRunner.discover(sources.units(),
                    sources.testSourcePaths()), filter);
            for (final var test : tests) {
                human(test.qualifiedName() + (test.ignored() ? " (ignored)" : "")
                        + (test.isCompileFailure() ? " (compile failure)" : ""));
            }
            human(tests.size() + " tests");
            return exitCode();
        }
        final var reportPath = command.reportPath().orElse(null);
        humanToStderr = "-".equals(reportPath);
        final Path records = reportPath == null ? null
                : Files.createTempFile("zeron-test-records-", ".tsv");
        try {
            final var preparation = runTestProject(project.sourceRoots(), project.testRoots(),
                    project.libraryRoots(), project.javaClassPathRoots(), project.javaBuildSourceRoots(),
                    project.standardLibraryMode(),
                    project.compilationOptions().withLintPolicy(command.lintPolicy()), target, filter,
                    command.failFast());
            if (preparation == null || exitCode() != 0) return exitCode();
            final var phaseStart = System.nanoTime();
            final var properties = records == null
                    ? java.util.Map.<String, String>of()
                    : java.util.Map.of(
                            com.maruseron.zeron.runtime.test.TestRecordWriter.RECORDS_PROPERTY,
                            records.toAbsolutePath().toString());
            final var runnerExit = runGeneratedClass(preparation.compilation().mainClass(),
                    target.outputDirectory(), preparation.compilation().libraryRoots(),
                    preparation.javaClassPathRoots(), properties, humanToStderr);
            final var compileFailures = runnerExit != 0 && command.failFast()
                    ? CompileFailureRun.EMPTY
                    : runCompileFailureTests(preparation, command.failFast());
            final var phaseMillis = (System.nanoTime() - phaseStart) / 1_000_000;
            if (reportPath != null) {
                final var entries = new java.util.ArrayList<TestReport.Entry>();
                entries.addAll(TestReport.readRecords(records));
                entries.addAll(compileFailures.entries());
                final var document = TestReport.render(target.displayName(), phaseMillis, entries);
                if ("-".equals(reportPath)) {
                    System.out.print(document);
                    System.out.flush();
                } else {
                    try {
                        TestReport.write(Path.of(reportPath), document);
                    } catch (final IOException exception) {
                        System.err.println("error: unable to write the test report to " + reportPath
                                + ": " + exception.getMessage());
                        return 1;
                    }
                }
            }
            if (runnerExit != 0) return runnerExit;
            return compileFailures.exitCode();
        } finally {
            humanToStderr = false;
            if (records != null) Files.deleteIfExists(records);
        }
    }

    /// The compile-failure phase's records plus its failure count.
    record CompileFailureRun(java.util.List<TestReport.Entry> entries, int failed) {
        CompileFailureRun {
            entries = java.util.List.copyOf(entries);
        }

        static final CompileFailureRun EMPTY = new CompileFailureRun(java.util.List.of(), 0);

        int exitCode() {
            return failed > 0 ? 1 : 0;
        }
    }

    private record TestSources(List<CompilationUnit> units, Set<String> testSourcePaths) {}

    private static TestSources readTestSources(final List<Path> sourceRoots,
                                               final List<Path> testRoots,
                                               final List<Path> compileFailureRoots,
                                               final Path outputDirectory) throws IOException {
        final var allRoots = new java.util.ArrayList<Path>();
        sourceRoots.stream().map(path -> path.toAbsolutePath().normalize()).forEach(allRoots::add);
        testRoots.stream().map(path -> path.toAbsolutePath().normalize()).forEach(allRoots::add);
        final var sourceCount = sourceRoots.size();
        final var fixtureRoots = compileFailureRoots.stream()
                .map(path -> path.toAbsolutePath().normalize()).toList();
        final var sourcePaths = new java.util.TreeSet<Path>();
        for (var index = 0; index < allRoots.size(); index++) {
            final var root = allRoots.get(index);
            if (!Files.isDirectory(root)) continue;
            try (final var paths = Files.walk(root)) {
                paths.filter(Files::isRegularFile)
                        .filter(path -> path.getFileName().toString().endsWith(".zn"))
                        .filter(path -> !path.toAbsolutePath().normalize()
                                .startsWith(outputDirectory.toAbsolutePath().normalize()))
                        // Fixtures are deliberately invalid, so they never join the normal test
                        // compilation. Each one is compiled on its own by the host.
                        .filter(path -> fixtureRoots.stream()
                                .noneMatch(fixture -> path.toAbsolutePath().normalize()
                                        .startsWith(fixture)))
                        .map(path -> path.toAbsolutePath().normalize())
                        .forEach(sourcePaths::add);
            }
        }
        final var units = new ArrayList<CompilationUnit>();
        final var testSourcePaths = new java.util.HashSet<String>();
        for (final var sourcePath : sourcePaths) {
            final var rootIndex = sourceRootIndex(allRoots, sourcePath);
            final var root = allRoots.get(rootIndex);
            final var relativePath = root.relativize(sourcePath);
            final var relativeDirectory = relativePath.getParent() == null
                    ? "" : relativePath.getParent().toString().replace('\\', '/').replace('/', '.');
            final var unitSourcePath = "root" + rootIndex + "/"
                    + relativePath.toString().replace('\\', '/');
            final var source = Files.readString(sourcePath);
            rememberSource(unitSourcePath, source);
            final var result = Parser.of(Scanner.from(source, unitSourcePath).scanWithDiagnostics())
                    .parseCompilationUnitWithDiagnostics(unitSourcePath);
            reportParseDiagnostics(result.diagnostics());
            final var unit = result.compilationUnit();
            if (!unit.packageName().equals(relativeDirectory)) {
                reportParseDiagnostic(new Diagnostic(DiagnosticCatalog.PACKAGE_SOURCE_DIRECTORY_MISMATCH.code(),
                        Severity.ERROR,
                        "Package '" + (unit.packageName().isEmpty() ? "<default>" : unit.packageName())
                        + "' in " + sourcePath + " must match its directory under source root '"
                        + root + "' (expected '"
                        + (relativeDirectory.isEmpty() ? "<default>" : relativeDirectory) + "').",
                        new SourceSpan(unitSourcePath, new SourcePosition(1, 1, 0),
                                new SourcePosition(1, 1, 0)), List.of(), List.of(), List.of()));
                continue;
            }
            units.add(unit);
            if (rootIndex >= sourceCount) testSourcePaths.add(unitSourcePath);
        }
        return new TestSources(units, testSourcePaths);
    }

    private static TestProjectPreparation runTestProject(final List<Path> sourceRoots,
                                                     final List<Path> testRoots,
                                                     final List<Path> libraryRoots,
                                                     final List<Path> javaClassPathRoots,
                                                     final List<Path> javaBuildSourceRoots,
                                                     final StandardLibraryMode standardLibraryMode,
                                                     final CompilationOptions options,
                                                     final ProjectManifest.ProjectTarget target,
                                                     final String filter,
                                                     final boolean failFast) throws IOException {
        final var setup = resolveStandardLibrary(standardLibraryMode, libraryRoots);
        validateJavaClassPathRoots(javaClassPathRoots);
        final var outputDirectory = target.outputDirectory();
        final var sources = readTestSources(sourceRoots, testRoots,
                target.compileFailureRoots(), outputDirectory);
        if (hadError) return null;
        final var baseUnits = List.copyOf(sources.units());
        final var tests = TestRunner.filter(TestRunner.discover(sources.units(),
                sources.testSourcePaths()), filter);
        final var runnerSource = TestRunner.generate(tests, target.displayName(), failFast);
        final var runner = Parser.of(Scanner.from(runnerSource, "test-runner.zn").scanWithDiagnostics())
                .parseCompilationUnitWithDiagnostics("test-runner.zn");
        reportParseDiagnostics(runner.diagnostics());
        if (hadError) return null;
        final var units = new ArrayList<CompilationUnit>(sources.units());
        units.addFirst(runner.compilationUnit());
        final var hasJavaBuildSources = !javaBuildSourceRoots.isEmpty();
        if (hasJavaBuildSources) {
            cleanOutputDirectory(outputDirectory, units);
            if (!ProjectJavaCompiler.compile(javaBuildSourceRoots, javaClassPathRoots,
                    outputDirectory)) {
                return null;
            }
        }
        final var effectiveJavaClassPathRoots = hasJavaBuildSources
                ? ProjectJavaCompiler.effectiveJavaClassPath(outputDirectory, javaClassPathRoots)
                : List.copyOf(javaClassPathRoots);
        final var programName = "zeron.generated.test.TestRunner";
        runUnits(units, programName, "zeron.generated.test", setup.libraries(),
                setup.bundleStandardLibrarySources(), effectiveJavaClassPathRoots, outputDirectory,
                options, hasJavaBuildSources);
        if (exitCode() != 0) return null;
        final var compileFailureTests = tests.stream()
                .filter(TestRunner.DiscoveredTest::isCompileFailure).toList();
        return new TestProjectPreparation(
                new ProjectCompilation(programName, setup.libraryRoots(),
                        effectiveJavaClassPathRoots),
                compileFailureTests, baseUnits, setup, effectiveJavaClassPathRoots, target);
    }

    /// Runs the `@CompileFailure` fixtures of a prepared test target. Each fixture is compiled on
    /// its own, in process, with warnings suppressed and without touching the suite's error flags.
    private static CompileFailureRun runCompileFailureTests(
            final TestProjectPreparation preparation, final boolean failFast) throws IOException {
        if (preparation.compileFailureTests().isEmpty()) return CompileFailureRun.EMPTY;
        final var outputDirectory = preparation.target().outputDirectory()
                .resolve(".compile-failure").toAbsolutePath().normalize();
        final var entries = new java.util.ArrayList<TestReport.Entry>();
        var passed = 0;
        var failed = 0;
        for (final var test : preparation.compileFailureTests()) {
            final var expectation = test.compileFailure();
            if (test.ignored()) {
                human("compile-failure test " + test.qualifiedName() + " ... skipped"
                        + (test.ignoreReason().isEmpty() ? "" : ": " + test.ignoreReason()));
                entries.add(new TestReport.Entry(test.qualifiedName(), "compile-failure", "skipped",
                        0, "", test.ignoreReason(), expectation.fixture(), expectation.code(),
                        expectation.message()));
                continue;
            }
            final var started = System.nanoTime();
            final var reason = checkCompileFailure(preparation, test, outputDirectory);
            final var millis = (System.nanoTime() - started) / 1_000_000;
            if (reason == null) {
                human("compile-failure test " + test.qualifiedName() + " ... ok ("
                        + millis + " ms)");
                entries.add(new TestReport.Entry(test.qualifiedName(), "compile-failure", "passed",
                        millis, "", "", expectation.fixture(), expectation.code(),
                        expectation.message()));
                passed++;
            } else {
                human("compile-failure test " + test.qualifiedName() + " ... FAILED: " + reason);
                entries.add(new TestReport.Entry(test.qualifiedName(), "compile-failure", "failed",
                        millis, reason, "", expectation.fixture(), expectation.code(),
                        expectation.message()));
                failed++;
                if (failFast) break;
            }
        }
        human(passed + " compile-failure tests passed, " + failed + " failed");
        return new CompileFailureRun(entries, failed);
    }

    /// Returns `null` when the fixture fails compilation as the annotation expects, or a
    /// human-readable reason when the expectation is not met.
    private static String checkCompileFailure(final TestProjectPreparation preparation,
                                              final TestRunner.DiscoveredTest test,
                                              final Path outputDirectory) throws IOException {
        final var expectation = test.compileFailure();
        final var fixture = locateFixture(preparation.target().compileFailureRoots(),
                expectation.fixture());
        if (fixture == null) {
            return "fixture '" + expectation.fixture() + "' was not found under "
                    + (preparation.target().compileFailureRoots().isEmpty()
                            ? "any configured compile-failure root"
                            : preparation.target().compileFailureRoots().toString());
        }
        final var source = Files.readString(fixture);
        final var result = Parser.of(Scanner.from(source, fixture.toString()).scanWithDiagnostics())
                .parseCompilationUnitWithDiagnostics(fixture.toString());
        final var diagnostics = new ArrayList<Diagnostic>();
        result.diagnostics().stream()
                .filter(diagnostic -> diagnostic.severity() == Severity.ERROR)
                .forEach(diagnostics::add);
        if (diagnostics.isEmpty()) {
            final var units = new ArrayList<CompilationUnit>();
            units.add(result.compilationUnit());
            units.addAll(preparation.baseUnits());
            final var packageName = result.compilationUnit().packageName();
            final var savedWarnings = new ArrayList<>(warnings);
            final var savedWarningKeys = new java.util.HashSet<>(warningKeys);
            final var savedHadWarning = hadWarning;
            final var savedSuppressWarnings = suppressWarnings;
            suppressWarnings = true;
            try {
                final var compiler = CompilationService.forCompilationUnits(units,
                        packageName.isEmpty() ? "Fixture" : packageName + ".Fixture",
                        packageName, preparation.setup().libraries(),
                        preparation.setup().bundleStandardLibrarySources(),
                        preparation.javaClassPathRoots(), outputDirectory);
                final var resolution = compiler.resolveWithDiagnostics();
                resolution.errors().forEach(diagnostics::add);
                if (diagnostics.isEmpty()) {
                    final var compilation = compiler.compileWithDiagnostics();
                    compilation.diagnostics().stream()
                            .filter(diagnostic -> diagnostic.severity() == Severity.ERROR)
                            .forEach(diagnostics::add);
                }
            } catch (final RuntimeException exception) {
                return "the compiler failed internally: " + exception.getMessage();
            } finally {
                suppressWarnings = savedSuppressWarnings;
                hadWarning = savedHadWarning;
                warnings.clear();
                warnings.addAll(savedWarnings);
                warningKeys.clear();
                warningKeys.addAll(savedWarningKeys);
                deleteTree(outputDirectory);
            }
        }
        if (diagnostics.isEmpty()) return "the fixture compiled successfully";
        final var code = expectation.code();
        final var matching = code.isEmpty()
                ? diagnostics
                : diagnostics.stream()
                        .filter(diagnostic -> diagnostic.code().value().equals(code))
                        .toList();
        if (matching.isEmpty()) {
            return "expected diagnostic " + code + " but got "
                    + diagnostics.stream().map(diagnostic -> diagnostic.code().value())
                            .distinct().toList();
        }
        final var message = expectation.message();
        if (!message.isEmpty() && matching.stream()
                .noneMatch(diagnostic -> diagnostic.message().contains(message))) {
            return "expected a diagnostic containing '" + message + "' but got "
                    + matching.stream().map(Diagnostic::message).toList();
        }
        return null;
    }

    private static Path locateFixture(final List<Path> roots, final String fixture) {
        if (fixture == null || fixture.isBlank()) return null;
        for (final var root : roots) {
            final var candidate = root.resolve(fixture).toAbsolutePath().normalize();
            if (!candidate.startsWith(root.toAbsolutePath().normalize())) continue;
            if (Files.isRegularFile(candidate)) return candidate;
        }
        return null;
    }

    private static int exitCode() {
        if (hadError) return 65;
        if (hadLintError) return 71;
        if (hadResolutionError) return 71;
        if (hadCompilationError) return 70;
        if (denyWarnings && hadWarning) return 71;
        return 0;
    }

    private static int explainDiagnostic(final CliParser.Explain explain) throws IOException {
        final var code = new DiagnosticCode(explain.code());
        final var entry = DiagnosticCatalog.find(code)
                .orElseThrow(() -> new IllegalArgumentException("Unknown Zeron diagnostic code: " + code));
        if (explain.json()) {
            final var explanation = DiagnosticExplanations.find(code)
                    .orElseThrow(() -> new IOException("Missing bundled explanation for diagnostic "
                            + code + "."));
            System.out.print(ExplainJson.render(explanation));
            return 0;
        }
        try (final var resource = Zeron.class.getClassLoader()
                .getResourceAsStream(entry.explanationResource())) {
            if (resource == null) {
                throw new IOException("Missing bundled explanation for diagnostic " + code + ".");
            }
            final var markdown = new String(resource.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            System.out.print(ExplanationFormatter.format(markdown, colorEnabled()));
        }
        return 0;
    }

    private static int runGeneratedClass(final String className,
                                         final Path outputDirectory,
                                         final List<Path> libraries,
                                         final List<Path> javaClassPathRoots) throws IOException {
        return runGeneratedClass(className, outputDirectory, libraries, javaClassPathRoots,
                java.util.Map.of(), false);
    }

    private static int runGeneratedClass(final String className,
                                         final Path outputDirectory,
                                         final List<Path> libraries,
                                         final List<Path> javaClassPathRoots,
                                         final java.util.Map<String, String> systemProperties,
                                         final boolean outputToStderr) throws IOException {
        validateJavaClassPathRoots(javaClassPathRoots);
        loadLibraries(libraries);
        final Path runtimeLocation;
        try {
            runtimeLocation = Path.of(Zeron.class.getProtectionDomain().getCodeSource()
                    .getLocation().toURI()).toAbsolutePath().normalize();
        } catch (final java.net.URISyntaxException exception) {
            throw new IOException("Could not resolve the Zeron runtime classpath location.", exception);
        }
        final var classPathEntries = new ArrayList<String>();
        classPathEntries.add(outputDirectory.toAbsolutePath().normalize().toString());
        classPathEntries.add(runtimeLocation.toString());
        for (final var library : libraries) {
            classPathEntries.add(library.toAbsolutePath().normalize().toString());
        }
        for (final var root : javaClassPathRoots) {
            classPathEntries.add(root.toAbsolutePath().normalize().toString());
        }
        final var javaExecutable = Paths.get(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").toLowerCase().contains("win") ? "java.exe" : "java");
        final var command = new ArrayList<String>();
        command.add(javaExecutable.toString());
        // The compiler process may have a different export set than the child. Pass the
        // provider gate explicitly so `zeron run` uses the same backend contract.
        command.addAll(ContinuationProviderLoader.launcherArguments());
        final var requestedBackend = System.getProperty(ContinuationProviderLoader.BACKEND_PROPERTY);
        if (requestedBackend != null && !requestedBackend.isBlank()) {
            command.add("-D" + ContinuationProviderLoader.BACKEND_PROPERTY + "=" + requestedBackend);
        }
        for (final var property : systemProperties.entrySet()) {
            command.add("-D" + property.getKey() + "=" + property.getValue());
        }
        command.add("-cp");
        command.add(String.join(File.pathSeparator, classPathEntries));
        command.add(className);
        try {
            final var builder = new ProcessBuilder(command);
            if (!outputToStderr) return builder.inheritIO().start().waitFor();
            builder.redirectError(ProcessBuilder.Redirect.INHERIT);
            final var process = builder.start();
            try (final var reader = new java.io.BufferedReader(new java.io.InputStreamReader(
                    process.getInputStream(), java.nio.charset.StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) System.err.println(line);
            }
            return process.waitFor();
        } catch (final InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while running generated class " + className + ".", exception);
        }
    }

    public static void debug(final String message) {
        if (debugEnabled) System.err.println(message);
    }

    private static void runFiles(final List<String> paths,
                                 final List<Path> libraryRoots,
                                 final List<Path> javaClassPathRoots,
                                 final StandardLibraryMode standardLibraryMode,
                                 final Path outputDirectory,
                                 final CompilationOptions options) throws IOException {
        final var setup = resolveStandardLibrary(standardLibraryMode, libraryRoots);
        validateJavaClassPathRoots(javaClassPathRoots);
        final var units = new ArrayList<CompilationUnit>();
        for (final var path : paths) {
            final var sourcePath = Paths.get(path);
            final var bytes = Files.readAllBytes(sourcePath);
            final var source = new String(bytes, Charset.defaultCharset());
            rememberSource(sourcePath.toString(), source);
            final var result = Parser.of(Scanner.from(source, sourcePath.toString()).scanWithDiagnostics())
                    .parseCompilationUnitWithDiagnostics(sourcePath.toString());
            reportParseDiagnostics(result.diagnostics());
            units.add(result.compilationUnit());
        }
        if (hadError) {
            return;
        }
        final var packageName = units.getFirst().packageName();
        final var programName = packageName.isEmpty()
                ? sourceClassName(Paths.get(paths.getFirst()))
                : packageName + "." + sourceClassName(Paths.get(paths.getFirst()));
        runUnits(units, programName, packageName, setup.libraries(),
            setup.bundleStandardLibrarySources(), javaClassPathRoots, outputDirectory, options);
    }

    private static ProjectCompilation runProject(final List<Path> roots,
                                   final Path entry,
                                   final List<Path> libraryRoots,
                                   final List<Path> javaClassPathRoots,
                                   final List<Path> javaBuildSourceRoots,
                                   final StandardLibraryMode standardLibraryMode,
                                   final Path outputDirectory,
                                   final CompilationOptions options) throws IOException {
        final var setup = resolveStandardLibrary(standardLibraryMode, libraryRoots);
        validateJavaClassPathRoots(javaClassPathRoots);
        final var absoluteRoots = roots.stream().map(path -> path.toAbsolutePath().normalize()).toList();
        final var absoluteEntry = entry.isAbsolute()
                ? entry.normalize()
                : absoluteRoots.getFirst().resolve(entry).normalize();
        if (!Files.isRegularFile(absoluteEntry)
                || absoluteRoots.stream().noneMatch(absoluteEntry::startsWith)) {
            throw new IllegalArgumentException("Entry source must exist under a configured source root: " + entry);
        }

        final var sourcePaths = new java.util.TreeSet<Path>();
        for (final var root : absoluteRoots) {
            if (!Files.isDirectory(root)) throw new IllegalArgumentException("Source root is not a directory: " + root);
            try (final var paths = Files.walk(root)) {
                paths.filter(Files::isRegularFile)
                        .filter(path -> path.getFileName().toString().endsWith(".zn"))
                        .map(path -> path.toAbsolutePath().normalize())
                        .forEach(sourcePaths::add);
            }
        }
        if (!sourcePaths.contains(absoluteEntry)) {
            throw new IllegalArgumentException("Entry source was not discovered under configured roots: " + entry);
        }

        final var orderedSources = new ArrayList<Path>();
        orderedSources.add(absoluteEntry);
        sourcePaths.stream().filter(path -> !path.equals(absoluteEntry)).forEach(orderedSources::add);
        final var units = new ArrayList<CompilationUnit>();
        for (final var sourcePath : orderedSources) {
            final var sourceRootIndex = sourceRootIndex(absoluteRoots, sourcePath);
            final var relativePath = absoluteRoots.get(sourceRootIndex).relativize(sourcePath);
            final var relativeDirectory = relativePath.getParent() == null
                    ? ""
                    : relativePath.getParent().toString().replace('\\', '/').replace('/', '.');
            final var unitSourcePath = "root" + sourceRootIndex + "/"
                    + relativePath.toString().replace('\\', '/');
            final var source = Files.readString(sourcePath);
            rememberSource(unitSourcePath, source);
            final var result = Parser.of(Scanner.from(source, unitSourcePath)
                    .scanWithDiagnostics())
                    .parseCompilationUnitWithDiagnostics(unitSourcePath);
            reportParseDiagnostics(result.diagnostics());
            final var unit = result.compilationUnit();
            if (!unit.packageName().equals(relativeDirectory)) {
                reportParseDiagnostic(new Diagnostic(DiagnosticCatalog.PACKAGE_SOURCE_DIRECTORY_MISMATCH.code(),
                        Severity.ERROR,
                        "Package '" + (unit.packageName().isEmpty() ? "<default>" : unit.packageName())
                        + "' in " + sourcePath + " must match its directory under source root '"
                        + absoluteRoots.get(sourceRootIndex) + "' (expected '"
                        + (relativeDirectory.isEmpty() ? "<default>" : relativeDirectory) + "').",
                        new SourceSpan(unitSourcePath, new SourcePosition(1, 1, 0),
                                new SourcePosition(1, 1, 0)),
                        List.of(), List.of(), List.of()));
                continue;
            }
            units.add(unit);
        }
        if (hadError) {
            return null;
        }
        final var entryUnit = units.getFirst();
        final var programName = entryUnit.packageName().isEmpty()
                ? sourceClassName(absoluteEntry)
                : entryUnit.packageName() + "." + sourceClassName(absoluteEntry);
        final var hasJavaBuildSources = !javaBuildSourceRoots.isEmpty();
        if (hasJavaBuildSources) {
            cleanOutputDirectory(outputDirectory, units);
            if (!ProjectJavaCompiler.compile(javaBuildSourceRoots, javaClassPathRoots,
                    outputDirectory)) {
                return null;
            }
        }
        final var effectiveJavaClassPathRoots = hasJavaBuildSources
                ? ProjectJavaCompiler.effectiveJavaClassPath(outputDirectory, javaClassPathRoots)
                : List.copyOf(javaClassPathRoots);
        runUnits(units, programName, entryUnit.packageName(), setup.libraries(),
            setup.bundleStandardLibrarySources(), effectiveJavaClassPathRoots, outputDirectory, options,
            hasJavaBuildSources);
        return new ProjectCompilation(programName, setup.libraryRoots(),
                effectiveJavaClassPathRoots);
    }

    private static int sourceRootIndex(final List<Path> roots, final Path sourcePath) {
        var selectedIndex = -1;
        var selectedDepth = -1;
        for (var index = 0; index < roots.size(); index++) {
            final var root = roots.get(index);
            if (!sourcePath.startsWith(root)) continue;
            final var depth = root.getNameCount();
            if (depth > selectedDepth) {
                selectedIndex = index;
                selectedDepth = depth;
            }
        }
        if (selectedIndex < 0) {
            throw new IllegalArgumentException("Source file is outside configured roots: " + sourcePath);
        }
        return selectedIndex;
    }

    private static void runUnits(final List<CompilationUnit> units,
                                 final String outputClassName,
                                 final String packageName,
                     final List<ZeronLibraryIndex> libraries,
                                 final boolean bundleStandardLibrarySources,
                                 final List<Path> javaClassPathRoots,
                                 final Path outputDirectory,
                                 final CompilationOptions options) throws IOException {
        runUnits(units, outputClassName, packageName, libraries,
                bundleStandardLibrarySources, javaClassPathRoots, outputDirectory, options, false);
    }

    private static void runUnits(final List<CompilationUnit> units,
                                 final String outputClassName,
                                 final String packageName,
                                 final List<ZeronLibraryIndex> libraries,
                                 final boolean bundleStandardLibrarySources,
                                 final List<Path> javaClassPathRoots,
                                 final Path outputDirectory,
                                 final CompilationOptions options,
                                 final boolean preserveGeneratedJavaDirectory) throws IOException {
        final var compiler = CompilationService.forCompilationUnits(
                        units, outputClassName, packageName, libraries,
                        bundleStandardLibrarySources, javaClassPathRoots, FunctionBindingRegistry.standard(),
                        outputDirectory, options);
        final var resolution = compiler.resolveWithDiagnostics();
        resolution.errors().forEach(Zeron::reportResolutionDiagnostic);
        if (!resolution.errors().isEmpty()) return;

        cleanOutputDirectory(outputDirectory, units, preserveGeneratedJavaDirectory);
        final var compilation = compiler.compileWithDiagnostics();
        compilation.diagnostics().forEach(Zeron::reportCompilationDiagnostic);
    }

    static void cleanOutputDirectory(final Path outputDirectory,
                                     final List<CompilationUnit> units) throws IOException {
        cleanOutputDirectory(outputDirectory, units, false);
    }

    static void cleanOutputDirectory(final Path outputDirectory,
                                     final List<CompilationUnit> units,
                                     final boolean preserveGeneratedJavaDirectory) throws IOException {
        final var target = outputDirectory.toAbsolutePath().normalize();
        final var currentDirectory = Path.of("").toAbsolutePath().normalize();
        if (target.getParent() == null) {
            throw new IllegalArgumentException("Refusing to clean the filesystem root as an output directory.");
        }
        if (target.equals(currentDirectory)) {
            throw new IllegalArgumentException(
                    "Refusing to clean the current directory as an output directory: " + target);
        }
        final var home = System.getProperty("user.home");
        if (home != null && !home.isBlank()
                && target.equals(Path.of(home).toAbsolutePath().normalize())) {
            throw new IllegalArgumentException(
                    "Refusing to clean the user home directory as an output directory: " + target);
        }
        if (Files.exists(target) && !Files.isDirectory(target)) {
            throw new IllegalArgumentException("Output path is not a directory: " + target);
        }
        if (Files.exists(target.resolve("zeron.toml")) || Files.exists(target.resolve(".git"))) {
            throw new IllegalArgumentException(
                    "Refusing to clean a project or repository directory as an output directory: " + target);
        }
        for (final var unit : units) {
            final var sourcePath = unit.sourcePath();
            if (sourcePath == null || sourcePath.isBlank()) continue;
            final var source = Path.of(sourcePath).toAbsolutePath().normalize();
            if (source.startsWith(target)) {
                throw new IllegalArgumentException("Refusing to clean output directory " + target
                        + " because it contains compilation source " + source + ".");
            }
        }
        Files.createDirectories(target);
        try (final var entries = Files.list(target)) {
            for (final var entry : entries.toList()) {
                if (preserveGeneratedJavaDirectory
                        && entry.getFileName().toString().equals("java")) {
                    continue;
                }
                deleteTree(entry);
            }
        }
    }

    static List<ZeronLibraryIndex> loadLibraries(final List<Path> libraryRoots) throws IOException {
        final var libraries = new ArrayList<ZeronLibraryIndex>();
        for (final var root : libraryRoots) {
            libraries.add(Files.isDirectory(root)
                    ? ZeronLibraryIndex.readFromDirectory(root)
                    : ZeronLibraryIndex.readFromJar(root));
        }
        return List.copyOf(libraries);
    }

    record ProjectCompilation(String mainClass, List<Path> libraryRoots,
                              List<Path> javaClassPathRoots) {
        ProjectCompilation {
            libraryRoots = List.copyOf(libraryRoots);
            javaClassPathRoots = List.copyOf(javaClassPathRoots);
        }
    }

    record StandardLibrarySetup(boolean bundleStandardLibrarySources,
                                List<Path> libraryRoots,
                                List<ZeronLibraryIndex> libraries) {
        StandardLibrarySetup {
            libraryRoots = List.copyOf(libraryRoots);
            libraries = List.copyOf(libraries);
        }
    }

    static StandardLibrarySetup resolveStandardLibrary(final StandardLibraryMode mode,
                                                       final List<Path> libraryRoots) throws IOException {
        return resolveStandardLibrary(mode, libraryRoots, getZeronCommandHome());
    }

    static StandardLibrarySetup resolveStandardLibrary(final StandardLibraryMode mode,
                                                       final List<Path> libraryRoots,
                                                       final Path home) throws IOException {
        final var libraries = loadLibraries(libraryRoots);
        if (mode == StandardLibraryMode.SOURCE) {
            return new StandardLibrarySetup(true, libraryRoots, libraries);
        }
        if (exportsStandardLibrary(libraries)) {
            return new StandardLibrarySetup(false, libraryRoots, libraries);
        }
        final var bundledJar = bundledStandardLibraryJar(home);
        if (bundledJar.isPresent()) {
            try {
                final var resolvedRoots = new ArrayList<>(libraryRoots);
                resolvedRoots.add(bundledJar.get());
                final var resolvedLibraries = new ArrayList<>(libraries);
                resolvedLibraries.add(ZeronLibraryIndex.readFromJar(bundledJar.get()));
                return new StandardLibrarySetup(false, resolvedRoots, resolvedLibraries);
            } catch (final IOException incompatible) {
                if (mode == StandardLibraryMode.COMPILED) {
                    throw new IllegalArgumentException("Compiled standard-library mode found an incompatible "
                            + "library at " + bundledJar.get() + ": " + incompatible.getMessage()
                            + " Install a matching Zeron release, add one to [dependencies].zeron-libraries, "
                            + "or set [platform].stdlib = \"source\".", incompatible);
                }
                debug("Installed compiled standard library is incompatible; "
                        + "using bundled standard-library sources: " + incompatible.getMessage());
            }
        }
        if (mode == StandardLibraryMode.COMPILED) {
            throw new IllegalArgumentException("Compiled standard-library mode requires a standard-library "
                    + "library. Install a Zeron release that bundles lib/zeron-stdlib-*.jar, add one to "
                    + "[dependencies].zeron-libraries, or set [platform].stdlib = \"source\".");
        }
        debug("No compiled standard library found; using bundled standard-library sources.");
        return new StandardLibrarySetup(true, libraryRoots, libraries);
    }

    private static boolean exportsStandardLibrary(final List<ZeronLibraryIndex> libraries) {
        final var availableTypes = libraries.stream()
                .flatMap(library -> library.declarations().stream())
                .map(declaration -> declaration.qualifiedName())
                .collect(java.util.stream.Collectors.toSet());
        return availableTypes.containsAll(STANDARD_LIBRARY_TYPES);
    }

    private static String getSystemPath() {
        final var env = System.getenv();
        if (env.containsKey("Path")) return env.get("Path");
        if (env.containsKey("PATH")) return env.get("PATH");

        // Fallback: Case-insensitive search just to be safe
        return env.entrySet().stream()
                .filter(e -> "PATH".equalsIgnoreCase(e.getKey()))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElse(null);
    }

    static Path getZeronCommandHome() {
        final var configuredHome = System.getProperty("zeron.home");
        if (configuredHome != null && !configuredHome.isBlank()) {
            return Path.of(configuredHome).toAbsolutePath().normalize();
        }
        return getCommandHome(getSystemPath(), "zeron").orElseThrow(() -> new IllegalArgumentException("No Zeron installation found."));
    }

    static Optional<Path> getCommandHome(final String pathEnvironment, final String comand) {
        if (pathEnvironment == null) return Optional.empty();

        // Windows expects extensions like .exe or .cmd, whereas Unix doesn't
        boolean isWindows = System.getProperty("os.name").toLowerCase().contains("win");
        String[] extensions = isWindows ? new String[]{ ".exe", ".cmd", ".bat" } : new String[]{""};

        // 2. Split by the OS-safe separator (';' on Windows)
        return Arrays.stream(pathEnvironment.split(File.pathSeparator))
            .map(Paths::get)
            // 3. For each directory, check if the command file actually exists
            .flatMap(dir -> Arrays.stream(extensions).map(ext -> dir.resolve(comand + ext)))
            .filter(Files::isRegularFile)   // Ensures it's a file, not a directory
            .filter(Files::isExecutable)    // Ensures we actually have rights to run it
            .map(Path::getParent)           // Discard the command, so {installation.home}/bin
            .map(Path::getParent)           // We don't need bin, we need the installation home
            .findFirst();
    }

    public static Optional<Path> bundledStandardLibraryJar() throws IOException {
        return bundledStandardLibraryJar(getZeronCommandHome());
    }

    static Optional<Path> bundledStandardLibraryJar(final Path installationHome) throws IOException {
        if (installationHome == null) return Optional.empty();
        final var libraryDirectory = installationHome.resolve("lib");
        if (!Files.isDirectory(libraryDirectory)) return Optional.empty();
        try (final var entries = Files.list(libraryDirectory)) {
            final var candidates = entries
                    .filter(Files::isRegularFile)
                    .filter(path -> {
                        final var name = path.getFileName().toString();
                        return name.startsWith("zeron-stdlib-") && name.endsWith(".jar");
                    })
                    .sorted()
                    .toList();
            if (candidates.isEmpty()) return Optional.empty();
            if (candidates.size() > 1) {
                throw new IllegalArgumentException("Multiple compiled standard libraries found in "
                        + libraryDirectory + ": " + candidates);
            }
            return Optional.of(candidates.getFirst());
        }
    }

    private static void buildStandardLibrary(final Path outputDirectory) throws IOException {
        final var compiler = CompilationService.forStandardLibrary(outputDirectory);
        final var resolution = compiler.resolveWithDiagnostics();
        resolution.errors().forEach(Zeron::reportResolutionDiagnostic);
        if (!resolution.errors().isEmpty()) return;
        cleanOutputDirectory(outputDirectory, List.of());
        compiler.compileWithDiagnostics().diagnostics().forEach(Zeron::reportCompilationDiagnostic);
    }

    private static void deleteTree(final Path path) throws IOException {
        if (!Files.exists(path)) return;
        try (final var paths = Files.walk(path)) {
            for (final var file : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(file);
            }
        }
    }

    static void validateJavaClassPathRoots(final List<Path> roots) {
        for (final var root : roots) {
            if (Files.isDirectory(root)) continue;
            if (Files.isRegularFile(root)
                    && root.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".jar")) {
                continue;
            }
            throw new IllegalArgumentException(
                    "Java classpath root must be an existing class directory or .jar file: " + root);
        }
    }

    private static String sourceClassName(final java.nio.file.Path sourcePath) {
        final var fileName = sourcePath.getFileName().toString();
        final var extensionStart = fileName.lastIndexOf('.');
        final var className = extensionStart > 0 ? fileName.substring(0, extensionStart) : fileName;
        if (className.isBlank() || className.contains(".")) {
            throw new IllegalArgumentException(
                    "Source filename must produce a valid default-package class name: " + fileName);
        }
        return className;
    }

    public static void error(final int line, final String message) {
        reportParseDiagnostic(new Diagnostic(DiagnosticCatalog.INVALID_DECLARATION.code(), Severity.ERROR, message,
                SourceSpan.line(null, line), List.of(), List.of(), List.of()));
    }

    public static void error(final SourceSpan span, final String message) {
        reportParseDiagnostic(new Diagnostic(DiagnosticCatalog.INVALID_DECLARATION.code(), Severity.ERROR, message,
                span, List.of(), List.of(), List.of()));
    }

    static void beginReplSubmission() {
        hadError = false;
        hadResolutionError = false;
        hadCompilationError = false;
        hadWarning = false;
        hadLintError = false;
        suppressWarnings = false;
        warnings.clear();
        warningKeys.clear();
        lintErrors.clear();
        lintErrorKeys.clear();
        sourceLines.clear();
    }

    static void reportParseDiagnostics(final List<Diagnostic> diagnostics) {
        diagnostics.forEach(Zeron::reportParseDiagnostic);
    }

    public static void reportDiagnostic(final Diagnostic diagnostic) {
        if (jsonDiagnostics) {
            emittedDiagnostics.add(diagnostic);
            return;
        }
        final var record = DiagnosticRecord.of(diagnostic);
        final var colorize = colorEnabled();
        human(DiagnosticFormatter.format(record, Zeron::sourceLine, colorize));
        if (record.explanation().isPresent()) {
            final var help = "  = help: Run 'zeron explain " + diagnostic.code() + "' for more information.";
            human(colorize
                    ? "\u001b[32m  = help:\u001b[0m Run 'zeron explain " + diagnostic.code()
                            + "' for more information."
                    : help);
        }
    }

    private static void human(final String text) {
        if (humanToStderr) {
            System.err.println(text);
        } else {
            println(text);
        }
    }

    private static void flushJsonDiagnostics() {
        if (!jsonDiagnostics) return;
        final var document = DiagnosticsJson.render(diagnosticsCommand, emittedDiagnostics);
        System.err.print(document);
        System.err.flush();
    }

    static void setDenyWarnings(final boolean value) {
        denyWarnings = value;
    }

    static void setHumanToStderr(final boolean value) {
        humanToStderr = value;
    }

    static boolean warningWasProduced() {
        return hadWarning;
    }

    static void cancelJsonDiagnostics() {
        jsonDiagnostics = false;
    }

    private static boolean colorEnabled() {
        return !replSession && TerminalColorSupport.isEnabled();
    }

    public static void reportParseDiagnostic(final Diagnostic diagnostic) {
        reportDiagnostic(diagnostic);
        if (diagnostic.severity() == Severity.ERROR) hadError = true;
    }

    public static void reportParseError(final Token token, final String message) {
        reportParseDiagnostic(new Diagnostic(DiagnosticCatalog.EXPECTED_SYNTAX.code(), Severity.ERROR, message,
                token.span(), List.of(), List.of(), List.of()));
    }

    public static void error(final Token token, final String message) {
        reportParseDiagnostic(Diagnostic.atToken(DiagnosticCatalog.EXPECTED_SYNTAX, token,
                token.span().sourcePath(), message));
    }

    public static void resolutionError(final ResolutionError error) {
        throw error;
    }

    public static void reportResolutionError(final ResolutionError error) {
        reportResolutionDiagnostic(error.toDiagnostic(error.sourcePath));
    }

    public static void reportResolutionDiagnostic(final Diagnostic diagnostic) {
        if (suppressWarnings && diagnostic.severity() == Severity.WARNING) return;
        reportStageDiagnostic(diagnostic);
        if (diagnostic.severity() == Severity.ERROR) hadResolutionError = true;
    }

    public static void reportCompilationDiagnostic(final Diagnostic diagnostic) {
        if (suppressWarnings && diagnostic.severity() == Severity.WARNING) return;
        reportStageDiagnostic(diagnostic);
        if (diagnostic.severity() == Severity.ERROR) hadCompilationError = true;
    }

    public static void warning(final Token token, final DiagnosticCatalog.Entry entry,
                               final String message) {
        warning(Diagnostic.atToken(entry, token, token.span().sourcePath(), message));
    }

    /// Reports a non-fatal diagnostic. Warnings share the formatter and source spans with errors but
    /// never set an error flag, so the current stage keeps running.
    public static void warning(final Diagnostic diagnostic) {
        final var key = diagnostic.code() + "|" + diagnostic.primarySpan() + "|"
                + diagnostic.message();
        if (!warningKeys.add(key)) return;
        warnings.add(diagnostic);
        hadWarning = true;
        if (!suppressWarnings) reportStageDiagnostic(diagnostic);
    }

    public static List<Diagnostic> warnings() {
        return List.copyOf(warnings);
    }

    /// Selects the effective lint policy for subsequent lint emission. Callers set it before any
    /// phase that can report a lint, so parser-local advisories honor the same policy as the
    /// post-resolution pass.
    public static void setLintPolicy(final LintPolicy policy) {
        lintPolicy = policy == null ? LintPolicy.DEFAULT : policy;
    }

    public static LintPolicy lintPolicy() {
        return lintPolicy;
    }

    /// Reports one lint rule at the offending token. `allow` produces nothing, `warn` delegates to
    /// the warning channel, and `deny` records a non-throwing error-severity diagnostic that the
    /// resolver merges into its error list.
    public static void lint(final Token token, final DiagnosticCatalog.Entry entry,
                            final String message) {
        lint(Diagnostic.atToken(entry, token, token.span().sourcePath(), message));
    }

    public static void lint(final Diagnostic diagnostic) {
        final var rule = LintRegistry.find(diagnostic.code()).orElse(null);
        if (rule == null) {
            warning(diagnostic);
            return;
        }
        switch (lintPolicy.levelFor(rule)) {
            case ALLOW -> {
            }
            case WARN -> warning(diagnostic);
            case DENY -> {
                final var key = diagnostic.code() + "|" + diagnostic.primarySpan() + "|"
                        + diagnostic.message();
                if (!lintErrorKeys.add(key)) return;
                lintErrors.add(new Diagnostic(diagnostic.code(), Severity.ERROR,
                        diagnostic.message(), diagnostic.primarySpan(), diagnostic.labels(),
                        diagnostic.notes(), diagnostic.helps(), diagnostic.suggestions()));
                hadLintError = true;
            }
        }
    }

    /// Returns the deny-level lint diagnostics produced since the previous drain and clears them.
    /// The resolver calls this once per compilation so each result owns its lint errors exactly
    /// once, including parser- and symbol-local ones.
    public static List<Diagnostic> drainLintErrors() {
        if (lintErrors.isEmpty()) return List.of();
        final var drained = List.copyOf(lintErrors);
        lintErrors.clear();
        lintErrorKeys.clear();
        return drained;
    }

    /// Starts a fresh warning collection without disturbing error state, used by repeated
    /// language-server analyses that parse several files before resolving them.
    public static void clearWarnings() {
        warnings.clear();
        warningKeys.clear();
        hadWarning = false;
        lintErrors.clear();
        lintErrorKeys.clear();
        hadLintError = false;
    }

    private static void reportStageDiagnostic(final Diagnostic diagnostic) {
        reportDiagnostic(diagnostic);
    }

    static void rememberSource(final String sourcePath, final String source) {
        sourceLines.put(sourcePath, source.lines().toList());
    }

    static String sourceLine(final String sourcePath, final int lineNumber) {
        final var lines = sourceLines.get(sourcePath);
        if (lines == null || lineNumber < 1 || lineNumber > lines.size()) return null;
        return lines.get(lineNumber - 1);
    }
}
