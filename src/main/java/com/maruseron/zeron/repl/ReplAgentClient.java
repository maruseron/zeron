package com.maruseron.zeron.repl;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/// Front-end side of the execution-agent protocol. It never loads generated classes or holds a
/// submitted value; only names, frames, and bounded value trees cross this boundary.
final class ReplAgentClient implements AutoCloseable {
    private static final int STARTUP_TIMEOUT_SECONDS = 10;

    static final class AgentException extends IOException {
        private final boolean interrupted;
        private final boolean lost;

        AgentException(final boolean interrupted, final String message) {
            this(interrupted, false, message);
        }

        AgentException(final boolean interrupted, final boolean lost, final String message) {
            super(message);
            this.interrupted = interrupted;
            this.lost = lost;
        }

        boolean interrupted() {
            return interrupted;
        }

        boolean lost() {
            return lost;
        }
    }

    record Evaluation(ReplValueTree value) {}

    private final Path outputDirectory;
    private final List<Path> runtimeLibraryRoots;
    private final ScheduledExecutorService interruptScheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
        final var thread = new Thread(runnable, "zeron-repl-interrupt");
        thread.setDaemon(true);
        return thread;
    });
    private Process process;
    private DataInputStream protocolIn;
    private DataOutputStream protocolOut;
    private long generation;
    private volatile boolean evaluating;
    private volatile boolean interrupted;
    private ScheduledFuture<?> destroyTask;

    private ReplAgentClient(final Path outputDirectory, final List<Path> runtimeLibraryRoots) {
        this.outputDirectory = outputDirectory.toAbsolutePath().normalize();
        this.runtimeLibraryRoots = runtimeLibraryRoots.stream()
                .map(path -> path.toAbsolutePath().normalize())
                .toList();
    }

    static ReplAgentClient start(final Path outputDirectory) throws IOException {
        return start(outputDirectory, List.of());
    }

    static ReplAgentClient start(final Path outputDirectory, final List<Path> runtimeLibraryRoots) throws IOException {
        final var client = new ReplAgentClient(outputDirectory, runtimeLibraryRoots);
        try {
            client.startProcess();
            return client;
        } catch (final IOException exception) {
            client.close();
            throw exception;
        }
    }

    private void startProcess() throws IOException {
        final var javaExecutable = Path.of(
                System.getProperty("java.home"),
                "bin",
                System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT).contains("win") ? "java.exe" : "java");
        final var classPath = agentClassPath();
        final var command = List.of(
                javaExecutable.toString(), "-cp", classPath, ReplAgent.class.getName(), outputDirectory.toString());
        final var builder = new ProcessBuilder(command);
        builder.redirectError(ProcessBuilder.Redirect.INHERIT);
        process = builder.start();
        protocolIn = new DataInputStream(new BufferedInputStream(process.getInputStream()));
        protocolOut = new DataOutputStream(new BufferedOutputStream(process.getOutputStream()));
        waitForHandshake();
        alive = true;
    }

    private String agentClassPath() throws IOException {
        final var entries = new java.util.LinkedHashSet<String>();
        entries.add(runtimeLocation().toString());
        final var configured = System.getProperty("java.class.path");
        if (configured != null && !configured.isBlank()) {
            entries.addAll(List.of(configured.split(java.util.regex.Pattern.quote(File.pathSeparator))));
        }
        runtimeLibraryRoots.stream().map(Path::toString).forEach(entries::add);
        return String.join(File.pathSeparator, entries);
    }

    private static Path runtimeLocation() throws IOException {
        try {
            return Path.of(ReplAgent.class
                            .getProtectionDomain()
                            .getCodeSource()
                            .getLocation()
                            .toURI())
                    .toAbsolutePath()
                    .normalize();
        } catch (final java.net.URISyntaxException exception) {
            throw new IOException("Could not resolve the Zeron runtime location.", exception);
        }
    }

    private void waitForHandshake() throws IOException {
        final var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(STARTUP_TIMEOUT_SECONDS);
        try {
            while (protocolIn.available() == 0 && process.isAlive() && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
        } catch (final InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while starting the REPL execution agent.", exception);
        }
        if (protocolIn.available() == 0) {
            throw new IOException("The REPL execution agent did not complete its handshake"
                    + (process.isAlive()
                            ? " within " + STARTUP_TIMEOUT_SECONDS + " seconds."
                            : " (exit code " + process.exitValue() + ")."));
        }
        validateHandshake(ReplAgentProtocol.readFrame(protocolIn));
    }

    static String validateHandshake(final ReplAgentProtocol.Frame frame) throws IOException {
        if (frame.type() != ReplAgentProtocol.HELLO) {
            throw new IOException("The REPL execution agent sent an invalid handshake.");
        }
        final var payload = frame.payloadStream();
        final var magic = payload.readInt();
        final var version = payload.readInt();
        final var identity = payload.readUTF();
        if (magic != ReplAgentProtocol.MAGIC || version != ReplAgentProtocol.VERSION || identity.isBlank()) {
            throw new IOException("The REPL execution agent protocol is incompatible.");
        }
        return identity;
    }

    synchronized Evaluation evaluate(
            final String className,
            final String functionName,
            final List<String> parameterNames,
            final String declaredName,
            final List<String> resultAliases,
            final Consumer<String> out,
            final Consumer<String> err)
            throws IOException {
        ensureRunning();
        interrupted = false;
        evaluating = true;
        try {
            ReplAgentProtocol.writeFrame(protocolOut, ReplAgentProtocol.EVAL, payload -> {
                payload.writeLong(generation);
                payload.writeUTF(className);
                payload.writeUTF(functionName);
                payload.writeInt(parameterNames.size());
                for (final var name : parameterNames) payload.writeUTF(name);
                payload.writeBoolean(declaredName != null);
                if (declaredName != null) payload.writeUTF(declaredName);
                payload.writeInt(resultAliases.size());
                for (final var alias : resultAliases) payload.writeUTF(alias);
            });
            for (; ; ) {
                final var frame = readEvaluationFrame();
                switch (frame.type()) {
                    case ReplAgentProtocol.OUT ->
                        out.accept(frame.payloadStream().readUTF());
                    case ReplAgentProtocol.ERR ->
                        err.accept(frame.payloadStream().readUTF());
                    case ReplAgentProtocol.FAILURE ->
                        throw new AgentException(false, frame.payloadStream().readUTF());
                    case ReplAgentProtocol.RESULT -> {
                        final var payload = frame.payloadStream();
                        final var resultGeneration = payload.readLong();
                        if (resultGeneration != generation) {
                            throw new AgentException(false, "The execution agent returned a different generation.");
                        }
                        final var hasValue = payload.readBoolean();
                        final var value = hasValue ? ReplValueTree.read(payload) : null;
                        return new Evaluation(value);
                    }
                    default ->
                        throw new AgentException(false, "The execution agent sent an unexpected evaluation frame.");
                }
            }
        } catch (final EOFException exception) {
            alive = false;
            throw new AgentException(
                    interrupted, true, interrupted ? "Execution was interrupted." : "The execution agent terminated.");
        } catch (final IOException exception) {
            if (exception instanceof AgentException agentException) throw agentException;
            throw new AgentException(interrupted, exception.getMessage());
        } finally {
            evaluating = false;
            if (destroyTask != null) {
                destroyTask.cancel(false);
                destroyTask = null;
            }
        }
    }

    private ReplAgentProtocol.Frame readEvaluationFrame() throws IOException {
        return ReplAgentProtocol.readFrame(protocolIn);
    }

    void newGeneration() throws IOException {
        synchronized (this) {
            ensureRunning();
            ReplAgentProtocol.writeFrame(protocolOut, ReplAgentProtocol.NEW_GENERATION);
            generation = readAck();
        }
    }

    void reset() throws IOException {
        synchronized (this) {
            closeProcess();
            startProcess();
            generation = 0;
            interrupted = false;
        }
    }

    void requestInterrupt() {
        if (!evaluating) return;
        interrupted = true;
        try {
            ReplAgentProtocol.writeFrame(protocolOut, ReplAgentProtocol.INTERRUPT);
        } catch (final IOException _) {
            // The termination below is the recovery path.
        }
        if (destroyTask == null || destroyTask.isDone()) {
            destroyTask = interruptScheduler.schedule(
                    () -> {
                        if (evaluating && process != null) {
                            alive = false;
                            process.destroyForcibly();
                        }
                    },
                    1,
                    TimeUnit.SECONDS);
        }
    }

    private long readAck() throws IOException {
        for (; ; ) {
            final var frame = ReplAgentProtocol.readFrame(protocolIn);
            if (frame.type() == ReplAgentProtocol.ACK)
                return frame.payloadStream().readLong();
            if (frame.type() == ReplAgentProtocol.OUT || frame.type() == ReplAgentProtocol.ERR) {
                continue;
            }
            if (frame.type() == ReplAgentProtocol.FAILURE) {
                throw new AgentException(false, frame.payloadStream().readUTF());
            }
            throw new AgentException(false, "The execution agent sent an unexpected frame.");
        }
    }

    private volatile boolean alive;

    private void ensureRunning() throws IOException {
        if (process == null || !process.isAlive() || !alive) {
            throw new AgentException(false, "The execution agent is unavailable. Run :reset.");
        }
    }

    @Override
    public void close() {
        synchronized (this) {
            closeProcess();
            interruptScheduler.shutdownNow();
        }
    }

    private void closeProcess() {
        if (process == null) return;
        try {
            if (process.isAlive()) {
                ReplAgentProtocol.writeFrame(protocolOut, ReplAgentProtocol.SHUTDOWN);
                if (!process.waitFor(1, TimeUnit.SECONDS)) process.destroyForcibly();
            }
        } catch (final IOException _) {
            process.destroyForcibly();
        } catch (final InterruptedException exception) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
        } finally {
            try {
                protocolIn.close();
            } catch (final IOException _) {
                // The agent is being discarded.
            }
            try {
                protocolOut.close();
            } catch (final IOException _) {
                // The agent is being discarded.
            }
            process = null;
            protocolIn = null;
            protocolOut = null;
            alive = false;
        }
    }
}
