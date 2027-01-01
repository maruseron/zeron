package com.maruseron.zeron.tooling;

import com.maruseron.zeron.diagnostic.Diagnostic;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.diagnostic.DiagnosticEdit;
import com.maruseron.zeron.diagnostic.DiagnosticHelp;
import com.maruseron.zeron.diagnostic.DiagnosticLabel;
import com.maruseron.zeron.diagnostic.DiagnosticNote;
import com.maruseron.zeron.diagnostic.DiagnosticSuggestion;
import com.maruseron.zeron.diagnostic.Severity;
import com.maruseron.zeron.diagnostic.SourcePosition;
import com.maruseron.zeron.diagnostic.SourceSpan;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class DiagnosticFormatterTest {
    @Test
    public void formatsCodedDiagnosticWithSourceExcerptUnderlineLabelsNotesAndHelp() {
        final var span = span("src/example.zn", 2, 9, 8, 2, 16, 15);
        final var diagnostic = new Diagnostic(
                DiagnosticCatalog.NAME_NOT_FOUND.code(),
                Severity.ERROR,
                "Name 'missing' was not found.",
                span,
                List.of(new DiagnosticLabel(span, "unknown name")),
                List.of(new DiagnosticNote("Names are case-sensitive.")),
                List.of(new DiagnosticHelp("Declare the value before using it.")));

        final var formatted =
                DiagnosticFormatter.format(diagnostic, (path, line) -> line == 2 ? "let x = missing;" : null);

        assertTrue(formatted.startsWith("src/example.zn:2:9: error[ZR2001]: Name 'missing' was not found."));
        assertTrue(formatted.contains(" 2 | let x = missing;"));
        assertTrue(formatted.contains("    |         ^~~~~~"));
        assertTrue(formatted.contains("  = note: Names are case-sensitive."));
        assertTrue(formatted.contains("  = help: Declare the value before using it."));
        assertTrue(formatted.contains("(src/example.zn:2:9)"));
    }

    @Test
    public void alignsCaretAfterTabsAndFormatsPathlessDiagnostics() {
        final var span = span(null, 1, 2, 1, 1, 3, 2);
        final var diagnostic = new Diagnostic(
                DiagnosticCatalog.EXPECTED_SYNTAX.code(),
                Severity.ERROR,
                "Expected expression.",
                span,
                List.of(),
                List.of(),
                List.of());

        final var formatted = DiagnosticFormatter.format(diagnostic, (path, line) -> "\t;");

        assertTrue(formatted.startsWith("<input>:1:2: error[ZR1101]: Expected expression."));
        assertTrue(formatted.contains(" 1 |     ;"));
        assertTrue(formatted.contains("    |     ^"));
    }

    @Test
    public void addsAnsiStylesToDiagnosticHeaderAndSourceExcerptWhenRequested() {
        final var span = span("src/example.zn", 1, 5, 4, 1, 10, 9);
        final var diagnostic = new Diagnostic(
                DiagnosticCatalog.NAME_NOT_FOUND.code(),
                Severity.ERROR,
                "Name 'value' was not found.",
                span,
                List.of(),
                List.of(),
                List.of());

        final var formatted = DiagnosticFormatter.format(diagnostic, (path, line) -> "let value = 1;", true);

        assertTrue(formatted.startsWith(
                "\u001b[36msrc/example.zn:1:5\u001b[0m: " + "\u001b[31merror\u001b[0m\u001b[35m[ZR2001]\u001b[0m:"));
        assertTrue(formatted.contains("\u001b[35mlet\u001b[0m value"));
        assertTrue(formatted.contains("\u001b[31m^~~~~\u001b[0m"));
    }

    @Test
    public void rendersSuggestionsWithRationaleAndAShortDeterminedPreview() {
        final var span = span("src/example.zn", 1, 1, 0, 1, 4, 3);
        final var suggestion = DiagnosticSuggestion.determined(
                "Rename to 'value'",
                "The name 'valu' is one edit away from a visible binding.",
                new DiagnosticEdit(span, "value"));
        final var diagnostic = new Diagnostic(
                DiagnosticCatalog.NAME_NOT_FOUND.code(),
                Severity.ERROR,
                "Name 'valu' was not found.",
                span,
                List.of(),
                List.of(),
                List.of(),
                List.of(suggestion));

        final var formatted = DiagnosticFormatter.format(diagnostic, (path, line) -> "val valu = 1;", false);

        assertTrue(formatted, formatted.contains("  = suggestion: Rename to 'value'"));
        assertTrue(formatted, formatted.contains("    The name 'valu' is one edit away from a visible binding."));
        assertTrue(formatted, formatted.contains("    replacement: value"));
    }

    @Test
    public void hidesLongOrAlternativeReplacementsUnlessVerbose() {
        final var span = span("src/example.zn", 1, 1, 0, 1, 1, 0);
        final var stub = DiagnosticSuggestion.determined(
                "Add the stub",
                "Required member.",
                new DiagnosticEdit(span, "public first(): Unit = ();\npublic second(): Unit = ();"));
        final var candidate = DiagnosticSuggestion.candidate(
                "Qualify with 'Color'", "Visible sum.", new DiagnosticEdit(span, "Color.Red"));
        final var diagnostic = new Diagnostic(
                DiagnosticCatalog.NAME_NOT_FOUND.code(),
                Severity.ERROR,
                "Missing member.",
                span,
                List.of(),
                List.of(),
                List.of(),
                List.of(stub, candidate));

        final var normal = DiagnosticFormatter.format(diagnostic, (path, line) -> null, false);
        final var verbose = DiagnosticFormatter.format(diagnostic, (path, line) -> null, false, true);

        assertTrue(normal, normal.contains("  = suggestion: Qualify with 'Color'"));
        assertFalse(normal, normal.contains("replacement:"));
        assertTrue(verbose, verbose.contains("public first(): Unit = ();"));
        assertTrue(verbose, verbose.contains("Color.Red"));
    }

    private static SourceSpan span(
            final String path,
            final int startLine,
            final int startColumn,
            final int startOffset,
            final int endLine,
            final int endColumn,
            final int endOffset) {
        return new SourceSpan(
                path,
                new SourcePosition(startLine, startColumn, startOffset),
                new SourcePosition(endLine, endColumn, endOffset));
    }
}
