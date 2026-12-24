package com.maruseron.zeron.domain;

import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

public final class FunctionDescriptor implements TypeDescriptor {
    private final String name;
    private final TypeDescriptor receiverType;
    private final TypeDescriptor returnType;
    private final List<TypeDescriptor> parameters;
    private final List<TypeParameterDescriptor> typeParameters;
    private List<TypeDescriptor> raisedEffects;
    private List<TypeDescriptor> handledEffects;
    private final boolean handlerShape;
    private int hiddenEvidenceCount;
    private int hiddenDescriptorCount;
    private List<Boolean> scopedParameters = List.of();
    private boolean scopedReceiver;
    private boolean scopedResult;
    /// ZEP-0236: one mode per parameter, replacing the parallel `once` boolean list.
    private List<ParameterMode> parameterModes = List.of();
    /// A `borrow once T` parameter borrows an at-most-once element view. The `once` qualifier
    /// travels with the borrow mode; it does not turn the mode into `ONCE`.
    private List<Boolean> borrowOnceParameters = List.of();
    private boolean onceReceiver;
    private boolean onceResult;
    private boolean borrowReceiver;

    FunctionDescriptor(String name, TypeDescriptor returnType, List<TypeDescriptor> parameters) {
        this(name, returnType, parameters, List.of(), List.of(), List.of());
    }

    FunctionDescriptor(String name, TypeDescriptor returnType, List<TypeDescriptor> parameters,
                       List<TypeParameterDescriptor> typeParameters) {
        this(name, returnType, parameters, typeParameters, List.of(), List.of());
    }

    FunctionDescriptor(String name, TypeDescriptor returnType, List<TypeDescriptor> parameters,
                       List<TypeParameterDescriptor> typeParameters, List<TypeDescriptor> raisedEffects) {
        this(name, returnType, parameters, typeParameters, raisedEffects, List.of());
    }

    FunctionDescriptor(String name, TypeDescriptor returnType, List<TypeDescriptor> parameters,
                       List<TypeParameterDescriptor> typeParameters, List<TypeDescriptor> raisedEffects,
                       List<TypeDescriptor> handledEffects) {
        this(name, null, returnType, parameters, typeParameters, raisedEffects, handledEffects, false);
    }

    FunctionDescriptor(String name, TypeDescriptor receiverType, TypeDescriptor returnType,
                       List<TypeDescriptor> parameters,
                       List<TypeParameterDescriptor> typeParameters, List<TypeDescriptor> raisedEffects,
                       List<TypeDescriptor> handledEffects, boolean handlerShape) {
        this.name = name;
        this.receiverType = receiverType;
        this.returnType = returnType;
        this.parameters = List.copyOf(parameters);
        this.typeParameters = List.copyOf(typeParameters);
        this.raisedEffects = handlerShape ? normalizedEffects(raisedEffects)
                : EffectRows.normalize(raisedEffects);
        this.handledEffects = normalizedEffects(handledEffects);
        this.handlerShape = handlerShape;
    }

    private static List<TypeDescriptor> normalizedEffects(final List<TypeDescriptor> effects) {
        return effects.stream().sorted(java.util.Comparator.comparing(TypeFormatter::format))
                .toList();
    }

    public String name() {
        return name;
    }

    public TypeDescriptor receiverType() {
        return receiverType;
    }

    public boolean isReceiverFunction() {
        return receiverType != null;
    }

    public List<TypeDescriptor> invocationParameters() {
        if (receiverType == null) return parameters;
        final var invocationParameters = new java.util.ArrayList<TypeDescriptor>(parameters.size() + 1);
        invocationParameters.add(receiverType);
        invocationParameters.addAll(parameters);
        return List.copyOf(invocationParameters);
    }

    @Override
    public String descriptor() {
        // function annotation + arity
        return (receiverType == null ? "" : "@" + receiverType.descriptor() + " ")
                + "$ " + parameters.size() + " "
                // parameters in order
                + parameters.stream()
                .map(TypeDescriptor::descriptor).collect(Collectors.joining(" ")) + " "
                // return type !
                + returnType;
    }

