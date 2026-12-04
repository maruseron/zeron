package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.domain.ArrayDescriptor;
import com.maruseron.zeron.domain.BooleanDescriptor;
import com.maruseron.zeron.domain.ByteArrayDescriptor;
import com.maruseron.zeron.domain.ByteDescriptor;
import com.maruseron.zeron.domain.CharDescriptor;
import com.maruseron.zeron.domain.FloatDescriptor;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.GenericDescriptor;
import com.maruseron.zeron.domain.IntDescriptor;
import com.maruseron.zeron.domain.LongDescriptor;
import com.maruseron.zeron.domain.NominalDescriptor;
import com.maruseron.zeron.domain.NullDescriptor;
import com.maruseron.zeron.domain.NullableDescriptor;
import com.maruseron.zeron.domain.ReferenceDescriptor;
import com.maruseron.zeron.domain.StringDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeFormatter;
import com.maruseron.zeron.domain.TypeParameterDescriptor;
import com.maruseron.zeron.domain.UnitDescriptor;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/// Derived deep immutability, the single eligibility query for type-intrinsic flow facts
/// (ZEP-0195) and the `admits immutable` admissibility marker (ZEP-0196).
///
/// <p>The classification is derived from declarations, never asserted by a caller. A recursive
/// declaration is assumed immutable while it is being classified, which is the greatest fixpoint of
/// the monotone conjunction of the rules. Unknown types — imported host types, open contracts, and
/// types without library metadata — are conservatively not immutable.
final class TypeImmutability {
    enum State { IMMUTABLE, NOT_IMMUTABLE, CONDITIONAL }

    /// A tri-state classification. `parameters` lists the declaration parameters that must be
    /// immutable for a conditional type to be immutable; it is empty for the other states.
    record Result(State state, List<TypeParameterDescriptor> parameters) {
        static final Result IMMUTABLE = new Result(State.IMMUTABLE, List.of());
        static final Result NOT_IMMUTABLE = new Result(State.NOT_IMMUTABLE, List.of());

        Result {
            parameters = List.copyOf(parameters);
        }

        static Result conditional(final List<TypeParameterDescriptor> parameters) {
            return parameters.isEmpty() ? IMMUTABLE : new Result(State.CONDITIONAL, parameters);
        }

        boolean isImmutable() {
            return state == State.IMMUTABLE;
        }

        boolean isNotImmutable() {
            return state == State.NOT_IMMUTABLE;
        }

        /// Conjunction of two obligations.
        Result and(final Result other) {
            if (isNotImmutable() || other.isNotImmutable()) return NOT_IMMUTABLE;
            if (other.parameters.isEmpty()) return this;
            if (parameters.isEmpty()) return other;
            final var merged = new LinkedHashSet<TypeParameterDescriptor>(parameters);
            merged.addAll(other.parameters);
            return conditional(List.copyOf(merged));
        }
    }

    private TypeImmutability() {}

    /// Whether a value of this declared type can never be mutated after construction, including
    /// through aliases the compiler cannot see.
    static boolean isImmutable(final ResolutionContext context, final TypeDescriptor type) {
        return classify(context, type).isImmutable();
    }

    static Result classify(final ResolutionContext context, final TypeDescriptor type) {
        return classify(context, type, new ArrayList<>());
    }

    private static Result classify(final ResolutionContext context, final TypeDescriptor type,
                                   final List<String> visiting) {
        return switch (type) {
            case null -> Result.NOT_IMMUTABLE;
            case UnitDescriptor ignored -> Result.IMMUTABLE;
            case BooleanDescriptor ignored -> Result.IMMUTABLE;
            case CharDescriptor ignored -> Result.IMMUTABLE;
            case ByteDescriptor ignored -> Result.IMMUTABLE;
            case IntDescriptor ignored -> Result.IMMUTABLE;
            case LongDescriptor ignored -> Result.IMMUTABLE;
            case FloatDescriptor ignored -> Result.IMMUTABLE;
            case StringDescriptor ignored -> Result.IMMUTABLE;
            case NullDescriptor ignored -> Result.IMMUTABLE;
            case ArrayDescriptor ignored -> Result.NOT_IMMUTABLE;
            case ByteArrayDescriptor ignored -> Result.NOT_IMMUTABLE;
            case ReferenceDescriptor ignored -> Result.NOT_IMMUTABLE;
            case FunctionDescriptor ignored -> Result.NOT_IMMUTABLE;
            case NullableDescriptor nullable -> classify(context, nullable.baseType(), visiting);
            case TypeParameterDescriptor parameter ->
                    parameter.isEffectKind() || parameter.isEffectRowKind()
                            ? Result.IMMUTABLE
                            : Result.conditional(List.of(parameter));
            case GenericDescriptor generic ->
                    classifyGeneric(context, generic, visiting);
            case NominalDescriptor nominal -> classifyNominal(context, nominal, visiting);
            default -> Result.NOT_IMMUTABLE;
        };
    }

