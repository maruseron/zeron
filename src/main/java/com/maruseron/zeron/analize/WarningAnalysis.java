package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.NamespaceMembers;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.domain.FloatDescriptor;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.NullDescriptor;
import com.maruseron.zeron.domain.NullableDescriptor;
import com.maruseron.zeron.domain.ReferenceDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeFormatter;
import com.maruseron.zeron.domain.UnitDescriptor;
import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.scan.TokenType;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/// Produces advisory diagnostics after resolution. The pass intentionally relies on resolved
/// reference targets so it never reports a declaration that a resolved use actually reaches.
final class WarningAnalysis {
    private WarningAnalysis() {}

    static void analyze(final ResolutionContext context, final List<CompilationUnit> units) {
        final var usedDeclarations = new HashSet<Token>(context.referenceTargets.values());
        collectLexicalReassignmentsInUnits(context, units);
        for (final var unit : units) {
            if (unit.metadataOnly() || isBundledStandardLibrary(unit)) continue;
            reportUnusedImports(context, unit);
            for (final var member : NamespaceMembers.flatten(unit.declarations())) {
                final var declaration = member.declaration();
                if (declaration instanceof Stmt.Var variable) {
                    reportUnusedVariable(context, usedDeclarations, variable);
                    reportNeverReassignedMut(context, variable);
                    reportUsedUnderscore(context, variable);
                    reportUnusedConstant(context, usedDeclarations, variable);
                    reportRedundantTypeAnnotation(context, variable);
                    reportNullableLocalLints(context, variable);
                    reportUnreleasedDisposable(context, variable);
                } else if (declaration instanceof Stmt.Function function) {
                    reportUnusedFunction(context, usedDeclarations, function);
                    if (!function.isPublic()) {
                        reportUnusedParameters(context, usedDeclarations, function.parameters(), function.body());
                    }
                    reportUnusedTypeParameters(context, function.typeDescriptor(), function.name());
                    reportPrivateTypeLeak(context, function.name(), function.typeDescriptor(), function.isPublic());
                    if (function.body().isEmpty()) {
                        context.diagnostics.lint(
                                function.name(), DiagnosticCatalog.EMPTY_BLOCK, "This function body is empty.");
                    }
                    reportUnconditionalDirectRecursion(context, function);
                    reportProjection(context, function.parameters(), function.typeDescriptor(), false);
                    reportNullableReturn(
                            context,
                            function.name(),
                            function.typeDescriptor(),
                            false,
                            function.isPublic(),
                            "Function");
                    analyzeBody(context, function.body(), usedDeclarations);
                } else if (declaration instanceof Stmt.ClassDecl type) {
                    if (!type.isEffect()) {
                        reportUnusedPrivateType(context, usedDeclarations, type.name(), type.isPublic());
                    }
                    analyzeClass(context, type);
                } else if (declaration instanceof Stmt.SumDecl type) {
                    reportUnusedPrivateType(context, usedDeclarations, type.name(), type.isPublic());
                    reportUnusedSumCases(context, usedDeclarations, type);
                } else if (declaration instanceof Stmt.ProductDecl type) {
                    reportUnusedPrivateType(context, usedDeclarations, type.name(), type.isPublic());
                } else if (declaration instanceof Stmt.NewtypeDecl type) {
                    reportUnusedPrivateType(context, usedDeclarations, type.name(), type.isPublic());
                } else if (declaration instanceof Stmt.EffectAliasDecl type) {
                    reportUnusedEffectAlias(context, usedDeclarations, type.name(), type.isPublic());
                }
            }
        }
    }

    private static void analyzeClass(final ResolutionContext context, final Stmt.ClassDecl declaration) {
        final var contractMethods = contractMethodNames(context, declaration);
        final var used = new HashSet<Token>(context.referenceTargets.values());
        for (final var field : declaration.fields()) {
            if (!declaration.isPublic()
                    && !field.readOnly()
                    && !field.name().lexeme().startsWith("_")
                    && !used.contains(field.name())) {
                context.diagnostics.lint(
                        field.name(),
                        DiagnosticCatalog.UNUSED_PRIVATE_MEMBER,
                        "Private member '" + field.name().lexeme() + "' is never referenced.");
            }
        }
        for (final var property : declaration.properties()) {
            if (!property.isPublic() && !property.name().lexeme().startsWith("_") && !used.contains(property.name())) {
                context.diagnostics.lint(
                        property.name(),
                        DiagnosticCatalog.UNUSED_PRIVATE_MEMBER,
                        "Private member '" + property.name().lexeme() + "' is never referenced.");
            }
        }
        for (final var method : declaration.methods()) {
            final var contractMethod = contractMethods.contains(method.name().lexeme());
            reportProjection(context, method.parameters(), method.typeDescriptor(), contractMethod);
            reportNullableReturn(
                    context,
                    method.name(),
                    method.typeDescriptor(),
                    contractMethod,
                    declaration.isPublic() && method.isPublic(),
                    "Method");
            if (!contractMethod
                    && !method.isPublic()
                    && !method.name().lexeme().startsWith("_")
                    && !used.contains(method.name())) {
                context.diagnostics.lint(
                        method.name(),
                        DiagnosticCatalog.UNUSED_PRIVATE_MEMBER,
                        "Private member '" + method.name().lexeme() + "' is never referenced.");
            }
            if (!method.isPublic()) {
                reportUnusedParameters(context, used, method.parameters(), method.body());
            }
        }
        for (final var implementation : declaration.higherKindedImplementations()) {
            for (final var method : implementation.methods()) {
                reportProjection(
                        context,
                        method.methodSignature().parameters(),
                        method.methodSignature().typeDescriptor(),
                        true);
                reportNullableReturn(
                        context,
                        method.requirementName(),
                        method.methodSignature().typeDescriptor(),
                        true,
                        false,
                        "Method");
            }
        }
    }

