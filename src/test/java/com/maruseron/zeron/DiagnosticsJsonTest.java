package com.maruseron.zeron;

import com.maruseron.zeron.diagnostic.Diagnostic;
import com.maruseron.zeron.diagnostic.DiagnosticCode;
import com.maruseron.zeron.diagnostic.Severity;
import com.maruseron.zeron.diagnostic.SourcePosition;
import com.maruseron.zeron.diagnostic.SourceSpan;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class DiagnosticsJsonTest {
    private static Diagnostic diagnostic(final String path, final Severity severity,
                                         final String message) {
        return new Diagnostic(new DiagnosticCode("ZR2014"), severity, message,
                new SourceSpan(path, new SourcePosition(3, 4, 42), new SourcePosition(3, 10, 48)),
                List.of(), List.of(), List.of());
    }

    @Test
    public void emitsTheDocumentOnACleanCompilation() {
        assertEquals("{\"schemaVersion\":1,\"command\":\"build\",\"diagnostics\":[]}\n",
                DiagnosticsJson.render("build", List.of()));
    }

    @Test
    public void usesZeroBasedCoordinatesAndProjectRelativePaths() {
        final var document = DiagnosticsJson.render("test",
                List.of(diagnostic("root0/src/Main.zn", Severity.ERROR, "Type mismatch")));

        assertTrue(document, document.contains("\"path\":\"src/Main.zn\""));
        assertTrue(document, document.contains("\"range\":{\"start\":{\"offset\":42,\"line\":2,\"column\":3}"));
        assertTrue(document, document.contains("\"end\":{\"offset\":48,\"line\":2,\"column\":9}"));
        assertTrue(document, document.contains("\"severity\":\"error\""));
        assertTrue(document, document.contains("\"code\":\"ZR2014\""));
    }

    @Test
    public void escapesMessagesAndNormalizesWindowsPaths() {
        final var document = DiagnosticsJson.render("run",
                List.of(diagnostic("C:\\work\\a.zn", Severity.WARNING,
                        "Type \"mismatch\"\nnext\tline")));

        assertTrue(document, document.contains("\"severity\":\"warning\""));
        assertTrue(document, document.contains("\"path\":\"C:/work/a.zn\""));
        assertTrue(document, document.contains("Type \\\"mismatch\\\"\\nnext\\tline"));
    }

    @Test
    public void keepsNonAsciiMessagesUnescaped() {
        final var document = DiagnosticsJson.render("build",
                List.of(diagnostic("src/Ünïcode.zn", Severity.ERROR, "Tipo inválido — ünïcode")));

        assertTrue(document, document.contains("Tipo inválido — ünïcode"));
        assertTrue(document, document.contains("\"path\":\"src/Ünïcode.zn\""));
    }
}
