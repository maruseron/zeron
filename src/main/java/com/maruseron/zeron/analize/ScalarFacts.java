package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.domain.BooleanDescriptor;
import com.maruseron.zeron.domain.IntDescriptor;
import com.maruseron.zeron.domain.IntrinsicId;
import com.maruseron.zeron.domain.LongDescriptor;
import com.maruseron.zeron.domain.NewtypeRepresentations;
import com.maruseron.zeron.domain.StringDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.scan.TokenType;
import com.maruseron.zeron.verify.ConstantEvaluator;
import com.maruseron.zeron.verify.FactContext;
import com.maruseron.zeron.verify.Formula;
import com.maruseron.zeron.verify.Formulas;
import com.maruseron.zeron.verify.ScalarType;
import com.maruseron.zeron.verify.Term;
import com.maruseron.zeron.verify.Truth;

import java.util.ArrayList;
import java.util.List;

/**
 * Bridges resolved source expressions to the scalar fact IR. This is the only place that knows how
 * a stable path, a newtype carrier, an array or string length, and a comparison spelling become a
 * typed term or atom.
 */
final class ScalarFacts {
    private ScalarFacts() {}

    record Comparison(Formula whenTrue, Formula whenFalse) {}

    /** The scalar facts valid at the current program point. */
    static FactContext context(final ResolutionContext context) {
        final var state = context.frame.flowState;
        return FactContext.of(state.scalarFacts(), !state.isReachable(), state.intervalDomain());
    }

    /**
     * The type-intrinsic facts contributed by the declared guarded-newtype type of an expression,
     * including nested carriers of the same value. These are derived from the type at each query,
     * so they are never invalidated by assignment.
     */
    static List<Formula> intrinsicFacts(final ResolutionContext context, final Expr expression) {
        final var facts = new ArrayList<Formula>();
        collectIntrinsicFacts(context, expression, facts, 0);
        return facts;
    }

    private static void collectIntrinsicFacts(final ResolutionContext context,
                                              final Expr expression,
                                              final List<Formula> facts,
                                              final int depth) {
        if (depth > 4) return;
        final var newtype = newtypeOf(context, expression.getType());
        if (newtype == null || newtype.validator() == null) return;
        final var carrier = scalarType(NewtypeRepresentations.resolveRead(expression.getType()));
        if (carrier == null) return;
        // The only exemption from call-boundary invalidation is a derived deeply immutable type.
        if (!TypeImmutability.isImmutable(context, expression.getType())) return;
        final var path = ExpressionFlowResolver.stablePath(context, expression);
        if (path == null) return;
        final var valueTerm = new Term.Carrier(new Term.Path(path.root(), path.members(), carrier));
        final var formula = validatorFormula(context, newtype, newtype.validator(), valueTerm);
        if (formula != null) facts.add(formula);
    }

    static Stmt.NewtypeDecl newtypeOf(final ResolutionContext context, final TypeDescriptor type) {
        if (type == null) return null;
        final var base = type instanceof com.maruseron.zeron.domain.NullableDescriptor nullable
                ? nullable.baseType() : type;
        final var name = switch (base) {
            case com.maruseron.zeron.domain.NominalDescriptor nominal -> nominal.name();
            case com.maruseron.zeron.domain.GenericDescriptor generic -> generic.baseType().name();
            default -> null;
        };
        return name == null ? null : context.newtypes.get(name);
    }

