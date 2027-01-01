package com.maruseron.zeron.compile;

import com.maruseron.zeron.CompiledStandardLibraryFixture;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.domain.NominalDescriptor;
import com.maruseron.zeron.domain.ResolutionError;
import com.maruseron.zeron.domain.TypeFormatter;
import com.maruseron.zeron.domain.TypeParameterDescriptor;
import com.maruseron.zeron.domain.ZeronLibraryIndex;
import com.maruseron.zeron.domain.ZeronVersions;
import com.maruseron.zeron.scan.Scanner;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class CanonicalBoundTest {
    @Test
    public void parsesAndFormatsCanonicalBoundsPerPosition() {
        final var parsed = parseCompilationUnit("Main.zn", """
                package canonical.format;

                public contract Tag<T> {
                    tag(): String;
                }

                public contract Display {
                    show(): String;
                }

                public fn check<T: canonical Tag<T> + Display, U: Tag<U> admits mutable>(
                    first: T,
                    second: U
                ): Unit = ();

                fn plain<T: Tag<T>>(value: T): Unit = ();
                """);
        final var function = parsed.declarations().stream()
                .filter(Stmt.Function.class::isInstance)
                .map(Stmt.Function.class::cast)
                .filter(candidate -> candidate.name().lexeme().equals("check"))
                .findFirst()
                .orElseThrow();
        final var first = function.typeDescriptor().typeParameters().getFirst();
        assertTrue(first.isCanonicalBound(0));
        assertFalse(first.isCanonicalBound(1));
        final var second = function.typeDescriptor().typeParameters().get(1);
        assertFalse(second.isCanonicalBound(0));
        final var rendered = TypeFormatter.format(function.typeDescriptor());
        assertTrue(rendered, rendered.contains("canonical Tag<T> + Display"));
        assertTrue(rendered, rendered.contains("U: Tag<U> admits mutable"));

        final var left = new TypeParameterDescriptor(9001, "T", List.of(new NominalDescriptor("Tag")));
        left.initializeCanonicalBounds(List.of(true));
        final var right = new TypeParameterDescriptor(9001, "T", List.of(new NominalDescriptor("Tag")));
        right.initializeCanonicalBounds(List.of(false));
        assertEquals(left, right);
        assertEquals(left.hashCode(), right.hashCode());
    }

    @Test
    public void rejectsMalformedCanonicalQualifiers() {
        final var admitsCanonical = parseDiagnostics("BadAdmits.zn", """
                package canonical.bad;
                public contract Tag<T> { tag(): String; }
                public fn bad<T: Tag<T> admits canonical>(value: T): Unit = ();
                """);
        assertTrue(
                admitsCanonical.toString(),
                admitsCanonical.stream().anyMatch(message -> message.contains("not an admissibility marker")));

        final var missingBound = parseDiagnostics("BadMissing.zn", """
                package canonical.bad;
                public fn bad<T: canonical>(value: T): Unit = ();
                """);
        assertTrue(
                missingBound.toString(),
                missingBound.stream()
                        .anyMatch(message -> message.contains("Expected a contract bound after 'canonical'")));
    }

    @Test
    public void defaultWitnessSatisfiesCanonicalBoundAndRuns() throws Exception {
        final var packageName = "canonical.defaults" + suffix();
        final var unit = parse("Main.zn", """
                package %s;

                public contract Tag<T> {
                    tag(): String;
                }

                public class Key {
                    public constructor new;
                }

                default witness Tag<Key> for Key {
                    fn tag(): String = "default-key";
                }

                public fn tagOf<T: canonical Tag<T>>(value: T): String = value.tag();

                public fn run(): String = tagOf(Key.new());
                """.formatted(packageName));
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-canonical-default-");
        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(unit), packageName + ".Main", packageName, List.of(), true, List.of(), output);
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
                assertEquals(
                        "default-key",
                        loader.loadClass(packageName + ".Main").getMethod("run").invoke(null));
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void namedWitnessDoesNotSatisfyCanonicalBound() {
        final var packageName = "canonical.named" + suffix();
        final var unit = parse("Main.zn", """
                package %s;

                public contract Tag<T> {
                    tag(): String;
                }

                public class Key {
                    public constructor new;
                }

                public witness KeyTag: Tag<Key> for Key {
                    fn tag(): String = "named-key";
                }

                public fn tagOf<T: canonical Tag<T>>(value: T): String = value.tag();

                public fn run(): String = tagOf(Key.new());
                """.formatted(packageName));
        final var error = resolutionError(unit, packageName + ".Main", packageName);
        assertTrue(error.getMessage(), error.getMessage().contains("canonical"));
        assertTrue(error.getMessage(), error.getMessage().contains("Named witness 'KeyTag'"));
    }

    @Test
    public void explicitWitnessSelectionCannotSatisfyCanonicalBound() {
        final var packageName = "canonical.selected" + suffix();
        final var unit = parse("Main.zn", """
                package %s;

                public contract Tag<T> {
                    tag(): String;
                }

                public class Key {
                    public constructor new;
                }

                public witness KeyTag: Tag<Key> for Key {
                    fn tag(): String = "named-key";
                }

                public fn tagOf<T: canonical Tag<T>>(value: T): String = value.tag();

                public fn run(): String {
                    using witness (KeyTag) {
                        return tagOf(Key.new());
                    }
                }
                """.formatted(packageName));
        final var error = resolutionError(unit, packageName + ".Main", packageName);
        assertTrue(error.getMessage(), error.getMessage().contains("canonical"));
    }

    @Test
    public void ordinaryForwardingCannotSatisfyCanonicalObligation() {
        final var packageName = "canonical.forward" + suffix();
        final var unit = parse("Main.zn", """
                package %s;

                public contract Tag<T> {
                    tag(): String;
                }

                public class Key {
                    public constructor new;
                }

                default witness Tag<Key> for Key {
                    fn tag(): String = "default-key";
                }

                public fn tagOf<T: canonical Tag<T>>(value: T): String = value.tag();

                public fn forward<T: Tag<T>>(value: T): String = tagOf(value);
                """.formatted(packageName));
        final var error = resolutionError(unit, packageName + ".Main", packageName);
        assertTrue(error.getMessage(), error.getMessage().contains("does not carry a canonical bound"));
        assertTrue(error.getMessage(), error.getMessage().contains("Add 'canonical'"));
    }

    @Test
    public void canonicalForwardingPreservesObligationAndRuns() throws Exception {
        final var packageName = "canonical.forwardok" + suffix();
        final var unit = parse("Main.zn", """
                package %s;

                public contract Tag<T> {
                    tag(): String;
                }

                public class Key {
                    public constructor new;
                }

                default witness Tag<Key> for Key {
                    fn tag(): String = "default-key";
                }

                public fn tagOf<T: canonical Tag<T>>(value: T): String = value.tag();

                public fn forward<T: canonical Tag<T>>(value: T): String = tagOf(value);

                public fn run(): String = forward(Key.new());
                """.formatted(packageName));
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-canonical-forward-");
        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(unit), packageName + ".Main", packageName, List.of(), true, List.of(), output);
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
                assertEquals(
                        "default-key",
                        loader.loadClass(packageName + ".Main").getMethod("run").invoke(null));
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void canonicalProviderPrerequisiteMustResolveCanonically() {
        final var packageName = "canonical.prereq" + suffix();
        final var unit = parse("Main.zn", """
                package %s;

                public contract Inner<T> {
                    inner(): String;
                }

                public contract Outer<T> requires Inner<T> {
                    outer(): String;
                }

                public class Key {
                    public constructor new;
                }

                public witness KeyInner: Inner<Key> for Key {
                    fn inner(): String = "named";
                }

                default witness Outer<Key> for Key {
                    fn outer(): String = "outer";
                }
                """.formatted(packageName));
        final var messages = diagnostics(unit, packageName + ".Main", packageName);
        assertTrue(
                messages.toString(),
                messages.stream()
                        .anyMatch(message -> message.contains("Canonical provider requires")
                                && message.contains("Inner<")
                                && message.contains("canonical provider")));
    }

    @Test
    public void rejectsCompetingCanonicalProviders() {
        final var packageName = "canonical.overlap" + suffix();
        final var unit = parse("Main.zn", """
                package %s;

                public contract Tag<T> {
                    tag(): String;
                }

                public class Key {
                    public constructor new;
                }

                default witness Tag<Key> for Key {
                    fn tag(): String = "first";
                }

                default witness Tag<Key> for Key {
                    fn tag(): String = "second";
                }
                """.formatted(packageName));
        final var messages = diagnostics(unit, packageName + ".Main", packageName);
        assertTrue(
                messages.toString(),
                messages.stream().anyMatch(message -> message.contains("Witness patterns overlap")));
    }

    @Test
    public void derivedEqualityRequiresCanonicalComponents() {
        final var packageName = "canonical.derived" + suffix();
        final var unit = parse("Main.zn", """
                package %s;

                import zeron.lang.Eq;

                public class Key {
                    public constructor new;
                }

                public witness KeyEq: Eq<Key> for Key {
                    fn eq(other: Key): Boolean = true;
                }

                public type Box = (first: Key, second: Key);

                public fn same<T: canonical Eq<T>>(left: T, right: T): Boolean = left == right;

                public fn run(): Boolean = same(Box.new(Key.new(), Key.new()), Box.new(Key.new(), Key.new()));
                """.formatted(packageName));
        final var error = resolutionError(unit, packageName + ".Main", packageName);
        assertTrue(error.getMessage(), error.getMessage().contains("canonical"));
        assertTrue(error.getMessage(), error.getMessage().contains("Eq"));
    }

    @Test
    public void derivedEqualityIsCanonicalWithCanonicalComponents() throws Exception {
        final var packageName = "canonical.derivedok" + suffix();
        final var unit = parse("Main.zn", """
                package %s;

                import zeron.lang.Eq;

                public class Key {
                    public constructor new;
                }

                default witness Eq<Key> for Key {
                    fn eq(other: Key): Boolean = true;
                }

                public type Box = (first: Key, second: Key);

                public fn same<T: canonical Eq<T>>(left: T, right: T): Boolean = left == right;

                public fn run(): Boolean = same(Box.new(Key.new(), Key.new()), Box.new(Key.new(), Key.new()));
                """.formatted(packageName));
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-canonical-derived-");
        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(unit), packageName + ".Main", packageName, List.of(), true, List.of(), output);
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
                assertEquals(
                        true,
                        loader.loadClass(packageName + ".Main").getMethod("run").invoke(null));
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void standardHashMapRejectsNamedHashableWitness() {
        final var packageName = "canonical.collection" + suffix();
        final var unit = parse("Main.zn", """
                package %s;

                import zeron.collections.HashMap;
                import zeron.lang.Hashable;

                public class Key {
                    public constructor new;
                }

                public witness KeyHash: Hashable<Key> for Key {
                    fn hash(): Long = 7L;
                }

                public fn size(): Int = HashMap<Key, Int>.empty().size;
                """.formatted(packageName));
        final var error = resolutionError(unit, packageName + ".Main", packageName);
        assertTrue(error.getMessage(), error.getMessage().contains("Canonical evidence"));
        assertTrue(error.getMessage(), error.getMessage().contains("Named witness 'KeyHash'"));
    }

    @Test
    public void standardHashMapAcceptsCanonicalDefaultKeyAndRuns() throws Exception {
        final var packageName = "canonical.collectionok" + suffix();
        final var unit = parse("Main.zn", """
                package %s;

                import zeron.collections.HashMap;
                import zeron.lang.Eq;
                import zeron.lang.Hashable;

                public class Key {
                    public constructor new;
                }

                default witness Eq<Key> for Key {
                    fn eq(other: Key): Boolean = true;
                }

                default witness Hashable<Key> for Key {
                    fn hash(): Long = 7L;
                }

                public fn run(): Int {
                    let map = HashMap<Key, Int>.empty();
                    map.put(Key.new(), 42);
                    return map.size;
                }
                """.formatted(packageName));
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-canonical-hashmap-");
        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(unit), packageName + ".Main", packageName, List.of(), true, List.of(), output);
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
                assertEquals(
                        1,
                        loader.loadClass(packageName + ".Main").getMethod("run").invoke(null));
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void hashMapFromOperationsIsNotAvailable() {
        final var packageName = "canonical.fromops" + suffix();
        final var unit = parse("Main.zn", """
                package %s;

                import zeron.collections.HashMap;

                public fn run(): Int =
                    HashMap<Int, Int>.fromOperations(k -> k.toLong(), (a, b) -> a == b).size;
                """.formatted(packageName));
        final var error = resolutionError(unit, packageName + ".Main", packageName);
        assertTrue(error.getMessage(), error.getMessage().contains("constructor"));
    }

    @Test
    public void apiIndexPreservesCanonicalBoundsAcrossSeparateCompilation() throws Exception {
        final var suffix = suffix();
        final var libraryPackage = "canonicallib" + suffix;
        final var clientPackage = "canonicalclient" + suffix;
        final var libraryOutput = Files.createTempDirectory(Path.of("target"), "zeron-canonical-lib-");
        final var clientOutput = Files.createTempDirectory(Path.of("target"), "zeron-canonical-client-");
        final var library = parse("Library.zn", """
                package %s;

                import zeron.lang.Eq;
                import zeron.lang.Hashable;

                public contract Tag<T> {
                    tag(): String;
                }

                public class Key {
                    public constructor new;
                }

                default witness Tag<Key> for Key {
                    fn tag(): String = "library-key";
                }

                default witness Eq<Key> for Key {
                    fn eq(other: Key): Boolean = true;
                }

                default witness Hashable<Key> for Key {
                    fn hash(): Long = 7L;
                }

                public fn tagOf<T: canonical Tag<T>>(value: T): String = value.tag();

                public fn plainTagOf<T: Tag<T>>(value: T): String = value.tag();
                """.formatted(libraryPackage));
        try {
            final var libraryCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(library),
                    libraryPackage + ".Library",
                    libraryPackage,
                    List.of(),
                    true,
                    List.of(),
                    libraryOutput);
            libraryCompiler.resolve();
            libraryCompiler.compile();
            final var index = ZeronLibraryIndex.readFromDirectory(libraryOutput);
            final var exported = index.declarations().stream()
                    .filter(ZeronLibraryIndex.FunctionExport.class::isInstance)
                    .map(ZeronLibraryIndex.FunctionExport.class::cast)
                    .filter(function -> function.qualifiedName().equals(libraryPackage + ".tagOf"))
                    .findFirst()
                    .orElseThrow();
            assertTrue(exported.signature().typeParameters().getFirst().isCanonicalBound(0));
            final var ordinaryExport = index.declarations().stream()
                    .filter(ZeronLibraryIndex.FunctionExport.class::isInstance)
                    .map(ZeronLibraryIndex.FunctionExport.class::cast)
                    .filter(function -> function.qualifiedName().equals(libraryPackage + ".plainTagOf"))
                    .findFirst()
                    .orElseThrow();
            assertFalse(ordinaryExport.signature().typeParameters().getFirst().isCanonicalBound(0));

            final var invalidClient =
                    parse("InvalidClient.zn", """
                    package %s;

                    import %s.Tag;
                    import %s.tagOf;

                    public class ClientKey {
                        public constructor new;
                    }

                    public witness ClientKeyTag: Tag<ClientKey> for ClientKey {
                        fn tag(): String = "client-key";
                    }

                    public fn run(): String = tagOf(ClientKey.new());
                    """.formatted(clientPackage, libraryPackage, libraryPackage));
            final var invalidCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(invalidClient),
                    clientPackage + ".InvalidClient",
                    clientPackage,
                    List.of(index),
                    true,
                    List.of(),
                    clientOutput);
            final var error = assertThrows(ResolutionError.class, invalidCompiler::resolve);
            assertTrue(error.getMessage(), error.getMessage().contains("canonical"));

            final var validClient =
                    parse("ValidClient.zn", """
                    package %s;

                    import %s.Key;
                    import %s.tagOf;
                    import zeron.collections.HashMap;

                    public fn run(): String = tagOf(Key.new());

                    public fn mapSize(): Int {
                        let mut map = HashMap<Key, Int>.empty();
                        map.put(Key.new(), 1);
                        return map.size;
                    }
                    """.formatted(clientPackage, libraryPackage, libraryPackage));
            final var validOutput = Files.createTempDirectory(Path.of("target"), "zeron-canonical-valid-");
            try {
                final var validCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                        List.of(validClient),
                        clientPackage + ".ValidClient",
                        clientPackage,
                        List.of(index),
                        true,
                        List.of(),
                        validOutput);
                validCompiler.resolve();
                validCompiler.compile();
                try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                        new java.net.URL[] {
                            validOutput.toUri().toURL(), libraryOutput.toUri().toURL()
                        },
                        getClass().getClassLoader())) {
                    assertEquals(
                            "library-key",
                            loader.loadClass(clientPackage + ".ValidClient")
                                    .getMethod("run")
                                    .invoke(null));
                    assertEquals(
                            1,
                            loader.loadClass(clientPackage + ".ValidClient")
                                    .getMethod("mapSize")
                                    .invoke(null));
                }
            } finally {
                deleteTree(validOutput);
            }
        } finally {
            deleteTree(clientOutput);
            deleteTree(libraryOutput);
        }
    }

    @Test
    public void callSiteWitnessSelectionCannotSatisfyCanonicalBound() {
        final var packageName = "canonical.callselected" + suffix();
        final var unit = parse("Main.zn", """
                package %s;

                public contract Tag<T> {
                    tag(): String;
                }

                public class Key {
                    public constructor new;
                }

                public witness KeyTag: Tag<Key> for Key {
                    fn tag(): String = "named-key";
                }

                public fn tagOf<T: canonical Tag<T>>(value: T): String = value.tag();

                public fn run(): String = tagOf(Key.new()) with witness (KeyTag);
                """.formatted(packageName));
        final var error = resolutionError(unit, packageName + ".Main", packageName);
        assertTrue(error.getMessage(), error.getMessage().contains("canonical"));
    }

    @Test
    public void intrinsicAndDerivedKeysSatisfyCanonicalHashBound() throws Exception {
        final var packageName = "canonical.keys" + suffix();
        final var unit = parse("Main.zn", """
                package %s;

                import zeron.collections.HashMap;

                public class Point deriving Eq, Hashable {
                    value: Int;
                }

                public fn run(): Int {
                    let mut ints = HashMap<Int, Int>.empty();
                    ints.put(1, 10);
                    let mut points = HashMap<Point, Int>.empty();
                    points.put(Point.new(7), 20);
                    return ints.get(1).getOr(0) + points.get(Point.new(7)).getOr(0);
                }
                """.formatted(packageName));
        assertEquals(30, runStatic(unit, packageName, "Main", "run"));
    }

    @Test
    public void nominalHashableConformanceSatisfiesCanonicalHashBound() throws Exception {
        final var packageName = "canonical.nominal" + suffix();
        final var unit = parse("Main.zn", """
                package %s;

                import zeron.collections.HashMap;
                import zeron.lang.Eq;
                import zeron.lang.Hashable;

                public class Key is Eq<Key>, Hashable<Key> {
                    value: Int;
                    public constructor new;
                    public id(): Int = this.value;
                    public eq(other: Key): Boolean = this.id() == other.id();
                    public hash(): Long = 7L;
                }

                public fn run(): Int {
                    let mut map = HashMap<Key, Int>.empty();
                    map.put(Key.new(1), 42);
                    return map.get(Key.new(1)).getOr(0);
                }
                """.formatted(packageName));
        assertEquals(42, runStatic(unit, packageName, "Main", "run"));
    }

    @Test
    public void canonicalHashableRejectsNamedEqPrerequisite() {
        final var packageName = "canonical.eqprereq" + suffix();
        final var unit = parse("Main.zn", """
                package %s;

                import zeron.collections.HashMap;
                import zeron.lang.Eq;
                import zeron.lang.Hashable;

                public class Key {
                    value: Int;
                    public constructor new;
                    public id(): Int = this.value;
                }

                public witness OtherEq: Eq<Key> for Key {
                    fn eq(other: Key): Boolean = false;
                }

                default witness Hashable<Key> for Key {
                    fn hash(): Long = 1L;
                }

                public fn run(): Int {
                    let map = HashMap<Key, Int>.empty();
                    return map.size;
                }
                """.formatted(packageName));
        final var error = resolutionError(unit, packageName + ".Main", packageName);
        assertTrue(error.getMessage(), error.getMessage().contains("canonical"));
        assertTrue(error.getMessage(), error.getMessage().contains("Eq"));
    }

    @Test
    public void sortedCollectionsRejectNamedComparableWitness() {
        final var suffix = suffix();
        final var mapPackage = "canonical.sortedmap" + suffix;
        final var mapUnit = parse("SortedMap.zn", """
                package %s;

                import zeron.collections.SortedMap;
                import zeron.lang.Comparable;
                import zeron.lang.Ordering;

                public class Key {
                    value: Int;
                    public constructor new;
                    public id(): Int = this.value;
                }

                public witness KeyOrder: Comparable<Key> for Key {
                    fn compareTo(other: Key): Ordering = Ordering.Equal();
                }

                public fn size(): Int = SortedMap<Key, Int>.empty().size;
                """.formatted(mapPackage));
        final var mapError = resolutionError(mapUnit, mapPackage + ".SortedMap", mapPackage);
        assertTrue(mapError.getMessage(), mapError.getMessage().contains("Canonical evidence"));
        assertTrue(mapError.getMessage(), mapError.getMessage().contains("KeyOrder"));

        final var setPackage = "canonical.sortedset" + suffix;
        final var setUnit = parse("SortedSet.zn", """
                package %s;

                import zeron.collections.SortedSet;
                import zeron.lang.Comparable;
                import zeron.lang.Ordering;

                public class Key {
                    value: Int;
                    public constructor new;
                    public id(): Int = this.value;
                }

                public witness KeyOrder: Comparable<Key> for Key {
                    fn compareTo(other: Key): Ordering = Ordering.Equal();
                }

                public fn size(): Int = SortedSet<Key>.empty().size;
                """.formatted(setPackage));
        final var setError = resolutionError(setUnit, setPackage + ".SortedSet", setPackage);
        assertTrue(setError.getMessage(), setError.getMessage().contains("Canonical evidence"));
        assertTrue(setError.getMessage(), setError.getMessage().contains("KeyOrder"));
    }

    @Test
    public void sortedCollectionsAcceptCanonicalComparableKeyAndRun() throws Exception {
        final var packageName = "canonical.sortedok" + suffix();
        final var unit = parse("Main.zn", """
                package %s;

                import zeron.collections.SortedMap;
                import zeron.collections.SortedSet;
                import zeron.lang.Comparable;
                import zeron.lang.Ordering;

                public class Key {
                    value: Int;
                    public constructor new;
                    public id(): Int = this.value;
                }

                default witness Comparable<Key> for Key {
                    fn compareTo(other: Key): Ordering {
                        if (this.id() < other.id()) return Ordering.Less();
                        if (this.id() > other.id()) return Ordering.Greater();
                        return Ordering.Equal();
                    }
                }

                public fn run(): Int {
                    let mut map = SortedMap<Key, Int>.empty();
                    map.put(Key.new(2), 20);
                    map.put(Key.new(1), 10);
                    let mut set = SortedSet<Key>.empty();
                    set.add(Key.new(2));
                    set.add(Key.new(1));
                    return map.firstKey().getOr(Key.new(99)).id()
                        + set.first().getOr(Key.new(99)).id();
                }
                """.formatted(packageName));
        assertEquals(2, runStatic(unit, packageName, "Main", "run"));
    }

    @Test
    public void identityHashMapRemainsUsableWithUnconstrainedKeyAndRuns() throws Exception {
        final var packageName = "canonical.identity" + suffix();
        final var unit = parse("Main.zn", """
                package %s;

                import zeron.collections.IdentityHashMap;

                public class Key {
                    public constructor new;
                }

                public fn run(): Int {
                    let mut map = IdentityHashMap<Key, Int>.empty();
                    let key = Key.new();
                    map.put(key, 42);
                    return map.get(key).getOr(0);
                }
                """.formatted(packageName));
        assertEquals(42, runStatic(unit, packageName, "Main", "run"));
    }

    @Test
    public void schema32IndexWithoutCanonicalFlagsReadsBoundsAsOrdinary() throws Exception {
        final var output = newOutputDirectory();
        try {
            final var indexPath = output.resolve("api-v32.bin");
            writeSchema32Index(indexPath);
            final var index = ZeronLibraryIndex.readFrom(indexPath);
            final var exported = index.declarations().stream()
                    .filter(ZeronLibraryIndex.FunctionExport.class::isInstance)
                    .map(ZeronLibraryIndex.FunctionExport.class::cast)
                    .filter(function -> function.qualifiedName().equals("oldlib.Old"))
                    .findFirst()
                    .orElseThrow();
            assertFalse(exported.signature().typeParameters().getFirst().isCanonicalBound(0));
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void canonicalQualifierDoesNotChangeGeneratedFieldsOrMethodDescriptors() throws Exception {
        final var packageName = "canonical.bytecode" + suffix();
        final var unit = parse("Main.zn", """
                package %s;

                public contract Tag<T> {
                    tag(): String;
                }

                public class Key {
                    public constructor new;
                }

                default witness Tag<Key> for Key {
                    fn tag(): String = "key";
                }

                public class OrdinaryBox<T: Tag<T>> {
                    value: T;
                    public constructor new;
                    public label(): String = this.value.tag();
                }

                public class CanonicalBox<T: canonical Tag<T>> {
                    value: T;
                    public constructor new;
                    public label(): String = this.value.tag();
                }
                """.formatted(packageName));
        final var output = newOutputDirectory();
        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(unit), packageName + ".Main", packageName, List.of(), true, List.of(), output);
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
                final var ordinary = loader.loadClass(packageName + ".OrdinaryBox");
                final var canonical = loader.loadClass(packageName + ".CanonicalBox");
                final var ordinaryFields = java.util.Arrays.stream(ordinary.getDeclaredFields())
                        .map(field -> normalizedTypeName(field.getName()) + ":"
                                + field.getType().getTypeName())
                        .sorted()
                        .toList();
                final var canonicalFields = java.util.Arrays.stream(canonical.getDeclaredFields())
                        .map(field -> normalizedTypeName(field.getName()) + ":"
                                + field.getType().getTypeName())
                        .sorted()
                        .toList();
                assertEquals(ordinaryFields, canonicalFields);
                final var ordinaryMethods = java.util.Arrays.stream(ordinary.getDeclaredMethods())
                        .map(CanonicalBoundTest::methodShape)
                        .map(CanonicalBoundTest::normalizedTypeName)
                        .sorted()
                        .toList();
                final var canonicalMethods = java.util.Arrays.stream(canonical.getDeclaredMethods())
                        .map(CanonicalBoundTest::methodShape)
                        .map(CanonicalBoundTest::normalizedTypeName)
                        .sorted()
                        .toList();
                assertEquals(ordinaryMethods, canonicalMethods);
            }
        } finally {
            deleteTree(output);
        }
    }

    private static String normalizedTypeName(final String value) {
        return value.replace("OrdinaryBox", "Box").replace("CanonicalBox", "Box");
    }

    private static String methodShape(final java.lang.reflect.Method method) {
        return method.getName() + ":" + method.getReturnType().getTypeName() + ":"
                + java.util.Arrays.stream(method.getParameterTypes())
                        .map(Class::getTypeName)
                        .toList();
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
                    new java.net.URL[] {output.toUri().toURL()}, CanonicalBoundTest.class.getClassLoader())) {
                return loader.loadClass(packageName + "." + className)
                        .getMethod(methodName)
                        .invoke(null);
            }
        } finally {
            deleteTree(output);
        }
    }

    private static void writeSchema32Index(final Path indexPath) throws Exception {
        final var parameter = new TypeParameterDescriptor(0, "T", List.of(new NominalDescriptor("Tag")));
        parameter.initializeCanonicalBounds(List.of(true));
        final var signature = com.maruseron.zeron.domain.TypeDescriptor.functionWithEffectsOf(
                "old", com.maruseron.zeron.domain.TypeDescriptor.ofString(), List.of(), List.of(parameter), List.of());
        final var exported = new ZeronLibraryIndex.FunctionExport(
                "oldlib.Old", "oldlib.old", null, signature, 0, false, List.of(), null, null);
        new ZeronLibraryIndex(ZeronVersions.STANDARD_LIBRARY_API_VERSION, List.of(exported)).writeTo(indexPath);
        final var bytes = Files.readAllBytes(indexPath);
        bytes[7] = 32;
        final var pattern = new byte[] {8, 0, 3, 'T', 'a', 'g', 1};
        for (int offset = 0; offset + pattern.length <= bytes.length; offset++) {
            var matches = true;
            for (int index = 0; index < pattern.length; index++) {
                if (bytes[offset + index] != pattern[index]) {
                    matches = false;
                    break;
                }
            }
            if (matches) {
                // Schema 35 appended a 4-byte receiver-variant count, schema 37 appended
                // the optional return-refinement flag, and schema 39 appended a 4-byte
                // witness-binder count after the canonical flags.
                final var canonicalOffset = offset + pattern.length - 1;
                final var returnEncodingOffset = bytes.length - 1 - 4 - 4;
                final var witnessBinderCountOffset = canonicalOffset + 1;
                final var older = new byte[bytes.length - 1 - 1 - 4 - 4];
                System.arraycopy(bytes, 0, older, 0, canonicalOffset);
                System.arraycopy(
                        bytes,
                        witnessBinderCountOffset + 4,
                        older,
                        canonicalOffset,
                        returnEncodingOffset - (witnessBinderCountOffset + 4));
                System.arraycopy(
                        bytes,
                        returnEncodingOffset + 1,
                        older,
                        returnEncodingOffset - 5,
                        bytes.length - 4 - (returnEncodingOffset + 1));
                Files.write(indexPath, older);
                return;
            }
        }
        throw new AssertionError("Canonical flag byte was not found.");
    }

    private static String suffix() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private static CompilationUnit parse(final String path, final String source) {
        return Parser.of(Scanner.from(source, path).scanTokens()).parseCompilationUnit(path);
    }

    private static CompilationUnit parseCompilationUnit(final String path, final String source) {
        final var parsed = Parser.of(Scanner.from(source, path).scanTokens()).parseCompilationUnitWithDiagnostics(path);
        if (!parsed.diagnostics().isEmpty()) {
            throw new AssertionError(parsed.diagnostics().toString());
        }
        return parsed.compilationUnit();
    }

    private static List<String> parseDiagnostics(final String path, final String source) {
        final var parsed = Parser.of(Scanner.from(source, path).scanTokens()).parseCompilationUnitWithDiagnostics(path);
        final var messages = new ArrayList<String>();
        parsed.diagnostics().forEach(diagnostic -> messages.add(diagnostic.message()));
        return messages;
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

    private static List<String> diagnostics(
            final CompilationUnit unit, final String mainClass, final String packageName) {
        final var messages = new ArrayList<String>();
        final var output = newOutputDirectory();
        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(unit), mainClass, packageName, List.of(), true, List.of(), output);
            try {
                compiler.resolve();
            } catch (final ResolutionError error) {
                messages.add(error.getMessage());
            }
        } finally {
            deleteTree(output);
        }
        return messages;
    }

    private static Path newOutputDirectory() {
        try {
            return Files.createTempDirectory(Path.of("target"), "zeron-canonical-output-");
        } catch (final Exception error) {
            throw new RuntimeException(error);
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
}
