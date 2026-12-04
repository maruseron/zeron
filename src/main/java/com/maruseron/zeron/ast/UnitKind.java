package com.maruseron.zeron.ast;

/// The top-level shape of one parsed submission unit. Declarations introduce a name; expressions
/// are evaluated for their value.
public enum UnitKind {
    DECLARATION,
    EXPRESSION
}
