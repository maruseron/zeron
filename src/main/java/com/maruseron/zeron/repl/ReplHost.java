package com.maruseron.zeron.repl;

import com.maruseron.zeron.diagnostic.Diagnostic;

import java.util.List;

public interface ReplHost {
    void beginReplSubmission();

    void setSuppressStageWarnings(boolean suppress);

    void rememberSource(String sourcePath, String source);

    void reportParseDiagnostics(List<Diagnostic> diagnostics);

    void reportResolutionDiagnostic(Diagnostic diagnostic);

    boolean hadError();

    String sourceLine(String sourcePath, int lineNumber);

    void debug(String message);
}
