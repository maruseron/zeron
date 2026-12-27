package com.maruseron.zeron.domain;

import java.util.Objects;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

public final class TypeParameterDescriptor implements TypeDescriptor {
    private static final AtomicInteger NEXT_SCOPE_ID = new AtomicInteger();

    public static int nextScopeId() {
        return NEXT_SCOPE_ID.incrementAndGet();
    }
    /// Prefix for the hidden type parameter introduced by a parameter-position anonymous
    /// existential. The parameter is part of the lowered signature, but it is not written by
    /// source and does not consume an explicit call-site type argument.
    public static final String ANONYMOUS_EXISTENTIAL_PREFIX = "$zeron$anonymous$";

    public enum Variance {
        INVARIANT,
        COVARIANT
    }

    private final int scopeId;
    private final String name;
    private List<TypeDescriptor> bounds;
    /// ZEP-0231: parallel flags for `canonical` contract bounds. Bounds and qualifiers are not
    /// part of type-parameter identity, so equality and hashing ignore them.
    private List<Boolean> canonicalBounds = List.of();
    /// ZEP-0232: evidence binders declared on this parameter. They are source-level metadata;
    /// their contracts also appear in `bounds` so the existing hidden evidence ABI is reused.
    private List<WitnessBinder> witnessBinders = List.of();
    private final boolean higherKinded;
    private final Variance variance;
    private boolean nullableArguments;
    private final boolean effectKind;
    private final boolean effectRowKind;
    private boolean mutableArguments;
    private boolean immutableArguments;
    /// ZEP-0202: this parameter may receive a `scoped` type argument, which qualifies the
    /// enclosing container and preserves the element's origin.
    private boolean scopedArguments;
    /// ZEP-0202: this parameter may receive an affine (`once`) type argument, which makes the
    /// enclosing container affine.
    private boolean onceArguments;
    private boolean reified;
    private boolean storedExistential;
    private boolean openingBinder;
    private TypeDescriptor openedActualType;
    private TypeParameterDescriptor openedEvidenceSource;
    private TypeParameterDescriptor openedReifiedSource;

    public TypeParameterDescriptor(final int scopeId, final String name) {
        this(scopeId, name, List.of(), false, Variance.INVARIANT);
    }

    public TypeParameterDescriptor(final int scopeId,
                                   final String name,
                                   final TypeDescriptor bound) {
        this(scopeId, name, bound == null ? List.of() : List.of(bound), false, Variance.INVARIANT);
    }

    public TypeParameterDescriptor(final int scopeId,
                                   final String name,
                                   final List<TypeDescriptor> bounds) {
        this(scopeId, name, bounds, false, Variance.INVARIANT);
    }

    public TypeParameterDescriptor(final int scopeId,
                                   final String name,
                                   final List<TypeDescriptor> bounds,
                                   final boolean higherKinded) {
        this(scopeId, name, bounds, higherKinded, Variance.INVARIANT);
    }

    public TypeParameterDescriptor(final int scopeId,
                                   final String name,
                                   final List<TypeDescriptor> bounds,
                                   final boolean higherKinded,
                                   final Variance variance) {
        this(scopeId, name, bounds, higherKinded, variance, false, false);
    }

    public TypeParameterDescriptor(final int scopeId,
                                   final String name,
                                   final List<TypeDescriptor> bounds,
                                   final boolean higherKinded,
                                   final Variance variance,
                                   final boolean nullableArguments,
                                   final boolean effectKind) {
        this(scopeId, name, bounds, higherKinded, variance, nullableArguments, effectKind, false);
    }

    public TypeParameterDescriptor(final int scopeId,
                                   final String name,
                                   final List<TypeDescriptor> bounds,
                                   final boolean higherKinded,
                                   final Variance variance,
                                   final boolean nullableArguments,
                                   final boolean effectKind,
                                   final boolean mutableArguments) {
        this(scopeId, name, bounds, higherKinded, variance, nullableArguments, effectKind, false,
                mutableArguments);
    }

    public TypeParameterDescriptor(final int scopeId,
                                   final String name,
                                   final List<TypeDescriptor> bounds,
                                   final boolean higherKinded,
                                   final Variance variance,
                                   final boolean nullableArguments,
                                   final boolean effectKind,
                                   final boolean effectRowKind,
                                   final boolean mutableArguments) {
        this(scopeId, name, bounds, higherKinded, variance, nullableArguments, effectKind,
                effectRowKind, mutableArguments, false);
    }

