package com.maruseron.zeron.repl;

import com.maruseron.zeron.diagnostic.Diagnostic;
import com.maruseron.zeron.diagnostic.DiagnosticEdit;
import com.maruseron.zeron.diagnostic.DiagnosticLabel;
import com.maruseron.zeron.diagnostic.DiagnosticSuggestion;
import com.maruseron.zeron.diagnostic.SourcePosition;
import com.maruseron.zeron.diagnostic.SourceSpan;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeFormatter;

import java.util.ArrayList;
import java.util.List;

/// Wraps one REPL submission in generated scaffolding and records which generated lines carry
/// user text. Diagnostics are mapped back to the user block by region, so provenance is decided
/// where the submission is built rather than inferred from file names or message text.
final class ReplSubmission {
    enum Origin {
        USER,
        GENERATED,
        LIBRARY
    }

    record Region(int generatedStartLine, int generatedEndLine, int userStartLine) {
        boolean contains(final int generatedLine) {
            return generatedLine >= generatedStartLine && generatedLine <= generatedEndLine;
        }

        int mapLine(final int generatedLine) {
            return userStartLine + (generatedLine - generatedStartLine);
        }
    }

    record MappedDiagnostic(Diagnostic diagnostic, Origin origin) {}

    record Parameter(String name, TypeDescriptor type, boolean mutable) {}

    final String sourcePath;
    final String userSourcePath;
    final String source;
    final boolean declaration;
    final String declaredName;
    final String functionName;
    final String resultName;
    final String boxedResultName;
    final List<String> boxedBindingNames;
    final String boxedNewBindingName;

    private final List<Region> regions;
    private final List<String> userLines;

    private ReplSubmission(
            final String sourcePath,
            final String source,
            final boolean declaration,
            final String declaredName,
            final String functionName,
            final String resultName,
            final String boxedResultName,
            final List<String> boxedBindingNames,
            final String boxedNewBindingName,
            final List<Region> regions,
            final List<String> userLines) {
        this.sourcePath = sourcePath;
        this.userSourcePath = sourcePath + "#user";
        this.source = source;
        this.declaration = declaration;
        this.declaredName = declaredName;
        this.functionName = functionName;
        this.resultName = resultName;
        this.boxedResultName = boxedResultName;
        this.boxedBindingNames = List.copyOf(boxedBindingNames);
        this.boxedNewBindingName = boxedNewBindingName;
        this.regions = List.copyOf(regions);
        this.userLines = List.copyOf(userLines);
    }

    static ReplSubmission build(
            final String input,
            final boolean declaration,
            final boolean redefinition,
            final String declaredName,
            final List<String> imports,
            final List<String> declarations,
            final List<Parameter> bindings,
            final String className,
            final int submissionId) {
        final var sourcePath = className + ".zn";
        final var functionName = "zeronReplEval";
        final var resultName = "zeronReplResult" + submissionId;
        final var boxedResultName = "zeronReplBoxedResult" + submissionId;
        final var writer = new LineWriter();

        for (final var importDeclaration : imports) writer.generatedBlock(importDeclaration);
        for (final var declarationSource : declarations) writer.generatedBlock(declarationSource);
        final var parameters = new StringBuilder();
        for (var index = 0; index < bindings.size(); index++) {
            if (index > 0) parameters.append(", ");
            final var binding = bindings.get(index);
            parameters.append("zeronReplInput").append(index).append(": ").append(TypeFormatter.format(binding.type()));
        }
        writer.generated("fn " + functionName + "(" + parameters + "): Array<Any?> {");
        for (var index = 0; index < bindings.size(); index++) {
            final var binding = bindings.get(index);
            writer.generated("let " + (binding.mutable() ? "mut " : "") + binding.name()
                    + ": " + TypeFormatter.format(binding.type())
                    + " = zeronReplInput" + index + ";");
        }
        if (declaration) {
            var block = input;
            if (!block.stripTrailing().endsWith(";")) block += ";";
            if (redefinition) {
                // The old binding stays in the outer wrapper scope; the new declaration lives in
                // a lambda body so its initializer can still read the previous value.
                writer.generated("let " + resultName + " = (() -> {");
                writer.user(block);
                writer.generated("return " + declaredName + ";");
                writer.generated("})();");
            } else {
                writer.user(block);
                writer.generated("let " + resultName + " = " + declaredName + ";");
            }
        } else {
            final var expression = input.stripTrailing();
            final var withoutTerminator = expression.endsWith(";")
                    ? expression.substring(0, expression.length() - 1).stripTrailing()
                    : expression;
            writer.generated("let " + resultName + " = (");
            writer.user(withoutTerminator);
            writer.generated(");");
        }
        writer.generated("let " + boxedResultName + ": Any? = " + resultName + ";");
        final var boxedBindingNames = new ArrayList<String>();
        for (var index = 0; index < bindings.size(); index++) {
            final var boxed = "zeronReplBoxedBinding" + submissionId + "_" + index;
            writer.generated("let " + boxed + ": Any? = " + bindings.get(index).name() + ";");
            boxedBindingNames.add(boxed);
        }
        final String boxedNewBindingName;
        if (declaredName != null) {
            boxedNewBindingName = "zeronReplBoxedNewBinding" + submissionId;
            writer.generated("let " + boxedNewBindingName + ": Any? = " + declaredName + ";");
        } else {
            boxedNewBindingName = null;
        }
        final var returned = new StringBuilder("return [").append(boxedResultName);
        for (final var boxed : boxedBindingNames) returned.append(", ").append(boxed);
        if (boxedNewBindingName != null) returned.append(", ").append(boxedNewBindingName);
        writer.generated(returned.append("];").toString());
        writer.generated("}");

        return new ReplSubmission(
                sourcePath,
                writer.source(),
                declaration,
                declaredName,
                functionName,
                resultName,
                boxedResultName,
                boxedBindingNames,
                boxedNewBindingName,
                writer.regions(),
                writer.userLines());
    }

