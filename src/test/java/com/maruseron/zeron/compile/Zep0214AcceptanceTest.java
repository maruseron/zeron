package com.maruseron.zeron.compile;

import com.maruseron.zeron.CompiledStandardLibraryFixture;
import com.maruseron.zeron.TestPaths;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.ast.StandardLibrary;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.scan.Scanner;

import org.junit.Test;

import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/// ZEP-0214 acceptance validation for the 1.0 resource-management contract.
public final class Zep0214AcceptanceTest {
    @Test
    public void disposeFailureFieldsSuppressionPrecedenceAndUncheckedDisposal() throws Exception {
        final var packageName =
                "resourceContract" + UUID.randomUUID().toString().replace("-", "");
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-resource-contract-");
        final var unit = parse("Main.zn", """
                package %s;
                import zeron.resource.Disposable;
                import zeron.resource.DisposeFailure;
                public effect BodyFailure {
                    public property code: Int;
                }

                class FieldResource is Disposable {
                    public constructor new;
                    public scoped mut dispose(): Unit performs DisposeFailure {
                        perform DisposeFailure.new("cause", "body", []);
                    }
                }

                fn raiseFields(): Int performs DisposeFailure {
                    using (let resource: &FieldResource = FieldResource.new()) {}
                    return 0;
                }

                public fn caughtCause(): Any? =
                    handle (raiseFields()) with {
                        case DisposeFailure as failure -> failure.cause;
                    };
                public fn caughtBodyFailure(): Any? =
                    handle (raiseFields()) with {
                        case DisposeFailure as failure -> failure.bodyFailure;
                    };
                public fn caughtSuppressedLength(): Int =
                    handle (raiseFields()) with {
                        case DisposeFailure as failure -> failure.suppressed.length;
                    };

                class OrderedFailingResource is Disposable {
                    state: &Array<Int>;
                    id: Int;
                    public constructor new;
                    public scoped mut dispose(): Unit performs DisposeFailure {
                        this.state[1 + this.state[0]] = this.id;
                        this.state[0] = this.state[0] + 1;
                        perform DisposeFailure.new(this.id, null, []);
                    }
                }

                fn cleanupFails(state: &Array<Int>): Array<Any?> performs DisposeFailure {
                    using (
                        let first: &OrderedFailingResource =
                            OrderedFailingResource.new(state, 1),
                        let second: &OrderedFailingResource =
                            OrderedFailingResource.new(state, 2),
                        let third: &OrderedFailingResource =
                            OrderedFailingResource.new(state, 3)
                    ) {}
                    return [];
                }

                public fn firstCleanupCause(state: &Array<Int>): Any? =
                    handle (cleanupFails(state)) with {
                        case DisposeFailure as failure -> failure.cause;
                    };
                public fn suppressedAfterFirst(state: &Array<Int>): Array<Any?> =
                    handle (cleanupFails(state)) with {
                        case DisposeFailure with suppressed as failures -> failures;
                    };

                class NestedFieldResource is Disposable {
                    values: Array<Any?>;
                    public constructor new;
                    public scoped mut dispose(): Unit performs DisposeFailure {
                        perform DisposeFailure.new(null, null, this.values);
                    }
                }

                fn raiseNested(values: Array<Any?>): Array<Any?> performs DisposeFailure {
                    using (let resource: &NestedFieldResource =
                        NestedFieldResource.new(values)) {}
                    return [];
                }

                public fn retainedSuppressedField(state: &Array<Int>): Array<Any?> =
                    handle (cleanupFails(state)) with {
                        case DisposeFailure with suppressed as failures ->
                            handle (raiseNested(failures)) with {
                                case DisposeFailure as nested -> nested.suppressed;
                            };
                    };

                fn bodyFails(state: &Array<Int>): Int performs BodyFailure, DisposeFailure {
                    using (
                        let first: &OrderedFailingResource =
                            OrderedFailingResource.new(state, 1),
                        let second: &OrderedFailingResource =
                            OrderedFailingResource.new(state, 2)
                    ) {
                        perform BodyFailure.new(99);
                    }
                    return 0;
                }

                public fn bodyRemainsPrimary(state: &Array<Int>): Int =
                    handle (bodyFails(state)) with {
                        case BodyFailure as failure with suppressed as failures ->
                            failure.code * 100 + failures.length;
                        case DisposeFailure -> -1;
                    };

                class UncheckedDispose is Disposable {
                    public constructor new;
                    public scoped mut dispose(): Unit performs DisposeFailure {
                        let values = [1];
                        let ignored = values[5];
                    }
                }

                public fn uncheckedDisposal(): Int performs DisposeFailure {
                    using (let resource: &UncheckedDispose = UncheckedDispose.new()) {}
                    return 0;
                }

                fn uncheckedWhileBodyFails(): Int performs BodyFailure, DisposeFailure {
                    using (let resource: &UncheckedDispose = UncheckedDispose.new()) {
                        perform BodyFailure.new(7);
                    }
                    return 0;
                }

                public fn bodyEffectWithUncheckedCleanup(): Int =
                    handle (uncheckedWhileBodyFails()) with {
                        case BodyFailure as failure with suppressed as failures ->
                            failure.code * 100 + failures.length;
                        case DisposeFailure -> -1;
                    };
                """.formatted(packageName));

        try {
            final var compiler = compiler(unit, packageName, output);
            compiler.resolve();
            compiler.compile();

            try (final var loader = loader(output)) {
                final var main = loader.loadClass(packageName + ".Main");
                assertEquals("cause", main.getMethod("caughtCause").invoke(null));
                assertEquals("body", main.getMethod("caughtBodyFailure").invoke(null));
                assertEquals(0, main.getMethod("caughtSuppressedLength").invoke(null));

                final var firstState = new Integer[] {0, 0, 0, 0};
                assertEquals(
                        3, main.getMethod("firstCleanupCause", Object[].class).invoke(null, (Object) firstState));
                assertArrayEquals(new Integer[] {3, 3, 2, 1}, firstState);

                final var suppressedState = new Integer[] {0, 0, 0, 0};
                final var suppressed = (Object[])
                        main.getMethod("suppressedAfterFirst", Object[].class).invoke(null, (Object) suppressedState);
                assertArrayEquals(new Integer[] {3, 3, 2, 1}, suppressedState);
                assertEffectCauses(suppressed, 2, 1);

                final var relayState = new Integer[] {0, 0, 0, 0};
                final var relayed = (Object[]) main.getMethod("retainedSuppressedField", Object[].class)
                        .invoke(null, (Object) relayState);
                assertEffectCauses(relayed, 2, 1);

                final var bodyState = new Integer[] {0, 0, 0};
                assertEquals(
                        9902,
                        main.getMethod("bodyRemainsPrimary", Object[].class).invoke(null, (Object) bodyState));
                assertArrayEquals(new Integer[] {2, 2, 1}, bodyState);

                try {
                    main.getMethod("uncheckedDisposal").invoke(null);
                    throw new AssertionError("Unchecked disposal should propagate unchanged.");
                } catch (final InvocationTargetException exception) {
                    final var cause = exception.getCause();
                    assertTrue(cause.toString(), cause instanceof IndexOutOfBoundsException);
                    assertFalse(
                            "Unchecked disposal must not become a DisposeFailure carrier.",
                            cause.getClass().getName().equals("zeron.runtime.RaisedEffect"));
                    assertEquals(0, cause.getSuppressed().length);
                }

                assertEquals(
                        701, main.getMethod("bodyEffectWithUncheckedCleanup").invoke(null));
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void disposeRejectsAwaitAndContinuationEntryButAllowsOrdinaryWork() throws Exception {
        final var packageName = "disposeContract" + UUID.randomUUID().toString().replace("-", "");
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-dispose-contract-");
        final var unit = parse("Main.zn", """
                package %s;
                import zeron.concurrent.Await;
                import zeron.concurrent.Completion;
                import zeron.resource.Disposable;
                import zeron.resource.DisposeFailure;
                public effect Ask<T> responds T {}

                public class DeclaresAwait is Disposable {
                    public constructor new;
                    public scoped mut dispose(): Unit performs DisposeFailure, Await {
                    }
                }
                public class PerformsAwait is Disposable {
                    pending: Completion;
                    public constructor new;
                    public scoped mut dispose(): Unit performs DisposeFailure {
                        perform Await.new(this.pending);
                    }
                }
                public class CapturesContinuation is Disposable {
                    public constructor new;
                    public scoped mut dispose(): Unit performs DisposeFailure {
                        handle (perform Ask<Int>()) with {
                            case Ask<Int>, k -> {
                                let resumed = k.resume(1);
                                yield resumed;
                            };
                        };
                    }
                }
                """.formatted(packageName));
        try {
            final var resolution = compiler(unit, packageName, output).resolveWithDiagnostics();
            final var errors = resolution.errors().toString();
            assertTrue(errors, errors.contains("cannot declare Await"));
            assertTrue(errors, errors.contains("cannot perform Await"));
            assertTrue(errors, errors.contains("cannot install a handler that captures a continuation"));
        } finally {
            deleteTree(output);
        }

        final var ordinaryPackage =
                "disposeOrdinary" + UUID.randomUUID().toString().replace("-", "");
        final var ordinaryOutput = Files.createTempDirectory(Path.of("target"), "zeron-dispose-ordinary-");
        final var ordinary = parse("Main.zn", """
                package %s;
                import zeron.resource.Disposable;
                import java.lang.Thread;
                import zeron.resource.DisposeFailure;
                public class OrdinaryDispose is Disposable {
                    public constructor new;
                    public scoped mut dispose(): Unit performs DisposeFailure {
                        unsafe Thread.sleep(0L);
                    }
                }
                """.formatted(ordinaryPackage));
        try {
            final var resolution =
                    compiler(ordinary, ordinaryPackage, ordinaryOutput).resolveWithDiagnostics();
            assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());
        } finally {
            deleteTree(ordinaryOutput);
        }
    }

    @Test
    public void resourceBlockRejectsReceiverEscapeCaptureAndNonInlineLambda() throws Exception {
        final var packageName = "escapeContract" + UUID.randomUUID().toString().replace("-", "");
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-escape-contract-");
        final var returnEscape = parse("Main.zn", """
                package %s;
                class Handle {
                    public constructor new;
                    public scoped fn size(): Long = 1L;
                }
                fn open<T>(target: &Handle, body: (scoped &Handle).() -> T): T = target.body();
                public fn leak(target: &Handle): Handle =
                    open(target) { this };
                public fn capture(target: &Handle): (() -> Long) =
                    open(target) { () -> this.size() };
                public fn deferred(target: &Handle): Long {
                    let work: (scoped &Handle).() -> Long = () -> 1L;
                    return open(target, work);
                }
                """.formatted(packageName));
        try {
            final var resolution = compiler(returnEscape, packageName, output).resolveWithDiagnostics();
            final var errors = resolution.errors().toString();
            assertTrue(errors, errors.contains("escapes through the return type"));
            assertTrue(errors, errors.contains("cannot be captured by a nested lambda"));
            assertTrue(errors, errors.contains("must be written inline at the call site"));
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void structuredConcurrencyJoinsAndCancelsTasks() throws Exception {
        final var packageName =
                "concurrencyContract" + UUID.randomUUID().toString().replace("-", "");
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-concurrency-contract-");
        final var unit = parse("Main.zn", """
                package %s;
                import java.lang.Thread;
                import zeron.concurrent.ConcurrentScope;
                import zeron.resource.Disposable;
                import zeron.resource.DisposeFailure;
                class Cleanup is Disposable {
                    state: &Array<Int>;
                    public constructor new;
                    public scoped mut dispose(): Unit performs DisposeFailure {
                        this.state[0] = this.state[0] + 1;
                    }
                }
                fn cancellableTask(state: &Array<Int>): Int performs DisposeFailure {
                    using (let cleanup: &Cleanup = Cleanup.new(state)) {
                        state[1] = 1;
                        while (not unsafe Thread.currentThread()!!.isInterrupted()) {
                            // Wait for cancellation.
                        }
                    }
                    return 0;
                }
                public fn joinsAtClose(state: &Array<Int>): Int performs DisposeFailure {
                    using (let scope = ConcurrentScope.open()) {
                        let task = scope.start(() -> {
                            state[0] = 7;
                            return 0;
                        });
                    }
                    return state[0];
                }
                public fn cancellationRunsCleanup(state: &Array<Int>): Int performs DisposeFailure {
                    using (let scope = ConcurrentScope.open()) {
                        let task = scope.start(() -> cancellableTask(state));
                        while (state[1] == 0) {
                            // Wait until the task has started.
                        }
                        scope.cancel();
                        scope.join();
                        return state[0];
                    }
                }
                """.formatted(packageName));
        try {
            final var compiler = compiler(unit, packageName, output);
            compiler.resolve();
            compiler.compile();

            try (final var loader = loader(output)) {
                final var main = loader.loadClass(packageName + ".Main");
                final var joinState = new Integer[] {0};
                assertEquals(7, main.getMethod("joinsAtClose", Object[].class).invoke(null, (Object) joinState));
                final var cancelState = new Integer[] {0, 0};
                assertEquals(
                        1,
                        main.getMethod("cancellationRunsCleanup", Object[].class)
                                .invoke(null, (Object) cancelState));
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void standardLibraryCoverageChecklistMatchesBundledSourcesAndPaths() throws Exception {
        final var units = StandardLibrary.bundledUnits();
        final var contracts = new ArrayList<Stmt.ContractDecl>();
        for (final var unit : units) {
            collectTopLevel(unit.declarations(), contracts);
        }
        final var conformingContracts = new HashSet<String>();
        conformingContracts.add("Disposable");
        var changed = true;
        while (changed) {
            changed = false;
            for (final var contract : contracts) {
                final var name = simpleName(contract.name().lexeme());
                if (conformingContracts.contains(name)) continue;
                final var requiresDisposable = contract.requiredContracts().stream()
                        .anyMatch(use -> referencesAny(use.name().lexeme(), conformingContracts));
                if (requiresDisposable) {
                    conformingContracts.add(name);
                    changed = true;
                }
            }
        }

        final var publicResources = new TreeSet<String>();
        final var internalResources = new TreeSet<String>();
        for (final var unit : units) {
            final var declarations = new ArrayList<Stmt>();
            unwrap(unit.declarations(), declarations);
            for (final var declaration : declarations) {
                if (declaration instanceof Stmt.ClassDecl cls) {
                    final var conforms = cls.contractUses().stream()
                                    .anyMatch(use -> referencesAny(use.name().lexeme(), conformingContracts))
                            || cls.derivedContracts().stream()
                                    .anyMatch(token -> referencesAny(token.lexeme(), conformingContracts))
                            || cls.higherKindedContractUses().stream()
                                    .anyMatch(use -> referencesAny(use.name().lexeme(), conformingContracts));
                    if (!conforms) continue;
                    (cls.isPublic() ? publicResources : internalResources)
                            .add(simpleName(cls.name().lexeme()));
                } else if (declaration instanceof Stmt.ContractDecl contract
                        && contract.isPublic()
                        && !simpleName(contract.name().lexeme()).equals("Disposable")
                        && contract.requiredContracts().stream()
                                .anyMatch(use -> referencesAny(use.name().lexeme(), conformingContracts))) {
                    publicResources.add(simpleName(contract.name().lexeme()));
                }
            }
        }
        assertEquals(
                Set.of(
                        "ConcurrentBlock",
                        "ConsoleSink",
                        "FileByteReader",
                        "FileByteWriter",
                        "FilteredSink",
                        "ProcessByteReader",
                        "ProcessByteWriter",
                        "StreamCursorGuard"),
                internalResources);

        final var document =
                Files.readString(TestPaths.projectFile("guide", "26-resource-management.md"), StandardCharsets.UTF_8);
        for (final var internal : internalResources) {
            assertTrue(
                    "The guide must account for internal helper " + internal, document.contains("`" + internal + "`"));
        }
        final var checklist = parseChecklist(document);
        assertEquals(publicResources, new TreeSet<>(checklist.keySet()));

        final var expectedLifetimeTokens = Map.ofEntries(
                Map.entry("File", List.of("File.read", "File.from", "using")),
                Map.entry("TextReader", List.of("TextReader.open", "TextReader.fromReader", "openTextReader", "using")),
                Map.entry(
                        "TextWriter",
                        List.of(
                                "TextWriter.create",
                                "TextWriter.fromWriter",
                                "openTextWriter",
                                "openTextWriterMode",
                                "using")),
                Map.entry("HttpClient", List.of("HttpClient.use", "HttpClient.fromConfig", "using")),
                Map.entry("HttpResponse", List.of("HttpClient.send", "body()", "using")),
                Map.entry(
                        "HttpResponseBody", List.of("HttpResponseBody.from", "HttpResponse.body()", "Reader", "using")),
                Map.entry("Process", List.of("Command.start()", "Process.from", "using")),
                Map.entry(
                        "ConcurrentScope",
                        List.of("ConcurrentScope.open", "openManual", "openWith", "openManualWith", "using")),
                Map.entry("Stream", List.of("using", "close", "cancel", "dispose")),
                Map.entry("Reader", List.of("openReader", "using", "HttpResponse.body", "Process.standardOutput")),
                Map.entry("Writer", List.of("openWriter", "openWriterMode", "using", "Process.standardInput")),
                Map.entry("LogSink", List.of("LogSink.console", "minLevel", "using")));
        assertEquals(new TreeSet<>(expectedLifetimeTokens.keySet()), publicResources);
        for (final var entry : expectedLifetimeTokens.entrySet()) {
            final var row = checklist.get(entry.getKey());
            assertNotNull("Missing checklist row for " + entry.getKey(), row);
            for (final var token : entry.getValue()) {
                assertTrue(
                        entry.getKey() + " lifetime path must mention " + token + ": " + row.path(),
                        row.path().contains(token));
            }
            if (entry.getKey().equals("Reader")
                    || entry.getKey().equals("Writer")
                    || entry.getKey().equals("LogSink")) {
                assertTrue(row.kind(), row.kind().contains("Contract requiring"));
            } else {
                assertEquals("Class", row.kind());
            }
        }
    }

    @Test
    public void openResourceAtProcessExitIsNotDisposed() throws Exception {
        final var packageName = "exitContract" + UUID.randomUUID().toString().replace("-", "");
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-exit-contract-");
        final var unit = parse("Main.zn", """
                package %s;
                import java.lang.System;
                import zeron.process.exit;
                import zeron.resource.Disposable;
                import zeron.resource.DisposeFailure;
                class OpenAtExit is Disposable {
                    public constructor new;
                    public scoped mut dispose(): Unit performs DisposeFailure {
                        System.out?.println("DISPOSED");
                    }
                }
                public fn main(): Unit performs DisposeFailure {
                    using (let resource: &OpenAtExit = OpenAtExit.new()) {
                        System.out?.println("OPEN");
                        exit(0);
                    }
                }
                """.formatted(packageName));
        try {
            final var compiler = compiler(unit, packageName, output);
            compiler.resolve();
            compiler.compile();

            final var java = Path.of(
                    System.getProperty("java.home"),
                    "bin",
                    System.getProperty("os.name").toLowerCase().contains("win") ? "java.exe" : "java");
            final var classPath = output.toAbsolutePath().normalize()
                    + File.pathSeparator
                    + CompiledStandardLibraryFixture.classDirectory()
                    + File.pathSeparator
                    + System.getProperty("java.class.path");
            final var process = new ProcessBuilder(java.toString(), "-cp", classPath, packageName + ".Main")
                    .redirectErrorStream(true)
                    .start();
            final var completed = process.waitFor(60, TimeUnit.SECONDS);
            if (!completed) {
                process.destroyForcibly();
                throw new AssertionError("The generated exit process timed out.");
            }
            final var text = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertEquals(text, 0, process.exitValue());
            assertTrue(text, text.contains("OPEN"));
            assertFalse(
                    "Process exit must not dispose resources through a runtime shutdown hook: " + text,
                    text.contains("DISPOSED"));
        } finally {
            deleteTree(output);
        }
    }

    private record ChecklistRow(String kind, String path) {}

    private static Map<String, ChecklistRow> parseChecklist(final String document) {
        final var heading = document.indexOf("### Standard-library coverage checklist");
        assertTrue("Missing standard-library coverage checklist heading", heading >= 0);
        var section = document.substring(heading);
        final var nextHeading = section.indexOf("\n## ", 1);
        if (nextHeading >= 0) section = section.substring(0, nextHeading);
        final var rows = new LinkedHashMap<String, ChecklistRow>();
        for (final var line : section.split("\\R")) {
            final var trimmed = line.trim();
            if (!trimmed.startsWith("|")) continue;
            final var cells = trimmed.split("\\|", -1);
            if (cells.length < 5) continue;
            var name = cells[1].trim();
            final var kind = cells[2].trim();
            final var path = cells[3].trim();
            if (name.equals("Type or contract") || kind.startsWith("-")) continue;
            if (!name.startsWith("`") || !name.endsWith("`")) continue;
            name = name.substring(1, name.length() - 1);
            rows.put(name, new ChecklistRow(kind, path));
        }
        return rows;
    }

    private static void collectTopLevel(final List<Stmt> declarations, final List<Stmt.ContractDecl> contracts) {
        final var flattened = new ArrayList<Stmt>();
        unwrap(declarations, flattened);
        for (final var declaration : flattened) {
            if (declaration instanceof Stmt.ContractDecl contract) contracts.add(contract);
        }
    }

    private static void unwrap(final List<Stmt> declarations, final List<Stmt> destination) {
        for (final var declaration : declarations) {
            if (declaration instanceof Stmt.AnnotatedDeclaration annotated) {
                unwrap(List.of(annotated.declaration()), destination);
            } else if (declaration instanceof Stmt.Namespace namespace) {
                unwrap(namespace.members(), destination);
            } else {
                destination.add(declaration);
            }
        }
    }

    private static String simpleName(final String name) {
        final var separator = name.lastIndexOf('.');
        return separator < 0 ? name : name.substring(separator + 1);
    }

    private static boolean referencesAny(final String name, final Set<String> simpleNames) {
        final var simple = simpleName(name);
        for (final var candidate : simpleNames) {
            if (simple.equals(candidate)) return true;
        }
        return false;
    }

    private static void assertEffectCauses(final Object[] effects, final int... expected) {
        assertEquals(expected.length, effects.length);
        for (int index = 0; index < expected.length; index++) {
            try {
                final var cause =
                        effects[index].getClass().getMethod("$zeron$get$cause").invoke(effects[index]);
                assertEquals(Integer.valueOf(expected[index]), cause);
            } catch (final ReflectiveOperationException exception) {
                throw new AssertionError("Cannot read suppressed effect cause.", exception);
            }
        }
    }

    private static void assertArrayEquals(final Integer[] expected, final Integer[] actual) {
        assertEquals(List.of(expected), List.of(actual));
    }

    private static CompilationService compiler(
            final CompilationUnit unit, final String packageName, final Path output) {
        return CompiledStandardLibraryFixture.forCompilationUnits(
                List.of(unit), packageName + ".Main", packageName, List.of(), true, List.of(), output);
    }

    private static URLClassLoader loader(final Path output) throws Exception {
        return CompiledStandardLibraryFixture.urlClassLoader(
                new java.net.URL[] {output.toUri().toURL()}, Zep0214AcceptanceTest.class.getClassLoader());
    }

    private static CompilationUnit parse(final String sourceName, final String source) {
        return Parser.of(Scanner.from(source, sourceName).scanTokens()).parseCompilationUnit(sourceName);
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
