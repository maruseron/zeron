package com.maruseron.zeron.diagnostic;

import java.util.Locale;
import java.util.Optional;

/// A lint group (ZEP-0221). Groups are bulk defaults; a rule keeps its built-in default when no
/// applicable group entry mentions its group.
public enum LintGroup {
    CORRECTNESS("correctness"),
    STYLISTIC("stylistic"),
    PEDANTIC("pedantic");

    private final String manifestName;

    LintGroup(final String manifestName) {
        this.manifestName = manifestName;
    }

    public String manifestName() {
        return manifestName;
    }

    public static Optional<LintGroup> fromManifestName(final String value) {
        if (value == null) return Optional.empty();
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "correctness" -> Optional.of(CORRECTNESS);
            case "stylistic" -> Optional.of(STYLISTIC);
            case "pedantic" -> Optional.of(PEDANTIC);
            default -> Optional.empty();
        };
    }
}
