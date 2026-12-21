package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.domain.GenericDescriptor;
import com.maruseron.zeron.domain.NominalDescriptor;
import com.maruseron.zeron.domain.NullableDescriptor;
import com.maruseron.zeron.domain.ReferenceDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.scan.TokenType;
import com.maruseron.zeron.verify.FactContext;
import com.maruseron.zeron.verify.Formula;
import com.maruseron.zeron.verify.Formulas;
import com.maruseron.zeron.verify.IntIntervalDomain;
import com.maruseron.zeron.verify.ScalarType;
import com.maruseron.zeron.verify.Term;
import com.maruseron.zeron.verify.Truth;

import java.util.ArrayList;
import java.util.List;

/// ZEP-0143: nominal `zeron.ranges.IntRange` loop bounds. The evaluated range is represented by
/// fresh immutable root terms, so loop facts survive calls and reassignment of any source local.
final class RangeLoopFacts {
    static final String INT_RANGE = "zeron.ranges.IntRange";

    private RangeLoopFacts() {}

    static final class Prepared {
        private final List<Token> snapshotTokens;
        private final List<Formula> bounds;
        final String detail;

        private Prepared(final List<Token> snapshotTokens, final List<Formula> bounds,
                         final String detail) {
            this.snapshotTokens = List.copyOf(snapshotTokens);
            this.bounds = List.copyOf(bounds);
            this.detail = detail;
        }

        void inject(final FlowState state) {
            for (final var bound : bounds) state.addScalarFact(bound);
        }

        void strip(final FlowState state) {
            for (final var token : snapshotTokens) state.remove(token);
        }
    }

    private enum Direction { NONE, HALF_OPEN, ASCENDING_INCLUSIVE, DESCENDING_INCLUSIVE }

    static boolean isIntRange(final TypeDescriptor type) {
        var base = type;
        while (base instanceof NullableDescriptor nullable) base = nullable.baseType();
        if (base instanceof ReferenceDescriptor reference) base = reference.baseType();
        return base instanceof NominalDescriptor nominal && INT_RANGE.equals(nominal.name());
    }

    static boolean isInt(final TypeDescriptor type) {
        return ScalarFacts.scalarType(type) == ScalarType.INT;
    }

    static void recordMetadataFacts(final ResolutionContext context, final Token binding,
                                    final Expr initializer) {
        if (binding == null || initializer == null || !isIntRange(initializer.getType())) return;
        final var state = context.frame.flowState;
        if (!state.isReachable()) return;
        state.clearRangeMetadata(binding);
        final var value = ungroup(initializer);
        final var metadata = metadataFor(binding);

        if (value instanceof Expr.MemberCall call
                && INT_RANGE.equals(call.resolvedClassName())
                && call.arguments.size() == 2) {
            final var constructor = call.name.lexeme();
            final Integer step;
            final Boolean exclusive;
            final Direction hint;
            switch (constructor) {
                case "halfOpen" -> {
                    step = 1;
                    exclusive = true;
                    hint = Direction.HALF_OPEN;
                }
                case "ascending" -> {
                    step = 1;
                    exclusive = false;
                    hint = Direction.ASCENDING_INCLUSIVE;
                }
                case "descending" -> {
                    step = -1;
                    exclusive = false;
                    hint = Direction.DESCENDING_INCLUSIVE;
                }
                case "closed" -> {
                    step = null;
                    exclusive = false;
                    hint = Direction.NONE;
                }
                default -> {
                    return;
                }
            }
            final var startTerm = ScalarFacts.term(context, call.arguments.get(0));
            final var endTerm = ScalarFacts.term(context, call.arguments.get(1));
            state.putRangeMetadata(binding, metadata);
            if (startTerm != null) addEquality(state, metadata.start(), startTerm);
            if (endTerm != null) addEquality(state, metadata.end(), endTerm);
            if (step != null) addEquality(state, metadata.step(), intConstant(step));
            addEquality(state, metadata.exclusive(), boolConstant(exclusive));
            return;
        }

        final var sourceBinding = bindingToken(context, value);
        if (sourceBinding == null) return;
        final var source = state.rangeMetadata(sourceBinding);
        if (source == null || source.equals(metadata)) return;
        state.putRangeMetadata(binding, metadata);
        copyMetadata(state, source, metadata);
    }

    private static FlowState.RangeMetadata metadataFor(final Token binding) {
        return new FlowState.RangeMetadata(
                new Term.Path(metadataToken(binding, "start"), List.of(), ScalarType.INT),
                new Term.Path(metadataToken(binding, "end"), List.of(), ScalarType.INT),
                new Term.Path(metadataToken(binding, "step"), List.of(), ScalarType.INT),
                new Term.Path(metadataToken(binding, "exclusive"), List.of(), ScalarType.BOOLEAN),
                true);
    }

