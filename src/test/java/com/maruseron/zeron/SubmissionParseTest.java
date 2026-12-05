package com.maruseron.zeron;

import com.maruseron.zeron.ast.SubmissionCompleteness;
import com.maruseron.zeron.ast.SubmissionParse;
import com.maruseron.zeron.ast.UnitKind;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class SubmissionParseTest {
    @Test
    public void classifiesCompleteExpressionsAndDeclarations() {
        final var expression = SubmissionParse.parse("1 + 2", "<test>");
        assertEquals(SubmissionCompleteness.COMPLETE, expression.completeness());
        assertEquals(1, expression.units().size());
        assertEquals(UnitKind.EXPRESSION, expression.units().getFirst().kind());
        assertTrue(expression.units().getFirst().declaredNames().isEmpty());

        final var declaration = SubmissionParse.parse("let answer = 40", "<test>");
        assertEquals(SubmissionCompleteness.COMPLETE, declaration.completeness());
        assertEquals(UnitKind.DECLARATION, declaration.units().getFirst().kind());
        assertEquals(java.util.List.of("answer"),
                declaration.units().getFirst().declaredNames());
    }

    @Test
    public void waitsForOpenConstructsAndTrailingOperators() {
        final var openGroup = SubmissionParse.parse("(10 +", "<test>");
        assertEquals(SubmissionCompleteness.INCOMPLETE, openGroup.completeness());
        assertTrue(openGroup.expectedConstruct(), openGroup.expectedConstruct().contains("')'"));

        final var openString = SubmissionParse.parse("\"unterminated", "<test>");
        assertEquals(SubmissionCompleteness.INCOMPLETE, openString.completeness());

        final var openComment = SubmissionParse.parse("/* open", "<test>");
        assertEquals(SubmissionCompleteness.INCOMPLETE, openComment.completeness());

        final var missingInitializer = SubmissionParse.parse("let answer =", "<test>");
        assertEquals(SubmissionCompleteness.INCOMPLETE, missingInitializer.completeness());

        final var trailingOperator = SubmissionParse.parse("1 +", "<test>");
        assertEquals(SubmissionCompleteness.INCOMPLETE, trailingOperator.completeness());
    }

    @Test
    public void reportsDefiniteMistakesInsteadOfWaiting() {
        final var unmatchedCloser = SubmissionParse.parse("1 + 2)", "<test>");
        assertEquals(SubmissionCompleteness.MALFORMED, unmatchedCloser.completeness());
        assertTrue(unmatchedCloser.expectedConstruct(),
                unmatchedCloser.expectedConstruct().contains("unmatched ')'"));

        final var misplacedSemicolon = SubmissionParse.parse("let answer = ;", "<test>");
        assertEquals(SubmissionCompleteness.MALFORMED, misplacedSemicolon.completeness());
    }

    @Test
    public void treatsPastesOfCompleteSnippetsAsComplete() {
        assertEquals(SubmissionCompleteness.COMPLETE,
                SubmissionParse.parse("let a = 1; let b = 2; a + b", "<test>").completeness());
        assertEquals(SubmissionCompleteness.COMPLETE,
                SubmissionParse.parse("fn one(): Int = 1; fn two(): Int = 2; one() + two()",
                        "<test>").completeness());
        assertTrue(SubmissionParse.parse("let a = 1; let b =", "<test>").completeness()
                != SubmissionCompleteness.COMPLETE);
    }

    @Test
    public void recordsUnitBoundariesAndNames() {
        final var result = SubmissionParse.parse("let answer = 40;\nlet copied = answer;", "<test>");
        assertEquals(SubmissionCompleteness.COMPLETE, result.completeness());
        assertEquals(2, result.units().size());
        assertEquals(UnitKind.DECLARATION, result.units().get(0).kind());
        assertEquals(UnitKind.DECLARATION, result.units().get(1).kind());
        assertEquals(java.util.List.of("answer"), result.units().get(0).declaredNames());
        assertEquals(java.util.List.of("copied"), result.units().get(1).declaredNames());
        assertEquals(1, result.units().get(0).span().start().line());
        assertEquals(2, result.units().get(1).span().start().line());

        final var expression = SubmissionParse.parse("40 + 2", "<test>");
        assertEquals(UnitKind.EXPRESSION, expression.units().getFirst().kind());
        assertEquals(1, expression.units().getFirst().span().start().line());
    }
}