    private static Set<String> contractMethodNames(final ResolutionContext context, final Stmt.ClassDecl declaration) {
        final var names = new HashSet<String>();
        for (final var applied : ContractComposition.forClass(context, declaration)) {
            for (final var method : applied.declaration().methods()) {
                names.add(method.name().lexeme());
            }
        }
        for (final var implementation : declaration.higherKindedImplementations()) {
            for (final var method : implementation.methods()) {
                names.add(method.requirementName().lexeme());
            }
        }
        return names;
    }

    private static boolean isBundledStandardLibrary(final CompilationUnit unit) {
        final var path = unit.sourcePath();
        if (path == null) return false;
        final var normalized = path.replace('\\', '/');
        return normalized.startsWith("zeron/")
                || normalized.matches("root\\d+/zeron/.*")
                || normalized.startsWith("/stdlib/")
                || normalized.startsWith("stdlib/");
    }

    private static void reportUnusedVariable(
            final ResolutionContext context, final Set<Token> used, final Stmt.Var variable) {
        final var name = variable.name();
        if (variable.isPublic() || isSynthetic(name) || name.lexeme().startsWith("_") || used.contains(name)) return;
        context.diagnostics.lint(
                name, DiagnosticCatalog.UNUSED_LOCAL_VARIABLE, "Variable '" + name.lexeme() + "' is never used.");
    }

    private static void reportNeverReassignedMut(final ResolutionContext context, final Stmt.Var variable) {
        final var name = variable.name();
        if (!variable.mutability().isReassignable()
                || variable.isPublic()
                || isSynthetic(name)
                || name.lexeme().startsWith("_")
                || context.reassignedBindings.contains(name)
                || context.reassignedBindingNames.contains(name.lexeme())) {
            return;
        }
        final var mutableReference = isMutableReference(variable.type());
        context.diagnostics.lint(
                name,
                DiagnosticCatalog.NEVER_REASSIGNED_MUT,
                mutableReference
                        ? "Local '" + name.lexeme() + "' is declared 'let mut' but never reassigned; its "
                                + "type '" + TypeFormatter.format(variable.type()) + "' already permits "
                                + "mutation, and 'let mut' only allows the name to be reassigned. Use "
                                + "'let'."
                        : "Local '" + name.lexeme() + "' is declared 'let mut' but never reassigned; "
                                + "'let mut' controls reassignment, not mutation permission, which comes "
                                + "from '&T'. Use 'let'.");
    }

    /// True when `type` is a mutable reference, optionally nullable. A `let mut` binding of such a
    /// type can still be useful, so callers use this only to tailor the explanation, not to decide
    /// whether the lint fires.
    private static boolean isMutableReference(final TypeDescriptor type) {
        final var unwrapped = type instanceof NullableDescriptor nullable ? nullable.baseType() : type;
        return unwrapped instanceof ReferenceDescriptor;
    }

    private static void reportUnusedFunction(
            final ResolutionContext context, final Set<Token> used, final Stmt.Function function) {
        final var name = function.name();
        if (function.isPublic()
                || isSynthetic(name)
                || name.lexeme().equals("main")
                || name.lexeme().startsWith("_")
                || used.contains(name)) {
            return;
        }
        context.diagnostics.lint(
                name, DiagnosticCatalog.UNUSED_FUNCTION, "Function '" + name.lexeme() + "' is never used.");
    }

    private static void reportUnusedParameters(
            final ResolutionContext context,
            final Set<Token> used,
            final List<Token> parameters,
            final List<Stmt> body) {
        for (final var parameter : parameters) {
            if (parameter.lexeme().equals("this")
                    || parameter.lexeme().startsWith("_")
                    || used.contains(parameter)
                    || isSynthetic(parameter)) continue;
            context.diagnostics.lint(
                    parameter,
                    DiagnosticCatalog.UNUSED_PARAMETER,
                    "Parameter '" + parameter.lexeme() + "' is never used.");
        }
    }

    private static void reportUnusedPrivateType(
            final ResolutionContext context, final Set<Token> used, final Token name, final boolean isPublic) {
        if (isPublic || name.lexeme().startsWith("_") || isSynthetic(name) || used.contains(name)) return;
        context.diagnostics.lint(
                name,
                DiagnosticCatalog.UNUSED_PRIVATE_TYPE,
                "Private type '" + name.lexeme() + "' is never referenced.");
    }

    private static void reportUnusedConstant(
            final ResolutionContext context, final Set<Token> used, final Stmt.Var variable) {
        final var name = variable.name();
        if (variable.isPublic() || name.lexeme().startsWith("_") || isSynthetic(name) || used.contains(name)) return;
        context.diagnostics.lint(
                name,
                DiagnosticCatalog.UNUSED_CONSTANT,
                "Private constant '" + name.lexeme() + "' is never referenced.");
    }