    public TypeParameterDescriptor(final int scopeId,
                                   final String name,
                                   final List<TypeDescriptor> bounds,
                                   final boolean higherKinded,
                                   final Variance variance,
                                   final boolean nullableArguments,
                                   final boolean effectKind,
                                   final boolean effectRowKind,
                                   final boolean mutableArguments,
                                   final boolean reified) {
        this.scopeId = scopeId;
        this.name = Objects.requireNonNull(name);
        this.bounds = List.copyOf(bounds);
        this.higherKinded = higherKinded;
        this.variance = Objects.requireNonNull(variance);
        if (nullableArguments && effectKind || effectKind && mutableArguments
                || effectKind && effectRowKind
                || effectRowKind && (nullableArguments || mutableArguments)
                || higherKinded && (nullableArguments || effectKind || effectRowKind || mutableArguments)
                || reified && (higherKinded || effectRowKind)) {
            throw new IllegalArgumentException("Invalid type-parameter admissibility markers.");
        }
        this.nullableArguments = nullableArguments;
        this.effectKind = effectKind;
        this.effectRowKind = effectRowKind;
        this.mutableArguments = mutableArguments;
        this.reified = reified;
    }

    public int scopeId() {
        return scopeId;
    }

    public TypeDescriptor bound() {
        return bounds.isEmpty() ? null : bounds.getFirst();
    }

    public List<TypeDescriptor> bounds() {
        return bounds;
    }

    /// Publishes the bounds declared for this parameter. Bounds are not part of type-parameter
    /// identity, so a higher-kinded parameter can be registered before its own bounds are parsed
    /// and later observe the finished list, including self-references such as `S<_>: Monad<S>`.
    public void initializeBounds(final List<TypeDescriptor> declaredBounds) {
        bounds = List.copyOf(declaredBounds);
        if (canonicalBounds.size() != bounds.size()) canonicalBounds = List.of();
    }

    /// Publishes the `canonical` qualifier flags that correspond to this parameter's bounds.
    public void initializeCanonicalBounds(final List<Boolean> declaredFlags) {
        if (declaredFlags == null || declaredFlags.isEmpty()) {
            canonicalBounds = List.of();
            return;
        }
        if (declaredFlags.size() != bounds.size()) {
            throw new IllegalArgumentException(
                    "Canonical bound flags must match the bound count for type parameter " + name);
        }
        canonicalBounds = List.copyOf(declaredFlags);
    }

    public void copyCanonicalBoundsFrom(final TypeParameterDescriptor source) {
        initializeCanonicalBounds(source.canonicalBounds());
    }

    public void initializeWitnessBinders(final List<WitnessBinder> declaredBinders) {
        witnessBinders = declaredBinders == null ? List.of() : List.copyOf(declaredBinders);
    }

    public void copyWitnessBindersFrom(final TypeParameterDescriptor source) {
        initializeWitnessBinders(source.witnessBinders());
    }

    public List<WitnessBinder> witnessBinders() {
        return witnessBinders;
    }

    public boolean hasWitnessBinders() {
        return !witnessBinders.isEmpty();
    }

    public boolean isCanonicalBound(final int boundIndex) {
        return boundIndex >= 0 && boundIndex < canonicalBounds.size()
                && canonicalBounds.get(boundIndex);
    }

    public List<Boolean> canonicalBounds() {
        if (bounds.isEmpty()) return List.of();
        if (canonicalBounds.size() == bounds.size()) return canonicalBounds;
        final var aligned = new java.util.ArrayList<Boolean>(bounds.size());
        for (int index = 0; index < bounds.size(); index++) aligned.add(isCanonicalBound(index));
        return List.copyOf(aligned);
    }

    public boolean isHigherKinded() {
        return higherKinded;
    }

    public Variance variance() {
        return variance;
    }

    public boolean admitsNullableArguments() {
        return nullableArguments;
    }

    /// Returns this parameter with the `nullable` admissibility marker cleared, modelling a value
    /// that flow analysis has proved non-null. Equality ignores the marker, so the copy denotes the
    /// same type parameter and can be used wherever the declared descriptor is expected.
    public TypeParameterDescriptor asNonNull() {
        if (!nullableArguments) return this;
        final var copy = new TypeParameterDescriptor(scopeId, name, bounds, higherKinded, variance,
                false, effectKind, effectRowKind, mutableArguments, reified);
        copy.copyCanonicalBoundsFrom(this);
        copy.copyWitnessBindersFrom(this);
        copy.immutableArguments = immutableArguments;
        copy.scopedArguments = scopedArguments;
        copy.onceArguments = onceArguments;
        copy.storedExistential = storedExistential;
        copy.openingBinder = openingBinder;
        copy.openedActualType = openedActualType;
        copy.openedEvidenceSource = openedEvidenceSource;
        copy.openedReifiedSource = openedReifiedSource;
        return copy;
    }

    /// Initializes this descriptor as a branch-scoped opening binder. The descriptor is created
    /// while parsing the pattern and then receives facts from the source type during resolution.
    /// Binder bounds are not part of type-parameter identity, so already-parsed branch types keep
    /// referring to the same binder.
    public void initializeOpening(final TypeDescriptor actualType,
                                  final List<TypeDescriptor> openingBounds,
                                  final boolean admitsNullable,
                                  final boolean admitsMutable) {
        openingBinder = true;
        openedActualType = actualType;
        bounds = List.copyOf(openingBounds);
        canonicalBounds = List.of();
        witnessBinders = List.of();
        nullableArguments = admitsNullable;
        mutableArguments = admitsMutable;
    }

