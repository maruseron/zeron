package com.maruseron.zeron.compile;

import com.maruseron.zeron.CompiledStandardLibraryFixture;

import com.maruseron.zeron.StandardLibrary;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.scan.Scanner;
import org.junit.Test;

import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class CollectionIndexingTest {
    private static final String HEADER = "package app;\n\n";

    @Test
    public void arrayListSupportsCheckedReadsAndWrites() throws Exception {
        final var main = compileAndLoad(HEADER + """
                import zeron.collections.ArrayList;

                fn read(): Int {
                    let list = ArrayList.of(10, 20, 30);
                    return list[1];
                }

                fn write(): Int {
                    let list = ArrayList.of(10, 20, 30);
                    list[1] = 99;
                    return list[2];
                }
                """, "app.ListIndexing");
        assertEquals(20, main.getMethod("read").invoke(null));
        assertEquals(30, main.getMethod("write").invoke(null));
    }

    @Test
    public void arrayListReadOutOfRangeRaisesTheStandardFailure() throws Exception {
        final var main = compileAndLoad(HEADER + """
                import zeron.collections.ArrayList;

                fn read(): Int {
                    let list = ArrayList.of(10, 20, 30);
                    return list[3];
                }
                """, "app.ListBounds");
        final var thrown = assertThrows(InvocationTargetException.class,
                () -> main.getMethod("read").invoke(null));
        assertTrue(thrown.getCause() instanceof IndexOutOfBoundsException);
    }

    @Test
    public void hashMapSupportsCheckedReadsAndWrites() throws Exception {
        final var main = compileAndLoad(HEADER + """
                import zeron.collections.HashMap;
                import zeron.lang.Pair;

                fn read(): Int {
                    let map = HashMap.of(Pair.new("k", 7), Pair.new("other", 8));
                    return map["k"];
                }

                fn write(): Int {
                    let mut map = HashMap.of(Pair.new("k", 7));
                    map["k"] = 9;
                    return map["k"];
                }
                """, "app.MapIndexing");
        assertEquals(7, main.getMethod("read").invoke(null));
        assertEquals(9, main.getMethod("write").invoke(null));
    }

    @Test
    public void hashMapReadOfAMissingKeyRaisesTheStandardFailure() throws Exception {
        final var main = compileAndLoad(HEADER + """
                import zeron.collections.HashMap;

                fn read(): Int {
                    let mut map: &HashMap<String, Int> = HashMap<String, Int>.empty();
                    map.put("k", 7);
                    return map["absent"];
                }
                """, "app.MapBounds");
        final var thrown = assertThrows(InvocationTargetException.class,
                () -> main.getMethod("read").invoke(null));
        assertTrue(thrown.getCause() instanceof IndexOutOfBoundsException);
    }

    @Test
    public void otherBundledMapsSupportCheckedIndexing() throws Exception {
        final var main = compileAndLoad(HEADER + """
                import zeron.collections.IdentityHashMap;
                import zeron.collections.SortedMap;

                fn readSorted(): String {
                    let mut map = SortedMap<Int, String>.empty();
                    map.put(1, "a");
                    map.put(2, "b");
                    return map[2];
                }

                fn writeSorted(): String {
                    let mut map = SortedMap<Int, String>.empty();
                    map.put(1, "a");
                    map[1] = "z";
                    return map[1];
                }

                fn readIdentity(): Int {
                    let mut map = IdentityHashMap<String, Int>.empty();
                    let key = "k";
                    map.put(key, 3);
                    return map[key];
                }

                fn writeIdentity(): Int {
                    let mut map = IdentityHashMap<String, Int>.empty();
                    let key = "k";
                    map[key] = 4;
                    return map[key];
                }
                """, "app.OtherMaps");
        assertEquals("b", main.getMethod("readSorted").invoke(null));
        assertEquals("z", main.getMethod("writeSorted").invoke(null));
        assertEquals(3, main.getMethod("readIdentity").invoke(null));
        assertEquals(4, main.getMethod("writeIdentity").invoke(null));
    }

    @Test
    public void writesRequireAMutableCollectionReceiver() {
        // Indexed assignment mutates the collection, so a read-only receiver must be rejected even
        // though the class names the MutableIndex capability.
        final var errors = resolutionErrors(HEADER + """
                import zeron.collections.ArrayList;
                import zeron.collections.HashMap;

                fn writeList(list: ArrayList<Int>): Unit {
                    list[0] = 1;
                }

                fn writeMap(map: HashMap<String, Int>): Unit {
                    map["k"] = 1;
                }
                """);
        assertTrue(errors.toString(), errors.size() == 2);
        assertTrue(errors.toString(), errors.getFirst().message().contains("mutable"));
    }

    @Test
    public void readsAcceptAReadOnlyCollectionReceiver() {
        final var errors = resolutionErrors(HEADER + """
                import zeron.collections.ArrayList;
                import zeron.collections.HashMap;

                fn readList(list: ArrayList<Int>): Int = list[0];
                fn readMap(map: HashMap<String, Int>): Int = map["k"];
                """);
        assertTrue(errors.toString(), errors.isEmpty());
    }

    private static java.util.List<com.maruseron.zeron.diagnostic.Diagnostic> resolutionErrors(
            final String source) {
        final var parsed = Parser.of(Scanner.from(source, "Main.zn").scanTokens())
                .parseCompilationUnitWithDiagnostics("Main.zn");
        if (!parsed.diagnostics().isEmpty()) throw new AssertionError(parsed.diagnostics().toString());
        final var unit = (CompilationUnit) parsed.compilationUnit();
        final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                List.of(unit), "app.Main", "app", List.of(), true);
        return compiler.resolveWithDiagnostics().errors();
    }

    private static Class<?> compileAndLoad(final String source, final String className) throws Exception {
        final var parsed = Parser.of(Scanner.from(source, "Main.zn").scanTokens())
                .parseCompilationUnitWithDiagnostics("Main.zn");
        if (!parsed.diagnostics().isEmpty()) throw new AssertionError(parsed.diagnostics().toString());
        final var unit = (CompilationUnit) parsed.compilationUnit();
        final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                List.of(unit), className, "app", List.of(), true);
        final var resolution = compiler.resolveWithDiagnostics();
        assertTrue("resolution: " + resolution.errors(), resolution.errors().isEmpty());
        final var compilation = compiler.compileWithDiagnostics();
        assertTrue("compile: " + compilation.errors(), compilation.successful());
        final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                new java.net.URL[]{Path.of("dist").toUri().toURL()},
                CollectionIndexingTest.class.getClassLoader());
        return loader.loadClass(className);
    }
}