    private static void reportUsedUnderscore(final ResolutionContext context, final Stmt.Var variable) {
        if (!variable.name().lexeme().equals("_")) return;
        final var referenced = context.referenceTargets.keySet().stream()
                .anyMatch(reference -> reference.lexeme().equals("_"));
        if (referenced) {
            context.diagnostics.lint(
                    variable.name(),
                    DiagnosticCatalog.USED_UNDERSCORE_BINDING,
                    "Binding '_' is referenced; use a real binding name instead.");
        }
    }

    private static void reportRedundantTypeAnnotation(final ResolutionContext context, final Stmt.Var variable) {
        if (variable.isPublic()
                || variable.initializer() == null
                || variable.type() == null
                || variable.initializer().getType() == null
                || variable.name().lexeme().startsWith("_")) return;
        if (variable.type().equals(variable.initializer().getType())) {
            context.diagnostics.lint(
                    variable.name(),
                    DiagnosticCatalog.REDUNDANT_TYPE_ANNOTATION,
                    "The local type annotation repeats the inferred type.");
        }
    }

    private static void reportNullableLocalLints(final ResolutionContext context, final Stmt.Var variable) {
        if (!(variable.type() instanceof NullableDescriptor)) return;
        if (variable.initializer() == null) return;
        final var initializerType = variable.initializer().getType();
        if (initializerType instanceof NullDescriptor) {
            context.diagnostics.lint(
                    variable.name(),
                    DiagnosticCatalog.NULLABLE_LOCAL_NEVER_NONNULL,
                    "Nullable local '" + variable.name().lexeme() + "' is never initialized with a non-null value.");
        } else if (initializerType != null
                && !(initializerType instanceof NullableDescriptor)
                && !(initializerType instanceof NullDescriptor)) {
            context.diagnostics.lint(
                    variable.name(),
                    DiagnosticCatalog.NULLABLE_LOCAL_ALWAYS_NONNULL,
                    "Nullable local '" + variable.name().lexeme() + "' is provably non-null after initialization.");
        }
    }

    private static void reportUnreleasedDisposable(final ResolutionContext context, final Stmt.Var variable) {
        final var text = String.valueOf(variable.type());
        final var initializerText = variable.initializer() == null
                ? ""
                : String.valueOf(variable.initializer().getType());
        if (text.contains("Disposable") || initializerText.contains("Disposable")) {
            context.diagnostics.lint(
                    variable.name(),
                    DiagnosticCatalog.UNRELEASED_DISPOSABLE,
                    "Locally owned Disposable '" + variable.name().lexeme()
                            + "' should be released with using or otherwise returned.");
        }
    }

    private static void reportUnusedSumCases(
            final ResolutionContext context, final Set<Token> used, final Stmt.SumDecl sum) {
        for (final var sumCase : sum.cases()) {
            if (sumCase.name().lexeme().startsWith("_")
                    || isSynthetic(sumCase.name())
                    || used.contains(sumCase.name())
                    || sum.isPublic()) continue;
            context.diagnostics.lint(
                    sumCase.name(),
                    DiagnosticCatalog.UNUSED_SUM_CASE,
                    "Private sum case '" + sumCase.name().lexeme() + "' is never used.");
        }
    }

    private static void reportUnusedEffectAlias(
            final ResolutionContext context, final Set<Token> used, final Token name, final boolean isPublic) {
        if (isPublic || name.lexeme().startsWith("_") || isSynthetic(name) || used.contains(name)) return;
        context.diagnostics.lint(
                name,
                DiagnosticCatalog.UNUSED_EFFECT_ROW_ALIAS,
                "Private effect-row alias '" + name.lexeme() + "' is never referenced.");
    }

    private static void reportPrivateTypeLeak(
            final ResolutionContext context,
            final Token name,
            final FunctionDescriptor descriptor,
            final boolean isPublic) {
        if (!isPublic) return;
        final var text = String.valueOf(descriptor);
        for (final var privateType : context.classes.entrySet()) {
            if (!privateType.getValue().isPublic() && text.contains(privateType.getKey())) {
                context.diagnostics.lint(
                        name,
                        DiagnosticCatalog.PRIVATE_TYPE_LEAK,
                        "Public signature '" + name.lexeme() + "' exposes private type '" + privateType.getKey()
                                + "'.");
                return;
            }
        }
        for (final var privateType : context.sums.entrySet()) {
            if (!privateType.getValue().isPublic() && text.contains(privateType.getKey())) {
                context.diagnostics.lint(
                        name,
                        DiagnosticCatalog.PRIVATE_TYPE_LEAK,
                        "Public signature '" + name.lexeme() + "' exposes private type '" + privateType.getKey()
                                + "'.");
                return;
            }
        }
    }

    private static void reportUnusedTypeParameters(
            final ResolutionContext context, final FunctionDescriptor descriptor, final Token declarationName) {
        if (descriptor == null) return;
        for (final var parameter : descriptor.typeParameters()) {
            final var name = parameter.name();
            if (name == null || name.startsWith("_")) continue;
            final var text = descriptor.toString();
            if (!text.contains(name)) {
                context.diagnostics.lint(
                        declarationName,
                        DiagnosticCatalog.UNUSED_TYPE_PARAMETER,
                        "Generic type parameter '" + name + "' is unused.");
            }
        }
    }

