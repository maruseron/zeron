package com.maruseron.zeron.project;

import com.maruseron.zeron.domain.ZeronLibraryIndex;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

/// Resolves configured and installation-bundled standard libraries for a project or compilation.
public final class ProjectStandardLibraryResolver {
    private static final java.util.Set<String> STANDARD_LIBRARY_TYPES = java.util.Set.of(
            "zeron.collections.Iterator",
            "zeron.collections.Iterable",
            "zeron.collections.Sink",
            "zeron.ranges.IntIterator",
            "zeron.ranges.IntRange");

    private ProjectStandardLibraryResolver() {}

    public static StandardLibrarySetup resolve(final StandardLibraryMode mode, final List<Path> libraryRoots)
            throws IOException {
        return resolve(mode, libraryRoots, getZeronCommandHome(), ignored -> {});
    }

    public static StandardLibrarySetup resolve(
            final StandardLibraryMode mode, final List<Path> libraryRoots, final Consumer<String> debugSink)
            throws IOException {
        return resolve(mode, libraryRoots, getZeronCommandHome(), debugSink);
    }

    public static StandardLibrarySetup resolve(
            final StandardLibraryMode mode, final List<Path> libraryRoots, final Path home) throws IOException {
        return resolve(mode, libraryRoots, home, ignored -> {});
    }

    public static StandardLibrarySetup resolve(
            final StandardLibraryMode mode,
            final List<Path> libraryRoots,
            final Path home,
            final Consumer<String> debugSink)
            throws IOException {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(libraryRoots, "libraryRoots");
        Objects.requireNonNull(debugSink, "debugSink");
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
                    throw new IllegalArgumentException(
                            "Compiled standard-library mode found an incompatible library at "
                                    + bundledJar.get() + ": " + incompatible.getMessage()
                                    + " Install a matching Zeron release, add one to [dependencies].zeron-libraries, "
                                    + "or set [platform].stdlib = \"source\".",
                            incompatible);
                }
                debugSink.accept("Installed compiled standard library is incompatible; "
                        + "using bundled standard-library sources: " + incompatible.getMessage());
            }
        }
        if (mode == StandardLibraryMode.COMPILED) {
            throw new IllegalArgumentException("Compiled standard-library mode requires a standard-library "
                    + "library. Install a Zeron release that bundles lib/zeron-stdlib-*.jar, add one to "
                    + "[dependencies].zeron-libraries, or set [platform].stdlib = \"source\".");
        }
        debugSink.accept("No compiled standard library found; using bundled standard-library sources.");
        return new StandardLibrarySetup(true, libraryRoots, libraries);
    }

    public static List<ZeronLibraryIndex> loadLibraries(final List<Path> libraryRoots) throws IOException {
        final var libraries = new ArrayList<ZeronLibraryIndex>();
        for (final var root : libraryRoots) {
            libraries.add(
                    Files.isDirectory(root)
                            ? ZeronLibraryIndex.readFromDirectory(root)
                            : ZeronLibraryIndex.readFromJar(root));
        }
        return List.copyOf(libraries);
    }

    public static Optional<Path> bundledStandardLibraryJar() throws IOException {
        return bundledStandardLibraryJar(getZeronCommandHome());
    }

    public static Optional<Path> bundledStandardLibraryJar(final Path installationHome) throws IOException {
        if (installationHome == null) return Optional.empty();
        final var libraryDirectory = installationHome.resolve("lib");
        if (!Files.isDirectory(libraryDirectory)) return Optional.empty();
        try (final var entries = Files.list(libraryDirectory)) {
            final var candidates = entries.filter(Files::isRegularFile)
                    .filter(path -> {
                        final var name = path.getFileName().toString();
                        return name.startsWith("zeron-stdlib-") && name.endsWith(".jar");
                    })
                    .sorted()
                    .toList();
            if (candidates.isEmpty()) return Optional.empty();
            if (candidates.size() > 1) {
                throw new IllegalArgumentException(
                        "Multiple compiled standard libraries found in " + libraryDirectory + ": " + candidates);
            }
            return Optional.of(candidates.getFirst());
        }
    }

    public static Path getZeronCommandHome() {
        final var configuredHome = System.getProperty("zeron.home");
        if (configuredHome != null && !configuredHome.isBlank()) {
            return Path.of(configuredHome).toAbsolutePath().normalize();
        }
        return getCommandHome(getSystemPath(), "zeron")
                .orElseThrow(() -> new IllegalArgumentException("No Zeron installation found."));
    }

    public static Optional<Path> getCommandHome(final String pathEnvironment, final String command) {
        if (pathEnvironment == null) return Optional.empty();
        final boolean isWindows = System.getProperty("os.name").toLowerCase().contains("win");
        final String[] extensions = isWindows ? new String[] {".exe", ".cmd", ".bat"} : new String[] {""};
        return Arrays.stream(pathEnvironment.split(File.pathSeparator))
                .map(Paths::get)
                .flatMap(
                        directory -> Arrays.stream(extensions).map(extension -> directory.resolve(command + extension)))
                .filter(Files::isRegularFile)
                .filter(Files::isExecutable)
                .map(Path::getParent)
                .map(Path::getParent)
                .findFirst();
    }

    public static void validateJavaClassPathRoots(final List<Path> roots) {
        for (final var root : roots) {
            if (Files.isDirectory(root)) continue;
            if (Files.isRegularFile(root)
                    && root.getFileName()
                            .toString()
                            .toLowerCase(java.util.Locale.ROOT)
                            .endsWith(".jar")) {
                continue;
            }
            throw new IllegalArgumentException(
                    "Java classpath root must be an existing class directory or .jar file: " + root);
        }
    }

    private static boolean exportsStandardLibrary(final List<ZeronLibraryIndex> libraries) {
        final var availableTypes = libraries.stream()
                .flatMap(library -> library.declarations().stream())
                .map(declaration -> declaration.qualifiedName())
                .collect(java.util.stream.Collectors.toSet());
        return availableTypes.containsAll(STANDARD_LIBRARY_TYPES);
    }

    private static String getSystemPath() {
        final var environment = System.getenv();
        if (environment.containsKey("Path")) return environment.get("Path");
        if (environment.containsKey("PATH")) return environment.get("PATH");
        return environment.entrySet().stream()
                .filter(entry -> "PATH".equalsIgnoreCase(entry.getKey()))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElse(null);
    }
}
