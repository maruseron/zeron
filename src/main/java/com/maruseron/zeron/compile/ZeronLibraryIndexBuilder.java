package com.maruseron.zeron.compile;

import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.ContractComposition;
import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.ImportDeclaration;
import com.maruseron.zeron.ast.NamespaceMembers;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.domain.AnnotationConstant;
import com.maruseron.zeron.domain.ArrayDescriptor;
import com.maruseron.zeron.domain.BindingMutability;
import com.maruseron.zeron.domain.BooleanDescriptor;
import com.maruseron.zeron.domain.BuiltinTypes;
import com.maruseron.zeron.domain.EffectRows;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.ImportedPredicate;
import com.maruseron.zeron.domain.IntDescriptor;
import com.maruseron.zeron.domain.LongDescriptor;
import com.maruseron.zeron.domain.NewtypeRepresentations;
import com.maruseron.zeron.domain.NullableDescriptor;
import com.maruseron.zeron.domain.StandardLibraryInfo;
import com.maruseron.zeron.domain.StringDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeParameterDescriptor;
import com.maruseron.zeron.domain.ZeronLibraryIndex;
import com.maruseron.zeron.domain.ZeronLibraryIndex.AnnotationApplicationExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.AnnotationArgumentExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.AnnotationDeclarationExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.AnnotationParameterExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.ClassExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.ContractExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.ContractUseExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.DocumentationExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.EffectAliasExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.ExportedDeclaration;
import com.maruseron.zeron.domain.ZeronLibraryIndex.ExtensionExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.ExternalClassExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.ExternalConstructorExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.ExternalExceptionMappingExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.ExternalMethodExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.ExternalStaticPropertyExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.FieldExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.FunctionExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.FunctionShapeExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.ImmutabilityFactExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.LiteralSuffixExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.LiteralSuffixFactoryExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.LiteralSuffixOrigin;
import com.maruseron.zeron.domain.ZeronLibraryIndex.MethodExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.ModelAssignmentExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.ModelExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.ModelFieldAnnotationExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.ModelFieldExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.NamedConstructorExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.NamespacedDeclaration;
import com.maruseron.zeron.domain.ZeronLibraryIndex.NewtypeExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.PatternExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.PatternOutputExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.ProductComponentExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.ProductExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.PropertyExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.ReceiverVariantExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.SumCaseExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.SumExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.SumPayloadExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.ValueExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.WitnessExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.WitnessMethodExport;
import com.maruseron.zeron.domain.ZeronLibraryIndex.WitnessRequirementExport;
import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.scan.TokenType;
import com.maruseron.zeron.verify.PredicateEncoding;
import com.maruseron.zeron.verify.Predicates;
import com.maruseron.zeron.verify.ScalarType;
import com.maruseron.zeron.verify.Term;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/// Builds and reconstructs [ZeronLibraryIndex] metadata from parsed syntax trees.
public final class ZeronLibraryIndexBuilder {
    private ZeronLibraryIndexBuilder() {}

