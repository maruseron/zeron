package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.domain.ArrayDescriptor;
import com.maruseron.zeron.domain.BindingMutability;
import com.maruseron.zeron.domain.BooleanDescriptor;
import com.maruseron.zeron.domain.ByteDescriptor;
import com.maruseron.zeron.domain.EffectRows;
import com.maruseron.zeron.domain.FloatDescriptor;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.GenericDescriptor;
import com.maruseron.zeron.domain.InferDescriptor;
import com.maruseron.zeron.domain.IntDescriptor;
import com.maruseron.zeron.domain.LongDescriptor;
import com.maruseron.zeron.domain.NewtypeRepresentations;
import com.maruseron.zeron.domain.NominalDescriptor;
import com.maruseron.zeron.domain.NullDescriptor;
import com.maruseron.zeron.domain.NullableDescriptor;
import com.maruseron.zeron.domain.ReferenceDescriptor;
import com.maruseron.zeron.domain.ResolutionError;
import com.maruseron.zeron.domain.StringDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeFormatter;
import com.maruseron.zeron.domain.TypeParameterDescriptor;
import com.maruseron.zeron.domain.TypeSubstitution;
import com.maruseron.zeron.scan.Token;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static com.maruseron.zeron.analize.Resolver.LAMBDA_TYPE_SCOPES;
import static com.maruseron.zeron.analize.Resolver.beginScope;
import static com.maruseron.zeron.analize.Resolver.declare;
import static com.maruseron.zeron.analize.Resolver.define;
import static com.maruseron.zeron.analize.Resolver.endScope;
import static com.maruseron.zeron.analize.Resolver.ensureAssignable;
import static com.maruseron.zeron.analize.Resolver.ensureReturns;
import static com.maruseron.zeron.analize.Resolver.ensureReturnsOnAllPaths;
import static com.maruseron.zeron.analize.Resolver.resolveLambda;
import static com.maruseron.zeron.analize.Resolver.resolveStmts;
import static com.maruseron.zeron.ast.SyntheticNames.SYNTHETIC_VAR;

