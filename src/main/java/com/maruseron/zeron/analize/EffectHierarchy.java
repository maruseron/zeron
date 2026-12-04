package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.domain.EffectSubtyping;
import com.maruseron.zeron.domain.GenericDescriptor;
import com.maruseron.zeron.domain.NominalDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The declared effect registry. Effects match by exact identity, including exact applied type
 * arguments for generic effects; the built-in top {@code Effect} is the only effect supertype.
 * User-declared {@code under} ancestry no longer exists. The registry reads the live class map, so
 * declarations registered during resolution are visible immediately.
 */
final class EffectHierarchy implements EffectSubtyping {
    static final String TOP_EFFECT = EffectSubtyping.TOP_EFFECT;

    private final Map<String, Stmt.ClassDecl> classes;

    EffectHierarchy(final Map<String, Stmt.ClassDecl> classes) {
        this.classes = classes;
    }

    Stmt.ClassDecl declaration(final String name) {
        return classes.get(name);
    }

    boolean isEffect(final String name) {
        final var declaration = classes.get(name);
        return declaration != null && declaration.isEffect();
    }

    @Override
    public boolean isSubtype(final TypeDescriptor effect, final TypeDescriptor superEffect) {
        if (effect.equals(superEffect)) return true;
        if (!TOP_EFFECT.equals(effectName(superEffect))) return false;
        final var subtypeName = effectName(effect);
        return subtypeName != null && isEffect(subtypeName);
    }

    private static String effectName(final TypeDescriptor type) {
        return switch (type) {
            case NominalDescriptor nominal -> nominal.name();
            case GenericDescriptor generic -> generic.baseType().name();
            default -> null;
        };
    }

    /** Whether the effect declares payload state of its own. */
    boolean hasState(final String name) {
        final var declaration = classes.get(name);
        if (declaration == null) return false;
        return !declaration.fields().isEmpty()
                || declaration.properties().stream().anyMatch(property -> !property.isCustom());
    }

    /** A stateless effect is emitted as an interface; anything carrying payload state is a class. */
    boolean isStateless(final String name) {
        return isEffect(name) && !hasState(name);
    }

    /** Every declared effect visible to this compilation. */
    List<String> allEffects() {
        final var result = new ArrayList<String>();
        for (final var candidate : classes.values()) {
            if (candidate.isEffect()) result.add(candidate.name().lexeme());
        }
        return result;
    }
}
