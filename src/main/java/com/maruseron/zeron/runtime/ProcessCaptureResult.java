package com.maruseron.zeron.runtime;

/// Captured result of one child process.
public final class ProcessCaptureResult {
    private final int exitCode;
    private final byte[] stdout;
    private final byte[] stderr;

    public ProcessCaptureResult(final int exitCode, final byte[] stdout, final byte[] stderr) {
        this.exitCode = exitCode;
        this.stdout = stdout == null ? new byte[0] : stdout.clone();
        this.stderr = stderr == null ? new byte[0] : stderr.clone();
    }

    public int exitCode() {
        return exitCode;
    }

    public byte[] stdout() {
        return stdout.clone();
    }

    public byte[] stderr() {
        return stderr.clone();
    }
}
