package com.maruseron.zeron.analize;

import com.maruseron.zeron.Zeron;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.domain.EffectRowDescriptor;
import com.maruseron.zeron.domain.EffectRows;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.GenericDescriptor;
import com.maruseron.zeron.domain.NominalDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeFormatter;
import com.maruseron.zeron.scan.Token;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * Named effect-row aliases (ZEP-0191). An alias is a transparent, compile-time abbreviation for a
 * closed set of exact effects. The declaration records its fully expanded row; every effect-row
 * position expands alias references before inclusion, coverage, and compatibility checks. The
 * expansion never becomes a type identity or a runtime representation.
 */
final class EffectAliases {
    private EffectAliases() {}

    /// The expansion of the alias named in `context.effectAliases`, or `null` when the name is not
    /// an alias. Resolution is cached on the declaration and detects cycles.
    static List<TypeDescriptor> expansion(final ResolutionContext context, final String name) {
        final var alias = context.effectAliases.get(name);
        if (alias == null) return null;
        if (alias.isResolved()) return alias.expansion();
        return resolve(context, alias, new ArrayList<>());
    }

    static void resolveDeclaration(final ResolutionContext context, final Stmt.EffectAliasDecl alias) {
        expansion(context, alias.name().lexeme());
    }

    private static List<TypeDescriptor> resolve(final ResolutionContext context,
                                                final Stmt.EffectAliasDecl alias,
                                                final List<String> stack) {
        if (alias.isResolved()) return alias.expansion();
        final var qualifiedName = alias.name().lexeme();
        final var cycleStart = stack.indexOf(qualifiedName);
        if (cycleStart >= 0) {
            final var path = new ArrayList<>(stack.subList(cycleStart, stack.size()));
            path.add(qualifiedName);
            Zeron.resolutionError(new ResolutionError(DiagnosticCatalog.INVALID_EFFECT_DECLARATION,
                    alias.name(), "Effect-row alias cycle: " + String.join(" -> ", path) + "."));
            return List.of();
        }
        stack.add(qualifiedName);
        final var members = new ArrayList<TypeDescriptor>();
        try {
            for (final var member : alias.members()) {
                collectMember(context, alias, member, members, stack);
            }
        } finally {
            stack.removeLast();
        }
        final var expansion = normalize(alias, members);
        alias.setExpansion(expansion);
        return expansion;
    }

    private static void collectMember(final ResolutionContext context,
                                      final Stmt.EffectAliasDecl alias,
                                      final TypeDescriptor member,
                                      final List<TypeDescriptor> out,
                                      final List<String> stack) {
        switch (member) {
            case NominalDescriptor nominal ->
                    collectName(context, alias, nominal.name(), out, stack);
            case GenericDescriptor generic -> {
                if (!context.effectHierarchy.isEffect(generic.baseType().name())) {
                    memberError(context, alias, alias.name(),
                            "'" + generic.baseType().name() + "' is not a declared effect type");
                    return;
                }
                out.add(member);
            }
            case EffectRowDescriptor row -> {
                for (final var effect : row.effects()) {
                    collectMember(context, alias, effect, out, stack);
                }
                if (!row.variables().isEmpty()) {
                    memberError(context, alias, alias.name(),
                            "an effect-row alias must be closed and finite");
                }
            }
            default -> memberError(context, alias, alias.name(),
                    "'" + TypeFormatter.format(member) + "' is not an exact effect");
        }
    }

    private static void collectName(final ResolutionContext context,
                                    final Stmt.EffectAliasDecl alias,
                                    final String name,
                                    final List<TypeDescriptor> out,
                                    final List<String> stack) {
        final var referenced = context.effectAliases.get(name);
        if (referenced != null) {
            out.addAll(resolve(context, referenced, stack));
            return;
        }
        if (!context.effectHierarchy.isEffect(name)) {
            memberError(context, alias, alias.name(), "'" + name + "' is not a declared effect type");
            return;
        }
        out.add(new NominalDescriptor(name));
    }

    private static void memberError(final ResolutionContext context,
                                    final Stmt.EffectAliasDecl alias,
                                    final Token where,
                                    final String detail) {
        Zeron.resolutionError(new ResolutionError(DiagnosticCatalog.INVALID_EFFECT_DECLARATION, where,
                "Effect-row alias '" + alias.name().lexeme() + "' cannot expand: " + detail + "."));
    }

    /// De-duplicates members and applies the `Effect` absorption rule at declaration time.
    private static List<TypeDescriptor> normalize(final Stmt.EffectAliasDecl alias,
                                                  final List<TypeDescriptor> members) {
        final var unique = new LinkedHashSet<TypeDescriptor>(members);
        for (final var member : unique) {
            if (EffectHierarchy.TOP_EFFECT.equals(effectName(member))) {
                return List.of(new NominalDescriptor(EffectHierarchy.TOP_EFFECT));
            }
        }
        return List.copyOf(unique);
    }

    private static String effectName(final TypeDescriptor type) {
        return switch (type) {
            case NominalDescriptor nominal -> nominal.name();
            case GenericDescriptor generic -> generic.baseType().name();
            default -> null;
        };
    }

    /// Expands alias references in a single effect list. Non-alias entries are preserved.
    static List<TypeDescriptor> expandRow(final ResolutionContext context,
                                          final List<TypeDescriptor> effects,
                                          final Token where) {
        if (!containsAlias(context, effects)) return effects;
        final var expanded = new ArrayList<TypeDescriptor>();
        for (final var effect : effects) {
            switch (effect) {
                case NominalDescriptor nominal when context.effectAliases.containsKey(nominal.name()) ->
                        expanded.addAll(expansion(context, nominal.name()));
                case EffectRowDescriptor row -> expanded.add(new EffectRowDescriptor(
                        expandRow(context, row.effects(), where), row.variables()));
                default -> expanded.add(effect);
            }
        }
        return EffectRows.normalize(expanded);
    }

    static boolean containsAlias(final ResolutionContext context,
                                 final List<TypeDescriptor> effects) {
        for (final var effect : effects) {
            switch (effect) {
                case NominalDescriptor nominal when context.effectAliases.containsKey(nominal.name()) ->
                        { return true; }
                case EffectRowDescriptor row when containsAlias(context, row.effects()) -> { return true; }
                default -> { }
            }
        }
        return false;
    }

    /// Whether the descriptor names an effect-row alias. Used for kind-misuse diagnostics.
    static boolean isAlias(final ResolutionContext context, final TypeDescriptor type) {
        return type instanceof NominalDescriptor nominal
                && context.effectAliases.containsKey(nominal.name());
    }

    /// Expands aliases in a callable or handler-type row before validation. Runs once per
    /// descriptor; the function descriptor's rows are replaced by their fully expanded identity.
    static void expandInto(final ResolutionContext context, final FunctionDescriptor function,
                           final Token where) {
        if (containsAlias(context, function.raisedEffects())) {
            function.withRaisedEffects(expandRow(context, function.raisedEffects(), where));
        }
        if (containsAlias(context, function.handledEffects())) {
            function.withHandledEffects(expandRow(context, function.handledEffects(), where));
        }
    }
}
