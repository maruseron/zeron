package com.maruseron.zeron.analize;

import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.verify.Formula;
import com.maruseron.zeron.verify.Formulas;
import com.maruseron.zeron.verify.IntIntervalDomain;
import com.maruseron.zeron.verify.ScalarType;
import com.maruseron.zeron.verify.Term;

import java.util.*;

record FlowFact(boolean mayBeNull, Set<TypeDescriptor> nonNullAlternatives) {
    FlowFact {
        if (nonNullAlternatives != null) nonNullAlternatives = Set.copyOf(nonNullAlternatives);
    }
}

/**
 * A refinement target: a binding root plus a chain of stable, read-only member reads.
 * The root token is the declaration token of the binding, so two bindings that happen to
 * share a name never share facts.
 */
record FlowPath(Token root, List<String> members) {
    FlowPath {
        members = List.copyOf(members);
    }

    static FlowPath of(final Token root) {
        return new FlowPath(root, List.of());
    }

    boolean isRoot() {
        return members.isEmpty();
    }

    FlowPath member(final String name) {
        final var extended = new ArrayList<String>(members.size() + 1);
        extended.addAll(members);
        extended.add(name);
        return new FlowPath(root, extended);
    }

    boolean startsWith(final FlowPath prefix) {
        return root.equals(prefix.root)
                && members.size() >= prefix.members.size()
                && members.subList(0, prefix.members.size()).equals(prefix.members);
    }
}

final class FlowState {
    /// Stable metadata observations for an `IntRange` binding (ZEP-0143). Root terms keep the
    /// observations independent of source-local assignment, calls, and heap invalidation.
    record RangeMetadata(Term start, Term end, Term step, Term exclusive, boolean removable) {}

    private final HashMap<FlowPath, FlowFact> facts = new HashMap<>();
    private final IdentityHashMap<Token, RangeMetadata> rangeMetadata = new IdentityHashMap<>();
    /// Normalized scalar comparison facts valid at this point. Type and null facts stay in
    /// {@link #facts}; the scalar solver sees only these formulas.
    private final HashSet<Formula> scalarFacts = new HashSet<>();
    /// The ZEP-0142 interval and difference-bound backend for the current scalar facts.
    private IntIntervalDomain intervalDomain = IntIntervalDomain.empty();
    private final IdentityHashMap<Token, Integer> writeCounts = new IdentityHashMap<>();
    /// Scoped origins keyed by the declaration token of the scoped binding. Keying by declaration
    /// rather than by name keeps branch-local and shadowed bindings distinct through joins.
    private final IdentityHashMap<Token, ScopedFlow.Origin> scopedOrigins = new IdentityHashMap<>();
    /// ZEP-0222 affinity declarations keyed by declaration token, carrying the loop depth at which
    /// the binding was introduced so a later consumption inside an outer loop can be reported.
    private final IdentityHashMap<Token, Integer> affineDeclarations = new IdentityHashMap<>();
    /// Declarations whose single permitted consumption already happened on this path.
    private final IdentityHashMap<Token, Boolean> consumedDeclarations = new IdentityHashMap<>();
    /// ZEP-0236: bindings that hold a borrowed value. They stay usable through member reads
    /// during the call but cannot be stored, returned, raised, or consumed.
    private final IdentityHashMap<Token, Boolean> borrowedDeclarations = new IdentityHashMap<>();
    /// ZEP-0236: bindings that hold a call-scoped closure. They may be invoked during the call
    /// but cannot outlive it.
    private final IdentityHashMap<Token, Boolean> callScopedDeclarations = new IdentityHashMap<>();
    private boolean reachable = true;

    FlowState copy() {
        final var copy = new FlowState();
        copy.facts.putAll(facts);
        copy.scalarFacts.addAll(scalarFacts);
        copy.intervalDomain = intervalDomain;
        copy.rangeMetadata.putAll(rangeMetadata);
        copy.writeCounts.putAll(writeCounts);
        copy.scopedOrigins.putAll(scopedOrigins);
        copy.affineDeclarations.putAll(affineDeclarations);
        copy.consumedDeclarations.putAll(consumedDeclarations);
        copy.borrowedDeclarations.putAll(borrowedDeclarations);
        copy.callScopedDeclarations.putAll(callScopedDeclarations);
        copy.reachable = reachable;
        return copy;
    }

