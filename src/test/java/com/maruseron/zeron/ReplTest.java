package com.maruseron.zeron;

import com.maruseron.zeron.CompiledStandardLibraryFixture;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import org.junit.BeforeClass;

public final class ReplTest {

    @BeforeClass
    public static void useCompiledStandardLibraryHome() {
        CompiledStandardLibraryFixture.homeDirectory();
    }
    @Before
    public void forcePromptsForTranscriptTests() {
        System.setProperty("zeron.repl.prompt", "true");
    }

    @After
    public void clearPromptProperty() {
        System.clearProperty("zeron.repl.prompt");
    }

    @Test
    public void evaluatesSingleAndMultilineExpressionsUntilQuit() throws Exception {
        final var output = new ByteArrayOutputStream();
        final var originalIn = System.in;
        final var originalOut = System.out;
        try {
            System.setIn(new ByteArrayInputStream(
                    ("1 + 2\n(10 +\n 32)\nlet answer = 40\nanswer + 2\n"
                            + "let greeting = \"hello\"\ngreeting\n:quit\n")
                            .getBytes(StandardCharsets.UTF_8)));
            System.setOut(new PrintStream(output, true, StandardCharsets.UTF_8));
            final var exitCode = Zeron.runCli();
            assertEquals(output.toString(StandardCharsets.UTF_8), 0, exitCode);
        } finally {
            System.setIn(originalIn);
            System.setOut(originalOut);
            deleteTree(Path.of("dist"));
        }

        final var transcript = output.toString(StandardCharsets.UTF_8);
        assertTrue(transcript, transcript.contains("3"));
        assertTrue(transcript, transcript.contains("42"));
        assertTrue(transcript, transcript.contains("hello"));
        assertTrue(transcript, transcript.contains("... "));
    }

    @Test
    public void preservesAndMutatesSessionBindingsAndAllowsRedefinition() throws Exception {
        final var output = new ByteArrayOutputStream();
        final var error = new ByteArrayOutputStream();
        final var originalIn = System.in;
        final var originalOut = System.out;
        final var originalErr = System.err;
        try {
            System.setIn(new ByteArrayInputStream(("""
                    let mut count: Int = 40
                    count = count + 1
                    count
                    let count = 0
                    count
                    :quit
                    """).getBytes(StandardCharsets.UTF_8)));
            System.setOut(new PrintStream(output, true, StandardCharsets.UTF_8));
            System.setErr(new PrintStream(error, true, StandardCharsets.UTF_8));
            final var exitCode = Zeron.runCli();
            assertEquals(output.toString(StandardCharsets.UTF_8), 0, exitCode);
        } finally {
            System.setIn(originalIn);
            System.setOut(originalOut);
            System.setErr(originalErr);
            deleteTree(Path.of("dist"));
        }

        final var transcript = output.toString(StandardCharsets.UTF_8)
                + error.toString(StandardCharsets.UTF_8);
        assertTrue(transcript, transcript.contains("41"));
        assertTrue(transcript, transcript.contains("0"));
    }

    @Test
    public void reportsAnInvalidExpressionAndContinuesTheSession() throws Exception {
        final var output = new ByteArrayOutputStream();
        final var originalIn = System.in;
        final var originalOut = System.out;
        try {
            System.setIn(new ByteArrayInputStream(
                    "missing\n40 + 2\n:help\n:quit\n".getBytes(StandardCharsets.UTF_8)));
            System.setOut(new PrintStream(output, true, StandardCharsets.UTF_8));
            final var exitCode = Zeron.runCli();
            assertEquals(output.toString(StandardCharsets.UTF_8), 0, exitCode);
        } finally {
            System.setIn(originalIn);
            System.setOut(originalOut);
            deleteTree(Path.of("dist"));
        }

        final var transcript = output.toString(StandardCharsets.UTF_8);
        assertTrue(transcript, transcript.contains("Unknown symbol: 'missing'"));
        assertTrue(transcript, transcript.contains("42"));
        assertTrue(transcript, transcript.contains(":quit                           Exit the REPL"));
    }

