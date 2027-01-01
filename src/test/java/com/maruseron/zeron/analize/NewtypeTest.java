package com.maruseron.zeron.analize;

import com.maruseron.zeron.CompiledStandardLibraryFixture;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.domain.ResolutionError;
import com.maruseron.zeron.domain.ZeronLibraryIndex;
import com.maruseron.zeron.domain.ZeronVersions;
import com.maruseron.zeron.scan.Scanner;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class NewtypeTest {
    @Test
    public void witnessHelpersForFunctionNewtypesUseCarrierSignatures() throws Exception {
        final var programName =
                "NewtypeWitnessProgram" + UUID.randomUUID().toString().replace("-", "");
        final var output = Files.createTempDirectory("zeron-newtype-witness-");
        final var unit = parse("newtype-witness.zn", """
                import zeron.control.Functor;
                public newtype IO<A admits mutable> = () -> A;
                public extension<A admits mutable> IO<A> { public fn run(): A = this(); }
                default witness Functor<IO<_>> for IO<_> {
                    fn map<A, B>(this: IO<A>, transform: A -> B): IO<B> =
                        IO.new(() -> transform(this()));
                }
                fn value(): Int = IO.new(() -> 41).map(item -> item + 1).run();
                """);
        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(unit), programName, "", List.of(), true, List.of(), output);
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
                assertEquals(
                        42, loader.loadClass(programName).getMethod("value").invoke(null));
            }
            try (final var classes = Files.walk(output)) {
                for (final var path : classes.filter(file -> file.toString().endsWith(".class"))
                        .toList()) {
                    final var bytes = Files.readAllBytes(path);
                    final var text = new String(bytes, java.nio.charset.StandardCharsets.ISO_8859_1);
                    assertFalse(path + " retains a newtype generic signature", text.contains("LIO<"));
                }
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void newtypeRepresentationsDoNotLeakAcrossCompilations() throws Exception {
        final var firstOutput = Files.createTempDirectory("zeron-newtype-isolation-first");
        final var secondOutput = Files.createTempDirectory("zeron-newtype-isolation-second");
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var first = parse("first.zn", """
                newtype IO<A admits mutable> = () -> A;
                fn value(): IO<Int> = IO.new(() -> 42);
                """);
        final var second = parse("second.zn", """
                type IO<A> = Pure(value: A) | Bind<B>(source: IO<A>, transform: (A) -> IO<B>);
                fn bind(): IO<Int> {
                    let source: IO<Int> = IO.Pure(1);
                    return IO.Bind<Int>(source, value -> IO.Pure(value + 1));
                }
                fn result(): Int = match (bind()) {
                    case IO.Pure(value) -> value;
                    case IO.Bind<let B>(source, transform) -> 1;
                };
                """);
        try {
            final var firstCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(first), "First" + suffix, "", List.of(), true, List.of(), firstOutput);
            firstCompiler.resolve();
            firstCompiler.compile();

            final var programName = "Second" + suffix;
            final var secondCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(second), programName, "", List.of(), true, List.of(), secondOutput);
            secondCompiler.resolve();
            secondCompiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {secondOutput.toUri().toURL()},
                    getClass().getClassLoader())) {
                assertEquals(
                        1, loader.loadClass(programName).getMethod("result").invoke(null));
            }
        } finally {
            deleteTree(firstOutput);
            deleteTree(secondOutput);
        }
    }

    @Test
    public void compiledLibraryPreservesGenericFunctionNewtypeCarrier() throws Exception {
        final var libraryOutput = Files.createTempDirectory("zeron-function-newtype-library");
        final var clientOutput = Files.createTempDirectory("zeron-function-newtype-client");
        final var libraryPackage =
                "functionnewtypelib" + UUID.randomUUID().toString().replace("-", "");
        final var library = parse("library/IO.zn", """
                package %s;
                public newtype IO<A admits mutable> = () -> A;
                public extension<A admits mutable> IO<A> {
                    public fn run(): A = this();
                }
                """.formatted(libraryPackage));
        final var libraryCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                List.of(library),
                libraryPackage + ".Library",
                libraryPackage,
                List.of(),
                true,
                List.of(),
                libraryOutput);
        try {
            libraryCompiler.resolve();
            libraryCompiler.compile();
            final var index = ZeronLibraryIndex.readFrom(libraryOutput.resolve(ZeronVersions.API_INDEX_RELATIVE_PATH));
            final var exportedType = index.declarations().stream()
                    .filter(ZeronLibraryIndex.NewtypeExport.class::isInstance)
                    .map(ZeronLibraryIndex.NewtypeExport.class::cast)
                    .filter(newtype -> newtype.qualifiedName().equals(libraryPackage + ".IO"))
                    .findFirst()
                    .orElseThrow();
            assertEquals(1, exportedType.typeParameters().size());
            assertTrue(exportedType.underlyingType() instanceof com.maruseron.zeron.domain.FunctionDescriptor);

            final var client = parse("client/Main.zn", """
                    package client;
                    import %s.IO;
                    fn reads(): Int = IO.new(() -> 42).run();
                    """.formatted(libraryPackage));
            final var clientCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(client), "client.Main", "client", List.of(index), true, List.of(), clientOutput);
            clientCompiler.resolve();
            clientCompiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {
                        clientOutput.toUri().toURL(), libraryOutput.toUri().toURL()
                    },
                    getClass().getClassLoader())) {
                assertEquals(
                        42, loader.loadClass("client.Main").getMethod("reads").invoke(null));
            }
        } finally {
            deleteTree(clientOutput);
            deleteTree(libraryOutput);
        }
    }

    @Test
    public void functionShapedNewtypesUseTheirRepresentationForOperations() throws Exception {
        final var output = Files.createTempDirectory("zeron-function-newtype-test");
        final var programName =
                "FunctionNewtypeProgram" + UUID.randomUUID().toString().replace("-", "");
        final var unit = parse("function-newtypes.zn", """
                public newtype IO<A admits mutable> = () -> A;
                public extension<A admits mutable> IO<A> {
                    public fn map<B admits mutable>(transform: A -> B): IO<B> =
                        IO.new(() -> transform(this()));
                    public fn flatMap<B admits mutable>(transform: A -> IO<B>): IO<B> =
                        IO.new(() -> {
                            let next: () -> B = transform(this());
                            return next();
                        });
                    public fn run(): A = this();
                }
                fn mapped(): Int = IO.new(() -> 41).map(value -> value + 1).run();
                fn chained(): Int =
                    IO.new(() -> 40).flatMap(value -> IO.new(() -> value + 2)).run();
                """);
        final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                List.of(unit), programName, "", List.of(), true, List.of(), output);
        try {
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
                final var program = loader.loadClass(programName);
                assertEquals(42, program.getMethod("mapped").invoke(null));
                assertEquals(42, program.getMethod("chained").invoke(null));
                assertThrows(ClassNotFoundException.class, () -> loader.loadClass("IO"));
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void functionNewtypeInvocationUsesTheCarrier() throws Exception {
        final var output = Files.createTempDirectory("zeron-function-newtype-value-");
        final var programName =
                "FunctionNewtypeValue" + UUID.randomUUID().toString().replace("-", "");
        final var unit = parse("function-newtype-value.zn", """
                public newtype Doubler = Int -> Int;
                public class Calculator {
                    doubler: Doubler;
                    private constructor new;
                    public constructor of(doubler: Doubler) = Calculator.new(doubler);
                    public apply(value: Int): Int = this.doubler(value);
                }
                fn direct(): Int = Doubler.new(value -> value * 2)(21);
                fn throughField(): Int =
                    Calculator.of(Doubler.new(value -> value + 1)).apply(41);
                """);
        final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                List.of(unit), programName, "", List.of(), true, List.of(), output);
        try {
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
                final var program = loader.loadClass(programName);
                assertEquals(42, program.getMethod("direct").invoke(null));
                assertEquals(42, program.getMethod("throughField").invoke(null));
                assertThrows(ClassNotFoundException.class, () -> loader.loadClass("Doubler"));
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void validatedAndUnvalidatedNewtypesUseDistinctConstructionRules() throws Exception {
        final var output = Files.createTempDirectory("zeron-newtype-test");
        final var programName = "NewtypeProgram" + UUID.randomUUID().toString().replace("-", "");
        final var unit = parse("newtypes.zn", """
                public newtype UserId = String where value != "";
                public newtype Meters = Float;
                namespace UserId { fn text(userId: UserId): String = userId; }
                namespace Meters { fn raw(meters: Meters): Float = meters; }
                fn accepted(): Boolean = match (UserId.tryNew("alice")) {
                    case Option.Some(_) -> true;
                    case Option.None() -> false;
                };
                fn rejected(): Boolean = match (UserId.tryNew("")) {
                    case Option.Some(_) -> false;
                    case Option.None() -> true;
                };
                fn extracted(): String = match (UserId.tryNew("alice")) {
                    case Option.Some(userId) -> UserId.text(userId);
                    case Option.None() -> "";
                };
                fn unvalidatedValue(): Float = Meters.raw(Meters.new(2.5));
                """);
        final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                List.of(unit), programName, "", List.of(), true, List.of(), output);
        try {
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
                final var program = loader.loadClass(programName);
                assertTrue((Boolean) program.getMethod("accepted").invoke(null));
                assertTrue((Boolean) program.getMethod("rejected").invoke(null));
                assertEquals("alice", program.getMethod("extracted").invoke(null));
                assertEquals(2.5, (Double) program.getMethod("unvalidatedValue").invoke(null), 0.0);
                assertEquals(String.class, program.getMethod("extracted").getReturnType());
                assertEquals(double.class, program.getMethod("unvalidatedValue").getReturnType());
                assertThrows(ClassNotFoundException.class, () -> loader.loadClass("UserId"));
                assertThrows(ClassNotFoundException.class, () -> loader.loadClass("Meters"));
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void rejectsUncheckedValidatedConstructionIdentityAndNonBooleanValidators() {
        assertThrows(
                ResolutionError.class,
                () -> new ResolutionService().resolve(parse("bad-new.zn", """
                newtype UserId = String where value != "";
                fn invalid(): UserId = UserId.new("forged");
                """).declarations()));
        assertThrows(
                ResolutionError.class,
                () -> new ResolutionService().resolve(parse("identity.zn", """
                newtype UserId = String where value != "";
                fn invalid(first: UserId, second: UserId): Boolean = first === second;
                """).declarations()));
        assertThrows(
                ResolutionError.class,
                () -> new ResolutionService().resolve(parse("validator.zn", """
                newtype UserId = String where value;
                """).declarations()));
        assertThrows(
                ResolutionError.class,
                () -> new ResolutionService().resolve(parse("value.zn", """
                newtype UserId = String;
                fn invalid(userId: UserId): String = userId.value;
                """).declarations()));
        final var guardedReference = Parser.of(
                        Scanner.from("""
                data class Point(x: Int, y: Int) {}
                newtype Invalid = Point where value.x > 0;
                """, "invalid-representation.zn").scanTokens())
                .parseCompilationUnitWithDiagnostics("invalid-representation.zn");
        assertFalse(guardedReference.diagnostics().isEmpty());
    }

    @Test
    public void checkedConstructionUsesConstantsFlowFactsAndTheRuntimeFallback() throws Exception {
        final var output = Files.createTempDirectory("zeron-newtype-checked-");
        final var programName = "CheckedNewtype" + UUID.randomUUID().toString().replace("-", "");
        final var unit = parse("checked-newtype.zn", """
                public newtype Positive = Int where value > 0 and value < 100;
                fn literal(): Int = Positive.new(5);
                fn proven(value: Int): Int {
                    if (value > 0 and value < 100) return Positive.new(value);
                    return 0;
                }
                fn dynamic(value: Int): Int = Positive.new(value);
                fn stillTotal(value: Int): Boolean = match (Positive.tryNew(value)) {
                    case Option.Some(_) -> true;
                    case Option.None() -> false;
                };
                """);
        final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                List.of(unit), programName, "", List.of(), true, List.of(), output);
        try {
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
                final var program = loader.loadClass(programName);
                assertEquals(5, program.getMethod("literal").invoke(null));
                assertEquals(7, program.getMethod("proven", int.class).invoke(null, 7));
                assertEquals(7, program.getMethod("dynamic", int.class).invoke(null, 7));
                final var failure = assertThrows(
                        java.lang.reflect.InvocationTargetException.class,
                        () -> program.getMethod("dynamic", int.class).invoke(null, -1));
                assertTrue(
                        String.valueOf(failure.getCause()),
                        failure.getCause() instanceof zeron.runtime.ValidationException);
                assertTrue(String.valueOf(failure.getCause()), failure.getCause() instanceof IllegalArgumentException);
                assertFalse(
                        "message=" + failure.getCause().getMessage(),
                        failure.getCause().getMessage().contains("-1"));
                assertFalse((Boolean) program.getMethod("stillTotal", int.class).invoke(null, -1));
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void checkedConstructionEvaluatesItsArgumentOnce() throws Exception {
        final var output = Files.createTempDirectory("zeron-newtype-once-");
        final var programName =
                "CheckedNewtypeOnce" + UUID.randomUUID().toString().replace("-", "");
        final var unit = parse("checked-once.zn", """
                public newtype Positive = Int where value > 0;
                class Box {
                    public mut property value: Int;
                    public constructor new;
                    public mut next(): Int {
                        this.value = this.value + 1;
                        return this.value;
                    }
                }
                fn counted(): Boolean {
                    let box = Box.new(0);
                    let positive = Positive.new(box.next());
                    return box.value == 1 and positive == 1;
                }
                """);
        final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                List.of(unit), programName, "", List.of(), true, List.of(), output);
        try {
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
                assertTrue((Boolean)
                        loader.loadClass(programName).getMethod("counted").invoke(null));
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void rejectsProvablyFalseCheckedConstruction() throws Exception {
        final var error = resolveError("false-new.zn", """
                public newtype Positive = Int where value > 0;
                fn invalid(): Int = Positive.new(0);
                """);
        assertTrue(error.getMessage(), error.getMessage().contains("validator is false"));
        final var factError = resolveError("false-fact.zn", """
                public newtype NotFive = Int where value != 5;
                fn invalid(value: Int): Int {
                    if (value == 5) return NotFive.new(value);
                    return 0;
                }
                """);
        assertTrue(factError.getMessage(), factError.getMessage().contains("validator is false"));
    }

    private static ResolutionError resolveError(final String sourcePath, final String source) throws Exception {
        final var output = Files.createTempDirectory("zeron-newtype-reject-");
        try {
            final var unit = parse(sourcePath, source);
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(unit),
                    "Rejected" + UUID.randomUUID().toString().replace("-", ""),
                    "",
                    List.of(),
                    true,
                    List.of(),
                    output);
            return assertThrows(ResolutionError.class, compiler::resolve);
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void comparisonFactsAreInvalidatedByAssignment() throws Exception {
        final var output = Files.createTempDirectory("zeron-newtype-invalidate-");
        final var programName =
                "CheckedNewtypeInvalidation" + UUID.randomUUID().toString().replace("-", "");
        final var unit = parse("checked-invalidation.zn", """
                public newtype Positive = Int where value > 0;
                fn afterWrite(seed: Int): Int {
                    let mut current = seed;
                    if (current > 0) {
                        current = -1;
                        return Positive.new(current);
                    }
                    return 0;
                }
                """);
        final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                List.of(unit), programName, "", List.of(), true, List.of(), output);
        try {
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
                final var failure = assertThrows(
                        java.lang.reflect.InvocationTargetException.class,
                        () -> loader.loadClass(programName)
                                .getMethod("afterWrite", int.class)
                                .invoke(null, 5));
                assertTrue(
                        String.valueOf(failure.getCause()),
                        failure.getCause() instanceof zeron.runtime.ValidationException);
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void rejectsCovariantNewtypeParameters() {
        final var parsed = Parser.of(Scanner.from("""
                newtype Box<out T> = T;
                """, "variance.zn").scanTokens())
                .parseCompilationUnitWithDiagnostics("variance.zn");
        assertFalse(parsed.diagnostics().isEmpty());
        assertTrue(
                parsed.diagnostics().toString(),
                parsed.diagnostics().stream()
                        .anyMatch(diagnostic -> diagnostic.message().contains("invariant")));
    }

    @Test
    public void acceptsGenericAndNominalRepresentations() throws Exception {
        final var programName =
                "GenericNewtypeProgram" + UUID.randomUUID().toString().replace("-", "");
        final var unit = parse("generic-newtypes.zn", """
                public newtype Sum<A> = A;
                data class Point(x: Int, y: Int) {}
                public newtype PointView = Point;
                namespace Sum { fn getInt(value: Sum<Int>): Int = value; }
                namespace PointView { fn point(view: PointView): Point = view; }
                fn generic(): Int = Sum.getInt(Sum<Int>.new(41)) + 1;
                fn nominal(): Int = PointView.point(PointView.new(Point.new(3, 4))).x;
                """);
        final var compiler = CompiledStandardLibraryFixture.compilationService(unit.declarations(), programName);
        try {
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                final var program = loader.loadClass(programName);
                assertEquals(42, program.getMethod("generic").invoke(null));
                assertEquals(3, program.getMethod("nominal").invoke(null));
            }
        } finally {
            deleteTree(Path.of("dist"));
        }
    }

    @Test
    public void rejectsRuntimeTypeTestsAndCastsOnNewtypes() {
        assertThrows(
                ResolutionError.class,
                () -> new ResolutionService().resolve(parse("test.zn", """
                newtype UserId = String;
                fn invalid(value: UserId): Boolean = value is UserId;
                """).declarations()));
        assertThrows(
                ResolutionError.class,
                () -> new ResolutionService().resolve(parse("cast.zn", """
                newtype UserId = String;
                fn invalid(value: UserId): UserId = value as UserId;
                """).declarations()));
    }

    @Test
    public void newtypeExtensionsOperateOnTheRepresentation() throws Exception {
        final var programName =
                "NewtypeExtensionProgram" + UUID.randomUUID().toString().replace("-", "");
        final var unit = parse("newtype-extension.zn", """
                newtype UserId = String;
                extension UserId { fn text(): String = this + "!"; }
                fn read(): String = UserId.new("alice").text();
                """);
        final var compiler = CompiledStandardLibraryFixture.compilationService(unit.declarations(), programName);
        try {
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                assertEquals(
                        "alice!",
                        loader.loadClass(programName).getMethod("read").invoke(null));
            }
        } finally {
            deleteTree(Path.of("dist"));
        }
    }

    @Test
    public void compiledLibraryExportsValidatedNewtypeAndFactoryMetadata() throws Exception {
        final var libraryOutput = Files.createTempDirectory("zeron-newtype-library");
        final var clientOutput = Files.createTempDirectory("zeron-newtype-client");
        final var libraryPackage = "newtypelib" + UUID.randomUUID().toString().replace("-", "");
        final var library = parse("library/UserId.zn", """
                package %s;
                public newtype UserId = String where value != "";
                """.formatted(libraryPackage));
        final var libraryCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                List.of(library),
                libraryPackage + ".Library",
                libraryPackage,
                List.of(),
                true,
                List.of(),
                libraryOutput);
        try {
            libraryCompiler.resolve();
            libraryCompiler.compile();
            final var index = ZeronLibraryIndex.readFrom(libraryOutput.resolve(ZeronVersions.API_INDEX_RELATIVE_PATH));
            final var exportedType = index.declarations().stream()
                    .filter(ZeronLibraryIndex.NewtypeExport.class::isInstance)
                    .map(ZeronLibraryIndex.NewtypeExport.class::cast)
                    .filter(newtype -> newtype.qualifiedName().equals(libraryPackage + ".UserId"))
                    .findFirst()
                    .orElseThrow();
            assertTrue(exportedType.validated());
            assertNotNull(exportedType.predicateEncoding());
            assertTrue(index.declarations().stream()
                    .filter(ZeronLibraryIndex.FunctionExport.class::isInstance)
                    .map(ZeronLibraryIndex.FunctionExport.class::cast)
                    .anyMatch(function -> function.qualifiedName().equals(libraryPackage + ".UserId.tryNew")));

            final var client = parse("client/Main.zn", """
                    package client;
                    import %s.UserId;
                    fn createsValue(): Boolean = match (UserId.tryNew("alice")) {
                        case Option.Some(_) -> true;
                        case Option.None() -> false;
                    };
                    fn createsDirect(): String = UserId.new("alice");
                    fn createsDynamic(value: String): String = UserId.new(value);
                    """.formatted(libraryPackage));
            final var clientCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(client), "client.Main", "client", List.of(index), true, List.of(), clientOutput);
            clientCompiler.resolve();
            clientCompiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {
                        clientOutput.toUri().toURL(), libraryOutput.toUri().toURL()
                    },
                    getClass().getClassLoader())) {
                final var program = loader.loadClass("client.Main");
                assertTrue((Boolean) program.getMethod("createsValue").invoke(null));
                assertEquals("alice", program.getMethod("createsDirect").invoke(null));
                assertEquals(
                        "alice",
                        program.getMethod("createsDynamic", String.class).invoke(null, "alice"));
                final var failure = assertThrows(
                        java.lang.reflect.InvocationTargetException.class,
                        () -> program.getMethod("createsDynamic", String.class).invoke(null, ""));
                assertTrue(
                        String.valueOf(failure.getCause()),
                        failure.getCause() instanceof zeron.runtime.ValidationException);
            }
        } finally {
            deleteTree(clientOutput);
            deleteTree(libraryOutput);
        }
    }

    @Test
    public void newtypeReadsWidenToTheirCarrier() throws Exception {
        final var output = Files.createTempDirectory("zeron-newtype-widening-");
        final var programName = "NewtypeWidening" + UUID.randomUUID().toString().replace("-", "");
        final var unit = parse("widening.zn", """
                public newtype TableId = String;
                public newtype UserId = Int;
                fn describe(value: String): String = value;
                fn equalsLiteral(table: TableId): Boolean = table == "users";
                fn literalEquals(table: TableId): Boolean = "users" == table;
                fn asText(table: TableId): String = table;
                fn asArgument(table: TableId): String = describe(table);
                fn asInt(userId: UserId): Int = userId;
                fn concatenated(table: TableId): String = "table: " + table;
                fn constructedEquality(): Boolean = TableId.new("users") == "users";
                fn constructedInequality(): Boolean = TableId.new("guest") == "users";
                """);
        final var compiler = CompiledStandardLibraryFixture.compilationService(unit.declarations(), programName);
        try {
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                final var program = loader.loadClass(programName);
                assertTrue((Boolean) program.getMethod("constructedEquality").invoke(null));
                assertFalse((Boolean) program.getMethod("constructedInequality").invoke(null));
                assertEquals(
                        "table: users",
                        program.getMethod("concatenated", String.class).invoke(null, "users"));
            }
        } finally {
            deleteTree(Path.of("dist"));
        }
    }

    @Test
    public void carrierValuesDoNotSubstituteForTheNewtype() {
        assertThrows(
                ResolutionError.class,
                () -> new ResolutionService().resolve(parse("write.zn", """
                newtype TableId = String;
                fn invalid(): TableId = "users";
                """).declarations()));
        assertThrows(
                ResolutionError.class,
                () -> new ResolutionService().resolve(parse("argument.zn", """
                newtype TableId = String;
                fn takes(table: TableId): Boolean = true;
                fn invalid(): Boolean = takes("users");
                """).declarations()));
    }

    private static CompilationUnit parse(final String sourcePath, final String source) {
        return Parser.of(Scanner.from(source, sourcePath).scanTokens()).parseCompilationUnit(sourcePath);
    }

    private static void deleteTree(final Path root) throws Exception {
        if (!Files.exists(root)) return;
        try (final var paths = Files.walk(root)) {
            for (final var path :
                    paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }
}
