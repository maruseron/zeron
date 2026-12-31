package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.NamespaceMembers;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.domain.ArrayDescriptor;
import com.maruseron.zeron.domain.BooleanDescriptor;
import com.maruseron.zeron.domain.ByteArrayDescriptor;
import com.maruseron.zeron.domain.IntDescriptor;
import com.maruseron.zeron.domain.LongDescriptor;
import com.maruseron.zeron.domain.NominalDescriptor;
import com.maruseron.zeron.domain.ResolutionError;
import com.maruseron.zeron.domain.StringDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeFormatter;
import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.scan.TokenType;
import com.maruseron.zeron.verify.Formula;
import com.maruseron.zeron.verify.Formulas;
import com.maruseron.zeron.verify.PredicateEncoding;
import com.maruseron.zeron.verify.ScalarType;
import com.maruseron.zeron.verify.Term;
import com.maruseron.zeron.verify.Truth;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/// ZEP-0256: checks return refinements, normalizes them into closed formulas over the result
/// binder and positional parameters, proves them at normal returns, and transfers call-result
/// facts to immutable locals.
final class ReturnRefinementResolver {
    private ReturnRefinementResolver() {}

    record ReturnRefinementInfo(
            PredicateResolver.ParamInfo result,
            List<PredicateResolver.ParamInfo> params,
            Formula formula,
            String display,
            String encoding) {}

    private record ResultTarget(
            PredicateResolver.ParamInfo info, boolean observable, boolean newtype, TypeDescriptor type) {}

    private record CallTarget(Stmt.FunctionDeclaration declaration, List<Expr> arguments) {}

    static ReturnRefinementInfo info(final ResolutionContext context, final Stmt.FunctionDeclaration declaration) {
        return context.returnRefinements.get(declaration);
    }

    static String encoding(final ResolutionContext context, final Stmt.FunctionDeclaration declaration) {
        final var info = info(context, declaration);
        return info == null ? null : info.encoding();
    }

    static void resolveAll(
            final ResolutionContext context,
            final List<CompilationUnit> units,
            final Map<CompilationUnit, ImportResolver.ImportEnvironment> importsByUnit,
            final Map<CompilationUnit, Set<String>> invalidAliasesByUnit) {
        context.returnRefinements.clear();
        context.returnRefinementDetails.clear();
        for (final var unit : units) {
            if (unit.metadataOnly()) continue;
            final var imports = importsByUnit.get(unit);
            final var invalidAliases = invalidAliasesByUnit.getOrDefault(unit, Set.of());
            for (final var entry : NamespaceMembers.flatten(unit.declarations())) {
                if (entry.declaration() instanceof Stmt.FunctionDeclaration function) {
                    resolveSource(context, unit, entry.namespaceName(), function, imports, invalidAliases);
                }
            }
            for (final var entry : NamespaceMembers.flatten(unit.declarations())) {
                if (!(entry.declaration() instanceof Stmt.ClassDecl classDeclaration)) continue;
                for (final var method : classDeclaration.methods()) {
                    resolveSource(context, unit, entry.namespaceName(), method, imports, invalidAliases);
                }
            }
        }
        for (final var unit : units) {
            if (!unit.metadataOnly()) continue;
            for (final var entry : NamespaceMembers.flatten(unit.declarations())) {
                if (entry.declaration() instanceof Stmt.FunctionDeclaration function) {
                    resolveImported(context, unit, function);
                }
            }
            for (final var entry : NamespaceMembers.flatten(unit.declarations())) {
                if (!(entry.declaration() instanceof Stmt.ClassDecl classDeclaration)) continue;
                for (final var method : classDeclaration.methods()) {
                    resolveImported(context, unit, method);
                }
            }
        }
    }

    private static void resolveSource(
            final ResolutionContext context,
            final CompilationUnit unit,
            final String namespaceName,
            final Stmt.FunctionDeclaration declaration,
            final ImportResolver.ImportEnvironment imports,
            final Set<String> invalidAliases) {
        final var refinement = declaration.returnRefinement();
        if (refinement == null) return;
        final var restored = enter(context, unit, namespaceName, imports, invalidAliases);
        try {
            Resolver.attempt(context, () -> resolveLocalDeclaration(context, declaration, refinement));
        } finally {
            restore(context, restored);
        }
    }