    public static List<CompilationUnit> toCompilationUnits(final ZeronLibraryIndex index, final String sourceLabel) {
        final var declarations = index.declarations();
        final var declarationsByPackage = new LinkedHashMap<String, List<Stmt>>();
        for (final var exported : declarations) {
            final var packageName = switch (exported) {
                case FunctionExport function -> packageName(function.jvmOwner());
                case ExtensionExport extension -> packageName(extension.jvmOwner());
                case ValueExport value -> packageName(value.jvmOwner());
                case WitnessExport witness -> packageName(witness.qualifiedName());
                case DocumentationExport documentation ->
                    documentationPackageName(documentation.qualifiedName(), declarations);
                case AnnotationDeclarationExport annotation -> packageName(annotation.qualifiedName());
                case AnnotationApplicationExport annotation -> annotation.packageName();
                default -> packageName(exported.qualifiedName());
            };
            final var statements = declarationsByPackage.computeIfAbsent(packageName, _ -> new ArrayList<>());
            switch (exported) {
                case DocumentationExport ignored -> {}
                case ModelExport ignored -> {}
                case AnnotationDeclarationExport annotation -> {
                    final var parameters = annotation.parameters().stream()
                            .map(parameter -> new Stmt.AnnotationParameter(
                                    token(parameter.name()),
                                    parameter.type(),
                                    parameter.defaultValue() == null
                                            ? null
                                            : annotationExpression(parameter.defaultValue(), parameter.type())))
                            .toList();
                    statements.add(new Stmt.AnnotationDeclaration(
                            token(simpleName(annotation.qualifiedName())), parameters, annotation.targets(), true));
                }
                case AnnotationApplicationExport ignored -> {}
                case FunctionExport function -> {
                    final var functionName = token(simpleName(function.qualifiedName()));
                    final var declaration = new Stmt.Function(
                            functionName,
                            namedParameters(
                                    function.parameterNames(),
                                    function.signature().arity(),
                                    functionName.line()),
                            function.signature(),
                            List.of(),
                            true,
                            List.of(),
                            function.minimumArity(),
                            function.variadic(),
                            function.predicateEncoding() != null,
                            function.predicateEncoding(),
                            reconstructedRefinements(function.parameterEncodings()),
                            reconstructedReturnRefinement(function.returnEncoding()));
                    if (function.namespaceName() == null) {
                        statements.add(declaration);
                    } else {
                        addNamespaceMember(statements, function.namespaceName(), declaration);
                    }
                }
                case ExtensionExport extension -> {
                    final var name = token(simpleName(extension.qualifiedName()));
                    final var receiverParameterCount = extension.receiverTypeParameterCount();
                    final var typeParameters = extension.signature().typeParameters();
                    final var declaration = new Stmt.ExtensionMethod(
                            name,
                            namedParameters(
                                    extension.parameterNames(),
                                    extension.signature().arity(),
                                    name.line()),
                            extension.signature(),
                            true,
                            extension.mutating(),
                            List.of(),
                            List.of(),
                            extension.minimumArity() + 1,
                            extension.variadic(),
                            extension.receiverType(),
                            typeParameters.subList(0, receiverParameterCount),
                            typeParameters.subList(receiverParameterCount, typeParameters.size()),
                            extension.property(),
                            reconstructedRefinements(extension.parameterEncodings()));
                    addNamespaceMember(statements, extension.namespaceName(), declaration);
                }
                case ValueExport value -> {
                    final var valueName = token(simpleName(value.qualifiedName()));
                    final var declaration =
                            new Stmt.Var(valueName, value.type(), null, BindingMutability.IMMUTABLE, true);
                    if (value.namespaceName() == null) statements.add(declaration);
                    else addNamespaceMember(statements, value.namespaceName(), declaration);
                }
                case ExternalClassExport externalClass -> {
                    final var className = token(simpleName(externalClass.qualifiedName()));
                    final var constructors = externalClass.constructors().stream()
                            .map(constructor -> new Stmt.ExternalConstructor(
                                    token("new"),
                                    parameterNames(constructor.parameterTypes().size(), className.line()),
                                    constructor.parameterTypes(),
                                    true,
                                    constructor.exceptionMappings().stream()
                                            .map(mapping -> new Stmt.ExternalExceptionMapping(
                                                    TypeDescriptor.ofName(mapping.exceptionType()),
                                                    TypeDescriptor.ofName(mapping.effectType()),
                                                    token(mapping.constructorName())))
                                            .toList()))
                            .toList();
                    final var methods = externalClass.methods().stream()
                            .map(method -> new Stmt.ExternalMethod(
                                    token(method.signature().name()),
                                    parameterNames(method.signature().arity(), className.line()),
                                    method.signature(),
                                    true,
                                    method.isStatic(),
                                    method.mutating(),
                                    List.of(),
                                    method.exceptionMappings().stream()
                                            .map(mapping -> new Stmt.ExternalExceptionMapping(
                                                    TypeDescriptor.ofName(mapping.exceptionType()),
                                                    TypeDescriptor.ofName(mapping.effectType()),
                                                    token(mapping.constructorName())))
                                            .toList()))
                            .toList();
                    final var properties = externalClass.staticProperties().stream()
                            .map(property ->
                                    new Stmt.ExternalStaticProperty(token(property.name()), property.type(), true))
                            .toList();
                    statements.add(new Stmt.ExternalClass(
                            className, externalClass.javaBinaryName(), true, constructors, methods, properties));
                }
                case ClassExport classExport -> {
                    final var className = token(classExport.qualifiedName());
                    final var fields = new ArrayList<Stmt.Field>();
                    final var dataComponents = new ArrayList<Stmt.ProductComponent>();
                    if (!classExport.dataClass() && !classExport.fields().isEmpty()) {
                        for (final var field : classExport.fields()) {
                            fields.add(new Stmt.Field(token(field.name()), field.type(), null, field.readOnly()));
                        }
                    } else {
                        // Older indexes have no field list. Reconstruct what the canonical
                        // constructor exposes; initialized fields and non-public constructors are
                        // not recoverable, so those declarations must not be used to derive facts.
                        for (int i = 0;
                                i < classExport.canonicalConstructorParameters().size();
                                i++) {
                            final var fieldName = classExport
                                            .canonicalConstructorParameterNames()
                                            .isEmpty()
                                    ? "field" + i
                                    : classExport
                                            .canonicalConstructorParameterNames()
                                            .get(i);
                            if (classExport.dataClass()) {
                                dataComponents.add(new Stmt.ProductComponent(
                                        token(fieldName),
                                        classExport
                                                .canonicalConstructorParameters()
                                                .get(i)));
                            } else {
                                fields.add(new Stmt.Field(
                                        token(fieldName),
                                        classExport
                                                .canonicalConstructorParameters()
                                                .get(i)));
                            }
                        }
                    }
                    final var contractUses = classExport.contracts().stream()
                            .map(use -> new Stmt.ContractUse(token(use.qualifiedName()), use.typeArguments()))
                            .toList();
                    final var constructor = new Stmt.Constructor(
                            token("new"),
                            classExport.canonicalConstructorPublic(),
                            classExport.canonicalConstructorOnce());
                    final var namedConstructors = classExport.namedConstructors().stream()
                            .map(named -> new Stmt.NamedConstructor(
                                    token(named.name()),
                                    namedParameters(
                                            named.parameterNames(),
                                            named.signature().arity(),
                                            className.line()),
                                    named.signature(),
                                    true,
                                    List.of(),
                                    named.variadic()))
                            .toList();
                    final var methods = classExport.methods().stream()
                            .map(method -> new Stmt.Method(
                                    token(method.name()),
                                    namedParameters(
                                            method.parameterNames(),
                                            method.signature().arity(),
                                            className.line()),
                                    method.signature(),
                                    true,
                                    method.mutating(),
                                    List.of(),
                                    List.of(),
                                    method.minimumArity(),
                                    method.variadic(),
                                    reconstructedRefinements(method.parameterEncodings()),
                                    reconstructedReturnRefinement(method.returnEncoding())))
                            .toList();
                    final var properties = classExport.properties().stream()
                            .map(property -> new Stmt.Property(
                                    token(property.name()),
                                    property.type(),
                                    null,
                                    true,
                                    property.mutating(),
                                    null,
                                    null,
                                    null,
                                    classExport.dataClass()
                                            && classExport
                                                    .canonicalConstructorParameterNames()
                                                    .contains(property.name()),
                                    property.borrow()))
                            .toList();
                    final var patterns = classExport.patterns().stream()
                            .map(pattern -> new Stmt.Pattern(
                                    token(pattern.name()),
                                    pattern.outputs().stream()
                                            .map(output -> new Stmt.PatternOutput(token(output.name()), output.type()))
                                            .toList(),
                                    null,
                                    List.of(),
                                    true,
                                    pattern.refutable()))
                            .toList();
                    statements.add(new Stmt.ClassDecl(
                            className,
                            classExport.typeParameters(),
                            contractUses,
                            fields,
                            properties,
                            constructor,
                            namedConstructors,
                            methods,
                            List.of(),
                            patterns,
                            true,
                            classExport.effect(),
                            List.of(),
                            List.of(),
                            List.of(),
                            List.of(),
                            classExport.literalSuffixes().stream()
                                    .map(suffix -> new Stmt.LiteralSuffix(
                                            token(suffix.name()),
                                            suffix.factories().stream()
                                                    .map(factory -> new Stmt.LiteralSuffixFactory(
                                                            factory.category(),
                                                            factory.input(),
                                                            factory.signed(),
                                                            token(factory.constructorName())))
                                                    .toList()))
                                    .toList(),
                            classExport.dataClass(),
                            dataComponents,
                            List.of(),
                            classExport.canonicalConstructorEffects(),
                            null,
                            classExport.responseType(),
                            classExport.onceConstructors(),
                            classExport.scopedConstructors(),
                            classExport.immutable() ? token("immutable") : null));
                }
                case ContractExport contract -> {
                    final var contractName = token(contract.qualifiedName());
                    final var methods = contract.methods().stream()
                            .map(method -> new Stmt.ContractMethod(
                                    token(method.name()),
                                    namedParameters(
                                            method.parameterNames(),
                                            method.signature().arity(),
                                            contractName.line()),
                                    method.signature(),
                                    method.mutating(),
                                    method.defaultMethod(),
                                    List.of(),
                                    List.of(),
                                    method.minimumArity(),
                                    method.variadic(),
                                    method.isStatic()))
                            .toList();
                    final var properties = contract.properties().stream()
                            .map(property -> new Stmt.ContractProperty(
                                    token(property.name()), property.type(), property.mutating(), property.borrow()))
                            .toList();
                    final var permittedClasses = contract.permittedClasses().stream()
                            .map(use -> new Stmt.ContractUse(token(use.qualifiedName()), use.typeArguments()))
                            .toList();
                    final var requiredContracts = contract.requiredContracts().stream()
                            .map(use -> new Stmt.ContractUse(token(use.qualifiedName()), use.typeArguments()))
                            .toList();
                    statements.add(new Stmt.ContractDecl(
                            contractName,
                            contract.typeParameters(),
                            requiredContracts,
                            methods,
                            properties,
                            true,
                            contract.sealed(),
                            contract.higherKinded(),
                            permittedClasses));
                }
                case SumExport sum -> {
                    final var sumName = token(sum.qualifiedName());
                    final var cases = sum.cases().stream()
                            .map(sumCase -> new Stmt.SumCase(
                                    token(sumCase.name()),
                                    sumCase.typeParameters(),
                                    sumCase.payloads().stream()
                                            .map(payload -> new Stmt.SumPayload(token(payload.name()), payload.type()))
                                            .toList()))
                            .toList();
                    statements.add(new Stmt.SumDecl(sumName, sum.typeParameters(), cases, true));
                }
                case ProductExport product -> {
                    final var productName = token(product.qualifiedName());
                    final var components = product.components().stream()
                            .map(component -> new Stmt.ProductComponent(token(component.name()), component.type()))
                            .toList();
                    statements.add(new Stmt.ProductDecl(productName, product.typeParameters(), components, true));
                }
                case EffectAliasExport alias -> {
                    final var declaration =
                            new Stmt.EffectAliasDecl(token(alias.qualifiedName()), alias.expansion(), true);
                    declaration.setExpansion(alias.expansion());
                    statements.add(declaration);
                }
                case NewtypeExport newtype -> {
                    final Expr validator = newtype.validated()
                            ? new Expr.Literal(
                                    new ImportedPredicate(
                                            newtype.predicateEncoding() == null ? "" : newtype.predicateEncoding()),
                                    TypeDescriptor.ofString())
                            : null;
                    statements.add(new Stmt.NewtypeDecl(
                            token(newtype.qualifiedName()),
                            newtype.typeParameters(),
                            newtype.underlyingType(),
                            validator,
                            true,
                            List.of()));
                    NewtypeRepresentations.register(
                            newtype.qualifiedName(), newtype.typeParameters(), newtype.underlyingType());
                }
                case WitnessExport witness -> {
                    final var methods = witness.methods().stream()
                            .map(method -> {
                                final var source = new Stmt.Function(
                                        token(method.requirementName()),
                                        namedParameters(
                                                method.methodParameterNames(),
                                                method.methodSignature().arity(),
                                                0),
                                        method.methodSignature(),
                                        List.of(),
                                        false,
                                        List.of(),
                                        method.minimumArity(),
                                        method.variadic());
                                final var helperName = token(method.helperName());
                                final var helperParameters = new ArrayList<Token>();
                                if (!witness.higherKinded() && !method.isStatic()) {
                                    helperParameters.add(new Token(TokenType.THIS, "this", null, -1));
                                    helperParameters.addAll(
                                            parameterNames(method.helperType().arity(), 0).stream()
                                                    .skip(1)
                                                    .toList());
                                } else {
                                    helperParameters.addAll(namedParameters(
                                            method.methodParameterNames(),
                                            method.helperType().arity(),
                                            0));
                                }
                                final var helper = new Stmt.Function(
                                        helperName,
                                        helperParameters,
                                        method.helperType(),
                                        List.of(),
                                        false,
                                        List.of(),
                                        method.helperMinimumArity(),
                                        method.variadic());
                                return new Stmt.WitnessMethod(
                                        token(method.requirementName()), source, helper, method.isStatic());
                            })
                            .toList();
                    final var loadedName = simpleName(witness.qualifiedName());
                    final var named =
                            !loadedName.startsWith("$zeron$witness$") && !loadedName.startsWith("$zeron$default$");
                    statements.add(new Stmt.Witness(
                            token(loadedName),
                            named ? token(loadedName) : null,
                            named,
                            witness.defaultWitness(),
                            witness.typeParameters(),
                            witness.contractType(),
                            witness.targetType(),
                            methods,
                            witness.derived(),
                            witness.requirements().stream()
                                    .map(requirement -> new Stmt.WitnessRequirement(
                                            requirement.contractType(), requirement.targetType()))
                                    .toList(),
                            witness.higherKinded(),
                            null,
                            false));
                }
            }
        }
        final var documentation = index.documentationByQualifiedName();
        return declarationsByPackage.entrySet().stream()
                .map(entry -> {
                    final var packageName = entry.getKey();
                    final var docs = new LinkedHashMap<Token, String>();
                    for (final var member : NamespaceMembers.flatten(entry.getValue())) {
                        final var declaration = member.declaration();
                        final var name = declarationToken(declaration);
                        if (name == null) continue;
                        final var qualifiedName = member.namespaceName() == null
                                ? qualify(packageName, name.lexeme())
                                : NamespaceMembers.qualifiedName(packageName, member.namespaceName(), name.lexeme());
                        final var markdown = documentation.get(qualifiedName);
                        if (markdown != null) docs.put(name, markdown);
                    }
                    final var annotationSites = declarations.stream()
                            .filter(AnnotationApplicationExport.class::isInstance)
                            .map(AnnotationApplicationExport.class::cast)
                            .filter(annotation -> annotation.packageName().equals(packageName))
                            .map(annotation -> new Stmt.AnnotationSite(
                                    annotation.target(),
                                    annotation.targetName(),
                                    annotation.signature(),
                                    annotation.parameterIndex(),
                                    true,
                                    List.of(annotationApplication(annotation))))
                            .toList();
                    return new CompilationUnit(
                            sourceLabel + "#" + packageName,
                            packageName,
                            List.<ImportDeclaration>of(),
                            entry.getValue(),
                            true,
                            docs,
                            annotationSites);
                })
                .toList();
    }

