package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.domain.BindingMutability;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.GenericDescriptor;
import com.maruseron.zeron.domain.NullDescriptor;
import com.maruseron.zeron.domain.NullableDescriptor;
import com.maruseron.zeron.domain.ReferenceDescriptor;
import com.maruseron.zeron.domain.ResolutionError;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeParameterDescriptor;
import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.scan.TokenType;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;

/// Tracks the internal origin tokens for ZEP-0160 scoped values. Origins are identity-only and
/// never enter a `TypeDescriptor`; aliases share the same token so the checker can distinguish a
/// receiver-tied result from a scoped parameter from another origin.
final class ScopedFlow {
    record Origin(Token token, String description) {}

    private final ResolutionContext context;
    /// Origins of expressions whose value is scoped even though the expression itself is not a
    /// binding, such as a scoped member-call result or a conditional that joins one origin.
    private final IdentityHashMap<Expr, Origin> results = new IdentityHashMap<>();
    /// ZEP-0237: one origin per type-argument position of a multi-parameter container value, so a
    /// `get` on a map answers at the value position's origin and not the key's. An expression absent
    /// here is a single-parameter container whose origin is the ordinary `results` entry.
    private final IdentityHashMap<Expr, List<Origin>> positionOrigins = new IdentityHashMap<>();
    /// ZEP-0225: the parameter of the admitted element write while its body is checked. The body is
    /// the one place where a scoped element may be stored into the container's own storage.
    private Token writeBodyParameter;
    /// One frame per lambda under resolution. The frame carries the origins that are visible from
    /// enclosing callables so a capture can be recognised and reported when the lambda ends.
    private final Deque<CaptureFrame> captures = new ArrayDeque<>();
    private IdentityHashMap<Token, Origin> visibleOuter = new IdentityHashMap<>();

    private static final class CaptureFrame {
        final Token where;
        final IdentityHashMap<Token, Origin> enclosing;
        final LinkedHashSet<Origin> used = new LinkedHashSet<>();

        CaptureFrame(final Token where, final IdentityHashMap<Token, Origin> enclosing) {
            this.where = where;
            this.enclosing = enclosing;
        }
    }

    ScopedFlow(final ResolutionContext context) {
        this.context = context;
    }

    /// Begins a lambda body. Enclosing origins stay reachable by declaration token so that a
    /// reference to a scoped value owned by an enclosing callable is recognised as a capture.
    void enterLambda(final Token where) {
        final var enclosing = visibleOuter;
        final var frame = new CaptureFrame(where, enclosing);
        visibleOuter = new IdentityHashMap<>(enclosing);
        visibleOuter.putAll(context.frame.flowState.scopedOrigins());
        captures.push(frame);
    }