    public TypeDescriptor returnType() {
        return returnType;
    }

    public List<TypeDescriptor> parameters() {
        return parameters;
    }

    public List<TypeParameterDescriptor> typeParameters() {
        return typeParameters;
    }

    /// Number of hidden evidence slots the polymorphic adapter invocation receives after its
    /// source parameters. Zero for ordinary functions and rank-2 values without bounds.
    public int hiddenEvidenceCount() {
        return hiddenEvidenceCount;
    }

    /// Number of hidden AppliedTypeDescriptor slots the polymorphic adapter invocation receives
    /// after the evidence slots.
    public int hiddenDescriptorCount() {
        return hiddenDescriptorCount;
    }

    public boolean hasHiddenSlots() {
        return hiddenEvidenceCount > 0 || hiddenDescriptorCount > 0;
    }

    /// Records the hidden invocation slots for a rank-2 function type. The counts are ABI metadata;
    /// they do not participate in descriptor equality because the source binder list already does.
    public FunctionDescriptor withHiddenSlots(final int evidenceCount, final int descriptorCount) {
        if (evidenceCount < 0 || descriptorCount < 0) {
            throw new IllegalArgumentException("Hidden slot counts cannot be negative.");
        }
        hiddenEvidenceCount = evidenceCount;
        hiddenDescriptorCount = descriptorCount;
        return this;
    }

    /// Scopedness is source-level flow metadata, not part of the JVM descriptor. Keeping it off
    /// descriptor equality lets a scoped and an unscoped declaration share overload identity while
    /// call validation still compares the flags explicitly.
    public FunctionDescriptor withScopedSignature(final List<Boolean> parameterFlags,
                                                   final boolean scopedReceiver,
                                                   final boolean scopedResult) {
        if (parameterFlags.size() != parameters.size()) {
            throw new IllegalArgumentException("Scoped parameter flags must match the parameter count.");
        }
        scopedParameters = List.copyOf(parameterFlags);
        this.scopedReceiver = scopedReceiver;
        this.scopedResult = scopedResult;
        return this;
    }

    public List<Boolean> scopedParameterFlags() {
        if (!scopedParameters.isEmpty()) return scopedParameters;
        return java.util.Collections.nCopies(parameters.size(), false);
    }

    public boolean isScopedParameter(final int index) {
        return index >= 0 && index < scopedParameters.size() && scopedParameters.get(index);
    }

    public boolean scopedReceiver() {
        return scopedReceiver;
    }

    public boolean scopedResult() {
        return scopedResult;
    }

    /// Affinity is source-level flow metadata, like scopedness: it stays off descriptor equality so
    /// a consuming and a reusable declaration can share overload identity while call validation and
    /// contract conformance still compare the flags explicitly.
    public FunctionDescriptor withAffinitySignature(final List<Boolean> parameterFlags,
                                                     final boolean onceReceiver,
                                                     final boolean onceResult,
                                                     final boolean borrowReceiver) {
        if (parameterFlags.size() != parameters.size()) {
            throw new IllegalArgumentException("Once parameter flags must match the parameter count.");
        }
        final var modes = parameterFlags.stream()
                .map(flag -> flag ? ParameterMode.ONCE : ParameterMode.ORDINARY)
                .toList();
        parameterModes = modes;
        borrowOnceParameters = java.util.Collections.nCopies(parameters.size(), false);
        this.onceReceiver = onceReceiver;
        this.onceResult = onceResult;
        this.borrowReceiver = borrowReceiver;
        return this;
    }

