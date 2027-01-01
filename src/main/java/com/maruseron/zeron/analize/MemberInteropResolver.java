package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.domain.AnyDescriptor;
import com.maruseron.zeron.domain.AppliedConstructorDescriptor;
import com.maruseron.zeron.domain.ArrayDescriptor;
import com.maruseron.zeron.domain.BooleanDescriptor;
import com.maruseron.zeron.domain.ByteArrayDescriptor;
import com.maruseron.zeron.domain.CapturedTypeDescriptor;
import com.maruseron.zeron.domain.CharDescriptor;
import com.maruseron.zeron.domain.EffectRowDescriptor;
import com.maruseron.zeron.domain.EffectRows;
import com.maruseron.zeron.domain.EffectSubtyping;
import com.maruseron.zeron.domain.FloatDescriptor;
import com.maruseron.zeron.domain.FunctionBindingRegistry;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.GenericDescriptor;
import com.maruseron.zeron.domain.InferDescriptor;
import com.maruseron.zeron.domain.IntDescriptor;
import com.maruseron.zeron.domain.IntrinsicId;
import com.maruseron.zeron.domain.JavaCallTarget;
import com.maruseron.zeron.domain.JavaClassPath;
import com.maruseron.zeron.domain.JavaFieldTarget;
import com.maruseron.zeron.domain.JavaGenericSignatureParser;
import com.maruseron.zeron.domain.JavaTypeMapping;
import com.maruseron.zeron.domain.LongDescriptor;
import com.maruseron.zeron.domain.NewtypeRepresentations;
import com.maruseron.zeron.domain.NominalDescriptor;
import com.maruseron.zeron.domain.NullDescriptor;
import com.maruseron.zeron.domain.NullableDescriptor;
import com.maruseron.zeron.domain.ReceiverContext;
import com.maruseron.zeron.domain.ReferenceDescriptor;
import com.maruseron.zeron.domain.ResolutionError;
import com.maruseron.zeron.domain.StringDescriptor;
import com.maruseron.zeron.domain.SymbolTable;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeFormatter;
import com.maruseron.zeron.domain.TypeParameterDescriptor;
import com.maruseron.zeron.domain.TypeProjectionDescriptor;
import com.maruseron.zeron.domain.TypeSubstitution;
import com.maruseron.zeron.domain.UnitDescriptor;
import com.maruseron.zeron.domain.WitnessReference;
import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.scan.TokenType;

import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static com.maruseron.zeron.analize.Resolver.className;
import static com.maruseron.zeron.analize.Resolver.classType;
import static com.maruseron.zeron.analize.Resolver.ensureAssignable;
import static com.maruseron.zeron.analize.Resolver.qualify;
import static com.maruseron.zeron.analize.Resolver.resolveArgument;
import static com.maruseron.zeron.analize.Resolver.resolveFunctionName;
import static com.maruseron.zeron.analize.Resolver.resolveLambda;
import static com.maruseron.zeron.analize.Resolver.resolveMemberCall;
import static com.maruseron.zeron.analize.Resolver.resolveProperty;
import static com.maruseron.zeron.analize.Resolver.simpleName;
import static com.maruseron.zeron.ast.SyntheticNames.SYNTHETIC_IDENTIFIER;

final class MemberInteropResolver {
    record PropertyInfo(
            String name,
            Token nameToken,
            TypeDescriptor type,
            boolean isPublic,
            boolean isMutating,
            String ownerName,
            boolean borrowReceiver) {}

    private record SafeNavigationFlows(FlowState nonNull, FlowState nullPath) {}

    private record JavaCandidate(
            JavaClassPath.JavaMethod method,
            List<TypeDescriptor> parameterTypes,
            TypeDescriptor returnType,
            int cost,
            boolean varArgs) {}

    private static FunctionDescriptor instantiateDefaultMethodType(
            final ResolutionContext context,
            final Stmt.ClassDecl owner,
            final TypeDescriptor receiverType,
            final ResolutionResult.DefaultMethodSelection selection) {
        return (FunctionDescriptor) TypeSubstitution.substitute(
                selection.instantiatedType(),
                TypeResolver.substitutionsFor(context, owner.typeParameters(), receiverType),
                receiverWitnessIndexes(owner.typeParameters(), receiverType));
    }

    private static Map<TypeParameterDescriptor, List<WitnessReference>> receiverWitnessIndexes(
            final List<TypeParameterDescriptor> parameters, final TypeDescriptor receiverType) {
        final var baseType =
                receiverType instanceof ReferenceDescriptor reference ? reference.baseType() : receiverType;
        if (!(baseType instanceof GenericDescriptor generic)
                || parameters.size() != generic.typeParameters().size()) return Map.of();
        return WitnessSupport.byParameter(parameters, generic.witnessArguments());
    }

    /// The contract-level receiver of a default method, projected onto the concrete owner. It still
    /// carries the method's own binders, so solving it against the call receiver fixes them.
    private static TypeDescriptor instantiateDefaultReceiverPattern(
            final ResolutionContext context,
            final Stmt.ClassDecl owner,
            final TypeDescriptor receiverType,
            final ResolutionResult.DefaultMethodSelection selection) {
        if (selection.receiverPattern() == null) return null;
        return TypeSubstitution.substitute(
                selection.receiverPattern(),
                TypeResolver.substitutionsFor(context, owner.typeParameters(), receiverType));
    }

