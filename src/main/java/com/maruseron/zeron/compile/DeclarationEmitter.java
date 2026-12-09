package com.maruseron.zeron.compile;

import com.maruseron.zeron.ast.*;
import com.maruseron.zeron.domain.*;
import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.scan.TokenType;

import java.lang.classfile.*;
import java.lang.classfile.attribute.ConstantValueAttribute;
import java.lang.classfile.attribute.SignatureAttribute;
import java.lang.constant.*;
import java.util.*;

import static com.maruseron.zeron.compile.BytecodeEmitter.*;

final class DeclarationEmitter {
    static void generateClass(CompilationContext context, final ClassBuilder classBuilder,
                               final List<Stmt> declarations,
                               final boolean entryHolder ){
        var hasLaunchableMain = false;
        var hasLaunchableMainWithArguments = false;
        for (final var declaration : declarations) {
            switch (declaration) {
                case Stmt.Var(Token name, _, _, _, _) -> {
                    final var variable = (Stmt.Var) declaration;
                    final var type = context.symbols.getSymbol(context.resolution.topLevelValueSymbol(
                            variable)).type();
                    final var constantValue = context.initializationPlan.constantValues().get(variable);
                    classBuilder.withField(
                            name.lexeme(),
                            TypeDescriptor.toJavaClassDesc(type),
                            fieldBuilder -> {
                                final var flags = ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC
                                        | (constantValue == null ? 0 : ClassFile.ACC_FINAL);
                                fieldBuilder.withFlags(flags);
                                if (constantValue != null) {
                                    fieldBuilder.with(ConstantValueAttribute.of(constantValue));
                                }
                            });
                    if (constantValue == null) {
                        classBuilder.withField(initializedFlagFieldName(name.lexeme()),
                                ConstantDescs.CD_boolean,
                                fieldBuilder -> fieldBuilder.withFlags(
                                        ClassFile.ACC_PRIVATE | ClassFile.ACC_STATIC));
                    }
                    generateTopLevelValueMethods(context, classBuilder, variable, type, constantValue);
                }
                case Stmt.FunctionDeclaration function -> {
                    if (function instanceof Stmt.Function source
                            && context.metadata.isClassHktImplementationHelper(source)) continue;
                    final var name = function.name();
                    final var parameters = function.parameters();
                    final var typeDescriptor = function.typeDescriptor();
                    final var sourceFunction = function instanceof Stmt.Function source ? source : null;
                    final var extensionMethod = function instanceof Stmt.ExtensionMethod extension
                            ? extension : null;
                    final var externalFunction = function instanceof Stmt.ExternalFunction external
                            ? external
                            : null;
                    final var functionType = function.typeDescriptor().returnType() instanceof InferDescriptor
                            ? context.symbols.getFunctionType(context.resolution.functionSymbolToken(name))
                            : function.typeDescriptor();
                    final var newtypeReceiver = extensionMethod != null
                            && NewtypeRepresentations.isNewtype(extensionMethod.receiverType()
                                    instanceof NominalDescriptor nominal ? nominal.name()
                                    : extensionMethod.receiverType() instanceof GenericDescriptor generic
                                            ? generic.baseType().name() : "")
                            || sourceFunction != null
                                    && isNewtypeWitnessHelper(context, sourceFunction);
                    final var emittedFunctionType = newtypeReceiver
                            ? (FunctionDescriptor) NewtypeRepresentations.resolve(functionType)
                            : functionType;
                    final var witnessSlots = BytecodeEmitter.witnessSlots(context, typeDescriptor);
                    final var reifiedSlots = BytecodeEmitter.reifiedSlots(typeDescriptor);
                    final var methodDescriptor = BytecodeEmitter.withEvidenceParameters(
                            toJavaMethodDescriptor(emittedFunctionType), witnessSlots.size());
                    final var completeMethodDescriptor = BytecodeEmitter.withReifiedParameters(
                            methodDescriptor, reifiedSlots.size());
                    final var launchableEntryMain = entryHolder && name.lexeme().equals("main")
                            && functionType.returnType() instanceof UnitDescriptor
                            && (functionType.parameters().isEmpty()
                                || functionType.parameters().size() == 1
                                    && functionType.parameters().getFirst() instanceof ArrayDescriptor array
                                    && array.elementType() instanceof StringDescriptor);
                    // The declaration and the generated runner read the same policy, so a stage that
                    // flips the entry result cannot leave them disagreeing. The entry is lowered by
                    // its own surface predicate rather than the ordinary declaration one.
                    final var loweredFunction = launchableEntryMain
                            ? UnitAbi.entryResultDescriptor().equals(ConstantDescs.CD_void)
                            : UnitAbi.emitsVoidResult(context, function, emittedFunctionType);
                    final var emittedMethodDescriptor = launchableEntryMain
                            ? completeMethodDescriptor.changeReturnType(UnitAbi.entryResultDescriptor())
                            : loweredFunction
                                    ? completeMethodDescriptor.changeReturnType(
                                            ConstantDescs.CD_void)
                                    : completeMethodDescriptor;
                    if (entryHolder && name.lexeme().equals("main")
                            && functionType.parameters().isEmpty()
                            && functionType.returnType() instanceof UnitDescriptor) {
                        hasLaunchableMain = true;
                    }
                    if (entryHolder && name.lexeme().equals("main")
                            && functionType.parameters().size() == 1
                            && functionType.parameters().getFirst() instanceof ArrayDescriptor array
                            && array.elementType() instanceof StringDescriptor
                            && functionType.returnType() instanceof UnitDescriptor) {
                        hasLaunchableMainWithArguments = true;
                    }
                    classBuilder.withMethod(
                            name.lexeme(),
                            emittedMethodDescriptor,
                            ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_FINAL,
                            methodBuilder -> {
                                final var signature = ClassSignatureEmitter.methodSignature(
                                        newtypeReceiver ? emittedFunctionType : typeDescriptor);
                                if (signature != null && witnessSlots.isEmpty() && reifiedSlots.isEmpty()) {
                                    methodBuilder.with(SignatureAttribute.of(
                                            methodBuilder.constantPool().utf8Entry(signature)));
                                }
                                methodBuilder.withCode(composer -> {
                                    beginScope(context);
                                    final var previousReturnType = context.currentReturnType;
                                    final var previousResultIsVoid = context.currentResultIsVoid;
                                    context.currentReturnType = emittedFunctionType.returnType();
                                    context.currentResultIsVoid = loweredFunction;
                                    final var paramTypes = emittedFunctionType.parameters();
                                    for (int i = 0; i < parameters.size(); i++) {
                                        context.symbols.declareSymbol(declaration, parameters.get(i), paramTypes.get(i),
                                                BindingMutability.IMMUTABLE);
                                        context.symbols.define(parameters.get(i));
                                    }
                                    for (final var witnessToken : witnessSlots) {
                                        context.symbols.declareSymbol(declaration, witnessToken,
                                                TypeDescriptor.ofName("java.lang.invoke.MethodHandle"),
                                                BindingMutability.IMMUTABLE);
                                        context.symbols.define(witnessToken);
                                    }
                                    BytecodeEmitter.declareReifiedSlots(context, declaration,
                                            typeDescriptor.typeParameters());
                                    //currentFunction = new FunctionModel(name.lexeme(), functionType);
                                    final var binding = externalFunction == null
                                            ? null
                                            : context.resolution.externalFunctionBinding(externalFunction);
                                    composer.transforming(
                                        (builder, element) -> {
                                            /*if (element instanceof Instruction i) {
                                                currentFunction.add(i, i.opcode().kind(), null, null, null);
                                            }*/
                                            builder.with(element);
                                        },
                                        builder -> {
                                            if (externalFunction != null) {
                                                emitExternalFunction(context, builder,
                                                        externalFunction.typeDescriptor(), binding,
                                                        loweredFunction);
                                            } else if (extensionMethod != null) {
                                                StatementEmitter.emitStmts(context, builder, extensionMethod.body());
                                            } else {
                                                StatementEmitter.emitStmts(context, builder, sourceFunction.body());
                                            }
                                        });
                                    if (externalFunction == null
                                            && functionType.returnType() instanceof UnitDescriptor) {
                                        if (loweredFunction) {
                                            composer.return_();
                                        } else {
                                            emitUnitValue(context, composer);
                                            composer.areturn();
                                        }
                                    }
                                    endScope(context);
                                    context.currentReturnType = previousReturnType;
                                    context.currentResultIsVoid = previousResultIsVoid;
                                    //Zeron.debug(currentFunction.toString());
                                });
                            });
                    if (!witnessSlots.isEmpty() || !reifiedSlots.isEmpty()) {
                        final var bridgeType = (FunctionDescriptor) TypeSubstitution.erase(functionType);
                        classBuilder.withMethod(name.lexeme(), toJavaMethodDescriptor(bridgeType),
                                ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_SYNTHETIC,
                                methodBuilder -> {
                                    final var signature = ClassSignatureEmitter.methodSignature(functionType);
                                    if (signature != null) {
                                        methodBuilder.with(SignatureAttribute.of(
                                                methodBuilder.constantPool().utf8Entry(signature)));
                                    }
                                    methodBuilder.withCode(BytecodeEmitter::emitEvidenceUnavailable);
                                });
                    }
                    emitDefaultArgumentWrappers(context, classBuilder, function, functionType,
                            witnessSlots.size(), reifiedSlots.size());
                    if (sourceFunction != null) {
                        generateHktImplementationBridge(context, classBuilder,
                                ClassDesc.of(context.currentHolderName), sourceFunction,
                                context.metadata.hktBridgeSignature(sourceFunction));
                    }
                }
                default -> {}
            }
        }

        final var entryPoint = context.resolution.entryPoint();
        if (entryHolder && entryPoint != null) {
            final var passArguments = entryPoint.passArguments();
            final var valueType = entryPoint.valueType();
            final var erasedValueType = TypeSubstitution.erase(valueType);
            final var valueClass = TypeDescriptor.toJavaClassDesc(erasedValueType);
            classBuilder.withMethodBody(
                    "main",
                    MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String.arrayType()),
                    ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC,
                    composer -> {
                        final var handlesAwait = entryPoint.awaits();
                        final var entrySupport = ClassDesc.of("zeron.runtime.EntrySupport");
                        final Label start;
                        final Label end;
                        final Label handler;
                        final Label done;
                        if (handlesAwait) {
                            composer.ldc(ClassDesc.of(context.currentHolderName));
                            composer.invokestatic(entrySupport, "pushAwaitHandler",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Class));
                            start = composer.newLabel();
                            end = composer.newLabel();
                            handler = composer.newLabel();
                            done = composer.newLabel();
                            composer.labelBinding(start);
                        } else {
                            start = null;
                            end = null;
                            handler = null;
                            done = null;
                        }
                        final var mainResult = UnitAbi.entryResultDescriptor();
                        if (passArguments) composer.aload(0);
                        if (entryPoint.runEvidence() == null) {
                            composer.invokestatic(composer.constantPool().methodRefEntry(
                                    ClassDesc.of(context.currentHolderName),
                                    "main",
                                    MethodTypeDesc.of(mainResult, passArguments
                                            ? List.of(ConstantDescs.CD_Object.arrayType())
                                            : List.of())));
                            if (!mainResult.equals(ConstantDescs.CD_void)) composer.pop();
                        } else {
                            composer.invokestatic(composer.constantPool().methodRefEntry(
                                    ClassDesc.of(context.currentHolderName),
                                    "main",
                                    MethodTypeDesc.of(valueClass, passArguments
                                            ? List.of(ConstantDescs.CD_Object.arrayType())
                                            : List.of())));
                            final var kind = TypeKind.fromDescriptor(valueClass.descriptorString());
                            composer.storeLocal(kind, 1);
                            emitEvidenceArguments(context, composer, List.of(entryPoint.runEvidence()));
                            composer.loadLocal(kind, 1);
                            composer.invokevirtual(ClassDesc.of("java.lang.invoke.MethodHandle"), "invoke",
                                    MethodTypeDesc.of(mainResult, valueClass));
                            if (!mainResult.equals(ConstantDescs.CD_void)) composer.pop();
                        }
                        if (handlesAwait) {
                            composer.invokestatic(entrySupport, "popAwaitHandler", emptyVoidMethod());
                            composer.goto_(done);
                            composer.labelBinding(end);
                            composer.labelBinding(handler);
                            composer.invokestatic(entrySupport, "popAwaitHandler", emptyVoidMethod());
                            composer.athrow();
                            composer.labelBinding(done);
                            composer.exceptionCatch(start, end, handler, ConstantDescs.CD_Throwable);
                        }
                        composer.return_();
                    });
        }

        if (entryHolder && !context.initializationPlan.order().isEmpty()) {
            // Only non-constant values keep an initializer. Accessors in holders other than the
            // entry holder call this method to trigger the entry holder's class initialization.
            classBuilder.withMethodBody("$zeron$initialize", emptyVoidMethod(),
                    ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, composer -> composer.return_());
            classBuilder.withMethodBody(
                    "<clinit>",
                    emptyVoidMethod(),
                    ClassFile.ACC_STATIC,
                    composer -> {
                        for (final var value : context.initializationPlan.order()) {
                            composer.invokestatic(ClassDesc.of(context.metadata.declarationOwner(value, context.currentHolderName)),
                                    context.initializationPlan.initializerNames().get(value), emptyVoidMethod());
                        }
                        composer.return_();
                    });
        }

                if (entryHolder) for (final var lambda : context.lambdaPlan.lambdaImplementations()) {
                    final var functionType = (FunctionDescriptor) lambda.getType();
                    final var implementationParameters = new ArrayList<TypeDescriptor>();
                    implementationParameters.addAll(context.lambdaPlan.captureTypes(lambda));
                    final var evidenceFields = BytecodeEmitter.evidenceFields(
                            context, functionType.typeParameters(), "lambda",
                            context.lambdaPlan.lambdaMethodName(lambda));
                    final var template = context.lambdaPlan.lambdaTemplateFactoryName(lambda) != null;
                    if (template) {
                        implementationParameters.addAll(Collections.nCopies(evidenceFields.size(),
                                TypeDescriptor.ofName("java.lang.invoke.MethodHandle")));
                    }
                    implementationParameters.addAll(functionType.invocationParameters());
                    if (!template) {
                        implementationParameters.addAll(Collections.nCopies(evidenceFields.size(),
                                TypeDescriptor.ofName("java.lang.invoke.MethodHandle")));
                    }
                    implementationParameters.addAll(Collections.nCopies(
                            functionType.hiddenDescriptorCount(),
                            RuntimeTypeDescriptorEmitter.DESCRIPTOR_TYPE));
                    final var javaSam = lambda.javaSamTarget();
                    // A Zeron `Unit` shape is `invoke(…)V`; a Java SAM decides by its own erased
                    // result, so a host SAM that literally returns the singleton keeps the
                    // reference form (ZEP-0198 stage 6).
                    final var voidReturn = javaSam == null
                            ? TypeDescriptor.isVoidResult(functionType.returnType())
                            : javaSam.erasedMethodType().returnType().equals(ConstantDescs.CD_void);
                    classBuilder.withMethodBody(
                        context.lambdaPlan.lambdaMethodName(lambda),
                        toJavaMethodDescriptor(functionType, implementationParameters, voidReturn),
                        ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_SYNTHETIC,
                        composer -> LambdaSupportEmitter.emitLambdaImplementation(context, composer, lambda));
                }

                if (entryHolder) for (final var lambda : context.lambdaPlan.lambdaImplementations()) {
                    final var factoryName = context.lambdaPlan.lambdaTemplateFactoryName(lambda);
                    if (factoryName == null) continue;
                    classBuilder.withMethodBody(factoryName,
                            MethodTypeDesc.of(ConstantDescs.CD_Object,
                                    ConstantDescs.CD_Object.arrayType(),
                                    ClassDesc.of("java.lang.invoke.MethodHandle").arrayType()),
                            ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_SYNTHETIC,
                            composer -> LambdaSupportEmitter.emitLambdaTemplateFactory(
                                    context, composer, lambda));
                }

                emitFunctionAdapters(context, classBuilder);

                    if (entryHolder) for (final var adapter : context.lambdaPlan.nullableAdapters()) {
                        final var sourceType = adapter.source();
                        final var targetType = adapter.target();
                        final var sourceClass = TypeDescriptor.toJavaClassDesc(sourceType);
                        final var targetClass = TypeDescriptor.toJavaClassDesc(targetType);
                        classBuilder.withMethodBody(
                            adapter.name(),
                            MethodTypeDesc.of(targetClass, sourceClass),
                            ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_SYNTHETIC,
                            composer -> LambdaSupportEmitter.emitNullableFunctionAdapterImplementation(context, 
                                composer, sourceType, targetType));
                    }

                    if (entryHolder) for (final var reference : context.lambdaPlan.functionReferences()) {
                        classBuilder.withMethodBody(
                                reference.helperName(),
                                LambdaSupportEmitter.functionReferenceMethodType(reference),
                                ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_SYNTHETIC,
                                composer -> LambdaSupportEmitter.emitFunctionReferenceImplementation(context, composer, reference));
                    }
    }

    static void generateClassHktImplementationHelper(final CompilationContext context,
                                                    final ClassBuilder classBuilder,
                                                    final Stmt.Function function) {
        final var typeDescriptor = function.typeDescriptor();
        final var witnessSlots = BytecodeEmitter.witnessSlots(context, typeDescriptor);
        final var reifiedSlots = BytecodeEmitter.reifiedSlots(typeDescriptor);
        final var lowered = UnitAbi.emitsVoidResult(function, typeDescriptor);
        final var methodDescriptor = lowered
                ? BytecodeEmitter.withHiddenParameters(
                        toJavaMethodDescriptor(typeDescriptor), witnessSlots.size(), reifiedSlots.size())
                        .changeReturnType(ConstantDescs.CD_void)
                : BytecodeEmitter.withHiddenParameters(
                        toJavaMethodDescriptor(typeDescriptor), witnessSlots.size(), reifiedSlots.size());
        classBuilder.withMethod(function.name().lexeme(), methodDescriptor,
                ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_SYNTHETIC,
                methodBuilder -> {
                    final var signature = ClassSignatureEmitter.methodSignature(typeDescriptor);
                    if (signature != null && witnessSlots.isEmpty() && reifiedSlots.isEmpty()) {
                        methodBuilder.with(SignatureAttribute.of(
                                methodBuilder.constantPool().utf8Entry(signature)));
                    }
                    methodBuilder.withCode(composer -> {
                        beginScope(context);
                        final var previousReturnType = context.currentReturnType;
                        final var previousResultIsVoid = context.currentResultIsVoid;
                        context.currentReturnType = typeDescriptor.returnType();
                        context.currentResultIsVoid = lowered;
                        for (int i = 0; i < function.parameters().size(); i++) {
                            final var parameter = function.parameters().get(i);
                            context.symbols.declareSymbol(function, parameter,
                                    typeDescriptor.parameters().get(i), BindingMutability.IMMUTABLE);
                            context.symbols.define(parameter);
                        }
                        for (final var witnessToken : witnessSlots) {
                            context.symbols.declareSymbol(function, witnessToken,
                                    TypeDescriptor.ofName("java.lang.invoke.MethodHandle"),
                                    BindingMutability.IMMUTABLE);
                            context.symbols.define(witnessToken);
                        }
                        BytecodeEmitter.declareReifiedSlots(context, function,
                                typeDescriptor.typeParameters());
                        StatementEmitter.emitStmts(context, composer, function.body());
                        if (typeDescriptor.returnType() instanceof UnitDescriptor) {
                            if (lowered) {
                                composer.return_();
                            } else {
                                emitUnitValue(context, composer);
                                composer.areturn();
                            }
                        }
                        endScope(context);
                        context.currentReturnType = previousReturnType;
                        context.currentResultIsVoid = previousResultIsVoid;
                    });
                });
        if (!witnessSlots.isEmpty() || !reifiedSlots.isEmpty()) {
            final var bridgeType = (FunctionDescriptor) TypeSubstitution.erase(typeDescriptor);
            classBuilder.withMethod(function.name().lexeme(), toJavaMethodDescriptor(bridgeType),
                    ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_SYNTHETIC,
                    methodBuilder -> methodBuilder.withCode(BytecodeEmitter::emitEvidenceUnavailable));
        }
        generateHktImplementationBridge(context, classBuilder,
                ClassDesc.of(context.metadata.functionOwner(function)), function,
                context.metadata.hktBridgeSignature(function));
        emitDefaultArgumentWrappers(context, classBuilder, function, typeDescriptor,
                witnessSlots.size(), reifiedSlots.size());
    }

    static void emitFunctionAdapters(final CompilationContext context, final ClassBuilder classBuilder) {
        var adapterIndex = 0;
        while (adapterIndex < context.lambdaPlan.adapters().size()) {
            final var adapter = context.lambdaPlan.adapters().get(adapterIndex++);
            final var sourceType = adapter.source();
            final var targetType = adapter.target();
            final var parameters = new ArrayList<TypeDescriptor>();
            parameters.add(sourceType);
            parameters.addAll(targetType.invocationParameters());
            final var witnessCount = BytecodeEmitter.witnessSlots(context, sourceType).size();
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
                    composer -> LambdaSupportEmitter.emitFunctionAdapterImplementation(
                            context, composer, sourceType, targetType, witnessCount, reifiedCount));
        }
    }

    private static void generateHktImplementationBridge(final CompilationContext context,
                                                        final ClassBuilder classBuilder,
                                                        final ClassDesc owner,
                                                        final Stmt.Function implementation,
                                                        final FunctionDescriptor contractType) {
        if (contractType == null) return;
        final var implementationType = implementation.typeDescriptor();
        final var erasedContractType = (FunctionDescriptor) TypeSubstitution.erase(contractType);
        final var contractSlots = BytecodeEmitter.witnessSlots(context, contractType);
        final var implementationSlots = BytecodeEmitter.witnessSlots(context, implementationType);
        final var contractReifiedSlots = BytecodeEmitter.reifiedSlots(contractType);
        final var implementationReifiedSlots = BytecodeEmitter.reifiedSlots(implementationType);
        if (contractSlots.size() != implementationSlots.size()) {
            throw new IllegalStateException("HKT contract and implementation evidence arities do not match.");
        }
        if (contractReifiedSlots.size() != implementationReifiedSlots.size()) {
            throw new IllegalStateException(
                    "HKT contract and implementation reified arities do not match.");
        }
        final var bridgeDescriptor = BytecodeEmitter.withHiddenParameters(
                toJavaMethodDescriptor(erasedContractType), contractSlots.size(),
                contractReifiedSlots.size());
        final var implementationDescriptor = BytecodeEmitter.withHiddenParameters(
                toJavaMethodDescriptor(implementationType), implementationSlots.size(),
                implementationReifiedSlots.size());
        final var implementationLowered = UnitAbi.emitsVoidResult(implementation, implementationType);
        if (bridgeDescriptor.equals(implementationDescriptor)) return;
        classBuilder.withMethodBody(implementation.name().lexeme(), bridgeDescriptor,
                ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_SYNTHETIC,
                code -> {
                    var slot = 0;
                    for (int index = 0; index < contractType.arity(); index++) {
                        final var sourceType = TypeSubstitution.erase(contractType.parameters().get(index));
                        final var targetType = implementationType.parameters().get(index);
                        NominalTypeEmitter.loadLocal(context, code, slot, sourceType);
                        emitConversion(context, code, sourceType, targetType);
                        slot += sourceType.isDoubleWidth() ? 2 : 1;
                    }
                    final var handleType = TypeDescriptor.ofName("java.lang.invoke.MethodHandle");
                    for (int index = 0; index < contractSlots.size(); index++) {
                        NominalTypeEmitter.loadLocal(context, code, slot, handleType);
                        slot++;
                    }
                    for (int index = 0; index < contractReifiedSlots.size(); index++) {
                        code.aload(slot);
                        slot++;
                    }
                    code.invokestatic(owner, implementation.name().lexeme(),
                            implementationLowered
                                    ? implementationDescriptor.changeReturnType(
                                            ConstantDescs.CD_void)
                                    : implementationDescriptor);
                    if (implementationLowered) {
                        // The bridge keeps the contract's reference descriptor, so it materializes
                        // the singleton after the lowered implementation returns (ZEP-0198 §3).
                        emitUnitValue(context, code);
                    }
                    final var erasedReturn = erasedContractType.returnType();
                    emitConversion(context, code, implementationType.returnType(), erasedReturn);
                    code.return_(TypeKind.fromDescriptor(
                            TypeDescriptor.toJavaClassDesc(erasedReturn).descriptorString()));
                });
    }

    private static void emitDefaultArgumentWrappers(final CompilationContext context,
                                                    final ClassBuilder classBuilder,
                                                    final Stmt.FunctionDeclaration function,
                                                    final FunctionDescriptor functionType,
                                                    final int witnessCount,
                                                    final int reifiedCount) {
        if (function.defaultValues().isEmpty()) return;
        final var qualifiedName = context.resolution.functionName(function.name());
        final var owner = context.metadata.functionOwner(qualifiedName);
        final var flags = ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_FINAL
                | ClassFile.ACC_SYNTHETIC;
        final var fixedArity = Stmt.fixedArity(function.parameters(), function.variadic());
        final var lastWrapperArity = function.variadic() ? fixedArity : functionType.arity() - 1;
        for (int arity = function.minimumArity(); arity <= lastWrapperArity; arity++) {
            final var suppliedArity = arity;
            final var wrapperType = TypeDescriptor.functionOf(functionType.name(),
                    functionType.returnType(), functionType.parameters().subList(0, suppliedArity)
                            .toArray(TypeDescriptor[]::new));
            final var runtimeWrapper = (FunctionDescriptor) TypeSubstitution.erase(wrapperType);
            final var lowered = UnitAbi.emitsVoidResult(function, functionType);
            final var descriptor = BytecodeEmitter.withReifiedParameters(
                    BytecodeEmitter.withEvidenceParameters(
                            toJavaMethodDescriptor(runtimeWrapper), witnessCount), reifiedCount);
            final var wrapperDescriptor = lowered
                    ? descriptor.changeReturnType(ConstantDescs.CD_void)
                    : descriptor;
            final var hiddenStart = java.util.stream.IntStream.range(0, suppliedArity)
                    .map(index -> TypeKind.fromDescriptor(TypeDescriptor.toJavaClassDesc(
                            TypeSubstitution.erase(functionType.parameters().get(index)))
                            .descriptorString()).slotSize())
                    .sum();
            classBuilder.withMethod(function.name().lexeme(), wrapperDescriptor,
                    flags, methodBuilder -> methodBuilder.withCode(code -> {
                        final var previousOffset = context.localSlotOffset;
                        final var previousReturnType = context.currentReturnType;
                        context.localSlotOffset = 0;
                        context.currentReturnType = functionType.returnType();
                        beginScope(context);
                        try {
                            for (int i = 0; i < suppliedArity; i++) {
                                final var parameter = function.parameters().get(i);
                                context.symbols.declareSymbol(function, parameter,
                                        functionType.parameters().get(i), BindingMutability.IMMUTABLE);
                                context.symbols.define(parameter);
                            }
                            for (var hidden = 0; hidden < witnessCount + reifiedCount; hidden++) {
                                final var hiddenParameter = new Token(TokenType.IDENTIFIER,
                                        "$hidden$" + hidden, null, function.name().span());
                                context.symbols.declareSymbol(function, hiddenParameter,
                                        TypeDescriptor.ofName("java.lang.invoke.MethodHandle"),
                                        BindingMutability.IMMUTABLE);
                                context.symbols.define(hiddenParameter);
                            }
                            for (int i = suppliedArity; i < fixedArity; i++) {
                                emitExpr(context, code, function.defaultValues().get(i - function.minimumArity()));
                                emitConversion(context, code, context.lastEmittedType, functionType.parameters().get(i));
                                final var parameter = function.parameters().get(i);
                                context.symbols.declareSymbol(function, parameter,
                                        functionType.parameters().get(i), BindingMutability.IMMUTABLE);
                                final var binding = context.symbols.getSymbol(parameter);
                                code.storeLocal(TypeKind.fromDescriptor(TypeDescriptor.toJavaClassDesc(
                                        TypeSubstitution.erase(functionType.parameters().get(i))).descriptorString()),
                                        binding.lvt() + context.localSlotOffset);
                                context.symbols.define(parameter);
                            }
                            if (function.variadic()) {
                                final var parameter = function.parameters().get(fixedArity);
                                context.symbols.declareSymbol(function, parameter,
                                        functionType.parameters().get(fixedArity), BindingMutability.IMMUTABLE);
                                code.iconst_0();
                                code.anewarray(ClassDesc.of("java.lang.Object"));
                                final var binding = context.symbols.getSymbol(parameter);
                                code.astore(binding.lvt() + context.localSlotOffset);
                                context.symbols.define(parameter);
                            }
                            for (int i = 0; i < functionType.arity(); i++) {
                                final var parameter = function.parameters().get(i);
                                final var parameterType = TypeSubstitution.erase(functionType.parameters().get(i));
                                NominalTypeEmitter.loadLocal(context, code,
                                        context.symbols.getSymbol(parameter).lvt(), parameterType);
                                context.lastEmittedType = parameterType;
                                emitConversion(context, code, context.lastEmittedType,
                                        parameterType);
                            }
                            for (var hidden = 0; hidden < witnessCount + reifiedCount; hidden++) {
                                code.loadLocal(TypeKind.REFERENCE, hiddenStart + hidden);
                            }
                            final var implementationDescriptor = BytecodeEmitter.withReifiedParameters(
                                    BytecodeEmitter.withEvidenceParameters(
                                            toJavaMethodDescriptor((FunctionDescriptor)
                                                    TypeSubstitution.erase(functionType)), witnessCount),
                                    reifiedCount);
                            // The wrapper and the declaration it forwards to share one result form,
                            // so a lowered `Unit` function has no value to move through the wrapper.
                            code.invokestatic(ClassDesc.of(owner), function.name().lexeme(),
                                    lowered
                                            ? implementationDescriptor.changeReturnType(
                                                    ConstantDescs.CD_void)
                                            : implementationDescriptor);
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
                        }
                    }));
        }
    }

    private static void generateTopLevelValueMethods(CompilationContext context, final ClassBuilder classBuilder,
                                              final Stmt.Var variable,
                                              final TypeDescriptor type,
                                              final java.lang.constant.ConstantDesc constantValue ){
        final var owner = ClassDesc.of(context.currentHolderName);
        final var fieldName = variable.name().lexeme();
        final var fieldType = TypeDescriptor.toJavaClassDesc(type);
        final var accessorName = topLevelValueAccessorName(fieldName);
        if (constantValue != null) {
            // The JVM installs the constant before <clinit>; the accessor only reads it. Exported
            // constants are never inlined into another compilation unit.
            classBuilder.withMethodBody(accessorName, MethodTypeDesc.of(fieldType),
                    ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, composer -> {
                        composer.getstatic(owner, fieldName, fieldType);
                        composer.return_(TypeKind.fromDescriptor(fieldType.descriptorString()));
                    });
            return;
        }
        final var initializerName = context.initializationPlan.initializerNames().get(variable);
        final var initializationOwner = context.metadata.initializationOwner(variable);
        if (initializationOwner.isEmpty()) {
            throw new IllegalStateException("Missing initialization owner for top-level value " + fieldName);
        }
        final var initializedFlag = initializedFlagFieldName(fieldName);
        classBuilder.withMethodBody(initializerName, emptyVoidMethod(),
                ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, composer -> {
                    emitExpr(context, composer, variable.initializer());
                    emitConversion(context, composer, context.lastEmittedType, type);
                    composer.putstatic(owner, fieldName, fieldType);
                    composer.iconst_1();
                    composer.putstatic(owner, initializedFlag, ConstantDescs.CD_boolean);
                    composer.return_();
                });
        // A read of the declaring holder triggers its <clinit>. A holder other than the
        // initialization owner still needs the empty trigger so the entry holder initializes the
        // value first. The per-read flag remains for non-constant values because an indirect read
        // during <clinit> (for example through a function value) must fail instead of observing
        // the default value.
        final var triggerInitialization = !context.currentHolderName.equals(initializationOwner);
        classBuilder.withMethodBody(accessorName, MethodTypeDesc.of(fieldType),
                ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, composer -> {
                    if (triggerInitialization) {
                        composer.invokestatic(ClassDesc.of(initializationOwner),
                                "$zeron$initialize", emptyVoidMethod());
                    }
                    final var ready = composer.newLabel();
                    composer.getstatic(owner, initializedFlag, ConstantDescs.CD_boolean);
                    composer.ifne(ready);
                    final var exception = ClassDesc.of("java.lang.IllegalStateException");
                    composer.new_(exception);
                    composer.dup();
                    composer.ldc("Top-level value '" + fieldName + "' was read before initialization.");
                    composer.invokespecial(exception, "<init>",
                            MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                    composer.athrow();
                    composer.labelBinding(ready);
                    composer.getstatic(owner, fieldName, fieldType);
                    composer.return_(TypeKind.fromDescriptor(fieldType.descriptorString()));
                });
    }

    private static String initializedFlagFieldName(final String fieldName) {
        return "$zeron$initialized$" + fieldName;
    }

    static String topLevelValueAccessorName(final String fieldName) {
        return "$zeron$get$" + fieldName;
    }

    private static boolean isNewtypeWitnessHelper(final CompilationContext context,
                                                  final Stmt.Function function) {
        for (final var witness : context.resolution.witnesses()) {
            final var target = witness.targetType();
            final var targetName = target instanceof GenericDescriptor generic
                    ? generic.baseType().name()
                    : target instanceof TypeConstructorDescriptor constructor ? constructor.name()
                    : target instanceof NominalDescriptor nominal ? nominal.name() : null;
            if (targetName == null || !NewtypeRepresentations.isNewtype(targetName)) continue;
            for (final var method : witness.methods()) {
                if (method.implementation() == function) return true;
            }
        }
        return false;
    }

}
