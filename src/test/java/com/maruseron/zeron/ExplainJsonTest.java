package com.maruseron.zeron;

import com.maruseron.zeron.diagnostic.DiagnosticCode;
import com.maruseron.zeron.diagnostic.DiagnosticExplanations;
import com.maruseron.zeron.diagnostic.ExplanationFormatter;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class ExplainJsonTest {
    @Test
    public void jsonDocumentMatchesTheHumanExplanationBodyAndShape() {
        final var explanation = DiagnosticExplanations.find(new DiagnosticCode("ZR2014"))
                .orElseThrow();
        final var document = ExplainJson.render(explanation);

        assertTrue(document.startsWith("{\"schemaVersion\":1,\"code\":\"ZR2014\","
                + "\"title\":\"Type mismatch\",\"summary\":\""));
        assertTrue(document.contains("\"body\":" + DiagnosticsJson.quote(explanation.body())));
        assertTrue(document.contains("\"relatedCodes\":["));
        assertEquals(ExplanationFormatter.format(rawMarkdown("errorcode/ZR2014.md"), false),
                explanation.body());
        assertTrue(document.endsWith("]}\n"));
    }

    @Test
    public void cliExplainJsonPrintsTheDocumentAndRejectsUnknownCodes() throws Exception {
        final var output = new ByteArrayOutputStream();
        final var error = new ByteArrayOutputStream();
        final var originalOut = System.out;
        final var originalErr = System.err;
        try {
            System.setOut(new PrintStream(output, true, StandardCharsets.UTF_8));
            System.setErr(new PrintStream(error, true, StandardCharsets.UTF_8));
            assertEquals(0, Zeron.runCli("explain", "--json", "ZR2014"));
            assertEquals(64, Zeron.runCli("explain", "--json", "ZR9999"));
            assertEquals(64, Zeron.runCli("explain", "--json", "--json", "ZR2014"));
        } finally {
            System.setOut(originalOut);
            System.setErr(originalErr);
        }
        final var document = output.toString(StandardCharsets.UTF_8);
        assertTrue(document, document.contains("\"code\":\"ZR2014\""));
        assertTrue(document, document.contains("\"summary\":"));
        assertTrue(document, document.contains("\"body\":"));
        assertTrue(error.toString(StandardCharsets.UTF_8)
                .contains("Unknown Zeron diagnostic code: ZR9999"));
    }

    private static String rawMarkdown(final String resource) {
        try (final var stream = ExplainJsonTest.class.getClassLoader()
                .getResourceAsStream(resource)) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (final Exception exception) {
            throw new IllegalStateException(exception);
        }
    }
}
