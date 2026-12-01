package com.maruseron.zeron.verify;

import java.util.List;

/**
 * A normalized scalar formula. Only {@code <}, {@code <=}, and {@code ==} appear as comparison
 * atoms; {@code >}, {@code >=}, and {@code !=} are surface spellings normalized away before a
 * formula is constructed.
 */
public sealed interface Formula permits Formula.TrueFormula, Formula.FalseFormula,
        Formula.Atom, Formula.NamedPredicate, Formula.And, Formula.Or, Formula.Not {

    Formula TRUE = new TrueFormula();
    Formula FALSE = new FalseFormula();

    record TrueFormula() implements Formula {}

    record FalseFormula() implements Formula {}

    enum CompareOperator {
        LESS("<"),
        LESS_EQUAL("<="),
        EQUAL("==");

        private final String spelling;

        CompareOperator(final String spelling) {
            this.spelling = spelling;
        }

        public String spelling() {
            return spelling;
        }

        public CompareOperator swapped() {
            return switch (this) {
                case LESS -> LESS;
                case LESS_EQUAL -> LESS_EQUAL;
                case EQUAL -> EQUAL;
            };
        }

        public CompareOperator negated() {
            return switch (this) {
                case LESS -> LESS_EQUAL;
                case LESS_EQUAL -> LESS;
                case EQUAL -> EQUAL;
            };
        }
    }

    record Atom(CompareOperator operator, Term left, Term right) implements Formula {
        public Atom {
            if (operator == null || left == null || right == null) {
                throw new IllegalArgumentException("A comparison atom needs an operator and two terms.");
            }
        }
    }

    /** An opaque predicate application; the core solver treats it conservatively. */
    record NamedPredicate(String name, List<Term> arguments) implements Formula {
        public NamedPredicate {
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("A named predicate needs a name.");
            }
            arguments = List.copyOf(arguments);
        }
    }

    record And(List<Formula> operands) implements Formula {
        public And {
            operands = List.copyOf(operands);
        }
    }

    record Or(List<Formula> operands) implements Formula {
        public Or {
            operands = List.copyOf(operands);
        }
    }

    record Not(Formula operand) implements Formula {
        public Not {
            if (operand == null) throw new IllegalArgumentException("A negation needs an operand.");
        }
    }

    default String canonicalKey() {
        return switch (this) {
            case TrueFormula _ -> "true";
            case FalseFormula _ -> "false";
            case Atom atom -> "atom(" + atom.operator().spelling() + ","
                    + atom.left().canonicalKey() + "," + atom.right().canonicalKey() + ")";
            case NamedPredicate predicate -> "named(" + predicate.name() + ","
                    + predicate.arguments().stream().map(Term::canonicalKey).toList() + ")";
            case And and -> "and(" + and.operands().stream().map(Formula::canonicalKey).toList() + ")";
            case Or or -> "or(" + or.operands().stream().map(Formula::canonicalKey).toList() + ")";
            case Not not -> "not(" + not.operand().canonicalKey() + ")";
        };
    }
}