    /// Maps a diagnostic into user coordinates. Diagnostics on the generated wrapper keep the
    /// submission path and are tagged `GENERATED`; diagnostics from another compiled unit are
    /// `LIBRARY`; diagnostics inside the user block are rewritten to the user path.
    MappedDiagnostic map(final Diagnostic diagnostic) {
        final var span = diagnostic.primarySpan();
        if (span.sourcePath() == null || !span.sourcePath().equals(sourcePath)) {
            return new MappedDiagnostic(diagnostic, Origin.LIBRARY);
        }
        final var region = regionAt(span.start().line());
        if (region == null) return new MappedDiagnostic(diagnostic, Origin.GENERATED);

        final var labels = diagnostic.labels().stream()
                .map(label -> new DiagnosticLabel(mapSpan(label.span()), label.message()))
                .toList();
        final var suggestions = diagnostic.suggestions().stream()
                .map(suggestion -> mapSuggestion(suggestion))
                .toList();
        return new MappedDiagnostic(
                new Diagnostic(
                        diagnostic.code(),
                        diagnostic.severity(),
                        diagnostic.message(),
                        mapSpan(span),
                        labels,
                        diagnostic.notes(),
                        diagnostic.helps(),
                        suggestions),
                Origin.USER);
    }

    String userLine(final int lineNumber) {
        if (lineNumber < 1 || lineNumber > userLines.size()) return null;
        return userLines.get(lineNumber - 1);
    }

    String userSource() {
        return String.join("\n", userLines);
    }

    private Region regionAt(final int generatedLine) {
        for (final var region : regions) {
            if (region.contains(generatedLine)) return region;
        }
        return null;
    }

    private SourceSpan mapSpan(final SourceSpan span) {
        if (span.sourcePath() == null || !span.sourcePath().equals(sourcePath)) return span;
        final var region = regionAt(span.start().line());
        if (region == null) return span;
        final var startLine = region.mapLine(span.start().line());
        final var clampedEnd = Math.min(span.end().line(), region.generatedEndLine());
        final var endLine = Math.max(startLine, region.mapLine(clampedEnd));
        final var endColumn = endLine == startLine ? span.end().column() : null;
        return new SourceSpan(
                userSourcePath,
                new SourcePosition(startLine, span.start().column(), null),
                new SourcePosition(endLine, endColumn, null));
    }

    private DiagnosticSuggestion mapSuggestion(final DiagnosticSuggestion suggestion) {
        final var edits = suggestion.edits().stream()
                .map(edit -> new DiagnosticEdit(mapSpan(edit.span()), edit.replacement()))
                .toList();
        return new DiagnosticSuggestion(suggestion.title(), suggestion.rationale(), edits, suggestion.applicability());
    }

    private static final class LineWriter {
        private final StringBuilder source = new StringBuilder();
        private final List<String> userLines = new ArrayList<>();
        private final List<Region> regions = new ArrayList<>();
        private int line = 1;

        void generated(final String text) {
            source.append(text).append('\n');
            line++;
        }

        void generatedBlock(final String text) {
            final var lines = text.lines().toList();
            if (lines.isEmpty()) return;
            for (final var blockLine : lines) {
                source.append(blockLine).append('\n');
                line++;
            }
        }

        void user(final String text) {
            final var lines = text.lines().toList();
            final var generatedStart = line;
            final var userStart = userLines.size() + 1;
            if (lines.isEmpty()) {
                source.append('\n');
                userLines.add("");
                line++;
            } else {
                for (final var textLine : lines) {
                    source.append(textLine).append('\n');
                    userLines.add(textLine);
                    line++;
                }
            }
            regions.add(new Region(generatedStart, line - 1, userStart));
        }

        String source() {
            return source.toString();
        }

        List<Region> regions() {
            return regions;
        }

        List<String> userLines() {
            return userLines;
        }
    }
}
