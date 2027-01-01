package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.diagnostic.Diagnostic;
import com.maruseron.zeron.domain.EffectRows;
import com.maruseron.zeron.domain.EffectSubtyping;
import com.maruseron.zeron.domain.FunctionBindingRegistry;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.IterationProtocol;
import com.maruseron.zeron.domain.ReceiverContext;
import com.maruseron.zeron.domain.SymbolTable;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeParameterDescriptor;
import com.maruseron.zeron.domain.TypeSubstitution;
import com.maruseron.zeron.scan.Token;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public record ResolutionResult(
        EntryPoint entryPoint,
        SymbolTable<Stmt> globalSymbolTable,
        Set<String> types,
        List<Diagnostic> errors,
        Map<String, Stmt.ClassDecl> classes,
        Map<String, Stmt.ContractDecl> contracts,
        Map<String, Stmt.SumDecl> sums,
        Map<String, Stmt.ProductDecl> products,
        Map<String, Stmt.NewtypeDecl> newtypes,
        Map<Stmt.Var, Token> topLevelValueSymbols,
        Map<Stmt.ExternalFunction, FunctionBindingRegistry.Binding> externalFunctionBindings,
        Map<String, String> typePackages,
        Map<String, Token> functionSymbolTokens,
        Map<Token, String> functionNamesByDeclaration,
        Map<Token, TypeDescriptor> iterationElementTypes,
        Map<Token, IterationProtocol> iterationProtocols,
        String packageName,
        List<Stmt.ExtensionMethod> extensions,
        Map<Token, Token> referenceTargets,
        Map<Token, TypeDescriptor> referenceTypes,
        Map<Token, String> loopRangeDetails,
        Map<Token, FunctionDescriptor> callSiteFunctionTypes,
        List<Diagnostic> warnings,
        List<Stmt.Witness> witnesses,
        Map<Stmt.Function, String> predicateEncodings,
        Map<Token, String> predicateDisplays,
        Map<Token, List<String>> parameterRefinementDetails,
        Map<Stmt.FunctionDeclaration, List<com.maruseron.zeron.verify.Formula>> parameterRefinementFormulas,
        Map<Stmt.FunctionDeclaration, List<String>> parameterRefinementEncodings,
        Map<TypeParameterDescriptor, Set<Integer>> requiredContractMethodSlots,
        Map<Token, String> returnRefinementDetails,
        Map<Stmt.FunctionDeclaration, String> returnRefinementEncodings) {

    public record EntryPoint(
            Stmt.FunctionDeclaration main,
            boolean passArguments,
            TypeDescriptor valueType,
            Expr.EvidenceArgument runEvidence,
            boolean awaits) {}

    public record DefaultMethodSelection(
            String ownerName,
            Stmt.ContractMethod method,
            FunctionDescriptor instantiatedType,
            TypeDescriptor receiverPattern) {}

    public ResolutionResult {
        Objects.requireNonNull(globalSymbolTable);
        types = Set.copyOf(types);
        errors = List.copyOf(errors);
        classes = Collections.unmodifiableMap(new LinkedHashMap<>(classes));
        contracts = Collections.unmodifiableMap(new LinkedHashMap<>(contracts));
        sums = Collections.unmodifiableMap(new LinkedHashMap<>(sums));
        products = Collections.unmodifiableMap(new LinkedHashMap<>(products));
        newtypes = Collections.unmodifiableMap(new LinkedHashMap<>(newtypes));
        topLevelValueSymbols = immutableIdentityMap(topLevelValueSymbols);
        externalFunctionBindings = immutableIdentityMap(externalFunctionBindings);
        typePackages = Collections.unmodifiableMap(new LinkedHashMap<>(typePackages));
        functionSymbolTokens = Collections.unmodifiableMap(new LinkedHashMap<>(functionSymbolTokens));
        functionNamesByDeclaration = immutableIdentityMap(functionNamesByDeclaration);
        iterationElementTypes = immutableIdentityMap(iterationElementTypes);
        iterationProtocols = immutableIdentityMap(iterationProtocols);
        referenceTargets = immutableIdentityMap(referenceTargets);
        referenceTypes = immutableIdentityMap(referenceTypes);
        loopRangeDetails = immutableIdentityMap(loopRangeDetails);
        callSiteFunctionTypes = immutableIdentityMap(callSiteFunctionTypes);
        warnings = List.copyOf(warnings);
        witnesses = List.copyOf(witnesses);
        predicateEncodings = immutableIdentityMap(predicateEncodings);
        predicateDisplays = Collections.unmodifiableMap(new IdentityHashMap<>(predicateDisplays));
        parameterRefinementDetails = immutableIdentityMap(parameterRefinementDetails);
        parameterRefinementFormulas = immutableIdentityMap(parameterRefinementFormulas);
        parameterRefinementEncodings = immutableIdentityMap(parameterRefinementEncodings);
        requiredContractMethodSlots = immutableIdentityMap(requiredContractMethodSlots);
        returnRefinementDetails = immutableIdentityMap(returnRefinementDetails);
        returnRefinementEncodings = immutableIdentityMap(returnRefinementEncodings);
        Objects.requireNonNull(packageName);
        extensions = List.copyOf(extensions);
    }

    /// Whether `sub` matches `superEffect` by exact effect identity, or `superEffect` is the
    /// built-in top `Effect`.
    public boolean isEffectSubtype(final TypeDescriptor sub, final TypeDescriptor superEffect) {
        return new EffectHierarchy(classes).isSubtype(sub, superEffect);
    }

    /// A stateless effect is emitted as an interface; an effect carrying payload state is a class.
    public boolean isStatelessEffect(final String qualifiedName) {
        return new EffectHierarchy(classes).isStateless(qualifiedName);
    }

    /// Effects have no payload inheritance: an effect never has a declared payload superclass.
    public String effectPayloadParent(final String qualifiedName) {
        return null;
    }

    /// Effects have no payload inheritance, so no payload member is inherited.
    public Set<String> inheritedEffectPayloadNames(final String qualifiedName) {
        return Set.of();
    }

    /// JVM marker interfaces for an effect. Only the built-in `Effect` top remains; user-declared
    /// `under` ancestry is not encoded in the runtime hierarchy.
    public List<String> effectMarkerInterfaces(final String qualifiedName) {
        if (qualifiedName.equals(EffectSubtyping.TOP_EFFECT)) return List.of();
        return List.of(EffectSubtyping.TOP_EFFECT);
    }

    private static <K, V> Map<K, V> immutableIdentityMap(final Map<K, V> map) {
        final var copy = new IdentityHashMap<K, V>();
        copy.putAll(map);
        return Collections.unmodifiableMap(copy);
    }

    public Token topLevelValueSymbol(final Stmt.Var declaration) {
        return topLevelValueSymbols.get(declaration);
    }

    public FunctionBindingRegistry.Binding externalFunctionBinding(final Stmt.ExternalFunction function) {
        final var binding = externalFunctionBindings.get(function);
        if (binding == null) {
            throw new IllegalStateException(
                    "External function was not resolved: " + function.name().lexeme());
        }
        return binding;
    }

    public String functionName(final Token declarationName) {
        return functionNamesByDeclaration.getOrDefault(
                declarationName,
                packageName.isEmpty() ? declarationName.lexeme() : packageName + "." + declarationName.lexeme());
    }

    public Token functionSymbolToken(final Token declarationName) {
        return functionSymbolTokens.getOrDefault(functionName(declarationName), declarationName);
    }

    public Token functionSymbolToken(final String qualifiedName) {
        return functionSymbolTokens.get(qualifiedName);
    }

    public TypeDescriptor iterationElementType(final Token iterationBind) {
        return iterationElementTypes.get(iterationBind);
    }

    public IterationProtocol iterationProtocol(final Token iterationBind) {
        return iterationProtocols.get(iterationBind);
    }

    public Token referenceTarget(final Token reference) {
        return referenceTargets.get(reference);
    }

    public TypeDescriptor referenceType(final Token reference) {
        return referenceTypes.get(reference);
    }

    public FunctionDescriptor callSiteFunctionType(final Token callSite) {
        return callSiteFunctionTypes.get(callSite);
    }

    /// The range fact or unavailable-note shown on hover over a recognized loop variable.
    public String loopRangeDetail(final Token token) {
        return loopRangeDetails.get(token);
    }

    public DefaultMethodSelection defaultMethodFor(
            final Stmt.ClassDecl declaration, final Stmt.ContractUse requiredUse, final Stmt.ContractMethod required) {
        final var substitutions = contractSubstitutions(requiredUse);
        final var requiredType =
                (FunctionDescriptor) TypeSubstitution.substitute(required.typeDescriptor(), substitutions);
        final var matches = defaultMethodsFor(declaration, requiredType);
        return matches.size() == 1 && matches.getFirst().method().isMutating() == required.isMutating()
                ? matches.getFirst()
                : null;
    }

    public String predicateEncoding(final Stmt.Function function) {
        return predicateEncodings.get(function);
    }

    /// The normalized display form of a checked predicate function, for hover and tooling.
    public String predicateFormula(final Stmt.Function function) {
        return predicateDisplays.get(function.name());
    }

    public String predicateFormula(final Token declarationName) {
        return predicateDisplays.get(declarationName);
    }

    /// Parameter-refinement details for hover and signature help, keyed by declaration name.
    public List<String> parameterRefinementDetails(final Token declarationName) {
        final var details = parameterRefinementDetails.get(declarationName);
        return details == null ? List.of() : details;
    }

    /// Normalized parameter-refinement formulas aligned with a declaration's parameters.
    public List<com.maruseron.zeron.verify.Formula> parameterRefinementFormulas(
            final Stmt.FunctionDeclaration declaration) {
        final var formulas = parameterRefinementFormulas.get(declaration);
        return formulas == null ? List.of() : formulas;
    }

    /// Per-parameter closed refinement encodings for library-index export.
    public List<String> parameterRefinementEncodings(final Stmt.FunctionDeclaration declaration) {
        final var encodings = parameterRefinementEncodings.get(declaration);
        return encodings == null ? List.of() : encodings;
    }

    /// Return-refinement detail for hover and signature help, keyed by declaration name.
    public String returnRefinementDetail(final Token declarationName) {
        return returnRefinementDetails.get(declarationName);
    }

    /// Closed return-predicate encoding for library-index export.
    public String returnRefinementEncoding(final Stmt.FunctionDeclaration declaration) {
        return returnRefinementEncodings.get(declaration);
    }

    public Stmt.Method implementationFor(
            final Stmt.ClassDecl declaration, final Stmt.ContractUse requiredUse, final Stmt.ContractMethod required) {
        final var substitutions = contractSubstitutions(requiredUse);
        final var requiredType =
                (FunctionDescriptor) TypeSubstitution.substitute(required.typeDescriptor(), substitutions);
        final var contract = contracts.get(requiredUse.name().lexeme());
        final var family = contract != null
                && DeclarationResolver.isReceiverContextFamily(
                        contract, required.name().lexeme());
        return declaration.methods().stream()
                .filter(method -> method.name().lexeme().equals(required.name().lexeme())
                        && method.isPublic()
                        && method.isMutating() == required.isMutating()
                        && method.variadic() == required.variadic()
                        && (!family || method.typeDescriptor().receiverContext() == requiredType.receiverContext())
                        && compatibleMethodSignatures(requiredType, method.typeDescriptor()))
                .findFirst()
                .orElse(null);
    }

    private List<DefaultMethodSelection> defaultMethodsFor(
            final Stmt.ClassDecl declaration, final FunctionDescriptor requiredType) {
        final var matches = new ArrayList<DefaultMethodSelection>();
        final var seen = new HashSet<String>();
        for (final var root : declaration.contractUses()) {
            for (final var applied : ContractComposition.closure(contracts, root)) {
                final var candidateContract = applied.declaration();
                final var substitutions = applied.substitutions();
                for (final var candidate : candidateContract.methods()) {
                    if (ContractComposition.isShadowedByAncestor(contracts, root, applied.use(), candidate)) continue;
                    final var key = applied.use().name().lexeme()
                            + applied.use().typeArguments()
                            + "#" + candidate.name().lexeme() + "#"
                            + candidate.typeDescriptor().receiverContext().name();
                    if (!seen.add(key)) continue;
                    if (!candidate.isDefault() || !candidate.name().lexeme().equals(requiredType.name())) continue;
                    final var family = DeclarationResolver.isReceiverContextFamily(
                            candidateContract, candidate.name().lexeme());
                    final var candidateType =
                            (FunctionDescriptor) TypeSubstitution.substitute(candidate.typeDescriptor(), substitutions);
                    if ((!family || candidateType.receiverContext() == requiredType.receiverContext())
                            && compatibleMethodSignatures(requiredType, candidateType)) {
                        matches.add(new DefaultMethodSelection(
                                candidateContract.name().lexeme(),
                                candidate,
                                candidateType,
                                candidateType.receiverType()));
                    }
                }
            }
        }
        return List.copyOf(matches);
    }

    private LinkedHashMap<TypeParameterDescriptor, TypeDescriptor> contractSubstitutions(
            final Stmt.ContractUse contractUse) {
        final var contract = contracts.get(contractUse.name().lexeme());
        final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        for (int i = 0; i < contract.typeParameters().size(); i++) {
            substitutions.put(
                    contract.typeParameters().get(i),
                    contractUse.typeArguments().get(i));
        }
        return substitutions;
    }

    private boolean compatibleMethodSignatures(
            final FunctionDescriptor required, final FunctionDescriptor implementation) {
        if (required.typeParameters().size() != implementation.typeParameters().size()
                || required.arity() != implementation.arity()) return false;
        final var methodSubstitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        for (int i = 0; i < required.typeParameters().size(); i++) {
            methodSubstitutions.put(
                    required.typeParameters().get(i),
                    implementation.typeParameters().get(i));
        }
        for (int i = 0; i < required.arity(); i++) {
            if (!TypeSubstitution.substitute(required.parameters().get(i), methodSubstitutions)
                    .equals(implementation.parameters().get(i))) return false;
        }
        final var requiredReturn = TypeSubstitution.substitute(required.returnType(), methodSubstitutions);
        final var requiredEffects = required.raisedEffects().stream()
                .map(effect -> TypeSubstitution.substitute(effect, methodSubstitutions))
                .toList();
        return EffectRows.includedIn(implementation.raisedEffects(), requiredEffects, new EffectHierarchy(classes))
                && new TypeCompatibility(classes, contracts).canAssign(requiredReturn, implementation.returnType());
    }

    public boolean isContractProjection(final TypeDescriptor expectedType, final TypeDescriptor resolvedType) {
        return new TypeCompatibility(classes, contracts).isContractProjection(expectedType, resolvedType);
    }

    public boolean isArrayIterableProjection(final TypeDescriptor expectedType, final TypeDescriptor resolvedType) {
        return TypeCompatibility.isArrayIterableProjection(expectedType, resolvedType);
    }

    /// Whether an explicit checkcast is redundant because the JVM verifier already knows the
    /// source is assignable to the target.
    public boolean isJvmSubtype(final TypeDescriptor expectedType, final TypeDescriptor resolvedType) {
        return new TypeCompatibility(classes, contracts).isJvmSubtype(expectedType, resolvedType);
    }

    /// The stable JVM method name for a contract member under receiver-context variants.
    public String receiverVariantJvmName(
            final Stmt.ContractDecl owner, final String sourceName, final ReceiverContext receiverContext) {
        return ReceiverVariants.jvmName(this, owner, sourceName, receiverContext);
    }

    /// The stable JVM method name for a class member under receiver-context variants.
    public String receiverVariantJvmName(
            final Stmt.ClassDecl owner, final String sourceName, final ReceiverContext receiverContext) {
        return ReceiverVariants.jvmName(this, owner, sourceName, receiverContext);
    }

    /// The stable JVM method name for a named owner under receiver-context variants.
    public String receiverVariantJvmName(
            final String ownerName, final String sourceName, final ReceiverContext receiverContext) {
        return ReceiverVariants.jvmName(this, ownerName, sourceName, receiverContext);
    }

    /// Packs a bound-local method slot into the per-parameter evidence slot key.
    public int receiverEvidenceSlotKey(final int boundIndex, final int slotIndex) {
        return ReceiverVariants.evidenceSlotKey(boundIndex, slotIndex);
    }

    /// Whether a contract member name has more than one receiver-context variant.
    public boolean isReceiverContextFamily(final Stmt.ContractDecl contract, final String name) {
        return DeclarationResolver.isReceiverContextFamily(contract, name);
    }

    /// The helper signature for a higher-kinded contract default method.
    public FunctionDescriptor hktDefaultHelperType(final Stmt.ContractDecl owner, final Stmt.ContractMethod method) {
        return HktDefaultSupport.helperType(contracts, owner, method);
    }
}