    public void markOpeningBinder() {
        openingBinder = true;
    }

    public boolean isOpeningBinder() {
        return openingBinder;
    }

    /// The concrete source argument for an opening binder such as `Box<Int>`, or null when the
    /// opened argument is genuinely unknown.
    public TypeDescriptor openedActualType() {
        return openedActualType;
    }

    /// The source parameter whose hidden contract-evidence slots this opening binder inherits.
    public void inheritOpeningEvidence(final TypeParameterDescriptor source) {
        openedEvidenceSource = source.evidenceParameter();
    }

    public TypeParameterDescriptor evidenceParameter() {
        return openedEvidenceSource == null ? this : openedEvidenceSource;
    }

    /// The source parameter whose hidden runtime descriptor this opening binder inherits.
    public void inheritOpeningReified(final TypeParameterDescriptor source) {
        if (source.isReified()) openedReifiedSource = source.reifiedParameter();
    }

    public TypeParameterDescriptor reifiedParameter() {
        return openedReifiedSource == null ? this : openedReifiedSource;
    }

    public boolean isEffectKind() {
        return effectKind;
    }

    public boolean isEffectRowKind() {
        return effectRowKind;
    }

    public boolean admitsMutableArguments() {
        return mutableArguments;
    }

    /// Whether this parameter requires derived deep immutability from its argument (ZEP-0196).
    /// The marker is a check against derived facts, not an author assertion, and is not part of
    /// type-parameter identity.
    public boolean admitsImmutableArguments() {
        return immutableArguments;
    }

    public void markImmutableArguments() {
        if (mutableArguments || effectKind || effectRowKind || higherKinded) {
            throw new IllegalStateException(
                    "'admits immutable' cannot be combined with another admissibility marker: " + name);
        }
        immutableArguments = true;
    }

    /// Whether a `scoped` type argument may be supplied for this parameter (ZEP-0202).
    public boolean admitsScopedArguments() {
        return scopedArguments;
    }

    /// Whether an affine (`once`) type argument may be supplied for this parameter (ZEP-0202).
    public boolean admitsOnceArguments() {
        return onceArguments;
    }

    public void markScopedArguments() {
        if (effectKind || effectRowKind || higherKinded || immutableArguments) {
            throw new IllegalStateException(
                    "'admits scoped' cannot be combined with another admissibility marker: " + name);
        }
        scopedArguments = true;
    }

    public void markOnceArguments() {
        if (effectKind || effectRowKind || higherKinded || immutableArguments) {
            throw new IllegalStateException(
                    "'admits once' cannot be combined with another admissibility marker: " + name);
        }
        onceArguments = true;
    }

    /// Whether this parameter was introduced by lowering an anonymous existential from a
    /// declared parameter type. Such parameters are inferred from arguments and never accepted
    /// as explicit call-site type arguments.
    public boolean isAnonymousExistential() {
        return name.startsWith(ANONYMOUS_EXISTENTIAL_PREFIX);
    }

    /// An anonymous existential in a storing position. Unlike a parameter-position existential it
    /// is not part of the enclosing callable's hidden-parameter signature; its runtime facts are
    /// carried by a holder when they are needed after storage.
    public boolean isStoredExistential() {
        return storedExistential;
    }

    public void markStoredExistential() {
        storedExistential = true;
    }

    /// Whether the callee receives a runtime descriptor for this type parameter as a hidden
    /// parameter. This is an ABI marker, not part of type-parameter identity.
    public boolean isReified() {
        return reified || openedReifiedSource != null;
    }

    /// Marks a non-exported declaration's parameter as requiring a runtime descriptor. The marker
    /// is inferred from the body, before bytecode signatures are emitted, and is deliberately not
    /// part of type-parameter identity or hashing.
    public void markReified() {
        if (higherKinded || effectRowKind) {
            throw new IllegalStateException("This type parameter cannot be reified: " + name);
        }
        reified = true;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public String descriptor() {
        return "#" + scopeId + ":" + name;
    }

    @Override
    public boolean equals(final Object other) {
        return this == other
                || other instanceof TypeParameterDescriptor that
                && scopeId == that.scopeId
                && name.equals(that.name)
                && higherKinded == that.higherKinded
                && effectRowKind == that.effectRowKind
                && variance == that.variance;
    }

    @Override
    public int hashCode() {
        return Objects.hash(scopeId, name, higherKinded, effectRowKind, variance);
    }

    @Override
    public String toString() {
        return "TypeParameter[" + name + "]";
    }
}