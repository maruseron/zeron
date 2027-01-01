package com.maruseron.zeron.cli;

import com.maruseron.zeron.CompiledStandardLibraryFixture;
import com.maruseron.zeron.Zeron;
import com.maruseron.zeron.compile.CompilationOptions;
import com.maruseron.zeron.project.ProjectManifest;
import com.maruseron.zeron.project.StandardLibraryMode;

import org.junit.BeforeClass;
import org.junit.Test;

import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class ProjectManifestTest {

    @BeforeClass
    public static void useCompiledStandardLibraryHome() {
        CompiledStandardLibraryFixture.homeDirectory();
    }

    @Test
    public void buildCommandCompilesUsingManifestRelativePaths() throws Exception {
        final var projectRoot = Files.createTempDirectory(Path.of("target"), "zeron-manifest-")
                .toAbsolutePath()
                .normalize();
        final var sourceRoot = projectRoot.resolve("src");
        final var entry = sourceRoot.resolve("app").resolve("Main.zn");
        final var output = projectRoot.resolve("build-output");
        final var manifest = projectRoot.resolve("zeron.toml");
        Files.createDirectories(entry.getParent());
        Files.writeString(entry, """
                package app;
                fn answer(): Int = 42;
                """);
        Files.writeString(manifest, """
                [project]
                entry = "src/app/Main.zn"
                source-roots = ["src"]
                output = "build-output"

                """);
        Files.createDirectories(output.resolve("app"));
        Files.writeString(output.resolve("app").resolve("Stale.class"), "stale");
        Files.writeString(output.resolve("obsolete.txt"), "stale");

        try {
            assertEquals(0, Zeron.runCli("build", "--manifest", manifest.toString()));
            final var generatedClass = output.resolve("app").resolve("Main.class");
            assertTrue(Files.exists(generatedClass));
            assertFalse(Files.exists(output.resolve("app").resolve("Stale.class")));
            assertFalse(Files.exists(output.resolve("obsolete.txt")));
            try (final var loader = new URLClassLoader(
                    new java.net.URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
                assertEquals(
                        42, loader.loadClass("app.Main").getMethod("answer").invoke(null));
            }
            assertFalse(Files.exists(projectRoot.resolve("dist")));
        } finally {
            deleteTree(projectRoot);
        }
    }

    @Test
    public void refusesToCleanAProjectDirectoryAsAnOutputDirectory() throws Exception {
        final var projectRoot = Files.createTempDirectory(Path.of("target"), "zeron-output-guard-")
                .toAbsolutePath()
                .normalize();
        final var manifest = projectRoot.resolve("zeron.toml");
        try {
            Files.writeString(manifest, """
                    [project]
                    entry = "src/Main.zn"
                    source-roots = ["src"]
                    output = "."
                    """);
            final var error = assertThrows(
                    IllegalArgumentException.class,
                    () -> new CliApplication("test").cleanOutputDirectory(projectRoot, List.of()));
            assertTrue(error.getMessage().contains("project or repository"));
            assertTrue(Files.exists(manifest));
        } finally {
            deleteTree(projectRoot);
        }
    }

    @Test
    public void manifestResolvesDependencyPathsRelativeToItsDirectory() throws Exception {
        final var projectRoot = Files.createTempDirectory(Path.of("target"), "zeron-manifest-paths-")
                .toAbsolutePath()
                .normalize();
        final var manifest = projectRoot.resolve("zeron.toml");
        try {
            Files.writeString(manifest, """
                    [project]
                    entry = "src/Main.zn"
                    source-roots = ["src"]

                    [dependencies]
                    zeron-libraries = ["lib/shared.jar"]
                    java-classpath = ["host/classes", "../external/host.jar"]
                    """);

            final var configuration = ProjectManifest.load(manifest);
            assertEquals(List.of(projectRoot.resolve("src")), configuration.sourceRoots());
            assertEquals(projectRoot.resolve("src/Main.zn"), configuration.entry());
            assertEquals(projectRoot.resolve("dist"), configuration.outputDirectory());
            assertEquals(List.of(projectRoot.resolve("lib/shared.jar")), configuration.libraryRoots());
            assertEquals(
                    List.of(
                            projectRoot.resolve("host/classes"),
                            projectRoot.resolve("../external/host.jar").normalize()),
                    configuration.javaClassPathRoots());
            assertEquals(StandardLibraryMode.DEFAULT, configuration.standardLibraryMode());
        } finally {
            deleteTree(projectRoot);
        }
    }

    @Test
    public void parsesExplicitStandardLibraryModes() throws Exception {
        final var projectRoot = Files.createTempDirectory(Path.of("target"), "zeron-manifest-modes-")
                .toAbsolutePath()
                .normalize();
        final var manifest = projectRoot.resolve("zeron.toml");
        final var header = """
                [project]
                entry = "src/Main.zn"
                source-roots = ["src"]

                [platform]
                stdlib = "%s"
                """;
        try {
            Files.writeString(manifest, header.formatted("source"));
            assertEquals(
                    StandardLibraryMode.SOURCE, ProjectManifest.load(manifest).standardLibraryMode());

            Files.writeString(manifest, header.formatted("compiled"));
            assertEquals(
                    StandardLibraryMode.COMPILED, ProjectManifest.load(manifest).standardLibraryMode());
        } finally {
            deleteTree(projectRoot);
        }
    }

    @Test
    public void manifestRejectsUnknownKeysAndInvalidStandardLibraryMode() throws Exception {
        final var projectRoot = Files.createTempDirectory(Path.of("target"), "zeron-manifest-invalid-")
                .toAbsolutePath()
                .normalize();
        final var manifest = projectRoot.resolve("zeron.toml");
        try {
            Files.writeString(manifest, """
                    [project]
                    entry = "src/Main.zn"
                    source-roots = ["src"]
                    typo = true
                    """);
            final var unknownKey = assertThrows(IllegalArgumentException.class, () -> ProjectManifest.load(manifest));
            assertTrue(unknownKey.getMessage().contains("Unknown key"));

            Files.writeString(manifest, """
                    [project]
                    entry = "src/Main.zn"
                    source-roots = ["src"]

                    [platform]
                    stdlib = "automatic"
                    """);
            final var invalidMode = assertThrows(IllegalArgumentException.class, () -> ProjectManifest.load(manifest));
            assertTrue(invalidMode.getMessage().contains("stdlib"));

            Files.writeString(manifest, """
                    [project]
                    entry = "src/Main.zn"
                    source-roots = ["src", 1]
                    """);
            final var invalidArray = assertThrows(IllegalArgumentException.class, () -> ProjectManifest.load(manifest));
            assertTrue(invalidArray.getMessage().contains("source-roots"));
        } finally {
            deleteTree(projectRoot);
        }
    }

    @Test
    public void parsesAndRejectsMatchDispatchBuildPolicy() throws Exception {
        final var projectRoot = Files.createTempDirectory(Path.of("target"), "zeron-match-option-")
                .toAbsolutePath()
                .normalize();
        final var manifest = projectRoot.resolve("zeron.toml");
        try {
            Files.createDirectories(projectRoot.resolve("src"));
            Files.writeString(manifest, """
                    [project]
                    entry = "src/Main.zn"
                    source-roots = ["src"]

                    [build]
                    match-dispatch = "type-switch"
                    """);
            assertEquals(
                    CompilationOptions.MatchDispatchMode.TYPE_SWITCH,
                    ProjectManifest.load(manifest).compilationOptions().matchDispatchMode());

            Files.writeString(manifest, """
                    [project]
                    entry = "src/Main.zn"
                    source-roots = ["src"]

                    [build]
                    match-dispatch = "chain"
                    """);
            assertEquals(
                    CompilationOptions.MatchDispatchMode.CHAIN,
                    ProjectManifest.load(manifest).compilationOptions().matchDispatchMode());

            Files.writeString(manifest, """
                    [project]
                    entry = "src/Main.zn"
                    source-roots = ["src"]

                    [build]
                    match-dispatch = "invalid"
                    """);
            assertTrue(assertThrows(IllegalArgumentException.class, () -> ProjectManifest.load(manifest))
                    .getMessage()
                    .contains("match-dispatch"));
        } finally {
            deleteTree(projectRoot);
        }
    }

    @Test
    public void resolvesNamedTargetsThroughBuildPolicyAndDefaults() throws Exception {
        final var projectRoot = Files.createTempDirectory(Path.of("target"), "zeron-targets-")
                .toAbsolutePath()
                .normalize();
        final var manifest = projectRoot.resolve("zeron.toml");
        try {
            Files.createDirectories(projectRoot.resolve("src"));
            Files.writeString(manifest, """
                    [project]
                    entry = "src/Main.zn"
                    source-roots = ["src"]
                    output = "dist"
                    default-target = "app"

                    [build]
                    deny-warnings = true

                    [targets.app]
                    entry = "src/App.zn"

                    [targets.bench]
                    entry = "src/Bench.zn"
                    output = "out/bench"
                    deny-warnings = false
                    """);

            final var project = ProjectManifest.load(manifest);
            assertEquals(java.util.Optional.of("app"), project.defaultTargetName());
            assertTrue(project.denyWarnings());
            assertEquals(
                    CompilationOptions.MatchDispatchMode.AUTO,
                    project.compilationOptions().matchDispatchMode());
            assertEquals(projectRoot.resolve("src/App.zn"), project.entry());
            assertEquals(
                    projectRoot.resolve("dist/app"),
                    project.selectTarget(java.util.Optional.empty()).outputDirectory());
            assertTrue(project.selectTarget(java.util.Optional.empty()).denyWarnings());
            assertEquals(
                    projectRoot.resolve("out/bench"),
                    project.selectTarget(java.util.Optional.of("bench")).outputDirectory());
            assertFalse(project.selectTarget(java.util.Optional.of("bench")).denyWarnings());
            assertEquals(3, project.effectiveTargets().size());
        } finally {
            deleteTree(projectRoot);
        }
    }

    @Test
    public void allowsOmittedProjectEntryWhenTheDefaultTargetSuppliesOne() throws Exception {
        final var projectRoot = Files.createTempDirectory(Path.of("target"), "zeron-target-entry-")
                .toAbsolutePath()
                .normalize();
        final var manifest = projectRoot.resolve("zeron.toml");
        try {
            Files.createDirectories(projectRoot.resolve("src"));
            Files.writeString(manifest, """
                    [project]
                    source-roots = ["src"]
                    default-target = "app"

                    [targets.app]
                    entry = "src/App.zn"
                    """);
            final var project = ProjectManifest.load(manifest);
            assertEquals(projectRoot.resolve("src/App.zn"), project.entry());
            assertEquals(1, project.effectiveTargets().size());
            assertEquals(
                    projectRoot.resolve("dist/app"),
                    project.targets().get("app").outputDirectory());
        } finally {
            deleteTree(projectRoot);
        }
    }

    @Test
    public void rejectsInvalidDefaultTargetsNamesAndSharedOutputs() throws Exception {
        final var projectRoot = Files.createTempDirectory(Path.of("target"), "zeron-target-invalid-")
                .toAbsolutePath()
                .normalize();
        final var manifest = projectRoot.resolve("zeron.toml");
        try {
            Files.createDirectories(projectRoot.resolve("src"));
            Files.writeString(manifest, """
                    [project]
                    entry = "src/Main.zn"
                    source-roots = ["src"]
                    default-target = "missing"
                    """);
            assertTrue(assertThrows(IllegalArgumentException.class, () -> ProjectManifest.load(manifest))
                    .getMessage()
                    .contains("default-target"));

            Files.writeString(manifest, """
                    [project]
                    entry = "src/Main.zn"
                    source-roots = ["src"]

                    [targets."1bad"]
                    entry = "src/Main.zn"
                    """);
            assertTrue(assertThrows(IllegalArgumentException.class, () -> ProjectManifest.load(manifest))
                    .getMessage()
                    .contains("Invalid target name"));

            Files.writeString(manifest, """
                    [project]
                    entry = "src/Main.zn"
                    source-roots = ["src"]

                    [targets.app]
                    entry = "src/Main.zn"
                    output = "dist"
                    """);
            assertTrue(assertThrows(IllegalArgumentException.class, () -> ProjectManifest.load(manifest))
                    .getMessage()
                    .contains("share output directory"));
        } finally {
            deleteTree(projectRoot);
        }
    }

    @Test
    public void validatesCompileFailureRoots() throws Exception {
        final var projectRoot = Files.createTempDirectory(Path.of("target"), "zeron-compile-failure-")
                .toAbsolutePath()
                .normalize();
        final var manifest = projectRoot.resolve("zeron.toml");
        try {
            Files.createDirectories(projectRoot.resolve("src"));
            Files.createDirectories(projectRoot.resolve("tests/fixtures"));
            Files.writeString(manifest, """
                    [project]
                    entry = "src/Main.zn"
                    source-roots = ["src"]
                    test-roots = ["tests"]

                    [targets.unit]
                    kind = "test"
                    compile-failure-roots = ["tests/fixtures"]
                    """);
            final var project = ProjectManifest.load(manifest);
            final var unit = project.targets().get("unit");
            assertEquals(1, unit.compileFailureRoots().size());
            assertTrue(unit.compileFailureRoots().getFirst().endsWith("tests/fixtures"));

            Files.writeString(manifest, """
                    [project]
                    entry = "src/Main.zn"
                    source-roots = ["src"]
                    test-roots = ["tests"]

                    [targets.app]
                    compile-failure-roots = ["tests/fixtures"]
                    """);
            assertTrue(assertThrows(IllegalArgumentException.class, () -> ProjectManifest.load(manifest))
                    .getMessage()
                    .contains("only valid on a test target"));

            Files.writeString(manifest, """
                    [project]
                    entry = "src/Main.zn"
                    source-roots = ["src"]
                    test-roots = ["tests"]

                    [targets.unit]
                    kind = "test"
                    compile-failure-roots = ["src/fixtures"]
                    """);
            assertTrue(assertThrows(IllegalArgumentException.class, () -> ProjectManifest.load(manifest))
                    .getMessage()
                    .contains("must not overlap a project source root"));
        } finally {
            deleteTree(projectRoot);
        }
    }

    @Test
    public void buildsEachSelectedTargetIntoItsOwnOutput() throws Exception {
        final var projectRoot = Files.createTempDirectory(Path.of("target"), "zeron-target-build-")
                .toAbsolutePath()
                .normalize();
        final var manifest = projectRoot.resolve("zeron.toml");
        try {
            final var source = projectRoot.resolve("src");
            Files.createDirectories(source.resolve("app"));
            Files.createDirectories(source.resolve("bench"));
            Files.writeString(source.resolve("app/App.zn"), "package app;\nfn main() {}\n");
            Files.writeString(source.resolve("bench/Bench.zn"), "package bench;\nfn main() {}\n");
            Files.writeString(manifest, """
                    [project]
                    entry = "src/app/App.zn"
                    source-roots = ["src"]
                    output = "dist"
                    default-target = "app"

                    [targets.app]
                    entry = "src/app/App.zn"

                    [targets.bench]
                    entry = "src/bench/Bench.zn"
                    """);

            assertEquals(0, Zeron.runCli("build", "--manifest", manifest.toString()));
            assertTrue(Files.isRegularFile(projectRoot.resolve("dist/app/app/App.class")));

            assertEquals(0, Zeron.runCli("build", "bench", "--manifest", manifest.toString()));
            assertTrue(Files.isRegularFile(projectRoot.resolve("dist/bench/bench/Bench.class")));
            assertTrue(Files.isRegularFile(projectRoot.resolve("dist/app/app/App.class")));
        } finally {
            deleteTree(projectRoot);
        }
    }

    @Test
    public void commandLineWarningPolicyOverridesManifestAndTargetSettings() throws Exception {
        final var projectRoot = Files.createTempDirectory(Path.of("target"), "zeron-target-warnings-")
                .toAbsolutePath()
                .normalize();
        final var manifest = projectRoot.resolve("zeron.toml");
        try {
            final var source = projectRoot.resolve("src");
            Files.createDirectories(source);
            Files.writeString(source.resolve("Main.zn"), "fn main() {}\nfn unused(): Int = 1;\n");
            Files.writeString(manifest, """
                    [project]
                    entry = "src/Main.zn"
                    source-roots = ["src"]

                    [build]
                    deny-warnings = true
                    """);

            assertEquals(71, Zeron.runCli("build", "--manifest", manifest.toString()));
            assertEquals(0, Zeron.runCli("build", "--manifest", manifest.toString(), "--no-deny-warnings"));
        } finally {
            deleteTree(projectRoot);
        }
    }

    @Test
    public void rejectsAnUnknownPositionalTargetWithAvailableNames() throws Exception {
        final var projectRoot = Files.createTempDirectory(Path.of("target"), "zeron-target-unknown-")
                .toAbsolutePath()
                .normalize();
        final var manifest = projectRoot.resolve("zeron.toml");
        try {
            Files.createDirectories(projectRoot.resolve("src"));
            Files.createFile(projectRoot.resolve("src/Main.zn"));
            Files.writeString(manifest, """
                    [project]
                    entry = "src/Main.zn"
                    source-roots = ["src"]

                    [targets.app]
                    """);
            final var result = CliParser.parse("build", "missing", "--manifest", manifest.toString());
            assertTrue(result instanceof CliParser.InvalidArguments);
            final var message = ((CliParser.InvalidArguments) result).message();
            assertTrue(message, message.contains("Unknown target 'missing'"));
            assertTrue(message, message.contains("app"));
        } finally {
            deleteTree(projectRoot);
        }
    }

    private static void deleteTree(final Path path) throws Exception {
        if (!Files.exists(path)) return;
        try (final var paths = Files.walk(path)) {
            for (final var file :
                    paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(file);
            }
        }
    }
}
