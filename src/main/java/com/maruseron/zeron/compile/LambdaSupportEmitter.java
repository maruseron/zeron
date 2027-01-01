package com.maruseron.zeron.compile;

import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.ast.SyntheticNames;
import com.maruseron.zeron.domain.BindingMutability;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.InferDescriptor;
import com.maruseron.zeron.domain.NeverDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeSubstitution;
import com.maruseron.zeron.domain.UnitDescriptor;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.DirectMethodHandleDesc;
import java.lang.constant.DynamicCallSiteDesc;
import java.lang.constant.MethodHandleDesc;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;

import static com.maruseron.zeron.compile.BytecodeEmitter.beginScope;
import static com.maruseron.zeron.compile.BytecodeEmitter.emitConversion;
import static com.maruseron.zeron.compile.BytecodeEmitter.emitEvidenceArguments;
import static com.maruseron.zeron.compile.BytecodeEmitter.emitExpr;
import static com.maruseron.zeron.compile.BytecodeEmitter.emitPop;
import static com.maruseron.zeron.compile.BytecodeEmitter.emitReifiedArguments;
import static com.maruseron.zeron.compile.BytecodeEmitter.emitUnitValue;
import static com.maruseron.zeron.compile.BytecodeEmitter.endScope;
import static com.maruseron.zeron.compile.BytecodeEmitter.evidenceFields;
import static com.maruseron.zeron.compile.BytecodeEmitter.toJavaMethodDescriptor;
import static com.maruseron.zeron.compile.BytecodeEmitter.withHiddenParameters;

final class LambdaSupportEmitter {
    static void emitFunctionReference(
            final CompilationContext context, final CodeBuilder composer, final Expr.Variable reference) {
        final var functionType = reference.specializedFunctionType();
        final var javaSam = reference.javaSamTarget();
        final var generatedInterface = javaSam == null
                ? TypeDescriptor.toJavaClassDesc(functionType)
                : TypeDescriptor.toJavaClassDesc(javaSam.interfaceType());
        final var samMethodType = javaSam == null
                ? (TypeDescriptor.isVoidResult(functionType.returnType())
                        ? toJavaMethodDescriptor(functionType).changeReturnType(ConstantDescs.CD_void)
                        : toJavaMethodDescriptor(functionType))
                : javaSam.erasedMethodType();
        final var instantiatedMethodType = javaSam == null ? samMethodType : javaSam.instantiatedMethodType();
        final var helper = context.lambdaPlan.functionReference(reference);
        if (helper == null) {
            throw new IllegalStateException("Missing specialization bridge for " + reference.resolvedFunctionName());
        }
        final var metafactoryType = MethodTypeDesc.of(
                ClassDesc.of("java.lang.invoke.CallSite"),
                ClassDesc.of("java.lang.invoke.MethodHandles$Lookup"),
                ConstantDescs.CD_String,
                ClassDesc.of("java.lang.invoke.MethodType"),
                ClassDesc.of("java.lang.invoke.MethodType"),
                ClassDesc.of("java.lang.invoke.MethodHandle"),
                ClassDesc.of("java.lang.invoke.MethodType"));
        final var metafactory = MethodHandleDesc.of(
                DirectMethodHandleDesc.Kind.STATIC,
                ClassDesc.of("java.lang.invoke.LambdaMetafactory"),
                "metafactory",
                metafactoryType.descriptorString());
        final var implementation = MethodHandleDesc.of(
                DirectMethodHandleDesc.Kind.STATIC,
                ClassDesc.of(helper.owner()),
                helper.helperName(),
                functionReferenceMethodType(helper).descriptorString());
        emitEvidenceArguments(context, composer, helper.evidenceArguments());
        emitReifiedArguments(context, composer, helper.reifiedArguments());
        final var capturedEvidence = java.util.Collections.nCopies(
                        helper.evidenceArguments().size(), ClassDesc.of("java.lang.invoke.MethodHandle"))
                .toArray(ClassDesc[]::new);
        final var capturedReified = java.util.Collections.nCopies(
                        helper.reifiedArguments().size(), RuntimeTypeDescriptorEmitter.DESCRIPTOR_CLASS)
                .toArray(ClassDesc[]::new);
        final var captured = new ClassDesc[capturedEvidence.length + capturedReified.length];
        System.arraycopy(capturedEvidence, 0, captured, 0, capturedEvidence.length);
        System.arraycopy(capturedReified, 0, captured, capturedEvidence.length, capturedReified.length);
        composer.invokedynamic(DynamicCallSiteDesc.of(
                metafactory,
                javaSam == null ? "invoke" : javaSam.methodName(),
                MethodTypeDesc.of(generatedInterface, captured),
                samMethodType,
                implementation,
                instantiatedMethodType));
        context.lastEmittedType = javaSam == null ? functionType : javaSam.interfaceType();
    }

