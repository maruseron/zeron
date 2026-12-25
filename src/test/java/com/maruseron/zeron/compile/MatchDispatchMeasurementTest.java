package com.maruseron.zeron.compile;

import com.maruseron.zeron.CompiledStandardLibraryFixture;

import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.scan.Scanner;
import org.junit.Test;

import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.BranchInstruction;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.TableSwitchInstruction;
import java.lang.classfile.instruction.TypeCheckInstruction;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/// ZEP-0183 section 9: the measured host-class comparison between the chain and the bootstrapped
/// path, and the ZEP-0095 gate decision that follows from it. The sources are generated at test
/// time from the manifest below, so no variant is committed.
///
/// The measured result is that one `typeSwitch` call site costs a fixed bootstrap constant-pool
/// block per class (~343 bytes) that the per-label jump table never repays: the direct form emits
/// fewer instructions and roughly half the branches of the chain, and since a single-site arm binds
/// its case label as the arm label, stack-map frames stay within one of the chain, but the host class
/// is still about 320 bytes larger for every shape in this corpus. Throughput is parity for plain
/// matches and 1.35–1.52× slower on the guarded restart path, and each linked site adds one hidden
/// class. `auto` passed the gate on 2026-12-08 under the revised criterion — a bounded per-class
/// increase traded against a structural win — and selects the direct form; it may never select the
/// restart form. If the emission or the JDK linkage cost changes, this test fails on purpose so the
/// gate is re-decided rather than silently inherited.
public final class MatchDispatchMeasurementTest {
    private static final List<Fixture> FIXTURES = List.of(
            new Fixture("twoClasses", 2, 2, PatternKind.PLAIN),
            new Fixture("threeClasses", 3, 3, PatternKind.PLAIN),
            new Fixture("fourClasses", 4, 4, PatternKind.PLAIN),
            new Fixture("sixClasses", 6, 6, PatternKind.PLAIN),
            new Fixture("eightClasses", 8, 8, PatternKind.PLAIN),
            new Fixture("sixteenClasses", 16, 16, PatternKind.PLAIN),
            new Fixture("duplicateLabels", 3, 9, PatternKind.NESTED),
            new Fixture("guardedDuplicateLabels", 3, 9, PatternKind.GUARDED));

    private enum PatternKind {
        /// A plain top-level class test: the total, unguarded case that takes the direct form.
        PLAIN,
        /// A refutable nested literal test: duplicate labels without a guard, so the restart form.
        NESTED,
        /// A guard after nested extraction: the restart form.
        GUARDED
    }

    private record Fixture(String name, int classes, int arms, PatternKind kind) {}

