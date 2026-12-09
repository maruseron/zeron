package com.maruseron.zeron.compile;

import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.scan.Scanner;
import org.junit.Test;

import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/// Manual ZEP-0198 stage 3 throughput probe: compiles a hot statement-position loop that calls an
/// ordinary top-level `Unit` function and runs it in its own JVM. Run it alone on either side of the
/// stage with `mvn -q -Dtest=UnitCallThroughputProbe test`; the `RESULT` lines are the comparison
/// point. A parallel suite run shares the machine and inflates the numbers, so it is a manual probe.
///
/// The callee stores into an array so the call stays observable and cannot be optimized away. Each
/// run also repeats with inlining disabled, which keeps the call boundary so the ABI's return
/// instructions are part of the loop. The figures are a smoke-level record of direction and order of
/// magnitude, not a JMH result.
public final class UnitCallThroughputProbe {
    private static final String SOURCE = """
            package %s;
            fn step(values: &Array<Int>, index: Int, value: Int): Unit {
                values[index] = values[index] + value;
            }
            fn bench(iterations: Int): Int {
                let values: &Array<Int> = [0, 0, 0, 0, 0, 0, 0, 0];
                let mut index = 0;
                let mut i = 0;
                while (i < iterations) {
                    step(values, index, i);
                    index = (index + 1) %% 8;
                    i = i + 1;
                }
                return values[0] + values[7];
            }
            fn main() {}
            """;

    /// Child-JVM entry point. Arguments: output directory, main class name, iterations, repeats,
    /// and whether this run disables inlining.
    public static void main(final String[] args) throws Exception {
        final var output = Path.of(args[0]);
        final var mainClassName = args[1];
        final var iterations = Integer.parseInt(args[2]);
        final var repeats = Integer.parseInt(args[3]);
        final var inlining = args.length < 5 || !Boolean.parseBoolean(args[4]);

        try (final var loader = new URLClassLoader(new URL[]{output.toUri().toURL()},
                ClassLoader.getPlatformClassLoader())) {
            final var main = loader.loadClass(mainClassName);
            final Method bench = main.getMethod("bench", int.class);

            for (var warmup = 0; warmup < 10; warmup++) bench.invoke(null, iterations);

            var best = Long.MAX_VALUE;
            var sink = 0;
            for (var repeat = 0; repeat < repeats; repeat++) {
                final var start = System.nanoTime();
                sink += (Integer) bench.invoke(null, iterations);
                best = Math.min(best, System.nanoTime() - start);
            }

            System.out.println("RESULT totalNs=" + best
                    + " iterations=" + iterations
                    + " nsPerCall=" + ((double) best / iterations)
                    + " inlining=" + inlining
                    + " sink=" + sink);
        }
    }

    @Test
    public void measure() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "unitCall" + suffix;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-unit-call-");
        try {
            compile(packageName, output);
            run(output, packageName, false);
            // A second run disables inlining, so the call boundary survives and the ABI's return
            // instructions are part of the measured loop instead of disappearing into the callee.
            run(output, packageName, true);
        } finally {
            deleteTree(output);
        }
    }

    private static void run(final Path output, final String packageName, final boolean noInlining)
            throws Exception {
        final var javaExecutable =
                Path.of(System.getProperty("java.home"), "bin", "java").toString();
        final var classpath = Path.of(UnitCallThroughputProbe.class.getProtectionDomain()
                .getCodeSource().getLocation().toURI()).toString();
        final var command = new java.util.ArrayList<>(List.of(javaExecutable));
        if (noInlining) {
            command.add("-XX:MaxInlineSize=0");
            command.add("-XX:FreqInlineSize=0");
        }
        command.addAll(List.of("-cp", classpath, UnitCallThroughputProbe.class.getName(),
                output.toAbsolutePath().toString(), packageName + ".Main", "2000000", "15",
                Boolean.toString(noInlining)));
        final var process = new ProcessBuilder(command).redirectErrorStream(true).start();
        final var text = new String(process.getInputStream().readAllBytes(),
                StandardCharsets.UTF_8);
        final var exitCode = process.waitFor();
        assertEquals("probe failed\n" + text, 0, exitCode);
        final var result = text.lines()
                .filter(line -> line.startsWith("RESULT "))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no RESULT line\n" + text));
        System.out.println(result);
        assertTrue("The probe must report a positive per-call cost.", result.contains("nsPerCall="));
        assertFalse("The probe must exercise the call loop.", result.contains("nsPerCall=0.0 "));
    }

    private static void compile(final String packageName, final Path output) throws Exception {
        final var source = SOURCE.formatted(packageName);
        final var unit = parse("Main.zn", source);
        final var compiler = CompilationService.forCompilationUnits(List.of(unit),
                packageName + ".Main", packageName, List.of(), false, List.of(), output);
        final var resolution = compiler.resolveWithDiagnostics();
        assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());
        final var compilation = compiler.compileWithDiagnostics();
        assertTrue(compilation.diagnostics().toString(), compilation.successful());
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
