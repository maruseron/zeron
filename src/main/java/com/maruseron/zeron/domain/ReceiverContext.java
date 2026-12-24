package com.maruseron.zeron.domain;

/// ZEP-0253: receiver qualification that keys a receiver-context contract family. It reuses the
/// existing `borrow`, `once`, `scoped`, and `scoped once` method markers; it adds no new receiver
/// mode.
public enum ReceiverContext {
    BORROW("$borrow", false, false, true),
    ORDINARY("", false, false, false),
    SCOPED("$scoped", true, false, false),
    ONCE("$once", false, true, false),
    SCOPED_ONCE("$scoped$once", true, true, false);

    private final String suffix;
    private final boolean scoped;
    private final boolean once;
    private final boolean borrow;

    ReceiverContext(final String suffix, final boolean scoped, final boolean once,
                    final boolean borrow) {
        this.suffix = suffix;
        this.scoped = scoped;
        this.once = once;
        this.borrow = borrow;
    }

    public boolean scoped() {
        return scoped;
    }

    public boolean once() {
        return once;
    }

    public boolean borrow() {
        return borrow;
    }

    public boolean consuming() {
        return once;
    }

    public boolean addsResultOrigin() {
        return scoped;
    }

    public boolean ordinary() {
        return this == ORDINARY;
    }

    /// The stable JVM suffix for a non-ordinary variant. Ordinary variants keep the source name.
    public String jvmSuffix() {
        return suffix;
    }

    public String jvmName(final String sourceName) {
        return sourceName + suffix;
    }

    public String displayName() {
        return switch (this) {
            case ORDINARY -> "ordinary";
            case BORROW -> "borrow";
            case ONCE -> "once";
            case SCOPED -> "scoped";
            case SCOPED_ONCE -> "scoped once";
        };
    }

    public static ReceiverContext of(final boolean scoped, final boolean once,
                                     final boolean borrow) {
        if (borrow) return BORROW;
        if (scoped && once) return SCOPED_ONCE;
        if (scoped) return SCOPED;
        if (once) return ONCE;
        return ORDINARY;
    }

    public static ReceiverContext of(final FunctionDescriptor descriptor) {
        if (descriptor == null) return ORDINARY;
        return of(descriptor.scopedReceiver(), descriptor.onceReceiver(),
                descriptor.borrowReceiver());
    }
}
