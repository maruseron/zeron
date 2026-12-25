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

/// ZEP-0252: qualified constructors keep the ordinary runtime construction descriptor.
public final class QualifiedConstructorCompilationTest {
    @Test
    public void compiledQualifiedConstructorsConstructOrdinaryObjects() throws Exception {
        final var packageName = "qualifiedConstructors"
                + UUID.randomUUID().toString().replace("-", "");
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-qualified-");
        final var unit = parse("Main.zn", """
                package %s;
                public class Token {
                    value: Int;
                    private constructor new;
                    public once constructor of(value: Int) = Token.new(value);
                    public borrow fn read(): Int = this.value;
                }
                public class Stream {
                    value: Int;
                    public once constructor new;
                    public once constructor of(value: Int) = Stream.new(value);
                    public borrow fn read(): Int = this.value;
                }
                public fn run(): Int {
                    let token = Token.of(4);
                    let stream = Stream.of(5);
                    return token.read() * 10 + stream.read();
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
                assertEquals(Integer.valueOf(45), main.getMethod("run").invoke(null));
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
