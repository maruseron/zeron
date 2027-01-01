package com.maruseron.zeron.domain;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/// Metadata for the bundled standard-library sources.
public final class StandardLibraryInfo {
    public static final int API_VERSION = ZeronVersions.STANDARD_LIBRARY_API_VERSION;
    private static final String SOURCE_INDEX = "/stdlib/sources.index";
    public static final List<String> BUNDLED_SOURCE_PATHS = readSourceIndex();

    private StandardLibraryInfo() {}

    public static boolean isBundledSourcePath(final String sourcePath) {
        if (sourcePath == null) return false;
        final var normalized = sourcePath.replace('\\', '/');
        return BUNDLED_SOURCE_PATHS.stream().anyMatch(resourcePath -> normalized.endsWith(resourcePath));
    }

    private static List<String> readSourceIndex() {
        try (final var stream = StandardLibraryInfo.class.getResourceAsStream(SOURCE_INDEX)) {
            if (stream == null) {
                throw new IllegalStateException("Missing standard library source index " + SOURCE_INDEX);
            }
            try (final var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                final var paths = reader.lines().filter(line -> !line.isBlank()).toList();
                if (paths.isEmpty()
                        || paths.stream().anyMatch(path -> !path.startsWith("/stdlib/") || !path.endsWith(".zn"))) {
                    throw new IllegalStateException("Invalid standard library source index " + SOURCE_INDEX);
                }
                if (paths.stream().distinct().count() != paths.size()) {
                    throw new IllegalStateException("Duplicate source path in standard library index " + SOURCE_INDEX);
                }
                return paths.stream().sorted().toList();
            }
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }
}
