package com.maruseron.zeron.analize;

import com.maruseron.zeron.CompiledStandardLibraryFixture;
import com.maruseron.zeron.ast.ParseResult;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.compile.ZeronLibraryIndexBuilder;
import com.maruseron.zeron.domain.SelfDescriptor;
import com.maruseron.zeron.domain.TypeFormatter;
import com.maruseron.zeron.domain.ZeronLibraryIndex;
import com.maruseron.zeron.scan.Scanner;

import org.junit.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class SelfTypeTest {
    @Test
    public void expandsClassSideSelfToTheEnclosingGenericType() {
        final var declaration = (Stmt.ClassDecl) parse("""
                class Box<T> {
                    public constructor new;
                    items: Array<Self>;
                    public put(value: T): Self = this;
                    public copy(source: Self): Self = source;
                    public maybe(): Self? = null;
                    public view(): &Self = this;
                }
                """).getFirst();

        assertEquals(
                "Array<Box<T>>",
                TypeFormatter.format(declaration.fields().getFirst().type()));
        assertEquals(
                "Box<T>",
                TypeFormatter.format(method(declaration, "put").typeDescriptor().returnType()));
        assertEquals(
                "Box<T>",
                TypeFormatter.format(method(declaration, "copy")
                        .typeDescriptor()
                        .parameters()
                        .getFirst()));
        assertEquals(
                "Box<T>?",
                TypeFormatter.format(
                        method(declaration, "maybe").typeDescriptor().returnType()));
        assertEquals(
                "&Box<T>",
                TypeFormatter.format(
                        method(declaration, "view").typeDescriptor().returnType()));
    }

    @Test
    public void resolvesSelfInInstanceMembersAndStaticSignatures() {
        final var result = new ResolutionService().resolveWithDiagnostics(parse("""
                class Box<T> {
                    public property value: T;
                    public constructor new;
                    public put(value: T): Self = this;
                    public copy(source: Self): Self = source;
                    public maybe(): Self? = null;
                }
                class Factory {
                    public constructor new;
                    public static fn make(): Self = Factory.new();
                }
                fn run(): Int = Box.new(1).put(2).value;
                """));

        assertTrue(result.errors().toString(), result.errors().isEmpty());
    }

    @Test
    public void contractSelfConformsToTheImplementingClass() {
        final var result = new ResolutionService().resolveWithDiagnostics(parse("""
                contract Cloneable {
                    duplicate(): Self;
                    property copy: Self;
                }
                class File is Cloneable {
                    public constructor new;
                    public duplicate(): Self = this;
                    public property copy: Self;
                }
                """));

        assertTrue(result.errors().toString(), result.errors().isEmpty());
    }

    @Test
    public void contractSelfAllowsTopLevelReferenceAndNullableWrappers() {
        final var result = new ResolutionService().resolveWithDiagnostics(parse("""
                contract View {
                    mut view(): &Self;
                    maybe(): Self?;
                    mut maybeView(): &Self?;
                }
                class File is View {
                    public constructor new;
                    public mut view(): &Self = this;
                    public maybe(): Self? = this;
                    public mut maybeView(): &Self? = this;
                }
                """));

        assertTrue(result.errors().toString(), result.errors().isEmpty());
    }

    @Test
    public void contractDefaultCanReturnThisAsSelf() {
        final var result = new ResolutionService().resolveWithDiagnostics(parse("""
                contract Readable {
                    default view(): Self = this;
                    default describe(): String = "ok";
                }
                class File is Readable {
                    public constructor new;
                }
                """));

        assertTrue(result.errors().toString(), result.errors().isEmpty());
    }

    @Test
    public void rejectsContractSelfOutsideTopLevelResults() {
        assertResolutionError("""
                contract Bad {
                    merge(other: Self): Unit;
                }
                """);
        assertResolutionError("""
                contract Bad {
                    all(): Array<Self>;
                }
                """);
        assertResolutionError("""
                contract Bad {
                    static make(): Self;
                }
                """);
        assertResolutionError("""
                contract Bad {
                    mut property copy: Self;
                }
                """);
    }

    @Test
    public void compilesCovariantContractSelfAndDefaultResult() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var contractName = "SelfClone" + suffix;
        final var className = "SelfFile" + suffix;
        final var readableName = "SelfReadable" + suffix;
        final var readableClass = "SelfDoc" + suffix;
        final var programName = "SelfProgram" + suffix;
        final var source = """
                public contract %s {
                    duplicate(): Self;
                }
                class %s is %s {
                    public property value: Int;
                    public constructor new;
                    public duplicate(): Self = this;
                }
                public contract %s {
                    default view(): Self = this;
                    default describe(): String = "ok";
                }
                class %s is %s {
                    public constructor new;
                }
                fn run(): Int = %s.new(7).duplicate().value;
                fn describe(): String = %s.new().describe();
                """.formatted(
                        contractName,
                        className,
                        contractName,
                        readableName,
                        readableClass,
                        readableName,
                        className,
                        readableClass);
        try {
            deleteTree(Path.of("dist"));
            final var program = CompiledStandardLibraryFixture.compilationService(parse(source), programName);
            program.resolve();
            program.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                assertEquals(7, loader.loadClass(programName).getMethod("run").invoke(null));
                assertEquals(
                        "ok",
                        loader.loadClass(programName).getMethod("describe").invoke(null));
                final var implementation = loader.loadClass(className);
                final var contract = loader.loadClass(contractName);
                final var returns = Arrays.stream(implementation.getDeclaredMethods())
                        .filter(method -> method.getName().equals("duplicate"))
                        .map(method -> method.getReturnType())
                        .toList();
                assertTrue(returns.toString(), returns.contains(implementation));
                assertTrue(returns.toString(), returns.contains(contract));
            }
        } finally {
            deleteTree(Path.of("dist"));
        }
    }

    @Test
    public void libraryIndexRoundTripsContractSelfResults() throws IOException {
        final var unit = parseWithDiagnostics("""
                package self;
                public contract Cloneable {
                    duplicate(): Self;
                    property copy: Self;
                }
                """).compilationUnit();
        final var index = ZeronLibraryIndexBuilder.fromCompilation(
                List.of(unit),
                _ -> "self",
                function -> function.typeDescriptor(),
                value -> value.type(),
                _ -> "self",
                "self",
                true);
        final var path = Path.of("target", "self-index-" + UUID.randomUUID() + ".bin");
        try {
            index.writeTo(path);
            final var loaded = ZeronLibraryIndex.readFrom(path);
            final var contract = loaded.declarations().stream()
                    .filter(ZeronLibraryIndex.ContractExport.class::isInstance)
                    .map(ZeronLibraryIndex.ContractExport.class::cast)
                    .filter(exported -> exported.qualifiedName().equals("self.Cloneable"))
                    .findFirst()
                    .orElseThrow();
            assertTrue(contract.methods().getFirst().signature().returnType() instanceof SelfDescriptor);
            assertTrue(contract.properties().getFirst().type() instanceof SelfDescriptor);
        } finally {
            Files.deleteIfExists(path);
        }
    }

    @Test
    public void rejectsSelfOutsideClassBodies() {
        assertParseError("fn copy(value: Self): Unit {}");
        assertParseError("extension Int { public fn copy(): Self = this; }");
    }

    @Test
    public void rejectsInvalidSelfDeclarationsAndForms() {
        assertParseError("class Self { public constructor new; }");
        assertParseError("contract Self {}");
        assertParseError("class Box<Self> { public constructor new; }");
        assertParseError("class Box<T: Self> { public constructor new; }");
        assertParseError("class Box { public constructor new; value: Self<Int>; }");
        assertParseError("class Box { public constructor new; value: Outer.Self; }");
    }

    private static Stmt.Method method(final Stmt.ClassDecl declaration, final String name) {
        return declaration.methods().stream()
                .filter(method -> method.name().lexeme().equals(name))
                .findFirst()
                .orElseThrow();
    }

    private static void assertResolutionError(final String source) {
        final var result = new ResolutionService().resolveWithDiagnostics(parse(source));
        assertFalse(
                "Expected a resolution error for: " + source, result.errors().isEmpty());
    }

    private static void assertParseError(final String source) {
        final var result = parseWithDiagnostics(source);
        assertFalse(
                "Expected a parse error for: " + source, result.diagnostics().isEmpty());
    }

    private static ParseResult parseWithDiagnostics(final String source) {
        return Parser.of(Scanner.from(source).scanTokens()).parseCompilationUnitWithDiagnostics("test.zn");
    }

    private static List<Stmt> parse(final String source) {
        return parseWithDiagnostics(source).compilationUnit().declarations();
    }

    private static void deleteTree(final Path root) throws IOException {
        if (!Files.exists(root)) return;
        try (final var paths = Files.walk(root)) {
            for (final var path :
                    paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }
}