    private static Token metadataToken(final Token binding, final String field) {
        return new Token(TokenType.IDENTIFIER,
                "$range$meta$" + field + "$" + binding.lexeme(), null, binding.span());
    }

    private static void copyMetadata(final FlowState state,
                                     final FlowState.RangeMetadata source,
                                     final FlowState.RangeMetadata target) {
        final var before = facts(state);
        copyIntTerm(state, before, source.start(), target.start());
        copyIntTerm(state, before, source.end(), target.end());
        copyIntTerm(state, before, source.step(), target.step());
        state.aliasScalarTerm(source.exclusive(), target.exclusive());
        final var exclusive = booleanConstant(state, source.exclusive());
        if (exclusive != null) {
            addEquality(state, target.exclusive(), boolConstant(exclusive));
        }
    }

    static Prepared prepare(final ResolutionContext context,
                            final Expr iterable,
                            final Token iterationBind,
                            final FlowState loopBase,
                            final TypeDescriptor elementType) {
        if (!isIntRange(iterable.getType())) return null;
        final var id = context.rangeSnapshotCounter++;
        final var snapshotTokens = new ArrayList<Token>(4);
        final var snapStart = snapshotTerm(snapshotTokens, id, "start", ScalarType.INT,
                iterationBind);
        final var snapEnd = snapshotTerm(snapshotTokens, id, "end", ScalarType.INT, iterationBind);
        final var snapStep = snapshotTerm(snapshotTokens, id, "step", ScalarType.INT, iterationBind);
        final var snapExclusive = snapshotTerm(snapshotTokens, id, "exclusive", ScalarType.BOOLEAN,
                iterationBind);

        Term sourceStart = null;
        Term sourceEnd = null;
        Term sourceStep = null;
        Term sourceExclusive = null;
        Token sourceMetadataBinding = null;
        Integer step = null;
        Boolean exclusive = null;
        Direction hint = Direction.NONE;
        String startText = null;
        String endText = null;
        final var source = ungroup(iterable);
        var knownRange = false;

        if (source instanceof Expr.MemberCall call
                && INT_RANGE.equals(call.resolvedClassName())
                && call.arguments.size() == 2) {
            final var constructor = call.name.lexeme();
            switch (constructor) {
                case "halfOpen", "ascending", "descending", "closed" -> {
                    knownRange = true;
                    sourceStart = ScalarFacts.term(context, call.arguments.get(0));
                    sourceEnd = ScalarFacts.term(context, call.arguments.get(1));
                    startText = describe(call.arguments.get(0));
                    endText = describe(call.arguments.get(1));
                    switch (constructor) {
                        case "halfOpen" -> {
                            step = 1;
                            exclusive = true;
                            hint = Direction.HALF_OPEN;
                        }
                        case "ascending" -> {
                            step = 1;
                            exclusive = false;
                            hint = Direction.ASCENDING_INCLUSIVE;
                        }
                        case "descending" -> {
                            step = -1;
                            exclusive = false;
                            hint = Direction.DESCENDING_INCLUSIVE;
                        }
                        default -> {
                            exclusive = false;
                            hint = Direction.NONE;
                        }
                    }
                }
                default -> {}
            }
        }

        if (!knownRange) {
            final var sourceBinding = bindingToken(context, iterable);
            final var metadata = sourceBinding == null ? null : loopBase.rangeMetadata(sourceBinding);
            if (metadata != null) {
                knownRange = true;
                sourceMetadataBinding = sourceBinding;
                sourceStart = metadata.start();
                sourceEnd = metadata.end();
                sourceStep = metadata.step();
                sourceExclusive = metadata.exclusive();
                step = constantInt(loopBase, sourceStep);
                exclusive = booleanConstant(loopBase, sourceExclusive);
                final var name = source instanceof Expr.Variable variable
                        ? variable.name.lexeme() : describe(source);
                startText = name + ".start";
                endText = name + ".end";
            }
        }

        final var before = facts(loopBase);
        if (sourceStart != null) copyIntTerm(loopBase, before, sourceStart, snapStart);
        if (sourceEnd != null) copyIntTerm(loopBase, before, sourceEnd, snapEnd);
        if (sourceStep != null) copyIntTerm(loopBase, before, sourceStep, snapStep);
        if (sourceExclusive != null) {
            loopBase.aliasScalarTerm(sourceExclusive, snapExclusive);
            if (exclusive != null) addEquality(loopBase, snapExclusive, boolConstant(exclusive));
        } else if (exclusive != null) {
            addEquality(loopBase, snapExclusive, boolConstant(exclusive));
        }
        if (sourceMetadataBinding != null) {
            loopBase.clearRangeMetadata(sourceMetadataBinding);
            loopBase.putRangeMetadata(sourceMetadataBinding, new FlowState.RangeMetadata(
                    snapStart, snapEnd, snapStep, snapExclusive, false));
        }

        final var direction = knownRange
                ? direction(loopBase, hint, step, exclusive, snapStart, snapEnd)
                : Direction.NONE;
        final var bounds = new ArrayList<Formula>(2);
        if (direction != Direction.NONE && isInt(elementType)) {
            final var loopRoot = context.symbols.getSymbol(iterationBind).name();
            final var loopTerm = new Term.Path(loopRoot, List.of(), ScalarType.INT);
            switch (direction) {
                case HALF_OPEN -> {
                    bounds.add(Formulas.atom(Formula.CompareOperator.LESS_EQUAL, snapStart, loopTerm));
                    bounds.add(Formulas.atom(Formula.CompareOperator.LESS, loopTerm, snapEnd));
                }
                case ASCENDING_INCLUSIVE -> {
                    bounds.add(Formulas.atom(Formula.CompareOperator.LESS_EQUAL, snapStart, loopTerm));
                    bounds.add(Formulas.atom(Formula.CompareOperator.LESS_EQUAL, loopTerm, snapEnd));
                }
                case DESCENDING_INCLUSIVE -> {
                    bounds.add(Formulas.atom(Formula.CompareOperator.LESS_EQUAL, snapEnd, loopTerm));
                    bounds.add(Formulas.atom(Formula.CompareOperator.LESS_EQUAL, loopTerm, snapStart));
                }
                default -> {}
            }
        }
        final String detail;
        if (direction == Direction.NONE) {
            detail = "range: unavailable: range metadata is not proven at this loop";
        } else {
            final var variable = iterationBind.lexeme();
            final var start = startText == null ? "start" : startText;
            final var end = endText == null ? "end" : endText;
            detail = switch (direction) {
                case HALF_OPEN -> "range: " + start + " <= " + variable + " < " + end;
                case ASCENDING_INCLUSIVE ->
                        "range: " + start + " <= " + variable + " <= " + end;
                case DESCENDING_INCLUSIVE ->
                        "range: " + end + " <= " + variable + " <= " + start;
                default -> "range: unavailable: range metadata is not proven at this loop";
            };
        }
        return new Prepared(snapshotTokens, bounds, detail);
    }

