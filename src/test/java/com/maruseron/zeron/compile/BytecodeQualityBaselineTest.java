package com.maruseron.zeron.compile;

import com.maruseron.zeron.TestPaths;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.domain.ZeronLibraryIndex;
import com.maruseron.zeron.scan.Scanner;
import org.junit.Test;

import java.io.IOException;
import java.io.StringReader;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.TypeCheckInstruction;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.NewReferenceArrayInstruction;
import java.lang.classfile.instruction.StackInstruction;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/// ZEP-0095 stage 1: the committed bytecode-quality corpus and generated matrix variants are
/// compiled in source and compiled standard-library modes, measured, linked without class
/// initialization, and compared against the committed non-regression baseline.
public final class BytecodeQualityBaselineTest {
    private static final Path FIXTURES = TestPaths.projectFile("src", "test", "fixtures",
            "bytecode-quality");
    private static final Path BASELINE = FIXTURES.resolve("baseline.properties");
    private static final List<String> CORPUS = List.of("minimal", "collections", "lambdas");
    private static final List<String> MODES = List.of("source", "compiled");
    private static final String MATRIX_MANIFEST = "matrix.tsv";
    private static final int HARNESS_VERSION = 2;

    private record Mode(String name, List<ZeronLibraryIndex> libraries,
                        boolean bundleStandardLibrarySources, Path libraryDirectory) {}

    private record MatrixVariant(String name, String template, Map<String, String> substitutions) {}

    @Test
    public void corpusStaysWithinTheCommittedBaselineAndEveryClassLinks() throws Exception {
        final var update = Boolean.getBoolean("zeron.bytecode.baseline.update");
        final var baseline = update ? new LinkedHashMap<String, Long>() : readBaseline();
        final var measured = new LinkedHashMap<String, Long>();
        final var stdlibOutput = Files.createTempDirectory(Path.of("target"),
                "zeron-bytecode-stdlib-");
        final var generatedRoot = Files.createTempDirectory(Path.of("target"),
                "zeron-bytecode-matrix-");
        try {
            final var stdlibCompiler = CompilationService.forStandardLibrary(stdlibOutput);
            stdlibCompiler.resolve();
            stdlibCompiler.compile();
            final var stdlibIndex = ZeronLibraryIndex.readFromDirectory(stdlibOutput);
            final var compiledMode = new Mode("compiled", List.of(stdlibIndex), false, stdlibOutput);
            final var sourceMode = new Mode("source", List.of(), true, null);
            final var modes = List.of(sourceMode, compiledMode);

            for (final var fixture : CORPUS) {
                for (final var mode : modes) {
                    final var output = Files.createTempDirectory(Path.of("target"),
                            "zeron-bytecode-quality-" + fixture + "-");
                    try {
                        final var sourcePath = FIXTURES.resolve(fixture + ".zn");
                        final var source = Files.readString(sourcePath);
                        final var metrics = compileAndMeasure(sourcePath.toString(), source,
                                mode, output);
                        record(mode.name(), fixture, metrics, measured);
                        if (!update) {
                            assertWithinBaseline(mode.name(), fixture, metrics, baseline);
                        }
                    } finally {
                        deleteTree(output);
                    }
                }
            }

            final var variants = readMatrixManifest();
            for (final var variant : variants.values()) {
                final var sourceFile = generatedRoot.resolve(variant.name() + ".zn");
                final var source = generateSource(variant);
                Files.writeString(sourceFile, source, StandardCharsets.UTF_8);
                for (final var mode : modes) {
                    final var output = Files.createTempDirectory(Path.of("target"),
                            "zeron-bytecode-matrix-output-");
                    try {
                        final var metrics = compileAndMeasure(variant.name() + ".zn", source,
                                mode, output);
                        record(mode.name(), variant.name(), metrics, measured);
                        if (!update) {
                            assertWithinBaseline(mode.name(), variant.name(), metrics, baseline);
                        }
                    } finally {
                        deleteTree(output);
                    }
                }
            }

            if (update) {
                writeBaseline(measured);
                return;
            }
            for (final var mode : MODES) {
                for (final var fixture : CORPUS) {
                    assertTrue("Baseline has no " + mode + " measurements for " + fixture,
                            baseline.keySet().stream().anyMatch(
                                    key -> key.startsWith(mode + "." + fixture + ".")));
                }
                for (final var variant : variants.keySet()) {
                    assertTrue("Baseline has no " + mode + " measurements for " + variant,
                            baseline.keySet().stream().anyMatch(
                                    key -> key.startsWith(mode + "." + variant + ".")));
                }
            }

            for (final var mode : modes) {
                final var first = Files.createTempDirectory(Path.of("target"),
                        "zeron-bytecode-determinism-a-");
                final var second = Files.createTempDirectory(Path.of("target"),
                        "zeron-bytecode-determinism-b-");
                try {
                    final var sourcePath = FIXTURES.resolve("minimal.zn");
                    final var source = Files.readString(sourcePath);
                    compile(sourcePath.toString(), source, mode, first);
                    compile(sourcePath.toString(), source, mode, second);
                    assertEquals("non-deterministic " + mode.name() + " output",
                            classFiles(first), classFiles(second));
                } finally {
                    deleteTree(first);
                    deleteTree(second);
                }
            }
            final var matrixVariant = variants.get("matrix-numeric-int");
            if (matrixVariant != null) {
                final var source = generateSource(matrixVariant);
                final var first = Files.createTempDirectory(Path.of("target"),
                        "zeron-bytecode-matrix-determinism-a-");
                final var second = Files.createTempDirectory(Path.of("target"),
                        "zeron-bytecode-matrix-determinism-b-");
                try {
                    compile(matrixVariant.name() + ".zn", source, compiledMode, first);
                    compile(matrixVariant.name() + ".zn", source, compiledMode, second);
                    assertEquals("non-deterministic generated matrix output",
                            classFiles(first), classFiles(second));
                } finally {
                    deleteTree(first);
                    deleteTree(second);
                }
            }
        } finally {
            deleteTree(stdlibOutput);
            deleteTree(generatedRoot);
        }
    }

