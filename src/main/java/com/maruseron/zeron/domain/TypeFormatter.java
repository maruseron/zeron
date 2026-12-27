package com.maruseron.zeron.domain;

import java.util.stream.Collectors;

public final class TypeFormatter {
    private TypeFormatter() {}

    public static String format(final TypeDescriptor type) {
        return switch (type) {
            case NeverDescriptor _ -> "Never";
            case AnyDescriptor _ -> "Any";
            case UnitDescriptor _ -> "Unit";
            case IntDescriptor _ -> "Int";
            case CharDescriptor _ -> "Char";
            case LongDescriptor _ -> "Long";
            case ByteDescriptor _ -> "Byte";
            case FloatDescriptor _ -> "Float";
            case BooleanDescriptor _ -> "Boolean";
            case StringDescriptor _ -> "String";
            case NullDescriptor _ -> "null";
            case InferDescriptor _ -> "<inferred>";
            case SelfDescriptor _ -> "Self";
            case NominalDescriptor nominal -> nominal.name();
            case TypeParameterDescriptor parameter ->
                    parameter.name() + (parameter.isHigherKinded() ? "<_>" : "");
            case AppliedConstructorDescriptor applied ->
                    applied.constructor().name() + "<" + format(applied.argument()) + ">";
            case TypeConstructorDescriptor constructor -> constructor.baseType().name()
                    + constructor.arguments().stream().map(argument ->
                            argument instanceof InferDescriptor ? "_" : format(argument))
                            .collect(Collectors.joining(", ", "<", ">"));
            case ArrayDescriptor array -> "Array<" + format(array.elementType()) + ">";
            case ByteArrayDescriptor _ -> "ByteArray";
            case GenericDescriptor generic -> generic.baseType().name()
                    + java.util.stream.IntStream.range(0, generic.typeParameters().size())
                    .mapToObj(index -> formatTypeArgument(generic, index))
                    .collect(Collectors.joining(", ", "<", ">"));
            case TypeProjectionDescriptor projection ->
                    (projection.kind() == TypeProjectionDescriptor.Kind.OUT ? "out " : "in ")
                            + format(projection.bound());
            case CapturedTypeDescriptor capture -> capture.name();
            case EffectRowDescriptor row -> row.name();
            case NullableDescriptor nullable -> format(nullable.baseType()) + "?";
            case ReferenceDescriptor reference -> "&" + format(reference.baseType());
            case FunctionDescriptor function when function.isHandler() ->
                    format(function.returnType()) + " ~> "
                            + formatEffectSet(function.handledEffects())
                            + (function.raisedEffects().isEmpty() ? ""
                                    : " performs " + formatEffectSet(function.raisedEffects()));
            case FunctionDescriptor function -> (function.receiverType() == null ? ""
                    : (function.scopedReceiver()
                            ? "(scoped " + format(function.receiverType()) + ")."
                            : format(function.receiverType()) + "."))
                    + (function.explicitTypeParameters().isEmpty() ? "" :
                    function.explicitTypeParameters().stream()
                            .map(parameter -> (parameter.isReified() ? "reified " : "")
                                    + parameter.name()
                                    + typeParameterConstraints(parameter))
                            .collect(Collectors.joining(", ", "<", ">")))
                    + formatParameters(function)
                    + (function.scopedResult() ? "scoped " : "")
                    + (function.onceResult() ? "once " : "")
                    + format(function.returnType())
                    + (function.raisedEffects().isEmpty() ? ""
                            : " performs " + formatEffectSet(function.raisedEffects()));
        };
    }

    private static String formatParameters(final FunctionDescriptor function) {
        if (function.receiverType() == null && function.typeParameters().isEmpty()
                && function.parameters().size() == 1 && !function.isScopedParameter(0)
                && function.parameterMode(0) == ParameterMode.ORDINARY
                && canUseUnaryShorthand(function.parameters().getFirst())) {
            return format(function.parameters().getFirst()) + " -> ";
        }
        final var parameters = new java.util.ArrayList<String>();
        for (var index = 0; index < function.parameters().size(); index++) {
            final var mode = function.parameterMode(index) == ParameterMode.BORROW
                    ? "borrow " : function.parameterMode(index) == ParameterMode.ONCE
                            ? "once " : "";
            parameters.add(mode
                    + (function.isScopedParameter(index) ? "scoped " : "")
                    + (function.isBorrowOnceParameter(index) ? "once " : "")
                    + format(function.parameters().get(index)));
        }
        return parameters.stream().collect(Collectors.joining(", ", "(", ") -> "));
    }