    static String unrecognizedRangeDetail(final ResolutionContext context, final Expr iterable) {
        if (iterable == null || isIntRange(iterable.getType())) return null;
        final var name = nominalName(iterable.getType());
        if (name == null) return null;
        final var declaration = context.classes.get(name);
        if (declaration == null || !looksRangeLike(declaration)) return null;
        final var simple = name.substring(name.lastIndexOf('.') + 1);
        return "range: unavailable: '" + simple + "' does not resolve to " + INT_RANGE;
    }

    private static boolean looksRangeLike(final Stmt.ClassDecl declaration) {
        final var names = new java.util.HashSet<String>();
        declaration.properties().forEach(property -> names.add(property.name().lexeme()));
        declaration.fields().forEach(field -> names.add(field.name().lexeme()));
        declaration.methods().forEach(method -> names.add(method.name().lexeme()));
        return names.contains("start") && names.contains("end");
    }

    private static String nominalName(final TypeDescriptor type) {
        var base = type;
        while (base instanceof NullableDescriptor nullable) base = nullable.baseType();
        if (base instanceof ReferenceDescriptor reference) base = reference.baseType();
        return switch (base) {
            case NominalDescriptor nominal -> nominal.name();
            case GenericDescriptor generic -> generic.baseType().name();
            default -> null;
        };
    }

    private static Direction direction(final FlowState state,
                                       final Direction hint,
                                       final Integer step,
                                       final Boolean exclusive,
                                       final Term start,
                                       final Term end) {
        if (hint != Direction.NONE) return hint;
        if (Boolean.TRUE.equals(exclusive)) {
            return step == null || step == 1 ? Direction.HALF_OPEN : Direction.NONE;
        }
        if (Boolean.FALSE.equals(exclusive)) {
            if (step != null && step == 1) return Direction.ASCENDING_INCLUSIVE;
            if (step != null && step == -1) return Direction.DESCENDING_INCLUSIVE;
            if (step == null) return proveDirection(state, start, end);
        }
        return Direction.NONE;
    }

    private static Direction proveDirection(final FlowState state, final Term start,
                                            final Term end) {
        final var facts = facts(state);
        if (facts.decide(Formulas.atom(Formula.CompareOperator.LESS_EQUAL, start, end))
                == Truth.TRUE) {
            return Direction.ASCENDING_INCLUSIVE;
        }
        if (facts.decide(Formulas.atom(Formula.CompareOperator.LESS, end, start)) == Truth.TRUE) {
            return Direction.DESCENDING_INCLUSIVE;
        }
        return Direction.NONE;
    }

