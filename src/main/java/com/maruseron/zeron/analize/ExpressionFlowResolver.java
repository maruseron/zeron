package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.NamespaceMembers;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.domain.AnyDescriptor;
import com.maruseron.zeron.domain.ArrayDescriptor;
import com.maruseron.zeron.domain.Bind;
import com.maruseron.zeron.domain.BindingMutability;
import com.maruseron.zeron.domain.BooleanDescriptor;
import com.maruseron.zeron.domain.ByteArrayDescriptor;
import com.maruseron.zeron.domain.ByteDescriptor;
import com.maruseron.zeron.domain.CapturedTypeDescriptor;
import com.maruseron.zeron.domain.CharDescriptor;
import com.maruseron.zeron.domain.EffectRowDescriptor;
import com.maruseron.zeron.domain.EffectRows;
import com.maruseron.zeron.domain.EffectSubtyping;
import com.maruseron.zeron.domain.FloatDescriptor;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.GenericDescriptor;
import com.maruseron.zeron.domain.InferDescriptor;
import com.maruseron.zeron.domain.IntDescriptor;
import com.maruseron.zeron.domain.IntrinsicId;
import com.maruseron.zeron.domain.LiteralSuffixCategory;
import com.maruseron.zeron.domain.LiteralSuffixInput;
import com.maruseron.zeron.domain.LongDescriptor;
import com.maruseron.zeron.domain.NeverDescriptor;
import com.maruseron.zeron.domain.NewtypeRepresentations;
import com.maruseron.zeron.domain.NominalDescriptor;
import com.maruseron.zeron.domain.NullDescriptor;
import com.maruseron.zeron.domain.NullableDescriptor;
import com.maruseron.zeron.domain.NumericSuffixProvider;
import com.maruseron.zeron.domain.ReferenceDescriptor;
import com.maruseron.zeron.domain.ResolutionError;
import com.maruseron.zeron.domain.SinkProtocol;
import com.maruseron.zeron.domain.StringDescriptor;
import com.maruseron.zeron.domain.SymbolTable;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeFormatter;
import com.maruseron.zeron.domain.TypeParameterDescriptor;
import com.maruseron.zeron.domain.TypeProjectionDescriptor;
import com.maruseron.zeron.domain.TypeSubstitution;
import com.maruseron.zeron.domain.UnitDescriptor;
import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.scan.TokenType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static com.maruseron.zeron.analize.Resolver.beginScope;
import static com.maruseron.zeron.analize.Resolver.className;
import static com.maruseron.zeron.analize.Resolver.declare;
import static com.maruseron.zeron.analize.Resolver.define;
import static com.maruseron.zeron.analize.Resolver.endScope;
import static com.maruseron.zeron.analize.Resolver.ensureAssignable;
import static com.maruseron.zeron.analize.Resolver.ensureBoolean;
import static com.maruseron.zeron.analize.Resolver.ensureCommonParent;
import static com.maruseron.zeron.analize.Resolver.ensureExact;
import static com.maruseron.zeron.analize.Resolver.resolve;
import static com.maruseron.zeron.analize.Resolver.resolveCondition;
import static com.maruseron.zeron.analize.Resolver.resolveExpression;
import static com.maruseron.zeron.analize.Resolver.simpleName;
import static com.maruseron.zeron.ast.SyntheticNames.SYNTHETIC_IDENTIFIER;
import static com.maruseron.zeron.ast.SyntheticNames.SYNTHETIC_VAR;

final class ExpressionFlowResolver {
    private static void ensureImmutableCaptures(final ResolutionContext context, final Expr.Lambda lambda) {
        new LambdaCaptureValidator(context).validate(lambda);
    }

    private record ResolvedNumericOperator(TypeDescriptor type, Expr.MemberCall call) {}

