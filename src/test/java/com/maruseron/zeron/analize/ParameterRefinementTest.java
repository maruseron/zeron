package com.maruseron.zeron.analize;

import com.maruseron.zeron.CompiledStandardLibraryFixture;

import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.compile.CompilationService;
import com.maruseron.zeron.scan.Scanner;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class ParameterRefinementTest {
    @Test
    public void provesCallsKeepsEntryFactsAndChecksPublicEntriesAtRuntime() throws Exception {
        final var programName = "RefinementRuntime"
                + UUID.randomUUID().toString().replace("-", "");
        final var unit = parse("""
                predicate fn isPositive(value: Int) = value > 0;
                public newtype Positive = Int where value > 0;

                public fn requirePositive(value: Int where isPositive(value)): Int {
                    println("BODY");
                    return value;
                }

                public fn ranged(low: Int, high: Int where low <= high): Int = high - low;
                public fn ordered(a: Int where a > 0, b: Int where b > a): Int = b;

                fn stable(value: Int where isPositive(value), values: Array<Int>): Int {
                    let mut local = [1];
                    local[0] = -4;
                    let mut other = 0;
                    other = 7;
                    let positive = Positive.new(value);
                    return requirePositive(value) + other;
                }

                fn at(values: Array<Int>, index: Int where 0 <= index and index < values.length): Int =
                    values[index];

                fn looped(values: Array<Int>): Int {
                    let mut total = 0;
                    for (let i in 0..<values.length) {
                        total += at(values, i);
                    }
                    return total;
                }

                fn guarded(value: Int): Int {
                    if (0 < value) {
                        return requirePositive(value);
                    }
                    return 0;
                }
                """);
        final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                List.of(unit), programName, "", List.of(), true, List.of(), Path.of("dist"));
        final var resolution = compiler.resolveWithDiagnostics();
        assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());
        try {
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[]{Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                final var generated = loader.loadClass(programName);
                assertEquals(10, generated.getMethod("stable", int.class, Object[].class)
                        .invoke(null, 3, new Object[]{1, 2}));
                assertEquals(6, generated.getMethod("looped", Object[].class)
                        .invoke(null, (Object) new Object[]{1, 2, 3}));
                assertEquals(3, generated.getMethod("guarded", int.class).invoke(null, 3));

                final var entry = generated.getMethod("requirePositive", int.class);
                assertEquals(int.class, entry.getReturnType());
                final var output = new ByteArrayOutputStream();
                final var previous = System.out;
                System.setOut(new PrintStream(output));
                try {
                    final var rejected = assertThrows(InvocationTargetException.class,
                            () -> entry.invoke(null, 0));
                    final var cause = rejected.getCause();
                    assertEquals("zeron.runtime.ValidationException",
                            cause.getClass().getName());
                    assertTrue(cause.getMessage(), cause.getMessage().contains("requirePositive"));
                    assertTrue(cause.getMessage(), cause.getMessage().contains("'value'"));
                    assertFalse(cause.getMessage(), cause.getMessage().contains("'0'"));
                    assertEquals("", output.toString());

                    assertEquals(4, entry.invoke(null, 4));
                    assertTrue(output.toString(), output.toString().contains("BODY"));

                    final var rangeFailure = assertThrows(InvocationTargetException.class,
                            () -> generated.getMethod("ranged", int.class, int.class)
                                    .invoke(null, 5, 2));
                    assertTrue(rangeFailure.getCause().getMessage(),
                            rangeFailure.getCause().getMessage().contains("'high'"));

                    final var orderFailure = assertThrows(InvocationTargetException.class,
                            () -> generated.getMethod("ordered", int.class, int.class)
                                    .invoke(null, 0, 0));
                    assertTrue(orderFailure.getCause().getMessage(),
                            orderFailure.getCause().getMessage().contains("'a'"));
                } finally {
                    System.setOut(previous);
                }
            }
        } finally {
            deleteTree(Path.of("dist"));
        }
    }

    @Test
    public void reportsFalseUnprovenInvalidObservationAndValueUseDiagnostics() {
        assertCode("ZR2054", """
                fn requirePositive(value: Int where value > 0): Int = value;
                fn caller(amount: Int): Int = requirePositive(amount);
                """);
        assertCode("ZR2055", """
                fn requirePositive(value: Int where value > 0): Int = value;
                fn caller(): Int = requirePositive(-1);
                """);
        assertCode("ZR2056", """
                fn bad(values: Array<Int>, index: Int where values[index] > 0): Int = index;
                """);
        assertCode("ZR2057", """
                fn bad(value: Int where this != 0): Int = value;
                """);
        assertCode("ZR2058", """
                fn requirePositive(value: Int where value > 0): Int = value;
                fn bad(): Int {
                    let operation: (Int) -> Int = requirePositive;
                    return operation(1);
                }
                """);
        assertCode("ZR2058", """
                class Box {
                    public constructor new;
                    public read(value: Int where value > 0): Int = value;
                }
                fn bad(): Unit {
                    let operation: (Box, Int) -> Int = Box::read;
                }
                """);
        assertCode("ZR2059", """
                public newtype Positive = Int where value > 0;
                fn bad(value: Positive where value > 0): Int = 1;
                """);
        assertCode("ZR2060", """
                fn bad(value: Int where value < later, later: Int): Int = value;
                """);

        final var suggestion = new ResolutionService().resolveWithDiagnostics(parse("""
                fn requirePositive(value: Int where value > 0): Int = value;
                fn caller(amount: Int): Int = requirePositive(amount);
                """).declarations());
        final var diagnostic = suggestion.errors().getFirst();
        assertEquals("ZR2054", diagnostic.code().toString());
        assertTrue(diagnostic.message(), diagnostic.message().contains("0 < amount"));
        assertTrue(diagnostic.suggestions().toString(), diagnostic.suggestions().stream()
                .anyMatch(candidate -> candidate.title().contains("Guard call")
                        && candidate.edits().stream().anyMatch(edit ->
                                edit.replacement().startsWith("if (0 < amount)"))));
    }

    private static void assertCode(final String code, final String source) {
        final var result = new ResolutionService().resolveWithDiagnostics(
                parse(source).declarations());
        assertTrue(source + " -> " + result.errors(), result.errors().stream()
                .anyMatch(error -> error.code().toString().equals(code)));
    }

    private static CompilationUnit parse(final String source) {
        return Parser.of(Scanner.from(source, "parameter-refinement.zn").scanTokens())
                .parseCompilationUnit("parameter-refinement.zn");
    }

    private static void deleteTree(final Path root) throws Exception {
        if (!Files.exists(root)) return;
        try (final var paths = Files.walk(root)) {
            for (final var path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }
}
