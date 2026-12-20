package com.maruseron.zeron.verify;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

/**
 * A bounded {@code Int} interval and difference-bound matrix over canonical scalar terms.
 *
 * <p>The domain tracks difference constraints of the form {@code a - b <= c} with a distinguished
 * zero node, so intervals are derived from the matrix rather than stored separately. Constants and
 * closure sums use wide {@code long} arithmetic with an infinity sentinel. The term count is capped
 * ({@link #DEFAULT_TERM_CAP}); eviction uses a deterministic usefulness order and only loses
 * precision. Version 1 tracks {@code Int} only: {@code Long}, Boolean, and String terms return
 * {@link Truth#UNKNOWN}.
 */
public final class IntIntervalDomain {
    /** Fixed initial cap for symbolic terms tracked at one program point (ZEP-0142 stage 4). */
    public static final int DEFAULT_TERM_CAP = 24;
    /** Fixed loop widening threshold in backedge joins (ZEP-0142 stage 4). */
    public static final int WIDENING_BACKEDGE_LIMIT = 3;

    private static final long INFINITY = 1L << 60;
    private static final long INT_MIN = Integer.MIN_VALUE;
    private static final long INT_MAX = Integer.MAX_VALUE;

    /** A closed interval with inclusive bounds. */
    public record Interval(long lower, long upper) {
        public Interval {
            if (lower > upper) {
                throw new IllegalArgumentException("An interval lower bound must not exceed its upper bound.");
            }
        }
    }

    /** A linear view of one term as {@code base + offset}; a null base is the zero node. */
    private record Linear(Term base, long offset) {}

    /**
     * A stored constraint {@code left - right <= bound}; null endpoints mean the zero node.
     * Dependencies are the paths whose facts contributed to the constraint.
     */
    private record Constraint(Term left, Term right, long bound, Set<Term.Path> dependencies) {
        Constraint {
            dependencies = Set.copyOf(dependencies);
        }

        Constraint(final Term left, final Term right, final long bound) {
            this(left, right, bound, Set.of());
        }
    }

    private record Projected(long[][] bounds, List<List<Set<Term.Path>>> dependencies) {}

    private static final class State {
        final LinkedHashSet<Constraint> constraints = new LinkedHashSet<>();
        List<Term> nodes = List.of();
        Map<Term, Integer> uses = Map.of();
        long[][] bounds = zeroMatrix();
        boolean contradictory;

        State() {}

        State(final IntIntervalDomain domain) {
            constraints.addAll(domain.constraints);
            nodes = domain.nodes;
            uses = new LinkedHashMap<>(domain.uses);
            bounds = copyMatrix(domain.bounds);
            contradictory = domain.contradictory;
        }
    }

    private final LinkedHashSet<Constraint> constraints;
    private final List<Term> nodes;
    private final Map<Term, Integer> uses;
    private final long[][] bounds;
    private final boolean contradictory;

    private IntIntervalDomain(final LinkedHashSet<Constraint> constraints,
                              final List<Term> nodes,
                              final Map<Term, Integer> uses,
                              final long[][] bounds,
                              final boolean contradictory) {
        this.constraints = constraints;
        this.nodes = nodes;
        this.uses = uses;
        this.bounds = bounds;
        this.contradictory = contradictory;
    }

    public static IntIntervalDomain empty() {
        final var state = new State();
        return fromState(state);
    }

    /** Builds a domain from normalized facts in deterministic canonical order. */
    public static IntIntervalDomain fromFacts(final Collection<Formula> facts) {
        final var sorted = new ArrayList<Formula>(facts);
        sorted.sort(Comparator.comparing(Formula::canonicalKey));
        var domain = empty();
        for (final var fact : sorted) domain = domain.assume(fact);
        return domain;
    }

    public boolean isContradictory() {
        return contradictory;
    }

    public int trackedTermCount() {
        return nodes.size();
    }

    public Set<Term> trackedTerms() {
        return Set.copyOf(new LinkedHashSet<>(nodes));
    }

