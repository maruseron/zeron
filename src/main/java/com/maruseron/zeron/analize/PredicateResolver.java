package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.NamespaceMembers;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.domain.ArrayDescriptor;
import com.maruseron.zeron.domain.BindingMutability;
import com.maruseron.zeron.domain.BooleanDescriptor;
import com.maruseron.zeron.domain.ByteArrayDescriptor;
import com.maruseron.zeron.domain.FloatDescriptor;
import com.maruseron.zeron.domain.IntDescriptor;
import com.maruseron.zeron.domain.LongDescriptor;
import com.maruseron.zeron.domain.NewtypeRepresentations;
import com.maruseron.zeron.domain.NullableDescriptor;
import com.maruseron.zeron.domain.ResolutionError;
import com.maruseron.zeron.domain.StringDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.scan.TokenType;
import com.maruseron.zeron.verify.ConstantEvaluator;
import com.maruseron.zeron.verify.Formula;
import com.maruseron.zeron.verify.Formulas;
import com.maruseron.zeron.verify.PredicateEncoding;
import com.maruseron.zeron.verify.ScalarType;
import com.maruseron.zeron.verify.Term;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Checks predicate-function bodies against the scalar fact IR, expands direct predicate calls,
 * records normalized formulas, and maps direct calls in conditions to their fact transfer.
 */
final class PredicateResolver {
    private PredicateResolver() {}

    enum ParamKind {
        SCALAR,
        NEWTYPE,
        ARRAY
    }

    record ParamInfo(
            Token name, TypeDescriptor type, ParamKind kind, ScalarType carrier, boolean newtype, Term placeholder) {}

    record PredicateInfo(List<ParamInfo> params, Formula formula, String encoding, String display, boolean local) {}

    record PredicateLocation(
            String packageName,
            String sourcePath,
            ImportResolver.ImportEnvironment imports,
            Set<String> invalidImportAliases,
            String namespaceName) {}

    record ConditionTransfer(Formula whenTrue, Formula whenFalse) {}

    private record Constant(ScalarType type, Object value) {}

    static void resolveAll(
            final ResolutionContext context,
            final List<CompilationUnit> units,
            final Map<CompilationUnit, ImportResolver.ImportEnvironment> importsByUnit,
            final Map<CompilationUnit, Set<String>> invalidAliasesByUnit) {
        context.predicateInfos.clear();
        context.predicateLocations.clear();
        context.failedPredicates.clear();
        for (final var unit : units) {
            for (final var entry : NamespaceMembers.flatten(unit.declarations())) {
                if (entry.declaration() instanceof Stmt.Function function
                        && function.predicate()
                        && !unit.metadataOnly()) {
                    context.predicateLocations.put(
                            function,
                            new PredicateLocation(
                                    unit.packageName(),
                                    unit.sourcePath(),
                                    importsByUnit.get(unit),
                                    invalidAliasesByUnit.getOrDefault(unit, Set.of()),
                                    entry.namespaceName()));
                }
            }
        }
        // Decode exported predicates from compiled libraries before source predicates call them.
        for (final var unit : units) {
            if (!unit.metadataOnly()) continue;
            for (final var entry : NamespaceMembers.flatten(unit.declarations())) {
                if (!(entry.declaration() instanceof Stmt.Function function) || !function.predicate()) {
                    continue;
                }
                final var info = importedInfo(context, function);
                if (info != null) context.predicateInfos.put(function, info);
            }
        }
        for (final var unit : units) {
            if (unit.metadataOnly()) continue;
            for (final var entry : NamespaceMembers.flatten(unit.declarations())) {
                if (!(entry.declaration() instanceof Stmt.Function function) || !function.predicate()) {
                    continue;
                }
                final var location = context.predicateLocations.get(function);
                final var restored = enter(context, location);
                context.currentNamespaceName = entry.namespaceName();
                try {
                    if (!context.predicateInfos.containsKey(function) && !context.failedPredicates.contains(function)) {
                        Resolver.attempt(
                                context, () -> ensureFormula(context, function, function.name(), new ArrayList<>()));
                    }
                } finally {
                    restore(context, restored);
                }
            }
        }
    }

    /** True when a direct call to the declaration can transfer a checked predicate fact. */
    static boolean isCheckedPredicate(final ResolutionContext context, final Stmt.FunctionDeclaration declaration) {
        return declaration instanceof Stmt.Function function
                && function.predicate()
                && context.predicateInfos.containsKey(function);
    }

    /** The normalized formula established by a direct predicate call condition, or {@code null}. */
    static ConditionTransfer conditionTransfer(final ResolutionContext context, final Expr.Call call) {
        if (!(call.resolvedFunctionDeclaration() instanceof Stmt.Function callee) || !callee.predicate()) return null;
        final var info = context.predicateInfos.get(callee);
        if (info == null || call.arguments.size() != info.params().size()) return null;
        final var replacements = new LinkedHashMap<Term, Term>();
        for (int index = 0; index < info.params().size(); index++) {
            final var argument = argumentTerm(context, info.params().get(index), call.arguments.get(index));
            if (argument == null) return null;
            replacements.put(info.params().get(index).placeholder(), argument);
        }
        final var formula = Formulas.substitute(info.formula(), replacements);
        return new ConditionTransfer(formula, Formulas.not(formula));
    }

