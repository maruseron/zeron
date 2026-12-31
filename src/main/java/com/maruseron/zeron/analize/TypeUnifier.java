package com.maruseron.zeron.analize;

import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.domain.AnyDescriptor;
import com.maruseron.zeron.domain.AppliedConstructorDescriptor;
import com.maruseron.zeron.domain.ArrayDescriptor;
import com.maruseron.zeron.domain.EffectRowDescriptor;
import com.maruseron.zeron.domain.EffectRows;
import com.maruseron.zeron.domain.EffectSubtyping;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.GenericDescriptor;
import com.maruseron.zeron.domain.NullDescriptor;
import com.maruseron.zeron.domain.NullableDescriptor;
import com.maruseron.zeron.domain.ReferenceDescriptor;
import com.maruseron.zeron.domain.ResolutionError;
import com.maruseron.zeron.domain.TypeConstructorDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeFormatter;
import com.maruseron.zeron.domain.TypeParameterDescriptor;
import com.maruseron.zeron.domain.TypeProjectionDescriptor;
import com.maruseron.zeron.domain.TypeSubstitution;
import com.maruseron.zeron.scan.Token;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

final class TypeUnifier {
    private TypeUnifier() {}

    /// Failure state shared by one unification run. Throw-mode callers turn it into a
    /// `ResolutionError`; probe callers read the boolean result only.
    private static final class Failure {
        private DiagnosticCatalog.Entry entry;
        private Token where;
        private String message;
        private boolean failed;

        boolean fail(final DiagnosticCatalog.Entry entry, final Token where, final String message) {
            if (!failed) {
                this.entry = entry;
                this.where = where;
                this.message = message;
                failed = true;
            }
            return false;
        }

        void throwIfFailed(final ResolutionDiagnostics diagnostics) {
            if (failed) {
                diagnostics.abort(new ResolutionError(entry, where, message));
            }
        }
    }

    static void unify(
            final ResolutionDiagnostics diagnostics,
            final TypeDescriptor pattern,
            TypeDescriptor actual,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
            final Token where,
            final TypeProjector projector) {
        final var rows = new RowInference(projector.effectSubtyping(), diagnostics);
        final var failure = new Failure();
        unify(pattern, actual, substitutions, where, rows, true, projector, false, failure);
        failure.throwIfFailed(diagnostics);
        rows.solve(substitutions, where);
    }

    static boolean tryUnify(
            final ResolutionDiagnostics diagnostics,
            final TypeDescriptor pattern,
            TypeDescriptor actual,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
            final Token where,
            final TypeProjector projector) {
        final var rows = new RowInference(projector.effectSubtyping(), diagnostics);
        final var failure = new Failure();
        if (!unify(pattern, actual, substitutions, where, rows, true, projector, false, failure)) {
            return false;
        }
        return rows.trySolve(substitutions, where);
    }

    static void unify(
            final ResolutionDiagnostics diagnostics,
            final TypeDescriptor pattern,
            TypeDescriptor actual,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
            final Token where,
            final RowInference rows,
            final TypeProjector projector) {
        final var failure = new Failure();
        unify(pattern, actual, substitutions, where, rows, true, projector, false, failure);
        failure.throwIfFailed(diagnostics);
    }

    /// Binds type parameters from an argument during call inference.
    ///
    /// Unlike `unify`, a position whose pattern contains no type parameter contributes no
    /// constraint instead of an equality check. Assignability decides those positions afterwards,
    /// which is what makes a contravariant callback such as `(Any?) -> Unit` acceptable where
    /// `(Int) -> Unit` is expected.
    static void unifyForInference(
            final ResolutionDiagnostics diagnostics,
            final TypeDescriptor pattern,
            TypeDescriptor actual,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
            final Token where,
            final TypeProjector projector) {
        final var rows = new RowInference(projector.effectSubtyping(), diagnostics);
        final var failure = new Failure();
        unify(pattern, actual, substitutions, where, rows, true, projector, true, failure);
        failure.throwIfFailed(diagnostics);
        rows.solve(substitutions, where);
    }

    static boolean tryUnifyForInference(
            final ResolutionDiagnostics diagnostics,
            final TypeDescriptor pattern,
            TypeDescriptor actual,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
            final Token where,
            final TypeProjector projector) {
        final var rows = new RowInference(projector.effectSubtyping(), diagnostics);
        final var failure = new Failure();
        if (!unify(pattern, actual, substitutions, where, rows, true, projector, true, failure)) {
            return false;
        }
        return rows.trySolve(substitutions, where);
    }