    private static boolean isSynthetic(final Token name) {
        return name.lexeme().contains("$");
    }

    private static void collectDefUse(final Stmt statement, final Set<String> reads, final Map<String, Token> writes) {
        if (statement instanceof Stmt.Var variable) {
            collectDefUse(variable.initializer(), reads, writes);
        } else if (statement instanceof Stmt.Expression expression) {
            collectDefUse(expression.expression(), reads, writes);
        } else if (statement instanceof Stmt.Return returned) {
            collectDefUse(returned.value(), reads, writes);
        } else if (statement instanceof Stmt.If branch) {
            collectDefUse(branch.condition(), reads, writes);
        } else if (statement instanceof Stmt.While loop) {
            collectDefUse(loop.condition(), reads, writes);
        } else if (statement instanceof Stmt.For loop) {
            collectDefUse(loop.iterable(), reads, writes);
        } else if (statement instanceof Stmt.Block block) {
            block.statements().forEach(child -> collectDefUse(child, reads, writes));
        }
    }

    private static void collectDefUse(final Expr expression, final Set<String> reads, final Map<String, Token> writes) {
        if (expression == null) return;
        if (expression instanceof Expr.Assignment assignment) {
            writes.put(assignment.name.lexeme(), assignment.name);
            collectDefUse(assignment.value, reads, writes);
        } else if (expression instanceof Expr.CoalesceAssignment assignment) {
            writes.put(assignment.name.lexeme(), assignment.name);
            collectDefUse(assignment.value, reads, writes);
        } else if (expression instanceof Expr.Variable variable) {
            reads.add(variable.name.lexeme());
        } else if (expression instanceof Expr.Binary binary) {
            collectDefUse(binary.left, reads, writes);
            collectDefUse(binary.right, reads, writes);
        } else if (expression instanceof Expr.Unary unary) {
            collectDefUse(unary.right, reads, writes);
        } else if (expression instanceof Expr.Call call) {
            call.arguments.forEach(argument -> collectDefUse(argument, reads, writes));
        } else if (expression instanceof Expr.Invoke invoke) {
            collectDefUse(invoke.callee, reads, writes);
            invoke.arguments.forEach(argument -> collectDefUse(argument, reads, writes));
        }
    }

    private static void reportUnconditionalDirectRecursion(
            final ResolutionContext context, final Stmt.Function function) {
        for (final var statement : function.body()) {
            if (containsDirectCall(statement, function.name().lexeme())) {
                context.diagnostics.lint(
                        function.name(),
                        DiagnosticCatalog.UNCONDITIONAL_DIRECT_RECURSION,
                        "Function '" + function.name().lexeme()
                                + "' directly recurses without an established base case.");
                return;
            }
        }
    }

    private static boolean containsDirectCall(final Stmt statement, final String name) {
        if (statement instanceof Stmt.Expression expression) {
            return containsDirectCall(expression.expression(), name);
        }
        if (statement instanceof Stmt.Return returned) {
            return containsDirectCall(returned.value(), name);
        }
        if (statement instanceof Stmt.Var variable) {
            return containsDirectCall(variable.initializer(), name);
        }
        if (statement instanceof Stmt.Block block) {
            return block.statements().stream().anyMatch(child -> containsDirectCall(child, name));
        }
        if (statement instanceof Stmt.If branch) {
            return false;
        }
        return false;
    }

    private static boolean containsDirectCall(final Expr expression, final String name) {
        if (expression instanceof Expr.Call call) {
            return call.callee.lexeme().equals(name);
        }
        if (expression instanceof Expr.Invoke invoke) {
            return containsDirectCall(invoke.callee, name);
        }
        if (expression instanceof Expr.Binary binary) {
            return containsDirectCall(binary.left, name) || containsDirectCall(binary.right, name);
        }
        return false;
    }

    private static void collectLexicalReassignmentsInUnits(
            final ResolutionContext context, final List<CompilationUnit> units) {
        for (final var unit : units) {
            for (final var member : NamespaceMembers.flatten(unit.declarations())) {
                final var declaration = member.declaration();
                if (declaration instanceof Stmt.Function function) {
                    collectLexicalReassignments(context, function.body());
                } else if (declaration instanceof Stmt.ClassDecl type) {
                    for (final var method : type.methods()) {
                        collectLexicalReassignments(context, method.body());
                    }
                } else if (declaration instanceof Stmt.Var variable) {
                    collectLexicalReassignment(context, variable.initializer());
                }
            }
        }
    }

    private static void collectLexicalReassignments(final ResolutionContext context, final List<Stmt> statements) {
        for (final var statement : statements) {
            if (statement instanceof Stmt.Block block) {
                collectLexicalReassignments(context, block.statements());
            } else if (statement instanceof Stmt.Expression expression) {
                collectLexicalReassignment(context, expression.expression());
            } else if (statement instanceof Stmt.Return returned) {
                collectLexicalReassignment(context, returned.value());
            } else if (statement instanceof Stmt.Var variable) {
                collectLexicalReassignment(context, variable.initializer());
            } else if (statement instanceof Stmt.If branch) {
                collectLexicalReassignment(context, branch.condition());
                collectLexicalReassignments(context, List.of(branch.thenBranch()));
                if (branch.elseBranch() != null) {
                    collectLexicalReassignments(context, List.of(branch.elseBranch()));
                }
            } else if (statement instanceof Stmt.While loop) {
                collectLexicalReassignment(context, loop.condition());
                collectLexicalReassignments(context, List.of(loop.body()));
            } else if (statement instanceof Stmt.For loop) {
                collectLexicalReassignment(context, loop.iterable());
                collectLexicalReassignments(context, List.of(loop.body()));
            } else if (statement instanceof Stmt.Using using) {
                for (final var resource : using.resources()) {
                    collectLexicalReassignment(context, resource.declaration().initializer());
                }
                collectLexicalReassignments(context, using.body());
            }
        }
    }

