package com.maruseron.zeron.compile;

import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.ast.SyntheticNames;
import com.maruseron.zeron.domain.ArrayDescriptor;
import com.maruseron.zeron.domain.Bind;
import com.maruseron.zeron.domain.BindingMutability;
import com.maruseron.zeron.domain.InferDescriptor;
import com.maruseron.zeron.domain.NeverDescriptor;
import com.maruseron.zeron.domain.ReferenceDescriptor;
import com.maruseron.zeron.domain.StoredExistentialSupport;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.scan.TokenType;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.List;

import static com.maruseron.zeron.compile.BytecodeEmitter.beginScope;
import static com.maruseron.zeron.compile.BytecodeEmitter.emitArrayReadConversion;
import static com.maruseron.zeron.compile.BytecodeEmitter.emitConstant;
import static com.maruseron.zeron.compile.BytecodeEmitter.emitConversion;
import static com.maruseron.zeron.compile.BytecodeEmitter.emitExpr;
import static com.maruseron.zeron.compile.BytecodeEmitter.emitIntrinsicOperation;
import static com.maruseron.zeron.compile.BytecodeEmitter.emitPop;
import static com.maruseron.zeron.compile.BytecodeEmitter.emitPropertyAssignment;
import static com.maruseron.zeron.compile.BytecodeEmitter.emitPropertyCompoundAssignment;
import static com.maruseron.zeron.compile.BytecodeEmitter.emitStoredUnpack;
import static com.maruseron.zeron.compile.BytecodeEmitter.emitUnitValue;
import static com.maruseron.zeron.compile.BytecodeEmitter.endScope;

final class StatementEmitter {
    static void emitStmts(CompilationContext context, final CodeBuilder builder, final List<Stmt> statements) {
        for (final var statement : statements) {
            emitStmt(context, builder, statement);
        }
    }

