package com.maruseron.zeron.diagnostic;

import java.util.List;
import java.util.Objects;

/// Resolves a lint's effective level across configuration scopes (ZEP-0221). Scopes are ordered
/// highest priority first: command line, selected target, project. Within a scope a per-rule entry
/// overrides a group entry; the first scope that mentions a rule determines its level.
public final class LintPolicy {
    public static final LintPolicy DEFAULT = new LintPolicy(List.of());

    private final List<LintConfiguration> scopes;

    public LintPolicy(final List<LintConfiguration> scopes) {
        this.scopes = List.copyOf(scopes);
    }

    public static LintPolicy of(final LintConfiguration... scopes) {
        return new LintPolicy(List.of(scopes));
    }

    public List<LintConfiguration> scopes() {
        return scopes;
    }

    public LintLevel levelFor(final LintRule rule) {
        Objects.requireNonNull(rule);
        for (final var scope : scopes) {
            final var configured = scope.lookup(rule);
            if (configured.isPresent()) return configured.get();
        }
        return rule.defaultLevel();
    }

    public LintLevel levelFor(final DiagnosticCode code) {
        final var rule = LintRegistry.find(code)
                .orElseThrow(() -> new IllegalArgumentException("Unknown lint code: " + code));
        return levelFor(rule);
    }

    /// Re-levels only the rules that would otherwise emit, which is useful for callers that want
    /// to layer a CLI override without repeating the manifest policy.
    public LintPolicy withHighestPriority(final LintConfiguration scope) {
        if (scope.isEmpty()) return this;
        final var layered = new java.util.ArrayList<LintConfiguration>(scopes.size() + 1);
        layered.add(scope);
        layered.addAll(scopes);
        return new LintPolicy(layered);
    }
}