    private static void collectLexicalReassignment(final ResolutionContext context, final Expr expression) {
        if (expression == null) return;
        if (expression instanceof Expr.Assignment assignment) {
            context.reassignedBindingNames.add(assignment.name.lexeme());
            collectLexicalReassignment(context, assignment.value);
        } else if (expression instanceof Expr.CoalesceAssignment assignment) {
            context.reassignedBindingNames.add(assignment.name.lexeme());
            collectLexicalReassignment(context, assignment.value);
        } else if (expression instanceof Expr.Binary binary) {
            collectLexicalReassignment(context, binary.left);
            collectLexicalReassignment(context, binary.right);
        } else if (expression instanceof Expr.Call call) {
            call.arguments.forEach(argument -> collectLexicalReassignment(context, argument));
        } else if (expression instanceof Expr.Invoke invoke) {
            collectLexicalReassignment(context, invoke.callee);
            invoke.arguments.forEach(argument -> collectLexicalReassignment(context, argument));
        } else if (expression instanceof Expr.Lambda lambda) {
            collectLexicalReassignments(context, lambda.body);
        }
    }

    private static void reportUnusedImports(final ResolutionContext context, final CompilationUnit unit) {
        if (unit.imports().isEmpty() || unit.tokens().isEmpty()) return;
        final var identifierCounts = new HashMap<String, Integer>();
        for (final var token : unit.tokens()) {
            if (token.type() == TokenType.IDENTIFIER) {
                identifierCounts.merge(token.lexeme(), 1, Integer::sum);
            }
        }
        for (final var imported : unit.imports()) {
            if (imported.onDemand() || imported.localName().startsWith("_")) continue;
            if (identifierCounts.getOrDefault(imported.localName(), 0) > 1) continue;
            context.diagnostics.lint(
                    imported.location(),
                    DiagnosticCatalog.UNUSED_IMPORT,
                    "Import '" + imported.localName() + "' is never used.");
        }
    }

    private static void reportProjection(
            final ResolutionContext context,
            final List<Token> parameters,
            final TypeDescriptor descriptor,
            final boolean contractMethod) {
        if (contractMethod) return;
        final var parameterTypes =
                descriptor instanceof FunctionDescriptor function ? function.parameters() : List.<TypeDescriptor>of();
        for (var index = 0; index < Math.min(parameters.size(), parameterTypes.size()); index++) {
            if (!(parameterTypes.get(index) instanceof ReferenceDescriptor)) continue;
            final var parameter = parameters.get(index);
            if (parameter.lexeme().startsWith("_")) continue;
            final var references = context.referenceTargets.entrySet().stream()
                    .filter(entry -> entry.getValue().equals(parameter))
                    .map(Map.Entry::getKey)
                    .toList();
            if (references.isEmpty() || references.stream().anyMatch(context.mutableUses::contains)) {
                continue;
            }
            context.diagnostics.lint(
                    parameter,
                    DiagnosticCatalog.UNNECESSARY_MUTABLE_PROJECTION,
                    "Parameter '" + parameter.lexeme()
                            + "' is never used mutably; narrow its mutable reference to a read-only value.");
        }
    }

    private static void reportNullableReturn(
            final ResolutionContext context,
            final Token name,
            final TypeDescriptor descriptor,
            final boolean contractMethod,
            final boolean publicApi,
            final String kind) {
        if (contractMethod
                || !publicApi
                || !(descriptor instanceof FunctionDescriptor function)
                || !(function.returnType() instanceof NullableDescriptor nullable)
                || isSynthetic(name)
                || name.lexeme().startsWith("_")) return;
        context.diagnostics.lint(
                name,
                DiagnosticCatalog.NULLABLE_RETURN_TYPE,
                kind + " '" + name.lexeme() + "' returns a nullable '"
                        + TypeFormatter.format(nullable)
                        + "'; consider returning Option<T> or Result<T, _> instead.");
    }

    private static void analyzeBody(final ResolutionContext context, final List<Stmt> body, final Set<Token> used) {
        var terminated = false;
        final var pendingWrites = new HashMap<String, Token>();
        for (var index = 0; index < body.size(); index++) {
            final var statement = body.get(index);
            if (terminated) {
                final var token = statementToken(statement);
                if (token != null) {
                    context.diagnostics.lint(
                            token, DiagnosticCatalog.UNREACHABLE_STATEMENT, "This statement is unreachable.");
                }
            }
            if (index == body.size() - 1
                    && statement instanceof Stmt.Return returned
                    && (returned.value() == null
                            || returned.value() instanceof Expr.Variable variable
                                    && variable.name.lexeme().equals("Unit"))) {
                context.diagnostics.lint(
                        returned.location(),
                        DiagnosticCatalog.REDUNDANT_UNIT_RETURN,
                        "This final return of Unit is redundant.");
            }
            final var reads = new HashSet<String>();
            final var writes = new HashMap<String, Token>();
            collectDefUse(statement, reads, writes);
            for (final var write : writes.entrySet()) {
                final var previous = pendingWrites.get(write.getKey());
                if (previous != null && !reads.contains(write.getKey())) {
                    context.diagnostics.lint(
                            previous,
                            DiagnosticCatalog.DEAD_STORE,
                            "The previous value of '" + write.getKey() + "' is overwritten before it is read.");
                }
                pendingWrites.put(write.getKey(), write.getValue());
            }
            if (!reads.isEmpty()) {
                reads.forEach(pendingWrites::remove);
            }
            analyzeStatement(context, statement, used);
            terminated = terminated || terminates(statement);
        }
    }

