package com.maruseron.zeron;

import com.maruseron.zeron.project.ProjectManifest;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.tools.ToolProvider;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class ProjectJavaBuildTest {

    @BeforeClass
    public static void useCompiledStandardLibraryHome() {
        CompiledStandardLibraryFixture.homeDirectory();
    }

    private record CliResult(int status, String output, String error) {
        String combined() {
            return output + error;
        }
    }

    private static CliResult run(final String... arguments) throws Exception {
        final var output = new ByteArrayOutputStream();
        final var errors = new ByteArrayOutputStream();
        final var originalOut = System.out;
        final var originalErr = System.err;
        final int status;
        try {
            System.setOut(new PrintStream(output, true, StandardCharsets.UTF_8));
            System.setErr(new PrintStream(errors, true, StandardCharsets.UTF_8));
            status = Zeron.runCli(arguments);
        } finally {
            System.setOut(originalOut);
            System.setErr(originalErr);
        }
        return new CliResult(status, output.toString(StandardCharsets.UTF_8), errors.toString(StandardCharsets.UTF_8));
    }

    @Test
    public void manifestResolvesAndValidatesJavaBuildSources() throws Exception {
        final var root = Files.createTempDirectory(Path.of("target"), "zeron-java-build-manifest-")
                .toAbsolutePath()
                .normalize();
        try {
            final var manifest = root.resolve("zeron.toml");
            Files.createDirectories(root.resolve("src"));
            Files.createDirectories(root.resolve("java-src"));
            Files.writeString(manifest, """
                    [project]
                    entry = "src/Main.zn"
                    source-roots = ["src"]

                    [dependencies]
                    java-build-sources = ["java-src"]
                    """);
            final var project = ProjectManifest.load(manifest);
            assertEquals(List.of(root.resolve("java-src")), project.javaBuildSourceRoots());

            Files.writeString(manifest, """
                    [project]
                    entry = "src/Main.zn"
                    source-roots = ["src"]

                    [dependencies]
                    java-build-sources = ["missing"]
                    """);
            assertTrue(assertThrows(IllegalArgumentException.class, () -> ProjectManifest.load(manifest))
                    .getMessage()
                    .contains("java-build-sources"));

            Files.writeString(root.resolve("java-file"), "not a directory");
            Files.writeString(manifest, """
                    [project]
                    entry = "src/Main.zn"
                    source-roots = ["src"]

                    [dependencies]
                    java-build-sources = ["java-file"]
                    """);
            assertTrue(assertThrows(IllegalArgumentException.class, () -> ProjectManifest.load(manifest))
                    .getMessage()
                    .contains("not a directory"));

            Files.createDirectories(root.resolve("dist/java-src"));
            Files.writeString(manifest, """
                    [project]
                    entry = "src/Main.zn"
                    source-roots = ["src"]
                    output = "dist"

                    [dependencies]
                    java-build-sources = ["dist/java-src"]
                    """);
            assertTrue(assertThrows(IllegalArgumentException.class, () -> ProjectManifest.load(manifest))
                    .getMessage()
                    .contains("overlap"));
        } finally {
            deleteTree(root);
        }
    }

    @Test
    public void buildRunAndTestUseCompiledLocalJavaSources() throws Exception {
        final var root = Files.createTempDirectory(Path.of("target"), "zeron-java-build-project-")
                .toAbsolutePath()
                .normalize();
        try {
            final var manifest = root.resolve("zeron.toml");
            Files.createDirectories(root.resolve("src/app"));
            Files.createDirectories(root.resolve("tests/app"));
            Files.createDirectories(root.resolve("tests/fixtures"));
            Files.createDirectories(root.resolve("java-src/local"));
            Files.createDirectories(root.resolve("vendor-sources"));
            Files.writeString(root.resolve("java-src/local/Adapter.java"), """
                    package local;

                    public final class Adapter {
                        public static int value() {
                            return 42;
                        }

                        public static String text() {
                            return "x";
                        }
                    }
                    """);
            Files.writeString(root.resolve("vendor-sources/Broken.java"), """
                    package vendor;
                    public final class Broken { this is not Java }
                    """);
            Files.writeString(root.resolve("src/app/Main.zn"), """
                    package app;
                    import local.Adapter;
                    import zeron.io.println;

                    public fn answer(): Int = unsafe Adapter.value();

                    fn main(): Unit {
                        println(unsafe Adapter.value().toString());
                    }
                    """);
            Files.writeString(root.resolve("tests/app/MainTest.zn"), """
                    package app;
                    import local.Adapter;
                    import zeron.test.Test;
                    import zeron.test.TestFailure;
                    import zeron.test.CompileFailure;
                    import zeron.test.assertEquals;

                    @Test
                    public fn usesLocalJava(): Unit performs TestFailure {
                        assertEquals(42, unsafe Adapter.value());
                    }

                    @CompileFailure(fixture = "broken.zn", code = "ZR2014")
                    public fn fixtureUsesLocalJava(): Unit {
                    }
                    """);
            Files.writeString(root.resolve("tests/fixtures/broken.zn"), """
                    package fixtures;
                    import local.Adapter;

                    fn broken(): Int = unsafe Adapter.text();
                    """);
            Files.writeString(manifest, """
                    [project]
                    entry = "src/app/Main.zn"
                    source-roots = ["src"]
                    test-roots = ["tests"]
                    output = "dist"

                    [dependencies]
                    java-build-sources = ["java-src"]
                    java-sources = ["vendor-sources"]

                    [targets.unit]
                    kind = "test"
                    compile-failure-roots = ["tests/fixtures"]
                    """);

            final var source = root.resolve("dist");
            Files.createDirectories(source.resolve("java/local"));
            Files.writeString(source.resolve("stale.txt"), "stale");
            Files.writeString(source.resolve("java/local/Stale.class"), "stale");

            final var build = run("build", "--manifest", manifest.toString());
            assertEquals(build.combined(), 0, build.status());
            assertTrue(Files.isRegularFile(source.resolve("java/local/Adapter.class")));
            assertTrue(Files.isRegularFile(source.resolve("app/Main.class")));
            assertFalse(Files.exists(source.resolve("stale.txt")));
            assertFalse(Files.exists(source.resolve("java/local/Stale.class")));

            final var secondBuild = run("build", "--manifest", manifest.toString());
            assertEquals(secondBuild.combined(), 0, secondBuild.status());
            assertTrue(Files.isRegularFile(source.resolve("java/local/Adapter.class")));

            final var run = run("run", "--manifest", manifest.toString());
            assertEquals(run.combined(), 0, run.status());

            final var report = root.resolve("reports/test.json");
            final var test = run("test", "unit", "--manifest", manifest.toString(), "--report", report.toString());
            assertEquals(test.combined(), 0, test.status());
            final var reportText = Files.readString(report, StandardCharsets.UTF_8);
            assertTrue(reportText, reportText.contains("\"name\":\"app.usesLocalJava\""));
            assertTrue(reportText, reportText.contains("\"status\":\"passed\""));
            assertTrue(
                    test.combined(), test.combined().contains("compile-failure test app.fixtureUsesLocalJava ... ok"));
            assertTrue(Files.isRegularFile(root.resolve("dist/unit/java/local/Adapter.class")));
        } finally {
            deleteTree(root);
        }
    }

    @Test
    public void compilesLocalJavaSourcesIntoEachTargetOutput() throws Exception {
        final var root = Files.createTempDirectory(Path.of("target"), "zeron-java-target-outputs-")
                .toAbsolutePath()
                .normalize();
        try {
            final var manifest = root.resolve("zeron.toml");
            Files.createDirectories(root.resolve("src/app"));
            Files.createDirectories(root.resolve("src/bench"));
            Files.createDirectories(root.resolve("java-src/local"));
            Files.writeString(root.resolve("src/app/App.zn"), "package app;\nfn main() {}\n");
            Files.writeString(root.resolve("src/bench/Bench.zn"), "package bench;\nfn main() {}\n");
            Files.writeString(root.resolve("java-src/local/TargetInfo.java"), """
                    package local;
                    public final class TargetInfo {
                        public static int id() { return 1; }
                    }
                    """);
            Files.writeString(manifest, """
                    [project]
                    entry = "src/app/App.zn"
                    source-roots = ["src"]
                    output = "dist"
                    default-target = "app"

                    [dependencies]
                    java-build-sources = ["java-src"]

                    [targets.app]
                    entry = "src/app/App.zn"

                    [targets.bench]
                    entry = "src/bench/Bench.zn"
                    """);
            assertEquals(
                    0, run("build", "app", "--manifest", manifest.toString()).status());
            assertEquals(
                    0, run("build", "bench", "--manifest", manifest.toString()).status());
            assertTrue(Files.isRegularFile(root.resolve("dist/app/java/local/TargetInfo.class")));
            assertTrue(Files.isRegularFile(root.resolve("dist/bench/java/local/TargetInfo.class")));
            assertTrue(Files.isRegularFile(root.resolve("dist/app/app/App.class")));
            assertTrue(Files.isRegularFile(root.resolve("dist/bench/bench/Bench.class")));
        } finally {
            deleteTree(root);
        }
    }

    @Test
    public void javaCompilationErrorsReportSourceLocationsAndJson() throws Exception {
        final var root = Files.createTempDirectory(Path.of("target"), "zeron-java-compile-error-")
                .toAbsolutePath()
                .normalize();
        try {
            final var manifest = root.resolve("zeron.toml");
            Files.createDirectories(root.resolve("src/app"));
            Files.createDirectories(root.resolve("java-src/local"));
            Files.writeString(root.resolve("src/app/Main.zn"), "package app;\nfn main() {}\n");
            final var badJava = root.resolve("java-src/local/Bad.java");
            Files.writeString(badJava, """
                    package local;

                    public final class Bad {
                        public static int value() {
                            return "not an int";
                        }
                    }
                    """);
            Files.writeString(manifest, """
                    [project]
                    entry = "src/app/Main.zn"
                    source-roots = ["src"]
                    output = "dist"

                    [dependencies]
                    java-build-sources = ["java-src"]
                    """);

            final var build = run("build", "--manifest", manifest.toString());
            assertEquals(build.combined(), 70, build.status());
            assertTrue(build.combined(), build.combined().contains("Bad.java:5:"));
            assertTrue(build.combined(), build.combined().contains("incompatible types"));
            assertFalse(Files.exists(root.resolve("dist/app/Main.class")));

            final var json = run("build", "--manifest", manifest.toString(), "--diagnostics", "json");
            assertEquals(json.combined(), 70, json.status());
            assertTrue(json.error(), json.error().contains("\"code\":\"ZR4002\""));
            assertTrue(json.error(), json.error().contains("\"path\":"));
            assertTrue(json.error(), json.error().contains("Bad.java"));
            assertTrue(json.error(), json.error().contains("\"line\":4"));
            assertTrue(json.error(), json.error().contains("\"column\":"));
            assertTrue(json.error(), json.error().contains("\"message\":"));
            assertFalse(json.error(), json.error().contains("error[ZR4002]"));
        } finally {
            deleteTree(root);
        }
    }

    @Test
    public void generatedLocalClassesTakePrecedenceOverConfiguredClasspath() throws Exception {
        final var root = Files.createTempDirectory(Path.of("target"), "zeron-java-precedence-")
                .toAbsolutePath()
                .normalize();
        try {
            final var manifest = root.resolve("zeron.toml");
            Files.createDirectories(root.resolve("src/app"));
            Files.createDirectories(root.resolve("java-src/local"));
            Files.createDirectories(root.resolve("prebuilt/local"));
            Files.writeString(root.resolve("prebuilt/local/Adapter.java"), """
                    package local;
                    public final class Adapter {
                        public static int configuredOnly() { return 1; }
                    }
                    """);
            compileJava(root.resolve("prebuilt/local/Adapter.java"), root.resolve("prebuilt"));
            Files.writeString(root.resolve("java-src/local/Adapter.java"), """
                    package local;
                    public final class Adapter {
                        public static int generatedOnly() { return 42; }
                    }
                    """);
            Files.writeString(root.resolve("src/app/Main.zn"), """
                    package app;
                    import local.Adapter;
                    import zeron.io.println;
                    fn main(): Unit {
                        println(unsafe Adapter.generatedOnly().toString());
                    }
                    """);
            Files.writeString(manifest, """
                    [project]
                    entry = "src/app/Main.zn"
                    source-roots = ["src"]
                    output = "dist"

                    [dependencies]
                    java-classpath = ["prebuilt"]
                    java-build-sources = ["java-src"]
                    """);
            final var build = run("build", "--manifest", manifest.toString());
            assertEquals(build.combined(), 0, build.status());
            final var run = run("run", "--manifest", manifest.toString());
            assertEquals(run.combined(), 0, run.status());
        } finally {
            deleteTree(root);
        }
    }

    private static void compileJava(final Path source, final Path outputDirectory) throws Exception {
        final var compiler = ToolProvider.getSystemJavaCompiler();
        assertTrue("JDK compiler is required for this test.", compiler != null);
        Files.createDirectories(outputDirectory);
        final var fileManager = compiler.getStandardFileManager(null, java.util.Locale.ROOT, StandardCharsets.UTF_8);
        try (fileManager) {
            final var units = fileManager.getJavaFileObjectsFromPaths(List.of(source));
            final var options = List.of("-d", outputDirectory.toString(), "-proc:none");
            assertTrue(compiler.getTask(null, fileManager, null, options, null, units)
                    .call());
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