    private static Term argumentTerm(
            final ResolutionContext context, final ParamInfo parameter, final Expr expression) {
        if (parameter.kind() == ParamKind.ARRAY) {
            final var path = ExpressionFlowResolver.stablePath(context, expression);
            if (path == null) return null;
            return new Term.Path(path.root(), path.members(), ScalarType.INT);
        }
        final var term = ScalarFacts.term(context, expression);
        if (term == null) return null;
        if (parameter.newtype()) {
            return term instanceof Term.Carrier carrier ? carrier.value() : null;
        }
        return term instanceof Term.Carrier ? null : term;
    }

    private static Formula ensureFormula(
            final ResolutionContext context,
            final Stmt.Function function,
            final Token where,
            final List<Stmt.Function> stack) {
        final var existing = context.predicateInfos.get(function);
        if (existing != null) return existing.formula();
        if (context.failedPredicates.contains(function)) {
            throw error(
                    context,
                    DiagnosticCatalog.INVALID_PREDICATE_BODY,
                    where,
                    "Predicate '" + function.name().lexeme()
                            + "' was rejected; fix its declaration before calling it from another predicate.");
        }
        final var location = context.predicateLocations.get(function);
        if (location == null) {
            final var imported = importedInfo(context, function);
            if (imported != null) context.predicateInfos.put(function, imported);
            return imported == null ? null : imported.formula();
        }
        if (stack.contains(function)) {
            throw cycleError(context, where, stack, function);
        }
        stack.add(function);
        final var restored = enter(context, location);
        try {
            final var info = localInfo(context, function, stack);
            context.predicateInfos.put(function, info);
            return info.formula();
        } catch (final ResolutionError failure) {
            context.failedPredicates.add(function);
            throw failure;
        } finally {
            restore(context, restored);
            stack.removeLast();
        }
    }

    private record Restored(
            String packageName,
            String sourcePath,
            ImportResolver.ImportEnvironment imports,
            Set<String> invalidImportAliases,
            String namespaceName) {}

    private static Restored enter(final ResolutionContext context, final PredicateLocation location) {
        final var restored = new Restored(
                context.packageName,
                context.currentSourcePath,
                context.currentImports,
                context.invalidImportAliases,
                context.currentNamespaceName);
        if (location != null) {
            context.packageName = location.packageName();
            context.currentSourcePath = location.sourcePath();
            context.currentImports = location.imports();
            context.invalidImportAliases = location.invalidImportAliases();
            context.currentNamespaceName = location.namespaceName();
        }
        return restored;
    }

    private static void restore(final ResolutionContext context, final Restored restored) {
        context.packageName = restored.packageName();
        context.currentSourcePath = restored.sourcePath();
        context.currentImports = restored.imports();
        context.invalidImportAliases = restored.invalidImportAliases();
        context.currentNamespaceName = restored.namespaceName();
    }

    private static PredicateInfo importedInfo(final ResolutionContext context, final Stmt.Function function) {
        final var encoding = function.predicateEncoding();
        if (encoding == null || encoding.isBlank()) return null;
        final var params = new ArrayList<ParamInfo>();
        for (int index = 0; index < function.parameters().size(); index++) {
            final var type = function.typeDescriptor().parameters().get(index);
            final var parameter = tryParameterInfo(context, function, index, type);
            if (parameter == null) return null;
            params.add(parameter);
        }
        final var placeholders = params.stream().map(ParamInfo::placeholder).toList();
        final var formula = PredicateEncoding.decode(encoding, placeholders);
        if (formula == null) return null;
        return new PredicateInfo(List.copyOf(params), formula, encoding, displayFormula(formula, params), false);
    }

