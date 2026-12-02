package com.maruseron.zeron.runtime.test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/// Internal transport for the test report (ZEP-0175). The generated runner appends one tab-separated
/// record per test to the file named by the `zeron.test.records` system property. This channel is
/// private to the compiler and runner: it is not part of the public report schema.
public final class TestRecordWriter {
    public static final String RECORDS_PROPERTY = "zeron.test.records";

    private TestRecordWriter() {}

    public static void write(final String name, final String status, final long millis,
                              final String message) {
        final var path = System.getProperty(RECORDS_PROPERTY);
        if (path == null || path.isBlank()) return;
        final var line = escape(name) + "\t" + status + "\t" + Math.max(0, millis) + "\t"
                + escape(message == null ? "" : message) + "\n";
        try {
            Files.writeString(Path.of(path), line, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (final IOException exception) {
            throw new IllegalStateException("Unable to write a test record to " + path, exception);
        }
    }

    static String escape(final String value) {
        return value.replace("\\", "\\\\").replace("\t", "\\t")
                .replace("\n", "\\n").replace("\r", "\\r");
    }

    static String unescape(final String value) {
        final var unescaped = new StringBuilder(value.length());
        for (var index = 0; index < value.length(); index++) {
            final var character = value.charAt(index);
            if (character != '\\' || index + 1 >= value.length()) {
                unescaped.append(character);
                continue;
            }
            final var next = value.charAt(++index);
            switch (next) {
                case '\\' -> unescaped.append('\\');
                case 't' -> unescaped.append('\t');
                case 'n' -> unescaped.append('\n');
                case 'r' -> unescaped.append('\r');
                default -> unescaped.append('\\').append(next);
            }
        }
        return unescaped.toString();
    }
}
