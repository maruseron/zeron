package com.maruseron.zeron.lsp;

import com.maruseron.zeron.project.ProjectAnalysisWorkspace;

import org.eclipse.lsp4j.HoverParams;
import org.eclipse.lsp4j.SignatureHelpParams;
import org.eclipse.lsp4j.TextDocumentIdentifier;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public final class ReturnRefinementLspTest {
    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void hoverSignatureCompletionAndWhereSuggestionCoverReturnRefinements() throws Exception {
        final var source = """
                predicate fn isNonNegative(value: Int) = value >= 0;
                fn nonNegative(value: Int): Int where isNonNegative(it) =
                    if (value < 0) then 0 else value;

                fn relay(value: Int): Int where it >= 0 {
                    let result = nonNegative(value);
                    return result;
                }
                """;
        final var root = temporaryFolder.newFolder().toPath();
        final var entry = Files.createDirectories(root.resolve("src")).resolve("main.zn");
        Files.writeString(entry, source);
        final var manifest = root.resolve("zeron.toml");
        Files.writeString(manifest, """
                [project]
                entry = "src/main.zn"
                source-roots = ["src"]
                output = "dist"

                [platform]
                stdlib = "source"
                """);
        final var snapshot = ProjectAnalysisWorkspace.open(manifest).analyze(java.util.Map.of());
        assertTrue(
                snapshot.diagnostics().toString(),
                snapshot.diagnostics().getOrDefault(entry, java.util.List.of()).stream()
                        .noneMatch(
                                diagnostic -> diagnostic.severity() == com.maruseron.zeron.diagnostic.Severity.ERROR));

        final var callStart = source.indexOf("let result = nonNegative") + "let result = ".length();
        final var hover = LspFeatures.hover(
                snapshot,
                entry,
                new HoverParams(
                        new TextDocumentIdentifier(entry.toUri().toString()),
                        DocumentCoordinates.positionAt(source, callStart)));
        assertNotNull(hover);
        final var hoverText = hover.getContents().getRight().getValue();
        assertTrue(hoverText, hoverText.contains("return refinement: where it:"));
        assertTrue(hoverText, hoverText.contains("call-result fact:"));

        final var signature = LspFeatures.signatureHelp(
                snapshot,
                entry,
                new SignatureHelpParams(
                        new TextDocumentIdentifier(entry.toUri().toString()),
                        DocumentCoordinates.positionAt(
                                source, source.indexOf("nonNegative(value)") + "nonNegative(".length())));
        assertNotNull(signature);
        final var label = signature.getSignatures().getFirst().getLabel();
        assertTrue(label, label.contains("nonNegative"));
        assertTrue(label, label.contains("where it:"));

        final var whereStart = source.indexOf("): Int where isNonNegative") + "): Int ".length();
        final var whereCompletion =
                LspFeatures.completion(snapshot, entry, DocumentCoordinates.positionAt(source, whereStart));
        assertTrue(
                whereCompletion.getItems().toString(),
                whereCompletion.getItems().stream()
                        .anyMatch(item -> item.getLabel().equals("where")));

        final var predicateStart = source.indexOf("where isNonNegative(it)") + "where ".length();
        final var predicateCompletion =
                LspFeatures.completion(snapshot, entry, DocumentCoordinates.positionAt(source, predicateStart));
        assertTrue(
                predicateCompletion.getItems().toString(),
                predicateCompletion.getItems().stream()
                        .anyMatch(item -> item.getLabel().startsWith("isNonNegative")));
    }
}
