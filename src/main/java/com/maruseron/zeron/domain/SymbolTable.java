package com.maruseron.zeron.domain;

import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.diagnostic.Diagnostic;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.diagnostic.RunDiagnostics;
import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.scan.TokenType;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

public final class SymbolTable {
    /*

    Symbol Table: ideally this structure looks a bit like
    |---name---|--decl |--lvt--|---type---|--width--|--init--|--final--|
    | varname1 | token |   -1  | typedesc |  single |   true |   true  |
    | varname2 | token |    0  | typedesc |  double |   true |   true  |
    | varname3 | token |    2  | typedesc |  single |  false |   true  |
    | varname4 | token |    3  | typedesc |  single |   true |  false  |

    notes regarding fields:
    decl  -> the identifier token for error reporting
    lvt   -> a -1 in the lvt field means global
    lvt   -> 2 skip in the lvt field between two entries means the former is double width
    init  -> initialized. used so variables don't refer to themselves during initialization
    final -> prevents reassignment

    Scope Nodes and the Local Variable Table:
        the point of this is to have a linked list of scopes to easily
    remove N amount of locals equal to the size of the popped scope

         scope { size 1 scope { size 2 scope { size 1 null } } total  size 4
         lvt   [ 0 ............ 1 2 .......... 3 ........... ] lvt    size 4
                                               pop             remove size 1
         scope { size 1 scope { size 2 null } } total  size 3
         lvt   [ 0 ............ 1 2 ......... ] lvt    size 3
                                pop             remove size 2
         scope { size 1 scope null } total  size 1
         lvt   [ 0 ............... ] lvt    size 1
                 pop                 remove size 1
         null     total size 0
         lvt   [] lvt   size 0
     */

    public static final int GLOBAL = -1;

    private final Map<String, Bind> functions = new HashMap<>();
    private final Map<String, Bind> symbols = new HashMap<>();
    private final Map<String, Bind> allSymbols = new HashMap<>();
    private final IdentityHashMap<Bind, Stmt> declarations = new IdentityHashMap<>();

    static class Scope {
        int size;
        Scope enclosing;
        final Set<String> names = new HashSet<>();
        final List<String> declarations = new ArrayList<>();
    }

    private Scope scope = null;
    private final Map<String, Deque<Bind>> shadowedSymbols = new HashMap<>();

    /*
    Local Variable Table: we can think of this array as a table from integer to string.
       the index of a variable name corresponds to its slot on the stack. this is mostly
    useless information since you would normally access an lvt index through the symbol
    table: `symbols.get(name).index()`, but it could be useful if i ever need to retrieve
    a variable through its index `locals[inx] == name`
     |  idx  |   name   |
     | ----- | -------- |
     |     0 | varname1 |
     |     1 | varname2 | TODO       : how to deal with double width? high-low is unnecessary
     |     2 | varname2 | TODO (cont.) since this doesn't really map to a real value but a name
     |     3 | varname3 | TODO (cont.) in the symbol table instead. i could also repeat the name
     |     4 | varname4 | TODO (cont.) to signify both slots belong to varname2

     */
    private final List<String> locals = new ArrayList<>();
    private final RunDiagnostics diagnostics;
    private final Consumer<ResolutionError> abort;

    public SymbolTable() {
        this(new RunDiagnostics());
    }

    public SymbolTable(final RunDiagnostics diagnostics) {
        this(diagnostics, error -> {
            throw error;
        });
    }

    public SymbolTable(final RunDiagnostics diagnostics, final Consumer<ResolutionError> abort) {
        this.diagnostics = Objects.requireNonNull(diagnostics);
        this.abort = Objects.requireNonNull(abort);
    }

    public boolean containsFunction(final Token name) {
        return functions.containsKey(name.lexeme());
    }

    public boolean containsSymbol(final Token name) {
        return symbols.containsKey(name.lexeme());
    }

    public boolean containsAnySymbol(final Token name) {
        return allSymbols.containsKey(name.lexeme());
    }

    public Bind getFunction(final Token name) {
        if (!functions.containsKey(name.lexeme())) {
            abort.accept(new ResolutionError(
                    DiagnosticCatalog.NAME_NOT_FOUND, name, "Unknown symbol: '" + name.lexeme() + "'"));
        }

        return functions.get(name.lexeme());
    }

