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

    public GenericDescriptor(NominalDescriptor baseType, List<TypeDescriptor> typeParameters) {
        this(baseType, typeParameters, false, false);
    }

    public GenericDescriptor(NominalDescriptor baseType, List<TypeDescriptor> typeParameters,
                             boolean scoped, boolean once) {
        this.baseType = baseType;
        this.typeParameters = typeParameters;
        this.scoped = scoped;
        this.once = once;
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
        return scoped || once;
    }

    public GenericDescriptor withQualifiers(final boolean scoped, final boolean once) {
        if (this.scoped == scoped && this.once == once) return this;
        return new GenericDescriptor(baseType, typeParameters, scoped, once);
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
               this.once == that.once;
    }

    @Override
    public int hashCode() {
        return Objects.hash(baseType, typeParameters, scoped, once);
    }

    @Override
    public String toString() {
        return "TypeDescriptor.Generic[" + (scoped ? "scoped" : "") + (once ? "once" : "")
                + baseType + "<" +
                typeParameters().stream().map(TypeDescriptor::toString).collect(Collectors.joining(", "))
                + ">]";
    }
}