    private static void assertWithinBaseline(final String modeName, final String fixture,
                                             final Map<String, Long> metrics,
                                             final Map<String, Long> baseline) {
        for (final var entry : metrics.entrySet()) {
            // ZEP-0198 §7 records `getstatic` counts, including `unitInstance`, as a
            // trend rather than a threshold: the canonical `void` ABI materializes the
            // singleton at erased Object-shaped bridges, so this count rises while
            // bytes, methods, and `pop` keep falling.
            if (entry.getKey().equals("instr.unitInstance")) continue;
            final var key = modeName + "." + fixture + "." + entry.getKey();
            final var expected = baseline.get(key);
            assertTrue("Baseline is missing " + key, expected != null);
            assertTrue(key + " is " + entry.getValue() + ", above the committed "
                    + "baseline " + expected, entry.getValue() <= expected);
        }
    }

    private static Map<String, Long> compileAndMeasure(final String sourcePath,
                                                       final String source,
                                                       final Mode mode,
                                                       final Path output) throws Exception {
        compile(sourcePath, source, mode, output);
        final var classFiles = new TreeMap<String, byte[]>();
        final var metrics = new LinkedHashMap<String, Long>();
        final var instructionCounts = new TreeMap<String, Long>();
        long bytes = 0;
        long methods = 0;
        long userClasses = 0;
        long stdlibClasses = 0;
        long supportClasses = 0;
        long runtimeClasses = 0;
        long functionShapes = 0;
        long patternCarriers = 0;
        long lambdaMethods = 0;
        long adapterMethods = 0;
        long derivedHelpers = 0;
        for (final var path : classPaths(output)) {
            final var content = Files.readAllBytes(path);
            classFiles.put(relativeName(output, path), content);
            bytes += content.length;
            final var model = ClassFile.of().parse(content);
            final var name = model.thisClass().asInternalName();
            final var isPatternCarrier = name.contains("$zeron$pattern$")
                    && name.endsWith("$result");
            final var isRuntimeSupport = name.startsWith("zeron/runtime/")
                    || name.startsWith("com/maruseron/zeron/runtime/")
                    || name.equals("zeron/lang/Unit");
            final var isShape = name.startsWith("zeron/runtime/Lambda$");
            if (isPatternCarrier) {
                patternCarriers++;
            } else if (isRuntimeSupport) {
                runtimeClasses++;
                if (isShape) functionShapes++;
                else supportClasses++;
            } else if (name.startsWith("zeron/")) {
                stdlibClasses++;
            } else {
                userClasses++;
            }
            methods += model.methods().size();
            for (final var method : model.methods()) {
                final var methodName = method.methodName().stringValue();
                if (methodName.startsWith("$lambda$")) lambdaMethods++;
                if (methodName.startsWith("$adapter$") || methodName.startsWith("$nullableAdapter$")) {
                    adapterMethods++;
                }
                if (methodName.equals("$zeron$eq") || methodName.equals("$zeron$hash")) derivedHelpers++;
                final var code = method.code();
                if (code.isEmpty()) continue;
                for (final var element : code.get().elementStream().toList()) {
                    if (element instanceof InvokeInstruction invoke) {
                        final var owner = invoke.owner().asInternalName();
                        final var invoked = invoke.name().stringValue();
                        if (owner.equals("java/lang/Integer") && invoked.equals("valueOf")) {
                            count(instructionCounts, "integerValueOf");
                        } else if (owner.equals("java/lang/Long") && invoked.equals("valueOf")) {
                            count(instructionCounts, "longValueOf");
                        } else if (owner.equals("java/lang/Double") && invoked.equals("valueOf")) {
                            count(instructionCounts, "doubleValueOf");
                        } else if (owner.equals("java/lang/invoke/MethodHandle")
                                && invoked.equals("invoke")) {
                            count(instructionCounts, "methodHandleInvoke");
                        } else if (owner.equals("java/util/Objects") && invoked.equals("checkIndex")) {
                            count(instructionCounts, "checkIndex");
                        } else if (invoked.equals("requireNonNull")
                                && (owner.equals("java/util/Objects")
                                || owner.equals("zeron/runtime/JavaArraySupport"))) {
                            count(instructionCounts, "requireNonNull");
                        }
                    } else if (element instanceof TypeCheckInstruction typeCheck
                            && typeCheck.opcode() == java.lang.classfile.Opcode.CHECKCAST) {
                        count(instructionCounts, "checkcast");
                    } else if (element instanceof StackInstruction stack
                            && stack.opcode() == java.lang.classfile.Opcode.POP) {
                        count(instructionCounts, "pop");
                    } else if (element instanceof FieldInstruction field
                            && field.opcode() == java.lang.classfile.Opcode.GETSTATIC
                            && field.owner().asInternalName().equals("zeron/lang/Unit")
                            && field.name().equalsString("INSTANCE")) {
                        count(instructionCounts, "unitInstance");
                    } else if (element instanceof InvokeDynamicInstruction dynamic
                            && dynamic.invokedynamic().name().stringValue()
                                    .equals("makeConcatWithConstants")) {
                        count(instructionCounts, "stringConcat");
                    } else if (element instanceof NewReferenceArrayInstruction array
                            && array.componentType().asInternalName().equals("java/lang/Object")) {
                        count(instructionCounts, "objectArrayAlloc");
                    }
                }
            }
        }
        metrics.put("classes", (long) classFiles.size());
        metrics.put("bytes", bytes);
        metrics.put("methods", methods);
        metrics.put("userClasses", userClasses);
        metrics.put("stdlibClasses", stdlibClasses);
        metrics.put("supportClasses", supportClasses);
        metrics.put("runtimeClasses", runtimeClasses);
        metrics.put("functionShapes", functionShapes);
        metrics.put("patternCarriers", patternCarriers);
        metrics.put("lambdaMethods", lambdaMethods);
        metrics.put("adapterMethods", adapterMethods);
        metrics.put("derivedHelpers", derivedHelpers);
        for (final var name : List.of("integerValueOf", "longValueOf", "doubleValueOf",
                "methodHandleInvoke", "checkcast", "checkIndex", "requireNonNull", "pop",
                "unitInstance", "stringConcat", "objectArrayAlloc")) {
            metrics.put("instr." + name, instructionCounts.getOrDefault(name, 0L));
        }
        linkEveryClass(output, classFiles.keySet(), mode.libraryDirectory());
        return metrics;
    }

