package com.maruseron.zeron.verify;

import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.scan.TokenType;

import java.util.Map;

/**
 * A constant evaluator whose results match Zeron runtime semantics: integer arithmetic wraps,
 * division and remainder by zero are {@code UNKNOWN}, equality uses value equality for strings and
 * the documented signed-zero-sensitive behavior for floats, and short-circuit evaluation is
 * preserved.
 */
public final class ConstantEvaluator {
    private ConstantEvaluator() {}

    public record Eval(boolean known, Object value) {
        static final Eval UNKNOWN = new Eval(false, null);

        static Eval of(final Object value) {
            return new Eval(true, value);
        }
    }

    /** Evaluates an expression with no bindings. */
    public static Eval evaluate(final Expr expression) {
        return evaluate(expression, Map.of());
    }

    /** Evaluates an expression with the given binding constants. */
    public static Eval evaluate(final Expr expression, final Map<String, Object> bindings) {
        return switch (expression) {
            case Expr.Literal literal -> literal.value == null ? Eval.UNKNOWN
                    : Eval.of(normalizeLiteral(literal.value));
            case Expr.Grouping grouping -> evaluate(grouping.expression, bindings);
            case Expr.Unsafe unsafe -> evaluate(unsafe.expression, bindings);
            case Expr.Variable variable -> {
                final var value = bindings.get(variable.name.lexeme());
                yield value == null ? Eval.UNKNOWN : Eval.of(value);
            }
            case Expr.Unary unary -> evaluateUnary(unary, bindings);
            case Expr.Binary binary -> evaluateBinary(binary, bindings);
            case Expr.Logical logical -> evaluateLogical(logical, bindings);
            default -> Eval.UNKNOWN;
        };
    }

    private static Object normalizeLiteral(final Object value) {
        // Zeron's `Int` is a 32-bit integer and `Long` a 64-bit integer; Java already represents
        // them exactly. Char literals participate as their code point, matching the runtime.
        if (value instanceof Character character) return (int) character;
        return value;
    }

    private static Eval evaluateUnary(final Expr.Unary unary, final Map<String, Object> bindings) {
        final var operand = evaluate(unary.right, bindings);
        if (!operand.known()) return Eval.UNKNOWN;
        final var value = operand.value();
        return switch (unary.operator.type()) {
            case PLUS -> switch (value) {
                case Integer _, Long _, Double _ -> operand;
                default -> Eval.UNKNOWN;
            };
            case MINUS -> switch (value) {
                case Integer integer -> Eval.of(-integer);
                case Long integer -> Eval.of(-integer);
                case Double floating -> Eval.of(-floating);
                default -> Eval.UNKNOWN;
            };
            case BANG, NOT -> value instanceof Boolean bool
                    ? Eval.of(!bool)
                    : Eval.UNKNOWN;
            case TILDE -> switch (value) {
                case Integer integer -> Eval.of(~integer);
                case Long integer -> Eval.of(~integer);
                default -> Eval.UNKNOWN;
            };
            default -> Eval.UNKNOWN;
        };
    }

    private static Eval evaluateLogical(final Expr.Logical logical,
                                        final Map<String, Object> bindings) {
        final var left = evaluate(logical.left, bindings);
        if (!left.known() || !(left.value() instanceof Boolean leftValue)) return Eval.UNKNOWN;
        if (logical.operator.type() == TokenType.AND && !leftValue) return Eval.of(false);
        if (logical.operator.type() == TokenType.OR && leftValue) return Eval.of(true);
        final var right = evaluate(logical.right, bindings);
        if (!right.known() || !(right.value() instanceof Boolean rightValue)) return Eval.UNKNOWN;
        return Eval.of(logical.operator.type() == TokenType.AND
                ? leftValue && rightValue : leftValue || rightValue);
    }