    @Test
    public void evaluatesCollectedForExpression() throws Exception {
        final var output = new ByteArrayOutputStream();
        final var error = new ByteArrayOutputStream();
        final var originalIn = System.in;
        final var originalOut = System.out;
        final var originalErr = System.err;
        try {
            System.setIn(new ByteArrayInputStream(
                    ("import zeron.collections.ArrayList;\n"
                            + "for i in [1, 2, 3, 4, 5] collect i * 2 into ArrayList<Int>.empty();\n"
                            + "let mapped = for i in [1, 2, 3, 4, 5] "
                            + "collect i * 2 into ArrayList<Int>.empty();\nmapped.size\n:quit\n")
                            .getBytes(StandardCharsets.UTF_8)));
            System.setOut(new PrintStream(output, true, StandardCharsets.UTF_8));
            System.setErr(new PrintStream(error, true, StandardCharsets.UTF_8));
            final var exitCode = Zeron.runCli();
            assertEquals(output.toString(StandardCharsets.UTF_8) + error.toString(StandardCharsets.UTF_8),
                    0, exitCode);
            if (!Zeron.resolveStandardLibrary(StandardLibraryMode.DEFAULT, List.of())
                    .bundleStandardLibrarySources()) {
                assertFalse("REPL output should not contain recompiled standard-library classes",
                        Files.exists(Path.of("dist", "zeron", "collections", "ArrayList.class")));
            }
        } finally {
            System.setIn(originalIn);
            System.setOut(originalOut);
            System.setErr(originalErr);
            deleteTree(Path.of("dist"));
        }
        final var transcript = output.toString(StandardCharsets.UTF_8)
                + error.toString(StandardCharsets.UTF_8);
        assertTrue(transcript, transcript.contains("zeron.collections.ArrayList"));
        assertTrue(transcript, output.toString(StandardCharsets.UTF_8).contains("5"));
    }

    @Test
    public void suppressesPromptsWhenInputIsNotInteractive() throws Exception {
        System.clearProperty("zeron.repl.prompt");
        final var output = new ByteArrayOutputStream();
        final var originalIn = System.in;
        final var originalOut = System.out;
        try {
            System.setIn(new ByteArrayInputStream("1 + 2\n:quit\n"
                    .getBytes(StandardCharsets.UTF_8)));
            System.setOut(new PrintStream(output, true, StandardCharsets.UTF_8));
            assertEquals(0, Zeron.runCli());
        } finally {
            System.setIn(originalIn);
            System.setOut(originalOut);
            deleteTree(Path.of("dist"));
        }
        final var transcript = output.toString(StandardCharsets.UTF_8);
        assertTrue(transcript, transcript.contains("3"));
        assertTrue(transcript, !transcript.contains("zeron > "));
        assertTrue(transcript, !transcript.contains("... "));
    }

    @Test
    public void filtersGeneratedWarningsByMode() throws Exception {
        final var output = new ByteArrayOutputStream();
        final var originalIn = System.in;
        final var originalOut = System.out;
        try {
            System.setIn(new ByteArrayInputStream(
                    ("1 + 2\n:warnings all\n1 + 3\n:warnings\n:warnings summary\n1 + 4\n:quit\n")
                            .getBytes(StandardCharsets.UTF_8)));
            System.setOut(new PrintStream(output, true, StandardCharsets.UTF_8));
            final var exitCode = Zeron.runCli();
            assertEquals(output.toString(StandardCharsets.UTF_8), 0, exitCode);
        } finally {
            System.setIn(originalIn);
            System.setOut(originalOut);
            deleteTree(Path.of("dist"));
        }

        final var transcript = output.toString(StandardCharsets.UTF_8);
        assertTrue(transcript, transcript.contains("3"));
        assertTrue(transcript, transcript.contains("4"));
        assertTrue(transcript, transcript.contains("Warnings mode: all"));
        assertTrue(transcript, transcript.contains("never used"));
        assertTrue(transcript, !transcript.contains("generated-scaffolding warning(s) suppressed"));
        assertTrue(transcript, transcript.contains("REPL diagnostics: 0 error(s)"));
    }

    @Test
    public void helpPrintsEachCommandOnItsOwnLine() throws Exception {
        final var transcript = run(":help\n:quit\n");
        assertTrue(transcript, transcript.contains("Commands:\n  :type/:t"));
        assertTrue(transcript, transcript.contains("\n  :quit"));
    }

