package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.ImportDeclaration;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.domain.BuiltinTypes;
import com.maruseron.zeron.domain.JavaClassPath;
import com.maruseron.zeron.domain.ResolutionError;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class ImportResolver {
    record Validation(ImportEnvironment environment, List<ResolutionError> errors, Set<String> invalidAliases) {}

    record LiteralSuffixImport(String ownerName, String suffixName) {}

    record ImportEnvironment(
            Map<String, String> types,
            Map<String, String> functions,
            Map<String, String> values,
            Map<String, String> extensions,
            Map<String, LiteralSuffixImport> literalSuffixes,
            List<String> onDemandPackages,
            List<String> onDemandNamespaces,
            List<String> explicitOnDemandPackages,
            Map<String, String> witnesses,
            List<String> witnessOnDemandPackages) {
        public ImportEnvironment(
                final Map<String, String> types,
                final Map<String, String> functions,
                final Map<String, String> values,
                final Map<String, String> extensions,
                final Map<String, LiteralSuffixImport> literalSuffixes,
                final List<String> onDemandPackages,
                final List<String> onDemandNamespaces,
                final List<String> explicitOnDemandPackages) {
            this(
                    types,
                    functions,
                    values,
                    extensions,
                    literalSuffixes,
                    onDemandPackages,
                    onDemandNamespaces,
                    explicitOnDemandPackages,
                    Map.of(),
                    List.of());
        }
    }

    private final Set<String> types;
    private final Map<String, Stmt.ClassDecl> classes;
    private final Map<String, Stmt.ContractDecl> contracts;
    private final Map<String, Stmt.SumDecl> sums;
    private final Map<String, Stmt.FunctionDeclaration> functions;
    private final Map<String, List<Stmt.ExtensionMethod>> extensionMethods;
    private final Map<String, Stmt.Var> topLevelValues;
    private final Map<String, Stmt.AnnotationDeclaration> annotationDeclarations;
    private final Map<String, String> declarationPackages;
    private final Map<String, String> namespaceMemberPackages;
    private final Set<String> namespaces;
    private final JavaClassPath javaClassPath;
    private final Map<String, Stmt.EffectAliasDecl> effectAliases;
    private final ResolutionDiagnostics diagnostics;

    ImportResolver(
            final Set<String> types,
            final Map<String, Stmt.ClassDecl> classes,
            final Map<String, Stmt.ContractDecl> contracts,
            final Map<String, Stmt.SumDecl> sums,
            final Map<String, Stmt.FunctionDeclaration> functions,
            final Map<String, List<Stmt.ExtensionMethod>> extensionMethods,
            final Map<String, Stmt.Var> topLevelValues,
            final Map<String, Stmt.AnnotationDeclaration> annotationDeclarations,
            final Map<String, String> declarationPackages,
            final Map<String, String> namespaceMemberPackages,
            final Set<String> namespaces,
            final JavaClassPath javaClassPath,
            final Map<String, Stmt.EffectAliasDecl> effectAliases,
            final ResolutionDiagnostics diagnostics) {
        this.types = types;
        this.classes = classes;
        this.contracts = contracts;
        this.sums = sums;
        this.functions = functions;
        this.extensionMethods = extensionMethods;
        this.topLevelValues = topLevelValues;
        this.annotationDeclarations = annotationDeclarations;
        this.declarationPackages = declarationPackages;
        this.namespaceMemberPackages = namespaceMemberPackages;
        this.namespaces = namespaces;
        this.javaClassPath = javaClassPath;
        this.effectAliases = effectAliases;
        this.diagnostics = diagnostics;
    }

    Validation validate(final CompilationUnit unit) {
        final var importedTypes = new LinkedHashMap<String, String>();
        final var importedFunctions = new LinkedHashMap<String, String>();
        final var importedValues = new LinkedHashMap<String, String>();
        final var importedExtensions = new LinkedHashMap<String, String>();
        final var importedLiteralSuffixes = new LinkedHashMap<String, LiteralSuffixImport>();
        final var onDemandPackages = new ArrayList<String>();
        final var onDemandNamespaces = new ArrayList<String>();
        final var explicitOnDemandPackages = unit.imports().stream()
                .filter(imported -> imported.onDemand() && !imported.witness())
                .map(ImportDeclaration::qualifiedName)
                .toList();
        final var importedWitnesses = new LinkedHashMap<String, String>();
        final var witnessOnDemandPackages = new ArrayList<String>();
        final var localTypeNames = new HashSet<String>();
        final var localValueNames = new HashSet<String>();
        final var errors = new ArrayList<ResolutionError>();
        final var invalidAliases = new HashSet<String>();
        classes.keySet().stream()
                .filter(name -> packageOf(name).equals(unit.packageName()))
                .map(ImportResolver::simpleName)
                .forEach(localTypeNames::add);
        contracts.keySet().stream()
                .filter(name -> packageOf(name).equals(unit.packageName()))
                .map(ImportResolver::simpleName)
                .forEach(localTypeNames::add);
        effectAliases.keySet().stream()
                .filter(name -> packageOf(name).equals(unit.packageName()))
                .map(ImportResolver::simpleName)
                .forEach(localTypeNames::add);
        functions.keySet().stream()
                .filter(name -> packageOf(name).equals(unit.packageName()))
                .map(ImportResolver::simpleName)
                .forEach(localValueNames::add);
        topLevelValues.keySet().stream()
                .filter(name -> packageOf(name).equals(unit.packageName()))
                .map(ImportResolver::simpleName)
                .forEach(localValueNames::add);
        unit.declarations().stream()
                .filter(Stmt.Var.class::isInstance)
                .map(Stmt.Var.class::cast)
                .map(variable -> variable.name().lexeme())
                .forEach(localValueNames::add);

        for (final var importDeclaration : unit.imports()) {
            try {
                final var target = importDeclaration.qualifiedName();
                if (importDeclaration.witness()) {
                    if (importDeclaration.onDemand()) {
                        if (witnessOnDemandPackages.contains(target)) {
                            diagnostics.abort(new ResolutionError(
                                    DiagnosticCatalog.INVALID_OR_CONFLICTING_IMPORT,
                                    importDeclaration.location(),
                                    "Duplicate witness star import for package '" + target + "'."));
                        }
                        witnessOnDemandPackages.add(target);
                    } else if (importedWitnesses.putIfAbsent(importDeclaration.localName(), target) != null) {
                        diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INVALID_OR_CONFLICTING_IMPORT,
                                importDeclaration.location(),
                                "Duplicate or ambiguous witness import '" + importDeclaration.localName() + "'."));
                    }
                    continue;
                }
                if (importDeclaration.suffixImport()) {
                    final var separator = target.lastIndexOf('.');
                    if (separator <= 0 || separator == target.length() - 1) {
                        diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INVALID_OR_CONFLICTING_IMPORT,
                                importDeclaration.location(),
                                "A suffix import must name a class-owned suffix."));
                    }
                    final var ownerName = target.substring(0, separator);
                    final var suffixName = target.substring(separator + 1);
                    final var owner = classes.get(ownerName);
                    final var suffix = owner == null
                            ? null
                            : owner.literalSuffixes().stream()
                                    .filter(candidate ->
                                            candidate.name().lexeme().equals(suffixName))
                                    .findFirst()
                                    .orElse(null);
                    if (owner == null || suffix == null) {
                        diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INVALID_OR_CONFLICTING_IMPORT,
                                importDeclaration.location(),
                                "Unknown class-owned suffix '" + target + "'."));
                    }
                    if (!owner.isPublic() && !unit.packageName().equals(packageOf(ownerName))) {
                        diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INACCESSIBLE_DECLARATION,
                                importDeclaration.location(),
                                "Suffix owner '" + ownerName + "' is not public."));
                    }
                    if (suffixName.equals("L")) {
                        diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INVALID_OR_CONFLICTING_IMPORT,
                                importDeclaration.location(),
                                "An import cannot name the built-in 'L' suffix; it is always available."));
                    }
                    for (final var factory : suffix.factories()) {
                        final var constructor = owner.namedConstructors().stream()
                                .filter(candidate -> candidate
                                        .name()
                                        .lexeme()
                                        .equals(factory.constructorName().lexeme()))
                                .findFirst()
                                .orElse(null);
                        if (constructor == null || !constructor.isPublic()) {
                            diagnostics.abort(new ResolutionError(
                                    DiagnosticCatalog.INVALID_OR_CONFLICTING_IMPORT,
                                    importDeclaration.location(),
                                    "Suffix factory '"
                                            + factory.constructorName().lexeme()
                                            + "' must be a public named constructor."));
                        }
                    }
                    final var binding = new LiteralSuffixImport(ownerName, suffixName);
                    if (importedLiteralSuffixes.putIfAbsent(importDeclaration.localName(), binding) != null) {
                        diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INVALID_OR_CONFLICTING_IMPORT,
                                importDeclaration.location(),
                                "Duplicate or ambiguous suffix import '" + importDeclaration.localName() + "'."));
                    }
                    continue;
                }
                if (importDeclaration.onDemand()) {
                    final var namespaceTarget = resolveNamespaceTarget(target, unit.packageName());
                    if (namespaceTarget != null) {
                        if (packageExists(target)) {
                            diagnostics.abort(new ResolutionError(
                                    DiagnosticCatalog.INVALID_OR_CONFLICTING_IMPORT,
                                    importDeclaration.location(),
                                    "Star import target '" + target + "' is both a namespace and a package."));
                        }
                        if (onDemandNamespaces.contains(namespaceTarget)) {
                            diagnostics.abort(new ResolutionError(
                                    DiagnosticCatalog.INVALID_OR_CONFLICTING_IMPORT,
                                    importDeclaration.location(),
                                    "Duplicate namespace wildcard import for '" + namespaceTarget + "'."));
                        }
                        if (!namespaceTargetPackage(namespaceTarget).equals(unit.packageName())
                                && !hasPublicNamespaceMember(namespaceTarget)) {
                            diagnostics.abort(new ResolutionError(
                                    DiagnosticCatalog.INACCESSIBLE_DECLARATION,
                                    importDeclaration.location(),
                                    "Namespace '" + namespaceTarget + "' has no public members."));
                        }
                        onDemandNamespaces.add(namespaceTarget);
                        continue;
                    }
                    if (onDemandPackages.contains(target)) {
                        diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INVALID_OR_CONFLICTING_IMPORT,
                                importDeclaration.location(),
                                "Duplicate star import for package '" + target + "'."));
                    }
                    if (!packageExists(target)) {
                        diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INVALID_OR_CONFLICTING_IMPORT,
                                importDeclaration.location(),
                                "Unknown Zeron package '" + target + "' in star import."));
                    }
                    onDemandPackages.add(target);
                    continue;
                }
                final var classDeclaration = classes.get(target);
                final var contractDeclaration = contracts.get(target);
                final var effectAliasDeclaration = effectAliases.get(target);
                final var functionDeclaration = functions.get(target);
                final var extensionFamily = extensionMethods.getOrDefault(target, List.of());
                final var valueDeclaration = topLevelValues.get(target);
                final var annotationDeclaration = annotationDeclarations.get(target);
                final var javaClass = javaClassPath.find(target);
                if (classDeclaration == null
                        && contractDeclaration == null
                        && effectAliasDeclaration == null
                        && functionDeclaration == null
                        && extensionFamily.isEmpty()
                        && valueDeclaration == null
                        && annotationDeclaration == null
                        && javaClass == null) {
                    diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_OR_CONFLICTING_IMPORT,
                            importDeclaration.location(),
                            "Unknown import target '" + target + "'."));
                }
                final var targetPackage = declarationPackages.getOrDefault(target, packageOf(target));
                if (targetPackage.isEmpty() && !unit.packageName().isEmpty()) {
                    diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_OR_CONFLICTING_IMPORT,
                            importDeclaration.location(),
                            "Default-package types cannot be imported into a named package."));
                }
                final var isPublic = classDeclaration != null
                        ? classDeclaration.isPublic()
                        : contractDeclaration != null
                                ? contractDeclaration.isPublic()
                                : effectAliasDeclaration != null
                                        ? effectAliasDeclaration.isPublic()
                                        : functionDeclaration != null
                                                ? functionDeclaration.isPublic()
                                                : !extensionFamily.isEmpty()
                                                        ? extensionFamily.stream()
                                                                .anyMatch(Stmt.ExtensionMethod::isPublic)
                                                        : annotationDeclaration != null
                                                                ? annotationDeclaration.isPublic()
                                                                : valueDeclaration != null
                                                                        ? valueDeclaration.isPublic()
                                                                        : true;
                if (!targetPackage.equals(unit.packageName()) && !isPublic) {
                    diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INACCESSIBLE_DECLARATION,
                            importDeclaration.location(),
                            (valueDeclaration == null ? "Type '" : "Value '") + target + "' is not public."));
                }
                if (annotationDeclaration != null) continue;
                if (classDeclaration != null
                        || contractDeclaration != null
                        || effectAliasDeclaration != null
                        || javaClass != null) {
                    if (BuiltinTypes.NAMES.contains(importDeclaration.localName())) {
                        diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INVALID_OR_CONFLICTING_IMPORT,
                                importDeclaration.location(),
                                "Type import alias cannot shadow a built-in type."));
                    }
                    if (localTypeNames.contains(importDeclaration.localName())) {
                        diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INVALID_OR_CONFLICTING_IMPORT,
                                importDeclaration.location(),
                                "Import alias conflicts with a type in the current package."));
                    }
                    if (importedTypes.putIfAbsent(importDeclaration.localName(), target) != null) {
                        diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INVALID_OR_CONFLICTING_IMPORT,
                                importDeclaration.location(),
                                "Duplicate or ambiguous type import '" + importDeclaration.localName() + "'."));
                    }
                } else if (valueDeclaration != null) {
                    if (importedFunctions.containsKey(importDeclaration.localName())) {
                        diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INVALID_OR_CONFLICTING_IMPORT,
                                importDeclaration.location(),
                                "Import alias conflicts with an imported function."));
                    }
                    if (localValueNames.contains(importDeclaration.localName())) {
                        diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INVALID_OR_CONFLICTING_IMPORT,
                                importDeclaration.location(),
                                "Import alias conflicts with a value in the current package."));
                    }
                    if (importedValues.putIfAbsent(importDeclaration.localName(), target) != null) {
                        diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INVALID_OR_CONFLICTING_IMPORT,
                                importDeclaration.location(),
                                "Duplicate or ambiguous value import '" + importDeclaration.localName() + "'."));
                    }
                } else if (!extensionFamily.isEmpty()) {
                    if (importedExtensions.putIfAbsent(importDeclaration.localName(), target) != null) {
                        diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INVALID_OR_CONFLICTING_IMPORT,
                                importDeclaration.location(),
                                "Duplicate or ambiguous extension import '" + importDeclaration.localName() + "'."));
                    }
                } else {
                    if (importedValues.containsKey(importDeclaration.localName())) {
                        diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INVALID_OR_CONFLICTING_IMPORT,
                                importDeclaration.location(),
                                "Import alias conflicts with an imported value."));
                    }
                    if (localValueNames.contains(importDeclaration.localName())) {
                        diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INVALID_OR_CONFLICTING_IMPORT,
                                importDeclaration.location(),
                                "Import alias conflicts with a value in the current package."));
                    }
                    if (importedFunctions.putIfAbsent(importDeclaration.localName(), target) != null) {
                        diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INVALID_OR_CONFLICTING_IMPORT,
                                importDeclaration.location(),
                                "Duplicate or ambiguous function import '" + importDeclaration.localName() + "'."));
                    }
                }
            } catch (final ResolutionError error) {
                errors.add(error);
                invalidAliases.add(importDeclaration.localName());
            } catch (final JavaClassPath.MetadataException error) {
                errors.add(new ResolutionError(
                        DiagnosticCatalog.UNSUPPORTED_OR_INVALID_JAVA_INTEROP,
                        importDeclaration.location(),
                        error.getMessage(),
                        unit.sourcePath()));
                invalidAliases.add(importDeclaration.localName());
            }
        }
        for (final var packageName : List.of("zeron.io", "zeron.lang")) {
            if (packageExists(packageName) && !onDemandPackages.contains(packageName)) {
                onDemandPackages.add(packageName);
            }
        }
        return new Validation(
                new ImportEnvironment(
                        Map.copyOf(importedTypes),
                        Map.copyOf(importedFunctions),
                        Map.copyOf(importedValues),
                        Map.copyOf(importedExtensions),
                        Map.copyOf(importedLiteralSuffixes),
                        List.copyOf(onDemandPackages),
                        List.copyOf(onDemandNamespaces),
                        explicitOnDemandPackages,
                        Map.copyOf(importedWitnesses),
                        List.copyOf(witnessOnDemandPackages)),
                List.copyOf(errors),
                Set.copyOf(invalidAliases));
    }

    ImportEnvironment provisionalTypeEnvironment(final CompilationUnit unit) {
        final var importedTypes = new LinkedHashMap<String, String>();
        final var onDemandPackages = new ArrayList<String>();
        final var explicitOnDemandPackages = new ArrayList<String>();
        for (final var importDeclaration : unit.imports()) {
            if (importDeclaration.suffixImport()) continue;
            if (importDeclaration.onDemand()) {
                onDemandPackages.add(importDeclaration.qualifiedName());
                explicitOnDemandPackages.add(importDeclaration.qualifiedName());
            } else {
                var knownType = classes.containsKey(importDeclaration.qualifiedName())
                        || contracts.containsKey(importDeclaration.qualifiedName())
                        || effectAliases.containsKey(importDeclaration.qualifiedName());
                if (!knownType) {
                    try {
                        knownType = javaClassPath.find(importDeclaration.qualifiedName()) != null;
                    } catch (final JavaClassPath.MetadataException _) {
                        continue;
                    }
                }
                if (knownType) {
                    importedTypes.putIfAbsent(importDeclaration.localName(), importDeclaration.qualifiedName());
                }
            }
        }
        for (final var packageName : List.of("zeron.io", "zeron.lang")) {
            if (packageExists(packageName) && !onDemandPackages.contains(packageName)) {
                onDemandPackages.add(packageName);
            }
        }
        return new ImportEnvironment(
                Map.copyOf(importedTypes),
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                List.copyOf(onDemandPackages),
                List.of(),
                List.copyOf(explicitOnDemandPackages));
    }

    private String resolveNamespaceTarget(final String target, final String packageName) {
        if (isKnownNamespace(target)) return target;
        final var localNamespace = qualify(packageName, target);
        return isKnownNamespace(localNamespace) ? localNamespace : null;
    }

    private boolean isKnownNamespace(final String namespaceName) {
        return namespaces.contains(namespaceName)
                || namespaceMemberPackages.entrySet().stream()
                        .anyMatch(member -> namespaceOfMember(member.getKey()).equals(namespaceName)
                                && !namespaceName.equals(member.getValue()));
    }

    private boolean hasPublicNamespaceMember(final String namespaceName) {
        return namespaceMemberPackages.keySet().stream()
                .filter(memberName -> namespaceOfMember(memberName).equals(namespaceName))
                .anyMatch(memberName -> {
                    final var function = functions.get(memberName);
                    if (function != null) return function.isPublic();
                    final var extensions = extensionMethods.getOrDefault(memberName, List.of());
                    if (!extensions.isEmpty()) return extensions.stream().anyMatch(Stmt.ExtensionMethod::isPublic);
                    final var value = topLevelValues.get(memberName);
                    if (value != null) return value.isPublic();
                    final var annotation = annotationDeclarations.get(memberName);
                    return annotation != null && annotation.isPublic();
                });
    }

    private static String namespaceOfMember(final String memberName) {
        final var separator = memberName.lastIndexOf('.');
        return separator < 0 ? "" : memberName.substring(0, separator);
    }

    private static String namespaceTargetPackage(final String namespaceName) {
        return packageOf(namespaceName);
    }

    private boolean packageExists(final String packageName) {
        return classes.keySet().stream().anyMatch(name -> packageOf(name).equals(packageName))
                || contracts.keySet().stream().anyMatch(name -> packageOf(name).equals(packageName))
                || effectAliases.keySet().stream()
                        .anyMatch(name -> packageOf(name).equals(packageName))
                || annotationDeclarations.keySet().stream()
                        .anyMatch(name -> packageOf(name).equals(packageName))
                || declarationPackages.containsValue(packageName);
    }

    private static String packageOf(final String qualifiedName) {
        final var separator = qualifiedName.lastIndexOf('.');
        return separator < 0 ? "" : qualifiedName.substring(0, separator);
    }

    private static String simpleName(final String qualifiedName) {
        final var separator = qualifiedName.lastIndexOf('.');
        return separator < 0 ? qualifiedName : qualifiedName.substring(separator + 1);
    }

    private static String qualify(final String packageName, final String name) {
        return packageName.isEmpty() ? name : packageName + "." + name;
    }
}
