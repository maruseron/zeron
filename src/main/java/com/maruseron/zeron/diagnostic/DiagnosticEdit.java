package com.maruseron.zeron.diagnostic;

import java.util.Objects;

/// One source edit inside a [DiagnosticSuggestion] (ZEP-0193). An edit replaces exactly the text
/// covered by `span` with `replacement`; an empty span is an insertion at that position.
public record DiagnosticEdit(SourceSpan span, String replacement) {
    public DiagnosticEdit {
        Objects.requireNonNull(span, "A diagnostic edit requires a source span.");
        Objects.requireNonNull(replacement, "A diagnostic edit requires replacement text.");
    }

    /// Whether the edit can be applied to a document of `documentLength` UTF-16 units. Spans without
    /// offsets, negative or inverted offsets, and offsets past the end of the document are not
    /// applicable. The language server drops an inapplicable suggestion instead of failing.
    public boolean isApplicable(final int documentLength) {
        final var start = span.start().offset();
        final var end = span.end().offset();
        if (start == null || end == null) return false;
        return start >= 0 && end >= start && end <= documentLength;
    }
}
