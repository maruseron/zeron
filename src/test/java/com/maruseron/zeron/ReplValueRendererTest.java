package com.maruseron.zeron;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class ReplValueRendererTest {
    @Test
    public void boundsCollectionsAndStrings() {
        final var values = new ArrayList<Integer>();
        for (var index = 0; index < 30; index++) values.add(index);
        final var collection = new ReplValueRenderer().render(values).render();
        assertTrue(collection, collection.contains("more entries"));
        assertTrue(collection, collection.contains("30"));

        final var string = new ReplValueRenderer().render("x".repeat(300)).render();
        assertTrue(string, string.contains("…"));
        assertTrue(string, string.length() < 200);
    }

    @Test
    public void detectsCyclesWithoutRecursing() {
        final var values = new Object[2];
        values[0] = 1;
        values[1] = values;
        final var rendered = new ReplValueRenderer().render(values).render();
        assertTrue(rendered, rendered.contains("#1"));
        assertTrue(rendered, rendered.contains("Object[2]"));
    }

    @Test
    public void neverCallsUserToString() {
        final var rendered = new ReplValueRenderer().render(new ThrowingToString()).render();
        assertFalse(rendered, rendered.contains("boom"));
        assertTrue(rendered, rendered.contains("ThrowingToString"));
    }

    private static final class ThrowingToString {
        @Override
        public String toString() {
            throw new AssertionError("renderer called toString");
        }
    }
}