    private static Token declarationToken(final Stmt declaration) {
        return switch (declaration) {
            case Stmt.FunctionDeclaration function -> function.name();
            case Stmt.Var variable -> variable.name();
            case Stmt.ClassDecl classDeclaration -> classDeclaration.name();
            case Stmt.ContractDecl contract -> contract.name();
            case Stmt.SumDecl sum -> sum.name();
            case Stmt.ProductDecl product -> product.name();
            case Stmt.NewtypeDecl newtype -> newtype.name();
            case Stmt.EffectAliasDecl alias -> alias.name();
            case Stmt.AnnotationDeclaration annotation -> annotation.name();
            case Stmt.ExternalClass externalClass -> externalClass.name();
            default -> null;
        };
    }

    private static String derivedContractName(final List<ImportDeclaration> imports, final String written) {
        if (written.contains(".")) return written;
        for (final var imported : imports) {
            if (!imported.onDemand()
                    && !imported.witness()
                    && !imported.suffixImport()
                    && written.equals(imported.localName())) {
                return imported.qualifiedName();
            }
        }
        final var canonical = switch (written) {
            case "Eq" -> "zeron.lang.Eq";
            case "Hashable" -> "zeron.lang.Hashable";
            case "Encode" -> "zeron.serialization.Encode";
            case "Decode" -> "zeron.serialization.Decode";
            case "Codec" -> "zeron.serialization.Codec";
            case "Shape" -> "zeron.serialization.Shape";
            default -> null;
        };
        if (canonical == null) return written;
        return canonical;
    }

    private static void addDerivedWitnessExports(
            final List<ExportedDeclaration> exports,
            final String packageName,
            final List<ImportDeclaration> imports,
            final Token typeName,
            final List<TypeParameterDescriptor> typeParameters,
            final List<Token> derivedContracts,
            final List<TypeDescriptor> componentTypes) {
        final var target = typeParameters.isEmpty()
                ? (TypeDescriptor) TypeDescriptor.ofName(typeName.lexeme())
                : TypeDescriptor.genericOf(
                        TypeDescriptor.ofName(typeName.lexeme()),
                        typeParameters.stream()
                                .map(parameter -> (TypeDescriptor) parameter)
                                .toList());
        for (final var derived : derivedContracts) {
            final var contractName = derivedContractName(imports, derived.lexeme());
            if (!contractName.equals("zeron.lang.Eq")
                    && !contractName.equals("zeron.lang.Hashable")
                    && !contractName.startsWith("zeron.serialization.")) continue;
            final var emptyRow = EffectRows.of(List.<TypeDescriptor>of());
            final var serialization = contractName.startsWith("zeron.serialization.");
            final var contractArguments = contractName.equals("zeron.serialization.Encode")
                            || contractName.equals("zeron.serialization.Decode")
                            || contractName.equals("zeron.serialization.Codec")
                    ? List.<TypeDescriptor>of(target, emptyRow)
                    : List.<TypeDescriptor>of(target);
            final var requiredContract =
                    TypeDescriptor.genericOf(TypeDescriptor.ofName(contractName), contractArguments);
            final var componentContractName = switch (contractName) {
                case "zeron.lang.Eq" -> "zeron.lang.Eq";
                case "zeron.lang.Hashable" -> "zeron.lang.Hashable";
                case "zeron.serialization.Encode" -> "zeron.serialization.Encode";
                case "zeron.serialization.Decode" -> "zeron.serialization.Decode";
                default -> null;
            };
            final var requirements = componentContractName == null
                    ? List.<WitnessRequirementExport>of()
                    : componentTypes.stream()
                            .filter(componentType -> !isDirectlyRecursive(componentType, target))
                            .map(componentType -> {
                                final var valueType = componentType instanceof NullableDescriptor nullable
                                        ? nullable.baseType()
                                        : componentType;
                                final var requirementArguments = serialization
                                        ? List.<TypeDescriptor>of(valueType, emptyRow)
                                        : List.<TypeDescriptor>of(valueType);
                                return new WitnessRequirementExport(
                                        TypeDescriptor.genericOf(
                                                TypeDescriptor.ofName(componentContractName), requirementArguments),
                                        valueType);
                            })
                            .toList();
            final var simpleName = typeName.lexeme().substring(typeName.lexeme().lastIndexOf('.') + 1);
            final var qualifiedName = qualify(packageName, "$zeron$derived$" + simpleName + "$" + derived.lexeme());
            exports.add(new WitnessExport(
                    qualifiedName, typeParameters, requiredContract, target, List.of(), true, false, requirements));
        }
    }

    private static List<TypeDescriptor> derivedComponentTypes(final Stmt.ClassDecl declaration) {
        final var typesByName = new LinkedHashMap<String, TypeDescriptor>();
        declaration.fields().forEach(field -> typesByName.put(field.name().lexeme(), field.type()));
        declaration.properties().stream()
                .filter(property -> !property.isCustom())
                .forEach(property -> typesByName.put(property.name().lexeme(), property.type()));
        if (declaration.storedStateOrder().isEmpty()) return List.copyOf(typesByName.values());
        return declaration.storedStateOrder().stream()
                .map(Token::lexeme)
                .filter(typesByName::containsKey)
                .map(typesByName::get)
                .toList();
    }

    private static boolean isDirectlyRecursive(final TypeDescriptor component, final TypeDescriptor target) {
        final var unwrapped = component instanceof NullableDescriptor nullable ? nullable.baseType() : component;
        return unwrapped.equals(target);
    }

    public static ZeronLibraryIndex fromCompilation(
            final List<CompilationUnit> units,
            final Function<Stmt.FunctionDeclaration, String> functionOwners,
            final Function<Stmt.FunctionDeclaration, FunctionDescriptor> functionTypes,
            final Function<Stmt.Var, TypeDescriptor> valueTypes,
            final Function<Stmt.Var, String> valueOwners,
            final String initializationOwner,
            final boolean includeBundledSources) {
        return fromCompilation(
                units,
                functionOwners,
                functionTypes,
                valueTypes,
                valueOwners,
                initializationOwner,
                includeBundledSources,
                _ -> null);
    }

