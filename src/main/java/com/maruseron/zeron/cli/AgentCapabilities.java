package com.maruseron.zeron.cli;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/// Loads the bundled capability registry that maps an agent intent to a Zeron facility and the
/// guide chapter that teaches it. The registry is a resource so it ships with the toolchain and can
/// feed generated project guidance, `zeron help --json`, and the MCP adapter without a separate
/// hand-maintained copy.
final class AgentCapabilities {
    static final String RESOURCE = "agent/capabilities.txt";
    static final String GUIDE_ROOT = "guide/";

    private static final List<String> KEYS = List.of("id", "intent", "insteadOf", "capability", "summary", "guide");

    record Capability(String id, String intent, String insteadOf, String capability, String summary, String guide) {
        /// The classpath resource that holds the guide chapter for this capability.
        String guideResource() {
            return GUIDE_ROOT + guide;
        }
    }

    private AgentCapabilities() {}

    static List<Capability> load() {
        try (final var input = AgentCapabilities.class.getClassLoader().getResourceAsStream(RESOURCE)) {
            if (input == null) throw new IllegalStateException("Missing resource " + RESOURCE);
            return parse(new String(input.readAllBytes(), StandardCharsets.UTF_8));
        } catch (final IOException exception) {
            throw new IllegalStateException("Unable to read " + RESOURCE, exception);
        }
    }

    /// Parses the block-per-entry format described at the top of the resource. Entries are
    /// separated by blank lines, and each non-comment line inside an entry is `key: value`.
    static List<Capability> parse(final String text) {
        final var entries = new ArrayList<Capability>();
        final var fields = new LinkedHashMap<String, String>();
        var lineNumber = 0;
        for (final var raw : text.split("\\R", -1)) {
            lineNumber++;
            final var line = raw.trim();
            if (line.isEmpty()) {
                if (!fields.isEmpty()) {
                    entries.add(toCapability(fields, lineNumber));
                    fields.clear();
                }
                continue;
            }
            if (line.startsWith("#")) continue;
            final var colon = line.indexOf(':');
            if (colon <= 0) {
                throw new IllegalArgumentException("Malformed line " + lineNumber + " in " + RESOURCE + ": " + line);
            }
            final var key = line.substring(0, colon).trim();
            final var value = line.substring(colon + 1).trim();
            if (fields.put(key, value) != null) {
                throw new IllegalArgumentException(
                        "Duplicate key '" + key + "' on line " + lineNumber + " in " + RESOURCE);
            }
        }
        if (!fields.isEmpty()) entries.add(toCapability(fields, lineNumber));

        final var ids = new HashSet<String>();
        for (final var entry : entries) {
            if (!ids.add(entry.id())) {
                throw new IllegalArgumentException("Duplicate capability id '" + entry.id() + "' in " + RESOURCE);
            }
        }
        return List.copyOf(entries);
    }

    private static Capability toCapability(final Map<String, String> fields, final int lineNumber) {
        for (final var key : fields.keySet()) {
            if (!KEYS.contains(key)) {
                throw new IllegalArgumentException(
                        "Unknown key '" + key + "' near line " + lineNumber + " in " + RESOURCE);
            }
        }
        for (final var key : KEYS) {
            if (fields.getOrDefault(key, "").isEmpty()) {
                throw new IllegalArgumentException(
                        "Missing key '" + key + "' near line " + lineNumber + " in " + RESOURCE);
            }
        }
        return new Capability(
                fields.get("id"),
                fields.get("intent"),
                fields.get("insteadOf"),
                fields.get("capability"),
                fields.get("summary"),
                fields.get("guide"));
    }
}
