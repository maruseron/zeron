package com.maruseron.zeron.compile;

import com.maruseron.zeron.TestPaths;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.scan.Scanner;
import org.junit.Test;

import java.io.IOException;
import java.io.StringReader;
import java.net.URL;
import java.net.URLClassLoader;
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
import java.lang.classfile.instruction.StackInstruction;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/// ZEP-0095 stage 1: the committed bytecode-quality corpus is compiled in source
/// standard-library mode, measured, linked without class initialization, and compared against
/// the committed non-regression baseline.
public final class BytecodeQualityBaselineTest {
    private static final Path FIXTURES = TestPaths.projectFile("src", "test", "fixtures",
            "bytecode-quality");
    private static final Path BASELINE = FIXTURES.resolve("baseline.properties");
    private static final List<String> CORPUS = List.of("minimal", "collections", "lambdas");

    @Test
    public void corpusStaysWithinTheCommittedBaselineAndEveryClassLinks() throws Exception {
        final var update = Boolean.getBoolean("zeron.bytecode.baseline.update");
        final var baseline = update ? new LinkedHashMap<String, Long>() : readBaseline();
        final var measured = new LinkedHashMap<String, Long>();
        for (final var fixture : CORPUS) {
            final var output = Files.createTempDirectory(Path.of("target"),
                    "zeron-bytecode-quality-" + fixture + "-");
            try {
                final var metrics = compileAndMeasure(fixture, output);
                record(fixture, metrics, measured);
                if (!update) {
                    for (final var entry : metrics.entrySet()) {
                        // ZEP-0198 §7 records `getstatic` counts, including `unitInstance`, as a
                        // trend rather than a threshold: the canonical `void` ABI materializes the
                        // singleton at erased Object-shaped bridges, so this count rises while
                        // bytes, methods, and `pop` keep falling.
                        if (entry.getKey().equals("instr.unitInstance")) continue;
                        final var key = fixture + "." + entry.getKey();
                        final var expected = baseline.get(key);
                        assertTrue("Baseline is missing " + key, expected != null);
                        assertTrue(key + " is " + entry.getValue() + ", above the committed "
                                + "baseline " + expected, entry.getValue() <= expected);
                    }
                }
            } finally {
                deleteTree(output);
            }
        }
        if (update) {
            writeBaseline(measured);
            return;
        }
        for (final var fixture : CORPUS) {
            assertTrue("Baseline has no measurements for " + fixture,
                    baseline.keySet().stream().anyMatch(key -> key.startsWith(fixture + ".")));
        }

        final var first = Files.createTempDirectory(Path.of("target"), "zeron-bytecode-determinism-a-");
        final var second = Files.createTempDirectory(Path.of("target"), "zeron-bytecode-determinism-b-");
        try {
            compile("minimal", first);
            compile("minimal", second);
            assertEquals(classFiles(first), classFiles(second));
        } finally {
            deleteTree(first);
            deleteTree(second);
        }
    }

    private static Map<String, Long> compileAndMeasure(final String fixture, final Path output)
            throws Exception {
        compile(fixture, output);
        final var classFiles = new TreeMap<String, byte[]>();
        final var metrics = new LinkedHashMap<String, Long>();
        final var instructionCounts = new TreeMap<String, Long>();
        long bytes = 0;
        long methods = 0;
        long userClasses = 0;
        long stdlibClasses = 0;
        long runtimeClasses = 0;
        long functionShapes = 0;
        long lambdaMethods = 0;
        long adapterMethods = 0;
        long derivedHelpers = 0;
        for (final var path : classPaths(output)) {
            final var content = Files.readAllBytes(path);
            classFiles.put(relativeName(output, path), content);
            bytes += content.length;
            final var model = ClassFile.of().parse(content);
            final var name = model.thisClass().asInternalName();
            if (name.startsWith("zeron/runtime/") || name.startsWith("com/maruseron/zeron/runtime/")) {
                runtimeClasses++;
            } else if (name.startsWith("zeron/")) {
                stdlibClasses++;
            } else {
                userClasses++;
            }
            if (name.startsWith("zeron/runtime/Lambda$")) functionShapes++;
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
                    }
                }
            }
        }
        metrics.put("classes", (long) classFiles.size());
        metrics.put("bytes", bytes);
        metrics.put("methods", methods);
        metrics.put("userClasses", userClasses);
        metrics.put("stdlibClasses", stdlibClasses);
        metrics.put("runtimeClasses", runtimeClasses);
        metrics.put("functionShapes", functionShapes);
        metrics.put("lambdaMethods", lambdaMethods);
        metrics.put("adapterMethods", adapterMethods);
        metrics.put("derivedHelpers", derivedHelpers);
        for (final var name : List.of("integerValueOf", "longValueOf", "doubleValueOf",
                "methodHandleInvoke", "checkcast", "checkIndex", "pop", "unitInstance",
                "stringConcat")) {
            metrics.put("instr." + name, instructionCounts.getOrDefault(name, 0L));
        }
        linkEveryClass(classFiles);
        return metrics;
    }

    private static void compile(final String fixture, final Path output) throws Exception {
        final var sourcePath = FIXTURES.resolve(fixture + ".zn");
        final var source = Files.readString(sourcePath);
        final var unit = parse(sourcePath.toString(), source);
        final var compiler = CompilationService.forCompilationUnits(List.of(unit), "Main", "",
                List.of(), true, List.of(), output);
        compiler.resolve();
        compiler.compile();
    }

    private static void linkEveryClass(final Map<String, byte[]> classFiles) throws Exception {
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-bytecode-link-");
        try {
            for (final var entry : classFiles.entrySet()) {
                final var path = output.resolve(entry.getKey().replace('.', '/') + ".class");
                Files.createDirectories(path.getParent());
                Files.write(path, entry.getValue());
            }
            try (final var loader = new LinkingLoader(
                    new URL[]{output.toUri().toURL()}, BytecodeQualityBaselineTest.class.getClassLoader())) {
                for (final var name : classFiles.keySet()) {
                    loader.link(name);
                }
            }
        } finally {
            deleteTree(output);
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

    private static void record(final String fixture, final Map<String, Long> metrics,
                               final Map<String, Long> target) {
        metrics.forEach((key, value) -> target.put(fixture + "." + key, value));
    }

    private static Map<String, Long> readBaseline() throws IOException {
        assertTrue("Committed bytecode-quality baseline is missing: " + BASELINE,
                Files.exists(BASELINE));
        final var properties = new Properties();
        properties.load(new StringReader(Files.readString(BASELINE)));
        final var values = new LinkedHashMap<String, Long>();
        for (final var name : properties.stringPropertyNames()) {
            values.put(name, Long.parseLong(properties.getProperty(name)));
        }
        return values;
    }

    private static void writeBaseline(final Map<String, Long> measured) throws IOException {
        final var text = new StringBuilder();
        text.append("# ZEP-0095 bytecode-quality baseline (source standard-library mode).\n");
        text.append("# Regenerate with -Dzeron.bytecode.baseline.update=true and review the diff.\n");
        text.append("harness.version=").append(1).append('\n');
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