    /// @param immutabilityFacts pinned deep-immutability facts by qualified name (ZEP-0196); a
    ///                          missing fact is exported as absent, which consumers treat as "not
    ///                          immutable"
    public static ZeronLibraryIndex fromCompilation(
            final List<CompilationUnit> units,
            final Function<Stmt.FunctionDeclaration, String> functionOwners,
            final Function<Stmt.FunctionDeclaration, FunctionDescriptor> functionTypes,
            final Function<Stmt.Var, TypeDescriptor> valueTypes,
            final Function<Stmt.Var, String> valueOwners,
            final String initializationOwner,
            final boolean includeBundledSources,
            final Function<String, ImmutabilityFactExport> immutabilityFacts) {
        return fromCompilation(
                units,
                functionOwners,
                functionTypes,
                valueTypes,
                valueOwners,
                initializationOwner,
                includeBundledSources,
                immutabilityFacts,
                List.of(),
                _ -> null);
    }

    /// @param shapes the exported function-shape table (ZEP-0199 stage 3); an empty table means a
    ///               consumer falls back to this compilation's own shape emission for every shape
    public static ZeronLibraryIndex fromCompilation(
            final List<CompilationUnit> units,
            final Function<Stmt.FunctionDeclaration, String> functionOwners,
            final Function<Stmt.FunctionDeclaration, FunctionDescriptor> functionTypes,
            final Function<Stmt.Var, TypeDescriptor> valueTypes,
            final Function<Stmt.Var, String> valueOwners,
            final String initializationOwner,
            final boolean includeBundledSources,
            final Function<String, ImmutabilityFactExport> immutabilityFacts,
            final List<FunctionShapeExport> shapes) {
        return fromCompilation(
                units,
                functionOwners,
                functionTypes,
                valueTypes,
                valueOwners,
                initializationOwner,
                includeBundledSources,
                immutabilityFacts,
                shapes,
                _ -> null,
                _ -> null);
    }

    public static ZeronLibraryIndex fromCompilation(
            final List<CompilationUnit> units,
            final Function<Stmt.FunctionDeclaration, String> functionOwners,
            final Function<Stmt.FunctionDeclaration, FunctionDescriptor> functionTypes,
            final Function<Stmt.Var, TypeDescriptor> valueTypes,
            final Function<Stmt.Var, String> valueOwners,
            final String initializationOwner,
            final boolean includeBundledSources,
            final Function<String, ImmutabilityFactExport> immutabilityFacts,
            final List<FunctionShapeExport> shapes,
            final Function<Stmt.FunctionDeclaration, String> predicateEncodings) {
        return fromCompilation(
                units,
                functionOwners,
                functionTypes,
                valueTypes,
                valueOwners,
                initializationOwner,
                includeBundledSources,
                immutabilityFacts,
                shapes,
                predicateEncodings,
                _ -> null);
    }

    /// @param predicateEncodings normalized predicate encodings for public predicate functions
    ///                           (ZEP-0141); absent or null degrades to an ordinary function
    /// @param parameterRefinementEncodings per-parameter closed refinement encodings (ZEP-0144)
    public static ZeronLibraryIndex fromCompilation(
            final List<CompilationUnit> units,
            final Function<Stmt.FunctionDeclaration, String> functionOwners,
            final Function<Stmt.FunctionDeclaration, FunctionDescriptor> functionTypes,
            final Function<Stmt.Var, TypeDescriptor> valueTypes,
            final Function<Stmt.Var, String> valueOwners,
            final String initializationOwner,
            final boolean includeBundledSources,
            final Function<String, ImmutabilityFactExport> immutabilityFacts,
            final List<FunctionShapeExport> shapes,
            final Function<Stmt.FunctionDeclaration, String> predicateEncodings,
            final Function<Stmt.FunctionDeclaration, List<String>> parameterRefinementEncodings) {
        return fromCompilation(
                units,
                functionOwners,
                functionTypes,
                valueTypes,
                valueOwners,
                initializationOwner,
                includeBundledSources,
                immutabilityFacts,
                shapes,
                predicateEncodings,
                parameterRefinementEncodings,
                _ -> null);
    }

    public static ZeronLibraryIndex fromCompilation(
            final List<CompilationUnit> units,
            final Function<Stmt.FunctionDeclaration, String> functionOwners,
            final Function<Stmt.FunctionDeclaration, FunctionDescriptor> functionTypes,
            final Function<Stmt.Var, TypeDescriptor> valueTypes,
            final Function<Stmt.Var, String> valueOwners,
            final String initializationOwner,
            final boolean includeBundledSources,
            final Function<String, ImmutabilityFactExport> immutabilityFacts,
            final List<FunctionShapeExport> shapes,
            final Function<Stmt.FunctionDeclaration, String> predicateEncodings,
            final Function<Stmt.FunctionDeclaration, List<String>> parameterRefinementEncodings,
            final Function<Stmt.FunctionDeclaration, String> returnRefinementEncodings) {
        return fromCompilation(
                units,
                functionOwners,
                functionTypes,
                valueTypes,
                valueOwners,
                initializationOwner,
                includeBundledSources,
                immutabilityFacts,
                shapes,
                predicateEncodings,
                parameterRefinementEncodings,
                returnRefinementEncodings,
                Map.of(),
                Map.of());
    }

