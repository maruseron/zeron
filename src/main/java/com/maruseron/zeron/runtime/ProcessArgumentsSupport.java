package com.maruseron.zeron.runtime;

/// Records the entry arguments from the generated program entry so library code can read them
/// without exposing process-global state. Kept in its own tiny class so generated programs that
/// never use `zeron.process` do not carry the rest of process support.
public final class ProcessArgumentsSupport {
    private static volatile String[] recordedArguments;

    private ProcessArgumentsSupport() {}

    public static void recordArguments(final String[] arguments) {
        recordedArguments = arguments == null ? new String[0] : arguments.clone();
    }

    public static String[] recorded() {
        final String[] recorded = recordedArguments;
        return recorded == null ? null : recorded.clone();
    }
}