    private static boolean canUseUnaryShorthand(final TypeDescriptor parameter) {
        return switch (parameter) {
            case FunctionDescriptor function when !function.isHandler() -> false;
            case ReferenceDescriptor _ -> false;
            case EffectRowDescriptor _ -> false;
            default -> true;
        };
    }

    private static String formatEffectSet(final java.util.List<TypeDescriptor> effects) {
        return effects.stream().map(TypeFormatter::format).sorted()
                .collect(Collectors.joining(", ", "{", "}"));
    }

    /// ZEP-0202 source form: the qualifier is written on the element argument and the canonical
    /// outer form is internal, so a qualified container prints as `Box<scoped T>`. ZEP-0237 makes the
    /// qualifier per position, so `Map<scoped K, scoped V>` prints both qualified arguments.
    private static String formatTypeArgument(final GenericDescriptor container, final int index) {
        final var inner = formatTypeArgument(container.typeParameters().get(index));
        final var witnesses = container.witnessesFor(index);
        final var witnessSuffix = new StringBuilder();
        for (final var witness : witnesses) {
            final var source = witness.sourceName();
            if (source != null) {
                witnessSuffix.append(" with ").append(source);
            }
        }
        final var qualified = container.isQualified()
                ? (container.isScopedAt(index) ? "scoped " : "")
                        + (container.isOnceAt(index) ? "once " : "") : "";
        return qualified + inner + witnessSuffix;
    }

    private static String formatTypeArgument(final TypeDescriptor type) {
        if (type instanceof TypeParameterDescriptor parameter && parameter.isAnonymousExistential()) {
            final var builder = new StringBuilder();
            if (parameter.isReified()) builder.append("reified _");
            builder.append(':');
            if (!parameter.bounds().isEmpty()) {
                builder.append(' ').append(java.util.stream.IntStream.range(
                                0, parameter.bounds().size())
                        .mapToObj(index -> (parameter.isCanonicalBound(index) ? "canonical " : "")
                                + TypeFormatter.format(parameter.bounds().get(index)))
                        .collect(Collectors.joining(" + ")));
            }
            final var markers = admissibilityMarkers(parameter);
            if (!markers.isEmpty()) {
                builder.append(" admits ").append(String.join(" + ", markers));
            }
            return builder.toString();
        }
        return format(type);
    }

    private static String typeParameterConstraints(final TypeParameterDescriptor parameter) {
        final var binderBoundIndexes = new java.util.HashSet<Integer>();
        for (final var binder : parameter.witnessBinders()) {
            binderBoundIndexes.add(binder.boundIndex());
        }
        final var constraints = new java.util.ArrayList<String>();
        for (int index = 0; index < parameter.bounds().size(); index++) {
            if (binderBoundIndexes.contains(index)) continue;
            constraints.add((parameter.isCanonicalBound(index) ? "canonical " : "")
                    + TypeFormatter.format(parameter.bounds().get(index)));
        }
        final var result = new StringBuilder();
        if (!constraints.isEmpty()) {
            result.append(": ").append(String.join(" + ", constraints));
        }
        for (final var binder : parameter.witnessBinders()) {
            result.append(" with ").append(binder.name()).append(": ")
                    .append(binder.isCanonical() ? "canonical " : "")
                    .append(TypeFormatter.format(binder.contract()));
        }
        final var markers = admissibilityMarkers(parameter);
        if (!markers.isEmpty()) {
            result.append(" admits ").append(String.join(" + ", markers));
        }
        return result.toString();
    }

    private static java.util.List<String> admissibilityMarkers(
            final TypeParameterDescriptor parameter) {
        final var markers = new java.util.ArrayList<String>();
        if (parameter.admitsNullableArguments()) markers.add("nullable");
        if (parameter.admitsMutableArguments()) markers.add("mutable");
        if (parameter.admitsImmutableArguments()) markers.add("immutable");
        if (parameter.isEffectKind()) markers.add("effect");
        if (parameter.isEffectRowKind()) markers.add("effect...");
        if (parameter.admitsScopedArguments()) markers.add("scoped");
        if (parameter.admitsOnceArguments()) markers.add("once");
        return markers;
    }
}
