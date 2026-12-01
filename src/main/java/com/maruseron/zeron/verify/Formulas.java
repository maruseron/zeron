package com.maruseron.zeron.verify;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Canonical construction and normalization of scalar formulas.
 *
 * <p>Normalization is deterministic: nested conjunctions and disjunctions are flattened, operands
 * are sorted by a structural key, duplicates are removed, negations are pushed to atoms through
 * De Morgan's laws, and ground atoms fold to constants. Source spans never participate.
 */
public final class Formulas {
    private Formulas() {}

    public static Formula and(final Formula... operands) {
        return normalize(new Formula.And(List.of(operands)));
    }

    public static Formula or(final Formula... operands) {
        return normalize(new Formula.Or(List.of(operands)));
    }

    public static Formula not(final Formula operand) {
        return normalize(new Formula.Not(operand));
    }

    public static Formula atom(final Formula.CompareOperator operator,
                               final Term left, final Term right) {
        return normalize(new Formula.Atom(operator, left, right));
    }

    public static Formula normalize(final Formula formula) {
        return switch (formula) {
            case Formula.TrueFormula _ -> Formula.TRUE;
            case Formula.FalseFormula _ -> Formula.FALSE;
            case Formula.Atom atom -> normalizeAtom(atom);
            case Formula.NamedPredicate predicate -> predicate;
            case Formula.Not not -> normalizeNot(not.operand());
            case Formula.And and -> normalizeJunction(and.operands(), true);
            case Formula.Or or -> normalizeJunction(or.operands(), false);
        };
    }

    private static Formula normalizeNot(final Formula operand) {
        final var normalized = normalize(operand);
        return switch (normalized) {
            case Formula.TrueFormula _ -> Formula.FALSE;
            case Formula.FalseFormula _ -> Formula.TRUE;
            case Formula.Not inner -> normalize(inner.operand());
            case Formula.Atom atom -> negateAtom(atom);
            case Formula.NamedPredicate _ -> new Formula.Not(normalized);
            case Formula.And and -> normalizeJunction(sortedNot(and.operands()), false);
            case Formula.Or or -> normalizeJunction(sortedNot(or.operands()), true);
        };
    }

    private static List<Formula> sortedNot(final List<Formula> operands) {
        final var negated = new ArrayList<Formula>(operands.size());
        for (final var operand : operands) negated.add(new Formula.Not(operand));
        return negated;
    }

    private static Formula negateAtom(final Formula.Atom atom) {
        return switch (atom.operator()) {
            case EQUAL -> new Formula.Not(atom);
            case LESS -> new Formula.Atom(Formula.CompareOperator.LESS_EQUAL,
                    atom.right(), atom.left());
            case LESS_EQUAL -> new Formula.Atom(Formula.CompareOperator.LESS,
                    atom.right(), atom.left());
        };
    }

    private static Formula normalizeJunction(final List<Formula> operands,
                                              final boolean conjunction) {
        final var flattened = new ArrayList<Formula>();
        for (final var operand : operands) {
            final var normalized = normalize(operand);
            if (conjunction && normalized instanceof Formula.And and) {
                flattened.addAll(and.operands());
            } else if (!conjunction && normalized instanceof Formula.Or or) {
                flattened.addAll(or.operands());
            } else {
                flattened.add(normalized);
            }
        }
        final var identity = conjunction ? Formula.TRUE : Formula.FALSE;
        final var absorbing = conjunction ? Formula.FALSE : Formula.TRUE;
        final var kept = new LinkedHashMap<String, Formula>();
        for (final var operand : flattened) {
            if (operand.equals(absorbing)) return absorbing;
            if (operand.equals(identity)) continue;
            if (kept.containsKey(not(operand).canonicalKey())) return absorbing;
            kept.putIfAbsent(operand.canonicalKey(), operand);
        }
        if (kept.isEmpty()) return identity;
        final var sorted = new ArrayList<>(kept.values());
        sorted.sort((first, second) -> first.canonicalKey().compareTo(second.canonicalKey()));
        if (sorted.size() == 1) return sorted.getFirst();
        return conjunction ? new Formula.And(sorted) : new Formula.Or(sorted);
    }

    private static Formula normalizeAtom(final Formula.Atom atom) {
        final var ground = ground(atom);
        return ground == Truth.UNKNOWN ? atom : (ground == Truth.TRUE ? Formula.TRUE : Formula.FALSE);
    }

