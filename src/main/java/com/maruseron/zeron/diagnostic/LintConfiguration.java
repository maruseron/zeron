package com.maruseron.zeron.diagnostic;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/// One configuration scope for lint levels (ZEP-0221). A scope may mention groups and individual
/// rules; within the scope, a rule entry overrides a group entry. Higher scopes are represented by
/// [LintPolicy], which resolves them in order.
public final class LintConfiguration {
    public static final LintConfiguration EMPTY = new LintConfiguration(Map.of(), Map.of());

    private final Map<LintGroup, LintLevel> groups;
    private final Map<DiagnosticCode, LintLevel> rules;

    private LintConfiguration(final Map<LintGroup, LintLevel> groups,
                              final Map<DiagnosticCode, LintLevel> rules) {
        this.groups = Map.copyOf(groups);
        this.rules = Map.copyOf(rules);
    }

    public Builder toBuilder() {
        final var builder = new Builder();
        groups.forEach(builder::group);
        rules.forEach(builder::rule);
        return builder;
    }

    /// The level this scope assigns to a rule, applying the scope-local rule-over-group precedence.
    Optional<LintLevel> lookup(final LintRule rule) {
        final var ruleLevel = rules.get(rule.code());
        if (ruleLevel != null) return Optional.of(ruleLevel);
        return Optional.ofNullable(groups.get(rule.group()));
    }

    public Map<LintGroup, LintLevel> groups() {
        return groups;
    }

    public Map<DiagnosticCode, LintLevel> rules() {
        return rules;
    }

    public boolean isEmpty() {
        return groups.isEmpty() && rules.isEmpty();
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private final Map<LintGroup, LintLevel> groups = new LinkedHashMap<>();
        private final Map<DiagnosticCode, LintLevel> rules = new LinkedHashMap<>();

        public Builder group(final LintGroup group, final LintLevel level) {
            groups.put(Objects.requireNonNull(group), Objects.requireNonNull(level));
            return this;
        }

        public Builder rule(final DiagnosticCode code, final LintLevel level) {
            rules.put(Objects.requireNonNull(code), Objects.requireNonNull(level));
            return this;
        }

        public LintConfiguration build() {
            if (groups.isEmpty() && rules.isEmpty()) return EMPTY;
            return new LintConfiguration(groups, rules);
        }
    }
}
