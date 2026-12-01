package com.maruseron.zeron.domain;

/** How a checked guarded-newtype construction call enforces its validator. */
public enum NewtypeValidation {
    /** Not a guarded-newtype construction call. */
    NONE,
    /** The compiler proved the validator true; no runtime check is needed. */
    ELIDED,
    /** The compiler could not prove the validator; emit the runtime check. */
    REQUIRED
}