    private static PredicateInfo localInfo(
            final ResolutionContext context, final Stmt.Function function, final List<Stmt.Function> stack) {
        if (!function.typeDescriptor().typeParameters().isEmpty()
                || !function.typeDescriptor().raisedEffects().isEmpty()) {
            throw declarationError(
                    context,
                    function,
                    "A predicate function cannot be generic or declare raised effects; use an ordinary Boolean function.");
        }
        if (!(function.typeDescriptor().returnType() instanceof BooleanDescriptor)) {
            throw declarationError(context, function, "A predicate function must return Boolean.");
        }
        if (function.variadic() || !function.defaultValues().isEmpty()) {
            throw declarationError(
                    context, function, "Predicate functions do not support variadic parameters or parameter defaults.");
        }
        final var params = new ArrayList<ParamInfo>();
        for (int index = 0; index < function.parameters().size(); index++) {
            final var type = function.typeDescriptor().parameters().get(index);
            params.add(parameterInfo(context, function, index, type, true));
        }
        if (!function.body().isEmpty() && !(function.body().getFirst() instanceof Stmt.Return)) {
            throw error(
                    context,
                    DiagnosticCatalog.INVALID_PREDICATE_BODY,
                    function.name(),
                    "A predicate function requires an expression body; use an ordinary Boolean function.");
        }
        if (function.body().isEmpty()
                || !(function.body().getFirst() instanceof Stmt.Return returned)
                || returned.value() == null) {
            throw error(
                    context,
                    DiagnosticCatalog.INVALID_PREDICATE_BODY,
                    function.name(),
                    "A predicate function requires a Boolean expression body.");
        }
        final var byName = new LinkedHashMap<String, ParamInfo>();
        for (int index = 0; index < params.size(); index++) {
            byName.putIfAbsent(params.get(index).name().lexeme(), params.get(index));
        }
        final var formula = lowerFormula(context, function, byName, returned.value(), function.name(), stack);
        final var normalized = Formulas.normalize(formula);
        final String encoding;
        if (function.isPublic()) {
            final var placeholders = params.stream().map(ParamInfo::placeholder).toList();
            encoding = PredicateEncoding.encode(normalized, placeholders);
            if (encoding == null) {
                throw error(
                        context,
                        DiagnosticCatalog.INVALID_PREDICATE_BODY,
                        function.name(),
                        "The predicate formula cannot be exported in encoding version " + PredicateEncoding.VERSION
                                + ".");
            }
        } else {
            encoding = null;
        }
        return new PredicateInfo(List.copyOf(params), normalized, encoding, displayFormula(normalized, params), true);
    }

    private record ParamAttempt(ParamInfo info, String message) {}

    static ParamInfo parameterInfo(
            final ResolutionContext context,
            final Stmt.FunctionDeclaration function,
            final int index,
            final TypeDescriptor type,
            final boolean local) {
        final var attempt = attemptParameterInfo(context, function, index, type);
        if (attempt.message() != null) {
            throw parameterError(context, function, function.parameters().get(index), attempt.message());
        }
        return attempt.info();
    }

    static ParamInfo tryParameterInfo(
            final ResolutionContext context,
            final Stmt.FunctionDeclaration function,
            final int index,
            final TypeDescriptor type) {
        return attemptParameterInfo(context, function, index, type).info();
    }

    private static ParamAttempt attemptParameterInfo(
            final ResolutionContext context,
            final Stmt.FunctionDeclaration function,
            final int index,
            final TypeDescriptor type) {
        final var name = function.parameters().get(index);
        final var placeholderToken = new Token(
                TokenType.IDENTIFIER,
                "$zeron$predicate$p" + index,
                null,
                function.name().line());
        if (type instanceof NullableDescriptor) {
            return new ParamAttempt(null, "Predicate parameters cannot be nullable in version 1.");
        }
        if (type instanceof FloatDescriptor) {
            return new ParamAttempt(null, "Float parameters are not supported in predicates in version 1.");
        }
        if (type instanceof ArrayDescriptor || type instanceof ByteArrayDescriptor) {
            return new ParamAttempt(
                    new ParamInfo(
                            name,
                            type,
                            ParamKind.ARRAY,
                            ScalarType.INT,
                            false,
                            new Term.Path(placeholderToken, List.of(), ScalarType.INT)),
                    null);
        }
        if (type instanceof IntDescriptor) {
            return new ParamAttempt(scalarParameter(name, type, ScalarType.INT, placeholderToken), null);
        }
        if (type instanceof LongDescriptor) {
            return new ParamAttempt(scalarParameter(name, type, ScalarType.LONG, placeholderToken), null);
        }
        if (type instanceof BooleanDescriptor) {
            return new ParamAttempt(scalarParameter(name, type, ScalarType.BOOLEAN, placeholderToken), null);
        }
        if (type instanceof StringDescriptor) {
            return new ParamAttempt(scalarParameter(name, type, ScalarType.STRING, placeholderToken), null);
        }
        if (type instanceof com.maruseron.zeron.domain.NominalDescriptor nominal) {
            final var newtype = context.newtypes.get(nominal.name());
            if (newtype == null || newtype.validator() == null) {
                return new ParamAttempt(
                        null,
                        "A predicate parameter must be Int, Long, Boolean, String, a guarded newtype over a scalar carrier, or an array or string reference.");
            }
            final var carrier = scalarType(NewtypeRepresentations.resolveRead(type));
            if (carrier == null) {
                return new ParamAttempt(
                        null,
                        "A guarded newtype predicate parameter must have an Int, Long, Boolean, or String carrier.");
            }
            final var placeholder = new Term.Path(placeholderToken, List.of(), carrier);
            return new ParamAttempt(new ParamInfo(name, type, ParamKind.NEWTYPE, carrier, true, placeholder), null);
        }
        return new ParamAttempt(
                null,
                "A predicate parameter must be Int, Long, Boolean, String, a guarded newtype over a scalar carrier, or an array or string reference.");
    }

