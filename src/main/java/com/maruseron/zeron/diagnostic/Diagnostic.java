package com.maruseron.zeron.diagnostic;

import com.maruseron.zeron.scan.Token;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public record Diagnostic(
        DiagnosticCode code,
        Severity severity,
        String message,
        SourceSpan primarySpan,
        List<DiagnosticLabel> labels,
        List<DiagnosticNote> notes,
        List<DiagnosticHelp> helps,
        List<DiagnosticSuggestion> suggestions) {

    public Diagnostic {
        Objects.requireNonNull(code);
        Objects.requireNonNull(severity);
        Objects.requireNonNull(message);
        Objects.requireNonNull(primarySpan);
        labels = List.copyOf(labels);
        notes = List.copyOf(notes);
        helps = List.copyOf(helps);
        suggestions = List.copyOf(suggestions);
    }

    /// Compatibility constructor for diagnostics without structured suggestions. New code that has
    /// the semantic facts for a repair should use the eight-argument form.
    public Diagnostic(final DiagnosticCode code,
                      final Severity severity,
                      final String message,
                      final SourceSpan primarySpan,
                      final List<DiagnosticLabel> labels,
                      final List<DiagnosticNote> notes,
                      final List<DiagnosticHelp> helps) {
        this(code, severity, message, primarySpan, labels, notes, helps, List.of());
    }

    public Diagnostic withHelps(List<DiagnosticHelp> helps) {
        return new Diagnostic(code, severity, message, primarySpan, labels, notes, helps, suggestions);
    }

    public Diagnostic withSuggestions(List<DiagnosticSuggestion> suggestions) {
        return new Diagnostic(code, severity, message, primarySpan, labels, notes, helps, suggestions);
    }

    public Diagnostic withSuggestion(DiagnosticSuggestion suggestion) {
        final var expanded = new java.util.ArrayList<>(suggestions);
        expanded.add(Objects.requireNonNull(suggestion));
        return withSuggestions(expanded);
    }

    /// Preferred state is derived centrally: exactly one determined suggestion, and no alternative
    /// candidates. A diagnostic with several suggestions or only candidates has no preferred action.
    public Optional<DiagnosticSuggestion> preferredSuggestion() {
        if (suggestions.size() != 1) return Optional.empty();
        final var suggestion = suggestions.getFirst();
        return suggestion.isDetermined() ? Optional.of(suggestion) : Optional.empty();
    }

    public static Diagnostic atToken(final DiagnosticCatalog.Entry entry,
                                     final Token token,
                                     final String sourcePath,
                                     final String message) {
        final var tokenSpan = token.span();
        final var span = tokenSpan.sourcePath() != null || sourcePath == null
                ? tokenSpan
                : new SourceSpan(sourcePath, tokenSpan.start(), tokenSpan.end());
        return new Diagnostic(entry.code(), entry.severity(), message, span,
                List.of(), List.of(), List.of(), List.of());
    }
}
