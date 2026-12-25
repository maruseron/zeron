package com.maruseron.zeron.compile;

import com.maruseron.zeron.CompiledStandardLibraryFixture;

import com.maruseron.zeron.TestPaths;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.scan.Scanner;
import org.junit.Test;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.NewReferenceArrayInstruction;
import java.lang.classfile.instruction.StackInstruction;
import java.lang.classfile.instruction.TypeCheckInstruction;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/// ZEP-0095 stage 3: focused checks for the checkcast peephole, typed pattern carriers,
/// static `using` disposal, and minimized compound-assignment lowering.
public final class BytecodePeepholeEmissionTest {
    private static final Path JAVA_FIXTURE_ROOT = TestPaths.projectFile("target", "test-classes");

    @Test
    public void elidesOnlyGuaranteedCheckcastsAndKeepsRequiredNullChecks() throws Exception {
        final var packageName = "peephole" + suffix();
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-peephole-cast-");
        try {
            compile(parse("Main.zn", """
                    package %s;
                    public contract Named {
                        default label(): String = "named";
                    }
                    public class Thing is Named {
                        public constructor new;
                    }
                    public fn defaultLabel(): String = Thing.new().label();
                    public fn readAny(values: Array<Any>): Any = values[0];
                    public fn readString(values: Array<String>): String = values[0];
                    public fn required(value: String?): String = value!!;
                    """.formatted(packageName)), packageName, output, false, List.of());

            final var main = mainClass(output, packageName);
            final var defaultLabel = method(main, "defaultLabel");
            assertFalse("A default contract call on an implementing class needs no checkcast.",
                    checkcasts(defaultLabel).stream()
                            .anyMatch(type -> type.equals(packageName + "/Named")));
            final var readAny = method(main, "readAny");
            assertFalse("Array<Any> reads need no checkcast to Object.",
                    checkcasts(readAny).stream().anyMatch(type -> type.equals("java/lang/Object")));
            assertTrue("Array<String> reads still need a checkcast to String.",
                    checkcasts(method(main, "readString")).contains("java/lang/String"));
            assertTrue("A nullable source still requires its explicit null check.",
                    invocations(method(main, "required")).stream()
                            .anyMatch(call -> call.equals("java/util/Objects#requireNonNull")
                                    || call.equals("zeron/runtime/JavaArraySupport#requireNonNull")));
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void namedPatternsUseATypedCarrierAndKeepTheLegacyHelper() throws Exception {
        final var packageName = "peephole" + suffix();
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-peephole-pattern-");
        try {
            compile(parse("Main.zn", """
                    package %s;
                    public class Box {
                        public property value: Int;
                        public property label: String;
                        public constructor new;
                        public pattern pair(value: Int, label: String) {
                            value = this.value;
                            label = this.label;
                        }
                    }
                    public fn read(box: Box): String = match (box) {
                        case Box.pair(value, label) -> label + value;
                    };
                    public fn use(): String = read(Box.new(7, "v"));
                    """.formatted(packageName)), packageName, output, false, List.of());

            final var main = mainClass(output, packageName);
            final var read = method(main, "read");
            assertTrue("Same-compilation pattern reads use the typed helper.",
                    invocations(read).contains(packageName + "/Box#$zeron$pattern$pair$typed"));
            assertFalse("Same-compilation pattern reads avoid the Object[] helper.",
                    invocations(read).contains(packageName + "/Box#$zeron$pattern$pair"));

            final var carrierPath = output.resolve(packageName.replace('.', '/')
                    + "/Box$zeron$pattern$pair$result.class");
            assertTrue("The typed pattern carrier class must be emitted.",
                    Files.exists(carrierPath));
            final var carrier = ClassFile.of().parse(carrierPath);
            assertEquals("I", carrier.fields().stream()
                    .filter(field -> field.fieldName().equalsString("value$0"))
                    .findFirst().orElseThrow().fieldType().stringValue());
            assertEquals("Ljava/lang/String;", carrier.fields().stream()
                    .filter(field -> field.fieldName().equalsString("value$1"))
                    .findFirst().orElseThrow().fieldType().stringValue());

            final var box = ClassFile.of().parse(output.resolve(packageName.replace('.', '/')
                    + "/Box.class"));
            assertEquals(List.of("()[Ljava/lang/Object;"), box.methods().stream()
                    .filter(candidate -> candidate.methodName().equalsString("$zeron$pattern$pair"))
                    .map(candidate -> candidate.methodType().stringValue())
                    .toList());
            assertTrue("The typed helper stays beside the legacy Object[] helper.",
                    box.methods().stream().anyMatch(candidate -> candidate.methodName()
                            .equalsString("$zeron$pattern$pair$typed")));

            try (final var loader = loader(output)) {
                final var holder = loader.loadClass(packageName + ".Main");
                assertEquals("v7", holder.getMethod("use").invoke(null));
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void usingDisposesThroughLocalsWithoutAnObjectArray() throws Exception {
        final var packageName = "peephole" + suffix();
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-peephole-using-");
        try {
            compile(parse("Main.zn", """
                    package %s;
                    import zeron.resource.Disposable;
                    public class Flag is Disposable {
                        state: &Array<Int>;
                        id: Int;
                        public scoped mut dispose(): Unit {
                            this.state[this.state[0] + 1] = this.id;
                            this.state[0] = this.state[0] + 1;
                        }
                    }
                    public fn disposeTwo(state: &Array<Int>): Int {
                        using (
                            let first: &Flag = Flag.new(state, 1),
                            let second: &Flag = Flag.new(state, 2)
                        ) {}
                        return state[0] * 100 + state[1] * 10 + state[2];
                    }
                    public fn run(): Int {
                        let state: &Array<Int> = [0, 0, 0];
                        return disposeTwo(state);
                    }
                    """.formatted(packageName)), packageName, output, true, List.of());

            final var main = mainClass(output, packageName);
            final var disposeTwo = method(main, "disposeTwo");
            assertFalse("Static using disposal must not allocate an Object[].",
                    objectArrayAllocations(disposeTwo) > 0);
            assertTrue("Static using disposal calls the per-arity helper.",
                    invocations(disposeTwo).contains(
                            "zeron/runtime/ResourceSupport#dispose$2"));
            assertFalse("Static using disposal does not call the array helper.",
                    invocations(disposeTwo).contains("zeron/runtime/ResourceSupport#dispose"));

            final var support = ClassFile.of().parse(
                    output.resolve("zeron/runtime/ResourceSupport.class"));
            assertTrue("The legacy array disposal method remains available.",
                    support.methods().stream().anyMatch(candidate -> candidate.methodName()
                            .equalsString("dispose") && candidate.methodType().stringValue()
                            .equals("([Ljava/lang/Object;ILjava/lang/Throwable;)Ljava/lang/Throwable;")));
            assertTrue("The per-arity disposal method must be emitted.",
                    support.methods().stream().anyMatch(candidate -> candidate.methodName()
                            .equalsString("dispose$2") && candidate.methodType().stringValue()
                            .equals("(Ljava/lang/Object;Ljava/lang/Object;ILjava/lang/Throwable;)"
                                    + "Ljava/lang/Throwable;")));

            try (final var loader = loader(output)) {
                final var holder = loader.loadClass(packageName + ".Main");
                assertEquals(221, holder.getMethod("run").invoke(null));
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void compoundAssignmentsEvaluateReceiversOnceAndAvoidStatementDuplication()
            throws Exception {
        final var packageName = "peephole" + suffix();
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-peephole-compound-");
        try {
            compile(parse("Main.zn", """
                    package %s;
                    public class Counter {
                        valueBacking: Int;
                        public constructor new;
                        public mut property value: Int {
                            get = this.valueBacking;
                            set(next) { this.valueBacking = next; }
                        }
                    }
                    public fn pick(counter: &Counter, calls: &Array<Int>): &Counter {
                        calls[0] = calls[0] + 1;
                        return counter;
                    }
                    public fn statement(counter: &Counter): Int {
                        counter.value += 2;
                        return counter.value;
                    }
                    public fn expression(counter: &Counter): Int = counter.value += 3;
                    public fn run(): Int {
                        let counter = Counter.new(0);
                        let calls: &Array<Int> = [0];
                        counter.value = 10;
                        let first = statement(counter);
                        let second = expression(counter);
                        pick(counter, calls).value += 4;
                        return calls[0] * 10000 + first * 100 + second * 10 + counter.value;
                    }
                    """.formatted(packageName)), packageName, output, false, List.of());

            final var main = mainClass(output, packageName);
            assertFalse("A property compound statement must not duplicate its result.",
                    hasStackOpcode(method(main, "statement"), Opcode.DUP_X1));
            assertTrue("An expression compound assignment still keeps its result.",
                    hasStackOpcode(method(main, "expression"), Opcode.DUP_X1));

            try (final var loader = loader(output)) {
                final var holder = loader.loadClass(packageName + ".Main");
                assertEquals(11369, holder.getMethod("run").invoke(null));
            }

            final var javaOutput = Files.createTempDirectory(Path.of("target"),
                    "zeron-peephole-java-compound-");
            try {
                final var javaPackage = "peepholejava" + suffix();
                compile(parse("JavaField.zn", """
                        package %s;
                        import com.maruseron.zeron.fixtures.JavaInteropFixture as Fixture;
                        public fn write(): Int {
                            let fixture: &Fixture = unsafe Fixture.new(1);
                            unsafe (fixture.publicValue += 4);
                            return unsafe fixture.publicValue;
                        }
                        public fn value(): Int {
                            let fixture: &Fixture = unsafe Fixture.new(1);
                            let assigned = unsafe (fixture.publicValue += 5);
                            return assigned * 10 + unsafe fixture.publicValue;
                        }
                        """.formatted(javaPackage)), javaPackage, javaOutput, false,
                        List.of(JAVA_FIXTURE_ROOT));
                assertTrue("A Java field compound expression still keeps its result.",
                        hasStackOpcode(method(mainClass(javaOutput, javaPackage), "value"),
                                Opcode.DUP_X1));
                try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(new URL[]{
                        javaOutput.toUri().toURL(), JAVA_FIXTURE_ROOT.toUri().toURL()},
                        getClass().getClassLoader())) {
                    final var holder = loader.loadClass(javaPackage + ".Main");
                    assertEquals(4, holder.getMethod("write").invoke(null));
                    assertEquals(55, holder.getMethod("value").invoke(null));
                }
            } finally {
                deleteTree(javaOutput);
            }
        } finally {
            deleteTree(output);
        }
    }

    private static void compile(final CompilationUnit unit, final String packageName,
                                final Path output, final boolean bundleStandardLibrarySources,
                                final List<Path> javaRoots) throws Exception {
        final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(List.of(unit),
                packageName + ".Main", packageName, List.of(), bundleStandardLibrarySources,
                javaRoots, output);
        compiler.resolve();
        compiler.compile();
    }

    private static ClassModel mainClass(final Path output, final String packageName)
            throws IOException {
        return ClassFile.of().parse(output.resolve(packageName.replace('.', '/')
                + "/Main.class"));
    }

    private static MethodModel method(final ClassModel model, final String name) {
        return model.methods().stream()
                .filter(candidate -> candidate.methodName().equalsString(name))
                .findFirst().orElseThrow();
    }

    private static List<CodeElement> code(final MethodModel method) {
        return method.code().orElseThrow().elementStream().toList();
    }

    private static List<String> checkcasts(final MethodModel method) {
        return code(method).stream()
                .filter(TypeCheckInstruction.class::isInstance)
                .map(TypeCheckInstruction.class::cast)
                .filter(checkcast -> checkcast.opcode() == Opcode.CHECKCAST)
                .map(checkcast -> checkcast.type().asInternalName())
                .toList();
    }

    private static List<String> invocations(final MethodModel method) {
        return code(method).stream()
                .filter(InvokeInstruction.class::isInstance)
                .map(InvokeInstruction.class::cast)
                .map(invoke -> invoke.owner().asInternalName() + "#"
                        + invoke.name().stringValue())
                .toList();
    }

    private static long objectArrayAllocations(final MethodModel method) {
        return code(method).stream()
                .filter(NewReferenceArrayInstruction.class::isInstance)
                .map(NewReferenceArrayInstruction.class::cast)
                .filter(array -> array.componentType().asInternalName().equals("java/lang/Object"))
                .count();
    }

    private static boolean hasStackOpcode(final MethodModel method, final Opcode opcode) {
        return code(method).stream()
                .filter(StackInstruction.class::isInstance)
                .map(StackInstruction.class::cast)
                .anyMatch(instruction -> instruction.opcode() == opcode);
    }

    private static URLClassLoader loader(final Path output) throws Exception {
        return CompiledStandardLibraryFixture.urlClassLoader(new URL[]{output.toUri().toURL()},
                BytecodePeepholeEmissionTest.class.getClassLoader());
    }

    private static CompilationUnit parse(final String sourcePath, final String source) {
        return Parser.of(Scanner.from(source, sourcePath).scanTokens())
                .parseCompilationUnit(sourcePath);
    }

    private static String suffix() {
        return UUID.randomUUID().toString().replace("-", "");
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
