package com.maruseron.zeron.compile;

import com.maruseron.zeron.CompiledStandardLibraryFixture;

import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.scan.Scanner;
import org.junit.Test;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.FieldModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.attribute.ConstantValueAttribute;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.*;

/// ZEP-0095 stage 2: compile-time constants become `static final` fields with `ConstantValue`,
/// are removed from the initialization plan, and their accessors no longer read an initialized
/// flag or call the empty `$zeron$initialize` method.
public final class TopLevelInitializationEmissionTest {
    @Test
    public void emitsConstantFieldsAndDropsPerReadInitializationChecks() throws Exception {
        final var source = """
                let answer: Int = 40 + 2;
                let greeting: String = "hello";
                let computed: Int = answer * 2;

                fn main() {}
                """;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-top-level-init-");
        try {
            final var unit = parse("src/main.zn", source);
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(List.of(unit), "Main", "",
                    List.of(), false, List.of(), output);
            compiler.resolve();
            compiler.compile();

            final var model = ClassFile.of().parse(output.resolve("Main.class"));
            assertTrue(field(model, "$zeron$initialized$answer").isEmpty());
            assertTrue(field(model, "$zeron$initialized$computed").isPresent());

            final var answer = field(model, "answer").orElseThrow();
            assertTrue((answer.flags().flagsMask() & ClassFile.ACC_FINAL) != 0);
            assertEquals(42, constantValue(answer));
            assertTrue(method(model, "$zeron$init$answer").isEmpty());

            final var greeting = field(model, "greeting").orElseThrow();
            assertTrue((greeting.flags().flagsMask() & ClassFile.ACC_FINAL) != 0);
            assertEquals("hello", constantValue(greeting));

            final var computed = field(model, "computed").orElseThrow();
            assertEquals(0, computed.flags().flagsMask() & ClassFile.ACC_FINAL);
            assertTrue(computed.findAttribute(java.lang.classfile.Attributes.constantValue()).isEmpty());
            assertTrue(method(model, "$zeron$init$computed").isPresent());

            final var getAnswer = method(model, "$zeron$get$answer").orElseThrow();
            assertFalse(invokes(getAnswer, "$zeron$initialize"));
            assertFalse(getAnswer.code().orElseThrow().elementStream()
                    .filter(FieldInstruction.class::isInstance)
                    .map(FieldInstruction.class::cast)
                    .anyMatch(field -> field.name().equalsString("$zeron$initialized$answer")));

            final var getComputed = method(model, "$zeron$get$computed").orElseThrow();
            assertFalse(invokes(getComputed, "$zeron$initialize"));
            assertTrue(getComputed.code().orElseThrow().elementStream()
                    .filter(FieldInstruction.class::isInstance)
                    .map(FieldInstruction.class::cast)
                    .anyMatch(field -> field.name().equalsString("$zeron$initialized$computed")));

            final var clinit = method(model, "<clinit>").orElseThrow();
            final var initializers = clinit.code().orElseThrow().elementStream()
                    .filter(InvokeInstruction.class::isInstance)
                    .map(InvokeInstruction.class::cast)
                    .map(invoke -> invoke.name().stringValue())
                    .filter(name -> name.startsWith("$zeron$init$"))
                    .toList();
            assertEquals(List.of("$zeron$init$computed"), initializers);

            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[]{output.toUri().toURL()}, getClass().getClassLoader())) {
                final var main = loader.loadClass("Main");
                assertEquals(42, main.getMethod("$zeron$get$answer").invoke(null));
                assertEquals("hello", main.getMethod("$zeron$get$greeting").invoke(null));
                assertEquals(84, main.getMethod("$zeron$get$computed").invoke(null));
            }
        } finally {
            deleteTree(output);
        }
    }

    private static java.util.Optional<FieldModel> field(final ClassModel model, final String name) {
        return model.fields().stream()
                .filter(candidate -> candidate.fieldName().equalsString(name)).findFirst();
    }

    private static java.util.Optional<MethodModel> method(final ClassModel model, final String name) {
        return model.methods().stream()
                .filter(candidate -> candidate.methodName().equalsString(name)).findFirst();
    }

    private static Object constantValue(final FieldModel field) {
        final var attribute = (ConstantValueAttribute) field
                .findAttribute(java.lang.classfile.Attributes.constantValue()).orElseThrow();
        return attribute.constant().constantValue();
    }

    private static boolean invokes(final MethodModel method, final String name) {
        return method.code().orElseThrow().elementStream()
                .filter(InvokeInstruction.class::isInstance)
                .map(InvokeInstruction.class::cast)
                .anyMatch(invoke -> invoke.name().equalsString(name));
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
