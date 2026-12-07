package com.maruseron.zeron.diagnostic;

import java.util.Objects;

/// Metadata for one named lint rule (ZEP-0221). The code is the only stable configuration identity;
/// names appear in documentation and messages but are not accepted as manifest keys in version 1.
public record LintRule(DiagnosticCode code, String name, LintGroup group, LintLevel defaultLevel) {
    public LintRule {
        Objects.requireNonNull(code);
        Objects.requireNonNull(name);
        Objects.requireNonNull(group);
        Objects.requireNonNull(defaultLevel);
    }

    public DiagnosticCatalog.Entry catalogEntry() {
        return DiagnosticCatalog.find(code).orElseThrow(() ->
                new IllegalStateException("Lint rule " + code + " has no catalog entry."));
    }
}
