package com.maruseron.zeron.diagnostic;

import java.util.Objects;

/// Prose-only advice attached to a diagnostic. Repair candidates with source edits are
/// [DiagnosticSuggestion] values, not helps (ZEP-0193).
public record DiagnosticHelp(String message) {
    public DiagnosticHelp {
        Objects.requireNonNull(message);
    }
}
