package com.maruseron.zeron.repl;

import com.maruseron.zeron.diagnostic.Diagnostic;
import com.maruseron.zeron.diagnostic.DiagnosticCode;
import com.maruseron.zeron.diagnostic.Severity;
import com.maruseron.zeron.diagnostic.SourcePosition;
import com.maruseron.zeron.diagnostic.SourceSpan;
import com.maruseron.zeron.domain.IntDescriptor;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class ReplSubmissionTest {
    @Test
    public void buildsAnExpressionWrapper() {
        final var submission = ReplSubmission.build(
                "count = count + 1",
                false,
                false,
                null,
                List.of("import zeron.collections.ArrayList;"),
                List.of("fn increment(value: Int): Int = value + 1"),
                List.of(new ReplSubmission.Parameter("count", IntDescriptor.INT, true)),
                "ZeronRepl2",
                2);

        assertEquals("ZeronRepl2.zn", submission.sourcePath);
        assertEquals("ZeronRepl2.zn#user", submission.userSourcePath);
        assertTrue(submission.source, submission.source.contains("import zeron.collections.ArrayList;"));
        assertTrue(submission.source, submission.source.contains("fn increment(value: Int): Int"));
        assertTrue(submission.source, submission.source.contains("fn zeronReplEval("));
        assertTrue(submission.source, submission.source.contains("let zeronReplResult2 = (\ncount = count + 1\n);"));
        assertEquals("count = count + 1", submission.userLine(1));
        assertEquals("count = count + 1", submission.userSource());
    }

    @Test
    public void mapsUserGeneratedAndLibraryDiagnostics() {
        final var submission =
                ReplSubmission.build("1 + 2", false, false, null, List.of(), List.of(), List.of(), "ZeronRepl3", 3);

        final var user = submission.map(diagnostic("ZeronRepl3.zn", 3, 5));
        assertEquals(ReplSubmission.Origin.USER, user.origin());
        assertEquals("ZeronRepl3.zn#user", user.diagnostic().primarySpan().sourcePath());
        assertEquals(1, user.diagnostic().primarySpan().start().line());

        final var generated = submission.map(diagnostic("ZeronRepl3.zn", 1, 4));
        assertEquals(ReplSubmission.Origin.GENERATED, generated.origin());
        assertEquals("ZeronRepl3.zn", generated.diagnostic().primarySpan().sourcePath());

        final var library = submission.map(diagnostic("stdlib/Core.zn", 2, 1));
        assertEquals(ReplSubmission.Origin.LIBRARY, library.origin());
    }

    private static Diagnostic diagnostic(final String path, final int line, final int column) {
        return new Diagnostic(
                new DiagnosticCode("ZR2001"),
                Severity.ERROR,
                "message",
                new SourceSpan(path, new SourcePosition(line, column, null), new SourcePosition(line, column, null)),
                List.of(),
                List.of(),
                List.of());
    }
}
