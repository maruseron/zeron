package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.diagnostic.DiagnosticHelp;
import com.maruseron.zeron.domain.BindingMutability;
import com.maruseron.zeron.domain.BuiltinTypes;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.InferDescriptor;
import com.maruseron.zeron.domain.NeverDescriptor;
import com.maruseron.zeron.domain.NullDescriptor;
import com.maruseron.zeron.domain.ReceiverContext;
import com.maruseron.zeron.domain.ReferenceDescriptor;
import com.maruseron.zeron.domain.ResolutionError;
import com.maruseron.zeron.domain.SymbolTable;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.scan.TokenType;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

final class StatementResolver {
    record ConditionFlows(FlowState whenTrue, FlowState whenFalse) {}

    private final ResolutionContext context;

    StatementResolver(final ResolutionContext context) {
        this.context = context;
    }

    void resolveStatements(final List<Stmt> statements) {
        for (final var statement : statements) resolve(statement);
    }

    void resolve(final Stmt stmt) {
        switch (stmt) {
            case Stmt.Namespace _ ->
                throw new IllegalStateException("Namespace members must be flattened before resolution.");
            case Stmt.AnnotationDeclaration _ -> {}
            case Stmt.AnnotatedDeclaration annotated -> resolve(annotated.declaration());
            case Stmt.ClassDecl declaration -> DeclarationResolver.resolveClass(context, declaration);
            case Stmt.ContractDecl declaration -> DeclarationResolver.resolveContract(context, declaration);
            case Stmt.SumDecl declaration -> DeclarationResolver.resolveSum(context, declaration);
            case Stmt.ProductDecl declaration -> DeclarationResolver.resolveProduct(context, declaration);
            case Stmt.NewtypeDecl declaration -> DeclarationResolver.resolveNewtype(context, declaration);
            case Stmt.EffectAliasDecl _ -> {}
            case Stmt.ExternalClass _ -> {}
            case Stmt.Witness _ -> {}
            case Stmt.Block(List<Stmt> statements) -> {
                context.symbols.beginScope();
                resolveStatements(statements);
                context.symbols.endScope();
            }
            case Stmt.Using using -> resolveUsing(using);
            case Stmt.WitnessBundle _ -> {}
            case Stmt.WitnessSelection selection -> resolveWitnessSelection(selection);
            case Stmt.Break(Token keyword) -> {
                if (context.frame.resolvingPattern) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.CONTROL_STATEMENT_OUTSIDE_CONTEXT,
                            keyword,
                            "Pattern bodies cannot break out of control flow."));
                }
                if (context.frame.loopDepth == 0) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.CONTROL_STATEMENT_OUTSIDE_CONTEXT,
                            keyword,
                            "Can only break inside of a loop."));
                }
                if (context.frame.flowState.isReachable()) {
                    context.frame.loopFlows.peek().breakStates.add(context.frame.flowState.copy());
                }
                context.frame.flowState.markUnreachable();
            }
            case Stmt.Continue(Token keyword) -> {
                if (context.frame.resolvingPattern) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.CONTROL_STATEMENT_OUTSIDE_CONTEXT,
                            keyword,
                            "Pattern bodies cannot continue control flow."));
                }
                if (context.frame.loopDepth == 0) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.CONTROL_STATEMENT_OUTSIDE_CONTEXT,
                            keyword,
                            "Can only continue inside of a loop."));
                }
                if (context.frame.flowState.isReachable()) {
                    context.frame.loopFlows.peek().continueStates.add(context.frame.flowState.copy());
                }
                context.frame.flowState.markUnreachable();
            }
            case Stmt.Expression(Expr expression) -> {
                final var resultType = ExpressionFlowResolver.resolveExpression(context, expression);
                if (resultType instanceof NeverDescriptor) {
                    context.frame.flowState.markUnreachable();
                }
            }
            case Stmt.Method _ -> {}
            case Stmt.Function fn -> {
                TypeResolver.validateFunctionTypes(context, fn.typeDescriptor(), fn.name());
                TypeResolver.validateTypeParameterBounds(context, fn.typeDescriptor(), fn.name());
                if (!context.functionNamesByDeclaration.containsKey(fn.name())) {
                    context.declarationRegistrar.registerFunction(context.packageName, fn);
                }
                final var previousClassName = context.frame.currentClassName;
                final var previousMethodOwner = context.frame.currentMethodOwner;
                final var implementationOwner = context.higherKindedImplementationOwners.get(fn);
                if (implementationOwner != null) {
                    context.frame.currentClassName = implementationOwner;
                    context.frame.currentMethodOwner = context.classes.get(implementationOwner);
                }
                try {
                    LambdaResolver.resolveFunction(context, fn);
                    IntrinsicDeclarationGuard.check(context, fn);
                } finally {
                    context.frame.currentClassName = previousClassName;
                    context.frame.currentMethodOwner = previousMethodOwner;
                }
            }
            case Stmt.ExtensionMethod extension -> {
                TypeResolver.validateFunctionTypes(context, extension.typeDescriptor(), extension.name());
                TypeResolver.validateTypeParameterBounds(context, extension.typeDescriptor(), extension.name());
                final var receiverName = Resolver.className(context, extension.receiverType());
                final var isNominalReceiver = context.classes.containsKey(receiverName)
                        || context.contracts.containsKey(receiverName)
                        || context.sums.containsKey(receiverName);
                if (!isNominalReceiver && !isSupportedBuiltinExtensionReceiver(extension.receiverType())) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_DECLARATION_OR_PROGRAM_STRUCTURE,
                            extension.name(),
                            "Extensions can target only nominal Zeron types and supported built-in types."));
                }
                if (isNominalReceiver) {
                    final var isPublic = context.classes.containsKey(receiverName)
                            ? context.classes.get(receiverName).isPublic()
                            : context.contracts.containsKey(receiverName)
                                    ? context.contracts.get(receiverName).isPublic()
                                    : context.sums.get(receiverName).isPublic();
                    Resolver.ensureTypeAccessible(context, receiverName, extension.name(), isPublic);
                }
                LambdaResolver.resolveExtensionMethod(context, extension);
            }
            case Stmt.ExternalFunction externalFunction -> {
                TypeResolver.validateFunctionTypes(context, externalFunction.typeDescriptor(), externalFunction.name());
                if (!context.functionNamesByDeclaration.containsKey(externalFunction.name())) {
                    context.declarationRegistrar.registerFunction(context.packageName, externalFunction);
                }
                LambdaResolver.resolveExternalDefaults(context, externalFunction);
            }
            case Stmt.For(Token iterationBind, Token _, Expr iterable, Stmt body) -> {
                context.symbols.beginScope();
                final var iterableType = resolve(iterable);
                final var scopedIteration =
                        context.scopedFlow.originOf(iterable) != null || ContainerQualifiers.isScoped(iterableType);
                final var elementType = Resolver.ensureIterable(context, iterableType, iterationBind, scopedIteration);
                final var protocol = context.iterationProtocols.get(iterationBind);
                if (context.frame.resolvingContractDefault != null && protocol != null) {
                    final var iterableContract = context.contracts.get(protocol.iterableName());
                    if (iterableContract != null) {
                        final var wanted = protocol.scoped() ? ReceiverContext.SCOPED : ReceiverContext.ORDINARY;
                        iterableContract.methods().stream()
                                .filter(method -> method.name().lexeme().equals("iterator")
                                        && method.typeDescriptor().receiverContext() == wanted)
                                .findFirst()
                                .ifPresent(method -> context.contractDefaultDependencies
                                        .computeIfAbsent(
                                                context.frame.resolvingContractDefault, _ -> new LinkedHashSet<>())
                                        .add(method));
                    }
                }
                // A scoped view gets a receiver-tied cursor and binds each payload at the iterable's
                // origin. An ordinary iterable keeps the sealing rejection.
                final var scopedRefinement = scopedIteration || protocol != null && protocol.scoped();
                if (!scopedRefinement) context.scopedFlow.rejectIteration(iterable, iterationBind);
                context.affinityFlow.rejectIteration(iterable, iterationBind);
                final var scopedIterationOrigin = scopedRefinement ? context.scopedFlow.originOf(iterable) : null;
                context.iterationElementTypes.put(iterationBind, elementType);
                context.recordDeclarationType(iterationBind, elementType);
                context.symbols.declareSymbol(
                        com.maruseron.zeron.ast.SyntheticNames.SYNTHETIC_VAR,
                        iterationBind,
                        elementType,
                        BindingMutability.IMMUTABLE);
                context.symbols.define(iterationBind);
                final var beforeLoop = context.frame.flowState.copy();
                final var loopBase = beforeLoop.copy();
                final var rangeLoop = RangeLoopFacts.prepare(context, iterable, iterationBind, loopBase, elementType);
                if (rangeLoop != null) {
                    context.loopRangeDetails.put(iterationBind, rangeLoop.detail);
                } else {
                    final var detail = RangeLoopFacts.unrecognizedRangeDetail(context, iterable);
                    if (detail != null) context.loopRangeDetails.put(iterationBind, detail);
                }
                var headerState = loopBase.copy();
                if (scopedIterationOrigin != null) {
                    headerState.putScopedOrigin(iterationBind, scopedIterationOrigin);
                }
                LoopFlow stableLoopFlow;
                var headerIterations = 0;
                while (true) {
                    final var loopFlow = new LoopFlow();
                    context.frame.loopFlows.push(loopFlow);
                    context.frame.loopDepth++;
                    try {
                        context.frame.flowState = headerState.copy();
                        context.affinityFlow.redeclare(iterationBind);
                        if (rangeLoop != null) rangeLoop.inject(context.frame.flowState);
                        resolve(body);
                    } finally {
                        context.frame.loopDepth--;
                        context.frame.loopFlows.pop();
                    }
                    final var backEdges = new ArrayList<>(loopFlow.continueStates);
                    if (context.frame.flowState.isReachable()) backEdges.add(context.frame.flowState.copy());
                    var nextHeader = loopBase.copy();
                    for (final var backEdge : backEdges) {
                        nextHeader = FlowState.join(nextHeader, backEdge);
                    }
                    if (scopedIterationOrigin != null) {
                        nextHeader.putScopedOrigin(iterationBind, scopedIterationOrigin);
                    }
                    if (nextHeader.sameAs(headerState)) {
                        stableLoopFlow = loopFlow;
                        break;
                    }
                    if (++headerIterations >= com.maruseron.zeron.verify.IntIntervalDomain.WIDENING_BACKEDGE_LIMIT) {
                        nextHeader.widenLoopBounds();
                        if (nextHeader.sameAs(headerState)) {
                            stableLoopFlow = loopFlow;
                            break;
                        }
                    }
                    headerState = nextHeader;
                }
                final var exits = beforeLoop.copy();
                exits.remove(iterationBind);
                exits.removeScopedOrigin(iterationBind);
                var exitState = exits;
                for (final var breakState : stableLoopFlow.breakStates) {
                    final var reachableBreak = breakState.copy();
                    reachableBreak.remove(iterationBind);
                    reachableBreak.removeScopedOrigin(iterationBind);
                    if (rangeLoop != null) rangeLoop.strip(reachableBreak);
                    exitState = FlowState.join(exitState, reachableBreak);
                }
                context.frame.flowState = exitState;
                context.symbols.endScope();
            }
            case Stmt.If(Token keyword, Expr condition, Stmt thenBranch, Stmt elseBranch) -> {
                final var incoming = context.frame.flowState.copy();
                final var conditionFlows =
                        ExpressionFlowResolver.resolveCondition(context, condition, incoming, keyword);
                context.frame.flowState = conditionFlows.whenTrue().copy();
                final var matchBindings =
                        ExpressionFlowResolver.beginSuccessfulSumCaseTestScope(context, condition, true);
                ExpressionFlowResolver.beginOpeningPatternScope(context, condition, true);
                final FlowState thenFlow;
                try {
                    resolve(thenBranch);
                } finally {
                    ExpressionFlowResolver.discardOpeningPatternRefinement(context, condition, context.frame.flowState);
                    ExpressionFlowResolver.endOpeningPatternScope(context, condition, true);
                    ExpressionFlowResolver.endSuccessfulSumCaseTestScope(context, matchBindings);
                }
                thenFlow = context.frame.flowState.copy();

                final FlowState elseFlow;
                if (elseBranch == null) {
                    elseFlow = conditionFlows.whenFalse();
                } else {
                    context.frame.flowState = conditionFlows.whenFalse().copy();
                    final var elseBindings =
                            ExpressionFlowResolver.beginSuccessfulSumCaseTestScope(context, condition, false);
                    try {
                        resolve(elseBranch);
                    } finally {
                        ExpressionFlowResolver.endSuccessfulSumCaseTestScope(context, elseBindings);
                    }
                    elseFlow = context.frame.flowState.copy();
                }
                context.frame.flowState = FlowState.join(thenFlow, elseFlow);
            }
            case Stmt.Return(Expr value, Token location) -> {
                if (context.frame.resolvingPattern) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.CONTROL_STATEMENT_OUTSIDE_CONTEXT,
                            location,
                            "Pattern bodies cannot return before assigning their outputs."));
                }
                final var expectedReturnType = context.frame.expectedReturnTypes.peek();
                final var previousReturnTail = context.frame.returnTailExpression;
                context.frame.returnTailExpression =
                        value == null ? null : ReturnRefinementResolver.ifExpression(value);
                final TypeDescriptor returnType;
                try {
                    returnType = value == null
                            ? TypeDescriptor.ofUnit()
                            : MemberInteropResolver.resolveArgument(context, value, expectedReturnType);
                } finally {
                    context.frame.returnTailExpression = previousReturnTail;
                }
                context.scopedFlow.checkReturn(value, location);
                context.affinityFlow.checkReturn(value, location);
                if (context.containsEscapingOpeningBinder(returnType)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_OPENING_PATTERN,
                            location,
                            "A type bound to an opening pattern escapes its branch through the return type."));
                }
                if (!context.frame.expectedReturnTypes.isEmpty()
                        && !(context.frame.resolvingConstructorBody
                                && ScopedFlow.isRelativeOwnerContainerBridge(
                                        context,
                                        context.frame.currentMethodOwner,
                                        context.frame.expectedReturnTypes.peek(),
                                        returnType))) {
                    Resolver.ensureAssignable(context, context.frame.expectedReturnTypes.peek(), returnType, location);
                }
                if (ReturnRefinementResolver.ifExpression(value) == null) {
                    ReturnRefinementResolver.checkReturn(context, value, location);
                }
                context.frame.flowState.markUnreachable();
            }
            case Stmt.Var var -> resolveVariable(var);
            case Stmt.While(Token keyword, Expr condition, Stmt body) -> resolveWhile(keyword, condition, body);
        }
    }

    private static boolean isSupportedBuiltinExtensionReceiver(final TypeDescriptor receiverType) {
        return BuiltinTypes.supportsExtensionReceiver(receiverType);
    }

    private void resolveVariable(final Stmt.Var var) {
        context.diagnostics.debug(() -> "resolving variable       " + var.name().lexeme() + " " + var.type());
        if (!(var.type() instanceof InferDescriptor)) {
            TypeResolver.resolveTypeNames(context, var.type(), var.name());
            TypeResolver.validateType(context, var.type(), var.name());
        }

        final var globalToken = context.topLevelTokensByDeclaration.get(var);
        final var symbolName = globalToken == null ? var.name() : globalToken;
        if (globalToken == null || !context.symbols.containsSymbol(symbolName)) {
            context.symbols.declareSymbol(var, symbolName, var.type(), var.mutability());
        }
        TypeDescriptor resolvedType = var.type();

        if (!(resolvedType instanceof InferDescriptor) && var.initializer() == null && !resolvedType.isNullable()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.NULLABLE_VALUE_REQUIRES_HANDLING,
                    var.name(),
                    "A variable with no initializer must be of a nullable type."));
        }

        if (var.initializer() != null) {
            if (var.initializer() instanceof Expr.Lambda lambda
                    && !lambda.typeParameters().isEmpty()
                    && var.mutability().isReassignable()) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                        var.name(),
                        "Polymorphic function values require an immutable binding."));
            }
            final var explicitGenericLambda = var.mutability() == BindingMutability.IMMUTABLE
                            && var.initializer() instanceof Expr.Lambda lambda
                            && !lambda.typeParameters().isEmpty()
                    ? LambdaResolver.resolveExplicitGenericLambda(context, lambda)
                    : null;
            final var constrainedLambda = explicitGenericLambda == null
                            && globalToken == null
                            && var.type() instanceof InferDescriptor
                            && var.mutability() == BindingMutability.IMMUTABLE
                            && var.initializer() instanceof Expr.Lambda lambda
                    ? LambdaResolver.resolveConstrainedLambda(context, lambda)
                    : null;
            resolvedType = var.type() instanceof InferDescriptor
                    ? explicitGenericLambda != null
                            ? explicitGenericLambda
                            : constrainedLambda == null ? resolve(var.initializer()) : constrainedLambda
                    : MemberInteropResolver.resolveArgument(context, var.initializer(), var.type());
            if (var.type() instanceof InferDescriptor
                    && var.mutability() == BindingMutability.IMMUTABLE
                    && var.initializer() instanceof Expr.Lambda lambda
                    && resolvedType instanceof FunctionDescriptor functionType) {
                final var generalized = LambdaResolver.generalizeLambda(context, lambda, functionType);
                if (generalized != null) resolvedType = generalized;
            }
            if (var.mutability().isReassignable()
                    && resolvedType instanceof FunctionDescriptor functionType
                    && functionType.isGeneric()) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                        var.name(),
                        "Polymorphic function values require an immutable binding."));
            }
            resolvedType = Resolver.ensureAssignable(context, var.type(), resolvedType, var.name());
            if (var.type() instanceof InferDescriptor && resolvedType instanceof NullDescriptor) {
                context.diagnostics.abort(ResolutionError.withHelp(
                        DiagnosticCatalog.TYPE_INFERENCE_FAILURE,
                        var.name(),
                        "Cannot infer a type from a null value.",
                        new DiagnosticHelp("Add an explicit nullable type annotation.")));
            }
            if (var.type() instanceof InferDescriptor) context.symbols.setResolvedType(symbolName, resolvedType);
        }

        if (resolvedType instanceof InferDescriptor) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.TYPE_INFERENCE_FAILURE, var.name(), "Cannot infer type from declaration."));
        }
        context.recordDeclarationType(var.name(), resolvedType);
        if (var.initializer() != null) {
            context.scopedFlow.initializeLocal(var.name(), var.initializer(), var.mutability(), globalToken != null);
            context.affinityFlow.initializeLocal(var.name(), var.initializer(), var.mutability(), globalToken != null);
        }
        if (!context.activeOpeningBinders().isEmpty()
                && context.symbols.containsSymbol(var.name())
                && context.symbols.getSymbol(var.name()).lvt() != SymbolTable.GLOBAL) {
            context.recordOpeningLocal(var.name());
        }

        if (!(var.type() instanceof InferDescriptor)) {
            context.diagnostics.debug(
                    () -> " resolved variable " + var.name().lexeme() + " " + var.type() + " from explicit type");
        } else {
            final var inferredType = resolvedType;
            context.diagnostics.debug(
                    () -> " resolved variable " + var.name().lexeme() + " " + inferredType + " from initializer");
        }
        context.symbols.define(symbolName);
        if (globalToken == null) ReturnRefinementResolver.attachCallResultFact(context, var);
        if (var.initializer() != null && RangeLoopFacts.isIntRange(resolvedType)) {
            RangeLoopFacts.recordMetadataFacts(
                    context, context.symbols.getSymbol(symbolName).name(), var.initializer());
        }
    }

    private void resolveWitnessSelection(final Stmt.WitnessSelection selection) {
        final var selected = TypeClassEvidence.selectionNames(context, selection.providers());
        context.selectedWitnessBundles.push(selected);
        context.symbols.beginScope();
        try {
            resolveStatements(
                    selection.body() instanceof Stmt.Block block ? block.statements() : List.of(selection.body()));
        } finally {
            context.symbols.endScope();
            context.selectedWitnessBundles.pop();
        }
    }

    private void resolveUsing(final Stmt.Using using) {
        context.symbols.beginScope();
        try {
            final var disposableType = new ReferenceDescriptor(TypeDescriptor.ofName("zeron.resource.Disposable"));
            for (final var resource : using.resources()) {
                final var declaration = resource.declaration();
                resolveVariable(declaration);
                final var resourceType =
                        context.symbols.getSymbol(declaration.name()).type();
                if (!(resourceType instanceof ReferenceDescriptor)
                        || !context.typeCompatibility.canAssign(disposableType, resourceType)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.TYPE_MISMATCH_OR_FAILED_INFERENCE,
                            declaration.name(),
                            "A using resource must have a mutable reference type conforming to "
                                    + "zeron.resource.Disposable."));
                    continue;
                }

                final var method = new Token(
                        TokenType.IDENTIFIER,
                        "dispose",
                        null,
                        declaration.name().span());
                final var receiver = new Expr.Variable(declaration.name(), resourceType);
                final var call =
                        new Expr.MemberCall(receiver, method, method, List.of(), List.of(), TypeDescriptor.ofInfer());
                final var resultType = resolve(call);
                context.typeCompatibility.ensureAssignable(
                        context.diagnostics, TypeDescriptor.ofUnit(), resultType, method);
                resource.setDisposerCall(call);
            }
            resolveStatements(using.body());
        } finally {
            context.symbols.endScope();
        }
    }

    private void resolveWhile(final Token keyword, final Expr condition, final Stmt body) {
        final var incoming = context.frame.flowState.copy();
        var headerState = incoming.copy();
        ConditionFlows conditionFlows;
        LoopFlow stableLoopFlow;
        var headerIterations = 0;
        while (true) {
            final var loopFlow = new LoopFlow();
            context.frame.loopFlows.push(loopFlow);
            context.frame.loopDepth++;
            try {
                conditionFlows = ExpressionFlowResolver.resolveCondition(context, condition, headerState, keyword);
                context.frame.flowState = conditionFlows.whenTrue().copy();
                final var matchBindings =
                        ExpressionFlowResolver.beginSuccessfulSumCaseTestScope(context, condition, true);
                ExpressionFlowResolver.beginOpeningPatternScope(context, condition, true);
                try {
                    resolve(body);
                } finally {
                    ExpressionFlowResolver.discardOpeningPatternRefinement(context, condition, context.frame.flowState);
                    ExpressionFlowResolver.endOpeningPatternScope(context, condition, true);
                    ExpressionFlowResolver.endSuccessfulSumCaseTestScope(context, matchBindings);
                    for (final var state : loopFlow.continueStates) {
                        matchBindings.forEach(state::remove);
                        ExpressionFlowResolver.discardOpeningPatternRefinement(context, condition, state);
                    }
                    for (final var state : loopFlow.breakStates) {
                        matchBindings.forEach(state::remove);
                        ExpressionFlowResolver.discardOpeningPatternRefinement(context, condition, state);
                    }
                }
            } finally {
                context.frame.loopDepth--;
                context.frame.loopFlows.pop();
            }
            final var backEdges = new ArrayList<>(loopFlow.continueStates);
            if (context.frame.flowState.isReachable()) backEdges.add(context.frame.flowState.copy());
            var nextHeader = incoming.copy();
            for (final var backEdge : backEdges) {
                nextHeader = FlowState.join(nextHeader, backEdge);
            }
            if (nextHeader.sameAs(headerState)) {
                stableLoopFlow = loopFlow;
                break;
            }
            if (++headerIterations >= com.maruseron.zeron.verify.IntIntervalDomain.WIDENING_BACKEDGE_LIMIT) {
                nextHeader.widenLoopBounds();
                if (nextHeader.sameAs(headerState)) {
                    stableLoopFlow = loopFlow;
                    break;
                }
            }
            headerState = nextHeader;
        }
        var exitState = conditionFlows.whenFalse().copy();
        for (final var breakState : stableLoopFlow.breakStates) {
            final var reachableBreak = breakState.copy();
            ExpressionFlowResolver.discardOpeningPatternRefinement(context, condition, reachableBreak);
            exitState = FlowState.join(exitState, reachableBreak);
        }
        context.frame.flowState = exitState;
    }

    private TypeDescriptor resolve(final Expr expression) {
        return ExpressionFlowResolver.resolveExpression(context, expression);
    }
}
