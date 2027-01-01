package com.maruseron.zeron.compile;

import com.maruseron.zeron.CompiledStandardLibraryFixture;
import com.maruseron.zeron.analize.ResolutionService;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.domain.ZeronLibraryIndex;
import com.maruseron.zeron.scan.Scanner;

import org.junit.Test;

import java.lang.reflect.InvocationTargetException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class TypedRaisedEffectsTest {
    @Test
    public void effectCarriersAreCaughtAndCompiledLibrariesRetainRaisedSets() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "effects" + suffix;
        final var appPackage = "effectClient" + suffix;
        final var libraryOutput = Files.createTempDirectory(Path.of("target"), "zeron-effects-library-");
        final var appOutput = Files.createTempDirectory(Path.of("target"), "zeron-effects-client-");
        final var libraryUnit = parse("Library.zn", """
                package %s;
                public effect Failure {
                    public property message: String;
                }
                public effect Startup {
                    public property message: String;
                }
                public class Worker {
                    public work(): Int performs Failure = perform Failure.new("method");
                    public constructor start() performs Startup = perform Startup.new("constructor");
                }
                public fn fail(): String performs Failure = perform Failure.new("library");
                public fn callback(value: Int): Int performs Failure = perform Failure.new("callback");
                """.formatted(libraryPackage));

        try {
            final var libraryCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(libraryUnit),
                    libraryPackage + ".Library",
                    libraryPackage,
                    List.of(),
                    true,
                    List.of(),
                    libraryOutput);
            libraryCompiler.resolve();
            libraryCompiler.compile();

            final var index = ZeronLibraryIndex.readFromDirectory(libraryOutput);
            final var failure = index.declarations().stream()
                    .filter(ZeronLibraryIndex.ClassExport.class::isInstance)
                    .map(ZeronLibraryIndex.ClassExport.class::cast)
                    .filter(export -> export.qualifiedName().equals(libraryPackage + ".Failure"))
                    .findFirst()
                    .orElseThrow();
            assertTrue(failure.effect());
            final var failExport = index.declarations().stream()
                    .filter(ZeronLibraryIndex.FunctionExport.class::isInstance)
                    .map(ZeronLibraryIndex.FunctionExport.class::cast)
                    .filter(export -> export.qualifiedName().equals(libraryPackage + ".fail"))
                    .findFirst()
                    .orElseThrow();
            assertEquals(
                    List.of(com.maruseron.zeron.domain.TypeDescriptor.ofName(libraryPackage + ".Failure")),
                    failExport.signature().raisedEffects());

            final var appUnit = parse("Main.zn", """
                    package %s;
                    import %s.Failure;
                    import %s.Startup;
                    import %s.Worker;
                    import %s.fail;
                    import %s.callback;
                    fn handled(): String = handle (fail()) with {
                        case Failure.message(message) -> message;
                    };
                    fn captured(): () -> String = handle (perform Failure.new("captured")) with {
                        case Failure as error -> () -> error.message;
                    };
                    fn work(): Int performs Failure = Worker.new().work();
                    fn start(): Worker performs Startup = Worker.start();
                    fn callbackType(): (Int) -> Int performs Failure = callback;
                    class Details {
                        public property first: String;
                        public property second: String;
                        public pattern pair(left: String, right: String) {
                            left = this.first;
                            right = this.second;
                        }
                    }
                    effect StructuredFailure {
                        public property details: Details;
                    }
                    fn structured(): String = handle (
                        perform StructuredFailure.new(Details.new("nested", "pattern"))
                    ) with {
                        case StructuredFailure.details(Details.pair(left, right))
                            if left == "skip" -> "guarded";
                        case StructuredFailure as failure -> failure.details.first + failure.details.second;
                    };
                    fn alternatives(): String = handle (
                        perform StructuredFailure.new(Details.new("a", "b"))
                    ) with {
                        case StructuredFailure.details(Details.pair(left, right))
                            | StructuredFailure.details(Details.pair(left, right)) -> left + right;
                    };
                    fn guardedPropagation(): String performs StructuredFailure = handle (
                        perform StructuredFailure.new(Details.new("a", "b"))
                    ) with {
                        case StructuredFailure.details(Details.pair(left, right))
                            if left == "skip" -> "handled";
                    };
                    fn javaException(): Int = handle (1 / 0) with {
                        case Failure -> 1;
                    };
                    """.formatted(
                    appPackage, libraryPackage, libraryPackage, libraryPackage, libraryPackage, libraryPackage));
            final var appCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(appUnit), appPackage + ".Main", appPackage, List.of(index), true, List.of(), appOutput);
            appCompiler.resolve();
            appCompiler.compile();

            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {
                        appOutput.toUri().toURL(), libraryOutput.toUri().toURL()
                    },
                    getClass().getClassLoader())) {
                final var main = loader.loadClass(appPackage + ".Main");
                assertEquals("library", main.getMethod("handled").invoke(null));
                assertEquals("nestedpattern", main.getMethod("structured").invoke(null));
                assertEquals("ab", main.getMethod("alternatives").invoke(null));
                final var captured = main.getMethod("captured").invoke(null);
                assertEquals(
                        "captured",
                        captured.getClass()
                                .getInterfaces()[0]
                                .getMethod("invoke")
                                .invoke(captured));
                try {
                    main.getMethod("guardedPropagation").invoke(null);
                    throw new AssertionError("A failed guarded pattern must propagate the effect.");
                } catch (final InvocationTargetException exception) {
                    final var carrier = exception.getCause();
                    assertEquals(
                            "zeron.runtime.RaisedEffect", carrier.getClass().getName());
                    assertEquals(
                            appPackage + ".StructuredFailure",
                            carrier.getClass()
                                    .getMethod("payload")
                                    .invoke(carrier)
                                    .getClass()
                                    .getName());
                }
                try {
                    main.getMethod("javaException").invoke(null);
                    throw new AssertionError("Effect handlers must not catch Java exceptions.");
                } catch (final InvocationTargetException exception) {
                    assertEquals(ArithmeticException.class, exception.getCause().getClass());
                }
                try {
                    main.getMethod("start").invoke(null);
                    throw new AssertionError("Unmatched effects must be rethrown.");
                } catch (final InvocationTargetException exception) {
                    final var carrier = exception.getCause();
                    assertEquals(
                            "zeron.runtime.RaisedEffect", carrier.getClass().getName());
                    assertEquals(
                            libraryPackage + ".Startup",
                            carrier.getClass()
                                    .getMethod("payload")
                                    .invoke(carrier)
                                    .getClass()
                                    .getName());
                }
            }

            final var unhandled = parse("Invalid.zn", """
                    package %s;
                    import %s.fail;
                    fn missingDeclaration(): String = fail();
                    """.formatted(appPackage, libraryPackage));
            final var failedResolution = new ResolutionService()
                    .resolveUnitsWithDiagnostics(List.of(
                            unhandled,
                            ZeronLibraryIndexBuilder.toCompilationUnits(index, "library-index")
                                    .getFirst()));
            assertFalse(failedResolution.errors().isEmpty());
            assertTrue(failedResolution.errors().stream()
                    .anyMatch(error -> error.message().contains("Undeclared raised effects")));
        } finally {
            deleteTree(libraryOutput);
            deleteTree(appOutput);
        }
    }

    @Test
    public void respondingRaisesResumeThroughTailResumptiveHandlers() throws Exception {
        final var packageName =
                "respondingEffects" + UUID.randomUUID().toString().replace("-", "");
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-responding-effects-");
        final var unit = parse("Main.zn", """
                package %s;
                public effect Ask<T> responds T {}
                public effect Yield<T> responds Unit {
                    public property value: T;
                }
                public effect Failure {
                    public property message: String;
                }
                fn compute(): Int performs Ask<Int> = perform Ask<Int>() + 22;
                fn asked(): Int = handle (compute()) with {
                    case Ask<Int>, k -> k.resume(8);
                };
                fn yielded(): Unit = handle (perform Yield<Int>(5)) with {
                    case Yield<Int>(value), k -> k.resume(());
                };
                fn nested(): Int = handle (perform Ask<Int>()) with {
                    case Ask<Int>, outer -> outer.resume(handle (perform Ask<Int>()) with {
                        case Ask<Int>, inner -> inner.resume(3);
                    });
                };
                fn mixed(): Int = handle (perform Ask<Int>() + 1) with {
                    case Ask<Int>, k -> k.resume(5);
                    case Failure as failure -> failure.message.length();
                };
                fn abortiveStillWorks(): Int = handle (perform Failure.new("boom")) with {
                    case Ask<Int>, k -> k.resume(1);
                    case Failure -> 9;
                };
                """.formatted(packageName));
        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(unit), packageName + ".Main", packageName, List.of(), true, List.of(), output);
            final var resolution = compiler.resolveWithDiagnostics();
            assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());
            final var compilation = compiler.compileWithDiagnostics();
            assertTrue(compilation.diagnostics().toString(), compilation.successful());

            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
                final var main = loader.loadClass(packageName + ".Main");
                assertEquals(30, main.getMethod("asked").invoke(null));
                main.getMethod("yielded").invoke(null);
                assertEquals(3, main.getMethod("nested").invoke(null));
                assertEquals(6, main.getMethod("mixed").invoke(null));
                assertEquals(9, main.getMethod("abortiveStillWorks").invoke(null));
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void standardLibraryRespondingEffectsAreUsable() throws Exception {
        final var packageName =
                "stdlibResponding" + UUID.randomUUID().toString().replace("-", "");
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-stdlib-responding-");
        final var unit = parse("Main.zn", """
                package %s;
                import zeron.lang.Ask;
                import zeron.lang.Yield;
                import zeron.lang.Log;
                fn asked(): Int = handle (perform Ask<Int>()) with {
                    case Ask<Int>, k -> k.resume(7);
                };
                fn yielded(): Unit = handle (perform Yield<Int>(1)) with {
                    case Yield<Int>(value), k -> k.resume(());
                };
                fn logged(): Unit = handle (perform Log.new("message")) with {
                    case Log(message), k -> k.resume(());
                };
                """.formatted(packageName));
        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(unit), packageName + ".Main", packageName, List.of(), true, List.of(), output);
            final var resolution = compiler.resolveWithDiagnostics();
            assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());
            final var compilation = compiler.compileWithDiagnostics();
            assertTrue(compilation.diagnostics().toString(), compilation.successful());
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
                assertEquals(
                        7,
                        loader.loadClass(packageName + ".Main")
                                .getMethod("asked")
                                .invoke(null));
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void responseTypesRoundTripThroughCompiledLibraryIndex() throws Exception {
        final var packageName = "respondingIndex" + UUID.randomUUID().toString().replace("-", "");
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-responding-index-");
        final var unit = parse("Library.zn", """
                package %s;
                public effect Ask<T> responds T {}
                public effect Log responds Unit {
                    public property message: String;
                }
                """.formatted(packageName));
        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(unit), packageName + ".Library", packageName, List.of(), true, List.of(), output);
            compiler.resolve();
            compiler.compile();

            final var index = ZeronLibraryIndex.readFromDirectory(output);
            final var classes = index.declarations().stream()
                    .filter(ZeronLibraryIndex.ClassExport.class::isInstance)
                    .map(ZeronLibraryIndex.ClassExport.class::cast)
                    .toList();
            final var ask = classes.stream()
                    .filter(export -> export.qualifiedName().equals(packageName + ".Ask"))
                    .findFirst()
                    .orElseThrow();
            assertTrue(ask.responseType() instanceof com.maruseron.zeron.domain.TypeParameterDescriptor);
            assertEquals("T", ask.responseType().name());
            final var log = classes.stream()
                    .filter(export -> export.qualifiedName().equals(packageName + ".Log"))
                    .findFirst()
                    .orElseThrow();
            assertEquals(com.maruseron.zeron.domain.TypeDescriptor.ofUnit(), log.responseType());
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void extensionRaisedClausesParseIntoTheirFunctionTypes() {
        final var unit = parse("Extension.zn", """
                effect Failure { public property message: String; }
                class Worker {}
                extension Worker {
                    fn run(): Int performs Failure = perform Failure.new("extension");
                }
                """);
        final var namespace =
                (com.maruseron.zeron.ast.Stmt.Namespace) unit.declarations().get(2);
        final var extension = (com.maruseron.zeron.ast.Stmt.ExtensionMethod)
                namespace.members().getFirst();
        assertEquals(
                List.of(com.maruseron.zeron.domain.TypeDescriptor.ofName("Failure")),
                extension.typeDescriptor().raisedEffects());
    }

    @Test
    public void entryPointMayDeclareEffectsButTopLevelInitializersCannotRaiseThem() {
        final var entryPoint = parse("Main.zn", """
                effect Failure {}
                fn main(): Unit performs Failure = perform Failure.new();
                """);
        final var entryPointResult = new ResolutionService().resolveUnitsWithDiagnostics(List.of(entryPoint));
        assertTrue(entryPointResult.errors().isEmpty());

        final var initializer = parse("Initializer.zn", """
                effect Failure {}
                let failure: Failure = perform Failure.new();
                """);
        final var initializerResult = new ResolutionService().resolveUnitsWithDiagnostics(List.of(initializer));
        assertTrue(initializerResult.errors().stream()
                .anyMatch(error -> error.message().contains("top-level initializers")));

        final var armEffects = parse("ArmEffects.zn", """
                effect Original {}
                effect FromHandler {}
                fn original(): Int performs Original = perform Original.new();
                fn handlesAndDeclares(): Int performs FromHandler = handle (original()) with {
                    case Original -> perform FromHandler.new();
                };
                fn handlesButOmitsArmEffect(): Int = handle (original()) with {
                    case Original -> perform FromHandler.new();
                };
                fn guardedDoesNotHandle(): Int = handle (original()) with {
                    case Original if true -> 1;
                };
                """);
        final var armEffectResult = new ResolutionService().resolveUnitsWithDiagnostics(List.of(armEffects));
        assertTrue(armEffectResult.errors().stream()
                .anyMatch(error -> error.message().contains("Undeclared raised effects")
                        && error.message().contains("FromHandler")));
        assertTrue(armEffectResult.errors().stream()
                .anyMatch(error -> error.message().contains("Undeclared raised effects")
                        && error.message().contains("Original")));
    }

    @Test
    public void unhandledMainEffectEscapesAsTheRaisedEffectCarrier() throws Exception {
        final var packageName = "effectBoundary" + UUID.randomUUID().toString().replace("-", "");
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-effects-boundary-");
        final var unit = parse("Main.zn", """
                package %s;
                public effect Startup {}
                fn main(): Unit performs Startup = perform Startup.new();
                """.formatted(packageName));
        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(unit), packageName + ".Main", packageName, List.of(), true, List.of(), output);
            compiler.resolve();
            compiler.compile();

            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
                try {
                    loader.loadClass(packageName + ".Main").getMethod("main").invoke(null);
                    throw new AssertionError("The host boundary must not swallow an unhandled effect.");
                } catch (final InvocationTargetException exception) {
                    final var carrier = exception.getCause();
                    assertEquals(
                            "zeron.runtime.RaisedEffect", carrier.getClass().getName());
                    final var payload = carrier.getClass().getMethod("payload").invoke(carrier);
                    assertEquals(
                            packageName + ".Startup",
                            payload.getClass().getInterfaces()[0].getName());
                }
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void genericEffectParametersPropagateAndValidateRuntimeValues() throws Exception {
        final var packageName = "genericEffect" + UUID.randomUUID().toString().replace("-", "");
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-generic-effects-");
        final var unit = parse("Main.zn", """
                package %s;
                public effect Failure {}
                fn relay<E admits effect>(value: E): Int performs E = perform value;
                fn handled(): Int = handle (relay(Failure.new())) with {
                    case Failure -> 7;
                };
                """.formatted(packageName));
        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(unit), packageName + ".Main", packageName, List.of(), true, List.of(), output);
            compiler.resolve();
            compiler.compile();

            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
                final var main = loader.loadClass(packageName + ".Main");
                assertEquals(7, main.getMethod("handled").invoke(null));
                try {
                    main.getMethod("relay", Object.class).invoke(null, "not an effect");
                    throw new AssertionError("The generic effect boundary must reject non-effect values.");
                } catch (final InvocationTargetException exception) {
                    assertEquals(ClassCastException.class, exception.getCause().getClass());
                }
            }
        } finally {
            deleteTree(output);
        }

        final var unresolvedCase = parse("GenericHandler.zn", """
                fn invalid<E admits effect>(value: E): Int = handle (perform value) with {
                    case E -> 1;
                };
                """);
        assertTrue(new ResolutionService()
                .resolveUnitsWithDiagnostics(List.of(unresolvedCase)).errors().stream()
                        .anyMatch(error -> error.message().contains("concrete effect type")));
    }

    @Test
    public void fieldOnlyEffectPositionalPatternsReportArityDiagnostics() {
        final var unit = parse("FieldOnlyPattern.zn", """
                effect E {
                    b: Int;
                    public s(): Unit = ();
                }
                fn main() {
                    handle (perform E.new(2)) with {
                        case E(a) -> ();
                    };
                }
                """);
        final var resolution = new ResolutionService().resolveUnitsWithDiagnostics(List.of(unit));
        assertFalse(resolution.errors().toString(), resolution.errors().isEmpty());
        assertTrue(
                resolution.errors().toString(),
                resolution.errors().stream()
                        .anyMatch(error ->
                                error.message().contains("Effect payload pattern expects 0 component patterns")));
    }

    @Test
    public void statelessEffectMethodsDispatchThroughTheirInterface() throws Exception {
        final var packageName =
                "statelessDispatch" + UUID.randomUUID().toString().replace("-", "");
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-stateless-dispatch-");
        final var unit = parse("Main.zn", """
                package %s;
                public effect E responds Int {
                    public s(): Int = 7;
                }
                fn result(): Int = handle (perform E.new()) with {
                    case E() as e, k -> k.resume(e.s());
                };
                """.formatted(packageName));
        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(unit), packageName + ".Main", packageName, List.of(), true, List.of(), output);
            final var resolution = compiler.resolveWithDiagnostics();
            assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());
            final var compilation = compiler.compileWithDiagnostics();
            assertTrue(compilation.diagnostics().toString(), compilation.successful());

            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
                assertEquals(
                        7,
                        loader.loadClass(packageName + ".Main")
                                .getMethod("result")
                                .invoke(null));
            }
        } finally {
            deleteTree(output);
        }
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
