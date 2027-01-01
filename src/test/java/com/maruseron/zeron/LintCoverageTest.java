package com.maruseron.zeron;

import com.maruseron.zeron.analize.ResolutionService;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.diagnostic.DiagnosticCode;
import com.maruseron.zeron.diagnostic.LintConfiguration;
import com.maruseron.zeron.diagnostic.LintGroup;
import com.maruseron.zeron.diagnostic.LintLevel;
import com.maruseron.zeron.diagnostic.LintPolicy;
import com.maruseron.zeron.diagnostic.LintRegistry;
import com.maruseron.zeron.diagnostic.RunDiagnostics;
import com.maruseron.zeron.diagnostic.Severity;
import com.maruseron.zeron.project.ProjectManifest;
import com.maruseron.zeron.scan.Scanner;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class LintCoverageTest {
    private final List<Path> temporaryDirectories = new java.util.ArrayList<>();

    @Before
    public void resetCompilerState() {
        Zeron.beginReplSubmission();
    }

    @After
    public void cleanUp() throws IOException {
        Zeron.beginReplSubmission();
        for (final var directory : temporaryDirectories) {
            try (final var paths = Files.walk(directory)) {
                for (final var path :
                        paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(path);
                }
            }
        }
    }

    @Test
    public void manifestAcceptsProjectAndTargetLints() throws Exception {
        final var manifest = writeProject("""
                [lints]
                stylistic = "allow"
                pedantic = "warn"

                [lints.rules]
                ZR3011 = "deny"

                [targets.bench]
                entry = "src/Main.zn"

                [targets.bench.lints]
                stylistic = "warn"

                [targets.bench.lints.rules]
                ZR3011 = "allow"
                """);

        final var project = ProjectManifest.load(manifest);
        assertEquals(LintLevel.ALLOW, project.lints().groups().get(LintGroup.STYLISTIC));
        assertEquals(LintLevel.WARN, project.lints().groups().get(LintGroup.PEDANTIC));
        assertEquals(LintLevel.DENY, project.lints().rules().get(code("ZR3011")));

        final var target = project.selectTarget(java.util.Optional.of("bench"));
        assertEquals(LintLevel.WARN, target.lints().groups().get(LintGroup.STYLISTIC));
        assertEquals(LintLevel.ALLOW, target.lints().rules().get(code("ZR3011")));
    }

    @Test
    public void zep221LintExamplesParseAsZeron() throws Exception {
        for (var code = 3023; code <= 3064; code++) {
            if (code == 3043 || code == 3055 || code == 3059) continue;
            final var resource = "errorcode/ZR" + code + ".md";
            try (final var stream = getClass().getClassLoader().getResourceAsStream(resource)) {
                assertTrue("Missing " + resource, stream != null);
                final var markdown = new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                var searchFrom = 0;
                while (searchFrom < markdown.length()) {
                    final var start = markdown.indexOf("```zeron", searchFrom);
                    if (start < 0) break;
                    final var contentStart = start + "```zeron".length();
                    final var end = markdown.indexOf("```", contentStart);
                    assertTrue("Unclosed Zeron fence in " + resource, end >= 0);
                    final var snippet = markdown.substring(contentStart, end).trim();
                    final var source = "package app;\n" + snippet;
                    final var parsed = Parser.of(Scanner.from(source, "errorcode/ZR" + code + ".zn")
                                    .scanTokens())
                            .parseCompilationUnitWithDiagnostics("errorcode/ZR" + code + ".zn");
                    assertTrue(
                            resource + " example has parser diagnostics: " + parsed.diagnostics(),
                            parsed.diagnostics().isEmpty());
                    searchFrom = end + 3;
                }
            }
        }
    }

    @Test
    public void registryContainsEveryAcceptedZep221LintCode() {
        final var codes = List.of(
                "ZR3010", "ZR3011", "ZR3012", "ZR3013", "ZR3014", "ZR3015", "ZR3016", "ZR3017", "ZR3018", "ZR3019",
                "ZR3020", "ZR3021", "ZR3022", "ZR3023", "ZR3024", "ZR3025", "ZR3026", "ZR3027", "ZR3028", "ZR3029",
                "ZR3030", "ZR3031", "ZR3032", "ZR3033", "ZR3034", "ZR3035", "ZR3036", "ZR3037", "ZR3038", "ZR3039",
                "ZR3040", "ZR3041", "ZR3042", "ZR3044", "ZR3045", "ZR3046", "ZR3047", "ZR3048", "ZR3049", "ZR3050",
                "ZR3051", "ZR3052", "ZR3053", "ZR3054", "ZR3056", "ZR3057", "ZR3058", "ZR3060", "ZR3061", "ZR3062",
                "ZR3063", "ZR3064", "ZR3066");
        for (final var value : codes) {
            assertTrue(value, LintRegistry.find(value).isPresent());
        }
        assertEquals(codes.size(), LintRegistry.rules().size());
    }

    @Test
    public void manifestRejectsUnknownLintConfiguration() throws Exception {
        assertManifestRejected("""
                [lints]
                unknown = "warn"
                """, "Unknown key");
        assertManifestRejected("""
                [lints]
                correctness = "loud"
                """, "Unknown lint level");
        assertManifestRejected("""
                [lints.rules]
                ZR9999 = "warn"
                """, "Unknown lint code");
        assertManifestRejected("""
                [lints.rules]
                ZR3011 = 1
                """, "must be a string level");
    }

    @Test
    public void effectivePolicyFollowsDocumentedPrecedence() {
        final var rule = LintRegistry.find(code("ZR3011")).orElseThrow();
        final var project =
                LintConfiguration.builder().rule(rule.code(), LintLevel.WARN).build();
        final var target = LintConfiguration.builder()
                .group(LintGroup.CORRECTNESS, LintLevel.ALLOW)
                .build();
        final var commandLine = LintConfiguration.builder()
                .group(LintGroup.CORRECTNESS, LintLevel.DENY)
                .build();

        // A target group setting overrides a project rule setting.
        assertEquals(LintLevel.ALLOW, LintPolicy.of(target, project).levelFor(rule));
        // A command-line group setting overrides a target rule setting.
        final var targetRule = LintConfiguration.builder()
                .rule(rule.code(), LintLevel.ALLOW)
                .group(LintGroup.CORRECTNESS, LintLevel.WARN)
                .build();
        assertEquals(
                LintLevel.DENY, LintPolicy.of(commandLine, targetRule, project).levelFor(rule));
        // Within one scope, a rule entry overrides a group entry.
        assertEquals(LintLevel.ALLOW, LintPolicy.of(targetRule).levelFor(rule));
        // An unconfigured rule keeps its built-in default.
        assertEquals(rule.defaultLevel(), LintPolicy.DEFAULT.levelFor(rule));
    }

    @Test
    public void allowWarnAndDenyControlLintEmission() {
        final var source = """
                package warnings;
                fn unusedHelper(): Int = 1;
                fn main(): Unit {
                    let ignored = 1;
                    ();
                }
                """;

        final var allowed = resolve(source, rulePolicy("ZR3011", LintLevel.ALLOW));
        assertFalse(allowed.warnings().toString(), hasCode(allowed, "ZR3011"));
        assertFalse(allowed.errors().toString(), hasCode(allowed, "ZR3011"));

        final var warned = resolve(source, rulePolicy("ZR3011", LintLevel.WARN));
        assertTrue(warned.warnings().toString(), hasCode(warned, "ZR3011"));

        final var denied = resolve(source, rulePolicy("ZR3011", LintLevel.DENY));
        final var lintError = denied.errors().stream()
                .filter(diagnostic -> diagnostic.code().value().equals("ZR3011"))
                .findFirst()
                .orElseThrow();
        assertEquals(Severity.ERROR, lintError.severity());
        assertFalse(denied.warnings().stream()
                .anyMatch(diagnostic -> diagnostic.code().value().equals("ZR3011")));
        // A deny lint does not abort the rest of the lint pass.
        assertTrue(denied.warnings().toString(), hasCode(denied, "ZR3013"));
    }

    @Test
    public void denyLintFailsStandaloneCompilationWithAnalysisStatus() throws Exception {
        final var source = writeSource("deny.zn", """
                package warnings;
                fn unusedHelper(): Int = 1;
                fn main(): Unit = ();
                """);
        final var jar = source.resolveSibling("deny.jar");
        assertEquals(71, Zeron.runCli(source.toString(), "--lint", "ZR3013=deny", "--jar-output", jar.toString()));
        assertEquals(
                71,
                Zeron.runCli(
                        source.toString(), "--lint", "ZR3013=deny", "--no-warnings", "--jar-output", jar.toString()));
    }

    @Test
    public void neverReassignedMutTracksAssignmentsAndCoalesceAssignments() {
        final var neverReassigned = resolve("""
                package warnings;
                fn sample(): Int {
                    let mut unused = 1;
                    let mut readOnly = 2;
                    let mut captured = 3;
                    let mut nullable: Int? = null;
                    let callback = () -> captured + 1;
                    unused = 4;
                    nullable ??= 5;
                    return readOnly + callback();
                }
                fn main(): Unit = ();
                """, rulePolicy("ZR3022", LintLevel.WARN));
        assertTrue(neverReassigned.warnings().toString(), hasCode(neverReassigned, "ZR3022"));
        assertTrue(
                neverReassigned.warnings().toString(),
                neverReassigned.warnings().toString().contains("controls reassignment"));

        final var reassignedInsideLambda = resolve("""
                package warnings;
                fn sample(): Int {
                    let mut value = 1;
                    let callback = () -> {
                        value = 2;
                        value;
                    };
                    return callback();
                }
                fn main(): Unit = ();
                """, rulePolicy("ZR3022", LintLevel.WARN));
        assertFalse(reassignedInsideLambda.warnings().toString(), hasCode(reassignedInsideLambda, "ZR3022"));
    }

    @Test
    public void neverReassignedMutExplainsReferenceTypesThatAlreadyPermitMutation() {
        final var reference = resolve("""
                package warnings;
                fn fill(values: &Array<Int>): Unit {
                    let mut target: &Array<Int> = values;
                    target[0] = 0;
                }
                fn main(): Unit = ();
                """, rulePolicy("ZR3022", LintLevel.WARN));
        assertTrue(reference.warnings().toString(), hasCode(reference, "ZR3022"));
        assertTrue(
                reference.warnings().toString(), reference.warnings().toString().contains("already permits mutation"));
    }

    @Test
    public void commandLineAcceptsRepeatableLintOverrides() throws Exception {
        final var source = writeSource("lint.zn", """
                package warnings;
                fn main(): Unit = ();
                """);
        final var parsed = CliParser.parse(source.toString(), "--lint", "stylistic=allow", "--lint", "ZR3011=deny");
        final var compile = (CliParser.Compile) ((CliParser.Parsed) parsed).invocation();
        final var policy = compile.lintPolicy();
        assertEquals(
                LintLevel.ALLOW,
                policy.levelFor(LintRegistry.find(code("ZR3016")).orElseThrow()));
        assertEquals(
                LintLevel.DENY,
                policy.levelFor(LintRegistry.find(code("ZR3011")).orElseThrow()));
    }

    @Test
    public void commandLineRejectsInvalidLintOverrides() throws Exception {
        final var source = writeSource("lint.zn", """
                package warnings;
                fn main(): Unit = ();
                """).toString();
        assertTrue(invalid(source, "--lint", "ZR3011").message().contains("--lint requires"));
        assertTrue(invalid(source, "--lint", "ZR3011=loud").message().contains("Unknown lint level"));
        assertTrue(invalid(source, "--lint", "ZR9999=warn").message().contains("Unknown lint code"));
        assertTrue(invalid(source, "--lint", "nostalgic=warn").message().contains("Unknown lint rule or group"));
        assertTrue(invalid(source, "--lint", "ZR3011=warn", "--lint", "ZR3011=deny")
                .message()
                .contains("Duplicate"));
        assertTrue(invalid(source, "--lint", "stylistic=warn", "--lint", "stylistic=deny")
                .message()
                .contains("Duplicate"));
    }

    private static CliParser.InvalidArguments invalid(final String... args) {
        final var parsed = CliParser.parse(args);
        assertTrue("expected invalid arguments for " + List.of(args), parsed instanceof CliParser.InvalidArguments);
        return (CliParser.InvalidArguments) parsed;
    }

    private static com.maruseron.zeron.analize.ResolutionResult resolve(final String source, final LintPolicy policy) {
        final var diagnostics = new RunDiagnostics(policy);
        final var unit = parse("lint.zn", source, diagnostics);
        return new ResolutionService("warnings").resolveUnitsWithDiagnostics(List.of(unit), diagnostics);
    }

    private static LintPolicy rulePolicy(final String code, final LintLevel level) {
        return new LintPolicy(
                List.of(LintConfiguration.builder().rule(code(code), level).build()));
    }

    private static boolean hasCode(final com.maruseron.zeron.analize.ResolutionResult result, final String code) {
        return result.warnings().stream()
                        .anyMatch(diagnostic -> diagnostic.code().value().equals(code))
                || result.errors().stream()
                        .anyMatch(diagnostic -> diagnostic.code().value().equals(code));
    }

    private static DiagnosticCode code(final String value) {
        return new DiagnosticCode(value);
    }

    private static CompilationUnit parse(final String sourcePath, final String source) {
        return parse(sourcePath, source, new RunDiagnostics());
    }

    private static CompilationUnit parse(
            final String sourcePath, final String source, final RunDiagnostics diagnostics) {
        return Parser.of(Scanner.from(source, sourcePath).scanTokens(), diagnostics)
                .parseCompilationUnit(sourcePath);
    }

    private void assertManifestRejected(final String lintTable, final String message) throws Exception {
        final var manifest = writeProject(lintTable);
        final var error = assertThrows(IllegalArgumentException.class, () -> ProjectManifest.load(manifest));
        assertTrue(error.getMessage(), error.getMessage().contains(message));
    }

    private Path writeProject(final String body) throws IOException {
        final var root = Files.createTempDirectory(Path.of("target"), "zeron-lints-")
                .toAbsolutePath()
                .normalize();
        temporaryDirectories.add(root);
        final var source = root.resolve("src/Main.zn");
        Files.createDirectories(source.getParent());
        Files.writeString(source, """
                package app;
                fn main(): Unit = ();
                """);
        final var manifest = root.resolve("zeron.toml");
        Files.writeString(manifest, """
                [project]
                entry = "src/Main.zn"
                source-roots = ["src"]

                """ + body);
        return manifest;
    }

    private Path writeSource(final String name, final String source) throws IOException {
        final var root = Files.createTempDirectory(Path.of("target"), "zeron-lints-source-")
                .toAbsolutePath()
                .normalize();
        temporaryDirectories.add(root);
        final var file = root.resolve(name);
        Files.writeString(file, source);
        return file;
    }
}
