package com.maruseron.zeron.compile;

import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.ast.SyntheticNames;
import com.maruseron.zeron.domain.AnyDescriptor;
import com.maruseron.zeron.domain.ArrayDescriptor;
import com.maruseron.zeron.domain.Bind;
import com.maruseron.zeron.domain.BindingMutability;
import com.maruseron.zeron.domain.BooleanDescriptor;
import com.maruseron.zeron.domain.CharDescriptor;
import com.maruseron.zeron.domain.FloatDescriptor;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.GenericDescriptor;
import com.maruseron.zeron.domain.IntDescriptor;
import com.maruseron.zeron.domain.LongDescriptor;
import com.maruseron.zeron.domain.NewtypeRepresentations;
import com.maruseron.zeron.domain.NominalDescriptor;
import com.maruseron.zeron.domain.NullDescriptor;
import com.maruseron.zeron.domain.NullableDescriptor;
import com.maruseron.zeron.domain.ReferenceDescriptor;
import com.maruseron.zeron.domain.StoredExistentialSupport;
import com.maruseron.zeron.domain.StringDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeParameterDescriptor;
import com.maruseron.zeron.domain.TypeSubstitution;
import com.maruseron.zeron.domain.UnitDescriptor;
import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.scan.TokenType;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.TypeKind;
import java.lang.classfile.instruction.SwitchCase;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.DirectMethodHandleDesc;
import java.lang.constant.DynamicCallSiteDesc;
import java.lang.constant.MethodHandleDesc;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static com.maruseron.zeron.compile.BytecodeEmitter.beginScope;
import static com.maruseron.zeron.compile.BytecodeEmitter.emitArrayReadConversion;
import static com.maruseron.zeron.compile.BytecodeEmitter.emitBox;
import static com.maruseron.zeron.compile.BytecodeEmitter.emitConversion;
import static com.maruseron.zeron.compile.BytecodeEmitter.emitExpr;
import static com.maruseron.zeron.compile.BytecodeEmitter.emitPop;
import static com.maruseron.zeron.compile.BytecodeEmitter.emitStoredUnpack;
import static com.maruseron.zeron.compile.BytecodeEmitter.emitUnboxOrCast;
import static com.maruseron.zeron.compile.BytecodeEmitter.emitUnitValue;
import static com.maruseron.zeron.compile.BytecodeEmitter.emitVariable;
import static com.maruseron.zeron.compile.BytecodeEmitter.endScope;
import static com.maruseron.zeron.compile.BytecodeEmitter.toJavaMethodDescriptor;

final class ExpressionFlowEmitter {
    static void emitLogical(CompilationContext context, final CodeBuilder composer, final Expr.Logical logical) {
        final var shortCircuit = composer.newLabel();
        final var done = composer.newLabel();
        emitExpr(context, composer, logical.left);
        if (logical.operator.type() == TokenType.AND) composer.ifeq(shortCircuit);
        else composer.ifne(shortCircuit);
        emitExpr(context, composer, logical.right);
        composer.goto_(done);
        composer.labelBinding(shortCircuit);
        if (logical.operator.type() == TokenType.AND) composer.iconst_0();
        else composer.iconst_1();
        composer.labelBinding(done);
        context.lastEmittedType = TypeDescriptor.ofBoolean();
    }

    static void emitCoalesce(CompilationContext context, final CodeBuilder composer, final Expr.Coalesce coalesce) {
        if (coalesce.left.getType() instanceof NullDescriptor) {
            emitExpr(context, composer, coalesce.right);
            emitConversion(context, composer, context.lastEmittedType, coalesce.getType());
            return;
        }

        final var fallback = composer.newLabel();
        final var done = composer.newLabel();
        emitExpr(context, composer, coalesce.left);
        composer.dup();
        composer.ifnull(fallback);
        emitConversion(context, composer, context.lastEmittedType, coalesce.leftNonNullType());
        emitConversion(context, composer, coalesce.leftNonNullType(), coalesce.getType());
        composer.goto_(done);
        composer.labelBinding(fallback);
        composer.pop();
        emitExpr(context, composer, coalesce.right);
        emitConversion(context, composer, context.lastEmittedType, coalesce.getType());
        composer.labelBinding(done);
        context.lastEmittedType = coalesce.getType();
    }

    static void emitCoalesceAssignment(
            CompilationContext context, final CodeBuilder composer, final Expr.CoalesceAssignment assignment) {
        final var binding = context.symbols.getSymbol(assignment.name);
        final var fallback = composer.newLabel();
        final var done = composer.newLabel();
        final var local = binding.lvt() + context.localSlotOffset;
        composer.loadLocal(TypeKind.REFERENCE, local);
        composer.dup();
        composer.ifnull(fallback);
        composer.goto_(done);
        composer.labelBinding(fallback);
        composer.pop();
        emitExpr(context, composer, assignment.value);
        emitConversion(context, composer, context.lastEmittedType, binding.type());
        composer.dup();
        composer.storeLocal(TypeKind.REFERENCE, local);
        composer.labelBinding(done);
        context.lastEmittedType = assignment.getType();
    }

    static void emitIfExpression(CompilationContext context, final CodeBuilder composer, final Expr.If iff) {
        final var elseLabel = composer.newLabel();
        final var doneLabel = composer.newLabel();
        final var bindings = beginSumCaseTestBindings(context, composer, iff.condition);
        try {
            emitExpr(context, composer, iff.condition);
            composer.ifeq(elseLabel);
            emitExpr(context, composer, iff.thenExpr);
            emitConversion(context, composer, context.lastEmittedType, iff.getType());
            composer.goto_(doneLabel);
            composer.labelBinding(elseLabel);
            emitExpr(context, composer, iff.elseExpr);
            emitConversion(context, composer, context.lastEmittedType, iff.getType());
            composer.labelBinding(doneLabel);
            context.lastEmittedType = iff.getType();
        } finally {
            endSumCaseTestBindings(context, bindings);
        }
    }

    static List<Token> beginSumCaseTestBindings(
            final CompilationContext context, final CodeBuilder composer, final Expr condition) {
        final var bindings = conditionPayloadBindings(condition);
        if (bindings.isEmpty()) return List.of();
        context.symbols.beginScope();
        final var names = new ArrayList<Token>();
        for (final var argument : bindings) {
            final var name = argument.binding();
            context.symbols.declareSymbol(
                    SyntheticNames.SYNTHETIC_VAR, name, argument.resolvedType(), BindingMutability.IMMUTABLE);
            context.symbols.define(name);
            final var type = argument.resolvedType();
            emitZeroValue(composer, type);
            composer.storeLocal(
                    TypeKind.fromDescriptor(TypeDescriptor.toJavaClassDesc(type).descriptorString()),
                    context.symbols.getSymbol(name).lvt() + context.localSlotOffset);
            names.add(name);
        }
        return names;
    }

    /// Pushes the default value of a freshly declared payload slot. Every primitive needs its
    /// own zero constant; only reference-typed slots may be initialised with `null`.
    private static void emitZeroValue(final CodeBuilder composer, final TypeDescriptor type) {
        final var javaType = TypeDescriptor.toJavaClassDesc(type);
        switch (javaType.descriptorString()) {
            case "Z", "B", "C", "S", "I" -> composer.iconst_0();
            case "J" -> composer.lconst_0();
            case "F" -> composer.ldc(0.0f);
            case "D" -> composer.ldc(0.0d);
            default -> composer.aconst_null();
        }
    }

    /// Every payload binding that a `matches` test in the condition can store. The emitter
    /// declares the whole set for the condition's scope, so both short-circuit operands and
    /// both branches can address the slots their pattern writes.
    private static List<Expr.MatchPattern> conditionPayloadBindings(final Expr expression) {
        final var bindings = new java.util.LinkedHashMap<String, Expr.MatchPattern>();
        collectConditionPayloadBindings(expression, bindings);
        return List.copyOf(bindings.values());
    }

    private static void collectConditionPayloadBindings(
            final Expr expression, final java.util.LinkedHashMap<String, Expr.MatchPattern> bindings) {
        switch (expression) {
            case Expr.Grouping grouping -> collectConditionPayloadBindings(grouping.expression, bindings);
            case Expr.Unary unary
            when unary.operator.type() == TokenType.NOT -> collectConditionPayloadBindings(unary.right, bindings);
            case Expr.Logical logical -> {
                collectConditionPayloadBindings(logical.left, bindings);
                collectConditionPayloadBindings(logical.right, bindings);
            }
            case Expr.SumCaseTest test ->
                test.pattern.arguments().stream()
                        .filter(argument -> argument.binding() != null)
                        .forEach(argument ->
                                bindings.putIfAbsent(argument.binding().lexeme(), argument));
            default -> {}
        }
    }

    static void endSumCaseTestBindings(final CompilationContext context, final List<Token> bindings) {
        if (!bindings.isEmpty()) context.symbols.endScope();
    }

    static void emitForExpression(
            CompilationContext context, final CodeBuilder composer, final Expr.Pipeline pipeline) {
        beginScope(context);
        try {
            if (pipeline.isComprehension()) {
                emitExpr(context, composer, pipeline.loweredExpression());
                context.lastEmittedType = pipeline.getType();
                return;
            }
            if (pipeline.isTerminal) {
                emitCollectedPipeline(context, composer, pipeline);
            } else {
                emitLazyPipeline(context, composer, pipeline);
            }
        } finally {
            endScope(context);
        }
    }

    private static final ClassDesc STREAM_CLASS = ClassDesc.of("zeron.collections.Stream");
    private static final ClassDesc ITERABLE_CLASS = ClassDesc.of("zeron.collections.Iterable");
    private static final ClassDesc ITERATOR_CLASS = ClassDesc.of("zeron.collections.Iterator");
    private static final ClassDesc STEP_CLASS = ClassDesc.of("zeron.collections.Step");
    private static final ClassDesc SINK_CLASS = ClassDesc.of("zeron.collections.Sink");

    private record PipelineCapture(Token token, TypeDescriptor type, Bind value) {}

    private record PipelineOperation(
            String methodName, TypeDescriptor resultElementType, Expr.Lambda lambda, Expr countExpression) {}

    private static void emitLazyPipeline(
            final CompilationContext context, final CodeBuilder composer, final Expr.Pipeline pipeline) {
        final var sourceType = pipeline.source.getType() instanceof ReferenceDescriptor reference
                ? reference.baseType()
                : pipeline.source.getType();
        emitExpr(context, composer, pipeline.source);
        if (sourceType instanceof ArrayDescriptor arrayType) {
            final var erasedArrayType = TypeSubstitution.erase(arrayType);
            composer.invokestatic(
                    STREAM_CLASS,
                    "fromArray",
                    MethodTypeDesc.of(STREAM_CLASS, TypeDescriptor.toJavaClassDesc(erasedArrayType)));
        } else {
            final var iterableType = TypeDescriptor.genericOf(
                    TypeDescriptor.ofName("zeron.collections.Iterable"), pipeline.sourceElementType());
            emitConversion(context, composer, context.lastEmittedType, iterableType);
            composer.invokestatic(STREAM_CLASS, "from", MethodTypeDesc.of(STREAM_CLASS, ITERABLE_CLASS));
        }

        var elementType = pipeline.sourceElementType();
        for (final var stage : pipeline.stages) {
            final var operation = switch (stage) {
                case Expr.PipelineStage.Map map -> new PipelineOperation("map", map.type(), map.lambda(), null);
                case Expr.PipelineStage.Filter filter ->
                    new PipelineOperation("filter", elementType, filter.lambda(), null);
                case Expr.PipelineStage.FlatMap flatMap ->
                    new PipelineOperation("flatMap", flatMap.type(), flatMap.lambda(), null);
                case Expr.PipelineStage.Drop ignored1 ->
                    new PipelineOperation("drop", elementType, null, stage.expression());
                case Expr.PipelineStage.Take ignored2 ->
                    new PipelineOperation("take", elementType, null, stage.expression());
                case Expr.PipelineStage.DropWhile dropWhile ->
                    new PipelineOperation("dropWhile", elementType, dropWhile.lambda(), null);
                case Expr.PipelineStage.TakeWhile takeWhile ->
                    new PipelineOperation("takeWhile", elementType, takeWhile.lambda(), null);
                case Expr.PipelineStage.Collect ignored3 ->
                    throw new IllegalStateException("A lazy for-expression cannot contain a collect stage.");
            };
            if (operation.countExpression() != null) {
                emitExpr(context, composer, operation.countExpression());
                emitConversion(context, composer, context.lastEmittedType, TypeDescriptor.ofInt());
                composer.invokevirtual(
                        STREAM_CLASS,
                        operation.methodName(),
                        MethodTypeDesc.of(STREAM_CLASS, TypeDescriptor.toJavaClassDesc(TypeDescriptor.ofInt())));
            } else {
                final var functionType = (FunctionDescriptor) operation.lambda().getType();
                final var invocationFunctionType = TypeDescriptor.functionOf(
                        "",
                        switch (operation.methodName()) {
                            case "map" -> TypeDescriptor.ofName("java.lang.Object");
                            case "filter", "dropWhile", "takeWhile" -> TypeDescriptor.ofBoolean();
                            case "flatMap" ->
                                TypeDescriptor.genericOf(
                                        TypeDescriptor.ofName("zeron.collections.Iterable"), TypeDescriptor.ofAny());
                            default -> throw new IllegalStateException("Unexpected callback pipeline operation.");
                        },
                        TypeDescriptor.ofName("java.lang.Object"));
                emitExpr(context, composer, operation.lambda());
                emitConversion(context, composer, functionType, invocationFunctionType);
                composer.invokevirtual(
                        STREAM_CLASS,
                        operation.methodName(),
                        MethodTypeDesc.of(STREAM_CLASS, TypeDescriptor.toJavaClassDesc(invocationFunctionType)));
            }
            elementType = operation.resultElementType();
        }
        context.lastEmittedType = pipeline.getType();
    }

