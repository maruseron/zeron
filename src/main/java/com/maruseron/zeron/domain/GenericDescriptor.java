package com.maruseron.zeron.domain;

import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/// A generic type application. The `scoped` and `once` flags carry the ZEP-0202 canonical outer
/// form: a qualified element argument `Box<scoped T>` normalizes to `scoped Box<T>`, so the
/// qualifier belongs to the container rather than to the argument. The flags are static metadata;
/// neither flag changes the runtime descriptor or adds a wrapper.
public final class GenericDescriptor implements TypeDescriptor {
    private final NominalDescriptor baseType;
    private final List<TypeDescriptor> typeParameters;
    private final boolean scoped;
    private final boolean once;
    /// ZEP-0237: one qualifier per type argument for a declared multi-parameter container, such as
    /// `Map<scoped K, scoped V>`. The lists are empty for the canonical single-parameter form, which
    /// keeps carrying its qualifier in the outer flags.
    private final List<Boolean> scopedPositions;
    private final List<Boolean> oncePositions;
    /// ZEP-0232: one witness list per type argument. An empty outer list means no argument carries
    /// a witness index. After resolution, binder-bearing parameters always carry their indexes
    /// (explicit or canonical) here, so defaulting and explicit canonical forwarding compare equal.
    private List<List<WitnessReference>> witnessArguments;

    public GenericDescriptor(NominalDescriptor baseType, List<TypeDescriptor> typeParameters) {
        this(baseType, typeParameters, false, false);
    }

    public GenericDescriptor(NominalDescriptor baseType, List<TypeDescriptor> typeParameters,
                             boolean scoped, boolean once) {
        this(baseType, typeParameters, scoped, once, List.of(), List.of());
    }

    public GenericDescriptor(NominalDescriptor baseType, List<TypeDescriptor> typeParameters,
                             boolean scoped, boolean once,
                             List<Boolean> scopedPositions, List<Boolean> oncePositions) {
        this(baseType, typeParameters, scoped, once, scopedPositions, oncePositions, List.of());
    }

    public GenericDescriptor(NominalDescriptor baseType, List<TypeDescriptor> typeParameters,
                             boolean scoped, boolean once,
                             List<Boolean> scopedPositions, List<Boolean> oncePositions,
                             List<List<WitnessReference>> witnessArguments) {
        this.baseType = baseType;
        this.typeParameters = typeParameters;
        this.scoped = scoped;
        this.once = once;
        // Canonicalize: a single-parameter application, and one with no qualified position, keeps
        // its qualifier in the outer flags so both construction paths compare equal.
        final var anyQualified = scopedPositions.stream().anyMatch(Boolean::booleanValue)
                || oncePositions.stream().anyMatch(Boolean::booleanValue);
        if (!anyQualified || typeParameters.size() <= 1) {
            this.scopedPositions = List.of();
            this.oncePositions = List.of();
        } else {
            this.scopedPositions = List.copyOf(scopedPositions);
            this.oncePositions = List.copyOf(oncePositions);
        }
        this.witnessArguments = normalizeWitnessArguments(witnessArguments, typeParameters.size());
    }

    private static List<List<WitnessReference>> normalizeWitnessArguments(
            final List<List<WitnessReference>> witnesses, final int argumentCount) {
        if (witnesses == null || witnesses.isEmpty()
                || witnesses.stream().allMatch(List::isEmpty)) return List.of();
        final var normalized = new java.util.ArrayList<List<WitnessReference>>(argumentCount);
        for (int index = 0; index < argumentCount; index++) {
            normalized.add(index < witnesses.size()
                    ? List.copyOf(witnesses.get(index)) : List.of());
        }
        return List.copyOf(normalized);
    }

    public List<List<WitnessReference>> witnessArguments() {
        return witnessArguments;
    }

    public boolean hasWitnesses() {
        return !witnessArguments.isEmpty();
    }

    public List<WitnessReference> witnessesFor(final int argumentIndex) {
        if (argumentIndex < 0 || argumentIndex >= witnessArguments.size()) return List.of();
        return witnessArguments.get(argumentIndex);
    }