    void restoreFrom(final FlowState source) {
        facts.clear();
        facts.putAll(source.facts);
        scalarFacts.clear();
        scalarFacts.addAll(source.scalarFacts);
        intervalDomain = source.intervalDomain;
        rangeMetadata.clear();
        rangeMetadata.putAll(source.rangeMetadata);
        writeCounts.clear();
        writeCounts.putAll(source.writeCounts);
        scopedOrigins.clear();
        scopedOrigins.putAll(source.scopedOrigins);
        affineDeclarations.clear();
        affineDeclarations.putAll(source.affineDeclarations);
        consumedDeclarations.clear();
        consumedDeclarations.putAll(source.consumedDeclarations);
        borrowedDeclarations.clear();
        borrowedDeclarations.putAll(source.borrowedDeclarations);
        callScopedDeclarations.clear();
        callScopedDeclarations.putAll(source.callScopedDeclarations);
        reachable = source.reachable;
    }

    ScopedFlow.Origin scopedOrigin(final Token declaration) {
        return scopedOrigins.get(declaration);
    }

    void putScopedOrigin(final Token declaration, final ScopedFlow.Origin origin) {
        scopedOrigins.put(declaration, origin);
    }

    /// ZEP-0238: drops a loop iteration binding's origin when the loop exits.
    void removeScopedOrigin(final Token declaration) {
        scopedOrigins.remove(declaration);
    }

    IdentityHashMap<Token, ScopedFlow.Origin> scopedOrigins() {
        return scopedOrigins;
    }

    void markAffine(final Token declaration, final int loopDepth) {
        if (declaration == null) return;
        final var existing = affineDeclarations.get(declaration);
        if (existing == null || loopDepth < existing) affineDeclarations.put(declaration, loopDepth);
    }

    boolean isAffine(final Token declaration) {
        return declaration != null && affineDeclarations.containsKey(declaration);
    }

    /// The loop depth at which the declaration was introduced, or -1 when it is not affine.
    int affineLoopDepth(final Token declaration) {
        if (declaration == null) return -1;
        final var depth = affineDeclarations.get(declaration);
        return depth == null ? -1 : depth;
    }

    void markConsumed(final Token declaration) {
        if (declaration != null) consumedDeclarations.put(declaration, Boolean.TRUE);
    }

    boolean isConsumed(final Token declaration) {
        return declaration != null && consumedDeclarations.containsKey(declaration);
    }

    /// A fresh declaration starts unconsumed, which also resets a loop-local binding carried over
    /// by the previous analysis of the same body.
    void clearConsumed(final Token declaration) {
        if (declaration != null) consumedDeclarations.remove(declaration);
    }

    IdentityHashMap<Token, Integer> affineDeclarations() {
        return affineDeclarations;
    }

    IdentityHashMap<Token, Boolean> consumedDeclarations() {
        return consumedDeclarations;
    }

    void markBorrowed(final Token declaration) {
        if (declaration != null) borrowedDeclarations.put(declaration, Boolean.TRUE);
    }

    boolean isBorrowed(final Token declaration) {
        return declaration != null && borrowedDeclarations.containsKey(declaration);
    }

    IdentityHashMap<Token, Boolean> borrowedDeclarations() {
        return borrowedDeclarations;
    }

    void markCallScoped(final Token declaration) {
        if (declaration != null) callScopedDeclarations.put(declaration, Boolean.TRUE);
    }

    boolean isCallScoped(final Token declaration) {
        return declaration != null && callScopedDeclarations.containsKey(declaration);
    }

    IdentityHashMap<Token, Boolean> callScopedDeclarations() {
        return callScopedDeclarations;
    }

    static FlowState unreachable() {
        final var state = new FlowState();
        state.reachable = false;
        return state;
    }

    boolean isReachable() {
        return reachable;
    }

    void markUnreachable() {
        reachable = false;
    }

    FlowFact get(final Token bindingName) {
        return facts.get(FlowPath.of(bindingName));
    }

    FlowFact get(final FlowPath path) {
        return facts.get(path);
    }

    void put(final Token bindingName, final FlowFact fact) {
        facts.put(FlowPath.of(bindingName), fact);
    }

    void put(final FlowPath path, final FlowFact fact) {
        facts.put(path, fact);
    }

