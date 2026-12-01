package com.maruseron.zeron.verify;

import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.scan.TokenType;

/**
 * Builds scalar formulas from guarded-newtype validator expressions. The builder accepts only the
 * stable subset: {@code value}, literals, comparisons, and Boolean conjunctions, disjunctions, and
 * negation. Anything else yields {@code null}, which means "not expressible in the fact IR".
 */
public final class Predicates {
    private Predicates() {}

    public static Formula fromValidator(final Expr validator, final Term valueTerm,
                                        final ScalarType carrier) {
        return switch (validator) {
            case Expr.Grouping grouping -> fromValidator(grouping.expression, valueTerm, carrier);
            case Expr.Unsafe unsafe -> fromValidator(unsafe.expression, valueTerm, carrier);
            case Expr.Variable variable -> {
                if (!variable.name.lexeme().equals("value")) yield null;
                yield carrier == ScalarType.BOOLEAN
                        ? Formulas.atom(Formula.CompareOperator.EQUAL, valueTerm,
                                new Term.Constant(ScalarType.BOOLEAN, true))
                        : null;
            }
            case Expr.Unary unary when unary.operator.type() == TokenType.NOT -> {
                final var operand = fromValidator(unary.right, valueTerm, carrier);
                yield operand == null ? null : Formulas.not(operand);
            }
            case Expr.Logical logical -> {
                final var left = fromValidator(logical.left, valueTerm, carrier);
                final var right = fromValidator(logical.right, valueTerm, carrier);
                if (left == null || right == null) yield null;
                yield logical.operator.type() == TokenType.AND
                        ? Formulas.and(left, right) : Formulas.or(left, right);
            }
            case Expr.Binary binary -> {
                final var operator = binary.operator.type();
                if (!isComparison(operator)) yield null;
                final var left = term(binary.left, valueTerm, carrier);
                final var right = term(binary.right, valueTerm, carrier);
                if (left == null || right == null) yield null;
                yield compare(operator, left, right);
            }
            default -> null;
        };
    }

    private static Term term(final Expr expression, final Term valueTerm,
                             final ScalarType carrier) {
        if (expression instanceof Expr.Grouping grouping) {
            return term(grouping.expression, valueTerm, carrier);
        }
        if (expression instanceof Expr.Unsafe unsafe) {
            return term(unsafe.expression, valueTerm, carrier);
        }
        if (expression instanceof Expr.Variable variable
                && variable.name.lexeme().equals("value")) return valueTerm;
        final var constant = ConstantEvaluator.evaluate(expression);
        if (!constant.known()) return null;
        final var scalar = scalarTypeOfValue(constant.value());
        return scalar == null ? null : new Term.Constant(scalar, constant.value());
    }

    private static boolean isComparison(final TokenType operator) {
        return operator == TokenType.EQUAL_EQUAL
                || operator == TokenType.BANG_EQUAL
                || operator == TokenType.LESS
                || operator == TokenType.LESS_EQUAL
                || operator == TokenType.GREATER
                || operator == TokenType.GREATER_EQUAL;
    }

    private static Formula compare(final TokenType operator, final Term left, final Term right) {
        return switch (operator) {
            case EQUAL_EQUAL -> equality(left, right);
            case BANG_EQUAL -> {
                final var equal = equality(left, right);
                yield equal == null ? null : Formulas.not(equal);
            }
            case LESS -> ordered(Formula.CompareOperator.LESS, left, right);
            case LESS_EQUAL -> ordered(Formula.CompareOperator.LESS_EQUAL, left, right);
            case GREATER -> ordered(Formula.CompareOperator.LESS, right, left);
            case GREATER_EQUAL -> ordered(Formula.CompareOperator.LESS_EQUAL, right, left);
            default -> null;
        };
    }

    private static Formula equality(final Term left, final Term right) {
        if (left.type() != right.type()) return null;
        return Formulas.atom(Formula.CompareOperator.EQUAL, left, right);
    }

    private static Formula ordered(final Formula.CompareOperator operator,
                                   final Term left, final Term right) {
        if (!isOrdered(left.type()) || left.type() != right.type()) return null;
        return Formulas.atom(operator, left, right);
    }

    private static boolean isOrdered(final ScalarType type) {
        return type == ScalarType.INT || type == ScalarType.LONG;
    }

    private static ScalarType scalarTypeOfValue(final Object value) {
        return switch (value) {
            case Integer _ -> ScalarType.INT;
            case Long _ -> ScalarType.LONG;
            case Boolean _ -> ScalarType.BOOLEAN;
            case String _ -> ScalarType.STRING;
            default -> null;
        };
    }
}
