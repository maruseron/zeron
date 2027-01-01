package com.maruseron.zeron.repl;

import com.maruseron.zeron.repl.ReplAgentProtocol.Frame;

import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static com.maruseron.zeron.repl.ReplAgentProtocol.ACK;
import static com.maruseron.zeron.repl.ReplAgentProtocol.ERR;
import static com.maruseron.zeron.repl.ReplAgentProtocol.EVAL;
import static com.maruseron.zeron.repl.ReplAgentProtocol.FAILURE;
import static com.maruseron.zeron.repl.ReplAgentProtocol.HELLO;
import static com.maruseron.zeron.repl.ReplAgentProtocol.INTERRUPT;
import static com.maruseron.zeron.repl.ReplAgentProtocol.MAGIC;
import static com.maruseron.zeron.repl.ReplAgentProtocol.NEW_GENERATION;
import static com.maruseron.zeron.repl.ReplAgentProtocol.OUT;
import static com.maruseron.zeron.repl.ReplAgentProtocol.RESET;
import static com.maruseron.zeron.repl.ReplAgentProtocol.RESULT;
import static com.maruseron.zeron.repl.ReplAgentProtocol.SHUTDOWN;
import static com.maruseron.zeron.repl.ReplAgentProtocol.VERSION;
import static com.maruseron.zeron.repl.ReplAgentProtocol.readFrame;
import static com.maruseron.zeron.repl.ReplAgentProtocol.writeFrame;

/// The local execution agent. It owns the generated-class loader, live values, and value rendering.
/// The front end never loads generated classes or holds submitted objects.
public final class ReplAgent {
    private record StoredValue(long generation, Object value) {}

    private final Map<String, StoredValue> values = new LinkedHashMap<>();
    private final DataInputStream protocolIn;
    private final DataOutputStream protocolOut;
    private final Path outputDirectory;
    private URLClassLoader loader;
    private long generation;

    private ReplAgent(
            final DataInputStream protocolIn, final DataOutputStream protocolOut, final Path outputDirectory) {
        this.protocolIn = protocolIn;
        this.protocolOut = protocolOut;
        this.outputDirectory = outputDirectory.toAbsolutePath().normalize();
    }

    public static void main(final String[] args) throws Exception {
        final var input = new DataInputStream(new java.io.BufferedInputStream(System.in));
        final var output = new DataOutputStream(new BufferedOutputStream(System.out));
        if (args.length == 0) {
            System.err.println("REPL execution agent requires an output directory.");
            System.exit(2);
        }
        final var agent = new ReplAgent(input, output, Path.of(args[0]));
        agent.start();
    }

    private void start() throws Exception {
        final var identity = UUID.randomUUID().toString();
        writeFrame(protocolOut, HELLO, out -> {
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            out.writeUTF(identity);
        });
        System.setIn(InputStream.nullInputStream());
        System.setOut(new PrintStream(new FrameStream(OUT), true, StandardCharsets.UTF_8));
        System.setErr(new PrintStream(new FrameStream(ERR), true, StandardCharsets.UTF_8));
        loader = newLoader();
        for (; ; ) {
            final var frame = readFrame(protocolIn);
            switch (frame.type()) {
                case EVAL -> evaluate(frame);
                case NEW_GENERATION -> {
                    generation++;
                    replaceLoader();
                    writeFrame(protocolOut, ACK, out -> out.writeLong(generation));
                }
                case RESET -> {
                    generation = 0;
                    replaceLoader();
                    writeFrame(protocolOut, ACK, out -> out.writeLong(generation));
                }
                case INTERRUPT -> {
                    // User code cannot be stopped safely in-process. The front end terminates the
                    // process after the grace period; this frame only acknowledges the request.
                }
                case SHUTDOWN -> {
                    closeLoader();
                    return;
                }
                default -> throw new IOException("Unexpected REPL agent frame: " + frame.type());
            }
        }
    }