    public FunctionDescriptor getFunctionType(final Token name) {
        if (!functions.containsKey(name.lexeme())) {
            abort.accept(new ResolutionError(
                    DiagnosticCatalog.NAME_NOT_FOUND, name, "Unknown symbol: '" + name.lexeme() + "'"));
        }

        return (FunctionDescriptor) functions.get(name.lexeme()).type();
    }

    public Bind getSymbol(final Token name) {
        if (!symbols.containsKey(name.lexeme())) {
            abort.accept(new ResolutionError(
                    DiagnosticCatalog.NAME_NOT_FOUND, name, "Unknown symbol: '" + name.lexeme() + "'"));
        }

        return symbols.get(name.lexeme());
    }

    public Bind getAnySymbol(final Token name) {
        if (!allSymbols.containsKey(name.lexeme())) {
            abort.accept(new ResolutionError(
                    DiagnosticCatalog.NAME_NOT_FOUND, name, "Unknown symbol: '" + name.lexeme() + "'"));
        }

        return allSymbols.get(name.lexeme());
    }

    public String localName(final int index) {
        return locals.get(index);
    }

    public List<String> getLocals() {
        return locals;
    }

    public Stmt declarationOf(final Bind binding) {
        return binding == null ? null : declarations.get(binding);
    }

    private Bind bind(
            final Stmt declaration,
            final Token name,
            final int lvt,
            final TypeDescriptor type,
            final Width width,
            final boolean isInit,
            final BindingMutability mutability) {
        final var binding = new Bind(name, lvt, type, width, isInit, mutability);
        declarations.put(binding, declaration);
        return binding;
    }

    private Bind carryDeclaration(final Bind previous, final Bind replacement) {
        final var declaration = declarations.get(previous);
        if (declaration != null) declarations.put(replacement, declaration);
        return replacement;
    }

    public void declareFunction(final Stmt declaration, final Token name, final TypeDescriptor type) {
        if (containsFunction(name)) {
            abort.accept(new ResolutionError(
                    DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME, name, "Already a function bound to this name."));
            return;
        }

        functions.put(
                name.lexeme(),
                bind(declaration, name, GLOBAL, type, Width.FUNCTION, true, BindingMutability.IMMUTABLE));
    }

    public int declareSymbol(
            final Stmt declaration, final Token name, final TypeDescriptor type, final BindingMutability mutability) {
        return declareSymbol(declaration, name, type, mutability, true);
    }

    public int declareSymbol(
            final Stmt declaration,
            final Token name,
            final TypeDescriptor type,
            final BindingMutability mutability,
            final boolean reportShadowing) {
        if (scope == null) return declareGlobal(declaration, name, type, mutability); // -1

        return declareLocal(declaration, name, type, mutability, reportShadowing); // last lvt idx
    }

    private int declareGlobal(
            final Stmt declaration, final Token name, final TypeDescriptor type, final BindingMutability mutability) {
        if (containsSymbol(name)) {
            abort.accept(new ResolutionError(
                    DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME, name, "Already a symbol bound to this name."));
            return -2;
        }

        symbols.put(
                name.lexeme(),
                bind(
                        declaration,
                        name,
                        GLOBAL,
                        type,
                        type.isDoubleWidth() ? Width.DOUBLE : Width.SINGLE,
                        false,
                        mutability));
        allSymbols.put(name.lexeme(), symbols.get(name.lexeme()));
        return GLOBAL;
    }

    private int declareLocal(
            final Stmt declaration,
            final Token name,
            final TypeDescriptor type,
            final BindingMutability mutability,
            final boolean reportShadowing) {
        if (!scope.names.add(name.lexeme())) {
            abort.accept(new ResolutionError(
                    DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME, name, "Already a symbol bound to this name."));
            return -2;
        }

        final var lvt = locals.size();
        final var previous = symbols.get(name.lexeme());
        if (previous != null) {
            // Implicit receivers (`this`) are compiler-generated and cannot be renamed, so a nested
            // receiver shadowing an outer one is not actionable for the user.
            if (reportShadowing && !name.lexeme().equals("_") && name.type() != TokenType.THIS) {
                diagnostics.lint(Diagnostic.atToken(
                        DiagnosticCatalog.SHADOWED_LOCAL,
                        name,
                        name.span().sourcePath(),
                        "Local '" + name.lexeme() + "' shadows an outer declaration."));
            }
            shadowedSymbols
                    .computeIfAbsent(name.lexeme(), _ -> new ArrayDeque<>())
                    .push(previous);
        }
        symbols.put(
                name.lexeme(),
                bind(
                        declaration,
                        name,
                        lvt,
                        type,
                        type.isDoubleWidth() ? Width.DOUBLE : Width.SINGLE,
                        false,
                        mutability));
        allSymbols.put(name.lexeme(), symbols.get(name.lexeme()));
        scope.declarations.add(name.lexeme());

        if (type.isDoubleWidth()) {
            scope.size += 2;
            locals.add(name.lexeme());
            locals.add(name.lexeme());
        } else {
            scope.size++;
            locals.add(name.lexeme());
        }

        return lvt;
    }

