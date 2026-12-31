package com.maruseron.zeron.diagnostic;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

/// Per-run diagnostics state shared by the parser, resolver, and compiler. It owns the effective
/// lint policy, warnings, denied lint errors, de-duplication keys, and the optional debug sink.
/// Phases never read or write CLI globals; the CLI and language server render the snapshots and
/// pass policy and sinks in when they create the run.
public final class RunDiagnostics {
    private final LintPolicy lintPolicy;
    private final Consumer<Diagnostic> warningSink;
    private final Consumer<String> debugSink;
    private final List<Diagnostic> warnings = new ArrayList<>();
    private final HashSet<String> warningKeys = new HashSet<>();
    private final List<Diagnostic> lintErrors = new ArrayList<>();
    private final HashSet<String> lintErrorKeys = new HashSet<>();

    public RunDiagnostics() {
        this(LintPolicy.DEFAULT, null, null);
    }

    public RunDiagnostics(final LintPolicy lintPolicy) {
        this(lintPolicy, null, null);
    }

    public RunDiagnostics(final LintPolicy lintPolicy, final Consumer<Diagnostic> warningSink) {
        this(lintPolicy, warningSink, null);
    }

    /// `warningSink` may print or record findings as the CLI requires; phases only record them.
    /// `debugSink` is non-null only when debug tracing is enabled for this run.
    public RunDiagnostics(
            final LintPolicy lintPolicy, final Consumer<Diagnostic> warningSink, final Consumer<String> debugSink) {
        this.lintPolicy = lintPolicy == null ? LintPolicy.DEFAULT : lintPolicy;
        this.warningSink = warningSink;
        this.debugSink = debugSink;
    }

    public LintPolicy lintPolicy() {
        return lintPolicy;
    }

    public void warning(final Diagnostic diagnostic) {
        Objects.requireNonNull(diagnostic);
        final var key = dedupeKey(diagnostic);
        if (!warningKeys.add(key)) return;
        warnings.add(diagnostic);
        if (warningSink != null) warningSink.accept(diagnostic);
    }

    public List<Diagnostic> warnings() {
        return List.copyOf(warnings);
    }

    /// Reports one lint rule at the offending token. `allow` produces nothing, `warn` records a
    /// warning, and `deny` records a non-throwing error-severity diagnostic that the resolver
    /// merges into its error list.
    public void lint(final Diagnostic diagnostic) {
        Objects.requireNonNull(diagnostic);
        final var rule = LintRegistry.find(diagnostic.code()).orElse(null);
        if (rule == null) {
            warning(diagnostic);
            return;
        }
        switch (lintPolicy.levelFor(rule)) {
            case ALLOW -> {}
            case WARN -> warning(diagnostic);
            case DENY -> {
                final var key = dedupeKey(diagnostic);
                if (!lintErrorKeys.add(key)) return;
                lintErrors.add(new Diagnostic(
                        diagnostic.code(),
                        Severity.ERROR,
                        diagnostic.message(),
                        diagnostic.primarySpan(),
                        diagnostic.labels(),
                        diagnostic.notes(),
                        diagnostic.helps(),
                        diagnostic.suggestions()));
            }
        }
    }

    /// Returns the deny-level lint diagnostics produced since the previous drain and clears them.
    /// The resolver drains once per compilation, including parser- and symbol-table-local lints.
    public List<Diagnostic> drainLintErrors() {
        if (lintErrors.isEmpty()) return List.of();
        final var drained = List.copyOf(lintErrors);
        lintErrors.clear();
        lintErrorKeys.clear();
        return drained;
    }

    public boolean debugEnabled() {
        return debugSink != null;
    }

    public void debug(final Supplier<String> message) {
        if (debugSink == null) return;
        debugSink.accept(Objects.requireNonNull(message).get());
    }

    private static String dedupeKey(final Diagnostic diagnostic) {
        return diagnostic.code() + "|" + diagnostic.primarySpan() + "|" + diagnostic.message();
    }
}
