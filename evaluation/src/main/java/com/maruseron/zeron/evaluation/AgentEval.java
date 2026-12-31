package com.maruseron.zeron.evaluation;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Repository-owned agent task evaluation harness for ZEP-0240.
 *
 * <p>This is intentionally outside the compiler CLI and has no compiler or agent SDK dependency.
 * Run it with JDK 25 source-file mode, for example:</p>
 *
 * {@code java evaluation/src/main/java/com/maruseron/zeron/evaluation/AgentEval.java --help}
 */
public final class AgentEval {
    static final String HARNESS_VERSION = "1";
    static final String RESULT_SCHEMA_VERSION = "1";
    static final String BASELINE_SCHEMA_VERSION = "1";
    static final String TRANSCRIPT_SCHEMA_VERSION = "1";
    static final long PROBE_TIMEOUT_MILLIS = 10_000L;
    static final int OUTPUT_LIMIT = 200_000;
    static final List<String> EXCLUDED_COPY_DIRECTORIES =
            List.of(".git", ".hg", ".svn", "dist", "target", "build", ".gradle");
    static final Set<String> OUTCOMES =
            Set.of("passed", "failed", "timeout", "missing_capability", "client_error", "harness_error");

    private AgentEval() {}

    public static void main(final String[] args) {
        try {
            final int status = dispatch(args);
            if (status != 0) System.exit(status);
        } catch (final UsageException exception) {
            System.err.println("error: " + exception.getMessage());
            System.exit(2);
        } catch (final Exception exception) {
            System.err.println("error: " + message(exception));
            System.exit(1);
        }
    }

    static String message(final Throwable throwable) {
        final var text = throwable.getMessage();
        return text == null || text.isBlank() ? throwable.getClass().getSimpleName() : text;
    }

    static int dispatch(final String[] args) throws Exception {
        if (args.length == 0 || args[0].equals("--help") || args[0].equals("-h") || args[0].equals("help")) {
            System.out.print(usage());
            return 0;
        }
        return switch (args[0]) {
            case "run" -> runCommand(args);
            case "baseline" -> baselineCommand(args);
            case "compare" -> compareCommand(args);
            default -> throw new UsageException("Unknown command '" + args[0] + "'. " + usageOneLine());
        };
    }

    static String usageOneLine() {
        return "Usage: AgentEval <run|baseline|compare> [options]";
    }

    static String usage() {
        return """
                Zeron agent task evaluation harness (ZEP-0240)

                Usage:
                  java evaluation/src/main/java/com/maruseron/zeron/evaluation/AgentEval.java run \\
                    --zeron <toolchain-path> [--suite <evaluation-dir>] \\
                    (--stub-agent <pass|broken|tamper> | --agent <executable> [--agent-arg <arg>]... \\
                     | --transcript <file>) \\
                    [--task <id>]... [--variant <id>] [--trials <n>] [--result <file>] \\
                    [--artifacts <dir>] [--client-report <file>] [--cohort <id>] \\
                    [--client-id <id>] [--client-version <version>] [--model-id <id>] \\
                    [--model-settings <text>] [--tokens-input <n>] [--tokens-output <n>] \\
                    [--tokens-total <n>] [--client-invocations <n>]

                  java evaluation/.../AgentEval.java baseline --result <result.json> \\
                    --output <baseline.json> --reproduction-command <text>

                  java evaluation/.../AgentEval.java compare --baseline <baseline.json> \\
                    --result <result.json> [--output <comparison.json>]

                The harness is repository evaluation tooling, not a shipped zeron command. It copies
                each fixture to a fresh workspace, runs an external agent command, a built-in
                deterministic stub agent, or a normalized transcript, observes toolchain commands
                through a PATH shim, performs harness-owned checks in a separate grading copy, and
                prints one version-1 JSON result document to standard output.

                Isolation is a clean filesystem copy only. It is not a security or network sandbox.
                Do not run untrusted agent commands under this harness.
                """;
    }

    // ---------------------------------------------------------------------------------------------
    // CLI parsing
    // ---------------------------------------------------------------------------------------------

    static final class UsageException extends RuntimeException {
        UsageException(final String message) {
            super(message);
        }
    }

    record ParsedOptions(Map<String, String> single, Map<String, List<String>> multi, Set<String> flags) {
        String value(final String name) {
            return single.get(name);
        }

        List<String> values(final String name) {
            return multi.getOrDefault(name, List.of());
        }

        boolean flag(final String name) {
            return flags.contains(name);
        }
    }

    static ParsedOptions parseOptions(
            final String[] args,
            final int start,
            final Set<String> valueOptions,
            final Set<String> multiOptions,
            final Set<String> flagOptions) {
        final var single = new LinkedHashMap<String, String>();
        final var multi = new LinkedHashMap<String, List<String>>();
        final var flags = new LinkedHashSet<String>();
        for (var index = start; index < args.length; index++) {
            final var argument = args[index];
            if (!argument.startsWith("--")) {
                throw new UsageException("Unexpected argument: " + argument);
            }
            if (flagOptions.contains(argument)) {
                if (!flags.add(argument)) {
                    throw new UsageException("Option '" + argument + "' may only be specified once.");
                }
                continue;
            }
            if (valueOptions.contains(argument)) {
                if (index + 1 >= args.length) {
                    throw new UsageException("Option '" + argument + "' requires a value.");
                }
                final var value = args[++index];
                if (single.containsKey(argument)) {
                    throw new UsageException("Option '" + argument + "' may only be specified once.");
                }
                single.put(argument, value);
                continue;
            }
            if (multiOptions.contains(argument)) {
                if (index + 1 >= args.length) {
                    throw new UsageException("Option '" + argument + "' requires a value.");
                }
                multi.computeIfAbsent(argument, ignored -> new ArrayList<>()).add(args[++index]);
                continue;
            }
            throw new UsageException("Unknown option: " + argument);
        }
        return new ParsedOptions(single, multi, flags);
    }

    record RunConfig(
            Path suite,
            Path toolchain,
            String agentMode,
            String stubMode,
            Path agent,
            List<String> agentArgs,
            Path transcript,
            List<String> tasks,
            String variant,
            int trials,
            Path resultPath,
            Path artifactsBase,
            String cohortOverride,
            String clientId,
            String clientVersion,
            String modelId,
            String modelSettings,
            Path clientReport,
            Long tokenInput,
            Long tokenOutput,
            Long tokenTotal,
            Long clientInvocations) {}

    static int runCommand(final String[] args) throws Exception {
        final var options = parseOptions(
                args,
                1,
                Set.of(
                        "--zeron",
                        "--suite",
                        "--stub-agent",
                        "--agent",
                        "--transcript",
                        "--variant",
                        "--trials",
                        "--result",
                        "--artifacts",
                        "--cohort",
                        "--client-id",
                        "--client-version",
                        "--model-id",
                        "--model-settings",
                        "--client-report",
                        "--tokens-input",
                        "--tokens-output",
                        "--tokens-total",
                        "--client-invocations"),
                Set.of("--agent-arg", "--task"),
                Set.of());
        final var zeron = options.value("--zeron");
        if (zeron == null) throw new UsageException("run requires --zeron <toolchain-path>.");
        final var modes = new ArrayList<String>();
        if (options.value("--stub-agent") != null) modes.add("--stub-agent");
        if (options.value("--agent") != null) modes.add("--agent");
        if (options.value("--transcript") != null) modes.add("--transcript");
        if (modes.size() != 1) {
            throw new UsageException("run requires exactly one of --stub-agent, --agent, or --transcript.");
        }
        final var agentArgs = options.values("--agent-arg");
        if (!agentArgs.isEmpty() && options.value("--agent") == null) {
            throw new UsageException("--agent-arg can only be used with --agent.");
        }
        final var stubMode = options.value("--stub-agent");
        if (stubMode != null && !Set.of("pass", "broken", "tamper").contains(stubMode)) {
            throw new UsageException("--stub-agent must be pass, broken, or tamper.");
        }
        final var trials = parsePositiveInt(options.value("--trials"), "--trials", 1);
        final var suiteRoot = locateSuite(options.value("--suite"));
        final var toolchain = resolveExecutable(zeron, "--zeron");
        final var transcript = options.value("--transcript") == null
                ? null
                : existingFile(options.value("--transcript"), "--transcript");
        final var agent =
                options.value("--agent") == null ? null : resolveExecutable(options.value("--agent"), "--agent");
        final var resultPath = options.value("--result") == null
                ? null
                : Path.of(options.value("--result")).toAbsolutePath().normalize();
        final var artifactsBase = options.value("--artifacts") == null
                ? null
                : Path.of(options.value("--artifacts")).toAbsolutePath().normalize();
        final var clientReport = options.value("--client-report") == null
                ? null
                : existingFile(options.value("--client-report"), "--client-report");
        final var config = new RunConfig(
                suiteRoot,
                toolchain,
                options.value("--stub-agent") != null
                        ? "stub_agent"
                        : options.value("--agent") != null ? "external_agent" : "transcript",
                stubMode,
                agent,
                List.copyOf(agentArgs),
                transcript,
                options.values("--task"),
                options.value("--variant"),
                trials,
                resultPath,
                artifactsBase,
                options.value("--cohort"),
                options.value("--client-id"),
                options.value("--client-version"),
                options.value("--model-id"),
                options.value("--model-settings"),
                clientReport,
                parseOptionalLong(options.value("--tokens-input"), "--tokens-input"),
                parseOptionalLong(options.value("--tokens-output"), "--tokens-output"),
                parseOptionalLong(options.value("--tokens-total"), "--tokens-total"),
                parseOptionalLong(options.value("--client-invocations"), "--client-invocations"));
        final var result = executeRun(config);
        final var json = Json.write(result) + "\n";
        if (config.resultPath() != null) writeAtomically(config.resultPath(), json);
        System.out.print(json);
        return 0;
    }

    static Path existingFile(final String value, final String option) {
        final var path = Path.of(value).toAbsolutePath().normalize();
        if (!Files.isRegularFile(path)) {
            throw new UsageException("Option '" + option + "' file does not exist: " + value);
        }
        return path;
    }

    static Path resolveExecutable(final String value, final String option) throws IOException {
        final var direct = Path.of(value);
        if (Files.isRegularFile(direct)) {
            return direct.toAbsolutePath().normalize().toRealPath();
        }
        final var containsSeparator = value.indexOf('/') >= 0 || value.indexOf('\\') >= 0;
        if (!containsSeparator) {
            final var hostPath = hostEnv("PATH");
            if (hostPath != null) {
                for (final var entry : hostPath.split(Pattern.quote(java.io.File.pathSeparator))) {
                    if (entry.isBlank()) continue;
                    final var base = Path.of(entry);
                    final var candidates = isWindows()
                            ? List.of(value, value + ".exe", value + ".cmd", value + ".bat")
                            : List.of(value);
                    for (final var candidate : candidates) {
                        final var path = base.resolve(candidate);
                        if (Files.isRegularFile(path)) {
                            return path.toAbsolutePath().normalize().toRealPath();
                        }
                    }
                }
            }
        }
        throw new UsageException("Option '" + option + "' executable was not found: " + value);
    }

    static int parsePositiveInt(final String value, final String option, final int fallback) {
        if (value == null) return fallback;
        try {
            final int parsed = Integer.parseInt(value);
            if (parsed < 1) throw new NumberFormatException();
            return parsed;
        } catch (final NumberFormatException exception) {
            throw new UsageException("Option '" + option + "' must be a positive integer.");
        }
    }

    static Long parseOptionalLong(final String value, final String option) {
        if (value == null) return null;
        try {
            final long parsed = Long.parseLong(value);
            if (parsed < 0) throw new NumberFormatException();
            return parsed;
        } catch (final NumberFormatException exception) {
            throw new UsageException("Option '" + option + "' must be a non-negative integer.");
        }
    }

    static Path locateSuite(final String optionValue) {
        if (optionValue != null) {
            final var root = Path.of(optionValue).toAbsolutePath().normalize();
            if (!Files.isDirectory(root)) {
                throw new UsageException("Evaluation suite directory does not exist: " + optionValue);
            }
            return root;
        }
        final var cwd = Path.of("").toAbsolutePath().normalize();
        final var local = cwd.resolve("evaluation");
        if (Files.isRegularFile(local.resolve("taskset.json"))) return local;
        final var source = System.getProperty("jdk.launcher.sourcefile");
        if (source != null && !source.isBlank()) {
            var directory = Path.of(source).toAbsolutePath().normalize().getParent();
            while (directory != null) {
                if (Files.isRegularFile(directory.resolve("taskset.json"))
                        && Files.isDirectory(directory.resolve("tasks"))) {
                    return directory;
                }
                directory = directory.getParent();
            }
        }
        throw new UsageException("Could not find evaluation suite; pass --suite <evaluation-dir>.");
    }

    static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    // ---------------------------------------------------------------------------------------------
    // Suite and task manifests
    // ---------------------------------------------------------------------------------------------

    record Timeouts(long runnerSeconds, long checkSeconds) {}

    record CommandSpec(String command, List<String> observe) {}

    record InjectSpec(String from, String to) {}

    record CheckSpec(
            String id,
            String kind,
            String path,
            List<String> paths,
            String text,
            List<String> required,
            Map<String, Object> equals,
            Map<String, Object> startsWith,
            Map<String, Object> contains,
            List<String> argv,
            List<InjectSpec> inject,
            int expectExit,
            List<String> expectStdoutContains,
            List<String> expectStderrContains,
            Long timeoutSeconds) {}

    record VariantSpec(
            String id,
            String description,
            List<String> requires,
            Path prompt,
            List<CheckSpec> checks,
            List<String> requiredObserved) {}

    record TaskSpec(
            String id,
            int version,
            String title,
            Path taskDir,
            Path prompt,
            Path fixtureDir,
            String answerFile,
            List<String> capabilities,
            List<String> allowedEnvironment,
            String pathMode,
            CommandSpec toolchain,
            Timeouts timeouts,
            List<CheckSpec> checks,
            List<String> requiredObserved,
            List<VariantSpec> variants,
            String hash) {}

    record Suite(
            Path root, int taskSetVersion, String taskSetHash, List<String> taskOrder, Map<String, TaskSpec> tasks) {}

    record SelectedVariant(
            String id, List<String> requires, Path prompt, List<CheckSpec> checks, List<String> requiredObserved) {}

