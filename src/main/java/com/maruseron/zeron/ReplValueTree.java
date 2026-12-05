package com.maruseron.zeron;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/// A bounded, serializable value presentation. The agent builds it from live objects and the front
/// end only styles the resulting tree; no object or JVM descriptor crosses the protocol.
record ReplValueTree(String kind, String text, List<ReplValueTree> children) {
    static final int MAX_PROTOCOL_DEPTH = 64;
    static final int MAX_PROTOCOL_NODES = 512;

    ReplValueTree {
        children = List.copyOf(children);
    }

    static ReplValueTree scalar(final String text) {
        return new ReplValueTree("scalar", text, List.of());
    }

    static ReplValueTree leaf(final String kind, final String text) {
        return new ReplValueTree(kind, text, List.of());
    }

    String render() {
        final var output = new StringBuilder();
        render(output, 0);
        return output.toString();
    }

    private void render(final StringBuilder output, final int indent) {
        output.append(" ".repeat(indent)).append(text);
        for (final var child : children) {
            output.append('\n');
            child.render(output, indent + 2);
        }
    }

    void write(final DataOutputStream out) throws IOException {
        out.writeUTF(kind);
        out.writeUTF(text);
        out.writeInt(children.size());
        for (final var child : children) child.write(out);
    }

    static ReplValueTree read(final DataInputStream in) throws IOException {
        return read(in, 0, new int[]{0});
    }

    private static ReplValueTree read(final DataInputStream in, final int depth,
                                      final int[] nodes) throws IOException {
        if (depth > MAX_PROTOCOL_DEPTH || ++nodes[0] > MAX_PROTOCOL_NODES) {
            throw new IOException("REPL value tree exceeds its protocol bounds.");
        }
        final var kind = in.readUTF();
        final var text = in.readUTF();
        final var count = in.readInt();
        if (count < 0 || count > MAX_PROTOCOL_NODES) {
            throw new IOException("REPL value tree has an invalid child count.");
        }
        final var children = new ArrayList<ReplValueTree>(count);
        for (var index = 0; index < count; index++) {
            children.add(read(in, depth + 1, nodes));
        }
        return new ReplValueTree(kind, text, children);
    }
}
