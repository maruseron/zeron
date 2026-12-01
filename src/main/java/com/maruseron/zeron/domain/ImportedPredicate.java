package com.maruseron.zeron.domain;

/**
 * The reconstructed validator expression of a guarded newtype imported from a compiled library.
 * It carries the exported predicate encoding rather than source syntax; the encoding is decoded on
 * demand and an unknown version behaves as an absent predicate.
 */
public record ImportedPredicate(String encoding) {
    public ImportedPredicate {
        if (encoding == null) throw new IllegalArgumentException("A predicate encoding is required.");
    }
}