    private static Result classifyGeneric(final ResolutionContext context,
                                          final GenericDescriptor generic,
                                          final List<String> visiting) {
        final var base = classifyNominal(context, generic.baseType(), visiting);
        if (base.isNotImmutable()) return Result.NOT_IMMUTABLE;
        if (base.parameters().isEmpty()) return Result.IMMUTABLE;
        final var declared = declaredTypeParameters(context, generic.baseType().name());
        var result = Result.IMMUTABLE;
        for (final var required : base.parameters()) {
            final var index = declared.indexOf(required);
            if (index < 0 || index >= generic.typeParameters().size()) {
                return Result.NOT_IMMUTABLE;
            }
            result = result.and(classify(context, generic.typeParameters().get(index), visiting));
        }
        return result;
    }

    private static List<TypeParameterDescriptor> declaredTypeParameters(
            final ResolutionContext context, final String name) {
        final var clazz = context.classes.get(name);
        if (clazz != null) return clazz.typeParameters();
        final var contract = context.contracts.get(name);
        if (contract != null) return contract.typeParameters();
        final var sum = context.sums.get(name);
        if (sum != null) return sum.typeParameters();
        final var product = context.products.get(name);
        if (product != null) return product.typeParameters();
        final var newtype = context.newtypes.get(name);
        if (newtype != null) return newtype.typeParameters();
        return List.of();
    }

    private static Result classifyNominal(final ResolutionContext context,
                                          final NominalDescriptor nominal,
                                          final List<String> visiting) {
        final var name = nominal.name();
        if (visiting.contains(name)) return Result.IMMUTABLE;
        visiting.add(name);
        try {
            final var clazz = context.classes.get(name);
            if (clazz != null) return classifyClass(context, clazz, visiting);
            final var contract = context.contracts.get(name);
            if (contract != null) return classifyContract(context, contract, visiting);
            final var newtype = context.newtypes.get(name);
            if (newtype != null) {
                return classify(context, newtype.underlyingType(), visiting);
            }
            final var product = context.products.get(name);
            if (product != null) {
                var result = Result.IMMUTABLE;
                for (final var component : product.components()) {
                    result = result.and(classify(context, component.type(), visiting));
                }
                return result;
            }
            final var sum = context.sums.get(name);
            if (sum != null) {
                var result = Result.IMMUTABLE;
                for (final var sumCase : sum.cases()) {
                    for (final var payload : sumCase.payloads()) {
                        result = result.and(classify(context, payload.type(), visiting));
                    }
                }
                return result;
            }
            return Result.NOT_IMMUTABLE;
        } finally {
            visiting.remove(name);
        }
    }

    private static Result classifyClass(final ResolutionContext context,
                                        final Stmt.ClassDecl declaration,
                                        final List<String> visiting) {
        var result = Result.IMMUTABLE;
        for (final var method : declaration.methods()) {
            if (method.isMutating()) return Result.NOT_IMMUTABLE;
            if (exposesMutableView(method.typeDescriptor().returnType())) return Result.NOT_IMMUTABLE;
        }
        for (final var property : declaration.properties()) {
            if (property.isMutating() || property.setterBody() != null) return Result.NOT_IMMUTABLE;
            if (exposesMutableView(property.type())) return Result.NOT_IMMUTABLE;
        }
        // The construction window needs no separate walk: a constructor receiver is a read-only
        // view, so no `&this` alias can be produced or stored before construction completes.
        for (final var field : declaration.fields()) {
            result = result.and(classify(context, field.type(), visiting));
        }
        for (final var component : declaration.dataComponents()) {
            result = result.and(classify(context, component.type(), visiting));
        }
        return result;
    }

    private static Result classifyContract(final ResolutionContext context,
                                           final Stmt.ContractDecl declaration,
                                           final List<String> visiting) {
        if (!declaration.isSealed()) return Result.NOT_IMMUTABLE;
        for (final var method : declaration.methods()) {
            if (method.isMutating()) return Result.NOT_IMMUTABLE;
            if (exposesMutableView(method.typeDescriptor().returnType())) return Result.NOT_IMMUTABLE;
        }
        for (final var property : declaration.properties()) {
            if (property.isMutating()) return Result.NOT_IMMUTABLE;
            if (exposesMutableView(property.type())) return Result.NOT_IMMUTABLE;
        }
        var result = Result.IMMUTABLE;
        for (final var required : declaration.requiredContracts()) {
            result = result.and(classifyNominal(context,
                    new NominalDescriptor(required.name().lexeme()), visiting));
        }
        for (final var permitted : declaration.permittedClasses()) {
            result = result.and(classifyNominal(context,
                    new NominalDescriptor(permitted.name().lexeme()), visiting));
        }
        return result;
    }