    private static void resolveLocalDeclaration(
            final ResolutionContext context,
            final Stmt.FunctionDeclaration declaration,
            final Stmt.ReturnRefinement refinement) {
        if (!eligibleTarget(declaration)) {
            throw error(
                    context,
                    DiagnosticCatalog.UNSUPPORTED_RETURN_REFINEMENT_TARGET,
                    refinement.where() != null ? refinement.where() : declaration.name(),
                    "Return refinements apply only to top-level functions, instance methods, and "
                            + "static functions with a body and an explicit return type in version 1.");
        }
        final var expression = refinement.predicate();
        if (expression == null) {
            throw error(
                    context,
                    DiagnosticCatalog.INVALID_RETURN_REFINEMENT,
                    declaration.name(),
                    "A return refinement requires a predicate expression.");
        }
        final var result = resultTarget(context, declaration);
        validateExpression(context, declaration, result, expression);
        final var params = ParameterRefinementResolver.parameterInfos(context, declaration);
        final var byName = new LinkedHashMap<String, PredicateResolver.ParamInfo>();
        for (int index = 0; index < params.size(); index++) {
            final var name = declaration.parameters().get(index);
            if (name.type() == TokenType.THIS) continue;
            final var parameter = params.get(index);
            if (parameter != null) byName.putIfAbsent(name.lexeme(), parameter);
        }
        // The contextual result binder shadows any parameter named `it`.
        byName.put("it", result.info());
        final Formula formula;
        try {
            formula = Formulas.normalize(PredicateResolver.lowerFormula(
                    context,
                    declaration,
                    byName,
                    expression,
                    refinement.where() != null ? refinement.where() : declaration.name(),
                    new ArrayList<>()));
        } catch (final ResolutionError failure) {
            final var code =
                    failure.toDiagnostic(context.currentSourcePath).code().toString();
            if (code.equals(DiagnosticCatalog.INVALID_PREDICATE_BODY.code().toString())) {
                throw error(
                        context,
                        DiagnosticCatalog.INVALID_RETURN_REFINEMENT,
                        failure.token != null ? failure.token : declaration.name(),
                        failure.getMessage());
            }
            if (code.equals(
                    DiagnosticCatalog.PREDICATE_ARITHMETIC_OVERFLOW.code().toString())) {
                throw new ResolutionError(
                        DiagnosticCatalog.RETURN_REFINEMENT_OBSERVATION,
                        failure.token != null ? failure.token : declaration.name(),
                        failure.getMessage(),
                        context.currentSourcePath);
            }
            throw failure;
        }
        final var placeholders = new ArrayList<Term>();
        placeholders.add(result.info().placeholder());
        for (final var parameter : params) {
            placeholders.add(
                    parameter == null
                            ? new Term.Path(
                                    new Token(
                                            TokenType.IDENTIFIER,
                                            "$zeron$predicate$unused",
                                            null,
                                            declaration.name().line()),
                                    List.of(),
                                    ScalarType.INT)
                            : parameter.placeholder());
        }
        final String encoding;
        if (declaration.isPublic()) {
            encoding = PredicateEncoding.encode(formula, placeholders);
            if (encoding == null) {
                throw error(
                        context,
                        DiagnosticCatalog.INVALID_RETURN_REFINEMENT,
                        refinement.where() != null ? refinement.where() : declaration.name(),
                        "The return predicate cannot be exported in encoding version " + PredicateEncoding.VERSION
                                + ".");
            }
        } else {
            encoding = null;
        }
        final var names = displayNames(result, params, declaration);
        final var display = PredicateResolver.displayFormula(formula, names);
        final var info = new ReturnRefinementInfo(result.info(), List.copyOf(params), formula, display, encoding);
        context.returnRefinements.put(declaration, info);
        context.returnRefinementDetails.put(declaration.name(), "where it: " + display);
    }

