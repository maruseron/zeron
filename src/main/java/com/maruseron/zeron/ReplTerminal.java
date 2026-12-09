package com.maruseron.zeron;

import com.maruseron.zeron.diagnostic.TerminalColorSupport;
import org.jline.reader.Candidate;
import org.jline.reader.EndOfFileException;
import org.jline.reader.LineReader;
import org.jline.reader.LineReaderBuilder;
import org.jline.reader.UserInterruptException;
import org.jline.terminal.Terminal;
import org.jline.terminal.TerminalBuilder;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;

/// The REPL's input and output boundary. Keeping this small keeps the session logic testable and
/// leaves non-interactive input on the plain reader.
interface ReplTerminal extends AutoCloseable {
    String readLine(String prompt) throws IOException;

    void out(String text);

    void err(String text);

    boolean color();

    /// Registers the handler for an interactive Ctrl-C while a submission is executing.
    default void onInterrupt(final Runnable handler) {}

    /// Supplies completion candidates for the text before the cursor.
    default void setCompletionProvider(final java.util.function.Function<String,
            java.util.List<String>> provider) {}

    @Override
    void close();

    static ReplTerminal open() {
        if (System.console() != null) {
            try {
                return new JLineReplTerminal();
            } catch (final IOException | LinkageError _) {
                // Fall through to the plain reader when the system terminal cannot be built.
            }
        }
        return new PlainReplTerminal();
    }
}

final class PlainReplTerminal implements ReplTerminal {
    private final BufferedReader reader = new BufferedReader(new InputStreamReader(System.in));
    private final boolean interactive = System.console() != null
            || Boolean.getBoolean("zeron.repl.prompt");

    @Override
    public String readLine(final String prompt) throws IOException {
        if (interactive) {
            System.out.print(prompt);
            System.out.flush();
        }
        return reader.readLine();
    }

    @Override
    public void out(final String text) {
        System.out.println(text);
    }

    @Override
    public void err(final String text) {
        System.err.println(text);
    }

    @Override
    public boolean color() {
        return TerminalColorSupport.isEnabled();
    }

    @Override
    public void close() {
        try {
            reader.close();
        } catch (final IOException _) {
            // The process is exiting; a close failure has no further consequence.
        }
    }
}

/// Replays transcript input for `zeron repl --script`. Prompts, color, and completion are off;
/// expected-output lines are removed before the terminal is constructed.
final class ScriptReplTerminal implements ReplTerminal {
    private final java.util.List<String> lines;
    private int index;

    ScriptReplTerminal(final java.util.List<String> lines) {
        this.lines = java.util.List.copyOf(lines);
    }

    @Override
    public String readLine(final String prompt) {
        return index < lines.size() ? lines.get(index++) : null;
    }

    @Override
    public void out(final String text) {
        System.out.println(text);
    }

    @Override
    public void err(final String text) {
        System.err.println(text);
    }

    @Override
    public boolean color() {
        return false;
    }

    @Override
    public void close() {}
}

final class JLineReplTerminal implements ReplTerminal {
    private final Terminal terminal;
    private final LineReader reader;
    private volatile Runnable interruptHandler;
    private volatile java.util.function.Function<String, java.util.List<String>> completionProvider;

    JLineReplTerminal() throws IOException {
        terminal = TerminalBuilder.builder().system(true).build();
        reader = LineReaderBuilder.builder()
                .terminal(terminal)
                .completer((lineReader, parsedLine, candidates) -> {
                    final var provider = completionProvider;
                    if (provider == null) return;
                    final var cursor = Math.min(parsedLine.cursor(), parsedLine.line().length());
                    for (final var candidate : provider.apply(parsedLine.line().substring(0, cursor))) {
                        candidates.add(completionCandidate(parsedLine, candidate));
                    }
                })
                .build();
        terminal.handle(Terminal.Signal.INT, signal -> {
            final var handler = interruptHandler;
            if (handler != null) handler.run();
        });
    }

    static Candidate completionCandidate(final org.jline.reader.ParsedLine parsedLine,
                                         final String completion) {
        final var word = parsedLine.word();
        final var wordCursor = Math.min(parsedLine.wordCursor(), word.length());
        final var memberStart = word.substring(0, wordCursor).lastIndexOf('.');
        if (memberStart < 0) return new Candidate(completion);
        final var replacement = word.substring(0, memberStart + 1) + completion;
        return new Candidate(replacement, completion, null, null, null, null, true);
    }

    @Override
    public void onInterrupt(final Runnable handler) {
        interruptHandler = handler;
    }

    @Override
    public void setCompletionProvider(final java.util.function.Function<String,
            java.util.List<String>> provider) {
        completionProvider = provider;
    }

    @Override
    public String readLine(final String prompt) {
        try {
            return reader.readLine(prompt);
        } catch (final UserInterruptException _) {
            return "";
        } catch (final EndOfFileException _) {
            return null;
        }
    }

    @Override
    public void out(final String text) {
        terminal.writer().println(text);
        terminal.flush();
    }

    @Override
    public void err(final String text) {
        System.err.println(text);
    }

    @Override
    public boolean color() {
        return terminal.getType() != Terminal.TYPE_DUMB
                && System.getenv("NO_COLOR") == null;
    }

    @Override
    public void close() {
        try {
            terminal.close();
        } catch (final IOException _) {
            // The process is exiting; a close failure has no further consequence.
        }
    }
}
