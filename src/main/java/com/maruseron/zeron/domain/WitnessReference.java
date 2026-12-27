package com.maruseron.zeron.domain;

import java.util.Objects;

/// ZEP-0232: one source-level witness index attached to a type argument. A reference is either a
/// named witness declaration, a bound witness variable, or the canonical index for a contract and
/// target type. The reference participates in source-level type identity but has no runtime
/// descriptor of its own.
public final class WitnessReference {
    public enum Kind {
        NAMED,
        VARIABLE,
        CANONICAL
    }

    private final Kind kind;
    private final String sourceName;
    private final String stableKey;
    private final TypeParameterDescriptor variableOwner;
    private final int binderIndex;
    private final TypeDescriptor contract;
    private final TypeDescriptor target;

    private WitnessReference(final Kind kind, final String sourceName, final String stableKey,
                             final TypeParameterDescriptor variableOwner, final int binderIndex,
                             final TypeDescriptor contract, final TypeDescriptor target) {
        this.kind = Objects.requireNonNull(kind);
        this.sourceName = sourceName;
        this.stableKey = stableKey;
        this.variableOwner = variableOwner;
        this.binderIndex = binderIndex;
        this.contract = contract;
        this.target = target;
    }

    /// An unresolved named witness reference as written in source.
    public static WitnessReference named(final String sourceName) {
        return new WitnessReference(Kind.NAMED, sourceName, null, null, -1, null, null);
    }

    /// A named witness reference resolved to a declaration and its applied contract and target.
    public static WitnessReference namedResolved(final String sourceName, final String stableKey,
                                                 final TypeDescriptor contract, final TypeDescriptor target) {
        return new WitnessReference(Kind.NAMED, sourceName, stableKey, null, -1, contract, target);
    }

    /// A forwarding reference to a binder on an enclosing type parameter.
    public static WitnessReference boundVariable(final TypeParameterDescriptor owner,
                                                 final int binderIndex, final String sourceName,
                                                 final TypeDescriptor contract, final TypeDescriptor target) {
        return new WitnessReference(Kind.VARIABLE, sourceName, null, owner, binderIndex,
                contract, target);
    }

    /// The canonical index for one contract on one target type.
    public static WitnessReference canonical(final String sourceName,
                                             final TypeDescriptor contract, final TypeDescriptor target) {
        return new WitnessReference(Kind.CANONICAL, sourceName, null, null, -1, contract, target);
    }

    public Kind kind() {
        return kind;
    }

    public String sourceName() {
        return sourceName;
    }

    /// The qualified declaration identity for a named witness, or a bound-variable key.
    public String stableKey() {
        if (kind == Kind.NAMED && stableKey != null) return stableKey;
        if (kind == Kind.VARIABLE && variableOwner != null) {
            return "binder:" + variableOwner.scopeId() + ":" + variableOwner.name() + ":" + binderIndex;
        }
        return canonicalKey();
    }

    public String canonicalKey() {
        return "canonical:" + TypeFormatter.format(contract) + "@" + TypeFormatter.format(target);
    }

    public TypeParameterDescriptor variableOwner() {
        return variableOwner;
    }

    public int binderIndex() {
        return binderIndex;
    }

    public TypeDescriptor contract() {
        return contract;
    }

    public TypeDescriptor target() {
        return target;
    }

    public boolean isResolved() {
        return kind == Kind.CANONICAL
                || kind == Kind.VARIABLE && contract != null && target != null
                || kind == Kind.NAMED && contract != null && target != null;
    }

    public boolean isCanonicalIndex() {
        return kind == Kind.CANONICAL;
    }

    public WitnessReference withVariableOwner(final TypeParameterDescriptor owner,
                                              final TypeDescriptor contract,
                                              final TypeDescriptor target) {
        return boundVariable(owner, binderIndex, sourceName, contract, target);
    }

    public WitnessReference withTypes(final TypeDescriptor substitutedContract,
                                      final TypeDescriptor substitutedTarget) {
        return new WitnessReference(kind, sourceName, stableKey, variableOwner, binderIndex,
                substitutedContract, substitutedTarget);
    }

    @Override
    public boolean equals(final Object other) {
        if (this == other) return true;
        if (!(other instanceof WitnessReference that)) return false;
        if (kind != that.kind) return false;
        return switch (kind) {
            case CANONICAL -> Objects.equals(contract, that.contract)
                    && Objects.equals(target, that.target);
            case NAMED -> Objects.equals(stableKey, that.stableKey)
                    && (stableKey != null || Objects.equals(sourceName, that.sourceName));
            case VARIABLE -> Objects.equals(variableOwner, that.variableOwner)
                    && binderIndex == that.binderIndex;
        };
    }

    @Override
    public int hashCode() {
        return switch (kind) {
            case CANONICAL -> Objects.hash(kind, contract, target);
            case NAMED -> Objects.hash(kind, stableKey != null ? stableKey : sourceName);
            case VARIABLE -> Objects.hash(kind, variableOwner, binderIndex);
        };
    }

    @Override
    public String toString() {
        return switch (kind) {
            case CANONICAL -> "#canonical(" + TypeFormatter.format(contract)
                    + "@" + TypeFormatter.format(target) + ")";
            case NAMED -> stableKey != null ? stableKey : sourceName;
            case VARIABLE -> sourceName != null ? sourceName
                    : (variableOwner == null ? "?" : variableOwner.name()) + "#" + binderIndex;
        };
    }
}