    /**
     * Adds the conjunctive Int constraints of a normalized formula. Non-conjunctive formulas,
     * disequalities, and unsupported term types remain structural facts and add no domain bound.
     */
    public IntIntervalDomain assume(final Formula formula) {
        if (contradictory || formula == null) return this;
        final var state = new State(this);
        final var raw = new ArrayList<Constraint>();
        if (!collectConstraints(formula, raw)) {
            state.contradictory = true;
            return fromState(state);
        }
        if (raw.isEmpty()) return this;
        final var pendingUses = new LinkedHashMap<Term, Integer>();
        for (final var constraint : raw) {
            if (constraint.left() == null && constraint.right() == null) continue;
            if (constraint.left() != null && constraint.left().equals(constraint.right())) continue;
            if (constraint.left() != null) pendingUses.merge(constraint.left(), 1, Integer::sum);
            if (constraint.right() != null) pendingUses.merge(constraint.right(), 1, Integer::sum);
        }
        final var needed = new ArrayList<>(pendingUses.keySet());
        needed.sort(Comparator.comparing(Term::canonicalKey));
        final var rejected = new LinkedHashSet<Term>();
        for (final var term : needed) {
            if (state.nodes.contains(term) || rejected.contains(term)) continue;
            if (state.nodes.size() >= DEFAULT_TERM_CAP) {
                final var victim = leastUseful(state);
                if (victim == null) {
                    rejected.add(term);
                    continue;
                }
                final int victimUses = state.uses.getOrDefault(victim, 0);
                final int newUses = pendingUses.getOrDefault(term, 1);
                final boolean replace = newUses > victimUses
                        || newUses == victimUses
                        && term.canonicalKey().compareTo(victim.canonicalKey()) < 0;
                if (!replace) {
                    rejected.add(term);
                    continue;
                }
                final var removedVictim = victim;
                state.constraints.removeIf(constraint -> removedVictim.equals(constraint.left())
                        || removedVictim.equals(constraint.right()));
                refreshNodes(state);
            }
            state.nodes = withNode(state.nodes, term);
            state.uses = new LinkedHashMap<>(state.uses);
            state.uses.putIfAbsent(term, pendingUses.getOrDefault(term, 1));
        }
        var added = false;
        for (final var constraint : raw) {
            if (constraint.left() == null && constraint.right() == null) {
                if (constraint.bound() < 0) {
                    state.contradictory = true;
                    return fromState(state);
                }
                continue;
            }
            if (constraint.left() != null && constraint.left().equals(constraint.right())) {
                if (constraint.bound() < 0) {
                    state.contradictory = true;
                    return fromState(state);
                }
                continue;
            }
            if (constraint.left() != null && rejected.contains(constraint.left())) continue;
            if (constraint.right() != null && rejected.contains(constraint.right())) continue;
            if (constraint.left() != null && !state.nodes.contains(constraint.left())) continue;
            if (constraint.right() != null && !state.nodes.contains(constraint.right())) continue;
            added |= addConstraint(state.constraints, constraint);
        }
        if (!added) return this;
        rebuild(state);
        return fromState(state);
    }

