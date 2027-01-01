package com.maruseron.zeron.compile;

import com.maruseron.zeron.analize.ResolutionResult;
import com.maruseron.zeron.ast.ContractComposition;
import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.NamespaceMembers;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.ast.SyntheticNames;
import com.maruseron.zeron.domain.ArrayDescriptor;
import com.maruseron.zeron.domain.BindingMutability;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.IntrinsicDescriptors;
import com.maruseron.zeron.domain.NullableDescriptor;
import com.maruseron.zeron.domain.ReferenceDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeParameterDescriptor;
import com.maruseron.zeron.domain.TypeSubstitution;
import com.maruseron.zeron.domain.UnitDescriptor;
import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.scan.TokenType;

import java.io.IOException;
import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.TypeKind;
import java.lang.classfile.attribute.NestHostAttribute;
import java.lang.classfile.attribute.PermittedSubclassesAttribute;
import java.lang.classfile.attribute.SignatureAttribute;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static com.maruseron.zeron.compile.BytecodeEmitter.beginScope;
import static com.maruseron.zeron.compile.BytecodeEmitter.emitConversion;
import static com.maruseron.zeron.compile.BytecodeEmitter.emitExpr;
import static com.maruseron.zeron.compile.BytecodeEmitter.emitPop;
import static com.maruseron.zeron.compile.BytecodeEmitter.emitUnitValue;
import static com.maruseron.zeron.compile.BytecodeEmitter.emptyVoidMethod;
import static com.maruseron.zeron.compile.BytecodeEmitter.endScope;
import static com.maruseron.zeron.compile.BytecodeEmitter.isSamePackage;
import static com.maruseron.zeron.compile.BytecodeEmitter.outputPath;
import static com.maruseron.zeron.compile.BytecodeEmitter.reifiedSlots;
import static com.maruseron.zeron.compile.BytecodeEmitter.toJavaMethodDescriptor;
import static com.maruseron.zeron.compile.BytecodeEmitter.witnessSlots;

final class NominalTypeEmitter {
    private static String propertyBackingFieldName(final Stmt.ClassDecl owner, final String name) {
        return owner.isDataComponent(name) ? name : Stmt.propertyBackingFieldName(name);
    }

    static void emit(CompilationContext context) throws IOException {
        for (final var contract : context.resolution.contracts().values()) {
            if (context.metadata.metadataTypeNames().contains(contract.name().lexeme())) continue;
            if (contract.higherKinded()) {
                if (contract.methods().stream().anyMatch(Stmt.ContractMethod::isDefault)) {
                    emitHktDefaultOwner(context, contract);
                }
                continue;
            }
            final var contractName = contract.name().lexeme();
            if (contractName.equals(context.mainClassName)) {
                throw new IllegalStateException(
                        "Contract name conflicts with generated program class: " + contractName);
            }

            final var contractPath = outputPath(context, contractName);
            Files.createDirectories(contractPath.getParent());
            final var previousHolder = context.currentHolderName;
            context.currentHolderName = contractName;
            final var sumDeclaration = context.compilationUnits.stream()
                    .flatMap(unit -> NamespaceMembers.flatten(unit.declarations()).stream())
                    .map(NamespaceMembers.Member::declaration)
                    .filter(Stmt.SumDecl.class::isInstance)
                    .map(Stmt.SumDecl.class::cast)
                    .filter(sum -> sum.name().lexeme().equals(contractName))
                    .findFirst()
                    .orElse(null);
            context.classFile.buildTo(contractPath.toAbsolutePath(), ClassDesc.of(contractName), builder -> {
                builder.withVersion(ClassFile.JAVA_25_VERSION, 0);
                builder.withFlags((contract.isPublic() ? ClassFile.ACC_PUBLIC : 0)
                        | ClassFile.ACC_INTERFACE
                        | ClassFile.ACC_ABSTRACT);
                if (!contract.requiredContracts().isEmpty()) {
                    builder.withInterfaceSymbols(contract.requiredContracts().stream()
                            .map(required -> ClassDesc.of(required.name().lexeme()))
                            .toList());
                }
                if (contract.isSealed()) {
                    builder.with(PermittedSubclassesAttribute.ofSymbols(contract.permittedClasses().stream()
                            .map(permitted -> ClassDesc.of(permitted.name().lexeme()))
                            .toList()));
                }
                final var signature =
                        ClassSignatureEmitter.nominalSignature(contract.typeParameters(), contract.requiredContracts());
                if (signature != null) {
                    builder.with(SignatureAttribute.of(builder.constantPool().utf8Entry(signature)));
                }
                for (final var evidenceSlot : BytecodeEmitter.evidenceFields(
                        context,
                        contract.typeParameters(),
                        "contract",
                        contract.name().lexeme())) {
                    builder.withMethod(
                            evidenceSlot.fieldName(),
                            MethodTypeDesc.of(ClassDesc.of("java.lang.invoke.MethodHandle")),
                            ClassFile.ACC_PUBLIC | ClassFile.ACC_ABSTRACT | ClassFile.ACC_SYNTHETIC,
                            ignored1 -> {});
                }
                if (sumDeclaration != null) emitSumEqualityMethod(builder, sumDeclaration);
                if (sumDeclaration != null && derives(sumDeclaration.derivedContracts(), "Hashable")) {
                    emitSumHashMethod(builder, sumDeclaration);
                }
                SerializationEmitter.emitIfRequested(context, builder, sumDeclaration);
                for (final var method : contract.methods()) {
                    final var methodJvmName = context.resolution.receiverVariantJvmName(
                            contract,
                            method.name().lexeme(),
                            method.typeDescriptor().receiverContext());
                    final var hktDefault = contract.higherKinded() && method.isDefault();
                    final var jvmDefault = method.isDefault() && !hktDefault;
                    final var flags = ClassFile.ACC_PUBLIC | (jvmDefault ? 0 : ClassFile.ACC_ABSTRACT);
                    final var witnessSlots = BytecodeEmitter.witnessSlots(context, method.typeDescriptor());
                    final var reifiedSlots = BytecodeEmitter.reifiedSlots(method.typeDescriptor());
                    final var lowered = UnitAbi.emitsVoidContractMethod(method);
                    final var declaredDescriptor = toJavaMethodDescriptor(method.typeDescriptor());
                    final var methodDescriptor = BytecodeEmitter.withHiddenParameters(
                            lowered ? declaredDescriptor.changeReturnType(ConstantDescs.CD_void) : declaredDescriptor,
                            witnessSlots.size(),
                            reifiedSlots.size());
                    if (jvmDefault) {
                        builder.withMethod(methodJvmName, methodDescriptor, flags, methodBuilder -> {
                            final var methodSignature = ClassSignatureEmitter.methodSignature(method.typeDescriptor());
                            if (methodSignature != null && witnessSlots.isEmpty() && reifiedSlots.isEmpty()) {
                                methodBuilder.with(SignatureAttribute.of(
                                        methodBuilder.constantPool().utf8Entry(methodSignature)));
                            }
                            methodBuilder.withCode(code -> emitContractMethod(context, code, contract, method));
                        });
                    } else {
                        builder.withMethod(methodJvmName, methodDescriptor, flags, methodBuilder -> {
                            final var methodSignature = ClassSignatureEmitter.methodSignature(method.typeDescriptor());
                            if (methodSignature != null && witnessSlots.isEmpty() && reifiedSlots.isEmpty()) {
                                methodBuilder.with(SignatureAttribute.of(
                                        methodBuilder.constantPool().utf8Entry(methodSignature)));
                            }
                        });
                    }
                    if (!witnessSlots.isEmpty() || !reifiedSlots.isEmpty()) {
                        final var bridgeType = (FunctionDescriptor) TypeSubstitution.erase(method.typeDescriptor());
                        final var bridgeFlags = ClassFile.ACC_PUBLIC
                                | (jvmDefault ? 0 : ClassFile.ACC_ABSTRACT)
                                | ClassFile.ACC_SYNTHETIC;
                        builder.withMethod(
                                methodJvmName,
                                lowered
                                        ? toJavaMethodDescriptor(bridgeType).changeReturnType(ConstantDescs.CD_void)
                                        : toJavaMethodDescriptor(bridgeType),
                                bridgeFlags,
                                methodBuilder -> {
                                    final var methodSignature =
                                            ClassSignatureEmitter.methodSignature(method.typeDescriptor());
                                    if (methodSignature != null) {
                                        methodBuilder.with(SignatureAttribute.of(
                                                methodBuilder.constantPool().utf8Entry(methodSignature)));
                                    }

                                    if (jvmDefault) {
                                        methodBuilder.withCode(BytecodeEmitter::emitEvidenceUnavailable);
                                    }
                                });
                    }
                    if (!hktDefault) {
                        emitContractDefaultArgumentWrappers(context, builder, contract, method, methodJvmName);
                    }
                    if (hktDefault) {
                        emitHktContractDefaultHelper(context, builder, contract, method);
                    }
                }
                for (final var property : contract.properties()) {
                    final var getterType = TypeDescriptor.functionOf(
                            Stmt.propertyGetterName(property.name().lexeme()), property.type());
                    builder.withMethod(
                            Stmt.propertyGetterName(property.name().lexeme()),
                            toJavaMethodDescriptor(getterType),
                            ClassFile.ACC_PUBLIC | ClassFile.ACC_ABSTRACT,
                            ignored2 -> {});
                    if (property.isMutating()) {
                        final var setterType = TypeDescriptor.functionOf(
                                Stmt.propertySetterName(property.name().lexeme()),
                                TypeDescriptor.ofUnit(),
                                property.type());
                        builder.withMethod(
                                Stmt.propertySetterName(property.name().lexeme()),
                                UnitAbi.emitsVoidContractProperty(property)
                                        ? toJavaMethodDescriptor(setterType).changeReturnType(ConstantDescs.CD_void)
                                        : toJavaMethodDescriptor(setterType),
                                ClassFile.ACC_PUBLIC | ClassFile.ACC_ABSTRACT,
                                ignored3 -> {});
                    }
                }
                LambdaSupportEmitter.emitOwnedLambdaSupport(context, builder, contractName);
            });
            context.currentHolderName = previousHolder;
        }

        for (final var declaration : context.resolution.classes().values()) {
            if (context.resolution.newtypes().containsKey(declaration.name().lexeme())) continue;
            if (context.metadata.metadataTypeNames().contains(declaration.name().lexeme())) continue;
            final var className = declaration.name().lexeme();
            if (className.equals(context.mainClassName)) {
                throw new IllegalStateException("Class name conflicts with generated program class: " + className);
            }
            generateNominalClass(context, declaration);
        }
    }

    private static void emitSumEqualityMethod(final ClassBuilder builder, final Stmt.SumDecl sum) {
        final var root = ClassDesc.of(sum.name().lexeme());
        final var appliedRoot = sum.typeParameters().isEmpty()
                ? (TypeDescriptor) TypeDescriptor.ofName(sum.name().lexeme())
                : TypeDescriptor.genericOf(
                        TypeDescriptor.ofName(sum.name().lexeme()),
                        sum.typeParameters().stream()
                                .map(parameter -> (TypeDescriptor) parameter)
                                .toList());
        final var evidenceCount = sum.cases().stream()
                .flatMap(sumCase -> sumCase.payloads().stream())
                .filter(payload -> !isRecursiveSumPayload(payload.type(), appliedRoot))
                .count();
        final var parameters = new ArrayList<ClassDesc>();
        parameters.add(root);
        parameters.add(root);
        for (long index = 0; index < evidenceCount; index++) {
            parameters.add(ClassDesc.of("java.lang.invoke.MethodHandle"));
        }
        final var methodType = MethodTypeDesc.of(ConstantDescs.CD_boolean, parameters);
        builder.withMethodBody(
                IntrinsicDescriptors.DERIVED_EQ,
                methodType,
                ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_SYNTHETIC,
                code -> {
                    final var unequal = code.newLabel();
                    var evidenceIndex = 0;
                    for (int caseIndex = 0; caseIndex < sum.cases().size(); caseIndex++) {
                        final var sumCase = sum.cases().get(caseIndex);
                        final var caseClass = ClassDesc.of(sum.generatedCaseName(sumCase));
                        final var nextCase = code.newLabel();
                        code.aload(0);
                        code.instanceOf(caseClass);
                        code.ifeq(nextCase);
                        code.aload(1);
                        code.instanceOf(caseClass);
                        code.ifeq(unequal);
                        for (int payloadIndex = 0;
                                payloadIndex < sumCase.payloads().size();
                                payloadIndex++) {
                            final var payloadType =
                                    sumCase.payloads().get(payloadIndex).type();
                            final var payloadClass =
                                    TypeDescriptor.toJavaClassDesc(TypeSubstitution.erase(payloadType));
                            final var recursive = isRecursiveSumPayload(payloadType, appliedRoot);
                            if (recursive) {
                                final var leftSlot = 2 + (int) evidenceCount;
                                final var rightSlot = leftSlot + 1;
                                final var payloadDone =
                                        payloadType instanceof NullableDescriptor ? code.newLabel() : null;
                                if (payloadType instanceof NullableDescriptor) {
                                    final var checkRight = code.newLabel();
                                    code.aload(0);
                                    code.checkcast(caseClass);
                                    code.invokevirtual(
                                            caseClass,
                                            "$zeron$payload$" + payloadIndex,
                                            MethodTypeDesc.of(payloadClass));
                                    code.astore(leftSlot);
                                    code.aload(1);
                                    code.checkcast(caseClass);
                                    code.invokevirtual(
                                            caseClass,
                                            "$zeron$payload$" + payloadIndex,
                                            MethodTypeDesc.of(payloadClass));
                                    code.astore(rightSlot);
                                    code.aload(leftSlot);
                                    code.ifnonnull(checkRight);
                                    code.aload(rightSlot);
                                    code.ifnonnull(unequal);
                                    code.goto_(payloadDone);
                                    code.labelBinding(checkRight);
                                    code.aload(rightSlot);
                                    code.ifnull(unequal);
                                    code.aload(leftSlot);
                                    code.checkcast(root);
                                    code.aload(rightSlot);
                                    code.checkcast(root);
                                } else {
                                    code.aload(0);
                                    code.checkcast(caseClass);
                                    code.invokevirtual(
                                            caseClass,
                                            "$zeron$payload$" + payloadIndex,
                                            MethodTypeDesc.of(payloadClass));
                                    code.aload(1);
                                    code.checkcast(caseClass);
                                    code.invokevirtual(
                                            caseClass,
                                            "$zeron$payload$" + payloadIndex,
                                            MethodTypeDesc.of(payloadClass));
                                }
                                for (int handleIndex = 0; handleIndex < evidenceCount; handleIndex++) {
                                    code.aload(2 + handleIndex);
                                }
                                code.invokestatic(root, IntrinsicDescriptors.DERIVED_EQ, methodType, true);
                                if (payloadType instanceof NullableDescriptor) {
                                    code.ifeq(unequal);
                                    code.labelBinding(payloadDone);
                                }
                            } else {
                                code.aload(2 + evidenceIndex);
                                code.aload(0);
                                code.checkcast(caseClass);
                                code.invokevirtual(
                                        caseClass, "$zeron$payload$" + payloadIndex, MethodTypeDesc.of(payloadClass));
                                code.aload(1);
                                code.checkcast(caseClass);
                                code.invokevirtual(
                                        caseClass, "$zeron$payload$" + payloadIndex, MethodTypeDesc.of(payloadClass));
                                code.invokevirtual(
                                        ClassDesc.of("java.lang.invoke.MethodHandle"),
                                        "invoke",
                                        MethodTypeDesc.of(ConstantDescs.CD_boolean, payloadClass, payloadClass));
                                evidenceIndex++;
                            }
                            if (!recursive || !(payloadType instanceof NullableDescriptor)) code.ifeq(unequal);
                        }
                        code.iconst_1();
                        code.ireturn();
                        code.labelBinding(nextCase);
                    }
                    code.labelBinding(unequal);
                    code.iconst_0();
                    code.ireturn();
                });
    }

