package com.maruseron.zeron.compile;

import com.maruseron.zeron.CompiledStandardLibraryFixture;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.scan.Scanner;

import org.junit.Test;

import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/// ZEP-0197 stages 1-4 validation: one-shot Stream lifecycle, conformance removal, witness dispatch,
/// and the extension module.
public final class Zep0197AcceptanceTest {
    private static final String LIFECYCLE_SOURCE = """
            package %s;
            import zeron.collections.Stream;
            import zeron.collections.Stream.*;

            public fn reuse(): Int {
                let stream = Stream<Int>.of(1);
                let alias = stream;
                alias.count();
                return stream.count();
            }

            public fn afterClose(): Int {
                let stream = Stream<Int>.of(1);
                stream.close();
                return stream.count();
            }

            public fn nested(): Int {
                let stream = Stream<Int>.of(1, 2);
                let alias = stream;
                stream.forEach(value -> {
                    alias.count();
                });
                return 0;
            }
            """;

    private static final String CLOSE_SOURCE = """
            package %s;
            import zeron.collections.Iterable;
            import zeron.collections.Iterator;
            import zeron.collections.Step;
            import zeron.collections.Stream;
            import zeron.collections.Stream.*;
            import zeron.resource.DisposeFailure;

            public effect Abort {
                public property amount: Int;
            }

            class Probe is Iterable<Int> {
                state: &Array<Int>;
                public constructor new;

                public iterator(): &Iterator<Int> {
                    let state = this.state;
                    return object: Iterator<Int> {
                        current: Int = 0;

                        public scoped mut next(): Step<Int> {
                            if (this.current >= 3) return Step<Int>.Done();
                            this.current = this.current + 1;
                            return Step.Yield(this.current);
                        }

                        public scoped mut close(): Unit {
                            state[0] = state[0] + 1;
                        }
                    };
                }
            }

            public fn closedAbandoned(): Int {
                let state: &Array<Int> = [0];
                let stream = Stream<Int>.from(Probe.new(state));
                stream.close();
                return state[0] * 10;
            }

            public fn normalExit(): Int {
                let state: &Array<Int> = [0];
                let stream = Stream<Int>.from(Probe.new(state));
                let total = stream.fold(0, (sum, value) -> sum + value);
                return total * 100 + state[0];
            }

            public fn shortCircuitExit(): Int {
                let state: &Array<Int> = [0];
                let stream = Stream<Int>.from(Probe.new(state));
                let found = stream.any(value -> value == 1);
                let flag = if (found) then 1 else 0;
                return flag * 100 + state[0];
            }

            fn raiseInside(state: &Array<Int>): Int performs Abort {
                let stream = Stream<Int>.from(Probe.new(state));
                stream.forEach(value -> {
                    perform Abort.new(1);
                });
                return -1;
            }

            public fn raisedEffectExit(): Int {
                let state: &Array<Int> = [0];
                let handled: Int = handle (raiseInside(state)) with {
                    case Abort -> 1;
                };
                return handled * 100 + state[0];
            }

            public fn exceptionalExit(): Int {
                let state: &Array<Int> = [0];
                let stream = Stream<Int>.from(Probe.new(state));
                stream.forEach(value -> {
                    let values = [1];
                    let ignored = values[5];
                });
                return state[0];
            }

            class FailingCursor is Iterator<Int> {
                yielded: Boolean;
                public constructor new;

                public scoped mut next(): Step<Int> {
                    if (this.yielded) return Step<Int>.Done();
                    this.yielded = true;
                    return Step.Yield(1);
                }

                public scoped mut close(): Unit = ();

                public scoped mut cancel(): Unit performs DisposeFailure {
                    perform DisposeFailure.new("cursor cleanup failed", null, []);
                }
            }

            class FailingSource is Iterable<Int> {
                public constructor new;
                public iterator(): &Iterator<Int> = FailingCursor.new(false);
            }

            fn disposeOpen(): Int performs DisposeFailure {
                let stream = Stream<Int>.from(FailingSource.new());
                stream.dispose();
                return 1;
            }

            public fn disposeReportsFailure(): Int =
                handle (disposeOpen()) with {
                    case DisposeFailure -> 2;
                };

            fn cancelOpen(): Int performs DisposeFailure {
                let stream = Stream<Int>.from(FailingSource.new());
                stream.cancel();
                return 1;
            }

            public fn cancelReportsFailure(): Int =
                handle (cancelOpen()) with {
                    case DisposeFailure -> 2;
                };
            """;

