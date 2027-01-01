package com.maruseron.zeron.compile;

import com.maruseron.zeron.CompiledStandardLibraryFixture;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.domain.FunctionBindingRegistry;
import com.maruseron.zeron.domain.FunctionShapeKey;
import com.maruseron.zeron.domain.FunctionShapeNames;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.ZeronLibraryIndex;
import com.maruseron.zeron.domain.ZeronVersions;
import com.maruseron.zeron.scan.Scanner;

import org.junit.Test;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;
import java.lang.reflect.AccessFlag;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/// ZEP-0199 harness. Stage 0 recorded the before-state for lambda placement, adapter emission, and
/// shape naming; stage 1 flipped the placement assertions, stage 2 flipped adapter duplication,
/// stage 3 flipped the eager `Object` shape, and stage 4 flipped the shape-name form and pinned the
/// provider-index name. The helpers read emitted class files directly, so each stage compares
/// structure instead of relying on a manual `javap` pass.
public final class LambdaEmissionTest {
    private static final String CLASS_PREFIX = "zeron.runtime.Lambda$V3$";

    @Test
    public void placesLambdaBodiesInTheirDeclaringOwner() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "lambdaPlacement" + suffix;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-lambda-placement-");
        final var source = """
                package %s;
                public class Holder {
                    public mut property value: Int;
                    public constructor new;
                    public make(): () -> Int {
                        let current = this.value;
                        return () -> current;
                    }
                    public run(): Int {
                        let read = make();
                        return read();
                    }
                }
                fn top(): () -> Int {
                    let local = 4;
                    return () -> local;
                }
                fn runTop(): Int {
                    let callback = top();
                    return callback();
                }
                fn runHolder(): Int {
                    let holder = Holder.new(7);
                    return holder.run();
                }
                """.formatted(packageName);
        try {
            final var unit = parse("Main.zn", source);
            compile(List.of(unit), packageName + ".Main", packageName, output);

            final var main = classModel(output, packageName + ".Main");
            final var holder = classModel(output, packageName + ".Holder");
            assertEquals("The top-level lambda stays in the entry holder.", 1, lambdaMethods(main));
            assertEquals("The class lambda is emitted in its declaring class.", 1, lambdaMethods(holder));
            assertTrue(
                    "The class lambda is named per owner.",
                    holder.methods().stream()
                            .anyMatch(method -> method.methodName().equalsString("$lambda$0")));

            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
                final var mainClass = loader.loadClass(packageName + ".Main");
                assertEquals(
                        "The captured property is readable through the lambda.",
                        7,
                        mainClass.getMethod("runHolder").invoke(null));
                assertEquals(
                        "A top-level lambda still runs.",
                        4,
                        mainClass.getMethod("runTop").invoke(null));
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void placesFunctionReferenceHelpersInTheirDeclaringOwner() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "lambdaReferences" + suffix;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-lambda-references-");
        final var source = """
                package %s;
                fn double(value: Int): Int = value * 2;
                public class Holder {
                    public constructor new;
                    public make(): (Int) -> Int {
                        let callback: (Int) -> Int = double;
                        return callback;
                    }
                }
                fn runHolder(): Int {
                    let holder = Holder.new();
                    let callback = holder.make();
                    return callback(4);
                }
                """.formatted(packageName);
        try {
            compile(List.of(parse("Main.zn", source)), packageName + ".Main", packageName, output);

            final var main = classModel(output, packageName + ".Main");
            final var holder = classModel(output, packageName + ".Holder");
            assertEquals(
                    "The method-reference helper is emitted in the declaring class.",
                    1,
                    functionReferenceMethods(holder));
            assertEquals("The entry holder does not absorb the class helper.", 0, functionReferenceMethods(main));

            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
                assertEquals(
                        "The owner-local helper links and runs.",
                        8,
                        loader.loadClass(packageName + ".Main")
                                .getMethod("runHolder")
                                .invoke(null));
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void emitsCanonicalAdaptersOnceInTheEntryHolder() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "lambdaAdapters" + suffix;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-lambda-adapters-");
        final var secondOutput = Files.createTempDirectory(Path.of("target"), "zeron-lambda-adapters-repeat-");
        // `(T) -> Int` erases to the partially erased `(Object) -> Int`, which is not the canonical
        // `(Object) -> Object` shape. Stage 3 therefore still needs a real adapter here.
        final var first = """
                package %s;
                class BoxA<T> {
                    transform: (T) -> Int;
                    public constructor new;
                    public apply(value: T): Int {
                        let callback = this.transform;
                        return callback(value);
                    }
                }
                fn makeFirst(): (Int) -> Int = (value) -> value + 1;
                fn useFirst(): Int {
                    let box = BoxA<Int>.new(makeFirst());
                    return box.apply(1);
                }
                """.formatted(packageName);
        final var second = """
                package %s;
                class BoxB<T> {
                    transform: (T) -> Int;
                    public constructor new;
                    public apply(value: T): Int {
                        let callback = this.transform;
                        return callback(value);
                    }
                }
                fn makeSecond(): (Int) -> Int = (value) -> value + 2;
                fn useSecond(): Int {
                    let box = BoxB<Int>.new(makeSecond());
                    return box.apply(1);
                }
                """.formatted(packageName);
        try {
            compile(
                    List.of(parse("First.zn", first), parse("Second.zn", second)),
                    packageName + ".Main",
                    packageName,
                    output);
            compile(
                    List.of(parse("First.zn", first), parse("Second.zn", second)),
                    packageName + ".Main",
                    packageName,
                    secondOutput);

            final var main = classModel(output, packageName + ".Main");
            final var fileHolder = emittedClasses(output).stream()
                    .filter(emitted -> emitted.model()
                            .thisClass()
                            .asInternalName()
                            .startsWith(packageName.replace('.', '/') + "/$File$"))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("No per-unit holder was emitted."));
            assertTrue("The entry holder emits the canonical adapter bodies.", adapterMethods(main) > 0);
            assertEquals("A second holder does not repeat the adapter bodies.", 0, adapterMethods(fileHolder.model()));
            final var totalAdapters = emittedClasses(output).stream()
                    .mapToLong(emitted -> adapterMethods(emitted.model()))
                    .sum();
            assertEquals("Every adapter body is emitted exactly once.", adapterMethods(main), totalAdapters);

            final var relativeMain = packageName.replace('.', '/') + "/Main.class";
            assertArrayEquals(
                    "Canonical adapter names and order are deterministic.",
                    Files.readAllBytes(output.resolve(relativeMain)),
                    Files.readAllBytes(secondOutput.resolve(relativeMain)));
        } finally {
            deleteTree(output);
            deleteTree(secondOutput);
        }
    }