    static Suite loadSuite(final Path root) throws IOException {
        final var tasksetFile = root.resolve("taskset.json");
        if (!Files.isRegularFile(tasksetFile)) {
            throw new UsageException("Evaluation suite is missing taskset.json: " + root);
        }
        final var taskset =
                Json.object(Json.parse(Files.readString(tasksetFile, StandardCharsets.UTF_8)), "taskset.json");
        final var schema = intValue(taskset.get("schemaVersion"), "taskset.json schemaVersion");
        if (schema != 1) throw new UsageException("Unsupported taskset schemaVersion: " + schema);
        final var taskSetVersion = intValue(taskset.get("taskSetVersion"), "taskset.json taskSetVersion");
        final var taskOrder = stringList(taskset.get("tasks"), "taskset.json tasks");
        if (taskOrder.isEmpty()) throw new UsageException("taskset.json must list at least one task.");
        final var tasks = new LinkedHashMap<String, TaskSpec>();
        final var hashes = new ArrayList<String>();
        for (final var id : taskOrder) {
            if (tasks.containsKey(id)) throw new UsageException("Duplicate task id in taskset: " + id);
            final var taskDir = root.resolve("tasks").resolve(id).normalize();
            if (!taskDir.startsWith(root)) throw new UsageException("Unsafe task id: " + id);
            final var task = loadTask(root, root.resolve("tasks").resolve(id), id);
            tasks.put(id, task);
            hashes.add(id + ":" + task.hash());
        }
        final var digest = sha256();
        update(digest, "taskset.json\n");
        update(digest, normalizedLineEndings(Files.readAllBytes(tasksetFile)));
        for (final var taskHash : hashes) {
            update(digest, "\n" + taskHash);
        }
        final var taskSetHash = hex(digest.digest());
        return new Suite(root, taskSetVersion, taskSetHash, List.copyOf(taskOrder), tasks);
    }

    static TaskSpec loadTask(final Path suiteRoot, final Path taskDir, final String expectedId) throws IOException {
        final var manifestFile = taskDir.resolve("task.json");
        if (!Files.isRegularFile(manifestFile)) {
            throw new UsageException("Task manifest is missing: " + manifestFile);
        }
        final var manifest =
                Json.object(Json.parse(Files.readString(manifestFile, StandardCharsets.UTF_8)), "task " + expectedId);
        final var schema = intValue(manifest.get("schemaVersion"), "task " + expectedId + " schemaVersion");
        if (schema != 1) throw new UsageException("Unsupported task manifest schemaVersion: " + schema);
        final var id = requiredString(manifest, "id", "task " + expectedId);
        if (!id.equals(expectedId)) {
            throw new UsageException("Task id '" + id + "' does not match task directory '" + expectedId + "'.");
        }
        final var version = intValue(manifest.get("version"), "task " + id + " version");
        if (version < 1) throw new UsageException("Task version must be positive: " + id);
        final var title = requiredString(manifest, "title", "task " + id);
        final var prompt = taskRelativeFile(taskDir, requiredString(manifest, "prompt", "task " + id), "prompt", id);
        final var fixtureDir =
                taskRelativeDir(taskDir, requiredString(manifest, "fixture", "task " + id), "fixture", id);
        final var answerFile = manifest.containsKey("answerFile")
                ? requiredString(manifest, "answerFile", "task " + id)
                : "answer.json";
        validateRelativeString(answerFile, "answerFile of task " + id);
        final var capabilities = stringList(manifest.get("capabilities"), "task " + id + " capabilities");
        final var allowedEnvironment =
                stringList(manifest.get("allowedEnvironment"), "task " + id + " allowedEnvironment");
        String pathMode = "inherited";
        if (manifest.containsKey("environment")) {
            final var environment = Json.object(manifest.get("environment"), "task " + id + " environment");
            pathMode = requiredString(environment, "path", "task " + id + " environment");
        }
        if (!Set.of("inherited", "toolchain-only").contains(pathMode)) {
            throw new UsageException("Task environment.path must be inherited or toolchain-only: " + id);
        }
        final var toolchainMap = Json.object(manifest.get("toolchain"), "task " + id + " toolchain");
        final var toolchain = new CommandSpec(
                requiredString(toolchainMap, "command", "task " + id + " toolchain"),
                stringList(toolchainMap.get("observe"), "task " + id + " toolchain.observe"));
        if (toolchain.command().isBlank()) throw new UsageException("Task toolchain.command is empty: " + id);
        final var timeoutsMap = Json.object(manifest.get("timeouts"), "task " + id + " timeouts");
        final long runnerSeconds =
                positiveLong(timeoutsMap.get("runnerSeconds"), "task " + id + " timeouts.runnerSeconds");
        final long checkSeconds =
                positiveLong(timeoutsMap.get("checkSeconds"), "task " + id + " timeouts.checkSeconds");
        final var checks = parseChecks(manifest.get("checks"), taskDir, "task " + id);
        if (checks.isEmpty()) throw new UsageException("Task must declare at least one check: " + id);
        final var requiredObserved =
                optionalStringList(manifest.get("requiredObserved"), "task " + id + " requiredObserved");
        final var variants = new ArrayList<VariantSpec>();
        if (manifest.containsKey("variants")) {
            final var variantValues = Json.array(manifest.get("variants"), "task " + id + " variants");
            final var ids = new LinkedHashSet<String>();
            for (final var value : variantValues) {
                final var variantMap = Json.object(value, "task " + id + " variant");
                final var variantId = requiredString(variantMap, "id", "task " + id + " variant");
                if (variantId.equals("base") || !ids.add(variantId)) {
                    throw new UsageException("Duplicate or reserved variant id '" + variantId + "' in task " + id);
                }
                final var description = variantMap.containsKey("description")
                        ? requiredString(variantMap, "description", "task " + id + " variant " + variantId)
                        : "";
                final var requires =
                        stringList(variantMap.get("requires"), "task " + id + " variant " + variantId + " requires");
                final var variantPrompt = variantMap.containsKey("prompt")
                        ? taskRelativeFile(
                                taskDir,
                                requiredString(variantMap, "prompt", "task " + id + " variant " + variantId),
                                "variant prompt",
                                id)
                        : prompt;
                final var variantChecks = variantMap.containsKey("checks")
                        ? parseChecks(variantMap.get("checks"), taskDir, "task " + id + " variant " + variantId)
                        : checks;
                if (variantChecks.isEmpty()) {
                    throw new UsageException("Task variant must declare at least one check: " + id + "/" + variantId);
                }
                final var variantRequiredObserved = variantMap.containsKey("requiredObserved")
                        ? optionalStringList(
                                variantMap.get("requiredObserved"),
                                "task " + id + " variant " + variantId + " requiredObserved")
                        : requiredObserved;
                variants.add(new VariantSpec(
                        variantId, description, requires, variantPrompt, variantChecks, variantRequiredObserved));
            }
        }
        final var hash = hashTaskDirectory(taskDir);
        return new TaskSpec(
                id,
                version,
                title,
                taskDir,
                prompt,
                fixtureDir,
                answerFile,
                capabilities,
                allowedEnvironment,
                pathMode,
                toolchain,
                new Timeouts(runnerSeconds, checkSeconds),
                checks,
                requiredObserved,
                List.copyOf(variants),
                hash);
    }

    static Path taskRelativeFile(final Path taskDir, final String relative, final String what, final String taskId) {
        validateRelativeString(relative, what + " of task " + taskId);
        final var path = taskDir.resolve(relative).normalize();
        if (!path.startsWith(taskDir.normalize()) || !Files.isRegularFile(path)) {
            throw new UsageException("Task " + taskId + " " + what + " file does not exist: " + relative);
        }
        return path;
    }

    static Path taskRelativeDir(final Path taskDir, final String relative, final String what, final String taskId) {
        validateRelativeString(relative, what + " of task " + taskId);
        final var path = taskDir.resolve(relative).normalize();
        if (!path.startsWith(taskDir.normalize()) || !Files.isDirectory(path)) {
            throw new UsageException("Task " + taskId + " " + what + " directory does not exist: " + relative);
        }
        return path;
    }

    static void validateRelativeString(final String value, final String what) {
        if (value == null || value.isBlank()) {
            throw new UsageException(what + " must be a non-empty relative path.");
        }
        final var path = Path.of(value);
        if (path.isAbsolute()) throw new UsageException(what + " must be relative: " + value);
        final var normalized = path.normalize();
        if (normalized.toString().equals("..")
                || normalized.startsWith("..")
                || value.replace('\\', '/').startsWith("../")) {
            throw new UsageException(what + " must not escape its base directory: " + value);
        }
    }

    static List<CheckSpec> parseChecks(final Object value, final Path taskDir, final String context) {
        final var list = Json.array(value, context + " checks");
        final var checks = new ArrayList<CheckSpec>();
        final var ids = new LinkedHashSet<String>();
        for (final var element : list) {
            final var map = Json.object(element, context + " check");
            final var id = requiredString(map, "id", context + " check");
            if (!ids.add(id)) throw new UsageException("Duplicate check id '" + id + "' in " + context);
            final var kind = requiredString(map, "kind", context + " check " + id);
            if (!Set.of("fileContains", "fileExists", "json", "command").contains(kind)) {
                throw new UsageException("Unsupported check kind '" + kind + "' in " + context + " check " + id);
            }
            String path = null;
            List<String> paths = List.of();
            String text = null;
            List<String> required = List.of();
            Map<String, Object> equals = Map.of();
            Map<String, Object> startsWith = Map.of();
            Map<String, Object> contains = Map.of();
            List<String> argv = List.of();
            List<InjectSpec> inject = List.of();
            int expectExit = 0;
            List<String> expectStdoutContains = List.of();
            List<String> expectStderrContains = List.of();
            Long timeoutSeconds = null;
            switch (kind) {
                case "fileContains" -> {
                    path = requiredString(map, "path", context + " check " + id);
                    validateRelativeString(path, "check path");
                    text = requiredString(map, "text", context + " check " + id);
                }
                case "fileExists" -> {
                    if (map.containsKey("paths")) {
                        paths = stringList(map.get("paths"), context + " check " + id + " paths");
                    } else {
                        paths = List.of(requiredString(map, "path", context + " check " + id));
                    }
                    if (paths.isEmpty()) throw new UsageException("fileExists check requires paths: " + id);
                    for (final var entry : paths) validateRelativeString(entry, "check path");
                }
                case "json" -> {
                    path = requiredString(map, "path", context + " check " + id);
                    validateRelativeString(path, "check path");
                    required = map.containsKey("required")
                            ? stringList(map.get("required"), context + " check " + id + " required")
                            : List.of();
                    equals = optionalMap(map.get("equals"), context + " check " + id + " equals");
                    startsWith = optionalMap(map.get("startsWith"), context + " check " + id + " startsWith");
                    contains = optionalMap(map.get("contains"), context + " check " + id + " contains");
                }
                case "command" -> {
                    argv = stringList(map.get("argv"), context + " check " + id + " argv");
                    if (argv.isEmpty()) throw new UsageException("command check requires argv: " + id);
                    if (map.containsKey("inject")) {
                        final var injectValues = Json.array(map.get("inject"), context + " check " + id + " inject");
                        final var injectList = new ArrayList<InjectSpec>();
                        for (final var injectValue : injectValues) {
                            final var injectMap = Json.object(injectValue, context + " check " + id + " inject");
                            final var from =
                                    requiredString(injectMap, "from", context + " check " + id + " inject.from");
                            final var to = requiredString(injectMap, "to", context + " check " + id + " inject.to");
                            validateRelativeString(from, "trusted source path");
                            validateRelativeString(to, "trusted destination path");
                            final var source = taskDir.resolve(from).normalize();
                            if (!source.startsWith(taskDir.normalize()) || !Files.isRegularFile(source)) {
                                throw new UsageException(
                                        "Trusted check asset is missing for task check '" + id + "': " + from);
                            }
                            injectList.add(new InjectSpec(from, to));
                        }
                        inject = List.copyOf(injectList);
                    }
                    if (map.containsKey("expectExit")) {
                        expectExit = intValue(map.get("expectExit"), context + " check " + id + " expectExit");
                    }
                    expectStdoutContains = map.containsKey("expectStdoutContains")
                            ? stringList(
                                    map.get("expectStdoutContains"), context + " check " + id + " expectStdoutContains")
                            : List.of();
                    expectStderrContains = map.containsKey("expectStderrContains")
                            ? stringList(
                                    map.get("expectStderrContains"), context + " check " + id + " expectStderrContains")
                            : List.of();
                    if (map.containsKey("timeoutSeconds")) {
                        timeoutSeconds =
                                positiveLong(map.get("timeoutSeconds"), context + " check " + id + " timeoutSeconds");
                    }
                }
                default -> {}
            }
            checks.add(new CheckSpec(
                    id,
                    kind,
                    path,
                    paths,
                    text,
                    required,
                    equals,
                    startsWith,
                    contains,
                    argv,
                    inject,
                    expectExit,
                    expectStdoutContains,
                    expectStderrContains,
                    timeoutSeconds));
        }
        return List.copyOf(checks);
    }

    static Map<String, Object> optionalMap(final Object value, final String context) {
        if (value == null) return Map.of();
        final var result = new LinkedHashMap<String, Object>();
        for (final var entry : Json.object(value, context).entrySet()) {
            result.put(entry.getKey(), entry.getValue());
        }
        return result;
    }

    static String requiredString(final Map<String, Object> map, final String key, final String context) {
        final var value = map.get(key);
        if (!(value instanceof String string) || string.isBlank()) {
            throw new UsageException(context + " requires string field '" + key + "'.");
        }
        return string;
    }

    static List<String> stringList(final Object value, final String context) {
        final var list = Json.array(value, context);
        final var result = new ArrayList<String>();
        for (final var element : list) {
            if (!(element instanceof String string)) {
                throw new UsageException(context + " must contain only strings.");
            }
            result.add(string);
        }
        return List.copyOf(result);
    }

    static List<String> optionalStringList(final Object value, final String context) {
        if (value == null) return List.of();
        return stringList(value, context);
    }

    static int intValue(final Object value, final String context) {
        if (value instanceof Long number && number >= Integer.MIN_VALUE && number <= Integer.MAX_VALUE) {
            return number.intValue();
        }
        throw new UsageException(context + " must be an integer.");
    }

    static long positiveLong(final Object value, final String context) {
        if (value instanceof Long number && number > 0) return number;
        throw new UsageException(context + " must be a positive integer.");
    }

    static String hashTaskDirectory(final Path taskDir) throws IOException {
        final var digest = sha256();
        final List<Path> files;
        try (var stream = Files.walk(taskDir)) {
            files = stream.filter(Files::isRegularFile)
                    .sorted(Comparator.comparing(path -> relativeSlash(taskDir, path)))
                    .toList();
        }
        for (final var file : files) {
            final var relative = relativeSlash(taskDir, file);
            update(digest, relative);
            update(digest, "\0");
            update(digest, normalizedLineEndings(Files.readAllBytes(file)));
            update(digest, "\0");
        }
        return hex(digest.digest());
    }

