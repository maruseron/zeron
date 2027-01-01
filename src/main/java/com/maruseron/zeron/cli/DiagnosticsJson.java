package com.maruseron.zeron.cli;

import com.maruseron.zeron.diagnostic.Diagnostic;
import com.maruseron.zeron.diagnostic.DiagnosticRecord;
import com.maruseron.zeron.diagnostic.SourceSpan;

import java.util.List;
import java.util.Locale;

/// Renders the version-1 diagnostics document defined by ZEP-0175. Coordinates are zero-based
/// UTF-16 code units, matching the language server, and paths are project-relative when the
/// compiler wrote them under a project source root.
final class DiagnosticsJson {
    private DiagnosticsJson() {}

    static String render(final String command, final List<Diagnostic> diagnostics) {
        final var document = new StringBuilder();
        document.append("{\"schemaVersion\":1,\"command\":")
                .append(quote(command))
                .append(",\"diagnostics\":[");
        for (var index = 0; index < diagnostics.size(); index++) {
            if (index > 0) document.append(',');
            appendDiagnostic(document, diagnostics.get(index));
        }
        return document.append("]}\n").toString();
    }

    private static void appendDiagnostic(final StringBuilder document, final Diagnostic diagnostic) {
        final var record = DiagnosticRecord.of(diagnostic);
        document.append("{\"code\":")
                .append(quote(record.code().value()))
                .append(",\"severity\":")
                .append(quote(record.severity().name().toLowerCase(Locale.ROOT)))
                .append(",\"message\":")
                .append(quote(record.message()));
        final var span = record.primarySpan();
        final var path = span == null ? null : projectPath(span.sourcePath());
        if (path != null) {
            document.append(",\"path\":").append(quote(path));
            appendRange(document, span);
        }
        appendRelated(document, record);
        appendExplanation(document, record);
        appendSuggestions(document, record.suggestions());
        document.append('}');
    }

    private static void appendRelated(final StringBuilder document, final DiagnosticRecord record) {
        if (record.related().isEmpty()) return;
        document.append(",\"related\":[");
        var emitted = 0;
        for (final var related : record.related()) {
            final var span = related.span();
            final var path = projectPath(span.sourcePath());
            if (path == null || !DiagnosticRecord.hasCompleteRange(span)) continue;
            if (emitted > 0) document.append(',');
            document.append("{\"path\":").append(quote(path));
            appendRange(document, span);
            document.append(",\"label\":").append(quote(related.label())).append('}');
            emitted++;
        }
        if (emitted == 0) {
            document.setLength(document.length() - ",\"related\":[".length());
            return;
        }
        document.append(']');
    }

    private static void appendExplanation(final StringBuilder document, final DiagnosticRecord record) {
        if (record.explanation().isEmpty()) return;
        document.append(",\"explanation\":{\"summary\":")
                .append(quote(record.explanation().get().summary()))
                .append('}');
    }

    private static void appendRange(final StringBuilder document, final SourceSpan span) {
        final var start = span.start();
        final var end = span.end();
        if (start.column() != null && start.offset() != null && end.column() != null && end.offset() != null) {
            document.append(",\"range\":{\"start\":{\"offset\":")
                    .append(start.offset())
                    .append(",\"line\":")
                    .append(start.line() - 1)
                    .append(",\"column\":")
                    .append(start.column() - 1)
                    .append("},\"end\":{\"offset\":")
                    .append(end.offset())
                    .append(",\"line\":")
                    .append(end.line() - 1)
                    .append(",\"column\":")
                    .append(end.column() - 1)
                    .append("}}");
        }
    }

    private static void appendSuggestions(
            final StringBuilder document, final List<com.maruseron.zeron.diagnostic.DiagnosticSuggestion> suggestions) {
        if (suggestions.isEmpty()) return;
        document.append(",\"suggestions\":[");
        for (var index = 0; index < suggestions.size(); index++) {
            if (index > 0) document.append(',');
            final var suggestion = suggestions.get(index);
            document.append("{\"title\":")
                    .append(quote(suggestion.title()))
                    .append(",\"rationale\":")
                    .append(quote(suggestion.rationale()))
                    .append(",\"applicability\":")
                    .append(quote(suggestion.applicability().wireName()))
                    .append(",\"edits\":[");
            for (var editIndex = 0; editIndex < suggestion.edits().size(); editIndex++) {
                if (editIndex > 0) document.append(',');
                final var edit = suggestion.edits().get(editIndex);
                document.append("{\"newText\":").append(quote(edit.replacement()));
                final var path = projectPath(edit.span().sourcePath());
                if (path != null) document.append(",\"path\":").append(quote(path));
                appendRange(document, edit.span());
                document.append('}');
            }
            document.append("]}");
        }
        document.append(']');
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