    private static void resolveImported(
            final ResolutionContext context, final CompilationUnit unit, final Stmt.FunctionDeclaration declaration) {
        final var refinement = declaration.returnRefinement();
        if (refinement == null) return;
        final var encoding = refinement.encoding();
        if (encoding == null || encoding.isBlank()) return;
        final var restored = enter(context, unit, null, null, Set.of());
        try {
            final var result = resultTarget(context, declaration);
            final var params = ParameterRefinementResolver.tryParameterInfos(context, declaration);
            if (params == null) return;
            final var placeholders = new ArrayList<Term>();
            placeholders.add(result.info().placeholder());
            for (final var parameter : params) {
                placeholders.add(
                        parameter == null
                                ? new Term.Path(
                                        new Token(
                                                TokenType.IDENTIFIER,
                                                "$zeron$predicate$unused",
                                                null,
                                                declaration.name().line()),
                                        List.of(),
                                        ScalarType.INT)
                                : parameter.placeholder());
            }
            final var formula = PredicateEncoding.decode(encoding, placeholders);
            if (formula == null) return;
            final var normalized = Formulas.normalize(formula);
            final var display = PredicateResolver.displayFormula(normalized, displayNames(result, params, declaration));
            final var info =
                    new ReturnRefinementInfo(result.info(), List.copyOf(params), normalized, display, encoding);
            context.returnRefinements.put(declaration, info);
            context.returnRefinementDetails.put(declaration.name(), "where it: " + display);
        } finally {
            restore(context, restored);
        }
    }

    private static Map<Token, String> displayNames(
            final ResultTarget result,
            final List<PredicateResolver.ParamInfo> params,
            final Stmt.FunctionDeclaration declaration) {
        final var names = new LinkedHashMap<Token, String>();
        if (result.info().placeholder() instanceof Term.Path path) {
            names.put(path.root(), "it");
        }
        for (int index = 0; index < params.size(); index++) {
            final var parameter = params.get(index);
            if (parameter == null) continue;
            if (parameter.placeholder() instanceof Term.Path path) {
                names.put(path.root(), declaration.parameters().get(index).lexeme());
            }
        }
        return names;
    }

    private static boolean eligibleTarget(final Stmt.FunctionDeclaration declaration) {
        if (declaration instanceof Stmt.Function function) {
            return !function.predicate();
        }
        return declaration instanceof Stmt.Method;
    }

    private static ResultTarget resultTarget(
            final ResolutionContext context, final Stmt.FunctionDeclaration declaration) {
        final var type = declaration.typeDescriptor().returnType();
        final var token = new Token(
                TokenType.IDENTIFIER,
                "$zeron$predicate$result",
                null,
                declaration.name().line());
        if (type instanceof IntDescriptor) {
            return scalarResult(type, token, ScalarType.INT, false);
        }
        if (type instanceof LongDescriptor) {
            return scalarResult(type, token, ScalarType.LONG, false);
        }
        if (type instanceof BooleanDescriptor) {
            return scalarResult(type, token, ScalarType.BOOLEAN, false);
        }
        if (type instanceof StringDescriptor) {
            return scalarResult(type, token, ScalarType.STRING, false);
        }
        if (type instanceof ArrayDescriptor || type instanceof ByteArrayDescriptor) {
            final var info = new PredicateResolver.ParamInfo(
                    declaration.name(),
                    type,
                    PredicateResolver.ParamKind.ARRAY,
                    ScalarType.INT,
                    false,
                    new Term.Path(token, List.of(), ScalarType.INT));
            return new ResultTarget(info, true, false, type);
        }
        final var newtype = type instanceof NominalDescriptor nominal && context.newtypes.containsKey(nominal.name());
        final var info = new PredicateResolver.ParamInfo(
                declaration.name(),
                type,
                PredicateResolver.ParamKind.ARRAY,
                ScalarType.INT,
                false,
                new Term.Path(token, List.of(), ScalarType.INT));
        return new ResultTarget(info, false, newtype, type);
    }

    private static ResultTarget scalarResult(
            final TypeDescriptor type, final Token token, final ScalarType carrier, final boolean newtype) {
        final var info = new PredicateResolver.ParamInfo(
                null,
                type,
                PredicateResolver.ParamKind.SCALAR,
                carrier,
                false,
                new Term.Path(token, List.of(), carrier));
        return new ResultTarget(info, true, newtype, type);
    }

    private static boolean supportedParameterType(final ResolutionContext context, final TypeDescriptor type) {
        if (type instanceof IntDescriptor
                || type instanceof LongDescriptor
                || type instanceof BooleanDescriptor
                || type instanceof StringDescriptor
                || type instanceof ArrayDescriptor
                || type instanceof ByteArrayDescriptor) {
            return true;
        }
        if (type instanceof NominalDescriptor nominal) {
            final var newtype = context.newtypes.get(nominal.name());
            return newtype != null && newtype.validator() != null;
        }
        return false;
    }

