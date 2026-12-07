package com.maruseron.zeron.compile;

import com.maruseron.zeron.diagnostic.LintPolicy;

import java.util.Objects;

/// Compiler policy that does not change source semantics or the public API index. Kept immutable
/// and threaded explicitly so tests and release builds can select a policy without global state.
public record CompilationOptions(MatchDispatchMode matchDispatchMode, LintPolicy lintPolicy) {
    public enum MatchDispatchMode {
        AUTO,
        CHAIN,
        TYPE_SWITCH;

        public static MatchDispatchMode parse(final String value) {
            return switch (value) {
                case "auto" -> AUTO;
                case "chain" -> CHAIN;
                case "type-switch" -> TYPE_SWITCH;
                default -> throw new IllegalArgumentException(
                        "match-dispatch must be 'auto', 'chain', or 'type-switch'.");
            };
        }
    }

    public static final CompilationOptions DEFAULT =
            new CompilationOptions(MatchDispatchMode.AUTO, LintPolicy.DEFAULT);

    /// Flips `auto` from the chain to the bootstrapped match path without changing the manifest
    /// schema. Kept `false` until the ZEP-0183 measurement gate passes.
    public static final boolean AUTO_TYPE_SWITCH_GATE_PASSED = false;

    public CompilationOptions {
        matchDispatchMode = Objects.requireNonNull(matchDispatchMode, "matchDispatchMode");
        lintPolicy = Objects.requireNonNull(lintPolicy, "lintPolicy");
    }

    public CompilationOptions(final MatchDispatchMode matchDispatchMode) {
        this(matchDispatchMode, LintPolicy.DEFAULT);
    }

    public CompilationOptions withLintPolicy(final LintPolicy policy) {
        return new CompilationOptions(matchDispatchMode, Objects.requireNonNull(policy));
    }
}
