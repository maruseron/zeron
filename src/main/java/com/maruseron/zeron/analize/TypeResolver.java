package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.domain.AppliedConstructorDescriptor;
import com.maruseron.zeron.domain.ArrayDescriptor;
import com.maruseron.zeron.domain.BuiltinTypes;
import com.maruseron.zeron.domain.CapturedTypeDescriptor;
import com.maruseron.zeron.domain.EffectRowDescriptor;
import com.maruseron.zeron.domain.EffectRows;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.GenericDescriptor;
import com.maruseron.zeron.domain.InferDescriptor;
import com.maruseron.zeron.domain.NominalDescriptor;
import com.maruseron.zeron.domain.NullDescriptor;
import com.maruseron.zeron.domain.NullableDescriptor;
import com.maruseron.zeron.domain.ReferenceDescriptor;
import com.maruseron.zeron.domain.ResolutionError;
import com.maruseron.zeron.domain.SelfDescriptor;
import com.maruseron.zeron.domain.TypeConstructorDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeFormatter;
import com.maruseron.zeron.domain.TypeParameterDescriptor;
import com.maruseron.zeron.domain.TypeProjectionDescriptor;
import com.maruseron.zeron.domain.TypeSubstitution;
import com.maruseron.zeron.scan.Token;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.maruseron.zeron.analize.Resolver.className;
import static com.maruseron.zeron.analize.Resolver.ensureTypeAccessible;
import static com.maruseron.zeron.analize.Resolver.qualify;
import static com.maruseron.zeron.analize.Resolver.validateFunctionTypes;
import static com.maruseron.zeron.analize.Resolver.validateType;
import static com.maruseron.zeron.analize.Resolver.validateTypeParameterBound;

final class TypeResolver {
    private static final Set<String> DEFAULT_ZERON_LANG_TYPES = Set.of("Option", "Result", "Ok", "Err", "PropertyRef");

    static String resolveTypeName(final ResolutionContext context, final String name, final Token where) {
        return resolveTypeName(context, name, where, true);
    }

