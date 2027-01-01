package com.maruseron.zeron.compile;

import com.maruseron.zeron.CompiledStandardLibraryFixture;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.diagnostic.Diagnostic;
import com.maruseron.zeron.domain.GenericDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.ZeronLibraryIndex;
import com.maruseron.zeron.domain.ZeronVersions;
import com.maruseron.zeron.scan.Scanner;
import zeron.runtime.ContinuationProviderLoader;

import org.junit.Test;

import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class Zep0261TypedResumeTokenTest {
    @Test
    public void caseArgumentIsLexicallyScopedAndResolvedBySymbol() {
        final var source = """
                package zep0261scope;
                public effect Ask<T> responds T {}
                public effect Silent {}
                fn ask(): Int performs Ask<Int> = perform Ask<Int>();
                fn askString(): String performs Ask<Int> {
                    let ignored = perform Ask<Int>();
                    return "kept";
                }
                public fn shadowed(): String = handle (askString()) with {
                    case Ask<Int>, k -> {
                        let k = "shadow";
                        yield k;
                    };
                };
                public fn guardedOuter(k: Boolean): Int performs Ask<Int> = handle (ask()) with {
                    case Ask<Int> if k, k -> k.resume(5);
                };
                public class FieldShadow {
                    k: Int;
                    public constructor new;
                    public run(): Int performs Ask<Int> = handle (ask()) with {
                        case Ask<Int>, k -> k.resume(5);
                    };
                }
                """;
        final var unit = parse("Scope.zn", source);
        final var resolution = CompiledStandardLibraryFixture.resolveUnitsWithDiagnostics(List.of(unit));
        assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());

        final var guardSource = """
                package zep0261guard;
                public effect Ask<T> responds T {}
                fn ask(): Int performs Ask<Int> = perform Ask<Int>();
                public fn badGuard(): Int = handle (ask()) with {
                    case Ask<Int> if k.isDone(), k -> k.resume(5);
                };
                """;
        final var guardErrors = resolveErrors(guardSource);
        assertTrue(guardErrors.stream().anyMatch(error -> onLine(error, guardSource, "if k.isDone()")));

        final var shadowSource = """
                package zep0261shadow;
                public effect Ask<T> responds T {}
                fn askString(): String performs Ask<Int> {
                    let ignored = perform Ask<Int>();
                    return "kept";
                }
                public fn shadowCall(): String = handle (askString()) with {
                    case Ask<Int>, k -> {
                        let k = "shadow";
                        yield k.resume(1);
                    };
                };
                """;
        final var shadowErrors = resolveErrors(shadowSource);
        assertFalse(shadowErrors.toString(), shadowErrors.isEmpty());
        assertTrue(
                shadowErrors.toString(),
                shadowErrors.stream().anyMatch(error -> error.message().contains("resume")));
    }

    @Test
    public void caseArgumentWithoutResponseErrorsAtBinding() {
        final var source = """
                package zep0261noresponse;
                public effect Silent {}
                public fn noResponse(): Int = handle (perform Silent.new()) with {
                    case Silent, k -> 8;
                };
                """;
        final var errors = resolveErrors(source);
        assertTrue(
                errors.toString(),
                errors.stream()
                        .anyMatch(error -> error.message().contains("does not declare a response type")
                                && onLine(error, source, "case Silent, k")));
    }

    @Test
    public void resumeAndContMembersUseOrdinaryMemberResolution() {
        final var wrongArgument = """
                package zep0261arg;
                public effect Ask<T> responds T {}
                fn body(): Int performs Ask<Int> = perform Ask<Int>();
                public fn wrong(): Int = handle (body()) with {
                    case Ask<Int>, k -> k.resume("no");
                };
                """;
        final var argErrors = resolveErrors(wrongArgument);
        assertTrue(
                argErrors.toString(),
                argErrors.stream()
                        .anyMatch(error -> error.message().contains("Int")
                                && error.message().contains("String")));

        final var wrongResult = """
                package zep0261result;
                public effect Ask<T> responds T {}
                fn body(): Int performs Ask<Int> = perform Ask<Int>();
                public fn wrong(): Int = handle (body()) with {
                    case Ask<Int>, k -> {
                        let value: String = k.resume(8);
                        yield value.length();
                    };
                };
                """;
        final var resultErrors = resolveErrors(wrongResult);
        assertTrue(
                resultErrors.toString(),
                resultErrors.stream()
                        .anyMatch(error -> error.message().contains("String")
                                && error.message().contains("Int")));

        final var invariance = """
                package zep0261invariance;
                public fn widenResult(k: Cont<Int, Int>): Cont<Int, Any> = k;
                public fn widenResponse(k: Cont<Int, Int>): Cont<Any, Int> = k;
                """;
        final var invarianceErrors = resolveErrors(invariance);
        assertTrue(invarianceErrors.toString(), invarianceErrors.size() >= 2);
        assertTrue(
                invarianceErrors.toString(),
                invarianceErrors.stream().allMatch(error -> error.message().contains("zeron.runtime.Cont")));

        final var cancelRow = """
                package zep0261cancelrow;
                public effect Ask<T> responds T {}
                fn body(): Int performs Ask<Int> = perform Ask<Int>();
                public fn missingRow(): Int = handle (body()) with {
                    case Ask<Int>, k -> {
                        k.cancel();
                        yield 1;
                    };
                };
                """;
        final var cancelErrors = resolveErrors(cancelRow);
        assertTrue(
                cancelErrors.toString(),
                cancelErrors.stream().anyMatch(error -> error.message().contains("DisposeFailure")));

        final var nameable = """
                package zep0261nameable;
                public class Box {
                    public constructor new;
                }
                public fn accepts(k: Cont<Int, Int>): Int = k.resume(4);
                public fn observes(k: Cont<Int, Int>): Boolean = k.isDone();
                public fn forward<R, T>(k: Cont<R, T>, value: R): T = k.resume(value);
                public fn acceptsNullable(k: Cont<Int, Int?>): Boolean = k.isDone();
                public fn acceptsMutable(k: Cont<Int, &Box>): Boolean = k.isDone();
                """;
        final var nameableUnit = parse("Nameable.zn", nameable);
        final var resolution = CompiledStandardLibraryFixture.resolveUnitsWithDiagnostics(List.of(nameableUnit));
        assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());
    }

    @Test
    public void levelSelectionRunsAfterResolution() {
        final var source = """
                package zep0261levels;
                import zeron.resource.DisposeFailure;
                public effect Ask<T> responds T {}
                fn body(): Int performs Ask<Int> = perform Ask<Int>();
                public fn exactTail(): Int = handle (body()) with {
                    case Ask<Int>, k -> k.resume(8);
                };
                public fn blockTail(): Int = handle (body()) with {
                    case Ask<Int>, k -> {
                        let before = 1;
                        let value = before + 7;
                        yield k.resume(value);
                    };
                };
                public fn nonTail(): Int = handle (body()) with {
                    case Ask<Int>, k -> {
                        let resumed = k.resume(8);
                        yield resumed + 1;
                    };
                };
                public fn isDoneUse(): Int performs DisposeFailure = handle (body()) with {
                    case Ask<Int>, k -> {
                        let done = k.isDone();
                        k.cancel();
                        yield if (done) then 0 else 8;
                    };
                };
                """;
        final var unit = parse("Levels.zn", source);
        final var resolution = CompiledStandardLibraryFixture.resolveUnitsWithDiagnostics(List.of(unit));
        assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());

        final var expected = cont(TypeDescriptor.ofInt(), TypeDescriptor.ofInt());

        final var exact = handleOf(unit, "exactTail");
        assertNull(exact.level3Body());
        assertEquals(expected, exact.arms.getFirst().resumeTokenType());
        assertFalse(exact.arms.getFirst().tailTransfer());

        final var blockTail = handleOf(unit, "blockTail");
        assertNotNull(blockTail.level3Body());
        assertEquals(expected, blockTail.arms.getFirst().resumeTokenType());
        assertTrue(blockTail.arms.getFirst().tailTransfer());
        assertNotNull(blockTail.arms.getFirst().tailResumeArgument());

        final var nonTail = handleOf(unit, "nonTail");
        assertNotNull(nonTail.level3Body());
        assertEquals(expected, nonTail.arms.getFirst().resumeTokenType());
        assertFalse(nonTail.arms.getFirst().tailTransfer());
        assertNull(nonTail.arms.getFirst().tailResumeArgument());

        final var isDoneUse = handleOf(unit, "isDoneUse");
        assertNotNull(isDoneUse.level3Body());
        assertFalse(isDoneUse.arms.getFirst().tailTransfer());
    }

    @Test
    public void captureRestrictionsAndConsumingResumeReportTargetedDiagnostics() {
        final var secondResumeSource = """
                package zep0261twice;
                public effect Ask<T> responds T {}
                fn body(): Int performs Ask<Int> = perform Ask<Int>();
                public fn twice(): Int = handle (body()) with {
                    case Ask<Int>, k -> {
                        let first = k.resume(1);
                        yield k.resume(2);
                    };
                };
                """;
        final var secondResume = resolveErrors(secondResumeSource);
        assertTrue(
                secondResume.toString(),
                secondResume.stream().anyMatch(error -> error.message().contains("already")));

        final var disposeSource = """
                package zep0261dispose;
                import zeron.resource.DisposeFailure;
                public effect Ask<T> responds T {}
                public class Captures {
                    public constructor new;
                    public scoped mut dispose(): Unit performs DisposeFailure {
                        handle (perform Ask<Int>()) with {
                            case Ask<Int>, k -> {
                                let resumed = k.resume(1);
                                yield resumed;
                            };
                        };
                    }
                }
                """;
        final var disposeErrors = resolveErrors(disposeSource);
        assertTrue(
                disposeErrors.toString(),
                disposeErrors.stream()
                        .anyMatch(error ->
                                error.message().contains("cannot install a handler that captures a continuation")
                                        && onLine(error, disposeSource, "k.resume(1)")));

        final var handlerLiteralSource = """
                package zep0261handlerliteral;
                public effect Ask<T> responds T {}
                public fn bad(): Int = handle (perform Ask<Int>()) with handler {
                    case Ask<Int>, k -> {
                        let resumed = k.resume(1);
                        yield resumed;
                    };
                };
                """;
        final var handlerLiteralErrors = resolveErrors(handlerLiteralSource);
        assertTrue(
                handlerLiteralErrors.toString(),
                handlerLiteralErrors.stream()
                        .anyMatch(error -> error.message().contains("Resuming handler cases are only supported")
                                && onLine(error, handlerLiteralSource, "k.resume(1)")));
    }

    @Test
    public void neverProtectedTypeProducesContOfNever() throws Exception {
        final var packageName = "zep0261never" + UUID.randomUUID().toString().replace("-", "");
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-zep0261-never-");
        final var source = """
                package %s;
                public effect Ask<T> responds T {}
                fn diverges(): Never performs Ask<Int> {
                    let ignored = perform Ask<Int>();
                    return diverges();
                }
                public fn neverCase(): Int = handle (diverges()) with {
                    case Ask<Int>, k -> {
                        let token: Cont<Int, Never> = k;
                        let value: Int = k.resume(1);
                        yield value;
                    };
                };
                """.formatted(packageName);
        final var unit = parse("Main.zn", source);
        final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                List.of(unit), packageName + ".Main", packageName, List.of(), true, List.of(), output);
        try {
            final var resolution = compiler.resolveWithDiagnostics();
            assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());
            final var handle = handleOf(unit, "neverCase");
            assertNotNull(handle.level3Body());
            assertEquals(
                    cont(TypeDescriptor.ofInt(), TypeDescriptor.ofNever()),
                    handle.arms.getFirst().resumeTokenType());

            final var compilation = compiler.compileWithDiagnostics();
            assertTrue(compilation.diagnostics().toString(), compilation.successful());
            try (final var loader = CompiledStandardLibraryFixture.classLoader(output)) {
                Class.forName(packageName + ".Main", true, loader);
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void typedResumeHandlersKeepRuntimeBehavior() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "zep0261runtime" + suffix;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-zep0261-runtime-");
        final var source = """
                package %s;
                import zeron.resource.DisposeFailure;
                public effect Ask<T> responds T {}
                public effect AskString<T> responds String {}
                public effect AskInts responds Array<Int> {}
                fn compute(): Int performs Ask<Int> = perform Ask<Int>() + 2;
                fn ask(): Int performs Ask<Int> = perform Ask<Int>();
                fn askString(): String performs Ask<Int> {
                    let ignored = perform Ask<Int>();
                    return "kept";
                }
                fn askStringBody(): Int performs AskString<Int> {
                    let answer = perform AskString<Int>();
                    return answer.length();
                }
                fn askIntsBody(): Int performs AskInts {
                    let values = perform AskInts.new();
                    return values.length;
                }
                fn helperResume(k: Cont<Int, Int>): Int = k.resume(10);
                public fn level2Direct(): Int = handle (compute()) with {
                    case Ask<Int>, k -> k.resume(8);
                };
                public fn expectedArgumentFlow(): Int = handle (askIntsBody()) with {
                    case AskInts, k -> k.resume([]);
                };
                public fn responseConverted(): Int = handle (askStringBody()) with {
                    case AskString<Int>, k -> k.resume("abcd");
                };
                public fn guardOuter(): Int performs Ask<Int> {
                    let k = true;
                    return handle (ask()) with {
                        case Ask<Int> if k, k -> k.resume(5);
                    };
                }
                public fn shadowLocal(): String = handle (askString()) with {
                    case Ask<Int>, k -> {
                        let k = "shadow";
                        yield k;
                    };
                };
                public fn transformed(): Int = handle (compute()) with {
                    case Ask<Int>, k -> {
                        let resumed = k.resume(8);
                        yield resumed + 1;
                    };
                };
                public fn passedHelper(): Int = handle (compute()) with {
                    case Ask<Int>, k -> helperResume(k);
                };
                public fn storedAlias(): Int = handle (compute()) with {
                    case Ask<Int>, k -> {
                        let saved: Cont<Int, Int> = k;
                        yield saved.resume(8);
                    };
                };
                public fn lambdaCapture(): Int = handle (compute()) with {
                    case Ask<Int>, k -> {
                        let action = () -> k.resume(8);
                        yield action();
                    };
                };
                public fn nestedShadow(): Int = handle (perform Ask<Int>() + perform Ask<Int>()) with {
                    case Ask<Int>, k -> {
                        let inner = handle (perform Ask<Int>()) with {
                            case Ask<Int>, k -> k.resume(3);
                        };
                        yield k.resume(inner);
                    };
                };
                public fn cancelled(): Int performs DisposeFailure = handle (compute()) with {
                    case Ask<Int>, k -> {
                        let before = k.isDone();
                        k.cancel();
                        let after = k.isDone();
                        yield if (before or not after) then 0 else 42;
                    };
                };
                public fn aliasTwice(): Int = handle (perform Ask<Int>()) with {
                    case Ask<Int>, k -> {
                        let alias = k;
                        let first = k.resume(1);
                        yield alias.resume(2);
                    };
                };
                """.formatted(packageName);
        final var unit = parse("Main.zn", source);
        final var methods = List.of(
                "level2Direct",
                "expectedArgumentFlow",
                "responseConverted",
                "guardOuter",
                "shadowLocal",
                "transformed",
                "passedHelper",
                "storedAlias",
                "lambdaCapture",
                "nestedShadow",
                "cancelled",
                "aliasTwice");
        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(unit), packageName + ".Main", packageName, List.of(), true, List.of(), output);
            final var resolution = compiler.resolveWithDiagnostics();
            assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());
            final var compilation = compiler.compileWithDiagnostics();
            assertTrue(compilation.diagnostics().toString(), compilation.successful());

            final var result = runProgram(List.of(output), packageName + ".Main", methods);
            assertEquals(result.output, 0, result.exitCode);
            assertTrue(result.output, result.output.contains("level2Direct=10"));
            assertTrue(result.output, result.output.contains("expectedArgumentFlow=0"));
            assertTrue(result.output, result.output.contains("responseConverted=4"));
            assertTrue(result.output, result.output.contains("guardOuter=5"));
            assertTrue(result.output, result.output.contains("shadowLocal=shadow"));
            assertTrue(result.output, result.output.contains("transformed=11"));
            assertTrue(result.output, result.output.contains("passedHelper=12"));
            assertTrue(result.output, result.output.contains("storedAlias=10"));
            assertTrue(result.output, result.output.contains("lambdaCapture=10"));
            assertTrue(result.output, result.output.contains("nestedShadow=6"));
            assertTrue(result.output, result.output.contains("cancelled=42"));
            assertTrue(result.output, result.output.contains("aliasTwice=threw:IllegalStateException:"));
            assertTrue(result.output, result.output.contains("Cannot resume a continuation"));
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void contInPublicSignatureRoundTripsThroughLibraryIndex() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "zep0261contlib" + suffix;
        final var clientPackage = "zep0261contclient" + suffix;
        final var libraryOutput = Files.createTempDirectory(Path.of("target"), "zeron-zep0261-contlib-");
        final var clientOutput = Files.createTempDirectory(Path.of("target"), "zeron-zep0261-contclient-");
        final var libraryUnit = parse("Library.zn", """
                package %s;
                public fn accept(k: Cont<Int, Int>): Int = k.resume(4);
                public fn observe(k: Cont<Int, Int>): Boolean = k.isDone();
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
            final var libraryResolution = libraryCompiler.resolveWithDiagnostics();
            assertTrue(
                    libraryResolution.errors().toString(),
                    libraryResolution.errors().isEmpty());
            final var libraryCompilation = libraryCompiler.compileWithDiagnostics();
            assertTrue(libraryCompilation.diagnostics().toString(), libraryCompilation.successful());

            final var index = ZeronLibraryIndex.readFrom(libraryOutput.resolve(ZeronVersions.API_INDEX_RELATIVE_PATH));
            final var accept = index.declarations().stream()
                    .filter(ZeronLibraryIndex.FunctionExport.class::isInstance)
                    .map(ZeronLibraryIndex.FunctionExport.class::cast)
                    .filter(export -> export.qualifiedName().equals(libraryPackage + ".accept"))
                    .findFirst()
                    .orElseThrow();
            assertEquals(
                    cont(TypeDescriptor.ofInt(), TypeDescriptor.ofInt()),
                    accept.signature().parameters().getFirst());
            final var observe = index.declarations().stream()
                    .filter(ZeronLibraryIndex.FunctionExport.class::isInstance)
                    .map(ZeronLibraryIndex.FunctionExport.class::cast)
                    .filter(export -> export.qualifiedName().equals(libraryPackage + ".observe"))
                    .findFirst()
                    .orElseThrow();
            assertEquals(
                    cont(TypeDescriptor.ofInt(), TypeDescriptor.ofInt()),
                    observe.signature().parameters().getFirst());
            assertTrue(index.declarations().stream()
                    .filter(ZeronLibraryIndex.ClassExport.class::isInstance)
                    .map(ZeronLibraryIndex.ClassExport.class::cast)
                    .noneMatch(export -> export.qualifiedName().equals("zeron.runtime.Cont")));

            final var clientUnit = parse("Main.zn", """
                    package %s;
                    import %s.accept;
                    public effect Ask<T> responds T {}
                    fn body(): Int performs Ask<Int> = perform Ask<Int>() + 1;
                    public fn viaLibrary(): Int = handle (body()) with {
                        case Ask<Int>, k -> accept(k);
                    };
                    """.formatted(clientPackage, libraryPackage));
            final var clientCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(clientUnit),
                    clientPackage + ".Main",
                    clientPackage,
                    List.of(index),
                    true,
                    List.of(),
                    clientOutput);
            final var clientResolution = clientCompiler.resolveWithDiagnostics();
            assertTrue(
                    clientResolution.errors().toString(),
                    clientResolution.errors().isEmpty());
            final var clientCompilation = clientCompiler.compileWithDiagnostics();
            assertTrue(clientCompilation.diagnostics().toString(), clientCompilation.successful());

            final var result =
                    runProgram(List.of(clientOutput, libraryOutput), clientPackage + ".Main", List.of("viaLibrary"));
            assertEquals(result.output, 0, result.exitCode);
            assertTrue(result.output, result.output.contains("viaLibrary=5"));
        } finally {
            deleteTree(clientOutput);
            deleteTree(libraryOutput);
        }
    }

    private static List<Diagnostic> resolveErrors(final String source) {
        final var unit = parse("Invalid.zn", source);
        final var resolution = CompiledStandardLibraryFixture.resolveUnitsWithDiagnostics(List.of(unit));
        assertFalse(
                "Expected resolution errors for: " + source, resolution.errors().isEmpty());
        return resolution.errors();
    }

    private static boolean onLine(final Diagnostic diagnostic, final String source, final String text) {
        return diagnostic.primarySpan().start().line() == lineOf(source, text);
    }

    private static GenericDescriptor cont(final TypeDescriptor response, final TypeDescriptor result) {
        return TypeDescriptor.genericOf(TypeDescriptor.ofName("zeron.runtime.Cont"), response, result);
    }

    private static Expr.Handle handleOf(final CompilationUnit unit, final String functionName) {
        for (final var statement : unit.declarations()) {
            if (!(statement instanceof Stmt.Function function)
                    || !function.name().lexeme().equals(functionName)) continue;
            for (final var bodyStatement : function.body()) {
                if (bodyStatement instanceof Stmt.Return returned && returned.value() instanceof Expr.Handle handle) {
                    return handle;
                }
            }
        }
        throw new AssertionError("No handle expression found in function " + functionName);
    }

    private static int lineOf(final String source, final String text) {
        final var index = source.indexOf(text);
        assertTrue(text, index >= 0);
        return (int) source.substring(0, index)
                        .chars()
                        .filter(character -> character == '\n')
                        .count()
                + 1;
    }

    private record ProgramResult(int exitCode, String output) {}

    private static ProgramResult runProgram(
            final List<Path> outputs, final String mainClass, final List<String> methods) throws Exception {
        assertTrue(
                "level-3 requires the continuation provider export", ContinuationProviderLoader.loomPackagePresent());
        final var java = Path.of(
                System.getProperty("java.home"),
                "bin",
                System.getProperty("os.name").toLowerCase().contains("win") ? "java.exe" : "java");
        final var command = new ArrayList<String>();
        command.add(java.toString());
        command.addAll(ContinuationProviderLoader.launcherArguments());
        command.add("-D" + ContinuationProviderLoader.BACKEND_PROPERTY + "=a");
        command.add("-cp");
        final var classpath = new StringBuilder(System.getProperty("java.class.path"));
        classpath.append(File.pathSeparator).append(CompiledStandardLibraryFixture.classDirectory());
        for (final var output : outputs) {
            classpath.append(File.pathSeparator).append(output);
        }
        command.add(classpath.toString());
        command.add(Program.class.getName());
        command.add(mainClass);
        command.addAll(methods);

        final var process =
                new ProcessBuilder(command).redirectErrorStream(true).start();
        final var completed = process.waitFor(60, TimeUnit.SECONDS);
        if (!completed) {
            process.destroyForcibly();
            throw new AssertionError("ZEP-0261 program timed out");
        }
        final var text = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return new ProgramResult(process.exitValue(), text);
    }

    /// Runs in a fresh JVM so the continuation provider can see the module export.
    public static final class Program {
        public static void main(final String[] arguments) throws Exception {
            final var main = Class.forName(arguments[0]);
            for (int index = 1; index < arguments.length; index++) {
                final var name = arguments[index];
                try {
                    System.out.println(name + "=" + main.getMethod(name).invoke(null));
                } catch (final InvocationTargetException failure) {
                    final var cause = failure.getCause();
                    System.out.println(name + "=threw:" + cause.getClass().getSimpleName() + ":" + cause.getMessage());
                }
            }
        }
    }

    private static CompilationUnit parse(final String sourceName, final String source) {
        final var parsed = Parser.of(Scanner.from(source, sourceName).scanTokens())
                .parseCompilationUnitWithDiagnostics(sourceName);
        assertTrue("Parse errors: " + parsed.diagnostics(), parsed.diagnostics().isEmpty());
        return parsed.compilationUnit();
    }

    private static void deleteTree(final Path path) throws Exception {
        if (!Files.exists(path)) return;
        try (final var paths = Files.walk(path)) {
            for (final var entry : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(entry);
            }
        }
    }
}
