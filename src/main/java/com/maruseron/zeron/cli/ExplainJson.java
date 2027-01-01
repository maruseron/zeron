package com.maruseron.zeron.cli;

import com.maruseron.zeron.diagnostic.DiagnosticExplanations;

/// Renders the independently versioned explanation document defined by ZEP-0241. The body is the
/// same terminal-formatted explanation text that the human `zeron explain` command prints, without
/// ANSI styling.
final class ExplainJson {
    private ExplainJson() {}

    static String render(final DiagnosticExplanations.Explanation explanation) {
        final var document = new StringBuilder();
        document.append("{\"schemaVersion\":1,\"code\":")
                .append(DiagnosticsJson.quote(explanation.code().value()))
                .append(",\"title\":")
                .append(DiagnosticsJson.quote(explanation.title()))
                .append(",\"summary\":")
                .append(DiagnosticsJson.quote(explanation.summary()))
                .append(",\"body\":")
                .append(DiagnosticsJson.quote(explanation.body()))
                .append(",\"relatedCodes\":[");
        for (var index = 0; index < explanation.relatedCodes().size(); index++) {
            if (index > 0) document.append(',');
            document.append(DiagnosticsJson.quote(explanation.relatedCodes().get(index)));
        }
        return document.append("]}\n").toString();
    }
}