    private static void compile(final String sourcePath, final String source,
                                final Mode mode, final Path output) throws Exception {
        final var unit = parse(sourcePath, source);
        final var compiler = CompilationService.forCompilationUnits(List.of(unit), "Main", "",
                mode.libraries(), mode.bundleStandardLibrarySources(), List.of(), output);
        compiler.resolve();
        compiler.compile();
    }

    private static void linkEveryClass(final Path output, final Iterable<String> classNames,
                                       final Path libraryDirectory) throws Exception {
        final var urls = new ArrayList<URL>();
        urls.add(output.toUri().toURL());
        if (libraryDirectory != null) urls.add(libraryDirectory.toUri().toURL());
        try (final var loader = new LinkingLoader(
                urls.toArray(URL[]::new), BytecodeQualityBaselineTest.class.getClassLoader())) {
            for (final var name : classNames) {
                loader.link(name);
            }
        }
    }

    private static final class LinkingLoader extends URLClassLoader {
        LinkingLoader(final URL[] urls, final ClassLoader parent) {
            super(urls, parent);
        }

        void link(final String name) throws ClassNotFoundException {
            resolveClass(loadClass(name, false));
        }
    }

    private static Map<String, MatrixVariant> readMatrixManifest()
            throws IOException {
        final var manifest = FIXTURES.resolve(MATRIX_MANIFEST);
        assertTrue("Bytecode-quality matrix manifest is missing: " + manifest,
                Files.exists(manifest));
        final var variants = new LinkedHashMap<String, MatrixVariant>();
        var lineNumber = 0;
        for (final var rawLine : Files.readAllLines(manifest, StandardCharsets.UTF_8)) {
            lineNumber++;
            final var line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            final var parts = line.split("\\|", -1);
            assertTrue("Invalid matrix manifest line " + lineNumber + ": " + rawLine,
                    parts.length == 3);
            final var name = parts[0].trim();
            final var template = parts[1].trim();
            final var substitutions = new LinkedHashMap<String, String>();
            for (final var entry : parts[2].trim().split(";")) {
                if (entry.isBlank()) continue;
                final var assignment = entry.split("=", 2);
                assertTrue("Invalid matrix substitution on line " + lineNumber + ": " + entry,
                        assignment.length == 2);
                substitutions.put(assignment[0].trim(), assignment[1]);
            }
            assertTrue("Duplicate matrix variant " + name, variants.put(name,
                    new MatrixVariant(name, template, Map.copyOf(substitutions))) == null);
        }
        assertTrue("Bytecode-quality matrix manifest has no variants", !variants.isEmpty());
        return variants;
    }

