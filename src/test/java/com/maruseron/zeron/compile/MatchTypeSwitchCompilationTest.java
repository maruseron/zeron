package com.maruseron.zeron.compile;

import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.scan.Scanner;
import org.junit.Test;

import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.TableSwitchInstruction;
import java.lang.classfile.instruction.TypeCheckInstruction;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public final class MatchTypeSwitchCompilationTest {
    private static final String SHAPE_SOURCE = """
            package %s;
            public sealed contract Shape permits Circle, Square, Dot {}
            public class Circle is Shape {
                public property radius: Int;
                public constructor new;
            }
            public class Square is Shape {
                public property side: Int;
                public constructor new;
            }
            public class Dot is Shape {
                public constructor new;
            }
            fn measure(shape: Shape): Int = match (shape) {
                case Circle.radius(radius) if radius > 0 -> radius;
                case Circle.radius(_) -> 0;
                case Square.side(side) -> side;
                case Dot -> -1;
            };
            fn nested(shape: Shape): Int = match (shape) {
                case Circle.radius(7) -> 1;
                case Circle.radius(radius) -> radius;
                case Square.side(side) -> side;
                case Dot -> 99;
            };
            fn circlePositive(): Int = measure(Circle.new(5));
            fn circleZero(): Int = measure(Circle.new(0));
            fn square(): Int = measure(Square.new(9));
            fn dot(): Int = measure(Dot.new());
            fn nestedMiss(): Int = nested(Circle.new(5));
            fn nestedHit(): Int = nested(Circle.new(7));
            fn category(shape: Shape): Int = match (shape) {
                case Circle.radius(_) | Square.side(_) -> 1;
                case Dot -> 2;
            };
            fn categoryCircle(): Int = category(Circle.new(1));
            fn categorySquare(): Int = category(Square.new(1));
            fn categoryDot(): Int = category(Dot.new());
            """;

    @Test
    public void forcedTypeSwitchPreservesBehaviorAndDuplicateLabels() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "matchSwitch" + suffix;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-match-switch-");
        try {
            compile(packageName, output, CompilationOptions.MatchDispatchMode.TYPE_SWITCH);
            try (final var loader = new URLClassLoader(new java.net.URL[]{output.toUri().toURL()},
                    getClass().getClassLoader())) {
                final var main = loader.loadClass(packageName + ".Main");
                assertEquals(5, main.getMethod("circlePositive").invoke(null));
                assertEquals(0, main.getMethod("circleZero").invoke(null));
                assertEquals(9, main.getMethod("square").invoke(null));
                assertEquals(-1, main.getMethod("dot").invoke(null));
                assertEquals(5, main.getMethod("nestedMiss").invoke(null));
                assertEquals(1, main.getMethod("nestedHit").invoke(null));
                assertEquals(1, main.getMethod("categoryCircle").invoke(null));
                assertEquals(1, main.getMethod("categorySquare").invoke(null));
                assertEquals(2, main.getMethod("categoryDot").invoke(null));

                final var measure = main.getMethod("measure", loader.loadClass(packageName + ".Shape"));
                try {
                    measure.invoke(null, new Object[]{null});
                    fail("Expected a null match root to reach the no-match path.");
                } catch (final java.lang.reflect.InvocationTargetException exception) {
                    assertTrue(exception.getCause() instanceof IllegalStateException);
                    assertEquals("No match case accepted the runtime value.",
                            exception.getCause().getMessage());
                }
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void forcedTypeSwitchEmitsOneCallSiteAndNoTopLevelInstanceofChain() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "matchSwitchShape" + suffix;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-match-shape-");
        try {
            compile(packageName, output, CompilationOptions.MatchDispatchMode.TYPE_SWITCH);
            final var measure = codeOf(output, packageName, "measure");
            assertEquals(1, count(measure, InvokeDynamicInstruction.class, "typeSwitch"));
            assertEquals(1, count(measure, TableSwitchInstruction.class, null));
            assertEquals(0, countTypeChecks(measure, Opcode.INSTANCEOF));
            final var category = codeOf(output, packageName, "category");
            assertEquals(1, count(category, InvokeDynamicInstruction.class, "typeSwitch"));
            assertEquals(1, count(category, TableSwitchInstruction.class, null));
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void chainModeKeepsTheExistingEmission() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "matchChainShape" + suffix;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-match-chain-");
        try {
            compile(packageName, output, CompilationOptions.MatchDispatchMode.CHAIN);
            final var measure = codeOf(output, packageName, "measure");
            assertEquals(0, count(measure, InvokeDynamicInstruction.class, "typeSwitch"));
            assertEquals(0, count(measure, TableSwitchInstruction.class, null));
            assertTrue(countTypeChecks(measure, Opcode.INSTANCEOF) >= 4);
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void appliedIdentityMismatchRestartsAtTheNextDuplicateLabel() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "matchAppliedSwitch" + suffix;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-match-applied-");
        final var unit = parse("Main.zn", """
                package %s;
                public class Box<T> {
                    public property value: T;
                    public constructor new;
                }
                fn classify<reified T>(box: Box<T>): Int = match (box) {
                    case Box<Int> as boxed -> boxed.value;
                    case Box<String> as boxed -> boxed.value.length();
                    case _ -> -1;
                };
                fn intResult(): Int = classify<Int>(Box<Int>.new(42));
                fn stringResult(): Int = classify<String>(Box<String>.new("four"));
                fn fallbackResult(): Int = classify<Boolean>(Box<Boolean>.new(true));
                """.formatted(packageName));
        try {
            final var compiler = compiler(unit, packageName, output,
                    CompilationOptions.MatchDispatchMode.TYPE_SWITCH);
            final var resolution = compiler.resolveWithDiagnostics();
            assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());
            final var compilation = compiler.compileWithDiagnostics();
            assertTrue(compilation.diagnostics().toString(), compilation.successful());
            final var classify = codeOf(output, packageName, "classify");
            assertEquals(1, count(classify, InvokeDynamicInstruction.class, "typeSwitch"));
            assertEquals(1, count(classify, TableSwitchInstruction.class, null));
            try (final var loader = new URLClassLoader(new java.net.URL[]{output.toUri().toURL()},
                    getClass().getClassLoader())) {
                final var main = loader.loadClass(packageName + ".Main");
                assertEquals(42, main.getMethod("intResult").invoke(null));
                assertEquals(4, main.getMethod("stringResult").invoke(null));
                assertEquals(-1, main.getMethod("fallbackResult").invoke(null));
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void autoKeepsTheChainUntilTheMeasurementGatePasses() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "matchAutoShape" + suffix;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-match-auto-");
        try {
            compile(packageName, output, CompilationOptions.MatchDispatchMode.AUTO);
            final var measure = codeOf(output, packageName, "measure");
            assertEquals(0, count(measure, InvokeDynamicInstruction.class, "typeSwitch"));
            assertEquals(0, count(measure, TableSwitchInstruction.class, null));
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void ineligibleShapesFallBackEvenWhenForced() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "matchIneligible" + suffix;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-match-ineligible-");
        final var unit = parse("Main.zn", """
                package %s;
                fn classify(value: String): Int = match (value) {
                    case "a" -> 1;
                    case "b" -> 2;
                    case "c" -> 3;
                    case _ -> 4;
                };
                """.formatted(packageName));
        try {
            final var compiler = compiler(unit, packageName, output,
                    CompilationOptions.MatchDispatchMode.TYPE_SWITCH);
            final var resolution = compiler.resolveWithDiagnostics();
            assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());
            final var compilation = compiler.compileWithDiagnostics();
            assertTrue(compilation.diagnostics().toString(), compilation.successful());
            final var classify = codeOf(output, packageName, "classify");
            assertEquals(0, count(classify, InvokeDynamicInstruction.class, "typeSwitch"));
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void matchLabelThresholdUsesDistinctAndTotalBoundaries() {
        assertFalse(ExpressionFlowEmitter.meetsMatchLabelThreshold(12, 0));
        assertFalse(ExpressionFlowEmitter.meetsMatchLabelThreshold(12, 1));
        assertFalse(ExpressionFlowEmitter.meetsMatchLabelThreshold(5, 3));
        assertTrue(ExpressionFlowEmitter.meetsMatchLabelThreshold(6, 2));
        assertTrue(ExpressionFlowEmitter.meetsMatchLabelThreshold(4, 4));
        assertTrue(ExpressionFlowEmitter.meetsMatchLabelThreshold(9, 4));
    }

    private static void compile(final String packageName,
                                final Path output,
                                final CompilationOptions.MatchDispatchMode mode) throws Exception {
        final var unit = parse("Main.zn", SHAPE_SOURCE.formatted(packageName));
        final var compiler = compiler(unit, packageName, output, mode);
        final var resolution = compiler.resolveWithDiagnostics();
        assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());
        final var compilation = compiler.compileWithDiagnostics();
        assertTrue(compilation.diagnostics().toString(), compilation.successful());
    }

    private static CompilationService compiler(final CompilationUnit unit,
                                               final String packageName,
                                               final Path output,
                                               final CompilationOptions.MatchDispatchMode mode) {
        return CompilationService.forCompilationUnits(List.of(unit),
                packageName + ".Main", packageName, List.of(), true, List.of(),
                com.maruseron.zeron.domain.FunctionBindingRegistry.standard(), output,
                new CompilationOptions(mode));
    }

    private static CodeModel codeOf(final Path output,
                                    final String packageName,
                                    final String methodName) throws Exception {
        final var classFile = output.resolve(packageName).resolve("Main.class");
        final var model = ClassFile.of().parse(Files.readAllBytes(classFile));
        for (final MethodModel method : model.methods()) {
            if (method.methodName().stringValue().equals(methodName)) {
                return method.code().orElseThrow();
            }
        }
        throw new AssertionError("Method not found: " + methodName);
    }

    private static int count(final CodeModel code,
                             final Class<? extends CodeElement> type,
                             final String invokedynamicName) {
        var count = 0;
        for (final var element : code.elementStream().toList()) {
            if (!type.isInstance(element)) continue;
            if (invokedynamicName != null
                    && (!(element instanceof InvokeDynamicInstruction dynamic)
                    || !dynamic.invokedynamic().name().stringValue().equals(invokedynamicName))) {
                continue;
            }
            count++;
        }
        return count;
    }

    private static int countTypeChecks(final CodeModel code, final Opcode opcode) {
        var count = 0;
        for (final var element : code.elementStream().toList()) {
            if (element instanceof TypeCheckInstruction typeCheck && typeCheck.opcode() == opcode) {
                count++;
            }
        }
        return count;
    }

    private static CompilationUnit parse(final String sourcePath, final String source) {
        return Parser.of(Scanner.from(source, sourcePath).scanTokens())
                .parseCompilationUnit(sourcePath);
    }

    private static void deleteTree(final Path path) throws Exception {
        if (!Files.exists(path)) return;
        try (final var paths = Files.walk(path)) {
            for (final var item : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(item);
            }
        }
    }
}