    /// Publishes the resolved witness indexes for this application. Source-level identity reads
    /// these lists directly; the runtime descriptor continues to ignore them.
    public void initializeWitnesses(final List<List<WitnessReference>> witnesses) {
        witnessArguments = normalizeWitnessArguments(witnesses, typeParameters.size());
    }

    public GenericDescriptor withWitnesses(final List<List<WitnessReference>> witnesses) {
        return new GenericDescriptor(baseType, typeParameters, scoped, once,
                scopedPositions, oncePositions, witnesses);
    }

    @Override
    public String name() {
        return baseType.name();
    }

    /// Whether this application is the canonical `scoped<o> Container<T>` form.
    public boolean isScoped() {
        return scoped;
    }

    /// Whether this application is the canonical `once Container<T>` form.
    public boolean isOnce() {
        return once;
    }

    public boolean isQualified() {
        return scoped || once || !scopedPositions.isEmpty() || !oncePositions.isEmpty();
    }

    /// ZEP-0237: whether the type argument at `index` is the scoped position of a multi-parameter
    /// container. The canonical single-parameter form keeps answering from the outer flag.
    public boolean isScopedAt(final int index) {
        if (index < 0) return false;
        if (index < scopedPositions.size()) return scopedPositions.get(index);
        return index == 0 && scoped;
    }

    /// ZEP-0237: whether the type argument at `index` is the affine position.
    public boolean isOnceAt(final int index) {
        if (index < 0) return false;
        if (index < oncePositions.size()) return oncePositions.get(index);
        return index == 0 && once;
    }

    public List<Boolean> scopedPositions() {
        return scopedPositions;
    }

    public List<Boolean> oncePositions() {
        return oncePositions;
    }

    public GenericDescriptor withQualifiers(final boolean scoped, final boolean once) {
        if (this.scoped == scoped && this.once == once) return this;
        return new GenericDescriptor(baseType, typeParameters, scoped, once,
                scopedPositions, oncePositions, witnessArguments);
    }

    @Override
    public String descriptor() {
        // Neither qualifier has a runtime descriptor, so the descriptor stays the unqualified shape.
        // The flags travel through the equality/hash and the API-index encoding only.
        // generic annotation + arity
        return "@ " + typeParameters.size() + " "
                // main type
                + baseType.descriptor() + " "
                // type parameters separated by space
                + typeParameters.stream().map(TypeDescriptor::descriptor).collect(Collectors.joining(" "));
    }

    public NominalDescriptor baseType() {
        return baseType;
    }

    public List<TypeDescriptor> typeParameters() {
        return typeParameters;
    }

    @Override
    public boolean equals(Object obj) {
        if (obj == this) return true;
        if (!(obj instanceof GenericDescriptor that)) return false;
        return Objects.equals(this.baseType,       that.baseType) &&
               Objects.equals(this.typeParameters, that.typeParameters) &&
               this.scoped == that.scoped &&
               this.once == that.once &&
               Objects.equals(this.scopedPositions, that.scopedPositions) &&
               Objects.equals(this.oncePositions, that.oncePositions) &&
               Objects.equals(this.witnessArguments, that.witnessArguments);
    }

    @Override
    public int hashCode() {
        return Objects.hash(baseType, typeParameters, scoped, once,
                scopedPositions, oncePositions, witnessArguments);
    }

    @Override
    public String toString() {
        return "TypeDescriptor.Generic[" + (scoped ? "scoped" : "") + (once ? "once" : "")
                + (scopedPositions.isEmpty() ? "" : scopedPositions + "/" + oncePositions)
                + baseType + "<" +
                java.util.stream.IntStream.range(0, typeParameters().size())
                        .mapToObj(index -> typeParameters().get(index).toString()
                                + (index < witnessArguments.size() && !witnessArguments.get(index).isEmpty()
                                        ? " with " + witnessArguments.get(index) : ""))
                        .collect(Collectors.joining(", "))
                + ">]";
    }
}