    /** Evaluates a ground comparison atom, or returns {@code UNKNOWN}. */
    public static Truth ground(final Formula.Atom atom) {
        if (!(atom.left() instanceof Term.Constant left)
                || !(atom.right() instanceof Term.Constant right)) return Truth.UNKNOWN;
        final var leftValue = left.value();
        final var rightValue = right.value();
        if (atom.operator() == Formula.CompareOperator.EQUAL) {
            return equalValues(leftValue, rightValue) ? Truth.TRUE : Truth.FALSE;
        }
        final Integer ordering = compareValues(leftValue, rightValue);
        if (ordering == null) return Truth.UNKNOWN;
        final var result = atom.operator() == Formula.CompareOperator.LESS
                ? ordering < 0 : ordering <= 0;
        return result ? Truth.TRUE : Truth.FALSE;
    }

    private static boolean equalValues(final Object left, final Object right) {
        if (left instanceof String || right instanceof String) {
            return left instanceof String leftString && leftString.equals(right);
        }
        if (left instanceof Number leftNumber && right instanceof Number rightNumber) {
            return leftNumber.longValue() == rightNumber.longValue();
        }
        return left.equals(right);
    }

    private static Integer compareValues(final Object left, final Object right) {
        if (!(left instanceof Number leftNumber) || !(right instanceof Number rightNumber)) {
            return null;
        }
        return Long.compare(leftNumber.longValue(), rightNumber.longValue());
    }

    public static Formula substitute(final Formula formula, final Map<Term, Term> replacements) {
        return switch (formula) {
            case Formula.TrueFormula _ -> Formula.TRUE;
            case Formula.FalseFormula _ -> Formula.FALSE;
            case Formula.Atom atom -> normalize(new Formula.Atom(atom.operator(),
                    substitute(atom.left(), replacements), substitute(atom.right(), replacements)));
            case Formula.NamedPredicate predicate -> new Formula.NamedPredicate(predicate.name(),
                    predicate.arguments().stream()
                            .map(argument -> substitute(argument, replacements)).toList());
            case Formula.And and -> normalize(new Formula.And(and.operands().stream()
                    .map(operand -> substitute(operand, replacements)).toList()));
            case Formula.Or or -> normalize(new Formula.Or(or.operands().stream()
                    .map(operand -> substitute(operand, replacements)).toList()));
            case Formula.Not not -> normalize(new Formula.Not(
                    substitute(not.operand(), replacements)));
        };
    }

    public static Term substitute(final Term term, final Map<Term, Term> replacements) {
        final var direct = replacements.get(term);
        if (direct != null) return direct;
        return switch (term) {
            case Term.Constant _ -> term;
            case Term.Path _ -> term;
            case Term.Carrier carrier -> new Term.Carrier(
                    substitute(carrier.value(), replacements));
            case Term.Length length -> new Term.Length(
                    substitute(length.value(), replacements));
            case Term.Add add -> new Term.Add(substitute(add.left(), replacements),
                    substitute(add.right(), replacements));
            case Term.Sub sub -> new Term.Sub(substitute(sub.left(), replacements),
                    substitute(sub.right(), replacements));
            case Term.Neg neg -> new Term.Neg(substitute(neg.value(), replacements));
        };
    }

    /** Every stable path mentioned by the formula, including paths under carrier and length terms. */
    public static Set<Term.Path> paths(final Formula formula) {
        final var paths = new LinkedHashSet<Term.Path>();
        collectPaths(formula, paths);
        return paths;
    }

    private static void collectPaths(final Formula formula, final Set<Term.Path> paths) {
        switch (formula) {
            case Formula.TrueFormula _, Formula.FalseFormula _ -> {}
            case Formula.Atom atom -> {
                collectPaths(atom.left(), paths);
                collectPaths(atom.right(), paths);
            }
            case Formula.NamedPredicate predicate ->
                    predicate.arguments().forEach(argument -> collectPaths(argument, paths));
            case Formula.And and -> and.operands().forEach(operand -> collectPaths(operand, paths));
            case Formula.Or or -> or.operands().forEach(operand -> collectPaths(operand, paths));
            case Formula.Not not -> collectPaths(not.operand(), paths);
        }
    }

    private static void collectPaths(final Term term, final Set<Term.Path> paths) {
        switch (term) {
            case Term.Path path -> paths.add(path);
            case Term.Constant _ -> {}
            case Term.Carrier carrier -> collectPaths(carrier.value(), paths);
            case Term.Length length -> collectPaths(length.value(), paths);
            case Term.Add add -> {
                collectPaths(add.left(), paths);
                collectPaths(add.right(), paths);
            }
            case Term.Sub sub -> {
                collectPaths(sub.left(), paths);
                collectPaths(sub.right(), paths);
            }
            case Term.Neg neg -> collectPaths(neg.value(), paths);
        }
    }

    /** True when the formula or any of its terms mentions the path prefix. */
    public static boolean mentionsPrefix(final Formula formula, final Term.Path prefix) {
        return paths(formula).stream().anyMatch(path -> path.startsWith(prefix));
    }
}