    private static void emitStmt(CompilationContext context, final CodeBuilder composer, final Stmt statement) {
        switch (statement) {
            case Stmt.Break ignored1 -> {
                if (context.loopExitLabels.isEmpty()) {
                    throw new IllegalStateException("Resolved break has no enclosing loop.");
                }
                emitIteratorClosesToDepth(context, composer, context.loopIteratorDepths.peek());
                emitUsingCleanupsToDepth(context, composer, context.loopUsingDepths.peek());
                composer.goto_(context.loopExitLabels.peek());
            }
            case Stmt.Continue ignored2 -> {
                if (context.loopContinueLabels.isEmpty()) {
                    throw new IllegalStateException("Resolved continue has no enclosing loop.");
                }
                emitIteratorClosesToDepth(context, composer, context.loopIteratorDepths.peek() + 1);
                emitUsingCleanupsToDepth(context, composer, context.loopUsingDepths.peek());
                composer.goto_(context.loopContinueLabels.peek());
            }
            case Stmt.Block(List<Stmt> statements) -> {
                beginScope(context);
                emitStmts(context, composer, statements);
                endScope(context);
            }
            case Stmt.Using using -> emitUsing(context, composer, using);
            case Stmt.WitnessBundle ignored3 -> {}
            case Stmt.WitnessSelection selection -> emitStmt(context, composer, selection.body());
            case Stmt.If(Token ignored4, Expr condition, Stmt thenBranch, Stmt elseBranch) -> {
                final var value = (Integer) ConstantFolder.fold(condition);
                if (value != null) {
                    if (value == 1) {
                        emitStmt(context, composer, thenBranch);
                    } else {
                        emitStmt(context, composer, elseBranch);
                    }
                } else {
                    final var bindings = ExpressionFlowEmitter.beginSumCaseTestBindings(context, composer, condition);
                    try {
                        emitExpr(context, composer, condition);
                        if (elseBranch != null) {
                            final var elseLabel = composer.newLabel();
                            final var thenCompletes = canCompleteNormally(thenBranch);
                            final var doneLabel = thenCompletes ? composer.newLabel() : null;
                            composer.ifeq(elseLabel);
                            emitStmt(context, composer, thenBranch);
                            if (thenCompletes) composer.goto_(doneLabel);
                            composer.labelBinding(elseLabel);
                            emitStmt(context, composer, elseBranch);
                            if (thenCompletes) composer.labelBinding(doneLabel);
                        } else {
                            final var doneLabel = composer.newLabel();
                            composer.ifeq(doneLabel);
                            emitStmt(context, composer, thenBranch);
                            composer.labelBinding(doneLabel);
                        }
                    } finally {
                        ExpressionFlowEmitter.endSumCaseTestBindings(context, bindings);
                    }
                }
            }
            case Stmt.While(Token ignored5, Expr condition, Stmt body) -> {
                final var loopStart = composer.newLabel();
                final var loopExit = composer.newLabel();
                composer.labelBinding(loopStart);
                final var bindings = ExpressionFlowEmitter.beginSumCaseTestBindings(context, composer, condition);
                try {
                    emitExpr(context, composer, condition);
                    composer.ifeq(loopExit);
                    context.loopExitLabels.push(loopExit);
                    context.loopContinueLabels.push(loopStart);
                    context.loopUsingDepths.push(context.activeUsingScopes.size());
                    context.loopIteratorDepths.push(context.activeIterators.size());
                    try {
                        emitStmt(context, composer, body);
                    } finally {
                        context.loopIteratorDepths.pop();
                        context.loopUsingDepths.pop();
                        context.loopExitLabels.pop();
                        context.loopContinueLabels.pop();
                    }
                } finally {
                    ExpressionFlowEmitter.endSumCaseTestBindings(context, bindings);
                }
                composer.goto_(loopStart);
                composer.labelBinding(loopExit);
            }
            case Stmt.For(Token iterationBind, Token ignored6, Expr iterable, Stmt body) ->
                emitFor(context, composer, iterationBind, iterable, body);
            case Stmt.Expression(Expr expression) -> {
                if (expression instanceof Expr.PropertyAssignment assignment) {
                    emitPropertyAssignment(context, composer, assignment, false);
                } else if (expression instanceof Expr.PropertyCompoundAssignment assignment) {
                    emitPropertyCompoundAssignment(context, composer, assignment, false);
                } else if (expression instanceof Expr.IndexAssignment assignment && assignment.resolvedCall() == null) {
                    emitIntrinsicOperation(context, composer, assignment, false);
                } else {
                    emitExpr(context, composer, expression);
                    emitPop(context, composer, context.lastEmittedType);
                }
            }
            case Stmt.Return(Expr expression, Token ignored7) -> {
                if (context.currentResultIsVoid) {
                    // A lowered `Unit` declaration returns `void`: the expression cannot leave a
                    // result behind, and active cleanups still run before the return (ZEP-0198 §2).
                    if (expression != null) {
                        emitExpr(context, composer, expression);
                        emitPop(context, composer, context.lastEmittedType);
                    }
                    emitIteratorClosesToDepth(context, composer, 0);
                    emitUsingCleanupsToDepth(context, composer, 0);
                    composer.return_();
                    break;
                }
                if (!context.activeUsingScopes.isEmpty() || !context.activeIterators.isEmpty()) {
                    if (expression == null) {
                        emitUnitValue(context, composer);
                        context.lastEmittedType = TypeDescriptor.ofUnit();
                    } else {
                        emitExpr(context, composer, expression);
                    }
                    emitConversion(context, composer, context.lastEmittedType, context.currentReturnType);
                    final var returnKind =
                            TypeKind.fromDescriptor(TypeDescriptor.toJavaClassDesc(context.currentReturnType)
                                    .descriptorString());
                    final var returnValue = declareLoopLocal(
                            context, nextLoopTemporary(context, "usingReturn"), context.currentReturnType);
                    composer.storeLocal(returnKind, returnValue.lvt() + context.localSlotOffset);
                    emitIteratorClosesToDepth(context, composer, 0);
                    emitUsingCleanupsToDepth(context, composer, 0);
                    composer.loadLocal(returnKind, returnValue.lvt() + context.localSlotOffset);
                    composer.return_(returnKind);
                    break;
                }
                if (expression == null) {
                    emitUnitValue(context, composer);
                    context.lastEmittedType = TypeDescriptor.ofUnit();
                } else {
                    emitExpr(context, composer, expression);
                }
                emitConversion(context, composer, context.lastEmittedType, context.currentReturnType);
                composer.return_(TypeKind.fromDescriptor(TypeDescriptor.toJavaClassDesc(context.currentReturnType)
                        .descriptorString()));
            }
            case Stmt.Var(
                    Token name,
                    TypeDescriptor type,
                    Expr initializer,
                    BindingMutability mutability,
                    boolean ignored8) -> {
                if (initializer != null) {
                    final ConstantDesc value = ConstantFolder.fold(initializer);
                    if (value != null) {
                        emitConstant(context, composer, value);
                        context.lastEmittedType = initializer.getType();
                    } else {
                        emitExpr(context, composer, initializer);
                    }
                    final var storedType = type instanceof InferDescriptor ? context.lastEmittedType : type;
                    emitConversion(context, composer, context.lastEmittedType, storedType);
                    final var lvt = context.symbols.declareSymbol(statement, name, storedType, mutability);
                    composer.storeLocal(
                            TypeKind.fromDescriptor(
                                    TypeDescriptor.toJavaClassDesc(storedType).descriptorString()),
                            lvt + context.localSlotOffset);
                    context.symbols.define(name);
                } else {
                    final var lvt = context.symbols.declareSymbol(statement, name, type, mutability);
                    if (type.isNullable()) {
                        composer.aconst_null();
                        composer.storeLocal(TypeKind.REFERENCE, lvt + context.localSlotOffset);
                        context.symbols.define(name);
                    }
                }
            }
            default -> throw new UnsupportedOperationException();
        }
    }

