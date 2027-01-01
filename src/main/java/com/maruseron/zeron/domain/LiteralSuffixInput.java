package com.maruseron.zeron.domain;

/// How a literal's value reaches its suffix factory. `TEXT` supplies the exact source spelling,
/// the bounded forms supply a range-checked value, and `EXACT` supplies the exact carrier.
public enum LiteralSuffixInput {
    TEXT,
    INT32,
    INT64,
    FLOAT64,
    EXACT
}