    /// A short explanation of why `type` failed derivation, used by the `admits immutable`
    /// diagnostic. Returns {@code null} when the type is immutable or the reason is not localizable.
    static String describeRefutation(final ResolutionContext context, final TypeDescriptor type) {
        var base = type;
        while (true) {
            if (base instanceof NullableDescriptor nullable) {
                base = nullable.baseType();
                continue;
            }
            if (base instanceof ReferenceDescriptor reference) {
                base = reference.baseType();
                break;
            }
            break;
        }
        if (type instanceof ReferenceDescriptor) {
            return "a mutable reference view is never deeply immutable";
        }
        return switch (base) {
            case ArrayDescriptor ignored -> "an array exposes mutable slots through aliases";
            case ByteArrayDescriptor ignored -> "a byte array exposes mutable slots through aliases";
            case FunctionDescriptor ignored -> "a function value may capture mutable state";
            case TypeParameterDescriptor parameter -> "type parameter '" + parameter.name()
                    + "' is only immutable when its argument is";
            case GenericDescriptor generic -> describeGenericRefutation(context, generic);
            case NominalDescriptor nominal -> describeNominalRefutation(context, nominal.name());
            default -> null;
        };
    }

    private static String describeGenericRefutation(final ResolutionContext context,
                                                    final GenericDescriptor generic) {
        final var declared = declaredTypeParameters(context, generic.baseType().name());
        final var base = classifyNominal(context, generic.baseType(), new ArrayList<>());
        if (base.isNotImmutable()) return describeNominalRefutation(context, generic.baseType().name());
        for (final var required : base.parameters()) {
            final var index = declared.indexOf(required);
            if (index < 0 || index >= generic.typeParameters().size()) {
                return "the applied type has no matching argument for type parameter '"
                        + required.name() + "'";
            }
            final var argument = generic.typeParameters().get(index);
            if (!classify(context, argument).isImmutable()) {
                return "type argument '" + TypeFormatter.format(argument)
                        + "' is not deeply immutable";
            }
        }
        return null;
    }

    private static String describeNominalRefutation(final ResolutionContext context,
                                                    final String name) {
        final var clazz = context.classes.get(name);
        if (clazz != null) {
            for (final var method : clazz.methods()) {
                if (method.isMutating()) return "member '" + method.name().lexeme() + "' is mutating";
                if (exposesMutableView(method.typeDescriptor().returnType())) {
                    return "member '" + method.name().lexeme() + "' exposes a mutable view";
                }
            }
            for (final var property : clazz.properties()) {
                if (property.isMutating() || property.setterBody() != null) {
                    return "property '" + property.name().lexeme() + "' is writable";
                }
                if (exposesMutableView(property.type())) {
                    return "property '" + property.name().lexeme() + "' exposes a mutable view";
                }
            }
            for (final var field : clazz.fields()) {
                if (!classify(context, field.type()).isImmutable()) {
                    return "field '" + field.name().lexeme() + "' has type '"
                            + TypeFormatter.format(field.type()) + "', which is not deeply immutable";
                }
            }
            for (final var component : clazz.dataComponents()) {
                if (!classify(context, component.type()).isImmutable()) {
                    return "component '" + component.name().lexeme() + "' is not deeply immutable";
                }
            }
            return "the class declares no immutable construction";
        }
        final var contract = context.contracts.get(name);
        if (contract != null) {
            return contract.isSealed()
                    ? "the sealed contract has an implementation that is not deeply immutable"
                    : "an open contract may have implementations outside the current compilation";
        }
        if (context.newtypes.containsKey(name)) return "a newtype component is not deeply immutable";
        if (context.products.containsKey(name)) return "a product component is not deeply immutable";
        if (context.sums.containsKey(name)) return "a sum payload is not deeply immutable";
        return "type '" + name + "' has no verified deep-immutability metadata";
    }

    /// Whether a declared result type can hand out mutable state. Any `&` disqualifies, including a
    /// `&` nested inside a container, because the alias is still reachable through the result.
    static boolean exposesMutableView(final TypeDescriptor type) {
        return switch (type) {
            case null -> false;
            case ReferenceDescriptor ignored -> true;
            case NullableDescriptor nullable -> exposesMutableView(nullable.baseType());
            case ArrayDescriptor array -> exposesMutableView(array.elementType());
            case GenericDescriptor generic -> generic.typeParameters().stream()
                    .anyMatch(TypeImmutability::exposesMutableView);
            case FunctionDescriptor function -> exposesMutableView(function.returnType())
                    || function.parameters().stream().anyMatch(TypeImmutability::exposesMutableView);
            default -> false;
        };
    }
}
