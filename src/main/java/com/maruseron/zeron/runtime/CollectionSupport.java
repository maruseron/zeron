package com.maruseron.zeron.runtime;

/// Host support for fail-fast iteration over mutable collections.
///
/// `zeron.collections.raiseCollectionModified` binds here so every collection iterator
/// reports the same programming-error panic when its collection changes during iteration.
public final class CollectionSupport {
    private CollectionSupport() {}

    /// Always raises the modification panic with the fixed message.
    public static boolean fail() {
        throw new IllegalStateException("A collection was modified during iteration.");
    }
}