    private static final String DISPATCH_SOURCE = """
            package %s;
            import zeron.collections.ArrayList;
            import zeron.collections.Collector;
            import zeron.collections.Iterable;
            import zeron.collections.Stream;
            import zeron.collections.Stream.*;
            import zeron.lang.Option;

            class Calls {
                value: Int;
                public constructor new;

                public mut record(item: Int): Int {
                    this.value = this.value + 1;
                    return item;
                }

                public read(): Int = this.value;
            }

            public fn witnessOperations(): Int {
                let mappedFiltered = Stream<Int>.of(1, 2, 3, 4)
                    .map(value -> value * 2)
                    .filter(value -> value > 4)
                    .fold(0, (sum, value) -> sum + value);
                let mapFiltered = Stream<Int>.of(1, 2, 3)
                    .mapFilter(value -> if (value == 2)
                        then Option.Some(value * 10)
                        else Option.None<Int>())
                    .fold(0, (sum, value) -> sum + value);
                let compacted = Stream<Option<Int>>.of(
                        Option.Some(1), Option.None<Int>(), Option.Some(2))
                    .compact()
                    .fold(0, (sum, value) -> sum + value);
                let bound = Stream<Int>.of(1, 2)
                    .flatMap(value -> Stream<Int>.of(value, value + 10))
                    .fold(0, (sum, value) -> sum + value);
                return mappedFiltered * 10000 + mapFiltered * 100 + compacted * 10 + bound;
            }

            fn expand(value: Int): Iterable<Int> = ArrayList<Int>.of(value, value + 10);

            public fn pipelineExtensions(): Int {
                let flat = Stream<Int>.of(1, 2)
                    .flatMapIterable(expand)
                    .fold(0, (sum, value) -> sum + value);
                let whileOps = Stream<Int>.of(1, 2, 3, 4, 5, 6)
                    .dropWhile(value -> value < 3)
                    .takeWhile(value -> value < 6)
                    .drop(1)
                    .take(2)
                    .fold(0, (sum, value) -> sum + value);
                let sorted = Stream<Int>.of(5, 1, 4, 2, 3)
                    .sortedBy((left, right) -> left.compareTo(right))
                    .toList();
                let first = sorted.at(0).getOr(0);
                let last = sorted.at(sorted.size - 1).getOr(0);
                return flat * 1000 + whileOps * 100 + first * 10 + last;
            }

            public fn terminalExtensions(): String {
                let calls = Calls.new(0);
                Stream<Int>.of(1, 2, 3).forEach(value -> {
                    calls.record(value);
                });
                let folded = Stream<Int>.of(1, 2, 3)
                    .fold(0, (sum, value) -> sum + value);
                let collected = Stream<Int>.of(1, 2, 3)
                    .collect(0, (sum, value) -> sum + value, total -> total * 2);
                let collectedWith = Stream<Int>.of(1, 2, 3)
                    .collectWith(Collector.summing<Int>());
                let any = Stream<Int>.of(1, 2).any(value -> value == 2);
                let all = Stream<Int>.of(1, 2).all(value -> value > 0);
                let count = Stream<Int>.of(1, 2, 3).count();
                let empty = Stream<Int>.of().isEmpty();
                let anyFlag = if (any) then 1 else 0;
                let allFlag = if (all) then 1 else 0;
                let emptyFlag = if (empty) then 1 else 0;
                return calls.read().toString() + ":" + folded.toString()
                    + ":" + collected.toString() + ":" + collectedWith.toString()
                    + ":" + anyFlag.toString() + ":" + allFlag.toString()
                    + ":" + count.toString() + ":" + emptyFlag.toString();
            }

            public fn laziness(): Int {
                let calls = Calls.new(0);
                let stream = Stream<Int>.of(1, 2, 3)
                    .map(value -> calls.record(value));
                let before = calls.read();
                let first = stream.take(1).fold(0, (sum, value) -> sum + value);
                return before * 100 + first * 10 + calls.read();
            }
            """;