    private static void emitSumHashMethod(final ClassBuilder builder, final Stmt.SumDecl sum) {
        final var root = ClassDesc.of(sum.name().lexeme());
        final var appliedRoot = appliedType(sum.name().lexeme(), sum.typeParameters());
        final var evidenceCount = (int) sum.cases().stream()
                .flatMap(sumCase -> sumCase.payloads().stream())
                .filter(payload -> !isRecursiveSumPayload(payload.type(), appliedRoot))
                .count();
        final var methodType = IntrinsicDescriptors.derivedHashType(root, evidenceCount);
        builder.withMethodBody(
                IntrinsicDescriptors.DERIVED_HASH,
                methodType,
                ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_SYNTHETIC,
                code -> {
                    final var accumulator = 1 + evidenceCount;
                    final var temp = accumulator + 2;
                    var evidenceIndex = 0;
                    for (int caseIndex = 0; caseIndex < sum.cases().size(); caseIndex++) {
                        final var sumCase = sum.cases().get(caseIndex);
                        final var caseClass = ClassDesc.of(sum.generatedCaseName(sumCase));
                        final var nextCase = code.newLabel();
                        code.aload(0);
                        code.instanceOf(caseClass);
                        code.ifeq(nextCase);
                        code.ldc(caseIndex + 1);
                        code.invokestatic(
                                IntrinsicDescriptors.HASH_SUPPORT,
                                IntrinsicDescriptors.HASH_CASE_SEED,
                                IntrinsicDescriptors.hashCaseSeedType());
                        code.lstore(accumulator);
                        for (int payloadIndex = 0;
                                payloadIndex < sumCase.payloads().size();
                                payloadIndex++) {
                            final var payloadType =
                                    sumCase.payloads().get(payloadIndex).type();
                            final var payloadClass =
                                    TypeDescriptor.toJavaClassDesc(TypeSubstitution.erase(payloadType));
                            final var recursive = isRecursiveSumPayload(payloadType, appliedRoot);
                            code.lload(accumulator);
                            if (recursive) {
                                code.aload(0);
                                code.checkcast(caseClass);
                                code.invokevirtual(
                                        caseClass, "$zeron$payload$" + payloadIndex, MethodTypeDesc.of(payloadClass));
                                if (payloadType instanceof NullableDescriptor) {
                                    final var nonNull = code.newLabel();
                                    final var done = code.newLabel();
                                    code.astore(temp);
                                    code.aload(temp);
                                    code.ifnonnull(nonNull);
                                    code.lconst_0();
                                    code.goto_(done);
                                    code.labelBinding(nonNull);
                                    code.aload(temp);
                                    code.checkcast(root);
                                    for (int handleIndex = 0; handleIndex < evidenceCount; handleIndex++) {
                                        code.aload(1 + handleIndex);
                                    }
                                    code.invokestatic(root, IntrinsicDescriptors.DERIVED_HASH, methodType, true);
                                    code.labelBinding(done);
                                } else {
                                    code.checkcast(root);
                                    for (int handleIndex = 0; handleIndex < evidenceCount; handleIndex++) {
                                        code.aload(1 + handleIndex);
                                    }
                                    code.invokestatic(root, IntrinsicDescriptors.DERIVED_HASH, methodType, true);
                                }
                            } else {
                                code.aload(1 + evidenceIndex++);
                                code.aload(0);
                                code.checkcast(caseClass);
                                code.invokevirtual(
                                        caseClass, "$zeron$payload$" + payloadIndex, MethodTypeDesc.of(payloadClass));
                                code.invokevirtual(
                                        IntrinsicDescriptors.METHOD_HANDLE,
                                        "invoke",
                                        MethodTypeDesc.of(ConstantDescs.CD_long, payloadClass));
                            }
                            code.invokestatic(
                                    IntrinsicDescriptors.HASH_SUPPORT,
                                    IntrinsicDescriptors.HASH_COMBINE,
                                    IntrinsicDescriptors.hashCombineType());
                            code.lstore(accumulator);
                        }
                        code.lload(accumulator);
                        code.invokestatic(
                                IntrinsicDescriptors.HASH_SUPPORT,
                                IntrinsicDescriptors.HASH_FINALIZE,
                                IntrinsicDescriptors.hashFinalizeType());
                        code.lreturn();
                        code.labelBinding(nextCase);
                    }
                    code.lconst_0();
                    code.lreturn();
                });
    }

    private static boolean sameAppliedType(final TypeDescriptor left, final TypeDescriptor right) {
        final var normalizedLeft = left instanceof ReferenceDescriptor reference ? reference.baseType() : left;
        final var normalizedRight = right instanceof ReferenceDescriptor reference ? reference.baseType() : right;
        return normalizedLeft.equals(normalizedRight);
    }

    private static boolean isRecursiveSumPayload(final TypeDescriptor payloadType, final TypeDescriptor appliedRoot) {
        final var normalizedPayload =
                payloadType instanceof NullableDescriptor nullable ? nullable.baseType() : payloadType;
        return sameAppliedType(normalizedPayload, appliedRoot);
    }