    private static ParamInfo scalarParameter(
            final Token name, final TypeDescriptor type, final ScalarType carrier, final Token placeholderToken) {
        return new ParamInfo(
                name, type, ParamKind.SCALAR, carrier, false, new Term.Path(placeholderToken, List.of(), carrier));
    }

    private static ScalarType scalarType(final TypeDescriptor type) {
        if (type instanceof IntDescriptor) return ScalarType.INT;
        if (type instanceof LongDescriptor) return ScalarType.LONG;
        if (type instanceof BooleanDescriptor) return ScalarType.BOOLEAN;
        if (type instanceof StringDescriptor) return ScalarType.STRING;
        return null;
    }

    static Formula lowerFormula(
            final ResolutionContext context,
            final Stmt.FunctionDeclaration function,
            final Map<String, ParamInfo> parameters,
            final Expr expression,
            final Token where,
            final List<Stmt.Function> stack) {
        final var expr = ungroup(expression);
        if (expr instanceof Expr.Literal literal) {
            if (literal.value instanceof Boolean value) {
                return value ? Formula.TRUE : Formula.FALSE;
            }
            throw bodyError(
                    context,
                    where,
                    "A predicate body must be a Boolean fact expression; use an ordinary Boolean function.");
        }
        if (expr instanceof Expr.Unary unary
                && (unary.operator.type() == TokenType.NOT || unary.operator.type() == TokenType.BANG)) {
            return Formulas.not(lowerFormula(context, function, parameters, unary.right, where, stack));
        }
        if (expr instanceof Expr.Logical logical) {
            final var left = lowerFormula(context, function, parameters, logical.left, where, stack);
            final var right = lowerFormula(context, function, parameters, logical.right, where, stack);
            return logical.operator.type() == TokenType.AND ? Formulas.and(left, right) : Formulas.or(left, right);
        }
        if (expr instanceof Expr.Binary binary && isComparison(binary.operator.type())) {
            final var left = lowerTerm(context, function, parameters, binary.left, where, stack);
            final var right = lowerTerm(context, function, parameters, binary.right, where, stack);
            return compare(context, where, binary.operator.type(), left, right);
        }
        if (expr instanceof Expr.Call call) {
            return lowerPredicateCall(context, function, parameters, call, stack);
        }
        if (expr instanceof Expr.Variable variable) {
            final var parameter = parameters.get(variable.name.lexeme());
            if (parameter != null) {
                if (parameter.kind() == ParamKind.ARRAY) {
                    throw bodyError(
                            context,
                            where,
                            "An array parameter can be observed only through '.length' in a predicate.");
                }
                if (parameter.carrier() != ScalarType.BOOLEAN) {
                    throw bodyError(
                            context,
                            where,
                            "A predicate body must be a Boolean fact expression; use an ordinary Boolean function.");
                }
                return Formulas.atom(
                        Formula.CompareOperator.EQUAL,
                        parameter.newtype() ? new Term.Carrier(parameter.placeholder()) : parameter.placeholder(),
                        new Term.Constant(ScalarType.BOOLEAN, true));
            }
            final var constant = topLevelConstant(context, function, parameters, variable.name, where);
            if (constant.type() == ScalarType.BOOLEAN && constant.value() instanceof Boolean value) {
                return value ? Formula.TRUE : Formula.FALSE;
            }
            throw bodyError(
                    context,
                    where,
                    "A predicate body must be a Boolean fact expression; use an ordinary Boolean function.");
        }
        if (expr instanceof Expr.Grouping grouping) {
            return lowerFormula(context, function, parameters, grouping.expression, where, stack);
        }
        throw bodyError(
                context,
                where,
                "A predicate body may contain only comparisons, 'and', 'or', 'not', supported scalar terms, and direct predicate calls; use an ordinary Boolean function.");
    }

