package com.maruseron.zeron.runtime;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/// Host-side support for `zeron.process`. The public surface stays Zeron-owned; this helper
/// launches children without a shell, drains captured pipes concurrently, and owns stream and
/// termination details.
public final class ProcessSupport {
    private static final int KIND_PROGRAM_NOT_FOUND = 1;
    private static final int KIND_PERMISSION_DENIED = 2;
    private static final int KIND_SPAWN_FAILURE = 3;
    private static final int KIND_WAIT_FAILURE = 4;
    private static final int KIND_TERMINATION_FAILURE = 5;
    private static final int KIND_OTHER = 6;

    private static final long DISPOSE_GRACE_MILLIS = 500L;

    private ProcessSupport() {}

    /// Returns the recorded entry arguments, or the host process arguments when no entry recorded.
    public static Object[] arguments() {
        final String[] recorded = ProcessArgumentsSupport.recorded();
        if (recorded != null) return recorded;
        return ProcessHandle.current().info().arguments()
                .map(arguments -> arguments.clone())
                .orElseGet(() -> new String[0]);
    }

    /// Returns alternating environment key and value strings.
    public static Object[] environmentSnapshot() {
        final var entries = new ArrayList<Object>();
        for (final var entry : System.getenv().entrySet()) {
            entries.add(entry.getKey());
            entries.add(entry.getValue());
        }
        return entries.toArray();
    }

    public static long processId() {
        return ProcessHandle.current().pid();
    }

    public static int failureKind(final Object cause) {
        if (cause instanceof ProcessException processFailure) return processFailure.kind;
        if (cause instanceof NoSuchFileException) return KIND_PROGRAM_NOT_FOUND;
        if (cause instanceof AccessDeniedException) return KIND_PERMISSION_DENIED;
        return classifyMessage(messageOf((Throwable) cause));
    }

    public static String failureMessage(final Object cause) {
        if (cause == null) return "Process operation failed.";
        return messageOf((Throwable) cause);
    }

    public static boolean isHandle(final Object handle) {
        return handle instanceof Handle;
    }

    public static int run(final String program,
                          final Object[] arguments,
                          final String workingDirectory,
                          final boolean inheritEnvironment,
                          final Object[] environmentPairs,
                          final Object[] removedEnvironmentKeys) throws IOException {
        final ProcessBuilder builder = createBuilder(program, arguments, workingDirectory,
                inheritEnvironment, environmentPairs, removedEnvironmentKeys);
        builder.inheritIO();
        final Process process = launch(builder);
        return waitForExit(process);
    }

