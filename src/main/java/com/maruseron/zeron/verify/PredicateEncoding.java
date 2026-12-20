package com.maruseron.zeron.verify;

import java.util.ArrayList;
import java.util.List;

/**
 * The closed, versioned textual encoding for exported scalar predicates.
 *
 * <p>Version 1 accepts positional parameters {@code p0}, {@code p1}, and so on, literals, carrier
 * and length observations of those parameters, arithmetic terms, and normalized comparison,
 * conjunction, disjunction, and negation formulas. Member paths, call results, and named predicates
 * are not exportable. The encoding retains exactly the normalized formula, not source text.
 */
public final class PredicateEncoding {
    public static final int VERSION = 1;
    private static final String PREFIX = VERSION + "|";

    private PredicateEncoding() {}

    /** Encodes {@code formula} over one positional parameter. */
    public static String encode(final Formula formula, final Term parameter) {
        return encode(formula, List.of(parameter));
    }

    /** Encodes {@code formula}, or returns {@code null} when it is outside encoding version 1. */
    public static String encode(final Formula formula, final List<Term> parameters) {
        final var builder = new StringBuilder(PREFIX);
        return writeFormula(builder, Formulas.normalize(formula), List.copyOf(parameters))
                ? builder.toString() : null;
    }

    /** Decodes a predicate over one positional parameter, or returns {@code null}. */
    public static Formula decode(final String encoded, final Term parameter) {
        return decode(encoded, List.of(parameter));
    }

    /** Decodes a predicate, stripping an unknown version rather than failing the library load. */
    public static Formula decode(final String encoded, final List<Term> parameters) {
        if (encoded == null || !encoded.startsWith(PREFIX)) return null;
        final var parser = new Parser(encoded.substring(PREFIX.length()), List.copyOf(parameters));
        try {
            final var formula = parser.formula();
            return parser.atEnd() ? formula : null;
        } catch (final IllegalArgumentException failure) {
            return null;
        }
    }

    private static boolean writeFormula(final StringBuilder builder, final Formula formula,
                                        final List<Term> parameters) {
        switch (formula) {
            case Formula.TrueFormula _ -> builder.append('T');
            case Formula.FalseFormula _ -> builder.append('F');
            case Formula.Not not -> {
                builder.append("!(");
                if (!writeFormula(builder, not.operand(), parameters)) return false;
                builder.append(')');
            }
            case Formula.And and -> {
                if (!writeJunction(builder, '&', and.operands(), parameters)) return false;
            }
            case Formula.Or or -> {
                if (!writeJunction(builder, '|', or.operands(), parameters)) return false;
            }
            case Formula.Atom atom -> {
                final var operator = switch (atom.operator()) {
                    case LESS -> "<";
                    case LESS_EQUAL -> "<=";
                    case EQUAL -> "=";
                };
                builder.append(operator).append('(');
                if (!writeTerm(builder, atom.left(), parameters)) return false;
                builder.append(',');
                if (!writeTerm(builder, atom.right(), parameters)) return false;
                builder.append(')');
            }
            case Formula.NamedPredicate _ -> {
                return false;
            }
        }
        return true;
    }

    private static boolean writeJunction(final StringBuilder builder, final char tag,
                                         final List<Formula> operands,
                                         final List<Term> parameters) {
        builder.append(tag).append('(');
        for (int i = 0; i < operands.size(); i++) {
            if (i > 0) builder.append(';');
            if (!writeFormula(builder, operands.get(i), parameters)) return false;
        }
        builder.append(')');
        return true;
    }

    private static boolean writeTerm(final StringBuilder builder, final Term term,
                                     final List<Term> parameters) {
        final var parameter = parameters.indexOf(term);
        if (parameter >= 0 && parameter == firstEqualParameter(term, parameters)) {
            builder.append('p').append(parameter);
            return true;
        }
        switch (term) {
            case Term.Path _ -> {
                return false;
            }
            case Term.Constant constant -> {
                switch (constant.type()) {
                    case INT -> builder.append('i').append(constant.value());
                    case LONG -> builder.append('l').append(constant.value());
                    case BOOLEAN -> builder.append('b').append(
                            Boolean.TRUE.equals(constant.value()) ? '1' : '0');
                    case STRING -> {
                        final var text = (String) constant.value();
                        builder.append('s').append(text.length()).append(':').append(text);
                    }
                }
            }
            case Term.Carrier carrier -> {
                builder.append("c(");
                if (!writeTerm(builder, carrier.value(), parameters)) return false;
                builder.append(')');
            }
            case Term.Length length -> {
                builder.append("n(");
                if (!writeTerm(builder, length.value(), parameters)) return false;
                builder.append(')');
            }
            case Term.Add add -> {
                builder.append("+(");
                if (!writeTerm(builder, add.left(), parameters)) return false;
                builder.append(',');
                if (!writeTerm(builder, add.right(), parameters)) return false;
                builder.append(')');
            }
            case Term.Sub sub -> {
                builder.append("-(");
                if (!writeTerm(builder, sub.left(), parameters)) return false;
                builder.append(',');
                if (!writeTerm(builder, sub.right(), parameters)) return false;
                builder.append(')');
            }
            case Term.Neg neg -> {
                builder.append("~(");
                if (!writeTerm(builder, neg.value(), parameters)) return false;
                builder.append(')');
            }
        }
        return true;
    }

