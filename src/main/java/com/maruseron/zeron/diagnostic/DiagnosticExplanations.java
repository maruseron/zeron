package com.maruseron.zeron.diagnostic;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/// ZEP-0241: loads bundled diagnostic explanations once per code and derives the stable one-line
/// summary and related-code list used by diagnostics and `zeron explain --json`.
public final class DiagnosticExplanations {
    private static final Pattern CODE = Pattern.compile("ZR[0-9]{4}");
    private static final ConcurrentHashMap<DiagnosticCode, Optional<Explanation>> CACHE = new ConcurrentHashMap<>();

    public record Explanation(
            DiagnosticCode code, String title, String summary, String body, List<String> relatedCodes) {
        public Explanation {
            Objects.requireNonNull(code);
            Objects.requireNonNull(title);
            Objects.requireNonNull(summary);
            Objects.requireNonNull(body);
            relatedCodes = List.copyOf(relatedCodes);
        }
    }

    private DiagnosticExplanations() {}

    public static Optional<Explanation> find(final DiagnosticCode code) {
        Objects.requireNonNull(code);
        return CACHE.computeIfAbsent(code, DiagnosticExplanations::load);
    }

    public static Optional<String> summary(final DiagnosticCode code) {
        return find(code).map(Explanation::summary);
    }

    private static Optional<Explanation> load(final DiagnosticCode code) {
        final var entry = DiagnosticCatalog.find(code);
        if (entry.isEmpty()) return Optional.empty();
        final var catalogEntry = entry.get();
        try (final var resource =
                DiagnosticExplanations.class.getClassLoader().getResourceAsStream(catalogEntry.explanationResource())) {
            if (resource == null) return Optional.empty();
            final var markdown = new String(resource.readAllBytes(), StandardCharsets.UTF_8);
            final var body = formatPlainMarkdown(markdown);
            return Optional.of(new Explanation(
                    catalogEntry.code(),
                    catalogEntry.title(),
                    summaryFromMarkdown(markdown),
                    body,
                    relatedCodes(markdown, code)));
        } catch (final IOException exception) {
            return Optional.empty();
        }
    }

    static String summaryFromMarkdown(final String markdown) {
        final var paragraph = new StringBuilder();
        var started = false;
        for (final var rawLine :
                markdown.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1)) {
            final var line = rawLine.trim();
            if (!started) {
                if (line.isEmpty() || line.startsWith("#")) continue;
                started = true;
            } else if (line.isEmpty() || line.startsWith("#")) {
                if (!paragraph.isEmpty()) break;
                continue;
            }
            if (line.startsWith("```")) {
                if (!paragraph.isEmpty()) break;
                continue;
            }
            if (!paragraph.isEmpty()) paragraph.append(' ');
            paragraph.append(line);
        }
        return stripInlineMarkdown(paragraph.toString()).replaceAll("\\s+", " ").trim();
    }

    private static List<String> relatedCodes(final String markdown, final DiagnosticCode own) {
        final Set<String> codes = new LinkedHashSet<>();
        final var matcher = CODE.matcher(markdown);
        while (matcher.find()) {
            final var value = matcher.group();
            if (value.equals(own.value())) continue;
            final var code = new DiagnosticCode(value);
            if (DiagnosticCatalog.find(code).isPresent()) codes.add(value);
        }
        return new ArrayList<>(codes);
    }

    private static String stripInlineMarkdown(final String text) {
        return text.replaceAll("`([^`]+)`", "$1")
                .replaceAll("\\*\\*(.+?)\\*\\*", "$1")
                .replaceAll("\\*(.+?)\\*", "$1")
                .replaceAll("\\[([^\\]]+)]\\(([^)]+)\\)", "$1");
    }

    public static String formatPlainMarkdown(final String markdown) {
        Objects.requireNonNull(markdown);
        final var output = new StringBuilder();
        final var paragraph = new StringBuilder();
        final var codeBlock = new ArrayList<String>();
        var inCodeBlock = false;
        for (final var line : markdown.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1)) {
            if (line.startsWith("```")) {
                if (inCodeBlock) {
                    appendPlainCodeBlock(output, codeBlock);
                    codeBlock.clear();
                    inCodeBlock = false;
                } else {
                    appendPlainParagraph(output, paragraph);
                    inCodeBlock = true;
                }
                continue;
            }
            if (inCodeBlock) {
                codeBlock.add(line);
            } else if (line.startsWith("# ")) {
                appendPlainParagraph(output, paragraph);
                output.append(line.substring(2).replaceFirst("^Error code\\s+", ""))
                        .append(System.lineSeparator());
            } else if (line.startsWith("## ")) {
                appendPlainParagraph(output, paragraph);
                appendPlainBlankLine(output);
                output.append(line.substring(3).replaceAll("[*_`]", ""))
                        .append(':')
                        .append(System.lineSeparator());
            } else if (line.isBlank()) {
                appendPlainParagraph(output, paragraph);
            } else {
                if (!paragraph.isEmpty()) paragraph.append(' ');
                paragraph.append(line.trim());
            }
        }
        appendPlainParagraph(output, paragraph);
        if (inCodeBlock) appendPlainCodeBlock(output, codeBlock);
        return output.toString();
    }

    private static void appendPlainParagraph(final StringBuilder output, final StringBuilder paragraph) {
        if (paragraph.isEmpty()) return;
        appendPlainBlankLine(output);
        final var text = stripInlineMarkdownWithUrls(paragraph.toString());
        var lineLength = 0;
        for (final var word : text.split("\\s+")) {
            if (word.isEmpty()) continue;
            if (lineLength > 0 && lineLength + word.length() + 1 > 80) {
                output.append(System.lineSeparator());
                lineLength = 0;
            }
            if (lineLength > 0) {
                output.append(' ');
                lineLength++;
            }
            output.append(word);
            lineLength += word.length();
        }
        output.append(System.lineSeparator());
        paragraph.setLength(0);
    }

    private static void appendPlainCodeBlock(final StringBuilder output, final ArrayList<String> lines) {
        while (!lines.isEmpty() && lines.getLast().isBlank()) lines.removeLast();
        if (lines.isEmpty()) return;
        appendPlainBlankLine(output);
        for (final var line : lines) {
            output.append(line.isEmpty() ? "" : "    " + line).append(System.lineSeparator());
        }
    }

    private static void appendPlainBlankLine(final StringBuilder output) {
        final var lineSeparator = System.lineSeparator();
        if (!output.isEmpty()
                && (output.length() < lineSeparator.length() * 2
                        || !output.substring(output.length() - lineSeparator.length() * 2)
                                .equals(lineSeparator + lineSeparator))) {
            output.append(System.lineSeparator());
        }
    }

    private static String stripInlineMarkdownWithUrls(final String text) {
        return text.replaceAll("`([^`]+)`", "$1")
                .replaceAll("\\*\\*(.+?)\\*\\*", "$1")
                .replaceAll("\\*(.+?)\\*", "$1")
                .replaceAll("\\[([^\\]]+)]\\(([^)]+)\\)", "$1 ($2)");
    }
}
