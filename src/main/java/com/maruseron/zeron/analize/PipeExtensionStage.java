package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.scan.TokenType;

import java.util.List;

/// Recognizes the receiver-omitted stage forms of ZEP-0186: a zero-argument
/// `Type::member` reference and an argument-bearing `Type.member(args)` call. Both denote the
/// unary function obtained by leaving the receiver open, and both are available only when the
/// stage names a visible extension or an instance member of a type.
final class PipeExtensionStage {
    private PipeExtensionStage() {}

    static Expr tryLower(final ResolutionContext context, final Expr.Pipe pipe) {
        if (pipe.placeholder) return null;
        return switch (pipe.stage) {
            case Expr.PropertyReference reference -> lowerReference(context, pipe, reference);
            case Expr.MemberCall call -> lowerCall(context, pipe, call);
            default -> null;
        };
    }

    private static Expr lowerReference(final ResolutionContext context, final Expr.Pipe pipe,
                                       final Expr.PropertyReference reference) {
        final var owner = reference.ownerType().name();
        if (owner == null) return null;
        final var ownerName = typeName(context, owner, reference.propertyName);
        if (ownerName == null) return null;
        final var member = reference.propertyName.lexeme();
        if (!hasInstanceMember(context, ownerName, member)
                && !hasExtension(context, member, 0)) {
            return null;
        }
        return lower(pipe, memberCall(pipe, reference.propertyName, List.of(), List.of()));
    }

    private static Expr lowerCall(final ResolutionContext context, final Expr.Pipe pipe,
                                  final Expr.MemberCall call) {
        if (!(call.receiver instanceof Expr.Variable owner)
                || context.symbols.containsSymbol(owner.name)
                || !call.explicitTypeArguments.isEmpty()) {
            return null;
        }
        final var ownerName = typeName(context, owner.name.lexeme(), call.name);
        if (ownerName == null) return null;
        final var member = call.name.lexeme();
        if (!hasInstanceMember(context, ownerName, member)
                && !hasExtension(context, member, call.arguments.size())) {
            return null;
        }
        return lower(pipe, memberCall(pipe, call.name, call.arguments,
                call.explicitTypeArguments));
    }

    /// The apply operator passes the subject directly as the call's receiver. The mapping,
    /// filtering, and binding operators wrap the call in a lambda whose placeholder is the
    /// element.
    private static Expr memberCall(final Expr.Pipe pipe, final Token name,
                                   final List<Expr> arguments,
                                   final List<TypeDescriptor> explicitTypeArguments) {
        if (pipe.operator.type() == TokenType.PIPE_APPLY) {
            return new Expr.MemberCall(pipe.source, name, pipe.operator, arguments,
                    explicitTypeArguments, TypeDescriptor.ofInfer());
        }
        final var parameter = identifier(pipe.operator, "_");
        final var call = new Expr.MemberCall(new Expr.Variable(parameter, TypeDescriptor.ofInfer()),
                name, pipe.operator, arguments, explicitTypeArguments, TypeDescriptor.ofInfer());
        return new Expr.Lambda(pipe.operator, List.of(parameter),
                List.of(new Stmt.Return(call, pipe.operator)), TypeDescriptor.ofInfer());
    }

    private static Expr lower(final Expr.Pipe pipe, final Expr stage) {
        return switch (pipe.operator.type()) {
            case PIPE_APPLY -> stage;
            case PIPE_MAP -> pipelineCall(pipe, "map", stage);
            case PIPE_FILTER -> pipelineCall(pipe, "filter", stage);
            case PIPE_BIND -> pipelineCall(pipe, "flatMap", stage);
            default -> null;
        };
    }

    private static Expr pipelineCall(final Expr.Pipe pipe, final String operation,
                                     final Expr stage) {
        return new Expr.MemberCall(pipe.source, identifier(pipe.operator, operation), pipe.operator,
                List.of(stage), List.of(), TypeDescriptor.ofInfer());
    }

    private static boolean hasInstanceMember(final ResolutionContext context, final String ownerName,
                                             final String member) {
        final var declaration = context.classes.get(ownerName);
        if (declaration != null && declaration.methods().stream()
                .anyMatch(method -> method.name().lexeme().equals(member))) {
            return true;
        }
        final var contract = context.contracts.get(ownerName);
        return contract != null && contract.methods().stream()
                .anyMatch(method -> method.name().lexeme().equals(member));
    }

    /// A stage names its receiver with a type spelling. Standard-library types such as `String`
    /// and sums such as `Option` are not in the class table, so an unresolved name is accepted
    /// when it follows the type-name convention; resolution of the lowered receiver call still
    /// checks that the member actually exists and accepts the subject.
    private static String typeName(final ResolutionContext context, final String name,
                                   final Token where) {
        final var resolved = MemberInteropResolver.resolveClassName(context, name, where);
        if (resolved != null) return resolved;
        return !name.isEmpty() && Character.isUpperCase(name.charAt(0)) ? name : null;
    }

    private static boolean hasExtension(final ResolutionContext context, final String member,
                                        final int argumentCount) {
        return context.extensionMethods.values().stream()
                .flatMap(List::stream)
                .filter(method -> !method.property() && method.name().lexeme().equals(member))
                .anyMatch(method -> method.parameters().size() - 1 == argumentCount
                        || method.variadic() && method.parameters().size() - 1 <= argumentCount);
    }

    private static Token identifier(final Token location, final String name) {
        return new Token(TokenType.IDENTIFIER, name, null, location.span());
    }
}
