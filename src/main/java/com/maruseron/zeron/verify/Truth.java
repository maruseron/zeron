package com.maruseron.zeron.verify;

/** Three-valued result of a fact query. */
public enum Truth {
    TRUE,
    FALSE,
    UNKNOWN;

    public Truth negate() {
        return switch (this) {
            case TRUE -> FALSE;
            case FALSE -> TRUE;
            case UNKNOWN -> UNKNOWN;
        };
    }
}