    /** Removes the root fact and every fact whose path is rooted at {@code bindingName}. */
    void remove(final Token bindingName) {
        facts.keySet().removeIf(path -> path.root().equals(bindingName));
        final var prefix = new Term.Path(bindingName, List.of(), ScalarType.INT);
        scalarFacts.removeIf(fact -> Formulas.mentionsPrefix(fact, prefix));
        intervalDomain = intervalDomain.invalidate(prefix);
        clearRangeMetadata(bindingName);
    }

    RangeMetadata rangeMetadata(final Token bindingName) {
        return rangeMetadata.get(bindingName);
    }

    void putRangeMetadata(final Token bindingName, final RangeMetadata metadata) {
        rangeMetadata.put(bindingName, metadata);
    }

    void clearRangeMetadata(final Token bindingName) {
        final var metadata = rangeMetadata.remove(bindingName);
        if (metadata == null || !metadata.removable()) return;
        removeMetadataTerm(metadata.start());
        removeMetadataTerm(metadata.end());
        removeMetadataTerm(metadata.step());
        removeMetadataTerm(metadata.exclusive());
    }

    private void removeMetadataTerm(final Term term) {
        if (!(term instanceof Term.Path path)) return;
        scalarFacts.removeIf(fact -> Formulas.mentionsPrefix(fact, path));
        intervalDomain = intervalDomain.invalidate(path);
    }

    /// Copies facts about {@code source} to {@code target} so a fresh loop temporary keeps the
    /// observations even when the source binding is reassigned later.
    void aliasScalarTerm(final Term source, final Term target) {
        intervalDomain = intervalDomain.aliasTerm(source, target);
        final var replacements = Map.<Term, Term>of(source, target);
        final var additions = new ArrayList<Formula>();
        for (final var fact : scalarFacts) {
            final var replaced = Formulas.substitute(fact, replacements);
            if (!replaced.equals(fact)) additions.add(replaced);
        }
        for (final var addition : additions) addScalarFact(addition);
    }

    /// Drops every fact that depends on heap state reachable through a value or mutable reference.
    /// A potentially effectful call may mutate that state through an alias the compiler cannot see,
    /// so only binding-value facts survive: root nullness and runtime-class facts, and scalar facts
    /// whose terms are rooted at a local binding, including a fixed {@code length} observation.
    /// A `Length` over a member path is a heap observation because the member itself is reachable
    /// state, so it is dropped with the rest.
    void invalidateHeapObservations() {
        facts.keySet().removeIf(path -> !path.isRoot());
        scalarFacts.removeIf(fact -> Formulas.paths(fact).stream()
                .anyMatch(path -> !path.segments().isEmpty()));
        intervalDomain = intervalDomain.invalidateHeapObservations();
    }

    /** Removes the fact at {@code path} and every fact beneath it. */
    void removePath(final FlowPath path) {
        facts.keySet().removeIf(candidate -> candidate.startsWith(path));
        final var prefix = new Term.Path(path.root(), path.members(), ScalarType.INT);
        scalarFacts.removeIf(fact -> Formulas.mentionsPrefix(fact, prefix));
        intervalDomain = intervalDomain.invalidate(prefix);
    }

    void addScalarFact(final Formula fact) {
        final var normalized = Formulas.normalize(fact);
        if (normalized.equals(Formula.FALSE)
                || scalarFacts.contains(Formulas.not(normalized))) {
            scalarFacts.add(normalized);
            intervalDomain = intervalDomain.assume(normalized);
            markUnreachable();
            return;
        }
        scalarFacts.add(normalized);
        intervalDomain = intervalDomain.assume(normalized);
        if (intervalDomain.isContradictory()) markUnreachable();
    }

    Set<Formula> scalarFacts() {
        return Collections.unmodifiableSet(scalarFacts);
    }

    IntIntervalDomain intervalDomain() {
        return intervalDomain;
    }

    /// ZEP-0142 widening: after the fixed backedge threshold, loop-header bounds become intrinsic.
    void widenLoopBounds() {
        intervalDomain = intervalDomain.widenToIntrinsic();
    }

    int writeCount(final Token bindingName) {
        return writeCounts.getOrDefault(bindingName, 0);
    }

    void recordWrite(final Token bindingName) {
        final var count = writeCount(bindingName);
        writeCounts.put(bindingName, count < 0 ? -1 : Math.min(2, count + 1));
    }

