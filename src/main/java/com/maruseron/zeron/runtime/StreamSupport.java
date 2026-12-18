package com.maruseron.zeron.runtime;

/// Host-side one-shot lifecycle for `zeron.collections.Stream`.
///
/// A stream starts `Unused`. A terminal operation claims the single cursor and moves it to
/// `Active`; normal completion moves it to `Done`, and `close` moves any non-terminal state to
/// `Closed`. Misuse is a programming error reported as an [IllegalStateException] with a message
/// that distinguishes "already consumed", "closed", and "currently consuming".
public final class StreamSupport {
    private final OneShotLifecycle lifecycle = OneShotLifecycle.open();

    private StreamSupport() {}

    /// Creates a fresh stream lifecycle.
    public static StreamSupport open() {
        return new StreamSupport();
    }

    /// Claims the single terminal cursor.
    public void claimTerminal() {
        lifecycle.claimTerminal("stream");
    }

    /// Consumes the stream while building a derived pipeline.
    public void claimDerived() {
        lifecycle.claimDerived("stream");
    }

    /// Finishes a terminal consumption, leaving a concurrent close in `Closed`.
    public void finishTerminal() {
        lifecycle.finishTerminal();
    }

    /// Moves any non-terminal state to `Closed`. Idempotent and effect-free.
    ///
    /// Returns `true` only when this call changed the state, so the caller can close its cursor
    /// exactly once.
    public boolean close() {
        return lifecycle.close();
    }

    /// Whether `close` moved this stream to `Closed`.
    public boolean isClosed() {
        return lifecycle.isClosed();
    }

    /// Whether this stream has already completed a terminal operation.
    public boolean isConsumed() {
        return lifecycle.isConsumed();
    }
}
