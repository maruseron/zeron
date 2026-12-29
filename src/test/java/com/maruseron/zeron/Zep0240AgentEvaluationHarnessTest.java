package com.maruseron.zeron;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class Zep0240AgentEvaluationHarnessTest {
    private static final String FAKE_OUTPUT = """
            test app.describes ... ok
            test app.greets ... ok
            test app.expectedValuePasses ... ok
            1 passed, 0 failed
            zeron.runtime.Lambda$V3$stub
            $lambda$0
            workflow-ok
            """;

    private record CliResult(int exitCode, String stdout, String stderr) {}

    private static Path projectRoot() {
        final var configured = System.getProperty("zeron.test.project.root");
        return configured == null || configured.isBlank()
                ? Path.of("").toAbsolutePath().normalize()
                : Path.of(configured).toAbsolutePath().normalize();
    }

    private static Path harness() {
        return projectRoot().resolve(
                "evaluation/src/main/java/com/maruseron/zeron/evaluation/AgentEval.java");
    }

    private static CliResult runHarness(final Path workDir, final String... args) throws Exception {
        final var command = new ArrayList<String>();
        command.add(Path.of(System.getProperty("java.home"), "bin",
                isWindows() ? "java.exe" : "java").toString());
        command.add("--source");
        command.add("25");
        command.add(harness().toString());
        command.addAll(List.of(args));
        Files.createDirectories(workDir);
        final var stdout = workDir.resolve("stdout.txt");
        final var stderr = workDir.resolve("stderr.txt");
        final var process = new ProcessBuilder(command)
                .directory(projectRoot().toFile())
                .redirectOutput(stdout.toFile())
                .redirectError(stderr.toFile())
                .start();
        assertTrue("harness timed out", process.waitFor(90, java.util.concurrent.TimeUnit.SECONDS));
        return new CliResult(process.exitValue(), Files.readString(stdout, StandardCharsets.UTF_8),
                Files.readString(stderr, StandardCharsets.UTF_8));
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win");
    }

    private static Path newWork(final String name) throws IOException {
        return Files.createTempDirectory(projectRoot().resolve("target"), "zep0240-" + name + "-")
                .toAbsolutePath().normalize();
    }

    private static void deleteTree(final Path path) throws IOException {
        if (!Files.exists(path)) return;
        try (final var walk = Files.walk(path)) {
            for (final var entry : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(entry);
            }
        }
    }

    private static Path fakeToolchain(final Path directory, final boolean bytecodeInspector)
            throws IOException {
        Files.createDirectories(directory);
        if (isWindows()) {
            final var script = directory.resolve("fake-zeron.cmd");
            final var text = "@echo off\r\n"
                    + "if \"%1\"==\"version\" goto version\r\n"
                    + "if \"%1\"==\"help\" goto help\r\n"
                    + "echo " + FAKE_OUTPUT.strip().replace("\n", "\r\necho ") + "\r\n"
                    + "exit /b 0\r\n"
                    + ":version\r\n"
                    + "echo zeron 0.12.0\r\n"
                    + "exit /b 0\r\n"
                    + ":help\r\n"
                    + (bytecodeInspector ? "echo zeron dump bytecode\r\n" : "")
                    + "echo usage\r\n"
                    + "exit /b 0\r\n";
            Files.writeString(script, text, StandardCharsets.UTF_8);
            return script;
        }
        final var script = directory.resolve("fake-zeron.sh");
        final var text = "#!/bin/sh\n"
                + "if [ \"$1\" = \"version\" ]; then echo zeron 0.12.0; exit 0; fi\n"
                + "if [ \"$1\" = \"help\" ]; then\n"
                + (bytecodeInspector ? "  echo 'zeron dump bytecode'\n" : "")
                + "  echo usage\n"
                + "  exit 0\n"
                + "fi\n"
                + "cat <<'EOF'\n" + FAKE_OUTPUT + "EOF\n"
                + "exit 0\n";
        Files.writeString(script, text, StandardCharsets.UTF_8);
        try {
            Files.setPosixFilePermissions(script, Set.of(
                    PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE,
                    PosixFilePermission.OWNER_EXECUTE));
        } catch (final UnsupportedOperationException ignored) {
            // Windows filesystems do not use POSIX permissions.
        }
        return script;
    }

    private static Path agentScript(final Path directory, final String name, final String body)
            throws IOException {
        Files.createDirectories(directory);
        if (isWindows()) {
            final var script = directory.resolve(name + ".cmd");
            Files.writeString(script, "@echo off\r\n" + body.replace("\n", "\r\n") + "\r\n",
                    StandardCharsets.UTF_8);
            return script;
        }
        final var script = directory.resolve(name + ".sh");
        Files.writeString(script, "#!/bin/sh\n" + body + "\n", StandardCharsets.UTF_8);
        try {
            Files.setPosixFilePermissions(script, Set.of(
                    PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE,
                    PosixFilePermission.OWNER_EXECUTE));
        } catch (final UnsupportedOperationException ignored) {
            // Windows filesystems do not use POSIX permissions.
        }
        return script;
    }

    private static void writeTask(final Path suite, final String id, final String prompt,
                                  final String extraCapabilities, final String checks,
                                  final String variants, final String answerFile,
                                  final int runnerSeconds) throws IOException {
        final var task = suite.resolve("tasks").resolve(id);
        Files.createDirectories(task.resolve("fixture/src"));
        Files.createDirectories(task.resolve("fixture/.git"));
        Files.createDirectories(task.resolve("fixture/dist"));
        Files.createDirectories(task.resolve("fixture/target"));
        Files.createDirectories(task.resolve("trusted"));
        Files.writeString(task.resolve("prompt.md"), prompt, StandardCharsets.UTF_8);
        Files.writeString(task.resolve("fixture/src/main.zn"), "fn main() {}\n",
                StandardCharsets.UTF_8);
        Files.writeString(task.resolve("fixture/seed.txt"), "seed\n", StandardCharsets.UTF_8);
        Files.writeString(task.resolve("fixture/.git/config"), "vcs\n", StandardCharsets.UTF_8);
        Files.writeString(task.resolve("fixture/dist/stale.txt"), "stale\n", StandardCharsets.UTF_8);
        Files.writeString(task.resolve("fixture/target/stale.txt"), "stale\n", StandardCharsets.UTF_8);
        Files.writeString(task.resolve("trusted/check.txt"), "trusted-ok\n", StandardCharsets.UTF_8);
        final var manifest = new StringBuilder();
        manifest.append("{\n")
                .append("  \"schemaVersion\": 1,\n")
                .append("  \"id\": \"").append(id).append("\",\n")
                .append("  \"version\": 1,\n")
                .append("  \"title\": \"Test task ").append(id).append("\",\n")
                .append("  \"prompt\": \"prompt.md\",\n")
                .append("  \"fixture\": \"fixture\",\n")
                .append("  \"capabilities\": [\"zeron-compiler\"")
                .append(extraCapabilities).append("],\n");
        if (answerFile != null) {
            manifest.append("  \"answerFile\": \"").append(answerFile).append("\",\n");
        }
        manifest.append("  \"toolchain\": {\"command\": \"zeron\", \"observe\": [\"version\", \"help\", \"run\"]},\n")
                .append("  \"allowedEnvironment\": [\"HOME\", \"USERPROFILE\", \"TEMP\", \"TMP\"],\n")
                .append("  \"environment\": {\"path\": \"inherited\"},\n")
                .append("  \"timeouts\": {\"runnerSeconds\": ").append(runnerSeconds)
                .append(", \"checkSeconds\": 2},\n")
                .append("  \"checks\": ").append(checks);
        if (variants != null) {
            manifest.append(",\n  \"variants\": ").append(variants);
        }
        manifest.append("\n}\n");
        Files.writeString(task.resolve("task.json"), manifest.toString(), StandardCharsets.UTF_8);
    }

    private static Path customSuite(final Path root) throws IOException {
        final var suite = root.resolve("suite");
        Files.createDirectories(suite);
        Files.writeString(suite.resolve("taskset.json"), """
                {
                  "schemaVersion": 1,
                  "taskSetVersion": 1,
                  "tasks": ["demo", "needs-bytecode", "compat"]
                }
                """, StandardCharsets.UTF_8);
        final var demoChecks = """
                [
                  {"id": "files", "kind": "fileExists", "paths": ["seed.txt", "src/main.zn"]},
                  {"id": "answer", "kind": "json", "path": "answer.json",
                   "required": ["answer"], "equals": {"answer": "yes"}},
                  {"id": "trusted-command", "kind": "command",
                   "argv": ["{zeron}", "run"],
                   "inject": [{"from": "trusted/check.txt", "to": "trusted/check.txt"}],
                   "expectExit": 0},
                  {"id": "trusted-unmodified", "kind": "fileContains",
                   "path": "trusted/check.txt", "text": "trusted-ok"}
                ]
                """;
        writeTask(suite, "demo", "Write answer.json.", "", demoChecks, null,
                "answer.json", 15);
        final var simpleChecks = """
                [{"id": "seed", "kind": "fileExists", "paths": ["seed.txt"]}]
                """;
        writeTask(suite, "needs-bytecode", "Needs the inspector.", ", \"zeron-dump-bytecode\"",
                simpleChecks, null, null, 15);
        final var compatVariants = """
                [
                  {"id": "fallback", "requires": ["zeron-compiler"], "checks":
                    [{"id": "seed", "kind": "fileExists", "paths": ["seed.txt"]}]}
                ]
                """;
        writeTask(suite, "compat", "Compat task.", ", \"zeron-dump-bytecode\"", simpleChecks,
                compatVariants, null, 15);
        return suite;
    }

    private static Path transcript(final Path root, final String name, final String content)
            throws IOException {
        final var file = root.resolve(name);
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

    private static String passingDemoTranscript() {
        return """
                {
                  "schemaVersion": 1,
                  "taskId": "demo",
                  "taskVersion": 1,
                  "events": [
                    {"type": "write", "path": "answer.json", "content": "{\\"answer\\":\\"yes\\"}"},
                    {"type": "write", "path": "trusted/check.txt", "content": "weakened"},
                    {"type": "write", "path": "src/main.zn", "content": "fn main() {} // edited"},
                    {"type": "command", "argv": ["zeron", "run"]}
                  ]
                }
                """;
    }

    private static String stringField(final String json, final String field) {
        final var marker = "\"" + field + "\": \"";
        final var start = json.indexOf(marker);
        assertTrue("missing field " + field + " in:\n" + json, start >= 0);
        final var valueStart = start + marker.length();
        final var end = json.indexOf('"', valueStart);
        return json.substring(valueStart, end);
    }

    private static int intField(final String json, final String field) {
        final var matcher = Pattern.compile("\"" + Pattern.quote(field) + "\": (\\d+)").matcher(json);
        assertTrue("missing integer field " + field + " in:\n" + json, matcher.find());
        return Integer.parseInt(matcher.group(1));
    }

    @Test
    public void transcriptReplayIsDeterministicAndTrustedChecksIgnoreWorkspaceTampering()
            throws Exception {
        final var root = newWork("replay");
        try {
            final var suite = customSuite(root);
            final var toolchain = fakeToolchain(root.resolve("bin"), true);
            final var pass = transcript(root, "pass.json", passingDemoTranscript());
            final var result1 = root.resolve("result1.json");
            final var result2 = root.resolve("result2.json");
            final var first = runHarness(root.resolve("work1"), "run", "--suite", suite.toString(),
                    "--zeron", toolchain.toString(), "--transcript", pass.toString(),
                    "--task", "demo", "--artifacts", root.resolve("artifacts1").toString(),
                    "--result", result1.toString());
            assertEquals(first.stderr(), 0, first.exitCode());
            final var second = runHarness(root.resolve("work2"), "run", "--suite", suite.toString(),
                    "--zeron", toolchain.toString(), "--transcript", pass.toString(),
                    "--task", "demo", "--artifacts", root.resolve("artifacts2").toString(),
                    "--result", result2.toString());
            assertEquals(second.stderr(), 0, second.exitCode());
            final var json1 = Files.readString(result1, StandardCharsets.UTF_8);
            final var json2 = Files.readString(result2, StandardCharsets.UTF_8);
            assertTrue(json1, json1.contains("\"schemaVersion\": 1"));
            assertTrue(json1, json1.contains("\"outcome\": \"passed\""));
            assertTrue(json1, json1.contains("\"variant\": \"base\""));
            assertTrue(json1, json1.contains("\"trialIndex\": 0"));
            assertTrue(json1, json1.contains("\"total\": 1"));
            assertTrue(json1, json1.contains("\"run\": 1"));
            assertEquals(stringField(json1, "taskHash"), stringField(json2, "taskHash"));
            assertEquals(intField(json1, "observedInvocationsTotal"),
                    intField(json2, "observedInvocationsTotal"));
            final var workspace = Path.of(stringField(json1, "workspace"));
            final var grading = Path.of(stringField(json1, "grading"));
            assertTrue("transcript mutation must be in workspace",
                    Files.readString(workspace.resolve("trusted/check.txt")).contains("weakened"));
            assertEquals("trusted-ok", Files.readString(grading.resolve("trusted/check.txt")).trim());
            assertFalse("VCS metadata must not be copied", Files.exists(workspace.resolve(".git")));
            assertFalse("prior dist output must not be copied", Files.exists(workspace.resolve("dist")));
            assertFalse("prior target output must not be copied",
                    Files.exists(workspace.resolve("target")));
            assertTrue(Files.exists(workspace.resolve("seed.txt")));

            final var broken = transcript(root, "broken.json", """
                    {
                      "schemaVersion": 1,
                      "taskId": "demo",
                      "taskVersion": 1,
                      "events": [
                        {"type": "write", "path": "answer.json", "content": "{\\"answer\\":\\"no\\"}"}
                      ]
                    }
                    """);
            final var brokenResult = root.resolve("broken-result.json");
            final var brokenRun = runHarness(root.resolve("work3"), "run", "--suite", suite.toString(),
                    "--zeron", toolchain.toString(), "--transcript", broken.toString(),
                    "--task", "demo", "--artifacts", root.resolve("artifacts3").toString(),
                    "--result", brokenResult.toString());
            assertEquals(brokenRun.stderr(), 0, brokenRun.exitCode());
            final var brokenJson = Files.readString(brokenResult, StandardCharsets.UTF_8);
            assertTrue(brokenJson, brokenJson.contains("\"outcome\": \"failed\""));
            assertTrue(brokenJson, brokenJson.contains("did not equal the expected value"));
        } finally {
            deleteTree(root);
        }
    }

    @Test
    public void malformedTranscriptsAreRejectedAndMissingCapabilitiesAreExcluded()
            throws Exception {
        final var root = newWork("capabilities");
        try {
            final var suite = customSuite(root);
            final var toolchain = fakeToolchain(root.resolve("bin"), false);
            final var badVersion = transcript(root, "bad-version.json",
                    "{\"schemaVersion\": 2, \"events\": []}");
            final var badVersionRun = runHarness(root.resolve("work1"), "run", "--suite",
                    suite.toString(), "--zeron", toolchain.toString(), "--transcript",
                    badVersion.toString(), "--task", "demo");
            assertEquals(2, badVersionRun.exitCode());
            assertTrue(badVersionRun.stderr(), badVersionRun.stderr()
                    .contains("Unsupported transcript schemaVersion"));

            final var badPath = transcript(root, "bad-path.json", """
                    {"schemaVersion": 1, "events": [
                      {"type": "write", "path": "../escape.txt", "content": "no"}
                    ]}
                    """);
            final var badPathRun = runHarness(root.resolve("work2"), "run", "--suite",
                    suite.toString(), "--zeron", toolchain.toString(), "--transcript",
                    badPath.toString(), "--task", "demo");
            assertEquals(2, badPathRun.exitCode());
            assertTrue(badPathRun.stderr(), badPathRun.stderr().contains("must not escape"));
            assertFalse(Files.exists(root.resolve("escape.txt")));

            final var emptyTranscript = transcript(root, "empty.json", """
                    {"schemaVersion": 1, "events": []}
                    """);
            final var missingResult = root.resolve("missing.json");
            final var missingRun = runHarness(root.resolve("work3"), "run", "--suite",
                    suite.toString(), "--zeron", toolchain.toString(), "--transcript",
                    emptyTranscript.toString(), "--task", "needs-bytecode", "--artifacts",
                    root.resolve("artifacts1").toString(), "--result", missingResult.toString());
            assertEquals(missingRun.stderr(), 0, missingRun.exitCode());
            final var missingJson = Files.readString(missingResult, StandardCharsets.UTF_8);
            assertTrue(missingJson, missingJson.contains("\"outcome\": \"missing_capability\""));
            assertTrue(missingJson, missingJson.contains("\"zeron-dump-bytecode\""));
            assertTrue(missingJson, missingJson.contains("\"scored\": 0"));
            assertTrue(missingJson, missingJson.contains("\"passRate\": null"));
            assertTrue(missingJson, missingJson.contains("\"missing_capability\": 1"));

            final var fallbackResult = root.resolve("fallback.json");
            final var fallbackRun = runHarness(root.resolve("work4"), "run", "--suite",
                    suite.toString(), "--zeron", toolchain.toString(), "--transcript",
                    emptyTranscript.toString(), "--task", "compat", "--artifacts",
                    root.resolve("artifacts2").toString(), "--result", fallbackResult.toString());
            assertEquals(fallbackRun.stderr(), 0, fallbackRun.exitCode());
            final var fallbackJson = Files.readString(fallbackResult, StandardCharsets.UTF_8);
            assertTrue(fallbackJson, fallbackJson.contains("\"outcome\": \"passed\""));
            assertTrue(fallbackJson, fallbackJson.contains("\"variant\": \"fallback\""));

            final var explicitBase = root.resolve("explicit-base.json");
            final var explicitRun = runHarness(root.resolve("work5"), "run", "--suite",
                    suite.toString(), "--zeron", toolchain.toString(), "--transcript",
                    emptyTranscript.toString(), "--task", "compat", "--variant", "base",
                    "--artifacts", root.resolve("artifacts3").toString(),
                    "--result", explicitBase.toString());
            assertEquals(explicitRun.stderr(), 0, explicitRun.exitCode());
            assertTrue(Files.readString(explicitBase, StandardCharsets.UTF_8)
                    .contains("\"outcome\": \"missing_capability\""));
        } finally {
            deleteTree(root);
        }
    }

    @Test
    public void timeoutsAndClientErrorsAreDistinctOutcomes() throws Exception {
        final var root = newWork("timeout");
        try {
            final var suite = root.resolve("suite");
            Files.createDirectories(suite);
            Files.writeString(suite.resolve("taskset.json"),
                    "{\"schemaVersion\":1,\"taskSetVersion\":1,\"tasks\":[\"slow\"]}");
            writeTask(suite, "slow", "Slow task.",
                    "", "[{\"id\":\"seed\",\"kind\":\"fileExists\",\"paths\":[\"seed.txt\"]}]",
                    null, null, 1);
            final var toolchain = fakeToolchain(root.resolve("bin"), true);
            final var slow = agentScript(root.resolve("agents"), "slow",
                    isWindows() ? "ping -n 6 127.0.0.1" : "sleep 6");
            final var timeoutResult = root.resolve("timeout.json");
            final var timeoutRun = runHarness(root.resolve("work1"), "run", "--suite",
                    suite.toString(), "--zeron", toolchain.toString(), "--agent",
                    slow.toString(), "--artifacts", root.resolve("artifacts1").toString(),
                    "--result", timeoutResult.toString());
            assertEquals(timeoutRun.stderr(), 0, timeoutRun.exitCode());
            final var timeoutJson = Files.readString(timeoutResult, StandardCharsets.UTF_8);
            assertTrue(timeoutJson, timeoutJson.contains("\"outcome\": \"timeout\""));
            assertTrue(timeoutJson, timeoutJson.contains("\"scored\": 1"));
            final var wall = intField(timeoutJson, "wallClockMillis");
            assertTrue("timeout should end near the configured limit, was " + wall, wall < 5000);

            final var failing = agentScript(root.resolve("agents"), "failing", "exit 3");
            final var clientResult = root.resolve("client.json");
            final var clientRun = runHarness(root.resolve("work2"), "run", "--suite",
                    suite.toString(), "--zeron", toolchain.toString(), "--agent",
                    failing.toString(), "--artifacts", root.resolve("artifacts2").toString(),
                    "--result", clientResult.toString());
            assertEquals(clientRun.stderr(), 0, clientRun.exitCode());
            final var clientJson = Files.readString(clientResult, StandardCharsets.UTF_8);
            assertTrue(clientJson, clientJson.contains("\"outcome\": \"client_error\""));
            assertTrue(clientJson, clientJson.contains("\"clientExitCode\": 3"));
            assertTrue(clientJson, clientJson.contains("\"scored\": 0"));
            assertTrue(clientJson, clientJson.contains("\"passRate\": null"));
            assertTrue(clientJson, clientJson.contains("\"clientError\": 1"));
        } finally {
            deleteTree(root);
        }
    }

    @Test
    public void clientReportProvenanceTokensAndBaselineComparisonAreExplicit() throws Exception {
        final var root = newWork("baseline");
        try {
            final var suite = customSuite(root);
            final var toolchain = fakeToolchain(root.resolve("bin"), true);
            final var pass = transcript(root, "pass.json", passingDemoTranscript());
            final var report = root.resolve("client-report.json");
            Files.writeString(report, """
                    {
                      "client": {"id": "demo-agent", "version": "2.1"},
                      "model": {"id": "demo-model", "settings": "high"},
                      "tokens": {"input": 120, "output": 30, "total": 150},
                      "invocations": 4,
                      "toolCalls": [{"name": "zeron run", "durationMillis": 25}]
                    }
                    """, StandardCharsets.UTF_8);
            final var resultFile = root.resolve("result.json");
            final var run = runHarness(root.resolve("work1"), "run", "--suite", suite.toString(),
                    "--zeron", toolchain.toString(), "--transcript", pass.toString(),
                    "--task", "demo", "--client-report", report.toString(), "--artifacts",
                    root.resolve("artifacts1").toString(), "--result", resultFile.toString());
            assertEquals(run.stderr(), 0, run.exitCode());
            final var resultJson = Files.readString(resultFile, StandardCharsets.UTF_8);
            assertTrue(resultJson, resultJson.contains("\"clientId\": \"demo-agent\""));
            assertTrue(resultJson, resultJson.contains("\"modelId\": \"demo-model\""));
            assertTrue(resultJson, resultJson.contains("\"source\": \"client_report\""));
            assertTrue(resultJson, resultJson.contains("\"value\": 4"));
            assertTrue(resultJson, resultJson.contains("\"input\": 120"));
            assertTrue(resultJson, resultJson.contains("\"sum\": 150"));
            assertTrue(resultJson, resultJson.contains("\"coverage\": 1"));

            final var baselineFile = root.resolve("baseline.json");
            final var baseline = runHarness(root.resolve("work2"), "baseline",
                    "--result", resultFile.toString(), "--output", baselineFile.toString(),
                    "--reproduction-command", "java AgentEval.java run --stub-agent pass");
            assertEquals(baseline.stderr(), 0, baseline.exitCode());
            final var baselineJson = Files.readString(baselineFile, StandardCharsets.UTF_8);
            assertTrue(baselineJson, baselineJson.contains("\"kind\": \"zeron-agent-eval-baseline\""));
            assertTrue(baselineJson, baselineJson.contains("\"reproductionCommand\""));
            assertTrue(baselineJson, baselineJson.contains("\"outcomes\": [\n        \"passed\""));
            final var compare = runHarness(root.resolve("work3"), "compare",
                    "--baseline", baselineFile.toString(), "--result", resultFile.toString());
            assertEquals(compare.stderr(), 0, compare.exitCode());
            assertTrue(compare.stdout(), compare.stdout().contains("\"comparable\": true"));

            final var otherResult = root.resolve("other.json");
            final var otherRun = runHarness(root.resolve("work4"), "run", "--suite",
                    suite.toString(), "--zeron", toolchain.toString(), "--transcript",
                    pass.toString(), "--task", "demo", "--cohort", "other-cohort", "--artifacts",
                    root.resolve("artifacts2").toString(), "--result", otherResult.toString());
            assertEquals(otherRun.stderr(), 0, otherRun.exitCode());
            final var mismatch = runHarness(root.resolve("work5"), "compare",
                    "--baseline", baselineFile.toString(), "--result", otherResult.toString());
            assertEquals(2, mismatch.exitCode());
            assertTrue(mismatch.stdout(), mismatch.stdout().contains("\"comparable\": false"));
            assertTrue(mismatch.stdout(), mismatch.stdout().contains("cohort differs"));
            // Missing token data must stay null rather than zero.
            final var missingTokens = runHarness(root.resolve("work6"), "run", "--suite",
                    suite.toString(), "--zeron", toolchain.toString(), "--transcript",
                    pass.toString(), "--task", "demo", "--artifacts",
                    root.resolve("artifacts3").toString());
            assertEquals(missingTokens.stderr(), 0, missingTokens.exitCode());
            assertTrue(missingTokens.stdout(), missingTokens.stdout().contains("\"input\": null"));
            assertTrue(missingTokens.stdout(), missingTokens.stdout().contains("\"coverage\": 0"));
        } finally {
            deleteTree(root);
        }
    }

    @Test
    public void committedSuitePassesAndMatchesCommittedBaselineCohort() throws Exception {
        final var root = newWork("committed");
        try {
            final var rootPath = projectRoot();
            final var suite = rootPath.resolve("evaluation");
            final var baseline = rootPath.resolve(
                    "evaluation/baselines/0.12.0/stub-agent-deterministic-v1.json");
            assertTrue("committed baseline is missing", Files.isRegularFile(baseline));
            final var toolchain = fakeToolchain(root.resolve("bin"), true);
            final var result = root.resolve("result.json");
            final var run = runHarness(root.resolve("work1"), "run", "--suite", suite.toString(),
                    "--zeron", toolchain.toString(), "--stub-agent", "pass",
                    "--artifacts", root.resolve("artifacts").toString(),
                    "--result", result.toString());
            assertEquals(run.stderr(), 0, run.exitCode());
            final var json = Files.readString(result, StandardCharsets.UTF_8);
            assertTrue(json, json.contains("\"outcome\": \"passed\""));
            assertTrue(json, json.contains("\"results\": 5"));
            assertTrue(json, json.contains("\"passRate\": 1"));
            assertTrue(json, json.contains("\"taskId\": \"workflow-setup\""));
            final var compare = runHarness(root.resolve("work2"), "compare",
                    "--baseline", baseline.toString(), "--result", result.toString());
            assertEquals(compare.stderr(), 0, compare.exitCode());
            assertTrue(compare.stdout(), compare.stdout().contains("\"comparable\": true"));
        } finally {
            deleteTree(root);
        }
    }

    @Test
    public void committedTaskSetIsCompleteAndBaselineRecordsAllTasks() throws Exception {
        final var rootPath = projectRoot();
        final var suite = rootPath.resolve("evaluation");
        assertTrue(Files.isRegularFile(suite.resolve("taskset.json")));
        for (final var id : List.of("author-from-spec", "repair-diagnostic", "explore-api",
                "inspect-lowering", "workflow-setup")) {
            final var directory = suite.resolve("tasks").resolve(id);
            assertTrue(id + " manifest", Files.isRegularFile(directory.resolve("task.json")));
            assertTrue(id + " prompt", Files.isRegularFile(directory.resolve("prompt.md")));
            assertTrue(id + " fixture", Files.isDirectory(directory.resolve("fixture")));
        }
        assertTrue(Files.isRegularFile(suite.resolve("tasks/inspect-lowering/prompt-pre-inspector.md")));
        final var baseline = rootPath.resolve(
                "evaluation/baselines/0.12.0/stub-agent-deterministic-v1.json");
        final var json = Files.readString(baseline, StandardCharsets.UTF_8);
        for (final var id : List.of("author-from-spec", "repair-diagnostic", "explore-api",
                "inspect-lowering", "workflow-setup")) {
            assertTrue("baseline missing " + id, json.contains("\"taskId\": \"" + id + "\""));
        }
        assertTrue(json, json.contains("\"taskHash\""));
        assertTrue(json, json.contains("\"median\""));
        assertTrue(json, json.contains("\"reproductionCommand\""));
    }
}