    private static ResolvedNumericOperator resolveNumericOperator(
            final ResolutionContext context,
            final Expr receiver,
            final TypeDescriptor receiverType,
            final String contractName,
            final String methodName,
            final List<Expr> arguments,
            final Token operator) {
        final var targetType = operatorTargetType(receiverType);
        if (receiverType.isNullable() || receiverType instanceof NullDescriptor) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.NULLABLE_VALUE_REQUIRES_HANDLING,
                    operator,
                    "Nullable operands require a null check before using this operator."));
        }
        requireNullCheckForTypeParameter(context, receiver, targetType, operator);
        final var requiredContract = operatorContractType(context, contractName, targetType, operator);
        if (!TypeClassEvidence.hasEvidence(context, requiredContract, targetType, operator)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                    operator,
                    "Operator '" + operator.lexeme() + "' requires " + TypeFormatter.format(requiredContract)
                            + " evidence."));
        }
        final var name = new Token(TokenType.IDENTIFIER, methodName, null, operator.span());
        final var call = new Expr.MemberCall(receiver, name, operator, arguments, List.of(), TypeDescriptor.ofInfer());
        call.setRequiredContractType(requiredContract);
        final var resolved =
                MemberInteropResolver.resolveOperatorContractCall(context, call, receiverType, requiredContract);
        if (resolved == null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                    operator,
                    "No method witness satisfies bound '" + TypeFormatter.format(requiredContract) + "'."));
        }
        ensureExact(context, operator, targetType, resolved);
        RaisedEffectFlow.add(
                context, new LinkedHashSet<>(call.resolvedDescriptor().raisedEffects()), operator);
        return new ResolvedNumericOperator(targetType, call);
    }

    private static TypeDescriptor operatorContractType(
            final ResolutionContext context,
            final String contractName,
            final TypeDescriptor targetType,
            final Token operator) {
        final var contract = context.contracts.get(contractName);
        if (contract == null || contract.typeParameters().size() != 1) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.STDLIB_PROTOCOL_CONTRACT_UNSATISFIED,
                    operator,
                    "The standard " + contractName + "<T> contract is not available."));
        }
        return TypeDescriptor.genericOf(TypeDescriptor.ofName(contract.name().lexeme()), targetType);
    }

    /// Resolves `receiver[key]` through the `Index` capability (ZEP-0220).
    private static TypeDescriptor resolveIndexedRead(
            final ResolutionContext context,
            final Expr.Index index,
            final TypeDescriptor receiverType,
            final TypeDescriptor keyType) {
        final var contractType = TypeClassEvidence.indexingEvidence(
                context, "zeron.lang.Index", receiverType, keyType, SYNTHETIC_IDENTIFIER);
        if (contractType == null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                    SYNTHETIC_IDENTIFIER,
                    "Type '" + TypeFormatter.format(receiverType) + "' has no Index capability for key '"
                            + TypeFormatter.format(keyType) + "'."));
        }
        final var call = indexedCall(index.array, "fetch", index.index);
        call.setRequiredContractType(contractType);
        final var resolved =
                MemberInteropResolver.resolveOperatorContractCall(context, call, receiverType, contractType);
        if (resolved == null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                    SYNTHETIC_IDENTIFIER,
                    "No Index witness provides 'fetch' for '" + TypeFormatter.format(receiverType) + "'."));
        }
        index.setResolvedCall(call);
        return resolved;
    }

    /// Resolves `receiver[key] = value` through the `MutableIndex` capability (ZEP-0220).
    ///
    /// The assignment yields the assigned value, matching intrinsic array assignment.
    private static TypeDescriptor resolveIndexedWrite(
            final ResolutionContext context,
            final Expr.IndexAssignment assignment,
            final TypeDescriptor receiverType,
            final TypeDescriptor keyType,
            final TypeDescriptor valueType) {
        final var contractType = TypeClassEvidence.indexingEvidence(
                context, "zeron.lang.MutableIndex", receiverType, keyType, SYNTHETIC_IDENTIFIER);
        if (contractType == null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                    SYNTHETIC_IDENTIFIER,
                    "Type '" + TypeFormatter.format(receiverType)
                            + "' has no MutableIndex capability for key '"
                            + TypeFormatter.format(keyType) + "'."));
        }
        final var call = indexedCall(assignment.array, "set", assignment.index, assignment.value);
        call.setRequiredContractType(contractType);
        final var resolved =
                MemberInteropResolver.resolveOperatorContractCall(context, call, receiverType, contractType);
        if (resolved == null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                    SYNTHETIC_IDENTIFIER,
                    "No MutableIndex witness provides 'set' for '" + TypeFormatter.format(receiverType) + "'."));
        }
        assignment.setResolvedCall(call);
        return valueType;
    }

    private static Expr.MemberCall indexedCall(final Expr receiver, final String name, final Expr... arguments) {
        final var token = new Token(TokenType.IDENTIFIER, name, null, SYNTHETIC_IDENTIFIER.span());
        return new Expr.MemberCall(
                receiver, token, SYNTHETIC_IDENTIFIER, List.of(arguments), List.of(), TypeDescriptor.ofInfer());
    }

    private static TypeDescriptor operatorTargetType(final TypeDescriptor type) {
        return type instanceof ReferenceDescriptor reference ? reference.baseType() : type;
    }

    private static boolean isBuiltInArithmeticType(final TypeDescriptor type) {
        final var baseType = type instanceof ReferenceDescriptor reference ? reference.baseType() : type;
        return baseType instanceof IntDescriptor
                || baseType instanceof LongDescriptor
                || baseType instanceof FloatDescriptor;
    }

    private static boolean isNumericOperator(final TokenType operator) {
        return operator == TokenType.PLUS
                || operator == TokenType.MINUS
                || operator == TokenType.STAR
                || operator == TokenType.SLASH;
    }

    static TypeDescriptor resolveExpectedExpression(
            final ResolutionContext context, final Expr expression, final TypeDescriptor expectedType) {
        if (expression instanceof Expr.Literal literal
                && (literal.exactInteger() != null || literal.exactDecimal() != null)
                && resolveNumericLiteral(context, literal, expectedType)) {
            return literal.getType();
        }
        if (expression instanceof Expr.ArrayLiteral literal) {
            return AggregateLiteralResolver.resolve(context, literal, expectedType);
        }
        if (expression instanceof Expr.Grouping grouping) {
            final var type = MemberInteropResolver.resolveArgument(context, grouping.expression, expectedType);
            grouping.setType(type);
            return type;
        }
        if (expression instanceof Expr.If iff) {
            return resolveIfExpression(context, iff, expectedType);
        }
        if (expression instanceof Expr.Call call) {
            return resolveCallWithExpected(context, call, expectedType);
        }
        if (expression instanceof Expr.Invoke invoke) {
            final var resolved = context.callResolver.resolve(invoke);
            RaisedEffectFlow.add(
                    context,
                    new LinkedHashSet<>(
                            invoke.specializedFunctionType() != null
                                    ? invoke.specializedFunctionType().raisedEffects()
                                    : invoke.genericFunctionType() != null
                                            ? invoke.genericFunctionType().raisedEffects()
                                            : invoke.resolvedDescriptor() == null
                                                    ? List.of()
                                                    : invoke.resolvedDescriptor()
                                                            .raisedEffects()),
                    invoke.paren);
            invoke.setType(resolved);
            return resolved;
        }
        if (expression instanceof Expr.Unary unary
                && unary.operator.type() == TokenType.MINUS
                && isNumericExpression(unary.right)) {
            final var folded = resolveDirectlyNegatedInteger(context, unary, expectedType);
            if (folded != null) return folded;
            resolveExpectedExpression(context, unary.right, expectedType);
            return resolve(context, unary);
        }
        if (expression instanceof Expr.Binary binary
                && isNumericOperator(binary.operator.type())
                && isNumericExpression(binary.left)
                && isNumericExpression(binary.right)) {
            resolveExpectedExpression(context, binary.left, expectedType);
            resolveExpectedExpression(context, binary.right, expectedType);
            return resolve(context, binary);
        }
        return resolve(context, expression);
    }

    private static TypeDescriptor resolveIfExpression(
            final ResolutionContext context, final Expr.If iff, final TypeDescriptor expectedType) {
        final var incoming = context.frame.flowState.copy();
        final var conditionFlows = resolveCondition(context, iff.condition, incoming, iff.paren);
        final var returnTail = context.frame.returnTailExpression == iff;
        final var previousTail = context.frame.returnTailExpression;
        context.frame.flowState = conditionFlows.whenTrue().copy();
        final var matchBindings = beginSuccessfulSumCaseTestScope(context, iff.condition, true);
        beginOpeningPatternScope(context, iff.condition, true);
        final TypeDescriptor thenType;
        final FlowState thenFlow;
        context.frame.returnTailExpression = returnTail ? ReturnRefinementResolver.ifExpression(iff.thenExpr) : null;
        try {
            thenType = expectedType == null
                    ? resolve(context, iff.thenExpr)
                    : MemberInteropResolver.resolveArgument(context, iff.thenExpr, expectedType);
        } finally {
            context.frame.returnTailExpression = previousTail;
            discardOpeningPatternRefinement(context, iff.condition, context.frame.flowState);
            endOpeningPatternScope(context, iff.condition, true);
            endSuccessfulSumCaseTestScope(context, matchBindings);
        }
        if (returnTail && ReturnRefinementResolver.ifExpression(iff.thenExpr) == null) {
            ReturnRefinementResolver.checkReturn(context, iff.thenExpr, iff.paren);
        }
        thenFlow = context.frame.flowState.copy();
        final var thenOrigin = context.scopedFlow.originOf(iff.thenExpr);
        context.frame.flowState = conditionFlows.whenFalse().copy();
        final var elseBindings = beginSuccessfulSumCaseTestScope(context, iff.condition, false);
        final TypeDescriptor elseType;
        context.frame.returnTailExpression = returnTail ? ReturnRefinementResolver.ifExpression(iff.elseExpr) : null;
        try {
            elseType = expectedType == null
                    ? resolve(context, iff.elseExpr)
                    : MemberInteropResolver.resolveArgument(context, iff.elseExpr, expectedType);
        } finally {
            context.frame.returnTailExpression = previousTail;
            endSuccessfulSumCaseTestScope(context, elseBindings);
        }
        if (returnTail && ReturnRefinementResolver.ifExpression(iff.elseExpr) == null) {
            ReturnRefinementResolver.checkReturn(context, iff.elseExpr, iff.paren);
        }
        final var elseFlow = context.frame.flowState.copy();
        final var elseOrigin = context.scopedFlow.originOf(iff.elseExpr);
        final var commonType = ensureCommonParent(context, iff.paren, thenType, elseType);
        context.frame.flowState = FlowState.join(thenFlow, elseFlow);
        context.scopedFlow.joinBranchOrigins(iff, iff.paren, thenOrigin, elseOrigin);
        context.affinityFlow.joinBranchResults(iff, iff.thenExpr, iff.elseExpr);
        iff.setType(commonType);
        return commonType;
    }

    private static Expr.Literal directIntegerLiteral(final Expr expression) {
        return switch (expression) {
            case Expr.Literal literal when literal.exactInteger() != null -> literal;
            case Expr.Grouping grouping -> directIntegerLiteral(grouping.expression);
            default -> null;
        };
    }

    /// A directly negated integer literal is range-checked as the signed value the program denotes.
    /// Only the bounded minimum folds; every other negative literal keeps the ordinary unary path,
    /// so a user-defined `Numeric` target still constructs the magnitude and applies negation.
    private static TypeDescriptor resolveDirectlyNegatedInteger(
            final ResolutionContext context, final Expr.Unary unary, final TypeDescriptor expectedType) {
        final var literal = directIntegerLiteral(unary.right);
        if (literal == null) return null;
        final var magnitude = literal.exactInteger();
        final var signed = magnitude.negate();
        final var target = switch (expectedType) {
            case null -> (TypeDescriptor) TypeDescriptor.ofInt();
            case NullableDescriptor nullableExpected -> nullableExpected.baseType();
            default -> expectedType;
        };
        final boolean fitsSigned;
        final boolean fitsMagnitude;
        if (target instanceof IntDescriptor) {
            fitsSigned = inLongRange(signed, Integer.MIN_VALUE, Integer.MAX_VALUE);
            fitsMagnitude = inLongRange(magnitude, Integer.MIN_VALUE, Integer.MAX_VALUE);
        } else if (target instanceof LongDescriptor) {
            fitsSigned = inLongRange(signed, Long.MIN_VALUE, Long.MAX_VALUE);
            fitsMagnitude = inLongRange(magnitude, Long.MIN_VALUE, Long.MAX_VALUE);
        } else {
            return null;
        }
        if (!fitsSigned || fitsMagnitude) return null;
        literal.foldSignedInteger(signed);
        literal.setType(target);
        unary.setType(target);
        return target;
    }

    private static boolean adjacentTo(final Token operator, final Token literal) {
        return operator.span().end().offset().longValue()
                == literal.span().start().offset().longValue();
    }

    private static boolean inLongRange(final java.math.BigInteger value, final long minimum, final long maximum) {
        return value.compareTo(java.math.BigInteger.valueOf(minimum)) >= 0
                && value.compareTo(java.math.BigInteger.valueOf(maximum)) <= 0;
    }

    private static boolean isNumericExpression(final Expr expression) {
        return expression instanceof Expr.Literal literal
                        && (literal.exactInteger() != null || literal.exactDecimal() != null)
                || expression instanceof Expr.Grouping grouping && isNumericExpression(grouping.expression)
                || expression instanceof Expr.Unary unary
                        && unary.operator.type() == TokenType.MINUS
                        && isNumericExpression(unary.right)
                || expression instanceof Expr.Binary binary
                        && isNumericOperator(binary.operator.type())
                        && isNumericExpression(binary.left)
                        && isNumericExpression(binary.right);
    }

    private static boolean resolveNumericLiteral(
            final ResolutionContext context, final Expr.Literal literal, final TypeDescriptor expectedType) {
        if (expectedType instanceof NullableDescriptor nullableExpected) {
            // An unsuffixed literal in a nullable numeric type converts to the non-null base type;
            // the enclosing context then applies the ordinary non-null-to-nullable assignability.
            return resolveNumericLiteral(context, literal, nullableExpected.baseType());
        }
        if (expectedType instanceof NullDescriptor || expectedType instanceof InferDescriptor) return false;
        final var targetType = operatorTargetType(expectedType);
        final boolean decimal = literal.exactDecimal() != null;
        final var contractName = decimal ? "zeron.numeric.Fractional" : "zeron.numeric.Numeric";
        final var contract = context.contracts.get(contractName);
        if (contract == null) return false;
        final var requiredContract =
                TypeDescriptor.genericOf(TypeDescriptor.ofName(contract.name().lexeme()), targetType);
        final var where = literal.numericToken() == null ? SYNTHETIC_IDENTIFIER : literal.numericToken();
        if (!TypeClassEvidence.hasEvidence(context, requiredContract, targetType, where)) return false;

        if (targetType instanceof IntDescriptor
                        && literal.exactInteger() != null
                        && (literal.exactInteger().compareTo(java.math.BigInteger.valueOf(Integer.MIN_VALUE)) < 0
                                || literal.exactInteger().compareTo(java.math.BigInteger.valueOf(Integer.MAX_VALUE))
                                        > 0)
                || targetType instanceof LongDescriptor
                        && literal.exactInteger() != null
                        && (literal.exactInteger().compareTo(java.math.BigInteger.valueOf(Long.MIN_VALUE)) < 0
                                || literal.exactInteger().compareTo(java.math.BigInteger.valueOf(Long.MAX_VALUE))
                                        > 0)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INTEGER_LITERAL_OUT_OF_RANGE,
                    where,
                    "Numeric literal is outside the expected type's range."));
        }
        if (targetType instanceof FloatDescriptor
                && literal.exactDecimal() != null
                && !Double.isFinite(literal.exactDecimal().doubleValue())) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INTEGER_LITERAL_OUT_OF_RANGE,
                    where,
                    "Decimal literal is outside the finite Float range."));
        }

        if (expectedType instanceof IntDescriptor || expectedType instanceof LongDescriptor) {
            literal.setType(expectedType);
            return true;
        }

        final var carrierType = TypeDescriptor.ofName(decimal ? "zeron.numeric.Rational" : "zeron.numeric.Integer");
        final var carrierValue = decimal
                ? literal.exactDecimal().toString()
                : literal.exactInteger().toString();
        final var carrierToken = new Token(TokenType.IDENTIFIER, carrierType.name(), null, where.span());
        final var carrierReceiver = new Expr.Variable(carrierToken, TypeDescriptor.ofInfer());
        final var constructorName = new Token(TokenType.IDENTIFIER, "fromLiteralText", null, where.span());
        final var carrierCall = new Expr.MemberCall(
                carrierReceiver,
                constructorName,
                where,
                List.of(new Expr.Literal(carrierValue, TypeDescriptor.ofString())),
                List.of(),
                TypeDescriptor.ofInfer());
        MemberInteropResolver.resolveMemberCall(context, carrierCall);

        final var methodName = decimal ? "fromRational" : "fromInteger";
        final var methodToken = new Token(TokenType.IDENTIFIER, methodName, null, where.span());
        final var receiver = new Expr.Literal(null, targetType);
        final var conversionCall = new Expr.MemberCall(
                receiver, methodToken, where, List.of(carrierCall), List.of(), TypeDescriptor.ofInfer());
        final var resolvedType = MemberInteropResolver.resolveOperatorContractCall(
                context, conversionCall, targetType, requiredContract);
        if (resolvedType == null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                    where,
                    "No " + TypeFormatter.format(requiredContract)
                            + " witness provides the required literal conversion."));
        }
        ensureExact(context, where, expectedType, resolvedType);
        literal.setNumericConversionCall(conversionCall);
        literal.setType(expectedType);
        return true;
    }

    private static TypeDescriptor resolveSuffixedLiteral(
            final ResolutionContext context, final Expr.SuffixedLiteral literal) {
        return resolveSuffixedLiteral(context, literal, false);
    }

    private static TypeDescriptor resolveSuffixedLiteral(
            final ResolutionContext context, final Expr.SuffixedLiteral literal, final boolean signedInput) {
        final var imported =
                context.currentImports.literalSuffixes().get(literal.suffix().lexeme());
        if (imported == null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_NUMERIC_LITERAL,
                    literal.suffix(),
                    "Unknown or unimported numeric literal suffix '"
                            + literal.suffix().lexeme() + "'."));
        }
        final var owner = context.classes.get(imported.ownerName());
        final var suffix = owner == null
                ? null
                : owner.literalSuffixes().stream()
                        .filter(candidate -> candidate.name().lexeme().equals(imported.suffixName()))
                        .findFirst()
                        .orElse(null);
        if (suffix == null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_NUMERIC_LITERAL,
                    literal.suffix(),
                    "The imported numeric literal suffix is unavailable."));
        }
        final var category = literal.info().kind() == com.maruseron.zeron.scan.SuffixableNumber.Kind.INTEGER
                ? LiteralSuffixCategory.INTEGER
                : LiteralSuffixCategory.DECIMAL;
        final var mapping = suffix.factories().stream()
                .filter(factory -> factory.category() == category)
                .findFirst()
                .orElse(null);
        if (mapping == null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_NUMERIC_LITERAL,
                    literal.suffix(),
                    "Suffix '" + literal.suffix().lexeme() + "' does not accept this numeric literal category."));
        }
        if (!owner.typeParameters().isEmpty()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_NUMERIC_LITERAL,
                    literal.suffix(),
                    "Numeric literal suffixes on generic classes are not supported."));
        }
        final var constructor = owner.namedConstructors().stream()
                .filter(candidate -> candidate
                        .name()
                        .lexeme()
                        .equals(mapping.constructorName().lexeme()))
                .findFirst()
                .orElse(null);
        if (constructor == null || constructor.typeDescriptor().parameters().size() != 1) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_NUMERIC_LITERAL_SUFFIX,
                    mapping.constructorName(),
                    "A numeric literal suffix factory must be a unary named constructor."));
        }
        final var parameterType = constructor.typeDescriptor().parameters().getFirst();
        final var provider = new NumericSuffixProvider(
                NumericSuffixProvider.Origin.CLASS,
                imported.ownerName(),
                suffix.name().lexeme(),
                mapping.category(),
                mapping.input(),
                mapping.signed(),
                mapping.constructorName().lexeme());
        final var input =
                provider.input() != null ? provider.input() : impliedInput(parameterType, provider.category());
        // Only a signed category factory includes a directly adjacent prefix minus in the value it
        // receives; an unsigned factory keeps the ordinary unary-negation meaning.
        final boolean appliesSign = signedInput && provider.signed();
        // `text` preserves the exact token spelling, including radix prefixes and separators. A
        // signed text factory also receives the leading sign.
        final var textSpelling =
                appliesSign ? "-" + literal.number().lexeme() : literal.number().lexeme();
        final var numericSpelling = appliesSign
                ? "-" + literal.number().lexeme().replace("_", "")
                : literal.number().lexeme().replace("_", "");
        final Expr argument = switch (input) {
            case TEXT -> {
                if (!(parameterType instanceof StringDescriptor)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_NUMERIC_LITERAL_SUFFIX,
                            mapping.constructorName(),
                            "A text suffix factory must accept String."));
                }
                yield new Expr.Literal(textSpelling, TypeDescriptor.ofString());
            }
            case INT32 -> {
                if (!(parameterType instanceof IntDescriptor)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_NUMERIC_LITERAL_SUFFIX,
                            mapping.constructorName(),
                            "An int32 suffix factory must accept Int."));
                }
                final var value = signedInteger(literal, appliesSign);
                if (value.compareTo(java.math.BigInteger.valueOf(Integer.MIN_VALUE)) < 0
                        || value.compareTo(java.math.BigInteger.valueOf(Integer.MAX_VALUE)) > 0) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INTEGER_LITERAL_OUT_OF_RANGE,
                            literal.number(),
                            "Integer literal is outside the suffix factory's Int range."));
                }
                yield new Expr.Literal(value.intValue(), TypeDescriptor.ofInt());
            }
            case INT64 -> {
                if (!(parameterType instanceof LongDescriptor)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_NUMERIC_LITERAL_SUFFIX,
                            mapping.constructorName(),
                            "An int64 suffix factory must accept Long."));
                }
                final var value = signedInteger(literal, appliesSign);
                if (value.compareTo(java.math.BigInteger.valueOf(Long.MIN_VALUE)) < 0
                        || value.compareTo(java.math.BigInteger.valueOf(Long.MAX_VALUE)) > 0) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INTEGER_LITERAL_OUT_OF_RANGE,
                            literal.number(),
                            "Integer literal is outside the suffix factory's Long range."));
                }
                yield new Expr.Literal(value.longValue(), TypeDescriptor.ofLong());
            }
            case FLOAT64 -> {
                if (!(parameterType instanceof FloatDescriptor)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_NUMERIC_LITERAL_SUFFIX,
                            mapping.constructorName(),
                            "A float64 suffix factory must accept Float."));
                }
                final var value = Double.parseDouble(numericSpelling);
                if (!Double.isFinite(value)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INTEGER_LITERAL_OUT_OF_RANGE,
                            literal.number(),
                            "Decimal literal is outside the finite Float range."));
                }
                yield new Expr.Literal(value, TypeDescriptor.ofFloat());
            }
            case EXACT -> {
                final var carrier = TypeDescriptor.ofName(
                        category == LiteralSuffixCategory.INTEGER ? "zeron.numeric.Integer" : "zeron.numeric.Rational");
                if (!carrier.equals(parameterType)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_NUMERIC_LITERAL_SUFFIX,
                            mapping.constructorName(),
                            "An exact suffix factory must accept " + simpleName(carrier.name()) + "."));
                }
                yield exactSuffixArgument(context, literal, category, numericSpelling, mapping.constructorName());
            }
        };

        final var classToken = new Token(
                TokenType.IDENTIFIER,
                imported.ownerName(),
                null,
                literal.number().span());
        final var receiver = new Expr.Variable(classToken, TypeDescriptor.ofInfer());
        final var call = new Expr.MemberCall(
                receiver,
                mapping.constructorName(),
                literal.suffix(),
                List.of(argument),
                List.of(),
                TypeDescriptor.ofInfer());
        final var resultType = MemberInteropResolver.resolveMemberCall(context, call);
        literal.setFactoryCall(call);
        literal.setType(resultType);
        context.recordReference(literal.suffix(), suffix.name(), resultType);
        return resultType;
    }

    /// The shipped declaration vocabulary omitted the input form and let the factory parameter type
    /// select it. That mapping is retained for `integer: ofInt` and `decimal: ofFloat`.
    private static LiteralSuffixInput impliedInput(
            final TypeDescriptor parameterType, final LiteralSuffixCategory category) {
        if (parameterType instanceof StringDescriptor) return LiteralSuffixInput.TEXT;
        if (parameterType instanceof IntDescriptor) return LiteralSuffixInput.INT32;
        if (parameterType instanceof LongDescriptor) return LiteralSuffixInput.INT64;
        if (parameterType instanceof FloatDescriptor) return LiteralSuffixInput.FLOAT64;
        return LiteralSuffixInput.EXACT;
    }

    /// Whether the directly negated suffixed literal has a factory that opted into signed input.
    /// The probe never reports diagnostics; the ordinary resolution path owns them.
    private static boolean suffixAcceptsSignedInput(
            final ResolutionContext context, final Expr.SuffixedLiteral literal) {
        final var imported =
                context.currentImports.literalSuffixes().get(literal.suffix().lexeme());
        if (imported == null) return false;
        final var owner = context.classes.get(imported.ownerName());
        if (owner == null) return false;
        final var suffix = owner.literalSuffixes().stream()
                .filter(candidate -> candidate.name().lexeme().equals(imported.suffixName()))
                .findFirst()
                .orElse(null);
        if (suffix == null) return false;
        final var category = literal.info().kind() == com.maruseron.zeron.scan.SuffixableNumber.Kind.INTEGER
                ? LiteralSuffixCategory.INTEGER
                : LiteralSuffixCategory.DECIMAL;
        return suffix.factories().stream()
                .filter(factory -> factory.category() == category)
                .anyMatch(factory -> new NumericSuffixProvider(
                                NumericSuffixProvider.Origin.CLASS,
                                imported.ownerName(),
                                suffix.name().lexeme(),
                                factory.category(),
                                factory.input(),
                                factory.signed(),
                                factory.constructorName().lexeme())
                        .signed());
    }

    private static java.math.BigInteger signedInteger(final Expr.SuffixedLiteral literal, final boolean appliesSign) {
        final var magnitude = integerValue(literal);
        return appliesSign ? magnitude.negate() : magnitude;
    }

    /// `exact` delivers the public exact carrier rather than a compiler-private value: `Integer` for
    /// integer categories and `Rational` for decimal categories.
    private static Expr exactSuffixArgument(
            final ResolutionContext context,
            final Expr.SuffixedLiteral literal,
            final LiteralSuffixCategory category,
            final String spelling,
            final Token where) {
        final var carrierType = TypeDescriptor.ofName(
                category == LiteralSuffixCategory.INTEGER ? "zeron.numeric.Integer" : "zeron.numeric.Rational");
        final var carrierToken = new Token(
                TokenType.IDENTIFIER, carrierType.name(), null, literal.number().span());
        final var carrierReceiver = new Expr.Variable(carrierToken, TypeDescriptor.ofInfer());
        final var constructorName = new Token(
                TokenType.IDENTIFIER, "fromLiteralText", null, literal.number().span());
        final var call = new Expr.MemberCall(
                carrierReceiver,
                constructorName,
                where,
                List.of(new Expr.Literal(spelling, TypeDescriptor.ofString())),
                List.of(),
                TypeDescriptor.ofInfer());
        MemberInteropResolver.resolveMemberCall(context, call);
        return call;
    }

    private static java.math.BigInteger integerValue(final Expr.SuffixedLiteral literal) {
        var digits = literal.number().lexeme().replace("_", "");
        if (literal.info().radix() != 10) digits = digits.substring(2);
        return new java.math.BigInteger(digits, literal.info().radix());
    }

    /// A block receiver exists only for the duration of its block. A nested lambda that reaches it
    /// as `this` would outlive it, so the reference is reported instead of resolving silently.
    private static boolean capturesScopedBlockReceiver(
            final ResolutionContext context, final FunctionResolutionFrame.ReceiverScope receiverScope) {
        final var blockToken = context.frame.scopedBlockReceiverToken;
        if (blockToken == null || receiverScope.token() != blockToken) return false;
        final var ownReceiver =
                context.frame.callableReceivers.isEmpty() ? null : context.frame.callableReceivers.getLast();
        return ownReceiver != blockToken;
    }

    private static FunctionResolutionFrame.ReceiverScope enclosingReceiverScope(
            final ResolutionContext context, final Token qualifiedThis) {
        final var receiverTypeName =
                qualifiedThis.lexeme().substring(0, qualifiedThis.lexeme().length() - ".this".length());
        final var requestedName = TypeResolver.resolveTypeName(context, receiverTypeName, qualifiedThis);
        for (final var scope : context.frame.receiverScopes) {
            if (Resolver.className(context, scope.type()).equals(requestedName)) return scope;
        }
        return null;
    }

    private static TypeDescriptor resolve(final ResolutionContext context, Expr expr) {
        return switch (expr) {
            case Expr.MemberCall call -> {
                final TypeDescriptor resolved;
                if (call.requiredContractType() != null) {
                    resolved = MemberInteropResolver.resolveOperatorContractCall(
                            context, call, resolve(context, call.receiver), call.requiredContractType());
                } else if (call.witnessDispatched()) {
                    resolved = MemberInteropResolver.resolveWitnessDispatchedCall(
                            context, call, resolve(context, call.receiver));
                } else {
                    resolved = MemberInteropResolver.resolveMemberCall(context, call);
                }
                warnDirectTaskValue(context, call);
                final var descriptor = call.resolvedDescriptor();
                if (descriptor != null) {
                    final var parameters = call.resolvedExtensionMethod() != null
                                    && !descriptor.parameters().isEmpty()
                            ? descriptor
                                    .parameters()
                                    .subList(1, descriptor.parameters().size())
                            : descriptor.parameters();
                    final var callSiteType = descriptor.receiverType() == null
                            ? TypeDescriptor.functionWithEffectsOf(
                                    descriptor.name(),
                                    descriptor.returnType(),
                                    parameters,
                                    descriptor.typeParameters(),
                                    descriptor.raisedEffects())
                            : TypeDescriptor.receiverFunctionOf(
                                    descriptor.name(),
                                    descriptor.receiverType(),
                                    descriptor.returnType(),
                                    parameters,
                                    descriptor.typeParameters(),
                                    descriptor.raisedEffects());
                    context.recordCallSiteFunctionType(call.name, callSiteType);
                }
                if (call.resolvedDescriptor() != null) {
                    RaisedEffectFlow.add(
                            context,
                            new LinkedHashSet<>(call.resolvedDescriptor().raisedEffects()),
                            call.name);
                } else if (call.namespaceCall() != null && call.namespaceCall().genericFunctionType() != null) {
                    RaisedEffectFlow.add(
                            context,
                            new LinkedHashSet<>(
                                    call.namespaceCall().genericFunctionType().raisedEffects()),
                            call.name);
                }
                // Every potentially effectful call invalidates heap observations; a `&T` receiver
                // does not imply exclusive access, so an unseen alias may write the same state.
                context.frame.flowState.invalidateHeapObservations();
                yield resolved;
            }
            case Expr.PropertyAssignment assignment -> {
                context.scopedFlow.rejectStore(
                        assignment.value,
                        assignment.property.name,
                        "field or property '" + assignment.property.name.lexeme() + "'");
                context.affinityFlow.rejectStore(
                        assignment.value,
                        assignment.property.name,
                        "field or property '" + assignment.property.name.lexeme() + "'");
                MutationTracking.markRoot(context, assignment.property.receiver);
                if (assignment.property.safeNavigation()) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_MEMBER_ACCESS,
                            assignment.property.name,
                            "Safe navigation cannot be used for property assignment."));
                }
                MemberInteropResolver.resolveProperty(context, assignment.property);
                if (assignment.property.sumPayloadIndex() >= 0) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                            assignment.property.name,
                            "Sum payloads are immutable."));
                }
                final var javaFieldTarget = assignment.property.javaFieldTarget();
                if (javaFieldTarget != null) {
                    if (javaFieldTarget.descriptor().equals("F")) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.UNSUPPORTED_JAVA_INTEROP_FEATURE,
                                assignment.property.name,
                                "Java float field writes would narrow Zeron Float values."));
                    }
                    if (javaFieldTarget.isStatic()) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                                assignment.property.name,
                                "Static Java field writes are not supported."));
                    }
                    if (javaFieldTarget.isFinal()) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                                assignment.property.name,
                                "Final Java fields are read-only."));
                    }
                    final var receiverType = assignment.property.receiver.getType();
                    if (!(receiverType instanceof ReferenceDescriptor)) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                                assignment.property.name,
                                "Java field assignment requires a mutable reference."));
                    }
                    ensureAssignable(
                            context,
                            assignment.property.getType(),
                            MemberInteropResolver.resolveArgument(
                                    context, assignment.value, assignment.property.getType()),
                            assignment.property.name);
                    invalidateWrittenPath(context, assignment.property);
                    assignment.setType(assignment.property.getType());
                    yield assignment.property.getType();
                }
                if (assignment.property.extensionCall() != null) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                            assignment.property.name,
                            "Extension properties are read-only."));
                }
                final var receiverType = assignment.property.receiver.getType();
                final var ownerName = assignment.property.resolvedOwnerName() == null
                        ? className(context, receiverType)
                        : assignment.property.resolvedOwnerName();
                if (!(receiverType instanceof ReferenceDescriptor)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                            assignment.property.name,
                            "Property assignment requires a mutable reference."));
                }
                final var owner = context.classes.get(ownerName);
                final var propertyDeclaration =
                        MemberInteropResolver.findProperty(context, ownerName, assignment.property.name);
                final TypeDescriptor expectedType;
                if (propertyDeclaration != null) {
                    if (!propertyDeclaration.isMutating()) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                                assignment.property.name,
                                "Property is read-only."));
                    }
                    expectedType = MemberInteropResolver.resolvedPropertyType(
                            context, ownerName, propertyDeclaration, receiverType);
                } else {
                    final var field = MemberInteropResolver.findField(context, ownerName, assignment.property.name);
                    expectedType = owner == null
                            ? field.type()
                            : TypeSubstitution.substitute(
                                    field.type(),
                                    TypeResolver.substitutionsFor(context, owner.typeParameters(), receiverType));
                }
                final var assignedType = MemberInteropResolver.resolveArgument(context, assignment.value, expectedType);
                ensureAssignable(context, expectedType, assignedType, assignment.property.name);
                final var resultType = TypeSubstitution.containsCapture(expectedType) ? assignedType : expectedType;
                invalidateWrittenPath(context, assignment.property);
                assignment.setType(resultType);
                yield resultType;
            }
            case Expr.PropertyCompoundAssignment assignment -> {
                MutationTracking.markRoot(context, assignment.property.receiver);
                MemberInteropResolver.resolveProperty(context, assignment.property);
                if (assignment.property.sumPayloadIndex() >= 0) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                            assignment.property.name,
                            "Sum payloads are immutable."));
                }
                final var javaFieldTarget = assignment.property.javaFieldTarget();
                if (javaFieldTarget != null) {
                    if (javaFieldTarget.descriptor().equals("F")) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.UNSUPPORTED_JAVA_INTEROP_FEATURE,
                                assignment.property.name,
                                "Java float field writes would narrow Zeron Float values."));
                    }
                    if (javaFieldTarget.isStatic() || javaFieldTarget.isFinal()) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                                assignment.property.name,
                                javaFieldTarget.isStatic()
                                        ? "Static Java field writes are not supported."
                                        : "Final Java fields are read-only."));
                    }
                    final var receiverType = assignment.property.receiver.getType();
                    if (!(receiverType instanceof ReferenceDescriptor)) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                                assignment.property.name,
                                "Java field assignment requires a mutable reference."));
                    }
                    final var operation = new Expr.Binary(
                            assignment.property, assignment.operator, assignment.value, TypeDescriptor.ofInfer());
                    final var valueType = resolve(context, operation);
                    assignment.setResolvedOperation(operation);
                    ensureAssignable(context, assignment.property.getType(), valueType, assignment.property.name);
                    invalidateWrittenPath(context, assignment.property);
                    assignment.setType(assignment.property.getType());
                    yield assignment.property.getType();
                }
                if (assignment.property.extensionCall() != null) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                            assignment.property.name,
                            "Extension properties are read-only."));
                }
                final var receiverType = assignment.property.receiver.getType();
                if (!(receiverType instanceof ReferenceDescriptor)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                            assignment.property.name,
                            "Property compound assignment requires a mutable reference."));
                }
                final var ownerName = assignment.property.resolvedOwnerName() == null
                        ? className(context, receiverType)
                        : assignment.property.resolvedOwnerName();
                final var property = MemberInteropResolver.findProperty(context, ownerName, assignment.property.name);
                if (property == null || !property.isMutating()) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                            assignment.property.name,
                            "Compound assignment requires a writable property."));
                }
                final var writeType =
                        MemberInteropResolver.resolvedPropertyType(context, ownerName, property, receiverType);
                if (TypeSubstitution.containsCapture(writeType)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                            assignment.property.name,
                            "Compound assignment is unavailable through a projected generic property."));
                }
                final var operation = new Expr.Binary(
                        assignment.property, assignment.operator, assignment.value, TypeDescriptor.ofInfer());
                final var valueType = resolve(context, operation);
                assignment.setResolvedOperation(operation);
                ensureAssignable(context, assignment.property.getType(), valueType, assignment.property.name);
                invalidateWrittenPath(context, assignment.property);
                assignment.setType(assignment.property.getType());
                yield assignment.property.getType();
            }
            case Expr.Property property -> MemberInteropResolver.resolveProperty(context, property);
            case Expr.ArrayLiteral literal -> {
                if (literal.elements.isEmpty()) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.TYPE_INFERENCE_FAILURE,
                            SYNTHETIC_IDENTIFIER,
                            "Cannot infer an empty array's element type without an expected Array<T> type."));
                }
                final var elementTypes = new ArrayList<TypeDescriptor>();
                var elementType = (TypeDescriptor) null;
                var hasNullElement = false;
                for (final var element : literal.elements) {
                    final var resolvedElement = resolve(context, element);
                    context.affinityFlow.rejectStore(element, SYNTHETIC_IDENTIFIER, "an array literal");
                    elementTypes.add(resolvedElement);
                    if (resolvedElement instanceof NullDescriptor) {
                        hasNullElement = true;
                    } else if (elementType == null) {
                        elementType = resolvedElement;
                    } else if (elementType instanceof NullableDescriptor nullable
                            && nullable.baseType().equals(resolvedElement)) {
                        continue;
                    } else if (resolvedElement instanceof NullableDescriptor nullable
                            && nullable.baseType().equals(elementType)) {
                        elementType = resolvedElement;
                    } else {
                        ensureExact(context, SYNTHETIC_IDENTIFIER, elementType, resolvedElement);
                    }
                }
                if (elementType == null) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.TYPE_INFERENCE_FAILURE,
                            SYNTHETIC_IDENTIFIER,
                            "Cannot infer an array element type from null values."));
                }
                if (hasNullElement) elementType = elementType.toNullable();
                final var operation = IntrinsicResolver.resolveIntrinsic(
                        context, IntrinsicId.ARRAY_LITERAL, List.of(elementType), elementTypes, SYNTHETIC_IDENTIFIER);
                literal.setIntrinsicOperation(operation);
                literal.setType(operation.resultType());
                yield operation.resultType();
            }
            case Expr.Index index -> {
                context.scopedFlow.rejectIndexing(index.array, SYNTHETIC_IDENTIFIER);
                context.affinityFlow.rejectIndexing(index.array, SYNTHETIC_IDENTIFIER);
                final var receiverType = resolve(context, index.array);
                requireNullCheckForTypeParameter(context, index.array, receiverType, SYNTHETIC_IDENTIFIER);
                final var indexType = resolve(context, index.index);
                final var arrayType =
                        receiverType instanceof ReferenceDescriptor reference ? reference.baseType() : receiverType;
                if (!(arrayType instanceof ByteArrayDescriptor) && !(arrayType instanceof ArrayDescriptor)) {
                    final var resultType = resolveIndexedRead(context, index, receiverType, indexType);
                    index.setType(resultType);
                    yield resultType;
                }
                final var id =
                        arrayType instanceof ByteArrayDescriptor ? IntrinsicId.BYTE_ARRAY_READ : IntrinsicId.ARRAY_READ;
                final var typeArguments = arrayType instanceof ArrayDescriptor genericArray
                        ? List.of(genericArray.elementType())
                        : List.<TypeDescriptor>of();
                final var operation = IntrinsicResolver.resolveIntrinsic(
                        context, id, typeArguments, List.of(receiverType, indexType), SYNTHETIC_IDENTIFIER);
                index.setIntrinsicOperation(operation);
                index.setType(operation.resultType());
                yield operation.resultType();
            }
            case Expr.IndexAssignment assignment -> {
                context.scopedFlow.rejectIndexing(assignment.array, SYNTHETIC_IDENTIFIER);
                context.scopedFlow.rejectStore(assignment.value, assignment.operator, "an array slot");
                context.affinityFlow.rejectIndexing(assignment.array, SYNTHETIC_IDENTIFIER);
                context.affinityFlow.rejectStore(assignment.value, assignment.operator, "an array slot");
                MutationTracking.markRoot(context, assignment.array);
                final var receiverType = resolve(context, assignment.array);
                MemberInteropResolver.ensureMutationThroughThisFieldAllowed(
                        context, assignment.array, SYNTHETIC_IDENTIFIER);
                final var capabilityReceiver = !(receiverType instanceof ReferenceDescriptor reference)
                        || !(reference.baseType() instanceof ArrayDescriptor
                                || reference.baseType() instanceof ByteArrayDescriptor);
                if (capabilityReceiver) {
                    // Indexed assignment mutates the receiver, so the existing mutable-receiver rule
                    // applies before the capability lookup runs.
                    if (!(receiverType instanceof ReferenceDescriptor)) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                                assignment.operator,
                                "Indexed assignment requires a mutable reference to the receiver."));
                    }
                    final var keyType = resolve(context, assignment.index);
                    final var storedType = resolve(context, assignment.value);
                    final var resultType = resolveIndexedWrite(context, assignment, receiverType, keyType, storedType);
                    assignment.setType(resultType);
                    yield resultType;
                }
                final var reference = (ReferenceDescriptor) receiverType;
                final var indexType = resolve(context, assignment.index);
                final var valueType = resolve(context, assignment.value);
                final var arrayType = reference.baseType();
                final var id = arrayType instanceof ByteArrayDescriptor
                        ? IntrinsicId.BYTE_ARRAY_WRITE
                        : IntrinsicId.ARRAY_WRITE;
                final var typeArguments = arrayType instanceof ArrayDescriptor genericArray
                        ? List.of(genericArray.elementType())
                        : List.<TypeDescriptor>of();
                final var operation = IntrinsicResolver.resolveIntrinsic(
                        context, id, typeArguments, List.of(receiverType, indexType, valueType), SYNTHETIC_IDENTIFIER);
                assignment.setIntrinsicOperation(operation);
                final var resultType = operation.parameterTypes().get(2);
                assignment.setType(resultType);
                yield resultType;
            }
            case Expr.Assignment assignment -> {
                context.scopedFlow.rejectStore(
                        assignment.value, assignment.name, "binding '" + assignment.name.lexeme() + "'");
                context.mutableUses.add(assignment.name);
                final var symbolName = context.symbols.containsSymbol(assignment.name)
                        ? assignment.name
                        : MemberInteropResolver.resolveTopLevelValueSymbol(context, assignment.name);
                if (symbolName == null) {
                    final var implicitPropertyType = resolveImplicitPropertyAssignment(context, assignment);
                    if (implicitPropertyType != null) {
                        assignment.setType(implicitPropertyType);
                        yield implicitPropertyType;
                    }
                    if (context.frame.dataInitializerOwner != null) {
                        final var field = context.frame.dataInitializerOwner.fields().stream()
                                .filter(candidate -> candidate.name().lexeme().equals(assignment.name.lexeme()))
                                .findFirst()
                                .orElse(null);
                        if (field != null) {
                            final var writable =
                                    context.frame.dataInitializerWritableFields.get(assignment.name.lexeme());
                            if (writable == null) {
                                context.diagnostics.abort(
                                        new ResolutionError(
                                                DiagnosticCatalog.INVALID_INITIALIZER,
                                                assignment.name,
                                                "An initializer block may assign only an auxiliary field without a direct initializer."));
                            }
                            final var expectedType = field.type();
                            final var resolvedType =
                                    MemberInteropResolver.resolveArgument(context, assignment.value, expectedType);
                            ensureAssignable(context, expectedType, resolvedType, assignment.name);
                            assignment.setDataFieldTarget(
                                    context.frame.dataInitializerOwner.name().lexeme(), expectedType);
                            context.frame.flowState.recordWrite(field.name());
                            assignment.setType(expectedType);
                            yield expectedType;
                        }
                    }
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.NAME_NOT_FOUND,
                            assignment.name,
                            "Unknown value '" + assignment.name.lexeme() + "'."));
                    yield TypeDescriptor.ofInfer();
                }
                assignment.setResolvedSymbolToken(symbolName);
                final var binding = context.symbols.getSymbol(symbolName);
                if (!binding.mutability().isReassignable()) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                            assignment.name,
                            "Cannot reassign immutable binding '" + assignment.name.lexeme() + "'."));
                }
                context.reassignedBindings.add(binding.name());
                context.reassignedBindingNames.add(binding.name().lexeme());
                context.recordReference(assignment.name, binding.name(), binding.type());
                final var expectedType = binding.type();
                final var resolvedType = MemberInteropResolver.resolveArgument(context, assignment.value, expectedType);
                if (context.containsEscapingOpeningBinder(resolvedType) && !context.isOpeningLocal(symbolName)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_OPENING_PATTERN,
                            assignment.name,
                            "A type bound to an opening pattern escapes its branch through this assignment."));
                }
                ensureAssignable(context, expectedType, resolvedType, assignment.name);

                if (context.frame.flowState.isReachable()) {
                    context.frame.flowState.remove(binding.name());
                    if (RangeLoopFacts.isIntRange(expectedType)) {
                        RangeLoopFacts.recordMetadataFacts(context, binding.name(), assignment.value);
                    }
                    if (context.frame.resolvingPattern
                            && context.frame.patternOutputNames.contains(
                                    binding.name().lexeme())) {
                        context.frame.flowState.recordWrite(binding.name());
                    }
                    for (final var writeScope : context.frame.flowWriteScopes) writeScope.add(binding.name());
                }
                context.symbols.define(symbolName);
                assignment.setType(expectedType);
                yield expectedType;
            }
            case Expr.CoalesceAssignment assignment -> resolveCoalesceAssignment(context, assignment);
            case Expr.Binary binary -> {
                if (binary.operator.type() == TokenType.EQUAL_EQUAL_EQUAL) {
                    final var leftType = resolve(context, binary.left);
                    final var rightType = resolve(context, binary.right);
                    final var leftIsNull = leftType instanceof NullDescriptor;
                    final var rightIsNull = rightType instanceof NullDescriptor;
                    if (leftIsNull && rightIsNull
                            || leftIsNull && !isIdentityComparable(context, rightType)
                            || rightIsNull && !isIdentityComparable(context, leftType)) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INVALID_OPERATOR_CAST_OR_TYPE_TEST,
                                binary.operator,
                                "'===' requires reference-valued operands; nullable primitives and Unit "
                                        + "are not supported."));
                    }
                    if (!leftIsNull && !rightIsNull) {
                        if (!isIdentityComparable(context, leftType) || !isIdentityComparable(context, rightType)) {
                            context.diagnostics.abort(new ResolutionError(
                                    DiagnosticCatalog.INVALID_OPERATOR_CAST_OR_TYPE_TEST,
                                    binary.operator,
                                    "'===' requires reference-valued operands; nullable primitives and Unit "
                                            + "are not supported."));
                        }
                        final var leftView = identityViewType(context, leftType);
                        final var rightView = identityViewType(context, rightType);
                        if (!context.typeCompatibility.canAssign(leftView, rightView)
                                && !context.typeCompatibility.canAssign(rightView, leftView)) {
                            context.diagnostics.abort(new ResolutionError(
                                    DiagnosticCatalog.INVALID_OPERATOR_CAST_OR_TYPE_TEST,
                                    binary.operator,
                                    "'===' operands must have compatible reference types."));
                        }
                    }
                    binary.setType(TypeDescriptor.ofBoolean());
                    yield TypeDescriptor.ofBoolean();
                }
                if ((binary.operator.type() == TokenType.EQUAL_EQUAL || binary.operator.type() == TokenType.BANG_EQUAL)
                        && (isNullLiteral(context, binary.left) || isNullLiteral(context, binary.right))) {
                    final var leftType = resolve(context, binary.left);
                    final var rightType = resolve(context, binary.right);
                    final var comparedType = isNullLiteral(context, binary.left) ? rightType : leftType;
                    if (!isNullLiteral(context, binary.left) && !isNullLiteral(context, binary.right)
                            || isPrimitive(context, comparedType) && !comparedType.isNullable()) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.NULLABLE_VALUE_REQUIRES_HANDLING,
                                binary.operator,
                                "Null comparisons require a nullable or reference value."));
                    }
                    binary.setType(TypeDescriptor.ofBoolean());
                    yield TypeDescriptor.ofBoolean();
                }
                // Binary operands are read positions, so a newtype participates through its
                // carrier: `tableId == "users"` and numeric or string operations on a newtype
                // use the representation type.
                var leftType = NewtypeRepresentations.resolveRead(resolve(context, binary.left));
                if (binary.operator.type() == TokenType.PLUS && leftType instanceof StringDescriptor) {
                    final var rightType = resolve(context, binary.right);
                    final var refinedRightType =
                            LambdaResolver.refineInferredType(context, binary.right, rightType, leftType);
                    final var stringType = resolveStringConcatenation(context, binary, refinedRightType);
                    binary.setType(stringType);
                    yield stringType;
                }
                if (isNumericOperator(binary.operator.type())
                        && !isBuiltInArithmeticType(leftType)
                        && !(leftType instanceof InferDescriptor)) {
                    if (TypeSubstitution.containsTypeParameter(leftType) && binary.right instanceof Expr.Literal) {
                        resolveExpectedExpression(context, binary.right, leftType);
                    }
                    // Each operator selects its own capability, so a type can support addition
                    // without division and `/` never falls back to a silently rounding member.
                    final var contractName = switch (binary.operator.type()) {
                        case PLUS -> "zeron.lang.Additive";
                        case MINUS -> "zeron.lang.Subtractive";
                        case STAR -> "zeron.lang.Multiplicative";
                        case SLASH -> "zeron.lang.Divisible";
                        default -> throw new IllegalArgumentException("Unsupported numeric operator.");
                    };
                    final var methodName = switch (binary.operator.type()) {
                        case PLUS -> "add";
                        case MINUS -> "subtract";
                        case STAR -> "multiply";
                        case SLASH -> "divide";
                        default -> throw new IllegalArgumentException("Unsupported numeric operator.");
                    };
                    final var resultType = resolveNumericOperator(
                            context,
                            binary.left,
                            leftType,
                            contractName,
                            methodName,
                            List.of(binary.right),
                            binary.operator);
                    final var call = (Expr.MemberCall) resultType.call();
                    ensureExact(context, binary.operator, leftType, binary.right.getType());
                    binary.setOperatorCall(call);
                    binary.setType(resultType.type());
                    yield resultType.type();
                }
                var rightType = NewtypeRepresentations.resolveRead(resolve(context, binary.right));
                final var refinedLeftType =
                        LambdaResolver.refineInferredType(context, binary.left, leftType, rightType);
                final var refinedRightType =
                        LambdaResolver.refineInferredType(context, binary.right, rightType, leftType);
                context.diagnostics.debug(() -> "resolving binary   " + refinedLeftType + " " + binary.operator.lexeme()
                        + " " + refinedRightType);
                final var equalityOperator = binary.operator.type() == TokenType.EQUAL_EQUAL
                        || binary.operator.type() == TokenType.BANG_EQUAL;
                if (!equalityOperator) {
                    final var nullableOperandType = isNullableOperandType(refinedLeftType)
                            ? refinedLeftType
                            : isNullableOperandType(refinedRightType) ? refinedRightType : null;
                    if (nullableOperandType != null) {
                        requireNullCheckForTypeParameter(
                                context,
                                nullableOperandType == refinedLeftType ? binary.left : binary.right,
                                nullableOperandType,
                                binary.operator);
                    }
                }
                if (!equalityOperator
                        && !isRelationalOperator(binary.operator.type())
                        && (TypeSubstitution.containsTypeParameter(refinedLeftType)
                                || TypeSubstitution.containsTypeParameter(refinedRightType))) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_OPERATOR_CAST_OR_TYPE_TEST,
                            binary.operator,
                            "Operators on generic type parameters require constraints, which are not supported."));
                }
                if ((!equalityOperator && (refinedLeftType.isNullable() || refinedRightType.isNullable()))
                        || refinedLeftType instanceof NullDescriptor
                        || refinedRightType instanceof NullDescriptor) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.NULLABLE_VALUE_REQUIRES_HANDLING,
                            binary.operator,
                            "Nullable operands require a null check before using this operator."));
                }
                final var shiftOperator = binary.operator.type() == TokenType.SHIFT_LEFT
                        || binary.operator.type() == TokenType.SHIFT_RIGHT
                        || binary.operator.type() == TokenType.UNSIGNED_SHIFT_RIGHT;
                if (shiftOperator && refinedLeftType instanceof LongDescriptor) {
                    Resolver.ensureAssignable(context, TypeDescriptor.ofInt(), refinedRightType, binary.operator);
                } else {
                    // Equality compares read values, so a reference-returning expression such as a
                    // sum case constructor is compared through the value it refers to.
                    final var exactLeftType = equalityOperator ? operatorTargetType(refinedLeftType) : refinedLeftType;
                    final var exactRightType =
                            equalityOperator ? operatorTargetType(refinedRightType) : refinedRightType;
                    ensureExact(context, binary.operator, exactLeftType, exactRightType);
                }
                if (equalityOperator) {
                    context.scopedFlow.checkSameOriginContainerComparison(binary.left, binary.right, binary.operator);
                    resolveEquality(context, binary, refinedLeftType);
                    binary.setType(TypeDescriptor.ofBoolean());
                    yield TypeDescriptor.ofBoolean();
                }
                if (isRelationalOperator(binary.operator.type())) {
                    if (refinedLeftType.isNullable()
                            || refinedRightType.isNullable()
                            || refinedLeftType instanceof NullDescriptor
                            || refinedRightType instanceof NullDescriptor) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.NULLABLE_VALUE_REQUIRES_HANDLING,
                                binary.operator,
                                "Nullable operands require a null check before using this operator."));
                    }
                    ensureExact(context, binary.operator, refinedLeftType, refinedRightType);
                    if (!(refinedLeftType instanceof IntDescriptor)
                            && !(refinedLeftType instanceof LongDescriptor)
                            && !(refinedLeftType instanceof FloatDescriptor)) {
                        resolveComparableComparison(context, binary, refinedLeftType);
                    }
                    binary.setType(TypeDescriptor.ofBoolean());
                    yield TypeDescriptor.ofBoolean();
                }
                if (!(refinedLeftType instanceof InferDescriptor) && !(refinedRightType instanceof InferDescriptor)) {
                    final var validOperands = switch (binary.operator.type()) {
                        case PLUS ->
                            refinedLeftType instanceof IntDescriptor
                                    || refinedLeftType instanceof LongDescriptor
                                    || refinedLeftType instanceof FloatDescriptor
                                    || refinedLeftType instanceof StringDescriptor;
                        case MINUS, STAR, SLASH, PERCENT ->
                            refinedLeftType instanceof IntDescriptor
                                    || refinedLeftType instanceof LongDescriptor
                                    || refinedLeftType instanceof FloatDescriptor;
                        case AMPERSAND, PIPE, CARET, SHIFT_LEFT, SHIFT_RIGHT, UNSIGNED_SHIFT_RIGHT ->
                            refinedLeftType instanceof IntDescriptor || refinedLeftType instanceof LongDescriptor;
                        default -> false;
                    };
                    if (!validOperands) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INVALID_OPERATOR_CAST_OR_TYPE_TEST,
                                binary.operator,
                                switch (binary.operator.type()) {
                                    case AMPERSAND, PIPE, CARET, SHIFT_LEFT, SHIFT_RIGHT, UNSIGNED_SHIFT_RIGHT ->
                                        "Bitwise operators require Int or Long operands.";
                                    default ->
                                        "Arithmetic operators require numeric operands, except String concatenation with '+'.";
                                }));
                    }
                }
                final var resolvedType = refinedLeftType.orElse(refinedRightType);

                binary.setType(resolvedType);
                yield resolvedType;
            }
            case Expr.Call call -> {
                final var resolved = resolveCallWithExpected(context, call, null);
                if (!PredicateResolver.isCheckedPredicate(context, call.resolvedFunctionDeclaration())) {
                    context.frame.flowState.invalidateHeapObservations();
                }
                yield resolved;
            }
            case Expr.Invoke invoke -> {
                final var resolved = context.callResolver.resolve(invoke);
                RaisedEffectFlow.add(
                        context,
                        new LinkedHashSet<>(
                                invoke.specializedFunctionType() != null
                                        ? invoke.specializedFunctionType().raisedEffects()
                                        : invoke.genericFunctionType() != null
                                                ? invoke.genericFunctionType().raisedEffects()
                                                : invoke.resolvedDescriptor() == null
                                                        ? List.of()
                                                        : invoke.resolvedDescriptor()
                                                                .raisedEffects()),
                        invoke.paren);
                invoke.setType(resolved);
                // A call through a function value may write heap state captured by the value.
                context.frame.flowState.invalidateHeapObservations();
                yield resolved;
            }
            case Expr.Grouping grouping -> {
                final var resolvedType = resolve(context, grouping.expression);
                grouping.setType(resolvedType);
                yield resolvedType;
            }
            case Expr.Spread spread -> resolve(context, spread.expression);
            case Expr.ValueBlock block -> {
                context.symbols.beginScope();
                try {
                    context.statementResolver.resolveStatements(block.statements);
                    final var resolvedType = resolve(context, block.value);
                    block.setType(resolvedType);
                    yield resolvedType;
                } finally {
                    context.symbols.endScope();
                }
            }
            case Expr.If iff -> {
                yield resolveIfExpression(context, iff, null);
            }
            case Expr.Pipe pipe -> resolvePipe(context, pipe);
            case Expr.Pipeline pipeline -> resolvePipeline(context, pipeline);
            case Expr.Do doExpression -> resolveDo(context, doExpression);
            case Expr.Match match -> resolveMatch(context, match);
            case Expr.SumCaseTest test -> resolveSumCaseTest(context, test);
            case Expr.Raise perform -> {
                // The payload is checked before the effect expression is typed so a scoped payload
                // is reported as an escape rather than as an ordinary argument mismatch.
                context.scopedFlow.rejectRaisedPayload(perform);
                context.affinityFlow.rejectRaisedPayload(perform);
                final var effectType = resolve(context, perform.effect);
                final var nominalType =
                        effectType instanceof ReferenceDescriptor reference ? reference.baseType() : effectType;
                TypeResolver.requireEffectType(context, nominalType, perform.keyword);
                if ("dispose".equals(context.frame.currentMethodName)
                        && nominalType instanceof NominalDescriptor nominal
                        && nominal.name().equals("zeron.concurrent.Await")) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_EFFECT_HANDLER_FORM,
                            perform.keyword,
                            "A dispose implementation cannot perform Await; cleanup must not block "
                                    + "or suspend. Move the wait outside cleanup."));
                }
                RaisedEffectFlow.add(context, nominalType, perform.keyword);
                final var responseType = EffectResponses.responseOf(context, nominalType);
                perform.setType(responseType);
                yield responseType;
            }
            case Expr.Handle handle -> resolveHandle(context, handle);
            case Expr.HandlerLiteral handler -> resolveHandlerLiteral(context, handler);
            case Expr.ModelLiteral model -> resolveModelLiteral(context, model);
            case Expr.HandlerDispatch dispatch -> dispatch.getType();
            case Expr.Coalesce coalesce -> {
                final var leftType = resolve(context, coalesce.left);
                final var afterLeft = context.frame.flowState.copy();
                if (!(leftType instanceof NullableDescriptor) && !(leftType instanceof NullDescriptor)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.NULLABLE_VALUE_REQUIRES_HANDLING,
                            coalesce.operator,
                            "The left operand of '??' must be nullable."));
                }

                final var nonNullType = leftType instanceof NullableDescriptor nullable
                        ? nullable.baseType()
                        : TypeDescriptor.ofInfer();
                coalesce.setLeftNonNullType(nonNullType);
                final var nonNullFlow = leftType instanceof NullDescriptor ? FlowState.unreachable() : afterLeft.copy();
                final var nullFlow = afterLeft.copy();
                if (!(leftType instanceof NullDescriptor)) {
                    final var variable = directVariable(context, coalesce.left);
                    if (variable != null && isRefinable(context, variable.name)) {
                        final var binding = context.symbols.getSymbol(variable.name);
                        final var existingFact = afterLeft.get(binding.name());
                        final var nonNullFact = existingFact == null
                                ? nonNullFact(context, binding.type())
                                : new FlowFact(false, existingFact.nonNullAlternatives());
                        nonNullFlow.put(binding.name(), nonNullFact);
                        nullFlow.put(binding.name(), new FlowFact(true, Set.of()));
                    }
                }

                context.frame.flowState = nullFlow;
                final var fallbackType = resolve(context, coalesce.right);
                final var fallbackFlow = context.frame.flowState.copy();
                final TypeDescriptor resultType;
                if (leftType instanceof NullDescriptor) {
                    if (fallbackType instanceof NullDescriptor) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.TYPE_INFERENCE_FAILURE,
                                coalesce.operator,
                                "The result type of 'null ?? null' cannot be inferred."));
                    }
                    resultType = fallbackType;
                } else {
                    resultType = ensureCommonParent(context, coalesce.operator, nonNullType, fallbackType);
                }

                context.frame.flowState = FlowState.join(nonNullFlow, fallbackFlow);
                coalesce.setType(resultType);
                yield resultType;
            }
            case Expr.Unsafe unsafe -> {
                context.frame.unsafeDepth++;
                try {
                    final var type = resolve(context, unsafe.expression);
                    unsafe.setType(type);
                    yield type;
                } finally {
                    context.frame.unsafeDepth--;
                }
            }
            // suggested type for lambdas will always be inferred,
            // but they need to be structurally inferred. we can extract
            // arity from the parameter count and infer a return type from
            // the body.
            case Expr.Lambda lambda -> {
                context.trackLambda(lambda);
                ensureImmutableCaptures(context, lambda);
                final var resolvedType = LambdaResolver.inferLambdaType(context, lambda);
                lambda.setType(resolvedType);
                yield resolvedType;
            }
            case Expr.PropertyReference reference -> PropertyReferenceResolver.resolve(context, reference, null);
            case Expr.PropertyIdReference identity -> identity.getType();
            case Expr.AnonymousObject object -> resolveAnonymousObject(context, object);
            case Expr.Literal literal -> resolveLiteral(context, literal);
            case Expr.SuffixedLiteral literal -> resolveSuffixedLiteral(context, literal);
            case Expr.TypeTest test -> {
                yield resolveTypeTest(context, test);
            }
            case Expr.Cast cast -> {
                final var sourceType = resolve(context, cast.value);
                if (containsWitnessIndexedApplication(cast.targetType)) {
                    TypeResolver.validateType(context, cast.targetType, cast.operator);
                    context.diagnostics.abort(
                            new ResolutionError(
                                    DiagnosticCatalog.INVALID_OPERATOR_CAST_OR_TYPE_TEST,
                                    cast.operator,
                                    "A runtime type test cannot distinguish witness indexes; test the erased nominal type instead."));
                }
                final var testTarget = safeCastTestTarget(cast);
                validateRuntimeTestTarget(context, testTarget, sourceType, cast.operator, cast.safe);
                if (!context.typeCompatibility.canTypeTest(sourceType, testTarget)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_OPERATOR_CAST_OR_TYPE_TEST,
                            cast.operator,
                            "Cast is impossible between " + sourceType + " and " + testTarget + "."));
                }
                if (!cast.safe && (sourceType.isNullable() || sourceType instanceof NullDescriptor)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.NULLABLE_VALUE_REQUIRES_HANDLING,
                            cast.operator,
                            "A checked cast from a nullable value requires a non-null flow proof."));
                }
                final var resultType = cast.safe ? cast.targetType.toNullable() : cast.targetType;
                cast.setType(resultType);
                yield resultType;
            }
            case Expr.Logical logical -> {
                final var incoming = context.frame.flowState.copy();
                final Set<Token> writes = Collections.newSetFromMap(new IdentityHashMap<>());
                context.frame.flowWriteScopes.push(writes);
                try {
                    resolveCondition(context, logical, incoming, logical.operator);
                } finally {
                    context.frame.flowWriteScopes.pop();
                }
                context.frame.flowState = incoming;
                for (final var written : writes) context.frame.flowState.remove(written);
                logical.setType(TypeDescriptor.ofBoolean());
                yield TypeDescriptor.ofBoolean();
            }
            case Expr.Unary unary -> {
                if (unary.operator.type() == TokenType.MINUS) {
                    // A directly adjacent prefix minus participates in a signed suffix factory.
                    if (unary.right instanceof Expr.SuffixedLiteral suffixed
                            && adjacentTo(unary.operator, suffixed.number())
                            && suffixAcceptsSignedInput(context, suffixed)) {
                        final var resultType = resolveSuffixedLiteral(context, suffixed, true);
                        unary.setType(resultType);
                        unary.markSignFolded();
                        yield resultType;
                    }
                    final var folded = resolveDirectlyNegatedInteger(context, unary, null);
                    if (folded != null) yield folded;
                }
                final var operandType = resolve(context, unary.right);
                if (unary.operator.type() == TokenType.BANG_BANG) {
                    if (operandType instanceof NullableDescriptor nullable) {
                        unary.setType(nullable.baseType());
                        yield nullable.baseType();
                    }
                    if (operandType.isNullableTypeParameter()) {
                        final var nonNull = ((TypeParameterDescriptor) operandType).asNonNull();
                        unary.setType(nonNull);
                        yield nonNull;
                    }
                    if (operandType instanceof NullDescriptor) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.NULLABLE_VALUE_REQUIRES_HANDLING,
                                unary.operator,
                                "'!!' requires a nullable value."));
                    }
                    unary.setType(operandType);
                    yield operandType;
                }
                if (unary.operator.type() == TokenType.MINUS && !isBuiltInArithmeticType(operandType)) {
                    final var resultType = resolveNumericOperator(
                            context,
                            unary.right,
                            operandType,
                            "zeron.lang.Negatable",
                            "negate",
                            List.of(),
                            unary.operator);
                    unary.setOperatorCall((Expr.MemberCall) resultType.call());
                    unary.setType(resultType.type());
                    yield resultType.type();
                }
                requireNullCheckForTypeParameter(context, unary.right, operandType, unary.operator);
                if (TypeSubstitution.containsTypeParameter(operandType)) {
                    context.diagnostics.abort(
                            new ResolutionError(
                                    DiagnosticCatalog.INVALID_OPERATOR_CAST_OR_TYPE_TEST,
                                    unary.operator,
                                    "Unary operators on generic type parameters require constraints, which are not supported."));
                }
                if (unary.operator.type() == TokenType.NOT) {
                    ensureBoolean(context, operandType, unary.operator);
                    unary.setType(TypeDescriptor.ofBoolean());
                    yield TypeDescriptor.ofBoolean();
                }
                if (unary.operator.type() == TokenType.TILDE) {
                    if (!(operandType instanceof IntDescriptor) && !(operandType instanceof LongDescriptor)) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INVALID_OPERATOR_CAST_OR_TYPE_TEST,
                                unary.operator,
                                "Bitwise complement requires an Int or Long operand."));
                    }
                    unary.setType(operandType);
                    yield operandType;
                }
                if (unary.operator.type() != TokenType.MINUS && unary.operator.type() != TokenType.PLUS) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_OPERATOR_CAST_OR_TYPE_TEST,
                            unary.operator,
                            "The 'typeof' operator is not implemented."));
                }
                if (operandType instanceof IntDescriptor
                        || operandType instanceof LongDescriptor
                        || operandType instanceof FloatDescriptor) {
                    unary.setType(operandType);
                    yield operandType;
                }
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_OPERATOR_CAST_OR_TYPE_TEST,
                        unary.operator,
                        "Unary '+' and '-' require a non-null Int, Long, or Float operand."));
                yield TypeDescriptor.ofInfer();
            }
            case Expr.Variable variable -> {
                context.affinityFlow.reference(variable);
                if (variable.name.type() == TokenType.THIS) {
                    final var receiverScope = variable.name.lexeme().equals("this")
                            ? context.frame.receiverScopes.peek()
                            : enclosingReceiverScope(context, variable.name);
                    if (receiverScope != null) {
                        if (capturesScopedBlockReceiver(context, receiverScope)) {
                            context.diagnostics.abort(new ResolutionError(
                                    DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                                    variable.name,
                                    "A scoped block receiver cannot be captured by a nested lambda. "
                                            + "Pass it as a 'scoped' parameter instead."));
                        }
                        variable.setResolvedSymbolToken(receiverScope.token());
                        variable.setType(receiverScope.type());
                        context.recordReference(variable.name, receiverScope.token(), receiverScope.type());
                        yield receiverScope.type();
                    }
                    if (!variable.name.lexeme().equals("this")) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.NAME_NOT_FOUND,
                                variable.name,
                                "No enclosing receiver matches '"
                                        + variable.name
                                                .lexeme()
                                                .substring(
                                                        0,
                                                        variable.name.lexeme().length() - ".this".length())
                                        + "'."));
                    }
                }
                if (variable.getType() instanceof TypeParameterDescriptor parameter) {
                    yield context.activeTypeSubstitutions.getOrDefault(parameter, parameter);
                }
                if (variable.resolvedFunctionName() != null) {
                    final var resolvedType = variable.specializedFunctionType();
                    context.recordReference(
                            variable.name,
                            functionDeclarationToken(context, variable.resolvedFunctionName()),
                            resolvedType);
                    yield resolvedType;
                }
                if (!variable.explicitFunctionTypeArguments.isEmpty()) {
                    final var resolvedType = LambdaResolver.resolveFunctionReference(context, variable, null);
                    if (variable.resolvedFunctionName() != null) {
                        context.recordReference(
                                variable.name,
                                functionDeclarationToken(context, variable.resolvedFunctionName()),
                                resolvedType);
                    }
                    yield resolvedType;
                }
                final var name = variable.name;
                if (context.frame.initializerVisibleFields != null && name.type() != TokenType.THIS) {
                    final var fieldType = MemberInteropResolver.resolveImplicitFieldRead(context, variable);
                    if (fieldType == null) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INVALID_INITIALIZER,
                                name,
                                "A field initializer may read only fields declared earlier."));
                    }
                    yield fieldType;
                }
                final var valueSymbol = MemberInteropResolver.resolveTopLevelValueSymbol(context, name);
                final var resolvedSymbol = context.symbols.containsSymbol(name) ? name : valueSymbol;
                if (resolvedSymbol == null) {
                    final var functionName = MemberInteropResolver.resolveFunctionName(context, name.lexeme(), name);
                    if (functionName != null) {
                        final var functionToken = context.functionSymbolTokens.get(functionName);
                        final var functionType = (FunctionDescriptor)
                                context.symbols.getFunction(functionToken).type();
                        if (functionType.isGeneric()) {
                            context.diagnostics.abort(
                                    new ResolutionError(
                                            DiagnosticCatalog.GENERIC_INFERENCE_FAILURE,
                                            name,
                                            "A generic function value needs explicit type arguments or an expected function type."));
                        }
                        final var resolvedType = LambdaResolver.resolveFunctionReference(context, variable, null);
                        context.recordReference(name, functionToken, resolvedType);
                        yield resolvedType;
                    }
                    final var implicitFieldType = MemberInteropResolver.resolveImplicitFieldRead(context, variable);
                    if (implicitFieldType != null) yield implicitFieldType;
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.NAME_NOT_FOUND, name, "Unknown symbol: '" + name.lexeme() + "'."));
                    yield TypeDescriptor.ofInfer();
                }
                context.diagnostics.debug(() -> "resolving variable lookup   " + name.lexeme());
                if (!context.symbols.getSymbol(resolvedSymbol).isInit()
                        && context.symbols.getSymbol(resolvedSymbol).lvt() != SymbolTable.GLOBAL) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_INITIALIZER,
                            name,
                            "Can't read local variable in its own initializer."));
                }

                final var binding = context.symbols.getSymbol(resolvedSymbol);
                final var resolvedType = effectiveType(context, binding);
                context.recordReference(name, binding.name(), resolvedType);
                if (context.symbols.declarationOf(binding) instanceof Stmt.Var value) {
                    variable.setResolvedValue(resolvedSymbol, value);
                }
                variable.setType(resolvedType);
                context.diagnostics.debug(() -> " -> " + resolvedType);
                yield resolvedType;
            }
        };
    }

    /// Resolves a call through its contextual overload and records the same raised effects as an
    /// ordinary expression call. Contextual callers must not bypass effect accounting.
    static TypeDescriptor resolveCallWithExpected(
            final ResolutionContext context, final Expr.Call call, final TypeDescriptor expectedType) {
        final var resolved = expectedType == null
                ? context.callResolver.resolve(call)
                : context.callResolver.resolve(call, expectedType);
        if (call.genericFunctionType() != null) {
            final var specialized = call.specializedFunctionType();
            RaisedEffectFlow.add(
                    context,
                    new LinkedHashSet<>(
                            specialized == null
                                    ? call.genericFunctionType().raisedEffects()
                                    : specialized.raisedEffects()),
                    call.callee);
        }
        if (call.implicitMemberCall() != null && call.implicitMemberCall().resolvedDescriptor() != null) {
            RaisedEffectFlow.add(
                    context,
                    new LinkedHashSet<>(
                            call.implicitMemberCall().resolvedDescriptor().raisedEffects()),
                    call.callee);
        }
        return resolved;
    }

    private static TypeDescriptor resolveAnonymousObject(
            final ResolutionContext context, final Expr.AnonymousObject object) {
        if (object.generatedClassName() == null) {
            final var declaration = object.declaration();
            for (final var contract : object.contracts()) {
                contract.resolveName(
                        TypeResolver.resolveTypeName(context, contract.name().lexeme(), contract.name()));
            }
            final var captureValidator = new LambdaCaptureValidator(context, "an anonymous object");
            final var captures = captureValidator.validateAnonymousObject(declaration);
            object.initializers().forEach(captureValidator::validateAnonymousInitializer);

            final var fields = new ArrayList<>(declaration.fields());
            final var captureArguments = new ArrayList<Expr>();
            for (final var capture : captures) {
                final var binding = context.symbols.getSymbol(capture);
                final var captureFieldName = Stmt.anonymousCaptureFieldName(capture.lexeme());
                final var captureField = new Token(TokenType.IDENTIFIER, captureFieldName, null, capture.span());
                fields.add(new Stmt.Field(captureField, binding.type()));
                captureArguments.add(new Expr.Variable(capture, TypeDescriptor.ofInfer()));
            }

            final var explicitFieldCount = declaration.fields().size();
            final var propertyArgumentCount = (int) declaration.properties().stream()
                    .filter(Stmt.Property::canonicalConstructorParameter)
                    .count();
            final var constructorArguments = new ArrayList<Expr>();
            constructorArguments.addAll(object.initializers().subList(0, explicitFieldCount));
            constructorArguments.addAll(captureArguments);
            constructorArguments.addAll(
                    object.initializers().subList(explicitFieldCount, explicitFieldCount + propertyArgumentCount));

            final var simpleName = declaration.name().lexeme();
            final var namespaceName = context.currentNamespaceName;
            final var generatedName = context.packageName.isEmpty()
                    ? namespaceName == null || namespaceName.isEmpty() ? simpleName : namespaceName + "." + simpleName
                    : namespaceName == null || namespaceName.isEmpty()
                            ? context.packageName + "." + simpleName
                            : NamespaceMembers.qualifiedName(context.packageName, namespaceName, simpleName);
            final var name = new Token(
                    TokenType.IDENTIFIER, generatedName, null, object.keyword().span());
            final var generatedDeclaration = new Stmt.ClassDecl(
                    name,
                    declaration.typeParameters(),
                    object.contracts(),
                    fields,
                    declaration.properties(),
                    declaration.constructor(),
                    declaration.namedConstructors(),
                    declaration.methods(),
                    declaration.patterns(),
                    false,
                    false,
                    declaration.derivedContracts(),
                    declaration.storedStateOrder());
            object.setDeclaration(generatedDeclaration);
            object.setInitializers(constructorArguments);
            object.setGeneratedClassName(generatedName);
            context.types.add(generatedName);
            context.classes.put(generatedName, generatedDeclaration);
            context.typePackages.put(generatedName, context.packageName);
            context.declarationPackages.put(generatedName, context.packageName);
            context.sourcePathsByToken.put(name, context.currentSourcePath);
        }

        if (!object.declarationResolved()) {
            final var enclosingUnsafeDepth = context.frame.unsafeDepth;
            context.frame.unsafeDepth = 0;
            try {
                DeclarationResolver.resolveClass(context, object.declaration());
            } finally {
                context.frame.unsafeDepth = enclosingUnsafeDepth;
            }
            object.markDeclarationResolved();
        }

        final var constructorTypes = object.declaration().canonicalConstructorTypes();
        if (constructorTypes.size() != object.initializers().size()) {
            throw new IllegalStateException("Anonymous object constructor arguments do not match its fields.");
        }
        for (int index = 0; index < constructorTypes.size(); index++) {
            final var initializerType = resolve(context, object.initializers().get(index));
            ensureAssignable(context, constructorTypes.get(index), initializerType, object.keyword());
        }
        final var type = new ReferenceDescriptor(TypeDescriptor.ofName(object.generatedClassName()));
        object.setType(type);
        return type;
    }

    private static Token functionDeclarationToken(final ResolutionContext context, final String functionName) {
        final var declaration = context.functions.get(functionName);
        return declaration == null ? context.functionSymbolTokens.get(functionName) : declaration.name();
    }

    private static TypeDescriptor resolveStringConcatenation(
            final ResolutionContext context, final Expr.Binary binary, final TypeDescriptor rightType) {
        final var carrierRight = NewtypeRepresentations.resolveRead(rightType);
        final var nullable = carrierRight instanceof NullableDescriptor;
        return resolveStringConcatenationOf(context, binary, carrierRight, nullable);
    }

    private static TypeDescriptor resolveStringConcatenationOf(
            final ResolutionContext context,
            final Expr.Binary binary,
            final TypeDescriptor rightType,
            final boolean nullable) {
        var valueType = rightType instanceof NullableDescriptor nullableType ? nullableType.baseType() : rightType;
        if (valueType instanceof ReferenceDescriptor reference) valueType = reference.baseType();
        binary.setNullableStringification(nullable || valueType instanceof NullDescriptor);
        if (valueType instanceof NullDescriptor
                || valueType instanceof StringDescriptor
                || valueType instanceof IntDescriptor
                || valueType instanceof LongDescriptor
                || valueType instanceof FloatDescriptor
                || valueType instanceof BooleanDescriptor
                || valueType instanceof UnitDescriptor) {
            binary.setBuiltInStringification(true);
            return TypeDescriptor.ofString();
        }

        final var display = context.contracts.values().stream()
                .filter(contract -> contract.name().lexeme().equals("zeron.lang.Display"))
                .findFirst()
                .orElse(null);
        if (display == null || !display.typeParameters().isEmpty()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.STDLIB_PROTOCOL_CONTRACT_UNSATISFIED,
                    binary.operator,
                    "String concatenation requires the zeron.lang.Display contract."));
        }
        final var displayType = TypeDescriptor.ofName(display.name().lexeme());
        final var method = display.methods().stream()
                .filter(candidate -> candidate.name().lexeme().equals("toString"))
                .findFirst()
                .orElse(null);
        if (method == null
                || method.typeDescriptor().arity() != 0
                || !(method.typeDescriptor().returnType() instanceof StringDescriptor)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.STDLIB_PROTOCOL_CONTRACT_UNSATISFIED,
                    display.name(),
                    "Display must declare toString(): String."));
        }

        final var token = new Token(TokenType.IDENTIFIER, "toString", null, binary.operator.span());
        final var call = new Expr.MemberCall(
                binary.right, token, binary.operator, List.of(), List.of(), TypeDescriptor.ofString());
        if (valueType instanceof TypeParameterDescriptor parameter) {
            if (parameter.bounds().stream().noneMatch(displayType::equals)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                        binary.operator,
                        "String concatenation requires an explicit Display bound."));
            }
            MemberInteropResolver.resolveMemberCall(context, call);
            binary.setDisplayCall(call);
            return TypeDescriptor.ofString();
        }

        if (context.typeCompatibility.isContractProjection(displayType, valueType)) {
            call.setResolvedOwnerName(display.name().lexeme());
            call.setResolvedContractMethod(method);
            call.setResolvedDescriptor(method.typeDescriptor());
            call.setType(TypeDescriptor.ofString());
            binary.setDisplayCall(call);
            return TypeDescriptor.ofString();
        }

        final var resolved =
                MemberInteropResolver.resolveWitnessMethodForContract(context, call, valueType, displayType);
        if (resolved == null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                    binary.operator,
                    "No Display witness is in scope for '" + TypeFormatter.format(valueType) + "'."));
        }
        binary.setDisplayCall(call);
        return TypeDescriptor.ofString();
    }

    private static void resolveEquality(
            final ResolutionContext context, final Expr.Binary binary, final TypeDescriptor operandType) {
        final var operandBaseType =
                operandType instanceof ReferenceDescriptor reference ? reference.baseType() : operandType;
        final var nullableBaseType =
                operandBaseType instanceof NullableDescriptor nullable ? nullable.baseType() : operandBaseType;
        final var comparableType = NewtypeRepresentations.resolveRead(
                nullableBaseType instanceof ReferenceDescriptor reference ? reference.baseType() : nullableBaseType);
        if (comparableType instanceof IntDescriptor
                || comparableType instanceof CharDescriptor
                || comparableType instanceof LongDescriptor
                || comparableType instanceof FloatDescriptor
                || comparableType instanceof BooleanDescriptor
                || comparableType instanceof StringDescriptor
                || comparableType instanceof UnitDescriptor) {
            return;
        }

        // ZEP-0235: structural equality reads every element, which an affine element cannot allow.
        if (comparableType instanceof GenericDescriptor affineContainer
                && isMultiElementAffineContainer(context, affineContainer)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.AFFINE_CONTAINER_OBSERVATION,
                    binary.operator,
                    "Structural equality is not available for an affine container; "
                            + "reading every element would not consume it."));
            return;
        }

        final var equalityContract = context.contracts.get("zeron.lang.Eq");
        if (equalityContract == null || equalityContract.typeParameters().size() != 1) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.STDLIB_PROTOCOL_CONTRACT_UNSATISFIED,
                    binary.operator,
                    "The standard Eq<T> contract is not available."));
        }
        // ZEP-0224: equality on an admitted container derives from one `Eq<T>` evidence for the
        // element type. No separate `Eq<Container<T>>` evidence is required or introduced.
        if (comparableType instanceof GenericDescriptor container && isAdmittedContainerClass(context, container)) {
            final var element = container.typeParameters().getFirst();
            final var elementEquality = TypeDescriptor.genericOf(
                    TypeDescriptor.ofName(equalityContract.name().lexeme()), element);
            if (!TypeClassEvidence.hasEvidence(context, elementEquality, element, binary.operator)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                        binary.operator,
                        "No Eq witness is in scope for container element '" + TypeFormatter.format(element) + "'."));
            }
            final var elementEvidence = TypeClassEvidence.selectEqualityMethod(context, element, binary.operator);
            if (!(elementEvidence.signature().returnType() instanceof BooleanDescriptor)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.TYPE_MISMATCH_OR_FAILED_INFERENCE,
                        binary.operator,
                        "Eq.eq must return Boolean."));
            }
            binary.setContainerEquality(container.baseType().name(), elementEvidence);
            return;
        }

        final var equalityTarget = operandBaseType instanceof NullableDescriptor ? operandBaseType : comparableType;
        final var equalityType = TypeDescriptor.genericOf(
                TypeDescriptor.ofName(equalityContract.name().lexeme()), equalityTarget);
        if (comparableType instanceof TypeParameterDescriptor parameter
                && parameter.bounds().stream()
                        .noneMatch(bound -> bound.equals(TypeDescriptor.genericOf(
                                TypeDescriptor.ofName(equalityContract.name().lexeme()), parameter)))) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                    binary.operator,
                    "Equality on type parameter '" + parameter.name() + "' requires an explicit Eq<" + parameter.name()
                            + "> bound."));
        }
        if (!TypeClassEvidence.hasEvidence(context, equalityType, equalityTarget, binary.operator)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                    binary.operator,
                    "No Eq witness is in scope for '" + TypeFormatter.format(equalityTarget) + "'."));
        }
        final var equalityEvidence = TypeClassEvidence.selectEqualityMethod(context, equalityTarget, binary.operator);
        if (!(equalityEvidence.signature().returnType() instanceof BooleanDescriptor)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.TYPE_MISMATCH_OR_FAILED_INFERENCE,
                    binary.operator,
                    "Eq.eq must return Boolean."));
        }
        binary.setSynthesizedEqualityEvidence(equalityEvidence);
    }

    private static boolean isMultiElementAffineContainer(
            final ResolutionContext context, final GenericDescriptor container) {
        final var declaration = context.classes.get(container.baseType().name());
        return declaration != null && AdmittedContainerRules.isMultiElementAffine(declaration);
    }

    /// Whether the generic application names a class whose element parameter opted in with
    /// `admits scoped`, which is the admitted-container equality case.
    private static boolean isAdmittedContainerClass(
            final ResolutionContext context, final GenericDescriptor container) {
        if (container.typeParameters().isEmpty()) return false;
        final var declaration = context.classes.get(container.baseType().name());
        if (declaration == null) return false;
        // An affine element is rejected earlier, so only a scoped-admitting element qualifies.
        final var element = declaration.typeParameters().stream()
                .filter(parameter -> parameter.admitsScopedArguments())
                .findFirst()
                .orElse(null);
        if (element == null) return false;
        // The generated helper compares stored `T` and `Array<T>` components, so at least one must
        // exist for the lowering to represent the container's elements.
        return declaration.fields().stream().anyMatch(field -> holdsElement(field.type(), element))
                || declaration.properties().stream().anyMatch(property -> holdsElement(property.type(), element));
    }

    private static boolean holdsElement(final TypeDescriptor type, final TypeParameterDescriptor element) {
        if (type.equals(element)) return true;
        return type instanceof com.maruseron.zeron.domain.ArrayDescriptor array
                && array.elementType().equals(element);
    }

    private static boolean isRelationalOperator(final TokenType operator) {
        return operator == TokenType.GREATER
                || operator == TokenType.GREATER_EQUAL
                || operator == TokenType.LESS
                || operator == TokenType.LESS_EQUAL;
    }

    private static void resolveComparableComparison(
            final ResolutionContext context, final Expr.Binary binary, final TypeDescriptor operandType) {
        final var comparableContract = context.contracts.get("zeron.lang.Comparable");
        final var ordering = context.sums.get("zeron.lang.Ordering");
        if (comparableContract == null || comparableContract.typeParameters().size() != 1 || ordering == null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.STDLIB_PROTOCOL_CONTRACT_UNSATISFIED,
                    binary.operator,
                    "The standard Comparable<T> and Ordering declarations are not available."));
        }
        final var orderingCases = Set.of("Less", "Equal", "Greater");
        if (ordering.cases().size() != orderingCases.size()
                || ordering.cases().stream()
                                .map(sumCase -> sumCase.name().lexeme())
                                .distinct()
                                .count()
                        != orderingCases.size()
                || ordering.cases().stream()
                        .anyMatch(sumCase ->
                                !orderingCases.contains(sumCase.name().lexeme())
                                        || !sumCase.payloads().isEmpty())) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.STDLIB_PROTOCOL_CONTRACT_UNSATISFIED,
                    binary.operator,
                    "Ordering must contain exactly the nullary cases Less, Equal, and Greater."));
        }
        final var comparableType = operandType;
        final var comparableContractType = TypeDescriptor.genericOf(
                TypeDescriptor.ofName(comparableContract.name().lexeme()), comparableType);
        final var token = new Token(TokenType.IDENTIFIER, "compareTo", null, binary.operator.span());
        final var call = new Expr.MemberCall(
                binary.left, token, binary.operator, List.of(binary.right), List.of(), TypeDescriptor.ofInfer());
        if (!TypeClassEvidence.hasEvidence(context, comparableContractType, comparableType, binary.operator)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                    binary.operator,
                    "No Comparable<" + TypeFormatter.format(comparableType) + "> witness is in scope."));
        }
        final TypeDescriptor returnType;
        if (comparableType instanceof TypeParameterDescriptor
                || context.typeCompatibility.isContractProjection(comparableContractType, comparableType)) {
            returnType = MemberInteropResolver.resolveMemberCall(context, call);
        } else {
            returnType = MemberInteropResolver.resolveWitnessMethodForContract(
                    context, call, comparableType, comparableContractType);
        }
        if (returnType == null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MISSING_OR_AMBIGUOUS_WITNESS,
                    binary.operator,
                    "Comparable<" + comparableType + "> has no compareTo method."));
        }
        final var expectedOrdering = TypeDescriptor.ofName(ordering.name().lexeme());
        if (!expectedOrdering.equals(returnType)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.TYPE_INFERENCE_FAILURE,
                    binary.operator,
                    "Comparable.compareTo must return zeron.lang.Ordering."));
        }
        binary.setComparisonCall(call);
        RaisedEffectFlow.add(
                context, new LinkedHashSet<>(call.resolvedDescriptor().raisedEffects()), binary.operator);
    }

    private static TypeDescriptor resolveHandle(final ResolutionContext context, final Expr.Handle handle) {
        if (handle.handler != null) return resolveHandlerApplication(context, handle);
        final var enclosingEffects = RaisedEffectFlow.beginHandledExpression(context);
        TypeDescriptor protectedType;
        final var fullyHandledEffects = new LinkedHashSet<TypeDescriptor>();
        final var armPatterns = new ArrayList<MatchPatternResolution>();
        try {
            protectedType = resolve(context, handle.expression);
            for (final var arm : handle.arms) {
                if (arm.effectType() instanceof TypeParameterDescriptor) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_EFFECT_HANDLER_FORM,
                            arm.keyword(),
                            "A handler case must name a concrete effect type."));
                }
                final var effect = TypeResolver.requireEffectType(context, arm.effectType(), arm.keyword());
                arm.setResolvedEffectType(effect);
                final var pattern = resolveMatchPattern(
                        context, arm.pattern(), effect, false, Set.of(), List.of(), MatchRootKind.SEALED);
                armPatterns.add(pattern);
                if (armCoversDomain(arm.guard() != null, pattern)) fullyHandledEffects.add(effect);
            }
        } finally {
            RaisedEffectFlow.endHandledExpression(context, enclosingEffects, fullyHandledEffects, handle.keyword);
        }

        TypeDescriptor resultType = protectedType instanceof NeverDescriptor ? null : protectedType;
        final var armsFlow = new ArrayList<FlowState>();
        final var protectedFlow = context.frame.flowState.copy();
        for (int i = 0; i < handle.arms.size(); i++) {
            final var arm = handle.arms.get(i);
            final var pattern = armPatterns.get(i);
            context.frame.flowState = protectedFlow.copy();
            context.symbols.beginScope();
            try {
                for (final var binding : pattern.bindings().values()) {
                    context.symbols.declareSymbol(
                            SYNTHETIC_VAR, binding.name(), binding.type(), BindingMutability.IMMUTABLE);
                    context.symbols.define(binding.name());
                }
                if (arm.suppressedBinding() != null) {
                    final var suppressedType =
                            TypeDescriptor.arrayOf(TypeDescriptor.ofAny().toNullable());
                    context.symbols.declareSymbol(
                            SYNTHETIC_VAR, arm.suppressedBinding(), suppressedType, BindingMutability.IMMUTABLE);
                    context.symbols.define(arm.suppressedBinding());
                }
                if (arm.guard() != null) {
                    final var guardType = resolve(context, arm.guard());
                    ensureAssignable(context, TypeDescriptor.ofBoolean(), guardType, arm.keyword());
                }
                bindResumeToken(context, arm, protectedType);
                final var armType = resolve(context, arm.expression());
                resultType =
                        resultType == null ? armType : ensureCommonParent(context, arm.keyword(), resultType, armType);
                armsFlow.add(context.frame.flowState.copy());
            } finally {
                context.symbols.endScope();
            }
        }

        var level3 = false;
        for (final var arm : handle.arms) {
            if (arm.resumeBinding() == null || arm.resumeTokenType() == null) continue;
            if (!isExactLevel2Resume(context, arm, arm.resumeBinding())) level3 = true;
        }
        final var resumingArms = handle.arms.stream()
                .filter(arm -> arm.resumeBinding() != null && arm.resumeTokenType() != null)
                .toList();
        for (final var arm : resumingArms) {
            final var tail = resolvedTailResume(context, arm, arm.resumeBinding());
            if (tail == null) {
                arm.setTailResumeArgument(null);
                arm.setTailTransfer(false);
                continue;
            }
            arm.setTailResumeArgument(tail.argument());
            arm.setTailTransfer(level3);
            if (!level3) tail.call().setContinuationResume(false);
        }
        if (level3 && "dispose".equals(context.frame.currentMethodName)) {
            for (final var arm : resumingArms) {
                if (isExactLevel2Resume(context, arm, arm.resumeBinding())) continue;
                final var uses = context.referenceUses(arm.resumeBinding());
                final var where = uses.isEmpty() ? arm.resumeBinding() : uses.getFirst();
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_EFFECT_HANDLER_FORM,
                        where,
                        "Using continuation '" + arm.resumeBinding().lexeme()
                                + "' here captures a continuation; a dispose implementation cannot "
                                + "install a handler that captures a continuation; cleanup must not suspend."));
            }
        }
        if (!resumingArms.isEmpty()) {
            handle.setFrameHandler(synthesizeFrameHandler(handle, resumingArms, level3));
        }
        var joined = protectedType instanceof NeverDescriptor ? FlowState.unreachable() : protectedFlow;
        for (final var flow : armsFlow) joined = FlowState.join(joined, flow);
        context.frame.flowState = joined;
        if (resultType == null) resultType = protectedType;
        handle.setType(resultType);
        return resultType;
    }

    private static void bindResumeToken(
            final ResolutionContext context, final Expr.HandleArm arm, final TypeDescriptor protectedType) {
        if (arm.resumeBinding() == null) return;
        if (!EffectResponses.declaresResponse(context, arm.resolvedEffectType())) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_EFFECT_HANDLER_FORM,
                    arm.resumeBinding(),
                    "Effect '" + arm.resolvedEffectType().name()
                            + "' does not declare a response type, so its handler cannot resume."));
            return;
        }
        final var response = EffectResponses.responseOf(context, arm.resolvedEffectType());
        final var continuationType =
                TypeDescriptor.genericOf(TypeDescriptor.ofName("zeron.runtime.Cont"), response, protectedType);
        arm.setResumeTokenType(continuationType);
        context.symbols.declareSymbol(
                SYNTHETIC_VAR, arm.resumeBinding(), continuationType, BindingMutability.IMMUTABLE);
        context.symbols.define(arm.resumeBinding());
    }

    private record TailResume(Expr.MemberCall call, Expr argument) {}

    /// Finds a resolved tail resume of the arm's own case argument. The receiver must resolve to
    /// the case binding, and that binding must have no other resolved use.
    private static TailResume resolvedTailResume(
            final ResolutionContext context, final Expr.HandleArm arm, final Token binding) {
        Expr value = arm.expression();
        if (value instanceof Expr.ValueBlock block) value = block.value;
        if (!(value instanceof Expr.MemberCall call)) return null;
        if (call.safeNavigation()) return null;
        if (!(call.receiver instanceof Expr.Variable receiver)) return null;
        if (context.referenceTargets.get(receiver.name) != binding) return null;
        if (!call.resumeCall() || call.arguments.size() != 1) return null;
        final var uses = context.referenceUses(binding);
        if (uses.size() != 1 || uses.getFirst() != receiver.name) return null;
        return new TailResume(call, call.arguments.getFirst());
    }

    private static boolean isExactLevel2Resume(
            final ResolutionContext context, final Expr.HandleArm arm, final Token binding) {
        return arm.expression() instanceof Expr.MemberCall && resolvedTailResume(context, arm, binding) != null;
    }

    private static Expr synthesizeFrameHandler(
            final Expr.Handle handle, final List<Expr.HandleArm> resumingArms, final boolean level3) {
        final var carrier = new Token(
                com.maruseron.zeron.scan.TokenType.IDENTIFIER, "$zeron$frame$carrier", null, handle.keyword.span());
        final var continuation = level3
                ? new Token(
                        com.maruseron.zeron.scan.TokenType.IDENTIFIER,
                        "$zeron$frame$continuation",
                        null,
                        handle.keyword.span())
                : null;
        final var dispatch = continuation == null
                ? new Expr.HandlerDispatch(handle.keyword, carrier, List.copyOf(resumingArms))
                : new Expr.HandlerDispatch(handle.keyword, carrier, List.copyOf(resumingArms), continuation, true);
        dispatch.setType(TypeDescriptor.ofAny());
        final var parameters = continuation == null ? List.of(carrier) : List.of(carrier, continuation);
        final var implementation = new Expr.Lambda(
                handle.keyword,
                parameters,
                List.of(new Stmt.Return(dispatch, handle.keyword)),
                TypeDescriptor.ofInfer());
        final var frame = new Expr.HandlerLiteral(handle.keyword, List.copyOf(resumingArms), implementation);
        if (level3) {
            // The body returns the handled expression's value through the `Any` slot so
            // `Cont.resume` can hand it back to the case.
            final var body = new Expr.Lambda(
                    handle.keyword,
                    List.of(),
                    List.of(new Stmt.Return(handle.expression, handle.keyword)),
                    TypeDescriptor.lambdaOf(TypeDescriptor.ofAny(), null));
            handle.setLevel3Body(body);
            frame.setType(TypeDescriptor.functionOf(
                    "", TypeDescriptor.ofAny(), TypeDescriptor.ofAny(), TypeDescriptor.ofAny()));
        } else {
            final var effects = resumingArms.stream()
                    .map(Expr.HandleArm::resolvedEffectType)
                    .toList();
            frame.setType(TypeDescriptor.handlerOf(TypeDescriptor.ofAny(), effects, List.of()));
        }
        return frame;
    }

    private static TypeDescriptor resolveHandlerLiteral(
            final ResolutionContext context, final Expr.HandlerLiteral handler) {
        final var enclosingEffects = context.frame.raisedEffects;
        context.frame.raisedEffects = new LinkedHashSet<>();
        final var initialFlow = context.frame.flowState.copy();
        final var fullyHandledEffects = new LinkedHashSet<TypeDescriptor>();
        final var armPatterns = new ArrayList<MatchPatternResolution>();
        TypeDescriptor resultType = null;
        try {
            for (final var arm : handler.arms) {
                if (arm.effectType() instanceof TypeParameterDescriptor) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_EFFECT_HANDLER_FORM,
                            arm.keyword(),
                            "A handler case must name a concrete effect type."));
                }
                final var effect = TypeResolver.requireEffectType(context, arm.effectType(), arm.keyword());
                arm.setResolvedEffectType(effect);
                final var pattern = resolveMatchPattern(
                        context, arm.pattern(), effect, false, Set.of(), List.of(), MatchRootKind.SEALED);
                armPatterns.add(pattern);
                if (armCoversDomain(arm.guard() != null, pattern)) fullyHandledEffects.add(effect);
            }
            for (int index = 0; index < handler.arms.size(); index++) {
                final var arm = handler.arms.get(index);
                final var pattern = armPatterns.get(index);
                context.frame.flowState = initialFlow.copy();
                context.symbols.beginScope();
                try {
                    for (final var binding : pattern.bindings().values()) {
                        context.symbols.declareSymbol(
                                SYNTHETIC_VAR, binding.name(), binding.type(), BindingMutability.IMMUTABLE);
                        context.symbols.define(binding.name());
                    }
                    if (arm.suppressedBinding() != null) {
                        final var suppressedType =
                                TypeDescriptor.arrayOf(TypeDescriptor.ofAny().toNullable());
                        context.symbols.declareSymbol(
                                SYNTHETIC_VAR, arm.suppressedBinding(), suppressedType, BindingMutability.IMMUTABLE);
                        context.symbols.define(arm.suppressedBinding());
                    }
                    if (arm.guard() != null) {
                        final var guardType = resolve(context, arm.guard());
                        ensureAssignable(context, TypeDescriptor.ofBoolean(), guardType, arm.keyword());
                    }
                    bindResumeToken(context, arm, TypeDescriptor.ofAny());
                    final var armType = resolve(context, arm.expression());
                    if (arm.resumeBinding() != null && arm.resumeTokenType() != null) {
                        final var uses = context.referenceUses(arm.resumeBinding());
                        final var where = uses.isEmpty() ? arm.resumeBinding() : uses.getFirst();
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INVALID_EFFECT_HANDLER_FORM,
                                where,
                                "Resuming handler cases are only supported in inline 'handle' expressions."));
                    }
                    if (!(armType instanceof NeverDescriptor)) {
                        resultType =
                                resultType == null ? armType : ensureExact(context, arm.keyword(), resultType, armType);
                    }
                } finally {
                    context.symbols.endScope();
                }
            }
            if (resultType == null) resultType = TypeDescriptor.ofNever();
            final var dispatch = (Expr.HandlerDispatch) ((Stmt.Return) handler.implementation.body.getFirst()).value();
            dispatch.setType(resultType);
            final var shape = TypeDescriptor.handlerOf(
                    resultType, List.copyOf(fullyHandledEffects), List.copyOf(context.frame.raisedEffects));
            handler.setType(shape);
            return shape;
        } finally {
            context.frame.flowState = initialFlow;
            context.frame.raisedEffects = enclosingEffects;
        }
    }

    private static TypeDescriptor resolveModelLiteral(final ResolutionContext context, final Expr.ModelLiteral model) {
        if (model.generatedClassName() == null) synthesizeModel(context, model);
        if (!model.declarationResolved()) {
            DeclarationResolver.resolveClass(context, model.declaration());
            model.markDeclarationResolved();
        }
        final var type = new ReferenceDescriptor(TypeDescriptor.ofName(model.generatedClassName()));
        model.setType(type);
        return type;
    }

    private static void synthesizeModel(final ResolutionContext context, final Expr.ModelLiteral model) {
        final var contract = model.contract;
        contract.resolveName(
                TypeResolver.resolveTypeName(context, contract.name().lexeme(), contract.name()));
        for (final var argument : contract.typeArguments()) {
            TypeResolver.resolveTypeNames(context, argument, model.keyword);
        }
        final var contractName = contract.name().lexeme();
        final var targetType = modelTargetType(context, model, contractName);
        final var fieldType =
                TypeDescriptor.genericOf(TypeDescriptor.ofName("zeron.lang.AnyField"), List.of(targetType));

        final var fieldStatements = new ArrayList<Stmt>();
        final var fieldValues = new ArrayList<Expr>();
        final var mapped = new LinkedHashSet<String>();
        final var resolvedMappings = new ArrayList<Expr.ModelLiteral.ResolvedMapping>();
        var index = 0;
        for (final var mapping : model.mappings) {
            final var bindingName = new Token(
                    TokenType.IDENTIFIER,
                    "field" + index++,
                    null,
                    mapping.property().span());
            final var reference = new Expr.PropertyReference(mapping.property(), targetType, mapping.property());
            PropertyReferenceResolver.resolve(context, reference, null);
            if (!mapped.add(reference.identity())) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.DUPLICATE_DECLARATION_COMPONENT,
                        mapping.property(),
                        "Property '" + mapping.property().lexeme() + "' is mapped twice in this model."));
            }
            resolvedMappings.add(new Expr.ModelLiteral.ResolvedMapping(
                    reference.identity(), String.valueOf(mapping.externalName().literal()), mapping.annotations()));
            final var identity = new Expr.PropertyIdReference(
                    reference.declaringTypeName(),
                    mapping.property(),
                    new ReferenceDescriptor(TypeDescriptor.ofName("zeron.lang.PropertyId")));
            final var externalName = new Expr.Literal(mapping.externalName().literal(), TypeDescriptor.ofString());
            final Expr owner = new Expr.Property(
                    new Expr.Property(
                            new Expr.Variable(
                                    new Token(
                                            TokenType.IDENTIFIER,
                                            "zeron",
                                            null,
                                            mapping.property().span()),
                                    TypeDescriptor.ofInfer()),
                            new Token(
                                    TokenType.IDENTIFIER,
                                    "lang",
                                    null,
                                    mapping.property().span()),
                            TypeDescriptor.ofInfer()),
                    new Token(
                            TokenType.IDENTIFIER,
                            "AnyField",
                            null,
                            mapping.property().span()),
                    TypeDescriptor.ofInfer());
            final var call = new Expr.MemberCall(
                    owner,
                    new Token(
                            TokenType.IDENTIFIER,
                            "new",
                            null,
                            mapping.property().span()),
                    mapping.property(),
                    List.of(externalName, identity),
                    List.of(),
                    TypeDescriptor.ofInfer(),
                    false);
            call.setExplicitOwnerTypeArguments(List.of(targetType));
            fieldStatements.add(new Stmt.Var(bindingName, fieldType, call, BindingMutability.IMMUTABLE));
            fieldValues.add(new Expr.Variable(bindingName, TypeDescriptor.ofInfer()));
        }
        model.setTargetType(targetType);
        model.setResolvedMappings(resolvedMappings);
        fieldStatements.add(
                new Stmt.Return(new Expr.ArrayLiteral(fieldValues, TypeDescriptor.ofInfer()), model.keyword));
        final var fieldsProperty = new Stmt.Property(
                new Token(TokenType.IDENTIFIER, "fields", null, model.keyword.span()),
                TypeDescriptor.arrayOf(fieldType),
                null,
                true,
                false,
                List.copyOf(fieldStatements),
                null,
                null,
                false);

        final var properties = new ArrayList<Stmt.Property>();
        final var storedStateOrder = new ArrayList<Token>();
        final var assigned = new LinkedHashSet<String>();
        final var receiverType = contract.typeArguments().isEmpty()
                ? TypeDescriptor.ofName(contractName)
                : TypeDescriptor.genericOf(TypeDescriptor.ofName(contractName), contract.typeArguments());
        for (final var assignment : model.assignments) {
            if (!assigned.add(assignment.property().lexeme())) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.DUPLICATE_DECLARATION_COMPONENT,
                        assignment.property(),
                        "Property '" + assignment.property().lexeme() + "' is assigned twice in this model."));
            }
            final var property = MemberInteropResolver.findProperty(context, contractName, assignment.property());
            if (property == null) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_MEMBER_ACCESS,
                        assignment.property(),
                        "The contract '" + contractName + "' has no property '"
                                + assignment.property().lexeme() + "'."));
                continue;
            }
            if (!(assignment.value() instanceof Expr.Literal)
                    && !(assignment.value() instanceof Expr.PropertyReference)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_INITIALIZER,
                        assignment.property(),
                        "A model property assignment must be a constant: a literal or a property reference."));
            }
            final var expected =
                    MemberInteropResolver.resolvedPropertyType(context, contractName, property, receiverType);
            final var valueType = resolve(context, assignment.value());
            ensureAssignable(context, expected, valueType, assignment.property());
            properties.add(
                    new Stmt.Property(assignment.property(), expected, null, true, false, null, null, null, true));
            storedStateOrder.add(assignment.property());
        }
        requireModelAssignments(context, model, assigned);

        properties.add(fieldsProperty);
        storedStateOrder.add(fieldsProperty.name());

        final var simpleName = model.name.lexeme();
        final var namespaceName = context.currentNamespaceName;
        final var modelName = context.packageName.isEmpty()
                ? namespaceName == null || namespaceName.isEmpty() ? simpleName : namespaceName + "." + simpleName
                : namespaceName == null || namespaceName.isEmpty()
                        ? context.packageName + "." + simpleName
                        : NamespaceMembers.qualifiedName(context.packageName, namespaceName, simpleName);
        // The model's name denotes a value, not a type, so the implementation class must not
        // take that name: a member call on the value would otherwise resolve as a static call.
        final var generatedName = modelName + "$model";
        final var className = new Token(TokenType.IDENTIFIER, generatedName, null, model.name.span());
        final var declaration = new Stmt.ClassDecl(
                className,
                List.of(),
                List.of(contract),
                List.of(),
                List.copyOf(properties),
                new Stmt.Constructor(
                        // The singleton is constructed by the compiled top-level value initializer in
                        // another class, so the constructor must not be private. The class name is
                        // unlexable and its index export hides the constructor, so this is not a
                        // source-level construction API.
                        new Token(TokenType.IDENTIFIER, "new", null, model.name.span()), true),
                // The implementation class is public in bytecode: a consumer in another package
                // calls its getter and inherited contract methods. Its name is unlexable in source
                // (`$`), so exporting it does not make the model name a type.
                List.of(),
                List.of(),
                List.of(),
                true,
                false,
                List.of(),
                List.copyOf(storedStateOrder));
        model.setGeneratedClassName(generatedName);
        model.setDeclaration(declaration);
        context.types.add(generatedName);
        context.classes.put(generatedName, declaration);
        context.typePackages.put(generatedName, context.packageName);
        context.declarationPackages.put(generatedName, context.packageName);
        context.sourcePathsByToken.put(className, context.currentSourcePath);
    }

    private static TypeDescriptor modelTargetType(
            final ResolutionContext context, final Expr.ModelLiteral model, final String contractName) {
        for (final var applied : ContractComposition.closure(context, model.contract)) {
            if (!applied.declaration().name().lexeme().equals("zeron.lang.Model")) continue;
            final var arguments = applied.use().typeArguments();
            if (!arguments.isEmpty()) return arguments.getFirst();
        }
        context.diagnostics.abort(new ResolutionError(
                DiagnosticCatalog.TYPE_MISMATCH_OR_FAILED_INFERENCE,
                model.name,
                "The contract '" + contractName + "' must require zeron.lang.Model<T> for a model."));
        return TypeDescriptor.ofInfer();
    }

    private static void requireModelAssignments(
            final ResolutionContext context, final Expr.ModelLiteral model, final Set<String> assigned) {
        for (final var applied : ContractComposition.closure(context, model.contract)) {
            if (applied.declaration().name().lexeme().equals("zeron.lang.Model")) continue;
            for (final var property : applied.declaration().properties()) {
                if (assigned.contains(property.name().lexeme())) continue;
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.TYPE_MISMATCH_OR_FAILED_INFERENCE,
                        model.name,
                        "The model must assign the contract property '"
                                + property.name().lexeme() + "'."));
            }
        }
    }

    private static TypeDescriptor resolveHandlerApplication(final ResolutionContext context, final Expr.Handle handle) {
        final var handlerType = resolve(context, handle.handler);
        if (!(handlerType instanceof FunctionDescriptor function) || !function.isHandler()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.TYPE_MISMATCH_OR_FAILED_INFERENCE,
                    handle.keyword,
                    "The value after 'with' must have a handler type."));
            return TypeDescriptor.ofInfer();
        }
        final var enclosingEffects = RaisedEffectFlow.beginHandledExpression(context);
        final TypeDescriptor protectedType;
        try {
            protectedType = resolve(context, handle.expression);
        } finally {
            RaisedEffectFlow.endHandledExpression(
                    context, enclosingEffects, Set.copyOf(function.handledEffects()), handle.keyword);
        }
        final TypeDescriptor resultType;
        if (protectedType instanceof NeverDescriptor) {
            resultType = function.returnType();
        } else {
            final var handlerResult = function.returnType();
            resultType = ensureCommonParent(context, handle.keyword, handlerResult, protectedType);
            if (!(handlerResult instanceof InferDescriptor)
                    && !(protectedType instanceof InferDescriptor)
                    && !context.typeCompatibility.canAssign(handlerResult, protectedType)
                    && !context.typeCompatibility.canAssign(protectedType, handlerResult)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.TYPE_MISMATCH_OR_FAILED_INFERENCE,
                        handle.keyword,
                        "The handler result type " + TypeFormatter.format(handlerResult)
                                + " is not compatible with the protected result type "
                                + TypeFormatter.format(protectedType) + "."));
            }
        }
        RaisedEffectFlow.add(context, Set.copyOf(function.raisedEffects()), handle.keyword);
        handle.setType(resultType);
        return resultType;
    }

    static TypeDescriptor resolveExpression(final ResolutionContext context, final Expr expression) {
        return resolve(context, expression);
    }

    /// Resolves a lowered `do` chain and checks an explicitly declared constructor against the
    /// inferred result. Constructor inference itself comes from the first bind's receiver type and
    /// the surrounding context, through the ordinary `flatMap`/`map` resolution.
    private static TypeDescriptor resolvePipe(final ResolutionContext context, final Expr.Pipe pipe) {
        var lowered = pipe.lowered();
        if (lowered == null) {
            final var extensionStage = PipeExtensionStage.tryLower(context, pipe);
            lowered = extensionStage != null ? extensionStage : PipeLowerer.lower(pipe);
            pipe.setLowered(lowered);
        }
        final var type = resolve(context, lowered);
        pipe.setType(type);
        return type;
    }

    private static TypeDescriptor resolveDo(final ResolutionContext context, final Expr.Do doExpression) {
        final var type = resolve(context, doExpression.lowered());
        doExpression.setType(type);

        final var declared = doExpression.constructorType();
        if (declared == null) return type;

        final var declaredName = declared.name();
        final var uncovered = type instanceof NullableDescriptor nullable ? nullable.baseType() : type;
        final var actualName = switch (uncovered) {
            case GenericDescriptor generic -> generic.baseType().qualifiedName().simpleName();
            case NominalDescriptor nominal -> nominal.name();
            default -> null;
        };
        if (declaredName == null || !declaredName.equals(actualName)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                    doExpression.keyword,
                    "The declared 'do' constructor " + TypeFormatter.format(declared)
                            + " does not match the inferred result type "
                            + TypeFormatter.format(type) + "."));
        }
        if (doExpression.comprehensionShape() && isConcreteStream(doExpression, type)) {
            context.diagnostics.lint(
                    doExpression.keyword,
                    DiagnosticCatalog.DO_OVER_STREAM,
                    "A 'do' block over 'Stream' is a collection comprehension; use a "
                            + "for-expression with 'yield'. Use 'do' when sequencing an 'Option', "
                            + "a 'Result', or a type parameter bounded by 'Monad'.");
        }
        return type;
    }

    private static boolean isConcreteStream(final Expr.Do doExpression, final TypeDescriptor type) {
        final var declared = doExpression.constructorType();
        if (declared != null) return simpleTypeName(declared.name()).equals("Stream");
        final var uncovered = type instanceof NullableDescriptor nullable ? nullable.baseType() : type;
        return switch (uncovered) {
            case GenericDescriptor generic ->
                generic.baseType().qualifiedName().simpleName().equals("Stream");
            case NominalDescriptor nominal -> nominal.name().equals("Stream");
            default -> false;
        };
    }

    private static String simpleTypeName(final String name) {
        final var separator = name.lastIndexOf('.');
        return separator < 0 ? name : name.substring(separator + 1);
    }

    static TypeDescriptor resolveEmptyArrayLiteral(
            final ResolutionContext context, final Expr.ArrayLiteral literal, TypeDescriptor expectedType) {
        if (expectedType instanceof NullableDescriptor nullable) expectedType = nullable.baseType();
        if (expectedType instanceof ReferenceDescriptor reference) expectedType = reference.baseType();
        if (!(expectedType instanceof ArrayDescriptor arrayType)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.TYPE_INFERENCE_FAILURE,
                    SYNTHETIC_IDENTIFIER,
                    "An empty array literal requires an expected Array<T> type."));
            throw new IllegalStateException("unreachable");
        }
        final var operation = IntrinsicResolver.resolveIntrinsic(
                context, IntrinsicId.ARRAY_LITERAL, List.of(arrayType.elementType()), List.of(), SYNTHETIC_IDENTIFIER);
        literal.setIntrinsicOperation(operation);
        literal.setType(operation.resultType());
        return operation.resultType();
    }

    private static TypeDescriptor resolvePipeline(final ResolutionContext context, final Expr.Pipeline pipeline) {
        if (pipeline.isComprehension()) {
            if (pipeline.result() instanceof Expr.PipelineResult.Collect collect) {
                final var sinkType = resolve(context, collect.sink());
                if (!(sinkType instanceof ReferenceDescriptor)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_COLLECTOR,
                            collect.keyword(),
                            "The collect result requires a mutable reference to a type conforming to Sink<T>."));
                }
                Resolver.ensureSink(context, sinkType, collect.keyword());
            }
            final var lowered = ComprehensionLowerer.lower(pipeline);
            pipeline.setLoweredExpression(lowered);
            final var resultType = resolve(context, lowered);
            pipeline.setType(resultType);
            return resultType;
        }
        var sourceType = resolve(context, pipeline.source);
        if (sourceType instanceof ReferenceDescriptor ref) {
            sourceType = ref.baseType();
        }
        if (sourceType instanceof NullableDescriptor) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.NULLABLE_VALUE_REQUIRES_HANDLING,
                    pipeline.keyword,
                    "For-expressions cannot take nullable values as a source; prove the value non-null first."));
        }
        if (sourceType.isNullableTypeParameter()) {
            requireNullCheckForTypeParameter(context, pipeline.source, sourceType, pipeline.keyword);
        }
        var elementType = Resolver.ensureIterable(
                context,
                sourceType,
                pipeline.keyword,
                context.scopedFlow.originOf(pipeline.source) != null || ContainerQualifiers.isScoped(sourceType));
        pipeline.setSourceElementType(elementType);
        if (!(sourceType instanceof ArrayDescriptor)) {
            pipeline.setIterationProtocol(context.iterationProtocols.get(pipeline.keyword));
        }
        TypeDescriptor sinkType = null;
        TypeDescriptor sinkElementType = null;
        for (int stageIndex = 0; stageIndex < pipeline.stages.size(); stageIndex++) {
            final var stage = pipeline.stages.get(stageIndex);
            if (stage instanceof Expr.PipelineStage.Collect && stageIndex != pipeline.stages.size() - 1) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_PIPELINE_OPERATION,
                        stage.keyword(),
                        "The collect stage must be the final for-expression stage."));
            }
            elementType = switch (stage) {
                case Expr.PipelineStage.Map m -> {
                    final var parameter = m.wildcard() ? SYNTHETIC_IDENTIFIER : m.binding();
                    final var lambda = new Expr.Lambda(
                            m.keyword(),
                            List.of(parameter),
                            List.of(new Stmt.Return(m.expression(), m.keyword())),
                            TypeDescriptor.functionOf("", TypeDescriptor.ofInfer(), elementType));
                    final var mappedType = Resolver.resolveLambda(
                                    context,
                                    lambda,
                                    TypeDescriptor.functionOf("", TypeDescriptor.ofInfer(), elementType))
                            .returnType();
                    m.setLambda(lambda);
                    m.setType(mappedType);
                    yield mappedType;
                }
                case Expr.PipelineStage.FlatMap f -> {
                    final var parameter = f.wildcard() ? SYNTHETIC_IDENTIFIER : f.binding();
                    final var lambda = f.lambda() == null
                            ? new Expr.Lambda(
                                    f.keyword(),
                                    List.of(parameter),
                                    List.of(new Stmt.Return(f.expression(), f.keyword())),
                                    TypeDescriptor.functionOf("", TypeDescriptor.ofInfer(), elementType))
                            : f.lambda();
                    final var resultType = Resolver.resolveLambda(
                                    context,
                                    lambda,
                                    TypeDescriptor.functionOf("", TypeDescriptor.ofInfer(), elementType))
                            .returnType();
                    final var flattenedType = Resolver.ensureIterable(context, resultType, f.keyword());
                    if (resultType instanceof ArrayDescriptor
                            || resultType instanceof ReferenceDescriptor reference
                                    && reference.baseType() instanceof ArrayDescriptor) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INVALID_PIPELINE_OPERATION,
                                f.keyword(),
                                "A flatMap stage must return an Iterable<T> value."));
                    }
                    f.setLambda(lambda);
                    f.setType(flattenedType);
                    yield flattenedType;
                }
                case Expr.PipelineStage.Filter f -> {
                    final var parameter = f.wildcard() ? SYNTHETIC_IDENTIFIER : f.binding();
                    final var lambda = new Expr.Lambda(
                            f.keyword(),
                            List.of(parameter),
                            List.of(new Stmt.Return(f.expression(), f.keyword())),
                            TypeDescriptor.functionOf("", TypeDescriptor.ofBoolean(), elementType));
                    Resolver.resolveLambda(
                            context, lambda, TypeDescriptor.functionOf("", TypeDescriptor.ofBoolean(), elementType));
                    f.setLambda(lambda);
                    yield elementType;
                }
                case Expr.PipelineStage.Drop d -> {
                    final var countType = resolveExpression(context, d.expression());
                    Resolver.ensureAssignable(context, TypeDescriptor.ofInt(), countType, d.keyword());
                    d.setType(elementType);
                    yield elementType;
                }
                case Expr.PipelineStage.Take t -> {
                    final var countType = resolveExpression(context, t.expression());
                    Resolver.ensureAssignable(context, TypeDescriptor.ofInt(), countType, t.keyword());
                    t.setType(elementType);
                    yield elementType;
                }
                case Expr.PipelineStage.DropWhile d -> {
                    final var parameter = d.wildcard() ? SYNTHETIC_IDENTIFIER : d.binding();
                    final var lambda = new Expr.Lambda(
                            d.keyword(),
                            List.of(parameter),
                            List.of(new Stmt.Return(d.expression(), d.keyword())),
                            TypeDescriptor.functionOf("", TypeDescriptor.ofBoolean(), elementType));
                    Resolver.resolveLambda(
                            context, lambda, TypeDescriptor.functionOf("", TypeDescriptor.ofBoolean(), elementType));
                    d.setLambda(lambda);
                    yield elementType;
                }
                case Expr.PipelineStage.TakeWhile t -> {
                    final var parameter = t.wildcard() ? SYNTHETIC_IDENTIFIER : t.binding();
                    final var lambda = new Expr.Lambda(
                            t.keyword(),
                            List.of(parameter),
                            List.of(new Stmt.Return(t.expression(), t.keyword())),
                            TypeDescriptor.functionOf("", TypeDescriptor.ofBoolean(), elementType));
                    Resolver.resolveLambda(
                            context, lambda, TypeDescriptor.functionOf("", TypeDescriptor.ofBoolean(), elementType));
                    t.setLambda(lambda);
                    yield elementType;
                }
                case Expr.PipelineStage.Collect c -> {
                    sinkType = resolveExpression(context, stage.expression());
                    c.setType(sinkType);
                    if (!(sinkType instanceof ReferenceDescriptor)) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INVALID_COLLECTOR,
                                c.keyword(),
                                "The collect stage requires a mutable reference to a type conforming to Sink<T>."));
                    }
                    sinkElementType = Resolver.ensureSink(context, sinkType, c.keyword());
                    Resolver.ensureAssignable(context, sinkElementType, elementType, c.keyword());
                    yield elementType;
                }
            };
        }
        pipeline.setSinkProtocol(new SinkProtocol("zeron.collections.Sink", "add"));
        final var resultType = sinkType == null
                ? TypeDescriptor.genericOf(TypeDescriptor.ofName("zeron.collections.Stream"), elementType)
                : sinkType;
        pipeline.setType(resultType);
        return resultType;
    }

    private static TypeDescriptor resolveMatch(final ResolutionContext context, final Expr.Match match) {
        if (match.arms.isEmpty()) {
            if (!match.effectArms.isEmpty()) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.MATCH_REQUIRES_VALUE_CASE,
                        match.keyword,
                        "A match expression must contain at least one value case; "
                                + "use 'handle' for effect-only handling."));
            }
            match.setType(TypeDescriptor.ofNever());
            return TypeDescriptor.ofNever();
        }
        final var effectArmPatterns = new ArrayList<MatchPatternResolution>();
        final var fullyHandledEffects = new LinkedHashSet<TypeDescriptor>();
        Set<TypeDescriptor> scrutineeEffects = null;
        final TypeDescriptor scrutineeType;
        if (match.effectArms.isEmpty()) {
            scrutineeType = resolveMatchScrutineeType(context, match);
        } else {
            final var enclosingEffects = RaisedEffectFlow.beginHandledExpression(context);
            try {
                scrutineeType = resolveMatchScrutineeType(context, match);
                for (final var arm : match.effectArms) {
                    if (arm.effectType() instanceof TypeParameterDescriptor) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INVALID_EFFECT_HANDLER_FORM,
                                arm.keyword(),
                                "A handler case must name a concrete effect type."));
                    }
                    final var effect = TypeResolver.requireEffectType(context, arm.effectType(), arm.keyword());
                    arm.setResolvedEffectType(effect);
                    final var pattern = resolveMatchPattern(
                            context, arm.pattern(), effect, false, Set.of(), List.of(), MatchRootKind.SEALED);
                    effectArmPatterns.add(pattern);
                    if (armCoversDomain(arm.guard() != null, pattern)) {
                        fullyHandledEffects.add(effect);
                    }
                }
                scrutineeEffects =
                        context.frame.raisedEffects == null ? null : new LinkedHashSet<>(context.frame.raisedEffects);
            } finally {
                RaisedEffectFlow.endHandledExpression(context, enclosingEffects, fullyHandledEffects, match.keyword);
            }
        }
        reportShadowedEffectCases(context, match, effectArmPatterns);
        warnDeadEffectCases(context, match, scrutineeEffects);
        final var sealedBound = scrutineeType instanceof TypeParameterDescriptor parameter
                ? parameter.bounds().stream()
                        .filter(bound -> {
                            final var contract = context.contracts.get(bound.name());
                            return contract != null && contract.isSealed();
                        })
                        .findFirst()
                        .orElse(null)
                : null;
        final var matchDomainType = sealedBound == null ? scrutineeType : sealedBound;
        final var sealedContract = context.contracts.get(matchDomainType.name());
        final boolean sealedRoot = sealedContract != null && sealedContract.isSealed();
        final boolean arrayRoot = scrutineeType instanceof ArrayDescriptor;
        final boolean appliedRoot =
                !sealedRoot && match.arms.stream().anyMatch(arm -> hasAppliedPattern(arm.pattern()));
        final var scrutineeClass = context.classes.get(scrutineeType.name());
        final boolean dataClassRoot =
                !sealedRoot && scrutineeClass != null && scrutineeClass.dataClass() && !scrutineeClass.isEffect();
        final boolean productRoot = context.products.containsKey(scrutineeType.name());
        // A concrete class opts into direct-root matching by exposing at least one public pattern.
        // The root denotes that exact class; it does not create a closed family of subclasses.
        final boolean directClassRoot = !sealedRoot
                && !dataClassRoot
                && scrutineeClass != null
                && !scrutineeClass.isEffect()
                && scrutineeClass.patterns().stream().anyMatch(Stmt.Pattern::isPublic);
        final boolean literalRoot = isLiteralPatternType(scrutineeType);
        final boolean concreteLiteralRoot = isConcretePatternType(context, scrutineeType)
                && match.arms.stream().anyMatch(arm -> containsLiteralPattern(arm.pattern()));
        final MatchRootKind rootKind;
        if (sealedRoot) {
            rootKind = MatchRootKind.SEALED;
        } else if (arrayRoot) {
            rootKind = MatchRootKind.ARRAY;
        } else if (appliedRoot) {
            rootKind = MatchRootKind.APPLIED;
        } else if (dataClassRoot) {
            rootKind = MatchRootKind.DATA_CLASS;
        } else if (productRoot) {
            rootKind = MatchRootKind.PRODUCT;
        } else if (directClassRoot) {
            // An opted-in concrete class selects the direct-class root kind before literal mode, so
            // a nested literal inside such a case stays an ordinary nested pattern.
            rootKind = MatchRootKind.CONCRETE_CLASS;
        } else if (literalRoot && match.arms.stream().anyMatch(arm -> containsLiteralPattern(arm.pattern()))) {
            rootKind = MatchRootKind.LITERAL;
        } else if (concreteLiteralRoot) {
            rootKind = MatchRootKind.CONCRETE_LITERAL;
        } else if (match.arms.stream().anyMatch(arm -> containsAggregatePattern(arm.pattern()))) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_PATTERN,
                    match.keyword,
                    "A bracket pattern requires a product or data-class type or Array<T>; found " + scrutineeType
                            + "."));
            throw new IllegalStateException("Resolution errors must abort match resolution.");
        } else {
            context.diagnostics.abort(
                    new ResolutionError(
                            DiagnosticCatalog.INVALID_SEALED_CONTRACT_OR_MATCH,
                            match.keyword,
                            "Match expressions require a sealed contract, product type, data class, Array<T>, or literal match on a concrete non-open type."));
            throw new IllegalStateException("Resolution errors must abort match resolution.");
        }
        final var contractArguments = matchDomainType instanceof GenericDescriptor generic
                ? generic.typeParameters()
                : List.<TypeDescriptor>of();
        if (sealedRoot
                && contractArguments.size() != sealedContract.typeParameters().size()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_SEALED_CONTRACT_OR_MATCH,
                    match.keyword,
                    "The sealed contract type arguments could not be resolved."));
        }

        final var permittedNames = sealedRoot
                ? sealedContract.permittedClasses().stream()
                        .map(permitted -> permitted.name().lexeme())
                        .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new))
                : rootKind == MatchRootKind.PRODUCT
                                || rootKind == MatchRootKind.DATA_CLASS
                                || rootKind == MatchRootKind.CONCRETE_LITERAL
                                || rootKind == MatchRootKind.CONCRETE_CLASS
                        ? new LinkedHashSet<>(Set.of(scrutineeType.name()))
                        : new LinkedHashSet<String>();
        // Arms of a match over a concrete sum may name that sum's cases without qualification,
        // for both patterns and constructed values. The permission does not outlive the match.
        final var scrutineeSum = context.sums.get(matchDomainType.name());
        if (scrutineeSum != null) context.pushUnqualifiedSumCases(scrutineeSum);
        final var matchedNames = new LinkedHashSet<String>();
        final var coveredNames = new LinkedHashSet<String>();
        // Identities covered by an unguarded, total case. Alternatives of one OR-pattern union
        // their covered identities; distinct refutable cases never combine into a partition.
        final var coveredIdentities = new LinkedHashSet<TypeDescriptor>();
        final var matchedLiterals = new LinkedHashSet<LiteralPatternKey>();
        boolean wildcardSeen = false;
        boolean rootCovered = false;
        final var incomingFlow = context.frame.flowState.copy();
        final var scrutineeOrigin = context.scopedFlow.originOf(match.scrutinee);
        final var armFlows = new ArrayList<FlowState>();
        final var armOrigins = new ArrayList<ScopedFlow.Origin>();
        final var armExpressions = new ArrayList<Expr>();
        TypeDescriptor resultType = null;

        for (final var arm : match.arms) {
            if (rootCovered) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_SEALED_CONTRACT_OR_MATCH,
                        arm.keyword(),
                        rootKind == MatchRootKind.ARRAY
                                ? "A match case follows a total array pattern and is unreachable."
                                : "A match case follows an irrefutable case and is unreachable."));
            }
            if (wildcardSeen) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_SEALED_CONTRACT_OR_MATCH,
                        arm.keyword(),
                        rootKind == MatchRootKind.ARRAY
                                ? "A match case follows a total array pattern and is unreachable."
                                : "A match case after '_' is unreachable."));
            }
            final var pattern = resolveMatchPattern(
                    context, arm.pattern(), scrutineeType, true, permittedNames, contractArguments, rootKind);
            if (!arm.pattern().wildcard() && !pattern.coveredIdentities().isEmpty()) {
                if (pattern.coveredIdentities().stream().anyMatch(coveredIdentities::contains)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_SEALED_CONTRACT_OR_MATCH,
                            arm.keyword(),
                            "An applied match case with the same exact identity "
                                    + "follows an unguarded case and is unreachable."));
                }
            } else if (!arm.pattern().wildcard()
                    && pattern.matchedType() != null
                    && coveredNames.contains(pattern.matchedType().name())) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_SEALED_CONTRACT_OR_MATCH,
                        arm.keyword(),
                        "A match case for '" + pattern.matchedType().name()
                                + "' follows an unguarded case and is unreachable."));
            }
            if (!java.util.Collections.disjoint(matchedLiterals, pattern.coveredLiterals())) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_SEALED_CONTRACT_OR_MATCH,
                        arm.keyword(),
                        "A literal match case is duplicated and unreachable."));
            }
            if (arm.pattern().wildcard()) {
                if (arm.guard() != null) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_SEALED_CONTRACT_OR_MATCH,
                            arm.keyword(),
                            "A wildcard match case cannot have a guard."));
                }
                wildcardSeen = true;
                rootCovered = true;
            }

            context.frame.flowState = incomingFlow.copy();
            if (!pattern.openingBinders().isEmpty()) {
                context.pushOpeningScope(pattern.openingBinders());
            }
            beginScope(context);
            try {
                for (final var binding : pattern.bindings().values()) {
                    declare(
                            context,
                            new Stmt.Var(binding.name(), binding.type(), null, BindingMutability.IMMUTABLE, false),
                            binding.name(),
                            binding.type(),
                            BindingMutability.IMMUTABLE);
                    define(context, binding.name());
                    if (scrutineeOrigin != null) {
                        context.frame.flowState.putScopedOrigin(binding.name(), scrutineeOrigin);
                    }
                }
                if (arm.guard() != null) {
                    final var guardType = resolve(context, arm.guard());
                    ensureAssignable(context, TypeDescriptor.ofBoolean(), guardType, arm.keyword());
                }
                final var armResultType = resolve(context, arm.expression());
                armOrigins.add(context.scopedFlow.originOf(arm.expression()));
                armExpressions.add(arm.expression());
                resultType = resultType == null
                        ? armResultType
                        : ensureCommonParent(context, arm.keyword(), resultType, armResultType);
                var armFlow = context.frame.flowState.copy();
                if (arm.guard() != null) armFlow = FlowState.join(incomingFlow, armFlow);
                armFlows.add(armFlow);
            } finally {
                endScope(context);
                if (!pattern.openingBinders().isEmpty()) context.popOpeningScope();
            }
            // A guarded arm does not cover the case for later arms.
            if (arm.guard() == null && (pattern.irrefutable() || pattern.identityTotal())) {
                if (pattern.matchedType() != null)
                    coveredNames.add(pattern.matchedType().name());
            }
            if (arm.guard() == null) {
                matchedNames.addAll(pattern.coveredClasses());
                coveredIdentities.addAll(pattern.coveredIdentities());
                matchedLiterals.addAll(pattern.coveredLiterals());
                if (rootKind == MatchRootKind.APPLIED || rootKind == MatchRootKind.ARRAY) {
                    rootCovered = pattern.irrefutable();
                } else if (rootKind == MatchRootKind.SEALED && matchedNames.containsAll(permittedNames)
                        || (rootKind == MatchRootKind.PRODUCT
                                        || rootKind == MatchRootKind.DATA_CLASS
                                        || rootKind == MatchRootKind.CONCRETE_LITERAL
                                        || rootKind == MatchRootKind.CONCRETE_CLASS)
                                && matchedNames.contains(scrutineeType.name())
                        || rootKind == MatchRootKind.LITERAL
                                && TypeDescriptor.ofBoolean().equals(scrutineeType)
                                && matchedLiterals.containsAll(Set.of(
                                        new LiteralPatternKey(TypeDescriptor.ofBoolean(), true),
                                        new LiteralPatternKey(TypeDescriptor.ofBoolean(), false)))) {
                    rootCovered = true;
                }
            }
        }

        if (scrutineeSum != null) context.popUnqualifiedSumCases();

        if (!rootCovered) {
            final var missing = rootKind == MatchRootKind.SEALED
                    ? permittedNames.stream()
                            .filter(name -> !matchedNames.contains(name))
                            .map(Resolver::simpleName)
                            .collect(java.util.stream.Collectors.joining(", "))
                    : rootKind == MatchRootKind.LITERAL
                                    && TypeDescriptor.ofBoolean().equals(scrutineeType)
                            ? "true, false"
                            : rootKind == MatchRootKind.APPLIED
                                    ? "a wildcard or a statically total application"
                                    : rootKind == MatchRootKind.ARRAY
                                            ? "a wildcard, a binding, or `[...rest]` for `Array<T>`"
                                            : rootKind == MatchRootKind.DATA_CLASS
                                                    ? "a wildcard or a total data-class pattern"
                                                    : rootKind == MatchRootKind.CONCRETE_CLASS
                                                            ? "a wildcard or a total class pattern"
                                                            : "a wildcard or total pattern";
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_SEALED_CONTRACT_OR_MATCH,
                    match.keyword,
                    "Non-exhaustive match; missing cases: " + missing + "."));
        }

        final var policyFlows = new ArrayList<FlowState>();
        if (!match.effectArms.isEmpty()) {
            for (int index = 0; index < match.effectArms.size(); index++) {
                final var arm = match.effectArms.get(index);
                final var pattern = effectArmPatterns.get(index);
                final var isPolicyArm = arm.resumeBinding() != null;
                context.frame.flowState = incomingFlow.copy();
                context.symbols.beginScope();
                try {
                    for (final var binding : pattern.bindings().values()) {
                        context.symbols.declareSymbol(
                                SYNTHETIC_VAR, binding.name(), binding.type(), BindingMutability.IMMUTABLE);
                        context.symbols.define(binding.name());
                    }
                    if (arm.suppressedBinding() != null) {
                        final var suppressedType =
                                TypeDescriptor.arrayOf(TypeDescriptor.ofAny().toNullable());
                        context.symbols.declareSymbol(
                                SYNTHETIC_VAR, arm.suppressedBinding(), suppressedType, BindingMutability.IMMUTABLE);
                        context.symbols.define(arm.suppressedBinding());
                    }
                    if (arm.guard() != null) {
                        final var guardType = resolve(context, arm.guard());
                        ensureAssignable(context, TypeDescriptor.ofBoolean(), guardType, arm.keyword());
                    }
                    bindResumeToken(context, arm, scrutineeType);
                    final var armResultType = resolve(context, arm.expression());
                    if (isPolicyArm) {
                        policyFlows.add(context.frame.flowState.copy());
                    } else {
                        resultType = resultType == null
                                ? armResultType
                                : ensureCommonParent(context, arm.keyword(), resultType, armResultType);
                        armOrigins.add(context.scopedFlow.originOf(arm.expression()));
                        armExpressions.add(arm.expression());
                        armFlows.add(context.frame.flowState.copy());
                    }
                } finally {
                    context.symbols.endScope();
                }
            }
            final var resumingArms = new ArrayList<Expr.HandleArm>();
            for (final var arm : match.effectArms) {
                if (arm.resumeBinding() == null || arm.resumeTokenType() == null) continue;
                resumingArms.add(arm);
                if (!isExactLevel2Resume(context, arm, arm.resumeBinding())) {
                    final var uses = context.referenceUses(arm.resumeBinding());
                    final var where = uses.isEmpty() ? arm.resumeBinding() : uses.getFirst();
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_EFFECT_HANDLER_FORM,
                            where,
                            "A match effect case accepts only a single tail '"
                                    + arm.resumeBinding().lexeme()
                                    + ".resume(value)' policy arm; general continuation capture "
                                    + "belongs to inline 'handle'."));
                    continue;
                }
                final var tail = resolvedTailResume(context, arm, arm.resumeBinding());
                if (tail == null) {
                    arm.setTailResumeArgument(null);
                    arm.setTailTransfer(false);
                    continue;
                }
                arm.setTailResumeArgument(tail.argument());
                arm.setTailTransfer(false);
                tail.call().setContinuationResume(false);
            }
            if (!resumingArms.isEmpty()) {
                match.setFrameHandler(synthesizeMatchFrameHandler(match.keyword, resumingArms));
            }
        }

        var joinedFlow = FlowState.unreachable();
        for (final var armFlow : armFlows) joinedFlow = FlowState.join(joinedFlow, armFlow);
        for (final var policyFlow : policyFlows) joinedFlow = FlowState.join(joinedFlow, policyFlow);
        context.frame.flowState = joinedFlow;
        context.scopedFlow.joinBranchOrigins(match, match.keyword, armOrigins.toArray(ScopedFlow.Origin[]::new));
        context.affinityFlow.joinBranchResults(match, armExpressions.toArray(Expr[]::new));
        match.setType(resultType);
        return resultType;
    }

    private static TypeDescriptor resolveMatchScrutineeType(final ResolutionContext context, final Expr.Match match) {
        var scrutineeType = resolve(context, match.scrutinee);
        if (scrutineeType instanceof ReferenceDescriptor reference) {
            scrutineeType = reference.baseType();
        }
        if (scrutineeType instanceof NullableDescriptor) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.NULLABLE_VALUE_REQUIRES_HANDLING,
                    match.keyword,
                    "Matching nullable values is not supported; prove the value non-null first."));
        }
        if (scrutineeType.isNullableTypeParameter()) {
            requireNullCheckForTypeParameter(context, match.scrutinee, scrutineeType, match.keyword);
        }
        return scrutineeType;
    }

    private static void reportShadowedEffectCases(
            final ResolutionContext context, final Expr.Match match, final List<MatchPatternResolution> patterns) {
        for (int index = 0; index < match.effectArms.size(); index++) {
            final var arm = match.effectArms.get(index);
            final var label = arm.resolvedEffectType();
            if (label == null) continue;
            for (int prior = 0; prior < index; prior++) {
                final var earlier = match.effectArms.get(prior);
                if (earlier.resolvedEffectType() == null
                        || !earlier.resolvedEffectType().equals(label)) continue;
                if (!armCoversDomain(earlier.guard() != null, patterns.get(prior))) continue;
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.SHADOWED_EFFECT_CASE,
                        arm.keyword(),
                        "An effect case for '" + TypeFormatter.format(label)
                                + "' is shadowed by an earlier unguarded irrefutable case for the "
                                + "same effect and is unreachable."));
                break;
            }
        }
    }

    private static void warnDeadEffectCases(
            final ResolutionContext context, final Expr.Match match, final Set<TypeDescriptor> scrutineeEffects) {
        if (scrutineeEffects == null) return;
        final var normalized = EffectRows.normalize(List.copyOf(scrutineeEffects));
        if (EffectRows.containsRowVariable(normalized)
                || normalized.stream().anyMatch(effect -> effect instanceof TypeParameterDescriptor)) {
            return;
        }
        final var fixed = EffectRows.fixedLabels(normalized);
        for (final var arm : match.effectArms) {
            final var label = arm.resolvedEffectType();
            if (label == null || EffectSubtyping.TOP_EFFECT.equals(label.name())) continue;
            if (fixed.contains(label)) continue;
            context.diagnostics.lint(
                    arm.keyword(),
                    DiagnosticCatalog.DEAD_EFFECT_CASE,
                    "Dead effect case: the scrutinee's closed effect row cannot perform '" + TypeFormatter.format(label)
                            + "'.");
        }
    }

    private static Expr synthesizeMatchFrameHandler(final Token keyword, final List<Expr.HandleArm> resumingArms) {
        final var carrier =
                new Token(com.maruseron.zeron.scan.TokenType.IDENTIFIER, "$zeron$frame$carrier", null, keyword.span());
        final var dispatch = new Expr.HandlerDispatch(keyword, carrier, List.copyOf(resumingArms));
        dispatch.setType(TypeDescriptor.ofAny());
        final var implementation = new Expr.Lambda(
                keyword, List.of(carrier), List.of(new Stmt.Return(dispatch, keyword)), TypeDescriptor.ofInfer());
        final var frame = new Expr.HandlerLiteral(keyword, List.copyOf(resumingArms), implementation);
        final var effects =
                resumingArms.stream().map(Expr.HandleArm::resolvedEffectType).toList();
        frame.setType(TypeDescriptor.handlerOf(TypeDescriptor.ofAny(), effects, List.of()));
        return frame;
    }

    private enum MatchRootKind {
        SEALED,
        ARRAY,
        APPLIED,
        PRODUCT,
        DATA_CLASS,
        CONCRETE_CLASS,
        LITERAL,
        CONCRETE_LITERAL
    }

    private record LiteralPatternKey(TypeDescriptor type, Object value) {}

    /// Whether a match arm selects by an applied class or product identity rather than by its
    /// erased class. Nested patterns remain static; only the top-level pattern is considered.
    private static boolean hasAppliedPattern(final Expr.MatchPattern pattern) {
        if (!pattern.alternatives().isEmpty()) {
            return pattern.alternatives().stream().anyMatch(ExpressionFlowResolver::hasAppliedPattern);
        }
        return pattern.type() instanceof GenericDescriptor;
    }

    private static boolean containsErasedAppliedTarget(final TypeDescriptor type) {
        return switch (type) {
            case TypeProjectionDescriptor _,
                    CapturedTypeDescriptor _,
                    FunctionDescriptor _,
                    AnyDescriptor _,
                    InferDescriptor _ -> true;
            case GenericDescriptor generic ->
                generic.typeParameters().stream().anyMatch(ExpressionFlowResolver::containsErasedAppliedTarget);
            case NullableDescriptor nullable -> containsErasedAppliedTarget(nullable.baseType());
            case ReferenceDescriptor reference -> containsErasedAppliedTarget(reference.baseType());
            case ArrayDescriptor array -> containsErasedAppliedTarget(array.elementType());
            default -> false;
        };
    }

    private static void validateAppliedMatchTarget(
            final ResolutionContext context,
            final TypeDescriptor inputType,
            final GenericDescriptor target,
            final Token keyword) {
        if (containsErasedAppliedTarget(target)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_SEALED_CONTRACT_OR_MATCH,
                    keyword,
                    "An applied match target cannot contain a wildcard, projection, "
                            + "function type, or erased component."));
        }
        final boolean staticallyIdentical = target.equals(inputType);
        if (!staticallyIdentical && !TypeDescriptor.hasRuntimeDescriptorSource(inputType)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_SEALED_CONTRACT_OR_MATCH,
                    keyword,
                    "An applied match pattern requires a descriptor-backed scrutinee: "
                            + "a closed application, a `reified` type parameter, or a reified "
                            + "anonymous existential."));
        }
        if (!staticallyIdentical && !TypeDescriptor.isClosedDescriptorType(target)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_SEALED_CONTRACT_OR_MATCH,
                    keyword,
                    "An applied match target must be closed or statically identical "
                            + "to the scrutinee application."));
        }
        if (inputType instanceof GenericDescriptor source && !source.name().equals(target.name())) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_SEALED_CONTRACT_OR_MATCH,
                    keyword,
                    "Applied match case '" + target.name() + "' can never match a '" + source.name() + "' scrutinee."));
        }
        if (!staticallyIdentical
                && TypeDescriptor.isClosedDescriptorType(inputType)
                && TypeDescriptor.isClosedDescriptorType(target)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_SEALED_CONTRACT_OR_MATCH,
                    keyword,
                    "Applied match case '" + target.name()
                            + "' is statically impossible for a '" + inputType.name()
                            + "' scrutinee."));
        }
    }

    private static boolean isLiteralPatternType(final TypeDescriptor type) {
        return type instanceof IntDescriptor
                || type instanceof CharDescriptor
                || type instanceof LongDescriptor
                || type instanceof BooleanDescriptor
                || type instanceof StringDescriptor;
    }

    private static boolean isConcretePatternType(final ResolutionContext context, final TypeDescriptor type) {
        if (!(type instanceof NominalDescriptor || type instanceof GenericDescriptor)) return false;
        final var declaration = context.classes.get(type.name());
        return declaration != null && !declaration.isEffect();
    }

    private static boolean containsLiteralPattern(final Expr.MatchPattern pattern) {
        if (pattern.literal() != null) return true;
        return pattern.alternatives().stream().anyMatch(ExpressionFlowResolver::containsLiteralPattern)
                || pattern.arguments().stream().anyMatch(ExpressionFlowResolver::containsLiteralPattern);
    }

    private static boolean containsAggregatePattern(final Expr.MatchPattern pattern) {
        if (pattern.aggregatePattern()) return true;
        return pattern.alternatives().stream().anyMatch(ExpressionFlowResolver::containsAggregatePattern)
                || pattern.arguments().stream().anyMatch(ExpressionFlowResolver::containsAggregatePattern);
    }

    private record MatchBinding(Token name, TypeDescriptor type) {}

    /// Whether an arm's pattern covers the whole value or effect it tests. Guards are opaque, so
    /// a guarded arm never establishes coverage. `match` exhaustiveness and effect-handler
    /// completeness share this single rule.
    private static boolean armCoversDomain(final boolean guarded, final MatchPatternResolution pattern) {
        return !guarded && pattern.irrefutable();
    }

    /// One alternative's resolved pattern.
    ///
    /// `identityTotal` is a per-alternative bit meaning "this alternative's applied-identity test
    /// always succeeds". `coveredIdentities` is the set of exact applications the alternative
    /// covers, which a single bit and a single `matchedType` cannot express across OR-alternatives.
    private record MatchPatternResolution(
            Map<String, MatchBinding> bindings,
            Set<String> coveredClasses,
            Set<LiteralPatternKey> coveredLiterals,
            boolean irrefutable,
            boolean identityTotal,
            Set<TypeDescriptor> coveredIdentities,
            TypeDescriptor matchedType,
            List<TypeParameterDescriptor> openingBinders) {
        MatchPatternResolution(
                final Map<String, MatchBinding> bindings,
                final Set<String> coveredClasses,
                final Set<LiteralPatternKey> coveredLiterals,
                final boolean irrefutable,
                final TypeDescriptor matchedType) {
            this(bindings, coveredClasses, coveredLiterals, irrefutable, irrefutable, matchedType, List.of());
        }

        MatchPatternResolution(
                final Map<String, MatchBinding> bindings,
                final Set<String> coveredClasses,
                final Set<LiteralPatternKey> coveredLiterals,
                final boolean irrefutable,
                final boolean identityTotal,
                final TypeDescriptor matchedType) {
            this(bindings, coveredClasses, coveredLiterals, irrefutable, identityTotal, matchedType, List.of());
        }

        MatchPatternResolution(
                final Map<String, MatchBinding> bindings,
                final Set<String> coveredClasses,
                final Set<LiteralPatternKey> coveredLiterals,
                final boolean irrefutable,
                final boolean identityTotal,
                final TypeDescriptor matchedType,
                final List<TypeParameterDescriptor> openingBinders) {
            this(
                    bindings,
                    coveredClasses,
                    coveredLiterals,
                    irrefutable,
                    identityTotal,
                    identityCoverage(identityTotal, matchedType),
                    matchedType,
                    openingBinders);
        }

        /// The exact identity a total applied test covers. An unapplied generic target that adopts
        /// the scrutinee's application carries that application as its matched type, so it is
        /// covered here as well.
        private static Set<TypeDescriptor> identityCoverage(
                final boolean identityTotal, final TypeDescriptor matchedType) {
            return identityTotal && matchedType instanceof GenericDescriptor ? Set.of(matchedType) : Set.of();
        }
    }

    private static MatchPatternResolution resolveAggregatePattern(
            final ResolutionContext context,
            final Expr.MatchPattern pattern,
            final TypeDescriptor inputType,
            final boolean root,
            final Set<String> permittedNames,
            final List<TypeDescriptor> contractArguments,
            final MatchRootKind rootKind) {
        final var valueType = inputType instanceof ReferenceDescriptor reference ? reference.baseType() : inputType;
        if (valueType instanceof NullableDescriptor) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_PATTERN,
                    pattern.keyword(),
                    "A bracket pattern requires a non-null product, data-class, or Array<T> value."));
        }
        if (valueType instanceof ArrayDescriptor arrayType) {
            return resolveArrayPattern(context, pattern, arrayType, root, permittedNames, contractArguments, rootKind);
        }
        if (valueType instanceof NominalDescriptor || valueType instanceof GenericDescriptor) {
            final var className = valueType.name();
            final var declaration = context.classes.get(className);
            final boolean productShape = context.products.containsKey(className)
                    || declaration != null && declaration.dataClass() && !declaration.isEffect();
            if (productShape) {
                final var typeToken = new Token(
                        TokenType.IDENTIFIER,
                        valueType.name(),
                        null,
                        pattern.keyword().span());
                final var synthetic = new Expr.MatchPattern(
                        typeToken,
                        valueType,
                        null,
                        pattern.arguments(),
                        null,
                        pattern.alias(),
                        false,
                        List.of(),
                        null,
                        true,
                        List.of());
                final var resolution = resolveMatchPattern(
                        context, synthetic, inputType, root, permittedNames, contractArguments, rootKind);
                pattern.resolve(synthetic.declaration(), synthetic.resolvedType(), synthetic.legacyProperty());
                pattern.setResolvedPatternTypes(synthetic.declaredPatternType(), synthetic.resolvedPatternType());
                pattern.markProductPattern();
                return resolution;
            }
        }
        context.diagnostics.abort(new ResolutionError(
                DiagnosticCatalog.INVALID_PATTERN,
                pattern.keyword(),
                "A bracket pattern requires a product or data-class type or Array<T>; found " + inputType + "."));
        throw new IllegalStateException("Resolution errors must abort aggregate pattern resolution.");
    }

    private static MatchPatternResolution resolveArrayPattern(
            final ResolutionContext context,
            final Expr.MatchPattern pattern,
            final ArrayDescriptor arrayType,
            final boolean root,
            final Set<String> permittedNames,
            final List<TypeDescriptor> contractArguments,
            final MatchRootKind rootKind) {
        pattern.resolve(null, arrayType, false);
        final var bindings = new LinkedHashMap<String, MatchBinding>();
        if (pattern.alias() != null) addPatternBinding(context, bindings, pattern.alias(), arrayType);
        boolean refutable = false;
        for (final var argument : pattern.arguments()) {
            final var nested = resolveMatchPattern(
                    context, argument, arrayType.elementType(), false, permittedNames, contractArguments, rootKind);
            mergePatternBindings(context, bindings, nested.bindings(), argument.keyword());
            refutable |= !nested.irrefutable();
        }
        if (pattern.restBinding() != null) {
            final var restType = new ReferenceDescriptor(arrayType);
            pattern.setRestBindingType(restType);
            addPatternBinding(context, bindings, pattern.restBinding(), restType);
        }
        final boolean irrefutable = pattern.arguments().isEmpty() && pattern.restBinding() != null;
        return new MatchPatternResolution(bindings, Set.of(), Set.of(), irrefutable, false, arrayType);
    }

    private static MatchPatternResolution resolveMatchPattern(
            final ResolutionContext context,
            final Expr.MatchPattern pattern,
            final TypeDescriptor inputType,
            final boolean root,
            final Set<String> permittedNames,
            final List<TypeDescriptor> contractArguments,
            final MatchRootKind rootKind) {
        if (!pattern.alternatives().isEmpty()) {
            pattern.resolve(null, inputType, false);
            final var alternatives = pattern.alternatives().stream()
                    .map(alternative -> resolveMatchPattern(
                            context, alternative, inputType, root, permittedNames, contractArguments, rootKind))
                    .toList();
            final var first = alternatives.getFirst();
            final var names = first.bindings().keySet();
            final var covered = new LinkedHashSet<String>();
            final var coveredLiterals = new LinkedHashSet<LiteralPatternKey>();
            final var coveredIdentities = new LinkedHashSet<TypeDescriptor>();
            boolean irrefutable = false;
            for (int i = 0; i < alternatives.size(); i++) {
                final var alternative = alternatives.get(i);
                if (!alternative.bindings().keySet().equals(names)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_PATTERN,
                            pattern.keyword(),
                            "Every OR-pattern alternative must bind the same names."));
                }
                for (final var name : names) {
                    final var firstBinding = first.bindings().get(name);
                    final var otherBinding = alternative.bindings().get(name);
                    if (!context.typeCompatibility.canAssign(firstBinding.type(), otherBinding.type())
                            || !context.typeCompatibility.canAssign(otherBinding.type(), firstBinding.type())) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INVALID_PATTERN,
                                otherBinding.name(),
                                "OR-pattern bindings must have compatible types."));
                    }
                }
                covered.addAll(alternative.coveredClasses());
                coveredLiterals.addAll(alternative.coveredLiterals());
                coveredIdentities.addAll(alternative.coveredIdentities());
                irrefutable |= alternative.irrefutable();
            }
            return new MatchPatternResolution(
                    first.bindings(),
                    covered,
                    coveredLiterals,
                    irrefutable,
                    irrefutable,
                    coveredIdentities,
                    inputType,
                    List.of());
        }

        if (pattern.aggregatePattern()) {
            return resolveAggregatePattern(
                    context, pattern, inputType, root, permittedNames, contractArguments, rootKind);
        }

        if (pattern.literal() != null) {
            final var literalType = pattern.literal().getType();
            if (!isLiteralPatternType(literalType)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_PATTERN,
                        pattern.keyword(),
                        literalType instanceof FloatDescriptor
                                ? "Floating-point literal patterns are not supported."
                                : "Literal patterns currently support only Int, Long, Char, Boolean, "
                                        + "and String."));
            }
            final var valueType = inputType instanceof ReferenceDescriptor reference ? reference.baseType() : inputType;
            if (valueType instanceof NullableDescriptor || !literalType.equals(valueType)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_PATTERN,
                        pattern.keyword(),
                        "A literal pattern must have the same non-null type as the matched value."));
            }
            pattern.resolve(null, valueType, false);
            final var bindings = new LinkedHashMap<String, MatchBinding>();
            if (pattern.alias() != null) addPatternBinding(context, bindings, pattern.alias(), valueType);
            final var literal = pattern.literal();
            return new MatchPatternResolution(
                    bindings, Set.of(), Set.of(new LiteralPatternKey(literalType, literal.value)), false, valueType);
        }

        if (pattern.wildcard()) {
            pattern.resolve(null, inputType, false);
            return new MatchPatternResolution(Map.of(), root ? permittedNames : Set.of(), Set.of(), true, inputType);
        }
        if (pattern.binding() != null) {
            pattern.resolve(null, inputType, false);
            final var bindings = new LinkedHashMap<String, MatchBinding>();
            addPatternBinding(context, bindings, pattern.binding(), inputType);
            return new MatchPatternResolution(bindings, Set.of(), Set.of(), true, inputType);
        }
        final TypeDescriptor patternType;
        if (pattern.type() == null && pattern.extractor() != null) {
            final var sumType =
                    findUnqualifiedPatternSum(context, inputType, root, permittedNames, pattern.extractor());
            if (sumType != null) {
                patternType = sumType;
            } else {
                final var resolvedName = MemberInteropResolver.resolveClassName(
                        context, pattern.extractor().lexeme(), pattern.extractor());
                if (resolvedName == null) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.NAME_NOT_FOUND,
                            pattern.extractor(),
                            "Unknown product type '" + pattern.extractor().lexeme() + "'."));
                }
                patternType = TypeDescriptor.ofName(resolvedName);
            }
        } else if (pattern.type() == null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_PATTERN,
                    pattern.keyword(),
                    "Expected a type, binding, or wildcard pattern."));
            throw new IllegalStateException("Unreachable after reporting an invalid match pattern.");
        } else {
            patternType = resolveStarImportedPatternType(context, pattern);
        }

        final var effectiveInputType =
                inputType instanceof ReferenceDescriptor reference ? reference.baseType() : inputType;
        final var resolvedPatternType = patternType;
        final var positionalDataClass = pattern.productPattern()
                && resolvedPatternType instanceof NominalDescriptor
                && resolvedPatternType.name() != null
                && context.classes.get(resolvedPatternType.name()) != null
                && context.classes.get(resolvedPatternType.name()).dataClass();
        final var productPatternType = pattern.productPattern()
                        && (context.products.containsKey(resolvedPatternType.name()) || positionalDataClass)
                        && resolvedPatternType instanceof NominalDescriptor
                        && effectiveInputType instanceof GenericDescriptor applied
                        && applied.name().equals(resolvedPatternType.name())
                ? effectiveInputType
                : resolvedPatternType;
        final var patternTypeForResolution = productPatternType;
        if (root
                && rootKind == MatchRootKind.APPLIED
                && pattern.type() != null
                && !(patternTypeForResolution instanceof GenericDescriptor)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_SEALED_CONTRACT_OR_MATCH,
                    pattern.keyword(),
                    "An applied match case must write a closed application; "
                            + "an unapplied generic class is not an exact target."));
        }
        if (root
                && rootKind == MatchRootKind.APPLIED
                && patternTypeForResolution instanceof GenericDescriptor appliedTarget) {
            validateAppliedMatchTarget(context, effectiveInputType, appliedTarget, pattern.keyword());
        }
        final var sum = pattern.extractor() == null ? null : context.sums.get(patternTypeForResolution.name());
        if (sum == null) TypeResolver.validateType(context, patternTypeForResolution, pattern.keyword());
        if (patternTypeForResolution instanceof NullableDescriptor
                || patternTypeForResolution instanceof ReferenceDescriptor) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_SEALED_CONTRACT_OR_MATCH,
                    pattern.keyword(),
                    "Match case types must be non-null class types."));
        }
        if (sum != null && pattern.extractor() != null) {
            if (!root && !patternTypeForResolution.name().equals(inputType.name())
                    || patternTypeForResolution instanceof GenericDescriptor applied
                            && inputType instanceof GenericDescriptor input
                            && !applied.typeParameters().equals(input.typeParameters())) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_PATTERN,
                        pattern.keyword(),
                        "Nested sum patterns must match the extracted sum type."));
            }
            final var sumCase = sum.cases().stream()
                    .filter(candidate ->
                            candidate.name().lexeme().equals(pattern.extractor().lexeme()))
                    .findFirst()
                    .orElse(null);
            if (sumCase == null) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_PATTERN,
                        pattern.extractor(),
                        "Unknown case '" + pattern.extractor().lexeme() + "' for sum '"
                                + sum.name().lexeme() + "'."));
            }
            final var caseName = sum.generatedCaseName(sumCase);
            if (root && !permittedNames.contains(caseName)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_PATTERN,
                        pattern.keyword(),
                        "Sum case '" + pattern.extractor().lexeme()
                                + "' is not permitted by the matched sealed contract."));
            }
            final var patternArguments = patternTypeForResolution instanceof GenericDescriptor generic
                    ? generic.typeParameters()
                    : List.<TypeDescriptor>of();
            final var inputArguments = inputType instanceof GenericDescriptor generic
                            && inputType.name().equals(sum.name().lexeme())
                    ? generic.typeParameters()
                    : List.<TypeDescriptor>of();
            final var expectedSumArguments = !inputArguments.isEmpty()
                    ? inputArguments
                    : root && !contractArguments.isEmpty() ? contractArguments : patternArguments;
            if (!patternArguments.isEmpty() && !patternArguments.equals(expectedSumArguments)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_PATTERN,
                        pattern.keyword(),
                        "Case type arguments must match the scrutinee sum arguments."));
            }
            if (pattern.alias() != null
                    || pattern.arguments().size() != sumCase.payloads().size()) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                        pattern.extractor(),
                        "Sum case expects " + sumCase.payloads().size()
                                + " payload patterns and does not support an alias."));
            }
            final TypeDescriptor appliedSumType = expectedSumArguments.isEmpty()
                    ? TypeDescriptor.ofName(sum.name().lexeme())
                    : TypeDescriptor.genericOf(TypeDescriptor.ofName(sum.name().lexeme()), expectedSumArguments);
            final var declaredCaseParameters = sumCase.typeParameters();
            if (!pattern.caseParameters().isEmpty() && declaredCaseParameters.isEmpty()) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                        pattern.extractor(),
                        "Sum case '" + sumCase.name().lexeme() + "' does not declare case-local type parameters."));
            }
            if (!pattern.caseParameters().isEmpty()
                    && pattern.caseParameters().size() != declaredCaseParameters.size()) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                        pattern.extractor(),
                        "Sum case '" + sumCase.name().lexeme() + "' expects "
                                + declaredCaseParameters.size() + " case-local binders, found "
                                + pattern.caseParameters().size() + "."));
            }
            final var caseBinders = new ArrayList<TypeParameterDescriptor>();
            for (int index = 0; index < declaredCaseParameters.size(); index++) {
                final var declared = declaredCaseParameters.get(index);
                final var binder = index < pattern.caseParameters().size()
                        ? pattern.caseParameters().get(index)
                        : new TypeParameterDescriptor(
                                context.scopeIds.nextTypeParameterScopeId(),
                                declared.name(),
                                List.of(),
                                false,
                                TypeParameterDescriptor.Variance.INVARIANT,
                                declared.admitsNullableArguments(),
                                false,
                                false,
                                declared.admitsMutableArguments());
                binder.initializeOpening(
                        null, List.of(), declared.admitsNullableArguments(), declared.admitsMutableArguments());
                caseBinders.add(binder);
            }
            final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>(
                    TypeResolver.substitutionsFor(context, sum.typeParameters(), appliedSumType));
            for (int index = 0; index < declaredCaseParameters.size(); index++) {
                substitutions.put(declaredCaseParameters.get(index), caseBinders.get(index));
            }
            final var bindings = new LinkedHashMap<String, MatchBinding>();
            boolean refutable = false;
            final var openingBinders = new ArrayList<TypeParameterDescriptor>();
            for (int index = 0; index < sumCase.payloads().size(); index++) {
                final var argument = pattern.arguments().get(index);
                final var payloadType = TypeSubstitution.substitute(
                        sumCase.payloads().get(index).type(), substitutions);
                final var nested = resolveMatchPattern(
                        context, argument, payloadType, false, permittedNames, contractArguments, rootKind);
                mergePatternBindings(context, bindings, nested.bindings(), argument.keyword());
                openingBinders.addAll(nested.openingBinders());
                refutable |= !nested.irrefutable();
            }
            openingBinders.addAll(caseBinders);
            final var caseTypeArguments = new ArrayList<TypeDescriptor>(expectedSumArguments);
            caseTypeArguments.addAll(caseBinders);
            final var caseType = caseTypeArguments.isEmpty()
                    ? TypeDescriptor.ofName(caseName)
                    : TypeDescriptor.genericOf(TypeDescriptor.ofName(caseName), caseTypeArguments);
            pattern.resolve(null, caseType, false);
            pattern.markSumCase();
            context.recordReference(pattern.extractor(), sumCase.name(), caseType);
            return new MatchPatternResolution(
                    bindings,
                    root && !refutable ? Set.of(caseName) : Set.of(),
                    Set.of(),
                    !refutable,
                    !refutable,
                    caseType,
                    List.copyOf(openingBinders));
        }
        final var effectProduct =
                pattern.productPattern() ? context.classes.get(patternTypeForResolution.name()) : null;
        if (pattern.productPattern() && effectProduct != null && effectProduct.isEffect()) {
            final var properties = effectProduct.properties();
            if (pattern.type() != null && pattern.extractor() != null
                    || pattern.arguments().size() != properties.size()) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                        pattern.keyword(),
                        "Effect payload pattern expects " + properties.size() + " component patterns."));
            }
            if (properties.stream().anyMatch(property -> !property.isPublic())) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INACCESSIBLE_DECLARATION,
                        pattern.keyword(),
                        "Effect payload patterns require public properties."));
            }
            TypeResolver.validateType(context, patternTypeForResolution, pattern.keyword());
            if (root && rootKind != MatchRootKind.APPLIED) {
                final var classArguments = patternTypeForResolution instanceof GenericDescriptor generic
                        ? generic.typeParameters()
                        : List.<TypeDescriptor>of();
                if (!permittedNames.contains(patternTypeForResolution.name())
                        || !classArguments.equals(contractArguments)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_PATTERN,
                            pattern.keyword(),
                            "Effect payload pattern type must match the handled effect."));
                }
            } else if (!root && !context.typeCompatibility.canTypeTest(inputType, patternTypeForResolution)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_PATTERN,
                        pattern.keyword(),
                        "Nested effect payload pattern is incompatible with its extracted value."));
            }
            pattern.resolve(null, patternTypeForResolution, false);
            final var bindings = new LinkedHashMap<String, MatchBinding>();
            if (pattern.alias() != null) {
                final var aliasType =
                        effectProduct.isEffect() && context.effectHierarchy.hasState(patternTypeForResolution.name())
                                ? new ReferenceDescriptor(patternTypeForResolution)
                                : patternTypeForResolution;
                addPatternBinding(context, bindings, pattern.alias(), aliasType);
            }
            final var substitutions =
                    TypeResolver.substitutionsFor(context, effectProduct.typeParameters(), patternTypeForResolution);
            boolean refutable = root && rootKind == MatchRootKind.APPLIED
                    ? !patternTypeForResolution.equals(inputType)
                    : !root && !patternTypeForResolution.equals(inputType);
            for (int index = 0;
                    index < Math.min(properties.size(), pattern.arguments().size());
                    index++) {
                final var argument = pattern.arguments().get(index);
                final var componentType =
                        TypeSubstitution.substitute(properties.get(index).type(), substitutions);
                final var nested = resolveMatchPattern(
                        context, argument, componentType, false, permittedNames, contractArguments, rootKind);
                mergePatternBindings(context, bindings, nested.bindings(), argument.keyword());
                refutable |= !nested.irrefutable();
            }
            return new MatchPatternResolution(bindings, Set.of(), Set.of(), !refutable, patternTypeForResolution);
        }
        final var product = context.products.get(patternTypeForResolution.name());
        if (pattern.productPattern() && product != null) {
            if (pattern.type() != null && pattern.extractor() != null
                    || pattern.arguments().size() != product.components().size()) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                        pattern.keyword(),
                        "Product pattern expects " + product.components().size() + " component patterns."));
            }
            TypeResolver.validateType(context, patternTypeForResolution, pattern.keyword());
            final var classArguments = patternTypeForResolution instanceof GenericDescriptor generic
                    ? generic.typeParameters()
                    : List.<TypeDescriptor>of();
            if (root && rootKind != MatchRootKind.APPLIED) {
                if (!permittedNames.contains(patternTypeForResolution.name())
                        || !classArguments.equals(contractArguments)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_PATTERN,
                            pattern.keyword(),
                            "Product pattern type must match the product scrutinee."));
                }
            } else if (!root && !context.typeCompatibility.canTypeTest(inputType, patternTypeForResolution)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_PATTERN,
                        pattern.keyword(),
                        "Nested product pattern is incompatible with its extracted value."));
            }
            pattern.resolve(null, patternTypeForResolution, false);
            final var bindings = new LinkedHashMap<String, MatchBinding>();
            if (pattern.alias() != null) addPatternBinding(context, bindings, pattern.alias(), patternType);
            final var substitutions =
                    TypeResolver.substitutionsFor(context, product.typeParameters(), patternTypeForResolution);
            boolean refutable =
                    root && rootKind == MatchRootKind.APPLIED && !patternTypeForResolution.equals(inputType);
            for (int index = 0; index < product.components().size(); index++) {
                final var argument = pattern.arguments().get(index);
                final var componentType = TypeSubstitution.substitute(
                        product.components().get(index).type(), substitutions);
                final var nested = resolveMatchPattern(
                        context, argument, componentType, false, permittedNames, contractArguments, rootKind);
                mergePatternBindings(context, bindings, nested.bindings(), argument.keyword());
                refutable |= !nested.irrefutable();
            }
            return new MatchPatternResolution(
                    bindings,
                    root && !refutable ? Set.of(patternType.name()) : Set.of(),
                    Set.of(),
                    !refutable,
                    patternType);
        }
        final var dataClass = context.classes.get(patternTypeForResolution.name());
        if (pattern.productPattern() && dataClass != null && dataClass.dataClass() && !dataClass.isEffect()) {
            var appliedDataClassType = patternTypeForResolution;
            if (!(appliedDataClassType instanceof GenericDescriptor)
                    && !dataClass.typeParameters().isEmpty()) {
                if (effectiveInputType instanceof GenericDescriptor input
                        && input.name().equals(dataClass.name().lexeme())) {
                    appliedDataClassType = input;
                } else {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_PATTERN,
                            pattern.keyword(),
                            "A generic data-class pattern must supply type arguments or match a "
                                    + "scrutinee with a known application."));
                }
            }
            if (appliedDataClassType instanceof GenericDescriptor generic
                    && generic.typeParameters().size()
                            != dataClass.typeParameters().size()) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_PATTERN,
                        pattern.keyword(),
                        "Data class '" + simpleName(dataClass.name().lexeme()) + "' expects "
                                + dataClass.typeParameters().size() + " type arguments."));
            }
            final var components = dataClass.dataComponents();
            if (pattern.type() != null && pattern.extractor() != null
                    || pattern.arguments().size() != components.size()) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                        pattern.keyword(),
                        "Data-class pattern expects " + components.size() + " component patterns."));
            }
            TypeResolver.validateType(context, appliedDataClassType, pattern.keyword());
            if (root && rootKind != MatchRootKind.APPLIED) {
                final var classArguments = appliedDataClassType instanceof GenericDescriptor generic
                        ? generic.typeParameters()
                        : List.<TypeDescriptor>of();
                if (!permittedNames.contains(appliedDataClassType.name())
                        || !classArguments.equals(contractArguments)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_PATTERN,
                            pattern.keyword(),
                            "Data-class pattern type must match the scrutinee."));
                }
            } else if (!root && !context.typeCompatibility.canTypeTest(inputType, appliedDataClassType)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_PATTERN,
                        pattern.keyword(),
                        "Nested data-class pattern is incompatible with its extracted value."));
            }
            pattern.resolve(null, appliedDataClassType, false);
            final var bindings = new LinkedHashMap<String, MatchBinding>();
            if (pattern.alias() != null) {
                addPatternBinding(context, bindings, pattern.alias(), appliedDataClassType);
            }
            final var substitutions =
                    TypeResolver.substitutionsFor(context, dataClass.typeParameters(), appliedDataClassType);
            boolean componentRefutable = false;
            for (int index = 0; index < components.size(); index++) {
                final var argument = pattern.arguments().get(index);
                final var componentType =
                        TypeSubstitution.substitute(components.get(index).type(), substitutions);
                final var nested = resolveMatchPattern(
                        context, argument, componentType, false, permittedNames, contractArguments, rootKind);
                mergePatternBindings(context, bindings, nested.bindings(), argument.keyword());
                componentRefutable |= !nested.irrefutable();
            }
            final boolean refutable = !appliedDataClassType.equals(inputType) || componentRefutable;
            return new MatchPatternResolution(
                    bindings,
                    root && !refutable ? Set.of(appliedDataClassType.name()) : Set.of(),
                    Set.of(),
                    !refutable,
                    !componentRefutable,
                    appliedDataClassType);
        }
        final var positionalClass = pattern.productPattern() && product == null && rootKind == MatchRootKind.APPLIED
                ? context.classes.get(patternTypeForResolution.name())
                : null;
        if (positionalClass != null && !positionalClass.isEffect()) {
            if (pattern.type() != null && pattern.extractor() != null
                    || pattern.arguments().size()
                            != positionalClass.properties().size()) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                        pattern.keyword(),
                        "Class pattern expects " + positionalClass.properties().size() + " component patterns."));
            }
            if (positionalClass.properties().stream().anyMatch(property -> !property.isPublic())) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INACCESSIBLE_DECLARATION,
                        pattern.keyword(),
                        "Positional class patterns require public properties."));
            }
            TypeResolver.validateType(context, patternTypeForResolution, pattern.keyword());
            pattern.resolve(null, patternTypeForResolution, false);
            final var bindings = new LinkedHashMap<String, MatchBinding>();
            if (pattern.alias() != null) {
                addPatternBinding(context, bindings, pattern.alias(), patternTypeForResolution);
            }
            final var substitutions =
                    TypeResolver.substitutionsFor(context, positionalClass.typeParameters(), patternTypeForResolution);
            boolean componentRefutable = false;
            for (int index = 0; index < positionalClass.properties().size(); index++) {
                final var argument = pattern.arguments().get(index);
                final var componentType = TypeSubstitution.substitute(
                        positionalClass.properties().get(index).type(), substitutions);
                final var nested = resolveMatchPattern(
                        context, argument, componentType, false, permittedNames, contractArguments, rootKind);
                mergePatternBindings(context, bindings, nested.bindings(), argument.keyword());
                componentRefutable |= !nested.irrefutable();
            }
            final boolean refutable = !patternTypeForResolution.equals(inputType) || componentRefutable;
            return new MatchPatternResolution(
                    bindings,
                    root && !refutable ? Set.of(patternTypeForResolution.name()) : Set.of(),
                    Set.of(),
                    !refutable,
                    !componentRefutable,
                    patternTypeForResolution);
        }
        if (pattern.productPattern()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_PATTERN,
                    pattern.keyword(),
                    "Positional destructuring patterns require a product type."));
        }
        final var classDeclaration = context.classes.get(patternType.name());
        if (classDeclaration == null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_PATTERN, pattern.keyword(), "Match cases must name classes."));
        }
        // An unapplied target on a generic class inherits the scrutinee's application for both
        // substitution and coverage instead of introducing a separate refutable identity.
        final var effectiveClassType = !(patternType instanceof GenericDescriptor)
                        && !classDeclaration.typeParameters().isEmpty()
                        && effectiveInputType instanceof GenericDescriptor input
                        && input.name().equals(patternType.name())
                ? (TypeDescriptor) input
                : patternType;
        if (root && rootKind != MatchRootKind.APPLIED) {
            if (!permittedNames.contains(effectiveClassType.name())) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_PATTERN,
                        pattern.keyword(),
                        "Class '" + effectiveClassType.name() + "' is not permitted by the sealed contract."));
            }
            final var classArguments = effectiveClassType instanceof GenericDescriptor generic
                    ? generic.typeParameters()
                    : List.<TypeDescriptor>of();
            if (!classArguments.equals(contractArguments)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME,
                        pattern.keyword(),
                        "Match case type arguments must match the sealed contract's type arguments."));
            }
        } else if (!root && !context.typeCompatibility.canTypeTest(inputType, effectiveClassType)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_PATTERN,
                    pattern.keyword(),
                    "Nested pattern type is incompatible with its extracted value."));
        }

        pattern.resolve(null, effectiveClassType, false);
        final var bindings = new LinkedHashMap<String, MatchBinding>();
        if (pattern.alias() != null) {
            // A payload-bearing effect is handled as a mutable object: its `mut` members must stay
            // reachable through the alias, without upgrading a read-only value elsewhere.
            final var aliasType =
                    classDeclaration.isEffect() && context.effectHierarchy.hasState(effectiveClassType.name())
                            ? new ReferenceDescriptor(effectiveClassType)
                            : effectiveClassType;
            addPatternBinding(context, bindings, pattern.alias(), aliasType);
        }
        // Totality accumulates: the root or applied-identity test seen above, the named
        // declaration's own guard, and every nested pattern must all be total.
        boolean refutable = root && rootKind == MatchRootKind.APPLIED
                ? !effectiveClassType.equals(inputType)
                : !root && !effectiveClassType.equals(inputType);
        if (pattern.extractor() != null) {
            final var declaration = classDeclaration.patterns().stream()
                    .filter(candidate ->
                            candidate.name().lexeme().equals(pattern.extractor().lexeme()))
                    .findFirst()
                    .orElse(null);
            if (declaration != null) {
                if (!declaration.isPublic() && !Objects.equals(context.frame.currentClassName, patternType.name())) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INACCESSIBLE_DECLARATION, pattern.extractor(), "Pattern is private."));
                }
                if (declaration.outputs().size() != pattern.arguments().size()) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                            pattern.extractor(),
                            "Pattern expects " + declaration.outputs().size() + " outputs, found "
                                    + pattern.arguments().size() + "."));
                }
                pattern.resolve(declaration, effectiveClassType, false);
                refutable |= declaration.refutable();
                final var substitutions =
                        TypeResolver.substitutionsFor(context, classDeclaration.typeParameters(), effectiveClassType);
                for (int i = 0; i < declaration.outputs().size(); i++) {
                    final var outputType = TypeSubstitution.substitute(
                            declaration.outputs().get(i).type(), substitutions);
                    final var nested = resolveMatchPattern(
                            context,
                            pattern.arguments().get(i),
                            outputType,
                            false,
                            permittedNames,
                            contractArguments,
                            rootKind);
                    mergePatternBindings(
                            context,
                            bindings,
                            nested.bindings(),
                            pattern.arguments().get(i).keyword());
                    refutable |= !nested.irrefutable();
                }
            } else {
                final var property =
                        MemberInteropResolver.findProperty(context, patternType.name(), pattern.extractor());
                if (property == null) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_PATTERN,
                            pattern.extractor(),
                            "Class '" + simpleName(patternType.name()) + "' has no public pattern named '"
                                    + pattern.extractor().lexeme() + "'."));
                }
                if (!property.isPublic()) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INACCESSIBLE_DECLARATION,
                            pattern.extractor(),
                            "Named patterns can only read public properties."));
                }
                if (pattern.arguments().size() != 1) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                            pattern.extractor(),
                            "Legacy property patterns require exactly one argument."));
                }
                final var resolvedOutput =
                        MemberInteropResolver.resolvedPropertyType(context, patternType.name(), property, patternType);
                pattern.resolve(null, effectiveClassType, true);
                pattern.setResolvedPatternTypes(property.type(), resolvedOutput);
                final var nested = resolveMatchPattern(
                        context,
                        pattern.arguments().getFirst(),
                        resolvedOutput,
                        false,
                        permittedNames,
                        contractArguments,
                        rootKind);
                mergePatternBindings(
                        context,
                        bindings,
                        nested.bindings(),
                        pattern.arguments().getFirst().keyword());
                refutable |= !nested.irrefutable();
            }
        }
        return new MatchPatternResolution(
                bindings,
                root && !refutable ? Set.of(effectiveClassType.name()) : Set.of(),
                Set.of(),
                !refutable,
                pattern.extractor() == null || !refutable,
                effectiveClassType);
    }

    private static TypeDescriptor findUnqualifiedPatternSum(
            final ResolutionContext context,
            final TypeDescriptor inputType,
            final boolean root,
            final Set<String> permittedNames,
            final Token caseName) {
        final var inputSum = context.sums.get(inputType.name());
        if (inputSum != null) return inputType;
        if (!root) return null;
        for (final var sum : context.sums.values()) {
            final var permittedCase = sum.cases().stream()
                    .filter(candidate -> candidate.name().lexeme().equals(caseName.lexeme()))
                    .map(sum::generatedCaseName)
                    .anyMatch(permittedNames::contains);
            if (permittedCase) return TypeDescriptor.ofName(sum.name().lexeme());
        }
        return null;
    }

    private static TypeDescriptor resolveStarImportedPatternType(
            final ResolutionContext context, final Expr.MatchPattern pattern) {
        final var patternType = pattern.type();
        final var sourceTypeName = pattern.keyword().lexeme();
        final var resolvedName = MemberInteropResolver.resolveClassName(context, sourceTypeName, pattern.keyword());
        if (resolvedName == null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.NAME_NOT_FOUND, pattern.keyword(), "Unknown type '" + sourceTypeName + "'."));
        }
        if (resolvedName.equals(patternType.name())) return patternType;

        final var resolvedBase = TypeDescriptor.ofName(resolvedName);
        return patternType instanceof GenericDescriptor generic
                ? TypeDescriptor.genericOf(resolvedBase, generic.typeParameters())
                : resolvedBase;
    }

    private static void addPatternBinding(
            final ResolutionContext context,
            final Map<String, MatchBinding> bindings,
            final Token name,
            final TypeDescriptor type) {
        if (bindings.putIfAbsent(name.lexeme(), new MatchBinding(name, type)) != null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME,
                    name,
                    "A pattern cannot bind the same name more than once."));
        }
    }

    static List<Token> beginSuccessfulSumCaseTestScope(
            final ResolutionContext context, final Expr condition, final boolean conditionIsTrue) {
        final var successfulBindings = successfulSumCaseBindings(context, condition, conditionIsTrue);
        if (successfulBindings.isEmpty()) return List.of();
        context.symbols.beginScope();
        final var bindings = new ArrayList<Token>();
        for (final var binding : successfulBindings) {
            final var name = binding.name();
            final var type = binding.type();
            Resolver.declare(
                    context,
                    new Stmt.Var(name, type, null, BindingMutability.IMMUTABLE, false),
                    name,
                    type,
                    BindingMutability.IMMUTABLE);
            Resolver.define(context, name);
            bindings.add(name);
        }
        return bindings;
    }

    /// Payload bindings introduced by the `matches` tests that must have succeeded on the given
    /// outcome path. Conjunctions collect both operands; disjunctions merge alternatives and
    /// require the alternatives to agree on the bound types.
    private static List<MatchBinding> successfulSumCaseBindings(
            final ResolutionContext context, final Expr expression, final boolean conditionIsTrue) {
        return switch (expression) {
            case Expr.Grouping grouping -> successfulSumCaseBindings(context, grouping.expression, conditionIsTrue);
            case Expr.Unary unary
            when unary.operator.type() == TokenType.NOT ->
                successfulSumCaseBindings(context, unary.right, !conditionIsTrue);
            case Expr.SumCaseTest test -> conditionIsTrue ? payloadBindings(test) : List.of();
            case Expr.Logical logical -> {
                final var left = successfulSumCaseBindings(context, logical.left, conditionIsTrue);
                final var right = successfulSumCaseBindings(context, logical.right, conditionIsTrue);
                final var conjunctionSucceeds =
                        logical.operator.type() == TokenType.AND ? conditionIsTrue : !conditionIsTrue;
                if (conjunctionSucceeds) {
                    final var sequential = new ArrayList<MatchBinding>(left);
                    sequential.addAll(right);
                    yield sequential;
                }
                yield mergeAlternativeBindings(context, List.of(left, right), logical.operator);
            }
            default -> List.of();
        };
    }

    private static List<MatchBinding> payloadBindings(final Expr.SumCaseTest test) {
        final var bindings = new ArrayList<MatchBinding>();
        for (final var argument : test.pattern.arguments()) {
            if (argument.binding() != null) {
                bindings.add(new MatchBinding(argument.binding(), argument.resolvedType()));
            }
        }
        return bindings;
    }

    private static List<MatchBinding> mergeAlternativeBindings(
            final ResolutionContext context, final List<List<MatchBinding>> alternatives, final Token where) {
        final var merged = new LinkedHashMap<String, MatchBinding>();
        Set<String> expectedNames = null;
        for (final var alternative : alternatives) {
            final var names = new LinkedHashSet<String>();
            for (final var binding : alternative) names.add(binding.name().lexeme());
            if (expectedNames == null) {
                expectedNames = names;
            } else if (!expectedNames.equals(names)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_PATTERN,
                        where,
                        "Every OR-pattern alternative must bind the same names."));
            }
            for (final var binding : alternative) {
                final var existing = merged.get(binding.name().lexeme());
                if (existing == null) {
                    merged.put(binding.name().lexeme(), binding);
                    continue;
                }
                if (!context.typeCompatibility.canAssign(existing.type(), binding.type())
                        || !context.typeCompatibility.canAssign(binding.type(), existing.type())) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_PATTERN,
                            where,
                            "OR-pattern bindings must have compatible types."));
                }
            }
        }
        return List.copyOf(merged.values());
    }

    static void endSuccessfulSumCaseTestScope(final ResolutionContext context, final List<Token> bindings) {
        if (bindings.isEmpty()) return;
        bindings.forEach(context.frame.flowState::remove);
        context.symbols.endScope();
    }

    private static void mergePatternBindings(
            final ResolutionContext context,
            final Map<String, MatchBinding> destination,
            final Map<String, MatchBinding> source,
            final Token location) {
        for (final var entry : source.entrySet()) {
            if (destination.putIfAbsent(entry.getKey(), entry.getValue()) != null) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME,
                        location,
                        "A pattern cannot bind the same name more than once."));
            }
        }
    }

    private static TypeDescriptor resolveTypeTest(final ResolutionContext context, final Expr.TypeTest test) {
        final var sourceType = resolve(context, test.value);
        if (test.nullTest) {
            test.setResolvedTargetType(TypeDescriptor.ofNull());
            test.setType(TypeDescriptor.ofBoolean());
            return TypeDescriptor.ofBoolean();
        }
        final var targetType = resolveSumCaseTestType(context, test.targetType, sourceType, test.operator);
        if (containsWitnessIndexedApplication(targetType)) {
            TypeResolver.validateType(context, targetType, test.operator);
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_OPERATOR_CAST_OR_TYPE_TEST,
                    test.operator,
                    "A runtime type test cannot distinguish witness indexes; test the erased nominal type instead."));
        }
        if (test.isOpeningPattern()) {
            resolveOpeningPatternTarget(context, test, sourceType, targetType);
            test.setResolvedTargetType(targetType);
            test.setType(TypeDescriptor.ofBoolean());
            return TypeDescriptor.ofBoolean();
        }
        final var exactDescriptorTest = isExactDescriptorTestTarget(sourceType, targetType);
        if (exactDescriptorTest) {
            TypeResolver.validateType(context, targetType, test.operator);
            test.setExactDescriptorTest(true);
        } else {
            validateRuntimeTestTarget(context, targetType, sourceType, test.operator, true);
            if (!context.typeCompatibility.canTypeTest(sourceType, targetType)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_OPERATOR_CAST_OR_TYPE_TEST,
                        test.operator,
                        "Type test is impossible between " + sourceType + " and " + targetType + "."));
            }
        }
        test.setResolvedTargetType(targetType);
        test.setType(TypeDescriptor.ofBoolean());
        return TypeDescriptor.ofBoolean();
    }

    private static void resolveOpeningPatternTarget(
            final ResolutionContext context,
            final Expr.TypeTest test,
            final TypeDescriptor sourceType,
            final TypeDescriptor targetType) {
        if (!context.resolvingOpeningCondition) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_OPERATOR_CAST_OR_TYPE_TEST,
                    test.operator,
                    "An opening pattern must be a direct condition of an if, an else-if, or a value-producing if."));
        }
        if (!(targetType instanceof GenericDescriptor)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_OPERATOR_CAST_OR_TYPE_TEST,
                    test.operator,
                    "An opening pattern requires an applied generic class or contract type."));
        }
        final var generic = (GenericDescriptor) targetType;
        if (generic.typeParameters().isEmpty()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_OPERATOR_CAST_OR_TYPE_TEST,
                    test.operator,
                    "An opening pattern requires an applied generic class or contract type."));
        }
        final var targetName = resolveOpeningTargetName(context, generic, test.operator);
        final var declaredParameters = openingDeclaredParameters(context, targetName, generic, test.operator);
        final var initialized = new LinkedHashSet<TypeParameterDescriptor>();
        final var source = unwrapOpeningSource(sourceType);
        if (source instanceof GenericDescriptor) {
            resolveOpeningGenericArguments(
                    context, test, generic, targetName, declaredParameters, sourceType, true, initialized);
            test.setOpeningPatternTotal(true);
        } else if (source instanceof AnyDescriptor) {
            resolveOpeningGenericArguments(
                    context, test, generic, targetName, declaredParameters, sourceType, true, initialized);
            test.setOpeningPatternTotal(false);
        } else {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_OPERATOR_CAST_OR_TYPE_TEST,
                    test.operator,
                    "Opening pattern is impossible between " + sourceType + " and " + targetType + "."));
        }
        for (final var binder : test.openingBinders()) {
            if (!initialized.contains(binder)) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_OPENING_PATTERN,
                        test.operator,
                        "Opening binder '" + binder.name() + "' is not reachable from the pattern."));
            }
        }
    }

    private static String resolveOpeningTargetName(
            final ResolutionContext context, final GenericDescriptor generic, final Token where) {
        final var targetName =
                TypeResolver.resolveTypeName(context, generic.baseType().name(), where);
        generic.baseType().resolveName(targetName);
        return targetName;
    }

    private static List<TypeParameterDescriptor> openingDeclaredParameters(
            final ResolutionContext context,
            final String targetName,
            final GenericDescriptor generic,
            final Token where) {
        final var classDeclaration = context.classes.get(targetName);
        final var contractDeclaration = context.contracts.get(targetName);
        if (classDeclaration == null && contractDeclaration == null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.NAME_NOT_FOUND, where, "Unknown opening-pattern type '" + targetName + "'."));
        }
        final var declaredParameters =
                classDeclaration != null ? classDeclaration.typeParameters() : contractDeclaration.typeParameters();
        if (declaredParameters.size() != generic.typeParameters().size()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                    where,
                    "Opening pattern '" + targetName + "' expects "
                            + declaredParameters.size() + " type arguments, found "
                            + generic.typeParameters().size() + "."));
        }
        return declaredParameters;
    }

    /// Resolves one applied level of an opening pattern. Each target argument is either an opening
    /// binder or a statically justified exact type. A nested generic argument is recursed into when
    /// it contains a binder; otherwise it is compared as an exact type.
    private static void resolveOpeningGenericArguments(
            final ResolutionContext context,
            final Expr.TypeTest test,
            final GenericDescriptor targetGeneric,
            final String targetName,
            final List<TypeParameterDescriptor> declaredParameters,
            final TypeDescriptor sourceType,
            final boolean invariantPath,
            final Set<TypeParameterDescriptor> initialized) {
        final var source = unwrapOpeningSource(sourceType);
        final var sourceNullable = sourceType instanceof NullableDescriptor || sourceType instanceof NullDescriptor;
        final var targetArguments = targetGeneric.typeParameters();
        final var declaredCount = Math.min(declaredParameters.size(), targetArguments.size());

        if (source instanceof AnyDescriptor) {
            for (int index = 0; index < targetArguments.size(); index++) {
                final var targetArgument = targetArguments.get(index);
                final var declared = index < declaredCount ? declaredParameters.get(index) : null;
                if (targetArgument instanceof TypeParameterDescriptor binder && binder.isOpeningBinder()) {
                    if (declared != null && !declared.bounds().isEmpty()) {
                        context.diagnostics.abort(new ResolutionError(
                                DiagnosticCatalog.INVALID_OPENING_PATTERN,
                                test.operator,
                                "Opening from a raw 'Any' test cannot provide evidence for binder '"
                                        + binder.name() + "' with bound '"
                                        + TypeFormatter.format(declared.bound()) + "'."));
                    }
                    binder.initializeOpening(null, List.of(), sourceNullable, false);
                    initialized.add(binder);
                } else if (containsOpeningBinder(targetArgument)) {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_OPENING_PATTERN,
                            test.operator,
                            "Nested opening requires a statically known source application."));
                } else {
                    context.diagnostics.abort(new ResolutionError(
                            DiagnosticCatalog.INVALID_OPERATOR_CAST_OR_TYPE_TEST,
                            test.operator,
                            "The exact type argument '" + targetArgument
                                    + "' cannot be justified by a raw 'Any' test."));
                }
            }
            return;
        }

        if (!(source instanceof GenericDescriptor sourceGeneric)
                || sourceGeneric.typeParameters().size() != targetArguments.size()
                || !resolveOpeningTargetName(context, sourceGeneric, test.operator)
                        .equals(targetName)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_OPERATOR_CAST_OR_TYPE_TEST,
                    test.operator,
                    "Opening pattern is impossible between " + sourceType + " and " + targetGeneric + "."));
            return;
        }

        for (int index = 0; index < targetArguments.size(); index++) {
            final var targetArgument = targetArguments.get(index);
            final var sourceArgument = sourceGeneric.typeParameters().get(index);
            final var declared = index < declaredCount ? declaredParameters.get(index) : null;
            resolveOpeningArgument(
                    context,
                    test,
                    targetArgument,
                    sourceArgument,
                    declared,
                    sourceNullable,
                    invariantPath,
                    initialized);
        }
    }

    private static void resolveOpeningArgument(
            final ResolutionContext context,
            final Expr.TypeTest test,
            final TypeDescriptor targetArgument,
            final TypeDescriptor sourceArgument,
            final TypeParameterDescriptor declared,
            final boolean sourceNullable,
            final boolean invariantPath,
            final Set<TypeParameterDescriptor> initialized) {
        if (targetArgument instanceof TypeParameterDescriptor binder && binder.isOpeningBinder()) {
            if (declared == null) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_OPENING_PATTERN,
                        test.operator,
                        "Opening binder '" + binder.name() + "' has no declared type parameter."));
                return;
            }
            if (!invariantPath || declared.variance() != TypeParameterDescriptor.Variance.INVARIANT) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_OPENING_PATTERN,
                        test.operator,
                        "Opening binder '" + binder.name()
                                + "' is only allowed in an invariant type-argument position."));
            }
            initializeOpeningBinder(
                    context,
                    binder,
                    sourceArgument,
                    sourceNullable || sourceArgument.isNullable(),
                    declared,
                    test.operator);
            initialized.add(binder);
            return;
        }
        if (targetArgument instanceof TypeProjectionDescriptor) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_OPENING_PATTERN,
                    test.operator,
                    "An opening pattern type argument must be an exact type or a direct 'let' binder."));
            return;
        }
        if (targetArgument instanceof GenericDescriptor targetGeneric && containsOpeningBinder(targetArgument)) {
            final var targetName = resolveOpeningTargetName(context, targetGeneric, test.operator);
            final var declaredParameters = openingDeclaredParameters(context, targetName, targetGeneric, test.operator);
            resolveOpeningGenericArguments(
                    context,
                    test,
                    targetGeneric,
                    targetName,
                    declaredParameters,
                    sourceArgument,
                    invariantPath,
                    initialized);
            return;
        }
        if (!openingExactArgumentMatches(context, sourceArgument, targetArgument, test.operator)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_OPERATOR_CAST_OR_TYPE_TEST,
                    test.operator,
                    "The exact type argument '" + targetArgument
                            + "' is not statically justified by the source type."));
        }
    }

    private static boolean containsOpeningBinder(final TypeDescriptor type) {
        return switch (type) {
            case TypeParameterDescriptor parameter -> parameter.isOpeningBinder();
            case GenericDescriptor generic ->
                generic.typeParameters().stream().anyMatch(ExpressionFlowResolver::containsOpeningBinder);
            case NullableDescriptor nullable -> containsOpeningBinder(nullable.baseType());
            case ReferenceDescriptor reference -> containsOpeningBinder(reference.baseType());
            case TypeProjectionDescriptor projection -> containsOpeningBinder(projection.bound());
            default -> false;
        };
    }

    private static boolean openingExactArgumentMatches(
            final ResolutionContext context,
            final TypeDescriptor source,
            final TypeDescriptor target,
            final Token where) {
        if (source instanceof TypeParameterDescriptor parameter && parameter.openedActualType() != null) {
            return openingExactArgumentMatches(context, parameter.openedActualType(), target, where);
        }
        if (target instanceof NullableDescriptor targetNullable) {
            return source instanceof NullableDescriptor sourceNullable
                    && openingExactArgumentMatches(
                            context, sourceNullable.baseType(), targetNullable.baseType(), where);
        }
        if (source instanceof NullableDescriptor) return false;
        if (target instanceof ReferenceDescriptor targetReference) {
            return source instanceof ReferenceDescriptor sourceReference
                    && openingExactArgumentMatches(
                            context, sourceReference.baseType(), targetReference.baseType(), where);
        }
        if (source instanceof ReferenceDescriptor) return false;
        if (target instanceof GenericDescriptor targetGeneric) {
            if (!(source instanceof GenericDescriptor sourceGeneric)
                    || sourceGeneric.typeParameters().size()
                            != targetGeneric.typeParameters().size()) {
                return false;
            }
            final var targetName = resolveOpeningTargetName(context, targetGeneric, where);
            final var sourceName = resolveOpeningTargetName(context, sourceGeneric, where);
            if (!sourceName.equals(targetName)) return false;
            for (int index = 0; index < targetGeneric.typeParameters().size(); index++) {
                if (!openingExactArgumentMatches(
                        context,
                        sourceGeneric.typeParameters().get(index),
                        targetGeneric.typeParameters().get(index),
                        where)) return false;
            }
            return true;
        }
        if (target instanceof TypeProjectionDescriptor) return false;
        return source.equals(target);
    }

    private static TypeDescriptor unwrapOpeningSource(final TypeDescriptor sourceType) {
        var source = sourceType;
        while (source instanceof NullableDescriptor nullable) source = nullable.baseType();
        while (source instanceof ReferenceDescriptor reference) source = reference.baseType();
        return source;
    }

    private static void initializeOpeningBinder(
            final ResolutionContext context,
            final TypeParameterDescriptor binder,
            final TypeDescriptor sourceArgument,
            final boolean sourceNullable,
            final TypeParameterDescriptor declared,
            final Token where) {
        if (sourceArgument instanceof TypeProjectionDescriptor projection) {
            if (projection.kind() == TypeProjectionDescriptor.Kind.IN) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_OPENING_PATTERN,
                        where,
                        "An 'in' projection cannot be opened in this version."));
            }
            final var bound = projection.bound();
            binder.initializeOpening(
                    null,
                    contractBounds(context, bound),
                    sourceNullable || bound.isNullable() && declared.admitsNullableArguments(),
                    false);
            return;
        }
        if (sourceArgument instanceof TypeParameterDescriptor parameter) {
            final var actual = parameter.openedActualType();
            if (actual != null) {
                binder.initializeOpening(actual, List.of(), actual.isNullable(), false);
                return;
            }
            binder.initializeOpening(
                    null, parameter.bounds(), parameter.admitsNullableArguments(), parameter.admitsMutableArguments());
            if (!parameter.bounds().isEmpty()) binder.inheritOpeningEvidence(parameter);
            binder.inheritOpeningReified(parameter);
            return;
        }
        binder.initializeOpening(sourceArgument, List.of(), sourceNullable || sourceArgument.isNullable(), false);
    }

    private static List<TypeDescriptor> contractBounds(final ResolutionContext context, final TypeDescriptor bound) {
        var base = bound;
        while (base instanceof NullableDescriptor nullable) base = nullable.baseType();
        final var name =
                base instanceof GenericDescriptor generic ? generic.baseType().name() : base.name();
        final var resolved = TypeResolver.resolveTypeName(context, name, null);
        return context.contracts.containsKey(resolved) ? List.of(bound) : List.of();
    }

    private static Expr.TypeTest directOpeningTypeTest(final Expr expression) {
        var condition = expression;
        while (condition instanceof Expr.Grouping grouping) condition = grouping.expression;
        return condition instanceof Expr.TypeTest test && test.isOpeningPattern() ? test : null;
    }

    private static boolean containsOpeningTypeTest(final Expr expression) {
        return switch (expression) {
            case Expr.TypeTest test -> test.isOpeningPattern();
            case Expr.Grouping grouping -> containsOpeningTypeTest(grouping.expression);
            case Expr.Logical logical ->
                containsOpeningTypeTest(logical.left) || containsOpeningTypeTest(logical.right);
            case Expr.Unary unary -> containsOpeningTypeTest(unary.right);
            default -> false;
        };
    }

    static void beginOpeningPatternScope(
            final ResolutionContext context, final Expr condition, final boolean trueBranch) {
        if (!trueBranch) return;
        final var test = directOpeningTypeTest(condition);
        if (test != null) context.pushOpeningScope(test.openingBinders());
    }

    static void endOpeningPatternScope(
            final ResolutionContext context, final Expr condition, final boolean trueBranch) {
        if (trueBranch && directOpeningTypeTest(condition) != null) context.popOpeningScope();
    }

    static void discardOpeningPatternRefinement(
            final ResolutionContext context, final Expr condition, final FlowState state) {
        final var test = directOpeningTypeTest(condition);
        if (test == null) return;
        final var variable = directVariable(context, test.value);
        if (variable != null && context.symbols.containsSymbol(variable.name)) {
            state.remove(context.symbols.getSymbol(variable.name).name());
        }
    }

    private static TypeDescriptor resolveSumCaseTestType(
            final ResolutionContext context,
            final TypeDescriptor targetType,
            final TypeDescriptor sourceType,
            final Token where) {
        final var separator = targetType.name().lastIndexOf('.');
        if (separator < 0) return targetType;
        final var writtenSumName = targetType.name().substring(0, separator);
        final var sumName = TypeResolver.resolveTypeName(context, writtenSumName, where);
        final var caseName = targetType.name().substring(separator + 1);
        final var sum = context.sums.get(sumName);
        if (sum == null) return targetType;
        final var sumCase = sum.cases().stream()
                .filter(candidate -> candidate.name().lexeme().equals(caseName))
                .findFirst()
                .orElse(null);
        if (sumCase == null) return targetType;
        final var source = sourceType instanceof ReferenceDescriptor reference ? reference.baseType() : sourceType;
        final var sumType = source instanceof NullableDescriptor nullable ? nullable.baseType() : source;
        if (!sumType.name().equals(sum.name().lexeme())) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_OPERATOR_CAST_OR_TYPE_TEST,
                    where,
                    "Sum case '" + targetType.name() + "' is not a case of " + sourceType + "."));
        }
        final var sumArguments =
                sumType instanceof GenericDescriptor generic ? generic.typeParameters() : List.<TypeDescriptor>of();
        final var generatedName = sum.generatedCaseName(sumCase);
        return sumArguments.isEmpty()
                ? TypeDescriptor.ofName(generatedName)
                : TypeDescriptor.genericOf(TypeDescriptor.ofName(generatedName), sumArguments);
    }

    private static TypeDescriptor resolveSumCaseTest(final ResolutionContext context, final Expr.SumCaseTest test) {
        if (!context.frame.resolvingSumCaseCondition) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_OPERATOR_CAST_OR_TYPE_TEST,
                    test.operator,
                    "'matches' is currently supported only in a condition."));
        }
        final var sourceType = resolve(context, test.value);
        final var sumType = sumTypeForCaseTest(context, test.value, sourceType);
        final var sumDeclaration = context.sums.get(sumType.name());
        if (sumDeclaration == null) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_OPERATOR_CAST_OR_TYPE_TEST,
                    test.operator,
                    "'matches' requires a nominal sum value."));
        }
        final var pattern = test.pattern;
        if (pattern.extractor() == null
                || pattern.binding() != null
                || pattern.wildcard()
                || !pattern.alternatives().isEmpty()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_OPERATOR_CAST_OR_TYPE_TEST,
                    test.operator,
                    "'matches' requires one sum case pattern."));
        }
        final var permittedCases = new LinkedHashSet<String>();
        for (final var sumCase : sumDeclaration.cases()) {
            permittedCases.add(sumDeclaration.generatedCaseName(sumCase));
        }
        final var caseArguments =
                sumType instanceof GenericDescriptor generic ? generic.typeParameters() : List.<TypeDescriptor>of();
        final var resolvedPattern = resolveMatchPattern(
                context, pattern, sumType, true, permittedCases, caseArguments, MatchRootKind.SEALED);
        final var matchedType = resolvedPattern.matchedType();
        final var resolvedCaseType = matchedType == null || caseArguments.isEmpty()
                ? matchedType
                : TypeDescriptor.genericOf(TypeDescriptor.ofName(matchedType.name()), caseArguments);
        if (resolvedCaseType != null) {
            pattern.resolve(null, resolvedCaseType, false);
            pattern.markSumCase();
        }
        if (resolvedCaseType == null || !context.typeCompatibility.canTypeTest(sourceType, resolvedCaseType)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_OPERATOR_CAST_OR_TYPE_TEST,
                    test.operator,
                    "Sum case test is impossible between " + sourceType + " and " + resolvedCaseType + "."));
        }
        final var payloadTypes = pattern.arguments().stream()
                .map(Expr.MatchPattern::resolvedType)
                .toList();
        test.setResolvedCaseType(resolvedCaseType);
        test.setPayloadTypes(payloadTypes);
        test.setType(TypeDescriptor.ofBoolean());
        return TypeDescriptor.ofBoolean();
    }

    private static TypeDescriptor sumTypeForCaseTest(
            final ResolutionContext context, final Expr value, final TypeDescriptor sourceType) {
        final var source = sourceType instanceof ReferenceDescriptor reference ? reference.baseType() : sourceType;
        final var normalizedSource = source instanceof NullableDescriptor nullable ? nullable.baseType() : source;
        if (context.sums.containsKey(normalizedSource.name())) return normalizedSource;

        for (final var sum : context.sums.values()) {
            for (final var sumCase : sum.cases()) {
                if (!sum.generatedCaseName(sumCase).equals(normalizedSource.name())) continue;
                final var sumName = TypeDescriptor.ofName(sum.name().lexeme());
                return normalizedSource instanceof GenericDescriptor generic
                        ? TypeDescriptor.genericOf(sumName, generic.typeParameters())
                        : sumName;
            }
        }

        final var variable = directVariable(context, value);
        if (variable == null || !context.symbols.containsSymbol(variable.name)) return normalizedSource;
        final var declaredType = context.symbols.getSymbol(variable.name).type();
        final var declaredBase =
                declaredType instanceof ReferenceDescriptor reference ? reference.baseType() : declaredType;
        final var normalizedDeclared =
                declaredBase instanceof NullableDescriptor nullable ? nullable.baseType() : declaredBase;
        return context.sums.containsKey(normalizedDeclared.name()) ? normalizedDeclared : normalizedSource;
    }

    private static TypeDescriptor resolveCoalesceAssignment(
            final ResolutionContext context, final Expr.CoalesceAssignment assignment) {
        final var binding = context.symbols.getSymbol(assignment.name);
        if (!binding.mutability().isReassignable()) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                    assignment.name,
                    "Cannot reassign immutable binding '" + assignment.name.lexeme() + "'."));
        }
        context.reassignedBindings.add(binding.name());
        context.reassignedBindingNames.add(binding.name().lexeme());
        context.recordReference(assignment.name, binding.name(), binding.type());
        if (binding.lvt() == SymbolTable.GLOBAL) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.MUTATION_NOT_PERMITTED,
                    assignment.name,
                    "'??=' is currently supported only for mutable local bindings."));
        }
        if (!(binding.type() instanceof NullableDescriptor)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.NULLABLE_VALUE_REQUIRES_HANDLING,
                    assignment.name,
                    "The target of '??=' must have a nullable declared type."));
        }

        final var incoming = context.frame.flowState.copy();
        final var currentType = effectiveType(context, binding);
        final var canBeNonNull = !(currentType instanceof NullDescriptor);
        final var canBeNull = currentType instanceof NullableDescriptor || currentType instanceof NullDescriptor;
        final var nonNullFlow = canBeNonNull ? incoming.copy() : FlowState.unreachable();
        final var nullFlow = canBeNull ? incoming.copy() : FlowState.unreachable();
        if (canBeNonNull && canBeNull) {
            final var existingFact = incoming.get(binding.name());
            nonNullFlow.put(
                    binding.name(),
                    existingFact == null
                            ? nonNullFact(context, binding.type())
                            : new FlowFact(false, existingFact.nonNullAlternatives()));
        }
        if (canBeNull) {
            nullFlow.put(binding.name(), new FlowFact(true, Set.of()));
        }

        context.frame.flowState = nullFlow.copy();
        final var valueType = MemberInteropResolver.resolveArgument(context, assignment.value, binding.type());
        ensureAssignable(context, binding.type(), valueType, assignment.name);
        if (context.frame.flowState.isReachable()) {
            if (valueType instanceof NullDescriptor) {
                context.frame.flowState.put(binding.name(), new FlowFact(true, Set.of()));
            } else if (!(valueType instanceof NullableDescriptor)) {
                context.frame.flowState.put(binding.name(), nonNullFact(context, binding.type()));
            } else {
                context.frame.flowState.remove(binding.name());
            }
            if (context.frame.resolvingPattern
                    && context.frame.patternOutputNames.contains(binding.name().lexeme())) {
                context.frame.flowState.recordWrite(binding.name());
            }
            for (final var writeScope : context.frame.flowWriteScopes) writeScope.add(binding.name());
        }
        context.frame.flowState = FlowState.join(nonNullFlow, context.frame.flowState);
        context.symbols.define(assignment.name);
        assignment.setType(binding.type());
        return binding.type();
    }

    private static TypeDescriptor resolveImplicitPropertyAssignment(
            final ResolutionContext context, final Expr.Assignment assignment) {
        final var receiverScope = context.frame.receiverScopes.peek();
        if (receiverScope == null || receiverScope.token().type() == TokenType.THIS) return null;
        final var ownerName = className(context, receiverScope.type());
        if (ownerName == null) return null;
        if (MemberInteropResolver.findProperty(context, ownerName, assignment.name) == null) {
            return null;
        }
        final var receiver = new Expr.Variable(
                new Token(TokenType.THIS, "this", null, assignment.name.span()), TypeDescriptor.ofInfer());
        final var property = new Expr.Property(receiver, assignment.name, TypeDescriptor.ofInfer());
        final var propertyAssignment =
                new Expr.PropertyAssignment(property, assignment.value, TypeDescriptor.ofInfer());
        final var type = resolve(context, propertyAssignment);
        assignment.setImplicitPropertyAssignment(propertyAssignment);
        return type;
    }

    private static boolean containsWitnessIndexedApplication(final TypeDescriptor type) {
        return switch (type) {
            case GenericDescriptor generic ->
                generic.hasWitnesses()
                        || generic.typeParameters().stream()
                                .anyMatch(ExpressionFlowResolver::containsWitnessIndexedApplication);
            case NullableDescriptor nullable -> containsWitnessIndexedApplication(nullable.baseType());
            case ReferenceDescriptor reference -> containsWitnessIndexedApplication(reference.baseType());
            case ArrayDescriptor array -> containsWitnessIndexedApplication(array.elementType());
            case TypeProjectionDescriptor projection -> containsWitnessIndexedApplication(projection.bound());
            default -> false;
        };
    }

    private static boolean isExactDescriptorTestTarget(
            final TypeDescriptor sourceType, final TypeDescriptor targetType) {
        if (!(targetType instanceof GenericDescriptor || targetType instanceof ArrayDescriptor)) {
            return false;
        }
        return canDescribeSource(sourceType) && ReifiedTypeArguments.canDescribe(targetType);
    }

    private static boolean canDescribeSource(final TypeDescriptor type) {
        return containsReifiedTypeParameter(type) && isDescribableSourceShape(type);
    }

    private static boolean isDescribableSourceShape(final TypeDescriptor type) {
        var source = type;
        while (source instanceof NullableDescriptor nullable) source = nullable.baseType();
        return switch (source) {
            case AnyDescriptor _, NullDescriptor _, NeverDescriptor _, InferDescriptor _ -> false;
            case TypeParameterDescriptor parameter -> parameter.isReified();
            case ReferenceDescriptor reference -> isDescribableSourceShape(reference.baseType());
            case ArrayDescriptor array -> ReifiedTypeArguments.canDescribe(array.elementType());
            case GenericDescriptor generic ->
                generic.typeParameters().stream().allMatch(ReifiedTypeArguments::canDescribe);
            case UnitDescriptor _,
                    IntDescriptor _,
                    CharDescriptor _,
                    LongDescriptor _,
                    ByteDescriptor _,
                    FloatDescriptor _,
                    BooleanDescriptor _,
                    StringDescriptor _,
                    ByteArrayDescriptor _,
                    NominalDescriptor _ -> true;
            default -> false;
        };
    }

    private static boolean containsReifiedTypeParameter(final TypeDescriptor type) {
        return switch (type) {
            case TypeParameterDescriptor parameter -> parameter.isReified();
            case NullableDescriptor nullable -> containsReifiedTypeParameter(nullable.baseType());
            case ReferenceDescriptor reference -> containsReifiedTypeParameter(reference.baseType());
            case ArrayDescriptor array -> containsReifiedTypeParameter(array.elementType());
            case GenericDescriptor generic ->
                generic.typeParameters().stream().anyMatch(ExpressionFlowResolver::containsReifiedTypeParameter);
            case TypeProjectionDescriptor projection -> containsReifiedTypeParameter(projection.bound());
            default -> false;
        };
    }

    private static TypeDescriptor safeCastTestTarget(final Expr.Cast cast) {
        return cast.safe && cast.targetType instanceof NullableDescriptor nullable
                ? nullable.baseType()
                : cast.targetType;
    }

    private static void validateRuntimeTestTarget(
            final ResolutionContext context,
            final TypeDescriptor targetType,
            final TypeDescriptor sourceType,
            final Token where,
            final boolean allowGenericTarget) {
        TypeResolver.validateType(context, targetType, where);
        if (mentionsNewtype(context, targetType) || mentionsNewtype(context, sourceType)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_OPERATOR_CAST_OR_TYPE_TEST,
                    where,
                    "Runtime type tests and casts cannot target a newtype."));
            return;
        }
        if (targetType instanceof NullableDescriptor
                || targetType instanceof ReferenceDescriptor
                || targetType instanceof ArrayDescriptor
                || targetType instanceof GenericDescriptor
                || targetType instanceof FunctionDescriptor
                || targetType instanceof TypeParameterDescriptor
                || targetType instanceof NullDescriptor
                || targetType instanceof NeverDescriptor
                || targetType instanceof InferDescriptor) {
            if (targetType instanceof GenericDescriptor generic
                    && context.classes.containsKey(generic.name())
                    && isGeneratedSumCase(context, generic.name())) return;
            if (allowGenericTarget && context.typeCompatibility.canTestGenericTarget(sourceType, targetType)) return;
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INVALID_OPERATOR_CAST_OR_TYPE_TEST,
                    where,
                    targetType instanceof GenericDescriptor
                            ? "The generic arguments of this runtime type-test target are not statically determined."
                            : "This type cannot be used as a runtime type-test target."));
        }
    }

    private static boolean mentionsNewtype(final ResolutionContext context, final TypeDescriptor type) {
        var current = type;
        while (current instanceof NullableDescriptor nullable) current = nullable.baseType();
        while (current instanceof ReferenceDescriptor reference) current = reference.baseType();
        return switch (current) {
            case NominalDescriptor nominal -> context.newtypes.containsKey(nominal.name());
            case GenericDescriptor generic ->
                context.newtypes.containsKey(generic.baseType().name());
            default -> false;
        };
    }

    private static boolean isGeneratedSumCase(final ResolutionContext context, final String className) {
        return context.sums.values().stream()
                .anyMatch(sum -> sum.cases().stream()
                        .anyMatch(sumCase -> sum.generatedCaseName(sumCase).equals(className)));
    }

    static StatementResolver.ConditionFlows resolveCondition(
            final ResolutionContext context, final Expr expression, final FlowState incoming, final Token where) {
        return resolveCondition(context, expression, incoming, where, true);
    }

    private static StatementResolver.ConditionFlows resolveCondition(
            final ResolutionContext context,
            final Expr expression,
            final FlowState incoming,
            final Token where,
            final boolean openingAllowed) {
        final var enclosingFlow = context.frame.flowState;
        try {
            final var condition = ungroupCondition(expression);
            if (openingAllowed && containsOpeningTypeTest(expression) && directOpeningTypeTest(expression) == null) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.INVALID_OPERATOR_CAST_OR_TYPE_TEST,
                        where,
                        "An opening pattern must be the direct condition of an if or while."));
            }
            if (expression instanceof Expr.Literal literal && literal.value instanceof Boolean value) {
                final var whenTrue = incoming.copy();
                final var whenFalse = incoming.copy();
                if (value) whenFalse.markUnreachable();
                else whenTrue.markUnreachable();
                return new StatementResolver.ConditionFlows(whenTrue, whenFalse);
            }
            if (expression instanceof Expr.Grouping grouping) {
                final var result = resolveCondition(context, grouping.expression, incoming, where, openingAllowed);
                grouping.setType(TypeDescriptor.ofBoolean());
                return result;
            }
            if (expression instanceof Expr.Unary unary && unary.operator.type() == TokenType.NOT) {
                final var result = resolveCondition(context, unary.right, incoming, unary.operator, false);
                unary.setType(TypeDescriptor.ofBoolean());
                return new StatementResolver.ConditionFlows(result.whenFalse(), result.whenTrue());
            }
            if (expression instanceof Expr.Logical logical) {
                final var left = resolveCondition(context, logical.left, incoming, logical.operator, false);
                final StatementResolver.ConditionFlows result;
                if (logical.operator.type() == TokenType.AND) {
                    final var operandBindings = beginSuccessfulSumCaseTestScope(context, logical.left, true);
                    final StatementResolver.ConditionFlows right;
                    try {
                        right = resolveCondition(context, logical.right, left.whenTrue(), logical.operator, false);
                    } finally {
                        endSuccessfulSumCaseTestScope(context, operandBindings);
                    }
                    result = new StatementResolver.ConditionFlows(
                            right.whenTrue(), FlowState.join(left.whenFalse(), right.whenFalse()));
                } else {
                    final var right =
                            resolveCondition(context, logical.right, left.whenFalse(), logical.operator, false);
                    result = new StatementResolver.ConditionFlows(
                            FlowState.join(left.whenTrue(), right.whenTrue()), right.whenFalse());
                }
                logical.setType(TypeDescriptor.ofBoolean());
                return result;
            }

            context.frame.flowState = incoming.copy();
            final var previousSumCaseCondition = context.frame.resolvingSumCaseCondition;
            final var previousOpeningCondition = context.resolvingOpeningCondition;
            context.frame.resolvingSumCaseCondition = directSumCaseTest(expression) != null;
            context.resolvingOpeningCondition = openingAllowed && directOpeningTypeTest(expression) != null;
            try {
                ensureBoolean(context, resolve(context, expression), where);
            } finally {
                context.frame.resolvingSumCaseCondition = previousSumCaseCondition;
                context.resolvingOpeningCondition = previousOpeningCondition;
            }
            final var evaluated = context.frame.flowState.copy();
            final var whenTrue = evaluated.copy();
            final var whenFalse = evaluated.copy();

            if (expression instanceof Expr.TypeTest test) {
                final var path = stablePath(context, test.value);
                final var testedType = test.value.getType();
                if (test.nullTest) {
                    final var mayBeNull = testedType instanceof NullableDescriptor
                            || testedType instanceof NullDescriptor
                            || testedType.isNullableTypeParameter();
                    final var mayBeNonNull = !(testedType instanceof NullDescriptor);
                    if (!mayBeNull) whenTrue.markUnreachable();
                    if (!mayBeNonNull) whenFalse.markUnreachable();
                    if (path != null) {
                        final var existing = evaluated.get(path);
                        final var nonNull = existing == null
                                ? nonNullFact(context, testedType)
                                : new FlowFact(false, existing.nonNullAlternatives());
                        if (mayBeNull) whenTrue.put(path, new FlowFact(true, Set.of()));
                        if (mayBeNonNull) whenFalse.put(path, nonNull);
                    }
                } else if (path != null) {
                    if (test.isOpeningPattern()) {
                        if (path.isRoot()) {
                            whenTrue.put(path, new FlowFact(false, Set.of(test.resolvedTargetType())));
                            if (test.openingPatternTotal()) whenFalse.markUnreachable();
                        }
                    } else {
                        whenTrue.put(
                                path,
                                refineTypeFact(context, testedType, evaluated.get(path), test.resolvedTargetType()));
                    }
                }
            } else if (expression instanceof Expr.SumCaseTest test) {
                final var path = stablePath(context, test.value);
                if (path != null) {
                    final var testedType = test.value.getType();
                    final var partition =
                            partitionSumCaseFact(context, testedType, evaluated.get(path), test.resolvedCaseType());
                    whenTrue.put(path, partition.matching());
                    whenFalse.put(path, partition.nonMatching());
                    if (!partition.canMatch()) whenTrue.markUnreachable();
                    if (!partition.canNotMatch()) whenFalse.markUnreachable();
                }
            } else if (expression instanceof Expr.Binary binary && isNullComparison(context, binary)) {
                final var checked = isNullLiteral(context, binary.left) ? binary.right : binary.left;
                final var path = stablePath(context, checked);
                if (path != null) {
                    final var checkedType = checked.getType();
                    final var nullFact = new FlowFact(true, Set.of());
                    final var nonNullFact = nonNullFact(context, checkedType);
                    final var equalsNull = binary.operator.type() == TokenType.EQUAL_EQUAL
                            || binary.operator.type() == TokenType.EQUAL_EQUAL_EQUAL;
                    whenTrue.put(path, equalsNull ? nullFact : nonNullFact);
                    whenFalse.put(path, equalsNull ? nonNullFact : nullFact);
                }
            } else if (expression instanceof Expr.Binary binary) {
                final var comparison = ScalarFacts.comparison(context, binary);
                if (comparison != null) {
                    whenTrue.addScalarFact(comparison.whenTrue());
                    whenFalse.addScalarFact(comparison.whenFalse());
                }
            } else if (expression instanceof Expr.Call call) {
                final var transfer = PredicateResolver.conditionTransfer(context, call);
                if (transfer != null) {
                    whenTrue.addScalarFact(transfer.whenTrue());
                    whenFalse.addScalarFact(transfer.whenFalse());
                }
            }
            return new StatementResolver.ConditionFlows(whenTrue, whenFalse);
        } finally {
            context.frame.flowState = enclosingFlow;
        }
    }

    private static Expr ungroupCondition(final Expr expression) {
        return expression instanceof Expr.Grouping grouping ? ungroupCondition(grouping.expression) : expression;
    }

    private static Expr.SumCaseTest directSumCaseTest(final Expr expression) {
        return switch (expression) {
            case Expr.Grouping grouping -> directSumCaseTest(grouping.expression);
            case Expr.Unary unary when unary.operator.type() == TokenType.NOT -> directSumCaseTest(unary.right);
            case Expr.SumCaseTest test -> test;
            default -> null;
        };
    }

    private static boolean containsSumCaseTest(final Expr expression) {
        return switch (expression) {
            case Expr.SumCaseTest _ -> true;
            case Expr.Grouping grouping -> containsSumCaseTest(grouping.expression);
            case Expr.Logical logical -> containsSumCaseTest(logical.left) || containsSumCaseTest(logical.right);
            case Expr.Unary unary -> containsSumCaseTest(unary.right);
            default -> false;
        };
    }

    private static FlowFact refineTypeFact(
            final ResolutionContext context,
            final TypeDescriptor declaredType,
            final FlowFact existing,
            final TypeDescriptor targetType) {
        final Set<TypeDescriptor> currentAlternatives;
        if (existing != null) {
            currentAlternatives = existing.nonNullAlternatives();
        } else {
            currentAlternatives = initialNonNullAlternatives(context, declaredType);
        }
        if (currentAlternatives == null) return new FlowFact(false, Set.of(targetType));

        final var narrowed = new LinkedHashSet<TypeDescriptor>();
        for (final var alternative : currentAlternatives) {
            if (context.typeCompatibility.canAssign(targetType, alternative)) {
                narrowed.add(alternative);
            } else if (context.typeCompatibility.canAssign(alternative, targetType)) {
                narrowed.add(targetType);
            }
        }
        if (narrowed.isEmpty()) narrowed.add(targetType);
        return new FlowFact(false, narrowed);
    }

    private record SumCasePartition(FlowFact matching, FlowFact nonMatching, boolean canMatch, boolean canNotMatch) {}

    private static SumCasePartition partitionSumCaseFact(
            final ResolutionContext context,
            final TypeDescriptor declaredType,
            final FlowFact existing,
            final TypeDescriptor caseType) {
        final var currentAlternatives =
                existing == null ? initialNonNullAlternatives(context, declaredType) : existing.nonNullAlternatives();
        final var mayBeNull = existing == null
                ? declaredType instanceof NullableDescriptor || declaredType instanceof NullDescriptor
                : existing.mayBeNull();
        if (currentAlternatives == null) {
            return new SumCasePartition(
                    new FlowFact(false, Set.of(caseType)), new FlowFact(mayBeNull, null), true, true);
        }

        final var expandedAlternatives = new LinkedHashSet<TypeDescriptor>();
        for (final var alternative : currentAlternatives) {
            TypeDescriptor baseType =
                    alternative instanceof ReferenceDescriptor reference ? reference.baseType() : alternative;
            if (baseType instanceof NullableDescriptor nullable) baseType = nullable.baseType();
            final var sum = context.sums.get(baseType.name());
            if (sum == null) {
                if (!isGeneratedSumCase(context, baseType.name())) {
                    return new SumCasePartition(
                            new FlowFact(false, Set.of(caseType)), new FlowFact(mayBeNull, null), true, true);
                }
                expandedAlternatives.add(alternative);
                continue;
            }
            final var arguments = baseType instanceof GenericDescriptor generic
                    ? generic.typeParameters()
                    : List.<TypeDescriptor>of();
            for (final var sumCase : sum.cases()) {
                final var generatedName = TypeDescriptor.ofName(sum.generatedCaseName(sumCase));
                expandedAlternatives.add(
                        arguments.isEmpty() ? generatedName : TypeDescriptor.genericOf(generatedName, arguments));
            }
        }

        final var matchingAlternatives = new LinkedHashSet<TypeDescriptor>();
        final var nonMatchingAlternatives = new LinkedHashSet<TypeDescriptor>();
        for (final var alternative : expandedAlternatives) {
            if (context.typeCompatibility.canAssign(caseType, alternative)) {
                matchingAlternatives.add(alternative);
            } else {
                nonMatchingAlternatives.add(alternative);
            }
        }
        return new SumCasePartition(
                new FlowFact(false, matchingAlternatives),
                new FlowFact(mayBeNull, nonMatchingAlternatives),
                !matchingAlternatives.isEmpty(),
                mayBeNull || !nonMatchingAlternatives.isEmpty());
    }

    static FlowFact nonNullFact(final ResolutionContext context, final TypeDescriptor declaredType) {
        final var alternatives = initialNonNullAlternatives(context, declaredType);
        return new FlowFact(false, alternatives);
    }

    private static Set<TypeDescriptor> initialNonNullAlternatives(
            final ResolutionContext context, final TypeDescriptor declaredType) {
        var baseType = declaredType instanceof NullableDescriptor nullable ? nullable.baseType() : declaredType;
        if (baseType instanceof ReferenceDescriptor reference) baseType = reference.baseType();
        if (baseType instanceof AnyDescriptor) return null;
        return Set.of(baseType);
    }

    private static TypeDescriptor effectiveType(final ResolutionContext context, final Bind binding) {
        return effectiveType(context, binding.type(), context.frame.flowState.get(binding.name()));
    }

    static TypeDescriptor effectiveType(
            final ResolutionContext context, final TypeDescriptor declaredType, final FlowFact fact) {
        if (fact == null) return declaredType;
        if (fact.nonNullAlternatives() != null
                && fact.mayBeNull()
                && fact.nonNullAlternatives().isEmpty()) return TypeDescriptor.ofNull();
        if (fact.nonNullAlternatives() == null) {
            if (!fact.mayBeNull() && declaredType instanceof NullableDescriptor nullable) {
                return nullable.baseType();
            }
            if (!fact.mayBeNull() && declaredType.isNullableTypeParameter()) {
                return ((TypeParameterDescriptor) declaredType).asNonNull();
            }
            return declaredType;
        }
        if (fact.nonNullAlternatives().isEmpty()) return TypeDescriptor.ofNever();

        final var commonType = context.typeCompatibility.commonTypeForAlternatives(fact.nonNullAlternatives());
        final var declaredBase =
                declaredType instanceof NullableDescriptor nullable ? nullable.baseType() : declaredType;
        final var effectiveBase =
                declaredBase instanceof ReferenceDescriptor ? new ReferenceDescriptor(commonType) : commonType;
        if (effectiveBase instanceof TypeParameterDescriptor parameter) {
            return parameter.admitsNullableArguments() && !fact.mayBeNull() ? parameter.asNonNull() : parameter;
        }
        return fact.mayBeNull() ? effectiveBase.toNullable() : effectiveBase;
    }

    static boolean isRefinable(final ResolutionContext context, final Token name) {
        return context.symbols.containsSymbol(name)
                && context.symbols.getSymbol(name).lvt() != SymbolTable.GLOBAL;
    }

    /// The refinement path of a read-only member chain: a root binding plus stable, read-only
    /// fields, properties, and sum payloads. Call results, array slots, mutable members, and
    /// custom getters deliberately have no path.
    static FlowPath stablePath(final ResolutionContext context, final Expr expression) {
        return switch (expression) {
            case Expr.Grouping grouping -> stablePath(context, grouping.expression);
            case Expr.Variable variable -> {
                if (variable.implicitFieldReceiver() != null) {
                    final var base = stablePath(context, variable.implicitFieldReceiver());
                    yield base != null && variable.implicitFieldReadOnly() ? base.member(variable.name.lexeme()) : null;
                }
                if (variable.implicitPropertyReceiver() != null) {
                    final var base = stablePath(context, variable.implicitPropertyReceiver());
                    yield base != null && variable.implicitPropertyReadOnly()
                            ? base.member(variable.name.lexeme())
                            : null;
                }
                yield rootPath(context, variable.name);
            }
            case Expr.Property property -> {
                if (!property.stableMember() || property.safeNavigation()) yield null;
                final var base = stablePath(context, property.receiver);
                yield base == null ? null : base.member(property.name.lexeme());
            }
            default -> null;
        };
    }

    /// The structural path of a write target. Unlike {@link #stablePath}, this ignores member
    /// stability so a write invalidates any fact that was asserted about the target.
    private static FlowPath structuralPath(final ResolutionContext context, final Expr expression) {
        return switch (expression) {
            case Expr.Grouping grouping -> structuralPath(context, grouping.expression);
            case Expr.Variable variable -> {
                if (variable.implicitFieldReceiver() != null) {
                    final var base = structuralPath(context, variable.implicitFieldReceiver());
                    yield base == null ? null : base.member(variable.name.lexeme());
                }
                if (variable.implicitPropertyReceiver() != null) {
                    final var base = structuralPath(context, variable.implicitPropertyReceiver());
                    yield base == null ? null : base.member(variable.name.lexeme());
                }
                yield rootPath(context, variable.name);
            }
            case Expr.Property property -> {
                final var base = structuralPath(context, property.receiver);
                yield base == null ? null : base.member(property.name.lexeme());
            }
            default -> null;
        };
    }

    private static FlowPath rootPath(final ResolutionContext context, final Token name) {
        if (!context.symbols.containsSymbol(name)) return null;
        final var binding = context.symbols.getSymbol(name);
        if (binding.lvt() == SymbolTable.GLOBAL) return null;
        return FlowPath.of(binding.name());
    }

    private static void invalidateWrittenPath(final ResolutionContext context, final Expr.Property property) {
        final var path = structuralPath(context, property);
        if (path != null) context.frame.flowState.removePath(path);
    }

    static Expr.Variable directVariable(final ResolutionContext context, final Expr expression) {
        return switch (expression) {
            case Expr.Variable variable -> variable;
            case Expr.Grouping grouping -> directVariable(context, grouping.expression);
            default -> null;
        };
    }

    private static TypeDescriptor resolveLiteral(final ResolutionContext context, final Expr.Literal literal) {
        final var where = literal.numericToken() == null ? SYNTHETIC_IDENTIFIER : literal.numericToken();
        if (literal.numericConversionCall() == null
                && literal.exactInteger() != null
                && literal.getType() instanceof IntDescriptor
                && (literal.foldedSignedInteger().compareTo(java.math.BigInteger.valueOf(Integer.MIN_VALUE)) < 0
                        || literal.foldedSignedInteger().compareTo(java.math.BigInteger.valueOf(Integer.MAX_VALUE))
                                > 0)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INTEGER_LITERAL_OUT_OF_RANGE,
                    where,
                    "Numeric literal is outside the default Int range."));
        }
        if (literal.numericConversionCall() == null
                && literal.exactInteger() != null
                && literal.getType() instanceof LongDescriptor
                && (literal.foldedSignedInteger().compareTo(java.math.BigInteger.valueOf(Long.MIN_VALUE)) < 0
                        || literal.foldedSignedInteger().compareTo(java.math.BigInteger.valueOf(Long.MAX_VALUE)) > 0)) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INTEGER_LITERAL_OUT_OF_RANGE,
                    where,
                    "Numeric literal is outside the default Long range."));
        }
        if (literal.numericConversionCall() == null
                && literal.exactDecimal() != null
                && literal.getType() instanceof FloatDescriptor
                && !Double.isFinite(literal.exactDecimal().doubleValue())) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.INTEGER_LITERAL_OUT_OF_RANGE,
                    where,
                    "Decimal literal is outside the finite Float range."));
        }
        return literal.getType();
    }

    private static boolean isNullLiteral(final ResolutionContext context, final Expr expression) {
        return switch (expression) {
            case Expr.Literal literal -> literal.value == null;
            case Expr.Grouping grouping -> isNullLiteral(context, grouping.expression);
            default -> false;
        };
    }

    private static boolean isNullComparison(final ResolutionContext context, final Expr.Binary binary) {
        return (binary.operator.type() == TokenType.EQUAL_EQUAL
                        || binary.operator.type() == TokenType.BANG_EQUAL
                        || binary.operator.type() == TokenType.EQUAL_EQUAL_EQUAL)
                && (isNullLiteral(context, binary.left) || isNullLiteral(context, binary.right));
    }

    private static boolean isIdentityComparable(final ResolutionContext context, final TypeDescriptor type) {
        final var identityType = identityViewType(context, type);
        if (identityType instanceof NominalDescriptor nominal && context.newtypes.containsKey(nominal.name()))
            return false;
        return identityType instanceof AnyDescriptor
                || identityType instanceof NominalDescriptor
                || identityType instanceof GenericDescriptor
                || identityType instanceof ArrayDescriptor
                || identityType instanceof FunctionDescriptor
                || identityType instanceof StringDescriptor;
    }

    private static TypeDescriptor identityViewType(final ResolutionContext context, final TypeDescriptor type) {
        if (type instanceof NullableDescriptor nullable) return identityViewType(context, nullable.baseType());
        if (type instanceof ReferenceDescriptor reference) return identityViewType(context, reference.baseType());
        return type;
    }

    /// Reports the type-checking diagnostic when `type` is a `T admits nullable` type parameter that flow
    /// analysis has not proved non-null. The diagnostic points at the use, not at the declaration.
    static void requireNullCheckForTypeParameter(
            final ResolutionContext context, final Expr expression, final TypeDescriptor type, final Token where) {
        final var baseType = type instanceof ReferenceDescriptor reference ? reference.baseType() : type;
        if (!(baseType instanceof TypeParameterDescriptor parameter) || !parameter.admitsNullableArguments()) return;
        context.diagnostics.abort(new ResolutionError(
                DiagnosticCatalog.NULLABLE_TYPE_PARAMETER_REQUIRES_NULL_CHECK,
                where,
                "`" + expressionName(expression) + "` has type `" + parameter.name()
                        + "`, which may be null. Check it against `null` before using it."));
    }

    static String expressionName(final Expr expression) {
        return switch (expression) {
            case Expr.Variable variable -> variable.name.lexeme();
            case Expr.Property property -> property.name.lexeme();
            case Expr.MemberCall call -> expressionName(call.receiver);
            case Expr.Index index -> expressionName(index.array);
            case Expr.Grouping grouping -> expressionName(grouping.expression);
            default -> "value";
        };
    }

    /// A direct `Task.value()` blocks without performing `Await`, so it bypasses an enclosing
    /// waiting policy and can deadlock during scope shutdown. The ZEP warns when the task's effect
    /// row is concretely empty; `await(task)` is the async-facing spelling.
    private static void warnDirectTaskValue(final ResolutionContext context, final Expr.MemberCall call) {
        if (!call.name.lexeme().equals("value") || !call.arguments.isEmpty()) return;
        TypeDescriptor receiver = call.receiver.getType();
        while (receiver instanceof ReferenceDescriptor reference) receiver = reference.baseType();
        while (receiver instanceof NullableDescriptor nullable) receiver = nullable.baseType();
        if (!(receiver instanceof GenericDescriptor task)
                || !task.name().equals("zeron.concurrent.Task")
                || task.typeParameters().size() != 2) return;
        if (!(task.typeParameters().get(1) instanceof EffectRowDescriptor row) || !row.isEmpty()) {
            return;
        }
        context.diagnostics.lint(
                call.name,
                DiagnosticCatalog.DIRECT_TASK_VALUE,
                "Task.value() blocks without performing Await; use await(task) so an enclosing "
                        + "Await handler controls the waiting policy.");
    }

    private static boolean isNullableOperandType(final TypeDescriptor type) {
        final var baseType = type instanceof ReferenceDescriptor reference ? reference.baseType() : type;
        return baseType.isNullableTypeParameter();
    }

    private static boolean isPrimitive(final ResolutionContext context, final TypeDescriptor type) {
        final var baseType = type instanceof NullableDescriptor nullable ? nullable.baseType() : type;
        return baseType instanceof IntDescriptor
                || baseType instanceof CharDescriptor
                || baseType instanceof LongDescriptor
                || baseType instanceof FloatDescriptor
                || baseType instanceof BooleanDescriptor;
    }
}
