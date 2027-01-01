package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.diagnostic.RunDiagnostics;
import com.maruseron.zeron.domain.FunctionBindingRegistry;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.IntrinsicRegistry;
import com.maruseron.zeron.domain.IterationProtocol;
import com.maruseron.zeron.domain.JavaClassPath;
import com.maruseron.zeron.domain.ScopeIdAllocator;
import com.maruseron.zeron.domain.SinkProtocol;
import com.maruseron.zeron.domain.SymbolTable;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeParameterDescriptor;
import com.maruseron.zeron.domain.TypeSubstitution;
import com.maruseron.zeron.scan.Token;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

final class ResolutionContext {
    record PendingReifiedSelection(
            List<TypeParameterDescriptor> typeParameters,
            Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
            Token where,
            List<List<TypeParameterDescriptor>> inferableScopes,
            Consumer<List<TypeDescriptor>> setter) {}

    private record OpeningScope(Set<TypeParameterDescriptor> binders, Set<Token> locals) {}

    final RunDiagnostics runDiagnostics;
    final ResolutionDiagnostics diagnostics;
    final SymbolTable<Stmt> symbols;
    final Set<String> types = new HashSet<>();
    final Map<String, Stmt.ClassDecl> classes = new LinkedHashMap<>();
    final Map<String, Stmt.ExternalClass> externalClasses = new LinkedHashMap<>();
    final Map<String, Stmt.ContractDecl> contracts = new LinkedHashMap<>();
    final Map<String, String> typePackages = new LinkedHashMap<>();
    final Map<String, Stmt.SumDecl> sums = new LinkedHashMap<>();
    final Map<String, Stmt.ProductDecl> products = new LinkedHashMap<>();
    final Map<String, Stmt.NewtypeDecl> newtypes = new LinkedHashMap<>();
    final Map<String, Stmt.EffectAliasDecl> effectAliases = new LinkedHashMap<>();
    /// Deep-immutability facts pinned by the libraries this compilation was resolved against
    /// (ZEP-0196). These take precedence over reconstructed library declarations.
    final Map<String, com.maruseron.zeron.domain.ZeronLibraryIndex.ImmutabilityFactExport> libraryImmutabilityFacts;
    /// Public nominal types defined by the compiled libraries this compilation uses. Their pinned
    /// facts are authoritative; a missing fact means "not immutable".
    final Set<String> libraryTypes;
    boolean representationContext;
    boolean entryAwaits;
    /// Sums whose case constructors may currently be named without qualification. Only the arms
    /// of a match over a concrete sum introduce one; unqualified case construction is not a
    /// package-level facility.
    private final Deque<Stmt.SumDecl> unqualifiedSumCaseScopes = new ArrayDeque<>();
    final Map<String, Stmt.AnnotationDeclaration> annotationDeclarations = new LinkedHashMap<>();
    final List<TypeClassEvidence.WitnessEntry> typeClassWitnesses = new ArrayList<>();
    final Deque<Set<String>> selectedWitnessBundles = new ArrayDeque<>();
    /// ZEP-0232: qualified witness declaration keys explicitly selected by an applied witness
    /// reference. Evidence selection sees only the key named for the current binder.
    final Deque<Set<String>> explicitWitnessKeys = new ArrayDeque<>();
    final Map<String, Stmt.FunctionDeclaration> functions = new LinkedHashMap<>();
    final Map<String, List<Stmt.ExtensionMethod>> extensionMethods = new LinkedHashMap<>();
    final Map<String, Stmt.Var> topLevelValues = new LinkedHashMap<>();
    final Map<Stmt.Function, PredicateResolver.PredicateInfo> predicateInfos = new IdentityHashMap<>();
    /// ZEP-0144 parameter refinement formulas, displays, and API-index encodings.
    final Map<Stmt.FunctionDeclaration, ParameterRefinementResolver.ParameterRefinementInfo> parameterRefinements =
            new IdentityHashMap<>();
    final Map<Token, List<String>> parameterRefinementDetails = new IdentityHashMap<>();
    /// ZEP-0256 return refinement formulas, displays, and API-index encodings.
    final Map<Stmt.FunctionDeclaration, ReturnRefinementResolver.ReturnRefinementInfo> returnRefinements =
            new IdentityHashMap<>();
    final Map<Token, String> returnRefinementDetails = new IdentityHashMap<>();
    final Set<Expr> checkedRefinementCalls = Collections.newSetFromMap(new IdentityHashMap<>());
    final Map<Stmt.Function, PredicateResolver.PredicateLocation> predicateLocations = new IdentityHashMap<>();
    final Set<Stmt.Function> failedPredicates = Collections.newSetFromMap(new IdentityHashMap<>());
    final Map<String, Token> topLevelValueSymbols = new LinkedHashMap<>();
    final IdentityHashMap<Stmt.Var, Token> topLevelTokensByDeclaration = new IdentityHashMap<>();
    final Map<String, Token> functionSymbolTokens = new LinkedHashMap<>();
    final IdentityHashMap<Token, String> functionNamesByDeclaration = new IdentityHashMap<>();
    final IdentityHashMap<Stmt.ExternalFunction, FunctionBindingRegistry.Binding> externalFunctionBindings =
            new IdentityHashMap<>();
    final IdentityHashMap<Stmt.Function, String> higherKindedImplementationOwners = new IdentityHashMap<>();
    final Map<Token, TypeDescriptor> iterationElementTypes = new IdentityHashMap<>();
    final Map<Token, IterationProtocol> iterationProtocols = new IdentityHashMap<>();
    final Map<Token, SinkProtocol> sinkProtocols = new IdentityHashMap<>();
    final Map<Token, Token> referenceTargets = new IdentityHashMap<>();
    final IdentityHashMap<Token, LinkedHashSet<Token>> referenceUsesByTarget = new IdentityHashMap<>();
    final Map<Token, String> loopRangeDetails = new IdentityHashMap<>();
    int rangeSnapshotCounter;
    final ScopeIdAllocator scopeIds = new ScopeIdAllocator();
    final Set<Token> mutableUses = new java.util.LinkedHashSet<>();
    final Set<Token> reassignedBindings = new java.util.LinkedHashSet<>();
    final Set<String> reassignedBindingNames = new java.util.LinkedHashSet<>();
    final Set<Stmt.Function> newtypeWitnessHelpers = Collections.newSetFromMap(new IdentityHashMap<>());
    final Map<Token, TypeDescriptor> referenceTypes = new IdentityHashMap<>();
    /// ZEP-0253: same-contract method variants called by each contract default body.
    final Map<Stmt.ContractMethod, Set<Stmt.ContractMethod>> contractDefaultDependencies = new IdentityHashMap<>();
    /// ZEP-0253: contract method slots that each generic type parameter actually uses.
    final Map<TypeParameterDescriptor, Set<Integer>> requiredContractMethodSlots = new IdentityHashMap<>();
    final Map<Token, FunctionDescriptor> callSiteFunctionTypes = new IdentityHashMap<>();
    private final Deque<OpeningScope> openingScopes = new ArrayDeque<>();
    boolean resolvingOpeningCondition;
    Map<TypeParameterDescriptor, TypeDescriptor> activeTypeSubstitutions = Map.of();
    private final Deque<List<TypeParameterDescriptor>> inferableReifiedScopes = new ArrayDeque<>();
    private final Map<Expr, PendingReifiedSelection> pendingReifiedSelections = new IdentityHashMap<>();
    final List<Expr.Lambda> resolvedLambdas = new ArrayList<>();
    private final Set<Expr.Lambda> trackedLambdas = Collections.newSetFromMap(new IdentityHashMap<>());
    final IdentityHashMap<Stmt, String> sourcePathsByDeclaration = new IdentityHashMap<>();
    final IdentityHashMap<Stmt, String> namespaceNamesByDeclaration = new IdentityHashMap<>();
    final Map<String, String> namespaceMemberPackages = new LinkedHashMap<>();
    final Set<String> namespaces = new LinkedHashSet<>();
    final Map<String, String> declarationPackages = new LinkedHashMap<>();
    final IdentityHashMap<Token, String> sourcePathsByToken = new IdentityHashMap<>();
    final TypeCompatibility typeCompatibility = new TypeCompatibility(classes, contracts);
    final EffectHierarchy effectHierarchy = new EffectHierarchy(classes);
    final IntrinsicRegistry intrinsics = IntrinsicRegistry.standard();
    final JavaClassPath javaClassPath;
    final Map<String, Optional<JavaSamResolver.SamShape>> javaSamShapes = new HashMap<>();
    final ImportResolver importResolver;
    final TopLevelValuePlanner topLevelValuePlanner;
    final DeclarationRegistry declarationRegistrar;
    final FunctionResolutionFrame frame = new FunctionResolutionFrame();
    final ScopedFlow scopedFlow = new ScopedFlow(this);
    /// ZEP-0222 affinity: affine declarations and their per-path moved state.
    final AffinityFlow affinityFlow = new AffinityFlow(this);
    final StatementResolver statementResolver;
    final CallResolver callResolver;
    String packageName;
    String entrySourcePath;
    ImportResolver.ImportEnvironment currentImports = new ImportResolver.ImportEnvironment(
            Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), List.of(), List.of(), List.of());
    Set<String> invalidImportAliases = Set.of();
    String currentSourcePath;
    String currentNamespaceName;

    ResolutionContext(
            final String packageName,
            final JavaClassPath javaClassPath,
            final FunctionBindingRegistry functionBindings) {
        this(packageName, javaClassPath, functionBindings, Map.of(), Set.of());
    }

    ResolutionContext(
            final String packageName,
            final JavaClassPath javaClassPath,
            final FunctionBindingRegistry functionBindings,
            final Map<String, com.maruseron.zeron.domain.ZeronLibraryIndex.ImmutabilityFactExport>
                    libraryImmutabilityFacts,
            final Set<String> libraryTypes) {
        this(
                packageName,
                javaClassPath,
                functionBindings,
                libraryImmutabilityFacts,
                libraryTypes,
                new RunDiagnostics());
    }

    ResolutionContext(
            final String packageName,
            final JavaClassPath javaClassPath,
            final FunctionBindingRegistry functionBindings,
            final Map<String, com.maruseron.zeron.domain.ZeronLibraryIndex.ImmutabilityFactExport>
                    libraryImmutabilityFacts,
            final Set<String> libraryTypes,
            final RunDiagnostics runDiagnostics) {
        this.runDiagnostics = runDiagnostics == null ? new RunDiagnostics() : runDiagnostics;
        this.diagnostics = new ResolutionDiagnostics(this.runDiagnostics);
        this.symbols = new SymbolTable<Stmt>(this.runDiagnostics, this.diagnostics::abort);
        this.packageName = packageName == null ? "" : packageName;
        this.libraryImmutabilityFacts = Map.copyOf(libraryImmutabilityFacts);
        this.libraryTypes = Set.copyOf(libraryTypes);
        this.javaClassPath = Objects.requireNonNull(javaClassPath);
        importResolver = new ImportResolver(
                types,
                classes,
                contracts,
                sums,
                functions,
                extensionMethods,
                topLevelValues,
                annotationDeclarations,
                declarationPackages,
                namespaceMemberPackages,
                namespaces,
                javaClassPath,
                effectAliases,
                diagnostics);
        topLevelValuePlanner = new TopLevelValuePlanner(topLevelValues, namespaces, diagnostics);
        declarationRegistrar = new DeclarationRegistry(
                types,
                classes,
                externalClasses,
                contracts,
                sums,
                products,
                newtypes,
                effectAliases,
                functions,
                extensionMethods,
                topLevelValues,
                topLevelValueSymbols,
                topLevelTokensByDeclaration,
                functionSymbolTokens,
                functionNamesByDeclaration,
                externalFunctionBindings,
                symbols,
                javaClassPath,
                Objects.requireNonNull(functionBindings),
                diagnostics,
                scopeIds);
        declarationRegistrar.registerRuntimeCont();
        typePackages.put("zeron.runtime.Cont", "zeron.runtime");
        statementResolver = new StatementResolver(this);
        callResolver = new CallResolver(this);
    }

    void recoverAfterDeclarationFailure() {
        symbols.unwindScopesTo(0);
        frame.flowWriteScopes.clear();
        frame.loopFlows.clear();
        frame.expectedReturnTypes.clear();
        frame.flowState = new FlowState();
        frame.loopDepth = 0;
        frame.currentClassName = null;
        frame.currentMethodOwner = null;
        frame.initializerVisibleFields = null;
        frame.dataInitializerOwner = null;
        frame.dataInitializerWritableFields = java.util.Map.of();
        openingScopes.clear();
        unqualifiedSumCaseScopes.clear();
        resolvingOpeningCondition = false;
    }

    void pushUnqualifiedSumCases(final Stmt.SumDecl sum) {
        unqualifiedSumCaseScopes.push(sum);
    }

    void popUnqualifiedSumCases() {
        unqualifiedSumCaseScopes.pop();
    }

    List<Stmt.SumDecl> unqualifiedSumCaseScopes() {
        return List.copyOf(unqualifiedSumCaseScopes);
    }

    void pushOpeningScope(final List<TypeParameterDescriptor> binders) {
        openingScopes.push(new OpeningScope(new LinkedHashSet<>(binders), new LinkedHashSet<>()));
    }

    void popOpeningScope() {
        openingScopes.pop();
    }

    Set<TypeParameterDescriptor> activeOpeningBinders() {
        final var binders = new LinkedHashSet<TypeParameterDescriptor>();
        for (final var scope : openingScopes) binders.addAll(scope.binders());
        return binders;
    }

    boolean containsEscapingOpeningBinder(final TypeDescriptor type) {
        final var escaping = new LinkedHashSet<TypeParameterDescriptor>();
        for (final var scope : openingScopes) {
            for (final var binder : scope.binders()) {
                if (binder.openedActualType() == null) escaping.add(binder);
            }
        }
        return TypeSubstitution.containsAnyTypeParameter(type, escaping);
    }

    boolean isOpeningLocal(final Token name) {
        return openingScopes.stream().anyMatch(scope -> scope.locals().contains(name));
    }

    void recordOpeningLocal(final Token name) {
        if (!openingScopes.isEmpty()) openingScopes.peek().locals().add(name);
    }

    void skipInvalidImportAlias(final String name) {
        if (invalidImportAliases.contains(name)) throw new SkipResolutionUnit();
    }

    void trackLambda(final Expr.Lambda lambda) {
        if (trackedLambdas.add(lambda)) resolvedLambdas.add(lambda);
    }

    String sourcePath(final Stmt declaration) {
        return sourcePathsByDeclaration.get(declaration);
    }

    String sourcePath(final Token token) {
        return sourcePathsByToken.get(token);
    }

    void recordReference(final Token reference, final Token declaration, final TypeDescriptor type) {
        if (reference == null || declaration == null) return;
        referenceTargets.put(reference, declaration);
        if (type != null) referenceTypes.put(reference, type);
        if (reference != declaration) {
            referenceUsesByTarget
                    .computeIfAbsent(declaration, ignored -> new LinkedHashSet<>())
                    .add(reference);
        }
    }

    List<Token> referenceUses(final Token declaration) {
        if (declaration == null) return List.of();
        final var uses = referenceUsesByTarget.get(declaration);
        return uses == null ? List.of() : List.copyOf(uses);
    }

    void recordDeclarationType(final Token declaration, final TypeDescriptor type) {
        if (declaration != null && type != null) referenceTypes.put(declaration, type);
    }

    void recordCallSiteFunctionType(final Token callSite, final FunctionDescriptor type) {
        if (callSite != null && type != null) callSiteFunctionTypes.put(callSite, type);
    }

    void enterInferableReifiedScope(final boolean exported, final List<TypeParameterDescriptor> typeParameters) {
        if (exported || typeParameters.isEmpty()) return;
        inferableReifiedScopes.push(List.copyOf(typeParameters));
    }

    void exitInferableReifiedScope(final boolean exported, final List<TypeParameterDescriptor> typeParameters) {
        if (exported || typeParameters.isEmpty()) return;
        inferableReifiedScopes.pop();
    }

    boolean inferReified(final TypeParameterDescriptor parameter) {
        for (final var scope : inferableReifiedScopes) {
            for (final var candidate : scope) {
                if (candidate.scopeId() != parameter.scopeId()) continue;
                parameter.markReified();
                candidate.markReified();
                return true;
            }
        }
        return false;
    }

    void recordPendingReifiedSelection(
            final Expr expression,
            final List<TypeParameterDescriptor> typeParameters,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
            final Token where,
            final Consumer<List<TypeDescriptor>> setter) {
        if (typeParameters.isEmpty()) return;
        pendingReifiedSelections.put(
                expression,
                new PendingReifiedSelection(
                        List.copyOf(typeParameters),
                        new LinkedHashMap<>(substitutions),
                        where,
                        List.copyOf(inferableReifiedScopes),
                        setter));
    }

    Collection<PendingReifiedSelection> pendingReifiedSelections() {
        return pendingReifiedSelections.values();
    }

    boolean inferReified(final TypeParameterDescriptor parameter, final List<List<TypeParameterDescriptor>> scopes) {
        for (final var scope : scopes) {
            for (final var candidate : scope) {
                if (candidate.scopeId() != parameter.scopeId()) continue;
                parameter.markReified();
                candidate.markReified();
                return true;
            }
        }
        return false;
    }
}