    @Test
    public void failedRedefinitionsKeepThePreviousValue() throws Exception {
        final var valueTranscript = run("let mut value = 1\n"
                + "let value = missing()\n"
                + "value\n:quit\n");
        assertTrue(valueTranscript, valueTranscript.contains("1"));

        final var functionTranscript = run("fn stable(): Int = 1\n"
                + "fn stable(): Int = \"bad\"\n"
                + "stable()\n:quit\n");
        assertTrue(functionTranscript, functionTranscript.contains("error"));
        assertTrue(functionTranscript, functionTranscript.contains("1"));
    }

    @Test
    public void redefinitionCanReadThePreviousValue() throws Exception {
        final var transcript = run("let mut count = 1\n"
                + "let count = count + 1\n"
                + "count\n:quit\n");
        assertTrue(transcript, transcript.contains("2"));
    }

    @Test
    public void splitsSemicolonSeparatedSnippets() throws Exception {
        final var transcript = run("let a = 1; let b = 2; a + b\n:quit\n");
        assertTrue(transcript, transcript.contains("3"));
    }

    @Test
    public void listsIndependentDeclarationsInSeparateCompilationGroups() throws Exception {
        final var transcript = run("fn first(): Int = 1\n"
                + "fn second(): Int = 2\n:list\n:quit\n");
        assertTrue(transcript, transcript.contains("s1  g1  active"));
        assertTrue(transcript, transcript.contains("s2  g2  active"));
    }

    @Test
    public void groupsMutuallyRecursiveDeclarationsAndDropsThemTogether() throws Exception {
        final var transcript = run("fn first(): Int = second()\n"
                + "fn second(): Int = first()\n"
                + ":list\n:drop g1\n:list\n:quit\n");
        assertTrue(transcript, transcript.contains("s1  g1  active"));
        assertTrue(transcript, transcript.contains("s2  g1  active"));
        assertTrue(transcript, transcript.contains("Dropped g1 (s1, s2)."));
        assertTrue(transcript, transcript.contains("s1  g1  dropped"));
        assertTrue(transcript, transcript.contains("s2  g1  dropped"));
    }

    @Test
    public void replacingAGroupMemberMarksTheRemainingMembersStale() throws Exception {
        final var transcript = run("fn first(): Int = second()\n"
                + "fn second(): Int = first()\n"
                + "fn first(): Int = 1\n:list\n:quit\n");
        assertTrue(transcript, transcript.contains("s2  g1  stale"));
    }

    @Test
    public void sharesDeclarationsAcrossOnePastedSubmission() throws Exception {
        final var transcript = run("fn one(): Int = 1; fn two(): Int = 2; one() + two()\n:quit\n");
        assertTrue(transcript, transcript.contains("3"));
    }

    @Test
    public void redefinesNamesAcrossKinds() throws Exception {
        final var functionToValue = run("fn value(): Int = 1; let value = 2; value\n:quit\n");
        assertTrue(functionToValue, functionToValue.contains("2"));

        final var valueToFunction = run("let value = 2; fn value(): Int = 3; value()\n:quit\n");
        assertTrue(valueToFunction, valueToFunction.contains("3"));
    }

    @Test
    public void marksValuesStaleWhenAProviderIsReplaced() throws Exception {
        final var transcript = run("let base = 1; let derived = base + 1; "
                + "fn base(): Int = 2; derived\n:quit\n");
        assertTrue(transcript, transcript.contains("stale"));
        assertTrue(transcript, transcript.contains("Unknown symbol: 'derived'"));
    }

    @Test
    public void redefinesAStaleValueWithoutTheOldBinding() throws Exception {
        final var transcript = run("let base = 1; let derived = base + 1; "
                + "fn base(): Int = 2; let derived = 10; derived\n:quit\n");
        assertTrue(transcript, transcript.contains("10"));
    }

    @Test
    public void activatesPendingDeclarationsWhenAnImportArrives() throws Exception {
        final var transcript = run("fn makeBag(): Bag<Int> = Bag<Int>.empty(); "
                + "import zeron.collections.ArrayList as Bag; makeBag()\n:quit\n");
        assertTrue(transcript, transcript.contains("zeron.collections.ArrayList"));
    }

