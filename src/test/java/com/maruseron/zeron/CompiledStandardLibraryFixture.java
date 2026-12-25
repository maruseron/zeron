package com.maruseron.zeron;

import com.maruseron.zeron.analize.ResolutionService;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.compile.CompilationOptions;
import com.maruseron.zeron.compile.CompilationService;
import com.maruseron.zeron.domain.FunctionBindingRegistry;
import com.maruseron.zeron.domain.ZeronLibraryIndex;
import com.maruseron.zeron.domain.ZeronLibraryJar;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * Lazily builds the bundled standard library once per test fork and exposes it as a normal
 * compiled library (API index plus class directory).
 *
 * <p>Tests that only need to compile or run programs against the standard library should use this
 * fixture instead of bundling the standard-library sources into every compilation. Each Surefire
 * fork has its own working directory, so the output directory is isolated per fork and can be kept
 * alive for the lifetime of that JVM.</p>
 */
public final class CompiledStandardLibraryFixture {
    private static final Path OUTPUT_DIRECTORY = Path.of("target", "compiled-standard-library");
    private static final Path HOME_DIRECTORY = Path.of("target", "compiled-standard-library-home");
    private static final Path DEFAULT_OUTPUT_DIRECTORY = Path.of("dist");

    private static Fixture fixture;

    private CompiledStandardLibraryFixture() {}

    private record Fixture(Path classDirectory, Path homeDirectory, ZeronLibraryIndex index) {}

    private static synchronized Fixture fixture() {
        if (fixture != null) return fixture;
        try {
            deleteTree(OUTPUT_DIRECTORY);
            final var compiler = CompilationService.forStandardLibrary(OUTPUT_DIRECTORY);
            final var resolution = compiler.resolveWithDiagnostics();
            if (!resolution.errors().isEmpty()) {
                throw new IllegalStateException("Compiled standard-library fixture failed to resolve: "
                        + resolution.errors());
            }
            final var compilation = compiler.compileWithDiagnostics();
            if (!compilation.successful()) {
                throw new IllegalStateException("Compiled standard-library fixture failed to compile: "
                        + compilation.diagnostics());
            }
            final var directory = OUTPUT_DIRECTORY.toAbsolutePath().normalize();
            deleteTree(HOME_DIRECTORY);
            final var home = HOME_DIRECTORY.toAbsolutePath().normalize();
            final var libraryDirectory = Files.createDirectories(home.resolve("lib"));
            final var libraryJar = libraryDirectory.resolve("zeron-stdlib-index-v"
                    + ZeronVersions.API_INDEX_SCHEMA_VERSION + "-api-v"
                    + StandardLibrary.API_VERSION + ".jar");
            ZeronLibraryJar.write(directory, libraryJar);
            fixture = new Fixture(directory, home, ZeronLibraryIndex.readFromDirectory(directory));
            System.setProperty("zeron.home", home.toString());
            return fixture;
        } catch (final IOException exception) {
            throw new UncheckedIOException("Could not build compiled standard-library fixture", exception);
        }
    }

    public static Path classDirectory() {
        return fixture().classDirectory();
    }

    public static Path homeDirectory() {
        return fixture().homeDirectory();
    }

    public static ZeronLibraryIndex index() {
        return fixture().index();
    }

    public static CompilationService compilationService(final List<Stmt> declarations,
                                                        final String mainClassName) {
        return compilationService(declarations, mainClassName, "");
    }

    public static CompilationService compilationService(final List<Stmt> declarations,
                                                        final String mainClassName,
                                                        final String packageName) {
        return forCompilationUnits(
                List.of(new CompilationUnit(null, packageName, declarations)),
                mainClassName, packageName, List.of(), true, List.of(), DEFAULT_OUTPUT_DIRECTORY);
    }

    public static CompilationService forCompilationUnits(final List<CompilationUnit> units,
                                                         final String mainClassName,
                                                         final String packageName) {
        return forCompilationUnits(units, mainClassName, packageName, List.of(),
                true, List.of(), DEFAULT_OUTPUT_DIRECTORY);
    }

    public static CompilationService forCompilationUnits(final List<CompilationUnit> units,
                                                         final String mainClassName,
                                                         final String packageName,
                                                         final List<ZeronLibraryIndex> libraries) {
        return forCompilationUnits(units, mainClassName, packageName, libraries,
                true, List.of(), DEFAULT_OUTPUT_DIRECTORY);
    }

    public static CompilationService forCompilationUnits(final List<CompilationUnit> units,
                                                         final String mainClassName,
                                                         final String packageName,
                                                         final List<ZeronLibraryIndex> libraries,
                                                         final boolean bundleStandardLibrarySources) {
        return forCompilationUnits(units, mainClassName, packageName, libraries,
                bundleStandardLibrarySources, List.of(), DEFAULT_OUTPUT_DIRECTORY);
    }

    public static CompilationService forCompilationUnits(final List<CompilationUnit> units,
                                                         final String mainClassName,
                                                         final String packageName,
                                                         final List<ZeronLibraryIndex> libraries,
                                                         final boolean bundleStandardLibrarySources,
                                                         final List<Path> javaClassPathRoots) {
        return forCompilationUnits(units, mainClassName, packageName, libraries,
                bundleStandardLibrarySources, javaClassPathRoots, DEFAULT_OUTPUT_DIRECTORY);
    }

    public static CompilationService forCompilationUnits(final List<CompilationUnit> units,
                                                         final String mainClassName,
                                                         final String packageName,
                                                         final List<ZeronLibraryIndex> libraries,
                                                         final boolean bundleStandardLibrarySources,
                                                         final List<Path> javaClassPathRoots,
                                                         final FunctionBindingRegistry functionBindings) {
        return forCompilationUnits(units, mainClassName, packageName, libraries,
                bundleStandardLibrarySources, javaClassPathRoots, functionBindings,
                DEFAULT_OUTPUT_DIRECTORY);
    }

