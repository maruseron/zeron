package com.maruseron.zeron.domain;

/// ZEP-0236: the per-parameter binding mode of a function type. `BORROW` lends the argument
/// without consuming or retaining it; `ONCE` consumes it at most once. `ORDINARY` is the default.
public enum ParameterMode {
    ORDINARY,
    BORROW,
    ONCE
}
