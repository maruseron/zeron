package com.maruseron.zeron.lsp;

import com.maruseron.zeron.CompiledStandardLibraryFixture;
import com.maruseron.zeron.project.ProjectAnalysisWorkspace;

import org.eclipse.lsp4j.CompletionList;
import org.eclipse.lsp4j.HoverParams;
import org.eclipse.lsp4j.TextDocumentIdentifier;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class Zep0261LspTest {

    @BeforeClass
    public static void useCompiledStandardLibraryHome() {
        CompiledStandardLibraryFixture.homeDirectory();
    }

    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void completesResumeMembersAfterHandlerCaseArgumentDot() throws Exception {
        final var source = """
                public effect Ask<T> responds T {}
                fn ask(): Int performs Ask<Int> = perform Ask<Int>();
                public fn run(): Int = handle (ask()) with {
                    case Ask<Int>, k -> k.
                };
                """;
        final var project = project(source);
        final var snapshot = ProjectAnalysisWorkspace.open(project.manifest()).analyze(Map.of());
        final var completion = completionAt(snapshot, project.entry(), source, "k.", 2);

        final var resume = completion.getItems().stream()
                .filter(item -> item.getLabel().startsWith("resume("))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "completion=" + completion.getItems() + " diagnostics=" + snapshot.diagnostics()));
        assertEquals("resume(value: Int)", resume.getLabel());
        assertEquals("Int", resume.getDetail());
        final var cancel = completion.getItems().stream()
                .filter(item -> item.getLabel().equals("cancel()"))
                .findFirst()
                .orElseThrow();
        assertEquals("Unit", cancel.getDetail());
        final var isDone = completion.getItems().stream()
                .filter(item -> item.getLabel().equals("isDone()"))
                .findFirst()
                .orElseThrow();
        assertEquals("Boolean", isDone.getDetail());
    }

    @Test
    public void completesHandlerCaseArgumentLexicallyAndInHover() throws Exception {
        final var source = """
                public effect Ask<T> responds T {}
                fn ask(): Int performs Ask<Int> = perform Ask<Int>();
                public fn run(): Int = handle (ask()) with {
                    case Ask<Int>, k -> {
                        let done = k.isDone();
                        yield k.resume(1);
                    };
                };
                """;
        final var project = project(source);
        final var snapshot = ProjectAnalysisWorkspace.open(project.manifest()).analyze(Map.of());

        final var offset = source.indexOf("k.isDone()") + 1;
        final var completion =
                LspFeatures.completion(snapshot, project.entry(), DocumentCoordinates.positionAt(source, offset));
        final var item = completion.getItems().stream()
                .filter(candidate -> candidate.getLabel().equals("k"))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "completion=" + completion.getItems() + " diagnostics=" + snapshot.diagnostics()));
        assertEquals("Cont<Int, Int>", item.getDetail());

        final var hover = LspFeatures.hover(
                snapshot,
                project.entry(),
                new HoverParams(
                        new TextDocumentIdentifier(project.entry().toUri().toString()),
                        DocumentCoordinates.positionAt(source, source.indexOf("k.isDone()"))));
        assertNotNull(hover);
        assertTrue(
                hover.getContents().getRight().getValue(),
                hover.getContents().getRight().getValue().contains("value k: Cont<Int, Int>"));
    }

    @Test
    public void completesResumeMembersAfterHandlerCaseArgumentPartialMemberName() throws Exception {
        final var source = """
                public effect Ask<T> responds T {}
                fn ask(): Int performs Ask<Int> = perform Ask<Int>();
                public fn run(): Int = handle (ask()) with {
                    case Ask<Int>, k -> k.res(1);
                };
                """;
        final var project = project(source);
        final var snapshot = ProjectAnalysisWorkspace.open(project.manifest()).analyze(Map.of());
        final var completion = completionAt(snapshot, project.entry(), source, "k.res", 5);

        final var resume = completion.getItems().stream()
                .filter(item -> item.getLabel().equals("resume(value: Int)"))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "completion=" + completion.getItems() + " diagnostics=" + snapshot.diagnostics()));
        assertEquals("Int", resume.getDetail());
    }

    private static CompletionList completionAt(
            final ProjectAnalysisWorkspace.Snapshot snapshot,
            final Path path,
            final String source,
            final String searchedText,
            final int relativeOffset) {
        final var offset = source.indexOf(searchedText);
        return LspFeatures.completion(snapshot, path, DocumentCoordinates.positionAt(source, offset + relativeOffset));
    }

    private ProjectFiles project(final String source) throws Exception {
        final var root = temporaryFolder.newFolder().toPath();
        final var sourceRoot = Files.createDirectories(root.resolve("src"));
        final var entry = sourceRoot.resolve("main.zn");
        Files.writeString(entry, source);
        final var manifest = root.resolve("zeron.toml");
        Files.writeString(manifest, """
                [project]
                entry = "src/main.zn"
                source-roots = ["src"]
                output = "dist"
                """);
        return new ProjectFiles(root, entry, manifest);
    }

    private record ProjectFiles(Path root, Path entry, Path manifest) {}
}
