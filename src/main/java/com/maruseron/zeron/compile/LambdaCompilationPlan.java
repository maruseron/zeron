package com.maruseron.zeron.compile;

import com.maruseron.zeron.ast.ContractComposition;
import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.ast.SyntheticNames;
import com.maruseron.zeron.domain.AppliedConstructorDescriptor;
import com.maruseron.zeron.domain.ArrayDescriptor;
import com.maruseron.zeron.domain.Bind;
import com.maruseron.zeron.domain.BindingMutability;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.FunctionShapeKey;
import com.maruseron.zeron.domain.FunctionShapeNames;
import com.maruseron.zeron.domain.GenericDescriptor;
import com.maruseron.zeron.domain.InferDescriptor;
import com.maruseron.zeron.domain.JavaSamTarget;
import com.maruseron.zeron.domain.NewtypeRepresentations;
import com.maruseron.zeron.domain.NominalDescriptor;
import com.maruseron.zeron.domain.NullableDescriptor;
import com.maruseron.zeron.domain.ReferenceDescriptor;
import com.maruseron.zeron.domain.SymbolTable;
import com.maruseron.zeron.domain.TypeConstructorDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeSubstitution;
import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.scan.TokenType;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class LambdaCompilationPlan {
    record FunctionAdapter(FunctionDescriptor source, FunctionDescriptor target, String name) {}

    record NullableFunctionAdapter(FunctionDescriptor source, FunctionDescriptor target, String name) {}

    record FunctionReference(
            String owner,
            String functionName,
            Stmt.FunctionDeclaration declaration,
            FunctionDescriptor sourceType,
            FunctionDescriptor targetType,
            String helperName,
            JavaSamTarget javaSamTarget,
            List<Expr.EvidenceArgument> evidenceArguments,
            List<TypeDescriptor> reifiedArguments) {}

    private record FunctionAdapterKey(
            String sourceInterface,
            String targetInterface,
            boolean sourceVoid,
            boolean targetVoid,
            int sourceEvidence,
            int sourceDescriptors,
            int targetEvidence,
            int targetDescriptors) {}

    private record FunctionAdapterDefinition(FunctionDescriptor source, FunctionDescriptor target, String name) {}

    private record FunctionReferenceKey(
            String owner,
            String functionName,
            Stmt.FunctionDeclaration declaration,
            FunctionDescriptor targetType,
            JavaSamTarget javaSamTarget,
            List<TypeDescriptor> reifiedArguments) {}

    private record LambdaMemberKey(String owner, String member) {}

    private final SymbolTable<Stmt> symbols;
    private final CompilationMetadata metadata;
    private final String mainClassName;
    private final Map<String, Stmt.ClassDecl> classes = new LinkedHashMap<>();
    private final Map<String, Stmt.ContractDecl> contracts = new LinkedHashMap<>();
    private final Map<FunctionShapeKey, FunctionDescriptor> functionShapes = new LinkedHashMap<>();
    private final Map<FunctionShapeKey, FunctionDescriptor> objectShapes = new LinkedHashMap<>();
    private final Set<FunctionShapeKey> objectBridgeDemand = new HashSet<>();
    private final Set<FunctionShapeKey> bridgedShapes = new HashSet<>();
    private final Map<String, Boolean> providerShapeFlags;
    private final Map<String, String> providerShapeNames;
    private final Map<String, String> providerEncodingsByShapeName;
    private final Map<String, FunctionShapeKey> functionShapeNames = new HashMap<>();
    private final List<Expr.Lambda> lambdaImplementations = new ArrayList<>();
    private final Map<Expr.Lambda, String> lambdaOwners = new IdentityHashMap<>();
    private final Map<Expr.Lambda, String> lambdaMethodNames = new IdentityHashMap<>();
    private final Map<Expr.Lambda, String> lambdaTemplateFactoryNames = new IdentityHashMap<>();
    private final Map<String, Integer> lambdaNameCounters = new HashMap<>();
    private final Map<String, Integer> templateFactoryNameCounters = new HashMap<>();
    private final Map<Expr.Lambda, List<Token>> lambdaCaptures = new IdentityHashMap<>();
    private final Map<Expr.Lambda, List<TypeDescriptor>> lambdaCaptureTypes = new IdentityHashMap<>();
    private final Map<FunctionAdapterKey, FunctionAdapterDefinition> functionAdapters = new LinkedHashMap<>();
    private final Map<FunctionAdapterKey, FunctionAdapterDefinition> nullableFunctionAdapters = new LinkedHashMap<>();
    private final Map<String, FunctionAdapterKey> adapterNames = new HashMap<>();
    private final Map<FunctionReferenceKey, FunctionReference> functionReferences = new LinkedHashMap<>();
    private final Map<String, Integer> functionReferenceNameCounters = new HashMap<>();
    private final Map<Expr.Variable, FunctionReference> referencesByExpression = new IdentityHashMap<>();
    private final Set<LambdaMemberKey> lambdaFieldReads = new HashSet<>();
    private final Set<LambdaMemberKey> lambdaFieldWrites = new HashSet<>();
    private final Set<LambdaMemberKey> lambdaMethodCalls = new HashSet<>();
    private Map<String, TypeDescriptor> activeCaptureTypes;
    private String activeOwner;

    LambdaCompilationPlan(
            final List<Stmt> declarations,
            final List<Stmt> signatureDeclarations,
            final SymbolTable<Stmt> symbols,
            final CompilationMetadata metadata,
            final String mainClassName) {
        this(declarations, signatureDeclarations, symbols, metadata, mainClassName, Map.of(), Map.of());
    }

    LambdaCompilationPlan(
            final List<Stmt> declarations,
            final List<Stmt> signatureDeclarations,
            final SymbolTable<Stmt> symbols,
            final CompilationMetadata metadata,
            final String mainClassName,
            final Map<String, Boolean> providerShapeFlags) {
        this(declarations, signatureDeclarations, symbols, metadata, mainClassName, providerShapeFlags, Map.of());
    }

    LambdaCompilationPlan(
            final List<Stmt> declarations,
            final List<Stmt> signatureDeclarations,
            final SymbolTable<Stmt> symbols,
            final CompilationMetadata metadata,
            final String mainClassName,
            final Map<String, Boolean> providerShapeFlags,
            final Map<String, String> providerShapeNames) {
        this.symbols = symbols;
        this.metadata = metadata;
        this.mainClassName = mainClassName;
        this.providerShapeFlags = Map.copyOf(providerShapeFlags);
        this.providerShapeNames = Map.copyOf(providerShapeNames);
        final var encodingsByShapeName = new HashMap<String, String>();
        providerShapeNames.forEach((encoding, name) -> encodingsByShapeName.putIfAbsent(name, encoding));
        this.providerEncodingsByShapeName = Map.copyOf(encodingsByShapeName);
        for (final var declaration : signatureDeclarations) {
            if (declaration instanceof Stmt.ClassDecl classDeclaration) {
                classes.put(classDeclaration.name().lexeme(), classDeclaration);
            } else if (declaration instanceof Stmt.ContractDecl contractDeclaration) {
                contracts.put(contractDeclaration.name().lexeme(), contractDeclaration);
            }
        }
        collectLambdaShapes(declarations);
        collectLambdaCaptures();
        finalizeFunctionShapes();
    }

    Map<FunctionShapeKey, FunctionDescriptor> functionShapes() {
        return Collections.unmodifiableMap(functionShapes);
    }

    /// ZEP-0199 stage 3: whether the emitted typed shape declares the `Object`-shaped
    /// super-interface and boxing bridge. Object-shape interfaces themselves never carry a bridge.
    boolean hasObjectSuperinterface(final FunctionShapeKey key) {
        return bridgedShapes.contains(key);
    }

    boolean hasObjectSuperinterface(final FunctionDescriptor type) {
        return hasObjectSuperinterface(FunctionShapeKey.of(type));
    }

    /// Whether this compilation must emit a shape with the `Object` super-interface. A shape in
    /// the plan uses the per-build decision; a lazily ensured shape adopts the provider flag when
    /// the provider already emitted it.
    boolean objectBridgeFor(final FunctionShapeKey key) {
        return bridgedShapes.contains(key) || Boolean.TRUE.equals(providerShapeFlags.get(key.canonicalEncoding()));
    }

    List<Expr.Lambda> lambdaImplementations() {
        return List.copyOf(lambdaImplementations);
    }

    List<Expr.Lambda> lambdaImplementationsOwnedBy(final String owner) {
        return lambdaImplementations.stream()
                .filter(lambda -> owner.equals(lambdaOwners.get(lambda)))
                .toList();
    }

    List<Expr.Lambda> lambdaTemplateFactoriesOwnedBy(final String owner) {
        return lambdaImplementations.stream()
                .filter(lambda ->
                        owner.equals(lambdaOwners.get(lambda)) && lambdaTemplateFactoryNames.containsKey(lambda))
                .toList();
    }

    String lambdaOwner(final Expr.Lambda lambda) {
        return lambdaOwners.get(lambda);
    }

    String lambdaMethodName(final Expr.Lambda lambda) {
        return lambdaMethodNames.get(lambda);
    }

    String lambdaTemplateFactoryName(final Expr.Lambda lambda) {
        return lambdaTemplateFactoryNames.get(lambda);
    }

    boolean hasLambdaTemplates() {
        return !lambdaTemplateFactoryNames.isEmpty();
    }

    List<Token> captures(final Expr.Lambda lambda) {
        return lambdaCaptures.getOrDefault(lambda, List.of());
    }

    List<TypeDescriptor> captureTypes(final Expr.Lambda lambda) {
        return lambdaCaptureTypes.getOrDefault(lambda, List.of());
    }

    boolean needsLambdaFieldReadBridge(final String owner, final String field) {
        return lambdaFieldReads.contains(new LambdaMemberKey(owner, field));
    }

    boolean needsLambdaFieldWriteBridge(final String owner, final String field) {
        return lambdaFieldWrites.contains(new LambdaMemberKey(owner, field));
    }

    boolean needsLambdaMethodBridge(final String owner, final String method) {
        return lambdaMethodCalls.contains(new LambdaMemberKey(owner, method));
    }

    List<FunctionAdapter> adapters() {
        return functionAdapters.values().stream()
                .map(adapter -> new FunctionAdapter(adapter.source(), adapter.target(), adapter.name()))
                .toList();
    }

    List<NullableFunctionAdapter> nullableAdapters() {
        return nullableFunctionAdapters.values().stream()
                .map(adapter -> new NullableFunctionAdapter(adapter.source(), adapter.target(), adapter.name()))
                .toList();
    }

    String ensureAdapterName(final FunctionDescriptor source, final FunctionDescriptor target) {
        final var erasedSource = (FunctionDescriptor) TypeSubstitution.erase(source);
        final var erasedTarget = (FunctionDescriptor) TypeSubstitution.erase(target);
        final var key = adapterKey(erasedSource, erasedTarget);
        final var adapter = functionAdapters.computeIfAbsent(
                key,
                ignored1 ->
                        new FunctionAdapterDefinition(erasedSource, erasedTarget, stableAdapterName("$adapter$", key)));
        return adapter.name();
    }

    String adapterName(final FunctionDescriptor source, final FunctionDescriptor target) {
        final var adapter = functionAdapters.get(adapterKey(source, target));
        return adapter == null ? null : adapter.name();
    }

    String nullableAdapterName(final FunctionDescriptor source, final FunctionDescriptor target) {
        final var adapter = nullableFunctionAdapters.get(adapterKey(source, target));
        return adapter == null ? null : adapter.name();
    }

    List<FunctionReference> functionReferences() {
        return List.copyOf(functionReferences.values());
    }

    List<FunctionReference> functionReferencesOwnedBy(final String owner) {
        return functionReferences.values().stream()
                .filter(reference -> owner.equals(reference.owner()))
                .toList();
    }

    FunctionReference functionReference(final Expr.Variable expression) {
        return referencesByExpression.get(expression);
    }

    /// ZEP-0199 stage 2: the entry holder is the artifact's deterministic adapter holder. The
    /// entry holder is emitted after every other holder and class, so it sees adapters registered
    /// by all units, namespaces, classes, and lambda bodies.
    String adapterHolder() {
        return mainClassName;
    }

    boolean hasAdapters() {
        return !functionAdapters.isEmpty() || !nullableFunctionAdapters.isEmpty();
    }

    private void collectLambdaShapes(final List<Stmt> statements) {
        collectLambdaShapes(statements, null);
    }

    private void collectLambdaShapes(final List<Stmt> statements, final TypeDescriptor returnType) {
        for (final var statement : statements) {
            collectLambdaShapes(statement, returnType);
        }
    }

    private void collectLambdaShapes(final Stmt statement) {
        collectLambdaShapes(statement, null);
    }

    private void collectLambdaShapes(final Stmt statement, final TypeDescriptor enclosingReturnType) {
        final var previousOwner = activeOwner;
        activeOwner = ownerFor(statement, previousOwner);
        try {
            collectLambdaShapesInStatement(statement, enclosingReturnType);
        } finally {
            activeOwner = previousOwner;
        }
    }

    private String ownerFor(final Stmt statement, final String fallback) {
        final var inherited = fallback == null ? mainClassName : fallback;
        return switch (statement) {
            case Stmt.ClassDecl declaration -> declaration.name().lexeme();
            case Stmt.ContractDecl declaration ->
                declaration.higherKinded() && declaration.methods().stream().anyMatch(Stmt.ContractMethod::isDefault)
                        ? SyntheticNames.hktDefaultOwner(declaration.name().lexeme())
                        : declaration.name().lexeme();
            case Stmt.FunctionDeclaration declaration -> metadata.declarationOwner(declaration, inherited);
            case Stmt.Var variable -> metadata.declarationOwner(variable, inherited);
            case Stmt.Witness witness -> witnessOwner(witness, inherited);
            case Stmt.SumDecl declaration -> declaration.name().lexeme();
            case Stmt.ProductDecl declaration -> declaration.name().lexeme();
            case Stmt.NewtypeDecl declaration -> declaration.name().lexeme();
            default -> inherited;
        };
    }

    private String witnessOwner(final Stmt.Witness witness, final String fallback) {
        for (final var method : witness.methods()) {
            final var owner = metadata.declarationOwner(method.implementation(), null);
            if (owner != null) return owner;
        }
        return fallback;
    }

    private void collectLambdaShapesInStatement(final Stmt statement, final TypeDescriptor enclosingReturnType) {
        switch (statement) {
            case Stmt.ClassDecl declaration -> {
                for (final var field : declaration.fields()) collectFunctionShapes(field.type());
                for (final var property : declaration.properties()) {
                    collectFunctionShapes(property.type());
                    if (property.initializer() != null) collectLambdaShapes(property.initializer());
                    if (property.getterBody() != null) {
                        collectLambdaShapes(property.getterBody(), property.type());
                    }
                    if (property.setterBody() != null) {
                        collectLambdaShapes(property.setterBody(), TypeDescriptor.ofUnit());
                    }
                }
                for (final var method : declaration.methods()) {
                    for (final var parameter : method.typeDescriptor().parameters()) collectFunctionShapes(parameter);
                    collectFunctionShapes(method.typeDescriptor().returnType());
                    collectLambdaShapes(method.body(), method.typeDescriptor().returnType());
                }
                for (final var constructor : declaration.namedConstructors()) {
                    for (final var parameter : constructor.typeDescriptor().parameters()) {
                        collectFunctionShapes(parameter);
                    }
                    collectFunctionShapes(constructor.typeDescriptor().returnType());
                    collectLambdaShapes(
                            constructor.body(), constructor.typeDescriptor().returnType());
                }
                declaration.higherKindedImplementations().forEach(this::collectWitnessAdapters);
                collectContractBridgeAdapters(declaration);
            }
            case Stmt.SumDecl declaration ->
                declaration
                        .cases()
                        .forEach(sumCase ->
                                sumCase.payloads().forEach(payload -> collectFunctionShapes(payload.type())));
            case Stmt.ProductDecl declaration ->
                declaration.components().forEach(component -> collectFunctionShapes(component.type()));
            case Stmt.NewtypeDecl declaration -> collectFunctionShapes(declaration.underlyingType());
            case Stmt.ContractDecl declaration -> {
                for (final var method : declaration.methods()) {
                    for (final var parameter : method.typeDescriptor().parameters()) collectFunctionShapes(parameter);
                    collectFunctionShapes(method.typeDescriptor().returnType());
                    collectLambdaShapes(method.body(), method.typeDescriptor().returnType());
                }
                for (final var property : declaration.properties()) collectFunctionShapes(property.type());
            }
            case Stmt.Function(
                    Token ignored2,
                    List<Token> ignored3,
                    FunctionDescriptor type,
                    List<Stmt> body,
                    boolean ignored4,
                    List<Expr> ignored5,
                    int ignored6,
                    boolean ignored7,
                    boolean ignored8,
                    String ignored9,
                    List<Stmt.ParameterRefinement> ignored10,
                    Stmt.ReturnRefinement ignored11) -> {
                for (final var parameter : type.parameters()) collectFunctionShapes(parameter);
                collectFunctionShapes(type.returnType());
                collectLambdaShapes(body, type.returnType());
            }
            case Stmt.Witness witness -> collectWitnessAdapters(witness);
            case Stmt.ExtensionMethod extension -> {
                for (final var parameter : extension.typeDescriptor().parameters()) {
                    collectFunctionShapes(parameter);
                }
                collectFunctionShapes(extension.typeDescriptor().returnType());
                collectLambdaShapes(extension.body(), extension.typeDescriptor().returnType());
            }
            case Stmt.ExternalFunction external -> {
                for (final var parameter : external.typeDescriptor().parameters()) {
                    collectFunctionShapes(parameter);
                }
                collectFunctionShapes(external.typeDescriptor().returnType());
            }
            case Stmt.Block(List<Stmt> statements) -> collectLambdaShapes(statements, enclosingReturnType);
            case Stmt.Using using -> {
                for (final var resource : using.resources()) {
                    final var declaration = resource.declaration();
                    collectFunctionShapes(declaration.type());
                    if (declaration.initializer() != null) {
                        collectLambdaShapes(declaration.initializer());
                        if (!(declaration.type() instanceof InferDescriptor)) {
                            collectFunctionAdapters(declaration.initializer().getType(), declaration.type());
                        }
                    }
                }
                collectLambdaShapes(using.body(), enclosingReturnType);
            }
            case Stmt.If(Token ignored12, Expr condition, Stmt thenBranch, Stmt elseBranch) -> {
                collectLambdaShapes(condition);
                if (thenBranch != null) collectLambdaShapes(thenBranch, enclosingReturnType);
                if (elseBranch != null) collectLambdaShapes(elseBranch, enclosingReturnType);
            }
            case Stmt.Return(Expr value, Token ignored13) -> {
                if (value != null) {
                    collectLambdaShapes(value);
                    if (enclosingReturnType != null) {
                        collectFunctionAdapters(value.getType(), enclosingReturnType);
                    }
                }
            }
            case Stmt.Expression(Expr expression) -> collectLambdaShapes(expression);
            case Stmt.Var(
                    Token ignored14,
                    TypeDescriptor type,
                    Expr initializer,
                    BindingMutability ignored15,
                    boolean ignored16) -> {
                collectFunctionShapes(type);
                if (initializer != null) {
                    collectLambdaShapes(initializer);
                    if (!(type instanceof InferDescriptor)) {
                        collectFunctionAdapters(initializer.getType(), type);
                    }
                }
            }
            case Stmt.While(Token ignored17, Expr condition, Stmt body) -> {
                collectLambdaShapes(condition);
                collectLambdaShapes(body, enclosingReturnType);
            }
            case Stmt.For(Token ignored18, Token ignored19, Expr iterable, Stmt body) -> {
                collectLambdaShapes(iterable);
                collectLambdaShapes(body, enclosingReturnType);
            }
            default -> {}
        }
    }

    private void collectFunctionShapes(final TypeDescriptor type) {
        switch (type) {
            case FunctionDescriptor function -> {
                final var erasedFunction = (FunctionDescriptor) TypeSubstitution.erase(function);
                addTypedShape(erasedFunction);
                if (erasedFunction.receiverType() != null) collectFunctionShapes(erasedFunction.receiverType());
                for (final var parameter : erasedFunction.parameters()) collectFunctionShapes(parameter);
                collectFunctionShapes(erasedFunction.returnType());
            }
            case ArrayDescriptor array -> collectFunctionShapes(array.elementType());
            case NullableDescriptor nullable -> collectFunctionShapes(nullable.baseType());
            case ReferenceDescriptor reference -> collectFunctionShapes(reference.baseType());
            case GenericDescriptor generic -> {
                for (final var parameter : generic.typeParameters()) collectFunctionShapes(parameter);
            }
            case AppliedConstructorDescriptor applied -> collectFunctionShapes(applied.argument());
            case TypeConstructorDescriptor constructor -> {
                for (final var argument : constructor.arguments()) collectFunctionShapes(argument);
            }
            default -> {}
        }
    }

    private void collectWitnessShapes(final Stmt.Witness witness) {
        for (final var method : witness.methods()) {
            final var implementation = method.implementation();
            for (final var parameter : implementation.typeDescriptor().parameters()) {
                collectFunctionShapes(parameter);
            }
            collectFunctionShapes(implementation.typeDescriptor().returnType());
            collectLambdaShapes(
                    implementation.body(), implementation.typeDescriptor().returnType());
        }
    }

    private void collectWitnessAdapters(final Stmt.Witness witness) {
        collectWitnessShapes(witness);
        if (!witness.higherKinded()) return;
        final var contractUse = ContractComposition.fromType(witness.contractType());
        if (contractUse == null) return;
        for (final var slot : ContractComposition.methods(contracts, contractUse)) {
            final var method = witness.methods().stream()
                    .filter(candidate -> candidate
                            .requirementName()
                            .lexeme()
                            .equals(slot.method().name().lexeme()))
                    .findFirst()
                    .orElse(null);
            if (method == null) continue;
            final var required = slot.method().typeDescriptor();
            final var implementation = method.implementation().typeDescriptor();
            for (int index = 0; index < Math.min(required.arity(), implementation.arity()); index++) {
                collectFunctionAdapters(
                        required.parameters().get(index),
                        implementation.parameters().get(index));
            }
            collectFunctionAdapters(implementation.returnType(), required.returnType());
        }
    }

    private void collectLambdaShapes(final Expr expr) {
        if (expr != null) collectFunctionShapes(expr.getType());
        switch (expr) {
            case Expr.MemberCall call -> {
                collectMemberCallAdapters(call);
                collectLambdaShapes(call.receiver);
                for (final var argument : call.arguments) collectLambdaShapes(argument);
            }
            case Expr.Property property -> {
                if (property.extensionCall() != null) {
                    collectMemberCallAdapters(property.extensionCall());
                } else {
                    collectFieldReadAdapter(property);
                }
                collectLambdaShapes(property.receiver);
            }
            case Expr.PropertyAssignment assignment -> {
                collectFieldWriteAdapter(assignment);
                collectLambdaShapes(assignment.property.receiver);
                collectLambdaShapes(assignment.value);
            }
            case Expr.PropertyCompoundAssignment assignment -> {
                collectFieldWriteAdapter(
                        new Expr.PropertyAssignment(assignment.property, assignment.value, TypeDescriptor.ofUnit()));
                collectLambdaShapes(assignment.property.receiver);
                collectLambdaShapes(assignment.value);
            }
            case Expr.ArrayLiteral literal -> {
                for (final var element : literal.elements) collectLambdaShapes(element);
            }
            case Expr.Index index -> {
                collectLambdaShapes(index.array);
                collectLambdaShapes(index.index);
            }
            case Expr.IndexAssignment assignment -> {
                collectLambdaShapes(assignment.array);
                collectLambdaShapes(assignment.index);
                collectLambdaShapes(assignment.value);
            }
            case Expr.Lambda lambda -> {
                if (lambda.getType() instanceof FunctionDescriptor functionType) {
                    collectFunctionShapes(functionType);
                    final var owner = activeOwner == null ? mainClassName : activeOwner;
                    lambdaOwners.put(lambda, owner);
                    if (!lambdaMethodNames.containsKey(lambda)) {
                        final var index = lambdaNameCounters.merge(owner, 1, Integer::sum) - 1;
                        lambdaMethodNames.put(lambda, "$lambda$" + index);
                        lambdaImplementations.add(lambda);
                    }
                    if (lambda.typeParameters().isEmpty() && hasInferredContractBounds(functionType)) {
                        final var index = templateFactoryNameCounters.merge(owner, 1, Integer::sum) - 1;
                        lambdaTemplateFactoryNames.putIfAbsent(lambda, "$lambdaTemplateFactory$" + index);
                    }
                    collectLambdaShapes(lambda.body, functionType.returnType());
                }
            }
            case Expr.AnonymousObject object -> object.initializers().forEach(this::collectLambdaShapes);
            case Expr.ModelLiteral model ->
                model.assignments.forEach(assignment -> collectLambdaShapes(assignment.value()));
            case Expr.Binary binary -> {
                collectLambdaShapes(binary.left);
                collectLambdaShapes(binary.right);
            }
            case Expr.Logical logical -> {
                collectLambdaShapes(logical.left);
                collectLambdaShapes(logical.right);
            }
            case Expr.Coalesce coalesce -> {
                collectLambdaShapes(coalesce.left);
                collectLambdaShapes(coalesce.right);
            }
            case Expr.CoalesceAssignment assignment -> collectLambdaShapes(assignment.value);
            case Expr.Call call -> {
                collectFunctionAdapters(call);
                if (call.implicitMemberCall() != null) {
                    collectMemberCallAdapters(call.implicitMemberCall());
                    collectLambdaShapes(call.implicitMemberCall().receiver);
                }
                for (final var argument : call.arguments) collectLambdaShapes(argument);
            }
            case Expr.Invoke invoke -> {
                collectLambdaShapes(invoke.callee);
                for (final var argument : invoke.arguments) collectLambdaShapes(argument);
            }
            case Expr.Grouping grouping -> collectLambdaShapes(grouping.expression);
            case Expr.ValueBlock block -> {
                for (final var statement : block.statements) collectLambdaShapes(statement);
                collectLambdaShapes(block.value);
            }
            case Expr.If iff -> {
                collectLambdaShapes(iff.condition);
                collectLambdaShapes(iff.thenExpr);
                collectLambdaShapes(iff.elseExpr);
            }
            case Expr.Match match -> {
                collectLambdaShapes(match.scrutinee);
                for (final var arm : match.arms) {
                    if (arm.guard() != null) collectLambdaShapes(arm.guard());
                    collectLambdaShapes(arm.expression());
                }
                for (final var arm : match.effectArms) {
                    if (arm.guard() != null) collectLambdaShapes(arm.guard());
                    collectLambdaShapes(arm.expression());
                }
                collectLambdaShapes(match.frameHandler());
            }
            case Expr.SumCaseTest test -> collectLambdaShapes(test.value);
            case Expr.Do doExpression -> collectLambdaShapes(doExpression.lowered());
            case Expr.Pipe pipe -> collectLambdaShapes(pipe.lowered() != null ? pipe.lowered() : pipe.stage);
            case Expr.Pipeline pipeline -> {
                if (pipeline.isComprehension()) {
                    collectLambdaShapes(pipeline.loweredExpression());
                    break;
                }
                collectLambdaShapes(pipeline.source);
                for (final var stage : pipeline.stages) {
                    switch (stage) {
                        case Expr.PipelineStage.Map map ->
                            collectPipelineLambda(
                                    map.lambda(),
                                    TypeDescriptor.functionOf(
                                            "",
                                            TypeDescriptor.ofName("java.lang.Object"),
                                            TypeDescriptor.ofName("java.lang.Object")));
                        case Expr.PipelineStage.FlatMap flatMap ->
                            collectPipelineLambda(
                                    flatMap.lambda(),
                                    TypeDescriptor.functionOf(
                                            "",
                                            TypeDescriptor.genericOf(
                                                    TypeDescriptor.ofName("zeron.collections.Iterable"),
                                                    TypeDescriptor.ofAny()),
                                            TypeDescriptor.ofName("java.lang.Object")));
                        case Expr.PipelineStage.Filter filter ->
                            collectPipelineLambda(
                                    filter.lambda(),
                                    TypeDescriptor.functionOf(
                                            "", TypeDescriptor.ofBoolean(), TypeDescriptor.ofName("java.lang.Object")));
                        case Expr.PipelineStage.DropWhile dropWhile ->
                            collectPipelineLambda(
                                    dropWhile.lambda(),
                                    TypeDescriptor.functionOf(
                                            "", TypeDescriptor.ofBoolean(), TypeDescriptor.ofName("java.lang.Object")));
                        case Expr.PipelineStage.TakeWhile takeWhile ->
                            collectPipelineLambda(
                                    takeWhile.lambda(),
                                    TypeDescriptor.functionOf(
                                            "", TypeDescriptor.ofBoolean(), TypeDescriptor.ofName("java.lang.Object")));
                        case Expr.PipelineStage.Drop drop -> collectLambdaShapes(drop.expression());
                        case Expr.PipelineStage.Take take -> collectLambdaShapes(take.expression());
                        case Expr.PipelineStage.Collect collect -> collectLambdaShapes(collect.expression());
                    }
                }
            }
            case Expr.Raise perform -> collectLambdaShapes(perform.effect);
            case Expr.Unsafe unsafe -> collectLambdaShapes(unsafe.expression);
            case Expr.Handle handle -> {
                collectLambdaShapes(handle.expression);
                collectLambdaShapes(handle.handler);
                collectLambdaShapes(handle.frameHandler());
                collectLambdaShapes(handle.level3Body());
                for (final var arm : handle.arms) {
                    collectLambdaShapes(arm.guard());
                    collectLambdaShapes(arm.expression());
                }
            }
            case Expr.HandlerLiteral handler -> collectLambdaShapes(handler.implementation);
            case Expr.HandlerDispatch dispatch -> {
                for (final var arm : dispatch.arms) {
                    collectLambdaShapes(arm.guard());
                    collectLambdaShapes(arm.expression());
                }
            }
            case Expr.Assignment assignment -> collectLambdaShapes(assignment.value);
            case Expr.Unary unary -> collectLambdaShapes(unary.right);
            case Expr.Variable variable -> {
                if (variable.resolvedFunctionName() != null) {
                    collectFunctionReference(variable);
                } else if (variable.storedFunctionType() != null) {
                    collectFunctionAdapters(variable.storedFunctionType(), variable.getType());
                }
                collectLambdaShapes(variable.implicitFieldReceiver());
                collectLambdaShapes(variable.implicitPropertyReceiver());
            }
            case Expr.SuffixedLiteral literal -> collectLambdaShapes(literal.factoryCall());
            case Expr.PropertyReference reference -> {
                collectLambdaShapes(reference.callable());
                collectLambdaShapes(reference.reader());
                if (reference.reader() != null) {
                    collectFunctionAdapters(
                            reference.reader().getType(), BytecodeEmitter.propertyReferenceReaderType());
                }
                collectLambdaShapes(reference.writer());
            }
            case Expr.Literal ignored20 -> {}
            case null -> {}
            default -> {}
        }
    }

    static boolean hasInferredContractBounds(final FunctionDescriptor functionType) {
        return functionType.typeParameters().stream()
                .anyMatch(parameter -> !parameter.bounds().isEmpty());
    }

    private void collectPipelineLambda(final Expr.Lambda lambda, final FunctionDescriptor targetType) {
        collectLambdaShapes(lambda);
        collectFunctionShapes(targetType);
        collectFunctionAdapters(lambda.getType(), targetType);
    }

    private void collectFunctionReference(final Expr.Variable expression) {
        final var sourceType = (FunctionDescriptor) TypeSubstitution.erase(expression.sourceFunctionType());
        final var targetType = (FunctionDescriptor) TypeSubstitution.erase(expression.specializedFunctionType());
        final var owner = activeOwner == null ? mainClassName : activeOwner;
        final var key = new FunctionReferenceKey(
                owner,
                expression.resolvedFunctionName(),
                expression.resolvedFunctionDeclaration(),
                targetType,
                expression.javaSamTarget(),
                expression.reifiedArguments());
        final var reference = functionReferences.computeIfAbsent(
                key,
                ignored21 -> new FunctionReference(
                        owner,
                        expression.resolvedFunctionName(),
                        expression.resolvedFunctionDeclaration(),
                        sourceType,
                        targetType,
                        nextFunctionReferenceName(owner),
                        expression.javaSamTarget(),
                        expression.evidenceArguments(),
                        expression.reifiedArguments()));
        referencesByExpression.put(expression, reference);
        for (int i = 0; i < targetType.arity(); i++) {
            collectFunctionAdapters(
                    targetType.parameters().get(i), sourceType.parameters().get(i));
        }
        collectFunctionAdapters(sourceType.returnType(), targetType.returnType());
    }

    private String nextFunctionReferenceName(final String owner) {
        return "$functionRef$" + (functionReferenceNameCounters.merge(owner, 1, Integer::sum) - 1);
    }

    private void collectLambdaCaptures() {
        for (final var lambda : lambdaImplementations) {
            final var captured = collectCapturedVariables(lambda);
            lambdaCaptures.put(lambda, captured);
        }
    }

    private List<Token> collectCapturedVariables(final Expr.Lambda lambda) {
        final var captured = new ArrayList<Token>();
        final var seen = new HashSet<String>();
        final var locals = new HashSet<String>();
        for (final var param : lambda.parameterTokens()) {
            locals.add(param.lexeme());
        }
        if (lambda.receiverSymbolToken() != null) {
            locals.add(lambda.receiverSymbolToken().lexeme());
        }
        if (lambda.getType() instanceof FunctionDescriptor functionType) {
            for (final var parameter : functionType.typeParameters()) {
                for (int boundIndex = 0; boundIndex < parameter.bounds().size(); boundIndex++) {
                    final var contractUse =
                            ContractComposition.fromType(parameter.bounds().get(boundIndex));
                    if (contractUse == null) continue;
                    for (final var slot : ContractComposition.methods(contracts, contractUse)) {
                        locals.add(Expr.methodEvidenceToken(parameter, boundIndex, slot.index())
                                .lexeme());
                    }
                }
            }
        }
        final var previousCaptureTypes = activeCaptureTypes;
        final var captureTypes = new LinkedHashMap<String, TypeDescriptor>();
        activeCaptureTypes = captureTypes;
        try {
            collectCapturedVariables(lambda.body, locals, captured, seen);
        } finally {
            activeCaptureTypes = previousCaptureTypes;
        }
        lambdaCaptureTypes.put(
                lambda,
                captured.stream().map(token -> captureTypes.get(token.lexeme())).toList());
        return captured;
    }

    private void collectCapturedVariables(
            final List<Stmt> statements, final Set<String> locals, final List<Token> captured, final Set<String> seen) {
        final var scopedNames = new HashSet<>(locals);
        for (final var statement : statements) {
            collectCapturedVariables(statement, scopedNames, captured, seen);
            if (statement instanceof Stmt.Var variable) {
                scopedNames.add(variable.name().lexeme());
            }
        }
    }

    private void collectCapturedVariables(
            final Stmt statement, final Set<String> localNames, final List<Token> captured, final Set<String> seen) {
        switch (statement) {
            case Stmt.Block(List<Stmt> block) -> {
                final var nestedNames = new HashSet<>(localNames);
                collectCapturedVariables(block, nestedNames, captured, seen);
            }
            case Stmt.Using using -> {
                final var nestedNames = new HashSet<>(localNames);
                for (final var resource : using.resources()) {
                    final var declaration = resource.declaration();
                    if (declaration.initializer() != null) {
                        collectCapturedVariables(declaration.initializer(), nestedNames, captured, seen);
                    }
                    nestedNames.add(declaration.name().lexeme());
                }
                collectCapturedVariables(using.body(), nestedNames, captured, seen);
            }
            case Stmt.If(Token ignored22, Expr condition, Stmt thenBranch, Stmt elseBranch) -> {
                collectCapturedVariables(condition, localNames, captured, seen);
                if (thenBranch != null)
                    collectCapturedVariables(
                            thenBranch, namesWithConditionBindings(condition, localNames), captured, seen);
                if (elseBranch != null) collectCapturedVariables(elseBranch, new HashSet<>(localNames), captured, seen);
            }
            case Stmt.For(Token iterationBind, Token ignored23, Expr iterable, Stmt body) -> {
                final var nestedNames = new HashSet<>(localNames);
                nestedNames.add(iterationBind.lexeme());
                collectCapturedVariables(iterable, nestedNames, captured, seen);
                collectCapturedVariables(body, nestedNames, captured, seen);
            }
            case Stmt.Return(Expr value, Token ignored24) -> {
                if (value != null) collectCapturedVariables(value, localNames, captured, seen);
            }
            case Stmt.Expression(Expr expression) -> collectCapturedVariables(expression, localNames, captured, seen);
            case Stmt.Var(
                    Token name,
                    TypeDescriptor ignored25,
                    Expr initializer,
                    BindingMutability ignored26,
                    boolean ignored27) -> {
                if (initializer != null) collectCapturedVariables(initializer, localNames, captured, seen);
            }
            case Stmt.While(Token ignored28, Expr condition, Stmt body) -> {
                collectCapturedVariables(condition, localNames, captured, seen);
                collectCapturedVariables(body, namesWithConditionBindings(condition, localNames), captured, seen);
            }
            case Stmt.Function(
                    Token ignored29,
                    List<Token> parameters,
                    FunctionDescriptor ignored30,
                    List<Stmt> body,
                    boolean ignored31,
                    List<Expr> ignored32,
                    int ignored33,
                    boolean ignored34,
                    boolean ignored35,
                    String ignored36,
                    List<Stmt.ParameterRefinement> ignored37,
                    Stmt.ReturnRefinement ignored38) -> {
                final var nestedNames = new HashSet<>(localNames);
                for (final var param : parameters) nestedNames.add(param.lexeme());
                collectCapturedVariables(body, nestedNames, captured, seen);
            }
            default -> {}
        }
    }

    private static Set<String> namesWithConditionBindings(final Expr condition, final Set<String> localNames) {
        final var names = new HashSet<>(localNames);
        final var candidate = condition instanceof Expr.Grouping grouping ? grouping.expression : condition;
        if (candidate instanceof Expr.SumCaseTest test) {
            for (final var argument : test.pattern.arguments()) {
                if (argument.binding() != null) names.add(argument.binding().lexeme());
            }
        }
        return names;
    }

    private void collectCapturedVariables(
            final Expr expr, final Set<String> localNames, final List<Token> captured, final Set<String> seen) {
        if (expr == null) return;
        switch (expr) {
            case Expr.MemberCall call -> {
                collectEvidenceCapture(call.witnessEvidenceToken(), localNames, captured, seen);
                collectEvidenceCaptures(call.evidenceArguments(), localNames, captured, seen);
                lambdaMethodCalls.add(new LambdaMemberKey(
                        call.resolvedOwnerName() == null
                                ? nominalName(call.receiver.getType())
                                : call.resolvedOwnerName(),
                        call.name.lexeme()));
                collectCapturedVariables(call.receiver, localNames, captured, seen);
                for (final var argument : call.arguments) {
                    collectCapturedVariables(argument, localNames, captured, seen);
                }
            }
            case Expr.Property property -> collectCapturedProperty(property, localNames, captured, seen);
            case Expr.PropertyAssignment assignment -> {
                final var owner = nominalName(assignment.property.receiver.getType());
                if (!assignment.property.resolvedAsProperty()) {
                    lambdaFieldWrites.add(new LambdaMemberKey(owner, assignment.property.name.lexeme()));
                }
                collectCapturedVariables(assignment.property.receiver, localNames, captured, seen);
                collectCapturedVariables(assignment.value, localNames, captured, seen);
            }
            case Expr.PropertyCompoundAssignment assignment -> {
                collectCapturedVariables(assignment.property.receiver, localNames, captured, seen);
                collectCapturedVariables(assignment.value, localNames, captured, seen);
            }
            case Expr.ArrayLiteral literal -> {
                for (final var element : literal.elements)
                    collectCapturedVariables(element, localNames, captured, seen);
            }
            case Expr.Index index -> {
                collectCapturedVariables(index.array, localNames, captured, seen);
                collectCapturedVariables(index.index, localNames, captured, seen);
            }
            case Expr.IndexAssignment assignment -> {
                collectCapturedVariables(assignment.array, localNames, captured, seen);
                collectCapturedVariables(assignment.index, localNames, captured, seen);
                collectCapturedVariables(assignment.value, localNames, captured, seen);
            }
            case Expr.Assignment assignment -> collectCapturedVariables(assignment.value, localNames, captured, seen);
            case Expr.CoalesceAssignment assignment ->
                collectCapturedVariables(assignment.value, localNames, captured, seen);
            case Expr.Binary binary -> {
                if (binary.synthesizedEqualityEvidence() != null) {
                    collectEvidenceCapture(
                            binary.synthesizedEqualityEvidence().forwardToken(), localNames, captured, seen);
                    collectEvidenceCaptures(
                            binary.synthesizedEqualityEvidence().prerequisiteEvidence(), localNames, captured, seen);
                }
                if (binary.hasContainerEquality()) {
                    collectEvidenceCapture(
                            binary.containerEqualityEvidence().forwardToken(), localNames, captured, seen);
                    collectEvidenceCaptures(
                            binary.containerEqualityEvidence().prerequisiteEvidence(), localNames, captured, seen);
                }
                collectCapturedVariables(binary.left, localNames, captured, seen);
                collectCapturedVariables(binary.right, localNames, captured, seen);
            }
            case Expr.Invoke invoke -> {
                collectEvidenceCaptures(invoke.evidenceArguments(), localNames, captured, seen);
                collectCapturedVariables(invoke.callee, localNames, captured, seen);
                for (final var argument : invoke.arguments) {
                    collectCapturedVariables(argument, localNames, captured, seen);
                }
            }
            case Expr.Call call -> {
                collectEvidenceCaptures(call.evidenceArguments(), localNames, captured, seen);
                if (call.implicitMemberCall() == null
                        && call.resolvedFunctionDeclaration() == null
                        && call.resolvedFunctionName() == null
                        && !call.resolvedGlobalCallee()) {
                    final var callee = call.resolvedSymbolToken();
                    final var calleeName = callee.lexeme();
                    if (callee.type() == TokenType.THIS
                            && call.resolvedCalleeType() != null
                            && !localNames.contains(calleeName)
                            && seen.add(calleeName)) {
                        captured.add(callee);
                        activeCaptureTypes.putIfAbsent(calleeName, call.resolvedCalleeType());
                    } else if (!localNames.contains(calleeName)
                            && (symbols.containsSymbol(callee) || symbols.containsAnySymbol(callee))) {
                        final var binding = lookupCapture(callee);
                        if (binding.lvt() != SymbolTable.GLOBAL
                                && functionView(binding.type()) != null
                                && seen.add(calleeName)) {
                            captured.add(callee);
                            final var captureType =
                                    call.genericFunctionType() == null ? binding.type() : call.genericFunctionType();
                            activeCaptureTypes.putIfAbsent(calleeName, captureType);
                        }
                    }
                }
                if (call.implicitMemberCall() != null) {
                    final var implicitCall = call.implicitMemberCall();
                    lambdaMethodCalls.add(new LambdaMemberKey(
                            implicitCall.resolvedOwnerName() == null
                                    ? nominalName(implicitCall.receiver.getType())
                                    : implicitCall.resolvedOwnerName(),
                            implicitCall.name.lexeme()));
                    collectCapturedVariables(implicitCall.receiver, localNames, captured, seen);
                }
                for (final var argument : call.arguments) {
                    collectCapturedVariables(argument, localNames, captured, seen);
                }
            }
            case Expr.Grouping grouping -> collectCapturedVariables(grouping.expression, localNames, captured, seen);
            case Expr.ValueBlock block -> {
                final var blockNames = new HashSet<>(localNames);
                for (final var statement : block.statements) {
                    collectCapturedVariables(statement, blockNames, captured, seen);
                    if (statement instanceof Stmt.Var variable) {
                        blockNames.add(variable.name().lexeme());
                    }
                }
                collectCapturedVariables(block.value, blockNames, captured, seen);
            }
            case Expr.If iff -> {
                collectCapturedVariables(iff.condition, localNames, captured, seen);
                collectCapturedVariables(
                        iff.thenExpr, namesWithConditionBindings(iff.condition, localNames), captured, seen);
                collectCapturedVariables(iff.elseExpr, localNames, captured, seen);
            }
            case Expr.Match match -> {
                collectCapturedVariables(match.scrutinee, localNames, captured, seen);
                for (final var arm : match.arms) {
                    final var armNames = new HashSet<>(localNames);
                    arm.pattern().bindingNames().forEach(name -> armNames.add(name.lexeme()));
                    if (arm.guard() != null) collectCapturedVariables(arm.guard(), armNames, captured, seen);
                    collectCapturedVariables(arm.expression(), armNames, captured, seen);
                }
                for (final var arm : match.effectArms) {
                    final var armNames = new HashSet<>(localNames);
                    arm.pattern().bindingNames().forEach(name -> armNames.add(name.lexeme()));
                    if (arm.suppressedBinding() != null)
                        armNames.add(arm.suppressedBinding().lexeme());
                    if (arm.guard() != null) collectCapturedVariables(arm.guard(), armNames, captured, seen);
                    final var bodyNames = new HashSet<>(armNames);
                    if (arm.resumeBinding() != null)
                        bodyNames.add(arm.resumeBinding().lexeme());
                    collectCapturedVariables(arm.expression(), bodyNames, captured, seen);
                }
                if (match.frameHandler() != null) {
                    collectCapturedVariables(match.frameHandler(), localNames, captured, seen);
                }
            }
            case Expr.Do doExpression -> collectCapturedVariables(doExpression.lowered(), localNames, captured, seen);
            case Expr.Pipe pipe -> {
                if (pipe.lowered() != null) {
                    collectCapturedVariables(pipe.lowered(), localNames, captured, seen);
                } else {
                    collectCapturedVariables(pipe.source, localNames, captured, seen);
                    collectCapturedVariables(pipe.stage, localNames, captured, seen);
                }
            }
            case Expr.Pipeline pipeline -> {
                if (pipeline.isComprehension() && pipeline.loweredExpression() != null) {
                    collectCapturedVariables(pipeline.loweredExpression(), localNames, captured, seen);
                } else {
                    collectCapturedVariables(pipeline.source, localNames, captured, seen);
                    for (final var stage : pipeline.stages) {
                        final var lambda = switch (stage) {
                            case Expr.PipelineStage.Map map -> map.lambda();
                            case Expr.PipelineStage.FlatMap flatMap -> flatMap.lambda();
                            case Expr.PipelineStage.Filter filter -> filter.lambda();
                            case Expr.PipelineStage.DropWhile dropWhile -> dropWhile.lambda();
                            case Expr.PipelineStage.TakeWhile takeWhile -> takeWhile.lambda();
                            case Expr.PipelineStage.Drop ignored39 -> null;
                            case Expr.PipelineStage.Take ignored40 -> null;
                            case Expr.PipelineStage.Collect ignored41 -> null;
                        };
                        if (lambda != null) {
                            collectCapturedVariables(lambda, localNames, captured, seen);
                        } else {
                            collectCapturedVariables(stage.expression(), localNames, captured, seen);
                        }
                    }
                }
            }
            case Expr.SumCaseTest test -> collectCapturedVariables(test.value, localNames, captured, seen);
            case Expr.Raise perform -> collectCapturedVariables(perform.effect, localNames, captured, seen);
            case Expr.Unsafe unsafe -> collectCapturedVariables(unsafe.expression, localNames, captured, seen);
            case Expr.Handle handle -> {
                collectCapturedVariables(handle.expression, localNames, captured, seen);
                if (handle.handler != null) {
                    collectCapturedVariables(handle.handler, localNames, captured, seen);
                }
                if (handle.frameHandler() != null) {
                    collectCapturedVariables(handle.frameHandler(), localNames, captured, seen);
                }
                if (handle.level3Body() != null) {
                    collectCapturedVariables(handle.level3Body(), localNames, captured, seen);
                }
                for (final var arm : handle.arms) {
                    final var armNames = new HashSet<>(localNames);
                    arm.pattern().bindingNames().forEach(name -> armNames.add(name.lexeme()));
                    if (arm.guard() != null) {
                        collectCapturedVariables(arm.guard(), armNames, captured, seen);
                    }
                    final var bodyNames = new HashSet<>(armNames);
                    if (arm.resumeBinding() != null)
                        bodyNames.add(arm.resumeBinding().lexeme());
                    collectCapturedVariables(arm.expression(), bodyNames, captured, seen);
                }
            }
            case Expr.HandlerLiteral handler ->
                collectCapturedVariables(handler.implementation, localNames, captured, seen);
            case Expr.HandlerDispatch dispatch -> {
                for (final var arm : dispatch.arms) {
                    final var armNames = new HashSet<>(localNames);
                    arm.pattern().bindingNames().forEach(name -> armNames.add(name.lexeme()));
                    if (arm.guard() != null) {
                        collectCapturedVariables(arm.guard(), armNames, captured, seen);
                    }
                    final var bodyNames = new HashSet<>(armNames);
                    if (arm.resumeBinding() != null)
                        bodyNames.add(arm.resumeBinding().lexeme());
                    collectCapturedVariables(arm.expression(), bodyNames, captured, seen);
                }
            }
            case Expr.Lambda lambda -> {
                final var nestedNames = new HashSet<>(localNames);
                for (final var param : lambda.parameterTokens()) nestedNames.add(param.lexeme());
                if (lambda.receiverSymbolToken() != null) {
                    nestedNames.add(lambda.receiverSymbolToken().lexeme());
                }
                collectCapturedVariables(lambda.body, nestedNames, captured, seen);
            }
            case Expr.AnonymousObject object ->
                object.initializers()
                        .forEach(initializer -> collectCapturedVariables(initializer, localNames, captured, seen));
            case Expr.ModelLiteral model ->
                model.assignments.forEach(
                        assignment -> collectCapturedVariables(assignment.value(), localNames, captured, seen));
            case Expr.SuffixedLiteral literal ->
                collectCapturedVariables(literal.factoryCall(), localNames, captured, seen);
            case Expr.Literal ignored42 -> {}
            case Expr.Logical logical -> {
                collectCapturedVariables(logical.left, localNames, captured, seen);
                collectCapturedVariables(logical.right, localNames, captured, seen);
            }
            case Expr.Unary unary -> collectCapturedVariables(unary.right, localNames, captured, seen);
            case Expr.Variable variable -> {
                collectEvidenceCaptures(variable.evidenceArguments(), localNames, captured, seen);
                if (variable.implicitFieldReceiver() != null) {
                    lambdaFieldReads.add(new LambdaMemberKey(variable.implicitFieldOwner(), variable.name.lexeme()));
                    collectCapturedVariables(variable.implicitFieldReceiver(), localNames, captured, seen);
                    return;
                }
                if (variable.implicitPropertyReceiver() != null) {
                    collectCapturedVariables(variable.implicitPropertyReceiver(), localNames, captured, seen);
                    return;
                }
                final var sourceName = variable.name.lexeme();
                final var resolvedName = variable.resolvedSymbolToken();
                if (localNames.contains(sourceName)) return;
                if (localNames.contains(resolvedName.lexeme())) return;
                if (variable.name.type() == TokenType.THIS && variable.getType() != null) {
                    final var captureName = resolvedName.lexeme();
                    if (seen.add(captureName)) {
                        captured.add(resolvedName);
                        activeCaptureTypes.putIfAbsent(captureName, variable.getType());
                    }
                    return;
                }
                if (variable.resolvedFunctionDeclaration() != null) return;
                if ((symbols.containsSymbol(resolvedName) || symbols.containsAnySymbol(resolvedName))
                        && lookupCapture(resolvedName).lvt() != SymbolTable.GLOBAL
                        && seen.add(resolvedName.lexeme())) {
                    captured.add(resolvedName);
                    final var captureType = variable.getType() != null
                            ? variable.getType()
                            : lookupCapture(resolvedName).type();
                    activeCaptureTypes.putIfAbsent(resolvedName.lexeme(), captureType);
                }
            }
            default -> {}
        }
    }

    private void collectEvidenceCaptures(
            final List<Expr.EvidenceArgument> arguments,
            final Set<String> localNames,
            final List<Token> captured,
            final Set<String> seen) {
        for (final var argument : arguments) {
            collectEvidenceCapture(argument.forwardToken(), localNames, captured, seen);
            collectEvidenceCaptures(argument.prerequisiteEvidence(), localNames, captured, seen);
        }
    }

    private void collectEvidenceCapture(
            final Token token, final Set<String> localNames, final List<Token> captured, final Set<String> seen) {
        if (token == null || localNames.contains(token.lexeme()) || !seen.add(token.lexeme())) return;
        captured.add(token);
        activeCaptureTypes.putIfAbsent(token.lexeme(), TypeDescriptor.ofName("java.lang.invoke.MethodHandle"));
    }

    private void collectCapturedProperty(
            final Expr.Property property,
            final Set<String> localNames,
            final List<Token> captured,
            final Set<String> seen) {
        if (property.extensionCall() == null
                && property.intrinsicOperation() == null
                && !property.resolvedAsProperty()) {
            lambdaFieldReads.add(new LambdaMemberKey(nominalName(property.receiver.getType()), property.name.lexeme()));
        }
        collectCapturedVariables(property.receiver, localNames, captured, seen);
    }

    private void collectFunctionAdapters(final Expr.Call call) {
        final var genericType = call.genericFunctionType();
        if (genericType == null) return;

        for (int i = 0; i < call.arguments.size(); i++) {
            final var expected = call.variadicElementType() != null && i >= call.variadicFixedArity()
                    ? ((ArrayDescriptor) genericType.parameters().getLast()).elementType()
                    : genericType.parameters().get(i);
            final var actual = call.arguments.get(i).getType();
            if (TypeSubstitution.containsTypeParameter(expected)) {
                collectFunctionAdapters(actual, TypeSubstitution.erase(expected));
            }
        }

        if (TypeSubstitution.containsTypeParameter(genericType.returnType())) {
            collectFunctionAdapters(TypeSubstitution.erase(genericType.returnType()), call.getType());
        }
    }

    private void collectMemberCallAdapters(final Expr.MemberCall call) {
        if (call.witnessEvidenceToken() != null) {
            final var witnessType = call.witnessFactoryType();
            final var receiverOffset = call.witnessEvidenceHasReceiver() ? 1 : 0;
            for (int index = 0; index < call.arguments.size(); index++) {
                collectFunctionAdapters(
                        call.arguments.get(index).getType(),
                        TypeSubstitution.erase(witnessType.parameters().get(index + receiverOffset)));
            }
            return;
        }

        if (call.witnessMethodName() != null) {
            final var helperType = call.witnessMethodType();
            final var receiverOffset = call.witnessMethodHasReceiver() ? 1 : 0;
            for (int index = 0; index < call.arguments.size(); index++) {
                collectFunctionAdapters(
                        call.arguments.get(index).getType(),
                        TypeSubstitution.erase(helperType.parameters().get(index + receiverOffset)));
            }
            collectFunctionAdapters(TypeSubstitution.erase(helperType.returnType()), call.getType());
            return;
        }

        final var extensionMethod = call.resolvedExtensionMethod();
        if (extensionMethod != null) {
            final var parameters = extensionMethod.typeDescriptor().parameters();
            final var variadic = extensionMethod.variadic();
            final var fixedArity = extensionMethod.fixedCallArity();
            for (int i = 0; i < call.arguments.size(); i++) {
                final var expected = variadic && i >= fixedArity
                        ? ((ArrayDescriptor) parameters.getLast()).elementType()
                        : parameters.get(i + 1);
                collectFunctionAdapters(call.arguments.get(i).getType(), TypeSubstitution.erase(expected));
            }
            if (call.resolvedDescriptor() != null
                    && TypeSubstitution.containsTypeParameter(
                            extensionMethod.typeDescriptor().returnType())) {
                collectFunctionAdapters(
                        TypeSubstitution.erase(extensionMethod.typeDescriptor().returnType()),
                        call.resolvedDescriptor().returnType());
            }
            return;
        }

        if (call.name.lexeme().equals("new") && call.receiver instanceof Expr.Variable typeName) {
            final var declaration =
                    classes.get(call.resolvedClassName() != null ? call.resolvedClassName() : typeName.name.lexeme());
            if (declaration == null) return;
            final var constructorTypes = declaration.canonicalConstructorTypes();
            for (int i = 0; i < Math.min(call.arguments.size(), constructorTypes.size()); i++) {
                collectFunctionAdapters(
                        call.arguments.get(i).getType(), TypeSubstitution.erase(constructorTypes.get(i)));
            }
            return;
        }

        if (call.resolvedClassName() != null) {
            final var declaration = classes.get(call.resolvedClassName());
            final var constructor = declaration == null
                    ? null
                    : declaration.namedConstructors().stream()
                            .filter(candidate -> candidate.name().lexeme().equals(call.name.lexeme()))
                            .findFirst()
                            .orElse(null);
            if (constructor != null) {
                final var parameters = constructor.typeDescriptor().parameters();
                final var fixedArity = parameters.size() - (constructor.variadic() ? 1 : 0);
                for (int i = 0; i < call.arguments.size(); i++) {
                    final var expected = constructor.variadic() && i >= fixedArity
                            ? ((ArrayDescriptor) parameters.getLast()).elementType()
                            : parameters.get(i);
                    collectFunctionAdapters(call.arguments.get(i).getType(), TypeSubstitution.erase(expected));
                }
                return;
            }
        }

        final var resolvedContractMethod = call.resolvedContractMethod();
        if (resolvedContractMethod != null) {
            final var descriptor = resolvedContractMethod.typeDescriptor();
            final var variadic = resolvedContractMethod.variadic();
            final var fixedArity = Stmt.fixedArity(resolvedContractMethod.parameters(), variadic);
            for (int i = 0; i < call.arguments.size(); i++) {
                final var expected = variadic && i >= fixedArity
                        ? ((ArrayDescriptor) descriptor.parameters().getLast()).elementType()
                        : descriptor.parameters().get(i);
                collectFunctionAdapters(call.arguments.get(i).getType(), TypeSubstitution.erase(expected));
            }
            if (call.resolvedDescriptor() != null && TypeSubstitution.containsTypeParameter(descriptor.returnType())) {
                collectFunctionAdapters(
                        TypeSubstitution.erase(descriptor.returnType()),
                        call.resolvedDescriptor().returnType());
            }
            return;
        }

        final var ownerName = nominalName(call.receiver.getType());
        final var classDeclaration = classes.get(ownerName);
        final var contractDeclaration = contracts.get(ownerName);
        final var classMethod = classDeclaration == null ? null : classMethod(classDeclaration, call.name.lexeme());
        final var contractMethod =
                classDeclaration == null ? contractMethod(contractDeclaration, call.name.lexeme()) : null;
        if (classMethod == null && contractMethod == null) return;
        final var methodParameters = classMethod != null
                ? classMethod.typeDescriptor().parameters()
                : contractMethod.typeDescriptor().parameters();
        final var variadic = classMethod != null ? classMethod.variadic() : contractMethod.variadic();
        final var fixedArity = methodParameters.size() - (variadic ? 1 : 0);
        final var methodReturnType = classMethod != null
                ? classMethod.typeDescriptor().returnType()
                : contractMethod.typeDescriptor().returnType();

        for (int i = 0; i < call.arguments.size(); i++) {
            final var expected = variadic && i >= fixedArity
                    ? ((ArrayDescriptor) methodParameters.getLast()).elementType()
                    : methodParameters.get(i);
            collectFunctionAdapters(call.arguments.get(i).getType(), TypeSubstitution.erase(expected));
        }
        if (call.resolvedDescriptor() != null) {
            collectFunctionAdapters(
                    TypeSubstitution.erase(methodReturnType),
                    call.resolvedDescriptor().returnType());
        }
    }

    private void collectFieldReadAdapter(final Expr.Property property) {
        final var declaration = classes.get(nominalName(property.receiver.getType()));
        if (declaration == null) {
            final var contract = contracts.get(nominalName(property.receiver.getType()));
            if (contract == null) return;
            contract.properties().stream()
                    .filter(candidate -> candidate.name().lexeme().equals(property.name.lexeme()))
                    .findFirst()
                    .ifPresent(candidate ->
                            collectFunctionAdapters(TypeSubstitution.erase(candidate.type()), property.getType()));
            return;
        }
        final var classProperty = declaration.properties().stream()
                .filter(candidate -> candidate.name().lexeme().equals(property.name.lexeme()))
                .findFirst()
                .orElse(null);
        if (classProperty != null) {
            collectFunctionAdapters(TypeSubstitution.erase(classProperty.type()), property.getType());
            return;
        }
        final var field = field(declaration, property.name.lexeme());
        if (field != null) {
            collectFunctionAdapters(TypeSubstitution.erase(field.type()), property.getType());
        }
    }

    private void collectFieldWriteAdapter(final Expr.PropertyAssignment assignment) {
        final var property = assignment.property;
        final var declaration = classes.get(nominalName(property.receiver.getType()));
        if (declaration == null) {
            final var contract = contracts.get(nominalName(property.receiver.getType()));
            if (contract != null) {
                contract.properties().stream()
                        .filter(candidate -> candidate.name().lexeme().equals(property.name.lexeme()))
                        .findFirst()
                        .ifPresent(candidate -> collectFunctionAdapters(
                                assignment.value.getType(), TypeSubstitution.erase(candidate.type())));
            }
            return;
        }
        final var classProperty = declaration.properties().stream()
                .filter(candidate -> candidate.name().lexeme().equals(property.name.lexeme()))
                .findFirst()
                .orElse(null);
        if (classProperty != null) {
            collectFunctionAdapters(assignment.value.getType(), TypeSubstitution.erase(classProperty.type()));
            return;
        }
        final var field = field(declaration, property.name.lexeme());
        if (field != null) {
            collectFunctionAdapters(assignment.value.getType(), TypeSubstitution.erase(field.type()));
        }
    }

    private void collectContractBridgeAdapters(final Stmt.ClassDecl declaration) {
        for (final var applied : ContractComposition.forClass(contracts, declaration)) {
            final var contract = applied.declaration();
            for (final var required : contract.methods()) {
                final var requiredType = (FunctionDescriptor)
                        TypeSubstitution.substitute(required.typeDescriptor(), applied.substitutions());
                final var implementation = declaration.methods().stream()
                        .filter(method ->
                                method.name().lexeme().equals(required.name().lexeme()))
                        .findFirst()
                        .orElse(null);
                if (implementation == null) continue;
                for (int i = 0;
                        i
                                < Math.min(
                                        requiredType.arity(),
                                        implementation.typeDescriptor().arity());
                        i++) {
                    collectFunctionAdapters(
                            TypeSubstitution.erase(requiredType.parameters().get(i)),
                            implementation.typeDescriptor().parameters().get(i));
                }
                collectFunctionAdapters(
                        implementation.typeDescriptor().returnType(),
                        TypeSubstitution.erase(requiredType.returnType()));
            }
            for (final var required : contract.properties()) {
                final var requiredType = TypeSubstitution.substitute(required.type(), applied.substitutions());
                final var implementation = declaration.properties().stream()
                        .filter(property ->
                                property.name().lexeme().equals(required.name().lexeme()))
                        .findFirst()
                        .orElse(null);
                if (implementation == null) continue;
                collectFunctionAdapters(implementation.type(), TypeSubstitution.erase(requiredType));
                if (required.isMutating()) {
                    collectFunctionAdapters(TypeSubstitution.erase(requiredType), implementation.type());
                }
            }
        }
    }

    private Stmt.Method classMethod(final Stmt.ClassDecl declaration, final String name) {
        return declaration.methods().stream()
                .filter(method -> method.name().lexeme().equals(name))
                .findFirst()
                .orElse(null);
    }

    private Stmt.ContractMethod contractMethod(final Stmt.ContractDecl declaration, final String name) {
        if (declaration == null) return null;
        return declaration.methods().stream()
                .filter(method -> method.name().lexeme().equals(name))
                .findFirst()
                .orElse(null);
    }

    private Stmt.Field field(final Stmt.ClassDecl declaration, final String name) {
        return declaration.fields().stream()
                .filter(candidate -> candidate.name().lexeme().equals(name))
                .findFirst()
                .orElse(null);
    }

    private String nominalName(final TypeDescriptor type) {
        var baseType = type instanceof ReferenceDescriptor reference ? reference.baseType() : type;
        if (baseType instanceof GenericDescriptor generic) baseType = generic.baseType();
        return baseType instanceof NominalDescriptor nominal ? nominal.name() : "";
    }

    private void collectFunctionAdapters(final TypeDescriptor sourceType, final TypeDescriptor targetType) {
        if (sourceType == null || targetType == null) return;
        final var source = functionView(sourceType);
        final var target = functionView(targetType);
        if (source == null || target == null) return;
        final var erasedSource = (FunctionDescriptor) TypeSubstitution.erase(source);
        final var erasedTarget = (FunctionDescriptor) TypeSubstitution.erase(target);
        addTypedShape(erasedSource);
        addTypedShape(erasedTarget);
        if (isCanonicalObjectShape(erasedSource)) addObjectShape(erasedSource);
        if (isCanonicalObjectShape(erasedTarget)) addObjectShape(erasedTarget);

        // ZEP-0199 stage 3: a typed value crossing into its own `Object` shape can use the typed
        // shape's super-interface bridge instead of a standalone adapter. A provider that already
        // compiled the typed shape without the bridge forbids that, so the adapter path remains.
        if (!erasedSource.hasHiddenSlots()
                && !erasedTarget.hasHiddenSlots()
                && isObjectShapeOf(erasedSource, erasedTarget)) {
            final var sourceKey = FunctionShapeKey.of(erasedSource);
            if (bridgeAllowedFor(sourceKey)) {
                objectBridgeDemand.add(sourceKey);
                return;
            }
            registerFunctionAdapter(source, target);
            addObjectShape(erasedTarget);
            return;
        }

        if (!registerFunctionAdapter(source, target)) return;

        if (isNullableFunctionView(sourceType) && isNullableFunctionView(targetType)) {
            final var erasedNullableSource = (FunctionDescriptor) TypeSubstitution.erase(source);
            final var erasedNullableTarget = (FunctionDescriptor) TypeSubstitution.erase(target);
            final var key = adapterKey(erasedNullableSource, erasedNullableTarget);
            nullableFunctionAdapters.computeIfAbsent(
                    key,
                    ignored43 -> new FunctionAdapterDefinition(
                            erasedNullableSource, erasedNullableTarget, stableAdapterName("$nullableAdapter$", key)));
        }

        if (target.receiverType() != null) {
            collectFunctionAdapters(target.receiverType(), source.receiverType());
        }
        for (int i = 0; i < target.arity(); i++) {
            collectFunctionAdapters(
                    target.parameters().get(i), source.parameters().get(i));
        }
        collectFunctionAdapters(source.returnType(), target.returnType());
    }

    private FunctionDescriptor functionView(final TypeDescriptor type) {
        final var resolved = NewtypeRepresentations.resolve(type);
        if (!resolved.equals(type)) return functionView(resolved);
        return switch (type) {
            case FunctionDescriptor function -> function;
            case NullableDescriptor nullable -> functionView(nullable.baseType());
            case ReferenceDescriptor reference -> functionView(reference.baseType());
            default -> null;
        };
    }

    private boolean isNullableFunctionView(final TypeDescriptor type) {
        return switch (type) {
            case NullableDescriptor nullable ->
                functionView(nullable.baseType()) != null || isNullableFunctionView(nullable.baseType());
            case ReferenceDescriptor reference -> isNullableFunctionView(reference.baseType());
            default -> false;
        };
    }

    private boolean registerFunctionAdapter(final FunctionDescriptor source, final FunctionDescriptor target) {
        if (source.hasHiddenSlots() || target.hasHiddenSlots()) return false;
        final var erasedSource = (FunctionDescriptor) TypeSubstitution.erase(source);
        final var erasedTarget = (FunctionDescriptor) TypeSubstitution.erase(target);
        final var key = adapterKey(erasedSource, erasedTarget);
        if (key.sourceInterface().equals(key.targetInterface()) && key.sourceVoid() == key.targetVoid()) {
            return false;
        }
        functionAdapters.computeIfAbsent(
                key,
                ignored44 ->
                        new FunctionAdapterDefinition(erasedSource, erasedTarget, stableAdapterName("$adapter$", key)));
        return true;
    }

    /// ZEP-0199 stage 3: register a typed shape exactly once.
    private void addTypedShape(final FunctionDescriptor erasedFunction) {
        final var key = FunctionShapeKey.of(erasedFunction);
        registerShapeName(key);
        functionShapes.putIfAbsent(key, erasedFunction);
    }

    /// ZEP-0199 stage 3: register a demanded `Object`-shaped interface independently of the typed
    /// shapes. The interface is emitted only when an adapter or a typed-shape bridge needs it.
    private void addObjectShape(final FunctionDescriptor erasedFunction) {
        final var objectShape = isCanonicalObjectShape(erasedFunction) ? erasedFunction : objectShapeOf(erasedFunction);
        final var key = FunctionShapeKey.of(objectShape);
        registerShapeName(key);
        objectShapes.putIfAbsent(key, objectShape);
    }

    /// ZEP-0199 stage 4: bind one rendered name to its shape key and reject a collision with
    /// another shape in this build or with a name recorded by a provider index. The shortened
    /// name keeps a 16-hex content prefix, so a collision is checked rather than assumed away.
    private void registerShapeName(final FunctionShapeKey key) {
        final var interfaceName = FunctionShapeNames.interfaceName(key);
        final var providerEncoding = providerEncodingsByShapeName.get(interfaceName);
        if (providerEncoding != null && !providerEncoding.equals(key.canonicalEncoding())) {
            throw new IllegalStateException("Function shape name collision with a provider index: "
                    + interfaceName + " is recorded for " + providerEncoding
                    + " and names " + key.canonicalEncoding());
        }
        final var providerName = providerShapeNames.get(key.canonicalEncoding());
        if (providerName != null && !providerName.equals(interfaceName)) {
            throw new IllegalStateException("Provider index names " + key.canonicalEncoding() + " as " + providerName
                    + " but this compiler renders " + interfaceName);
        }
        final var previousKey = functionShapeNames.putIfAbsent(interfaceName, key);
        if (previousKey != null && !previousKey.equals(key)) {
            throw new IllegalStateException("Function shape digest collision for " + interfaceName);
        }
    }

    /// Whether this compilation may attach the `Object` super-interface and bridge to a typed
    /// shape. A provider index that reports the shape without the bridge forbids it; an unknown
    /// shape is emitted by this compilation, which is free to add the bridge.
    private boolean bridgeAllowedFor(final FunctionShapeKey key) {
        final var provider = providerShapeFlags.get(key.canonicalEncoding());
        return provider == null || provider;
    }

    private void finalizeFunctionShapes() {
        for (final var key : List.copyOf(functionShapes.keySet())) {
            final var descriptor = functionShapes.get(key);
            final var provider = providerShapeFlags.get(key.canonicalEncoding());
            final var bridge =
                    !descriptor.hasHiddenSlots() && (provider != null ? provider : objectBridgeDemand.contains(key));
            if (!bridge) continue;
            bridgedShapes.add(key);
            addObjectShape(objectShapeOf(descriptor));
        }
        functionShapes.putAll(objectShapes);
    }

    static FunctionDescriptor objectShapeOf(final FunctionDescriptor type) {
        final var objectType = TypeDescriptor.ofName("java.lang.Object");
        final List<TypeDescriptor> objectParameters = Collections.nCopies(type.arity(), objectType);
        return type.receiverType() == null
                ? TypeDescriptor.functionWithEffectsOf(type.name(), objectType, objectParameters, List.of(), List.of())
                : TypeDescriptor.receiverFunctionOf(
                        type.name(), objectType, objectType, objectParameters, List.of(), List.of());
    }

    static boolean isObjectShapeOf(final FunctionDescriptor source, final FunctionDescriptor target) {
        return FunctionShapeKey.of(objectShapeOf(source)).equals(FunctionShapeKey.of(target));
    }

    /// The canonical `Object` shape of an arity: every parameter and the result are
    /// `java.lang.Object`. A partially erased shape such as `(Object) -> Unit` is not this shape;
    /// its own `Object` form is a separate interface.
    private static boolean isCanonicalObjectShape(final FunctionDescriptor type) {
        if (type.hasHiddenSlots()) return false;
        if (type.receiverType() != null && !isJavaObject(type.receiverType())) return false;
        for (final var parameter : type.parameters()) {
            if (!isJavaObject(parameter)) return false;
        }
        return isJavaObject(type.returnType());
    }

    private static boolean isJavaObject(final TypeDescriptor type) {
        return type instanceof NominalDescriptor nominal && nominal.name().equals("java.lang.Object");
    }

    private static FunctionAdapterKey adapterKey(final FunctionDescriptor source, final FunctionDescriptor target) {
        return new FunctionAdapterKey(
                TypeDescriptor.toJavaClassDesc(source).descriptorString(),
                TypeDescriptor.toJavaClassDesc(target).descriptorString(),
                TypeDescriptor.isVoidResult(source.returnType()),
                TypeDescriptor.isVoidResult(target.returnType()),
                source.hiddenEvidenceCount(),
                source.hiddenDescriptorCount(),
                target.hiddenEvidenceCount(),
                target.hiddenDescriptorCount());
    }

    /// Adapter names come from the canonical key, not from registration order, so two builds that
    /// discover the same adapter in a different order still emit the same holder methods.
    private String stableAdapterName(final String prefix, final FunctionAdapterKey key) {
        final var encoding = key.sourceInterface() + "|" + key.sourceVoid() + "|"
                + key.sourceEvidence() + "|" + key.sourceDescriptors() + "->"
                + key.targetInterface() + "|" + key.targetVoid() + "|"
                + key.targetEvidence() + "|" + key.targetDescriptors();
        final var digest = sha256(encoding);
        final var name = prefix + HexFormat.of().formatHex(digest, 0, 8);
        final var previous = adapterNames.putIfAbsent(name, key);
        if (previous != null && !previous.equals(key)) {
            throw new IllegalStateException("Function adapter name collision for " + name);
        }
        return name;
    }

    private static byte[] sha256(final String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (final NoSuchAlgorithmException exception) {
            throw new AssertionError("SHA-256 is required by the Java platform", exception);
        }
    }

    private Bind lookupCapture(final Token name) {
        return symbols.containsSymbol(name) ? symbols.getSymbol(name) : symbols.getAnySymbol(name);
    }
}
