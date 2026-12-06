package com.maruseron.zeron.domain;

import com.maruseron.zeron.ast.Stmt;

import java.util.Objects;

/**
 * One statically resolved numeric-literal suffix provider.
 *
 * <p>Built-in and library providers differ only in origin and visibility, not in resolution
 * semantics: both supply a suffix spelling, an owner identity, the categories they accept, and one
 * factory per category with an input form and a sign mode. The built-in {@code L} suffix is an
 * intrinsic provider so future built-in suffixes require a provider declaration rather than a new
 * scanner branch.</p>
 *
 * <p>{@code input} is null when a declaration omitted an explicit form; the factory parameter type
 * then supplies the shipped scalar meaning.</p>
 */
public record NumericSuffixProvider(Origin origin, String ownerIdentity, String suffixName,
                                    Stmt.LiteralSuffixCategory category,
                                    Stmt.LiteralSuffixInput input, boolean signed,
                                    String factoryName) {
    public enum Origin { INTRINSIC, CLASS, NEWTYPE }

    /// Owner identity of compiler-known providers, which are not declared by a library type.
    public static final String INTRINSIC_OWNER = "zeron.lang";

    public NumericSuffixProvider {
        Objects.requireNonNull(origin);
        Objects.requireNonNull(ownerIdentity);
        Objects.requireNonNull(suffixName);
        Objects.requireNonNull(category);
    }

    /// The built-in `L` suffix: integer category, 64-bit value, unsigned, no declaration.
    public static NumericSuffixProvider intrinsicLong() {
        return new NumericSuffixProvider(Origin.INTRINSIC, INTRINSIC_OWNER, "L",
                Stmt.LiteralSuffixCategory.INTEGER, Stmt.LiteralSuffixInput.INT64, false, null);
    }

    /// Builds the provider for one category of a declared suffix owned by a nominal type.
    public static NumericSuffixProvider of(final Origin origin, final String ownerIdentity,
                                           final String suffixName,
                                           final Stmt.LiteralSuffixFactory factory) {
        return new NumericSuffixProvider(origin, ownerIdentity, suffixName, factory.category(),
                factory.input(), factory.signed(), factory.constructorName().lexeme());
    }
}