    private static void emitUsing(
            final CompilationContext context, final CodeBuilder composer, final Stmt.Using using) {
        beginScope(context);
        final var resourceLocals = new ArrayList<Bind>();
        for (final var resource : using.resources()) {
            final var declaration = resource.declaration();
            final var type = resourceType(context, declaration);
            final var local = declareLoopLocal(context, nextLoopTemporary(context, "usingResource"), type);
            composer.aconst_null();
            composer.astore(local.lvt() + context.localSlotOffset);
            resourceLocals.add(local);
        }

        final var acquiredCount =
                declareLoopLocal(context, nextLoopTemporary(context, "usingAcquired"), TypeDescriptor.ofInt());
        composer.iconst_0();
        composer.istore(acquiredCount.lvt() + context.localSlotOffset);
        final var primary = declareLoopLocal(
                context,
                nextLoopTemporary(context, "usingFailure"),
                TypeDescriptor.ofAny().toNullable());
        composer.aconst_null();
        composer.astore(primary.lvt() + context.localSlotOffset);

        final var active = new CompilationContext.ActiveUsing(null, acquiredCount, List.copyOf(resourceLocals));
        context.activeUsingScopes.push(active);
        final var start = composer.newLabel();
        final var end = composer.newLabel();
        final var handler = composer.newLabel();
        final var normalCompletion = composer.newLabel();
        composer.labelBinding(start);

        for (int i = 0; i < using.resources().size(); i++) {
            final var declaration = using.resources().get(i).declaration();
            emitStmt(context, composer, declaration);
            final var binding = context.symbols.getSymbol(declaration.name());
            final var local = resourceLocals.get(i);
            final var kind = TypeKind.fromDescriptor(
                    TypeDescriptor.toJavaClassDesc(binding.type()).descriptorString());
            composer.loadLocal(kind, binding.lvt() + context.localSlotOffset);
            composer.storeLocal(kind, local.lvt() + context.localSlotOffset);
            composer.iload(acquiredCount.lvt() + context.localSlotOffset);
            composer.iconst_1();
            composer.iadd();
            composer.istore(acquiredCount.lvt() + context.localSlotOffset);
        }
        emitStmts(context, composer, using.body());
        composer.labelBinding(end);

        if (canCompleteNormally(using.body())) {
            final var normalFailure = emitResourceDisposal(context, composer, active, null);
            composer.aload(normalFailure.lvt() + context.localSlotOffset);
            composer.ifnull(normalCompletion);
            composer.aload(normalFailure.lvt() + context.localSlotOffset);
            composer.checkcast(ClassDesc.of("java.lang.Throwable"));
            composer.athrow();
        } else {
            composer.aconst_null();
            composer.athrow();
        }

        composer.labelBinding(handler);
        composer.astore(primary.lvt() + context.localSlotOffset);
        final var exceptionalFailure = emitResourceDisposal(context, composer, active, primary);
        composer.aload(exceptionalFailure.lvt() + context.localSlotOffset);
        composer.checkcast(ClassDesc.of("java.lang.Throwable"));
        composer.athrow();
        composer.labelBinding(normalCompletion);
        composer.exceptionCatch(start, end, handler, ClassDesc.of("java.lang.Throwable"));
        context.activeUsingScopes.pop();
        endScope(context);
    }