    private static void copyIntTerm(final FlowState state, final FactContext before,
                                    final Term source, final Term target) {
        if (source == null || target == null) return;
        state.aliasScalarTerm(source, target);
        if (!source.equals(target)) {
            // Link the fresh snapshot root to the evaluated expression so call-site predicates
            // over Length and other stable terms can use the snapshot bounds (ZEP-0144).
            addEquality(state, source, target);
        }
        final var interval = before.interval(source).orElse(null);
        if (interval != null) {
            if (interval.lower() > Integer.MIN_VALUE) {
                addEqualityOrBound(state, Formulas.atom(Formula.CompareOperator.LESS_EQUAL,
                        intConstant((int) interval.lower()), target));
            }
            if (interval.upper() < Integer.MAX_VALUE) {
                addEqualityOrBound(state, Formulas.atom(Formula.CompareOperator.LESS_EQUAL,
                        target, intConstant((int) interval.upper())));
            }
        }
    }

    private static void addEqualityOrBound(final FlowState state, final Formula formula) {
        state.addScalarFact(formula);
    }

    private static void addEquality(final FlowState state, final Term left, final Term right) {
        if (left == null || right == null) return;
        state.addScalarFact(Formulas.atom(Formula.CompareOperator.EQUAL, left, right));
    }

    private static Term.Constant intConstant(final int value) {
        return new Term.Constant(ScalarType.INT, value);
    }

    private static Term.Constant boolConstant(final boolean value) {
        return new Term.Constant(ScalarType.BOOLEAN, value);
    }

    private static Integer constantInt(final FlowState state, final Term term) {
        if (term == null) return null;
        final var interval = state.intervalDomain().interval(term).orElse(null);
        if (interval == null || interval.lower() != interval.upper()) return null;
        if (interval.lower() < Integer.MIN_VALUE || interval.upper() > Integer.MAX_VALUE) {
            return null;
        }
        return (int) interval.lower();
    }

    private static Boolean booleanConstant(final FlowState state, final Term term) {
        if (term == null) return null;
        Boolean found = null;
        for (final var fact : state.scalarFacts()) {
            if (!(fact instanceof Formula.Atom atom)
                    || atom.operator() != Formula.CompareOperator.EQUAL) continue;
            Boolean value = null;
            if (atom.left().equals(term)) value = booleanValue(atom.right());
            else if (atom.right().equals(term)) value = booleanValue(atom.left());
            if (value == null) continue;
            if (found != null && !found.equals(value)) return null;
            found = value;
        }
        return found;
    }

    private static Boolean booleanValue(final Term term) {
        return term instanceof Term.Constant constant
                && constant.type() == ScalarType.BOOLEAN
                && constant.value() instanceof Boolean value ? value : null;
    }

    private static FactContext facts(final FlowState state) {
        return FactContext.of(state.scalarFacts(), !state.isReachable(), state.intervalDomain());
    }

    private static Token bindingToken(final ResolutionContext context, final Expr expression) {
        final var value = ungroup(expression);
        final var path = ExpressionFlowResolver.stablePath(context, value);
        if (path != null && path.members().isEmpty()) return path.root();
        if (value instanceof Expr.Variable variable && context.symbols.containsSymbol(variable.name)) {
            return context.symbols.getSymbol(variable.name).name();
        }
        return null;
    }

    private static Expr ungroup(final Expr expression) {
        return expression instanceof Expr.Grouping grouping ? ungroup(grouping.expression)
                : expression;
    }

    private static Term snapshotTerm(final List<Token> tokens, final int id, final String field,
                                     final ScalarType type, final Token where) {
        final var token = new Token(TokenType.IDENTIFIER,
                "$for$range$" + id + "$" + field, null, where.span());
        tokens.add(token);
        return new Term.Path(token, List.of(), type);
    }

    private static String describe(final Expr expression) {
        return switch (expression) {
            case Expr.Grouping grouping -> "(" + describe(grouping.expression) + ")";
            case Expr.Variable variable -> variable.name.lexeme();
            case Expr.Property property -> describe(property.receiver) + "." + property.name.lexeme();
            case Expr.Literal literal -> {
                if (literal.numericToken() != null) yield literal.numericToken().lexeme();
                yield literal.value == null ? "null" : String.valueOf(literal.value);
            }
            case Expr.Unary unary -> unary.operator.lexeme() + describe(unary.right);
            case Expr.Binary binary -> describe(binary.left) + " " + binary.operator.lexeme()
                    + " " + describe(binary.right);
            case Expr.MemberCall call -> {
                final var arguments = new ArrayList<String>();
                for (final var argument : call.arguments) arguments.add(describe(argument));
                yield describe(call.receiver) + "." + call.name.lexeme()
                        + "(" + String.join(", ", arguments) + ")";
            }
            default -> "?";
        };
    }
}
