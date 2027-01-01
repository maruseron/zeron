package com.maruseron.zeron.analize;

import com.maruseron.zeron.CompiledStandardLibraryFixture;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.compile.CompilationService;
import com.maruseron.zeron.domain.ResolutionError;
import com.maruseron.zeron.domain.ZeronLibraryIndex;
import com.maruseron.zeron.domain.ZeronVersions;
import com.maruseron.zeron.scan.Scanner;

import org.junit.Test;

import java.io.IOException;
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

public final class AggregatePatternTest {
    @Test
    public void matchesProductsAndDataClassesWithBracketPatterns() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var programName = "AggregateProductPattern" + suffix;
        final var source = """
                public type Pair<A, B> = (left: A, right: B);
                public data class Point(x: Int, y: Int) {
                    extra: Int = 99;
                }

                fn pairBracket(pair: Pair<Int, String>): Int = match (pair) {
                    case [0, "zero"] -> 0;
                    case [n, _] -> n;
                };

                fn pairCanonical(pair: Pair<Int, String>): Int = match (pair) {
                    case Pair(0, "zero") -> 0;
                    case Pair(n, _) -> n;
                };

                fn aliasBracket(pair: Pair<Int, String>): Int = match (pair) {
                    case [n, _] as whole -> n + whole.left;
                };

                fn pointBracket(point: Point): Int = match (point) {
                    case [x, _] -> x;
                };

                fn pointCanonical(point: Point): Int = match (point) {
                    case Point(x, _) -> x;
                };

                fn nestedBracket(value: Pair<Point, Pair<Int, Int>>): Int = match (value) {
                    case [[x, _], [a, b]] -> x + a + b;
                };

                fn bracketZero(): Int = pairBracket(Pair<Int, String>.new(0, "zero"));
                fn bracketAnswer(): Int = pairBracket(Pair<Int, String>.new(42, "answer"));
                fn canonicalZero(): Int = pairCanonical(Pair<Int, String>.new(0, "zero"));
                fn canonicalAnswer(): Int = pairCanonical(Pair<Int, String>.new(42, "answer"));
                fn aliasValue(): Int = aliasBracket(Pair<Int, String>.new(21, "x"));
                fn pointValue(): Int = pointBracket(Point.new(7, 9));
                fn pointCanonicalValue(): Int = pointCanonical(Point.new(7, 9));
                fn nestedValue(): Int = nestedBracket(Pair<Point, Pair<Int, Int>>.new(
                        Point.new(3, 0), Pair<Int, Int>.new(4, 5)));
                """;
        final var compiler = compileUnit(source, programName);
        compiler.resolve();
        compiler.compile();
        try (final var loader = loader()) {
            final var program = loader.loadClass(programName);
            assertEquals(0, program.getMethod("bracketZero").invoke(null));
            assertEquals(42, program.getMethod("bracketAnswer").invoke(null));
            assertEquals(0, program.getMethod("canonicalZero").invoke(null));
            assertEquals(42, program.getMethod("canonicalAnswer").invoke(null));
            assertEquals(42, program.getMethod("aliasValue").invoke(null));
            assertEquals(7, program.getMethod("pointValue").invoke(null));
            assertEquals(7, program.getMethod("pointCanonicalValue").invoke(null));
            assertEquals(12, program.getMethod("nestedValue").invoke(null));
        }
    }

    @Test
    public void matchesArrayPatternsAtExactLengthsAndNests() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var programName = "AggregateArrayPattern" + suffix;
        final var source = """
                public type Pair<A, B> = (left: A, right: B);

                fn classify(values: Array<Int>): String = match (values) {
                    case [] -> "empty";
                    case [only] -> "one";
                    case [first, second] -> "two";
                    case _ -> "many";
                };

                fn sumExact(values: Array<Int>): Int = match (values) {
                    case [] -> 0;
                    case [a] -> a;
                    case [a, b] -> a + b;
                    case _ -> -1;
                };

                fn classifyOr(values: Array<Int>): Int = match (values) {
                    case [] | [0] -> 0;
                    case [only] | [only, _] -> only;
                    case _ -> -1;
                };

                fn sumPairs(points: Array<Pair<Int, Int>>): Int = match (points) {
                    case [] -> 0;
                    case [[x, y], ...rest] -> x + y + sumPairs(rest);
                    case [...rest] -> 0;
                };

                fn gridSum(rows: Array<Array<Int>>): Int = match (rows) {
                    case [] -> 0;
                    case [[a, b], ...rest] -> a + b + gridSum(rest);
                    case [...rest] -> 0;
                };

                fn arrayAlias(values: Array<Int>): Int = match (values) {
                    case [first, second] as whole -> first + second + whole.length;
                    case [...rest] -> 0;
                };

                fn nullableElement(values: Array<String?>): String = match (values) {
                    case [value] -> value ?? "none";
                    case _ -> "other";
                };

                fn classifyEmpty(): String {
                    let values: Array<Int> = [];
                    return classify(values);
                }
                fn classifyOne(): String {
                    let values: Array<Int> = [7];
                    return classify(values);
                }
                fn classifyTwo(): String {
                    let values: Array<Int> = [7, 8];
                    return classify(values);
                }
                fn classifyThree(): String {
                    let values: Array<Int> = [7, 8, 9];
                    return classify(values);
                }
                fn sumExactValue(): Int = sumExact([1, 2]);
                fn orEmpty(): Int = classifyOr([]);
                fn orZero(): Int = classifyOr([0]);
                fn orOne(): Int = classifyOr([5]);
                fn orTwo(): Int = classifyOr([5, 6]);
                fn orThree(): Int = classifyOr([5, 6, 7]);
                fn sumPairsValue(): Int = sumPairs([[1, 2], [3, 4]]);
                fn gridValue(): Int = gridSum([[1, 2], [3, 4]]);
                fn arrayAliasValue(): Int {
                    let values: Array<Int> = [4, 8];
                    return arrayAlias(values);
                }
                fn nullableValue(): String {
                    let values: Array<String?> = [null];
                    return nullableElement(values);
                }
                """;
        final var compiler = compileUnit(source, programName);
        compiler.resolve();
        compiler.compile();
        try (final var loader = loader()) {
            final var program = loader.loadClass(programName);
            assertEquals("empty", program.getMethod("classifyEmpty").invoke(null));
            assertEquals("one", program.getMethod("classifyOne").invoke(null));
            assertEquals("two", program.getMethod("classifyTwo").invoke(null));
            assertEquals("many", program.getMethod("classifyThree").invoke(null));
            assertEquals(3, program.getMethod("sumExactValue").invoke(null));
            assertEquals(0, program.getMethod("orEmpty").invoke(null));
            assertEquals(0, program.getMethod("orZero").invoke(null));
            assertEquals(5, program.getMethod("orOne").invoke(null));
            assertEquals(5, program.getMethod("orTwo").invoke(null));
            assertEquals(-1, program.getMethod("orThree").invoke(null));
            assertEquals(10, program.getMethod("sumPairsValue").invoke(null));
            assertEquals(10, program.getMethod("gridValue").invoke(null));
            assertEquals(14, program.getMethod("arrayAliasValue").invoke(null));
            assertEquals("none", program.getMethod("nullableValue").invoke(null));
        }
    }

    @Test
    public void bindsRestAsFreshWritableArray() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var programName = "AggregateRestPattern" + suffix;
        final var source = """
                fn sameArray(left: Array<Int>, right: Array<Int>): Boolean = left === right;

                fn restLength(values: Array<Int>): Int = match (values) {
                    case [first, ...rest] -> rest.length;
                    case [...rest] -> rest.length;
                };

                fn restAliases(values: &Array<Int>): Boolean = match (values) {
                    case [...rest] -> sameArray(rest, values);
                };

                fn mutateRest(): Int {
                    let values: &Array<Int> = [1, 2, 3];
                    return match (values) {
                        case [first, ...rest] -> {
                            rest[0] = 99;
                            yield rest[0];
                        };
                        case [...rest] -> 0;
                    };
                }

                fn mutateScrutineeIndependent(): Int {
                    let values: &Array<Int> = [1, 2, 3];
                    return match (values) {
                        case [first, ...rest] -> {
                            rest[0] = 99;
                            yield values[1];
                        };
                        case [...rest] -> 0;
                    };
                }

                fn restLengthEmpty(): Int {
                    let values: Array<Int> = [];
                    return restLength(values);
                }
                fn restLengthOne(): Int {
                    let values: Array<Int> = [7];
                    return restLength(values);
                }
                fn restLengthThree(): Int {
                    let values: Array<Int> = [1, 2, 3];
                    return restLength(values);
                }
                fn aliases(): Boolean {
                    let values: &Array<Int> = [1, 2, 3];
                    return restAliases(values);
                }
                fn aliasesEmpty(): Boolean {
                    let values: &Array<Int> = [];
                    return restAliases(values);
                }
                """;
        final var compiler = compileUnit(source, programName);
        compiler.resolve();
        compiler.compile();
        try (final var loader = loader()) {
            final var program = loader.loadClass(programName);
            assertEquals(0, program.getMethod("restLengthEmpty").invoke(null));
            assertEquals(0, program.getMethod("restLengthOne").invoke(null));
            assertEquals(2, program.getMethod("restLengthThree").invoke(null));
            assertFalse((Boolean) program.getMethod("aliases").invoke(null));
            assertFalse((Boolean) program.getMethod("aliasesEmpty").invoke(null));
            assertEquals(99, program.getMethod("mutateRest").invoke(null));
            assertEquals(2, program.getMethod("mutateScrutineeIndependent").invoke(null));
        }
    }

    @Test
    public void rejectsInvalidAggregatePatternsAndCoverage() {
        assertResolutionError("""
                fn bad(values: Array<Int>): Int = match (values) {
                    case [] -> 0;
                };
                """, "non-exhaustive", "array<t>");
        assertResolutionError("""
                fn bad(values: Array<Int>): Int = match (values) {
                    case [] | [_] -> 0;
                };
                """, "non-exhaustive", "array<t>");
        assertResolutionError("""
                fn bad(values: Array<Int>): Int = match (values) {
                    case [] | [only] -> 0;
                };
                """, "same names");
        assertResolutionError("""
                fn bad(values: Array<Int>): Int = match (values) {
                    case [...rest] -> 0;
                    case [] -> 1;
                };
                """, "total array pattern", "unreachable");
        assertResolutionError("""
                fn bad(values: Array<Int>): Int = match (values) {
                    case [first, ...rest] -> first;
                };
                """, "non-exhaustive", "array<t>");
        assertResolutionError("""
                type Pair = (left: Int, right: Int);
                fn bad(pair: Pair): Int = match (pair) {
                    case [x] -> x;
                };
                """, "expects 2 component patterns");
        assertResolutionError("""
                fn bad(value: Int): Int = match (value) {
                    case [x] -> x;
                };
                """, "bracket pattern requires");
        assertResolutionError("""
                import zeron.collections.ArrayList;
                fn bad(values: ArrayList<Int>): Int = match (values) {
                    case [x] -> x;
                };
                """, "bracket pattern requires");
        assertResolutionError("""
                fn bad(values: ByteArray): Int = match (values) {
                    case [x] -> x;
                };
                """, "bracket pattern requires");
        assertResolutionError("""
                fn bad(values: Array<Int>?): Int = match (values) {
                    case [] -> 0;
                    case _ -> 1;
                };
                """, "nullable");
        assertParseDiagnostic("""
                fn bad(values: Array<Int>): Int = match (values) {
                    case [first, ...rest, last] -> first;
                    case _ -> 0;
                };
                """);
        assertParseDiagnostic("""
                fn bad(values: Array<Int>): Int = match (values) {
                    case [...first, ...second] -> 0;
                    case _ -> 1;
                };
                """);
        assertParseDiagnostic("""
                fn bad(values: Array<Int>): Int = match (values) {
                    case [first,] -> first;
                    case _ -> 0;
                };
                """);
        assertParseDiagnostic("""
                fn bad(values: Array<Int>): Int = match (values) {
                    case [...] -> 0;
                    case _ -> 1;
                };
                """);
    }

    @Test
    public void matchesInsideAndThroughEffectHandlers() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var programName = "AggregateHandlerPattern" + suffix;
        final var source = """
                public effect Failure {}
                public effect Packet {
                    public property values: Array<Int>;
                }

                fn numbers(): Array<Int> = [4, 5];
                fn single(): Array<Int> = [9];

                fn runHandlerMatch(): Int = handle (perform Failure.new()) with handler {
                    case Failure -> match (numbers()) {
                        case [a, b] -> a + b;
                        case [...rest] -> 0;
                    };
                };

                fn runHandlerPayload(): Int = handle (perform Packet.new(numbers())) with handler {
                    case Packet.values([a, b]) -> a + b;
                    case Packet.values([...rest]) -> 0;
                };

                fn runHandlerPayloadFallback(): Int = handle (perform Packet.new(single())) with handler {
                    case Packet.values([a, b]) -> a + b;
                    case Packet.values([...rest]) -> 0;
                };

                fn payloadLength(): Int = handle (perform Packet.new(numbers())) with handler {
                    case Packet.values(values) -> values.length;
                    case Packet.values(_) -> -1;
                };
                """;
        final var compiler = compileUnit(source, programName);
        compiler.resolve();
        compiler.compile();
        try (final var loader = loader()) {
            final var program = loader.loadClass(programName);
            assertEquals(9, program.getMethod("runHandlerMatch").invoke(null));
            assertEquals(2, program.getMethod("payloadLength").invoke(null));
            assertEquals(9, program.getMethod("runHandlerPayload").invoke(null));
            assertEquals(0, program.getMethod("runHandlerPayloadFallback").invoke(null));
        }
    }

    @Test
    public void matchesLibraryProductThroughSeparateCompilation() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "aggpatlib" + suffix;
        final var clientPackage = "aggpatclient" + suffix;
        final var libraryOutput = Files.createTempDirectory(Path.of("target"), "aggregate-pattern-library-");
        final var clientOutput = Files.createTempDirectory(Path.of("target"), "aggregate-pattern-client-");
        try {
            final var librarySource = """
                    package %s;
                    public type Pair<A, B> = (left: A, right: B);
                    public data class Point(x: Int, y: Int) {}
                    """.formatted(libraryPackage);
            final var libraryCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(parseUnit("library/Library.zn", librarySource)),
                    libraryPackage + ".Library",
                    libraryPackage,
                    List.of(),
                    true,
                    List.of(),
                    libraryOutput);
            libraryCompiler.resolve();
            libraryCompiler.compile();
            final var index = ZeronLibraryIndex.readFrom(libraryOutput.resolve(ZeronVersions.API_INDEX_RELATIVE_PATH));
            final var clientSource = """
                    package %s;
                    import %s.Pair;
                    import %s.Point;
                    public fn makePair(): Pair<Int, Int> = [1, 2];
                    public fn sumPair(pair: Pair<Int, Int>): Int = match (pair) {
                        case [a, b] -> a + b;
                    };
                    public fn pointX(point: Point): Int = match (point) {
                        case [x, _] -> x;
                    };
                    public fn run(): Int = sumPair(makePair()) + pointX([7, 9]);
                    """.formatted(clientPackage, libraryPackage, libraryPackage);
            final var clientCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(parseUnit("client/Main.zn", clientSource)),
                    clientPackage + ".Main",
                    clientPackage,
                    List.of(index),
                    true,
                    List.of(),
                    clientOutput);
            clientCompiler.resolve();
            clientCompiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {
                        clientOutput.toUri().toURL(), libraryOutput.toUri().toURL()
                    },
                    getClass().getClassLoader())) {
                assertEquals(
                        10,
                        loader.loadClass(clientPackage + ".Main")
                                .getMethod("run")
                                .invoke(null));
            }
        } finally {
            deleteTree(clientOutput);
            deleteTree(libraryOutput);
        }
    }

    private static void assertResolutionError(final String source, final String... fragments) {
        final var error = assertThrows(
                ResolutionError.class,
                () -> compileUnit(source, "AggregatePatternInvalid").resolve());
        final var message = error.getMessage().toLowerCase();
        for (final var fragment : fragments) {
            assertTrue(
                    "Expected '" + fragment + "' in: " + error.getMessage(), message.contains(fragment.toLowerCase()));
        }
    }

    private static void assertParseDiagnostic(final String source) {
        final var result = Parser.of(
                        Scanner.from(source, "AggregatePatternTest.zn").scanTokens())
                .parseCompilationUnitWithDiagnostics("AggregatePatternTest.zn");
        assertFalse(result.diagnostics().isEmpty());
    }

    private static CompilationService compileUnit(final String source, final String programName) {
        return CompiledStandardLibraryFixture.forCompilationUnits(
                List.of(parseUnit(source)), programName, "", List.of(), true, List.of());
    }

    private static CompilationUnit parseUnit(final String source) {
        return parseUnit("AggregatePatternTest.zn", source);
    }

    private static CompilationUnit parseUnit(final String sourcePath, final String source) {
        return Parser.of(Scanner.from(source, sourcePath).scanTokens()).parseCompilationUnit(sourcePath);
    }

    private static URLClassLoader loader() throws Exception {
        return CompiledStandardLibraryFixture.urlClassLoader(
                new java.net.URL[] {Path.of("dist").toUri().toURL()}, AggregatePatternTest.class.getClassLoader());
    }

    private static void deleteTree(final Path root) throws IOException {
        if (!Files.exists(root)) return;
        try (final var paths = Files.walk(root)) {
            for (final var path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }
}
