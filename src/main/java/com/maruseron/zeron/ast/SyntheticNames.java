package com.maruseron.zeron.ast;

import com.maruseron.zeron.domain.BindingMutability;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.scan.TokenType;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

public final class SyntheticNames {
    /// Compiler-only identifier used when a synthesized node has no source token.
    public static final Token SYNTHETIC_IDENTIFIER = new Token(TokenType.IDENTIFIER, "<synthetic>", null, -1);
    /// Compiler-only placeholder declaration for synthesized variable bindings.
    public static final Stmt SYNTHETIC_VAR =
            new Stmt.Var(SYNTHETIC_IDENTIFIER, TypeDescriptor.ofNever(), null, BindingMutability.IMMUTABLE);
    /// Compiler-only placeholder declaration for synthesized functions.
    public static final Stmt SYNTHETIC_FUN = new Stmt.Function(
            SYNTHETIC_IDENTIFIER,
            List.of(),
            TypeDescriptor.functionOf("<synthetic>", TypeDescriptor.ofUnit()),
            List.of(),
            false);
    /// The standard-library property-reference type.
    public static final String PROPERTY_REF_TYPE = "zeron.lang.PropertyRef";
    /// The compiler-only factory that constructs property references. `$` is not a legal
    /// character in a Zeron identifier, so source code cannot call this member.
    public static final String PROPERTY_REF_FACTORY = "$zeron$propertyRef";
    /// The standard-library property-identity type.
    public static final String PROPERTY_ID_TYPE = "zeron.lang.PropertyId";
    /// The compiler-only factory that constructs property identities.
    public static final String PROPERTY_ID_FACTORY = "$zeron$propertyId";
    /// The standard-library callable identity type.
    public static final String CALLABLE_ID_TYPE = "zeron.lang.CallableId";
    /// The compiler-only factory that constructs callable identities.
    public static final String CALLABLE_ID_FACTORY = "$zeron$callableId";
    /// The standard-library instance/contract method reference type.
    public static final String METHOD_REF_TYPE = "zeron.lang.MethodRef";
    /// The compiler-only factory that constructs method references.
    public static final String METHOD_REF_FACTORY = "$zeron$methodRef";
    /// The standard-library static-function reference type.
    public static final String STATIC_METHOD_REF_TYPE = "zeron.lang.StaticMethodRef";
    /// The compiler-only factory that constructs static-function references.
    public static final String STATIC_METHOD_REF_FACTORY = "$zeron$staticMethodRef";
    /// The standard-library constructor reference type.
    public static final String CONSTRUCTOR_REF_TYPE = "zeron.lang.ConstructorRef";
    /// The compiler-only factory that constructs constructor references.
    public static final String CONSTRUCTOR_REF_FACTORY = "$zeron$constructorRef";

    private SyntheticNames() {}

    public static String witnessMethod(final Token witnessName, final String methodName) {
        final var sourcePath = witnessName.span().sourcePath();
        final var sourceId = sourcePath == null ? "inline" : sourceId(sourcePath);
        return "$zeron$witness$" + sourceId + "$" + witnessName.span().start().offset() + "$" + methodName;
    }

    public static String hktDefaultMethod(final String contractName, final String methodName) {
        return hktDefaultMethod(contractName, methodName, com.maruseron.zeron.domain.ReceiverContext.ORDINARY);
    }

    public static String hktDefaultMethod(
            final String contractName,
            final String methodName,
            final com.maruseron.zeron.domain.ReceiverContext context) {
        return "$zeron$hkt$default$" + sourceId(contractName + "#" + methodName + "#" + context.name()) + "$"
                + context.jvmName(methodName);
    }

    public static String hktDefaultOwner(final String contractName) {
        return contractName + "$zeron$defaults";
    }

    private static String sourceId(final String sourcePath) {
        try {
            final var digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(sourcePath.getBytes(StandardCharsets.UTF_8)), 0, 8);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is required for stable synthetic names.", exception);
        }
    }
}
