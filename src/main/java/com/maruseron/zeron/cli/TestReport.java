package com.maruseron.zeron.cli;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Locale;

/// Builds the version-1 test report defined by ZEP-0175 from the runner's internal records and the
/// host's compile-failure results.
final class TestReport {
    /// One test record. Optional fields are empty strings when absent.
    record Entry(
            String name,
            String kind,
            String status,
            long durationMillis,
            String message,
            String skipReason,
            String fixture,
            String expectedCode,
            String expectedMessage) {
        Entry {
            if (durationMillis < 0) durationMillis = 0;
        }

        Entry(final String name, final String kind, final String status, final long durationMillis) {
            this(name, kind, status, durationMillis, "", "", "", "", "");
        }
    }

    private TestReport() {}

    static List<Entry> readRecords(final Path records) throws IOException {
        if (!Files.isRegularFile(records)) return List.of();
        final var entries = new java.util.ArrayList<Entry>();
        for (final var line : Files.readAllLines(records, StandardCharsets.UTF_8)) {
            if (line.isEmpty()) continue;
            final var fields = line.split("\t", 4);
            if (fields.length < 4) continue;
            long millis;
            try {
                millis = Long.parseLong(fields[2]);
            } catch (final NumberFormatException exception) {
                millis = 0;
            }
            final var status = fields[1];
            final var message = unescape(fields[3]);
            entries.add(new Entry(
                    unescape(fields[0]),
                    "test",
                    status,
                    millis,
                    "failed".equals(status) || "error".equals(status) ? message : "",
                    "skipped".equals(status) ? message : "",
                    "",
                    "",
                    ""));
        }
        return List.copyOf(entries);
    }

    static String render(final String target, final long durationMillis, final List<Entry> entries) {
        final var document = new StringBuilder();
        document.append("{\"schemaVersion\":1,\"target\":")
                .append(quote(target))
                .append(",\"durationMillis\":")
                .append(Math.max(0, durationMillis))
                .append(",\"summary\":{\"total\":")
                .append(entries.size())
                .append(",\"passed\":")
                .append(count(entries, "passed"))
                .append(",\"failed\":")
                .append(count(entries, "failed"))
                .append(",\"errors\":")
                .append(count(entries, "error"))
                .append(",\"skipped\":")
                .append(count(entries, "skipped"))
                .append("},\"tests\":[");
        for (var index = 0; index < entries.size(); index++) {
            if (index > 0) document.append(',');
            appendEntry(document, entries.get(index));
        }
        return document.append("]}\n").toString();
    }

    private static void appendEntry(final StringBuilder document, final Entry entry) {
        document.append("{\"name\":")
                .append(quote(entry.name()))
                .append(",\"kind\":")
                .append(quote(entry.kind()))
                .append(",\"status\":")
                .append(quote(entry.status()))
                .append(",\"durationMillis\":")
                .append(entry.durationMillis());
        if (!entry.message().isEmpty()) {
            document.append(",\"message\":").append(quote(entry.message()));
        }
        if (!entry.skipReason().isEmpty()) {
            document.append(",\"skipReason\":").append(quote(entry.skipReason()));
        }
        if (!entry.fixture().isEmpty()) {
            document.append(",\"fixture\":").append(quote(entry.fixture()));
        }
        if (!entry.expectedCode().isEmpty()) {
            document.append(",\"expectedCode\":").append(quote(entry.expectedCode()));
        }
        if (!entry.expectedMessage().isEmpty()) {
            document.append(",\"expectedMessage\":").append(quote(entry.expectedMessage()));
        }
        document.append('}');
    }

    private static long count(final List<Entry> entries, final String status) {
        return entries.stream().filter(entry -> entry.status().equals(status)).count();
    }

    /// Replaces the destination atomically, creating parent directories. A failed write leaves the
    /// previous report in place.
    static void write(final Path destination, final String document) throws IOException {
        final var target = destination.toAbsolutePath().normalize();
        final var parent = target.getParent();
        if (parent != null) Files.createDirectories(parent);
        final var temporary = Files.createTempFile(parent == null ? Path.of(".") : parent, ".zeron-report-", ".json");
        try {
            Files.writeString(temporary, document, StandardCharsets.UTF_8);
            try {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (final AtomicMoveNotSupportedException exception) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    static String quote(final String value) {
        return DiagnosticsJson.quote(value);
    }

    private static String unescape(final String value) {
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

    static String statusOf(final String status) {
        return status.toLowerCase(Locale.ROOT);
    }
}