    @Test
    public void oneShotCollectorsPanicAfterFinish() throws Exception {
        final var packageName = uniquePackage("zep0197Collector");
        final var source = """
                package %s;
                import zeron.collections.Collector;
                import zeron.collections.Stream;
                import zeron.collections.Stream.*;
                import zeron.lang.JoinerConfig;
                import zeron.lang.StringJoiner;

                public fn reuseCollector(): Int {
                    let collector = Collector.toConsList<Int>();
                    let first = Stream<Int>.of(1).collectWith(collector);
                    return Stream<Int>.of(2).collectWith(collector).count() + first.count();
                }

                public fn reuseJoiner(): String {
                    let config = JoinerConfig.new();
                    config.separator = ",";
                    let joiner = StringJoiner.fromConfig(config);
                    let first = Stream<Int>.of(1).map(value -> value.toString())
                        .collectWith(joiner);
                    return first + Stream<Int>.of(2).map(value -> value.toString())
                        .collectWith(joiner);
                }
                """.formatted(packageName);
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-zep0197-");
        try {
            final var main = compileAndLoad(packageName, source, output);
            assertPanicMessage(main, "reuseCollector", "A collector is already finished.");
            assertPanicMessage(main, "reuseJoiner", "A collector is already finished.");
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void lifecycleStateMisuseIsRejectedStatically() throws Exception {
        final var packageName = uniquePackage("zep0197Life");
        final var errors = resolveErrors(packageName, LIFECYCLE_SOURCE.formatted(packageName));
        assertTrue(errors.toString(), errors.stream().anyMatch(message -> message.contains("already consumed")));
        assertTrue(
                errors.toString(),
                errors.stream()
                        .anyMatch(message ->
                                message.contains("captured by a lambda") || message.contains("already consumed")));
    }

    /// ZEP-0197 stage 7: extension operators consume the binding; a second terminal or pipeline call
    /// is rejected by the moved bit before the runtime backstop is reached. `isClosed` borrows.
    @Test
    public void onceSurfaceRejectsSecondUseAndBorrowInspectionDoesNotConsume() throws Exception {
        final var packageName = uniquePackage("zep0197Once");
        final var source = """
                package %s;
                import zeron.collections.Stream;
                import zeron.collections.Stream.*;

                public fn allowed(): Int {
                    let stream = Stream<Int>.of(1, 2, 3);
                    let inspected = stream.isClosed();
                    let filtered = stream.filter(value -> value > 1)
                        .map(value -> value * 2)
                        .toList();
                    let flag = if (inspected) then 1 else 0;
                    return flag * 100 + filtered.size;
                }

                public fn reused(): Int {
                    let stream = Stream<Int>.of(1);
                    stream.count();
                    return stream.count();
                }

                public fn pipelineReuse(): Stream<Int> {
                    let stream = Stream<Int>.of(1);
                    let first = stream.take(1);
                    let second = stream.take(1);
                    return first;
                }

                public fn borrowThenTerminal(stream: once Stream<Int>): Int =
                    if (stream.isClosed()) then -1 else stream.count();
                """.formatted(packageName);
        assertTrue(
                resolveErrors(packageName, source).stream().anyMatch(message -> message.contains("already consumed")));
        final var dependencySource = """
                package %s;
                import zeron.collections.Stream;
                import zeron.collections.Stream.*;

                public fn allowed(): Int {
                    let stream = Stream<Int>.of(1, 2, 3);
                    let inspected = stream.isClosed();
                    let filtered = stream.filter(value -> value > 1)
                        .map(value -> value * 2)
                        .toList();
                    let flag = if (inspected) then 1 else 0;
                    return flag * 100 + filtered.size;
                }

                fn consumeOnce(stream: once Stream<Int>): Int =
                    if (stream.isClosed()) then -1 else stream.count();

                public fn borrowed(): Int {
                    let stream = Stream<Int>.of(1, 2, 3);
                    return consumeOnce(stream);
                }
                """.formatted(packageName);
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-zep0197-");
        try {
            final var main = compileAndLoad(packageName, dependencySource, output);
            assertEquals(2, invoke(main, "allowed"));
            assertEquals(3, invoke(main, "borrowed"));
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void closeIsEffectFreeAndTerminalsCloseOnEveryExit() throws Exception {
        final var packageName = uniquePackage("zep0197Close");
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-zep0197-");
        try {
            final var main = compileAndLoad(packageName, CLOSE_SOURCE.formatted(packageName), output);
            assertEquals(10, invoke(main, "closedAbandoned"));
            assertEquals(601, invoke(main, "normalExit"));
            assertEquals(101, invoke(main, "shortCircuitExit"));
            assertEquals(101, invoke(main, "raisedEffectExit"));
            final var failure = assertThrows(
                    InvocationTargetException.class,
                    () -> main.getMethod("exceptionalExit").invoke(null));
            assertTrue(String.valueOf(failure.getCause()), failure.getCause() instanceof IndexOutOfBoundsException);
            assertEquals(2, invoke(main, "disposeReportsFailure"));
            assertEquals(2, invoke(main, "cancelReportsFailure"));
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void witnessesAndExtensionsDispatchAndStayLazy() throws Exception {
        final var packageName = uniquePackage("zep0197Dispatch");
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-zep0197-");
        try {
            final var main = compileAndLoad(packageName, DISPATCH_SOURCE.formatted(packageName), output);
            assertEquals(142056, invoke(main, "witnessOperations"));
            assertEquals(26915, invoke(main, "pipelineExtensions"));
            assertEquals(
                    "3:6:12:6:1:1:3:1", main.getMethod("terminalExtensions").invoke(null));
            assertEquals(11, invoke(main, "laziness"));
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void effectfulLazyCallbacksAreRejected() throws Exception {
        final var packageName = uniquePackage("zep0197Effects");
        final var source = """
                package %s;
                import zeron.collections.Stream;

                public effect Touch {
                    public property amount: Int;
                }

                fn bad(): Stream<Int> {
                    let stream = Stream<Int>.of(1);
                    return stream.map(value -> {
                        perform Touch.new(value);
                        return value;
                    });
                }
                """.formatted(packageName);
        final var errors = resolveErrors(packageName, source);
        assertFalse(errors.isEmpty());
        assertTrue(
                errors.toString(),
                errors.stream()
                        .anyMatch(message -> message.contains("Touch")
                                || message.contains("performs")
                                || message.contains("effect")));
    }

    @Test
    public void foldableStreamAndForOverStreamAreRejected() throws Exception {
        final var foldablePackage = uniquePackage("zep0197Foldable");
        final var foldableSource = """
                package %s;
                import zeron.collections.Stream;
                import zeron.control.Foldable;

                fn bad<F<_>: Foldable<F>>(value: F<Int>): Int =
                    value.foldLeft(0, (sum, item) -> sum + item);

                public fn use(): Int = bad<Stream<_>>(Stream<Int>.of(1, 2));
                """.formatted(foldablePackage);
        final var foldableErrors = resolveErrors(foldablePackage, foldableSource);
        assertFalse(foldableErrors.isEmpty());
        assertTrue(
                foldableErrors.toString(),
                foldableErrors.stream()
                        .anyMatch(message -> message.contains("Foldable") || message.contains("Stream")));

        final var forPackage = uniquePackage("zep0197For");
        final var forSource = """
                package %s;
                import zeron.collections.Stream;

                public fn bad(): Int {
                    let mut total = 0;
                    for (let value in Stream<Int>.of(1, 2)) total = total + value;
                    return total;
                }
                """.formatted(forPackage);
        final var forErrors = resolveErrors(forPackage, forSource);
        assertFalse(forErrors.isEmpty());
        assertTrue(
                forErrors.toString(),
                forErrors.stream().anyMatch(message -> message.contains("Iterable") || message.contains("Stream")));

        final var importPackage = uniquePackage("zep0197Import");
        final var importSource = """
                package %s;
                import zeron.collections.Stream;

                public fn bad(): Int = Stream<Int>.of(1, 2).count();
                """.formatted(importPackage);
        final var importErrors = resolveErrors(importPackage, importSource);
        assertFalse(importErrors.isEmpty());
        assertTrue(importErrors.toString(), importErrors.stream().anyMatch(message -> message.contains("count")));
    }

    private static void assertPanicMessage(final Class<?> main, final String method, final String expectedMessage) {
        final var failure = assertThrows(
                InvocationTargetException.class, () -> main.getMethod(method).invoke(null));
        assertNotNull(failure.getCause());
        assertTrue(String.valueOf(failure.getCause()), failure.getCause() instanceof IllegalStateException);
        assertEquals(expectedMessage, failure.getCause().getMessage());
    }

    private static int invoke(final Class<?> main, final String method) throws Exception {
        return (Integer) main.getMethod(method).invoke(null);
    }

    private static Class<?> compileAndLoad(final String packageName, final String source, final Path output)
            throws Exception {
        final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                List.of(parse(source)), packageName + ".Main", packageName, List.of(), true, List.of(), output);
        final var resolution = compiler.resolveWithDiagnostics();
        assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());
        final var compilation = compiler.compileWithDiagnostics();
        assertTrue(compilation.diagnostics().toString(), compilation.successful());
        final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                new URL[] {output.toUri().toURL()}, Zep0197AcceptanceTest.class.getClassLoader());
        return Class.forName(packageName + ".Main", true, loader);
    }

    private static List<String> resolveErrors(final String packageName, final String source) throws Exception {
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-zep0197-");
        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(parse(source)), packageName + ".Main", packageName, List.of(), true, List.of(), output);
            return compiler.resolveWithDiagnostics().errors().stream()
                    .map(error -> error.message())
                    .toList();
        } finally {
            try {
                deleteTree(output);
            } catch (final Exception ignored) {
                // Best-effort test directory cleanup.
            }
        }
    }

    private static CompilationUnit parse(final String source) {
        final var result =
                Parser.of(Scanner.from(source, "Main.zn").scanTokens()).parseCompilationUnitWithDiagnostics("Main.zn");
        if (!result.diagnostics().isEmpty()) {
            throw new AssertionError(result.diagnostics().toString());
        }
        return result.compilationUnit();
    }

    private static String uniquePackage(final String prefix) {
        return prefix + UUID.randomUUID().toString().replace("-", "");
    }

    private static void deleteTree(final Path path) throws Exception {
        if (!Files.exists(path)) return;
        try (final var paths = Files.walk(path)) {
            for (final var entry : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(entry);
            }
        }
    }
}
