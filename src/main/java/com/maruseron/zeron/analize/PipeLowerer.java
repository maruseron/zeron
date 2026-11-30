package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.domain.BindingMutability;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.scan.TokenType;

import java.util.List;

/// Lowers the four pipe operators from [ZEP-0186](../../../../documents/zeps/ZEP-0186.md). The
/// placeholder form binds `_` with a one-parameter lambda; the function form wraps the stage in a
/// lambda that invokes it, so the subject is evaluated once and before the stage.
final class PipeLowerer {
    private PipeLowerer() {}

    static Expr lower(final Expr.Pipe pipe) {
        return switch (pipe.operator.type()) {
            case PIPE_APPLY -> pipe.placeholder
                    // `{ let _ = lhs; stage }` evaluates the subject once, before the stage.
                    ? new Expr.ValueBlock(pipe.operator,
                            List.of(new Stmt.Var(identifier(pipe.operator, "_"),
                                    TypeDescriptor.ofInfer(), pipe.source, BindingMutability.IMMUTABLE)),
                            pipe.stage, pipe.operator)
                    : new Expr.Invoke(pipe.stage, pipe.operator, pipe.operator,
                            List.of(pipe.source), TypeDescriptor.ofInfer(), false);
            case PIPE_MAP -> memberCall(pipe.source, "map", stage(pipe), pipe.operator);
            case PIPE_FILTER -> memberCall(pipe.source, "filter", stage(pipe), pipe.operator);
            case PIPE_BIND -> memberCall(pipe.source, "flatMap", stage(pipe), pipe.operator);
            default -> throw new IllegalStateException(
                    "Not a pipe operator: " + pipe.operator.type());
        };
    }

    /// The mapping, filtering, and binding stages are functions over the element. A placeholder
    /// stage becomes a lambda; a function stage is passed as-is, exactly like `map(step)`.
    private static Expr stage(final Expr.Pipe pipe) {
        if (!pipe.placeholder) return pipe.stage;
        return lambda(pipe.operator, List.of(identifier(pipe.operator, "_")), pipe.stage);
    }

    private static Expr.Lambda lambda(final Token location, final List<Token> parameters,
                                      final Expr body) {
        return new Expr.Lambda(location, parameters,
                List.of(new Stmt.Return(body, location)), TypeDescriptor.ofInfer());
    }

    private static Expr.MemberCall memberCall(final Expr receiver, final String name,
                                              final Expr argument, final Token location) {
        return new Expr.MemberCall(receiver, identifier(location, name), location,
                List.of(argument), List.of(), TypeDescriptor.ofInfer());
    }

    private static Token identifier(final Token location, final String name) {
        return new Token(TokenType.IDENTIFIER, name, null, location.span());
    }
}