    public static CompilationService forCompilationUnits(final List<CompilationUnit> units,
                                                         final String mainClassName,
                                                         final String packageName,
                                                         final List<ZeronLibraryIndex> libraries,
                                                         final boolean bundleStandardLibrarySources,
                                                         final List<Path> javaClassPathRoots,
                                                         final Path outputDirectory) {
        return forCompilationUnits(units, mainClassName, packageName, libraries,
                bundleStandardLibrarySources, javaClassPathRoots,
                FunctionBindingRegistry.standard(), outputDirectory);
    }

    public static CompilationService forCompilationUnits(final List<CompilationUnit> units,
                                                         final String mainClassName,
                                                         final String packageName,
                                                         final List<ZeronLibraryIndex> libraries,
                                                         final boolean bundleStandardLibrarySources,
                                                         final List<Path> javaClassPathRoots,
                                                         final CompilationOptions options) {
        return forCompilationUnits(units, mainClassName, packageName, libraries,
                bundleStandardLibrarySources, javaClassPathRoots,
                FunctionBindingRegistry.standard(), DEFAULT_OUTPUT_DIRECTORY, options);
    }

    public static CompilationService forCompilationUnits(final List<CompilationUnit> units,
                                                         final String mainClassName,
                                                         final String packageName,
                                                         final List<ZeronLibraryIndex> libraries,
                                                         final boolean bundleStandardLibrarySources,
                                                         final List<Path> javaClassPathRoots,
                                                         final FunctionBindingRegistry functionBindings,
                                                         final Path outputDirectory) {
        return forCompilationUnits(units, mainClassName, packageName, libraries,
                bundleStandardLibrarySources, javaClassPathRoots, functionBindings,
                outputDirectory, CompilationOptions.DEFAULT);
    }

    public static CompilationService forCompilationUnits(final List<CompilationUnit> units,
                                                         final String mainClassName,
                                                         final String packageName,
                                                         final List<ZeronLibraryIndex> libraries,
                                                         final boolean bundleStandardLibrarySources,
                                                         final List<Path> javaClassPathRoots,
                                                         final FunctionBindingRegistry functionBindings,
                                                         final Path outputDirectory,
                                                         final CompilationOptions options) {
        final boolean hasBundledSourceUnits = units.stream()
                .map(CompilationUnit::sourcePath)
                .filter(java.util.Objects::nonNull)
                .anyMatch(StandardLibrary::isBundledSourcePath);
        if (!bundleStandardLibrarySources && !hasBundledSourceUnits) {
            return CompilationService.forCompilationUnits(units, mainClassName, packageName,
                    libraries, false, javaClassPathRoots, functionBindings, outputDirectory, options);
        }
        final var sourceUnits = hasBundledSourceUnits
                ? units.stream()
                        .filter(unit -> unit.sourcePath() == null
                                || !StandardLibrary.isBundledSourcePath(unit.sourcePath()))
                        .toList()
                : units;
        final var combinedLibraries = new ArrayList<ZeronLibraryIndex>(libraries.size() + 1);
        combinedLibraries.addAll(libraries);
        combinedLibraries.add(index());
        return CompilationService.forCompilationUnits(sourceUnits, mainClassName, packageName,
                combinedLibraries, false, javaClassPathRoots, functionBindings, outputDirectory, options);
    }

    public static com.maruseron.zeron.analize.ResolutionResult resolveUnits(
            final List<CompilationUnit> units) {
        return resolutionService().resolveUnits(withStandardLibraryUnits(units));
    }

    public static com.maruseron.zeron.analize.ResolutionResult resolveUnitsWithDiagnostics(
            final List<CompilationUnit> units) {
        return resolutionService().resolveUnitsWithDiagnostics(withStandardLibraryUnits(units));
    }

    private static List<CompilationUnit> withStandardLibraryUnits(
            final List<CompilationUnit> units) {
        final var combined = new ArrayList<CompilationUnit>(units);
        combined.addAll(index().toCompilationUnits("library-index-0"));
        return combined;
    }

    private static ResolutionService resolutionService() {
        return new ResolutionService("", List.of(), FunctionBindingRegistry.standard(),
                List.of(index()));
    }

    public static URLClassLoader urlClassLoader(final URL... urls) {
        return urlClassLoader(urls, CompiledStandardLibraryFixture.class.getClassLoader());
    }

    public static URLClassLoader urlClassLoader(final URL[] urls, final ClassLoader parent) {
        try {
            final var combined = Arrays.copyOf(urls, urls.length + 1);
            combined[urls.length] = classDirectory().toUri().toURL();
            return new URLClassLoader(combined, parent);
        } catch (final MalformedURLException exception) {
            throw new IllegalStateException("Invalid classpath entry for compiled library fixture",
                    exception);
        }
    }

    public static URLClassLoader classLoader(final Path... classDirectories) {
        try {
            final var urls = new URL[classDirectories.length];
            for (int i = 0; i < classDirectories.length; i++) {
                urls[i] = classDirectories[i].toUri().toURL();
            }
            return urlClassLoader(urls, CompiledStandardLibraryFixture.class.getClassLoader());
        } catch (final MalformedURLException exception) {
            throw new IllegalStateException("Invalid classpath entry for compiled library fixture",
                    exception);
        }
    }

    private static void deleteTree(final Path path) throws IOException {
        if (!Files.exists(path)) return;
        try (final var paths = Files.walk(path)) {
            for (final var entry : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(entry);
            }
        }
    }
}
