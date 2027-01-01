package com.maruseron.zeron.project;

import com.maruseron.zeron.analize.ResolutionResult;
import com.maruseron.zeron.api.PublicMemberCatalog;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.ast.StandardLibrary;
import com.maruseron.zeron.compile.CompilationOptions;
import com.maruseron.zeron.compile.CompilationService;
import com.maruseron.zeron.diagnostic.Diagnostic;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.diagnostic.LintPolicy;
import com.maruseron.zeron.diagnostic.RunDiagnostics;
import com.maruseron.zeron.diagnostic.Severity;
import com.maruseron.zeron.diagnostic.SourcePosition;
import com.maruseron.zeron.diagnostic.SourceSpan;
import com.maruseron.zeron.domain.JavaClassPath;
import com.maruseron.zeron.scan.Scanner;
import com.maruseron.zeron.scan.Token;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CancellationException;
import java.util.function.Consumer;

public final class ProjectAnalysisWorkspace {
    public record Overlay(int version, String text) {
        public Overlay {
            if (version < 0) throw new IllegalArgumentException("Document version must not be negative.");
            Objects.requireNonNull(text);
        }
    }

    public static final class Snapshot {
        private final Map<Path, List<Diagnostic>> diagnostics;
        private final Map<Path, List<Token>> tokens;
        private final Map<Path, String> sourceText;
        private final Map<String, Path> filesByCompilerPath;
        private final List<CompilationUnit> units;
        private final List<CompilationUnit> previewUnits;
        private final List<Diagnostic> unassociatedDiagnostics;
        private final Optional<ResolutionResult> resolution;
        private final Optional<PublicMemberCatalog> memberCatalog;
        private final Map<String, String> libraryDocumentation;
        private final List<com.maruseron.zeron.domain.ZeronLibraryIndex> libraries;
        private final List<CompilationUnit> compilerUnits;
        private final JavaClassPath javaClassPath;
        private final List<Path> javaSourceRoots;
        private final List<Path> javaSourceArchives;

        private Snapshot(
                final Map<Path, List<Diagnostic>> diagnostics,
                final Map<Path, List<Token>> tokens,
                final Map<Path, String> sourceText,
                final Map<String, Path> filesByCompilerPath,
                final List<CompilationUnit> units,
                final List<CompilationUnit> previewUnits,
                final List<Diagnostic> unassociatedDiagnostics,
                final Optional<ResolutionResult> resolution,
                final Optional<PublicMemberCatalog> memberCatalog,
                final Map<String, String> libraryDocumentation,
                final List<com.maruseron.zeron.domain.ZeronLibraryIndex> libraries,
                final List<CompilationUnit> compilerUnits,
                final JavaClassPath javaClassPath,
                final List<Path> javaSourceRoots,
                final List<Path> javaSourceArchives) {
            this.diagnostics = immutableLists(diagnostics);
            this.tokens = immutableLists(tokens);
            this.sourceText = Map.copyOf(sourceText);
            this.filesByCompilerPath = Map.copyOf(filesByCompilerPath);
            this.units = List.copyOf(units);
            this.previewUnits = List.copyOf(previewUnits);
            this.unassociatedDiagnostics = List.copyOf(unassociatedDiagnostics);
            this.resolution = resolution;
            this.memberCatalog = memberCatalog;
            this.libraryDocumentation = Map.copyOf(libraryDocumentation);
            this.libraries = List.copyOf(libraries);
            this.compilerUnits = List.copyOf(compilerUnits);
            this.javaClassPath = javaClassPath;
            this.javaSourceRoots = List.copyOf(javaSourceRoots);
            this.javaSourceArchives = List.copyOf(javaSourceArchives);
        }

        public Map<Path, List<Diagnostic>> diagnostics() {
            return diagnostics;
        }

        public Map<Path, List<Token>> tokens() {
            return tokens;
        }

        public Map<Path, String> sourceText() {
            return sourceText;
        }

        public Map<String, Path> filesByCompilerPath() {
            return filesByCompilerPath;
        }