    static TypeDescriptor resolveImplicitFieldRead(final ResolutionContext context, final Expr.Variable variable) {
        final var receiverScope = context.frame.receiverScopes.peek();
        final var receiverLambdaType =
                receiverScope == null || receiverScope.token().type() == TokenType.THIS ? null : receiverScope.type();
        final var receiverOwnerType =
                receiverLambdaType != null ? receiverLambdaType : receiverScope == null ? null : receiverScope.type();
        final var ownerName = receiverOwnerType == null
                ? context.frame.currentMethodOwner == null
                        ? null
                        : context.frame.currentMethodOwner.name().lexeme()
                : Resolver.className(context, receiverOwnerType);
        if (ownerName == null) return null;
        final var owner = context.classes.get(ownerName);
        final var contract = owner == null ? context.contracts.get(ownerName) : null;
        if (owner == null && contract == null) return null;

        Stmt.Field field = null;
        if (owner != null) {
            final var availableFields = receiverLambdaType != null || context.frame.initializerVisibleFields == null
                    ? owner.fields()
                    : context.frame.initializerVisibleFields;
            field = availableFields.stream()
                    .filter(candidate -> candidate.name().lexeme().equals(variable.name.lexeme()))
                    .findFirst()
                    .orElse(null);
            if (field == null && owner.dataClass()) {
                field = owner.dataComponentFields().stream()
                        .filter(candidate -> candidate.name().lexeme().equals(variable.name.lexeme()))
                        .findFirst()
                        .orElse(null);
                if (field != null
                        && receiverLambdaType == null
                        && context.frame.initializerVisibleFields != null
                        && context.frame.initializerVisibleFields.stream()
                                .noneMatch(
                                        candidate -> candidate.name().lexeme().equals(variable.name.lexeme()))) {
                    field = null;
                }
            }
        }
        final var classProperty = field == null
                        && owner != null
                        && (receiverLambdaType != null || context.frame.initializerVisibleFields == null)
                ? owner.properties().stream()
                        .filter(candidate -> candidate.name().lexeme().equals(variable.name.lexeme()))
                        .findFirst()
                        .orElse(null)
                : null;
        final var contractProperty = field == null && classProperty == null && contract != null
                ? contract.properties().stream()
                        .filter(candidate -> candidate.name().lexeme().equals(variable.name.lexeme()))
                        .findFirst()
                        .orElse(null)
                : null;
        if (field == null && classProperty == null && contractProperty == null) return null;

        final var receiver = new Expr.Variable(
                new Token(TokenType.THIS, "this", null, variable.name.span()), TypeDescriptor.ofInfer());
        final var receiverType = ExpressionFlowResolver.resolveExpression(context, receiver);
        if (field != null) {
            ensureFieldAccessible(context, variable.name, ownerName);
        } else if (classProperty != null
                && !classProperty.isPublic()
                && !Objects.equals(context.frame.currentClassName, ownerName)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INACCESSIBLE_DECLARATION, variable.name, "Property is private."));
        }
        final var thisToken = new Token(TokenType.THIS, "this", null, variable.name.span());
        final var implicitReceiverType = context.symbols.containsSymbol(thisToken)
                ? context.symbols.getSymbol(thisToken).type()
                : TypeDescriptor.of(ownerName);
        final var effectiveReceiverType = receiverType == null ? implicitReceiverType : receiverType;
        final var receiverBaseType = effectiveReceiverType instanceof ReferenceDescriptor reference
                ? reference.baseType()
                : effectiveReceiverType;
        final var declaredMemberType =
                field != null ? field.type() : classProperty != null ? classProperty.type() : contractProperty.type();
        final var typeParameters = owner != null ? owner.typeParameters() : contract.typeParameters();
        final var resolvedType = TypeSubstitution.substitute(
                declaredMemberType, TypeResolver.substitutionsFor(context, typeParameters, receiverBaseType));
        if (field != null) {
            variable.setImplicitFieldRead(receiver, ownerName, field.type(), field.readOnly());
        } else {
            final var readOnly = classProperty != null && !classProperty.isCustom() && !classProperty.isMutating();
            variable.setImplicitPropertyRead(receiver, ownerName, declaredMemberType, readOnly);
        }
        variable.setType(resolvedType);
        context.recordReference(
                variable.name,
                field != null ? field.name() : classProperty != null ? classProperty.name() : contractProperty.name(),
                resolvedType);
        final var path = ExpressionFlowResolver.stablePath(context, variable);
        if (path != null) {
            final var fact = context.frame.flowState.get(path);
            if (fact != null) {
                final var effective = ExpressionFlowResolver.effectiveType(context, resolvedType, fact);
                variable.setType(effective);
                return effective;
            }
        }
        return resolvedType;
    }

    static TypeDescriptor resolveProperty(final ResolutionContext context, final Expr.Property property) {
        final var resolved = resolveProperty(context, property, null, false);
        context.scopedFlow.checkProperty(property);
        context.affinityFlow.checkProperty(property);
        return applyStableMemberFact(context, property, resolved);
    }

    private static TypeDescriptor applyStableMemberFact(
            final ResolutionContext context, final Expr.Property property, final TypeDescriptor resolvedType) {
        if (!property.stableMember() || property.safeNavigation()) return resolvedType;
        final var path = ExpressionFlowResolver.stablePath(context, property);
        if (path == null) return resolvedType;
        final var fact = context.frame.flowState.get(path);
        if (fact == null) return resolvedType;
        final var effective = ExpressionFlowResolver.effectiveType(context, resolvedType, fact);
        property.setType(effective);
        return effective;
    }

    private static TypeDescriptor resolveProperty(
            final ResolutionContext context,
            final Expr.Property property,
            final TypeDescriptor alreadyResolvedReceiverType,
            final boolean allowMissing) {
        final var receiverPath = expressionPath(property.receiver);
        final var floatConstant = "Float".equals(receiverPath)
                ? switch (property.name.lexeme()) {
                    case "NaN" -> "NaN";
                    case "POSITIVE_INFINITY" -> "POSITIVE_INFINITY";
                    case "NEGATIVE_INFINITY" -> "NEGATIVE_INFINITY";
                    default -> null;
                }
                : null;
        if (floatConstant != null) {
            if (property.safeNavigation()) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_MEMBER_ACCESS,
                        property.name,
                        "Safe navigation cannot be used for a static property."));
            }
            property.setJavaFieldTarget(new JavaFieldTarget("java.lang.Double", floatConstant, "D", true, true));
            property.setType(TypeDescriptor.ofFloat());
            return TypeDescriptor.ofFloat();
        }
        if (receiverPath != null) {
            final var where = property.receiver instanceof Expr.Variable typeName ? typeName.name : property.name;
            final var ownerName = resolveClassName(context, receiverPath, where);
            final var externalClass = ownerName == null ? null : context.externalClasses.get(ownerName);
            final var isZeronType = ownerName != null
                    && (context.classes.containsKey(ownerName) || context.contracts.containsKey(ownerName));
            final var javaClass = ownerName == null || isZeronType ? null : context.javaClassPath.find(ownerName);
            if (javaClass != null) {
                if (property.safeNavigation()) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_MEMBER_ACCESS,
                            property.name,
                            "Safe navigation cannot be used for a static property."));
                }
                final var declaredProperty = externalClass == null
                        ? null
                        : externalClass.staticProperties().stream()
                                .filter(candidate -> candidate.name().lexeme().equals(property.name.lexeme()))
                                .findFirst()
                                .orElse(null);
                final var javaField = javaClass == null
                        ? null
                        : javaClass.fields().stream()
                                .filter(candidate -> candidate.name().equals(property.name.lexeme()))
                                .findFirst()
                                .orElse(null);
                final var fieldType =
                        javaField == null ? null : javaFieldType(context, javaClass, javaField, null, property.name);
                final var facadeFieldAllowed = externalClass != null
                        ? declaredProperty != null
                                && declaredProperty.isPublic()
                                && fieldType != null
                                && fieldType.equals(declaredProperty.type())
                        : !ownerName.equals("java.lang.System")
                                || property.name.lexeme().equals("out");
                if (javaField == null || !javaField.isStatic() || fieldType == null || !facadeFieldAllowed) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_MEMBER_ACCESS,
                            property.name,
                            "Unknown or unsupported external static property."));
                }
                if (externalClass == null && !(javaField.isFinal() && javaField.hasConstantValue())) {
                    requireUnsafeHostAccess(context, property.name);
                }
                property.setJavaFieldTarget(new JavaFieldTarget(
                        ownerName,
                        javaField.name(),
                        javaField.descriptor().descriptorString(),
                        true,
                        javaField.isFinal()));
                property.setType(fieldType);
                return fieldType;
            }
        }
        final var namespaceValueName = namespaceMemberName(context, property.receiver, property.name.lexeme());
        if (namespaceValueName != null && context.topLevelValues.containsKey(namespaceValueName)) {
            if (property.safeNavigation()) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_MEMBER_ACCESS,
                        property.name,
                        "Safe navigation cannot be used for a namespace value."));
            }
            final var value = context.topLevelValues.get(namespaceValueName);
            if (!isNamespaceMemberAccessible(context, namespaceValueName, value.isPublic())) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INACCESSIBLE_DECLARATION,
                        property.name,
                        "Namespace value '" + namespaceValueName + "' is private."));
            }
            final var symbol = context.topLevelValueSymbols.get(namespaceValueName);
            property.setNamespaceValue(symbol, value);
            final var binding = context.symbols.getSymbol(symbol);
            final var type = binding == null ? value.type() : binding.type();
            property.setType(type);
            return type;
        }
        final var receiverType = alreadyResolvedReceiverType == null
                ? ExpressionFlowResolver.resolveExpression(context, property.receiver)
                : alreadyResolvedReceiverType;
        final var unreferencedReceiverType =
                receiverType instanceof ReferenceDescriptor reference ? reference.baseType() : receiverType;
        final var nullableReceiverBase = unreferencedReceiverType instanceof NullableDescriptor nullable
                ? nullable.baseType()
                : unreferencedReceiverType;
        if (!property.safeNavigation()
                && unreferencedReceiverType instanceof NullableDescriptor
                && context.sums.values().stream()
                        .anyMatch(sum -> sum.cases().stream()
                                .anyMatch(sumCase ->
                                        sum.generatedCaseName(sumCase).equals(nullableReceiverBase.name())))) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.NULLABLE_VALUE_REQUIRES_HANDLING,
                    property.name,
                    "Cannot access property '" + property.name.lexeme()
                            + "' on a nullable receiver. Check it for null or use safe navigation ('?.')."));
        }
        final var safeFlows = property.safeNavigation()
                ? beginSafeNavigation(context, property.receiver, property.name, receiverType)
                : null;
        final var memberReceiverType =
                receiverType instanceof NullableDescriptor nullable ? nullable.baseType() : receiverType;
        final var baseType =
                memberReceiverType instanceof ReferenceDescriptor reference ? reference.baseType() : memberReceiverType;
        if (!property.safeNavigation() && !allowMissing && !isTypeParameterTypePath(property.receiver, baseType)) {
            ExpressionFlowResolver.requireNullCheckForTypeParameter(
                    context, property.receiver, baseType, property.name);
        }
        final var propertyIntrinsic = context.intrinsics.property(property.name.lexeme());
        if (propertyIntrinsic != null
                && propertyIntrinsic.id() == IntrinsicId.ARRAY_LENGTH
                && baseType instanceof ArrayDescriptor arrayType) {
            final var operation = IntrinsicResolver.resolveIntrinsic(
                    context,
                    propertyIntrinsic.id(),
                    List.of(arrayType.elementType()),
                    List.of(memberReceiverType),
                    property.name);
            property.setIntrinsicOperation(operation);
            final var resultType =
                    property.safeNavigation() ? operation.resultType().toNullable() : operation.resultType();
            property.setType(resultType);
            finishSafeNavigation(context, safeFlows);
            return resultType;
        }

        if ("length".equals(property.name.lexeme()) && baseType instanceof ByteArrayDescriptor) {
            final var operation = IntrinsicResolver.resolveIntrinsic(
                    context, IntrinsicId.BYTE_ARRAY_LENGTH, List.of(), List.of(memberReceiverType), property.name);
            property.setIntrinsicOperation(operation);
            final var resultType =
                    property.safeNavigation() ? operation.resultType().toNullable() : operation.resultType();
            property.setType(resultType);
            finishSafeNavigation(context, safeFlows);
            return resultType;
        }
        if (baseType instanceof TypeParameterDescriptor parameter) {
            final var properties = parameter.bounds().stream()
                    .map(ContractComposition::fromType)
                    .filter(Objects::nonNull)
                    .flatMap(use -> ContractComposition.closure(context, use).stream())
                    .flatMap(applied -> applied.declaration().properties().stream()
                            .filter(required -> required.name().lexeme().equals(property.name.lexeme()))
                            .map(required -> Map.entry(applied, required)))
                    .toList();
            if (!properties.isEmpty()) {
                final var selected = properties.getFirst();
                final var propertyType = TypeSubstitution.substitute(
                        selected.getValue().type(), selected.getKey().substitutions());
                if (properties.stream()
                        .skip(1)
                        .anyMatch(candidate -> !TypeClassEvidence.sameAppliedType(
                                propertyType,
                                TypeSubstitution.substitute(
                                        candidate.getValue().type(),
                                        candidate.getKey().substitutions())))) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                            property.name,
                            "Property is ambiguous across the type parameter's contract bounds."));
                }
                property.setResolvedOwnerName(
                        selected.getKey().declaration().name().lexeme());
                property.setResolvedAsProperty(true);
                property.setBorrowReceiverProperty(selected.getValue().borrowReceiver());
                context.recordReference(property.name, selected.getValue().name(), propertyType);
                final var resultType = property.safeNavigation() ? propertyType.toNullable() : propertyType;
                property.setType(resultType);
                finishSafeNavigation(context, safeFlows);
                return resultType;
            }
        }
        final var ownerName = className(context, baseType);
        final var owner = context.classes.get(ownerName);
        for (final var sum : context.sums.values()) {
            for (final var sumCase : sum.cases()) {
                if (!sum.generatedCaseName(sumCase).equals(ownerName)) continue;
                for (int index = 0; index < sumCase.payloads().size(); index++) {
                    final var payload = sumCase.payloads().get(index);
                    if (!payload.name().lexeme().equals(property.name.lexeme())) continue;
                    final var appliedSumType = baseType instanceof GenericDescriptor generic
                            ? TypeDescriptor.genericOf(
                                    TypeDescriptor.ofName(sum.name().lexeme()), generic.typeParameters())
                            : TypeDescriptor.ofName(sum.name().lexeme());
                    final var payloadType = TypeSubstitution.substitute(
                            payload.type(),
                            TypeResolver.substitutionsFor(context, sum.typeParameters(), appliedSumType));
                    property.setResolvedOwnerName(ownerName);
                    property.setSumPayloadIndex(index);
                    property.setStableMember(true);
                    final var resultType = property.safeNavigation() ? payloadType.toNullable() : payloadType;
                    property.setType(resultType);
                    finishSafeNavigation(context, safeFlows);
                    return resultType;
                }
            }
        }
        if (!allowMissing
                && context.newtypes.containsKey(ownerName)
                && property.name.lexeme().equals("value")) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_MEMBER_ACCESS,
                    property.name,
                    "A newtype has no 'value' member; its representation is the value itself."));
        }
        final var propertyDeclaration = findProperty(context, ownerName, property.name);
        if (propertyDeclaration != null) {
            if (!propertyDeclaration.isPublic() && !Objects.equals(context.frame.currentClassName, ownerName)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INACCESSIBLE_DECLARATION, property.name, "Property is private."));
            }
            final var propertyType = exposeProjectedResult(
                    context,
                    resolvedPropertyType(context, ownerName, propertyDeclaration, memberReceiverType),
                    property.name);
            property.setResolvedOwnerName(propertyDeclaration.ownerName());
            property.setResolvedAsProperty(true);
            property.setBorrowReceiverProperty(propertyDeclaration.borrowReceiver());
            property.setStableMember(isStableZeronProperty(context, propertyDeclaration));
            context.recordReference(property.name, propertyDeclaration.nameToken(), propertyType);
            final var resultType = property.safeNavigation() ? propertyType.toNullable() : propertyType;
            property.setType(resultType);
            finishSafeNavigation(context, safeFlows);
            return resultType;
        }
        if (owner == null) {
            final var javaClass =
                    context.contracts.containsKey(ownerName) ? null : context.javaClassPath.find(ownerName);
            final var javaField = javaClass == null
                    ? null
                    : javaClass.fields().stream()
                            .filter(candidate -> candidate.name().equals(property.name.lexeme()))
                            .findFirst()
                            .orElse(null);
            if (javaField != null) {
                if (context.externalClasses.containsKey(ownerName)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_MEMBER_ACCESS,
                            property.name,
                            "Java fields must be declared in the external-class facade."));
                }
                if (javaField.isStatic()) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_MEMBER_ACCESS,
                            property.name,
                            "Static Java fields must be accessed through their class."));
                }
                requireUnsafeHostAccess(context, property.name);
                final var resolvedFieldType =
                        javaFieldType(context, javaClass, javaField, memberReceiverType, property.name);
                if (resolvedFieldType == null) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.UNSUPPORTED_JAVA_INTEROP_FEATURE,
                            property.name,
                            "Java field descriptor is not supported."));
                }
                final var fieldType = exposeProjectedResult(context, resolvedFieldType, property.name);
                property.setJavaFieldTarget(new JavaFieldTarget(
                        ownerName,
                        javaField.name(),
                        javaField.descriptor().descriptorString(),
                        false,
                        javaField.isFinal()));
                property.setStableMember(javaField.isFinal());
                final var resultType = property.safeNavigation() ? fieldType.toNullable() : fieldType;
                property.setType(resultType);
                finishSafeNavigation(context, safeFlows);
                return resultType;
            }
        }
        if (owner != null) {
            final var field = owner.fields().stream()
                    .filter(candidate -> candidate.name().lexeme().equals(property.name.lexeme()))
                    .findFirst()
                    .orElse(null);
            if (field != null) {
                ensureFieldAccessible(context, property.name, ownerName);
                final var fieldType = TypeSubstitution.substitute(
                        field.type(),
                        TypeResolver.substitutionsFor(context, owner.typeParameters(), memberReceiverType));
                property.setStableMember(field.readOnly());
                context.recordReference(property.name, field.name(), fieldType);
                final var resultType = property.safeNavigation() ? fieldType.toNullable() : fieldType;
                property.setType(resultType);
                finishSafeNavigation(context, safeFlows);
                return resultType;
            }
        }
        final var extensionReceiverType = property.safeNavigation() ? memberReceiverType : receiverType;
        final var extensionCall = new Expr.MemberCall(
                property.receiver, property.name, property.name, List.of(), List.of(), TypeDescriptor.ofInfer());
        final var extensionResult = resolveImportedExtension(context, extensionCall, extensionReceiverType, true);
        if (extensionResult != null) {
            property.setExtensionCall(extensionCall);
            final var resultType = property.safeNavigation() ? extensionResult.toNullable() : extensionResult;
            property.setType(resultType);
            RaisedEffectFlow.add(
                    context,
                    new LinkedHashSet<>(extensionCall.resolvedDescriptor().raisedEffects()),
                    property.name);
            finishSafeNavigation(context, safeFlows);
            return resultType;
        }
        if (allowMissing) return null;
        if (owner == null)
            context.diagnostics.abort(
                    new ResolutionError(DiagnosticCatalog.INVALID_MEMBER_ACCESS, property.name, "Unknown property."));
        context.diagnostics.abort(
                new ResolutionError(DiagnosticCatalog.INVALID_MEMBER_ACCESS, property.name, "Unknown field."));
        throw new IllegalStateException("Unreachable");
    }

    static void ensureMutationThroughThisFieldAllowed(
            final ResolutionContext context, final Expr receiver, final Token name) {
        if (context.frame.currentMethodOwner == null || !isThisFieldPath(receiver)) return;
        final var thisName = new Token(TokenType.THIS, "this", null, name.span());
        if (!context.symbols.containsSymbol(thisName)
                || context.symbols.getSymbol(thisName).type() instanceof ReferenceDescriptor) {
            return;
        }
        context.diagnostics.abort(new ResolutionError(
                DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                name,
                "Calling a mutating method through a field of this requires a mutating caller."));
    }

    private static boolean isThisFieldPath(final Expr expression) {
        return switch (expression) {
            case Expr.Variable variable ->
                variable.implicitFieldReceiver() != null && rootedAtThis(variable.implicitFieldReceiver());
            case Expr.Grouping grouping -> isThisFieldPath(grouping.expression);
            case Expr.Property property -> !property.resolvedAsProperty() && rootedAtThis(property.receiver);
            case Expr.Index index -> rootedAtThis(index.array);
            default -> false;
        };
    }

    private static boolean rootedAtThis(final Expr expression) {
        return switch (expression) {
            case Expr.Variable variable -> variable.name.type() == TokenType.THIS;
            case Expr.Grouping grouping -> rootedAtThis(grouping.expression);
            case Expr.Property property -> !property.resolvedAsProperty() && rootedAtThis(property.receiver);
            case Expr.Index index -> rootedAtThis(index.array);
            default -> false;
        };
    }

    static TypeDescriptor resolveMemberCall(final ResolutionContext context, final Expr.MemberCall call) {
        final var result = withWitnessSelection(context, call, () -> resolveMemberCallInSelection(context, call, null));
        context.scopedFlow.checkMemberCall(call);
        context.affinityFlow.checkMemberCall(call);
        checkRefinedMemberCall(context, call);
        return result;
    }

    private static void checkRefinedMemberCall(final ResolutionContext context, final Expr.MemberCall call) {
        if (call.resolvedExtensionMethod() != null) {
            final var arguments = new ArrayList<Expr>();
            arguments.add(call.receiver);
            arguments.addAll(call.arguments);
            ParameterRefinementResolver.checkCall(context, call.resolvedExtensionMethod(), arguments, call.name, call);
            return;
        }
        if (call.resolvedSourceMethod() != null) {
            ParameterRefinementResolver.checkCall(
                    context, call.resolvedSourceMethod(), call.arguments, call.name, call);
        }
    }

    private static TypeDescriptor withWitnessSelection(
            final ResolutionContext context,
            final Expr.MemberCall call,
            final java.util.function.Supplier<TypeDescriptor> action) {
        final var selected = TypeClassEvidence.selectionNames(context, call.witnessSelection());
        if (selected.isEmpty()) return action.get();
        context.selectedWitnessBundles.push(selected);
        try {
            return action.get();
        } finally {
            context.selectedWitnessBundles.pop();
        }
    }

    static TypeDescriptor resolveOperatorContractCall(
            final ResolutionContext context,
            final Expr.MemberCall call,
            final TypeDescriptor receiverType,
            final TypeDescriptor requiredContractType) {
        if (receiverType instanceof TypeParameterDescriptor parameter) {
            if (!TypeClassEvidence.hasEvidence(context, requiredContractType, receiverType, call.name)) {
                return null;
            }
            return resolveBoundedMemberCall(context, call, parameter, requiredContractType);
        }
        if (context.typeCompatibility.isContractProjection(requiredContractType, receiverType)) {
            return resolveMemberCall(context, call, receiverType, null);
        }
        return resolveWitnessMethodCall(context, call, receiverType, requiredContractType);
    }

    static TypeDescriptor resolveWitnessMethodForContract(
            final ResolutionContext context,
            final Expr.MemberCall call,
            final TypeDescriptor receiverType,
            final TypeDescriptor contractType) {
        return resolveWitnessMethodCall(context, call, receiverType, contractType);
    }

    /// Resolves a call that must dispatch through a contract witness rather than through an
    /// instance method of the same name. `do` lowering marks its `map` and `flatMap` steps this
    /// way, because a class may declare an instance method whose signature differs from the
    /// witness operation (`Stream.flatMap` takes `(T) -> Iterable<R>`, while `Monad.flatMap` takes
    /// `(A) -> M<B>`).
    static TypeDescriptor resolveWitnessDispatchedCall(
            final ResolutionContext context, final Expr.MemberCall call, final TypeDescriptor receiverType) {
        final var base = receiverType instanceof ReferenceDescriptor reference ? reference.baseType() : receiverType;
        if (base instanceof TypeParameterDescriptor parameter) {
            return resolveBoundedMemberCall(context, call, parameter, null);
        }
        if (base instanceof AppliedConstructorDescriptor applied) {
            return resolveBoundedMemberCall(context, call, applied.constructor(), null);
        }
        final var resolved = resolveWitnessMethodCall(context, call, receiverType, null);
        if (resolved == null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                    call.name,
                    "No contract witness provides '" + call.name.lexeme() + "' for '"
                            + TypeFormatter.format(receiverType) + "'."));
        }
        return resolved;
    }

    static TypeDescriptor resolveMemberCall(
            final ResolutionContext context, final Expr.MemberCall call, final TypeDescriptor expectedType) {
        final var result =
                withWitnessSelection(context, call, () -> resolveMemberCallInSelection(context, call, expectedType));
        // Affinity and scoped views are checked here too because some expected-type paths enter
        // through this overload without passing the plain one.
        context.scopedFlow.checkMemberCall(call);
        context.affinityFlow.checkMemberCall(call);
        checkRefinedMemberCall(context, call);
        return result;
    }

    private static TypeDescriptor resolveMemberCallInSelection(
            final ResolutionContext context, final Expr.MemberCall call, final TypeDescriptor expectedType) {
        if (call.safeNavigation()) {
            final var receiverType = ExpressionFlowResolver.resolveExpression(context, call.receiver);
            final var safeFlows = beginSafeNavigation(context, call.receiver, call.name, receiverType);
            final var memberReceiverType =
                    receiverType instanceof NullableDescriptor nullable ? nullable.baseType() : receiverType;
            context.frame.flowState = safeFlows.nonNull().copy();
            final var resultType = resolveMemberCall(context, call, memberReceiverType, expectedType);
            finishSafeNavigation(context, safeFlows);
            final var nullableResult = resultType.toNullable();
            call.setType(nullableResult);
            return nullableResult;
        }
        return resolveMemberCall(context, call, null, expectedType);
    }

    /// ZEP-0224: the expected result type selects between two same-named transformation overloads
    /// whose only meaningful difference is the container qualifier. `canAssign` deliberately ignores
    /// the qualifier, so this is a separate tie-break: when the expected type is a qualified container
    /// and exactly one candidate returns a container with the same base and matching qualifiers, that
    /// candidate is chosen. Otherwise the caller falls back to the existing first-match behavior.
    static Stmt.Method selectByExpectedQualifier(final List<Stmt.Method> methods, final TypeDescriptor expectedType) {
        if (expectedType == null) return null;
        final var expected = TypeDescriptor.qualifiedContainer(expectedType);
        if (expected == null) return null;
        final var base = expected.baseType().name();
        Stmt.Method match = null;
        for (final var method : methods) {
            final var result =
                    TypeDescriptor.qualifiedContainer(method.typeDescriptor().returnType());
            if (result == null || !result.baseType().name().equals(base)) continue;
            // ZEP-0237: a multi-parameter result keeps one qualifier per position, so the tie-break
            // compares every position rather than the outer flags alone.
            if (!ContainerQualifiers.qualifiersMatch(result, expected)) continue;
            if (match != null) return null;
            match = method;
        }
        return match;
    }

    private static TypeDescriptor resolveHigherKindedCall(
            final ResolutionContext context, final Expr.MemberCall call, final TypeParameterDescriptor parameter) {
        final var matches = new LinkedHashMap<String, Map.Entry<Integer, ContractComposition.MethodSlot>>();
        for (int boundIndex = 0; boundIndex < parameter.bounds().size(); boundIndex++) {
            final var use = ContractComposition.fromType(parameter.bounds().get(boundIndex));
            if (use == null) continue;
            for (final var slot : ContractComposition.methods(context, use)) {
                if (slot.applied().declaration().higherKinded()
                        && slot.method().name().lexeme().equals(call.name.lexeme())) {
                    matches.putIfAbsent(methodProviderKey(slot), Map.entry(boundIndex, slot));
                }
            }
        }
        if (matches.isEmpty()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                    call.name,
                    "The higher-kinded parameter has no bound providing this operation."));
        }
        if (matches.size() > 1) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                    call.name,
                    "HKT operation is ambiguous across the constructor parameter's bounds."));
        }
        final var selected = matches.values().iterator().next();
        final var selectedSignature = (FunctionDescriptor) TypeSubstitution.substitute(
                selected.getValue().method().typeDescriptor(),
                selected.getValue().applied().substitutions());
        final var method = selected.getValue().method();
        if (method.isMutating() && !Stmt.hasReceiverParameter(method.parameters())) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_MEMBER_ACCESS,
                    call.name,
                    "A mutating HKT operation must declare an explicit receiver parameter."));
        }
        if (method.isMutating()) ensureMutationThroughThisFieldAllowed(context, call.receiver, call.name);
        final var callableSignature =
                method.isMutating() ? withReferenceReceiver(selectedSignature) : selectedSignature;
        final var methodIndex = selected.getValue().index();
        call.setWitnessEvidence(Expr.methodEvidenceToken(parameter, selected.getKey(), methodIndex), callableSignature);
        call.setResolvedOwnerName(
                selected.getValue().applied().declaration().name().lexeme());
        final var fixedArity = Stmt.fixedArity(method.parameters(), method.variadic());
        if (callableSignature.isGeneric()) {
            return resolveGenericMemberCall(
                    context, call, callableSignature, method.minimumArity(), method.variadic(), fixedArity);
        }
        ensureMemberCallArity(context, call, callableSignature, method.minimumArity(), method.variadic());
        if (method.variadic()) {
            call.setVariadic(((ArrayDescriptor) callableSignature.parameters().getLast()).elementType(), fixedArity);
        }
        for (int index = 0; index < call.arguments.size(); index++) {
            final var expected =
                    memberParameterType(callableSignature.parameters(), index, fixedArity, method.variadic());
            ensureAssignable(
                    context, expected, resolveArgument(context, call.arguments.get(index), expected), call.name);
        }
        call.setResolvedDescriptor(callableSignature);
        call.setType(callableSignature.returnType());
        return callableSignature.returnType();
    }

    private static TypeDescriptor resolveHigherKindedReceiverCall(
            final ResolutionContext context,
            final Expr.MemberCall call,
            final AppliedConstructorDescriptor receiverType,
            final boolean mutableReceiver) {
        final var constructor = receiverType.constructor();
        final var hasBehavioralProvider = constructor.bounds().stream()
                .map(ContractComposition::fromType)
                .filter(Objects::nonNull)
                .filter(use -> {
                    final var declaration = context.contracts.get(use.name().lexeme());
                    return declaration != null && !declaration.higherKinded();
                })
                .flatMap(use -> ContractComposition.methods(context, use).stream())
                .anyMatch(slot -> slot.method().name().lexeme().equals(call.name.lexeme()));
        if (hasBehavioralProvider) {
            return resolveBoundedMemberCall(context, call, constructor, null, true);
        }
        final var matches = new LinkedHashMap<String, Map.Entry<Integer, ContractComposition.MethodSlot>>();
        final var receiverContext = ReceiverVariants.receiverContext(context, call.receiver, call.receiver.getType());
        for (int boundIndex = 0; boundIndex < constructor.bounds().size(); boundIndex++) {
            final var use = ContractComposition.fromType(constructor.bounds().get(boundIndex));
            if (use == null) continue;
            final var slots = ContractComposition.methods(context, use).stream()
                    .filter(slot -> slot.applied().declaration().higherKinded()
                            && Stmt.hasReceiverParameter(slot.method().parameters())
                            && slot.method().name().lexeme().equals(call.name.lexeme()))
                    .toList();
            if (slots.isEmpty()) continue;
            final var selection = ReceiverVariants.select(
                    slots,
                    receiverContext,
                    slot -> slot.method().typeDescriptor(),
                    slot -> slot.method().name().lexeme());
            if (selection.ambiguous()) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                        call.name,
                        ReceiverVariants.ambiguousMessage(call.name.lexeme(), receiverContext)));
            }
            if (selection.found()) {
                matches.putIfAbsent(
                        methodProviderKey(selection.selected()), Map.entry(boundIndex, selection.selected()));
            } else if (slots.size() > 1) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                        call.name,
                        ReceiverVariants.noVariantMessage(call.name.lexeme(), receiverContext, selection.available())));
            }
        }
        if (matches.isEmpty()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                    call.name,
                    "The higher-kinded parameter has no receiver operation with this name."));
        }
        if (matches.size() > 1) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                    call.name,
                    "HKT receiver operation is ambiguous across the constructor parameter's bounds."));
        }
        final var selected = matches.values().iterator().next();
        final var signature = (FunctionDescriptor) TypeSubstitution.substitute(
                selected.getValue().method().typeDescriptor(),
                selected.getValue().applied().substitutions());

        final var method = selected.getValue().method();
        if (method.isMutating() && !mutableReceiver) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                    call.name,
                    "Mutating HKT operations require a mutable reference receiver."));
        }
        if (method.isMutating()) ensureMutationThroughThisFieldAllowed(context, call.receiver, call.name);
        final var receiverParameter = signature.parameters().getFirst();
        final var explicitParameters = signature.parameters().subList(1, signature.arity());
        final var explicitSignature = TypeDescriptor.functionWithEffectsOf(
                signature.name(),
                signature.returnType(),
                explicitParameters,
                signature.typeParameters(),
                signature.raisedEffects());
        final var fixedArity = Stmt.fixedArity(method.parameters(), method.variadic()) - 1;
        final var minimumArity = method.minimumArity() - 1;
        final var evidenceToken = Expr.methodEvidenceToken(
                constructor, selected.getKey(), selected.getValue().index());
        context.requiredContractMethodSlots
                .computeIfAbsent(constructor, _ -> new java.util.LinkedHashSet<>())
                .add(ReceiverVariants.evidenceSlotKey(
                        selected.getKey(), selected.getValue().index()));
        call.setResolvedOwnerName(
                selected.getValue().applied().declaration().name().lexeme());
        if (explicitSignature.isGeneric()) {
            final var result = resolveGenericMemberCall(
                    context,
                    call,
                    explicitSignature,
                    minimumArity,
                    method.variadic(),
                    fixedArity,
                    receiverParameter,
                    receiverType);
            call.setWitnessMethodEvidence(evidenceToken, signature);
            final var resolvedDescriptor = (FunctionDescriptor) call.resolvedDescriptor();
            context.recordReference(call.name, method.name(), resolvedDescriptor);
            context.recordCallSiteFunctionType(call.name, resolvedDescriptor);
            return result;
        }
        if (!call.explicitTypeArguments.isEmpty()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                    call.name,
                    "This operation does not declare type parameters."));
        }
        ensureAssignable(context, receiverParameter, receiverType, call.name);
        ensureMemberCallArity(context, call, explicitSignature, minimumArity, method.variadic());
        if (method.variadic()) {
            call.setVariadic(((ArrayDescriptor) explicitSignature.parameters().getLast()).elementType(), fixedArity);
        }
        for (int index = 0; index < call.arguments.size(); index++) {
            final var expected =
                    memberParameterType(explicitSignature.parameters(), index, fixedArity, method.variadic());
            ensureAssignable(
                    context, expected, resolveArgument(context, call.arguments.get(index), expected), call.name);
        }
        call.setWitnessMethodEvidence(evidenceToken, signature);
        call.setResolvedDescriptor(explicitSignature);
        call.setType(signature.returnType());
        context.recordReference(call.name, method.name(), explicitSignature);
        context.recordCallSiteFunctionType(call.name, explicitSignature);
        return signature.returnType();
    }

    private static String methodProviderKey(final ContractComposition.MethodSlot slot) {
        return slot.applied().declaration().name().lexeme()
                + slot.applied().use().typeArguments() + "#"
                + slot.method().name().lexeme();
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

    private static TypeDescriptor resolveMemberCall(
            final ResolutionContext context,
            final Expr.MemberCall call,
            final TypeDescriptor alreadyResolvedReceiverType,
            final TypeDescriptor expectedType) {
        final var spread = SpreadSupport.unwrap(context, call.arguments, call.name);
        if (spread.present()) call.setSpreadArgument(spread.index(), spread.token());
        // Any method call may require mutable access to its receiver. Treat it conservatively so the
        // unnecessary-projection warning never fires on a receiver that a mutating method could use.
        MutationTracking.markRoot(context, call.receiver);
        context.diagnostics.debug(() -> "resolving member call       " + call.name.lexeme() + " for " + call.receiver);
        final var receiverDescriptor = call.receiver.getType() instanceof TypeParameterDescriptor parameter
                ? context.activeTypeSubstitutions.getOrDefault(parameter, parameter)
                : call.receiver.getType();
        if (receiverDescriptor instanceof TypeParameterDescriptor parameter && parameter.isHigherKinded()) {
            return resolveHigherKindedCall(context, call, parameter);
        }
        if (receiverDescriptor instanceof AppliedConstructorDescriptor applied
                && applied.constructor().isHigherKinded()) {
            return resolveHigherKindedReceiverCall(context, call, applied, false);
        }
        final var receiverPath = expressionPath(call.receiver);
        final var classOwnerName = receiverPath == null
                ? null
                : resolveClassName(
                        context,
                        receiverPath,
                        call.receiver instanceof Expr.Variable typeName ? typeName.name : call.name);
        final var classDeclaration = classOwnerName == null ? null : context.classes.get(classOwnerName);
        final var sumDeclaration = classOwnerName == null ? null : context.sums.get(classOwnerName);
        final var namespaceFunctionName =
                !call.safeNavigation() ? namespaceMemberName(context, call.receiver, call.name.lexeme()) : null;
        final var namespaceFunction =
                namespaceFunctionName == null ? null : context.functions.get(namespaceFunctionName);
        if (sumDeclaration != null) {
            final var sumCase = sumDeclaration.cases().stream()
                    .filter(candidate -> candidate.name().lexeme().equals(call.name.lexeme()))
                    .findFirst()
                    .orElse(null);
            final var namespaceCall = namespaceFunction != null && !(namespaceFunction instanceof Stmt.ExtensionMethod);
            if (sumCase != null && namespaceCall) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_MEMBER_ACCESS,
                        call.name,
                        "Ambiguous name: both a sum case constructor and namespace function are declared."));
            }
            if (sumCase == null && namespaceCall) {
                if (!isNamespaceMemberAccessible(context, namespaceFunctionName, namespaceFunction.isPublic())) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INACCESSIBLE_DECLARATION,
                            call.name,
                            "Namespace function '" + namespaceFunctionName + "' is private."));
                }
                return context.callResolver.resolveNamespaceCall(call, namespaceFunctionName);
            }
            if (sumCase == null) {
                var constructorPattern = call.typeLevelConstructor();
                if (constructorPattern == null
                        && !call.explicitOwnerTypeArguments().isEmpty()) {
                    constructorPattern = TypeDescriptor.genericOf(
                            TypeDescriptor.ofName(sumDeclaration.name().lexeme()), call.explicitOwnerTypeArguments());
                }
                final var staticSelection = TypeClassEvidence.selectStaticConstructorMethod(
                        context, sumDeclaration.name().lexeme(), call.name.lexeme(), constructorPattern, call.name);
                if (staticSelection != null) {
                    return resolveStaticWitnessCall(context, call, staticSelection);
                }
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_MEMBER_ACCESS,
                        call.name,
                        "Unknown case '" + call.name.lexeme() + "' for sum '"
                                + sumDeclaration.name().lexeme() + "'."));
            }
            final var caseName = sumDeclaration.generatedCaseName(sumCase);
            final var caseClass = context.classes.get(caseName);
            final var caseExpectedType = expectedCaseType(
                    sumDeclaration,
                    expectedType,
                    caseName,
                    sumCase.typeParameters().size());
            final var explicitCaseOnlyArguments =
                    call.explicitOwnerTypeArguments().isEmpty() && !call.explicitTypeArguments.isEmpty();
            final var explicitArgumentOffset =
                    explicitCaseOnlyArguments && !sumCase.typeParameters().isEmpty()
                            ? sumDeclaration.typeParameters().size()
                            : 0;
            final var result = resolveClassFactoryCall(
                    context,
                    call,
                    caseClass,
                    caseName,
                    new ClassFactory(null, true),
                    caseExpectedType,
                    null,
                    explicitArgumentOffset);
            call.setSumCaseFactory(true);
            final var caseType = result instanceof ReferenceDescriptor reference ? reference.baseType() : result;
            final var caseArguments = caseType instanceof GenericDescriptor generic
                    ? generic.typeParameters()
                    : List.<TypeDescriptor>of();
            final var sumArity = sumDeclaration.typeParameters().size();
            final var arguments = caseArguments.size() >= sumArity ? caseArguments.subList(0, sumArity) : caseArguments;
            final var caseApplied = caseType instanceof GenericDescriptor generic ? generic : null;
            final var emptyCase = sumCase.payloads().isEmpty()
                    || call.arguments.isEmpty() && sumCase.payloads().isEmpty();
            final var expectedApplied = expectedType instanceof ReferenceDescriptor reference
                    ? reference.baseType() instanceof GenericDescriptor generic ? generic : null
                    : expectedType instanceof GenericDescriptor generic ? generic : null;
            final var expectedCarrier = expectedApplied != null
                            && expectedApplied
                                    .baseType()
                                    .name()
                                    .equals(sumDeclaration.name().lexeme())
                            && expectedApplied.typeParameters().size() == arguments.size()
                    ? expectedApplied
                    : null;
            final TypeDescriptor sumType;
            if (arguments.isEmpty()) {
                sumType = TypeDescriptor.ofName(sumDeclaration.name().lexeme());
            } else if (expectedCarrier != null && expectedCarrier.isQualified()) {
                sumType = TypeDescriptor.qualifiedGenericOf(
                        TypeDescriptor.ofName(sumDeclaration.name().lexeme()),
                        arguments,
                        expectedCarrier.isScoped(),
                        expectedCarrier.isOnce(),
                        expectedCarrier.scopedPositions(),
                        expectedCarrier.oncePositions());
            } else if (caseApplied != null && caseApplied.isQualified()) {
                sumType = TypeDescriptor.qualifiedGenericOf(
                        TypeDescriptor.ofName(sumDeclaration.name().lexeme()),
                        arguments,
                        caseApplied.isScoped(),
                        caseApplied.isOnce(),
                        caseApplied.scopedPositions(),
                        caseApplied.oncePositions());
            } else {
                sumType = TypeDescriptor.genericOf(
                        TypeDescriptor.ofName(sumDeclaration.name().lexeme()), arguments);
            }
            final var sumResult = new ReferenceDescriptor(sumType);
            final var constructorType = context.callSiteFunctionTypes.get(call.name);
            if (constructorType != null) {
                context.recordCallSiteFunctionType(
                        call.name,
                        TypeDescriptor.functionWithEffectsOf(
                                call.name.lexeme(),
                                sumResult,
                                constructorType.parameters(),
                                constructorType.typeParameters(),
                                constructorType.raisedEffects()));
            }
            call.setType(sumResult);
            return sumResult;
        }
        final var classFactory =
                classDeclaration == null ? null : findClassFactory(classDeclaration, call.name.lexeme());
        if (classFactory != null) {
            if (namespaceFunction != null && !(namespaceFunction instanceof Stmt.ExtensionMethod)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_MEMBER_ACCESS,
                        call.name,
                        "Ambiguous name: both a class constructor and namespace function are declared."));
            }
            return resolveClassFactoryCall(
                    context, call, classDeclaration, classOwnerName, classFactory, expectedType, null, 0);
        }
        if (!call.safeNavigation()) {
            if (namespaceFunction != null && !(namespaceFunction instanceof Stmt.ExtensionMethod)) {
                if (!isNamespaceMemberAccessible(context, namespaceFunctionName, namespaceFunction.isPublic())) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INACCESSIBLE_DECLARATION,
                            call.name,
                            "Namespace function '" + namespaceFunctionName + "' is private."));
                }
                return context.callResolver.resolveNamespaceCall(call, namespaceFunctionName);
            }
        }
        if (call.safeNavigation() && classOwnerName != null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_MEMBER_ACCESS,
                    call.name,
                    "Safe navigation cannot be used for constructors or static calls."));
        }
        if (classOwnerName != null) {
            final var declaration = context.classes.get(classOwnerName);
            if (declaration == null) {
                final var javaClass = context.javaClassPath.find(classOwnerName);
                if (javaClass != null) return resolveJavaTypeCall(context, call, javaClass, expectedType);
            }
            if (declaration != null) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_MEMBER_ACCESS, call.name, "Unknown named constructor."));
            }
        }

        final var receiverType = alreadyResolvedReceiverType == null
                ? ExpressionFlowResolver.resolveExpression(context, call.receiver)
                : alreadyResolvedReceiverType;
        final var receiverBaseType =
                receiverType instanceof ReferenceDescriptor reference ? reference.baseType() : receiverType;
        final var receiverFunctionResult = resolveReceiverFunctionPropertyCall(context, call, receiverType);
        if (receiverFunctionResult != null) return receiverFunctionResult;
        if (!call.safeNavigation() && !isTypeParameterTypePath(call.receiver, receiverBaseType)) {
            ExpressionFlowResolver.requireNullCheckForTypeParameter(
                    context, call.receiver, receiverBaseType, call.name);
        }
        if (receiverBaseType.isNullable() || receiverBaseType instanceof NullDescriptor) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.NULLABLE_VALUE_REQUIRES_HANDLING,
                    call.name,
                    "Cannot call method '" + call.name.lexeme()
                            + "' on a nullable receiver. Check it for null or use safe navigation ('?.')."));
        }
        if (receiverBaseType instanceof AppliedConstructorDescriptor applied
                && applied.constructor().isHigherKinded()) {
            return resolveHigherKindedReceiverCall(context, call, applied, receiverType instanceof ReferenceDescriptor);
        }
        if (receiverType instanceof TypeParameterDescriptor parameter) {
            return resolveBoundedMemberCall(context, call, parameter);
        }
        final var ownerName = className(context, receiverType);
        final var owner = context.classes.get(ownerName);
        final var classMethods = owner == null
                ? List.<Stmt.Method>of()
                : owner.methods().stream()
                        .filter(method -> method.name().lexeme().equals(call.name.lexeme()))
                        .filter(method ->
                                method.isPublic() || Objects.equals(context.frame.currentClassName, ownerName))
                        .toList();
        final var contract = context.contracts.get(ownerName);
        final var appliedContract = contract == null
                ? null
                : contractCompositionForType(context, ownerName, receiverType).stream()
                        .filter(applied -> applied.declaration().methods().stream()
                                .anyMatch(method -> method.name().lexeme().equals(call.name.lexeme())))
                        .findFirst()
                        .orElse(null);
        final var contractMethods = appliedContract == null
                ? List.<Stmt.ContractMethod>of()
                : appliedContract.declaration().methods().stream()
                        .filter(method -> method.name().lexeme().equals(call.name.lexeme()))
                        .toList();
        final var receiverContext = ReceiverVariants.receiverContext(context, call.receiver, receiverType);
        final var preferredClassMethod =
                classMethods.size() > 1 ? selectByExpectedQualifier(classMethods, expectedType) : null;
        Stmt.Method selectedClassMethod = preferredClassMethod;
        if (selectedClassMethod == null && !classMethods.isEmpty()) {
            if (classMethods.size() == 1) {
                selectedClassMethod = classMethods.getFirst();
            } else {
                final var selection = ReceiverVariants.select(
                        classMethods,
                        receiverContext,
                        Stmt.Method::typeDescriptor,
                        method -> method.name().lexeme());
                if (selection.ambiguous()) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_MEMBER_ACCESS,
                            call.name,
                            ReceiverVariants.ambiguousMessage(call.name.lexeme(), receiverContext)));
                } else if (!selection.found()) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_MEMBER_ACCESS,
                            call.name,
                            ReceiverVariants.noVariantMessage(
                                    call.name.lexeme(), receiverContext, selection.available())));
                } else {
                    selectedClassMethod = selection.selected();
                }
            }
        }
        final var classMethod = selectedClassMethod;
        Stmt.ContractMethod selectedContractMethod = null;
        if (classMethod == null && !contractMethods.isEmpty()) {
            if (contractMethods.size() == 1) {
                selectedContractMethod = contractMethods.getFirst();
            } else {
                final var selection = ReceiverVariants.select(
                        contractMethods,
                        receiverContext,
                        Stmt.ContractMethod::typeDescriptor,
                        method -> method.name().lexeme());
                if (selection.ambiguous()) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_MEMBER_ACCESS,
                            call.name,
                            ReceiverVariants.ambiguousMessage(call.name.lexeme(), receiverContext)));
                } else if (!selection.found()) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_MEMBER_ACCESS,
                            call.name,
                            ReceiverVariants.noVariantMessage(
                                    call.name.lexeme(), receiverContext, selection.available())));
                } else {
                    selectedContractMethod = selection.selected();
                }
            }
        }
        final var contractMethod = selectedContractMethod;
        final var contractMethodOwner = appliedContract == null ? null : appliedContract.declaration();
        call.setResolvedSourceMethod(classMethod);
        call.setResolvedContractMethod(contractMethod);
        if (classMethod != null && ownerName.equals("zeron.runtime.Cont")) {
            markRuntimeContMethodCall(call, classMethod.name().lexeme());
        }
        if (classMethod != null) {
            call.setResolvedJvmMethodName(receiverJvmName(
                    context,
                    owner,
                    classMethod.name().lexeme(),
                    classMethod.typeDescriptor().receiverContext()));
        } else if (contractMethod != null && contractMethodOwner != null) {
            call.setResolvedJvmMethodName(receiverJvmName(
                    context,
                    contractMethodOwner,
                    contractMethod.name().lexeme(),
                    contractMethod.typeDescriptor().receiverContext()));
        }
        if (contractMethod != null
                && context.frame.resolvingContractDefault != null
                && context.frame.resolvingContractDefaultOwner == contractMethodOwner) {
            context.contractDefaultDependencies
                    .computeIfAbsent(context.frame.resolvingContractDefault, _ -> new LinkedHashSet<>())
                    .add(contractMethod);
        }
        if (classMethod != null) {
            context.recordReference(call.name, classMethod.name(), classMethod.typeDescriptor());
        } else if (contractMethod != null) {
            context.recordReference(call.name, contractMethod.name(), contractMethod.typeDescriptor());
        }
        if (owner != null && classMethod != null && call.arguments.size() < classMethod.minimumArity()) {
            final var defaults = DeclarationResolver.defaultMethodsOnClass(context, owner, call.name.lexeme());
            final var defaultMethod = selectDefaultMethod(context, call, defaults, receiverContext);

            if (defaultMethod != null) {
                final var descriptor = instantiateDefaultMethodType(context, owner, receiverType, defaultMethod);
                if (defaultMethod.method().isMutating()) {
                    ensureMutationThroughThisFieldAllowed(context, call.receiver, call.name);
                }
                if (defaultMethod.method().isMutating() && !(receiverType instanceof ReferenceDescriptor)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                            call.name,
                            "Mutating method requires a mutable reference."));
                }
                call.setResolvedOwnerName(defaultMethod.ownerName());
                call.setResolvedContractMethod(defaultMethod.method());
                call.setResolvedJvmMethodName(receiverJvmName(
                        context,
                        defaultMethod.ownerName(),
                        defaultMethod.method().name().lexeme(),
                        defaultMethod.method().typeDescriptor().receiverContext()));
                context.recordReference(
                        call.name,
                        defaultMethod.method().name(),
                        defaultMethod.method().typeDescriptor());
                call.setReceiverRequiresCast(true);
                final var variadic = defaultMethod.method().variadic();
                final var fixedArity = Stmt.fixedArity(defaultMethod.method().parameters(), variadic);
                if (descriptor.isGeneric()) {
                    final var receiverPattern =
                            instantiateDefaultReceiverPattern(context, owner, receiverType, defaultMethod);
                    return resolveGenericMemberCall(
                            context,
                            call,
                            descriptor,
                            defaultMethod.method().minimumArity(),
                            variadic,
                            fixedArity,
                            receiverPattern,
                            receiverPattern == null ? null : receiverWithoutOuterReference(receiverType));
                }
                if (!call.explicitTypeArguments.isEmpty()) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                            call.name,
                            "This method does not declare type parameters."));
                }
                call.setResolvedDescriptor(descriptor);
                ensureMemberCallArity(
                        context, call, descriptor, defaultMethod.method().minimumArity(), variadic);
                if (variadic) {
                    call.setVariadic(((ArrayDescriptor) descriptor.parameters().getLast()).elementType(), fixedArity);
                }
                resolveMemberArguments(context, call, descriptor, fixedArity, variadic);
                final var returnType = exposeProjectedResult(context, descriptor.returnType(), call.name, true);
                call.setType(returnType);
                return returnType;
            }
        }
        if (classMethod == null && contractMethod == null) {
            if (owner != null) {
                final var defaults = DeclarationResolver.defaultMethodsOnClass(context, owner, call.name.lexeme());
                final var defaultMethod = selectDefaultMethod(context, call, defaults, receiverContext);
                if (defaultMethod != null) {
                    final var descriptor = instantiateDefaultMethodType(context, owner, receiverType, defaultMethod);
                    if (defaultMethod.method().isMutating()) {
                        ensureMutationThroughThisFieldAllowed(context, call.receiver, call.name);
                    }
                    if (defaultMethod.method().isMutating() && !(receiverType instanceof ReferenceDescriptor)) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                                call.name,
                                "Mutating method requires a mutable reference."));
                    }
                    call.setResolvedOwnerName(defaultMethod.ownerName());
                    call.setResolvedContractMethod(defaultMethod.method());
                    call.setResolvedJvmMethodName(receiverJvmName(
                            context,
                            defaultMethod.ownerName(),
                            defaultMethod.method().name().lexeme(),
                            defaultMethod.method().typeDescriptor().receiverContext()));
                    context.recordReference(
                            call.name,
                            defaultMethod.method().name(),
                            defaultMethod.method().typeDescriptor());
                    call.setReceiverRequiresCast(true);
                    final var variadic = defaultMethod.method().variadic();
                    final var fixedArity =
                            Stmt.fixedArity(defaultMethod.method().parameters(), variadic);
                    if (descriptor.isGeneric()) {
                        final var receiverPattern =
                                instantiateDefaultReceiverPattern(context, owner, receiverType, defaultMethod);
                        return resolveGenericMemberCall(
                                context,
                                call,
                                descriptor,
                                defaultMethod.method().minimumArity(),
                                variadic,
                                fixedArity,
                                receiverPattern,
                                receiverPattern == null ? null : receiverWithoutOuterReference(receiverType));
                    }
                    if (!call.explicitTypeArguments.isEmpty()) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                                call.name,
                                "This method does not declare type parameters."));
                    }
                    call.setResolvedDescriptor(descriptor);
                    ensureMemberCallArity(
                            context, call, descriptor, defaultMethod.method().minimumArity(), variadic);
                    if (variadic) {
                        call.setVariadic(
                                ((ArrayDescriptor) descriptor.parameters().getLast()).elementType(), fixedArity);
                    }
                    resolveMemberArguments(context, call, descriptor, fixedArity, variadic);
                    final var returnType = exposeProjectedResult(context, descriptor.returnType(), call.name, true);
                    call.setType(returnType);
                    return returnType;
                }
            }
            final var extensionResult = resolveImportedExtension(context, call, receiverType, false);
            if (extensionResult != null) return extensionResult;
            final var witnessResult = resolveWitnessMethodCall(context, call, receiverType);
            if (witnessResult != null) return witnessResult;
            final var javaClass = context.javaClassPath.find(ownerName);
            if (javaClass != null) return resolveJavaInstanceCall(context, call, receiverType, javaClass);
            final var functionPropertyResult = resolveFunctionPropertyCall(context, call, receiverType);
            if (functionPropertyResult != null) return functionPropertyResult;
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_MEMBER_ACCESS,
                    call.name,
                    "Unknown method: '" + call.name.lexeme() + "'"));
        }

        if (classMethod == null && contractMethod == null) {
            final var extensionResult = resolveImportedExtension(context, call, receiverType, false);
            if (extensionResult != null) return extensionResult;
            final var witnessResult = resolveWitnessMethodCall(context, call, receiverType);
            if (witnessResult != null) return witnessResult;
            final var javaClass = context.javaClassPath.find(ownerName);
            if (javaClass != null) return resolveJavaInstanceCall(context, call, receiverType, javaClass);
            final var functionPropertyResult = resolveFunctionPropertyCall(context, call, receiverType);
            if (functionPropertyResult != null) return functionPropertyResult;
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_MEMBER_ACCESS,
                    call.name,
                    "Unknown method: '" + call.name.lexeme() + "'"));
        }

        final var descriptor = classMethod != null ? classMethod.typeDescriptor() : contractMethod.typeDescriptor();
        final var typeParameters = classMethod != null ? owner.typeParameters() : contractMethodOwner.typeParameters();
        final var instantiatedDescriptor = (FunctionDescriptor) TypeSubstitution.substitute(
                descriptor,
                classMethod != null
                        ? TypeResolver.substitutionsFor(context, typeParameters, receiverType)
                        : appliedContract.substitutions(),
                classMethod != null ? receiverWitnessIndexes(typeParameters, receiverType) : Map.of());
        final var exposedReturn = exposeProjectedResult(context, instantiatedDescriptor.returnType(), call.name, true);
        final var isMutating = classMethod != null ? classMethod.isMutating() : contractMethod.isMutating();
        final var minimumArity = classMethod != null ? classMethod.minimumArity() : contractMethod.minimumArity();
        final var variadic = classMethod != null ? classMethod.variadic() : contractMethod.variadic();
        if (context.frame.resolvingPattern && isMutating) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                    call.name,
                    "Pattern bodies cannot call mutating methods."));
        }
        final var fixedArity = classMethod != null
                ? Stmt.fixedArity(classMethod.parameters(), variadic)
                : Stmt.fixedArity(contractMethod.parameters(), variadic);
        if (classMethod != null
                && !classMethod.isPublic()
                && !Objects.equals(context.frame.currentClassName, ownerName)) {
            context.diagnostics.abort(
                    new ResolutionError(DiagnosticCatalog.INACCESSIBLE_DECLARATION, call.name, "Method is private."));
        }
        if (isMutating && !(receiverType instanceof ReferenceDescriptor)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                    call.name,
                    "Mutating method requires a mutable reference."));
        }
        if (isMutating) ensureMutationThroughThisFieldAllowed(context, call.receiver, call.name);
        if (instantiatedDescriptor.isGeneric()) {
            return resolveGenericMemberCall(context, call, instantiatedDescriptor, minimumArity, variadic, fixedArity);
        }
        if (!call.explicitTypeArguments.isEmpty()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                    call.name,
                    "This method does not declare type parameters."));
        }
        call.setResolvedDescriptor(instantiatedDescriptor);
        ensureMemberCallArity(context, call, instantiatedDescriptor, minimumArity, variadic);
        if (variadic) {
            call.setVariadic(
                    ((ArrayDescriptor) instantiatedDescriptor.parameters().getLast()).elementType(), fixedArity);
        }
        resolveMemberArguments(context, call, instantiatedDescriptor, fixedArity, variadic);
        call.setType(exposedReturn);
        return exposedReturn;
    }

    private static void markRuntimeContMethodCall(final Expr.MemberCall call, final String method) {
        if (method.equals("resume")) {
            call.setResumeCall(true);
            call.setContinuationResume(true);
        } else if (method.equals("cancel")) {
            call.setContinuationCancel(true);
        } else if (method.equals("isDone")) {
            call.setContinuationIsDone(true);
        }
    }

    private static TypeDescriptor resolveFunctionPropertyCall(
            final ResolutionContext context, final Expr.MemberCall call, final TypeDescriptor receiverType) {
        final var property = new Expr.Property(call.receiver, call.name, TypeDescriptor.ofInfer());
        final var propertyType = resolveProperty(context, property, receiverType, true);
        if (propertyType == null) return null;
        // A function-shaped newtype is invoked through its carrier.
        final var carrierType = NewtypeRepresentations.resolve(propertyType);
        final var callableType =
                carrierType instanceof ReferenceDescriptor reference ? reference.baseType() : carrierType;
        if (!(callableType instanceof FunctionDescriptor functionType)) return null;
        if (functionType.isReceiverFunction()) return null;
        if (!call.explicitTypeArguments.isEmpty()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                    call.name,
                    "A function-valued property does not declare type parameters."));
        }
        if (call.arguments.size() != functionType.arity()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                    call.name,
                    "Expected " + functionType.arity() + " arguments, found " + call.arguments.size() + "."));
        }
        for (int index = 0; index < call.arguments.size(); index++) {
            final var expected = functionType.parameters().get(index);
            ensureAssignable(
                    context, expected, resolveArgument(context, call.arguments.get(index), expected), call.name);
        }
        call.setFunctionProperty(property);
        call.setResolvedDescriptor(functionType);
        call.setType(functionType.returnType());
        return functionType.returnType();
    }

    private static TypeDescriptor resolveReceiverFunctionPropertyCall(
            final ResolutionContext context, final Expr.MemberCall call, final TypeDescriptor receiverType) {
        if (context.symbols.containsSymbol(call.name)) {
            final var binding = context.symbols.getSymbol(call.name);
            final var bindingType =
                    binding.type() instanceof ReferenceDescriptor reference ? reference.baseType() : binding.type();
            if (bindingType instanceof FunctionDescriptor functionType
                    && functionType.isReceiverFunction()
                    && context.typeCompatibility.canAssign(functionType.receiverType(), receiverType)) {
                if (!binding.isInit() && binding.lvt() != SymbolTable.GLOBAL) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_INITIALIZER,
                            call.name,
                            "Can't read local variable in its own initializer."));
                }
                if (!call.explicitTypeArguments.isEmpty()) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                            call.name,
                            "A function-valued property does not declare type parameters."));
                }
                ensureReceiverFunctionArguments(context, call, functionType);
                call.setReceiverFunctionSymbol(binding.name());
                call.setResolvedDescriptor(functionType);
                call.setType(functionType.returnType());
                context.recordReference(call.name, binding.name(), functionType);
                return functionType.returnType();
            }
        }

        final var property = new Expr.Property(call.receiver, call.name, TypeDescriptor.ofInfer());
        final var propertyType = resolveProperty(context, property, receiverType, true);
        if (propertyType == null) return null;
        final var carrierType = NewtypeRepresentations.resolve(propertyType);
        final var callableType =
                carrierType instanceof ReferenceDescriptor reference ? reference.baseType() : carrierType;
        if (!(callableType instanceof FunctionDescriptor functionType)
                || !functionType.isReceiverFunction()
                || !context.typeCompatibility.canAssign(functionType.receiverType(), receiverType)) {
            return null;
        }
        ensureReceiverFunctionArguments(context, call, functionType);
        call.setFunctionProperty(property);
        call.setResolvedDescriptor(functionType);
        call.setType(functionType.returnType());
        return functionType.returnType();
    }

    /// Resolves a type-level contract method called on a constructor name, such as
    /// `Option.pure(value)`. The witness helper is called directly and receives no receiver.
    private static TypeDescriptor resolveStaticWitnessCall(
            final ResolutionContext context,
            final Expr.MemberCall call,
            final TypeClassEvidence.WitnessMethodSelection selection) {
        final var method = selection.method();
        final var signature = method.methodSignature();
        final var descriptor =
                (FunctionDescriptor) TypeSubstitution.substitute(signature.typeDescriptor(), selection.substitutions());
        context.recordReference(call.name, method.implementation().name(), descriptor);
        call.setWitnessMethod(
                selection.helperQualifiedName(),
                method.implementation().name().lexeme(),
                selection.helperType(),
                false);
        final var fixedArity = Stmt.fixedArity(signature.parameters(), signature.variadic());
        final var minimumArity = signature.minimumArity();
        if (descriptor.isGeneric()) {
            return resolveGenericMemberCall(
                    context, call, descriptor, minimumArity, signature.variadic(), fixedArity, null, null);
        }
        if (!call.explicitTypeArguments.isEmpty()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                    call.name,
                    "This method does not declare type parameters."));
        }
        call.setResolvedDescriptor(descriptor);
        ensureMemberCallArity(context, call, descriptor, minimumArity, signature.variadic());
        if (signature.variadic()) {
            call.setVariadic(((ArrayDescriptor) descriptor.parameters().getLast()).elementType(), fixedArity);
        }
        for (int index = 0; index < call.arguments.size(); index++) {
            final var expected = memberParameterType(descriptor.parameters(), index, fixedArity, signature.variadic());
            ensureAssignable(
                    context, expected, resolveArgument(context, call.arguments.get(index), expected), call.name);
        }
        call.setType(descriptor.returnType());
        return descriptor.returnType();
    }

    private static void ensureReceiverFunctionArguments(
            final ResolutionContext context, final Expr.MemberCall call, final FunctionDescriptor functionType) {
        if (!call.explicitTypeArguments.isEmpty()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                    call.name,
                    "A function-valued property does not declare type parameters."));
        }
        if (call.arguments.size() != functionType.arity()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                    call.name,
                    "Expected " + functionType.arity() + " arguments, found " + call.arguments.size() + "."));
        }
        for (int index = 0; index < call.arguments.size(); index++) {
            final var expected = functionType.parameters().get(index);
            ensureAssignable(
                    context, expected, resolveArgument(context, call.arguments.get(index), expected), call.name);
        }
    }

    private static String receiverJvmName(
            final ResolutionContext context,
            final String ownerName,
            final String sourceName,
            final ReceiverContext receiverContext) {
        return ReceiverVariants.jvmName(context, ownerName, sourceName, receiverContext);
    }

    private static String receiverJvmName(
            final ResolutionContext context,
            final Stmt.ClassDecl owner,
            final String sourceName,
            final ReceiverContext receiverContext) {
        return ReceiverVariants.jvmName(context, owner, sourceName, receiverContext);
    }

    private static String receiverJvmName(
            final ResolutionContext context,
            final Stmt.ContractDecl owner,
            final String sourceName,
            final ReceiverContext receiverContext) {
        return ReceiverVariants.jvmName(context, owner, sourceName, receiverContext);
    }

    private static ResolutionResult.DefaultMethodSelection selectDefaultMethod(
            final ResolutionContext context,
            final Expr.MemberCall call,
            final List<ResolutionResult.DefaultMethodSelection> defaults,
            final ReceiverContext receiverContext) {
        if (defaults.isEmpty()) return null;
        if (defaults.size() == 1) return defaults.getFirst();
        final var selection = ReceiverVariants.select(
                defaults,
                receiverContext,
                candidate -> candidate.method().typeDescriptor(),
                candidate -> candidate.method().name().lexeme());
        if (selection.ambiguous()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_MEMBER_ACCESS,
                    call.name,
                    ReceiverVariants.ambiguousMessage(call.name.lexeme(), receiverContext)));
        } else if (!selection.found()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_MEMBER_ACCESS,
                    call.name,
                    ReceiverVariants.noVariantMessage(call.name.lexeme(), receiverContext, selection.available())));
        }
        return selection.selected();
    }

    private static ReceiverContext unusedReceiverContext() {
        return ReceiverContext.ORDINARY;
    }

    private static TypeDescriptor receiverWithoutOuterReference(final TypeDescriptor receiverType) {
        return receiverType instanceof ReferenceDescriptor reference ? reference.baseType() : receiverType;
    }

    private static TypeDescriptor resolveWitnessMethodCall(
            final ResolutionContext context, final Expr.MemberCall call, final TypeDescriptor receiverType) {
        return resolveWitnessMethodCall(context, call, receiverType, null);
    }

    private static TypeDescriptor resolveWitnessMethodCall(
            final ResolutionContext context,
            final Expr.MemberCall call,
            final TypeDescriptor receiverType,
            final TypeDescriptor requiredContractType) {
        final var selection = requiredContractType == null
                ? TypeClassEvidence.selectMemberMethod(
                        context,
                        receiverType,
                        call.name.lexeme(),
                        call.name,
                        ReceiverVariants.receiverContext(context, call.receiver, receiverType))
                : TypeClassEvidence.selectMethod(
                        context,
                        receiverType,
                        requiredContractType,
                        call.name.lexeme(),
                        call.name,
                        ReceiverVariants.receiverContext(context, call.receiver, receiverType));
        if (selection == null) {
            return requiredContractType == null ? resolveBuiltinDisplayMemberCall(context, call, receiverType) : null;
        }
        final var method = selection.method();
        final var signature = method.methodSignature();
        final var descriptor =
                (FunctionDescriptor) TypeSubstitution.substitute(signature.typeDescriptor(), selection.substitutions());
        context.recordReference(call.name, method.implementation().name(), descriptor);
        call.setWitnessMethod(
                selection.helperQualifiedName(),
                method.implementation().name().lexeme(),
                selection.helperType(),
                !method.isStatic());
        final var witnessEvidence = TypeClassEvidence.selectArguments(
                context,
                method.implementation().typeDescriptor().typeParameters(),
                selection.substitutions(),
                call.name);
        final var receiverOperation = Stmt.hasReceiverParameter(signature.parameters());
        final FunctionDescriptor resolvedSignature;
        if (receiverOperation) {
            final var stripped = TypeDescriptor.functionWithEffectsOf(
                    descriptor.name(),
                    descriptor.returnType(),
                    descriptor.parameters().subList(1, descriptor.arity()),
                    descriptor.typeParameters(),
                    descriptor.raisedEffects());
            final var scopedParameters = new ArrayList<>(descriptor.scopedParameterFlags());
            final var parameterModes = new ArrayList<>(descriptor.parameterModes());
            final var borrowOnce = new ArrayList<>(descriptor.borrowOnceParameterFlags());
            scopedParameters.removeFirst();
            parameterModes.removeFirst();
            borrowOnce.removeFirst();
            stripped.withScopedSignature(scopedParameters, descriptor.scopedReceiver(), descriptor.scopedResult())
                    .withAffinitySignature(
                            parameterModes.stream()
                                    .map(mode -> mode == com.maruseron.zeron.domain.ParameterMode.ONCE)
                                    .toList(),
                            descriptor.onceReceiver(),
                            descriptor.onceResult(),
                            descriptor.borrowReceiver())
                    .withParameterModes(parameterModes, borrowOnce);
            resolvedSignature = stripped;
        } else {
            resolvedSignature = descriptor;
        }
        final var fixedArity =
                Stmt.fixedArity(signature.parameters(), signature.variadic()) - (receiverOperation ? 1 : 0);
        final var minimumArity = signature.minimumArity() - (receiverOperation ? 1 : 0);
        final var receiverParameter =
                receiverOperation ? descriptor.parameters().getFirst() : null;
        final var receiverBaseType =
                receiverType instanceof ReferenceDescriptor reference ? reference.baseType() : receiverType;
        if (resolvedSignature.isGeneric()) {
            final var result = resolveGenericMemberCall(
                    context,
                    call,
                    resolvedSignature,
                    minimumArity,
                    signature.variadic(),
                    fixedArity,
                    receiverParameter,
                    receiverOperation ? receiverBaseType : null);
            if (!witnessEvidence.isEmpty()) {
                final var evidence = new ArrayList<>(witnessEvidence);
                evidence.addAll(call.evidenceArguments());
                call.setEvidenceArguments(evidence);
            }
            return result;
        }
        if (!call.explicitTypeArguments.isEmpty()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                    call.name,
                    "This method does not declare type parameters."));
        }
        if (receiverOperation) {
            // A mutating operation takes its receiver by reference, so the reference view of the
            // receiver is the argument rather than the dereferenced base type.
            final var receiverArgument =
                    receiverParameter instanceof ReferenceDescriptor && receiverType instanceof ReferenceDescriptor
                            ? receiverType
                            : receiverBaseType;
            ensureAssignable(context, receiverParameter, receiverArgument, call.name);
        }
        call.setResolvedDescriptor(resolvedSignature);
        ensureMemberCallArity(context, call, resolvedSignature, minimumArity, signature.variadic());
        if (signature.variadic()) {
            call.setVariadic(((ArrayDescriptor) resolvedSignature.parameters().getLast()).elementType(), fixedArity);
        }
        for (int index = 0; index < call.arguments.size(); index++) {
            final var expected =
                    memberParameterType(resolvedSignature.parameters(), index, fixedArity, signature.variadic());
            ensureAssignable(
                    context, expected, resolveArgument(context, call.arguments.get(index), expected), call.name);
        }
        call.setType(resolvedSignature.returnType());
        call.setEvidenceArguments(witnessEvidence);
        return resolvedSignature.returnType();
    }

    /// Resolves a direct `toString()` call on a built-in type through the same intrinsic methods
    /// used for built-in `Display` evidence. Built-in evidence is not stored in
    /// `typeClassWitnesses`, so without this path a concrete receiver such as `Int` falls through
    /// to `Unknown method` even though `Display` is available.
    private static TypeDescriptor resolveBuiltinDisplayMemberCall(
            final ResolutionContext context, final Expr.MemberCall call, final TypeDescriptor receiverType) {
        if (!call.name.lexeme().equals("toString") || !call.explicitTypeArguments.isEmpty()) return null;
        if (call.javaCallTarget() != null) return call.getType();
        if (!call.arguments.isEmpty()) return null;
        final var receiverBaseType =
                receiverType instanceof ReferenceDescriptor reference ? reference.baseType() : receiverType;
        final String owner;
        final String method;
        final String descriptor;
        final JavaCallTarget.InvocationKind kind;
        final List<TypeDescriptor> parameters;
        if (receiverBaseType instanceof CharDescriptor) {
            owner = "zeron.runtime.StringUnicode";
            method = "charToString";
            descriptor = "(C)Ljava/lang/String;";
            kind = JavaCallTarget.InvocationKind.STATIC;
            parameters = List.of(receiverBaseType);
        } else if (receiverBaseType instanceof IntDescriptor) {
            owner = "java.lang.String";
            method = "valueOf";
            descriptor = "(I)Ljava/lang/String;";
            kind = JavaCallTarget.InvocationKind.STATIC;
            parameters = List.of(receiverBaseType);
        } else if (receiverBaseType instanceof LongDescriptor) {
            owner = "java.lang.String";
            method = "valueOf";
            descriptor = "(J)Ljava/lang/String;";
            kind = JavaCallTarget.InvocationKind.STATIC;
            parameters = List.of(receiverBaseType);
        } else if (receiverBaseType instanceof FloatDescriptor) {
            owner = "java.lang.String";
            method = "valueOf";
            // Zeron Float values use the JVM double representation.
            descriptor = "(D)Ljava/lang/String;";
            kind = JavaCallTarget.InvocationKind.STATIC;
            parameters = List.of(receiverBaseType);
        } else if (receiverBaseType instanceof BooleanDescriptor) {
            owner = "java.lang.String";
            method = "valueOf";
            descriptor = "(Z)Ljava/lang/String;";
            kind = JavaCallTarget.InvocationKind.STATIC;
            parameters = List.of(receiverBaseType);
        } else if (receiverBaseType instanceof StringDescriptor) {
            owner = "java.lang.String";
            method = "toString";
            descriptor = "()Ljava/lang/String;";
            kind = JavaCallTarget.InvocationKind.VIRTUAL;
            parameters = List.of();
        } else if (receiverBaseType instanceof UnitDescriptor) {
            owner = "zeron.lang.Unit";
            method = "toString";
            descriptor = "()Ljava/lang/String;";
            kind = JavaCallTarget.InvocationKind.VIRTUAL;
            parameters = List.of();
        } else {
            return null;
        }
        if (kind == JavaCallTarget.InvocationKind.STATIC) {
            // Static intrinsic methods spell the receiver as their first argument; the member-call
            // receiver is not emitted separately for STATIC Java targets.
            call.appendArgument(call.receiver);
        }
        final var signature =
                TypeDescriptor.functionOf(method, TypeDescriptor.ofString(), parameters.toArray(TypeDescriptor[]::new));
        call.setJavaCallTarget(new JavaCallTarget(owner, method, descriptor, kind, false));
        call.setResolvedDescriptor(signature);
        call.setType(signature.returnType());
        context.recordReference(call.name, call.name, signature);
        context.recordCallSiteFunctionType(call.name, TypeDescriptor.functionOf("toString", TypeDescriptor.ofString()));
        return signature.returnType();
    }

    /// ZEP-0227: an extension declared with a scoped receiver type parameter uses the derived
    /// callback shape only when the call receiver is actually scoped. On an unscoped receiver the
    /// callback element and result are ordinary.
    private static TypeDescriptor unscopedCallback(final TypeDescriptor type) {
        if (!(type instanceof FunctionDescriptor function)) return type;
        final var flags =
                function.scopedParameterFlags().stream().map(flag -> false).toList();
        return function.withScopedSignature(flags, false, false);
    }

    private record ExtensionReceiverMatch(Stmt.ExtensionMethod method, TypeDescriptor projection) {}

    private static TypeDescriptor resolveImportedExtension(
            final ResolutionContext context,
            final Expr.MemberCall call,
            final TypeDescriptor receiverType,
            final boolean propertyAccess) {
        final var localDeclarations = new ArrayList<>(localExtensionDeclarations(context, call.name.lexeme()));
        final var extensionName = context.currentImports.extensions().get(call.name.lexeme());
        final var explicitDeclarations = extensionName == null
                ? List.<Stmt.ExtensionMethod>of()
                : extensionDeclarations(context, List.of(extensionName));
        final var namespaceDeclarations = namespaceExtensionDeclarations(context, call.name.lexeme());
        final var importedDeclarations = new ArrayList<>(explicitDeclarations);
        importedDeclarations.addAll(namespaceDeclarations);
        final var starDeclarations = starExtensionDeclarations(context, call.name.lexeme());
        if (localDeclarations.isEmpty()
                && explicitDeclarations.isEmpty()
                && namespaceDeclarations.isEmpty()
                && starDeclarations.isEmpty()) {
            final var receiver =
                    receiverType instanceof ReferenceDescriptor reference ? reference.baseType() : receiverType;
            final var newtypeName = receiver instanceof GenericDescriptor generic
                    ? generic.baseType().name()
                    : receiver instanceof NominalDescriptor nominal ? nominal.name() : null;
            if (newtypeName != null && NewtypeRepresentations.isNewtype(newtypeName)) {
                localDeclarations.addAll(context.extensionMethods.values().stream()
                        .flatMap(Collection::stream)
                        .filter(method -> method.name().lexeme().equals(call.name.lexeme()))
                        .toList());
            }
        }
        final var matchingLocalDeclarations = localDeclarations.stream()
                .filter(method -> method.property() == propertyAccess)
                .toList();
        final var matchingImportedDeclarations = importedDeclarations.stream()
                .distinct()
                .filter(method -> method.property() == propertyAccess)
                .toList();
        final var matchingStarDeclarations = starDeclarations.stream()
                .filter(method -> method.property() == propertyAccess)
                .toList();
        if (matchingLocalDeclarations.isEmpty()
                && matchingImportedDeclarations.isEmpty()
                && matchingStarDeclarations.isEmpty()) return null;
        final var mutableReceiver = receiverType instanceof ReferenceDescriptor;
        final var receiverBase =
                receiverType instanceof ReferenceDescriptor reference ? reference.baseType() : receiverType;
        final var receiverProjections = extensionReceiverProjections(context, receiverBase);
        var receiverMatches =
                findReceiverApplicableExtensions(context, matchingLocalDeclarations, receiverProjections, receiverType);
        if (receiverMatches.isEmpty()) {
            receiverMatches = findReceiverApplicableExtensions(
                    context, matchingImportedDeclarations, receiverProjections, receiverType);
        }
        if (receiverMatches.isEmpty()) {
            receiverMatches = findReceiverApplicableExtensions(
                    context, matchingStarDeclarations, receiverProjections, receiverType);
        }
        if (receiverMatches.isEmpty()) return null;
        if (!mutableReceiver) {
            receiverMatches = receiverMatches.stream()
                    .filter(match -> !match.method().isMutating())
                    .toList();
            if (receiverMatches.isEmpty()) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                        call.name,
                        "Mutating extension method requires a mutable receiver."));
            }
        }
        if (receiverMatches.size() > 1) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME,
                    call.name,
                    "Ambiguous extension method '" + call.name.lexeme() + "' for receiver type '"
                            + TypeFormatter.format(receiverBase) + "'."));
        }
        final var selected = receiverMatches.getFirst();
        final var method = selected.method();
        if (method.isMutating()) ensureMutationThroughThisFieldAllowed(context, call.receiver, call.name);
        final var fixedArity = method.fixedCallArity();
        final var explicitMethodTypeParameters = method.typeDescriptor().explicitTypeParameters();
        if ((!call.explicitTypeArguments.isEmpty()
                        && call.explicitTypeArguments.size() != explicitMethodTypeParameters.size())
                || call.arguments.size() < method.minimumCallArity()
                || !method.variadic() && call.arguments.size() > fixedArity) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                    call.name,
                    "Arguments do not match extension method '" + call.name.lexeme() + "'."));
        }
        if (context.frame.resolvingPattern && method.isMutating()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                    call.name,
                    "Pattern bodies cannot call mutating extension methods."));
        }
        final var signature = method.typeDescriptor();
        SpreadSupport.requireVariadic(
                context,
                new SpreadSupport.Spread(call.spreadArgumentIndex(), call.spreadToken()),
                method.variadic(),
                fixedArity,
                call.name);
        final var actualArguments = new ArrayList<TypeDescriptor>(call.arguments.size());
        for (int i = 0; i < call.arguments.size(); i++) {
            final var argument = call.arguments.get(i);
            final var formal = extensionArgumentType(signature.parameters(), i, fixedArity, method.variadic());
            actualArguments.add(
                    i == call.spreadArgumentIndex() || !defersUntilExpectedType(context, argument, formal)
                            ? ExpressionFlowResolver.resolveExpression(context, argument)
                            : null);
        }
        final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        TypeUnifier.unify(
                context.diagnostics,
                method.receiverType(),
                selected.projection(),
                substitutions,
                call.name,
                context.typeCompatibility);
        for (int i = 0; i < call.explicitTypeArguments.size(); i++) {
            final var explicitType = call.explicitTypeArguments.get(i);
            TypeResolver.validateType(context, explicitType, call.name);
            substitutions.put(explicitMethodTypeParameters.get(i), explicitType);
        }
        final var receiverValueScoped =
                context.scopedFlow.originOf(call.receiver) != null || ContainerQualifiers.isScoped(receiverType);
        final var receiverHasScopedParameter =
                method.receiverTypeParameters().stream().anyMatch(parameter -> parameter.admitsScopedArguments());
        final var resolvedArguments = new TypeDescriptor[call.arguments.size()];
        for (int i = 0; i < call.arguments.size(); i++) {
            if (actualArguments.get(i) == null) continue;
            resolvedArguments[i] = actualArguments.get(i);
            final var formal = extensionArgumentType(signature.parameters(), i, fixedArity, method.variadic());
            if (i == call.spreadArgumentIndex()) {
                final var spreadElement = SpreadSupport.elementType(context, resolvedArguments[i], call.spreadToken());
                if (spreadElement != null && TypeSubstitution.containsTypeParameter(formal)) {
                    TypeUnifier.unifyForInference(
                            context.diagnostics,
                            formal,
                            context.typeCompatibility.inferenceView(formal, spreadElement),
                            substitutions,
                            call.name,
                            context.typeCompatibility);
                }
                continue;
            }
            if (TypeSubstitution.containsTypeParameter(formal)) {
                TypeUnifier.unifyForInference(
                        context.diagnostics,
                        formal,
                        context.typeCompatibility.inferenceView(formal, resolvedArguments[i]),
                        substitutions,
                        call.name,
                        context.typeCompatibility);
            }
        }
        for (int i = 0; i < call.arguments.size(); i++) {
            if (i == call.spreadArgumentIndex() || actualArguments.get(i) != null) continue;
            final var formal = extensionArgumentType(signature.parameters(), i, fixedArity, method.variadic());
            final var rawExpected = TypeSubstitution.substitute(formal, substitutions);
            if (!(rawExpected instanceof FunctionDescriptor)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.GENERIC_INFERENCE_FAILURE,
                        call.name,
                        "Cannot infer the type of this function argument."));
            }
            final var expected =
                    !receiverValueScoped && receiverHasScopedParameter ? unscopedCallback(rawExpected) : rawExpected;
            resolvedArguments[i] = resolveArgument(context, call.arguments.get(i), expected);
            if (TypeSubstitution.containsTypeParameter(formal)) {
                if (call.arguments.get(i) instanceof Expr.PropertyReference) {
                    unifyPropertyReferenceArgument(
                            context, formal, resolvedArguments[i], substitutions, call.name, context.typeCompatibility);
                } else {
                    TypeUnifier.unifyForInference(
                            context.diagnostics,
                            formal,
                            context.typeCompatibility.inferenceView(formal, resolvedArguments[i]),
                            substitutions,
                            call.name,
                            context.typeCompatibility);
                }
            }
        }
        for (final var parameter : signature.typeParameters()) {
            if (!substitutions.containsKey(parameter)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.GENERIC_INFERENCE_FAILURE,
                        call.name,
                        "Cannot infer type parameter '" + parameter.name()
                                + "' for imported extension method '" + call.name.lexeme()
                                + "'; provide an explicit type argument."));
            }
            substitutions.put(
                    parameter,
                    TypeResolver.validateTypeArgument(context, parameter, substitutions.get(parameter), call.name));
            for (int boundIndex = 0; boundIndex < parameter.bounds().size(); boundIndex++) {
                final var bound = parameter.bounds().get(boundIndex);
                final var canonical = parameter.isCanonicalBound(boundIndex);
                final var requiredBound = TypeSubstitution.substitute(bound, substitutions);
                final var actualType = substitutions.get(parameter);
                if (!TypeClassEvidence.requireEvidence(context, requiredBound, actualType, call.name, canonical)
                        && !canonical) {
                    ensureAssignable(context, requiredBound, actualType, call.name);
                }
            }
        }
        call.setEvidenceArguments(
                TypeClassEvidence.selectArguments(context, signature.typeParameters(), substitutions, call.name));
        ReifiedTypeArguments.select(
                context, call, signature.typeParameters(), substitutions, call.name, call::setReifiedArguments);
        final var instantiatedDescriptor = (FunctionDescriptor) TypeSubstitution.substitute(signature, substitutions);
        call.setResolvedExtensionMethod(method);
        context.recordReference(call.name, method.name(), method.typeDescriptor());
        call.setResolvedDescriptor(instantiatedDescriptor);
        if (method.variadic()) {
            call.setVariadic(
                    ((ArrayDescriptor) instantiatedDescriptor.parameters().getLast()).elementType(), fixedArity);
        }
        for (int i = 0; i < call.arguments.size(); i++) {
            final var expected =
                    extensionArgumentType(instantiatedDescriptor.parameters(), i, fixedArity, method.variadic());
            if (i == call.spreadArgumentIndex()) {
                if (!SpreadSupport.accepts(context, expected, resolvedArguments[i], call.spreadToken())) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                            call.spreadToken(),
                            "A spread argument must be a non-null Array<"
                                    + TypeFormatter.format(expected) + "> or Iterable<"
                                    + TypeFormatter.format(expected) + ">."));
                }
                continue;
            }
            ensureAssignable(context, expected, resolvedArguments[i], call.name);
        }
        call.setType(instantiatedDescriptor.returnType());
        return instantiatedDescriptor.returnType();
    }

    private static List<Stmt.ExtensionMethod> localExtensionDeclarations(
            final ResolutionContext context, final String methodName) {
        if (context.currentSourcePath == null) return List.of();
        return context.extensionMethods.values().stream()
                .flatMap(Collection::stream)
                .filter(method -> method.name().lexeme().equals(methodName))
                .filter(method -> Objects.equals(context.sourcePath(method.name()), context.currentSourcePath))
                .toList();
    }

    private static List<Stmt.ExtensionMethod> extensionDeclarations(
            final ResolutionContext context, final List<String> qualifiedNames) {
        return qualifiedNames.stream()
                .flatMap(name -> context.extensionMethods.getOrDefault(name, List.of()).stream())
                .filter(method -> method.isPublic()
                        || Objects.equals(
                                context.namespaceMemberPackages.get(
                                        context.functionNamesByDeclaration.get(method.name())),
                                context.packageName))
                .toList();
    }

    private static List<Stmt.ExtensionMethod> starExtensionDeclarations(
            final ResolutionContext context, final String methodName) {
        return context.extensionMethods.values().stream()
                .flatMap(Collection::stream)
                .filter(method -> method.name().lexeme().equals(methodName))
                .filter(method -> context.currentImports
                        .onDemandPackages()
                        .contains(context.namespaceMemberPackages.get(
                                context.functionNamesByDeclaration.get(method.name()))))
                .filter(Stmt.ExtensionMethod::isPublic)
                .distinct()
                .toList();
    }

    private static List<Stmt.ExtensionMethod> namespaceExtensionDeclarations(
            final ResolutionContext context, final String methodName) {
        return context.extensionMethods.values().stream()
                .flatMap(Collection::stream)
                .filter(method -> method.isPublic()
                        || Objects.equals(
                                context.namespaceMemberPackages.get(
                                        context.functionNamesByDeclaration.get(method.name())),
                                context.packageName))
                .filter(method -> method.name().lexeme().equals(methodName))
                .filter(method -> {
                    final var qualifiedName = context.functionNamesByDeclaration.get(method.name());
                    final var separator = qualifiedName == null ? -1 : qualifiedName.lastIndexOf('.');
                    final var namespaceName = separator < 0 ? null : qualifiedName.substring(0, separator);
                    return context.currentImports.onDemandNamespaces().contains(namespaceName);
                })
                .distinct()
                .toList();
    }

    private static List<ExtensionReceiverMatch> findReceiverApplicableExtensions(
            final ResolutionContext context,
            final List<Stmt.ExtensionMethod> declarations,
            final List<TypeDescriptor> receiverProjections,
            final TypeDescriptor receiverType) {
        final var matches = new ArrayList<ExtensionReceiverMatch>();
        for (final var method : declarations) {
            for (final var projection : receiverProjections) {
                final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
                if (!TypeUnifier.tryUnify(
                        context.diagnostics,
                        method.receiverType(),
                        projection,
                        substitutions,
                        method.name(),
                        context.typeCompatibility)) {
                    continue;
                }
                final var instantiated =
                        (FunctionDescriptor) TypeSubstitution.substitute(method.typeDescriptor(), substitutions);
                final var expectedReceiver = instantiated.parameters().getFirst();
                final var mutableReceiverType = receiverType instanceof ReferenceDescriptor
                        ? receiverType
                        : new ReferenceDescriptor(receiverType);
                if (context.typeCompatibility.canAssign(expectedReceiver, receiverType)
                        || method.isMutating()
                                && context.typeCompatibility.canAssign(expectedReceiver, mutableReceiverType)) {
                    matches.add(new ExtensionReceiverMatch(method, projection));
                    break;
                }
            }
        }
        return matches;
    }

    private static List<TypeDescriptor> extensionReceiverProjections(
            final ResolutionContext context, final TypeDescriptor receiverBase) {
        final var projections = new ArrayList<TypeDescriptor>();
        projections.add(receiverBase);
        final var className = className(context, receiverBase);
        final var declaration = context.classes.get(className);
        if (declaration == null) return List.copyOf(projections);
        final var classSubstitutions =
                TypeResolver.substitutionsFor(context, declaration.typeParameters(), receiverBase);
        for (final var contractUse : declaration.contractUses()) {
            final var contract = context.contracts.get(contractUse.name().lexeme());
            if (contract == null) continue;
            final var arguments = contractUse.typeArguments().stream()
                    .map(argument -> TypeSubstitution.substitute(argument, classSubstitutions))
                    .toList();
            final TypeDescriptor projection = arguments.isEmpty()
                    ? TypeDescriptor.ofName(contractUse.name().lexeme())
                    : TypeDescriptor.genericOf(
                            TypeDescriptor.ofName(contractUse.name().lexeme()), arguments);
            if (!projections.contains(projection)) projections.add(projection);
        }
        return List.copyOf(projections);
    }

    private static TypeDescriptor extensionArgumentType(
            final List<TypeDescriptor> parameters,
            final int argumentIndex,
            final int fixedArity,
            final boolean variadic) {
        final var parameterIndex = argumentIndex + 1;
        if (!variadic || argumentIndex < fixedArity) return parameters.get(parameterIndex);
        return ((ArrayDescriptor) parameters.getLast()).elementType();
    }

    private static void resolveMemberArguments(
            final ResolutionContext context,
            final Expr.MemberCall call,
            final FunctionDescriptor descriptor,
            final int fixedArity,
            final boolean variadic) {
        SpreadSupport.requireVariadic(
                context,
                new SpreadSupport.Spread(call.spreadArgumentIndex(), call.spreadToken()),
                variadic,
                fixedArity,
                call.name);
        for (int i = 0; i < call.arguments.size(); i++) {
            final var expected = memberParameterType(descriptor.parameters(), i, fixedArity, variadic);
            if (i == call.spreadArgumentIndex()) {
                final var actual = ExpressionFlowResolver.resolveExpression(context, call.arguments.get(i));
                if (!SpreadSupport.accepts(context, expected, actual, call.spreadToken())) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                            call.spreadToken(),
                            "A spread argument must be a non-null Array<"
                                    + TypeFormatter.format(expected) + "> or Iterable<"
                                    + TypeFormatter.format(expected) + ">."));
                }
                continue;
            }
            ensureAssignable(context, expected, resolveArgument(context, call.arguments.get(i), expected), call.name);
        }
    }

    private static void ensureMemberCallArity(
            final ResolutionContext context,
            final Expr.MemberCall call,
            final FunctionDescriptor descriptor,
            final int minimumArity,
            final boolean variadic) {
        if (call.arguments.size() < minimumArity || !variadic && call.arguments.size() > descriptor.arity()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                    call.name,
                    variadic
                            ? "Expected at least " + minimumArity + " arguments, found " + call.arguments.size() + "."
                            : "Expected between " + minimumArity + " and " + descriptor.arity() + " arguments, found "
                                    + call.arguments.size() + "."));
        }
    }

    private static TypeDescriptor memberParameterType(
            final List<TypeDescriptor> parameters,
            final int argumentIndex,
            final int fixedArity,
            final boolean variadic) {
        if (!variadic || argumentIndex < fixedArity) return parameters.get(argumentIndex);
        return ((ArrayDescriptor) parameters.getLast()).elementType();
    }

    private static SafeNavigationFlows beginSafeNavigation(
            final ResolutionContext context,
            final Expr receiver,
            final Token where,
            final TypeDescriptor receiverType) {
        if (receiverType instanceof NullDescriptor) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.NULLABLE_VALUE_REQUIRES_HANDLING,
                    where,
                    "Safe navigation requires a receiver with a known non-null type."));
        }
        final var afterReceiver = context.frame.flowState.copy();
        final var mayBeNull = receiverType instanceof NullableDescriptor || receiverType.isNullableTypeParameter();
        final var nonNullFlow = afterReceiver.copy();
        final var nullPath = mayBeNull ? afterReceiver.copy() : FlowState.unreachable();
        if (mayBeNull) {
            final var variable = ExpressionFlowResolver.directVariable(context, receiver);
            if (variable != null && ExpressionFlowResolver.isRefinable(context, variable.name)) {
                final var binding = context.symbols.getSymbol(variable.name);
                final var existingFact = afterReceiver.get(binding.name());
                nonNullFlow.put(
                        binding.name(),
                        existingFact == null
                                ? ExpressionFlowResolver.nonNullFact(context, binding.type())
                                : new FlowFact(false, existingFact.nonNullAlternatives()));
                nullPath.put(binding.name(), new FlowFact(true, Set.of()));
            }
        }
        context.frame.flowState = nonNullFlow.copy();
        return new SafeNavigationFlows(nonNullFlow, nullPath);
    }

    private static void finishSafeNavigation(final ResolutionContext context, final SafeNavigationFlows flows) {
        if (flows != null) {
            context.frame.flowState = FlowState.join(context.frame.flowState, flows.nullPath());
        }
    }

    private record ClassFactory(Stmt.NamedConstructor named, boolean canonical) {}

    private static ClassFactory findClassFactory(final Stmt.ClassDecl declaration, final String name) {
        if (name.equals("new")) return new ClassFactory(null, true);
        final var named = declaration.namedConstructors().stream()
                .filter(candidate -> candidate.name().lexeme().equals(name))
                .findFirst()
                .orElse(null);
        return named == null ? null : new ClassFactory(named, false);
    }

    private static boolean classFactoryArityMatches(
            final ClassFactory factory, final Stmt.ClassDecl declaration, final Expr.MemberCall call) {
        if (factory.canonical()) {
            return call.arguments.size()
                    == declaration.canonicalConstructorTypes().size();
        }
        final var named = factory.named();
        final var fixedArity = Stmt.fixedArity(named.parameters(), named.variadic());
        return named.variadic()
                ? call.arguments.size() >= fixedArity
                : call.arguments.size() == named.typeDescriptor().arity();
    }

    private static TypeDescriptor resolveClassFactoryCall(
            final ResolutionContext context,
            final Expr.MemberCall call,
            final Stmt.ClassDecl declaration,
            final String className,
            final ClassFactory factory,
            final TypeDescriptor expectedType,
            final List<TypeDescriptor> priorArgumentTypes,
            final int explicitArgumentOffset) {
        if (factory.canonical() && className.equals(EffectSubtyping.TOP_EFFECT)) {
            context.diagnostics.abort(
                    new ResolutionError(
                            DiagnosticCatalog.INVALID_EFFECT_DECLARATION,
                            call.name,
                            "The top effect `Effect` cannot be constructed directly. Use a declared effect or `Effect.fromException`."));
        }
        call.setResolvedClassName(className);
        final var typeParameters = declaration.typeParameters();
        final var explicitClassTypeArguments = call.explicitOwnerTypeArguments().isEmpty()
                ? call.explicitTypeArguments
                : call.explicitOwnerTypeArguments();
        final var explicitClassWitnesses = call.explicitOwnerTypeArguments().isEmpty()
                ? call.explicitTypeArgumentWitnesses()
                : call.explicitOwnerTypeArgumentWitnesses();
        if (!call.explicitOwnerTypeArguments().isEmpty() && !call.explicitTypeArguments.isEmpty()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                    call.name,
                    "Zeron constructors do not declare method type parameters."));
        }
        final var effectiveExplicitOffset = explicitClassTypeArguments.isEmpty() ? 0 : explicitArgumentOffset;
        if (!explicitClassTypeArguments.isEmpty()
                && typeParameters.size() != explicitClassTypeArguments.size() + effectiveExplicitOffset) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                    call.name,
                    "Expected " + (typeParameters.size() - effectiveExplicitOffset) + " class type arguments, found "
                            + explicitClassTypeArguments.size() + "."));
        }
        for (final var explicitType : explicitClassTypeArguments) {
            TypeResolver.validateType(context, explicitType, call.name);
        }

        final var signature = factory.canonical()
                ? canonicalFactoryDescriptor(declaration)
                : factory.named().typeDescriptor();
        final boolean variadic = !factory.canonical() && factory.named().variadic();
        final int fixedArity = factory.canonical()
                ? signature.arity()
                : Stmt.fixedArity(factory.named().parameters(), variadic);
        final int minimumArity = factory.canonical() ? signature.arity() : fixedArity;
        SpreadSupport.requireVariadic(
                context,
                new SpreadSupport.Spread(call.spreadArgumentIndex(), call.spreadToken()),
                variadic,
                fixedArity,
                call.name);
        if (!classFactoryArityMatches(factory, declaration, call)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                    call.name,
                    variadic
                            ? "Expected at least " + minimumArity + " arguments, found " + call.arguments.size() + "."
                            : "Expected " + signature.arity() + " constructor arguments, found " + call.arguments.size()
                                    + "."));
        }
        if (factory.canonical()
                && !declaration.constructor().isPublic()
                && !call.internalNewtypeConstructor()
                && !Objects.equals(
                        context.frame.currentClassName, declaration.name().lexeme())) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INACCESSIBLE_DECLARATION, call.name, "Constructor is private."));
        }
        if (!factory.canonical()
                && !factory.named().isPublic()
                && !Objects.equals(
                        context.frame.currentClassName, declaration.name().lexeme())) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INACCESSIBLE_DECLARATION, call.name, "Named constructor is private."));
        }

        final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        final var rowInference = new RowInference(context.typeCompatibility.effectSubtyping(), context.diagnostics);
        for (int i = 0; i < explicitClassTypeArguments.size(); i++) {
            substitutions.put(typeParameters.get(i + effectiveExplicitOffset), explicitClassTypeArguments.get(i));
        }
        final var resolvedArguments = new TypeDescriptor[call.arguments.size()];
        for (int i = 0; i < call.arguments.size(); i++) {
            final var argument = call.arguments.get(i);
            if (i != call.spreadArgumentIndex() && isDeferredConstructorArgument(context, argument)) continue;
            final var priorType = priorArgumentTypes == null ? null : priorArgumentTypes.get(i);
            final var formal = classFactoryParameterType(signature, i, fixedArity, variadic);
            resolvedArguments[i] = priorType == null
                    ? resolvesArrayLiteralAgainstExpectedType(argument, formal, typeParameters, substitutions)
                            ? resolveArgument(context, argument, TypeSubstitution.substitute(formal, substitutions))
                            : ExpressionFlowResolver.resolveExpression(context, argument)
                    : priorType;
            if (i == call.spreadArgumentIndex()) {
                final var spreadElement = SpreadSupport.elementType(context, resolvedArguments[i], call.spreadToken());
                if (spreadElement != null
                        && containsUninferredClassTypeParameter(formal, typeParameters, substitutions)) {
                    TypeUnifier.unifyForInference(
                            context.diagnostics,
                            formal,
                            spreadElement,
                            substitutions,
                            call.name,
                            rowInference,
                            context.typeCompatibility);
                }
                continue;
            }
            if (containsUninferredClassTypeParameter(formal, typeParameters, substitutions)) {
                TypeUnifier.unifyForInference(
                        context.diagnostics,
                        formal,
                        resolvedArguments[i],
                        substitutions,
                        call.name,
                        rowInference,
                        context.typeCompatibility);
            }
        }

        if (explicitClassTypeArguments.isEmpty() || effectiveExplicitOffset > 0) {
            inferClassArgumentsFromExpectedType(
                    context, declaration, substitutions, expectedType, call.name, context.typeCompatibility);
        }

        for (int i = 0; i < call.arguments.size(); i++) {
            final var argument = call.arguments.get(i);
            if (i == call.spreadArgumentIndex() || !isDeferredConstructorArgument(context, argument)) continue;
            final var formal = classFactoryParameterType(signature, i, fixedArity, variadic);
            final var expected = TypeSubstitution.substitute(formal, substitutions);
            if (!(argument instanceof Expr.MemberCall)
                    && !acceptsDeferredArrayArgument(argument, expected)
                    && LambdaResolver.functionType(context, expected) == null) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                        call.name,
                        "A function value argument requires a function parameter type."));
            }
            resolvedArguments[i] = resolveArgument(context, argument, expected);
            if (containsUninferredClassTypeParameter(formal, typeParameters, substitutions)) {
                TypeUnifier.unifyForInference(
                        context.diagnostics,
                        formal,
                        resolvedArguments[i],
                        substitutions,
                        call.name,
                        rowInference,
                        context.typeCompatibility);
            }
        }

        rowInference.solve(substitutions, call.name);

        for (final var parameter : typeParameters) {
            if (!substitutions.containsKey(parameter)) {
                if (parameter.isEffectRowKind()) {
                    RowInference.defaultEmpty(parameter, substitutions);
                } else {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.GENERIC_INFERENCE_FAILURE,
                            call.name,
                            "Cannot infer class type parameter '" + parameter.name()
                                    + "'; provide an explicit type argument or an expected type."));
                }
            }
            substitutions.put(
                    parameter,
                    TypeResolver.validateTypeArgument(context, parameter, substitutions.get(parameter), call.name));
        }

        final var constructedArguments =
                typeParameters.stream().map(substitutions::get).toList();
        var rawWitnesses = explicitClassWitnesses;
        if (rawWitnesses.stream().allMatch(List::isEmpty)) {
            final var expectedBase =
                    expectedType instanceof ReferenceDescriptor reference ? reference.baseType() : expectedType;
            if (expectedBase instanceof GenericDescriptor expectedGeneric
                    && expectedGeneric.baseType().name().equals(className)
                    && expectedGeneric.typeParameters().size() == constructedArguments.size()
                    && !expectedGeneric.witnessArguments().isEmpty()) {
                rawWitnesses = expectedGeneric.witnessArguments();
            }
        }
        final var resolvedWitnesses = typeParameters.isEmpty()
                ? List.<List<WitnessReference>>of()
                : WitnessSupport.resolveApplication(
                        context,
                        className,
                        typeParameters,
                        constructedArguments,
                        rawWitnesses,
                        substitutions,
                        call.name);
        final var classWitnessIndexes = typeParameters.isEmpty()
                ? Map.<TypeParameterDescriptor, List<WitnessReference>>of()
                : WitnessSupport.byParameter(typeParameters, resolvedWitnesses);
        final var instantiatedParameters = signature.parameters().stream()
                .map(parameter -> TypeSubstitution.substitute(parameter, substitutions, classWitnessIndexes))
                .toList();
        for (int i = 0; i < resolvedArguments.length; i++) {
            final var expected = classFactoryParameterType(instantiatedParameters, i, fixedArity, variadic);
            if (i == call.spreadArgumentIndex()) {
                if (!SpreadSupport.accepts(context, expected, resolvedArguments[i], call.spreadToken())) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                            call.spreadToken(),
                            "A spread argument must be a non-null Array<"
                                    + TypeFormatter.format(expected) + "> or Iterable<"
                                    + TypeFormatter.format(expected) + ">."));
                }
                continue;
            }
            final var finalizedArray = finalizeResolvedArrayLiteralArgument(context, call.arguments.get(i), expected);
            if (finalizedArray != null) resolvedArguments[i] = finalizedArray;
            if (!ScopedFlow.isRelativeOwnerContainerBridge(context, declaration, expected, resolvedArguments[i])) {
                ensureAssignable(context, expected, resolvedArguments[i], call.name);
            }
        }
        if (variadic) {
            call.setVariadic(((ArrayDescriptor) instantiatedParameters.getLast()).elementType(), fixedArity);
        }

        final var constructedType = qualifyConstructedContainer(
                context,
                declaration,
                call,
                signature,
                fixedArity,
                variadic,
                typeParameters.isEmpty()
                        ? TypeDescriptor.of(declaration.name().lexeme())
                        : new GenericDescriptor(
                                (NominalDescriptor)
                                        TypeDescriptor.ofName(declaration.name().lexeme()),
                                constructedArguments,
                                false,
                                false,
                                List.of(),
                                List.of(),
                                resolvedWitnesses));
        final var constructorToken = factory.canonical()
                ? declaration.constructor().name()
                : factory.named().name();
        final var instantiatedFactoryParameters = signature.parameters().stream()
                .map(parameter -> TypeSubstitution.substitute(parameter, substitutions, classWitnessIndexes))
                .toList();
        final var callSiteFactory = TypeDescriptor.functionWithEffectsOf(
                        constructorToken.lexeme(),
                        new ReferenceDescriptor(constructedType),
                        instantiatedFactoryParameters,
                        List.of(),
                        signature.raisedEffects().stream()
                                .map(effect -> TypeSubstitution.substitute(effect, substitutions))
                                .toList())
                .withScopedSignature(signature.scopedParameterFlags(), false, false)
                .withAffinitySignature(signature.onceParameterFlags(), false, signature.onceResult(), false)
                .withParameterModes(signature.parameterModes(), signature.borrowOnceParameterFlags());
        context.recordReference(call.name, constructorToken, signature);
        context.recordCallSiteFunctionType(call.name, callSiteFactory);
        call.setResolvedDescriptor(callSiteFactory);
        RaisedEffectFlow.add(context, new LinkedHashSet<>(callSiteFactory.raisedEffects()), call.name);
        call.setEvidenceArguments(TypeClassEvidence.selectClassArguments(
                context, declaration, substitutions, call.name, classWitnessIndexes));
        final TypeDescriptor result;
        if (factory.canonical()) {
            result = new ReferenceDescriptor(constructedType);
        } else {
            result = callSiteFactory.returnType();
        }
        if (factory.canonical()) CheckedConstruction.check(context, call, declaration);
        call.setType(result);
        return result;
    }

    /// Introduction (ZEP-0202): the qualifier of the constructed element moves to the container.
    /// A scoped or affine argument makes the constructed type the canonical qualified form, which is
    /// what a caller can then pass to a qualified parameter and what the receiver views read.
    /// ZEP-0237: each argument marks its own declared position, so a `Map.new(scopedKey, scopedValue)`
    /// construction keeps two independent position qualifiers. A single-parameter application keeps
    /// the canonical outer flag.
    private static TypeDescriptor qualifyConstructedContainer(
            final ResolutionContext context,
            final Stmt.ClassDecl declaration,
            final Expr.MemberCall call,
            final FunctionDescriptor signature,
            final int fixedArity,
            final boolean variadic,
            final TypeDescriptor constructed) {
        if (!(constructed instanceof GenericDescriptor generic)) return constructed;
        if (generic.isQualified() || declaration.typeParameters().isEmpty()) return constructed;
        final var parameters = declaration.typeParameters();
        final var scopedPositions = new java.util.ArrayList<Boolean>(parameters.size());
        final var oncePositions = new java.util.ArrayList<Boolean>(parameters.size());
        for (var position = 0; position < parameters.size(); position++) {
            scopedPositions.add(false);
            oncePositions.add(false);
        }
        for (var index = 0; index < call.arguments.size(); index++) {
            final var argument = call.arguments.get(index);
            final var formal = classFactoryParameterType(signature, index, fixedArity, variadic);
            final var position = ContainerQualifiers.parameterPosition(declaration, formal);
            if (position < 0) continue;
            if (!scopedPositions.get(position)
                    && parameters.get(position).admitsScopedArguments()
                    && context.scopedFlow.originOf(argument) != null) {
                scopedPositions.set(position, true);
            }
            if (!oncePositions.get(position)
                    && parameters.get(position).admitsOnceArguments()
                    && context.affinityFlow.isAffine(argument)) {
                oncePositions.set(position, true);
            }
        }
        final var anyScoped = scopedPositions.contains(Boolean.TRUE);
        final var anyOnce = oncePositions.contains(Boolean.TRUE);
        if (!anyScoped && !anyOnce) return constructed;
        if (generic.typeParameters().size() <= 1) {
            return new GenericDescriptor(
                    generic.baseType(),
                    generic.typeParameters(),
                    anyScoped,
                    anyOnce,
                    List.of(),
                    List.of(),
                    generic.witnessArguments());
        }
        return new GenericDescriptor(
                generic.baseType(),
                generic.typeParameters(),
                false,
                false,
                scopedPositions,
                oncePositions,
                generic.witnessArguments());
    }

    private static FunctionDescriptor canonicalFactoryDescriptor(final Stmt.ClassDecl declaration) {
        final var constructorTypes = declaration.canonicalConstructorTypes();
        return TypeDescriptor.functionWithEffectsOf(
                        "new",
                        new ReferenceDescriptor(classType(declaration)),
                        constructorTypes,
                        List.of(),
                        declaration.constructorEffects())
                .withAffinitySignature(
                        java.util.Collections.nCopies(constructorTypes.size(), false),
                        false,
                        declaration.canonicalConstructorOnceResult(),
                        false);
    }

    private static TypeDescriptor expectedCaseType(
            final Stmt.SumDecl sum,
            final TypeDescriptor expectedType,
            final String caseName,
            final int caseParameterCount) {
        final var expected =
                expectedType instanceof ReferenceDescriptor reference ? reference.baseType() : expectedType;
        if (expected == null || !expected.name().equals(sum.name().lexeme())) return expectedType;
        final var arguments =
                expected instanceof GenericDescriptor generic ? generic.typeParameters() : List.<TypeDescriptor>of();
        final var caseArguments = new ArrayList<TypeDescriptor>(arguments);
        for (int i = 0; i < caseParameterCount; i++) caseArguments.add(TypeDescriptor.ofInfer());
        final TypeDescriptor caseType = caseArguments.isEmpty()
                ? TypeDescriptor.ofName(caseName)
                : TypeDescriptor.genericOf(TypeDescriptor.ofName(caseName), caseArguments);
        return new ReferenceDescriptor(caseType);
    }

    private static TypeDescriptor classType(final Stmt.ClassDecl declaration) {
        final var base = TypeDescriptor.ofName(declaration.name().lexeme());
        return declaration.typeParameters().isEmpty()
                ? base
                : TypeDescriptor.binderGenericOf(base, declaration.typeParameters());
    }

    private static TypeDescriptor classFactoryParameterType(
            final FunctionDescriptor signature, final int index, final int fixedArity, final boolean variadic) {
        return classFactoryParameterType(signature.parameters(), index, fixedArity, variadic);
    }

    private static TypeDescriptor classFactoryParameterType(
            final List<TypeDescriptor> parameters, final int index, final int fixedArity, final boolean variadic) {
        return variadic && index >= fixedArity
                ? ((ArrayDescriptor) parameters.getLast()).elementType()
                : parameters.get(index);
    }

    private static boolean isDeferredConstructorArgument(final ResolutionContext context, final Expr argument) {
        return argument instanceof Expr.Lambda
                || LambdaResolver.isFunctionReferenceCandidate(context, argument)
                || argument instanceof Expr.MemberCall
                || argument instanceof Expr.ArrayLiteral literal && literal.elements.isEmpty();
    }

    private static boolean acceptsDeferredArrayArgument(final Expr argument, final TypeDescriptor expected) {
        return argument instanceof Expr.ArrayLiteral literal
                && literal.elements.isEmpty()
                && expected instanceof ArrayDescriptor;
    }

    /// Whether a non-empty array literal can be resolved against its parameter type immediately.
    /// When the parameter still contains an uninferred call type parameter, the literal is typed
    /// context-free first so its elements contribute to inference, then finalized after solving.
    static boolean resolvesArrayLiteralAgainstExpectedType(
            final Expr argument,
            final TypeDescriptor formal,
            final List<TypeParameterDescriptor> typeParameters,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions) {
        return argument instanceof Expr.ArrayLiteral literal
                && !literal.elements.isEmpty()
                && !containsAnyTypeParameter(TypeSubstitution.substitute(formal, substitutions), typeParameters);
    }

    /// Re-checks an array literal whose element expressions were already resolved once, now that
    /// generic inference has fixed its expected parameter type. Elements are not re-resolved; only
    /// the literal's array operation is rebuilt against the expected element type so each element
    /// goes through the ordinary capability projection rules.
    static TypeDescriptor finalizeResolvedArrayLiteralArgument(
            final ResolutionContext context, final Expr argument, final TypeDescriptor expectedType) {
        if (!(argument instanceof Expr.ArrayLiteral literal) || literal.elements.isEmpty()) return null;
        final var expectedBase =
                expectedType instanceof ReferenceDescriptor reference ? reference.baseType() : expectedType;
        if (!(expectedBase instanceof ArrayDescriptor expectedArray)) return null;
        final var expectedElement = expectedArray.elementType();
        final var elementTypes = new ArrayList<TypeDescriptor>();
        for (final var element : literal.elements) {
            final var nested = finalizeResolvedArrayLiteralArgument(context, element, expectedElement);
            elementTypes.add(nested != null ? nested : element.getType());
        }
        return completeTypedArrayLiteral(context, literal, expectedType, expectedElement, elementTypes);
    }

    private static boolean containsUninferredClassTypeParameter(
            final TypeDescriptor type,
            final List<TypeParameterDescriptor> classParameters,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions) {
        return switch (type) {
            case TypeParameterDescriptor parameter ->
                classParameters.contains(parameter) && !substitutions.containsKey(parameter);
            case NullableDescriptor nullable ->
                containsUninferredClassTypeParameter(nullable.baseType(), classParameters, substitutions);
            case ReferenceDescriptor reference ->
                containsUninferredClassTypeParameter(reference.baseType(), classParameters, substitutions);
            case ArrayDescriptor array ->
                containsUninferredClassTypeParameter(array.elementType(), classParameters, substitutions);
            case GenericDescriptor generic ->
                generic.typeParameters().stream()
                        .anyMatch(argument ->
                                containsUninferredClassTypeParameter(argument, classParameters, substitutions));
            case FunctionDescriptor function ->
                function.parameters().stream()
                                .anyMatch(parameter ->
                                        containsUninferredClassTypeParameter(parameter, classParameters, substitutions))
                        || containsUninferredClassTypeParameter(function.returnType(), classParameters, substitutions);
            default -> false;
        };
    }

    private static boolean containsAnyTypeParameter(
            final TypeDescriptor type, final List<TypeParameterDescriptor> parameters) {
        return switch (type) {
            case TypeParameterDescriptor parameter -> parameters.contains(parameter);
            case AppliedConstructorDescriptor applied ->
                containsAnyTypeParameter(applied.constructor(), parameters)
                        || containsAnyTypeParameter(applied.argument(), parameters);
            case NullableDescriptor nullable -> containsAnyTypeParameter(nullable.baseType(), parameters);
            case ReferenceDescriptor reference -> containsAnyTypeParameter(reference.baseType(), parameters);
            case ArrayDescriptor array -> containsAnyTypeParameter(array.elementType(), parameters);
            case GenericDescriptor generic ->
                generic.typeParameters().stream().anyMatch(argument -> containsAnyTypeParameter(argument, parameters));
            case TypeProjectionDescriptor projection -> containsAnyTypeParameter(projection.bound(), parameters);
            case CapturedTypeDescriptor capture ->
                containsAnyTypeParameter(capture.lowerBound(), parameters)
                        || containsAnyTypeParameter(capture.upperBound(), parameters);
            case FunctionDescriptor function ->
                containsAnyTypeParameter(function.returnType(), parameters)
                        || function.parameters().stream()
                                .anyMatch(parameter -> containsAnyTypeParameter(parameter, parameters))
                        || function.raisedEffects().stream()
                                .anyMatch(effect -> containsAnyTypeParameter(effect, parameters));
            case EffectRowDescriptor row ->
                row.effects().stream().anyMatch(effect -> containsAnyTypeParameter(effect, parameters))
                        || !row.variables().isEmpty();
            default -> false;
        };
    }

    private static void inferClassArgumentsFromExpectedType(
            final ResolutionContext context,
            final Stmt.ClassDecl declaration,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
            TypeDescriptor expectedType,
            final Token where,
            final TypeProjector projector) {
        if (expectedType instanceof ReferenceDescriptor reference) expectedType = reference.baseType();
        if (expectedType instanceof NullableDescriptor nullable) expectedType = nullable.baseType();
        if (!(expectedType instanceof GenericDescriptor || expectedType instanceof NominalDescriptor)
                || !expectedType.name().equals(declaration.name().lexeme())) return;
        final var pattern = classType(declaration);
        if (pattern instanceof GenericDescriptor patternGeneric
                && expectedType instanceof GenericDescriptor expectedGeneric
                && patternGeneric.typeParameters().size()
                        == expectedGeneric.typeParameters().size()) {
            for (int index = 0; index < patternGeneric.typeParameters().size(); index++) {
                final var expectedArgument = expectedGeneric.typeParameters().get(index);
                if (expectedArgument instanceof TypeParameterDescriptor parameter && parameter.isStoredExistential())
                    continue;
                if (expectedArgument instanceof InferDescriptor) continue;
                // The expected type only supplies parameters the arguments left unknown. Once an
                // argument has inferred a parameter, that inferred type is authoritative: unifying
                // it against a rigid expected argument, such as the type parameter of the enclosing
                // call whose argument this expression is, would reject a match the enclosing call
                // still has to decide.
                if (substitutions.containsKey(patternGeneric.typeParameters().get(index))) continue;
                TypeUnifier.unify(
                        context.diagnostics,
                        patternGeneric.typeParameters().get(index),
                        expectedArgument,
                        substitutions,
                        where,
                        projector);
            }
            return;
        }
        if (pattern instanceof GenericDescriptor)
            TypeUnifier.unify(context.diagnostics, pattern, expectedType, substitutions, where, projector);
    }

    /// Whether an argument must wait for the call's type parameters before it is resolved, because
    /// its own type depends on the expected function parameter type.
    static boolean defersUntilExpectedType(
            final ResolutionContext context, final Expr argument, final TypeDescriptor parameterType) {
        return argument instanceof Expr.Lambda
                || LambdaResolver.isFunctionReferenceCandidate(context, argument)
                || argument instanceof Expr.PropertyReference
                        && (LambdaResolver.functionType(context, parameterType) != null
                                || codeModelArgument(parameterType) != null);
    }

    /// Infers a call's type parameters from a property reference used as a function argument. The
    /// reader's parameter type is fixed by the owner type, so it only supplies parameters that are
    /// still unknown; comparing it against an already inferred type would reject the bare owner
    /// type when another argument inferred a reference to it.
    static void unifyPropertyReferenceArgument(
            final ResolutionContext context,
            final TypeDescriptor formal,
            final TypeDescriptor actual,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
            final Token where,
            final TypeProjector projector) {
        final var formalCodeModel = codeModelArgument(formal);
        if (formalCodeModel != null) {
            final var actualCodeModel = codeModelArgument(actual);
            if (actualCodeModel == null) return;
            if (formalCodeModel instanceof TypeParameterDescriptor typeParameter) {
                if (!substitutions.containsKey(typeParameter)) {
                    TypeUnifier.unify(
                            context.diagnostics, typeParameter, actualCodeModel, substitutions, where, projector);
                }
                return;
            }
            if (formalCodeModel instanceof FunctionDescriptor formalFunction
                    && actualCodeModel instanceof FunctionDescriptor actualFunction) {
                unifyFunctionParameterTypes(context, formalFunction, actualFunction, substitutions, where, projector);
            }
            return;
        }
        if (!(formal instanceof FunctionDescriptor formalFunction)
                || !(actual instanceof FunctionDescriptor actualFunction)) return;
        unifyFunctionParameterTypes(context, formalFunction, actualFunction, substitutions, where, projector);
    }

    private static void unifyFunctionParameterTypes(
            final ResolutionContext context,
            final FunctionDescriptor formalFunction,
            final FunctionDescriptor actualFunction,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions,
            final Token where,
            final TypeProjector projector) {
        for (int index = 0; index < formalFunction.arity() && index < actualFunction.arity(); index++) {
            final var parameter = formalFunction.parameters().get(index);
            if (parameter instanceof TypeParameterDescriptor typeParameter
                    && !substitutions.containsKey(typeParameter)) {
                TypeUnifier.unify(
                        context.diagnostics,
                        typeParameter,
                        actualFunction.parameters().get(index),
                        substitutions,
                        where,
                        projector);
            }
        }
        TypeUnifier.unify(
                context.diagnostics,
                formalFunction.returnType(),
                actualFunction.returnType(),
                substitutions,
                where,
                projector);
    }

    private static TypeDescriptor resolveGenericMemberCall(
            final ResolutionContext context,
            final Expr.MemberCall call,
            final FunctionDescriptor genericType,
            final int minimumArity,
            final boolean variadic,
            final int fixedArity) {
        return resolveGenericMemberCall(context, call, genericType, minimumArity, variadic, fixedArity, null, null);
    }

    private static TypeDescriptor resolveGenericMemberCall(
            final ResolutionContext context,
            final Expr.MemberCall call,
            final FunctionDescriptor genericType,
            final int minimumArity,
            final boolean variadic,
            final int fixedArity,
            final TypeDescriptor receiverParameter,
            final TypeDescriptor receiverType) {
        final var typeParameters = genericType.typeParameters();
        final var explicitTypeParameters = genericType.explicitTypeParameters();
        if (!call.explicitTypeArguments.isEmpty()
                && call.explicitTypeArguments.size() != explicitTypeParameters.size()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                    call.name,
                    "Expected " + explicitTypeParameters.size() + " type arguments, found "
                            + call.explicitTypeArguments.size() + "."));
        }
        if (call.arguments.size() < minimumArity || !variadic && call.arguments.size() > genericType.arity()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                    call.name,
                    variadic
                            ? "Expected at least " + minimumArity + " arguments, found " + call.arguments.size() + "."
                            : "Expected between " + minimumArity + " and " + genericType.arity() + " arguments, found "
                                    + call.arguments.size() + "."));
        }

        final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        final var rowInference = new RowInference(context.typeCompatibility.effectSubtyping(), context.diagnostics);
        for (int i = 0; i < call.explicitTypeArguments.size(); i++) {
            final var explicitType = call.explicitTypeArguments.get(i);
            TypeResolver.validateType(context, explicitType, call.name);
            substitutions.put(explicitTypeParameters.get(i), explicitType);
        }
        // Inherited contract methods solve their binders from the receiver, so a read-only binder
        // may take the receiver's top-level mutable reference unchanged (ZEP-0163).
        final var admittedBinders = receiverParameter == null
                ? java.util.Set.<TypeParameterDescriptor>of()
                : TypeUnifier.unifyReceiver(
                        context.diagnostics,
                        receiverParameter,
                        receiverType,
                        substitutions,
                        call.name,
                        rowInference,
                        context.typeCompatibility);

        SpreadSupport.requireVariadic(
                context,
                new SpreadSupport.Spread(call.spreadArgumentIndex(), call.spreadToken()),
                variadic,
                fixedArity,
                call.name);
        final var resolvedArguments = new TypeDescriptor[call.arguments.size()];
        for (int i = 0; i < call.arguments.size(); i++) {
            final var argument = call.arguments.get(i);
            final var formal = memberParameterType(genericType.parameters(), i, fixedArity, variadic);
            if (i == call.spreadArgumentIndex()) {
                resolvedArguments[i] = ExpressionFlowResolver.resolveExpression(context, argument);
                final var spreadElement = SpreadSupport.elementType(context, resolvedArguments[i], call.spreadToken());
                if (spreadElement != null) {
                    TypeUnifier.unifyForInference(
                            context.diagnostics,
                            formal,
                            context.typeCompatibility.inferenceView(formal, spreadElement),
                            substitutions,
                            call.name,
                            rowInference,
                            context.typeCompatibility);
                }
                continue;
            }
            if (defersUntilExpectedType(context, argument, formal)) continue;
            resolvedArguments[i] =
                    resolvesArrayLiteralAgainstExpectedType(argument, formal, typeParameters, substitutions)
                            ? resolveArgument(context, argument, TypeSubstitution.substitute(formal, substitutions))
                            : ExpressionFlowResolver.resolveExpression(context, argument);
            TypeUnifier.unifyForInference(
                    context.diagnostics,
                    formal,
                    context.typeCompatibility.inferenceView(formal, resolvedArguments[i]),
                    substitutions,
                    call.name,
                    rowInference,
                    context.typeCompatibility);
        }

        for (int i = 0; i < call.arguments.size(); i++) {
            final var argument = call.arguments.get(i);
            if (i == call.spreadArgumentIndex()) continue;
            if (!defersUntilExpectedType(
                    context, argument, memberParameterType(genericType.parameters(), i, fixedArity, variadic)))
                continue;
            final var expected = TypeSubstitution.substitute(
                    memberParameterType(genericType.parameters(), i, fixedArity, variadic), substitutions);
            if (LambdaResolver.functionType(context, expected) == null && codeModelArgument(expected) == null) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                        call.name,
                        "A function value argument requires a function parameter type."));
            }
            resolvedArguments[i] = resolveArgument(context, argument, expected);
            if (argument instanceof Expr.PropertyReference) {
                unifyPropertyReferenceArgument(
                        context,
                        memberParameterType(genericType.parameters(), i, fixedArity, variadic),
                        resolvedArguments[i],
                        substitutions,
                        call.name,
                        context.typeCompatibility);
            } else {
                final var formal = memberParameterType(genericType.parameters(), i, fixedArity, variadic);
                TypeUnifier.unifyForInference(
                        context.diagnostics,
                        formal,
                        context.typeCompatibility.inferenceView(formal, resolvedArguments[i]),
                        substitutions,
                        call.name,
                        rowInference,
                        context.typeCompatibility);
            }
        }

        rowInference.solve(substitutions, call.name);

        for (final var parameter : typeParameters) {
            if (!substitutions.containsKey(parameter)) {
                if (parameter.isEffectRowKind()) {
                    RowInference.defaultEmpty(parameter, substitutions);
                } else {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.GENERIC_INFERENCE_FAILURE,
                            call.name,
                            "Cannot infer type parameter '" + parameter.name()
                                    + "'; provide an explicit type argument."));
                }
            }
            final var inferred = substitutions.get(parameter);
            // A receiver-admitted binder already carries `&T`; re-validating it against the
            // read-only binder's ordinary admission rule would undo the admission.
            if (!admittedBinders.contains(parameter) || !(inferred instanceof ReferenceDescriptor)) {
                substitutions.put(
                        parameter, TypeResolver.validateTypeArgument(context, parameter, inferred, call.name));
            }
            for (int boundIndex = 0; boundIndex < parameter.bounds().size(); boundIndex++) {
                final var bound = parameter.bounds().get(boundIndex);
                final var canonical = parameter.isCanonicalBound(boundIndex);
                final var requiredBound = TypeSubstitution.substitute(bound, substitutions);
                final var actualType = substitutions.get(parameter);
                if (!TypeClassEvidence.requireEvidence(context, requiredBound, actualType, call.name, canonical)
                        && !canonical) {
                    ensureAssignable(context, requiredBound, actualType, call.name);
                }
            }
        }

        call.setEvidenceArguments(TypeClassEvidence.selectArguments(context, typeParameters, substitutions, call.name));
        ReifiedTypeArguments.select(context, call, typeParameters, substitutions, call.name, call::setReifiedArguments);
        final var instantiatedParameters = genericType.parameters().stream()
                .map(parameter -> TypeSubstitution.substitute(parameter, substitutions))
                .toList();
        for (int i = 0; i < resolvedArguments.length; i++) {
            final var expected = memberParameterType(instantiatedParameters, i, fixedArity, variadic);
            if (i == call.spreadArgumentIndex()) {
                if (!SpreadSupport.accepts(context, expected, resolvedArguments[i], call.spreadToken())) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                            call.spreadToken(),
                            "A spread argument must be a non-null Array<"
                                    + TypeFormatter.format(expected) + "> or Iterable<"
                                    + TypeFormatter.format(expected) + ">."));
                }
                continue;
            }
            final var finalizedArray = finalizeResolvedArrayLiteralArgument(context, call.arguments.get(i), expected);
            if (finalizedArray != null) resolvedArguments[i] = finalizedArray;
            ensureAssignable(context, expected, resolvedArguments[i], call.name);
        }
        final var instantiatedReturn = TypeSubstitution.substitute(genericType.returnType(), substitutions);
        final var exposedReturn = exposeProjectedResult(context, instantiatedReturn, call.name, true);
        final var instantiatedEffects = EffectRows.normalize(genericType.raisedEffects().stream()
                .map(effect -> TypeSubstitution.substitute(effect, substitutions))
                .toList());
        final var resolvedDescriptor = TypeDescriptor.functionWithEffectsOf(
                        genericType.name(), instantiatedReturn, instantiatedParameters, List.of(), instantiatedEffects)
                .withScopedSignature(
                        genericType.scopedParameterFlags(), genericType.scopedReceiver(), genericType.scopedResult())
                .withAffinitySignature(
                        genericType.onceParameterFlags(),
                        genericType.onceReceiver(),
                        genericType.onceResult(),
                        genericType.borrowReceiver())
                .withParameterModes(genericType.parameterModes(), genericType.borrowOnceParameterFlags());
        call.setResolvedDescriptor(resolvedDescriptor);
        context.recordCallSiteFunctionType(call.name, resolvedDescriptor);
        if (variadic) {
            call.setVariadic(((ArrayDescriptor) instantiatedParameters.getLast()).elementType(), fixedArity);
        }
        call.setType(exposedReturn);
        return exposedReturn;
    }

    private static TypeDescriptor resolveJavaTypeCall(
            final ResolutionContext context,
            final Expr.MemberCall call,
            final JavaClassPath.JavaClass javaClass,
            final TypeDescriptor expectedType) {
        final var constructor = call.name.lexeme().equals("new");
        if (constructor && (javaClass.isInterface() || javaClass.isAbstract())) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.UNSUPPORTED_OR_INVALID_JAVA_INTEROP,
                    call.name,
                    "Cannot construct an abstract Java class or interface."));
        }
        if (!constructor && !call.explicitOwnerTypeArguments().isEmpty()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                    call.name,
                    "Explicit owner type arguments are only valid on constructor calls."));
        }
        final var methodName = constructor ? "<init>" : call.name.lexeme();
        if (constructor
                && !call.explicitOwnerTypeArguments().isEmpty()
                && call.explicitOwnerTypeArguments().size()
                        != javaClass.typeParameters().size()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                    call.name,
                    "Expected " + javaClass.typeParameters().size() + " Java class type arguments, found "
                            + call.explicitOwnerTypeArguments().size() + "."));
        }
        return resolveJavaCall(
                context, call, javaClass, methodName, constructor, !constructor, null, null, expectedType);
    }

    private static TypeDescriptor javaFieldType(
            final ResolutionContext context,
            final JavaClassPath.JavaClass javaClass,
            final JavaClassPath.JavaField field,
            final TypeDescriptor receiverType,
            final Token where) {
        if (field.genericSignature() == null) return JavaTypeMapping.toZeronType(field.descriptor());
        final TypeDescriptor fieldType;
        try {
            fieldType = JavaGenericSignatureParser.parseFieldType(
                    field.genericSignature(), javaClass.typeParameters(), context.javaClassPath.signatureScopeIds());
        } catch (final IllegalArgumentException _) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.UNSUPPORTED_JAVA_INTEROP_FEATURE,
                    where,
                    "The Java field generic signature is not supported."));
            throw new IllegalStateException("Unreachable");
        }
        final var substitutions = receiverType == null
                ? Map.<TypeParameterDescriptor, TypeDescriptor>of()
                : TypeResolver.substitutionsFor(context, javaClass.typeParameters(), receiverType);
        return TypeSubstitution.substitute(fieldType, substitutions);
    }

    private static TypeDescriptor exposeProjectedResult(
            final ResolutionContext context, final TypeDescriptor resultType, final Token where) {
        return exposeProjectedResult(context, resultType, where, false);
    }

    /// Zeron members may return a type parameterized by an effect row. Effect-row variables are not
    /// Java wildcard captures, so the stricter rejection applies only at Java interop boundaries.
    private static TypeDescriptor exposeProjectedResult(
            final ResolutionContext context,
            final TypeDescriptor resultType,
            final Token where,
            final boolean allowEffectRowVariables) {
        if (!allowEffectRowVariables && TypeSubstitution.hasUnexposableCapture(resultType)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.UNSUPPORTED_JAVA_INTEROP_FEATURE,
                    where,
                    "A captured projected type cannot escape inside a compound result type."));
        }
        return TypeSubstitution.widenCapture(resultType);
    }

    private static TypeDescriptor resolveJavaInstanceCall(
            final ResolutionContext context,
            final Expr.MemberCall call,
            final TypeDescriptor receiverType,
            final JavaClassPath.JavaClass javaClass) {
        final var externalClass = context.externalClasses.get(javaClass.binaryName());
        if (!(receiverType instanceof ReferenceDescriptor) && externalClass == null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.UNSUPPORTED_JAVA_INTEROP_FEATURE,
                    call.name,
                    "Java instance method calls require a mutable & receiver."));
        }
        return resolveJavaCall(
                context,
                call,
                javaClass,
                call.name.lexeme(),
                false,
                false,
                receiverType instanceof ReferenceDescriptor,
                receiverType,
                null);
    }

    private static void requireUnsafeHostAccess(final ResolutionContext context, final Token where) {
        if (context.frame.unsafeDepth > 0) return;
        context.diagnostics.abort(new ResolutionError(
                DiagnosticCatalog.UNSAFE_HOST_ACCESS_REQUIRED,
                where,
                "Direct Java host access requires an unsafe expression."));
    }

    private static boolean externalFacadeAllows(
            final ResolutionContext context,
            final JavaClassPath.JavaClass javaClass,
            final JavaClassPath.JavaMethod method,
            final boolean constructor,
            final Boolean mutableReceiver,
            final int argumentCount) {
        final var facade = context.externalClasses.get(javaClass.binaryName());
        if (facade == null) return true;
        if (constructor) {
            return facade.constructors().stream()
                    .anyMatch(declaration -> DeclarationRegistry.matchesExternalConstructor(declaration, method));
        }
        return facade.methods().stream()
                .filter(declaration -> declaration.isStatic() == (mutableReceiver == null))
                .filter(declaration ->
                        declaration.isStatic() || !declaration.isMutating() || Boolean.TRUE.equals(mutableReceiver))
                .filter(declaration -> !method.isVarArgs()
                        || declaration.typeDescriptor().parameters().size()
                                != method.descriptor().parameterCount() - 1
                        || argumentCount == method.descriptor().parameterCount() - 1)
                .anyMatch(declaration -> DeclarationRegistry.matchesExternalMethod(declaration, method));
    }

    private static TypeDescriptor resolveJavaCall(
            final ResolutionContext context,
            final Expr.MemberCall call,
            final JavaClassPath.JavaClass javaClass,
            final String methodName,
            final boolean constructor,
            final boolean staticCall,
            final Boolean mutableReceiver,
            final TypeDescriptor receiverType,
            final TypeDescriptor expectedType) {
        final var callbackArguments = new boolean[call.arguments.size()];
        final var actualTypes = new ArrayList<TypeDescriptor>(call.arguments.size());
        for (int index = 0; index < call.arguments.size(); index++) {
            final var argument = call.arguments.get(index);
            if (javaCallbackArity(context, argument) >= 0) {
                callbackArguments[index] = true;
                actualTypes.add(null);
            } else {
                actualTypes.add(ExpressionFlowResolver.resolveExpression(context, argument));
            }
        }
        final var namedCandidates = javaClass.methods().stream()
                .filter(method -> method.name().equals(methodName))
                .filter(method -> method.isConstructor() == constructor)
                .filter(method -> constructor || method.isStatic() == staticCall)
                .filter(method -> externalFacadeAllows(
                        context, javaClass, method, constructor, mutableReceiver, call.arguments.size()))
                .toList();
        final var candidates = new ArrayList<JavaCandidate>();
        var hasUnsupportedShape = false;
        var hasGenericInferenceFailure = false;
        var hasExplicitTypeArgumentMismatch = false;
        final var classSubstitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        if (receiverType != null) {
            classSubstitutions.putAll(TypeResolver.substitutionsFor(context, javaClass.typeParameters(), receiverType));
        }
        if (constructor) {
            final var explicitOwnerArguments = call.explicitOwnerTypeArguments();
            for (int i = 0; i < explicitOwnerArguments.size(); i++) {
                final var explicitType = explicitOwnerArguments.get(i);
                if (explicitType instanceof TypeProjectionDescriptor) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                            call.name,
                            "A Java constructor requires concrete class type arguments."));
                }
                TypeResolver.validateType(context, explicitType, call.name);
                classSubstitutions.put(javaClass.typeParameters().get(i), explicitType);
            }
            if (explicitOwnerArguments.isEmpty()) {
                var expectedBase = expectedType;
                if (expectedBase instanceof ReferenceDescriptor reference) expectedBase = reference.baseType();
                if (expectedBase instanceof NullableDescriptor nullable) expectedBase = nullable.baseType();
                if (expectedBase instanceof GenericDescriptor generic
                        && generic.name().equals(javaClass.binaryName())
                        && generic.typeParameters().size()
                                == javaClass.typeParameters().size()) {
                    for (int i = 0; i < javaClass.typeParameters().size(); i++) {
                        classSubstitutions.put(
                                javaClass.typeParameters().get(i),
                                generic.typeParameters().get(i));
                    }
                }
            }
        }
        for (final var method : namedCandidates) {
            JavaGenericSignatureParser.MethodSignature genericSignature = null;
            if (method.genericSignature() != null) {
                try {
                    genericSignature = JavaGenericSignatureParser.parseMethodSignature(
                            method.genericSignature(),
                            javaClass.typeParameters(),
                            context.javaClassPath.signatureScopeIds());
                } catch (final IllegalArgumentException _) {
                    if (!method.isVarArgs()
                            || call.arguments.size() != method.descriptor().parameterCount() - 1) {
                        hasUnsupportedShape = true;
                        continue;
                    }
                    genericSignature = null;
                }
                if (genericSignature != null
                        && genericSignature.parameterTypes().size()
                                != method.descriptor().parameterCount()) {
                    hasUnsupportedShape = true;
                    continue;
                }
                if (genericSignature != null
                        && genericSignature.throwsTypes().stream().anyMatch(TypeSubstitution::containsTypeParameter)) {
                    hasUnsupportedShape = true;
                    continue;
                }
            }
            if (method.hasGenericSignature()
                    && genericSignature == null
                    && (!method.isVarArgs()
                            || call.arguments.size() != method.descriptor().parameterCount() - 1)) {
                hasUnsupportedShape = true;
                continue;
            }
            final var formalCount = method.descriptor().parameterCount();
            final var fixedCount = method.isVarArgs() ? formalCount - 1 : formalCount;
            if (method.isVarArgs()) {
                if (formalCount == 0
                        || !method.descriptor().parameterType(formalCount - 1).isArray()) {
                    hasUnsupportedShape = true;
                    continue;
                }
                if (actualTypes.size() < fixedCount) continue;
            } else if (formalCount != actualTypes.size()) {
                continue;
            }
            final var methodTypeParameters =
                    genericSignature == null ? List.<TypeParameterDescriptor>of() : genericSignature.typeParameters();
            if (call.explicitTypeArguments.size() != 0
                    && call.explicitTypeArguments.size() != methodTypeParameters.size()) {
                hasExplicitTypeArgumentMismatch = true;
                continue;
            }
            final var substitutions = new LinkedHashMap<>(classSubstitutions);
            for (int i = 0; i < call.explicitTypeArguments.size(); i++) {
                final var explicitType = call.explicitTypeArguments.get(i);
                TypeResolver.validateType(context, explicitType, call.name);
                substitutions.put(methodTypeParameters.get(i), explicitType);
            }
            final var parameterTypes = new ArrayList<TypeDescriptor>();
            var cost = 0;
            var applicable = true;
            for (int i = 0; i < actualTypes.size(); i++) {
                final var formalIndex = method.isVarArgs() && i >= fixedCount ? formalCount - 1 : i;
                final var javaParameterType = method.isVarArgs() && i >= fixedCount
                        ? method.descriptor().parameterType(formalCount - 1).componentType()
                        : method.descriptor().parameterType(i);
                final var genericParameterPattern = genericSignature == null
                        ? null
                        : genericSignature.parameterTypes().get(formalIndex);
                if (genericParameterPattern != null) {
                    final var inferenceParameters = new ArrayList<>(methodTypeParameters);
                    if (constructor) {
                        inferenceParameters.addAll(javaClass.typeParameters());
                    }
                    final var inferencePattern = TypeSubstitution.substitute(genericParameterPattern, substitutions);
                    if (containsAnyTypeParameter(inferencePattern, inferenceParameters)) {
                        if (!TypeUnifier.tryUnifyForInference(
                                context.diagnostics,
                                inferencePattern,
                                actualTypes.get(i),
                                substitutions,
                                call.name,
                                context.typeCompatibility)) {
                            applicable = false;
                            break;
                        }
                    }
                }
                final var parameterType = genericParameterPattern == null
                        ? JavaTypeMapping.toZeronMethodType(javaParameterType)
                        : TypeSubstitution.substitute(genericParameterPattern, substitutions);
                if (parameterType == null) {
                    hasUnsupportedShape = true;
                    applicable = false;
                    break;
                }
                if (callbackArguments[i]) {
                    final var target = JavaSamResolver.probe(context, parameterType, call.name);
                    if (target == null
                            || target.functionType().arity() != javaCallbackArity(context, call.arguments.get(i))) {
                        applicable = false;
                        break;
                    }
                    parameterTypes.add(parameterType);
                    continue;
                }
                final var acceptsObjectArray =
                        isJavaObjectArray(javaParameterType) && isZeronArrayType(actualTypes.get(i));
                if (!acceptsObjectArray && !context.typeCompatibility.canAssign(parameterType, actualTypes.get(i))) {
                    applicable = false;
                    break;
                }
                parameterTypes.add(parameterType);
                cost += acceptsObjectArray
                        ? javaObjectArrayConversionCost(parameterType, actualTypes.get(i))
                        : javaConversionCost(context, parameterType, actualTypes.get(i));
            }
            if (!applicable) continue;

            if (constructor || receiverType != null) {
                for (final var parameter : javaClass.typeParameters()) {
                    if (!substitutions.containsKey(parameter)) {
                        if (constructor) hasGenericInferenceFailure = true;
                        applicable = false;
                        break;
                    }
                }
            }
            for (final var parameter : methodTypeParameters) {
                if (!substitutions.containsKey(parameter)) {
                    hasGenericInferenceFailure = true;
                    applicable = false;
                    break;
                }
            }
            if (!applicable
                    || !javaTypeParameterBoundsSatisfied(context, javaClass.typeParameters(), substitutions)
                    || !javaTypeParameterBoundsSatisfied(context, methodTypeParameters, substitutions)) {
                continue;
            }

            final var constructedType = javaClass.typeParameters().isEmpty()
                    ? TypeDescriptor.ofName(javaClass.binaryName())
                    : TypeDescriptor.genericOf(
                            TypeDescriptor.ofName(javaClass.binaryName()),
                            javaClass.typeParameters().stream()
                                    .map(substitutions::get)
                                    .toList());
            var returnType = constructor
                    ? new ReferenceDescriptor(constructedType)
                    : genericSignature == null
                            ? JavaTypeMapping.toZeronReturnType(
                                    method.descriptor().returnType())
                            : TypeSubstitution.substitute(genericSignature.returnType(), substitutions);
            if (returnType == null) {
                hasUnsupportedShape = true;
                continue;
            }
            if (!constructor) {
                final var facade = context.externalClasses.get(javaClass.binaryName());
                if (facade != null) {
                    final var declaredMethod = facade.methods().stream()
                            .filter(declaration -> DeclarationRegistry.matchesExternalMethod(declaration, method))
                            .findFirst()
                            .orElse(null);
                    if (declaredMethod != null)
                        returnType = declaredMethod.typeDescriptor().returnType();
                }
            }
            returnType = exposeProjectedResult(context, returnType, call.name);
            if (!constructor) TypeResolver.validateType(context, returnType, call.name);
            candidates.add(
                    new JavaCandidate(method, List.copyOf(parameterTypes), returnType, cost, method.isVarArgs()));
        }

        if (candidates.isEmpty()) {
            if (hasExplicitTypeArgumentMismatch) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                        call.name,
                        "The explicit Java method type argument count does not match the selected method."));
            }
            if (hasGenericInferenceFailure && !hasUnsupportedShape) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.GENERIC_INFERENCE_FAILURE,
                        call.name,
                        "Cannot infer all Java generic type arguments; provide explicit type arguments."));
            }
            final var reason = hasUnsupportedShape
                    ? "Matching Java generic, varargs, or unsupported type signatures are not supported."
                    : "No applicable public Java overload was found.";
            context.diagnostics.abort(new ResolutionError(
                    hasUnsupportedShape
                            ? DiagnosticCatalog.UNSUPPORTED_JAVA_INTEROP_FEATURE
                            : DiagnosticCatalog.UNSUPPORTED_OR_INVALID_JAVA_INTEROP,
                    call.name,
                    reason));
        }
        final var fixedArityCandidates =
                candidates.stream().filter(candidate -> !candidate.varArgs()).toList();
        final var applicableCandidates = fixedArityCandidates.isEmpty()
                ? candidates.stream().filter(JavaCandidate::varArgs).toList()
                : fixedArityCandidates;
        final var bestCost = applicableCandidates.stream()
                .mapToInt(JavaCandidate::cost)
                .min()
                .orElseThrow();
        final var bestCandidates = applicableCandidates.stream()
                .filter(candidate -> candidate.cost() == bestCost)
                .toList();
        if (bestCandidates.size() != 1) {
            var hasCallback = false;
            for (final var callbackArgument : callbackArguments) hasCallback |= callbackArgument;
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.UNSUPPORTED_OR_INVALID_JAVA_INTEROP,
                    call.name,
                    hasCallback
                            ? "Java overload resolution is ambiguous for a functional-interface argument; "
                                    + "use a more specific method or an explicit adapter."
                            : "Java overload resolution is ambiguous; provide arguments with a more specific type."));
        }
        final var selected = bestCandidates.getFirst();
        for (int i = 0; i < selected.parameterTypes().size(); i++) {
            if (callbackArguments[i]) {
                final var target = JavaSamResolver.resolve(
                        context, selected.parameterTypes().get(i), call.name);
                final var argument = call.arguments.get(i);
                final var lambda = inlineLambda(argument);
                if (lambda != null) {
                    lambda.setJavaSamTarget(target);
                } else if (argument instanceof Expr.Variable variable) {
                    variable.setJavaSamTarget(target);
                    final var functionName = variable.resolvedFunctionName() != null
                            ? variable.resolvedFunctionName()
                            : resolveFunctionName(context, variable.name.lexeme(), variable.name);
                    final var declaration = functionName == null ? null : context.functions.get(functionName);
                    if (declaration != null
                            && !declaration.typeDescriptor().raisedEffects().isEmpty()) {
                        requireEffectFreeConversion(context, declaration.typeDescriptor(), variable.name);
                    }
                }
                final var resolved = resolveArgumentValue(context, argument, target.functionType());
                if (!(resolved instanceof FunctionDescriptor resolvedFunction)
                        || !resolvedFunction.raisedEffects().isEmpty()) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.UNSUPPORTED_JAVA_INTEROP_FEATURE,
                            call.name,
                            "A converted Java callback must have an empty performs row; handle or map "
                                    + "its effects before the conversion."));
                }
                continue;
            }
            final var javaParameterType = selected.method().isVarArgs()
                            && i >= selected.method().descriptor().parameterCount() - 1
                    ? selected.method()
                            .descriptor()
                            .parameterType(selected.method().descriptor().parameterCount() - 1)
                            .componentType()
                    : selected.method().descriptor().parameterType(i);
            if (!isJavaObjectArray(javaParameterType) || !isZeronArrayType(actualTypes.get(i))) {
                ensureAssignable(context, selected.parameterTypes().get(i), actualTypes.get(i), call.name);
            }
        }
        final var invocationKind = constructor
                ? JavaCallTarget.InvocationKind.CONSTRUCTOR
                : staticCall
                        ? JavaCallTarget.InvocationKind.STATIC
                        : javaClass.isInterface()
                                ? JavaCallTarget.InvocationKind.INTERFACE
                                : JavaCallTarget.InvocationKind.VIRTUAL;
        final var facade = context.externalClasses.get(javaClass.binaryName());
        final var facadeMethod = facade == null || constructor
                ? null
                : facade.methods().stream()
                        .filter(method -> DeclarationRegistry.matchesExternalMethod(method, selected.method()))
                        .findFirst()
                        .orElse(null);
        final var facadeConstructor = facade == null || !constructor
                ? null
                : facade.constructors().stream()
                        .filter(declaration ->
                                DeclarationRegistry.matchesExternalConstructor(declaration, selected.method()))
                        .findFirst()
                        .orElse(null);
        final var returnType = facadeMethod == null
                ? selected.returnType()
                : facadeMethod.typeDescriptor().returnType();
        if (facade == null) requireUnsafeHostAccess(context, call.name);
        final var checkedExceptions = selected.method().exceptionTypes().stream()
                .filter(exceptionType -> isCheckedJavaException(context, exceptionType))
                .toList();
        if (!checkedExceptions.isEmpty()
                && context.frame.unsafeDepth == 0
                && (constructor ? facadeConstructor == null : facadeMethod == null)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.UNSUPPORTED_OR_INVALID_JAVA_INTEROP,
                    call.name,
                    "Java calls declaring checked exceptions require an external facade mapping."));
        }
        final var exceptionMappings = constructor
                ? facadeConstructor == null
                        ? List.<JavaCallTarget.ExceptionMapping>of()
                        : resolveExceptionMappings(context, facadeConstructor, selected.method())
                : facadeMethod == null
                        ? List.<JavaCallTarget.ExceptionMapping>of()
                        : resolveExceptionMappings(context, facadeMethod, selected.method());
        call.setJavaCallTarget(new JavaCallTarget(
                javaClass.binaryName(),
                methodName,
                selected.method().descriptor().descriptorString(),
                invocationKind,
                selected.varArgs(),
                exceptionMappings));
        final var raisedEffects = facadeMethod != null
                ? facadeMethod.typeDescriptor().raisedEffects()
                : facadeConstructor == null
                        ? List.<TypeDescriptor>of()
                        : facadeConstructor.exceptionMappings().stream()
                                .map(Stmt.ExternalExceptionMapping::effectType)
                                .distinct()
                                .toList();
        call.setResolvedDescriptor(TypeDescriptor.functionWithEffectsOf(
                methodName, returnType, selected.parameterTypes(), List.of(), raisedEffects));
        call.setType(returnType);
        return returnType;
    }

    static void validateExternalExceptionMappings(
            final ResolutionContext context,
            final Stmt.ExternalMethod method,
            final JavaClassPath.JavaMethod javaMethod) {
        resolveExceptionMappings(context, method, javaMethod);
    }

    static void validateExternalExceptionMappings(
            final ResolutionContext context,
            final Stmt.ExternalConstructor constructor,
            final JavaClassPath.JavaMethod javaConstructor) {
        resolveExceptionMappings(context, constructor, javaConstructor);
    }

    static List<JavaCallTarget.ExceptionMapping> resolveExternalFunctionExceptionMappings(
            final ResolutionContext context, final Stmt.ExternalFunction function) {
        final var binding = context.externalFunctionBindings.get(function);
        if (binding == null) {
            throw new IllegalStateException(
                    "External function binding is missing: " + function.name().lexeme());
        }
        final var javaMethod = boundJavaMethod(context, binding);
        if (javaMethod == null && !function.exceptionMappings().isEmpty()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.UNSUPPORTED_OR_INVALID_JAVA_INTEROP,
                    function.name(),
                    "Java exception mappings require public class-file method metadata."));
        }
        return javaMethod == null
                ? List.of()
                : resolveExceptionMappings(
                        context, function.exceptionMappings(), function.name(), function.typeDescriptor(), javaMethod);
    }

    private static JavaClassPath.JavaMethod boundJavaMethod(
            final ResolutionContext context, final FunctionBindingRegistry.Binding binding) {
        final String ownerName;
        final String methodName;
        final MethodTypeDesc descriptor;
        final boolean isStatic;
        switch (binding.target()) {
            case FunctionBindingRegistry.StaticMethod target -> {
                ownerName = binaryName(target.owner());
                methodName = target.methodName();
                descriptor = target.descriptor();
                isStatic = true;
            }
            case FunctionBindingRegistry.InstanceMethod target -> {
                ownerName = binaryName(target.owner());
                methodName = target.methodName();
                descriptor = target.descriptor();
                isStatic = false;
            }
            case FunctionBindingRegistry.StaticFieldInstanceMethod target -> {
                ownerName = binaryName(target.methodOwner());
                methodName = target.methodName();
                descriptor = target.methodDescriptor();
                isStatic = false;
            }
            case FunctionBindingRegistry.IntrinsicBinding _ -> {
                return null;
            }
        }
        final var javaClass = context.javaClassPath.find(ownerName);
        if (javaClass == null) return null;
        return javaClass.methods().stream()
                .filter(method -> method.name().equals(methodName)
                        && method.isStatic() == isStatic
                        && !method.isConstructor()
                        && method.descriptor().equals(descriptor))
                .findFirst()
                .orElse(null);
    }

    private static String binaryName(final ClassDesc classDescriptor) {
        final var descriptor = classDescriptor.descriptorString();
        if (descriptor.startsWith("L") && descriptor.endsWith(";")) {
            return descriptor.substring(1, descriptor.length() - 1).replace('/', '.');
        }
        throw new IllegalArgumentException("Expected a Java reference class, found " + classDescriptor);
    }

    private static List<JavaCallTarget.ExceptionMapping> resolveExceptionMappings(
            final ResolutionContext context,
            final Stmt.ExternalMethod method,
            final JavaClassPath.JavaMethod javaMethod) {
        TypeResolver.validateFunctionTypes(context, method.typeDescriptor(), method.name());
        return resolveExceptionMappings(
                context, method.exceptionMappings(), method.name(), method.typeDescriptor(), javaMethod);
    }

    private static List<JavaCallTarget.ExceptionMapping> resolveExceptionMappings(
            final ResolutionContext context,
            final Stmt.ExternalConstructor constructor,
            final JavaClassPath.JavaMethod javaConstructor) {
        return resolveExceptionMappings(
                context, constructor.exceptionMappings(), constructor.name(), null, javaConstructor);
    }

    private static List<JavaCallTarget.ExceptionMapping> resolveExceptionMappings(
            final ResolutionContext context,
            final List<Stmt.ExternalExceptionMapping> exceptionMappings,
            final Token where,
            final FunctionDescriptor signature,
            final JavaClassPath.JavaMethod javaMethod) {
        if (signature != null) TypeResolver.validateFunctionTypes(context, signature, where);
        final var mappings = new ArrayList<JavaCallTarget.ExceptionMapping>();
        final var mappedExceptionTypes = new HashSet<String>();
        for (final var mapping : exceptionMappings) {
            TypeResolver.validateType(context, mapping.javaExceptionType(), mapping.constructorName());
            TypeResolver.validateType(context, mapping.effectType(), mapping.constructorName());
            final var exceptionName = mapping.javaExceptionType().name();
            if (!mappedExceptionTypes.add(exceptionName)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.UNSUPPORTED_OR_INVALID_JAVA_INTEROP,
                        mapping.constructorName(),
                        "A Java exception type can be mapped only once per callable."));
            }
            if (!context.javaClassPath.isSubtypeOf(exceptionName, "java.lang.Throwable")
                    || !isCheckedJavaException(context, exceptionName)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.UNSUPPORTED_OR_INVALID_JAVA_INTEROP,
                        mapping.constructorName(),
                        "Exception mappings must name checked Java Throwable subtypes."));
            }
            final var effectName = mapping.effectType().name();
            final var effectClass = context.classes.get(effectName);
            if (effectClass == null || !effectClass.isEffect()) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_EFFECT_DECLARATION,
                        mapping.constructorName(),
                        "A Java exception mapping must target a declared effect type."));
            }

            final boolean canonicalConstructor =
                    mapping.constructorName().lexeme().equals("new");
            final FunctionDescriptor constructorType;
            if (canonicalConstructor) {
                if (!effectClass.constructor().isPublic()
                        || effectClass.canonicalConstructorTypes().size() != 1) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.UNSUPPORTED_OR_INVALID_JAVA_INTEROP,
                            mapping.constructorName(),
                            "Mapped effect constructor must be public and accept exactly one Java exception."));
                }
                final var parameterType =
                        effectClass.canonicalConstructorTypes().getFirst();
                if (!acceptsJavaException(context, parameterType, exceptionName)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.UNSUPPORTED_OR_INVALID_JAVA_INTEROP,
                            mapping.constructorName(),
                            "Mapped effect constructor parameter must accept Java exception type '" + exceptionName
                                    + "'."));
                }
                constructorType = TypeDescriptor.functionOf(
                        "new", new ReferenceDescriptor(TypeDescriptor.ofName(effectName)), parameterType);
            } else {
                final var constructor = effectClass.namedConstructors().stream()
                        .filter(candidate -> candidate
                                .name()
                                .lexeme()
                                .equals(mapping.constructorName().lexeme()))
                        .findFirst()
                        .orElse(null);
                if (constructor == null
                        || !constructor.isPublic()
                        || constructor.typeDescriptor().parameters().size() != 1) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.UNSUPPORTED_OR_INVALID_JAVA_INTEROP,
                            mapping.constructorName(),
                            "Mapped effect constructor must be public and accept exactly one Java exception."));
                }
                TypeResolver.validateFunctionTypes(context, constructor.typeDescriptor(), constructor.name());
                final var parameterType =
                        constructor.typeDescriptor().parameters().getFirst();
                if (!acceptsJavaException(context, parameterType, exceptionName)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.UNSUPPORTED_OR_INVALID_JAVA_INTEROP,
                            mapping.constructorName(),
                            "Mapped effect constructor parameter must accept Java exception type '" + exceptionName
                                    + "'."));
                }
                constructorType = constructor.typeDescriptor();
            }
            final var constructorDescriptor = canonicalConstructor
                    ? java.lang.constant.MethodTypeDesc.of(
                            java.lang.constant.ConstantDescs.CD_void,
                            TypeDescriptor.toJavaClassDesc(TypeSubstitution.erase(
                                    effectClass.canonicalConstructorTypes().getFirst())))
                    : java.lang.constant.MethodTypeDesc.of(
                            TypeDescriptor.toJavaClassDesc(TypeSubstitution.erase(constructorType.returnType())),
                            TypeDescriptor.toJavaClassDesc(TypeSubstitution.erase(
                                    constructorType.parameters().getFirst())));
            mappings.add(new JavaCallTarget.ExceptionMapping(
                    exceptionName,
                    effectName,
                    mapping.constructorName().lexeme(),
                    constructorDescriptor.descriptorString(),
                    canonicalConstructor));
        }
        if (javaMethod != null) {
            final var declaredChecked = javaMethod.exceptionTypes().stream()
                    .filter(exceptionType -> isCheckedJavaException(context, exceptionType))
                    .toList();
            for (final var declaredException : declaredChecked) {
                if (mappings.stream()
                        .noneMatch(mapping ->
                                context.javaClassPath.isSubtypeOf(declaredException, mapping.exceptionType()))) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.UNSUPPORTED_OR_INVALID_JAVA_INTEROP,
                            where,
                            "Declared checked Java exception '" + declaredException
                                    + "' must have an explicit Zeron effect mapping."));
                }
            }
            for (final var mapping : mappings) {
                if (declaredChecked.stream()
                        .noneMatch(declaredType ->
                                context.javaClassPath.isSubtypeOf(mapping.exceptionType(), declaredType))) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.UNSUPPORTED_OR_INVALID_JAVA_INTEROP,
                            where,
                            "Mapped Java exception type '" + mapping.exceptionType()
                                    + "' is not a declared exception type or its subtype."));
                }
            }
        }
        if (signature != null) {
            final var declaredEffectNames = signature.raisedEffects().stream()
                    .map(TypeDescriptor::name)
                    .collect(java.util.stream.Collectors.toSet());
            final var mappedEffectNames = mappings.stream()
                    .map(JavaCallTarget.ExceptionMapping::effectType)
                    .collect(java.util.stream.Collectors.toSet());
            if (!declaredEffectNames.equals(mappedEffectNames)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.UNSUPPORTED_OR_INVALID_JAVA_INTEROP,
                        where,
                        "The declared raised effects must match the Java exception mappings."));
            }
        }
        mappings.sort((left, right) -> {
            if (context.javaClassPath.isSubtypeOf(left.exceptionType(), right.exceptionType())) return -1;
            if (context.javaClassPath.isSubtypeOf(right.exceptionType(), left.exceptionType())) return 1;
            return left.exceptionType().compareTo(right.exceptionType());
        });
        return List.copyOf(mappings);
    }

    private static boolean acceptsJavaException(
            final ResolutionContext context, final TypeDescriptor parameterType, final String exceptionName) {
        final var descriptor = TypeDescriptor.toJavaClassDesc(TypeSubstitution.erase(parameterType))
                .descriptorString();
        if (!descriptor.startsWith("L") || !descriptor.endsWith(";")) return false;
        final var parameterName =
                descriptor.substring(1, descriptor.length() - 1).replace('/', '.');
        return context.javaClassPath.isSubtypeOf(exceptionName, parameterName);
    }

    private static boolean isCheckedJavaException(final ResolutionContext context, final String exceptionType) {
        return context.javaClassPath.isSubtypeOf(exceptionType, "java.lang.Throwable")
                && !context.javaClassPath.isSubtypeOf(exceptionType, "java.lang.RuntimeException")
                && !context.javaClassPath.isSubtypeOf(exceptionType, "java.lang.Error");
    }

    private static boolean javaTypeParameterBoundsSatisfied(
            final ResolutionContext context,
            final List<TypeParameterDescriptor> parameters,
            final Map<TypeParameterDescriptor, TypeDescriptor> substitutions) {
        for (final var parameter : parameters) {
            final var actual = substitutions.get(parameter);
            if (actual == null) return false;
            for (final var bound : parameter.bounds()) {
                final var required = TypeSubstitution.substitute(bound, substitutions);
                if (!context.typeCompatibility.canAssign(required, actual)
                        && !javaBoxedTypeSatisfiesBound(context, required, actual)) return false;
            }
        }
        return true;
    }

    private static boolean javaBoxedTypeSatisfiesBound(
            final ResolutionContext context, final TypeDescriptor required, final TypeDescriptor actual) {
        var actualJavaType =
                TypeDescriptor.toJavaClassDesc(TypeSubstitution.erase(actual)).descriptorString();
        final var requiredJavaType =
                TypeDescriptor.toJavaClassDesc(TypeSubstitution.erase(required)).descriptorString();
        actualJavaType = switch (actualJavaType) {
            case "I" -> "Ljava/lang/Integer;";
            case "J" -> "Ljava/lang/Long;";
            case "B" -> "Ljava/lang/Byte;";
            case "D", "F" -> "Ljava/lang/Double;";
            case "Z" -> "Ljava/lang/Boolean;";
            default -> actualJavaType;
        };
        if (!actualJavaType.startsWith("L") || !requiredJavaType.startsWith("L")) return false;
        final var actualName =
                actualJavaType.substring(1, actualJavaType.length() - 1).replace('/', '.');
        final var requiredName =
                requiredJavaType.substring(1, requiredJavaType.length() - 1).replace('/', '.');
        return context.javaClassPath.isSubtypeOf(actualName, requiredName);
    }

    private static int javaConversionCost(
            final ResolutionContext context, final TypeDescriptor expected, final TypeDescriptor actual) {
        if (expected.equals(actual)) return 0;
        if (expected instanceof NullableDescriptor nullable
                && nullable.baseType().equals(actual)) return 1;
        return 2;
    }

    private static boolean isJavaObjectArray(final ClassDesc javaType) {
        return javaType.descriptorString().equals("[Ljava/lang/Object;");
    }

    private static boolean isZeronArrayType(final TypeDescriptor type) {
        return switch (type) {
            case ArrayDescriptor _ -> true;
            case NullableDescriptor nullable -> isZeronArrayType(nullable.baseType());
            case ReferenceDescriptor reference -> isZeronArrayType(reference.baseType());
            default -> false;
        };
    }

    private static int javaObjectArrayConversionCost(final TypeDescriptor expected, final TypeDescriptor actual) {
        return expected.equals(actual) ? 0 : 1;
    }

    private static TypeDescriptor resolveBoundedMemberCall(
            final ResolutionContext context, final Expr.MemberCall call, final TypeParameterDescriptor parameter) {
        return resolveBoundedMemberCall(context, call, parameter, null);
    }

    private static TypeDescriptor resolveBoundedMemberCall(
            final ResolutionContext context,
            final Expr.MemberCall call,
            final TypeParameterDescriptor parameter,
            final TypeDescriptor requiredContractType) {
        return resolveBoundedMemberCall(context, call, parameter, requiredContractType, false);
    }

    private static TypeDescriptor resolveBoundedMemberCall(
            final ResolutionContext context,
            final Expr.MemberCall call,
            final TypeParameterDescriptor parameter,
            final TypeDescriptor requiredContractType,
            final boolean behavioralOnly) {
        if (parameter.bounds().isEmpty()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                    call.name,
                    "Member access on an unconstrained type parameter is not allowed."));
        }
        TypeDescriptor bound = null;
        Stmt.ContractMethod method = null;
        Map<TypeParameterDescriptor, TypeDescriptor> selectedContractSubstitutions = Map.of();
        int selectedBoundIndex = -1;
        int selectedMethodIndex = -1;
        final var matches = new LinkedHashMap<String, Map.Entry<Integer, ContractComposition.MethodSlot>>();
        final var requiredUse =
                requiredContractType == null ? null : ContractComposition.fromType(requiredContractType);
        final var receiverContext = ReceiverVariants.receiverContext(context, call.receiver, call.receiver.getType());
        for (int boundIndex = 0; boundIndex < parameter.bounds().size(); boundIndex++) {
            final var candidateBound = parameter.bounds().get(boundIndex);
            final var candidateUse = ContractComposition.fromType(candidateBound);
            if (candidateUse == null) continue;
            final var candidateDeclaration =
                    context.contracts.get(candidateUse.name().lexeme());
            if (candidateDeclaration == null || behavioralOnly && candidateDeclaration.higherKinded()) continue;
            if (requiredUse != null
                    && (candidateUse == null
                            || !ContractComposition.entails(
                                    context, candidateUse, requiredUse.name().lexeme(), requiredUse.typeArguments()))) {
                continue;
            }
            final var candidateBoundIndex = boundIndex;
            final var slots = ContractComposition.methods(context, candidateUse).stream()
                    .filter(slot -> slot.method().name().lexeme().equals(call.name.lexeme()))
                    .filter(slot -> !ContractComposition.isShadowedByAncestor(
                            context, candidateUse, slot.applied().use(), slot.method()))
                    .filter(slot -> requiredUse == null
                            || slot.applied()
                                            .use()
                                            .name()
                                            .lexeme()
                                            .equals(requiredUse.name().lexeme())
                                    && slot.applied().use().typeArguments().equals(requiredUse.typeArguments()))
                    .toList();
            if (slots.isEmpty()) continue;
            final var selection = ReceiverVariants.select(
                    slots,
                    receiverContext,
                    slot -> slot.method().typeDescriptor(),
                    slot -> slot.method().name().lexeme());
            if (selection.ambiguous()) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                        call.name,
                        ReceiverVariants.ambiguousMessage(call.name.lexeme(), receiverContext)));
            }
            if (selection.found()) {
                matches.putIfAbsent(
                        methodProviderKey(selection.selected()), Map.entry(candidateBoundIndex, selection.selected()));
            } else if (slots.size() > 1) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                        call.name,
                        ReceiverVariants.noVariantMessage(call.name.lexeme(), receiverContext, selection.available())));
            }
        }
        if (matches.size() > 1) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                    call.name,
                    "Member is ambiguous across the type parameter's contract bounds."));
        }
        if (!matches.isEmpty()) {
            final var selected = matches.values().iterator().next();
            selectedBoundIndex = selected.getKey();
            final var candidateBound = parameter.bounds().get(selectedBoundIndex);
            final var methodSlot = selected.getValue();
            bound = candidateBound;
            method = methodSlot.method();
            selectedContractSubstitutions = methodSlot.applied().substitutions();
            selectedMethodIndex = methodSlot.index();
            context.requiredContractMethodSlots
                    .computeIfAbsent(parameter, _ -> new java.util.LinkedHashSet<>())
                    .add(ReceiverVariants.evidenceSlotKey(selectedBoundIndex, selectedMethodIndex));
        }
        if (method == null) {
            final var functionPropertyResult = resolveFunctionPropertyCall(context, call, call.receiver.getType());
            if (functionPropertyResult != null) return functionPropertyResult;
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                    call.name,
                    "Method is not provided by any of the type parameter's contract bounds."));
        }
        if (method.isMutating()) ensureMutationThroughThisFieldAllowed(context, call.receiver, call.name);
        if (method.isMutating() && !(call.receiver.getType() instanceof ReferenceDescriptor)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                    call.name,
                    "Mutating methods require a mutable reference receiver."));
        }
        final var ownerName = className(context, bound);

        final var descriptor = (FunctionDescriptor)
                TypeSubstitution.substitute(method.typeDescriptor(), selectedContractSubstitutions);
        // An HKT contract method spells its receiver as the first signature parameter, while a
        // member-call site spells it before the dot; arity and argument positions start after it.
        final var receiverOperation = Stmt.hasReceiverParameter(method.parameters());
        final var signature = receiverOperation
                ? TypeDescriptor.functionWithEffectsOf(
                        descriptor.name(),
                        descriptor.returnType(),
                        descriptor.parameters().subList(1, descriptor.arity()),
                        descriptor.typeParameters(),
                        descriptor.raisedEffects())
                : descriptor;
        final var receiverParameter =
                receiverOperation ? descriptor.parameters().getFirst() : null;
        final var receiverBaseType = call.receiver.getType() instanceof ReferenceDescriptor reference
                ? reference.baseType()
                : call.receiver.getType();
        // A call spelled on the type parameter itself (`T.create(...)`) has no receiver value, so a
        // statically implemented requirement is invoked without one.
        final var typeLevelReceiver = call.receiver instanceof Expr.Variable variable
                && variable.name.lexeme().equals(parameter.name());
        final var hasReceiver = !method.isStatic() && !typeLevelReceiver;
        final var evidenceMethodParameters = new ArrayList<TypeDescriptor>();
        if (hasReceiver && !receiverOperation) evidenceMethodParameters.add(call.receiver.getType());
        evidenceMethodParameters.addAll(descriptor.parameters());
        final var evidenceMethodType = TypeDescriptor.functionWithEffectsOf(
                method.name().lexeme(),
                descriptor.returnType(),
                evidenceMethodParameters,
                descriptor.typeParameters(),
                descriptor.raisedEffects());
        call.setWitnessMethodEvidence(
                Expr.methodEvidenceToken(parameter, selectedBoundIndex, selectedMethodIndex),
                evidenceMethodType,
                hasReceiver);
        call.setResolvedJvmMethodName(receiverJvmName(
                context,
                className(context, bound),
                method.name().lexeme(),
                method.typeDescriptor().receiverContext()));
        final var variadic = method.variadic();
        final var fixedArity = Stmt.fixedArity(method.parameters(), variadic) - (receiverOperation ? 1 : 0);
        final var minimumArity = method.minimumArity() - (receiverOperation ? 1 : 0);
        if (signature.isGeneric()) {
            final var result = resolveGenericMemberCall(
                    context,
                    call,
                    signature,
                    minimumArity,
                    variadic,
                    fixedArity,
                    receiverParameter,
                    receiverOperation ? receiverBaseType : null);
            call.setResolvedOwnerName(ownerName);
            call.setReceiverRequiresCast(true);
            final var resolvedDescriptor = (FunctionDescriptor) call.resolvedDescriptor();
            context.recordReference(call.name, method.name(), resolvedDescriptor);
            context.recordCallSiteFunctionType(call.name, resolvedDescriptor);
            return result;
        }
        if (receiverOperation) {
            ensureAssignable(context, receiverParameter, receiverBaseType, call.name);
        }
        ensureMemberCallArity(context, call, signature, minimumArity, variadic);
        if (variadic) {
            call.setVariadic(((ArrayDescriptor) signature.parameters().getLast()).elementType(), fixedArity);
        }
        for (int index = 0; index < call.arguments.size(); index++) {
            final var expected = memberParameterType(signature.parameters(), index, fixedArity, variadic);
            ensureAssignable(
                    context, expected, resolveArgument(context, call.arguments.get(index), expected), call.name);
        }
        call.setResolvedOwnerName(ownerName);
        call.setReceiverRequiresCast(true);
        call.setResolvedDescriptor(signature);
        call.setType(signature.returnType());
        context.recordReference(call.name, method.name(), signature);
        context.recordCallSiteFunctionType(call.name, signature);
        return signature.returnType();
    }

    static String resolveClassName(final ResolutionContext context, final String name, final Token where) {
        if (name.contains(".")) {
            if (context.classes.containsKey(name) || context.contracts.containsKey(name)) return name;
            return context.javaClassPath.find(name) != null ? name : null;
        }
        final var qualifiedName = context.packageName.isEmpty() ? name : context.packageName + "." + name;
        if (context.classes.containsKey(qualifiedName) || context.contracts.containsKey(qualifiedName)) {
            return qualifiedName;
        }
        final var importedName = context.currentImports.types().get(name);
        if (importedName != null
                && (context.classes.containsKey(importedName)
                        || context.contracts.containsKey(importedName)
                        || context.javaClassPath.find(importedName) != null)) {
            return importedName;
        }
        if (context.packageName.isEmpty()
                && (context.classes.containsKey(name) || context.contracts.containsKey(name))) {
            return name;
        }
        final var starCandidates = starTypeCandidates(context, name);
        if (starCandidates.size() > 1) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME,
                    where,
                    "Ambiguous type '" + name + "' from star imports; add an explicit import or alias."));
        }
        if (starCandidates.size() == 1) return starCandidates.getFirst();
        return null;
    }

    private static List<String> starTypeCandidates(final ResolutionContext context, final String simpleTypeName) {
        return context.currentImports.onDemandPackages().stream()
                .filter(importedPackage -> !importedPackage.equals(context.packageName))
                .map(importedPackage -> importedPackage + "." + simpleTypeName)
                .filter(name -> {
                    final var classDeclaration = context.classes.get(name);
                    final var contractDeclaration = context.contracts.get(name);
                    return classDeclaration != null && classDeclaration.isPublic()
                            || contractDeclaration != null && contractDeclaration.isPublic();
                })
                .distinct()
                .toList();
    }

    static void validateStarTypeAmbiguity(
            final ResolutionContext context, final String qualifiedName, final Token where) {
        final var importedTypeName = simpleName(qualifiedName);
        final var fromStarImport = context.currentImports.onDemandPackages().stream()
                .anyMatch(importedPackage -> qualifiedName.startsWith(importedPackage + "."));
        if (fromStarImport
                && !context.currentImports.types().containsValue(qualifiedName)
                && starTypeCandidates(context, importedTypeName).size() > 1) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME,
                    where,
                    "Ambiguous type '" + importedTypeName + "' from star imports; add an explicit import or alias."));
        }
    }

    static String resolveFunctionName(final ResolutionContext context, final String name, final Token where) {
        context.skipInvalidImportAlias(name);
        if (context.currentNamespaceName != null) {
            final var namespaceName = qualifyNamespaceMember(context.packageName, context.currentNamespaceName, name);
            if (hasOrdinaryFunction(context, namespaceName)) return namespaceName;
        }
        final var localName = qualify(context.packageName, name);
        if (hasOrdinaryFunction(context, localName)) return localName;
        final var explicitImport = context.currentImports.functions().get(name);
        if (explicitImport != null) return explicitImport;
        final var candidates = context.currentImports.onDemandPackages().stream()
                .filter(importedPackage -> !importedPackage.equals(context.packageName))
                .map(importedPackage -> qualify(importedPackage, name))
                .filter(functionName -> hasOrdinaryFunction(context, functionName))
                .filter(functionName -> context.functions.get(functionName).isPublic())
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        context.currentImports.onDemandNamespaces().stream()
                .map(namespace -> qualifyNamespaceMember("", namespace, name))
                .filter(functionName -> hasOrdinaryFunction(context, functionName))
                .filter(functionName -> isNamespaceMemberAccessible(
                        context,
                        functionName,
                        context.functions.get(functionName).isPublic()))
                .forEach(candidates::add);
        if (candidates.size() > 1) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME,
                    where,
                    "Ambiguous function '" + name + "' from star imports; add an explicit import or alias."));
        }
        return candidates.isEmpty() ? null : candidates.iterator().next();
    }

    private static boolean hasOrdinaryFunction(final ResolutionContext context, final String name) {
        final var function = context.functions.get(name);
        return function != null && !(function instanceof Stmt.ExtensionMethod);
    }

    static Token functionSymbolToken(final ResolutionContext context, final Token declarationName) {
        final var functionName = context.functionNamesByDeclaration.getOrDefault(
                declarationName, qualify(context.packageName, declarationName.lexeme()));
        return context.functionSymbolTokens.getOrDefault(functionName, declarationName);
    }

    static Token resolveTopLevelValueSymbol(final ResolutionContext context, final Token name) {
        context.skipInvalidImportAlias(name.lexeme());
        if (context.currentNamespaceName != null) {
            final var namespaceValueName =
                    qualifyNamespaceMember(context.packageName, context.currentNamespaceName, name.lexeme());
            if (context.topLevelValues.containsKey(namespaceValueName)) {
                return context.topLevelValueSymbols.get(namespaceValueName);
            }
        }
        final var localName = qualify(context.packageName, name.lexeme());
        if (context.topLevelValues.containsKey(localName)) return context.topLevelValueSymbols.get(localName);
        final var explicitImport = context.currentImports.values().get(name.lexeme());
        if (explicitImport != null) return context.topLevelValueSymbols.get(explicitImport);
        final var candidates = context.currentImports.onDemandPackages().stream()
                .filter(importedPackage -> !importedPackage.equals(context.packageName))
                .map(importedPackage -> qualify(importedPackage, name.lexeme()))
                .filter(context.topLevelValues::containsKey)
                .filter(valueName -> context.topLevelValues.get(valueName).isPublic())
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        context.currentImports.onDemandNamespaces().stream()
                .map(namespace -> qualifyNamespaceMember("", namespace, name.lexeme()))
                .filter(context.topLevelValues::containsKey)
                .filter(valueName -> isNamespaceMemberAccessible(
                        context,
                        valueName,
                        context.topLevelValues.get(valueName).isPublic()))
                .forEach(candidates::add);
        if (candidates.size() > 1) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_MEMBER_ACCESS,
                    name,
                    "Ambiguous value '" + name.lexeme() + "' from star imports; add an explicit import or alias."));
        }
        return candidates.isEmpty()
                ? null
                : context.topLevelValueSymbols.get(candidates.iterator().next());
    }

    private static String namespaceMemberName(
            final ResolutionContext context, final Expr receiver, final String memberName) {
        final var path = expressionPath(receiver);
        if (path == null) return null;
        final var localName = qualifyNamespaceMember(context.packageName, path, memberName);
        if (context.functions.containsKey(localName) || context.topLevelValues.containsKey(localName)) {
            return localName;
        }
        final var importedTypeName = context.currentImports.types().get(path);
        if (importedTypeName != null) {
            final var importedNamespaceMember = importedTypeName + "." + memberName;
            if (context.functions.containsKey(importedNamespaceMember)
                    || context.topLevelValues.containsKey(importedNamespaceMember)) {
                return importedNamespaceMember;
            }
        }
        final var starNamespaceMembers = context.currentImports.onDemandPackages().stream()
                .filter(importedPackage -> !importedPackage.equals(context.packageName))
                .map(importedPackage -> importedPackage + "." + path + "." + memberName)
                .filter(qualifiedName -> context.functions.containsKey(qualifiedName)
                        || context.topLevelValues.containsKey(qualifiedName))
                .filter(qualifiedName -> isNamespaceMemberAccessible(
                        context,
                        qualifiedName,
                        context.functions.containsKey(qualifiedName)
                                ? context.functions.get(qualifiedName).isPublic()
                                : context.topLevelValues.get(qualifiedName).isPublic()))
                .distinct()
                .toList();
        if (starNamespaceMembers.size() > 1) {
            final var where =
                    receiver instanceof Expr.Variable variable ? variable.name : ((Expr.Property) receiver).name;
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME,
                    where,
                    "Ambiguous namespace member '" + path + "." + memberName
                            + "' from star imports; add an explicit import or alias."));
        }
        if (starNamespaceMembers.size() == 1) return starNamespaceMembers.getFirst();
        final var qualifiedName = path + "." + memberName;
        if (context.functions.containsKey(qualifiedName) || context.topLevelValues.containsKey(qualifiedName)) {
            return qualifiedName;
        }
        return null;
    }

    private static String expressionPath(final Expr expression) {
        if (expression instanceof Expr.Variable variable) return variable.name.lexeme();
        if (expression instanceof Expr.Property property && !property.safeNavigation()) {
            final var prefix = expressionPath(property.receiver);
            return prefix == null ? null : prefix + "." + property.name.lexeme();
        }
        return null;
    }

    private static String qualifyNamespaceMember(
            final String ownerPackage, final String namespacePath, final String memberName) {
        final var prefix =
                ownerPackage == null || ownerPackage.isEmpty() ? namespacePath : ownerPackage + "." + namespacePath;
        return prefix + "." + memberName;
    }

    private static boolean isNamespaceMemberAccessible(
            final ResolutionContext context, final String qualifiedName, final boolean isPublic) {
        return Objects.equals(context.namespaceMemberPackages.get(qualifiedName), context.packageName) || isPublic;
    }

    static TypeDescriptor resolveArgument(
            final ResolutionContext context, final Expr argument, final TypeDescriptor expectedType) {
        if (expectedType instanceof ReferenceDescriptor) {
            MutationTracking.markRoot(context, argument);
        }
        final var resolvedType = resolveArgumentValue(context, argument, expectedType);
        ensureNullableTypeParameterArgumentHandled(context, argument, resolvedType, expectedType);
        return resolvedType;
    }

    private static void ensureNullableTypeParameterArgumentHandled(
            final ResolutionContext context,
            final Expr argument,
            final TypeDescriptor resolvedType,
            final TypeDescriptor expectedType) {
        final var baseType =
                resolvedType instanceof ReferenceDescriptor reference ? reference.baseType() : resolvedType;
        if (!(baseType instanceof TypeParameterDescriptor parameter) || !parameter.admitsNullableArguments()) return;
        if (expectedType instanceof InferDescriptor) return;
        final var expectedBase =
                expectedType instanceof ReferenceDescriptor reference ? reference.baseType() : expectedType;
        final var admits = expectedBase instanceof NullableDescriptor nullable
                ? nullable.baseType() instanceof AnyDescriptor
                        || nullable.baseType() instanceof TypeParameterDescriptor candidate
                                && candidate.equals(parameter)
                : expectedBase instanceof TypeParameterDescriptor candidate && candidate.equals(parameter);
        if (admits) return;
        context.diagnostics.abort(new ResolutionError(
                DiagnosticCatalog.NULLABLE_TYPE_PARAMETER_REQUIRES_NULL_CHECK,
                argumentToken(argument),
                "`" + ExpressionFlowResolver.expressionName(argument) + "` has type `"
                        + parameter.name()
                        + "`, which may be null. Check it against `null` before using it."));
    }

    private static Token argumentToken(final Expr argument) {
        return switch (argument) {
            case Expr.Variable variable -> variable.name;
            case Expr.Property property -> property.name;
            case Expr.MemberCall call -> call.name;
            case Expr.Invoke invoke -> invoke.paren;
            case Expr.Grouping grouping -> argumentToken(grouping.expression);
            default -> SYNTHETIC_IDENTIFIER;
        };
    }

    /// A static witness call such as `T.encode(...)` uses the type parameter as the receiver path,
    /// not a value of that type, so it is not a null-sensitive dereference.
    private static boolean isTypeParameterTypePath(final Expr receiver, final TypeDescriptor type) {
        return type instanceof TypeParameterDescriptor parameter
                && receiver instanceof Expr.Variable variable
                && variable.name.lexeme().equals(parameter.name());
    }

    private static TypeDescriptor resolveArgumentValue(
            final ResolutionContext context, final Expr argument, final TypeDescriptor expectedType) {
        if (argument instanceof Expr.PropertyReference reference) {
            if (codeModelArgument(expectedType) != null) {
                return PropertyReferenceResolver.resolveCodeModel(context, reference, expectedType);
            }
            return PropertyReferenceResolver.resolve(context, reference, expectedType);
        }
        final var wrappedCodeModel = codeModelFunctionType(expectedType);
        if (wrappedCodeModel != null) {
            final var lambda = inlineLambda(argument);
            if (lambda != null) {
                lambda.setCodeModelType(expectedType);
                final var resolvedLambda = resolveLambda(context, lambda, wrappedCodeModel);
                // Record the resolved function shape, so a type parameter in the expected wrapper
                // (as in `CodeModel<(T) -> V>`) is bound from the lambda's own parameter and
                // return types instead of remaining unsolved at the call site.
                final var modelType =
                        TypeDescriptor.genericOf(TypeDescriptor.ofName("zeron.compiler.CodeModel"), resolvedLambda);
                lambda.setCodeModelType(modelType);
                return modelType;
            }
        }
        if (argument instanceof Expr.Literal literal
                || argument instanceof Expr.Grouping
                || argument instanceof Expr.Unary
                || argument instanceof Expr.Binary
                || argument instanceof Expr.If) {
            final var contextual = ExpressionFlowResolver.resolveExpectedExpression(context, argument, expectedType);
            if (contextual != null) return contextual;
        }
        if (argument instanceof Expr.MemberCall call) {
            final var resolved = resolveMemberCall(context, call, expectedType);
            if (call.resolvedDescriptor() != null) {
                RaisedEffectFlow.add(
                        context,
                        new java.util.LinkedHashSet<>(call.resolvedDescriptor().raisedEffects()),
                        call.name);
            }
            return resolved;
        }
        if (argument instanceof Expr.Call call) {
            return ExpressionFlowResolver.resolveCallWithExpected(context, call, expectedType);
        }
        if (argument instanceof Expr.ArrayLiteral literal) {
            var expectedArrayType =
                    expectedType instanceof ReferenceDescriptor reference ? reference.baseType() : expectedType;
            if (expectedArrayType instanceof ArrayDescriptor expectedArray && !literal.elements.isEmpty()) {
                final var expectedElement = expectedArray.elementType();
                final var elementTypes = new ArrayList<TypeDescriptor>();
                for (final var element : literal.elements) {
                    elementTypes.add(resolveArgument(context, element, expectedElement));
                }
                return completeTypedArrayLiteral(context, literal, expectedType, expectedElement, elementTypes);
            }
            final var nullableArray = expectedArrayType instanceof NullableDescriptor nullable
                    && nullable.baseType() instanceof ArrayDescriptor;
            if (!(expectedArrayType instanceof ArrayDescriptor)
                    && !nullableArray
                    && expectedType != null
                    && !(expectedType instanceof InferDescriptor)) {
                return AggregateLiteralResolver.resolve(context, literal, expectedType);
            }
            if (literal.elements.isEmpty()) {
                return ExpressionFlowResolver.resolveEmptyArrayLiteral(context, literal, expectedType);
            }
        }
        if (argument instanceof Expr.Variable variable && context.symbols.containsSymbol(variable.name)) {
            final var binding = context.symbols.getSymbol(variable.name);
            var bindingType = binding.type();
            if (bindingType instanceof ReferenceDescriptor reference) bindingType = reference.baseType();
            if (bindingType instanceof FunctionDescriptor scheme && scheme.isGeneric()) {
                final var expectedFunction = LambdaResolver.functionType(context, expectedType);
                if (expectedFunction != null) {
                    if (context.symbols.declarationOf(binding) instanceof Stmt.Var declaration) {
                        variable.setResolvedValue(binding.name(), declaration);
                    }
                    final var specialized = LambdaResolver.instantiateLambdaScheme(
                            context, scheme, expectedFunction, variable, variable.name);
                    variable.setStoredFunctionType(scheme);
                    variable.setType(specialized);
                    return specialized;
                }
            }
        }
        if (argument instanceof Expr.Variable variable
                && (variable.resolvedFunctionName() != null
                        || !context.symbols.containsSymbol(variable.name)
                                && resolveFunctionName(context, variable.name.lexeme(), variable.name) != null)) {
            final var javaSam = JavaSamResolver.resolve(context, expectedType, variable.name);
            if (javaSam != null) {
                variable.setJavaSamTarget(javaSam);
                final var converted =
                        LambdaResolver.resolveFunctionReference(context, variable, javaSam.functionType());
                requireEffectFreeConversion(context, converted, variable.name);
                return javaSam.interfaceType();
            }
            final var resolved = LambdaResolver.resolveFunctionReference(context, variable, expectedType);
            final var functionName = variable.resolvedFunctionName();
            if (functionName != null) {
                final var declaration = context.functions.get(functionName);
                context.recordReference(
                        variable.name,
                        declaration == null ? context.functionSymbolTokens.get(functionName) : declaration.name(),
                        resolved);
            }
            return resolved;
        }
        if (argument instanceof Expr.Lambda lambda) {
            final var functionType = LambdaResolver.functionType(context, expectedType);
            if (functionType != null) return resolveLambda(context, lambda, functionType);
            final var javaSam = JavaSamResolver.resolve(
                    context,
                    expectedType,
                    lambda.implicitParameter() == null ? lambda.arrow : lambda.implicitParameter());
            if (javaSam != null) {
                lambda.setJavaSamTarget(javaSam);
                final var converted = resolveLambda(context, lambda, javaSam.functionType());
                requireEffectFreeConversion(context, converted, lambda.arrow);
                return javaSam.interfaceType();
            }
        }
        return ExpressionFlowResolver.resolveExpression(context, argument);
    }

    private static TypeDescriptor completeTypedArrayLiteral(
            final ResolutionContext context,
            final Expr.ArrayLiteral literal,
            final TypeDescriptor expectedType,
            final TypeDescriptor expectedElement,
            final List<TypeDescriptor> elementTypes) {
        final var operation = IntrinsicResolver.resolveIntrinsic(
                context, IntrinsicId.ARRAY_LITERAL, List.of(expectedElement), elementTypes, SYNTHETIC_IDENTIFIER);
        literal.setIntrinsicOperation(operation);
        literal.setType(expectedType);
        return expectedType;
    }

    private static void requireEffectFreeConversion(
            final ResolutionContext context, final TypeDescriptor converted, final Token where) {
        if (converted instanceof FunctionDescriptor function
                && function.raisedEffects().isEmpty()) return;
        context.diagnostics.abort(new ResolutionError(
                DiagnosticCatalog.UNSUPPORTED_JAVA_INTEROP_FEATURE,
                where,
                "A converted Java callback must have an empty performs row; handle or map "
                        + "its effects before the conversion."));
    }

    private static int javaCallbackArity(final ResolutionContext context, final Expr expression) {
        final var lambda = inlineLambda(expression);
        if (lambda != null) {
            return lambda.implicitParameter() != null ? 1 : lambda.params.size();
        }
        if (!(expression instanceof Expr.Variable variable)) return -1;
        final var functionName = variable.resolvedFunctionName() != null
                ? variable.resolvedFunctionName()
                : !context.symbols.containsSymbol(variable.name)
                        ? resolveFunctionName(context, variable.name.lexeme(), variable.name)
                        : null;
        if (functionName == null) return -1;
        final var declaration = context.functions.get(functionName);
        return declaration == null ? -1 : declaration.typeDescriptor().arity();
    }

    private static Expr.Lambda inlineLambda(final Expr expression) {
        var unwrapped = expression;
        while (unwrapped instanceof Expr.Grouping grouping) {
            unwrapped = grouping.expression;
        }
        return unwrapped instanceof Expr.Lambda lambda ? lambda : null;
    }

    static TypeDescriptor codeModelArgument(final TypeDescriptor type) {
        final var unwrapped = type instanceof ReferenceDescriptor reference ? reference.baseType() : type;
        if (!(unwrapped instanceof GenericDescriptor generic)
                || !generic.baseType().name().equals("zeron.compiler.CodeModel")) return null;
        return generic.typeParameters().size() == 1 ? generic.typeParameters().getFirst() : null;
    }

    static FunctionDescriptor codeModelFunctionType(final TypeDescriptor type) {
        final var argument = codeModelArgument(type);
        return argument instanceof FunctionDescriptor function ? function : null;
    }

    static Stmt.Field findField(final ResolutionContext context, final String className, final Token name) {
        final var owner = context.classes.get(className);
        if (owner == null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_MEMBER_ACCESS, name, "Field receiver is not a class."));
        }
        return owner.fields().stream()
                .filter(field -> field.name().lexeme().equals(name.lexeme()))
                .findFirst()
                .orElseThrow(
                        () -> new ResolutionError(DiagnosticCatalog.INVALID_MEMBER_ACCESS, name, "Unknown field."));
    }

    private static boolean isStableZeronProperty(final ResolutionContext context, final PropertyInfo property) {
        final var owner = context.classes.get(property.ownerName());
        if (owner == null) return false;
        return owner.properties().stream()
                .filter(candidate -> candidate.name().lexeme().equals(property.name()))
                .findFirst()
                .map(candidate -> !candidate.isCustom() && !candidate.isMutating())
                .orElse(false);
    }

    static PropertyInfo findProperty(final ResolutionContext context, final String ownerName, final Token name) {
        final var owner = context.classes.get(ownerName);
        if (owner != null) {
            return owner.properties().stream()
                    .filter(property -> property.name().lexeme().equals(name.lexeme()))
                    .findFirst()
                    .map(property -> new PropertyInfo(
                            property.name().lexeme(),
                            property.name(),
                            property.type(),
                            property.isPublic(),
                            property.isMutating(),
                            ownerName,
                            property.borrowReceiver()))
                    .orElse(null);
        }
        final var contract = context.contracts.get(ownerName);
        if (contract == null) return null;
        for (final var applied : ContractComposition.closure(
                context,
                new Stmt.ContractUse(
                        new Token(TokenType.IDENTIFIER, ownerName, null, name.span()),
                        nominalArguments(context, ownerName, name)))) {
            for (final var property : applied.declaration().properties()) {
                if (property.name().lexeme().equals(name.lexeme())) {
                    return new PropertyInfo(
                            property.name().lexeme(),
                            property.name(),
                            TypeSubstitution.substitute(property.type(), applied.substitutions()),
                            true,
                            property.isMutating(),
                            applied.declaration().name().lexeme(),
                            property.borrowReceiver());
                }
            }
        }
        return null;
    }

    static TypeDescriptor resolvedPropertyType(
            final ResolutionContext context,
            final String ownerName,
            final PropertyInfo property,
            final TypeDescriptor receiverType) {
        final var owner = context.classes.get(ownerName);
        if (owner != null) {
            return TypeSubstitution.substitute(
                    property.type(), TypeResolver.substitutionsFor(context, owner.typeParameters(), receiverType));
        }
        final var applied = contractCompositionForType(context, ownerName, receiverType).stream()
                .filter(candidate -> candidate.declaration().properties().stream()
                        .anyMatch(required -> required.name().lexeme().equals(property.name())))
                .findFirst()
                .orElse(null);
        return applied == null
                ? property.type()
                : TypeSubstitution.substitute(property.type(), applied.substitutions());
    }

    private static List<TypeDescriptor> nominalArguments(
            final ResolutionContext context, final String ownerName, final Token where) {
        final var owner = context.contracts.get(ownerName);
        if (owner == null || owner.typeParameters().isEmpty()) return List.of();
        return owner.typeParameters().stream()
                .map(parameter -> (TypeDescriptor) parameter)
                .toList();
    }

    private static List<ContractComposition.Applied> contractCompositionForType(
            final ResolutionContext context, final String ownerName, final TypeDescriptor receiverType) {
        final var baseType =
                receiverType instanceof ReferenceDescriptor reference ? reference.baseType() : receiverType;
        if (baseType instanceof TypeParameterDescriptor parameter) {
            return parameter.bounds().stream()
                    .flatMap(bound -> contractCompositionForType(context, ownerName, bound).stream())
                    .toList();
        }
        final var arguments =
                baseType instanceof GenericDescriptor generic ? generic.typeParameters() : List.<TypeDescriptor>of();
        final var contract = context.contracts.get(ownerName);
        final var captureSubstitutions = contract == null
                ? Map.<TypeParameterDescriptor, TypeDescriptor>of()
                : TypeResolver.substitutionsFor(context, contract.typeParameters(), baseType);
        final var capturedArguments = contract == null
                ? arguments
                : contract.typeParameters().stream()
                        .map(captureSubstitutions::get)
                        .toList();
        final var token = new Token(
                TokenType.IDENTIFIER, ownerName, null, com.maruseron.zeron.diagnostic.SourceSpan.line(null, 1));
        return ContractComposition.closure(context, new Stmt.ContractUse(token, capturedArguments));
    }

    static void ensureFieldAccessible(final ResolutionContext context, final Token where, final String owner) {
        if (!Objects.equals(context.frame.currentClassName, owner)) {
            context.diagnostics.abort(
                    new ResolutionError(DiagnosticCatalog.INACCESSIBLE_DECLARATION, where, "Field is private."));
        }
    }
}