    private static void validateExpression(
            final ResolutionContext context,
            final Stmt.FunctionDeclaration declaration,
            final ResultTarget result,
            final Expr expression) {
        final var byName = new LinkedHashMap<String, Integer>();
        for (int index = 0; index < declaration.parameters().size(); index++) {
            final var name = declaration.parameters().get(index);
            if (name.type() != TokenType.THIS) byName.putIfAbsent(name.lexeme(), index);
        }
        walkExpression(context, declaration, result, expression, byName);
    }

    private static void walkExpression(
            final ResolutionContext context,
            final Stmt.FunctionDeclaration declaration,
            final ResultTarget result,
            final Expr expression,
            final Map<String, Integer> byName) {
        switch (expression) {
            case Expr.Grouping grouping -> walkExpression(context, declaration, result, grouping.expression, byName);
            case Expr.Variable variable -> {
                if (variable.name.type() == TokenType.THIS) {
                    throw thisError(context, variable.name);
                }
                if (variable.name.lexeme().equals("it")) {
                    if (!result.observable()) {
                        throw resultObservationError(context, variable.name, result);
                    }
                    return;
                }
                final var index = byName.get(variable.name.lexeme());
                if (index != null) {
                    final var type = declaration.typeDescriptor().parameters().get(index);
                    if (!supportedParameterType(context, type)
                            || type instanceof NominalDescriptor nominal
                                    && context.newtypes.containsKey(nominal.name())) {
                        throw error(
                                context,
                                DiagnosticCatalog.RETURN_REFINEMENT_OBSERVATION,
                                variable.name,
                                "A return predicate cannot observe parameter '"
                                        + variable.name.lexeme() + "': only immutable scalar "
                                        + "parameters and fixed array or string length observations "
                                        + "are allowed.");
                    }
                }
            }
            case Expr.Literal literal -> {
                if (literal.value == null) {
                    throw error(
                            context,
                            DiagnosticCatalog.INVALID_RETURN_REFINEMENT,
                            declaration.name(),
                            "Null is not an allowed return predicate term in version 1.");
                }
            }
            case Expr.Logical logical -> {
                walkExpression(context, declaration, result, logical.left, byName);
                walkExpression(context, declaration, result, logical.right, byName);
            }
            case Expr.Unary unary -> walkExpression(context, declaration, result, unary.right, byName);
            case Expr.Binary binary -> {
                walkExpression(context, declaration, result, binary.left, byName);
                walkExpression(context, declaration, result, binary.right, byName);
            }
            case Expr.Property property -> {
                if (containsThis(property.receiver)) throw thisError(context, property.name);
                if (!property.safeNavigation()
                        && property.name.lexeme().equals("length")
                        && isAllowedLengthReceiver(context, declaration, result, property.receiver, byName)) {
                    return;
                }
                throw error(
                        context,
                        DiagnosticCatalog.RETURN_REFINEMENT_OBSERVATION,
                        property.name,
                        "A return predicate cannot observe fields, properties, or custom getters; "
                                + "only '.length' on an array or string result or parameter is "
                                + "allowed. Snapshot the value into an immutable local before the "
                                + "return.");
            }
            case Expr.MemberCall call -> {
                if (containsThis(call.receiver)) throw thisError(context, call.name);
                if (call.name.lexeme().equals("length")
                        && call.arguments.isEmpty()
                        && isStringLengthReceiver(declaration, result, call.receiver, byName)) {
                    return;
                }
                throw error(
                        context,
                        DiagnosticCatalog.RETURN_REFINEMENT_OBSERVATION,
                        call.name,
                        "A return predicate cannot call methods or read call results; snapshot the "
                                + "value into an immutable local before the return.");
            }
            case Expr.Index index ->
                throw error(
                        context,
                        DiagnosticCatalog.RETURN_REFINEMENT_OBSERVATION,
                        declaration.name(),
                        "A return predicate cannot observe an element; snapshot the element into an "
                                + "immutable local before the return.");
            case Expr.Call call -> {
                if (call.callee.type() == TokenType.THIS) throw thisError(context, call.callee);
                final var functionName =
                        MemberInteropResolver.resolveFunctionName(context, call.callee.lexeme(), call.callee);
                final var declarationCall = functionName == null ? null : context.functions.get(functionName);
                if (!(declarationCall instanceof Stmt.Function callee) || !callee.predicate()) {
                    throw error(
                            context,
                            DiagnosticCatalog.INVALID_RETURN_REFINEMENT,
                            call.callee,
                            "A return predicate may call only predicate functions; ordinary "
                                    + "functions, constructors, and method calls are not allowed.");
                }
                for (final var argument : call.arguments) {
                    walkExpression(context, declaration, result, argument, byName);
                }
            }
            case Expr.TypeTest test ->
                throw error(
                        context,
                        DiagnosticCatalog.INVALID_RETURN_REFINEMENT,
                        test.operator,
                        "Type and null tests are not allowed in a return predicate in version 1.");
            case Expr.SumCaseTest test ->
                throw error(
                        context,
                        DiagnosticCatalog.INVALID_RETURN_REFINEMENT,
                        declaration.name(),
                        "Type and null tests are not allowed in a return predicate in version 1.");
            case Expr.Unsafe _ ->
                throw error(
                        context,
                        DiagnosticCatalog.INVALID_RETURN_REFINEMENT,
                        declaration.name(),
                        "Unsafe expressions are not allowed in a return predicate.");
            default ->
                throw error(
                        context,
                        DiagnosticCatalog.INVALID_RETURN_REFINEMENT,
                        declaration.name(),
                        "A return predicate must be a single Boolean expression over 'it', immutable "
                                + "scalar parameters, constants, predicate functions, and fixed "
                                + "structural observations.");
        }
    }

