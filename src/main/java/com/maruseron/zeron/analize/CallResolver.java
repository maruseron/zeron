package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.diagnostic.DiagnosticEdit;
import com.maruseron.zeron.diagnostic.DiagnosticHelp;
import com.maruseron.zeron.diagnostic.DiagnosticSuggestion;
import com.maruseron.zeron.domain.ArrayDescriptor;
import com.maruseron.zeron.domain.BindingMutability;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.GenericDescriptor;
import com.maruseron.zeron.domain.InferDescriptor;
import com.maruseron.zeron.domain.IntrinsicFunctions;
import com.maruseron.zeron.domain.NewtypeRepresentations;
import com.maruseron.zeron.domain.NullableDescriptor;
import com.maruseron.zeron.domain.ReferenceDescriptor;
import com.maruseron.zeron.domain.ResolutionError;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeFormatter;
import com.maruseron.zeron.domain.TypeParameterDescriptor;
import com.maruseron.zeron.domain.TypeSubstitution;
import com.maruseron.zeron.domain.WitnessReference;
import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.scan.TokenType;

import java.util.LinkedHashMap;
import java.util.List;

final class CallResolver {
    private final ResolutionContext context;

    CallResolver(final ResolutionContext context) {
        this.context = context;
    }

    TypeDescriptor resolve(final Expr.Call call) {
        return resolve(call, null, null);
    }

    TypeDescriptor resolve(final Expr.Call call, final TypeDescriptor expectedType) {
        return resolve(call, null, expectedType);
    }