    private static void analyzeStatement(final ResolutionContext context, final Stmt statement, final Set<Token> used) {
        if (statement instanceof Stmt.Block block) {
            analyzeBody(context, block.statements(), used);
        } else if (statement instanceof Stmt.If branch) {
            analyzeExpression(context, branch.condition());
            if (branch.elseBranch() != null && terminates(branch.thenBranch())) {
                context.diagnostics.lint(
                        branch.paren(),
                        DiagnosticCatalog.REDUNDANT_ELSE_AFTER_RETURN,
                        "The else branch is redundant after a terminating branch.");
            }
            if (branch.elseBranch() instanceof Stmt.If nested
                    && structurallyEqual(branch.condition(), nested.condition())) {
                context.diagnostics.lint(
                        nested.paren(),
                        DiagnosticCatalog.DUPLICATE_IF_CONDITION,
                        "This else-if condition duplicates an earlier condition.");
            }
            analyzeStatement(context, branch.thenBranch(), used);
            if (branch.elseBranch() != null) analyzeStatement(context, branch.elseBranch(), used);
        } else if (statement instanceof Stmt.While loop) {
            analyzeExpression(context, loop.condition());
            if (loop.body() instanceof Stmt.Block block && block.statements().isEmpty()) {
                context.diagnostics.lint(
                        statementToken(loop), DiagnosticCatalog.EMPTY_LOOP_BODY, "This loop body is empty.");
            }
            analyzeStatement(context, loop.body(), used);
        } else if (statement instanceof Stmt.For loop) {
            analyzeExpression(context, loop.iterable());
            if (loop.body() instanceof Stmt.Block block && block.statements().isEmpty()) {
                context.diagnostics.lint(
                        loop.iterationBind(), DiagnosticCatalog.EMPTY_LOOP_BODY, "This loop body is empty.");
            }
            analyzeStatement(context, loop.body(), used);
        } else if (statement instanceof Stmt.Using using) {
            for (final var resource : using.resources()) {
                reportUnusedVariable(context, used, resource.declaration());
                reportNeverReassignedMut(context, resource.declaration());
                reportUnreleasedDisposable(context, resource.declaration());
                analyzeExpression(context, resource.declaration().initializer());
            }
            analyzeBody(context, using.body(), used);
        } else if (statement instanceof Stmt.Var variable) {
            reportUnusedVariable(context, used, variable);
            reportNeverReassignedMut(context, variable);
            reportRedundantTypeAnnotation(context, variable);
            reportNullableLocalLints(context, variable);
            reportUnreleasedDisposable(context, variable);
            analyzeExpression(context, variable.initializer());
        } else if (statement instanceof Stmt.Expression expression) {
            analyzeExpression(context, expression.expression());
            analyzeOrphanExpression(context, expression.expression());
        } else if (statement instanceof Stmt.Return returned) {
            analyzeExpression(context, returned.value());
        }
    }