        public List<CompilationUnit> units() {
            return units;
        }

        /// Parsed bundled standard-library units scanned from the same text as `tokens()` and
        /// `sourceText()`. They back read-only previews and are not part of the compilation unit
        /// list unless the workspace compiles the standard library from source.
        public List<CompilationUnit> previewUnits() {
            return previewUnits;
        }

        public List<Diagnostic> unassociatedDiagnostics() {
            return unassociatedDiagnostics;
        }

        public Optional<ResolutionResult> resolution() {
            return resolution;
        }

        public Optional<PublicMemberCatalog> memberCatalog() {
            return memberCatalog;
        }

        public Map<String, String> libraryDocumentation() {
            return libraryDocumentation;
        }

        public List<com.maruseron.zeron.domain.ZeronLibraryIndex> libraries() {
            return libraries;
        }

        public List<CompilationUnit> compilerUnits() {
            return compilerUnits;
        }

        public JavaClassPath javaClassPath() {
            return javaClassPath;
        }

        public List<Path> javaSourceRoots() {
            return javaSourceRoots;
        }

        public List<Path> javaSourceArchives() {
            return javaSourceArchives;
        }

        private static <T> Map<Path, List<T>> immutableLists(final Map<Path, List<T>> source) {
            final var copy = new LinkedHashMap<Path, List<T>>();
            source.forEach((path, values) -> copy.put(path, List.copyOf(values)));
            return Map.copyOf(copy);
        }
    }

    private final List<Path> roots;
    private final List<com.maruseron.zeron.domain.ZeronLibraryIndex> libraries;
    private final Optional<Path> entry;
    private final boolean bundleStandardLibrarySources;
    private final boolean previewBundledSources;
    private final Set<Path> bundledSourceFiles;
    private final List<Path> javaClassPathRoots;
    private final List<Path> javaGeneratedOutputDirectories;
    private final List<Path> javaSourceRoots;
    private final List<Path> javaSourceArchives;
    private final LintPolicy lintPolicy;
    private final Consumer<String> debugSink;

    private ProjectAnalysisWorkspace(
            final List<Path> sourceRoots,
            final Optional<Path> entry,
            final boolean bundleStandardLibrarySources,
            final List<com.maruseron.zeron.domain.ZeronLibraryIndex> libraries,
            final List<Path> javaClassPathRoots,
            final List<Path> javaGeneratedOutputDirectories,
            final List<Path> javaSourceRoots,
            final LintPolicy lintPolicy,
            final Consumer<String> debugSink) {
        roots = sourceRoots.stream()
                .map(path -> path.toAbsolutePath().normalize())
                .toList();
        this.libraries = List.copyOf(libraries);
        this.entry = entry;
        this.bundleStandardLibrarySources = bundleStandardLibrarySources;
        // A workspace that *is* a standard-library source tree analyzes its own files; the bundled
        // copies would duplicate every declaration.
        this.previewBundledSources = roots.stream().noneMatch(ProjectAnalysisWorkspace::isStandardLibrarySourceRoot);
        this.bundledSourceFiles = previewBundledSources ? resolveBundledSourceFiles() : Set.of();
        this.javaClassPathRoots = List.copyOf(javaClassPathRoots);
        this.javaGeneratedOutputDirectories = javaGeneratedOutputDirectories.stream()
                .map(path -> path.toAbsolutePath().normalize())
                .toList();
        this.javaSourceRoots = javaSourceRoots.stream()
                .map(path -> path.toAbsolutePath().normalize())
                .distinct()
                .toList();
        this.javaSourceArchives = discoverJavaSourceArchives(this.javaClassPathRoots);
        this.lintPolicy = lintPolicy == null ? LintPolicy.DEFAULT : lintPolicy;
        this.debugSink = Objects.requireNonNull(debugSink, "debugSink");
    }