    TypeDescriptor resolve(final Expr.Invoke invoke) {
        final var spread = SpreadSupport.unwrap(context, invoke.arguments, invoke.paren);
        if (spread.present()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                    spread.token(),
                    "An indirect function-value call does not accept a spread argument."));
        }
        // A function-shaped newtype is invoked through its carrier, so `doubler(21)` needs no
        // `.value` accessor.
        final var calleeType =
                NewtypeRepresentations.resolve(ExpressionFlowResolver.resolveExpression(context, invoke.callee));
        var unwrapped = calleeType;
        while (unwrapped instanceof ReferenceDescriptor reference) unwrapped = reference.baseType();
        if (unwrapped instanceof NullableDescriptor nullable) {
            if (!invoke.safe) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.NULLABLE_VALUE_REQUIRES_HANDLING,
                        invoke.paren,
                        "A nullable function value requires '?.' or a null check before invocation."));
            }
            unwrapped = nullable.baseType();
            while (unwrapped instanceof ReferenceDescriptor reference) unwrapped = reference.baseType();
        }
        if (!(unwrapped instanceof FunctionDescriptor function)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_MEMBER_ACCESS, invoke.paren, "Only a function value can be invoked."));
            return TypeDescriptor.ofInfer();
        }
        if (function.isReceiverFunction()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_MEMBER_ACCESS,
                    invoke.paren,
                    "A receiver function value requires receiver-call syntax."));
        }
        if (function.isGeneric()) {
            final var synthetic =
                    new Expr.Call(invoke.paren, invoke.paren, invoke.arguments, List.of(), TypeDescriptor.ofInfer());
            final var result = resolveGenericCall(synthetic, function);
            invoke.setGenericFunctionType(synthetic.genericFunctionType());
            invoke.setSpecializedFunctionType(synthetic.specializedFunctionType());
            invoke.setEvidenceArguments(synthetic.evidenceArguments());
            invoke.setReifiedArguments(synthetic.reifiedArguments());
            invoke.setResolvedDescriptor(function);
            invoke.setType(invoke.safe ? result.toNullable() : result);
            final var callSiteFunction =
                    synthetic.specializedFunctionType() == null ? function : synthetic.specializedFunctionType();
            context.recordCallSiteFunctionType(invoke.calleeEnd, callSiteFunction);
            recordFunctionResult(context, invoke.paren, invoke.getType());
            return invoke.getType();
        }
        if (invoke.arguments.size() != function.arity()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                    invoke.paren,
                    "Expected " + function.arity() + " arguments, found " + invoke.arguments.size() + "."));
        }
        for (int index = 0; index < invoke.arguments.size(); index++) {
            final var expected = function.parameters().get(index);
            context.scopedFlow.checkArgument(
                    invoke.arguments.get(index), function.isScopedParameter(index), invoke.paren);
            context.affinityFlow.checkArgument(
                    invoke.arguments.get(index), function.parameterMode(index), invoke.paren);
            Resolver.ensureAssignable(
                    context,
                    expected,
                    MemberInteropResolver.resolveArgument(context, invoke.arguments.get(index), expected),
                    invoke.paren);
        }
        final var result = invoke.safe ? function.returnType().toNullable() : function.returnType();
        invoke.setResolvedDescriptor(function);
        invoke.setType(result);
        context.recordCallSiteFunctionType(invoke.calleeEnd, function);
        recordFunctionResult(context, invoke.paren, result);
        return result;
    }

    TypeDescriptor resolveNamespaceCall(final Expr.MemberCall memberCall, final String functionName) {
        final var call = new Expr.Call(
                memberCall.name,
                memberCall.paren,
                memberCall.arguments,
                memberCall.explicitTypeArguments,
                TypeDescriptor.ofInfer());
        if (memberCall.spreadArgumentIndex() >= 0) {
            call.setSpreadArgument(memberCall.spreadArgumentIndex(), memberCall.spreadToken());
        }
        resolve(call, functionName, null);
        memberCall.setNamespaceCall(call);
        memberCall.setType(call.getType());
        CheckedConstruction.warnIfAlwaysNone(context, memberCall, functionName);
        return call.getType();
    }

    /// ZEP-0005 spells closed construction as `Failure<Int>(payload)`. The parser represents that
    /// as a plain call with explicit type arguments; route it through the ordinary canonical
    /// constructor path so it shares arity, inference, evidence, and descriptor emission.
    private TypeDescriptor resolveGenericEffectConstructorShorthand(final Expr.Call call) {
        final var ownerName = MemberInteropResolver.resolveClassName(context, call.callee.lexeme(), call.callee);
        final var declaration = ownerName == null ? null : context.classes.get(ownerName);
        if (declaration == null
                || !declaration.isEffect()
                || declaration.typeParameters().isEmpty()) {
            return null;
        }
        final var receiver = new Expr.Variable(call.callee, TypeDescriptor.ofInfer());
        final var constructor = new Expr.MemberCall(
                receiver,
                new Token(TokenType.IDENTIFIER, "new", null, call.callee.span()),
                call.paren,
                call.arguments,
                List.of(),
                TypeDescriptor.ofInfer());
        constructor.setSpreadArgument(call.spreadArgumentIndex(), call.spreadToken());
        constructor.setExplicitOwnerTypeArguments(call.explicitTypeArguments);
        final var result = MemberInteropResolver.resolveMemberCall(context, constructor);
        call.setImplicitMemberCall(constructor);
        call.setType(result);
        return result;
    }

    private TypeDescriptor resolve(
            final Expr.Call call, final String forcedFunctionName, final TypeDescriptor expectedType) {
        final var spread = SpreadSupport.unwrap(context, call.arguments, call.callee);
        if (spread.present()) call.setSpreadArgument(spread.index(), spread.token());
        if (forcedFunctionName == null && !call.explicitTypeArguments.isEmpty()) {
            final var constructor = resolveGenericEffectConstructorShorthand(call);
            if (constructor != null) return constructor;
        }
        FunctionDescriptor descriptor;
        final var callableSymbol = forcedFunctionName == null
                ? context.symbols.containsSymbol(call.callee)
                        ? call.callee
                        : MemberInteropResolver.resolveTopLevelValueSymbol(context, call.callee)
                : null;
        if (forcedFunctionName != null) {
            final var functionToken = context.functionSymbolTokens.get(forcedFunctionName);
            if (functionToken == null) throw new IllegalStateException("Resolved namespace function disappeared.");
            call.setResolvedFunctionName(forcedFunctionName);
            final var declaration = context.functions.get(forcedFunctionName);
            if (declaration == null || declaration instanceof Stmt.ExtensionMethod) {
                throw new IllegalStateException("Resolved namespace function disappeared.");
            }
            call.setResolvedFunctionDeclaration(declaration);
            context.recordReference(call.callee, declaration.name(), declaration.typeDescriptor());
            descriptor = declaration.typeDescriptor();
        } else if (callableSymbol != null && context.symbols.containsSymbol(callableSymbol)) {
            call.setResolvedSymbolToken(callableSymbol);
            call.setResolvedGlobalCallee(
                    context.symbols.getSymbol(callableSymbol).lvt() == com.maruseron.zeron.domain.SymbolTable.GLOBAL);
            final var declaredCalleeType =
                    context.symbols.getSymbol(callableSymbol).type();
            final var symbol = NewtypeRepresentations.resolve(declaredCalleeType);
            call.setResolvedCalleeType(symbol);
            context.recordReference(
                    call.callee, context.symbols.getSymbol(callableSymbol).name(), declaredCalleeType);
            if (symbol instanceof FunctionDescriptor function) {
                descriptor = function;
            } else if (symbol instanceof ReferenceDescriptor reference
                    && reference.baseType() instanceof FunctionDescriptor function) {
                descriptor = function;
            } else {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_MEMBER_ACCESS, call.callee, "Callee is not a function."));
                return TypeDescriptor.ofInfer();
            }
        } else {
            final var functionName =
                    MemberInteropResolver.resolveFunctionName(context, call.callee.lexeme(), call.callee);
            final var functionToken = functionName == null ? null : context.functionSymbolTokens.get(functionName);
            if (functionToken == null) {
                if (!hasImplicitMemberWithName(call.callee.lexeme())) {
                    final var sumCase = resolveUnqualifiedSumCase(call, expectedType);
                    if (sumCase != null) return sumCase;
                }
                if (context.frame.currentMethodOwner == null && context.frame.receiverScopes.isEmpty()) {
                    context.diagnostics.abort(ResolutionError.withHelp(
                            DiagnosticCatalog.NAME_NOT_FOUND,
                            call.callee,
                            "Unknown function '" + call.callee.lexeme() + "' in the current scope.",
                            new DiagnosticHelp(
                                    "Declare this function or import it from the package that provides it.")));
                }
                final var receiver = new Expr.Variable(
                        new Token(TokenType.THIS, "this", null, call.callee.span()), TypeDescriptor.ofInfer());
                final var implicitCall = new Expr.MemberCall(
                        receiver,
                        call.callee,
                        call.paren,
                        call.arguments,
                        call.explicitTypeArguments,
                        TypeDescriptor.ofInfer());
                implicitCall.setSpreadArgument(call.spreadArgumentIndex(), call.spreadToken());
                call.setImplicitMemberCall(implicitCall);
                final var resultType = MemberInteropResolver.resolveMemberCall(context, implicitCall);
                recordCallSiteFunctionType(
                        call.callee, implicitCall.resolvedDescriptor(), implicitCall.resolvedExtensionMethod() != null);
                call.setType(resultType);
                return resultType;
            }
            call.setResolvedFunctionName(functionName);
            final var declaration = context.functions.get(functionName);
            if (declaration == null || declaration instanceof Stmt.ExtensionMethod) {
                throw new IllegalStateException("Resolved function disappeared.");
            }
            call.setResolvedFunctionDeclaration(declaration);
            context.recordReference(call.callee, declaration.name(), declaration.typeDescriptor());
            descriptor = declaration.typeDescriptor();
        }
        context.scopedFlow.checkArguments(call.callee, call.arguments, descriptor);
        context.affinityFlow.checkArguments(call.callee, call.arguments, descriptor);
        context.scopedFlow.recordRelativeResult(call, descriptor);
        if (descriptor.isGeneric()) {
            final var resultType = resolveGenericCall(call, descriptor);
            // ZEP-0237: record after generic resolution, when the argument types and origins exist.
            context.scopedFlow.recordRelativeResult(call, descriptor);
            ParameterRefinementResolver.checkCall(
                    context, call.resolvedFunctionDeclaration(), call.arguments, call.callee, call);
            attachIntrinsicOperation(call);
            return resultType;
        }
        if (descriptor.isReceiverFunction()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_MEMBER_ACCESS,
                    call.callee,
                    "A receiver function must be invoked with receiver-call syntax."));
        }

        if (!call.explicitTypeArguments.isEmpty()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                    call.callee,
                    "This function does not declare type parameters."));
        }
        final var parameters = descriptor.parameters();
        final var declaration = declaration(call);
        final var variadic = declaration != null && declaration.variadic();
        final var fixedArity = Stmt.fixedArity(declaration == null ? List.of() : declaration.parameters(), variadic);
        if (variadic) {
            final var arrayType = parameters.getLast();
            call.setVariadic(((ArrayDescriptor) arrayType).elementType(), fixedArity);
        }
        SpreadSupport.requireVariadic(context, spread(call), variadic, fixedArity, call.callee);
        final var debugDescriptor = descriptor;
        context.diagnostics.debug(() -> "resolving call              " + call.callee.lexeme() + parameters + " -> "
                + debugDescriptor.returnType());
        final var minimumArity = minimumArity(call, descriptor);
        if (call.arguments.size() < minimumArity || !variadic && call.arguments.size() > descriptor.arity()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                    call.callee,
                    variadic
                            ? "Expected at least " + minimumArity + " arguments, found " + call.arguments.size()
                            : "Expected between " + minimumArity + " and " + descriptor.arity() + " arguments, found "
                                    + call.arguments.size()));
        }

        if (descriptor.returnType() instanceof InferDescriptor) {
            descriptor = resolveCallWithTypes(call.callee, call.arguments);
        } else {
            for (var i = 0; i < call.arguments.size(); i++) {
                final var argument = call.arguments.get(i);
                final var expected = parameterType(parameters, i, fixedArity, variadic);
                if (i == call.spreadArgumentIndex()) {
                    final var actual = ExpressionFlowResolver.resolveExpression(context, argument);
                    if (!SpreadSupport.accepts(context, expected, actual, call.spreadToken())) {
                        spreadMismatch(call, expected);
                    }
                    continue;
                }
                final var resolved = MemberInteropResolver.resolveArgument(context, argument, expected);
                Resolver.ensureAssignable(context, expected, resolved, call.callee);
            }
            // Re-check after argument resolution so a freshly resolved call-scoped lambda is seen.
            context.affinityFlow.checkArguments(call.callee, call.arguments, descriptor);
        }
        ParameterRefinementResolver.checkCall(
                context, call.resolvedFunctionDeclaration(), call.arguments, call.callee, call);

        call.setGenericFunctionType(descriptor);
        call.setType(descriptor.returnType());
        recordCallSiteFunctionType(call.callee, descriptor, false);
        attachIntrinsicOperation(call);
        return descriptor.returnType();
    }

    private boolean hasImplicitMemberWithName(final String name) {
        final var owner = context.frame.currentMethodOwner;
        if (owner == null) return false;
        final var declaration = context.classes.get(owner);
        if (declaration == null) return false;
        return declaration.fields().stream()
                        .anyMatch(field -> field.name().lexeme().equals(name))
                || declaration.properties().stream()
                        .anyMatch(property -> property.name().lexeme().equals(name))
                || declaration.methods().stream()
                        .anyMatch(method -> method.name().lexeme().equals(name))
                || declaration.namedConstructors().stream()
                        .anyMatch(constructor -> constructor.name().lexeme().equals(name));
    }

    /// Resolves an unqualified case constructor when no function or value owns the name.
    /// Unqualified construction is only permitted inside the arms of a match over a concrete sum,
    /// where that sum fixes the case namespace; anywhere else the case name must be qualified.
    private TypeDescriptor resolveUnqualifiedSumCase(final Expr.Call call, final TypeDescriptor expectedType) {
        final var permitted = context.unqualifiedSumCaseScopes().stream()
                .filter(sum -> sum.cases().stream()
                        .anyMatch(sumCase -> sumCase.name().lexeme().equals(call.callee.lexeme())))
                .findFirst()
                .orElse(null);
        Stmt.SumDecl selected = permitted;
        if (selected == null) {
            final var visible = context.sums.values().stream()
                    .filter(sum -> sum.cases().stream()
                            .anyMatch(sumCase -> sumCase.name().lexeme().equals(call.callee.lexeme())))
                    .toList();
            if (visible.isEmpty()) return null;
            final var suggestions = visible.stream()
                    .map(sum -> DiagnosticSuggestion.candidate(
                            "Qualify with '" + sum.name().lexeme() + "'",
                            "The case '" + call.callee.lexeme() + "' is declared by this visible sum.",
                            new DiagnosticEdit(call.callee.span(), sum.name().lexeme() + "." + call.callee.lexeme())))
                    .toList();
            context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.NAME_NOT_FOUND,
                            call.callee,
                            "Unqualified sum case '" + call.callee.lexeme()
                                    + "' is only permitted inside a match on that sum.")
                    .withSuggestions(suggestions));
            return TypeDescriptor.ofInfer();
        }
        final var sumCase = selected.cases().stream()
                .filter(candidate -> candidate.name().lexeme().equals(call.callee.lexeme()))
                .findFirst()
                .orElse(null);
        if (sumCase == null) {
            return null;
        }
        final var receiver = new Expr.Variable(
                new Token(TokenType.IDENTIFIER, selected.name().lexeme(), null, call.callee.span()),
                TypeDescriptor.ofInfer());
        final var memberCall = new Expr.MemberCall(
                receiver,
                call.callee,
                call.paren,
                call.arguments,
                call.explicitTypeArguments,
                TypeDescriptor.ofInfer());
        memberCall.setSpreadArgument(call.spreadArgumentIndex(), call.spreadToken());
        call.setImplicitMemberCall(memberCall);
        final var result = MemberInteropResolver.resolveMemberCall(context, memberCall, expectedType);
        call.setType(result);
        return result;
    }

    private void attachIntrinsicOperation(final Expr.Call call) {
        final var intrinsic = IntrinsicFunctions.intrinsicFor(call.resolvedFunctionName());
        if (intrinsic == null) return;
        final var actualParameterTypes =
                call.arguments.stream().map(Expr::getType).toList();
        switch (intrinsic) {
            case ARRAY_ALLOC -> {
                final var arrayElement = IntrinsicResolver.arrayElementType(context, call.getType(), call.callee);
                call.setIntrinsicOperation(IntrinsicResolver.resolveIntrinsic(
                        context, intrinsic, List.of(arrayElement), actualParameterTypes, call.callee));
            }
            case BYTE_ARRAY_ALLOC, INT_TO_BYTE, BYTE_TO_INT ->
                call.setIntrinsicOperation(IntrinsicResolver.resolveIntrinsic(
                        context, intrinsic, List.of(), actualParameterTypes, call.callee));
            case ARRAY_CLEAR_SLOT -> {
                final var arrayElement = IntrinsicResolver.arrayElementType(
                        context, call.arguments.getFirst().getType(), call.callee);
                call.setIntrinsicOperation(IntrinsicResolver.resolveIntrinsic(
                        context, intrinsic, List.of(arrayElement), actualParameterTypes, call.callee));
            }
            case OPTION_UNWRAP_SOME -> {
                var optionType = call.arguments.getFirst().getType();
                if (optionType instanceof ReferenceDescriptor reference) optionType = reference.baseType();
                final var optionValue =
                        ((GenericDescriptor) optionType).typeParameters().getFirst();
                call.setIntrinsicOperation(IntrinsicResolver.resolveIntrinsic(
                        context, intrinsic, List.of(optionValue), actualParameterTypes, call.callee));
            }
            default -> throw new IllegalStateException("Unexpected call-site intrinsic " + intrinsic.stableName());
        }
    }

    private TypeDescriptor resolveGenericCall(final Expr.Call call, final FunctionDescriptor genericType) {
        final var selected = TypeClassEvidence.selectionNames(context, call.witnessSelection());
        if (selected.isEmpty()) return resolveGenericCallInSelection(call, genericType);
        context.selectedWitnessBundles.push(selected);
        try {
            return resolveGenericCallInSelection(call, genericType);
        } finally {
            context.selectedWitnessBundles.pop();
        }
    }

    private TypeDescriptor resolveGenericCallInSelection(final Expr.Call call, final FunctionDescriptor genericType) {
        call.setGenericFunctionType(genericType);
        final var typeParameters = genericType.typeParameters();
        final var explicitTypeParameters = genericType.explicitTypeParameters();
        final var hasExplicitTypeArguments = !call.explicitTypeArguments.isEmpty();
        if (hasExplicitTypeArguments && call.explicitTypeArguments.size() != explicitTypeParameters.size()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                    call.callee,
                    "Expected " + explicitTypeParameters.size() + " type arguments, found "
                            + call.explicitTypeArguments.size() + "."));
        }
        final var minimumArity = minimumArity(call, genericType);
        final var declaration = declaration(call);
        final var variadic = declaration != null && declaration.variadic();
        final var fixedArity = variadic ? Stmt.fixedArity(declaration.parameters(), true) : genericType.arity();
        if (variadic) {
            call.setVariadic(((ArrayDescriptor) genericType.parameters().getLast()).elementType(), fixedArity);
        }
        SpreadSupport.requireVariadic(context, spread(call), variadic, fixedArity, call.callee);
        if (call.arguments.size() < minimumArity || !variadic && call.arguments.size() > genericType.arity()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                    call.callee,
                    variadic
                            ? "Expected at least " + minimumArity + " arguments, found " + call.arguments.size()
                            : "Expected between " + minimumArity + " and " + genericType.arity() + " arguments, found "
                                    + call.arguments.size()));
        }

        final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        final var rowInference = new RowInference(context.typeCompatibility.effectSubtyping(), context.diagnostics);
        final var localLambdaBinding = localLambdaBinding(call);
        for (int i = 0; i < call.explicitTypeArguments.size(); i++) {
            final var explicitType = call.explicitTypeArguments.get(i);
            TypeResolver.validateType(context, explicitType, call.callee);
            substitutions.put(explicitTypeParameters.get(i), explicitType);
        }
        final var witnessIndexes = new LinkedHashMap<TypeParameterDescriptor, List<WitnessReference>>();
        if (!call.explicitTypeArguments.isEmpty()) {
            final var resolvedWitnesses = WitnessSupport.resolveApplication(
                    context,
                    genericType.name(),
                    explicitTypeParameters,
                    call.explicitTypeArguments,
                    call.explicitTypeArgumentWitnesses(),
                    substitutions,
                    call.callee);
            for (int i = 0; i < explicitTypeParameters.size(); i++) {
                if (!resolvedWitnesses.get(i).isEmpty()) {
                    witnessIndexes.put(explicitTypeParameters.get(i), resolvedWitnesses.get(i));
                }
            }
        }

        final var resolvedArguments = new TypeDescriptor[call.arguments.size()];
        for (int i = 0; i < call.arguments.size(); i++) {
            final var argument = call.arguments.get(i);
            final var expectedParameter = parameterType(genericType.parameters(), i, fixedArity, variadic);
            if (i == call.spreadArgumentIndex()) {
                resolvedArguments[i] = ExpressionFlowResolver.resolveExpression(context, argument);
                if (!hasExplicitTypeArguments) {
                    final var spreadElement =
                            SpreadSupport.elementType(context, resolvedArguments[i], call.spreadToken());
                    if (spreadElement != null) {
                        TypeUnifier.unifyForInference(
                                context.diagnostics,
                                expectedParameter,
                                context.typeCompatibility.inferenceView(expectedParameter, spreadElement),
                                substitutions,
                                call.callee,
                                rowInference,
                                context.typeCompatibility);
                    }
                }
                continue;
            }
            if (argument instanceof Expr.Lambda
                    || isFunctionReferenceCandidate(argument)
                    || MemberInteropResolver.defersUntilExpectedType(context, argument, expectedParameter)) continue;
            resolvedArguments[i] = MemberInteropResolver.resolvesArrayLiteralAgainstExpectedType(
                            argument, expectedParameter, typeParameters, substitutions)
                    ? MemberInteropResolver.resolveArgument(
                            context,
                            argument,
                            TypeSubstitution.substitute(expectedParameter, substitutions, witnessIndexes))
                    : ExpressionFlowResolver.resolveExpression(context, argument);
            WitnessSupport.bindArgumentWitnesses(expectedParameter, resolvedArguments[i], witnessIndexes);
            if (!hasExplicitTypeArguments) {
                TypeUnifier.unifyForInference(
                        context.diagnostics,
                        expectedParameter,
                        context.typeCompatibility.inferenceView(expectedParameter, resolvedArguments[i]),
                        substitutions,
                        call.callee,
                        rowInference,
                        context.typeCompatibility);
            }
        }

        for (int i = 0; i < call.arguments.size(); i++) {
            final var argument = call.arguments.get(i);
            if (i == call.spreadArgumentIndex()) continue;
            if (!(argument instanceof Expr.Lambda)
                    && !isFunctionReferenceCandidate(argument)
                    && !MemberInteropResolver.defersUntilExpectedType(
                            context, argument, parameterType(genericType.parameters(), i, fixedArity, variadic)))
                continue;
            final var formalParameter = parameterType(genericType.parameters(), i, fixedArity, variadic);
            final var expected = TypeSubstitution.substitute(formalParameter, substitutions, witnessIndexes);
            if (functionType(expected) == null && MemberInteropResolver.codeModelArgument(expected) == null) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                        call.callee,
                        "A function value argument requires a function parameter type."));
            }
            resolvedArguments[i] = MemberInteropResolver.resolveArgument(context, argument, expected);
            WitnessSupport.bindArgumentWitnesses(formalParameter, resolvedArguments[i], witnessIndexes);
            if (!hasExplicitTypeArguments) {
                if (argument instanceof Expr.PropertyReference) {
                    MemberInteropResolver.unifyPropertyReferenceArgument(
                            context,
                            parameterType(genericType.parameters(), i, fixedArity, variadic),
                            resolvedArguments[i],
                            substitutions,
                            call.callee,
                            context.typeCompatibility);
                } else {
                    // A lambda or function reference has no final shape until the expected
                    // parameter type is known. Bind-only inference contributes type arguments and
                    // effect-row bounds without comparing concrete positions; the assignability
                    // check below owns variance, so a broadly accepting callback such as
                    // `(Any?) -> Unit` is still accepted where `(Int) -> Unit` is expected.
                    TypeUnifier.unifyForInference(
                            context.diagnostics,
                            parameterType(genericType.parameters(), i, fixedArity, variadic),
                            context.typeCompatibility.inferenceView(
                                    parameterType(genericType.parameters(), i, fixedArity, variadic),
                                    resolvedArguments[i]),
                            substitutions,
                            call.callee,
                            rowInference,
                            context.typeCompatibility);
                }
            }
        }

        rowInference.solve(substitutions, call.callee);
        for (final var parameter : typeParameters) {
            if (!substitutions.containsKey(parameter)) {
                if (parameter.isEffectRowKind()) {
                    RowInference.defaultEmpty(parameter, substitutions);
                } else {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.GENERIC_INFERENCE_FAILURE,
                            call.callee,
                            "Cannot infer type parameter '" + parameter.name()
                                    + "'; provide an explicit type argument."));
                }
            }
            substitutions.put(
                    parameter,
                    TypeResolver.validateTypeArgument(context, parameter, substitutions.get(parameter), call.callee));
            if (!parameter.witnessBinders().isEmpty() && !witnessIndexes.containsKey(parameter)) {
                final var resolvedWitnesses = WitnessSupport.resolveApplication(
                        context,
                        genericType.name(),
                        List.of(parameter),
                        List.of(substitutions.get(parameter)),
                        List.of(),
                        substitutions,
                        call.callee);
                if (!resolvedWitnesses.getFirst().isEmpty()) {
                    witnessIndexes.put(parameter, resolvedWitnesses.getFirst());
                }
            }
            for (int boundIndex = 0; boundIndex < parameter.bounds().size(); boundIndex++) {
                if (WitnessSupport.isBinderBound(parameter, boundIndex)) continue;
                final var bound = parameter.bounds().get(boundIndex);
                final var canonical = parameter.isCanonicalBound(boundIndex);
                final var requiredBound = TypeSubstitution.substitute(bound, substitutions);
                final var actual = substitutions.get(parameter);
                if (localLambdaBinding != null) {
                    LambdaResolver.ensureLambdaSchemeBound(
                            context, requiredBound, actual, call.callee, localLambdaBinding, canonical);
                } else if (!TypeClassEvidence.requireEvidence(context, requiredBound, actual, call.callee, canonical)
                        && !canonical) {
                    Resolver.ensureAssignable(context, requiredBound, actual, call.callee);
                }
            }
        }

        call.setEvidenceArguments(
                TypeClassEvidence.selectArguments(context, typeParameters, substitutions, call.callee, witnessIndexes));
        ReifiedTypeArguments.select(
                context, call, typeParameters, substitutions, call.callee, call::setReifiedArguments);

        final var instantiatedParameters = genericType.parameters().stream()
                .map(parameter -> TypeSubstitution.substitute(parameter, substitutions, witnessIndexes))
                .toList();
        for (int i = 0; i < resolvedArguments.length; i++) {
            final var expected = parameterType(instantiatedParameters, i, fixedArity, variadic);
            validateWitnessDefaults(context, expected, call.callee);
            if (i == call.spreadArgumentIndex()) {
                if (!SpreadSupport.accepts(context, expected, resolvedArguments[i], call.spreadToken())) {
                    spreadMismatch(call, expected);
                }
                continue;
            }
            final var finalizedArray = MemberInteropResolver.finalizeResolvedArrayLiteralArgument(
                    context, call.arguments.get(i), expected);
            if (finalizedArray != null) resolvedArguments[i] = finalizedArray;
            Resolver.ensureAssignable(context, expected, resolvedArguments[i], call.callee);
        }
        final var instantiatedReturn =
                TypeSubstitution.substitute(genericType.returnType(), substitutions, witnessIndexes);
        validateWitnessDefaults(context, instantiatedReturn, call.callee);
        final var instantiatedEffects = genericType.raisedEffects().stream()
                .map(effect -> TypeSubstitution.substitute(effect, substitutions, witnessIndexes))
                .toList();
        final var specializedFunctionType = TypeDescriptor.functionWithEffectsOf(
                genericType.name(), instantiatedReturn, instantiatedParameters, List.of(), instantiatedEffects);
        call.setSpecializedFunctionType(specializedFunctionType);
        context.recordCallSiteFunctionType(call.callee, specializedFunctionType);
        call.setType(instantiatedReturn);
        return instantiatedReturn;
    }

    /// ZEP-0232: an HKT application has no place for `with`, so a substituted witness-indexed
    /// application uses the canonical index. Resolve it here so missing canonical evidence is
    /// rejected and the resulting application compares equal to a defaulted explicit application.
    private static void validateWitnessDefaults(
            final ResolutionContext context, final TypeDescriptor type, final Token where) {
        var base = type;
        while (base instanceof ReferenceDescriptor reference) base = reference.baseType();
        while (base instanceof NullableDescriptor nullable) base = nullable.baseType();
        if (!(base instanceof GenericDescriptor generic)) return;
        if (!generic.witnessArguments().isEmpty()) return;
        final var declaration = context.classes.get(generic.baseType().name());
        if (declaration == null
                || declaration.typeParameters().size()
                        != generic.typeParameters().size()) return;
        if (declaration.typeParameters().stream()
                .allMatch(parameter -> parameter.witnessBinders().isEmpty())) return;
        TypeResolver.validateType(context, type, where);
    }

    private Stmt.Var localLambdaBinding(final Expr.Call call) {
        if (call.resolvedFunctionName() != null
                || call.resolvedSymbolToken() == null
                || !context.symbols.containsSymbol(call.resolvedSymbolToken())) return null;
        final var declaration = context.symbols.declarationOf(context.symbols.getSymbol(call.resolvedSymbolToken()));
        return declaration instanceof Stmt.Var variable
                        && variable.mutability() == BindingMutability.IMMUTABLE
                        && variable.initializer() instanceof Expr.Lambda
                ? variable
                : null;
    }

    private static void recordFunctionResult(
            final ResolutionContext context, final Token token, final TypeDescriptor result) {
        var type = result;
        while (type instanceof ReferenceDescriptor reference) type = reference.baseType();
        if (type instanceof NullableDescriptor) return;
        if (type instanceof FunctionDescriptor function) {
            context.recordCallSiteFunctionType(token, function);
        }
    }

    private void recordCallSiteFunctionType(
            final Token callSite, final FunctionDescriptor descriptor, final boolean extensionCall) {
        if (descriptor == null) return;
        final var parameters = extensionCall && !descriptor.parameters().isEmpty()
                ? descriptor.parameters().subList(1, descriptor.parameters().size())
                : descriptor.parameters();
        context.recordCallSiteFunctionType(
                callSite,
                TypeDescriptor.functionWithEffectsOf(
                        descriptor.name(),
                        descriptor.returnType(),
                        parameters,
                        descriptor.typeParameters(),
                        descriptor.raisedEffects()));
    }

    private int minimumArity(final Expr.Call call, final FunctionDescriptor descriptor) {
        final var declaration = declaration(call);
        return declaration == null ? descriptor.arity() : declaration.minimumArity();
    }

    private Stmt.FunctionDeclaration declaration(final Expr.Call call) {
        return call.resolvedFunctionDeclaration();
    }

    private static TypeDescriptor parameterType(
            final List<TypeDescriptor> parameters,
            final int argumentIndex,
            final int fixedArity,
            final boolean variadic) {
        if (!variadic || argumentIndex < fixedArity) return parameters.get(argumentIndex);
        return ((ArrayDescriptor) parameters.getLast()).elementType();
    }

    private FunctionDescriptor resolveCallWithTypes(final Token callee, final List<Expr> arguments) {
        final var candidateType = TypeDescriptor.functionOf(
                "",
                TypeDescriptor.ofInfer(),
                arguments.stream()
                        .map(expression -> ExpressionFlowResolver.resolveExpression(context, expression))
                        .toArray(TypeDescriptor[]::new));
        final var declaration = (Stmt.Var) context.symbols.declarationOf(context.symbols.getSymbol(callee));
        final var lambda = (Expr.Lambda) declaration.initializer();
        final var candidate = new Expr.Lambda(
                lambda.arrow,
                lambda.params,
                lambda.parameterTypes(),
                lambda.body,
                candidateType,
                lambda.implicitParameter());
        final var resolvedType = LambdaResolver.resolveLambda(context, candidate, candidateType);
        lambda.setType(resolvedType);
        context.symbols.setResolvedType(declaration.name(), resolvedType);
        return resolvedType;
    }

    private boolean isFunctionReferenceCandidate(final Expr expression) {
        if (!(expression instanceof Expr.Variable variable)
                || !variable.explicitFunctionTypeArguments.isEmpty()
                || variable.resolvedFunctionName() != null) return false;
        if (context.symbols.containsSymbol(variable.name)) {
            final var bindingType = context.symbols.getSymbol(variable.name).type();
            if (bindingType instanceof FunctionDescriptor function) return function.isGeneric();
            return bindingType instanceof ReferenceDescriptor reference
                    && reference.baseType() instanceof FunctionDescriptor referencedFunction
                    && referencedFunction.isGeneric();
        }
        return MemberInteropResolver.resolveFunctionName(context, variable.name.lexeme(), variable.name) != null;
    }

    private FunctionDescriptor functionType(final TypeDescriptor type) {
        if (type instanceof ReferenceDescriptor reference) return functionType(reference.baseType());
        return type instanceof FunctionDescriptor function ? function : null;
    }

    private static SpreadSupport.Spread spread(final Expr.Call call) {
        return new SpreadSupport.Spread(call.spreadArgumentIndex(), call.spreadToken());
    }

    private void spreadMismatch(final Expr.Call call, final TypeDescriptor elementType) {
        context.diagnostics.abort(new ResolutionError(
                DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                call.spreadToken(),
                "A spread argument must be a non-null Array<"
                        + TypeFormatter.format(elementType) + "> or Iterable<"
                        + TypeFormatter.format(elementType) + ">."));
    }
}
