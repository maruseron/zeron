package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.domain.TypeDescriptor;

import java.util.List;

/// Analysis-side wrappers over [com.maruseron.zeron.ast.ContractComposition] that use a
/// resolution context's contract table.
public final class ContractComposition extends com.maruseron.zeron.ast.ContractComposition {
    private ContractComposition() {}

    static List<Applied> closure(final ResolutionContext context, final Stmt.ContractUse root) {
        return closure(context.contracts, root);
    }

    static List<Applied> forClass(final ResolutionContext context, final Stmt.ClassDecl declaration) {
        return forClass(context.contracts, declaration);
    }

    static boolean entails(
            final ResolutionContext context,
            final Stmt.ContractUse root,
            final String requiredName,
            final List<TypeDescriptor> requiredArguments) {
        return closure(context, root).stream()
                .anyMatch(applied -> applied.use().name().lexeme().equals(requiredName)
                        && applied.use().typeArguments().equals(requiredArguments));
    }

    public static List<MethodSlot> methods(final ResolutionContext context, final Stmt.ContractUse root) {
        return methods(context.contracts, root);
    }

    static boolean hasStaticMethods(final ResolutionContext context, final Stmt.ContractUse root) {
        return methods(context, root).stream().anyMatch(slot -> slot.method().isStatic());
    }

    static boolean isShadowedByAncestor(
            final ResolutionContext context,
            final Stmt.ContractUse root,
            final Stmt.ContractUse target,
            final String memberName) {
        return isShadowedByAncestor(context.contracts, root, target, memberName);
    }

    static boolean isShadowedByAncestor(
            final ResolutionContext context,
            final Stmt.ContractUse root,
            final Stmt.ContractUse target,
            final Stmt.ContractMethod method) {
        return isShadowedByAncestor(context.contracts, root, target, method);
    }
}
