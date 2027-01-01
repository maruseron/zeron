package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.diagnostic.DiagnosticEdit;
import com.maruseron.zeron.diagnostic.DiagnosticSuggestion;
import com.maruseron.zeron.diagnostic.SourceSpan;
import com.maruseron.zeron.domain.AppliedConstructorDescriptor;
import com.maruseron.zeron.domain.ArrayDescriptor;
import com.maruseron.zeron.domain.BindingMutability;
import com.maruseron.zeron.domain.EffectRowDescriptor;
import com.maruseron.zeron.domain.EffectRows;
import com.maruseron.zeron.domain.FloatDescriptor;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.GenericDescriptor;
import com.maruseron.zeron.domain.IntDescriptor;
import com.maruseron.zeron.domain.LiteralSuffixCategory;
import com.maruseron.zeron.domain.LiteralSuffixInput;
import com.maruseron.zeron.domain.LongDescriptor;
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
import com.maruseron.zeron.domain.TypeProjectionDescriptor;
import com.maruseron.zeron.domain.TypeSubstitution;
import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.scan.TokenType;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.maruseron.zeron.analize.Resolver.beginScope;
import static com.maruseron.zeron.analize.Resolver.className;
import static com.maruseron.zeron.analize.Resolver.declare;
import static com.maruseron.zeron.analize.Resolver.declareCapture;
import static com.maruseron.zeron.analize.Resolver.define;
import static com.maruseron.zeron.analize.Resolver.endScope;
import static com.maruseron.zeron.analize.Resolver.ensureAssignable;
import static com.maruseron.zeron.analize.Resolver.ensureReturns;
import static com.maruseron.zeron.analize.Resolver.ensureReturnsOnAllPaths;
import static com.maruseron.zeron.analize.Resolver.ensureTypeAccessible;
import static com.maruseron.zeron.analize.Resolver.packageOf;
import static com.maruseron.zeron.analize.Resolver.resolveClass;
import static com.maruseron.zeron.analize.Resolver.resolveContract;
import static com.maruseron.zeron.analize.Resolver.resolveStmts;
import static com.maruseron.zeron.analize.Resolver.simpleName;
import static com.maruseron.zeron.ast.SyntheticNames.SYNTHETIC_VAR;

public final class DeclarationResolver {
    static void resolveSum(final ResolutionContext context, final Stmt.SumDecl sum) {
        final var contract = context.contracts.get(sum.name().lexeme());
        resolveContract(context, contract);
        for (final var sumCase : sum.cases()) {
            final var caseClass = context.classes.get(sum.generatedCaseName(sumCase));
            resolveClass(context, caseClass);
        }
        VariancePositionValidator.validate(context, sum);
        if (sum.isPublic()) validatePublicSumPayloads(context, sum);
    }

    private static void validatePublicSumPayloads(final ResolutionContext context, final Stmt.SumDecl sum) {
        final var reported = new HashSet<String>();
        for (final var sumCase : sum.cases()) {
            for (final var payload : sumCase.payloads()) {
                validatePubliclyNameableType(context, payload.type(), payload.name(), sum, reported);
            }
        }
    }

