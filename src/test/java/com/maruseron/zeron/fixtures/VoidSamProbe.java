package com.maruseron.zeron.fixtures;

/// ZEP-0198 stage 1: a host `void` SAM boundary for a `Unit`-returning Zeron function reference.
/// The record counter proves the function body ran through the SAM instead of only linking.
public final class VoidSamProbe {
    private static int calls;

    private VoidSamProbe() {
    }

    public static void reset() {
        calls = 0;
    }

    public static int calls() {
        return calls;
    }

    public static void record() {
        calls++;
    }

    public static void run(final Runnable runnable) {
        runnable.run();
    }
}
