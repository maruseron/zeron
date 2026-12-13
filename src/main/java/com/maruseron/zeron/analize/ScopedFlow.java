package com.maruseron.zeron.analize;

import com.maruseron.zeron.Zeron;
import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.domain.BindingMutability;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.GenericDescriptor;
import com.maruseron.zeron.domain.NullDescriptor;
import com.maruseron.zeron.domain.NullableDescriptor;
import com.maruseron.zeron.domain.ReferenceDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeParameterDescriptor;
import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.scan.TokenType;

import java.util.ArrayDeque;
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
                Zeron.resolutionError(new ResolutionError(DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                        frame.where, "A scoped value from " + origin.description()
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
            case Expr.Variable variable -> isReceiver(variable) && context.frame.scopedReceiverOrigin != null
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
            case Expr.Property property -> isReceiver(property.receiver)
                    ? null
                    : originOf(property.receiver);
            case Expr.MemberCall call -> results.get(call);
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
                shared = new Origin(where, "joined value of " + shared.description()
                        + " and " + origin.description());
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
                Zeron.resolutionError(new ResolutionError(DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                        where, "A scoped value from " + origin.description()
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
            case Expr.Property property -> isReceiver(property.receiver)
                    || isReceiverMemberRead(property.receiver);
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
        context.frame.flowState.putScopedOrigin(parameter,
                new Origin(parameter, "parameter '" + name + "'"));
    }

    /// Registers the receiver of a `scoped` method. The origin is keyed by the synthetic `this`
    /// token, so it is visible to the method body and invisible to any lambda that captures it.
    Origin bindReceiver(final Token receiverToken, final String methodName) {
        final var origin = new Origin(receiverToken, "receiver of '" + methodName + "'");
        context.frame.flowState.putScopedOrigin(receiverToken, origin);
        return origin;
    }

    void initializeLocal(final Token local, final Expr initializer,
                         final BindingMutability mutability, final boolean global) {
        final var origin = originOf(initializer);
        if (origin == null) return;
        if (global) {
            Zeron.resolutionError(new ResolutionError(DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                    local, "A scoped value cannot be stored in a global."));
            return;
        }
        if (mutability.isReassignable()) {
            Zeron.resolutionError(new ResolutionError(DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                    local, "A scoped value can initialize only an immutable 'let' binding."));
        }
        context.frame.flowState.putScopedOrigin(local, origin);
    }

    void checkReturn(final Expr value, final Token where) {
        if (value == null) return;
        if (value instanceof Expr.Literal literal && literal.getType() instanceof NullDescriptor) return;
        final var origin = originOf(value);
        if (origin == null) {
            // A member value read through `this` is not itself sealed (a disposal body must still
            // be able to call host methods on it), but it is owned by the receiver, so publishing
            // it as a receiver-tied result is exactly the view the author asked for.
            if (context.frame.scopedReturnAllowed && isReceiverMemberRead(value)) return;
            if (context.frame.scopedReturnAllowed) {
                Zeron.resolutionError(new ResolutionError(DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                        where, "A 'scoped' result is receiver-tied and must be derived from 'this'."));
            }
            return;
        }
        if (context.frame.scopedReturnAllowed && isReceiverDerived(value)) return;
        Zeron.resolutionError(new ResolutionError(DiagnosticCatalog.INVALID_SCOPED_VALUE_USE, where,
                "A scoped value from " + origin.description()
                        + " escapes through the return type. Only a receiver-tied 'scoped' result "
                        + "may leave a scoped method."));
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
            Zeron.resolutionError(new ResolutionError(DiagnosticCatalog.INVALID_SCOPED_VALUE_USE, where,
                    "Scoped containers from " + leftOrigin.description() + " and "
                            + rightOrigin.description()
                            + " cannot be compared; comparison requires the same origin."));
        }
    }

    void checkArgument(final Expr argument, final boolean scopedParameter, final Token where) {
        if (argument == null || scopedParameter) return;
        final var origin = originOf(argument);
        if (origin != null) {
            Zeron.resolutionError(new ResolutionError(DiagnosticCatalog.INVALID_SCOPED_VALUE_USE, where,
                    "A scoped value from " + origin.description()
                            + " cannot be passed to an unscoped parameter."));
        }
    }

    void checkArguments(final Token where, final List<Expr> arguments,
                        final FunctionDescriptor descriptor) {
        checkArguments(where, arguments, descriptor, 0);
    }

    /// @param offset descriptor positions consumed by the receiver, so an extension method's
    ///               first parameter is not compared with its first argument.
    void checkArguments(final Token where, final List<Expr> arguments,
                        final FunctionDescriptor descriptor, final int offset) {
        if (descriptor == null) return;
        for (int index = 0; index < arguments.size() && index + offset < descriptor.arity(); index++) {
            final var parameterIndex = index + offset;
            if (descriptor.parameters().get(parameterIndex) instanceof FunctionDescriptor function
                    && function.scopedReceiver()
                    && !(arguments.get(index) instanceof Expr.Lambda)) {
                Zeron.resolutionError(new ResolutionError(DiagnosticCatalog.INVALID_SCOPED_VALUE_USE, where,
                        "A scoped receiver block must be written inline at the call site."));
            }
            checkArgument(arguments.get(index), descriptor.isScopedParameter(parameterIndex)
                    || ContainerQualifiers.isScoped(descriptor.parameters().get(parameterIndex)), where);
        }
    }

    void beginWriteBody(final Token parameter) {
        writeBodyParameter = parameter;
    }

    void endWriteBody() {
        writeBodyParameter = null;
    }

    void rejectStore(final Expr value, final Token where, final String destination) {
        // ZEP-0225: the admitted write moves its parameter into the container's own storage.
        if (writeBodyParameter != null && value instanceof Expr.Variable variable
                && declarationOf(variable) == writeBodyParameter) return;
        final var origin = originOf(value);
        if (origin != null) {
            Zeron.resolutionError(new ResolutionError(DiagnosticCatalog.INVALID_SCOPED_VALUE_USE, where,
                    "A scoped value from " + origin.description()
                            + " cannot be stored in " + destination + "."));
        }
    }

    void rejectIndexing(final Expr value, final Token where) {
        final var origin = originOf(value);
        if (origin != null) {
            Zeron.resolutionError(new ResolutionError(DiagnosticCatalog.INVALID_SCOPED_VALUE_USE, where,
                    "A scoped value from " + origin.description() + " cannot be indexed."));
        }
    }

    void rejectIteration(final Expr iterable, final Token where) {
        final var origin = originOf(iterable);
        if (origin != null) {
            Zeron.resolutionError(new ResolutionError(DiagnosticCatalog.INVALID_SCOPED_VALUE_USE, where,
                    "A scoped value from " + origin.description()
                            + " cannot be iterated or ranged over."));
        }
    }

    void checkMemberCall(final Expr.MemberCall call) {
        final var receiverOrigin = originOf(call.receiver);
        final var descriptor = resolvedDescriptor(call);
        final var container = ContainerQualifiers.qualified(call.receiver.getType());
        // A qualified container was admitted by its declaration's member shape: its element-returning
        // member is the only escaping surface, and the view rewrites it to a scoped result. Ordinary
        // observations such as `isEmpty` therefore stay callable without a 'scoped' modifier.
        final var containerView = container != null;
        // An extension method carries its receiver as the first invocation parameter, so the
        // scoped receiver flag lives there and the remaining flags shift by one.
        final var extension = call.resolvedExtensionMethod() != null;
        final var receiverScoped = descriptor != null && (extension
                ? descriptor.isScopedParameter(0)
                : descriptor.scopedReceiver());
        if (context.frame.scopedBlockReceiver && isReceiver(call.receiver) && !receiverScoped) {
            Zeron.resolutionError(new ResolutionError(DiagnosticCatalog.INVALID_SCOPED_VALUE_USE, call.name,
                    "Only 'scoped' members are callable on a scoped block receiver."));
        }
        if (receiverOrigin != null && isSealed(call.receiver) && !containerView) {
            if (!receiverScoped) {
                Zeron.resolutionError(new ResolutionError(DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                        call.name, "A scoped value can only be used through 'scoped' members; '"
                                + call.name.lexeme() + "' is not scoped."));
            } else if (call.resolvedSourceMethod() != null
                    && call.resolvedSourceMethod().isMutating()
                    && !isMutableView(call.receiver.getType())) {
                Zeron.resolutionError(new ResolutionError(DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                        call.name, "A mutating scoped method requires a sealed '&T' value."));
            }
        }
        if (descriptor != null) {
            // ZEP-0225: the admitted element write is the one place where the receiver's origin is
        // exempt from the ordinary sealing rule, and only when the argument shares that origin.
            final var write = container != null && container.isScoped() && isAdmittedWrite(call, container);
            if (write) {
                if (!isMutableView(call.receiver.getType())) {
                    Zeron.resolutionError(new ResolutionError(DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                            call.name, "A mutating container write requires a sealed '&' view of the "
                                    + "container."));
                }
                checkWrite(call, receiverOrigin);
            }
            // ZEP-0226: `clear` and removal mutate in place, so they need the same sealed view.
            if (containerView && !write && call.resolvedSourceMethod() != null
                    && call.resolvedSourceMethod().isMutating()
                    && !isMutableView(call.receiver.getType())) {
                Zeron.resolutionError(new ResolutionError(DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                        call.name, "A mutating container member requires a sealed '&' view of the "
                                + "container."));
            }
            final var scopedContains = !write && call.name.lexeme().equals("contains")
                    && container != null && container.isScoped() && receiverOrigin != null;
            if (scopedContains) {
                for (final var argument : call.arguments) {
                    final var argumentOrigin = originOf(argument);
                    if (argumentOrigin == null || argumentOrigin.token() != receiverOrigin.token()) {
                        Zeron.resolutionError(new ResolutionError(
                                DiagnosticCatalog.INVALID_SCOPED_VALUE_USE, call.name,
                                "A scoped container accepts only a same-origin 'contains' argument; "
                                        + "found " + (argumentOrigin == null ? "an unscoped value"
                                                : argumentOrigin.description())
                                        + " for a container of " + receiverOrigin.description() + "."));
                    }
                }
            }
            if (write) {
                // The write argument was checked against the receiver's origin above.
            } else if (admitsScopedElement(call)) {
                // Introduction: the admitted element parameter accepts a scoped value and the
                // constructed container carries the argument's origin. A multi-element construction
                // may pass several scoped elements; they must all share one origin rather than being
                // joined into a container with a single derived origin.
                Origin shared = null;
                for (final var argument : call.arguments) {
                    final var argumentOrigin = originOf(argument);
                    if (argumentOrigin != null) {
                        if (shared == null) {
                            shared = argumentOrigin;
                        } else if (shared.token() != argumentOrigin.token()) {
                            Zeron.resolutionError(new ResolutionError(
                                    DiagnosticCatalog.INVALID_SCOPED_RELATIONSHIP, call.name,
                                    "Elements combined in one admitted container must share a single "
                                            + "origin; found " + shared.description() + " and "
                                            + argumentOrigin.description() + "."));
                        }
                    }
                    checkArgument(argument, true, call.name);
                }
            } else if (scopedContains) {
                for (final var argument : call.arguments) {
                    checkArgument(argument, true, call.name);
                }
            } else {
                checkArguments(call.name, call.arguments, descriptor, extension ? 1 : 0);
            }
            if (descriptor.scopedResult()) {
                results.put(call, receiverOrigin != null
                        ? receiverOrigin
                        : new Origin(call.name, "receiver of '" + call.name.lexeme() + "'"));
            } else if (container != null && container.isScoped()
                    && (ContainerQualifiers.returnsElement(context, container, call)
                    || removesElement(call, descriptor))) {
                // Elimination: a `get` on a scoped container and a removal both yield the element
                // at the receiver's origin, so it cannot outlive the container.
                results.put(call, receiverOrigin != null
                        ? receiverOrigin
                        : new Origin(call.name, "container of '" + call.name.lexeme() + "'"));
            }
        }
        final var resultContainer = ContainerQualifiers.qualified(call.getType());
        if (resultContainer != null && resultContainer.isScoped()) {
            // Introduction: constructing a scoped container carries the element's origin.
            Origin origin = receiverOrigin;
            if (origin == null) {
                for (final var argument : call.arguments) {
                    origin = originOf(argument);
                    if (origin != null) break;
                }
            }
            results.put(call, origin != null
                    ? origin
                    : new Origin(call.name, "container of '" + call.name.lexeme() + "'"));
        }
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
                .findFirst().orElse(null);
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

    private static boolean removesElement(final Expr.MemberCall call,
                                         final FunctionDescriptor descriptor) {
        final var method = call.resolvedSourceMethod();
        return method != null && method.isMutating() && descriptor.arity() == 0
                && descriptor.returnType().isNullable();
    }

    /// ZEP-0225: a write accepts only a value with the receiver's origin. An unscoped value, a
    /// foreign origin, and an affine value are rejected.
    private void checkWrite(final Expr.MemberCall call, final Origin receiverOrigin) {
        if (receiverOrigin == null) {
            Zeron.resolutionError(new ResolutionError(DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                    call.name, "A container write requires a sealed receiver with a known origin."));
            return;
        }
        for (final var argument : call.arguments) {
            final var argumentContainer = ContainerQualifiers.qualified(argument.getType());
            if (argumentContainer != null && argumentContainer.isOnce()) {
                Zeron.resolutionError(new ResolutionError(DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                        call.name, "A mutable scoped container cannot accept an affine value; an "
                                + "affine value is transferred at most once."));
                continue;
            }
            final var argumentOrigin = originOf(argument);
            if (argumentOrigin == null) {
                // ZEP-0226 stage 5: an empty value that cannot adopt the write's origin is a
                // relationship rejection, not an ordinary scoped-use rejection.
                final var empty = isEmptyValue(argument);
                Zeron.resolutionError(new ResolutionError(empty
                        ? DiagnosticCatalog.INVALID_SCOPED_RELATIONSHIP
                        : DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                        call.name, empty
                        ? "An empty value cannot adopt the required origin here; a write needs a "
                                + "value from " + receiverOrigin.description() + "."
                        : "A mutable scoped container accepts only a same-origin value; "
                                + "found an unscoped value for a container of "
                                + receiverOrigin.description() + "."));
            } else if (argumentOrigin.token() != receiverOrigin.token()) {
                Zeron.resolutionError(new ResolutionError(DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                        call.name, "A mutable scoped container accepts only a same-origin value; "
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
        return declaration != null && declaration.typeParameters().stream()
                .anyMatch(parameter -> parameter.admitsScopedArguments());
    }

    void checkProperty(final Expr.Property property) {
        if (context.frame.scopedBlockReceiver && isReceiver(property.receiver)) {
            Zeron.resolutionError(new ResolutionError(DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                    property.name, "A scoped block receiver cannot read field or property '"
                            + property.name.lexeme() + "'; only scoped members are callable."));
        }
        if (isSealed(property.receiver)) {
            Zeron.resolutionError(new ResolutionError(DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                    property.name, "A scoped value cannot read field or property '"
                            + property.name.lexeme() + "'."));
        }
    }

    private static FunctionDescriptor resolvedDescriptor(final Expr.MemberCall call) {
        if (call.resolvedDescriptor() != null) return call.resolvedDescriptor();
        if (call.resolvedSourceMethod() != null) return call.resolvedSourceMethod().typeDescriptor();
        if (call.resolvedContractMethod() != null) return call.resolvedContractMethod().typeDescriptor();
        if (call.resolvedExtensionMethod() != null) return call.resolvedExtensionMethod().typeDescriptor();
        return null;
    }

    private static boolean isMutableView(final TypeDescriptor type) {
        var base = type;
        if (base instanceof NullableDescriptor nullable) base = nullable.baseType();
        return base instanceof ReferenceDescriptor;
    }
}