    private static Formula lowerPredicateCall(
            final ResolutionContext context,
            final Stmt.FunctionDeclaration function,
            final Map<String, ParamInfo> parameters,
            final Expr.Call call,
            final List<Stmt.Function> stack) {
        if (!call.explicitTypeArguments.isEmpty()) {
            throw bodyError(
                    context, call.callee, "A predicate body can call only non-generic predicate functions directly.");
        }
        final var functionName = MemberInteropResolver.resolveFunctionName(context, call.callee.lexeme(), call.callee);
        final var declaration = functionName == null ? null : context.functions.get(functionName);
        if (!(declaration instanceof Stmt.Function callee) || !callee.predicate()) {
            throw bodyError(
                    context,
                    call.callee,
                    "A predicate body may call only predicate functions; ordinary functions, constructors, and external functions are not allowed.");
        }
        if (stack.contains(callee)) {
            throw cycleError(context, call.callee, stack, callee);
        }
        final var calleeFormula = ensureFormula(context, callee, call.callee, stack);
        final var info = context.predicateInfos.get(callee);
        if (calleeFormula == null || info == null) {
            throw bodyError(
                    context,
                    call.callee,
                    "Predicate '" + callee.name().lexeme()
                            + "' has no usable exported formula, so its call cannot be expanded.");
        }
        if (call.arguments.size() != info.params().size()) {
            throw bodyError(
                    context,
                    call.callee,
                    "Predicate '" + callee.name().lexeme() + "' expects "
                            + info.params().size() + " argument(s).");
        }
        final var replacements = new LinkedHashMap<Term, Term>();
        for (int index = 0; index < info.params().size(); index++) {
            final var target = info.params().get(index);
            final var argument = call.arguments.get(index);
            final Term term;
            if (target.kind() == ParamKind.ARRAY) {
                term = lowerArrayArgument(
                        context, function, parameters, target, argument, whereOf(argument, call.callee));
                if (term == null) {
                    throw bodyError(
                            context,
                            whereOf(argument, call.callee),
                            "An array argument to a predicate must be a predicate array parameter.");
                }
            } else {
                final var lowered =
                        lowerTerm(context, function, parameters, argument, whereOf(argument, call.callee), stack);
                if (target.newtype()) {
                    if (!(lowered instanceof Term.Carrier carrier)) {
                        throw bodyError(
                                context,
                                whereOf(argument, call.callee),
                                "A guarded-newtype predicate parameter requires a matching newtype argument.");
                    }
                    term = carrier.value();
                } else {
                    if (lowered instanceof Term.Carrier || lowered.type() != target.carrier()) {
                        throw bodyError(
                                context,
                                whereOf(argument, call.callee),
                                "Predicate argument type does not match parameter '"
                                        + target.name().lexeme() + "'.");
                    }
                    term = lowered;
                }
            }
            replacements.put(target.placeholder(), term);
        }
        return Formulas.substitute(calleeFormula, replacements);
    }

    private static Term lowerArrayArgument(
            final ResolutionContext context,
            final Stmt.FunctionDeclaration function,
            final Map<String, ParamInfo> parameters,
            final ParamInfo target,
            final Expr expression,
            final Token where) {
        final var expr = ungroup(expression);
        if (expr instanceof Expr.Variable variable) {
            final var parameter = parameters.get(variable.name.lexeme());
            if (parameter != null) {
                if (parameter.kind() != ParamKind.ARRAY || !sameArrayType(context, parameter.type(), target.type())) {
                    return null;
                }
                return parameter.placeholder();
            }
        }
        return null;
    }

    private static boolean sameArrayType(
            final ResolutionContext context, final TypeDescriptor left, final TypeDescriptor right) {
        return left.equals(right);
    }

