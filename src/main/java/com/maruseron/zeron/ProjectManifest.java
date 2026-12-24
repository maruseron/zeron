package com.maruseron.zeron;

import com.maruseron.zeron.compile.CompilationOptions;
import com.maruseron.zeron.diagnostic.DiagnosticCode;
import com.maruseron.zeron.diagnostic.LintConfiguration;
import com.maruseron.zeron.diagnostic.LintGroup;
import com.maruseron.zeron.diagnostic.LintLevel;
import com.maruseron.zeron.diagnostic.LintRegistry;
import org.tomlj.Toml;
import org.tomlj.TomlArray;
import org.tomlj.TomlParseResult;
import org.tomlj.TomlTable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

record ProjectManifest(List<Path> sourceRoots,
                       List<Path> testRoots,
                       Path entry,
                       Path outputDirectory,
                       StandardLibraryMode standardLibraryMode,
                       List<Path> libraryRoots,
                       List<Path> javaClassPathRoots,
                       List<Path> javaSourceRoots,
                       List<Path> javaBuildSourceRoots,
                       boolean denyWarnings,
                       LintConfiguration lints,
                       CompilationOptions compilationOptions,
                       Optional<String> defaultTargetName,
                       Map<String, ProjectTarget> targets,
                       Optional<ProjectTarget> implicitTarget) {
    private static final Set<String> TOP_LEVEL_KEYS =
            Set.of("project", "platform", "dependencies", "build", "lints", "targets");
    private static final Set<String> PROJECT_KEYS =
            Set.of("entry", "source-roots", "test-roots", "output", "default-target");
    private static final Set<String> PLATFORM_KEYS = Set.of("stdlib");
    private static final Set<String> DEPENDENCY_KEYS =
            Set.of("zeron-libraries", "java-classpath", "java-sources", "java-build-sources");
    private static final Set<String> BUILD_KEYS = Set.of("deny-warnings", "match-dispatch");
    private static final Set<String> LINT_KEYS =
            Set.of("correctness", "stylistic", "pedantic", "rules");
    private static final Set<String> TARGET_KEYS = Set.of("entry", "output", "deny-warnings", "kind",
            "compile-failure-roots", "lints");
    enum TargetKind { APPLICATION, TEST }
    private static final Pattern TARGET_NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_-]*");

    record ProjectTarget(String name,
                         Path entry,
                         Path outputDirectory,
                         boolean denyWarnings,
                         boolean implicit,
                         TargetKind kind,
                         List<Path> compileFailureRoots,
                         LintConfiguration lints) {
        ProjectTarget {
            if (name == null) name = "";
            compileFailureRoots = List.copyOf(compileFailureRoots);
            if (lints == null) lints = LintConfiguration.EMPTY;
        }

        ProjectTarget(final String name, final Path entry, final Path outputDirectory,
                      final boolean denyWarnings, final boolean implicit, final TargetKind kind) {
            this(name, entry, outputDirectory, denyWarnings, implicit, kind, List.of(),
                    LintConfiguration.EMPTY);
        }

        ProjectTarget(final String name, final Path entry, final Path outputDirectory,
                      final boolean denyWarnings, final boolean implicit, final TargetKind kind,
                      final List<Path> compileFailureRoots) {
            this(name, entry, outputDirectory, denyWarnings, implicit, kind, compileFailureRoots,
                    LintConfiguration.EMPTY);
        }

        public String displayName() {
            return implicit ? "implicit project target" : name;
        }
    }

    ProjectManifest {
        sourceRoots = List.copyOf(sourceRoots);
        testRoots = List.copyOf(testRoots);
        libraryRoots = List.copyOf(libraryRoots);
        javaClassPathRoots = List.copyOf(javaClassPathRoots);
        javaSourceRoots = List.copyOf(javaSourceRoots);
        javaBuildSourceRoots = List.copyOf(javaBuildSourceRoots);
        targets = Map.copyOf(targets);
        implicitTarget = implicitTarget == null ? Optional.empty() : implicitTarget;
    }

    static ProjectManifest load(final Path path) throws IOException {
        final var absolutePath = path.toAbsolutePath().normalize();
        final TomlParseResult document = Toml.parse(absolutePath);
        if (document.hasErrors()) {
            throw new IllegalArgumentException("Invalid project manifest " + absolutePath + ":\n"
                    + String.join("\n", document.errors().stream().map(Object::toString).toList()));
        }
        requireKeys(document, TOP_LEVEL_KEYS, "manifest");
        final var project = requireTable(document, "project", "manifest");
        requireKeys(project, PROJECT_KEYS, "[project]");

        final var baseDirectory = absolutePath.getParent();
        if (baseDirectory == null) {
            throw new IllegalArgumentException("Project manifest must have a parent directory: " + absolutePath);
        }
        final var sourceRoots = resolvePaths(baseDirectory,
                requireStringArray(project, "source-roots", "[project]"));
        if (sourceRoots.isEmpty()) {
            throw new IllegalArgumentException("[project].source-roots must contain at least one directory.");
        }
        final var testRoots = resolvePaths(baseDirectory,
                project.contains("test-roots")
                        ? optionalStringArray(project, "test-roots", "[project]")
                        : List.of("tests"));
        if (project.contains("test-roots") && testRoots.isEmpty()) {
            throw new IllegalArgumentException("[project].test-roots must contain at least one directory.");
        }
        for (final var testRoot : testRoots) {
            final var normalizedTest = testRoot.toAbsolutePath().normalize();
            if (sourceRoots.stream().map(root -> root.toAbsolutePath().normalize())
                    .anyMatch(source -> source.startsWith(normalizedTest)
                            || normalizedTest.startsWith(source))) {
                throw new IllegalArgumentException("Test root " + testRoot
                        + " must not overlap a project source root.");
            }
        }
        final var configuredEntry = optionalPath(baseDirectory, project, "entry", "[project]");
        final var outputDirectory = resolvePath(baseDirectory,
                optionalString(project, "output", "dist", "[project]"));
        final var defaultTargetName = optionalStringOptional(project, "default-target", "[project]");

        final var build = optionalTable(document, "build");
        if (build != null) requireKeys(build, BUILD_KEYS, "[build]");
        final var denyWarnings = build != null
                && optionalBoolean(build, "deny-warnings", false, "[build]");
        final var compilationOptions = build != null
                ? new CompilationOptions(CompilationOptions.MatchDispatchMode.parse(
                        optionalString(build, "match-dispatch", "auto", "[build]")))
                : CompilationOptions.DEFAULT;
        final var lints = parseLints(document, "lints", "[lints]");

        final var platform = optionalTable(document, "platform");
        if (platform != null) requireKeys(platform, PLATFORM_KEYS, "[platform]");
        final StandardLibraryMode standardLibraryMode;
        if (platform == null || !platform.contains("stdlib")) {
            standardLibraryMode = StandardLibraryMode.DEFAULT;
        } else {
            final var stdlib = requireString(platform, "stdlib", "[platform]");
            standardLibraryMode = switch (stdlib) {
                case "source" -> StandardLibraryMode.SOURCE;
                case "compiled" -> StandardLibraryMode.COMPILED;
                default -> throw new IllegalArgumentException(
                        "[platform].stdlib must be 'source' or 'compiled'.");
            };
        }

        final var dependencies = optionalTable(document, "dependencies");
        if (dependencies != null) requireKeys(dependencies, DEPENDENCY_KEYS, "[dependencies]");
        final var libraryRoots = resolvePaths(baseDirectory, dependencies == null
                ? List.of() : optionalStringArray(dependencies, "zeron-libraries", "[dependencies]"));
        final var javaClassPathRoots = resolvePaths(baseDirectory, dependencies == null
                ? List.of() : optionalStringArray(dependencies, "java-classpath", "[dependencies]"));
        final var javaSourceRoots = resolvePaths(baseDirectory, dependencies == null
                ? List.of() : optionalStringArray(dependencies, "java-sources", "[dependencies]"));
        final var javaBuildSourceRoots = resolvePaths(baseDirectory, dependencies == null
                ? List.of() : optionalStringArray(dependencies, "java-build-sources", "[dependencies]"));

        final var targets = new LinkedHashMap<String, ProjectTarget>();
        final var targetTable = optionalTable(document, "targets");
        if (targetTable != null) {
            for (final var name : targetTable.keySet().stream().sorted().toList()) {
                if (!TARGET_NAME.matcher(name).matches()) {
                    throw new IllegalArgumentException("Invalid target name '" + name
                            + "': target names must match [A-Za-z][A-Za-z0-9_-]*.");
                }
                final var rawTarget = targetTable.get(name);
                if (!(rawTarget instanceof TomlTable table)) {
                    throw new IllegalArgumentException("[targets." + name + "] must be a TOML table.");
                }
                requireKeys(table, TARGET_KEYS, "[targets." + name + "]");
                final var targetKind = switch (optionalString(table, "kind", "application",
                        "[targets." + name + "]")) {
                    case "application" -> TargetKind.APPLICATION;
                    case "test" -> TargetKind.TEST;
                    default -> throw new IllegalArgumentException("[targets." + name
                            + "].kind must be 'application' or 'test'.");
                };
                final Path targetEntry;
                if (targetKind == TargetKind.TEST) {
                    if (table.contains("entry")) {
                        throw new IllegalArgumentException("[targets." + name
                                + "] must not declare entry for a test target.");
                    }
                    if (testRoots.isEmpty()) {
                        throw new IllegalArgumentException("[targets." + name
                                + "] requires at least one test root.");
                    }
                    targetEntry = null;
                } else {
                    targetEntry = optionalPath(baseDirectory, table, "entry",
                            configuredEntry.orElse(null), "[targets." + name + "]");
                    if (targetEntry == null) {
                        throw new IllegalArgumentException("[targets." + name
                                + "].entry is required when [project].entry is omitted.");
                    }
                }
                final var targetOutput = optionalPath(baseDirectory, table, "output",
                        outputDirectory.resolve(name), "[targets." + name + "]");
                final var targetDenyWarnings = optionalBoolean(table, "deny-warnings",
                        denyWarnings, "[targets." + name + "]");
                final var targetLints = parseLints(table, "lints", "[targets." + name + ".lints]");
                final var compileFailureRoots = resolvePaths(baseDirectory,
                        optionalStringArray(table, "compile-failure-roots",
                                "[targets." + name + "]"));
                if (!compileFailureRoots.isEmpty() && targetKind != TargetKind.TEST) {
                    throw new IllegalArgumentException("[targets." + name
                            + "].compile-failure-roots is only valid on a test target.");
                }
                for (final var fixtureRoot : compileFailureRoots) {
                    final var normalizedFixture = fixtureRoot.toAbsolutePath().normalize();
                    if (sourceRoots.stream().map(root -> root.toAbsolutePath().normalize())
                            .anyMatch(source -> normalizedFixture.startsWith(source)
                                    || source.startsWith(normalizedFixture))) {
                        throw new IllegalArgumentException("Compile-failure root " + fixtureRoot
                                + " must not overlap a project source root.");
                    }
                }
                targets.put(name, new ProjectTarget(name, targetEntry, targetOutput,
                        targetDenyWarnings, false, targetKind, compileFailureRoots, targetLints));
            }
        }
        if (defaultTargetName.isPresent() && !targets.containsKey(defaultTargetName.get())) {
            throw new IllegalArgumentException("[project].default-target must name a [targets.<name>] entry: "
                    + defaultTargetName.get());
        }
        final Optional<ProjectTarget> implicitTarget = configuredEntry
                .map(targetEntry -> new ProjectTarget("", targetEntry, outputDirectory, denyWarnings,
                        true, TargetKind.APPLICATION, List.of(), lints));
        if (implicitTarget.isEmpty() && defaultTargetName.isEmpty()
                && testRoots.isEmpty()
                && targets.values().stream().noneMatch(target -> target.kind() == TargetKind.TEST)) {
            throw new IllegalArgumentException(
                    "[project].entry is required when no default target is configured.");
        }

        final var effectiveTargets = new ArrayList<ProjectTarget>();
        implicitTarget.ifPresent(effectiveTargets::add);
        targets.values().stream().sorted(java.util.Comparator.comparing(ProjectTarget::name))
                .forEach(effectiveTargets::add);
        final var outputs = new LinkedHashMap<Path, String>();
        for (final var target : effectiveTargets) {
            final var key = target.outputDirectory().toAbsolutePath().normalize();
            final var previous = outputs.putIfAbsent(key, target.displayName());
            if (previous != null) {
                throw new IllegalArgumentException("Effective targets " + previous + " and "
                        + target.displayName() + " share output directory " + key + ".");
            }
        }
        for (final var target : effectiveTargets) {
            if (target.kind() == TargetKind.APPLICATION) validateTargetEntry(sourceRoots, target);
        }
        final var targetOutputs = new ArrayList<Path>();
        for (final var target : effectiveTargets) targetOutputs.add(target.outputDirectory());
        if (targets.values().stream().noneMatch(target -> target.kind() == TargetKind.TEST)) {
            targetOutputs.add(outputDirectory.resolve("test"));
        }
        for (final var javaBuildRoot : javaBuildSourceRoots) {
            if (!Files.isDirectory(javaBuildRoot)) {
                throw new IllegalArgumentException(
                        "[dependencies].java-build-sources entry is not a directory: " + javaBuildRoot);
            }
            final var normalizedRoot = javaBuildRoot.toAbsolutePath().normalize();
            for (final var targetOutput : targetOutputs) {
                final var normalizedOutput = targetOutput.toAbsolutePath().normalize();
                if (normalizedRoot.startsWith(normalizedOutput)
                        || normalizedOutput.startsWith(normalizedRoot)) {
                    throw new IllegalArgumentException("Java build source root " + javaBuildRoot
                            + " must not overlap target output directory " + targetOutput + ".");
                }
            }
        }

        final var selectedEntry = defaultTargetName
                .map(targets::get)
                .map(ProjectTarget::entry)
                .or(() -> implicitTarget.map(ProjectTarget::entry))
                .orElse(null);
        return new ProjectManifest(sourceRoots, testRoots, selectedEntry, outputDirectory,
                standardLibraryMode, libraryRoots, javaClassPathRoots, javaSourceRoots,
                javaBuildSourceRoots, denyWarnings, lints, compilationOptions, defaultTargetName,
                targets, implicitTarget);
    }

    ProjectTarget selectTarget(final Optional<String> requestedName) {
        if (requestedName.isPresent()) {
            final var requested = requestedName.get();
            final var target = targets.get(requested);
            if (target == null) {
                throw new IllegalArgumentException("Unknown target '" + requested
                        + "'. Available targets: " + availableTargetNames() + ".");
            }
            return target;
        }
        if (defaultTargetName.isPresent()) return targets.get(defaultTargetName.get());
        return implicitTarget.orElseThrow(() -> new IllegalArgumentException(
                "No implicit project target is configured and no default target is set."));
    }

    ProjectTarget selectTestTarget(final Optional<String> requestedName) {
        if (requestedName.isPresent()) {
            final var requested = requestedName.get();
            final var target = targets.get(requested);
            if (target == null) {
                throw new IllegalArgumentException("Unknown target '" + requested
                        + "'. Available targets: " + availableTargetNames() + ".");
            }
            if (target.kind() != TargetKind.TEST) {
                throw new IllegalArgumentException("Target '" + requested
                        + "' is not a test target.");
            }
            return target;
        }
        if (defaultTargetName.isPresent()
                && targets.get(defaultTargetName.get()).kind() == TargetKind.TEST) {
            return targets.get(defaultTargetName.get());
        }
        final var testTargets = targets.values().stream()
                .filter(target -> target.kind() == TargetKind.TEST)
                .sorted(java.util.Comparator.comparing(ProjectTarget::name)).toList();
        if (testTargets.size() == 1) return testTargets.getFirst();
        if (testTargets.size() > 1) {
            throw new IllegalArgumentException("Several test targets exist; select one: "
                    + String.join(", ", testTargets.stream().map(ProjectTarget::name).toList()) + ".");
        }
        return new ProjectTarget("", null, outputDirectory.resolve("test"), denyWarnings,
                false, TargetKind.TEST, List.of(), lints);
    }

    List<ProjectTarget> effectiveTargets() {
        final var effective = new ArrayList<ProjectTarget>();
        implicitTarget.ifPresent(effective::add);
        targets.values().stream().sorted(java.util.Comparator.comparing(ProjectTarget::name))
                .forEach(effective::add);
        return List.copyOf(effective);
    }

    List<Path> targetOutputDirectories() {
        final var outputs = new ArrayList<Path>();
        for (final var target : effectiveTargets()) outputs.add(target.outputDirectory());
        if (targets.values().stream().noneMatch(target -> target.kind() == TargetKind.TEST)) {
            outputs.add(outputDirectory.resolve("test"));
        }
        return List.copyOf(outputs);
    }

    private String availableTargetNames() {
        if (targets.isEmpty()) return "(none)";
        return String.join(", ", targets.keySet().stream().sorted().toList());
    }

    private static void validateTargetEntry(final List<Path> sourceRoots, final ProjectTarget target) {
        if (target.entry() == null) return;
        final var fileName = target.entry().getFileName();
        if (fileName == null || !fileName.toString().endsWith(".zn")) {
            throw new IllegalArgumentException("Target " + target.displayName()
                    + " entry source must have a .zn extension: " + target.entry());
        }
        final var absoluteEntry = target.entry().toAbsolutePath().normalize();
        if (sourceRoots.stream()
                .map(root -> root.toAbsolutePath().normalize())
                .noneMatch(absoluteEntry::startsWith)) {
            throw new IllegalArgumentException("Target " + target.displayName()
                    + " entry source must be under a configured source root: " + target.entry());
        }
    }

    private static LintConfiguration parseLints(final TomlTable parent,
                                                final String key,
                                                final String label) {
        if (!parent.contains(key)) return LintConfiguration.EMPTY;
        final var raw = parent.get(key);
        if (!(raw instanceof TomlTable table)) {
            throw new IllegalArgumentException(label + " must be a TOML table.");
        }
        return parseLintTable(table, label);
    }

    private static LintConfiguration parseLintTable(final TomlTable table, final String label) {
        requireKeys(table, LINT_KEYS, label);
        final var builder = LintConfiguration.builder();
        for (final var group : LintGroup.values()) {
            final var key = group.manifestName();
            if (table.contains(key)) {
                builder.group(group, parseLintLevel(table, key, label));
            }
        }
        if (table.contains("rules")) {
            final var rawRules = table.get("rules");
            if (!(rawRules instanceof TomlTable rules)) {
                throw new IllegalArgumentException(label + ".rules must be a TOML table.");
            }
            for (final var key : rules.keySet().stream().sorted().toList()) {
                if (!key.matches("ZR[0-9]{4}")) {
                    throw new IllegalArgumentException("Unknown lint code '" + key + "' in "
                            + label + ".rules.");
                }
                final var code = new DiagnosticCode(key);
                if (!LintRegistry.isLint(code)) {
                    throw new IllegalArgumentException("Unknown lint code '" + key + "' in "
                            + label + ".rules.");
                }
                builder.rule(code, parseLintLevel(rules, key, label + ".rules"));
            }
        }
        return builder.build();
    }

    private static LintLevel parseLintLevel(final TomlTable table,
                                            final String key,
                                            final String context) {
        final var raw = table.get(key);
        if (!(raw instanceof String value)) {
            throw new IllegalArgumentException(context + "." + key
                    + " must be a string level: allow, warn, or deny.");
        }
        return LintLevel.fromManifestName(value).orElseThrow(() ->
                new IllegalArgumentException("Unknown lint level '" + value + "' in "
                        + context + "." + key + "; use allow, warn, or deny."));
    }

    private static Path resolvePath(final Path baseDirectory, final String value) {
        final var path = Path.of(value);
        return (path.isAbsolute() ? path : baseDirectory.resolve(path)).normalize();
    }

    private static List<Path> resolvePaths(final Path baseDirectory, final List<String> values) {
        return values.stream().map(value -> resolvePath(baseDirectory, value)).toList();
    }

    private static Optional<Path> optionalPath(final Path baseDirectory,
                                               final TomlTable table,
                                               final String key,
                                               final String context) {
        final var raw = table.get(key);
        if (raw == null) return Optional.empty();
        if (!(raw instanceof String value) || value.isBlank()) {
            throw new IllegalArgumentException(context + "." + key + " must be a non-empty string.");
        }
        return Optional.of(resolvePath(baseDirectory, value));
    }

    private static Path optionalPath(final Path baseDirectory,
                                     final TomlTable table,
                                     final String key,
                                     final Path defaultValue,
                                     final String context) {
        return optionalPath(baseDirectory, table, key, context).orElse(defaultValue);
    }

    private static TomlTable requireTable(final TomlTable parent, final String key, final String context) {
        final var value = parent.get(key);
        if (!(value instanceof TomlTable table)) {
            throw new IllegalArgumentException(context + " must contain a [" + key + "] table.");
        }
        return table;
    }

    private static TomlTable optionalTable(final TomlTable parent, final String key) {
        if (!parent.contains(key)) return null;
        final var value = parent.get(key);
        if (!(value instanceof TomlTable table)) {
            throw new IllegalArgumentException("[" + key + "] must be a TOML table.");
        }
        return table;
    }

    private static void requireKeys(final TomlTable table, final Set<String> allowed, final String context) {
        final var unknownKeys = table.keySet().stream()
                .filter(key -> !allowed.contains(key))
                .sorted()
                .toList();
        if (!unknownKeys.isEmpty()) {
            throw new IllegalArgumentException("Unknown key(s) in " + context + ": "
                    + String.join(", ", unknownKeys));
        }
    }

    private static String requireString(final TomlTable table, final String key, final String context) {
        final var rawValue = table.get(key);
        if (!(rawValue instanceof String value) || value.isBlank()) {
            throw new IllegalArgumentException(context + "." + key + " must be a non-empty string.");
        }
        return value;
    }

    private static String optionalString(final TomlTable table,
                                         final String key,
                                         final String defaultValue,
                                         final String context) {
        if (!table.contains(key)) return defaultValue;
        return requireString(table, key, context);
    }

    private static Optional<String> optionalStringOptional(final TomlTable table,
                                                           final String key,
                                                           final String context) {
        return table.contains(key) ? Optional.of(requireString(table, key, context)) : Optional.empty();
    }

    private static boolean optionalBoolean(final TomlTable table,
                                           final String key,
                                           final boolean defaultValue,
                                           final String context) {
        if (!table.contains(key)) return defaultValue;
        final var raw = table.get(key);
        if (!(raw instanceof Boolean value)) {
            throw new IllegalArgumentException(context + "." + key + " must be a boolean.");
        }
        return value;
    }

    private static List<String> requireStringArray(final TomlTable table,
                                                  final String key,
                                                  final String context) {
        if (!table.contains(key)) {
            throw new IllegalArgumentException(context + "." + key + " must be an array of strings.");
        }
        return stringArray(table, key, context);
    }

    private static List<String> optionalStringArray(final TomlTable table,
                                                    final String key,
                                                    final String context) {
        return table.contains(key) ? stringArray(table, key, context) : List.of();
    }

    private static List<String> stringArray(final TomlTable table, final String key, final String context) {
        final var rawValue = table.get(key);
        if (!(rawValue instanceof TomlArray array)) {
            throw new IllegalArgumentException(context + "." + key + " must be an array of strings.");
        }
        final var values = new ArrayList<String>();
        for (var index = 0; index < array.size(); index++) {
            final var rawItem = array.get(index);
            if (!(rawItem instanceof String value) || value.isBlank()) {
                throw new IllegalArgumentException(context + "." + key
                        + " must contain only non-empty strings.");
            }
            values.add(value);
        }
        return List.copyOf(values);
    }
}