    private static void emitCollectedPipeline(
            final CompilationContext context, final CodeBuilder composer, final Expr.Pipeline pipeline) {
        final var sourceType = pipeline.source.getType() instanceof ReferenceDescriptor reference
                ? reference.baseType()
                : pipeline.source.getType();
        final var isArray = sourceType instanceof ArrayDescriptor;
        final var sourceElementType = pipeline.sourceElementType();
        final var initialValueToken = nextLoopTemporary(context, "value");
        final var initialValue = declareLoopLocal(context, initialValueToken, sourceElementType);
        final Bind arrayLocal;
        final Bind indexLocal;
        final Bind iteratorLocal;
        final Bind stepLocal;

        if (isArray) {
            final var arrayType = (ArrayDescriptor) sourceType;
            emitExpr(context, composer, pipeline.source);
            emitConversion(context, composer, context.lastEmittedType, arrayType);
            arrayLocal = declareLoopLocal(context, nextLoopTemporary(context, "array"), arrayType);
            composer.astore(arrayLocal.lvt() + context.localSlotOffset);
            composer.iconst_0();
            indexLocal = declareLoopLocal(context, nextLoopTemporary(context, "index"), TypeDescriptor.ofInt());
            composer.istore(indexLocal.lvt() + context.localSlotOffset);
            iteratorLocal = null;
            stepLocal = null;
        } else {
            final var iterableType =
                    TypeDescriptor.genericOf(TypeDescriptor.ofName("zeron.collections.Iterable"), sourceElementType);
            emitExpr(context, composer, pipeline.source);
            emitConversion(context, composer, context.lastEmittedType, iterableType);
            composer.invokeinterface(ITERABLE_CLASS, "iterator", MethodTypeDesc.of(ITERATOR_CLASS));
            iteratorLocal = declareLoopLocal(
                    context,
                    nextLoopTemporary(context, "iterator"),
                    new ReferenceDescriptor(TypeDescriptor.genericOf(
                            TypeDescriptor.ofName("zeron.collections.Iterator"), sourceElementType)));
            composer.astore(iteratorLocal.lvt() + context.localSlotOffset);
            stepLocal = declareLoopLocal(
                    context,
                    nextLoopTemporary(context, "step"),
                    TypeDescriptor.genericOf(TypeDescriptor.ofName("zeron.collections.Step"), sourceElementType));
            arrayLocal = null;
            indexLocal = null;
        }

        final var collect = (Expr.PipelineStage.Collect) pipeline.stages.getLast();
        emitExpr(context, composer, collect.expression());
        final var sinkLocal = declareLoopLocal(
                context,
                nextLoopTemporary(context, "sink"),
                collect.expression().getType());
        composer.astore(sinkLocal.lvt() + context.localSlotOffset);

        final var stageCaptures = new IdentityHashMap<Expr.PipelineStage, List<PipelineCapture>>();
        final var stageState = new IdentityHashMap<Expr.PipelineStage, Bind>();
        for (final var stage : pipeline.stages) {
            if (stage instanceof Expr.PipelineStage.Collect) continue;
            if (stage instanceof Expr.PipelineStage.Drop || stage instanceof Expr.PipelineStage.Take) {
                emitExpr(context, composer, stage.expression());
                emitConversion(context, composer, context.lastEmittedType, TypeDescriptor.ofInt());
                final var remaining =
                        declareLoopLocal(context, nextLoopTemporary(context, "remaining"), TypeDescriptor.ofInt());
                storePipelineValue(context, composer, remaining, TypeDescriptor.ofInt());
                stageState.put(stage, remaining);
            } else if (stage instanceof Expr.PipelineStage.DropWhile) {
                composer.iconst_1();
                final var dropping =
                        declareLoopLocal(context, nextLoopTemporary(context, "dropping"), TypeDescriptor.ofBoolean());
                storePipelineValue(context, composer, dropping, TypeDescriptor.ofBoolean());
                stageState.put(stage, dropping);
            }
            final var lambda = pipelineLambda(stage);
            if (lambda != null) {
                final var captures = new ArrayList<PipelineCapture>();
                final var captureTokens = context.lambdaPlan.captures(lambda);
                final var captureTypes = context.lambdaPlan.captureTypes(lambda);
                for (int i = 0; i < captureTokens.size(); i++) {
                    final var token = captureTokens.get(i);
                    final var captureType = captureTypes.get(i);
                    emitVariable(context, composer, token);
                    emitConversion(context, composer, context.lastEmittedType, captureType);
                    final var value = declareLoopLocal(context, nextLoopTemporary(context, "capture"), captureType);
                    storePipelineValue(context, composer, value, captureType);
                    captures.add(new PipelineCapture(token, captureType, value));
                }
                stageCaptures.put(stage, List.copyOf(captures));
            }
        }

        final var loopStart = composer.newLabel();
        final var loopContinue = composer.newLabel();
        final var loopExit = composer.newLabel();
        for (final var stage : pipeline.stages) {
            if (!(stage instanceof Expr.PipelineStage.Take)) continue;
            loadPipelineValue(context, composer, stageState.get(stage), TypeDescriptor.ofInt());
            composer.iconst_0();
            composer.if_icmple(loopExit);
        }
        composer.labelBinding(loopStart);
        if (isArray) {
            final var arrayType = (ArrayDescriptor) sourceType;
            composer.iload(indexLocal.lvt() + context.localSlotOffset);
            composer.aload(arrayLocal.lvt() + context.localSlotOffset);
            composer.arraylength();
            composer.if_icmpge(loopExit);
            composer.aload(arrayLocal.lvt() + context.localSlotOffset);
            composer.iload(indexLocal.lvt() + context.localSlotOffset);
            composer.aaload();
            emitArrayReadConversion(context, composer, arrayType.elementType());
            storePipelineValue(context, composer, initialValue, sourceElementType);
        } else {
            composer.aload(iteratorLocal.lvt() + context.localSlotOffset);
            composer.invokeinterface(ITERATOR_CLASS, "next", MethodTypeDesc.of(STEP_CLASS));
            composer.astore(stepLocal.lvt() + context.localSlotOffset);
            composer.aload(stepLocal.lvt() + context.localSlotOffset);
            final var doneClass = ClassDesc.of("zeron.collections.Step$$sum$Done");
            composer.instanceOf(doneClass);
            composer.ifne(loopExit);
            composer.aload(stepLocal.lvt() + context.localSlotOffset);
            final var yieldClass = ClassDesc.of("zeron.collections.Step$$sum$Yield");
            composer.checkcast(yieldClass);
            composer.invokevirtual(yieldClass, "$zeron$payload$0", MethodTypeDesc.of(ConstantDescs.CD_Object));
            emitConversion(context, composer, TypeDescriptor.ofName("java.lang.Object"), sourceElementType);
            storePipelineValue(context, composer, initialValue, sourceElementType);
        }

        emitCollectedStages(
                context,
                composer,
                pipeline,
                0,
                initialValue,
                sourceElementType,
                stageCaptures,
                stageState,
                sinkLocal,
                loopContinue,
                loopExit);

        composer.labelBinding(loopContinue);
        if (isArray) {
            composer.iload(indexLocal.lvt() + context.localSlotOffset);
            composer.iconst_1();
            composer.iadd();
            composer.istore(indexLocal.lvt() + context.localSlotOffset);
        }
        composer.goto_(loopStart);
        composer.labelBinding(loopExit);
        composer.aload(sinkLocal.lvt() + context.localSlotOffset);
        context.lastEmittedType = pipeline.getType();
    }

    private static void emitCollectedStages(
            final CompilationContext context,
            final CodeBuilder composer,
            final Expr.Pipeline pipeline,
            final int stageIndex,
            final Bind currentValue,
            final TypeDescriptor currentType,
            final IdentityHashMap<Expr.PipelineStage, List<PipelineCapture>> stageCaptures,
            final IdentityHashMap<Expr.PipelineStage, Bind> stageState,
            final Bind sinkLocal,
            final Label continueLabel,
            final Label pipelineExit) {
        final var collect = (Expr.PipelineStage.Collect) pipeline.stages.getLast();
        if (stageIndex == pipeline.stages.size() - 1) {
            composer.aload(sinkLocal.lvt() + context.localSlotOffset);
            final var sinkInterfaceType =
                    TypeDescriptor.genericOf(TypeDescriptor.ofName("zeron.collections.Sink"), TypeDescriptor.ofAny());
            emitConversion(context, composer, collect.expression().getType(), sinkInterfaceType);
            loadPipelineValue(context, composer, currentValue, currentType);
            emitConversion(context, composer, currentType, TypeDescriptor.ofAny());
            composer.invokeinterface(
                    SINK_CLASS,
                    "add",
                    MethodTypeDesc.of(
                            TypeDescriptor.toJavaClassDesc(TypeDescriptor.ofBoolean()), ConstantDescs.CD_Object));
            emitPop(context, composer, TypeDescriptor.ofBoolean());
            return;
        }

        final var stage = pipeline.stages.get(stageIndex);
        if (stage instanceof Expr.PipelineStage.Drop) {
            final var remaining = stageState.get(stage);
            final var pass = composer.newLabel();
            loadPipelineValue(context, composer, remaining, TypeDescriptor.ofInt());
            composer.iconst_0();
            composer.if_icmple(pass);
            loadPipelineValue(context, composer, remaining, TypeDescriptor.ofInt());
            composer.iconst_1();
            composer.isub();
            composer.istore(remaining.lvt() + context.localSlotOffset);
            composer.goto_(continueLabel);
            composer.labelBinding(pass);
            emitCollectedStages(
                    context,
                    composer,
                    pipeline,
                    stageIndex + 1,
                    currentValue,
                    currentType,
                    stageCaptures,
                    stageState,
                    sinkLocal,
                    continueLabel,
                    pipelineExit);
            return;
        }

        if (stage instanceof Expr.PipelineStage.Take) {
            final var remaining = stageState.get(stage);
            loadPipelineValue(context, composer, remaining, TypeDescriptor.ofInt());
            composer.iconst_0();
            composer.if_icmple(pipelineExit);
            loadPipelineValue(context, composer, remaining, TypeDescriptor.ofInt());
            composer.iconst_1();
            composer.isub();
            composer.istore(remaining.lvt() + context.localSlotOffset);
            final var downstreamComplete = composer.newLabel();
            emitCollectedStages(
                    context,
                    composer,
                    pipeline,
                    stageIndex + 1,
                    currentValue,
                    currentType,
                    stageCaptures,
                    stageState,
                    sinkLocal,
                    downstreamComplete,
                    pipelineExit);
            composer.labelBinding(downstreamComplete);
            loadPipelineValue(context, composer, remaining, TypeDescriptor.ofInt());
            composer.iconst_0();
            composer.if_icmple(pipelineExit);
            return;
        }

        if (stage instanceof Expr.PipelineStage.DropWhile) {
            final var dropping = stageState.get(stage);
            final var pass = composer.newLabel();
            loadPipelineValue(context, composer, dropping, TypeDescriptor.ofBoolean());
            composer.ifeq(pass);
            emitCollectedStageLambda(context, composer, stage, currentValue, currentType, stageCaptures.get(stage));
            composer.ifne(continueLabel);
            composer.iconst_0();
            composer.istore(dropping.lvt() + context.localSlotOffset);
            composer.labelBinding(pass);
            emitCollectedStages(
                    context,
                    composer,
                    pipeline,
                    stageIndex + 1,
                    currentValue,
                    currentType,
                    stageCaptures,
                    stageState,
                    sinkLocal,
                    continueLabel,
                    pipelineExit);
            return;
        }

        if (stage instanceof Expr.PipelineStage.TakeWhile) {
            emitCollectedStageLambda(context, composer, stage, currentValue, currentType, stageCaptures.get(stage));
            composer.ifeq(pipelineExit);
            emitCollectedStages(
                    context,
                    composer,
                    pipeline,
                    stageIndex + 1,
                    currentValue,
                    currentType,
                    stageCaptures,
                    stageState,
                    sinkLocal,
                    continueLabel,
                    pipelineExit);
            return;
        }

        final var lambda = pipelineLambda(stage);
        final var functionType = (FunctionDescriptor) lambda.getType();
        emitCollectedStageLambda(context, composer, stage, currentValue, currentType, stageCaptures.get(stage));

        switch (stage) {
            case Expr.PipelineStage.Map map -> {
                final var mappedType = map.type();
                final var mappedValue = declareLoopLocal(context, nextLoopTemporary(context, "mapped"), mappedType);
                storePipelineValue(context, composer, mappedValue, mappedType);
                emitCollectedStages(
                        context,
                        composer,
                        pipeline,
                        stageIndex + 1,
                        mappedValue,
                        mappedType,
                        stageCaptures,
                        stageState,
                        sinkLocal,
                        continueLabel,
                        pipelineExit);
            }
            case Expr.PipelineStage.Filter ignored4 -> {
                composer.ifeq(continueLabel);
                emitCollectedStages(
                        context,
                        composer,
                        pipeline,
                        stageIndex + 1,
                        currentValue,
                        currentType,
                        stageCaptures,
                        stageState,
                        sinkLocal,
                        continueLabel,
                        pipelineExit);
            }
            case Expr.PipelineStage.FlatMap flatMap -> {
                final var flattenedType = flatMap.type();
                final var iterableType =
                        TypeDescriptor.genericOf(TypeDescriptor.ofName("zeron.collections.Iterable"), flattenedType);
                emitConversion(context, composer, functionType.returnType(), iterableType);
                composer.invokeinterface(ITERABLE_CLASS, "iterator", MethodTypeDesc.of(ITERATOR_CLASS));
                final var iteratorLocal = declareLoopLocal(
                        context,
                        nextLoopTemporary(context, "flatIterator"),
                        new ReferenceDescriptor(TypeDescriptor.genericOf(
                                TypeDescriptor.ofName("zeron.collections.Iterator"), flattenedType)));
                composer.astore(iteratorLocal.lvt() + context.localSlotOffset);
                final var stepLocal = declareLoopLocal(
                        context,
                        nextLoopTemporary(context, "flatStep"),
                        TypeDescriptor.genericOf(TypeDescriptor.ofName("zeron.collections.Step"), flattenedType));
                final var innerStart = composer.newLabel();
                final var innerExit = composer.newLabel();
                composer.labelBinding(innerStart);
                composer.aload(iteratorLocal.lvt() + context.localSlotOffset);
                composer.invokeinterface(ITERATOR_CLASS, "next", MethodTypeDesc.of(STEP_CLASS));
                composer.astore(stepLocal.lvt() + context.localSlotOffset);
                composer.aload(stepLocal.lvt() + context.localSlotOffset);
                final var doneClass = ClassDesc.of("zeron.collections.Step$$sum$Done");
                composer.instanceOf(doneClass);
                composer.ifne(innerExit);
                composer.aload(stepLocal.lvt() + context.localSlotOffset);
                final var yieldClass = ClassDesc.of("zeron.collections.Step$$sum$Yield");
                composer.checkcast(yieldClass);
                composer.invokevirtual(yieldClass, "$zeron$payload$0", MethodTypeDesc.of(ConstantDescs.CD_Object));
                emitConversion(context, composer, TypeDescriptor.ofName("java.lang.Object"), flattenedType);
                final var flattenedValue =
                        declareLoopLocal(context, nextLoopTemporary(context, "flatValue"), flattenedType);
                storePipelineValue(context, composer, flattenedValue, flattenedType);
                emitCollectedStages(
                        context,
                        composer,
                        pipeline,
                        stageIndex + 1,
                        flattenedValue,
                        flattenedType,
                        stageCaptures,
                        stageState,
                        sinkLocal,
                        innerStart,
                        pipelineExit);
                composer.goto_(innerStart);
                composer.labelBinding(innerExit);
            }
            case Expr.PipelineStage.DropWhile ignored5 ->
                throw new IllegalStateException("While stages are handled before callback emission.");
            case Expr.PipelineStage.TakeWhile ignored6 ->
                throw new IllegalStateException("While stages are handled before callback emission.");
            case Expr.PipelineStage.Drop ignored7 ->
                throw new IllegalStateException("Count stages are handled before callback emission.");
            case Expr.PipelineStage.Take ignored8 ->
                throw new IllegalStateException("Count stages are handled before callback emission.");
            case Expr.PipelineStage.Collect ignored9 ->
                throw new IllegalStateException("A collect stage must be the final pipeline stage.");
        }
    }