    private static int firstEqualParameter(final Term term, final List<Term> parameters) {
        for (int i = 0; i < parameters.size(); i++) {
            if (parameters.get(i).equals(term)) return i;
        }
        return -1;
    }

    private static final class Parser {
        private final String text;
        private final List<Term> parameters;
        private int index;

        private Parser(final String text, final List<Term> parameters) {
            this.text = text;
            this.parameters = parameters;
        }

        private boolean atEnd() {
            return index == text.length();
        }

        private Formula formula() {
            final var tag = take();
            return switch (tag) {
                case 'T' -> Formula.TRUE;
                case 'F' -> Formula.FALSE;
                case '!' -> {
                    expect('(');
                    final var operand = formula();
                    expect(')');
                    yield Formulas.not(operand);
                }
                case '&' -> junction(true);
                case '|' -> junction(false);
                case '<' -> {
                    if (peek() == '=') {
                        take();
                        yield comparison(Formula.CompareOperator.LESS_EQUAL);
                    }
                    yield comparison(Formula.CompareOperator.LESS);
                }
                case '=' -> comparison(Formula.CompareOperator.EQUAL);
                default -> throw invalid();
            };
        }

        private Formula comparison(final Formula.CompareOperator operator) {
            expect('(');
            final var left = term();
            expect(',');
            final var right = term();
            expect(')');
            return Formulas.atom(operator, left, right);
        }

        private Formula junction(final boolean conjunction) {
            expect('(');
            final var operands = new ArrayList<Formula>();
            operands.add(formula());
            while (peek() == ';') {
                take();
                operands.add(formula());
            }
            expect(')');
            return conjunction ? Formulas.and(operands.toArray(Formula[]::new))
                    : Formulas.or(operands.toArray(Formula[]::new));
        }

        private Term term() {
            final var tag = take();
            return switch (tag) {
                case 'p' -> {
                    final var digits = digits();
                    final var parameter = Integer.parseInt(digits);
                    if (parameter < 0 || parameter >= parameters.size()) throw invalid();
                    yield parameters.get(parameter);
                }
                case 'i' -> new Term.Constant(ScalarType.INT, Integer.parseInt(scalar()));
                case 'l' -> new Term.Constant(ScalarType.LONG, Long.parseLong(scalar()));
                case 'b' -> new Term.Constant(ScalarType.BOOLEAN, take() == '1');
                case 's' -> {
                    final var length = Integer.parseInt(scalar());
                    expect(':');
                    if (index + length > text.length()) throw invalid();
                    final var value = text.substring(index, index + length);
                    index += length;
                    yield new Term.Constant(ScalarType.STRING, value);
                }
                case 'c' -> {
                    expect('(');
                    final var value = term();
                    expect(')');
                    yield new Term.Carrier(value);
                }
                case 'n' -> {
                    expect('(');
                    final var value = term();
                    expect(')');
                    yield new Term.Length(value);
                }
                case '+' -> binary(true);
                case '-' -> binary(false);
                case '~' -> {
                    expect('(');
                    final var value = term();
                    expect(')');
                    yield new Term.Neg(value);
                }
                default -> throw invalid();
            };
        }

        private Term binary(final boolean addition) {
            expect('(');
            final var left = term();
            expect(',');
            final var right = term();
            expect(')');
            return addition ? new Term.Add(left, right) : new Term.Sub(left, right);
        }

        private String digits() {
            final var start = index;
            while (index < text.length() && Character.isDigit(text.charAt(index))) index++;
            if (start == index) throw invalid();
            return text.substring(start, index);
        }

        private String scalar() {
            final var start = index;
            while (index < text.length() && (Character.isDigit(text.charAt(index))
                    || text.charAt(index) == '-')) index++;
            if (start == index) throw invalid();
            return text.substring(start, index);
        }

        private char peek() {
            return index < text.length() ? text.charAt(index) : '\0';
        }

        private char take() {
            if (index >= text.length()) throw invalid();
            return text.charAt(index++);
        }

        private void expect(final char expected) {
            if (take() != expected) throw invalid();
        }

        private IllegalArgumentException invalid() {
            return new IllegalArgumentException("Malformed predicate encoding.");
        }
    }
}