    /** Branch join: retains only bounds valid on both paths. */
    public IntIntervalDomain join(final IntIntervalDomain other) {
        Objects.requireNonNull(other, "other");
        if (contradictory) return other;
        if (other.contradictory) return this;
        final var combinedUses = new LinkedHashMap<Term, Integer>();
        for (final var term : nodes) {
            combinedUses.merge(term, uses.getOrDefault(term, 0), Integer::sum);
        }
        for (final var term : other.nodes) {
            combinedUses.merge(term, other.uses.getOrDefault(term, 0), Integer::sum);
        }
        final var candidates = new ArrayList<>(combinedUses.keySet());
        candidates.sort((first, second) -> {
            final int byUse = Integer.compare(
                    combinedUses.getOrDefault(second, 0), combinedUses.getOrDefault(first, 0));
            return byUse != 0 ? byUse : first.canonicalKey().compareTo(second.canonicalKey());
        });
        if (candidates.size() > DEFAULT_TERM_CAP) {
            candidates.subList(DEFAULT_TERM_CAP, candidates.size()).clear();
        }
        candidates.sort(Comparator.comparing(Term::canonicalKey));
        final var firstProjection = projected(this, candidates);
        final var secondProjection = projected(other, candidates);
        final var joinedBounds = initialMatrix(candidates);
        final int count = joinedBounds.length;
        for (int left = 0; left < count; left++) {
            for (int right = 0; right < count; right++) {
                if (left == right) continue;
                final long joined = Math.max(firstProjection.bounds()[left][right],
                        secondProjection.bounds()[left][right]);
                if (joined < joinedBounds[left][right]) joinedBounds[left][right] = joined;
            }
        }
        close(joinedBounds);
        final var state = new State();
        state.contradictory = hasNegativeCycle(joinedBounds);
        if (state.contradictory) return fromState(state);
        final var intrinsic = initialMatrix(candidates);
        close(intrinsic);
        final var retained = new ArrayList<Constraint>();
        for (int left = 0; left < count; left++) {
            for (int right = 0; right < count; right++) {
                if (left == right) continue;
                final long bound = joinedBounds[left][right];
                if (bound >= intrinsic[left][right]) continue;
                final var leftTerm = left == 0 ? null : candidates.get(left - 1);
                final var rightTerm = right == 0 ? null : candidates.get(right - 1);
                final var dependencies = new LinkedHashSet<Term.Path>();
                dependencies.addAll(firstProjection.dependencies().get(left).get(right));
                dependencies.addAll(secondProjection.dependencies().get(left).get(right));
                retained.add(new Constraint(leftTerm, rightTerm, bound, dependencies));
            }
        }
        // Keep only constraints that are not implied through another joined constraint, so a
        // later invalidation does not retain a bound that was derived through the removed term.
        final var minimal = new ArrayList<Constraint>();
        for (int index = 0; index < retained.size(); index++) {
            final var candidate = retained.get(index);
            final var trial = new ArrayList<Constraint>(minimal);
            trial.addAll(retained.subList(index + 1, retained.size()));
            final var trialMatrix = closureOf(candidates, trial);
            if (!sameMatrix(trialMatrix, joinedBounds)) minimal.add(candidate);
        }
        state.constraints.addAll(minimal);
        rebuild(state);
        return fromState(state);
    }

    /** Removes every bound that depends on the path or any path beneath it. */
    public IntIntervalDomain invalidate(final Term.Path prefix) {
        if (contradictory || constraints.isEmpty()) return this;
        return filter(constraint -> constraint.dependencies().stream()
                .noneMatch(path -> path.startsWith(prefix)));
    }

    /** Copies every constraint mentioning {@code source} to the fresh term {@code target}. */
    public IntIntervalDomain aliasTerm(final Term source, final Term target) {
        if (contradictory || constraints.isEmpty() || source.equals(target)) return this;
        final var aliased = new LinkedHashSet<Constraint>(constraints);
        for (final var constraint : constraints) {
            final var left = replaceTerm(constraint.left(), source, target);
            final var right = replaceTerm(constraint.right(), source, target);
            if (Objects.equals(left, constraint.left())
                    && Objects.equals(right, constraint.right())) continue;
            final var dependencies = new LinkedHashSet<Term.Path>();
            for (final var path : constraint.dependencies()) {
                dependencies.add(replacePath(path, source, target));
            }
            aliased.add(new Constraint(left, right, constraint.bound(), dependencies));
        }
        if (aliased.size() == constraints.size()) return this;
        final var state = new State();
        state.constraints.addAll(aliased);
        rebuild(state);
        return fromState(state);
    }

    private static Term replaceTerm(final Term term, final Term source, final Term target) {
        if (term == null) return null;
        if (term.equals(source)) return target;
        return switch (term) {
            case Term.Constant _ -> term;
            case Term.Path _ -> term;
            case Term.Carrier carrier -> new Term.Carrier(replaceTerm(carrier.value(), source, target));
            case Term.Length length -> new Term.Length(replaceTerm(length.value(), source, target));
            case Term.Add add -> new Term.Add(replaceTerm(add.left(), source, target),
                    replaceTerm(add.right(), source, target));
            case Term.Sub sub -> new Term.Sub(replaceTerm(sub.left(), source, target),
                    replaceTerm(sub.right(), source, target));
            case Term.Neg neg -> new Term.Neg(replaceTerm(neg.value(), source, target));
        };
    }

    private static Term.Path replacePath(final Term.Path path, final Term source, final Term target) {
        if (!(source instanceof Term.Path sourcePath) || !(target instanceof Term.Path targetPath)
                || !path.startsWith(sourcePath)) return path;
        final var segments = new ArrayList<String>(targetPath.segments());
        segments.addAll(path.segments().subList(sourcePath.segments().size(), path.segments().size()));
        return new Term.Path(targetPath.root(), segments, path.type());
    }

