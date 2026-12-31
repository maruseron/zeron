package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.NamespaceMembers;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.diagnostic.DiagnosticHelp;
import com.maruseron.zeron.domain.ArrayDescriptor;
import com.maruseron.zeron.domain.BindingMutability;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.GenericDescriptor;
import com.maruseron.zeron.domain.InferDescriptor;
import com.maruseron.zeron.domain.IntrinsicId;
import com.maruseron.zeron.domain.IterationProtocol;
import com.maruseron.zeron.domain.JavaClassPath;
import com.maruseron.zeron.domain.NewtypeRepresentations;
import com.maruseron.zeron.domain.NominalDescriptor;
import com.maruseron.zeron.domain.ReceiverContext;
import com.maruseron.zeron.domain.ReferenceDescriptor;
import com.maruseron.zeron.domain.ResolutionError;
import com.maruseron.zeron.domain.ResolvedIntrinsicOperation;
import com.maruseron.zeron.domain.SinkProtocol;
import com.maruseron.zeron.domain.StringDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeFormatter;
import com.maruseron.zeron.domain.TypeParameterDescriptor;
import com.maruseron.zeron.domain.TypeSubstitution;
import com.maruseron.zeron.domain.UnitDescriptor;
import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.scan.TokenType;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

public final class Resolver {
    public record DefaultMethodSelection(
            String ownerName,
            Stmt.ContractMethod method,
            FunctionDescriptor instantiatedType,
            TypeDescriptor receiverPattern) {}

    static final AtomicInteger LAMBDA_TYPE_SCOPES = new AtomicInteger(Integer.MIN_VALUE + 1_000);

    public static final Token SYNTHETIC_IDENTIFIER = new Token(TokenType.IDENTIFIER, "<synthetic>", null, -1);

    public static final Stmt SYNTHETIC_VAR =
            new Stmt.Var(SYNTHETIC_IDENTIFIER, TypeDescriptor.ofNever(), null, BindingMutability.IMMUTABLE);

    public static final Stmt SYNTHETIC_FUN = new Stmt.Function(
            SYNTHETIC_IDENTIFIER,
            List.of(),
            TypeDescriptor.functionOf("<synthetic>", TypeDescriptor.ofUnit()),
            List.of(),
            false);

    static String qualify(final String ownerPackage, final String simpleName) {
        return ownerPackage == null || ownerPackage.isEmpty() ? simpleName : ownerPackage + "." + simpleName;
    }

    static ResolutionResult resolve(final ResolutionContext context, final List<Stmt> statements) {
        return resolveUnits(context, List.of(new CompilationUnit(null, context.packageName, statements)));
    }

