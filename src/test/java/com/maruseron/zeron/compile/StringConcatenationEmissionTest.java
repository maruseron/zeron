package com.maruseron.zeron.compile;

import com.maruseron.zeron.CompiledStandardLibraryFixture;

import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.scan.Scanner;
import org.junit.Test;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.assertEquals;

/// ZEP-0095 stage 3: a left-associative string `+` chain emits one `StringConcatFactory` call
/// site, and a property `+=` keeps the resolver's stringification evidence.
public final class StringConcatenationEmissionTest {
    @Test
    public void flattensLeftAssociativeChainsAndCompoundConcatenation() throws Exception {
        final var source = """
                class Label {
                    public mut property value: String;
                }

                fn chain(a: String, b: String, c: String, d: String): String = a + b + c + d;

                fn combined(): String {
                    let label = Label.new("v");
                    label.value += "1";
                    return label.value;
                }

                fn main() {}
                """;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-string-concat-");
        try {
            final var unit = parse("src/main.zn", source);
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(List.of(unit), "Main", "",
                    List.of(), false, List.of(), output);
            compiler.resolve();
            compiler.compile();

            final var model = ClassFile.of().parse(output.resolve("Main.class"));
            final var concatenations = concatenations(method(model, "chain").orElseThrow());
            assertEquals(1, concatenations.size());
            assertEquals("(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;"
                    + "Ljava/lang/String;)Ljava/lang/String;", concatenations.getFirst());
            assertEquals(1, concatenations(method(model, "combined").orElseThrow()).size());

            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[]{output.toUri().toURL()}, getClass().getClassLoader())) {
                final var main = loader.loadClass("Main");
                assertEquals("abcd", main.getMethod("chain", String.class, String.class,
                        String.class, String.class).invoke(null, "a", "b", "c", "d"));
                assertEquals("v1", main.getMethod("combined").invoke(null));
            }
        } finally {
            deleteTree(output);
        }
    }

    private static List<String> concatenations(final MethodModel method) {
        return method.code().orElseThrow().elementStream()
                .filter(InvokeDynamicInstruction.class::isInstance)
                .map(InvokeDynamicInstruction.class::cast)
                .filter(invoke -> invoke.invokedynamic().name().stringValue()
                        .equals("makeConcatWithConstants"))
                .map(invoke -> invoke.invokedynamic().type().stringValue())
                .toList();
    }

    private static java.util.Optional<MethodModel> method(final ClassModel model, final String name) {
        return model.methods().stream()
                .filter(candidate -> candidate.methodName().equalsString(name)).findFirst();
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
