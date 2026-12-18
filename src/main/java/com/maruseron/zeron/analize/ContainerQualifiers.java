package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.GenericDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeParameterDescriptor;

/// ZEP-0202 helpers shared by the scoped and affinity checkers. A qualified container carries its
/// element qualifier on the application, so a member call can decide the receiver-conditional view
/// from the receiver's static type and the declaration's admitted type parameters. ZEP-0237 makes the
/// lookup per declared position, so a multi-parameter container answers each position separately.
final class ContainerQualifiers {
    private ContainerQualifiers() {}

    static GenericDescriptor qualified(final TypeDescriptor type) {
        return TypeDescriptor.qualifiedContainer(type);
    }

    /// The applied container regardless of an element qualifier. An affine binding may carry its
    /// mode on the parameter flag instead of the type argument, and the receiver view still needs the
    /// declaration and its element.
    static GenericDescriptor applied(final TypeDescriptor type) {
        var base = type;
        while (true) {
            if (base instanceof com.maruseron.zeron.domain.NullableDescriptor nullable) {
                base = nullable.baseType();
            } else if (base instanceof com.maruseron.zeron.domain.ReferenceDescriptor reference) {
                base = reference.baseType();
            } else {
                break;
            }
        }
        return base instanceof GenericDescriptor generic ? generic : null;
    }

    /// Whether this type carries a scoped qualifier. ZEP-0237: a multi-parameter application keeps
    /// its qualifiers per position, so any qualified position makes the container scoped.
    static boolean isScoped(final TypeDescriptor type) {
        final var container = qualified(type);
        if (container != null) return hasScopedPosition(container);
        // A type parameter that opted in checks its body under the relative qualifier
        // assumption, so its own parameter accepts a scoped argument.
        return type instanceof TypeParameterDescriptor parameter
                && parameter.admitsScopedArguments();
    }

    static boolean isOnce(final TypeDescriptor type) {
        final var container = qualified(type);
        if (container != null) return hasOncePosition(container);
        return type instanceof TypeParameterDescriptor parameter
                && parameter.admitsOnceArguments();
    }

    static Stmt.ClassDecl containerDeclaration(final ResolutionContext context,
                                              final GenericDescriptor container) {
        return container == null ? null : context.classes.get(container.baseType().name());
    }

    /// ZEP-0237: the declared type-parameter position whose type this member returns, or -1 when it
    /// returns no declared parameter. A member call on `Map<K, V>` that declares `get(key: K): V`
    /// answers 1, so the caller can read the value position instead of the key position.
    /// The comparison uses the declared (unsubstituted) member signature: the resolved view has
    /// already substituted the arguments.
    static int elementPosition(final ResolutionContext context,
                               final GenericDescriptor container,
                               final Expr.MemberCall call) {
        final var declaration = containerDeclaration(context, container);
        if (declaration == null || declaration.typeParameters().isEmpty()) return -1;
        if (call.resolvedSourceMethod() != null) {
            return parameterPosition(declaration, call.resolvedSourceMethod().typeDescriptor());
        }
        if (call.resolvedContractMethod() != null) {
            return parameterPosition(declaration, call.resolvedContractMethod().typeDescriptor());
        }
        // A plain class-method call may carry only the resolved descriptor. Compare against the
        // declaration by name so the declared return type is still recognized.
        for (final var method : declaration.methods()) {
            if (method.name().lexeme().equals(call.name.lexeme())) {
                return parameterPosition(declaration, method.typeDescriptor());
            }
        }
        return -1;
    }

    /// The same lookup for a descriptor that is already known to belong to the container's
    /// declaration, such as the resolved source method reached through a substitution.
    static int elementPosition(final ResolutionContext context,
                               final GenericDescriptor container,
                               final FunctionDescriptor descriptor) {
        final var declaration = containerDeclaration(context, container);
        if (declaration == null || declaration.typeParameters().isEmpty()) return -1;
        return parameterPosition(declaration, descriptor);
    }

    private static int parameterPosition(final Stmt.ClassDecl declaration,
                                         final FunctionDescriptor descriptor) {
        final var parameters = declaration.typeParameters();
        var result = descriptor.returnType();
        while (true) {
            if (result instanceof com.maruseron.zeron.domain.ReferenceDescriptor reference) {
                result = reference.baseType();
            } else if (result instanceof com.maruseron.zeron.domain.NullableDescriptor nullable) {
                result = nullable.baseType();
            } else {
                break;
            }
        }
        for (var position = 0; position < parameters.size(); position++) {
            if (parameters.get(position).equals(result)) return position;
        }
        // A carrier result such as `Option<V>` stands for the position of its single element.
        if (result instanceof GenericDescriptor generic
                && generic.typeParameters().size() == 1) {
            final var carrier = generic.baseType().name();
            final var dot = carrier.lastIndexOf('.');
            final var simple = dot < 0 ? carrier : carrier.substring(dot + 1);
            if (simple.equals("Option") || simple.equals("Step")) {
                for (var position = 0; position < parameters.size(); position++) {
                    if (parameters.get(position).equals(generic.typeParameters().getFirst())) {
                        return position;
                    }
                }
            }
        }
        return -1;
    }

