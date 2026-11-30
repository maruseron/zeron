package com.maruseron.zeron.analize;

import com.maruseron.zeron.Zeron;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.domain.*;
import com.maruseron.zeron.scan.Token;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

final class TypeUnifier {
    private TypeUnifier() {}

    static void unify(final TypeDescriptor pattern,
                      TypeDescriptor actual,
                      final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
                      final Token where,
                      final TypeProjector projector) {
        final var rows = new RowInference(projector.effectSubtyping());
        unify(pattern, actual, substitutions, where, rows, true, projector, false);
        rows.solve(substitutions, where);
    }

    static void unify(final TypeDescriptor pattern,
                      TypeDescriptor actual,
                      final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
                      final Token where,
                      final RowInference rows,
                      final TypeProjector projector) {
        unify(pattern, actual, substitutions, where, rows, true, projector, false);
    }

    /// Binds type parameters from an argument during call inference.
    ///
    /// Unlike `unify`, a position whose pattern contains no type parameter contributes no
    /// constraint instead of an equality check. Assignability decides those positions afterwards,
    /// which is what makes a contravariant callback such as `(Any?) -> Unit` acceptable where
    /// `(Int) -> Unit` is expected.
    static void unifyForInference(final TypeDescriptor pattern,
                                  TypeDescriptor actual,
                                  final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
                                  final Token where,
                                  final TypeProjector projector) {
        final var rows = new RowInference(projector.effectSubtyping());
        unify(pattern, actual, substitutions, where, rows, true, projector, true);
        rows.solve(substitutions, where);
    }

    static void unifyForInference(final TypeDescriptor pattern,
                                  TypeDescriptor actual,
                                  final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
                                  final Token where,
                                  final RowInference rows,
                                  final TypeProjector projector) {
        unify(pattern, actual, substitutions, where, rows, true, projector, true);
    }

    /// Binds a contract method's receiver against the call's receiver.
    ///
    /// A read-only binder that the receiver fixes positionally accepts the receiver's top-level
    /// mutable reference unchanged: `F<&Point>` solves `A` as `&Point`, not `Point`. The receiver
    /// is the only position that gets this admission; arguments and explicit type arguments keep
    /// the ordinary admissibility rule.
    static java.util.Set<TypeParameterDescriptor> unifyReceiver(
            final TypeDescriptor pattern,
            TypeDescriptor actual,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
            final Token where,
            final RowInference rows,
            final TypeProjector projector) {
        final var admitted = new LinkedHashSet<TypeParameterDescriptor>();
        bindReceiverMutableReferences(pattern, actual, substitutions, where, admitted);
        unify(pattern, actual, substitutions, where, rows, true, projector, false);
        return admitted;
    }

    private static void bindReceiverMutableReferences(
            final TypeDescriptor pattern,
            final TypeDescriptor actual,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
            final Token where,
            final java.util.Set<TypeParameterDescriptor> admitted) {
        switch (pattern) {
            case TypeParameterDescriptor parameter -> {
                if (parameter.admitsMutableArguments() || parameter.admitsNullableArguments()
                        || parameter.isEffectKind() || parameter.isEffectRowKind()) return;
                // A nullable receiver keeps the ordinary rule; only a top-level `&T` is admitted.
                if (actual instanceof ReferenceDescriptor && !actual.isNullable()
                        && substitutions.putIfAbsent(parameter, actual) == null) {
                    admitted.add(parameter);
                }
            }
            case NullableDescriptor nullable -> bindReceiverMutableReferences(
                    nullable.baseType(), actual, substitutions, where, admitted);
            case ReferenceDescriptor reference -> bindReceiverMutableReferences(
                    reference.baseType(), actual, substitutions, where, admitted);
            case AppliedConstructorDescriptor applied -> {
                if (!(actual instanceof AppliedConstructorDescriptor actualApplied)
                        || !applied.constructor().equals(actualApplied.constructor())) {
                    return;
                }
                bindReceiverMutableReferences(applied.argument(), actualApplied.argument(),
                        substitutions, where, admitted);
            }
            case GenericDescriptor generic -> {
                if (!(actual instanceof GenericDescriptor actualGeneric)
                        || !generic.baseType().equals(actualGeneric.baseType())
                        || generic.typeParameters().size() != actualGeneric.typeParameters().size()) {
                    return;
                }
                for (int index = 0; index < generic.typeParameters().size(); index++) {
                    bindReceiverMutableReferences(generic.typeParameters().get(index),
                            actualGeneric.typeParameters().get(index), substitutions, where, admitted);
                }
            }
            case TypeConstructorDescriptor constructor -> {
                if (!(actual instanceof TypeConstructorDescriptor actualConstructor)
                        || !constructor.baseType().equals(actualConstructor.baseType())
                        || constructor.arguments().size() != actualConstructor.arguments().size()) {
                    return;
                }
                for (int index = 0; index < constructor.arguments().size(); index++) {
                    bindReceiverMutableReferences(constructor.arguments().get(index),
                            actualConstructor.arguments().get(index), substitutions, where, admitted);
                }
            }
            default -> {}
        }
    }