    static void emitFunctionReferenceImplementation(
            final CompilationContext context,
            final CodeBuilder composer,
            final LambdaCompilationPlan.FunctionReference reference) {
        final var sourceType = reference.sourceType();
        final var targetType = reference.targetType();
        var slot = reference.evidenceArguments().size()
                + reference.reifiedArguments().size();
        for (int i = 0; i < targetType.arity(); i++) {
            final var parameterType = targetType.parameters().get(i);
            NominalTypeEmitter.loadLocal(context, composer, slot, parameterType);
            emitConversion(
                    context, composer, parameterType, sourceType.parameters().get(i));
            final var descriptor = TypeDescriptor.toJavaClassDesc(parameterType).descriptorString();
            slot += descriptor.equals("D") || descriptor.equals("J") ? 2 : 1;
        }
        final var owner = reference.declaration() == null
                ? context.metadata.functionOwner(reference.functionName())
                : context.metadata.functionOwner(reference.declaration());
        if (owner == null) {
            throw new IllegalStateException("Missing JVM owner for " + reference.functionName());
        }
        for (int index = 0; index < reference.evidenceArguments().size(); index++) {
            composer.aload(index);
        }
        var reifiedSlot = reference.evidenceArguments().size();
        for (int index = 0; index < reference.reifiedArguments().size(); index++) {
            composer.aload(reifiedSlot);
            reifiedSlot++;
        }
        final var targetEvidenceBase = slot;
        for (int index = 0; index < targetType.hiddenEvidenceCount(); index++) {
            composer.aload(targetEvidenceBase + index);
        }
        final var targetDescriptorBase = targetEvidenceBase + targetType.hiddenEvidenceCount();
        for (int index = 0; index < targetType.hiddenDescriptorCount(); index++) {
            composer.aload(targetDescriptorBase + index);
        }
        // The source declaration may be lowered to a `void` result while the target shape keeps the
        // reference form, so the bridge's own invocation has to follow the declaration. The
        // declaration's own type decides, not the erased reference type instantiated for the
        // function value: a generic source keeps its reference descriptor at every call site.
        final var declaration = reference.declaration();
        final var declaredType = declaration == null
                ? sourceType
                : declaration.typeDescriptor().returnType() instanceof InferDescriptor
                        ? context.symbols.getFunctionType(context.resolution.functionSymbolToken(declaration.name()))
                        : declaration.typeDescriptor();
        final var sourceEmitsVoid = declaration != null && UnitAbi.emitsVoidResult(context, declaration, declaredType);
        final var sourceDescriptor = toJavaMethodDescriptor(sourceType);
        composer.invokestatic(
                ClassDesc.of(owner),
                reference.functionName().substring(reference.functionName().lastIndexOf('.') + 1),
                withHiddenParameters(
                        sourceEmitsVoid ? sourceDescriptor.changeReturnType(ConstantDescs.CD_void) : sourceDescriptor,
                        reference.evidenceArguments().size() + targetType.hiddenEvidenceCount(),
                        reference.reifiedArguments().size() + targetType.hiddenDescriptorCount()));
        final var referenceSam = reference.javaSamTarget();
        final var voidReturn = referenceSam != null
                ? referenceSam.erasedMethodType().returnType().equals(ConstantDescs.CD_void)
                : TypeDescriptor.isVoidResult(targetType.returnType());
        if (voidReturn) {
            // A `void` host shape discards whatever the source produced. Before the ABI switch the
            // source still returns the `Unit` reference, so it must be dropped here; a `Unit` source
            // used to be skipped, which left a value on the stack at `return`.
            if (!sourceEmitsVoid) emitPop(context, composer, sourceType.returnType());
            composer.return_();
        } else if (sourceEmitsVoid) {
            // A reference-returning shape over a lowered source materializes the singleton.
            emitUnitValue(context, composer);
            composer.return_(TypeKind.fromDescriptor(
                    TypeDescriptor.toJavaClassDesc(targetType.returnType()).descriptorString()));
        } else {
            emitConversion(context, composer, sourceType.returnType(), targetType.returnType());
            composer.return_(TypeKind.fromDescriptor(
                    TypeDescriptor.toJavaClassDesc(targetType.returnType()).descriptorString()));
        }
    }

