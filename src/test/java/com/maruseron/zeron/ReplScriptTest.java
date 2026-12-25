package com.maruseron.zeron;

import com.maruseron.zeron.CompiledStandardLibraryFixture;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import org.junit.BeforeClass;

public final class ReplScriptTest {

    @BeforeClass
    public static void useCompiledStandardLibraryHome() {
        CompiledStandardLibraryFixture.homeDirectory();
    }
    @Test
    public void executesATranscriptAndMatchesItsExpectedOutput() throws Exception {
        final var transcript = fixture("accepted.script");
        final var result = run("repl", "--script", transcript.toString());
        assertEquals(result.output(), 0, result.exitCode());
        assertEquals(expectedOutput(transcript), result.output());
    }

    @Test
    public void rejectsASubmissionButContinuesTheTranscript() throws Exception {
        final var result = run("repl", "--script", fixture("rejected.script").toString());
        assertEquals(result.output(), 1, result.exitCode());
        assertTrue(result.output(), result.output().contains("Unknown symbol: 'missing'"));
        assertTrue(result.output(), result.output().contains("$1: Int = 2"));
    }

    @Test
    public void rejectsAnIncompleteTranscriptSubmission() throws Exception {
        final var result = run("repl", "--script", fixture("incomplete.script").toString());
        assertEquals(result.output(), 2, result.exitCode());
        assertTrue(result.output(), result.output().contains("incomplete input"));
    }

    @Test
    public void rejectsAContinuationWithoutAnInputLine() throws Exception {
        final var result = run("repl", "--script", fixture("dangling.script").toString());
        assertEquals(result.output(), 2, result.exitCode());
        assertTrue(result.output(), result.output().contains("continuation line"));
    }

    @Test
    public void reportsAMissingTranscriptAsAUsageError() throws Exception {
        final var result = run("repl", "--script", "missing-transcript.script");
        assertEquals(result.output(), 2, result.exitCode());
        assertTrue(result.output(), result.output().contains("REPL transcript"));
    }

    private static Path fixture(final String name) {
        return TestPaths.projectFile("src", "test", "fixtures", "repl", name);
    }

    /// Expected output is every transcript line that is not an input marker or a comment.
    private static String expectedOutput(final Path transcript) throws Exception {
        final var expected = new ArrayList<String>();
        for (final var line : Files.readAllLines(transcript, StandardCharsets.UTF_8)) {
            if (line.startsWith(">") || line.startsWith("...") || line.startsWith("#")) continue;
            expected.add(line);
        }
        return expected.isEmpty() ? "" : normalize(String.join("\n", expected) + "\n");
    }

    private record Result(int exitCode, String output) {}

    private static Result run(final String... args) throws Exception {
        final var output = new ByteArrayOutputStream();
        final var error = new ByteArrayOutputStream();
        final var originalOut = System.out;
        final var originalErr = System.err;
        try {
            System.setOut(new PrintStream(output, true, StandardCharsets.UTF_8));
            System.setErr(new PrintStream(error, true, StandardCharsets.UTF_8));
            final var exitCode = Zeron.runCli(args);
            return new Result(exitCode, normalize(output.toString(StandardCharsets.UTF_8)
                    + error.toString(StandardCharsets.UTF_8)));
        } finally {
            System.setOut(originalOut);
            System.setErr(originalErr);
            deleteTree(Path.of("dist"));
        }
    }

    private static String normalize(final String text) {
        return text.replace("\r\n", "\n");
    }

    private static void deleteTree(final Path path) throws Exception {
        if (!Files.exists(path)) return;
        try (final var paths = Files.walk(path)) {
            for (final var file : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(file);
            }
        }
    }
}