    private static Term lowerTerm(
            final ResolutionContext context,
            final Stmt.FunctionDeclaration function,
            final Map<String, ParamInfo> parameters,
            final Expr expression,
            final Token where,
            final List<Stmt.Function> stack) {
        final var expr = ungroup(expression);
        if (expr instanceof Expr.Grouping grouping) {
            return lowerTerm(context, function, parameters, grouping.expression, where, stack);
        }
        if (expr instanceof Expr.Variable variable) {
            final var parameter = parameters.get(variable.name.lexeme());
            if (parameter != null) {
                if (parameter.kind() == ParamKind.ARRAY) {
                    throw bodyError(
                            context,
                            where,
                            "An array parameter can be observed only through '.length' in a predicate.");
                }
                return parameter.newtype() ? new Term.Carrier(parameter.placeholder()) : parameter.placeholder();
            }
            final var constant = topLevelConstant(context, function, parameters, variable.name, where);
            return new Term.Constant(constant.type(), constant.value());
        }
        if (expr instanceof Expr.Literal literal) {
            return literalTerm(context, where, literal);
        }
        if (expr instanceof Expr.Property property) {
            if (!property.safeNavigation() && property.name.lexeme().equals("length")) {
                final var receiver = ungroup(property.receiver);
                if (receiver instanceof Expr.Variable variable) {
                    final var parameter = parameters.get(variable.name.lexeme());
                    if (parameter != null && parameter.kind() == ParamKind.ARRAY) {
                        return new Term.Length(parameter.placeholder());
                    }
                    if (parameter != null && parameter.carrier() == ScalarType.STRING) {
                        return new Term.Length(parameter.placeholder());
                    }
                }
            }
            throw bodyError(
                    context,
                    property.name,
                    "Predicate bodies cannot read fields or properties; only '.length' on an array or string parameter is allowed.");
        }
        if (expr instanceof Expr.MemberCall call) {
            if (call.name.lexeme().equals("length") && call.arguments.isEmpty()) {
                final var receiver = ungroup(call.receiver);
                if (receiver instanceof Expr.Variable variable) {
                    final var parameter = parameters.get(variable.name.lexeme());
                    if (parameter != null && parameter.carrier() == ScalarType.STRING) {
                        return new Term.Length(parameter.placeholder());
                    }
                }
            }
            throw bodyError(
                    context,
                    call.name,
                    "Predicate bodies cannot call methods or constructors; use an ordinary Boolean function.");
        }
        if (expr instanceof Expr.Binary binary) {
            final var folded = ConstantEvaluator.evaluate(binary);
            if (folded.known()) {
                return constantTerm(context, where, folded.value());
            }
            final var operator = binary.operator.type();
            if (operator == TokenType.PLUS || operator == TokenType.MINUS) {
                final var left = lowerTerm(context, function, parameters, binary.left, where, stack);
                final var right = lowerTerm(context, function, parameters, binary.right, where, stack);
                if (left.type() != right.type() || (left.type() != ScalarType.INT && left.type() != ScalarType.LONG)) {
                    throw bodyError(
                            context, binary.operator, "Predicate arithmetic requires matching Int or Long operands.");
                }
                if (!safeArithmetic(operator, left, right)) {
                    throw arithmeticError(context, binary.operator);
                }
                return operator == TokenType.PLUS ? new Term.Add(left, right) : new Term.Sub(left, right);
            }
            throw bodyError(
                    context,
                    binary.operator,
                    "Predicate bodies support only comparisons and supported scalar terms; use an ordinary Boolean function.");
        }
        if (expr instanceof Expr.Unary unary) {
            final var folded = ConstantEvaluator.evaluate(unary);
            if (folded.known()) {
                return constantTerm(context, where, folded.value());
            }
            final var operator = unary.operator.type();
            if (operator == TokenType.PLUS) {
                final var value = lowerTerm(context, function, parameters, unary.right, where, stack);
                if (value.type() != ScalarType.INT && value.type() != ScalarType.LONG) {
                    throw bodyError(context, unary.operator, "Predicate arithmetic requires Int or Long operands.");
                }
                return value;
            }
            if (operator == TokenType.MINUS) {
                throw arithmeticError(context, unary.operator);
            }
            throw bodyError(
                    context,
                    unary.operator,
                    "Predicate bodies support only comparisons and supported scalar terms; use an ordinary Boolean function.");
        }
        if (expr instanceof Expr.Call) {
            throw bodyError(
                    context, where, "A predicate call produces a Boolean formula and cannot be used as a scalar term.");
        }
        if (expr instanceof Expr.Unsafe) {
            throw bodyError(
                    context,
                    where,
                    "Unsafe expressions are not allowed in a predicate body; use an ordinary Boolean function.");
        }
        if (expr instanceof Expr.TypeTest || expr instanceof Expr.SumCaseTest) {
            throw bodyError(
                    context,
                    where,
                    "Type and null tests are not allowed in a predicate body; type/null flow facts stay in the flow layer.");
        }
        throw bodyError(
                context,
                where,
                "Predicate bodies may use only parameters, literals, literal-initialized public immutable scalar or String values, and supported scalar terms; allocations, calls, and member reads are not allowed.");
    }

    private static boolean safeArithmetic(final TokenType operator, final Term left, final Term right) {
        if (left instanceof Term.Constant && right instanceof Term.Constant) {
            return true;
        }
        if (operator == TokenType.PLUS) {
            if (isZero(left) || isZero(right)) return true;
            // Length is non-negative, so adding a non-positive constant cannot overflow.
            if (left instanceof Term.Length && nonPositiveConstant(right)) return true;
            return right instanceof Term.Length && nonPositiveConstant(left);
        }
        if (isZero(right)) return true;
        if (left.equals(right)) return true;
        // Two non-negative lengths and a non-negative constant difference are bounded by [-MAX, MAX].
        if (left instanceof Term.Length) {
            if (right instanceof Term.Length) return true;
            return nonNegativeConstant(right);
        }
        return nonNegativeConstant(left) && right instanceof Term.Length;
    }

    private static boolean nonNegativeConstant(final Term term) {
        return term instanceof Term.Constant constant
                && constant.value() instanceof Number number
                && number.longValue() >= 0;
    }

    private static boolean nonPositiveConstant(final Term term) {
        return term instanceof Term.Constant constant
                && constant.value() instanceof Number number
                && number.longValue() <= 0;
    }

    private static boolean isZero(final Term term) {
        return term instanceof Term.Constant constant
                && constant.value() instanceof Number number
                && number.longValue() == 0;
    }

