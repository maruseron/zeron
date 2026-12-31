package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.domain.BindingMutability;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.ParameterMode;
import com.maruseron.zeron.domain.ResolutionError;
import com.maruseron.zeron.domain.SymbolTable;
import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.scan.TokenType;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;

/// Tracks ZEP-0222 binding affinity. Affinity is a source-level binding mode: a `once` binding may be
/// consumed at most once on any execution path. The per-declaration moved set lives in
/// {@link FlowState} so branches, loops, and early exits join it like any other flow fact.
///
/// The set is not limited to `once`-declared bindings. A consuming operation marks any movable
/// declaration it consumes, so a plain local passed twice to a `once` parameter is caught too.
final class AffinityFlow {
    private final ResolutionContext context;
    /// Results whose value is affine even though the expression is not a binding, such as a `once`
    /// call result or a conditional joining one. A flow promotion, never a subtype join.
    private final IdentityHashMap<Expr, Boolean> affineResults = new IdentityHashMap<>();
    /// Arguments already consumed by an earlier analysis of the same expression node. Generic
    /// inference may resolve a call more than once; re-checking the identical node is not a second
    /// use of the binding.
    private final IdentityHashMap<Expr, Token> consumedArguments = new IdentityHashMap<>();
    /// Member calls already analyzed. Expected-type resolution can enter the member-call resolver
    /// twice for one node; re-checking the identical node must not consume the receiver again.
    private final IdentityHashMap<Expr.MemberCall, Boolean> checkedMemberCalls = new IdentityHashMap<>();
    private final Deque<CaptureFrame> captures = new ArrayDeque<>();
    private IdentityHashMap<Token, String> visibleOuter = new IdentityHashMap<>();
    private IdentityHashMap<Token, String> visibleBorrowed = new IdentityHashMap<>();
    private IdentityHashMap<Token, String> visibleCallScoped = new IdentityHashMap<>();
    /// ZEP-0236: lambdas that capture a borrowed value or a call-scoped closure. Such a closure
    /// may be invoked during the call, but cannot outlive it.
    private final IdentityHashMap<Token, Boolean> callScopedLambdas = new IdentityHashMap<>();

    private static final class CaptureFrame {
        final Token where;
        final IdentityHashMap<Token, String> enclosing;
        final IdentityHashMap<Token, String> enclosingBorrowed;
        final IdentityHashMap<Token, String> enclosingCallScoped;
        final LinkedHashSet<Token> used = new LinkedHashSet<>();
        final LinkedHashSet<Token> usedBorrowed = new LinkedHashSet<>();
        final LinkedHashSet<Token> usedCallScoped = new LinkedHashSet<>();

        CaptureFrame(
                final Token where,
                final IdentityHashMap<Token, String> enclosing,
                final IdentityHashMap<Token, String> enclosingBorrowed,
                final IdentityHashMap<Token, String> enclosingCallScoped) {
            this.where = where;
            this.enclosing = enclosing;
            this.enclosingBorrowed = enclosingBorrowed;
            this.enclosingCallScoped = enclosingCallScoped;
        }
    }

    AffinityFlow(final ResolutionContext context) {
        this.context = context;
    }

    /// A `once` parameter starts affine and unconsumed.
    void bindParameter(final Token parameter, final String name) {
        if (parameter == null) return;
        context.frame.flowState.markAffine(parameter, context.frame.loopDepth);
    }

    /// The receiver of a consuming or borrowing method is affine for the body's duration. `this`
    /// starts unconsumed: the caller consumed its binding, so the callee may forward it once.
    void bindReceiver(final Token receiver) {
        if (receiver == null) return;
        context.frame.flowState.markAffine(receiver, 0);
    }

    /// ZEP-0236: a `borrow` parameter is lent for the call. It may be observed and used through
    /// ordinary or `borrow` members, but cannot escape, be consumed, or be stored.
    void bindBorrowedParameter(final Token parameter) {
        if (parameter == null) return;
        context.frame.flowState.markBorrowed(parameter);
    }