    public static ZeronLibraryIndex fromCompilation(
            final List<CompilationUnit> units,
            final Function<Stmt.FunctionDeclaration, String> functionOwners,
            final Function<Stmt.FunctionDeclaration, FunctionDescriptor> functionTypes,
            final Function<Stmt.Var, TypeDescriptor> valueTypes,
            final Function<Stmt.Var, String> valueOwners,
            final String initializationOwner,
            final boolean includeBundledSources,
            final Function<String, ImmutabilityFactExport> immutabilityFacts,
            final List<FunctionShapeExport> shapes,
            final Function<Stmt.FunctionDeclaration, String> predicateEncodings,
            final Function<Stmt.FunctionDeclaration, List<String>> parameterRefinementEncodings,
            final Function<Stmt.FunctionDeclaration, String> returnRefinementEncodings,
            final Map<TypeParameterDescriptor, Set<Integer>> requiredContractMethodSlots,
            final Map<String, Stmt.ContractDecl> contracts) {
        final var exports = new ArrayList<ExportedDeclaration>();
        final var receiverVariants = new ArrayList<ReceiverVariantExport>();
        var witnessIndex = 0;
        for (final var unit : units) {
            if (unit.metadataOnly()
                    || !includeBundledSources && StandardLibraryInfo.isBundledSourcePath(unit.sourcePath())) continue;
            for (final var member : NamespaceMembers.flatten(unit.declarations())) {
                final var declaration = member.declaration();
                switch (declaration) {
                    case Stmt.ExtensionMethod extension
                    when extension.isPublic() -> {
                        final var name = NamespaceMembers.qualifiedName(
                                unit.packageName(),
                                member.namespaceName(),
                                extension.name().lexeme());
                        final var owner = functionOwners.apply(extension);
                        if (owner == null) {
                            throw new IllegalStateException("Missing resolved owner for extension " + name);
                        }
                        final var signature = functionTypes.apply(extension);
                        exports.add(new ExtensionExport(
                                name,
                                owner,
                                member.namespaceName(),
                                extension.receiverType(),
                                extension.receiverTypeParameters().size(),
                                signature,
                                extension.isMutating(),
                                extension.minimumCallArity(),
                                extension.variadic(),
                                extension.property(),
                                extension.parameters().stream()
                                        .map(Token::lexeme)
                                        .toList(),
                                parameterRefinementEncodings.apply(extension)));
                        appendRequiredCallableVariants(
                                receiverVariants, name, signature, requiredContractMethodSlots, contracts);
                    }
                    case Stmt.FunctionDeclaration function
                    when function.isPublic() -> {
                        final var name = member.namespaceName() == null
                                ? qualify(unit.packageName(), function.name().lexeme())
                                : NamespaceMembers.qualifiedName(
                                        unit.packageName(),
                                        member.namespaceName(),
                                        function.name().lexeme());
                        final var signature = functionTypes.apply(function);
                        final var owner = functionOwners.apply(function);
                        if (signature == null || owner == null) {
                            throw new IllegalStateException("Missing resolved signature or owner for " + name);
                        }
                        final var predicateEncoding = predicateEncodings.apply(function);
                        exports.add(new FunctionExport(
                                name,
                                owner,
                                member.namespaceName(),
                                signature,
                                function.minimumArity(),
                                function.variadic(),
                                function.parameters().stream()
                                        .map(Token::lexeme)
                                        .toList(),
                                predicateEncoding,
                                parameterRefinementEncodings.apply(function),
                                returnRefinementEncodings.apply(function)));
                        appendRequiredCallableVariants(
                                receiverVariants, name, signature, requiredContractMethodSlots, contracts);
                    }
                    case Stmt.Var variable
                    when variable.isPublic() -> {
                        final var name = member.namespaceName() == null
                                ? qualify(unit.packageName(), variable.name().lexeme())
                                : NamespaceMembers.qualifiedName(
                                        unit.packageName(),
                                        member.namespaceName(),
                                        variable.name().lexeme());
                        final var owner = valueOwners.apply(variable);
                        if (owner == null) {
                            throw new IllegalStateException("Missing resolved owner for value " + name);
                        }
                        exports.add(new ValueExport(
                                name, owner, initializationOwner, member.namespaceName(), valueTypes.apply(variable)));
                        if (variable.initializer() instanceof com.maruseron.zeron.ast.Expr.ModelLiteral model
                                && model.declaration() != null) {
                            exports.add(modelExport(name, model));
                            exports.add(modelClassExport(model.generatedClassName(), model.declaration()));
                        }
                    }
                    case Stmt.ClassDecl classDeclaration
                    when classDeclaration.isPublic() -> {
                        final var classQualifiedName = qualify(
                                unit.packageName(), classDeclaration.name().lexeme());
                        exports.add(new ClassExport(
                                classQualifiedName,
                                classDeclaration.typeParameters(),
                                classDeclaration.contractUses().stream()
                                        .map(use ->
                                                new ContractUseExport(use.name().lexeme(), use.typeArguments()))
                                        .toList(),
                                classDeclaration.canonicalConstructorTypes(),
                                canonicalConstructorParameterNames(classDeclaration),
                                classDeclaration.constructor().isPublic(),
                                classDeclaration.isEffect(),
                                classDeclaration.namedConstructors().stream()
                                        .filter(Stmt.NamedConstructor::isPublic)
                                        .map(constructor -> new NamedConstructorExport(
                                                constructor.name().lexeme(),
                                                constructor.typeDescriptor(),
                                                constructor.variadic(),
                                                constructor.parameters().stream()
                                                        .map(Token::lexeme)
                                                        .toList()))
                                        .toList(),
                                classDeclaration.methods().stream()
                                        .filter(Stmt.Method::isPublic)
                                        .map(method -> new MethodExport(
                                                method.name().lexeme(),
                                                method.typeDescriptor(),
                                                method.isMutating(),
                                                false,
                                                method.minimumArity(),
                                                method.variadic(),
                                                method.parameters().stream()
                                                        .map(Token::lexeme)
                                                        .toList(),
                                                false,
                                                parameterRefinementEncodings.apply(method),
                                                returnRefinementEncodings.apply(method)))
                                        .toList(),
                                classDeclaration.properties().stream()
                                        .filter(Stmt.Property::isPublic)
                                        .map(property -> new PropertyExport(
                                                property.name().lexeme(),
                                                property.type(),
                                                property.isMutating(),
                                                property.borrowReceiver()))
                                        .toList(),
                                classDeclaration.patterns().stream()
                                        .filter(Stmt.Pattern::isPublic)
                                        .map(pattern -> new PatternExport(
                                                pattern.name().lexeme(),
                                                pattern.outputs().stream()
                                                        .map(output -> new PatternOutputExport(
                                                                output.name().lexeme(), output.type()))
                                                        .toList(),
                                                pattern.refutable()))
                                        .toList(),
                                classDeclaration.literalSuffixes().stream()
                                        .map(suffix -> new LiteralSuffixExport(
                                                suffix.name().lexeme(),
                                                LiteralSuffixOrigin.CLASS,
                                                suffix.factories().stream()
                                                        .map(factory -> new LiteralSuffixFactoryExport(
                                                                factory.category(),
                                                                factory.input(),
                                                                factory.signed(),
                                                                factory.constructorName()
                                                                        .lexeme()))
                                                        .toList()))
                                        .toList(),
                                classDeclaration.dataClass(),
                                classDeclaration.constructorEffects(),
                                classDeclaration.responseType(),
                                classDeclaration.fields().stream()
                                        .map(field ->
                                                new FieldExport(field.name().lexeme(), field.type(), field.readOnly()))
                                        .toList(),
                                immutabilityFacts.apply(classQualifiedName),
                                classDeclaration.canonicalConstructorOnceResult(),
                                classDeclaration.onceConstructors(),
                                classDeclaration.scopedConstructors(),
                                classDeclaration.immutable()));
                        classDeclaration.methods().stream()
                                .filter(Stmt.Method::isPublic)
                                .forEach(method -> addDocumentationExport(
                                        exports,
                                        unit,
                                        classQualifiedName + "." + method.name().lexeme(),
                                        method.name()));
                        if (classDeclaration.constructor().isPublic()) {
                            addDocumentationExport(
                                    exports,
                                    unit,
                                    classQualifiedName + ".new",
                                    classDeclaration.constructor().name());
                        }
                        classDeclaration.properties().stream()
                                .filter(Stmt.Property::isPublic)
                                .forEach(property -> addDocumentationExport(
                                        exports,
                                        unit,
                                        classQualifiedName + "."
                                                + property.name().lexeme(),
                                        property.name()));
                        classDeclaration.namedConstructors().stream()
                                .filter(Stmt.NamedConstructor::isPublic)
                                .forEach(constructor -> addDocumentationExport(
                                        exports,
                                        unit,
                                        classQualifiedName + "."
                                                + constructor.name().lexeme(),
                                        constructor.name()));
                        classDeclaration.patterns().stream()
                                .filter(Stmt.Pattern::isPublic)
                                .forEach(pattern -> addDocumentationExport(
                                        exports,
                                        unit,
                                        classQualifiedName + "."
                                                + pattern.name().lexeme(),
                                        pattern.name()));
                        for (final var method : classDeclaration.methods()) {
                            if (!method.isPublic()) continue;
                            final var family = classDeclaration.methods().stream()
                                            .filter(other -> other.name()
                                                    .lexeme()
                                                    .equals(method.name().lexeme()))
                                            .count()
                                    > 1;
                            final var receiverContext = method.typeDescriptor().receiverContext();
                            if (!family && receiverContext.ordinary()) continue;
                            final var jvmName = family && !receiverContext.ordinary()
                                    ? receiverContext.jvmName(method.name().lexeme())
                                    : method.name().lexeme();
                            receiverVariants.add(new ReceiverVariantExport(
                                    classQualifiedName,
                                    "",
                                    method.name().lexeme(),
                                    receiverContext,
                                    jvmName,
                                    false,
                                    false,
                                    true));
                        }
                        addDerivedWitnessExports(
                                exports,
                                unit.packageName(),
                                unit.imports(),
                                classDeclaration.name(),
                                classDeclaration.typeParameters(),
                                classDeclaration.derivedContracts(),
                                derivedComponentTypes(classDeclaration));
                    }
                    case Stmt.ExternalClass externalClass
                    when externalClass.isPublic() -> {
                        final var externalClassQualifiedName =
                                qualify(unit.packageName(), externalClass.name().lexeme());
                        exports.add(new ExternalClassExport(
                                externalClassQualifiedName,
                                externalClass.javaBinaryName(),
                                externalClass.constructors().stream()
                                        .filter(Stmt.ExternalConstructor::isPublic)
                                        .map(constructor -> new ExternalConstructorExport(
                                                constructor.parameterTypes(),
                                                constructor.exceptionMappings().stream()
                                                        .map(mapping -> new ExternalExceptionMappingExport(
                                                                mapping.javaExceptionType()
                                                                        .name(),
                                                                mapping.effectType()
                                                                        .name(),
                                                                mapping.constructorName()
                                                                        .lexeme()))
                                                        .toList()))
                                        .toList(),
                                externalClass.methods().stream()
                                        .filter(Stmt.ExternalMethod::isPublic)
                                        .map(method -> new ExternalMethodExport(
                                                method.typeDescriptor(),
                                                method.isStatic(),
                                                method.isMutating(),
                                                method.exceptionMappings().stream()
                                                        .map(mapping -> new ExternalExceptionMappingExport(
                                                                mapping.javaExceptionType()
                                                                        .name(),
                                                                mapping.effectType()
                                                                        .name(),
                                                                mapping.constructorName()
                                                                        .lexeme()))
                                                        .toList()))
                                        .toList(),
                                externalClass.staticProperties().stream()
                                        .filter(Stmt.ExternalStaticProperty::isPublic)
                                        .map(property -> new ExternalStaticPropertyExport(
                                                property.name().lexeme(), property.type()))
                                        .toList()));
                        externalClass.constructors().stream()
                                .filter(Stmt.ExternalConstructor::isPublic)
                                .forEach(constructor -> addDocumentationExport(
                                        exports,
                                        unit,
                                        externalClassQualifiedName + "."
                                                + constructor.name().lexeme(),
                                        constructor.name()));
                        externalClass.methods().stream()
                                .filter(Stmt.ExternalMethod::isPublic)
                                .forEach(method -> addDocumentationExport(
                                        exports,
                                        unit,
                                        externalClassQualifiedName + "."
                                                + method.name().lexeme(),
                                        method.name()));
                        externalClass.staticProperties().stream()
                                .filter(Stmt.ExternalStaticProperty::isPublic)
                                .forEach(property -> addDocumentationExport(
                                        exports,
                                        unit,
                                        externalClassQualifiedName + "."
                                                + property.name().lexeme(),
                                        property.name()));
                    }
                    case Stmt.SumDecl sum
                    when sum.isPublic() -> {
                        final var sumQualifiedName =
                                qualify(unit.packageName(), sum.name().lexeme());
                        exports.add(new SumExport(
                                sumQualifiedName,
                                sum.typeParameters(),
                                sum.cases().stream()
                                        .map(sumCase -> new SumCaseExport(
                                                sumCase.name().lexeme(),
                                                sumCase.typeParameters(),
                                                sumCase.payloads().stream()
                                                        .map(payload -> new SumPayloadExport(
                                                                payload.name().lexeme(), payload.type()))
                                                        .toList()))
                                        .toList(),
                                immutabilityFacts.apply(sumQualifiedName)));
                        sum.cases()
                                .forEach(sumCase -> addDocumentationExport(
                                        exports,
                                        unit,
                                        sumQualifiedName + "." + sumCase.name().lexeme(),
                                        sumCase.name()));
                        addDerivedWitnessExports(
                                exports,
                                unit.packageName(),
                                unit.imports(),
                                sum.name(),
                                sum.typeParameters(),
                                sum.derivedContracts(),
                                sum.cases().stream()
                                        .flatMap(sumCase -> sumCase.payloads().stream())
                                        .map(Stmt.SumPayload::type)
                                        .toList());
                    }
                    case Stmt.ProductDecl product
                    when product.isPublic() -> {
                        final var productQualifiedName =
                                qualify(unit.packageName(), product.name().lexeme());
                        exports.add(new ProductExport(
                                productQualifiedName,
                                product.typeParameters(),
                                product.components().stream()
                                        .map(component -> new ProductComponentExport(
                                                component.name().lexeme(), component.type()))
                                        .toList(),
                                immutabilityFacts.apply(productQualifiedName)));
                        product.components()
                                .forEach(component -> addDocumentationExport(
                                        exports,
                                        unit,
                                        productQualifiedName + "."
                                                + component.name().lexeme(),
                                        component.name()));
                        addDerivedWitnessExports(
                                exports,
                                unit.packageName(),
                                unit.imports(),
                                product.name(),
                                product.typeParameters(),
                                product.derivedContracts(),
                                product.components().stream()
                                        .map(Stmt.ProductComponent::type)
                                        .toList());
                    }
                    case Stmt.NewtypeDecl newtype
                    when newtype.isPublic() -> {
                        final var newtypeQualifiedName =
                                qualify(unit.packageName(), newtype.name().lexeme());
                        exports.add(new NewtypeExport(
                                newtypeQualifiedName,
                                newtype.typeParameters(),
                                newtype.underlyingType(),
                                newtype.validator() != null,
                                encodePredicate(newtype),
                                immutabilityFacts.apply(newtypeQualifiedName)));
                        addDerivedWitnessExports(
                                exports,
                                unit.packageName(),
                                unit.imports(),
                                newtype.name(),
                                newtype.typeParameters(),
                                newtype.derivedContracts(),
                                List.of(newtype.underlyingType()));
                    }
                    case Stmt.EffectAliasDecl alias
                    when alias.isPublic() -> {
                        final var aliasQualifiedName =
                                qualify(unit.packageName(), alias.name().lexeme());
                        exports.add(new EffectAliasExport(
                                aliasQualifiedName, alias.isResolved() ? alias.expansion() : alias.members()));
                        addDocumentationExport(exports, unit, aliasQualifiedName, alias.name());
                    }
                    case Stmt.ContractDecl contract
                    when contract.isPublic() -> {
                        exports.add(new ContractExport(
                                qualify(unit.packageName(), contract.name().lexeme()),
                                contract.typeParameters(),
                                contract.requiredContracts().stream()
                                        .map(use ->
                                                new ContractUseExport(use.name().lexeme(), use.typeArguments()))
                                        .toList(),
                                contract.methods().stream()
                                        .map(method -> new MethodExport(
                                                method.name().lexeme(),
                                                method.typeDescriptor(),
                                                method.isMutating(),
                                                method.isDefault(),
                                                method.minimumArity(),
                                                method.variadic(),
                                                method.parameters().stream()
                                                        .map(Token::lexeme)
                                                        .toList(),
                                                method.isStatic()))
                                        .toList(),
                                contract.properties().stream()
                                        .map(property -> new PropertyExport(
                                                property.name().lexeme(),
                                                property.type(),
                                                property.isMutating(),
                                                property.borrowReceiver()))
                                        .toList(),
                                contract.isSealed(),
                                contract.higherKinded(),
                                contract.permittedClasses().stream()
                                        .map(use ->
                                                new ContractUseExport(use.name().lexeme(), use.typeArguments()))
                                        .toList(),
                                immutabilityFacts.apply(qualify(
                                        unit.packageName(), contract.name().lexeme()))));
                        final var contractQualifiedName =
                                qualify(unit.packageName(), contract.name().lexeme());
                        for (final var method : contract.methods()) {
                            final var family = contract.methods().stream()
                                            .filter(other -> other.name()
                                                    .lexeme()
                                                    .equals(method.name().lexeme()))
                                            .count()
                                    > 1;
                            final var receiverContext = method.typeDescriptor().receiverContext();
                            if (!family && receiverContext.ordinary()) continue;
                            final var jvmName = family && !receiverContext.ordinary()
                                    ? receiverContext.jvmName(method.name().lexeme())
                                    : method.name().lexeme();
                            receiverVariants.add(new ReceiverVariantExport(
                                    contractQualifiedName,
                                    contractQualifiedName,
                                    method.name().lexeme(),
                                    receiverContext,
                                    jvmName,
                                    method.isDefault(),
                                    true,
                                    false));
                        }
                        contract.methods()
                                .forEach(method -> addDocumentationExport(
                                        exports,
                                        unit,
                                        contractQualifiedName + "."
                                                + method.name().lexeme(),
                                        method.name()));
                        contract.properties()
                                .forEach(property -> addDocumentationExport(
                                        exports,
                                        unit,
                                        contractQualifiedName + "."
                                                + property.name().lexeme(),
                                        property.name()));
                    }
                    case Stmt.Witness witness -> {
                        final var ownerAttached = isClassHktImplementation(unit, witness);
                        final var defaultWitness = witness.isDefault() || ownerAttached;
                        final var exportedName = witness.sourceName() != null
                                ? witness.sourceName().lexeme()
                                : defaultWitness
                                        ? "$zeron$default$"
                                                + simpleName(
                                                        witness.contractType().name())
                                                + "$"
                                                + simpleName(
                                                        witness.targetType().name())
                                                + "$" + witnessIndex++
                                        : "$zeron$witness$" + witnessIndex++;
                        final var qualifiedName =
                                unit.packageName().isEmpty() ? exportedName : unit.packageName() + "." + exportedName;
                        final var exported = defaultWitness
                                ? targetTypeIsPublic(unit, witness.targetType())
                                : witness.sourceName() == null || witness.isPublic();
                        if (exported) {
                            exports.add(new WitnessExport(
                                    qualifiedName,
                                    witness.typeParameters(),
                                    witness.contractType(),
                                    witness.targetType(),
                                    witness.methods().stream()
                                            .map(method -> {
                                                final var helperName = method.implementation()
                                                        .name()
                                                        .lexeme();
                                                final var helperQualifiedName = qualify(unit.packageName(), helperName);
                                                final var helperOwner = functionOwners.apply(method.implementation());
                                                if (helperOwner == null) {
                                                    throw new IllegalStateException(
                                                            "Missing resolved owner for witness method "
                                                                    + helperQualifiedName);
                                                }
                                                return new WitnessMethodExport(
                                                        method.requirementName().lexeme(),
                                                        helperQualifiedName,
                                                        helperOwner,
                                                        helperName,
                                                        method.methodSignature().typeDescriptor(),
                                                        method.implementation().typeDescriptor(),
                                                        method.methodSignature().minimumArity(),
                                                        method.implementation().minimumArity(),
                                                        method.methodSignature().variadic(),
                                                        method.methodSignature().parameters().stream()
                                                                .map(Token::lexeme)
                                                                .toList(),
                                                        method.isStatic());
                                            })
                                            .toList(),
                                    witness.derived(),
                                    witness.higherKinded(),
                                    witness.requirements().stream()
                                            .map(requirement -> new WitnessRequirementExport(
                                                    requirement.contractType(), requirement.targetType()))
                                            .toList(),
                                    defaultWitness));
                        }
                    }
                    default -> {}
                }
            }
            for (final var documented : unit.documentation().entrySet()) {
                final var member = NamespaceMembers.flatten(unit.declarations()).stream()
                        .filter(candidate -> declarationToken(candidate.declaration()) == documented.getKey())
                        .filter(candidate -> isPublicDeclaration(candidate.declaration()))
                        .findFirst()
                        .orElse(null);
                if (member == null) continue;
                final var name = declarationToken(member.declaration());
                final var qualifiedName = member.namespaceName() == null
                        ? qualify(unit.packageName(), name.lexeme())
                        : NamespaceMembers.qualifiedName(unit.packageName(), member.namespaceName(), name.lexeme());
                exports.add(new DocumentationExport(qualifiedName, documented.getValue()));
            }
            for (final var member : NamespaceMembers.flatten(unit.declarations())) {
                if (!(member.declaration() instanceof Stmt.AnnotationDeclaration annotation) || !annotation.isPublic())
                    continue;
                final var qualifiedName = member.namespaceName() == null
                        ? qualify(unit.packageName(), annotation.name().lexeme())
                        : NamespaceMembers.qualifiedName(
                                unit.packageName(),
                                member.namespaceName(),
                                simpleName(annotation.name().lexeme()));
                exports.add(new AnnotationDeclarationExport(
                        qualifiedName,
                        true,
                        annotation.targets(),
                        annotation.parameters().stream()
                                .map(parameter -> {
                                    if (parameter.defaultValue() != null && parameter.resolvedDefault() == null) {
                                        throw new IllegalStateException(
                                                "Unresolved annotation default for " + qualifiedName + "."
                                                        + parameter.name().lexeme());
                                    }
                                    return new AnnotationParameterExport(
                                            parameter.name().lexeme(), parameter.type(), parameter.resolvedDefault());
                                })
                                .toList()));
            }
            for (final var site : unit.annotationSites()) {
                if (!site.isPublic()) continue;
                final var targetName = qualify(unit.packageName(), site.targetName());
                for (final var application : site.applications()) {
                    if (application.resolvedName() == null) {
                        throw new IllegalStateException("Unresolved annotation application at "
                                + application.location().span());
                    }
                    exports.add(new AnnotationApplicationExport(
                            targetName,
                            unit.packageName(),
                            site.target(),
                            targetName,
                            site.signature(),
                            site.parameterIndex(),
                            application.resolvedName(),
                            application.resolvedArguments().stream()
                                    .map(argument -> new AnnotationArgumentExport(argument.name(), argument.value()))
                                    .toList()));
                }
            }
            for (final var declaration : unit.declarations()) {
                if (declaration instanceof Stmt.Namespace namespace
                        && NamespaceMembers.flatten(List.of(namespace)).stream()
                                .anyMatch(member -> isPublicDeclaration(member.declaration()))) {
                    addDocumentationExport(
                            exports,
                            unit,
                            qualify(unit.packageName(), namespace.name().lexeme()),
                            namespace.name());
                }
            }
        }
        exports.sort(Comparator.comparing(ExportedDeclaration::qualifiedName)
                .thenComparing(declaration -> declaration.getClass().getName()));
        receiverVariants.sort(Comparator.comparing(ReceiverVariantExport::ownerName)
                .thenComparing(ReceiverVariantExport::operationName)
                .thenComparing(variant -> variant.receiverContext().name())
                .thenComparing(ReceiverVariantExport::jvmName));
        return new ZeronLibraryIndex(StandardLibraryInfo.API_VERSION, exports, shapes, receiverVariants);
    }