    /// Emits a stateless effect as a marker interface plus a package-private implementation class.
    /// The interface is the effect's identity for handler dispatch; its static `new` constructs the
    /// implementation, and declared behavior lives in default methods.
    private static void generateStatelessEffect(CompilationContext context, final Stmt.ClassDecl declaration)
            throws IOException {
        final var className = declaration.name().lexeme();
        final var classDesc = ClassDesc.of(className);
        final var implementationName = className + "$$effect";
        final var implementationDesc = ClassDesc.of(implementationName);
        final var interfaceNames = new LinkedHashSet<String>(declaration.contractUses().stream()
                .map(contractUse -> contractUse.name().lexeme())
                .toList());
        interfaceNames.add("zeron.runtime.EffectValue");
        interfaceNames.addAll(context.resolution.effectMarkerInterfaces(className));
        interfaceNames.remove(className);
        final var classPath = outputPath(context, className);
        Files.createDirectories(classPath.getParent());
        final var previousHolder = context.currentHolderName;
        context.currentHolderName = className;
        context.classFile.buildTo(classPath.toAbsolutePath(), classDesc, builder -> {
            builder.withVersion(ClassFile.JAVA_25_VERSION, 0);
            builder.withFlags((declaration.isPublic() ? ClassFile.ACC_PUBLIC : 0)
                    | ClassFile.ACC_INTERFACE
                    | ClassFile.ACC_ABSTRACT);
            if (!interfaceNames.isEmpty()) {
                builder.withInterfaceSymbols(
                        interfaceNames.stream().map(ClassDesc::of).toList());
            }
            builder.withMethodBody(
                    "new", MethodTypeDesc.of(classDesc), ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, code -> {
                        code.new_(implementationDesc);
                        code.dup();
                        code.invokespecial(implementationDesc, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void));
                        code.areturn();
                    });
            for (final var method : declaration.methods()) {
                final var flags = (method.isPublic() ? ClassFile.ACC_PUBLIC : ClassFile.ACC_PRIVATE);
                final var loweredMethod =
                        UnitAbi.emitsVoidMethod(context, declaration, method, method.typeDescriptor());
                builder.withMethodBody(
                        context.resolution.receiverVariantJvmName(
                                declaration,
                                method.name().lexeme(),
                                method.typeDescriptor().receiverContext()),
                        loweredMethod
                                ? toJavaMethodDescriptor(method.typeDescriptor())
                                        .changeReturnType(ConstantDescs.CD_void)
                                : toJavaMethodDescriptor(method.typeDescriptor()),
                        flags,
                        code -> emitClassMethod(context, code, declaration, method, loweredMethod));
            }
            for (final var property : declaration.properties()) {
                emitPropertyMethods(context, builder, declaration, property, classDesc);
            }
            for (final var constructor : declaration.namedConstructors()) {
                final var factoryType = (FunctionDescriptor) TypeSubstitution.erase(constructor.typeDescriptor());
                final var flags =
                        (constructor.isPublic() ? ClassFile.ACC_PUBLIC : ClassFile.ACC_PRIVATE) | ClassFile.ACC_STATIC;
                builder.withMethodBody(
                        constructor.name().lexeme(),
                        toJavaMethodDescriptor(factoryType),
                        flags,
                        code -> emitNamedConstructor(context, code, constructor, List.of(), false, null));
            }
            LambdaSupportEmitter.emitOwnedLambdaSupport(context, builder, className);
        });
        context.currentHolderName = previousHolder;
        final var implementationPath = outputPath(context, implementationName);
        context.classFile.buildTo(implementationPath.toAbsolutePath(), implementationDesc, builder -> {
            builder.withVersion(ClassFile.JAVA_25_VERSION, 0);
            builder.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL | ClassFile.ACC_SUPER);
            builder.withInterfaceSymbols(List.of(classDesc));
            builder.withMethodBody("<init>", MethodTypeDesc.of(ConstantDescs.CD_void), ClassFile.ACC_PUBLIC, code -> {
                code.aload(0);
                code.invokespecial(ConstantDescs.CD_Object, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void));
                code.return_();
            });
        });
    }

    static final String EFFECT_DESCRIPTOR_FIELD = "$zeron$effectDescriptor";
    static final String EFFECT_DESCRIPTOR_ACCESSOR = "$zeron$effectDescriptor";

    static boolean isGenericEffect(final Stmt.ClassDecl declaration) {
        return declaration.isEffect() && !declaration.typeParameters().isEmpty();
    }

    private static void generateNominalClass(CompilationContext context, final Stmt.ClassDecl declaration)
            throws IOException {
        final var className = declaration.name().lexeme();
        if (declaration.isEffect()
                && declaration.typeParameters().isEmpty()
                && context.resolution.isStatelessEffect(className)) {
            generateStatelessEffect(context, declaration);
            return;
        }
        final var genericEffect = isGenericEffect(declaration);
        final var generatedSumCase = className.contains("$$sum$");
        final var product = productDeclaration(context, className);
        final var newtype = newtypeDeclaration(context, className);
        final var classDesc = ClassDesc.of(className);
        final var payloadParentName = declaration.isEffect() ? context.resolution.effectPayloadParent(className) : null;
        final var inheritedPayloadNames = payloadParentName == null
                ? Set.<String>of()
                : context.resolution.inheritedEffectPayloadNames(className);
        final var interfaceNames = new LinkedHashSet<String>(declaration.contractUses().stream()
                .map(contractUse -> contractUse.name().lexeme())
                .toList());
        if (declaration.isEffect()) {
            interfaceNames.add("zeron.runtime.EffectValue");
            interfaceNames.addAll(context.resolution.effectMarkerInterfaces(className));
        }
        final var interfaces = interfaceNames.stream().map(ClassDesc::of).toList();
        for (final var pattern : declaration.patterns()) {
            emitPatternResultClass(context, className, pattern);
        }
        final var classPath = outputPath(context, className);
        Files.createDirectories(classPath.getParent());
        final var previousHolder = context.currentHolderName;
        context.currentHolderName = className;
        context.classFile.buildTo(classPath.toAbsolutePath(), classDesc, builder -> {
            builder.withVersion(ClassFile.JAVA_25_VERSION, 0);
            builder.withFlags((declaration.isPublic() ? ClassFile.ACC_PUBLIC : 0)
                    | (declaration.isEffect() ? 0 : ClassFile.ACC_FINAL));
            if (payloadParentName != null) {
                builder.withSuperclass(ClassDesc.of(payloadParentName));
            }
            final var nestHost = newtype != null && newtype.validator() != null
                    ? newtypeNestHost(context, newtype)
                    : !context.lambdaPlan.lambdaImplementations().isEmpty()
                                    && isSamePackage(className, context.mainClassName)
                            ? context.mainClassName
                            : null;
            if (nestHost != null) {
                builder.with(NestHostAttribute.of(ClassDesc.of(nestHost)));
            }
            if (!interfaces.isEmpty()) builder.withInterfaceSymbols(interfaces);
            final var signature =
                    ClassSignatureEmitter.nominalSignature(declaration.typeParameters(), declaration.contractUses());
            if (signature != null) {
                builder.with(SignatureAttribute.of(builder.constantPool().utf8Entry(signature)));
            }
            for (final var component : declaration.dataComponents()) {
                builder.withField(
                        component.name().lexeme(),
                        TypeDescriptor.toJavaClassDesc(component.type()),
                        ClassFile.ACC_PRIVATE | ClassFile.ACC_FINAL);
            }
            for (final var field : declaration.fields()) {
                if (inheritedPayloadNames.contains(field.name().lexeme())) continue;
                builder.withField(
                        field.name().lexeme(), TypeDescriptor.toJavaClassDesc(field.type()), ClassFile.ACC_PRIVATE);
            }
            final var classEvidenceSlots = BytecodeEmitter.classEvidenceFields(context, declaration);
            for (final var evidenceSlot : classEvidenceSlots) {
                builder.withField(
                        evidenceSlot.fieldName(),
                        ClassDesc.of("java.lang.invoke.MethodHandle"),
                        ClassFile.ACC_PRIVATE | ClassFile.ACC_FINAL | ClassFile.ACC_SYNTHETIC);
            }
            if (genericEffect) {
                builder.withField(
                        EFFECT_DESCRIPTOR_FIELD,
                        RuntimeTypeDescriptorEmitter.DESCRIPTOR_CLASS,
                        ClassFile.ACC_PRIVATE | ClassFile.ACC_FINAL | ClassFile.ACC_SYNTHETIC);
                builder.withMethodBody(
                        EFFECT_DESCRIPTOR_ACCESSOR,
                        MethodTypeDesc.of(RuntimeTypeDescriptorEmitter.DESCRIPTOR_CLASS),
                        ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL | ClassFile.ACC_SYNTHETIC,
                        code -> {
                            code.aload(0);
                            code.getfield(
                                    classDesc, EFFECT_DESCRIPTOR_FIELD, RuntimeTypeDescriptorEmitter.DESCRIPTOR_CLASS);
                            code.areturn();
                        });
            }
            if (generatedSumCase && declaration.fields().isEmpty()) {
                builder.withField(
                        "$zeron$singleton",
                        classDesc,
                        ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_FINAL);
            }
            for (final var property : declaration.properties()) {
                if (inheritedPayloadNames.contains(property.name().lexeme())) continue;
                if (!property.isCustom()
                        && !declaration.isDataComponent(property.name().lexeme())) {
                    builder.withField(
                            Stmt.propertyBackingFieldName(property.name().lexeme()),
                            TypeDescriptor.toJavaClassDesc(property.type()),
                            ClassFile.ACC_PRIVATE | (product == null && newtype == null ? 0 : ClassFile.ACC_FINAL));
                }
            }
            if (!context.lambdaPlan.lambdaImplementations().isEmpty()
                    && !isSamePackage(className, context.mainClassName)) {
                emitCrossPackageLambdaAccessBridges(context, builder, declaration, classDesc);
            }
            final var constructorParameters = declaration.canonicalConstructorTypes().stream()
                    .map(type -> TypeDescriptor.toJavaClassDesc(TypeSubstitution.erase(type)))
                    .toList();
            final var constructorType = MethodTypeDesc.of(ConstantDescs.CD_void, constructorParameters);
            final var constructorFlags =
                    declaration.constructor().isPublic() ? ClassFile.ACC_PUBLIC : ClassFile.ACC_PRIVATE;
            final var hiddenConstructorType = BytecodeEmitter.withEffectDescriptorParameter(
                    BytecodeEmitter.withEvidenceParameters(constructorType, classEvidenceSlots.size()), genericEffect);
            builder.withMethodBody(
                    "<init>",
                    hiddenConstructorType,
                    constructorFlags,
                    code -> emitCanonicalConstructor(context, code, declaration, classDesc, classEvidenceSlots));
            if (className.equals(SyntheticNames.PROPERTY_REF_TYPE)) {
                emitPropertyReferenceFactory(builder, declaration, classDesc, constructorType);
            } else if (className.equals(SyntheticNames.PROPERTY_ID_TYPE)) {
                emitPropertyIdFactory(builder, classDesc, constructorType);
            } else if (className.equals(SyntheticNames.CALLABLE_ID_TYPE)) {
                emitCanonicalFactory(builder, classDesc, constructorType, SyntheticNames.CALLABLE_ID_FACTORY);
            } else if (className.equals(SyntheticNames.METHOD_REF_TYPE)) {
                emitCanonicalFactory(builder, classDesc, constructorType, SyntheticNames.METHOD_REF_FACTORY);
            } else if (className.equals(SyntheticNames.STATIC_METHOD_REF_TYPE)) {
                emitCanonicalFactory(builder, classDesc, constructorType, SyntheticNames.STATIC_METHOD_REF_FACTORY);
            } else if (className.equals(SyntheticNames.CONSTRUCTOR_REF_TYPE)) {
                emitCanonicalFactory(builder, classDesc, constructorType, SyntheticNames.CONSTRUCTOR_REF_FACTORY);
            }
            if (!classEvidenceSlots.isEmpty()) {
                builder.withMethodBody(
                        "<init>",
                        BytecodeEmitter.withEffectDescriptorParameter(constructorType, genericEffect),
                        constructorFlags,
                        BytecodeEmitter::emitEvidenceUnavailable);
            }
            if (generatedSumCase && declaration.fields().isEmpty()) {
                builder.withMethodBody(
                        "<clinit>", MethodTypeDesc.of(ConstantDescs.CD_void), ClassFile.ACC_STATIC, code -> {
                            code.new_(classDesc);
                            code.dup();
                            code.invokespecial(classDesc, "<init>", constructorType);
                            code.putstatic(classDesc, "$zeron$singleton", classDesc);
                            code.return_();
                        });
            }
            if (generatedSumCase) {
                for (int index = 0; index < declaration.fields().size(); index++) {
                    final var field = declaration.fields().get(index);
                    final var fieldType = TypeSubstitution.erase(field.type());
                    final var getterName = "$zeron$payload$" + index;
                    builder.withMethodBody(
                            getterName,
                            MethodTypeDesc.of(TypeDescriptor.toJavaClassDesc(fieldType)),
                            ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL,
                            code -> {
                                code.aload(0);
                                code.getfield(
                                        classDesc, field.name().lexeme(), TypeDescriptor.toJavaClassDesc(fieldType));
                                code.return_(TypeKind.fromDescriptor(TypeDescriptor.toJavaClassDesc(fieldType)
                                        .descriptorString()));
                            });
                }
            }
            for (final var method : declaration.methods()) {
                final var flags = method.isPublic() ? ClassFile.ACC_PUBLIC : ClassFile.ACC_PRIVATE;
                final var methodJvmName = context.resolution.receiverVariantJvmName(
                        declaration,
                        method.name().lexeme(),
                        method.typeDescriptor().receiverContext());
                final var witnessSlots = BytecodeEmitter.witnessSlots(context, method.typeDescriptor());
                final var reifiedSlots = BytecodeEmitter.reifiedSlots(method.typeDescriptor());
                final var loweredMethod =
                        UnitAbi.emitsVoidMethod(context, declaration, method, method.typeDescriptor());
                final var methodDescriptor = loweredMethod
                        ? BytecodeEmitter.withHiddenParameters(
                                        toJavaMethodDescriptor(method.typeDescriptor()),
                                        witnessSlots.size(),
                                        reifiedSlots.size())
                                .changeReturnType(ConstantDescs.CD_void)
                        : BytecodeEmitter.withHiddenParameters(
                                toJavaMethodDescriptor(method.typeDescriptor()),
                                witnessSlots.size(),
                                reifiedSlots.size());
                builder.withMethod(methodJvmName, methodDescriptor, flags, methodBuilder -> {
                    final var methodSignature = ClassSignatureEmitter.methodSignature(method.typeDescriptor());
                    if (methodSignature != null && witnessSlots.isEmpty() && reifiedSlots.isEmpty()) {
                        methodBuilder.with(SignatureAttribute.of(
                                methodBuilder.constantPool().utf8Entry(methodSignature)));
                    }
                    methodBuilder.withCode(code -> emitClassMethod(context, code, declaration, method, loweredMethod));
                });
                if (!witnessSlots.isEmpty() || !reifiedSlots.isEmpty()) {
                    final var bridgeType = (FunctionDescriptor) TypeSubstitution.erase(method.typeDescriptor());
                    builder.withMethod(
                            methodJvmName,
                            toJavaMethodDescriptor(bridgeType),
                            flags | ClassFile.ACC_SYNTHETIC,
                            methodBuilder -> {
                                final var methodSignature =
                                        ClassSignatureEmitter.methodSignature(method.typeDescriptor());
                                if (methodSignature != null) {
                                    methodBuilder.with(SignatureAttribute.of(
                                            methodBuilder.constantPool().utf8Entry(methodSignature)));
                                }
                                methodBuilder.withCode(BytecodeEmitter::emitEvidenceUnavailable);
                            });
                }
                emitClassDefaultArgumentWrappers(
                        context, builder, declaration, classDesc, method, flags, loweredMethod, methodJvmName);
            }
            for (final var function : declaration.staticFunctions()) {
                final var witnessSlots = BytecodeEmitter.witnessSlots(context, function.typeDescriptor());
                final var reifiedSlots = BytecodeEmitter.reifiedSlots(function.typeDescriptor());
                final var loweredFunction = UnitAbi.emitsVoidResult(function, function.typeDescriptor());
                final var rawFunctionDescriptor = BytecodeEmitter.withHiddenParameters(
                        toJavaMethodDescriptor(function.typeDescriptor()), witnessSlots.size(), reifiedSlots.size());
                final var functionDescriptor = loweredFunction
                        ? rawFunctionDescriptor.changeReturnType(ConstantDescs.CD_void)
                        : rawFunctionDescriptor;
                final var flags =
                        (function.isPublic() ? ClassFile.ACC_PUBLIC : ClassFile.ACC_PRIVATE) | ClassFile.ACC_STATIC;
                builder.withMethod(function.name().lexeme(), functionDescriptor, flags, methodBuilder -> {
                    final var functionSignature = ClassSignatureEmitter.methodSignature(function.typeDescriptor());
                    if (functionSignature != null && witnessSlots.isEmpty() && reifiedSlots.isEmpty()) {
                        methodBuilder.with(SignatureAttribute.of(
                                methodBuilder.constantPool().utf8Entry(functionSignature)));
                    }
                    methodBuilder.withCode(code -> emitClassStaticFunction(context, code, function, loweredFunction));
                });
            }
            for (final var pattern : declaration.patterns()) {
                emitClassPattern(context, builder, declaration, pattern);
            }
            for (final var property : declaration.properties()) {
                if (inheritedPayloadNames.contains(property.name().lexeme())) continue;
                emitPropertyMethods(context, builder, declaration, property, classDesc);
            }
            if (product != null) {
                emitProductEqualityMethod(builder, product);
                if (derives(product.derivedContracts(), "Hashable")) {
                    emitProductHashMethod(builder, product);
                }
                SerializationEmitter.emitIfRequested(context, builder, product);
            } else {
                final var sourceDeclaration = sourceTypeDeclaration(context, className);
                final var derivesEq = sourceDeclaration != null
                        && (sourceDeclaration instanceof Stmt.ClassDecl classDeclaration && classDeclaration.dataClass()
                                || derives(derivedContracts(sourceDeclaration), "Eq"));
                if (derivesEq) {
                    emitClassEqualityMethod(builder, declaration);
                } else {
                    emitContainerEqualityMethod(builder, declaration);
                }
                if (sourceDeclaration != null && derives(derivedContracts(sourceDeclaration), "Hashable")) {
                    emitClassHashMethod(builder, declaration);
                }
                SerializationEmitter.emitIfRequested(context, builder, sourceDeclaration);
            }

            for (final var constructor : declaration.namedConstructors()) {
                final var factoryType = (FunctionDescriptor) TypeSubstitution.erase(constructor.typeDescriptor());
                final var evidenceType = BytecodeEmitter.withEffectDescriptorParameter(
                        BytecodeEmitter.withEvidenceParameters(
                                toJavaMethodDescriptor(factoryType), classEvidenceSlots.size()),
                        genericEffect);
                final var flags =
                        (constructor.isPublic() ? ClassFile.ACC_PUBLIC : ClassFile.ACC_PRIVATE) | ClassFile.ACC_STATIC;
                builder.withMethodBody(
                        constructor.name().lexeme(),
                        evidenceType,
                        flags,
                        code -> emitNamedConstructor(
                                context,
                                code,
                                constructor,
                                classEvidenceSlots,
                                genericEffect,
                                genericEffect ? className : null));
                if (!classEvidenceSlots.isEmpty()) {
                    builder.withMethodBody(
                            constructor.name().lexeme(),
                            BytecodeEmitter.withEffectDescriptorParameter(
                                    toJavaMethodDescriptor(factoryType), genericEffect),
                            flags,
                            BytecodeEmitter::emitEvidenceUnavailable);
                }
            }

            for (final var witness : declaration.higherKindedImplementations()) {
                for (final var method : witness.methods()) {
                    DeclarationEmitter.generateClassHktImplementationHelper(context, builder, method.implementation());
                }
            }

            final var generatedBridges = new HashSet<String>();
            for (final var applied : ContractComposition.forClass(context.resolution.contracts(), declaration)) {
                final var contractUse = applied.use();
                final var contract = applied.declaration();
                for (final var evidenceSlot : BytecodeEmitter.evidenceFields(
                        context,
                        contract.typeParameters(),
                        "contract",
                        contract.name().lexeme())) {
                    builder.withMethodBody(
                            evidenceSlot.fieldName(),
                            MethodTypeDesc.of(ClassDesc.of("java.lang.invoke.MethodHandle")),
                            ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL | ClassFile.ACC_SYNTHETIC,
                            code -> {
                                code.aload(0);
                                code.getfield(
                                        classDesc,
                                        evidenceSlot.fieldName(),
                                        ClassDesc.of("java.lang.invoke.MethodHandle"));
                                code.areturn();
                            });
                }
                for (final var required : contract.methods()) {
                    final var implementation = context.resolution.implementationFor(declaration, contractUse, required);
                    final var defaultMethod = implementation == null
                            ? context.resolution.defaultMethodFor(declaration, contractUse, required)
                            : null;
                    final var requiredJvmName = context.resolution.receiverVariantJvmName(
                            contract,
                            required.name().lexeme(),
                            required.typeDescriptor().receiverContext());
                    final var erasedContractMethod =
                            (FunctionDescriptor) TypeSubstitution.erase(required.typeDescriptor());
                    final var contractLowered = UnitAbi.emitsVoidContractMethod(required);
                    final var bridgeDescriptor = contractLowered
                            ? toJavaMethodDescriptor(erasedContractMethod).changeReturnType(ConstantDescs.CD_void)
                            : toJavaMethodDescriptor(erasedContractMethod);
                    if (implementation == null && defaultMethod == null) {
                        if (context.resolution.isReceiverContextFamily(
                                contract, required.name().lexeme())) {
                            final var placeholderKey = requiredJvmName + bridgeDescriptor.descriptorString();
                            if (generatedBridges.add(placeholderKey)) {
                                builder.withMethodBody(
                                        requiredJvmName,
                                        bridgeDescriptor,
                                        ClassFile.ACC_PUBLIC | ClassFile.ACC_SYNTHETIC,
                                        BytecodeEmitter::emitEvidenceUnavailable);
                            }
                        }
                        continue;
                    }
                    final var implementationLowered = implementation != null
                            ? UnitAbi.emitsVoidMethod(
                                    context, declaration, implementation, implementation.typeDescriptor())
                            : UnitAbi.emitsVoidContractMethod(defaultMethod.method());
                    final var implementationDescriptor = implementation != null
                            ? (implementationLowered
                                    ? toJavaMethodDescriptor(implementation.typeDescriptor())
                                            .changeReturnType(ConstantDescs.CD_void)
                                    : toJavaMethodDescriptor(implementation.typeDescriptor()))
                            : (implementationLowered
                                    ? toJavaMethodDescriptor(
                                                    defaultMethod.method().typeDescriptor())
                                            .changeReturnType(ConstantDescs.CD_void)
                                    : toJavaMethodDescriptor(
                                            defaultMethod.method().typeDescriptor()));
                    final var bridgeKey = requiredJvmName + bridgeDescriptor.descriptorString();
                    if (bridgeDescriptor.equals(implementationDescriptor) || !generatedBridges.add(bridgeKey)) continue;
                    builder.withMethodBody(
                            requiredJvmName,
                            bridgeDescriptor,
                            ClassFile.ACC_PUBLIC | ClassFile.ACC_BRIDGE | ClassFile.ACC_SYNTHETIC,
                            implementation != null
                                    ? code -> emitContractBridge(
                                            context, code, classDesc, declaration, required, implementation)
                                    : code -> emitContractDefaultBridge(context, code, defaultMethod, required));
                }
                for (final var required : contract.properties()) {
                    final var implementation = declaration.properties().stream()
                            .filter(property -> property.name()
                                    .lexeme()
                                    .equals(required.name().lexeme()))
                            .findFirst()
                            .orElseThrow();
                    emitPropertyContractBridge(
                            context, builder, classDesc, declaration, required, implementation, generatedBridges);
                }
            }
            LambdaSupportEmitter.emitOwnedLambdaSupport(context, builder, className);
        });
        context.currentHolderName = previousHolder;
    }

    /// Emits the compiler-only factory that constructs a `PropertyRef`. The member name contains
    /// `$`, which a Zeron identifier cannot contain, so source programs cannot call it.
    private static void emitPropertyReferenceFactory(
            final ClassBuilder builder,
            final Stmt.ClassDecl declaration,
            final ClassDesc classDesc,
            final MethodTypeDesc constructorType) {
        final var readerType = declaration.properties().stream()
                .filter(property -> property.name().lexeme().equals("reader"))
                .findFirst()
                .map(property -> TypeDescriptor.toJavaClassDesc(TypeSubstitution.erase(property.type())))
                .orElse(ConstantDescs.CD_Object);
        final var writerType = declaration.properties().stream()
                .filter(property -> property.name().lexeme().equals("writer"))
                .findFirst()
                .map(property -> TypeDescriptor.toJavaClassDesc(TypeSubstitution.erase(property.type())))
                .orElse(ConstantDescs.CD_Object);
        builder.withMethodBody(
                SyntheticNames.PROPERTY_REF_FACTORY,
                MethodTypeDesc.of(
                        classDesc,
                        readerType,
                        ConstantDescs.CD_String,
                        ConstantDescs.CD_String,
                        ClassDesc.of(SyntheticNames.PROPERTY_ID_TYPE),
                        writerType),
                ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_SYNTHETIC,
                code -> {
                    code.new_(classDesc);
                    code.dup();
                    code.aload(0);
                    code.aload(1);
                    code.aload(2);
                    code.aload(3);
                    code.aload(4);
                    code.invokespecial(classDesc, "<init>", constructorType);
                    code.areturn();
                });
    }

    /// Emits a compiler-only factory whose parameters mirror the canonical constructor. Used by
    /// callable references and their identity wrappers.
    private static void emitCanonicalFactory(
            final ClassBuilder builder,
            final ClassDesc classDesc,
            final MethodTypeDesc constructorType,
            final String factoryName) {
        final var parameters = constructorType.parameterList();
        builder.withMethodBody(
                factoryName,
                MethodTypeDesc.of(classDesc, parameters),
                ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_SYNTHETIC,
                code -> {
                    code.new_(classDesc);
                    code.dup();
                    for (int index = 0; index < parameters.size(); index++) {
                        code.aload(index);
                    }
                    code.invokespecial(classDesc, "<init>", constructorType);
                    code.areturn();
                });
    }

    /// Emits the compiler-only factory that constructs a `PropertyId`.
    private static void emitPropertyIdFactory(
            final ClassBuilder builder, final ClassDesc classDesc, final MethodTypeDesc constructorType) {
        builder.withMethodBody(
                SyntheticNames.PROPERTY_ID_FACTORY,
                MethodTypeDesc.of(classDesc, ConstantDescs.CD_String, ConstantDescs.CD_String),
                ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_SYNTHETIC,
                code -> {
                    code.new_(classDesc);
                    code.dup();
                    code.aload(0);
                    code.aload(1);
                    code.invokespecial(classDesc, "<init>", constructorType);
                    code.areturn();
                });
    }

    private static Stmt.ProductDecl productDeclaration(final CompilationContext context, final String className) {
        return context.compilationUnits.stream()
                .flatMap(unit -> NamespaceMembers.flatten(unit.declarations()).stream())
                .map(NamespaceMembers.Member::declaration)
                .filter(Stmt.ProductDecl.class::isInstance)
                .map(Stmt.ProductDecl.class::cast)
                .filter(product -> product.name().lexeme().equals(className))
                .findFirst()
                .orElse(null);
    }

    private static Stmt.NewtypeDecl newtypeDeclaration(final CompilationContext context, final String className) {
        return context.compilationUnits.stream()
                .flatMap(unit -> NamespaceMembers.flatten(unit.declarations()).stream())
                .map(NamespaceMembers.Member::declaration)
                .filter(Stmt.NewtypeDecl.class::isInstance)
                .map(Stmt.NewtypeDecl.class::cast)
                .filter(newtype -> newtype.name().lexeme().equals(className))
                .findFirst()
                .orElse(null);
    }

    private static String newtypeNestHost(final CompilationContext context, final Stmt.NewtypeDecl newtype) {
        for (final var unit : context.compilationUnits) {
            if (NamespaceMembers.flatten(unit.declarations()).stream()
                    .map(NamespaceMembers.Member::declaration)
                    .anyMatch(declaration -> declaration == newtype)) {
                final var namespaceName = newtype.name()
                        .lexeme()
                        .substring(newtype.name().lexeme().lastIndexOf('.') + 1);
                return CompilationMetadata.namespaceOwner(unit.packageName(), namespaceName);
            }
        }
        throw new IllegalStateException("Newtype declaration has no compilation unit.");
    }

    private static void emitProductEqualityMethod(final ClassBuilder builder, final Stmt.ProductDecl product) {
        final var owner = ClassDesc.of(product.name().lexeme());
        final var appliedProduct = product.typeParameters().isEmpty()
                ? (TypeDescriptor) TypeDescriptor.ofName(product.name().lexeme())
                : TypeDescriptor.genericOf(
                        TypeDescriptor.ofName(product.name().lexeme()),
                        product.typeParameters().stream()
                                .map(parameter -> (TypeDescriptor) parameter)
                                .toList());
        final var evidenceCount = product.components().stream()
                .filter(component -> !isRecursiveProductComponent(component.type(), appliedProduct))
                .count();
        final var parameters = new ArrayList<ClassDesc>();
        parameters.add(owner);
        parameters.add(owner);
        for (long index = 0; index < evidenceCount; index++) {
            parameters.add(ClassDesc.of("java.lang.invoke.MethodHandle"));
        }
        final var methodType = MethodTypeDesc.of(ConstantDescs.CD_boolean, parameters);
        builder.withMethodBody(
                IntrinsicDescriptors.DERIVED_EQ,
                methodType,
                ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_SYNTHETIC,
                code -> {
                    final var unequal = code.newLabel();
                    var evidenceIndex = 0;
                    for (final var component : product.components()) {
                        final var componentType = component.type();
                        final var componentClass =
                                TypeDescriptor.toJavaClassDesc(TypeSubstitution.erase(componentType));
                        final var recursive = isRecursiveProductComponent(componentType, appliedProduct);
                        if (recursive) {
                            final var leftSlot = 2 + (int) evidenceCount;
                            final var rightSlot = leftSlot + 1;
                            final var getterName =
                                    Stmt.propertyGetterName(component.name().lexeme());
                            final var getterType = MethodTypeDesc.of(componentClass);
                            final var compared = componentType instanceof NullableDescriptor ? code.newLabel() : null;
                            if (componentType instanceof NullableDescriptor) {
                                final var checkRight = code.newLabel();
                                code.aload(0);
                                code.invokevirtual(owner, getterName, getterType);
                                code.astore(leftSlot);
                                code.aload(1);
                                code.invokevirtual(owner, getterName, getterType);
                                code.astore(rightSlot);
                                code.aload(leftSlot);
                                code.ifnonnull(checkRight);
                                code.aload(rightSlot);
                                code.ifnonnull(unequal);
                                code.goto_(compared);
                                code.labelBinding(checkRight);
                                code.aload(rightSlot);
                                code.ifnull(unequal);
                                code.aload(leftSlot);
                                code.checkcast(owner);
                                code.aload(rightSlot);
                                code.checkcast(owner);
                            } else {
                                code.aload(0);
                                code.invokevirtual(owner, getterName, getterType);
                                code.checkcast(owner);
                                code.aload(1);
                                code.invokevirtual(owner, getterName, getterType);
                                code.checkcast(owner);
                            }
                            for (int handleIndex = 0; handleIndex < evidenceCount; handleIndex++) {
                                code.aload(2 + handleIndex);
                            }
                            code.invokestatic(owner, IntrinsicDescriptors.DERIVED_EQ, methodType);
                            if (compared != null) {
                                code.ifeq(unequal);
                                code.labelBinding(compared);
                            } else {
                                code.ifeq(unequal);
                            }
                        } else {
                            final var handleType =
                                    MethodTypeDesc.of(ConstantDescs.CD_boolean, componentClass, componentClass);
                            code.aload(2 + evidenceIndex++);
                            code.aload(0);
                            code.invokevirtual(
                                    owner,
                                    Stmt.propertyGetterName(component.name().lexeme()),
                                    MethodTypeDesc.of(componentClass));
                            code.aload(1);
                            code.invokevirtual(
                                    owner,
                                    Stmt.propertyGetterName(component.name().lexeme()),
                                    MethodTypeDesc.of(componentClass));
                            code.invokevirtual(ClassDesc.of("java.lang.invoke.MethodHandle"), "invoke", handleType);
                            code.ifeq(unequal);
                        }
                    }
                    code.iconst_1();
                    code.ireturn();
                    code.labelBinding(unequal);
                    code.iconst_0();
                    code.ireturn();
                });
    }

    private static void emitProductHashMethod(final ClassBuilder builder, final Stmt.ProductDecl product) {
        final var owner = ClassDesc.of(product.name().lexeme());
        final var appliedProduct = appliedType(product.name().lexeme(), product.typeParameters());
        final var components = product.components().stream()
                .filter(component -> !isRecursiveProductComponent(component.type(), appliedProduct))
                .toList();
        final var methodType = IntrinsicDescriptors.derivedHashType(owner, components.size());
        builder.withMethodBody(
                IntrinsicDescriptors.DERIVED_HASH,
                methodType,
                ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_SYNTHETIC,
                code -> {
                    final var accumulator = 1 + components.size();
                    final var temp = accumulator + 2;
                    code.lconst_1();
                    code.lstore(accumulator);
                    var handleIndex = 0;
                    for (final var component : product.components()) {
                        final var componentType = component.type();
                        code.lload(accumulator);
                        if (isRecursiveProductComponent(componentType, appliedProduct)) {
                            emitRecursiveHash(
                                    code,
                                    owner,
                                    appliedProduct,
                                    componentType,
                                    Stmt.propertyGetterName(component.name().lexeme()),
                                    true,
                                    componentType instanceof NullableDescriptor,
                                    components.size(),
                                    0,
                                    temp);
                        } else {
                            final var componentClass =
                                    TypeDescriptor.toJavaClassDesc(TypeSubstitution.erase(componentType));
                            code.aload(1 + handleIndex++);
                            code.aload(0);
                            code.invokevirtual(
                                    owner,
                                    Stmt.propertyGetterName(component.name().lexeme()),
                                    MethodTypeDesc.of(componentClass));
                            code.invokevirtual(
                                    IntrinsicDescriptors.METHOD_HANDLE,
                                    "invoke",
                                    MethodTypeDesc.of(ConstantDescs.CD_long, componentClass));
                        }
                        code.invokestatic(
                                IntrinsicDescriptors.HASH_SUPPORT,
                                IntrinsicDescriptors.HASH_COMBINE,
                                IntrinsicDescriptors.hashCombineType());
                        code.lstore(accumulator);
                    }
                    code.lload(accumulator);
                    code.invokestatic(
                            IntrinsicDescriptors.HASH_SUPPORT,
                            IntrinsicDescriptors.HASH_FINALIZE,
                            IntrinsicDescriptors.hashFinalizeType());
                    code.lreturn();
                });
    }

    private record StoredComponent(String name, TypeDescriptor type, boolean property) {}

    /// ZEP-0224: an admitted scoped container gets an element-wise equality helper next to the
    /// ordinary members. Only stored `T` and `Array<T>` components carry the container's elements;
    /// the helper compares those in declaration order through the element `Eq<T>` evidence.
    private static void emitContainerEqualityMethod(final ClassBuilder builder, final Stmt.ClassDecl declaration) {
        final var element = declaration.typeParameters().stream()
                .filter(parameter -> parameter.admitsScopedArguments())
                .findFirst()
                .orElse(null);
        if (element == null) return;
        final var owner = ClassDesc.of(declaration.name().lexeme());
        final var elementComponents = storedComponents(declaration).stream()
                .filter(component -> component.type().equals(element)
                        || component.type() instanceof ArrayDescriptor array
                                && array.elementType().equals(element))
                .toList();
        if (elementComponents.isEmpty()) return;
        final var methodHandle = ClassDesc.of("java.lang.invoke.MethodHandle");
        final var methodType = MethodTypeDesc.of(ConstantDescs.CD_boolean, owner, owner, methodHandle);
        builder.withMethodBody(
                IntrinsicDescriptors.DERIVED_EQ,
                methodType,
                ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_SYNTHETIC,
                code -> {
                    final var unequal = code.newLabel();
                    final var leftArray = 3;
                    final var rightArray = 4;
                    final var index = 5;
                    for (final var component : elementComponents) {
                        if (component.type().equals(element)) {
                            final var componentClass = TypeDescriptor.toJavaClassDesc(TypeSubstitution.erase(element));
                            code.aload(2);
                            code.aload(0);
                            emitLoadStoredComponent(code, owner, component, componentClass);
                            code.aload(1);
                            emitLoadStoredComponent(code, owner, component, componentClass);
                            code.invokevirtual(
                                    methodHandle,
                                    "invoke",
                                    MethodTypeDesc.of(ConstantDescs.CD_boolean, componentClass, componentClass));
                            code.ifeq(unequal);
                        } else {
                            final var arrayClass =
                                    TypeDescriptor.toJavaClassDesc(TypeSubstitution.erase(component.type()));
                            code.aload(0);
                            emitLoadStoredComponent(code, owner, component, arrayClass);
                            code.astore(leftArray);
                            code.aload(1);
                            emitLoadStoredComponent(code, owner, component, arrayClass);
                            code.astore(rightArray);
                            code.aload(leftArray);
                            code.arraylength();
                            code.aload(rightArray);
                            code.arraylength();
                            code.if_icmpne(unequal);
                            code.iconst_0();
                            code.istore(index);
                            final var loop = code.newLabel();
                            final var done = code.newLabel();
                            code.labelBinding(loop);
                            code.iload(index);
                            code.aload(leftArray);
                            code.arraylength();
                            code.if_icmpge(done);
                            code.aload(2);
                            code.aload(leftArray);
                            code.iload(index);
                            code.aaload();
                            code.aload(rightArray);
                            code.iload(index);
                            code.aaload();
                            code.invokevirtual(
                                    methodHandle,
                                    "invoke",
                                    MethodTypeDesc.of(
                                            ConstantDescs.CD_boolean,
                                            ConstantDescs.CD_Object,
                                            ConstantDescs.CD_Object));
                            code.ifeq(unequal);
                            code.iinc(index, 1);
                            code.goto_(loop);
                            code.labelBinding(done);
                        }
                    }
                    code.iconst_1();
                    code.ireturn();
                    code.labelBinding(unequal);
                    code.iconst_0();
                    code.ireturn();
                });
    }

    private static void emitClassEqualityMethod(final ClassBuilder builder, final Stmt.ClassDecl declaration) {
        final var owner = ClassDesc.of(declaration.name().lexeme());
        final var appliedType = appliedType(declaration.name().lexeme(), declaration.typeParameters());
        final var components = storedComponents(declaration);
        final var evidenceCount = components.stream()
                .filter(component -> !isRecursiveProductComponent(component.type(), appliedType))
                .count();
        final var parameters = new ArrayList<ClassDesc>();
        parameters.add(owner);
        parameters.add(owner);
        for (long index = 0; index < evidenceCount; index++) {
            parameters.add(ClassDesc.of("java.lang.invoke.MethodHandle"));
        }
        final var methodType = MethodTypeDesc.of(ConstantDescs.CD_boolean, parameters);
        builder.withMethodBody(
                IntrinsicDescriptors.DERIVED_EQ,
                methodType,
                ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_SYNTHETIC,
                code -> {
                    final var unequal = code.newLabel();
                    var evidenceIndex = 0;
                    for (final var component : components) {
                        final var componentType = component.type();
                        final var componentClass =
                                TypeDescriptor.toJavaClassDesc(TypeSubstitution.erase(componentType));
                        if (isRecursiveProductComponent(componentType, appliedType)) {
                            emitRecursiveEquality(
                                    code,
                                    owner,
                                    componentType,
                                    component.name(),
                                    component.property(),
                                    componentType instanceof NullableDescriptor,
                                    (int) evidenceCount,
                                    unequal);
                        } else {
                            final var handleType =
                                    MethodTypeDesc.of(ConstantDescs.CD_boolean, componentClass, componentClass);
                            code.aload(2 + evidenceIndex++);
                            code.aload(0);
                            emitLoadStoredComponent(code, owner, component, componentClass);
                            code.aload(1);
                            emitLoadStoredComponent(code, owner, component, componentClass);
                            code.invokevirtual(ClassDesc.of("java.lang.invoke.MethodHandle"), "invoke", handleType);
                            code.ifeq(unequal);
                        }
                    }
                    code.iconst_1();
                    code.ireturn();
                    code.labelBinding(unequal);
                    code.iconst_0();
                    code.ireturn();
                });
    }

    private static void emitClassHashMethod(final ClassBuilder builder, final Stmt.ClassDecl declaration) {
        final var owner = ClassDesc.of(declaration.name().lexeme());
        final var appliedType = appliedType(declaration.name().lexeme(), declaration.typeParameters());
        final var components = storedComponents(declaration);
        final var evidenceCount = (int) components.stream()
                .filter(component -> !isRecursiveProductComponent(component.type(), appliedType))
                .count();
        final var methodType = IntrinsicDescriptors.derivedHashType(owner, evidenceCount);
        builder.withMethodBody(
                IntrinsicDescriptors.DERIVED_HASH,
                methodType,
                ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_SYNTHETIC,
                code -> {
                    final var accumulator = 1 + evidenceCount;
                    final var temp = accumulator + 2;
                    code.lconst_1();
                    code.lstore(accumulator);
                    var handleIndex = 0;
                    for (final var component : components) {
                        final var componentType = component.type();
                        code.lload(accumulator);
                        if (isRecursiveProductComponent(componentType, appliedType)) {
                            emitRecursiveHash(
                                    code,
                                    owner,
                                    appliedType,
                                    componentType,
                                    component.name(),
                                    component.property(),
                                    componentType instanceof NullableDescriptor,
                                    evidenceCount,
                                    0,
                                    temp);
                        } else {
                            final var componentClass =
                                    TypeDescriptor.toJavaClassDesc(TypeSubstitution.erase(componentType));
                            code.aload(1 + handleIndex++);
                            code.aload(0);
                            emitLoadStoredComponent(code, owner, component, componentClass);
                            code.invokevirtual(
                                    IntrinsicDescriptors.METHOD_HANDLE,
                                    "invoke",
                                    MethodTypeDesc.of(ConstantDescs.CD_long, componentClass));
                        }
                        code.invokestatic(
                                IntrinsicDescriptors.HASH_SUPPORT,
                                IntrinsicDescriptors.HASH_COMBINE,
                                IntrinsicDescriptors.hashCombineType());
                        code.lstore(accumulator);
                    }
                    code.lload(accumulator);
                    code.invokestatic(
                            IntrinsicDescriptors.HASH_SUPPORT,
                            IntrinsicDescriptors.HASH_FINALIZE,
                            IntrinsicDescriptors.hashFinalizeType());
                    code.lreturn();
                });
    }

    private static void emitRecursiveEquality(
            final CodeBuilder code,
            final ClassDesc owner,
            final TypeDescriptor componentType,
            final String componentName,
            final boolean property,
            final boolean nullable,
            final int evidenceCount,
            final Label unequal) {
        final var componentClass = TypeDescriptor.toJavaClassDesc(TypeSubstitution.erase(componentType));
        final var leftSlot = 2 + evidenceCount;
        final var rightSlot = leftSlot + 1;
        final var compared = nullable ? code.newLabel() : null;
        if (nullable) {
            final var checkRight = code.newLabel();
            code.aload(0);
            emitGetStoredComponent(code, owner, componentName, property, componentClass);
            code.astore(leftSlot);
            code.aload(1);
            emitGetStoredComponent(code, owner, componentName, property, componentClass);
            code.astore(rightSlot);
            code.aload(leftSlot);
            code.ifnonnull(checkRight);
            code.aload(rightSlot);
            code.ifnonnull(unequal);
            code.goto_(compared);
            code.labelBinding(checkRight);
            code.aload(rightSlot);
            code.ifnull(unequal);
            code.aload(leftSlot);
            code.checkcast(owner);
            code.aload(rightSlot);
            code.checkcast(owner);
        } else {
            code.aload(0);
            emitGetStoredComponent(code, owner, componentName, property, componentClass);
            code.checkcast(owner);
            code.aload(1);
            emitGetStoredComponent(code, owner, componentName, property, componentClass);
            code.checkcast(owner);
        }
        final var recursiveParameters = new ArrayList<ClassDesc>(List.of(owner, owner));
        for (int index = 0; index < evidenceCount; index++) {
            recursiveParameters.add(ClassDesc.of("java.lang.invoke.MethodHandle"));
        }
        final var recursiveType =
                MethodTypeDesc.of(ConstantDescs.CD_boolean, recursiveParameters.toArray(ClassDesc[]::new));
        for (int index = 0; index < evidenceCount; index++) code.aload(2 + index);
        code.invokestatic(owner, IntrinsicDescriptors.DERIVED_EQ, recursiveType);
        if (compared != null) {
            code.ifeq(unequal);
            code.labelBinding(compared);
        } else {
            code.ifeq(unequal);
        }
    }

    private static void emitRecursiveHash(
            final CodeBuilder code,
            final ClassDesc owner,
            final TypeDescriptor appliedType,
            final TypeDescriptor componentType,
            final String componentName,
            final boolean property,
            final boolean nullable,
            final int evidenceCount,
            final int receiverSlot,
            final int tempSlot) {
        final var componentClass = TypeDescriptor.toJavaClassDesc(TypeSubstitution.erase(componentType));
        final var hashType = IntrinsicDescriptors.derivedHashType(owner, evidenceCount);
        if (nullable) {
            final var nonNull = code.newLabel();
            final var done = code.newLabel();
            code.aload(receiverSlot);
            emitGetStoredComponent(code, owner, componentName, property, componentClass);
            code.astore(tempSlot);
            code.aload(tempSlot);
            code.ifnonnull(nonNull);
            code.lconst_0();
            code.goto_(done);
            code.labelBinding(nonNull);
            code.aload(tempSlot);
            code.checkcast(owner);
            for (int index = 0; index < evidenceCount; index++) code.aload(1 + index);
            code.invokestatic(owner, IntrinsicDescriptors.DERIVED_HASH, hashType);
            code.labelBinding(done);
        } else {
            code.aload(receiverSlot);
            emitGetStoredComponent(code, owner, componentName, property, componentClass);
            code.checkcast(owner);
            for (int index = 0; index < evidenceCount; index++) code.aload(1 + index);
            code.invokestatic(owner, IntrinsicDescriptors.DERIVED_HASH, hashType);
        }
    }

    private static void emitLoadStoredComponent(
            final CodeBuilder code,
            final ClassDesc owner,
            final StoredComponent component,
            final ClassDesc componentClass) {
        emitGetStoredComponent(code, owner, component.name(), component.property(), componentClass);
    }

    private static void emitGetStoredComponent(
            final CodeBuilder code,
            final ClassDesc owner,
            final String componentName,
            final boolean property,
            final ClassDesc componentClass) {
        final var fieldName = property ? Stmt.propertyBackingFieldName(componentName) : componentName;
        code.getfield(owner, fieldName, componentClass);
    }

    private static List<StoredComponent> storedComponents(final Stmt.ClassDecl declaration) {
        if (declaration.dataClass()) {
            return declaration.dataComponents().stream()
                    .map(component -> new StoredComponent(component.name().lexeme(), component.type(), false))
                    .toList();
        }
        final var components = new LinkedHashMap<String, StoredComponent>();
        declaration
                .fields()
                .forEach(field -> components.put(
                        field.name().lexeme(), new StoredComponent(field.name().lexeme(), field.type(), false)));
        declaration.properties().stream()
                .filter(property -> !property.isCustom())
                .forEach(property -> components.put(
                        property.name().lexeme(),
                        new StoredComponent(property.name().lexeme(), property.type(), true)));
        if (declaration.storedStateOrder().isEmpty()) return List.copyOf(components.values());
        return declaration.storedStateOrder().stream()
                .map(Token::lexeme)
                .filter(components::containsKey)
                .map(components::get)
                .toList();
    }

    private static TypeDescriptor appliedType(final String name, final List<TypeParameterDescriptor> typeParameters) {
        return typeParameters.isEmpty()
                ? TypeDescriptor.ofName(name)
                : TypeDescriptor.genericOf(
                        TypeDescriptor.ofName(name),
                        typeParameters.stream()
                                .map(parameter -> (TypeDescriptor) parameter)
                                .toList());
    }

    private static Stmt sourceTypeDeclaration(final CompilationContext context, final String name) {
        return context.compilationUnits.stream()
                .flatMap(unit -> NamespaceMembers.flatten(unit.declarations()).stream())
                .map(NamespaceMembers.Member::declaration)
                .filter(declaration -> switch (declaration) {
                    case Stmt.ClassDecl value -> value.name().lexeme().equals(name);
                    case Stmt.ProductDecl value -> value.name().lexeme().equals(name);
                    case Stmt.SumDecl value -> value.name().lexeme().equals(name);
                    case Stmt.NewtypeDecl value -> value.name().lexeme().equals(name);
                    default -> false;
                })
                .findFirst()
                .orElse(null);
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

    private static boolean derives(final List<Token> contracts, final String name) {
        return contracts.stream().anyMatch(contract -> contract.lexeme().equals(name));
    }

    private static boolean isRecursiveProductComponent(
            final TypeDescriptor componentType, final TypeDescriptor appliedProduct) {
        final var normalizedComponent =
                componentType instanceof NullableDescriptor nullable ? nullable.baseType() : componentType;
        return sameAppliedType(normalizedComponent, appliedProduct);
    }

    private static void emitPatternResultClass(
            final CompilationContext context, final String ownerName, final Stmt.Pattern pattern) throws IOException {
        final var resultName =
                Stmt.Pattern.resultClassName(ownerName, pattern.name().lexeme());
        final var resultClass = ClassDesc.of(resultName);
        context.registerGeneratedClass(resultName);
        final var path = outputPath(context, resultName);
        Files.createDirectories(path.getParent());
        final var fieldTypes = pattern.outputs().stream()
                .map(output -> TypeDescriptor.toJavaClassDesc(output.type()))
                .toList();
        final var constructorParameters = fieldTypes.toArray(ClassDesc[]::new);
        ClassFile.of().buildTo(path.toAbsolutePath(), resultClass, builder -> {
            builder.withVersion(ClassFile.JAVA_25_VERSION, 0);
            builder.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL | ClassFile.ACC_SYNTHETIC);
            for (int index = 0; index < fieldTypes.size(); index++) {
                final var fieldType = fieldTypes.get(index);
                final var fieldName = Stmt.Pattern.resultFieldName(index);
                builder.withField(
                        fieldName, fieldType, field -> field.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL));
            }
            final var constructorDescriptor = MethodTypeDesc.of(ConstantDescs.CD_void, constructorParameters);
            builder.withMethodBody("<init>", constructorDescriptor, ClassFile.ACC_PUBLIC, code -> {
                code.aload(0);
                code.invokespecial(ConstantDescs.CD_Object, "<init>", emptyVoidMethod());
                var slot = 1;
                for (int index = 0; index < fieldTypes.size(); index++) {
                    final var fieldType = fieldTypes.get(index);
                    final var descriptor = fieldType.descriptorString();
                    final var kind = TypeKind.fromDescriptor(descriptor);
                    code.aload(0);
                    code.loadLocal(kind, slot);
                    code.putfield(resultClass, Stmt.Pattern.resultFieldName(index), fieldType);
                    slot += descriptor.equals("J") || descriptor.equals("D") ? 2 : 1;
                }
                code.return_();
            });
        });
    }

    private static void emitClassPattern(
            final CompilationContext context,
            final ClassBuilder builder,
            final Stmt.ClassDecl owner,
            final Stmt.Pattern pattern) {
        final var flags = ClassFile.ACC_PUBLIC | ClassFile.ACC_SYNTHETIC;
        final var objectArrayType = ConstantDescs.CD_Object.arrayType();
        builder.withMethodBody(
                Stmt.Pattern.helperName(pattern.name().lexeme()), MethodTypeDesc.of(objectArrayType), flags, code -> {
                    final var previousReturnType = context.currentReturnType;
                    final var previousOffset = context.localSlotOffset;
                    context.currentReturnType = TypeDescriptor.arrayOf(TypeDescriptor.ofAny());
                    context.localSlotOffset = 0;
                    beginScope(context);
                    final TypeDescriptor ownerType = owner.typeParameters().isEmpty()
                            ? TypeDescriptor.of(owner.name().lexeme())
                            : TypeDescriptor.genericOf(
                                    TypeDescriptor.ofName(owner.name().lexeme()),
                                    owner.typeParameters().stream()
                                            .map(parameter -> (TypeDescriptor) parameter)
                                            .toList());
                    final var thisToken = new Token(
                            TokenType.THIS, "this", null, pattern.name().span());
                    context.symbols.declareSymbol(
                            SyntheticNames.SYNTHETIC_VAR, thisToken, ownerType, BindingMutability.IMMUTABLE);
                    context.symbols.define(thisToken);
                    for (final var output : pattern.outputs()) {
                        context.symbols.declareSymbol(
                                SyntheticNames.SYNTHETIC_VAR,
                                output.name(),
                                output.type(),
                                BindingMutability.REASSIGNABLE);
                        context.symbols.define(output.name());
                    }
                    try {
                        final var refuted = code.newLabel();
                        if (pattern.condition() != null) {
                            BytecodeEmitter.emitExpr(context, code, pattern.condition());
                            code.ifeq(refuted);
                        }
                        StatementEmitter.emitStmts(context, code, pattern.body());
                        code.ldc(pattern.outputs().size());
                        code.anewarray(ConstantDescs.CD_Object);
                        for (int i = 0; i < pattern.outputs().size(); i++) {
                            final var output = pattern.outputs().get(i);
                            final var binding = context.symbols.getSymbol(output.name());
                            code.dup();
                            code.ldc(i);
                            code.loadLocal(
                                    TypeKind.fromDescriptor(TypeDescriptor.toJavaClassDesc(output.type())
                                            .descriptorString()),
                                    binding.lvt() + context.localSlotOffset);
                            BytecodeEmitter.emitConversion(context, code, output.type(), TypeDescriptor.ofAny());
                            code.aastore();
                        }
                        code.areturn();
                        if (pattern.condition() != null) {
                            code.labelBinding(refuted);
                            code.aconst_null();
                            code.areturn();
                        }
                    } finally {
                        endScope(context);
                        context.localSlotOffset = previousOffset;
                        context.currentReturnType = previousReturnType;
                    }
                });
        emitPatternTypedHelper(context, builder, owner, pattern);
    }

    private static void emitPatternTypedHelper(
            final CompilationContext context,
            final ClassBuilder builder,
            final Stmt.ClassDecl owner,
            final Stmt.Pattern pattern) {
        final var resultName = Stmt.Pattern.resultClassName(
                owner.name().lexeme(), pattern.name().lexeme());
        final var resultClass = ClassDesc.of(resultName);
        final var flags = ClassFile.ACC_PUBLIC | ClassFile.ACC_SYNTHETIC;
        builder.withMethodBody(
                Stmt.Pattern.typedHelperName(pattern.name().lexeme()), MethodTypeDesc.of(resultClass), flags, code -> {
                    final var previousReturnType = context.currentReturnType;
                    final var previousOffset = context.localSlotOffset;
                    context.currentReturnType = TypeDescriptor.ofName(resultName);
                    context.localSlotOffset = 0;
                    beginScope(context);
                    final TypeDescriptor ownerType = owner.typeParameters().isEmpty()
                            ? TypeDescriptor.of(owner.name().lexeme())
                            : TypeDescriptor.genericOf(
                                    TypeDescriptor.ofName(owner.name().lexeme()),
                                    owner.typeParameters().stream()
                                            .map(parameter -> (TypeDescriptor) parameter)
                                            .toList());
                    final var thisToken = new Token(
                            TokenType.THIS, "this", null, pattern.name().span());
                    context.symbols.declareSymbol(
                            SyntheticNames.SYNTHETIC_VAR, thisToken, ownerType, BindingMutability.IMMUTABLE);
                    context.symbols.define(thisToken);
                    for (final var output : pattern.outputs()) {
                        context.symbols.declareSymbol(
                                SyntheticNames.SYNTHETIC_VAR,
                                output.name(),
                                output.type(),
                                BindingMutability.REASSIGNABLE);
                        context.symbols.define(output.name());
                    }
                    try {
                        final var refuted = code.newLabel();
                        if (pattern.condition() != null) {
                            BytecodeEmitter.emitExpr(context, code, pattern.condition());
                            code.ifeq(refuted);
                        }
                        StatementEmitter.emitStmts(context, code, pattern.body());
                        final var fieldTypes = pattern.outputs().stream()
                                .map(output -> TypeDescriptor.toJavaClassDesc(output.type()))
                                .toList();
                        code.new_(resultClass);
                        code.dup();
                        for (int i = 0; i < pattern.outputs().size(); i++) {
                            final var output = pattern.outputs().get(i);
                            final var binding = context.symbols.getSymbol(output.name());
                            code.loadLocal(
                                    TypeKind.fromDescriptor(fieldTypes.get(i).descriptorString()),
                                    binding.lvt() + context.localSlotOffset);
                        }
                        code.invokespecial(
                                resultClass,
                                "<init>",
                                MethodTypeDesc.of(ConstantDescs.CD_void, fieldTypes.toArray(ClassDesc[]::new)));
                        code.areturn();
                        if (pattern.condition() != null) {
                            code.labelBinding(refuted);
                            code.aconst_null();
                            code.areturn();
                        }
                    } finally {
                        endScope(context);
                        context.localSlotOffset = previousOffset;
                        context.currentReturnType = previousReturnType;
                    }
                });
    }

    private static void emitContractDefaultBridge(
            CompilationContext context,
            final CodeBuilder code,
            final ResolutionResult.DefaultMethodSelection defaultMethod,
            final Stmt.ContractMethod required) {
        code.aload(0);
        var slot = 1;
        for (int i = 0; i < required.typeDescriptor().parameters().size(); i++) {
            final var erasedParameter = TypeSubstitution.erase(
                    required.typeDescriptor().parameters().get(i));
            final var defaultParameter =
                    defaultMethod.method().typeDescriptor().parameters().get(i);
            loadLocal(context, code, slot, erasedParameter);
            emitConversion(context, code, erasedParameter, defaultParameter);
            slot += erasedParameter.isDoubleWidth() ? 2 : 1;
        }
        final var contractLowered = UnitAbi.emitsVoidContractMethod(required);
        final var defaultLowered = UnitAbi.emitsVoidContractMethod(defaultMethod.method());
        final var defaultDescriptor =
                toJavaMethodDescriptor(defaultMethod.method().typeDescriptor());
        final var defaultOwner = context.resolution.contracts().get(defaultMethod.ownerName());
        final var defaultJvmName = defaultOwner == null
                ? defaultMethod.method().name().lexeme()
                : context.resolution.receiverVariantJvmName(
                        defaultOwner,
                        defaultMethod.method().name().lexeme(),
                        defaultMethod.method().typeDescriptor().receiverContext());
        code.invokeinterface(
                ClassDesc.of(defaultMethod.ownerName()),
                defaultJvmName,
                defaultLowered ? defaultDescriptor.changeReturnType(ConstantDescs.CD_void) : defaultDescriptor);
        if (contractLowered) {
            if (!defaultLowered) {
                emitPop(context, code, defaultMethod.method().typeDescriptor().returnType());
            }
            code.return_();
            return;
        }
        final var erasedReturn =
                TypeSubstitution.erase(required.typeDescriptor().returnType());
        emitConversion(context, code, defaultMethod.method().typeDescriptor().returnType(), erasedReturn);
        code.return_(TypeKind.fromDescriptor(
                TypeDescriptor.toJavaClassDesc(erasedReturn).descriptorString()));
    }

    private static void emitContractBridge(
            CompilationContext context,
            final CodeBuilder code,
            final ClassDesc classDesc,
            final Stmt.ClassDecl owner,
            final Stmt.ContractMethod required,
            final Stmt.Method implementation) {
        code.aload(0);
        var slot = 1;
        for (int i = 0; i < required.typeDescriptor().parameters().size(); i++) {
            final var erasedParameter = TypeSubstitution.erase(
                    required.typeDescriptor().parameters().get(i));
            final var implementationParameter =
                    implementation.typeDescriptor().parameters().get(i);
            loadLocal(context, code, slot, erasedParameter);
            emitConversion(context, code, erasedParameter, implementationParameter);
            slot += erasedParameter.isDoubleWidth() ? 2 : 1;
        }
        final var contractLowered = UnitAbi.emitsVoidContractMethod(required);
        final var implementationLowered =
                UnitAbi.emitsVoidMethod(context, owner, implementation, implementation.typeDescriptor());
        final var implementationDescriptor = toJavaMethodDescriptor(implementation.typeDescriptor());
        final var implementationJvmName = context.resolution.receiverVariantJvmName(
                owner,
                implementation.name().lexeme(),
                implementation.typeDescriptor().receiverContext());
        code.invokevirtual(
                classDesc,
                implementationJvmName,
                implementationLowered
                        ? implementationDescriptor.changeReturnType(ConstantDescs.CD_void)
                        : implementationDescriptor);
        if (contractLowered) {
            if (!implementationLowered) {
                emitPop(context, code, implementation.typeDescriptor().returnType());
            }
            code.return_();
            return;
        }
        final var erasedReturn =
                TypeSubstitution.erase(required.typeDescriptor().returnType());
        emitConversion(context, code, implementation.typeDescriptor().returnType(), erasedReturn);
        code.return_(TypeKind.fromDescriptor(
                TypeDescriptor.toJavaClassDesc(erasedReturn).descriptorString()));
    }

    private static void emitPropertyMethods(
            CompilationContext context,
            final ClassBuilder builder,
            final Stmt.ClassDecl owner,
            final Stmt.Property property,
            final ClassDesc classDesc) {
        final var flags = ClassFile.ACC_PUBLIC | ClassFile.ACC_SYNTHETIC;
        final var getterName = Stmt.propertyGetterName(property.name().lexeme());
        final var getterType = TypeDescriptor.functionOf(getterName, property.type());
        if (property.getterBody() != null) {
            final var getter = new Stmt.Method(
                    new Token(
                            TokenType.IDENTIFIER,
                            getterName,
                            null,
                            property.name().span()),
                    List.of(),
                    getterType,
                    property.isPublic(),
                    false,
                    property.getterBody());
            builder.withMethod(getterName, toJavaMethodDescriptor(getterType), flags, methodBuilder -> {
                final var signature = ClassSignatureEmitter.methodSignature(getterType);
                if (signature != null) {
                    methodBuilder.with(
                            SignatureAttribute.of(methodBuilder.constantPool().utf8Entry(signature)));
                }
                methodBuilder.withCode(code -> emitClassMethod(context, code, owner, getter, false));
            });
        } else {
            final var fieldType = TypeSubstitution.erase(property.type());
            builder.withMethodBody(getterName, toJavaMethodDescriptor(getterType), flags, code -> {
                code.aload(0);
                code.getfield(
                        classDesc,
                        propertyBackingFieldName(owner, property.name().lexeme()),
                        TypeDescriptor.toJavaClassDesc(fieldType));
                code.return_(TypeKind.fromDescriptor(
                        TypeDescriptor.toJavaClassDesc(fieldType).descriptorString()));
            });
        }
        if (!property.isMutating()) return;

        final var setterName = Stmt.propertySetterName(property.name().lexeme());
        final var setterType = TypeDescriptor.functionOf(setterName, TypeDescriptor.ofUnit(), property.type());
        final var loweredSetter = UnitAbi.emitsVoidSetter(context, owner, property);
        final var setterDescriptor = loweredSetter
                ? toJavaMethodDescriptor(setterType).changeReturnType(ConstantDescs.CD_void)
                : toJavaMethodDescriptor(setterType);
        if (property.setterBody() != null) {
            final var setter = new Stmt.Method(
                    new Token(
                            TokenType.IDENTIFIER,
                            setterName,
                            null,
                            property.name().span()),
                    List.of(property.setterParameter()),
                    setterType,
                    property.isPublic(),
                    true,
                    property.setterBody());
            builder.withMethod(setterName, setterDescriptor, flags, methodBuilder -> {
                final var signature = ClassSignatureEmitter.methodSignature(setterType);
                if (signature != null) {
                    methodBuilder.with(
                            SignatureAttribute.of(methodBuilder.constantPool().utf8Entry(signature)));
                }
                methodBuilder.withCode(code -> emitClassMethod(context, code, owner, setter, loweredSetter));
            });
        } else {
            final var fieldType = TypeSubstitution.erase(property.type());
            builder.withMethodBody(setterName, setterDescriptor, flags, code -> {
                code.aload(0);
                loadLocal(context, code, 1, fieldType);
                code.putfield(
                        classDesc,
                        propertyBackingFieldName(owner, property.name().lexeme()),
                        TypeDescriptor.toJavaClassDesc(fieldType));
                if (loweredSetter) {
                    code.return_();
                } else {
                    emitUnitValue(context, code);
                    code.areturn();
                }
            });
        }
    }

    private static void emitPropertyContractBridge(
            CompilationContext context,
            final ClassBuilder builder,
            final ClassDesc classDesc,
            final Stmt.ClassDecl owner,
            final Stmt.ContractProperty required,
            final Stmt.Property implementation,
            final Set<String> generatedBridges) {
        final var contractGetter = TypeDescriptor.functionOf(
                Stmt.propertyGetterName(required.name().lexeme()), required.type());
        final var implementationGetter = TypeDescriptor.functionOf(
                Stmt.propertyGetterName(implementation.name().lexeme()), implementation.type());
        final var contractGetterDescriptor =
                toJavaMethodDescriptor((FunctionDescriptor) TypeSubstitution.erase(contractGetter));
        final var implementationGetterDescriptor =
                toJavaMethodDescriptor((FunctionDescriptor) TypeSubstitution.erase(implementationGetter));
        final var getterKey =
                Stmt.propertyGetterName(required.name().lexeme()) + contractGetterDescriptor.descriptorString();
        if (!contractGetterDescriptor.equals(implementationGetterDescriptor) && generatedBridges.add(getterKey)) {
            builder.withMethodBody(
                    Stmt.propertyGetterName(required.name().lexeme()),
                    contractGetterDescriptor,
                    ClassFile.ACC_PUBLIC | ClassFile.ACC_BRIDGE | ClassFile.ACC_SYNTHETIC,
                    code -> {
                        code.aload(0);
                        code.invokevirtual(
                                classDesc,
                                Stmt.propertyGetterName(implementation.name().lexeme()),
                                implementationGetterDescriptor);
                        final var from = TypeSubstitution.erase(implementation.type());
                        final var to = TypeSubstitution.erase(required.type());
                        emitConversion(context, code, from, to);
                        code.return_(TypeKind.fromDescriptor(
                                TypeDescriptor.toJavaClassDesc(to).descriptorString()));
                    });
        }
        if (!required.isMutating()) return;
        final var contractSetter = TypeDescriptor.functionOf(
                Stmt.propertySetterName(required.name().lexeme()), TypeDescriptor.ofUnit(), required.type());
        final var implementationSetter = TypeDescriptor.functionOf(
                Stmt.propertySetterName(implementation.name().lexeme()),
                TypeDescriptor.ofUnit(),
                implementation.type());
        final var contractSetterLowered = UnitAbi.emitsVoidContractProperty(required);
        final var implementationSetterLowered = UnitAbi.emitsVoidSetter(context, owner, implementation);
        final var contractSetterDescriptor = contractSetterLowered
                ? toJavaMethodDescriptor((FunctionDescriptor) TypeSubstitution.erase(contractSetter))
                        .changeReturnType(ConstantDescs.CD_void)
                : toJavaMethodDescriptor((FunctionDescriptor) TypeSubstitution.erase(contractSetter));
        final var implementationSetterDescriptor = implementationSetterLowered
                ? toJavaMethodDescriptor((FunctionDescriptor) TypeSubstitution.erase(implementationSetter))
                        .changeReturnType(ConstantDescs.CD_void)
                : toJavaMethodDescriptor((FunctionDescriptor) TypeSubstitution.erase(implementationSetter));
        final var setterKey =
                Stmt.propertySetterName(required.name().lexeme()) + contractSetterDescriptor.descriptorString();
        if (contractSetterDescriptor.equals(implementationSetterDescriptor) || !generatedBridges.add(setterKey)) return;
        builder.withMethodBody(
                Stmt.propertySetterName(required.name().lexeme()),
                contractSetterDescriptor,
                ClassFile.ACC_PUBLIC | ClassFile.ACC_BRIDGE | ClassFile.ACC_SYNTHETIC,
                code -> {
                    code.aload(0);
                    final var from = TypeSubstitution.erase(required.type());
                    final var to = TypeSubstitution.erase(implementation.type());
                    loadLocal(context, code, 1, from);
                    emitConversion(context, code, from, to);
                    code.invokevirtual(
                            classDesc,
                            Stmt.propertySetterName(implementation.name().lexeme()),
                            implementationSetterDescriptor);
                    if (contractSetterLowered) {
                        if (!implementationSetterLowered) {
                            emitPop(context, code, TypeDescriptor.ofUnit());
                        }
                        code.return_();
                    } else {
                        code.areturn();
                    }
                });
    }

    private static List<String> canonicalParameterNames(final Stmt.ClassDecl declaration) {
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

    private static int canonicalParameterSlot(final Stmt.ClassDecl declaration, final String name) {
        var slot = 1;
        for (final var field : declaration.fields()) {
            if (field.initializer() != null) continue;
            if (field.name().lexeme().equals(name)) return slot;
            slot += TypeSubstitution.erase(field.type()).isDoubleWidth() ? 2 : 1;
        }
        for (final var property : declaration.properties()) {
            if (!property.canonicalConstructorParameter()) continue;
            if (property.name().lexeme().equals(name)) return slot;
            slot += TypeSubstitution.erase(property.type()).isDoubleWidth() ? 2 : 1;
        }
        return 0;
    }

    private static void emitCanonicalConstructor(
            CompilationContext context,
            final CodeBuilder code,
            final Stmt.ClassDecl declaration,
            final ClassDesc classDesc,
            final List<BytecodeEmitter.EvidenceField> classEvidenceSlots) {
        final var genericEffect = isGenericEffect(declaration);
        final var payloadParentName = declaration.isEffect()
                ? context.resolution.effectPayloadParent(declaration.name().lexeme())
                : null;
        final var inheritedPayloadNames = payloadParentName == null
                ? Set.<String>of()
                : context.resolution.inheritedEffectPayloadNames(
                        declaration.name().lexeme());
        code.aload(0);
        if (payloadParentName == null) {
            code.invokespecial(ConstantDescs.CD_Object, "<init>", emptyVoidMethod());
        } else {
            final var parent = context.resolution.classes().get(payloadParentName);
            final var parentTypes = parent == null ? List.<TypeDescriptor>of() : parent.canonicalConstructorTypes();
            final var parentNames = parent == null ? List.<String>of() : canonicalParameterNames(parent);
            final var erasedTypes = parentTypes.stream()
                    .map(type -> TypeSubstitution.erase(type))
                    .toList();
            for (int index = 0; index < erasedTypes.size(); index++) {
                final var name = index < parentNames.size() ? parentNames.get(index) : "";
                final var slot = canonicalParameterSlot(declaration, name);
                loadLocal(context, code, Math.max(slot, 0), erasedTypes.get(index));
            }
            code.invokespecial(
                    ClassDesc.of(payloadParentName),
                    "<init>",
                    MethodTypeDesc.of(
                            ConstantDescs.CD_void,
                            erasedTypes.stream()
                                    .map(TypeDescriptor::toJavaClassDesc)
                                    .toList()));
        }
        final var previousOffset = context.localSlotOffset;
        context.localSlotOffset = 0;
        beginScope(context);
        try {
            final var thisToken =
                    new Token(TokenType.THIS, "this", null, declaration.name().span());
            context.symbols.declareSymbol(
                    SyntheticNames.SYNTHETIC_VAR,
                    thisToken,
                    TypeDescriptor.of(declaration.name().lexeme()),
                    BindingMutability.IMMUTABLE);
            context.symbols.define(thisToken);
            for (final var field : declaration.fields()) {
                if (field.initializer() != null) continue;
                if (declaration.dataClass()) continue;
                final var fieldType = TypeSubstitution.erase(field.type());
                context.symbols.declareSymbol(
                        SyntheticNames.SYNTHETIC_VAR, field.name(), fieldType, BindingMutability.IMMUTABLE);
                context.symbols.define(field.name());
            }
            for (final var property : declaration.properties()) {
                if (property.initializer() != null || property.isCustom()) continue;
                if (declaration.dataClass()
                        && !declaration.isDataComponent(property.name().lexeme())) continue;
                final var fieldType = TypeSubstitution.erase(property.type());
                final var parameter = new Token(
                        TokenType.IDENTIFIER,
                        "$propertyArg$" + property.name().lexeme(),
                        null,
                        property.name().span());
                context.symbols.declareSymbol(
                        SyntheticNames.SYNTHETIC_VAR, parameter, fieldType, BindingMutability.IMMUTABLE);
                context.symbols.define(parameter);
            }
            for (final var evidenceSlot : classEvidenceSlots) {
                context.symbols.declareSymbol(
                        SyntheticNames.SYNTHETIC_VAR,
                        evidenceSlot.token(),
                        TypeDescriptor.ofName("java.lang.invoke.MethodHandle"),
                        BindingMutability.IMMUTABLE);
                context.symbols.define(evidenceSlot.token());
            }
            for (final var evidenceSlot : classEvidenceSlots) {
                code.aload(0);
                BytecodeEmitter.emitVariable(context, code, evidenceSlot.token());
                code.putfield(classDesc, evidenceSlot.fieldName(), ClassDesc.of("java.lang.invoke.MethodHandle"));
            }
            if (genericEffect) {
                code.aload(0);
                code.aload(effectDescriptorSlot(declaration, classEvidenceSlots.size()));
                code.putfield(classDesc, EFFECT_DESCRIPTOR_FIELD, RuntimeTypeDescriptorEmitter.DESCRIPTOR_CLASS);
            }
            var slot = 1;
            for (final var component : declaration.dataComponents()) {
                final var componentType = TypeSubstitution.erase(component.type());
                code.aload(0);
                loadLocal(context, code, slot, componentType);
                code.putfield(classDesc, component.name().lexeme(), TypeDescriptor.toJavaClassDesc(componentType));
                slot += componentType.isDoubleWidth() ? 2 : 1;
            }
            if (declaration.dataClass()) {
                emitDataClassDirectInitializers(context, code, declaration, classDesc);
            } else {
                var fieldIndex = 0;
                for (final var field : declaration.fields()) {
                    final var fieldType = TypeSubstitution.erase(field.type());
                    if (inheritedPayloadNames.contains(field.name().lexeme())) {
                        if (field.initializer() == null) {
                            slot += fieldType.isDoubleWidth() ? 2 : 1;
                        }
                        continue;
                    }
                    if (field.initializer() != null) {
                        emitExpr(context, code, field.initializer());
                        emitConversion(context, code, context.lastEmittedType, fieldType);
                        final var temporary = new Token(
                                TokenType.IDENTIFIER,
                                "$fieldInit$" + fieldIndex,
                                null,
                                field.name().span());
                        final var temporarySlot = context.symbols.declareSymbol(
                                SyntheticNames.SYNTHETIC_VAR, temporary, fieldType, BindingMutability.IMMUTABLE);
                        context.symbols.define(temporary);
                        code.storeLocal(
                                TypeKind.fromDescriptor(TypeDescriptor.toJavaClassDesc(fieldType)
                                        .descriptorString()),
                                temporarySlot + context.localSlotOffset);
                        code.aload(0);
                        loadLocal(context, code, temporarySlot + context.localSlotOffset, fieldType);
                    } else {
                        code.aload(0);
                        loadLocal(context, code, slot, fieldType);
                        slot += fieldType.isDoubleWidth() ? 2 : 1;
                    }
                    code.putfield(classDesc, field.name().lexeme(), TypeDescriptor.toJavaClassDesc(fieldType));
                    fieldIndex++;
                }
                for (final var property : declaration.properties()) {
                    if (property.isCustom()) continue;
                    final var fieldType = TypeSubstitution.erase(property.type());
                    if (inheritedPayloadNames.contains(property.name().lexeme())) {
                        if (property.initializer() == null) {
                            slot += fieldType.isDoubleWidth() ? 2 : 1;
                        }
                        continue;
                    }
                    if (property.initializer() != null) {
                        emitExpr(context, code, property.initializer());
                        emitConversion(context, code, context.lastEmittedType, fieldType);
                        final var temporary = new Token(
                                TokenType.IDENTIFIER,
                                "$propertyInit$" + fieldIndex,
                                null,
                                property.name().span());
                        final var temporarySlot = context.symbols.declareSymbol(
                                SyntheticNames.SYNTHETIC_VAR, temporary, fieldType, BindingMutability.IMMUTABLE);
                        context.symbols.define(temporary);
                        code.storeLocal(
                                TypeKind.fromDescriptor(TypeDescriptor.toJavaClassDesc(fieldType)
                                        .descriptorString()),
                                temporarySlot + context.localSlotOffset);
                        code.aload(0);
                        loadLocal(context, code, temporarySlot + context.localSlotOffset, fieldType);
                    } else {
                        code.aload(0);
                        final var parameter = new Token(
                                TokenType.IDENTIFIER,
                                "$propertyArg$" + property.name().lexeme(),
                                null,
                                property.name().span());
                        loadLocal(
                                context,
                                code,
                                context.symbols.getSymbol(parameter).lvt() + context.localSlotOffset,
                                fieldType);
                        slot += fieldType.isDoubleWidth() ? 2 : 1;
                    }
                    code.putfield(
                            classDesc,
                            propertyBackingFieldName(
                                    declaration, property.name().lexeme()),
                            TypeDescriptor.toJavaClassDesc(fieldType));
                    fieldIndex++;
                }
            }
            for (final var initializerBlock : declaration.initializerBlocks()) {
                beginScope(context);
                try {
                    StatementEmitter.emitStmts(context, code, initializerBlock.body());
                } finally {
                    endScope(context);
                }
            }
            code.return_();
        } finally {
            endScope(context);
            context.localSlotOffset = previousOffset;
        }
    }

    private static void emitDataClassDirectInitializers(
            final CompilationContext context,
            final CodeBuilder code,
            final Stmt.ClassDecl declaration,
            final ClassDesc classDesc) {
        final var fields = declaration.fields().stream()
                .collect(java.util.stream.Collectors.toMap(field -> field.name().lexeme(), field -> field));
        final var properties = declaration.properties().stream()
                .filter(property -> !property.isCustom())
                .collect(java.util.stream.Collectors.toMap(
                        property -> property.name().lexeme(), property -> property));
        var initializerIndex = 0;
        for (final var member : declaration.storedStateOrder()) {
            final var name = member.lexeme();
            if (declaration.isDataComponent(name)) continue;
            final var field = fields.get(name);
            if (field != null && field.initializer() != null) {
                emitDataClassDirectInitializer(
                        context,
                        code,
                        classDesc,
                        field.name(),
                        field.type(),
                        field.initializer(),
                        field.name().lexeme(),
                        initializerIndex++);
                continue;
            }
            final var property = properties.get(name);
            if (property != null && property.initializer() != null) {
                emitDataClassDirectInitializer(
                        context,
                        code,
                        classDesc,
                        property.name(),
                        property.type(),
                        property.initializer(),
                        propertyBackingFieldName(declaration, name),
                        initializerIndex++);
            }
        }
    }

    private static void emitDataClassDirectInitializer(
            final CompilationContext context,
            final CodeBuilder code,
            final ClassDesc classDesc,
            final Token name,
            final TypeDescriptor declaredType,
            final Expr initializer,
            final String fieldName,
            final int initializerIndex) {
        final var fieldType = TypeSubstitution.erase(declaredType);
        emitExpr(context, code, initializer);
        emitConversion(context, code, context.lastEmittedType, fieldType);
        final var temporary =
                new Token(TokenType.IDENTIFIER, "$dataInitializer$" + initializerIndex, null, name.span());
        final var temporarySlot = context.symbols.declareSymbol(
                SyntheticNames.SYNTHETIC_VAR, temporary, fieldType, BindingMutability.IMMUTABLE);
        context.symbols.define(temporary);
        code.storeLocal(
                TypeKind.fromDescriptor(
                        TypeDescriptor.toJavaClassDesc(fieldType).descriptorString()),
                temporarySlot + context.localSlotOffset);
        code.aload(0);
        loadLocal(context, code, temporarySlot + context.localSlotOffset, fieldType);
        code.putfield(classDesc, fieldName, TypeDescriptor.toJavaClassDesc(fieldType));
    }

    private static void emitCrossPackageLambdaAccessBridges(
            CompilationContext context,
            final ClassBuilder builder,
            final Stmt.ClassDecl declaration,
            final ClassDesc classDesc) {
        for (final var field : declaration.fields()) {
            final var fieldType = TypeSubstitution.erase(field.type());
            if (context.lambdaPlan.needsLambdaFieldReadBridge(
                    declaration.name().lexeme(), field.name().lexeme())) {
                builder.withMethodBody(
                        lambdaFieldReadBridge(field.name().lexeme()),
                        MethodTypeDesc.of(TypeDescriptor.toJavaClassDesc(fieldType), classDesc),
                        ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_SYNTHETIC,
                        code -> {
                            code.aload(0);
                            code.getfield(classDesc, field.name().lexeme(), TypeDescriptor.toJavaClassDesc(fieldType));
                            code.return_(TypeKind.fromDescriptor(
                                    TypeDescriptor.toJavaClassDesc(fieldType).descriptorString()));
                        });
            }
            if (context.lambdaPlan.needsLambdaFieldWriteBridge(
                    declaration.name().lexeme(), field.name().lexeme())) {
                builder.withMethodBody(
                        lambdaFieldWriteBridge(field.name().lexeme()),
                        MethodTypeDesc.of(ConstantDescs.CD_void, classDesc, TypeDescriptor.toJavaClassDesc(fieldType)),
                        ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_SYNTHETIC,
                        code -> {
                            code.aload(0);
                            loadLocal(context, code, 1, fieldType);
                            code.putfield(classDesc, field.name().lexeme(), TypeDescriptor.toJavaClassDesc(fieldType));
                            code.return_();
                        });
            }
        }
        for (final var method : declaration.methods()) {
            if (method.isPublic()
                    || !context.lambdaPlan.needsLambdaMethodBridge(
                            declaration.name().lexeme(), method.name().lexeme())) continue;
            final var erasedMethod = (FunctionDescriptor) TypeSubstitution.erase(method.typeDescriptor());
            final var loweredMethod = UnitAbi.emitsVoidMethod(context, declaration, method, method.typeDescriptor());
            final var bridgeParameters = new ArrayList<TypeDescriptor>();
            bridgeParameters.add(TypeDescriptor.of(declaration.name().lexeme()));
            bridgeParameters.addAll(erasedMethod.parameters());
            builder.withMethodBody(
                    lambdaMethodBridge(method.name().lexeme()),
                    toJavaMethodDescriptor(erasedMethod, bridgeParameters),
                    ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_SYNTHETIC,
                    code -> {
                        code.aload(0);
                        var slot = 1;
                        for (final var parameter : erasedMethod.parameters()) {
                            loadLocal(context, code, slot, parameter);
                            slot += parameter.isDoubleWidth() ? 2 : 1;
                        }
                        code.invokespecial(
                                classDesc,
                                method.name().lexeme(),
                                loweredMethod
                                        ? toJavaMethodDescriptor(erasedMethod).changeReturnType(ConstantDescs.CD_void)
                                        : toJavaMethodDescriptor(erasedMethod));
                        if (loweredMethod) {
                            // The bridge keeps a reference result for its cross-package lambda
                            // caller, so it materializes the singleton after the lowered method.
                            BytecodeEmitter.emitUnitValue(context, code);
                        }
                        code.return_(TypeKind.fromDescriptor(TypeDescriptor.toJavaClassDesc(erasedMethod.returnType())
                                .descriptorString()));
                    });
        }
    }

    static String lambdaFieldReadBridge(final String fieldName) {
        return "$zeron$lambda$read$" + fieldName;
    }

    static String lambdaFieldWriteBridge(final String fieldName) {
        return "$zeron$lambda$write$" + fieldName;
    }

    static String lambdaMethodBridge(final String methodName) {
        return "$zeron$lambda$call$" + methodName;
    }

    private static void emitClassDefaultArgumentWrappers(
            final CompilationContext context,
            final ClassBuilder builder,
            final Stmt.ClassDecl owner,
            final ClassDesc classDesc,
            final Stmt.Method method,
            final int flags,
            final boolean lowered,
            final String jvmName) {
        emitDefaultMethodArgumentWrappers(
                context,
                builder,
                owner.name().lexeme(),
                classDesc,
                new Token(TokenType.IDENTIFIER, jvmName, null, method.name().span()),
                method.parameters(),
                method.typeDescriptor(),
                method.defaultValues(),
                method.minimumArity(),
                method.variadic(),
                flags | ClassFile.ACC_SYNTHETIC,
                lowered,
                false,
                method.isMutating());
    }

    private static void emitContractDefaultArgumentWrappers(
            final CompilationContext context,
            final ClassBuilder builder,
            final Stmt.ContractDecl owner,
            final Stmt.ContractMethod method,
            final String jvmName) {
        if (method.defaultValues().isEmpty()) return;
        emitDefaultMethodArgumentWrappers(
                context,
                builder,
                owner.name().lexeme(),
                ClassDesc.of(owner.name().lexeme()),
                new Token(TokenType.IDENTIFIER, jvmName, null, method.name().span()),
                method.parameters(),
                method.typeDescriptor(),
                method.defaultValues(),
                method.minimumArity(),
                method.variadic(),
                ClassFile.ACC_PUBLIC | ClassFile.ACC_SYNTHETIC,
                UnitAbi.emitsVoidContractMethod(method),
                true,
                method.isMutating());
    }

    private static void emitDefaultMethodArgumentWrappers(
            final CompilationContext context,
            final ClassBuilder builder,
            final String ownerName,
            final ClassDesc ownerDesc,
            final Token methodName,
            final List<Token> parameters,
            final FunctionDescriptor functionType,
            final List<Expr> defaultValues,
            final int minimumArity,
            final boolean variadic,
            final int flags,
            final boolean lowered,
            final boolean isContract,
            final boolean isMutating) {
        if (defaultValues.isEmpty()) return;
        final var fixedArity = parameters.size() - (variadic ? 1 : 0);
        final var lastWrapperArity = variadic ? fixedArity : functionType.arity() - 1;
        for (int arity = minimumArity; arity <= lastWrapperArity; arity++) {
            final var suppliedArity = arity;
            final var wrapperType = TypeDescriptor.functionOf(
                    functionType.name(),
                    functionType.returnType(),
                    functionType.parameters().subList(0, suppliedArity).toArray(TypeDescriptor[]::new));
            final var runtimeWrapper = (FunctionDescriptor) TypeSubstitution.erase(wrapperType);
            final var wrapperDescriptor = lowered
                    ? toJavaMethodDescriptor(runtimeWrapper).changeReturnType(ConstantDescs.CD_void)
                    : toJavaMethodDescriptor(runtimeWrapper);
            builder.withMethod(
                    methodName.lexeme(),
                    wrapperDescriptor,
                    flags,
                    methodBuilder -> methodBuilder.withCode(code -> {
                        final var previousOffset = context.localSlotOffset;
                        final var previousReturnType = context.currentReturnType;
                        final var previousResultIsVoid = context.currentResultIsVoid;
                        context.localSlotOffset = 0;
                        context.currentReturnType = functionType.returnType();
                        context.currentResultIsVoid = lowered;
                        beginScope(context);
                        final var thisToken = new Token(TokenType.THIS, "this", null, methodName.span());
                        final var ownerType = TypeDescriptor.of(ownerName);
                        final var thisType = isMutating ? new ReferenceDescriptor(ownerType) : ownerType;
                        context.symbols.declareSymbol(
                                SyntheticNames.SYNTHETIC_VAR, thisToken, thisType, BindingMutability.IMMUTABLE);
                        context.symbols.define(thisToken);
                        try {
                            for (int i = 0; i < suppliedArity; i++) {
                                context.symbols.declareSymbol(
                                        SyntheticNames.SYNTHETIC_VAR,
                                        parameters.get(i),
                                        functionType.parameters().get(i),
                                        BindingMutability.IMMUTABLE);
                                context.symbols.define(parameters.get(i));
                            }
                            if (!isContract) {
                                final var classDeclaration =
                                        context.resolution.classes().get(ownerName);
                                if (classDeclaration != null) {
                                    declareClassEvidenceSlots(context, code, classDeclaration, ownerDesc);
                                }
                            } else {
                                final var contractDeclaration =
                                        context.resolution.contracts().get(ownerName);
                                if (contractDeclaration != null) {
                                    declareContractEvidenceSlots(context, code, contractDeclaration, ownerDesc);
                                }
                            }
                            for (int i = suppliedArity; i < fixedArity; i++) {
                                emitExpr(context, code, defaultValues.get(i - minimumArity));
                                emitConversion(
                                        context,
                                        code,
                                        context.lastEmittedType,
                                        functionType.parameters().get(i));
                                final var parameter = parameters.get(i);
                                context.symbols.declareSymbol(
                                        SyntheticNames.SYNTHETIC_VAR,
                                        parameter,
                                        functionType.parameters().get(i),
                                        BindingMutability.IMMUTABLE);
                                final var binding = context.symbols.getSymbol(parameter);
                                code.storeLocal(
                                        TypeKind.fromDescriptor(
                                                TypeDescriptor.toJavaClassDesc(TypeSubstitution.erase(functionType
                                                                .parameters()
                                                                .get(i)))
                                                        .descriptorString()),
                                        binding.lvt() + context.localSlotOffset);
                                context.symbols.define(parameter);
                            }
                            if (variadic) {
                                final var parameter = parameters.get(fixedArity);
                                context.symbols.declareSymbol(
                                        SyntheticNames.SYNTHETIC_VAR,
                                        parameter,
                                        functionType.parameters().get(fixedArity),
                                        BindingMutability.IMMUTABLE);
                                code.iconst_0();
                                code.anewarray(ClassDesc.of("java.lang.Object"));
                                final var binding = context.symbols.getSymbol(parameter);
                                code.astore(binding.lvt() + context.localSlotOffset);
                                context.symbols.define(parameter);
                            }
                            code.aload(0);
                            for (int i = 0; i < functionType.arity(); i++) {
                                loadLocal(
                                        context,
                                        code,
                                        context.symbols
                                                .getSymbol(parameters.get(i))
                                                .lvt(),
                                        TypeSubstitution.erase(
                                                functionType.parameters().get(i)));
                            }
                            final var runtimeType = (FunctionDescriptor) TypeSubstitution.erase(functionType);
                            final var targetDescriptor = lowered
                                    ? toJavaMethodDescriptor(runtimeType).changeReturnType(ConstantDescs.CD_void)
                                    : toJavaMethodDescriptor(runtimeType);
                            if (isContract) {
                                code.invokeinterface(ownerDesc, methodName.lexeme(), targetDescriptor);
                            } else if ((flags & ClassFile.ACC_PRIVATE) != 0) {
                                code.invokespecial(ownerDesc, methodName.lexeme(), targetDescriptor);
                            } else {
                                code.invokevirtual(ownerDesc, methodName.lexeme(), targetDescriptor);
                            }
                            if (lowered) {
                                code.return_();
                            } else {
                                code.return_(TypeKind.fromDescriptor(TypeDescriptor.toJavaClassDesc(
                                                TypeSubstitution.erase(functionType.returnType()))
                                        .descriptorString()));
                            }
                        } finally {
                            endScope(context);
                            context.localSlotOffset = previousOffset;
                            context.currentReturnType = previousReturnType;
                            context.currentResultIsVoid = previousResultIsVoid;
                        }
                    }));
        }
    }

    private static void emitClassMethod(
            CompilationContext context,
            final CodeBuilder code,
            final Stmt.ClassDecl owner,
            final Stmt.Method method,
            final boolean lowered) {
        final var previousReturnType = context.currentReturnType;
        final var previousResultIsVoid = context.currentResultIsVoid;
        final var previousOffset = context.localSlotOffset;
        context.currentReturnType = method.typeDescriptor().returnType();
        context.currentResultIsVoid = lowered;
        context.localSlotOffset = 0;
        beginScope(context);
        final var thisToken =
                new Token(TokenType.THIS, "this", null, method.name().span());
        final TypeDescriptor ownerType = owner.typeParameters().isEmpty()
                ? TypeDescriptor.of(owner.name().lexeme())
                : TypeDescriptor.genericOf(
                        TypeDescriptor.ofName(owner.name().lexeme()),
                        owner.typeParameters().stream()
                                .map(parameter -> (TypeDescriptor) parameter)
                                .toList());
        final var thisType = method.isMutating() ? new ReferenceDescriptor(ownerType) : ownerType;
        context.symbols.declareSymbol(SyntheticNames.SYNTHETIC_VAR, thisToken, thisType, BindingMutability.IMMUTABLE);
        context.symbols.define(thisToken);
        final var ownerClass = ClassDesc.of(owner.name().lexeme());
        for (final var field : owner.fields()) {
            if (!Stmt.isAnonymousCaptureField(field)) continue;
            final var captureName = new Token(
                    TokenType.IDENTIFIER,
                    Stmt.anonymousCaptureSourceName(field),
                    null,
                    field.name().span());
            context.symbols.declareSymbol(
                    SyntheticNames.SYNTHETIC_VAR, captureName, field.type(), BindingMutability.IMMUTABLE);
            context.symbols.define(captureName);
            final var binding = context.symbols.getSymbol(captureName);
            final var fieldType = TypeSubstitution.erase(field.type());
            code.aload(0);
            code.getfield(ownerClass, field.name().lexeme(), TypeDescriptor.toJavaClassDesc(fieldType));
            code.storeLocal(
                    TypeKind.fromDescriptor(
                            TypeDescriptor.toJavaClassDesc(fieldType).descriptorString()),
                    binding.lvt() + context.localSlotOffset);
        }
        for (int i = 0; i < method.parameters().size(); i++) {
            final var parameter = method.parameters().get(i);
            context.symbols.declareSymbol(
                    SyntheticNames.SYNTHETIC_VAR,
                    parameter,
                    method.typeDescriptor().parameters().get(i),
                    BindingMutability.IMMUTABLE);
            context.symbols.define(parameter);
        }
        declareEvidenceSlots(context, method.typeDescriptor());
        declareClassEvidenceSlots(
                context, code, owner, ClassDesc.of(owner.name().lexeme()));
        try {
            ParameterRefinementCheckEmitter.emit(context, code, method);
            StatementEmitter.emitStmts(context, code, method.body());
            if (context.currentReturnType instanceof UnitDescriptor) {
                if (lowered) {
                    code.return_();
                } else {
                    emitUnitValue(context, code);
                    code.areturn();
                }
            }
        } finally {
            endScope(context);
            context.localSlotOffset = previousOffset;
            context.currentReturnType = previousReturnType;
            context.currentResultIsVoid = previousResultIsVoid;
        }
    }

    private static void emitClassStaticFunction(
            final CompilationContext context,
            final CodeBuilder code,
            final Stmt.Function function,
            final boolean lowered) {
        final var previousReturnType = context.currentReturnType;
        final var previousResultIsVoid = context.currentResultIsVoid;
        final var previousOffset = context.localSlotOffset;
        context.currentReturnType = function.typeDescriptor().returnType();
        context.currentResultIsVoid = lowered;
        context.localSlotOffset = 0;
        beginScope(context);
        for (int i = 0; i < function.parameters().size(); i++) {
            final var parameter = function.parameters().get(i);
            context.symbols.declareSymbol(
                    SyntheticNames.SYNTHETIC_VAR,
                    parameter,
                    function.typeDescriptor().parameters().get(i),
                    BindingMutability.IMMUTABLE);
            context.symbols.define(parameter);
        }
        declareEvidenceSlots(context, function.typeDescriptor());
        try {
            ParameterRefinementCheckEmitter.emit(context, code, function);
            StatementEmitter.emitStmts(context, code, function.body());
            if (context.currentReturnType instanceof UnitDescriptor) {
                if (lowered) {
                    code.return_();
                } else {
                    emitUnitValue(context, code);
                    code.areturn();
                }
            }
        } finally {
            endScope(context);
            context.localSlotOffset = previousOffset;
            context.currentReturnType = previousReturnType;
            context.currentResultIsVoid = previousResultIsVoid;
        }
    }

    private static void emitContractMethod(
            CompilationContext context,
            final CodeBuilder code,
            final Stmt.ContractDecl owner,
            final Stmt.ContractMethod method) {
        final var previousReturnType = context.currentReturnType;
        final var previousResultIsVoid = context.currentResultIsVoid;
        final var previousOffset = context.localSlotOffset;
        final var lowered = UnitAbi.emitsVoidContractMethod(method);
        context.currentReturnType = method.typeDescriptor().returnType();
        context.currentResultIsVoid = lowered;
        context.localSlotOffset = 0;
        beginScope(context);
        final var thisToken =
                new Token(TokenType.THIS, "this", null, method.name().span());
        final TypeDescriptor ownerType = owner.typeParameters().isEmpty()
                ? TypeDescriptor.of(owner.name().lexeme())
                : TypeDescriptor.genericOf(
                        TypeDescriptor.ofName(owner.name().lexeme()),
                        owner.typeParameters().stream()
                                .map(parameter -> (TypeDescriptor) parameter)
                                .toList());
        final var thisType = method.isMutating() ? new ReferenceDescriptor(ownerType) : ownerType;
        context.symbols.declareSymbol(SyntheticNames.SYNTHETIC_VAR, thisToken, thisType, BindingMutability.IMMUTABLE);
        context.symbols.define(thisToken);
        for (int i = 0; i < method.parameters().size(); i++) {
            final var parameter = method.parameters().get(i);
            context.symbols.declareSymbol(
                    SyntheticNames.SYNTHETIC_VAR,
                    parameter,
                    method.typeDescriptor().parameters().get(i),
                    BindingMutability.IMMUTABLE);
            context.symbols.define(parameter);
        }
        declareEvidenceSlots(context, method.typeDescriptor());
        declareContractEvidenceSlots(
                context, code, owner, ClassDesc.of(owner.name().lexeme()));
        try {
            StatementEmitter.emitStmts(context, code, method.body());
            if (context.currentReturnType instanceof UnitDescriptor) {
                if (lowered) {
                    code.return_();
                } else {
                    emitUnitValue(context, code);
                    code.areturn();
                }
            }
        } finally {
            endScope(context);
            context.localSlotOffset = previousOffset;
            context.currentReturnType = previousReturnType;
            context.currentResultIsVoid = previousResultIsVoid;
        }
    }

    private static void emitHktDefaultOwner(final CompilationContext context, final Stmt.ContractDecl owner)
            throws IOException {
        final var helperOwner = SyntheticNames.hktDefaultOwner(owner.name().lexeme());
        final var helperPath = outputPath(context, helperOwner);
        Files.createDirectories(helperPath.getParent());
        final var previousHolder = context.currentHolderName;
        context.currentHolderName = helperOwner;
        try {
            context.classFile.buildTo(helperPath.toAbsolutePath(), ClassDesc.of(helperOwner), builder -> {
                builder.withVersion(ClassFile.JAVA_25_VERSION, 0);
                builder.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL | ClassFile.ACC_SUPER);
                owner.methods().stream()
                        .filter(Stmt.ContractMethod::isDefault)
                        .forEach(method -> emitHktContractDefaultHelper(context, builder, owner, method));
                LambdaSupportEmitter.emitOwnedLambdaSupport(context, builder, helperOwner);
            });
        } finally {
            context.currentHolderName = previousHolder;
        }
    }

    private static void emitHktContractDefaultHelper(
            final CompilationContext context,
            final ClassBuilder builder,
            final Stmt.ContractDecl owner,
            final Stmt.ContractMethod method) {
        final var helperType = context.resolution.hktDefaultHelperType(owner, method);
        final var witnessSlots = BytecodeEmitter.witnessSlots(context, helperType);
        final var reifiedSlots = BytecodeEmitter.reifiedSlots(helperType);
        final var descriptor = BytecodeEmitter.withHiddenParameters(
                toJavaMethodDescriptor(helperType), witnessSlots.size(), reifiedSlots.size());
        builder.withMethod(
                SyntheticNames.hktDefaultMethod(
                        owner.name().lexeme(), method.name().lexeme(), helperType.receiverContext()),
                descriptor,
                ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_SYNTHETIC,
                methodBuilder -> methodBuilder.withCode(code -> {
                    final var previousReturnType = context.currentReturnType;
                    final var previousOffset = context.localSlotOffset;
                    context.currentReturnType = helperType.returnType();
                    context.localSlotOffset = 0;
                    beginScope(context);
                    try {
                        for (int index = 0; index < method.parameters().size(); index++) {
                            final var parameter = method.parameters().get(index);
                            context.symbols.declareSymbol(
                                    SyntheticNames.SYNTHETIC_VAR,
                                    parameter,
                                    helperType.parameters().get(index),
                                    BindingMutability.IMMUTABLE);
                            context.symbols.define(parameter);
                        }
                        declareEvidenceSlots(context, helperType);
                        StatementEmitter.emitStmts(context, code, method.body());
                        if (helperType.returnType() instanceof UnitDescriptor) {
                            emitUnitValue(context, code);
                            code.areturn();
                        }
                    } finally {
                        endScope(context);
                        context.localSlotOffset = previousOffset;
                        context.currentReturnType = previousReturnType;
                    }
                }));
    }

    private static void declareEvidenceSlots(final CompilationContext context, final FunctionDescriptor functionType) {
        for (final var witnessToken : BytecodeEmitter.witnessSlots(context, functionType)) {
            context.symbols.declareSymbol(
                    SyntheticNames.SYNTHETIC_VAR,
                    witnessToken,
                    TypeDescriptor.ofName("java.lang.invoke.MethodHandle"),
                    BindingMutability.IMMUTABLE);
            context.symbols.define(witnessToken);
        }
        BytecodeEmitter.declareReifiedSlots(context, SyntheticNames.SYNTHETIC_VAR, functionType.typeParameters());
    }

    private static void emitNamedConstructor(
            CompilationContext context,
            final CodeBuilder code,
            final Stmt.NamedConstructor constructor,
            final List<BytecodeEmitter.EvidenceField> classEvidenceSlots,
            final boolean genericEffect,
            final String effectOwner) {
        final var previousReturnType = context.currentReturnType;
        final var previousOffset = context.localSlotOffset;
        final var previousDescriptorToken = context.currentEffectDescriptorToken;
        final var previousDescriptorOwner = context.currentEffectDescriptorOwner;
        context.currentReturnType = constructor.typeDescriptor().returnType();
        context.localSlotOffset = 0;
        beginScope(context);
        for (int i = 0; i < constructor.parameters().size(); i++) {
            final var parameter = constructor.parameters().get(i);
            context.symbols.declareSymbol(
                    SyntheticNames.SYNTHETIC_VAR,
                    parameter,
                    constructor.typeDescriptor().parameters().get(i),
                    BindingMutability.IMMUTABLE);
            context.symbols.define(parameter);
        }
        for (final var evidenceSlot : classEvidenceSlots) {
            context.symbols.declareSymbol(
                    SyntheticNames.SYNTHETIC_VAR,
                    evidenceSlot.token(),
                    TypeDescriptor.ofName("java.lang.invoke.MethodHandle"),
                    BindingMutability.IMMUTABLE);
            context.symbols.define(evidenceSlot.token());
        }
        if (genericEffect) {
            final var descriptorToken = effectDescriptorToken(constructor.name());
            context.symbols.declareSymbol(
                    SyntheticNames.SYNTHETIC_VAR,
                    descriptorToken,
                    RuntimeTypeDescriptorEmitter.DESCRIPTOR_TYPE,
                    BindingMutability.IMMUTABLE);
            context.symbols.define(descriptorToken);
            context.currentEffectDescriptorToken = descriptorToken;
            context.currentEffectDescriptorOwner = effectOwner;
        }
        try {
            StatementEmitter.emitStmts(context, code, constructor.body());
        } finally {
            context.currentEffectDescriptorToken = previousDescriptorToken;
            context.currentEffectDescriptorOwner = previousDescriptorOwner;
            endScope(context);
            context.localSlotOffset = previousOffset;
            context.currentReturnType = previousReturnType;
        }
    }

    private static Token effectDescriptorToken(final Token where) {
        return new Token(TokenType.IDENTIFIER, EFFECT_DESCRIPTOR_FIELD, null, where.span());
    }

    private static int effectDescriptorSlot(final Stmt.ClassDecl declaration, final int evidenceCount) {
        var slot = 1 + evidenceCount;
        for (final var type : declaration.canonicalConstructorTypes()) {
            slot += TypeSubstitution.erase(type).isDoubleWidth() ? 2 : 1;
        }
        return slot;
    }

    private static void declareClassEvidenceSlots(
            final CompilationContext context,
            final CodeBuilder code,
            final Stmt.ClassDecl owner,
            final ClassDesc classDesc) {
        for (final var evidenceSlot : BytecodeEmitter.classEvidenceFields(context, owner)) {
            final var localSlot = context.symbols.declareSymbol(
                    SyntheticNames.SYNTHETIC_VAR,
                    evidenceSlot.token(),
                    TypeDescriptor.ofName("java.lang.invoke.MethodHandle"),
                    BindingMutability.IMMUTABLE);
            context.symbols.define(evidenceSlot.token());
            code.aload(0);
            code.getfield(classDesc, evidenceSlot.fieldName(), ClassDesc.of("java.lang.invoke.MethodHandle"));
            code.astore(localSlot + context.localSlotOffset);
        }
    }

    private static void declareContractEvidenceSlots(
            final CompilationContext context,
            final CodeBuilder code,
            final Stmt.ContractDecl owner,
            final ClassDesc contractDesc) {
        for (final var evidenceSlot : BytecodeEmitter.evidenceFields(
                context, owner.typeParameters(), "contract", owner.name().lexeme())) {
            final var localSlot = context.symbols.declareSymbol(
                    SyntheticNames.SYNTHETIC_VAR,
                    evidenceSlot.token(),
                    TypeDescriptor.ofName("java.lang.invoke.MethodHandle"),
                    BindingMutability.IMMUTABLE);
            context.symbols.define(evidenceSlot.token());
            code.aload(0);
            code.invokeinterface(
                    contractDesc,
                    evidenceSlot.fieldName(),
                    MethodTypeDesc.of(ClassDesc.of("java.lang.invoke.MethodHandle")));
            code.astore(localSlot + context.localSlotOffset);
        }
    }

    static void loadLocal(
            CompilationContext context, final CodeBuilder code, final int slot, final TypeDescriptor type) {
        switch (TypeDescriptor.toJavaClassDesc(type).descriptorString()) {
            case "I", "B", "Z" -> code.iload(slot);
            case "J" -> code.lload(slot);
            case "D" -> code.dload(slot);
            default -> code.aload(slot);
        }
    }
}