    private void evaluate(final Frame frame) throws IOException {
        final var payload = frame.payloadStream();
        final var requestedGeneration = payload.readLong();
        final var className = payload.readUTF();
        final var functionName = payload.readUTF();
        final var parameterCount = payload.readInt();
        if (parameterCount < 0 || parameterCount > 1024) {
            failure("Invalid REPL parameter count.");
            return;
        }
        final var parameterNames = new String[parameterCount];
        for (var index = 0; index < parameterCount; index++) parameterNames[index] = payload.readUTF();
        final var hasDeclaration = payload.readBoolean();
        final var declaredName = hasDeclaration ? payload.readUTF() : null;
        final var aliasCount = payload.readInt();
        if (aliasCount < 0 || aliasCount > 1024) {
            failure("Invalid REPL result alias count.");
            return;
        }
        final var resultAliases = new String[aliasCount];
        for (var index = 0; index < aliasCount; index++) resultAliases[index] = payload.readUTF();

        if (requestedGeneration != generation) {
            failure("The execution agent generation changed; resubmit the snippet.");
            return;
        }
        try {
            final var type = Class.forName(className, true, loader);
            final var method = findMethod(type, functionName, parameterCount);
            if (method == null) {
                failure("The compiled REPL evaluation function was not found.");
                return;
            }
            final var arguments = new Object[parameterCount];
            for (var index = 0; index < parameterCount; index++) {
                final var stored = values.get(parameterNames[index]);
                if (stored == null || stored.generation() != generation) {
                    failure("Session value '" + parameterNames[index] + "' is stale.");
                    return;
                }
                arguments[index] = stored.value();
            }
            method.setAccessible(true);
            final var result = method.invoke(null, arguments);
            if (!(result instanceof Object[] results)) {
                failure("The compiled REPL evaluation function returned an invalid state.");
                return;
            }
            final var required = parameterCount + 1 + (hasDeclaration ? 1 : 0);
            if (results.length != required) {
                failure("The compiled REPL evaluation function returned an invalid state length.");
                return;
            }
            for (var index = 0; index < parameterCount; index++) {
                values.put(parameterNames[index], new StoredValue(generation, results[index + 1]));
            }
            if (hasDeclaration) {
                values.put(declaredName, new StoredValue(generation, results[parameterCount + 1]));
                writeFrame(protocolOut, RESULT, out -> {
                    out.writeLong(generation);
                    out.writeBoolean(false);
                });
            } else {
                for (final var alias : resultAliases) {
                    values.put(alias, new StoredValue(generation, results[0]));
                }
                final var tree = new ReplValueRenderer().render(results[0]);
                writeFrame(protocolOut, RESULT, out -> {
                    out.writeLong(generation);
                    out.writeBoolean(true);
                    tree.write(out);
                });
            }
        } catch (final InvocationTargetException exception) {
            final var cause = exception.getCause();
            failure("REPL evaluation failed: " + (cause == null ? exception.getMessage() : cause.toString()));
        } catch (final ReflectiveOperationException | LinkageError exception) {
            failure("Could not load or invoke the compiled REPL snippet: " + exception);
        }
    }

    private static Method findMethod(final Class<?> type, final String name, final int parameterCount) {
        for (final var method : type.getDeclaredMethods()) {
            if (method.getName().equals(name) && method.getParameterCount() == parameterCount) {
                return method;
            }
        }
        for (final var method : type.getMethods()) {
            if (method.getName().equals(name) && method.getParameterCount() == parameterCount) {
                return method;
            }
        }
        return null;
    }

    private void failure(final String message) throws IOException {
        writeFrame(protocolOut, FAILURE, out -> out.writeUTF(message));
    }

    private URLClassLoader newLoader() {
        try {
            return new URLClassLoader(new URL[] {outputDirectory.toUri().toURL()}, ReplAgent.class.getClassLoader());
        } catch (final IOException exception) {
            throw new IllegalStateException("Could not open the REPL output directory.", exception);
        }
    }

    private void replaceLoader() {
        values.clear();
        closeLoader();
        loader = newLoader();
    }

    private void closeLoader() {
        if (loader == null) return;
        try {
            loader.close();
        } catch (final IOException _) {
            // The old generation is being discarded; a close failure has no further consequence.
        }
        loader = null;
    }

    private final class FrameStream extends OutputStream {
        private final int frameType;

        private FrameStream(final int frameType) {
            this.frameType = frameType;
        }

        @Override
        public void write(final int value) throws IOException {
            write(new byte[] {(byte) value}, 0, 1);
        }

        @Override
        public void write(final byte[] bytes, final int offset, final int length) throws IOException {
            if (length == 0) return;
            final var text = new String(bytes, offset, length, StandardCharsets.UTF_8);
            for (var start = 0; start < text.length(); start += 8_000) {
                final var chunk = text.substring(start, Math.min(start + 8_000, text.length()));
                writeFrame(protocolOut, frameType, out -> out.writeUTF(chunk));
            }
        }
    }
}
