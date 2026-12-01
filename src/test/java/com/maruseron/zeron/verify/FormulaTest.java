package com.maruseron.zeron.verify;

import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.scan.Scanner;
import com.maruseron.zeron.scan.Token;
import org.junit.Test;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class FormulaTest {
    private static final Token X = token("x");
    private static final Token Y = token("y");
    private static final Term INT_X = new Term.Path(X, List.of(), ScalarType.INT);
    private static final Term INT_Y = new Term.Path(Y, List.of(), ScalarType.INT);
    private static final Term ZERO = new Term.Constant(ScalarType.INT, 0);

    @Test
    public void normalizationIsIdempotentAndOrderIndependent() {
        final var first = Formulas.and(
                Formulas.atom(Formula.CompareOperator.LESS, ZERO, INT_X),
                Formulas.atom(Formula.CompareOperator.LESS_EQUAL, INT_X, INT_Y));
        final var second = Formulas.and(
                Formulas.atom(Formula.CompareOperator.LESS_EQUAL, INT_X, INT_Y),
                Formulas.atom(Formula.CompareOperator.LESS, ZERO, INT_X));
        assertEquals(first, second);
        assertEquals(first.canonicalKey(), second.canonicalKey());
        assertEquals(first, Formulas.normalize(first));
    }

    @Test
    public void negationOrientsComparisonsAndSimplifiesJunctions() {
        final var less = Formulas.atom(Formula.CompareOperator.LESS, ZERO, INT_X);
        final var negated = Formulas.not(less);
        assertEquals(Formulas.atom(Formula.CompareOperator.LESS_EQUAL, INT_X, ZERO), negated);
        final var equal = Formulas.atom(Formula.CompareOperator.EQUAL, INT_X, ZERO);
        assertEquals(Formula.FALSE, Formulas.and(equal, Formulas.not(equal)));
        assertEquals(Formula.TRUE, Formulas.or(equal, Formulas.not(equal)));
        assertEquals(less, Formulas.not(Formulas.not(less)));
    }

    @Test
    public void groundAtomsFold() {
        final var atom = new Formula.Atom(Formula.CompareOperator.LESS,
                new Term.Constant(ScalarType.INT, 1),
                new Term.Constant(ScalarType.INT, 2));
        assertEquals(Formula.TRUE, Formulas.normalize(atom));
        assertEquals(Formula.FALSE, Formulas.normalize(Formulas.not(atom)));
    }

    @Test
    public void factsDecideByStructuralLookupAndNegation() {
        final var less = Formulas.atom(Formula.CompareOperator.LESS, ZERO, INT_X);
        final var context = FactContext.empty().assume(less);
        assertEquals(Truth.TRUE, context.decide(less));
        assertEquals(Truth.FALSE, context.decide(Formulas.not(less)));
        assertEquals(Truth.UNKNOWN, context.decide(
                Formulas.atom(Formula.CompareOperator.LESS, ZERO, INT_Y)));
        assertFalse(context.isUnreachable());
    }

    @Test
    public void contradictoryAssumptionsMakeTheContextUnreachable() {
        final var less = Formulas.atom(Formula.CompareOperator.LESS, ZERO, INT_X);
        final var context = FactContext.empty().assume(less).assume(Formulas.not(less));
        assertTrue(context.isUnreachable());
        assertEquals(Truth.UNKNOWN, context.decide(less));
        assertEquals(Truth.UNKNOWN, context.entails(Formula.TRUE, Formula.FALSE));
    }

    @Test
    public void entailmentUsesThePremise() {
        final var less = Formulas.atom(Formula.CompareOperator.LESS, ZERO, INT_X);
        final var context = FactContext.empty();
        assertEquals(Truth.TRUE, context.entails(less, less));
        assertEquals(Truth.UNKNOWN, context.entails(Formula.TRUE, less));
        final var equality = Formulas.atom(Formula.CompareOperator.EQUAL, INT_X, INT_Y);
        assertEquals(Truth.TRUE, context.entails(equality,
                Formulas.atom(Formula.CompareOperator.EQUAL, INT_Y, INT_X)));
    }

    @Test
    public void joinRetainsOnlySharedFacts() {
        final var less = Formulas.atom(Formula.CompareOperator.LESS, ZERO, INT_X);
        final var equal = Formulas.atom(Formula.CompareOperator.EQUAL, INT_Y, ZERO);
        final var left = FactContext.empty().assume(less).assume(equal);
        final var right = FactContext.empty().assume(less);
        final var joined = left.join(right);
        assertEquals(Truth.TRUE, joined.decide(less));
        assertEquals(Truth.UNKNOWN, joined.decide(equal));
        assertEquals(Truth.TRUE, left.join(FactContext.unreachable()).decide(equal));
        assertTrue(left.join(FactContext.empty()).isUnreachable() == false);
    }

    @Test
    public void invalidationRemovesThePathAndItsChildren() {
        final var root = Formulas.atom(Formula.CompareOperator.LESS, ZERO, INT_X);
        final var child = Formulas.atom(Formula.CompareOperator.LESS, ZERO,
                new Term.Path(X, List.of("field"), ScalarType.INT));
        final var other = Formulas.atom(Formula.CompareOperator.LESS, ZERO, INT_Y);
        final var context = FactContext.empty().assumeAll(List.of(root, child, other));
        final var invalidated = context.invalidate((Term.Path) INT_X);
        assertEquals(Truth.UNKNOWN, invalidated.decide(root));
        assertEquals(Truth.UNKNOWN, invalidated.decide(child));
        assertEquals(Truth.TRUE, invalidated.decide(other));
    }

    @Test
    public void constantEvaluationMatchesRuntimeSemantics() {
        assertEquals(new ConstantEvaluator.Eval(true, Integer.MIN_VALUE),
                ConstantEvaluator.evaluate(parseExpression("2147483647 + 1")));
        assertEquals(new ConstantEvaluator.Eval(true, true),
                ConstantEvaluator.evaluate(parseExpression("not false")));
        assertEquals(new ConstantEvaluator.Eval(true, true),
                ConstantEvaluator.evaluate(parseExpression("\"a\" == \"a\"")));
        assertEquals(true, ConstantEvaluator.evaluate(parseExpression("7 / 0")).known() == false);
        assertEquals(new ConstantEvaluator.Eval(true, false),
                ConstantEvaluator.evaluate(parseExpression("false and 1 / 0 == 0")));
        assertEquals(new ConstantEvaluator.Eval(true, -0.0),
                ConstantEvaluator.evaluate(parseExpression("-0.0")));
    }

    @Test
    public void validatorEvaluationCanBindValue() {
        final var validator = parseExpression("value > 0");
        assertEquals(new ConstantEvaluator.Eval(true, true),
                ConstantEvaluator.evaluate(validator, Map.of("value", 5)));
        assertEquals(new ConstantEvaluator.Eval(true, false),
                ConstantEvaluator.evaluate(validator, Map.of("value", -1)));
    }

    private static Expr parseExpression(final String source) {
        final var parsed = Parser.of(Scanner.from("fn probe(): Boolean = " + source + ";",
                "probe.zn").scanTokens()).parseCompilationUnitWithDiagnostics("probe.zn");
        assertTrue(parsed.diagnostics().toString(), parsed.diagnostics().isEmpty());
        final var function = (com.maruseron.zeron.ast.Stmt.Function) parsed.compilationUnit()
                .declarations().getFirst();
        return ((com.maruseron.zeron.ast.Stmt.Return) function.body().getFirst()).value();
    }

    private static Token token(final String name) {
        return new Token(com.maruseron.zeron.scan.TokenType.IDENTIFIER, name, null,
                name.length() + 1);
    }
}
