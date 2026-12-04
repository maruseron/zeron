package com.maruseron.zeron;

import com.maruseron.zeron.diagnostic.Diagnostic;
import com.maruseron.zeron.diagnostic.DiagnosticFormatter;
import com.maruseron.zeron.diagnostic.Severity;

import java.util.HashSet;
import java.util.List;

/// Presents collected diagnostics after provenance mapping. Filtering is presentation-only: the
/// compiler still produced every diagnostic, and `:warnings` only decides what the prompt shows.
final class ReplDiagnostics {
    enum Mode { USER, ALL, SUMMARY, OFF }

    private ReplDiagnostics() {}

    static void print(final List<ReplSubmission.MappedDiagnostic> diagnostics, final Mode mode,
                      final boolean colorize) {
        final var seen = new HashSet<String>();
        var suppressedGenerated = 0;
        var suppressedLibrary = 0;
        var errorCount = 0;
        var warningCount = 0;
        for (final var mapped : diagnostics) {
            if (!seen.add(key(mapped.diagnostic()))) continue;
            final var diagnostic = mapped.diagnostic();
            if (diagnostic.severity() == Severity.ERROR) errorCount++;
            else if (diagnostic.severity() == Severity.WARNING) warningCount++;
            final var text = DiagnosticFormatter.format(diagnostic, Zeron::sourceLine, colorize);
            if (diagnostic.severity() == Severity.ERROR) {
                System.out.println(text);
                continue;
            }
            switch (mapped.origin()) {
                case USER -> {
                    if (mode == Mode.USER || mode == Mode.ALL) System.out.println(text);
                }
                case GENERATED -> {
                    if (mode == Mode.ALL) {
                        System.out.println(text);
                    } else if (mode == Mode.USER) {
                        suppressedGenerated++;
                    }
                }
                case LIBRARY -> {
                    if (mode == Mode.ALL) {
                        System.out.println(text);
                    } else if (mode == Mode.USER) {
                        suppressedLibrary++;
                    }
                }
            }
        }
        if (mode == Mode.SUMMARY) {
            System.out.println("REPL diagnostics: " + errorCount + " error(s), "
                    + warningCount + " warning(s).");
            return;
        }
        if (mode == Mode.USER) {
            if (suppressedGenerated > 0) {
                System.out.println(suppressedGenerated
                        + " generated-scaffolding warning(s) suppressed; use :warnings all to see them.");
            }
            if (suppressedLibrary > 0) {
                System.out.println(suppressedLibrary
                        + " library warning(s) suppressed; use :warnings all to see them.");
            }
        }
    }

    private static String key(final Diagnostic diagnostic) {
        return diagnostic.code().value() + "|" + diagnostic.primarySpan() + "|"
                + diagnostic.message();
    }
}
