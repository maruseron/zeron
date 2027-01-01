package com.maruseron.zeron.cli;

import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.compile.CompilationOptions;
import com.maruseron.zeron.compile.CompilationService;
import com.maruseron.zeron.diagnostic.Diagnostic;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.diagnostic.LintConfiguration;
import com.maruseron.zeron.diagnostic.LintPolicy;
import com.maruseron.zeron.diagnostic.RunDiagnostics;
import com.maruseron.zeron.diagnostic.Severity;
import com.maruseron.zeron.diagnostic.SourcePosition;
import com.maruseron.zeron.diagnostic.SourceSpan;
import com.maruseron.zeron.domain.FunctionBindingRegistry;
import com.maruseron.zeron.project.ProjectManifest;
import com.maruseron.zeron.project.ProjectStandardLibraryResolver;
import com.maruseron.zeron.project.StandardLibraryMode;
import com.maruseron.zeron.project.StandardLibrarySetup;
import com.maruseron.zeron.scan.Scanner;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;

/// ZEP-0241: lightweight single-file or stdin front-end checking. It reuses the project source
/// universe and manifest configuration, runs the same parse and resolution path as a build, runs
/// the pre-emission static checks, and never writes bytecode, generated sources, API indexes, or
/// reports.
final class CheckCommand {
    private CheckCommand() {}

    private record SourceFile(Path path, String compilerPath, Path packageRoot, String relativeDirectory) {
        SourceFile {
            compilerPath = compilerPath.replace('\\', '/');
        }
    }

    private record ProjectContext(ProjectManifest manifest, Path baseDirectory, List<Path> roots) {}

    static int run(final CliApplication application, final CliParser.Check invocation) {
        application.setHumanToStderr(true);
        try {
            return analyze(application, invocation);
        } catch (final IOException exception) {
            application.cancelJsonDiagnostics();
            System.err.println("error: " + exception.getMessage());
            return 2;
        } catch (final IllegalArgumentException exception) {
            application.cancelJsonDiagnostics();
            System.err.println("error: " + exception.getMessage());
            return 2;
        } finally {
            application.setHumanToStderr(false);
        }
    }

    private static int analyze(final CliApplication application, final CliParser.Check invocation) throws IOException {
        final var inputArgument = invocation.input().orElse("-");
        final var stdin = inputArgument.equals("-");
        final Path namedFile =
                stdin ? null : Path.of(inputArgument).toAbsolutePath().normalize();
        final var manifestPath = resolveManifest(
                invocation.manifest(), stdin ? Path.of("").toAbsolutePath().normalize() : namedFile.getParent());
        if (manifestPath.isEmpty() && stdin) {
            throw new IllegalArgumentException("Standard input requires a project manifest or project root; "
                    + "pass --manifest <file> or run from a project directory.");
        }

        final ProjectContext project;
        final ProjectManifest manifest;
        final List<SourceFile> sources;
        final StandardLibrarySetup setup;
        final List<Path> javaClassPathRoots;
        final CompilationOptions options;
        final boolean denyWarnings;
        final RunDiagnostics runDiagnostics;
        if (manifestPath.isPresent()) {
            final var absoluteManifest = manifestPath.get().toAbsolutePath().normalize();
            manifest = ProjectManifest.load(absoluteManifest);
            project = prepareProject(manifest, absoluteManifest, namedFile);
            final var matchedTarget = namedFile == null ? null : matchingTarget(manifest, namedFile);
            final var targetLints = matchedTarget == null ? LintConfiguration.EMPTY : matchedTarget.lints();
            final var lintPolicy = new LintPolicy(List.of(targetLints, manifest.lints()));
            runDiagnostics = new RunDiagnostics(lintPolicy, application::reportRunWarning);
            denyWarnings = invocation.denyWarningsOverride() != null
                    ? invocation.denyWarningsOverride()
                    : matchedTarget != null ? matchedTarget.denyWarnings() : manifest.denyWarnings();
            application.setDenyWarnings(denyWarnings);
            setup = ProjectStandardLibraryResolver.resolve(
                    manifest.standardLibraryMode(), manifest.libraryRoots(), application::debug);
            ProjectStandardLibraryResolver.validateJavaClassPathRoots(manifest.javaClassPathRoots());
            javaClassPathRoots = manifest.javaClassPathRoots();
            options = manifest.compilationOptions().withLintPolicy(lintPolicy);
            sources = collectProjectSources(project, namedFile, stdin);
        } else {
            manifest = null;
            project = null;
            if (namedFile == null) {
                throw new IllegalArgumentException("Standard input requires a project manifest or project root.");
            }
            runDiagnostics = new RunDiagnostics(LintPolicy.DEFAULT, application::reportRunWarning);
            denyWarnings = Boolean.TRUE.equals(invocation.denyWarningsOverride());
            application.setDenyWarnings(denyWarnings);
            setup = ProjectStandardLibraryResolver.resolve(StandardLibraryMode.DEFAULT, List.of(), application::debug);
            javaClassPathRoots = List.of();
            options = CompilationOptions.DEFAULT;
            sources = collectStandaloneSources(namedFile, inputArgument);
        }
        return analyzeSources(
                application,
                sources,
                setup,
                javaClassPathRoots,
                options,
                denyWarnings,
                project != null
                        ? project.baseDirectory()
                        : Path.of("").toAbsolutePath().normalize(),
                manifest != null ? manifest : null,
                stdin,
                runDiagnostics);
    }