    private static ResolutionError resultObservationError(
            final ResolutionContext context, final Token token, final ResultTarget result) {
        final var message = result.newtype()
                ? "A return predicate cannot observe a newtype-typed result through its carrier; "
                        + "the guarded newtype already carries its invariant."
                : "A return predicate cannot observe 'it' for result type "
                        + TypeFormatter.format(result.type())
                        + "; only Int, Long, Boolean, String, arrays, and strings are observable "
                        + "in version 1.";
        return error(context, DiagnosticCatalog.RETURN_REFINEMENT_OBSERVATION, token, message);
    }

    private static Expr ungroup(final Expr expression) {
        var current = expression;
        while (current instanceof Expr.Grouping grouping) current = grouping.expression;
        return current;
    }

    private static boolean containsThis(final Expr expression) {
        return switch (expression) {
            case Expr.Variable variable -> variable.name.type() == TokenType.THIS;
            case Expr.Grouping grouping -> containsThis(grouping.expression);
            default -> false;
        };
    }

    private static boolean isAllowedLengthReceiver(
            final ResolutionContext context,
            final Stmt.FunctionDeclaration declaration,
            final ResultTarget result,
            final Expr receiver,
            final Map<String, Integer> byName) {
        if (isStringLengthReceiver(declaration, result, receiver, byName)) return true;
        final var receiverExpr = ungroup(receiver);
        if (receiverExpr instanceof Expr.Variable variable) {
            if (variable.name.lexeme().equals("it")) {
                return result.observable() && result.type() instanceof ArrayDescriptor
                        || result.type() instanceof ByteArrayDescriptor;
            }
            final var index = byName.get(variable.name.lexeme());
            if (index == null) return false;
            final var type = declaration.typeDescriptor().parameters().get(index);
            return type instanceof ArrayDescriptor || type instanceof ByteArrayDescriptor;
        }
        return false;
    }

    private static boolean isStringLengthReceiver(
            final Stmt.FunctionDeclaration declaration,
            final ResultTarget result,
            final Expr receiver,
            final Map<String, Integer> byName) {
        final var receiverExpr = ungroup(receiver);
        if (!(receiverExpr instanceof Expr.Variable variable)) return false;
        if (variable.name.lexeme().equals("it")) {
            return result.observable() && result.type() instanceof StringDescriptor;
        }
        final var index = byName.get(variable.name.lexeme());
        if (index == null) return false;
        return declaration.typeDescriptor().parameters().get(index) instanceof StringDescriptor;
    }

