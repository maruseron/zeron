package com.maruseron.zeron.lsp;

import com.maruseron.zeron.project.ProjectAnalysisWorkspace;

import org.eclipse.lsp4j.HoverParams;
import org.eclipse.lsp4j.SignatureHelpParams;
import org.eclipse.lsp4j.TextDocumentIdentifier;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.util.List;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public final class ParameterRefinementLspTest {
    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void guardQuickFixInsertsPredicateBeforeUnprovenCall() throws Exception {
        final var source = """
                fn requirePositive(value: Int where value > 0): Int = value;

                fn caller(amount: Int): Unit {
                    requirePositive(amount);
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
        final var workspace = ProjectAnalysisWorkspace.open(manifest);
        final var initial = workspace.analyze(java.util.Map.of(entry, new ProjectAnalysisWorkspace.Overlay(1, source)));
        final var refinement = initial.diagnostics().get(entry).stream()
                .filter(diagnostic -> diagnostic.code().value().equals("ZR2054"))
                .findFirst()
                .orElseThrow(() -> new AssertionError(initial.diagnostics().toString()));
        final var span = refinement.primarySpan();
        final var diagnostic = new org.eclipse.lsp4j.Diagnostic(
                DocumentCoordinates.rangeAt(
                        source, span.start().offset(), span.end().offset()),
                refinement.message());
        diagnostic.setCode(refinement.code().value());
        try (final var service = new ZeronTextDocumentService(workspace)) {
            final var uri = entry.toUri().toString();
            service.didOpen(new org.eclipse.lsp4j.DidOpenTextDocumentParams(
                    new org.eclipse.lsp4j.TextDocumentItem(uri, "zeron", 1, source)));
            final var params = new org.eclipse.lsp4j.CodeActionParams();
            params.setTextDocument(new TextDocumentIdentifier(uri));
            params.setRange(new org.eclipse.lsp4j.Range());
            params.setContext(new org.eclipse.lsp4j.CodeActionContext(List.of(diagnostic), List.of()));
            final var actions = service.codeAction(params).get(5, java.util.concurrent.TimeUnit.SECONDS);
            assertFalse(actions.toString(), actions.isEmpty());
            final var action = actions.getFirst().getRight();
            assertTrue(action.getTitle(), action.getTitle().contains("Guard call with '0 < amount'"));
            final var documentEdit =
                    action.getEdit().getDocumentChanges().getFirst().getLeft();
            final var edit = documentEdit.getEdits().getFirst().getLeft();
            final var start =
                    DocumentCoordinates.offsetAt(source, edit.getRange().getStart());
            final var end = DocumentCoordinates.offsetAt(source, edit.getRange().getEnd());
            final var updated = source.substring(0, start) + edit.getNewText() + source.substring(end);
            assertTrue(updated, updated.contains("if (0 < amount)"));
            assertTrue(updated, updated.contains("requirePositive(amount)"));
            final var afterEdit =
                    workspace.analyze(java.util.Map.of(entry, new ProjectAnalysisWorkspace.Overlay(2, updated)));
            assertTrue(
                    afterEdit.diagnostics().toString(),
                    afterEdit.diagnostics().getOrDefault(entry, List.of()).stream()
                            .noneMatch(candidate ->
                                    candidate.severity() == com.maruseron.zeron.diagnostic.Severity.ERROR));
        }
    }

    @Test
    public void hoverSignatureHelpAndCompletionShowRefinements() throws Exception {
        final var source = """
                fn requirePositive(value: Int where value > 0): Int = value;

                fn guarded(amount: Int): Int {
                    if (0 < amount) {
                        return requirePositive(amount);
                    }
                    return 0;
                }

                fn complete(amount: Int): Int {
                    if (0 < amount) return requirePositive(amount);
                    return 0;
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

        final var callStart = source.indexOf("return requirePositive") + "return ".length();
        final var hover = LspFeatures.hover(
                snapshot,
                entry,
                new HoverParams(
                        new TextDocumentIdentifier(entry.toUri().toString()),
                        DocumentCoordinates.positionAt(source, callStart)));
        assertNotNull(hover);
        final var hoverText = hover.getContents().getRight().getValue();
        assertTrue(hoverText, hoverText.contains("refinement: where value: 0 < value"));
        assertTrue(hoverText, hoverText.contains("entry fact: value: 0 < value"));

        final var parameterHover = LspFeatures.hover(
                snapshot,
                entry,
                new HoverParams(
                        new TextDocumentIdentifier(entry.toUri().toString()),
                        DocumentCoordinates.positionAt(source, source.indexOf("value: Int where") + 1)));
        assertNotNull(parameterHover);
        final var parameterText = parameterHover.getContents().getRight().getValue();
        assertTrue(parameterText, parameterText.contains("refinement: where value: 0 < value"));

        final var signature = LspFeatures.signatureHelp(
                snapshot,
                entry,
                new SignatureHelpParams(
                        new TextDocumentIdentifier(entry.toUri().toString()),
                        DocumentCoordinates.positionAt(
                                source,
                                source.indexOf("return requirePositive") + "return requirePositive(".length())));
        assertNotNull(signature);
        final var label = signature.getSignatures().getFirst().getLabel();
        assertTrue(label, label.contains("requirePositive"));
        assertTrue(label, label.contains("where value: 0 < value"));

        final var completionStart =
                source.indexOf("return requirePositive(amount);", source.indexOf("fn complete")) + "return ".length();
        final var completions =
                LspFeatures.completion(snapshot, entry, DocumentCoordinates.positionAt(source, completionStart + 3));
        final var item = completions.getItems().stream()
                .filter(candidate -> candidate.getLabel().startsWith("requirePositive"))
                .findFirst()
                .orElse(null);
        assertNotNull("Expected requirePositive completion: " + completions.getItems(), item);
        assertTrue(item.getLabel(), item.getLabel().contains("where value: 0 < value"));
        assertTrue(item.getDetail(), item.getDetail().contains("where value: 0 < value"));
    }
}