    /// Binds the row variables of `patternEffects` from `actualEffects`.
    ///
    /// A pattern without a row variable contributes no constraint: a pure function value satisfies
    /// every row, and inclusion in the other direction belongs to assignability.
    static void bindEffectRows(final List<TypeDescriptor> patternEffects,
                               final List<TypeDescriptor> actualEffects,
                               final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
                               final Token where,
                               final TypeProjector projector) {
        if (EffectRows.of(patternEffects).variables().isEmpty()) return;
        final var rows = new RowInference(projector.effectSubtyping());
        unifyEffects(patternEffects, actualEffects, substitutions, where, rows, true,
                projector, true, projector.effectSubtyping());
        rows.solve(substitutions, where);
    }

    private static void unify(final TypeDescriptor pattern,
                              TypeDescriptor actual,
                              final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
                              final Token where,
                              final RowInference rows,
                              final boolean covariant,
                              final TypeProjector projector,
                              final boolean bindOnly) {
        if (bindOnly && !TypeSubstitution.containsTypeParameter(pattern)) return;
        if (pattern instanceof TypeProjectionDescriptor projection) {
            if (actual instanceof TypeProjectionDescriptor actualProjection) {
                actual = actualProjection.bound();
            }
            unify(projection.bound(), actual, substitutions, where, rows, covariant, projector, bindOnly);
            return;
        }
        if (pattern instanceof TypeParameterDescriptor parameter) {
            final var bound = substitutions.get(parameter);
            if (bound != null && !bound.equals(parameter)) {
                unify(bound, actual, substitutions, where, rows, covariant, projector, bindOnly);
                return;
            }
            if (parameter.isEffectRowKind()) {
                if (isEffectValue(actual)) {
                    rows.addLowerBound(parameter, EffectRows.asRow(actual));
                    return;
                }
            }
            if (actual instanceof NullDescriptor) return;

            if (!parameter.isEffectKind()
                    && !parameter.isEffectRowKind()
                    && !parameter.admitsMutableArguments()
                    && actual instanceof ReferenceDescriptor(var baseType)) {
                actual = baseType;
            }

            if (parameter.isHigherKinded()
                    && !(actual instanceof TypeConstructorDescriptor)
                    && !(actual instanceof TypeParameterDescriptor actualParameter
                            && actualParameter.isHigherKinded())) {
                Zeron.resolutionError(new ResolutionError(DiagnosticCatalog.GENERIC_INFERENCE_FAILURE, where,
                        "Cannot infer a type constructor for '" + parameter.name()
                                + "'; provide an explicit constructor argument."));
            }
            final var previous = substitutions.putIfAbsent(parameter, actual);
            if (previous != null && !previous.equals(actual)
                && !acceptsAny(previous, actual)
                && !(actual instanceof ReferenceDescriptor(var baseType)
                    && previous.equals(baseType))) {
                Zeron.resolutionError(new ResolutionError(DiagnosticCatalog.GENERIC_INFERENCE_FAILURE, where,
                        "Conflicting type inferences for '" + parameter.name() + "': "
                                + previous.name() + " and " + actual.name() + "."));
            }
            return;
        }
        // Capability is not part of the type structure inference compares. A mutable argument
        // unifies with a read-only pattern by dropping its outer reference; assignability still
        // checks the direction afterward, so this cannot admit a read-only-to-mutable upgrade.
        if (!(pattern instanceof ReferenceDescriptor)
                && actual instanceof ReferenceDescriptor(var baseType)) {
            actual = baseType;
        }
        if (pattern instanceof AppliedConstructorDescriptor applied) {
            if (actual instanceof ReferenceDescriptor reference) actual = reference.baseType();
            if (actual instanceof AppliedConstructorDescriptor actualApplied) {
                if (!applied.constructor().equals(actualApplied.constructor())) {
                    unify(applied.constructor(), actualApplied.constructor(), substitutions, where, rows,
                            covariant, projector, bindOnly);
                }
                unify(applied.argument(), actualApplied.argument(), substitutions, where, rows, covariant, projector, bindOnly);
                return;
            }
            final var selected = substitutions.get(applied.constructor());
            if (selected instanceof TypeConstructorDescriptor constructor) {
                unify(constructor.apply(applied.argument()), actual, substitutions, where, rows, covariant, projector, bindOnly);
                return;
            }
            if (actual instanceof GenericDescriptor generic && generic.typeParameters().size() == 1) {
                substitutions.putIfAbsent(applied.constructor(),
                        new TypeConstructorDescriptor(generic.baseType(), java.util.List.of(
                                TypeDescriptor.ofInfer())));
                unify(applied.argument(), generic.typeParameters().getFirst(), substitutions, where, rows,
                        covariant, projector, bindOnly);
                return;
            }
            Zeron.resolutionError(new ResolutionError(DiagnosticCatalog.GENERIC_INFERENCE_FAILURE, where,
                    "Cannot infer the constructor parameter from this type; provide an explicit constructor argument."));
        }
        if (pattern.equals(actual)
                && !(pattern instanceof NullableDescriptor || pattern instanceof ReferenceDescriptor
                        || pattern instanceof ArrayDescriptor || pattern instanceof GenericDescriptor
                        || pattern instanceof FunctionDescriptor || pattern instanceof EffectRowDescriptor
                        || pattern instanceof TypeParameterDescriptor parameter
                                && parameter.isEffectRowKind())) return;
        if (pattern instanceof NullableDescriptor nullablePattern) {
            if (actual instanceof NullDescriptor) return;
            final var actualBase = actual instanceof NullableDescriptor nullableActual
                    ? nullableActual.baseType()
                    : actual;
            unify(nullablePattern.baseType(), actualBase, substitutions, where, rows, covariant, projector, bindOnly);
            return;
        }
        if (pattern instanceof ReferenceDescriptor(var baseType)) {
            final var actualBase = actual instanceof ReferenceDescriptor(var type)
                    ? type
                    : actual;
            unify(baseType, actualBase, substitutions, where, rows, covariant, projector, bindOnly);
            return;
        }
        if (pattern instanceof ArrayDescriptor && actual instanceof ReferenceDescriptor(var baseType)
                && baseType instanceof ArrayDescriptor) {
            actual = baseType;
        }
        if (pattern instanceof ArrayDescriptor(var elementType)
                && actual instanceof ArrayDescriptor(var actualType)) {
            unify(elementType, actualType, substitutions, where, rows, covariant, projector, bindOnly);
            return;
        }
        if (pattern instanceof GenericDescriptor genericPattern
                && actual instanceof GenericDescriptor genericActual
                && genericPattern.baseType().equals(genericActual.baseType())
                && genericPattern.typeParameters().size() == genericActual.typeParameters().size()) {
            for (int i = 0; i < genericPattern.typeParameters().size(); i++) {
                unify(genericPattern.typeParameters().get(i),
                        genericActual.typeParameters().get(i), substitutions, where, rows, covariant, projector, bindOnly);
            }
            return;
        }
        if (pattern instanceof EffectRowDescriptor rowPattern
                && actual instanceof EffectRowDescriptor rowActual) {
            unifyRowValues(rowPattern, rowActual, substitutions, where, rows, covariant,
                    projector, bindOnly, projector.effectSubtyping());
            return;
        }
        if (pattern instanceof TypeConstructorDescriptor constructorPattern
                && actual instanceof TypeConstructorDescriptor constructorActual
                && constructorPattern.baseType().equals(constructorActual.baseType())
                && constructorPattern.arguments().size() == constructorActual.arguments().size()) {
            for (int i = 0; i < constructorPattern.arguments().size(); i++) {
                unify(constructorPattern.arguments().get(i), constructorActual.arguments().get(i),
                        substitutions, where, rows, covariant, projector, bindOnly);
            }
            return;
        }
        if (pattern instanceof FunctionDescriptor functionPattern
                && actual instanceof FunctionDescriptor functionActual
                && functionPattern.arity() == functionActual.arity()
                && (functionPattern.receiverType() == null) == (functionActual.receiverType() == null)) {
            if (functionPattern.receiverType() != null) {
                unify(functionPattern.receiverType(), functionActual.receiverType(), substitutions, where,
                        rows, covariant, projector, bindOnly);
            }
            for (int i = 0; i < functionPattern.arity(); i++) {
                unify(functionPattern.parameters().get(i), functionActual.parameters().get(i),
                        substitutions, where, rows, !covariant, projector, bindOnly);
            }
            unify(functionPattern.returnType(), functionActual.returnType(), substitutions, where, rows,
                    covariant, projector, bindOnly);
            unifyEffects(functionPattern.raisedEffects(), functionActual.raisedEffects(),
                    substitutions, where, rows, covariant, projector, bindOnly,
                    projector.effectSubtyping());
            return;
        }
        if (pattern instanceof GenericDescriptor genericPattern
                && actual instanceof GenericDescriptor genericActual
                && !genericPattern.baseType().equals(genericActual.baseType())) {

            final var projected = projector.projectTo(genericActual, genericPattern.baseType());

            if (projected.isPresent()) {
                unify(pattern, projected.get(), substitutions, where, rows, covariant, projector, bindOnly);
                return;
            }
        }
        if (pattern.equals(actual)) return;
        if (!pattern.equals(actual)
                && !(actual instanceof ReferenceDescriptor(var baseType) && pattern.equals(baseType))) {
            Zeron.resolutionError(new ResolutionError(DiagnosticCatalog.TYPE_MISMATCH_OR_FAILED_INFERENCE, where,
                    "Expected " + TypeFormatter.format(pattern) + ", found " + TypeFormatter.format(actual) + "."));
        }
    }

