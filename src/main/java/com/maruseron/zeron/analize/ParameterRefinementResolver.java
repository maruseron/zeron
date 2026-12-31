package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.NamespaceMembers;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.diagnostic.DiagnosticEdit;
import com.maruseron.zeron.diagnostic.DiagnosticSuggestion;
import com.maruseron.zeron.diagnostic.SourcePosition;
import com.maruseron.zeron.diagnostic.SourceSpan;
import com.maruseron.zeron.domain.ArrayDescriptor;
import com.maruseron.zeron.domain.BooleanDescriptor;
import com.maruseron.zeron.domain.ByteArrayDescriptor;
import com.maruseron.zeron.domain.IntDescriptor;
import com.maruseron.zeron.domain.LongDescriptor;
import com.maruseron.zeron.domain.NominalDescriptor;
import com.maruseron.zeron.domain.ResolutionError;
import com.maruseron.zeron.domain.StringDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.scan.TokenType;
import com.maruseron.zeron.verify.Formula;
import com.maruseron.zeron.verify.Formulas;
import com.maruseron.zeron.verify.PredicateEncoding;
import com.maruseron.zeron.verify.ScalarType;
import com.maruseron.zeron.verify.Term;
import com.maruseron.zeron.verify.Truth;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/// ZEP-0144: checks parameter refinements, normalizes them into closed ZEP-0138 formulas, exports
/// them through the API index, and discharges call-site obligations and callee entry facts.
final class ParameterRefinementResolver {
    private ParameterRefinementResolver() {}

    record ParameterRefinementInfo(
            List<PredicateResolver.ParamInfo> params,
            List<Formula> formulas,
            List<String> displays,
            List<String> encodings,
            boolean metadataKnown) {}

    private record Restored(
            String packageName,
            String sourcePath,
            ImportResolver.ImportEnvironment imports,
            Set<String> invalidImportAliases,
            String namespaceName) {}

    static ParameterRefinementInfo info(final ResolutionContext context, final Stmt.FunctionDeclaration declaration) {
        return context.parameterRefinements.get(declaration);
    }

    static boolean hasRefinements(final ResolutionContext context, final Stmt.FunctionDeclaration declaration) {
        final var info = info(context, declaration);
        return info != null && info.formulas().stream().anyMatch(java.util.Objects::nonNull);
    }

    static String encoding(
            final ResolutionContext context, final Stmt.FunctionDeclaration declaration, final int parameterIndex) {
        final var info = info(context, declaration);
        if (info == null
                || parameterIndex < 0
                || parameterIndex >= info.encodings().size()) return null;
        return info.encodings().get(parameterIndex);
    }