    private static ResolutionError thisError(final ResolutionContext context, final Token token) {
        return error(
                context,
                DiagnosticCatalog.RETURN_REFINEMENT_THIS,
                token,
                "A return predicate cannot use 'this'; pass a receiver-derived bound as an "
                        + "explicit parameter or use a guarded newtype.");
    }

    private static ResolutionError error(
            final ResolutionContext context,
            final DiagnosticCatalog.Entry code,
            final Token token,
            final String message) {
        return new ResolutionError(code, token, message, context.currentSourcePath);
    }

    private record Restored(
            String packageName,
            String sourcePath,
            ImportResolver.ImportEnvironment imports,
            Set<String> invalidImportAliases,
            String namespaceName) {}

    private static Restored enter(
            final ResolutionContext context,
            final CompilationUnit unit,
            final String namespaceName,
            final ImportResolver.ImportEnvironment imports,
            final Set<String> invalidAliases) {
        final var restored = new Restored(
                context.packageName,
                context.currentSourcePath,
                context.currentImports,
                context.invalidImportAliases,
                context.currentNamespaceName);
        context.packageName = unit.packageName();
        context.currentSourcePath = unit.sourcePath();
        context.currentImports = imports != null ? imports : context.currentImports;
        context.invalidImportAliases = invalidAliases;
        context.currentNamespaceName = namespaceName;
        return restored;
    }

    private static void restore(final ResolutionContext context, final Restored restored) {
        context.packageName = restored.packageName();
        context.currentSourcePath = restored.sourcePath();
        context.currentImports = restored.imports();
        context.invalidImportAliases = restored.invalidImportAliases();
        context.currentNamespaceName = restored.namespaceName();
    }

    static Expr.If ifExpression(final Expr expression) {
        var current = expression;
        while (current instanceof Expr.Grouping grouping) current = grouping.expression;
        return current instanceof Expr.If iff ? iff : null;
    }

    static void checkReturn(final ResolutionContext context, final Expr value, final Token location) {
        final var info = context.frame.returnRefinement;
        final var declaration = context.frame.returnRefinementDeclaration;
        if (info == null || declaration == null) return;
        proveReturn(context, declaration, info, value, location);
    }

    private static void proveReturn(
            final ResolutionContext context,
            final Stmt.FunctionDeclaration declaration,
            final ReturnRefinementInfo info,
            final Expr value,
            final Token location) {
        if (!context.frame.flowState.isReachable()) return;
        final var replacements = new LinkedHashMap<Term, Term>();
        for (int index = 0; index < info.params().size(); index++) {
            final var parameter = info.params().get(index);
            if (parameter == null) continue;
            if (!(parameter.placeholder() instanceof Term.Path placeholder)) continue;
            final var actual = declaration.parameters().get(index);
            replacements.put(placeholder, new Term.Path(actual, List.of(), placeholder.type()));
        }
        final var resultPlaceholder = (Term.Path) info.result().placeholder();
        final var mentionsResult = mentionsPlaceholder(info.formula(), resultPlaceholder);
        Term resultTerm = null;
        Formula calleeFact = null;
        if (mentionsResult) {
            resultTerm = resultTerm(context, value, info.result());
            if (resultTerm == null && value != null && directCall(context, value) != null) {
                final var synthetic = new Token(TokenType.IDENTIFIER, "$zeron$return$call", null, location.span());
                resultTerm = new Term.Path(synthetic, List.of(), resultPlaceholder.type());
                calleeFact = callPostcondition(context, value, resultTerm);
            }
            if (resultTerm == null) {
                failNotProvable(
                        context,
                        info,
                        null,
                        ScalarFacts.context(context).facts().isEmpty() ? "none" : ScalarFacts.describe(context),
                        location);
                return;
            }
            replacements.put(resultPlaceholder, resultTerm);
        }
        final var required = eliminateNegations(Formulas.normalize(Formulas.substitute(info.formula(), replacements)));
        var facts = ScalarFacts.context(context);
        if (calleeFact != null) {
            facts = facts.assume(eliminateNegations(calleeFact));
        }
        final var truth = facts.decide(required);
        if (truth == Truth.TRUE) return;
        final var available = facts.facts().isEmpty() ? "none" : facts.describe();
        if (truth == Truth.FALSE) {
            context.diagnostics.abort(new ResolutionError(
                    DiagnosticCatalog.RETURN_REFINEMENT_FALSE,
                    location,
                    "Return refinement is false at this return: requires " + info.display()
                            + "; substituted predicate: " + displaySubstituted(required)
                            + " is false; available facts: " + available
                            + "; available observations: 'it', immutable scalar parameters, and "
                            + "fixed '.length' observations.",
                    context.currentSourcePath));
            return;
        }
        failNotProvable(context, info, required, available, location);
    }