    private static Constant topLevelConstant(
            final ResolutionContext context,
            final Stmt.FunctionDeclaration function,
            final Map<String, ParamInfo> parameters,
            final Token name,
            final Token where) {
        if (name.type() == TokenType.THIS) {
            throw bodyError(
                    context,
                    name,
                    "A predicate body cannot read 'this'; use an ordinary Boolean function for instance state.");
        }
        final var symbol = MemberInteropResolver.resolveTopLevelValueSymbol(context, name);
        if (symbol == null) {
            throw bodyError(
                    context,
                    name,
                    "Predicate bodies can use only their own parameters, literals, and literal-initialized public immutable scalar or String values; '"
                            + name.lexeme() + "' is not one of those.");
        }
        Stmt.Var declaration = null;
        for (final var entry : context.topLevelValues.entrySet()) {
            if (context.topLevelValueSymbols.get(entry.getKey()) == symbol) {
                declaration = entry.getValue();
                break;
            }
        }
        if (declaration == null
                || !declaration.isPublic()
                || declaration.mutability() != BindingMutability.IMMUTABLE
                || declaration.initializer() == null) {
            throw bodyError(
                    context,
                    name,
                    "Predicate bodies can use only public immutable values with literal initializers; '" + name.lexeme()
                            + "' is not eligible.");
        }
        final var evaluated = ConstantEvaluator.evaluate(declaration.initializer());
        if (!evaluated.known()) {
            throw bodyError(
                    context,
                    name,
                    "Predicate bodies can use only literal-initialized public immutable scalar or String values; '"
                            + name.lexeme() + "' is not a compile-time constant.");
        }
        return constant(context, where, evaluated.value());
    }

    private static Term literalTerm(final ResolutionContext context, final Token where, final Expr.Literal literal) {
        if (literal.value == null) {
            throw bodyError(context, where, "Null is not a supported predicate term in version 1.");
        }
        if (literal.value instanceof Double
                || literal.value instanceof Float
                || literal.getType() instanceof FloatDescriptor) {
            throw bodyError(context, where, "Float terms are not supported in predicate bodies in version 1.");
        }
        return constantTerm(context, where, literal.value);
    }

    private static Term constantTerm(final ResolutionContext context, final Token where, final Object value) {
        final var normalized = value instanceof Character character ? (Object) (int) character : value;
        if (normalized instanceof Double || normalized instanceof Float) {
            throw bodyError(context, where, "Float terms are not supported in predicate bodies in version 1.");
        }
        final var scalar = switch (normalized) {
            case Integer _ -> ScalarType.INT;
            case Long _ -> ScalarType.LONG;
            case Boolean _ -> ScalarType.BOOLEAN;
            case String _ -> ScalarType.STRING;
            default -> null;
        };
        if (scalar == null) {
            throw bodyError(
                    context,
                    where,
                    "Predicate bodies support only Int, Long, Boolean, and String literals and compile-time constants.");
        }
        return new Term.Constant(scalar, normalized);
    }

    private static Constant constant(final ResolutionContext context, final Token where, final Object value) {
        final var term = constantTerm(context, where, value);
        return new Constant(term.type(), ((Term.Constant) term).value());
    }

    private static Formula compare(
            final ResolutionContext context,
            final Token where,
            final TokenType operator,
            final Term left,
            final Term right) {
        if (left.type() != right.type()) {
            throw bodyError(context, where, "Predicate comparison operands must have the same scalar type.");
        }
        if (operator == TokenType.EQUAL_EQUAL) {
            return Formulas.atom(Formula.CompareOperator.EQUAL, left, right);
        }
        if (operator == TokenType.BANG_EQUAL) {
            return Formulas.not(Formulas.atom(Formula.CompareOperator.EQUAL, left, right));
        }
        if (left.type() != ScalarType.INT && left.type() != ScalarType.LONG) {
            throw bodyError(context, where, "Ordered predicate comparisons require Int or Long operands.");
        }
        return switch (operator) {
            case LESS -> Formulas.atom(Formula.CompareOperator.LESS, left, right);
            case LESS_EQUAL -> Formulas.atom(Formula.CompareOperator.LESS_EQUAL, left, right);
            case GREATER -> Formulas.atom(Formula.CompareOperator.LESS, right, left);
            case GREATER_EQUAL -> Formulas.atom(Formula.CompareOperator.LESS_EQUAL, right, left);
            default ->
                throw bodyError(context, where, "Predicate bodies support only comparison and Boolean fact operators.");
        };
    }

    private static boolean isComparison(final TokenType operator) {
        return operator == TokenType.EQUAL_EQUAL
                || operator == TokenType.BANG_EQUAL
                || operator == TokenType.LESS
                || operator == TokenType.LESS_EQUAL
                || operator == TokenType.GREATER
                || operator == TokenType.GREATER_EQUAL;
    }

    private static Expr ungroup(final Expr expression) {
        var current = expression;
        while (current instanceof Expr.Grouping grouping) current = grouping.expression;
        return current;
    }

    private static Token whereOf(final Expr expression, final Token fallback) {
        final var expr = ungroup(expression);
        return switch (expr) {
            case Expr.Variable variable -> variable.name;
            case Expr.Literal literal when literal.numericToken() != null -> literal.numericToken();
            case Expr.Call call -> call.callee;
            case Expr.MemberCall call -> call.name;
            case Expr.Property property -> property.name;
            default -> fallback;
        };
    }