    @Test
    public void bootstrappedHostClassCostStaysWithinTheRevisedGate() throws Exception {
        System.out.println("fixture,chainBytes,switchBytes,chainElements,switchElements,"
                + "chainFrames,switchFrames,chainInstanceOf,switchInstanceOf,"
                + "chainBranches,switchBranches,tableswitch,indy");
        var bootstrappedFixtures = 0;
        for (final var fixture : FIXTURES) {
            final var chain = measure(fixture, CompilationOptions.MatchDispatchMode.CHAIN);
            final var bootstrapped = measure(fixture,
                    CompilationOptions.MatchDispatchMode.TYPE_SWITCH);
            System.out.printf(java.util.Locale.ROOT, "%s,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d%n",
                    fixture.name(), chain.bytes(), bootstrapped.bytes(), chain.elements(),
                    bootstrapped.elements(), chain.frames(), bootstrapped.frames(),
                    chain.instanceOf(), bootstrapped.instanceOf(), chain.branches(),
                    bootstrapped.branches(), bootstrapped.tableswitch(), bootstrapped.indy());

            assertEquals("The bootstrapped path must emit exactly one call site per match.",
                    1, bootstrapped.indy());
            assertEquals("The bootstrapped path must remove the top-level instanceof chain.",
                    0, bootstrapped.instanceOf());
            assertEquals("The bootstrapped path must select with one tableswitch.",
                    1, bootstrapped.tableswitch());
            assertEquals("The chain must keep its instanceof chain.", fixture.arms(),
                    chain.instanceOf());
            if (fixture.kind() == PatternKind.PLAIN) {
                // A single-site arm binds its case label as its arm label, so the direct form adds
                // one branch target per match instead of one per case and one per arm.
                assertEquals(fixture.name() + ": the direct form must keep stack-map frames within "
                                + "one of the chain (" + bootstrapped.frames() + " vs "
                                + chain.frames() + "). If this grows, a case label and an arm label "
                                + "diverged again; frames were one of the costs the gate counted.",
                        chain.frames() + 1, bootstrapped.frames());
                assertTrue(fixture.name() + ": the direct form must emit fewer instructions than "
                                + "the chain (" + bootstrapped.elements() + " vs "
                                + chain.elements() + " elements).",
                        bootstrapped.elements() < chain.elements());
                assertTrue(fixture.name() + ": the direct form must emit fewer branches than the "
                                + "chain (" + bootstrapped.branches() + " vs "
                                + chain.branches() + ").",
                        bootstrapped.branches() < chain.branches());
            } else {
                // Duplicate labels put several cases on one arm, so each keeps its own jump and frame.
                assertTrue(fixture.name() + ": arms with several sites keep one frame per case ("
                                + bootstrapped.frames() + " vs " + chain.frames() + ").",
                        bootstrapped.frames() > chain.frames());
            }
            final var growth = bootstrapped.bytes() - chain.bytes();
            assertTrue(fixture.name() + ": the bootstrapped host class must stay larger than the "
                            + "chain (" + bootstrapped.bytes() + " vs " + chain.bytes()
                            + " bytes); a smaller class is a better gate term than the revised "
                            + "criterion records.",
                    growth > 0);
            if (fixture.kind() == PatternKind.PLAIN) {
                // The restart form is forced-only, so only the direct form is bound by the gate.
                assertTrue(fixture.name() + ": the net host growth is " + growth + " bytes, above "
                                + "the 340-byte bound the revised ZEP-0183 criterion accepts for the "
                                + "default path. Re-run the gate before keeping the direct form on "
                                + "by default.",
                        growth <= 340);
            }
            bootstrappedFixtures++;
        }
        assertTrue("The measurement corpus must exercise the bootstrapped path.",
                bootstrappedFixtures == FIXTURES.size());
        assertTrue("`auto` must resolve to the direct form: the revised gate passed on 2026-12-08.",
                CompilationOptions.AUTO_TYPE_SWITCH_GATE_PASSED);
        assertTrue("`auto` must select the direct form for an eligible plan.",
                ExpressionFlowEmitter.shouldBootstrapMatch(
                        CompilationOptions.MatchDispatchMode.AUTO,
                        CompilationOptions.AUTO_TYPE_SWITCH_GATE_PASSED, true, 16, 16));
    }

    /// The form split is the part of the gate that does not depend on the measurement: even a
    /// passing size gate may not put the restart form on the default path.
    @Test
    public void autoNeverSelectsTheRestartForm() {
        for (final var mode : CompilationOptions.MatchDispatchMode.values()) {
            assertEquals(mode == CompilationOptions.MatchDispatchMode.TYPE_SWITCH,
                    ExpressionFlowEmitter.shouldBootstrapMatch(mode, true, false, 9, 3));
        }
        assertFalse("A passing gate must not select the restart form.",
                ExpressionFlowEmitter.shouldBootstrapMatch(
                        CompilationOptions.MatchDispatchMode.AUTO, true, false, 16, 16));
        assertTrue(ExpressionFlowEmitter.shouldBootstrapMatch(
                CompilationOptions.MatchDispatchMode.AUTO, true, true, 16, 16));
        assertFalse(ExpressionFlowEmitter.shouldBootstrapMatch(
                CompilationOptions.MatchDispatchMode.AUTO, true, true, 3, 3));
        assertFalse(ExpressionFlowEmitter.shouldBootstrapMatch(
                CompilationOptions.MatchDispatchMode.AUTO, false, true, 16, 16));
        assertTrue("The revised gate passed, so `auto` resolves to the direct form.",
                CompilationOptions.AUTO_TYPE_SWITCH_GATE_PASSED);
    }