    private static void failNotProvable(
            final ResolutionContext context,
            final ReturnRefinementInfo info,
            final Formula required,
            final String available,
            final Token location) {
        final var substituted = required == null ? "unavailable" : displaySubstituted(required);
        context.diagnostics.abort(new ResolutionError(
                DiagnosticCatalog.RETURN_REFINEMENT_NOT_PROVABLE,
                location,
                "Cannot prove the return refinement at this return: requires " + info.display()
                        + "; substituted predicate: " + substituted
                        + "; available facts: " + available
                        + "; available observations: 'it', immutable scalar parameters, and fixed "
                        + "'.length' observations.",
                context.currentSourcePath));
    }

    private static Term resultTerm(
            final ResolutionContext context, final Expr value, final PredicateResolver.ParamInfo result) {
        if (value == null) return null;
        final var placeholder = (Term.Path) result.placeholder();
        if (result.kind() == PredicateResolver.ParamKind.ARRAY) {
            final var path = ExpressionFlowResolver.stablePath(context, value);
            if (path == null) return null;
            return new Term.Path(path.root(), path.members(), ScalarType.INT);
        }
        final var term = ScalarFacts.term(context, value);
        if (term == null) return null;
        return term instanceof Term.Carrier ? null : term;
    }

    private static boolean mentionsPlaceholder(final Formula formula, final Term.Path placeholder) {
        return Formulas.paths(formula).contains(placeholder);
    }

    private static String displaySubstituted(final Formula formula) {
        final var names = new LinkedHashMap<Token, String>();
        for (final var path : Formulas.paths(formula)) {
            names.putIfAbsent(path.root(), path.root().lexeme());
        }
        return PredicateResolver.displayFormula(formula, names);
    }

    private static CallTarget directCall(final ResolutionContext context, final Expr expression) {
        var current = expression;
        while (current instanceof Expr.Grouping grouping) current = grouping.expression;
        if (current instanceof Expr.Call call && call.resolvedFunctionDeclaration() != null) {
            return new CallTarget(call.resolvedFunctionDeclaration(), call.arguments);
        }
        if (current instanceof Expr.MemberCall member) {
            if (member.namespaceCall() != null && member.namespaceCall().resolvedFunctionDeclaration() != null) {
                return new CallTarget(
                        member.namespaceCall().resolvedFunctionDeclaration(), member.namespaceCall().arguments);
            }
            if (member.resolvedSourceMethod() != null) {
                return new CallTarget(member.resolvedSourceMethod(), member.arguments);
            }
        }
        return null;
    }

    private static Formula callPostcondition(
            final ResolutionContext context, final Expr expression, final Term resultTerm) {
        final var target = directCall(context, expression);
        if (target == null) return null;
        final var info = context.returnRefinements.get(target.declaration());
        if (info == null || info.formula() == null) return null;
        final var replacements = new LinkedHashMap<Term, Term>();
        final var resultPlaceholder = (Term.Path) info.result().placeholder();
        if (mentionsPlaceholder(info.formula(), resultPlaceholder)) {
            if (resultTerm == null) return null;
            replacements.put(resultPlaceholder, resultTerm);
        }
        for (int index = 0; index < info.params().size(); index++) {
            final var parameter = info.params().get(index);
            if (parameter == null) continue;
            if (!(parameter.placeholder() instanceof Term.Path placeholder)) continue;
            if (!mentionsPlaceholder(info.formula(), placeholder)) continue;
            if (index >= target.arguments().size()) return null;
            final var term = argumentTerm(context, parameter, target.arguments().get(index));
            if (term == null || !stableTerm(context, term)) return null;
            replacements.put(placeholder, term);
        }
        return Formulas.substitute(info.formula(), replacements);
    }

