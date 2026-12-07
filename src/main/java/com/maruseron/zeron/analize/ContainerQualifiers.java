package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.GenericDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeParameterDescriptor;

/// ZEP-0202 helpers shared by the scoped and affinity checkers. A qualified container carries its
/// element qualifier on the application, so a member call can decide the receiver-conditional view
/// from the receiver's static type and the class declaration's first type parameter.
final class ContainerQualifiers {
    private ContainerQualifiers() {}

    static GenericDescriptor qualified(final TypeDescriptor type) {
        return TypeDescriptor.qualifiedContainer(type);
    }

    static boolean isScoped(final TypeDescriptor type) {
        final var container = qualified(type);
        if (container != null) return container.isScoped();
        // A type parameter that opted in checks its body under the relative qualifier
        // assumption, so its own parameter accepts a scoped argument.
        return type instanceof TypeParameterDescriptor parameter
                && parameter.admitsScopedArguments();
    }

    static boolean isOnce(final TypeDescriptor type) {
        final var container = qualified(type);
        if (container != null) return container.isOnce();
        return type instanceof TypeParameterDescriptor parameter
                && parameter.admitsOnceArguments();
    }

    static Stmt.ClassDecl containerDeclaration(final ResolutionContext context,
                                              final GenericDescriptor container) {
        return container == null ? null : context.classes.get(container.baseType().name());
    }

    /// Whether this member returns the admitted element, which is the receiver-conditional view
    /// that a qualified container rewrites. The comparison uses the declared (unsubstituted)
    /// member signature: the resolved view has already substituted the element argument.
    static boolean returnsElement(final ResolutionContext context,
                                  final GenericDescriptor container,
                                  final Expr.MemberCall call) {
        final var declaration = containerDeclaration(context, container);
        if (declaration == null || declaration.typeParameters().isEmpty()) return false;
        final var element = declaration.typeParameters().getFirst();
        if (call.resolvedSourceMethod() != null) {
            return call.resolvedSourceMethod().typeDescriptor().returnType().equals(element);
        }
        if (call.resolvedContractMethod() != null) {
            return call.resolvedContractMethod().typeDescriptor().returnType().equals(element);
        }
        return false;
    }

    /// The same check for a descriptor that is already known to belong to the container's
    /// declaration, such as the resolved source method reached through a substitution.
    static boolean returnsElement(final ResolutionContext context,
                                  final GenericDescriptor container,
                                  final FunctionDescriptor descriptor) {
        final var declaration = containerDeclaration(context, container);
        if (declaration == null || declaration.typeParameters().isEmpty()) return false;
        return descriptor.returnType().equals(declaration.typeParameters().getFirst());
    }
}
