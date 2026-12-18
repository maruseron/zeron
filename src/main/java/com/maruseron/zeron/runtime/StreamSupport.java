package com.maruseron.zeron.runtime;

/// Host-side one-shot lifecycle for `zeron.collections.Stream`.
///
/// A stream starts `Unused`. A terminal operation claims the single cursor and moves it to
/// `Consuming`; normal completion moves it to `Done`, and `close` moves any non-terminal state to
/// `Closed`. Misuse is a programming error reported as an [IllegalStateException] with a message
/// that distinguishes "already consumed", "closed", and "currently consuming".
public final class StreamSupport {
    private static final int UNUSED = 0;
    private static final int CONSUMING = 1;
    private static final int DONE = 2;
    private static final int CLOSED = 3;

    private int state = UNUSED;

    private StreamSupport() {}

    /// Creates a fresh stream lifecycle.
    public static StreamSupport open() {
        return new StreamSupport();
    }

    /// Claims the single terminal cursor.
    public void claimTerminal() {
        switch (state) {
            case UNUSED -> state = CONSUMING;
            case CONSUMING -> throw violation("currently consuming");
            case DONE -> throw violation("already consumed");
            case CLOSED -> throw violation("closed");
            default -> throw new IllegalStateException("Unknown stream state " + state + ".");
        }
    }

    /// Consumes the stream while building a derived pipeline.
    public void claimDerived() {
        switch (state) {
            case UNUSED -> state = DONE;
            case CONSUMING -> throw violation("currently consuming");
            case DONE -> throw violation("already consumed");
            case CLOSED -> throw violation("closed");
            default -> throw new IllegalStateException("Unknown stream state " + state + ".");
        }
    }

    /// Finishes a terminal consumption, leaving a concurrent close in `Closed`.
    public void finishTerminal() {
        if (state == CONSUMING) state = DONE;
    }

    /// Moves any non-terminal state to `Closed`. Idempotent and effect-free.
    ///
    /// Returns `true` only when this call changed the state, so the caller can close its cursor
    /// exactly once.
    public boolean close() {
        if (state == UNUSED || state == CONSUMING) {
            state = CLOSED;
            return true;
        }
        return false;
    }

    /// Whether `close` moved this stream to `Closed`.
    public boolean isClosed() {
        return state == CLOSED;
    }

    /// Whether this stream has already completed a terminal operation.
    public boolean isConsumed() {
        return state == DONE;
    }

    private static IllegalStateException violation(final String state) {
        return new IllegalStateException("A stream is " + state + ".");
    }
}