    /// ZEP-0236: the per-parameter mode list. `borrowOnceFlags` marks a `borrow once T` parameter,
    /// whose mode is `BORROW` and whose `once` qualifier describes the borrowed element view.
    public FunctionDescriptor withParameterModes(final List<ParameterMode> modes,
                                                  final List<Boolean> borrowOnceFlags) {
        if (modes.size() != parameters.size()) {
            throw new IllegalArgumentException("Parameter modes must match the parameter count.");
        }
        if (borrowOnceFlags.size() != parameters.size()) {
            throw new IllegalArgumentException("Borrow-once flags must match the parameter count.");
        }
        parameterModes = List.copyOf(modes);
        borrowOnceParameters = List.copyOf(borrowOnceFlags);
        return this;
    }

    public List<ParameterMode> parameterModes() {
        if (!parameterModes.isEmpty()) return parameterModes;
        return java.util.Collections.nCopies(parameters.size(), ParameterMode.ORDINARY);
    }

    public ParameterMode parameterMode(final int index) {
        if (index < 0 || index >= parameterModes.size()) return ParameterMode.ORDINARY;
        return parameterModes.get(index);
    }

    public List<Boolean> borrowOnceParameterFlags() {
        if (!borrowOnceParameters.isEmpty()) return borrowOnceParameters;
        return java.util.Collections.nCopies(parameters.size(), false);
    }

    public List<Boolean> onceParameterFlags() {
        return parameterModes().stream().map(mode -> mode == ParameterMode.ONCE).toList();
    }

    public boolean isOnceParameter(final int index) {
        return parameterMode(index) == ParameterMode.ONCE;
    }

    public boolean isBorrowParameter(final int index) {
        return parameterMode(index) == ParameterMode.BORROW;
    }

    public boolean isBorrowOnceParameter(final int index) {
        return isBorrowParameter(index) && index < borrowOnceParameters.size()
                && borrowOnceParameters.get(index);
    }

    /// Whether the call consumes its receiver binding.
    public boolean onceReceiver() {
        return onceReceiver;
    }

    /// Whether the result is a fresh affine value rather than a reusable one.
    public boolean onceResult() {
        return onceResult;
    }

    /// Whether the method inspects a sealed affine receiver without consuming it.
    public boolean borrowReceiver() {
        return borrowReceiver;
    }

    /// ZEP-0253: the receiver qualification that keys a receiver-context contract variant.
    public ReceiverContext receiverContext() {
        return ReceiverContext.of(this);
    }

    /// ZEP-0253: the JVM method name for this receiver context. Ordinary variants keep the
    /// source name; non-ordinary variants use their stable context suffix.
    public String contextJvmName(final String sourceName) {
        return receiverContext().jvmName(sourceName);
    }

    /// Type parameters a caller may write explicitly. Lowered anonymous existentials are part of
    /// the signature and ABI, but they are inferred from arguments rather than supplied by the
    /// caller.
    public List<TypeParameterDescriptor> explicitTypeParameters() {
        return typeParameters.stream().filter(parameter -> !parameter.isAnonymousExistential()).toList();
    }

    public List<TypeParameterDescriptor> anonymousExistentialTypeParameters() {
        return typeParameters.stream().filter(TypeParameterDescriptor::isAnonymousExistential).toList();
    }

    public List<TypeDescriptor> raisedEffects() {
        return raisedEffects;
    }

    public List<TypeDescriptor> handledEffects() {
        return handledEffects;
    }

    /// Replaces the raised-effect row, for example after expanding an effect-row alias. Alias names
    /// never become part of the descriptor; the declaration records the expanded identity.
    public FunctionDescriptor withRaisedEffects(final List<TypeDescriptor> effects) {
        raisedEffects = handlerShape ? normalizedEffects(effects) : EffectRows.normalize(effects);
        return this;
    }

    /// Replaces the handled-effect set of a handler type after alias expansion.
    public FunctionDescriptor withHandledEffects(final List<TypeDescriptor> effects) {
        handledEffects = normalizedEffects(effects);
        return this;
    }

    public boolean isHandler() {
        return !handledEffects.isEmpty() || handlerShape;
    }

