package com.maruseron.zeron.cli;

import com.maruseron.zeron.CompiledStandardLibraryFixture;
import com.maruseron.zeron.Zeron;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.domain.ZeronVersions;
import com.maruseron.zeron.scan.Scanner;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class Zep0246BytecodeInspectorTest {
    @Test
    public void parsesBytecodeOptionsAndPreservesExistingDumpBehavior() throws Exception {
        final var target = Files.createTempFile("zep0246-target-", ".class");
        try {
            final var parsed = CliParser.parse(
                    "dump",
                    "bytecode",
                    target.toString(),
                    "--class=fixture.Sample",
                    "--method",
                    "add",
                    "--json",
                    "--show-hidden");
            assertTrue(parsed.toString(), parsed instanceof CliParser.Parsed);
            final var invocation = (CliParser.DumpBytecode) ((CliParser.Parsed) parsed).invocation();
            assertEquals(target, invocation.target());
            assertEquals("fixture.Sample", invocation.className().orElseThrow());
            assertEquals("add", invocation.methodName().orElseThrow());
            assertTrue(invocation.json());
            assertTrue(invocation.showHidden());

            final var optionsBeforeTarget = CliParser.parse(
                    "dump",
                    "bytecode",
                    "--show-hidden",
                    "--method=add",
                    "--class",
                    "fixture.Sample",
                    target.toString());
            assertTrue(optionsBeforeTarget instanceof CliParser.Parsed);

            assertTrue(CliParser.parse("dump", "bytecode") instanceof CliParser.InvalidArguments);
            assertTrue(
                    CliParser.parse("dump", "bytecode", target.toString(), "--class")
                            instanceof CliParser.InvalidArguments);
            assertTrue(
                    CliParser.parse("dump", "bytecode", target.toString(), "--method")
                            instanceof CliParser.InvalidArguments);
            assertTrue(
                    CliParser.parse("dump", "bytecode", target.toString(), "--class", "a", "--class", "b")
                            instanceof CliParser.InvalidArguments);
            assertTrue(
                    CliParser.parse("dump", "bytecode", target.toString(), "--show-hidden", "--show-hidden")
                            instanceof CliParser.InvalidArguments);
            assertTrue(
                    CliParser.parse("dump", "bytecode", target.toString(), "--json=true")
                            instanceof CliParser.InvalidArguments);
            assertTrue(
                    CliParser.parse("dump", "bytecode", target.toString(), "--typo")
                            instanceof CliParser.InvalidArguments);

            // A path spelled as a literal absolute path remains an ordinary dump target even when
            // its final component is named bytecode.
            final var literal = target.resolveSibling("bytecode");
            Files.createDirectories(literal.resolve("META-INF/zeron"));
            Files.writeString(literal.resolve(ZeronVersions.API_INDEX_RELATIVE_PATH), "index", StandardCharsets.UTF_8);
            try {
                final var literalResult = CliParser.parse("dump", literal.toString());
                assertTrue(
                        literalResult.toString(),
                        literalResult instanceof CliParser.Parsed
                                && ((CliParser.Parsed) literalResult).invocation() instanceof CliParser.Dump);
                assertTrue(
                        CliParser.parse("dump", "bytecode", literal.toString(), "--json") instanceof CliParser.Parsed);
            } finally {
                deleteTree(literal);
            }

            final var help = runCli("help", "dump");
            assertTrue(help, help.contains("dump bytecode"));
            assertTrue(help, help.contains("--show-hidden"));
        } finally {
            Files.deleteIfExists(target);
        }
    }

    @Test
    public void inspectsJavaFixtureStructurallyAndDeterministically() throws Exception {
        final var root = Files.createTempDirectory(Path.of("target"), "zep0246-java-");
        try {
            final var classes = compileJavaFixture(root);
            final var json = runCli("dump", "bytecode", classes.toString(), "--json");
            assertTrue(json, json.contains("\"schemaVersion\": 1"));
            assertTrue(json, json.contains("\"classificationVersion\": 1"));
            assertTrue(json, json.contains("\"kind\": \"directory\""));
            assertTrue(json, json.contains("\"binaryName\": \"fixture.Sample\""));
            assertTrue(json, json.contains("\"sourceFile\": \"Sample.java\""));
            assertTrue(json, json.contains("\"java.lang.Comparable\""));
            assertTrue(json, json.contains("\"type\": \"fixture.Mark\""));
            assertTrue(json, json.contains("\"value\": \"\\\"sample\\\"\""));
            assertTrue(json, json.contains("\"value\": \"3\""));
            assertTrue(json, json.contains("\"constantValue\": \"\\\"hello\\\"\""));
            assertTrue(json, json.contains("\"detail\": \"line_only\""));
            assertTrue(json, json.contains("\"origin\": \"classfile_debug\""));
            assertTrue(json, json.contains("\"localVariables\""));
            assertTrue(json, json.contains("\"name\": \"sum\""));
            assertTrue(json, json.contains("\"lineNumbers\""));
            assertTrue(json, json.contains("\"bootstrapMethods\""));
            assertTrue(json, json.contains("LambdaMetafactory.metafactory"));
            assertTrue(json, json.contains("\"instructions\""));
            assertTrue(json, json.contains("\"operand\": \"java.lang.String\""));

            final var repeated = runCli("dump", "bytecode", classes.toString(), "--json");
            assertEquals("Repeated JSON output must be byte-identical.", json, repeated);

            final var text = runCli("dump", "bytecode", classes.toString());
            assertTrue(text, text.startsWith("Zeron bytecode inspector\n"));
            assertTrue(text, text.contains("Classes:"));
            assertTrue(text, text.contains("Hidden categories:"));
            assertTrue(text, text.contains("class fixture.Sample"));
            assertTrue(text, text.contains("fixture.Sample"));
            final var targetLine = text.lines()
                    .filter(line -> line.startsWith("Target: "))
                    .findFirst()
                    .orElseThrow();
            assertEquals(
                    "Target: directory "
                            + classes.toAbsolutePath().normalize().toString().replace('\\', '/'),
                    targetLine);
            assertFalse(text, text.contains("owner="));
            assertEquals(
                    "Repeated text output must be byte-identical.",
                    text,
                    runCli("dump", "bytecode", classes.toString()));

            final var hidden = runCli(
                    "dump",
                    "bytecode",
                    classes.toString(),
                    "--class",
                    "fixture.Sample",
                    "--method",
                    "compareTo",
                    "--json");
            assertEquals(1, occurrences(hidden, "\"name\": \"compareTo\""));
            assertFalse(hidden, hidden.contains("\"descriptor\": \"(Ljava/lang/Object;)I\""));

            final var expanded = runCli(
                    "dump",
                    "bytecode",
                    classes.toString(),
                    "--class",
                    "fixture.Sample",
                    "--method",
                    "compareTo",
                    "--show-hidden",
                    "--json");
            assertEquals(2, occurrences(expanded, "\"name\": \"compareTo\""));
            assertTrue(expanded, expanded.contains("\"descriptor\": \"(Ljava/lang/Object;)I\""));
            assertTrue(expanded, expanded.contains("\"classification\": \"bridge_method\""));
        } finally {
            deleteTree(root);
        }
    }

    @Test
    public void discoversProjectCatalogMappingAndExpandsGeneratedZeronNoise() throws Exception {
        final var root = Files.createTempDirectory(Path.of("target"), "zep0246-project-");
        try {
            CompiledStandardLibraryFixture.index();
            final var sourceRoot = Files.createDirectories(root.resolve("src/zep0246demo"));
            final var sourceFile = sourceRoot.resolve("Main.zn");
            final var source = """
                    package zep0246demo;

                    public contract Named {
                        default label(): String = "named";
                    }

                    public class Box is Named {
                        public property value: Int;
                        public constructor new;
                    }

                    public fn addOne(value: Int): Int = value + 1;

                    public fn useLambda(value: Int): Int {
                        let callback: (Int) -> Int = (x) -> x + 1;
                        return callback(value);
                    }
                    """;
            Files.writeString(sourceFile, source, StandardCharsets.UTF_8);
            Files.writeString(root.resolve("zeron.toml"), """
                    [project]
                    entry = "src/zep0246demo/Main.zn"
                    source-roots = ["src"]
                    output = "classes"

                    [platform]
                    stdlib = "compiled"
                    """, StandardCharsets.UTF_8);

            final var classes = Files.createDirectories(root.resolve("classes"));
            final var unit = parse("Main.zn", source);
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(unit), "zep0246demo.Main", "zep0246demo", List.of(), false, List.of(), classes);
            final var resolution = compiler.resolveWithDiagnostics();
            assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());
            final var compilation = compiler.compileWithDiagnostics();
            assertTrue(compilation.diagnostics().toString(), compilation.successful());

            final var json = runCli("dump", "bytecode", classes.toString(), "--json");
            assertTrue(json, json.contains("\"binaryName\": \"zep0246demo.Box\""));
            assertTrue(json, json.contains("\"binaryName\": \"zep0246demo.Main\""));
            assertFalse(json, json.contains("\"binaryName\": \"zeron.runtime.Lambda$V3$"));
            assertTrue(json, json.contains("\"name\": \"$zeron$get$value\""));
            assertTrue(json, json.contains("\"classification\": \"property_accessor\""));
            assertTrue(json, json.contains("\"name\": \"$zeron$property$value\""));
            assertTrue(json, json.contains("\"status\": \"declaration\""));
            assertTrue(json, json.contains("\"detail\": \"declaration_span\""));
            assertTrue(json, json.contains("\"origin\": \"project_catalog\""));
            assertTrue(json, json.contains("Main.zn"));
            assertTrue(json, json.contains("\"sourceType\": \"Int\""));
            assertFalse(json, json.contains("\"name\": \"$lambda$0\""));
            assertTrue(json, json.contains("\"category\": \"lambda_body\""));
            assertTrue(json, json.contains("\"category\": \"function_shape_interface\""));

            final var expanded = runCli("dump", "bytecode", classes.toString(), "--show-hidden", "--json");
            assertTrue(expanded, expanded.contains("\"name\": \"$lambda$0\""));
            assertTrue(expanded, expanded.contains("\"classification\": \"lambda_body\""));
            assertTrue(expanded, expanded.contains("zeron.runtime.Lambda$V3$"));
            assertTrue(expanded, expanded.contains("\"classification\": \"function_shape_interface\""));

            final var filtered = runCli(
                    "dump",
                    "bytecode",
                    classes.toString(),
                    "--class",
                    "zep0246demo.Main",
                    "--method",
                    "addOne",
                    "--json");
            assertTrue(filtered, filtered.contains("\"binaryName\": \"zep0246demo.Main\""));
            assertFalse(filtered, filtered.contains("\"binaryName\": \"zep0246demo.Box\""));
            assertEquals(1, occurrences(filtered, "\"name\": \"addOne\""));
            assertTrue(filtered, filtered.contains("\"sourceType\""));
        } finally {
            deleteTree(root);
        }
    }

    @Test
    public void inspectsJarAndMalformedInputAndNeverLoadsInspectedClasses() throws Exception {
        final var root = Files.createTempDirectory(Path.of("target"), "zep0246-jar-");
        try {
            final var classes = compileJavaFixture(root);
            final var jar = root.resolve("sample.jar");
            writeJar(classes, jar);

            final var jarJson = runCli("dump", "bytecode", jar.toString(), "--json");
            assertTrue(jarJson, jarJson.contains("\"kind\": \"jar\""));
            assertTrue(jarJson, jarJson.contains("\"binaryName\": \"fixture.Sample\""));
            assertTrue(jarJson, jarJson.contains("\"status\": \"line\""));
            final var first = jarJson.indexOf("\"binaryName\": \"fixture.Mark\"");
            final var second = jarJson.indexOf("\"binaryName\": \"fixture.Sample\"");
            final var third = jarJson.indexOf("\"binaryName\": \"fixture.SideEffect\"");
            assertTrue(jarJson, first >= 0 && second > first && third > second);

            final var marker = root.resolve("loaded.marker");
            final var property = System.getProperty("zep0246.marker");
            try {
                System.setProperty("zep0246.marker", marker.toString());
                final var sideEffect =
                        runCli("dump", "bytecode", jar.toString(), "--class", "fixture.SideEffect", "--json");
                assertTrue(sideEffect, sideEffect.contains("\"binaryName\": \"fixture.SideEffect\""));
                assertFalse("Inspection must not initialize inspected classes.", Files.exists(marker));
            } finally {
                if (property == null) System.clearProperty("zep0246.marker");
                else System.setProperty("zep0246.marker", property);
            }

            final var malformed = root.resolve("Broken.class");
            Files.writeString(malformed, "not a class file", StandardCharsets.UTF_8);
            final var result = runCliResult("dump", "bytecode", malformed.toString());
            assertEquals(1, result.exitCode());
            assertTrue(result.output().isEmpty());
            assertTrue(result.error(), result.error().contains("Malformed class file"));
            assertTrue(result.error(), result.error().contains("Broken.class"));

            final var missing = runCliResult("dump", "bytecode", classes.toString(), "--class", "missing.Class");
            assertEquals(1, missing.exitCode());
            assertTrue(missing.error(), missing.error().contains("Class not found"));
            final var missingMethod = runCliResult("dump", "bytecode", classes.toString(), "--method", "doesNotExist");
            assertEquals(1, missingMethod.exitCode());
            assertTrue(missingMethod.error(), missingMethod.error().contains("Method not found"));
        } finally {
            deleteTree(root);
        }
    }

    private static Path compileJavaFixture(final Path root) throws Exception {
        final var sourceRoot = Files.createDirectories(root.resolve("java/fixture"));
        final var source = sourceRoot.resolve("Sample.java");
        Files.writeString(source, """
                package fixture;

                import java.lang.annotation.ElementType;
                import java.lang.annotation.Retention;
                import java.lang.annotation.RetentionPolicy;
                import java.lang.annotation.Target;
                import java.util.function.IntUnaryOperator;

                @Retention(RetentionPolicy.RUNTIME)
                @Target({ElementType.TYPE, ElementType.METHOD, ElementType.FIELD})
                @interface Mark {
                    String value();
                    int count() default 1;
                }

                @Mark(value = "sample", count = 3)
                public class Sample implements Comparable<Sample> {
                    public static final String CONSTANT = "hello";
                    private final int value;

                    public Sample(int value) {
                        this.value = value;
                    }

                    @Mark("method")
                    public int add(int a) {
                        int sum = a + value;
                        return sum;
                    }

                    public int compareTo(Sample other) {
                        return Integer.compare(value, other.value);
                    }

                    public IntUnaryOperator lambda() {
                        return x -> x + value;
                    }

                    public String greet(String name) {
                        String text = "Hi " + name;
                        return text;
                    }
                }

                class SideEffect {
                    static {
                        try {
                            java.nio.file.Files.writeString(
                                    java.nio.file.Path.of(System.getProperty("zep0246.marker")),
                                    "loaded");
                        } catch (java.io.IOException exception) {
                            throw new RuntimeException(exception);
                        }
                    }

                    public static int touch() {
                        return 1;
                    }
                }
                """, StandardCharsets.UTF_8);
        final var classes = Files.createDirectories(root.resolve("classes"));
        final var compiler = javax.tools.ToolProvider.getSystemJavaCompiler();
        final var status =
                compiler.run(null, null, null, "-g", "-parameters", "-d", classes.toString(), source.toString());
        assertEquals("Java fixture compilation failed.", 0, status);
        return classes;
    }

    private static void writeJar(final Path classes, final Path jar) throws Exception {
        final List<Path> files;
        try (var walk = Files.walk(classes)) {
            files = walk.filter(Files::isRegularFile).sorted().toList();
        }
        try (final var output = new JarOutputStream(Files.newOutputStream(jar))) {
            for (final var file : files) {
                final var entryName = classes.relativize(file).toString().replace('\\', '/');
                output.putNextEntry(new JarEntry(entryName));
                output.write(Files.readAllBytes(file));
                output.closeEntry();
            }
        }
    }

    private static CompilationUnit parse(final String sourcePath, final String source) {
        return Parser.of(Scanner.from(source, sourcePath).scanTokens()).parseCompilationUnit(sourcePath);
    }

    private static String runCli(final String... args) throws Exception {
        final var result = runCliResult(args);
        assertEquals(result.error(), 0, result.exitCode());
        assertEquals(result.error(), "", result.error());
        return result.output();
    }

    private static CliResult runCliResult(final String... args) throws Exception {
        final var output = new ByteArrayOutputStream();
        final var error = new ByteArrayOutputStream();
        final var originalOut = System.out;
        final var originalErr = System.err;
        final int exitCode;
        try {
            System.setOut(new PrintStream(output, true, StandardCharsets.UTF_8));
            System.setErr(new PrintStream(error, true, StandardCharsets.UTF_8));
            exitCode = Zeron.runCli(args);
        } finally {
            System.setOut(originalOut);
            System.setErr(originalErr);
        }
        return new CliResult(exitCode, output.toString(StandardCharsets.UTF_8), error.toString(StandardCharsets.UTF_8));
    }

    private static int occurrences(final String text, final String needle) {
        var count = 0;
        var index = 0;
        while ((index = text.indexOf(needle, index)) >= 0) {
            count++;
            index += needle.length();
        }
        return count;
    }

    private record CliResult(int exitCode, String output, String error) {}

    private static void deleteTree(final Path path) throws Exception {
        if (!Files.exists(path)) return;
        final List<Path> entries = new ArrayList<>();
        try (var walk = Files.walk(path)) {
            walk.sorted(Comparator.reverseOrder()).forEach(entries::add);
        }
        for (final var entry : entries) Files.deleteIfExists(entry);
    }
}
