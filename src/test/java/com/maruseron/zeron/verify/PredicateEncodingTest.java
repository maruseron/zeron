package com.maruseron.zeron.verify;

import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.scan.TokenType;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class PredicateEncodingTest {
    private static final Token VALUE = new Token(TokenType.IDENTIFIER, "value", null, 1);
    private static final Term PARAMETER = new Term.Path(VALUE, List.of(), ScalarType.INT);

    @Test
    public void roundTripsNormalizedPredicates() {
        final var formula = Formulas.and(
                Formulas.atom(Formula.CompareOperator.LESS,
                        new Term.Constant(ScalarType.INT, 0), PARAMETER),
                Formulas.atom(Formula.CompareOperator.LESS,
                        PARAMETER, new Term.Constant(ScalarType.INT, 100)));
        final var encoded = PredicateEncoding.encode(formula, PARAMETER);
        assertTrue(encoded, encoded.startsWith("1|"));
        assertEquals(formula, PredicateEncoding.decode(encoded, PARAMETER));
    }

    @Test
    public void roundTripsStringAndBooleanEquality() {
        final var stringValue = new Term.Path(
                new Token(TokenType.IDENTIFIER, "value", null, 2), List.of(), ScalarType.STRING);
        final var stringPredicate = Formulas.not(Formulas.atom(
                Formula.CompareOperator.EQUAL, stringValue,
                new Term.Constant(ScalarType.STRING, "")));
        assertEquals(stringPredicate, PredicateEncoding.decode(
                PredicateEncoding.encode(stringPredicate, stringValue), stringValue));

        final var booleanValue = new Term.Path(
                new Token(TokenType.IDENTIFIER, "value", null, 3), List.of(), ScalarType.BOOLEAN);
        final var booleanPredicate = Formulas.atom(Formula.CompareOperator.EQUAL,
                booleanValue, new Term.Constant(ScalarType.BOOLEAN, true));
        assertEquals(booleanPredicate, PredicateEncoding.decode(
                PredicateEncoding.encode(booleanPredicate, booleanValue), booleanValue));
    }

    @Test
    public void rejectsMemberPathsAndUnknownVersions() {
        final var member = new Term.Path(VALUE, List.of("field"), ScalarType.INT);
        final var formula = Formulas.atom(Formula.CompareOperator.LESS,
                new Term.Constant(ScalarType.INT, 0), member);
        assertNull(PredicateEncoding.encode(formula, PARAMETER));
        assertNull(PredicateEncoding.decode("9|T", PARAMETER));
        assertNull(PredicateEncoding.decode("1|garbage", PARAMETER));
    }

    @Test
    public void roundTripsCarrierLengthAndArithmeticTerms() {
        final var carrier = new Term.Carrier(PARAMETER);
        final var formula = Formulas.atom(Formula.CompareOperator.LESS,
                new Term.Sub(new Term.Length(carrier), new Term.Constant(ScalarType.INT, 1)),
                new Term.Constant(ScalarType.INT, 4));
        final var encoded = PredicateEncoding.encode(formula, carrier);
        assertEquals(formula, PredicateEncoding.decode(encoded, carrier));
    }
}
