package com.maruseron.zeron.analize;

import com.maruseron.zeron.Zeron;
import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.domain.ArrayDescriptor;
import com.maruseron.zeron.domain.AnyDescriptor;
import com.maruseron.zeron.domain.CapturedTypeDescriptor;
import com.maruseron.zeron.domain.GenericDescriptor;
import com.maruseron.zeron.domain.InferDescriptor;
import com.maruseron.zeron.domain.NominalDescriptor;
import com.maruseron.zeron.domain.NullableDescriptor;
import com.maruseron.zeron.domain.ReferenceDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeParameterDescriptor;
import com.maruseron.zeron.domain.TypeProjectionDescriptor;
import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.scan.TokenType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/// Resolves a bracket literal against one independently fixed expected type (ZEP-0229).
///
/// Arrays keep their existing intrinsic path. Products and data classes lower to their canonical
/// constructor, and nominal collections lower to a public variadic `of` constructor or a companion
/// namespace factory whose result type exposes such a constructor. The resolved call is stored on
/// the literal so emission reuses ordinary constructor and factory call generation.
final class AggregateLiteralResolver {
    private AggregateLiteralResolver() {}

    static TypeDescriptor resolve(final ResolutionContext context,
                                  final Expr.ArrayLiteral literal,
                                  final TypeDescriptor expectedType) {
        if (expectedType == null || expectedType instanceof InferDescriptor) {
            return ExpressionFlowResolver.resolveExpression(context, literal);
        }
        final var targetType = unwrapReference(expectedType);
        if (targetType instanceof NullableDescriptor) {
            reject(literal.openBracket,
                    "A nullable type cannot be the target of an aggregate literal.");
        }
        // Arrays keep their intrinsic path, including when an `Any` context widens the result.
        // Only nominal declarations and contracts participate in aggregate construction.
        if (targetType instanceof ArrayDescriptor || targetType instanceof AnyDescriptor) {
            if (literal.elements.isEmpty() && targetType instanceof ArrayDescriptor) {
                return ExpressionFlowResolver.resolveEmptyArrayLiteral(context, literal, targetType);
            }
            return ExpressionFlowResolver.resolveExpression(context, literal);
        }
        final String targetName;
        final List<TypeDescriptor> targetArguments;
        if (targetType instanceof GenericDescriptor generic) {
            targetName = generic.baseType().name();
            targetArguments = generic.typeParameters();
        } else if (targetType instanceof NominalDescriptor nominal) {
            targetName = nominal.name();
            targetArguments = List.of();
        } else {
            rejectNoTarget(literal.openBracket, expectedType);
            return expectedType;
        }
        if (targetName == null || targetArguments.stream().anyMatch(argument -> !isConcreteArgument(argument))) {
            rejectNoTarget(literal.openBracket, expectedType);
        }

        final var declaration = context.classes.get(targetName);
        final var contract = context.contracts.get(targetName);
        final var function = context.functions.get(targetName + ".of");
        if (isMapTarget(context, targetName, declaration)) {
            reject(literal.openBracket,
                    "Map and map-like targets are not supported by aggregate literals.");
        }

        if (declaration != null) {
            if (!classArgumentsMatch(declaration, targetArguments)) {
                rejectNoTarget(literal.openBracket, expectedType);
            }
            if (isProductShaped(context, declaration, targetName)) {
                final var arity = declaration.canonicalConstructorTypes().size();
                if (arity == 0) {
                    reject(literal.openBracket,
                            "A zero-component product-shaped type cannot be constructed with an aggregate literal.");
                }
                if (literal.elements.size() != arity) {
                    reject(literal.openBracket,
                            "Aggregate literal for product-shaped type '" + targetName
                                    + "' expects " + arity + " components, found "
                                    + literal.elements.size() + ".");
                }
                return resolveConstructorCall(context, literal, expectedType, targetName,
                        "new", targetArguments);
            }
            if (hasPublicVariadicOfConstructor(declaration)) {
                return resolveConstructorCall(context, literal, expectedType, targetName,
                        "of", targetArguments);
            }
            rejectNoFactory(literal.openBracket, targetName);
        }

        if (contract != null) {
            if (!(function instanceof Stmt.Function factory)
                    || !factory.isPublic()
                    || !factory.variadic()
                    || function.parameters().isEmpty()) {
                rejectNoContractFactory(literal.openBracket, targetName);
                return expectedType;
            }
            final var factoryType = factory.typeDescriptor();
            final var resultType = unwrapReference(factoryType.returnType());
            final var resultName = simpleTypeName(resultType);
            final Stmt.ClassDecl resultDeclaration = resultName == null
                    ? null : context.classes.get(resultName);
            if (resultDeclaration == null || !hasPublicVariadicOfConstructor(resultDeclaration)) {
                rejectNoContractFactory(literal.openBracket, targetName);
                return expectedType;
            }
            if (isMapTarget(context, resultName, resultDeclaration)) {
                reject(literal.openBracket,
                        "Map and map-like targets are not supported by aggregate literals.");
            }
            final var explicitArguments = inferFactoryTypeArguments(
                    context, factory, resultType, targetType, literal.openBracket);
            return resolveNamespaceFactoryCall(context, literal, expectedType, targetName, explicitArguments);
        }

        rejectNoTarget(literal.openBracket, expectedType);
        return expectedType;
    }