    /** Removes heap-observation bounds while keeping binding-root bounds such as root lengths. */
    public IntIntervalDomain invalidateHeapObservations() {
        if (contradictory || constraints.isEmpty()) return this;
        return filter(constraint -> constraint.dependencies().stream()
                .noneMatch(path -> !path.segments().isEmpty()));
    }

    /** Drops every bound and keeps only the intrinsic bounds of each queried Int term. */
    public IntIntervalDomain widenToIntrinsic() {
        if (constraints.isEmpty()) return this;
        return empty();
    }

    public Truth decide(final Formula formula) {
        if (contradictory || formula == null) return Truth.UNKNOWN;
        return switch (formula) {
            case Formula.TrueFormula _ -> Truth.TRUE;
            case Formula.FalseFormula _ -> Truth.FALSE;
            case Formula.Not not -> decide(not.operand()).negate();
            case Formula.And and -> {
                var result = Truth.TRUE;
                for (final var operand : and.operands()) {
                    final var truth = decide(operand);
                    if (truth == Truth.FALSE) yield Truth.FALSE;
                    if (truth == Truth.UNKNOWN) result = Truth.UNKNOWN;
                }
                yield result;
            }
            case Formula.Or or -> {
                var result = Truth.FALSE;
                for (final var operand : or.operands()) {
                    final var truth = decide(operand);
                    if (truth == Truth.TRUE) yield Truth.TRUE;
                    if (truth == Truth.UNKNOWN) result = Truth.UNKNOWN;
                }
                yield result;
            }
            case Formula.Atom atom -> decideAtom(atom);
            case Formula.NamedPredicate _ -> Truth.UNKNOWN;
        };
    }

    public Truth decideAtom(final Formula.Atom atom) {
        if (contradictory) return Truth.UNKNOWN;
        final var left = linear(atom.left());
        final var right = linear(atom.right());
        if (left == null || right == null) return Truth.UNKNOWN;
        final var offset = satSub(right.offset(), left.offset());
        return switch (atom.operator()) {
            case LESS -> {
                final var strict = satSub(offset, 1);
                if (pairBoundLE(left.base(), right.base(), strict)) yield Truth.TRUE;
                final var reverse = satSub(left.offset(), right.offset());
                if (pairBoundLE(right.base(), left.base(), reverse)) yield Truth.FALSE;
                yield Truth.UNKNOWN;
            }
            case LESS_EQUAL -> {
                if (pairBoundLE(left.base(), right.base(), offset)) yield Truth.TRUE;
                final var reverse = satSub(satSub(left.offset(), right.offset()), 1);
                if (pairBoundLE(right.base(), left.base(), reverse)) yield Truth.FALSE;
                yield Truth.UNKNOWN;
            }
            case EQUAL -> {
                final var reverse = satSub(left.offset(), right.offset());
                final var forwardHolds = pairBoundLE(left.base(), right.base(), offset);
                final var reverseHolds = pairBoundLE(right.base(), left.base(), reverse);
                if (forwardHolds && reverseHolds) yield Truth.TRUE;
                if (pairBoundLE(left.base(), right.base(), satSub(offset, 1))
                        || pairBoundLE(right.base(), left.base(), satSub(reverse, 1))) {
                    yield Truth.FALSE;
                }
                yield Truth.UNKNOWN;
            }
        };
    }

    /** The derived interval for a term, including intrinsic bounds for an untracked term. */
    public Optional<Interval> interval(final Term term) {
        if (contradictory) return Optional.empty();
        final var linear = linear(term);
        if (linear == null) return Optional.empty();
        if (linear.base() == null) return Optional.of(intClamp(linear.offset(), linear.offset()));
        final int index = nodeIndex(nodes, linear.base());
        final long baseLower;
        final long baseUpper;
        if (index > 0) {
            baseLower = satNeg(bounds[0][index]);
            baseUpper = bounds[index][0];
        } else {
            baseLower = intrinsicLower(linear.base());
            baseUpper = intrinsicUpper(linear.base());
        }
        final long lower = Math.max(INT_MIN, satAdd(baseLower, linear.offset()));
        final long upper = Math.min(INT_MAX, satAdd(baseUpper, linear.offset()));
        if (lower > upper) return Optional.empty();
        return Optional.of(new Interval(lower, upper));
    }

