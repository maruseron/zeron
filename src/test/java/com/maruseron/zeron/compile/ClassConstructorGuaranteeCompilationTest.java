package com.maruseron.zeron.compile;

import com.maruseron.zeron.CompiledStandardLibraryFixture;

import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.scan.Scanner;
import org.junit.Test;

import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;

/// ZEP-0259: class-level constructor result guarantees keep ordinary runtime descriptors.
public final class ClassConstructorGuaranteeCompilationTest {
    @Test
    public void compiledGuaranteedClassesConstructAndExecuteOrdinarily() throws Exception {
        final var packageName = "classGuarantees"
                + UUID.randomUUID().toString().replace("-", "");
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-class-guarantee-");
        final var unit = parse("Main.zn", """
                package %s;
                public once class Stream {
                    value: Int;
                    public constructor new;
                    public constructor of(value: Int) = Stream.new(value);
                    public borrow fn read(): Int = this.value;
                }
                public scoped class Box<T admits scoped> {
                    item: T;
                    public constructor new;
                    public borrow fn get(): T = this.item;
                }
                public contract ScopedView<T admits scoped> {
                    borrow fn size(): Int;
                    scoped fn size(): Int;
                }
                public scoped once class OnceView<T admits scoped> is ScopedView<T> {
                    source: Box<T>;
                    offset: Int;
                    private constructor new;
                    public constructor from(source: Box<scoped T>, offset: Int) =
                        OnceView<T>.new(source, offset);
                    public borrow fn size(): Int = this.offset;
                }
                public fn run(): Int {
                    let stream = Stream.of(4);
                    let box = Box<Int>.new(7);
                    let view = OnceView.from(box, box.get());
                    return stream.read() * 10 + view.size();
                }
                """.formatted(packageName));
        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(List.of(unit),
                    packageName + ".Main", packageName, List.of(), true, List.of(), output);
            compiler.resolve();
            compiler.compile();

            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(new java.net.URL[]{output.toUri().toURL()},
                    getClass().getClassLoader())) {
                final var main = loader.loadClass(packageName + ".Main");
                assertEquals(Integer.valueOf(47), main.getMethod("run").invoke(null));
            }
        } finally {
            deleteTree(output);
        }
    }

    private static CompilationUnit parse(final String sourcePath, final String source) {
        return Parser.of(Scanner.from(source, sourcePath).scanTokens())
                .parseCompilationUnit(sourcePath);
    }

    private static void deleteTree(final Path path) throws Exception {
        if (!Files.exists(path)) return;
        try (final var paths = Files.walk(path)) {
            for (final var item : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(item);
            }
        }
    }
}