    private static TypeDescriptor resolveConstructorCall(final ResolutionContext context,
                                                         final Expr.ArrayLiteral literal,
                                                         final TypeDescriptor expectedType,
                                                         final String targetName,
                                                         final String memberName,
                                                         final List<TypeDescriptor> targetArguments) {
        final var call = new Expr.MemberCall(typeReceiver(targetName, literal.openBracket),
                new Token(TokenType.IDENTIFIER, memberName, null, literal.openBracket.span()),
                literal.openBracket, literal.elements, List.of(), TypeDescriptor.ofInfer());
        call.setExplicitOwnerTypeArguments(targetArguments);
        final var resolved = MemberInteropResolver.resolveMemberCall(context, call, expectedType);
        literal.setAggregateCall(call);
        literal.setType(expectedType);
        return expectedType;
    }

    private static TypeDescriptor resolveNamespaceFactoryCall(final ResolutionContext context,
                                                              final Expr.ArrayLiteral literal,
                                                              final TypeDescriptor expectedType,
                                                              final String targetName,
                                                              final List<TypeDescriptor> explicitArguments) {
        final var call = new Expr.MemberCall(typeReceiver(targetName, literal.openBracket),
                new Token(TokenType.IDENTIFIER, "of", null, literal.openBracket.span()),
                literal.openBracket, literal.elements, explicitArguments, TypeDescriptor.ofInfer());
        final var resolved = MemberInteropResolver.resolveMemberCall(context, call, expectedType);
        Resolver.ensureAssignable(context, expectedType, resolved, literal.openBracket);
        literal.setAggregateCall(call);
        literal.setType(expectedType);
        return expectedType;
    }

    private static List<TypeDescriptor> inferFactoryTypeArguments(final ResolutionContext context,
                                                                  final Stmt.Function factory,
                                                                  final TypeDescriptor resultType,
                                                                  final TypeDescriptor targetType,
                                                                  final Token where) {
        final var descriptor = factory.typeDescriptor();
        final var explicitParameters = descriptor.explicitTypeParameters();
        if (explicitParameters.isEmpty()) return List.of();
        final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        final var projected = context.typeCompatibility.inferenceView(targetType, resultType);
        TypeUnifier.unifyForInference(projected, targetType, substitutions, where,
                context.typeCompatibility);
        if (!substitutions.keySet().containsAll(explicitParameters)) return List.of();
        final var explicit = new ArrayList<TypeDescriptor>();
        for (final var parameter : explicitParameters) explicit.add(substitutions.get(parameter));
        return List.copyOf(explicit);
    }

