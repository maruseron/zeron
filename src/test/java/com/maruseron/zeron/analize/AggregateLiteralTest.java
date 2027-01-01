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
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class AggregateLiteralTest {
    @Test
    public void constructsProductsDataClassesAndCollectionsFromContext() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var programName = "AggregateProgram" + suffix;
        final var source = """
import zeron.collections.ArrayList;
                import zeron.collections.List;
                import zeron.collections.Set;
                import zeron.collections.Stream;

                public type Pair<A, B> = (left: A, right: B);

                public data class Point(x: Int, y: Int) {}

                public class Bag {
                    values: &ArrayList<Int>;
                    private constructor new;
                    public constructor of(values: Int...) = Bag.new(ArrayList<Int>.of(...values));
                    public amount(): Int = this.values.size;
                }

                public fn product(): Pair<Int, String> = [42, "answer"];

                public fn productLiteral(): Int = product().left;

                public fn dataLiteral(): Int {
                    let point: Point = [7, 9];
                    return point.x;
                }

                fn nested(pair: Pair<Pair<Int, Int>, Pair<Int, Int>>): Int = pair.left.right;

                public fn nestedLiteral(): Int = nested([[1, 2], [3, 4]]);

                public fn arrayListLiteral(): Int {
                    let values: ArrayList<Int> = [1, 2, 3];
                    return values.size;
                }

                public fn listContractLiteral(): Int {
                    let values: List<Int> = [1, 2, 3];
                    return values.size;
                }

                public fn emptyArrayListLiteral(): Int {
                    let values: ArrayList<Int> = [];
                    return values.size;
                }

                public fn emptyListLiteral(): Int {
                    let values: List<Int> = [];
                    return values.size;
                }

                public fn setContractLiteral(): Int {
                    let values: Set<Int> = [1, 2, 2, 3];
                    let mut total = 0;
                    for (let value in values) total += 1;
                    return total;
                }

                public fn streamLiteral(): Stream<Int> = [4, 5];

                public fn bagLiteral(): Int {
                    let bag: Bag = [1, 2, 3, 4];
                    return bag.amount();
                }
                """;
        final var compiler = compileUnit(source, programName);
        compiler.resolve();
        compiler.compile();
        try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                new java.net.URL[] {Path.of("dist").toUri().toURL()}, getClass().getClassLoader())) {
            final var program = loader.loadClass(programName);
            assertEquals(42, program.getMethod("productLiteral").invoke(null));
            assertEquals(7, program.getMethod("dataLiteral").invoke(null));
            assertEquals(2, program.getMethod("nestedLiteral").invoke(null));
            assertEquals(3, program.getMethod("arrayListLiteral").invoke(null));
            assertEquals(3, program.getMethod("listContractLiteral").invoke(null));
            assertEquals(0, program.getMethod("emptyArrayListLiteral").invoke(null));
            assertEquals(0, program.getMethod("emptyListLiteral").invoke(null));
            assertEquals(3, program.getMethod("setContractLiteral").invoke(null));
            assertEquals(4, program.getMethod("bagLiteral").invoke(null));
            assertTrue(program.getMethod("streamLiteral").invoke(null) != null);
        }
    }

    @Test
    public void rejectsIneligibleAndMismatchedTargetsWithDedicatedDiagnostic() {
        assertDiagnostic("fn invalid(): Int = [1, 2];");
        assertDiagnostic("""
public type Pair<A, B> = (left: A, right: B);
                fn invalid(): Pair<Int, Int> = [1];
                """);
        assertDiagnostic("""
public data class Empty() {}
                fn invalid(): Empty = [];
                """);
        assertDiagnostic("""
import zeron.collections.HashMap;
                fn invalid(): HashMap<Int, Int> = [[1, 2]];
                """);
        assertDiagnostic("""
import zeron.collections.Map;
                fn invalid(): Map<Int, Int> = [[1, 2]];
                """);
        assertDiagnostic("""
                public class Fixed {
                    private constructor new;
                    public constructor of(a: Int) = Fixed.new();
                }
                fn invalid(): Fixed = [1, 2];
                """);
        assertDiagnostic("""
public class Hidden {
                    private constructor new;
                    private constructor of(values: Int...) = Hidden.new();
                }
                fn invalid(): Hidden = [1, 2];
                """);
        assertThrows(
                ResolutionError.class,
                () -> compileUnit("""
                import zeron.collections.HashSet;
                public class Box {
                    public constructor new;
                }
                fn invalid(): HashSet<Box> = [Box.new()];
                """, "AggregateInvalidBounds").resolve());
        assertDiagnostic("""
public type Pair<A, B> = (left: A, right: B);
                fn invalid(): Pair<Int, Int>? = [1, 2];
                """);
    }

    @Test
    public void resolvesLibraryVariadicFactoryThroughApiIndex() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "aggllib" + suffix;
        final var clientPackage = "aggclient" + suffix;
        final var libraryOutput = Files.createTempDirectory(Path.of("target"), "aggregate-library-");
        final var clientOutput = Files.createTempDirectory(Path.of("target"), "aggregate-client-");
        try {
            final var librarySource = """
                    package %s;
                    public class Shelf {
                        values: Array<Int>;
                        private constructor new;
                        public constructor of(values: Int...) = Shelf.new(values);
                        public amount(): Int = this.values.length;
                    }
                    """.formatted(libraryPackage);
            final var libraryCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(parseUnit("library/Shelf.zn", librarySource)),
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
                    import %s.Shelf;
                    public fn make(): Shelf = [1, 2, 3];
                    public fn run(): Int = make().amount();
                    """.formatted(clientPackage, libraryPackage);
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
                        3,
                        loader.loadClass(clientPackage + ".Main")
                                .getMethod("run")
                                .invoke(null));
            }
        } finally {
            deleteTree(clientOutput);
            deleteTree(libraryOutput);
        }
    }

    @Test
    public void keepsArraysAndUncontextualizedInferenceUnchanged() {
        compileUnit("""
                import zeron.collections.List;
                public fn explicit(): Array<Int> = [1, 2, 3];
                public fn inferred(): Int = [1, 2, 3][0];
                public fn empty(): Array<Int> = [];
                public fn genericIdentity<T>(value: T): T = value;
                public fn genericArray(): Int = genericIdentity([1, 2, 3])[0];
                public fn inferredFromTypeParameter(value: List<Int>): Int =
                    genericIdentity([4, 5])[0] + value.size;
                """, "AggregateLegacyProgram").resolve();
        assertThrows(
                ResolutionError.class,
                () -> compileUnit("""
                fn invalid(): Array<Int> = ["text"];
                """, "AggregateInvalidArray").resolve());
    }

    private static void assertDiagnostic(final String source) {
        final var error = assertThrows(
                ResolutionError.class,
                () -> compileUnit(source, "AggregateInvalid").resolve());
        assertTrue(error.getMessage(), error.getMessage().toLowerCase().contains("aggregate literal"));
    }

    private static CompilationService compileUnit(final String source, final String programName) {
        return CompiledStandardLibraryFixture.forCompilationUnits(
                List.of(parseUnit(source)), programName, "", List.of(), true, List.of());
    }

    private static CompilationUnit parseUnit(final String source) {
        return parseUnit("AggregateLiteralTest.zn", source);
    }

    private static CompilationUnit parseUnit(final String sourcePath, final String source) {
        return Parser.of(Scanner.from(source, sourcePath).scanTokens()).parseCompilationUnit(sourcePath);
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