    private static Optional<Path> resolveManifest(final Optional<Path> explicit, final Path startDirectory) {
        if (explicit.isPresent()) return explicit;
        var directory =
                startDirectory == null ? null : startDirectory.toAbsolutePath().normalize();
        while (directory != null) {
            final var candidate = directory.resolve("zeron.toml");
            if (Files.exists(candidate)) return Optional.of(candidate);
            directory = directory.getParent();
        }
        return Optional.empty();
    }

    private static ProjectContext prepareProject(
            final ProjectManifest manifest, final Path manifestPath, final Path namedFile) {
        final var baseDirectory = manifestPath.toAbsolutePath().normalize().getParent();
        if (baseDirectory == null) {
            throw new IllegalArgumentException("Project manifest must have a parent directory: " + manifestPath);
        }
        final var sourceRoots = manifest.sourceRoots().stream()
                .map(path -> path.toAbsolutePath().normalize())
                .toList();
        for (final var root : sourceRoots) {
            if (!Files.isDirectory(root)) {
                throw new IllegalArgumentException("Project source root is not a directory: " + root);
            }
            if (!Files.isReadable(root)) {
                throw new IllegalArgumentException("Project source root is not readable: " + root);
            }
        }
        final var roots = new ArrayList<Path>(sourceRoots);
        if (namedFile != null) {
            final var absolute = namedFile.toAbsolutePath().normalize();
            var inTestRoot = false;
            for (final var testRoot : manifest.testRoots()) {
                final var normalized = testRoot.toAbsolutePath().normalize();
                if (!absolute.startsWith(normalized)) continue;
                if (!Files.isDirectory(normalized)) {
                    throw new IllegalArgumentException("Project test root is not a directory: " + normalized);
                }
                if (!Files.isReadable(normalized)) {
                    throw new IllegalArgumentException("Project test root is not readable: " + normalized);
                }
                inTestRoot = true;
            }
            if (inTestRoot) {
                for (final var testRoot : manifest.testRoots()) {
                    final var normalized = testRoot.toAbsolutePath().normalize();
                    if (Files.isDirectory(normalized) && !roots.contains(normalized)) {
                        roots.add(normalized);
                    }
                }
            }
        }
        return new ProjectContext(manifest, baseDirectory, List.copyOf(roots));
    }

    private static ProjectManifest.ProjectTarget matchingTarget(final ProjectManifest manifest, final Path namedFile) {
        final var absolute = namedFile.toAbsolutePath().normalize();
        final var defaultName = manifest.defaultTargetName().orElse(null);
        ProjectManifest.ProjectTarget chosen = null;
        for (final var target : manifest.effectiveTargets()) {
            final var entry = target.entry();
            if (entry == null) continue;
            if (!entry.toAbsolutePath().normalize().equals(absolute)) continue;
            if (defaultName != null && target.name().equals(defaultName)) return target;
            if (chosen == null) chosen = target;
        }
        return chosen;
    }

