package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.diagnostic.DiagnosticApplicability;
import com.maruseron.zeron.scan.Scanner;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/// ZEP-0193: unqualified sum-case diagnostics carry one contextual candidate per visible sum.
public final class SumCaseSuggestionTest {
    @Test
    public void offersOneCandidatePerVisibleSumAndNoPreferredSuggestion() {
        final var source = """
                type Color = Red | Blue;

                fn pick(): Color = Red();

                fn main() {}
                """;
        final var result = new ResolutionService().resolveWithDiagnostics(
                Parser.of(Scanner.from(source, "test.zn").scanTokens())
                        .parseCompilationUnit("test.zn").declarations());

        final var diagnostic = result.errors().stream()
                .filter(error -> error.message().contains("Unqualified sum case 'Red'"))
                .findFirst().orElseThrow(() -> new AssertionError(result.errors().toString()));

        assertFalse(diagnostic.suggestions().isEmpty());
        assertTrue(diagnostic.suggestions().stream()
                .allMatch(suggestion -> suggestion.applicability() == DiagnosticApplicability.CANDIDATE));
        assertEquals("Qualify with 'Color'", diagnostic.suggestions().getFirst().title());
        assertEquals("Color.Red", diagnostic.suggestions().getFirst().edits().getFirst().replacement());
        assertTrue(diagnostic.preferredSuggestion().isEmpty());
        assertTrue(diagnostic.suggestions().getFirst().isApplicable(200));
    }
}
