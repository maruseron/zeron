package com.maruseron.zeron.diagnostic;

import java.util.List;
import java.util.Objects;

/// A contextual repair for one diagnostic occurrence (ZEP-0193). A suggestion carries a title, a
/// short rationale, one or more edits in the diagnosed document, and its applicability. It is an
/// explicit user choice: neither the compiler nor the language server applies it silently.
public record DiagnosticSuggestion(String title,
                                   String rationale,
                                   List<DiagnosticEdit> edits,
                                   DiagnosticApplicability applicability) {
    public DiagnosticSuggestion {
        Objects.requireNonNull(title, "A diagnostic suggestion requires a title.");
        Objects.requireNonNull(rationale, "A diagnostic suggestion requires a rationale.");
        Objects.requireNonNull(applicability, "A diagnostic suggestion requires an applicability.");
        edits = List.copyOf(edits);
        if (edits.isEmpty()) {
            throw new IllegalArgumentException("A diagnostic suggestion requires at least one edit.");
        }
    }

    public static DiagnosticSuggestion determined(final String title,
                                                  final String rationale,
                                                  final DiagnosticEdit... edits) {
        return new DiagnosticSuggestion(title, rationale, List.of(edits),
                DiagnosticApplicability.DETERMINED);
    }

    public static DiagnosticSuggestion candidate(final String title,
                                                 final String rationale,
                                                 final DiagnosticEdit... edits) {
        return new DiagnosticSuggestion(title, rationale, List.of(edits),
                DiagnosticApplicability.CANDIDATE);
    }

    public boolean isDetermined() {
        return applicability == DiagnosticApplicability.DETERMINED;
    }

    /// Whether every edit applies to a document of `documentLength` and no two edits overlap.
    public boolean isApplicable(final int documentLength) {
        if (edits.stream().anyMatch(edit -> !edit.isApplicable(documentLength))) return false;
        for (var index = 0; index < edits.size(); index++) {
            for (var other = index + 1; other < edits.size(); other++) {
                if (overlaps(edits.get(index), edits.get(other))) return false;
            }
        }
        return true;
    }

    private static boolean overlaps(final DiagnosticEdit left, final DiagnosticEdit right) {
        final var leftStart = left.span().start().offset();
        final var leftEnd = left.span().end().offset();
        final var rightStart = right.span().start().offset();
        final var rightEnd = right.span().end().offset();
        if (leftStart == null || leftEnd == null || rightStart == null || rightEnd == null) {
            return true;
        }
        // Two insertions at the same position are applied in order, not treated as an overlap.
        if (leftStart == leftEnd && rightStart == rightEnd) return false;
        return leftStart < rightEnd && rightStart < leftEnd;
    }
}
