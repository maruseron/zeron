package com.maruseron.zeron.compile;

import com.maruseron.zeron.CompiledStandardLibraryFixture;

import com.maruseron.zeron.Zeron;
import org.junit.Test;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import org.junit.BeforeClass;

/// ZEP-0095 stage 3: array access relies on the JVM bounds check instead of an explicit
/// `Objects.checkIndex`, while keeping the source-level `IndexOutOfBoundsException` contract.
public final class ArrayBoundsEmissionTest {

    @BeforeClass
    public static void useCompiledStandardLibraryHome() {
        CompiledStandardLibraryFixture.homeDirectory();
    }
    @Test
    public void emitsNoExplicitBoundsCheckAndKeepsTheIndexContract() throws Exception {
        final var packageName = "arraybounds" + UUID.randomUUID().toString().replace("-", "");
        final var sourceRoot = Files.createTempDirectory(Path.of("target"), "zeron-array-bounds-");
        final var entry = sourceRoot.resolve(packageName).resolve("Main.zn");
        Files.createDirectories(entry.getParent());
        Files.writeString(entry, """
                package %s;

                fn read(values: Array<Int>, index: Int): Int = values[index];

                fn write(values: &Array<Int>, index: Int, value: Int): Unit {
                    values[index] = value;
                }

                fn main() {}
                """.formatted(packageName));

        deleteTree(Path.of("dist"));
        assertEquals(0, Zeron.runCli("--root", sourceRoot.toString(),
                "--entry", Path.of(packageName, "Main.zn").toString()));

        final var program = ClassFile.of().parse(Path.of("dist", packageName, "Main.class"));
        assertTrue(program.methods().stream()
                .flatMap(method -> method.code().orElseThrow().elementStream())
                .filter(InvokeInstruction.class::isInstance)
                .map(InvokeInstruction.class::cast)
                .noneMatch(invoke -> invoke.owner().asInternalName().equals("java/util/Objects")
                        && invoke.name().equalsString("checkIndex")));

        try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                new java.net.URL[]{Path.of("dist").toUri().toURL()}, getClass().getClassLoader())) {
            final var main = loader.loadClass(packageName + ".Main");
            final var failure = assertThrows(java.lang.reflect.InvocationTargetException.class,
                    () -> main.getMethod("read", Object[].class, int.class)
                            .invoke(null, (Object) new Object[]{1}, 3));
            assertTrue(failure.getCause() instanceof IndexOutOfBoundsException);
        }
    }

    private static void deleteTree(final Path root) throws Exception {
        if (!Files.exists(root)) return;
        try (final var paths = Files.walk(root)) {
            for (final var path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }
}
