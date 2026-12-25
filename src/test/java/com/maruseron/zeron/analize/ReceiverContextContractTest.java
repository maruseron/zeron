package com.maruseron.zeron.analize;

import com.maruseron.zeron.CompiledStandardLibraryFixture;

import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.compile.CompilationService;
import com.maruseron.zeron.scan.Scanner;
import org.junit.Test;

import java.lang.classfile.ClassFile;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/// ZEP-0253: receiver-context contract variants select by receiver context, use stable JVM names,
/// and keep single-variant contracts unchanged.
public final class ReceiverContextContractTest {
    @Test
    public void receiverContextVariantsSelectByContextAndUseStableJvmNames() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var programName = "ReceiverVariants" + suffix;
        final var contractName = "Counter" + suffix;
        final var className = "Box" + suffix;
        final var source = """
                contract %s {
                    borrow fn read(): Int;
                    once fn read(): Int;
                    default label(): Int = 100;
                    default once fn label(): Int = 200;
                }
                class %s is %s {
                    public property item: Int;
                    public constructor new;
                    public borrow fn read(): Int = this.item;
                    public once fn read(): Int = this.item + 1;
                }
                fn consume(box: once %s): Int = box.read();
                fn run(): Int {
                    let box = %s.new(7);
                    let first = box.read() + box.label();
                    let second = consume(%s.new(4));
                    return first + second;
                }
                """.formatted(contractName, className, contractName, className, className, className);
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-variants-");
        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(parseUnit(source)), programName, "", List.of(), false, List.of(), output);
            final var resolution = compiler.resolveWithDiagnostics();
            assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());
            compiler.compile();
            final var contractFile = ClassFile.of().parse(
                    output.resolve(contractName + ".class"));
            final var classFile = ClassFile.of().parse(output.resolve(className + ".class"));
            assertTrue(contractFile.methods().stream().anyMatch(m -> m.methodName().equalsString("read$borrow")));
            assertTrue(contractFile.methods().stream().anyMatch(m -> m.methodName().equalsString("read$once")));
            assertTrue(contractFile.methods().stream().anyMatch(m -> m.methodName().equalsString("label")));
            assertTrue(contractFile.methods().stream().anyMatch(m -> m.methodName().equalsString("label$once")));
            assertTrue(classFile.methods().stream().anyMatch(m -> m.methodName().equalsString("read$borrow")));
            assertTrue(classFile.methods().stream().anyMatch(m -> m.methodName().equalsString("read$once")));
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[]{output.toUri().toURL()}, getClass().getClassLoader())) {
                assertEquals(112, loader.loadClass(programName).getMethod("run").invoke(null));
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void rejectsDuplicateReceiverContextAndAdHocClassFamilies() {
        final var duplicate = """
                contract Bad {
                    read(): Int;
                    read(): Int;
                }
                """;
        final var duplicateStatements = parse(duplicate);
        final var duplicateErrors = new ResolutionService().resolveWithDiagnostics(duplicateStatements);
        assertFalse(duplicateErrors.errors().toString(), duplicateErrors.errors().isEmpty());

        final var adHoc = """
                class Box {
                    public constructor new;
                    public read(): Int = 1;
                    public borrow fn read(): Int = 2;
                }
                """;
        final var result = new ResolutionService().resolveWithDiagnostics(parse(adHoc));
        assertTrue(result.errors().toString(), result.errors().stream()
                .anyMatch(error -> error.message().contains("satisfy contract variants")));
    }

    @Test
    public void defaultsFollowPerContextDependenciesAndCyclesStayUnsupported() {
        final var valid = """
                contract Step {
                    value(): Int;
                    once fn value(): Int;
                    default doubled(): Int = this.value() * 2;
                    default once fn doubled(): Int = this.value() * 2;
                }
                class Ordinary is Step {
                    public constructor new;
                    public value(): Int = 10;
                }
                class Affine is Step {
                    public constructor new;
                    public value(): Int = 20;
                    public once fn value(): Int = 21;
                }
                fn ordinary(): Int = Ordinary.new().doubled();
                fn affine(): Int = Affine.new().doubled();
                """;
        final var resolution = new ResolutionService().resolveWithDiagnostics(parse(valid));
        assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());

        final var cycle = """
                contract Loop {
                    default first(): Int = this.second();
                    default second(): Int = this.first();
                }
                class Stuck is Loop {
                    public constructor new;
                }
                """;
        final var cycleResult = new ResolutionService().resolveWithDiagnostics(parse(cycle));
        assertTrue(cycleResult.errors().toString(), cycleResult.errors().stream()
                .anyMatch(error -> error.message().contains("dependency cycle")));
    }

    @Test
    public void genericBoundRequiresSupportedVariant() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var programName = "GenericVariant" + suffix;
        final var contractName = "Mappable" + suffix;
        final var className = "OnlyOrdinary" + suffix;
        final var source = """
                contract %s<T> {
                    map(): T;
                    once fn map(): T;
                }
                class %s is %s<Int> {
                    public constructor new;
                    public map(): Int = 5;
                }
                fn ordinary<T: %s<Int> admits mutable>(value: T): Int = value.map();
                fn affine<T: %s<Int> admits mutable>(value: once T): Int = value.map();
                fn ok(): Int = ordinary(%s.new());
                """.formatted(contractName, className, contractName, contractName, contractName, className);
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-variants-generic-");
        try {
            final var ok = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(parseUnit(source)), programName, "", List.of(), false, List.of(), output);
            final var okResolution = ok.resolveWithDiagnostics();
            assertTrue(okResolution.errors().toString(), okResolution.errors().isEmpty());

            final var badSource = source + """
                    fn missing(): Int = affine(%s.new());
                    """.formatted(className);
            final var bad = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(parseUnit(badSource)), programName + "Bad", "", List.of(), false, List.of(), output);
            final var badResolution = bad.resolveWithDiagnostics();
            assertTrue(badResolution.errors().toString(), badResolution.errors().stream()
                    .anyMatch(error -> error.message().contains(contractName)
                            && error.message().contains("map")
                            && error.message().contains("once")));
        } finally {
            deleteTree(output);
        }
    }

    private static CompilationUnit parseUnit(final String source) {
        return Parser.of(Scanner.from(source, null).scanTokens()).parseCompilationUnit(null);
    }

    private static List<Stmt> parse(final String source) {
        return parseUnit(source).declarations();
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