    void enterLambda(final Token where) {
        final var enclosing = visibleOuter;
        final var enclosingBorrowed = visibleBorrowed;
        final var enclosingCallScoped = visibleCallScoped;
        final var frame = new CaptureFrame(where, enclosing, enclosingBorrowed, enclosingCallScoped);
        visibleOuter = new IdentityHashMap<>(enclosing);
        visibleBorrowed = new IdentityHashMap<>(enclosingBorrowed);
        visibleCallScoped = new IdentityHashMap<>(enclosingCallScoped);
        for (final var entry : context.frame.flowState.affineDeclarations().entrySet()) {
            visibleOuter.put(entry.getKey(), "'once' binding");
        }
        for (final var entry : context.frame.flowState.borrowedDeclarations().entrySet()) {
            visibleBorrowed.put(entry.getKey(), "'borrow' binding");
        }
        for (final var entry : context.frame.flowState.callScopedDeclarations().entrySet()) {
            visibleCallScoped.put(entry.getKey(), "call-scoped closure");
        }
        captures.push(frame);
    }

    void exitLambda() {
        if (captures.isEmpty()) return;
        final var frame = captures.pop();
        try {
            for (final var declaration : frame.used) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_ONCE_VALUE_USE,
                        frame.where,
                        "A 'once' value cannot be captured by a lambda; the closure could "
                                + "consume it more than once."));
            }
            if (!frame.usedBorrowed.isEmpty() || !frame.usedCallScoped.isEmpty()) {
                callScopedLambdas.put(frame.where, Boolean.TRUE);
            }
        } finally {
            visibleOuter = frame.enclosing;
            visibleBorrowed = frame.enclosingBorrowed;
            visibleCallScoped = frame.enclosingCallScoped;
        }
    }

    /// Records a variable reference so a lambda that captures an affine binding is reported when the
    /// lambda ends, while a capture of a borrowed value marks the lambda call-scoped.
    void reference(final Expr.Variable variable) {
        if (captures.isEmpty()) return;
        final var declaration = declarationOf(variable);
        if (declaration == null) return;
        if (visibleOuter.containsKey(declaration)) {
            captures.peek().used.add(declaration);
        } else if (visibleBorrowed.containsKey(declaration)) {
            captures.peek().usedBorrowed.add(declaration);
        } else if (visibleCallScoped.containsKey(declaration)) {
            captures.peek().usedCallScoped.add(declaration);
        }
    }

    boolean isBorrowed(final Expr expression) {
        final var declaration = declarationOf(expression);
        return declaration != null && context.frame.flowState.isBorrowed(declaration);
    }

    boolean isCallScoped(final Expr expression) {
        if (expression == null) return false;
        if (expression instanceof Expr.Lambda lambda && callScopedLambdas.containsKey(lambda.arrow)) {
            return true;
        }
        final var declaration = declarationOf(expression);
        if (declaration != null && context.frame.flowState.isCallScoped(declaration)) return true;
        return switch (expression) {
            case Expr.Grouping grouping -> isCallScoped(grouping.expression);
            case Expr.Cast cast -> isCallScoped(cast.value);
            case Expr.Unsafe unsafe -> isCallScoped(unsafe.expression);
            case Expr.ValueBlock block -> isCallScoped(block.value);
            default -> false;
        };
    }

    /// Whether the expression yields an affine value: an affine binding, a `once` call result, or a
    /// conditional that joins one.
    boolean isAffine(final Expr expression) {
        if (expression == null) return false;
        final var declaration = declarationOf(expression);
        if (declaration != null) return context.frame.flowState.isAffine(declaration);
        if (affineResults.containsKey(expression)) return true;
        return switch (expression) {
            case Expr.Grouping grouping -> isAffine(grouping.expression);
            case Expr.Cast cast -> isAffine(cast.value);
            case Expr.Unsafe unsafe -> isAffine(unsafe.expression);
            case Expr.ValueBlock block -> isAffine(block.value);
            case Expr.MemberCall call -> onceResult(resolvedDescriptor(call));
            case Expr.Call call -> onceResult(callDescriptor(call));
            case Expr.Invoke invoke -> onceResult(invoke.resolvedDescriptor());
            default -> false;
        };
    }

    private static FunctionDescriptor callDescriptor(final Expr.Call call) {
        if (call.specializedFunctionType() != null) return call.specializedFunctionType();
        final var declaration = call.resolvedFunctionDeclaration();
        if (declaration != null) return declaration.typeDescriptor();
        return call.genericFunctionType();
    }

    private static boolean onceResult(final FunctionDescriptor descriptor) {
        return descriptor != null && descriptor.onceResult();
    }

    /// Whether the expression refers to a binding that is affine or already consumed, so no further
    /// use is permitted.
    boolean isUsedUp(final Expr expression) {
        final var declaration = declarationOf(expression);
        if (declaration != null && context.frame.flowState.isConsumed(declaration)) return true;
        return isAffine(expression);
    }

    /// Sealing applies to a value the program may still consume, not to the `this` of the consuming
    /// method that currently owns it: that body must read its own fields to do its work.
    boolean isSealed(final Expr expression) {
        return isUsedUp(expression) && !isReceiver(expression);
    }

    /// A field, property, element, or global is a place but not a movable one: consuming through it
    /// would leave the container holding a used-up value.
    private boolean isNonMovablePlace(final Expr expression) {
        return switch (expression) {
            case null -> false;
            case Expr.Property ignored -> true;
            case Expr.Index ignored -> true;
            case Expr.Variable variable ->
                variable.implicitFieldReceiver() != null
                        || variable.name.type() == TokenType.THIS
                        || resolvesToGlobal(variable.name);
            case Expr.Grouping grouping -> isNonMovablePlace(grouping.expression);
            case Expr.Cast cast -> isNonMovablePlace(cast.value);
            case Expr.Unsafe unsafe -> isNonMovablePlace(unsafe.expression);
            default -> false;
        };
    }

    private boolean resolvesToGlobal(final Token name) {
        if (!context.symbols.containsSymbol(name)) return false;
        final var binding = context.symbols.getSymbol(name);
        return binding != null && binding.lvt() == SymbolTable.GLOBAL;
    }

    private static boolean isReceiver(final Expr expression) {
        return expression instanceof Expr.Variable variable
                && (variable.name.type() == TokenType.THIS
                        || variable.name.lexeme().equals("this"));
    }

    /// The declaration a movable place refers to, or null when the expression is not a movable
    /// local, parameter, or receiver.
    private Token declarationOf(final Expr expression) {
        return switch (expression) {
            case null -> null;
            case Expr.Variable variable -> {
                if (variable.implicitFieldReceiver() != null) yield null;
                final var target = context.referenceTargets.get(variable.name);
                if (target != null) yield target;
                if (context.symbols.containsSymbol(variable.name)) {
                    yield movableSymbol(variable.name);
                }
                if (context.symbols.containsAnySymbol(variable.name)) {
                    yield movableSymbol(variable.name);
                }
                yield null;
            }
            case Expr.Grouping grouping -> declarationOf(grouping.expression);
            case Expr.Cast cast -> declarationOf(cast.value);
            case Expr.Unsafe unsafe -> declarationOf(unsafe.expression);
            case Expr.ValueBlock block -> declarationOf(block.value);
            default -> null;
        };
    }

    private Token movableSymbol(final Token name) {
        final var binding = context.symbols.containsSymbol(name)
                ? context.symbols.getSymbol(name)
                : context.symbols.getAnySymbol(name);
        if (binding == null || binding.lvt() == SymbolTable.GLOBAL) return null;
        return binding.name();
    }

    /// Marks the single permitted consumption of the expression's binding.
    void consume(final Expr expression, final Token where, final String operation) {
        if (expression == null || !context.frame.flowState.isReachable()) return;
        final var declaration = declarationOf(expression);
        if (declaration == null) {
            if (isNonMovablePlace(expression)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_ONCE_VALUE_USE,
                        where,
                        "A 'once' value can only be consumed on a movable local or parameter; this "
                                + "value is not movable."));
            }
            return;
        }
        final var name = declaration.lexeme();
        if (context.frame.flowState.isConsumed(declaration) && consumedArguments.get(expression) == declaration) return;
        if (context.frame.flowState.isConsumed(declaration)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_ONCE_VALUE_USE,
                    where,
                    "A 'once' value was already consumed; '" + name + "' cannot be passed to " + operation
                            + " again."));
            return;
        }
        final var declarationDepth = context.frame.flowState.affineLoopDepth(declaration);
        if (declarationDepth >= 0 && declarationDepth < context.frame.loopDepth) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_ONCE_VALUE_USE,
                    where,
                    "Cannot consume a 'once' value inside a loop; it cannot be reinitialized between "
                            + "iterations."));
            return;
        }
        context.frame.flowState.markConsumed(declaration);
        consumedArguments.put(expression, declaration);
    }

    /// A binding declared inside a loop is fresh on each iteration, so a consumption recorded by the
    /// previous analysis of the same body does not carry over.
    void redeclare(final Token declaration) {
        context.frame.flowState.clearConsumed(declaration);
    }

    /// A binding initialized from an affine value becomes affine, and the source binding is moved.
    void initializeLocal(
            final Token local, final Expr initializer, final BindingMutability mutability, final boolean global) {
        context.frame.flowState.clearConsumed(local);
        if (initializer != null && isCallScoped(initializer)) {
            if (global) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_ONCE_VALUE_USE,
                        local,
                        "A lambda that captures a borrowed value is call-scoped and cannot " + "outlive the call."));
                return;
            }
            context.frame.flowState.markCallScoped(local);
            return;
        }
        if (initializer != null && isBorrowed(initializer)) {
            if (global) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_ONCE_VALUE_USE,
                        local,
                        "A 'borrow' parameter cannot be stored, returned, or used as an " + "effect payload."));
                return;
            }
            context.frame.flowState.markBorrowed(local);
            return;
        }
        if (initializer == null || !isAffine(initializer)) return;
        if (global) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_ONCE_VALUE_USE, local, "A 'once' value cannot be stored in a global."));
            return;
        }
        if (mutability.isReassignable()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                    local,
                    "A 'once' value can initialize only an immutable 'let' binding."));
        }
        final var source = declarationOf(initializer);
        if (source != null) {
            if (context.frame.flowState.isConsumed(source)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_ONCE_VALUE_USE,
                        local,
                        "'" + source.lexeme() + "' was already consumed and cannot be moved again."));
            } else {
                final var declarationDepth = context.frame.flowState.affineLoopDepth(source);
                if (declarationDepth >= 0 && declarationDepth < context.frame.loopDepth) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_ONCE_VALUE_USE,
                            local,
                            "Cannot consume a 'once' value inside a loop; it cannot be "
                                    + "reinitialized between iterations."));
                } else {
                    context.frame.flowState.markConsumed(source);
                }
            }
        }
        context.frame.flowState.markAffine(local, context.frame.loopDepth);
    }

    void checkArgument(final Expr argument, final boolean onceParameter, final Token where) {
        checkArgument(argument, onceParameter ? ParameterMode.ONCE : ParameterMode.ORDINARY, where);
    }

    void checkArgument(final Expr argument, final ParameterMode mode, final Token where) {
        if (argument == null) return;
        final var declaration = declarationOf(argument);
        if (declaration != null
                && context.frame.flowState.isConsumed(declaration)
                && consumedArguments.get(argument) != declaration) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_ONCE_VALUE_USE,
                    where,
                    mode == ParameterMode.BORROW
                            ? "The 'once' value '" + declaration.lexeme()
                                    + "' was already consumed and cannot be borrowed."
                            : "A 'once' value was already consumed; '" + declaration.lexeme()
                                    + "' cannot be used again."));
            return;
        }
        if (mode == ParameterMode.BORROW) {
            // Lending observes the binding without consuming or storing it. Passing it on to
            // another borrow parameter is legal; the sealing checks inside the callee still apply.
            return;
        }
        if (isBorrowed(argument)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_ONCE_VALUE_USE,
                    where,
                    mode == ParameterMode.ONCE
                            ? "A 'borrow' parameter cannot be passed to a 'once' parameter."
                            : "A 'borrow' parameter cannot be passed to an ordinary parameter."));
            return;
        }
        if (isCallScoped(argument)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_ONCE_VALUE_USE,
                    where,
                    "A lambda that captures a borrowed value is call-scoped and cannot outlive the call."));
            return;
        }
        if (mode == ParameterMode.ONCE) {
            consume(argument, where, "a 'once' parameter");
            return;
        }
        if (isAffine(argument)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_ONCE_VALUE_USE,
                    where,
                    "Cannot use a 'once' value as an ordinary argument; pass it to a 'once' parameter "
                            + "or call a 'borrow' member."));
        }
    }

    void checkArguments(final Token where, final List<Expr> arguments, final FunctionDescriptor descriptor) {
        checkArguments(where, arguments, descriptor, 0);
    }

    /// @param offset descriptor positions consumed by the receiver, so an extension method's first
    ///               parameter is not compared with its first argument.
    void checkArguments(
            final Token where, final List<Expr> arguments, final FunctionDescriptor descriptor, final int offset) {
        if (descriptor == null) return;
        for (int index = 0; index < arguments.size() && index + offset < descriptor.arity(); index++) {
            final var parameterIndex = index + offset;
            final var declared = descriptor.parameterMode(parameterIndex);
            final var mode = declared == ParameterMode.BORROW
                    ? ParameterMode.BORROW
                    : descriptor.isOnceParameter(parameterIndex)
                                    || ContainerQualifiers.isOnce(
                                            descriptor.parameters().get(parameterIndex))
                            ? ParameterMode.ONCE
                            : ParameterMode.ORDINARY;
            checkArgument(arguments.get(index), mode, where);
        }
    }

    void checkMemberCall(final Expr.MemberCall call) {
        if (checkedMemberCalls.put(call, Boolean.TRUE) != null) return;
        final var receiver = declarationOf(call.receiver);
        if (receiver != null && context.frame.flowState.isConsumed(receiver)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_ONCE_VALUE_USE,
                    call.name,
                    "A 'once' value was already consumed; '" + receiver.lexeme() + "' cannot be used again."));
            return;
        }
        final var descriptor = resolvedDescriptor(call);
        // An extension method carries its receiver as the first invocation parameter.
        final var extension = call.resolvedExtensionMethod() != null;
        final var applied = ContainerQualifiers.applied(call.receiver.getType());
        // A member that returns the element on an affine container is the consuming view: it
        // transfers the element, and the element stays at-most-once. ZEP-0237 makes the lookup per
        // declared position, so `get` on a map reads the affinity of the value position. The
        // affinity may come from the position or from an affine binding of a plain application.
        final var elementPosition = applied != null ? ContainerQualifiers.elementPosition(context, applied, call) : -1;
        final var affineReceiverView = applied != null
                && elementPosition >= 0
                && (applied.isOnceAt(elementPosition) || isAffine(call.receiver));
        // A resolved call-site descriptor can be a rebuilt copy; the source method keeps the
        // declaration's receiver mode.
        final var sourceDescriptor = call.resolvedSourceMethod() != null
                ? call.resolvedSourceMethod().typeDescriptor()
                : null;
        final var consumesReceiver =
                descriptor != null && (extension ? descriptor.isOnceParameter(0) : descriptor.onceReceiver())
                        || sourceDescriptor != null
                                && (extension ? sourceDescriptor.isOnceParameter(0) : sourceDescriptor.onceReceiver())
                        || affineReceiverView;
        final var borrowsReceiver = descriptor != null && descriptor.borrowReceiver()
                || sourceDescriptor != null && sourceDescriptor.borrowReceiver();
        if (isBorrowed(call.receiver) && consumesReceiver) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_ONCE_VALUE_USE,
                    call.name,
                    "A 'borrow' parameter cannot be consumed; '" + call.name.lexeme() + "' consumes its receiver."));
        }
        final var sealed = isSealed(call.receiver);
        if (sealed && !consumesReceiver && !borrowsReceiver) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_ONCE_VALUE_USE,
                    call.name,
                    "A 'once' value can only be used through 'once' or 'borrow' members; '" + call.name.lexeme()
                            + "' is neither."));
        }
        final var introduction = introduceAffineContainer(call);
        if (descriptor != null) {
            if (!introduction) {
                checkArguments(call.name, call.arguments, descriptor, extension ? 1 : 0);
            }
            if (descriptor.onceResult()) affineResults.put(call, Boolean.TRUE);
        }
        if (affineReceiverView) {
            affineResults.put(call, Boolean.TRUE);
        }
        if (consumesReceiver) consume(call.receiver, call.name, "a 'once' member");
    }

    /// Introduction: constructing an admitted affine container consumes an affine element and
    /// yields an affine container. The store into the container transfers the element; it is not a
    /// plain reuse of an ordinary value.
    private boolean introduceAffineContainer(final Expr.MemberCall call) {
        if (call.resolvedClassName() == null) return false;
        final var declaration = context.classes.get(call.resolvedClassName());
        if (declaration == null
                || declaration.typeParameters().stream().noneMatch(parameter -> parameter.admitsOnceArguments()))
            return false;
        var introduced = false;
        for (final var argument : call.arguments) {
            if (isBorrowed(argument)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_ONCE_VALUE_USE,
                        call.name,
                        "A 'borrow' parameter cannot be stored, returned, or used as an " + "effect payload."));
                continue;
            }
            if (isCallScoped(argument)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_ONCE_VALUE_USE,
                        call.name,
                        "A lambda that captures a borrowed value is call-scoped and cannot " + "outlive the call."));
                continue;
            }
            if (!isAffine(argument)) continue;
            consume(argument, call.name, "an admitted 'once' container");
            introduced = true;
        }
        if (introduced) affineResults.put(call, Boolean.TRUE);
        return true;
    }

    void checkProperty(final Expr.Property property) {
        if (property.borrowReceiverProperty()) return;
        if (isSealed(property.receiver)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_ONCE_VALUE_USE,
                    property.name,
                    "A 'once' value cannot read field or property '" + property.name.lexeme() + "'."));
        }
    }

    void checkReturn(final Expr value, final Token where) {
        if (value == null) return;
        final var constructorOwner = context.frame.constructorFreshnessOwner;
        if (constructorOwner != null
                && context.frame.callableReceivers.isEmpty()
                && !isFreshConstructionRoot(value, constructorOwner)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_ONCE_VALUE_USE,
                    where,
                    "A 'once' constructor must return a fresh instance of '" + constructorOwner
                            + "' rooted in construction or delegation."));
            return;
        }
        if (isBorrowed(value)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_ONCE_VALUE_USE,
                    where,
                    "A 'borrow' parameter cannot be returned through an ordinary or 'once' result."));
            return;
        }
        if (isCallScoped(value)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_ONCE_VALUE_USE,
                    where,
                    "A lambda that captures a borrowed value is call-scoped and cannot outlive the call."));
            return;
        }
        if (!isUsedUp(value)) return;
        if (!context.frame.onceReturnAllowed) {
            // An affine container is the transfer form: its result type carries the element
            // affinity, so an ordinary result type is still safe.
            if (ContainerQualifiers.isOnce(context.frame.expectedReturnTypes.peek())) {
                consume(value, where, "an admitted 'once' container");
                return;
            }
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_ONCE_VALUE_USE,
                    where,
                    "A 'once' value cannot leave through an ordinary result; declare the result 'once'."));
            return;
        }
        consume(value, where, "a 'once' result");
    }

    void rejectStore(final Expr value, final Token where, final String destination) {
        if (isBorrowed(value)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_ONCE_VALUE_USE,
                    where,
                    "A 'borrow' parameter cannot be stored, returned, or used as an effect payload."));
            return;
        }
        if (isCallScoped(value)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_ONCE_VALUE_USE,
                    where,
                    "A lambda that captures a borrowed value is call-scoped and cannot outlive the call."));
            return;
        }
        if (isUsedUp(value)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_ONCE_VALUE_USE,
                    where,
                    "A 'once' value cannot be stored in " + destination + "."));
        }
    }

    void rejectIndexing(final Expr value, final Token where) {
        if (isSealed(value)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_ONCE_VALUE_USE,
                    where,
                    "A 'once' value cannot be indexed; its elements would escape the binding."));
        }
    }

    void rejectIteration(final Expr iterable, final Token where) {
        if (isSealed(iterable)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_ONCE_VALUE_USE,
                    where,
                    "A 'once' value cannot be iterated or ranged over; its elements would escape the " + "binding."));
        }
    }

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
            if (isBorrowed(argument)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_ONCE_VALUE_USE,
                        where,
                        "A 'borrow' parameter cannot be stored, returned, or used as an " + "effect payload."));
            } else if (isCallScoped(argument)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_ONCE_VALUE_USE,
                        where,
                        "A lambda that captures a borrowed value is call-scoped and cannot outlive " + "the call."));
            } else if (isAffine(argument)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_ONCE_VALUE_USE,
                        where,
                        "A 'once' value cannot be raised as an effect payload; the handler would own it "
                                + "as well."));
            }
        }
    }

    /// Promotes an `if`/`match` result to affine when any contributing branch produces an affine
    /// value. This is a flow promotion, not a type join: at-most-once is a restriction, so the
    /// promoted result is safe and a plain branch does not make the value reusable.
    void joinBranchResults(final Expr result, final Expr... branches) {
        for (final var branch : branches) {
            if (isAffine(branch)) {
                affineResults.put(result, Boolean.TRUE);
                return;
            }
        }
    }

    /// ZEP-0252: whether a named constructor result is rooted in construction or delegation of its
    /// declaring class. A conditional result is rooted only when every branch is rooted.
    private static boolean isFreshConstructionRoot(final Expr value, final String ownerName) {
        if (value == null) return false;
        return switch (value) {
            case Expr.Grouping grouping -> isFreshConstructionRoot(grouping.expression, ownerName);
            case Expr.Cast cast -> isFreshConstructionRoot(cast.value, ownerName);
            case Expr.Unsafe unsafe -> isFreshConstructionRoot(unsafe.expression, ownerName);
            case Expr.ValueBlock block -> isFreshConstructionRoot(block.value, ownerName);
            case Expr.If condition ->
                isFreshConstructionRoot(condition.thenExpr, ownerName)
                        && isFreshConstructionRoot(condition.elseExpr, ownerName);
            case Expr.Match match -> {
                final var producingArms = new ArrayList<Expr>();
                for (final var arm : match.arms) producingArms.add(arm.expression());
                for (final var arm : match.effectArms) {
                    if (arm.resumeBinding() == null) producingArms.add(arm.expression());
                }
                yield !producingArms.isEmpty()
                        && producingArms.stream()
                                .allMatch(armExpression -> isFreshConstructionRoot(armExpression, ownerName));
            }
            case Expr.MemberCall call -> ownerName.equals(call.resolvedClassName());
            default -> false;
        };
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
}