    /** True when both domains describe the same terms and closed bounds. */
    public boolean sameAs(final IntIntervalDomain other) {
        if (contradictory != other.contradictory || !nodes.equals(other.nodes)) return false;
        if (bounds.length != other.bounds.length) return false;
        for (int i = 0; i < bounds.length; i++) {
            for (int j = 0; j < bounds.length; j++) {
                if (bounds[i][j] != other.bounds[i][j]) return false;
            }
        }
        return true;
    }

    private IntIntervalDomain filter(final Predicate<Constraint> keep) {
        final var kept = new LinkedHashSet<Constraint>();
        for (final var constraint : constraints) {
            if (keep.test(constraint)) kept.add(constraint);
        }
        if (kept.size() == constraints.size()) return this;
        final var state = new State();
        state.constraints.addAll(kept);
        rebuild(state);
        return fromState(state);
    }

    private static IntIntervalDomain fromState(final State state) {
        final var constraintCopy = new LinkedHashSet<>(state.constraints);
        final var nodeCopy = List.copyOf(state.nodes);
        final var useCopy = Map.copyOf(state.uses);
        final var boundsCopy = copyMatrix(state.bounds);
        return new IntIntervalDomain(constraintCopy, nodeCopy, useCopy, boundsCopy,
                state.contradictory);
    }

    private static boolean collectConstraints(final Formula formula,
                                              final List<Constraint> output) {
        return switch (formula) {
            case Formula.TrueFormula _ -> true;
            case Formula.FalseFormula _ -> false;
            case Formula.And and -> {
                var valid = true;
                for (final var operand : and.operands()) {
                    if (!collectConstraints(operand, output)) valid = false;
                }
                yield valid;
            }
            case Formula.Atom atom -> {
                collectAtom(atom, output);
                yield true;
            }
            case Formula.Not _, Formula.Or _, Formula.NamedPredicate _ -> true;
        };
    }

    private static void collectAtom(final Formula.Atom atom, final List<Constraint> output) {
        final var left = linear(atom.left());
        final var right = linear(atom.right());
        if (left == null || right == null) return;
        switch (atom.operator()) {
            case LESS -> output.add(constraint(left.base(), right.base(),
                    satSub(satSub(right.offset(), left.offset()), 1)));
            case LESS_EQUAL -> output.add(constraint(left.base(), right.base(),
                    satSub(right.offset(), left.offset())));
            case EQUAL -> {
                output.add(constraint(left.base(), right.base(),
                        satSub(right.offset(), left.offset())));
                output.add(constraint(right.base(), left.base(),
                        satSub(left.offset(), right.offset())));
            }
        }
    }

    private static Constraint constraint(final Term left, final Term right, final long bound) {
        final var dependencies = new LinkedHashSet<Term.Path>();
        collectDependencyPaths(left, dependencies);
        collectDependencyPaths(right, dependencies);
        return new Constraint(left, right, bound, dependencies);
    }

    private static void collectDependencyPaths(final Term term,
                                               final Set<Term.Path> output) {
        if (term == null) return;
        switch (term) {
            case Term.Constant _ -> {}
            case Term.Path path -> output.add(path);
            case Term.Carrier carrier -> collectDependencyPaths(carrier.value(), output);
            case Term.Length length -> collectDependencyPaths(length.value(), output);
            case Term.Add add -> {
                collectDependencyPaths(add.left(), output);
                collectDependencyPaths(add.right(), output);
            }
            case Term.Sub sub -> {
                collectDependencyPaths(sub.left(), output);
                collectDependencyPaths(sub.right(), output);
            }
            case Term.Neg neg -> collectDependencyPaths(neg.value(), output);
        }
    }