    private static Expr.Lambda pipelineLambda(final Expr.PipelineStage stage) {
        return switch (stage) {
            case Expr.PipelineStage.Map map -> map.lambda();
            case Expr.PipelineStage.FlatMap flatMap -> flatMap.lambda();
            case Expr.PipelineStage.Filter filter -> filter.lambda();
            case Expr.PipelineStage.DropWhile dropWhile -> dropWhile.lambda();
            case Expr.PipelineStage.TakeWhile takeWhile -> takeWhile.lambda();
            case Expr.PipelineStage.Drop ignored10 -> null;
            case Expr.PipelineStage.Take ignored11 -> null;
            case Expr.PipelineStage.Collect ignored12 -> null;
        };
    }

    private static void emitCollectedStageLambda(
            final CompilationContext context,
            final CodeBuilder composer,
            final Expr.PipelineStage stage,
            final Bind currentValue,
            final TypeDescriptor currentType,
            final List<PipelineCapture> captures) {
        final var lambda = pipelineLambda(stage);
        final var functionType = (FunctionDescriptor) lambda.getType();
        beginScope(context);
        try {
            for (final var capture : captures) {
                final var binding = declareLoopLocal(context, capture.token(), capture.type());
                loadPipelineValue(context, composer, capture.value(), capture.type());
                storePipelineValue(context, composer, binding, capture.type());
            }
            final var parameter = declareLoopLocal(
                    context,
                    lambda.parameterTokens().getFirst(),
                    functionType.parameters().getFirst());
            loadPipelineValue(context, composer, currentValue, currentType);
            emitConversion(
                    context, composer, currentType, functionType.parameters().getFirst());
            storePipelineValue(
                    context, composer, parameter, functionType.parameters().getFirst());
            emitExpr(context, composer, stage.expression());
            emitConversion(context, composer, context.lastEmittedType, functionType.returnType());
        } finally {
            endScope(context);
        }
    }

    private static void storePipelineValue(
            final CompilationContext context,
            final CodeBuilder composer,
            final Bind binding,
            final TypeDescriptor type) {
        composer.storeLocal(
                TypeKind.fromDescriptor(TypeDescriptor.toJavaClassDesc(type).descriptorString()),
                binding.lvt() + context.localSlotOffset);
        context.lastEmittedType = type;
    }

    private static void loadPipelineValue(
            final CompilationContext context,
            final CodeBuilder composer,
            final Bind binding,
            final TypeDescriptor type) {
        composer.loadLocal(
                TypeKind.fromDescriptor(TypeDescriptor.toJavaClassDesc(type).descriptorString()),
                binding.lvt() + context.localSlotOffset);
        context.lastEmittedType = type;
    }

    private static Bind declareLoopLocal(CompilationContext context, final Token name, final TypeDescriptor type) {
        context.symbols.declareSymbol(SyntheticNames.SYNTHETIC_VAR, name, type, BindingMutability.IMMUTABLE);
        context.symbols.define(name);
        return context.symbols.getSymbol(name);
    }

    private static Token nextLoopTemporary(CompilationContext context, final String name) {
        return new Token(TokenType.IDENTIFIER, "$for$" + name + "$" + context.loopTemporaryCount++, null, -1);
    }

    static void emitMatchExpression(CompilationContext context, final CodeBuilder composer, final Expr.Match match) {
        beginScope(context);
        final var scrutinee = emitMatchTemporary(context, "scrutinee", match.scrutinee.getType());
        if (match.effectArms.isEmpty()) {
            emitExpr(context, composer, match.scrutinee);
            storePipelineValue(context, composer, scrutinee, match.scrutinee.getType());
            emitMatchValueDispatch(context, composer, match, scrutinee);
        } else {
            emitEffectMatch(context, composer, match, scrutinee);
        }
        endScope(context);
        context.lastEmittedType = match.getType();
    }

    private static void emitMatchValueDispatch(
            final CompilationContext context,
            final CodeBuilder composer,
            final Expr.Match match,
            final Bind scrutinee) {
        final var plan = buildMatchLabelPlan(match);
        if (plan != null && useBootstrappedMatch(context, match, plan)) {
            emitTypeSwitchMatch(context, composer, match, scrutinee, plan);
        } else {
            emitMatchChain(context, composer, match, scrutinee);
        }
    }

    /// ZEP-0251: the effect frame covers scrutinee evaluation only. Normal completion pops the
    /// frame before entering the existing match decision tree; an unmatched or abortive effect
    /// leaves the frame and dispatches through the abortive effect cases.
    private static void emitEffectMatch(
            final CompilationContext context,
            final CodeBuilder composer,
            final Expr.Match match,
            final Bind scrutinee) {
        final var frameHandler = match.frameHandler();
        final var hasFrame = frameHandler != null;
        if (hasFrame) {
            final var frameType = (FunctionDescriptor) frameHandler.getType();
            final var frame = declareLoopLocal(context, nextLoopTemporary(context, "handlerFrame"), frameType);
            emitExpr(context, composer, frameHandler);
            storePipelineValue(context, composer, frame, frameType);
            loadPipelineValue(context, composer, frame, frameType);
            final var invokeType = MethodTypeDesc.of(ConstantDescs.CD_Object, ConstantDescs.CD_Object);
            composer.ldc(MethodHandleDesc.ofMethod(
                    DirectMethodHandleDesc.Kind.INTERFACE_VIRTUAL,
                    TypeDescriptor.toJavaClassDesc(frameType),
                    "invoke",
                    invokeType));
            composer.invokestatic(
                    ClassDesc.of("zeron.runtime.EffectSupport"),
                    "push",
                    MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object, ConstantDescs.CD_MethodHandle));
        }

        final var carrier = ClassDesc.of("zeron.runtime.RaisedEffect");
        final var support = ClassDesc.of("zeron.runtime.EffectSupport");
        final var start = composer.newLabel();
        final var end = composer.newLabel();
        final var handler = composer.newLabel();
        final var throwableHandler = hasFrame ? composer.newLabel() : null;
        final var normal = composer.newLabel();
        final var done = composer.newLabel();

        composer.labelBinding(start);
        emitExpr(context, composer, match.scrutinee);
        storePipelineValue(context, composer, scrutinee, match.scrutinee.getType());
        if (hasFrame) {
            composer.invokestatic(support, "pop", MethodTypeDesc.of(ConstantDescs.CD_void));
        }
        composer.goto_(normal);
        composer.labelBinding(end);

        composer.labelBinding(handler);
        if (hasFrame) {
            composer.invokestatic(support, "pop", MethodTypeDesc.of(ConstantDescs.CD_void));
        }
        final var exception =
                declareLoopLocal(context, nextLoopTemporary(context, "handlerException"), TypeDescriptor.ofAny());
        final var payload =
                declareLoopLocal(context, nextLoopTemporary(context, "handlerPayload"), TypeDescriptor.ofAny());
        storePipelineValue(context, composer, exception, TypeDescriptor.ofAny());
        loadPipelineValue(context, composer, exception, TypeDescriptor.ofAny());
        composer.checkcast(carrier);
        composer.invokevirtual(carrier, "payload", MethodTypeDesc.of(ConstantDescs.CD_Object));
        storePipelineValue(context, composer, payload, TypeDescriptor.ofAny());

        final var orderedArms = orderedHandlerArms(context, match.effectArms).stream()
                .filter(arm -> arm.resumeBinding() == null)
                .toList();
        for (final var arm : orderedArms) {
            final var next = composer.newLabel();
            beginScope(context);
            try {
                declareMatchBindings(context, arm.pattern());
                emitExactEffectMatchTest(context, composer, payload, arm.resolvedEffectType(), next);
                emitMatchPattern(context, composer, arm.pattern(), payload, next);
                if (arm.suppressedBinding() != null) {
                    final var suppressedType =
                            TypeDescriptor.arrayOf(TypeDescriptor.ofAny().toNullable());
                    final var suppressed = declareLoopLocal(context, arm.suppressedBinding(), suppressedType);
                    loadPipelineValue(context, composer, exception, TypeDescriptor.ofAny());
                    composer.checkcast(carrier);
                    composer.invokevirtual(
                            carrier, "suppressedOutcomes", MethodTypeDesc.of(ConstantDescs.CD_Object.arrayType()));
                    composer.astore(suppressed.lvt() + context.localSlotOffset);
                }
                if (arm.guard() != null) {
                    emitExpr(context, composer, arm.guard());
                    composer.ifeq(next);
                }
                emitAmbiguousEffectCheck(context, composer, arm, orderedArms, payload);
                emitExpr(context, composer, arm.expression());
                emitConversion(context, composer, context.lastEmittedType, match.getType());
            } finally {
                endScope(context);
            }
            composer.goto_(done);
            composer.labelBinding(next);
        }

        loadPipelineValue(context, composer, exception, TypeDescriptor.ofAny());
        composer.checkcast(carrier);
        composer.athrow();
        if (hasFrame) {
            composer.labelBinding(throwableHandler);
            composer.invokestatic(support, "pop", MethodTypeDesc.of(ConstantDescs.CD_void));
            composer.athrow();
        }

