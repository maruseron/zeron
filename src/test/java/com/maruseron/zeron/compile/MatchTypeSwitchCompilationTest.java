package com.maruseron.zeron.compile;

import com.maruseron.zeron.CompiledStandardLibraryFixture;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.scan.Scanner;

import org.junit.Test;

import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.instruction.BranchInstruction;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.LabelTarget;
import java.lang.classfile.instruction.TableSwitchInstruction;
import java.lang.classfile.instruction.TypeCheckInstruction;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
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
            fn direct(shape: Shape): Int = match (shape) {
                case Circle -> 1;
                case Square -> 2;
                case Dot -> 3;
            };
            fn directCircle(): Int = direct(Circle.new(1));
            fn directSquare(): Int = direct(Square.new(1));
            fn directDot(): Int = direct(Dot.new());
            """;

    @Test
    public void forcedTypeSwitchPreservesBehaviorAndDuplicateLabels() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "matchSwitch" + suffix;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-match-switch-");
        try {
            compile(packageName, output, CompilationOptions.MatchDispatchMode.TYPE_SWITCH);
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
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
                    measure.invoke(null, new Object[] {null});
                    fail("Expected a null match root to reach the no-match path.");
                } catch (final java.lang.reflect.InvocationTargetException exception) {
                    assertTrue(exception.getCause() instanceof IllegalStateException);
                    assertEquals(
                            "No match case accepted the runtime value.",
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

            // A/B: the chain must produce exactly the results the bootstrapped path produces.
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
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
                assertEquals(1, main.getMethod("directCircle").invoke(null));
                assertEquals(2, main.getMethod("directSquare").invoke(null));
                assertEquals(3, main.getMethod("directDot").invoke(null));
            }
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
            final var compiler = compiler(unit, packageName, output, CompilationOptions.MatchDispatchMode.TYPE_SWITCH);
            final var resolution = compiler.resolveWithDiagnostics();
            assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());
            final var compilation = compiler.compileWithDiagnostics();
            assertTrue(compilation.diagnostics().toString(), compilation.successful());
            final var classify = codeOf(output, packageName, "classify");
            assertEquals(1, count(classify, InvokeDynamicInstruction.class, "typeSwitch"));
            assertEquals(1, count(classify, TableSwitchInstruction.class, null));
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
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
    public void autoEmitsTheDirectFormForEligibleMatches() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "matchAutoShape" + suffix;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-match-auto-");
        final var source = """
                package %s;
                public sealed contract Shape permits A, B, C, D {}
                public class A is Shape { public constructor new; }
                public class B is Shape { public constructor new; }
                public class C is Shape { public constructor new; }
                public class D is Shape { public constructor new; }
                fn pick(shape: Shape): Int = match (shape) {
                    case A -> 1;
                    case B -> 2;
                    case C -> 3;
                    case D -> 4;
                };
                """.formatted(packageName);
        try {
            compileSource(packageName, output, source, CompilationOptions.MatchDispatchMode.AUTO);
            final var pick = codeOf(output, packageName, "pick");
            assertEquals(1, count(pick, InvokeDynamicInstruction.class, "typeSwitch"));
            assertEquals(1, count(pick, TableSwitchInstruction.class, null));
            assertEquals(0, countTypeChecks(pick, Opcode.INSTANCEOF));
            assertEquals("The default must take the direct form, not the restart form.", 0, backwardBranches(pick));
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void autoKeepsTheChainBelowTheLabelThreshold() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "matchAutoBelow" + suffix;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-match-auto-below-");
        try {
            compile(packageName, output, CompilationOptions.MatchDispatchMode.AUTO);
            final var measure = codeOf(output, packageName, "measure");
            assertEquals(0, count(measure, InvokeDynamicInstruction.class, "typeSwitch"));
            assertEquals(0, count(measure, TableSwitchInstruction.class, null));
            assertTrue(countTypeChecks(measure, Opcode.INSTANCEOF) > 0);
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
            final var compiler = compiler(unit, packageName, output, CompilationOptions.MatchDispatchMode.TYPE_SWITCH);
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
    public void directFormOmitsRestartStateAndSelectsEveryArm() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "matchDirectShape" + suffix;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-match-direct-");
        try {
            compile(packageName, output, CompilationOptions.MatchDispatchMode.TYPE_SWITCH);
            final var direct = codeOf(output, packageName, "direct");
            assertEquals(1, count(direct, InvokeDynamicInstruction.class, "typeSwitch"));
            assertEquals(1, count(direct, TableSwitchInstruction.class, null));
            assertEquals(0, countTypeChecks(direct, Opcode.INSTANCEOF));
            assertEquals("The direct form must not keep a restart loop.", 0, backwardBranches(direct));

            final var restart = codeOf(output, packageName, "measure");
            assertEquals(1, count(restart, InvokeDynamicInstruction.class, "typeSwitch"));
            assertTrue("The restart form must keep its loop back to the call site.", backwardBranches(restart) > 0);

            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
                final var main = loader.loadClass(packageName + ".Main");
                assertEquals(1, main.getMethod("directCircle").invoke(null));
                assertEquals(2, main.getMethod("directSquare").invoke(null));
                assertEquals(3, main.getMethod("directDot").invoke(null));
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void bootstrapMethodInvocationTypeAndLabelOrderMatchTheDesign() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "matchBootstrapShape" + suffix;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-match-bootstrap-");
        try {
            compile(packageName, output, CompilationOptions.MatchDispatchMode.TYPE_SWITCH);
            final var typeSwitch = typeSwitchCall(output, packageName, "measure");
            assertEquals(
                    "The match must link its own typeSwitch call site.",
                    "typeSwitch",
                    typeSwitch.invokedynamic().name().stringValue());
            final var entry = typeSwitch.invokedynamic().bootstrap();
            final var handle = entry.bootstrapMethod().reference();
            assertEquals("java/lang/runtime/SwitchBootstraps", handle.owner().asInternalName());
            assertEquals("typeSwitch", handle.name().stringValue());
            assertEquals(
                    "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;"
                            + "Ljava/lang/invoke/MethodType;[Ljava/lang/Object;)"
                            + "Ljava/lang/invoke/CallSite;",
                    handle.type().stringValue());

            final var labels = new ArrayList<String>();
            for (final var argument : entry.arguments()) {
                labels.add(((ClassEntry) argument).asInternalName());
            }
            assertEquals(
                    "Label order is source order and duplicate labels stay distinct.",
                    List.of(
                            packageName + "/Circle", packageName + "/Circle",
                            packageName + "/Square", packageName + "/Dot"),
                    labels);

            assertEquals("(L" + packageName + "/Shape;I)I", typeSwitch.type().stringValue());
            final var tableSwitch = tableSwitch(codeOf(output, packageName, "measure"));
            assertEquals(
                    List.of(0, 1, 2, 3),
                    tableSwitch.cases().stream()
                            .map(java.lang.classfile.instruction.SwitchCase::caseValue)
                            .toList());
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void evaluationOrderEvaluatesTheScrutineeOnceAndRunsOneArm() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "matchEvalOrder" + suffix;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-match-eval-");
        final var unit = parse("Main.zn", """
                package %s;
                public sealed contract Shape permits Circle, Square {}
                public class Circle is Shape {
                    public property radius: Int;
                    public constructor new;
                }
                public class Square is Shape {
                    public property side: Int;
                    public constructor new;
                }
                fn bump(counter: &Array<Int>): Int {
                    counter[0] = counter[0] + 1;
                    return counter[0];
                }
                fn observe(counter: &Array<Int>, shape: Shape): Shape {
                    counter[0] = counter[0] + 1;
                    return shape;
                }
                fn evaluate(counter: &Array<Int>, shape: Shape): Int = match (observe(counter, shape)) {
                    case Circle.radius(radius) if radius > bump(counter) -> radius;
                    case Square -> 7;
                    case _ -> -1;
                };
                fn circle(value: Int): Shape = Circle.new(value);
                fn square(value: Int): Shape = Square.new(value);
                """.formatted(packageName));
        try {
            final var compiler = compiler(unit, packageName, output, CompilationOptions.MatchDispatchMode.TYPE_SWITCH);
            final var resolution = compiler.resolveWithDiagnostics();
            assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());
            final var compilation = compiler.compileWithDiagnostics();
            assertTrue(compilation.diagnostics().toString(), compilation.successful());
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
                final var main = loader.loadClass(packageName + ".Main");
                final var evaluate = java.util.Arrays.stream(main.getDeclaredMethods())
                        .filter(candidate -> candidate.getName().equals("evaluate"))
                        .findFirst()
                        .orElseThrow(() -> new AssertionError("evaluate not found: "
                                + java.util.Arrays.stream(main.getDeclaredMethods())
                                        .map(java.lang.reflect.Method::getName)
                                        .toList()));
                evaluate.setAccessible(true);

                final var accepted = probe(main, evaluate, 5);
                assertEquals(5, accepted.result());
                assertEquals("Scrutinee and guard must each evaluate once.", 2, accepted.counter());

                final var refuted = probe(main, evaluate, 0);
                assertEquals(-1, refuted.result());
                assertEquals("The refuted guard falls through without a second scrutinee read.", 2, refuted.counter());

                final var other = probe(main, evaluate, -1);
                assertEquals(7, other.result());
                assertEquals("An unselected arm must not evaluate its guard.", 1, other.counter());
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void bootstrappedOutputIsDeterministicAndEveryClassLinks() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "matchDeterminism" + suffix;
        final var first = Files.createTempDirectory(Path.of("target"), "zeron-match-det-a-");
        final var second = Files.createTempDirectory(Path.of("target"), "zeron-match-det-b-");
        try {
            compile(packageName, first, CompilationOptions.MatchDispatchMode.TYPE_SWITCH);
            compile(packageName, second, CompilationOptions.MatchDispatchMode.TYPE_SWITCH);
            assertEquals(classFingerprints(first), classFingerprints(second));
            linkEveryClass(first);
        } finally {
            deleteTree(first);
            deleteTree(second);
        }
    }

    @Test
    public void separatelyCompiledConsumerBuildsTheSameLabelPlan() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "matchSeparate" + suffix;
        final var providerOutput = Files.createTempDirectory(Path.of("target"), "zeron-match-provider-");
        final var consumerOutput = Files.createTempDirectory(Path.of("target"), "zeron-match-consumer-");
        try {
            final var provider = parse("library/Shapes.zn", """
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
                    """.formatted(packageName));
            final var providerCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(provider),
                    packageName + ".Shapes",
                    packageName,
                    List.of(),
                    false,
                    List.of(),
                    com.maruseron.zeron.domain.FunctionBindingRegistry.standard(),
                    providerOutput,
                    new CompilationOptions(CompilationOptions.MatchDispatchMode.TYPE_SWITCH));
            final var providerResolution = providerCompiler.resolveWithDiagnostics();
            assertTrue(
                    providerResolution.errors().toString(),
                    providerResolution.errors().isEmpty());
            assertTrue(providerCompiler.compileWithDiagnostics().successful());

            final var index = com.maruseron.zeron.domain.ZeronLibraryIndex.readFrom(
                    providerOutput.resolve(com.maruseron.zeron.domain.ZeronVersions.API_INDEX_RELATIVE_PATH));
            final var consumer = parse("app/Main.zn", """
                    package %s;
                    fn measure(shape: Shape): Int = match (shape) {
                        case Circle.radius(radius) if radius > 0 -> radius;
                        case Circle.radius(_) -> 0;
                        case Square.side(side) -> side;
                        case Dot -> -1;
                    };
                    """.formatted(packageName));
            final var consumerCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(consumer),
                    packageName + ".Main",
                    packageName,
                    List.of(index),
                    false,
                    List.of(),
                    com.maruseron.zeron.domain.FunctionBindingRegistry.standard(),
                    consumerOutput,
                    new CompilationOptions(CompilationOptions.MatchDispatchMode.TYPE_SWITCH));
            final var consumerResolution = consumerCompiler.resolveWithDiagnostics();
            assertTrue(
                    consumerResolution.errors().toString(),
                    consumerResolution.errors().isEmpty());
            final var consumerCompilation = consumerCompiler.compileWithDiagnostics();
            assertTrue(consumerCompilation.diagnostics().toString(), consumerCompilation.successful());

            final var model = ClassFile.of()
                    .parse(Files.readAllBytes(
                            consumerOutput.resolve(packageName).resolve("Main.class")));
            final var bootstraps =
                    model.findAttribute(Attributes.bootstrapMethods()).orElseThrow();
            final var labels = new ArrayList<String>();
            for (final var argument : bootstraps.bootstrapMethods().getFirst().arguments()) {
                labels.add(((ClassEntry) argument).asInternalName());
            }
            assertEquals(
                    List.of(
                            packageName + "/Circle",
                            packageName + "/Circle",
                            packageName + "/Square",
                            packageName + "/Dot"),
                    labels);
        } finally {
            deleteTree(providerOutput);
            deleteTree(consumerOutput);
        }
    }

    @Test
    public void totalNamedPatternsTakeTheDirectFormAndRefutableOnesRestart() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "matchNamedTotal" + suffix;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-match-named-");
        final var unit = parse("Main.zn", """
                package %s;
                public sealed contract Shape permits Circle, Dot {}
                public class Circle is Shape {
                    public property radius: Int;
                    public constructor new;
                    public pattern magnitude(value: Int) { value = this.radius; }
                    public pattern positive(value: Int) when this.radius > 0 { value = this.radius; }
                }
                public class Dot is Shape {
                    public constructor new;
                }
                fn total(shape: Shape): Int = match (shape) {
                    case Circle.magnitude(value) -> value;
                    case _ -> -1;
                };
                fn refutable(shape: Shape): Int = match (shape) {
                    case Circle.positive(value) -> value;
                    case _ -> -1;
                };
                fn circle(value: Int): Shape = Circle.new(value);
                fn dot(): Shape = Dot.new();
                """.formatted(packageName));
        try {
            final var compiler = compiler(unit, packageName, output, CompilationOptions.MatchDispatchMode.TYPE_SWITCH);
            final var resolution = compiler.resolveWithDiagnostics();
            assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());
            final var compilation = compiler.compileWithDiagnostics();
            assertTrue(compilation.diagnostics().toString(), compilation.successful());

            final var total = codeOf(output, packageName, "total");
            assertEquals(1, count(total, InvokeDynamicInstruction.class, "typeSwitch"));
            assertEquals("A total named pattern cannot refute after its label.", 0, backwardBranches(total));
            final var refutable = codeOf(output, packageName, "refutable");
            assertEquals(1, count(refutable, InvokeDynamicInstruction.class, "typeSwitch"));
            assertTrue("A refutable named pattern keeps the restart form.", backwardBranches(refutable) > 0);

            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
                final var main = loader.loadClass(packageName + ".Main");
                final var circle = main.getMethod("circle", int.class);
                final var dot = main.getMethod("dot");
                final var matchRoot = loader.loadClass(packageName + ".Shape");
                assertEquals(4, main.getMethod("total", matchRoot).invoke(null, circle.invoke(null, 4)));
                assertEquals(-1, main.getMethod("total", matchRoot).invoke(null, dot.invoke(null)));
                assertEquals(4, main.getMethod("refutable", matchRoot).invoke(null, circle.invoke(null, 4)));
                assertEquals(-1, main.getMethod("refutable", matchRoot).invoke(null, circle.invoke(null, 0)));
            }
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

    private static void compile(
            final String packageName, final Path output, final CompilationOptions.MatchDispatchMode mode)
            throws Exception {
        compileSource(packageName, output, SHAPE_SOURCE.formatted(packageName), mode);
    }

    private static void compileSource(
            final String packageName,
            final Path output,
            final String source,
            final CompilationOptions.MatchDispatchMode mode)
            throws Exception {
        final var unit = parse("Main.zn", source);
        final var compiler = compiler(unit, packageName, output, mode);
        final var resolution = compiler.resolveWithDiagnostics();
        assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());
        final var compilation = compiler.compileWithDiagnostics();
        assertTrue(compilation.diagnostics().toString(), compilation.successful());
    }

    private static CompilationService compiler(
            final CompilationUnit unit,
            final String packageName,
            final Path output,
            final CompilationOptions.MatchDispatchMode mode) {
        return CompiledStandardLibraryFixture.forCompilationUnits(
                List.of(unit),
                packageName + ".Main",
                packageName,
                List.of(),
                true,
                List.of(),
                com.maruseron.zeron.domain.FunctionBindingRegistry.standard(),
                output,
                new CompilationOptions(mode));
    }

    private static CodeModel codeOf(final Path output, final String packageName, final String methodName)
            throws Exception {
        final var classFile = output.resolve(packageName).resolve("Main.class");
        final var model = ClassFile.of().parse(Files.readAllBytes(classFile));
        for (final MethodModel method : model.methods()) {
            if (method.methodName().stringValue().equals(methodName)) {
                return method.code().orElseThrow();
            }
        }
        throw new AssertionError("Method not found: " + methodName);
    }

    private static int count(
            final CodeModel code, final Class<? extends CodeElement> type, final String invokedynamicName) {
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

    private record Probe(Object result, int counter) {}

    /// Invokes `evaluate` with a fresh side-effect counter. A negative `value` builds a `Square`.
    private static Probe probe(final Class<?> main, final java.lang.reflect.Method evaluate, final int value)
            throws Exception {
        final var square = value < 0;
        final var intCounter = evaluate.getParameterTypes()[0] == int[].class;
        final var counter = intCounter ? (Object) new int[1] : (Object) new Object[] {0};
        final var shape =
                main.getMethod(square ? "square" : "circle", int.class).invoke(null, square ? -value : value);
        final var result = (Integer) evaluate.invoke(null, new Object[] {counter, shape});
        return new Probe(result, intCounter ? ((int[]) counter)[0] : (Integer) ((Object[]) counter)[0]);
    }

    /// Counts branches whose target precedes them, which is the restart loop and nothing else in
    /// this emitter. The direct form has none.
    private static int backwardBranches(final CodeModel code) {
        final var elements = code.elementStream().toList();
        final var positions = new java.util.IdentityHashMap<java.lang.classfile.Label, Integer>();
        for (var index = 0; index < elements.size(); index++) {
            if (elements.get(index) instanceof LabelTarget target) {
                positions.put(target.label(), index);
            }
        }
        var count = 0;
        for (var index = 0; index < elements.size(); index++) {
            if (elements.get(index) instanceof BranchInstruction branch) {
                final var target = positions.get(branch.target());
                if (target != null && target <= index) count++;
            }
        }
        return count;
    }

    private static TableSwitchInstruction tableSwitch(final CodeModel code) {
        for (final var element : code.elementStream().toList()) {
            if (element instanceof TableSwitchInstruction tableSwitch) return tableSwitch;
        }
        throw new AssertionError("No tableswitch in the measured method.");
    }

    private static InvokeDynamicInstruction typeSwitchCall(
            final Path output, final String packageName, final String methodName) throws Exception {
        for (final var element :
                codeOf(output, packageName, methodName).elementStream().toList()) {
            if (element instanceof InvokeDynamicInstruction dynamic
                    && dynamic.invokedynamic().name().stringValue().equals("typeSwitch")) {
                return dynamic;
            }
        }
        throw new AssertionError("No typeSwitch call site in " + methodName);
    }

    private static List<String> classFingerprints(final Path root) throws Exception {
        final var result = new ArrayList<String>();
        try (final var paths = Files.walk(root)) {
            for (final var path : paths.filter(item -> item.toString().endsWith(".class"))
                    .sorted()
                    .toList()) {
                result.add(root.relativize(path) + ":"
                        + HexFormat.of()
                                .formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path))));
            }
        }
        return result;
    }

    /// Linking every emitted class runs the JVM verifier over the bootstrapped methods, including the
    /// `tableswitch`, the restart blocks, and their stack maps.
    private static void linkEveryClass(final Path output) throws Exception {
        final var names = new ArrayList<String>();
        try (final var paths = Files.walk(output)) {
            for (final var path :
                    paths.filter(item -> item.toString().endsWith(".class")).toList()) {
                final var relative = output.relativize(path).toString().replace('\\', '/');
                names.add(relative.substring(0, relative.length() - ".class".length())
                        .replace('/', '.'));
            }
        }
        try (final var loader = new LinkingLoader(
                new URL[] {output.toUri().toURL()}, MatchTypeSwitchCompilationTest.class.getClassLoader())) {
            for (final var name : names) {
                try {
                    loader.link(name);
                } catch (final Throwable failure) {
                    throw new AssertionError("Failed to link " + name, failure);
                }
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
        return Parser.of(Scanner.from(source, sourcePath).scanTokens()).parseCompilationUnit(sourcePath);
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
