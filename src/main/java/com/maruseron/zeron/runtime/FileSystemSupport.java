package com.maruseron.zeron.runtime;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.CopyOption;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/// Host-side support for `zeron.fs.Path`. Results are returned as `Object[]` so the Zeron facade can
/// declare the element type it expects; every element is a non-null path string.
public final class FileSystemSupport {
    private FileSystemSupport() {}

    public static Object[] list(final Path path) throws IOException {
        try (Stream<Path> entries = Files.list(path)) {
            return entries.map(Path::toString).toArray();
        }
    }

    public static Object[] walk(final Path path) throws IOException {
        try (Stream<Path> entries = Files.walk(path)) {
            return entries.map(Path::toString).toArray();
        }
    }

    public static String realPath(final Path path) throws IOException {
        try {
            return path.toRealPath().toString();
        } catch (final UnsupportedOperationException failure) {
            throw new IOException("The host file system does not support real paths.", failure);
        }
    }

    public static String readSymbolicLink(final Path path) throws IOException {
        try {
            return Files.readSymbolicLink(path).toString();
        } catch (final UnsupportedOperationException failure) {
            throw new IOException("The host file system does not support symbolic links.", failure);
        }
    }

    public static void createSymbolicLink(final Path link, final Path target) throws IOException {
        try {
            Files.createSymbolicLink(link, target);
        } catch (final UnsupportedOperationException failure) {
            throw new IOException("The host file system does not support symbolic links.", failure);
        }
    }

    public static String resolveSibling(final Path path, final String child) {
        return path.resolveSibling(child).toString();
    }

    public static String resolveSiblingPath(final Path path, final Path child) {
        return path.resolveSibling(child).toString();
    }

    /// Returns `path` relative to `base`, or null when the paths do not share a compatible root.
    public static String relativeTo(final Path base, final Path path) {
        try {
            return base.relativize(path).toString();
        } catch (final IllegalArgumentException | UnsupportedOperationException failure) {
            return null;
        }
    }

    public static boolean startsWith(final Path path, final Path other) {
        return path.startsWith(other);
    }

    public static boolean endsWith(final Path path, final Path other) {
        return path.endsWith(other);
    }

    public static void copy(final Path source,
                            final Path destination,
                            final boolean recursive,
                            final boolean replaceExisting) throws IOException {
        if (recursive && Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS)) {
            copyTree(source, destination, replaceExisting);
            return;
        }
        final CopyOption[] options = replaceExisting
                ? new CopyOption[]{StandardCopyOption.REPLACE_EXISTING}
                : new CopyOption[0];
        Files.copy(source, destination, options);
    }

    private static void copyTree(final Path source,
                                 final Path destination,
                                 final boolean replaceExisting) throws IOException {
        if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) {
            if (!replaceExisting || !Files.isDirectory(destination, LinkOption.NOFOLLOW_LINKS)) {
                throw new FileAlreadyExistsException(destination.toString());
            }
        } else {
            Files.createDirectory(destination);
        }
        try (Stream<Path> children = Files.list(source)) {
            for (final Path child : children.toList()) {
                final Path target = destination.resolve(child.getFileName().toString());
                if (Files.isDirectory(child, LinkOption.NOFOLLOW_LINKS)) {
                    copyTree(child, target, replaceExisting);
                } else if (replaceExisting) {
                    Files.copy(child, target, StandardCopyOption.REPLACE_EXISTING);
                } else {
                    Files.copy(child, target);
                }
            }
        }
    }

    public static void move(final Path source,
                            final Path destination,
                            final boolean replaceExisting,
                            final boolean atomic) throws IOException {
        final List<CopyOption> options = new ArrayList<>();
        if (replaceExisting) options.add(StandardCopyOption.REPLACE_EXISTING);
        if (atomic) options.add(StandardCopyOption.ATOMIC_MOVE);
        Files.move(source, destination, options.toArray(CopyOption[]::new));
    }

    /// Deletes `root` and everything beneath it without following symbolic links.
    ///
    /// Returns false when `root` is absent and true after deleting a file, link, or directory tree.
    public static boolean deleteTree(final Path root) throws IOException {
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return false;
        deleteRecursively(root);
        return true;
    }

    private static void deleteRecursively(final Path path) throws IOException {
        if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            try (Stream<Path> children = Files.list(path)) {
                for (final Path child : children.toList()) {
                    deleteRecursively(child);
                }
            }
        }
        Files.deleteIfExists(path);
    }

    public static String temporaryDirectory() {
        return Path.of(System.getProperty("java.io.tmpdir", "."))
                .toAbsolutePath()
                .normalize()
                .toString();
    }

    public static String createTemporaryFile(final String prefix, final String suffix)
            throws IOException {
        try {
            return Files.createTempFile(prefix, suffix).toString();
        } catch (final IllegalArgumentException failure) {
            throw new IOException(failure.getMessage(), failure);
        }
    }

    public static String createTemporaryFileIn(final Path directory,
                                               final String prefix,
                                               final String suffix) throws IOException {
        try {
            return Files.createTempFile(directory, prefix, suffix).toString();
        } catch (final IllegalArgumentException failure) {
            throw new IOException(failure.getMessage(), failure);
        }
    }

    public static String createTemporaryDirectory(final String prefix) throws IOException {
        try {
            return Files.createTempDirectory(prefix).toString();
        } catch (final IllegalArgumentException failure) {
            throw new IOException(failure.getMessage(), failure);
        }
    }

    public static String createTemporaryDirectoryIn(final Path directory, final String prefix)
            throws IOException {
        try {
            return Files.createTempDirectory(directory, prefix).toString();
        } catch (final IllegalArgumentException failure) {
            throw new IOException(failure.getMessage(), failure);
        }
    }

    public static byte[] readFile(final Path path) throws IOException {
        return Files.readAllBytes(path);
    }

    public static OutputStream openOutput(final Path path, final String mode) throws IOException {
        return switch (mode) {
            case "create" -> Files.newOutputStream(path,
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            case "createNew" -> Files.newOutputStream(path,
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            case "truncate" -> Files.newOutputStream(path,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.WRITE);
            case "append" -> Files.newOutputStream(path,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            default -> throw new IllegalArgumentException("Unknown write mode: " + mode);
        };
    }
}