    public void define(Token name) {
        if (!containsSymbol(name)) {
            abort.accept(
                    new ResolutionError(DiagnosticCatalog.NAME_NOT_FOUND, name, "Unknown symbol: " + name.lexeme()));
            return;
        }

        symbols.computeIfPresent(name.lexeme(), (_, v) -> carryDeclaration(v, v.init()));
    }

    public void setResolvedType(final Token name, final TypeDescriptor resolvedType) {
        final var currentType = getSymbol(name).type();
        final var isInferredFunction = currentType instanceof FunctionDescriptor function
                && (function.returnType() instanceof InferDescriptor
                        || function.parameters().stream().anyMatch(parameter -> parameter instanceof InferDescriptor));
        if (!containsSymbol(name) || !(currentType instanceof InferDescriptor || isInferredFunction)) {
            abort.accept(new ResolutionError(
                    DiagnosticCatalog.TYPE_INFERENCE_FAILURE, name, "Cannot resolve type of non-inferred bind."));
        }

        symbols.computeIfPresent(name.lexeme(), (_, v) -> carryDeclaration(v, v.withType(resolvedType)));
        allSymbols.computeIfPresent(name.lexeme(), (_, v) -> carryDeclaration(v, v.withType(resolvedType)));
    }

    public void setResolvedReturnType(final Token name, final TypeDescriptor resolvedType) {
        functions.computeIfPresent(
                name.lexeme(),
                (_, v) -> carryDeclaration(v, v.withType(((FunctionDescriptor) v.type()).toReturnType(resolvedType))));
    }

    public void beginScope() {
        final var parent = scope;
        scope = new Scope();
        scope.enclosing = parent;
    }

    public void endScope() {
        for (int i = 0; i < scope.size; i++) {
            locals.removeLast();
        }
        for (int i = scope.declarations.size() - 1; i >= 0; i--) {
            final var name = scope.declarations.get(i);
            final var previous = shadowedSymbols.get(name);
            if (previous == null || previous.isEmpty()) {
                symbols.remove(name);
                shadowedSymbols.remove(name);
            } else {
                symbols.put(name, previous.pop());
                if (previous.isEmpty()) shadowedSymbols.remove(name);
            }
        }
        // return to parent
        scope = scope.enclosing;
    }

    public void unwindScopesTo(final int depth) {
        while (scopeDepth() > depth) endScope();
    }

    public int scopeDepth() {
        var depth = 0;
        for (var current = scope; current != null; current = current.enclosing) depth++;
        return depth;
    }

    public void removeGlobalSymbol(final Token name, final Stmt declaration) {
        final var binding = symbols.get(name.lexeme());
        if (binding != null && binding.lvt() == GLOBAL && declarationOf(binding) == declaration) {
            symbols.remove(name.lexeme());
            allSymbols.remove(name.lexeme());
        }
    }

    void verify() {
        var current = scope;
        var size = 0;
        while (current != null) {
            size += current.size;
            current = current.enclosing;
        }

        if (size == locals.size()) return;
        throw new IllegalStateException("Desynchronized symbol table");
    }

    @Override
    public String toString() {
        final var sb = new StringBuilder("[ >>= Top level functions ]\n");
        for (final var entry : functions.entrySet()) {
            sb.append(">  ")
                    .append(entry.getKey())
                    .append(": ")
                    .append(entry.getValue())
                    .append("\n");
        }
        sb.append("[ >>= Top level symbols ]\n");
        for (final var entry : symbols.entrySet()) {
            sb.append(">  ")
                    .append(entry.getKey())
                    .append(": ")
                    .append(entry.getValue())
                    .append("\n");
        }
        return sb.toString();
    }
}