    private static TypeDescriptor resourceType(final CompilationContext context, final Stmt.Var declaration) {
        final var resolved = context.resolution.referenceType(declaration.name());
        if (resolved != null) return resolved;
        if (!(declaration.type() instanceof InferDescriptor)) return declaration.type();
        if (declaration.initializer() != null && declaration.initializer().getType() != null) {
            return declaration.initializer().getType();
        }
        return declaration.type();
    }

    private static boolean canCompleteNormally(final List<Stmt> statements) {
        for (final var statement : statements) {
            if (!canCompleteNormally(statement)) return false;
        }
        return true;
    }

    private static boolean canCompleteNormally(final Stmt statement) {
        return switch (statement) {
            case Stmt.Return ignored9 -> false;
            case Stmt.Break ignored10 -> false;
            case Stmt.Continue ignored11 -> false;
            case Stmt.Block(List<Stmt> statements) -> canCompleteNormally(statements);
            case Stmt.Using using -> canCompleteNormally(using.body());
            case Stmt.WitnessBundle ignored12 -> true;
            case Stmt.WitnessSelection selection -> canCompleteNormally(selection.body());
            case Stmt.If(Token ignored13, Expr ignored14, Stmt thenBranch, Stmt elseBranch) ->
                elseBranch == null || canCompleteNormally(thenBranch) || canCompleteNormally(elseBranch);
            case Stmt.Expression(Expr expression) -> !(expression.getType() instanceof NeverDescriptor);
            default -> true;
        };
    }

    private static void emitUsingCleanupsToDepth(
            final CompilationContext context, final CodeBuilder composer, final int depth) {
        var remaining = context.activeUsingScopes.size() - depth;
        for (final var active : context.activeUsingScopes) {
            if (remaining-- <= 0) break;
            final var failure = emitResourceDisposal(context, composer, active, null);
            final var noFailure = composer.newLabel();
            composer.aload(failure.lvt() + context.localSlotOffset);
            composer.ifnull(noFailure);
            composer.aload(failure.lvt() + context.localSlotOffset);
            composer.checkcast(ClassDesc.of("java.lang.Throwable"));
            composer.athrow();
            composer.labelBinding(noFailure);
        }
    }

