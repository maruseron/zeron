package com.maruseron.zeron.ast;

import com.maruseron.zeron.scan.Scanner;

import java.util.ArrayList;
import java.util.List;

/// Splits text at depth-zero semicolons. Blocks, groups, collections, strings, and comments keep
/// their semicolons inside one segment.
public final class TopLevelSnippets {
    private TopLevelSnippets() {}

    public static List<String> split(final String source) {
        final var segments = new ArrayList<String>();
        final var scan = Scanner.from(source).scanWithDiagnostics();
        var depth = 0;
        var start = 0;
        for (final var token : scan.tokens()) {
            switch (token.type()) {
                case LEFT_PAREN, LEFT_BRACE, LEFT_BRACKET -> depth++;
                case RIGHT_PAREN, RIGHT_BRACE, RIGHT_BRACKET ->
                        depth = Math.max(0, depth - 1);
                case SEMICOLON -> {
                    if (depth != 0) continue;
                    final var end = token.span().end().offset();
                    if (end == null) continue;
                    segments.add(source.substring(start, end));
                    start = end;
                }
                default -> {}
            }
        }
        if (start < source.length()) segments.add(source.substring(start));
        return segments;
    }
}
