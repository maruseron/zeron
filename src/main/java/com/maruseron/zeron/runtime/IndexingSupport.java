package com.maruseron.zeron.runtime;

/// Host support for the standard indexing failure.
///
/// `zeron.lang.indexingFailure` binds here so every `Index.fetch` witness raises the same failure
/// type that an intrinsic array read raises ([java.lang.IndexOutOfBoundsException]).
public final class IndexingSupport {
    private IndexingSupport() {}

    /// Always raises the standard indexing failure for `key`.
    public static boolean fail(final String key) {
        throw new IndexOutOfBoundsException("No value for key '" + key + "'.");
    }
}
