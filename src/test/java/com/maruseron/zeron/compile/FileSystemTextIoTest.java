package com.maruseron.zeron.compile;

import com.maruseron.zeron.CompiledStandardLibraryFixture;

import com.maruseron.zeron.Zeron;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.domain.ZeronLibraryIndex;
import com.maruseron.zeron.scan.Scanner;
import org.junit.Test;

import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class FileSystemTextIoTest {
    @Test
    public void handlesPathsFilesystemOperationsAndUtf8Text() throws Exception {
        final var packageName = "fileSystem" + UUID.randomUUID().toString().replace("-", "");
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-fs-");
        final var unit = parse("Main.zn", """
                package %s;
                import zeron.fs.File;
                import zeron.fs.Path;
                import zeron.io.IoFailure;
                import zeron.io.Reader;
                import zeron.io.Writer;
                import zeron.io.openReader;
                import zeron.io.openWriter;
                import zeron.io.text.readText;
                import zeron.io.text.TextReader;
                import zeron.io.text.TextWriter;
                import zeron.io.text.openTextReader;
                import zeron.io.text.openTextWriter;
                import zeron.io.text.writeText;
                import zeron.internal.generateArray;
                import zeron.lang.Option;
                import zeron.resource.DisposeFailure;
                public fn normalized(value: String): String =
                    Path.from(value).normalize().toString();
                public fn displayPath(value: String): String = "path=" + Path.from(value);
                public fn resolved(value: String, child: String): String =
                    Path.from(value).resolve(child).toString();
                public fn same(left: String, right: String): Boolean =
                    Path.from(left) == Path.from(right);
                public fn exists(value: String): Boolean = Path.from(value).exists();
                public fn isFile(value: String): Boolean = Path.from(value).isFile();
                public fn isDirectory(value: String): Boolean = Path.from(value).isDirectory();
                public fn listPaths(value: String): Array<String> performs IoFailure {
                    let entries = Path.from(value).list();
                    return generateArray<String>(
                        entries.length,
                        (index) -> entries[index].toString()
                    );
                }
                public fn walkPaths(value: String): Array<String> performs IoFailure {
                    let entries = Path.from(value).walk();
                    return generateArray<String>(
                        entries.length,
                        (index) -> entries[index].toString()
                    );
                }
                public fn createDirectories(value: String): Unit performs IoFailure {
                    Path.from(value).createDirectories();
                }
                public fn createDirectory(value: String): Unit performs IoFailure {
                    Path.from(value).createDirectory();
                }
                public fn deleteIfExists(value: String): Boolean performs IoFailure =
                    Path.from(value).deleteIfExists();
                public fn read(value: String): String performs IoFailure =
                    readText(Path.from(value));
                public fn writeBytes(value: String, bytes: ByteArray): Unit
                        performs IoFailure, DisposeFailure {
                    using (let writer: &Writer = openWriter(Path.from(value))) {
                        writer.write(bytes, 0, bytes.length);
                    }
                }
                public fn readCount(value: String, bytes: &ByteArray): Int
                        performs IoFailure, DisposeFailure {
                    using (let reader: &Reader = openReader(Path.from(value))) {
                        let count = reader.read(bytes, 0, bytes.length);
                        return count.getOrElse(-1);
                    }
                }
                public fn readPartialCounts(value: String, bytes: &ByteArray): Int
                        performs IoFailure, DisposeFailure {
                    using (let reader: &Reader = openReader(Path.from(value))) {
                        let first = reader.read(bytes, 0, bytes.length);
                        let second = reader.read(bytes, 0, bytes.length);
                        let end = reader.read(bytes, 0, bytes.length);
                        return first.getOrElse(-1) * 100
                            + second.getOrElse(-1) * 10
                            + end.getOrElse(-1);
                    }
                }
                public fn readEof(value: String, bytes: &ByteArray): Boolean
                        performs IoFailure, DisposeFailure {
                    using (let reader: &Reader = openReader(Path.from(value))) {
                        let first = reader.read(bytes, 0, bytes.length);
                        if (not first.isSome()) return true;
                        return not reader.read(bytes, 0, bytes.length).isSome();
                    }
                }
                public fn strictReadOrInvalid(value: String): String performs IoFailure, DisposeFailure {
                    using (let reader: &TextReader = openTextReader(Path.from(value))) {
                        return handle (reader.readAll()) with {
                            case IoFailure.cause(_) -> "invalid";
                        };
                    }
                }
                public fn write(value: String, text: String): Unit
                        performs IoFailure, DisposeFailure {
                    writeText(Path.from(value), text);
                }
                public fn writeTextChunks(value: String): Unit
                        performs IoFailure, DisposeFailure {
                    using (let writer: &TextWriter = openTextWriter(Path.from(value))) {
                        writer.write("first ");
                        writer.write("café");
                    }
                }
                public fn readScoped(value: String): String performs IoFailure, DisposeFailure =
                    File.read(Path.from(value)) { readAll() };
                public fn readScopedText(value: String): String
                        performs IoFailure, DisposeFailure =
                    TextReader.open(Path.from(value)) { readAll() };
                public fn writeScopedText(value: String, text: String): Unit
                        performs IoFailure, DisposeFailure =
                    TextWriter.create(Path.from(value)) { this.write(text) };
                public fn readOrMissing(value: String): String =
                    handle (readText(Path.from(value))) with {
                        case IoFailure.cause(_) -> "missing";
                    };
                """.formatted(packageName));

        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(List.of(unit),
                    packageName + ".Main", packageName, List.of(), true, List.of(), output);
            compiler.resolve();
            compiler.compile();

            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(new java.net.URL[]{output.toUri().toURL()},
                    getClass().getClassLoader())) {
                final var main = loader.loadClass(packageName + ".Main");
                assertEquals(Path.of("alpha", "beta").toString(),
                        main.getMethod("resolved", String.class, String.class)
                                .invoke(null, "alpha", "beta"));
                assertEquals(Path.of("alpha", "beta").normalize().toString(),
                        main.getMethod("normalized", String.class).invoke(null, "alpha/./beta"));
                assertEquals("path=alpha/beta",
                        main.getMethod("displayPath", String.class).invoke(null, "alpha/beta"));
                assertTrue((Boolean) main.getMethod("same", String.class, String.class)
                        .invoke(null, "alpha/beta", "alpha/beta"));
                assertFalse((Boolean) main.getMethod("same", String.class, String.class)
                        .invoke(null, "alpha/beta", "alpha/gamma"));
                assertEquals("missing", main.getMethod("readOrMissing", String.class)
                        .invoke(null, output.resolve("not-found.txt").toString()));

                final var nested = output.resolve("created").resolve("nested");
                final var single = output.resolve("single");
                main.getMethod("createDirectory", String.class).invoke(null, single.toString());
                assertTrue(Files.isDirectory(single));
                main.getMethod("createDirectories", String.class).invoke(null, nested.toString());
                assertTrue(Files.isDirectory(nested));
                assertTrue((Boolean) main.getMethod("exists", String.class).invoke(null, nested.toString()));
                assertTrue((Boolean) main.getMethod("isDirectory", String.class).invoke(null, nested.toString()));

                final var tree = output.resolve("tree");
                main.getMethod("createDirectories", String.class)
                        .invoke(null, tree.resolve("sub").toString());
                Files.writeString(tree.resolve("a.txt"), "a");
                Files.writeString(tree.resolve("sub").resolve("b.txt"), "b");
                assertEquals(java.util.Set.of(
                                tree.resolve("a.txt").toString(),
                                tree.resolve("sub").toString()),
                        pathSet(main.getMethod("listPaths", String.class)
                                .invoke(null, tree.toString())));
                assertEquals(java.util.Set.of(
                                tree.toString(),
                                tree.resolve("a.txt").toString(),
                                tree.resolve("sub").toString(),
                                tree.resolve("sub").resolve("b.txt").toString()),
                        pathSet(main.getMethod("walkPaths", String.class)
                                .invoke(null, tree.toString())));

                final var textFile = nested.resolve("sample.txt");
                final var content = "café\r\nsecond line\n";
                main.getMethod("write", String.class, String.class)
                        .invoke(null, textFile.toString(), content);
                assertTrue((Boolean) main.getMethod("isFile", String.class)
                        .invoke(null, textFile.toString()));
                assertEquals(content, Files.readString(textFile));
                assertEquals(content, main.getMethod("read", String.class).invoke(null, textFile.toString()));
                assertEquals(content, main.getMethod("strictReadOrInvalid", String.class)
                        .invoke(null, textFile.toString()));
                assertEquals(content, main.getMethod("readScoped", String.class)
                        .invoke(null, textFile.toString()));
                assertEquals(content, main.getMethod("readScopedText", String.class)
                        .invoke(null, textFile.toString()));
                final var scopedTextFile = nested.resolve("scoped.txt");
                main.getMethod("writeScopedText", String.class, String.class)
                        .invoke(null, scopedTextFile.toString(), "scoped café");
                assertEquals("scoped café", Files.readString(scopedTextFile));
                final var bytesFile = nested.resolve("bytes.bin");
                final byte[] payload = {(byte) 0x00, (byte) 0x80, (byte) 0xFF};
                main.getMethod("writeBytes", String.class, byte[].class)
                        .invoke(null, bytesFile.toString(), payload);
                assertTrue(java.util.Arrays.equals(payload, Files.readAllBytes(bytesFile)));
                final byte[] buffer = new byte[3];
                assertEquals(3, main.getMethod("readCount", String.class, byte[].class)
                        .invoke(null, bytesFile.toString(), buffer));
                assertTrue(java.util.Arrays.equals(payload, buffer));
                assertTrue((Boolean) main.getMethod("readEof", String.class, byte[].class)
                        .invoke(null, bytesFile.toString(), buffer));
                final var partialFile = nested.resolve("partial.bin");
                Files.write(partialFile, new byte[]{1, 2, 3, 4, 5});
                assertEquals(319, main.getMethod("readPartialCounts", String.class, byte[].class)
                        .invoke(null, partialFile.toString(), buffer));
                final var chunkedText = nested.resolve("chunked.txt");
                main.getMethod("writeTextChunks", String.class).invoke(null, chunkedText.toString());
                assertEquals("first café", Files.readString(chunkedText));
                final var malformedFile = nested.resolve("malformed.txt");
                Files.write(malformedFile, new byte[]{(byte) 0xC3, 0x28});
                assertEquals("invalid", main.getMethod("strictReadOrInvalid", String.class)
                        .invoke(null, malformedFile.toString()));
                assertTrue((Boolean) main.getMethod("deleteIfExists", String.class)
                        .invoke(null, textFile.toString()));
                assertFalse((Boolean) main.getMethod("deleteIfExists", String.class)
                        .invoke(null, textFile.toString()));
            }
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void compiledLibraryPreservesStaticIoFacadeMappings() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "compiledFs" + suffix;
        final var libraryOutput = Path.of("target", "zeron-fs-library-" + suffix);
        final var sourceFile = Path.of("target", "CompiledFsClient" + suffix + ".zn");
        final var outputPath = Files.createTempFile("zeron-compiled-fs-", ".txt");
        final var programName = packageName + "." + sourceFile.getFileName().toString()
                .replaceFirst("\\.zn$", "");
        Files.createDirectories(sourceFile.getParent());
        Files.writeString(sourceFile, """
                package %s;
                import zeron.fs.Path;
                import zeron.io.IoFailure;
                import zeron.io.text.readText;
                import zeron.io.text.writeText;
                import zeron.resource.DisposeFailure;
                public fn roundTrip(path: String): String performs IoFailure, DisposeFailure {
                    writeText(Path.from(path), "compiled café");
                    return readText(Path.from(path));
                }
                """.formatted(packageName));

        try {
            deleteTree(Path.of("dist"));
            assertEquals(0, Zeron.runCli("--build-stdlib", libraryOutput.toString()));
            final var libraryIndex = ZeronLibraryIndex.readFromDirectory(libraryOutput);
            final var filesFacade = libraryIndex.declarations().stream()
                    .filter(ZeronLibraryIndex.ExternalClassExport.class::isInstance)
                    .map(ZeronLibraryIndex.ExternalClassExport.class::cast)
                    .filter(declaration -> declaration.qualifiedName().equals("java.nio.file.Files"))
                    .findFirst().orElseThrow();
            final var readString = filesFacade.methods().stream()
                    .filter(method -> method.signature().name().equals("readString"))
                    .findFirst().orElseThrow();
            assertTrue(readString.isStatic());
            assertEquals("zeron.io.IoFailure",
                    readString.exceptionMappings().getFirst().effectType());

            deleteTree(Path.of("dist"));
            assertEquals(0, Zeron.runCli(sourceFile.toString(), "--stdlib", "compiled",
                    "--library", libraryOutput.toString()));
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(new java.net.URL[]{
                    Path.of("dist").toUri().toURL(), libraryOutput.toUri().toURL()},
                    getClass().getClassLoader())) {
                final var client = loader.loadClass(programName);
                assertEquals("compiled café",
                        client.getMethod("roundTrip", String.class).invoke(null, outputPath.toString()));
            }
            assertEquals("compiled café", Files.readString(outputPath));
        } finally {
            deleteTree(Path.of("dist"));
            deleteTree(libraryOutput);
            Files.deleteIfExists(sourceFile);
            Files.deleteIfExists(outputPath);
        }
    }

    private static java.util.Set<String> pathSet(final Object result) {
        final var entries = (Object[]) result;
        final var paths = new java.util.HashSet<String>();
        for (final var entry : entries) paths.add(entry.toString());
        return paths;
    }

    private static CompilationUnit parse(final String sourceName, final String source) {
        return Parser.of(Scanner.from(source, sourceName).scanTokens())
                .parseCompilationUnit(sourceName);
    }

    private static void deleteTree(final Path path) throws Exception {
        if (!Files.exists(path)) return;
        try (final var paths = Files.walk(path)) {
            for (final var entry : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(entry);
            }
        }
    }
}