    private static Linear linear(final Term term) {
        if (term == null) return null;
        return switch (term) {
            case Term.Constant constant -> {
                if (constant.type() != ScalarType.INT
                        || !(constant.value() instanceof Integer value)) yield null;
                yield new Linear(null, value.longValue());
            }
            case Term.Carrier carrier -> linear(carrier.value());
            case Term.Path path -> path.type() == ScalarType.INT
                    ? new Linear(path, 0) : null;
            case Term.Length length -> new Linear(length, 0);
            case Term.Add add -> {
                final var left = linear(add.left());
                final var right = linear(add.right());
                if (left == null || right == null) yield null;
                if (left.base() == null) {
                    yield new Linear(right.base(), satAdd(left.offset(), right.offset()));
                }
                if (right.base() == null) {
                    yield new Linear(left.base(), satAdd(left.offset(), right.offset()));
                }
                yield null;
            }
            case Term.Sub sub -> {
                final var left = linear(sub.left());
                final var right = linear(sub.right());
                if (left == null || right == null) yield null;
                if (right.base() == null) {
                    yield new Linear(left.base(), satSub(left.offset(), right.offset()));
                }
                if (left.base() == null) yield null;
                if (left.base().equals(right.base())) {
                    yield new Linear(null, satSub(left.offset(), right.offset()));
                }
                yield null;
            }
            case Term.Neg neg -> {
                final var value = linear(neg.value());
                if (value == null || value.base() != null) yield null;
                yield new Linear(null, satNeg(value.offset()));
            }
        };
    }

    private static boolean addConstraint(final Set<Constraint> constraints,
                                         final Constraint added) {
        final var iterator = constraints.iterator();
        while (iterator.hasNext()) {
            final var existing = iterator.next();
            if (Objects.equals(existing.left(), added.left())
                    && Objects.equals(existing.right(), added.right())) {
                if (existing.bound() < added.bound()) return false;
                if (existing.bound() == added.bound()) {
                    final var merged = new LinkedHashSet<>(existing.dependencies());
                    merged.addAll(added.dependencies());
                    iterator.remove();
                    if (merged.equals(existing.dependencies())) return false;
                    constraints.add(new Constraint(existing.left(), existing.right(),
                            existing.bound(), merged));
                    return true;
                }
                iterator.remove();
            }
        }
        return constraints.add(added);
    }

    private static void refreshNodes(final State state) {
        final var referenced = new LinkedHashSet<Term>();
        for (final var constraint : state.constraints) {
            if (constraint.left() != null) referenced.add(constraint.left());
            if (constraint.right() != null) referenced.add(constraint.right());
        }
        final var sorted = new ArrayList<>(referenced);
        sorted.sort(Comparator.comparing(Term::canonicalKey));
        state.nodes = sorted;
        final var counts = new LinkedHashMap<Term, Integer>();
        for (final var constraint : state.constraints) {
            if (constraint.left() != null) counts.merge(constraint.left(), 1, Integer::sum);
            if (constraint.right() != null) counts.merge(constraint.right(), 1, Integer::sum);
        }
        state.uses = counts;
    }

    private static Term leastUseful(final State state) {
        Term victim = null;
        int lowest = Integer.MAX_VALUE;
        for (final var term : state.nodes) {
            final int count = state.uses.getOrDefault(term, 0);
            if (victim == null || count < lowest
                    || count == lowest
                    && term.canonicalKey().compareTo(victim.canonicalKey()) > 0) {
                victim = term;
                lowest = count;
            }
        }
        return victim;
    }

    private static List<Term> withNode(final List<Term> nodes, final Term added) {
        final var result = new ArrayList<>(nodes);
        result.add(added);
        result.sort(Comparator.comparing(Term::canonicalKey));
        return List.copyOf(result);
    }

    private static void rebuild(final State state) {
        refreshNodes(state);
        state.bounds = initialMatrix(state.nodes);
        var contradictory = false;
        for (final var constraint : state.constraints) {
            final int left = constraint.left() == null
                    ? 0 : nodeIndex(state.nodes, constraint.left());
            final int right = constraint.right() == null
                    ? 0 : nodeIndex(state.nodes, constraint.right());
            if (left < 0 || right < 0) continue;
            if (constraint.bound() < state.bounds[left][right]) {
                state.bounds[left][right] = constraint.bound();
            }
        }
        close(state.bounds);
        contradictory |= hasNegativeCycle(state.bounds);
        state.contradictory |= contradictory;
    }

    private static boolean pairBoundLE(final IntIntervalDomain domain,
                                       final Term left,
                                       final Term right,
                                       final long bound) {
        if (domain.contradictory) return false;
        if (Objects.equals(left, right)) return 0 <= bound;
        return domain.queryPairBound(left, right) <= bound;
    }

