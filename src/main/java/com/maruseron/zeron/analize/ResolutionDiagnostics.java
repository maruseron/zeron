package com.maruseron.zeron.analize;

import com.maruseron.zeron.diagnostic.Diagnostic;

import java.util.ArrayList;
import java.util.List;

final class ResolutionDiagnostics {
    private final List<Diagnostic> errors = new ArrayList<>();

    /// The single resolution-abort policy point. The per-run diagnostics object owns how a fatal
    /// resolution error leaves the current declaration; declaration boundaries catch it.
    void abort(final ResolutionError error) {
        throw error;
    }

    void record(final ResolutionError error, final String sourcePath) {
        errors.add(error.toDiagnostic(sourcePath));
    }

    List<Diagnostic> snapshot() {
        return List.copyOf(errors);
    }
}