    private static List<SourceFile> collectProjectSources(
            final ProjectContext project, final Path namedFile, final boolean stdin) throws IOException {
        final var paths = new TreeSet<Path>();
        for (final var root : project.roots()) {
            try (final var walk = Files.walk(root)) {
                walk.filter(Files::isRegularFile)
                        .filter(path -> path.getFileName().toString().endsWith(".zn"))
                        .map(path -> path.toAbsolutePath().normalize())
                        .forEach(paths::add);
            }
        }
        if (namedFile != null) paths.add(namedFile.toAbsolutePath().normalize());

        final var orderedPaths = new ArrayList<Path>();
        if (namedFile != null) {
            orderedPaths.add(namedFile.toAbsolutePath().normalize());
        } else if (stdin && project.manifest().entry() != null) {
            final var entry = project.manifest().entry().toAbsolutePath().normalize();
            if (paths.contains(entry)) orderedPaths.add(entry);
        }
        paths.stream().filter(path -> !orderedPaths.contains(path)).forEach(orderedPaths::add);

        final var sources = new ArrayList<SourceFile>();
        if (stdin) sources.add(new SourceFile(null, "<stdin>", null, null));
        for (final var path : orderedPaths) {
            final var rootIndex = containingRootIndex(project.roots(), path);
            final Path packageRoot = rootIndex < 0 ? null : project.roots().get(rootIndex);
            final String relativeDirectory;
            if (packageRoot == null) {
                relativeDirectory = null;
            } else {
                final var relative = packageRoot.relativize(path);
                relativeDirectory = relative.getParent() == null
                        ? ""
                        : relative.getParent().toString().replace('\\', '/').replace('/', '.');
            }
            final String compilerPath;
            if (path.startsWith(project.baseDirectory())) {
                compilerPath = "root0/"
                        + project.baseDirectory().relativize(path).toString().replace('\\', '/');
            } else if (rootIndex >= 0) {
                compilerPath = "root" + rootIndex + "/"
                        + project.roots()
                                .get(rootIndex)
                                .relativize(path)
                                .toString()
                                .replace('\\', '/');
            } else {
                compilerPath = path.toString();
            }
            sources.add(new SourceFile(path, compilerPath, packageRoot, relativeDirectory));
        }
        return sources;
    }

    private static int containingRootIndex(final List<Path> roots, final Path path) {
        var selected = -1;
        var depth = -1;
        for (var index = 0; index < roots.size(); index++) {
            final var root = roots.get(index);
            if (!path.startsWith(root)) continue;
            final var candidateDepth = root.getNameCount();
            if (candidateDepth > depth) {
                selected = index;
                depth = candidateDepth;
            }
        }
        return selected;
    }

    private static List<SourceFile> collectStandaloneSources(final Path namedFile, final String inputArgument)
            throws IOException {
        final var absolute = namedFile.toAbsolutePath().normalize();
        final var source = Files.readString(absolute);
        final var parsed = Parser.of(Scanner.from(source, inputArgument).scanWithDiagnostics())
                .parseCompilationUnitWithDiagnostics(inputArgument);
        final var packageName = parsed.compilationUnit().packageName();
        final var root = standaloneRoot(absolute, packageName);
        final var discovered = new TreeSet<Path>();
        if (root != null && Files.isDirectory(root)) {
            try (final var walk = Files.walk(root)) {
                walk.filter(Files::isRegularFile)
                        .filter(path -> path.getFileName().toString().endsWith(".zn"))
                        .map(path -> path.toAbsolutePath().normalize())
                        .forEach(discovered::add);
            }
        }
        final var sources = new ArrayList<SourceFile>();
        sources.add(new SourceFile(absolute, inputArgument, null, null));
        for (final var path : discovered) {
            if (path.equals(absolute)) continue;
            final var compilerPath = root.relativize(path).toString().replace('\\', '/');
            sources.add(new SourceFile(path, compilerPath, null, null));
        }
        return sources;
    }

    private static Path standaloneRoot(final Path file, final String packageName) {
        final var parent = file.getParent();
        if (parent == null) return null;
        if (packageName == null || packageName.isBlank()) return parent;
        final var segments = packageName.split("\\.");
        var current = parent;
        for (var index = segments.length - 1; index >= 0; index--) {
            if (current == null
                    || current.getFileName() == null
                    || !current.getFileName().toString().equals(segments[index])) {
                return parent;
            }
            current = current.getParent();
        }
        return current == null ? parent : current;
    }