    static void resolveAll(
            final ResolutionContext context,
            final List<CompilationUnit> units,
            final Map<CompilationUnit, ImportResolver.ImportEnvironment> importsByUnit,
            final Map<CompilationUnit, Set<String>> invalidAliasesByUnit) {
        context.parameterRefinements.clear();
        context.parameterRefinementDetails.clear();
        for (final var unit : units) {
            for (final var entry : NamespaceMembers.flatten(unit.declarations())) {
                final var declaration = entry.declaration();
                if (!(declaration instanceof Stmt.FunctionDeclaration function)) continue;
                if (!unit.metadataOnly()) {
                    resolveSource(
                            context,
                            unit,
                            entry.namespaceName(),
                            function,
                            importsByUnit.get(unit),
                            invalidAliasesByUnit.getOrDefault(unit, Set.of()));
                } else {
                    resolveImported(context, unit, function);
                }
            }
            if (unit.metadataOnly()) continue;
            for (final var entry : NamespaceMembers.flatten(unit.declarations())) {
                if (!(entry.declaration() instanceof Stmt.ClassDecl classDeclaration)) continue;
                for (final var method : classDeclaration.methods()) {
                    resolveSource(
                            context,
                            unit,
                            entry.namespaceName(),
                            method,
                            importsByUnit.get(unit),
                            invalidAliasesByUnit.getOrDefault(unit, Set.of()));
                }
            }
        }
        // Imported class methods are reconstructed inside metadata-only class declarations.
        for (final var unit : units) {
            if (!unit.metadataOnly()) continue;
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
        final var refinements = declaration.parameterRefinements();
        if (refinements == null) return;
        if (refinements.stream().allMatch(java.util.Objects::isNull) && panelEmpty(declaration)) {
            // Still record a known, empty metadata entry so callers do not treat it as missing.
            context.parameterRefinements.put(
                    declaration, new ParameterRefinementInfo(List.of(), List.of(), List.of(), List.of(), true));
            return;
        }
        final var restored = enter(context, unit, namespaceName, imports, invalidAliases);
        try {
            Resolver.attempt(context, () -> resolveLocalDeclaration(context, declaration));
        } finally {
            restore(context, restored);
        }
    }

    private static boolean panelEmpty(final Stmt.FunctionDeclaration declaration) {
        return declaration.parameterRefinements().stream().allMatch(java.util.Objects::isNull);
    }

    private static void resolveLocalDeclaration(
            final ResolutionContext context, final Stmt.FunctionDeclaration declaration) {
        final var refinements = declaration.parameterRefinements();
        if (refinements.stream().anyMatch(java.util.Objects::nonNull)
                && (declaration.variadic() || !declaration.defaultValues().isEmpty())) {
            throw error(
                    context,
                    DiagnosticCatalog.INVALID_PARAMETER_REFINEMENT,
                    declaration.name(),
                    "A refined declaration cannot use variadic parameters or parameter defaults in version 1.");
        }
        final var params = parameterInfos(context, declaration);
        final var formulas = new ArrayList<Formula>(Collections.nCopies(params.size(), null));
        final var displays = new ArrayList<String>(Collections.nCopies(params.size(), null));
        final var encodings = new ArrayList<String>(Collections.nCopies(params.size(), null));
        final var placeholders =
                params.stream().map(PredicateResolver.ParamInfo::placeholder).toList();
        for (int index = 0; index < params.size(); index++) {
            final var refinement = refinements.get(index);
            if (refinement == null) continue;
            validateTarget(context, declaration, index);
            final var expression = refinement.predicate();
            validateExpression(context, declaration, index, expression);
            final var byName = new LinkedHashMap<String, PredicateResolver.ParamInfo>();
            for (int earlier = 0; earlier <= index; earlier++) {
                final var candidate = params.get(earlier);
                if (candidate == null) continue;
                if (candidate.name().type() == TokenType.THIS) continue;
                byName.putIfAbsent(candidate.name().lexeme(), candidate);
            }
            final var formula = Formulas.normalize(PredicateResolver.lowerFormula(
                    context, null, byName, expression, refinement.where(), new ArrayList<>()));
            final var names = new LinkedHashMap<Token, String>();
            for (final var parameter : params) {
                if (parameter == null) continue;
                if (parameter.placeholder() instanceof Term.Path path) {
                    names.put(path.root(), parameter.name().lexeme());
                }
            }
            final var display = PredicateResolver.displayFormula(formula, names);
            final String encoding;
            if (declaration.isPublic()) {
                encoding = PredicateEncoding.encode(formula, placeholders);
                if (encoding == null) {
                    throw error(
                            context,
                            DiagnosticCatalog.INVALID_PARAMETER_REFINEMENT,
                            refinement.where(),
                            "The parameter predicate cannot be exported in encoding version "
                                    + PredicateEncoding.VERSION + ".");
                }
            } else {
                encoding = null;
            }
            formulas.set(index, formula);
            displays.set(index, display);
            encodings.set(index, encoding);
        }
        final var info = new ParameterRefinementInfo(
                List.copyOf(params),
                Collections.unmodifiableList(formulas),
                Collections.unmodifiableList(displays),
                Collections.unmodifiableList(encodings),
                true);
        context.parameterRefinements.put(declaration, info);
        recordDetails(context, declaration, info);
    }

    private static void recordDetails(
            final ResolutionContext context,
            final Stmt.FunctionDeclaration declaration,
            final ParameterRefinementInfo info) {
        final var details = new ArrayList<String>();
        for (int index = 0; index < info.formulas().size(); index++) {
            if (info.formulas().get(index) == null) continue;
            final var parameter = declaration.parameters().get(index);
            final var detail =
                    "where " + parameter.lexeme() + ": " + info.displays().get(index);
            details.add(detail);
            context.parameterRefinementDetails.put(parameter, List.of(detail));
        }
        if (!details.isEmpty()) {
            context.parameterRefinementDetails.put(declaration.name(), List.copyOf(details));
        }
    }

    private static void resolveImported(
            final ResolutionContext context, final CompilationUnit unit, final Stmt.FunctionDeclaration declaration) {
        final var refinements = declaration.parameterRefinements();
        if (refinements == null) {
            context.parameterRefinements.put(
                    declaration, new ParameterRefinementInfo(List.of(), List.of(), List.of(), List.of(), false));
            return;
        }
        if (refinements.stream().allMatch(java.util.Objects::isNull)) {
            context.parameterRefinements.put(
                    declaration, new ParameterRefinementInfo(List.of(), List.of(), List.of(), List.of(), true));
            return;
        }
        final var restored = enter(context, unit, null, null, Set.of());
        try {
            final var params = parameterInfos(context, declaration);
            final var placeholders = params.stream()
                    .map(PredicateResolver.ParamInfo::placeholder)
                    .toList();
            final var formulas = new ArrayList<Formula>(Collections.nCopies(params.size(), null));
            final var displays = new ArrayList<String>(Collections.nCopies(params.size(), null));
            final var encodings = new ArrayList<String>(Collections.nCopies(params.size(), null));
            final var names = new LinkedHashMap<Token, String>();
            for (final var parameter : params) {
                if (parameter == null) continue;
                if (parameter.placeholder() instanceof Term.Path path) {
                    names.put(path.root(), parameter.name().lexeme());
                }
            }
            var known = true;
            for (int index = 0; index < params.size(); index++) {
                final var refinement = refinements.get(index);
                if (refinement == null) continue;
                final var encoding = refinement.encoding();
                if (encoding == null || encoding.isBlank()) {
                    known = false;
                    continue;
                }
                final var formula = PredicateEncoding.decode(encoding, placeholders);
                if (formula == null) {
                    known = false;
                    continue;
                }
                final var normalized = Formulas.normalize(formula);
                formulas.set(index, normalized);
                displays.set(index, PredicateResolver.displayFormula(normalized, names));
                encodings.set(index, encoding);
            }
            final var info = new ParameterRefinementInfo(
                    List.copyOf(params),
                    Collections.unmodifiableList(formulas),
                    Collections.unmodifiableList(displays),
                    Collections.unmodifiableList(encodings),
                    known);
            context.parameterRefinements.put(declaration, info);
            recordDetails(context, declaration, info);
        } finally {
            restore(context, restored);
        }
    }

    static List<PredicateResolver.ParamInfo> parameterInfos(
            final ResolutionContext context, final Stmt.FunctionDeclaration declaration) {
        final var params = new ArrayList<PredicateResolver.ParamInfo>();
        for (int index = 0; index < declaration.parameters().size(); index++) {
            final var type = declaration.typeDescriptor().parameters().get(index);
            if (supportedParameterType(context, type)) {
                params.add(PredicateResolver.parameterInfo(context, declaration, index, type, true));
            } else {
                final var name = declaration.parameters().get(index);
                final var placeholderToken = new Token(
                        TokenType.IDENTIFIER,
                        "$zeron$predicate$p" + index,
                        null,
                        declaration.name().line());
                params.add(new PredicateResolver.ParamInfo(
                        name,
                        type,
                        PredicateResolver.ParamKind.ARRAY,
                        ScalarType.INT,
                        false,
                        new Term.Path(placeholderToken, List.of(), ScalarType.INT)));
            }
        }
        return params;
    }

    /// Non-throwing variant used when decoding imported metadata: a parameter that cannot be
    /// represented yields no refinement facts instead of an error.
    static List<PredicateResolver.ParamInfo> tryParameterInfos(
            final ResolutionContext context, final Stmt.FunctionDeclaration declaration) {
        final var params = new ArrayList<PredicateResolver.ParamInfo>();
        for (int index = 0; index < declaration.parameters().size(); index++) {
            final var type = declaration.typeDescriptor().parameters().get(index);
            if (supportedParameterType(context, type)) {
                final var info = PredicateResolver.tryParameterInfo(context, declaration, index, type);
                if (info == null) return null;
                params.add(info);
            } else {
                final var name = declaration.parameters().get(index);
                final var placeholderToken = new Token(
                        TokenType.IDENTIFIER,
                        "$zeron$predicate$p" + index,
                        null,
                        declaration.name().line());
                params.add(new PredicateResolver.ParamInfo(
                        name,
                        type,
                        PredicateResolver.ParamKind.ARRAY,
                        ScalarType.INT,
                        false,
                        new Term.Path(placeholderToken, List.of(), ScalarType.INT)));
            }
        }
        return params;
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

    private static void validateTarget(
            final ResolutionContext context, final Stmt.FunctionDeclaration declaration, final int index) {
        final var type = declaration.typeDescriptor().parameters().get(index);
        final var parameter = declaration.parameters().get(index);
        if (type instanceof NominalDescriptor nominal && context.newtypes.containsKey(nominal.name())) {
            throw error(
                    context,
                    DiagnosticCatalog.UNSUPPORTED_PARAMETER_REFINEMENT_TARGET,
                    parameter,
                    "Parameter refinements on newtype-typed parameters are not supported in version 1; "
                            + "the guarded newtype already carries its invariant.");
        }
        if (type instanceof IntDescriptor
                || type instanceof LongDescriptor
                || type instanceof BooleanDescriptor
                || type instanceof StringDescriptor
                || type instanceof ArrayDescriptor
                || type instanceof ByteArrayDescriptor) {
            return;
        }
        throw error(
                context,
                DiagnosticCatalog.UNSUPPORTED_PARAMETER_REFINEMENT_TARGET,
                parameter,
                "A parameter refinement target must be Int, Long, Boolean, String, or an array in " + "version 1.");
    }

    private static void validateExpression(
            final ResolutionContext context,
            final Stmt.FunctionDeclaration declaration,
            final int targetIndex,
            final Expr expression) {
        final var byName = new LinkedHashMap<String, Integer>();
        for (int index = 0; index < declaration.parameters().size(); index++) {
            final var name = declaration.parameters().get(index);
            if (name.type() != TokenType.THIS) byName.putIfAbsent(name.lexeme(), index);
        }
        walkExpression(context, declaration, targetIndex, expression, byName);
    }

    private static void walkExpression(
            final ResolutionContext context,
            final Stmt.FunctionDeclaration declaration,
            final int targetIndex,
            final Expr expression,
            final Map<String, Integer> byName) {
        switch (expression) {
            case Expr.Grouping grouping ->
                walkExpression(context, declaration, targetIndex, grouping.expression, byName);
            case Expr.Variable variable -> {
                if (variable.name.type() == TokenType.THIS) {
                    throw thisError(context, variable.name);
                }
                final var index = byName.get(variable.name.lexeme());
                if (index != null && index > targetIndex) {
                    throw error(
                            context,
                            DiagnosticCatalog.INVALID_PARAMETER_REFINEMENT,
                            variable.name,
                            "A parameter predicate cannot reference later parameter '" + variable.name.lexeme() + "'.");
                }
                if (index != null) {
                    final var type = declaration.typeDescriptor().parameters().get(index);
                    if (!supportedParameterType(context, type)
                            || type instanceof NominalDescriptor nominal
                                    && context.newtypes.containsKey(nominal.name())) {
                        throw error(
                                context,
                                DiagnosticCatalog.PARAMETER_REFINEMENT_OBSERVATION,
                                variable.name,
                                "Parameter predicate cannot observe '" + variable.name.lexeme()
                                        + "': only immutable scalar parameters and fixed array or "
                                        + "string length observations are allowed.");
                    }
                }
            }
            case Expr.Literal literal -> {
                if (literal.value == null) {
                    throw error(
                            context,
                            DiagnosticCatalog.INVALID_PARAMETER_REFINEMENT,
                            declaration.name(),
                            "Null is not an allowed parameter predicate term in version 1.");
                }
            }
            case Expr.Logical logical -> {
                walkExpression(context, declaration, targetIndex, logical.left, byName);
                walkExpression(context, declaration, targetIndex, logical.right, byName);
            }
            case Expr.Unary unary -> walkExpression(context, declaration, targetIndex, unary.right, byName);
            case Expr.Binary binary -> {
                walkExpression(context, declaration, targetIndex, binary.left, byName);
                walkExpression(context, declaration, targetIndex, binary.right, byName);
            }
            case Expr.Property property -> {
                if (containsThis(property.receiver)) throw thisError(context, property.name);
                if (!property.safeNavigation()
                        && property.name.lexeme().equals("length")
                        && isAllowedLengthReceiver(context, declaration, targetIndex, property.receiver, byName)) {
                    return;
                }
                throw error(
                        context,
                        DiagnosticCatalog.PARAMETER_REFINEMENT_OBSERVATION,
                        property.name,
                        "A parameter predicate cannot observe fields, properties, or custom getters; "
                                + "only '.length' on an array or string parameter is allowed. Snapshot "
                                + "the value into an immutable local before the call.");
            }
            case Expr.MemberCall call -> {
                if (containsThis(call.receiver)) throw thisError(context, call.name);
                if (call.name.lexeme().equals("length")
                        && call.arguments.isEmpty()
                        && isStringLengthReceiver(declaration, targetIndex, call.receiver, byName)) {
                    return;
                }
                throw error(
                        context,
                        DiagnosticCatalog.PARAMETER_REFINEMENT_OBSERVATION,
                        call.name,
                        "A parameter predicate cannot call methods or read call results; snapshot the "
                                + "value into an immutable local before the call.");
            }
            case Expr.Index index ->
                throw error(
                        context,
                        DiagnosticCatalog.PARAMETER_REFINEMENT_OBSERVATION,
                        declaration.name(),
                        "A parameter predicate cannot observe an array element; snapshot the element into "
                                + "an immutable local before the call.");
            case Expr.Call call -> {
                if (call.callee.type() == TokenType.THIS) throw thisError(context, call.callee);
                final var functionName =
                        MemberInteropResolver.resolveFunctionName(context, call.callee.lexeme(), call.callee);
                final var declarationCall = functionName == null ? null : context.functions.get(functionName);
                if (!(declarationCall instanceof Stmt.Function callee) || !callee.predicate()) {
                    throw error(
                            context,
                            DiagnosticCatalog.INVALID_PARAMETER_REFINEMENT,
                            call.callee,
                            "A parameter predicate may call only predicate functions; ordinary "
                                    + "functions, constructors, and method calls are not allowed.");
                }
                for (final var argument : call.arguments) {
                    walkExpression(context, declaration, targetIndex, argument, byName);
                }
            }
            case Expr.TypeTest test ->
                throw error(
                        context,
                        DiagnosticCatalog.INVALID_PARAMETER_REFINEMENT,
                        test.operator,
                        "Type and null tests are not allowed in a parameter predicate in version 1.");
            case Expr.Unsafe _ ->
                throw error(
                        context,
                        DiagnosticCatalog.INVALID_PARAMETER_REFINEMENT,
                        declaration.name(),
                        "Unsafe expressions are not allowed in a parameter predicate.");
            default ->
                throw error(
                        context,
                        DiagnosticCatalog.INVALID_PARAMETER_REFINEMENT,
                        declaration.name(),
                        "A parameter predicate must be a single Boolean expression over the refined "
                                + "parameter, earlier parameters, constants, and fixed structural observations.");
        }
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
            final int targetIndex,
            final Expr receiver,
            final Map<String, Integer> byName) {
        if (isStringLengthReceiver(declaration, targetIndex, receiver, byName)) return true;
        final var variable = receiver instanceof Expr.Variable v ? v : null;
        if (variable == null) return false;
        final var index = byName.get(variable.name.lexeme());
        if (index == null || index > targetIndex) return false;
        final var type = declaration.typeDescriptor().parameters().get(index);
        return type instanceof ArrayDescriptor || type instanceof ByteArrayDescriptor;
    }

    private static boolean isStringLengthReceiver(
            final Stmt.FunctionDeclaration declaration,
            final int targetIndex,
            final Expr receiver,
            final Map<String, Integer> byName) {
        final var variable = receiver instanceof Expr.Variable v ? v : null;
        if (variable == null) return false;
        final var index = byName.get(variable.name.lexeme());
        if (index == null || index > targetIndex) return false;
        return declaration.typeDescriptor().parameters().get(index) instanceof StringDescriptor;
    }

    private static ResolutionError thisError(final ResolutionContext context, final Token token) {
        return error(
                context,
                DiagnosticCatalog.PARAMETER_REFINEMENT_THIS,
                token,
                "A parameter predicate cannot use 'this'; pass a receiver-derived bound as an "
                        + "explicit parameter or use a guarded newtype.");
    }

    private static ResolutionError error(
            final ResolutionContext context,
            final DiagnosticCatalog.Entry code,
            final Token token,
            final String message) {
        return new ResolutionError(code, token, message, context.currentSourcePath);
    }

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

    static void injectEntryFacts(final ResolutionContext context, final Stmt.FunctionDeclaration declaration) {
        final var info = info(context, declaration);
        if (info == null || !info.metadataKnown() || info.formulas().isEmpty()) return;
        final var replacements = new LinkedHashMap<Term, Term>();
        for (int index = 0; index < info.params().size(); index++) {
            final var parameter = info.params().get(index);
            if (parameter == null) continue;
            if (!(parameter.placeholder() instanceof Term.Path placeholder)) continue;
            final var actual = declaration.parameters().get(index);
            replacements.put(placeholder, new Term.Path(actual, List.of(), placeholder.type()));
        }
        for (final var formula : info.formulas()) {
            if (formula == null) continue;
            context.frame.flowState.addScalarFact(Formulas.substitute(formula, replacements));
        }
    }

    static void checkCall(
            final ResolutionContext context,
            final Stmt.FunctionDeclaration declaration,
            final List<Expr> arguments,
            final Token token,
            final Expr callExpression) {
        if (declaration == null || callExpression == null) return;
        if (!context.checkedRefinementCalls.add(callExpression)) return;
        final var info = info(context, declaration);
        if (info == null) return;
        if (!info.metadataKnown()) {
            context.diagnostics.lint(
                    token,
                    DiagnosticCatalog.PARAMETER_REFINEMENT_METADATA_MISSING,
                    "Call to '" + declaration.name().lexeme() + "' cannot be verified statically: "
                            + "the compiled library does not export its parameter predicate metadata; "
                            + "the runtime entry check remains.");
            return;
        }
        if (info.formulas().stream().allMatch(java.util.Objects::isNull)) return;
        if (!context.frame.flowState.isReachable()) return;
        for (int index = 0; index < info.params().size(); index++) {
            final var formula = info.formulas().get(index);
            if (formula == null) continue;
            final var parameter = info.params().get(index);
            if (parameter == null) continue;
            final var argument = index < arguments.size() ? arguments.get(index) : null;
            if (argument == null) continue;
            final var replacements = new LinkedHashMap<Term, Term>();
            var complete = true;
            for (int earlier = 0; earlier <= index && earlier < info.params().size(); earlier++) {
                final var source = info.params().get(earlier);
                if (source == null) continue;
                if (!(source.placeholder() instanceof Term.Path placeholder)) continue;
                final var callArgument = earlier < arguments.size() ? arguments.get(earlier) : null;
                if (callArgument == null && !mentionsPlaceholder(formula, placeholder)) continue;
                final var term = argumentTerm(context, source, callArgument);
                if (term == null) {
                    complete = false;
                    break;
                }
                replacements.put(placeholder, term);
            }
            final var facts = callFacts(context, arguments);
            final var required = complete ? Formulas.substitute(formula, replacements) : null;
            final var truth = required == null ? Truth.UNKNOWN : facts.decide(required);
            final var original = info.displays().get(index);
            final var substituted = required == null ? "unavailable" : displaySubstituted(required);
            if (truth == Truth.TRUE) continue;
            if (truth == Truth.FALSE) {
                context.diagnostics.abort(new ResolutionError(
                        DiagnosticCatalog.PARAMETER_REFINEMENT_FALSE,
                        token,
                        "Call to '" + declaration.name().lexeme() + "' violates the refinement on "
                                + "parameter '" + parameter.name().lexeme() + "': requires "
                                + original + "; the predicate is false for these arguments ("
                                + substituted + ")."));
                continue;
            }
            final var available = facts.facts().isEmpty() ? "none" : facts.describe();
            final var error = new ResolutionError(
                    DiagnosticCatalog.PARAMETER_REFINEMENT_NOT_PROVABLE,
                    token,
                    "Call to '" + declaration.name().lexeme() + "' cannot prove the refinement on "
                            + "parameter '" + parameter.name().lexeme() + "': requires " + original
                            + "; substituted predicate: " + substituted
                            + "; available facts: " + available
                            + ". Guard the call or bind a stable local.");
            if (required != null) {
                final var condition = displaySubstituted(required);
                final var span = token.span();
                final var start = span.start();
                final var lineStart = start.offset() != null && start.column() != null
                        ? start.offset() - (start.column() - 1)
                        : start.offset();
                final var linePosition = new SourcePosition(start.line(), 1, lineStart);
                final var insertion = new SourceSpan(span.sourcePath(), linePosition, linePosition);
                final var suggestion = DiagnosticSuggestion.candidate(
                        "Guard call with '" + condition + "'",
                        "Wrap the risky call line in an if statement with the required predicate.",
                        new DiagnosticEdit(insertion, "if (" + condition + ") "));
                context.diagnostics.abort(error.withSuggestions(List.of(suggestion)));
            } else {
                context.diagnostics.abort(error);
            }
        }
    }

    private static boolean mentionsPlaceholder(final Formula formula, final Term.Path placeholder) {
        return formulaPaths(formula).contains(placeholder);
    }

    private static List<Term.Path> formulaPaths(final Formula formula) {
        final var paths = new ArrayList<Term.Path>();
        collectFormulaPaths(formula, paths);
        return paths;
    }

    private static void collectFormulaPaths(final Formula formula, final List<Term.Path> paths) {
        switch (formula) {
            case Formula.TrueFormula _ -> {}
            case Formula.FalseFormula _ -> {}
            case Formula.Atom atom -> {
                collectTermPaths(atom.left(), paths);
                collectTermPaths(atom.right(), paths);
            }
            case Formula.NamedPredicate predicate ->
                predicate.arguments().forEach(term -> collectTermPaths(term, paths));
            case Formula.And and -> and.operands().forEach(operand -> collectFormulaPaths(operand, paths));
            case Formula.Or or -> or.operands().forEach(operand -> collectFormulaPaths(operand, paths));
            case Formula.Not not -> collectFormulaPaths(not.operand(), paths);
        }
    }

    private static void collectTermPaths(final Term term, final List<Term.Path> paths) {
        switch (term) {
            case Term.Path path -> paths.add(path);
            case Term.Constant _ -> {}
            case Term.Carrier carrier -> collectTermPaths(carrier.value(), paths);
            case Term.Length length -> collectTermPaths(length.value(), paths);
            case Term.Add add -> {
                collectTermPaths(add.left(), paths);
                collectTermPaths(add.right(), paths);
            }
            case Term.Sub sub -> {
                collectTermPaths(sub.left(), paths);
                collectTermPaths(sub.right(), paths);
            }
            case Term.Neg neg -> collectTermPaths(neg.value(), paths);
        }
    }

    private static com.maruseron.zeron.verify.FactContext callFacts(
            final ResolutionContext context, final List<Expr> arguments) {
        var facts = ScalarFacts.context(context);
        for (final var argument : arguments) {
            if (argument == null) continue;
            try {
                facts = facts.assumeAll(ScalarFacts.intrinsicFacts(context, argument));
            } catch (final RuntimeException ignored) {
                // An argument without a stable path contributes no type-intrinsic fact.
            }
        }
        return facts;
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

    private static String displaySubstituted(final Formula formula) {
        final var names = new LinkedHashMap<Token, String>();
        for (final var path : formulaPaths(formula)) {
            names.putIfAbsent(path.root(), path.root().lexeme());
        }
        return PredicateResolver.displayFormula(formula, names);
    }
}
