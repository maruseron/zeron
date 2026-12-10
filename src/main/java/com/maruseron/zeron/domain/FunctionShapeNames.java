package com.maruseron.zeron.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public final class FunctionShapeNames {
    /// Rendered-name format version. It is versioned separately from `FunctionShapeKey`'s
    /// canonical encoding: a new rendered layout changes this value without changing shape
    /// identity, and an identity change bumps the encoding without changing the layout.
    public static final String NAME_FORMAT_VERSION = "V3";
    private static final String INTERFACE_PREFIX =
            "zeron.runtime.Lambda$" + NAME_FORMAT_VERSION + "$";
    /// The rendered name carries a content prefix of the canonical-encoding digest. Sixteen hex
    /// digits make an accidental collision implausible while keeping constant-pool entries and
    /// stack traces short; the build-wide and provider-index checks still reject a collision.
    private static final int DIGEST_PREFIX_LENGTH = 16;

    private FunctionShapeNames() {}

    public static String interfaceName(final FunctionShapeKey key) {
        return INTERFACE_PREFIX + key.readableSignature() + "$" + digestPrefix(key);
    }

    private static String digestPrefix(final FunctionShapeKey key) {
        try {
            final var digest = MessageDigest.getInstance("SHA-256").digest(
                    key.canonicalEncoding().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, DIGEST_PREFIX_LENGTH);
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError("SHA-256 is required by the Java platform", e);
        }
    }

    public static String interfaceName(final FunctionDescriptor functionType) {
        return interfaceName(FunctionShapeKey.of(functionType));
    }
}