    private static void validatePubliclyNameableType(
            final ResolutionContext context,
            final TypeDescriptor type,
            final Token where,
            final Stmt.SumDecl sum,
            final Set<String> reported) {
        switch (type) {
            case NominalDescriptor nominal -> {
                final var name = nominal.name();
                if (!isPubliclyNameableNominal(context, name) && reported.add(name)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INACCESSIBLE_DECLARATION,
                            where,
                            "Public sum '" + sum.name().lexeme() + "' exposes non-public payload type '" + name
                                    + "'; payload types of a public sum must be public."));
                }
            }
            case GenericDescriptor generic -> {
                validatePubliclyNameableType(context, generic.baseType(), where, sum, reported);
                generic.typeParameters()
                        .forEach(argument -> validatePubliclyNameableType(context, argument, where, sum, reported));
            }
            case ArrayDescriptor array ->
                validatePubliclyNameableType(context, array.elementType(), where, sum, reported);
            case NullableDescriptor nullable ->
                validatePubliclyNameableType(context, nullable.baseType(), where, sum, reported);
            case ReferenceDescriptor reference ->
                validatePubliclyNameableType(context, reference.baseType(), where, sum, reported);
            case TypeConstructorDescriptor constructor -> {
                validatePubliclyNameableType(context, constructor.baseType(), where, sum, reported);
                constructor
                        .arguments()
                        .forEach(argument -> validatePubliclyNameableType(context, argument, where, sum, reported));
            }
            case AppliedConstructorDescriptor applied ->
                validatePubliclyNameableType(context, applied.argument(), where, sum, reported);
            case TypeProjectionDescriptor projection ->
                validatePubliclyNameableType(context, projection.bound(), where, sum, reported);
            case FunctionDescriptor function -> {
                if (function.receiverType() != null) {
                    validatePubliclyNameableType(context, function.receiverType(), where, sum, reported);
                }
                function.parameters()
                        .forEach(parameter -> validatePubliclyNameableType(context, parameter, where, sum, reported));
                validatePubliclyNameableType(context, function.returnType(), where, sum, reported);
                function.raisedEffects()
                        .forEach(effect -> validatePubliclyNameableType(context, effect, where, sum, reported));
            }
            case TypeParameterDescriptor parameter ->
                parameter.bounds().forEach(bound -> validatePubliclyNameableType(context, bound, where, sum, reported));
            case EffectRowDescriptor row -> {
                row.effects().forEach(effect -> validatePubliclyNameableType(context, effect, where, sum, reported));
                row.variables()
                        .forEach(variable -> validatePubliclyNameableType(context, variable, where, sum, reported));
            }
            default -> {}
        }
    }

    private static boolean isPubliclyNameableNominal(final ResolutionContext context, final String name) {
        final var classDeclaration = context.classes.get(name);
        if (classDeclaration != null) return classDeclaration.isPublic();
        final var contract = context.contracts.get(name);
        if (contract != null) return contract.isPublic();
        final var sum = context.sums.get(name);
        if (sum != null) return sum.isPublic();
        final var product = context.products.get(name);
        if (product != null) return product.isPublic();
        final var newtype = context.newtypes.get(name);
        if (newtype != null) return newtype.isPublic();
        final var external = context.externalClasses.get(name);
        if (external != null) return external.isPublic();
        // Builtin, type-parameter, and host classes are public by construction or outside this check.
        return true;
    }

    private static void rejectReifiedTypeParameters(
            final ResolutionContext context, final List<TypeParameterDescriptor> parameters, final Token where) {
        for (final var parameter : parameters) {
            if (!parameter.isReified()) continue;
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_GENERIC_DECLARATION,
                    where,
                    "Class and contract type parameters cannot be reified."));
        }
    }

    static void resolveProduct(final ResolutionContext context, final Stmt.ProductDecl product) {
        if (context.products.get(product.name().lexeme()) != product) return;
        final var declaration = context.classes.get(product.name().lexeme());
        if (declaration == null) return;
        resolveClass(context, declaration);
        VariancePositionValidator.validate(context, product);
    }

    static void resolveNewtype(final ResolutionContext context, final Stmt.NewtypeDecl newtype) {
        if (context.newtypes.get(newtype.name().lexeme()) != newtype) return;
        TypeResolver.validateType(context, newtype.underlyingType(), newtype.name());
        final var declaration = context.classes.get(newtype.name().lexeme());
        if (declaration != null) resolveClass(context, declaration);
    }

    static void resolveContract(final ResolutionContext context, final Stmt.ContractDecl contract) {
        rejectReifiedTypeParameters(context, contract.typeParameters(), contract.name());
        contract.typeParameters()
                .forEach(parameter -> TypeResolver.validateTypeParameterBound(context, parameter, contract.name()));
        validateRequiredContracts(context, contract);
        validateSealedContract(context, contract);
        Resolver.attemptMember(context, () -> AdmittedContainerRules.validateContract(context, contract));
        final var methodFamilies = new LinkedHashMap<String, List<Stmt.ContractMethod>>();
        for (final var method : contract.methods()) {
            methodFamilies
                    .computeIfAbsent(method.name().lexeme(), _ -> new ArrayList<>())
                    .add(method);
        }
        final var methodNames = new HashSet<String>();
        for (final var entry : methodFamilies.entrySet()) {
            final var family = entry.getValue();
            final var first = family.getFirst();
            final var contexts = new HashSet<ReceiverContext>();
            for (final var method : family) {
                final var receiverContext = method.typeDescriptor().receiverContext();
                if (!contexts.add(receiverContext)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME,
                            method.name(),
                            "Contract method '" + method.name().lexeme()
                                    + "' already declares a '" + receiverContext.displayName()
                                    + "' receiver-context variant."));
                }
                if (method.isStatic() && (family.size() > 1 || !receiverContext.ordinary())) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_CONTRACT_MEMBER,
                            method.name(),
                            "A static contract method has no receiver context and cannot be part of a "
                                    + "receiver-context family."));
                }
                if (first.isStatic() != method.isStatic()
                        || first.parameters().size() != method.parameters().size()
                        || first.typeDescriptor().typeParameters().size()
                                != method.typeDescriptor().typeParameters().size()
                        || first.variadic() != method.variadic()) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_CONTRACT_MEMBER,
                            method.name(),
                            "Receiver-context variants of '" + method.name().lexeme()
                                    + "' must keep the same non-receiver parameter count, type "
                                    + "parameter count, and variadic form."));
                }
            }
            methodNames.add(entry.getKey());
        }
        for (final var method : contract.methods()) {
            if (ContractSelf.contains(method.typeDescriptor())
                    && (method.isStatic() || ContractSelf.containsOutsideResult(method.typeDescriptor()))) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_CONTRACT_MEMBER,
                        method.name(),
                        "Contract 'Self' is allowed only as a method's complete result, "
                                + "optionally under '&' or '?'. It cannot appear in parameters, type "
                                + "arguments, effects, bounds, or static members."));
            }
            TypeResolver.validateFunctionTypes(context, method.typeDescriptor(), method.name());
            TypeResolver.validateTypeParameterBounds(context, method.typeDescriptor(), method.name());
            if (method.isDefault() || !method.defaultValues().isEmpty()) {
                resolveContractMethod(context, contract, method);
            }
        }
        for (final var property : contract.properties()) {
            if (contract.methods().stream()
                            .anyMatch(method -> method.name()
                                    .lexeme()
                                    .equals(property.name().lexeme()))
                    || !methodNames.add(property.name().lexeme())) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME,
                        property.name(),
                        "Duplicate contract member."));
            }
            if (ContractSelf.contains(property.type())
                    && (property.isMutating() || !ContractSelf.isTopLevelResult(property.type()))) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_CONTRACT_MEMBER,
                        property.name(),
                        "Contract 'Self' is allowed only as a read-only property type, "
                                + "optionally under '&' or '?'; setters and nested self types are not allowed."));
            }
            TypeResolver.validateType(context, property.type(), property.name());
        }
        VariancePositionValidator.validate(context, contract);
        validateContractComposition(context, contract);
    }

    /// ZEP-0202: the admissibility markers change what a declaration accepts, so an implementation
    /// must not add, drop, or change `admits scoped` / `admits once` relative to the contract's type
    /// parameter it binds.
    private static void validateAdmissibilityConformance(
            final ResolutionContext context, final Stmt.ContractDecl contract, final Stmt.ContractUse use) {
        final var count =
                Math.min(contract.typeParameters().size(), use.typeArguments().size());
        for (var index = 0; index < count; index++) {
            final var contractParameter = contract.typeParameters().get(index);
            if (!(use.typeArguments().get(index) instanceof TypeParameterDescriptor argument)) continue;
            // An implementation parameter may declare a subset of the contract's markers: a
            // mutable collection can satisfy a contract whose parameter also admits scoped
            // arguments, while the scoped variants stay unsupported on that class. Adding a
            // marker the contract did not promise remains rejected.
            final var scopedMismatch = argument.admitsScopedArguments() && !contractParameter.admitsScopedArguments();
            final var onceMismatch = argument.admitsOnceArguments() && !contractParameter.admitsOnceArguments();
            if (!scopedMismatch && !onceMismatch) continue;
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INADMISSIBLE_QUALIFIED_ARGUMENT,
                    use.name(),
                    "Type parameter '" + argument.name()
                            + "' must declare the same admissibility markers as contract '"
                            + contract.name().lexeme() + "' parameter '" + contractParameter.name()
                            + "': expected '" + markerText(contractParameter)
                            + "', found '" + markerText(argument) + "'."));
        }
    }

    private static String markerText(final TypeParameterDescriptor parameter) {
        final var scoped = parameter.admitsScopedArguments() ? "admits scoped" : "";
        final var once = parameter.admitsOnceArguments() ? "admits once" : "";
        return (scoped + (scoped.isEmpty() || once.isEmpty() ? "" : " ") + once).isEmpty()
                ? "no qualified argument"
                : scoped + (scoped.isEmpty() || once.isEmpty() ? "" : " ") + once;
    }

    /// ZEP-0202: a qualified container is a value-level flow promise. Storing it in a field or
    /// property would publish the element beyond the binding that owns its origin or affinity.
    private static void rejectQualifiedStoredType(
            final ResolutionContext context, final TypeDescriptor type, final Token where) {
        if (TypeDescriptor.qualifiedContainer(type) == null) return;
        context.diagnostics.abort(new ResolutionError(
                DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                where,
                "A scoped or affine container cannot be stored in a field or property; keep it in a "
                        + "local or pass it to a qualified parameter."));
    }

    /// ZEP-0253: whether a contract method name has more than one receiver-context variant in the
    /// contract's closure.
    public static boolean isReceiverContextFamily(final Stmt.ContractDecl contract, final String name) {
        return contract.methods().stream()
                        .filter(method -> method.name().lexeme().equals(name))
                        .count()
                > 1;
    }

    static boolean sameReceiverContext(final FunctionDescriptor required, final FunctionDescriptor implementation) {
        return required.receiverContext() == implementation.receiverContext();
    }

    static boolean variantCompatible(
            final ResolutionContext context,
            final FunctionDescriptor required,
            final boolean requiredVariadic,
            final FunctionDescriptor implementation,
            final boolean implementationVariadic,
            final boolean family) {
        return (!family || sameReceiverContext(required, implementation))
                && compatibleMethodSignatures(
                        context, required, requiredVariadic, implementation, implementationVariadic);
    }

    /// ZEP-0253: explicit implementations plus defaults whose same-contract dependencies are
    /// supported, closed to a fixed point. A default never contributes its variant when one of
    /// its dependencies names an unsupported variant, and a cycle without an explicit
    /// implementation stays unsupported.
    static Map<Stmt.ContractMethod, Boolean> supportedVariants(
            final ResolutionContext context, final Stmt.ClassDecl declaration) {
        final var supported = new java.util.IdentityHashMap<Stmt.ContractMethod, Boolean>();
        final var methods = new ArrayList<Map.Entry<Stmt.ContractUse, ContractComposition.Applied>>();
        for (final var root : declaration.contractUses()) {
            for (final var applied : ContractComposition.closure(context, root)) {
                methods.add(Map.entry(root, applied));
            }
        }
        var changed = true;
        while (changed) {
            changed = false;
            for (final var entry : methods) {
                final var root = entry.getKey();
                final var applied = entry.getValue();
                for (final var method : applied.declaration().methods()) {
                    if (method.isStatic() || supported.getOrDefault(method, false)) continue;
                    final var requiredType = ContractSelf.method(
                            (FunctionDescriptor)
                                    TypeSubstitution.substitute(method.typeDescriptor(), applied.substitutions()),
                            ContractSelf.classType(declaration));
                    final var family = isReceiverContextFamily(
                            applied.declaration(), method.name().lexeme());
                    final var explicit = declaration.methods().stream()
                            .filter(candidate -> candidate
                                    .name()
                                    .lexeme()
                                    .equals(method.name().lexeme()))
                            .filter(candidate -> candidate.isPublic() && candidate.isMutating() == method.isMutating())
                            .anyMatch(candidate -> variantCompatible(
                                    context,
                                    requiredType,
                                    method.variadic(),
                                    candidate.typeDescriptor(),
                                    candidate.variadic(),
                                    family));
                    final boolean supportedNow;
                    if (explicit) {
                        supportedNow = true;
                    } else if (method.isDefault()) {
                        var dependencies = context.contractDefaultDependencies.get(method);
                        supportedNow = dependencies == null
                                || dependencies.isEmpty()
                                || dependencies.stream()
                                        .allMatch(dependency -> supported.getOrDefault(dependency, false));
                    } else {
                        supportedNow = false;
                    }
                    if (supportedNow) {
                        supported.put(method, true);
                        changed = true;
                    }
                }
            }
        }
        return supported;
    }

    private static boolean declarationUsesContractVariant(
            final ResolutionContext context,
            final Stmt.ClassDecl declaration,
            final String methodName,
            final ReceiverContext receiverContext) {
        for (final var use : declaration.contractUses()) {
            for (final var applied : ContractComposition.closure(context, use)) {
                for (final var method : applied.declaration().methods()) {
                    if (!method.isStatic()
                            && method.name().lexeme().equals(methodName)
                            && method.typeDescriptor().receiverContext() == receiverContext) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean extensionTargets(final Stmt.ExtensionMethod extension, final String className) {
        final var receiver = extension.receiverType() instanceof GenericDescriptor generic
                ? generic.baseType()
                : extension.receiverType();
        return receiver instanceof NominalDescriptor nominal && nominal.name().equals(className);
    }

    private static void validateRequiredContracts(final ResolutionContext context, final Stmt.ContractDecl contract) {
        for (final var required : contract.requiredContracts()) {
            final var requiredName = required.name();
            final var requiredContract = context.contracts.get(requiredName.lexeme());
            if (requiredContract == null) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.NAME_NOT_FOUND, requiredName, "Unknown required contract."));
            }
            ensureTypeAccessible(context, requiredName.lexeme(), requiredName, requiredContract.isPublic());
            if (required.typeArguments().size()
                    != requiredContract.typeParameters().size()) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                        requiredName,
                        "Expected " + requiredContract.typeParameters().size()
                                + " required contract type arguments, found "
                                + required.typeArguments().size() + "."));
            }
            validateContractUse(context, required);
            if (canReachContract(context, requiredName.lexeme(), contract.name().lexeme(), new HashSet<>())) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_DECLARATION_OR_PROGRAM_STRUCTURE,
                        requiredName,
                        "Contract requirements cannot contain a cycle."));
            }
        }
    }

    private static void validateContractComposition(final ResolutionContext context, final Stmt.ContractDecl contract) {
        final var rootArguments = contract.typeParameters().stream()
                .map(parameter -> (TypeDescriptor) parameter)
                .toList();
        final var rootUse = new Stmt.ContractUse(contract.name(), rootArguments);
        final var closure = ContractComposition.closure(context, rootUse);
        final var methods = new LinkedHashMap<String, FunctionDescriptor>();
        final var methodMutability = new HashMap<String, Boolean>();
        final var methodVariadic = new HashMap<String, Boolean>();
        final var methodArity = new HashMap<String, Integer>();
        final var properties = new LinkedHashMap<String, TypeDescriptor>();

        // The contract's own declarations are checked against the inherited ones below; they
        // are not inherited declarations themselves.
        for (final var applied : closure.subList(1, closure.size())) {
            for (final var method : applied.declaration().methods()) {
                final var signature = (FunctionDescriptor)
                        TypeSubstitution.substitute(method.typeDescriptor(), applied.substitutions());
                final var name = method.name().lexeme();
                final var key = familyKey(
                        method.name().lexeme(), method.typeDescriptor().receiverContext());
                final var previous = methods.putIfAbsent(key, signature);
                final var previousMutating = methodMutability.putIfAbsent(key, method.isMutating());
                final var previousVariadic = methodVariadic.putIfAbsent(key, method.variadic());
                if (previous != null
                        && (!compatibleMethodSignatures(
                                        context, previous, method.variadic(), signature, method.variadic())
                                || previousVariadic != method.variadic()
                                || previousMutating != method.isMutating())) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_CONTRACT_MEMBER,
                            method.name(),
                            "Incompatible inherited contract method '" + name + "'."));
                }
                final var arity = method.parameters().size();
                final var previousArity = methodArity.putIfAbsent(name, arity);
                if (previousArity != null && previousArity != arity) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_CONTRACT_MEMBER,
                            method.name(),
                            "Receiver-context variants of inherited contract method '" + name
                                    + "' must have the same parameter count."));
                }
            }
            for (final var property : applied.declaration().properties()) {
                final var type = TypeSubstitution.substitute(property.type(), applied.substitutions());
                final var previous = properties.putIfAbsent(property.name().lexeme(), type);
                if (previous != null && !previous.equals(type)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_CONTRACT_MEMBER,
                            property.name(),
                            "Incompatible inherited contract property '"
                                    + property.name().lexeme() + "'."));
                }
            }
        }

        final var inheritedMethods = ContractComposition.closure(context, rootUse).stream()
                .skip(1)
                .flatMap(applied -> applied.declaration().methods().stream()
                        .map(method -> Map.entry(method, applied.substitutions())))
                .toList();
        for (final var declared : contract.methods()) {
            final var declaredContext = declared.typeDescriptor().receiverContext();
            final var inheritedDeclarations = inheritedMethods.stream()
                    .filter(entry -> entry.getKey()
                            .name()
                            .lexeme()
                            .equals(declared.name().lexeme()))
                    .toList();
            for (final var inherited : inheritedDeclarations) {
                final var inheritedType = (FunctionDescriptor)
                        TypeSubstitution.substitute(inherited.getKey().typeDescriptor(), inherited.getValue());
                final var inheritedContext = inheritedType.receiverContext();
                if (inheritedContext != declaredContext) {
                    if (inherited.getKey().parameters().size()
                            != declared.parameters().size()) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INVALID_CONTRACT_MEMBER,
                                declared.name(),
                                "Receiver-context variants of '"
                                        + declared.name().lexeme() + "' must have the same parameter count."));
                    }
                    continue;
                }
                if (!covariantReturn(context, inheritedType, declared.typeDescriptor())) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_CONTRACT_MEMBER,
                            declared.name(),
                            "Redeclared method '" + declared.name().lexeme()
                                    + "' returns '"
                                    + TypeFormatter.format(
                                            declared.typeDescriptor().returnType())
                                    + "', which is not a subtype of inherited return '"
                                    + TypeFormatter.format(inheritedType.returnType()) + "'."));
                } else if (declared.isMutating() != inherited.getKey().isMutating()
                        || !compatibleMethodSignatures(
                                context,
                                inheritedType,
                                inherited.getKey().variadic(),
                                declared.typeDescriptor(),
                                declared.variadic())) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_CONTRACT_MEMBER,
                            declared.name(),
                            "A redeclared contract method must preserve its inherited signature."));
                }
            }
        }
        for (final var declared : contract.properties()) {
            if (methods.containsKey(declared.name().lexeme())) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_CONTRACT_MEMBER,
                        declared.name(),
                        "A contract property conflicts with an inherited or declared method."));
            }
            final var inheritedType = properties.get(declared.name().lexeme());
            if (inheritedType != null && !inheritedType.equals(declared.type())) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_CONTRACT_MEMBER,
                        declared.name(),
                        "A redeclared contract property must preserve its inherited type."));
            }
        }
    }

    private static String familyKey(final String name, final ReceiverContext context) {
        return name + "#" + context.name();
    }

    /// A redeclaration may narrow the return type but may not widen it or change any parameter.
    private static boolean covariantReturn(
            final ResolutionContext context, final FunctionDescriptor inherited, final FunctionDescriptor declared) {
        if (inherited.typeParameters().size() != declared.typeParameters().size()) return false;
        final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        for (int index = 0; index < inherited.typeParameters().size(); index++) {
            substitutions.put(
                    inherited.typeParameters().get(index),
                    declared.typeParameters().get(index));
        }
        return context.typeCompatibility.canAssign(
                TypeSubstitution.substitute(inherited.returnType(), substitutions), declared.returnType());
    }

    private static boolean canReachContract(
            final ResolutionContext context, final String from, final String target, final Set<String> visited) {
        if (from.equals(target)) return true;
        if (!visited.add(from)) return false;
        final var contract = context.contracts.get(from);
        return contract != null
                && contract.requiredContracts().stream()
                        .anyMatch(required ->
                                canReachContract(context, required.name().lexeme(), target, visited));
    }

    private static void validateSealedContract(final ResolutionContext context, final Stmt.ContractDecl contract) {
        if (!contract.isSealed()) {
            if (!contract.permittedClasses().isEmpty()) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_SEALED_CONTRACT_DECLARATION,
                        contract.name(),
                        "Only sealed contracts may declare permitted classes."));
            }
            return;
        }
        if (contract.permittedClasses().isEmpty()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_SEALED_CONTRACT_DECLARATION,
                    contract.name(),
                    "A sealed contract must declare at least one permitted class."));
        }

        final var permittedNames = new HashSet<String>();
        for (final var permitted : contract.permittedClasses()) {
            final var className = permitted.name().lexeme();
            if (!permittedNames.add(className)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_SEALED_CONTRACT_DECLARATION,
                        permitted.name(),
                        "Duplicate permitted class."));
            }
            final var implementation = context.classes.get(className);
            if (implementation == null) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_SEALED_CONTRACT_DECLARATION,
                        permitted.name(),
                        "Unknown permitted class."));
            }
            if (!packageOf(className).equals(packageOf(contract.name().lexeme()))) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_SEALED_CONTRACT_DECLARATION,
                        permitted.name(),
                        "A permitted class must be in the sealed contract's package."));
            }
            if (contract.isPublic() && !implementation.isPublic()) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_SEALED_CONTRACT_DECLARATION,
                        permitted.name(),
                        "A public sealed contract can only permit public classes."));
            }
            if (implementation.typeParameters().size()
                            < contract.typeParameters().size()
                    || permitted.typeArguments().size()
                            != contract.typeParameters().size()) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_SEALED_CONTRACT_DECLARATION,
                        permitted.name(),
                        "A permitted class must use the sealed contract's type parameters in order."));
            }
            for (int i = 0; i < contract.typeParameters().size(); i++) {
                if (!permitted
                        .typeArguments()
                        .get(i)
                        .equals(contract.typeParameters().get(i))) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_SEALED_CONTRACT_DECLARATION,
                            permitted.name(),
                            "A permitted class must use the sealed contract's type parameters in order."));
                }
            }
            final var conformance = implementation.contractUses().stream()
                    .filter(use -> use.name().lexeme().equals(contract.name().lexeme()))
                    .findFirst()
                    .orElse(null);
            if (conformance == null
                    || conformance.typeArguments().size()
                            != contract.typeParameters().size()) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_SEALED_CONTRACT_DECLARATION,
                        permitted.name(),
                        "A permitted class must directly conform to the sealed contract."));
            }
            for (int i = 0; i < conformance.typeArguments().size(); i++) {
                if (!conformance
                        .typeArguments()
                        .get(i)
                        .equals(implementation.typeParameters().get(i))) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_SEALED_CONTRACT_DECLARATION,
                            permitted.name(),
                            "A permitted class must conform using its type parameters in order."));
                }
            }
        }
    }

    private static void resolveContractMethod(
            final ResolutionContext context, final Stmt.ContractDecl owner, final Stmt.ContractMethod method) {
        final var enclosingEffects = method.isDefault() ? RaisedEffectFlow.beginCallable(context) : null;
        final var methodType = owner.higherKinded() && method.isDefault()
                ? HktDefaultSupport.effectiveMethodType(context.contracts, owner, method)
                : method.typeDescriptor();
        final var previousTypeSubstitutions = context.activeTypeSubstitutions;
        context.activeTypeSubstitutions = owner.higherKinded() && method.isDefault()
                ? HktDefaultSupport.ownerParameterSubstitutions(context.contracts, owner)
                : Map.of();
        final var ownerType = ContractSelf.contractType(owner);
        beginScope(context);
        context.frame.expectedReturnTypes.push(ContractSelf.result(methodType.returnType(), ownerType));
        final var enclosingFlow = context.frame.flowState;
        final var enclosingLoopDepth = context.frame.loopDepth;
        final var enclosingScopedReceiverOrigin = context.frame.scopedReceiverOrigin;
        final var enclosingScopedReturnAllowed = context.frame.scopedReturnAllowed;
        final var enclosingContractDefault = context.frame.resolvingContractDefault;
        final var enclosingContractDefaultOwner = context.frame.resolvingContractDefaultOwner;
        context.frame.flowState = new FlowState();
        context.frame.loopDepth = 0;
        if (method.isDefault()) {
            context.frame.resolvingContractDefault = method;
            context.frame.resolvingContractDefaultOwner = owner;
            context.contractDefaultDependencies.computeIfAbsent(method, _ -> new LinkedHashSet<>());
        }
        final var thisToken =
                new Token(TokenType.THIS, "this", null, method.name().span());
        if (!owner.higherKinded()) {
            final var thisType = method.isMutating() ? new ReferenceDescriptor(ownerType) : ownerType;
            declare(context, SYNTHETIC_VAR, thisToken, thisType, BindingMutability.IMMUTABLE);
            define(context, thisToken);
            context.frame.receiverScopes.push(new FunctionResolutionFrame.ReceiverScope(thisType, thisToken));
        }
        for (int i = 0; i < method.parameters().size(); i++) {
            final var parameter = method.parameters().get(i);
            if (i < Stmt.fixedArity(method.parameters(), method.variadic())
                    && !method.defaultValues().isEmpty()
                    && i >= method.minimumArity()) {
                final var defaultValue = method.defaultValues().get(i - method.minimumArity());
                final var expected = methodType.parameters().get(i);
                final var resolvedDefault = MemberInteropResolver.resolveArgument(context, defaultValue, expected);
                ensureAssignable(context, expected, resolvedDefault, method.name());
            }
            declare(context, SYNTHETIC_VAR, parameter, methodType.parameters().get(i), BindingMutability.IMMUTABLE);
            define(context, parameter);
        }
        if (methodType.scopedReceiver() && !owner.higherKinded()) {
            context.frame.scopedReceiverOrigin =
                    context.scopedFlow.bindReceiver(thisToken, method.name().lexeme());
        }
        if (methodType.borrowReceiver()) {
            context.affinityFlow.bindBorrowedParameter(thisToken);
        } else if (methodType.onceReceiver()) {
            context.affinityFlow.bindReceiver(thisToken);
        }
        context.frame.scopedReturnAllowed = methodType.scopedResult();
        context.frame.onceReturnAllowed = methodType.onceResult();
        try {
            if (method.isDefault()) {
                resolveStmts(context, method.body());
                final var resolvedReturn = ensureReturns(
                        context, method.name(), ContractSelf.result(methodType.returnType(), ownerType), method.body());
                ensureReturnsOnAllPaths(context, method.name(), resolvedReturn);
                RaisedEffectFlow.verifyCallable(context, methodType.raisedEffects(), method.name());
            }
        } finally {
            if (!owner.higherKinded()) context.frame.receiverScopes.pop();
            context.frame.expectedReturnTypes.pop();
            endScope(context);
            context.frame.loopDepth = enclosingLoopDepth;
            context.frame.flowState = enclosingFlow;
            context.frame.scopedReceiverOrigin = enclosingScopedReceiverOrigin;
            context.frame.scopedReturnAllowed = enclosingScopedReturnAllowed;
            context.frame.resolvingContractDefault = enclosingContractDefault;
            context.frame.resolvingContractDefaultOwner = enclosingContractDefaultOwner;
            context.activeTypeSubstitutions = previousTypeSubstitutions;
            if (enclosingEffects != null) RaisedEffectFlow.endCallable(context, enclosingEffects);
        }
    }

    private static void validateContractUse(final ResolutionContext context, final Stmt.ContractUse use) {
        final TypeDescriptor appliedType = use.typeArguments().isEmpty()
                ? TypeDescriptor.ofName(use.name().lexeme())
                : TypeDescriptor.genericOf(TypeDescriptor.ofName(use.name().lexeme()), use.typeArguments());
        TypeResolver.validateType(context, appliedType, use.name());
    }

    static void resolveClass(final ResolutionContext context, final Stmt.ClassDecl declaration) {
        rejectReifiedTypeParameters(context, declaration.typeParameters(), declaration.name());
        for (final var parameter : declaration.typeParameters()) {
            Resolver.attemptMember(
                    context, () -> TypeResolver.validateTypeParameterBound(context, parameter, declaration.name()));
        }
        Resolver.attemptMember(context, () -> AdmittedContainerRules.validateClass(context, declaration));
        final var fieldNames = new HashSet<String>();
        final var invalidFields = Collections.newSetFromMap(new IdentityHashMap<Stmt.Field, Boolean>());
        for (final var field : declaration.fields()) {
            if (!Resolver.attemptMember(context, () -> {
                if (!fieldNames.add(field.name().lexeme())) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME, field.name(), "Duplicate class member."));
                }
                TypeResolver.validateType(context, field.type(), field.name());
                rejectQualifiedStoredType(context, field.type(), field.name());
            })) invalidFields.add(field);
        }

        final var invalidNamedConstructors =
                Collections.newSetFromMap(new IdentityHashMap<Stmt.NamedConstructor, Boolean>());
        for (final var constructor : declaration.namedConstructors()) {
            if (!Resolver.attemptMember(context, () -> {
                if (declaration.namedConstructors().stream()
                        .anyMatch(existing -> existing != constructor
                                && existing.name()
                                        .lexeme()
                                        .equals(constructor.name().lexeme()))) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME,
                            constructor.name(),
                            "Duplicate class constructor name."));
                }
                TypeResolver.validateFunctionTypes(context, constructor.typeDescriptor(), constructor.name());
                TypeResolver.validateTypeParameterBounds(context, constructor.typeDescriptor(), constructor.name());
                validateConstructorRelativeSources(
                        context,
                        declaration,
                        constructor.name(),
                        constructor.typeDescriptor().parameters());
            })) invalidNamedConstructors.add(constructor);
        }
        if (declaration.scopedConstructors()) {
            Resolver.attemptMember(context, () -> validateScopedClassGuarantee(context, declaration));
        }
        if (declaration.constructor() != null
                && !(declaration.scopedConstructors()
                        && declaration.constructor().implicit())) {
            Resolver.attemptMember(
                    context,
                    () -> validateConstructorRelativeSources(
                            context,
                            declaration,
                            declaration.constructor().name(),
                            declaration.canonicalConstructorTypes()));
        }
        Resolver.attemptMember(context, () -> validateLiteralSuffixes(context, declaration));

        final var invalidProperties = Collections.newSetFromMap(new IdentityHashMap<Stmt.Property, Boolean>());
        for (final var property : declaration.properties()) {
            if (!Resolver.attemptMember(context, () -> {
                if (!fieldNames.add(property.name().lexeme())) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME,
                            property.name(),
                            "Duplicate class member."));
                }
                TypeResolver.validateType(context, property.type(), property.name());
                rejectQualifiedStoredType(context, property.type(), property.name());
                if (property.isMutating() && property.setterBody() == null && property.isCustom()) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_DECLARATION_OR_PROGRAM_STRUCTURE,
                            property.name(),
                            "A writable custom property requires a setter."));
                }
            })) invalidProperties.add(property);
        }
        final var methodFamilies = new LinkedHashMap<String, List<Stmt.Method>>();
        final var invalidMethods = Collections.newSetFromMap(new IdentityHashMap<Stmt.Method, Boolean>());
        for (final var method : declaration.methods()) {
            if (!Resolver.attemptMember(context, () -> {
                final var family = methodFamilies.computeIfAbsent(method.name().lexeme(), _ -> new ArrayList<>());
                final var contextKey = method.typeDescriptor().receiverContext();
                final var sameContext = family.stream()
                        .anyMatch(existing -> existing.typeDescriptor().receiverContext() == contextKey);
                if (fieldNames.contains(method.name().lexeme()) || sameContext) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME, method.name(), "Duplicate class member."));
                } else if (!family.isEmpty()
                        && !declarationUsesContractVariant(
                                context, declaration, method.name().lexeme(), contextKey)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME,
                            method.name(),
                            "Same-name receiver-context members on a class are allowed only when they "
                                    + "satisfy contract variants; '"
                                    + method.name().lexeme()
                                    + "' has no matching contract variant."));
                }
                family.add(method);
                TypeResolver.validateFunctionTypes(context, method.typeDescriptor(), method.name());
                TypeResolver.validateTypeParameterBounds(context, method.typeDescriptor(), method.name());
            })) invalidMethods.add(method);
        }
        final var staticNames = new HashSet<String>();
        final var methodNames = new HashSet<String>();
        for (final var method : declaration.methods()) {
            methodNames.add(method.name().lexeme());
        }
        final var invalidStaticFunctions = Collections.newSetFromMap(new IdentityHashMap<Stmt.Function, Boolean>());
        for (final var function : declaration.staticFunctions()) {
            if (!Resolver.attemptMember(context, () -> {
                final var name = function.name().lexeme();
                final var instanceMember = fieldNames.contains(name)
                        || methodNames.contains(name)
                        || declaration.constructor() != null
                                && declaration.constructor().name().lexeme().equals(name)
                        || declaration.namedConstructors().stream()
                                .anyMatch(constructor ->
                                        constructor.name().lexeme().equals(name))
                        || declaration.patterns().stream()
                                .anyMatch(pattern -> pattern.name().lexeme().equals(name));
                if (instanceMember || !staticNames.add(name)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME,
                            function.name(),
                            "Static function '" + name + "' conflicts with another class member of the same name."));
                }
                TypeResolver.validateFunctionTypes(context, function.typeDescriptor(), function.name());
                TypeResolver.validateTypeParameterBounds(context, function.typeDescriptor(), function.name());
                for (final var extensions : context.extensionMethods.values()) {
                    if (extensions.stream()
                            .anyMatch(extension -> extension.name().lexeme().equals(name)
                                    && extensionTargets(
                                            extension, declaration.name().lexeme()))) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME,
                                function.name(),
                                "Static function '" + name + "' conflicts with an applicable extension member."));
                        break;
                    }
                }
            })) invalidStaticFunctions.add(function);
        }
        final var patternNames = new HashSet<String>();
        final var invalidPatterns = Collections.newSetFromMap(new IdentityHashMap<Stmt.Pattern, Boolean>());
        for (final var pattern : declaration.patterns()) {
            if (!Resolver.attemptMember(context, () -> {
                if (!patternNames.add(pattern.name().lexeme())) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME,
                            pattern.name(),
                            "Duplicate class pattern name."));
                }
                if (declaration.properties().stream()
                        .anyMatch(property ->
                                property.name().lexeme().equals(pattern.name().lexeme()))) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME,
                            pattern.name(),
                            "A class pattern cannot have the same name as a property."));
                }
                final var outputNames = new HashSet<String>();
                for (final var output : pattern.outputs()) {
                    if (!outputNames.add(output.name().lexeme())) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME,
                                output.name(),
                                "Duplicate pattern output name."));
                    }
                    TypeResolver.validateType(context, output.type(), output.name());
                }
            })) invalidPatterns.add(pattern);
        }

        final var contractNames = new HashSet<String>();
        final var invalidContractUses = Collections.newSetFromMap(new IdentityHashMap<Stmt.ContractUse, Boolean>());
        for (final var contractUse : declaration.contractUses()) {
            if (!Resolver.attemptMember(context, () -> {
                final var contractName = contractUse.name();
                if (!contractNames.add(contractName.lexeme())) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME,
                            contractName,
                            "Duplicate contract conformance."));
                }
                final var contract = context.contracts.get(contractName.lexeme());
                if (contract == null) {
                    context.diagnostics.abort(
                            new ResolutionError(DiagnosticCatalog.NAME_NOT_FOUND, contractName, "Unknown contract."));
                }
                ensureTypeAccessible(context, contractName.lexeme(), contractName, contract.isPublic());
                if (contract.typeParameters().size()
                        != contractUse.typeArguments().size()) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                            contractName,
                            "Expected " + contract.typeParameters().size() + " contract type arguments, found "
                                    + contractUse.typeArguments().size() + "."));
                }
                validateContractUse(context, contractUse);
                if (!declaration.name().lexeme().startsWith("$zeron$anonymous$")
                        && !declaration.typeParameters().isEmpty()) {
                    validateAdmissibilityConformance(context, contract, contractUse);
                }
                if (contract.isSealed()
                        && contract.permittedClasses().stream()
                                .noneMatch(permitted -> permitted
                                        .name()
                                        .lexeme()
                                        .equals(declaration.name().lexeme()))) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_SEALED_CONTRACT_DECLARATION,
                            contractName,
                            "Class is not listed in the sealed contract's permits clause."));
                }
            })) invalidContractUses.add(contractUse);
        }
        Resolver.attemptMember(context, () -> validateHigherKindedConformances(context, declaration, contractNames));
        Resolver.attemptMember(context, () -> VariancePositionValidator.validate(context, declaration));

        final var previousClass = context.frame.currentClassName;
        final var previousInitializerFields = context.frame.initializerVisibleFields;
        final var previousDataInitializerOwner = context.frame.dataInitializerOwner;
        final var previousWritableFields = context.frame.dataInitializerWritableFields;
        context.frame.currentClassName = declaration.name().lexeme();
        try {
            final var dataComponents = declaration.dataComponentFields();
            if (declaration.dataClass()) {
                Resolver.attemptMember(
                        context, () -> resolveDataClassDirectInitializers(context, declaration, dataComponents));
            } else {
                for (int fieldIndex = 0; fieldIndex < declaration.fields().size(); fieldIndex++) {
                    final var field = declaration.fields().get(fieldIndex);
                    if (field.initializer() == null || invalidFields.contains(field)) continue;
                    final var currentFieldIndex = fieldIndex;
                    final var earlierFields = new ArrayList<Stmt.Field>(dataComponents);
                    earlierFields.addAll(declaration.fields().subList(0, currentFieldIndex));
                    Resolver.attemptMember(
                            context, () -> resolveFieldInitializer(context, declaration, field, earlierFields));
                }
            }
            for (final var property : declaration.properties()) {
                if (invalidProperties.contains(property)) continue;
                Resolver.attemptMember(context, () -> {
                    if (declaration.dataClass()
                            && !property.isCustom()
                            && !declaration.isDataComponent(property.name().lexeme())) {
                        context.diagnostics.abort(
                                new ResolutionError(
                                        DiagnosticCatalog.INVALID_DECLARATION_OR_PROGRAM_STRUCTURE,
                                        property.name(),
                                        "Data classes support auxiliary fields and computed properties, not stored properties."));
                    }
                    if (property.initializer() != null && !declaration.dataClass()) {
                        final var earlierFields = new ArrayList<Stmt.Field>(dataComponents);
                        earlierFields.addAll(declaration.fields());
                        resolveFieldInitializer(
                                context,
                                declaration,
                                new Stmt.Field(property.name(), property.type(), property.initializer()),
                                earlierFields);
                    }
                    if (property.isCustom()) resolvePropertyAccessors(context, declaration, property);
                });
            }
            Resolver.attemptMember(context, () -> resolveDataClassInitializerBlocks(context, declaration));
            for (final var method : declaration.methods()) {
                if (invalidMethods.contains(method)) continue;
                Resolver.attemptMember(context, () -> resolveMethod(context, declaration, method));
            }
            for (final var pattern : declaration.patterns()) {
                if (invalidPatterns.contains(pattern)) continue;
                Resolver.attemptMember(context, () -> resolvePattern(context, declaration, pattern));
            }
            for (final var constructor : declaration.namedConstructors()) {
                if (invalidNamedConstructors.contains(constructor)) continue;
                Resolver.attemptMember(context, () -> resolveNamedConstructor(context, declaration, constructor));
            }
            for (final var contractUse : declaration.contractUses()) {
                if (invalidContractUses.contains(contractUse)) continue;
                final var contract = context.contracts.get(contractUse.name().lexeme());
                if (contract == null) continue;
                Resolver.attemptMember(
                        context,
                        () -> checkConformance(context, declaration, contractUse, contract, contractUse.name(), true));
            }
        } finally {
            context.frame.currentClassName = previousClass;
            context.frame.initializerVisibleFields = previousInitializerFields;
            context.frame.dataInitializerOwner = previousDataInitializerOwner;
            context.frame.dataInitializerWritableFields = previousWritableFields;
        }
    }

    private static void validateLiteralSuffixes(final ResolutionContext context, final Stmt.ClassDecl declaration) {
        if (declaration.literalSuffixes().isEmpty()) return;
        if (!declaration.typeParameters().isEmpty()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_NUMERIC_LITERAL_SUFFIX,
                    declaration.literalSuffixes().getFirst().name(),
                    "Numeric literal suffixes cannot be declared on generic classes."));
        }
        final var names = new HashSet<String>();
        for (final var suffix : declaration.literalSuffixes()) {
            if (!names.add(suffix.name().lexeme())) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_NUMERIC_LITERAL_SUFFIX,
                        suffix.name(),
                        "Duplicate class numeric literal suffix."));
            }
            if (suffix.name().lexeme().equals("L")) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_NUMERIC_LITERAL_SUFFIX,
                        suffix.name(),
                        "The built-in 'L' suffix is reserved."));
            }
            if (suffix.factories().isEmpty()) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_NUMERIC_LITERAL_SUFFIX,
                        suffix.name(),
                        "A numeric literal suffix must declare at least one factory."));
            }
            final var categories = new HashSet<LiteralSuffixCategory>();
            for (final var factory : suffix.factories()) {
                if (!categories.add(factory.category())) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_NUMERIC_LITERAL_SUFFIX,
                            factory.constructorName(),
                            "A numeric literal suffix can declare only one factory per category."));
                }
                final var constructor = declaration.namedConstructors().stream()
                        .filter(candidate -> candidate
                                .name()
                                .lexeme()
                                .equals(factory.constructorName().lexeme()))
                        .findFirst()
                        .orElse(null);
                if (constructor == null || !constructor.isPublic()) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_NUMERIC_LITERAL_SUFFIX,
                            factory.constructorName(),
                            "A numeric literal suffix factory must be a public named constructor."));
                }
                final var parameters = constructor.typeDescriptor().parameters();
                if (parameters.size() != 1) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_NUMERIC_LITERAL_SUFFIX,
                            factory.constructorName(),
                            "A numeric literal suffix factory must accept exactly one argument."));
                }
                final var parameterType = parameters.getFirst();
                // An omitted input form keeps the shipped scalar meaning of the parameter type.
                final var input = factory.input() != null
                        ? factory.input()
                        : parameterType instanceof StringDescriptor
                                ? LiteralSuffixInput.TEXT
                                : parameterType instanceof IntDescriptor
                                        ? LiteralSuffixInput.INT32
                                        : parameterType instanceof LongDescriptor
                                                ? LiteralSuffixInput.INT64
                                                : parameterType instanceof FloatDescriptor
                                                        ? LiteralSuffixInput.FLOAT64
                                                        : LiteralSuffixInput.EXACT;
                final var carrier = factory.category() == LiteralSuffixCategory.INTEGER
                        ? "zeron.numeric.Integer"
                        : "zeron.numeric.Rational";
                final var accepted = switch (input) {
                    case TEXT -> parameterType instanceof StringDescriptor;
                    case INT32 -> parameterType instanceof IntDescriptor;
                    case INT64 -> parameterType instanceof LongDescriptor;
                    case FLOAT64 -> parameterType instanceof FloatDescriptor;
                    case EXACT ->
                        carrier.equals(parameterType.name())
                                || simpleName(carrier).equals(parameterType.name());
                };
                if (!accepted) {
                    final var expected = switch (input) {
                        case TEXT -> "String";
                        case INT32 -> "Int";
                        case INT64 -> "Long";
                        case FLOAT64 -> "Float";
                        case EXACT -> simpleName(carrier);
                    };
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_NUMERIC_LITERAL_SUFFIX,
                            factory.constructorName(),
                            "This numeric literal suffix factory must accept " + expected + "."));
                }
            }
        }
    }

    private static void validateHigherKindedConformances(
            final ResolutionContext context, final Stmt.ClassDecl declaration, final Set<String> contractNames) {
        final var declared = new LinkedHashMap<TypeDescriptor, Stmt.ContractUse>();
        for (final var use : declaration.higherKindedContractUses()) {
            final var contract = context.contracts.get(use.name().lexeme());
            if (!contractNames.add(use.name().lexeme())) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME,
                        use.name(),
                        "Duplicate contract conformance."));
            }
            if (contract == null || !contract.higherKinded()) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_WITNESS_DECLARATION,
                        use.name(),
                        "Constructor-level conformance requires an HKT contract."));
            }
            ensureTypeAccessible(context, use.name().lexeme(), use.name(), contract.isPublic());
            if (contract.typeParameters().size() != 1
                    || use.typeArguments().size() != 1
                    || !(use.typeArguments().getFirst() instanceof TypeConstructorDescriptor constructor)
                    || !constructor.baseType().name().equals(declaration.name().lexeme())
                    || constructor.arguments().size()
                            != declaration.typeParameters().size()) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_WITNESS_DECLARATION,
                        use.name(),
                        "A class HKT conformance must use its own constructor pattern."));
            }
            final var conformanceType =
                    TypeDescriptor.genericOf(TypeDescriptor.ofName(use.name().lexeme()), use.typeArguments());
            TypeResolver.validateType(context, conformanceType, use.name());
            if (declared.putIfAbsent(conformanceType, use) != null) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME,
                        use.name(),
                        "Duplicate constructor-level contract conformance."));
            }
        }

        final var firstOrder = new HashSet<TypeDescriptor>();
        for (final var use : declaration.contractUses()) {
            firstOrder.add(
                    use.typeArguments().isEmpty()
                            ? TypeDescriptor.ofName(use.name().lexeme())
                            : TypeDescriptor.genericOf(
                                    TypeDescriptor.ofName(use.name().lexeme()), use.typeArguments()));
        }

        final var implemented = new HashSet<TypeDescriptor>();
        for (final var witness : declaration.higherKindedImplementations()) {
            final var contractType = witness.contractType();
            final var contract = context.contracts.get(contractType.name());
            if (contract == null || contract.higherKinded()
                    ? !declared.containsKey(contractType)
                    : !firstOrder.contains(contractType)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INCOMPLETE_CONTRACT_IMPLEMENTATION,
                        witness.name(),
                        "An implementation block must match a class-header conformance."));
            }
            if (!implemented.add(contractType)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME,
                        witness.name(),
                        "Duplicate implementation block."));
            }
            if (contract != null && !contract.higherKinded()) {
                for (final var method : witness.methods()) {
                    if (!method.isStatic()) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INCOMPLETE_CONTRACT_IMPLEMENTATION,
                                method.requirementName(),
                                "A first-order contract implementation block may contain only 'static fn' entries."));
                    }
                }
            }
        }
    }

    private static void resolveDataClassDirectInitializers(
            final ResolutionContext context, final Stmt.ClassDecl declaration, final List<Stmt.Field> componentFields) {
        final var fields = declaration.fields().stream()
                .collect(java.util.stream.Collectors.toMap(field -> field.name().lexeme(), field -> field));
        final var properties = declaration.properties().stream()
                .collect(java.util.stream.Collectors.toMap(
                        property -> property.name().lexeme(), property -> property));
        final var visibleFields = new ArrayList<>(componentFields);
        for (final var member : declaration.storedStateOrder()) {
            final var name = member.lexeme();
            if (declaration.isDataComponent(name)) continue;
            final var field = fields.get(name);
            if (field != null) {
                if (field.initializer() != null) {
                    resolveFieldInitializer(context, declaration, field, visibleFields);
                    visibleFields.add(field);
                }
                continue;
            }
            final var property = properties.get(name);
            if (property != null && property.initializer() != null) {
                final var initializedProperty =
                        new Stmt.Field(property.name(), property.type(), property.initializer());
                resolveFieldInitializer(context, declaration, initializedProperty, visibleFields);
                visibleFields.add(initializedProperty);
            }
        }
    }

    private static void resolvePattern(
            final ResolutionContext context, final Stmt.ClassDecl owner, final Stmt.Pattern pattern) {
        final var enclosingEffects = RaisedEffectFlow.beginCallable(context);
        final var enclosingFlow = context.frame.flowState;
        final var previousOwner = context.frame.currentMethodOwner;
        final var previousPattern = context.frame.resolvingPattern;
        final var previousPatternOutputs = context.frame.patternOutputNames;
        context.frame.currentMethodOwner = owner;
        context.frame.resolvingPattern = true;
        context.frame.patternOutputNames = pattern.outputs().stream()
                .map(output -> output.name().lexeme())
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        context.frame.flowState = new FlowState();
        beginScope(context);
        final TypeDescriptor ownerType = TypeResolver.classType(context, owner);
        final var thisToken =
                new Token(TokenType.THIS, "this", null, pattern.name().span());
        declare(context, SYNTHETIC_VAR, thisToken, ownerType, BindingMutability.IMMUTABLE);
        define(context, thisToken);
        context.frame.receiverScopes.push(new FunctionResolutionFrame.ReceiverScope(ownerType, thisToken));
        try {
            if (pattern.condition() != null) {
                final var conditionType = ExpressionFlowResolver.resolveExpression(context, pattern.condition());
                ensureAssignable(context, TypeDescriptor.ofBoolean(), conditionType, pattern.name());
            }
            for (final var output : pattern.outputs()) {
                declare(context, SYNTHETIC_VAR, output.name(), output.type(), BindingMutability.REASSIGNABLE);
            }
            context.statementResolver.resolveStatements(pattern.body());
            if (context.frame.flowState.isReachable()) {
                for (final var output : pattern.outputs()) {
                    final var writes = context.frame.flowState.writeCount(
                            context.symbols.getSymbol(output.name()).name());
                    if (writes != 1) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INVALID_PATTERN_OUTPUT_ASSIGNMENT,
                                output.name(),
                                writes == 0
                                        ? "Pattern output must be assigned on every completing path."
                                        : "Pattern output must be assigned exactly once on every completing path."));
                    }
                }
            }
            RaisedEffectFlow.verifyCallable(context, List.of(), pattern.name());
        } finally {
            context.frame.receiverScopes.pop();
            context.frame.resolvingPattern = previousPattern;
            context.frame.patternOutputNames = previousPatternOutputs;
            context.frame.currentMethodOwner = previousOwner;
            context.frame.flowState = enclosingFlow;
            endScope(context);
            RaisedEffectFlow.endCallable(context, enclosingEffects);
        }
    }

    private static void resolveFieldInitializer(
            final ResolutionContext context,
            final Stmt.ClassDecl owner,
            final Stmt.Field field,
            final List<Stmt.Field> earlierFields) {
        if (!owner.dataClass()) {
            validateFieldInitializer(context, field.initializer(), earlierFields, field.name());
        }
        final var previousMethodOwner = context.frame.currentMethodOwner;
        final var previousInitializerFields = context.frame.initializerVisibleFields;
        final var previousFlow = context.frame.flowState;
        final var enclosingEffects = RaisedEffectFlow.beginCallable(context);
        context.frame.currentMethodOwner = owner;
        context.frame.initializerVisibleFields = List.copyOf(earlierFields);
        context.frame.flowState = new FlowState();
        beginScope(context);
        final var thisToken =
                new Token(TokenType.THIS, "this", null, field.name().span());
        declare(context, SYNTHETIC_VAR, thisToken, TypeResolver.classType(context, owner), BindingMutability.IMMUTABLE);
        define(context, thisToken);
        context.frame.receiverScopes.push(
                new FunctionResolutionFrame.ReceiverScope(TypeResolver.classType(context, owner), thisToken));
        try {
            final var initializerType = ExpressionFlowResolver.resolveExpression(context, field.initializer());
            ensureAssignable(context, field.type(), initializerType, field.name());
            RaisedEffectFlow.verifyCallable(context, List.of(), field.name());
        } finally {
            context.frame.receiverScopes.pop();
            endScope(context);
            context.frame.currentMethodOwner = previousMethodOwner;
            context.frame.initializerVisibleFields = previousInitializerFields;
            context.frame.flowState = previousFlow;
            RaisedEffectFlow.endCallable(context, enclosingEffects);
        }
    }

    private static void resolveDataClassInitializerBlocks(
            final ResolutionContext context, final Stmt.ClassDecl declaration) {
        if (!declaration.dataClass()) return;
        final var initializedFields = new HashSet<String>();
        declaration
                .dataComponents()
                .forEach(component -> initializedFields.add(component.name().lexeme()));
        declaration.fields().stream()
                .filter(field -> field.initializer() != null)
                .map(field -> field.name().lexeme())
                .forEach(initializedFields::add);
        for (final var block : declaration.initializerBlocks()) {
            final var writableFields = new LinkedHashMap<String, Stmt.Field>();
            declaration.fields().stream()
                    .filter(field -> field.initializer() == null
                            && !initializedFields.contains(field.name().lexeme()))
                    .forEach(field -> writableFields.put(field.name().lexeme(), field));
            final var visibleFields = new ArrayList<Stmt.Field>(declaration.dataComponentFields());
            declaration.fields().stream()
                    .filter(field -> initializedFields.contains(field.name().lexeme()))
                    .forEach(visibleFields::add);
            final var previousOwner = context.frame.currentMethodOwner;
            final var previousVisibleFields = context.frame.initializerVisibleFields;
            final var previousDataOwner = context.frame.dataInitializerOwner;
            final var previousWritableFields = context.frame.dataInitializerWritableFields;
            final var previousFlow = context.frame.flowState;
            final var enclosingEffects = RaisedEffectFlow.beginCallable(context);
            context.frame.currentMethodOwner = declaration;
            context.frame.initializerVisibleFields = List.copyOf(visibleFields);
            context.frame.dataInitializerOwner = declaration;
            context.frame.dataInitializerWritableFields = Map.copyOf(writableFields);
            context.frame.flowState = new FlowState();
            beginScope(context);
            final var thisToken =
                    new Token(TokenType.THIS, "this", null, declaration.name().span());
            declare(
                    context,
                    SYNTHETIC_VAR,
                    thisToken,
                    new ReferenceDescriptor(TypeResolver.classType(context, declaration)),
                    BindingMutability.IMMUTABLE);
            define(context, thisToken);
            final var initializerReceiverType = new ReferenceDescriptor(TypeResolver.classType(context, declaration));
            context.frame.receiverScopes.push(
                    new FunctionResolutionFrame.ReceiverScope(initializerReceiverType, thisToken));
            try {
                context.statementResolver.resolveStatements(block.body());
                if (context.frame.flowState.isReachable()) {
                    for (final var field : writableFields.values()) {
                        final var writes = context.frame.flowState.writeCount(field.name());
                        if (writes > 0) {
                            if (writes != 1) {
                                context.diagnostics.abort(new ResolutionError(
                                        DiagnosticCatalog.INVALID_INITIALIZER,
                                        field.name(),
                                        "An auxiliary field must be initialized exactly once."));
                            }
                            initializedFields.add(field.name().lexeme());
                        }
                    }
                }
                RaisedEffectFlow.verifyCallable(context, block.raisedEffects(), declaration.name());
            } finally {
                context.frame.receiverScopes.pop();
                endScope(context);
                context.frame.currentMethodOwner = previousOwner;
                context.frame.initializerVisibleFields = previousVisibleFields;
                context.frame.dataInitializerOwner = previousDataOwner;
                context.frame.dataInitializerWritableFields = previousWritableFields;
                context.frame.flowState = previousFlow;
                RaisedEffectFlow.endCallable(context, enclosingEffects);
            }
        }
        for (final var field : declaration.fields()) {
            if (field.initializer() == null
                    && !initializedFields.contains(field.name().lexeme())) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_INITIALIZER,
                        field.name(),
                        "An auxiliary field must be initialized before construction completes."));
            }
        }
    }

    private static void validateFieldInitializer(
            final ResolutionContext context,
            final Expr initializer,
            final List<Stmt.Field> earlierFields,
            final Token where) {
        switch (initializer) {
            case Expr.SuffixedLiteral _ -> {}
            case Expr.Literal _ -> {}
            case Expr.Grouping grouping -> validateFieldInitializer(context, grouping.expression, earlierFields, where);
            case Expr.Unary unary -> validateFieldInitializer(context, unary.right, earlierFields, where);
            case Expr.Binary binary -> {
                validateFieldInitializer(context, binary.left, earlierFields, where);
                validateFieldInitializer(context, binary.right, earlierFields, where);
            }
            case Expr.Logical logical -> {
                validateFieldInitializer(context, logical.left, earlierFields, where);
                validateFieldInitializer(context, logical.right, earlierFields, where);
            }
            case Expr.Variable variable -> {
                if (earlierFields.stream()
                                .noneMatch(
                                        candidate -> candidate.name().lexeme().equals(variable.name.lexeme()))
                        || !variable.explicitFunctionTypeArguments.isEmpty()) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_INITIALIZER,
                            variable.name,
                            "A field initializer may read only fields declared earlier."));
                }
            }
            default ->
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_INITIALIZER,
                        where,
                        "Field initializers currently allow only literals, operators, and reads of earlier fields."));
        }
    }

    /// ZEP-0225: the parameter of the admitted element write, or null for any other method. The
    /// write body may store that parameter into the container's storage.
    private static Token writeParameterOf(final Stmt.ClassDecl owner, final Stmt.Method method) {
        if (!method.isMutating()) return null;
        final var element = owner.typeParameters().stream()
                .filter(parameter -> parameter.admitsScopedArguments())
                .findFirst()
                .orElse(null);
        if (element == null) return null;
        final var descriptor = method.typeDescriptor();
        if (descriptor.arity() != 1
                || !descriptor.parameters().getFirst().equals(element)
                || !descriptor.returnType().equals(TypeDescriptor.ofUnit())) return null;
        return method.parameters().getFirst();
    }

    private static void resolveMethod(
            final ResolutionContext context, final Stmt.ClassDecl owner, final Stmt.Method method) {
        final var enclosingEffects = RaisedEffectFlow.beginCallable(context);
        final var exported = owner.isPublic() && method.isPublic();
        final var typeParameters = method.typeDescriptor().typeParameters();
        context.enterInferableReifiedScope(exported, typeParameters);
        beginScope(context);
        context.frame.expectedReturnTypes.push(method.typeDescriptor().returnType());
        final var enclosingFlow = context.frame.flowState;
        final var enclosingMethodOwner = context.frame.currentMethodOwner;
        final var enclosingMethodName = context.frame.currentMethodName;
        final var enclosingScopedReceiverOrigin = context.frame.scopedReceiverOrigin;
        final var enclosingScopedReturnAllowed = context.frame.scopedReturnAllowed;
        final var enclosingCombinationBodyAllowed = context.frame.combinationBodyAllowed;
        final var enclosingReturnRefinementDeclaration = context.frame.returnRefinementDeclaration;
        final var enclosingReturnRefinement = context.frame.returnRefinement;
        final var enclosingReturnTailExpression = context.frame.returnTailExpression;
        context.frame.currentMethodOwner = owner;
        context.frame.currentMethodName = method.name().lexeme();
        context.frame.flowState = new FlowState();
        final var returnRefinement = ReturnRefinementResolver.info(context, method);
        context.frame.returnRefinementDeclaration = returnRefinement == null ? null : method;
        context.frame.returnRefinement = returnRefinement;
        context.frame.returnTailExpression = null;
        // ZEP-0237 stage 5: a combinator body constructs the combined container from the receiver
        // and its one container argument, so the return check must accept that construction.
        context.frame.combinationBodyAllowed =
                AdmittedContainerRules.isCombinationMember(owner, method.name(), method.typeDescriptor());
        final var thisToken =
                new Token(TokenType.THIS, "this", null, method.name().span());
        final TypeDescriptor ownerType = TypeResolver.classType(context, owner);
        final TypeDescriptor thisType = method.isMutating() ? new ReferenceDescriptor(ownerType) : ownerType;
        declare(context, SYNTHETIC_VAR, thisToken, thisType, BindingMutability.IMMUTABLE);
        define(context, thisToken);
        if (method.typeDescriptor().scopedReceiver()) {
            context.frame.scopedReceiverOrigin =
                    context.scopedFlow.bindReceiver(thisToken, method.name().lexeme());
        }
        if (method.typeDescriptor().borrowReceiver()) {
            context.affinityFlow.bindBorrowedParameter(thisToken);
        } else if (method.typeDescriptor().onceReceiver()) {
            context.affinityFlow.bindReceiver(thisToken);
        }
        context.frame.scopedReturnAllowed = method.typeDescriptor().scopedResult();
        context.frame.onceReturnAllowed = method.typeDescriptor().onceResult();
        context.frame.receiverScopes.push(new FunctionResolutionFrame.ReceiverScope(thisType, thisToken));
        for (final var field : owner.fields()) {
            if (!Stmt.isAnonymousCaptureField(field)) continue;
            final var captureName = new Token(
                    TokenType.IDENTIFIER,
                    Stmt.anonymousCaptureSourceName(field),
                    null,
                    field.name().span());
            declareCapture(context, captureName, field.type());
            define(context, captureName);
        }
        for (int i = 0; i < method.parameters().size(); i++) {
            final var parameter = method.parameters().get(i);
            if (i < Stmt.fixedArity(method.parameters(), method.variadic())
                    && !method.defaultValues().isEmpty()
                    && i >= method.minimumArity()) {
                final var defaultValue = method.defaultValues().get(i - method.minimumArity());
                final var expected = method.typeDescriptor().parameters().get(i);
                final var resolvedDefault = MemberInteropResolver.resolveArgument(context, defaultValue, expected);
                ensureAssignable(context, expected, resolvedDefault, method.name());
            }
            declare(
                    context,
                    SYNTHETIC_VAR,
                    parameter,
                    method.typeDescriptor().parameters().get(i),
                    BindingMutability.IMMUTABLE);
            define(context, parameter);
            final var parameterType = method.typeDescriptor().parameters().get(i);
            if (method.typeDescriptor().isScopedParameter(i) || ContainerQualifiers.isScoped(parameterType)) {
                context.scopedFlow.bindParameter(parameter, parameter.lexeme());
            }
            if (method.typeDescriptor().isBorrowParameter(i)) {
                context.affinityFlow.bindBorrowedParameter(parameter);
            } else if (method.typeDescriptor().isOnceParameter(i) || ContainerQualifiers.isOnce(parameterType)) {
                context.affinityFlow.bindParameter(parameter, parameter.lexeme());
            }
        }
        ParameterRefinementResolver.injectEntryFacts(context, method);
        final var writeParameter = writeParameterOf(owner, method);
        if (writeParameter != null) context.scopedFlow.beginWriteBody(writeParameter);
        try {
            resolveStmts(context, method.body());
            final var resolvedReturn = ensureReturns(
                    context, method.name(), method.typeDescriptor().returnType(), method.body());
            ensureReturnsOnAllPaths(context, method.name(), resolvedReturn);
            RaisedEffectFlow.verifyCallable(context, method.typeDescriptor().raisedEffects(), method.name());
            if ("dispose".equals(method.name().lexeme())) {
                for (final var effect : method.typeDescriptor().raisedEffects()) {
                    if (effect.name().equals("zeron.concurrent.Await")) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INVALID_EFFECT_HANDLER_FORM,
                                method.name(),
                                "A dispose implementation cannot declare Await; cleanup must not "
                                        + "block or suspend. Move the wait outside cleanup."));
                    }
                }
            }
        } finally {
            if (writeParameter != null) context.scopedFlow.endWriteBody();
            context.frame.receiverScopes.pop();
            context.frame.expectedReturnTypes.pop();
            endScope(context);
            context.frame.flowState = enclosingFlow;
            context.frame.currentMethodOwner = enclosingMethodOwner;
            context.frame.currentMethodName = enclosingMethodName;
            context.frame.scopedReceiverOrigin = enclosingScopedReceiverOrigin;
            context.frame.scopedReturnAllowed = enclosingScopedReturnAllowed;
            context.frame.combinationBodyAllowed = enclosingCombinationBodyAllowed;
            context.frame.returnRefinementDeclaration = enclosingReturnRefinementDeclaration;
            context.frame.returnRefinement = enclosingReturnRefinement;
            context.frame.returnTailExpression = enclosingReturnTailExpression;
            context.exitInferableReifiedScope(exported, typeParameters);
            RaisedEffectFlow.endCallable(context, enclosingEffects);
        }
    }

    private static void resolvePropertyAccessors(
            final ResolutionContext context, final Stmt.ClassDecl owner, final Stmt.Property property) {
        if (property.getterBody() != null) {
            final var getterName = new Token(
                    TokenType.IDENTIFIER,
                    Stmt.propertyGetterName(property.name().lexeme()),
                    null,
                    property.name().span());
            final var getterType = TypeDescriptor.functionOf(getterName.lexeme(), property.type());
            resolveMethod(
                    context,
                    owner,
                    new Stmt.Method(
                            getterName, List.of(), getterType, property.isPublic(), false, property.getterBody()));
        }
        if (property.setterBody() != null) {
            final var setterName = new Token(
                    TokenType.IDENTIFIER,
                    Stmt.propertySetterName(property.name().lexeme()),
                    null,
                    property.name().span());
            final var setterType =
                    TypeDescriptor.functionOf(setterName.lexeme(), TypeDescriptor.ofUnit(), property.type());
            resolveMethod(
                    context,
                    owner,
                    new Stmt.Method(
                            setterName,
                            List.of(property.setterParameter()),
                            setterType,
                            property.isPublic(),
                            true,
                            property.setterBody()));
        }
    }

    private static String classGuaranteeLabel(final Stmt.ClassDecl declaration) {
        return declaration.scopedConstructors() && declaration.onceConstructors()
                ? "scoped once class"
                : declaration.scopedConstructors() ? "scoped class" : "once class";
    }

    /// ZEP-0259: a `scoped class` (or `scoped once class`) must declare at least one type
    /// parameter marked `admits scoped` and cannot rely on an implicit canonical constructor.
    private static void validateScopedClassGuarantee(
            final ResolutionContext context, final Stmt.ClassDecl declaration) {
        final var label = classGuaranteeLabel(declaration);
        final var hasAdmittedScoped =
                declaration.typeParameters().stream().anyMatch(TypeParameterDescriptor::admitsScopedArguments);
        if (!hasAdmittedScoped) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_SCOPED_RELATIONSHIP,
                    declaration.name(),
                    "A '" + label + "' must declare at least one type parameter marked 'admits scoped'."));
        }
        if (declaration.constructor() != null && declaration.constructor().implicit()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_SCOPED_RELATIONSHIP,
                    declaration.name(),
                    "A '" + label + "' cannot rely on an implicit canonical constructor; "
                            + "declare explicit constructors with a unique source parameter."));
        }
    }

    private static void validateConstructorRelativeSources(
            final ResolutionContext context,
            final Stmt.ClassDecl declaration,
            final Token where,
            final List<TypeDescriptor> parameters) {
        if (declaration.typeParameters().isEmpty()) return;
        final var resultType = TypeResolver.classType(context, declaration);
        for (final var parameter : declaration.typeParameters()) {
            if (!parameter.admitsScopedArguments() && !parameter.admitsOnceArguments()) continue;
            final var sourceIndex = declaration.scopedConstructors() && parameter.admitsScopedArguments()
                    ? ScopedFlow.relativeSourceIndex(parameters, parameter)
                    : ScopedFlow.constructorSourceIndex(parameters, parameter);
            if ((declaration.dataClass() || declaration.isEffect()) && (sourceIndex >= 0 || sourceIndex == -2)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_SCOPED_RELATIONSHIP,
                        where,
                        declaration.dataClass()
                                ? "Data-class constructors cannot be relative-origin constructors."
                                : "Effect-class constructors cannot be relative-origin constructors."));
                return;
            }
            final var set = java.util.Set.of(parameter);
            if (!TypeSubstitution.containsAnyTypeParameter(resultType, set)) continue;
            if (sourceIndex == -2) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_SCOPED_RELATIONSHIP,
                        where,
                        declaration.scopedConstructors()
                                ? "A '" + classGuaranteeLabel(declaration)
                                        + "' constructor mentions relative type parameter '" + parameter.name()
                                        + "' from more than one parameter; the relationship is ambiguous."
                                : "The constructor result mentions relative type parameter '" + parameter.name()
                                        + "' from more than one parameter; the relationship is ambiguous."));
            } else if (declaration.scopedConstructors() && parameter.admitsScopedArguments() && sourceIndex == -1) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_SCOPED_RELATIONSHIP,
                        where,
                        "A '" + classGuaranteeLabel(declaration)
                                + "' constructor must declare a unique parameter mentioning relative type parameter '"
                                + parameter.name() + "'; source-free construction is not allowed."));
            }
        }
    }

    private static void resolveNamedConstructor(
            final ResolutionContext context,
            final Stmt.ClassDecl declaration,
            final Stmt.NamedConstructor constructor) {
        final var enclosingEffects = RaisedEffectFlow.beginCallable(context);
        beginScope(context);
        final var enclosingFlow = context.frame.flowState;
        final var enclosingLoopDepth = context.frame.loopDepth;
        final var enclosingScopedReturnAllowed = context.frame.scopedReturnAllowed;
        final var enclosingOnceReturnAllowed = context.frame.onceReturnAllowed;
        final var enclosingRelativeReturnParameters = context.frame.relativeReturnParameters;
        final var enclosingFreshOwner = context.frame.constructorFreshnessOwner;
        final var enclosingResolvingConstructor = context.frame.resolvingConstructorBody;
        final var enclosingMethodOwner = context.frame.currentMethodOwner;
        final var enclosingMethodName = context.frame.currentMethodName;
        context.frame.flowState = new FlowState();
        context.frame.loopDepth = 0;
        context.frame.scopedReturnAllowed = false;
        context.frame.onceReturnAllowed = constructor.typeDescriptor().onceResult();
        context.frame.relativeReturnParameters = List.of();
        context.frame.constructorFreshnessOwner =
                constructor.typeDescriptor().onceResult() ? declaration.name().lexeme() : null;
        context.frame.resolvingConstructorBody = true;
        context.frame.currentMethodOwner = declaration;
        context.frame.currentMethodName = constructor.name().lexeme();
        try {
            context.frame.expectedReturnTypes.push(constructor.typeDescriptor().returnType());
            for (int i = 0; i < constructor.parameters().size(); i++) {
                final var parameter = constructor.parameters().get(i);
                final var parameterType =
                        constructor.typeDescriptor().parameters().get(i);
                declare(context, SYNTHETIC_VAR, parameter, parameterType, BindingMutability.IMMUTABLE);
                define(context, parameter);
            }
            final var relativeSources = new ArrayList<Token>();
            final var relativeIndices = new java.util.HashSet<Integer>();
            for (final var parameter : ScopedFlow.relativeConstructorParameters(declaration)) {
                final var sourceIndex = ScopedFlow.constructorSourceIndex(
                        constructor.typeDescriptor().parameters(), parameter);
                if (sourceIndex < 0 || sourceIndex >= constructor.parameters().size()) continue;
                relativeSources.add(constructor.parameters().get(sourceIndex));
                relativeIndices.add(sourceIndex);
                if (parameter.admitsScopedArguments()) context.frame.scopedReturnAllowed = true;
                if (parameter.admitsOnceArguments()) context.frame.onceReturnAllowed = true;
            }
            for (final var entry : relativeIndices) {
                final var parameter = constructor.parameters().get(entry);
                final var parameterType =
                        constructor.typeDescriptor().parameters().get(entry);
                if (constructor.typeDescriptor().isScopedParameter(entry)
                        || ContainerQualifiers.isScoped(parameterType)) {
                    context.scopedFlow.bindParameter(parameter, parameter.lexeme());
                }
                if (!constructor.typeDescriptor().isBorrowParameter(entry)
                        && (constructor.typeDescriptor().isOnceParameter(entry)
                                || ContainerQualifiers.isOnce(parameterType))) {
                    context.affinityFlow.bindParameter(parameter, parameter.lexeme());
                }
            }
            // Explicit parameter qualifiers bind even when the constructor has no relative source.
            for (int i = 0; i < constructor.parameters().size(); i++) {
                if (relativeIndices.contains(i)) continue;
                final var parameter = constructor.parameters().get(i);
                final var parameterType =
                        constructor.typeDescriptor().parameters().get(i);
                if (constructor.typeDescriptor().isScopedParameter(i)
                        || constructor.typeDescriptor().isBorrowParameter(i)
                        || constructor.typeDescriptor().isOnceParameter(i)) {
                    if (constructor.typeDescriptor().isScopedParameter(i)) {
                        context.scopedFlow.bindParameter(parameter, parameter.lexeme());
                    }
                    if (constructor.typeDescriptor().isBorrowParameter(i)) {
                        context.affinityFlow.bindBorrowedParameter(parameter);
                    } else if (constructor.typeDescriptor().isOnceParameter(i)) {
                        context.affinityFlow.bindParameter(parameter, parameter.lexeme());
                    }
                }
            }
            context.frame.relativeReturnParameters = List.copyOf(relativeSources);
            resolveStmts(context, constructor.body());
            if (context.frame.flowState.isReachable()) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INCOMPLETE_NAMED_CONSTRUCTOR,
                        constructor.name(),
                        "Named constructor must return an instance on every normal path."));
            }
            RaisedEffectFlow.verifyCallable(
                    context, constructor.typeDescriptor().raisedEffects(), constructor.name());
        } finally {
            if (!context.frame.expectedReturnTypes.isEmpty()) context.frame.expectedReturnTypes.pop();
            endScope(context);
            context.frame.loopDepth = enclosingLoopDepth;
            context.frame.flowState = enclosingFlow;
            context.frame.scopedReturnAllowed = enclosingScopedReturnAllowed;
            context.frame.onceReturnAllowed = enclosingOnceReturnAllowed;
            context.frame.relativeReturnParameters = enclosingRelativeReturnParameters;
            context.frame.constructorFreshnessOwner = enclosingFreshOwner;
            context.frame.resolvingConstructorBody = enclosingResolvingConstructor;
            context.frame.currentMethodOwner = enclosingMethodOwner;
            context.frame.currentMethodName = enclosingMethodName;
            RaisedEffectFlow.endCallable(context, enclosingEffects);
        }
    }

    private static void checkConformance(
            final ResolutionContext context,
            final Stmt.ClassDecl declaration,
            final Stmt.ContractUse contractUse,
            final Stmt.ContractDecl contract,
            final Token origin,
            final boolean includeStubHelp) {
        final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        for (int i = 0; i < contract.typeParameters().size(); i++) {
            substitutions.put(
                    contract.typeParameters().get(i),
                    contractUse.typeArguments().get(i));
        }
        final var implementationType = ContractSelf.classType(declaration);
        final var supportedVariants = supportedVariants(context, declaration);
        final var methodErrors = new ArrayList<ResolutionError>();
        ResolutionError firstMethodError = null;
        var firstMethodErrorIndex = -1;
        for (final var required : contract.methods()) {
            final var family = !required.isStatic()
                    && isReceiverContextFamily(contract, required.name().lexeme());
            final var requiredType = ContractSelf.method(
                    (FunctionDescriptor) TypeSubstitution.substitute(required.typeDescriptor(), substitutions),
                    implementationType);
            final var supportedNow = supportedVariants.getOrDefault(required, false);
            if (!required.isStatic() && !supportedNow) {
                if (family) continue;
                if (required.isDefault()) {
                    methodErrors.add(new ResolutionError(
                            DiagnosticCatalog.INCOMPLETE_CONTRACT_IMPLEMENTATION,
                            origin,
                            "Contract '" + contractUse.name().lexeme() + "' default '"
                                    + required.name().lexeme() + "' is not supported by this class"
                                    + (hasDefaultDependencyCycle(
                                                    context,
                                                    contract,
                                                    required.name().lexeme())
                                            ? ": its defaults form a dependency cycle without an explicit "
                                                    + "implementation."
                                            : ".")));
                    if (firstMethodError == null) {
                        firstMethodError = methodErrors.getLast();
                        firstMethodErrorIndex = methodErrors.size() - 1;
                    }
                    continue;
                }
            }
            if (required.isStatic()) {
                final var staticImplementation = declaration.staticFunctions().stream()
                        .filter(function ->
                                function.name().lexeme().equals(required.name().lexeme()))
                        .filter(function -> function.isPublic()
                                && function.variadic() == required.variadic()
                                && compatibleMethodSignatures(
                                        context,
                                        requiredType,
                                        required.variadic(),
                                        function.typeDescriptor(),
                                        function.variadic()))
                        .findFirst()
                        .orElse(null);
                final var constructorImplementation = constructorImplementation(
                        context, declaration, required.name().lexeme(), requiredType, required.variadic(), Map.of());
                final var blockImplementation =
                        hasStaticBlockEntry(context, declaration, contractUse, required, requiredType);
                if (staticImplementation == null
                        && constructorImplementation == null
                        && !blockImplementation
                        && !required.isDefault()) {
                    methodErrors.add(new ResolutionError(
                            DiagnosticCatalog.INCOMPLETE_CONTRACT_IMPLEMENTATION,
                            origin,
                            "Contract '"
                                    + TypeFormatter.format(TypeDescriptor.genericOf(
                                            TypeDescriptor.ofName(
                                                    contractUse.name().lexeme()),
                                            contractUse.typeArguments()))
                                    + "' requires static method '"
                                    + required.name().lexeme()
                                    + "', but this class provides no compatible public 'static fn' "
                                    + "or implementation block entry."));
                }
                continue;
            }
            final var implementation = declaration.methods().stream()
                    .filter(method ->
                            method.name().lexeme().equals(required.name().lexeme()))
                    .filter(method -> method.isPublic()
                            && method.isMutating() == required.isMutating()
                            && variantCompatible(
                                    context,
                                    requiredType,
                                    required.variadic(),
                                    method.typeDescriptor(),
                                    method.variadic(),
                                    family))
                    .findFirst()
                    .orElse(null);
            final var staticImplementation = implementation == null
                    ? declaration.staticFunctions().stream()
                            .filter(function -> function.name()
                                    .lexeme()
                                    .equals(required.name().lexeme()))
                            .filter(function -> function.isPublic()
                                    && function.variadic() == required.variadic()
                                    && compatibleMethodSignatures(
                                            context,
                                            requiredType,
                                            required.variadic(),
                                            function.typeDescriptor(),
                                            function.variadic()))
                            .findFirst()
                            .orElse(null)
                    : null;
            final var constructorImplementation = implementation == null && staticImplementation == null
                    ? constructorImplementation(
                            context, declaration, required.name().lexeme(), requiredType, required.variadic(), Map.of())
                    : null;
            final var defaults =
                    implementation == null && staticImplementation == null && constructorImplementation == null
                            ? defaultMethodsFor(
                                    context,
                                    declaration,
                                    requiredType,
                                    required.variadic(),
                                    family ? requiredType.receiverContext() : null)
                            : List.<ResolutionResult.DefaultMethodSelection>of();
            if (defaults.size() > 1) {
                methodErrors.add(new ResolutionError(
                        DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME,
                        origin,
                        "Multiple default contract methods named '"
                                + required.name().lexeme() + "' require an explicit class implementation."));
                continue;
            }
            final var defaultMethod =
                    defaults.size() == 1 && defaults.getFirst().method().isMutating() == required.isMutating()
                            ? defaults.getFirst()
                            : null;
            if (implementation == null
                    && staticImplementation == null
                    && constructorImplementation == null
                    && defaultMethod == null) {
                final var candidates = declaration.methods().stream()
                        .filter(method ->
                                method.name().lexeme().equals(required.name().lexeme()))
                        .map(DeclarationResolver::formatMethodCandidate)
                        .toList();
                final var contractType = contractUse.typeArguments().isEmpty()
                        ? TypeDescriptor.ofName(contractUse.name().lexeme())
                        : TypeDescriptor.genericOf(
                                TypeDescriptor.ofName(contractUse.name().lexeme()), contractUse.typeArguments());
                final var borrowMismatch = declaration.methods().stream()
                        .filter(method ->
                                method.name().lexeme().equals(required.name().lexeme()))
                        .anyMatch(method -> requiredBorrowModeMismatch(requiredType, method.typeDescriptor()));
                final var candidateDetails = candidates.isEmpty()
                        ? "No method named '" + required.name().lexeme() + "' is declared."
                        : "Found " + String.join("; ", candidates) + "."
                                + (borrowMismatch
                                        ? " A member that satisfies a 'borrow' parameter must also"
                                                + " declare 'borrow' on that parameter."
                                        : "");
                final var methodError = new ResolutionError(
                        DiagnosticCatalog.INCOMPLETE_CONTRACT_IMPLEMENTATION,
                        origin,
                        "Contract '" + TypeFormatter.format(contractType) + "' requires "
                                + formatMethodSignature(required.name().lexeme(), requiredType, required.isMutating())
                                + ", but this class does not provide a compatible public implementation. "
                                + candidateDetails
                                + " The implementation must match the required parameter and return types"
                                + " and generic admissibility markers"
                                + (required.isMutating() ? " and be mutating." : "."));
                if (firstMethodError == null) {
                    firstMethodError = methodError;
                    firstMethodErrorIndex = methodErrors.size();
                }
                methodErrors.add(methodError);
            }
        }
        final var familyNames = new LinkedHashSet<String>();
        for (final var required : contract.methods()) {
            if (required.isStatic()
                    || !isReceiverContextFamily(contract, required.name().lexeme())) continue;
            if (!familyNames.add(required.name().lexeme())) continue;
            final var anySupported = contract.methods().stream()
                    .filter(method ->
                            method.name().lexeme().equals(required.name().lexeme()))
                    .anyMatch(method -> supportedVariants.getOrDefault(method, false));
            if (!anySupported) {
                methodErrors.add(new ResolutionError(
                        DiagnosticCatalog.INCOMPLETE_CONTRACT_IMPLEMENTATION,
                        origin,
                        "Contract '" + contractUse.name().lexeme()
                                + "' requires at least one supported receiver-context variant of '"
                                + required.name().lexeme() + "', but this class supplies none."
                                + (hasDefaultDependencyCycle(
                                                context,
                                                contract,
                                                required.name().lexeme())
                                        ? " Its defaults form a dependency cycle without an explicit "
                                                + "implementation."
                                        : "")));
            }
        }
        if (!methodErrors.isEmpty()) {
            // The class's own contract use already offers stubs for the whole closure, so an
            // inherited failure at the same class clause does not repeat the quick fix.
            final var missingMethodStubs =
                    includeStubHelp ? missingMethodStubs(context, declaration, contractUse) : List.<String>of();
            if (!missingMethodStubs.isEmpty() && firstMethodError != null) {
                final var closingBraceSpan = declaration.closingBrace().span();
                final var position = closingBraceSpan.start();
                firstMethodError = firstMethodError.withSuggestion(DiagnosticSuggestion.determined(
                        "Add missing contract method stubs",
                        "The class clause requires every member of its contract closure.",
                        new DiagnosticEdit(
                                new SourceSpan(closingBraceSpan.sourcePath(), position, position),
                                String.join("\n", missingMethodStubs))));
                methodErrors.set(firstMethodErrorIndex, firstMethodError);
            }
            methodErrors.forEach(error -> context.diagnostics.record(error, context.currentSourcePath));
        }

        final var propertyErrors = new ArrayList<ResolutionError>();
        for (final var required : contract.properties()) {
            final var implementation = declaration.properties().stream()
                    .filter(property ->
                            property.name().lexeme().equals(required.name().lexeme()))
                    .findFirst()
                    .orElse(null);
            final var requiredType = ContractSelf.result(
                    TypeSubstitution.substitute(required.type(), substitutions), implementationType);
            if (implementation == null
                    || !implementation.isPublic()
                    || (required.isMutating() && !implementation.isMutating())
                    || !requiredType.equals(implementation.type())) {
                propertyErrors.add(new ResolutionError(
                        DiagnosticCatalog.TYPE_MISMATCH_OR_FAILED_INFERENCE,
                        origin,
                        "Class does not provide a compatible public contract property '"
                                + required.name().lexeme() + "'."));
            }
        }
        propertyErrors.forEach(error -> context.diagnostics.record(error, context.currentSourcePath));

        final var closure = ContractComposition.closure(context, contractUse);
        for (int index = 1; index < closure.size(); index++) {
            final var inherited = closure.get(index);
            checkConformance(context, declaration, inherited.use(), inherited.declaration(), origin, false);
        }
    }

    private static boolean hasStaticBlockEntry(
            final ResolutionContext context,
            final Stmt.ClassDecl declaration,
            final Stmt.ContractUse contractUse,
            final Stmt.ContractMethod required,
            final FunctionDescriptor requiredType) {
        for (final var block : declaration.higherKindedImplementations()) {
            final var blockUse = ContractComposition.fromType(block.contractType());
            if (blockUse == null
                    || !ContractComposition.entails(
                            context, blockUse, contractUse.name().lexeme(), contractUse.typeArguments())) continue;
            for (final var method : block.methods()) {
                if (!method.isStatic()
                        || !method.requirementName()
                                .lexeme()
                                .equals(required.name().lexeme())) continue;
                if (compatibleMethodSignatures(
                        context,
                        requiredType,
                        required.variadic(),
                        method.methodSignature().typeDescriptor(),
                        method.methodSignature().variadic())) return true;
            }
        }
        return false;
    }

    private static String formatMethodCandidate(final Stmt.Method method) {
        final var visibility = method.isPublic() ? "public " : "non-public ";
        return visibility + formatMethodSignature(method.name().lexeme(), method.typeDescriptor(), method.isMutating());
    }

    private static String formatMethodSignature(
            final String name, final FunctionDescriptor type, final boolean isMutating) {
        return (isMutating ? "mut " : "") + "'" + name + " " + TypeFormatter.format(type) + "'";
    }

    private static String formatMethodStub(final Stmt.ContractMethod required, final FunctionDescriptor requiredType) {
        if (required.parameters().size() != requiredType.parameters().size()
                || required.parameters().stream()
                        .anyMatch(parameter -> parameter.lexeme().equals("this"))) return null;
        final var formattedType = TypeFormatter.format(requiredType);
        final var genericEnd = requiredType.typeParameters().isEmpty() ? -1 : formattedType.indexOf(">(");
        if (!requiredType.typeParameters().isEmpty() && genericEnd < 0) return null;
        final var genericParameters = genericEnd < 0 ? "" : formattedType.substring(0, genericEnd + 1);
        final var parameters = new ArrayList<String>();
        for (var index = 0; index < required.parameters().size(); index++) {
            final var mode = index < requiredType.arity()
                    ? requiredType.parameterMode(index)
                    : com.maruseron.zeron.domain.ParameterMode.ORDINARY;
            final var prefix = mode == com.maruseron.zeron.domain.ParameterMode.BORROW
                    ? "borrow " + (requiredType.isBorrowOnceParameter(index) ? "once " : "")
                    : mode == com.maruseron.zeron.domain.ParameterMode.ONCE ? "once " : "";
            parameters.add(prefix + (requiredType.isScopedParameter(index) ? "scoped " : "")
                    + required.parameters().get(index).lexeme() + ": "
                    + TypeFormatter.format(requiredType.parameters().get(index)));
        }
        final var effects = requiredType.raisedEffects().isEmpty()
                ? ""
                : " performs "
                        + requiredType.raisedEffects().stream()
                                .map(TypeFormatter::format)
                                .collect(java.util.stream.Collectors.joining(", "));
        return "public " + (requiredType.scopedReceiver() ? "scoped " : "")
                + (required.isMutating() ? "mut " : "") + required.name().lexeme()
                + genericParameters + parameters.stream().collect(java.util.stream.Collectors.joining(", ", "(", ")"))
                + ": " + (requiredType.scopedResult() ? "scoped " : "")
                + TypeFormatter.format(requiredType.returnType()) + effects
                + " {\n    // TODO: Implement.\n}";
    }

    private static List<String> missingMethodStubs(
            final ResolutionContext context, final Stmt.ClassDecl declaration, final Stmt.ContractUse rootContractUse) {
        if (declaration.closingBrace() == null) return List.of();
        final var stubs = new ArrayList<String>();
        final var stubNames = new HashSet<String>();
        final var supportedVariants = supportedVariants(context, declaration);
        for (final var applied : ContractComposition.closure(context, rootContractUse)) {
            for (final var required : applied.declaration().methods()) {
                if (ContractComposition.isShadowedByAncestor(context, rootContractUse, applied.use(), required))
                    continue;
                if (!required.isStatic()
                        && isReceiverContextFamily(
                                applied.declaration(), required.name().lexeme())
                        && supportedVariants.getOrDefault(required, false)) continue;
                final var requiredType = ContractSelf.method(
                        (FunctionDescriptor)
                                TypeSubstitution.substitute(required.typeDescriptor(), applied.substitutions()),
                        ContractSelf.classType(declaration));
                final var family = !required.isStatic()
                        && isReceiverContextFamily(
                                applied.declaration(), required.name().lexeme());
                final var implementation = declaration.methods().stream()
                        .filter(method ->
                                method.name().lexeme().equals(required.name().lexeme()))
                        .filter(method -> method.isPublic()
                                && method.isMutating() == required.isMutating()
                                && variantCompatible(
                                        context,
                                        requiredType,
                                        required.variadic(),
                                        method.typeDescriptor(),
                                        method.variadic(),
                                        family))
                        .findFirst()
                        .orElse(null);
                final var staticImplementation = implementation == null
                        ? declaration.staticFunctions().stream()
                                .filter(function -> function.name()
                                        .lexeme()
                                        .equals(required.name().lexeme()))
                                .filter(function -> function.isPublic()
                                        && function.variadic() == required.variadic()
                                        && compatibleMethodSignatures(
                                                context,
                                                requiredType,
                                                required.variadic(),
                                                function.typeDescriptor(),
                                                function.variadic()))
                                .findFirst()
                                .orElse(null)
                        : null;
                final var constructorImplementation = implementation == null && staticImplementation == null
                        ? constructorImplementation(
                                context,
                                declaration,
                                required.name().lexeme(),
                                requiredType,
                                required.variadic(),
                                Map.of())
                        : null;
                final var defaults =
                        implementation == null && staticImplementation == null && constructorImplementation == null
                                ? defaultMethodsFor(
                                        context,
                                        declaration,
                                        requiredType,
                                        required.variadic(),
                                        family ? requiredType.receiverContext() : null)
                                : List.<ResolutionResult.DefaultMethodSelection>of();
                final var hasDefault =
                        defaults.size() == 1 && defaults.getFirst().method().isMutating() == required.isMutating();
                if (implementation != null
                        || staticImplementation != null
                        || constructorImplementation != null
                        || hasDefault) continue;
                if (defaults.size() > 1
                        || required.isStatic()
                        || required.variadic()
                        || !required.defaultValues().isEmpty()
                        || !stubNames.add(required.name().lexeme())) {
                    return List.of();
                }
                final var stub = formatMethodStub(required, requiredType);
                if (stub == null) return List.of();
                stubs.add(stub);
            }
        }
        return List.copyOf(stubs);
    }

    static ResolutionResult.DefaultMethodSelection defaultMethodFor(
            final ResolutionContext context,
            final Stmt.ClassDecl declaration,
            final Stmt.ContractUse requiredUse,
            final Stmt.ContractMethod required) {
        final var substitutions = contractSubstitutions(context, requiredUse);
        final var requiredType = ContractSelf.method(
                (FunctionDescriptor) TypeSubstitution.substitute(required.typeDescriptor(), substitutions),
                ContractSelf.classType(declaration));
        final var contract = context.contracts.get(requiredUse.name().lexeme());
        final var family = !required.isStatic()
                && contract != null
                && isReceiverContextFamily(contract, required.name().lexeme());
        final var matches = defaultMethodsFor(
                context,
                declaration,
                requiredType,
                required.variadic(),
                family ? requiredType.receiverContext() : null);
        return matches.size() == 1 && matches.getFirst().method().isMutating() == required.isMutating()
                ? matches.getFirst()
                : null;
    }

    private static boolean hasDefaultDependencyCycle(
            final ResolutionContext context, final Stmt.ContractDecl contract, final String methodName) {
        final var defaults = contract.methods().stream()
                .filter(method -> method.isDefault() && method.name().lexeme().equals(methodName))
                .toList();
        for (final var start : defaults) {
            final var visited = new HashSet<Stmt.ContractMethod>();
            final var stack = new ArrayDeque<Stmt.ContractMethod>();
            stack.add(start);
            while (!stack.isEmpty()) {
                final var current = stack.removeLast();
                if (!visited.add(current)) continue;
                for (final var dependency : context.contractDefaultDependencies.getOrDefault(current, Set.of())) {
                    if (dependency == start) return true;
                    if (dependency.isDefault()) stack.add(dependency);
                }
            }
        }
        return false;
    }

    private static List<ResolutionResult.DefaultMethodSelection> defaultMethodsFor(
            final ResolutionContext context,
            final Stmt.ClassDecl declaration,
            final FunctionDescriptor requiredType,
            final boolean requiredVariadic) {
        return defaultMethodsFor(context, declaration, requiredType, requiredVariadic, null);
    }

    private static List<ResolutionResult.DefaultMethodSelection> defaultMethodsFor(
            final ResolutionContext context,
            final Stmt.ClassDecl declaration,
            final FunctionDescriptor requiredType,
            final boolean requiredVariadic,
            final ReceiverContext requiredContext) {
        final var matches = new ArrayList<ResolutionResult.DefaultMethodSelection>();
        final var seen = new HashSet<String>();
        for (final var root : declaration.contractUses()) {
            for (final var applied : ContractComposition.closure(context, root)) {
                final var candidateContract = applied.declaration();
                final var substitutions = applied.substitutions();
                for (final var candidate : candidateContract.methods()) {
                    if (ContractComposition.isShadowedByAncestor(context, root, applied.use(), candidate)) continue;
                    final var key = applied.use().name().lexeme()
                            + applied.use().typeArguments()
                            + "#" + candidate.name().lexeme() + "#"
                            + candidate.typeDescriptor().receiverContext().name();
                    if (!seen.add(key)) continue;
                    if (!candidate.isDefault() || !candidate.name().lexeme().equals(requiredType.name())) continue;
                    final var projectedType =
                            (FunctionDescriptor) TypeSubstitution.substitute(candidate.typeDescriptor(), substitutions);
                    final var candidateType = ContractSelf.method(projectedType, ContractSelf.classType(declaration));
                    if ((requiredContext == null || candidateType.receiverContext() == requiredContext)
                            && compatibleMethodSignatures(
                                    context, requiredType, requiredVariadic, candidateType, candidate.variadic())) {
                        matches.add(new ResolutionResult.DefaultMethodSelection(
                                candidateContract.name().lexeme(),
                                candidate,
                                candidateType,
                                projectedType.receiverType()));
                    }
                }
            }
        }
        return List.copyOf(matches);
    }

    static List<ResolutionResult.DefaultMethodSelection> defaultMethodsOnClass(
            final ResolutionContext context, final Stmt.ClassDecl declaration, final String methodName) {
        final var matches = new ArrayList<ResolutionResult.DefaultMethodSelection>();
        final var seen = new HashSet<String>();
        final var supportedVariants = supportedVariants(context, declaration);
        for (final var root : declaration.contractUses()) {
            for (final var applied : ContractComposition.closure(context, root)) {
                final var contract = applied.declaration();
                final var substitutions = applied.substitutions();
                for (final var method : contract.methods()) {
                    if (ContractComposition.isShadowedByAncestor(context, root, applied.use(), method)) continue;
                    final var key =
                            applied.use().name().lexeme() + applied.use().typeArguments()
                                    + "#" + method.name().lexeme() + "#"
                                    + method.typeDescriptor().receiverContext().name();
                    if (!seen.add(key)) continue;
                    if (!method.isStatic()
                            && isReceiverContextFamily(contract, method.name().lexeme())
                            && !supportedVariants.getOrDefault(method, false)) continue;
                    if ((!method.isDefault()
                                    && method.minimumArity() == Stmt.fixedArity(method.parameters(), method.variadic()))
                            || !method.name().lexeme().equals(methodName)) continue;
                    final var projectedType =
                            (FunctionDescriptor) TypeSubstitution.substitute(method.typeDescriptor(), substitutions);
                    final var type = ContractSelf.method(projectedType, ContractSelf.classType(declaration));
                    matches.add(new ResolutionResult.DefaultMethodSelection(
                            contract.name().lexeme(), method, type, projectedType.receiverType()));
                }
            }
        }
        return List.copyOf(matches);
    }

    private static LinkedHashMap<TypeParameterDescriptor, TypeDescriptor> contractSubstitutions(
            final ResolutionContext context, final Stmt.ContractUse contractUse) {
        final var contract = context.contracts.get(contractUse.name().lexeme());
        final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        for (int i = 0; i < contract.typeParameters().size(); i++) {
            substitutions.put(
                    contract.typeParameters().get(i),
                    contractUse.typeArguments().get(i));
        }
        return substitutions;
    }

    private static boolean requiredBorrowModeMismatch(
            final FunctionDescriptor required, final FunctionDescriptor implementation) {
        if (required.arity() != implementation.arity()) return false;
        for (int i = 0; i < required.arity(); i++) {
            if (required.parameterMode(i) == com.maruseron.zeron.domain.ParameterMode.BORROW
                    && implementation.parameterMode(i) != com.maruseron.zeron.domain.ParameterMode.BORROW) {
                return true;
            }
        }
        return false;
    }

    static boolean compatibleMethodSignatures(
            final ResolutionContext context,
            final FunctionDescriptor required,
            final boolean requiredVariadic,
            final FunctionDescriptor implementation,
            final boolean implementationVariadic) {
        if (requiredVariadic != implementationVariadic
                || required.scopedReceiver() && !implementation.scopedReceiver()
                || required.scopedResult() != implementation.scopedResult()
                || required.onceReceiver() && !implementation.onceReceiver()
                || required.borrowReceiver() != implementation.borrowReceiver()
                || required.onceResult() != implementation.onceResult()
                || required.typeParameters().size()
                        != implementation.typeParameters().size()
                || required.arity() != implementation.arity()) return false;
        for (int i = 0; i < required.arity(); i++) {
            // A requirement's restriction cannot be removed by an implementation, but an
            // implementation may restrict itself further than the requirement asks.
            if (required.isScopedParameter(i) && !implementation.isScopedParameter(i)) return false;
            // ZEP-0236: parameter modes are caller-visible, so a contract or override must agree
            // on every mode. A `borrow` requirement needs a `borrow` implementation.
            if (required.parameterMode(i) != implementation.parameterMode(i)) return false;
            if (required.isBorrowOnceParameter(i) != implementation.isBorrowOnceParameter(i)) {
                return false;
            }
        }
        final var methodSubstitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        for (int i = 0; i < required.typeParameters().size(); i++) {
            methodSubstitutions.put(
                    required.typeParameters().get(i),
                    implementation.typeParameters().get(i));
        }
        for (int i = 0; i < required.typeParameters().size(); i++) {
            final var requiredParameter = required.typeParameters().get(i);
            final var implementationParameter = implementation.typeParameters().get(i);
            if (requiredParameter.admitsNullableArguments() != implementationParameter.admitsNullableArguments()
                    || requiredParameter.isEffectKind() != implementationParameter.isEffectKind()
                    || requiredParameter.isEffectRowKind() != implementationParameter.isEffectRowKind()
                    || requiredParameter.admitsMutableArguments() != implementationParameter.admitsMutableArguments()
                    || requiredParameter.admitsScopedArguments() != implementationParameter.admitsScopedArguments()
                    || requiredParameter.admitsOnceArguments() != implementationParameter.admitsOnceArguments()
                    || requiredParameter.isReified() != implementationParameter.isReified()) {
                return false;
            }
            final var requiredBounds = required.typeParameters().get(i).bounds().stream()
                    .map(bound -> TypeSubstitution.substitute(bound, methodSubstitutions))
                    .toList();
            if (!requiredBounds.equals(implementationParameter.bounds())) return false;
        }
        for (int i = 0; i < required.arity(); i++) {
            if (!TypeSubstitution.substitute(required.parameters().get(i), methodSubstitutions)
                    .equals(implementation.parameters().get(i))) return false;
        }
        final var requiredReturn = TypeSubstitution.substitute(required.returnType(), methodSubstitutions);
        final var requiredEffects = required.raisedEffects().stream()
                .map(effect -> TypeSubstitution.substitute(effect, methodSubstitutions))
                .toList();
        return EffectRows.includedIn(implementation.raisedEffects(), requiredEffects, context.effectHierarchy)
                && context.typeCompatibility.canAssign(requiredReturn, implementation.returnType());
    }

    static boolean hasInstanceImplementation(
            final ResolutionContext context,
            final Stmt.ClassDecl declaration,
            final FunctionDescriptor requiredType,
            final Stmt.ContractMethod required) {
        final var contract = context.contracts.get(requiredType.name());
        final var family = contract != null
                && isReceiverContextFamily(contract, required.name().lexeme());
        return declaration.methods().stream()
                .filter(method -> method.name().lexeme().equals(required.name().lexeme()))
                .anyMatch(method -> method.isPublic()
                        && method.isMutating() == required.isMutating()
                        && variantCompatible(
                                context,
                                requiredType,
                                required.variadic(),
                                method.typeDescriptor(),
                                method.variadic(),
                                family));
    }

    static Stmt.NamedConstructor constructorImplementation(
            final ResolutionContext context,
            final Stmt.ClassDecl declaration,
            final String methodName,
            final FunctionDescriptor required,
            final boolean requiredVariadic,
            final Map<TypeParameterDescriptor, TypeDescriptor> classSubstitutions) {
        return declaration.namedConstructors().stream()
                .filter(constructor -> constructor.isPublic()
                        && constructor.name().lexeme().equals(methodName)
                        && compatibleConstructorSignatures(
                                context, required, requiredVariadic, constructor, classSubstitutions))
                .findFirst()
                .orElse(null);
    }

    static boolean compatibleConstructorSignatures(
            final ResolutionContext context,
            final FunctionDescriptor required,
            final boolean requiredVariadic,
            final Stmt.NamedConstructor constructor,
            final Map<TypeParameterDescriptor, TypeDescriptor> classSubstitutions) {
        if (required.typeParameters().size() != 0) return false;
        final var descriptor =
                (FunctionDescriptor) TypeSubstitution.substitute(constructor.typeDescriptor(), classSubstitutions);
        var returnType = descriptor.returnType();
        if (!(required.returnType() instanceof ReferenceDescriptor)
                && returnType instanceof ReferenceDescriptor reference) {
            returnType = reference.baseType();
        }
        final var candidate = TypeDescriptor.functionWithEffectsOf(
                descriptor.name(),
                returnType,
                descriptor.parameters(),
                descriptor.typeParameters(),
                descriptor.raisedEffects());
        return compatibleMethodSignatures(context, required, requiredVariadic, candidate, constructor.variadic());
    }
}
