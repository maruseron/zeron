package com.maruseron.zeron.diagnostic;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class DiagnosticSuggestionTest {
    private static SourceSpan span(final Integer startOffset, final Integer endOffset) {
        return new SourceSpan("src/Main.zn",
                new SourcePosition(1, startOffset == null ? null : startOffset + 1, startOffset),
                new SourcePosition(1, endOffset == null ? null : endOffset + 1, endOffset));
    }

    private static Diagnostic diagnostic(final List<DiagnosticSuggestion> suggestions) {
        return new Diagnostic(new DiagnosticCode("ZR2014"), Severity.ERROR, "message",
                span(0, 1), List.of(), List.of(), List.of(), suggestions);
    }

    @Test
    public void derivesPreferredStateFromOneDeterminedSuggestionOnly() {
        final var determined = DiagnosticSuggestion.determined("Fix it", "Exact repair.",
                new DiagnosticEdit(span(0, 1), "x"));
        final var candidate = DiagnosticSuggestion.candidate("Try it", "One option.",
                new DiagnosticEdit(span(0, 1), "y"));

        assertTrue(diagnostic(List.of(determined)).preferredSuggestion().isPresent());
        assertFalse(diagnostic(List.of(candidate)).preferredSuggestion().isPresent());
        assertFalse(diagnostic(List.of(determined, determined)).preferredSuggestion().isPresent());
        assertFalse(diagnostic(List.of()).preferredSuggestion().isPresent());
    }

    @Test
    public void rejectsEditsWithoutOffsetsOrOutsideTheDocument() {
        final var missingOffsets = DiagnosticSuggestion.determined("Fix", "Exact.",
                new DiagnosticEdit(span(null, null), "x"));
        final var pastEnd = DiagnosticSuggestion.determined("Fix", "Exact.",
                new DiagnosticEdit(span(4, 9), "x"));
        assertFalse(missingOffsets.isApplicable(10));
        assertFalse(pastEnd.isApplicable(8));
        assertTrue(pastEnd.isApplicable(9));
    }

    @Test
    public void rejectsOverlappingEditsButAllowsTwoInsertionsAtOnePosition() {
        final var overlapping = DiagnosticSuggestion.determined("Fix", "Exact.",
                new DiagnosticEdit(span(0, 5), "a"),
                new DiagnosticEdit(span(3, 8), "b"));
        final var insertions = DiagnosticSuggestion.determined("Fix", "Exact.",
                new DiagnosticEdit(span(3, 3), "a"),
                new DiagnosticEdit(span(3, 3), "b"));
        final var nestedInsertion = DiagnosticSuggestion.determined("Fix", "Exact.",
                new DiagnosticEdit(span(1, 4), "a"),
                new DiagnosticEdit(span(2, 2), "b"));

        assertFalse(overlapping.isApplicable(20));
        assertTrue(insertions.isApplicable(20));
        assertFalse(nestedInsertion.isApplicable(20));
    }

    @Test
    public void suggestionRequiresAtLeastOneEdit() {
        try {
            new DiagnosticSuggestion("Fix", "Exact.", List.of(), DiagnosticApplicability.DETERMINED);
            throw new AssertionError("Expected an empty suggestion to be rejected.");
        } catch (final IllegalArgumentException expected) {
            assertEquals("A diagnostic suggestion requires at least one edit.", expected.getMessage());
        }
    }
}
