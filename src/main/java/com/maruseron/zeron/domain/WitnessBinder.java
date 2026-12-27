package com.maruseron.zeron.domain;

import java.util.Objects;

/// ZEP-0232: one evidence binder declared on a type parameter. The binder is an implicitly
/// quantified evidence parameter of the enclosing declaration. `boundIndex` is the index of the
/// binder's contract in the owning type parameter's bound list, so the existing hidden evidence
/// machinery can supply and store the witness without a runtime change.
public final class WitnessBinder {
    private final String name;
    private final TypeDescriptor contract;
    private final boolean canonical;
    private final int boundIndex;

    public WitnessBinder(final String name, final TypeDescriptor contract, final boolean canonical,
                         final int boundIndex) {
        this.name = Objects.requireNonNull(name);
        this.contract = Objects.requireNonNull(contract);
        this.canonical = canonical;
        this.boundIndex = boundIndex;
    }

    public WitnessBinder withContract(final TypeDescriptor substitutedContract) {
        return new WitnessBinder(name, substitutedContract, canonical, boundIndex);
    }

    public String name() {
        return name;
    }

    public TypeDescriptor contract() {
        return contract;
    }

    public boolean isCanonical() {
        return canonical;
    }

    public int boundIndex() {
        return boundIndex;
    }

    @Override
    public boolean equals(final Object other) {
        return this == other
                || other instanceof WitnessBinder that
                && name.equals(that.name)
                && contract.equals(that.contract)
                && canonical == that.canonical
                && boundIndex == that.boundIndex;
    }

    @Override
    public int hashCode() {
        return Objects.hash(name, contract, canonical, boundIndex);
    }

    @Override
    public String toString() {
        return name + ": " + (canonical ? "canonical " : "") + TypeFormatter.format(contract);
    }
}