    private static int analyzeSources(
            final CliApplication application,
            final List<SourceFile> sources,
            final StandardLibrarySetup setup,
            final List<Path> javaClassPathRoots,
            final CompilationOptions options,
            final boolean denyWarnings,
            final Path baseDirectory,
            final ProjectManifest manifest,
            final boolean stdin,
            final RunDiagnostics runDiagnostics)
            throws IOException {
        final var units = new ArrayList<CompilationUnit>();
        var parseErrors = false;
        for (final var source : sources) {
            final var text = source.path() == null ? readStdin() : Files.readString(source.path());
            application.rememberSource(source.compilerPath(), text);
            final var result = Parser.of(
                            Scanner.from(text, source.compilerPath()).scanWithDiagnostics(), runDiagnostics)
                    .parseCompilationUnitWithDiagnostics(source.compilerPath());
            for (final var diagnostic : result.diagnostics()) {
                application.reportParseDiagnostic(diagnostic);
                if (diagnostic.severity() == Severity.ERROR) parseErrors = true;
            }
            final var unit = result.compilationUnit();
            if (source.packageRoot() != null
                    && source.relativeDirectory() != null
                    && !unit.packageName().equals(source.relativeDirectory())) {
                final var diagnostic = new Diagnostic(
                        DiagnosticCatalog.PACKAGE_SOURCE_DIRECTORY_MISMATCH.code(),
                        Severity.ERROR,
                        "Package '" + (unit.packageName().isEmpty() ? "<default>" : unit.packageName()) + "' in "
                                + source.path()
                                + " must match its directory under source root '"
                                + source.packageRoot() + "' (expected '"
                                + (source.relativeDirectory().isEmpty() ? "<default>" : source.relativeDirectory())
                                + "').",
                        new SourceSpan(source.compilerPath(), new SourcePosition(1, 1, 0), new SourcePosition(1, 1, 0)),
                        List.of(),
                        List.of(),
                        List.of());
                application.reportParseDiagnostic(diagnostic);
                parseErrors = true;
                continue;
            }
            units.add(unit);
        }
        if (parseErrors) return 1;
        if (units.isEmpty()) return 0;

        final var packageName = units.getFirst().packageName();
        final String programName;
        if (stdin) {
            programName = packageName.isEmpty() ? "$Check" : packageName + ".$Check";
        } else {
            final var sourceFile = sources.getFirst().path();
            programName = packageName.isEmpty()
                    ? sourceClassName(sourceFile)
                    : packageName + "." + sourceClassName(sourceFile);
        }
        final var outputDirectory = manifest != null ? manifest.outputDirectory() : Path.of("dist");
        final var compiler = CompilationService.forCompilationUnits(
                units,
                programName,
                packageName,
                setup.libraries(),
                setup.bundleStandardLibrarySources(),
                javaClassPathRoots,
                FunctionBindingRegistry.standard(),
                outputDirectory,
                options,
                runDiagnostics);
        final var resolution = compiler.resolveWithDiagnostics();
        var hasErrors = false;
        for (final var diagnostic : resolution.errors()) {
            application.reportResolutionDiagnostic(diagnostic);
            if (diagnostic.severity() == Severity.ERROR) hasErrors = true;
        }
        if (hasErrors) return 1;

        final var frontEnd = compiler.checkWithDiagnostics();
        for (final var diagnostic : frontEnd.errors()) {
            application.reportCompilationDiagnostic(diagnostic);
            if (diagnostic.severity() == Severity.ERROR) hasErrors = true;
        }
        if (hasErrors) return 1;
        return denyWarnings && !runDiagnostics.warnings().isEmpty() ? 1 : 0;
    }

    private static String readStdin() throws IOException {
        return new String(System.in.readAllBytes(), StandardCharsets.UTF_8);
    }

    private static String sourceClassName(final Path sourcePath) {
        final var fileName = sourcePath.getFileName().toString();
        final var extensionStart = fileName.lastIndexOf('.');
        final var className = extensionStart > 0 ? fileName.substring(0, extensionStart) : fileName;
        if (className.isBlank() || className.contains(".")) {
            throw new IllegalArgumentException(
                    "Source filename must produce a valid default-package class name: " + fileName);
        }
        return className;
    }
}
