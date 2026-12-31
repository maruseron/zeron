package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.domain.ArrayDescriptor;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.GenericDescriptor;
import com.maruseron.zeron.domain.InferDescriptor;
import com.maruseron.zeron.domain.NullableDescriptor;
import com.maruseron.zeron.domain.ReferenceDescriptor;
import com.maruseron.zeron.domain.ResolutionError;
import com.maruseron.zeron.domain.StringDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeParameterDescriptor;
import com.maruseron.zeron.domain.TypeSubstitution;
import com.maruseron.zeron.scan.Token;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

final class LambdaConstraintCollector {
    record Result(List<TypeDescriptor> parameterTypes, List<TypeParameterDescriptor> typeParameters) {}

    private static final AtomicInteger SCOPES = new AtomicInteger();

    private final ResolutionContext context;
    private final Expr.Lambda lambda;
    private final int scopeId;
    /// Constraint nodes: the lambda's parameters first, then a fresh node per invoked result and
    /// per unknown argument position of an invoked parameter.
    private final ArrayList<TypeParameterDescriptor> provisionalParameters;
    private final List<Integer> parents = new ArrayList<>();
    private final Map<String, Integer> parameterIndices = new HashMap<>();
    private final Map<TypeParameterDescriptor, Integer> nodeIndices = new HashMap<>();
    private final Map<Integer, List<TypeDescriptor>> bounds = new HashMap<>();
    private final Map<Integer, TypeDescriptor> concreteTypes = new HashMap<>();
    /// Inferred function shapes for invoked lambda parameters, keyed by the parameter's root.
    private final Map<Integer, FunctionDescriptor> callableShapes = new HashMap<>();
    private final Set<Integer> generalized = new HashSet<>();

    private LambdaConstraintCollector(final ResolutionContext context, final Expr.Lambda lambda) {
        this.context = context;
        this.lambda = lambda;
        this.scopeId = SCOPES.incrementAndGet();
        this.provisionalParameters = new ArrayList<>(lambda.params.size());
        for (final var parameter : lambda.params) {
            parameterIndices.put(parameter.lexeme(), addNode("LambdaT" + provisionalParameters.size()));
        }
    }

    private int addNode(final String name) {
        final var parameter = new TypeParameterDescriptor(scopeId, name);
        provisionalParameters.add(parameter);
        nodeIndices.put(parameter, provisionalParameters.size() - 1);
        parents.add(provisionalParameters.size() - 1);
        return provisionalParameters.size() - 1;
    }

