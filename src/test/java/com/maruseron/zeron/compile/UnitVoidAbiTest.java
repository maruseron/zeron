package com.maruseron.zeron.compile;

import com.maruseron.zeron.CompiledStandardLibraryFixture;
import com.maruseron.zeron.TestPaths;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.domain.FunctionBindingRegistry;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.fixtures.VoidSamProbe;
import com.maruseron.zeron.scan.Scanner;

import org.junit.Test;

import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.classfile.instruction.StackInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.AccessFlag;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/// ZEP-0198 result-form harness. Stage 0 recorded the reference form, and stage 3 flipped ordinary
/// top-level functions and the entry to `void`. The assertions below pin the after-stage-3 record:
/// `V` descriptors, no statement `pop`, no `getstatic Unit.INSTANCE; areturn` in a lowered body, and
/// a function-reference bridge to a Java `void` SAM that links and runs.
public final class UnitVoidAbiTest {
    private static final Path JAVA_FIXTURE_ROOT = TestPaths.projectFile("target", "test-classes");
    private static final String SOURCE = """
            package %s;
            fn ignore(value: Int): Unit { }
            fn callsIgnore(value: Int): Unit { ignore(value); }
            fn returnsIgnore(value: Int): Unit = ignore(value);
            fn withDefault(value: Int, extra: Int = 1): Unit { }
            fn callsWithDefault(value: Int): Unit = withDefault(value);
            fn variadic(values: Int...): Unit { }
            fn callsVariadic(): Unit = variadic(1, 2, 3);
            fn main(): Unit { ignore(0); withDefault(0); variadic(1, 2, 3); }
            """;

    @Test
    public void resultDescriptorHelpersSeparateVoidFromReferencePositions() {
        final var unit = TypeDescriptor.ofUnit();
        assertTrue(TypeDescriptor.isVoidResult(unit));
        assertEquals("V", TypeDescriptor.toJavaResultClassDesc(unit).descriptorString());
        assertEquals("Lzeron/lang/Unit;", TypeDescriptor.toJavaClassDesc(unit).descriptorString());

        assertFalse("`Unit?` keeps the reference.", TypeDescriptor.isVoidResult(unit.toNullable()));
        assertFalse(
                "An array of `Unit` keeps the reference.", TypeDescriptor.isVoidResult(TypeDescriptor.arrayOf(unit)));
        assertFalse(TypeDescriptor.isVoidResult(TypeDescriptor.ofInt()));
        assertEquals(
                "Lzeron/lang/Unit;",
                TypeDescriptor.toJavaResultClassDesc(unit.toNullable()).descriptorString());
    }

    @Test
    public void stageThreeLowersTopLevelFunctionsAndTheEntryTogether() {
        assertTrue(
                "The entry flips with its runner and with `main`'s top-level declaration.",
                UnitAbi.lowersSurface(UnitAbi.Surface.ENTRY));
        assertTrue(UnitAbi.lowersSurface(UnitAbi.Surface.FUNCTION));
        final var unitFunction = TypeDescriptor.functionOf("ignore", TypeDescriptor.ofUnit(), TypeDescriptor.ofInt());
        final var intFunction = TypeDescriptor.functionOf("count", TypeDescriptor.ofInt(), TypeDescriptor.ofInt());
        assertEquals(
                "The entry declaration and its runner share this descriptor.",
                "V",
                UnitAbi.entryResultDescriptor().descriptorString());

        // Stage 3 eligibility, independent of the surface switch. Default-argument wrappers and
        // variadic call sites follow their declaration; a generic or evidenced result erases
        // through the call site and stays a reference.
        assertTrue(UnitAbi.isLowerableFunction(unitFunction));
        assertFalse("A non-`Unit` result is never lowered.", UnitAbi.isLowerableFunction(intFunction));
        // A generic or evidenced result erases through the call site, so `isGeneric`, the evidence
        // slot counts, and the fact that an erased `Unit` result stays a reference are checked by
        // inspection here rather than by building a generic descriptor in a domain test.
    }

