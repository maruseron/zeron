package com.maruseron.zeron.lsp;

import com.maruseron.zeron.diagnostic.Diagnostic;
import com.maruseron.zeron.diagnostic.DiagnosticRecord;
import com.maruseron.zeron.project.ProjectAnalysisWorkspace;

import org.eclipse.lsp4j.CodeAction;
import org.eclipse.lsp4j.CodeActionKind;
import org.eclipse.lsp4j.CodeActionParams;
import org.eclipse.lsp4j.Command;
import org.eclipse.lsp4j.CompletionItem;
import org.eclipse.lsp4j.CompletionList;
import org.eclipse.lsp4j.CompletionParams;
import org.eclipse.lsp4j.DefinitionParams;
import org.eclipse.lsp4j.DiagnosticRelatedInformation;
import org.eclipse.lsp4j.DidChangeTextDocumentParams;
import org.eclipse.lsp4j.DidCloseTextDocumentParams;
import org.eclipse.lsp4j.DidOpenTextDocumentParams;
import org.eclipse.lsp4j.DidSaveTextDocumentParams;
import org.eclipse.lsp4j.Hover;
import org.eclipse.lsp4j.HoverParams;
import org.eclipse.lsp4j.Location;
import org.eclipse.lsp4j.MessageParams;
import org.eclipse.lsp4j.MessageType;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.PublishDiagnosticsParams;
import org.eclipse.lsp4j.Range;
import org.eclipse.lsp4j.SignatureHelp;
import org.eclipse.lsp4j.SignatureHelpParams;
import org.eclipse.lsp4j.TextDocumentContentChangeEvent;
import org.eclipse.lsp4j.TextDocumentEdit;
import org.eclipse.lsp4j.TextEdit;
import org.eclipse.lsp4j.VersionedTextDocumentIdentifier;
import org.eclipse.lsp4j.WorkspaceEdit;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.eclipse.lsp4j.services.LanguageClient;
import org.eclipse.lsp4j.services.TextDocumentService;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicLong;

final class ZeronTextDocumentService implements TextDocumentService, AutoCloseable {
    private record OpenDocument(int version, String text, String uri) {}

    private record RevisionSnapshot(
            long revision, ProjectAnalysisWorkspace.Snapshot snapshot, Map<Path, OpenDocument> documents) {}

