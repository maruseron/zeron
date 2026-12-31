package com.maruseron.zeron.compile;

import com.maruseron.zeron.CompiledStandardLibraryFixture;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.domain.ResolutionError;
import com.maruseron.zeron.domain.ZeronLibraryIndex;
import com.maruseron.zeron.scan.Scanner;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class EvidenceIndexedCollectionAdoptionTest {
    @Test
    public void customHashWitnessDrivesMapSetViewsAndMerging() throws Exception {
        final var packageName = "indexedcollections.hash" + suffix();
        final var unit = parse("Main.zn", """
                package %s;
                import zeron.collections.HashMap;
                import zeron.collections.HashSet;
                import zeron.lang.Eq;
                import zeron.lang.Hashable;
                public class Key {
                    public property value: String;
                    public constructor new;
                }
                witness FoldEq: Eq<Key> for Key {
                    fn eq(other: Key): Boolean =
                        this.value.toLowerCase() == other.value.toLowerCase();
                }
                witness FoldHash: Hashable<Key> for Key {
                    fn hash(): Long = 0L;
                }
                public fn run(): Int {
                    let mut map = HashMap<Key with FoldHash, Int>.empty();
                    map.put(Key.new("Ada"), 7);
                    map.put(Key.new("ADA"), 8);
                    let mut other = HashMap<Key with FoldHash, Int>.empty();
                    other.put(Key.new("ada"), 9);
                    other.put(Key.new("Bob"), 5);
                    map.putAll(other);
                    let copied = map.merge(other);
                    let keys = map.keySet();
                    let backing = HashMap<Key with FoldHash, Unit>.empty();
                    backing.put(Key.new("Ada"), ());
                    let wrapped = HashSet<Key with FoldHash>.fromMap(backing);
                    let view = map.view();
                    let found = match (map.get(Key.new("aDa"))) {
                        case Some(value) -> value;
                        case None() -> 0;
                    };
                    let mut score = found + map.size * 10 + copied.size * 100;
                    if (keys.contains(Key.new("ADA"))) score = score + 1000;
                    if (view.containsKey(Key.new("BOB"))) score = score + 2000;
                    if (wrapped.contains(Key.new("ADA"))) score = score + 4000;
                    return score;
                }
                """.formatted(packageName));
        assertEquals(7229, runStatic(unit, packageName, "Main", "run"));
    }

    @Test
    public void customOrderingWitnessDrivesSortedMapSetViewsAndCombining() throws Exception {
        final var packageName = "indexedcollections.sorted" + suffix();
        final var unit = parse("Main.zn", """
                package %s;
                import zeron.collections.SortedMap;
                import zeron.collections.SortedSet;
                import zeron.lang.Comparable;
                import zeron.lang.Ordering;
                public class Key {
                    public property value: Int;
                    public constructor new;
                }
                witness Desc: Comparable<Key> for Key {
                    fn compareTo(other: Key): Ordering {
                        if (this.value > other.value) return Ordering.Less();
                        if (this.value < other.value) return Ordering.Greater();
                        return Ordering.Equal();
                    }
                }
                public fn run(): Int {
                    let mut map = SortedMap<Key with Desc, String>.empty();
                    map.put(Key.new(1), "a");
                    map.put(Key.new(3), "c");
                    map.put(Key.new(2), "b");
                    let mut other = SortedMap<Key with Desc, String>.empty();
                    other.put(Key.new(2), "B");
                    other.put(Key.new(4), "d");
                    map.putAll(other);
                    let merged = map.merge(other);
                    let keys = map.keySet();
                    let mut set = SortedSet<Key with Desc>.empty();
                    set.add(Key.new(1));
                    set.add(Key.new(3));
                    set.addAll(keys);
                    let combined = set.union(keys);
                    let firstKeyValue = match (map.firstKey()) {
                        case Some(key) -> key.value;
                        case None() -> 0;
                    };
                    let mergedFirst = match (merged.firstKey()) {
                        case Some(key) -> key.value;
                        case None() -> 0;
                    };
                    let setFirst = match (set.first()) {
                        case Some(key) -> key.value;
                        case None() -> 0;
                    };
                    let keysFirst = match (keys.first()) {
                        case Some(key) -> key.value;
                        case None() -> 0;
                    };
                    let unionLast = match (combined.last()) {
                        case Some(key) -> key.value;
                        case None() -> 0;
                    };
                    return firstKeyValue + mergedFirst + setFirst + keysFirst + unionLast
                        + map.size + merged.size + combined.size;
                }
                """.formatted(packageName));
        assertEquals(29, runStatic(unit, packageName, "Main", "run"));
    }

    @Test
    public void genericHelpersKeepWitnessAndCanonicalDefaulting() throws Exception {
        final var packageName = "indexedcollections.helpers" + suffix();
        final var unit = parse("Main.zn", """
                package %s;
                import zeron.collections.HashMap;
                import zeron.lang.Hashable;
                public fn mergeMaps<K with kh: Hashable<K>, V admits mutable>(
                    left: &HashMap<K with kh, V>,
                    right: &HashMap<K with kh, V>
                ): &HashMap<K with kh, V> = left.merge(right);
                public fn putAny<K with kh: Hashable<K>, V admits mutable>(
                    target: &HashMap<K with kh, V>,
                    key: K,
                    value: V
                ): &HashMap<K with kh, V> {
                    target.put(key, value);
                    return target;
                }
                public fn putCanonical<K: canonical Hashable<K>, V admits mutable>(
                    target: &HashMap<K, V>,
                    key: K,
                    value: V
                ): Unit {
                    target.put(key, value);
                }
                public fn run(): Int {
                    let mut left = HashMap<Int, Int>.empty();
                    left.put(1, 10);
                    let mut right = HashMap<Int, Int>.empty();
                    right.put(2, 20);
                    let merged = mergeMaps(left, right);
                    putAny(merged, 3, 30);
                    putCanonical(merged, 4, 40);
                    let found = match (merged.get(3)) {
                        case Some(value) -> value;
                        case None() -> 0;
                    };
                    return merged.size * 100 + found;
                }
                """.formatted(packageName));
        assertEquals(430, runStatic(unit, packageName, "Main", "run"));
    }

    @Test
    public void mergePutAllAndFromMapRejectMixedWitnesses() {
        final var hashPackage = "indexedcollections.mixedhash" + suffix();
        final var hashSource = """
                package %s;
                import zeron.collections.HashMap;
                import zeron.collections.HashSet;
                import zeron.lang.Eq;
                import zeron.lang.Hashable;
                public class Key {
                    public property value: Int;
                    public constructor new;
                }
                default witness Eq<Key> for Key {
                    fn eq(other: Key): Boolean = this.value == other.value;
                }
                default witness Hashable<Key> for Key {
                    fn hash(): Long = this.value.toLong();
                }
                witness OtherHash: Hashable<Key> for Key {
                    fn hash(): Long = 0L;
                }
                public fn putAll(): Unit {
                    let mut target = HashMap<Key with OtherHash, Int>.empty();
                    let other = HashMap<Key, Int>.empty();
                    target.putAll(other);
                }
                """.formatted(hashPackage);
        assertResolutionContains(parse("Main.zn", hashSource), hashPackage + ".Main", hashPackage, "HashMap");

        final var mergePackage = "indexedcollections.mixedmerge" + suffix();
        final var mergeSource = """
                package %s;
                import zeron.collections.HashMap;
                import zeron.lang.Eq;
                import zeron.lang.Hashable;
                public class Key {
                    public property value: Int;
                    public constructor new;
                }
                default witness Eq<Key> for Key {
                    fn eq(other: Key): Boolean = this.value == other.value;
                }
                default witness Hashable<Key> for Key {
                    fn hash(): Long = this.value.toLong();
                }
                witness OtherHash: Hashable<Key> for Key {
                    fn hash(): Long = 0L;
                }
                public fn merge(): Int {
                    let left = HashMap<Key with OtherHash, Int>.empty();
                    let right = HashMap<Key, Int>.empty();
                    return left.merge(right).size;
                }
                """.formatted(mergePackage);
        assertResolutionContains(parse("Main.zn", mergeSource), mergePackage + ".Main", mergePackage, "HashMap");

        final var fromMapPackage = "indexedcollections.mixedset" + suffix();
        final var fromMapSource = """
                package %s;
                import zeron.collections.HashMap;
                import zeron.collections.HashSet;
                import zeron.lang.Eq;
                import zeron.lang.Hashable;
                public class Key {
                    public property value: Int;
                    public constructor new;
                }
                default witness Eq<Key> for Key {
                    fn eq(other: Key): Boolean = this.value == other.value;
                }
                default witness Hashable<Key> for Key {
                    fn hash(): Long = this.value.toLong();
                }
                witness OtherHash: Hashable<Key> for Key {
                    fn hash(): Long = 0L;
                }
                public fn wrap(): Int {
                    let map = HashMap<Key with OtherHash, Unit>.empty();
                    return HashSet<Key>.fromMap(map).size;
                }
                """.formatted(fromMapPackage);
        assertResolutionContains(parse("Main.zn", fromMapSource), fromMapPackage + ".Main", fromMapPackage, "Expected");
    }

    @Test
    public void sortedOperationsAndGenericMergeRejectMixedWitnesses() {
        final var sortedMapPackage = "indexedcollections.mixedsortedmap" + suffix();
        final var sortedMapSource = """
                package %s;
                import zeron.collections.SortedMap;
                import zeron.lang.Comparable;
                import zeron.lang.Ordering;
                public class Key {
                    public property value: Int;
                    public constructor new;
                }
                witness Asc: Comparable<Key> for Key {
                    fn compareTo(other: Key): Ordering {
                        if (this.value < other.value) return Ordering.Less();
                        if (this.value > other.value) return Ordering.Greater();
                        return Ordering.Equal();
                    }
                }
                witness Desc: Comparable<Key> for Key {
                    fn compareTo(other: Key): Ordering {
                        if (this.value > other.value) return Ordering.Less();
                        if (this.value < other.value) return Ordering.Greater();
                        return Ordering.Equal();
                    }
                }
                public fn putAll(): Unit {
                    let mut target = SortedMap<Key with Asc, Int>.empty();
                    let other = SortedMap<Key with Desc, Int>.empty();
                    target.putAll(other);
                }
                """.formatted(sortedMapPackage);
        assertResolutionContains(
                parse("Main.zn", sortedMapSource), sortedMapPackage + ".Main", sortedMapPackage, "SortedMap");

        final var sortedSetPackage = "indexedcollections.mixedsortedset" + suffix();
        final var sortedSetSource = """
                package %s;
                import zeron.collections.SortedSet;
                import zeron.lang.Comparable;
                import zeron.lang.Ordering;
                public class Key {
                    public property value: Int;
                    public constructor new;
                }
                witness Asc: Comparable<Key> for Key {
                    fn compareTo(other: Key): Ordering {
                        if (this.value < other.value) return Ordering.Less();
                        if (this.value > other.value) return Ordering.Greater();
                        return Ordering.Equal();
                    }
                }
                witness Desc: Comparable<Key> for Key {
                    fn compareTo(other: Key): Ordering {
                        if (this.value > other.value) return Ordering.Less();
                        if (this.value < other.value) return Ordering.Greater();
                        return Ordering.Equal();
                    }
                }
                public fn join(): Int {
                    let left = SortedSet<Key with Asc>.empty();
                    let right = SortedSet<Key with Desc>.empty();
                    return left.union(right).size;
                }
                """.formatted(sortedSetPackage);
        assertResolutionContains(
                parse("Main.zn", sortedSetSource), sortedSetPackage + ".Main", sortedSetPackage, "SortedSet");

        final var mergePackage = "indexedcollections.mixedgenericmerge" + suffix();
        final var mergeSource = """
                package %s;
                import zeron.collections.HashMap;
                import zeron.lang.Eq;
                import zeron.lang.Hashable;
                public class Key {
                    public property value: Int;
                    public constructor new;
                }
                default witness Eq<Key> for Key {
                    fn eq(other: Key): Boolean = this.value == other.value;
                }
                default witness Hashable<Key> for Key {
                    fn hash(): Long = this.value.toLong();
                }
                witness OtherHash: Hashable<Key> for Key {
                    fn hash(): Long = 0L;
                }
                public fn mergeMaps<K with kh: Hashable<K>, V admits mutable>(
                    left: &HashMap<K with kh, V>,
                    right: &HashMap<K with kh, V>
                ): &HashMap<K with kh, V> = left.merge(right);
                public fn mixed(): Int {
                    let left = HashMap<Key with OtherHash, Int>.empty();
                    let right = HashMap<Key, Int>.empty();
                    return mergeMaps(left, right).size;
                }
                """.formatted(mergePackage);
        assertResolutionContains(parse("Main.zn", mergeSource), mergePackage + ".Main", mergePackage, "HashMap");
    }

    @Test
    public void unindexedMapCannotRecoverIndexedCollectionAndBuildersNeedCanonicalEvidence() {
        final var usePackage = "indexedcollections.unindexed" + suffix();
        final var useSource = """
                package %s;
                import zeron.collections.HashMap;
                import zeron.collections.Map;
                import zeron.lang.Eq;
                import zeron.lang.Hashable;
                public class Key {
                    public property value: Int;
                    public constructor new;
                }
                default witness Eq<Key> for Key {
                    fn eq(other: Key): Boolean = this.value == other.value;
                }
                default witness Hashable<Key> for Key {
                    fn hash(): Long = this.value.toLong();
                }
                public fn take(map: &HashMap<Key, Int>): Int = map.size;
                public fn call(map: Map<Key, Int>): Int = take(map);
                """.formatted(usePackage);
        assertResolutionContains(parse("Main.zn", useSource), usePackage + ".Main", usePackage, "HashMap");

        final var builderPackage = "indexedcollections.builder" + suffix();
        final var builderSource = """
                package %s;
                import zeron.collections.Set;
                import zeron.lang.Eq;
                import zeron.lang.Hashable;
                public class Key {
                    public property value: Int;
                    public constructor new;
                }
                witness KeyEq: Eq<Key> for Key {
                    fn eq(other: Key): Boolean = this.value == other.value;
                }
                witness KeyHash: Hashable<Key> for Key {
                    fn hash(): Long = this.value.toLong();
                }
                public fn count(): Int = Set.of(Key.new(1)).size;
                """.formatted(builderPackage);
        assertResolutionContains(
                parse("Main.zn", builderSource), builderPackage + ".Main", builderPackage, "Canonical evidence");
    }

    @Test
    public void upcastPreservesRuntimeWitnessAndErasedDescriptorsMatch() throws Exception {
        final var packageName = "indexedcollections.erased" + suffix();
        final var unit = parse("Main.zn", """
                package %s;
                import zeron.collections.HashMap;
                import zeron.collections.Map;
                import zeron.lang.Eq;
                import zeron.lang.Hashable;
                public class Key {
                    public property value: String;
                    public constructor new;
                }
                witness FoldEq: Eq<Key> for Key {
                    fn eq(other: Key): Boolean =
                        this.value.toLowerCase() == other.value.toLowerCase();
                }
                witness FoldHash: Hashable<Key> for Key {
                    fn hash(): Long = 0L;
                }
                public fn canonicalSize(map: HashMap<Int, Int>): Int = map.size;
                public fn indexedSize(map: HashMap<Key with FoldHash, Int>): Int = map.size;
                public fn run(): Int {
                    let map = HashMap<Key with FoldHash, Int>.empty();
                    map.put(Key.new("Ada"), 7);
                    let abstracted: Map<Key, Int> = map;
                    let found = match (abstracted.get(Key.new("ada"))) {
                        case Some(value) -> value;
                        case None() -> 0;
                    };
                    return found;
                }
                """.formatted(packageName));
        final var output = newOutputDirectory();
        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(unit), packageName + ".Main", packageName, List.of(), true, List.of(), output);
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {output.toUri().toURL()},
                    EvidenceIndexedCollectionAdoptionTest.class.getClassLoader())) {
                final var main = loader.loadClass(packageName + ".Main");
                assertEquals(7, main.getMethod("run").invoke(null));
                final var mapClass = loader.loadClass("zeron.collections.HashMap");
                assertEquals(mapClass, main.getMethod("canonicalSize", mapClass).getParameterTypes()[0]);
                assertEquals(mapClass, main.getMethod("indexedSize", mapClass).getParameterTypes()[0]);
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void apiIndexExportsCollectionBindersAndSeparatelyCompiledConsumerWorks() throws Exception {
        final var standardIndex = CompiledStandardLibraryFixture.index();
        final var hashMapExport = standardIndex.declarations().stream()
                .filter(ZeronLibraryIndex.ClassExport.class::isInstance)
                .map(ZeronLibraryIndex.ClassExport.class::cast)
                .filter(candidate -> candidate.qualifiedName().equals("zeron.collections.HashMap"))
                .findFirst()
                .orElseThrow();
        assertEquals(
                "kh",
                hashMapExport
                        .typeParameters()
                        .getFirst()
                        .witnessBinders()
                        .getFirst()
                        .name());
        final var hashSetExport = standardIndex.declarations().stream()
                .filter(ZeronLibraryIndex.ClassExport.class::isInstance)
                .map(ZeronLibraryIndex.ClassExport.class::cast)
                .filter(candidate -> candidate.qualifiedName().equals("zeron.collections.HashSet"))
                .findFirst()
                .orElseThrow();
        assertEquals(
                "kt",
                hashSetExport
                        .typeParameters()
                        .getFirst()
                        .witnessBinders()
                        .getFirst()
                        .name());
        final var sortedMapExport = standardIndex.declarations().stream()
                .filter(ZeronLibraryIndex.ClassExport.class::isInstance)
                .map(ZeronLibraryIndex.ClassExport.class::cast)
                .filter(candidate -> candidate.qualifiedName().equals("zeron.collections.SortedMap"))
                .findFirst()
                .orElseThrow();
        assertEquals(
                "ko",
                sortedMapExport
                        .typeParameters()
                        .getFirst()
                        .witnessBinders()
                        .getFirst()
                        .name());
        final var sortedSetExport = standardIndex.declarations().stream()
                .filter(ZeronLibraryIndex.ClassExport.class::isInstance)
                .map(ZeronLibraryIndex.ClassExport.class::cast)
                .filter(candidate -> candidate.qualifiedName().equals("zeron.collections.SortedSet"))
                .findFirst()
                .orElseThrow();
        assertEquals(
                "ks",
                sortedSetExport
                        .typeParameters()
                        .getFirst()
                        .witnessBinders()
                        .getFirst()
                        .name());

        final var suffix = suffix();
        final var libraryPackage = "indexedcollectionlib" + suffix;
        final var clientPackage = "indexedcollectionclient" + suffix;
        final var libraryRoot = newOutputDirectory();
        final var library = parse("Library.zn", """
                package %s;
                import zeron.lang.Eq;
                import zeron.lang.Hashable;
                public class Key {
                    public property value: String;
                    public constructor new;
                }
                public witness FoldEq: Eq<Key> for Key {
                    fn eq(other: Key): Boolean =
                        this.value.toLowerCase() == other.value.toLowerCase();
                }
                public witness FoldHash: Hashable<Key> for Key {
                    fn hash(): Long = 0L;
                }
                """.formatted(libraryPackage));
        final var client =
                parse("Main.zn", """
                package %s;
                import zeron.collections.HashMap;
                import %s.Key;
                import witness %s.FoldEq;
                import witness %s.FoldHash;
                public fn run(): Int {
                    let map = HashMap<Key with FoldHash, Int>.empty();
                    map.put(Key.new("Ada"), 7);
                    map.put(Key.new("ADA"), 9);
                    let found = match (map.get(Key.new("ada"))) {
                        case Some(value) -> value;
                        case None() -> 0;
                    };
                    return map.size * 10 + found;
                }
                """.formatted(clientPackage, libraryPackage, libraryPackage, libraryPackage));
        try {
            deleteTree(Path.of("dist"));
            final var libraryCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(library), libraryPackage + ".Library", libraryPackage);
            libraryCompiler.resolve();
            libraryCompiler.compile();
            copyTree(Path.of("dist"), libraryRoot);
            final var libraryIndex = ZeronLibraryIndex.readFromDirectory(libraryRoot);

            deleteTree(Path.of("dist"));
            final var clientCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(client), clientPackage + ".Main", clientPackage, List.of(libraryIndex));
            clientCompiler.resolve();
            clientCompiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.classLoader(Path.of("dist"), libraryRoot)) {
                assertEquals(
                        19,
                        loader.loadClass(clientPackage + ".Main")
                                .getMethod("run")
                                .invoke(null));
            }
        } finally {
            deleteTree(Path.of("dist"));
            deleteTree(libraryRoot);
        }
    }

    private static void assertResolutionContains(
            final CompilationUnit unit, final String mainClass, final String packageName, final String expected) {
        final var error = resolutionError(unit, mainClass, packageName);
        assertTrue(error.getMessage(), error.getMessage().contains(expected));
    }

    private static ResolutionError resolutionError(
            final CompilationUnit unit, final String mainClass, final String packageName) {
        final var output = newOutputDirectory();
        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(unit), mainClass, packageName, List.of(), true, List.of(), output);
            return assertThrows(ResolutionError.class, compiler::resolve);
        } finally {
            deleteTree(output);
        }
    }

    private static Object runStatic(
            final CompilationUnit unit, final String packageName, final String className, final String methodName)
            throws Exception {
        final var output = newOutputDirectory();
        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(unit), packageName + "." + className, packageName, List.of(), true, List.of(), output);
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {output.toUri().toURL()},
                    EvidenceIndexedCollectionAdoptionTest.class.getClassLoader())) {
                return loader.loadClass(packageName + "." + className)
                        .getMethod(methodName)
                        .invoke(null);
            }
        } finally {
            deleteTree(output);
        }
    }

    private static CompilationUnit parse(final String path, final String source) {
        final var parsed = Parser.of(Scanner.from(source, path).scanTokens()).parseCompilationUnitWithDiagnostics(path);
        if (!parsed.diagnostics().isEmpty()) {
            throw new AssertionError(parsed.diagnostics().toString());
        }
        return parsed.compilationUnit();
    }

    private static Path newOutputDirectory() {
        try {
            return Files.createTempDirectory(Path.of("target"), "zeron-indexed-collections-");
        } catch (final Exception error) {
            throw new RuntimeException(error);
        }
    }

    private static void copyTree(final Path source, final Path target) throws Exception {
        try (final var paths = Files.walk(source)) {
            for (final var path : paths.toList()) {
                final var destination = target.resolve(source.relativize(path));
                if (Files.isDirectory(path)) Files.createDirectories(destination);
                else Files.copy(path, destination);
            }
        }
    }

    private static void deleteTree(final Path root) {
        if (root == null || !Files.exists(root)) return;
        try (var paths = Files.walk(root)) {
            for (final var path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (final Exception error) {
            throw new RuntimeException(error);
        }
    }

    private static String suffix() {
        return UUID.randomUUID().toString().replace("-", "");
    }
}
