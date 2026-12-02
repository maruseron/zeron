package com.maruseron.zeron;

import com.maruseron.zeron.diagnostic.Diagnostic;

import java.util.List;
import java.util.Locale;

/// Renders the version-1 diagnostics document defined by ZEP-0175. Coordinates are zero-based
/// UTF-16 code units, matching the language server, and paths are project-relative when the
/// compiler wrote them under a project source root.
final class DiagnosticsJson {
    private DiagnosticsJson() {}

    static String render(final String command, final List<Diagnostic> diagnostics) {
        final var document = new StringBuilder();
        document.append("{\"schemaVersion\":1,\"command\":").append(quote(command))
                .append(",\"diagnostics\":[");
        for (var index = 0; index < diagnostics.size(); index++) {
            if (index > 0) document.append(',');
            appendDiagnostic(document, diagnostics.get(index));
        }
        return document.append("]}\n").toString();
    }

    private static void appendDiagnostic(final StringBuilder document, final Diagnostic diagnostic) {
        document.append("{\"code\":").append(quote(diagnostic.code().value()))
                .append(",\"severity\":")
                .append(quote(diagnostic.severity().name().toLowerCase(Locale.ROOT)))
                .append(",\"message\":").append(quote(diagnostic.message()));
        final var span = diagnostic.primarySpan();
        final var path = span == null ? null : projectPath(span.sourcePath());
        if (path != null) {
            document.append(",\"path\":").append(quote(path));
            final var start = span.start();
            final var end = span.end();
            if (start.column() != null && start.offset() != null
                    && end.column() != null && end.offset() != null) {
                document.append(",\"range\":{\"start\":{\"offset\":").append(start.offset())
                        .append(",\"line\":").append(start.line() - 1)
                        .append(",\"column\":").append(start.column() - 1)
                        .append("},\"end\":{\"offset\":").append(end.offset())
                        .append(",\"line\":").append(end.line() - 1)
                        .append(",\"column\":").append(end.column() - 1)
                        .append("}}");
            }
        }
        document.append('}');
    }

    /// Strips the `rootN/` prefix the project reader adds and normalizes separators so the same
    /// project produces the same document on every platform.
    static String projectPath(final String sourcePath) {
        if (sourcePath == null || sourcePath.isBlank()) return null;
        var normalized = sourcePath.replace('\\', '/');
        if (normalized.startsWith("root") && normalized.indexOf('/') > 4) {
            final var prefix = normalized.substring(0, normalized.indexOf('/'));
            if (prefix.substring(4).chars().allMatch(Character::isDigit)) {
                normalized = normalized.substring(normalized.indexOf('/') + 1);
            }
        }
        return normalized;
    }

    static String quote(final String value) {
        if (value == null) return "null";
        final var quoted = new StringBuilder("\"");
        for (var index = 0; index < value.length(); index++) {
            final var character = value.charAt(index);
            switch (character) {
                case '"' -> quoted.append("\\\"");
                case '\\' -> quoted.append("\\\\");
                case '\n' -> quoted.append("\\n");
                case '\r' -> quoted.append("\\r");
                case '\t' -> quoted.append("\\t");
                case '\b' -> quoted.append("\\b");
                case '\f' -> quoted.append("\\f");
                default -> {
                    if (character < 0x20) {
                        quoted.append(String.format("\\u%04x", (int) character));
                    } else {
                        quoted.append(character);
                    }
                }
            }
        }
        return quoted.append('"').toString();
    }
}
