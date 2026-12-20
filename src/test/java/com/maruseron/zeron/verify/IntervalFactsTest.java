package com.maruseron.zeron.verify;

import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.scan.TokenType;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class IntervalFactsTest {
    private static final Token X = token("x");
    private static final Token Y = token("y");
    private static final Term INT_X = new Term.Path(X, List.of(), ScalarType.INT);
    private static final Term INT_Y = new Term.Path(Y, List.of(), ScalarType.INT);
    private static final Term ZERO = new Term.Constant(ScalarType.INT, 0);
    private static final Term ONE = new Term.Constant(ScalarType.INT, 1);
    private static final Term TEN = new Term.Constant(ScalarType.INT, 10);
    private static final Term TWENTY = new Term.Constant(ScalarType.INT, 20);
    private static final Term MIN = new Term.Constant(ScalarType.INT, Integer.MIN_VALUE);
    private static final Term MAX = new Term.Constant(ScalarType.INT, Integer.MAX_VALUE);

    @Test
    public void intervalsAndDifferenceBoundsAnswerDerivedQueries() {
        final var context = FactContext.empty()
                .assume(atom(Formula.CompareOperator.LESS_EQUAL, ZERO, INT_X))
                .assume(atom(Formula.CompareOperator.LESS_EQUAL, INT_X, TEN))
                .assume(atom(Formula.CompareOperator.LESS, INT_X, INT_Y));
        assertEquals(Truth.TRUE, context.decide(
                atom(Formula.CompareOperator.LESS_EQUAL, ZERO, INT_X)));
        assertEquals(Truth.TRUE, context.decide(
                atom(Formula.CompareOperator.LESS_EQUAL, INT_X, TEN)));
        assertEquals(Truth.TRUE, context.decide(
                atom(Formula.CompareOperator.LESS_EQUAL, INT_X,
                        new Term.Sub(INT_Y, ONE))));
        assertEquals(Truth.UNKNOWN, context.decide(
                atom(Formula.CompareOperator.LESS_EQUAL, INT_X, ZERO)));
        assertEquals(Truth.UNKNOWN, context.decide(
                new Formula.Atom(Formula.CompareOperator.EQUAL, INT_Y, TEN)));
    }

    @Test
    public void intrinsicBoundsAndOverflowBoundArithmeticAreSound() {
        final var empty = FactContext.empty();
        assertEquals(Truth.TRUE, empty.decide(
                atom(Formula.CompareOperator.LESS_EQUAL, INT_X, MAX)));
        assertEquals(Truth.TRUE, empty.decide(
                atom(Formula.CompareOperator.LESS_EQUAL, MIN, INT_X)));
        assertEquals(Truth.FALSE, empty.decide(
                atom(Formula.CompareOperator.LESS, INT_X, MIN)));
        final var impossible = empty.assume(
                atom(Formula.CompareOperator.LESS, MAX, INT_X));
        assertTrue(impossible.isUnreachable());
        final var bounded = empty
                .assume(atom(Formula.CompareOperator.LESS, ZERO, INT_X))
                .assume(atom(Formula.CompareOperator.LESS_EQUAL, INT_X, TEN));
        assertEquals(Truth.FALSE, bounded.decide(
                atom(Formula.CompareOperator.LESS_EQUAL, INT_X,
                        new Term.Constant(ScalarType.INT, -1))));
    }

    @Test
    public void contradictionsMarkTheContextUnreachableAndEntailsStaysUnknown() {
        final var context = FactContext.empty()
                .assume(atom(Formula.CompareOperator.LESS, ZERO, INT_X))
                .assume(atom(Formula.CompareOperator.LESS, INT_X, ONE));
        assertTrue(context.isUnreachable());
        assertEquals(Truth.UNKNOWN, context.decide(
                atom(Formula.CompareOperator.LESS, ZERO, INT_X)));
        final var premise = Formulas.and(
                atom(Formula.CompareOperator.LESS, ZERO, INT_X),
                atom(Formula.CompareOperator.LESS, INT_X, ONE));
        assertEquals(Truth.UNKNOWN, FactContext.empty().entails(premise,
                atom(Formula.CompareOperator.EQUAL, INT_X, ZERO)));
    }

    @Test
    public void joinKeepsOnlyBoundsValidOnBothPaths() {
        final var left = FactContext.empty()
                .assume(atom(Formula.CompareOperator.LESS_EQUAL, ZERO, INT_X))
                .assume(atom(Formula.CompareOperator.LESS_EQUAL, INT_X, TEN));
        final var right = FactContext.empty()
                .assume(atom(Formula.CompareOperator.LESS_EQUAL,
                        new Term.Constant(ScalarType.INT, 5), INT_X))
                .assume(atom(Formula.CompareOperator.LESS_EQUAL, INT_X, TWENTY));
        final var joined = left.join(right);
        assertEquals(Truth.TRUE, joined.decide(
                atom(Formula.CompareOperator.LESS_EQUAL, ZERO, INT_X)));
        assertEquals(Truth.TRUE, joined.decide(
                atom(Formula.CompareOperator.LESS_EQUAL, INT_X, TWENTY)));
        assertEquals(Truth.UNKNOWN, joined.decide(
                atom(Formula.CompareOperator.LESS_EQUAL,
                        new Term.Constant(ScalarType.INT, 5), INT_X)));
        assertEquals(Truth.UNKNOWN, joined.decide(
                atom(Formula.CompareOperator.LESS_EQUAL, INT_X, TEN)));
        final var interval = joined.interval(INT_X).orElseThrow();
        assertEquals(0, interval.lower());
        assertEquals(20, interval.upper());
    }

    @Test
    public void invalidationDropsTransitiveBoundsThroughTheInvalidatedTerm() {
        final var context = FactContext.empty()
                .assume(atom(Formula.CompareOperator.LESS_EQUAL, INT_X, ZERO))
                .assume(atom(Formula.CompareOperator.LESS_EQUAL, ZERO, INT_Y));
        assertEquals(Truth.TRUE, context.decide(
                atom(Formula.CompareOperator.LESS_EQUAL, INT_X, INT_Y)));
        final var invalidated = context.invalidate((Term.Path) INT_X);
        assertEquals(Truth.UNKNOWN, invalidated.decide(
                atom(Formula.CompareOperator.LESS_EQUAL, INT_X, INT_Y)));
        assertEquals(Truth.TRUE, invalidated.decide(
                atom(Formula.CompareOperator.LESS_EQUAL, ZERO, INT_Y)));
    }

    @Test
    public void joinProvenanceDropsABoundDerivedThroughAnInvalidatedTerm() {
        final var left = FactContext.empty()
                .assume(atom(Formula.CompareOperator.LESS_EQUAL, INT_X, INT_Y))
                .assume(atom(Formula.CompareOperator.LESS_EQUAL, INT_Y, ZERO));
        final var right = FactContext.empty()
                .assume(atom(Formula.CompareOperator.LESS_EQUAL, INT_X, ZERO));
        final var joined = left.join(right);
        assertEquals(Truth.TRUE, joined.decide(
                atom(Formula.CompareOperator.LESS_EQUAL, INT_X, ZERO)));
        final var invalidated = joined.invalidate((Term.Path) INT_Y);
        assertEquals(Truth.UNKNOWN, invalidated.decide(
                atom(Formula.CompareOperator.LESS_EQUAL, INT_X, ZERO)));
    }

    @Test
    public void capEvictionIsDeterministicAndLosesPrecisionConservatively() {
        final var facts = new ArrayList<Formula>();
        for (int index = 0; index < 30; index++) {
            final var path = new Term.Path(token("p" + index), List.of(), ScalarType.INT);
            facts.add(atom(Formula.CompareOperator.LESS_EQUAL, path, TEN));
        }
        final var shard = new ArrayList<>(facts);
        Collections.shuffle(shard, new Random(7));
        final var first = FactContext.of(facts, false);
        final var second = FactContext.of(shard, false);
        assertTrue(first.intervalDomain().sameAs(second.intervalDomain()));
        assertTrue(first.intervalDomain().trackedTermCount()
                <= IntIntervalDomain.DEFAULT_TERM_CAP);
        assertFalse(first.isUnreachable());
    }

    @Test
    public void longAndDisequalityQueriesDegradeToUnknown() {
        final var longX = new Term.Path(X, List.of(), ScalarType.LONG);
        final var longFive = new Term.Constant(ScalarType.LONG, 5L);
        final var longContext = FactContext.empty().assume(
                atom(Formula.CompareOperator.LESS_EQUAL, longX, longFive));
        assertEquals(Truth.UNKNOWN, longContext.decide(
                atom(Formula.CompareOperator.LESS_EQUAL, longX,
                        new Term.Constant(ScalarType.LONG, 10L))));
        final var bounded = FactContext.empty()
                .assume(atom(Formula.CompareOperator.LESS_EQUAL, ZERO, INT_X))
                .assume(atom(Formula.CompareOperator.LESS_EQUAL, INT_X, TEN));
        assertEquals(Truth.UNKNOWN, bounded.decide(new Formula.Not(
                new Formula.Atom(Formula.CompareOperator.EQUAL, INT_X,
                        new Term.Constant(ScalarType.INT, 5)))));
    }

    @Test
    public void trueAndFalseAnswersHoldForConcreteAssignments() {
        final var pool = List.of(
                atom(Formula.CompareOperator.LESS_EQUAL, ZERO, INT_X),
                atom(Formula.CompareOperator.LESS, ZERO, INT_X),
                atom(Formula.CompareOperator.LESS_EQUAL, INT_X, TEN),
                atom(Formula.CompareOperator.LESS, INT_X, TEN),
                atom(Formula.CompareOperator.LESS_EQUAL, INT_X, INT_Y),
                atom(Formula.CompareOperator.LESS, INT_X, INT_Y),
                atom(Formula.CompareOperator.LESS_EQUAL, INT_Y, ZERO),
                atom(Formula.CompareOperator.LESS, INT_Y, TEN),
                atom(Formula.CompareOperator.LESS_EQUAL, ZERO, INT_Y));
        final var queries = new ArrayList<>(pool);
        queries.add(atom(Formula.CompareOperator.LESS_EQUAL, INT_X,
                new Term.Sub(INT_Y, ONE)));
        final var random = new Random(19);
        for (int trial = 0; trial < 120; trial++) {
            final var assumptions = new ArrayList<Formula>();
            final int count = 1 + random.nextInt(4);
            for (int index = 0; index < count; index++) {
                assumptions.add(pool.get(random.nextInt(pool.size())));
            }
            final var context = FactContext.empty().assumeAll(assumptions);
            if (context.isUnreachable()) continue;
            for (final var query : queries) {
                final var decision = context.decide(query);
                if (decision == Truth.UNKNOWN) continue;
                for (int x = -2; x <= 12; x++) {
                    final int valueX = x;
                    for (int y = -2; y <= 12; y++) {
                        final int valueY = y;
                        if (!assumptions.stream().allMatch(
                                fact -> holds(fact, valueX, valueY))) continue;
                        if (decision == Truth.TRUE) {
                            assertTrue(query + " for x=" + x + ", y=" + y
                                    + " facts=" + assumptions, holds(query, x, y));
                        } else {
                            assertFalse(query + " for x=" + x + ", y=" + y
                                    + " facts=" + assumptions, holds(query, x, y));
                        }
                    }
                }
            }
        }
    }

    private static boolean holds(final Formula formula, final int x, final int y) {
        if (!(formula instanceof Formula.Atom atom)) {
            throw new IllegalArgumentException("Expected an atom: " + formula);
        }
        final long left = value(atom.left(), x, y);
        final long right = value(atom.right(), x, y);
        return switch (atom.operator()) {
            case LESS -> left < right;
            case LESS_EQUAL -> left <= right;
            case EQUAL -> left == right;
        };
    }

    private static long value(final Term term, final int x, final int y) {
        return switch (term) {
            case Term.Constant constant -> ((Number) constant.value()).longValue();
            case Term.Path path -> path.root() == X ? x : y;
            case Term.Carrier carrier -> value(carrier.value(), x, y);
            case Term.Length length -> Math.max(0, value(length.value(), x, y));
            case Term.Add add -> value(add.left(), x, y) + value(add.right(), x, y);
            case Term.Sub sub -> value(sub.left(), x, y) - value(sub.right(), x, y);
            case Term.Neg neg -> -value(neg.value(), x, y);
        };
    }

    private static Formula atom(final Formula.CompareOperator operator,
                                final Term left, final Term right) {
        return Formulas.atom(operator, left, right);
    }

    private static Token token(final String name) {
        return new Token(TokenType.IDENTIFIER, name, null, name.length() + 1);
    }
}