    private static void analyzeExpression(final ResolutionContext context, final Expr expression) {
        if (expression == null) return;
        if (expression instanceof Expr.Binary binary) {
            analyzeExpression(context, binary.left);
            analyzeExpression(context, binary.right);
            final var operator = binary.operator.lexeme();
            if (binary.left instanceof Expr.Literal leftLiteral && leftLiteral.value instanceof Boolean leftBoolean) {
                if (leftBoolean)
                    context.diagnostics.lint(
                            binary.operator, DiagnosticCatalog.REDUNDANT_CONDITION, "This condition is provably true.");
                else
                    context.diagnostics.lint(
                            binary.operator,
                            DiagnosticCatalog.REDUNDANT_CONDITION,
                            "This condition is provably false.");
            }
            if (binary.right instanceof Expr.Literal rightLiteral
                    && rightLiteral.value instanceof Boolean rightBoolean) {
                if ((operator.equals("==") || operator.equals("!=")) && rightBoolean) {
                    context.diagnostics.lint(
                            binary.operator,
                            DiagnosticCatalog.REDUNDANT_CONDITION,
                            "This comparison against a Boolean literal is redundant.");
                }
            }
            if (sideEffectFreeStructural(binary.left) && structurallyEqual(binary.left, binary.right)) {
                if (operator.equals("==")
                        || operator.equals("!=")
                        || operator.equals("&&")
                        || operator.equals("||")
                        || operator.equals("-")) {
                    context.diagnostics.lint(
                            binary.operator,
                            DiagnosticCatalog.SELF_COMPARISON,
                            "This expression compares or repeats the same side-effect-free operand.");
                }
            }
            if (binary.right instanceof Expr.Literal literal && literal.value instanceof Number number) {
                final var value = number.doubleValue();
                if ((operator.equals("+") || operator.equals("-")) && value == 0
                        || operator.equals("*") && value == 1
                        || operator.equals("/") && value == 1) {
                    context.diagnostics.lint(
                            binary.operator,
                            DiagnosticCatalog.REDUNDANT_OPERATION,
                            "This operation is an identity operation.");
                }
                if (operator.equals("*") && value == 0
                        || operator.equals("%") && value == 1
                        || operator.equals("&") && value == 0) {
                    context.diagnostics.lint(
                            binary.operator,
                            DiagnosticCatalog.REDUNDANT_OPERATION,
                            "This operation is an annihilator or redundant modulo.");
                }
                if ((operator.equals("/") || operator.equals("%")) && value == 0) {
                    context.diagnostics.lint(
                            binary.operator,
                            DiagnosticCatalog.SUSPICIOUS_INTEGER_OPERATION,
                            "Division or modulo is performed with a known zero.");
                }
            }
            if ((operator.equals("==") || operator.equals("!="))
                    && (binary.left.getType() instanceof FloatDescriptor
                            || binary.right.getType() instanceof FloatDescriptor)) {
                context.diagnostics.lint(
                        binary.operator,
                        DiagnosticCatalog.FLOAT_EQUALITY,
                        "Exact floating-point equality is usually a tolerance bug.");
            }
            if (binary.right instanceof Expr.Literal literal
                    && literal.value instanceof Number number
                    && number.intValue() == 0
                    && isLengthExpression(binary.left)) {
                if (operator.equals(">=") || operator.equals("<")) {
                    context.diagnostics.lint(
                            binary.operator,
                            DiagnosticCatalog.IMPOSSIBLE_LENGTH_COMPARISON,
                            "A collection or array length cannot be less than zero.");
                }
                if (operator.equals("==") || operator.equals("!=") || operator.equals(">") || operator.equals("<=")) {
                    context.diagnostics.lint(
                            binary.operator,
                            DiagnosticCatalog.LENGTH_COMPARISON_STYLE,
                            "Use isEmpty() or !isEmpty() instead of this length comparison.");
                }
            }
        } else if (expression instanceof Expr.Assignment assignment) {
            analyzeExpression(context, assignment.value);
            if (assignment.value instanceof Expr.Variable variable
                    && variable.name.lexeme().equals(assignment.name.lexeme())) {
                context.diagnostics.lint(
                        assignment.name,
                        DiagnosticCatalog.POINTLESS_ASSIGNMENT,
                        "Assignment '" + assignment.name.lexeme() + "' assigns the variable to itself.");
            }
        } else if (expression instanceof Expr.CoalesceAssignment assignment) {
            analyzeExpression(context, assignment.value);
        } else if (expression instanceof Expr.Unary unary) {
            analyzeExpression(context, unary.right);
        } else if (expression instanceof Expr.Call call) {
            call.arguments.forEach(argument -> analyzeExpression(context, argument));
        } else if (expression instanceof Expr.Invoke invoke) {
            analyzeExpression(context, invoke.callee);
            invoke.arguments.forEach(argument -> analyzeExpression(context, argument));
        } else if (expression instanceof Expr.If ifExpression) {
            analyzeExpression(context, ifExpression.condition);
            analyzeExpression(context, ifExpression.thenExpr);
            analyzeExpression(context, ifExpression.elseExpr);
            if (ifExpression.thenExpr instanceof Expr.Literal thenLiteral
                    && ifExpression.elseExpr instanceof Expr.Literal elseLiteral
                    && thenLiteral.value instanceof Boolean thenValue
                    && elseLiteral.value instanceof Boolean elseValue
                    && thenValue != elseValue) {
                context.diagnostics.lint(
                        ifExpression.paren,
                        DiagnosticCatalog.BOOLEAN_IF,
                        "This if expression can be written as a Boolean expression.");
            }
        } else if (expression instanceof Expr.TypeTest typeTest) {
            analyzeExpression(context, typeTest.value);
            if (typeTest.nullTest
                    && typeTest.resolvedTargetType() != null
                    && !(typeTest.resolvedTargetType() instanceof NullableDescriptor)
                    && !(typeTest.resolvedTargetType() instanceof NullDescriptor)
                    && !(typeTest.value.getType() instanceof NullableDescriptor)
                    && !(typeTest.value.getType() instanceof NullDescriptor)) {
                context.diagnostics.lint(
                        typeTest.operator,
                        DiagnosticCatalog.REDUNDANT_NULL_CHECK,
                        "This type or null test is redundant for a non-null value.");
            }
        } else if (expression instanceof Expr.HandlerLiteral handler) {
            if (handler.arms.isEmpty()) {
                context.diagnostics.lint(
                        handler.keyword,
                        DiagnosticCatalog.UNNECESSARY_EFFECT_HANDLER,
                        "This effect handler has no operation cases.");
            }
            for (final var arm : handler.arms) {
                if (arm.expression() instanceof Expr.Lambda lambda
                        && lambda.body.isEmpty()
                        && arm.resumeBinding() == null) {
                    context.diagnostics.lint(
                            arm.keyword(), DiagnosticCatalog.EMPTY_EFFECT_CASE, "This effect handler case is empty.");
                }
            }
        } else if (expression instanceof Expr.Lambda lambda) {
            analyzeBody(context, lambda.body, new HashSet<>(context.referenceTargets.values()));
        }
    }

