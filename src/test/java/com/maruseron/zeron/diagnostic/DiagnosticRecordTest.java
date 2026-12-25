package com.maruseron.zeron.diagnostic;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class DiagnosticRecordTest {
    private static SourceSpan span(final String path, final int startColumn, final int startOffset,
                                   final int endColumn, final int endOffset) {
        return new SourceSpan(path,
                new SourcePosition(1, startColumn, startOffset),
                new SourcePosition(1, endColumn, endOffset));
    }

    @Test
    public void preservesRelatedOrderAndOmitsIncompleteOrBlankEntries() {
        final var primary = span("src/Main.zn", 1, 0, 3, 2);
        final var diagnostic = new Diagnostic(
                DiagnosticCatalog.CHECKED_IMMUTABILITY_NOT_SATISFIED.code(),
                Severity.ERROR, "Immutable class is not deeply immutable.", primary,
                List.of(
                        new DiagnosticLabel(span("src/Other.zn", 4, 10, 8, 14),
                                "first related cause"),
                        new DiagnosticLabel(SourceSpan.line("src/Other.zn", 2), "incomplete"),
                        new DiagnosticLabel(span("src/Other.zn", 3, 5, 4, 6), "   "),
                        new DiagnosticLabel(span("src/Other.zn", 1, 0, 2, 1),
                                "second related cause")),
                List.of(), List.of());

        final var record = DiagnosticRecord.of(diagnostic);

        assertEquals(2, record.related().size());
        assertEquals("first related cause", record.related().get(0).label());
        assertEquals("second related cause", record.related().get(1).label());
        assertEquals("src/Other.zn", record.related().get(0).span().sourcePath());
        assertTrue(record.explanation().isPresent());
        assertFalse(record.explanation().get().summary().isBlank());
        assertFalse(record.explanation().get().summary().contains("`"));
    }

    @Test
    public void omitsExplanationWhenTheCodeHasNoCatalogEntry() {
        final var diagnostic = new Diagnostic(new DiagnosticCode("ZR9999"), Severity.ERROR,
                "Unknown diagnostic.", span("src/Main.zn", 1, 0, 1, 1),
                List.of(), List.of(), List.of());

        final var record = DiagnosticRecord.of(diagnostic);

        assertTrue(record.related().isEmpty());
        assertTrue(record.explanation().isEmpty());
    }
}
