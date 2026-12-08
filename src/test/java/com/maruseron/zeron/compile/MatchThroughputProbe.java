package com.maruseron.zeron.compile;

import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;

/// Runs one compiled match fixture in its own JVM, so the JIT profile, bootstrap linkage, and hidden
/// classes belong to that mode only. The parent test parses the single `RESULT` line.
///
/// Arguments: output directory, main class name, distinct class count, sample array length, repeats.
public final class MatchThroughputProbe {
    public static void main(final String[] args) throws Exception {
        final var output = Path.of(args[0]);
        final var mainClassName = args[1];
        final var classes = Integer.parseInt(args[2]);
        final var arrayLength = Integer.parseInt(args[3]);
        final var repeats = Integer.parseInt(args[4]);

        try (final var loader = new URLClassLoader(new URL[]{output.toUri().toURL()},
                ClassLoader.getPlatformClassLoader())) {
            final var main = loader.loadClass(mainClassName);
            final var shape = loader.loadClass(
                    mainClassName.substring(0, mainClassName.lastIndexOf('.')) + ".Shape");
            final Method make = main.getMethod("make", int.class);
            final Method classify = main.getMethod("classify", shape);
            final Method bench = main.getMethod("bench", Object[].class);

            final var samples = new Object[classes];
            for (var index = 0; index < classes; index++) samples[index] = make.invoke(null, index);
            // A pseudo-random order keeps the selector data-dependent, so the JIT cannot unroll the
            // loop into one hoisted match or constant-fold the accumulated result.
            final var values = new Object[arrayLength];
            var state = 0x9e3779b97f4a7c15L;
            for (var index = 0; index < arrayLength; index++) {
                state ^= state << 13;
                state ^= state >>> 7;
                state ^= state << 17;
                values[index] = samples[(int) Math.floorMod(state, classes)];
            }

            final var firstStart = System.nanoTime();
            final var firstResult = (Integer) classify.invoke(null, samples[0]);
            final var firstCallNs = System.nanoTime() - firstStart;

            for (var warmup = 0; warmup < 10; warmup++) bench.invoke(null, new Object[]{values});

            var best = Long.MAX_VALUE;
            var sink = firstResult;
            for (var repeat = 0; repeat < repeats; repeat++) {
                final var start = System.nanoTime();
                sink += (Integer) bench.invoke(null, new Object[]{values});
                best = Math.min(best, System.nanoTime() - start);
            }

            System.out.println("RESULT firstCallNs=" + firstCallNs
                    + " totalNs=" + best
                    + " arrayLength=" + arrayLength
                    + " nsPerOp=" + ((double) best / arrayLength)
                    + " sink=" + sink);
        }
    }
}
