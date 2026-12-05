package com.maruseron.zeron;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;

/// Length-prefixed typed frames for the REPL execution-agent pipe.
final class ReplAgentProtocol {
    static final int MAGIC = 0x5A524F4E;
    static final int VERSION = 1;
    static final int MAX_FRAME_BYTES = 1 << 20;

    static final int HELLO = 1;
    static final int EVAL = 2;
    static final int NEW_GENERATION = 3;
    static final int RESET = 4;
    static final int INTERRUPT = 5;
    static final int SHUTDOWN = 6;

    static final int RESULT = 20;
    static final int OUT = 21;
    static final int ERR = 22;
    static final int ACK = 23;
    static final int FAILURE = 24;

    private ReplAgentProtocol() {}

    record Frame(int type, byte[] payload) {
        DataInputStream payloadStream() {
            return new DataInputStream(new ByteArrayInputStream(payload));
        }
    }

    static void writeFrame(final DataOutputStream out, final int type,
                           final PayloadWriter writer) throws IOException {
        final var payload = new java.io.ByteArrayOutputStream();
        try (final var payloadOut = new DataOutputStream(payload)) {
            writer.write(payloadOut);
        }
        final var bytes = payload.toByteArray();
        if (bytes.length > MAX_FRAME_BYTES) {
            throw new IOException("REPL protocol frame exceeds its byte limit.");
        }
        synchronized (out) {
            out.writeInt(bytes.length);
            out.writeByte(type);
            out.write(bytes);
            out.flush();
        }
    }

    static void writeFrame(final DataOutputStream out, final int type) throws IOException {
        writeFrame(out, type, ignored -> {});
    }

    static Frame readFrame(final DataInputStream in) throws IOException {
        final int length;
        try {
            length = in.readInt();
        } catch (final EOFException _) {
            throw new EOFException("The execution agent closed its protocol pipe.");
        }
        if (length < 0 || length > MAX_FRAME_BYTES) {
            throw new IOException("The execution agent sent an invalid frame length.");
        }
        final var type = in.readUnsignedByte();
        final var payload = in.readNBytes(length);
        if (payload.length != length) {
            throw new EOFException("The execution agent closed a partial protocol frame.");
        }
        return new Frame(type, payload);
    }

    @FunctionalInterface
    interface PayloadWriter {
        void write(DataOutputStream out) throws IOException;
    }
}