    private static void appendRequiredCallableVariants(
            final List<ReceiverVariantExport> receiverVariants,
            final String qualifiedName,
            final FunctionDescriptor signature,
            final Map<TypeParameterDescriptor, Set<Integer>> requiredContractMethodSlots,
            final Map<String, Stmt.ContractDecl> contracts) {
        if (requiredContractMethodSlots == null
                || requiredContractMethodSlots.isEmpty()
                || signature == null
                || contracts == null) return;
        final var typeParameters = signature.typeParameters();
        for (var parameterIndex = 0; parameterIndex < typeParameters.size(); parameterIndex++) {
            final var parameter = typeParameters.get(parameterIndex);
            final var usedSlots = requiredCallableSlots(requiredContractMethodSlots, parameter);
            if (usedSlots == null || usedSlots.isEmpty()) continue;
            for (final var key : usedSlots) {
                final var boundIndex = Math.floorDiv(key, 65_536);
                final var slotIndex = Math.floorMod(key, 65_536);
                if (boundIndex < 0 || boundIndex >= parameter.bounds().size()) continue;
                final var bound = parameter.bounds().get(boundIndex);
                final var contractUse = ContractComposition.fromType(bound);
                if (contractUse == null) continue;
                final var methods = ContractComposition.methods(contracts, contractUse);
                if (slotIndex < 0 || slotIndex >= methods.size()) continue;
                final var method = methods.get(slotIndex).method();
                final var receiverContext = method.typeDescriptor().receiverContext();
                final var family = methods.stream()
                                .filter(other -> other.method()
                                        .name()
                                        .lexeme()
                                        .equals(method.name().lexeme()))
                                .count()
                        > 1;
                final var jvmName = family && !receiverContext.ordinary()
                        ? receiverContext.jvmName(method.name().lexeme())
                        : method.name().lexeme();
                receiverVariants.add(new ReceiverVariantExport(
                        ZeronLibraryIndex.requiredCallableOwnerName(
                                qualifiedName, parameterIndex, boundIndex, slotIndex),
                        contractUse.name().lexeme(),
                        method.name().lexeme(),
                        receiverContext,
                        jvmName,
                        method.isDefault(),
                        true,
                        false));
            }
        }
    }

