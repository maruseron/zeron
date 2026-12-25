package com.maruseron.zeron.analize;

import com.maruseron.zeron.CompiledStandardLibraryFixture;

import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.compile.CompilationService;
import com.maruseron.zeron.scan.Scanner;
import org.junit.Test;

import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class IndexingCapabilityTest {
    private static final String BOX = """
            import zeron.lang.Index;
            import zeron.lang.MutableIndex;
            import zeron.lang.indexingFailure;

            class Box {
                public property slots: &Array<Int>;
                public constructor new;
            }

            witness Index<Int, Int> for Box {
                fn fetch(key: Int): Int {
                    if (key < this.slots.length) return this.slots[key];
                    return indexingFailure<Int>(key.toString());
                }
            }

            witness MutableIndex<Int, Int> for Box {
                fn set(this: &Box, key: Int, value: Int): Unit {
                    if (key < this.slots.length) this.slots[key] = value;
                }
            }
            """;

    @Test
    public void readsAndWritesThroughIndexEvidence() throws Exception {
        final var className = "IndexingProgram" + UUID.randomUUID().toString().replace("-", "");
        final var source = BOX + """
                fn read(): Int {
                    let slots: &Array<Int> = [3];
                    return Box.new(slots)[0];
                }
                fn written(): Int {
                    let slots: &Array<Int> = [1];
                    let box: &Box = Box.new(slots);
                    box[0] = 9;
                    return box[0];
                }
                fn assignedValue(): Int {
                    let slots: &Array<Int> = [1];
                    let box: &Box = Box.new(slots);
                    let kept = box[0] = 7;
                    return kept;
                }
                """;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-indexing-");
        final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                List.of(unit(source)), className, "", List.of(), true, List.of(), output);
        final var resolution = compiler.resolveWithDiagnostics();
        assertTrue("resolution: " + resolution.errors(), resolution.errors().isEmpty());
        final var compilation = compiler.compileWithDiagnostics();
        assertTrue("compile: " + compilation.errors() + " warnings: " + compilation.warnings(),
                compilation.successful());
        try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                new java.net.URL[]{output.toUri().toURL()}, getClass().getClassLoader())) {
            final var generated = loader.loadClass(className);
            assertEquals(3, generated.getMethod("read").invoke(null));
            assertEquals(9, generated.getMethod("written").invoke(null));
            assertEquals(7, generated.getMethod("assignedValue").invoke(null));
        }
    }

    @Test
    public void missingKeysRaiseTheStandardIndexingFailure() throws Exception {
        final var className = "IndexingFailure" + UUID.randomUUID().toString().replace("-", "");
        final var source = BOX + """
                fn missing(): Int {
                    let slots: &Array<Int> = [1];
                    return Box.new(slots)[7];
                }
                """;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-indexing-");
        final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                List.of(unit(source)), className, "", List.of(), true, List.of(), output);
        compiler.resolve();
        compiler.compile();
        try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                new java.net.URL[]{output.toUri().toURL()}, getClass().getClassLoader())) {
            final var generated = loader.loadClass(className);
            final var failure = assertThrows(java.lang.reflect.InvocationTargetException.class,
                    () -> generated.getMethod("missing").invoke(null));
            assertTrue(failure.getCause().toString(),
                    failure.getCause() instanceof IndexOutOfBoundsException);
        }
    }

    @Test
    public void writesRequireMutableIndexEvidence() {
        final var error = assertThrows(ResolutionError.class, () -> resolve(
                BOX.replace("""
                        witness MutableIndex<Int, Int> for Box {
                            fn set(this: &Box, key: Int, value: Int): Unit {
                                if (key < this.slots.length) this.slots[key] = value;
                            }
                        }
                        """, "")
                        + "fn write(box: &Box): Unit { box[0] = 1; }\n"));
        assertTrue(error.getMessage(), error.getMessage().contains("MutableIndex"));
    }

    @Test
    public void writesRequireAMutableReceiver() {
        final var error = assertThrows(ResolutionError.class, () -> resolve(
                BOX + "fn write(box: Box): Unit { box[0] = 1; }\n"));
        assertTrue(error.getMessage(), error.getMessage().contains("mutable"));
    }

    @Test
    public void receiversWithoutIndexEvidenceRejectIndexing() {
        final var error = assertThrows(ResolutionError.class, () -> resolve("""
                class Plain { public constructor new; }
                fn read(plain: Plain): Plain = plain[0];
                """));
        assertTrue(error.getMessage(), error.getMessage().contains("Index"));
    }

    @Test
    public void contractTypedReceiversNeedAnIndexingBound() {
        final var error = assertThrows(ResolutionError.class, () -> resolve("""
                import zeron.lang.Index;
                fn read<K, V>(index: Index<K, V>, key: K): V = index[key];
                """));
        assertTrue(error.getMessage(), error.getMessage().contains("Index"));
    }

    @Test
    public void intrinsicArraysKeepTheirIntrinsicIndexing() {
        resolve("""
                fn read(values: Array<Int>): Int = values[0];
                fn write(values: &Array<Int>): Unit { values[0] = 1; }
                """);
    }

    private static void resolve(final String source) {
        CompiledStandardLibraryFixture.forCompilationUnits(List.of(unit(source)), "app.Main", "app").resolve();
    }

    private static CompilationUnit unit(final String source) {
        return Parser.of(Scanner.from(source).scanTokens()).parseCompilationUnit("Main.zn");
    }
}
