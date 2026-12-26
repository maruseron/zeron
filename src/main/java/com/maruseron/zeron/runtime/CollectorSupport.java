package com.maruseron.zeron.runtime;

/// Host support for `zeron.collections.raiseCollectorFinished`.
///
/// `zeron.collections.raiseCollectorFinished` binds here so every built-in collector reports the
/// same programming-error panic when it is used after `finish`.
public final class CollectorSupport {
    private CollectorSupport() {}

    /// Always raises the finished-collector panic.
    public static boolean fail() {
        throw new IllegalStateException("A collector is already finished.");
    }
}
