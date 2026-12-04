package com.maruseron.zeron.domain;

/**
 * The effect-matching relation used by effect-set operations. Effects match by exact identity,
 * except that the built-in top {@link #TOP_EFFECT} matches any declared effect. There is no
 * user-declared {@code under} hierarchy.
 */
public interface EffectSubtyping {
    String TOP_EFFECT = "zeron.lang.Effect";

    boolean isSubtype(TypeDescriptor effect, TypeDescriptor superEffect);

    static EffectSubtyping exact() {
        return TypeDescriptor::equals;
    }
}