    private static Term argumentTerm(
            final ResolutionContext context, final PredicateResolver.ParamInfo parameter, final Expr expression) {
        if (expression == null) return null;
        if (parameter.kind() == PredicateResolver.ParamKind.ARRAY) {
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

    private static boolean stableTerm(final ResolutionContext context, final Term term) {
        return switch (term) {
            case Term.Constant _ -> true;
            case Term.Path path -> immutableRoot(context, path.root());
            case Term.Length length -> length.value() instanceof Term.Path path && immutableRoot(context, path.root());
            case Term.Carrier _, Term.Add _, Term.Sub _, Term.Neg _ -> false;
        };
    }

    private static boolean immutableRoot(final ResolutionContext context, final Token root) {
        if (root == null || !context.symbols.containsSymbol(root)) return false;
        final var binding = context.symbols.getSymbol(root);
        return !binding.mutability().isReassignable();
    }

    static void attachCallResultFact(final ResolutionContext context, final Stmt.Var var) {
        if (var.initializer() == null || var.mutability().isReassignable()) return;
        if (!context.frame.flowState.isReachable()) return;
        final var target = directCall(context, var.initializer());
        if (target == null) return;
        final var info = context.returnRefinements.get(target.declaration());
        if (info == null || info.formula() == null) return;
        final var placeholder = (Term.Path) info.result().placeholder();
        final var resultTerm = new Term.Path(var.name(), List.of(), placeholder.type());
        final var fact = callPostcondition(context, var.initializer(), resultTerm);
        if (fact != null) context.frame.flowState.addScalarFact(eliminateNegations(fact));
    }

    private static Formula eliminateNegations(final Formula formula) {
        return switch (formula) {
            case Formula.TrueFormula _ -> Formula.TRUE;
            case Formula.FalseFormula _ -> Formula.FALSE;
            case Formula.Not not -> Formulas.not(eliminateNegations(not.operand()));
            case Formula.And and ->
                Formulas.and(and.operands().stream()
                        .map(ReturnRefinementResolver::eliminateNegations)
                        .toArray(Formula[]::new));
            case Formula.Or or ->
                Formulas.or(or.operands().stream()
                        .map(ReturnRefinementResolver::eliminateNegations)
                        .toArray(Formula[]::new));
            case Formula.NamedPredicate predicate -> predicate;
            case Formula.Atom atom -> eliminateAtom(atom);
        };
    }

    private static Formula eliminateAtom(final Formula.Atom atom) {
        var left = atom.left();
        var right = atom.right();
        final var operator = atom.operator();
        if (left instanceof Term.Constant leftConstant) left = simplifyConstantTerm(leftConstant);
        if (right instanceof Term.Constant rightConstant) right = simplifyConstantTerm(rightConstant);
        if (left instanceof Term.Neg leftNeg && right instanceof Term.Neg rightNeg) {
            final var ordered = operator == Formula.CompareOperator.EQUAL
                    ? Formulas.atom(Formula.CompareOperator.EQUAL, leftNeg.value(), rightNeg.value())
                    : operator == Formula.CompareOperator.LESS
                            ? Formulas.atom(Formula.CompareOperator.LESS, rightNeg.value(), leftNeg.value())
                            : Formulas.atom(Formula.CompareOperator.LESS_EQUAL, rightNeg.value(), leftNeg.value());
            return ordered;
        }
        if (right instanceof Term.Neg rightNeg && left instanceof Term.Constant leftConstant) {
            final var negated = negateConstant(leftConstant);
            if (negated != null) return Formulas.atom(operator, rightNeg.value(), negated);
        }
        if (left instanceof Term.Neg leftNeg && right instanceof Term.Constant rightConstant) {
            final var negated = negateConstant(rightConstant);
            if (negated != null) return Formulas.atom(operator, negated, leftNeg.value());
        }
        return Formulas.atom(operator, left, right);
    }

    private static Term simplifyConstantTerm(final Term.Constant constant) {
        return constant;
    }

    private static Term.Constant negateConstant(final Term.Constant constant) {
        if (constant.value() instanceof Integer value) {
            return new Term.Constant(ScalarType.INT, -value);
        }
        if (constant.value() instanceof Long value) {
            return new Term.Constant(ScalarType.LONG, -value);
        }
        return null;
    }
}