    /// ZEP-0199 stage 1: emit the lambda bodies, template factories, and function-reference helpers
    /// written in `owner` into that owner's class file. The call sites already name the owner, so
    /// no entry-holder hoisting or synthetic cross-package access bridge is needed for a lambda
    /// that stays in its declaring class.
    static void emitOwnedLambdaSupport(
            final CompilationContext context, final ClassBuilder classBuilder, final String owner) {
        for (final var lambda : context.lambdaPlan.lambdaImplementationsOwnedBy(owner)) {
            final var functionType = (FunctionDescriptor) lambda.getType();
            final var implementationParameters = new ArrayList<TypeDescriptor>();
            implementationParameters.addAll(context.lambdaPlan.captureTypes(lambda));
            final var evidenceFields = BytecodeEmitter.evidenceFields(
                    context, functionType.typeParameters(), "lambda", context.lambdaPlan.lambdaMethodName(lambda));
            final var template = context.lambdaPlan.lambdaTemplateFactoryName(lambda) != null;
            if (template) {
                implementationParameters.addAll(Collections.nCopies(
                        evidenceFields.size(), TypeDescriptor.ofName("java.lang.invoke.MethodHandle")));
            }
            implementationParameters.addAll(functionType.invocationParameters());
            if (!template) {
                implementationParameters.addAll(Collections.nCopies(
                        evidenceFields.size(), TypeDescriptor.ofName("java.lang.invoke.MethodHandle")));
            }
            implementationParameters.addAll(Collections.nCopies(
                    functionType.hiddenDescriptorCount(), RuntimeTypeDescriptorEmitter.DESCRIPTOR_TYPE));
            final var javaSam = lambda.javaSamTarget();
            final var voidReturn = javaSam == null
                    ? TypeDescriptor.isVoidResult(functionType.returnType())
                    : javaSam.erasedMethodType().returnType().equals(ConstantDescs.CD_void);
            classBuilder.withMethodBody(
                    context.lambdaPlan.lambdaMethodName(lambda),
                    toJavaMethodDescriptor(functionType, implementationParameters, voidReturn),
                    ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_SYNTHETIC,
                    composer -> emitLambdaImplementation(context, composer, lambda));
        }

        for (final var lambda : context.lambdaPlan.lambdaTemplateFactoriesOwnedBy(owner)) {
            classBuilder.withMethodBody(
                    context.lambdaPlan.lambdaTemplateFactoryName(lambda),
                    MethodTypeDesc.of(
                            ConstantDescs.CD_Object,
                            ConstantDescs.CD_Object.arrayType(),
                            ClassDesc.of("java.lang.invoke.MethodHandle").arrayType()),
                    ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_SYNTHETIC,
                    composer -> emitLambdaTemplateFactory(context, composer, lambda));
        }

        for (final var reference : context.lambdaPlan.functionReferencesOwnedBy(owner)) {
            classBuilder.withMethodBody(
                    reference.helperName(),
                    functionReferenceMethodType(reference),
                    ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_SYNTHETIC,
                    composer -> emitFunctionReferenceImplementation(context, composer, reference));
        }
    }