    private static boolean isEffectValue(final TypeDescriptor type) {
        return type instanceof EffectRowDescriptor
                || type instanceof TypeParameterDescriptor parameter
                        && (parameter.isEffectKind() || parameter.isEffectRowKind());
    }

    private static void unifyEffects(final List<TypeDescriptor> patternEffects,
                                     final List<TypeDescriptor> actualEffects,
                                     final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
                                     final Token where,
                                     final RowInference rows,
                                     final boolean covariant,
                                     final TypeProjector projector,
                                     final boolean bindOnly,
                                     final EffectSubtyping subtyping) {
        final var patternRow = EffectRows.of(patternEffects);
        final var actualRow = EffectRows.of(actualEffects);
        final var patternVariables = new LinkedHashSet<>(patternRow.variables());
        if (patternVariables.isEmpty()) {
            if (covariant) {
                for (final var effect : actualRow.effects()) {
                    if (!matchesAnyEffect(patternRow.effects(), effect, substitutions, where, rows,
                            covariant, projector, bindOnly, subtyping)) {
                        rowError(effect, where, true);
                    }
                }
            } else {
                for (final var effect : patternRow.effects()) {
                    if (!matchesAnyEffect(actualRow.effects(), effect, substitutions, where, rows,
                            covariant, projector, bindOnly, subtyping)) {
                        rowError(effect, where, false);
                    }
                }
            }
            return;
        }
        if (covariant) {
            final var matched = new LinkedHashSet<TypeDescriptor>();
            for (final var effect : actualRow.effects()) {
                if (matchesAnyEffect(patternRow.effects(), effect, substitutions, where, rows,
                        covariant, projector, bindOnly, subtyping)) {
                    matched.add(effect);
                }
            }
            final var lowerBound = actualRow.withoutEffects(matched);
            for (final var variable : patternVariables) {
                rows.addLowerBound(variable, lowerBound);
            }
            return;
        }
        for (final var variable : patternVariables) {
            rows.addUpperBound(variable, actualRow);
        }
        for (final var effect : patternRow.effects()) {
            if (!matchesAnyEffect(actualRow.effects(), effect, substitutions, where, rows,
                    covariant, projector, bindOnly, subtyping)
                    && actualRow.variables().isEmpty()) {
                rowError(effect, where, false);
            }
        }
    }

