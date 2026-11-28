package com.maruseron.zeron.domain;

/// The late-bound `Self` result of a contract. It is nominal over the owning contract for member
/// lookup and bytecode erasure, but keeps a distinct runtime type for source formatting, API-index
/// encoding, and conformance substitution.
public final class SelfDescriptor extends NominalDescriptor {
    public SelfDescriptor(final String contractName) {
        super(contractName);
    }

    @Override
    public String toString() {
        return "TypeDescriptor.Self[" + name() + "]";
    }
}