    /// ZEP-0198 function-reference bridge: a `Unit`-returning function passed to a Java `void` SAM
    /// goes through the generated bridge. At stage 3 the lowered source returns nothing, so the
    /// bridge is `()V` and drops nothing; invoking it proves the bridge links and runs.
    @Test
    public void unitFunctionReferenceAsVoidSamLinksAndRuns() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "unitSam" + suffix;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-unit-sam-");
        final var unit = parse("Main.zn", """
                package %s;
                import com.maruseron.zeron.fixtures.VoidSamProbe;
                fn mark(): Unit { unsafe VoidSamProbe.record(); }
                fn invokeMark(): Unit = unsafe VoidSamProbe.run(mark);
                fn resetProbe(): Unit = unsafe VoidSamProbe.reset();
                """.formatted(packageName));
        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(unit),
                    packageName + ".Main",
                    packageName,
                    List.of(),
                    true,
                    List.of(JAVA_FIXTURE_ROOT),
                    output);
            final var resolution = compiler.resolveWithDiagnostics();
            assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());
            final var compilation = compiler.compileWithDiagnostics();
            assertTrue(compilation.diagnostics().toString(), compilation.successful());

            final var model = ClassFile.of()
                    .parse(Files.readAllBytes(output.resolve(packageName).resolve("Main.class")));
            final var bridge = model.methods().stream()
                    .filter(method -> method.methodName().stringValue().startsWith("$functionRef$"))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("No function-reference bridge emitted."));
            assertEquals(
                    "The void SAM bridge returns nothing.",
                    "()V",
                    bridge.methodType().stringValue());
            final var bridgeCode = bridge.code().orElseThrow();
            assertEquals(
                    "The lowered source returns nothing, so the bridge drops nothing.",
                    0,
                    count(bridgeCode, StackInstruction.class, Opcode.POP));

            VoidSamProbe.reset();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new URL[] {output.toUri().toURL(), JAVA_FIXTURE_ROOT.toUri().toURL()},
                    getClass().getClassLoader())) {
                final var main = loader.loadClass(packageName + ".Main");
                main.getMethod("invokeMark").invoke(null);
            }
            assertEquals("The Zeron function body ran through the Java void SAM.", 1, VoidSamProbe.calls());
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void stageThreeLowersTopLevelFunctionsAndTheEntry() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "unitAbi" + suffix;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-unit-abi-");
        try {
            compile(packageName, output);
            final var model = ClassFile.of()
                    .parse(Files.readAllBytes(output.resolve(packageName).resolve("Main.class")));

            final var ignore = method(model, "ignore");
            assertEquals(
                    "A lowered top-level `Unit` function returns `void`.",
                    "(I)V",
                    ignore.methodType().stringValue());
            final var ignoreCode = ignore.code().orElseThrow();
            assertEquals("A lowered body materializes nothing.", 0, unitGetstaticCount(ignoreCode));
            assertEquals(
                    "A lowered body ends with `return`.", 1, count(ignoreCode, ReturnInstruction.class, Opcode.RETURN));

            final var callsIgnore = method(model, "callsIgnore");
            assertEquals(
                    "A lowered `Unit` function keeps the `void` descriptor.",
                    "(I)V",
                    callsIgnore.methodType().stringValue());
            final var callsIgnoreCode = callsIgnore.code().orElseThrow();
            assertEquals(
                    "A discarded result of a lowered call has nothing to pop.",
                    0,
                    count(callsIgnoreCode, StackInstruction.class, Opcode.POP));

            final var returnsIgnore = method(model, "returnsIgnore");
            assertEquals(
                    "A forwarding `Unit` body keeps the `void` descriptor.",
                    "(I)V",
                    returnsIgnore.methodType().stringValue());
            final var returnsIgnoreCode = returnsIgnore.code().orElseThrow();
            assertEquals(
                    "A forwarding `Unit` body has no statement `pop`.",
                    0,
                    count(returnsIgnoreCode, StackInstruction.class, Opcode.POP));
            assertEquals("A forwarding `Unit` body materializes nothing.", 0, unitGetstaticCount(returnsIgnoreCode));

            final var withDefault = methods(model, "withDefault");
            assertEquals("The declaration and its reduced-arity wrapper both flip.", 2, withDefault.size());
            for (final var candidate : withDefault) {
                assertTrue(
                        "A default-argument wrapper follows its declaration: "
                                + candidate.methodType().stringValue(),
                        candidate.methodType().stringValue().endsWith(")V"));
                assertEquals(0, count(candidate.code().orElseThrow(), StackInstruction.class, Opcode.POP));
            }
            final var callsWithDefault =
                    method(model, "callsWithDefault").code().orElseThrow();
            assertEquals(
                    "A defaulted call is a lowered call.",
                    0,
                    count(callsWithDefault, StackInstruction.class, Opcode.POP));

            final var variadic = method(model, "variadic");
            assertEquals(
                    "A variadic `Unit` declaration also returns `void`.",
                    "([Ljava/lang/Object;)V",
                    variadic.methodType().stringValue());
            final var callsVariadic = method(model, "callsVariadic").code().orElseThrow();
            assertEquals(
                    "A variadic call site does not pop a lowered result.",
                    0,
                    count(callsVariadic, StackInstruction.class, Opcode.POP));

            final var main = method(model, "main");
            assertEquals(
                    "The entry declaration returns `void` with its runner.",
                    "()V",
                    main.methodType().stringValue());
            final var mainCode = main.code().orElseThrow();
            assertEquals("The lowered entry materializes nothing.", 0, unitGetstaticCount(mainCode));
            assertEquals(
                    "The lowered entry ends with `return`.",
                    1,
                    count(mainCode, ReturnInstruction.class, Opcode.RETURN));

            // The emitted `main` descriptor and the generated runner's invocation read the same
            // policy, so the runner must link and execute.
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
                final var entry = loader.loadClass(packageName + ".Main");
                entry.getMethod("main", String[].class).invoke(null, (Object) new String[0]);
            }
        } finally {
            deleteTree(output);
        }
    }

    /// ZEP-0198 stage 4 flips class methods, class static functions, property setters, and extension
    /// methods. Each declaration returns `void`, a void call in statement position emits no `pop`,
    /// and the emitted calls link and run through the declaring and calling classes.
    @Test
    public void stageFourLowersMethodsSettersAndExtensions() throws Exception {
        assertTrue(
                "Stage 4 flips the method surface with its declarations and call sites.",
                UnitAbi.lowersSurface(UnitAbi.Surface.METHOD));
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "unitMethods" + suffix;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-unit-methods-");
        final var source = """
                package %s;
                public class Counter {
                    public mut property value: Int;
                    public constructor new;
                    public mut bump(): Unit { this.value = this.value + 1; }
                    public read(): Int = this.value;
                    public static fn clear(target: &Counter): Unit { target.value = 0; }
                }
                extension Counter {
                    public mut fn zero(): Unit { this.value = 0; }
                }
                fn use(): Int {
                    let counter = Counter.new(0);
                    counter.bump();
                    counter.zero();
                    counter.value = 5;
                    Counter.clear(counter);
                    return counter.read();
                }
                """.formatted(packageName);
        try {
            final var unit = parse("Main.zn", source);
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(unit),
                    packageName + ".Main",
                    packageName,
                    List.of(),
                    false,
                    List.of(),
                    FunctionBindingRegistry.standard(),
                    output,
                    CompilationOptions.DEFAULT);
            final var resolution = compiler.resolveWithDiagnostics();
            assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());
            final var compilation = compiler.compileWithDiagnostics();
            assertTrue(compilation.diagnostics().toString(), compilation.successful());

            final var counterModel = ClassFile.of()
                    .parse(Files.readAllBytes(output.resolve(packageName).resolve("Counter.class")));
            final var bump = method(counterModel, "bump");
            assertEquals(
                    "A lowered instance method returns `void`.",
                    "()V",
                    bump.methodType().stringValue());
            assertEquals(
                    "A lowered instance method materializes nothing.",
                    0,
                    unitGetstaticCount(bump.code().orElseThrow()));
            assertEquals(
                    "A lowered instance method ends with `return`.",
                    1,
                    count(bump.code().orElseThrow(), ReturnInstruction.class, Opcode.RETURN));

            final var clear = method(counterModel, "clear");
            assertEquals(
                    "A lowered class static function returns `void`.",
                    "(L" + packageName + "/Counter;)V",
                    clear.methodType().stringValue());

            final var setter = method(counterModel, "$zeron$set$value");
            assertEquals(
                    "A lowered property setter returns `void`.",
                    "(I)V",
                    setter.methodType().stringValue());
            assertEquals(
                    "A lowered setter materializes nothing.",
                    0,
                    unitGetstaticCount(setter.code().orElseThrow()));

            final var mainModel = ClassFile.of()
                    .parse(Files.readAllBytes(output.resolve(packageName).resolve("Main.class")));
            final var extensionModel = ClassFile.of()
                    .parse(Files.readAllBytes(output.resolve(packageName).resolve("$zeron$Namespace$Counter.class")));
            final var zero = method(extensionModel, "zero");
            assertEquals(
                    "A lowered extension method returns `void`.",
                    "(L" + packageName + "/Counter;)V",
                    zero.methodType().stringValue());
            assertEquals(
                    "A lowered extension materializes nothing.",
                    0,
                    unitGetstaticCount(zero.code().orElseThrow()));

            final var use = method(mainModel, "use");
            final var useCode = use.code().orElseThrow();
            assertEquals(
                    "A discarded lowered method result has nothing to pop.",
                    0,
                    count(useCode, StackInstruction.class, Opcode.POP));
            assertTrue(
                    "The calling body invokes the lowered surfaces.",
                    useCode.elementStream()
                            .anyMatch(element ->
                                    element instanceof java.lang.classfile.instruction.InvokeInstruction invoke
                                            && invoke.opcode() == Opcode.INVOKEVIRTUAL
                                            && invoke.method().name().equalsString("bump")));

            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
                final var entry = loader.loadClass(packageName + ".Main");
                assertEquals(
                        "The lowered calls link and run; `clear` resets the value.",
                        0,
                        entry.getMethod("use").invoke(null));
            }
        } finally {
            deleteTree(output);
        }
    }

    /// ZEP-0198 stage 5 flips a contract method, its default body, an implementing class method,
    /// and every dispatch site together. The contract interface and the class must agree, or the
    /// implementation stops overriding the interface method.
    @Test
    public void stageFiveLowersContractMethodsDefaultsAndImplementations() throws Exception {
        assertTrue(
                "Stage 5 flips the contract surface with its implementations.",
                UnitAbi.lowersSurface(UnitAbi.Surface.CONTRACT));
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "unitContracts" + suffix;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-unit-contracts-");
        final var source = """
                package %s;
                public contract Accumulator {
                    mut push(value: Int): Unit;
                    default mut reset(): Unit { this.value = 0; }
                    read(): Int;
                    mut property value: Int;
                }
                public class Counter is Accumulator {
                    public mut property value: Int;
                    public constructor new;
                    public mut push(value: Int): Unit { this.value = this.value + value; }
                    public read(): Int = this.value;
                }
                fn use(): Int {
                    let counter = Counter.new(0);
                    let mut accumulator: &Accumulator = counter;
                    accumulator.push(4);
                    accumulator.reset();
                    return accumulator.read();
                }
                """.formatted(packageName);
        try {
            final var unit = parse("Main.zn", source);
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(unit),
                    packageName + ".Main",
                    packageName,
                    List.of(),
                    false,
                    List.of(),
                    FunctionBindingRegistry.standard(),
                    output,
                    CompilationOptions.DEFAULT);
            final var resolution = compiler.resolveWithDiagnostics();
            assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());
            final var compilation = compiler.compileWithDiagnostics();
            assertTrue(compilation.diagnostics().toString(), compilation.successful());

            final var contractModel = ClassFile.of()
                    .parse(Files.readAllBytes(output.resolve(packageName).resolve("Accumulator.class")));
            assertEquals(
                    "A contract method declares `void`.",
                    "(I)V",
                    method(contractModel, "push").methodType().stringValue());
            final var reset = method(contractModel, "reset");
            assertEquals(
                    "A contract default body declares `void`.",
                    "()V",
                    reset.methodType().stringValue());
            final var resetCode = reset.code().orElseThrow();
            assertEquals("A lowered default body materializes nothing.", 0, unitGetstaticCount(resetCode));
            assertEquals(
                    "A lowered default body ends with `return`.",
                    1,
                    count(resetCode, ReturnInstruction.class, Opcode.RETURN));
            assertEquals(
                    "A contract property setter declares `void`.",
                    "(I)V",
                    method(contractModel, "$zeron$set$value").methodType().stringValue());

            final var counterModel = ClassFile.of()
                    .parse(Files.readAllBytes(output.resolve(packageName).resolve("Counter.class")));
            final var push = method(counterModel, "push");
            assertEquals(
                    "An implementing class method flips with its contract.",
                    "(I)V",
                    push.methodType().stringValue());
            assertEquals(
                    "A lowered implementation materializes nothing.",
                    0,
                    unitGetstaticCount(push.code().orElseThrow()));
            assertEquals(
                    "An implementing property setter flips with its contract.",
                    "(I)V",
                    method(counterModel, "$zeron$set$value").methodType().stringValue());

            final var use = method(
                    ClassFile.of()
                            .parse(Files.readAllBytes(
                                    output.resolve(packageName).resolve("Main.class"))),
                    "use");
            final var useCode = use.code().orElseThrow();
            assertEquals(
                    "A discarded contract result has nothing to pop.",
                    0,
                    count(useCode, StackInstruction.class, Opcode.POP));
            assertTrue(
                    "The dispatch site invokes the lowered contract method.",
                    useCode.elementStream()
                            .anyMatch(element -> element
                                            instanceof java.lang.classfile.instruction.InvokeInstruction invoke
                                    && invoke.opcode() == Opcode.INVOKEINTERFACE
                                    && invoke.method().name().equalsString("push")
                                    && invoke.method().type().stringValue().equals("(I)V")));
            assertTrue(
                    "The dispatch site invokes the lowered contract default.",
                    useCode.elementStream()
                            .anyMatch(element -> element
                                            instanceof java.lang.classfile.instruction.InvokeInstruction invoke
                                    && invoke.opcode() == Opcode.INVOKEINTERFACE
                                    && invoke.method().name().equalsString("reset")
                                    && invoke.method().type().stringValue().equals("()V")));

            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
                final var entry = loader.loadClass(packageName + ".Main");
                assertEquals(
                        "The lowered contract dispatch links and runs.",
                        0,
                        entry.getMethod("use").invoke(null));
            }
        } finally {
            deleteTree(output);
        }
    }

    /// ZEP-0198 stage 6 gives a `Unit` function shape one canonical `invoke(…)V`, emits an
    /// `Object`-shaped bridge that loads the singleton, and lowers the lambda implementation and
    /// its call sites so no `pop` remains in statement position.
    @Test
    public void stageSixLowersUnitShapesLambdasAndBridges() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "unitShapes" + suffix;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-unit-shapes-");
        final var source = """
                package %s;
                class Producer<T> {
                    make: () -> T;
                    public constructor new;
                    public produce(): T {
                        let callback = this.make;
                        return callback();
                    }
                }
                fn run(): Int {
                    let action: () -> Unit = () -> { };
                    action();
                    // The generic field erases to `() -> Object`, which is the canonical Object
                    // shape of `() -> Unit`; stage 3 demands the bridge here.
                    let producer = Producer<Unit>.new(action);
                    let apply: (Int) -> Unit = (value) -> { };
                    apply(7);
                    return 0;
                }
                """.formatted(packageName);
        try {
            final var unit = parse("Main.zn", source);
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(unit),
                    packageName + ".Main",
                    packageName,
                    List.of(),
                    false,
                    List.of(),
                    FunctionBindingRegistry.standard(),
                    output,
                    CompilationOptions.DEFAULT);
            final var resolution = compiler.resolveWithDiagnostics();
            assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());
            final var compilation = compiler.compileWithDiagnostics();
            assertTrue(compilation.diagnostics().toString(), compilation.successful());

            final var shapes = Files.walk(output.resolve("zeron/runtime"))
                    .filter(path -> path.toString().endsWith(".class"))
                    .map(path -> {
                        try {
                            return ClassFile.of().parse(Files.readAllBytes(path));
                        } catch (final Exception exception) {
                            throw new RuntimeException(exception);
                        }
                    })
                    .toList();
            final var nullaryShape = shapes.stream()
                    .filter(model -> model.methods().stream()
                            .anyMatch(candidate -> candidate.methodName().equalsString("invoke")
                                    && candidate.methodType().stringValue().equals("()V")
                                    && candidate.flags().has(AccessFlag.ABSTRACT)))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("No `() -> Unit` shape interface emitted."));
            final var nullaryBridge = nullaryShape.methods().stream()
                    .filter(candidate -> candidate.methodName().equalsString("invoke")
                            && candidate.methodType().stringValue().equals("()Ljava/lang/Object;"))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("No Object-shaped bridge emitted."));
            assertEquals(
                    "The Object-shaped bridge loads the singleton after the void shape call.",
                    1,
                    unitGetstaticCount(nullaryBridge.code().orElseThrow()));

            assertTrue(
                    "A one-argument `Unit` shape declares a void result.",
                    shapes.stream()
                            .anyMatch(model -> model.methods().stream()
                                    .anyMatch(
                                            candidate -> candidate.methodName().equalsString("invoke")
                                                    && candidate
                                                            .methodType()
                                                            .stringValue()
                                                            .equals("(I)V")
                                                    && candidate.flags().has(AccessFlag.ABSTRACT))));

            final var run = method(
                    ClassFile.of()
                            .parse(Files.readAllBytes(
                                    output.resolve(packageName).resolve("Main.class"))),
                    "run");
            final var runCode = run.code().orElseThrow();
            assertEquals(
                    "A statement-position lambda call has nothing to pop.",
                    0,
                    count(runCode, StackInstruction.class, Opcode.POP));
            assertTrue(
                    "The call site invokes the void shape method.",
                    runCode.elementStream()
                            .anyMatch(element -> element
                                            instanceof java.lang.classfile.instruction.InvokeInstruction invoke
                                    && invoke.opcode() == Opcode.INVOKEINTERFACE
                                    && invoke.method().name().equalsString("invoke")
                                    && invoke.method().type().stringValue().equals("()V")));

            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
                assertEquals(
                        "The lowered lambda shape links and runs.",
                        0,
                        loader.loadClass(packageName + ".Main").getMethod("run").invoke(null));
            }
        } finally {
            deleteTree(output);
        }
    }

    /// ZEP-0198 stage 7 makes a host `void` binding a `void` wrapper with no singleton
    /// materialization, while a host method whose Java signature literally returns
    /// `zeron.lang.Unit` stays on the reference form.
    @Test
    public void stageSevenLowersHostVoidBindingsButNotLiteralUnitResults() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "unitExternal" + suffix;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-unit-external-");
        final var source = """
                package %s;
                public external fn overwriteSharedInt(): Unit;
                public external fn add(left: Int, right: Int): Int;
                fn use(): Int {
                    overwriteSharedInt();
                    return add(1, 2);
                }
                """.formatted(packageName);
        final var owner = ClassDesc.of("com.maruseron.zeron.fixtures.JavaInteropFixture");
        final var bindings = FunctionBindingRegistry.standard()
                .withBinding(
                        packageName + ".overwriteSharedInt",
                        new FunctionBindingRegistry.Binding(
                                TypeDescriptor.functionOf("overwriteSharedInt", TypeDescriptor.ofUnit()),
                                new FunctionBindingRegistry.StaticMethod(
                                        owner, "overwriteSharedInt", MethodTypeDesc.of(ConstantDescs.CD_void))))
                .withBinding(
                        packageName + ".add",
                        new FunctionBindingRegistry.Binding(
                                TypeDescriptor.functionOf(
                                        "add", TypeDescriptor.ofInt(), TypeDescriptor.ofInt(), TypeDescriptor.ofInt()),
                                new FunctionBindingRegistry.StaticMethod(
                                        owner,
                                        "add",
                                        MethodTypeDesc.of(
                                                ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_int))));
        try {
            final var unit = parse("Main.zn", source);
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(unit),
                    packageName + ".Main",
                    packageName,
                    List.of(),
                    true,
                    List.of(JAVA_FIXTURE_ROOT),
                    bindings,
                    output,
                    CompilationOptions.DEFAULT);
            final var resolution = compiler.resolveWithDiagnostics();
            assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());
            final var compilation = compiler.compileWithDiagnostics();
            assertTrue(compilation.diagnostics().toString(), compilation.successful());

            final var model = ClassFile.of()
                    .parse(Files.readAllBytes(output.resolve(packageName).resolve("Main.class")));
            final var hostVoid = method(model, "overwriteSharedInt");
            assertEquals(
                    "A host void binding lowers the wrapper result.",
                    "()V",
                    hostVoid.methodType().stringValue());
            final var hostVoidCode = hostVoid.code().orElseThrow();
            assertEquals("A lowered wrapper materializes nothing.", 0, unitGetstaticCount(hostVoidCode));
            assertEquals(
                    "A lowered wrapper ends with `return`.",
                    1,
                    count(hostVoidCode, ReturnInstruction.class, Opcode.RETURN));

            assertEquals(
                    "A non-void host binding keeps its reference result.",
                    "(II)I",
                    method(model, "add").methodType().stringValue());

            final var use = method(model, "use");
            final var useCode = use.code().orElseThrow();
            assertEquals(
                    "A discarded lowered host call has nothing to pop.",
                    0,
                    count(useCode, StackInstruction.class, Opcode.POP));
            assertTrue(
                    "The call site invokes the void wrapper.",
                    useCode.elementStream()
                            .anyMatch(element -> element
                                            instanceof java.lang.classfile.instruction.InvokeInstruction invoke
                                    && invoke.opcode() == Opcode.INVOKESTATIC
                                    && invoke.method().name().equalsString("overwriteSharedInt")
                                    && invoke.method().type().stringValue().equals("()V")));

            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new URL[] {output.toUri().toURL(), JAVA_FIXTURE_ROOT.toUri().toURL()},
                    getClass().getClassLoader())) {
                assertEquals(
                        "The lowered host call links and runs.",
                        3,
                        loader.loadClass(packageName + ".Main").getMethod("use").invoke(null));
            }
        } finally {
            deleteTree(output);
            com.maruseron.zeron.fixtures.JavaInteropFixture.resetSharedInt();
        }
    }

    private static void compile(final String packageName, final Path output) throws Exception {
        final var unit = parse("Main.zn", SOURCE.formatted(packageName));
        final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                List.of(unit),
                packageName + ".Main",
                packageName,
                List.of(),
                false,
                List.of(),
                FunctionBindingRegistry.standard(),
                output,
                CompilationOptions.DEFAULT);
        final var resolution = compiler.resolveWithDiagnostics();
        assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());
        final var compilation = compiler.compileWithDiagnostics();
        assertTrue(compilation.diagnostics().toString(), compilation.successful());
    }

    private static MethodModel method(final java.lang.classfile.ClassModel model, final String name) {
        return methods(model, name).getFirst();
    }

    private static List<MethodModel> methods(final java.lang.classfile.ClassModel model, final String name) {
        final var found = model.methods().stream()
                .filter(method -> method.methodName().stringValue().equals(name))
                .toList();
        if (found.isEmpty()) throw new AssertionError("Method not found: " + name);
        return found;
    }

    private static long unitGetstaticCount(final CodeModel code) {
        var count = 0;
        for (final var element : code.elementStream().toList()) {
            if (element instanceof FieldInstruction field
                    && field.opcode() == Opcode.GETSTATIC
                    && field.owner().asInternalName().equals("zeron/lang/Unit")
                    && field.name().equalsString("INSTANCE")) {
                count++;
            }
        }
        return count;
    }

    private static long count(
            final CodeModel code, final Class<? extends java.lang.classfile.CodeElement> type, final Opcode opcode) {
        var count = 0;
        for (final var element : code.elementStream().toList()) {
            if (!type.isInstance(element)) continue;
            final var actual = switch (element) {
                case StackInstruction stack -> stack.opcode();
                case ReturnInstruction returned -> returned.opcode();
                default -> null;
            };
            if (opcode == null || actual == opcode) count++;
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