    FunctionDescriptor asHandler() {
        return new FunctionDescriptor(name, null, returnType, parameters, typeParameters, raisedEffects,
                handledEffects, true).withScopedSignature(scopedParameterFlags(), scopedReceiver, scopedResult)
                .withAffinitySignature(onceParameterFlags(), onceReceiver, onceResult, borrowReceiver)
                .withParameterModes(parameterModes(), borrowOnceParameterFlags());
    }

    public boolean isGeneric() {
        return !typeParameters.isEmpty();
    }

    public int arity() {
        return parameters().size();
    }

    public boolean isLambda() {
        return name.isEmpty();
    }

    public FunctionDescriptor toReturnType(final TypeDescriptor returnType) {
        return new FunctionDescriptor(name, receiverType, returnType, parameters, typeParameters, raisedEffects,
                handledEffects, handlerShape).withHiddenSlots(hiddenEvidenceCount, hiddenDescriptorCount)
                .withScopedSignature(scopedParameterFlags(), scopedReceiver, scopedResult)
                .withAffinitySignature(onceParameterFlags(), onceReceiver, onceResult, borrowReceiver)
                .withParameterModes(parameterModes(), borrowOnceParameterFlags());
    }

    @Override
    public boolean equals(Object obj) {
        if (obj == this) return true;
        if (!(obj instanceof FunctionDescriptor that)) return false;
         return Objects.equals(this.receiverType, that.receiverType) &&
             Objects.equals(this.parameters, that.parameters) &&
             sameTypeParameters(this.typeParameters, that.typeParameters) &&
               Objects.equals(this.returnType, that.returnType) &&
             this.handlerShape == that.handlerShape &&
             (handlerShape
                 ? new java.util.HashSet<>(raisedEffects).equals(new java.util.HashSet<>(that.raisedEffects))
                     && new java.util.HashSet<>(handledEffects).equals(new java.util.HashSet<>(that.handledEffects))
                 : Objects.equals(raisedEffects, that.raisedEffects)
                     && Objects.equals(handledEffects, that.handledEffects));
    }

    @Override
    public int hashCode() {
        final var raisedHash = handlerShape
                ? new java.util.HashSet<>(raisedEffects).hashCode() : raisedEffects.hashCode();
        final var handledHash = handlerShape
                ? new java.util.HashSet<>(handledEffects).hashCode() : handledEffects.hashCode();
        return handlerShape
                ? Objects.hash(receiverType, returnType, parameters, typeParameterHash(), raisedHash, handledHash, true)
                : Objects.hash(receiverType, returnType, parameters, typeParameterHash(),
                        raisedEffects, handledEffects, false);
    }

    private boolean sameTypeParameters(final List<TypeParameterDescriptor> left,
                                       final List<TypeParameterDescriptor> right) {
        if (left.size() != right.size()) return false;
        for (int index = 0; index < left.size(); index++) {
            final var first = left.get(index);
            final var second = right.get(index);
            if (!first.equals(second)
                    || first.admitsNullableArguments() != second.admitsNullableArguments()
                    || first.isEffectKind() != second.isEffectKind()
                    || first.isEffectRowKind() != second.isEffectRowKind()
                    || first.admitsMutableArguments() != second.admitsMutableArguments()
                    || first.isReified() != second.isReified()) return false;
        }
        return true;
    }

    private int typeParameterHash() {
        var hash = 1;
        for (final var parameter : typeParameters) {
            hash = 31 * hash + Objects.hash(parameter, parameter.admitsNullableArguments(),
                    parameter.isEffectKind(), parameter.isEffectRowKind(),
                    parameter.admitsMutableArguments(), parameter.isReified());
        }
        return hash;
    }

    @Override
    public String toString() {
        return "TypeDescriptor.Function(" + (receiverType == null ? "" : TypeFormatter.format(receiverType) + ".")
                + parameters().stream().map(TypeDescriptor::toString).collect(Collectors.joining(", "))
                + ") -> "
                + returnType().toString();
    }
}
