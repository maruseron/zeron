package com.maruseron.zeron.compile;

import com.maruseron.zeron.CompiledStandardLibraryFixture;

import com.maruseron.zeron.analize.ResolutionService;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.diagnostic.Diagnostic;
import com.maruseron.zeron.scan.Scanner;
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
import static org.junit.Assert.assertTrue;

public final class Zep0251EffectMatchTest {
    @Test
    public void abortiveAndResumingEffectCasesRun() throws Exception {
        final var packageName = "zep0251run" + UUID.randomUUID().toString().replace("-", "");
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-zep0251-");
        final var unit = parse("Main.zn", """
                package %s;
                public effect Ask<T> responds T {}
                public effect Fail {}
                fn ask(): Int performs Ask<Int> = perform Ask<Int>();
                fn askTwice(): Int performs Ask<Int> {
                    let first = perform Ask<Int>();
                    let second = perform Ask<Int>();
                    return first + second;
                }
                fn fail(): Int performs Fail {
                    perform Fail.new();
                    return 1;
                }
                fn askThenFail(): Int performs Ask<Int>, Fail {
                    let value = perform Ask<Int>();
                    if (value < 0) {
                        perform Fail.new();
                    }
                    return value;
                }
                public fn abortive(): Int = match (fail()) {
                    case 0 -> 0;
                    case _ -> 1;
                    case performs Fail -> 7;
                };
                public fn resuming(): Int = match (ask()) {
                    case 3 -> 3;
                    case _ -> 0;
                    case performs Ask<Int>, k -> k.resume(3);
                };
                public fn deepResuming(): Int = match (askTwice()) {
                    case 8 -> 8;
                    case _ -> 0;
                    case performs Ask<Int>, k -> k.resume(4);
                };
                public fn afterResumptionAbortive(): Int = match (askThenFail()) {
                    case 0 -> 0;
                    case _ -> 1;
                    case performs Ask<Int>, k -> k.resume(-1);
                    case performs Fail -> 42;
                };
                public fn catchAll(): Int = match (fail()) {
                    case 0 -> 0;
                    case _ -> 1;
                    case performs Effect -> 9;
                };
                public fn valueGuardEscapes(): Int = handle (match (1) {
                    case 1 if guarded() -> 1;
                    case _ -> 2;
                    case performs Ask<Int>, k -> k.resume(0);
                }) with {
                    case Ask<Int>, k -> k.resume(1);
                };
                fn guarded(): Boolean performs Ask<Int> = perform Ask<Int>() == 1;
                """.formatted(packageName));
        final var methods = List.of("abortive", "resuming", "deepResuming",
                "afterResumptionAbortive", "catchAll", "valueGuardEscapes");
        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(unit), packageName + ".Main", packageName, List.of(), true, List.of(), output);
            final var resolution = compiler.resolveWithDiagnostics();
            assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());
            final var compilation = compiler.compileWithDiagnostics();
            assertTrue(compilation.diagnostics().toString(), compilation.successful());

            final var result = runProgram(List.of(output), packageName + ".Main", methods);
            assertEquals(result.output, 0, result.exitCode);
            assertTrue(result.output, result.output.contains("abortive=7"));
            assertTrue(result.output, result.output.contains("resuming=3"));
            assertTrue(result.output, result.output.contains("deepResuming=8"));
            assertTrue(result.output, result.output.contains("afterResumptionAbortive=42"));
            assertTrue(result.output, result.output.contains("catchAll=9"));
            assertTrue(result.output, result.output.contains("valueGuardEscapes=1"));
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void surfaceAndDiagnostics() {
        final var onlyEffect = Parser.of(Scanner.from("""
                effect Ask<T> responds T {}
                fn bad(): Int = match (perform Ask<Int>()) {
                    case performs Ask<Int>, k -> k.resume(1);
                };
                """).scanWithDiagnostics()).parseCompilationUnitWithDiagnostics("only.zn");
        assertTrue(onlyEffect.diagnostics().toString(), onlyEffect.diagnostics().stream()
                .anyMatch(diagnostic -> diagnostic.code().value().equals("ZR1118")));

        final var order = Parser.of(Scanner.from("""
                effect Ask<T> responds T {}
                fn bad(): Int = match (1) {
                    case performs Ask<Int>, k -> k.resume(1);
                    case Int as n -> n;
                };
                """).scanWithDiagnostics()).parseCompilationUnitWithDiagnostics("order.zn");
        assertTrue(order.diagnostics().toString(), order.diagnostics().stream()
                .anyMatch(diagnostic -> diagnostic.code().value().equals("ZR1117")));

        final var shadowed = resolveErrors("""
                effect Ask<T> responds T {}
                fn ask(): Int performs Ask<Int> = perform Ask<Int>();
                fn bad(): Int = match (ask()) {
                    case 0 -> 0;
                    case _ -> 1;
                    case performs Ask<Int>, k -> k.resume(1);
                    case performs Ask<Int> -> 0;
                };
                """);
        assertTrue(shadowed.toString(), shadowed.stream()
                .anyMatch(error -> error.code().value().equals("ZR2070")));

        final var badResume = resolveErrors("""
                effect Ask<T> responds T {}
                fn ask(): Int performs Ask<Int> = perform Ask<Int>();
                fn bad(): Int = match (ask()) {
                    case 0 -> 0;
                    case _ -> 1;
                    case performs Ask<Int>, k -> {
                        let resumed = k.resume(1);
                        yield resumed + 1;
                    };
                };
                """);
        assertTrue(badResume.toString(), badResume.stream()
                .anyMatch(error -> error.message().contains("inline 'handle'")));

        final var closed = parse("Closed.zn", """
                effect Ask<T> responds T {}
                effect Other {}
                fn plain(): Int = 1;
                fn bad(): Int = match (plain()) {
                    case 0 -> 0;
                    case _ -> 1;
                    case performs Other -> 0;
                };
                """);
        final var closedResult = CompiledStandardLibraryFixture.resolveUnitsWithDiagnostics(List.of(closed));
        assertTrue(closedResult.errors().toString(), closedResult.errors().isEmpty());
        assertTrue(closedResult.warnings().toString(), closedResult.warnings().stream()
                .anyMatch(warning -> warning.code().value().equals("ZR3066")));

        final var open = parse("Open.zn", """
                effect Other {}
                fn relay<E admits effect...>(callback: () -> Int performs E): Int performs E =
                    match (callback()) {
                        case 0 -> 0;
                        case _ -> 1;
                        case performs Other -> 0;
                    };
                """);
        final var openResult = CompiledStandardLibraryFixture.resolveUnitsWithDiagnostics(List.of(open));
        assertTrue(openResult.errors().toString(), openResult.errors().isEmpty());
        assertFalse(openResult.warnings().toString(), openResult.warnings().stream()
                .anyMatch(warning -> warning.code().value().equals("ZR3066")
                        && "Open.zn".equals(warning.primarySpan().sourcePath())));

        final var unknown = parse("Unknown.zn", """
                effect Other {}
                fn relay<E admits effect>(callback: () -> Int performs E): Int performs E =
                    match (callback()) {
                        case 0 -> 0;
                        case _ -> 1;
                        case performs Other -> 0;
                    };
                """);
        final var unknownResult = CompiledStandardLibraryFixture.resolveUnitsWithDiagnostics(List.of(unknown));
        assertTrue(unknownResult.errors().toString(), unknownResult.errors().isEmpty());
        assertFalse(unknownResult.warnings().toString(), unknownResult.warnings().stream()
                .anyMatch(warning -> warning.code().value().equals("ZR3066")
                        && "Unknown.zn".equals(warning.primarySpan().sourcePath())));
    }

    private static List<Diagnostic> resolveErrors(final String source) {
        final var unit = parse("Test.zn", source);
        final var result = new ResolutionService().resolveUnitsWithDiagnostics(List.of(unit));
        return result.errors();
    }

    private static CompilationUnit parse(final String sourceName, final String source) {
        final var parsed = Parser.of(Scanner.from(source, sourceName).scanTokens())
                .parseCompilationUnitWithDiagnostics(sourceName);
        assertTrue("Parse errors: " + parsed.diagnostics(), parsed.diagnostics().isEmpty());
        return parsed.compilationUnit();
    }

    private record ProgramResult(int exitCode, String output) {}

    private static ProgramResult runProgram(final List<Path> outputs,
                                            final String mainClass,
                                            final List<String> methods) throws Exception {
        final var java = Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").toLowerCase().contains("win") ? "java.exe" : "java");
        final var command = new ArrayList<String>();
        command.add(java.toString());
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
        final var process = new ProcessBuilder(command).redirectErrorStream(true).start();
        final var completed = process.waitFor(60, TimeUnit.SECONDS);
        if (!completed) {
            process.destroyForcibly();
            throw new AssertionError("ZEP-0251 program timed out");
        }
        final var text = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return new ProgramResult(process.exitValue(), text);
    }

    public static final class Program {
        public static void main(final String[] arguments) throws Exception {
            final var main = Class.forName(arguments[0]);
            for (int index = 1; index < arguments.length; index++) {
                final var name = arguments[index];
                try {
                    System.out.println(name + "=" + main.getMethod(name).invoke(null));
                } catch (final InvocationTargetException failure) {
                    final var cause = failure.getCause();
                    System.out.println(name + "=threw:" + cause.getClass().getSimpleName()
                            + ":" + cause.getMessage());
                }
            }
        }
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