    public static ProcessCaptureResult capture(final String program,
                                               final Object[] arguments,
                                               final String workingDirectory,
                                               final boolean inheritEnvironment,
                                               final Object[] environmentPairs,
                                               final Object[] removedEnvironmentKeys,
                                               final int stdinMode,
                                               final byte[] stdinData) throws IOException {
        final ProcessBuilder builder = createBuilder(program, arguments, workingDirectory,
                inheritEnvironment, environmentPairs, removedEnvironmentKeys);
        builder.redirectOutput(ProcessBuilder.Redirect.PIPE);
        builder.redirectError(ProcessBuilder.Redirect.PIPE);
        if (stdinMode == 0) {
            builder.redirectInput(ProcessBuilder.Redirect.INHERIT);
        } else {
            builder.redirectInput(ProcessBuilder.Redirect.PIPE);
        }
        final Process process = launch(builder);
        final var stdout = new ByteArrayOutputStream();
        final var stderr = new ByteArrayOutputStream();
        final var stdoutFailure = new AtomicReference<IOException>();
        final var stderrFailure = new AtomicReference<IOException>();
        final var stdoutThread = readAsync(process.getInputStream(), stdout, stdoutFailure);
        final var stderrThread = readAsync(process.getErrorStream(), stderr, stderrFailure);
        Thread stdinThread = null;
        try {
            if (stdinMode == 1) {
                closeQuietly(process.getOutputStream());
            } else if (stdinMode == 2) {
                final byte[] data = stdinData == null ? new byte[0] : stdinData;
                stdinThread = Thread.ofVirtual().name("zeron-process-stdin").start(() -> {
                    try (final OutputStream input = process.getOutputStream()) {
                        input.write(data);
                        input.flush();
                    } catch (final IOException ignored) {
                        // The child may exit before consuming all supplied input.
                    }
                });
            }
            final int exitCode = waitForExit(process);
            join(stdoutThread);
            join(stderrThread);
            if (stdinThread != null) join(stdinThread);
            if (stdoutFailure.get() != null) throw stdoutFailure.get();
            if (stderrFailure.get() != null) throw stderrFailure.get();
            return new ProcessCaptureResult(exitCode, stdout.toByteArray(), stderr.toByteArray());
        } finally {
            closeQuietly(process.getOutputStream());
            closeQuietly(process.getInputStream());
            closeQuietly(process.getErrorStream());
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    public static Object start(final String program,
                               final Object[] arguments,
                               final String workingDirectory,
                               final boolean inheritEnvironment,
                               final Object[] environmentPairs,
                               final Object[] removedEnvironmentKeys) throws IOException {
        final ProcessBuilder builder = createBuilder(program, arguments, workingDirectory,
                inheritEnvironment, environmentPairs, removedEnvironmentKeys);
        builder.redirectInput(ProcessBuilder.Redirect.PIPE);
        builder.redirectOutput(ProcessBuilder.Redirect.PIPE);
        builder.redirectError(ProcessBuilder.Redirect.PIPE);
        return new Handle(launch(builder));
    }

    public static OutputStream input(final Object handle) {
        return requireHandleUnchecked(handle).process.getOutputStream();
    }

    public static InputStream output(final Object handle) {
        return requireHandleUnchecked(handle).process.getInputStream();
    }

    public static InputStream error(final Object handle) {
        return requireHandleUnchecked(handle).process.getErrorStream();
    }

    public static int waitFor(final Object handle) throws IOException {
        return waitForExit(requireHandle(handle, KIND_WAIT_FAILURE, "wait").process);
    }

    public static Integer waitForDuration(final Object handle, final long timeoutNanoseconds)
            throws IOException {
        final Process process = requireHandle(handle, KIND_WAIT_FAILURE, "wait").process;
        try {
            final long timeout = Math.max(0L, timeoutNanoseconds);
            if (!process.waitFor(timeout, TimeUnit.NANOSECONDS)) return null;
            return process.exitValue();
        } catch (final InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new ProcessException(KIND_WAIT_FAILURE,
                    "Interrupted while waiting for the process.", failure);
        }
    }

    public static boolean isAlive(final Object handle) {
        return requireHandleUnchecked(handle).process.isAlive();
    }

    public static long id(final Object handle) {
        return requireHandleUnchecked(handle).process.pid();
    }

    public static void destroy(final Object handle) throws IOException {
        final Process process = requireHandle(handle, KIND_TERMINATION_FAILURE, "terminate").process;
        try {
            process.destroy();
        } catch (final RuntimeException failure) {
            throw new ProcessException(KIND_TERMINATION_FAILURE, messageOf(failure), failure);
        }
    }

    public static void destroyForcibly(final Object handle) throws IOException {
        final Process process = requireHandle(handle, KIND_TERMINATION_FAILURE, "terminate").process;
        try {
            process.destroyForcibly();
        } catch (final RuntimeException failure) {
            throw new ProcessException(KIND_TERMINATION_FAILURE, messageOf(failure), failure);
        }
    }

    /// Closes owned pipe streams, terminates a live child, and waits a bounded time to reap it.
    public static IOException dispose(final Object handle) {
        if (!(handle instanceof Handle target)) return null;
        synchronized (target) {
            if (target.disposed) return null;
            target.disposed = true;
        }
        IOException failure = null;
        failure = closeRecording(target.process.getOutputStream(), failure);
        failure = closeRecording(target.process.getInputStream(), failure);
        failure = closeRecording(target.process.getErrorStream(), failure);
        if (target.process.isAlive()) {
            target.process.destroy();
            try {
                if (!target.process.waitFor(DISPOSE_GRACE_MILLIS, TimeUnit.MILLISECONDS)) {
                    target.process.destroyForcibly();
                    target.process.waitFor(DISPOSE_GRACE_MILLIS, TimeUnit.MILLISECONDS);
                }
            } catch (final InterruptedException failureToWait) {
                Thread.currentThread().interrupt();
            }
        }
        return failure;
    }

    private static ProcessBuilder createBuilder(final String program,
                                                final Object[] arguments,
                                                final String workingDirectory,
                                                final boolean inheritEnvironment,
                                                final Object[] environmentPairs,
                                                final Object[] removedEnvironmentKeys)
            throws ProcessException {
        try {
            if (program == null || program.isEmpty()) {
                throw new ProcessException(KIND_SPAWN_FAILURE,
                        "The command program must not be empty.", null);
            }
            final var command = new ArrayList<String>();
            command.add(program);
            if (arguments != null) {
                for (final Object argument : arguments) {
                    if (argument == null) {
                        throw new ProcessException(KIND_SPAWN_FAILURE,
                                "A command argument is null.", null);
                    }
                    command.add((String) argument);
                }
            }
            final ProcessBuilder builder = new ProcessBuilder(command);
            if (workingDirectory != null && !workingDirectory.isEmpty()) {
                final Path directory = Path.of(workingDirectory);
                if (!Files.isDirectory(directory)) {
                    throw new ProcessException(KIND_SPAWN_FAILURE,
                            "Working directory does not exist or is not a directory: "
                                    + workingDirectory, null);
                }
                builder.directory(directory.toFile());
            }
            final var environment = builder.environment();
            if (!inheritEnvironment) environment.clear();
            if (removedEnvironmentKeys != null) {
                for (final Object key : removedEnvironmentKeys) {
                    if (key != null) environment.remove((String) key);
                }
            }
            if (environmentPairs != null) {
                if (environmentPairs.length % 2 != 0) {
                    throw new ProcessException(KIND_SPAWN_FAILURE,
                            "Environment entries must be key-value pairs.", null);
                }
                for (int index = 0; index < environmentPairs.length; index += 2) {
                    final Object key = environmentPairs[index];
                    final Object value = environmentPairs[index + 1];
                    if (key == null || value == null) {
                        throw new ProcessException(KIND_SPAWN_FAILURE,
                                "An environment entry is null.", null);
                    }
                    environment.put((String) key, (String) value);
                }
            }
            return builder;
        } catch (final ProcessException failure) {
            throw failure;
        } catch (final RuntimeException failure) {
            throw new ProcessException(KIND_SPAWN_FAILURE, messageOf(failure), failure);
        }
    }

    private static Process launch(final ProcessBuilder builder) throws ProcessException {
        try {
            return builder.start();
        } catch (final IOException failure) {
            throw new ProcessException(classifyStartFailure(failure), messageOf(failure), failure);
        }
    }

    private static int classifyStartFailure(final IOException failure) {
        final String message = messageOf(failure).toLowerCase(Locale.ROOT);
        final int classified = classifyMessage(message);
        if (classified != KIND_OTHER) return classified;
        if (message.contains("cannot run program")) return KIND_PROGRAM_NOT_FOUND;
        return KIND_SPAWN_FAILURE;
    }

    private static int classifyMessage(final String message) {
        final String text = message == null ? "" : message.toLowerCase(Locale.ROOT);
        if (text.contains("permission denied") || text.contains("access is denied")
                || text.contains("error=5") || text.contains("cannot execute")) {
            return KIND_PERMISSION_DENIED;
        }
        if (text.contains("no such file") || text.contains("cannot find the file")
                || text.contains("error=2") || text.contains("program not found")) {
            return KIND_PROGRAM_NOT_FOUND;
        }
        if (text.contains("process")) return KIND_OTHER;
        return KIND_OTHER;
    }

    private static int waitForExit(final Process process) throws ProcessException {
        try {
            return process.waitFor();
        } catch (final InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new ProcessException(KIND_WAIT_FAILURE,
                    "Interrupted while waiting for the process.", failure);
        }
    }

    private static Thread readAsync(final InputStream input,
                                    final ByteArrayOutputStream output,
                                    final AtomicReference<IOException> failure) {
        return Thread.ofVirtual().name("zeron-process-output").start(() -> {
            try (final InputStream source = input) {
                final byte[] buffer = new byte[8192];
                int count;
                while ((count = source.read(buffer)) >= 0) {
                    output.write(buffer, 0, count);
                }
            } catch (final IOException exception) {
                failure.set(exception);
            }
        });
    }

    private static void join(final Thread thread) throws ProcessException {
        try {
            thread.join();
        } catch (final InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new ProcessException(KIND_WAIT_FAILURE,
                    "Interrupted while waiting for the process.", failure);
        }
    }

    private static Handle requireHandle(final Object handle,
                                        final int kind,
                                        final String operation) throws ProcessException {
        if (handle instanceof Handle target) return target;
        throw new ProcessException(kind,
                "The process handle is not valid for " + operation + ".", null);
    }

    private static Handle requireHandleUnchecked(final Object handle) {
        if (handle instanceof Handle target) return target;
        throw new IllegalArgumentException("The process handle is not valid.");
    }

    private static IOException closeRecording(final AutoCloseable resource,
                                              final IOException failure) {
        try {
            resource.close();
        } catch (final Exception closeFailure) {
            if (failure == null && closeFailure instanceof IOException ioFailure) return ioFailure;
        }
        return failure;
    }

    private static void closeQuietly(final AutoCloseable resource) {
        try {
            resource.close();
        } catch (final Exception ignored) {
            // Disposal is best effort.
        }
    }

    private static String messageOf(final Throwable failure) {
        if (failure == null) return "Process operation failed.";
        final String message = failure.getMessage();
        return message == null || message.isEmpty() ? Objects.toString(failure, "Process operation failed.") : message;
    }

    private static final class Handle {
        private final Process process;
        private boolean disposed;

        private Handle(final Process process) {
            this.process = process;
        }
    }

    private static final class ProcessException extends IOException {
        private final int kind;

        private ProcessException(final int kind, final String message, final Throwable cause) {
            super(message, cause);
            this.kind = kind;
        }
    }
}