    private static void analyzeOrphanExpression(final ResolutionContext context, final Expr expression) {
        if (expression != null && String.valueOf(expression.getType()).contains("Task")) {
            final var token = expressionToken(expression);
            if (token != null) {
                context.diagnostics.lint(
                        token,
                        DiagnosticCatalog.DISCARDED_TASK_HANDLE,
                        "A produced Task handle is discarded or never observed.");
            }
        }
        if (expression == null
                || expression instanceof Expr.Call
                || expression instanceof Expr.Invoke
                || expression instanceof Expr.MemberCall
                || expression instanceof Expr.Variable
                || expression instanceof Expr.Assignment
                || expression instanceof Expr.IndexAssignment
                || expression instanceof Expr.PropertyAssignment
                || expression instanceof Expr.PropertyCompoundAssignment
                || expression instanceof Expr.CoalesceAssignment
                || expression instanceof Expr.Lambda) return;
        if (!(expression.getType() instanceof UnitDescriptor)) {
            final var token = expressionToken(expression);
            if (token != null) {
                context.diagnostics.lint(
                        token, DiagnosticCatalog.ORPHAN_EXPRESSION_STATEMENT, "This expression value is discarded.");
            }
        }
    }

    private static boolean isLengthExpression(final Expr expression) {
        if (expression instanceof Expr.Property property) {
            return property.name.lexeme().equals("size")
                    || property.name.lexeme().equals("length");
        }
        if (expression instanceof Expr.MemberCall call) {
            return call.name.lexeme().equals("size") || call.name.lexeme().equals("length");
        }
        if (expression instanceof Expr.Variable variable) {
            return variable.name.lexeme().equals("size")
                    || variable.name.lexeme().equals("length");
        }
        return false;
    }

    private static boolean sideEffectFreeStructural(final Expr expression) {
        return expression instanceof Expr.Variable
                || expression instanceof Expr.Literal
                || expression instanceof Expr.Unary unary && sideEffectFreeStructural(unary.right)
                || expression instanceof Expr.Binary binary
                        && sideEffectFreeStructural(binary.left)
                        && sideEffectFreeStructural(binary.right);
    }

    private static boolean structurallyEqual(final Expr left, final Expr right) {
        if (left instanceof Expr.Variable leftVariable && right instanceof Expr.Variable rightVariable) {
            return leftVariable.name.lexeme().equals(rightVariable.name.lexeme());
        }
        if (left instanceof Expr.Literal leftLiteral && right instanceof Expr.Literal rightLiteral) {
            return java.util.Objects.equals(leftLiteral.value, rightLiteral.value);
        }
        if (left instanceof Expr.Unary leftUnary && right instanceof Expr.Unary rightUnary) {
            return leftUnary.operator.lexeme().equals(rightUnary.operator.lexeme())
                    && structurallyEqual(leftUnary.right, rightUnary.right);
        }
        if (left instanceof Expr.Binary leftBinary && right instanceof Expr.Binary rightBinary) {
            return leftBinary.operator.lexeme().equals(rightBinary.operator.lexeme())
                    && structurallyEqual(leftBinary.left, rightBinary.left)
                    && structurallyEqual(leftBinary.right, rightBinary.right);
        }
        return false;
    }

    private static boolean terminates(final Stmt statement) {
        if (statement instanceof Stmt.Return || statement instanceof Stmt.Break || statement instanceof Stmt.Continue) {
            return true;
        }
        if (statement instanceof Stmt.Block block) {
            return !block.statements().isEmpty()
                    && terminates(block.statements().getLast());
        }
        return statement instanceof Stmt.If branch
                && branch.elseBranch() != null
                && terminates(branch.thenBranch())
                && terminates(branch.elseBranch());
    }

    private static Token statementToken(final Stmt statement) {
        return switch (statement) {
            case Stmt.Var variable -> variable.name();
            case Stmt.If branch -> branch.paren();
            case Stmt.While loop -> loop.keyword();
            case Stmt.For loop -> loop.iterationBind();
            case Stmt.Return value -> value.location();
            case Stmt.Break value -> value.keyword();
            case Stmt.Continue value -> value.keyword();
            case Stmt.Expression expression -> expressionToken(expression.expression());
            case Stmt.Block block ->
                block.statements().isEmpty()
                        ? null
                        : statementToken(block.statements().getFirst());
            default -> null;
        };
    }

    private static Token expressionToken(final Expr expression) {
        return switch (expression) {
            case Expr.Variable variable -> variable.name;
            case Expr.Call call -> call.callee;
            case Expr.Invoke invoke -> invoke.paren;
            case Expr.MemberCall call -> call.name;
            case Expr.Property property -> property.name;
            case Expr.Assignment assignment -> assignment.name;
            case Expr.CoalesceAssignment assignment -> assignment.name;
            case Expr.PropertyAssignment assignment -> assignment.property.name;
            case Expr.PropertyCompoundAssignment assignment -> assignment.property.name;
            case Expr.Index index -> expressionToken(index.array);
            case Expr.IndexAssignment assignment -> expressionToken(assignment.array);
            case Expr.Binary binary -> binary.operator;
            default -> null;
        };
    }
}