    @Test
    public void emitsObjectShapeOnlyWhenDemanded() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "lambdaShapes" + suffix;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-lambda-shapes-");
        final var source = """
                package %s;
                fn make(): (Int) -> Int = (value) -> value + 1;
                fn use(): Int = make()(1);
                """.formatted(packageName);
        try {
            compile(List.of(parse("Main.zn", source)), packageName + ".Main", packageName, output);

            final var shapes = emittedClasses(output).stream()
                    .filter(emitted ->
                            emitted.model().thisClass().asInternalName().startsWith(CLASS_PREFIX.replace('.', '/')))
                    .toList();
            assertFalse("At least one function shape is emitted.", shapes.isEmpty());
            assertTrue(
                    "The rendered shape name ends in a 16-hex content prefix.",
                    shapes.stream()
                            .allMatch(emitted ->
                                    emitted.model().thisClass().asInternalName().matches(".*\\$[0-9a-f]{16}")));
            assertTrue(
                    "The rendered shape name carries the V3 format version.",
                    shapes.stream()
                            .allMatch(emitted -> emitted.model()
                                    .thisClass()
                                    .asInternalName()
                                    .startsWith(CLASS_PREFIX.replace('.', '/'))));
            assertTrue(
                    "A typed shape declares its concrete invoke descriptor.",
                    shapes.stream().anyMatch(emitted -> hasAbstractInvoke(emitted.model(), "(I)I")));
            assertFalse(
                    "No Object-shaped interface is emitted for a shape with no erased use.",
                    shapes.stream()
                            .anyMatch(emitted ->
                                    hasAbstractInvoke(emitted.model(), "(Ljava/lang/Object;)Ljava/lang/Object;")));
            assertFalse(
                    "The typed shape carries no boxing bridge when nothing is erased.",
                    shapes.stream()
                            .anyMatch(emitted ->
                                    hasConcreteInvoke(emitted.model(), "(Ljava/lang/Object;)Ljava/lang/Object;")));
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void demandsObjectShapeForAnErasedCallbackBoundary() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "lambdaObjectDemand" + suffix;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-lambda-object-demand-");
        final var source = """
                package %s;
                class Box<T> {
                    transform: (T) -> T;
                    public constructor new;
                    public apply(value: T): T {
                        let callback = this.transform;
                        return callback(value);
                    }
                }
                fn make(): (Int) -> Int = (value) -> value + 1;
                fn use(): Int {
                    let box = Box<Int>.new(make());
                    return box.apply(1);
                }
                """.formatted(packageName);
        try {
            compile(List.of(parse("Main.zn", source)), packageName + ".Main", packageName, output);

            final var shapes = emittedClasses(output).stream()
                    .filter(emitted ->
                            emitted.model().thisClass().asInternalName().startsWith(CLASS_PREFIX.replace('.', '/')))
                    .toList();
            assertTrue(
                    "The erased callback boundary emits its Object-shaped interface.",
                    shapes.stream()
                            .anyMatch(emitted ->
                                    hasAbstractInvoke(emitted.model(), "(Ljava/lang/Object;)Ljava/lang/Object;")));
            assertTrue(
                    "The typed source shape carries the Object boxing bridge.",
                    shapes.stream()
                            .anyMatch(emitted ->
                                    hasConcreteInvoke(emitted.model(), "(Ljava/lang/Object;)Ljava/lang/Object;")));

            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
                assertEquals(
                        "The bridge crosses the erased boundary and runs.",
                        2,
                        loader.loadClass(packageName + ".Main").getMethod("use").invoke(null));
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void consumerOfAnUnbridgedProviderEmitsALocalObjectShapeAndAdapter() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "lambdaProvider" + suffix;
        final var clientPackage = "lambdaClient" + suffix;
        final var libraryOutput = Files.createTempDirectory(Path.of("target"), "zeron-lambda-provider-");
        final var clientOutput = Files.createTempDirectory(Path.of("target"), "zeron-lambda-client-");
        try {
            final var library = """
                    package %s;
                    public fn make(): (Int) -> Int = (value) -> value + 1;
                    """.formatted(libraryPackage);
            compile(List.of(parse("Library.zn", library)), libraryPackage + ".Library", libraryPackage, libraryOutput);
            final var index = ZeronLibraryIndex.readFromDirectory(libraryOutput);
            final var shaped = index.shapes().stream()
                    .filter(shape -> shape.canonicalEncoding()
                            .equals(FunctionShapeKey.of(TypeDescriptor.functionOf(
                                            "", TypeDescriptor.ofInt(), TypeDescriptor.ofInt()))
                                    .canonicalEncoding()))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("The provider index records the shape."));
            assertFalse("A provider with no erased use records no Object bridge.", shaped.objectSuperinterface());
            assertEquals(
                    "The provider index records the rendered shape name.",
                    FunctionShapeNames.interfaceName(
                            TypeDescriptor.functionOf("", TypeDescriptor.ofInt(), TypeDescriptor.ofInt())),
                    shaped.name());

            final var client = """
                    package %s;
                    import %s.make;
                    class Box<T> {
                        transform: (T) -> T;
                        public constructor new;
                        public apply(value: T): T {
                            let callback = this.transform;
                            return callback(value);
                        }
                    }
                    public fn use(): Int {
                        let box = Box<Int>.new(make());
                        return box.apply(1);
                    }
                    """.formatted(clientPackage, libraryPackage);
            compile(
                    List.of(parse("Client.zn", client)),
                    clientPackage + ".Client",
                    clientPackage,
                    List.of(index),
                    clientOutput);

            final var main = classModel(clientOutput, clientPackage + ".Client");
            assertTrue("The consumer emits the adapter the provider cannot supply.", adapterMethods(main) > 0);
            final var shapes = emittedClasses(clientOutput).stream()
                    .filter(emitted ->
                            emitted.model().thisClass().asInternalName().startsWith(CLASS_PREFIX.replace('.', '/')))
                    .toList();
            assertTrue(
                    "The consumer emits the deterministic local Object shape.",
                    shapes.stream()
                            .anyMatch(emitted ->
                                    hasAbstractInvoke(emitted.model(), "(Ljava/lang/Object;)Ljava/lang/Object;")));

            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new URL[] {
                        clientOutput.toUri().toURL(), libraryOutput.toUri().toURL()
                    },
                    getClass().getClassLoader())) {
                assertEquals(
                        "The local adapter crosses into the provider shape.",
                        2,
                        loader.loadClass(clientPackage + ".Client")
                                .getMethod("use")
                                .invoke(null));
            }
        } finally {
            deleteTree(libraryOutput);
            deleteTree(clientOutput);
        }
    }

    @Test
    public void consumerUpcastsWhenTheProviderAlreadyCarriesTheBridge() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "lambdaBridgedProvider" + suffix;
        final var clientPackage = "lambdaBridgedClient" + suffix;
        final var libraryOutput = Files.createTempDirectory(Path.of("target"), "zeron-lambda-bridged-provider-");
        final var clientOutput = Files.createTempDirectory(Path.of("target"), "zeron-lambda-bridged-client-");
        try {
            final var library = """
                    package %s;
                    class Box<T> {
                        transform: (T) -> T;
                        public constructor new;
                        public apply(value: T): T {
                            let callback = this.transform;
                            return callback(value);
                        }
                    }
                    public fn make(): (Int) -> Int = (value) -> value + 1;
                    public fn use(): Int {
                        let box = Box<Int>.new(make());
                        return box.apply(1);
                    }
                    """.formatted(libraryPackage);
            compile(List.of(parse("Library.zn", library)), libraryPackage + ".Library", libraryPackage, libraryOutput);
            final var index = ZeronLibraryIndex.readFromDirectory(libraryOutput);
            final var shaped = index.shapes().stream()
                    .filter(shape -> shape.canonicalEncoding()
                            .equals(FunctionShapeKey.of(TypeDescriptor.functionOf(
                                            "", TypeDescriptor.ofInt(), TypeDescriptor.ofInt()))
                                    .canonicalEncoding()))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("The provider index records the shape."));
            assertTrue("A provider with an erased use records the Object bridge.", shaped.objectSuperinterface());
            assertEquals(
                    "The bridged provider records the same rendered shape name.",
                    FunctionShapeNames.interfaceName(
                            TypeDescriptor.functionOf("", TypeDescriptor.ofInt(), TypeDescriptor.ofInt())),
                    shaped.name());

            final var client = """
                    package %s;
                    import %s.make;
                    class Box<T> {
                        transform: (T) -> T;
                        public constructor new;
                        public apply(value: T): T {
                            let callback = this.transform;
                            return callback(value);
                        }
                    }
                    public fn use(): Int {
                        let box = Box<Int>.new(make());
                        return box.apply(1);
                    }
                    """.formatted(clientPackage, libraryPackage);
            compile(
                    List.of(parse("Client.zn", client)),
                    clientPackage + ".Client",
                    clientPackage,
                    List.of(index),
                    clientOutput);

            final var main = classModel(clientOutput, clientPackage + ".Client");
            assertEquals("A bridged provider shape needs no local adapter.", 0, adapterMethods(main));
            final var shapes = emittedClasses(clientOutput).stream()
                    .filter(emitted ->
                            emitted.model().thisClass().asInternalName().startsWith(CLASS_PREFIX.replace('.', '/')))
                    .toList();
            assertTrue(
                    "The consumer's copy of the typed shape carries the bridge.",
                    shapes.stream()
                            .anyMatch(emitted ->
                                    hasConcreteInvoke(emitted.model(), "(Ljava/lang/Object;)Ljava/lang/Object;")));

            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new URL[] {
                        clientOutput.toUri().toURL(), libraryOutput.toUri().toURL()
                    },
                    getClass().getClassLoader())) {
                assertEquals(
                        "The upcast path crosses into the provider shape.",
                        2,
                        loader.loadClass(clientPackage + ".Client")
                                .getMethod("use")
                                .invoke(null));
            }
        } finally {
            deleteTree(libraryOutput);
            deleteTree(clientOutput);
        }
    }

    @Test
    public void rejectsAShapeNameThatCollidesWithAProviderIndex() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "lambdaNameCollision" + suffix;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-lambda-name-collision-");
        final var key =
                FunctionShapeKey.of(TypeDescriptor.functionOf("", TypeDescriptor.ofInt(), TypeDescriptor.ofInt()));
        // A provider that attaches this compilation's rendered name to another encoding.
        final var conflicting = new ZeronLibraryIndex(
                ZeronVersions.STANDARD_LIBRARY_API_VERSION,
                List.of(),
                List.of(new ZeronLibraryIndex.FunctionShapeExport(
                        key.canonicalEncoding() + "-other", FunctionShapeNames.interfaceName(key), false)));
        final var source = """
                package %s;
                fn make(): (Int) -> Int = (value) -> value + 1;
                fn use(): Int = make()(1);
                """.formatted(packageName);
        try {
            final var failure = assertThrows(
                    IllegalStateException.class,
                    () -> compile(
                            List.of(parse("Main.zn", source)),
                            packageName + ".Main",
                            packageName,
                            List.of(conflicting),
                            output));
            assertTrue(failure.getMessage(), failure.getMessage().contains("collision with a provider index"));
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void rejectsAProviderNameThatDisagreesWithTheRenderedShapeName() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "lambdaNameMismatch" + suffix;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-lambda-name-mismatch-");
        final var key =
                FunctionShapeKey.of(TypeDescriptor.functionOf("", TypeDescriptor.ofInt(), TypeDescriptor.ofInt()));
        final var mismatched = new ZeronLibraryIndex(
                ZeronVersions.STANDARD_LIBRARY_API_VERSION,
                List.of(),
                List.of(new ZeronLibraryIndex.FunctionShapeExport(
                        key.canonicalEncoding(), "zeron.runtime.Lambda$V3$Stale$0000000000000000", false)));
        final var source = """
                package %s;
                fn make(): (Int) -> Int = (value) -> value + 1;
                fn use(): Int = make()(1);
                """.formatted(packageName);
        try {
            final var failure = assertThrows(
                    IllegalStateException.class,
                    () -> compile(
                            List.of(parse("Main.zn", source)),
                            packageName + ".Main",
                            packageName,
                            List.of(mismatched),
                            output));
            assertTrue(failure.getMessage(), failure.getMessage().contains("but this compiler renders"));
        } finally {
            deleteTree(output);
        }
    }

    private static void compile(
            final List<CompilationUnit> units, final String mainClassName, final String packageName, final Path output)
            throws Exception {
        compile(units, mainClassName, packageName, List.of(), output);
    }

    private static void compile(
            final List<CompilationUnit> units,
            final String mainClassName,
            final String packageName,
            final List<ZeronLibraryIndex> libraries,
            final Path output)
            throws Exception {
        final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                units,
                mainClassName,
                packageName,
                libraries,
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

    private static ClassModel classModel(final Path output, final String binaryName) throws Exception {
        return ClassFile.of().parse(Files.readAllBytes(output.resolve(binaryName.replace('.', '/') + ".class")));
    }

    private static List<EmittedClass> emittedClasses(final Path output) throws Exception {
        try (final var paths = Files.walk(output)) {
            return paths.filter(path -> path.toString().endsWith(".class"))
                    .map(path -> {
                        try {
                            return new EmittedClass(path, ClassFile.of().parse(Files.readAllBytes(path)));
                        } catch (final Exception exception) {
                            throw new RuntimeException(exception);
                        }
                    })
                    .toList();
        }
    }

    private static long lambdaMethods(final ClassModel model) {
        return model.methods().stream()
                .filter(method -> method.methodName().stringValue().startsWith("$lambda$"))
                .count();
    }

    private static long adapterMethods(final ClassModel model) {
        return model.methods().stream()
                .filter(method -> {
                    final var name = method.methodName().stringValue();
                    return name.startsWith("$adapter$") || name.startsWith("$nullableAdapter$");
                })
                .count();
    }

    private static long functionReferenceMethods(final ClassModel model) {
        return model.methods().stream()
                .filter(method -> method.methodName().stringValue().startsWith("$functionRef$"))
                .count();
    }

    private static boolean hasAbstractInvoke(final ClassModel model, final String descriptor) {
        return model.methods().stream().anyMatch(method -> isAbstractInvoke(method, descriptor));
    }

    private static boolean hasConcreteInvoke(final ClassModel model, final String descriptor) {
        return model.methods().stream()
                .anyMatch(method -> method.methodName().equalsString("invoke")
                        && method.methodType().stringValue().equals(descriptor)
                        && !method.flags().has(AccessFlag.ABSTRACT));
    }

    private static boolean isAbstractInvoke(final MethodModel method, final String descriptor) {
        return method.methodName().equalsString("invoke")
                && method.methodType().stringValue().equals(descriptor)
                && method.flags().has(AccessFlag.ABSTRACT);
    }

    private record EmittedClass(Path path, ClassModel model) {}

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