    /// Closes the innermost active `for` cursors down to `depth`. `close` is idempotent, so a
    /// second close at the loop exit is harmless.
    private static void emitIteratorClosesToDepth(
            final CompilationContext context, final CodeBuilder composer, final int depth) {
        var remaining = context.activeIterators.size() - depth;
        for (final var active : context.activeIterators) {
            if (remaining-- <= 0) break;
            composer.aload(active.local().lvt() + context.localSlotOffset);
            // `close` is an exact-`Unit` contract method, so the interface declares `()V`
            // (ZEP-0198 stage 5) and there is no result to drop.
            composer.invokeinterface(
                    ClassDesc.of("zeron.collections.Iterator"), "close", MethodTypeDesc.ofDescriptor("()V"));
        }
    }

    private static Bind emitResourceDisposal(
            final CompilationContext context,
            final CodeBuilder composer,
            final CompilationContext.ActiveUsing active,
            final Bind primary) {
        final var acquiredCount = active.acquiredCount();
        final var params = new java.util.ArrayList<ClassDesc>();
        if (active.resourceLocals() != null) {
            final var locals = active.resourceLocals();
            for (final var resource : locals) {
                composer.loadLocal(
                        TypeKind.fromDescriptor(
                                TypeDescriptor.toJavaClassDesc(resource.type()).descriptorString()),
                        resource.lvt() + context.localSlotOffset);
                params.add(ConstantDescs.CD_Object);
            }
            composer.iload(acquiredCount.lvt() + context.localSlotOffset);
            params.add(ConstantDescs.CD_int);
            if (primary == null) composer.aconst_null();
            else composer.aload(primary.lvt() + context.localSlotOffset);
            params.add(ClassDesc.of("java.lang.Throwable"));
            context.resourceDisposalArities.add(locals.size());
            composer.invokestatic(
                    ClassDesc.of("zeron.runtime.ResourceSupport"),
                    "dispose$" + locals.size(),
                    MethodTypeDesc.of(ClassDesc.of("java.lang.Throwable"), params));
        } else {
            final var resources = active.resources();
            composer.aload(resources.lvt() + context.localSlotOffset);
            composer.iload(acquiredCount.lvt() + context.localSlotOffset);
            if (primary == null) composer.aconst_null();
            else composer.aload(primary.lvt() + context.localSlotOffset);
            composer.invokestatic(
                    ClassDesc.of("zeron.runtime.ResourceSupport"),
                    "dispose",
                    MethodTypeDesc.of(
                            ClassDesc.of("java.lang.Throwable"),
                            ConstantDescs.CD_Object.arrayType(),
                            ConstantDescs.CD_int,
                            ClassDesc.of("java.lang.Throwable")));
        }
        final var failure = declareLoopLocal(
                context,
                nextLoopTemporary(context, "usingDisposalFailure"),
                TypeDescriptor.ofAny().toNullable());
        composer.astore(failure.lvt() + context.localSlotOffset);
        composer.iconst_0();
        composer.istore(acquiredCount.lvt() + context.localSlotOffset);
        return failure;
    }

    private static void emitFor(
            CompilationContext context,
            final CodeBuilder composer,
            final Token iterationBind,
            final Expr iterable,
            final Stmt body) {
        beginScope(context);
        try {
            final var iterableType = iterable.getType() instanceof ReferenceDescriptor reference
                    ? reference.baseType()
                    : iterable.getType();
            if (iterableType instanceof ArrayDescriptor) {
                emitArrayFor(context, composer, iterationBind, iterable, body);
            } else {
                emitProtocolFor(context, composer, iterationBind, iterable, body);
            }
        } finally {
            endScope(context);
        }
    }

