package com.maruseron.zeron.tooling;

import com.maruseron.zeron.diagnostic.Diagnostic;
import com.maruseron.zeron.diagnostic.DiagnosticRecord;
import com.maruseron.zeron.diagnostic.DiagnosticSuggestion;
import com.maruseron.zeron.diagnostic.SourcePosition;
import com.maruseron.zeron.diagnostic.SourceSpan;

import java.util.Objects;

public final class DiagnosticFormatter {
    @FunctionalInterface
    public interface SourceText {
        String line(String sourcePath, int lineNumber);
    }

    private DiagnosticFormatter() {}

    public static String format(final Diagnostic diagnostic, final SourceText sourceText) {
        return format(diagnostic, sourceText, false);
    }

    public static String format(final Diagnostic diagnostic, final SourceText sourceText, final boolean colorize) {
        return format(diagnostic, sourceText, colorize, false);
    }

    public static String format(
            final Diagnostic diagnostic, final SourceText sourceText, final boolean colorize, final boolean verbose) {
        Objects.requireNonNull(diagnostic);
        return format(DiagnosticRecord.of(diagnostic), sourceText, colorize, verbose);
    }

    public static String format(final DiagnosticRecord record, final SourceText sourceText) {
        return format(record, sourceText, false);
    }

    public static String format(final DiagnosticRecord record, final SourceText sourceText, final boolean colorize) {
        return format(record, sourceText, colorize, false);
    }

    public static String format(
            final DiagnosticRecord record, final SourceText sourceText, final boolean colorize, final boolean verbose) {
        Objects.requireNonNull(record);
        Objects.requireNonNull(sourceText);

        final var span = record.primarySpan();
        final var location = location(span.sourcePath(), span.start());
        final var severity = record.severity().name().toLowerCase(java.util.Locale.ROOT);
        final var severityColor = switch (record.severity()) {
            case ERROR -> "31";
            case WARNING -> "33";
            case INFO -> "36";
        };
        final var output = new StringBuilder(colorize ? AnsiColor.apply(location, "36") : location)
                .append(": ")
                .append(colorize ? AnsiColor.apply(severity, severityColor) : severity)
                .append(colorize ? AnsiColor.apply("[" + record.code() + "]", "35") : "[" + record.code() + "]")
                .append(": ")
                .append(record.message());

        final var sourceLine = span.start().column() == null
                ? null
                : sourceText.line(span.sourcePath(), span.start().line());
        if (sourceLine != null) appendExcerpt(output, span, sourceLine, colorize);

        for (final var label : record.related()) {
            output.append(System.lineSeparator())
                    .append("  = ")
                    .append(colorize ? AnsiColor.apply("label", "33") : "label")
                    .append(": ")
                    .append(label.label())
                    .append(" (")
                    .append(location(label.span().sourcePath(), label.span().start()))
                    .append(')');
        }
        for (final var note : record.notes()) {
            output.append(System.lineSeparator())
                    .append("  = ")
                    .append(colorize ? AnsiColor.apply("note", "36") : "note")
                    .append(": ")
                    .append(note.message());
        }
        for (final var help : record.helps()) {
            output.append(System.lineSeparator())
                    .append("  = ")
                    .append(colorize ? AnsiColor.apply("help", "32") : "help")
                    .append(": ")
                    .append(help.message());
        }
        for (final var suggestion : record.suggestions()) {
            output.append(System.lineSeparator())
                    .append("  = ")
                    .append(colorize ? AnsiColor.apply("suggestion", "32") : "suggestion")
                    .append(": ")
                    .append(suggestion.title());
            if (!suggestion.rationale().isBlank()) {
                output.append(System.lineSeparator()).append("    ").append(suggestion.rationale());
            }
            appendReplacementPreview(output, suggestion, verbose);
        }
        return output.toString();
    }

    public static String format(final Diagnostic diagnostic) {
        return format(diagnostic, (path, line) -> null);
    }

    private static void appendReplacementPreview(
            final StringBuilder output, final DiagnosticSuggestion suggestion, final boolean verbose) {
        for (final var edit : suggestion.edits()) {
            final var replacement = edit.replacement();
            if (!verbose) {
                // A compact preview only for the single determined repair, and only when the text
                // fits on one bounded line. Everything else waits for verbose output.
                if (suggestion.edits().size() != 1
                        || !suggestion.isDetermined()
                        || replacement.contains("\n")
                        || replacement.length() > 40) {
                    continue;
                }
            }
            output.append(System.lineSeparator()).append("    replacement: ").append(replacement);
        }
    }

    private static void appendExcerpt(
            final StringBuilder output, final SourceSpan span, final String sourceLine, final boolean colorize) {
        final var lineNumber = span.start().line();
        final var lineNumberWidth = Integer.toString(lineNumber).length();
        final var expandedLine = expandTabs(sourceLine);
        final var startColumn = displayColumn(sourceLine, span.start().column());
        final var endColumn = span.end().line() == lineNumber && span.end().column() != null
                ? displayColumn(sourceLine, span.end().column())
                : expandedLine.length();
        final var markerWidth = Math.max(1, endColumn - startColumn);
        output.append(System.lineSeparator())
                .append("  --> ")
                .append(location(span.sourcePath(), span.start()))
                .append(System.lineSeparator())
                .append(" ".repeat(lineNumberWidth + 3))
                .append('|')
                .append(System.lineSeparator())
                .append("  ")
                .append(String.format(java.util.Locale.ROOT, "%" + lineNumberWidth + "d", lineNumber))
                .append(" | ")
                .append(colorize ? AnsiSyntaxHighlighter.highlight(expandedLine) : expandedLine)
                .append(System.lineSeparator())
                .append(" ".repeat(lineNumberWidth + 3))
                .append("| ")
                .append(" ".repeat(startColumn))
                .append(
                        colorize
                                ? AnsiColor.apply("^" + "~".repeat(markerWidth - 1), "31")
                                : "^" + "~".repeat(markerWidth - 1));
    }

    private static String location(final String sourcePath, final SourcePosition position) {
        final var path = sourcePath == null ? "<input>" : sourcePath;
        return path + ":" + position.line() + (position.column() == null ? "" : ":" + position.column());
    }

    private static int displayColumn(final String line, final int oneBasedColumn) {
        var column = 0;
        for (var index = 0; index < Math.min(line.length(), oneBasedColumn - 1); index++) {
            column += line.charAt(index) == '\t' ? 4 - column % 4 : 1;
        }
        return column;
    }

    private static String expandTabs(final String line) {
        final var expanded = new StringBuilder();
        for (var index = 0; index < line.length(); index++) {
            if (line.charAt(index) == '\t') {
                expanded.append(" ".repeat(4 - expanded.length() % 4));
            } else {
                expanded.append(line.charAt(index));
            }
        }
        return expanded.toString();
    }
}
