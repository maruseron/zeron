package com.maruseron.zeron;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/// Agent-side bounded rendering. It never calls user `toString`, getters, or `Display` implicitly;
/// scalars and collection structure are rendered directly, and every other object is opaque.
final class ReplValueRenderer {
    private static final int MAX_DEPTH = 8;
    private static final int MAX_NODES = 128;
    private static final int MAX_ENTRIES = 20;
    private static final int MAX_STRING = 160;

    private final IdentityHashMap<Object, Integer> seen = new IdentityHashMap<>();
    private int nodes;
    private int nextIdentity = 1;

    ReplValueTree render(final Object value) {
        try {
            return visit(value, 0);
        } catch (final RuntimeException exception) {
            return ReplValueTree.leaf("failure", "rendering failed: " + exception.getClass().getSimpleName());
        }
    }

    private ReplValueTree visit(final Object value, final int depth) {
        if (nodes >= MAX_NODES) return ReplValueTree.leaf("truncation", "… (node limit)");
        nodes++;
        if (value == null) return ReplValueTree.leaf("null", "null");
        if (value instanceof String text) {
            return ReplValueTree.scalar('"' + truncate(text) + '"');
        }
        if (value instanceof Character character) {
            return ReplValueTree.scalar("'" + truncate(String.valueOf(character)) + "'");
        }
        if (value instanceof Number || value instanceof Boolean) {
            return ReplValueTree.scalar(String.valueOf(value));
        }
        if (value instanceof Enum<?> enumeration) {
            return ReplValueTree.scalar(enumeration.name());
        }
        if (depth >= MAX_DEPTH) {
            return ReplValueTree.leaf("truncation", "… (depth limit)");
        }
        final var identity = seen.get(value);
        if (identity != null) {
            return ReplValueTree.leaf("reference", "#" + identity);
        }
        seen.put(value, nextIdentity++);

        if (value.getClass().isArray()) {
            return array(value, depth);
        }
        if (value instanceof Map<?, ?> map) {
            return map(map, depth);
        }
        if (value instanceof Collection<?> collection) {
            return collection(collection, depth);
        }
        if (implementsDisplay(value.getClass())) {
            return display(value);
        }
        return ReplValueTree.leaf("opaque", value.getClass().getName());
    }

    private static boolean implementsDisplay(final Class<?> type) {
        for (final var implemented : type.getInterfaces()) {
            if (implemented.getName().equals("zeron.lang.Display")
                    || implementsDisplay(implemented)) return true;
        }
        final var parent = type.getSuperclass();
        return parent != null && implementsDisplay(parent);
    }

    private static ReplValueTree display(final Object value) {
        final var task = new FutureTask<>(() -> String.valueOf(value));
        Thread.ofVirtual().start(task);
        try {
            return ReplValueTree.scalar('"' + truncate(task.get(250, TimeUnit.MILLISECONDS)) + '"');
        } catch (final TimeoutException _) {
            task.cancel(true);
            return ReplValueTree.leaf("failure", "display timed out");
        } catch (final Exception exception) {
            return ReplValueTree.leaf("failure", "display failed: "
                    + exception.getClass().getSimpleName());
        }
    }

    private ReplValueTree array(final Object value, final int depth) {
        final var length = Array.getLength(value);
        final var children = new ArrayList<ReplValueTree>();
        final var limit = Math.min(length, MAX_ENTRIES);
        for (var index = 0; index < limit; index++) {
            children.add(visit(Array.get(value, index), depth + 1));
        }
        if (length > limit) children.add(ReplValueTree.leaf("truncation",
                "… " + (length - limit) + " more"));
        final var component = value.getClass().getComponentType().getSimpleName();
        return new ReplValueTree("collection", component + "[" + length + "]", children);
    }

    private ReplValueTree collection(final Collection<?> collection, final int depth) {
        final var children = new ArrayList<ReplValueTree>();
        var index = 0;
        var truncated = false;
        for (final var element : collection) {
            if (index++ >= MAX_ENTRIES) {
                truncated = true;
                break;
            }
            children.add(visit(element, depth + 1));
        }
        if (truncated) children.add(ReplValueTree.leaf("truncation", "… more entries"));
        return new ReplValueTree("collection", collection.getClass().getName() +
                " (" + collection.size() + ")", children);
    }

    private ReplValueTree map(final Map<?, ?> map, final int depth) {
        final var children = new ArrayList<ReplValueTree>();
        var index = 0;
        var truncated = false;
        for (final var entry : map.entrySet()) {
            if (index++ >= MAX_ENTRIES) {
                truncated = true;
                break;
            }
            children.add(new ReplValueTree("entry", "entry",
                    java.util.List.of(visit(entry.getKey(), depth + 1),
                            visit(entry.getValue(), depth + 1))));
        }
        if (truncated) children.add(ReplValueTree.leaf("truncation", "… more entries"));
        return new ReplValueTree("collection", map.getClass().getName() +
                " (" + map.size() + ")", children);
    }

    private static String truncate(final String text) {
        if (text.length() <= MAX_STRING) return text;
        return text.substring(0, MAX_STRING) + "…";
    }
}
