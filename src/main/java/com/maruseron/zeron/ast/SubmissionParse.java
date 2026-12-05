package com.maruseron.zeron.ast;

import com.maruseron.zeron.diagnostic.Diagnostic;
import com.maruseron.zeron.diagnostic.SourcePosition;
import com.maruseron.zeron.diagnostic.SourceSpan;
import com.maruseron.zeron.scan.Scanner;
import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.scan.TokenType;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;

/// Parser-owned completeness for one REPL submission. The parser is the authority: a submission
/// is incomplete only when the reported error is at the end of the input, and malformed when a
/// closer does not match. Unit boundaries are collected by the same parse pass.
public record SubmissionParse(ParseResult parse,
                              SubmissionCompleteness completeness,
                              String expectedConstruct,
                              List<ParsedUnit> units) {
    public SubmissionParse {
        Objects.requireNonNull(parse);
        Objects.requireNonNull(completeness);
        expectedConstruct = expectedConstruct == null ? "" : expectedConstruct;
        units = List.copyOf(units);
    }

    public boolean complete() {
        return completeness == SubmissionCompleteness.COMPLETE;
    }

    public static SubmissionParse parse(final String source, final String sourcePath) {
        final var raw = scanRaw(source);
        var scan = Scanner.from(source, sourcePath).scanWithDiagnostics();
        final var parser = Parser.of(scan);
        var parsed = parser.parseCompilationUnitWithDiagnostics(sourcePath);
        var units = parser.parsedUnits();

        if (raw.completeness() != null) {
            return new SubmissionParse(parsed, raw.completeness(), raw.expectedConstruct(), units);
        }
        final var segments = TopLevelSnippets.split(source);
        if (segments.size() > 1 && segments.stream()
                .filter(segment -> !segment.isBlank())
                .allMatch(segment -> parse(segment, sourcePath).complete())) {
            // A paste of complete top-level snippets is complete even when the compilation-unit
            // grammar rejects a bare expression after a declaration; the REPL splits it before
            // evaluation.
            return new SubmissionParse(parsed, SubmissionCompleteness.COMPLETE, "", units);
        }
        if (!scan.diagnostics().isEmpty()) {
            return new SubmissionParse(parsed, SubmissionCompleteness.MALFORMED,
                    scan.diagnostics().getFirst().message(), units);
        }
        if (units.isEmpty() && onlyMissingSemicolon(parsed.diagnostics())) {
            // The REPL wrapper supplies a statement boundary, but the compilation-unit parser
            // discards a declaration that is missing its terminator. Parse the normalized form so
            // units and names survive for a submission such as `let answer = 40`.
            final var terminated = source + ";";
            scan = Scanner.from(terminated, sourcePath).scanWithDiagnostics();
            final var terminatedParser = Parser.of(scan);
            parsed = terminatedParser.parseCompilationUnitWithDiagnostics(sourcePath);
            units = terminatedParser.parsedUnits();
        }
        if (parsed.diagnostics().size() == 1
                && parsed.diagnostics().getFirst().code().value().equals("ZR1108")) {
            // The compilation-unit grammar has no bare expression statement. A REPL submission
            // that is not a declaration is parsed inside the same expression wrapper the
            // evaluator uses, so the parser remains the authority on both shape and continuation.
            return parseExpression(source, sourcePath);
        }
        if (parsed.diagnostics().isEmpty() || onlyMissingSemicolon(parsed.diagnostics())) {
            // A REPL submission does not need a trailing semicolon: the wrapper supplies the
            // statement boundary. Only a missing terminator is forgiven here; every other
            // expected-syntax error keeps its normal classification.
            return new SubmissionParse(parsed, SubmissionCompleteness.COMPLETE, "", units);
        }
        final var last = parsed.diagnostics().getLast();
        if (endsAtInput(last, scan.tokens())) {
            return new SubmissionParse(parsed, SubmissionCompleteness.INCOMPLETE,
                    last.message(), units);
        }
        return new SubmissionParse(parsed, SubmissionCompleteness.MALFORMED, last.message(), units);
    }

    private static SubmissionParse parseExpression(final String source,
                                                    final String sourcePath) {
        final var expression = stripTerminator(source);
        final var prefix = "fn __zeronSubmission(): Array<Any?> {\nlet __zeronSubmissionValue = (\n";
        final var suffix = "\n);\nreturn [__zeronSubmissionValue];\n}\n";
        final var wrapped = prefix + expression + suffix;
        final var scan = Scanner.from(wrapped, sourcePath).scanWithDiagnostics();
        final var parsed = Parser.of(scan).parseCompilationUnitWithDiagnostics(sourcePath);
        final var units = new ArrayList<ParsedUnit>();
        units.add(expressionUnit(expression, sourcePath));
        if (parsed.diagnostics().isEmpty()) {
            return new SubmissionParse(parsed, SubmissionCompleteness.COMPLETE, "", units);
        }
        final var last = parsed.diagnostics().getLast();
        final var userEnd = prefix.length() + expression.length();
        final var offset = last.primarySpan().start().offset();
        if (offset == null || offset >= userEnd) {
            return new SubmissionParse(parsed, SubmissionCompleteness.INCOMPLETE,
                    last.message(), units);
        }
        return new SubmissionParse(parsed, SubmissionCompleteness.MALFORMED, last.message(), units);
    }

    private static String stripTerminator(final String source) {
        final var stripped = source.stripTrailing();
        return stripped.endsWith(";")
                ? stripped.substring(0, stripped.length() - 1).stripTrailing()
                : stripped;
    }

    private static boolean onlyMissingSemicolon(final List<Diagnostic> diagnostics) {
        return !diagnostics.isEmpty()
                && diagnostics.stream()
                        .allMatch(diagnostic -> diagnostic.message().startsWith("Expect ';'"));
    }

    private static ParsedUnit expressionUnit(final String source, final String sourcePath) {
        final var lines = source.lines().toList();
        final var lineCount = Math.max(1, lines.size());
        final var lastLine = lines.isEmpty() ? "" : lines.getLast();
        return new ParsedUnit(UnitKind.EXPRESSION,
                new SourceSpan(sourcePath,
                        new SourcePosition(1, 1, 0),
                        new SourcePosition(lineCount, lastLine.length() + 1, source.length())),
                List.of());
    }

    private static boolean endsAtInput(final Diagnostic diagnostic, final List<Token> tokens) {
        final var span = diagnostic.primarySpan();
        final var lastToken = tokens.stream()
                .filter(token -> token.type() != TokenType.EOF && !token.type().isComment())
                .reduce((_, second) -> second);
        if (lastToken.isEmpty()) return true;
        final var diagnosticOffset = span.start().offset();
        final var lastOffset = lastToken.get().span().end().offset();
        if (diagnosticOffset != null && lastOffset != null) return diagnosticOffset >= lastOffset;
        return span.start().line() >= lastToken.get().span().end().line();
    }

    private record RawScan(SubmissionCompleteness completeness, String expectedConstruct) {}

    /// A lexical pass over the raw text, independent of the recovering parser. It only reports
    /// shapes the parser cannot resolve without more text, plus unmatched closers, which are
    /// definite errors rather than prompts for continuation.
    private static RawScan scanRaw(final String source) {
        final Deque<Character> delimiters = new ArrayDeque<>();
        var inString = false;
        var inChar = false;
        var inBlockComment = false;
        for (var index = 0; index < source.length(); index++) {
            final var character = source.charAt(index);
            final var next = index + 1 < source.length() ? source.charAt(index + 1) : '\0';
            if (inString) {
                if (character == '\\') {
                    index++;
                } else if (character == '"') {
                    inString = false;
                }
                continue;
            }
            if (inChar) {
                if (character == '\\') {
                    index++;
                } else if (character == '\'') {
                    inChar = false;
                }
                continue;
            }
            if (inBlockComment) {
                if (character == '*' && next == '/') {
                    inBlockComment = false;
                    index++;
                }
                continue;
            }
            if (character == '"') {
                inString = true;
            } else if (character == '\'') {
                inChar = true;
            } else if (character == '/' && next == '/') {
                while (index < source.length() && source.charAt(index) != '\n') index++;
            } else if (character == '/' && next == '*') {
                inBlockComment = true;
                index++;
            } else if (character == '(' || character == '{' || character == '[') {
                delimiters.push(character);
            } else if (character == ')' || character == '}' || character == ']') {
                if (delimiters.isEmpty() || !matches(delimiters.peek(), character)) {
                    return new RawScan(SubmissionCompleteness.MALFORMED,
                            "unmatched '" + character + "'");
                }
                delimiters.pop();
            }
        }
        if (inString) {
            return new RawScan(SubmissionCompleteness.INCOMPLETE, "closing '\"'");
        }
        if (inChar) {
            return new RawScan(SubmissionCompleteness.INCOMPLETE, "closing '\''");
        }
        if (inBlockComment) {
            return new RawScan(SubmissionCompleteness.INCOMPLETE, "closing '*/'");
        }
        if (!delimiters.isEmpty()) {
            return new RawScan(SubmissionCompleteness.INCOMPLETE,
                    "closing '" + matching(delimiters.peek()) + "'");
        }
        return new RawScan(null, "");
    }

    private static boolean matches(final char opening, final char closing) {
        return opening == '(' && closing == ')'
                || opening == '{' && closing == '}'
                || opening == '[' && closing == ']';
    }

    private static char matching(final char opening) {
        return switch (opening) {
            case '(' -> ')';
            case '{' -> '}';
            default -> ']';
        };
    }
}