    static MethodTypeDesc functionReferenceMethodType(final LambdaCompilationPlan.FunctionReference reference) {
        final var parameters = new ArrayList<TypeDescriptor>();
        for (int index = 0; index < reference.evidenceArguments().size(); index++) {
            parameters.add(TypeDescriptor.ofName("java.lang.invoke.MethodHandle"));
        }
        for (int index = 0; index < reference.reifiedArguments().size(); index++) {
            parameters.add(RuntimeTypeDescriptorEmitter.DESCRIPTOR_TYPE);
        }
        parameters.addAll(reference.targetType().parameters());
        for (int index = 0; index < reference.targetType().hiddenEvidenceCount(); index++) {
            parameters.add(TypeDescriptor.ofName("java.lang.invoke.MethodHandle"));
        }
        for (int index = 0; index < reference.targetType().hiddenDescriptorCount(); index++) {
            parameters.add(RuntimeTypeDescriptorEmitter.DESCRIPTOR_TYPE);
        }
        // A Zeron shape with an exact-`Unit` result is `void`; a Java SAM decides by its own
        // erased method type, so a host method that literally returns the singleton keeps the
        // reference form.
        return toJavaMethodDescriptor(
                reference.targetType(),
                parameters,
                reference.javaSamTarget() != null
                        ? reference
                                .javaSamTarget()
                                .erasedMethodType()
                                .returnType()
                                .equals(ConstantDescs.CD_void)
                        : TypeDescriptor.isVoidResult(reference.targetType().returnType()));
    }