    private List<Path> effectiveJavaClassPathRoots() {
        final var entries = new ArrayList<Path>();
        for (final var output : javaGeneratedOutputDirectories) {
            final var generated = ProjectJavaCompiler.generatedClassDirectory(output);
            if (Files.isDirectory(generated) && !entries.contains(generated)) {
                entries.add(generated);
            }
        }
        for (final var root : javaClassPathRoots) {
            final var normalized = root.toAbsolutePath().normalize();
            if (!entries.contains(normalized)) entries.add(normalized);
        }
        return List.copyOf(entries);
    }

    private static List<Path> discoverJavaSourceArchives(final List<Path> javaClassPathRoots) {
        final var archives = new ArrayList<Path>();
        final var javaHome = System.getProperty("java.home");
        if (javaHome != null) {
            final var srcZip = Path.of(javaHome, "lib", "src.zip");
            if (Files.isRegularFile(srcZip)) {
                archives.add(srcZip.toAbsolutePath().normalize());
            }
        }
        for (final var root : javaClassPathRoots) {
            if (!Files.isRegularFile(root)) continue;
            final var fileName = root.getFileName();
            if (fileName == null) continue;
            final var name = fileName.toString();
            final var dot = name.lastIndexOf('.');
            final var base = dot > 0 ? name.substring(0, dot) : name;
            final var sidecar = root.resolveSibling(base + "-sources.jar");
            if (!Files.isRegularFile(sidecar)) continue;
            final var normalized = sidecar.toAbsolutePath().normalize();
            if (!archives.contains(normalized)) archives.add(normalized);
        }
        return List.copyOf(archives);
    }

    public static ProjectAnalysisWorkspace open(final Path manifest) throws IOException {
        return open(manifest, ignored -> {});
    }

    public static ProjectAnalysisWorkspace open(final Path manifest, final Consumer<String> debugSink)
            throws IOException {
        Objects.requireNonNull(debugSink, "debugSink");
        final var project = ProjectManifest.load(manifest);
        for (final var root : project.sourceRoots()) {
            if (!Files.isDirectory(root)) {
                throw new IllegalArgumentException("Project source root is not a directory: " + root);
            }
        }
        final var analysisRoots = new java.util.ArrayList<>(project.sourceRoots());
        for (final var root : project.testRoots()) {
            if (Files.isDirectory(root)) analysisRoots.add(root);
        }
        final var standardLibrary = ProjectStandardLibraryResolver.resolve(
                project.standardLibraryMode(), project.libraryRoots(), debugSink);
        ProjectStandardLibraryResolver.validateJavaClassPathRoots(project.javaClassPathRoots());
        for (final var root : project.javaSourceRoots()) {
            if (!Files.isDirectory(root)) {
                throw new IllegalArgumentException("Java source attachment is not a directory: " + root);
            }
        }
        final var javaNavigationRoots = new ArrayList<Path>(project.javaSourceRoots());
        javaNavigationRoots.addAll(project.javaBuildSourceRoots());
        return new ProjectAnalysisWorkspace(
                analysisRoots,
                Optional.ofNullable(project.entry()),
                standardLibrary.bundleStandardLibrarySources(),
                standardLibrary.libraries(),
                project.javaClassPathRoots(),
                project.targetOutputDirectories(),
                javaNavigationRoots,
                new LintPolicy(List.of(project.lints())),
                debugSink);
    }

    public static ProjectAnalysisWorkspace openSourceWorkspace(final Path workspaceRoot) throws IOException {
        return openSourceWorkspace(workspaceRoot, ignored -> {});
    }

