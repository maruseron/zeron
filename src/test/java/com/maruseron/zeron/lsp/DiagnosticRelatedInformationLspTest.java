package com.maruseron.zeron.lsp;

import com.maruseron.zeron.project.ProjectAnalysisWorkspace;

import org.eclipse.lsp4j.DidOpenTextDocumentParams;
import org.eclipse.lsp4j.MessageActionItem;
import org.eclipse.lsp4j.MessageParams;
import org.eclipse.lsp4j.PublishDiagnosticsParams;
import org.eclipse.lsp4j.ShowMessageRequestParams;
import org.eclipse.lsp4j.TextDocumentItem;
import org.eclipse.lsp4j.services.LanguageClient;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public final class DiagnosticRelatedInformationLspTest {
    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void publishesRelatedLocationsAsRelatedInformationWithLabels() throws Exception {
        final var root = temporaryFolder.newFolder().toPath();
        final var sourceRoot = Files.createDirectories(root.resolve("src"));
        final var source = """
                immutable class Cache {
                    items: Array<Int>;
                }
                fn main(): Unit = ();
                """;
        final var entry = sourceRoot.resolve("Main.zn");
        Files.writeString(entry, source);
        final var manifest = root.resolve("zeron.toml");
        Files.writeString(manifest, """
                [project]
                entry = "src/Main.zn"
                source-roots = ["src"]
                output = "dist"

                [platform]
                stdlib = "source"
                """);
        final var client = new RecordingClient();
        final var server = new ZeronLanguageServer(ProjectAnalysisWorkspace.open(manifest));
        try {
            server.connect(client);
            final var uri = entry.toUri().toString();
            server.getTextDocumentService()
                    .didOpen(new DidOpenTextDocumentParams(new TextDocumentItem(uri, "zeron", 1, source)));

            PublishDiagnosticsParams published = null;
            final var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (System.nanoTime() < deadline) {
                final var candidate = client.diagnostics.poll(100, TimeUnit.MILLISECONDS);
                if (candidate != null
                        && candidate.getUri().equals(uri)
                        && !candidate.getDiagnostics().isEmpty()) {
                    published = candidate;
                    break;
                }
            }

            assertNotNull("expected diagnostics from the language server", published);
            final var diagnostic = published.getDiagnostics().stream()
                    .filter(item -> item.getCode() != null
                            && item.getCode().isLeft()
                            && "ZR2068".equals(item.getCode().getLeft()))
                    .findFirst()
                    .orElseThrow();
            assertNotNull(diagnostic.getRelatedInformation());
            final var related = diagnostic.getRelatedInformation();
            assertFalse(related.isEmpty());
            assertTrue(
                    related.toString(),
                    related.stream().anyMatch(info -> info.getMessage().contains("field 'items'")));
            assertTrue(
                    related.toString(),
                    related.stream()
                            .anyMatch(info -> "file"
                                    .equalsIgnoreCase(java.net
                                            .URI
                                            .create(info.getLocation().getUri())
                                            .getScheme())));
            assertEquals("zeron", diagnostic.getSource());
        } finally {
            server.close();
        }
    }

    private static final class RecordingClient implements LanguageClient {
        private final BlockingQueue<PublishDiagnosticsParams> diagnostics = new LinkedBlockingQueue<>();

        @Override
        public void telemetryEvent(final Object object) {}

        @Override
        public void publishDiagnostics(final PublishDiagnosticsParams params) {
            diagnostics.add(params);
        }

        @Override
        public void showMessage(final MessageParams params) {}

        @Override
        public CompletableFuture<MessageActionItem> showMessageRequest(final ShowMessageRequestParams params) {
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void logMessage(final MessageParams params) {}
    }
}