    static void emitLambdaImplementation(
            CompilationContext context, final CodeBuilder composer, final Expr.Lambda lambda) {
        if (!(lambda.getType() instanceof FunctionDescriptor functionType)) {
            throw new IllegalStateException("Lambda has no resolved function type");
        }

        final var captures = context.lambdaPlan.captures(lambda);
        final var javaSam = lambda.javaSamTarget();
        final var voidReturn = javaSam != null
                ? javaSam.erasedMethodType().returnType().equals(ConstantDescs.CD_void)
                : TypeDescriptor.isVoidResult(functionType.returnType());
        final var evidenceFields = BytecodeEmitter.evidenceFields(
                context, functionType.typeParameters(), "lambda", context.lambdaPlan.lambdaMethodName(lambda));

        final var methodHandleType = TypeDescriptor.ofName("java.lang.invoke.MethodHandle");
        final var template = context.lambdaPlan.lambdaTemplateFactoryName(lambda) != null;
        final var allParameters = new ArrayList<TypeDescriptor>();
        allParameters.addAll(context.lambdaPlan.captureTypes(lambda));
        if (template) {
            allParameters.addAll(Collections.nCopies(evidenceFields.size(), methodHandleType));
        }
        for (final var parameter : functionType.invocationParameters()) {
            allParameters.add(parameter);
        }
        if (!template) {
            allParameters.addAll(Collections.nCopies(evidenceFields.size(), methodHandleType));
        }
        allParameters.addAll(Collections.nCopies(
                functionType.hiddenDescriptorCount(), RuntimeTypeDescriptorEmitter.DESCRIPTOR_TYPE));
        final var previousOffset = context.localSlotOffset;
        final var previousReturnType = context.currentReturnType;
        final var previousLambdaImplementation = context.emittingLambdaImplementation;
        final var previousLambdaOwner = context.currentLambdaOwner;
        beginScope(context);
        context.localSlotOffset = 0;
        context.currentReturnType = functionType.returnType();
        context.emittingLambdaImplementation = true;
        context.currentLambdaOwner = context.lambdaPlan.lambdaOwner(lambda);
        try {
            for (int i = 0; i < captures.size(); i++) {
                final var capture = captures.get(i);
                final var captureType = context.lambdaPlan.captureTypes(lambda).get(i);
                context.symbols.declareSymbol(
                        SyntheticNames.SYNTHETIC_VAR, capture, captureType, BindingMutability.IMMUTABLE);
                context.symbols.define(capture);
            }
            if (template) {
                for (final var evidenceField : evidenceFields) {
                    context.symbols.declareSymbol(
                            SyntheticNames.SYNTHETIC_VAR,
                            evidenceField.token(),
                            methodHandleType,
                            BindingMutability.IMMUTABLE);
                    context.symbols.define(evidenceField.token());
                }
            }
            if (functionType.receiverType() != null) {
                final var receiverToken = lambda.receiverSymbolToken();
                if (receiverToken == null) {
                    throw new IllegalStateException("Receiver lambda has no receiver symbol.");
                }
                context.symbols.declareSymbol(
                        SyntheticNames.SYNTHETIC_VAR,
                        receiverToken,
                        functionType.receiverType(),
                        BindingMutability.IMMUTABLE);
                context.symbols.define(receiverToken);
            }
            final var lambdaParameters = lambda.parameterTokens();
            for (int i = 0; i < lambdaParameters.size(); i++) {
                final var param = lambdaParameters.get(i);
                final var parameterType = functionType.parameters().get(i);
                context.symbols.declareSymbol(
                        SyntheticNames.SYNTHETIC_VAR, param, parameterType, BindingMutability.IMMUTABLE);
                context.symbols.define(param);
            }
            if (!template) {
                for (final var evidenceField : evidenceFields) {
                    context.symbols.declareSymbol(
                            SyntheticNames.SYNTHETIC_VAR,
                            evidenceField.token(),
                            methodHandleType,
                            BindingMutability.IMMUTABLE);
                    context.symbols.define(evidenceField.token());
                }
            }
            for (final var parameter : functionType.typeParameters()) {
                if (!parameter.isReified()) continue;
                final var token = Expr.reifiedToken(parameter);
                context.symbols.declareSymbol(
                        SyntheticNames.SYNTHETIC_VAR,
                        token,
                        RuntimeTypeDescriptorEmitter.DESCRIPTOR_TYPE,
                        BindingMutability.IMMUTABLE);
                context.symbols.define(token);
            }

            if (lambda.body.size() == 1 && lambda.body.getFirst() instanceof Stmt.Return ret) {
                if (ret.value() == null) {
                    if (!voidReturn) {
                        emitUnitValue(context, composer);
                        context.lastEmittedType = TypeDescriptor.ofUnit();
                    }
                } else {
                    emitExpr(context, composer, ret.value());
                }
                if (voidReturn) {
                    if (ret.value() != null) emitPop(context, composer, context.lastEmittedType);
                    composer.return_();
                } else if (context.lastEmittedType instanceof NeverDescriptor) {
                    // A Never expression cannot produce a return value; keep the stack valid for
                    // the verifier while preserving the fact that the path cannot complete.
                    composer.aconst_null();
                    composer.athrow();
                } else {
                    emitConversion(context, composer, context.lastEmittedType, functionType.returnType());
                    composer.return_(TypeKind.fromDescriptor(TypeDescriptor.toJavaClassDesc(functionType.returnType())
                            .descriptorString()));
                }
            } else {
                StatementEmitter.emitStmts(context, composer, lambda.body);
                if (voidReturn) {
                    composer.return_();
                } else {
                    if (functionType.returnType() instanceof UnitDescriptor) {
                        emitUnitValue(context, composer);
                    }
                    composer.return_(TypeKind.fromDescriptor(TypeDescriptor.toJavaClassDesc(functionType.returnType())
                            .descriptorString()));
                }
            }
        } finally {
            endScope(context);
            context.localSlotOffset = previousOffset;
            context.currentReturnType = previousReturnType;
            context.emittingLambdaImplementation = previousLambdaImplementation;
            context.currentLambdaOwner = previousLambdaOwner;
        }
    }

