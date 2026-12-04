package com.maruseron.zeron.diagnostic;

/// Whether a diagnostic suggestion is a determined repair or one contextual candidate among
/// alternatives (ZEP-0193). Only a diagnostic with exactly one determined suggestion is preferred.
public enum DiagnosticApplicability {
    DETERMINED,
    CANDIDATE;

    public String wireName() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }
}