    @Test
    public void mapsUserLinesAfterMultipleImports() throws Exception {

        final var transcript = run("import zeron.collections.ArrayList; "
                + "import zeron.collections.LinkedList; missing\n:quit\n");
        assertTrue(transcript, transcript.contains("#user:1:1"));
    }

    @Test
    public void replacesImportsBySimpleName() throws Exception {
        final var transcript = run("import zeron.collections.ArrayList as Bag; "
                + "fn makeBag(): Bag<Int> = Bag<Int>.empty(); "
                + "import zeron.collections.LinkedList as Bag; "
                + "makeBag()\n:quit\n");
        assertTrue(transcript, transcript.contains("now stale after import replacement"));
        assertTrue(transcript, !transcript.contains("Unknown symbol"));
    }

    @Test
    public void persistsFunctionDeclarations() throws Exception {
        final var transcript = run("fn increment(value: Int): Int = value + 1\n"
                + "increment(41)\n:quit\n");
        assertTrue(transcript, transcript.contains("42"));
    }

    @Test
    public void activatesForwardReferencedFunctions() throws Exception {
        final var transcript = run("fn first(): Int = second()\n"
                + "fn second(): Int = 7\n"
                + "first()\n:quit\n");
        assertTrue(transcript, transcript.contains("pending"));
        assertTrue(transcript, transcript.contains("7"));
    }

    @Test
    public void replacesFunctionDeclarations() throws Exception {
        final var transcript = run("fn valueOf(): Int = 1\n"
                + "valueOf()\n"
                + "fn valueOf(): Int = 2\n"
                + "valueOf()\n:quit\n");
        assertTrue(transcript, transcript.contains("1"));
        assertTrue(transcript, transcript.contains("2"));
    }

    @Test
    public void assignsTypedScratchValuesAndSupportsInspectionCommands() throws Exception {
        final var transcript = run("type Box = (x: Int, y: Int)\n1 + 1\n$1 + 1\nit\n"
                + ":type $2 + 1\n:info $1\n:kind Box\n:list\n:quit\n");
        assertTrue(transcript, transcript.contains("$1: Int = 2"));
        assertTrue(transcript, transcript.contains("$2: Int = 3"));
        assertTrue(transcript, transcript.contains("$3: Int = 3"));
        assertTrue(transcript, transcript.contains("Type: Int"));
        assertTrue(transcript, transcript.contains("kind: scratch"));
        assertTrue(transcript, transcript.contains("Box: Type"));
        assertTrue(transcript, transcript.contains("$1  active  scratch  Int"));
    }

    @Test
    public void rejectsScratchReferencesInsideNestedBodiesButKeepsTopLevelAccess() throws Exception {
        final var transcript = run("1 + 1\n"
                + "let deferred = () -> $1\n"
                + "let holder = object: HasValue { value(): Int = $1 }\n"
                + "fn deferredFunction(): Int = $1\n"
                + "$1\n:quit\n");
        assertTrue(transcript, transcript.contains(
                "Scratch references are not allowed inside nested function, lambda,"));
        assertTrue(transcript, transcript.contains(
                "Scratch references are only allowed in immediately evaluated top-level"));
        assertTrue(transcript, transcript.contains("$2: Int = 2"));
    }

    @Test
    public void unitResultsDoNotConsumeScratchNumbersAndUserItWins() throws Exception {
        final var unit = run("fn noop(): Unit = ()\nnoop()\n1 + 1\n:quit\n");
        assertTrue(unit, !unit.contains("$1: Unit"));
        assertTrue(unit, unit.contains("$1: Int = 2"));

        final var userIt = run("let it = 5\n1 + 1\nit\n:quit\n");
        assertTrue(userIt, userIt.contains("$1: Int = 2"));
        assertTrue(userIt, userIt.contains("$2: Int = 5"));
    }