    static FlowState join(final FlowState left, final FlowState right) {
        if (!left.reachable) return right.copy();
        if (!right.reachable) return left.copy();
        final var joined = new FlowState();
        for (final var entry : left.facts.entrySet()) {
            final var rightFact = right.facts.get(entry.getKey());
            if (rightFact == null) continue;
            final var leftFact = entry.getValue();
            final Set<TypeDescriptor> alternatives;
            if (leftFact.nonNullAlternatives() == null || rightFact.nonNullAlternatives() == null) {
                alternatives = null;
            } else {
                final var union = new LinkedHashSet<>(leftFact.nonNullAlternatives());
                union.addAll(rightFact.nonNullAlternatives());
                alternatives = union;
            }
            joined.put(entry.getKey(), new FlowFact(
                    leftFact.mayBeNull() || rightFact.mayBeNull(), alternatives));
        }
        joined.scalarFacts.addAll(left.scalarFacts);
        joined.scalarFacts.retainAll(right.scalarFacts);
        joined.intervalDomain = left.intervalDomain.join(right.intervalDomain);
        for (final var entry : left.rangeMetadata.entrySet()) {
            final var rightMetadata = right.rangeMetadata.get(entry.getKey());
            if (rightMetadata != null && rightMetadata.equals(entry.getValue())) {
                joined.rangeMetadata.put(entry.getKey(), entry.getValue());
            }
        }
        final var writtenNames = Collections.newSetFromMap(new IdentityHashMap<Token, Boolean>());
        writtenNames.addAll(left.writeCounts.keySet());
        writtenNames.addAll(right.writeCounts.keySet());
        for (final var name : writtenNames) {
            final var leftCount = left.writeCount(name);
            final var rightCount = right.writeCount(name);
            joined.writeCounts.put(name, leftCount == rightCount ? leftCount : -1);
        }
        // Only a binding that both branches still carry with the same origin survives the join.
        // A branch-local scoped binding is out of scope afterwards, and a differing origin is
        // reported by ScopedFlow at the branch site.
        for (final var entry : left.scopedOrigins.entrySet()) {
            final var rightOrigin = right.scopedOrigins.get(entry.getKey());
            if (rightOrigin != null && rightOrigin.token() == entry.getValue().token()) {
                joined.scopedOrigins.put(entry.getKey(), entry.getValue());
            }
        }
        // Affinity is preserved when either reaching path keeps it, and a binding consumed on any
        // reaching path stays consumed after the join: at-most-once is a restriction, so the
        // conservative direction is the safe one.
        joined.affineDeclarations.putAll(left.affineDeclarations);
        for (final var entry : right.affineDeclarations.entrySet()) {
            joined.markAffine(entry.getKey(), entry.getValue());
        }
        joined.consumedDeclarations.putAll(left.consumedDeclarations);
        joined.consumedDeclarations.putAll(right.consumedDeclarations);
        return joined;
    }

    boolean sameAs(final FlowState other) {
        if (reachable != other.reachable || facts.size() != other.facts.size()
                || scalarFacts.size() != other.scalarFacts.size()
                || !intervalDomain.sameAs(other.intervalDomain)
                || writeCounts.size() != other.writeCounts.size()
                || scopedOrigins.size() != other.scopedOrigins.size()
                || affineDeclarations.size() != other.affineDeclarations.size()
                || consumedDeclarations.size() != other.consumedDeclarations.size()
                || rangeMetadata.size() != other.rangeMetadata.size()) return false;
        for (final var entry : facts.entrySet()) {
            if (!Objects.equals(entry.getValue(), other.facts.get(entry.getKey()))) return false;
        }
        for (final var fact : scalarFacts) {
            if (!other.scalarFacts.contains(fact)) return false;
        }
        for (final var entry : writeCounts.entrySet()) {
            if (!Objects.equals(entry.getValue(), other.writeCounts.get(entry.getKey()))) return false;
        }
        for (final var entry : scopedOrigins.entrySet()) {
            final var otherOrigin = other.scopedOrigins.get(entry.getKey());
            if (otherOrigin == null || otherOrigin.token() != entry.getValue().token()) return false;
        }
        for (final var entry : affineDeclarations.entrySet()) {
            if (!Objects.equals(entry.getValue(), other.affineDeclarations.get(entry.getKey()))) return false;
        }
        for (final var entry : rangeMetadata.entrySet()) {
            if (!Objects.equals(entry.getValue(), other.rangeMetadata.get(entry.getKey()))) return false;
        }
        for (final var declaration : consumedDeclarations.keySet()) {
            if (!other.consumedDeclarations.containsKey(declaration)) return false;
        }
        return true;
    }
}
