package com.maruseron.zeron;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public final class ReplAgentProtocolTest {
    @Test
    public void roundTripsFrames() throws Exception {
        final var bytes = new ByteArrayOutputStream();
        try (final var out = new DataOutputStream(bytes)) {
            ReplAgentProtocol.writeFrame(out, ReplAgentProtocol.EVAL, payload -> {
                payload.writeLong(7);
                payload.writeUTF("ZeronRepl1");
            });
        }
        try (final var in = new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            final var frame = ReplAgentProtocol.readFrame(in);
            assertEquals(ReplAgentProtocol.EVAL, frame.type());
            final var payload = frame.payloadStream();
            assertEquals(7, payload.readLong());
            assertEquals("ZeronRepl1", payload.readUTF());
        }
    }

    @Test
    public void rejectsVersionMismatchAndMalformedHandshake() throws Exception {
        final var wrongVersion = handshake(ReplAgentProtocol.MAGIC, ReplAgentProtocol.VERSION + 1);
        try {
            ReplAgentClient.validateHandshake(wrongVersion);
            fail("expected an incompatible protocol diagnostic");
        } catch (final java.io.IOException exception) {
            assertTrue(exception.getMessage(), exception.getMessage().contains("incompatible"));
        }

        final var wrongType = handshake(ReplAgentProtocol.MAGIC, ReplAgentProtocol.VERSION,
                ReplAgentProtocol.RESULT);
        try {
            ReplAgentClient.validateHandshake(wrongType);
            fail("expected an invalid handshake diagnostic");
        } catch (final java.io.IOException exception) {
            assertTrue(exception.getMessage(), exception.getMessage().contains("handshake"));
        }
    }

    private static ReplAgentProtocol.Frame handshake(final int magic, final int version)
            throws Exception {
        return handshake(magic, version, ReplAgentProtocol.HELLO);
    }

    private static ReplAgentProtocol.Frame handshake(final int magic, final int version,
                                                     final int type) throws Exception {
        final var bytes = new ByteArrayOutputStream();
        try (final var out = new DataOutputStream(bytes)) {
            ReplAgentProtocol.writeFrame(out, type, payload -> {
                payload.writeInt(magic);
                payload.writeInt(version);
                payload.writeUTF("test-agent");
            });
        }
        try (final var in = new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            return ReplAgentProtocol.readFrame(in);
        }
    }
}
