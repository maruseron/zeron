package com.maruseron.zeron.analize;

import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.domain.EffectRows;
import com.maruseron.zeron.domain.ResolutionError;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.scan.Token;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

final class RaisedEffectFlow {
    private RaisedEffectFlow() {}

    static Set<TypeDescriptor> beginCallable(final ResolutionContext context) {
        final var enclosing = context.frame.raisedEffects;
        context.frame.raisedEffects = new LinkedHashSet<>();
        return enclosing;
    }

    static void verifyCallable(
            final ResolutionContext context, final List<TypeDescriptor> declared, final Token where) {
        verifyCallable(context, declared, where, Set.of());
    }

    /// Verifies a callable whose boundary installs handlers for the named effects. The entry
    /// point uses this for `Await`; every other callable must declare or handle it.
    static void verifyCallable(
            final ResolutionContext context,
            final List<TypeDescriptor> declared,
            final Token where,
            final Set<String> handledAtBoundary) {
        final var missing = new LinkedHashSet<TypeDescriptor>();
        for (final var effect : context.frame.raisedEffects) {
            if (handledAtBoundary.contains(effect.name())) continue;
            if (!EffectRows.coveredBy(effect, declared, context.effectHierarchy)) missing.add(effect);
        }
        if (!missing.isEmpty()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_EFFECT_DECLARATION,
                    where,
                    "Undeclared raised effects: "
                            + missing.stream().map(TypeDescriptor::name).collect(Collectors.joining(", "))
                            + ". Add them to the performs clause or handle them."));
        }
    }

    static void endCallable(final ResolutionContext context, final Set<TypeDescriptor> enclosing) {
        context.frame.raisedEffects = enclosing;
    }

    static Set<TypeDescriptor> beginHandledExpression(final ResolutionContext context) {
        final var enclosing = context.frame.raisedEffects;
        context.frame.raisedEffects = new LinkedHashSet<>();
        return enclosing;
    }

    static void endHandledExpression(
            final ResolutionContext context,
            final Set<TypeDescriptor> enclosing,
            final Set<TypeDescriptor> handled,
            final Token where) {
        final var handledLabels = List.copyOf(handled);
        final var remaining = new LinkedHashSet<TypeDescriptor>();
        for (final var effect : context.frame.raisedEffects) {
            if (!EffectRows.coveredBy(effect, handledLabels, context.effectHierarchy)) {
                remaining.add(effect);
            }
        }
        context.frame.raisedEffects = enclosing;
        add(context, remaining, where);
    }

    static void add(final ResolutionContext context, final TypeDescriptor effect, final Token where) {
        add(context, Set.of(effect), where);
    }

    static void add(final ResolutionContext context, final Set<TypeDescriptor> effects, final Token where) {
        if (effects.isEmpty()) return;
        for (final var effect : effects) {
            if (context.containsEscapingOpeningBinder(effect)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_OPENING_PATTERN,
                        where,
                        "A raised effect type bound to an opening pattern escapes its branch."));
            }
        }
        if (context.frame.raisedEffects == null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_EFFECT_DECLARATION,
                    where,
                    "Raised effects are not permitted in top-level initializers."));
            return;
        }
        context.frame.raisedEffects.addAll(effects);
    }
}