    static void emitLambdaTemplateFactory(
            final CompilationContext context, final CodeBuilder composer, final Expr.Lambda lambda) {
        final var functionType = (FunctionDescriptor) lambda.getType();
        final var erasedFunctionType = (FunctionDescriptor) TypeSubstitution.erase(functionType);
        final var samType = erasedFunctionType.withHiddenSlots(0, 0);
        // The template factory creates the same shape the lambda implementation implements, so a
        // `Unit` result is `void` here as well (ZEP-0198 stage 6).
        final var samDescriptor = TypeDescriptor.isVoidResult(samType.returnType())
                ? toJavaMethodDescriptor(samType).changeReturnType(ConstantDescs.CD_void)
                : toJavaMethodDescriptor(samType);
        final var captures = context.lambdaPlan.captureTypes(lambda);
        final var evidenceCount = BytecodeEmitter.evidenceFields(
                        context, functionType.typeParameters(), "lambda", context.lambdaPlan.lambdaMethodName(lambda))
                .size();
        final var methodHandleType = ClassDesc.of("java.lang.invoke.MethodHandle");
        final var invokedParameters = new ArrayList<ClassDesc>();
        for (int index = 0; index < captures.size(); index++) {
            composer.aload(0);
            composer.loadConstant(Integer.valueOf(index));
            composer.aaload();
            BytecodeEmitter.emitConversion(context, composer, TypeDescriptor.ofAny(), captures.get(index));
            invokedParameters.add(TypeDescriptor.toJavaClassDesc(captures.get(index)));
        }
        for (int index = 0; index < evidenceCount; index++) {
            composer.aload(1);
            composer.loadConstant(Integer.valueOf(index));
            composer.aaload();
            composer.checkcast(methodHandleType);
            invokedParameters.add(methodHandleType);
        }

        final var implementationParameters = new ArrayList<TypeDescriptor>(captures);
        implementationParameters.addAll(
                Collections.nCopies(evidenceCount, TypeDescriptor.ofName("java.lang.invoke.MethodHandle")));
        implementationParameters.addAll(erasedFunctionType.invocationParameters());
        final var implementation = MethodHandleDesc.of(
                DirectMethodHandleDesc.Kind.STATIC,
                ClassDesc.of(context.lambdaPlan.lambdaOwner(lambda)),
                context.lambdaPlan.lambdaMethodName(lambda),
                (TypeDescriptor.isVoidResult(samType.returnType())
                                ? toJavaMethodDescriptor(samType, implementationParameters)
                                        .changeReturnType(ConstantDescs.CD_void)
                                : toJavaMethodDescriptor(samType, implementationParameters))
                        .descriptorString());
        final var metafactoryType = MethodTypeDesc.of(
                ClassDesc.of("java.lang.invoke.CallSite"),
                ClassDesc.of("java.lang.invoke.MethodHandles$Lookup"),
                ConstantDescs.CD_String,
                ClassDesc.of("java.lang.invoke.MethodType"),
                ClassDesc.of("java.lang.invoke.MethodType"),
                ClassDesc.of("java.lang.invoke.MethodHandle"),
                ClassDesc.of("java.lang.invoke.MethodType"));
        final var metafactory = MethodHandleDesc.of(
                DirectMethodHandleDesc.Kind.STATIC,
                ClassDesc.of("java.lang.invoke.LambdaMetafactory"),
                "metafactory",
                metafactoryType.descriptorString());
        composer.invokedynamic(DynamicCallSiteDesc.of(
                metafactory,
                "invoke",
                MethodTypeDesc.of(TypeDescriptor.toJavaClassDesc(samType), invokedParameters),
                samDescriptor,
                implementation,
                samDescriptor));
        composer.areturn();
    }