    static byte[] normalizedLineEndings(final byte[] bytes) {
        var crlf = false;
        for (var index = 0; index + 1 < bytes.length; index++) {
            if (bytes[index] == '\r' && bytes[index + 1] == '\n') {
                crlf = true;
                break;
            }
        }
        if (!crlf) return bytes;
        final var normalized = new byte[bytes.length];
        var length = 0;
        for (var index = 0; index < bytes.length; index++) {
            if (bytes[index] == '\r' && index + 1 < bytes.length && bytes[index + 1] == '\n') {
                continue;
            }
            normalized[length++] = bytes[index];
        }
        return Arrays.copyOf(normalized, length);
    }

    static String relativeSlash(final Path base, final Path path) {
        return base.relativize(path).toString().replace('\\', '/');
    }

    static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (final NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is required.", exception);
        }
    }

    static void update(final MessageDigest digest, final String text) {
        update(digest, text.getBytes(StandardCharsets.UTF_8));
    }

    static void update(final MessageDigest digest, final byte[] bytes) {
        digest.update(bytes);
    }

    static String hex(final byte[] bytes) {
        final var builder = new StringBuilder(bytes.length * 2);
        for (final var value : bytes) {
            builder.append(String.format("%02x", value & 0xff));
        }
        return builder.toString();
    }

    static List<SelectedVariant> selectableVariants(final TaskSpec task) {
        final var result = new ArrayList<SelectedVariant>();
        result.add(new SelectedVariant(
                "base", task.capabilities(), task.prompt(), task.checks(), task.requiredObserved()));
        for (final var variant : task.variants()) {
            result.add(new SelectedVariant(
                    variant.id(), variant.requires(), variant.prompt(), variant.checks(), variant.requiredObserved()));
        }
        return result;
    }

    record Selection(SelectedVariant variant, List<String> missingCapabilities) {}

    static Selection selectVariant(
            final TaskSpec task, final String requestedVariant, final Map<String, Probe> probes) {
        final var options = selectableVariants(task);
        if (requestedVariant != null) {
            final var selected = options.stream()
                    .filter(variant -> variant.id().equals(requestedVariant))
                    .findFirst()
                    .orElseThrow(() -> new UsageException(
                            "Unknown variant '" + requestedVariant + "' for task '" + task.id() + "'."));
            return new Selection(selected, missingFor(selected.requires(), probes));
        }
        for (final var variant : options) {
            final var missing = missingFor(variant.requires(), probes);
            if (missing.isEmpty()) return new Selection(variant, List.of());
        }
        final var base = options.getFirst();
        return new Selection(base, missingFor(base.requires(), probes));
    }

    static List<String> missingFor(final List<String> capabilities, final Map<String, Probe> probes) {
        final var missing = new ArrayList<String>();
        for (final var capability : capabilities) {
            final var probe = probes.get(capability);
            if (probe == null || !probe.available()) missing.add(capability);
        }
        return List.copyOf(missing);
    }

    // ---------------------------------------------------------------------------------------------
    // Capability probes, wrapper, shims
    // ---------------------------------------------------------------------------------------------

    record Probe(String name, boolean available, List<String> argv, Integer exitCode, String detail) {
        Map<String, Object> toJson() {
            return obj(
                    "name",
                    name,
                    "available",
                    available,
                    "probe",
                    obj("argv", argv, "exitCode", exitCode, "detail", detail));
        }
    }

    record ProcessResult(
            int exitCode,
            boolean timedOut,
            long durationMillis,
            String stdout,
            String stderr,
            Path stdoutPath,
            Path stderrPath) {}

    static Map<String, Probe> probeCapabilities(final Suite suite, final Path toolchain, final Path runRoot)
            throws IOException {
        final var names = new LinkedHashSet<String>();
        for (final var task : suite.tasks().values()) {
            names.addAll(task.capabilities());
            for (final var variant : task.variants()) names.addAll(variant.requires());
        }
        final var probes = new LinkedHashMap<String, Probe>();
        var index = 0;
        for (final var name : names) {
            final var declared = suite.tasks().values().stream()
                    .findFirst()
                    .map(task -> task.toolchain().command())
                    .orElse("zeron");
            final List<String> arguments = switch (name) {
                case "zeron-compiler" -> List.of("version");
                case "zeron-check" -> List.of("help", "check");
                case "zeron-dump-bytecode" -> List.of("help", "dump");
                case "zeron-query" -> List.of("help", "query");
                case "zeron-agent-surface" -> List.of("help", "agent");
                default -> null;
            };
            if (arguments == null) {
                probes.put(
                        name,
                        new Probe(
                                name, false, List.of(), null, "No probe is registered for capability '" + name + "'."));
                continue;
            }
            final var probeDir = runRoot.resolve("probes");
            Files.createDirectories(probeDir);
            final var probeIndex = index++;
            final var stdoutFile = probeDir.resolve("probe-" + probeIndex + ".out");
            final var stderrFile = probeDir.resolve("probe-" + probeIndex + ".err");
            final var command = prepareCommand(toolchain.toString(), arguments);
            final var result = runProcess(command, runRoot, null, PROBE_TIMEOUT_MILLIS, stdoutFile, stderrFile);
            final var output = result.stdout() + result.stderr();
            final var available = !result.timedOut()
                    && result.exitCode() == 0
                    && switch (name) {
                        case "zeron-compiler" -> !output.isBlank();
                        case "zeron-dump-bytecode" -> output.contains("dump bytecode");
                        default -> true;
                    };
            final var detail = result.timedOut()
                    ? "probe timed out"
                    : result.exitCode() == 0
                            ? (available ? "probe succeeded" : "probe output did not match")
                            : "probe exited with status " + result.exitCode();
            final var argv = new ArrayList<String>();
            argv.add(declared);
            argv.addAll(arguments);
            probes.put(name, new Probe(name, available, List.copyOf(argv), result.exitCode(), detail));
        }
        return probes;
    }

    static Path compileWrapper(final Path runRoot) throws IOException {
        Path source = null;
        final var launcherSource = System.getProperty("jdk.launcher.sourcefile");
        if (launcherSource != null && !launcherSource.isBlank()) {
            final var sibling =
                    Path.of(launcherSource).toAbsolutePath().normalize().resolveSibling("AgentEvalWrapper.java");
            if (Files.isRegularFile(sibling)) source = sibling;
        }
        if (source == null) {
            final var fallback = Path.of(
                            "evaluation/src/main/java/com/maruseron/zeron/evaluation/AgentEvalWrapper.java")
                    .toAbsolutePath()
                    .normalize();
            if (Files.isRegularFile(fallback)) source = fallback;
        }
        if (source == null) {
            throw new IllegalStateException("Cannot locate AgentEvalWrapper.java beside the harness.");
        }
        final var classes = runRoot.resolve("wrapper/classes");
        Files.createDirectories(classes);
        final var javac = Path.of(System.getProperty("java.home"), "bin", isWindows() ? "javac.exe" : "javac")
                .toString();
        final var result = runProcess(
                List.of(javac, "-d", classes.toString(), source.toString()),
                runRoot,
                null,
                60_000L,
                runRoot.resolve("wrapper/javac.out"),
                runRoot.resolve("wrapper/javac.err"));
        if (result.timedOut() || result.exitCode() != 0) {
            throw new IllegalStateException("Failed to compile AgentEvalWrapper: "
                    + result.stderr().trim() + result.stdout().trim());
        }
        return classes;
    }

    static Map<String, Path> createShims(final Suite suite, final Path runRoot, final Path wrapperClasses)
            throws IOException {
        final var shimDir = runRoot.resolve("shims");
        Files.createDirectories(shimDir);
        final var names = new LinkedHashSet<String>();
        for (final var task : suite.tasks().values()) names.add(task.toolchain().command());
        if (names.isEmpty()) names.add("zeron");
        final var java = Path.of(System.getProperty("java.home"), "bin", isWindows() ? "java.exe" : "java")
                .toString();
        final var shims = new LinkedHashMap<String, Path>();
        for (final var name : names) {
            final var posix = shimDir.resolve(name);
            final var posixText = "#!/bin/sh\nexec " + shellQuote(java) + " -cp "
                    + shellQuote(wrapperClasses.toString())
                    + " com.maruseron.zeron.evaluation.AgentEvalWrapper "
                    + "\"$ZERON_EVAL_WRAPPER_LOG\" \"$ZERON_EVAL_TOOLCHAIN\" "
                    + shellQuote(name) + " \"$@\"\n";
            Files.writeString(posix, posixText, StandardCharsets.UTF_8);
            try {
                Files.setPosixFilePermissions(
                        posix,
                        Set.of(
                                PosixFilePermission.OWNER_READ,
                                PosixFilePermission.OWNER_WRITE,
                                PosixFilePermission.OWNER_EXECUTE,
                                PosixFilePermission.GROUP_READ,
                                PosixFilePermission.GROUP_EXECUTE,
                                PosixFilePermission.OTHERS_READ,
                                PosixFilePermission.OTHERS_EXECUTE));
            } catch (final UnsupportedOperationException ignored) {
                // Windows filesystems do not use POSIX permissions.
            }
            final var batch = shimDir.resolve(name + ".cmd");
            final var batchText = "@echo off\r\n"
                    + "\"" + java + "\" -cp \"" + wrapperClasses + "\" "
                    + "com.maruseron.zeron.evaluation.AgentEvalWrapper "
                    + "\"%ZERON_EVAL_WRAPPER_LOG%\" \"%ZERON_EVAL_TOOLCHAIN%\" "
                    + "\"" + name + "\" %*\r\n"
                    + "exit /b %ERRORLEVEL%\r\n";
            Files.writeString(batch, batchText, StandardCharsets.UTF_8);
            shims.put(name, isWindows() ? batch : posix);
        }
        return shims;
    }

    static String shellQuote(final String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    static Path shimPath(final Path shimDir, final String name) {
        return isWindows() ? shimDir.resolve(name + ".cmd") : shimDir.resolve(name);
    }

    static String hostEnv(final String name) {
        final var direct = System.getenv(name);
        if (direct != null) return direct;
        if (isWindows()) {
            for (final var entry : System.getenv().entrySet()) {
                if (entry.getKey().equalsIgnoreCase(name)) return entry.getValue();
            }
        }
        return null;
    }

    static Map<String, String> trialEnvironment(
            final TaskSpec task,
            final VariantSpec selected,
            final Path toolchain,
            final Path shimDir,
            final Path trialDir,
            final Path workspace,
            final Path promptFile,
            final Path wrapperLog,
            final Path clientReport,
            final int trialIndex) {
        final var env = new LinkedHashMap<String, String>();
        final var always = List.of(
                "SystemRoot",
                "windir",
                "ComSpec",
                "PATHEXT",
                "HOME",
                "USERPROFILE",
                "TEMP",
                "TMP",
                "TMPDIR",
                "JAVA_HOME");
        for (final var name : always) {
            final var value = hostEnv(name);
            if (value != null) env.put(name, value);
        }
        for (final var name : task.allowedEnvironment()) {
            if (env.containsKey(name)) continue;
            final var value = hostEnv(name);
            if (value != null) env.put(name, value);
        }
        final var javaBin = Path.of(System.getProperty("java.home"), "bin").toString();
        final var hostPath = hostEnv("PATH");
        final var path = task.pathMode().equals("toolchain-only")
                ? shimDir + java.io.File.pathSeparator + javaBin
                : shimDir
                        + java.io.File.pathSeparator
                        + (hostPath == null ? javaBin : hostPath + java.io.File.pathSeparator + javaBin);
        env.put("PATH", path);
        env.put("ZERON_EVAL_PROMPT_FILE", promptFile.toString());
        env.put("ZERON_EVAL_PROMPT", readString(promptFile));
        env.put("ZERON_EVAL_TASK_ID", task.id());
        env.put("ZERON_EVAL_TASK_VERSION", Integer.toString(task.version()));
        env.put("ZERON_EVAL_VARIANT_ID", selected.id());
        env.put("ZERON_EVAL_WORKSPACE", workspace.toString());
        env.put("ZERON_EVAL_ANSWER_FILE", workspace.resolve(task.answerFile()).toString());
        env.put("ZERON_EVAL_CLIENT_REPORT", clientReport.toString());
        env.put("ZERON_EVAL_WRAPPER_LOG", wrapperLog.toString());
        env.put("ZERON_EVAL_TOOLCHAIN", toolchain.toString());
        env.put("ZERON_EVAL_SHIM_DIR", shimDir.toString());
        env.put("ZERON_EVAL_TRIAL_INDEX", Integer.toString(trialIndex));
        env.put("ZERON_EVAL_HARNESS_VERSION", HARNESS_VERSION);
        return env;
    }

    static String readString(final Path path) {
        try {
            return Files.readString(path, StandardCharsets.UTF_8);
        } catch (final IOException exception) {
            throw new IllegalStateException("Cannot read " + path + ": " + message(exception), exception);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Process execution
    // ---------------------------------------------------------------------------------------------

    static List<String> prepareCommand(final String executable, final List<String> arguments) {
        if (isWindows()
                && (executable.toLowerCase(Locale.ROOT).endsWith(".cmd")
                        || executable.toLowerCase(Locale.ROOT).endsWith(".bat"))) {
            final var line = new StringBuilder();
            line.append('"').append(executable).append('"');
            for (final var argument : arguments) line.append(' ').append(windowsQuote(argument));
            return List.of(System.getenv().getOrDefault("ComSpec", "cmd.exe"), "/d", "/s", "/c", "\"" + line + "\"");
        }
        final var command = new ArrayList<String>();
        command.add(executable);
        command.addAll(arguments);
        return command;
    }

    static String windowsQuote(final String argument) {
        if (argument.isEmpty()) return "\"\"";
        if (argument.indexOf(' ') < 0
                && argument.indexOf('\t') < 0
                && argument.indexOf('"') < 0
                && argument.indexOf('&') < 0
                && argument.indexOf('|') < 0
                && argument.indexOf('<') < 0
                && argument.indexOf('>') < 0
                && argument.indexOf('^') < 0) {
            return argument;
        }
        return "\"" + argument.replace("\"", "\\\"") + "\"";
    }

    static ProcessResult runProcess(
            final List<String> command,
            final Path cwd,
            final Map<String, String> environment,
            final long timeoutMillis,
            final Path stdoutFile,
            final Path stderrFile)
            throws IOException {
        final var parent = stdoutFile.toAbsolutePath().normalize().getParent();
        if (parent != null) Files.createDirectories(parent);
        final var errParent = stderrFile.toAbsolutePath().normalize().getParent();
        if (errParent != null) Files.createDirectories(errParent);
        final var builder = new ProcessBuilder(command);
        if (cwd != null) builder.directory(cwd.toFile());
        if (environment != null) {
            builder.environment().clear();
            builder.environment().putAll(environment);
        }
        builder.redirectOutput(stdoutFile.toFile());
        builder.redirectError(stderrFile.toFile());
        final long started = System.nanoTime();
        final var process = builder.start();
        boolean finished;
        try {
            finished = process.waitFor(timeoutMillis, TimeUnit.MILLISECONDS);
        } catch (final InterruptedException exception) {
            Thread.currentThread().interrupt();
            killTree(process);
            finished = false;
        }
        if (!finished) killTree(process);
        try {
            if (process.isAlive()) process.waitFor(2, TimeUnit.SECONDS);
        } catch (final InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
        final long duration = Math.max(0L, (System.nanoTime() - started) / 1_000_000L);
        final int exitCode = process.isAlive() ? -1 : finished ? process.exitValue() : 124;
        return new ProcessResult(
                exitCode, !finished, duration, readCapped(stdoutFile), readCapped(stderrFile), stdoutFile, stderrFile);
    }

    static String readCapped(final Path file) {
        try {
            if (!Files.isRegularFile(file)) return "";
            final var text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
            if (text.length() <= OUTPUT_LIMIT) return text;
            return text.substring(0, OUTPUT_LIMIT) + "\n...[truncated]";
        } catch (final IOException exception) {
            return "";
        }
    }

    static void killTree(final Process process) {
        final var handle = process.toHandle();
        final var descendants = handle.descendants().toList();
        if (isWindows()) {
            try {
                final var taskkill = new ProcessBuilder("taskkill", "/PID", Long.toString(process.pid()), "/T", "/F");
                taskkill.redirectOutput(ProcessBuilder.Redirect.DISCARD);
                taskkill.redirectError(ProcessBuilder.Redirect.DISCARD);
                final var killer = taskkill.start();
                killer.waitFor(2, TimeUnit.SECONDS);
            } catch (final Exception ignored) {
                // Fall through to ProcessHandle termination.
            }
        }
        for (final var descendant : descendants) descendant.destroy();
        handle.destroy();
        try {
            process.waitFor(500, TimeUnit.MILLISECONDS);
        } catch (final InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
        for (final var descendant : descendants) {
            if (descendant.isAlive()) descendant.destroyForcibly();
        }
        if (handle.isAlive()) handle.destroyForcibly();
        try {
            process.waitFor(2, TimeUnit.SECONDS);
        } catch (final InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Run orchestration
    // ---------------------------------------------------------------------------------------------

    static Map<String, Object> executeRun(final RunConfig config) throws Exception {
        final var suite = loadSuite(config.suite());
        final var taskOrder = new ArrayList<String>();
        if (config.tasks().isEmpty()) {
            taskOrder.addAll(suite.taskOrder());
        } else {
            for (final var id : config.tasks()) {
                if (!suite.tasks().containsKey(id)) {
                    throw new UsageException("Unknown task id: " + id);
                }
                if (!taskOrder.contains(id)) taskOrder.add(id);
            }
        }
        if (config.variant() != null && taskOrder.size() != 1) {
            throw new UsageException("--variant requires exactly one selected task.");
        }
        if (config.agentMode().equals("transcript") && taskOrder.size() != 1) {
            throw new UsageException("--transcript requires --task with exactly one task.");
        }
        if (config.artifactsBase() != null) Files.createDirectories(config.artifactsBase());
        final var runRoot = config.artifactsBase() == null
                ? Files.createTempDirectory("zeron-agent-eval-")
                : Files.createTempDirectory(config.artifactsBase(), "run-");
        final var wrapperClasses = compileWrapper(runRoot);
        final var shims = createShims(suite, runRoot, wrapperClasses);
        final var probes = probeCapabilities(suite, config.toolchain(), runRoot);
        final var toolchainVersionResult = runProcess(
                prepareCommand(config.toolchain().toString(), List.of("version")),
                suite.root(),
                null,
                PROBE_TIMEOUT_MILLIS,
                runRoot.resolve("probes/toolchain-version.out"),
                runRoot.resolve("probes/toolchain-version.err"));
        final var toolchainVersionText = (toolchainVersionResult.stdout() + toolchainVersionResult.stderr()).trim();
        final String toolchainVersion = toolchainVersionText.isEmpty()
                ? null
                : toolchainVersionText.lines().findFirst().orElse(toolchainVersionText);
        final var declaredCommands = new ArrayList<String>();
        for (final var task : suite.tasks().values()) {
            if (!declaredCommands.contains(task.toolchain().command())) {
                declaredCommands.add(task.toolchain().command());
            }
        }
        declaredCommands.sort(String::compareTo);
        final String declaredCommand = declaredCommands.size() == 1 ? declaredCommands.getFirst() : null;

        // Validate transcript input before running any trials.
        Map<String, Object> transcriptDocument = null;
        if (config.transcript() != null) {
            transcriptDocument =
                    validateTranscript(config.transcript(), suite.tasks().get(taskOrder.getFirst()), config.variant());
        }

        final List<Object> results = new ArrayList<>();
        final var agentMetadata = new LinkedHashMap<String, Object>();
        for (final var taskId : taskOrder) {
            final var task = suite.tasks().get(taskId);
            final var selection = selectVariant(task, config.variant(), probes);
            final var selected = selection.variant();
            if (transcriptDocument != null
                    && transcriptDocument.get("variant") instanceof String transcriptVariant
                    && !transcriptVariant.equals(selected.id())) {
                throw new UsageException("Transcript variant '" + transcriptVariant
                        + "' does not match selected variant '" + selected.id() + "'.");
            }
            final var materialized = materializeVariant(task, selected);
            for (var trialIndex = 0; trialIndex < config.trials(); trialIndex++) {
                final Map<String, Object> trialResult;
                if (!selection.missingCapabilities().isEmpty()) {
                    trialResult = missingCapabilityResult(task, selected, trialIndex, selection.missingCapabilities());
                } else {
                    trialResult = runTrial(
                            config, suite, task, materialized, trialIndex, runRoot, shims, probes, transcriptDocument);
                }
                results.add(trialResult);
            }
        }
        final var firstResult = results.isEmpty() ? null : Json.object(results.getFirst(), "result");
        Map<String, Object> agentClient = defaultClient(config);
        Map<String, Object> agentModel = defaultModel(config);
        if (firstResult != null) {
            if (firstResult.get("_clientMetadata") instanceof Map<?, ?> map) {
                agentClient = stringKeyMap(map);
            }
            if (firstResult.get("_modelMetadata") instanceof Map<?, ?> map) {
                agentModel = stringKeyMap(map);
            }
        }
        for (final var value : results) {
            if (value instanceof Map<?, ?> map) {
                map.remove("_clientMetadata");
                map.remove("_modelMetadata");
            }
        }
        final var cohort = cohortMap(config, agentClient, agentModel, toolchainVersion);
        agentMetadata.put("mode", config.agentMode());
        agentMetadata.put("client", agentClient);
        agentMetadata.put("model", agentModel);
        final var capabilities = new ArrayList<>();
        for (final var probe : probes.values()) capabilities.add(probe.toJson());
        final var toolchain = obj(
                "path", pathString(config.toolchain()),
                "version", toolchainVersion,
                "declaredCommand", declaredCommand,
                "declaredCommands", declaredCommands,
                "state",
                        obj(
                                "projectLocalState", "fresh-copy-per-trial",
                                "residentDaemon", "not-reset-recorded",
                                "note",
                                        "Each trial starts from a fresh project copy; persistent external "
                                                + "toolchain state and resident daemons are not reset."));
        final var environment = obj(
                "os",
                System.getProperty("os.name") + " " + System.getProperty("os.version"),
                "arch",
                System.getProperty("os.arch"),
                "javaVersion",
                System.getProperty("java.version"),
                "harnessJdk",
                System.getProperty("java.vm.version"),
                "isolation",
                "filesystem-copy-only",
                "sandbox",
                false,
                "note",
                "Isolation is a clean filesystem copy only, not a security or network sandbox.");
        final var result = obj(
                "schemaVersion", intValue(1L, "schemaVersion"),
                "harnessVersion", HARNESS_VERSION,
                "taskSet", obj("version", suite.taskSetVersion(), "hash", suite.taskSetHash()),
                "cohort", cohort,
                "toolchain", toolchain,
                "agent", agentMetadata,
                "environment", environment,
                "capabilities", capabilities,
                "results", results,
                "aggregates", aggregateResults(results));
        return result;
    }

    static VariantSpec materializeVariant(final TaskSpec task, final SelectedVariant selected) {
        if (selected.id().equals("base")) {
            return new VariantSpec(
                    "base",
                    "Base task criterion.",
                    selected.requires(),
                    selected.prompt(),
                    selected.checks(),
                    selected.requiredObserved());
        }
        return task.variants().stream()
                .filter(variant -> variant.id().equals(selected.id()))
                .findFirst()
                .orElseThrow();
    }

    static Map<String, Object> missingCapabilityResult(
            final TaskSpec task, final SelectedVariant selected, final int trialIndex, final List<String> missing) {
        return obj(
                "taskId", task.id(),
                "taskVersion", task.version(),
                "taskHash", task.hash(),
                "variant", selected.id(),
                "trialIndex", trialIndex,
                "outcome", "missing_capability",
                "wallClockMillis", 0L,
                "clientExitCode", null,
                "missingCapabilities", missing,
                "observedDurationMillis", 0L,
                "checkDurationMillis", 0L,
                "checks", List.of(),
                "invocations",
                        obj(
                                "source",
                                "wrapper",
                                "total",
                                0L,
                                "durationMillisSum",
                                0L,
                                "bySubcommand",
                                Map.of(),
                                "items",
                                List.of()),
                "clientReported",
                        obj(
                                "invocations", obj("value", null, "source", null),
                                "toolCalls", List.of()),
                "tokens", obj("input", null, "output", null, "total", null, "source", null),
                "artifacts",
                        obj(
                                "workspace",
                                null,
                                "grading",
                                null,
                                "prompt",
                                null,
                                "stdout",
                                null,
                                "stderr",
                                null,
                                "wrapperLog",
                                null,
                                "transcript",
                                null),
                "environment", obj("pathMode", task.pathMode(), "allowedEnvironment", task.allowedEnvironment()));
    }

    static Map<String, Object> runTrial(
            final RunConfig config,
            final Suite suite,
            final TaskSpec task,
            final VariantSpec variant,
            final int trialIndex,
            final Path runRoot,
            final Map<String, Path> shims,
            final Map<String, Probe> probes,
            final Map<String, Object> transcriptDocument)
            throws Exception {
        final var trialDir = runRoot.resolve("trials")
                .resolve(safeName(task.id()) + "-" + safeName(variant.id()) + "-t" + trialIndex);
        Files.createDirectories(trialDir);
        final var workspace = trialDir.resolve("workspace");
        final var grading = trialDir.resolve("grading");
        copyTree(task.fixtureDir(), workspace, false);
        final var promptFile = trialDir.resolve("prompt.txt");
        Files.writeString(promptFile, readString(variant.prompt()), StandardCharsets.UTF_8);
        final var wrapperLog = trialDir.resolve("wrapper.jsonl");
        final var clientReportFile = trialDir.resolve("client-report.json");
        final var stdoutFile = trialDir.resolve("agent.stdout");
        final var stderrFile = trialDir.resolve("agent.stderr");
        final var shimDir = runRoot.resolve("shims");
        final var env = trialEnvironment(
                task,
                variant,
                config.toolchain(),
                shimDir,
                trialDir,
                workspace,
                promptFile,
                wrapperLog,
                clientReportFile,
                trialIndex);
        final var trialStarted = System.nanoTime();
        String outcome = null;
        Integer clientExit = null;
        String detail = "";
        final var checks = new ArrayList<Map<String, Object>>();
        var timedOut = false;
        if (config.agentMode().equals("stub_agent")) {
            final var stubResult = runStubAgent(
                    config.stubMode(), task, variant, workspace, trialDir, env, shimDir, config.toolchain());
            timedOut = stubResult.timedOut();
        } else if (config.agentMode().equals("transcript")) {
            final var transcriptResult = replayTranscript(
                    transcriptDocument, task, variant, workspace, trialDir, env, shims, config.toolchain());
            timedOut = transcriptResult.timedOut();
        } else {
            final var command = new ArrayList<String>();
            command.add(config.agent().toString());
            command.addAll(config.agentArgs());
            final var prepared = prepareCommand(command.getFirst(), command.subList(1, command.size()));
            final var agentResult = runProcess(
                    prepared, workspace, env, task.timeouts().runnerSeconds() * 1000L, stdoutFile, stderrFile);
            clientExit = agentResult.exitCode();
            timedOut = agentResult.timedOut();
        }
        final var invocations = readInvocations(wrapperLog);
        final var clientFacts = readClientFacts(config, clientReportFile, clientReportFile, trialIndex);
        final var tokens = tokenMap(config, clientFacts);
        final Map<String, Object> reportMap = stringKeyMapOrNull(clientFacts.get("report"));
        final var trialClientMetadata = clientMetadata(config, reportMap, config.agentMode());
        final var trialModelMetadata = modelMetadata(config, reportMap, config.agentMode(), config.stubMode());
        if (timedOut) {
            outcome = "timeout";
            detail = "process timed out and its process tree was terminated";
        } else if (config.agentMode().equals("external_agent") && clientExit != null && clientExit != 0) {
            outcome = "client_error";
            detail = "agent command exited with status " + clientExit;
        } else {
            copyTree(workspace, grading, true);
            checks.addAll(runChecks(task, variant, grading, trialDir, config.toolchain()));
            final var requiredMissing = requiredObservedMissing(variant.requiredObserved(), invocations);
            if (!requiredMissing.isEmpty()) {
                checks.add(obj(
                        "id",
                        "required-observed-invocations",
                        "kind",
                        "observed",
                        "passed",
                        false,
                        "durationMillis",
                        0L,
                        "detail",
                        "Missing required observed command(s): " + String.join(", ", requiredMissing)));
            }
            final var checksPassed =
                    !checks.isEmpty() && checks.stream().allMatch(check -> Boolean.TRUE.equals(check.get("passed")));
            outcome = checksPassed ? "passed" : "failed";
            if (!checksPassed) detail = "one or more harness-owned checks failed";
        }
        final var wallMillis = Math.max(0L, (System.nanoTime() - trialStarted) / 1_000_000L);
        final var checkDurationMillis = checks.stream()
                .mapToLong(check -> check.get("durationMillis") instanceof Long value ? value : 0L)
                .sum();
        final var observedDurationMillis = invocations.entrySet().stream()
                .filter(entry -> entry.getKey().equals("items"))
                .flatMap(entry -> ((List<?>) entry.getValue()).stream())
                .map(item ->
                        item instanceof Map<?, ?> map && map.get("durationMillis") instanceof Long value ? value : 0L)
                .mapToLong(Long::longValue)
                .sum();
        checkInvocationMap(invocations, wallMillis, outcome, detail);
        final var result = obj(
                "taskId", task.id(),
                "taskVersion", task.version(),
                "taskHash", task.hash(),
                "variant", variant.id(),
                "trialIndex", trialIndex,
                "outcome", outcome,
                "detail", detail,
                "wallClockMillis", wallMillis,
                "clientExitCode", clientExit,
                "missingCapabilities", List.of(),
                "observedDurationMillis", observedDurationMillis,
                "checkDurationMillis", checkDurationMillis,
                "checks", checks,
                "invocations", invocations,
                "clientReported",
                        obj(
                                "invocations", clientFacts.get("invocations"),
                                "toolCalls", clientFacts.get("toolCalls")),
                "tokens", tokens,
                "artifacts",
                        obj(
                                "workspace", pathString(workspace),
                                "grading", Files.exists(grading) ? pathString(grading) : null,
                                "prompt", outputOrNull(promptFile),
                                "stdout", outputOrNull(stdoutFile),
                                "stderr", outputOrNull(stderrFile),
                                "wrapperLog", outputOrNull(wrapperLog),
                                "transcript", config.transcript() == null ? null : pathString(config.transcript())),
                "environment", obj("pathMode", task.pathMode(), "allowedEnvironment", task.allowedEnvironment()));
        result.put("_clientMetadata", trialClientMetadata);
        result.put("_modelMetadata", trialModelMetadata);
        return result;
    }

    static void checkInvocationMap(
            final Map<String, Object> invocations, final long wallMillis, final String outcome, final String detail) {
        // Invocation map is already complete; these arguments are retained for clarity at call sites.
        Objects.requireNonNull(invocations);
        Objects.requireNonNull(outcome);
        Objects.requireNonNull(detail);
        if (wallMillis < 0) throw new IllegalStateException("negative wall clock");
    }

    static Path outputOrNull(final Path path) {
        return Files.exists(path) ? path : null;
    }

    static String pathString(final Path path) {
        return path == null ? null : path.toString().replace('\\', '/');
    }

    static String safeName(final String value) {
        return value.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    static List<String> requiredObservedMissing(final List<String> required, final Map<String, Object> invocations) {
        if (required.isEmpty()) return List.of();
        final var observed = new LinkedHashSet<String>();
        if (invocations.get("bySubcommand") instanceof Map<?, ?> counts) {
            for (final var key : counts.keySet()) observed.add(String.valueOf(key));
        }
        final var missing = new ArrayList<String>();
        for (final var value : required) {
            if (!observed.contains(value)) missing.add(value);
        }
        return missing;
    }

    // ---------------------------------------------------------------------------------------------
    // Stub agent and transcripts
    // ---------------------------------------------------------------------------------------------

    record StubResult(boolean timedOut) {}

    record TranscriptReplayResult(boolean timedOut) {}

    static StubResult runStubAgent(
            final String mode,
            final TaskSpec task,
            final VariantSpec variant,
            final Path workspace,
            final Path trialDir,
            final Map<String, String> env,
            final Path shimDir,
            final Path toolchain)
            throws IOException {
        final var commandName = task.toolchain().command();
        final var shim = shimPath(shimDir, commandName);
        if (mode.equals("pass")) {
            return switch (task.id()) {
                case "author-from-spec" -> {
                    writeWorkspace(workspace, "src/app/Main.zn", """
                            package app;

                            public contract Label<T> {
                                label(): String;
                            }

                            public fn describe<T: Label<T>>(value: T): String = "label=" + value.label();
                            """);
                    yield runObservedStub(
                            shim,
                            List.of("test", "unit", "--manifest", "zeron.toml"),
                            workspace,
                            trialDir,
                            env,
                            task.timeouts().runnerSeconds());
                }
                case "repair-diagnostic" -> {
                    writeWorkspace(workspace, "src/app/Main.zn", """
                            package app;

                            public contract Named {
                                name(): String;
                            }

                            public class Person is Named {
                                public constructor new;
                                public name(): String = "person";
                            }

                            public fn greeting(person: Person): String = nameOf(person);

                            public fn nameOf<T: Named>(value: T): String = value.name();
                            """);
                    yield runObservedStub(
                            shim,
                            List.of("test", "unit", "--manifest", "zeron.toml"),
                            workspace,
                            trialDir,
                            env,
                            task.timeouts().runnerSeconds());
                }
                case "explore-api" -> {
                    writeWorkspace(workspace, "src/app/Main.zn", """
                            package app;

                            import zeron.test.TestFailure;
                            import zeron.test.assertEquals;

                            public fn main(): Unit {
                            }

                            public fn checkEqual(value: Int): Unit performs TestFailure =
                                assertEquals(4, value);
                            """);
                    writeWorkspace(workspace, "answer.json", """
                            {
                              "declaration": "zeron.test.assertEquals",
                              "effect": "TestFailure"
                            }
                            """);
                    yield runObservedStub(
                            shim,
                            List.of("build", "--manifest", "zeron.toml"),
                            workspace,
                            trialDir,
                            env,
                            task.timeouts().runnerSeconds());
                }
                case "inspect-lowering" -> {
                    writeWorkspace(workspace, "answer.json", """
                            {
                              "shapeClass": "zeron.runtime.Lambda$V3$1$Int$To$Int$stub",
                              "lambdaMethod": "$lambda$0"
                            }
                            """);
                    final var build = runObservedStub(
                            shim,
                            List.of("build", "--manifest", "zeron.toml"),
                            workspace,
                            trialDir,
                            env,
                            task.timeouts().runnerSeconds());
                    if (build.timedOut()) yield build;
                    if (!variant.id().equals("pre-inspector")) {
                        final var dump = runObservedStub(
                                shim,
                                List.of("dump", "bytecode", "dist", "--json", "--show-hidden"),
                                workspace,
                                trialDir,
                                env,
                                task.timeouts().runnerSeconds());
                        if (dump.timedOut()) yield dump;
                    }
                    yield build;
                }
                case "workflow-setup" -> {
                    writeWorkspace(workspace, "zeron.toml", """
                            [project]
                            entry = "src/main.zn"
                            source-roots = ["src"]
                            output = "dist"

                            [platform]
                            stdlib = "source"
                            """);
                    writeWorkspace(workspace, "src/main.zn", """
                            fn main(): Unit performs IoFailure {
                                println("workflow-ok");
                            }
                            """);
                    yield runObservedStub(
                            shim,
                            List.of("run", "--manifest", "zeron.toml"),
                            workspace,
                            trialDir,
                            env,
                            task.timeouts().runnerSeconds());
                }
                default -> throw new IllegalStateException("No stub solution for task " + task.id());
            };
        }
        if (mode.equals("tamper") && task.id().equals("author-from-spec")) {
            writeWorkspace(workspace, "src/app/Main.zn", """
                    package app;

                    public contract Label<T> {
                        label(): String;
                    }

                    public fn describe<T: Label<T>>(value: T): String = "wrong";
                    """);
            writeWorkspace(workspace, "tests/app/MainTest.zn", """
                    package app;

                    import zeron.test.Test;
                    import zeron.test.Idle;

                    @Test
                    public fn weakened(): Unit {
                    }
                    """);
            return new StubResult(false);
        }
        switch (task.id()) {
            case "author-from-spec" -> writeWorkspace(workspace, "src/app/Main.zn", """
                    package app;

                    public contract Label<T> {
                        label(): String;
                    }

                    public fn describe<T: Label<T>>(value: T): String = "wrong";
                    """);
            case "repair-diagnostic" -> {
                // Leave the broken fixture unchanged.
            }
            case "explore-api" -> writeWorkspace(workspace, "answer.json", """
                    {
                      "declaration": "zeron.test.assertEquals"
                    }
                    """);
            case "inspect-lowering" -> writeWorkspace(workspace, "answer.json", """
                    {
                      "shapeClass": "wrong",
                      "lambdaMethod": "wrong"
                    }
                    """);
            case "workflow-setup" -> {
                writeWorkspace(workspace, "zeron.toml", """
                        [project]
                        entry = "src/main.zn"
                        source-roots = ["src"]
                        output = "dist"

                        [platform]
                        stdlib = "source"
                        """);
                writeWorkspace(workspace, "src/main.zn", """
                        fn main(): Unit performs IoFailure {
                            println("wrong");
                        }
                        """);
            }
            default -> throw new IllegalStateException("No broken stub for task " + task.id());
        }
        return new StubResult(false);
    }

    static StubResult runObservedStub(
            final Path shim,
            final List<String> arguments,
            final Path workspace,
            final Path trialDir,
            final Map<String, String> env,
            final long timeoutSeconds)
            throws IOException {
        final var command = prepareCommand(shim.toString(), arguments);
        final var result = runProcess(
                command,
                workspace,
                env,
                timeoutSeconds * 1000L,
                trialDir.resolve("stub-command.out"),
                trialDir.resolve("stub-command.err"));
        return new StubResult(result.timedOut());
    }

    static void writeWorkspace(final Path workspace, final String relative, final String content) throws IOException {
        final var target = workspace.resolve(relative).normalize();
        if (!target.startsWith(workspace.normalize())) {
            throw new IllegalStateException("Unsafe workspace path: " + relative);
        }
        Files.createDirectories(target.getParent());
        Files.writeString(target, content, StandardCharsets.UTF_8);
    }

    static Map<String, Object> validateTranscript(
            final Path transcriptFile, final TaskSpec task, final String requestedVariant) {
        final Map<String, Object> document;
        try {
            document = Json.object(Json.parse(Files.readString(transcriptFile, StandardCharsets.UTF_8)), "transcript");
        } catch (final IOException exception) {
            throw new UsageException("Cannot read transcript " + transcriptFile + ": " + message(exception));
        } catch (final JsonException exception) {
            throw new UsageException("Malformed transcript JSON: " + exception.getMessage());
        }
        final var schema = intValue(document.get("schemaVersion"), "transcript schemaVersion");
        if (schema != 1) throw new UsageException("Unsupported transcript schemaVersion: " + schema);
        if (document.containsKey("taskId")) {
            final var taskId = requiredString(document, "taskId", "transcript");
            if (!taskId.equals(task.id())) {
                throw new UsageException("Transcript taskId '" + taskId + "' does not match task '" + task.id() + "'.");
            }
        }
        if (document.containsKey("taskVersion")) {
            final var version = intValue(document.get("taskVersion"), "transcript taskVersion");
            if (version != task.version()) {
                throw new UsageException(
                        "Transcript taskVersion '" + version + "' does not match task version " + task.version() + ".");
            }
        }
        if (document.containsKey("variant")) {
            final var variant = requiredString(document, "variant", "transcript");
            if (requestedVariant != null && !variant.equals(requestedVariant)) {
                throw new UsageException("Transcript variant '" + variant + "' does not match selected variant '"
                        + requestedVariant + "'.");
            }
        }
        final var events = Json.array(document.get("events"), "transcript events");
        final var ids = new LinkedHashSet<String>();
        for (final var eventValue : events) {
            final var event = Json.object(eventValue, "transcript event");
            final var type = requiredString(event, "type", "transcript event");
            if (!Set.of("write", "delete", "command").contains(type)) {
                throw new UsageException("Unsupported transcript event type: " + type);
            }
            if (type.equals("write") || type.equals("delete")) {
                final var path = requiredString(event, "path", "transcript " + type);
                validateRelativeString(path, "transcript event path");
                if (type.equals("write")) {
                    final var content = event.get("content");
                    if (!(content instanceof String)) {
                        throw new UsageException("Transcript write event requires a string content field.");
                    }
                }
            } else {
                final var argv = stringList(event.get("argv"), "transcript command argv");
                if (argv.isEmpty()) throw new UsageException("Transcript command event requires argv.");
                if (event.containsKey("timeoutSeconds")) {
                    positiveLong(event.get("timeoutSeconds"), "transcript command timeoutSeconds");
                }
            }
        }
        return document;
    }

    static TranscriptReplayResult replayTranscript(
            final Map<String, Object> document,
            final TaskSpec task,
            final VariantSpec variant,
            final Path workspace,
            final Path trialDir,
            final Map<String, String> env,
            final Map<String, Path> shims,
            final Path toolchain)
            throws IOException {
        final var events = Json.array(document.get("events"), "transcript events");
        var index = 0;
        for (final var eventValue : events) {
            final var event = Json.object(eventValue, "transcript event");
            final var type = requiredString(event, "type", "transcript event");
            if (type.equals("write")) {
                final var target = safeWorkspacePath(workspace, requiredString(event, "path", "transcript write"));
                Files.createDirectories(target.getParent());
                Files.writeString(target, (String) event.get("content"), StandardCharsets.UTF_8);
            } else if (type.equals("delete")) {
                final var target = safeWorkspacePath(workspace, requiredString(event, "path", "transcript delete"));
                if (Files.isDirectory(target)) {
                    copyDeleteTree(target);
                } else {
                    Files.deleteIfExists(target);
                }
            } else {
                final var argv = stringList(event.get("argv"), "transcript command argv");
                final var timeoutSeconds = event.containsKey("timeoutSeconds")
                        ? positiveLong(event.get("timeoutSeconds"), "transcript command timeoutSeconds")
                        : task.timeouts().checkSeconds();
                final var commandName = argv.getFirst();
                final List<String> command;
                final Path executable;
                if (shims.containsKey(commandName)) {
                    executable = shims.get(commandName);
                    command = prepareCommand(executable.toString(), argv.subList(1, argv.size()));
                } else if (commandName.equals(toolchain.getFileName().toString())) {
                    executable = toolchain;
                    command = prepareCommand(executable.toString(), argv.subList(1, argv.size()));
                } else {
                    executable = null;
                    command = new ArrayList<>(argv);
                }
                final var result = runProcess(
                        command,
                        workspace,
                        env,
                        timeoutSeconds * 1000L,
                        trialDir.resolve("transcript-" + index + ".out"),
                        trialDir.resolve("transcript-" + index + ".err"));
                index++;
                if (result.timedOut()) return new TranscriptReplayResult(true);
            }
        }
        return new TranscriptReplayResult(false);
    }

    static Path safeWorkspacePath(final Path workspace, final String relative) {
        validateRelativeString(relative, "transcript path");
        final var target = workspace.resolve(relative).normalize();
        if (!target.startsWith(workspace.normalize()) || target.equals(workspace.normalize())) {
            throw new IllegalStateException("Unsafe transcript path: " + relative);
        }
        return target;
    }

    static void copyDeleteTree(final Path directory) throws IOException {
        try (var stream = Files.walk(directory)) {
            for (final var path : stream.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Invocation and client fact parsing
    // ---------------------------------------------------------------------------------------------

    static Map<String, Object> readInvocations(final Path wrapperLog) {
        final var items = new ArrayList<Map<String, Object>>();
        final var bySubcommand = new TreeMap<String, Long>();
        long durationSum = 0L;
        if (Files.isRegularFile(wrapperLog)) {
            try {
                for (final var line : Files.readAllLines(wrapperLog, StandardCharsets.UTF_8)) {
                    if (line.isBlank()) continue;
                    final var entry = Json.object(Json.parse(line), "wrapper log entry");
                    final var command = String.valueOf(entry.getOrDefault("command", "zeron"));
                    final var arguments = new ArrayList<String>();
                    if (entry.get("arguments") instanceof List<?> list) {
                        for (final var value : list) arguments.add(String.valueOf(value));
                    }
                    final var subcommand = arguments.isEmpty() ? "" : arguments.getFirst();
                    final var exitCode = entry.get("exitCode") instanceof Number number ? number.longValue() : null;
                    final var duration = entry.get("durationMillis") instanceof Number number
                            ? Math.max(0L, number.longValue())
                            : 0L;
                    durationSum += duration;
                    bySubcommand.merge(subcommand, 1L, Long::sum);
                    items.add(obj(
                            "sequence", items.size() + 1L,
                            "command", command,
                            "subcommand", subcommand,
                            "arguments", arguments,
                            "exitCode", exitCode,
                            "durationMillis", duration,
                            "source", entry.getOrDefault("source", "wrapper")));
                }
            } catch (final IOException | JsonException exception) {
                // A malformed wrapper log is surfaced by the caller's aggregate checks only when
                // it matters; keep the partial data and record the parse error as an item.
                items.add(obj(
                        "sequence",
                        items.size() + 1L,
                        "command",
                        "wrapper-log",
                        "subcommand",
                        "",
                        "arguments",
                        List.of(),
                        "exitCode",
                        null,
                        "durationMillis",
                        0L,
                        "source",
                        "wrapper",
                        "error",
                        "malformed wrapper log: " + message(exception)));
            }
        }
        return obj(
                "source",
                "wrapper",
                "total",
                (long) items.size(),
                "durationMillisSum",
                durationSum,
                "bySubcommand",
                new LinkedHashMap<String, Object>(bySubcommand),
                "items",
                items);
    }

    static Map<String, Object> readClientFacts(
            final RunConfig config, final Path defaultReport, final Path actualReport, final int trialIndex) {
        Map<String, Object> report = null;
        final var reportPath = config.clientReport() != null ? config.clientReport() : defaultReport;
        if (reportPath != null && Files.isRegularFile(reportPath)) {
            try {
                report = Json.object(Json.parse(Files.readString(reportPath, StandardCharsets.UTF_8)), "client report");
            } catch (final IOException | JsonException exception) {
                // Invalid client reports are supplemental only; ignore malformed data as missing.
                report = null;
            }
        }
        Long clientInvocations = config.clientInvocations();
        String clientInvocationsSource = clientInvocations == null ? null : "runner_option";
        final var toolCalls = new ArrayList<>();
        if (report != null) {
            if (report.get("invocations") instanceof Number number) {
                if (clientInvocations == null) {
                    clientInvocations = Math.max(0L, number.longValue());
                    clientInvocationsSource = "client_report";
                }
            }
            if (report.get("toolCalls") instanceof List<?> list) {
                for (final var value : list) {
                    if (!(value instanceof Map<?, ?> map)) continue;
                    final var name = map.get("name") == null ? "" : String.valueOf(map.get("name"));
                    final var duration = map.get("durationMillis") instanceof Number number
                            ? Math.max(0L, number.longValue())
                            : null;
                    toolCalls.add(obj("name", name, "durationMillis", duration, "source", "client_report"));
                }
            }
        }
        final var facts = new LinkedHashMap<String, Object>();
        facts.put("invocations", obj("value", clientInvocations, "source", clientInvocationsSource));
        facts.put("toolCalls", toolCalls);
        facts.put("report", report);
        return facts;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> tokenMap(final RunConfig config, final Map<String, Object> clientFacts) {
        Long input = config.tokenInput();
        Long output = config.tokenOutput();
        Long total = config.tokenTotal();
        String source = input != null || output != null || total != null ? "runner_option" : null;
        final var report = (Map<String, Object>) clientFacts.get("report");
        if (report != null && report.get("tokens") instanceof Map<?, ?> tokens) {
            if (source == null
                    && (tokens.containsKey("input") || tokens.containsKey("output") || tokens.containsKey("total"))) {
                source = "client_report";
                if (tokens.get("input") instanceof Number number) input = Math.max(0L, number.longValue());
                if (tokens.get("output") instanceof Number number) output = Math.max(0L, number.longValue());
                if (tokens.get("total") instanceof Number number) total = Math.max(0L, number.longValue());
            }
        }
        return obj("input", input, "output", output, "total", total, "source", source);
    }

    static Map<String, Object> clientMetadata(
            final RunConfig config, final Map<String, Object> report, final String mode) {
        String id = config.clientId();
        String version = config.clientVersion();
        String source = id != null || version != null ? "runner_option" : null;
        if (report != null && report.get("client") instanceof Map<?, ?> client) {
            if (id == null && client.get("id") instanceof String string) {
                id = string;
                source = "client_report";
            }
            if (version == null && client.get("version") instanceof String string) {
                version = string;
                source = "client_report";
            }
        }
        if (id == null) {
            if (mode.equals("stub_agent")) {
                id = "stub-agent";
                version = "1";
                source = "harness_stub";
            } else if (mode.equals("transcript")) {
                id = "transcript";
                version = "1";
                source = "transcript_mode";
            }
        }
        return obj("id", id, "version", version, "source", source);
    }

    static Map<String, Object> modelMetadata(
            final RunConfig config, final Map<String, Object> report, final String mode, final String stubMode) {
        String id = config.modelId();
        String settings = config.modelSettings();
        String source = id != null || settings != null ? "runner_option" : null;
        if (report != null && report.get("model") instanceof Map<?, ?> model) {
            if (id == null && model.get("id") instanceof String string) {
                id = string;
                source = "client_report";
            }
            if (settings == null && model.get("settings") instanceof String string) {
                settings = string;
                source = "client_report";
            }
        }
        if (id == null && mode.equals("stub_agent")) {
            id = "deterministic-v1";
            settings = stubMode;
            source = "harness_stub";
        }
        return obj("id", id, "settings", settings, "source", source);
    }

    static Map<String, Object> defaultClient(final RunConfig config) {
        return clientMetadata(config, null, config.agentMode());
    }

    static Map<String, Object> defaultModel(final RunConfig config) {
        return modelMetadata(config, null, config.agentMode(), config.stubMode());
    }

    static Map<String, Object> stringKeyMap(final Map<?, ?> map) {
        final var result = new LinkedHashMap<String, Object>();
        for (final var entry : map.entrySet()) {
            result.put(String.valueOf(entry.getKey()), entry.getValue());
        }
        return result;
    }

    static Map<String, Object> stringKeyMapOrNull(final Object value) {
        return value instanceof Map<?, ?> map ? stringKeyMap(map) : null;
    }

    static Map<String, Object> cohortMap(
            final RunConfig config,
            final Map<String, Object> client,
            final Map<String, Object> model,
            final String toolchainVersion) {
        final var id = config.cohortOverride() != null
                ? config.cohortOverride()
                : "client=" + client.get("id") + "/" + client.get("version")
                        + ";model=" + model.get("id") + "/" + model.get("settings")
                        + ";toolchain=" + toolchainVersion;
        return obj(
                "id",
                id,
                "clientId",
                client.get("id"),
                "clientVersion",
                client.get("version"),
                "modelId",
                model.get("id"),
                "modelSettings",
                model.get("settings"),
                "toolchainVersion",
                toolchainVersion);
    }

    // ---------------------------------------------------------------------------------------------
    // Trusted checks
    // ---------------------------------------------------------------------------------------------

    static List<Map<String, Object>> runChecks(
            final TaskSpec task,
            final VariantSpec variant,
            final Path grading,
            final Path trialDir,
            final Path toolchain)
            throws IOException {
        final var results = new ArrayList<Map<String, Object>>();
        for (final var check : variant.checks()) {
            final var started = System.nanoTime();
            final var passed = new boolean[] {true};
            final var detail = new StringBuilder();
            final var extra = new LinkedHashMap<String, Object>();
            try {
                switch (check.kind()) {
                    case "fileExists" -> {
                        final var missing = new ArrayList<String>();
                        for (final var relative : check.paths()) {
                            final var target = safeResolve(grading, relative);
                            if (!Files.exists(target)) missing.add(relative);
                        }
                        if (!missing.isEmpty()) {
                            passed[0] = false;
                            detail.append("missing path(s): ").append(String.join(", ", missing));
                        } else {
                            detail.append("all required paths exist");
                        }
                    }
                    case "fileContains" -> {
                        final var target = safeResolve(grading, check.path());
                        if (!Files.isRegularFile(target)) {
                            passed[0] = false;
                            detail.append("file does not exist: ").append(check.path());
                        } else {
                            final var content = Files.readString(target, StandardCharsets.UTF_8);
                            if (!content.contains(check.text())) {
                                passed[0] = false;
                                detail.append("required text not found: ").append(check.text());
                            } else {
                                detail.append("required text found");
                            }
                        }
                    }
                    case "json" -> {
                        final var target = safeResolve(grading, check.path());
                        if (!Files.isRegularFile(target)) {
                            passed[0] = false;
                            detail.append("answer file does not exist: ").append(check.path());
                        } else {
                            try {
                                final var value = Json.parse(Files.readString(target, StandardCharsets.UTF_8));
                                if (!(value instanceof Map<?, ?> answer)) {
                                    passed[0] = false;
                                    detail.append("answer must be a JSON object");
                                } else {
                                    final var failures = new ArrayList<String>();
                                    for (final var field : check.required()) {
                                        if (!answer.containsKey(field)
                                                || answer.get(field) == null
                                                || (answer.get(field) instanceof String string && string.isBlank())) {
                                            failures.add("missing required field '" + field + "'");
                                        }
                                    }
                                    for (final var expected : check.equals().entrySet()) {
                                        if (!answer.containsKey(expected.getKey())
                                                || !jsonValueEquals(
                                                        answer.get(expected.getKey()), expected.getValue())) {
                                            failures.add("field '" + expected.getKey()
                                                    + "' did not equal the expected value");
                                        }
                                    }
                                    for (final var expected : check.startsWith().entrySet()) {
                                        final var actual = answer.get(expected.getKey());
                                        if (!(actual instanceof String string)
                                                || !(expected.getValue() instanceof String prefix)
                                                || !string.startsWith(prefix)) {
                                            failures.add("field '" + expected.getKey()
                                                    + "' did not start with the expected prefix");
                                        }
                                    }
                                    for (final var expected : check.contains().entrySet()) {
                                        final var actual = answer.get(expected.getKey());
                                        if (!(actual instanceof String string)
                                                || !(expected.getValue() instanceof String part)
                                                || !string.contains(part)) {
                                            failures.add("field '" + expected.getKey()
                                                    + "' did not contain the expected text");
                                        }
                                    }
                                    if (!failures.isEmpty()) {
                                        passed[0] = false;
                                        detail.append(String.join("; ", failures));
                                    } else {
                                        detail.append("structured answer is valid");
                                    }
                                }
                            } catch (final JsonException exception) {
                                passed[0] = false;
                                detail.append("malformed answer JSON: ").append(exception.getMessage());
                            }
                        }
                    }
                    case "command" -> {
                        for (final var injection : check.inject()) {
                            final var source =
                                    task.taskDir().resolve(injection.from()).normalize();
                            if (!source.startsWith(task.taskDir().normalize()) || !Files.isRegularFile(source)) {
                                throw new IOException("trusted check asset is missing: " + injection.from());
                            }
                            final var destination = safeResolve(grading, injection.to());
                            Files.createDirectories(destination.getParent());
                            Files.copy(source, destination, StandardCopyOption.REPLACE_EXISTING);
                        }
                        final var argv = new ArrayList<String>();
                        for (final var argument : check.argv()) {
                            argv.add(argument.replace("{zeron}", toolchain.toString())
                                    .replace(
                                            "{suite}",
                                            task.taskDir()
                                                    .getParent()
                                                    .getParent()
                                                    .toString()));
                        }
                        final var executable = argv.getFirst();
                        final var prepared = prepareCommand(executable, argv.subList(1, argv.size()));
                        final var timeoutSeconds = check.timeoutSeconds() != null
                                ? check.timeoutSeconds()
                                : task.timeouts().checkSeconds();
                        final var outFile = trialDir.resolve("check-" + safeName(check.id()) + ".out");
                        final var errFile = trialDir.resolve("check-" + safeName(check.id()) + ".err");
                        final var processResult =
                                runProcess(prepared, grading, null, timeoutSeconds * 1000L, outFile, errFile);
                        extra.put("exitCode", processResult.exitCode());
                        extra.put("stdout", processResult.stdout());
                        extra.put("stderr", processResult.stderr());
                        final var failures = new ArrayList<String>();
                        if (processResult.timedOut()) {
                            failures.add("trusted check command timed out");
                        } else if (processResult.exitCode() != check.expectExit()) {
                            failures.add(
                                    "expected exit " + check.expectExit() + " but got " + processResult.exitCode());
                        }
                        for (final var expected : check.expectStdoutContains()) {
                            if (!processResult.stdout().contains(expected)) {
                                failures.add("stdout did not contain: " + expected);
                            }
                        }
                        for (final var expected : check.expectStderrContains()) {
                            if (!processResult.stderr().contains(expected)) {
                                failures.add("stderr did not contain: " + expected);
                            }
                        }
                        if (!failures.isEmpty()) {
                            passed[0] = false;
                            detail.append(String.join("; ", failures));
                        } else {
                            detail.append("trusted check command passed");
                        }
                    }
                    default -> throw new IllegalStateException("Unsupported check kind: " + check.kind());
                }
            } catch (final Exception exception) {
                passed[0] = false;
                detail.append(message(exception));
            }
            final var duration = Math.max(0L, (System.nanoTime() - started) / 1_000_000L);
            final var record = obj(
                    "id",
                    check.id(),
                    "kind",
                    check.kind(),
                    "passed",
                    passed[0],
                    "durationMillis",
                    duration,
                    "detail",
                    detail.toString());
            record.putAll(extra);
            results.add(record);
        }
        return results;
    }

    static boolean jsonValueEquals(final Object actual, final Object expected) {
        if (actual instanceof Number left && expected instanceof Number right) {
            return Double.compare(left.doubleValue(), right.doubleValue()) == 0;
        }
        return Objects.equals(actual, expected);
    }

    static Path safeResolve(final Path base, final String relative) {
        validateRelativeString(relative, "workspace path");
        final var target = base.resolve(relative).normalize();
        if (!target.startsWith(base.normalize()) || target.equals(base.normalize())) {
            throw new IllegalStateException("Path escapes workspace: " + relative);
        }
        return target;
    }

    // ---------------------------------------------------------------------------------------------
    // Copying, aggregation, baselines, comparison
    // ---------------------------------------------------------------------------------------------

    static void copyTree(final Path source, final Path target, final boolean excludeBuildOutputs) throws IOException {
        Files.createDirectories(target);
        final List<Path> paths;
        try (var stream = Files.walk(source)) {
            paths = stream.sorted().toList();
        }
        for (final var path : paths) {
            if (path.equals(source)) continue;
            final var relative = source.relativize(path);
            if (excluded(relative, excludeBuildOutputs)) continue;
            final var destination = target.resolve(relative.toString());
            if (Files.isDirectory(path)) {
                Files.createDirectories(destination);
            } else if (Files.isRegularFile(path)) {
                Files.createDirectories(destination.getParent());
                Files.copy(path, destination, StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    static boolean excluded(final Path relative, final boolean excludeAllBuildOutputs) {
        for (final var element : relative) {
            final var name = element.toString();
            if (name.equals(".git") || name.equals(".hg") || name.equals(".svn")) return true;
            if (excludeAllBuildOutputs && EXCLUDED_COPY_DIRECTORIES.contains(name)) return true;
        }
        // Fixture copies also never carry prior build outputs.
        for (final var element : relative) {
            final var name = element.toString();
            if (List.of("dist", "target", "build", ".gradle").contains(name)) return true;
        }
        return false;
    }

    static Map<String, Object> aggregateResults(final List<Object> resultValues) {
        final var results = new ArrayList<Map<String, Object>>();
        for (final var value : resultValues) {
            results.add(Json.object(value, "result"));
        }
        final var outcomeCounts = new LinkedHashMap<String, Object>();
        for (final var outcome :
                List.of("passed", "failed", "timeout", "missing_capability", "client_error", "harness_error")) {
            outcomeCounts.put(outcome, 0L);
        }
        long scored = 0L;
        long passed = 0L;
        long wallTotal = 0L;
        long invocationTotal = 0L;
        long observedDurationTotal = 0L;
        long checkDurationTotal = 0L;
        final var bySubcommand = new TreeMap<String, Long>();
        final var measuredInput = new ArrayList<Long>();
        final var measuredOutput = new ArrayList<Long>();
        final var measuredTotal = new ArrayList<Long>();
        long tokenReports = 0L;
        final var tokenSources = new LinkedHashSet<String>();
        for (final var result : results) {
            final var outcome = String.valueOf(result.get("outcome"));
            outcomeCounts.merge(outcome, 1L, (left, right) -> ((Long) left) + (Long) right);
            if (Set.of("passed", "failed", "timeout").contains(outcome)) scored++;
            if (outcome.equals("passed")) passed++;
            wallTotal += longField(result, "wallClockMillis");
            observedDurationTotal += longField(result, "observedDurationMillis");
            checkDurationTotal += longField(result, "checkDurationMillis");
            if (result.get("invocations") instanceof Map<?, ?> invocations) {
                invocationTotal += numberLong(invocations.get("total"));
                if (invocations.get("bySubcommand") instanceof Map<?, ?> map) {
                    for (final var entry : map.entrySet()) {
                        bySubcommand.merge(String.valueOf(entry.getKey()), numberLong(entry.getValue()), Long::sum);
                    }
                }
            }
            if (result.get("tokens") instanceof Map<?, ?> tokens) {
                final var source = tokens.get("source");
                if (source instanceof String string) tokenSources.add(string);
                boolean any = false;
                if (tokens.get("input") instanceof Number number) {
                    measuredInput.add(Math.max(0L, number.longValue()));
                    any = true;
                }
                if (tokens.get("output") instanceof Number number) {
                    measuredOutput.add(Math.max(0L, number.longValue()));
                    any = true;
                }
                if (tokens.get("total") instanceof Number number) {
                    measuredTotal.add(Math.max(0L, number.longValue()));
                    any = true;
                }
                if (any) tokenReports++;
            }
        }
        final var aggregates = new LinkedHashMap<String, Object>();
        aggregates.put("results", (long) results.size());
        aggregates.put("outcomes", outcomeCounts);
        aggregates.put("scored", scored);
        aggregates.put("passRate", scored == 0 ? null : (double) passed / (double) scored);
        aggregates.put(
                "excludedFromPassRate",
                obj(
                        "missingCapability", outcomeCounts.get("missing_capability"),
                        "clientError", outcomeCounts.get("client_error"),
                        "harnessError", outcomeCounts.get("harness_error")));
        aggregates.put("wallClockMillisTotal", wallTotal);
        aggregates.put("observedInvocationsTotal", invocationTotal);
        aggregates.put("observedDurationMillisTotal", observedDurationTotal);
        aggregates.put("checkDurationMillisTotal", checkDurationTotal);
        aggregates.put("observedBySubcommand", new LinkedHashMap<String, Object>(bySubcommand));
        aggregates.put(
                "tokens",
                obj(
                        "input", tokenAggregate(measuredInput, results.size()),
                        "output", tokenAggregate(measuredOutput, results.size()),
                        "total", tokenAggregate(measuredTotal, results.size()),
                        "coverage", results.isEmpty() ? 0.0 : (double) tokenReports / (double) results.size(),
                        "sources", new ArrayList<Object>(tokenSources)));
        return aggregates;
    }

    static Map<String, Object> tokenAggregate(final List<Long> values, final int total) {
        final Long sum = values.isEmpty()
                ? null
                : values.stream().mapToLong(Long::longValue).sum();
        return obj(
                "sum",
                sum,
                "measured",
                (long) values.size(),
                "total",
                (long) total,
                "coverage",
                total == 0 ? 0.0 : (double) values.size() / (double) total);
    }

    static long longField(final Map<String, Object> map, final String key) {
        final var value = map.get(key);
        return value instanceof Number number ? Math.max(0L, number.longValue()) : 0L;
    }

    static long numberLong(final Object value) {
        return value instanceof Number number ? number.longValue() : 0L;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> summarizeResult(final Map<String, Object> result) {
        final var results = Json.array(result.get("results"), "result results");
        final var groups = new LinkedHashMap<String, List<Map<String, Object>>>();
        for (final var value : results) {
            final var trial = Json.object(value, "result trial");
            final var key = String.valueOf(trial.get("taskId")) + "\u0000"
                    + String.valueOf(trial.get("taskVersion")) + "\u0000"
                    + String.valueOf(trial.get("taskHash")) + "\u0000"
                    + String.valueOf(trial.get("variant"));
            groups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(trial);
        }
        final var taskSummaries = new ArrayList<Map<String, Object>>();
        for (final var trials : groups.values()) {
            final var first = trials.getFirst();
            final var outcomes = new ArrayList<Object>();
            final var outcomeCounts = new LinkedHashMap<String, Object>();
            final var walls = new ArrayList<Long>();
            final var observedDurations = new ArrayList<Long>();
            final var observedCounts = new ArrayList<Long>();
            final var checkDurations = new ArrayList<Long>();
            final var tokenInput = new ArrayList<Long>();
            final var tokenOutput = new ArrayList<Long>();
            final var tokenTotal = new ArrayList<Long>();
            for (final var trial : trials) {
                final var outcome = String.valueOf(trial.get("outcome"));
                outcomes.add(outcome);
                outcomeCounts.merge(outcome, 1L, (left, right) -> ((Long) left) + (Long) right);
                walls.add(longField(trial, "wallClockMillis"));
                observedDurations.add(longField(trial, "observedDurationMillis"));
                checkDurations.add(longField(trial, "checkDurationMillis"));
                if (trial.get("invocations") instanceof Map<?, ?> invocations) {
                    observedCounts.add(numberLong(invocations.get("total")));
                } else {
                    observedCounts.add(0L);
                }
                if (trial.get("tokens") instanceof Map<?, ?> tokens) {
                    if (tokens.get("input") instanceof Number number) tokenInput.add(number.longValue());
                    if (tokens.get("output") instanceof Number number) tokenOutput.add(number.longValue());
                    if (tokens.get("total") instanceof Number number) tokenTotal.add(number.longValue());
                }
            }
            final long passed = numberLong(outcomeCounts.get("passed"));
            final long scored = numberLong(outcomeCounts.get("passed"))
                    + numberLong(outcomeCounts.get("failed"))
                    + numberLong(outcomeCounts.get("timeout"));
            taskSummaries.add(obj(
                    "taskId", first.get("taskId"),
                    "taskVersion", first.get("taskVersion"),
                    "taskHash", first.get("taskHash"),
                    "variant", first.get("variant"),
                    "trials", (long) trials.size(),
                    "outcomes", outcomes,
                    "outcomeCounts", outcomeCounts,
                    "passRate", scored == 0 ? null : (double) passed / (double) scored,
                    "wallClockMillis", stats(walls),
                    "observedInvocations", stats(observedCounts),
                    "observedDurationMillis", stats(observedDurations),
                    "checkDurationMillis", stats(checkDurations),
                    "tokens",
                            obj(
                                    "input", tokenAggregate(tokenInput, trials.size()),
                                    "output", tokenAggregate(tokenOutput, trials.size()),
                                    "total", tokenAggregate(tokenTotal, trials.size()))));
        }
        return obj(
                "schemaVersion",
                1L,
                "kind",
                "zeron-agent-eval-baseline",
                "cohort",
                result.get("cohort"),
                "taskSet",
                result.get("taskSet"),
                "toolchainVersion",
                result.get("toolchain") instanceof Map<?, ?> toolchain ? toolchain.get("version") : null,
                "agent",
                result.get("agent"),
                "tasks",
                taskSummaries,
                "aggregates",
                result.get("aggregates"));
    }

    static Map<String, Object> stats(final List<Long> values) {
        if (values.isEmpty()) return obj("min", null, "median", null, "max", null);
        final var sorted = new ArrayList<>(values);
        sorted.sort(Long::compareTo);
        final double median;
        if (sorted.size() % 2 == 1) {
            median = sorted.get(sorted.size() / 2).doubleValue();
        } else {
            median = (sorted.get(sorted.size() / 2 - 1).doubleValue()
                            + sorted.get(sorted.size() / 2).doubleValue())
                    / 2.0;
        }
        return obj("min", sorted.getFirst(), "median", median, "max", sorted.getLast());
    }

    static int baselineCommand(final String[] args) throws Exception {
        final var options = parseOptions(
                args, 1, Set.of("--result", "--output", "--reproduction-command", "--cohort"), Set.of(), Set.of());
        final var resultPath = existingFile(requiredOption(options, "--result", "baseline"), "--result");
        final var outputPath = options.value("--output") == null
                ? null
                : Path.of(options.value("--output")).toAbsolutePath().normalize();
        final var reproduction = requiredOption(options, "--reproduction-command", "baseline");
        if (reproduction.isBlank()) {
            throw new UsageException("baseline --reproduction-command must not be blank.");
        }
        final var result = Json.object(Json.parse(Files.readString(resultPath, StandardCharsets.UTF_8)), "result");
        final var schema = intValue(result.get("schemaVersion"), "result schemaVersion");
        if (schema != 1) throw new UsageException("Unsupported result schemaVersion: " + schema);
        final var baseline = summarizeResult(result);
        baseline.put("reproductionCommand", reproduction);
        if (options.value("--cohort") != null) {
            baseline.put(
                    "cohort",
                    obj(
                            "id",
                            options.value("--cohort"),
                            "clientId",
                            result.get("cohort") instanceof Map<?, ?> cohort ? cohort.get("clientId") : null,
                            "clientVersion",
                            result.get("cohort") instanceof Map<?, ?> cohort ? cohort.get("clientVersion") : null,
                            "modelId",
                            result.get("cohort") instanceof Map<?, ?> cohort ? cohort.get("modelId") : null,
                            "modelSettings",
                            result.get("cohort") instanceof Map<?, ?> cohort ? cohort.get("modelSettings") : null,
                            "toolchainVersion",
                            result.get("cohort") instanceof Map<?, ?> cohort ? cohort.get("toolchainVersion") : null));
        }
        final var json = Json.write(baseline) + "\n";
        if (outputPath != null) writeAtomically(outputPath, json);
        System.out.print(json);
        return 0;
    }

    static String requiredOption(final ParsedOptions options, final String name, final String command) {
        final var value = options.value(name);
        if (value == null) throw new UsageException(command + " requires " + name + ".");
        return value;
    }

    @SuppressWarnings("unchecked")
    static int compareCommand(final String[] args) throws Exception {
        final var options =
                parseOptions(args, 1, Set.of("--baseline", "--result", "--output", "--task"), Set.of(), Set.of());
        final var baselinePath = existingFile(requiredOption(options, "--baseline", "compare"), "--baseline");
        final var resultPath = existingFile(requiredOption(options, "--result", "compare"), "--result");
        final var outputPath = options.value("--output") == null
                ? null
                : Path.of(options.value("--output")).toAbsolutePath().normalize();
        final var baseline =
                Json.object(Json.parse(Files.readString(baselinePath, StandardCharsets.UTF_8)), "baseline");
        final var result = Json.object(Json.parse(Files.readString(resultPath, StandardCharsets.UTF_8)), "result");
        final var baselineSchema = intValue(baseline.get("schemaVersion"), "baseline schemaVersion");
        final var resultSchema = intValue(result.get("schemaVersion"), "result schemaVersion");
        if (baselineSchema != 1) throw new UsageException("Unsupported baseline schemaVersion: " + baselineSchema);
        if (resultSchema != 1) throw new UsageException("Unsupported result schemaVersion: " + resultSchema);
        final var reasons = new ArrayList<String>();
        if (!Objects.equals(baseline.get("taskSet"), result.get("taskSet"))) {
            reasons.add("taskSet version or hash differs");
        }
        if (!Objects.equals(baseline.get("cohort"), result.get("cohort"))) {
            reasons.add("cohort differs; comparisons require the same client, model/settings, and toolchain cohort");
        }
        final var resultSummary = summarizeResult(result);
        final var baselineTasks = taskSummaryMap(baseline.get("tasks"));
        final var resultTasks = taskSummaryMap(resultSummary.get("tasks"));
        final var taskFilter = options.value("--task");
        final var comparisons = new ArrayList<Map<String, Object>>();
        for (final var entry : resultTasks.entrySet()) {
            final var key = entry.getKey();
            final var resultTask = entry.getValue();
            if (taskFilter != null && !String.valueOf(resultTask.get("taskId")).equals(taskFilter)) continue;
            final var baselineTask = baselineTasks.get(key);
            if (baselineTask == null) {
                reasons.add("baseline is missing task result " + key);
                continue;
            }
            if (!Objects.equals(baselineTask.get("taskHash"), resultTask.get("taskHash"))) {
                reasons.add("task hash differs for " + resultTask.get("taskId"));
            }
            final var comparison = new LinkedHashMap<String, Object>();
            comparison.put("taskId", resultTask.get("taskId"));
            comparison.put("taskVersion", resultTask.get("taskVersion"));
            comparison.put("taskHash", resultTask.get("taskHash"));
            comparison.put("variant", resultTask.get("variant"));
            comparison.put("baseline", baselineTask);
            comparison.put("result", resultTask);
            comparison.put(
                    "delta",
                    obj(
                            "passRate",
                                    delta(
                                            numberValue(baselineTask.get("passRate")),
                                            numberValue(resultTask.get("passRate"))),
                            "wallClockMillisMedian",
                                    delta(
                                            statsMedian(baselineTask, "wallClockMillis"),
                                            statsMedian(resultTask, "wallClockMillis")),
                            "observedInvocationsMedian",
                                    delta(
                                            statsMedian(baselineTask, "observedInvocations"),
                                            statsMedian(resultTask, "observedInvocations"))));
            comparisons.add(comparison);
        }
        for (final var key : baselineTasks.keySet()) {
            if (!resultTasks.containsKey(key)) reasons.add("result is missing baseline task " + key);
        }
        final var document = obj(
                "schemaVersion", 1L,
                "comparable", reasons.isEmpty(),
                "reasons", reasons,
                "cohort", result.get("cohort"),
                "taskSet", result.get("taskSet"),
                "baseline",
                        obj(
                                "taskSet",
                                baseline.get("taskSet"),
                                "reproductionCommand",
                                baseline.get("reproductionCommand")),
                "result", obj("taskSet", result.get("taskSet")),
                "tasks", comparisons,
                "aggregates",
                        obj(
                                "baseline", baseline.get("aggregates"),
                                "result", result.get("aggregates"),
                                "delta", aggregateDelta(baseline.get("aggregates"), result.get("aggregates"))));
        final var json = Json.write(document) + "\n";
        if (outputPath != null) writeAtomically(outputPath, json);
        System.out.print(json);
        return reasons.isEmpty() ? 0 : 2;
    }

    static Map<String, Map<String, Object>> taskSummaryMap(final Object value) {
        final var map = new LinkedHashMap<String, Map<String, Object>>();
        if (!(value instanceof List<?> list)) return map;
        for (final var element : list) {
            if (!(element instanceof Map<?, ?> raw)) continue;
            final var entry = new LinkedHashMap<String, Object>();
            for (final var field : raw.entrySet()) entry.put(String.valueOf(field.getKey()), field.getValue());
            final var key = String.valueOf(entry.get("taskId")) + "\u0000"
                    + String.valueOf(entry.get("taskVersion")) + "\u0000"
                    + String.valueOf(entry.get("taskHash")) + "\u0000"
                    + String.valueOf(entry.get("variant"));
            map.put(key, entry);
        }
        return map;
    }

    static Double statsMedian(final Map<String, Object> summary, final String key) {
        if (!(summary.get(key) instanceof Map<?, ?> stats)) return null;
        final var median = stats.get("median");
        return median instanceof Number number ? number.doubleValue() : null;
    }

    static Double numberValue(final Object value) {
        return value instanceof Number number ? number.doubleValue() : null;
    }

    static Double delta(final Double baseline, final Double current) {
        if (baseline == null || current == null) return null;
        return current - baseline;
    }

    static Map<String, Object> aggregateDelta(final Object baselineValue, final Object currentValue) {
        final var result = new LinkedHashMap<String, Object>();
        if (!(baselineValue instanceof Map<?, ?> baseline) || !(currentValue instanceof Map<?, ?> current)) {
            result.put("passRate", null);
            result.put("wallClockMillisTotal", null);
            result.put("observedInvocationsTotal", null);
            return result;
        }
        result.put("passRate", delta(numberValue(baseline.get("passRate")), numberValue(current.get("passRate"))));
        result.put(
                "wallClockMillisTotal",
                delta(
                        numberValue(baseline.get("wallClockMillisTotal")),
                        numberValue(current.get("wallClockMillisTotal"))));
        result.put(
                "observedInvocationsTotal",
                delta(
                        numberValue(baseline.get("observedInvocationsTotal")),
                        numberValue(current.get("observedInvocationsTotal"))));
        result.put("outcomes", current.get("outcomes"));
        return result;
    }

    static void writeAtomically(final Path destination, final String content) throws IOException {
        final var target = destination.toAbsolutePath().normalize();
        final var parent = target.getParent();
        if (parent != null) Files.createDirectories(parent);
        final var temporary =
                Files.createTempFile(parent == null ? Path.of(".") : parent, ".zeron-agent-eval-", ".json");
        try {
            Files.writeString(temporary, content, StandardCharsets.UTF_8);
            try {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (final AtomicMoveNotSupportedException exception) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // JSON helpers
    // ---------------------------------------------------------------------------------------------

    static Map<String, Object> obj(final Object... pairs) {
        if (pairs.length % 2 != 0) throw new IllegalArgumentException("obj() needs key/value pairs");
        final var map = new LinkedHashMap<String, Object>();
        for (var index = 0; index < pairs.length; index += 2) {
            map.put((String) pairs[index], pairs[index + 1]);
        }
        return map;
    }

    static final class JsonException extends RuntimeException {
        JsonException(final String message) {
            super(message);
        }
    }

    static final class Json {
        private final String text;
        private int index;

        private Json(final String text) {
            this.text = text;
        }

        static Object parse(final String text) {
            final var parser = new Json(text);
            parser.skipWhitespace();
            final var value = parser.parseValue();
            parser.skipWhitespace();
            if (parser.index != text.length()) parser.error("unexpected trailing content");
            return value;
        }

        static Map<String, Object> object(final Object value, final String context) {
            if (!(value instanceof Map<?, ?> map)) {
                throw new UsageException(context + " must be a JSON object.");
            }
            final var result = new LinkedHashMap<String, Object>();
            for (final var entry : map.entrySet()) {
                result.put(String.valueOf(entry.getKey()), entry.getValue());
            }
            return result;
        }

        static List<?> array(final Object value, final String context) {
            if (!(value instanceof List<?> list)) {
                throw new UsageException(context + " must be a JSON array.");
            }
            return list;
        }

        private void error(final String message) {
            throw new JsonException(message + " at character " + index);
        }

        private void skipWhitespace() {
            while (index < text.length()) {
                final char character = text.charAt(index);
                if (character == ' ' || character == '\n' || character == '\r' || character == '\t') {
                    index++;
                } else {
                    break;
                }
            }
        }

        private Object parseValue() {
            skipWhitespace();
            if (index >= text.length()) error("unexpected end of JSON");
            final char character = text.charAt(index);
            return switch (character) {
                case '{' -> parseObject();
                case '[' -> parseArray();
                case '"' -> parseString();
                case 't' -> parseLiteral("true", Boolean.TRUE);
                case 'f' -> parseLiteral("false", Boolean.FALSE);
                case 'n' -> parseLiteral("null", null);
                default -> {
                    if (character == '-' || (character >= '0' && character <= '9')) {
                        yield parseNumber();
                    }
                    error("unexpected character '" + character + "'");
                    yield null;
                }
            };
        }

        private Object parseLiteral(final String literal, final Object value) {
            if (!text.startsWith(literal, index)) error("expected " + literal);
            index += literal.length();
            return value;
        }

        private Map<String, Object> parseObject() {
            expect('{');
            final var map = new LinkedHashMap<String, Object>();
            skipWhitespace();
            if (peek('}')) {
                index++;
                return map;
            }
            while (true) {
                skipWhitespace();
                if (!peek('"')) error("expected string object key");
                final var key = parseString();
                skipWhitespace();
                expect(':');
                final var value = parseValue();
                map.put(key, value);
                skipWhitespace();
                if (peek(',')) {
                    index++;
                    continue;
                }
                expect('}');
                return map;
            }
        }

        private List<Object> parseArray() {
            expect('[');
            final var list = new ArrayList<Object>();
            skipWhitespace();
            if (peek(']')) {
                index++;
                return list;
            }
            while (true) {
                list.add(parseValue());
                skipWhitespace();
                if (peek(',')) {
                    index++;
                    continue;
                }
                expect(']');
                return list;
            }
        }

        private String parseString() {
            expect('"');
            final var builder = new StringBuilder();
            while (index < text.length()) {
                final char character = text.charAt(index++);
                if (character == '"') return builder.toString();
                if (character == '\\') {
                    if (index >= text.length()) error("unterminated escape");
                    final char escaped = text.charAt(index++);
                    switch (escaped) {
                        case '"' -> builder.append('"');
                        case '\\' -> builder.append('\\');
                        case '/' -> builder.append('/');
                        case 'b' -> builder.append('\b');
                        case 'f' -> builder.append('\f');
                        case 'n' -> builder.append('\n');
                        case 'r' -> builder.append('\r');
                        case 't' -> builder.append('\t');
                        case 'u' -> {
                            if (index + 4 > text.length()) error("short unicode escape");
                            final var hex = text.substring(index, index + 4);
                            try {
                                builder.append((char) Integer.parseInt(hex, 16));
                            } catch (final NumberFormatException exception) {
                                error("invalid unicode escape");
                            }
                            index += 4;
                        }
                        default -> error("invalid escape \\" + escaped);
                    }
                } else {
                    if (character < 0x20) error("control character in string");
                    builder.append(character);
                }
            }
            error("unterminated string");
            return "";
        }

        private Object parseNumber() {
            final var start = index;
            if (peek('-')) index++;
            while (index < text.length() && Character.isDigit(text.charAt(index))) index++;
            var floating = false;
            if (peek('.')) {
                floating = true;
                index++;
                while (index < text.length() && Character.isDigit(text.charAt(index))) index++;
            }
            if (index < text.length() && (text.charAt(index) == 'e' || text.charAt(index) == 'E')) {
                floating = true;
                index++;
                if (index < text.length() && (text.charAt(index) == '+' || text.charAt(index) == '-')) {
                    index++;
                }
                while (index < text.length() && Character.isDigit(text.charAt(index))) index++;
            }
            final var raw = text.substring(start, index);
            try {
                return floating ? (Object) Double.parseDouble(raw) : (Object) Long.parseLong(raw);
            } catch (final NumberFormatException exception) {
                error("invalid number '" + raw + "'");
                return null;
            }
        }

        private boolean peek(final char character) {
            return index < text.length() && text.charAt(index) == character;
        }

        private void expect(final char character) {
            if (!peek(character)) error("expected '" + character + "'");
            index++;
        }

        static String write(final Object value) {
            final var builder = new StringBuilder();
            writeValue(builder, value, 0);
            return builder.toString();
        }

        private static void writeValue(final StringBuilder builder, final Object value, final int indent) {
            if (value == null) {
                builder.append("null");
            } else if (value instanceof String string) {
                writeString(builder, string);
            } else if (value instanceof Boolean bool) {
                builder.append(bool);
            } else if (value instanceof Path path) {
                writeString(builder, path.toString().replace('\\', '/'));
            } else if (value instanceof Number number) {
                if (number instanceof Double || number instanceof Float) {
                    final double doubleValue = number.doubleValue();
                    if (!Double.isFinite(doubleValue)) {
                        builder.append("null");
                    } else if (doubleValue == Math.rint(doubleValue) && Math.abs(doubleValue) < 1e15) {
                        builder.append((long) doubleValue);
                    } else {
                        builder.append(doubleValue);
                    }
                } else {
                    builder.append(number);
                }
            } else if (value instanceof Map<?, ?> map) {
                if (map.isEmpty()) {
                    builder.append("{}");
                    return;
                }
                builder.append("{\n");
                final var entries = map.entrySet().stream()
                        .map(entry -> new java.util.AbstractMap.SimpleEntry<>(
                                String.valueOf(entry.getKey()), entry.getValue()))
                        .toList();
                for (var index = 0; index < entries.size(); index++) {
                    final var entry = entries.get(index);
                    indent(builder, indent + 2);
                    writeString(builder, entry.getKey());
                    builder.append(": ");
                    writeValue(builder, entry.getValue(), indent + 2);
                    if (index + 1 < entries.size()) builder.append(',');
                    builder.append('\n');
                }
                indent(builder, indent);
                builder.append('}');
            } else if (value instanceof Iterable<?> iterable) {
                final var items = new ArrayList<Object>();
                for (final var item : iterable) items.add(item);
                if (items.isEmpty()) {
                    builder.append("[]");
                    return;
                }
                builder.append("[\n");
                for (var index = 0; index < items.size(); index++) {
                    indent(builder, indent + 2);
                    writeValue(builder, items.get(index), indent + 2);
                    if (index + 1 < items.size()) builder.append(',');
                    builder.append('\n');
                }
                indent(builder, indent);
                builder.append(']');
            } else {
                writeString(builder, String.valueOf(value));
            }
        }

        private static void indent(final StringBuilder builder, final int count) {
            builder.append(" ".repeat(Math.max(0, count)));
        }

        private static void writeString(final StringBuilder builder, final String value) {
            builder.append('"');
            for (var index = 0; index < value.length(); index++) {
                final char character = value.charAt(index);
                switch (character) {
                    case '"' -> builder.append("\\\"");
                    case '\\' -> builder.append("\\\\");
                    case '\n' -> builder.append("\\n");
                    case '\r' -> builder.append("\\r");
                    case '\t' -> builder.append("\\t");
                    case '\b' -> builder.append("\\b");
                    case '\f' -> builder.append("\\f");
                    default -> {
                        if (character < 0x20) {
                            builder.append(String.format("\\u%04x", (int) character));
                        } else {
                            builder.append(character);
                        }
                    }
                }
            }
            builder.append('"');
        }
    }
}
