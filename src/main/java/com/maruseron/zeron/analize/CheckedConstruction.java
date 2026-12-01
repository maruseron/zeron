package com.maruseron.zeron.analize;

import com.maruseron.zeron.Zeron;
import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.domain.NewtypeValidation;
import com.maruseron.zeron.verify.ConstantEvaluator;
import com.maruseron.zeron.verify.Truth;

import java.util.Map;

/**
 * Proves or rejects a checked {@code new} call on a guarded newtype.
 *
 * <p>A ground argument and a constant-foldable validator are evaluated with runtime semantics. A
 * dynamic argument is checked against the current comparison facts and the argument's own
 * type-intrinsic facts. Everything else keeps the runtime check.
 */
final class CheckedConstruction {
    private CheckedConstruction() {}

    static void check(final ResolutionContext context, final Expr.MemberCall call,
                      final Stmt.ClassDecl declaration) {
        final var newtype = context.newtypes.get(declaration.name().lexeme());
        if (newtype == null || newtype.validator() == null) return;
        if (call.internalNewtypeConstructor()) return;
        if (call.arguments.size() != 1) return;
        final var argument = call.arguments.getFirst();
        final var ground = ConstantEvaluator.evaluate(argument);
        if (ground.known()) {
            final var evaluated = ConstantEvaluator.evaluate(newtype.validator(),
                    Map.of("value", ground.value()));
            if (evaluated.known() && evaluated.value() instanceof Boolean accepted) {
                decide(call, context, newtype, accepted);
                return;
            }
        }
        final var required = ScalarFacts.validatorFormulaFor(context, newtype,
                newtype.validator(), argument);
        if (required == null) {
            if (isImported(newtype.validator())) {
                if (context.frame.flowState.isReachable()) missingPredicate(context, call, newtype);
                call.setNewtypeValidation(NewtypeValidation.REQUIRED);
            } else {
                call.setNewtypeValidation(NewtypeValidation.REQUIRED);
            }
            return;
        }
        final var decision = ScalarFacts.decide(context, argument, required);
        if (decision == Truth.TRUE) {
            call.setNewtypeValidation(NewtypeValidation.ELIDED);
        } else if (decision == Truth.FALSE) {
            if (context.frame.flowState.isReachable()) reject(context, call, newtype);
            else call.setNewtypeValidation(NewtypeValidation.ELIDED);
        } else {
            call.setNewtypeValidation(NewtypeValidation.REQUIRED);
        }
    }

    private static void decide(final Expr.MemberCall call, final ResolutionContext context,
                               final Stmt.NewtypeDecl newtype, final boolean accepted) {
        if (accepted) {
            call.setNewtypeValidation(NewtypeValidation.ELIDED);
            return;
        }
        if (context.frame.flowState.isReachable()) {
            reject(context, call, newtype);
        } else {
            call.setNewtypeValidation(NewtypeValidation.ELIDED);
        }
    }

    private static boolean isImported(final Expr validator) {
        return validator instanceof Expr.Literal literal
                && literal.value instanceof com.maruseron.zeron.domain.ImportedPredicate;
    }

    private static void missingPredicate(final ResolutionContext context,
                                         final Expr.MemberCall call,
                                         final Stmt.NewtypeDecl newtype) {
        Zeron.resolutionError(new ResolutionError(
                DiagnosticCatalog.GUARDED_CONSTRUCTION_PREDICATE_MISSING, call.name,
                "Guarded construction of '" + newtype.name().lexeme()
                        + "' cannot be checked: the compiled library does not export its predicate."
                        + " Use '" + newtype.name().lexeme() + ".tryNew' instead."));
    }

    /** Warns when a `tryNew` call can only produce {@code None}. */
    static void warnIfAlwaysNone(final ResolutionContext context, final Expr.MemberCall call,
                                 final String functionName) {
        if (!functionName.endsWith(".tryNew")) return;
        final var owner = functionName.substring(0, functionName.length() - ".tryNew".length());
        final var newtype = context.newtypes.get(owner);
        if (newtype == null || newtype.validator() == null) return;
        if (call.arguments.size() != 1) return;
        final var argument = call.arguments.getFirst();
        final var ground = ConstantEvaluator.evaluate(argument);
        if (ground.known()) {
            final var evaluated = ConstantEvaluator.evaluate(newtype.validator(),
                    Map.of("value", ground.value()));
            if (evaluated.known() && Boolean.FALSE.equals(evaluated.value())) {
                warn(call);
            }
            return;
        }
        final var required = ScalarFacts.validatorFormulaFor(context, newtype,
                newtype.validator(), argument);
        if (required != null && ScalarFacts.decide(context, argument, required) == Truth.FALSE) {
            warn(call);
        }
    }

    private static void warn(final Expr.MemberCall call) {
        Zeron.warning(call.name, DiagnosticCatalog.CONSTANT_TRY_NEW_ALWAYS_NONE,
                "This guarded construction always returns None: the validator is false for the"
                        + " supplied value.");
    }

    private static void reject(final ResolutionContext context, final Expr.MemberCall call,
                               final Stmt.NewtypeDecl newtype) {
        Zeron.resolutionError(new ResolutionError(
                DiagnosticCatalog.GUARDED_CONSTRUCTION_PREDICATE_FALSE, call.name,
                "Guarded construction of '" + newtype.name().lexeme()
                        + "' is rejected: the validator is false for the supplied value."));
        // Keep a defined lowering for the failing call; the program does not compile.
        call.setNewtypeValidation(NewtypeValidation.ELIDED);
    }
}