    /// Matches one fixed effect against a list of fixed effects, binding open application
    /// arguments through the ordinary type unifier. Exact identity and declared `under` ancestry
    /// still decide non-generic labels; generic applications additionally compare their base and
    /// unify their positional arguments.
    private static boolean matchesAnyEffect(final List<TypeDescriptor> candidates,
                                             final TypeDescriptor effect,
                                             final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
                                             final Token where,
                                             final RowInference rows,
                                             final boolean covariant,
                                             final TypeProjector projector,
                                             final boolean bindOnly,
                                             final EffectSubtyping subtyping) {
        for (final var candidate : candidates) {
            if (matchesEffect(candidate, effect, substitutions, where, rows, covariant, projector,
                    bindOnly, subtyping)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesEffect(final TypeDescriptor pattern,
                                         final TypeDescriptor effect,
                                         final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
                                         final Token where,
                                         final RowInference rows,
                                         final boolean covariant,
                                         final TypeProjector projector,
                                         final boolean bindOnly,
                                         final EffectSubtyping subtyping) {
        if (subtyping.isSubtype(effect, pattern)) return true;
        if (pattern instanceof TypeParameterDescriptor parameter && isEffectValue(effect)) {
            unify(parameter, effect, substitutions, where, rows, covariant, projector, bindOnly);
            return true;
        }
        if (!(pattern instanceof GenericDescriptor patternGeneric)
                || !(effect instanceof GenericDescriptor effectGeneric)
                || !patternGeneric.baseType().equals(effectGeneric.baseType())
                || patternGeneric.typeParameters().size() != effectGeneric.typeParameters().size()) {
            return false;
        }
        for (int i = 0; i < patternGeneric.typeParameters().size(); i++) {
            unify(patternGeneric.typeParameters().get(i), effectGeneric.typeParameters().get(i),
                    substitutions, where, rows, covariant, projector, bindOnly);
        }
        return true;
    }

    private static void unifyRowValues(final EffectRowDescriptor pattern,
                                       final EffectRowDescriptor actual,
                                       final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
                                       final Token where,
                                       final RowInference rows,
                                       final boolean covariant,
                                       final TypeProjector projector,
                                       final boolean bindOnly,
                                       final EffectSubtyping subtyping) {
        final var patternVariables = new LinkedHashSet<>(pattern.variables());
        if (patternVariables.isEmpty()) {
            if (covariant) {
                for (final var effect : actual.effects()) {
                    if (!matchesAnyEffect(pattern.effects(), effect, substitutions, where, rows,
                            covariant, projector, bindOnly, subtyping)) {
                        rowError(effect, where, true);
                    }
                }
            } else {
                for (final var effect : pattern.effects()) {
                    if (!matchesAnyEffect(actual.effects(), effect, substitutions, where, rows,
                            covariant, projector, bindOnly, subtyping)) {
                        rowError(effect, where, false);
                    }
                }
            }
            return;
        }
        if (covariant) {
            final var matched = new LinkedHashSet<TypeDescriptor>();
            for (final var effect : actual.effects()) {
                if (matchesAnyEffect(pattern.effects(), effect, substitutions, where, rows,
                        covariant, projector, bindOnly, subtyping)) {
                    matched.add(effect);
                }
            }
            final var lowerBound = actual.withoutEffects(matched);
            for (final var variable : patternVariables) {
                rows.addLowerBound(variable, lowerBound);
            }
            return;
        }
        for (final var variable : patternVariables) {
            rows.addUpperBound(variable, actual);
        }
        for (final var effect : pattern.effects()) {
            if (!matchesAnyEffect(actual.effects(), effect, substitutions, where, rows,
                    covariant, projector, bindOnly, subtyping)
                    && actual.variables().isEmpty()) {
                rowError(effect, where, false);
            }
        }
    }

    private static void rowError(final TypeDescriptor effect, final Token where,
                                 final boolean covariant) {
        Zeron.resolutionError(new ResolutionError(DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                where, "Effect '" + TypeFormatter.format(effect) + "' is not permitted "
                        + (covariant ? "by the expected performs clause." : "by this callback position.")));
    }

    private static boolean acceptsAny(final TypeDescriptor expected, final TypeDescriptor actual) {
        if (expected instanceof AnyDescriptor) {
            return !(actual instanceof NullableDescriptor || actual instanceof NullDescriptor);
        }
        return expected instanceof NullableDescriptor(var baseType)
                && baseType instanceof AnyDescriptor;
    }
}
