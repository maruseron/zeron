package com.maruseron.zeron.compile;

import com.maruseron.zeron.TestPaths;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.scan.Scanner;
import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;

/// Manual ZEP-0198 size probe: compiles one bytecode-quality fixture in source standard-library
/// mode and prints each class file's byte size followed by the total. Run it on either side of a
/// stage with `mvn -q -Dtest=LoweredSizeProbe test`; the `SIZE total` line is the comparison point,
/// and the per-class lines locate a change. The fixture defaults to `minimal`; pass
/// `-Dzeron.size.fixture=collections` (or `lambdas`) to measure a corpus that exercises classes or
/// function shapes.
public final class LoweredSizeProbe {
    private static final Path FIXTURES = TestPaths.projectFile("src", "test", "fixtures",
            "bytecode-quality");

    @Test
    public void dump() throws Exception {
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-size-probe-");
        final var fixture = System.getProperty("zeron.size.fixture", "minimal");
        final var sourcePath = FIXTURES.resolve(fixture + ".zn");
        final var unit = Parser.of(Scanner.from(Files.readString(sourcePath),
                sourcePath.toString()).scanTokens()).parseCompilationUnit(sourcePath.toString());
        final var compiler = CompilationService.forCompilationUnits(List.of(unit), "Main", "",
                List.of(), true, List.of(), output);
        compiler.resolve();
        compiler.compile();
        try (final var paths = Files.walk(output)) {
            paths.filter(path -> path.toString().endsWith(".class"))
                    .sorted(Comparator.comparing(path -> relative(output, path)))
                    .forEach(path -> System.out.println("SIZE " + relative(output, path) + " "
                            + path.toFile().length()));
        }
        try (final var paths = Files.walk(output)) {
            final var classes = paths.filter(p -> p.toString().endsWith(".class")).toList();
            System.out.println("SIZE classes " + classes.size());
            System.out.println("SIZE total " + classes.stream()
                    .mapToLong(p -> p.toFile().length()).sum());
        }
        try (final var paths = Files.walk(output)) {
            for (final var entry : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(entry);
            }
        }
    }

    private static String relative(final Path root, final Path path) {
        return root.relativize(path).toString().replace('\\', '/');
    }
}