    private static void emitProtocolFor(
            CompilationContext context,
            final CodeBuilder composer,
            final Token iterationBind,
            final Expr iterable,
            final Stmt body) {
        final var elementType = context.resolution.iterationElementType(iterationBind);
        final var protocol = context.resolution.iterationProtocol(iterationBind);
        final var iteratorName = protocol.iteratorName();
        final var iterableName = protocol.iterableName();
        final var iteratorType =
                new ReferenceDescriptor(TypeDescriptor.genericOf(TypeDescriptor.ofName(iteratorName), elementType));
        final var iterableContractType = TypeDescriptor.genericOf(TypeDescriptor.ofName(iterableName), elementType);
        final var stepType = TypeDescriptor.genericOf(TypeDescriptor.ofName("zeron.collections.Step"), elementType);

        emitExpr(context, composer, iterable);
        emitConversion(context, composer, context.lastEmittedType, iterableContractType);
        composer.invokeinterface(
                ClassDesc.of(iterableName),
                protocol.iteratorMethodName(),
                MethodTypeDesc.of(ClassDesc.of(iteratorName)));
        context.lastEmittedType = iteratorType;
        final var iteratorLocal = declareLoopLocal(context, nextLoopTemporary(context, "iterator"), iteratorType);
        composer.astore(iteratorLocal.lvt() + context.localSlotOffset);
        final var stepLocal = declareLoopLocal(context, nextLoopTemporary(context, "step"), stepType);
        final var valueLocal = declareLoopLocal(context, iterationBind, elementType);
        final var primary = declareLoopLocal(
                context,
                nextLoopTemporary(context, "iteratorFailure"),
                TypeDescriptor.ofAny().toNullable());

        context.activeIterators.push(new CompilationContext.ActiveIterator(iteratorLocal, iteratorType));
        final var outerDepth = context.activeIterators.size() - 1;
        context.loopIteratorDepths.push(outerDepth);
        final var start = composer.newLabel();
        final var end = composer.newLabel();
        final var handler = composer.newLabel();
        final var after = composer.newLabel();
        composer.labelBinding(start);
        final var loopStart = composer.newLabel();
        final var loopExit = composer.newLabel();
        composer.labelBinding(loopStart);
        composer.aload(iteratorLocal.lvt() + context.localSlotOffset);
        composer.invokeinterface(
                ClassDesc.of(iteratorName), "next", MethodTypeDesc.of(ClassDesc.of("zeron.collections.Step")));
        composer.astore(stepLocal.lvt() + context.localSlotOffset);

        composer.aload(stepLocal.lvt() + context.localSlotOffset);
        final var doneClass = ClassDesc.of("zeron.collections.Step$$sum$Done");
        composer.instanceOf(doneClass);
        composer.ifne(loopExit);

        composer.aload(stepLocal.lvt() + context.localSlotOffset);
        final var yieldClass = ClassDesc.of("zeron.collections.Step$$sum$Yield");
        composer.checkcast(yieldClass);
        composer.invokevirtual(yieldClass, "$zeron$payload$0", MethodTypeDesc.of(ConstantDescs.CD_Object));
        emitConversion(
                context,
                composer,
                TypeDescriptor.ofName("java.lang.Object"),
                elementType,
                StoredExistentialSupport.runtimeRepresentation(elementType),
                elementType);
        composer.storeLocal(
                TypeKind.fromDescriptor(
                        TypeDescriptor.toJavaClassDesc(elementType).descriptorString()),
                valueLocal.lvt() + context.localSlotOffset);

        context.loopExitLabels.push(loopExit);
        context.loopContinueLabels.push(loopStart);
        context.loopUsingDepths.push(context.activeUsingScopes.size());
        try {
            emitStmt(context, composer, body);
        } finally {
            context.loopUsingDepths.pop();
            context.loopContinueLabels.pop();
            context.loopExitLabels.pop();
        }
        composer.goto_(loopStart);
        composer.labelBinding(loopExit);
        composer.labelBinding(end);
        emitIteratorClosesToDepth(context, composer, outerDepth);
        composer.goto_(after);

        composer.labelBinding(handler);
        composer.astore(primary.lvt() + context.localSlotOffset);
        emitIteratorClosesToDepth(context, composer, outerDepth);
        composer.aload(primary.lvt() + context.localSlotOffset);
        composer.checkcast(ClassDesc.of("java.lang.Throwable"));
        composer.athrow();
        composer.labelBinding(after);
        composer.exceptionCatch(start, end, handler, ClassDesc.of("java.lang.Throwable"));
        context.loopIteratorDepths.pop();
        context.activeIterators.pop();
    }

