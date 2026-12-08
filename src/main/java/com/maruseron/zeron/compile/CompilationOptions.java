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

    /// Lets `auto` lower eligible matches to the bootstrapped direct form instead of the chain. The
    /// gate passed on 2026-12-08 under the revised ZEP-0183 size criterion: at most 340 bytes of net
    /// host growth per class, fewer code elements, fewer branches, frames within one of the chain, and
    /// direct-form throughput within 1.5× of the chain. `auto` never selects the restart form, which
    /// measured 1.35–1.52× slower. See the class-file quality inventory and
    /// `MatchDispatchMeasurementTest` before changing this.
    public static final boolean AUTO_TYPE_SWITCH_GATE_PASSED = true;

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