    public static ProjectAnalysisWorkspace openSourceWorkspace(
            final Path workspaceRoot, final Consumer<String> debugSink) throws IOException {
        Objects.requireNonNull(debugSink, "debugSink");
        final var root = workspaceRoot.toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) {
            throw new IllegalArgumentException("Language-server workspace is not a directory: " + root);
        }
        final var standardLibraryRoot = standardLibrarySourceRoot(root);
        if (standardLibraryRoot.isPresent()) {
            return new ProjectAnalysisWorkspace(
                    List.of(standardLibraryRoot.get()),
                    Optional.empty(),
                    false,
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(),
                    LintPolicy.DEFAULT,
                    debugSink);
        }
        final var standardLibrary =
                ProjectStandardLibraryResolver.resolve(StandardLibraryMode.SOURCE, List.of(), debugSink);
        return new ProjectAnalysisWorkspace(
                List.of(root),
                Optional.empty(),
                standardLibrary.bundleStandardLibrarySources(),
                standardLibrary.libraries(),
                List.of(),
                List.of(),
                List.of(),
                LintPolicy.DEFAULT,
                debugSink);
    }

    public List<Path> sourceRoots() {
        return roots;
    }

    /// Whether the path is one of the bundled standard-library sources the workspace analyzes.
    /// Editors commonly open these files outside the project roots after a go-to-definition, and
    /// the language server still answers queries for them while they are open.
    public boolean isBundledSource(final Path path) {
        return path != null && bundledSourceFiles.contains(path.toAbsolutePath().normalize());
    }

    private static Set<Path> resolveBundledSourceFiles() {
        final var files = new LinkedHashSet<Path>();
        for (final var sourcePath : StandardLibrary.BUNDLED_SOURCE_PATHS) {
            StandardLibrary.bundledSourceFile(sourcePath)
                    .ifPresent(file -> files.add(file.toAbsolutePath().normalize()));
        }
        return Set.copyOf(files);
    }

    public Snapshot analyze(final Map<Path, Overlay> overlays) throws IOException {
        Objects.requireNonNull(overlays);
        final var runDiagnostics = new RunDiagnostics(lintPolicy, null, debugSink);
        checkCancellation();
        final var normalizedOverlays = new HashMap<Path, Overlay>();
        final var previewOverlays = new HashMap<Path, Overlay>();
        for (final var entry : overlays.entrySet()) {
            checkCancellation();
            final var path = entry.getKey().toAbsolutePath().normalize();
            if (isInSourceRoots(path) && path.getFileName().toString().endsWith(".zn")) {
                normalizedOverlays.put(path, entry.getValue());
            } else if (isBundledSource(path)) {
                previewOverlays.put(path, entry.getValue());
            }
        }

        final var javaClassPathRoots = effectiveJavaClassPathRoots();
        final var javaClassPath = new JavaClassPath(javaClassPathRoots);
        final var paths = new TreeSet<Path>();
        for (final var root : roots) {
            checkCancellation();
            try (final var files = Files.walk(root)) {
                files.filter(Files::isRegularFile)
                        .filter(path -> path.getFileName().toString().endsWith(".zn"))
                        .map(path -> path.toAbsolutePath().normalize())
                        .forEach(path -> {
                            checkCancellation();
                            paths.add(path);
                        });
            }
        }
        paths.addAll(normalizedOverlays.keySet());
        final var entryPath = entry.map(this::absoluteEntry).orElse(null);
        if (entryPath != null && !paths.contains(entryPath)) {
            throw new IllegalArgumentException(
                    "Project entry source was not found under its configured roots: " + entry.orElseThrow());
        }

        final var orderedPaths = new ArrayList<Path>();
        if (entryPath != null) orderedPaths.add(entryPath);
        paths.stream().filter(path -> !path.equals(entryPath)).forEach(orderedPaths::add);

        final var units = new ArrayList<CompilationUnit>();
        final var bundledUnits = new ArrayList<CompilationUnit>();
        final var unassociatedDiagnostics = new ArrayList<Diagnostic>();
        final var diagnostics = new LinkedHashMap<Path, List<Diagnostic>>();
        final var tokenLists = new LinkedHashMap<Path, List<Token>>();
        final var sourceText = new LinkedHashMap<Path, String>();
        final var filesByCompilerPath = new LinkedHashMap<String, Path>();
        for (final var path : orderedPaths) {
            checkCancellation();
            final var rootIndex = sourceRootIndex(path);
            final var relative = roots.get(rootIndex).relativize(path);
            final var relativeDirectory = relative.getParent() == null
                    ? ""
                    : relative.getParent().toString().replace('\\', '/').replace('/', '.');
            final var compilerPath =
                    "root" + rootIndex + "/" + relative.toString().replace('\\', '/');
            final var overlay = normalizedOverlays.get(path);
            final var source = overlay == null ? Files.readString(path) : overlay.text();
            sourceText.put(path, source);
            filesByCompilerPath.put(compilerPath, path);

            final var scan = Scanner.from(source, compilerPath).scanWithDiagnostics();
            final var parsed = Parser.of(scan, runDiagnostics).parseCompilationUnitWithDiagnostics(compilerPath);
            tokenLists.put(path, scan.tokens());
            final var fileDiagnostics = diagnostics.computeIfAbsent(path, _ -> new ArrayList<>());
            fileDiagnostics.addAll(scan.diagnostics());
            fileDiagnostics.addAll(parsed.diagnostics());

            final var unit = parsed.compilationUnit();
            if (!unit.packageName().equals(relativeDirectory)) {
                final var position = new SourcePosition(1, 1, 0);
                fileDiagnostics.add(new Diagnostic(
                        DiagnosticCatalog.PACKAGE_SOURCE_DIRECTORY_MISMATCH.code(),
                        Severity.ERROR,
                        "Package '" + (unit.packageName().isEmpty() ? "<default>" : unit.packageName())
                                + "' in " + path + " must match its directory under source root '"
                                + roots.get(rootIndex) + "' (expected '"
                                + (relativeDirectory.isEmpty() ? "<default>" : relativeDirectory) + "').",
                        new SourceSpan(compilerPath, position, position),
                        List.of(),
                        List.of(),
                        List.of()));
            } else {
                units.add(unit);
            }
        }
        if (previewBundledSources) {
            for (final var sourcePath : StandardLibrary.BUNDLED_SOURCE_PATHS) {
                final var file = StandardLibrary.bundledSourceFile(sourcePath).orElse(null);
                if (file == null) continue;
                final var normalizedFile = file.toAbsolutePath().normalize();
                final var overlay = previewOverlays.get(normalizedFile);
                final var source = overlay == null ? Files.readString(normalizedFile) : overlay.text();
                filesByCompilerPath.put(sourcePath, normalizedFile);
                sourceText.put(normalizedFile, source);
                final var scan = Scanner.from(source, sourcePath).scanWithDiagnostics();
                tokenLists.put(normalizedFile, scan.tokens());
                final var parsed = Parser.of(scan, runDiagnostics).parseCompilationUnitWithDiagnostics(sourcePath);
                // Keep the scanned token instances inside the compilation unit. The resolver records
                // targets and call-site types by token identity, so reusing this unit lets preview
                // queries resolve references the same way project sources do.
                bundledUnits.add(parsed.compilationUnit());
                unassociatedDiagnostics.addAll(scan.diagnostics());
                unassociatedDiagnostics.addAll(parsed.diagnostics());
            }
        }

        final var entryCompilerPath = entryPath == null
                ? null
                : filesByCompilerPath.entrySet().stream()
                        .filter(item -> item.getValue().equals(entryPath))
                        .map(Map.Entry::getKey)
                        .findFirst()
                        .orElse(null);
        final var analysisUnit = entryCompilerPath == null
                ? units.stream().findFirst().orElse(null)
                : units.stream()
                        .filter(unit -> Objects.equals(unit.sourcePath(), entryCompilerPath))
                        .findFirst()
                        .orElse(null);
        if (analysisUnit == null) {
            return new Snapshot(
                    diagnostics,
                    tokenLists,
                    sourceText,
                    filesByCompilerPath,
                    units,
                    bundledUnits,
                    unassociatedDiagnostics,
                    Optional.empty(),
                    Optional.empty(),
                    libraryDocumentation(),
                    libraries,
                    units,
                    javaClassPath,
                    javaSourceRoots,
                    javaSourceArchives);
        }

        final List<CompilationUnit> compilerUnits;
        if (bundleStandardLibrarySources) {
            // Reuse the scanned preview units so resolver targets and call-site types are keyed by
            // the same token instances the snapshot exposes. Any source the scan could not reach
            // is loaded from the classpath by the helper.
            final var combined = new ArrayList<>(units);
            combined.addAll(bundledUnits);
            final var bundled = StandardLibrary.withBundledUnitsWithDiagnostics(combined);
            compilerUnits = bundled.units();
            unassociatedDiagnostics.addAll(bundled.diagnostics());
        } else {
            // The compiled library supplies resolution; the parsed bundled sources are kept for
            // preview documents only, so they cannot shadow or duplicate library declarations.
            compilerUnits = List.copyOf(units);
        }
        final var compiler = CompilationService.forCompilationUnits(
                compilerUnits,
                "ZeronLanguageServer",
                analysisUnit.packageName(),
                libraries,
                false,
                javaClassPathRoots,
                CompilationOptions.DEFAULT.withLintPolicy(lintPolicy),
                runDiagnostics);
        checkCancellation();
        final var resolution = compiler.resolveWithDiagnostics();
        checkCancellation();
        for (final var diagnostic : resolution.errors()) {
            final var file = diagnostic.primarySpan().sourcePath() == null
                    ? null
                    : filesByCompilerPath.get(diagnostic.primarySpan().sourcePath());
            if (file == null) unassociatedDiagnostics.add(diagnostic);
            else diagnostics.computeIfAbsent(file, _ -> new ArrayList<>()).add(diagnostic);
        }
        for (final var diagnostic : resolution.warnings()) {
            final var file = diagnostic.primarySpan().sourcePath() == null
                    ? null
                    : filesByCompilerPath.get(diagnostic.primarySpan().sourcePath());
            if (file == null) unassociatedDiagnostics.add(diagnostic);
            else diagnostics.computeIfAbsent(file, _ -> new ArrayList<>()).add(diagnostic);
        }
        final var catalog = PublicMemberCatalog.fromSource(resolution);
        return new Snapshot(
                diagnostics,
                tokenLists,
                sourceText,
                filesByCompilerPath,
                units,
                bundledUnits,
                unassociatedDiagnostics,
                Optional.of(resolution),
                Optional.of(catalog),
                libraryDocumentation(),
                libraries,
                compilerUnits,
                javaClassPath,
                javaSourceRoots,
                javaSourceArchives);
    }

    private Map<String, String> libraryDocumentation() {
        final var documentation = new LinkedHashMap<String, String>();
        libraries.forEach(library -> documentation.putAll(library.documentationByQualifiedName()));
        return documentation;
    }

    private static void checkCancellation() {
        if (Thread.currentThread().isInterrupted()) {
            throw new CancellationException("Project analysis was cancelled.");
        }
    }

    private Path absoluteEntry(final Path entry) {
        return entry.isAbsolute()
                ? entry.normalize()
                : roots.getFirst().resolve(entry).normalize();
    }

    private static Optional<Path> standardLibrarySourceRoot(final Path workspaceRoot) {
        final var nestedStandardLibrary = workspaceRoot.resolve(Path.of("src", "main", "resources", "stdlib"));
        if (isStandardLibrarySourceRoot(nestedStandardLibrary)) {
            return Optional.of(nestedStandardLibrary);
        }
        return isStandardLibrarySourceRoot(workspaceRoot) ? Optional.of(workspaceRoot) : Optional.empty();
    }

    private static boolean isStandardLibrarySourceRoot(final Path root) {
        return Files.isDirectory(root.resolve(Path.of("zeron", "lang")));
    }

    private boolean isInSourceRoots(final Path path) {
        return roots.stream().anyMatch(path::startsWith);
    }

    private int sourceRootIndex(final Path sourcePath) {
        return java.util.stream.IntStream.range(0, roots.size())
                .filter(index -> sourcePath.startsWith(roots.get(index)))
                .boxed()
                .max(Comparator.comparingInt(index -> roots.get(index).getNameCount()))
                .orElseThrow(
                        () -> new IllegalArgumentException("Source file is outside configured roots: " + sourcePath));
    }
}