final class LambdaResolver {
    static FunctionDescriptor instantiateLambdaScheme(
            final ResolutionContext context,
            final FunctionDescriptor scheme,
            final FunctionDescriptor expectedType,
            final Expr.Variable reference,
            final Token where) {
        if (!expectedType.typeParameters().isEmpty()) {
            final var mappedBinders =
                    lambdaBinderSubstitutions(context, scheme.typeParameters(), expectedType.typeParameters(), where);
            final var substituted = (FunctionDescriptor) TypeSubstitution.substitute(scheme, mappedBinders);
            final var polymorphic = TypeDescriptor.functionWithEffectsOf(
                            scheme.name(),
                            substituted.returnType(),
                            substituted.parameters(),
                            expectedType.typeParameters(),
                            substituted.raisedEffects())
                    .withHiddenSlots(expectedType.hiddenEvidenceCount(), expectedType.hiddenDescriptorCount());
            ensureAssignable(context, expectedType, polymorphic, where);
            return polymorphic;
        }
        final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        if (TypeSubstitution.containsTypeParameter(expectedType)) {
            unifyFunctionReferenceType(context, scheme, expectedType, substitutions, where);
        } else {
            TypeUnifier.unify(
                    context.diagnostics, scheme, expectedType, substitutions, where, context.typeCompatibility);
        }
        for (final var parameter : scheme.typeParameters()) {
            if (!substitutions.containsKey(parameter)) {
                if (parameter.isEffectRowKind()) {
                    RowInference.defaultEmpty(parameter, substitutions);
                } else {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.GENERIC_INFERENCE_FAILURE,
                            where,
                            "Cannot infer type parameter '" + parameter.name()
                                    + "' for polymorphic lambda at this use."));
                }
            }
            final var actual = substitutions.get(parameter);
            final var normalizedActual = TypeResolver.validateTypeArgument(context, parameter, actual, where);
            substitutions.put(parameter, normalizedActual);
            for (int boundIndex = 0; boundIndex < parameter.bounds().size(); boundIndex++) {
                final var bound = parameter.bounds().get(boundIndex);
                final var requiredBound = TypeSubstitution.substitute(bound, substitutions);
                ensureLambdaSchemeBound(
                        context,
                        requiredBound,
                        normalizedActual,
                        where,
                        reference.resolvedValueDeclaration(),
                        parameter.isCanonicalBound(boundIndex));
            }
        }
        reference.setEvidenceArguments(
                TypeClassEvidence.selectArguments(context, scheme.typeParameters(), substitutions, where));
        ReifiedTypeArguments.select(
                context, reference, scheme.typeParameters(), substitutions, where, reference::setReifiedArguments);
        final var specialized = TypeDescriptor.functionWithEffectsOf(
                scheme.name(),
                TypeSubstitution.substitute(scheme.returnType(), substitutions),
                scheme.parameters().stream()
                        .map(parameter -> TypeSubstitution.substitute(parameter, substitutions))
                        .toList(),
                List.of(),
                scheme.raisedEffects().stream()
                        .map(effect -> TypeSubstitution.substitute(effect, substitutions))
                        .toList());
        if (!TypeSubstitution.containsTypeParameter(expectedType)) {
            ensureAssignable(context, expectedType, specialized, where);
        }
        return specialized;
    }

    static void ensureLambdaSchemeBound(
            final ResolutionContext context,
            final TypeDescriptor requiredBound,
            final TypeDescriptor actual,
            final Token where,
            final Stmt.Var binding) {
        ensureLambdaSchemeBound(context, requiredBound, actual, where, binding, false);
    }

    static void ensureLambdaSchemeBound(
            final ResolutionContext context,
            final TypeDescriptor requiredBound,
            final TypeDescriptor actual,
            final Token where,
            final Stmt.Var binding,
            final boolean canonical) {
        try {
            if (TypeClassEvidence.hasEvidence(context, requiredBound, actual, where, canonical)) return;
        } catch (final ResolutionError evidenceError) {
            if (binding == null) throw evidenceError;
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                    where,
                    lambdaBoundFailureMessage(binding, requiredBound, actual, evidenceError.getMessage())));
        }
        if (canonical) {
            TypeClassEvidence.reportMissingCanonicalEvidence(context, requiredBound, actual, where);
            return;
        }
        if (binding != null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                    where,
                    lambdaBoundFailureMessage(
                            binding, requiredBound, actual, "No matching contract evidence is available.")));
        }
        ensureAssignable(context, requiredBound, actual, where);
    }

    private static String lambdaBoundFailureMessage(
            final Stmt.Var binding,
            final TypeDescriptor requiredBound,
            final TypeDescriptor actual,
            final String detail) {
        return "Lambda binding '" + binding.name().lexeme() + "' requires "
                + TypeFormatter.format(requiredBound) + " for " + TypeFormatter.format(actual)
                + " at this use. " + detail;
    }

    static FunctionDescriptor resolveFunctionReference(
            final ResolutionContext context, final Expr.Variable reference, final TypeDescriptor expectedType) {
        final var functionName = reference.resolvedFunctionName() == null
                ? MemberInteropResolver.resolveFunctionName(context, reference.name.lexeme(), reference.name)
                : reference.resolvedFunctionName();
        if (functionName == null
                || context.symbols.containsSymbol(reference.name) && reference.resolvedFunctionName() == null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.NAME_NOT_FOUND,
                    reference.name,
                    "Function reference does not resolve to a top-level function."));
        }
        final var functionToken = context.functionSymbolTokens.get(functionName);
        final var selectedDeclaration = context.functions.get(functionName);
        if (selectedDeclaration != null && ParameterRefinementResolver.hasRefinements(context, selectedDeclaration)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.REFINED_FUNCTION_AS_VALUE,
                    reference.name,
                    "Function '" + selectedDeclaration.name().lexeme() + "' has parameter refinements "
                            + "and cannot be used as a function value in version 1; call it directly or "
                            + "write an explicit guarded wrapper."));
        }
        final var sourceType = selectedDeclaration == null
                        || selectedDeclaration.typeDescriptor().returnType() instanceof InferDescriptor
                ? (FunctionDescriptor)
                        context.symbols.getFunction(functionToken).type()
                : selectedDeclaration.typeDescriptor();
        final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        final var explicitTypes = reference.explicitFunctionTypeArguments;
        final var explicitTypeParameters = sourceType.explicitTypeParameters();
        if (!explicitTypes.isEmpty()) {
            if (explicitTypes.size() != explicitTypeParameters.size()) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                        reference.name,
                        "Expected " + explicitTypeParameters.size() + " type arguments, found " + explicitTypes.size()
                                + "."));
            }
            for (int i = 0; i < explicitTypes.size(); i++) {
                TypeResolver.validateType(context, explicitTypes.get(i), reference.name);
                substitutions.put(explicitTypeParameters.get(i), explicitTypes.get(i));
            }
        } else if (sourceType.isGeneric()) {
            final var expectedFunction = functionType(context, expectedType);
            if (expectedFunction == null) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.GENERIC_INFERENCE_FAILURE,
                        reference.name,
                        "A generic function value needs explicit type arguments or an expected function type."));
            }
            if (!expectedFunction.typeParameters().isEmpty()) {
                final var mappedBinders = lambdaBinderSubstitutions(
                        context, sourceType.typeParameters(), expectedFunction.typeParameters(), reference.name);
                final var substituted = (FunctionDescriptor) TypeSubstitution.substitute(sourceType, mappedBinders);
                final var polymorphic = TypeDescriptor.functionWithEffectsOf(
                                sourceType.name(),
                                substituted.returnType(),
                                substituted.parameters(),
                                expectedFunction.typeParameters(),
                                substituted.raisedEffects())
                        .withHiddenSlots(
                                expectedFunction.hiddenEvidenceCount(), expectedFunction.hiddenDescriptorCount());
                ensureAssignable(context, expectedFunction, polymorphic, reference.name);
                reference.setResolvedFunctionName(functionName);
                reference.setResolvedFunctionDeclaration(selectedDeclaration);
                reference.setSourceFunctionType(sourceType);
                reference.setSpecializedFunctionType(polymorphic);
                reference.setType(polymorphic);
                return polymorphic;
            }
            if (TypeSubstitution.containsTypeParameter(expectedFunction)) {
                unifyFunctionReferenceType(context, sourceType, expectedFunction, substitutions, reference.name);
            } else {
                TypeUnifier.unify(
                        context.diagnostics,
                        sourceType,
                        expectedFunction,
                        substitutions,
                        reference.name,
                        context.typeCompatibility);
            }
        }

        for (final var parameter : sourceType.typeParameters()) {
            if (!substitutions.containsKey(parameter)) {
                if (parameter.isEffectRowKind()) {
                    RowInference.defaultEmpty(parameter, substitutions);
                } else {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.GENERIC_INFERENCE_FAILURE,
                            reference.name,
                            "Cannot infer type parameter '" + parameter.name()
                                    + "' for function value; provide an explicit type argument."));
                }
            }
            substitutions.put(
                    parameter,
                    TypeResolver.validateTypeArgument(
                            context, parameter, substitutions.get(parameter), reference.name));
            for (int boundIndex = 0; boundIndex < parameter.bounds().size(); boundIndex++) {
                final var bound = parameter.bounds().get(boundIndex);
                final var canonical = parameter.isCanonicalBound(boundIndex);
                final var requiredBound = TypeSubstitution.substitute(bound, substitutions);
                final var actual = substitutions.get(parameter);
                if (!TypeClassEvidence.requireEvidence(context, requiredBound, actual, reference.name, canonical)
                        && !canonical) {
                    ensureAssignable(context, requiredBound, actual, reference.name);
                }
            }
        }
        reference.setEvidenceArguments(
                TypeClassEvidence.selectArguments(context, sourceType.typeParameters(), substitutions, reference.name));
        ReifiedTypeArguments.select(
                context,
                reference,
                sourceType.typeParameters(),
                substitutions,
                reference.name,
                reference::setReifiedArguments);

        final var specializedType = sourceType.isGeneric()
                ? TypeDescriptor.functionWithEffectsOf(
                        sourceType.name(),
                        TypeSubstitution.substitute(sourceType.returnType(), substitutions),
                        sourceType.parameters().stream()
                                .map(parameter -> TypeSubstitution.substitute(parameter, substitutions))
                                .toList(),
                        List.of(),
                        sourceType.raisedEffects().stream()
                                .map(effect -> TypeSubstitution.substitute(effect, substitutions))
                                .toList())
                : sourceType;
        final var expectedFunction = expectedType == null ? null : functionType(context, expectedType);
        if (expectedFunction != null && !TypeSubstitution.containsTypeParameter(expectedFunction)) {
            ensureAssignable(context, expectedFunction, specializedType, reference.name);
        }
        reference.setResolvedFunctionName(functionName);
        reference.setResolvedFunctionDeclaration(selectedDeclaration);
        reference.setSourceFunctionType(sourceType);
        reference.setSpecializedFunctionType(specializedType);
        reference.setType(specializedType);
        return specializedType;
    }

    private static void unifyFunctionReferenceType(
            final ResolutionContext context,
            final TypeDescriptor pattern,
            TypeDescriptor actual,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
            final Token where) {
        if (pattern.equals(actual)) return;
        if (pattern instanceof TypeParameterDescriptor parameter) {
            final var previous = substitutions.putIfAbsent(parameter, actual);
            if (previous == null || previous.equals(actual)) return;
            if (actual instanceof TypeParameterDescriptor) return;
            if (previous instanceof TypeParameterDescriptor) {
                substitutions.put(parameter, actual);
                return;
            }
            TypeUnifier.unify(context.diagnostics, previous, actual, substitutions, where, context.typeCompatibility);
            return;
        }
        if (actual instanceof TypeParameterDescriptor) return;
        if (pattern instanceof NullableDescriptor nullablePattern) {
            if (actual instanceof NullDescriptor) return;
            final var actualBase =
                    actual instanceof NullableDescriptor nullableActual ? nullableActual.baseType() : actual;
            unifyFunctionReferenceType(context, nullablePattern.baseType(), actualBase, substitutions, where);
            return;
        }
        if (pattern instanceof ReferenceDescriptor referencePattern) {
            final var actualBase =
                    actual instanceof ReferenceDescriptor referenceActual ? referenceActual.baseType() : actual;
            unifyFunctionReferenceType(context, referencePattern.baseType(), actualBase, substitutions, where);
            return;
        }
        if (pattern instanceof ArrayDescriptor arrayPattern
                && actual instanceof ReferenceDescriptor reference
                && reference.baseType() instanceof ArrayDescriptor) {
            actual = reference.baseType();
        }
        if (pattern instanceof ArrayDescriptor arrayPattern && actual instanceof ArrayDescriptor arrayActual) {
            unifyFunctionReferenceType(
                    context, arrayPattern.elementType(), arrayActual.elementType(), substitutions, where);
            return;
        }
        if (pattern instanceof GenericDescriptor genericPattern
                && actual instanceof GenericDescriptor genericActual
                && genericPattern.baseType().equals(genericActual.baseType())
                && genericPattern.typeParameters().size()
                        == genericActual.typeParameters().size()) {
            for (int i = 0; i < genericPattern.typeParameters().size(); i++) {
                unifyFunctionReferenceType(
                        context,
                        genericPattern.typeParameters().get(i),
                        genericActual.typeParameters().get(i),
                        substitutions,
                        where);
            }
            return;
        }
        if (pattern instanceof FunctionDescriptor functionPattern
                && actual instanceof FunctionDescriptor functionActual
                && functionPattern.arity() == functionActual.arity()) {
            for (int i = 0; i < functionPattern.arity(); i++) {
                unifyFunctionReferenceType(
                        context,
                        functionPattern.parameters().get(i),
                        functionActual.parameters().get(i),
                        substitutions,
                        where);
            }
            unifyFunctionReferenceType(
                    context, functionPattern.returnType(), functionActual.returnType(), substitutions, where);
            TypeUnifier.bindEffectRows(
                    context.diagnostics,
                    functionPattern.raisedEffects(),
                    functionActual.raisedEffects(),
                    substitutions,
                    where,
                    context.typeCompatibility);
            return;
        }
        TypeUnifier.unify(context.diagnostics, pattern, actual, substitutions, where, context.typeCompatibility);
    }

    static FunctionDescriptor functionType(final ResolutionContext context, final TypeDescriptor type) {
        return switch (type) {
            case FunctionDescriptor function -> function;
            case NullableDescriptor nullable -> functionType(context, nullable.baseType());
            case ReferenceDescriptor reference -> functionType(context, reference.baseType());
            default -> null;
        };
    }

    static FunctionDescriptor inferLambdaType(final ResolutionContext context, final Expr.Lambda lambda) {
        final var enclosingLoopDepth = context.frame.loopDepth;
        final var enclosingFlow = context.frame.flowState;
        final var enclosingUnsafeDepth = context.frame.unsafeDepth;
        final var enclosingEffects = RaisedEffectFlow.beginCallable(context);
        final var enclosingScopedReceiverOrigin = context.frame.scopedReceiverOrigin;
        final var enclosingScopedReturnAllowed = context.frame.scopedReturnAllowed;
        final var enclosingExtensionScopedResult = context.frame.extensionScopedResult;
        final var enclosingCombinationBodyAllowed = context.frame.combinationBodyAllowed;
        final var enclosingOnceReturnAllowed = context.frame.onceReturnAllowed;
        context.scopedFlow.enterLambda(lambda.arrow);
        context.affinityFlow.enterLambda(lambda.arrow);
        context.frame.scopedReceiverOrigin = null;
        context.frame.scopedReturnAllowed = false;
        context.frame.extensionScopedResult = false;
        context.frame.combinationBodyAllowed = false;
        context.frame.onceReturnAllowed = false;
        context.frame.callableReceivers.add(null);
        context.frame.loopDepth = 0;
        context.frame.flowState = new FlowState();
        context.frame.unsafeDepth = 0;
        beginScope(context);
        try {
            for (int i = 0; i < lambda.params.size(); i++) {
                final var param = lambda.params.get(i);
                final var annotation = lambda.parameterTypes().get(i);
                if (!(annotation instanceof InferDescriptor)) {
                    TypeResolver.validateType(context, annotation, param);
                }
                declare(context, SYNTHETIC_VAR, param, annotation, BindingMutability.IMMUTABLE);
                define(context, param);
            }

            TypeDescriptor returnType = TypeDescriptor.ofUnit();
            for (final var stmt : lambda.body) {
                if (stmt instanceof Stmt.Return(Expr value, Token _)) {
                    returnType = value == null
                            ? TypeDescriptor.ofUnit()
                            : ExpressionFlowResolver.resolveExpression(context, value);
                } else {
                    context.statementResolver.resolve(stmt);
                }
            }

            final var parameterTypes = new ArrayList<TypeDescriptor>();
            for (final var param : lambda.params) {
                final var binding = context.symbols.getSymbol(param);
                parameterTypes.add(
                        binding.type() instanceof InferDescriptor ? TypeDescriptor.ofInfer() : binding.type());
            }

            return TypeDescriptor.functionWithEffectsOf(
                    "", returnType, parameterTypes, List.of(), List.copyOf(context.frame.raisedEffects));
        } finally {
            endScope(context);
            context.scopedFlow.exitLambda();
            context.affinityFlow.exitLambda();
            context.frame.callableReceivers.removeLast();
            context.frame.loopDepth = enclosingLoopDepth;
            context.frame.flowState = enclosingFlow;
            context.frame.unsafeDepth = enclosingUnsafeDepth;
            context.frame.scopedReceiverOrigin = enclosingScopedReceiverOrigin;
            context.frame.scopedReturnAllowed = enclosingScopedReturnAllowed;
            context.frame.extensionScopedResult = enclosingExtensionScopedResult;
            context.frame.combinationBodyAllowed = enclosingCombinationBodyAllowed;
            context.frame.onceReturnAllowed = enclosingOnceReturnAllowed;
            RaisedEffectFlow.endCallable(context, enclosingEffects);
        }
    }

    static FunctionDescriptor resolveConstrainedLambda(final ResolutionContext context, final Expr.Lambda lambda) {
        final var scheme = LambdaConstraintCollector.collect(context, lambda);
        if (scheme == null) return null;
        final var expectedType = TypeDescriptor.functionWithEffectsOf(
                "", TypeDescriptor.ofInfer(), scheme.parameterTypes(), scheme.typeParameters(), List.of());
        return resolveLambda(context, lambda, expectedType, true);
    }

    /// Maps a generic lambda's own binders onto the expected polymorphic function's binders. The
    /// two lists are matched positionally, so binder names may be alpha-renamed.
    private static Map<TypeParameterDescriptor, TypeDescriptor> lambdaBinderSubstitutions(
            final ResolutionContext context,
            final List<TypeParameterDescriptor> declared,
            final List<TypeParameterDescriptor> expected,
            final Token where) {
        if (declared.isEmpty()) return Map.of();
        if (expected.isEmpty()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.TYPE_MISMATCH_OR_FAILED_INFERENCE,
                    where,
                    "A generic lambda cannot be used where a monomorphic function type is expected."));
        }
        if (declared.size() != expected.size()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.TYPE_MISMATCH_OR_FAILED_INFERENCE,
                    where,
                    "Expected " + expected.size() + " lambda type parameters, found " + declared.size() + "."));
        }
        final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        for (var index = 0; index < declared.size(); index++) {
            final var declaredParameter = declared.get(index);
            final var expectedParameter = expected.get(index);
            if (declaredParameter.isHigherKinded()
                    || expectedParameter.isHigherKinded()
                    || declaredParameter.admitsNullableArguments() != expectedParameter.admitsNullableArguments()
                    || declaredParameter.admitsMutableArguments() != expectedParameter.admitsMutableArguments()
                    || declaredParameter.isReified() != expectedParameter.isReified()
                    || declaredParameter.isEffectKind() != expectedParameter.isEffectKind()
                    || declaredParameter.isEffectRowKind() != expectedParameter.isEffectRowKind()) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.TYPE_MISMATCH_OR_FAILED_INFERENCE,
                        where,
                        "Lambda type parameters do not match the expected function type."));
            }
            substitutions.put(declaredParameter, expectedParameter);
        }
        for (var index = 0; index < declared.size(); index++) {
            final var declaredParameter = declared.get(index);
            final var expectedParameter = expected.get(index);
            if (declaredParameter.bounds().size() != expectedParameter.bounds().size()) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.TYPE_MISMATCH_OR_FAILED_INFERENCE,
                        where,
                        "Lambda type-parameter bounds do not match the expected function type."));
            }
            for (var boundIndex = 0; boundIndex < declaredParameter.bounds().size(); boundIndex++) {
                final var substituted =
                        TypeSubstitution.substitute(declaredParameter.bounds().get(boundIndex), substitutions);
                if (!substituted.equals(expectedParameter.bounds().get(boundIndex))) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.TYPE_MISMATCH_OR_FAILED_INFERENCE,
                            where,
                            "Lambda type-parameter bound "
                                    + TypeFormatter.format(substituted)
                                    + " does not match the expected bound "
                                    + TypeFormatter.format(
                                            expectedParameter.bounds().get(boundIndex)) + "."));
                }
            }
        }
        return substitutions;
    }

    /// Resolves an explicitly binder-prefixed lambda. Its parameter annotations determine the
    /// parameter types; the return type is inferred from the body.
    static FunctionDescriptor resolveExplicitGenericLambda(final ResolutionContext context, final Expr.Lambda lambda) {
        if (lambda.typeParameters().isEmpty()) return null;
        if (lambda.parameterTypes().stream().anyMatch(type -> type instanceof InferDescriptor)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                    lambda.arrow,
                    "Every parameter of an explicitly polymorphic lambda needs a type annotation."));
        }
        final var expectedType = TypeDescriptor.functionWithEffectsOf(
                "", TypeDescriptor.ofInfer(), lambda.parameterTypes(), lambda.typeParameters(), List.of());
        TypeResolver.validateFunctionTypes(context, expectedType, lambda.arrow);
        return resolveLambda(context, lambda, expectedType);
    }

    static FunctionDescriptor generalizeLambda(
            final ResolutionContext context, final Expr.Lambda lambda, final FunctionDescriptor inferredType) {
        if (inferredType.parameters().stream().anyMatch(type -> containsFunctionScheme(context, type))
                || containsFunctionScheme(context, inferredType.returnType())) return null;
        final var unresolvedParameters = new HashSet<String>();
        for (int i = 0; i < lambda.params.size(); i++) {
            if (containsInfer(context, inferredType.parameters().get(i))) {
                unresolvedParameters.add(lambda.params.get(i).lexeme());
            }
        }
        final boolean hasUnresolvedReturn = containsInfer(context, inferredType.returnType());
        if (unresolvedParameters.isEmpty() && !hasUnresolvedReturn) return null;

        final var returnStmt =
                lambda.body.size() == 1 && lambda.body.getFirst() instanceof Stmt.Return returned ? returned : null;
        if (inferredType.typeParameters().isEmpty() && returnStmt == null) {
            return null;
        }
        final var returnedParameter = returnStmt != null && returnStmt.value() instanceof Expr.Variable variable
                ? lambda.params.stream()
                        .filter(parameter -> parameter.lexeme().equals(variable.name.lexeme()))
                        .findFirst()
                        .orElse(null)
                : null;
        if (hasUnresolvedReturn && returnedParameter == null) return null;
        if (inferredType.typeParameters().isEmpty()
                && returnStmt.value() != null
                && returnedParameter == null
                && referencesAnyVariable(context, returnStmt.value(), unresolvedParameters)) return null;

        final var scopeId = LAMBDA_TYPE_SCOPES.incrementAndGet();
        final var typeParameters = new ArrayList<>(inferredType.typeParameters());
        final var parameterTypes = new ArrayList<TypeDescriptor>(lambda.params.size());
        final var quantifiedParameters = new HashMap<String, TypeParameterDescriptor>();
        for (int i = 0; i < lambda.params.size(); i++) {
            if (inferredType.parameters().get(i) instanceof TypeParameterDescriptor parameter) {
                quantifiedParameters.put(lambda.params.get(i).lexeme(), parameter);
            }
        }
        for (int i = 0; i < lambda.params.size(); i++) {
            final var parameterType = inferredType.parameters().get(i);
            if (!containsInfer(context, parameterType)) {
                parameterTypes.add(parameterType);
                continue;
            }
            if (!(parameterType instanceof InferDescriptor)) return null;
            final var typeParameter = new TypeParameterDescriptor(scopeId, "LambdaT" + i);
            if (typeParameters.stream().noneMatch(existing -> existing.equals(typeParameter))) {
                typeParameters.add(typeParameter);
            }
            quantifiedParameters.put(lambda.params.get(i).lexeme(), typeParameter);
            parameterTypes.add(typeParameter);
        }

        final TypeDescriptor returnType;
        if (hasUnresolvedReturn) {
            final var parameterIndex = lambda.params.indexOf(returnedParameter);
            returnType = parameterTypes.get(parameterIndex);
        } else {
            returnType = inferredType.returnType();
        }

        if (typeParameters.size() == inferredType.typeParameters().size()) return null;
        final var generalized = TypeDescriptor.functionWithEffectsOf(
                "", returnType, parameterTypes, typeParameters, inferredType.raisedEffects());
        lambda.setType(generalized);
        return generalized;
    }

    private static boolean containsFunctionScheme(final ResolutionContext context, final TypeDescriptor descriptor) {
        return switch (descriptor) {
            case FunctionDescriptor function ->
                function.isGeneric()
                        || function.parameters().stream().anyMatch(type -> containsFunctionScheme(context, type))
                        || containsFunctionScheme(context, function.returnType());
            case NullableDescriptor nullable -> containsFunctionScheme(context, nullable.baseType());
            case ReferenceDescriptor reference -> containsFunctionScheme(context, reference.baseType());
            case ArrayDescriptor array -> containsFunctionScheme(context, array.elementType());
            case GenericDescriptor generic ->
                generic.typeParameters().stream().anyMatch(type -> containsFunctionScheme(context, type));
            default -> false;
        };
    }

    static boolean containsInfer(final ResolutionContext context, final TypeDescriptor descriptor) {
        return switch (descriptor) {
            case InferDescriptor _ -> true;
            case NullableDescriptor nullable -> containsInfer(context, nullable.baseType());
            case ReferenceDescriptor reference -> containsInfer(context, reference.baseType());
            case ArrayDescriptor array -> containsInfer(context, array.elementType());
            case GenericDescriptor generic ->
                generic.typeParameters().stream().anyMatch(type -> containsInfer(context, type));
            case FunctionDescriptor function ->
                containsInfer(context, function.returnType())
                        || function.parameters().stream().anyMatch(type -> containsInfer(context, type));
            default -> false;
        };
    }

    private static boolean referencesAnyVariable(
            final ResolutionContext context, final Expr expression, final Set<String> names) {
        return switch (expression) {
            case Expr.Variable variable -> names.contains(variable.name.lexeme());
            case Expr.Assignment assignment ->
                names.contains(assignment.name.lexeme()) || referencesAnyVariable(context, assignment.value, names);
            case Expr.CoalesceAssignment assignment ->
                names.contains(assignment.name.lexeme()) || referencesAnyVariable(context, assignment.value, names);
            case Expr.Binary binary ->
                referencesAnyVariable(context, binary.left, names)
                        || referencesAnyVariable(context, binary.right, names);
            case Expr.Call call ->
                names.contains(call.callee.lexeme())
                        || call.arguments.stream()
                                .anyMatch(argument -> referencesAnyVariable(context, argument, names));
            case Expr.Invoke invoke ->
                referencesAnyVariable(context, invoke.callee, names)
                        || invoke.arguments.stream()
                                .anyMatch(argument -> referencesAnyVariable(context, argument, names));
            case Expr.MemberCall call ->
                referencesAnyVariable(context, call.receiver, names)
                        || call.arguments.stream()
                                .anyMatch(argument -> referencesAnyVariable(context, argument, names));
            case Expr.Property property -> referencesAnyVariable(context, property.receiver, names);
            case Expr.PropertyAssignment assignment ->
                referencesAnyVariable(context, assignment.property.receiver, names)
                        || referencesAnyVariable(context, assignment.value, names);
            case Expr.PropertyCompoundAssignment assignment ->
                referencesAnyVariable(context, assignment.property.receiver, names)
                        || referencesAnyVariable(context, assignment.value, names);
            case Expr.ArrayLiteral literal ->
                literal.elements.stream().anyMatch(element -> referencesAnyVariable(context, element, names));
            case Expr.Index index ->
                referencesAnyVariable(context, index.array, names)
                        || referencesAnyVariable(context, index.index, names);
            case Expr.IndexAssignment assignment ->
                referencesAnyVariable(context, assignment.array, names)
                        || referencesAnyVariable(context, assignment.index, names)
                        || referencesAnyVariable(context, assignment.value, names);
            case Expr.Grouping grouping -> referencesAnyVariable(context, grouping.expression, names);
            case Expr.Spread spread -> referencesAnyVariable(context, spread.expression, names);
            case Expr.ValueBlock block ->
                block.statements.stream().anyMatch(statement -> switch (statement) {
                            case Stmt.Expression statementExpression ->
                                referencesAnyVariable(context, statementExpression.expression(), names);
                            case Stmt.Var variable ->
                                variable.initializer() != null
                                        && referencesAnyVariable(context, variable.initializer(), names);
                            case Stmt.Return returned ->
                                returned.value() != null && referencesAnyVariable(context, returned.value(), names);
                            default -> false;
                        })
                        || referencesAnyVariable(context, block.value, names);
            case Expr.If iff -> {
                final var thenNames = new HashSet<>(names);
                final var candidate =
                        iff.condition instanceof Expr.Grouping grouping ? grouping.expression : iff.condition;
                if (candidate instanceof Expr.SumCaseTest test) {
                    for (final var argument : test.pattern.arguments()) {
                        if (argument.binding() != null)
                            thenNames.remove(argument.binding().lexeme());
                    }
                }
                yield referencesAnyVariable(context, iff.condition, names)
                        || referencesAnyVariable(context, iff.thenExpr, thenNames)
                        || referencesAnyVariable(context, iff.elseExpr, names);
            }
            case Expr.Do doExpression -> referencesAnyVariable(context, doExpression.lowered(), names);
            case Expr.Pipe pipe -> {
                if (pipe.lowered() != null) {
                    yield referencesAnyVariable(context, pipe.lowered(), names);
                }
                yield referencesAnyVariable(context, pipe.source, names)
                        || referencesAnyVariable(context, pipe.stage, names);
            }
            case Expr.Pipeline pipeline -> {
                if (!pipeline.isComprehension()) {
                    yield referencesAnyVariable(context, pipeline.source, names)
                            || pipeline.stages.stream().anyMatch(stage -> {
                                final var stageNames = new HashSet<>(names);
                                if (stage instanceof Expr.PipelineStage.Map m && m.binding() != null)
                                    stageNames.remove(m.binding().lexeme());
                                if (stage instanceof Expr.PipelineStage.FlatMap f && f.binding() != null)
                                    stageNames.remove(f.binding().lexeme());
                                if (stage instanceof Expr.PipelineStage.Filter f && f.binding() != null)
                                    stageNames.remove(f.binding().lexeme());
                                if (stage instanceof Expr.PipelineStage.DropWhile d && d.binding() != null)
                                    stageNames.remove(d.binding().lexeme());
                                if (stage instanceof Expr.PipelineStage.TakeWhile t && t.binding() != null)
                                    stageNames.remove(t.binding().lexeme());
                                return referencesAnyVariable(context, stage.expression(), stageNames);
                            });
                }
                final var scopedNames = new HashSet<>(names);
                boolean references = false;
                for (final var clause : pipeline.clauses()) {
                    switch (clause) {
                        case Expr.PipelineClause.Generator generator -> {
                            references |= referencesAnyVariable(context, generator.source(), scopedNames);
                            scopedNames.remove(generator.binding().lexeme());
                        }
                        case Expr.PipelineClause.Let let -> {
                            references |= referencesAnyVariable(context, let.expression(), scopedNames);
                            scopedNames.remove(let.binding().lexeme());
                        }
                        case Expr.PipelineClause.Guard guard ->
                            references |= referencesAnyVariable(context, guard.condition(), scopedNames);
                    }
                }
                switch (pipeline.result()) {
                    case Expr.PipelineResult.Yield yielded ->
                        references |= referencesAnyVariable(context, yielded.expression(), scopedNames);
                    case Expr.PipelineResult.Collect collect -> {
                        references |= referencesAnyVariable(context, collect.expression(), scopedNames);
                        references |= referencesAnyVariable(context, collect.sink(), scopedNames);
                    }
                }
                yield references;
            }
            case Expr.Match match ->
                referencesAnyVariable(context, match.scrutinee, names)
                        || match.arms.stream().anyMatch(arm -> {
                            final var armNames = new HashSet<>(names);
                            arm.pattern().bindingNames().forEach(name -> armNames.remove(name.lexeme()));
                            return arm.guard() != null && referencesAnyVariable(context, arm.guard(), armNames)
                                    || referencesAnyVariable(context, arm.expression(), armNames);
                        })
                        || match.effectArms.stream().anyMatch(arm -> {
                            final var armNames = new HashSet<>(names);
                            arm.pattern().bindingNames().forEach(name -> armNames.remove(name.lexeme()));
                            if (arm.suppressedBinding() != null)
                                armNames.remove(arm.suppressedBinding().lexeme());
                            if (arm.guard() != null && referencesAnyVariable(context, arm.guard(), armNames)) {
                                return true;
                            }
                            if (arm.resumeBinding() != null)
                                armNames.remove(arm.resumeBinding().lexeme());
                            return referencesAnyVariable(context, arm.expression(), armNames);
                        });
            case Expr.Raise perform -> referencesAnyVariable(context, perform.effect, names);
            case Expr.Unsafe unsafe -> referencesAnyVariable(context, unsafe.expression, names);
            case Expr.Handle handle ->
                referencesAnyVariable(context, handle.expression, names)
                        || handle.handler != null && referencesAnyVariable(context, handle.handler, names)
                        || handle.arms.stream().anyMatch(arm -> {
                            final var armNames = new HashSet<>(names);
                            arm.pattern().bindingNames().forEach(name -> armNames.remove(name.lexeme()));
                            return arm.guard() != null && referencesAnyVariable(context, arm.guard(), armNames)
                                    || referencesAnyVariable(context, arm.expression(), armNames);
                        });
            case Expr.HandlerDispatch dispatch ->
                dispatch.arms.stream().anyMatch(arm -> {
                    final var armNames = new HashSet<>(names);
                    arm.pattern().bindingNames().forEach(name -> armNames.remove(name.lexeme()));
                    return arm.guard() != null && referencesAnyVariable(context, arm.guard(), armNames)
                            || referencesAnyVariable(context, arm.expression(), armNames);
                });
            case Expr.HandlerLiteral handler -> referencesAnyVariable(context, handler.implementation, names);
            case Expr.ModelLiteral literal ->
                literal.assignments.stream()
                        .anyMatch(assignment -> referencesAnyVariable(context, assignment.value(), names));
            case Expr.PropertyIdReference _ -> false;
            case Expr.Logical logical ->
                referencesAnyVariable(context, logical.left, names)
                        || referencesAnyVariable(context, logical.right, names);
            case Expr.Coalesce coalesce ->
                referencesAnyVariable(context, coalesce.left, names)
                        || referencesAnyVariable(context, coalesce.right, names);
            case Expr.Unary unary -> referencesAnyVariable(context, unary.right, names);
            case Expr.TypeTest test -> referencesAnyVariable(context, test.value, names);
            case Expr.SumCaseTest test -> referencesAnyVariable(context, test.value, names);
            case Expr.Cast cast -> referencesAnyVariable(context, cast.value, names);
            case Expr.Lambda nested ->
                nested.body.stream()
                        .anyMatch(statement -> statement instanceof Stmt.Return returned
                                && returned.value() != null
                                && referencesAnyVariable(context, returned.value(), names));
            case Expr.AnonymousObject object ->
                object.initializers().stream()
                        .anyMatch(initializer -> referencesAnyVariable(context, initializer, names));
            case Expr.SuffixedLiteral literal ->
                literal.factoryCall() != null && referencesAnyVariable(context, literal.factoryCall(), names);
            case Expr.PropertyReference _ -> false;
            case Expr.Literal _ -> false;
        };
    }

    static FunctionDescriptor resolveLambda(
            final ResolutionContext context, final Expr.Lambda lambda, final FunctionDescriptor expectedType) {
        new LambdaCaptureValidator(context).validate(lambda);
        return resolveLambda(context, lambda, expectedType, false);
    }

    private static FunctionDescriptor resolveLambda(
            final ResolutionContext context,
            final Expr.Lambda lambda,
            final FunctionDescriptor expectedType,
            final boolean inferRaisedEffects) {
        if (lambda.implicitParameter() != null && expectedType.arity() > 1) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.TYPE_MISMATCH_OR_FAILED_INFERENCE,
                    lambda.arrow,
                    "An arrowless trailing lambda can infer 'it' only for a unary function; "
                            + "name parameters explicitly for other arities."));
        }
        final var lambdaParameters = lambda.parameterTokens(expectedType.arity());
        final var lambdaArity = lambdaParameters.size();
        if (lambdaArity != expectedType.arity()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.TYPE_MISMATCH_OR_FAILED_INFERENCE,
                    lambda.arrow,
                    "Expected " + expectedType.arity() + " lambda parameters, found " + lambdaArity));
            return expectedType;
        }

        final var enclosingLoopDepth = context.frame.loopDepth;
        final var enclosingFlow = context.frame.flowState;
        final var enclosingUnsafeDepth = context.frame.unsafeDepth;
        final var enclosingScopedReceiverOrigin = context.frame.scopedReceiverOrigin;
        final var enclosingScopedReturnAllowed = context.frame.scopedReturnAllowed;
        final var enclosingExtensionScopedResult = context.frame.extensionScopedResult;
        final var enclosingCombinationBodyAllowed = context.frame.combinationBodyAllowed;
        final var enclosingReturnRefinementDeclaration = context.frame.returnRefinementDeclaration;
        final var enclosingReturnRefinement = context.frame.returnRefinement;
        final var enclosingReturnTailExpression = context.frame.returnTailExpression;
        final var enclosingEffects = RaisedEffectFlow.beginCallable(context);
        TypeResolver.validateType(context, expectedType, lambda.arrow);
        final var expectedBinders = expectedType.typeParameters();
        final var declaredBinders = lambda.typeParameters();
        for (final var parameter : declaredBinders) {
            TypeResolver.resolveTypeNames(context, parameter, lambda.arrow);
        }
        final var binderSubstitutions =
                lambdaBinderSubstitutions(context, declaredBinders, expectedBinders, lambda.arrow);
        final var lambdaTypeParameters = declaredBinders.isEmpty() ? expectedBinders : declaredBinders;
        context.enterInferableReifiedScope(false, lambdaTypeParameters);
        context.scopedFlow.enterLambda(lambda.arrow);
        context.affinityFlow.enterLambda(lambda.arrow);
        // A lambda body is its own callable: the enclosing receiver is neither its `this` nor its
        // receiver-tied result.
        final var enclosingScopedBlockReceiver = context.frame.scopedBlockReceiver;
        final var enclosingScopedBlockReceiverToken = context.frame.scopedBlockReceiverToken;
        final var enclosingOnceReturnAllowed = context.frame.onceReturnAllowed;
        context.frame.scopedReceiverOrigin = null;
        context.frame.scopedReturnAllowed = false;
        context.frame.extensionScopedResult = false;
        context.frame.combinationBodyAllowed = false;
        context.frame.onceReturnAllowed = false;
        context.frame.scopedBlockReceiver = false;
        context.frame.returnRefinementDeclaration = null;
        context.frame.returnRefinement = null;
        context.frame.returnTailExpression = null;
        // A nested lambda inherits the enclosing block receiver token but declares no receiver of
        // its own, which is exactly the capture the resolver reports.
        var receiverToken = (Token) null;
        context.frame.callableReceivers.add(null);
        context.frame.loopDepth = 0;
        context.frame.flowState = new FlowState();
        context.frame.unsafeDepth = 0;
        context.frame.returnRefinementDeclaration = null;
        context.frame.returnRefinement = null;
        context.frame.returnTailExpression = null;
        beginScope(context);
        try {
            if (expectedType.receiverType() != null) {
                receiverToken = new Token(
                        com.maruseron.zeron.scan.TokenType.IDENTIFIER,
                        "$zeron$receiver$" + context.frame.nextReceiverScopeId++,
                        null,
                        lambda.arrow.span());
                lambda.setReceiverSymbolToken(receiverToken);
                declare(
                        context,
                        SYNTHETIC_VAR,
                        receiverToken,
                        expectedType.receiverType(),
                        BindingMutability.IMMUTABLE);
                define(context, receiverToken);
                context.frame.receiverScopes.push(
                        new FunctionResolutionFrame.ReceiverScope(expectedType.receiverType(), receiverToken));
                if (expectedType.scopedReceiver()) {
                    context.frame.scopedReceiverOrigin = context.scopedFlow.bindReceiver(receiverToken, "scoped block");
                    context.frame.scopedBlockReceiver = true;
                    context.frame.scopedBlockReceiverToken = receiverToken;
                }
                context.frame.callableReceivers.set(context.frame.callableReceivers.size() - 1, receiverToken);
            }
            for (int i = 0; i < lambdaParameters.size(); i++) {
                final var parameter = lambdaParameters.get(i);
                final var annotation = i < lambda.parameterTypes().size()
                        ? lambda.parameterTypes().get(i)
                        : TypeDescriptor.ofInfer();
                final var substitutedAnnotation = TypeSubstitution.substitute(annotation, binderSubstitutions);
                final var parameterType = annotation instanceof InferDescriptor
                        ? expectedType.parameters().get(i)
                        : annotation;
                if (!(annotation instanceof InferDescriptor)) {
                    TypeResolver.validateType(context, annotation, parameter);
                    if (!substitutedAnnotation.equals(expectedType.parameters().get(i))) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.TYPE_MISMATCH_OR_FAILED_INFERENCE,
                                parameter,
                                "Lambda parameter type " + TypeFormatter.format(annotation)
                                        + " does not match expected type "
                                        + TypeFormatter.format(
                                                expectedType.parameters().get(i)) + "."));
                    }
                }
                declare(context, SYNTHETIC_VAR, parameter, parameterType, BindingMutability.IMMUTABLE);
                define(context, parameter);
                if (expectedType.isScopedParameter(i)
                        || ContainerQualifiers.isScoped(
                                expectedType.parameters().get(i))) {
                    context.scopedFlow.bindParameter(parameter, parameter.lexeme());
                }
                if (expectedType.isBorrowParameter(i)) {
                    context.affinityFlow.bindBorrowedParameter(parameter);
                } else if (expectedType.isOnceParameter(i)
                        || ContainerQualifiers.isOnce(expectedType.parameters().get(i))) {
                    context.affinityFlow.bindParameter(parameter, parameter.lexeme());
                }
            }
            trackLambdaReassignments(context, lambda.body);

            TypeDescriptor returnType = TypeDescriptor.ofUnit();
            for (final var stmt : lambda.body) {
                if (stmt instanceof Stmt.Return(Expr value, Token _)) {
                    if (value != null && expectedType.scopedReceiver()) {
                        context.scopedFlow.checkReturn(value, lambda.arrow);
                    }
                    returnType = value == null
                            ? TypeDescriptor.ofUnit()
                            : ExpressionFlowResolver.resolveExpression(context, value);
                } else {
                    context.statementResolver.resolve(stmt);
                }
            }

            final var unresolvedReturn = TypeSubstitution.containsTypeParameter(expectedType.returnType());
            if (!(expectedType.returnType() instanceof InferDescriptor) && !unresolvedReturn) {
                ensureAssignable(context, expectedType.returnType(), returnType, lambda.arrow);
            }

            final var parameterTypes = new ArrayList<TypeDescriptor>(lambdaParameters.size());
            for (final var parameter : lambdaParameters) {
                parameterTypes.add(context.symbols.getSymbol(parameter).type());
            }
            final var resolvedReturn = expectedType.returnType() instanceof InferDescriptor || unresolvedReturn
                    ? returnType
                    : expectedType.returnType();
            // An effect row with a row variable, or an applied effect whose arguments mention an
            // open type parameter, must be inferred from the lambda body. Otherwise the expected
            // row would be copied back verbatim and a generic `Yield<T>` call site would never
            // bind `T` from the lambda's actual `Yield<Int>`.
            final var inferEffects = EffectRows.containsRowVariable(expectedType.raisedEffects())
                    || expectedType.raisedEffects().stream().anyMatch(TypeSubstitution::containsTypeParameter);
            final var raisedEffects = inferRaisedEffects || inferEffects
                    ? List.copyOf(context.frame.raisedEffects)
                    : expectedType.raisedEffects();
            final var resolvedType = (expectedType.receiverType() == null
                            ? TypeDescriptor.functionWithEffectsOf(
                                    expectedType.name(),
                                    resolvedReturn,
                                    parameterTypes,
                                    lambdaTypeParameters,
                                    raisedEffects)
                            : TypeDescriptor.receiverFunctionOf(
                                    expectedType.name(),
                                    expectedType.receiverType(),
                                    resolvedReturn,
                                    parameterTypes,
                                    lambdaTypeParameters,
                                    raisedEffects))
                    .withHiddenSlots(expectedType.hiddenEvidenceCount(), expectedType.hiddenDescriptorCount())
                    .withScopedSignature(
                            expectedType.scopedParameterFlags(),
                            expectedType.scopedReceiver(),
                            expectedType.scopedResult())
                    .withAffinitySignature(
                            expectedType.onceParameterFlags(),
                            expectedType.onceReceiver(),
                            expectedType.onceResult(),
                            expectedType.borrowReceiver())
                    .withParameterModes(expectedType.parameterModes(), expectedType.borrowOnceParameterFlags());
            if (lambda.codeModelType() != null) {
                validateCodeModelLambda(context, lambda, lambdaParameters);
            }
            if (!inferRaisedEffects && !inferEffects) {
                RaisedEffectFlow.verifyCallable(context, expectedType.raisedEffects(), lambda.arrow);
            }
            lambda.setType(resolvedType);
            return resolvedType;
        } finally {
            if (receiverToken != null) context.frame.receiverScopes.pop();
            endScope(context);
            context.scopedFlow.exitLambda();
            context.affinityFlow.exitLambda();
            context.frame.callableReceivers.removeLast();
            context.frame.loopDepth = enclosingLoopDepth;
            context.frame.flowState = enclosingFlow;
            context.frame.unsafeDepth = enclosingUnsafeDepth;
            context.frame.scopedReceiverOrigin = enclosingScopedReceiverOrigin;
            context.frame.scopedReturnAllowed = enclosingScopedReturnAllowed;
            context.frame.extensionScopedResult = enclosingExtensionScopedResult;
            context.frame.combinationBodyAllowed = enclosingCombinationBodyAllowed;
            context.frame.onceReturnAllowed = enclosingOnceReturnAllowed;
            context.frame.scopedBlockReceiver = enclosingScopedBlockReceiver;
            context.frame.scopedBlockReceiverToken = enclosingScopedBlockReceiverToken;
            context.frame.returnRefinementDeclaration = enclosingReturnRefinementDeclaration;
            context.frame.returnRefinement = enclosingReturnRefinement;
            context.frame.returnTailExpression = enclosingReturnTailExpression;
            context.exitInferableReifiedScope(false, lambdaTypeParameters);
            RaisedEffectFlow.endCallable(context, enclosingEffects);
        }
    }

    private static void trackLambdaReassignments(final ResolutionContext context, final List<Stmt> body) {
        for (final var statement : body) {
            if (statement instanceof Stmt.Var variable) {
                trackLambdaReassignments(context, variable.initializer());
            } else if (statement instanceof Stmt.Expression expression) {
                trackLambdaReassignments(context, expression.expression());
            } else if (statement instanceof Stmt.Return returned) {
                trackLambdaReassignments(context, returned.value());
            } else if (statement instanceof Stmt.Block block) {
                trackLambdaReassignments(context, block.statements());
            } else if (statement instanceof Stmt.If branch) {
                trackLambdaReassignments(context, branch.condition());
                trackLambdaReassignments(context, branch.thenBranch());
                if (branch.elseBranch() != null) {
                    trackLambdaReassignments(context, branch.elseBranch());
                }
            } else if (statement instanceof Stmt.While loop) {
                trackLambdaReassignments(context, loop.condition());
                trackLambdaReassignments(context, loop.body());
            } else if (statement instanceof Stmt.For loop) {
                trackLambdaReassignments(context, loop.iterable());
                trackLambdaReassignments(context, loop.body());
            } else if (statement instanceof Stmt.Using using) {
                for (final var resource : using.resources()) {
                    trackLambdaReassignments(context, resource.declaration().initializer());
                }
                trackLambdaReassignments(context, using.body());
            }
        }
    }

    private static void trackLambdaReassignments(final ResolutionContext context, final Stmt statement) {
        if (statement == null) return;
        if (statement instanceof Stmt.Block block) {
            trackLambdaReassignments(context, block.statements());
        } else if (statement instanceof Stmt.Expression expression) {
            trackLambdaReassignments(context, expression.expression());
        } else if (statement instanceof Stmt.Return returned) {
            trackLambdaReassignments(context, returned.value());
        } else if (statement instanceof Stmt.Var variable) {
            trackLambdaReassignments(context, variable.initializer());
        } else if (statement instanceof Stmt.If branch) {
            trackLambdaReassignments(context, branch.condition());
            trackLambdaReassignments(context, branch.thenBranch());
            if (branch.elseBranch() != null) trackLambdaReassignments(context, branch.elseBranch());
        } else if (statement instanceof Stmt.While loop) {
            trackLambdaReassignments(context, loop.condition());
            trackLambdaReassignments(context, loop.body());
        } else if (statement instanceof Stmt.For loop) {
            trackLambdaReassignments(context, loop.iterable());
            trackLambdaReassignments(context, loop.body());
        } else if (statement instanceof Stmt.Using using) {
            for (final var resource : using.resources()) {
                trackLambdaReassignments(context, resource.declaration().initializer());
            }
            trackLambdaReassignments(context, using.body());
        }
    }

    private static void trackLambdaReassignments(final ResolutionContext context, final Expr expression) {
        if (expression == null) return;
        if (expression instanceof Expr.Assignment assignment) {
            trackLambdaReassignment(context, assignment.name);
            trackLambdaReassignments(context, assignment.value);
        } else if (expression instanceof Expr.CoalesceAssignment assignment) {
            trackLambdaReassignment(context, assignment.name);
            trackLambdaReassignments(context, assignment.value);
        } else if (expression instanceof Expr.Binary binary) {
            trackLambdaReassignments(context, binary.left);
            trackLambdaReassignments(context, binary.right);
        } else if (expression instanceof Expr.Call call) {
            call.arguments.forEach(argument -> trackLambdaReassignments(context, argument));
        } else if (expression instanceof Expr.Invoke invoke) {
            trackLambdaReassignments(context, invoke.callee);
            for (final var argument : invoke.arguments) {
                trackLambdaReassignments(context, argument);
            }
        } else if (expression instanceof Expr.Lambda lambda) {
            trackLambdaReassignments(context, lambda.body);
        }
    }

    private static void trackLambdaReassignment(final ResolutionContext context, final Token name) {
        if (!context.symbols.containsSymbol(name)) return;
        final var binding = context.symbols.getSymbol(name);
        if (!binding.mutability().isReassignable()) return;
        context.reassignedBindings.add(binding.name());
        context.reassignedBindingNames.add(binding.name().lexeme());
        context.recordReference(name, binding.name(), binding.type());
    }

    static void validateCodeModelLambda(
            final ResolutionContext context, final Expr.Lambda lambda, final List<Token> parameters) {
        if (lambda.body.size() != 1
                || !(lambda.body.getFirst() instanceof Stmt.Return)
                || ((Stmt.Return) lambda.body.getFirst()).value() == null) {
            rejectCodeModel(context, lambda, "CodeModel lambdas must contain one expression.");
        }
        final var returned = (Stmt.Return) lambda.body.getFirst();
        final var parameterTokens = Collections.newSetFromMap(new IdentityHashMap<Token, Boolean>());
        parameterTokens.addAll(parameters);
        if (lambda.receiverSymbolToken() != null) parameterTokens.add(lambda.receiverSymbolToken());
        validateCodeModelExpression(context, lambda, returned.value(), parameterTokens);
    }

    private static void validateCodeModelExpression(
            final ResolutionContext context,
            final Expr.Lambda lambda,
            final Expr expression,
            final Set<Token> parameters) {
        switch (expression) {
            case Expr.Grouping grouping ->
                validateCodeModelExpression(context, lambda, grouping.expression, parameters);
            case Expr.Literal literal -> {
                final var type = literal.getType();
                if (!(type instanceof StringDescriptor
                        || type instanceof BooleanDescriptor
                        || type instanceof IntDescriptor
                        || type instanceof LongDescriptor
                        || type instanceof ByteDescriptor
                        || type instanceof FloatDescriptor
                        || type instanceof NullDescriptor)) {
                    rejectCodeModel(context, lambda, "This literal type is not supported in a CodeModel.");
                }
            }
            case Expr.Variable variable -> {
                if (variable.implicitFieldReceiver() != null || variable.implicitPropertyReceiver() != null) {
                    rejectCodeModel(context, lambda, "Implicit member references are not supported in a CodeModel.");
                }
                final var symbol = variable.resolvedSymbolToken();
                if (parameters.contains(symbol)) break;
                if (!context.symbols.containsSymbol(symbol)
                        || context.symbols.getSymbol(symbol).mutability().isReassignable()) {
                    rejectCodeModel(context, lambda, "CodeModel captures must be immutable values.");
                }
            }
            case Expr.Property property -> {
                if (!property.resolvedAsProperty() || property.safeNavigation() || property.extensionCall() != null) {
                    rejectCodeModel(context, lambda, "This property access is not supported in a CodeModel.");
                }
                validateCodeModelExpression(context, lambda, property.receiver, parameters);
            }
            case Expr.Binary binary -> {
                final var operator = binary.operator.type();
                if (!(operator == com.maruseron.zeron.scan.TokenType.EQUAL_EQUAL
                        || operator == com.maruseron.zeron.scan.TokenType.BANG_EQUAL
                        || operator == com.maruseron.zeron.scan.TokenType.GREATER
                        || operator == com.maruseron.zeron.scan.TokenType.GREATER_EQUAL
                        || operator == com.maruseron.zeron.scan.TokenType.LESS
                        || operator == com.maruseron.zeron.scan.TokenType.LESS_EQUAL)) {
                    rejectCodeModel(context, lambda, "Only comparisons are supported in a CodeModel.");
                }
                validateCodeModelExpression(context, lambda, binary.left, parameters);
                validateCodeModelExpression(context, lambda, binary.right, parameters);
            }
            case Expr.Logical logical -> {
                final var operator = logical.operator.type();
                if (operator != com.maruseron.zeron.scan.TokenType.AND
                        && operator != com.maruseron.zeron.scan.TokenType.OR) {
                    rejectCodeModel(context, lambda, "Only Boolean conjunction and disjunction are supported.");
                }
                validateCodeModelExpression(context, lambda, logical.left, parameters);
                validateCodeModelExpression(context, lambda, logical.right, parameters);
            }
            case Expr.Unary unary -> {
                if (unary.operator.type() != com.maruseron.zeron.scan.TokenType.BANG
                        && unary.operator.type() != com.maruseron.zeron.scan.TokenType.NOT) {
                    rejectCodeModel(context, lambda, "Only Boolean negation is supported in a CodeModel.");
                }
                validateCodeModelExpression(context, lambda, unary.right, parameters);
            }
            case Expr.TypeTest test -> {
                if (!test.nullTest) rejectCodeModel(context, lambda, "Only null tests are supported in a CodeModel.");
                validateCodeModelExpression(context, lambda, test.value, parameters);
            }
            default -> rejectCodeModel(context, lambda, "This expression is not supported in a CodeModel.");
        }
    }

    private static void rejectCodeModel(
            final ResolutionContext context, final Expr.Lambda lambda, final String message) {
        context.diagnostics.abort(
                new ResolutionError(DiagnosticCatalog.TYPE_MISMATCH_OR_FAILED_INFERENCE, lambda.arrow, message));
    }

    static boolean isFunctionReferenceCandidate(final ResolutionContext context, final Expr expression) {
        return expression instanceof Expr.Variable variable
                && variable.explicitFunctionTypeArguments.isEmpty()
                && variable.resolvedFunctionName() == null
                && !context.symbols.containsSymbol(variable.name)
                && MemberInteropResolver.resolveFunctionName(context, variable.name.lexeme(), variable.name) != null;
    }

    static TypeDescriptor refineInferredType(
            final ResolutionContext context,
            final Expr expr,
            final TypeDescriptor type,
            final TypeDescriptor otherType) {
        if (!(expr instanceof Expr.Variable variable)
                || !(type instanceof InferDescriptor)
                || otherType instanceof InferDescriptor
                || !context.symbols.containsSymbol(variable.name)
                || !(context.symbols.getSymbol(variable.name).type() instanceof InferDescriptor)) {
            return type;
        }

        context.symbols.setResolvedType(variable.name, otherType);
        return otherType;
    }

    static void resolveFunction(final ResolutionContext context, final Stmt.Function function) {
        final var enclosingLoopDepth = context.frame.loopDepth;
        final var enclosingFlow = context.frame.flowState;
        final var enclosingUnsafeDepth = context.frame.unsafeDepth;
        final var enclosingScopedReceiverOrigin = context.frame.scopedReceiverOrigin;
        final var enclosingScopedReturnAllowed = context.frame.scopedReturnAllowed;
        final var enclosingExtensionScopedResult = context.frame.extensionScopedResult;
        final var enclosingCombinationBodyAllowed = context.frame.combinationBodyAllowed;
        final var enclosingOnceReturnAllowed = context.frame.onceReturnAllowed;
        final var enclosingRelativeReturnParameter = context.frame.relativeReturnParameter;
        final var enclosingReturnRefinementDeclaration = context.frame.returnRefinementDeclaration;
        final var enclosingReturnRefinement = context.frame.returnRefinement;
        final var enclosingReturnTailExpression = context.frame.returnTailExpression;
        final var enclosingEffects = RaisedEffectFlow.beginCallable(context);
        final var enclosingRepresentationContext = context.representationContext;
        final var exported = function.isPublic();
        context.frame.scopedReceiverOrigin = null;
        context.frame.scopedReturnAllowed = false;
        context.frame.extensionScopedResult = false;
        context.frame.combinationBodyAllowed = false;
        context.frame.relativeReturnParameter = null;
        context.frame.onceReturnAllowed = function.typeDescriptor().onceResult();
        // ZEP-0237: a result that mentions a relative type parameter follows the unique source
        // parameter that mentions it. Zero or two source parameters have no sound answer.
        final var relativeResult = ScopedFlow.relativeResultParameter(function.typeDescriptor());
        if (relativeResult != null) {
            final var sourceIndex = ScopedFlow.relativeSourceIndex(function.typeDescriptor(), relativeResult);
            if (sourceIndex < 0) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_SCOPED_RELATIONSHIP,
                        function.name(),
                        sourceIndex == -2
                                ? "The result mentions relative type parameter '"
                                        + relativeResult.name() + "' from more than one parameter; "
                                        + "the relationship is ambiguous."
                                : "The result mentions relative type parameter '"
                                        + relativeResult.name() + "' but no parameter supplies it; "
                                        + "a free function cannot create an origin."));
            } else {
                context.frame.scopedReturnAllowed = relativeResult.admitsScopedArguments();
                // ZEP-0237: an `admits once` relative result returns affinity to the caller.
                if (relativeResult.admitsOnceArguments()) {
                    context.frame.onceReturnAllowed = true;
                }
                context.frame.relativeReturnParameter = function.parameters().get(sourceIndex);
            }
        }
        final var typeParameters = function.typeDescriptor().typeParameters();
        context.enterInferableReifiedScope(exported, typeParameters);
        context.representationContext = isNewtypeNamespace(context) || context.newtypeWitnessHelpers.contains(function);
        context.frame.loopDepth = 0;
        context.frame.flowState = new FlowState();
        context.frame.unsafeDepth = 0;
        final var returnRefinement = ReturnRefinementResolver.info(context, function);
        context.frame.returnRefinementDeclaration = returnRefinement == null ? null : function;
        context.frame.returnRefinement = returnRefinement;
        context.frame.returnTailExpression = null;
        beginScope(context);
        context.frame.expectedReturnTypes.push(
                context.representationContext
                        ? NewtypeRepresentations.resolve(
                                function.typeDescriptor().returnType())
                        : function.typeDescriptor().returnType());
        try {
            resolveParametersAndDefaults(
                    context,
                    function,
                    function.parameters(),
                    function.typeDescriptor(),
                    function.defaultValues(),
                    function.minimumArity());
            ParameterRefinementResolver.injectEntryFacts(context, function);
            resolveStmts(context, function.body());
            final var resolvedType = ensureReturns(
                    context, function.name(), function.typeDescriptor().returnType(), function.body());
            ensureReturnsOnAllPaths(context, function.name(), resolvedType);
            if (function.typeDescriptor().returnType() instanceof InferDescriptor) {
                context.symbols.setResolvedReturnType(
                        MemberInteropResolver.functionSymbolToken(context, function.name()), resolvedType);
            }
            final var entryMain = function.name().lexeme().equals("main")
                    && context.currentNamespaceName == null
                    && Objects.equals(context.currentSourcePath, context.entrySourcePath);
            if (entryMain) {
                context.entryAwaits = context.frame.raisedEffects.stream()
                        .anyMatch(effect -> effect.name().equals("zeron.concurrent.Await"));
            }
            final var inferredEntryEffects = entryMain
                    && function.typeDescriptor().returnType() instanceof InferDescriptor
                    && function.typeDescriptor().raisedEffects().isEmpty();
            if (!inferredEntryEffects) {
                RaisedEffectFlow.verifyCallable(
                        context,
                        function.typeDescriptor().raisedEffects(),
                        function.name(),
                        entryMain ? Set.of("zeron.concurrent.Await") : Set.of());
            }

            context.diagnostics.debug(
                    () -> " resolved function " + function.name().lexeme()
                            + " -> "
                            + context.symbols
                                    .getFunction(MemberInteropResolver.functionSymbolToken(context, function.name()))
                                    .type());
        } finally {
            context.frame.expectedReturnTypes.pop();
            endScope(context);
            context.frame.loopDepth = enclosingLoopDepth;
            context.frame.flowState = enclosingFlow;
            context.frame.unsafeDepth = enclosingUnsafeDepth;
            context.frame.scopedReceiverOrigin = enclosingScopedReceiverOrigin;
            context.frame.scopedReturnAllowed = enclosingScopedReturnAllowed;
            context.frame.extensionScopedResult = enclosingExtensionScopedResult;
            context.frame.combinationBodyAllowed = enclosingCombinationBodyAllowed;
            context.frame.relativeReturnParameter = enclosingRelativeReturnParameter;
            context.frame.onceReturnAllowed = enclosingOnceReturnAllowed;
            context.frame.returnRefinementDeclaration = enclosingReturnRefinementDeclaration;
            context.frame.returnRefinement = enclosingReturnRefinement;
            context.frame.returnTailExpression = enclosingReturnTailExpression;
            context.exitInferableReifiedScope(exported, typeParameters);
            context.representationContext = enclosingRepresentationContext;
            RaisedEffectFlow.endCallable(context, enclosingEffects);
        }
    }

    private static boolean isNewtypeNamespace(final ResolutionContext context) {
        final var namespace = context.currentNamespaceName;
        if (namespace == null) return false;
        return context.newtypes.keySet().stream()
                .anyMatch(name -> name.equals(namespace) || name.endsWith("." + namespace));
    }

    static void resolveExtensionMethod(final ResolutionContext context, final Stmt.ExtensionMethod extension) {
        final var enclosingLoopDepth = context.frame.loopDepth;
        final var enclosingFlow = context.frame.flowState;
        final var enclosingUnsafeDepth = context.frame.unsafeDepth;
        final var enclosingScopedReceiverOrigin = context.frame.scopedReceiverOrigin;
        final var enclosingScopedReturnAllowed = context.frame.scopedReturnAllowed;
        final var enclosingExtensionScopedResult = context.frame.extensionScopedResult;
        final var enclosingCombinationBodyAllowed = context.frame.combinationBodyAllowed;
        final var enclosingOnceReturnAllowed = context.frame.onceReturnAllowed;
        final var enclosingReturnRefinementDeclaration = context.frame.returnRefinementDeclaration;
        final var enclosingReturnRefinement = context.frame.returnRefinement;
        final var enclosingReturnTailExpression = context.frame.returnTailExpression;
        final var enclosingEffects = RaisedEffectFlow.beginCallable(context);
        final var exported = extension.isPublic();
        context.frame.scopedReceiverOrigin = null;
        context.frame.scopedReturnAllowed = false;
        context.frame.extensionScopedResult = false;
        context.frame.combinationBodyAllowed = false;
        context.frame.onceReturnAllowed = extension.typeDescriptor().onceResult();
        final var enclosingRepresentationContext = context.representationContext;
        final var typeParameters = extension.typeDescriptor().typeParameters();
        context.enterInferableReifiedScope(exported, typeParameters);
        context.representationContext = NewtypeRepresentations.isNewtype(
                extension.receiverType() instanceof NominalDescriptor nominal
                        ? nominal.name()
                        : extension.receiverType() instanceof GenericDescriptor generic
                                ? generic.baseType().name()
                                : "");
        context.frame.loopDepth = 0;
        context.frame.flowState = new FlowState();
        context.frame.unsafeDepth = 0;
        context.frame.returnRefinementDeclaration = null;
        context.frame.returnRefinement = null;
        context.frame.returnTailExpression = null;
        beginScope(context);
        context.frame.expectedReturnTypes.push(
                context.representationContext
                        ? NewtypeRepresentations.resolve(
                                extension.typeDescriptor().returnType())
                        : extension.typeDescriptor().returnType());
        try {
            resolveParametersAndDefaults(
                    context,
                    extension,
                    extension.parameters(),
                    extension.typeDescriptor(),
                    extension.defaultValues(),
                    extension.minimumArity());
            // An extension has no `Self`: its receiver is parameter zero, and a scoped receiver
            // makes `this` the origin a receiver-tied result must derive from.
            if (extension.typeDescriptor().isScopedParameter(0)
                    || ContainerQualifiers.isScoped(
                            extension.typeDescriptor().parameters().getFirst())) {
                context.frame.scopedReceiverOrigin = context.scopedFlow.bindReceiver(
                        extension.parameters().getFirst(), extension.name().lexeme());
                context.frame.scopedReturnAllowed = extension.typeDescriptor().scopedResult();
                context.frame.extensionScopedResult = extension.typeDescriptor().scopedResult();
            }
            if (extension.typeDescriptor().isOnceParameter(0)
                    || extension.typeDescriptor().borrowReceiver()
                    || ContainerQualifiers.isOnce(
                            extension.typeDescriptor().parameters().getFirst())) {
                context.affinityFlow.bindReceiver(extension.parameters().getFirst());
            }
            ParameterRefinementResolver.injectEntryFacts(context, extension);
            resolveStmts(context, extension.body());
            final var resolvedReturn = ensureReturns(
                    context, extension.name(), extension.typeDescriptor().returnType(), extension.body());
            ensureReturnsOnAllPaths(context, extension.name(), resolvedReturn);
            RaisedEffectFlow.verifyCallable(context, extension.typeDescriptor().raisedEffects(), extension.name());
        } finally {
            context.frame.expectedReturnTypes.pop();
            endScope(context);
            context.frame.loopDepth = enclosingLoopDepth;
            context.frame.flowState = enclosingFlow;
            context.frame.unsafeDepth = enclosingUnsafeDepth;
            context.frame.scopedReceiverOrigin = enclosingScopedReceiverOrigin;
            context.frame.scopedReturnAllowed = enclosingScopedReturnAllowed;
            context.frame.extensionScopedResult = enclosingExtensionScopedResult;
            context.frame.combinationBodyAllowed = enclosingCombinationBodyAllowed;
            context.frame.onceReturnAllowed = enclosingOnceReturnAllowed;
            context.frame.returnRefinementDeclaration = enclosingReturnRefinementDeclaration;
            context.frame.returnRefinement = enclosingReturnRefinement;
            context.frame.returnTailExpression = enclosingReturnTailExpression;
            context.exitInferableReifiedScope(exported, typeParameters);
            context.representationContext = enclosingRepresentationContext;
            RaisedEffectFlow.endCallable(context, enclosingEffects);
        }
    }

    static void resolveExternalDefaults(final ResolutionContext context, final Stmt.ExternalFunction function) {
        if (function.defaultValues().isEmpty()) return;
        beginScope(context);
        try {
            resolveParametersAndDefaults(
                    context,
                    function,
                    function.parameters(),
                    function.typeDescriptor(),
                    function.defaultValues(),
                    function.minimumArity());
        } finally {
            endScope(context);
        }
    }

    private static void resolveParametersAndDefaults(
            final ResolutionContext context,
            final Stmt declaration,
            final List<Token> parameterNames,
            final FunctionDescriptor descriptor,
            final List<Expr> defaultValues,
            final int minimumArity) {
        for (int i = 0; i < parameterNames.size(); i++) {
            final var parameterType = context.representationContext
                    ? NewtypeRepresentations.resolve(descriptor.parameters().get(i))
                    : descriptor.parameters().get(i);
            if (i >= minimumArity && i - minimumArity < defaultValues.size()) {
                final var defaultValue = defaultValues.get(i - minimumArity);
                final var resolvedDefault = MemberInteropResolver.resolveArgument(context, defaultValue, parameterType);
                ensureAssignable(context, parameterType, resolvedDefault, parameterNames.get(i));
            }
            declare(context, SYNTHETIC_VAR, parameterNames.get(i), parameterType, BindingMutability.IMMUTABLE);
            define(context, parameterNames.get(i));
            if (descriptor.isScopedParameter(i) || ContainerQualifiers.isScoped(parameterType)) {
                context.scopedFlow.bindParameter(
                        parameterNames.get(i), parameterNames.get(i).lexeme());
            }
            if (descriptor.isBorrowParameter(i)) {
                context.affinityFlow.bindBorrowedParameter(parameterNames.get(i));
            } else if (descriptor.isOnceParameter(i) || ContainerQualifiers.isOnce(parameterType)) {
                context.affinityFlow.bindParameter(
                        parameterNames.get(i), parameterNames.get(i).lexeme());
            }
        }
    }
}