    private static void emitArrayFor(
            CompilationContext context,
            final CodeBuilder composer,
            final Token iterationBind,
            final Expr iterable,
            final Stmt body) {
        final var iterableType =
                iterable.getType() instanceof ReferenceDescriptor reference ? reference.baseType() : iterable.getType();
        if (!(iterableType instanceof ArrayDescriptor arrayType)) {
            throw new IllegalStateException("Resolved for-loop iterable is not an array.");
        }

        emitExpr(context, composer, iterable);
        emitConversion(context, composer, context.lastEmittedType, arrayType);
        final var arrayLocal = declareLoopLocal(context, nextLoopTemporary(context, "array"), arrayType);
        composer.astore(arrayLocal.lvt() + context.localSlotOffset);

        composer.iconst_0();
        final var indexLocal = declareLoopLocal(context, nextLoopTemporary(context, "index"), TypeDescriptor.ofInt());
        composer.istore(indexLocal.lvt() + context.localSlotOffset);
        final var valueLocal = declareLoopLocal(context, iterationBind, arrayType.elementType());

        final var loopStart = composer.newLabel();
        final var loopExit = composer.newLabel();
        composer.labelBinding(loopStart);
        composer.iload(indexLocal.lvt() + context.localSlotOffset);
        composer.aload(arrayLocal.lvt() + context.localSlotOffset);
        composer.arraylength();
        composer.if_icmpge(loopExit);

        composer.aload(arrayLocal.lvt() + context.localSlotOffset);
        composer.iload(indexLocal.lvt() + context.localSlotOffset);
        composer.aaload();
        emitArrayReadConversion(context, composer, arrayType.elementType());
        if (StoredExistentialSupport.requiresHolder(arrayType.elementType())) {
            emitStoredUnpack(context, composer, arrayType.elementType());
        }
        composer.storeLocal(
                TypeKind.fromDescriptor(
                        TypeDescriptor.toJavaClassDesc(arrayType.elementType()).descriptorString()),
                valueLocal.lvt() + context.localSlotOffset);

        final var loopContinue = composer.newLabel();
        context.loopExitLabels.push(loopExit);
        context.loopContinueLabels.push(loopContinue);
        context.loopUsingDepths.push(context.activeUsingScopes.size());
        context.loopIteratorDepths.push(context.activeIterators.size());
        try {
            emitStmt(context, composer, body);
        } finally {
            context.loopIteratorDepths.pop();
            context.loopUsingDepths.pop();
            context.loopContinueLabels.pop();
            context.loopExitLabels.pop();
        }

        composer.labelBinding(loopContinue);
        composer.iload(indexLocal.lvt() + context.localSlotOffset);
        composer.iconst_1();
        composer.iadd();
        composer.istore(indexLocal.lvt() + context.localSlotOffset);
        composer.goto_(loopStart);
        composer.labelBinding(loopExit);
    }

    private static Bind declareLoopLocal(CompilationContext context, final Token name, final TypeDescriptor type) {
        context.symbols.declareSymbol(SyntheticNames.SYNTHETIC_VAR, name, type, BindingMutability.IMMUTABLE);
        context.symbols.define(name);
        return context.symbols.getSymbol(name);
    }

    private static Token nextLoopTemporary(CompilationContext context, final String name) {
        return new Token(TokenType.IDENTIFIER, "$for$" + name + "$" + context.loopTemporaryCount++, null, -1);
    }
}
