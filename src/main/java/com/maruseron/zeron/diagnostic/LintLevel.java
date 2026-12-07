package com.maruseron.zeron.diagnostic;

import java.util.Locale;
import java.util.Optional;

/// The effective level of a lint rule (ZEP-0221). `allow` reports nothing, `warn` reports a warning,
/// and `deny` reports a non-throwing error-severity diagnostic that fails the invocation.
public enum LintLevel {
    ALLOW("allow"),
    WARN("warn"),
    DENY("deny");

    private final String manifestName;

    LintLevel(final String manifestName) {
        this.manifestName = manifestName;
    }

    public String manifestName() {
        return manifestName;
    }

    public static Optional<LintLevel> fromManifestName(final String value) {
        if (value == null) return Optional.empty();
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "allow" -> Optional.of(ALLOW);
            case "warn" -> Optional.of(WARN);
            case "deny" -> Optional.of(DENY);
            default -> Optional.empty();
        };
    }
}