    private static Set<Integer> requiredCallableSlots(
            final Map<TypeParameterDescriptor, Set<Integer>> requiredContractMethodSlots,
            final TypeParameterDescriptor parameter) {
        final var direct = requiredContractMethodSlots.get(parameter);
        if (direct != null) return direct;
        for (final var entry : requiredContractMethodSlots.entrySet()) {
            if (entry.getKey().equals(parameter)) return entry.getValue();
        }
        return null;
    }

    private static ModelExport modelExport(
            final String qualifiedName, final com.maruseron.zeron.ast.Expr.ModelLiteral model) {
        final var assignmentTypes = model.declaration().canonicalConstructorTypes();
        final var assignments = new ArrayList<ModelAssignmentExport>();
        for (int index = 0; index < model.assignments.size(); index++) {
            assignments.add(new ModelAssignmentExport(
                    model.assignments.get(index).property().lexeme(),
                    index < assignmentTypes.size() ? assignmentTypes.get(index) : TypeDescriptor.ofInfer()));
        }
        return new ModelExport(
                qualifiedName,
                model.generatedClassName(),
                model.targetType(),
                new ContractUseExport(model.contract.name().lexeme(), model.contract.typeArguments()),
                model.resolvedMappings().stream()
                        .map(mapping -> new ModelFieldExport(
                                mapping.propertyId(),
                                mapping.externalName(),
                                mapping.annotations().stream()
                                        .filter(application -> application.resolvedName() != null)
                                        .map(application -> new ModelFieldAnnotationExport(
                                                application.resolvedName(),
                                                application.resolvedArguments().stream()
                                                        .map(argument -> new AnnotationArgumentExport(
                                                                argument.name(), argument.value()))
                                                        .toList()))
                                        .toList()))
                        .toList(),
                assignments);
    }

    /// Exports a model's implementation class. Consumers never construct it: the model's value
    /// comes from the library's accessor, so only its contracts and readable properties matter.
    private static ClassExport modelClassExport(final String qualifiedName, final Stmt.ClassDecl declaration) {
        return new ClassExport(
                qualifiedName,
                declaration.typeParameters(),
                declaration.contractUses().stream()
                        .map(use -> new ContractUseExport(use.name().lexeme(), use.typeArguments()))
                        .toList(),
                List.of(),
                List.of(),
                false,
                false,
                List.of(),
                List.of(),
                declaration.properties().stream()
                        .filter(Stmt.Property::isPublic)
                        .map(property -> new PropertyExport(
                                property.name().lexeme(),
                                property.type(),
                                property.isMutating(),
                                property.borrowReceiver()))
                        .toList(),
                List.of(),
                List.of(),
                false,
                List.of(),
                null,
                List.of(),
                null);
    }

    private static boolean targetTypeIsPublic(final CompilationUnit unit, final TypeDescriptor targetType) {
        if (BuiltinTypes.isIntrinsicTarget(targetType)) return true;
        final var name = targetType.name();
        if (name == null) return false;
        final var simple = simpleName(name);
        return NamespaceMembers.flatten(unit.declarations()).stream()
                .map(entry -> entry.declaration())
                .filter(declaration -> declarationToken(declaration) != null
                        && simpleName(declarationToken(declaration).lexeme()).equals(simple))
                .anyMatch(ZeronLibraryIndexBuilder::isPublicDeclaration);
    }

