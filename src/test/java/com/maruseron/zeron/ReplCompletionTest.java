package com.maruseron.zeron;

import com.maruseron.zeron.domain.IntDescriptor;
import com.maruseron.zeron.domain.NominalDescriptor;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertTrue;

public final class ReplCompletionTest {
    @Test
    public void completesCommandsNamesAndScratchReferences() {
        final var session = new ReplSession();
        final var value = session.stageValue("let foo = 1", "foo", IntDescriptor.INT, false);
        session.commitValue(value, null);

        assertTrue(Repl.completions(":re", session).contains(":reset"));
        assertTrue(Repl.completions("fo", session).contains("foo"));
        assertTrue(Repl.completions("fn", session).contains("fn"));
    }

    @Test
    public void completesCompilationGroupsForDrop() {
        final var session = new ReplSession();
        session.stageDeclaration("fn first(): Int = second()", List.of("first"));
        session.stageDeclaration("fn second(): Int = first()", List.of("second"));
        session.commitPending(null);

        assertTrue(Repl.completions(":drop g", session).contains("g1"));
    }

    @Test
    public void completesMembersFromTheReceiversStaticType() {
        final var session = new ReplSession();
        final var declaration = session.stageDeclaration(
                "type Box = (value: Int, other: Int)", List.of("Box"));
        session.commitPending(null);
        final var box = session.stageValue("let box = Box.new()", "box",
                new NominalDescriptor("Box"), false);
        session.commitValue(box, null);

        final var candidates = Repl.completions("box.va", session);
        assertTrue(candidates.toString(), candidates.contains("value"));
    }
}