        composer.labelBinding(normal);
        emitMatchValueDispatch(context, composer, match, scrutinee);
        composer.labelBinding(done);
        composer.exceptionCatch(start, end, handler, carrier);
        if (hasFrame) {
            composer.exceptionCatch(start, end, throwableHandler, ConstantDescs.CD_Throwable);
        }
    }

    private static void emitMatchChain(
            CompilationContext context, final CodeBuilder composer, final Expr.Match match, final Bind scrutinee) {
        final var done = composer.newLabel();
        final var noMatch = composer.newLabel();
        final var scrutineeDescriptor =
                TypeDescriptor.toJavaClassDesc(match.scrutinee.getType()).descriptorString();
        if (scrutineeDescriptor.startsWith("L") || scrutineeDescriptor.startsWith("[")) {
            loadPipelineValue(context, composer, scrutinee, match.scrutinee.getType());
            composer.ifnull(noMatch);
        }
        final var appliedSource = matchAppliedSource(match);
        for (final var arm : match.arms) {
            final var next = composer.newLabel();
            beginScope(context);
            try {
                declareMatchBindings(context, arm.pattern());
                if (!arm.pattern().wildcard()) {
                    emitMatchPattern(context, composer, arm.pattern(), scrutinee, next, appliedSource);
                }
                if (arm.guard() != null) {
                    emitExpr(context, composer, arm.guard());
                    composer.ifeq(next);
                }
                emitExpr(context, composer, arm.expression());
                emitConversion(context, composer, context.lastEmittedType, match.getType());
                composer.goto_(done);
            } finally {
                endScope(context);
            }
            composer.labelBinding(next);
        }

        composer.labelBinding(noMatch);
        emitNoMatchThrow(composer);
        composer.labelBinding(done);
    }

    private static void emitNoMatchThrow(final CodeBuilder composer) {
        final var exception = ClassDesc.of("java.lang.IllegalStateException");
        composer.new_(exception);
        composer.dup();
        composer.ldc("No match case accepted the runtime value.");
        composer.invokespecial(exception, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
        composer.athrow();
    }

    private static Bind emitMatchTemporary(
            final CompilationContext context, final String name, final TypeDescriptor type) {
        return declareLoopLocal(context, nextLoopTemporary(context, "match$" + name), type);
    }

    /// One ordered bootstrap label entry. A top-level OR alternative is flattened into its own
    /// entry so it can be selected independently.
    private record MatchSite(int armIndex, Expr.MatchPattern pattern, ClassDesc label) {}

    private record MatchLabelPlan(List<MatchSite> sites) {
        MatchLabelPlan {
            sites = List.copyOf(sites);
        }
    }

    private static final int MIN_DISTINCT_MATCH_LABELS = 4;
    private static final int MIN_TOTAL_MATCH_LABELS = 6;

    private static final ClassDesc SWITCH_BOOTSTRAPS = ClassDesc.of("java.lang.runtime.SwitchBootstraps");
    private static final DirectMethodHandleDesc TYPE_SWITCH_BOOTSTRAP = MethodHandleDesc.ofMethod(
            DirectMethodHandleDesc.Kind.STATIC,
            SWITCH_BOOTSTRAPS,
            "typeSwitch",
            MethodTypeDesc.of(
                    ConstantDescs.CD_CallSite,
                    ConstantDescs.CD_MethodHandles_Lookup,
                    ConstantDescs.CD_String,
                    ConstantDescs.CD_MethodType,
                    ConstantDescs.CD_Object.arrayType()));

    /// Returns `null` when any top-level alternative or label cannot be represented by the
    /// bootstrap, which leaves the match on the existing chain.
    private static MatchLabelPlan buildMatchLabelPlan(final Expr.Match match) {
        final var scrutineeLabel = matchLabelFor(match.scrutinee.getType());
        if (scrutineeLabel.isEmpty()) return null;
        final var sites = new ArrayList<MatchSite>();
        for (var armIndex = 0; armIndex < match.arms.size(); armIndex++) {
            final var alternatives = new ArrayList<Expr.MatchPattern>();
            collectTopLevelAlternatives(match.arms.get(armIndex).pattern(), alternatives);
            if (alternatives.isEmpty()) return null;
            for (final var alternative : alternatives) {
                if (alternative.literal() != null) return null;
                final Optional<ClassDesc> label;
                if (alternative.wildcard() || alternative.binding() != null) {
                    label = scrutineeLabel;
                } else {
                    label = matchLabelFor(alternative.resolvedType());
                }
                if (label.isEmpty()) return null;
                sites.add(new MatchSite(armIndex, alternative, label.get()));
            }
        }
        return sites.isEmpty() ? null : new MatchLabelPlan(sites);
    }

    private static void collectTopLevelAlternatives(
            final Expr.MatchPattern pattern, final List<Expr.MatchPattern> output) {
        if (!pattern.alternatives().isEmpty()) {
            for (final var alternative : pattern.alternatives()) {
                collectTopLevelAlternatives(alternative, output);
            }
            return;
        }
        output.add(pattern);
    }

    /// A conservative whitelist of descriptors whose runtime value is an ordinary, denotable
    /// reference class. Newtypes, holder-backed existentials, arrays, function shapes, nullable
    /// projections, and capture types fall back to the chain.
    private static Optional<ClassDesc> matchLabelFor(final TypeDescriptor type) {
        return switch (type) {
            case NominalDescriptor nominal -> {
                if (NewtypeRepresentations.isNewtype(nominal.name())
                        || StoredExistentialSupport.isHolderType(nominal)) {
                    yield Optional.empty();
                }
                yield Optional.of(ClassDesc.of(nominal.name()));
            }
            case GenericDescriptor generic -> {
                if (NewtypeRepresentations.isNewtype(generic.baseType().name())
                        || StoredExistentialSupport.requiresHolder(generic)
                        || StoredExistentialSupport.isHolderType(generic.baseType())) {
                    yield Optional.empty();
                }
                yield Optional.of(ClassDesc.of(generic.baseType().name()));
            }
            case TypeParameterDescriptor ignored13 -> Optional.of(ConstantDescs.CD_Object);
            case AnyDescriptor ignored14 -> Optional.of(ConstantDescs.CD_Object);
            case UnitDescriptor ignored15 -> Optional.of(ClassDesc.of("zeron.lang.Unit"));
            case StringDescriptor ignored16 -> Optional.of(ConstantDescs.CD_String);
            default -> Optional.empty();
        };
    }

    private static boolean useBootstrappedMatch(
            final CompilationContext context, final Expr.Match match, final MatchLabelPlan plan) {
        final Set<ClassDesc> distinct = new HashSet<>();
        for (final var site : plan.sites()) distinct.add(site.label());
        return shouldBootstrapMatch(
                context.options.matchDispatchMode(),
                CompilationOptions.AUTO_TYPE_SWITCH_GATE_PASSED,
                canEmitDirectMatch(match, plan),
                plan.sites().size(),
                distinct.size());
    }

    /// `auto` may only select the direct form. The restart form re-enters the bootstrap after every
    /// refuted label or failed guard and measured 1.35–1.52× slower than the chain, so it stays a
    /// forced-only validation path regardless of the host-size gate.
    static boolean shouldBootstrapMatch(
            final CompilationOptions.MatchDispatchMode mode,
            final boolean gatePassed,
            final boolean directForm,
            final int totalLabels,
            final int distinctLabels) {
        return switch (mode) {
            case CHAIN -> false;
            case TYPE_SWITCH -> true;
            case AUTO -> gatePassed && directForm && meetsMatchLabelThreshold(totalLabels, distinctLabels);
        };
    }

    static boolean meetsMatchLabelThreshold(final int totalLabels, final int distinctLabels) {
        if (distinctLabels <= 1) return false;
        return distinctLabels >= MIN_DISTINCT_MATCH_LABELS
                || (totalLabels >= MIN_TOTAL_MATCH_LABELS && distinctLabels >= 2);
    }

    private static void emitTypeSwitchMatch(
            final CompilationContext context,
            final CodeBuilder composer,
            final Expr.Match match,
            final Bind scrutinee,
            final MatchLabelPlan plan) {
        if (canEmitDirectMatch(match, plan)) {
            emitDirectTypeSwitchMatch(context, composer, match, scrutinee, plan);
        } else {
            emitRestartTypeSwitchMatch(context, composer, match, scrutinee, plan);
        }
    }

    /// The direct form is sound only when no arm has a guard and every selected alternative is total
    /// after its top-level label has matched. Then the call site is followed by one `tableswitch`
    /// into the selected arm bodies, with no restart local, loop, or restart block.
    private static boolean canEmitDirectMatch(final Expr.Match match, final MatchLabelPlan plan) {
        final var appliedSource = matchAppliedSource(match);
        for (final var arm : match.arms) {
            if (arm.guard() != null) return false;
        }
        for (final var site : plan.sites()) {
            if (canRefuteAfterLabel(site.pattern(), appliedSource)) return false;
        }
        return true;
    }

    /// Mirrors the failure branches of {@link #emitSelectedMatchPattern}: a selected alternative
    /// refutes when it repeats an applied-identity test, when a refutable named-pattern helper
    /// returns `null`, or when a nested pattern performs its own test. A wildcard, a binding, and a
    /// total property read have no failure path.
    private static boolean canRefuteAfterLabel(final Expr.MatchPattern pattern, final TypeDescriptor appliedSource) {
        if (pattern.wildcard() || pattern.binding() != null) return false;
        if (pattern.literal() != null) return true;
        if (!pattern.alternatives().isEmpty()) {
            for (final var alternative : pattern.alternatives()) {
                if (canRefuteAfterLabel(alternative, appliedSource)) return true;
            }
            return false;
        }
        if (shouldEmitAppliedDescriptor(appliedSource, pattern.resolvedType())) return true;
        // A refutable named pattern can fail through its own condition; a total one always produces
        // its outputs, so its `null` failure branch is unreachable.
        if (pattern.extractor() != null
                && !pattern.legacyProperty()
                && (pattern.declaration() == null || pattern.declaration().refutable())) {
            return true;
        }
        for (final var argument : pattern.arguments()) {
            if (canRefuteNestedPattern(argument)) return true;
        }
        return false;
    }

    /// A nested argument is emitted through `emitMatchPattern`, which repeats the erased-class test
    /// or the literal test. Only a wildcard and a plain binding are failure-free there.
    private static boolean canRefuteNestedPattern(final Expr.MatchPattern pattern) {
        if (!pattern.alternatives().isEmpty()) {
            for (final var alternative : pattern.alternatives()) {
                if (canRefuteNestedPattern(alternative)) return true;
            }
            return false;
        }
        if (pattern.literal() != null) return true;
        return !pattern.wildcard() && pattern.binding() == null;
    }

    private static void emitDirectTypeSwitchMatch(
            final CompilationContext context,
            final CodeBuilder composer,
            final Expr.Match match,
            final Bind scrutinee,
            final MatchLabelPlan plan) {
        final var sites = plan.sites();
        final var siteCount = sites.size();
        final var done = composer.newLabel();
        final var noMatch = composer.newLabel();
        final var appliedSource = matchAppliedSource(match);

        // An arm with a single site binds its case label as the arm label: the selected pattern then
        // falls straight into the arm body, with no `goto` and one stack-map frame instead of two.
        final var armSiteCounts = new int[match.arms.size()];
        for (final var site : sites) armSiteCounts[site.armIndex()]++;
        final var caseLabels = new Label[siteCount];
        final var armLabels = new Label[match.arms.size()];
        for (var index = 0; index < siteCount; index++) {
            final var armIndex = sites.get(index).armIndex();
            caseLabels[index] = composer.newLabel();
            if (armSiteCounts[armIndex] == 1) armLabels[armIndex] = caseLabels[index];
        }
        for (var index = 0; index < armLabels.length; index++) {
            if (armLabels[index] == null) armLabels[index] = composer.newLabel();
        }

        final var selectorClass = TypeDescriptor.toJavaClassDesc(match.scrutinee.getType());
        final var invocationType = MethodTypeDesc.of(ConstantDescs.CD_int, selectorClass, ConstantDescs.CD_int);
        final var bootstrapArguments =
                sites.stream().map(site -> (ConstantDesc) site.label()).toArray(ConstantDesc[]::new);

        loadPipelineValue(context, composer, scrutinee, scrutinee.type());
        composer.iconst_0();
        composer.invokedynamic(
                DynamicCallSiteDesc.of(TYPE_SWITCH_BOOTSTRAP, "typeSwitch", invocationType, bootstrapArguments));
        final var cases = new ArrayList<SwitchCase>();
        for (var index = 0; index < siteCount; index++) {
            cases.add(SwitchCase.of(index, caseLabels[index]));
        }
        composer.tableswitch(noMatch, cases);

        for (var armIndex = 0; armIndex < match.arms.size(); armIndex++) {
            final var arm = match.arms.get(armIndex);
            beginScope(context);
            try {
                declareMatchBindings(context, arm.pattern());
                for (var index = 0; index < siteCount; index++) {
                    final var site = sites.get(index);
                    if (site.armIndex() != armIndex) continue;
                    composer.labelBinding(caseLabels[index]);
                    // A total plan never reaches this failure target; if the plan is ever wrong, the
                    // match reports the no-match error instead of looping.
                    emitSelectedMatchPattern(context, composer, site.pattern(), scrutinee, noMatch, appliedSource);
                    if (caseLabels[index] != armLabels[armIndex]) {
                        composer.goto_(armLabels[armIndex]);
                    }
                }
                if (armSiteCounts[armIndex] != 1) composer.labelBinding(armLabels[armIndex]);
                emitExpr(context, composer, arm.expression());
                emitConversion(context, composer, context.lastEmittedType, match.getType());
                composer.goto_(done);
            } finally {
                endScope(context);
            }
        }

        composer.labelBinding(noMatch);
        emitNoMatchThrow(composer);
        composer.labelBinding(done);
    }

    private static void emitRestartTypeSwitchMatch(
            final CompilationContext context,
            final CodeBuilder composer,
            final Expr.Match match,
            final Bind scrutinee,
            final MatchLabelPlan plan) {
        final var sites = plan.sites();
        final var siteCount = sites.size();
        final var done = composer.newLabel();
        final var noMatch = composer.newLabel();
        final var loop = composer.newLabel();
        final var appliedSource = matchAppliedSource(match);

        final var restart = emitMatchTemporary(context, "restart", TypeDescriptor.ofInt());
        composer.iconst_0();
        storePipelineValue(context, composer, restart, TypeDescriptor.ofInt());

        final var caseLabels = new Label[siteCount];
        for (var index = 0; index < siteCount; index++) caseLabels[index] = composer.newLabel();
        final var restartLabels = new Label[siteCount];
        for (var index = 1; index < siteCount; index++) restartLabels[index] = composer.newLabel();
        final var armLabels = new Label[match.arms.size()];
        for (var index = 0; index < armLabels.length; index++) armLabels[index] = composer.newLabel();

        final var selectorClass = TypeDescriptor.toJavaClassDesc(match.scrutinee.getType());
        final var invocationType = MethodTypeDesc.of(ConstantDescs.CD_int, selectorClass, ConstantDescs.CD_int);
        final var bootstrapArguments =
                sites.stream().map(site -> (ConstantDesc) site.label()).toArray(ConstantDesc[]::new);

        composer.labelBinding(loop);
        loadPipelineValue(context, composer, scrutinee, scrutinee.type());
        loadPipelineValue(context, composer, restart, TypeDescriptor.ofInt());
        composer.invokedynamic(
                DynamicCallSiteDesc.of(TYPE_SWITCH_BOOTSTRAP, "typeSwitch", invocationType, bootstrapArguments));
        final var cases = new ArrayList<SwitchCase>();
        for (var index = 0; index < siteCount; index++) {
            cases.add(SwitchCase.of(index, caseLabels[index]));
        }
        composer.tableswitch(noMatch, cases);

        for (var armIndex = 0; armIndex < match.arms.size(); armIndex++) {
            final var arm = match.arms.get(armIndex);
            beginScope(context);
            try {
                declareMatchBindings(context, arm.pattern());
                for (var index = 0; index < siteCount; index++) {
                    final var site = sites.get(index);
                    if (site.armIndex() != armIndex) continue;
                    composer.labelBinding(caseLabels[index]);
                    emitSelectedMatchPattern(
                            context,
                            composer,
                            site.pattern(),
                            scrutinee,
                            restartTarget(loop, noMatch, restartLabels, index + 1, siteCount),
                            appliedSource);
                    composer.goto_(armLabels[armIndex]);
                }
                composer.labelBinding(armLabels[armIndex]);
                if (arm.guard() != null) {
                    emitExpr(context, composer, arm.guard());
                    composer.ifeq(restartTarget(loop, noMatch, restartLabels, armEndIndex(sites, armIndex), siteCount));
                }
                emitExpr(context, composer, arm.expression());
                emitConversion(context, composer, context.lastEmittedType, match.getType());
                composer.goto_(done);
            } finally {
                endScope(context);
            }
        }

        for (var index = 1; index < siteCount; index++) {
            composer.labelBinding(restartLabels[index]);
            composer.ldc(index);
            storePipelineValue(context, composer, restart, TypeDescriptor.ofInt());
            composer.goto_(loop);
        }

        composer.labelBinding(noMatch);
        emitNoMatchThrow(composer);
        composer.labelBinding(done);
    }

    private static int armEndIndex(final List<MatchSite> sites, final int armIndex) {
        var index = 0;
        while (index < sites.size() && sites.get(index).armIndex() <= armIndex) index++;
        return index;
    }

    /// The restart at `siteCount` must jump straight to the no-match block; calling the bootstrap
    /// with an out-of-range restart index throws `IndexOutOfBoundsException`.
    private static Label restartTarget(
            final Label loop, final Label noMatch, final Label[] restartLabels, final int index, final int siteCount) {
        if (index <= 0) return loop;
        if (index >= siteCount) return noMatch;
        return restartLabels[index];
    }

    private static void declareMatchBindings(final CompilationContext context, final Expr.MatchPattern pattern) {
        if (!pattern.alternatives().isEmpty()) {
            declareMatchBindings(context, pattern.alternatives().getFirst());
            return;
        }
        if (pattern.alias() != null) declareMatchBinding(context, pattern.alias(), pattern.resolvedType());
        if (pattern.binding() != null) declareMatchBinding(context, pattern.binding(), pattern.resolvedType());
        if (pattern.restBinding() != null) {
            declareMatchBinding(context, pattern.restBinding(), pattern.restBindingType());
        }
        for (final var argument : pattern.arguments()) declareMatchBindings(context, argument);
    }

    private static void declareMatchBinding(
            final CompilationContext context, final Token name, final TypeDescriptor type) {
        context.symbols.declareSymbol(SyntheticNames.SYNTHETIC_VAR, name, type, BindingMutability.IMMUTABLE);
        context.symbols.define(name);
    }

    /// A generic effect case is selected by the erased payload class and the exact application
    /// descriptor carried by that payload. A null or foreign descriptor simply falls through to
    /// the next case, so `case Effect` remains a safe catch-all.
    private static void emitExactEffectMatchTest(
            final CompilationContext context,
            final CodeBuilder composer,
            final Bind payload,
            final TypeDescriptor effectType,
            final Label failure) {
        if (!(effectType instanceof GenericDescriptor generic)) return;
        final var targetClass = TypeDescriptor.toJavaClassDesc(generic);
        loadPipelineValue(context, composer, payload, payload.type());
        composer.instanceOf(targetClass);
        composer.ifeq(failure);
        emitExactDescriptorEquality(context, composer, generic, failure, () -> {
            loadPipelineValue(context, composer, payload, payload.type());
            composer.checkcast(targetClass);
            composer.invokevirtual(
                    targetClass,
                    NominalTypeEmitter.EFFECT_DESCRIPTOR_ACCESSOR,
                    MethodTypeDesc.of(RuntimeTypeDescriptorEmitter.DESCRIPTOR_CLASS));
        });
    }

    /// Emits the ZEP-0015 identity comparison shared by handler cases and applied `match` arms.
    /// The source supplier must leave the source descriptor on the stack; the target descriptor
    /// is always a closed constant or a closed composition.
    private static void emitExactDescriptorEquality(
            final CompilationContext context,
            final CodeBuilder composer,
            final TypeDescriptor target,
            final Label failure,
            final Runnable pushSource) {
        final var descriptor = emitMatchTemporary(context, "descriptor", RuntimeTypeDescriptorEmitter.DESCRIPTOR_TYPE);
        pushSource.run();
        storePipelineValue(context, composer, descriptor, RuntimeTypeDescriptorEmitter.DESCRIPTOR_TYPE);
        loadPipelineValue(context, composer, descriptor, descriptor.type());
        composer.ifnull(failure);
        loadPipelineValue(context, composer, descriptor, descriptor.type());
        RuntimeTypeDescriptorEmitter.emit(context, composer, target);
        composer.invokevirtual(
                RuntimeTypeDescriptorEmitter.DESCRIPTOR_CLASS,
                "equals",
                MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
        composer.ifeq(failure);
    }

    private static void emitMatchPattern(
            final CompilationContext context,
            final CodeBuilder composer,
            final Expr.MatchPattern pattern,
            final Bind value,
            final Label failure) {
        emitMatchPattern(context, composer, pattern, value, failure, null);
    }

    private static void emitMatchPattern(
            final CompilationContext context,
            final CodeBuilder composer,
            final Expr.MatchPattern pattern,
            final Bind value,
            final Label failure,
            final TypeDescriptor appliedSource) {
        if (!pattern.alternatives().isEmpty()) {
            final var matched = composer.newLabel();
            for (int i = 0; i < pattern.alternatives().size(); i++) {
                final var alternativeFailure = i == pattern.alternatives().size() - 1 ? failure : composer.newLabel();
                emitMatchPattern(
                        context, composer, pattern.alternatives().get(i), value, alternativeFailure, appliedSource);
                composer.goto_(matched);
                if (i != pattern.alternatives().size() - 1) {
                    composer.labelBinding(alternativeFailure);
                }
            }
            composer.labelBinding(matched);
            return;
        }
        if (pattern.literal() != null) {
            emitLiteralPattern(context, composer, pattern, value, failure);
            return;
        }
        if (pattern.wildcard()) return;
        if (pattern.binding() != null) {
            storeMatchBinding(context, composer, pattern.binding(), pattern.resolvedType(), value);
            return;
        }
        if (pattern.aggregatePattern() && !pattern.productPattern()) {
            emitArrayMatchPattern(context, composer, pattern, value, failure);
            return;
        }

        final var matchType = pattern.resolvedType();
        final var targetClass = TypeDescriptor.toJavaClassDesc(matchType);
        loadPipelineValue(context, composer, value, value.type());
        composer.instanceOf(targetClass);
        composer.ifeq(failure);
        emitSelectedMatchPattern(context, composer, pattern, value, failure, appliedSource);
    }

    private static void emitArrayMatchPattern(
            final CompilationContext context,
            final CodeBuilder composer,
            final Expr.MatchPattern pattern,
            final Bind value,
            final Label failure) {
        final var resolved = pattern.resolvedType();
        final var arrayType = resolved instanceof ReferenceDescriptor reference
                        && reference.baseType() instanceof ArrayDescriptor array
                ? array
                : (ArrayDescriptor) resolved;
        loadPipelineValue(context, composer, value, value.type());
        composer.ifnull(failure);
        final var fixedCount = pattern.arguments().size();
        loadPipelineValue(context, composer, value, value.type());
        composer.arraylength();
        composer.ldc(fixedCount);
        if (pattern.restBinding() != null) composer.if_icmplt(failure);
        else composer.if_icmpne(failure);
        if (pattern.alias() != null) {
            storeMatchBinding(context, composer, pattern.alias(), pattern.resolvedType(), value);
        }
        for (int index = 0; index < fixedCount; index++) {
            final var argument = pattern.arguments().get(index);
            final var elementType = arrayType.elementType();
            final var output = emitMatchTemporary(context, "element", elementType);
            loadPipelineValue(context, composer, value, value.type());
            composer.ldc(index);
            composer.aaload();
            emitArrayReadConversion(context, composer, elementType);
            if (StoredExistentialSupport.requiresHolder(elementType)) {
                emitStoredUnpack(context, composer, elementType);
            }
            storePipelineValue(context, composer, output, elementType);
            emitMatchPattern(context, composer, argument, output, failure);
        }
        if (pattern.restBinding() != null) {
            final var restTemp = emitMatchTemporary(context, "rest", arrayType);
            loadPipelineValue(context, composer, value, value.type());
            composer.arraylength();
            composer.ldc(fixedCount);
            composer.isub();
            composer.anewarray(ClassDesc.of("java.lang.Object"));
            storePipelineValue(context, composer, restTemp, arrayType);
            loadPipelineValue(context, composer, value, value.type());
            composer.ldc(fixedCount);
            loadPipelineValue(context, composer, restTemp, arrayType);
            composer.iconst_0();
            loadPipelineValue(context, composer, restTemp, arrayType);
            composer.arraylength();
            composer.invokestatic(
                    ClassDesc.of("java.lang.System"),
                    "arraycopy",
                    MethodTypeDesc.of(
                            ConstantDescs.CD_void,
                            ConstantDescs.CD_Object,
                            ConstantDescs.CD_int,
                            ConstantDescs.CD_Object,
                            ConstantDescs.CD_int,
                            ConstantDescs.CD_int));
            storeMatchBinding(context, composer, pattern.restBinding(), pattern.restBindingType(), restTemp);
        }
    }

    /// Emits the remainder of a class-testing pattern after its top-level erased-class test has
    /// succeeded. The bootstrapped path passes a pattern whose class label the bootstrap already
    /// selected; only the `instanceof` is omitted.
    private static void emitSelectedMatchPattern(
            final CompilationContext context,
            final CodeBuilder composer,
            final Expr.MatchPattern pattern,
            final Bind value,
            final Label failure,
            final TypeDescriptor appliedSource) {
        if (pattern.wildcard()) return;
        if (pattern.binding() != null) {
            storeMatchBinding(context, composer, pattern.binding(), pattern.resolvedType(), value);
            return;
        }
        if (pattern.literal() != null) {
            throw new IllegalStateException("A literal pattern is not eligible for selected emission.");
        }
        final var matchType = pattern.resolvedType();
        final var targetClass = TypeDescriptor.toJavaClassDesc(matchType);
        if (!pattern.sumCase() && shouldEmitAppliedDescriptor(appliedSource, matchType)) {
            emitExactDescriptorEquality(
                    context,
                    composer,
                    matchType,
                    failure,
                    () -> RuntimeTypeDescriptorEmitter.emit(context, composer, appliedSource));
        }

        final var matchedValue = emitMatchTemporary(context, "value", matchType);
        loadPipelineValue(context, composer, value, value.type());
        if (!context.resolution.isJvmSubtype(matchType, value.type())) {
            composer.checkcast(targetClass);
        }
        storePipelineValue(context, composer, matchedValue, matchType);
        if (pattern.alias() != null) {
            storeMatchBinding(context, composer, pattern.alias(), matchType, matchedValue);
        }
        if (pattern.sumCase()) {
            final var caseDeclaration = context.resolution.classes().get(matchType.name());
            if (caseDeclaration == null) throw new IllegalStateException("Resolved sum case class not found.");
            final var substitutions = TypeSubstitution.substitutionsFor(caseDeclaration.typeParameters(), matchType);
            for (int index = 0; index < pattern.arguments().size(); index++) {
                final var argument = pattern.arguments().get(index);
                if (argument.wildcard()) continue;
                final var payloadType = argument.resolvedType();
                final var declaredPayloadType =
                        caseDeclaration.fields().get(index).type();
                final var erasedPayloadType = TypeSubstitution.erase(declaredPayloadType);
                final var sourcePayloadType = TypeSubstitution.substitute(declaredPayloadType, substitutions);
                final var sourceRepresentation = StoredExistentialSupport.runtimeRepresentation(sourcePayloadType);
                final var output = emitMatchTemporary(context, "sumPayload", payloadType);
                loadPipelineValue(context, composer, matchedValue, matchType);
                composer.invokevirtual(
                        targetClass,
                        "$zeron$payload$" + index,
                        MethodTypeDesc.of(TypeDescriptor.toJavaClassDesc(erasedPayloadType)));
                emitConversion(
                        context, composer, erasedPayloadType, payloadType, sourceRepresentation, sourcePayloadType);
                storePipelineValue(context, composer, output, payloadType);
                emitMatchPattern(context, composer, argument, output, failure);
            }
            return;
        }
        if (pattern.productPattern()) {
            final var productDeclaration = context.resolution.classes().get(matchType.name());
            if (productDeclaration == null) {
                throw new IllegalStateException("Resolved product class not found.");
            }
            final var substitutions = TypeSubstitution.substitutionsFor(productDeclaration.typeParameters(), matchType);
            final var dataComponents = productDeclaration.dataClass() ? productDeclaration.dataComponents() : null;
            final var componentCount =
                    dataComponents == null ? productDeclaration.properties().size() : dataComponents.size();
            for (int index = 0; index < Math.min(pattern.arguments().size(), componentCount); index++) {
                final var argument = pattern.arguments().get(index);
                if (argument.wildcard()) continue;
                final var componentName = dataComponents == null
                        ? productDeclaration.properties().get(index).name()
                        : dataComponents.get(index).name();
                final var declaredComponentType = dataComponents == null
                        ? productDeclaration.properties().get(index).type()
                        : dataComponents.get(index).type();
                final var erasedComponentType = TypeSubstitution.erase(declaredComponentType);
                final var sourceComponentType = TypeSubstitution.substitute(declaredComponentType, substitutions);
                final var sourceRepresentation = StoredExistentialSupport.runtimeRepresentation(sourceComponentType);
                final var componentType = argument.resolvedType();
                final var output = emitMatchTemporary(context, "productComponent", componentType);
                loadPipelineValue(context, composer, matchedValue, matchType);
                composer.invokevirtual(
                        targetClass,
                        Stmt.propertyGetterName(componentName.lexeme()),
                        MethodTypeDesc.of(TypeDescriptor.toJavaClassDesc(erasedComponentType)));
                emitConversion(
                        context,
                        composer,
                        erasedComponentType,
                        componentType,
                        sourceRepresentation,
                        sourceComponentType);
                storePipelineValue(context, composer, output, componentType);
                emitMatchPattern(context, composer, argument, output, failure);
            }
            return;
        }
        if (pattern.extractor() == null) return;

        final var outputValues = new ArrayList<Bind>();
        var typedCarrierOutputs = false;
        if (pattern.legacyProperty()) {
            final var propertyType = TypeSubstitution.erase(pattern.declaredPatternType());
            final var getterName = Stmt.propertyGetterName(pattern.extractor().lexeme());
            loadPipelineValue(context, composer, matchedValue, matchType);
            composer.invokevirtual(
                    targetClass,
                    getterName,
                    toJavaMethodDescriptor(TypeDescriptor.functionOf(getterName, propertyType)));
            emitConversion(context, composer, propertyType, pattern.resolvedPatternType());
            final var output = emitMatchTemporary(context, "output", pattern.resolvedPatternType());
            storePipelineValue(context, composer, output, pattern.resolvedPatternType());
            outputValues.add(output);
        } else if (context.metadata.metadataTypeNames().contains(matchType.name())) {
            loadPipelineValue(context, composer, matchedValue, matchType);
            composer.invokevirtual(
                    targetClass,
                    Stmt.Pattern.helperName(pattern.extractor().lexeme()),
                    MethodTypeDesc.of(ConstantDescs.CD_Object.arrayType()));
            final var outputArray =
                    emitMatchTemporary(context, "outputs", TypeDescriptor.arrayOf(TypeDescriptor.ofAny()));
            storePipelineValue(context, composer, outputArray, TypeDescriptor.arrayOf(TypeDescriptor.ofAny()));
            loadPipelineValue(context, composer, outputArray, TypeDescriptor.arrayOf(TypeDescriptor.ofAny()));
            composer.ifnull(failure);
            for (int i = 0; i < pattern.arguments().size(); i++) {
                final var output = emitMatchTemporary(context, "output", TypeDescriptor.ofAny());
                loadPipelineValue(context, composer, outputArray, TypeDescriptor.arrayOf(TypeDescriptor.ofAny()));
                composer.ldc(i);
                composer.aaload();
                storePipelineValue(context, composer, output, TypeDescriptor.ofAny());
                outputValues.add(output);
            }
        } else {
            final var resultName = Stmt.Pattern.resultClassName(
                    matchType.name(), pattern.extractor().lexeme());
            final var resultClass = ClassDesc.of(resultName);
            loadPipelineValue(context, composer, matchedValue, matchType);
            composer.invokevirtual(
                    targetClass,
                    Stmt.Pattern.typedHelperName(pattern.extractor().lexeme()),
                    MethodTypeDesc.of(resultClass));
            final var resultType = TypeDescriptor.ofName(resultName);
            final var result = emitMatchTemporary(context, "outputs", resultType);
            storePipelineValue(context, composer, result, resultType);
            loadPipelineValue(context, composer, result, resultType);
            composer.ifnull(failure);
            typedCarrierOutputs = true;
            for (int i = 0; i < pattern.arguments().size(); i++) {
                final var declaredOutputType =
                        pattern.declaration().outputs().get(i).type();
                final var fieldType = TypeDescriptor.toJavaClassDesc(declaredOutputType);
                final var expectedType = pattern.arguments().get(i).resolvedType();
                loadPipelineValue(context, composer, result, resultType);
                composer.getfield(resultClass, Stmt.Pattern.resultFieldName(i), fieldType);
                emitConversion(context, composer, declaredOutputType, expectedType);
                final var output = emitMatchTemporary(context, "output", expectedType);
                storePipelineValue(context, composer, output, expectedType);
                outputValues.add(output);
            }
        }

        for (int i = 0; i < pattern.arguments().size(); i++) {
            final var argument = pattern.arguments().get(i);
            final var outputValue = outputValues.get(i);
            if (pattern.legacyProperty() || typedCarrierOutputs) {
                emitMatchPattern(context, composer, argument, outputValue, failure);
            } else {
                final var expectedType = argument.resolvedType();
                final var typedOutput = emitMatchTemporary(context, "typedOutput", expectedType);
                loadPipelineValue(context, composer, outputValue, TypeDescriptor.ofAny());
                emitConversion(context, composer, TypeDescriptor.ofAny(), expectedType);
                storePipelineValue(context, composer, typedOutput, expectedType);
                emitMatchPattern(context, composer, argument, typedOutput, failure);
            }
        }
    }

    private static TypeDescriptor matchAppliedSource(final Expr.Match match) {
        final var type = match.scrutinee.getType() instanceof ReferenceDescriptor reference
                ? reference.baseType()
                : match.scrutinee.getType();
        return TypeDescriptor.hasRuntimeDescriptorSource(type) ? type : null;
    }

    /// Only an arm whose erased class agrees with the scrutinee can be an exact applied arm. A
    /// reified type parameter is the one exception: its concrete value may be any class, so the
    /// target class test supplies the erased part and the descriptor supplies the argument identity.
    /// Sum-case and sealed-contract patterns keep their erased static behavior.
    private static boolean shouldEmitAppliedDescriptor(final TypeDescriptor source, final TypeDescriptor target) {
        if (source == null || !(target instanceof GenericDescriptor)) return false;
        if (target.equals(source)) return false;
        if (!TypeDescriptor.hasRuntimeDescriptorSource(source)) return false;
        return source instanceof TypeParameterDescriptor || source.name().equals(target.name());
    }

    private static void storeMatchBinding(
            final CompilationContext context,
            final CodeBuilder composer,
            final Token name,
            final TypeDescriptor type,
            final Bind value) {
        loadPipelineValue(context, composer, value, value.type());
        emitConversion(
                context,
                composer,
                value.type(),
                type,
                StoredExistentialSupport.requiresHolder(value.type())
                        ? StoredExistentialSupport.runtimeRepresentation(value.type())
                        : value.type());
        final var binding = context.symbols.getSymbol(name);
        composer.storeLocal(
                TypeKind.fromDescriptor(TypeDescriptor.toJavaClassDesc(type).descriptorString()),
                binding.lvt() + context.localSlotOffset);
    }

    private static void emitLiteralPattern(
            final CompilationContext context,
            final CodeBuilder composer,
            final Expr.MatchPattern pattern,
            final Bind value,
            final Label failure) {
        final var literal = pattern.literal();
        loadPipelineValue(context, composer, value, value.type());
        switch (literal.getType()) {
            case IntDescriptor ignored17 -> {
                final var intValue = literal.exactInteger() == null
                        ? literal.value instanceof java.math.BigInteger exact
                                ? exact.intValueExact()
                                : (Integer) literal.value
                        : literal.exactInteger().intValueExact();
                composer.ldc(intValue);
                composer.if_icmpne(failure);
            }
            case CharDescriptor ignored18 -> {
                composer.ldc((Integer) literal.value);
                composer.if_icmpne(failure);
            }
            case LongDescriptor ignored19 -> {
                composer.ldc((Long) literal.value);
                composer.lcmp();
                composer.ifne(failure);
            }
            case BooleanDescriptor ignored20 -> {
                if ((Boolean) literal.value) composer.iconst_1();
                else composer.iconst_0();
                composer.if_icmpne(failure);
            }
            case StringDescriptor ignored21 -> {
                composer.ldc((String) literal.value);
                composer.invokevirtual(
                        ConstantDescs.CD_String,
                        "equals",
                        MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                composer.ifeq(failure);
            }
            default -> throw new IllegalStateException("Unsupported resolved literal pattern type.");
        }
        if (pattern.alias() != null) {
            storeMatchBinding(context, composer, pattern.alias(), pattern.resolvedType(), value);
        }
    }

    static void emitRaise(final CompilationContext context, final CodeBuilder composer, final Expr.Raise perform) {
        emitExpr(context, composer, perform.effect);
        emitConversion(context, composer, context.lastEmittedType, TypeDescriptor.ofAny());
        if (perform.effect.getType() instanceof TypeParameterDescriptor parameter && parameter.isEffectKind()) {
            final var support = ClassDesc.of("zeron.runtime.EffectSupport");
            composer.invokestatic(
                    support, "requireEffect", MethodTypeDesc.of(ConstantDescs.CD_Object, ConstantDescs.CD_Object));
        }
        if (hasResponse(context, perform.effect.getType())) {
            composer.invokestatic(
                    ClassDesc.of("zeron.runtime.EffectSupport"),
                    "perform",
                    MethodTypeDesc.of(ConstantDescs.CD_Object, ConstantDescs.CD_Object));
            emitConversion(context, composer, TypeDescriptor.ofAny(), perform.getType());
            context.lastEmittedType = perform.getType();
            return;
        }
        final var carrier = ClassDesc.of("zeron.runtime.RaisedEffect");
        composer.new_(carrier);
        composer.dup_x1();
        composer.swap();
        composer.invokespecial(carrier, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object));
        composer.athrow();
        context.lastEmittedType = TypeDescriptor.ofNever();
    }

    private static boolean hasResponse(final CompilationContext context, final TypeDescriptor effectType) {
        var erased = TypeSubstitution.erase(effectType);
        if (erased instanceof ReferenceDescriptor reference) erased = reference.baseType();
        if (!(erased instanceof NominalDescriptor nominal)) return false;
        final var declaration = context.resolution.classes().get(nominal.name());
        return declaration != null && declaration.responseType() != null;
    }

    static void emitHandle(final CompilationContext context, final CodeBuilder composer, final Expr.Handle handle) {
        if (handle.handler != null) {
            emitHandlerApplication(context, composer, handle);
            return;
        }
        if (handle.frameHandler() != null) {
            final var frameType = (FunctionDescriptor) handle.frameHandler().getType();
            if (frameType.arity() == 2 && handle.level3Body() != null) {
                emitLevel3Handle(context, composer, handle);
            } else {
                emitResumingHandle(context, composer, handle);
            }
            return;
        }
        final var carrier = ClassDesc.of("zeron.runtime.RaisedEffect");
        beginScope(context);
        final var start = composer.newLabel();
        final var end = composer.newLabel();
        final var handler = composer.newLabel();
        final var done = composer.newLabel();

        composer.labelBinding(start);
        emitExpr(context, composer, handle.expression);
        emitConversion(context, composer, context.lastEmittedType, handle.getType());
        composer.goto_(done);
        composer.labelBinding(end);
        composer.labelBinding(handler);
        final var exception =
                declareLoopLocal(context, nextLoopTemporary(context, "handlerException"), TypeDescriptor.ofAny());
        final var payload =
                declareLoopLocal(context, nextLoopTemporary(context, "handlerPayload"), TypeDescriptor.ofAny());
        storePipelineValue(context, composer, exception, TypeDescriptor.ofAny());
        loadPipelineValue(context, composer, exception, TypeDescriptor.ofAny());
        composer.checkcast(carrier);
        composer.invokevirtual(carrier, "payload", MethodTypeDesc.of(ConstantDescs.CD_Object));
        storePipelineValue(context, composer, payload, TypeDescriptor.ofAny());

        final var orderedArms = orderedHandlerArms(context, handle.arms).stream()
                .filter(arm -> arm.resumeBinding() == null)
                .toList();
        for (final var arm : orderedArms) {
            final var next = composer.newLabel();
            beginScope(context);
            try {
                declareMatchBindings(context, arm.pattern());
                emitExactEffectMatchTest(context, composer, payload, arm.resolvedEffectType(), next);
                emitMatchPattern(context, composer, arm.pattern(), payload, next);
                if (arm.suppressedBinding() != null) {
                    final var suppressedType =
                            TypeDescriptor.arrayOf(TypeDescriptor.ofAny().toNullable());
                    final var suppressed = declareLoopLocal(context, arm.suppressedBinding(), suppressedType);
                    loadPipelineValue(context, composer, exception, TypeDescriptor.ofAny());
                    composer.checkcast(carrier);
                    composer.invokevirtual(
                            carrier, "suppressedOutcomes", MethodTypeDesc.of(ConstantDescs.CD_Object.arrayType()));
                    composer.astore(suppressed.lvt() + context.localSlotOffset);
                }
                if (arm.guard() != null) {
                    emitExpr(context, composer, arm.guard());
                    composer.ifeq(next);
                }
                emitAmbiguousEffectCheck(context, composer, arm, orderedArms, payload);
                emitExpr(context, composer, arm.expression());
                // A resuming arm produces the perform response, not the protected expression's
                // result. Its value returns to EffectSupport.perform; execution then continues
                // inside the protected expression.
                if (arm.resumeBinding() == null) {
                    emitConversion(context, composer, context.lastEmittedType, handle.getType());
                }
            } finally {
                endScope(context);
            }
            composer.goto_(done);
            composer.labelBinding(next);
        }

        loadPipelineValue(context, composer, exception, TypeDescriptor.ofAny());
        composer.checkcast(carrier);
        composer.athrow();
        composer.labelBinding(done);
        composer.exceptionCatch(start, end, handler, carrier);
        endScope(context);
        context.lastEmittedType = handle.getType();
    }

    private static void emitResumingHandle(
            final CompilationContext context, final CodeBuilder composer, final Expr.Handle handle) {
        final var frameType = (FunctionDescriptor) handle.frameHandler().getType();
        final var frame = declareLoopLocal(context, nextLoopTemporary(context, "handlerFrame"), frameType);
        emitExpr(context, composer, handle.frameHandler());
        storePipelineValue(context, composer, frame, frameType);
        loadPipelineValue(context, composer, frame, frameType);
        final var invokeType = MethodTypeDesc.of(ConstantDescs.CD_Object, ConstantDescs.CD_Object);
        composer.ldc(MethodHandleDesc.ofMethod(
                DirectMethodHandleDesc.Kind.INTERFACE_VIRTUAL,
                TypeDescriptor.toJavaClassDesc(frameType),
                "invoke",
                invokeType));
        composer.invokestatic(
                ClassDesc.of("zeron.runtime.EffectSupport"),
                "push",
                MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object, ConstantDescs.CD_MethodHandle));

        final var carrier = ClassDesc.of("zeron.runtime.RaisedEffect");
        beginScope(context);
        final var start = composer.newLabel();
        final var end = composer.newLabel();
        final var handler = composer.newLabel();
        final var throwableHandler = composer.newLabel();
        final var done = composer.newLabel();

        composer.labelBinding(start);
        emitExpr(context, composer, handle.expression);
        emitConversion(context, composer, context.lastEmittedType, handle.getType());
        composer.invokestatic(
                ClassDesc.of("zeron.runtime.EffectSupport"), "pop", MethodTypeDesc.of(ConstantDescs.CD_void));
        composer.goto_(done);
        composer.labelBinding(end);

        composer.labelBinding(handler);
        composer.invokestatic(
                ClassDesc.of("zeron.runtime.EffectSupport"), "pop", MethodTypeDesc.of(ConstantDescs.CD_void));
        final var exception =
                declareLoopLocal(context, nextLoopTemporary(context, "handlerException"), TypeDescriptor.ofAny());
        final var payload =
                declareLoopLocal(context, nextLoopTemporary(context, "handlerPayload"), TypeDescriptor.ofAny());
        storePipelineValue(context, composer, exception, TypeDescriptor.ofAny());
        loadPipelineValue(context, composer, exception, TypeDescriptor.ofAny());
        composer.checkcast(carrier);
        composer.invokevirtual(carrier, "payload", MethodTypeDesc.of(ConstantDescs.CD_Object));
        storePipelineValue(context, composer, payload, TypeDescriptor.ofAny());

        final var orderedArms = orderedHandlerArms(context, handle.arms).stream()
                .filter(arm -> arm.resumeBinding() == null)
                .toList();
        for (final var arm : orderedArms) {
            final var next = composer.newLabel();
            beginScope(context);
            try {
                declareMatchBindings(context, arm.pattern());
                emitExactEffectMatchTest(context, composer, payload, arm.resolvedEffectType(), next);
                emitMatchPattern(context, composer, arm.pattern(), payload, next);
                if (arm.suppressedBinding() != null) {
                    final var suppressedType =
                            TypeDescriptor.arrayOf(TypeDescriptor.ofAny().toNullable());
                    final var suppressed = declareLoopLocal(context, arm.suppressedBinding(), suppressedType);
                    loadPipelineValue(context, composer, exception, TypeDescriptor.ofAny());
                    composer.checkcast(carrier);
                    composer.invokevirtual(
                            carrier, "suppressedOutcomes", MethodTypeDesc.of(ConstantDescs.CD_Object.arrayType()));
                    composer.astore(suppressed.lvt() + context.localSlotOffset);
                }
                if (arm.guard() != null) {
                    emitExpr(context, composer, arm.guard());
                    composer.ifeq(next);
                }
                emitAmbiguousEffectCheck(context, composer, arm, orderedArms, payload);
                emitExpr(context, composer, arm.expression());
                // A resuming arm produces the perform response, not the protected expression's
                // result. Its value returns to EffectSupport.perform; execution then continues
                // inside the protected expression.
                if (arm.resumeBinding() == null) {
                    emitConversion(context, composer, context.lastEmittedType, handle.getType());
                }
            } finally {
                endScope(context);
            }
            composer.goto_(done);
            composer.labelBinding(next);
        }

        loadPipelineValue(context, composer, exception, TypeDescriptor.ofAny());
        composer.checkcast(carrier);
        composer.athrow();

        composer.labelBinding(throwableHandler);
        composer.invokestatic(
                ClassDesc.of("zeron.runtime.EffectSupport"), "pop", MethodTypeDesc.of(ConstantDescs.CD_void));
        composer.athrow();

        composer.labelBinding(done);
        composer.exceptionCatch(start, end, handler, carrier);
        composer.exceptionCatch(start, end, throwableHandler, ConstantDescs.CD_Throwable);
        endScope(context);
        context.lastEmittedType = handle.getType();
    }

    /// Emits a level-3 handle: the protected expression runs in a provider session so `k` is a
    /// real `Cont`, and resuming `k` drives that session. Abortive arms stay on the exception path.
    private static void emitLevel3Handle(
            final CompilationContext context, final CodeBuilder composer, final Expr.Handle handle) {
        final var bodyType = (FunctionDescriptor) handle.level3Body().getType();
        final var frameType = (FunctionDescriptor) handle.frameHandler().getType();
        final var bodyValue = declareLoopLocal(context, nextLoopTemporary(context, "level3Body"), bodyType);
        final var frameValue = declareLoopLocal(context, nextLoopTemporary(context, "level3Handler"), frameType);

        beginScope(context);
        final var start = composer.newLabel();
        final var end = composer.newLabel();
        final var handler = composer.newLabel();
        final var escape = composer.newLabel();
        final var done = composer.newLabel();

        emitExpr(context, composer, handle.level3Body());
        storePipelineValue(context, composer, bodyValue, bodyType);
        emitExpr(context, composer, handle.frameHandler());
        storePipelineValue(context, composer, frameValue, frameType);

        final var methodHandle = ClassDesc.of("java.lang.invoke.MethodHandle");
        composer.labelBinding(start);
        loadPipelineValue(context, composer, bodyValue, bodyType);
        composer.ldc(MethodHandleDesc.ofMethod(
                DirectMethodHandleDesc.Kind.INTERFACE_VIRTUAL,
                TypeDescriptor.toJavaClassDesc(bodyType),
                "invoke",
                toJavaMethodDescriptor(bodyType)));
        loadPipelineValue(context, composer, frameValue, frameType);
        composer.ldc(MethodHandleDesc.ofMethod(
                DirectMethodHandleDesc.Kind.INTERFACE_VIRTUAL,
                TypeDescriptor.toJavaClassDesc(frameType),
                "invoke",
                toJavaMethodDescriptor(frameType)));
        composer.invokestatic(
                ClassDesc.of("zeron.runtime.Level3Support"),
                "run",
                MethodTypeDesc.of(
                        ConstantDescs.CD_Object,
                        ConstantDescs.CD_Object,
                        methodHandle,
                        ConstantDescs.CD_Object,
                        methodHandle));
        emitConversion(context, composer, TypeDescriptor.ofAny(), handle.getType());
        composer.goto_(done);
        composer.labelBinding(end);

        composer.labelBinding(escape);
        final var escaped =
                declareLoopLocal(context, nextLoopTemporary(context, "handlerEscape"), TypeDescriptor.ofAny());
        storePipelineValue(context, composer, escaped, TypeDescriptor.ofAny());
        loadPipelineValue(context, composer, escaped, TypeDescriptor.ofAny());
        composer.checkcast(ClassDesc.of("zeron.runtime.Level3Support$HandlerEscape"));
        composer.invokevirtual(
                ClassDesc.of("zeron.runtime.Level3Support$HandlerEscape"),
                "getCause",
                MethodTypeDesc.of(ConstantDescs.CD_Throwable));
        composer.athrow();

        composer.labelBinding(handler);
        final var exception =
                declareLoopLocal(context, nextLoopTemporary(context, "handlerException"), TypeDescriptor.ofAny());
        final var payload =
                declareLoopLocal(context, nextLoopTemporary(context, "handlerPayload"), TypeDescriptor.ofAny());
        storePipelineValue(context, composer, exception, TypeDescriptor.ofAny());
        loadPipelineValue(context, composer, exception, TypeDescriptor.ofAny());
        composer.checkcast(ClassDesc.of("zeron.runtime.RaisedEffect"));
        composer.invokevirtual(
                ClassDesc.of("zeron.runtime.RaisedEffect"), "payload", MethodTypeDesc.of(ConstantDescs.CD_Object));
        storePipelineValue(context, composer, payload, TypeDescriptor.ofAny());

        final var orderedArms = orderedHandlerArms(context, handle.arms).stream()
                .filter(arm -> arm.resumeBinding() == null)
                .toList();
        for (final var arm : orderedArms) {
            final var next = composer.newLabel();
            beginScope(context);
            try {
                declareMatchBindings(context, arm.pattern());
                emitExactEffectMatchTest(context, composer, payload, arm.resolvedEffectType(), next);
                emitMatchPattern(context, composer, arm.pattern(), payload, next);
                if (arm.suppressedBinding() != null) {
                    final var suppressedType =
                            TypeDescriptor.arrayOf(TypeDescriptor.ofAny().toNullable());
                    final var suppressed = declareLoopLocal(context, arm.suppressedBinding(), suppressedType);
                    loadPipelineValue(context, composer, exception, TypeDescriptor.ofAny());
                    composer.checkcast(ClassDesc.of("zeron.runtime.RaisedEffect"));
                    composer.invokevirtual(
                            ClassDesc.of("zeron.runtime.RaisedEffect"),
                            "suppressedOutcomes",
                            MethodTypeDesc.of(ConstantDescs.CD_Object.arrayType()));
                    composer.astore(suppressed.lvt() + context.localSlotOffset);
                }
                if (arm.guard() != null) {
                    emitExpr(context, composer, arm.guard());
                    composer.ifeq(next);
                }
                emitAmbiguousEffectCheck(context, composer, arm, orderedArms, payload);
                emitExpr(context, composer, arm.expression());
                emitConversion(context, composer, context.lastEmittedType, handle.getType());
            } finally {
                endScope(context);
            }
            composer.goto_(done);
            composer.labelBinding(next);
        }

        loadPipelineValue(context, composer, exception, TypeDescriptor.ofAny());
        composer.checkcast(ClassDesc.of("zeron.runtime.RaisedEffect"));
        composer.athrow();

        composer.labelBinding(done);
        composer.exceptionCatch(start, end, escape, ClassDesc.of("zeron.runtime.Level3Support$HandlerEscape"));
        composer.exceptionCatch(start, end, handler, ClassDesc.of("zeron.runtime.RaisedEffect"));
        endScope(context);
        context.lastEmittedType = handle.getType();
    }

    /// Orders handler cases most-specific first, independent of source order. Incomparable cases
    /// keep their relative order; their overlap is reported as an ambiguity.
    private static List<Expr.HandleArm> orderedHandlerArms(
            final CompilationContext context, final List<Expr.HandleArm> arms) {
        final var ordered = new ArrayList<>(arms);
        ordered.sort((left, right) -> {
            if (left == right || left.resolvedEffectType().equals(right.resolvedEffectType())) return 0;
            if (context.resolution.isEffectSubtype(left.resolvedEffectType(), right.resolvedEffectType())) return -1;
            if (context.resolution.isEffectSubtype(right.resolvedEffectType(), left.resolvedEffectType())) return 1;
            return 0;
        });
        return ordered;
    }

    /// Emits the late-library ambiguity guard: when a payload matches an incomparable case that
    /// was declared outside the hierarchy visible at compile time, dispatch aborts instead of
    /// choosing by source or import order.
    private static void emitAmbiguousEffectCheck(
            final CompilationContext context,
            final CodeBuilder composer,
            final Expr.HandleArm arm,
            final List<Expr.HandleArm> ordered,
            final Bind payload) {
        final var own = erasedNominal(arm.resolvedEffectType());
        if (own == null) return;
        for (final var other : ordered) {
            if (other == arm) continue;
            final var otherNominal = erasedNominal(other.resolvedEffectType());
            if (otherNominal == null || otherNominal.equals(own)) continue;
            if (context.resolution.isEffectSubtype(own, otherNominal)
                    || context.resolution.isEffectSubtype(otherNominal, own)) continue;
            final var notAmbiguous = composer.newLabel();
            loadPipelineValue(context, composer, payload, TypeDescriptor.ofAny());
            composer.instanceOf(TypeDescriptor.toJavaClassDesc(otherNominal));
            composer.ifeq(notAmbiguous);
            loadPipelineValue(context, composer, payload, TypeDescriptor.ofAny());
            composer.ldc(own.name());
            composer.ldc(otherNominal.name());
            composer.invokestatic(
                    ClassDesc.of("zeron.runtime.EffectSupport"),
                    "ambiguousEffect",
                    MethodTypeDesc.of(
                            ClassDesc.of("java.lang.RuntimeException"),
                            ConstantDescs.CD_Object,
                            ConstantDescs.CD_String,
                            ConstantDescs.CD_String));
            composer.athrow();
            composer.labelBinding(notAmbiguous);
        }
    }

    private static NominalDescriptor erasedNominal(final TypeDescriptor type) {
        var erased = TypeSubstitution.erase(type);
        if (erased instanceof ReferenceDescriptor reference) erased = reference.baseType();
        return erased instanceof NominalDescriptor nominal ? nominal : null;
    }

    private static void emitHandlerApplication(
            final CompilationContext context, final CodeBuilder composer, final Expr.Handle handle) {
        final var handlerType = (FunctionDescriptor) handle.handler.getType();
        final var handlerValue = declareLoopLocal(context, nextLoopTemporary(context, "handlerValue"), handlerType);
        emitExpr(context, composer, handle.handler);
        storePipelineValue(context, composer, handlerValue, handlerType);

        final var carrier = ClassDesc.of("zeron.runtime.RaisedEffect");
        beginScope(context);
        final var start = composer.newLabel();
        final var end = composer.newLabel();
        final var catchLabel = composer.newLabel();
        final var done = composer.newLabel();
        composer.labelBinding(start);
        emitExpr(context, composer, handle.expression);
        emitConversion(context, composer, context.lastEmittedType, handle.getType());
        composer.goto_(done);
        composer.labelBinding(end);
        composer.labelBinding(catchLabel);
        final var exception =
                declareLoopLocal(context, nextLoopTemporary(context, "handlerException"), TypeDescriptor.ofAny());
        storePipelineValue(context, composer, exception, TypeDescriptor.ofAny());
        loadPipelineValue(context, composer, handlerValue, handlerType);
        loadPipelineValue(context, composer, exception, TypeDescriptor.ofAny());
        composer.checkcast(carrier);
        // A handler whose source result is exactly `Unit` uses a `void` shape (ZEP-0198 stage 6);
        // the handler expression still yields a material `Unit` value here.
        final var handlerVoid = TypeDescriptor.isVoidResult(handlerType.returnType());
        composer.invokeinterface(
                TypeDescriptor.toJavaClassDesc(handlerType),
                "invoke",
                handlerVoid
                        ? toJavaMethodDescriptor(handlerType).changeReturnType(ConstantDescs.CD_void)
                        : toJavaMethodDescriptor(handlerType));
        if (handlerVoid) emitUnitValue(context, composer);
        emitConversion(context, composer, handlerType.returnType(), handle.getType());
        composer.labelBinding(done);
        composer.exceptionCatch(start, end, catchLabel, carrier);
        endScope(context);
        context.lastEmittedType = handle.getType();
    }

    static void emitHandlerDispatch(
            final CompilationContext context, final CodeBuilder composer, final Expr.HandlerDispatch dispatch) {
        final var exception =
                declareLoopLocal(context, nextLoopTemporary(context, "handlerCarrier"), TypeDescriptor.ofAny());
        emitVariable(context, composer, dispatch.carrier);
        storePipelineValue(context, composer, exception, TypeDescriptor.ofAny());
        final var payload =
                declareLoopLocal(context, nextLoopTemporary(context, "handlerPayload"), TypeDescriptor.ofAny());
        if (dispatch.payloadOnly()) {
            loadPipelineValue(context, composer, exception, TypeDescriptor.ofAny());
        } else {
            loadPipelineValue(context, composer, exception, TypeDescriptor.ofAny());
            composer.checkcast(ClassDesc.of("zeron.runtime.RaisedEffect"));
            composer.invokevirtual(
                    ClassDesc.of("zeron.runtime.RaisedEffect"), "payload", MethodTypeDesc.of(ConstantDescs.CD_Object));
        }
        storePipelineValue(context, composer, payload, TypeDescriptor.ofAny());
        emitHandlerCases(
                context,
                composer,
                dispatch.arms,
                dispatch.getType(),
                exception,
                payload,
                dispatch.continuationToken(),
                dispatch.payloadOnly());
        context.lastEmittedType = dispatch.getType();
    }

    private static void emitHandlerCases(
            final CompilationContext context,
            final CodeBuilder composer,
            final List<Expr.HandleArm> arms,
            final TypeDescriptor resultType,
            final Bind exception,
            final Bind payload,
            final Token continuationToken,
            final boolean payloadOnly) {
        final var carrier = ClassDesc.of("zeron.runtime.RaisedEffect");
        final var done = composer.newLabel();

        final var orderedArms = orderedHandlerArms(context, arms);
        for (final var arm : orderedArms) {
            final var next = composer.newLabel();
            beginScope(context);
            try {
                declareMatchBindings(context, arm.pattern());
                if (continuationToken != null && arm.resumeBinding() != null) {
                    // Every case names its own continuation, but they all alias the single
                    // level-3 `Cont` lambda parameter.
                    final var binding = declareLoopLocal(context, arm.resumeBinding(), arm.resumeTokenType());
                    emitVariable(context, composer, continuationToken);
                    composer.checkcast(ClassDesc.of("zeron.runtime.Cont"));
                    composer.astore(binding.lvt() + context.localSlotOffset);
                }
                emitExactEffectMatchTest(context, composer, payload, arm.resolvedEffectType(), next);
                emitMatchPattern(context, composer, arm.pattern(), payload, next);
                if (arm.suppressedBinding() != null) {
                    final var suppressedType =
                            TypeDescriptor.arrayOf(TypeDescriptor.ofAny().toNullable());
                    final var suppressed = declareLoopLocal(context, arm.suppressedBinding(), suppressedType);
                    if (payloadOnly) {
                        // A level-3 suspension has no suppressed-outcome view.
                        composer.aconst_null();
                    } else {
                        loadPipelineValue(context, composer, exception, TypeDescriptor.ofAny());
                        composer.checkcast(carrier);
                        composer.invokevirtual(
                                carrier, "suppressedOutcomes", MethodTypeDesc.of(ConstantDescs.CD_Object.arrayType()));
                    }
                    composer.astore(suppressed.lvt() + context.localSlotOffset);
                }
                if (arm.guard() != null) {
                    emitExpr(context, composer, arm.guard());
                    composer.ifeq(next);
                }
                emitAmbiguousEffectCheck(context, composer, arm, orderedArms, payload);
                if (arm.tailTransfer() && continuationToken != null) {
                    // Resolved tail case: abandon this frame instead of calling `resume`, so the
                    // runtime loop drives the body and the case stack does not grow per suspension.
                    // Work the block performs before the resume still runs here.
                    if (arm.expression() instanceof Expr.ValueBlock block) {
                        StatementEmitter.emitStmts(context, composer, block.statements);
                    }
                    emitVariable(context, composer, arm.resumeBinding());
                    composer.checkcast(ClassDesc.of("zeron.runtime.Cont"));
                    emitExpr(context, composer, arm.tailResumeArgument());
                    emitBox(context, composer, context.lastEmittedType);
                    composer.invokestatic(
                            ClassDesc.of("zeron.runtime.Level3Support"),
                            "transfer",
                            MethodTypeDesc.of(
                                    ConstantDescs.CD_Object,
                                    ClassDesc.of("zeron.runtime.Cont"),
                                    ConstantDescs.CD_Object));
                    context.lastEmittedType = TypeDescriptor.ofAny();
                } else {
                    emitExpr(context, composer, arm.expression());
                }
                emitConversion(context, composer, context.lastEmittedType, resultType);
            } finally {
                endScope(context);
            }
            composer.goto_(done);
            composer.labelBinding(next);
        }

        if (payloadOnly) {
            composer.new_(carrier);
            composer.dup();
            loadPipelineValue(context, composer, payload, TypeDescriptor.ofAny());
            composer.invokespecial(
                    carrier, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object));
            composer.athrow();
        } else {
            loadPipelineValue(context, composer, exception, TypeDescriptor.ofAny());
            composer.checkcast(carrier);
            composer.athrow();
        }
        composer.labelBinding(done);
    }

    static void emitTypeTest(CompilationContext context, final CodeBuilder composer, final Expr.TypeTest test) {
        emitExpr(context, composer, test.value);
        emitBox(context, composer, context.lastEmittedType);
        if (test.nullTest) {
            final var matched = composer.newLabel();
            final var done = composer.newLabel();
            composer.ifnull(matched);
            composer.iconst_0();
            composer.goto_(done);
            composer.labelBinding(matched);
            composer.iconst_1();
            composer.labelBinding(done);
        } else if (test.isExactDescriptorTest()) {
            emitExactDescriptorTest(context, composer, test.value.getType(), test.resolvedTargetType());
        } else if (test.resolvedTargetType() instanceof CharDescriptor) {
            composer.invokestatic(
                    ClassDesc.of("zeron.runtime.StringUnicode"),
                    "isCharValue",
                    MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
        } else {
            composer.instanceOf(runtimeTypeTestClass(context, test.resolvedTargetType()));
        }
        context.lastEmittedType = TypeDescriptor.ofBoolean();
    }

    private static void emitExactDescriptorTest(
            final CompilationContext context,
            final CodeBuilder composer,
            final TypeDescriptor sourceType,
            final TypeDescriptor targetType) {
        final var failed = composer.newLabel();
        final var done = composer.newLabel();
        composer.dup();
        composer.ifnull(failed);
        composer.pop();
        var source = sourceType;
        while (source instanceof NullableDescriptor nullable) source = nullable.baseType();
        RuntimeTypeDescriptorEmitter.emit(context, composer, source);
        RuntimeTypeDescriptorEmitter.emit(context, composer, targetType);
        composer.invokevirtual(
                RuntimeTypeDescriptorEmitter.DESCRIPTOR_CLASS,
                "equals",
                MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
        composer.goto_(done);
        composer.labelBinding(failed);
        composer.pop();
        composer.iconst_0();
        composer.labelBinding(done);
    }

    static void emitSumCaseTest(
            final CompilationContext context, final CodeBuilder composer, final Expr.SumCaseTest test) {
        emitExpr(context, composer, test.value);
        final var valueType = context.lastEmittedType;
        final var value = emitMatchTemporary(context, "sumCaseTest", valueType);
        storePipelineValue(context, composer, value, valueType);
        final var failed = composer.newLabel();
        final var done = composer.newLabel();
        emitMatchPattern(context, composer, test.pattern, value, failed);
        composer.iconst_1();
        composer.goto_(done);
        composer.labelBinding(failed);
        composer.iconst_0();
        composer.labelBinding(done);
        context.lastEmittedType = TypeDescriptor.ofBoolean();
    }

    static void emitCast(CompilationContext context, final CodeBuilder composer, final Expr.Cast cast) {
        emitExpr(context, composer, cast.value);
        emitBox(context, composer, context.lastEmittedType);
        final var testTarget = cast.safe && cast.targetType instanceof NullableDescriptor nullable
                ? nullable.baseType()
                : cast.targetType;
        final var targetClass = runtimeTypeTestClass(context, testTarget);
        if (cast.safe) {
            final var failed = composer.newLabel();
            final var done = composer.newLabel();
            composer.dup();
            if (testTarget instanceof CharDescriptor) {
                composer.invokestatic(
                        ClassDesc.of("zeron.runtime.StringUnicode"),
                        "isCharValue",
                        MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
            } else {
                composer.instanceOf(targetClass);
            }
            composer.ifeq(failed);
            composer.checkcast(targetClass);
            composer.goto_(done);
            composer.labelBinding(failed);
            composer.pop();
            composer.aconst_null();
            composer.labelBinding(done);
            context.lastEmittedType = cast.getType();
            return;
        }

        if (cast.targetType instanceof IntDescriptor
                || cast.targetType instanceof CharDescriptor
                || cast.targetType instanceof LongDescriptor
                || cast.targetType instanceof FloatDescriptor
                || cast.targetType instanceof BooleanDescriptor) {
            emitUnboxOrCast(context, composer, cast.targetType);
        } else {
            composer.checkcast(targetClass);
        }
        context.lastEmittedType = cast.getType();
    }

    private static ClassDesc runtimeTypeTestClass(CompilationContext context, final TypeDescriptor type) {
        return switch (type) {
            case IntDescriptor ignored22 -> ConstantDescs.CD_Integer;
            case CharDescriptor ignored23 -> ConstantDescs.CD_Integer;
            case LongDescriptor ignored24 -> ConstantDescs.CD_Long;
            case FloatDescriptor ignored25 -> ConstantDescs.CD_Double;
            case BooleanDescriptor ignored26 -> ConstantDescs.CD_Boolean;
            case AnyDescriptor ignored27 -> ConstantDescs.CD_Object;
            case UnitDescriptor ignored28 -> TypeDescriptor.toJavaClassDesc(type);
            case StringDescriptor ignored29 -> TypeDescriptor.toJavaClassDesc(type);
            case GenericDescriptor generic -> TypeDescriptor.toJavaClassDesc(generic.baseType());
            case NominalDescriptor ignored30 -> TypeDescriptor.toJavaClassDesc(type);
            default -> throw new IllegalStateException("Unsupported runtime type-test target: " + type);
        };
    }

    static void emitComparison(CompilationContext context, final CodeBuilder composer, final Expr.Binary binary) {
        final var operandDescriptor =
                TypeDescriptor.toJavaClassDesc(binary.left.getType()).descriptorString();
        final var matched = composer.newLabel();
        final var done = composer.newLabel();
        emitExpr(context, composer, binary.left);
        emitExpr(context, composer, binary.right);

        if (binary.operator.type() == TokenType.EQUAL_EQUAL_EQUAL) {
            composer.if_acmpeq(matched);
        } else
            switch (operandDescriptor) {
                case "I", "Z" -> branchIntegerComparison(context, composer, binary.operator.type(), matched);
                case "J" -> {
                    composer.lcmp();
                    switch (binary.operator.type()) {
                        case EQUAL_EQUAL -> composer.ifeq(matched);
                        case BANG_EQUAL -> composer.ifne(matched);
                        case GREATER -> composer.ifgt(matched);
                        case GREATER_EQUAL -> composer.ifge(matched);
                        case LESS -> composer.iflt(matched);
                        case LESS_EQUAL -> composer.ifle(matched);
                        default -> throw new IllegalStateException("Unsupported Long comparison operator.");
                    }
                }
                case "D" -> {
                    if (binary.operator.type() == TokenType.EQUAL_EQUAL
                            || binary.operator.type() == TokenType.BANG_EQUAL) {
                        composer.invokestatic(
                                ClassDesc.of("java.lang.Double"),
                                "compare",
                                MethodTypeDesc.of(
                                        ConstantDescs.CD_int, ConstantDescs.CD_double, ConstantDescs.CD_double));
                        if (binary.operator.type() == TokenType.EQUAL_EQUAL) composer.ifeq(matched);
                        else composer.ifne(matched);
                    } else {
                        switch (binary.operator.type()) {
                            case LESS, LESS_EQUAL -> composer.dcmpg();
                            default -> composer.dcmpl();
                        }
                        switch (binary.operator.type()) {
                            case GREATER -> composer.ifgt(matched);
                            case GREATER_EQUAL -> composer.ifge(matched);
                            case LESS -> composer.iflt(matched);
                            case LESS_EQUAL -> composer.ifle(matched);
                            default -> throw new IllegalStateException("Unsupported comparison operator.");
                        }
                    }
                }
                default -> {
                    if (binary.operator.type() != TokenType.EQUAL_EQUAL
                            && binary.operator.type() != TokenType.BANG_EQUAL) {
                        throw new IllegalStateException("Relational comparison requires a numeric type.");
                    }
                    composer.invokestatic(
                            ClassDesc.of("java.util.Objects"),
                            "equals",
                            MethodTypeDesc.of(
                                    ConstantDescs.CD_boolean, ConstantDescs.CD_Object, ConstantDescs.CD_Object));
                    if (binary.operator.type() == TokenType.EQUAL_EQUAL) composer.ifne(matched);
                    else composer.ifeq(matched);
                }
            }

        composer.iconst_0();
        composer.goto_(done);
        composer.labelBinding(matched);
        composer.iconst_1();
        composer.labelBinding(done);
        context.lastEmittedType = TypeDescriptor.ofBoolean();
    }

    static void emitOrderingComparison(
            final CompilationContext context, final CodeBuilder composer, final TokenType operator) {
        final var matched = composer.newLabel();
        final var unmatched = composer.newLabel();
        final var result = composer.newLabel();
        final var less = ClassDesc.of("zeron.lang.Ordering$$sum$Less");
        final var equal = ClassDesc.of("zeron.lang.Ordering$$sum$Equal");
        final var greater = ClassDesc.of("zeron.lang.Ordering$$sum$Greater");
        final var checkEqual = composer.newLabel();
        final var checkGreater = composer.newLabel();

        composer.dup();
        composer.instanceOf(less);
        composer.ifeq(checkEqual);
        if (operator == TokenType.LESS || operator == TokenType.LESS_EQUAL) {
            composer.pop();
            composer.goto_(matched);
        } else composer.goto_(unmatched);

        composer.labelBinding(checkEqual);
        composer.dup();
        composer.instanceOf(equal);
        composer.ifeq(checkGreater);
        if (operator == TokenType.LESS_EQUAL || operator == TokenType.GREATER_EQUAL) {
            composer.pop();
            composer.goto_(matched);
        } else composer.goto_(unmatched);

        composer.labelBinding(checkGreater);
        composer.dup();
        composer.instanceOf(greater);
        composer.ifeq(unmatched);
        if (operator == TokenType.GREATER || operator == TokenType.GREATER_EQUAL) {
            composer.pop();
            composer.goto_(matched);
        } else composer.goto_(unmatched);

        composer.labelBinding(unmatched);
        composer.pop();
        composer.iconst_0();
        composer.goto_(result);
        composer.labelBinding(matched);
        composer.iconst_1();
        composer.labelBinding(result);
        context.lastEmittedType = TypeDescriptor.ofBoolean();
    }

    private static void branchIntegerComparison(
            CompilationContext context, final CodeBuilder composer, final TokenType operator, final Label target) {
        switch (operator) {
            case EQUAL_EQUAL -> composer.if_icmpeq(target);
            case BANG_EQUAL -> composer.if_icmpne(target);
            case GREATER -> composer.if_icmpgt(target);
            case GREATER_EQUAL -> composer.if_icmpge(target);
            case LESS -> composer.if_icmplt(target);
            case LESS_EQUAL -> composer.if_icmple(target);
            default -> throw new IllegalStateException("Unsupported comparison operator.");
        }
    }
}
