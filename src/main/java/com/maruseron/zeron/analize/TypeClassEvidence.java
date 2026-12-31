package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.ast.SyntheticNames;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.diagnostic.DiagnosticEdit;
import com.maruseron.zeron.diagnostic.DiagnosticSuggestion;
import com.maruseron.zeron.diagnostic.SourceSpan;
import com.maruseron.zeron.domain.AppliedConstructorDescriptor;
import com.maruseron.zeron.domain.ArrayDescriptor;
import com.maruseron.zeron.domain.BooleanDescriptor;
import com.maruseron.zeron.domain.BuiltinTypes;
import com.maruseron.zeron.domain.CharDescriptor;
import com.maruseron.zeron.domain.EffectRows;
import com.maruseron.zeron.domain.FloatDescriptor;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.GenericDescriptor;
import com.maruseron.zeron.domain.InferDescriptor;
import com.maruseron.zeron.domain.IntDescriptor;
import com.maruseron.zeron.domain.IntrinsicDescriptors;
import com.maruseron.zeron.domain.LongDescriptor;
import com.maruseron.zeron.domain.NewtypeRepresentations;
import com.maruseron.zeron.domain.NominalDescriptor;
import com.maruseron.zeron.domain.NullableDescriptor;
import com.maruseron.zeron.domain.ReceiverContext;
import com.maruseron.zeron.domain.ReferenceDescriptor;
import com.maruseron.zeron.domain.ResolutionError;
import com.maruseron.zeron.domain.StringDescriptor;
import com.maruseron.zeron.domain.TypeConstructorDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeFormatter;
import com.maruseron.zeron.domain.TypeParameterDescriptor;
import com.maruseron.zeron.domain.TypeSubstitution;
import com.maruseron.zeron.domain.UnitDescriptor;
import com.maruseron.zeron.domain.WitnessReference;
import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.scan.TokenType;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class TypeClassEvidence {
    private static final Set<String> DERIVABLE_CONTRACTS = Set.of(
            "zeron.lang.Eq",
            "zeron.lang.Hashable",
            "zeron.serialization.Encode",
            "zeron.serialization.Decode",
            "zeron.serialization.Codec",
            "zeron.serialization.Shape");

    private TypeClassEvidence() {}

    record WitnessEntry(Stmt.Witness declaration, String packageName) {}

    record WitnessMethodSelection(
            Stmt.WitnessMethod method,
            String helperName,
            String helperQualifiedName,
            FunctionDescriptor helperType,
            boolean hktDefault,
            int hktOwnerParameterCount,
            Map<TypeParameterDescriptor, TypeDescriptor> substitutions) {}

    static void register(final ResolutionContext context, final Stmt.Witness witness, final String packageName) {
        if (witness.sourceName() != null
                && context.typeClassWitnesses.stream()
                        .anyMatch(entry -> entry.packageName().equals(packageName)
                                && entry.declaration().sourceName() != null
                                && entry.declaration()
                                        .sourceName()
                                        .lexeme()
                                        .equals(witness.sourceName().lexeme()))) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME,
                    witness.sourceName(),
                    "Witness name '" + witness.sourceName().lexeme() + "' is already declared in this package."));
        }
        validateType(context, witness.contractType(), witness.name());
        validateType(context, witness.targetType(), witness.name());
        witness.typeParameters()
                .forEach(parameter -> TypeResolver.validateTypeParameterBound(context, parameter, witness.name()));
        final var contract = context.contracts.get(nominalName(witness.contractType()));
        final var target = context.classes.get(nominalName(witness.targetType()));
        final var sumTarget = context.sums.get(nominalName(witness.targetType()));
        final var productTarget = context.products.get(nominalName(witness.targetType()));
        if ((sumTarget != null || productTarget != null)
                && contract != null
                && contract.name().lexeme().equals("zeron.lang.Eq")) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME,
                    witness.name(),
                    "Sum and product types use compiler-synthesized structural Eq evidence."));
        }
        if (contract == null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_WITNESS_DECLARATION,
                    witness.name(),
                    "A witness must name a contract and a supported target type."));
        }
        if (witness.isDefault()
                && contract != null
                && !contract.isPublic()
                && targetIsPublic(context, witness.targetType())) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INACCESSIBLE_DECLARATION,
                    witness.name(),
                    "A default witness for a public target type must use a public contract."));
        }
        if (contract.higherKinded()) {
            registerConstructorWitness(context, witness, packageName, contract);
            return;
        }
        if (witness.delegating() && target == null && !isClassHktImplementation(context, witness)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_DERIVED_WITNESS,
                    witness.name(),
                    "A delegating witness must target a declared Zeron class."));
        }
        if (witness.targetType() instanceof TypeConstructorDescriptor) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_WITNESS_DECLARATION,
                    witness.name(),
                    "Constructor patterns are only valid as HKT witness targets."));
        }

        final var targetParameters = target != null
                ? target.typeParameters()
                : sumTarget != null ? sumTarget.typeParameters() : List.<TypeParameterDescriptor>of();
        final var nominalTargetName = target != null
                ? target.name().lexeme()
                : sumTarget != null ? sumTarget.name().lexeme() : null;
        if (nominalTargetName != null
                && targetParameters.size() != witness.typeParameters().size()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_WITNESS_DECLARATION,
                    witness.name(),
                    "Witness target must match the target type's complete type pattern."));
        }
        final var targetSubstitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        final var targetPattern = nominalTargetName == null
                ? witness.targetType()
                : targetParameters.isEmpty()
                        ? (TypeDescriptor) TypeDescriptor.ofName(nominalTargetName)
                        : TypeDescriptor.genericOf(
                                TypeDescriptor.ofName(nominalTargetName),
                                targetParameters.stream()
                                        .map(parameter -> (TypeDescriptor) parameter)
                                        .toList());
        if (nominalTargetName != null) {
            for (final var parameter : targetParameters) {
                targetSubstitutions.put(parameter, parameter);
            }
        }
        if (nominalTargetName != null
                && (!matchPattern(witness.targetType(), targetPattern, witness.typeParameters(), targetSubstitutions)
                        || !targetSubstitutions.keySet().containsAll(witness.typeParameters()))) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_WITNESS_DECLARATION,
                    witness.name(),
                    "Witness target must match the target type's complete type pattern."));
        }
        if (nominalTargetName == null && !witness.typeParameters().isEmpty()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_WITNESS_DECLARATION,
                    witness.name(),
                    "Generic witness targets must be generic nominal types."));
        }
        final var contractArguments = typeArguments(witness.contractType());
        if (contractArguments.size() != contract.typeParameters().size()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                    witness.name(),
                    "Witness contract type has the wrong number of type arguments."));
        }
        final var classSubstitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        if (target != null) {
            for (int index = 0; index < targetParameters.size(); index++) {
                classSubstitutions.put(
                        targetParameters.get(index), witness.typeParameters().get(index));
            }
        }
        final var classBlock = isClassHktImplementation(context, witness);
        final var classContract = target != null
                && !classBlock
                && ContractComposition.forClass(context, target).stream()
                        .anyMatch(applied ->
                                sameAppliedType(appliedType(applied, classSubstitutions), witness.contractType()));
        if (classContract) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_DERIVED_WITNESS,
                    witness.name(),
                    "A witness cannot implement a contract already implemented nominally by a class."));
        }
        if (!witness.derived() && !classContract) {
            synthesizeDefaultWitnessMethods(context, witness, contract, targetSubstitutions, contractArguments);
            if (!classBlock || contract.higherKinded()) {
                synthesizeDelegatedWitnessMethods(context, witness, contract, target, classSubstitutions);
            }
            if (!validateWitnessMethods(context, witness, contract)) return;
        }

        markNewtypeWitnessHelpers(context, witness);
        context.typeClassWitnesses.add(new WitnessEntry(witness, packageName));
    }

    private static void markNewtypeWitnessHelpers(final ResolutionContext context, final Stmt.Witness witness) {
        if (!isNewtypeTarget(witness.targetType())) return;
        witness.methods().forEach(method -> context.newtypeWitnessHelpers.add(method.implementation()));
    }

    private static boolean isNewtypeTarget(final TypeDescriptor type) {
        final var name = switch (type) {
            case GenericDescriptor generic -> generic.baseType().name();
            case TypeConstructorDescriptor constructor -> constructor.name();
            case NominalDescriptor nominal -> nominal.name();
            default -> null;
        };
        return name != null && NewtypeRepresentations.isNewtype(name);
    }

    static void synthesizeDelegatingClassHktImplementations(final ResolutionContext context) {
        for (final var target : context.classes.values()) {
            for (final var use : target.contractUses()) {
                final var contract = findContract(context.contracts, use.name().lexeme());
                if (contract == null
                        || contract.higherKinded()
                        || contract.methods().stream().noneMatch(method -> method.isDefault() && method.isStatic()))
                    continue;
                final var present = target.higherKindedImplementations().stream()
                        .anyMatch(implementation -> simpleName(
                                        implementation.contractType().name())
                                .equals(simpleName(use.name().lexeme())));
                if (present) continue;
                final var contractType = use.typeArguments().isEmpty()
                        ? TypeDescriptor.ofName(use.name().lexeme())
                        : TypeDescriptor.genericOf(
                                TypeDescriptor.ofName(use.name().lexeme()), use.typeArguments());
                final var targetType = target.typeParameters().isEmpty()
                        ? TypeDescriptor.ofName(target.name().lexeme())
                        : TypeDescriptor.genericOf(
                                TypeDescriptor.ofName(target.name().lexeme()),
                                target.typeParameters().stream()
                                        .map(parameter -> (TypeDescriptor) parameter)
                                        .toList());
                target.addHigherKindedImplementation(new Stmt.Witness(
                        target.name(),
                        target.typeParameters(),
                        contractType,
                        targetType,
                        List.of(),
                        false,
                        List.of(),
                        false,
                        target.closingBrace(),
                        false));
            }
            for (final var use : target.higherKindedContractUses()) {
                final var contract = findContract(context.contracts, use.name().lexeme());
                if (contract == null
                        || !contract.higherKinded()
                        || use.typeArguments().size() != 1) continue;
                final var constructor =
                        (TypeConstructorDescriptor) use.typeArguments().getFirst();
                final var contractType = TypeDescriptor.genericOf(
                        TypeDescriptor.ofName(use.name().lexeme()), List.of(constructor));
                final var present = target.higherKindedImplementations().stream()
                        .anyMatch(implementation -> simpleName(
                                        implementation.contractType().name())
                                .equals(simpleName(contractType.name())));
                if (present) continue;
                final var witnessTypeParameters = target.typeParameters().stream()
                        .filter(parameter -> constructor.arguments().contains(parameter))
                        .toList();
                target.addHigherKindedImplementation(new Stmt.Witness(
                        target.name(),
                        witnessTypeParameters,
                        contractType,
                        constructor,
                        List.of(),
                        false,
                        List.of(),
                        true,
                        target.closingBrace(),
                        true));
            }
            for (final var implementation : List.copyOf(target.higherKindedImplementations())) {
                if (implementation.delegating()) {
                    implementation.resetMethodsToDeclarations();
                    synthesizeDelegatedHktMethods(context, target, implementation);
                }
            }
        }
    }

    private static void synthesizeDelegatedHktMethods(
            final ResolutionContext context, final Stmt.ClassDecl target, final Stmt.Witness implementation) {
        final var contract = findContract(context.contracts, nominalName(implementation.contractType()));
        if (contract == null || !contract.higherKinded()) return;
        final var implementationUse = contractUse(implementation.contractType());
        if (implementationUse == null) return;
        final var compositionRoot = new Stmt.ContractUse(contract.name(), implementationUse.typeArguments());
        final var implementedNames = implementation.methods().stream()
                .map(method -> method.requirementName().lexeme())
                .collect(java.util.stream.Collectors.toSet());
        for (final var slot : ContractComposition.methods(context.contracts, compositionRoot)) {
            final var required = slot.method();
            if (slot.applied().declaration() != contract) continue;
            if (required.isDefault()
                    || implementedNames.contains(required.name().lexeme())) continue;
            final var requiredType = (FunctionDescriptor) TypeSubstitution.substitute(
                    required.typeDescriptor(), slot.applied().substitutions());
            if (!Stmt.hasReceiverParameter(required.parameters())) {
                if (synthesizeReceivelessHktMethod(context, target, implementation, required, requiredType)) {
                    implementedNames.add(required.name().lexeme());
                }
                continue;
            }
            final var classSubstitutions = classSubstitutionsForReceiver(
                    target, requiredType.parameters().getFirst());
            if (classSubstitutions == null) continue;
            final var delegatedMethod = target.methods().stream()
                    .filter(method ->
                            method.name().lexeme().equals(required.name().lexeme())
                                    && method.isPublic()
                                    && method.isMutating() == required.isMutating())
                    .map(method -> delegatedHktMethod(context, required, requiredType, method, classSubstitutions))
                    .filter(java.util.Objects::nonNull)
                    .findFirst()
                    .orElse(null);
            if (delegatedMethod == null) continue;

            final var implementationType = required.isMutating() ? withReferenceReceiver(requiredType) : requiredType;
            final var sourceMethod = new Stmt.Function(
                    required.name(),
                    required.parameters(),
                    implementationType,
                    List.of(),
                    false,
                    required.defaultValues(),
                    required.minimumArity(),
                    required.variadic());
            final var helperName = new Token(
                    TokenType.IDENTIFIER,
                    implementation.name().lexeme().replace('.', '$') + "$"
                            + required.name().lexeme(),
                    null,
                    required.name().span());
            final var helperTypeParameters = new ArrayList<TypeParameterDescriptor>(implementation.typeParameters());
            helperTypeParameters.addAll(requiredType.typeParameters());
            final var helperType = TypeDescriptor.functionWithEffectsOf(
                    helperName.lexeme(),
                    implementationType.returnType(),
                    implementationType.parameters(),
                    helperTypeParameters,
                    implementationType.raisedEffects());
            final var arguments = new ArrayList<Expr>();
            for (var index = 1; index < required.parameters().size(); index++) {
                arguments.add(new Expr.Variable(
                        required.parameters().get(index),
                        implementationType.parameters().get(index)));
            }
            final var call = new Expr.MemberCall(
                    new Expr.Variable(
                            required.parameters().getFirst(),
                            implementationType.parameters().getFirst()),
                    delegatedMethod.method().name(),
                    required.name(),
                    arguments,
                    delegatedMethod.method().typeDescriptor().typeParameters().stream()
                            .map(delegatedMethod.methodSubstitutions()::get)
                            .toList(),
                    TypeDescriptor.ofInfer());
            final var helper = new Stmt.Function(
                    helperName,
                    required.parameters(),
                    helperType,
                    List.of(new Stmt.Return(call, required.name())),
                    false,
                    required.defaultValues(),
                    required.minimumArity(),
                    required.variadic());
            implementation.addMethod(new Stmt.WitnessMethod(required.name(), sourceMethod, helper));
        }
    }

    private static boolean synthesizeReceivelessHktMethod(
            final ResolutionContext context,
            final Stmt.ClassDecl target,
            final Stmt.Witness implementation,
            final Stmt.ContractMethod required,
            final FunctionDescriptor requiredType) {
        final var candidate = target.staticFunctions().stream()
                .filter(method -> method.name().lexeme().equals(required.name().lexeme())
                        && method.isPublic()
                        && method.variadic() == required.variadic()
                        && DeclarationResolver.compatibleMethodSignatures(
                                context, requiredType, required.variadic(), method.typeDescriptor(), method.variadic()))
                .findFirst()
                .orElse(null);
        if (candidate == null) return false;

        final var helperName = new Token(
                TokenType.IDENTIFIER,
                implementation.name().lexeme().replace('.', '$') + "$"
                        + required.name().lexeme(),
                null,
                required.name().span());
        final var helperTypeParameters = new ArrayList<TypeParameterDescriptor>(implementation.typeParameters());
        helperTypeParameters.addAll(requiredType.typeParameters());
        final var helperType = TypeDescriptor.functionWithEffectsOf(
                helperName.lexeme(),
                requiredType.returnType(),
                requiredType.parameters(),
                helperTypeParameters,
                requiredType.raisedEffects());
        final var arguments = new ArrayList<Expr>();
        for (var index = 0; index < required.parameters().size(); index++) {
            arguments.add(new Expr.Variable(
                    required.parameters().get(index), requiredType.parameters().get(index)));
        }
        final var receiver = new Expr.Variable(target.name(), TypeDescriptor.ofInfer());
        final var explicitTypeArguments =
                candidate.typeDescriptor().typeParameters().isEmpty()
                        ? List.<TypeDescriptor>of()
                        : requiredType.typeParameters().stream()
                                .map(type -> (TypeDescriptor) type)
                                .toList();
        final var call = new Expr.MemberCall(
                receiver,
                candidate.name(),
                required.name(),
                arguments,
                explicitTypeArguments,
                TypeDescriptor.ofInfer());
        final var helper = new Stmt.Function(
                helperName,
                required.parameters(),
                helperType,
                List.of(new Stmt.Return(call, required.name())),
                false,
                required.defaultValues(),
                required.minimumArity(),
                required.variadic());
        implementation.addMethod(new Stmt.WitnessMethod(
                required.name(),
                new Stmt.Function(
                        required.name(),
                        required.parameters(),
                        requiredType,
                        List.of(),
                        false,
                        required.defaultValues(),
                        required.minimumArity(),
                        required.variadic()),
                helper));
        return true;
    }

    private static Stmt.ContractDecl findContract(final Map<String, Stmt.ContractDecl> contracts, final String name) {
        final var exact = contracts.get(name);
        if (exact != null) return exact;
        final var simpleName = simpleName(name);
        final var matches = contracts.values().stream()
                .filter(contract -> simpleName(contract.name().lexeme()).equals(simpleName))
                .distinct()
                .toList();
        return matches.size() == 1 ? matches.getFirst() : null;
    }

    private record DelegatedHktMethod(
            Stmt.Method method, Map<TypeParameterDescriptor, TypeDescriptor> methodSubstitutions) {}

    private static DelegatedHktMethod delegatedHktMethod(
            final ResolutionContext context,
            final Stmt.ContractMethod required,
            final FunctionDescriptor requiredType,
            final Stmt.Method candidate,
            final Map<TypeParameterDescriptor, TypeDescriptor> classSubstitutions) {
        if (requiredType.parameters().isEmpty()
                || required.variadic() != candidate.variadic()
                || requiredType.arity() - 1 != candidate.typeDescriptor().arity()) {
            return null;
        }
        final var requiredWithoutReceiver = TypeDescriptor.functionWithEffectsOf(
                requiredType.name(),
                requiredType.returnType(),
                requiredType.parameters().subList(1, requiredType.arity()),
                requiredType.typeParameters(),
                requiredType.raisedEffects());
        final var candidateType =
                (FunctionDescriptor) TypeSubstitution.substitute(candidate.typeDescriptor(), classSubstitutions);
        var inferredSubstitutions = inferDelegatedHktTypeParameters(candidateType, requiredWithoutReceiver, false);
        if (inferredSubstitutions == null) {
            inferredSubstitutions = inferDelegatedHktTypeParameters(candidateType, requiredWithoutReceiver, true);
        }
        if (inferredSubstitutions == null) return null;
        final var substitutions = inferredSubstitutions;
        if (candidateType.typeParameters().stream()
                .anyMatch(parameter ->
                        !(substitutions.get(parameter) instanceof TypeParameterDescriptor requiredParameter)
                                || !compatibleDelegatedTypeParameters(parameter, requiredParameter, substitutions))) {
            return null;
        }
        final var normalizedCandidateType = TypeDescriptor.functionWithEffectsOf(
                candidateType.name(),
                TypeSubstitution.substitute(candidateType.returnType(), substitutions),
                candidateType.parameters().stream()
                        .map(parameter -> TypeSubstitution.substitute(parameter, substitutions))
                        .toList(),
                requiredWithoutReceiver.typeParameters(),
                candidateType.raisedEffects().stream()
                        .map(effect -> TypeSubstitution.substitute(effect, substitutions))
                        .toList());
        if (!compatibleDelegatedHktSignatures(
                context, requiredWithoutReceiver, required.variadic(), normalizedCandidateType, candidate.variadic()))
            return null;
        return new DelegatedHktMethod(candidate, Map.copyOf(substitutions));
    }

    private static LinkedHashMap<TypeParameterDescriptor, TypeDescriptor> inferDelegatedHktTypeParameters(
            final FunctionDescriptor candidate,
            final FunctionDescriptor required,
            final boolean allowCompatibleGenericBases) {
        final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        for (var index = 0; index < candidate.arity(); index++) {
            if (!matchHktMethodType(
                    candidate.parameters().get(index),
                    required.parameters().get(index),
                    candidate.typeParameters(),
                    substitutions,
                    allowCompatibleGenericBases)) return null;
        }
        final var returnSubstitutions = new LinkedHashMap<>(substitutions);
        if (matchHktMethodType(
                candidate.returnType(),
                required.returnType(),
                candidate.typeParameters(),
                returnSubstitutions,
                allowCompatibleGenericBases)) {
            substitutions.clear();
            substitutions.putAll(returnSubstitutions);
        }
        return substitutions;
    }

    private static boolean compatibleDelegatedHktSignatures(
            final ResolutionContext context,
            final FunctionDescriptor required,
            final boolean requiredVariadic,
            final FunctionDescriptor candidate,
            final boolean candidateVariadic) {
        if (requiredVariadic != candidateVariadic
                || required.typeParameters().size()
                        != candidate.typeParameters().size()
                || required.arity() != candidate.arity()) return false;
        if (DeclarationResolver.compatibleMethodSignatures(
                context, required, requiredVariadic, candidate, candidateVariadic)) return true;
        for (var index = 0; index < required.arity(); index++) {
            if (!context.typeCompatibility.canAssign(
                    candidate.parameters().get(index), required.parameters().get(index))) {
                return false;
            }
        }
        if (!context.typeCompatibility.canAssign(required.returnType(), candidate.returnType())) return false;
        final var requiredEffects = required.raisedEffects();
        return EffectRows.includedIn(candidate.raisedEffects(), requiredEffects, context.effectHierarchy);
    }

    private static boolean compatibleDelegatedTypeParameters(
            final TypeParameterDescriptor candidate,
            final TypeParameterDescriptor required,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions) {
        final var candidateBounds = candidate.bounds().stream()
                .map(bound -> TypeSubstitution.substitute(bound, substitutions))
                .toList();
        final var compatible = candidate.isHigherKinded() == required.isHigherKinded()
                && candidate.variance() == required.variance()
                && (candidate.admitsNullableArguments() || !required.admitsNullableArguments())
                && candidate.isEffectKind() == required.isEffectKind()
                && candidate.isEffectRowKind() == required.isEffectRowKind()
                && (candidate.admitsMutableArguments() || !required.admitsMutableArguments())
                && candidateBounds.equals(required.bounds());
        return compatible;
    }

    private static boolean matchHktMethodType(
            final TypeDescriptor pattern,
            final TypeDescriptor actual,
            final List<TypeParameterDescriptor> parameters,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
            final boolean allowCompatibleGenericBases) {
        if (pattern instanceof TypeParameterDescriptor parameter && parameters.contains(parameter)) {
            final var previous = substitutions.putIfAbsent(parameter, actual);
            return previous == null || previous.equals(actual);
        }
        if (pattern instanceof ReferenceDescriptor patternReference
                && actual instanceof ReferenceDescriptor actualReference) {
            return matchHktMethodType(
                    patternReference.baseType(),
                    actualReference.baseType(),
                    parameters,
                    substitutions,
                    allowCompatibleGenericBases);
        }
        if (pattern instanceof NullableDescriptor patternNullable
                && actual instanceof NullableDescriptor actualNullable) {
            return matchHktMethodType(
                    patternNullable.baseType(),
                    actualNullable.baseType(),
                    parameters,
                    substitutions,
                    allowCompatibleGenericBases);
        }
        if (pattern instanceof ArrayDescriptor patternArray && actual instanceof ArrayDescriptor actualArray) {
            return matchHktMethodType(
                    patternArray.elementType(),
                    actualArray.elementType(),
                    parameters,
                    substitutions,
                    allowCompatibleGenericBases);
        }
        if (pattern instanceof GenericDescriptor patternGeneric && actual instanceof GenericDescriptor actualGeneric) {
            if ((!allowCompatibleGenericBases && !patternGeneric.baseType().equals(actualGeneric.baseType()))
                    || patternGeneric.typeParameters().size()
                            != actualGeneric.typeParameters().size()) return false;
            for (var index = 0; index < patternGeneric.typeParameters().size(); index++) {
                if (!matchHktMethodType(
                        patternGeneric.typeParameters().get(index),
                        actualGeneric.typeParameters().get(index),
                        parameters,
                        substitutions,
                        allowCompatibleGenericBases)) return false;
            }
            return true;
        }
        if (pattern instanceof TypeConstructorDescriptor patternConstructor
                && actual instanceof TypeConstructorDescriptor actualConstructor) {
            if (!patternConstructor.baseType().equals(actualConstructor.baseType())
                    || patternConstructor.arguments().size()
                            != actualConstructor.arguments().size()) return false;
            for (var index = 0; index < patternConstructor.arguments().size(); index++) {
                if (!matchHktMethodType(
                        patternConstructor.arguments().get(index),
                        actualConstructor.arguments().get(index),
                        parameters,
                        substitutions,
                        allowCompatibleGenericBases)) return false;
            }
            return true;
        }
        if (pattern instanceof AppliedConstructorDescriptor patternApplied
                && actual instanceof AppliedConstructorDescriptor actualApplied) {
            return patternApplied.constructor().equals(actualApplied.constructor())
                    && matchHktMethodType(
                            patternApplied.argument(),
                            actualApplied.argument(),
                            parameters,
                            substitutions,
                            allowCompatibleGenericBases);
        }
        if (pattern instanceof FunctionDescriptor patternFunction
                && actual instanceof FunctionDescriptor actualFunction) {
            if (patternFunction.isHandler() != actualFunction.isHandler()
                    || patternFunction.arity() != actualFunction.arity()
                    || !patternFunction.typeParameters().isEmpty()
                    || !actualFunction.typeParameters().isEmpty()
                    || patternFunction.raisedEffects().size()
                            != actualFunction.raisedEffects().size()
                    || patternFunction.handledEffects().size()
                            != actualFunction.handledEffects().size()) return false;
            for (var index = 0; index < patternFunction.arity(); index++) {
                if (!matchHktMethodType(
                        patternFunction.parameters().get(index),
                        actualFunction.parameters().get(index),
                        parameters,
                        substitutions,
                        allowCompatibleGenericBases)) return false;
            }
            if (!matchHktMethodType(
                    patternFunction.returnType(),
                    actualFunction.returnType(),
                    parameters,
                    substitutions,
                    allowCompatibleGenericBases)) return false;
            for (var index = 0; index < patternFunction.raisedEffects().size(); index++) {
                if (!matchHktMethodType(
                        patternFunction.raisedEffects().get(index),
                        actualFunction.raisedEffects().get(index),
                        parameters,
                        substitutions,
                        allowCompatibleGenericBases)) return false;
            }
            for (var index = 0; index < patternFunction.handledEffects().size(); index++) {
                if (!matchHktMethodType(
                        patternFunction.handledEffects().get(index),
                        actualFunction.handledEffects().get(index),
                        parameters,
                        substitutions,
                        allowCompatibleGenericBases)) return false;
            }
            return true;
        }
        return allowCompatibleGenericBases || pattern.equals(actual);
    }

    private static Map<TypeParameterDescriptor, TypeDescriptor> classSubstitutionsForReceiver(
            final Stmt.ClassDecl target, final TypeDescriptor receiver) {
        final var base = receiver instanceof ReferenceDescriptor reference ? reference.baseType() : receiver;
        if (target.typeParameters().isEmpty()) {
            return simpleName(nominalName(base)).equals(simpleName(target.name().lexeme())) ? Map.of() : null;
        }
        if (!(base instanceof GenericDescriptor generic)
                || !simpleName(generic.baseType().name())
                        .equals(simpleName(target.name().lexeme()))
                || generic.typeParameters().size() != target.typeParameters().size()) return null;
        final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        for (var index = 0; index < target.typeParameters().size(); index++) {
            substitutions.put(
                    target.typeParameters().get(index), generic.typeParameters().get(index));
        }
        return substitutions;
    }

    /// Source-written constructor patterns may name their head without a package, while a witness
    /// target records the resolved nominal name. Reuse the pattern's head so the arguments can be
    /// matched to recover the witness type arguments.
    private static TypeDescriptor alignConstructor(final TypeDescriptor pattern, final TypeDescriptor actual) {
        if (!(pattern instanceof TypeConstructorDescriptor patternConstructor)) return actual;
        final var base = actual instanceof ReferenceDescriptor reference ? reference.baseType() : actual;
        if (patternConstructor
                .baseType()
                .equals(base instanceof TypeConstructorDescriptor constructor ? constructor.baseType() : base))
            return actual;
        if (!simpleName(patternConstructor.baseType().name()).equals(simpleName(nominalName(base)))) return actual;
        if (base instanceof TypeConstructorDescriptor actualConstructor) {
            return new TypeConstructorDescriptor(patternConstructor.baseType(), actualConstructor.arguments());
        }
        if (!(base instanceof GenericDescriptor generic)
                || generic.typeParameters().size()
                        != patternConstructor.arguments().size()) {
            return actual;
        }
        final var arguments =
                new ArrayList<TypeDescriptor>(patternConstructor.arguments().size());
        for (int index = 0; index < patternConstructor.arguments().size(); index++) {
            final var patternArgument = patternConstructor.arguments().get(index);
            arguments.add(
                    patternArgument instanceof InferDescriptor
                            ? patternArgument
                            : generic.typeParameters().get(index));
        }
        return new TypeConstructorDescriptor(patternConstructor.baseType(), arguments);
    }

    static String simpleName(final String qualifiedName) {
        final var separator = qualifiedName.lastIndexOf('.');
        return separator < 0 ? qualifiedName : qualifiedName.substring(separator + 1);
    }

    /// Resolves a `deriving` entry through the file's imports and aliases, then falls back to the
    /// historical unqualified names for the contracts the compiler can synthesize.
    private static String derivedContractName(final ResolutionContext context, final Token derived) {
        final var resolved = TypeResolver.resolveTypeName(context, derived.lexeme(), derived);
        return switch (resolved) {
            case "Eq" -> "zeron.lang.Eq";
            case "Hashable" -> "zeron.lang.Hashable";
            case "Encode" -> "zeron.serialization.Encode";
            case "Decode" -> "zeron.serialization.Decode";
            case "Codec" -> "zeron.serialization.Codec";
            case "Shape" -> "zeron.serialization.Shape";
            default -> resolved;
        };
    }

    private static boolean namesEqualityOrHashing(final Token token) {
        final var name = token.lexeme();
        final var simple = name.substring(name.lastIndexOf('.') + 1);
        return simple.equals("Eq") || simple.equals("Hashable");
    }

    private static void registerConstructorWitness(
            final ResolutionContext context,
            final Stmt.Witness witness,
            final String packageName,
            final Stmt.ContractDecl contract) {
        if (witness.delegating() && !isClassHktImplementation(context, witness)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_DERIVED_WITNESS,
                    witness.name(),
                    "A delegating witness must target a declared Zeron class."));
        }
        final var contractArguments = typeArguments(witness.contractType());
        if (!witness.higherKinded()
                || !(witness.targetType() instanceof TypeConstructorDescriptor)
                || contractArguments.size() != 1
                || !witness.targetType().equals(contractArguments.getFirst())) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_WITNESS_DECLARATION,
                    witness.name(),
                    "An HKT witness must use the same constructor pattern in its contract and target."));
            return;
        }
        final var targetConstructor = (TypeConstructorDescriptor) witness.targetType();
        if (context.classes.get(targetConstructor.baseType().name()) == null
                && context.sums.get(targetConstructor.baseType().name()) == null
                && context.products.get(targetConstructor.baseType().name()) == null
                && !targetConstructor.baseType().name().equals("Array")) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_WITNESS_DECLARATION,
                    witness.name(),
                    "An HKT witness target must be a declared Zeron type constructor."));
        }
        for (final var parameter : witness.typeParameters()) {
            if (targetConstructor.arguments().stream()
                    .noneMatch(argument -> containsTypeParameter(argument, parameter))) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_GENERIC_DECLARATION,
                        witness.name(),
                        "HKT witness type parameter '" + parameter.name()
                                + "' must occur in its constructor pattern."));
            }
        }
        if (!validateWitnessMethods(context, witness, contract)) return;
        markNewtypeWitnessHelpers(context, witness);
        context.typeClassWitnesses.add(new WitnessEntry(witness, packageName));
    }

    private static boolean isClassHktImplementation(final ResolutionContext context, final Stmt.Witness witness) {
        return context.classes.values().stream()
                .anyMatch(classDeclaration ->
                        classDeclaration.higherKindedImplementations().contains(witness));
    }

    private static boolean targetIsPublic(
            final ResolutionContext context, final com.maruseron.zeron.domain.TypeDescriptor targetType) {
        if (BuiltinTypes.isIntrinsicTarget(targetType)) return true;
        final var name = nominalName(targetType);
        final var classDeclaration = context.classes.get(name);
        if (classDeclaration != null) return classDeclaration.isPublic();
        final var sum = context.sums.get(name);
        if (sum != null) return sum.isPublic();
        final var product = context.products.get(name);
        if (product != null) return product.isPublic();
        final var newtype = context.newtypes.get(name);
        return newtype != null && newtype.isPublic();
    }

    private static boolean containsTypeParameter(final TypeDescriptor type, final TypeParameterDescriptor parameter) {
        if (type.equals(parameter)) return true;
        return switch (type) {
            case AppliedConstructorDescriptor applied -> containsTypeParameter(applied.argument(), parameter);
            case TypeConstructorDescriptor constructor ->
                constructor.arguments().stream().anyMatch(argument -> containsTypeParameter(argument, parameter));
            case GenericDescriptor generic ->
                generic.typeParameters().stream().anyMatch(argument -> containsTypeParameter(argument, parameter));
            case NullableDescriptor nullable -> containsTypeParameter(nullable.baseType(), parameter);
            case ReferenceDescriptor reference -> containsTypeParameter(reference.baseType(), parameter);
            case ArrayDescriptor array -> containsTypeParameter(array.elementType(), parameter);
            case FunctionDescriptor function ->
                containsTypeParameter(function.returnType(), parameter)
                        || function.parameters().stream()
                                .anyMatch(argument -> containsTypeParameter(argument, parameter));
            default -> false;
        };
    }

    static void registerDerived(final ResolutionContext context, final Stmt declaration, final String packageName) {
        final var name = declaredTypeName(declaration);
        if (name == null) return;
        final var derives = new ArrayList<>(derivedContracts(declaration));
        final var dataClass = declaration instanceof Stmt.ClassDecl classDeclaration && classDeclaration.dataClass();
        final var product = declaration instanceof Stmt.ProductDecl;
        final var sum = declaration instanceof Stmt.SumDecl;
        if (dataClass) {
            if (derives.removeIf(token -> derivedContractName(context, token).equals("zeron.lang.Eq"))) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_DERIVED_WITNESS,
                        name,
                        "Data classes have intrinsic structural Eq; do not derive Eq explicitly."));
            }
            derives.add(new Token(TokenType.IDENTIFIER, "zeron.lang.Eq", null, name.span()));
        }
        if (derives.stream()
                .anyMatch(token -> derivedContractName(context, token).equals("zeron.serialization.Codec"))) {
            if (derives.stream()
                    .noneMatch(token -> derivedContractName(context, token).equals("zeron.serialization.Encode"))) {
                derives.add(new Token(TokenType.IDENTIFIER, "zeron.serialization.Encode", null, name.span()));
            }
            if (derives.stream()
                    .noneMatch(token -> derivedContractName(context, token).equals("zeron.serialization.Decode"))) {
                derives.add(new Token(TokenType.IDENTIFIER, "zeron.serialization.Decode", null, name.span()));
            }
        }
        if (derives.stream()
                        .anyMatch(token -> derivedContractName(context, token).equals("zeron.serialization.Encode"))
                && derives.stream()
                        .anyMatch(token -> derivedContractName(context, token).equals("zeron.serialization.Decode"))
                && derives.stream()
                        .noneMatch(token -> derivedContractName(context, token).equals("zeron.serialization.Codec"))) {
            derives.add(new Token(TokenType.IDENTIFIER, "zeron.serialization.Codec", null, name.span()));
        }
        if (derives.isEmpty()) return;
        final var parameters = typeParameters(declaration);
        final var target = parameters.isEmpty()
                ? (TypeDescriptor) TypeDescriptor.ofName(name.lexeme())
                : TypeDescriptor.genericOf(
                        TypeDescriptor.ofName(name.lexeme()),
                        parameters.stream()
                                .map(parameter -> (TypeDescriptor) parameter)
                                .toList());
        final var componentTypes = componentTypes(declaration);
        componentTypes.forEach(type -> TypeResolver.validateType(context, type, name));
        final var requested = new HashSet<String>();
        for (final var derived : derives) {
            // ZEP-0235: a derived Eq or Hashable reads every element. A multi-element affine
            // container cannot allow that read without consuming the element. Check the written name
            // first, so the dedicated diagnostic does not depend on the contract being in scope.
            if (namesEqualityOrHashing(derived)
                    && declaration instanceof Stmt.ClassDecl classDeclaration
                    && AdmittedContainerRules.isMultiElementAffine(classDeclaration)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.AFFINE_CONTAINER_OBSERVATION,
                        derived,
                        "A multi-element affine container cannot derive '" + derived.lexeme()
                                + "'; reading every element would not consume it."));
                continue;
            }
            final var contractName = derivedContractName(context, derived);
            if (!DERIVABLE_CONTRACTS.contains(contractName)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_DERIVED_WITNESS,
                        derived,
                        "Contract '" + contractName + "' cannot currently be derived."));
                continue;
            }
            if (!requested.add(contractName)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME,
                        derived,
                        "A derived contract may be listed only once."));
                continue;
            }
            if (contractName.startsWith("zeron.serialization.") && !(product || sum || dataClass)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_DERIVED_WITNESS,
                        derived,
                        "Only products, sums, and transparent data classes can derive this contract."));
                continue;
            }
            if (product || sum) {
                if (contractName.equals("zeron.lang.Eq")) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_DERIVED_WITNESS,
                            derived,
                            "Products and sums already have structural Eq evidence."));
                    continue;
                }
            } else if (!dataClass
                    && contractName.equals("zeron.lang.Hashable")
                    && !derives.stream()
                            .anyMatch(
                                    token -> derivedContractName(context, token).equals("zeron.lang.Eq"))) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_DERIVED_WITNESS,
                        derived,
                        "Hashable derivation requires structural Eq derivation."));
                continue;
            }
            if (contractName.equals("zeron.lang.Eq") && hasCustomEquality(context, declaration, target)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_DERIVED_WITNESS,
                        derived,
                        "Eq cannot be derived for a type with custom Eq."));
                continue;
            }
            if (contractName.equals("zeron.lang.Hashable") && hasCustomEquality(context, declaration, target)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_DERIVED_WITNESS,
                        derived,
                        "Hashable cannot be derived for a type with custom Eq."));
                continue;
            }
            final var emptyRow = com.maruseron.zeron.domain.EffectRows.of(List.<TypeDescriptor>of());
            final var decodeRow = declaration instanceof Stmt.ClassDecl dataClassDecl && dataClassDecl.dataClass()
                    ? com.maruseron.zeron.domain.EffectRows.of(dataClassDecl.declaredConstructorEffects())
                    : emptyRow;
            final var contractArguments = switch (contractName) {
                case "zeron.serialization.Encode" -> List.<TypeDescriptor>of(target, emptyRow);
                case "zeron.serialization.Decode" -> List.<TypeDescriptor>of(target, decodeRow);
                case "zeron.serialization.Codec" -> List.<TypeDescriptor>of(target, emptyRow);
                default -> List.<TypeDescriptor>of(target);
            };
            final var requiredContract =
                    TypeDescriptor.genericOf(TypeDescriptor.ofName(contractName), contractArguments);
            final var requirements = new ArrayList<Stmt.WitnessRequirement>();
            if (contractName.equals("zeron.lang.Eq")) {
                for (final var componentType : componentTypes) {
                    if (!isDirectlyRecursive(componentType, target)) {
                        requirements.add(new Stmt.WitnessRequirement(
                                TypeDescriptor.genericOf(
                                        TypeDescriptor.ofName("zeron.lang.Eq"), List.of(componentType)),
                                componentType));
                    }
                }
            } else if (contractName.equals("zeron.lang.Hashable")) {
                for (final var componentType : componentTypes) {
                    if (!isDirectlyRecursive(componentType, target)) {
                        requirements.add(new Stmt.WitnessRequirement(
                                TypeDescriptor.genericOf(
                                        TypeDescriptor.ofName("zeron.lang.Hashable"), List.of(componentType)),
                                componentType));
                    }
                }
            }
            if (contractName.equals("zeron.serialization.Encode")
                    || contractName.equals("zeron.serialization.Decode")) {
                for (final var componentType : componentTypes) {
                    if (isDirectlyRecursive(componentType, target)) continue;
                    final var valueType =
                            componentType instanceof NullableDescriptor nullable ? nullable.baseType() : componentType;
                    requirements.add(new Stmt.WitnessRequirement(
                            TypeDescriptor.genericOf(TypeDescriptor.ofName(contractName), List.of(valueType, emptyRow)),
                            valueType));
                }
            } else if (contractName.equals("zeron.serialization.Codec")) {
                requirements.add(new Stmt.WitnessRequirement(
                        TypeDescriptor.genericOf(
                                TypeDescriptor.ofName("zeron.serialization.Encode"), List.of(target, emptyRow)),
                        target));
                requirements.add(new Stmt.WitnessRequirement(
                        TypeDescriptor.genericOf(
                                TypeDescriptor.ofName("zeron.serialization.Decode"), List.of(target, decodeRow)),
                        target));
            }
            final var syntheticName = new Token(
                    TokenType.IDENTIFIER,
                    "$zeron$derived$" + name.lexeme() + "$" + simpleName(contractName),
                    null,
                    derived.span());
            final var witness = new Stmt.Witness(
                    syntheticName, parameters, requiredContract, target, List.of(), true, requirements);
            register(context, witness, packageName);
        }
    }

    private static Token declaredTypeName(final Stmt declaration) {
        return switch (declaration) {
            case Stmt.ClassDecl value -> value.name();
            case Stmt.ProductDecl value -> value.name();
            case Stmt.SumDecl value -> value.name();
            case Stmt.NewtypeDecl value -> value.name();
            default -> null;
        };
    }

    private static List<TypeParameterDescriptor> typeParameters(final Stmt declaration) {
        return switch (declaration) {
            case Stmt.ClassDecl value -> value.typeParameters();
            case Stmt.ProductDecl value -> value.typeParameters();
            case Stmt.SumDecl value -> value.typeParameters();
            case Stmt.NewtypeDecl value -> value.typeParameters();
            default -> List.of();
        };
    }

    private static List<Token> derivedContracts(final Stmt declaration) {
        return switch (declaration) {
            case Stmt.ClassDecl value -> value.derivedContracts();
            case Stmt.ProductDecl value -> value.derivedContracts();
            case Stmt.SumDecl value -> value.derivedContracts();
            case Stmt.NewtypeDecl value -> value.derivedContracts();
            default -> List.of();
        };
    }

    private static List<TypeDescriptor> componentTypes(final Stmt declaration) {
        return switch (declaration) {
            case Stmt.ClassDecl value -> {
                if (value.dataClass()) {
                    yield value.dataComponents().stream()
                            .map(Stmt.ProductComponent::type)
                            .toList();
                }
                final var typesByName = new LinkedHashMap<String, TypeDescriptor>();
                value.fields().forEach(field -> typesByName.put(field.name().lexeme(), field.type()));
                value.properties().stream()
                        .filter(property -> !property.isCustom())
                        .forEach(property -> typesByName.put(property.name().lexeme(), property.type()));
                if (value.storedStateOrder().isEmpty()) yield List.copyOf(typesByName.values());
                yield value.storedStateOrder().stream()
                        .map(Token::lexeme)
                        .filter(typesByName::containsKey)
                        .map(typesByName::get)
                        .toList();
            }
            case Stmt.ProductDecl value ->
                value.components().stream().map(Stmt.ProductComponent::type).toList();
            case Stmt.SumDecl value ->
                value.cases().stream()
                        .flatMap(sumCase -> sumCase.payloads().stream())
                        .map(Stmt.SumPayload::type)
                        .toList();
            case Stmt.NewtypeDecl value -> List.of(value.underlyingType());
            default -> List.of();
        };
    }

    private static boolean isDirectlyRecursive(final TypeDescriptor component, final TypeDescriptor target) {
        final var unwrapped = component instanceof NullableDescriptor nullable ? nullable.baseType() : component;
        return nominalName(unwrapped).equals(nominalName(target))
                && typeArguments(unwrapped).equals(typeArguments(target));
    }

    private static boolean hasCustomEquality(
            final ResolutionContext context, final Stmt declaration, final TypeDescriptor target) {
        if (declaration instanceof Stmt.ClassDecl classDeclaration
                && ContractComposition.forClass(context, classDeclaration).stream()
                        .anyMatch(applied ->
                                nominalName(appliedType(applied, Map.of())).equals("zeron.lang.Eq"))) return true;
        return context.typeClassWitnesses.stream()
                .anyMatch(entry -> !entry.declaration().derived()
                        && isEqContract(entry.declaration().contractType())
                        && matchPattern(
                                entry.declaration().targetType(),
                                target,
                                entry.declaration().typeParameters(),
                                new LinkedHashMap<>()));
    }

    /// Validates that every `import witness` names a public, named, non-default witness exported
    /// by the imported package. Defaults are reached through their target type instead.
    static List<ResolutionError> witnessImportErrors(
            final ResolutionContext context, final List<CompilationUnit> units) {
        final var errors = new ArrayList<ResolutionError>();
        final var witnessPackages = new HashSet<String>();
        for (final var entry : context.typeClassWitnesses) witnessPackages.add(entry.packageName());
        witnessPackages.addAll(context.declarationPackages.values());
        for (final var unit : units) {
            for (final var importDeclaration : unit.imports()) {
                if (!importDeclaration.witness()) continue;
                final var target = importDeclaration.qualifiedName();
                if (importDeclaration.onDemand()) {
                    if (!witnessPackages.contains(target)) {
                        errors.add(new ResolutionError(
                                DiagnosticCatalog.INVALID_OR_CONFLICTING_IMPORT,
                                importDeclaration.location(),
                                "Unknown witness package '" + target + "'."));
                    }
                    continue;
                }
                final var separator = target.lastIndexOf('.');
                final var witnessPackage = separator < 0 ? "" : target.substring(0, separator);
                final var witnessName = separator < 0 ? target : target.substring(separator + 1);
                final var candidate = context.typeClassWitnesses.stream()
                        .filter(entry -> entry.packageName().equals(witnessPackage)
                                && entry.declaration().sourceName() != null
                                && entry.declaration().sourceName().lexeme().equals(witnessName))
                        .findFirst()
                        .orElse(null);
                if (candidate == null) {
                    errors.add(new ResolutionError(
                            DiagnosticCatalog.INVALID_OR_CONFLICTING_IMPORT,
                            importDeclaration.location(),
                            "Unknown witness '" + target + "'."));
                } else if (candidate.declaration().isDefault()) {
                    errors.add(new ResolutionError(
                            DiagnosticCatalog.INVALID_OR_CONFLICTING_IMPORT,
                            importDeclaration.location(),
                            "Default witness '" + target
                                    + "' is canonical evidence and cannot be imported explicitly."));
                } else if (!candidate.declaration().isPublic()) {
                    errors.add(new ResolutionError(
                            DiagnosticCatalog.INACCESSIBLE_DECLARATION,
                            importDeclaration.location(),
                            "Witness '" + target + "' is not public."));
                }
            }
        }
        return errors;
    }

    /// ZEP-0231 declaration check: when a canonical provider has no type arguments, its own
    /// declaration fixes the target and prerequisites, so a missing canonical prerequisite is a
    /// declaration error rather than only a use-site error.
    static List<ResolutionError> canonicalDeclarationErrors(
            final ResolutionContext context, final Set<Stmt.Witness> reported) {
        final var errors = new ArrayList<ResolutionError>();
        for (final var entry : context.typeClassWitnesses) {
            final var witness = entry.declaration();
            if (!isCanonical(context, entry) || !isCanonicalEvidenceActive(context, entry, witness)) {
                continue;
            }
            if (!witness.typeParameters().isEmpty() || !reported.add(witness)) continue;
            final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
            final var resolving = new HashSet<String>();
            final var contract = context.contracts.get(nominalName(witness.targetType()));
            boolean available = true;
            final var target = witness.targetType();
            for (final var requirement : witness.requirements()) {
                if (!hasEvidence(
                        context,
                        requirement.contractType(),
                        requirement.targetType(),
                        witness.name(),
                        resolving,
                        true)) {
                    available = false;
                    break;
                }
            }
            if (!available) continue;
            final var usedContract = context.contracts.get(nominalName(witness.contractType()));
            final var contractUse = contractUse(witness.contractType());
            if (usedContract == null || contractUse == null) continue;
            // A higher-kinded contract applies to a constructor pattern such as `Box<_>`, so the
            // declaration does not determine a concrete prerequisite target. Canonical closure is
            // checked at each instantiation instead.
            if (usedContract.higherKinded()) continue;
            for (final var applied : ContractComposition.closure(context, contractUse)) {
                if (applied.declaration() == usedContract) continue;
                final var requiredContract = appliedType(applied, Map.of());
                if (!hasEvidence(context, requiredContract, target, witness.name(), resolving, true)) {
                    errors.add(new ResolutionError(
                            DiagnosticCatalog.INVALID_WITNESS_DECLARATION,
                            witness.name(),
                            "Canonical provider requires '"
                                    + TypeFormatter.format(requiredContract) + "' for '"
                                    + TypeFormatter.format(target)
                                    + "', but that prerequisite has no canonical provider. Declare a "
                                    + "'default' witness or nominal/derived evidence beside the type."));
                    break;
                }
            }
        }
        return errors;
    }

    static List<ResolutionError> activeOverlapErrors(
            final ResolutionContext context, final Set<Long> previouslyReportedPairs) {
        final var errors = new ArrayList<ResolutionError>();
        for (int firstIndex = 0; firstIndex < context.typeClassWitnesses.size(); firstIndex++) {
            final var first = context.typeClassWitnesses.get(firstIndex);
            if (!isActive(context, first)) continue;
            for (int secondIndex = firstIndex + 1; secondIndex < context.typeClassWitnesses.size(); secondIndex++) {
                final var second = context.typeClassWitnesses.get(secondIndex);
                if (!isActive(context, second)) continue;
                final long pairKey = ((long) firstIndex << Integer.SIZE) | secondIndex;
                if (!previouslyReportedPairs.add(pairKey)
                        || !WitnessPatternUnifier.overlaps(first.declaration(), second.declaration())) continue;
                // ZEP-0232: a named witness is selected explicitly, so it can coexist with other
                // named witnesses and with the canonical provider for the same pattern.
                if (first.declaration().sourceName() != null
                        || second.declaration().sourceName() != null) continue;
                final var firstCanonical = isCanonical(context, first);
                final var secondCanonical = isCanonical(context, second);
                if (firstCanonical != secondCanonical) {
                    final var canonical = firstCanonical ? first : second;
                    final var ordinary = firstCanonical ? second : first;
                    // Canonical evidence is active everywhere, so a named alternative declared in
                    // another package is still allowed to coexist with it and be selected
                    // explicitly. Only an ordinary witness in the target's own package is
                    // rejected at declaration time; elsewhere any conflict surfaces when both
                    // are imported into the same active scope.
                    if (!canonical.packageName().equals(ordinary.packageName())
                            && ordinary.packageName().equals(context.packageName)) continue;
                }
                final var firstDeclaration = first.declaration();
                final var secondDeclaration = second.declaration();
                errors.add(new ResolutionError(
                        DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME,
                        secondDeclaration.name(),
                        "Witness patterns overlap in the active scope: '"
                                + firstDeclaration.contractType().name() + " for "
                                + firstDeclaration.targetType().name()
                                + "' and '" + secondDeclaration.contractType().name() + " for "
                                + secondDeclaration.targetType().name() + "'."));
            }
        }
        return errors;
    }

    private static void validateType(
            final ResolutionContext context, final TypeDescriptor type, final com.maruseron.zeron.scan.Token where) {
        TypeResolver.validateType(context, type, where);
        final var base = type instanceof ReferenceDescriptor reference ? reference.baseType() : type;
        if (!(base instanceof NominalDescriptor
                || base instanceof GenericDescriptor
                || base instanceof TypeConstructorDescriptor
                || base instanceof IntDescriptor
                || base instanceof CharDescriptor
                || base instanceof LongDescriptor
                || base instanceof FloatDescriptor
                || base instanceof BooleanDescriptor
                || base instanceof StringDescriptor
                || base instanceof UnitDescriptor)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_WITNESS_DECLARATION,
                    where,
                    "Witness types must be nominal types or supported built-in scalar types."));
        }
    }

    private static String witnessVariantName(
            final Stmt.Witness witness, final Stmt.ContractDecl contract, final Stmt.ContractMethod required) {
        final var family = DeclarationResolver.isReceiverContextFamily(
                contract, required.name().lexeme());
        return SyntheticNames.witnessMethod(
                witness.name(),
                family
                        ? required.typeDescriptor()
                                .receiverContext()
                                .jvmName(required.name().lexeme())
                        : required.name().lexeme());
    }

    private static boolean witnessProvidesVariant(
            final Stmt.Witness witness, final Stmt.ContractDecl contract, final ContractComposition.MethodSlot slot) {
        final var required = slot.method();
        final var family = DeclarationResolver.isReceiverContextFamily(
                contract, required.name().lexeme());
        final var requiredContext = ((FunctionDescriptor) TypeSubstitution.substitute(
                        required.typeDescriptor(), slot.applied().substitutions()))
                .receiverContext();
        return witness.methods().stream()
                .anyMatch(method -> method.requirementName()
                                .lexeme()
                                .equals(required.name().lexeme())
                        && (!family || method.methodSignature().typeDescriptor().receiverContext() == requiredContext));
    }

    private static Set<Stmt.ContractMethod> supportedWitnessDefaults(
            final ResolutionContext context,
            final Stmt.Witness witness,
            final Stmt.ContractDecl contract,
            final List<ContractComposition.MethodSlot> slots) {
        final var supported = new HashSet<Stmt.ContractMethod>();
        final var explicit = new HashSet<Stmt.ContractMethod>();
        for (final var slot : slots) {
            if (slot.applied().declaration() != contract) continue;
            if (!slot.method().isStatic()
                    && !slot.method().isDefault()
                    && witnessProvidesVariant(witness, contract, slot)) {
                explicit.add(slot.method());
                supported.add(slot.method());
            }
        }
        var changed = true;
        while (changed) {
            changed = false;
            for (final var slot : slots) {
                if (slot.applied().declaration() != contract) continue;
                final var method = slot.method();
                if (!method.isDefault() || supported.contains(method)) continue;
                if (witnessProvidesVariant(witness, contract, slot)) {
                    supported.add(method);
                    changed = true;
                    continue;
                }
                final var dependencies = context.contractDefaultDependencies.get(method);
                if (dependencies == null
                        || dependencies.isEmpty()
                        || dependencies.stream().allMatch(supported::contains)) {
                    supported.add(method);
                    changed = true;
                }
            }
        }
        return supported;
    }

    private static void synthesizeDefaultWitnessMethods(
            final ResolutionContext context,
            final Stmt.Witness witness,
            final Stmt.ContractDecl contract,
            final Map<TypeParameterDescriptor, TypeDescriptor> targetSubstitutions,
            final List<TypeDescriptor> contractArguments) {
        final var allSlots = ContractComposition.methods(context, contractUse(witness.contractType()));
        final var supportedDefaults = supportedWitnessDefaults(context, witness, contract, allSlots);
        final var classBlock = isClassHktImplementation(context, witness);
        for (final var slot : allSlots) {
            final var required = slot.method();
            if (slot.applied().declaration() != contract) continue;
            if (!required.isDefault()
                    || witnessProvidesVariant(witness, contract, slot)
                    || !supportedDefaults.contains(required)) continue;
            if (classBlock && !contract.higherKinded() && !required.isStatic()) continue;
            if (required.isMutating()) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                        required.name(),
                        "Witnesses cannot use mutating default contract methods."));
            }
            final var sourceType = (FunctionDescriptor) TypeSubstitution.substitute(
                    (FunctionDescriptor) TypeSubstitution.substitute(
                            required.typeDescriptor(), slot.applied().substitutions()),
                    targetSubstitutions);
            final var sourceMethod = new Stmt.Function(
                    required.name(),
                    required.parameters(),
                    sourceType,
                    required.body(),
                    false,
                    required.defaultValues(),
                    required.minimumArity(),
                    required.variadic());
            final var helperName = new com.maruseron.zeron.scan.Token(
                    com.maruseron.zeron.scan.TokenType.IDENTIFIER,
                    witnessVariantName(witness, contract, required),
                    null,
                    required.name().span());
            final var helperParameters = new ArrayList<com.maruseron.zeron.scan.Token>();
            if (!required.isStatic()) {
                helperParameters.add(new com.maruseron.zeron.scan.Token(
                        com.maruseron.zeron.scan.TokenType.THIS,
                        "this",
                        null,
                        required.name().span()));
            }
            helperParameters.addAll(required.parameters());
            final var helperTypes = new ArrayList<TypeDescriptor>();
            if (!required.isStatic()) helperTypes.add(witness.targetType());
            helperTypes.addAll(sourceType.parameters());
            final var helperTypeParameters = new ArrayList<TypeParameterDescriptor>(witness.typeParameters());
            helperTypeParameters.addAll(sourceType.typeParameters());
            final var helperType = witnessHelperType(
                    helperName.lexeme(),
                    sourceType,
                    helperTypes,
                    helperTypeParameters,
                    helperTypes.size() > sourceType.parameters().size() ? 0 : -1);
            final var implementation = new Stmt.Function(
                    helperName,
                    helperParameters,
                    helperType,
                    required.body(),
                    false,
                    required.defaultValues(),
                    (required.isStatic() ? 0 : 1) + required.minimumArity(),
                    required.variadic());
            final var method =
                    new Stmt.WitnessMethod(required.name(), sourceMethod, implementation, required.isStatic());
            witness.addMethod(method);
            context.declarationRegistrar.registerFunction(context.packageName, implementation);
        }
    }

    private static void synthesizeDelegatedWitnessMethods(
            final ResolutionContext context,
            final Stmt.Witness witness,
            final Stmt.ContractDecl contract,
            final Stmt.ClassDecl target,
            final Map<TypeParameterDescriptor, TypeDescriptor> classSubstitutions) {
        if (!witness.delegating() || target == null) return;
        final var allSlots = ContractComposition.methods(context, contractUse(witness.contractType()));
        for (final var slot : allSlots) {
            final var required = slot.method();
            if (slot.applied().declaration() != contract) continue;
            if (required.isDefault()
                    || required.isStatic()
                    || required.isMutating()
                    || witnessProvidesVariant(witness, contract, slot)) continue;
            final var requiredType = (FunctionDescriptor) TypeSubstitution.substitute(
                    (FunctionDescriptor) TypeSubstitution.substitute(
                            required.typeDescriptor(), slot.applied().substitutions()),
                    classSubstitutions);
            final var family = DeclarationResolver.isReceiverContextFamily(
                    contract, required.name().lexeme());
            final var targetMethod = target.methods().stream()
                    .filter(method ->
                            method.name().lexeme().equals(required.name().lexeme())
                                    && method.isPublic()
                                    && !method.isMutating())
                    .filter(method -> DeclarationResolver.variantCompatible(
                            context,
                            requiredType,
                            required.variadic(),
                            (FunctionDescriptor)
                                    TypeSubstitution.substitute(method.typeDescriptor(), classSubstitutions),
                            method.variadic(),
                            family))
                    .findFirst()
                    .orElse(null);
            if (targetMethod == null) continue;

            final var sourceMethod = new Stmt.Function(
                    required.name(),
                    required.parameters(),
                    requiredType,
                    List.of(),
                    false,
                    required.defaultValues(),
                    required.minimumArity(),
                    required.variadic());
            final var helperName = new Token(
                    TokenType.IDENTIFIER,
                    witnessVariantName(witness, contract, required),
                    null,
                    required.name().span());
            final var thisToken =
                    new Token(TokenType.THIS, "this", null, required.name().span());
            final var helperParameters = new ArrayList<Token>();
            helperParameters.add(thisToken);
            helperParameters.addAll(required.parameters());
            final var helperTypes = new ArrayList<TypeDescriptor>();
            helperTypes.add(witness.targetType());
            helperTypes.addAll(requiredType.parameters());
            final var helperTypeParameters = new ArrayList<TypeParameterDescriptor>(witness.typeParameters());
            helperTypeParameters.addAll(requiredType.typeParameters());
            final var helperType = witnessHelperType(
                    helperName.lexeme(),
                    requiredType,
                    helperTypes,
                    helperTypeParameters,
                    helperTypes.size() > requiredType.parameters().size() ? 0 : -1);
            final var receiver = new Expr.Variable(thisToken, witness.targetType());
            final var arguments = new ArrayList<Expr>();
            for (var index = 0; index < required.parameters().size(); index++) {
                final var parameter = required.parameters().get(index);
                arguments.add(
                        new Expr.Variable(parameter, requiredType.parameters().get(index)));
            }
            final var call = new Expr.MemberCall(
                    receiver,
                    targetMethod.name(),
                    required.name(),
                    arguments,
                    requiredType.typeParameters().stream()
                            .map(parameter -> (TypeDescriptor) parameter)
                            .toList(),
                    TypeDescriptor.ofInfer());
            final var implementation = new Stmt.Function(
                    helperName,
                    helperParameters,
                    helperType,
                    List.of(new Stmt.Return(call, required.name())),
                    false,
                    required.defaultValues(),
                    required.minimumArity() + 1,
                    required.variadic());
            witness.addMethod(new Stmt.WitnessMethod(required.name(), sourceMethod, implementation, false));
            context.declarationRegistrar.registerFunction(context.packageName, implementation);
        }
    }

    private static FunctionDescriptor witnessHelperType(
            final String helperName,
            final FunctionDescriptor source,
            final List<TypeDescriptor> helperTypes,
            final List<TypeParameterDescriptor> helperTypeParameters,
            final int receiverIndex) {
        final var helper = TypeDescriptor.functionWithEffectsOf(
                helperName, source.returnType(), helperTypes, helperTypeParameters, source.raisedEffects());
        final var scoped = new ArrayList<Boolean>();
        final var modes = new ArrayList<com.maruseron.zeron.domain.ParameterMode>();
        final var borrowOnce = new ArrayList<Boolean>();
        if (helperTypes.size() == source.parameters().size()) {
            scoped.addAll(source.scopedParameterFlags());
            modes.addAll(source.parameterModes());
            borrowOnce.addAll(source.borrowOnceParameterFlags());
        } else if (helperTypes.size() == source.parameters().size() + 1) {
            scoped.add(source.scopedReceiver());
            modes.add(
                    source.borrowReceiver()
                            ? com.maruseron.zeron.domain.ParameterMode.BORROW
                            : source.onceReceiver()
                                    ? com.maruseron.zeron.domain.ParameterMode.ONCE
                                    : com.maruseron.zeron.domain.ParameterMode.ORDINARY);
            borrowOnce.add(false);
            scoped.addAll(source.scopedParameterFlags());
            modes.addAll(source.parameterModes());
            borrowOnce.addAll(source.borrowOnceParameterFlags());
        } else {
            return helper.withAffinitySignature(
                    java.util.Collections.nCopies(helperTypes.size(), false), false,
                    source.onceResult(), false);
        }
        if (receiverIndex >= 0 && receiverIndex < modes.size()) {
            scoped.set(receiverIndex, source.scopedReceiver());
            modes.set(
                    receiverIndex,
                    source.borrowReceiver()
                            ? com.maruseron.zeron.domain.ParameterMode.BORROW
                            : source.onceReceiver()
                                    ? com.maruseron.zeron.domain.ParameterMode.ONCE
                                    : com.maruseron.zeron.domain.ParameterMode.ORDINARY);
            borrowOnce.set(receiverIndex, false);
        }
        helper.withScopedSignature(scoped, false, false)
                .withAffinitySignature(
                        modes.stream()
                                .map(mode -> mode == com.maruseron.zeron.domain.ParameterMode.ONCE)
                                .toList(),
                        false,
                        source.onceResult(),
                        false)
                .withParameterModes(modes, borrowOnce);
        return helper;
    }

    private static boolean validateWitnessMethods(
            final ResolutionContext context, final Stmt.Witness witness, final Stmt.ContractDecl contract) {
        final var allMethodSlots = ContractComposition.methods(context, contractUse(witness.contractType()));
        final var methodSlots = allMethodSlots.stream()
                .filter(slot -> slot.applied().declaration() == contract)
                .toList();
        final var implementations = new LinkedHashMap<String, Stmt.WitnessMethod>();
        final var errors = new ArrayList<ResolutionError>();
        for (final var method : witness.methods()) {
            final var methodContext = method.methodSignature().typeDescriptor().receiverContext();
            final var methodKey = method.requirementName().lexeme() + "#" + methodContext.name();
            if (implementations.putIfAbsent(methodKey, method) != null) {
                errors.add(new ResolutionError(
                        DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME,
                        method.requirementName(),
                        "Duplicate witness method implementation."));
            }
            final var requiredSlot = methodSlots.stream()
                    .filter(slot -> slot.method()
                            .name()
                            .lexeme()
                            .equals(method.requirementName().lexeme()))
                    .filter(slot -> {
                        final var family = DeclarationResolver.isReceiverContextFamily(
                                contract, method.requirementName().lexeme());
                        if (!family) return true;
                        final var requiredContext = ((FunctionDescriptor) TypeSubstitution.substitute(
                                        slot.method().typeDescriptor(),
                                        slot.applied().substitutions()))
                                .receiverContext();
                        return requiredContext == methodContext;
                    })
                    .findFirst()
                    .orElse(null);
            if (requiredSlot == null) {
                final var inheritedOwner = allMethodSlots.stream()
                        .filter(slot -> slot.method()
                                .name()
                                .lexeme()
                                .equals(method.requirementName().lexeme()))
                        .map(slot -> slot.applied().declaration().name().lexeme())
                        .findFirst()
                        .orElse(null);
                final var message = inheritedOwner == null
                        ? "Unknown contract method requirement."
                        : "Witness method '" + method.requirementName().lexeme()
                                + "' is inherited from contract '" + inheritedOwner
                                + "'; declare it on that contract's own witness instead.";
                errors.add(new ResolutionError(
                        DiagnosticCatalog.INVALID_MEMBER_ACCESS, method.requirementName(), message));
                continue;
            }
            if (contract.name().lexeme().equals("zeron.lang.Hashable")
                    && method.requirementName().lexeme().equals(IntrinsicDescriptors.HASH)
                    && method.methodSignature().typeDescriptor().returnType() instanceof IntDescriptor) {
                errors.add(new ResolutionError(
                        DiagnosticCatalog.HASHABLE_HASH_RETURN_TYPE,
                        method.requirementName(),
                        "Hashable.hash returns Long in this release; implement hash(): Long."));
                continue;
            }
            final var required = requiredSlot.method();
            if (required.isStatic() != method.isStatic()) {
                errors.add(new ResolutionError(
                        DiagnosticCatalog.TYPE_MISMATCH_OR_FAILED_INFERENCE,
                        method.requirementName(),
                        "The witness method's static modifier must match the contract requirement."));
            }
            // A mutating operation is implemented with an explicit receiver: the contract may
            // declare an implicit one, but the witness must name the reference it mutates.
            if (!required.isMutating()
                    && Stmt.hasReceiverParameter(required.parameters())
                            != Stmt.hasReceiverParameter(
                                    method.methodSignature().parameters())) {
                errors.add(new ResolutionError(
                        DiagnosticCatalog.TYPE_MISMATCH_OR_FAILED_INFERENCE,
                        method.requirementName(),
                        "The implementation receiver marker must match the contract operation."));
            }
            final var requiredType = (FunctionDescriptor) TypeSubstitution.substitute(
                    required.typeDescriptor(), requiredSlot.applied().substitutions());
            final var implementationType = method.methodSignature().typeDescriptor();
            if (required.isMutating()
                    && (!Stmt.hasReceiverParameter(method.methodSignature().parameters())
                            || !(implementationType.parameters().getFirst() instanceof ReferenceDescriptor))) {
                errors.add(new ResolutionError(
                        DiagnosticCatalog.TYPE_MISMATCH_OR_FAILED_INFERENCE,
                        method.requirementName(),
                        "A mutating operation must implement its receiver by reference."));
            }
            final var compatibleRequiredType = mutatingSignature(
                    requiredType, required, witness, requiredSlot.applied().substitutions());
            final var family = DeclarationResolver.isReceiverContextFamily(
                    contract, required.name().lexeme());
            if (!DeclarationResolver.variantCompatible(
                    context,
                    compatibleRequiredType,
                    required.variadic(),
                    method.methodSignature().typeDescriptor(),
                    method.methodSignature().variadic(),
                    family)) {
                errors.add(new ResolutionError(
                        DiagnosticCatalog.TYPE_MISMATCH_OR_FAILED_INFERENCE,
                        method.requirementName(),
                        "Witness method does not satisfy the contract requirement."));
            }
        }
        if (contract.higherKinded()) {
            final var defaultsByVariant = new LinkedHashMap<String, List<ContractComposition.MethodSlot>>();
            for (final var slot : methodSlots) {
                if (!slot.method().isDefault()) continue;
                final var name = slot.method().name().lexeme();
                final var slotContext = ((FunctionDescriptor) TypeSubstitution.substitute(
                                slot.method().typeDescriptor(), slot.applied().substitutions()))
                        .receiverContext();
                final var key = DeclarationResolver.isReceiverContextFamily(contract, name)
                        ? name + "#" + slotContext.name()
                        : name;
                defaultsByVariant.computeIfAbsent(key, _ -> new ArrayList<>()).add(slot);
            }
            for (final var entry : defaultsByVariant.entrySet()) {
                final var defaults = entry.getValue();
                final var name = defaults.getFirst().method().name().lexeme();
                final var defaultContext = ((FunctionDescriptor) TypeSubstitution.substitute(
                                defaults.getFirst().method().typeDescriptor(),
                                defaults.getFirst().applied().substitutions()))
                        .receiverContext();
                if (implementations.containsKey(name + "#" + defaultContext.name())) continue;
                if (defaults.size() > 1) {
                    errors.add(new ResolutionError(
                            DiagnosticCatalog.INVALID_DERIVED_WITNESS,
                            defaults.getFirst().method().name(),
                            "Multiple inherited HKT defaults named '" + name
                                    + "' require an explicit implementation."));
                }
            }
        }
        final var missing = methodSlots.stream()
                .filter(slot -> !slot.method().isDefault()
                        && !implementations.containsKey(slot.method().name().lexeme()
                                + "#"
                                + ((FunctionDescriptor) TypeSubstitution.substitute(
                                                slot.method().typeDescriptor(),
                                                slot.applied().substitutions()))
                                        .receiverContext()
                                        .name()))
                .toList();
        final var partialClassBlock = isClassHktImplementation(context, witness) && !contract.higherKinded();
        final var missingFamilies = new LinkedHashMap<String, List<ContractComposition.MethodSlot>>();
        final var missingSingle = new ArrayList<ContractComposition.MethodSlot>();
        for (final var slot : missing) {
            final var name = slot.method().name().lexeme();
            if (DeclarationResolver.isReceiverContextFamily(contract, name)) {
                missingFamilies.computeIfAbsent(name, _ -> new ArrayList<>()).add(slot);
            } else {
                missingSingle.add(slot);
            }
        }
        for (final var entry : missingFamilies.entrySet()) {
            final var anyImplemented = methodSlots.stream()
                    .filter(slot -> slot.method().name().lexeme().equals(entry.getKey())
                            && !slot.method().isDefault())
                    .anyMatch(slot ->
                            implementations.containsKey(slot.method().name().lexeme()
                                            + "#"
                                            + ((FunctionDescriptor) TypeSubstitution.substitute(
                                                            slot.method().typeDescriptor(),
                                                            slot.applied().substitutions()))
                                                    .receiverContext()
                                                    .name())
                                    || supportedWitnessDefaults(context, witness, contract, allMethodSlots)
                                            .contains(slot.method()));
            if (!anyImplemented && !partialClassBlock) {
                errors.add(new ResolutionError(
                        DiagnosticCatalog.INCOMPLETE_CONTRACT_IMPLEMENTATION,
                        missing.getFirst().method().name(),
                        "Contract '"
                                + contract.name().lexeme() + "' requires at least one supported "
                                + "receiver-context variant of '" + entry.getKey()
                                + "', but this witness supplies none."));
            }
        }
        if (!missingSingle.isEmpty() && !partialClassBlock) {
            final var missingList = missingSingle;
            var error = new ResolutionError(
                    DiagnosticCatalog.INCOMPLETE_CONTRACT_IMPLEMENTATION,
                    witness.name(),
                    "Missing witness implementation for contract method '"
                            + missingList.getFirst().method().name().lexeme() + "'.");
            final var stubs = missingList.stream()
                    .map(slot -> witnessMethodStub(slot.method(), witnessMethodType(slot)))
                    .toList();
            if (witness.closingBrace() != null && stubs.stream().allMatch(java.util.Objects::nonNull)) {
                final var closingBraceSpan = witness.closingBrace().span();
                final var position = closingBraceSpan.start();
                error = error.withSuggestion(DiagnosticSuggestion.determined(
                        "Add missing witness method stubs",
                        "The witness must implement every required contract method.",
                        new DiagnosticEdit(
                                new SourceSpan(closingBraceSpan.sourcePath(), position, position),
                                String.join("\n", stubs))));
            }
            errors.add(error);
        }
        errors.forEach(error -> context.diagnostics.record(error, context.currentSourcePath));
        return errors.isEmpty();
    }

    private static FunctionDescriptor witnessMethodType(final ContractComposition.MethodSlot slot) {
        return (FunctionDescriptor) TypeSubstitution.substitute(
                slot.method().typeDescriptor(), slot.applied().substitutions());
    }

    private static String witnessMethodStub(final Stmt.ContractMethod required, final FunctionDescriptor requiredType) {
        if (required.parameters().size() != requiredType.parameters().size()
                || required.parameters().stream()
                        .anyMatch(parameter -> parameter.lexeme().equals("this"))) return null;
        final var formattedType = TypeFormatter.format(requiredType);
        final var genericEnd = requiredType.typeParameters().isEmpty() ? -1 : formattedType.indexOf(">(");
        if (!requiredType.typeParameters().isEmpty() && genericEnd < 0) return null;
        final var genericParameters = genericEnd < 0 ? "" : formattedType.substring(0, genericEnd + 1);
        final var parameters = new ArrayList<String>();
        for (var index = 0; index < required.parameters().size(); index++) {
            parameters.add(required.parameters().get(index).lexeme() + ": "
                    + TypeFormatter.format(requiredType.parameters().get(index)));
        }
        final var effects = requiredType.raisedEffects().isEmpty()
                ? ""
                : " performs "
                        + requiredType.raisedEffects().stream()
                                .map(TypeFormatter::format)
                                .collect(java.util.stream.Collectors.joining(", "));
        return (required.isStatic() ? "static " : "") + "fn " + required.name().lexeme()
                + genericParameters + parameters.stream().collect(java.util.stream.Collectors.joining(", ", "(", ")"))
                + ": " + TypeFormatter.format(requiredType.returnType()) + effects
                + " {\n    // TODO: Implement.\n}";
    }

    /// Builds the signature a mutating operation's witness must match.
    ///
    /// An explicit `this` parameter is replaced by a reference. An implicit receiver is not part of
    /// the declared parameters, so the witness receiver is prepended as a mutable reference to the
    /// witness target instead.
    private static FunctionDescriptor mutatingSignature(
            final FunctionDescriptor function,
            final Stmt.ContractMethod required,
            final Stmt.Witness witness,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions) {
        if (!required.isMutating()) return function;
        if (Stmt.hasReceiverParameter(required.parameters())) return withReferenceReceiver(function);
        final var parameters = new ArrayList<TypeDescriptor>();
        parameters.add(new ReferenceDescriptor(TypeSubstitution.substitute(witness.targetType(), substitutions)));
        parameters.addAll(function.parameters());
        return TypeDescriptor.functionWithEffectsOf(
                function.name(),
                function.returnType(),
                parameters,
                function.typeParameters(),
                function.raisedEffects());
    }

    private static FunctionDescriptor withReferenceReceiver(final FunctionDescriptor function) {
        final var parameters = new ArrayList<>(function.parameters());
        parameters.set(0, new ReferenceDescriptor(parameters.getFirst()));
        return TypeDescriptor.functionWithEffectsOf(
                function.name(),
                function.returnType(),
                parameters,
                function.typeParameters(),
                function.raisedEffects());
    }

    private static List<TypeDescriptor> typeArguments(final TypeDescriptor type) {
        final var base = type instanceof ReferenceDescriptor reference ? reference.baseType() : type;
        return base instanceof GenericDescriptor generic ? generic.typeParameters() : List.of();
    }

    private static boolean matchPattern(
            final TypeDescriptor pattern,
            final TypeDescriptor actual,
            final List<TypeParameterDescriptor> parameters,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions) {
        if (pattern instanceof InferDescriptor) return true;
        if (pattern instanceof TypeParameterDescriptor parameter && parameters.contains(parameter)) {
            final var previous = substitutions.putIfAbsent(parameter, actual);
            return previous == null || previous.equals(actual);
        }
        if (pattern instanceof ReferenceDescriptor patternReference
                && actual instanceof ReferenceDescriptor actualReference) {
            return matchPattern(patternReference.baseType(), actualReference.baseType(), parameters, substitutions);
        }
        if (pattern instanceof ReferenceDescriptor patternReference) {
            return matchPattern(patternReference.baseType(), actual, parameters, substitutions);
        }
        if (actual instanceof ReferenceDescriptor actualReference) {
            return matchPattern(pattern, actualReference.baseType(), parameters, substitutions);
        }
        if (pattern instanceof GenericDescriptor patternGeneric && actual instanceof GenericDescriptor actualGeneric) {
            if (!patternGeneric.baseType().equals(actualGeneric.baseType())
                    || patternGeneric.typeParameters().size()
                            != actualGeneric.typeParameters().size()) return false;
            for (int index = 0; index < patternGeneric.typeParameters().size(); index++) {
                if (!matchPattern(
                        patternGeneric.typeParameters().get(index),
                        actualGeneric.typeParameters().get(index),
                        parameters,
                        substitutions)) return false;
            }
            return true;
        }
        if (pattern instanceof TypeConstructorDescriptor patternConstructor
                && actual instanceof TypeConstructorDescriptor actualConstructor) {
            if (!patternConstructor.baseType().equals(actualConstructor.baseType())
                    || patternConstructor.arguments().size()
                            != actualConstructor.arguments().size()) return false;
            for (int index = 0; index < patternConstructor.arguments().size(); index++) {
                if (!matchPattern(
                        patternConstructor.arguments().get(index),
                        actualConstructor.arguments().get(index),
                        parameters,
                        substitutions)) return false;
            }
            return true;
        }
        if (pattern instanceof TypeConstructorDescriptor patternConstructor
                && actual instanceof GenericDescriptor actualGeneric) {
            if (!patternConstructor.baseType().equals(actualGeneric.baseType())
                    || patternConstructor.arguments().size()
                            != actualGeneric.typeParameters().size()) return false;
            for (int index = 0; index < patternConstructor.arguments().size(); index++) {
                if (!matchPattern(
                        patternConstructor.arguments().get(index),
                        actualGeneric.typeParameters().get(index),
                        parameters,
                        substitutions)) return false;
            }
            return true;
        }
        if (pattern instanceof TypeConstructorDescriptor patternConstructor
                && patternConstructor.baseType().name().equals("Array")
                && actual instanceof ArrayDescriptor actualArray) {
            return patternConstructor.arguments().size() == 1
                    && matchPattern(
                            patternConstructor.arguments().getFirst(),
                            actualArray.elementType(),
                            parameters,
                            substitutions);
        }
        return pattern.equals(actual);
    }

    private static String packageOf(final String qualifiedName) {
        final var separator = qualifiedName.lastIndexOf('.');
        return separator < 0 ? "" : qualifiedName.substring(0, separator);
    }

    private static String packageOfTarget(final TypeDescriptor target) {
        final var base = target instanceof ReferenceDescriptor reference ? reference.baseType() : target;
        if (base instanceof TypeConstructorDescriptor constructor
                && constructor.baseType().name().equals("Array")) return "zeron.collections";
        if (base instanceof IntDescriptor
                || base instanceof CharDescriptor
                || base instanceof LongDescriptor
                || base instanceof FloatDescriptor
                || base instanceof BooleanDescriptor
                || base instanceof StringDescriptor
                || base instanceof UnitDescriptor) return "zeron.lang";
        return packageOf(nominalName(base));
    }

    static List<Expr.EvidenceArgument> requirements(
            final ResolutionContext context, final TypeParameterDescriptor parameter) {
        final var result = new ArrayList<Expr.EvidenceArgument>();
        for (int boundIndex = 0; boundIndex < parameter.bounds().size(); boundIndex++) {
            final var bound = parameter.bounds().get(boundIndex);
            final var use = contractUse(bound);
            if (use == null) continue;
            final var usedSlots = context.requiredContractMethodSlots.get(parameter);
            final var allMethods = ContractComposition.methods(context, use);
            for (final var slot : allMethods) {
                final var method = slot.method();
                if (ContractComposition.isShadowedByAncestor(
                        context, use, slot.applied().use(), method)) continue;
                if (allMethods.stream()
                                        .filter(other -> other.method()
                                                .name()
                                                .lexeme()
                                                .equals(method.name().lexeme()))
                                        .count()
                                > 1
                        && (usedSlots == null || usedSlots.isEmpty()
                                ? !method.typeDescriptor().receiverContext().ordinary()
                                : !usedSlots.contains(ReceiverVariants.evidenceSlotKey(boundIndex, slot.index()))))
                    continue;
                final var descriptor = (FunctionDescriptor) TypeSubstitution.substitute(
                        method.typeDescriptor(), slot.applied().substitutions());
                final var methodParameters = new ArrayList<TypeDescriptor>();
                if (!slot.applied().declaration().higherKinded() && !method.isStatic()) {
                    methodParameters.add(parameter);
                }
                methodParameters.addAll(descriptor.parameters());
                final var methodType = TypeDescriptor.functionWithEffectsOf(
                        method.name().lexeme(),
                        descriptor.returnType(),
                        methodParameters,
                        descriptor.typeParameters(),
                        descriptor.raisedEffects());
                result.add(new Expr.EvidenceArgument(
                        parameter,
                        boundIndex,
                        slot.index(),
                        null,
                        null,
                        methodType,
                        Expr.methodEvidenceToken(parameter, boundIndex, slot.index()),
                        true));
            }
        }
        return List.copyOf(result);
    }

    static List<Expr.EvidenceArgument> selectArguments(
            final ResolutionContext context,
            final List<TypeParameterDescriptor> parameters,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
            final com.maruseron.zeron.scan.Token where) {
        return selectArguments(context, parameters, substitutions, where, Map.of());
    }

    static List<Expr.EvidenceArgument> selectArguments(
            final ResolutionContext context,
            final List<TypeParameterDescriptor> parameters,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
            final com.maruseron.zeron.scan.Token where,
            final Map<TypeParameterDescriptor, List<WitnessReference>> witnessIndexes) {
        final var evidence = new ArrayList<Expr.EvidenceArgument>();
        for (final var parameter : parameters) {
            final var actual = substitutions.get(parameter);
            if (actual == null) continue;
            for (final var slot : requirements(context, parameter)) {
                final var requiredBound =
                        TypeSubstitution.substitute(parameter.bounds().get(slot.boundIndex()), substitutions);
                final var evidenceTarget = applyHigherKindedBound(context, requiredBound, actual);
                if (!slot.instanceMethod()) continue;
                final var use = contractUse(requiredBound);
                if (use == null) continue;
                final var methods = ContractComposition.methods(context, use);
                if (slot.constructorIndex() >= methods.size()) continue;
                final var methodSlot = methods.get(slot.constructorIndex());
                final var appliedBound = appliedType(methodSlot.applied(), substitutions);
                final var witnessReference =
                        witnessForBinder(parameter, slot.boundIndex(), witnessIndexes.get(parameter));
                final var explicit = witnessReference != null
                                && witnessReference.kind() == WitnessReference.Kind.NAMED
                                && witnessReference.stableKey() != null
                        ? witnessReference
                        : null;
                final var canonicalSelection = parameter.isCanonicalBound(slot.boundIndex())
                        || witnessReference != null && witnessReference.kind() == WitnessReference.Kind.CANONICAL;
                if (explicit != null) {
                    context.explicitWitnessKeys.push(Set.of(explicit.stableKey()));
                }
                try {
                    evidence.add(selectMethodEvidence(
                            context,
                            parameter,
                            slot.boundIndex(),
                            slot.constructorIndex(),
                            appliedBound,
                            evidenceTarget,
                            methodSlot.method(),
                            where,
                            new HashSet<>(),
                            canonicalSelection));
                } finally {
                    if (explicit != null) context.explicitWitnessKeys.pop();
                }
            }
        }
        return List.copyOf(evidence);
    }

    private static WitnessReference witnessForBinder(
            final TypeParameterDescriptor parameter, final int boundIndex, final List<WitnessReference> witnesses) {
        if (witnesses == null || witnesses.isEmpty()) return null;
        final var binders = parameter.witnessBinders();
        for (int binderIndex = 0; binderIndex < binders.size(); binderIndex++) {
            if (binders.get(binderIndex).boundIndex() != boundIndex) continue;
            if (binderIndex >= witnesses.size()) return null;
            return witnesses.get(binderIndex);
        }
        return null;
    }

    static List<Expr.EvidenceArgument> selectClassArguments(
            final ResolutionContext context,
            final Stmt.ClassDecl declaration,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
            final com.maruseron.zeron.scan.Token where) {
        return selectClassArguments(context, declaration, substitutions, where, Map.of());
    }

    static List<Expr.EvidenceArgument> selectClassArguments(
            final ResolutionContext context,
            final Stmt.ClassDecl declaration,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
            final com.maruseron.zeron.scan.Token where,
            final Map<TypeParameterDescriptor, List<WitnessReference>> witnessIndexes) {
        final var evidence = new ArrayList<Expr.EvidenceArgument>(
                selectArguments(context, declaration.typeParameters(), substitutions, where, witnessIndexes));
        for (final var applied : ContractComposition.forClass(context, declaration)) {
            final var contractSubstitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
            for (final var parameter : applied.declaration().typeParameters()) {
                final var argument = applied.substitutions().get(parameter);
                if (argument != null) {
                    contractSubstitutions.put(parameter, TypeSubstitution.substitute(argument, substitutions));
                }
            }
            evidence.addAll(
                    selectArguments(context, applied.declaration().typeParameters(), contractSubstitutions, where));
        }
        return List.copyOf(evidence);
    }

    static boolean hasEvidence(
            final ResolutionContext context,
            final TypeDescriptor contractType,
            final TypeDescriptor actualType,
            final com.maruseron.zeron.scan.Token where) {
        return hasEvidence(context, contractType, actualType, where, false);
    }

    /// ZEP-0231: a canonical bound considers only owner-scoped canonical providers. Named
    /// witnesses and explicit selections are ordinary evidence and never satisfy this check.
    static boolean hasEvidence(
            final ResolutionContext context,
            final TypeDescriptor contractType,
            final TypeDescriptor actualType,
            final com.maruseron.zeron.scan.Token where,
            final boolean canonical) {
        return hasEvidence(context, contractType, actualType, where, new HashSet<>(), canonical);
    }

    static boolean requireEvidence(
            final ResolutionContext context,
            final TypeDescriptor contractType,
            final TypeDescriptor actualType,
            final com.maruseron.zeron.scan.Token where,
            final boolean canonical) {
        if (hasEvidence(context, contractType, actualType, where, canonical)) return true;
        if (canonical) reportMissingCanonicalEvidence(context, contractType, actualType, where);
        return false;
    }

    static void reportMissingCanonicalEvidence(
            final ResolutionContext context,
            final TypeDescriptor contractType,
            final TypeDescriptor actualType,
            final com.maruseron.zeron.scan.Token where) {
        final var boundText = TypeFormatter.format(contractType);
        final var actualText = TypeFormatter.format(actualType);
        final String message;
        if (actualType instanceof TypeParameterDescriptor parameter) {
            message = "Type parameter '" + parameter.name() + "' does not carry a canonical bound for '"
                    + boundText + "'. Add 'canonical' to that type parameter's bound in the forwarding "
                    + "declaration, or use an ordinary bound where canonical capture is not intended.";
        } else {
            final var ordinary = ordinaryWitnessName(context, contractType, actualType);
            message = "Canonical evidence for '" + boundText + "' on '" + actualText
                    + "' is missing or non-canonical."
                    + (ordinary == null
                            ? ""
                            : " Named witness '" + ordinary + "' is ordinary and does not satisfy a canonical bound.")
                    + " Declare a 'default' witness or nominal/derived evidence beside the type, "
                    + "or use an ordinary bound where canonical capture is not intended.";
        }
        context.diagnostics.abort(new ResolutionError(DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS, where, message));
    }

    private static String ordinaryWitnessName(
            final ResolutionContext context, final TypeDescriptor contractType, final TypeDescriptor actualType) {
        final var actual = actualType instanceof ReferenceDescriptor reference ? reference.baseType() : actualType;
        for (final var entry : context.typeClassWitnesses) {
            final var declaration = entry.declaration();
            if (isCanonical(context, entry) || !isActive(context, entry)) continue;
            if (!nominalName(declaration.contractType()).equals(nominalName(contractType))) continue;
            final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
            if (!matchPattern(declaration.targetType(), actual, declaration.typeParameters(), substitutions)) continue;
            if (!provides(context, declaration, substitutions, contractType)) continue;
            if (declaration.name() == null) return null;
            return simpleName(declaration.name().lexeme());
        }
        return null;
    }

    private static boolean hasEvidence(
            final ResolutionContext context,
            final TypeDescriptor contractType,
            final TypeDescriptor actualType,
            final com.maruseron.zeron.scan.Token where,
            final Set<String> resolving) {
        return hasEvidence(context, contractType, actualType, where, resolving, false);
    }

    private static boolean hasEvidence(
            final ResolutionContext context,
            final TypeDescriptor contractType,
            final TypeDescriptor actualType,
            final com.maruseron.zeron.scan.Token where,
            final Set<String> resolving,
            final boolean canonical) {
        if (TypeCompatibility.isArrayIterableProjection(contractType, actualType)
                || context.typeCompatibility.isContractProjection(contractType, actualType)) return true;
        if (actualType instanceof TypeParameterDescriptor parameter) {
            for (int boundIndex = 0; boundIndex < parameter.bounds().size(); boundIndex++) {
                if (canonical && !parameter.isCanonicalBound(boundIndex)) continue;
                if (entails(context, parameter.bounds().get(boundIndex), contractType)) return true;
            }
        }
        final var evidenceKey = contractType + " for " + actualType + (canonical ? " [canonical]" : "");
        if (!resolving.add(evidenceKey)) return false;
        final var actual = actualType instanceof ReferenceDescriptor reference ? reference.baseType() : actualType;
        try {
            final var constructorAppliedBound = applyHigherKindedBound(context, contractType, actual);
            if (!constructorAppliedBound.equals(actual)) {
                return hasEvidence(context, contractType, constructorAppliedBound, where, resolving, canonical);
            }
            if (isEqContract(contractType)
                    && actual instanceof NullableDescriptor nullable
                    && hasEvidence(
                            context,
                            eqType(context, nullable.baseType()),
                            nullable.baseType(),
                            where,
                            resolving,
                            canonical)) {
                return true;
            }

            if (isHashableContract(contractType)
                    && actual instanceof NullableDescriptor nullable
                    && hasEvidence(
                            context,
                            hashableType(context, nullable.baseType()),
                            nullable.baseType(),
                            where,
                            resolving,
                            canonical)) {
                return true;
            }
            if (hasStructuralProductEquality(context, contractType, actual, where, resolving, canonical)) return true;
            if (hasStructuralSumEquality(context, contractType, actual, where, resolving, canonical)) return true;
            var matchingWitnesses = 0;
            for (final var entry : context.typeClassWitnesses) {
                if (canonical) {
                    if (!isCanonical(context, entry) || !isCanonicalEvidenceActive(context, entry, entry.declaration()))
                        continue;
                } else {
                    if (!isActive(context, entry)) continue;
                    if (shadowedBySelection(context, entry.declaration(), actual)) continue;
                }
                if (entry.declaration().derived()
                        && isEqContract(contractType)
                        && isHashableContract(entry.declaration().contractType())) continue;
                if (entry.declaration().derived()
                        && (isSerializationContract(contractType, "Encode")
                                || isSerializationContract(contractType, "Decode"))
                        && isSerializationContract(entry.declaration().contractType(), "Codec")) continue;
                final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
                if (matchPattern(
                                entry.declaration().targetType(),
                                actual,
                                entry.declaration().typeParameters(),
                                substitutions)
                        && provides(context, entry.declaration(), substitutions, contractType)
                        && prerequisitesAvailable(
                                context, entry.declaration(), substitutions, where, resolving, canonical)) {
                    matchingWitnesses++;
                }
            }
            if (matchingWitnesses > 1) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                        where,
                        (canonical ? "Ambiguous canonical evidence for contract '" : "Ambiguous witness for contract '")
                                + contractType + "' and type '" + actualType + "'."));
            }
            return matchingWitnesses == 1
                    || hasCompositeCodecEvidence(context, contractType, actualType, where, resolving, canonical)
                    || isBuiltInDisplay(contractType, actual)
                    || isBuiltInEq(contractType, actual)
                    || isBuiltInHashable(contractType, actual);
        } finally {
            resolving.remove(evidenceKey);
        }
    }

    /// Searches witnesses of a two-parameter capability such as `Index<K, V>`, where `V` is not
    /// known before the witness is found.
    ///
    /// The search matches the witness target against the receiver, takes the fully applied contract
    /// type from the witness, and keeps the matches whose declared key type accepts the key
    /// expression's type. Exactly one match returns that applied contract; several are reported as
    /// ambiguous and none returns null (ZEP-0220).
    static TypeDescriptor indexingEvidence(
            final ResolutionContext context,
            final String contractName,
            final TypeDescriptor actualType,
            final TypeDescriptor keyType,
            final com.maruseron.zeron.scan.Token where) {
        final var actual = actualType instanceof ReferenceDescriptor reference ? reference.baseType() : actualType;
        if (actual instanceof TypeParameterDescriptor parameter) {
            for (final var bound : parameter.bounds()) {
                if (!nominalName(bound).equals(contractName)) continue;
                final var arguments = typeArguments(bound);
                if (arguments.size() != 2) continue;
                if (acceptsKey(context, arguments.getFirst(), keyType)) return bound;
            }
            return null;
        }
        // A class that names the capability in its `is` clause implements it nominally, so its
        // contract closure supplies the applied contract. This is how the bundled collections adopt
        // indexing without a generic witness, which a first-order contract cannot express.
        final var nominalContract =
                nominalIndexingContract(context, contractName, nominalName(actual), typeArguments(actual), keyType);
        if (nominalContract != null) return nominalContract;
        final var matches = new ArrayList<TypeDescriptor>();
        for (final var entry : context.typeClassWitnesses) {
            final var declaration = entry.declaration();
            if (!isActive(context, entry)) continue;
            if (!nominalName(declaration.contractType()).equals(contractName)) continue;
            if (shadowedBySelection(context, declaration, actual)) continue;
            final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
            if (!matchPattern(declaration.targetType(), actual, declaration.typeParameters(), substitutions)) {
                continue;
            }
            final var applied = TypeSubstitution.substitute(declaration.contractType(), substitutions);
            final var arguments = typeArguments(applied);
            if (arguments.size() != 2 || !acceptsKey(context, arguments.getFirst(), keyType)) continue;
            if (!prerequisitesAvailable(context, declaration, substitutions, where, new HashSet<>())) {
                continue;
            }
            matches.add(applied);
        }
        if (matches.size() > 1) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                    where,
                    "Ambiguous indexing capability for '" + actualType + "' with key '" + keyType + "': "
                            + matches.stream().map(TypeFormatter::format).toList() + "."));
        }
        return matches.size() == 1 ? matches.getFirst() : null;
    }

    /// Finds the applied contract when `typeName` implements it nominally and the applied key type
    /// accepts `keyType`. Returns `null` when the class does not name the contract or no class is
    /// declared under that name.
    private static TypeDescriptor nominalIndexingContract(
            final ResolutionContext context,
            final String contractName,
            final String typeName,
            final List<TypeDescriptor> typeArguments,
            final TypeDescriptor keyType) {
        final var declaration = context.classes.get(typeName);
        if (declaration == null) return null;
        final var classSubstitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        for (int index = 0; index < declaration.typeParameters().size() && index < typeArguments.size(); index++) {
            classSubstitutions.put(declaration.typeParameters().get(index), typeArguments.get(index));
        }
        for (final var applied : ContractComposition.forClass(context, declaration)) {
            if (!applied.use().name().lexeme().equals(contractName)) continue;
            final var arguments = applied.use().typeArguments().stream()
                    .map(argument -> TypeSubstitution.substitute(argument, classSubstitutions))
                    .toList();
            if (arguments.size() != 2) continue;
            if (!acceptsKey(context, arguments.getFirst(), keyType)) continue;
            return TypeDescriptor.genericOf(TypeDescriptor.ofName(contractName), arguments);
        }
        return null;
    }

    private static boolean acceptsKey(
            final ResolutionContext context, final TypeDescriptor declared, final TypeDescriptor keyType) {
        if (declared instanceof TypeParameterDescriptor) return true;
        return context.typeCompatibility.canAssign(declared, keyType)
                || context.typeCompatibility.canAssign(keyType, declared);
    }

    private static boolean isSerializationContract(final TypeDescriptor type, final String simpleName) {
        return nominalName(type).equals("zeron.serialization." + simpleName);
    }

    /// `Codec<T, E>` is a composite capability: it requires `Encode<T, {E}>` and
    /// `Decode<T, {E}>` but declares no operations of its own. A type whose two directional
    /// capabilities are available therefore satisfies a `Codec` bound even when it has no
    /// dedicated `Codec` witness. This is what makes the built-in primitive codecs work without
    /// duplicating each declaration as a third witness.
    private static boolean hasCompositeCodecEvidence(
            final ResolutionContext context,
            final TypeDescriptor contractType,
            final TypeDescriptor actualType,
            final com.maruseron.zeron.scan.Token where,
            final Set<String> resolving,
            final boolean canonical) {
        if (!isSerializationContract(contractType, "Codec")) return false;
        final var arguments = typeArguments(contractType);
        if (arguments.size() != 2) return false;
        final var encode = TypeDescriptor.genericOf(TypeDescriptor.ofName("zeron.serialization.Encode"), arguments);
        final var decode = TypeDescriptor.genericOf(TypeDescriptor.ofName("zeron.serialization.Decode"), arguments);
        return hasEvidence(context, encode, actualType, where, resolving, canonical)
                && hasEvidence(context, decode, actualType, where, resolving, canonical);
    }

    private static TypeDescriptor applyHigherKindedBound(
            final ResolutionContext context, final TypeDescriptor contractType, final TypeDescriptor actualType) {
        if (!(actualType instanceof TypeConstructorDescriptor constructor)) return actualType;
        final var use = contractUse(contractType);
        if (use == null || use.typeArguments().size() != 1) return actualType;
        final var declaration = context.contracts.get(use.name().lexeme());
        if (declaration == null || declaration.higherKinded()) return actualType;
        return constructor.apply(use.typeArguments().getFirst());
    }

    private static List<Expr.EvidenceArgument> hktDefaultPrerequisites(
            final ResolutionContext context,
            final FunctionDescriptor helperType,
            final int ownerParameterCount,
            final TypeDescriptor actualType,
            final com.maruseron.zeron.scan.Token where,
            final Set<String> resolvingDefaults,
            final boolean canonical) {
        final var result = new ArrayList<Expr.EvidenceArgument>();
        final var helperContext = helperType.receiverContext();
        for (final var parameter : helperType
                .typeParameters()
                .subList(
                        0,
                        Math.min(
                                ownerParameterCount, helperType.typeParameters().size()))) {
            if (!parameter.isHigherKinded()) continue;
            for (final var slot : requirements(context, parameter)) {
                final var requiredBound = TypeSubstitution.substitute(
                        parameter.bounds().get(slot.boundIndex()), Map.of(parameter, actualType));
                final var evidenceTarget = applyHigherKindedBound(context, requiredBound, actualType);
                final var use = contractUse(requiredBound);
                if (use == null) continue;
                final var methods = ContractComposition.methods(context, use);
                if (slot.constructorIndex() >= methods.size()) continue;
                final var methodSlot = methods.get(slot.constructorIndex());
                final var methodContext = methodSlot.method().typeDescriptor().receiverContext();
                if (DeclarationResolver.isReceiverContextFamily(
                                methodSlot.applied().declaration(),
                                methodSlot.method().name().lexeme())
                        && methodContext != helperContext) continue;
                final var appliedBound = TypeSubstitution.substitute(
                        appliedType(methodSlot.applied(), Map.of()), Map.of(parameter, actualType));
                result.add(selectMethodEvidence(
                        context,
                        parameter,
                        slot.boundIndex(),
                        slot.constructorIndex(),
                        appliedBound,
                        evidenceTarget,
                        methodSlot.method(),
                        where,
                        resolvingDefaults,
                        canonical));
            }
        }
        return List.copyOf(result);
    }

    private static boolean prerequisitesAvailable(
            final ResolutionContext context,
            final Stmt.Witness witness,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
            final com.maruseron.zeron.scan.Token where,
            final Set<String> resolving) {
        return prerequisitesAvailable(context, witness, substitutions, where, resolving, false);
    }

    private static boolean prerequisitesAvailable(
            final ResolutionContext context,
            final Stmt.Witness witness,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
            final com.maruseron.zeron.scan.Token where,
            final Set<String> resolving,
            final boolean canonical) {
        final var witnessTarget = TypeSubstitution.substitute(witness.targetType(), substitutions);
        for (final var requirement : witness.requirements()) {
            final var requiredContract = TypeSubstitution.substitute(requirement.contractType(), substitutions);
            final var requiredTarget = TypeSubstitution.substitute(requirement.targetType(), substitutions);
            if (!hasEvidence(context, requiredContract, requiredTarget, where, resolving, canonical)) return false;
        }
        if (canonical) {
            final var contract = context.contracts.get(nominalName(witness.contractType()));
            final var contractUse = contractUse(witness.contractType());
            if (contract != null && contractUse != null) {
                for (final var applied : ContractComposition.closure(context, contractUse)) {
                    if (applied.declaration() == contract) continue;
                    final var requiredContract = appliedType(applied, Map.of());
                    if (!hasEvidence(context, requiredContract, witnessTarget, where, resolving, true)) {
                        return false;
                    }
                }
            }
        }
        for (final var parameter : witness.typeParameters()) {
            final var actual = substitutions.get(parameter);
            if (actual == null) return false;
            for (final var bound : parameter.bounds()) {
                final var required = TypeSubstitution.substitute(bound, substitutions);
                if (!hasEvidence(context, required, actual, where, resolving, canonical)) return false;
            }
        }
        return true;
    }

    private static Expr.EvidenceArgument selectMethodEvidence(
            final ResolutionContext context,
            final TypeParameterDescriptor targetParameter,
            final int targetBoundIndex,
            final int targetMethodIndex,
            final TypeDescriptor requiredBound,
            final TypeDescriptor actualType,
            final Stmt.ContractMethod requirement,
            final com.maruseron.zeron.scan.Token where) {
        return selectMethodEvidence(
                context,
                targetParameter,
                targetBoundIndex,
                targetMethodIndex,
                requiredBound,
                actualType,
                requirement,
                where,
                new HashSet<>(),
                false);
    }

    private static Expr.EvidenceArgument selectMethodEvidence(
            final ResolutionContext context,
            final TypeParameterDescriptor targetParameter,
            final int targetBoundIndex,
            final int targetMethodIndex,
            final TypeDescriptor requiredBound,
            final TypeDescriptor actualType,
            final Stmt.ContractMethod requirement,
            final com.maruseron.zeron.scan.Token where,
            final Set<String> resolvingDefaults) {
        return selectMethodEvidence(
                context,
                targetParameter,
                targetBoundIndex,
                targetMethodIndex,
                requiredBound,
                actualType,
                requirement,
                where,
                resolvingDefaults,
                false);
    }

    private static Expr.EvidenceArgument selectMethodEvidence(
            final ResolutionContext context,
            final TypeParameterDescriptor targetParameter,
            final int targetBoundIndex,
            final int targetMethodIndex,
            final TypeDescriptor requiredBound,
            final TypeDescriptor actualType,
            final Stmt.ContractMethod requirement,
            final com.maruseron.zeron.scan.Token where,
            final Set<String> resolvingDefaults,
            final boolean canonical) {
        if (canonical && !hasEvidence(context, requiredBound, actualType, where, true)) {
            reportMissingCanonicalEvidence(context, requiredBound, actualType, where);
            throw new IllegalStateException("Unreachable");
        }
        final var requiredContract = context.contracts.get(nominalName(requiredBound));
        if (requiredContract != null && requiredContract.higherKinded()) {
            if (actualType instanceof TypeParameterDescriptor actualParameter && actualParameter.isHigherKinded()) {
                for (int boundIndex = 0; boundIndex < actualParameter.bounds().size(); boundIndex++) {
                    if (canonical && !actualParameter.isCanonicalBound(boundIndex)) continue;
                    final var bound = actualParameter.bounds().get(boundIndex);
                    if (!entails(context, bound, requiredBound)) continue;
                    final var use = contractUse(bound);
                    if (use == null) continue;
                    final var slots = ContractComposition.methods(context, use);
                    final var requirementContext = requirement.typeDescriptor().receiverContext();
                    final var boundedContract = context.contracts.get(nominalName(requiredBound));
                    for (final var slot : slots) {
                        if (!slot.method()
                                        .name()
                                        .lexeme()
                                        .equals(requirement.name().lexeme())
                                || !slot.applied().declaration().higherKinded()) continue;
                        final var descriptor = (FunctionDescriptor) TypeSubstitution.substitute(
                                slot.method().typeDescriptor(), slot.applied().substitutions());
                        if (boundedContract != null
                                && DeclarationResolver.isReceiverContextFamily(
                                        boundedContract, requirement.name().lexeme())
                                && descriptor.receiverContext() != requirementContext) continue;
                        return new Expr.EvidenceArgument(
                                actualParameter,
                                boundIndex,
                                slot.index(),
                                null,
                                null,
                                descriptor,
                                Expr.methodEvidenceToken(actualParameter, boundIndex, slot.index()),
                                true);
                    }
                }
            }
            final var selected = selectMethod(
                    context,
                    actualType,
                    requiredBound,
                    requirement.name().lexeme(),
                    where,
                    false,
                    canonical,
                    requirement.typeDescriptor().receiverContext());
            if (selected == null) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                        where,
                        "No HKT witness provides '" + requirement.name().lexeme() + "' for '"
                                + TypeFormatter.format(actualType) + "'."));
            }
            final var helperName = selected.helperName();
            final var defaultKey =
                    selected.helperQualifiedName() + "#" + helperName + "@" + TypeFormatter.format(actualType);
            final List<Expr.EvidenceArgument> prerequisites;
            if (!selected.hktDefault()) {
                prerequisites = List.of();
            } else if (resolvingDefaults.add(defaultKey)) {
                try {
                    prerequisites = hktDefaultPrerequisites(
                            context,
                            selected.helperType(),
                            selected.hktOwnerParameterCount(),
                            actualType,
                            where,
                            resolvingDefaults,
                            canonical);
                } finally {
                    resolvingDefaults.remove(defaultKey);
                }
            } else {
                prerequisites = List.of();
            }
            return new Expr.EvidenceArgument(
                    targetParameter,
                    targetBoundIndex,
                    targetMethodIndex,
                    selected.helperQualifiedName(),
                    helperName,
                    selected.hktDefault() ? selected.helperType() : requirement.typeDescriptor(),
                    null,
                    true,
                    Expr.EvidenceHandleKind.STATIC,
                    prerequisites);
        }
        if (actualType instanceof TypeParameterDescriptor actualParameter) {
            for (int boundIndex = 0; boundIndex < actualParameter.bounds().size(); boundIndex++) {
                if (canonical && !actualParameter.isCanonicalBound(boundIndex)) continue;
                final var boundUse = contractUse(actualParameter.bounds().get(boundIndex));
                if (boundUse == null) continue;
                final var boundContract = context.contracts.get(
                        nominalName(actualParameter.bounds().get(boundIndex)));
                final var family = boundContract != null
                        && DeclarationResolver.isReceiverContextFamily(
                                boundContract, requirement.name().lexeme());
                for (final var slot : ContractComposition.methods(context, boundUse)) {
                    if (slot.method().name().lexeme().equals(requirement.name().lexeme())
                            && (!family
                                    || slot.method().typeDescriptor().receiverContext()
                                            == requirement.typeDescriptor().receiverContext())
                            && sameAppliedType(appliedType(slot.applied(), Map.of()), requiredBound)) {
                        return new Expr.EvidenceArgument(
                                actualParameter,
                                boundIndex,
                                slot.index(),
                                null,
                                null,
                                signatureForMethod(slot, actualParameter),
                                Expr.methodEvidenceToken(actualParameter, boundIndex, slot.index()),
                                true);
                    }
                }
            }
        }
        if (isEqContract(requiredBound)
                && actualType instanceof NullableDescriptor nullable
                && !isBuiltInEq(requiredBound, actualType)) {
            final var baseEvidence = selectMethodEvidence(
                    context,
                    targetParameter,
                    targetBoundIndex,
                    targetMethodIndex,
                    eqType(context, nullable.baseType()),
                    nullable.baseType(),
                    eqMethod(context),
                    where,
                    new HashSet<>(),
                    canonical);
            final var signature = IntrinsicDescriptors.nullableEqSignature();
            return new Expr.EvidenceArgument(
                    targetParameter,
                    targetBoundIndex,
                    targetMethodIndex,
                    IntrinsicDescriptors.EQ_SUPPORT_OWNER,
                    IntrinsicDescriptors.EQ_NULLABLE_WITH_HANDLE,
                    signature,
                    null,
                    true,
                    Expr.EvidenceHandleKind.STATIC,
                    List.of(baseEvidence));
        }
        if (isHashableContract(requiredBound)
                && actualType instanceof NullableDescriptor nullable
                && !isBuiltInHashable(requiredBound, actualType)) {
            final var baseEvidence = selectMethodEvidence(
                    context,
                    targetParameter,
                    targetBoundIndex,
                    targetMethodIndex,
                    hashableType(context, nullable.baseType()),
                    nullable.baseType(),
                    hashMethod(context),
                    where,
                    new HashSet<>(),
                    canonical);
            return new Expr.EvidenceArgument(
                    targetParameter,
                    targetBoundIndex,
                    targetMethodIndex,
                    com.maruseron.zeron.domain.IntrinsicDescriptors.HASH_SUPPORT_OWNER,
                    com.maruseron.zeron.domain.IntrinsicDescriptors.HASH_NULLABLE_WITH_HANDLE,
                    com.maruseron.zeron.domain.IntrinsicDescriptors.nullableHashSignature(),
                    null,
                    true,
                    Expr.EvidenceHandleKind.STATIC,
                    List.of(baseEvidence));
        }
        if (actualType instanceof TypeParameterDescriptor actualParameter) {
            for (int boundIndex = 0; boundIndex < actualParameter.bounds().size(); boundIndex++) {
                if (canonical && !actualParameter.isCanonicalBound(boundIndex)) continue;
                if (actualParameter.bounds().get(boundIndex).equals(requiredBound)) {
                    final var methodParameters = new ArrayList<TypeDescriptor>();
                    if (!requirement.isStatic()) methodParameters.add(actualParameter);
                    methodParameters.addAll(requirement.typeDescriptor().parameters());
                    final var methodSignature = TypeDescriptor.functionWithEffectsOf(
                            requirement.name().lexeme(),
                            requirement.typeDescriptor().returnType(),
                            methodParameters,
                            requirement.typeDescriptor().typeParameters(),
                            requirement.typeDescriptor().raisedEffects());
                    return new Expr.EvidenceArgument(
                            targetParameter,
                            targetBoundIndex,
                            targetMethodIndex,
                            null,
                            null,
                            methodSignature,
                            Expr.methodEvidenceToken(actualParameter, boundIndex, targetMethodIndex),
                            true);
                }
            }
        }

        final var concrete = actualType instanceof ReferenceDescriptor reference ? reference.baseType() : actualType;
        final var methodParameters = new ArrayList<TypeDescriptor>();
        if (!requirement.isStatic()) methodParameters.add(concrete);
        final var substitutions = contractSubstitutions(context, requiredBound);
        final var requiredType =
                (FunctionDescriptor) TypeSubstitution.substitute(requirement.typeDescriptor(), substitutions);
        methodParameters.addAll(requiredType.parameters());
        final var methodType = TypeDescriptor.functionWithEffectsOf(
                requirement.name().lexeme(),
                requiredType.returnType(),
                methodParameters,
                requiredType.typeParameters(),
                requiredType.raisedEffects());

        final var classDeclaration = context.classes.get(nominalName(concrete));
        if (classDeclaration != null
                && !requirement.isStatic()
                && !classSupportsVariant(context, classDeclaration, requiredBound, requirement)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                    where,
                    "Class '" + classDeclaration.name().lexeme() + "' does not support contract '"
                            + nominalName(requiredBound) + "' operation '"
                            + requirement.name().lexeme() + "' in the '"
                            + requirement.typeDescriptor().receiverContext().displayName()
                            + "' receiver context required here."));
        }
        if (classDeclaration != null
                && (requirement.isStatic()
                        || !DeclarationResolver.hasInstanceImplementation(
                                context, classDeclaration, requiredType, requirement))) {
            final var candidate = classDeclaration.staticFunctions().stream()
                    .filter(function ->
                            function.name().lexeme().equals(requirement.name().lexeme()))
                    .filter(function -> function.isPublic()
                            && function.variadic() == requirement.variadic()
                            && DeclarationResolver.compatibleMethodSignatures(
                                    context,
                                    requiredType,
                                    requirement.variadic(),
                                    function.typeDescriptor(),
                                    function.variadic()))
                    .findFirst()
                    .orElse(null);
            if (candidate != null) {
                return new Expr.EvidenceArgument(
                        targetParameter,
                        targetBoundIndex,
                        targetMethodIndex,
                        classDeclaration.name().lexeme(),
                        candidate.name().lexeme(),
                        candidate.typeDescriptor(),
                        null,
                        true,
                        Expr.EvidenceHandleKind.STATIC);
            }
            final var classSubstitutions = classSubstitutionsForReceiver(classDeclaration, concrete);
            final var constructor = DeclarationResolver.constructorImplementation(
                    context,
                    classDeclaration,
                    requirement.name().lexeme(),
                    requiredType,
                    requirement.variadic(),
                    classSubstitutions == null ? Map.of() : classSubstitutions);
            if (constructor != null) {
                final var descriptor = (FunctionDescriptor) TypeSubstitution.substitute(
                        constructor.typeDescriptor(), classSubstitutions == null ? Map.of() : classSubstitutions);
                return new Expr.EvidenceArgument(
                        targetParameter,
                        targetBoundIndex,
                        targetMethodIndex,
                        classDeclaration.name().lexeme(),
                        constructor.name().lexeme(),
                        descriptor,
                        null,
                        true,
                        Expr.EvidenceHandleKind.STATIC);
            }
        }

        if (TypeCompatibility.isArrayIterableProjection(requiredBound, concrete)) {
            return new Expr.EvidenceArgument(
                    targetParameter,
                    targetBoundIndex,
                    targetMethodIndex,
                    "zeron.runtime.ArrayIterable",
                    "$bound$" + requirement.name().lexeme(),
                    methodType,
                    null,
                    true,
                    Expr.EvidenceHandleKind.STATIC);
        }
        if (context.typeCompatibility.isContractProjection(requiredBound, concrete)) {
            final var contractDeclaration = context.contracts.get(nominalName(requiredBound));
            final var interfaceMethodName = contractDeclaration == null
                    ? requirement.name().lexeme()
                    : ReceiverVariants.jvmName(
                            context,
                            contractDeclaration,
                            requirement.name().lexeme(),
                            requirement.typeDescriptor().receiverContext());
            return new Expr.EvidenceArgument(
                    targetParameter,
                    targetBoundIndex,
                    targetMethodIndex,
                    nominalName(requiredBound),
                    interfaceMethodName,
                    methodType,
                    null,
                    true,
                    Expr.EvidenceHandleKind.INTERFACE);
        }

        final var explicit = findMethodWitness(
                context,
                requiredBound,
                concrete,
                requirement.name().lexeme(),
                requirement.typeDescriptor().receiverContext(),
                where,
                canonical);
        if (explicit != null) {
            final var helperType = (FunctionDescriptor) TypeSubstitution.substitute(
                    explicit.method().implementation().typeDescriptor(), explicit.substitutions());
            final var witnessTypeParameters =
                    explicit.method().implementation().typeDescriptor().typeParameters().stream()
                            .filter(explicit.substitutions()::containsKey)
                            .toList();
            final var prerequisiteEvidence =
                    selectArguments(context, witnessTypeParameters, explicit.substitutions(), where);
            return new Expr.EvidenceArgument(
                    targetParameter,
                    targetBoundIndex,
                    targetMethodIndex,
                    explicit.helperQualifiedName(),
                    explicit.method().implementation().name().lexeme(),
                    helperType,
                    null,
                    true,
                    Expr.EvidenceHandleKind.STATIC,
                    prerequisiteEvidence);
        }

        final var derived = derivedMethodHandle(
                context,
                requiredBound,
                concrete,
                requirement,
                targetParameter,
                targetBoundIndex,
                targetMethodIndex,
                where,
                canonical);
        if (derived != null) return derived;

        final var builtin = builtinDisplayHandle(
                requiredBound, concrete, requirement, targetParameter, targetBoundIndex, targetMethodIndex);
        if (builtin != null) return builtin;
        final var builtinEquality = builtinEqualityHandle(
                requiredBound, concrete, requirement, targetParameter, targetBoundIndex, targetMethodIndex);
        if (builtinEquality != null) return builtinEquality;
        final var builtinHashing = builtinHashingHandle(
                requiredBound, concrete, requirement, targetParameter, targetBoundIndex, targetMethodIndex);
        if (builtinHashing != null) return builtinHashing;
        final var sumEquality = structuralSumEqualityHandle(
                context,
                requiredBound,
                concrete,
                requirement,
                targetParameter,
                targetBoundIndex,
                targetMethodIndex,
                where,
                canonical);
        if (sumEquality != null) return sumEquality;
        final var productEquality = structuralProductEqualityHandle(
                context,
                requiredBound,
                concrete,
                requirement,
                targetParameter,
                targetBoundIndex,
                targetMethodIndex,
                where,
                canonical);
        if (productEquality != null) return productEquality;
        final var missingContract = context.contracts.get(nominalName(requiredBound));
        if (missingContract != null
                && DeclarationResolver.isReceiverContextFamily(
                        missingContract, requirement.name().lexeme())) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                    where,
                    "Contract '" + missingContract.name().lexeme() + "' requires operation '"
                            + requirement.name().lexeme() + "' in the '"
                            + requirement.typeDescriptor().receiverContext().displayName()
                            + "' receiver context, but the implementation does not support that "
                            + "variant."));
        }
        context.diagnostics.abort(new ResolutionError(
                DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                where,
                "No method witness satisfies bound '" + TypeFormatter.format(requiredBound) + "'."));
        throw new IllegalStateException("Unreachable");
    }

    private static boolean classSupportsVariant(
            final ResolutionContext context,
            final Stmt.ClassDecl declaration,
            final TypeDescriptor requiredBound,
            final Stmt.ContractMethod requirement) {
        final var contract = context.contracts.get(nominalName(requiredBound));
        if (contract == null
                || requirement.isStatic()
                || !DeclarationResolver.isReceiverContextFamily(
                        contract, requirement.name().lexeme())) return true;
        final var supported = DeclarationResolver.supportedVariants(context, declaration);
        if (supported.getOrDefault(requirement, false)) return true;
        for (final var applied : ContractComposition.forClass(context, declaration)) {
            if (applied.declaration() != contract) continue;
            for (final var method : applied.declaration().methods()) {
                if (method.name().lexeme().equals(requirement.name().lexeme())
                        && method.typeDescriptor().receiverContext()
                                == requirement.typeDescriptor().receiverContext()) {
                    return supported.getOrDefault(method, false);
                }
            }
        }
        return false;
    }

    private static TypeDescriptor replaceNewtype(
            final TypeDescriptor type, final TypeDescriptor from, final TypeDescriptor to) {
        if (type.equals(from)) return to;
        return switch (type) {
            case NullableDescriptor nullable ->
                replaceNewtype(nullable.baseType(), from, to).toNullable();
            case ReferenceDescriptor reference ->
                new ReferenceDescriptor(replaceNewtype(reference.baseType(), from, to));
            case ArrayDescriptor array -> TypeDescriptor.arrayOf(replaceNewtype(array.elementType(), from, to));
            case GenericDescriptor generic ->
                TypeDescriptor.genericOf(
                        generic.baseType(),
                        generic.typeParameters().stream()
                                .map(argument -> replaceNewtype(argument, from, to))
                                .toList());
            case FunctionDescriptor function ->
                TypeDescriptor.functionWithEffectsOf(
                        function.name(),
                        replaceNewtype(function.returnType(), from, to),
                        function.parameters().stream()
                                .map(parameter -> replaceNewtype(parameter, from, to))
                                .toList(),
                        function.typeParameters(),
                        function.raisedEffects());
            default -> type;
        };
    }

    private static Expr.EvidenceArgument derivedMethodHandle(
            final ResolutionContext context,
            final TypeDescriptor requiredBound,
            final TypeDescriptor concrete,
            final Stmt.ContractMethod requirement,
            final TypeParameterDescriptor targetParameter,
            final int targetBoundIndex,
            final int targetMethodIndex,
            final com.maruseron.zeron.scan.Token where,
            final boolean canonical) {
        final var representation = NewtypeRepresentations.resolve(concrete);
        if (!representation.equals(concrete)) {
            final var mappedBound = replaceNewtype(requiredBound, concrete, representation);
            final var mappedType =
                    (FunctionDescriptor) replaceNewtype(requirement.typeDescriptor(), concrete, representation);
            final var mappedRequirement = new Stmt.ContractMethod(
                    requirement.name(),
                    requirement.parameters(),
                    mappedType,
                    requirement.isMutating(),
                    requirement.isDefault(),
                    requirement.body(),
                    requirement.defaultValues(),
                    requirement.minimumArity(),
                    requirement.variadic(),
                    requirement.isStatic());
            return selectMethodEvidence(
                    context,
                    targetParameter,
                    targetBoundIndex,
                    targetMethodIndex,
                    mappedBound,
                    representation,
                    mappedRequirement,
                    where,
                    new HashSet<>(),
                    canonical);
        }
        final var selected = new ArrayList<Map.Entry<Stmt.Witness, Map<TypeParameterDescriptor, TypeDescriptor>>>();
        for (final var entry : context.typeClassWitnesses) {
            final var witness = entry.declaration();
            if (!witness.derived()) continue;
            if (canonical && (!isCanonical(context, entry) || !isCanonicalEvidenceActive(context, entry, witness)))
                continue;
            if (isEqContract(requiredBound) && isHashableContract(witness.contractType())) continue;
            if ((isSerializationContract(requiredBound, "Encode") || isSerializationContract(requiredBound, "Decode"))
                    && isSerializationContract(witness.contractType(), "Codec")) continue;
            final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
            if (matchPattern(witness.targetType(), concrete, witness.typeParameters(), substitutions)
                    && provides(context, witness, substitutions, requiredBound)
                    && prerequisitesAvailable(context, witness, substitutions, where, new HashSet<>(), canonical)) {
                selected.add(Map.entry(witness, substitutions));
            }
        }
        if (selected.size() > 1) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                    where,
                    "Ambiguous derived contract witness for '" + TypeFormatter.format(requiredBound) + "'."));
        }
        if (selected.isEmpty()) return null;
        final var witness = selected.getFirst().getKey();
        final var substitutions = selected.getFirst().getValue();
        final var arguments = new ArrayList<Expr.EvidenceArgument>();
        for (final var prerequisite : witness.requirements()) {
            final var prerequisiteContract = TypeSubstitution.substitute(prerequisite.contractType(), substitutions);
            final var prerequisiteTarget = TypeSubstitution.substitute(prerequisite.targetType(), substitutions);
            final var childContract = context.contracts.get(nominalName(prerequisiteContract));
            if (childContract == null || childContract.methods().isEmpty()) return null;
            arguments.add(selectMethodEvidence(
                    context,
                    targetParameter,
                    targetBoundIndex,
                    targetMethodIndex,
                    prerequisiteContract,
                    prerequisiteTarget,
                    childContract.methods().getFirst(),
                    where,
                    new HashSet<>(),
                    canonical));
        }
        final var owner = nominalName(witness.targetType());
        final var helperName = switch (nominalName(requiredBound)) {
            case "zeron.serialization.Encode" -> com.maruseron.zeron.domain.IntrinsicDescriptors.DERIVED_ENCODE;
            case "zeron.serialization.Decode" -> com.maruseron.zeron.domain.IntrinsicDescriptors.DERIVED_DECODE;
            case "zeron.serialization.Shape" ->
                requirement.name().lexeme().equals("nullable")
                        ? com.maruseron.zeron.domain.IntrinsicDescriptors.DERIVED_NULLABLE_SHAPE
                        : com.maruseron.zeron.domain.IntrinsicDescriptors.DERIVED_SHAPE;
            default ->
                isEqContract(requiredBound)
                        ? com.maruseron.zeron.domain.IntrinsicDescriptors.DERIVED_EQ
                        : com.maruseron.zeron.domain.IntrinsicDescriptors.DERIVED_HASH;
        };
        final FunctionDescriptor helperType;
        if (helperName.equals(com.maruseron.zeron.domain.IntrinsicDescriptors.DERIVED_ENCODE)
                || helperName.equals(com.maruseron.zeron.domain.IntrinsicDescriptors.DERIVED_DECODE)
                || helperName.equals(com.maruseron.zeron.domain.IntrinsicDescriptors.DERIVED_SHAPE)
                || helperName.equals(com.maruseron.zeron.domain.IntrinsicDescriptors.DERIVED_NULLABLE_SHAPE)) {
            final var serializationContract = context.contracts.get(nominalName(requiredBound));
            final var requirementSubstitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
            if (serializationContract != null) {
                final var boundArguments = typeArguments(requiredBound);
                for (int index = 0;
                        index < serializationContract.typeParameters().size() && index < boundArguments.size();
                        index++) {
                    requirementSubstitutions.put(
                            serializationContract.typeParameters().get(index), boundArguments.get(index));
                }
            }
            final var descriptor = (FunctionDescriptor)
                    TypeSubstitution.substitute(requirement.typeDescriptor(), requirementSubstitutions);
            helperType = TypeDescriptor.functionWithEffectsOf(
                    helperName,
                    descriptor.returnType(),
                    descriptor.parameters(),
                    descriptor.typeParameters(),
                    descriptor.raisedEffects());
        } else if (isEqContract(requiredBound)) {
            helperType = TypeDescriptor.functionOf("eq", TypeDescriptor.ofBoolean(), concrete, concrete);
        } else {
            helperType = com.maruseron.zeron.domain.IntrinsicDescriptors.hashSignature(concrete);
        }
        return new Expr.EvidenceArgument(
                targetParameter,
                targetBoundIndex,
                targetMethodIndex,
                owner,
                helperName,
                helperType,
                null,
                true,
                context.sums.containsKey(owner)
                        ? Expr.EvidenceHandleKind.INTERFACE_STATIC
                        : Expr.EvidenceHandleKind.STATIC,
                arguments);
    }

    private static WitnessMethodSelection findMethodWitness(
            final ResolutionContext context,
            final TypeDescriptor contractType,
            final TypeDescriptor concrete,
            final String methodName,
            final com.maruseron.zeron.scan.Token where) {
        return selectMethod(context, concrete, contractType, methodName, where, false, false);
    }

    private static WitnessMethodSelection findMethodWitness(
            final ResolutionContext context,
            final TypeDescriptor contractType,
            final TypeDescriptor concrete,
            final String methodName,
            final ReceiverContext receiverContext,
            final com.maruseron.zeron.scan.Token where,
            final boolean canonical) {
        return selectMethod(context, concrete, contractType, methodName, where, false, canonical, receiverContext);
    }

    private static WitnessMethodSelection findMethodWitness(
            final ResolutionContext context,
            final TypeDescriptor contractType,
            final TypeDescriptor concrete,
            final String methodName,
            final com.maruseron.zeron.scan.Token where,
            final boolean canonical) {
        return selectMethod(context, concrete, contractType, methodName, where, false, canonical);
    }

    private static FunctionDescriptor signatureForMethod(
            final ContractComposition.MethodSlot slot, final TypeParameterDescriptor target) {
        final var descriptor = (FunctionDescriptor) TypeSubstitution.substitute(
                slot.method().typeDescriptor(), slot.applied().substitutions());
        final var parameters = new ArrayList<TypeDescriptor>();
        parameters.add(target);
        parameters.addAll(descriptor.parameters());
        return TypeDescriptor.functionWithEffectsOf(
                descriptor.name(),
                descriptor.returnType(),
                parameters,
                descriptor.typeParameters(),
                descriptor.raisedEffects());
    }

    private static boolean entails(
            final ResolutionContext context, final TypeDescriptor bound, final TypeDescriptor required) {
        final var use = contractUse(bound);
        if (use == null) return false;
        return ContractComposition.closure(context, use).stream()
                .anyMatch(applied -> sameAppliedType(appliedType(applied, Map.of()), required));
    }

    /// A witness provides exactly the contract it is declared for. Ancestor contracts are
    /// prerequisites that must be supplied by their own provider; they are not provided by this
    /// declaration.
    private static boolean provides(
            final ResolutionContext context,
            final Stmt.Witness witness,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
            final TypeDescriptor requiredContract) {
        final var witnessContract = TypeSubstitution.substitute(witness.contractType(), substitutions);
        return sameAppliedType(witnessContract, requiredContract);
    }

    private static boolean declaresMethodDirectly(
            final ResolutionContext context, final TypeDescriptor contractType, final String methodName) {
        final var contract = context.contracts.get(nominalName(contractType));
        return contract != null
                && contract.methods().stream()
                        .anyMatch(method -> method.name().lexeme().equals(methodName));
    }

    private static Stmt.ContractUse contractUse(final TypeDescriptor type) {
        final var base = type instanceof ReferenceDescriptor reference ? reference.baseType() : type;
        final var name = nominalName(base);
        if (name == null) return null;
        final var arguments =
                base instanceof GenericDescriptor generic ? generic.typeParameters() : List.<TypeDescriptor>of();
        return new Stmt.ContractUse(
                new com.maruseron.zeron.scan.Token(
                        com.maruseron.zeron.scan.TokenType.IDENTIFIER,
                        name,
                        null,
                        com.maruseron.zeron.diagnostic.SourceSpan.line(null, 1)),
                arguments);
    }

    private static TypeDescriptor appliedType(
            final ContractComposition.Applied applied,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions) {
        final var arguments = applied.use().typeArguments().stream()
                .map(argument -> TypeSubstitution.substitute(argument, substitutions))
                .toList();
        return arguments.isEmpty()
                ? TypeDescriptor.ofName(applied.use().name().lexeme())
                : TypeDescriptor.genericOf(
                        TypeDescriptor.ofName(applied.use().name().lexeme()), arguments);
    }

    private static Expr.EvidenceArgument builtinDisplayHandle(
            final TypeDescriptor requiredBound,
            final TypeDescriptor concrete,
            final Stmt.ContractMethod requirement,
            final TypeParameterDescriptor parameter,
            final int boundIndex,
            final int methodIndex) {
        if (!isBuiltInDisplay(requiredBound, concrete)
                || !requirement.name().lexeme().equals("toString")
                || !(requirement.typeDescriptor().returnType() instanceof StringDescriptor)) return null;
        final String owner;
        final String method;
        final Expr.EvidenceHandleKind kind;
        final FunctionDescriptor signature;
        if (concrete instanceof CharDescriptor) {
            owner = "zeron.runtime.StringUnicode";
            method = "charToString";
            kind = Expr.EvidenceHandleKind.STATIC;
            signature = TypeDescriptor.functionOf(method, TypeDescriptor.ofString(), concrete);
        } else if (concrete instanceof IntDescriptor
                || concrete instanceof LongDescriptor
                || concrete instanceof FloatDescriptor
                || concrete instanceof BooleanDescriptor) {
            owner = "java.lang.String";
            method = "valueOf";
            kind = Expr.EvidenceHandleKind.STATIC;
            signature = TypeDescriptor.functionOf(method, TypeDescriptor.ofString(), concrete);
        } else if (concrete instanceof StringDescriptor) {
            owner = "java.lang.String";
            method = "toString";
            kind = Expr.EvidenceHandleKind.VIRTUAL;
            signature = TypeDescriptor.functionOf(method, TypeDescriptor.ofString(), concrete);
        } else if (concrete instanceof UnitDescriptor) {
            owner = "zeron.lang.Unit";
            method = "toString";
            kind = Expr.EvidenceHandleKind.VIRTUAL;
            signature = TypeDescriptor.functionOf(method, TypeDescriptor.ofString(), concrete);
        } else {
            return null;
        }
        return new Expr.EvidenceArgument(
                parameter, boundIndex, methodIndex, owner, method, signature, null, true, kind);
    }

    private static boolean isBuiltInDisplay(final TypeDescriptor contractType, final TypeDescriptor concreteType) {
        final var concrete =
                concreteType instanceof ReferenceDescriptor reference ? reference.baseType() : concreteType;
        final var arguments = typeArguments(contractType);
        return nominalName(contractType).equals("zeron.lang.Display")
                && arguments.isEmpty()
                && (concrete instanceof IntDescriptor
                        || concrete instanceof CharDescriptor
                        || concrete instanceof LongDescriptor
                        || concrete instanceof FloatDescriptor
                        || concrete instanceof BooleanDescriptor
                        || concrete instanceof StringDescriptor
                        || concrete instanceof UnitDescriptor);
    }

    private static Expr.EvidenceArgument builtinEqualityHandle(
            final TypeDescriptor requiredBound,
            final TypeDescriptor concrete,
            final Stmt.ContractMethod requirement,
            final TypeParameterDescriptor parameter,
            final int boundIndex,
            final int methodIndex) {
        if (!isBuiltInEq(requiredBound, concrete)
                || !requirement.name().lexeme().equals("eq")
                || !(requirement.typeDescriptor().returnType() instanceof BooleanDescriptor)
                || requirement.typeDescriptor().parameters().size() != 1) return null;
        final var signature = IntrinsicDescriptors.eqSignature(concrete);
        return new Expr.EvidenceArgument(
                parameter,
                boundIndex,
                methodIndex,
                IntrinsicDescriptors.EQ_SUPPORT_OWNER,
                builtinEqualityMethod(concrete),
                signature,
                null,
                true,
                Expr.EvidenceHandleKind.STATIC);
    }

    private static String builtinEqualityMethod(final TypeDescriptor concrete) {
        if (concrete instanceof NullableDescriptor nullable) {
            final var base = nullable.baseType();
            if (base instanceof IntDescriptor
                    || base instanceof CharDescriptor
                    || base instanceof LongDescriptor
                    || base instanceof FloatDescriptor
                    || base instanceof BooleanDescriptor
                    || base instanceof StringDescriptor
                    || base instanceof UnitDescriptor) return IntrinsicDescriptors.EQ_NULLABLE;
        }
        if (concrete instanceof IntDescriptor || concrete instanceof CharDescriptor) return IntrinsicDescriptors.EQ_INT;
        if (concrete instanceof LongDescriptor) return IntrinsicDescriptors.EQ_LONG;
        if (concrete instanceof FloatDescriptor) return IntrinsicDescriptors.EQ_FLOAT;
        if (concrete instanceof BooleanDescriptor) return IntrinsicDescriptors.EQ_BOOLEAN;
        if (concrete instanceof StringDescriptor) return IntrinsicDescriptors.EQ_STRING;
        if (concrete instanceof UnitDescriptor) return IntrinsicDescriptors.EQ_UNIT;
        throw new IllegalArgumentException("Unsupported built-in Eq type: " + concrete);
    }

    private static boolean isBuiltInEq(final TypeDescriptor contractType, final TypeDescriptor concreteType) {
        final var concrete =
                concreteType instanceof ReferenceDescriptor reference ? reference.baseType() : concreteType;
        final var arguments = typeArguments(contractType);
        final var target = arguments.isEmpty()
                ? null
                : arguments.getFirst() instanceof ReferenceDescriptor reference
                        ? reference.baseType()
                        : arguments.getFirst();
        final var isBuiltInType = concrete instanceof NullableDescriptor nullable
                ? nullable.baseType() instanceof IntDescriptor
                        || nullable.baseType() instanceof CharDescriptor
                        || nullable.baseType() instanceof LongDescriptor
                        || nullable.baseType() instanceof FloatDescriptor
                        || nullable.baseType() instanceof BooleanDescriptor
                        || nullable.baseType() instanceof StringDescriptor
                        || nullable.baseType() instanceof UnitDescriptor
                : concrete instanceof IntDescriptor
                        || concrete instanceof CharDescriptor
                        || concrete instanceof LongDescriptor
                        || concrete instanceof FloatDescriptor
                        || concrete instanceof BooleanDescriptor
                        || concrete instanceof StringDescriptor
                        || concrete instanceof UnitDescriptor;
        return nominalName(contractType).equals("zeron.lang.Eq")
                && arguments.size() == 1
                && target.equals(concrete)
                && isBuiltInType;
    }

    private static Expr.EvidenceArgument builtinHashingHandle(
            final TypeDescriptor requiredBound,
            final TypeDescriptor concrete,
            final Stmt.ContractMethod requirement,
            final TypeParameterDescriptor parameter,
            final int boundIndex,
            final int methodIndex) {
        if (!isBuiltInHashable(requiredBound, concrete)
                || !requirement.name().lexeme().equals(com.maruseron.zeron.domain.IntrinsicDescriptors.HASH)
                || !(requirement.typeDescriptor().returnType() instanceof LongDescriptor)
                || !requirement.typeDescriptor().parameters().isEmpty()) return null;
        final var method = concrete instanceof IntDescriptor || concrete instanceof CharDescriptor
                ? com.maruseron.zeron.domain.IntrinsicDescriptors.HASH_INT
                : concrete instanceof LongDescriptor
                        ? com.maruseron.zeron.domain.IntrinsicDescriptors.HASH_LONG
                        : concrete instanceof FloatDescriptor
                                ? com.maruseron.zeron.domain.IntrinsicDescriptors.HASH_FLOAT
                                : concrete instanceof BooleanDescriptor
                                        ? com.maruseron.zeron.domain.IntrinsicDescriptors.HASH_BOOLEAN
                                        : concrete instanceof StringDescriptor
                                                ? com.maruseron.zeron.domain.IntrinsicDescriptors.HASH_STRING
                                                : com.maruseron.zeron.domain.IntrinsicDescriptors.HASH_UNIT;
        final var signature = com.maruseron.zeron.domain.IntrinsicDescriptors.hashSignature(concrete);
        return new Expr.EvidenceArgument(
                parameter,
                boundIndex,
                methodIndex,
                com.maruseron.zeron.domain.IntrinsicDescriptors.HASH_SUPPORT_OWNER,
                method,
                signature,
                null,
                true,
                Expr.EvidenceHandleKind.STATIC);
    }

    private static boolean isBuiltInHashable(final TypeDescriptor contractType, final TypeDescriptor concreteType) {
        final var concrete =
                concreteType instanceof ReferenceDescriptor reference ? reference.baseType() : concreteType;
        final var arguments = typeArguments(contractType);
        final var target = arguments.isEmpty()
                ? null
                : arguments.getFirst() instanceof ReferenceDescriptor reference
                        ? reference.baseType()
                        : arguments.getFirst();
        return nominalName(contractType).equals("zeron.lang.Hashable")
                && arguments.size() == 1
                && target.equals(concrete)
                && (concrete instanceof IntDescriptor
                        || concrete instanceof CharDescriptor
                        || concrete instanceof LongDescriptor
                        || concrete instanceof FloatDescriptor
                        || concrete instanceof BooleanDescriptor
                        || concrete instanceof StringDescriptor
                        || concrete instanceof UnitDescriptor);
    }

    private static TypeDescriptor hashableType(final ResolutionContext context, final TypeDescriptor target) {
        final var contract = context.contracts.get("zeron.lang.Hashable");
        if (contract == null) throw new IllegalStateException("Hashable<T> contract is unavailable.");
        return TypeDescriptor.genericOf(TypeDescriptor.ofName(contract.name().lexeme()), target);
    }

    private static Stmt.ContractMethod hashMethod(final ResolutionContext context) {
        final var contract = context.contracts.get("zeron.lang.Hashable");
        if (contract == null) throw new IllegalStateException("Hashable<T> contract is unavailable.");
        return contract.methods().stream()
                .filter(method -> method.name().lexeme().equals(com.maruseron.zeron.domain.IntrinsicDescriptors.HASH))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Hashable.hash method is unavailable."));
    }

    private static boolean isHashableContract(final TypeDescriptor contractType) {
        return nominalName(contractType).equals("zeron.lang.Hashable")
                && typeArguments(contractType).size() == 1;
    }

    static Expr.EvidenceArgument selectEqualityMethod(
            final ResolutionContext context,
            final TypeDescriptor actualType,
            final com.maruseron.zeron.scan.Token where) {
        return selectMethodEvidence(
                context, null, 0, 0, eqType(context, actualType), actualType, eqMethod(context), where);
    }

    private static Expr.EvidenceArgument structuralSumEqualityHandle(
            final ResolutionContext context,
            final TypeDescriptor requiredBound,
            final TypeDescriptor concrete,
            final Stmt.ContractMethod requirement,
            final TypeParameterDescriptor targetParameter,
            final int targetBoundIndex,
            final int targetMethodIndex,
            final com.maruseron.zeron.scan.Token where,
            final boolean canonical) {
        if (!isEqContract(requiredBound)
                || !requirement.name().lexeme().equals("eq")
                || !(requirement.typeDescriptor().returnType() instanceof BooleanDescriptor)
                || requirement.typeDescriptor().parameters().size() != 1) return null;
        if (!eqTargetMatches(requiredBound, concrete)) return null;
        final var sum = context.sums.get(nominalName(concrete));
        if (sum == null) return null;
        final var actualArguments = typeArguments(concrete);
        if (actualArguments.size() != sum.typeParameters().size()) return null;
        final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        for (int index = 0; index < actualArguments.size(); index++) {
            substitutions.put(sum.typeParameters().get(index), actualArguments.get(index));
        }
        final var prerequisites = new ArrayList<Expr.EvidenceArgument>();
        for (final var sumCase : sum.cases()) {
            for (final var payload : sumCase.payloads()) {
                final var payloadType = TypeSubstitution.substitute(payload.type(), substitutions);
                if (isRecursiveSumPayload(payloadType, concrete)) continue;
                final var payloadBound = eqType(context, payloadType);
                if (!hasEvidence(context, payloadBound, payloadType, where, canonical)) return null;
                prerequisites.add(selectMethodEvidence(
                        context,
                        targetParameter,
                        targetBoundIndex,
                        targetMethodIndex,
                        payloadBound,
                        payloadType,
                        eqMethod(context),
                        where,
                        new HashSet<>(),
                        canonical));
            }
        }
        final var signature = TypeDescriptor.functionOf("eq", TypeDescriptor.ofBoolean(), concrete, concrete);
        return new Expr.EvidenceArgument(
                targetParameter,
                targetBoundIndex,
                targetMethodIndex,
                sum.name().lexeme(),
                com.maruseron.zeron.domain.IntrinsicDescriptors.DERIVED_EQ,
                signature,
                null,
                true,
                Expr.EvidenceHandleKind.INTERFACE_STATIC,
                prerequisites);
    }

    private static Expr.EvidenceArgument structuralProductEqualityHandle(
            final ResolutionContext context,
            final TypeDescriptor requiredBound,
            final TypeDescriptor concrete,
            final Stmt.ContractMethod requirement,
            final TypeParameterDescriptor targetParameter,
            final int targetBoundIndex,
            final int targetMethodIndex,
            final com.maruseron.zeron.scan.Token where,
            final boolean canonical) {
        if (!isEqContract(requiredBound)
                || !requirement.name().lexeme().equals("eq")
                || !(requirement.typeDescriptor().returnType() instanceof BooleanDescriptor)
                || requirement.typeDescriptor().parameters().size() != 1
                || !eqTargetMatches(requiredBound, concrete)) return null;
        final var product = context.products.get(nominalName(concrete));
        if (product == null) return null;
        final var actualArguments = typeArguments(concrete);
        if (actualArguments.size() != product.typeParameters().size()) return null;
        final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        for (int index = 0; index < actualArguments.size(); index++) {
            substitutions.put(product.typeParameters().get(index), actualArguments.get(index));
        }
        final var prerequisites = new ArrayList<Expr.EvidenceArgument>();
        for (final var component : product.components()) {
            final var componentType = TypeSubstitution.substitute(component.type(), substitutions);
            if (isRecursiveProductComponent(componentType, concrete)) continue;
            final var componentBound = eqType(context, componentType);
            if (!hasEvidence(context, componentBound, componentType, where, canonical)) return null;
            prerequisites.add(selectMethodEvidence(
                    context,
                    targetParameter,
                    targetBoundIndex,
                    targetMethodIndex,
                    componentBound,
                    componentType,
                    eqMethod(context),
                    where,
                    new HashSet<>(),
                    canonical));
        }
        final var signature = TypeDescriptor.functionOf("eq", TypeDescriptor.ofBoolean(), concrete, concrete);
        return new Expr.EvidenceArgument(
                targetParameter,
                targetBoundIndex,
                targetMethodIndex,
                product.name().lexeme(),
                com.maruseron.zeron.domain.IntrinsicDescriptors.DERIVED_EQ,
                signature,
                null,
                true,
                Expr.EvidenceHandleKind.STATIC,
                prerequisites);
    }

    private static boolean hasStructuralProductEquality(
            final ResolutionContext context,
            final TypeDescriptor contractType,
            final TypeDescriptor actualType,
            final com.maruseron.zeron.scan.Token where,
            final Set<String> resolving,
            final boolean canonical) {
        if (!isEqContract(contractType) || !eqTargetMatches(contractType, actualType)) return false;
        final var product = context.products.get(nominalName(actualType));
        if (product == null) return false;
        final var actualArguments = typeArguments(actualType);
        if (actualArguments.size() != product.typeParameters().size()) return false;
        final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        for (int index = 0; index < actualArguments.size(); index++) {
            substitutions.put(product.typeParameters().get(index), actualArguments.get(index));
        }
        for (final var component : product.components()) {
            final var componentType = TypeSubstitution.substitute(component.type(), substitutions);
            if (isRecursiveProductComponent(componentType, actualType)) continue;
            if (!hasEvidence(context, eqType(context, componentType), componentType, where, resolving, canonical))
                return false;
        }
        return true;
    }

    private static boolean hasStructuralSumEquality(
            final ResolutionContext context,
            final TypeDescriptor contractType,
            final TypeDescriptor actualType,
            final com.maruseron.zeron.scan.Token where,
            final Set<String> resolving,
            final boolean canonical) {
        if (!isEqContract(contractType)
                || !eqTargetMatches(contractType, actualType)
                || context.sums.get(nominalName(actualType)) == null) return false;
        final var sum = context.sums.get(nominalName(actualType));
        final var actualArguments = typeArguments(actualType);
        if (actualArguments.size() != sum.typeParameters().size()) return false;
        final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        for (int index = 0; index < actualArguments.size(); index++) {
            substitutions.put(sum.typeParameters().get(index), actualArguments.get(index));
        }
        for (final var sumCase : sum.cases()) {
            for (final var payload : sumCase.payloads()) {
                final var payloadType = TypeSubstitution.substitute(payload.type(), substitutions);
                if (isRecursiveSumPayload(payloadType, actualType)) continue;
                if (!hasEvidence(context, eqType(context, payloadType), payloadType, where, resolving, canonical))
                    return false;
            }
        }
        return true;
    }

    static boolean sameAppliedType(final TypeDescriptor left, final TypeDescriptor right) {
        return matchPattern(left, right, List.of(), new LinkedHashMap<>());
    }

    private static boolean isRecursiveSumPayload(final TypeDescriptor payloadType, final TypeDescriptor sumType) {
        final var normalizedPayload =
                payloadType instanceof NullableDescriptor nullable ? nullable.baseType() : payloadType;
        return sameAppliedType(normalizedPayload, sumType);
    }

    private static boolean isRecursiveProductComponent(
            final TypeDescriptor componentType, final TypeDescriptor productType) {
        final var normalizedComponent =
                componentType instanceof NullableDescriptor nullable ? nullable.baseType() : componentType;
        return sameAppliedType(normalizedComponent, productType);
    }

    private static TypeDescriptor eqType(final ResolutionContext context, final TypeDescriptor target) {
        final var contract = context.contracts.get("zeron.lang.Eq");
        if (contract == null) throw new IllegalStateException("Eq<T> contract is unavailable.");
        return TypeDescriptor.genericOf(TypeDescriptor.ofName(contract.name().lexeme()), target);
    }

    private static Stmt.ContractMethod eqMethod(final ResolutionContext context) {
        final var contract = context.contracts.get("zeron.lang.Eq");
        if (contract == null) throw new IllegalStateException("Eq<T> contract is unavailable.");
        return contract.methods().stream()
                .filter(method -> method.name().lexeme().equals("eq"))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Eq.eq method is unavailable."));
    }

    private static boolean isEqContract(final TypeDescriptor contractType) {
        return nominalName(contractType).equals("zeron.lang.Eq")
                && typeArguments(contractType).size() == 1;
    }

    private static boolean eqTargetMatches(final TypeDescriptor contractType, final TypeDescriptor actualType) {
        final var target = typeArguments(contractType).getFirst();
        return sameAppliedType(target, actualType);
    }

    static Expr.EvidenceArgument selectEntryEvidence(
            final ResolutionContext context,
            final TypeDescriptor valueType,
            final com.maruseron.zeron.scan.Token where) {
        final var contract = context.contracts.get("zeron.lang.Main");
        if (contract == null) return null;
        final var required = contract.methods().stream()
                .filter(method -> method.name().lexeme().equals("run"))
                .findFirst()
                .orElse(null);
        if (required == null) return null;
        final var contractType =
                TypeDescriptor.genericOf(TypeDescriptor.ofName(contract.name().lexeme()), valueType);
        if (!hasEvidence(context, contractType, valueType, where)) return null;
        final var parameter = new TypeParameterDescriptor(Integer.MIN_VALUE + 17, "$entry", List.of(contractType));
        return selectMethodEvidence(context, parameter, 0, 0, contractType, valueType, required, where);
    }

    static WitnessMethodSelection selectMethod(
            final ResolutionContext context,
            final TypeDescriptor actualType,
            final String methodName,
            final com.maruseron.zeron.scan.Token where) {
        return selectMethod(context, actualType, null, methodName, where);
    }

    static WitnessMethodSelection selectMemberMethod(
            final ResolutionContext context,
            final TypeDescriptor actualType,
            final String methodName,
            final com.maruseron.zeron.scan.Token where) {
        return selectMethod(context, actualType, null, methodName, where, true);
    }

    static WitnessMethodSelection selectMemberMethod(
            final ResolutionContext context,
            final TypeDescriptor actualType,
            final String methodName,
            final com.maruseron.zeron.scan.Token where,
            final ReceiverContext receiverContext) {
        return selectMethod(context, actualType, null, methodName, where, true, false, receiverContext);
    }

    static WitnessMethodSelection selectMethod(
            final ResolutionContext context,
            final TypeDescriptor actualType,
            final TypeDescriptor requiredContractType,
            final String methodName,
            final com.maruseron.zeron.scan.Token where,
            final ReceiverContext receiverContext) {
        return selectMethod(
                context, actualType, requiredContractType, methodName, where, false, false, receiverContext);
    }

    static WitnessMethodSelection selectMethod(
            final ResolutionContext context,
            final TypeDescriptor actualType,
            final TypeDescriptor requiredContractType,
            final String methodName,
            final com.maruseron.zeron.scan.Token where) {
        return selectMethod(context, actualType, requiredContractType, methodName, where, false, false);
    }

    /// Selects a type-level contract method (one without a receiver parameter) for a concrete
    /// constructor, so `Option.pure(value)` can dispatch through `Applicative<Option<_>>`.
    static WitnessMethodSelection selectStaticConstructorMethod(
            final ResolutionContext context,
            final String constructorName,
            final String methodName,
            final TypeDescriptor declaredConstructor,
            final com.maruseron.zeron.scan.Token where) {
        final var matches = new ArrayList<WitnessMethodSelection>();
        for (final var entry : context.typeClassWitnesses) {
            if (!isActive(context, entry)) continue;
            final var target = entry.declaration().targetType();
            final var base = target instanceof ReferenceDescriptor reference ? reference.baseType() : target;
            final var targetName =
                    base instanceof TypeConstructorDescriptor constructor ? constructor.name() : nominalName(base);
            if (targetName == null || !simpleName(targetName).equals(simpleName(constructorName))) continue;
            final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
            if (declaredConstructor != null
                    && !matchPattern(
                            target,
                            alignConstructor(target, declaredConstructor),
                            entry.declaration().typeParameters(),
                            substitutions)) continue;
            for (final var method : entry.declaration().methods()) {
                if (!method.requirementName().lexeme().equals(methodName)) continue;
                if (Stmt.hasReceiverParameter(method.methodSignature().parameters())) continue;
                final var helperType = (FunctionDescriptor)
                        TypeSubstitution.substitute(method.implementation().typeDescriptor(), substitutions);
                matches.add(new WitnessMethodSelection(
                        method,
                        method.implementation().name().lexeme(),
                        qualifyPackage(
                                entry.packageName(),
                                method.implementation().name().lexeme()),
                        helperType,
                        false,
                        0,
                        Map.copyOf(substitutions)));
            }
        }
        if (matches.size() > 1) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                    where,
                    "Ambiguous type-level contract method '" + methodName + "' for constructor '" + constructorName
                            + "'."));
        }
        return matches.isEmpty() ? null : matches.getFirst();
    }

    private static WitnessMethodSelection selectMethod(
            final ResolutionContext context,
            final TypeDescriptor actualType,
            final TypeDescriptor requiredContractType,
            final String methodName,
            final com.maruseron.zeron.scan.Token where,
            final boolean receiverMember) {
        return selectMethod(context, actualType, requiredContractType, methodName, where, receiverMember, false);
    }

    private static WitnessMethodSelection selectMethod(
            final ResolutionContext context,
            final TypeDescriptor actualType,
            final TypeDescriptor requiredContractType,
            final String methodName,
            final com.maruseron.zeron.scan.Token where,
            final boolean receiverMember,
            final boolean canonical) {
        return selectMethod(
                context, actualType, requiredContractType, methodName, where, receiverMember, canonical, null);
    }

    private static WitnessMethodSelection selectMethod(
            final ResolutionContext context,
            final TypeDescriptor actualType,
            final TypeDescriptor requiredContractType,
            final String methodName,
            final com.maruseron.zeron.scan.Token where,
            final boolean receiverMember,
            final boolean canonical,
            final ReceiverContext requiredContext) {
        final var actual = actualType instanceof ReferenceDescriptor reference ? reference.baseType() : actualType;
        final var matches = new ArrayList<WitnessMethodSelection>();
        final var explicitMatches = new ArrayList<WitnessMethodSelection>();
        for (final var entry : context.typeClassWitnesses) {
            final var entryKey = witnessDeclarationKey(entry);
            final var entryIsExplicit =
                    entryKey != null && context.explicitWitnessKeys.stream().anyMatch(keys -> keys.contains(entryKey));
            if (canonical) {
                if (!isCanonical(context, entry) || !isCanonicalEvidenceActive(context, entry, entry.declaration()))
                    continue;
            } else {
                if (!isActive(context, entry)) continue;
                if (shadowedBySelection(context, entry.declaration(), actual)) continue;
            }
            final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
            if (!matchPattern(
                    entry.declaration().targetType(),
                    actual,
                    entry.declaration().typeParameters(),
                    substitutions)) continue;
            final var witnessContract =
                    TypeSubstitution.substitute(entry.declaration().contractType(), substitutions);
            if (requiredContractType != null
                    && !provides(context, entry.declaration(), substitutions, requiredContractType)) {
                continue;
            }
            if (requiredContractType == null && !declaresMethodDirectly(context, witnessContract, methodName)) continue;
            if (!prerequisitesAvailable(context, entry.declaration(), substitutions, where, new HashSet<>(), canonical))
                continue;
            final var contract = context.contracts.get(nominalName(witnessContract));
            final var family = contract != null && DeclarationResolver.isReceiverContextFamily(contract, methodName);
            var hasExplicitMethod = false;
            final var explicitMethods = new ArrayList<Stmt.WitnessMethod>();
            for (final var method : entry.declaration().methods()) {
                if (!method.requirementName().lexeme().equals(methodName)) continue;
                if (receiverMember
                        && contract != null
                        && contract.higherKinded()
                        && !Stmt.hasReceiverParameter(method.methodSignature().parameters())) continue;
                explicitMethods.add(method);
            }
            final List<Stmt.WitnessMethod> selectedExplicit;
            if (family && requiredContext != null && !explicitMethods.isEmpty()) {
                final var selection = ReceiverVariants.select(
                        explicitMethods,
                        requiredContext,
                        method -> method.methodSignature().typeDescriptor(),
                        method -> method.requirementName().lexeme());
                if (selection.ambiguous()) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                            where,
                            ReceiverVariants.ambiguousMessage(methodName, requiredContext)));
                }
                selectedExplicit = selection.found() ? List.of(selection.selected()) : List.of();
            } else {
                selectedExplicit = explicitMethods;
            }
            for (final var method : selectedExplicit) {
                final var helperType = (FunctionDescriptor)
                        TypeSubstitution.substitute(method.implementation().typeDescriptor(), substitutions);
                final var selection = new WitnessMethodSelection(
                        method,
                        method.implementation().name().lexeme(),
                        qualifyPackage(
                                entry.packageName(),
                                method.implementation().name().lexeme()),
                        helperType,
                        false,
                        0,
                        Map.copyOf(substitutions));
                matches.add(selection);
                if (entryIsExplicit) explicitMatches.add(selection);
                hasExplicitMethod = true;
            }
            if (!hasExplicitMethod && contract != null && contract.higherKinded()) {
                final var root = contractUse(witnessContract);
                if (root == null) continue;
                final var candidateDefaults = ContractComposition.methods(context, root).stream()
                        .filter(slot -> slot.applied().declaration() == contract)
                        .filter(slot -> slot.method().isDefault()
                                && slot.method().name().lexeme().equals(methodName))
                        .toList();
                final List<ContractComposition.MethodSlot> defaultSlots;
                if (family && requiredContext != null && !candidateDefaults.isEmpty()) {
                    final var selection = ReceiverVariants.select(
                            candidateDefaults,
                            requiredContext,
                            slot -> (FunctionDescriptor) TypeSubstitution.substitute(
                                    slot.method().typeDescriptor(),
                                    slot.applied().substitutions()),
                            slot -> slot.method().name().lexeme());
                    if (selection.ambiguous()) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                                where,
                                ReceiverVariants.ambiguousMessage(methodName, requiredContext)));
                    }
                    defaultSlots = selection.found() ? List.of(selection.selected()) : List.of();
                } else if (candidateDefaults.size() > 1) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                            where,
                            "Multiple inherited HKT defaults named '" + methodName
                                    + "' require an explicit implementation."));
                    defaultSlots = List.of();
                } else {
                    defaultSlots = candidateDefaults;
                }
                if (defaultSlots.size() == 1) {
                    final var slot = defaultSlots.getFirst();
                    final var owner = slot.applied().declaration();
                    final var defaultMethod = slot.method();
                    final var helperType = HktDefaultSupport.helperType(context.contracts, owner, defaultMethod);
                    final var sourceType = (FunctionDescriptor) TypeSubstitution.substitute(
                            defaultMethod.typeDescriptor(), slot.applied().substitutions());
                    final var helperName = com.maruseron.zeron.ast.SyntheticNames.hktDefaultMethod(
                            owner.name().lexeme(), methodName, sourceType.receiverContext());
                    final var sourceMethod = new Stmt.Function(
                            defaultMethod.name(),
                            defaultMethod.parameters(),
                            sourceType,
                            List.of(),
                            false,
                            defaultMethod.defaultValues(),
                            defaultMethod.minimumArity(),
                            defaultMethod.variadic());
                    final var helperToken = new com.maruseron.zeron.scan.Token(
                            com.maruseron.zeron.scan.TokenType.IDENTIFIER,
                            helperName,
                            null,
                            defaultMethod.name().span());
                    final var implementation = new Stmt.Function(
                            helperToken,
                            defaultMethod.parameters(),
                            helperType,
                            List.of(),
                            false,
                            List.of(),
                            defaultMethod.minimumArity(),
                            defaultMethod.variadic());
                    final var witnessMethod = new Stmt.WitnessMethod(
                            defaultMethod.name(), sourceMethod, implementation, defaultMethod.isStatic());
                    matches.add(new WitnessMethodSelection(
                            witnessMethod,
                            helperName,
                            com.maruseron.zeron.ast.SyntheticNames.hktDefaultOwner(
                                    owner.name().lexeme()),
                            helperType,
                            true,
                            owner.typeParameters().size(),
                            slot.applied().substitutions()));
                }
            }
        }
        final var effectiveMatches = explicitMatches.isEmpty() ? matches : explicitMatches;
        if (effectiveMatches.size() > 1) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                    where,
                    (canonical ? "Ambiguous canonical method witness '" : "Ambiguous witness method '")
                            + methodName + "' for type '"
                            + TypeFormatter.format(actualType) + "'."));
        }
        return effectiveMatches.isEmpty() ? null : effectiveMatches.getFirst();
    }

    /// A selected provider, whether a bundle member or a standalone named witness, shadows an
    /// ambient provider for the same applied contract and target inside the selection scope.
    private static boolean shadowedBySelection(
            final ResolutionContext context, final Stmt.Witness ambient, final TypeDescriptor actual) {
        for (final var entry : context.typeClassWitnesses) {
            final var member = entry.declaration();
            if (member == ambient || isSelected(context, ambient) || !isSelected(context, member)) continue;
            if (!nominalName(member.contractType()).equals(nominalName(ambient.contractType()))) continue;
            if (matchPattern(member.targetType(), actual, member.typeParameters(), new LinkedHashMap<>())) return true;
        }
        return false;
    }

    private static boolean isSelected(final ResolutionContext context, final Stmt.Witness witness) {
        if (witness.bundleName() != null) {
            return context.selectedWitnessBundles.stream()
                    .anyMatch(selected -> selected.contains(witness.bundleName()));
        }
        if (witness.isDefault() || witness.name() == null) return false;
        final var name = simpleName(witness.name().lexeme());
        return context.selectedWitnessBundles.stream().anyMatch(selected -> selected.contains(name));
    }

    static Set<String> selectionNames(final ResolutionContext context, final List<Token> tokens) {
        if (tokens.isEmpty()) return Set.of();
        final var names = new LinkedHashSet<String>();
        for (final var token : tokens) {
            var name = simpleName(token.lexeme());
            final var imported = context.currentImports.witnesses().get(name);
            if (imported != null) name = simpleName(imported);
            final var resolvedName = name;
            final var known = context.typeClassWitnesses.stream().anyMatch(entry -> {
                final var witness = entry.declaration();
                return resolvedName.equals(witness.bundleName())
                        || !witness.isDefault()
                                && witness.name() != null
                                && resolvedName.equals(simpleName(witness.name().lexeme()));
            });
            if (!known) {
                throw new ResolutionError(
                        DiagnosticCatalog.NAME_NOT_FOUND, token, "Unknown witness provider '" + token.lexeme() + "'.");
            }
            if (!names.add(name)) {
                throw new ResolutionError(
                        DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME,
                        token,
                        "Witness provider '" + token.lexeme() + "' is selected more than once.");
            }
        }
        return names;
    }

    private static boolean isActive(final ResolutionContext context, final WitnessEntry entry) {
        final var witness = entry.declaration();
        final var explicitKey = witnessDeclarationKey(entry);
        if (explicitKey != null && context.explicitWitnessKeys.stream().anyMatch(keys -> keys.contains(explicitKey)))
            return true;
        if (witness.bundleName() != null) {
            return context.selectedWitnessBundles.stream()
                    .anyMatch(selected -> selected.contains(witness.bundleName()));
        }
        if (!witness.isDefault() && witness.name() != null) {
            final var name = simpleName(witness.name().lexeme());
            if (context.selectedWitnessBundles.stream().anyMatch(selected -> selected.contains(name))) {
                return true;
            }
        }
        // Derived witnesses, class-scoped implementation blocks, and unnamed defaults are
        // canonical evidence for their target type. They travel with that type rather than
        // depending on type, witness, or package imports.
        if (isCanonical(context, entry)) {
            return isCanonicalEvidenceActive(context, entry, witness);
        }
        if (entry.packageName().equals(context.packageName)) return true;
        if (witness.sourceName() != null && !witness.isPublic()) return false;
        if (context.currentImports.onDemandPackages().contains(entry.packageName())) return true;
        if (witness.sourceName() == null) return false;
        if (context.currentImports.witnessOnDemandPackages().contains(entry.packageName())) {
            return true;
        }
        return context.currentImports
                .witnesses()
                .containsValue(
                        qualifyPackage(entry.packageName(), witness.sourceName().lexeme()));
    }

    static String witnessDeclarationKey(final WitnessEntry entry) {
        final var witness = entry.declaration();
        if (witness.sourceName() == null) return null;
        return qualifyPackage(entry.packageName(), witness.sourceName().lexeme());
    }

    /// Resolves an applied witness reference to a named declaration. Only named, visible witness
    /// declarations are candidates; unnamed defaults and derived providers are addressed by
    /// omission or forwarding, never by name.
    static WitnessEntry resolveNamedWitness(
            final ResolutionContext context, final String rawName, final com.maruseron.zeron.scan.Token where) {
        final var candidates = new ArrayList<WitnessEntry>();
        final var imported = context.currentImports.witnesses().get(rawName);
        final var currentKey = qualifyPackage(context.packageName, rawName);
        for (final var entry : context.typeClassWitnesses) {
            final var key = witnessDeclarationKey(entry);
            if (key == null) continue;
            final boolean matches;
            if (rawName.indexOf('.') >= 0) {
                matches = key.equals(rawName);
            } else if (imported != null) {
                matches = key.equals(imported);
            } else if (key.equals(currentKey)) {
                matches = true;
            } else {
                final var packageName = entry.packageName();
                final var simple = simpleName(key);
                matches = simple.equals(rawName)
                        && (context.currentImports.witnessOnDemandPackages().contains(packageName)
                                || context.currentImports.onDemandPackages().contains(packageName));
            }
            if (!matches) continue;
            if (!entry.packageName().equals(context.packageName)
                    && !entry.declaration().isPublic()) continue;
            if (!candidates.contains(entry)) candidates.add(entry);
        }
        if (candidates.isEmpty()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.NAME_NOT_FOUND, where, "Unknown witness reference '" + rawName + "'."));
            return null;
        }
        if (candidates.size() > 1) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                    where,
                    "Ambiguous witness reference '" + rawName + "'; import the intended witness explicitly."));
            return null;
        }
        return candidates.getFirst();
    }

    static boolean namedWitnessMatches(
            final ResolutionContext context,
            final WitnessEntry entry,
            final TypeDescriptor requiredContract,
            final TypeDescriptor targetType) {
        if (entry == null) return false;
        final var declaration = entry.declaration();
        final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        if (!matchPattern(declaration.targetType(), targetType, declaration.typeParameters(), substitutions)) {
            return false;
        }
        return provides(context, declaration, substitutions, requiredContract);
    }

    static boolean sameContract(final TypeDescriptor left, final TypeDescriptor right) {
        return sameAppliedType(left, right);
    }

    private static boolean isCanonical(final ResolutionContext context, final WitnessEntry entry) {
        final var witness = entry.declaration();
        return witness.isDefault() || witness.derived() || isClassHktImplementation(context, witness);
    }

    /// Canonical evidence travels with its target type, independent of type, witness, or package
    /// imports. Evidence for a public target is visible wherever the target type is reachable,
    /// including values returned from APIs or held in inferred locals; evidence for a package-local
    /// target stays inside its declaring package. Class-scoped implementation blocks use the same
    /// rule, with their owner type as the target.
    private static boolean isCanonicalEvidenceActive(
            final ResolutionContext context, final WitnessEntry entry, final Stmt.Witness witness) {
        if (BuiltinTypes.isIntrinsicTarget(witness.targetType())) return true;
        if (entry.packageName().equals(context.packageName)) return true;
        return targetIsPublic(context, witness.targetType());
    }

    private static String qualifyPackage(final String packageName, final String name) {
        return packageName == null || packageName.isEmpty() ? name : packageName + "." + name;
    }

    static String nominalName(final TypeDescriptor type) {
        final var base = type instanceof ReferenceDescriptor reference ? reference.baseType() : type;
        return base instanceof GenericDescriptor generic ? generic.baseType().name() : base.name();
    }

    private static java.util.Map<TypeParameterDescriptor, TypeDescriptor> contractSubstitutions(
            final ResolutionContext context, final TypeDescriptor bound) {
        final var contract = context.contracts.get(nominalName(bound));
        final var base = bound instanceof ReferenceDescriptor reference ? reference.baseType() : bound;
        final var args =
                base instanceof GenericDescriptor generic ? generic.typeParameters() : List.<TypeDescriptor>of();
        final var result = new java.util.LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        if (contract != null) {
            for (int i = 0; i < Math.min(args.size(), contract.typeParameters().size()); i++) {
                result.put(contract.typeParameters().get(i), args.get(i));
            }
        }
        return result;
    }
}
