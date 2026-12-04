package com.maruseron.zeron.ast;

import com.maruseron.zeron.diagnostic.SourceSpan;

import java.util.List;
import java.util.Objects;

/// One top-level unit recognized by the parser, with its exact source extent and the names it
/// declares. Value production still needs resolution, so a `DECLARATION` never claims a value here.
public record ParsedUnit(UnitKind kind, SourceSpan span, List<String> declaredNames) {
    public ParsedUnit {
        Objects.requireNonNull(kind);
        Objects.requireNonNull(span);
        declaredNames = List.copyOf(declaredNames);
    }
}
