package com.maruseron.zeron.repl;

import com.maruseron.zeron.domain.GenericDescriptor;
import com.maruseron.zeron.domain.IntDescriptor;
import com.maruseron.zeron.domain.NominalDescriptor;

import org.jline.reader.ParsedLine;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class ReplCompletionTest {
    @Test
    public void completesCommandsNamesAndScratchReferences() {
        final var session = new ReplSession();
        final var value = session.stageValue("let foo = 1", "foo", IntDescriptor.INT, false);
        session.commitValue(value, null);

        final var repl = new Repl(new NoOpHost());
        assertTrue(repl.completions(":re", session).contains(":reset"));
        assertTrue(repl.completions("fo", session).contains("foo"));
        assertTrue(repl.completions("fn", session).contains("fn"));
    }

    @Test
    public void completesCompilationGroupsForDrop() {
        final var session = new ReplSession();
        session.stageDeclaration("fn first(): Int = second()", List.of("first"));
        session.stageDeclaration("fn second(): Int = first()", List.of("second"));
        session.commitPending(null);

        assertTrue(new Repl(new NoOpHost()).completions(":drop g", session).contains("g1"));
    }

    @Test
    public void completesMembersFromTheReceiversStaticType() {
        final var session = new ReplSession();
        final var declaration = session.stageDeclaration("type Box = (value: Int, other: Int)", List.of("Box"));
        session.commitPending(null);
        final var box = session.stageValue("let box = Box.new()", "box", new NominalDescriptor("Box"), false);
        session.commitValue(box, null);

        final var candidates = new Repl(new NoOpHost()).completions("box.va", session);
        assertTrue(candidates.toString(), candidates.contains("value"));
    }

    @Test
    public void completesInheritedContractMethodsOnSessionValues() {
        final var session = new ReplSession();
        final var importSnippet = session.stageImport("import zeron.collections.ArrayList;", "ArrayList");
        session.commitImport(importSnippet);
        final var value = session.stageValue(
                "let l = ArrayList.of(1, 2, 3)",
                "l",
                new GenericDescriptor(new NominalDescriptor("zeron.collections.ArrayList"), List.of(IntDescriptor.INT)),
                false);
        session.commitValue(value, null);

        final var candidates = new Repl(new NoOpHost()).completions("l.forEac", session);
        assertTrue(candidates.toString(), candidates.contains("forEach"));
        final var inserted =
                JLineReplTerminal.completionCandidate(parsedLine("l.forEac", "l.forEac".length()), "forEach");
        assertEquals("l.forEach", inserted.value());
        assertEquals("forEach", inserted.displ());
    }

    @Test
    public void memberCompletionWithoutPrefixKeepsTheReceiver() {
        final var inserted = JLineReplTerminal.completionCandidate(parsedLine("l.", 2), "last");
        assertEquals("l.last", inserted.value());
        assertEquals("last", inserted.displ());
    }

    @Test
    public void completesMembersForCallExpressionsBeforeTheDot() {
        final var session = new ReplSession();
        final var importSnippet = session.stageImport("import zeron.collections.ArrayList;", "ArrayList");
        session.commitImport(importSnippet);

        final var candidates = new Repl(new NoOpHost()).completions("ArrayList.of(1, 2, 3).", session);
        assertTrue(candidates.toString(), candidates.contains("size"));
        assertTrue(candidates.toString(), candidates.contains("forEach"));
    }

    private static ParsedLine parsedLine(final String word, final int wordCursor) {
        return new ParsedLine() {
            @Override
            public String word() {
                return word;
            }

            @Override
            public int wordCursor() {
                return wordCursor;
            }

            @Override
            public int wordIndex() {
                return 0;
            }

            @Override
            public List<String> words() {
                return List.of(word);
            }

            @Override
            public String line() {
                return word;
            }

            @Override
            public int cursor() {
                return wordCursor;
            }
        };
    }

    private static final class NoOpHost implements ReplHost {
        @Override
        public void beginReplSubmission() {}

        @Override
        public void setSuppressStageWarnings(final boolean suppress) {}

        @Override
        public void rememberSource(final String sourcePath, final String source) {}

        @Override
        public void reportParseDiagnostics(final List<com.maruseron.zeron.diagnostic.Diagnostic> diagnostics) {}

        @Override
        public void reportResolutionDiagnostic(final com.maruseron.zeron.diagnostic.Diagnostic diagnostic) {}

        @Override
        public boolean hadError() {
            return false;
        }

        @Override
        public String sourceLine(final String sourcePath, final int lineNumber) {
            return null;
        }

        @Override
        public void debug(final String message) {}
    }
}
