package com.maruseron.zeron.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class TypeSubstitution {
    private TypeSubstitution() {}

    public static TypeDescriptor substitute(final TypeDescriptor type,
                                             final Map<TypeParameterDescriptor, TypeDescriptor> substitutions) {
        return substitute(type, substitutions, Map.of());
    }

    /// Substitutes type arguments and forwards call-site witness bindings for bound witness
    /// variables owned by a substituted type parameter.
    public static TypeDescriptor substitute(final TypeDescriptor type,
                                             final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
                                             final Map<TypeParameterDescriptor, List<WitnessReference>> witnessIndexes) {
        final var witnesses = witnessIndexes == null ? Map.<TypeParameterDescriptor, List<WitnessReference>>of() : witnessIndexes;
        return switch (type) {
            case TypeParameterDescriptor parameter -> {
                final var substituted = substitutions.get(parameter);
                yield substituted != null ? substituted
                        : parameter.openedActualType() != null ? parameter.openedActualType()
                        : parameter;
            }
            case EffectRowDescriptor row -> {
                final var effects = new ArrayList<TypeDescriptor>();
                final var variables = new ArrayList<TypeParameterDescriptor>();
                for (final var effect : row.effects()) {
                    final var substituted = substitute(effect, substitutions, witnesses);
                    if (substituted instanceof EffectRowDescriptor substitutedRow) {
                        effects.addAll(substitutedRow.effects());
                        variables.addAll(substitutedRow.variables());
                    } else {
                        effects.add(substituted);
                    }
                }
                for (final var variable : row.variables()) {
                    final var substituted = substitutions.get(variable);
                    if (substituted == null) {
                        variables.add(variable);
                        continue;
                    }
                    final var substitutedRow = EffectRows.asRow(substituted);
                    effects.addAll(substitutedRow.effects());
                    variables.addAll(substitutedRow.variables());
                }
                yield new EffectRowDescriptor(effects, variables);
            }
            case AppliedConstructorDescriptor applied -> {
                final var constructor = substitutions.get(applied.constructor());
                if (constructor instanceof TypeConstructorDescriptor typeConstructor) {
                    yield typeConstructor.apply(substitute(applied.argument(), substitutions, witnesses));
                }
                final var resolvedConstructor = constructor instanceof TypeParameterDescriptor parameter
                        && parameter.isHigherKinded()
                        ? parameter
                        : applied.constructor();
                yield new AppliedConstructorDescriptor(resolvedConstructor,
                        substitute(applied.argument(), substitutions, witnesses));
            }
            case TypeConstructorDescriptor constructor -> new TypeConstructorDescriptor(
                    constructor.baseType(), constructor.arguments().stream()
                            .map(argument -> substitute(argument, substitutions, witnesses)).toList());
            case NullableDescriptor nullable ->
                    substitute(nullable.baseType(), substitutions, witnesses).toNullable();
            case ReferenceDescriptor reference ->
                    new ReferenceDescriptor(substitute(reference.baseType(), substitutions, witnesses));
            case ArrayDescriptor array ->
                    TypeDescriptor.arrayOf(substitute(array.elementType(), substitutions, witnesses));
            // ZEP-0237: a multi-parameter application keeps its per-position qualifiers through a
            // substitution, so a substituted `Map<scoped K, scoped V>` still answers each position.
            case GenericDescriptor generic -> new GenericDescriptor(generic.baseType(),
                    generic.typeParameters().stream()
                            .map(argument -> substitute(argument, substitutions, witnesses))
                            .toList(), generic.isScoped(), generic.isOnce(),
                    generic.scopedPositions(), generic.oncePositions(),
                    substituteWitnesses(generic.witnessArguments(), substitutions, witnesses));
            case TypeProjectionDescriptor projection -> new TypeProjectionDescriptor(
                    projection.kind(), substitute(projection.bound(), substitutions, witnesses));
            case CapturedTypeDescriptor capture -> new CapturedTypeDescriptor(capture.id(),
                    substitute(capture.lowerBound(), substitutions, witnesses),
                    substitute(capture.upperBound(), substitutions, witnesses));
            case FunctionDescriptor function -> {
                final var typeParameters = new java.util.ArrayList<TypeParameterDescriptor>();
                for (final var parameter : function.typeParameters()) {
                    final var replacement = substitutions.get(parameter);
                    if (replacement instanceof TypeParameterDescriptor replacementParameter) {
                        typeParameters.add(replacementParameter);
                        continue;
                    }
                    if (substitutions.containsKey(parameter)) continue;
                    final var copy = new TypeParameterDescriptor(parameter.scopeId(), parameter.name(),
                            parameter.bounds().stream()
                                    .map(bound -> substitute(bound, substitutions, witnesses))
                                    .toList(), parameter.isHigherKinded(), parameter.variance(),
                            parameter.admitsNullableArguments(), parameter.isEffectKind(),
                            parameter.isEffectRowKind(), parameter.admitsMutableArguments(),
                            parameter.isReified());
                    copy.copyCanonicalBoundsFrom(parameter);
                    copy.initializeWitnessBinders(parameter.witnessBinders().stream()
                            .map(binder -> binder.withContract(
                                    substitute(binder.contract(), substitutions, witnesses)))
                            .toList());
                    if (parameter.isStoredExistential()) copy.markStoredExistential();
                    if (parameter.admitsImmutableArguments()) copy.markImmutableArguments();
                    if (parameter.admitsScopedArguments()) copy.markScopedArguments();
                    if (parameter.admitsOnceArguments()) copy.markOnceArguments();
                    typeParameters.add(copy);
                }
                final var returnType = substitute(function.returnType(), substitutions, witnesses);
                final var parameters = function.parameters().stream()
                        .map(parameter -> substitute(parameter, substitutions, witnesses)).toList();
                final var effects = function.raisedEffects().stream()
                        .map(effect -> substitute(effect, substitutions, witnesses)).toList();
                if (function.isHandler()) {
                    yield inheritScopedSignature(TypeDescriptor.handlerOf(returnType,
                            function.handledEffects().stream()
                                    .map(effect -> substitute(effect, substitutions, witnesses)).toList(), effects), function);
                }
                if (function.receiverType() != null) {
                    yield inheritScopedSignature(TypeDescriptor.receiverFunctionOf(function.name(),
                            substitute(function.receiverType(), substitutions, witnesses), returnType,
                            parameters, typeParameters, effects)
                            .withHiddenSlots(function.hiddenEvidenceCount(), function.hiddenDescriptorCount()), function);
                }
                yield inheritScopedSignature(TypeDescriptor.functionWithEffectsOf(function.name(), returnType,
                        parameters, typeParameters, effects)
                        .withHiddenSlots(function.hiddenEvidenceCount(), function.hiddenDescriptorCount()), function);
            }
            default -> type;
        };
    }

    private static FunctionDescriptor inheritScopedSignature(final FunctionDescriptor copy,
                                                              final FunctionDescriptor source) {
        return copy.withScopedSignature(source.scopedParameterFlags(),
                source.scopedReceiver(), source.scopedResult())
                .withAffinitySignature(source.onceParameterFlags(), source.onceReceiver(),
                        source.onceResult(), source.borrowReceiver())
                .withParameterModes(source.parameterModes(), source.borrowOnceParameterFlags());
    }

    /** Maps a declaration's type parameters to the arguments of an applied use of that declaration. */
    public static Map<TypeParameterDescriptor, TypeDescriptor> substitutionsFor(
            final List<TypeParameterDescriptor> parameters, final TypeDescriptor appliedType) {
        final var base = appliedType instanceof ReferenceDescriptor reference
                ? reference.baseType() : appliedType;
        if (!(base instanceof GenericDescriptor generic)
                || generic.typeParameters().size() != parameters.size()) return Map.of();
        final var substitutions = new java.util.LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        for (int index = 0; index < parameters.size(); index++) {
            substitutions.put(parameters.get(index), generic.typeParameters().get(index));
        }
        return substitutions;
    }

    public static TypeDescriptor erase(final TypeDescriptor type) {
        return switch (type) {
            case TypeParameterDescriptor _ -> TypeDescriptor.ofName("java.lang.Object");
            case AppliedConstructorDescriptor _ -> TypeDescriptor.ofName("java.lang.Object");
            case TypeConstructorDescriptor _ -> TypeDescriptor.ofName("java.lang.Object");
            case NullableDescriptor nullable -> erase(nullable.baseType()).toNullable();
            case ReferenceDescriptor reference -> new ReferenceDescriptor(erase(reference.baseType()));
            case ArrayDescriptor array -> TypeDescriptor.arrayOf(erase(array.elementType()));
            case NominalDescriptor nominal when NewtypeRepresentations.isNewtype(nominal.name()) ->
                    erase(NewtypeRepresentations.resolve(nominal));
            case GenericDescriptor generic when NewtypeRepresentations.isNewtype(generic.baseType().name()) ->
                    erase(NewtypeRepresentations.resolve(generic));
            case GenericDescriptor generic -> StoredExistentialSupport.requiresHolder(generic)
                    ? StoredExistentialSupport.holderType(generic) : generic.baseType();
            case TypeProjectionDescriptor projection -> erase(projection.bound());
            case CapturedTypeDescriptor capture -> erase(capture.upperBound());
            case EffectRowDescriptor _ -> EffectRowDescriptor.empty();
            case FunctionDescriptor function -> inheritScopedSignature(function.isHandler()
                    ? TypeDescriptor.handlerOf(erase(function.returnType()),
                            function.handledEffects().stream().map(TypeSubstitution::erase).toList(),
                            function.raisedEffects().stream().map(TypeSubstitution::erase).toList())
                    : function.isReceiverFunction()
                            ? TypeDescriptor.receiverFunctionOf(function.name(), erase(function.receiverType()),
                                    erase(function.returnType()),
                                    function.parameters().stream().map(TypeSubstitution::erase).toList(),
                                    List.of(), function.raisedEffects().stream().map(TypeSubstitution::erase).toList())
                                    .withHiddenSlots(function.hiddenEvidenceCount(), function.hiddenDescriptorCount())
                            : TypeDescriptor.functionWithEffectsOf(
                                    function.name(), erase(function.returnType()),
                                    function.parameters().stream().map(TypeSubstitution::erase).toList(),
                                    List.of(), function.raisedEffects().stream().map(TypeSubstitution::erase).toList())
                                    .withHiddenSlots(function.hiddenEvidenceCount(), function.hiddenDescriptorCount()), function);
            default -> type;
        };
    }

    private static List<List<WitnessReference>> substituteWitnesses(
            final List<List<WitnessReference>> witnesses,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
            final Map<TypeParameterDescriptor, List<WitnessReference>> witnessIndexes) {
        if (witnesses.isEmpty()) return List.of();
        final var result = new ArrayList<List<WitnessReference>>(witnesses.size());
        for (final var position : witnesses) {
            final var substituted = new ArrayList<WitnessReference>(position.size());
            for (final var witness : position) {
                substituted.add(substituteWitness(witness, substitutions, witnessIndexes));
            }
            result.add(List.copyOf(substituted));
        }
        return List.copyOf(result);
    }

    private static WitnessReference substituteWitness(
            final WitnessReference witness,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
            final Map<TypeParameterDescriptor, List<WitnessReference>> witnessIndexes) {
        if (witness.kind() == WitnessReference.Kind.CANONICAL) {
            return WitnessReference.canonical(witness.sourceName(),
                    witness.contract() == null ? null : substitute(witness.contract(), substitutions, witnessIndexes),
                    witness.target() == null ? null : substitute(witness.target(), substitutions, witnessIndexes));
        }
        if (witness.kind() == WitnessReference.Kind.NAMED) {
            return WitnessReference.namedResolved(witness.sourceName(), witness.stableKey(),
                    witness.contract() == null ? null : substitute(witness.contract(), substitutions, witnessIndexes),
                    witness.target() == null ? null : substitute(witness.target(), substitutions, witnessIndexes));
        }
        final var owner = witness.variableOwner();
        final var bound = owner == null ? null : witnessIndexes.get(owner);
        if (bound != null && witness.binderIndex() >= 0
                && witness.binderIndex() < bound.size()
                && bound.get(witness.binderIndex()) != null) {
            final var replacement = bound.get(witness.binderIndex());
            if (replacement != witness && !replacement.equals(witness)) {
                return substituteWitness(replacement, substitutions, witnessIndexes);
            }
        }
        final var replacement = owner == null ? null : substitutions.get(owner);
        if (replacement instanceof TypeParameterDescriptor replacementParameter) {
            var binderIndex = witness.binderIndex();
            if (binderIndex >= 0 && binderIndex < replacementParameter.witnessBinders().size()) {
                final var binder = replacementParameter.witnessBinders().get(binderIndex);
                return witness.withVariableOwner(replacementParameter, binder.contract(),
                        replacementParameter);
            }
            return witness.withVariableOwner(replacementParameter,
                    witness.contract() == null ? null : substitute(witness.contract(), substitutions, witnessIndexes),
                    witness.target() == null ? null : substitute(witness.target(), substitutions, witnessIndexes));
        }
        return witness.withTypes(
                witness.contract() == null ? null : substitute(witness.contract(), substitutions, witnessIndexes),
                witness.target() == null ? null : substitute(witness.target(), substitutions, witnessIndexes));
    }

    public static TypeDescriptor widenCapture(final TypeDescriptor type) {
        return switch (type) {
            case CapturedTypeDescriptor capture -> capture.upperBound();
            case NullableDescriptor nullable -> widenCapture(nullable.baseType()).toNullable();
            default -> type;
        };
    }

    public static boolean hasUnexposableCapture(final TypeDescriptor type) {
        if (type instanceof CapturedTypeDescriptor) return false;
        if (type instanceof NullableDescriptor nullable) {
            return hasUnexposableCapture(nullable.baseType());
        }
        return containsCapture(type);
    }

    public static boolean containsCapture(final TypeDescriptor type) {
        return switch (type) {
            case CapturedTypeDescriptor _ -> true;
            case EffectRowDescriptor row -> row.effects().stream().anyMatch(TypeSubstitution::containsCapture)
                    || !row.variables().isEmpty();
            case AppliedConstructorDescriptor applied -> containsCapture(applied.argument());
            case TypeConstructorDescriptor constructor -> constructor.arguments().stream()
                    .anyMatch(TypeSubstitution::containsCapture);
            case NullableDescriptor nullable -> containsCapture(nullable.baseType());
            case ReferenceDescriptor reference -> containsCapture(reference.baseType());
            case ArrayDescriptor array -> containsCapture(array.elementType());
            case GenericDescriptor generic -> generic.typeParameters().stream()
                    .anyMatch(TypeSubstitution::containsCapture);
            case TypeProjectionDescriptor projection -> containsCapture(projection.bound());
            case FunctionDescriptor function -> (function.receiverType() != null
                    && containsCapture(function.receiverType()))
                    || containsCapture(function.returnType())
                    || function.parameters().stream().anyMatch(TypeSubstitution::containsCapture)
                    || function.raisedEffects().stream().anyMatch(TypeSubstitution::containsCapture)
                    || function.handledEffects().stream().anyMatch(TypeSubstitution::containsCapture);
            default -> false;
        };
    }

    public static boolean containsAnyTypeParameter(final TypeDescriptor type,
                                                   final java.util.Set<TypeParameterDescriptor> parameters) {
        if (parameters.isEmpty()) return false;
        return switch (type) {
            case TypeParameterDescriptor parameter -> parameters.contains(parameter);
            case EffectRowDescriptor row -> row.effects().stream()
                    .anyMatch(effect -> containsAnyTypeParameter(effect, parameters))
                    || row.variables().stream().anyMatch(parameters::contains);
            case AppliedConstructorDescriptor applied -> containsAnyTypeParameter(applied.constructor(), parameters)
                    || containsAnyTypeParameter(applied.argument(), parameters);
            case TypeConstructorDescriptor constructor -> constructor.arguments().stream()
                    .anyMatch(argument -> containsAnyTypeParameter(argument, parameters));
            case NullableDescriptor nullable -> containsAnyTypeParameter(nullable.baseType(), parameters);
            case ReferenceDescriptor reference -> containsAnyTypeParameter(reference.baseType(), parameters);
            case ArrayDescriptor array -> containsAnyTypeParameter(array.elementType(), parameters);
            case GenericDescriptor generic -> generic.typeParameters().stream()
                    .anyMatch(argument -> containsAnyTypeParameter(argument, parameters));
            case TypeProjectionDescriptor projection -> containsAnyTypeParameter(projection.bound(), parameters);
            case CapturedTypeDescriptor capture -> containsAnyTypeParameter(capture.lowerBound(), parameters)
                    || containsAnyTypeParameter(capture.upperBound(), parameters);
            case FunctionDescriptor function -> (function.receiverType() != null
                    && containsAnyTypeParameter(function.receiverType(), parameters))
                    || containsAnyTypeParameter(function.returnType(), parameters)
                    || function.parameters().stream()
                            .anyMatch(parameter -> containsAnyTypeParameter(parameter, parameters))
                    || function.raisedEffects().stream()
                            .anyMatch(effect -> containsAnyTypeParameter(effect, parameters))
                    || function.handledEffects().stream()
                            .anyMatch(effect -> containsAnyTypeParameter(effect, parameters));
            default -> false;
        };
    }

    public static boolean containsTypeParameter(final TypeDescriptor type) {
        return switch (type) {
            case TypeParameterDescriptor _ -> true;
            case EffectRowDescriptor row -> row.effects().stream()
                    .anyMatch(TypeSubstitution::containsTypeParameter)
                    || !row.variables().isEmpty();
            case AppliedConstructorDescriptor applied -> containsTypeParameter(applied.constructor())
                    || containsTypeParameter(applied.argument());
            case TypeConstructorDescriptor constructor -> constructor.arguments().stream()
                    .anyMatch(TypeSubstitution::containsTypeParameter);
            case NullableDescriptor nullable -> containsTypeParameter(nullable.baseType());
            case ReferenceDescriptor reference -> containsTypeParameter(reference.baseType());
            case ArrayDescriptor array -> containsTypeParameter(array.elementType());
            case GenericDescriptor generic -> generic.typeParameters().stream()
                    .anyMatch(TypeSubstitution::containsTypeParameter);
            case TypeProjectionDescriptor projection -> containsTypeParameter(projection.bound());
            case CapturedTypeDescriptor capture -> containsTypeParameter(capture.lowerBound())
                    || containsTypeParameter(capture.upperBound());
            case FunctionDescriptor function -> (function.receiverType() != null
                    && containsTypeParameter(function.receiverType()))
                    || containsTypeParameter(function.returnType())
                    || function.parameters().stream().anyMatch(TypeSubstitution::containsTypeParameter)
                    || function.raisedEffects().stream().anyMatch(TypeSubstitution::containsTypeParameter)
                    || function.handledEffects().stream().anyMatch(TypeSubstitution::containsTypeParameter);
            default -> false;
        };
    }
}