    /** The true and false facts established by a comparison condition, or {@code null}. */
    static Comparison comparison(final ResolutionContext context, final Expr.Binary binary) {
        final var operator = binary.operator.type();
        if (!isComparison(operator)) return null;
        final var left = term(context, binary.left);
        final var right = term(context, binary.right);
        if (left == null || right == null) return null;
        final var whenTrue = compare(operator, left, right);
        if (whenTrue == null) return null;
        return new Comparison(whenTrue, Formulas.not(whenTrue));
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
        if (left.equals(right) && operator != TokenType.BANG_EQUAL) {
            return Formulas.normalize(Formulas.atom(Formula.CompareOperator.LESS_EQUAL, left, right));
        }
        return switch (operator) {
            case EQUAL_EQUAL -> equality(left, right);
            case BANG_EQUAL -> equality(left, right) == null ? null
                    : Formulas.not(equality(left, right));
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

    /**
     * A term for an expression, or {@code null} when the expression is not a stable path, an
     * immutable structural observation, or a compile-time constant.
     */
    static Term term(final ResolutionContext context, final Expr expression) {
        return switch (expression) {
            case Expr.Grouping grouping -> term(context, grouping.expression);
            case Expr.Property property -> {
                final var length = lengthTerm(context, property);
                if (length != null) yield length;
                yield pathOrConstant(context, expression);
            }
            case Expr.Binary binary -> {
                final var arithmetic = arithmeticTerm(context, binary);
                if (arithmetic != null) yield arithmetic;
                yield pathOrConstant(context, expression);
            }
            case Expr.Unary unary -> {
                final var folded = ConstantEvaluator.evaluate(unary);
                if (folded.known()) yield pathOrConstant(context, unary);
                if (unary.operator.type() == TokenType.MINUS && unary.operatorCall() == null) {
                    final var value = term(context, unary.right);
                    if (value == null) yield null;
                    if (value.type() != ScalarType.INT && value.type() != ScalarType.LONG) yield null;
                    yield new Term.Neg(value);
                }
                yield pathOrConstant(context, unary);
            }
            default -> pathOrConstant(context, expression);
        };
    }

    /**
     * Forms an {@code Int} arithmetic term only when the current bounds exclude overflow. An
     * unformable term returns {@code null}, so facts that depend on it stay UNKNOWN.
     */
    private static Term arithmeticTerm(final ResolutionContext context, final Expr.Binary binary) {
        final var operator = binary.operator.type();
        if (operator != TokenType.PLUS && operator != TokenType.MINUS) return null;
        if (binary.operatorCall() != null) return null;
        if (!(binary.getType() instanceof IntDescriptor)) return null;
        if (!(NewtypeRepresentations.resolveRead(binary.left.getType()) instanceof IntDescriptor)
                || !(NewtypeRepresentations.resolveRead(binary.right.getType()) instanceof IntDescriptor)) {
            return null;
        }
        final var folded = ConstantEvaluator.evaluate(binary);
        if (folded.known()) return pathOrConstant(context, binary);
        final var left = term(context, binary.left);
        final var right = term(context, binary.right);
        if (left == null || right == null) return null;
        final var facts = context(context);
        final var leftRange = facts.interval(left).orElse(null);
        final var rightRange = facts.interval(right).orElse(null);
        if (leftRange == null || rightRange == null) return null;
        if (operator == TokenType.PLUS) {
            final long lower = leftRange.lower() + rightRange.lower();
            final long upper = leftRange.upper() + rightRange.upper();
            if (lower < Integer.MIN_VALUE || upper > Integer.MAX_VALUE) return null;
            return new Term.Add(left, right);
        }
        final long lower = leftRange.lower() - rightRange.upper();
        final long upper = leftRange.upper() - rightRange.lower();
        if (lower < Integer.MIN_VALUE || upper > Integer.MAX_VALUE) return null;
        return new Term.Sub(left, right);
    }

    private static Term lengthTerm(final ResolutionContext context, final Expr.Property property) {
        final var intrinsic = property.intrinsicOperation();
        if (intrinsic == null) return null;
        if (intrinsic.id() != IntrinsicId.ARRAY_LENGTH
                && intrinsic.id() != IntrinsicId.BYTE_ARRAY_LENGTH
                && intrinsic.id() != IntrinsicId.STRING_CODE_POINT_LENGTH) return null;
        final var receiver = ExpressionFlowResolver.stablePath(context, property.receiver);
        if (receiver == null) return null;
        return new Term.Length(new Term.Path(receiver.root(), receiver.members(), ScalarType.INT));
    }

    private static Term pathOrConstant(final ResolutionContext context, final Expr expression) {
        final var declared = expression.getType();
        if (declared != null && (declared instanceof com.maruseron.zeron.domain.NullableDescriptor
                || declared.isNullableTypeParameter())) return null;
        final var path = ExpressionFlowResolver.stablePath(context, expression);
        if (path != null) {
            final var newtype = newtypeOf(context, declared);
            final var carrier = scalarType(NewtypeRepresentations.resolveRead(declared));
            if (carrier == null) return null;
            final Term stable = new Term.Path(path.root(), path.members(), carrier);
            return newtype != null && newtype.validator() != null
                    ? new Term.Carrier(stable) : stable;
        }
        final var constant = ConstantEvaluator.evaluate(expression);
        if (!constant.known()) return null;
        final var scalar = scalarTypeOfValue(constant.value());
        if (scalar == null) return null;
        return new Term.Constant(scalar, constant.value());
    }

    /** Builds the formula of a guarded newtype validator with {@code value} bound to a term. */
    static Formula validatorFormula(final ResolutionContext context,
                                    final Stmt.NewtypeDecl newtype,
                                    final Expr validator,
                                    final Term valueTerm) {
        final var carrier = scalarType(NewtypeRepresentations.resolveRead(
                TypeDescriptor.ofName(newtype.name().lexeme())));
        if (carrier == null) return null;
        if (validator instanceof Expr.Literal literal
                && literal.value instanceof com.maruseron.zeron.domain.ImportedPredicate imported) {
            return com.maruseron.zeron.verify.PredicateEncoding.decode(
                    imported.encoding(), valueTerm);
        }
        return com.maruseron.zeron.verify.Predicates.fromValidator(
                validator, valueTerm, carrier);
    }

    static ScalarType scalarType(final TypeDescriptor type) {
        if (type == null) return null;
        if (type instanceof IntDescriptor) return ScalarType.INT;
        if (type instanceof LongDescriptor) return ScalarType.LONG;
        if (type instanceof BooleanDescriptor) return ScalarType.BOOLEAN;
        if (type instanceof StringDescriptor) return ScalarType.STRING;
        return null;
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

    /** Decides a required predicate under the current flow and the argument's own type facts. */
    static Truth decide(final ResolutionContext context, final Expr argument,
                        final Formula required) {
        var facts = context(context);
        if (context.frame.flowState.isReachable()) {
            facts = facts.assumeAll(intrinsicFacts(context, argument));
        }
        return facts.decide(required);
    }

    static Formula validatorFormulaFor(final ResolutionContext context,
                                       final Stmt.NewtypeDecl newtype,
                                       final Expr validator,
                                       final Expr argument) {
        final var term = term(context, argument);
        if (term == null) return null;
        return validatorFormula(context, newtype, validator, term);
    }

    /** A deterministic snapshot used by tests and by the checked-construction diagnostic. */
    static String describe(final ResolutionContext context) {
        return context(context).describe();
    }

}
