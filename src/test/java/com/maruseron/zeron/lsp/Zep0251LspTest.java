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

public final class Zep0251LspTest {
    @BeforeClass
    public static void useCompiledStandardLibraryHome() {
        CompiledStandardLibraryFixture.homeDirectory();
    }

    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void completesAndHoversMatchEffectCaseArgument() throws Exception {
        final var incomplete = """
                public effect Ask<T> responds T {}
                fn ask(): Int performs Ask<Int> = perform Ask<Int>();
                public fn run(): Int = match (ask()) {
                    case 0 -> 0;
                    case _ -> 1;
                    case performs Ask<Int>, k -> k.
                };
                """;
        final var incompleteProject = project(incomplete);
        final var incompleteSnapshot =
                ProjectAnalysisWorkspace.open(incompleteProject.manifest()).analyze(Map.of());
        final var completion = completionAt(incompleteSnapshot, incompleteProject.entry(), incomplete, "k.", 2);
        final var resume = completion.getItems().stream()
                .filter(item -> item.getLabel().startsWith("resume("))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "completion=" + completion.getItems() + " diagnostics=" + incompleteSnapshot.diagnostics()));
        assertEquals("resume(value: Int)", resume.getLabel());
        assertEquals("Int", resume.getDetail());

        final var complete = """
                public effect Ask<T> responds T {}
                fn ask(): Int performs Ask<Int> = perform Ask<Int>();
                public fn run(): Int = match (ask()) {
                    case 0 -> 0;
                    case _ -> 1;
                    case performs Ask<Int>, k -> k.resume(1);
                };
                """;
        final var project = project(complete);
        final var snapshot = ProjectAnalysisWorkspace.open(project.manifest()).analyze(Map.of());
        final var valueCompletion = LspFeatures.completion(
                snapshot, project.entry(), DocumentCoordinates.positionAt(complete, complete.indexOf("k.resume") + 1));
        final var k = valueCompletion.getItems().stream()
                .filter(candidate -> candidate.getLabel().equals("k"))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "completion=" + valueCompletion.getItems() + " diagnostics=" + snapshot.diagnostics()));
        assertEquals("Cont<Int, Int>", k.getDetail());

        final var hover = LspFeatures.hover(
                snapshot,
                project.entry(),
                new HoverParams(
                        new TextDocumentIdentifier(project.entry().toUri().toString()),
                        DocumentCoordinates.positionAt(complete, complete.indexOf("k.resume"))));
        assertNotNull(hover);
        assertTrue(
                hover.getContents().getRight().getValue(),
                hover.getContents().getRight().getValue().contains("value k: Cont<Int, Int>"));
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
