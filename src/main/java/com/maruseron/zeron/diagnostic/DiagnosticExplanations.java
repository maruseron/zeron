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
    private static final ConcurrentHashMap<DiagnosticCode, Optional<Explanation>> CACHE =
            new ConcurrentHashMap<>();

    public record Explanation(DiagnosticCode code,
                              String title,
                              String summary,
                              String body,
                              List<String> relatedCodes) {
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
        try (final var resource = DiagnosticExplanations.class.getClassLoader()
                .getResourceAsStream(catalogEntry.explanationResource())) {
            if (resource == null) return Optional.empty();
            final var markdown = new String(resource.readAllBytes(), StandardCharsets.UTF_8);
            final var body = ExplanationFormatter.format(markdown, false);
            return Optional.of(new Explanation(catalogEntry.code(), catalogEntry.title(),
                    summaryFromMarkdown(markdown), body, relatedCodes(markdown, code)));
        } catch (final IOException exception) {
            return Optional.empty();
        }
    }

    static String summaryFromMarkdown(final String markdown) {
        final var paragraph = new StringBuilder();
        var started = false;
        for (final var rawLine : markdown.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1)) {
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
}