    @Test
    public void dropsNamedBindingsAndScratchValues() throws Exception {
        final var names = run("let x = 1\n:drop x\nx\n:quit\n");
        assertTrue(names, names.contains("Dropped s1."));
        assertTrue(names, names.contains("Unknown symbol: 'x'"));

        final var scratch = run("1 + 1\n:drop $1\n$1\n:quit\n");
        assertTrue(scratch, scratch.contains("Dropped $1."));
        assertTrue(scratch, scratch.contains("Unknown or stale scratch reference: $1"));
    }

    @Test
    public void resetClearsSessionStateAndRestartsTheAgent() throws Exception {
        final var transcript = run("let x = 1\nfn keep(): Int = 7\n:reset\nx\nkeep()\n:quit\n");
        assertTrue(transcript, transcript.contains("Session reset."));
        assertTrue(transcript, transcript.contains("Unknown symbol: 'x'"));
        assertTrue(transcript, transcript.contains("Unknown function 'keep'"));
    }

    @Test
    public void typeReplacementInvalidatesLiveValues() throws Exception {
        final var transcript = run("type Box = (x: Int, y: Int); let box = Box.new(1, 2); "
                + "type Box = (x: Int, y: Int, z: Int); box\n:quit\n");
        assertTrue(transcript, transcript.contains("type generation change"));
        assertTrue(transcript, transcript.contains("Unknown symbol: 'box'"));
    }

    @Test
    public void addingATypeDoesNotInvalidateUnrelatedScratchValues() throws Exception {
        final var transcript = run("1 + 2\nclass A { public b(): Unit = println(\"hello\"); }\n"
                + "$1\n:quit\n");
        assertTrue(transcript, transcript.contains("$1: Int = 3"));
        assertTrue(transcript, transcript.contains("$2: Int = 3"));
        assertTrue(transcript, !transcript.contains("now stale after a type generation change"));
    }

    @Test
    public void persistsTypeDeclarations() throws Exception {
        final var transcript = run("type Position = (x: Int, y: Int)\n"
                + "let home = Position.new(1, 2)\n"
                + "home.x\n:quit\n");
        assertTrue(transcript, transcript.contains("1"));
    }

    @Test
    public void rejectsInvalidDeclarationsWithoutBreakingTheSession() throws Exception {
        final var transcript = run("fn broken(): Int = \"text\"\n40 + 2\n:quit\n");
        assertTrue(transcript, transcript.contains("error"));
        assertTrue(transcript, transcript.contains("42"));
    }

    @Test
    public void reportsDependentsAsStaleAfterRedefinition() throws Exception {
        final var transcript = run("fn base(): Int = 1\n"
                + "fn derived(): Int = base()\n"
                + "fn base(): Int = 2\n"
                + "derived()\n:quit\n");
        assertTrue(transcript, transcript.contains("stale"));
        assertTrue(transcript, transcript.contains("2"));
    }

    @Test
    public void rejectsPackageAndNamespaceDeclarations() throws Exception {
        final var transcript = run("namespace demo;\npackage demo;\n40 + 2\n:quit\n");
        assertTrue(transcript, transcript.contains("synthetic compilation unit"));
        assertTrue(transcript, transcript.contains("42"));
    }

    private static String run(final String input) throws Exception {
        final var output = new ByteArrayOutputStream();
        final var error = new ByteArrayOutputStream();
        final var originalIn = System.in;
        final var originalOut = System.out;
        final var originalErr = System.err;
        try {
            System.setIn(new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)));
            System.setOut(new PrintStream(output, true, StandardCharsets.UTF_8));
            System.setErr(new PrintStream(error, true, StandardCharsets.UTF_8));
            final var exitCode = Zeron.runCli();
            assertEquals(output.toString(StandardCharsets.UTF_8)
                    + error.toString(StandardCharsets.UTF_8), 0, exitCode);
        } finally {
            System.setIn(originalIn);
            System.setOut(originalOut);
            System.setErr(originalErr);
            deleteTree(Path.of("dist"));
        }
        return output.toString(StandardCharsets.UTF_8)
                + error.toString(StandardCharsets.UTF_8);
    }

    private static void deleteTree(final Path path) throws Exception {
        if (!Files.exists(path)) return;
        try (final var paths = Files.walk(path)) {
            for (final var file : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(file);
            }
        }
    }
}
