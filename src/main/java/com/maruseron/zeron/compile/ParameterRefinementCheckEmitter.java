package com.maruseron.zeron.compile;

import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.domain.ArrayDescriptor;
import com.maruseron.zeron.domain.ByteArrayDescriptor;
import com.maruseron.zeron.domain.StringDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.verify.Formula;
import com.maruseron.zeron.verify.ScalarType;
import com.maruseron.zeron.verify.Term;

import java.lang.classfile.CodeBuilder;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/// Emits the ZEP-0144 runtime entry checks for externally callable refined declarations.
final class ParameterRefinementCheckEmitter {
    private static final ClassDesc VALIDATION = ClassDesc.of("zeron.runtime.ValidationException");
    private static final String PLACEHOLDER_PREFIX = "$zeron$predicate$p";

    private ParameterRefinementCheckEmitter() {}

    static void emit(final CompilationContext context,
                     final CodeBuilder code,
                     final Stmt.FunctionDeclaration declaration) {
        // Private and internal refined declarations are elided only when the resolver has proven
        // every direct call and rejected value uses; public declarations stay externally callable.
        if (!declaration.isPublic()) return;
        final var formulas = context.resolution.parameterRefinementFormulas(declaration);
        if (formulas.isEmpty()) return;
        for (int index = 0; index < formulas.size(); index++) {
            final var formula = formulas.get(index);
            if (formula == null) continue;
            final var accepted = code.newLabel();
            emitFormula(context, code, declaration, formula);
            code.ifne(accepted);
            code.new_(VALIDATION);
            code.dup();
            code.ldc(declaration.name().lexeme());
            code.ldc(declaration.parameters().get(index).lexeme());
            code.invokespecial(VALIDATION, "<init>",
                    MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String,
                            ConstantDescs.CD_String));
            code.athrow();
            code.labelBinding(accepted);
        }
    }

    private static void emitFormula(final CompilationContext context,
                                    final CodeBuilder code,
                                    final Stmt.FunctionDeclaration declaration,
                                    final Formula formula) {
        switch (formula) {
            case Formula.TrueFormula _ -> code.iconst_1();
            case Formula.FalseFormula _ -> code.iconst_0();
            case Formula.Not not -> {
                emitFormula(context, code, declaration, not.operand());
                code.iconst_1();
                code.ixor();
            }
            case Formula.And and -> emitJunction(context, code, declaration, and.operands(), true);
            case Formula.Or or -> emitJunction(context, code, declaration, or.operands(), false);
            case Formula.Atom atom -> emitAtom(context, code, declaration, atom);
            case Formula.NamedPredicate _ ->
                    throw new IllegalStateException("Named predicates are not exportable.");
        }
    }

    private static void emitJunction(final CompilationContext context,
                                     final CodeBuilder code,
                                     final Stmt.FunctionDeclaration declaration,
                                     final java.util.List<Formula> operands,
                                     final boolean conjunction) {
        final var decisive = code.newLabel();
        final var end = code.newLabel();
        for (final var operand : operands) {
            emitFormula(context, code, declaration, operand);
            if (conjunction) code.ifeq(decisive);
            else code.ifne(decisive);
        }
        code.iconst_1();
        if (conjunction) code.iconst_0();
        code.goto_(end);
        code.labelBinding(decisive);
        if (conjunction) code.iconst_0();
        else code.iconst_1();
        code.labelBinding(end);
    }

    private static void emitAtom(final CompilationContext context,
                                 final CodeBuilder code,
                                 final Stmt.FunctionDeclaration declaration,
                                 final Formula.Atom atom) {
        emitTerm(context, code, declaration, atom.left());
        emitTerm(context, code, declaration, atom.right());
        final var type = atom.left().type();
        final var accepted = code.newLabel();
        final var end = code.newLabel();
        if (type == ScalarType.STRING) {
            if (atom.operator() != Formula.CompareOperator.EQUAL) {
                throw new IllegalStateException("String ordering is not part of the fact IR.");
            }
            code.invokestatic(ClassDesc.of("java.util.Objects"), "equals",
                    MethodTypeDesc.of(ConstantDescs.CD_boolean,
                            ConstantDescs.CD_Object, ConstantDescs.CD_Object));
            code.ifne(accepted);
        } else if (type == ScalarType.LONG) {
            code.lcmp();
            switch (atom.operator()) {
                case EQUAL -> code.ifeq(accepted);
                case LESS -> code.iflt(accepted);
                case LESS_EQUAL -> code.ifle(accepted);
            }
        } else {
            switch (atom.operator()) {
                case EQUAL -> code.if_icmpeq(accepted);
                case LESS -> code.if_icmplt(accepted);
                case LESS_EQUAL -> code.if_icmple(accepted);
            }
        }
        code.iconst_0();
        code.goto_(end);
        code.labelBinding(accepted);
        code.iconst_1();
        code.labelBinding(end);
    }

    private static void emitTerm(final CompilationContext context,
                                 final CodeBuilder code,
                                 final Stmt.FunctionDeclaration declaration,
                                 final Term term) {
        switch (term) {
            case Term.Constant constant -> emitConstant(code, constant);
            case Term.Path path -> {
                if (!path.segments().isEmpty()) {
                    throw new IllegalStateException("Parameter refinements cannot inspect members.");
                }
                loadParameter(context, code, declaration, parameterIndex(path.root()));
            }
            case Term.Carrier carrier -> emitTerm(context, code, declaration, carrier.value());
            case Term.Length length -> {
                if (!(length.value() instanceof Term.Path path) || !path.segments().isEmpty()) {
                    throw new IllegalStateException("Unsupported refinement length term: " + term);
                }
                final var index = parameterIndex(path.root());
                final var parameter = declaration.parameters().get(index);
                final var parameterType = declaration.typeDescriptor().parameters().get(index);
                loadParameter(context, code, declaration, index);
                if (parameterType instanceof StringDescriptor) {
                    code.invokestatic(ClassDesc.of("zeron.runtime.StringUnicode"), "codePointLength",
                            MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_String));
                } else if (parameterType instanceof ArrayDescriptor
                        || parameterType instanceof ByteArrayDescriptor) {
                    code.arraylength();
                } else {
                    throw new IllegalStateException("Unsupported refinement length target '"
                            + parameter.lexeme() + "'.");
                }
            }
            case Term.Add add -> {
                emitTerm(context, code, declaration, add.left());
                emitTerm(context, code, declaration, add.right());
                if (add.type() == ScalarType.LONG) code.ladd();
                else code.iadd();
            }
            case Term.Sub sub -> {
                emitTerm(context, code, declaration, sub.left());
                emitTerm(context, code, declaration, sub.right());
                if (sub.type() == ScalarType.LONG) code.lsub();
                else code.isub();
            }
            case Term.Neg neg -> {
                emitTerm(context, code, declaration, neg.value());
                if (neg.type() == ScalarType.LONG) code.lneg();
                else code.ineg();
            }
        }
    }

    private static void emitConstant(final CodeBuilder code, final Term.Constant constant) {
        switch (constant.type()) {
            case INT -> code.ldc(((Number) constant.value()).intValue());
            case LONG -> code.ldc(((Number) constant.value()).longValue());
            case BOOLEAN -> {
                if (Boolean.TRUE.equals(constant.value())) code.iconst_1();
                else code.iconst_0();
            }
            case STRING -> code.ldc((String) constant.value());
        }
    }

    private static int parameterIndex(final Token root) {
        final var name = root.lexeme();
        if (!name.startsWith(PLACEHOLDER_PREFIX)) {
            throw new IllegalStateException("Unexpected refinement parameter root '" + name + "'.");
        }
        return Integer.parseInt(name.substring(PLACEHOLDER_PREFIX.length()));
    }

    private static void loadParameter(final CompilationContext context,
                                      final CodeBuilder code,
                                      final Stmt.FunctionDeclaration declaration,
                                      final int index) {
        final var parameter = declaration.parameters().get(index);
        final var binding = context.symbols.getSymbol(parameter);
        final var slot = binding.lvt() + context.localSlotOffset;
        final var type = declaration.typeDescriptor().parameters().get(index);
        final var descriptor = TypeDescriptor.toJavaClassDesc(type).descriptorString();
        switch (descriptor) {
            case "I", "B", "Z", "C", "S" -> code.iload(slot);
            case "J" -> code.lload(slot);
            case "D" -> code.dload(slot);
            case "F" -> code.fload(slot);
            default -> code.aload(slot);
        }
    }
}
