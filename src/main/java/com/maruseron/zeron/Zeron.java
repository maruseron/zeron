package com.maruseron.zeron;

import com.maruseron.zeron.cli.CliApplication;

import java.io.IOException;

public final class Zeron {
    private Zeron() {}

    public static void main(final String... args) throws IOException {
        final var exitCode = runCli(args);
        if (exitCode != 0) System.exit(exitCode);
    }

    public static int runCli(final String... args) throws IOException {
        return CliApplication.run(ZeronVersion.current(), args);
    }
}