    static void emitNullableFunctionAdapterImplementation(
            CompilationContext context,
            final CodeBuilder composer,
            final FunctionDescriptor sourceType,
            final FunctionDescriptor targetType) {
        final var targetVoid = TypeDescriptor.isVoidResult(targetType.returnType());
        final var nullValue = composer.newLabel();
        composer.aload(0);
        composer.invokestatic(
                ClassDesc.of("java.util.Objects"),
                "isNull",
                MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
        composer.ifne(nullValue);
        composer.aload(0);
        emitFunctionAdapter(context, composer, sourceType, targetType);
        if (targetVoid) {
            composer.return_();
        } else {
            composer.return_(TypeKind.fromDescriptor(
                    TypeDescriptor.toJavaClassDesc(targetType).descriptorString()));
        }
        composer.labelBinding(nullValue);
        if (targetVoid) {
            composer.return_();
        } else {
            composer.aconst_null();
            composer.return_(TypeKind.fromDescriptor(
                    TypeDescriptor.toJavaClassDesc(targetType).descriptorString()));
        }
    }

    static void emitFunctionAdapter(
            CompilationContext context,
            final CodeBuilder composer,
            final FunctionDescriptor sourceType,
            final FunctionDescriptor targetType) {
        final var sourceInterface = TypeDescriptor.toJavaClassDesc(sourceType);
        final var targetInterface = TypeDescriptor.toJavaClassDesc(targetType);
        final var targetVoid = TypeDescriptor.isVoidResult(targetType.returnType());
        final var targetMethodType = targetVoid
                ? toJavaMethodDescriptor(targetType).changeReturnType(ConstantDescs.CD_void)
                : toJavaMethodDescriptor(targetType);
        final var adapterName = context.lambdaPlan.adapterName(sourceType, targetType) != null
                ? context.lambdaPlan.adapterName(sourceType, targetType)
                : context.lambdaPlan.ensureAdapterName(sourceType, targetType);
        final var implementationParameters = new ArrayList<TypeDescriptor>();
        implementationParameters.add(sourceType);
        implementationParameters.addAll(targetType.invocationParameters());
        final var metafactoryType = MethodTypeDesc.of(
                ClassDesc.of("java.lang.invoke.CallSite"),
                ClassDesc.of("java.lang.invoke.MethodHandles$Lookup"),
                ConstantDescs.CD_String,
                ClassDesc.of("java.lang.invoke.MethodType"),
                ClassDesc.of("java.lang.invoke.MethodType"),
                ClassDesc.of("java.lang.invoke.MethodHandle"),
                ClassDesc.of("java.lang.invoke.MethodType"));
        final var metafactory = MethodHandleDesc.of(
                DirectMethodHandleDesc.Kind.STATIC,
                ClassDesc.of("java.lang.invoke.LambdaMetafactory"),
                "metafactory",
                metafactoryType.descriptorString());
        final var implementation = MethodHandleDesc.of(
                DirectMethodHandleDesc.Kind.STATIC,
                ClassDesc.of(context.lambdaPlan.adapterHolder()),
                adapterName,
                (targetVoid
                                ? toJavaMethodDescriptor(targetType, implementationParameters)
                                        .changeReturnType(ConstantDescs.CD_void)
                                : toJavaMethodDescriptor(targetType, implementationParameters))
                        .descriptorString());
        composer.invokedynamic(DynamicCallSiteDesc.of(
                metafactory,
                "invoke",
                MethodTypeDesc.of(targetInterface, sourceInterface),
                targetMethodType,
                implementation,
                targetMethodType));
    }

    /// ZEP-0199 stage 2: emit each canonical adapter once into the artifact's entry holder. The
    /// loops keep growing the plan because an adapter body can require another erased conversion;
    /// nullable adapters are emitted after the plain adapters they call.
    static void emitCanonicalAdapterMethods(final CompilationContext context, final ClassBuilder classBuilder) {
        final var emitted = new HashSet<String>();
        while (true) {
            var emittedAny = false;
            final var adapters = context.lambdaPlan.adapters().stream()
                    .sorted(Comparator.comparing(LambdaCompilationPlan.FunctionAdapter::name))
                    .toList();
            for (final var adapter : adapters) {
                if (!emitted.add(adapter.name())) continue;
                emitFunctionAdapterMethod(context, classBuilder, adapter);
                emittedAny = true;
            }
            final var nullableAdapters = context.lambdaPlan.nullableAdapters().stream()
                    .sorted(Comparator.comparing(LambdaCompilationPlan.NullableFunctionAdapter::name))
                    .toList();
            for (final var adapter : nullableAdapters) {
                if (!emitted.add(adapter.name())) continue;
                emitNullableFunctionAdapterMethod(context, classBuilder, adapter);
                emittedAny = true;
            }
            if (!emittedAny) return;
        }
    }

    private static void emitFunctionAdapterMethod(
            final CompilationContext context,
            final ClassBuilder classBuilder,
            final LambdaCompilationPlan.FunctionAdapter adapter) {
        final var sourceType = adapter.source();
        final var targetType = adapter.target();
        final var parameters = new ArrayList<TypeDescriptor>();
        parameters.add(sourceType);
        parameters.addAll(targetType.invocationParameters());
        final var witnessCount =
                BytecodeEmitter.witnessSlots(context, sourceType).size();
        final var reifiedCount = BytecodeEmitter.reifiedSlots(sourceType).size();
        final var adapterDescriptor = BytecodeEmitter.withHiddenParameters(
                toJavaMethodDescriptor(targetType, parameters), witnessCount, reifiedCount);
        final var loweredAdapterDescriptor = TypeDescriptor.isVoidResult(targetType.returnType())
                ? adapterDescriptor.changeReturnType(ConstantDescs.CD_void)
                : adapterDescriptor;
        classBuilder.withMethodBody(
                adapter.name(),
                loweredAdapterDescriptor,
                ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_SYNTHETIC,
                composer -> emitFunctionAdapterImplementation(
                        context, composer, sourceType, targetType, witnessCount, reifiedCount));
    }

    private static void emitNullableFunctionAdapterMethod(
            final CompilationContext context,
            final ClassBuilder classBuilder,
            final LambdaCompilationPlan.NullableFunctionAdapter adapter) {
        final var sourceClass = TypeDescriptor.toJavaClassDesc(adapter.source());
        final var targetClass = TypeDescriptor.toJavaClassDesc(adapter.target());
        classBuilder.withMethodBody(
                adapter.name(),
                MethodTypeDesc.of(targetClass, sourceClass),
                ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_SYNTHETIC,
                composer -> emitNullableFunctionAdapterImplementation(
                        context, composer, adapter.source(), adapter.target()));
    }

    static void emitFunctionAdapterImplementation(
            final CompilationContext context,
            final CodeBuilder composer,
            final FunctionDescriptor sourceType,
            final FunctionDescriptor targetType,
            final int witnessCount,
            final int reifiedCount) {
        composer.aload(0);
        var slot = 1;
        final var targetParameters = targetType.invocationParameters();
        final var sourceParameters = sourceType.invocationParameters();
        for (int i = 0; i < targetParameters.size(); i++) {
            final var targetParameter = targetParameters.get(i);
            NominalTypeEmitter.loadLocal(context, composer, slot, targetParameter);
            emitConversion(context, composer, targetParameter, sourceParameters.get(i));
            final var descriptor =
                    TypeDescriptor.toJavaClassDesc(targetParameter).descriptorString();
            slot += descriptor.equals("D") || descriptor.equals("J") ? 2 : 1;
        }
        for (var hidden = 0; hidden < witnessCount + reifiedCount; hidden++) {
            composer.aload(slot++);
        }
        final var sourceReturn = sourceType.returnType();
        final var targetReturn = targetType.returnType();
        final var sourceVoid = TypeDescriptor.isVoidResult(sourceReturn);
        final var targetVoid = TypeDescriptor.isVoidResult(targetReturn);
        composer.invokeinterface(
                TypeDescriptor.toJavaClassDesc(sourceType),
                "invoke",
                BytecodeEmitter.withHiddenParameters(
                        sourceVoid
                                ? toJavaMethodDescriptor(sourceType).changeReturnType(ConstantDescs.CD_void)
                                : toJavaMethodDescriptor(sourceType),
                        witnessCount,
                        reifiedCount));
        if (targetVoid) {
            if (!sourceVoid) emitPop(context, composer, sourceReturn);
            composer.return_();
            return;
        }
        if (sourceVoid) {
            // The source produced no value, but the target shape returns a reference. The only
            // exact-`Unit` source in that case is materialized here (ZEP-0198 §3).
            emitUnitValue(context, composer);
            composer.return_(TypeKind.fromDescriptor(
                    TypeDescriptor.toJavaClassDesc(targetReturn).descriptorString()));
            return;
        }
        if (sourceReturn instanceof NeverDescriptor) {
            if (!(targetReturn instanceof NeverDescriptor)) {
                composer.aconst_null();
            }
        } else if (targetReturn instanceof NeverDescriptor) {
            emitPop(context, composer, sourceReturn);
        } else {
            emitConversion(context, composer, sourceReturn, targetReturn);
        }
        composer.return_(TypeKind.fromDescriptor(
                TypeDescriptor.toJavaClassDesc(targetReturn).descriptorString()));
    }
}
