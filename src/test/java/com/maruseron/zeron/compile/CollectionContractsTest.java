package com.maruseron.zeron.compile;

import com.maruseron.zeron.CompiledStandardLibraryFixture;

import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.scan.Scanner;
import org.junit.Test;

import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.assertEquals;

public final class CollectionContractsTest {
    private static final String SOURCE = """
            package app;

            import zeron.collections.*;
            import zeron.lang.Option;

            fn total(values: List<Int>): Int {
                let mut sum = 0;
                for (let value in values) sum = sum + value;
                return sum;
            }

            fn sizeOf(values: Sized<Int>): Int = values.size;

            fn lookup(values: Map<String, Int>, key: String): Int {
                return match (values.get(key)) {
                    case Option.Some(found) -> found;
                    case Option.None() -> 0;
                };
            }

            fn result(): Int {
                let list = ArrayList<Int>.of(1, 2, 3);
                let set = HashSet<Int>.of(2, 3);
                let mut map = HashMap<String, Int>.empty();
                map.put("a", 7);
                let mut editable = ArrayList<Int>.of(1, 3);
                let mut score = total(list) + lookup(map, "a");
                if (set.contains(2)) score = score + 10;
                if (editable.insert(1, 2)) score = score + 100;
                if (editable.insert(99, 4)) score = score + 1000;
                return score + sizeOf(editable);
            }
            """;

    @Test
    public void contractsAcceptTheConcreteImplementations() throws Exception {
        final var output = Files.createTempDirectory("zeron-collection-contracts-");
        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(parse(SOURCE)), "app.Main", "app", List.of(), true, List.of(), output);
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[]{output.toUri().toURL()}, getClass().getClassLoader())) {
                assertEquals(126,
                        loader.loadClass("app.Main").getMethod("result").invoke(null));
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void namedConstructorInfersClassArgumentsFromPairArguments() throws Exception {
        final var output = Files.createTempDirectory("zeron-collection-pairs-");
        try {
            final var source = """
                    package app;

                    import zeron.collections.HashMap;
                    import zeron.lang.Pair;

                    fn lookup(): Int = HashMap.of(Pair.new("a", 7), Pair.new("b", 8))["b"];
                    fn count(): Int = HashMap.of(Pair.new(1, "one")).size;
                    """;
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(parse(source)), "app.Pairs", "app", List.of(), true, List.of(), output);
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[]{output.toUri().toURL()}, getClass().getClassLoader())) {
                final var generated = loader.loadClass("app.Pairs");
                assertEquals(8, generated.getMethod("lookup").invoke(null));
                assertEquals(1, generated.getMethod("count").invoke(null));
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void namedConstructorRejectsArgumentsTheExpectedTypeRulesOut() throws Exception {
        final var output = Files.createTempDirectory("zeron-collection-pair-mismatch-");
        try {
            final var source = """
                    package app;

                    import zeron.collections.HashMap;
                    import zeron.lang.Pair;

                    fn explicit(): Int = HashMap<Int, String>.of(Pair.new("k", 7)).size;

                    fn bound(): Unit {
                        let map: HashMap<Int, String> = HashMap.of(Pair.new("k", 7));
                    }
                    """;
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(parse(source)), "app.Mismatch", "app", List.of(), false, List.of(), output);
            final var errors = compiler.resolveWithDiagnostics().errors();
            assertEquals(errors.toString(), 2, errors.size());
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void stringsOrderByCodeUnit() throws Exception {
        final var output = Files.createTempDirectory("zeron-string-ordering-");
        try {
            final var source = """
                    package app;

                    import zeron.collections.SortedMap;
                    import zeron.lang.Ordering;

                    fn paired(): Boolean = "apple" < "banana";
                    fn equalValue(): Boolean {
                        if ("same".compareTo("same") matches Ordering.Equal()) return true;
                        return false;
                    }

                    fn keys(): String {
                        let mut map = SortedMap<String, Int>.empty();
                        map.put("b", 2);
                        map.put("a", 1);
                        map.put("c", 3);
                        let mut text = "";
                        for (let entry in map) text = text + entry.fst;
                        return text;
                    }
                    """;
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(parse(source)), "app.Ordered", "app", List.of(), true, List.of(), output);
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[]{output.toUri().toURL()}, getClass().getClassLoader())) {
                final var generated = loader.loadClass("app.Ordered");
                assertEquals(true, generated.getMethod("paired").invoke(null));
                assertEquals(true, generated.getMethod("equalValue").invoke(null));
                assertEquals("abc", generated.getMethod("keys").invoke(null));
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void primitiveTypesOrderNaturally() throws Exception {
        final var output = Files.createTempDirectory("zeron-primitive-ordering-");
        try {
            final var source = """
                    package app;

                    import zeron.collections.SortedSet;
                    import zeron.lang.Option;
                    import zeron.lang.Ordering;

                    fn floats(): Boolean {
                        if (1.5.compareTo(2.5) matches Ordering.Less()) return true;
                        return false;
                    }

                    fn nanIsEqualToItself(): Boolean {
                        let nan = 0.0 / 0.0;
                        if (nan.compareTo(nan) matches Ordering.Equal()) return true;
                        return false;
                    }

                    fn chars(): Boolean = 'a' < 'b';
                    fn booleans(): Boolean = false < true;

                    fn smallestFloat(): Float {
                        let mut set = SortedSet<Float>.empty();
                        set.add(2.5);
                        set.add(1.5);
                        return match (set.first()) {
                            case Option.Some(value) -> value;
                            case Option.None() -> 0.0;
                        };
                    }
                    """;
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(parse(source)), "app.OrderedPrimitives", "app", List.of(), true, List.of(), output);
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[]{output.toUri().toURL()}, getClass().getClassLoader())) {
                final var generated = loader.loadClass("app.OrderedPrimitives");
                assertEquals(true, generated.getMethod("floats").invoke(null));
                assertEquals(true, generated.getMethod("nanIsEqualToItself").invoke(null));
                assertEquals(true, generated.getMethod("chars").invoke(null));
                assertEquals(true, generated.getMethod("booleans").invoke(null));
                assertEquals(1.5, (Double) generated.getMethod("smallestFloat").invoke(null), 0.0);
            }
        } finally {
            deleteTree(output);
        }
    }

    private static CompilationUnit parse(final String source) {
        final var result = Parser.of(Scanner.from(source, "Main.zn").scanTokens())
                .parseCompilationUnitWithDiagnostics("Main.zn");
        if (!result.diagnostics().isEmpty()) {
            throw new AssertionError(result.diagnostics().toString());
        }
        return result.compilationUnit();
    }

    private static void deleteTree(final Path path) throws Exception {
        if (!Files.exists(path)) return;
        try (final var paths = Files.walk(path)) {
            for (final var entry : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(entry);
            }
        }
    }
}
