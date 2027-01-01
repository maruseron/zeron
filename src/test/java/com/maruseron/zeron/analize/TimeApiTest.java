package com.maruseron.zeron.analize;

import com.maruseron.zeron.CompiledStandardLibraryFixture;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.compile.CompilationService;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.ZeronLibraryIndex;
import com.maruseron.zeron.domain.ZeronVersions;
import com.maruseron.zeron.scan.Scanner;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class TimeApiTest {
    @Test
    public void checksDurationArithmeticAndProvidesMonotonicInstants() throws Exception {
        final var className = "TimeApi" + UUID.randomUUID().toString().replace("-", "");
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-time-");
        final var unit = parse("TimeApi.zn", """
                package timefixture;
                import zeron.lang.*;
                import zeron.time.Duration;
                import zeron.time.Instant;

                fn additionIsRepresentable(): Boolean =
                    Duration.fromNanoseconds(9223372036854775807L)
                        .plus(Duration.fromNanoseconds(1L)).isSome();
                fn safeAddition(): Long =
                    Duration.fromNanoseconds(40L)
                        .plus(Duration.fromNanoseconds(2L))
                        .getOr(Duration.zero()).nanoseconds;
                fn subtractionIsRepresentable(): Boolean =
                    Duration.fromNanoseconds(-9223372036854775808L)
                        .minus(Duration.fromNanoseconds(1L)).isSome();
                fn negationIsRepresentable(): Boolean =
                    Duration.fromNanoseconds(-9223372036854775808L).negated().isSome();
                fn multiplicationIsRepresentable(): Boolean =
                    Duration.fromNanoseconds(9223372036854775807L).multipliedBy(2L).isSome();
                fn minimumTimesNegativeOneIsRepresentable(): Boolean =
                    Duration.fromNanoseconds(-9223372036854775808L).multipliedBy(-1L).isSome();
                fn secondsAreRepresentable(): Boolean = Duration.fromSeconds(9223372037L).isSome();
                fn negativeSecondsAreRepresentable(): Boolean = Duration.fromSeconds(-9223372037L).isSome();
                fn secondsBoundary(): Boolean = Duration.fromSeconds(9223372036L).isSome();
                fn negativeSecondsBoundary(): Boolean = Duration.fromSeconds(-9223372036L).isSome();
                fn durationOrdering(): Boolean {
                    let earlier: Duration = Duration.fromNanoseconds(-1L);
                    let zero: Duration = Duration.zero();
                    return earlier < zero;
                }
                fn durationEquality(): Boolean {
                    let left: Duration = Duration.fromNanoseconds(42L);
                    let right: Duration = Duration.fromNanoseconds(42L);
                    return left == right;
                }
                fn hash<T: Hashable<T> admits mutable>(value: T): Long = value.hash();
                fn durationHash(): Long = hash(Duration.fromNanoseconds(42L));
                fn durationHashIsStable(): Boolean =
                    durationHash() == hash(Duration.fromNanoseconds(42L));
                fn instantOrdering(): Boolean {
                    let start: Instant = Instant.now();
                    let end: Instant = Instant.now();
                    return end >= start;
                }
                fn elapsed(): Long {
                    let start = Instant.now();
                    let end = Instant.now();
                    return end.elapsedSince(start).nanoseconds;
                }
                fn advancedBy(): Long {
                    let start = Instant.now();
                    let end = start.advancedBy(Duration.fromNanoseconds(7L));
                    return end.elapsedSince(start).nanoseconds;
                }
                fn retreatedBy(): Long {
                    let start = Instant.now();
                    let earlier = start.retreatedBy(Duration.fromNanoseconds(7L));
                    return earlier.elapsedSince(start).nanoseconds;
                }
                """);

        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(unit), className, "timefixture", List.of(), true, List.of(), output);
            compiler.resolve();
            compiler.compile();

            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
                final var generated = loader.loadClass(className);
                assertFalse(
                        (Boolean) generated.getMethod("additionIsRepresentable").invoke(null));
                assertEquals(42L, generated.getMethod("safeAddition").invoke(null));
                assertFalse((Boolean)
                        generated.getMethod("subtractionIsRepresentable").invoke(null));
                assertFalse(
                        (Boolean) generated.getMethod("negationIsRepresentable").invoke(null));
                assertFalse((Boolean)
                        generated.getMethod("multiplicationIsRepresentable").invoke(null));
                assertFalse((Boolean) generated
                        .getMethod("minimumTimesNegativeOneIsRepresentable")
                        .invoke(null));
                assertFalse(
                        (Boolean) generated.getMethod("secondsAreRepresentable").invoke(null));
                assertFalse((Boolean)
                        generated.getMethod("negativeSecondsAreRepresentable").invoke(null));
                assertTrue((Boolean) generated.getMethod("secondsBoundary").invoke(null));
                assertTrue(
                        (Boolean) generated.getMethod("negativeSecondsBoundary").invoke(null));
                assertTrue((Boolean) generated.getMethod("durationOrdering").invoke(null));
                assertTrue((Boolean) generated.getMethod("durationEquality").invoke(null));
                assertTrue((Boolean) generated.getMethod("durationHashIsStable").invoke(null));
                assertTrue((Boolean) generated.getMethod("instantOrdering").invoke(null));
                assertTrue((Long) generated.getMethod("elapsed").invoke(null) >= 0L);
                assertEquals(7L, generated.getMethod("advancedBy").invoke(null));
                assertEquals(-7L, generated.getMethod("retreatedBy").invoke(null));
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void checksWallClockTimestampsAndWallClock() throws Exception {
        final var className = "WallClockApi" + UUID.randomUUID().toString().replace("-", "");
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-wall-clock-");
        final var unit = parse("WallClockApi.zn", """
                package timefixture;
                import zeron.lang.*;
                import zeron.time.Duration;
                import zeron.time.Timestamp;
                import zeron.time.WallClock;

                fn hash<T: Hashable<T> admits mutable>(value: T): Long = value.hash();
                fn epochFactories(): Boolean {
                    let millis = Timestamp.fromEpochMilliseconds(1234567890123L);
                    let seconds = Timestamp.fromEpochSeconds(1234567890L);
                    let pair = Timestamp.fromEpochSecondsAndNanoseconds(1234567890L, 123000000)
                        .getOr(seconds);
                    let negative = Timestamp.fromEpochMilliseconds(-1L);
                    return millis.epochSeconds == 1234567890L
                        and millis.nanoseconds == 123000000
                        and millis == pair
                        and negative.epochSeconds == -1L
                        and negative.nanoseconds == 999000000
                        and Timestamp.fromEpochSeconds(42L).epochSeconds == 42L;
                }
                fn nanosecondBoundaries(): Boolean {
                    return Timestamp.fromEpochSecondsAndNanoseconds(0L, -1).isSome() == false
                        and Timestamp.fromEpochSecondsAndNanoseconds(0L, 1000000000).isSome() == false
                        and Timestamp.fromEpochSecondsAndNanoseconds(0L, 0).isSome()
                        and Timestamp.fromEpochSecondsAndNanoseconds(0L, 999999999).isSome();
                }
                fn orderingEqualityAndHash(): Boolean {
                    let zero: Timestamp = Timestamp.fromEpochSeconds(0L);
                    let earlier: Timestamp =
                        Timestamp.fromEpochSecondsAndNanoseconds(0L, 999999999).getOr(zero);
                    let later: Timestamp = Timestamp.fromEpochSeconds(1L);
                    let left: Timestamp = Timestamp.fromEpochMilliseconds(1500L);
                    let right: Timestamp =
                        Timestamp.fromEpochSecondsAndNanoseconds(1L, 500000000).getOr(zero);
                    return earlier < later
                        and earlier != later
                        and left == right
                        and hash(left) == hash(right);
                }
                fn checkedArithmetic(): Boolean {
                    let zero = Timestamp.fromEpochSeconds(0L);
                    let stamp = Timestamp.fromEpochSecondsAndNanoseconds(0L, 900000000).getOr(zero);
                    let after = stamp.plus(Duration.fromNanoseconds(200000000L)).getOr(zero);
                    let before = after.minus(Duration.fromNanoseconds(200000000L)).getOr(zero);
                    let max = Timestamp.fromEpochSeconds(9223372036854775807L);
                    let maximum = Timestamp.fromEpochSecondsAndNanoseconds(
                        9223372036854775807L, 999999999).getOr(zero);
                    let min = Timestamp.fromEpochSeconds(-9223372036854775808L);
                    return after.epochSeconds == 1L
                        and after.nanoseconds == 100000000
                        and before == stamp
                        and maximum.plus(Duration.fromNanoseconds(1L)).isSome() == false
                        and max.plus(Duration.fromNanoseconds(1000000000L)).isSome() == false
                        and min.minus(Duration.fromNanoseconds(1L)).isSome() == false
                        and min.minus(Duration.fromNanoseconds(1000000000L)).isSome() == false;
                }
                fn elapsedDifferences(): Boolean {
                    let zero = Timestamp.fromEpochSeconds(0L);
                    let earlier = Timestamp.fromEpochSecondsAndNanoseconds(10L, 900000000).getOr(zero);
                    let later = Timestamp.fromEpochSecondsAndNanoseconds(12L, 100000000).getOr(zero);
                    let diff = later.elapsedSince(earlier).getOr(Duration.zero()).nanoseconds;
                    let min = Timestamp.fromEpochSeconds(-9223372036854775808L);
                    let max = Timestamp.fromEpochSeconds(9223372036854775807L);
                    let minimum = Timestamp.fromEpochSecondsAndNanoseconds(-9223372036L, 0).getOr(zero);
                    let withNanos = Timestamp.fromEpochSecondsAndNanoseconds(0L, 854775808).getOr(zero);
                    let maximum = Timestamp.fromEpochSecondsAndNanoseconds(9223372036L, 854775808)
                        .getOr(zero);
                    let oneNano = Timestamp.fromEpochSecondsAndNanoseconds(0L, 1).getOr(zero);
                    return diff == 1200000000L
                        and later.elapsedSince(later).getOr(Duration.fromNanoseconds(1L)).nanoseconds == 0L
                        and earlier.elapsedSince(later).getOr(Duration.zero()).nanoseconds
                            == -1200000000L
                        and max.elapsedSince(min).isSome() == false
                        and min.elapsedSince(max).isSome() == false
                        and minimum.elapsedSince(withNanos).getOr(Duration.zero()).nanoseconds
                            == -9223372036854775808L
                        and maximum.elapsedSince(oneNano).getOr(Duration.zero()).nanoseconds
                            == 9223372036854775807L;
                }
                fn canonicalDisplay(): Boolean {
                    let zero = Timestamp.fromEpochSeconds(0L);
                    let leap = Timestamp.fromEpochSecondsAndNanoseconds(1709210096L, 123456789)
                        .getOr(zero);
                    let millis = Timestamp.fromEpochSecondsAndNanoseconds(1L, 500000000)
                        .getOr(zero);
                    let micros = Timestamp.fromEpochSecondsAndNanoseconds(1L, 5000).getOr(zero);
                    let nano = Timestamp.fromEpochSecondsAndNanoseconds(0L, 1).getOr(zero);
                    return zero.toString() == "1970-01-01T00:00:00Z"
                        and Timestamp.fromEpochSeconds(-1L).toString()
                            == "1969-12-31T23:59:59Z"
                        and leap.toString() == "2024-02-29T12:34:56.123456789Z"
                        and millis.toString() == "1970-01-01T00:00:01.500Z"
                        and micros.toString() == "1970-01-01T00:00:01.000005Z"
                        and nano.toString() == "1970-01-01T00:00:00.000000001Z"
                        and Timestamp.fromEpochSeconds(253402300800L).toString()
                            == "+10000-01-01T00:00:00Z"
                        and Timestamp.fromEpochSeconds(-62167219200L).toString()
                            == "0000-01-01T00:00:00Z"
                        and Timestamp.fromEpochSeconds(-62198755200L).toString()
                            == "-0001-01-01T00:00:00Z";
                }
                fn wallClocks(): Boolean {
                    let stamp = Timestamp.fromEpochSeconds(123L);
                    let fixed = WallClock.fixed(stamp);
                    let system = WallClock.system();
                    let systemNow = system.now();
                    let convenience = Timestamp.now();
                    return fixed.now() == stamp
                        and systemNow.epochSeconds > 0L
                        and systemNow.nanoseconds >= 0
                        and systemNow.nanoseconds <= 999999999
                        and convenience.epochSeconds > 0L;
                }
                """);

        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(unit), className, "timefixture", List.of(), true, List.of(), output);
            compiler.resolve();
            compiler.compile();

            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
                final var generated = loader.loadClass(className);
                assertTrue((Boolean) generated.getMethod("epochFactories").invoke(null));
                assertTrue((Boolean) generated.getMethod("nanosecondBoundaries").invoke(null));
                assertTrue(
                        (Boolean) generated.getMethod("orderingEqualityAndHash").invoke(null));
                assertTrue((Boolean) generated.getMethod("checkedArithmetic").invoke(null));
                assertTrue((Boolean) generated.getMethod("elapsedDifferences").invoke(null));
                assertTrue((Boolean) generated.getMethod("canonicalDisplay").invoke(null));
                assertTrue((Boolean) generated.getMethod("wallClocks").invoke(null));
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void exposesTimeSurfaceInCompiledLibraryIndexAndClient() throws Exception {
        final var libraryOutput = Files.createTempDirectory(Path.of("target"), "zeron-time-stdlib-");
        final var clientOutput = Files.createTempDirectory(Path.of("target"), "zeron-time-client-");
        final var indexPath = Files.createTempFile(Path.of("target"), "zeron-time-index-", ".bin");
        final var programName =
                "TimeLibraryClient" + UUID.randomUUID().toString().replace("-", "");
        try {
            final var libraryCompiler = CompilationService.forStandardLibrary(libraryOutput);
            libraryCompiler.resolve();
            libraryCompiler.compile();
            final var index = ZeronLibraryIndex.readFromDirectory(libraryOutput);
            assertEquals(ZeronVersions.STANDARD_LIBRARY_API_VERSION, index.standardLibraryApiVersion());
            final var timestamp = index.declarations().stream()
                    .filter(ZeronLibraryIndex.ClassExport.class::isInstance)
                    .map(ZeronLibraryIndex.ClassExport.class::cast)
                    .filter(type -> type.qualifiedName().equals("zeron.time.Timestamp"))
                    .findFirst()
                    .orElseThrow();
            assertEquals(2, timestamp.properties().size());
            assertTrue(timestamp.properties().stream()
                    .anyMatch(property -> property.name().equals("epochSeconds")
                            && property.type().equals(TypeDescriptor.ofLong())
                            && !property.mutating()));
            assertTrue(timestamp.properties().stream()
                    .anyMatch(property -> property.name().equals("nanoseconds")
                            && property.type().equals(TypeDescriptor.ofInt())
                            && !property.mutating()));
            assertTrue(timestamp.methods().stream()
                    .anyMatch(method -> method.name().equals("plus")));
            assertTrue(timestamp.methods().stream()
                    .anyMatch(method -> method.name().equals("minus")));
            assertTrue(timestamp.methods().stream()
                    .anyMatch(method -> method.name().equals("elapsedSince")));
            assertTrue(timestamp.namedConstructors().stream()
                    .anyMatch(constructor -> constructor.name().equals("fromEpochMilliseconds")));
            assertTrue(timestamp.namedConstructors().stream()
                    .anyMatch(constructor -> constructor.name().equals("fromEpochSeconds")));
            assertTrue(index.declarations().stream()
                    .filter(ZeronLibraryIndex.FunctionExport.class::isInstance)
                    .map(ZeronLibraryIndex.FunctionExport.class::cast)
                    .anyMatch(function -> "Timestamp".equals(function.namespaceName())
                            && function.signature().name().equals("fromEpochSecondsAndNanoseconds")));
            final var wallClock = index.declarations().stream()
                    .filter(ZeronLibraryIndex.ContractExport.class::isInstance)
                    .map(ZeronLibraryIndex.ContractExport.class::cast)
                    .filter(contract -> contract.qualifiedName().equals("zeron.time.WallClock"))
                    .findFirst()
                    .orElseThrow();
            assertTrue(wallClock.methods().stream()
                    .anyMatch(method -> method.name().equals("now")
                            && method.signature().returnType().equals(TypeDescriptor.ofName("zeron.time.Timestamp"))));
            index.writeTo(indexPath);
            final var roundTrip = ZeronLibraryIndex.readFrom(indexPath);
            assertEquals(index.standardLibraryApiVersion(), roundTrip.standardLibraryApiVersion());
            assertEquals(index.declarations().size(), roundTrip.declarations().size());

            final var client = parse("TimeLibraryClient.zn", """
                    package timeclient;
                    import zeron.time.Duration;
                    import zeron.time.Timestamp;
                    import zeron.time.WallClock;

                    public fn timestampText(): String =
                        Timestamp.fromEpochSecondsAndNanoseconds(0L, 1)
                            .getOr(Timestamp.fromEpochSeconds(0L)).toString();
                    public fn fixedClockWorks(): Boolean {
                        let stamp = Timestamp.fromEpochSeconds(1709210096L);
                        return WallClock.fixed(stamp).now() == stamp;
                    }
                    public fn elapsedNanos(): Long {
                        let earlier = Timestamp.fromEpochSeconds(1L);
                        let later = Timestamp.fromEpochSeconds(2L);
                        return later.elapsedSince(earlier).getOr(Duration.zero()).nanoseconds;
                    }
                    """);
            final var clientCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(client), programName, "timeclient", List.of(roundTrip), false, List.of(), clientOutput);
            clientCompiler.resolve();
            clientCompiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {
                        clientOutput.toUri().toURL(), libraryOutput.toUri().toURL()
                    },
                    ClassLoader.getPlatformClassLoader())) {
                final var generated = loader.loadClass(programName);
                assertEquals(
                        "1970-01-01T00:00:00.000000001Z",
                        generated.getMethod("timestampText").invoke(null));
                assertTrue((Boolean) generated.getMethod("fixedClockWorks").invoke(null));
                assertEquals(1000000000L, generated.getMethod("elapsedNanos").invoke(null));
            }
        } finally {
            Files.deleteIfExists(indexPath);
            deleteTree(clientOutput);
            deleteTree(libraryOutput);
        }
    }

    private static CompilationUnit parse(final String sourceName, final String source) {
        return Parser.of(Scanner.from(source, sourceName).scanTokens()).parseCompilationUnit(sourceName);
    }

    private static void deleteTree(final Path path) throws Exception {
        if (!Files.exists(path)) return;
        try (final var paths = Files.walk(path)) {
            for (final var entry :
                    paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(entry);
            }
        }
    }
}