    private boolean pairBoundLE(final Term left, final Term right, final long bound) {
        if (Objects.equals(left, right)) return 0 <= bound;
        return queryPairBound(left, right) <= bound;
    }

    private long queryPairBound(final Term left, final Term right) {
        final int leftIndex = left == null ? 0 : nodeIndex(nodes, left);
        final int rightIndex = right == null ? 0 : nodeIndex(nodes, right);
        if (leftIndex >= 0 && rightIndex >= 0) return bounds[leftIndex][rightIndex];
        final long leftUpper;
        final long rightLower;
        if (left == null) {
            leftUpper = 0;
        } else if (leftIndex >= 0) {
            leftUpper = bounds[leftIndex][0];
        } else {
            leftUpper = intrinsicUpper(left);
        }
        if (right == null) {
            rightLower = 0;
        } else if (rightIndex >= 0) {
            rightLower = satNeg(bounds[0][rightIndex]);
        } else {
            rightLower = intrinsicLower(right);
        }
        return satSub(leftUpper, rightLower);
    }

    private record ProjectedSource(long[][] bounds, List<List<Set<Term.Path>>> dependencies) {}

    private static ProjectedSource projectPairs(final IntIntervalDomain source,
                                                final List<Term> candidates) {
        final int count = candidates.size() + 1;
        final long[][] projected = initialMatrix(candidates);
        final var dependencies = new ArrayList<List<Set<Term.Path>>>(count);
        for (int row = 0; row < count; row++) {
            final var rowDependencies = new ArrayList<Set<Term.Path>>(count);
            for (int column = 0; column < count; column++) {
                rowDependencies.add(new LinkedHashSet<>());
            }
            dependencies.add(rowDependencies);
        }
        for (final var constraint : source.constraints) {
            final int left = constraint.left() == null
                    ? 0 : nodeIndex(candidates, constraint.left());
            final int right = constraint.right() == null
                    ? 0 : nodeIndex(candidates, constraint.right());
            if (left < 0 || right < 0) continue;
            if (constraint.bound() < projected[left][right]) {
                projected[left][right] = constraint.bound();
                dependencies.get(left).set(right, new LinkedHashSet<>(constraint.dependencies()));
            } else if (constraint.bound() == projected[left][right]) {
                dependencies.get(left).get(right).addAll(constraint.dependencies());
            }
        }
        closeWithDependencies(projected, dependencies);
        return new ProjectedSource(projected, dependencies);
    }

    private static Projected projected(final IntIntervalDomain source,
                                       final List<Term> candidates) {
        final var projected = projectPairs(source, candidates);
        final int count = projected.bounds().length;
        final var dependencies = new ArrayList<List<Set<Term.Path>>>(count);
        for (int row = 0; row < count; row++) {
            final var rowDependencies = new ArrayList<Set<Term.Path>>(count);
            for (int column = 0; column < count; column++) {
                rowDependencies.add(Set.copyOf(projected.dependencies().get(row).get(column)));
            }
            dependencies.add(rowDependencies);
        }
        return new Projected(projected.bounds(), dependencies);
    }

    private static void closeWithDependencies(final long[][] matrix,
                                              final List<List<Set<Term.Path>>> dependencies) {
        final int count = matrix.length;
        for (int intermediate = 0; intermediate < count; intermediate++) {
            for (int from = 0; from < count; from++) {
                if (matrix[from][intermediate] >= INFINITY) continue;
                for (int to = 0; to < count; to++) {
                    if (matrix[intermediate][to] >= INFINITY) continue;
                    final long candidate = satAdd(matrix[from][intermediate],
                            matrix[intermediate][to]);
                    if (candidate < matrix[from][to]) {
                        matrix[from][to] = candidate;
                        dependencies.get(from).set(to, new LinkedHashSet<>(dependencies.get(from).get(intermediate)));
                        dependencies.get(from).get(to)
                                .addAll(dependencies.get(intermediate).get(to));
                    } else if (candidate == matrix[from][to]) {
                        dependencies.get(from).get(to)
                                .addAll(dependencies.get(from).get(intermediate));
                        dependencies.get(from).get(to)
                                .addAll(dependencies.get(intermediate).get(to));
                    }
                }
            }
        }
    }

