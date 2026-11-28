package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.domain.*;

/// Utilities for the late-bound `Self` marker in contract signatures. The parser produces the
/// marker only inside a contract body; conformance replaces its result leaf with the declaring
/// final class.
final class ContractSelf {
    private ContractSelf() {}

    static boolean contains(final TypeDescriptor type) {
        return switch (type) {
            case SelfDescriptor _ -> true;
            case NullableDescriptor nullable -> contains(nullable.baseType());
            case ReferenceDescriptor reference -> contains(reference.baseType());
            case ArrayDescriptor array -> contains(array.elementType());
            case GenericDescriptor generic -> generic.typeParameters().stream().anyMatch(ContractSelf::contains);
            case TypeConstructorDescriptor constructor -> constructor.arguments().stream()
                    .anyMatch(ContractSelf::contains);
            case AppliedConstructorDescriptor applied -> contains(applied.argument());
            case TypeProjectionDescriptor projection -> contains(projection.bound());
            case FunctionDescriptor function -> (function.receiverType() != null
                    && contains(function.receiverType()))
                    || function.parameters().stream().anyMatch(ContractSelf::contains)
                    || contains(function.returnType())
                    || function.raisedEffects().stream().anyMatch(ContractSelf::contains)
                    || function.handledEffects().stream().anyMatch(ContractSelf::contains);
            // Bounds cannot contain Self: the parser rejects it before resolution, and traversing
            // recursive bounds here would revisit the same type parameter forever.
            case TypeParameterDescriptor _ -> false;
            case EffectRowDescriptor row -> row.effects().stream().anyMatch(ContractSelf::contains);
            default -> false;
        };
    }

    static boolean isTopLevelResult(final TypeDescriptor type) {
        return switch (type) {
            case SelfDescriptor _ -> true;
            case NullableDescriptor nullable -> isTopLevelResult(nullable.baseType());
            case ReferenceDescriptor reference -> isTopLevelResult(reference.baseType());
            default -> false;
        };
    }

    /// True when a contract member uses `Self` anywhere except as its complete result leaf.
    static boolean containsOutsideResult(final FunctionDescriptor function) {
        if (function.receiverType() != null && contains(function.receiverType())) return true;
        if (function.parameters().stream().anyMatch(ContractSelf::contains)) return true;
        if (function.raisedEffects().stream().anyMatch(ContractSelf::contains)
                || function.handledEffects().stream().anyMatch(ContractSelf::contains)) return true;
        return contains(function.returnType()) && !isTopLevelResult(function.returnType());
    }

    /// Replaces the result leaf only, preserving the reference and nullable wrappers.
    static TypeDescriptor result(final TypeDescriptor type, final TypeDescriptor replacement) {
        return switch (type) {
            case SelfDescriptor _ -> replacement;
            case NullableDescriptor nullable -> result(nullable.baseType(), replacement).toNullable();
            case ReferenceDescriptor reference -> new ReferenceDescriptor(result(reference.baseType(), replacement));
            default -> type;
        };
    }

    static FunctionDescriptor method(final FunctionDescriptor function,
                                     final TypeDescriptor replacement) {
        if (!contains(function.returnType())) return function;
        final var returnType = result(function.returnType(), replacement);
        final FunctionDescriptor rebuilt = function.receiverType() == null
                ? TypeDescriptor.functionWithEffectsOf(function.name(), returnType,
                        function.parameters(), function.typeParameters(), function.raisedEffects())
                : TypeDescriptor.receiverFunctionOf(function.name(), function.receiverType(),
                        returnType, function.parameters(), function.typeParameters(),
                        function.raisedEffects());
        return rebuilt.withHiddenSlots(function.hiddenEvidenceCount(), function.hiddenDescriptorCount());
    }

    static TypeDescriptor classType(final Stmt.ClassDecl declaration) {
        return declaration.typeParameters().isEmpty()
                ? TypeDescriptor.of(declaration.name().lexeme())
                : TypeDescriptor.genericOf(TypeDescriptor.ofName(declaration.name().lexeme()),
                        declaration.typeParameters().stream().map(parameter -> (TypeDescriptor) parameter).toList());
    }

    static TypeDescriptor contractType(final Stmt.ContractDecl declaration) {
        return declaration.typeParameters().isEmpty()
                ? TypeDescriptor.of(declaration.name().lexeme())
                : TypeDescriptor.genericOf(TypeDescriptor.ofName(declaration.name().lexeme()),
                        declaration.typeParameters().stream().map(parameter -> (TypeDescriptor) parameter).toList());
    }
}
