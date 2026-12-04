package com.maruseron.zeron.ast;

/// Whether a submission can be evaluated now. `INCOMPLETE` means the input ended inside a
/// construct and more text can finish it; `MALFORMED` means the parser reached a definite error
/// and should report it instead of waiting for more input.
public enum SubmissionCompleteness {
    COMPLETE,
    INCOMPLETE,
    MALFORMED
}
