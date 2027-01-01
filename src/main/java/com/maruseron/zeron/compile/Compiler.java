package com.maruseron.zeron.compile;

import com.maruseron.zeron.analize.ResolutionService;
import com.maruseron.zeron.diagnostic.Diagnostic;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public final class Compiler {
    private Compiler() {}

    static com.maruseron.zeron.analize.ResolutionResult resolve(final CompilationContext context) {
        context.resolution = new ResolutionService(
                        "", context.javaClassPathRoots, context.functionBindings, context.libraries)
                .resolveUnitsWithDiagnostics(context.compilationUnits, context.runDiagnostics);
        context.symbols = context.resolution.globalSymbolTable();
        context.refreshResolvedDeclarations();
        return context.resolution;
    }

    static CompilationResult compile(final CompilationContext context) throws IOException {
        final var diagnostics = preEmissionDiagnostics(context);
        if (!diagnostics.isEmpty()) return new CompilationResult(diagnostics, context.runDiagnostics.warnings());
        BytecodeEmitter.emit(context);
        return new CompilationResult(List.of(), context.runDiagnostics.warnings());
    }

    /// Runs the static checks that precede bytecode emission without writing generated files.
    /// `zeron check` uses this to report the same front-end diagnostics as a build.
    static CompilationResult check(final CompilationContext context) {
        return new CompilationResult(preEmissionDiagnostics(context), context.runDiagnostics.warnings());
    }

    private static List<Diagnostic> preEmissionDiagnostics(final CompilationContext context) {
        if (context.resolution == null || context.symbols == null) {
            throw new IllegalStateException("Compilation must be resolved before checking or emission.");
        }
        final var diagnostics = new ArrayList<Diagnostic>();
        context.initializationPlan = new InitializationPlanner()
                .plan(
                        context.compilationUnits,
                        context.topLevelDeclarations,
                        variable -> context.symbols
                                .getSymbol(context.resolution.topLevelValueSymbol(variable))
                                .type());
        diagnostics.addAll(context.initializationPlan.diagnostics());
        for (final var contract : context.resolution.contracts().values()) {
            if (contract.higherKinded()
                    || context.metadata
                            .metadataTypeNames()
                            .contains(contract.name().lexeme())) continue;
            if (contract.name().lexeme().equals(context.mainClassName)) {
                diagnostics.add(Diagnostic.atSpan(
                        DiagnosticCatalog.GENERATED_PROGRAM_NAME_CONFLICT,
                        contract.name().span(),
                        context.sourcePath(contract.name()),
                        "Contract name conflicts with generated program class: "
                                + contract.name().lexeme()));
            }
        }
        for (final var declaration : context.resolution.classes().values()) {
            if (context.metadata.metadataTypeNames().contains(declaration.name().lexeme())) continue;
            if (declaration.name().lexeme().equals(context.mainClassName)) {
                diagnostics.add(Diagnostic.atSpan(
                        DiagnosticCatalog.GENERATED_PROGRAM_NAME_CONFLICT,
                        declaration.name().span(),
                        context.sourcePath(declaration.name()),
                        "Class name conflicts with generated program class: "
                                + declaration.name().lexeme()));
            }
        }
        return diagnostics;
    }
}
