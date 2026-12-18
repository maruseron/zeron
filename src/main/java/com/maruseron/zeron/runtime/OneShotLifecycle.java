package com.maruseron.zeron.runtime;

/// Internal lifecycle state shared by `Stream` and `Generator`.
///
/// `Unused` is a fresh value, `Active` is a claimed or running one-shot consumption, `Done` is a
/// completed consumption, and `Closed` is an explicit close. Streams treat `Active` as a terminal
/// in progress; generators pause back to `Unused` between pulls while their cursor stays alive.
final class OneShotLifecycle {
    private static final int UNUSED = 0;
    private static final int ACTIVE = 1;
    private static final int DONE = 2;
    private static final int CLOSED = 3;

    private int state = UNUSED;

    static OneShotLifecycle open() {
        return new OneShotLifecycle();
    }

    void claimTerminal(final String owner) {
        switch (state) {
            case UNUSED -> state = ACTIVE;
            case ACTIVE -> throw violation(owner, "currently consuming");
            case DONE -> throw violation(owner, "already consumed");
            case CLOSED -> throw violation(owner, "closed");
            default -> throw new IllegalStateException("Unknown " + owner + " state " + state + ".");
        }
    }

    void claimDerived(final String owner) {
        switch (state) {
            case UNUSED -> state = DONE;
            case ACTIVE -> throw violation(owner, "currently consuming");
            case DONE -> throw violation(owner, "already consumed");
            case CLOSED -> throw violation(owner, "closed");
            default -> throw new IllegalStateException("Unknown " + owner + " state " + state + ".");
        }
    }

    /// Starts or continues a generator pull. A re-entrant pull while one is in flight is a
    /// programming error; an ordinary pull starts from the paused `Unused` state.
    void beginPull(final String owner) {
        switch (state) {
            case UNUSED -> state = ACTIVE;
            case ACTIVE -> throw violation(owner, "currently consuming");
            case DONE -> throw violation(owner, "already consumed");
            case CLOSED -> throw violation(owner, "closed");
            default -> throw new IllegalStateException("Unknown " + owner + " state " + state + ".");
        }
    }

    /// Pauses a generator after one yielded value so the next pull can resume it.
    void pause() {
        if (state == ACTIVE) state = UNUSED;
    }

    void markDone() {
        if (state == UNUSED || state == ACTIVE) state = DONE;
    }

    /// Finishes a terminal consumption, leaving a concurrent close in `Closed`.
    void finishTerminal() {
        if (state == ACTIVE) state = DONE;
    }

    /// Moves any non-terminal state to `Closed`. Idempotent and effect-free.
    ///
    /// Returns `true` only when this call changed the state, so the caller can close its cursor
    /// exactly once.
    boolean close() {
        if (state == UNUSED || state == ACTIVE) {
            state = CLOSED;
            return true;
        }
        return false;
    }

    boolean isClosed() {
        return state == CLOSED;
    }

    boolean isConsumed() {
        return state == DONE;
    }

    boolean isDone() {
        return state == DONE || state == CLOSED;
    }

    static IllegalStateException violation(final String owner, final String detail) {
        return new IllegalStateException("A " + owner + " is " + detail + ".");
    }
}