    private static Expr typeReceiver(final String targetName, final Token where) {
        return new Expr.Variable(new Token(TokenType.IDENTIFIER, targetName, null, where.span()),
                TypeDescriptor.ofInfer());
    }

    private static boolean isProductShaped(final ResolutionContext context,
                                           final Stmt.ClassDecl declaration,
                                           final String targetName) {
        return context.products.containsKey(targetName) || declaration.dataClass();
    }

    private static boolean classArgumentsMatch(final Stmt.ClassDecl declaration,
                                               final List<TypeDescriptor> targetArguments) {
        return declaration.typeParameters().isEmpty()
                ? targetArguments.isEmpty()
                : targetArguments.size() == declaration.typeParameters().size();
    }

    private static boolean hasPublicVariadicOfConstructor(final Stmt.ClassDecl declaration) {
        return declaration.namedConstructors().stream()
                .anyMatch(constructor -> constructor.isPublic()
                        && constructor.variadic()
                        && constructor.name().lexeme().equals("of"));
    }

    private static boolean isMapTarget(final ResolutionContext context,
                                       final String targetName,
                                       final Stmt.ClassDecl declaration) {
        if (targetName.equals("zeron.collections.Map")
                || targetName.equals("zeron.collections.ScopedMap")) return true;
        if (declaration == null) return false;
        for (final var contractUse : declaration.contractUses()) {
            final var name = contractUse.name().lexeme();
            if (name.equals("zeron.collections.Map")
                    || name.equals("zeron.collections.ScopedMap")) return true;
            final var contract = context.contracts.get(name);
            if (contract == null) continue;
            for (final var required : contract.requiredContracts()) {
                final var requiredName = required.name().lexeme();
                if (requiredName.equals("zeron.collections.Map")
                        || requiredName.equals("zeron.collections.ScopedMap")) return true;
            }
        }
        return false;
    }

    private static TypeDescriptor unwrapReference(TypeDescriptor type) {
        var current = type;
        while (current instanceof ReferenceDescriptor reference) current = reference.baseType();
        return current;
    }

    private static String simpleTypeName(final TypeDescriptor type) {
        if (type instanceof GenericDescriptor generic) return generic.baseType().name();
        if (type instanceof NominalDescriptor nominal) return nominal.name();
        return null;
    }

    private static boolean isConcreteArgument(final TypeDescriptor type) {
        if (type instanceof ReferenceDescriptor reference) return isConcreteArgument(reference.baseType());
        if (type instanceof TypeParameterDescriptor
                || type instanceof InferDescriptor
                || type instanceof CapturedTypeDescriptor
                || type instanceof TypeProjectionDescriptor) return false;
        if (type instanceof NullableDescriptor nullable) return isConcreteArgument(nullable.baseType());
        if (type instanceof ArrayDescriptor array) return isConcreteArgument(array.elementType());
        if (type instanceof GenericDescriptor generic) {
            return generic.typeParameters().stream().allMatch(AggregateLiteralResolver::isConcreteArgument);
        }
        return true;
    }

    private static void rejectNoTarget(final Token where, final TypeDescriptor expectedType) {
        reject(where, "Cannot construct an aggregate literal for type '" + expectedType.descriptor()
                + "'. Expected an array, product, data class, or a type with a public variadic"
                + " 'of' constructor.");
    }

    private static void rejectNoFactory(final Token where, final String targetName) {
        reject(where, "Type '" + targetName + "' is not an aggregate literal target: it does not have"
                + " a public variadic 'of' constructor or companion 'of' factory.");
    }

    private static void rejectNoContractFactory(final Token where, final String targetName) {
        reject(where, "Contract '" + targetName + "' is not an aggregate literal target: it has no"
                + " applicable companion variadic 'of' factory whose result type has a public"
                + " variadic 'of' constructor.");
    }

    private static void reject(final Token where, final String message) {
        Zeron.resolutionError(new ResolutionError(DiagnosticCatalog.INVALID_AGGREGATE_LITERAL,
                where, message));
    }
}
