package com.maruseron.zeron.diagnostic;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/// ZEP-0241: one diagnostic view shared by terminal rendering, JSON emission, and the language
/// server. Related locations preserve producer emission order and omit entries without a complete
/// source range or a non-empty label. The explanation reference carries only the catalog summary;
/// the diagnostic's own code is the lookup key.
public record DiagnosticRecord(
        DiagnosticCode code,
        Severity severity,
        String message,
        SourceSpan primarySpan,
        List<RelatedLocation> related,
        List<DiagnosticNote> notes,
        List<DiagnosticHelp> helps,
        List<DiagnosticSuggestion> suggestions,
        Optional<ExplanationReference> explanation) {

    public record RelatedLocation(SourceSpan span, String label) {
        public RelatedLocation {
            Objects.requireNonNull(span);
            Objects.requireNonNull(label);
        }
    }

    public record ExplanationReference(String summary) {
        public ExplanationReference {
            Objects.requireNonNull(summary);
        }
    }

    public DiagnosticRecord {
        Objects.requireNonNull(code);
        Objects.requireNonNull(severity);
        Objects.requireNonNull(message);
        Objects.requireNonNull(primarySpan);
        related = List.copyOf(related);
        notes = List.copyOf(notes);
        helps = List.copyOf(helps);
        suggestions = List.copyOf(suggestions);
        explanation = explanation == null ? Optional.empty() : explanation;
    }

    public static DiagnosticRecord of(final Diagnostic diagnostic) {
        Objects.requireNonNull(diagnostic);
        final var related = new ArrayList<RelatedLocation>();
        for (final var label : diagnostic.labels()) {
            final var span = label.span();
            if (!hasCompleteLocation(span)) continue;
            if (label.message().trim().isEmpty()) continue;
            if (span.equals(diagnostic.primarySpan()) && label.message().startsWith("at ")) continue;
            related.add(new RelatedLocation(span, label.message()));
        }
        final var explanation = DiagnosticExplanations.summary(diagnostic.code())
                .map(ExplanationReference::new);
        return new DiagnosticRecord(diagnostic.code(), diagnostic.severity(), diagnostic.message(),
                diagnostic.primarySpan(), related, diagnostic.notes(), diagnostic.helps(),
                diagnostic.suggestions(), explanation);
    }

    public static boolean hasCompleteRange(final SourceSpan span) {
        if (span == null || span.sourcePath() == null || span.sourcePath().isBlank()) return false;
        final var start = span.start();
        final var end = span.end();
        return start.column() != null && start.offset() != null
                && end.column() != null && end.offset() != null;
    }

    private static boolean hasCompleteLocation(final SourceSpan span) {
        return hasCompleteRange(span);
    }
}
