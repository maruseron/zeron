package com.maruseron.zeron.runtime;

/// Host support for the standard indexing failure.
///
/// `zeron.lang.raiseIndexingFailure` binds here so every `Index.fetch` implementation raises the
/// same failure type that an intrinsic array read raises
/// ([java.lang.IndexOutOfBoundsException]).
public final class IndexingSupport {
    private IndexingSupport() {}

    /// Always raises the standard indexing failure with `message`.
    public static boolean fail(final String message) {
        throw new IndexOutOfBoundsException(message);
    }
}
