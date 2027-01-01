package com.maruseron.zeron.repl;

import com.maruseron.zeron.diagnostic.Diagnostic;
import com.maruseron.zeron.diagnostic.DiagnosticCode;
import com.maruseron.zeron.diagnostic.DiagnosticEdit;
import com.maruseron.zeron.diagnostic.DiagnosticSuggestion;
import com.maruseron.zeron.diagnostic.Severity;
import com.maruseron.zeron.diagnostic.SourcePosition;
import com.maruseron.zeron.diagnostic.SourceSpan;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class ReplDiagnosticsTest {
    private final ByteArrayOutputStream output = new ByteArrayOutputStream();
    private PrintStream originalOut;

    @Before
    public void captureOutput() {
        originalOut = System.out;
        System.setOut(new PrintStream(output, true, StandardCharsets.UTF_8));
    }

    @After
    public void restoreOutput() {
        System.setOut(originalOut);
    }

    @Test
    public void userModeHidesGeneratedWarningsAndDedupesUserOnes() {
        final var diagnostics = List.of(
                mapped(warning("user warning"), ReplSubmission.Origin.USER),
                mapped(warning("user warning"), ReplSubmission.Origin.USER),
                mapped(warning("generated warning"), ReplSubmission.Origin.GENERATED));

        ReplDiagnostics.print(diagnostics, ReplDiagnostics.Mode.USER, false);

        final var transcript = output.toString(StandardCharsets.UTF_8);
        assertTrue(transcript, transcript.contains("user warning"));
        assertFalse(transcript, transcript.contains("generated warning"));
        assertFalse(transcript, transcript.contains("suppressed"));
        assertTrue(transcript, transcript.indexOf("user warning") == transcript.lastIndexOf("user warning"));
    }

    @Test
    public void allModeShowsGeneratedWarnings() {
        ReplDiagnostics.print(
                List.of(
                        mapped(warning("user warning"), ReplSubmission.Origin.USER),
                        mapped(warning("generated warning"), ReplSubmission.Origin.GENERATED)),
                ReplDiagnostics.Mode.ALL,
                false);

        final var transcript = output.toString(StandardCharsets.UTF_8);
        assertTrue(transcript, transcript.contains("user warning"));
        assertTrue(transcript, transcript.contains("generated warning"));
    }

    @Test
    public void summaryModeReportsCountsOnly() {
        ReplDiagnostics.print(
                List.of(
                        mapped(error("first"), ReplSubmission.Origin.USER),
                        mapped(error("second"), ReplSubmission.Origin.USER),
                        mapped(warning("warning"), ReplSubmission.Origin.USER)),
                ReplDiagnostics.Mode.SUMMARY,
                false);

        final var transcript = output.toString(StandardCharsets.UTF_8);
        assertTrue(transcript, transcript.contains("REPL diagnostics: 2 error(s), 1 warning(s)."));
        assertTrue(transcript, transcript.contains("first"));
        assertFalse(transcript, transcript.contains("warning[ZR3011]"));
    }

    @Test
    public void offModeStillReportsErrors() {
        ReplDiagnostics.print(
                List.of(
                        mapped(error("visible error"), ReplSubmission.Origin.USER),
                        mapped(warning("hidden warning"), ReplSubmission.Origin.USER)),
                ReplDiagnostics.Mode.OFF,
                false);

        final var transcript = output.toString(StandardCharsets.UTF_8);
        assertTrue(transcript, transcript.contains("visible error"));
        assertFalse(transcript, transcript.contains("hidden warning"));
    }

    @Test
    public void rendersSuggestionsAsHelpText() {
        final var suggestion = DiagnosticSuggestion.determined(
                "use the declared name",
                "The binding is spelled differently.",
                new DiagnosticEdit(
                        new SourceSpan("<test>", new SourcePosition(1, 1, 0), new SourcePosition(1, 4, 3)), "answer"));
        final var diagnostic = new Diagnostic(
                new DiagnosticCode("ZR2001"),
                Severity.ERROR,
                "Unknown symbol",
                span(),
                List.of(),
                List.of(),
                List.of(),
                List.of(suggestion));
        ReplDiagnostics.print(
                List.of(mapped(diagnostic, ReplSubmission.Origin.USER)), ReplDiagnostics.Mode.USER, false);

        final var transcript = output.toString(StandardCharsets.UTF_8);
        assertTrue(transcript, transcript.contains("suggestion: use the declared name"));
        assertTrue(transcript, transcript.contains("The binding is spelled differently."));
    }

    private static ReplSubmission.MappedDiagnostic mapped(
            final Diagnostic diagnostic, final ReplSubmission.Origin origin) {
        return new ReplSubmission.MappedDiagnostic(diagnostic, origin);
    }

    private static Diagnostic warning(final String message) {
        return new Diagnostic(
                new DiagnosticCode("ZR3011"), Severity.WARNING, message, span(), List.of(), List.of(), List.of());
    }

    private static Diagnostic error(final String message) {
        return new Diagnostic(
                new DiagnosticCode("ZR2001"), Severity.ERROR, message, span(), List.of(), List.of(), List.of());
    }

    private static SourceSpan span() {
        return new SourceSpan("<test>", new SourcePosition(1, 1, 0), new SourcePosition(1, 1, 0));
    }
}
