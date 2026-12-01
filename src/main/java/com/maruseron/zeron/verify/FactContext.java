package com.maruseron.zeron.verify;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A set of normalized scalar facts with reachability and three-valued queries.
 *
 * <p>The core solver proves only what structural lookup, ground evaluation, equality substitution,
 * and Boolean normalization establish. An unreachable context answers every query with
 * {@code UNKNOWN}; callers that report diagnostics must check {@link #isUnreachable()} first.
 */
public final class FactContext {
    private final Set<Formula> facts;
    private final boolean unreachable;

    private FactContext(final Collection<Formula> facts, final boolean unreachable) {
        final var normalized = new LinkedHashSet<Formula>();
        for (final var fact : facts) normalized.add(Formulas.normalize(fact));
        this.facts = Set.copyOf(normalized);
        this.unreachable = unreachable;
    }

    public static FactContext empty() {
        return new FactContext(List.of(), false);
    }

    public static FactContext of(final Collection<Formula> facts, final boolean unreachable) {
        return new FactContext(facts, unreachable);
    }

    public static FactContext unreachable() {
        return new FactContext(List.of(), true);
    }

    public boolean isUnreachable() {
        return unreachable;
    }

    public Set<Formula> facts() {
        return facts;
    }

    public FactContext assume(final Formula formula) {
        if (unreachable) return this;
        final var added = Formulas.normalize(formula);
        if (added.equals(Formula.FALSE)) return unreachable();
        final var canonical = canonicalizeFacts(facts);
        final var normalized = canonicalize(added);
        if (normalized.equals(Formula.FALSE)) return unreachable();
        if (canonical.contains(Formulas.not(normalized))) return unreachable();
        final var combined = new ArrayList<>(facts);
        combined.add(added);
        return new FactContext(combined, false);
    }

    public FactContext assumeAll(final Collection<Formula> formulas) {
        var context = this;
        for (final var formula : formulas) context = context.assume(formula);
        return context;
    }

    public Truth decide(final Formula formula) {
        if (unreachable) return Truth.UNKNOWN;
        return decideCanonical(canonicalize(formula), canonicalizeFacts(facts));
    }

    private static Truth decideCanonical(final Formula formula, final Set<Formula> facts) {
        return switch (formula) {
            case Formula.TrueFormula _ -> Truth.TRUE;
            case Formula.FalseFormula _ -> Truth.FALSE;
            case Formula.Not not -> decideCanonical(not.operand(), facts).negate();
            case Formula.And and -> {
                var result = Truth.TRUE;
                for (final var operand : and.operands()) {
                    final var operandTruth = decideCanonical(operand, facts);
                    if (operandTruth == Truth.FALSE) yield Truth.FALSE;
                    if (operandTruth == Truth.UNKNOWN) result = Truth.UNKNOWN;
                }
                yield result;
            }
            case Formula.Or or -> {
                var result = Truth.FALSE;
                for (final var operand : or.operands()) {
                    final var operandTruth = decideCanonical(operand, facts);
                    if (operandTruth == Truth.TRUE) yield Truth.TRUE;
                    if (operandTruth == Truth.UNKNOWN) result = Truth.UNKNOWN;
                }
                yield result;
            }
            case Formula.Atom atom -> {
                if (facts.contains(atom)) yield Truth.TRUE;
                if (facts.contains(Formulas.not(atom))) yield Truth.FALSE;
                final var ground = Formulas.ground(atom);
                if (ground != Truth.UNKNOWN) yield ground;
                if (atom.left().equals(atom.right())) {
                    yield atom.operator() == Formula.CompareOperator.LESS
                            ? Truth.FALSE : Truth.TRUE;
                }
                yield Truth.UNKNOWN;
            }
            case Formula.NamedPredicate _ -> facts.contains(formula) ? Truth.TRUE : Truth.UNKNOWN;
        };
    }

    /** Strong three-valued entailment: every model of the premise satisfies the conclusion. */
    public Truth entails(final Formula premise, final Formula conclusion) {
        return assume(premise).decide(conclusion);
    }

    /** Retains facts present on both paths; ignores an unreachable branch. */
    public FactContext join(final FactContext other) {
        if (unreachable && other.unreachable) return unreachable();
        if (unreachable) return other;
        if (other.unreachable) return this;
        final var retained = new ArrayList<Formula>();
        for (final var fact : facts) {
            if (other.facts.contains(fact)) retained.add(fact);
        }
        return new FactContext(retained, false);
    }

    /** Removes every fact that mentions the path or any path beneath it. */
    public FactContext invalidate(final Term.Path prefix) {
        final var retained = new ArrayList<Formula>();
        for (final var fact : facts) {
            if (!Formulas.mentionsPrefix(fact, prefix)) retained.add(fact);
        }
        return new FactContext(retained, unreachable);
    }

    /**
     * Equality substitution: path-to-path equalities from the facts collapse to one
     * representative so structurally different spellings of the same relation compare equal.
     */
    private static Set<Formula> canonicalizeFacts(final Set<Formula> source) {
        final var canonical = new LinkedHashSet<Formula>();
        for (final var fact : source) canonical.add(canonicalize(fact));
        return canonical;
    }

    private static Formula canonicalize(final Formula formula) {
        final var equalities = new LinkedHashMap<Term.Path, Term.Path>();
        collectEqualities(formula, equalities);
        if (equalities.isEmpty()) return Formulas.normalize(formula);
        final var replacements = new LinkedHashMap<Term, Term>();
        final var representatives = new ArrayList<Term.Path>();
        for (final var entry : equalities.entrySet()) {
            final var representative = representative(entry.getKey(), equalities);
            if (!entry.getKey().equals(representative)) {
                replacements.put(entry.getKey(), representative);
                representatives.add(representative);
            }
        }
        return Formulas.substitute(formula, replacements);
    }

    private static void collectEqualities(final Formula formula,
                                          final Map<Term.Path, Term.Path> equalities) {
        switch (formula) {
            case Formula.Atom atom -> {
                if (atom.operator() == Formula.CompareOperator.EQUAL
                        && atom.left() instanceof Term.Path left
                        && atom.right() instanceof Term.Path right) {
                    equalities.putIfAbsent(left, right);
                }
            }
            case Formula.And and -> and.operands().forEach(
                    operand -> collectEqualities(operand, equalities));
            case Formula.Or or -> or.operands().forEach(
                    operand -> collectEqualities(operand, equalities));
            default -> {}
        }
    }

    private static Term.Path representative(final Term.Path path,
                                            final Map<Term.Path, Term.Path> equalities) {
        var current = path;
        final var seen = new LinkedHashSet<Term.Path>();
        while (true) {
            final var next = equalities.get(current);
            if (next == null || !seen.add(current)) return current;
            current = next;
        }
    }

    /** A deterministic textual description used by tests and diagnostics. */
    public String describe() {
        if (unreachable) return "unreachable";
        final var sorted = new ArrayList<>(facts);
        sorted.sort(Comparator.comparing(Formula::canonicalKey));
        return String.join("; ", sorted.stream().map(Formula::canonicalKey).toList());
    }
}
