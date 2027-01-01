package com.maruseron.zeron.cli;

import com.maruseron.zeron.diagnostic.Diagnostic;
import com.maruseron.zeron.diagnostic.DiagnosticCode;
import com.maruseron.zeron.diagnostic.Severity;
import com.maruseron.zeron.diagnostic.SourcePosition;
import com.maruseron.zeron.diagnostic.SourceSpan;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class DiagnosticsJsonTest {
    private static Diagnostic diagnostic(final String path, final Severity severity, final String message) {
        return new Diagnostic(
                new DiagnosticCode("ZR2014"),
                severity,
                message,
                new SourceSpan(path, new SourcePosition(3, 4, 42), new SourcePosition(3, 10, 48)),
                List.of(),
                List.of(),
                List.of());
    }

    @Test
    public void emitsTheDocumentOnACleanCompilation() {
        assertEquals(
                "{\"schemaVersion\":1,\"command\":\"build\",\"diagnostics\":[]}\n",
                DiagnosticsJson.render("build", List.of()));
    }

    @Test
    public void usesZeroBasedCoordinatesAndProjectRelativePaths() {
        final var document = DiagnosticsJson.render(
                "test", List.of(diagnostic("root0/src/Main.zn", Severity.ERROR, "Type mismatch")));

        assertTrue(document, document.contains("\"path\":\"src/Main.zn\""));
        assertTrue(document, document.contains("\"range\":{\"start\":{\"offset\":42,\"line\":2,\"column\":3}"));
        assertTrue(document, document.contains("\"end\":{\"offset\":48,\"line\":2,\"column\":9}"));
        assertTrue(document, document.contains("\"severity\":\"error\""));
        assertTrue(document, document.contains("\"code\":\"ZR2014\""));
    }

    @Test
    public void escapesMessagesAndNormalizesWindowsPaths() {
        final var document = DiagnosticsJson.render(
                "run", List.of(diagnostic("C:\\work\\a.zn", Severity.WARNING, "Type \"mismatch\"\nnext\tline")));

        assertTrue(document, document.contains("\"severity\":\"warning\""));
        assertTrue(document, document.contains("\"path\":\"C:/work/a.zn\""));
        assertTrue(document, document.contains("Type \\\"mismatch\\\"\\nnext\\tline"));
    }

    @Test
    public void emitsTheOptionalSuggestionArrayWithEditsAndApplicability() {
        final var span =
                new SourceSpan("root0/src/Main.zn", new SourcePosition(2, 5, 12), new SourcePosition(2, 6, 13));
        final var suggestion = com.maruseron.zeron.diagnostic.DiagnosticSuggestion.determined(
                "Use 'value'",
                "A visible binding has this name.",
                new com.maruseron.zeron.diagnostic.DiagnosticEdit(span, "value"));
        final var diagnostic = new Diagnostic(
                new DiagnosticCode("ZR2001"),
                Severity.ERROR,
                "Unknown name",
                span,
                List.of(),
                List.of(),
                List.of(),
                List.of(suggestion));

        final var document = DiagnosticsJson.render("build", List.of(diagnostic));

        assertTrue(document, document.contains("\"suggestions\":[{\"title\":\"Use 'value'\""));
        assertTrue(document, document.contains("\"applicability\":\"determined\""));
        assertTrue(document, document.contains("\"newText\":\"value\""));
        assertTrue(document, document.contains("\"path\":\"src/Main.zn\""));
        assertTrue(document, document.contains("\"range\":{\"start\":{\"offset\":12,\"line\":1,\"column\":4}"));
    }

    @Test
    public void omitsTheSuggestionArrayWhenThereIsNoSuggestion() {
        final var document =
                DiagnosticsJson.render("test", List.of(diagnostic("src/Main.zn", Severity.ERROR, "Type mismatch")));

        assertFalse(document, document.contains("suggestions"));
    }

    @Test
    public void keepsNonAsciiMessagesUnescaped() {
        final var document = DiagnosticsJson.render(
                "build", List.of(diagnostic("src/Ünïcode.zn", Severity.ERROR, "Tipo inválido — ünïcode")));

        assertTrue(document, document.contains("Tipo inválido — ünïcode"));
        assertTrue(document, document.contains("\"path\":\"src/Ünïcode.zn\""));
    }

    @Test
    public void emitsRelatedLocationsAndExplanationSummaryInOrderAndSkipsIncompleteEntries() {
        final var primary =
                new SourceSpan("root0/src/Main.zn", new SourcePosition(1, 1, 0), new SourcePosition(1, 8, 7));
        final var related = new com.maruseron.zeron.diagnostic.DiagnosticLabel(
                new SourceSpan("root0/src/Other.zn", new SourcePosition(2, 3, 12), new SourcePosition(2, 6, 15)),
                "first related label");
        final var second = new com.maruseron.zeron.diagnostic.DiagnosticLabel(
                new SourceSpan("root0/src/Other.zn", new SourcePosition(3, 1, 20), new SourcePosition(3, 2, 21)),
                "second related label");
        final var incomplete = new com.maruseron.zeron.diagnostic.DiagnosticLabel(
                com.maruseron.zeron.diagnostic.SourceSpan.line("src/Other.zn", 4), "incomplete");
        final var blank = new com.maruseron.zeron.diagnostic.DiagnosticLabel(
                new SourceSpan("root0/src/Other.zn", new SourcePosition(4, 1, 30), new SourcePosition(4, 2, 31)), "  ");
        final var diagnostic = new Diagnostic(
                new DiagnosticCode("ZR2068"),
                Severity.ERROR,
                "Immutable class is not deeply immutable.",
                primary,
                List.of(related, incomplete, blank, second),
                List.of(),
                List.of());

        final var document = DiagnosticsJson.render("check", List.of(diagnostic));

        assertTrue(document, document.contains("\"related\":[{\"path\":\"src/Other.zn\""));
        assertTrue(document, document.contains("\"label\":\"first related label\""));
        assertTrue(document, document.contains("\"label\":\"second related label\""));
        assertFalse(document, document.contains("incomplete"));
        assertTrue(document, document.indexOf("first related label") < document.indexOf("second related label"));
        assertTrue(document, document.contains("\"explanation\":{\"summary\":"));
    }

    @Test
    public void omitsRelatedWhenOnlyIncompleteLabelsExistAndOmitsUnknownExplanation() {
        final var span = new SourceSpan("src/Main.zn", new SourcePosition(1, 1, 0), new SourcePosition(1, 2, 1));
        final var incomplete = new com.maruseron.zeron.diagnostic.DiagnosticLabel(
                com.maruseron.zeron.diagnostic.SourceSpan.line("src/Other.zn", 2), "line only");
        final var diagnostic = new Diagnostic(
                new DiagnosticCode("ZR9999"),
                Severity.ERROR,
                "Unknown diagnostic.",
                span,
                List.of(incomplete),
                List.of(),
                List.of());

        final var document = DiagnosticsJson.render("check", List.of(diagnostic));

        assertFalse(document, document.contains("related"));
        assertFalse(document, document.contains("explanation"));
    }
}