    private static Measurement measure(final Fixture fixture,
                                       final CompilationOptions.MatchDispatchMode mode)
            throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "matchMeasure" + suffix;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-match-measure-");
        try {
            compile(packageName, fixture, output, mode, false);
            final var classFile = output.resolve(packageName).resolve("Main.class");
            final var model = ClassFile.of().parse(Files.readAllBytes(classFile));
            final var classify = method(model, "classify").code().orElseThrow();
            return new Measurement(Files.size(classFile), elements(classify), frames(classify),
                    countTypeChecks(classify, Opcode.INSTANCEOF), countBranches(classify),
                    count(classify, TableSwitchInstruction.class),
                    count(classify, InvokeDynamicInstruction.class));
        } finally {
            deleteTree(output);
        }
    }

    private record Measurement(long bytes, long elements, long frames, long instanceOf, long branches,
                               long tableswitch, long indy) {
    }

    private static long frames(final CodeModel code) {
        return code.findAttribute(java.lang.classfile.Attributes.stackMapTable())
                .map(table -> table.entries().size())
                .orElse(0);
    }

    private record Runtime(double nsPerOp, long firstCallNs, int hiddenClasses) {}

    /// ZEP-0183 section 9: match throughput, first-call (linkage) time, and the runtime hidden-class
    /// count. Each mode runs in its own JVM so the JIT profile and bootstrap linkage belong to that
    /// mode only. This is a smoke-level benchmark, not a JMH harness: the bound is deliberately wide
    /// and the printed numbers are the record.
    @Test
    public void bootstrappedThroughputAndLinkageStayNearTheChain() throws Exception {
        System.out.println("fixture,chainNsPerOp,switchNsPerOp,ratio,chainFirstCallNs,"
                + "switchFirstCallNs,chainHidden,switchHidden");
        for (final var fixture : List.of(
                new Fixture("twoClasses", 2, 2, PatternKind.PLAIN),
                new Fixture("threeClasses", 3, 3, PatternKind.PLAIN),
                new Fixture("eightClasses", 8, 8, PatternKind.PLAIN),
                new Fixture("sixteenClasses", 16, 16, PatternKind.PLAIN),
                new Fixture("guardedDuplicateLabels", 3, 9, PatternKind.GUARDED))) {
            // Two JVMs per mode: the minimum across runs discards scheduler and JIT-tiering noise.
            final var chain = faster(measureRuntime(fixture, CompilationOptions.MatchDispatchMode.CHAIN),
                    measureRuntime(fixture, CompilationOptions.MatchDispatchMode.CHAIN));
            final var bootstrapped = faster(
                    measureRuntime(fixture, CompilationOptions.MatchDispatchMode.TYPE_SWITCH),
                    measureRuntime(fixture, CompilationOptions.MatchDispatchMode.TYPE_SWITCH));
            final var ratio = bootstrapped.nsPerOp() / chain.nsPerOp();
            System.out.printf(java.util.Locale.ROOT, "%s,%.3f,%.3f,%.2f,%d,%d,%d,%d%n",
                    fixture.name(), chain.nsPerOp(), bootstrapped.nsPerOp(), ratio,
                    chain.firstCallNs(), bootstrapped.firstCallNs(), chain.hiddenClasses(),
                    bootstrapped.hiddenClasses());

            assertEquals("The bootstrapped path must add exactly one hidden decision class per "
                            + "linked call site and the chain must add none.",
                    1, bootstrapped.hiddenClasses());
            assertEquals(0, chain.hiddenClasses());
            // The direct form measured 0.99–1.16× and the restart form 1.35–1.52× across runs; the
            // bounds are smoke-level guards against a gross regression, not a specification.
            final var bound = fixture.kind() == PatternKind.PLAIN ? 1.5 : 2.5;
            assertTrue(fixture.name() + ": the bootstrapped match is "
                            + String.format(java.util.Locale.ROOT, "%.2f", ratio)
                            + "x the chain per operation ("
                            + String.format(java.util.Locale.ROOT, "%.3f", bootstrapped.nsPerOp())
                            + " vs "
                            + String.format(java.util.Locale.ROOT, "%.3f", chain.nsPerOp())
                            + " ns, bound " + bound + "); the direct form must stay near chain "
                            + "throughput and the restart form must not regress further.",
                    ratio < bound);
        }
    }

    private static Runtime faster(final Runtime first, final Runtime second) {
        return second.nsPerOp() < first.nsPerOp() ? second : first;
    }

    private static Runtime measureRuntime(final Fixture fixture,
                                          final CompilationOptions.MatchDispatchMode mode)
            throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "matchRuntime" + suffix;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-match-runtime-");
        try {
            compile(packageName, fixture, output, mode, true);
            final var javaExecutable =
                    Path.of(System.getProperty("java.home"), "bin", "java").toString();
            // Surefire forks use isolated working directories, so resolve the probe's own classpath
            // root instead of assuming `target/test-classes` is relative to the current directory.
            final var classpath = Path.of(MatchThroughputProbe.class.getProtectionDomain()
                    .getCodeSource().getLocation().toURI()).toString();
            final var process = new ProcessBuilder(javaExecutable, "-Xlog:class+load=info",
                    "-cp", classpath,
                    MatchThroughputProbe.class.getName(),
                    output.toAbsolutePath().toString(),
                    packageName + ".Main",
                    Integer.toString(fixture.classes()), "200000", "15")
                    .redirectErrorStream(true)
                    .start();
            final var text = new String(process.getInputStream().readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8);
            final var exitCode = process.waitFor();
            assertEquals("probe failed for " + fixture.name() + "\n" + probeLog(text),
                    0, exitCode);

            final var hidden = (int) text.lines()
                    .filter(line -> line.contains("class,load"))
                    .filter(line -> line.contains("$$TypeSwitch"))
                    .count();
            final var result = text.lines()
                    .filter(line -> line.startsWith("RESULT "))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("no RESULT line\n" + text));
            final var values = new java.util.HashMap<String, String>();
            for (final var pair : result.substring("RESULT ".length()).split(" ")) {
                final var parts = pair.split("=");
                if (parts.length == 2) values.put(parts[0], parts[1]);
            }
            return new Runtime(Double.parseDouble(values.get("nsPerOp")),
                    Long.parseLong(values.get("firstCallNs")), hidden);
        } finally {
            deleteTree(output);
        }
    }

    /// The probe runs with class-load logging, which would otherwise bury a failure. Only the
    /// program's own lines and stack traces are worth reporting.
    private static String probeLog(final String text) {
        return String.join("\n", text.lines()
                .filter(line -> !line.contains("[class,load]"))
                .toList());
    }

    /// Adds a driver loop and an instance factory so one reflective call times the whole run.
    private static String benchSource(final String packageName, final Fixture fixture) {
        final var text = new StringBuilder(source(packageName, fixture));
        text.append("fn make(index: Int): Shape {\n");
        for (var index = 0; index < fixture.classes(); index++) {
            text.append("    if (index == ").append(index).append(") { return Case")
                    .append(index).append(".new(1); }\n");
        }
        text.append("    return Case0.new(1);\n");
        text.append("};\n");
        text.append("fn bench(values: Array<Shape>): Int {\n");
        text.append("    let mut total = 0;\n");
        text.append("    for (let value in values) { total = total * 31 + classify(value); }\n");
        text.append("    return total;\n");
        text.append("};\n");
        return text.toString();
    }

    private static void compile(final String packageName, final Fixture fixture, final Path output,
                                final CompilationOptions.MatchDispatchMode mode,
                                final boolean withBench) throws Exception {
        final var unit = parse("Main.zn", withBench
                ? benchSource(packageName, fixture) : source(packageName, fixture));
        final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(List.of(unit),
                packageName + ".Main", packageName, List.of(), false, List.of(),
                com.maruseron.zeron.domain.FunctionBindingRegistry.standard(), output,
                new CompilationOptions(mode));
        final var resolution = compiler.resolveWithDiagnostics();
        assertTrue(fixture.name() + ": " + resolution.errors(), resolution.errors().isEmpty());
        final var compilation = compiler.compileWithDiagnostics();
        assertTrue(fixture.name() + ": " + compilation.diagnostics(), compilation.successful());
    }

    private static String source(final String packageName, final Fixture fixture) {
        final var text = new StringBuilder();
        text.append("package ").append(packageName).append(";\n");
        text.append("public sealed contract Shape permits ");
        for (var index = 0; index < fixture.classes(); index++) {
            if (index > 0) text.append(", ");
            text.append("Case").append(index);
        }
        text.append(" {}\n");
        for (var index = 0; index < fixture.classes(); index++) {
            text.append("public class Case").append(index).append(" is Shape {\n");
            text.append("    public property value: Int;\n");
            text.append("    public constructor new;\n");
            text.append("}\n");
        }
        text.append("fn classify(shape: Shape): Int = match (shape) {\n");
        for (var index = 0; index < fixture.arms(); index++) {
            final var target = "Case" + (index % fixture.classes());
            switch (fixture.kind()) {
                case PLAIN -> text.append("    case ").append(target).append(" -> ")
                        .append(index).append(";\n");
                case NESTED -> text.append("    case ").append(target).append(".value(")
                        .append(index).append(") -> ").append(index).append(";\n");
                case GUARDED -> text.append("    case ").append(target)
                        .append(".value(value) if value >= ").append(index)
                        .append(" -> value;\n");
            }
        }
        if (fixture.kind() != PatternKind.PLAIN) text.append("    case _ -> -1;\n");
        text.append("};\n");
        return text.toString();
    }

    private static MethodModel method(final java.lang.classfile.ClassModel model, final String name) {
        for (final MethodModel method : model.methods()) {
            if (method.methodName().stringValue().equals(name)) return method;
        }
        throw new AssertionError("Method not found: " + name);
    }

    private static long elements(final CodeModel code) {
        return code.elementStream().count();
    }

    private static long count(final CodeModel code, final Class<? extends CodeElement> type) {
        return code.elementStream().filter(type::isInstance).count();
    }

    private static long countTypeChecks(final CodeModel code, final Opcode opcode) {
        var count = 0;
        for (final var element : code.elementStream().toList()) {
            if (element instanceof TypeCheckInstruction typeCheck && typeCheck.opcode() == opcode) {
                count++;
            }
        }
        return count;
    }

    private static long countBranches(final CodeModel code) {
        return code.elementStream().filter(BranchInstruction.class::isInstance).count();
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