    /// Records the function shape of a parameter that the body invokes (ZEP-0228).
    ///
    /// The shape's parameters are the argument types, using the caller's constraint nodes where an
    /// argument is itself a lambda parameter, and its result is a fresh node so later operators,
    /// members, and callees can constrain it.
    private void inferCallableParameter(final Expr.Call call) {
        final var calleeIndex = parameterIndices.getOrDefault(call.callee.lexeme(), -1);
        if (calleeIndex < 0) return;
        final var calleeRoot = root(calleeIndex);
        final var argumentTypes = new ArrayList<TypeDescriptor>(call.arguments.size());
        for (final var argument : call.arguments) {
            final var known = inferKnownType(argument);
            argumentTypes.add(known != null ? known : provisionalParameters.get(freshNode()));
        }
        final var resultType = provisionalParameters.get(freshNode());
        final var shape = (FunctionDescriptor) TypeDescriptor.functionOf(
                call.callee.lexeme(), resultType, argumentTypes.toArray(TypeDescriptor[]::new));
        final var existing = callableShapes.get(calleeRoot);
        if (existing == null) {
            callableShapes.put(calleeRoot, shape);
        } else {
            // A second invocation must have the same arity and unify its argument and result types
            // with the first.
            if (existing.arity() != shape.arity()) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.TYPE_INFERENCE_FAILURE,
                        call.callee,
                        "Lambda binding '" + call.callee.lexeme()
                                + "' is invoked at two arities; annotate its function type."));
                return;
            }
            for (int index = 0; index < shape.arity(); index++) {
                unifyNodes(existing.parameters().get(index), shape.parameters().get(index));
            }
            unifyNodes(existing.returnType(), shape.returnType());
        }
        // The parameter's own binder is replaced by the shape in the scheme's parameter list, so
        // generalizing it would leave a binder no argument can supply. Only the shape's nodes are
        // generalizable: the argument nodes it mentions and its fresh result node.
        markReferencedNodes(shape);
    }

    private void unifyNodes(final TypeDescriptor left, final TypeDescriptor right) {
        final var leftIndex = nodeIndex(left);
        final var rightIndex = nodeIndex(right);
        if (leftIndex >= 0 && rightIndex >= 0) {
            union(leftIndex, rightIndex);
        } else if (leftIndex >= 0) {
            concreteTypes.putIfAbsent(root(leftIndex), right);
        } else if (rightIndex >= 0) {
            concreteTypes.putIfAbsent(root(rightIndex), left);
        }
    }

    private int nodeIndex(final TypeDescriptor type) {
        return type instanceof TypeParameterDescriptor parameter ? nodeIndices.getOrDefault(parameter, -1) : -1;
    }

    private void markReferencedNodes(final TypeDescriptor type) {
        for (int index = 0; index < provisionalParameters.size(); index++) {
            if (containsTypeParameter(type, provisionalParameters.get(index))) {
                generalized.add(root(index));
            }
        }
    }

    private int freshNode() {
        return addNode("LambdaR" + provisionalParameters.size());
    }

    static Result collect(final ResolutionContext context, final Expr.Lambda lambda) {
        final var collector = new LambdaConstraintCollector(context, lambda);
        collector.scan(lambda.body);
        if (collector.generalized.isEmpty() && collector.concreteTypes.isEmpty()) return null;

        final var scope = collector.provisionalParameters.getFirst().scopeId();
        final var rootIndices = new LinkedHashSet<Integer>();
        for (final var index : collector.generalized) rootIndices.add(collector.root(index));
        for (final var index : collector.concreteTypes.keySet()) rootIndices.add(collector.root(index));
        final var initialRootCount = rootIndices.size();

        final var provisionalToCanonical = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        for (int index = 0; index < collector.parents.size(); index++) {
            if (rootIndices.contains(collector.root(index))) {
                provisionalToCanonical.put(
                        collector.provisionalParameters.get(index),
                        collector.provisionalParameters.get(collector.root(index)));
            }
        }

        final var canonicalBounds = new LinkedHashMap<Integer, LinkedHashSet<TypeDescriptor>>();
        for (int index = 0; index < collector.parents.size(); index++) {
            final var root = collector.root(index);
            if (!rootIndices.contains(root)) continue;
            final var destination = canonicalBounds.computeIfAbsent(root, _ -> new LinkedHashSet<>());
            for (final var bound : collector.bounds.getOrDefault(index, List.of())) {
                destination.add(TypeSubstitution.substitute(bound, provisionalToCanonical));
            }
        }
        for (final var boundsForParameter : canonicalBounds.values()) {
            for (final var bound : boundsForParameter) {
                for (int index = 0; index < collector.provisionalParameters.size(); index++) {
                    if (collector.containsTypeParameter(bound, collector.provisionalParameters.get(index))) {
                        rootIndices.add(collector.root(index));
                    }
                }
            }
        }
        if (rootIndices.size() != initialRootCount) {
            return collectWithReferencedParameters(collector, rootIndices, canonicalBounds);
        }

        final var typeParameters = new ArrayList<TypeParameterDescriptor>(rootIndices.size());
        final var canonicalToFinal = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        for (final var root : rootIndices) {
            if (collector.concreteTypes.containsKey(root)) continue;
            final var canonical = collector.provisionalParameters.get(root);
            final var parameter = new TypeParameterDescriptor(
                    scope, canonical.name(), List.copyOf(canonicalBounds.getOrDefault(root, new LinkedHashSet<>())));
            typeParameters.add(parameter);
            canonicalToFinal.put(canonical, parameter);
        }

        // Only the lambda's own parameters form the parameter list; fresh callable nodes are
        // generalizable binders, not parameters.
        final var parameters = new ArrayList<TypeDescriptor>(collector.lambda.params.size());
        for (int index = 0; index < collector.lambda.params.size(); index++) {
            final var root = collector.root(index);
            final var concrete = collector.concreteTypes.get(root);
            final var shape = collector.callableShapes.get(root);
            final var canonical = collector.provisionalParameters.get(root);
            parameters.add(
                    concrete != null
                            ? concrete
                            : shape != null
                                    ? TypeSubstitution.substitute(shape, canonicalToFinal)
                                    : rootIndices.contains(root)
                                            ? canonicalToFinal.get(canonical)
                                            : TypeDescriptor.ofInfer());
        }
        return new Result(List.copyOf(parameters), List.copyOf(typeParameters));
    }

    private static Result collectWithReferencedParameters(
            final LambdaConstraintCollector collector,
            final LinkedHashSet<Integer> rootIndices,
            final LinkedHashMap<Integer, LinkedHashSet<TypeDescriptor>> canonicalBounds) {
        final var scope = collector.provisionalParameters.getFirst().scopeId();
        final var provisionalToCanonical = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        for (int index = 0; index < collector.parents.size(); index++) {
            final var root = collector.root(index);
            if (rootIndices.contains(root)) {
                provisionalToCanonical.put(
                        collector.provisionalParameters.get(index), collector.provisionalParameters.get(root));
            }
        }
        final var expandedBounds = new LinkedHashMap<Integer, LinkedHashSet<TypeDescriptor>>();
        for (final var root : rootIndices) {
            final var destination = expandedBounds.computeIfAbsent(root, _ -> new LinkedHashSet<>());
            for (final var bound : canonicalBounds.getOrDefault(root, new LinkedHashSet<>())) {
                destination.add(TypeSubstitution.substitute(bound, provisionalToCanonical));
            }
        }
        final var typeParameters = new ArrayList<TypeParameterDescriptor>(rootIndices.size());
        final var canonicalToFinal = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        for (final var root : rootIndices) {
            final var canonical = collector.provisionalParameters.get(root);
            final var parameter = new TypeParameterDescriptor(
                    scope, canonical.name(), List.copyOf(expandedBounds.getOrDefault(root, new LinkedHashSet<>())));
            typeParameters.add(parameter);
            canonicalToFinal.put(canonical, parameter);
        }
        final var parameters = new ArrayList<TypeDescriptor>(collector.lambda.params.size());
        for (int index = 0; index < collector.lambda.params.size(); index++) {
            final var root = collector.root(index);
            final var shape = collector.callableShapes.get(root);
            parameters.add(
                    shape != null
                            ? TypeSubstitution.substitute(shape, canonicalToFinal)
                            : rootIndices.contains(root)
                                    ? canonicalToFinal.get(collector.provisionalParameters.get(root))
                                    : TypeDescriptor.ofInfer());
        }
        return new Result(List.copyOf(parameters), List.copyOf(typeParameters));
    }

    private void scan(final List<Stmt> statements) {
        for (final var statement : statements) scan(statement);
    }

    private void scan(final Stmt statement) {
        switch (statement) {
            case Stmt.Block block -> scan(block.statements());
            case Stmt.Return returned -> scan(returned.value());
            case Stmt.Expression expression -> scan(expression.expression());
            case Stmt.Var variable -> scan(variable.initializer());
            case Stmt.If conditional -> {
                scan(conditional.condition());
                scan(conditional.thenBranch());
                scan(conditional.elseBranch());
            }
            case Stmt.While loop -> {
                scan(loop.condition());
                scan(loop.body());
            }
            case Stmt.For loop -> {
                scan(loop.iterable());
                scan(loop.body());
            }
            case Stmt.Using using -> {
                for (final var resource : using.resources())
                    scan(resource.declaration().initializer());
                scan(using.body());
            }
            default -> {}
        }
    }

    private void scan(final Expr expression) {
        if (expression == null) return;
        switch (expression) {
            case Expr.Spread spread -> scan(spread.expression);
            case Expr.MemberCall call -> {
                final var receiverIndex = lambdaParameter(call.receiver);
                if (receiverIndex >= 0) inferMemberBound(receiverIndex, call);
                scan(call.receiver);
                call.arguments.forEach(this::scan);
            }
            case Expr.Property property -> {
                final var receiverIndex = lambdaParameter(property.receiver);
                if (receiverIndex >= 0) inferPropertyBound(receiverIndex, property);
                scan(property.receiver);
            }
            case Expr.Call call -> {
                inferCallableParameter(call);
                inferCalleeBounds(call);
                call.arguments.forEach(this::scan);
            }
            case Expr.Invoke invoke -> {
                scan(invoke.callee);
                invoke.arguments.forEach(this::scan);
            }
            case Expr.Binary binary -> {
                inferOperatorBound(binary);
                scan(binary.left);
                scan(binary.right);
            }
            case Expr.Logical logical -> {
                scan(logical.left);
                scan(logical.right);
            }
            case Expr.Coalesce coalesce -> {
                scan(coalesce.left);
                scan(coalesce.right);
            }
            case Expr.CoalesceAssignment assignment -> scan(assignment.value);
            case Expr.Assignment assignment -> scan(assignment.value);
            case Expr.PropertyAssignment assignment -> {
                scan(assignment.property);
                scan(assignment.value);
            }
            case Expr.PropertyCompoundAssignment assignment -> {
                scan(assignment.property);
                scan(assignment.value);
            }
            case Expr.ArrayLiteral literal -> literal.elements.forEach(this::scan);
            case Expr.Index index -> {
                scan(index.array);
                scan(index.index);
            }
            case Expr.IndexAssignment assignment -> {
                scan(assignment.array);
                scan(assignment.index);
                scan(assignment.value);
            }
            case Expr.Grouping grouping -> scan(grouping.expression);
            case Expr.ValueBlock block -> {
                scan(block.statements);
                scan(block.value);
            }
            case Expr.Unary unary -> {
                inferUnaryOperatorBound(unary);
                scan(unary.right);
            }
            case Expr.If conditional -> {
                scan(conditional.condition);
                scan(conditional.thenExpr);
                scan(conditional.elseExpr);
            }
            case Expr.Match match -> {
                scan(match.scrutinee);
                for (final var arm : match.arms) {
                    scan(arm.guard());
                    scan(arm.expression());
                }
                for (final var arm : match.effectArms) {
                    scan(arm.guard());
                    scan(arm.expression());
                }
            }
            case Expr.Do doExpression -> scan(doExpression.lowered());
            case Expr.Pipe pipe -> {
                if (pipe.lowered() != null) {
                    scan(pipe.lowered());
                } else {
                    scan(pipe.source);
                    scan(pipe.stage);
                }
            }
            case Expr.Pipeline pipeline -> {
                if (pipeline.isComprehension()) {
                    for (final var clause : pipeline.clauses()) {
                        switch (clause) {
                            case Expr.PipelineClause.Generator generator -> scan(generator.source());
                            case Expr.PipelineClause.Let let -> scan(let.expression());
                            case Expr.PipelineClause.Guard guard -> scan(guard.condition());
                        }
                    }
                    switch (pipeline.result()) {
                        case Expr.PipelineResult.Yield yielded -> scan(yielded.expression());
                        case Expr.PipelineResult.Collect collect -> {
                            scan(collect.expression());
                            scan(collect.sink());
                        }
                    }
                    break;
                }
                scan(pipeline.source);
                for (final var stage : pipeline.stages) {
                    if (!(stage instanceof Expr.PipelineStage.Map)
                            && !(stage instanceof Expr.PipelineStage.FlatMap)
                            && !(stage instanceof Expr.PipelineStage.Filter)
                            && !(stage instanceof Expr.PipelineStage.DropWhile)
                            && !(stage instanceof Expr.PipelineStage.TakeWhile)) {
                        scan(stage.expression());
                    }
                }
            }
            case Expr.Raise perform -> scan(perform.effect);
            case Expr.Unsafe unsafe -> scan(unsafe.expression);
            case Expr.Handle handle -> {
                scan(handle.expression);
                for (final var arm : handle.arms) {
                    scan(arm.guard());
                    scan(arm.expression());
                }
            }
            case Expr.HandlerDispatch dispatch -> {
                for (final var arm : dispatch.arms) {
                    scan(arm.guard());
                    scan(arm.expression());
                }
            }
            case Expr.HandlerLiteral handler -> scan(handler.implementation);
            case Expr.TypeTest test -> scan(test.value);
            case Expr.SumCaseTest test -> scan(test.value);
            case Expr.Cast cast -> scan(cast.value);
            case Expr.AnonymousObject object -> object.initializers().forEach(this::scan);
            case Expr.SuffixedLiteral literal -> scan(literal.factoryCall());
            case Expr.Lambda _, Expr.Variable _, Expr.Literal _ -> {}
            case Expr.PropertyReference reference -> {
                scan(reference.reader());
                scan(reference.callable());
            }
            case Expr.ModelLiteral literal -> literal.assignments.forEach(assignment -> scan(assignment.value()));
            case Expr.PropertyIdReference _ -> {}
        }
    }

    private void inferOperatorBound(final Expr.Binary binary) {
        final var operator = binary.operator.type();
        final var capability = switch (operator) {
            case PLUS -> "zeron.lang.Additive";
            case MINUS -> "zeron.lang.Subtractive";
            case STAR -> "zeron.lang.Multiplicative";
            case SLASH -> "zeron.lang.Divisible";
            case LESS, LESS_EQUAL, GREATER, GREATER_EQUAL -> "zeron.lang.Comparable";
            default -> null;
        };
        if (capability == null) return;
        final var left = lambdaParameter(binary.left);
        final var right = lambdaParameter(binary.right);
        if (left < 0 && right < 0) return;
        if (operator == com.maruseron.zeron.scan.TokenType.PLUS && inferStringConcatenation(binary, left, right))
            return;
        if (left >= 0 && right >= 0) union(left, right);
        final var target = left >= 0 ? left : right;
        final var other = left >= 0 ? binary.right : binary.left;
        final var concrete = inferConcreteOperandType(other);
        if (concrete != null) {
            concreteTypes.putIfAbsent(root(target), concrete);
            return;
        }
        // A numeric literal keeps the aggregate requirement: the literal still needs aggregate
        // construction evidence, and the aggregate already entails the capability.
        final var contractName = isNumericLiteral(other) ? aggregateOperatorContract(operator) : capability;
        addOperatorBound(target, contractName, binary.operator);
    }

    /// `String + T` reads T through `Display`, so a parameter on the right of a `String` operand
    /// infers `Display`. A parameter on the left of a `String` operand is a `String` receiver,
    /// because only a `String` left operand concatenates. Two unresolved operands keep the numeric
    /// reading.
    private boolean inferStringConcatenation(final Expr.Binary binary, final int left, final int right) {
        final var leftKnown = inferKnownType(binary.left);
        if (leftKnown instanceof StringDescriptor && right >= 0) {
            addDisplayBound(right, binary.operator);
            return true;
        }
        if (left >= 0 && inferKnownType(binary.right) instanceof StringDescriptor) {
            concreteTypes.putIfAbsent(root(left), TypeDescriptor.ofString());
            return true;
        }
        return false;
    }

    private void addDisplayBound(final int parameterIndex, final Token where) {
        final var contract = context.contracts.values().stream()
                .filter(candidate -> candidate.name().lexeme().equals("zeron.lang.Display"))
                .findFirst()
                .orElse(null);
        if (contract == null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.STDLIB_PROTOCOL_CONTRACT_UNSATISFIED,
                    where,
                    "The standard zeron.lang.Display contract is not available."));
            return;
        }
        final var index = root(parameterIndex);
        bounds.computeIfAbsent(index, _ -> new ArrayList<>())
                .add(TypeDescriptor.ofName(contract.name().lexeme()));
        generalized.add(index);
    }

    private static String aggregateOperatorContract(final com.maruseron.zeron.scan.TokenType operator) {
        return switch (operator) {
            case SLASH -> "zeron.numeric.Fractional";
            case PLUS, MINUS, STAR -> "zeron.numeric.Numeric";
            default -> "zeron.lang.Comparable";
        };
    }

    private static boolean isNumericLiteral(final Expr expression) {
        final var candidate = expression instanceof Expr.Grouping grouping ? grouping.expression : expression;
        return candidate instanceof Expr.Literal literal
                && (literal.value instanceof Integer
                        || literal.value instanceof Long
                        || literal.value instanceof Double
                        || literal.value instanceof Byte);
    }

    private void inferUnaryOperatorBound(final Expr.Unary unary) {
        if (unary.operator.type() != com.maruseron.zeron.scan.TokenType.MINUS) return;
        final var operand = lambdaParameter(unary.right);
        if (operand < 0) return;
        final var contractName = isNumericLiteral(unary.right) ? "zeron.numeric.Numeric" : "zeron.lang.Negatable";
        addOperatorBound(operand, contractName, unary.operator);
    }

    private void addOperatorBound(final int parameterIndex, final String contractName, final Token where) {
        final var contract = context.contracts.values().stream()
                .filter(candidate -> candidate.name().lexeme().equals(contractName))
                .findFirst()
                .orElse(null);
        if (contract == null || contract.typeParameters().size() != 1) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.STDLIB_PROTOCOL_CONTRACT_UNSATISFIED,
                    where,
                    "The standard " + contractName + " contract is not available."));
            return;
        }
        final var bound = TypeDescriptor.genericOf(
                TypeDescriptor.ofName(contract.name().lexeme()), provisionalParameters.get(root(parameterIndex)));
        bounds.computeIfAbsent(root(parameterIndex), _ -> new ArrayList<>()).add(bound);
        generalized.add(root(parameterIndex));
    }

    private void inferMemberBound(final int parameterIndex, final Expr.MemberCall call) {
        final var candidates = new ArrayList<TypeDescriptor>();
        for (final var contract : context.contracts.values()) {
            for (final var method : contract.methods()) {
                if (!method.name().lexeme().equals(call.name.lexeme())
                        || method.isMutating()
                        || method.typeDescriptor().isGeneric()
                        || !acceptsArity(
                                method.minimumArity(),
                                method.typeDescriptor().arity(),
                                method.variadic(),
                                call.arguments.size())) {
                    continue;
                }
                final var substitutions =
                        inferContractArguments(contract, method.typeDescriptor(), call.arguments, parameterIndex);
                if (substitutions == null) continue;
                candidates.add(appliedContractType(contract, substitutions));
            }
        }
        addUniqueMemberBound(parameterIndex, call.name, candidates);
    }

    private void inferPropertyBound(final int parameterIndex, final Expr.Property property) {
        final var candidates = new ArrayList<TypeDescriptor>();
        for (final var contract : context.contracts.values()) {
            for (final var member : contract.properties()) {
                if (member.name().lexeme().equals(property.name.lexeme())) {
                    candidates.add(defaultContractType(contract, parameterIndex));
                }
            }
        }
        addUniqueMemberBound(parameterIndex, property.name, candidates);
    }

    private Map<TypeParameterDescriptor, TypeDescriptor> inferContractArguments(
            final Stmt.ContractDecl contract,
            final FunctionDescriptor signature,
            final List<Expr> arguments,
            final int receiverIndex) {
        final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        final var contractParameters = new HashSet<>(contract.typeParameters());
        for (int index = 0; index < arguments.size(); index++) {
            final int parameterIndex = Math.min(index, signature.arity() - 1);
            var expected = signature.parameters().get(parameterIndex);
            if (signature.parameters().get(parameterIndex) instanceof ArrayDescriptor array
                    && index >= signature.arity() - 1) {
                expected = array.elementType();
            }
            final var actual = inferKnownType(arguments.get(index));
            if (actual != null && !constrainContractArguments(expected, actual, contractParameters, substitutions)) {
                return null;
            }
        }
        if (contract.typeParameters().size() == 1) {
            substitutions.putIfAbsent(contract.typeParameters().getFirst(), provisionalParameters.get(receiverIndex));
        } else if (contract.typeParameters().stream().anyMatch(parameter -> !substitutions.containsKey(parameter))) {
            return null;
        }
        return substitutions;
    }

    /// A concrete capture or local fixes the operator's receiver type. Literals are deliberately
    /// excluded: they remain context-typed so `value -> value + 1` can stay polymorphic over
    /// `Numeric<T>`.
    private TypeDescriptor inferConcreteOperandType(final Expr expression) {
        if (expression instanceof Expr.Grouping grouping) {
            return inferConcreteOperandType(grouping.expression);
        }
        if (!(expression instanceof Expr.Variable variable)
                || lambdaParameter(variable) >= 0
                || !context.symbols.containsSymbol(variable.name)) return null;
        final var type = context.symbols.getSymbol(variable.name).type();
        return type instanceof InferDescriptor || type instanceof TypeParameterDescriptor ? null : type;
    }

    private TypeDescriptor inferKnownType(final Expr expression) {
        if (expression instanceof Expr.Call call) {
            final var calleeIndex = parameterIndices.getOrDefault(call.callee.lexeme(), -1);
            final var shape = calleeIndex < 0 ? null : callableShapes.get(root(calleeIndex));
            if (shape != null) return shape.returnType();
        }
        if (expression instanceof Expr.Variable variable) {
            final int parameterIndex = lambdaParameter(variable);
            if (parameterIndex >= 0) return provisionalParameters.get(parameterIndex);
            if (context.symbols.containsSymbol(variable.name)) {
                return context.symbols.getSymbol(variable.name).type();
            }
        }
        if (expression instanceof Expr.Literal literal) {
            return switch (literal.value) {
                case String _ -> TypeDescriptor.ofString();
                case Integer _ -> TypeDescriptor.ofInt();
                case Long _ -> TypeDescriptor.ofLong();
                case Byte _ -> TypeDescriptor.ofByte();
                case Double _ -> TypeDescriptor.ofFloat();
                case Boolean _ -> TypeDescriptor.ofBoolean();
                case null -> TypeDescriptor.ofNull();
                default -> null;
            };
        }
        if (expression instanceof Expr.Grouping grouping) return inferKnownType(grouping.expression);
        return null;
    }

    private boolean constrainContractArguments(
            final TypeDescriptor pattern,
            final TypeDescriptor actual,
            final Set<TypeParameterDescriptor> contractParameters,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions) {
        if (pattern instanceof TypeParameterDescriptor parameter && contractParameters.contains(parameter)) {
            final var previous = substitutions.putIfAbsent(parameter, actual);
            return previous == null || previous.equals(actual);
        }
        if (pattern instanceof GenericDescriptor expected
                && actual instanceof GenericDescriptor found
                && expected.baseType().equals(found.baseType())
                && expected.typeParameters().size() == found.typeParameters().size()) {
            for (int index = 0; index < expected.typeParameters().size(); index++) {
                if (!constrainContractArguments(
                        expected.typeParameters().get(index),
                        found.typeParameters().get(index),
                        contractParameters,
                        substitutions)) return false;
            }
            return true;
        }
        if (pattern instanceof ArrayDescriptor expected && actual instanceof ArrayDescriptor found) {
            return constrainContractArguments(
                    expected.elementType(), found.elementType(), contractParameters, substitutions);
        }
        return pattern instanceof TypeParameterDescriptor
                || pattern.equals(actual)
                || actual instanceof TypeParameterDescriptor;
    }

    private TypeDescriptor defaultContractType(final Stmt.ContractDecl contract, final int receiverIndex) {
        final var arguments = contract.typeParameters().stream()
                .map(_ -> (TypeDescriptor) provisionalParameters.get(receiverIndex))
                .toList();
        return appliedContractType(contract, mapContractArguments(contract, arguments));
    }

    private TypeDescriptor appliedContractType(
            final Stmt.ContractDecl contract, final Map<TypeParameterDescriptor, TypeDescriptor> substitutions) {
        final var arguments = contract.typeParameters().stream()
                .map(parameter -> substitutions.get(parameter))
                .toList();
        return arguments.isEmpty()
                ? TypeDescriptor.ofName(contract.name().lexeme())
                : TypeDescriptor.genericOf(TypeDescriptor.ofName(contract.name().lexeme()), arguments);
    }

    private Map<TypeParameterDescriptor, TypeDescriptor> mapContractArguments(
            final Stmt.ContractDecl contract, final List<TypeDescriptor> arguments) {
        final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        for (int index = 0; index < contract.typeParameters().size(); index++) {
            substitutions.put(contract.typeParameters().get(index), arguments.get(index));
        }
        return substitutions;
    }

    private void addUniqueMemberBound(
            final int parameterIndex, final Token member, final List<TypeDescriptor> candidates) {
        final var distinct = new LinkedHashSet<>(candidates);
        if (distinct.size() > 1) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                    member,
                    "Cannot infer a unique contract bound for member '" + member.lexeme()
                            + "' in this polymorphic lambda."));
        }
        if (distinct.isEmpty()) return;
        generalized.add(parameterIndex);
        final var bound = distinct.getFirst();
        bounds.computeIfAbsent(parameterIndex, _ -> new ArrayList<>()).add(bound);
        for (int index = 0; index < provisionalParameters.size(); index++) {
            if (containsTypeParameter(bound, provisionalParameters.get(index))) generalized.add(index);
        }
    }

    private void inferCalleeBounds(final Expr.Call call) {
        if (!call.explicitTypeArguments.isEmpty()) return;
        final FunctionDescriptor functionType;
        if (context.symbols.containsSymbol(call.callee)) {
            final var calleeType = context.symbols.getSymbol(call.callee).type();
            if (!(calleeType instanceof FunctionDescriptor function)) return;
            functionType = function;
        } else {
            final var functionName =
                    MemberInteropResolver.resolveFunctionName(context, call.callee.lexeme(), call.callee);
            final var declaration = functionName == null ? null : context.functions.get(functionName);
            if (declaration == null || declaration instanceof Stmt.ExtensionMethod) return;
            functionType = declaration.typeDescriptor();
        }
        if (!functionType.isGeneric()) return;

        final var mappedParameters = new LinkedHashMap<TypeParameterDescriptor, List<Integer>>();
        final var fixedParameters = new HashSet<TypeParameterDescriptor>();
        for (int index = 0; index < call.arguments.size() && index < functionType.arity(); index++) {
            final var lambdaIndex = lambdaParameter(call.arguments.get(index));
            final var parameterType = functionType.parameters().get(index);
            if (!(parameterType instanceof TypeParameterDescriptor typeParameter)
                    || !functionType.typeParameters().contains(typeParameter)) continue;
            if (lambdaIndex < 0) {
                fixedParameters.add(typeParameter);
            } else {
                mappedParameters
                        .computeIfAbsent(typeParameter, _ -> new ArrayList<>())
                        .add(lambdaIndex);
            }
        }
        fixedParameters.forEach(mappedParameters::remove);
        if (mappedParameters.isEmpty()) return;

        for (final var indexes : mappedParameters.values()) {
            for (int index = 1; index < indexes.size(); index++) union(indexes.getFirst(), indexes.get(index));
        }
        final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        mappedParameters.forEach(
                (parameter, indexes) -> substitutions.put(parameter, provisionalParameters.get(indexes.getFirst())));
        for (final var entry : mappedParameters.entrySet()) {
            final var lambdaIndex = entry.getValue().getFirst();
            for (final var bound : entry.getKey().bounds()) {
                final var requiredBound = TypeSubstitution.substitute(bound, substitutions);
                final boolean containsUnmappedFunctionParameter = functionType.typeParameters().stream()
                        .filter(parameter -> !substitutions.containsKey(parameter))
                        .anyMatch(parameter -> containsTypeParameter(requiredBound, parameter));
                if (!containsUnmappedFunctionParameter) {
                    bounds.computeIfAbsent(lambdaIndex, _ -> new ArrayList<>()).add(requiredBound);
                    generalized.addAll(entry.getValue());
                    for (int index = 0; index < provisionalParameters.size(); index++) {
                        if (containsTypeParameter(requiredBound, provisionalParameters.get(index))) {
                            generalized.add(index);
                        }
                    }
                }
            }
        }
    }

    private boolean containsTypeParameter(final TypeDescriptor type, final TypeParameterDescriptor parameter) {
        if (type.equals(parameter)) return true;
        return switch (type) {
            case NullableDescriptor nullable -> containsTypeParameter(nullable.baseType(), parameter);
            case ReferenceDescriptor reference -> containsTypeParameter(reference.baseType(), parameter);
            case ArrayDescriptor array -> containsTypeParameter(array.elementType(), parameter);
            case GenericDescriptor generic ->
                generic.typeParameters().stream().anyMatch(argument -> containsTypeParameter(argument, parameter));
            case FunctionDescriptor function ->
                containsTypeParameter(function.returnType(), parameter)
                        || function.parameters().stream().anyMatch(value -> containsTypeParameter(value, parameter));
            default -> false;
        };
    }

    private int lambdaParameter(final Expr expression) {
        if (expression instanceof Expr.Grouping grouping) return lambdaParameter(grouping.expression);
        if (expression instanceof Expr.Variable variable) {
            return parameterIndices.getOrDefault(variable.name.lexeme(), -1);
        }
        return -1;
    }

    private boolean acceptsArity(final int minimum, final int maximum, final boolean variadic, final int actual) {
        return actual >= minimum && (variadic || actual <= maximum);
    }

    private void union(final int left, final int right) {
        final var leftRoot = root(left);
        final var rightRoot = root(right);
        if (leftRoot != rightRoot) {
            parents.set(rightRoot, leftRoot);
            final var concrete = concreteTypes.remove(rightRoot);
            if (concrete != null) concreteTypes.putIfAbsent(leftRoot, concrete);
            final var shape = callableShapes.remove(rightRoot);
            if (shape != null) callableShapes.putIfAbsent(leftRoot, shape);
        }
    }

    private int root(final int index) {
        if (parents.get(index) != index) parents.set(index, root(parents.get(index)));
        return parents.get(index);
    }
}