    private final ProjectAnalysisWorkspace workspace;
    private final ExecutorService analysisExecutor = Executors.newSingleThreadExecutor(task -> {
        final var thread = new Thread(task, "zeron-lsp-analysis");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicLong revision = new AtomicLong();
    private final Set<String> reportedUnassociatedDiagnostics = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Map<Path, OpenDocument> openDocuments = new HashMap<>();
    private final Object lock = new Object();
    private volatile CompletableFuture<RevisionSnapshot> currentAnalysis;
    private volatile Future<?> currentAnalysisTask;
    private volatile long currentAnalysisRevision = -1;
    private volatile LanguageClient client;

    ZeronTextDocumentService(final ProjectAnalysisWorkspace workspace) {
        this.workspace = Objects.requireNonNull(workspace);
    }

    void connect(final LanguageClient client) {
        this.client = client;
    }

    @Override
    public void didOpen(final DidOpenTextDocumentParams params) {
        final var document = params.getTextDocument();
        final Path path;
        try {
            path = documentPath(document.getUri());
        } catch (final IllegalArgumentException exception) {
            log("Ignoring unsupported document URI: " + exception.getMessage());
            return;
        }
        if (!isProjectSource(path) && !workspace.isBundledSource(path)) {
            log("Ignoring document outside configured Zeron source roots: " + document.getUri());
            return;
        }
        synchronized (lock) {
            openDocuments.put(path, new OpenDocument(document.getVersion(), document.getText(), document.getUri()));
            scheduleAnalysis();
        }
    }

    @Override
    public void didChange(final DidChangeTextDocumentParams params) {
        final var identifier = params.getTextDocument();
        final Path path;
        try {
            path = documentPath(identifier.getUri());
        } catch (final IllegalArgumentException exception) {
            log("Ignoring change for unsupported document URI: " + exception.getMessage());
            return;
        }
        synchronized (lock) {
            final var open = openDocuments.get(path);
            if (open == null) return;
            // Bundled library sources are read-only previews; accepting edits would desynchronize
            // the preview from the compiler's bundled unit.
            if (!isProjectSource(path)) return;
            final var nextVersion = identifier.getVersion();
            if (nextVersion == null || nextVersion <= open.version()) return;
            var text = open.text();
            for (final var change : params.getContentChanges()) {
                text = applyChange(text, change);
            }
            openDocuments.put(path, new OpenDocument(nextVersion, text, identifier.getUri()));
            scheduleAnalysis();
        }
    }

    @Override
    public void didClose(final DidCloseTextDocumentParams params) {
        final Path path;
        try {
            path = documentPath(params.getTextDocument().getUri());
        } catch (final IllegalArgumentException exception) {
            log("Ignoring close for unsupported document URI: " + exception.getMessage());
            return;
        }
        final var uri = params.getTextDocument().getUri();
        synchronized (lock) {
            openDocuments.remove(path);
            scheduleAnalysis();
        }
        final var languageClient = client;
        if (languageClient != null) {
            languageClient.publishDiagnostics(new PublishDiagnosticsParams(uri, List.of()));
        }
    }

    @Override
    public void didSave(final DidSaveTextDocumentParams params) {
        try {
            final var path = documentPath(params.getTextDocument().getUri());
            synchronized (lock) {
                if (openDocuments.containsKey(path)) scheduleAnalysis();
            }
        } catch (final IllegalArgumentException exception) {
            log("Ignoring save for unsupported document URI: " + exception.getMessage());
        }
    }

    @Override
    public CompletableFuture<Either<List<CompletionItem>, CompletionList>> completion(final CompletionParams params) {
        return withSnapshot(
                params.getTextDocument().getUri(),
                snapshot -> {
                    final var path = documentPath(params.getTextDocument().getUri());
                    return Either.forRight(LspFeatures.completion(snapshot, path, params.getPosition()));
                },
                Either.forRight(new CompletionList(false, List.of())));
    }

    @Override
    public CompletableFuture<Hover> hover(final HoverParams params) {
        return withSnapshot(
                params.getTextDocument().getUri(),
                snapshot -> {
                    final var path = documentPath(params.getTextDocument().getUri());
                    return LspFeatures.hover(snapshot, path, params);
                },
                null);
    }

    @Override
    public CompletableFuture<SignatureHelp> signatureHelp(final SignatureHelpParams params) {
        return withSnapshot(
                params.getTextDocument().getUri(),
                snapshot -> {
                    final var path = documentPath(params.getTextDocument().getUri());
                    return LspFeatures.signatureHelp(snapshot, path, params);
                },
                null);
    }

    @Override
    public CompletableFuture<Either<List<? extends Location>, List<? extends org.eclipse.lsp4j.LocationLink>>>
            definition(final DefinitionParams params) {
        return withSnapshot(
                params.getTextDocument().getUri(),
                snapshot -> {
                    final var path = documentPath(params.getTextDocument().getUri());
                    return LspFeatures.definition(snapshot, path, params);
                },
                Either.forLeft(List.of()));
    }

    @Override
    public CompletableFuture<List<Either<Command, CodeAction>>> codeAction(final CodeActionParams params) {
        if (params.getContext() == null) return CompletableFuture.completedFuture(List.of());
        final var uri = params.getTextDocument().getUri();
        return withSnapshot(
                uri,
                snapshot -> {
                    final var path = documentPath(uri);
                    synchronized (lock) {
                        final var document = openDocuments.get(path);
                        final var text = snapshot.sourceText().get(path);
                        if (document == null || text == null || !text.equals(document.text())) return List.of();
                        return codeActions(
                                snapshot,
                                path,
                                document,
                                params.getContext().getDiagnostics(),
                                params.getContext().getOnly());
                    }
                },
                List.of());
    }

    private List<Either<Command, CodeAction>> codeActions(
            final ProjectAnalysisWorkspace.Snapshot snapshot,
            final Path path,
            final OpenDocument document,
            final List<org.eclipse.lsp4j.Diagnostic> requestedDiagnostics,
            final List<String> only) {
        if (requestedDiagnostics == null || requestedDiagnostics.isEmpty()) return List.of();
        if (only != null && !only.isEmpty() && only.stream().noneMatch(kind -> "quickfix".equals(kind))) {
            return List.of();
        }
        final var text = snapshot.sourceText().get(path);
        final var actions = new java.util.ArrayList<Either<Command, CodeAction>>();
        for (final var diagnostic : snapshot.diagnostics().getOrDefault(path, List.of())) {
            final var lspDiagnostic = toLspDiagnostic(snapshot, diagnostic, text);
            if (!requestedDiagnostics.stream().anyMatch(requested -> sameDiagnostic(requested, lspDiagnostic))) {
                continue;
            }
            final var preferred = diagnostic.preferredSuggestion().orElse(null);
            for (final var suggestion : diagnostic.suggestions()) {
                if (!suggestion.isApplicable(text.length())) continue;
                try {
                    final var edits = new java.util.ArrayList<
                            Either<org.eclipse.lsp4j.TextEdit, org.eclipse.lsp4j.SnippetTextEdit>>();
                    for (final var structuredEdit : suggestion.edits()) {
                        edits.add(Either.forLeft(insertionEdit(
                                text,
                                structuredEdit.span().start().offset(),
                                structuredEdit.span().end().offset(),
                                structuredEdit.replacement())));
                    }
                    final var workspaceEdit = new WorkspaceEdit();
                    workspaceEdit.setDocumentChanges(List.of(Either.forLeft(new TextDocumentEdit(
                            new VersionedTextDocumentIdentifier(document.uri(), document.version()),
                            List.copyOf(edits)))));
                    final var action = new CodeAction(suggestion.title());
                    action.setKind(CodeActionKind.QuickFix);
                    action.setDiagnostics(List.of(lspDiagnostic));
                    action.setIsPreferred(suggestion.equals(preferred));
                    action.setEdit(workspaceEdit);
                    actions.add(Either.forRight(action));
                } catch (final RuntimeException invalidEdit) {
                    // A stale or invalid suggestion is dropped; the request still succeeds.
                }
            }
        }
        return List.copyOf(actions);
    }

    private static boolean sameDiagnostic(
            final org.eclipse.lsp4j.Diagnostic requested, final org.eclipse.lsp4j.Diagnostic available) {
        return requested.getCode() != null
                && requested.getCode().isLeft()
                && available.getCode() != null
                && available.getCode().isLeft()
                && requested.getCode().getLeft().equals(available.getCode().getLeft())
                && Objects.equals(requested.getRange(), available.getRange());
    }

    private static TextEdit insertionEdit(
            final String source, final int startOffset, final int endOffset, final String replacement) {
        if (startOffset != endOffset) {
            return new TextEdit(DocumentCoordinates.rangeAt(source, startOffset, endOffset), replacement);
        }
        if (!replacement.contains("\n")) {
            return new TextEdit(DocumentCoordinates.rangeAt(source, startOffset, endOffset), replacement);
        }
        final var lineStart = source.lastIndexOf('\n', Math.max(-1, startOffset - 1)) + 1;
        final var closingIndent = source.substring(lineStart, startOffset);
        final var newline = source.contains("\r\n") ? "\r\n" : "\n";
        if (closingIndent.chars().allMatch(Character::isWhitespace)) {
            final var memberIndent = closingIndent + "    ";
            final var inserted = indentLines(replacement, memberIndent, newline) + newline + closingIndent;
            return new TextEdit(DocumentCoordinates.rangeAt(source, lineStart, startOffset), inserted);
        }
        final var inserted = newline + indentLines(replacement, "    ", newline) + newline;
        return new TextEdit(DocumentCoordinates.rangeAt(source, startOffset, endOffset), inserted);
    }

    private static String indentLines(final String text, final String indent, final String newline) {
        return java.util.Arrays.stream(text.split("\\n", -1))
                .map(line -> indent + line)
                .collect(java.util.stream.Collectors.joining(newline));
    }

    private <T> CompletableFuture<T> withSnapshot(
            final String uri, final SnapshotOperation<T> operation, final T empty) {
        final Path path;
        try {
            path = documentPath(uri);
        } catch (final IllegalArgumentException exception) {
            return CompletableFuture.completedFuture(empty);
        }
        final var analysis = analysisForCurrentRevision();
        final var response = new CompletableFuture<T>();
        analysis.whenComplete((result, failure) -> {
            if (failure != null) {
                final var cause = failure.getCause() == null ? failure : failure.getCause();
                if (cause instanceof CancellationException) {
                    response.cancel(false);
                } else {
                    log("Project analysis failed: " + cause.getMessage());
                    response.complete(empty);
                }
                return;
            }
            if (result.revision() != revision.get() || !isOpen(path)) {
                response.complete(empty);
                return;
            }
            try {
                response.complete(operation.apply(result.snapshot()));
            } catch (final RuntimeException | Error exception) {
                response.completeExceptionally(exception);
            }
        });
        return response;
    }

    private CompletableFuture<RevisionSnapshot> scheduleAnalysis() {
        final long requestedRevision;
        synchronized (lock) {
            requestedRevision = revision.incrementAndGet();
            return startAnalysis(requestedRevision);
        }
    }

    private CompletableFuture<RevisionSnapshot> analysisForCurrentRevision() {
        synchronized (lock) {
            final var requestedRevision = revision.get();
            final var current = currentAnalysis;
            if (current != null && currentAnalysisRevision == requestedRevision) {
                return current;
            }
            return startAnalysis(requestedRevision);
        }
    }

    private CompletableFuture<RevisionSnapshot> startAnalysis(final long requestedRevision) {
        cancelCurrentAnalysis();
        final Map<Path, ProjectAnalysisWorkspace.Overlay> overlays;
        final Map<Path, OpenDocument> analyzedDocuments;
        final var copy = new HashMap<Path, ProjectAnalysisWorkspace.Overlay>();
        final var documentCopy = new HashMap<Path, OpenDocument>();
        openDocuments.forEach((path, document) -> {
            copy.put(path, new ProjectAnalysisWorkspace.Overlay(document.version(), document.text()));
            documentCopy.put(path, document);
        });
        overlays = Map.copyOf(copy);
        analyzedDocuments = Map.copyOf(documentCopy);
        final var future = new CompletableFuture<RevisionSnapshot>();
        final var task = new FutureTask<Void>(() -> {
            try {
                future.complete(
                        new RevisionSnapshot(requestedRevision, workspace.analyze(overlays), analyzedDocuments));
            } catch (final IOException | RuntimeException | Error exception) {
                future.completeExceptionally(exception);
                throw exception;
            }
            return null;
        });
        currentAnalysis = future;
        currentAnalysisTask = task;
        currentAnalysisRevision = requestedRevision;
        future.whenComplete((result, failure) -> {
            if (failure != null) {
                if (requestedRevision == revision.get()) {
                    final var cause = failure.getCause() == null ? failure : failure.getCause();
                    log("Project analysis failed: " + cause.getMessage());
                }
            } else if (requestedRevision == revision.get()) {
                publishDiagnostics(result.snapshot(), result.documents());
            }
        });
        analysisExecutor.execute(task);
        return future;
    }

    private void cancelCurrentAnalysis() {
        final var previous = currentAnalysis;
        if (previous == null) return;
        previous.cancel(true);
        final var task = currentAnalysisTask;
        if (task != null) task.cancel(true);
    }

    private void publishDiagnostics(
            final ProjectAnalysisWorkspace.Snapshot snapshot, final Map<Path, OpenDocument> analyzedDocuments) {
        final var languageClient = client;
        if (languageClient == null) return;
        for (final var diagnostic : snapshot.unassociatedDiagnostics()) {
            final var message =
                    diagnostic.code() + ": " + diagnostic.primarySpan().sourcePath() + ": " + diagnostic.message();
            if (reportedUnassociatedDiagnostics.add(message)) log("Project analysis: " + message);
        }
        for (final var entry : analyzedDocuments.entrySet()) {
            final var path = entry.getKey();
            final var analyzed = entry.getValue();
            final OpenDocument current;
            synchronized (lock) {
                current = openDocuments.get(path);
            }
            if (current == null || current.version() != analyzed.version()) continue;
            final var text = snapshot.sourceText().get(path);
            if (text == null) continue;
            final var diagnostics = snapshot.diagnostics().getOrDefault(path, List.of()).stream()
                    .map(diagnostic -> toLspDiagnostic(snapshot, diagnostic, text))
                    .toList();
            languageClient.publishDiagnostics(
                    new PublishDiagnosticsParams(analyzed.uri(), diagnostics, analyzed.version()));
        }
    }

    private static org.eclipse.lsp4j.Diagnostic toLspDiagnostic(
            final ProjectAnalysisWorkspace.Snapshot snapshot, final Diagnostic diagnostic, final String text) {
        final var record = DiagnosticRecord.of(diagnostic);
        final var span = record.primarySpan();
        final var start = span.start().offset();
        final var end = span.end().offset();
        final Range range;
        if (start != null && end != null) {
            range = DocumentCoordinates.rangeAt(text, start, end);
        } else {
            range = new Range(
                    new Position(
                            span.start().line() - 1,
                            Math.max(0, Objects.requireNonNullElse(span.start().column(), 1) - 1)),
                    new Position(
                            span.end().line() - 1,
                            Math.max(0, Objects.requireNonNullElse(span.end().column(), 1) - 1)));
        }
        final var result = new org.eclipse.lsp4j.Diagnostic(range, record.message());
        result.setCode(record.code().value());
        result.setSource("zeron");
        result.setSeverity(
                switch (record.severity()) {
                    case ERROR -> org.eclipse.lsp4j.DiagnosticSeverity.Error;
                    case WARNING -> org.eclipse.lsp4j.DiagnosticSeverity.Warning;
                    case INFO -> org.eclipse.lsp4j.DiagnosticSeverity.Information;
                });
        final var relatedInformation = new java.util.ArrayList<DiagnosticRelatedInformation>();
        for (final var related : record.related()) {
            final var relatedSpan = related.span();
            final var relatedPath = snapshot.filesByCompilerPath().get(relatedSpan.sourcePath());
            if (relatedPath == null) continue;
            final var relatedText = snapshot.sourceText().get(relatedPath);
            if (relatedText == null) continue;
            final var relatedRange = DocumentCoordinates.rangeAt(
                    relatedText,
                    Objects.requireNonNull(relatedSpan.start().offset()),
                    Objects.requireNonNull(relatedSpan.end().offset()));
            relatedInformation.add(new DiagnosticRelatedInformation(
                    new Location(relatedPath.toUri().toString(), relatedRange), related.label()));
        }
        if (!relatedInformation.isEmpty()) result.setRelatedInformation(relatedInformation);
        return result;
    }

    private static String applyChange(final String source, final TextDocumentContentChangeEvent change) {
        final var range = change.getRange();
        if (range == null) return change.getText();
        final var start = DocumentCoordinates.offsetAt(source, range.getStart());
        final var end = DocumentCoordinates.offsetAt(source, range.getEnd());
        if (end < start) throw new IllegalArgumentException("Text change range end precedes start.");
        return source.substring(0, start) + change.getText() + source.substring(end);
    }

    private Path documentPath(final String uri) {
        final var parsed = URI.create(uri);
        if (!"file".equalsIgnoreCase(parsed.getScheme())) {
            throw new IllegalArgumentException("Only file URIs are supported: " + uri);
        }
        return Path.of(parsed).toAbsolutePath().normalize();
    }

    private boolean isProjectSource(final Path path) {
        return path.getFileName() != null
                && path.getFileName().toString().endsWith(".zn")
                && workspace.sourceRoots().stream().anyMatch(path::startsWith);
    }

    private boolean isOpen(final Path path) {
        synchronized (lock) {
            return openDocuments.containsKey(path);
        }
    }

    private void log(final String message) {
        final var languageClient = client;
        if (languageClient != null) {
            languageClient.logMessage(new MessageParams(MessageType.Error, message));
        } else {
            System.err.println(message);
        }
    }

    @Override
    public void close() {
        cancelCurrentAnalysis();
        analysisExecutor.shutdownNow();
    }

    @FunctionalInterface
    private interface SnapshotOperation<T> {
        T apply(ProjectAnalysisWorkspace.Snapshot snapshot);
    }
}