    private static Eval evaluateBinary(final Expr.Binary binary,
                                       final Map<String, Object> bindings) {
        final var left = evaluate(binary.left, bindings);
        final var right = evaluate(binary.right, bindings);
        if (!left.known() || !right.known()) return Eval.UNKNOWN;
        final var leftValue = left.value();
        final var rightValue = right.value();
        final var operator = binary.operator.type();
        if (operator == TokenType.EQUAL_EQUAL || operator == TokenType.BANG_EQUAL) {
            final Boolean equal = equalValues(leftValue, rightValue);
            if (equal == null) return Eval.UNKNOWN;
            return Eval.of(operator == TokenType.BANG_EQUAL ? !equal : equal);
        }
        if (operator == TokenType.PLUS && (leftValue instanceof String || rightValue instanceof String)) {
            if (!(leftValue instanceof String) || !(rightValue instanceof String)) return Eval.UNKNOWN;
            return Eval.of((String) leftValue + rightValue);
        }
        if (leftValue instanceof Integer leftInteger && rightValue instanceof Integer rightInteger) {
            return evaluateInt(operator, leftInteger, rightInteger);
        }
        if (leftValue instanceof Long leftLong && rightValue instanceof Long rightLong) {
            return evaluateLong(operator, leftLong, rightLong);
        }
        if (leftValue instanceof Double leftDouble && rightValue instanceof Double rightDouble) {
            return evaluateDouble(operator, leftDouble, rightDouble);
        }
        return Eval.UNKNOWN;
    }

    private static Boolean equalValues(final Object left, final Object right) {
        if (left instanceof String || right instanceof String) {
            return left instanceof String leftString && leftString.equals(right);
        }
        if (left instanceof Double leftDouble || right instanceof Double rightDouble) {
            return left instanceof Double leftValue && right instanceof Double rightValue
                    && Double.compare(leftValue, rightValue) == 0;
        }
        if (left instanceof Number leftNumber && right instanceof Number rightNumber) {
            return leftNumber.longValue() == rightNumber.longValue();
        }
        if (left instanceof Boolean && right instanceof Boolean) return left.equals(right);
        return null;
    }

    private static Eval evaluateInt(final TokenType operator, final int left, final int right) {
        return switch (operator) {
            case PLUS -> Eval.of(left + right);
            case MINUS -> Eval.of(left - right);
            case STAR -> Eval.of(left * right);
            case SLASH -> right == 0 ? Eval.UNKNOWN : Eval.of(left / right);
            case PERCENT -> right == 0 ? Eval.UNKNOWN : Eval.of(left % right);
            case AMPERSAND -> Eval.of(left & right);
            case PIPE -> Eval.of(left | right);
            case CARET -> Eval.of(left ^ right);
            case SHIFT_LEFT -> Eval.of(left << right);
            case SHIFT_RIGHT -> Eval.of(left >> right);
            case UNSIGNED_SHIFT_RIGHT -> Eval.of(left >>> right);
            case LESS -> Eval.of(left < right);
            case LESS_EQUAL -> Eval.of(left <= right);
            case GREATER -> Eval.of(left > right);
            case GREATER_EQUAL -> Eval.of(left >= right);
            default -> Eval.UNKNOWN;
        };
    }

    private static Eval evaluateLong(final TokenType operator, final long left, final long right) {
        return switch (operator) {
            case PLUS -> Eval.of(left + right);
            case MINUS -> Eval.of(left - right);
            case STAR -> Eval.of(left * right);
            case SLASH -> right == 0 ? Eval.UNKNOWN : Eval.of(left / right);
            case PERCENT -> right == 0 ? Eval.UNKNOWN : Eval.of(left % right);
            case AMPERSAND -> Eval.of(left & right);
            case PIPE -> Eval.of(left | right);
            case CARET -> Eval.of(left ^ right);
            case SHIFT_LEFT -> Eval.of(left << right);
            case SHIFT_RIGHT -> Eval.of(left >> right);
            case UNSIGNED_SHIFT_RIGHT -> Eval.of(left >>> right);
            case LESS -> Eval.of(left < right);
            case LESS_EQUAL -> Eval.of(left <= right);
            case GREATER -> Eval.of(left > right);
            case GREATER_EQUAL -> Eval.of(left >= right);
            default -> Eval.UNKNOWN;
        };
    }

    private static Eval evaluateDouble(final TokenType operator,
                                       final double left, final double right) {
        return switch (operator) {
            case PLUS -> Eval.of(left + right);
            case MINUS -> Eval.of(left - right);
            case STAR -> Eval.of(left * right);
            case SLASH -> right == 0 ? Eval.UNKNOWN : Eval.of(left / right);
            case PERCENT -> right == 0 ? Eval.UNKNOWN : Eval.of(left % right);
            case LESS -> Eval.of(left < right);
            case LESS_EQUAL -> Eval.of(left <= right);
            case GREATER -> Eval.of(left > right);
            case GREATER_EQUAL -> Eval.of(left >= right);
            default -> Eval.UNKNOWN;
        };
    }
}