    private static boolean isClassHktImplementation(final CompilationUnit unit, final Stmt.Witness witness) {
        return NamespaceMembers.flatten(unit.declarations()).stream()
                .map(NamespaceMembers.Member::declaration)
                .filter(Stmt.ClassDecl.class::isInstance)
                .map(Stmt.ClassDecl.class::cast)
                .anyMatch(classDeclaration ->
                        classDeclaration.higherKindedImplementations().contains(witness));
    }

    private static boolean isPublicDeclaration(final Stmt declaration) {
        return switch (declaration) {
            case Stmt.FunctionDeclaration function -> function.isPublic();
            case Stmt.Var variable -> variable.isPublic();
            case Stmt.ClassDecl classDeclaration -> classDeclaration.isPublic();
            case Stmt.ContractDecl contract -> contract.isPublic();
            case Stmt.SumDecl sum -> sum.isPublic();
            case Stmt.ProductDecl product -> product.isPublic();
            case Stmt.NewtypeDecl newtype -> newtype.isPublic();
            case Stmt.EffectAliasDecl alias -> alias.isPublic();
            case Stmt.ExternalClass externalClass -> externalClass.isPublic();
            default -> false;
        };
    }

    private static void addDocumentationExport(
            final List<ExportedDeclaration> exports,
            final CompilationUnit unit,
            final String qualifiedName,
            final Token name) {
        final var markdown = unit.documentation().get(name);
        if (markdown != null) exports.add(new DocumentationExport(qualifiedName, markdown));
    }

    private static List<String> canonicalConstructorParameterNames(final Stmt.ClassDecl declaration) {
        if (declaration.dataClass()) {
            return declaration.dataComponents().stream()
                    .map(component -> component.name().lexeme())
                    .toList();
        }
        final var names = new ArrayList<String>();
        declaration.fields().stream()
                .filter(field -> field.initializer() == null)
                .map(field -> field.name().lexeme())
                .forEach(names::add);
        declaration.properties().stream()
                .filter(Stmt.Property::canonicalConstructorParameter)
                .map(property -> property.name().lexeme())
                .forEach(names::add);
        return List.copyOf(names);
    }

    private static Stmt.ReturnRefinement reconstructedReturnRefinement(final String encoding) {
        if (encoding == null || encoding.isBlank()) return null;
        return new Stmt.ReturnRefinement(null, null, encoding);
    }

    private static List<Stmt.ParameterRefinement> reconstructedRefinements(final List<String> parameterEncodings) {
        if (parameterEncodings == null) return null;
        if (parameterEncodings.isEmpty()) return List.of();
        final var refinements = new ArrayList<Stmt.ParameterRefinement>();
        for (final var encoding : parameterEncodings) {
            refinements.add(
                    encoding == null || encoding.isBlank() ? null : new Stmt.ParameterRefinement(null, null, encoding));
        }
        return Stmt.alignedList(refinements);
    }

    private static String qualify(final String packageName, final String name) {
        return packageName == null || packageName.isEmpty() || name.contains(".") ? name : packageName + "." + name;
    }

    private static List<Token> parameterNames(final int arity, final int line) {
        final var names = new ArrayList<Token>(arity);
        for (int i = 0; i < arity; i++) names.add(token("arg" + i, line));
        return List.copyOf(names);
    }

    private static List<Token> namedParameters(final List<String> names, final int arity, final int line) {
        if (names.isEmpty()) return parameterNames(arity, line);
        if (names.size() != arity) throw new IllegalArgumentException("Parameter names do not match signature.");
        return names.stream().map(name -> token(name, line)).toList();
    }

    private static Token token(final String name) {
        return token(name, -1);
    }

    /**
     * Encodes a stable validator over {@code value}. The value is exported positionally as {@code p0};
     * a predicate outside encoding version 1 is omitted and consumers lose only the static fact.
     */
    private static String encodePredicate(final Stmt.NewtypeDecl newtype) {
        if (newtype.validator() == null) return null;
        final var carrier = scalarType(newtype.underlyingType());
        if (carrier == null) return null;
        final var valueToken =
                new Token(TokenType.IDENTIFIER, "value", null, newtype.name().span());
        final var value = new Term.Path(valueToken, List.of(), carrier);
        final var formula = Predicates.fromValidator(newtype.validator(), value, carrier);
        return formula == null ? null : PredicateEncoding.encode(formula, value);
    }

    private static ScalarType scalarType(final TypeDescriptor type) {
        if (type instanceof IntDescriptor) return ScalarType.INT;
        if (type instanceof LongDescriptor) return ScalarType.LONG;
        if (type instanceof BooleanDescriptor) return ScalarType.BOOLEAN;
        if (type instanceof StringDescriptor) return ScalarType.STRING;
        return null;
    }

    private static Token token(final String name, final int line) {
        return new Token(TokenType.IDENTIFIER, name, null, line);
    }

    private static Expr annotationExpression(final AnnotationConstant constant, final TypeDescriptor type) {
        return switch (constant) {
            case AnnotationConstant.StringValue value -> new Expr.Literal(value.value(), type);
            case AnnotationConstant.BooleanValue value -> new Expr.Literal(value.value(), type);
            case AnnotationConstant.IntegerValue value ->
                new Expr.Literal(value.value(), type, value.value(), null, null);
            case AnnotationConstant.DecimalValue value ->
                new Expr.Literal(value.value(), type, null, value.value(), null);
            case AnnotationConstant.NullValue ignored -> new Expr.Literal(null, type);
            case AnnotationConstant.ArrayValue value ->
                new Expr.ArrayLiteral(
                        value.values().stream()
                                .map(element -> annotationExpression(
                                        element,
                                        type instanceof ArrayDescriptor array
                                                ? array.elementType()
                                                : TypeDescriptor.ofInfer()))
                                .toList(),
                        type);
        };
    }

    private static Stmt.AnnotationApplication annotationApplication(final AnnotationApplicationExport exported) {
        final var arguments = exported.arguments().stream()
                .map(argument -> new Stmt.AnnotationArgument(
                        token(argument.name()), annotationExpression(argument.value(), TypeDescriptor.ofInfer())))
                .toList();
        final var application = new Stmt.AnnotationApplication(
                token(exported.annotationQualifiedName()), arguments, token(exported.targetName()));
        application.resolve(
                exported.annotationQualifiedName(),
                exported.arguments().stream()
                        .map(argument -> new Stmt.ResolvedAnnotationArgument(argument.name(), argument.value()))
                        .toList());
        return application;
    }

    private static <T> List<T> append(final List<T> values, final T value) {
        final var result = new ArrayList<>(values);
        result.add(value);
        return List.copyOf(result);
    }

    private static void addNamespaceMember(final List<Stmt> statements, final String namespaceName, final Stmt member) {
        final var namespace = statements.stream()
                .filter(Stmt.Namespace.class::isInstance)
                .map(Stmt.Namespace.class::cast)
                .filter(candidate -> candidate.name().lexeme().equals(namespaceName))
                .findFirst();
        if (namespace.isPresent()) {
            final var previous = namespace.get();
            statements.set(
                    statements.indexOf(previous),
                    new Stmt.Namespace(previous.name(), append(previous.members(), member)));
        } else {
            statements.add(new Stmt.Namespace(token(namespaceName), List.of(member)));
        }
    }

    private static String packageName(final String qualifiedName) {
        final var separator = qualifiedName.lastIndexOf('.');
        return separator < 0 ? "" : qualifiedName.substring(0, separator);
    }

    private static String documentationPackageName(
            final String qualifiedName, final List<ExportedDeclaration> declarations) {
        final var related = declarations.stream()
                .filter(declaration -> !(declaration instanceof DocumentationExport))
                .filter(declaration -> qualifiedName.equals(declaration.qualifiedName())
                        || qualifiedName.startsWith(declaration.qualifiedName() + ".")
                        || declaration instanceof NamespacedDeclaration
                                && declaration.qualifiedName().startsWith(qualifiedName + "."))
                .max(Comparator.comparingInt(
                        declaration -> declaration.qualifiedName().length()))
                .orElse(null);
        if (related == null) return packageName(qualifiedName);
        return switch (related) {
            case FunctionExport function -> packageName(function.jvmOwner());
            case ExtensionExport extension -> packageName(extension.jvmOwner());
            case ValueExport value -> packageName(value.jvmOwner());
            default -> packageName(related.qualifiedName());
        };
    }

    private static String simpleName(final String qualifiedName) {
        final var separator = qualifiedName.lastIndexOf('.');
        return separator < 0 ? qualifiedName : qualifiedName.substring(separator + 1);
    }
}