    static ResolutionResult resolveUnits(final ResolutionContext context, final List<CompilationUnit> units) {
        context.entrySourcePath = units.isEmpty() ? null : units.getFirst().sourcePath();
        for (final var unit : units) {
            for (final var entry : NamespaceMembers.flatten(unit.declarations())) {
                final var declaration = entry.declaration();
                if (declaration instanceof Stmt.AnnotationDeclaration annotation) {
                    final var simpleName = annotation
                            .name()
                            .lexeme()
                            .substring(annotation.name().lexeme().lastIndexOf('.') + 1);
                    final var packageAndNamespace = entry.namespaceName() == null
                            ? unit.packageName()
                            : unit.packageName().isEmpty()
                                    ? entry.namespaceName()
                                    : unit.packageName() + "." + entry.namespaceName();
                    final var qualifiedName =
                            packageAndNamespace.isEmpty() ? simpleName : packageAndNamespace + "." + simpleName;
                    context.annotationDeclarations.putIfAbsent(qualifiedName, annotation);
                }
                if (declaration instanceof Stmt.ClassDecl
                        || declaration instanceof Stmt.ContractDecl
                        || declaration instanceof Stmt.SumDecl
                        || declaration instanceof Stmt.ProductDecl
                        || declaration instanceof Stmt.NewtypeDecl) {
                    final var declarationName = declarationName(declaration);
                    if (declarationName != null) {
                        context.typePackages.put(declarationName.lexeme(), unit.packageName());
                    }
                }
                if (declarationName(declaration) != null
                        && (declaration instanceof Stmt.FunctionDeclaration || declaration instanceof Stmt.Var)) {
                    final var qualifiedName = entry.namespaceName() == null
                            ? qualify(
                                    unit.packageName(),
                                    declarationName(declaration).lexeme())
                            : NamespaceMembers.qualifiedName(
                                    unit.packageName(),
                                    entry.namespaceName(),
                                    declarationName(declaration).lexeme());
                    context.declarationPackages.put(qualifiedName, unit.packageName());
                    if (entry.namespaceName() != null) {
                        context.namespaceMemberPackages.put(qualifiedName, unit.packageName());
                    }
                }
                context.sourcePathsByDeclaration.put(declaration, unit.sourcePath());
                if (entry.namespaceName() != null) {
                    context.namespaceNamesByDeclaration.put(declaration, entry.namespaceName());
                    context.namespaces.add(
                            unit.packageName().isEmpty()
                                    ? entry.namespaceName()
                                    : unit.packageName() + "." + entry.namespaceName());
                }
                final var name = declarationName(declaration);
                if (name != null) context.sourcePathsByToken.put(name, unit.sourcePath());
            }
        }
        for (final var unit : units) {
            context.currentSourcePath = unit.sourcePath();
            for (final var entry : NamespaceMembers.flatten(unit.declarations())) {
                final var declaration = entry.declaration();
                if (declaration instanceof Stmt.ClassDecl classDeclaration) {
                    attempt(
                            context,
                            () -> context.declarationRegistrar.registerTypes(
                                    unit.packageName(), List.of(classDeclaration)));
                } else if (declaration instanceof Stmt.ContractDecl contractDeclaration) {
                    attempt(
                            context,
                            () -> context.declarationRegistrar.registerTypes(
                                    unit.packageName(), List.of(contractDeclaration)));
                } else if (declaration instanceof Stmt.SumDecl sumDeclaration) {
                    attempt(
                            context,
                            () -> context.declarationRegistrar.registerTypes(
                                    unit.packageName(), List.of(sumDeclaration)));
                } else if (declaration instanceof Stmt.ProductDecl productDeclaration) {
                    attempt(
                            context,
                            () -> context.declarationRegistrar.registerTypes(
                                    unit.packageName(), List.of(productDeclaration)));
                } else if (declaration instanceof Stmt.NewtypeDecl newtypeDeclaration) {
                    attempt(
                            context,
                            () -> context.declarationRegistrar.registerTypes(
                                    unit.packageName(), List.of(newtypeDeclaration)));
                } else if (declaration instanceof Stmt.EffectAliasDecl aliasDeclaration) {
                    attempt(
                            context,
                            () -> context.declarationRegistrar.registerTypes(
                                    unit.packageName(), List.of(aliasDeclaration)));
                } else if (declaration instanceof Stmt.ExternalClass externalClass) {
                    attempt(
                            context,
                            () -> context.declarationRegistrar.registerTypes(
                                    unit.packageName(), List.of(externalClass)));
                }
            }
        }
        for (var unitIndex = 0; unitIndex < units.size(); unitIndex++) {
            final var unit = units.get(unitIndex);
            context.packageName = unit.packageName();
            context.currentSourcePath = unit.sourcePath();
            context.currentImports = context.importResolver.provisionalTypeEnvironment(unit);
            for (final var entry : NamespaceMembers.flatten(unit.declarations())) {
                final var declaration = entry.declaration();
                if (declaration instanceof Stmt.Var variable) {
                    attempt(
                            context,
                            () -> context.declarationRegistrar.registerTopLevelValue(
                                    unit, variable, entry.namespaceName()));
                }
                if (!(declaration instanceof Stmt.FunctionDeclaration function)) continue;
                TypeResolver.resolveTypeNames(context, function.typeDescriptor(), function.name());
                if (function instanceof Stmt.ExtensionMethod extension) {
                    TypeResolver.resolveTypeNames(context, extension.receiverType(), function.name());
                }
                if (unitIndex > 0 && function.typeDescriptor().returnType() instanceof InferDescriptor) {
                    attempt(
                            context,
                            () -> context.diagnostics.abort(new ResolutionError(
                                    DiagnosticCatalog.INVALID_DECLARATION_OR_PROGRAM_STRUCTURE,
                                    function.name(),
                                    "Non-entry compilation-unit functions require an explicit return type.")));
                    continue;
                }
                if (!(function.typeDescriptor().returnType() instanceof InferDescriptor)) {
                    attempt(
                            context,
                            () -> context.declarationRegistrar.registerFunction(
                                    unit.packageName(), entry.namespaceName(), function));
                }
            }
        }
        for (final var value : context.topLevelValues.entrySet()) {
            if (context.functions.containsKey(value.getKey())) {
                context.currentSourcePath = context.sourcePath(value.getValue());
                attempt(
                        context,
                        () -> context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME,
                                value.getValue().name(),
                                "A top-level function and value cannot share the name '" + value.getKey() + "'.")));
            }
        }
        final var importsByUnit = new IdentityHashMap<CompilationUnit, ImportResolver.ImportEnvironment>();
        final var invalidAliasesByUnit = new IdentityHashMap<CompilationUnit, Set<String>>();
        for (final var unit : units) {
            context.packageName = unit.packageName();
            context.currentSourcePath = unit.sourcePath();
            final var validation = context.importResolver.validate(unit);
            importsByUnit.put(unit, validation.environment());
            invalidAliasesByUnit.put(unit, validation.invalidAliases());
            validation.errors().forEach(error -> context.diagnostics.record(error, unit.sourcePath()));
        }
        for (final var unit : units) {
            context.packageName = unit.packageName();
            context.currentSourcePath = unit.sourcePath();
            context.currentImports = importsByUnit.get(unit);
            context.invalidImportAliases = invalidAliasesByUnit.get(unit);
            for (final var entry : NamespaceMembers.flatten(unit.declarations())) {
                TypeResolver.resolveTypeNames(context, entry.declaration());
                if (entry.declaration() instanceof Stmt.AnnotationDeclaration annotation) {
                    for (final var parameter : annotation.parameters()) {
                        TypeResolver.resolveTypeNames(context, parameter.type(), parameter.name());
                        if (parameter.defaultValue() != null) {
                            attempt(context, () -> AnnotationResolver.validateDefault(context, unit, parameter));
                        }
                    }
                }
            }
        }
        // Aliases see qualified member names, so they resolve after the name-resolution pass and
        // before any declaration validation expands a row.
        for (final var unit : units) {
            context.packageName = unit.packageName();
            context.currentSourcePath = unit.sourcePath();
            context.currentImports = importsByUnit.get(unit);
            context.invalidImportAliases = invalidAliasesByUnit.get(unit);
            for (final var entry : NamespaceMembers.flatten(unit.declarations())) {
                if (entry.declaration() instanceof Stmt.EffectAliasDecl alias) {
                    attempt(context, () -> EffectAliases.resolveDeclaration(context, alias));
                }
            }
        }
        AnnotationResolver.validate(context, units);
        TypeClassEvidence.synthesizeDelegatingClassHktImplementations(context);
        for (final var classDeclaration : context.classes.values()) {
            for (final var witness : classDeclaration.higherKindedImplementations()) {
                for (final var method : witness.methods()) {
                    context.higherKindedImplementationOwners.put(
                            method.implementation(), classDeclaration.name().lexeme());
                }
            }
        }
        for (final var unit : units) {
            context.packageName = unit.packageName();
            context.currentSourcePath = unit.sourcePath();
            context.currentImports = importsByUnit.get(unit);
            context.invalidImportAliases = invalidAliasesByUnit.get(unit);
            for (final var entry : NamespaceMembers.flatten(unit.declarations())) {
                if (entry.declaration() instanceof Stmt.ExternalClass externalClass) {
                    attempt(
                            context,
                            () -> context.declarationRegistrar.validateExternalClass(
                                    externalClass,
                                    qualify(
                                            unit.packageName(),
                                            externalClass.name().lexeme())));
                }
            }
        }
        for (final var unit : units) {
            context.packageName = unit.packageName();
            context.currentSourcePath = unit.sourcePath();
            context.currentImports = importsByUnit.get(unit);
            context.invalidImportAliases = invalidAliasesByUnit.get(unit);
            for (final var entry : NamespaceMembers.flatten(unit.declarations())) {
                if (entry.declaration() instanceof Stmt.ExternalClass externalClass) {
                    final var javaClass = context.javaClassPath.find(externalClass.javaBinaryName());
                    if (javaClass == null) continue;
                    for (final var method : externalClass.methods()) {
                        final var javaMethod = javaClass.methods().stream()
                                .filter(candidate -> DeclarationRegistry.matchesExternalMethod(method, candidate))
                                .findFirst()
                                .orElse(null);
                        if (javaMethod != null) {
                            attempt(
                                    context,
                                    () -> MemberInteropResolver.validateExternalExceptionMappings(
                                            context, method, javaMethod));
                        }
                    }
                    for (final var constructor : externalClass.constructors()) {
                        constructor
                                .parameterTypes()
                                .forEach(parameterType ->
                                        TypeResolver.resolveTypeNames(context, parameterType, constructor.name()));
                        final var javaConstructor = javaClass.methods().stream()
                                .filter(candidate ->
                                        DeclarationRegistry.matchesExternalConstructor(constructor, candidate))
                                .findFirst()
                                .orElse(null);
                        if (javaConstructor != null) {
                            attempt(
                                    context,
                                    () -> MemberInteropResolver.validateExternalExceptionMappings(
                                            context, constructor, javaConstructor));
                        }
                    }
                } else if (entry.declaration() instanceof Stmt.ExternalFunction externalFunction) {
                    attempt(context, () -> {
                        final var binding = context.externalFunctionBindings.get(externalFunction);
                        if (binding == null) return;
                        final var mappings = MemberInteropResolver.resolveExternalFunctionExceptionMappings(
                                context, externalFunction);
                        context.externalFunctionBindings.put(externalFunction, binding.withExceptionMappings(mappings));
                    });
                }
            }
        }
        for (final var unit : units) {
            context.packageName = unit.packageName();
            context.currentSourcePath = unit.sourcePath();
            context.currentImports = importsByUnit.get(unit);
            context.invalidImportAliases = invalidAliasesByUnit.get(unit);
            for (final var entry : NamespaceMembers.flatten(unit.declarations())) {
                final var declaration = entry.declaration();
                final var contractUses = declaration instanceof Stmt.ClassDecl classDeclaration
                        ? java.util.stream.Stream.concat(
                                        classDeclaration.contractUses().stream(),
                                        classDeclaration.higherKindedContractUses().stream())
                                .toList()
                        : declaration instanceof Stmt.ContractDecl contractDeclaration
                                ? java.util.stream.Stream.concat(
                                                contractDeclaration.requiredContracts().stream(),
                                                contractDeclaration.permittedClasses().stream())
                                        .toList()
                                : List.<Stmt.ContractUse>of();
                for (final var contractUse : contractUses) {
                    attempt(
                            context,
                            () -> contractUse.resolveName(TypeResolver.resolveTypeName(
                                    context, contractUse.name().lexeme(), contractUse.name())));
                }
            }
        }
        for (final var unit : units) {
            context.packageName = unit.packageName();
            context.currentSourcePath = unit.sourcePath();
            context.currentImports = importsByUnit.get(unit);
            context.invalidImportAliases = invalidAliasesByUnit.get(unit);
            for (final var entry : NamespaceMembers.flatten(unit.declarations())) {
                if (entry.declaration() instanceof Stmt.Witness witness) {
                    attempt(context, () -> TypeClassEvidence.register(context, witness, unit.packageName()));
                }
            }
            for (final var entry : NamespaceMembers.flatten(unit.declarations())) {
                if (!(entry.declaration() instanceof Stmt.ClassDecl
                        || entry.declaration() instanceof Stmt.SumDecl
                        || entry.declaration() instanceof Stmt.ProductDecl
                        || entry.declaration() instanceof Stmt.NewtypeDecl)) continue;
                attempt(
                        context,
                        () -> TypeClassEvidence.registerDerived(context, entry.declaration(), unit.packageName()));
            }
        }
        final var reportedWitnessPairs = new HashSet<Long>();
        final var reportedCanonicalProviders = new HashSet<Stmt.Witness>();
        for (final var unit : units) {
            context.packageName = unit.packageName();
            context.currentSourcePath = unit.sourcePath();
            context.currentImports = importsByUnit.get(unit);
            context.invalidImportAliases = invalidAliasesByUnit.get(unit);
            for (final var error : TypeClassEvidence.activeOverlapErrors(context, reportedWitnessPairs)) {
                attempt(context, () -> {
                    throw error;
                });
            }
            for (final var error : TypeClassEvidence.canonicalDeclarationErrors(context, reportedCanonicalProviders)) {
                attempt(context, () -> {
                    throw error;
                });
            }
            for (final var error : TypeClassEvidence.witnessImportErrors(context, units)) {
                attempt(context, () -> {
                    throw error;
                });
            }
        }
        for (final var unit : units) {
            context.packageName = unit.packageName();
            context.currentSourcePath = unit.sourcePath();
            context.currentImports = importsByUnit.get(unit);
            context.invalidImportAliases = invalidAliasesByUnit.get(unit);
            for (final var entry : NamespaceMembers.flatten(unit.declarations())) {
                final var declaration = entry.declaration();
                if (!(declaration instanceof Stmt.Var variable)) continue;
                if (variable.type() instanceof InferDescriptor) continue;
                final var symbol = context.topLevelTokensByDeclaration.get(variable);
                if (symbol != null && !context.symbols.containsSymbol(symbol)) {
                    attempt(
                            context,
                            () -> context.symbols.declareSymbol(
                                    variable, symbol, variable.type(), variable.mutability()));
                }
            }
        }
        List<TopLevelValuePlanner.SourceValue> valueOrder;
        try {
            valueOrder = context.topLevelValuePlanner.resolutionOrder(units);
        } catch (final ResolutionError error) {
            context.diagnostics.record(error, context.sourcePath(error.token));
            valueOrder = List.of();
            context.recoverAfterDeclarationFailure();
        }
        for (final var sourceValue : valueOrder) {
            context.packageName = sourceValue.unit().packageName();
            context.currentSourcePath = sourceValue.unit().sourcePath();
            context.currentImports = importsByUnit.get(sourceValue.unit());
            context.invalidImportAliases = invalidAliasesByUnit.get(sourceValue.unit());
            context.currentNamespaceName = context.namespaceNamesByDeclaration.get(sourceValue.declaration());
            if (!attempt(context, () -> resolve(context, sourceValue.declaration()))) {
                final var symbol = context.topLevelTokensByDeclaration.get(sourceValue.declaration());
                if (symbol != null) context.symbols.removeGlobalSymbol(symbol, sourceValue.declaration());
            }
            context.currentNamespaceName = null;
        }
        PredicateResolver.resolveAll(context, units, importsByUnit, invalidAliasesByUnit);
        ParameterRefinementResolver.resolveAll(context, units, importsByUnit, invalidAliasesByUnit);
        ReturnRefinementResolver.resolveAll(context, units, importsByUnit, invalidAliasesByUnit);
        CheckedImmutability.validateAll(context, units);
        for (final var unit : units) {
            context.packageName = unit.packageName();
            context.currentSourcePath = unit.sourcePath();
            context.currentImports = importsByUnit.get(unit);
            context.invalidImportAliases = invalidAliasesByUnit.get(unit);
            if (unit.metadataOnly()) continue;
            for (final var entry : NamespaceMembers.flatten(unit.declarations())) {
                final var statement = entry.declaration();
                if (!(statement instanceof Stmt.Var)
                        && !(statement instanceof Stmt.ExternalClass)
                        && !(statement instanceof Stmt.Witness)) {
                    context.currentNamespaceName = entry.namespaceName();
                    attempt(context, () -> resolve(context, statement));
                }
            }
            context.currentNamespaceName = null;
        }
        ReifiedTypeArguments.finalizeInferredMarkers(context);
        WarningAnalysis.analyze(context, units);
        for (final var lambda : context.resolvedLambdas) {
            if (LambdaResolver.containsInfer(context, lambda.getType())) {
                context.diagnostics.record(
                        ResolutionError.withHelp(
                                DiagnosticCatalog.TYPE_INFERENCE_FAILURE,
                                lambda.arrow,
                                "Cannot infer the lambda's function type.",
                                new DiagnosticHelp("Add an explicit function type annotation to the binding.")),
                        lambda.arrow.span().sourcePath());
            }
        }
        context.diagnostics.debug(() -> "resolution finished successfully with symbol table: \n" + context.symbols);
        final var entryPoint = resolveEntryPoint(context, units, importsByUnit);
        final var errors = new ArrayList<>(context.diagnostics.snapshot());
        errors.addAll(context.diagnostics.drainLintErrors());
        final var visibleClasses = new LinkedHashMap<>(context.classes);
        visibleClasses.remove("zeron.runtime.Cont");
        return new ResolutionResult(
                entryPoint,
                context.symbols,
                context.types,
                errors,
                visibleClasses,
                context.contracts,
                context.sums,
                context.products,
                context.newtypes,
                context.topLevelTokensByDeclaration,
                context.externalFunctionBindings,
                context.typePackages,
                context.functionSymbolTokens,
                context.functionNamesByDeclaration,
                context.iterationElementTypes,
                context.iterationProtocols,
                context.packageName,
                context.extensionMethods.values().stream().flatMap(List::stream).toList(),
                context.referenceTargets,
                context.referenceTypes,
                context.loopRangeDetails,
                context.callSiteFunctionTypes,
                context.diagnostics.warnings(),
                context.typeClassWitnesses.stream()
                        .map(TypeClassEvidence.WitnessEntry::declaration)
                        .toList(),
                predicateEncodings(context),
                predicateDisplays(context),
                new IdentityHashMap<>(context.parameterRefinementDetails),
                parameterRefinementFormulas(context),
                parameterRefinementEncodings(context),
                context.requiredContractMethodSlots,
                new IdentityHashMap<>(context.returnRefinementDetails),
                returnRefinementEncodings(context));
    }

    private static ResolutionResult.EntryPoint resolveEntryPoint(
            final ResolutionContext context,
            final List<CompilationUnit> units,
            final Map<CompilationUnit, ImportResolver.ImportEnvironment> importsByUnit) {
        if (units.isEmpty()) return null;
        final var entryUnit = units.getFirst();
        context.packageName = entryUnit.packageName();
        context.currentImports = importsByUnit.get(entryUnit);
        context.currentSourcePath = entryUnit.sourcePath();
        final var mains = NamespaceMembers.flatten(entryUnit.declarations()).stream()
                .filter(member -> member.namespaceName() == null)
                .map(NamespaceMembers.Member::declaration)
                .filter(Stmt.Function.class::isInstance)
                .map(Stmt.Function.class::cast)
                .filter(function -> function.name().lexeme().equals("main"))
                .toList();
        if (mains.isEmpty()) return null;

        final var zeroArgument = new ArrayList<Stmt.Function>();
        final var withArguments = new ArrayList<Stmt.Function>();
        for (final var main : mains) {
            if (!main.typeDescriptor().typeParameters().isEmpty()) {
                entryError(context, main.name(), "Entry point 'main' cannot declare type parameters.");
                continue;
            }
            if (main.typeDescriptor().parameters().isEmpty()) {
                zeroArgument.add(main);
            } else if (main.typeDescriptor().parameters().size() == 1
                    && main.typeDescriptor().parameters().getFirst() instanceof ArrayDescriptor array
                    && array.elementType() instanceof StringDescriptor) {
                withArguments.add(main);
            } else {
                entryError(
                        context,
                        main.name(),
                        "Entry point 'main' must have no parameters or one Array<String> parameter.");
            }
        }
        for (final var candidates : List.of(zeroArgument, withArguments)) {
            if (candidates.size() > 1) {
                entryError(
                        context,
                        candidates.get(1).name(),
                        "Multiple entry points named 'main' have the same parameter shape.");
            }
        }
        final var selected =
                withArguments.isEmpty() ? zeroArgument.stream().findFirst().orElse(null) : withArguments.getFirst();
        if (selected == null) return null;
        final var passArguments = !withArguments.isEmpty();
        if (!zeroArgument.isEmpty()
                && !withArguments.isEmpty()
                && !effectiveEntryType(context, zeroArgument.getFirst())
                        .returnType()
                        .equals(effectiveEntryType(context, withArguments.getFirst())
                                .returnType())) {
            entryError(
                    context,
                    selected.name(),
                    "The zero-argument and Array<String> 'main' forms return different entry value types.");
        }
        final var valueType = effectiveEntryType(context, selected).returnType();
        if (valueType instanceof UnitDescriptor) {
            return new ResolutionResult.EntryPoint(selected, passArguments, valueType, null, context.entryAwaits);
        }
        final var evidence = TypeClassEvidence.selectEntryEvidence(context, valueType, selected.name());
        if (evidence == null) {
            entryError(
                    context,
                    selected.name(),
                    "Entry point 'main' returns '" + TypeFormatter.format(valueType)
                            + "', but no Main<" + TypeFormatter.format(valueType)
                            + "> evidence is available. Declare a witness for that type or return Unit.");
        }
        return new ResolutionResult.EntryPoint(selected, passArguments, valueType, evidence, context.entryAwaits);
    }

    private static FunctionDescriptor effectiveEntryType(final ResolutionContext context, final Stmt.Function main) {
        if (!(main.typeDescriptor().returnType() instanceof InferDescriptor)) {
            return main.typeDescriptor();
        }
        final var symbol = MemberInteropResolver.functionSymbolToken(context, main.name());
        final var resolved = context.symbols.getFunctionType(symbol);
        return resolved instanceof FunctionDescriptor function ? function : main.typeDescriptor();
    }

    private static void entryError(final ResolutionContext context, final Token token, final String message) {
        context.diagnostics.record(
                new ResolutionError(DiagnosticCatalog.INVALID_DECLARATION_OR_PROGRAM_STRUCTURE, token, message),
                context.entrySourcePath);
    }

    private static Map<Stmt.Function, String> predicateEncodings(final ResolutionContext context) {
        final var encodings = new IdentityHashMap<Stmt.Function, String>();
        context.predicateInfos.forEach((function, info) -> {
            if (function.predicate() && info.encoding() != null) {
                encodings.put(function, info.encoding());
            }
        });
        return encodings;
    }

    private static Map<Stmt.FunctionDeclaration, List<com.maruseron.zeron.verify.Formula>> parameterRefinementFormulas(
            final ResolutionContext context) {
        final var formulas = new IdentityHashMap<Stmt.FunctionDeclaration, List<com.maruseron.zeron.verify.Formula>>();
        context.parameterRefinements.forEach((declaration, info) -> {
            if (info.metadataKnown()
                    && !info.formulas().isEmpty()
                    && info.formulas().stream().anyMatch(java.util.Objects::nonNull)) {
                formulas.put(declaration, info.formulas());
            }
        });
        return formulas;
    }

    private static Map<Stmt.FunctionDeclaration, List<String>> parameterRefinementEncodings(
            final ResolutionContext context) {
        final var encodings = new IdentityHashMap<Stmt.FunctionDeclaration, List<String>>();
        context.parameterRefinements.forEach((declaration, info) -> {
            if (info.metadataKnown() && info.formulas().stream().anyMatch(java.util.Objects::nonNull)) {
                encodings.put(declaration, info.encodings());
            }
        });
        return encodings;
    }

    private static Map<Stmt.FunctionDeclaration, String> returnRefinementEncodings(final ResolutionContext context) {
        final var encodings = new IdentityHashMap<Stmt.FunctionDeclaration, String>();
        context.returnRefinements.forEach((declaration, info) -> {
            if (info.encoding() != null) encodings.put(declaration, info.encoding());
        });
        return encodings;
    }

    private static Map<Token, String> predicateDisplays(final ResolutionContext context) {
        final var displays = new IdentityHashMap<Token, String>();
        context.predicateInfos.forEach((function, info) -> {
            if (function.predicate() && info.display() != null) {
                displays.put(function.name(), info.display());
            }
        });
        return displays;
    }

    static boolean attempt(final ResolutionContext context, final Runnable operation) {
        try {
            operation.run();
            return true;
        } catch (final SkipResolutionUnit _) {
            context.recoverAfterDeclarationFailure();
            return false;
        } catch (final ResolutionError error) {
            context.diagnostics.record(error, context.currentSourcePath);
            context.recoverAfterDeclarationFailure();
            return false;
        } catch (final JavaClassPath.MetadataException error) {
            final var token = new Token(TokenType.IDENTIFIER, error.binaryName(), null, 1);
            final var diagnostic = new ResolutionError(
                    DiagnosticCatalog.UNSUPPORTED_OR_INVALID_JAVA_INTEROP,
                    token,
                    error.getMessage(),
                    context.currentSourcePath);
            context.diagnostics.record(diagnostic, context.currentSourcePath);
            context.recoverAfterDeclarationFailure();
            return false;
        }
    }

    static boolean attemptMember(final ResolutionContext context, final Runnable operation) {
        final var scopeDepth = context.symbols.scopeDepth();
        final var frame = context.frame.checkpoint();
        try {
            operation.run();
            return true;
        } catch (final SkipResolutionUnit _) {
            recoverAfterMemberFailure(context, scopeDepth, frame);
            return false;
        } catch (final ResolutionError error) {
            context.diagnostics.record(error, context.currentSourcePath);
            recoverAfterMemberFailure(context, scopeDepth, frame);
            return false;
        } catch (final JavaClassPath.MetadataException error) {
            final var token = new Token(TokenType.IDENTIFIER, error.binaryName(), null, 1);
            final var diagnostic = new ResolutionError(
                    DiagnosticCatalog.UNSUPPORTED_OR_INVALID_JAVA_INTEROP,
                    token,
                    error.getMessage(),
                    context.currentSourcePath);
            context.diagnostics.record(diagnostic, context.currentSourcePath);
            recoverAfterMemberFailure(context, scopeDepth, frame);
            return false;
        }
    }

    private static void recoverAfterMemberFailure(
            final ResolutionContext context, final int scopeDepth, final FunctionResolutionFrame.Checkpoint frame) {
        final var currentDepth = context.symbols.scopeDepth();
        if (currentDepth < scopeDepth) {
            throw new IllegalStateException("Member resolution unwound a scope owned by its enclosing declaration.");
        }
        context.symbols.unwindScopesTo(scopeDepth);
        context.frame.restore(frame);
    }

    private static Token declarationName(final Stmt declaration) {
        return switch (declaration) {
            case Stmt.ClassDecl classDeclaration -> classDeclaration.name();
            case Stmt.ContractDecl contractDeclaration -> contractDeclaration.name();
            case Stmt.SumDecl sumDeclaration -> sumDeclaration.name();
            case Stmt.ProductDecl productDeclaration -> productDeclaration.name();
            case Stmt.NewtypeDecl newtypeDeclaration -> newtypeDeclaration.name();
            case Stmt.EffectAliasDecl aliasDeclaration -> aliasDeclaration.name();
            case Stmt.ExternalClass externalClass -> externalClass.name();
            case Stmt.Witness witness -> witness.name();
            case Stmt.FunctionDeclaration function -> function.name();
            case Stmt.Var variable -> variable.name();
            default -> null;
        };
    }

    static void resolveContract(final ResolutionContext context, final Stmt.ContractDecl contract) {
        DeclarationResolver.resolveContract(context, contract);
    }

    static void resolveClass(final ResolutionContext context, final Stmt.ClassDecl declaration) {
        DeclarationResolver.resolveClass(context, declaration);
    }

    static Resolver.DefaultMethodSelection defaultMethodFor(
            final ResolutionContext context,
            final Stmt.ClassDecl declaration,
            final Stmt.ContractUse requiredUse,
            final Stmt.ContractMethod required) {
        return DeclarationResolver.defaultMethodFor(context, declaration, requiredUse, required);
    }

    static void validateFunctionTypes(
            final ResolutionContext context, final FunctionDescriptor function, final Token where) {
        TypeResolver.validateFunctionTypes(context, function, where);
    }

    static void validateTypeParameterBound(
            final ResolutionContext context, final TypeParameterDescriptor parameter, final Token where) {
        TypeResolver.validateTypeParameterBound(context, parameter, where);
    }

    static void validateType(final ResolutionContext context, final TypeDescriptor type, final Token where) {
        TypeResolver.validateType(context, type, where);
    }

    static TypeDescriptor classType(final ResolutionContext context, final Stmt.ClassDecl declaration) {
        return TypeResolver.classType(context, declaration);
    }

    static Map<TypeParameterDescriptor, TypeDescriptor> substitutionsFor(
            final ResolutionContext context,
            final List<TypeParameterDescriptor> parameters,
            final TypeDescriptor receiverType) {
        return TypeResolver.substitutionsFor(context, parameters, receiverType);
    }

    private static void resolve(final ResolutionContext context, final Stmt stmt) {
        context.statementResolver.resolve(stmt);
    }

    static void resolveStmts(final ResolutionContext context, final List<Stmt> statements) {
        context.statementResolver.resolveStatements(statements);
    }

    static TypeDescriptor resolveExpression(final ResolutionContext context, final Expr expression) {
        return ExpressionFlowResolver.resolveExpression(context, expression);
    }

    static StatementResolver.ConditionFlows resolveCondition(
            final ResolutionContext context, final Expr expression, final FlowState incoming, final Token where) {
        return ExpressionFlowResolver.resolveCondition(context, expression, incoming, where);
    }

    static TypeDescriptor resolveMemberCall(final ResolutionContext context, final Expr.MemberCall call) {
        return MemberInteropResolver.resolveMemberCall(context, call);
    }

    static TypeDescriptor resolveProperty(final ResolutionContext context, final Expr.Property property) {
        return MemberInteropResolver.resolveProperty(context, property);
    }

    static String resolveFunctionName(final ResolutionContext context, final String name, final Token where) {
        return MemberInteropResolver.resolveFunctionName(context, name, where);
    }

    static Token resolveTopLevelValueSymbol(final ResolutionContext context, final Token name) {
        return MemberInteropResolver.resolveTopLevelValueSymbol(context, name);
    }

    static TypeDescriptor resolveArgument(
            final ResolutionContext context, final Expr argument, final TypeDescriptor expectedType) {
        return MemberInteropResolver.resolveArgument(context, argument, expectedType);
    }

    static FunctionDescriptor generalizeLambda(
            final ResolutionContext context, final Expr.Lambda lambda, final FunctionDescriptor inferredType) {
        return LambdaResolver.generalizeLambda(context, lambda, inferredType);
    }

    static FunctionDescriptor resolveLambda(
            final ResolutionContext context, final Expr.Lambda lambda, final FunctionDescriptor expectedType) {
        return LambdaResolver.resolveLambda(context, lambda, expectedType);
    }

    static void resolveFunction(final ResolutionContext context, final Stmt.Function function) {
        LambdaResolver.resolveFunction(context, function);
    }

    static String className(final ResolutionContext context, final TypeDescriptor type) {
        var baseType = type instanceof ReferenceDescriptor reference ? reference.baseType() : type;
        if (baseType instanceof GenericDescriptor generic) baseType = generic.baseType();
        return baseType instanceof NominalDescriptor nominal ? nominal.name() : "";
    }

    static void ensureTypeAccessible(
            final ResolutionContext context, final String name, final Token where, final boolean isPublic) {
        if (!packageOf(name).equals(context.packageName)
                && !isPublic
                && !context.currentImports.types().containsValue(name)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INACCESSIBLE_DECLARATION, where, "Type '" + name + "' is not public."));
        }
    }

    static String packageOf(final String qualifiedName) {
        final var separator = qualifiedName.lastIndexOf('.');
        return separator < 0 ? "" : qualifiedName.substring(0, separator);
    }

    static String simpleName(final String qualifiedName) {
        final var separator = qualifiedName.lastIndexOf('.');
        return separator < 0 ? qualifiedName : qualifiedName.substring(separator + 1);
    }

    static void beginScope(final ResolutionContext context) {
        context.symbols.beginScope();
    }

    static void endScope(final ResolutionContext context) {
        context.symbols.endScope();
    }

    static void declare(
            final ResolutionContext context,
            final Stmt declaration,
            final Token name,
            final TypeDescriptor type,
            final BindingMutability mutability) {
        context.symbols.declareSymbol(declaration, name, type, mutability);
        context.recordDeclarationType(name, type);
    }

    /// Declares a compiler-generated capture binding. Its name comes from an enclosing local, so it
    /// is not user-authored shadowing and must not produce a shadowing warning.
    static void declareCapture(final ResolutionContext context, final Token name, final TypeDescriptor type) {
        context.symbols.declareSymbol(SYNTHETIC_VAR, name, type, BindingMutability.IMMUTABLE, false);
        context.recordDeclarationType(name, type);
    }

    static void define(final ResolutionContext context, final Token name) {
        context.symbols.define(name);
    }

    static TypeDescriptor arrayElementType(
            final ResolutionContext context, final TypeDescriptor resultType, final Token where) {
        return IntrinsicResolver.arrayElementType(context, resultType, where);
    }

    static ArrayDescriptor resolveArrayType(
            final ResolutionContext context, final TypeDescriptor type, final Token where) {
        return IntrinsicResolver.resolveArrayType(context, type, where);
    }

    static ResolvedIntrinsicOperation resolveIntrinsic(
            final ResolutionContext context,
            final IntrinsicId id,
            final List<TypeDescriptor> typeArguments,
            final List<TypeDescriptor> argumentTypes,
            final Token where) {
        return IntrinsicResolver.resolveIntrinsic(context, id, typeArguments, argumentTypes, where);
    }

    static TypeDescriptor ensureReturns(
            final ResolutionContext context,
            final Token where,
            final TypeDescriptor expectedType,
            final List<Stmt> statements) {
        var currentType = expectedType;
        for (final var statement : statements) {
            if (statement instanceof Stmt.Return(Expr value, Token location)) {
                final var returnType =
                        value == null ? TypeDescriptor.ofUnit() : resolveArgument(context, value, expectedType);
                if (currentType instanceof InferDescriptor) currentType = returnType;
                else ensureAssignable(context, currentType, returnType, location == null ? where : location);
            }
        }
        return currentType instanceof InferDescriptor ? TypeDescriptor.ofUnit() : currentType;
    }

    static void ensureReturnsOnAllPaths(
            final ResolutionContext context, final Token where, final TypeDescriptor returnType) {
        if (!context.frame.flowState.isReachable()) return;
        if (returnType instanceof UnitDescriptor || returnType instanceof InferDescriptor) return;
        context.diagnostics.abort(new ResolutionError(
                DiagnosticCatalog.INVALID_CONTROL_FLOW_OR_INITIALIZATION_FLOW,
                where,
                "A function with a non-Unit return type must return a value on every normal path."));
    }

    static TypeDescriptor ensureExact(
            final ResolutionContext context,
            final Token where,
            final TypeDescriptor typeA,
            final TypeDescriptor typeB) {
        return context.typeCompatibility.ensureExact(context.diagnostics, where, typeA, typeB);
    }

    static TypeDescriptor ensureCommonParent(
            final ResolutionContext context,
            final Token where,
            final TypeDescriptor typeA,
            final TypeDescriptor typeB) {
        return context.typeCompatibility.ensureCommonParent(where, typeA, typeB);
    }

    static TypeDescriptor ensureAssignable(
            final ResolutionContext context, TypeDescriptor expectedType, TypeDescriptor resolvedType) {
        return ensureAssignable(context, expectedType, resolvedType, SYNTHETIC_IDENTIFIER);
    }

    static TypeDescriptor ensureAssignable(
            final ResolutionContext context, TypeDescriptor expectedType, TypeDescriptor resolvedType, Token where) {
        if (context.representationContext) {
            expectedType = NewtypeRepresentations.resolve(expectedType);
            resolvedType = NewtypeRepresentations.resolve(resolvedType);
        }
        return context.typeCompatibility.ensureAssignable(context.diagnostics, expectedType, resolvedType, where);
    }

    static boolean isContractProjection(
            final ResolutionContext context, final TypeDescriptor expectedType, final TypeDescriptor resolvedType) {
        return context.typeCompatibility.isContractProjection(expectedType, resolvedType);
    }

    static void ensureBoolean(final ResolutionContext context, TypeDescriptor type) {
        ensureBoolean(context, type, SYNTHETIC_IDENTIFIER);
    }

    static void ensureBoolean(final ResolutionContext context, TypeDescriptor type, Token where) {
        context.typeCompatibility.ensureBoolean(context.diagnostics, type, where);
    }

    static void ensureIterable(final ResolutionContext context, final TypeDescriptor type) {
        ensureIterable(context, type, SYNTHETIC_IDENTIFIER);
    }

    static TypeDescriptor ensureIterable(
            final ResolutionContext context, final TypeDescriptor type, final Token where) {
        return ensureIterable(context, type, where, ContainerQualifiers.isScoped(type));
    }

    static TypeDescriptor ensureIterable(
            final ResolutionContext context, final TypeDescriptor type, final Token where, final boolean scoped) {
        final var arrayType = type instanceof ReferenceDescriptor reference ? reference.baseType() : type;
        if (arrayType.isNullableTypeParameter()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.NULLABLE_TYPE_PARAMETER_REQUIRES_NULL_CHECK,
                    where,
                    "`" + where.lexeme() + "` has type `" + arrayType.name()
                            + "`, which may be null. Check it against `null` before using it."));
        }
        if (arrayType instanceof ArrayDescriptor array) return array.elementType();
        final var baseName = className(context, arrayType);
        final var iterableName = "zeron.collections.Iterable";
        if (baseName.equals(iterableName)
                && arrayType instanceof GenericDescriptor generic
                && generic.typeParameters().size() == 1) {
            recordIterationProtocol(context, where, baseName, scoped);
            return generic.typeParameters().getFirst();
        }
        final var declaration = context.classes.get(baseName);
        if (declaration != null) {
            final var substitutions = substitutionsFor(context, declaration.typeParameters(), arrayType);
            final var elementType = transitiveIterableElement(
                    context, declaration.contractUses(), substitutions, where, new HashSet<>(), scoped);
            if (elementType != null) return elementType;
        }
        final var contract = context.contracts.get(baseName);
        if (contract != null) {
            final var substitutions = substitutionsFor(context, contract.typeParameters(), arrayType);
            final var elementType = transitiveIterableElement(
                    context, contract.requiredContracts(), substitutions, where, new HashSet<>(), scoped);
            if (elementType != null) return elementType;
        }
        context.diagnostics.abort(
                new ResolutionError(
                        DiagnosticCatalog.INVALID_ITERABLE,
                        where,
                        "Iterative control flow requires Array<T>, an integer range literal, or a type conforming to Iterable<T>."));
        return TypeDescriptor.ofInfer();
    }

    private static TypeDescriptor transitiveIterableElement(
            final ResolutionContext context,
            final List<Stmt.ContractUse> uses,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
            final Token where,
            final Set<String> visited,
            final boolean scoped) {
        for (final var use : uses) {
            final var arguments = use.typeArguments().stream()
                    .map(argument -> TypeSubstitution.substitute(argument, substitutions))
                    .toList();
            final var element =
                    transitiveIterableElement(context, use.name().lexeme(), arguments, where, visited, scoped);
            if (element != null) return element;
        }
        return null;
    }

    private static TypeDescriptor transitiveIterableElement(
            final ResolutionContext context,
            final String contractName,
            final List<TypeDescriptor> arguments,
            final Token where,
            final Set<String> visited,
            final boolean scoped) {
        final var iterableName = "zeron.collections.Iterable";
        if (iterableName.equals(contractName) && arguments.size() == 1) {
            recordIterationProtocol(context, where, contractName, scoped);
            return arguments.getFirst();
        }
        final var contract = context.contracts.get(contractName);
        if (contract == null) return null;
        final var key = contractName + arguments;
        if (!visited.add(key)) return null;
        final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        for (var index = 0; index < Math.min(contract.typeParameters().size(), arguments.size()); index++) {
            substitutions.put(contract.typeParameters().get(index), arguments.get(index));
        }
        return transitiveIterableElement(context, contract.requiredContracts(), substitutions, where, visited, scoped);
    }

    static TypeDescriptor ensureSink(final ResolutionContext context, final TypeDescriptor type, final Token where) {
        final var baseType = type instanceof ReferenceDescriptor reference ? reference.baseType() : type;
        final var baseName = className(context, baseType);
        final var sinkName = "zeron.collections.Sink";
        if (baseName.equals(sinkName)
                && baseType instanceof GenericDescriptor generic
                && generic.typeParameters().size() == 1) {
            recordSinkProtocol(context, where, sinkName);
            return generic.typeParameters().getFirst();
        }
        final var declaration = context.classes.get(baseName);
        if (declaration != null) {
            final var substitutions = substitutionsFor(context, declaration.typeParameters(), baseType);
            for (final var contractUse : declaration.contractUses()) {
                if (!sinkName.equals(contractUse.name().lexeme())
                        || contractUse.typeArguments().size() != 1) continue;
                recordSinkProtocol(context, where, sinkName);
                return TypeSubstitution.substitute(contractUse.typeArguments().getFirst(), substitutions);
            }
        }
        context.diagnostics.abort(new ResolutionError(
                DiagnosticCatalog.INVALID_COLLECTOR,
                where,
                "For expression collection requires a type conforming to Sink<T>."));
        return TypeDescriptor.ofInfer();
    }

    public static IterationProtocol getIterationProtocolFor(
            final ResolutionContext context,
            final Token iterationBind,
            final String iterableName,
            final boolean scoped) {
        final var iterable = context.contracts.get(iterableName);
        if (iterable == null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.STDLIB_PROTOCOL_CONTRACT_UNSATISFIED,
                    iterationBind,
                    "Missing iterator protocol contract '" + iterableName + "'."));
        }
        final var preferred = scoped ? ReceiverContext.SCOPED : ReceiverContext.ORDINARY;
        final var iteratorMethod = iterable.methods().stream()
                .filter(method -> method.name().lexeme().equals("iterator"))
                .filter(method -> method.typeDescriptor().receiverContext() == preferred)
                .findFirst()
                .or(() -> iterable.methods().stream()
                        .filter(method -> method.name().lexeme().equals("iterator"))
                        .findFirst())
                .orElseThrow(() -> new ResolutionError(
                        DiagnosticCatalog.STDLIB_PROTOCOL_CONTRACT_UNSATISFIED,
                        iterationBind,
                        "Iterable contract must declare iterator()."));
        var iteratorType = iteratorMethod.typeDescriptor().returnType();
        if (iteratorType instanceof ReferenceDescriptor reference) iteratorType = reference.baseType();
        final String iteratorName = iteratorType instanceof GenericDescriptor generic
                ? generic.baseType().name()
                : iteratorType instanceof NominalDescriptor nominal ? nominal.name() : null;
        if (iteratorName == null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.STDLIB_PROTOCOL_CONTRACT_UNSATISFIED,
                    iterationBind,
                    "Iterable.iterator() must return an Iterator<T> reference."));
        }
        final var protocolScoped = iteratorMethod.typeDescriptor().receiverContext() == ReceiverContext.SCOPED;
        final var iteratorMethodName = ReceiverVariants.jvmName(
                context,
                iterableName,
                "iterator",
                iteratorMethod.typeDescriptor().receiverContext());
        return new IterationProtocol(iterableName, iteratorName, protocolScoped, iteratorMethodName);
    }

    private static void recordIterationProtocol(
            final ResolutionContext context,
            final Token iterationBind,
            final String iterableName,
            final boolean scoped) {
        context.iterationProtocols.put(
                iterationBind, getIterationProtocolFor(context, iterationBind, iterableName, scoped));
    }

    private static void recordSinkProtocol(final ResolutionContext context, final Token where, final String sinkName) {
        final var sink = context.contracts.get(sinkName);
        if (sink == null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.STDLIB_PROTOCOL_CONTRACT_UNSATISFIED,
                    where,
                    "Missing sink protocol contract '" + sinkName + "'."));
        }
        final var addMethod = sink.methods().stream()
                .filter(method -> method.name().lexeme().equals("add"))
                .findFirst()
                .orElseThrow(() -> new ResolutionError(
                        DiagnosticCatalog.STDLIB_PROTOCOL_CONTRACT_UNSATISFIED,
                        where,
                        "Sink contract must declare add(T)."));
        var addType = addMethod.typeDescriptor().parameters().getFirst();
        if (addType instanceof ReferenceDescriptor reference) addType = reference.baseType();
        final String addName = addType instanceof TypeParameterDescriptor typeParameter ? typeParameter.name() : null;
        if (addName == null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.STDLIB_PROTOCOL_CONTRACT_UNSATISFIED, where, "Sink.add(T) must take a T."));
        }
        context.sinkProtocols.put(where, new SinkProtocol(sinkName, addName));
    }
}