    private static String generateSource(final MatrixVariant variant) throws IOException {
        var source = Files.readString(FIXTURES.resolve(variant.template()), StandardCharsets.UTF_8);
        for (final var entry : variant.substitutions().entrySet()) {
            source = source.replace("{{" + entry.getKey() + "}}", entry.getValue());
        }
        assertTrue("Unresolved template placeholder in " + variant.name(),
                !source.contains("{{") && !source.contains("}}"));
        return source;
    }

    private static void record(final String mode, final String fixture,
                               final Map<String, Long> metrics,
                               final Map<String, Long> target) {
        metrics.forEach((key, value) -> target.put(mode + "." + fixture + "." + key, value));
    }

    private static Map<String, Long> readBaseline() throws IOException {
        assertTrue("Committed bytecode-quality baseline is missing: " + BASELINE,
                Files.exists(BASELINE));
        final var properties = new Properties();
        properties.load(new StringReader(Files.readString(BASELINE)));
        assertEquals("Unexpected bytecode-quality baseline harness version",
                String.valueOf(HARNESS_VERSION), properties.getProperty("harness.version"));
        final var values = new LinkedHashMap<String, Long>();
        for (final var name : properties.stringPropertyNames()) {
            if (name.equals("harness.version") || name.equals("jdk")) continue;
            values.put(name, Long.parseLong(properties.getProperty(name)));
        }
        return values;
    }

    private static void writeBaseline(final Map<String, Long> measured) throws IOException {
        final var text = new StringBuilder();
        text.append("# ZEP-0095 bytecode-quality baseline (source and compiled standard-library modes).\n");
        text.append("# Regenerate with -Dzeron.bytecode.baseline.update=true and review the diff.\n");
        text.append("harness.version=").append(HARNESS_VERSION).append('\n');
        text.append("jdk=").append(Runtime.version().feature()).append('\n');
        final var sorted = new TreeMap<>(measured);
        sorted.forEach((key, value) -> text.append(key).append('=').append(value).append('\n'));
        Files.writeString(BASELINE, text);
    }

    private static void count(final Map<String, Long> counts, final String key) {
        counts.merge(key, 1L, Long::sum);
    }

    private static List<Path> classPaths(final Path root) throws IOException {
        try (var paths = Files.walk(root)) {
            return paths.filter(path -> path.toString().endsWith(".class")).sorted().toList();
        }
    }

    private static List<String> classFiles(final Path root) throws Exception {
        final var result = new ArrayList<String>();
        for (final var path : classPaths(root)) {
            final var name = relativeName(root, path);
            result.add(name + ":" + java.util.HexFormat.of().formatHex(
                    java.security.MessageDigest.getInstance("SHA-256").digest(
                            Files.readAllBytes(path))));
        }
        return result;
    }

    private static String relativeName(final Path root, final Path path) {
        final var relative = root.relativize(path).toString().replace('\\', '/');
        return relative.substring(0, relative.length() - ".class".length()).replace('/', '.');
    }

    private static CompilationUnit parse(final String sourcePath, final String source) {
        return Parser.of(Scanner.from(source, sourcePath).scanTokens())
                .parseCompilationUnit(sourcePath);
    }

    private static void deleteTree(final Path path) throws IOException {
        if (!Files.exists(path)) return;
        try (var paths = Files.walk(path)) {
            for (final var entry : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.delete(entry);
            }
        }
    }
}