    void exitLambda() {
        final var frame = captures.pop();
        try {
            for (final var origin : frame.used) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                        frame.where,
                        "A scoped value from " + origin.description()
                                + " is captured by a lambda. Scoped values cannot outlive their "
                                + "origin, so an escaping closure cannot capture one."));
            }
        } finally {
            visibleOuter = frame.enclosing;
        }
    }

    Origin originOf(final Expr expression) {
        return switch (expression) {
            case null -> null;
            case Expr.Variable variable ->
                isReceiver(variable) && context.frame.scopedReceiverOrigin != null
                        // `this` denotes the receiver origin directly. The token-based lookup cannot see
                        // it, because the synthetic receiver token is never recorded as a reference.
                        ? context.frame.scopedReceiverOrigin
                        : originOfDeclaration(declarationOf(variable));
            case Expr.Grouping grouping -> originOf(grouping.expression);
            // A member value read through `this` is not the receiver: sealing it would make every
            // field projection of a scoped receiver unusable, including the host interop calls a
            // disposal body must make. Reads through any other sealed value stay sealed, so an
            // alias still cannot publish the receiver's state, and a `scoped` result is the way a
            // library author marks a receiver-tied view.
            case Expr.Property property ->
                property.borrowReceiverProperty()
                                || isReceiver(property.receiver)
                                || isScopedViewType(property.receiver.getType())
                        ? null
                        : originOf(property.receiver);
            case Expr.MemberCall call -> results.get(call);
            // ZEP-0237: a plain call with a relative result carries the candidate argument's origin.
            // Compute it on demand when the call was resolved through a pass that did not record it.
            case Expr.Call call -> results.get(call) != null ? results.get(call) : relativeCallOrigin(call);
            case Expr.If iff -> results.get(iff);
            case Expr.Match match -> results.get(match);
            case Expr.Cast cast -> originOf(cast.value);
            case Expr.Unsafe unsafe -> originOf(unsafe.expression);
            case Expr.ValueBlock block -> originOf(block.value);
            case Expr.Coalesce coalesce -> originOf(coalesce.right);
            default -> null;
        };
    }

    /// Resolves the declaration a variable use refers to. Lexemes alone are not enough: two
    /// bindings that share a name must not share an origin.
    /// ZEP-0237: the origin a plain call inherits from its relative result's candidate argument.
    private Origin relativeCallOrigin(final Expr.Call call) {
        final var descriptor = call.resolvedFunctionDeclaration() != null
                ? call.resolvedFunctionDeclaration().typeDescriptor()
                : call.resolvedCalleeType() instanceof FunctionDescriptor function ? function : null;
        if (descriptor == null) return null;
        final var parameter = relativeResultParameter(descriptor);
        if (parameter == null) return null;
        final var index = relativeSourceIndex(descriptor, parameter);
        if (index < 0 || index >= call.arguments.size()) return null;
        return originOf(call.arguments.get(index));
    }

    private Token declarationOf(final Expr.Variable variable) {
        final var target = context.referenceTargets.get(variable.name);
        if (target != null) return target;
        if (context.symbols.containsSymbol(variable.name)) {
            return context.symbols.getSymbol(variable.name).name();
        }
        if (context.symbols.containsAnySymbol(variable.name)) {
            final var binding = context.symbols.getAnySymbol(variable.name);
            return binding == null ? null : binding.name();
        }
        return null;
    }

    private Origin originOfDeclaration(final Token declaration) {
        if (declaration == null) return null;
        final var local = context.frame.flowState.scopedOrigin(declaration);
        if (local != null) return local;
        if (captures.isEmpty()) return null;
        final var outer = visibleOuter.get(declaration);
        if (outer == null) return null;
        captures.peek().used.add(outer);
        return outer;
    }

    /// ZEP-0226: records the origin of a conditional or match result. A shared origin is kept. When
    /// the branches come from different origins, the result receives a fresh opaque token; no rule
    /// compares tokens for equality, and the token never matches a contributing origin, so an escape
    /// still needs a scope that encloses every contributor. A mixed scoped and unscoped pair promotes
    /// to the scoped origin, because restricting the unscoped branch is always sound.
    void joinBranchOrigins(final Expr result, final Token where, final Origin... branchOrigins) {
        Origin shared = null;
        for (final var origin : branchOrigins) {
            if (origin == null) continue;
            if (shared == null) {
                shared = origin;
            } else if (shared.token() != origin.token()) {
                shared = new Origin(where, "joined value of " + shared.description() + " and " + origin.description());
            }
        }
        if (shared != null) results.put(result, shared);
    }

    /// Rejects a raised effect whose payload carries a scoped value. A raised effect is stored in
    /// its handler and outlives the scoped origin that produced it.
    void rejectRaisedPayload(final Expr.Raise perform) {
        switch (perform.effect) {
            case Expr.MemberCall call -> rejectPayloadArguments(call.arguments, perform.keyword);
            case Expr.Call call -> {
                rejectPayloadArguments(call.arguments, perform.keyword);
                if (call.implicitMemberCall() != null) {
                    rejectPayloadArguments(call.implicitMemberCall().arguments, perform.keyword);
                }
            }
            case Expr.Invoke invoke -> rejectPayloadArguments(invoke.arguments, perform.keyword);
            case Expr.SuffixedLiteral literal -> {
                if (literal.factoryCall() != null) {
                    rejectPayloadArguments(literal.factoryCall().arguments, perform.keyword);
                }
            }
            default -> {}
        }
    }

    private void rejectPayloadArguments(final List<Expr> arguments, final Token where) {
        for (final var argument : arguments) {
            final var origin = originOf(argument);
            if (origin != null) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                        where,
                        "A scoped value from " + origin.description()
                                + " cannot be raised as an effect payload; the payload outlives "
                                + "the scoped origin."));
            }
        }
    }

    boolean isSealed(final Expr expression) {
        return originOf(expression) != null && !isReceiver(expression);
    }

    boolean isReceiverDerived(final Expr expression) {
        final var origin = originOf(expression);
        final var receiver = context.frame.scopedReceiverOrigin;
        return origin != null && receiver != null && origin.token() == receiver.token();
    }

    /// Whether the expression is a member value reached only through `this`, such as `this.reader`
    /// or `this.header.reader`.
    private static boolean isReceiverMemberRead(final Expr expression) {
        return switch (expression) {
            case Expr.Property property -> isReceiver(property.receiver) || isReceiverMemberRead(property.receiver);
            case Expr.Grouping grouping -> isReceiverMemberRead(grouping.expression);
            case Expr.Cast cast -> isReceiverMemberRead(cast.value);
            default -> false;
        };
    }

    private static boolean isReceiver(final Expr expression) {
        return expression instanceof Expr.Variable variable
                && (variable.name.type() == TokenType.THIS
                        || variable.name.lexeme().equals("this"));
    }

    void bindParameter(final Token parameter, final String name) {
        context.frame.flowState.putScopedOrigin(parameter, new Origin(parameter, "parameter '" + name + "'"));
    }

    /// Registers the receiver of a `scoped` method. The origin is keyed by the synthetic `this`
    /// token, so it is visible to the method body and invisible to any lambda that captures it.
    Origin bindReceiver(final Token receiverToken, final String methodName) {
        final var origin = new Origin(receiverToken, "receiver of '" + methodName + "'");
        context.frame.flowState.putScopedOrigin(receiverToken, origin);
        return origin;
    }

    void initializeLocal(
            final Token local, final Expr initializer, final BindingMutability mutability, final boolean global) {
        final var origin = originOf(initializer);
        if (origin == null) return;
        if (global) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_SCOPED_VALUE_USE, local, "A scoped value cannot be stored in a global."));
            return;
        }
        if (mutability.isReassignable()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                    local,
                    "A scoped value can initialize only an immutable 'let' binding."));
        }
        context.frame.flowState.putScopedOrigin(local, origin);
    }

    void checkReturn(final Expr value, final Token where) {
        if (value == null) return;
        if (value instanceof Expr.Literal literal && literal.getType() instanceof NullDescriptor) return;
        final var origin = originOf(value);
        if (origin == null) {
            // ZEP-0252: a relative constructor may return a fresh instance of its declaring class;
            // the call site inherits the origin from the constructor signature's source argument.
            if ((context.frame.resolvingConstructorBody
                            || context.frame.scopedReturnAllowed && !context.frame.relativeReturnParameters.isEmpty())
                    && isOwnerContainerConstruction(value)) return;
            // A member value read through `this` is not itself sealed (a disposal body must still
            // be able to call host methods on it), but it is owned by the receiver, so publishing
            // it as a receiver-tied result is exactly the view the author asked for.
            if (context.frame.scopedReturnAllowed && isReceiverMemberRead(value)) return;
            // ZEP-0238: a view factory or an iterator member may return a fresh value built from
            // the receiver, such as `ArrayListView.from(this)` or `this.source.iterator()`.
            if (context.frame.scopedReturnAllowed && isReceiverDerivedCall(value)) return;
            if (context.frame.scopedReturnAllowed && isReceiverDerivedConstruction(value)) return;
            if (context.frame.scopedReturnAllowed) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                        where,
                        "A 'scoped' result is receiver-tied and must be derived from 'this'."));
            }
            return;
        }
        if (context.frame.resolvingConstructorBody && isOwnerContainerConstruction(value)) return;
        if (context.frame.scopedReturnAllowed && isReceiverDerived(value)) return;
        // ZEP-0227: an extension result may return its scoped parameter (for example `getOr`);
        // the call site joins the receiver and argument origins.
        if (context.frame.scopedReturnAllowed
                && context.frame.extensionScopedResult
                && origin.description().startsWith("parameter ")) return;
        // ZEP-0237: a free function's relative result follows the unique source parameter, so the
        // candidate parameter's origin is the one scope the result may carry.
        if (context.frame.scopedReturnAllowed && followsRelativeParameter(value)) return;
        // ZEP-0237 stage 5: a combinator body builds the combined container from the receiver and
        // its single container argument. The call site already assigns the joined or equal origin,
        // so the constructed value is the result shape rather than an escaped element.
        if (context.frame.combinationBodyAllowed && isOwnerContainerConstruction(value)) return;
        context.diagnostics.abort(new ResolutionError(
                DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                where,
                "A scoped value from " + origin.description()
                        + " escapes through the return type. Only a receiver-tied 'scoped' result "
                        + "may leave a scoped method."));
    }

    /// ZEP-0237 stage 5: whether a combinator body returns a fresh instance of its own container.
    /// The construction is the body's way to combine the receiver with the one container argument;
    /// the call-site origin remains the combination origin, so the body does not escape an element.
    private boolean isOwnerContainerConstruction(final Expr value) {
        final var owner = context.frame.currentMethodOwner;
        if (owner == null) return false;
        return value instanceof Expr.MemberCall call && owner.name().lexeme().equals(call.resolvedClassName());
    }

    /// ZEP-0252: a constructor of a class with a relative parameter may construct its own class
    /// from a scoped container source. The field type spells the unqualified container
    /// (`FrozenList<T>`) while the source argument carries the qualified position (`scoped T`).
    /// The same bridge permits returning that freshly constructed qualified owner from the
    /// declared relative constructor signature.
    static boolean isRelativeOwnerContainerBridge(
            final Stmt.ClassDecl declaration, final TypeDescriptor expected, final TypeDescriptor actual) {
        if (declaration == null) return false;
        final var expectedContainer = ContainerQualifiers.applied(expected);
        final var actualContainer = ContainerQualifiers.applied(actual);
        if (expectedContainer == null || actualContainer == null) return false;
        if (!expectedContainer.baseType().equals(actualContainer.baseType())) return false;
        if (expectedContainer.isQualified() || !actualContainer.isQualified()) return false;
        if (expectedContainer.typeParameters().size()
                != actualContainer.typeParameters().size()) {
            return false;
        }
        var any = false;
        for (int index = 0; index < expectedContainer.typeParameters().size(); index++) {
            final var expectedArgument = expectedContainer.typeParameters().get(index);
            final var actualArgument = actualContainer.typeParameters().get(index);
            final var sameArgument = expectedArgument.equals(actualArgument)
                    || expectedArgument instanceof com.maruseron.zeron.domain.TypeParameterDescriptor expectedParameter
                            && actualArgument
                                    instanceof com.maruseron.zeron.domain.TypeParameterDescriptor actualParameter
                            && expectedParameter.name().equals(actualParameter.name());
            if (!sameArgument) return false;
            if (actualContainer.isScopedAt(index) || actualContainer.isOnceAt(index)) any = true;
            final var admittedScoped =
                    expectedArgument instanceof com.maruseron.zeron.domain.TypeParameterDescriptor parameter
                            && declaration.typeParameters().stream()
                                    .anyMatch(candidate -> candidate.name().equals(parameter.name())
                                            && candidate.admitsScopedArguments());
            final var admittedOnce =
                    expectedArgument instanceof com.maruseron.zeron.domain.TypeParameterDescriptor parameter
                            && declaration.typeParameters().stream()
                                    .anyMatch(candidate -> candidate.name().equals(parameter.name())
                                            && candidate.admitsOnceArguments());
            if (actualContainer.isScopedAt(index) && !admittedScoped) return false;
            if (actualContainer.isOnceAt(index) && !admittedOnce) return false;
        }
        return any;
    }

    static boolean isRelativeOwnerContainerBridge(
            final ResolutionContext context,
            final Stmt.ClassDecl declaration,
            final TypeDescriptor expected,
            final TypeDescriptor actual) {
        if (!context.frame.resolvingConstructorBody) return false;
        final var owner = context.frame.currentMethodOwner;
        if (declaration != null && owner != null && declaration != owner) return false;
        if (owner == null) return false;
        return isRelativeOwnerContainerBridge(owner, expected, actual);
    }

    private boolean followsRelativeParameter(final Expr value) {
        final var actual = originOf(value);
        if (actual == null) return false;
        for (final var parameter : context.frame.relativeReturnParameters) {
            if (parameter != null && actual.token() == parameter) return true;
        }
        final var parameter = context.frame.relativeReturnParameter;
        if (parameter == null) return false;
        final var expected = context.frame.flowState.scopedOrigin(parameter);
        return expected != null && actual.token() == expected.token();
    }

    /// ZEP-0238: a member reached through `this` or a receiver-owned field yields a receiver-tied
    /// value, for example the fresh iterator `this.source.iterator()`.
    private static boolean isReceiverDerivedCall(final Expr value) {
        return value instanceof Expr.MemberCall call
                && call.resolvedClassName() == null
                && (isReceiver(call.receiver) || isReceiverMemberRead(call.receiver));
    }

    /// ZEP-0238: a fresh view constructed only from the receiver or its own members, such as
    /// `ArrayListView.from(this)`, is receiver-tied.
    private boolean isReceiverDerivedConstruction(final Expr value) {
        if (!(value instanceof Expr.MemberCall call) || call.resolvedClassName() == null) return false;
        final var declaration = context.classes.get(call.resolvedClassName());
        if (declaration != null && AdmittedContainerRules.isScopedView(context, declaration)) return true;
        if (call.arguments.isEmpty()) return false;
        for (final var argument : call.arguments) {
            if (!isReceiver(argument) && !isReceiverMemberRead(argument)) return false;
        }
        return true;
    }

    /// ZEP-0237: the relative type parameter a result type mentions, if any. Such a parameter is
    /// marked `admits scoped` or `admits once`, so the relation is already part of the signature.
    static com.maruseron.zeron.domain.TypeParameterDescriptor relativeResultParameter(
            final FunctionDescriptor descriptor) {
        final var result = descriptor.returnType();
        for (final var parameter : descriptor.typeParameters()) {
            if (!parameter.admitsScopedArguments() && !parameter.admitsOnceArguments()) continue;
            if (com.maruseron.zeron.domain.TypeSubstitution.containsAnyTypeParameter(
                    result, java.util.Set.of(parameter))) {
                return parameter;
            }
        }
        return null;
    }

    /// ZEP-0237: the index of the unique source parameter that mentions the relative parameter.
    /// Returns -1 when no parameter mentions it and -2 when more than one does.
    static int relativeSourceIndex(
            final FunctionDescriptor descriptor, final com.maruseron.zeron.domain.TypeParameterDescriptor parameter) {
        return relativeSourceIndex(descriptor.parameters(), parameter);
    }

    static int relativeSourceIndex(
            final List<TypeDescriptor> parameters, final com.maruseron.zeron.domain.TypeParameterDescriptor parameter) {
        final var set = java.util.Set.of(parameter);
        var found = -1;
        for (int index = 0; index < parameters.size(); index++) {
            if (!com.maruseron.zeron.domain.TypeSubstitution.containsAnyTypeParameter(parameters.get(index), set))
                continue;
            if (found >= 0) return -2;
            found = index;
        }
        return found;
    }

    /// ZEP-0252 constructor signatures: a single mentioning parameter is the unique source. When
    /// several parameters mention the relative parameter, only explicitly scoped containers are
    /// candidate view sources; multiple plain element parameters belong to an admitted container's
    /// existing element-construction shape instead of a relative view source.
    static int constructorSourceIndex(
            final List<TypeDescriptor> parameters, final com.maruseron.zeron.domain.TypeParameterDescriptor parameter) {
        final var unique = relativeSourceIndex(parameters, parameter);
        if (unique != -2) return unique;
        final var set = java.util.Set.of(parameter);
        var explicit = -1;
        var explicitCount = 0;
        for (int index = 0; index < parameters.size(); index++) {
            final var type = parameters.get(index);
            if (!com.maruseron.zeron.domain.TypeSubstitution.containsAnyTypeParameter(type, set)) continue;
            final var applied = ContainerQualifiers.applied(type);
            if (applied == null || !ContainerQualifiers.hasScopedPosition(applied)) continue;
            explicitCount++;
            if (explicit < 0) explicit = index;
        }
        if (explicitCount > 1) return -2;
        return explicitCount == 1 ? -2 : -1;
    }

    /// ZEP-0252: class type parameters that a constructor result mentions. Each one must be
    /// supplied by zero or one constructor parameter; zero means independent source-free
    /// construction, which is an unscoped and unaffine result unless the constructor is `once`.
    static List<com.maruseron.zeron.domain.TypeParameterDescriptor> relativeConstructorParameters(
            final Stmt.ClassDecl declaration) {
        if (declaration.typeParameters().isEmpty()) return List.of();
        final TypeDescriptor result = com.maruseron.zeron.domain.TypeDescriptor.genericOf(
                com.maruseron.zeron.domain.TypeDescriptor.ofName(
                        declaration.name().lexeme()),
                declaration.typeParameters().stream()
                        .map(parameter -> (TypeDescriptor) parameter)
                        .toList());
        final var relative = new ArrayList<com.maruseron.zeron.domain.TypeParameterDescriptor>();
        for (final var parameter : declaration.typeParameters()) {
            if (!parameter.admitsScopedArguments() && !parameter.admitsOnceArguments()) continue;
            if (com.maruseron.zeron.domain.TypeSubstitution.containsAnyTypeParameter(
                    result, java.util.Set.of(parameter))) {
                relative.add(parameter);
            }
        }
        return List.copyOf(relative);
    }

    /// ZEP-0237: a plain call whose function declares a relative result carries the unique candidate
    /// argument's origin, so the caller keeps exactly the scope the argument had.
    void recordRelativeResult(final Expr.Call call, final FunctionDescriptor descriptor) {
        final var parameter = relativeResultParameter(descriptor);
        if (parameter == null) return;
        final var index = relativeSourceIndex(descriptor, parameter);
        if (index < 0 || index >= call.arguments.size()) return;
        final var argumentOrigin = originOf(call.arguments.get(index));
        if (argumentOrigin != null) results.put(call, argumentOrigin);
    }

    /// ZEP-0224: two scoped containers compare only with the same qualifier and the same origin.
    /// The qualifier is already part of the descriptor, so `ensureExact` rejects a mixed pair. This
    /// adds the origin half: when both operands are scoped containers with distinct known origins,
    /// the comparison is rejected statically.
    void checkSameOriginContainerComparison(final Expr left, final Expr right, final Token where) {
        final var leftContainer = ContainerQualifiers.qualified(left.getType());
        final var rightContainer = ContainerQualifiers.qualified(right.getType());
        if (leftContainer == null || rightContainer == null) return;
        if (!leftContainer.isScoped() || !rightContainer.isScoped()) return;
        final var leftOrigin = originOf(left);
        final var rightOrigin = originOf(right);
        if (leftOrigin == null || rightOrigin == null) return;
        if (leftOrigin.token() != rightOrigin.token()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                    where,
                    "Scoped containers from " + leftOrigin.description() + " and "
                            + rightOrigin.description()
                            + " cannot be compared; comparison requires the same origin."));
        }
    }

    void checkArgument(final Expr argument, final boolean scopedParameter, final Token where) {
        if (argument == null || scopedParameter) return;
        final var origin = originOf(argument);
        if (origin != null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                    where,
                    "A scoped value from " + origin.description() + " cannot be passed to an unscoped parameter."));
        }
    }

    void checkArguments(final Token where, final List<Expr> arguments, final FunctionDescriptor descriptor) {
        checkArguments(where, arguments, descriptor, 0);
    }

    /// @param offset descriptor positions consumed by the receiver, so an extension method's
    ///               first parameter is not compared with its first argument.
    void checkArguments(
            final Token where, final List<Expr> arguments, final FunctionDescriptor descriptor, final int offset) {
        if (descriptor == null) return;
        for (int index = 0; index < arguments.size() && index + offset < descriptor.arity(); index++) {
            final var parameterIndex = index + offset;
            if (descriptor.parameters().get(parameterIndex) instanceof FunctionDescriptor function
                    && function.scopedReceiver()
                    && !(arguments.get(index) instanceof Expr.Lambda)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                        where,
                        "A scoped receiver block must be written inline at the call site."));
            }
            final var parameter = descriptor.parameters().get(parameterIndex);
            final var scopedParameter = descriptor.isScopedParameter(parameterIndex)
                    || ContainerQualifiers.isScoped(parameter)
                    || admitsScopedContainerParameter(parameter);
            if (!scopedParameter
                    && originOf(arguments.get(index)) != null
                    && isControlCarrier(parameter)
                    && isControlOperation(descriptor)) {
                final var origin = originOf(arguments.get(index));
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                        where,
                        "A scoped Option cannot be passed to an unscoped control witness; "
                                + "the control witnesses stay unscoped for scoped options. Found a value from "
                                + origin.description() + "."));
                continue;
            }
            checkArgument(arguments.get(index), scopedParameter, where);
        }
    }

    /// ZEP-0227: an applied container whose declaration opts a type parameter into `scoped`
    /// accepts a scoped application even when the resolved argument is a type parameter.
    private boolean admitsScopedContainerParameter(final TypeDescriptor parameter) {
        final var applied = ContainerQualifiers.applied(parameter);
        if (applied == null) return false;
        final var name = applied.baseType().name();
        final var sum = context.sums.get(name);
        if (sum != null)
            return sum.typeParameters().stream().anyMatch(parameterType -> parameterType.admitsScopedArguments());
        final var declaration = context.classes.get(name);
        if (declaration != null)
            return declaration.typeParameters().stream()
                    .anyMatch(parameterType -> parameterType.admitsScopedArguments());
        final var contract = context.contracts.get(name);
        if (contract != null)
            return contract.typeParameters().stream().anyMatch(parameterType -> parameterType.admitsScopedArguments());
        return false;
    }

    private static boolean isControlOperation(final FunctionDescriptor descriptor) {
        final var name = descriptor.name();
        return name.equals("map")
                || name.equals("flatMap")
                || name.equals("mapFilter")
                || name.equals("foldLeft")
                || name.equals("orElse")
                || name.equals("ap")
                || name.equals("pure")
                || name.equals("empty");
    }

    /// Whether this type is an Option/Step carrier used by an unscoped control witness parameter.
    private static boolean isControlCarrier(final TypeDescriptor type) {
        final var applied = ContainerQualifiers.applied(type);
        if (applied == null) return false;
        final var name = applied.baseType().name();
        final var dot = name.lastIndexOf('.');
        final var simple = dot < 0 ? name : name.substring(dot + 1);
        return simple.equals("Option");
    }

    void beginWriteBody(final Token parameter) {
        writeBodyParameter = parameter;
    }

    void endWriteBody() {
        writeBodyParameter = null;
    }

    void rejectStore(final Expr value, final Token where, final String destination) {
        // ZEP-0225: the admitted write moves its parameter into the container's own storage.
        if (writeBodyParameter != null
                && value instanceof Expr.Variable variable
                && declarationOf(variable) == writeBodyParameter) return;
        final var origin = originOf(value);
        if (origin != null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                    where,
                    "A scoped value from " + origin.description() + " cannot be stored in " + destination + "."));
        }
    }

    void rejectIndexing(final Expr value, final Token where) {
        final var origin = originOf(value);
        if (origin != null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                    where,
                    "A scoped value from " + origin.description() + " cannot be indexed."));
        }
    }

    void rejectIteration(final Expr iterable, final Token where) {
        final var origin = originOf(iterable);
        if (origin != null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                    where,
                    "A scoped value from " + origin.description() + " cannot be iterated or ranged over."));
        }
    }

    /// ZEP-0227: a member returning an admitted carrier (`Option<T>` or `Step<T>`) derives the
    /// result qualifier from its receiver. An unscoped receiver leaves the result unqualified.
    private void qualifyCarrierResult(final Expr.MemberCall call) {
        var type = call.getType();
        if (type == null) return;
        if (type instanceof com.maruseron.zeron.domain.NullableDescriptor nullable) return;
        if (type instanceof ReferenceDescriptor reference) {
            if (reference.baseType() instanceof GenericDescriptor generic
                    && isCarrierApplication(generic)
                    && !generic.isQualified()
                    && carrierElementFollowsReceiver(call, generic)) {
                final var qualified = TypeDescriptor.qualifiedGenericOf(
                        generic.baseType(),
                        generic.typeParameters(),
                        true,
                        generic.isOnce(),
                        generic.scopedPositions(),
                        generic.oncePositions());
                call.setType(new ReferenceDescriptor(qualified));
            }
            return;
        }
        if (type instanceof GenericDescriptor generic
                && isCarrierApplication(generic)
                && !generic.isQualified()
                && carrierElementFollowsReceiver(call, generic)) {
            call.setType(TypeDescriptor.qualifiedGenericOf(
                    generic.baseType(),
                    generic.typeParameters(),
                    true,
                    generic.isOnce(),
                    generic.scopedPositions(),
                    generic.oncePositions()));
        }
    }

    /// ZEP-0227: a carrier read through a scoped receiver is qualified only when its element is
    /// the receiver's element. An independent transformation such as `map` to a new type keeps
    /// its ordinary carrier type.
    private boolean carrierElementFollowsReceiver(final Expr.MemberCall call, final GenericDescriptor result) {
        if (result.typeParameters().size() != 1) return false;
        final var receiver = ContainerQualifiers.applied(call.receiver.getType());
        if (receiver == null || receiver.typeParameters().isEmpty()) return true;
        final var resultElement = result.typeParameters().getFirst();
        final var position = ContainerQualifiers.elementPosition(context, receiver, call);
        if (position >= 0
                && position < receiver.typeParameters().size()
                && resultElement.equals(receiver.typeParameters().get(position))) {
            return true;
        }
        for (final var receiverArgument : receiver.typeParameters()) {
            if (resultElement.equals(receiverArgument)) return true;
            if (resultElement instanceof GenericDescriptor resultGeneric
                    && resultGeneric.typeParameters().contains(receiverArgument)) return true;
        }
        return false;
    }

    private static boolean isCarrierApplication(final GenericDescriptor generic) {
        final var name = generic.baseType().name();
        final var dot = name.lastIndexOf('.');
        final var simple = dot < 0 ? name : name.substring(dot + 1);
        return simple.equals("Option") || simple.equals("Step");
    }

    void checkMemberCall(final Expr.MemberCall call) {
        final var receiverOrigin = originOf(call.receiver);
        final var descriptor = resolvedDescriptor(call);
        final var container = ContainerQualifiers.qualified(call.receiver.getType());
        final var appliedReceiver = ContainerQualifiers.applied(call.receiver.getType());
        final var receiverView = isScopedViewType(call.receiver.getType());
        // ZEP-0237: the declared position this member returns, so a multi-parameter container
        // answers each element read at its own position.
        final var elementPosition = container != null
                ? ContainerQualifiers.elementPosition(context, container, call)
                : receiverView && appliedReceiver != null
                        ? ContainerQualifiers.elementPosition(context, appliedReceiver, call)
                        : -1;
        // ZEP-0237 stage 5: `concat` joins the two input origins and `zip` requires them to match.
        final var combination = scopedCombination(call, receiverOrigin);
        // A qualified container was admitted by its declaration's member shape: its element-returning
        // member is the only escaping surface, and the view rewrites it to a scoped result. Ordinary
        // observations such as `isEmpty` therefore stay callable without a 'scoped' modifier.
        final var containerView = container != null || receiverView;
        // An extension method carries its receiver as the first invocation parameter, so the
        // scoped receiver flag lives there and the remaining flags shift by one.
        final var extension = call.resolvedExtensionMethod() != null;
        final var receiverScoped =
                descriptor != null && (extension ? descriptor.isScopedParameter(0) : descriptor.scopedReceiver());
        final var receiverValueScoped = receiverOrigin != null
                || ContainerQualifiers.isScoped(call.receiver.getType())
                || (context.frame.scopedBlockReceiver && isReceiver(call.receiver));
        if (receiverValueScoped) qualifyCarrierResult(call);
        final var resultContainer = ContainerQualifiers.qualified(call.getType());
        if (context.frame.scopedBlockReceiver && isReceiver(call.receiver) && !receiverScoped) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                    call.name,
                    "Only 'scoped' members are callable on a scoped block receiver."));
        }
        if (receiverOrigin != null && isSealed(call.receiver) && !containerView) {
            if (!receiverScoped) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                        call.name,
                        "A scoped value can only be used through 'scoped' members; '" + call.name.lexeme()
                                + "' is not scoped."));
            } else if (call.resolvedSourceMethod() != null
                    && call.resolvedSourceMethod().isMutating()
                    && !isMutableView(call.receiver.getType())) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                        call.name,
                        "A mutating scoped method requires a sealed '&T' value."));
            }
        }
        if (descriptor != null) {
            // ZEP-0225: the admitted element write is the one place where the receiver's origin is
            // exempt from the ordinary sealing rule, and only when the argument shares that origin.
            final var write = container != null && container.isScoped() && isAdmittedWrite(call, container);
            if (write) {
                if (!isMutableView(call.receiver.getType())) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                            call.name,
                            "A mutating container write requires a sealed '&' view of the " + "container."));
                }
                checkWrite(call, receiverOrigin);
            }
            // ZEP-0226: `clear` and removal mutate in place, so they need the same sealed view.
            if (containerView
                    && !write
                    && call.resolvedSourceMethod() != null
                    && call.resolvedSourceMethod().isMutating()
                    && !isMutableView(call.receiver.getType())) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                        call.name,
                        "A mutating container member requires a sealed '&' view of the " + "container."));
            }
            final var scopedContains = !write
                    && call.name.lexeme().equals("contains")
                    && ((container != null && container.isScoped()) || receiverView)
                    && receiverOrigin != null;
            if (scopedContains) {
                for (final var argument : call.arguments) {
                    final var argumentOrigin = originOf(argument);
                    if (argumentOrigin == null && isScalarValue(argument.getType())) continue;
                    if (argumentOrigin == null || argumentOrigin.token() != receiverOrigin.token()) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                                call.name,
                                "A scoped container accepts only a same-origin 'contains' argument; "
                                        + "found "
                                        + (argumentOrigin == null ? "an unscoped value" : argumentOrigin.description())
                                        + " for a container of " + receiverOrigin.description() + "."));
                    }
                }
            }
            if (write) {
                // The write argument was checked against the receiver's origin above.
            } else if (admitsScopedElement(call)) {
                // ZEP-0237: introduction checks each argument against its own declared position, so
                // `Map.new(key, value)` takes the key and the value from independent origins.
                checkScopedConstruction(call);
            } else if (scopedContains) {
                for (final var argument : call.arguments) {
                    checkArgument(argument, true, call.name);
                }
            } else if (container != null && elementPosition >= 0) {
                // ZEP-0237: an element read keeps its argument rules, except that a lookup's key is
                // an admitted position and is compared rather than stored.
                checkLookupArguments(call, container, descriptor);
            } else {
                checkArguments(call.name, call.arguments, descriptor, extension ? 1 : 0);
            }
            if (descriptor.scopedResult()
                    && (!extension
                            || receiverOrigin != null
                            || ContainerQualifiers.isScoped(call.receiver.getType()))) {
                Origin scopedOrigin = receiverOrigin;
                if (extension) {
                    for (final var argument : call.arguments) {
                        final var argumentOrigin = originOf(argument);
                        if (argumentOrigin == null) continue;
                        if (scopedOrigin == null) {
                            scopedOrigin = argumentOrigin;
                        } else if (scopedOrigin.token() != argumentOrigin.token()) {
                            scopedOrigin = new Origin(
                                    call.name,
                                    "joined value of " + scopedOrigin.description() + " and "
                                            + argumentOrigin.description());
                        }
                    }
                }
                results.put(
                        call,
                        scopedOrigin != null
                                ? scopedOrigin
                                : new Origin(call.name, "receiver of '" + call.name.lexeme() + "'"));
            } else if (receiverView
                    && receiverOrigin != null
                    && ContainerQualifiers.qualified(call.getType()) != null) {
                results.put(
                        call,
                        elementPosition >= 0
                                ? elementOrigin(call.receiver, elementPosition, receiverOrigin)
                                : receiverOrigin);
            } else if (scopedElementRead(container, elementPosition) || scopedRemoval(container, call, descriptor)) {
                // Elimination: an element read keeps its own position's origin, and a removal keeps
                // the receiver's, so neither can outlive the container.
                final var origin = scopedElementRead(container, elementPosition)
                        ? elementOrigin(call.receiver, elementPosition, receiverOrigin)
                        : receiverOrigin;
                results.put(
                        call,
                        origin != null ? origin : new Origin(call.name, "container of '" + call.name.lexeme() + "'"));
            } else if (combination != null) {
                results.put(call, combination);
            }
        }
        final var constructorOrigin = constructorRelativeOrigin(call);
        if (constructorOrigin != null) results.put(call, constructorOrigin);
        if (combination == null && resultContainer != null && ContainerQualifiers.hasScopedPosition(resultContainer)) {
            // Introduction: constructing a scoped container carries each position's origin. When
            // independent positions disagree, the container keeps an opaque origin that matches no
            // contributing scope, so it still cannot escape one of them.
            final var origins = constructionOrigins(call, resultContainer);
            Origin shared = receiverOrigin;
            var independent = false;
            for (final var origin : origins) {
                if (origin == null) continue;
                if (shared == null) {
                    shared = origin;
                } else if (shared.token() != origin.token()) {
                    independent = true;
                }
            }
            results.put(
                    call,
                    independent || shared == null
                            ? new Origin(call.name, "container of '" + call.name.lexeme() + "'")
                            : shared);
            if (origins.size() > 1) positionOrigins.put(call, origins);
        }
    }

    /// ZEP-0252: a constructor call's relative result inherits the origin of its unique source
    /// argument. Unscoped sources produce no origin, keeping the result independent.
    private Origin constructorRelativeOrigin(final Expr.MemberCall call) {
        if (call.resolvedClassName() == null) return null;
        final var declaration = context.classes.get(call.resolvedClassName());
        if (declaration == null) return null;
        final var relative = relativeConstructorParameters(declaration);
        if (relative.isEmpty()) return null;
        final List<TypeDescriptor> declaredParameters;
        if (call.name.lexeme().equals("new")) {
            declaredParameters = declaration.canonicalConstructorTypes();
        } else {
            final var constructor = declaration.namedConstructors().stream()
                    .filter(candidate -> candidate.name().lexeme().equals(call.name.lexeme()))
                    .findFirst()
                    .orElse(null);
            if (constructor == null) return null;
            declaredParameters = constructor.typeDescriptor().parameters();
        }
        for (final var parameter : relative) {
            final var index = constructorSourceIndex(declaredParameters, parameter);
            if (index < 0 || index >= call.arguments.size()) continue;
            final var origin = originOf(call.arguments.get(index));
            if (origin != null) return origin;
        }
        return null;
    }

    /// ZEP-0237 stage 5: `concat` joins the two input origins with the ZEP-0226 rule, so the result
    /// keeps a fresh token that matches neither contributor when they differ. `zip` pairs elements
    /// positionally, so both inputs must share one origin and a mismatch reports ZR2048. An input
    /// without an origin is the empty case: the other input's origin is the answer.
    private Origin scopedCombination(final Expr.MemberCall call, final Origin receiverOrigin) {
        if (call.arguments.size() != 1) return null;
        final var name = call.name.lexeme();
        final var joins = name.equals("concat");
        if (!joins && !name.equals("zip")) return null;
        final var argument = call.arguments.getFirst();
        if (ContainerQualifiers.applied(argument.getType()) == null) return null;
        final var argumentOrigin = originOf(argument);
        if (argumentOrigin == null) return receiverOrigin;
        if (receiverOrigin == null) return argumentOrigin;
        if (receiverOrigin.token() == argumentOrigin.token()) return receiverOrigin;
        if (!joins) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_SCOPED_RELATIONSHIP,
                    call.name,
                    "'zip' pairs elements positionally, so both inputs must share a single origin; "
                            + "found " + receiverOrigin.description() + " and "
                            + argumentOrigin.description() + "."));
            return receiverOrigin;
        }
        return new Origin(
                call.name, "joined value of " + receiverOrigin.description() + " and " + argumentOrigin.description());
    }

    /// ZEP-0237: a lookup takes an admitted position as its key. The key is compared, not stored, so
    /// a scoped key from any origin is accepted. Every other argument keeps the ordinary rule.
    private void checkLookupArguments(
            final Expr.MemberCall call, final GenericDescriptor container, final FunctionDescriptor descriptor) {
        final var declaration = ContainerQualifiers.containerDeclaration(context, container);
        final var declared = ContainerQualifiers.declaredMemberParameters(declaration, call);
        for (var index = 0; index < call.arguments.size(); index++) {
            final var admitted = index < declared.size() && declared.get(index) instanceof TypeParameterDescriptor;
            final var scopedParameter = descriptor != null
                    && index < descriptor.arity()
                    && (descriptor.isScopedParameter(index)
                            || ContainerQualifiers.isScoped(
                                    descriptor.parameters().get(index)));
            checkArgument(call.arguments.get(index), admitted || scopedParameter, call.name);
        }
    }

    /// ZEP-0237: whether this member call reads the element at a scoped position of its receiver.
    private static boolean scopedElementRead(final GenericDescriptor container, final int elementPosition) {
        return container != null && container.isScopedAt(elementPosition);
    }

    /// ZEP-0237: removal keeps a single element position, so it still answers at position 0.
    private static boolean scopedRemoval(
            final GenericDescriptor container, final Expr.MemberCall call, final FunctionDescriptor descriptor) {
        return container != null && container.isScopedAt(0) && removesElement(call, descriptor);
    }

    /// ZEP-0237: the origin recorded for one position of a container value, with the receiver's own
    /// origin as the single-parameter fallback.
    private Origin elementOrigin(final Expr container, final int position, final Origin receiverOrigin) {
        final var origins = positionOrigins.get(container);
        if (origins != null && position >= 0 && position < origins.size() && origins.get(position) != null) {
            return origins.get(position);
        }
        return receiverOrigin;
    }

    /// ZEP-0237: an admitted construction checks each argument against its own declared position.
    /// Arguments bound to one position must share one origin; independent positions may differ.
    private void checkScopedConstruction(final Expr.MemberCall call) {
        final var declaration = context.classes.get(call.resolvedClassName());
        final var parameters = ContainerQualifiers.constructionParameters(declaration, call);
        final var fixedArity = call.variadicFixedArity();
        final var origins = new ArrayList<Origin>();
        for (var index = 0; index < call.arguments.size(); index++) {
            final var argument = call.arguments.get(index);
            final var argumentOrigin = originOf(argument);
            final var position = constructionPosition(declaration, parameters, fixedArity, index);
            if (argumentOrigin != null && position >= 0) {
                while (origins.size() <= position) origins.add(null);
                final var shared = origins.get(position);
                if (shared == null) {
                    origins.set(position, argumentOrigin);
                } else if (shared.token() != argumentOrigin.token()) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_SCOPED_RELATIONSHIP,
                            call.name,
                            "Elements combined in one admitted container must share a single "
                                    + "origin; found " + shared.description() + " and "
                                    + argumentOrigin.description() + "."));
                }
            }
            checkArgument(argument, true, call.name);
        }
    }

    /// ZEP-0237: the origin of each declared position of a constructed container. An argument binds
    /// to its own declared parameter position, so `Map.new(key, value)` records two origins.
    private List<Origin> constructionOrigins(final Expr.MemberCall call, final GenericDescriptor container) {
        final var count = container.typeParameters().size();
        final var origins = new ArrayList<Origin>(count);
        for (var index = 0; index < count; index++) origins.add(null);
        final var declaration = context.classes.get(call.resolvedClassName());
        final var parameters = ContainerQualifiers.constructionParameters(declaration, call);
        final var fixedArity = call.variadicFixedArity();
        for (var index = 0; index < call.arguments.size(); index++) {
            final var position = constructionPosition(declaration, parameters, fixedArity, index);
            if (position < 0 || position >= count || origins.get(position) != null) continue;
            origins.set(position, originOf(call.arguments.get(index)));
        }
        return origins;
    }

    /// ZEP-0237: the declared position an argument binds to. A variadic tail binds to the position
    /// its element type mentions, so the expanded arguments of `rest: T...` stay on the element's
    /// position instead of trailing unbound.
    private static int constructionPosition(
            final Stmt.ClassDecl declaration,
            final List<TypeDescriptor> parameters,
            final int fixedArity,
            final int index) {
        if (declaration == null || parameters.isEmpty()) return -1;
        if (fixedArity >= 0 && index >= fixedArity) {
            final var tail = parameters.getLast();
            return ContainerQualifiers.parameterPosition(
                    declaration,
                    tail instanceof com.maruseron.zeron.domain.ArrayDescriptor array ? array.elementType() : tail);
        }
        if (index >= parameters.size()) return -1;
        return ContainerQualifiers.parameterPosition(declaration, parameters.get(index));
    }

    /// ZEP-0225: whether this member call is the admitted element write of a mutable scoped
    /// container. The declared parameter is plain `T`; on a scoped receiver it reads as the
    /// receiver-tied element view.
    private boolean isAdmittedWrite(final Expr.MemberCall call, final GenericDescriptor container) {
        final var declaration = ContainerQualifiers.containerDeclaration(context, container);
        if (declaration == null) return false;
        final var method = call.resolvedSourceMethod();
        if (method == null || !method.isMutating()) return false;
        final var element = declaration.typeParameters().stream()
                .filter(TypeParameterDescriptor::admitsScopedArguments)
                .findFirst()
                .orElse(null);
        if (element == null) return false;
        final var descriptor = method.typeDescriptor();
        return descriptor.arity() == 1 && descriptor.parameters().getFirst().equals(element);
    }

    /// ZEP-0226: whether this call removes an element from its mutable container. Removal returns
    /// the empty form of the element and keeps the receiver's origin.
    /// ZEP-0226: an empty construction carries no origin, so it can only adopt one at a use site.
    private static boolean isEmptyValue(final Expr expression) {
        if (!(expression instanceof Expr.MemberCall call) || !call.arguments.isEmpty()) return false;
        final var name = call.name.lexeme();
        return name.equals("empty") || name.equals("none") || name.equals("None");
    }

    private static boolean removesElement(final Expr.MemberCall call, final FunctionDescriptor descriptor) {
        final var method = call.resolvedSourceMethod();
        return method != null
                && method.isMutating()
                && descriptor.arity() == 0
                && descriptor.returnType().isNullable();
    }

    /// ZEP-0225: a write accepts only a value with the receiver's origin. An unscoped value, a
    /// foreign origin, and an affine value are rejected.
    private void checkWrite(final Expr.MemberCall call, final Origin receiverOrigin) {
        if (receiverOrigin == null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                    call.name,
                    "A container write requires a sealed receiver with a known origin."));
            return;
        }
        for (final var argument : call.arguments) {
            final var argumentContainer = ContainerQualifiers.qualified(argument.getType());
            if (argumentContainer != null && argumentContainer.isOnce()) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                        call.name,
                        "A mutable scoped container cannot accept an affine value; an "
                                + "affine value is transferred at most once."));
                continue;
            }
            final var argumentOrigin = originOf(argument);
            if (argumentOrigin == null) {
                // ZEP-0226 stage 5: an empty value that cannot adopt the write's origin is a
                // relationship rejection, not an ordinary scoped-use rejection.
                final var empty = isEmptyValue(argument);
                context.diagnostics.abort(new ResolutionError(
                        empty
                                ? DiagnosticCatalog.INVALID_SCOPED_RELATIONSHIP
                                : DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                        call.name,
                        empty
                                ? "An empty value cannot adopt the required origin here; a write needs a "
                                        + "value from " + receiverOrigin.description() + "."
                                : "A mutable scoped container accepts only a same-origin value; "
                                        + "found an unscoped value for a container of "
                                        + receiverOrigin.description() + "."));
            } else if (argumentOrigin.token() != receiverOrigin.token()) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                        call.name,
                        "A mutable scoped container accepts only a same-origin value; "
                                + "found " + argumentOrigin.description() + " for a container of "
                                + receiverOrigin.description() + "."));
            }
        }
    }

    /// Whether this member call constructs a class whose admitted element parameter accepts a
    /// scoped argument.
    private boolean admitsScopedElement(final Expr.MemberCall call) {
        if (call.resolvedClassName() == null) return false;
        final var declaration = context.classes.get(call.resolvedClassName());
        return declaration != null
                && declaration.typeParameters().stream().anyMatch(parameter -> parameter.admitsScopedArguments());
    }

    void checkProperty(final Expr.Property property) {
        if (property.borrowReceiverProperty()) return;
        if (context.frame.scopedBlockReceiver && isReceiver(property.receiver)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                    property.name,
                    "A scoped block receiver cannot read field or property '" + property.name.lexeme()
                            + "'; only scoped members are callable."));
        }
        if (isScopedViewType(property.receiver.getType())) return;
        if (isProductComponent(property)) return;
        if (isSealed(property.receiver)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                    property.name,
                    "A scoped value cannot read field or property '" + property.name.lexeme() + "'."));
        }
    }

    private static FunctionDescriptor resolvedDescriptor(final Expr.MemberCall call) {
        if (call.resolvedDescriptor() != null) return call.resolvedDescriptor();
        if (call.resolvedSourceMethod() != null)
            return call.resolvedSourceMethod().typeDescriptor();
        if (call.resolvedContractMethod() != null)
            return call.resolvedContractMethod().typeDescriptor();
        if (call.resolvedExtensionMethod() != null)
            return call.resolvedExtensionMethod().typeDescriptor();
        return null;
    }

    private boolean isScopedViewType(final TypeDescriptor type) {
        final var applied = ContainerQualifiers.applied(type);
        if (applied == null) return false;
        final var declaration = context.classes.get(applied.baseType().name());
        return declaration != null && AdmittedContainerRules.isScopedView(context, declaration);
    }

    private boolean isProductComponent(final Expr.Property property) {
        final var applied = ContainerQualifiers.applied(property.receiver.getType());
        if (applied == null) return false;
        final var product = context.products.get(applied.baseType().name());
        return product != null
                && product.components().stream()
                        .anyMatch(component -> component.name().lexeme().equals(property.name.lexeme()));
    }

    private static boolean isScalarValue(final TypeDescriptor type) {
        var base = type;
        while (true) {
            if (base instanceof ReferenceDescriptor reference) base = reference.baseType();
            else if (base instanceof NullableDescriptor nullable) base = nullable.baseType();
            else break;
        }
        return base instanceof com.maruseron.zeron.domain.IntDescriptor
                || base instanceof com.maruseron.zeron.domain.LongDescriptor
                || base instanceof com.maruseron.zeron.domain.FloatDescriptor
                || base instanceof com.maruseron.zeron.domain.BooleanDescriptor
                || base instanceof com.maruseron.zeron.domain.CharDescriptor
                || base instanceof com.maruseron.zeron.domain.ByteDescriptor
                || base instanceof com.maruseron.zeron.domain.StringDescriptor
                || base instanceof com.maruseron.zeron.domain.UnitDescriptor;
    }

    private static boolean isMutableView(final TypeDescriptor type) {
        var base = type;
        if (base instanceof NullableDescriptor nullable) base = nullable.baseType();
        return base instanceof ReferenceDescriptor;
    }
}
