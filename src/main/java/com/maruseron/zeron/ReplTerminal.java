package com.maruseron.zeron;

import com.maruseron.zeron.diagnostic.TerminalColorSupport;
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

final class JLineReplTerminal implements ReplTerminal {
    private final Terminal terminal;
    private final LineReader reader;
    private volatile Runnable interruptHandler;

    JLineReplTerminal() throws IOException {
        terminal = TerminalBuilder.builder().system(true).build();
        reader = LineReaderBuilder.builder().terminal(terminal).build();
        terminal.handle(Terminal.Signal.INT, signal -> {
            final var handler = interruptHandler;
            if (handler != null) handler.run();
        });
    }

    @Override
    public void onInterrupt(final Runnable handler) {
        interruptHandler = handler;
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
