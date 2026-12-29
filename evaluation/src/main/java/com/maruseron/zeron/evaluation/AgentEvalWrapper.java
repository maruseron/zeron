package com.maruseron.zeron.evaluation;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Toolchain observation wrapper used by the ZEP-0240 evaluation harness.
 *
 * <p>Arguments: {@code <log-file> <toolchain-path> <command-name> [toolchain arguments...]}.
 * The wrapper launches the real toolchain, waits for it, and appends one JSON line with the
 * observed command identity, arguments, exit status, and duration.</p>
 */
public final class AgentEvalWrapper {
    private AgentEvalWrapper() {}

    public static void main(final String[] args) {
        if (args.length < 3) {
            System.err.println("agent-eval wrapper: expected <log> <toolchain> <command> [args...]");
            System.exit(2);
        }
        final var logPath = Path.of(args[0]);
        final var toolchain = Path.of(args[1]);
        final var commandName = args[2];
        final var arguments = Arrays.asList(args).subList(3, args.length);
        final long started = System.nanoTime();
        int exitCode;
        try {
            final var builder = launchBuilder(toolchain, arguments);
            builder.inheritIO();
            final var process = builder.start();
            exitCode = process.waitFor();
        } catch (final IOException exception) {
            System.err.println("agent-eval wrapper: failed to launch toolchain: "
                    + exception.getMessage());
            exitCode = 127;
        } catch (final InterruptedException exception) {
            Thread.currentThread().interrupt();
            exitCode = 130;
        }
        final long durationMillis = Math.max(0L, (System.nanoTime() - started) / 1_000_000L);
        try {
            appendLine(logPath, entry(commandName, arguments, exitCode, durationMillis));
        } catch (final IOException exception) {
            System.err.println("agent-eval wrapper: failed to write observation log: "
                    + exception.getMessage());
            if (exitCode == 0) exitCode = 1;
        }
        System.exit(exitCode);
    }

    private static ProcessBuilder launchBuilder(final Path toolchain, final List<String> arguments) {
        final var command = new ArrayList<String>();
        if (isWindows() && isBatchFile(toolchain)) {
            final var comspec = System.getenv("ComSpec");
            command.add(comspec == null || comspec.isBlank() ? "cmd.exe" : comspec);
            command.add("/d");
            command.add("/s");
            command.add("/c");
            command.add("\"" + windowsCommandLine(toolchain.toString(), arguments) + "\"");
        } else {
            command.add(toolchain.toString());
            command.addAll(arguments);
        }
        return new ProcessBuilder(command);
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    private static boolean isBatchFile(final Path path) {
        final var name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".cmd") || name.endsWith(".bat");
    }

    private static String windowsCommandLine(final String executable, final List<String> arguments) {
        final var line = new StringBuilder();
        line.append('"').append(executable).append('"');
        for (final var argument : arguments) {
            line.append(' ').append(windowsQuote(argument));
        }
        return line.toString();
    }

    private static String windowsQuote(final String argument) {
        if (argument.isEmpty()) return "\"\"";
        if (argument.indexOf(' ') < 0 && argument.indexOf('\t') < 0
                && argument.indexOf('"') < 0 && argument.indexOf('&') < 0
                && argument.indexOf('|') < 0 && argument.indexOf('<') < 0
                && argument.indexOf('>') < 0 && argument.indexOf('^') < 0) {
            return argument;
        }
        return "\"" + argument.replace("\"", "\\\"") + "\"";
    }

    private static String entry(final String commandName, final List<String> arguments,
                                final int exitCode, final long durationMillis) {
        final var json = new StringBuilder();
        json.append("{\"command\":").append(quote(commandName))
                .append(",\"arguments\":[");
        for (var index = 0; index < arguments.size(); index++) {
            if (index > 0) json.append(',');
            json.append(quote(arguments.get(index)));
        }
        json.append("],\"exitCode\":").append(exitCode)
                .append(",\"durationMillis\":").append(durationMillis)
                .append(",\"source\":\"wrapper\"}");
        return json.toString();
    }

    private static void appendLine(final Path logPath, final String line) throws IOException {
        final var parent = logPath.toAbsolutePath().normalize().getParent();
        if (parent != null) Files.createDirectories(parent);
        final var bytes = (line + "\n").getBytes(StandardCharsets.UTF_8);
        try (FileChannel channel = FileChannel.open(logPath, StandardOpenOption.CREATE,
                StandardOpenOption.WRITE, StandardOpenOption.APPEND);
             FileLock ignored = channel.lock()) {
            final var buffer = ByteBuffer.wrap(bytes);
            while (buffer.hasRemaining()) channel.write(buffer);
        }
    }

    static String quote(final String value) {
        final var out = new StringBuilder("\"");
        for (var index = 0; index < value.length(); index++) {
            final char character = value.charAt(index);
            switch (character) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                default -> {
                    if (character < 0x20) {
                        out.append(String.format("\\u%04x", (int) character));
                    } else {
                        out.append(character);
                    }
                }
            }
        }
        return out.append('"').toString();
    }
}