    /// ZEP-0237: the declared position a member parameter belongs to, or -1 when the parameter does
    /// not belong to one position. A construction check uses it to bind each argument to its own
    /// position, so `Map.new(key, value)` checks the key and the value independently. A variadic
    /// parameter such as `rest: T...` mentions exactly one declared parameter and binds to it.
    static int parameterPosition(final Stmt.ClassDecl declaration, final TypeDescriptor type) {
        if (declaration == null) return -1;
        final var parameters = declaration.typeParameters();
        for (var position = 0; position < parameters.size(); position++) {
            if (parameters.get(position).equals(type)) return position;
        }
        var mentioned = -1;
        for (var position = 0; position < parameters.size(); position++) {
            if (!com.maruseron.zeron.domain.TypeSubstitution.containsAnyTypeParameter(
                    type, java.util.Set.of(parameters.get(position)))) continue;
            if (mentioned >= 0) return -1;
            mentioned = position;
        }
        return mentioned;
    }

    /// ZEP-0237: the declared parameters of the factory a construction call names. The call-site
    /// descriptor is already substituted, so it no longer mentions the declared type parameters; a
    /// construction check needs the declaration to bind each argument to its own position.
    static java.util.List<TypeDescriptor> constructionParameters(final Stmt.ClassDecl declaration,
                                                               final Expr.MemberCall call) {
        if (declaration == null) return java.util.List.of();
        if (declaration.constructor() != null
                && declaration.constructor().name().lexeme().equals(call.name.lexeme())) {
            return declaration.canonicalConstructorTypes();
        }
        for (final var constructor : declaration.namedConstructors()) {
            if (constructor.name().lexeme().equals(call.name.lexeme())) {
                return constructor.typeDescriptor().parameters();
            }
        }
        return java.util.List.of();
    }

    /// ZEP-0237: the declared parameters of the member a call names. A lookup takes an admitted
    /// position as its key, and the call-site descriptor is already substituted, so the declaration
    /// is the only place that still names that position.
    static java.util.List<TypeDescriptor> declaredMemberParameters(
            final Stmt.ClassDecl declaration, final Expr.MemberCall call) {
        if (declaration == null) return java.util.List.of();
        if (call.resolvedSourceMethod() != null) {
            return call.resolvedSourceMethod().typeDescriptor().parameters();
        }
        if (call.resolvedContractMethod() != null) {
            return call.resolvedContractMethod().typeDescriptor().parameters();
        }
        for (final var method : declaration.methods()) {
            if (method.name().lexeme().equals(call.name.lexeme())) {
                return method.typeDescriptor().parameters();
            }
        }
        return java.util.List.of();
    }

    /// ZEP-0237: whether any position of the application carries the scoped qualifier. A
    /// multi-parameter application keeps its qualifiers per position, so the outer flag is false.
    static boolean hasScopedPosition(final GenericDescriptor container) {
        if (container.isScoped()) return true;
        for (var position = 0; position < container.typeParameters().size(); position++) {
            if (container.isScopedAt(position)) return true;
        }
        return false;
    }

    /// ZEP-0237: whether two applications of the same base carry the same qualifier at every
    /// position. The canonical single-parameter form answers from its outer flag, so one comparison
    /// covers both forms.
    static boolean qualifiersMatch(final GenericDescriptor left, final GenericDescriptor right) {
        final var positions = Math.max(left.typeParameters().size(),
                right.typeParameters().size());
        for (var position = 0; position < positions; position++) {
            if (left.isScopedAt(position) != right.isScopedAt(position)) return false;
            if (left.isOnceAt(position) != right.isOnceAt(position)) return false;
        }
        return true;
    }

    /// ZEP-0237: the affine half of `hasScopedPosition`.
    static boolean hasOncePosition(final GenericDescriptor container) {
        if (container.isOnce()) return true;
        for (var position = 0; position < container.typeParameters().size(); position++) {
            if (container.isOnceAt(position)) return true;
        }
        return false;
    }
}