    static void unifyForInference(
            final ResolutionDiagnostics diagnostics,
            final TypeDescriptor pattern,
            TypeDescriptor actual,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
            final Token where,
            final RowInference rows,
            final TypeProjector projector) {
        final var failure = new Failure();
        unify(pattern, actual, substitutions, where, rows, true, projector, true, failure);
        failure.throwIfFailed(diagnostics);
    }

    /// Binds a contract method's receiver against the call's receiver.
    ///
    /// A read-only binder that the receiver fixes positionally accepts the receiver's top-level
    /// mutable reference unchanged: `F<&Point>` solves `A` as `&Point`, not `Point`. The receiver
    /// is the only position that gets this admission; arguments and explicit type arguments keep
    /// the ordinary admissibility rule.
    static java.util.Set<TypeParameterDescriptor> unifyReceiver(
            final ResolutionDiagnostics diagnostics,
            final TypeDescriptor pattern,
            TypeDescriptor actual,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
            final Token where,
            final RowInference rows,
            final TypeProjector projector) {
        final var admitted = new LinkedHashSet<TypeParameterDescriptor>();
        bindReceiverMutableReferences(pattern, actual, substitutions, where, admitted);
        final var failure = new Failure();
        unify(pattern, actual, substitutions, where, rows, true, projector, false, failure);
        failure.throwIfFailed(diagnostics);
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
                if (parameter.admitsMutableArguments()
                        || parameter.admitsNullableArguments()
                        || parameter.isEffectKind()
                        || parameter.isEffectRowKind()) return;
                // A nullable receiver keeps the ordinary rule; only a top-level `&T` is admitted.
                if (actual instanceof ReferenceDescriptor
                        && !actual.isNullable()
                        && substitutions.putIfAbsent(parameter, actual) == null) {
                    admitted.add(parameter);
                }
            }
            case NullableDescriptor nullable ->
                bindReceiverMutableReferences(nullable.baseType(), actual, substitutions, where, admitted);
            case ReferenceDescriptor reference ->
                bindReceiverMutableReferences(reference.baseType(), actual, substitutions, where, admitted);
            case AppliedConstructorDescriptor applied -> {
                if (!(actual instanceof AppliedConstructorDescriptor actualApplied)
                        || !applied.constructor().equals(actualApplied.constructor())) {
                    return;
                }
                bindReceiverMutableReferences(
                        applied.argument(), actualApplied.argument(), substitutions, where, admitted);
            }
            case GenericDescriptor generic -> {
                if (!(actual instanceof GenericDescriptor actualGeneric)
                        || !generic.baseType().equals(actualGeneric.baseType())
                        || generic.typeParameters().size()
                                != actualGeneric.typeParameters().size()) {
                    return;
                }
                for (int index = 0; index < generic.typeParameters().size(); index++) {
                    bindReceiverMutableReferences(
                            generic.typeParameters().get(index),
                            actualGeneric.typeParameters().get(index),
                            substitutions,
                            where,
                            admitted);
                }
            }
            case TypeConstructorDescriptor constructor -> {
                if (!(actual instanceof TypeConstructorDescriptor actualConstructor)
                        || !constructor.baseType().equals(actualConstructor.baseType())
                        || constructor.arguments().size()
                                != actualConstructor.arguments().size()) {
                    return;
                }
                for (int index = 0; index < constructor.arguments().size(); index++) {
                    bindReceiverMutableReferences(
                            constructor.arguments().get(index),
                            actualConstructor.arguments().get(index),
                            substitutions,
                            where,
                            admitted);
                }
            }
            default -> {}
        }
    }

    /// Binds the row variables of `patternEffects` from `actualEffects`.
    ///
    /// A pattern without a row variable contributes no constraint: a pure function value satisfies
    /// every row, and inclusion in the other direction belongs to assignability.
    static void bindEffectRows(
            final ResolutionDiagnostics diagnostics,
            final List<TypeDescriptor> patternEffects,
            final List<TypeDescriptor> actualEffects,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
            final Token where,
            final TypeProjector projector) {
        if (EffectRows.of(patternEffects).variables().isEmpty()) return;
        final var rows = new RowInference(projector.effectSubtyping(), diagnostics);
        final var failure = new Failure();
        unifyEffects(
                patternEffects,
                actualEffects,
                substitutions,
                where,
                rows,
                true,
                projector,
                true,
                projector.effectSubtyping(),
                failure);
        failure.throwIfFailed(diagnostics);
        rows.solve(substitutions, where);
    }

    private static boolean unify(
            final TypeDescriptor pattern,
            TypeDescriptor actual,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
            final Token where,
            final RowInference rows,
            final boolean covariant,
            final TypeProjector projector,
            final boolean bindOnly,
            final Failure failure) {
        if (bindOnly && !TypeSubstitution.containsTypeParameter(pattern)) return true;
        if (pattern instanceof TypeProjectionDescriptor projection) {
            if (actual instanceof TypeProjectionDescriptor actualProjection) {
                actual = actualProjection.bound();
            }
            return unify(
                    projection.bound(), actual, substitutions, where, rows, covariant, projector, bindOnly, failure);
        }
        if (pattern instanceof TypeParameterDescriptor parameter) {
            final var bound = substitutions.get(parameter);
            if (bound != null && !bound.equals(parameter)) {
                return unify(bound, actual, substitutions, where, rows, covariant, projector, bindOnly, failure);
            }
            if (parameter.isEffectRowKind()) {
                if (isEffectValue(actual)) {
                    rows.addLowerBound(parameter, EffectRows.asRow(actual));
                    return true;
                }
            }
            if (actual instanceof NullDescriptor) return true;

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
                return failure.fail(
                        DiagnosticCatalog.GENERIC_INFERENCE_FAILURE,
                        where,
                        "Cannot infer a type constructor for '" + parameter.name()
                                + "'; provide an explicit constructor argument.");
            }
            final var previous = substitutions.putIfAbsent(parameter, actual);
            if (previous != null
                    && !previous.equals(actual)
                    && !acceptsAny(previous, actual)
                    && !(actual instanceof ReferenceDescriptor(var baseType) && previous.equals(baseType))) {
                return failure.fail(
                        DiagnosticCatalog.GENERIC_INFERENCE_FAILURE,
                        where,
                        "Conflicting type inferences for '" + parameter.name() + "': " + previous.name() + " and "
                                + actual.name() + ".");
            }
            return true;
        }
        // Capability is not part of the type structure inference compares. A mutable argument
        // unifies with a read-only pattern by dropping its outer reference; assignability still
        // checks the direction afterward, so this cannot admit a read-only-to-mutable upgrade.
        if (!(pattern instanceof ReferenceDescriptor) && actual instanceof ReferenceDescriptor(var baseType)) {
            actual = baseType;
        }
        if (pattern instanceof AppliedConstructorDescriptor applied) {
            if (actual instanceof ReferenceDescriptor reference) actual = reference.baseType();
            if (actual instanceof AppliedConstructorDescriptor actualApplied) {
                if (!applied.constructor().equals(actualApplied.constructor())) {
                    if (!unify(
                            applied.constructor(),
                            actualApplied.constructor(),
                            substitutions,
                            where,
                            rows,
                            covariant,
                            projector,
                            bindOnly,
                            failure)) {
                        return false;
                    }
                }
                return unify(
                        applied.argument(),
                        actualApplied.argument(),
                        substitutions,
                        where,
                        rows,
                        covariant,
                        projector,
                        bindOnly,
                        failure);
            }
            final var selected = substitutions.get(applied.constructor());
            if (selected instanceof TypeConstructorDescriptor constructor) {
                return unify(
                        constructor.apply(applied.argument()),
                        actual,
                        substitutions,
                        where,
                        rows,
                        covariant,
                        projector,
                        bindOnly,
                        failure);
            }
            if (actual instanceof GenericDescriptor generic
                    && generic.typeParameters().size() == 1) {
                substitutions.putIfAbsent(
                        applied.constructor(),
                        new TypeConstructorDescriptor(generic.baseType(), java.util.List.of(TypeDescriptor.ofInfer())));
                return unify(
                        applied.argument(),
                        generic.typeParameters().getFirst(),
                        substitutions,
                        where,
                        rows,
                        covariant,
                        projector,
                        bindOnly,
                        failure);
            }
            return failure.fail(
                    DiagnosticCatalog.GENERIC_INFERENCE_FAILURE,
                    where,
                    "Cannot infer the constructor parameter from this type; provide an explicit constructor argument.");
        }
        if (pattern.equals(actual)
                && !(pattern instanceof NullableDescriptor
                        || pattern instanceof ReferenceDescriptor
                        || pattern instanceof ArrayDescriptor
                        || pattern instanceof GenericDescriptor
                        || pattern instanceof FunctionDescriptor
                        || pattern instanceof EffectRowDescriptor
                        || pattern instanceof TypeParameterDescriptor parameter && parameter.isEffectRowKind()))
            return true;
        if (pattern instanceof NullableDescriptor nullablePattern) {
            if (actual instanceof NullDescriptor) return true;
            final var actualBase =
                    actual instanceof NullableDescriptor nullableActual ? nullableActual.baseType() : actual;
            return unify(
                    nullablePattern.baseType(),
                    actualBase,
                    substitutions,
                    where,
                    rows,
                    covariant,
                    projector,
                    bindOnly,
                    failure);
        }
        if (pattern instanceof ReferenceDescriptor(var baseType)) {
            final var actualBase = actual instanceof ReferenceDescriptor(var type) ? type : actual;
            return unify(baseType, actualBase, substitutions, where, rows, covariant, projector, bindOnly, failure);
        }
        if (pattern instanceof ArrayDescriptor
                && actual instanceof ReferenceDescriptor(var baseType)
                && baseType instanceof ArrayDescriptor) {
            actual = baseType;
        }
        if (pattern instanceof ArrayDescriptor(var elementType) && actual instanceof ArrayDescriptor(var actualType)) {
            return unify(elementType, actualType, substitutions, where, rows, covariant, projector, bindOnly, failure);
        }
        if (pattern instanceof GenericDescriptor genericPattern
                && actual instanceof GenericDescriptor genericActual
                && genericPattern.baseType().equals(genericActual.baseType())
                && genericPattern.typeParameters().size()
                        == genericActual.typeParameters().size()) {
            for (int i = 0; i < genericPattern.typeParameters().size(); i++) {
                if (!unify(
                        genericPattern.typeParameters().get(i),
                        genericActual.typeParameters().get(i),
                        substitutions,
                        where,
                        rows,
                        covariant,
                        projector,
                        bindOnly,
                        failure)) {
                    return false;
                }
            }
            return true;
        }
        if (pattern instanceof EffectRowDescriptor rowPattern && actual instanceof EffectRowDescriptor rowActual) {
            return unifyRowValues(
                    rowPattern,
                    rowActual,
                    substitutions,
                    where,
                    rows,
                    covariant,
                    projector,
                    bindOnly,
                    projector.effectSubtyping(),
                    failure);
        }
        if (pattern instanceof TypeConstructorDescriptor constructorPattern
                && actual instanceof TypeConstructorDescriptor constructorActual
                && constructorPattern.baseType().equals(constructorActual.baseType())
                && constructorPattern.arguments().size()
                        == constructorActual.arguments().size()) {
            for (int i = 0; i < constructorPattern.arguments().size(); i++) {
                if (!unify(
                        constructorPattern.arguments().get(i),
                        constructorActual.arguments().get(i),
                        substitutions,
                        where,
                        rows,
                        covariant,
                        projector,
                        bindOnly,
                        failure)) {
                    return false;
                }
            }
            return true;
        }
        if (pattern instanceof FunctionDescriptor functionPattern
                && actual instanceof FunctionDescriptor functionActual
                && functionPattern.arity() == functionActual.arity()
                && (functionPattern.receiverType() == null) == (functionActual.receiverType() == null)) {
            if (functionPattern.receiverType() != null) {
                if (!unify(
                        functionPattern.receiverType(),
                        functionActual.receiverType(),
                        substitutions,
                        where,
                        rows,
                        covariant,
                        projector,
                        bindOnly,
                        failure)) {
                    return false;
                }
            }
            for (int i = 0; i < functionPattern.arity(); i++) {
                if (!unify(
                        functionPattern.parameters().get(i),
                        functionActual.parameters().get(i),
                        substitutions,
                        where,
                        rows,
                        !covariant,
                        projector,
                        bindOnly,
                        failure)) {
                    return false;
                }
            }
            if (!unify(
                    functionPattern.returnType(),
                    functionActual.returnType(),
                    substitutions,
                    where,
                    rows,
                    covariant,
                    projector,
                    bindOnly,
                    failure)) {
                return false;
            }
            return unifyEffects(
                    functionPattern.raisedEffects(),
                    functionActual.raisedEffects(),
                    substitutions,
                    where,
                    rows,
                    covariant,
                    projector,
                    bindOnly,
                    projector.effectSubtyping(),
                    failure);
        }
        if (pattern instanceof GenericDescriptor genericPattern
                && actual instanceof GenericDescriptor genericActual
                && !genericPattern.baseType().equals(genericActual.baseType())) {

            final var projected = projector.projectTo(genericActual, genericPattern.baseType());

            if (projected.isPresent()) {
                return unify(
                        pattern, projected.get(), substitutions, where, rows, covariant, projector, bindOnly, failure);
            }
        }
        if (pattern.equals(actual)) return true;
        if (!pattern.equals(actual)
                && !(actual instanceof ReferenceDescriptor(var baseType) && pattern.equals(baseType))) {
            return failure.fail(
                    DiagnosticCatalog.TYPE_MISMATCH_OR_FAILED_INFERENCE,
                    where,
                    "Expected " + TypeFormatter.format(pattern) + ", found " + TypeFormatter.format(actual) + ".");
        }
        return true;
    }

    private static boolean isEffectValue(final TypeDescriptor type) {
        return type instanceof EffectRowDescriptor
                || type instanceof TypeParameterDescriptor parameter
                        && (parameter.isEffectKind() || parameter.isEffectRowKind());
    }

    private static boolean unifyEffects(
            final List<TypeDescriptor> patternEffects,
            final List<TypeDescriptor> actualEffects,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
            final Token where,
            final RowInference rows,
            final boolean covariant,
            final TypeProjector projector,
            final boolean bindOnly,
            final EffectSubtyping subtyping,
            final Failure failure) {
        final var patternRow = EffectRows.of(patternEffects);
        final var actualRow = EffectRows.of(actualEffects);
        final var patternVariables = new LinkedHashSet<>(patternRow.variables());
        if (patternVariables.isEmpty()) {
            if (covariant) {
                for (final var effect : actualRow.effects()) {
                    if (!matchesAnyEffect(
                            patternRow.effects(),
                            effect,
                            substitutions,
                            where,
                            rows,
                            covariant,
                            projector,
                            bindOnly,
                            subtyping,
                            failure)) {
                        if (failure.failed) return false;
                        return rowError(effect, where, true, failure);
                    }
                }
            } else {
                for (final var effect : patternRow.effects()) {
                    if (!matchesAnyEffect(
                            actualRow.effects(),
                            effect,
                            substitutions,
                            where,
                            rows,
                            covariant,
                            projector,
                            bindOnly,
                            subtyping,
                            failure)) {
                        if (failure.failed) return false;
                        return rowError(effect, where, false, failure);
                    }
                }
            }
            return true;
        }
        if (covariant) {
            final var matched = new LinkedHashSet<TypeDescriptor>();
            for (final var effect : actualRow.effects()) {
                if (matchesAnyEffect(
                        patternRow.effects(),
                        effect,
                        substitutions,
                        where,
                        rows,
                        covariant,
                        projector,
                        bindOnly,
                        subtyping,
                        failure)) {
                    matched.add(effect);
                } else if (failure.failed) {
                    return false;
                }
            }
            final var lowerBound = actualRow.withoutEffects(matched);
            for (final var variable : patternVariables) {
                rows.addLowerBound(variable, lowerBound);
            }
            return true;
        }
        for (final var variable : patternVariables) {
            rows.addUpperBound(variable, actualRow);
        }
        for (final var effect : patternRow.effects()) {
            final var matched = matchesAnyEffect(
                    actualRow.effects(),
                    effect,
                    substitutions,
                    where,
                    rows,
                    covariant,
                    projector,
                    bindOnly,
                    subtyping,
                    failure);
            if (failure.failed) return false;
            if (!matched && actualRow.variables().isEmpty()) {
                return rowError(effect, where, false, failure);
            }
        }
        return true;
    }

    /// Matches one fixed effect against a list of fixed effects, binding open application
    /// arguments through the ordinary type unifier. Exact identity and declared `under` ancestry
    /// still decide non-generic labels; generic applications additionally compare their base and
    /// unify their positional arguments.
    private static boolean matchesAnyEffect(
            final List<TypeDescriptor> candidates,
            final TypeDescriptor effect,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
            final Token where,
            final RowInference rows,
            final boolean covariant,
            final TypeProjector projector,
            final boolean bindOnly,
            final EffectSubtyping subtyping,
            final Failure failure) {
        for (final var candidate : candidates) {
            if (matchesEffect(
                    candidate,
                    effect,
                    substitutions,
                    where,
                    rows,
                    covariant,
                    projector,
                    bindOnly,
                    subtyping,
                    failure)) {
                return true;
            }
            if (failure.failed) return false;
        }
        return false;
    }

    private static boolean matchesEffect(
            final TypeDescriptor pattern,
            final TypeDescriptor effect,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
            final Token where,
            final RowInference rows,
            final boolean covariant,
            final TypeProjector projector,
            final boolean bindOnly,
            final EffectSubtyping subtyping,
            final Failure failure) {
        if (subtyping.isSubtype(effect, pattern)) return true;
        if (pattern instanceof TypeParameterDescriptor parameter && isEffectValue(effect)) {
            return unify(parameter, effect, substitutions, where, rows, covariant, projector, bindOnly, failure);
        }
        if (!(pattern instanceof GenericDescriptor patternGeneric)
                || !(effect instanceof GenericDescriptor effectGeneric)
                || !patternGeneric.baseType().equals(effectGeneric.baseType())
                || patternGeneric.typeParameters().size()
                        != effectGeneric.typeParameters().size()) {
            return false;
        }
        for (int i = 0; i < patternGeneric.typeParameters().size(); i++) {
            if (!unify(
                    patternGeneric.typeParameters().get(i),
                    effectGeneric.typeParameters().get(i),
                    substitutions,
                    where,
                    rows,
                    covariant,
                    projector,
                    bindOnly,
                    failure)) {
                return false;
            }
        }
        return true;
    }

    private static boolean unifyRowValues(
            final EffectRowDescriptor pattern,
            final EffectRowDescriptor actual,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
            final Token where,
            final RowInference rows,
            final boolean covariant,
            final TypeProjector projector,
            final boolean bindOnly,
            final EffectSubtyping subtyping,
            final Failure failure) {
        final var patternVariables = new LinkedHashSet<>(pattern.variables());
        if (patternVariables.isEmpty()) {
            if (covariant) {
                for (final var effect : actual.effects()) {
                    if (!matchesAnyEffect(
                            pattern.effects(),
                            effect,
                            substitutions,
                            where,
                            rows,
                            covariant,
                            projector,
                            bindOnly,
                            subtyping,
                            failure)) {
                        if (failure.failed) return false;
                        return rowError(effect, where, true, failure);
                    }
                }
            } else {
                for (final var effect : pattern.effects()) {
                    if (!matchesAnyEffect(
                            actual.effects(),
                            effect,
                            substitutions,
                            where,
                            rows,
                            covariant,
                            projector,
                            bindOnly,
                            subtyping,
                            failure)) {
                        if (failure.failed) return false;
                        return rowError(effect, where, false, failure);
                    }
                }
            }
            return true;
        }
        if (covariant) {
            final var matched = new LinkedHashSet<TypeDescriptor>();
            for (final var effect : actual.effects()) {
                if (matchesAnyEffect(
                        pattern.effects(),
                        effect,
                        substitutions,
                        where,
                        rows,
                        covariant,
                        projector,
                        bindOnly,
                        subtyping,
                        failure)) {
                    matched.add(effect);
                } else if (failure.failed) {
                    return false;
                }
            }
            final var lowerBound = actual.withoutEffects(matched);
            for (final var variable : patternVariables) {
                rows.addLowerBound(variable, lowerBound);
            }
            return true;
        }
        for (final var variable : patternVariables) {
            rows.addUpperBound(variable, actual);
        }
        for (final var effect : pattern.effects()) {
            final var matched = matchesAnyEffect(
                    actual.effects(),
                    effect,
                    substitutions,
                    where,
                    rows,
                    covariant,
                    projector,
                    bindOnly,
                    subtyping,
                    failure);
            if (failure.failed) return false;
            if (!matched && actual.variables().isEmpty()) {
                return rowError(effect, where, false, failure);
            }
        }
        return true;
    }

    private static boolean rowError(
            final TypeDescriptor effect, final Token where, final boolean covariant, final Failure failure) {
        return failure.fail(
                DiagnosticCatalog.INVALID_EFFECT_DECLARATION,
                where,
                "Effect '" + TypeFormatter.format(effect) + "' is not permitted "
                        + (covariant ? "by the expected performs clause." : "by this callback position."));
    }

    private static boolean acceptsAny(final TypeDescriptor expected, final TypeDescriptor actual) {
        if (expected instanceof AnyDescriptor) {
            return !(actual instanceof NullableDescriptor || actual instanceof NullDescriptor);
        }
        return expected instanceof NullableDescriptor(var baseType) && baseType instanceof AnyDescriptor;
    }
}
