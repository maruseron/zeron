package com.maruseron.zeron;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class CheckCommandTest {
    private record Result(int status, String stdout, String stderr) {}

    private static Result run(final String... args) throws Exception {
        return run(null, args);
    }

    private static Result run(final byte[] stdin, final String... args) throws Exception {
        final var stdout = new ByteArrayOutputStream();
        final var stderr = new ByteArrayOutputStream();
        final var originalOut = System.out;
        final var originalErr = System.err;
        final var originalIn = System.in;
        try {
            System.setOut(new PrintStream(stdout, true, StandardCharsets.UTF_8));
            System.setErr(new PrintStream(stderr, true, StandardCharsets.UTF_8));
            if (stdin != null) System.setIn(new ByteArrayInputStream(stdin));
            final var status = Zeron.runCli(args);
            return new Result(status, stdout.toString(StandardCharsets.UTF_8),
                    stderr.toString(StandardCharsets.UTF_8));
        } finally {
            System.setOut(originalOut);
            System.setErr(originalErr);
            System.setIn(originalIn);
        }
    }

    private static Path project(final Path root, final String manifestExtra) throws Exception {
        Files.createDirectories(root.resolve("src/app"));
        Files.writeString(root.resolve("src/app/Main.zn"), """
                package app;
                fn main(): Int = 42;
                """);
        Files.writeString(root.resolve("zeron.toml"), """
                [project]
                entry = "src/app/Main.zn"
                source-roots = ["src"]
                output = "dist"

                [platform]
                stdlib = "source"
                """ + manifestExtra);
        return root;
    }

    private static void deleteTree(final Path path) throws Exception {
        if (!Files.exists(path)) return;
        try (final var walk = Files.walk(path)) {
            for (final var entry : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(entry);
            }
        }
    }

    @Test
    public void checksACleanProjectFileWithoutWritingArtifacts() throws Exception {
        final var root = Files.createTempDirectory(Path.of("target"), "zeron-check-clean-");
        try {
            project(root, "");
            final var result = run("check", root.resolve("src/app/Main.zn").toString());

            assertEquals(result.stderr(), 0, result.status());
            assertEquals("", result.stdout());
            assertEquals("", result.stderr());
            assertFalse(Files.exists(root.resolve("dist")));
        } finally {
            deleteTree(root);
        }
    }

    @Test
    public void emitsProjectRelativeJsonOnStderrAndLeavesStdoutAndDistUntouched() throws Exception {
        final var root = Files.createTempDirectory(Path.of("target"), "zeron-check-json-");
        try {
            project(root, "");
            Files.writeString(root.resolve("src/app/Main.zn"), """
                    package app;
                    fn main(): Int = "wrong";
                    """);
            Files.createDirectories(root.resolve("dist"));
            Files.writeString(root.resolve("dist/sentinel.txt"), "keep");

            final var result = run("check",
                    root.resolve("src/app/Main.zn").toString(),
                    "--diagnostics", "json");

            assertEquals(result.stderr(), 1, result.status());
            assertEquals(result.stdout(), "", result.stdout());
            assertTrue(result.stderr(), result.stderr().startsWith(
                    "{\"schemaVersion\":1,\"command\":\"check\",\"diagnostics\":["));
            assertTrue(result.stderr(), result.stderr().contains("\"code\":\"ZR2014\""));
            assertTrue(result.stderr(), result.stderr().contains("\"path\":\"src/app/Main.zn\""));
            assertTrue(result.stderr(), result.stderr().contains("\"explanation\":{\"summary\":"));
            assertEquals("keep", Files.readString(root.resolve("dist/sentinel.txt")));
            try (final var entries = Files.list(root.resolve("dist"))) {
                assertEquals(1, entries.count());
            }
        } finally {
            deleteTree(root);
        }
    }

    @Test
    public void matchesBuildDiagnosticsForTheSameFrontEndError() throws Exception {
        final var root = Files.createTempDirectory(Path.of("target"), "zeron-check-parity-");
        try {
            project(root, "");
            Files.writeString(root.resolve("src/app/Main.zn"), """
                    package app;
                    fn main(): Int = "wrong";
                    """);
            final var check = run("check",
                    root.resolve("src/app/Main.zn").toString(), "--diagnostics", "json");
            final var build = run("build", "--manifest", root.resolve("zeron.toml").toString(),
                    "--diagnostics", "json");

            assertEquals(1, check.status());
            assertEquals(71, build.status());
            assertTrue(check.stderr(), check.stderr().contains("\"code\":\"ZR2014\""));
            assertTrue(build.stderr(), build.stderr().contains("\"code\":\"ZR2014\""));
            assertTrue(check.stderr(), check.stderr().contains("\"message\":\"Expected Int, found String.\""));
            assertTrue(build.stderr(), build.stderr().contains("\"message\":\"Expected Int, found String.\""));
        } finally {
            deleteTree(root);
        }
    }

    @Test
    public void honorsManifestWarningPolicyAndSharedFlags() throws Exception {
        final var root = Files.createTempDirectory(Path.of("target"), "zeron-check-warnings-");
        try {
            project(root, """
                    [build]
                    deny-warnings = true
                    """);
            Files.writeString(root.resolve("src/app/Main.zn"), """
                    package app;
                    fn main(): Int {
                        let unused = 1;
                        return 2;
                    }
                    """);
            final var source = root.resolve("src/app/Main.zn").toString();
            final var warned = run("check", source);
            assertEquals(warned.stderr(), 1, warned.status());
            assertEquals("", warned.stdout());
            assertTrue(warned.stderr(), warned.stderr().contains("warning[ZR3011]"));

            final var allowed = run("check", source, "--no-deny-warnings");
            assertEquals(allowed.stderr(), 0, allowed.status());
            assertTrue(allowed.stderr(), allowed.stderr().contains("warning[ZR3011]"));

            final var hidden = run("check", source, "--no-warnings");
            assertEquals(hidden.stderr(), 1, hidden.status());
            assertFalse(hidden.stderr(), hidden.stderr().contains("warning[ZR3011]"));

            final var hiddenAllowed = run("check", source, "--no-warnings",
                    "--no-deny-warnings");
            assertEquals(hiddenAllowed.stderr(), 0, hiddenAllowed.status());
            assertEquals("", hiddenAllowed.stderr());
        } finally {
            deleteTree(root);
        }
    }

    @Test
    public void emitsRelatedLocationsAndExplanationSummaryForImmutabilityDiagnostics()
            throws Exception {
        final var root = Files.createTempDirectory(Path.of("target"), "zeron-check-related-");
        try {
            project(root, "");
            Files.writeString(root.resolve("src/app/Main.zn"), """
                    package app;
                    immutable class Cache {
                        items: Array<Int>;
                    }
                    fn main(): Unit = ();
                    """);
            final var result = run("check", root.resolve("src/app/Main.zn").toString(),
                    "--diagnostics", "json");

            assertEquals(result.stderr(), 1, result.status());
            assertEquals("", result.stdout());
            assertTrue(result.stderr(), result.stderr().contains("\"code\":\"ZR2068\""));
            assertTrue(result.stderr(), result.stderr().contains("\"related\":[{\"path\":\"src/app/Main.zn\""));
            assertTrue(result.stderr(), result.stderr().contains("field 'items'"));
            assertTrue(result.stderr(), result.stderr().contains("\"explanation\":{\"summary\":"));
        } finally {
            deleteTree(root);
        }
    }

    @Test
    public void discoversTheNearestManifestAndChecksFilesOutsideTargets() throws Exception {
        final var root = Files.createTempDirectory(Path.of("target"), "zeron-check-discovery-");
        try {
            project(root, "");
            final var nested = root.resolve("src/app/extra");
            Files.createDirectories(nested);
            Files.writeString(nested.resolve("Other.zn"), """
                    package app.extra;
                    fn broken(): Int = "not an int";
                    """);
            final var result = run("check", nested.resolve("Other.zn").toString(),
                    "--diagnostics", "json");

            assertEquals(result.stderr(), 1, result.status());
            assertTrue(result.stderr(), result.stderr().contains("\"path\":\"src/app/extra/Other.zn\""));
            assertEquals("", result.stdout());
        } finally {
            deleteTree(root);
        }
    }

    @Test
    public void checksStandardInputWithAProjectManifest() throws Exception {
        final var root = Files.createTempDirectory(Path.of("target"), "zeron-check-stdin-");
        try {
            project(root, "");
            final var clean = run("""
                    fn main(): Int = 42;
                    """.getBytes(StandardCharsets.UTF_8),
                    "check", "-", "--manifest", root.resolve("zeron.toml").toString());
            assertEquals(clean.stderr(), 0, clean.status());
            assertEquals("", clean.stdout());

            final var failing = run("""
                    fn main(): Int = "wrong";
                    """.getBytes(StandardCharsets.UTF_8),
                    "check", "-", "--manifest", root.resolve("zeron.toml").toString(),
                    "--diagnostics", "json");
            assertEquals(failing.stderr(), 1, failing.status());
            assertEquals("", failing.stdout());
            assertTrue(failing.stderr(), failing.stderr().contains("\"path\":\"<stdin>\""));
            assertTrue(failing.stderr(), failing.stderr().contains("\"code\":\"ZR2014\""));
        } finally {
            deleteTree(root);
        }
    }

    @Test
    public void checksStandaloneFilesAndRelativeImportsWithoutAManifest() throws Exception {
        final var root = Files.createTempDirectory(Path.of("target"), "zeron-check-standalone-");
        try {
            Files.createDirectories(root.resolve("lib/app/util"));
            final var main = root.resolve("lib/app/Main.zn");
            final var helper = root.resolve("lib/app/util/Helper.zn");
            Files.writeString(main, """
                    package app;
                    import app.util.answer as answer;
                    fn main(): Int = answer();
                    """);
            Files.writeString(helper, """
                    package app.util;
                    public fn answer(): Int = 42;
                    """);
            final var result = run("check", main.toString());

            assertEquals(result.stderr(), 0, result.status());
            assertEquals("", result.stdout());
            assertEquals("", result.stderr());
            assertFalse(Files.exists(root.resolve("dist")));
        } finally {
            deleteTree(root);
        }
    }

    @Test
    public void returnsStatusTwoForInvocationManifestAndIoErrors() throws Exception {
        final var root = Files.createTempDirectory(Path.of("target"), "zeron-check-errors-");
        try {
            project(root, "");
            final var silent = run("check", root.resolve("src/app/Main.zn").toString(),
                    "--unknown");
            assertEquals(2, silent.status());
            assertEquals("", silent.stdout());
            assertTrue(silent.stderr(), silent.stderr().startsWith("error: "));

            final var missing = run("check", root.resolve("src/app/Main.zn").toString(),
                    "--manifest", root.resolve("missing.toml").toString());
            assertEquals(2, missing.status());
            assertEquals("", missing.stdout());
            assertTrue(missing.stderr(), missing.stderr().contains("Project manifest"));

            final var badStdin = run("fn main() {}".getBytes(StandardCharsets.UTF_8),
                    "check", "-", "--manifest", root.resolve("zeron.toml").toString(),
                    "--diagnostics", "json", "--manifest", root.resolve("missing.toml").toString());
            assertEquals(2, badStdin.status());
            assertEquals("", badStdin.stdout());
        } finally {
            deleteTree(root);
        }
    }
}