    private static String resolveTypeName(
            final ResolutionContext context, final String name, final Token where, final boolean reportAmbiguity) {
        if (name.contains(".")) return name;
        if (BuiltinTypes.NAMES.contains(name)) return name;
        context.skipInvalidImportAlias(name);

        final var currentPackageName = qualify(context.packageName, name);
        if (context.types.contains(currentPackageName) || context.externalClasses.containsKey(currentPackageName)) {
            return currentPackageName;
        }

        final var importedName = context.currentImports.types().get(name);
        if (importedName != null) return importedName;

        final var starCandidates = context.currentImports.onDemandPackages().stream()
                .filter(importedPackage -> !importedPackage.equals(context.packageName))
                .map(importedPackage -> qualify(importedPackage, name))
                .filter(candidate -> {
                    final var classDeclaration = context.classes.get(candidate);
                    final var contractDeclaration = context.contracts.get(candidate);
                    final var aliasDeclaration = context.effectAliases.get(candidate);
                    return classDeclaration != null && classDeclaration.isPublic()
                            || contractDeclaration != null && contractDeclaration.isPublic()
                            || aliasDeclaration != null && aliasDeclaration.isPublic();
                })
                .distinct()
                .toList();
        if (starCandidates.size() > 1) {
            if (reportAmbiguity) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_OR_CONFLICTING_IMPORT,
                        where,
                        "Ambiguous type '" + name + "' from star imports; add an explicit import or alias."));
            }
            return name;
        }
        if (starCandidates.size() == 1) return starCandidates.getFirst();
        if (name.equals("Cont")) {
            final var runtimeCont = "zeron.runtime.Cont";
            if (context.types.contains(runtimeCont)) return runtimeCont;
        }
        if (DEFAULT_ZERON_LANG_TYPES.contains(name)) {
            final var defaultType = qualify("zeron.lang", name);
            if (context.types.contains(defaultType)) return defaultType;
        }
        return !context.packageName.isEmpty()
                        && context.currentImports.explicitOnDemandPackages().isEmpty()
                ? currentPackageName
                : name;
    }

    static void resolveTypeNames(final ResolutionContext context, final TypeDescriptor type, final Token where) {
        resolveTypeNames(context, type, where, java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>()));
    }

    private static void resolveTypeNames(
            final ResolutionContext context,
            final TypeDescriptor type,
            final Token where,
            final java.util.Set<TypeParameterDescriptor> visitedParameters) {
        switch (type) {
            case SelfDescriptor _ -> {}
            case NominalDescriptor nominal ->
                nominal.resolveName(resolveTypeName(context, nominal.name(), where, false));
            case GenericDescriptor generic -> {
                generic.baseType()
                        .resolveName(resolveTypeName(context, generic.baseType().name(), where, false));
                generic.typeParameters()
                        .forEach(argument -> resolveTypeNames(context, argument, where, visitedParameters));
            }
            case TypeConstructorDescriptor constructor -> {
                constructor
                        .baseType()
                        .resolveName(
                                resolveTypeName(context, constructor.baseType().name(), where, false));
                constructor
                        .arguments()
                        .forEach(argument -> resolveTypeNames(context, argument, where, visitedParameters));
            }
            case ArrayDescriptor array -> resolveTypeNames(context, array.elementType(), where, visitedParameters);
            case NullableDescriptor nullable ->
                resolveTypeNames(context, nullable.baseType(), where, visitedParameters);
            case ReferenceDescriptor reference ->
                resolveTypeNames(context, reference.baseType(), where, visitedParameters);
            case AppliedConstructorDescriptor applied ->
                resolveTypeNames(context, applied.argument(), where, visitedParameters);
            case FunctionDescriptor function -> {
                if (function.receiverType() != null) {
                    resolveTypeNames(context, function.receiverType(), where, visitedParameters);
                }
                function.parameters()
                        .forEach(parameter -> resolveTypeNames(context, parameter, where, visitedParameters));
                resolveTypeNames(context, function.returnType(), where, visitedParameters);
                function.raisedEffects().forEach(effect -> resolveTypeNames(context, effect, where, visitedParameters));
                function.handledEffects()
                        .forEach(effect -> resolveTypeNames(context, effect, where, visitedParameters));
                function.typeParameters()
                        .forEach(parameter -> resolveTypeNames(context, parameter, where, visitedParameters));
            }
            // A higher-kinded bound such as `S<_>: Monad<S>` refers to its own parameter, so a
            // parameter's bounds are visited once per traversal.
            case TypeParameterDescriptor parameter -> {
                if (visitedParameters.add(parameter)) {
                    parameter.bounds().forEach(bound -> resolveTypeNames(context, bound, where, visitedParameters));
                }
            }
            case EffectRowDescriptor row -> {
                row.effects().forEach(effect -> resolveTypeNames(context, effect, where, visitedParameters));
                row.variables().forEach(variable -> resolveTypeNames(context, variable, where, visitedParameters));
            }
            case TypeProjectionDescriptor projection ->
                resolveTypeNames(context, projection.bound(), where, visitedParameters);
            default -> {}
        }
    }

    static void resolveTypeNames(final ResolutionContext context, final Stmt declaration) {
        switch (declaration) {
            case Stmt.FunctionDeclaration function -> {
                resolveTypeNames(context, function.typeDescriptor(), function.name());
                if (function instanceof Stmt.ExtensionMethod extension) {
                    resolveTypeNames(context, extension.receiverType(), function.name());
                    extension
                            .receiverTypeParameters()
                            .forEach(parameter -> resolveTypeNames(context, parameter, function.name()));
                }
            }
            case Stmt.Var variable -> resolveTypeNames(context, variable.type(), variable.name());
            case Stmt.ClassDecl classDeclaration -> {
                classDeclaration
                        .typeParameters()
                        .forEach(parameter -> resolveTypeNames(context, parameter, classDeclaration.name()));
                resolveContractUses(context, classDeclaration.contractUses(), classDeclaration.name());
                resolveContractUses(context, classDeclaration.higherKindedContractUses(), classDeclaration.name());
                classDeclaration.fields().forEach(field -> resolveTypeNames(context, field.type(), field.name()));
                classDeclaration
                        .properties()
                        .forEach(property -> resolveTypeNames(context, property.type(), property.name()));
                classDeclaration
                        .dataComponents()
                        .forEach(component -> resolveTypeNames(context, component.type(), component.name()));
                classDeclaration
                        .namedConstructors()
                        .forEach(constructor ->
                                resolveTypeNames(context, constructor.typeDescriptor(), constructor.name()));
                classDeclaration
                        .methods()
                        .forEach(method -> resolveTypeNames(context, method.typeDescriptor(), method.name()));
                classDeclaration
                        .patterns()
                        .forEach(pattern -> pattern.outputs()
                                .forEach(output -> resolveTypeNames(context, output.type(), output.name())));
                classDeclaration
                        .initializerBlocks()
                        .forEach(block -> block.raisedEffects()
                                .forEach(effect -> resolveTypeNames(context, effect, classDeclaration.name())));
                classDeclaration
                        .declaredConstructorEffects()
                        .forEach(effect -> resolveTypeNames(context, effect, classDeclaration.name()));
                classDeclaration.higherKindedImplementations().forEach(witness -> resolveTypeNames(context, witness));
            }
            case Stmt.ContractDecl contract -> {
                contract.typeParameters().forEach(parameter -> resolveTypeNames(context, parameter, contract.name()));
                resolveContractUses(context, contract.requiredContracts(), contract.name());
                resolveContractUses(context, contract.permittedClasses(), contract.name());
                contract.methods().forEach(method -> resolveTypeNames(context, method.typeDescriptor(), method.name()));
                contract.properties().forEach(property -> resolveTypeNames(context, property.type(), property.name()));
            }
            case Stmt.Witness witness -> resolveTypeNames(context, witness);
            case Stmt.SumDecl sum -> {
                sum.typeParameters().forEach(parameter -> resolveTypeNames(context, parameter, sum.name()));
                sum.cases()
                        .forEach(sumCase -> sumCase.payloads()
                                .forEach(payload -> resolveTypeNames(context, payload.type(), payload.name())));
            }
            case Stmt.ProductDecl product -> {
                product.typeParameters().forEach(parameter -> resolveTypeNames(context, parameter, product.name()));
                product.components()
                        .forEach(component -> resolveTypeNames(context, component.type(), component.name()));
            }
            case Stmt.NewtypeDecl newtype -> resolveTypeNames(context, newtype.underlyingType(), newtype.name());
            case Stmt.EffectAliasDecl alias ->
                alias.members().forEach(member -> resolveTypeNames(context, member, alias.name()));
            case Stmt.ExternalClass externalClass -> {
                externalClass
                        .methods()
                        .forEach(method -> resolveTypeNames(context, method.typeDescriptor(), method.name()));
                externalClass
                        .constructors()
                        .forEach(constructor -> constructor
                                .parameterTypes()
                                .forEach(type -> resolveTypeNames(context, type, constructor.name())));
                externalClass
                        .staticProperties()
                        .forEach(property -> resolveTypeNames(context, property.type(), property.name()));
            }
            default -> {}
        }
    }

    private static void resolveTypeNames(final ResolutionContext context, final Stmt.Witness witness) {
        witness.typeParameters().forEach(parameter -> resolveTypeNames(context, parameter, witness.name()));
        resolveTypeNames(context, witness.contractType(), witness.name());
        resolveTypeNames(context, witness.targetType(), witness.name());
        witness.requirements().forEach(requirement -> {
            resolveTypeNames(context, requirement.contractType(), witness.name());
            resolveTypeNames(context, requirement.targetType(), witness.name());
        });
        witness.methods().forEach(method -> {
            resolveTypeNames(context, method.methodSignature().typeDescriptor(), method.requirementName());
            resolveTypeNames(context, method.implementation().typeDescriptor(), method.requirementName());
        });
    }

    private static void resolveContractUses(
            final ResolutionContext context, final List<Stmt.ContractUse> uses, final Token where) {
        uses.forEach(use -> use.typeArguments().forEach(argument -> resolveTypeNames(context, argument, where)));
    }

    private static String qualify(final String packageName, final String name) {
        return packageName.isEmpty() ? name : packageName + "." + name;
    }

    static void validateFunctionTypes(
            final ResolutionContext context, final FunctionDescriptor function, final Token where) {
        // Effect-row aliases expand before any row check; downstream code only sees exact effects.
        EffectAliases.expandInto(context, function, where);
        for (final var parameter : function.typeParameters()) {
            validateTypeParameterBound(context, parameter, where);
            if (function.name().isEmpty()
                    && !parameter.isAnonymousExistential()
                    && (parameter.isEffectKind() || parameter.isEffectRowKind())) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                        where,
                        "Polymorphic function type binder '" + parameter.name()
                                + " uses an effect binder; binder-dependent effect rows are not"
                                + " implemented yet."));
            }
        }
        if (function.name().isEmpty()) {
            function.withHiddenSlots(
                    hiddenEvidenceCount(context, function.typeParameters()), (int) function.typeParameters().stream()
                            .filter(TypeParameterDescriptor::isReified)
                            .count());
        }
        if (function.receiverType() != null) validateType(context, function.receiverType(), where);
        for (final var parameter : function.parameters()) validateType(context, parameter, where);
        validateType(context, function.returnType(), where);
        validateResultType(context, function.returnType(), where);
        final var seenEffects = new HashSet<TypeDescriptor>();
        var rowVariableSeen = false;
        for (final var effect : function.raisedEffects()) {
            validateType(context, effect, where);
            if (EffectRows.isRowVariable(effect)) {
                if (rowVariableSeen) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_EFFECT_DECLARATION,
                            where,
                            "A performs clause may contain at most one effect-row variable."));
                }
                rowVariableSeen = true;
            } else if (!isEffectType(context, effect)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_EFFECT_DECLARATION,
                        where,
                        "A performs clause must name a declared effect type, an effect-kinded "
                                + "parameter, or an effect-row parameter."));
            } else {
                validateEffectApplication(context, effect, where);
            }
            if (!seenEffects.add(effect)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.DUPLICATE_DECLARATION_COMPONENT,
                        where,
                        "An effect may appear only once in a performs clause."));
            }
        }
        if (function.isHandler()) {
            final var handledEffects = new HashSet<TypeDescriptor>();
            for (final var effect : function.handledEffects()) {
                validateType(context, effect, where);
                if (effect instanceof TypeParameterDescriptor || !isEffectType(context, effect)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_EFFECT_DECLARATION,
                            where,
                            "A handler type must name concrete effect types."));
                } else {
                    validateEffectApplication(context, effect, where);
                }
                if (!handledEffects.add(effect)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.DUPLICATE_DECLARATION_COMPONENT,
                            where,
                            "An effect may appear only once in a handler type."));
                }
            }
        }
    }

    private static int hiddenEvidenceCount(
            final ResolutionContext context, final List<TypeParameterDescriptor> typeParameters) {
        var count = 0;
        for (final var parameter : typeParameters) {
            for (final var bound : parameter.bounds()) {
                final var contractUse = ContractComposition.fromType(bound);
                if (contractUse == null) continue;
                count += ContractComposition.methods(context.contracts, contractUse)
                        .size();
            }
        }
        return count;
    }

    static void validateTypeParameterBound(
            final ResolutionContext context, final TypeParameterDescriptor parameter, final Token where) {
        for (final var binder : parameter.witnessBinders()) {
            for (int index = 0; index < parameter.bounds().size(); index++) {
                if (WitnessSupport.isBinderBound(parameter, index)) continue;
                if (parameter.bounds().get(index).equals(binder.contract())) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_GENERIC_DECLARATION,
                            where,
                            "The contract of witness binder '" + binder.name()
                                    + "' is already repeated as an ordinary bound."));
                }
            }
        }
        for (final var bound : parameter.bounds()) {
            if (!(bound instanceof NominalDescriptor || bound instanceof GenericDescriptor)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_GENERIC_DECLARATION,
                        where,
                        "A type-parameter bound must be a contract type."));
            }
            validateType(context, bound, where);
            final var boundName = className(context, bound);
            final var contract = context.contracts.get(boundName);
            if (contract == null) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_GENERIC_DECLARATION,
                        where,
                        "Type parameter bound '" + boundName + "' is not a contract."));
            }
            ensureTypeAccessible(context, boundName, where, contract.isPublic());
        }
    }

    static void validateTypeParameterBounds(
            final ResolutionContext context, final FunctionDescriptor function, final Token where) {
        function.typeParameters().forEach(parameter -> validateTypeParameterBound(context, parameter, where));
    }

    static void validateType(final ResolutionContext context, final TypeDescriptor type, final Token where) {
        if (type instanceof GenericDescriptor generic && generic.baseType().name() != null) {
            // Generic applications are validated by the case below. This guard keeps the switch
            // entry explicit for callers that inspect witness metadata during resolution.
        }
        switch (type) {
            case SelfDescriptor _ -> {}
            case NominalDescriptor nominal -> {
                nominal.resolveName(resolveTypeName(context, nominal.name(), where));
                MemberInteropResolver.validateStarTypeAmbiguity(context, nominal.name(), where);
                if (EffectAliases.isAlias(context, nominal)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_EFFECT_DECLARATION,
                            where,
                            "`" + nominal.name() + "` is an effect-row alias; it cannot be used"
                                    + " where a single type is required. Use its concrete effects in a"
                                    + " `performs` clause or handler-type set."));
                    break;
                }
                if (!context.types.contains(nominal.name())) {
                    final var javaClass = context.javaClassPath.find(nominal.name());
                    if (javaClass == null) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.NAME_NOT_FOUND, where, "Unknown type '" + nominal.name() + "'."));
                    }

                    if (javaClass.hasTypeParameters()) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.UNSUPPORTED_JAVA_INTEROP_FEATURE,
                                where,
                                "Raw Java generic types are not supported."));
                    }
                    break;
                }
                final var classDeclaration = context.classes.get(nominal.name());
                final var contractDeclaration = context.contracts.get(nominal.name());
                if (classDeclaration != null) {
                    ensureTypeAccessible(context, nominal.name(), where, classDeclaration.isPublic());
                }
                if (contractDeclaration != null) {
                    ensureTypeAccessible(context, nominal.name(), where, contractDeclaration.isPublic());
                }
                final var arity = classDeclaration != null
                        ? classDeclaration.typeParameters().size()
                        : contractDeclaration != null
                                ? contractDeclaration.typeParameters().size()
                                : 0;
                if (arity != 0) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                            where,
                            "Type '" + nominal.name() + "' requires " + arity
                                    + (arity == 1 ? " type argument." : " type arguments.")));
                }
            }
            case ArrayDescriptor array -> {
                if (array.elementType() instanceof TypeProjectionDescriptor) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                            where,
                            "Use-site projections are not supported for arrays."));
                }
                validateType(context, array.elementType(), where);
            }
            case NullableDescriptor nullable -> validateType(context, nullable.baseType(), where);
            case ReferenceDescriptor reference -> validateType(context, reference.baseType(), where);
            case AppliedConstructorDescriptor applied -> {
                if (!applied.constructor().isHigherKinded()) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                            where,
                            "Only a higher-kinded type parameter can be applied."));
                }
                if (applied.argument() instanceof TypeProjectionDescriptor) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                            where,
                            "Use-site projections are not supported for type constructors."));
                }
                validateType(context, applied.argument(), where);
            }
            case TypeConstructorDescriptor constructor -> {
                final var name = resolveTypeName(context, constructor.baseType().name(), where);
                constructor.baseType().resolveName(name);
                final var classDeclaration = context.classes.get(name);
                final var sumDeclaration = context.sums.get(name);
                final var productDeclaration = context.products.get(name);
                final var contractDeclaration = context.contracts.get(name);
                final var intrinsicArray = name.equals("Array");
                final var parameters = classDeclaration != null
                        ? classDeclaration.typeParameters()
                        : sumDeclaration != null
                                ? sumDeclaration.typeParameters()
                                : productDeclaration != null
                                        ? productDeclaration.typeParameters()
                                        : contractDeclaration != null
                                                ? contractDeclaration.typeParameters()
                                                : List.<TypeParameterDescriptor>of();
                if (intrinsicArray && constructor.arguments().size() != 1) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                            where,
                            "The Array type constructor expects one element type."));
                } else if (!intrinsicArray
                        && (parameters.isEmpty()
                                || parameters.size() != constructor.arguments().size())) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                            where,
                            "Type constructor '" + name + "' has the wrong number of type arguments."));
                }
                if (!intrinsicArray
                        && classDeclaration == null
                        && sumDeclaration == null
                        && productDeclaration == null
                        && contractDeclaration == null) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.NAME_NOT_FOUND, where, "Unknown type constructor '" + name + "'."));
                }
                for (final var argument : constructor.arguments()) {
                    if (argument instanceof TypeProjectionDescriptor) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                                where,
                                "Use-site projections are not supported for type constructors."));
                    }
                    if (!(argument instanceof InferDescriptor)) validateType(context, argument, where);
                }
            }
            case FunctionDescriptor function -> validateFunctionTypes(context, function, where);
            case EffectRowDescriptor row -> {
                row.effects().forEach(effect -> validateType(context, effect, where));
                row.variables().forEach(variable -> validateType(context, variable, where));
            }
            case TypeProjectionDescriptor projection -> validateType(context, projection.bound(), where);
            case GenericDescriptor generic -> {
                final var name = resolveTypeName(context, generic.baseType().name(), where);
                generic.baseType().resolveName(name);
                // ZEP-0225: a write-only projection carries no origin authority, so it cannot name
                // the origin a scoped read or write would require.
                if (generic.isScoped()
                        && generic.typeParameters().stream()
                                .anyMatch(argument -> argument instanceof TypeProjectionDescriptor projection
                                        && projection.kind() == TypeProjectionDescriptor.Kind.IN)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                            where,
                            "A scoped container cannot take an 'in' projection; a write-only view "
                                    + "carries no origin authority."));
                }
                if ((context.sums.containsKey(name) || context.products.containsKey(name))
                        && generic.typeParameters().stream().anyMatch(TypeProjectionDescriptor.class::isInstance)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                            where,
                            "Use-site projections are not supported on sum or product types; widen the"
                                    + " declaration or map the value instead."));
                }
                MemberInteropResolver.validateStarTypeAmbiguity(context, name, where);
                final var classDeclaration = context.classes.get(name);
                final var contractDeclaration = context.contracts.get(name);
                final var javaClass = classDeclaration == null && contractDeclaration == null
                        ? context.javaClassPath.find(name)
                        : null;
                if (classDeclaration == null && contractDeclaration == null) {
                    if (javaClass != null) {
                        if (javaClass.typeParameters().isEmpty()
                                || javaClass.typeParameters().size()
                                        != generic.typeParameters().size()) {
                            context.diagnostics.abort(new ResolutionError(
                                    DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                                    where,
                                    "Java type '" + name + "' expects "
                                            + javaClass.typeParameters().size() + " type arguments, found "
                                            + generic.typeParameters().size() + "."));
                        }
                    } else {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.NAME_NOT_FOUND, where, "Unknown generic type '" + name + "'."));
                    }
                }
                if (classDeclaration != null) {
                    ensureTypeAccessible(context, name, where, classDeclaration.isPublic());
                }
                if (contractDeclaration != null) {
                    ensureTypeAccessible(context, name, where, contractDeclaration.isPublic());
                }
                final var genericParameters = classDeclaration != null
                        ? classDeclaration.typeParameters()
                        : contractDeclaration != null
                                ? contractDeclaration.typeParameters()
                                : javaClass.typeParameters();
                final var arity = genericParameters.size();
                if (arity == 0 || arity != generic.typeParameters().size()) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                            where,
                            "Type '" + name + "' expects " + arity + " type arguments, found "
                                    + generic.typeParameters().size() + "."));
                }
                // ZEP-0202, ZEP-0223, and ZEP-0237: a qualified argument is only admissible when
                // the declaration's parameter at that position opted in. Each position is checked on
                // its own, so `Map<scoped K, V>` needs `admits scoped` on `K` only.
                for (var position = 0; position < genericParameters.size(); position++) {
                    final var parameter = genericParameters.get(position);
                    if (generic.isScopedAt(position) && !parameter.admitsScopedArguments()) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INADMISSIBLE_QUALIFIED_ARGUMENT,
                                where,
                                "Type parameter '" + parameter.name() + "' of '" + name
                                        + "' does not admit a scoped type argument; add 'admits scoped' to "
                                        + "the parameter or pass an unqualified argument."));
                    }
                    if (generic.isOnceAt(position) && !parameter.admitsOnceArguments()) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INADMISSIBLE_QUALIFIED_ARGUMENT,
                                where,
                                "Type parameter '" + parameter.name() + "' of '" + name
                                        + "' does not admit an affine type argument; add 'admits once' to "
                                        + "the parameter or pass an unqualified argument."));
                    }
                }
                for (int index = 0; index < genericParameters.size(); index++) {
                    final var argument = generic.typeParameters().get(index);
                    final var projected = argument instanceof TypeProjectionDescriptor projection;
                    final var projection = projected ? (TypeProjectionDescriptor) argument : null;
                    if (projected
                            && projection.kind() == TypeProjectionDescriptor.Kind.IN
                            && genericParameters.get(index).variance() == TypeParameterDescriptor.Variance.COVARIANT) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                                where,
                                "An 'in' projection conflicts with declaration-site covariance."));
                    }
                    final var expectsConstructor = contractDeclaration != null
                            && contractDeclaration.higherKinded()
                            && genericParameters.get(index).isHigherKinded();
                    final var effectiveArgument = projected ? projection.bound() : argument;
                    final var isConstructor = effectiveArgument instanceof TypeConstructorDescriptor
                            || effectiveArgument instanceof TypeParameterDescriptor parameter
                                    && parameter.isHigherKinded();
                    if (expectsConstructor != isConstructor) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                                where,
                                expectsConstructor
                                        ? "This HKT contract argument must be a type constructor."
                                        : "A type constructor cannot be used as an ordinary type argument."));
                    }
                    validateTypeArgument(context, genericParameters.get(index), effectiveArgument, where);
                }
                generic.typeParameters()
                        .forEach(parameter -> validateType(
                                context,
                                parameter instanceof TypeProjectionDescriptor projection
                                        ? projection.bound()
                                        : parameter,
                                where));
                if (!genericParameters.isEmpty()) {
                    final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
                    for (int index = 0; index < genericParameters.size(); index++) {
                        substitutions.put(
                                genericParameters.get(index),
                                generic.typeParameters().get(index));
                    }
                    final var resolvedWitnesses = WitnessSupport.resolveApplication(
                            context,
                            name,
                            genericParameters,
                            generic.typeParameters(),
                            generic.witnessArguments(),
                            substitutions,
                            where);
                    generic.initializeWitnesses(resolvedWitnesses);
                    for (int index = 0; index < genericParameters.size(); index++) {
                        final var rawArgument = generic.typeParameters().get(index);
                        final var argument = rawArgument instanceof TypeProjectionDescriptor projection
                                ? projection.bound()
                                : rawArgument;
                        final var parameter = genericParameters.get(index);
                        for (int boundIndex = 0; boundIndex < parameter.bounds().size(); boundIndex++) {
                            if (WitnessSupport.isBinderBound(parameter, boundIndex)) continue;
                            final var bound = parameter.bounds().get(boundIndex);
                            final var canonical = parameter.isCanonicalBound(boundIndex);
                            final var requiredBound = TypeSubstitution.substitute(bound, substitutions);
                            if (!TypeClassEvidence.requireEvidence(context, requiredBound, argument, where, canonical)
                                    && !canonical) {
                                Resolver.ensureAssignable(context, requiredBound, argument, where);
                            }
                        }
                    }
                }
            }
            default -> {}
        }
    }

    static TypeDescriptor requireEffectType(
            final ResolutionContext context, final TypeDescriptor type, final Token where) {
        if (EffectAliases.isAlias(context, type)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_EFFECT_HANDLER_FORM,
                    where,
                    "Effect-row aliases cannot be handler cases; list the concrete effects or"
                            + " use an explicit `case Effect`."));
            return type;
        }
        validateType(context, type, where);
        if (!isEffectType(context, type)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_EFFECT_DECLARATION,
                    where,
                    EffectAliases.isAlias(context, type)
                            ? "`" + type.name() + "` is an effect-row alias; it cannot be used where a"
                                    + " single effect is required. Name the concrete effects or use an"
                                    + " explicit `case Effect`."
                            : "Expected a declared effect type or an effect-kinded type parameter."));
        } else {
            validateEffectApplication(context, type, where);
        }
        return type;
    }

    /// A generic effect application accepts open type parameters, but every argument must still be
    /// a value type. Runtime identity stays on the effect's base class, so an open argument adds no
    /// descriptor or dispatch distinction.
    private static void validateEffectApplication(
            final ResolutionContext context, final TypeDescriptor type, final Token where) {
        if (!(type instanceof GenericDescriptor generic)) return;
        final var declaration = context.classes.get(generic.baseType().name());
        if (declaration == null || !declaration.isEffect()) return;
        if (generic.typeParameters().size() != declaration.typeParameters().size()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                    where,
                    "Effect `" + declaration.name().lexeme() + "` expects "
                            + declaration.typeParameters().size() + " type arguments, found "
                            + generic.typeParameters().size() + "."));
            return;
        }
        for (final var argument : generic.typeParameters()) {
            if (!isWellFormedEffectArgument(argument)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_EFFECT_DECLARATION,
                        where,
                        "Effect application `" + TypeFormatter.format(generic)
                                + "` has invalid value type argument `" + TypeFormatter.format(argument)
                                + "`; effect arguments must be value types."));
            }
        }
    }

    private static boolean isWellFormedEffectArgument(final TypeDescriptor type) {
        return switch (type) {
            case TypeParameterDescriptor parameter -> !parameter.isEffectKind() && !parameter.isEffectRowKind();
            case TypeProjectionDescriptor ignored -> false;
            case CapturedTypeDescriptor ignored -> false;
            case FunctionDescriptor ignored -> false;
            case EffectRowDescriptor ignored -> false;
            case InferDescriptor ignored -> false;
            case NullableDescriptor nullable -> isWellFormedEffectArgument(nullable.baseType());
            case ReferenceDescriptor reference -> isWellFormedEffectArgument(reference.baseType());
            case ArrayDescriptor array -> isWellFormedEffectArgument(array.elementType());
            case GenericDescriptor generic ->
                !generic.isQualified()
                        && generic.typeParameters().stream().allMatch(TypeResolver::isWellFormedEffectArgument);
            default -> true;
        };
    }

    /// ZEP-0225: `in` is forbidden in result position. A caller cannot receive a write-only view.
    private static void validateResultType(
            final ResolutionContext context, final TypeDescriptor type, final Token where) {
        final var base = type instanceof ReferenceDescriptor reference ? reference.baseType() : type;
        if (!(base instanceof GenericDescriptor generic)) return;
        for (final var argument : generic.typeParameters()) {
            if (argument instanceof TypeProjectionDescriptor projection
                    && projection.kind() == TypeProjectionDescriptor.Kind.IN) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                        where,
                        "An 'in' projection is not allowed in result position; a caller cannot "
                                + "receive a write-only view."));
                continue;
            }
            validateResultType(context, argument, where);
        }
    }

    static TypeDescriptor validateTypeArgument(
            final ResolutionContext context,
            final TypeParameterDescriptor parameter,
            final TypeDescriptor argument,
            final Token where) {
        if (parameter.isEffectRowKind()) {
            if (EffectAliases.isAlias(context, argument)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                        where,
                        "Effect-row alias `" + argument.name() + "` cannot be used as a bare type"
                                + " argument; spell the exact row or widen the parameter's use site."));
                return EffectRows.asRow(argument);
            }
            if (!isEffectRowType(context, argument)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                        where,
                        "Type parameter '" + parameter.name()
                                + "' requires an effect-row type argument such as '{}' or '{NotFound}'."));
            }
            return EffectRows.asRow(argument);
        }
        if (!parameter.isEffectKind() && mayAdmitMutableReference(argument) && !parameter.admitsMutableArguments()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                    where,
                    "Type parameter '" + parameter.name()
                            + "' does not admit mutable-reference type argument '"
                            + TypeFormatter.format(argument) + "'."));
        }
        if (parameter.admitsImmutableArguments() && !parameter.isEffectKind()) {
            final var classification = TypeImmutability.classify(context, argument);
            if (!classification.isImmutable()) {
                final var reason = TypeImmutability.describeRefutation(context, argument);
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                        where,
                        "Type parameter '" + parameter.name()
                                + "' admits immutable type arguments only; '"
                                + TypeFormatter.format(argument) + "' is not deeply immutable"
                                + (reason == null ? "." : " because " + reason + ".")));
            }
        }
        final var actual = argument instanceof ReferenceDescriptor reference ? reference.baseType() : argument;
        final var nullable = actual instanceof NullableDescriptor
                || actual instanceof NullDescriptor
                || actual instanceof TypeParameterDescriptor typeParameter && typeParameter.admitsNullableArguments();
        if (nullable && !parameter.admitsNullableArguments()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                    where,
                    "Type parameter '" + parameter.name() + "' does not admit nullable type arguments."));
        }
        if (parameter.isEffectKind() && EffectAliases.isAlias(context, actual)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                    where,
                    "`" + actual.name() + "` is an effect-row alias; it cannot instantiate"
                            + " effect parameter '" + parameter.name()
                            + "', which denotes exactly one effect type."));
        } else if (parameter.isEffectKind() && !isEffectType(context, actual)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                    where,
                    "Type parameter '" + parameter.name() + "' requires an effect type argument."));
        } else if (parameter.isEffectKind()) {
            validateEffectApplication(context, actual, where);
        }
        return parameter.isEffectKind() ? actual : argument;
    }

    private static boolean mayAdmitMutableReference(final TypeDescriptor type) {
        var current = type;
        while (current instanceof NullableDescriptor nullable) current = nullable.baseType();
        return current instanceof ReferenceDescriptor
                || current instanceof TypeParameterDescriptor parameter && parameter.admitsMutableArguments();
    }

    private static boolean isEffectType(final ResolutionContext context, final TypeDescriptor type) {
        if (type instanceof TypeParameterDescriptor parameter) return parameter.isEffectKind();
        if (type instanceof GenericDescriptor generic) {
            final var declaration = context.classes.get(generic.baseType().name());
            return declaration != null && declaration.isEffect();
        }
        if (!(type instanceof NominalDescriptor nominal)) return false;
        final var declaration = context.classes.get(nominal.name());
        return declaration != null
                && declaration.isEffect()
                && declaration.typeParameters().isEmpty();
    }

    private static boolean isEffectRowType(final ResolutionContext context, final TypeDescriptor type) {
        return switch (type) {
            case EffectRowDescriptor row -> row.effects().stream().allMatch(effect -> isEffectType(context, effect));
            case TypeParameterDescriptor parameter -> parameter.isEffectKind() || parameter.isEffectRowKind();
            default -> isEffectType(context, type);
        };
    }

    static TypeDescriptor classType(final ResolutionContext context, final Stmt.ClassDecl declaration) {
        if (declaration.typeParameters().isEmpty())
            return TypeDescriptor.of(declaration.name().lexeme());
        return TypeDescriptor.binderGenericOf(
                TypeDescriptor.ofName(declaration.name().lexeme()), declaration.typeParameters());
    }

    static Map<TypeParameterDescriptor, TypeDescriptor> substitutionsFor(
            final ResolutionContext context,
            final List<TypeParameterDescriptor> parameters,
            final TypeDescriptor receiverType) {
        final var baseType =
                receiverType instanceof ReferenceDescriptor reference ? reference.baseType() : receiverType;
        if (!(baseType instanceof GenericDescriptor generic)
                || parameters.size() != generic.typeParameters().size()) return Map.of();
        final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        for (int i = 0; i < parameters.size(); i++) {
            final var argument = generic.typeParameters().get(i);
            if (argument instanceof TypeProjectionDescriptor projection) {
                final var upperBound = projection.kind() == TypeProjectionDescriptor.Kind.OUT
                        ? projection.bound()
                        : parameters.get(i).bounds().size() == 1
                                ? parameters.get(i).bounds().getFirst()
                                : TypeDescriptor.ofAny().toNullable();
                final var lowerBound = projection.kind() == TypeProjectionDescriptor.Kind.IN
                        ? projection.bound()
                        : TypeDescriptor.ofNever();
                substitutions.put(
                        parameters.get(i),
                        CapturedTypeDescriptor.create(context.scopeIds.nextCaptureId(), lowerBound, upperBound));
            } else {
                substitutions.put(parameters.get(i), argument);
            }
        }
        return substitutions;
    }
}