    private static ResolutionError cycleError(
            final ResolutionContext context,
            final Token where,
            final List<Stmt.Function> stack,
            final Stmt.Function repeated) {
        final var start = stack.indexOf(repeated);
        final var names = new ArrayList<String>();
        if (start >= 0) {
            for (int index = start; index < stack.size(); index++) {
                names.add(stack.get(index).name().lexeme());
            }
        }
        names.add(repeated.name().lexeme());
        return error(
                context,
                DiagnosticCatalog.PREDICATE_CYCLE,
                where,
                "Predicate call cycle detected: " + String.join(" -> ", names) + ".");
    }

    private static ResolutionError declarationError(
            final ResolutionContext context, final Stmt.Function function, final String message) {
        return error(context, DiagnosticCatalog.INVALID_PREDICATE_DECLARATION, function.name(), message);
    }

    private static ResolutionError parameterError(
            final ResolutionContext context,
            final Stmt.FunctionDeclaration function,
            final Token parameter,
            final String message) {
        return error(context, DiagnosticCatalog.INVALID_PREDICATE_DECLARATION, parameter, message);
    }

    private static ResolutionError bodyError(final ResolutionContext context, final Token where, final String message) {
        return error(context, DiagnosticCatalog.INVALID_PREDICATE_BODY, where, message);
    }

    private static ResolutionError arithmeticError(final ResolutionContext context, final Token where) {
        return error(
                context,
                DiagnosticCatalog.PREDICATE_ARITHMETIC_OVERFLOW,
                where,
                "Predicate arithmetic requires an overflow-safety proof; arbitrary arithmetic such as 'x + 1' is rejected in version 1.");
    }

    private static ResolutionError error(
            final ResolutionContext context,
            final DiagnosticCatalog.Entry code,
            final Token token,
            final String message) {
        return new ResolutionError(code, token, message, context.currentSourcePath);
    }

    private static String displayFormula(final Formula formula, final List<ParamInfo> parameters) {
        final var names = new LinkedHashMap<Token, String>();
        for (final var parameter : parameters) {
            if (parameter.placeholder() instanceof Term.Path path) {
                names.put(path.root(), parameter.name().lexeme());
            }
        }
        return displayFormula(formula, names);
    }

    static String displayFormula(final Formula formula, final Map<Token, String> names) {
        return switch (formula) {
            case Formula.TrueFormula _ -> "true";
            case Formula.FalseFormula _ -> "false";
            case Formula.Atom atom ->
                displayTerm(atom.left(), names) + " " + atom.operator().spelling() + " "
                        + displayTerm(atom.right(), names);
            case Formula.NamedPredicate predicate ->
                predicate.name() + "("
                        + String.join(
                                ", ",
                                predicate.arguments().stream()
                                        .map(argument -> displayTerm(argument, names))
                                        .toList())
                        + ")";
            case Formula.Not not ->
                switch (not.operand()) {
                    case Formula.Atom atom
                    when atom.operator() == Formula.CompareOperator.EQUAL ->
                        displayTerm(atom.left(), names) + " != " + displayTerm(atom.right(), names);
                    default -> "not (" + displayFormula(not.operand(), names) + ")";
                };
            case Formula.And and -> joinDisplay(and.operands(), names, " and ");
            case Formula.Or or -> joinDisplay(or.operands(), names, " or ");
        };
    }

    private static String joinDisplay(
            final List<Formula> operands, final Map<Token, String> names, final String joiner) {
        final var builder = new StringBuilder();
        for (int index = 0; index < operands.size(); index++) {
            if (index > 0) builder.append(joiner);
            final var text = displayFormula(operands.get(index), names);
            final var compound =
                    operands.get(index) instanceof Formula.And || operands.get(index) instanceof Formula.Or;
            if (compound) builder.append('(').append(text).append(')');
            else builder.append(text);
        }
        return builder.toString();
    }

    private static String displayTerm(final Term term, final Map<Token, String> names) {
        return switch (term) {
            case Term.Constant constant -> displayConstant(constant);
            case Term.Path path -> names.getOrDefault(path.root(), path.root().lexeme());
            case Term.Carrier carrier -> displayTerm(carrier.value(), names);
            case Term.Length length -> displayTerm(length.value(), names) + ".length";
            case Term.Add add -> "(" + displayTerm(add.left(), names) + " + " + displayTerm(add.right(), names) + ")";
            case Term.Sub sub -> "(" + displayTerm(sub.left(), names) + " - " + displayTerm(sub.right(), names) + ")";
            case Term.Neg neg -> "-(" + displayTerm(neg.value(), names) + ")";
        };
    }

    private static String displayConstant(final Term.Constant constant) {
        if (constant.type() == ScalarType.STRING) {
            return "\""
                    + ((String) constant.value())
                            .replace("\\", "\\\\")
                            .replace("\"", "\\\"")
                            .replace("\n", "\\n")
                            .replace("\r", "\\r")
                            .replace("\t", "\\t")
                    + "\"";
        }
        return String.valueOf(constant.value());
    }
}
