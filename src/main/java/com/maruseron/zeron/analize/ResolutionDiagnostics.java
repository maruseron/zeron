package com.maruseron.zeron.analize;

import com.maruseron.zeron.diagnostic.Diagnostic;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.diagnostic.RunDiagnostics;
import com.maruseron.zeron.domain.ResolutionError;
import com.maruseron.zeron.scan.Token;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

final class ResolutionDiagnostics {
    private final RunDiagnostics shared;
    private final List<Diagnostic> errors = new ArrayList<>();

    ResolutionDiagnostics() {
        this(new RunDiagnostics());
    }

    ResolutionDiagnostics(final RunDiagnostics shared) {
        this.shared = Objects.requireNonNull(shared);
    }

    /// The single resolution-abort policy point. The per-run diagnostics object owns how a fatal
    /// resolution error leaves the current declaration; declaration boundaries catch it.
    void abort(final ResolutionError error) {
        throw error;
    }

    void record(final ResolutionError error, final String sourcePath) {
        errors.add(error.toDiagnostic(sourcePath));
    }

    void lint(final Token token, final DiagnosticCatalog.Entry entry, final String message) {
        shared.lint(Diagnostic.atSpan(entry, token.span(), token.span().sourcePath(), message));
    }

    void lint(final Diagnostic diagnostic) {
        shared.lint(diagnostic);
    }

    void debug(final Supplier<String> message) {
        shared.debug(message);
    }

    List<Diagnostic> warnings() {
        return shared.warnings();
    }

    List<Diagnostic> drainLintErrors() {
        return shared.drainLintErrors();
    }

    RunDiagnostics shared() {
        return shared;
    }

    List<Diagnostic> snapshot() {
        return List.copyOf(errors);
    }
}