    private static long[][] closureOf(final List<Term> nodes, final Collection<Constraint> constraints) {
        final var matrix = initialMatrix(nodes);
        for (final var constraint : constraints) {
            final int left = constraint.left() == null
                    ? 0 : nodeIndex(nodes, constraint.left());
            final int right = constraint.right() == null
                    ? 0 : nodeIndex(nodes, constraint.right());
            if (left < 0 || right < 0) continue;
            if (constraint.bound() < matrix[left][right]) matrix[left][right] = constraint.bound();
        }
        close(matrix);
        return matrix;
    }

    private static boolean sameMatrix(final long[][] first, final long[][] second) {
        if (first.length != second.length) return false;
        for (int row = 0; row < first.length; row++) {
            for (int column = 0; column < first.length; column++) {
                if (first[row][column] != second[row][column]) return false;
            }
        }
        return true;
    }

    private static long[][] initialMatrix(final List<Term> nodes) {
        final int count = nodes.size() + 1;
        final long[][] matrix = new long[count][count];
        for (final var row : matrix) java.util.Arrays.fill(row, INFINITY);
        matrix[0][0] = 0;
        for (int index = 1; index < count; index++) {
            final var term = nodes.get(index - 1);
            matrix[index][index] = 0;
            final long lower = intrinsicLower(term);
            final long upper = intrinsicUpper(term);
            matrix[index][0] = Math.min(matrix[index][0], upper);
            matrix[0][index] = Math.min(matrix[0][index], satNeg(lower));
        }
        return matrix;
    }

    private static long[][] zeroMatrix() {
        final long[][] matrix = new long[1][1];
        matrix[0][0] = 0;
        return matrix;
    }

    private static long[][] copyMatrix(final long[][] source) {
        final long[][] copy = new long[source.length][];
        for (int index = 0; index < source.length; index++) {
            copy[index] = source[index].clone();
        }
        return copy;
    }

    private static void close(final long[][] matrix) {
        final int count = matrix.length;
        for (int intermediate = 0; intermediate < count; intermediate++) {
            for (int from = 0; from < count; from++) {
                if (matrix[from][intermediate] >= INFINITY) continue;
                for (int to = 0; to < count; to++) {
                    if (matrix[intermediate][to] >= INFINITY) continue;
                    final long candidate = satAdd(matrix[from][intermediate],
                            matrix[intermediate][to]);
                    if (candidate < matrix[from][to]) matrix[from][to] = candidate;
                }
            }
        }
    }

    private static boolean hasNegativeCycle(final long[][] matrix) {
        for (int index = 0; index < matrix.length; index++) {
            if (matrix[index][index] < 0) return true;
        }
        return false;
    }

    private static long intrinsicLower(final Term term) {
        return term instanceof Term.Length ? 0 : INT_MIN;
    }

    private static long intrinsicUpper(final Term term) {
        return INT_MAX;
    }

    private static int nodeIndex(final List<Term> nodes, final Term term) {
        if (term == null) return 0;
        for (int index = 0; index < nodes.size(); index++) {
            if (nodes.get(index).equals(term)) return index + 1;
        }
        return -1;
    }


    private static Interval intClamp(final long lower, final long upper) {
        final long clampedLower = Math.max(INT_MIN, Math.min(INT_MAX, lower));
        final long clampedUpper = Math.max(INT_MIN, Math.min(INT_MAX, upper));
        return clampedLower <= clampedUpper
                ? new Interval(clampedLower, clampedUpper)
                : new Interval(clampedUpper, clampedLower);
    }

    private static long satAdd(final long first, final long second) {
        if (first >= INFINITY || second >= INFINITY) return INFINITY;
        if (first <= -INFINITY || second <= -INFINITY) return -INFINITY;
        return clamp(first + second);
    }

    private static long satSub(final long first, final long second) {
        if (first >= INFINITY || second <= -INFINITY) return INFINITY;
        if (first <= -INFINITY || second >= INFINITY) return -INFINITY;
        return clamp(first - second);
    }

    private static long satNeg(final long value) {
        if (value >= INFINITY) return -INFINITY;
        if (value <= -INFINITY) return INFINITY;
        return clamp(-value);
    }

    private static long clamp(final long value) {
        if (value > INFINITY) return INFINITY;
        if (value < -INFINITY) return -INFINITY;
        return value;
    }
}
