package com.maruseron.zeron;

import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.ast.TopLevelSnippets;
import com.maruseron.zeron.analize.ResolutionResult;
import com.maruseron.zeron.ast.SubmissionCompleteness;
import com.maruseron.zeron.ast.SubmissionParse;
import com.maruseron.zeron.compile.CompilationService;
import com.maruseron.zeron.diagnostic.Diagnostic;
import com.maruseron.zeron.diagnostic.Severity;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.scan.Scanner;
import com.maruseron.zeron.scan.TokenType;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;


final class Repl {
    private static final AtomicInteger SUBMISSION_ID = new AtomicInteger();
    private static ReplDiagnostics.Mode warningsMode = ReplDiagnostics.Mode.USER;

    private Repl() {}

    static void runPrompt() throws IOException {
        warningsMode = ReplDiagnostics.Mode.USER;
        final var outputDirectory = Paths.get("dist");
        Files.createDirectories(outputDirectory);
        final var session = new ReplSession();
        final var agents = new AtomicReference<ReplAgentClient>();
        try (final var terminal = ReplTerminal.open()) {
            agents.set(startAgent(outputDirectory, terminal));
            terminal.onInterrupt(() -> {
                final var agent = agents.get();
                if (agent != null) agent.requestInterrupt();
            });
            final var submission = new StringBuilder();
            for (;;) {
                final var line = terminal.readLine(submission.isEmpty() ? "zeron > " : "... ");
                if (line == null) {
                    if (!submission.isEmpty()) {
                        terminal.err("Incomplete REPL submission discarded at end of input.");
                    }
                    break;
                }
                if (submission.isEmpty()) {
                    final var command = line.trim();
                    if (command.equals(":quit") || command.equals(":q")) break;
                    if (command.equals(":help")) {
                        terminal.out("Enter an expression to evaluate. Use :quit to exit, :reset to "
                                + "clear the session and restart execution, and :help for help. Use "
                                + ":warnings [user|all|summary|off] to control warning output.");
                        continue;
                    }
                    if (command.equals(":reset")) {
                        session.reset();
                        final var previous = agents.getAndSet(null);
                        if (previous != null) previous.close();
                        agents.set(startAgent(outputDirectory, terminal));
                        if (agents.get() != null) terminal.out("Session reset.");
                        continue;
                    }
                    if (command.equals(":warnings") || command.startsWith(":warnings ")) {
                        setWarningsMode(command, terminal);
                        continue;
                    }
                    if (command.startsWith(":")) {
                        terminal.err("Unknown REPL command: " + command);
                        continue;
                    }
                }
                if (!submission.isEmpty()) submission.append(System.lineSeparator());
                submission.append(line);
                if (SubmissionParse.parse(submission.toString(), "<repl>").completeness()
                        == SubmissionCompleteness.INCOMPLETE) continue;
                final var expression = submission.toString().trim();
                submission.setLength(0);
                if (!expression.isEmpty()) {
                    submitInput(expression, session, agents, outputDirectory, terminal);
                }
            }
        } finally {
            final var agent = agents.getAndSet(null);
            if (agent != null) agent.close();
        }
    }

    private static ReplAgentClient startAgent(final Path outputDirectory,
                                              final ReplTerminal terminal) {
        try {
            return ReplAgentClient.start(outputDirectory);
        } catch (final IOException exception) {
            terminal.err("REPL execution is unavailable: " + exception.getMessage()
                    + " Run :reset after fixing the execution-agent startup.");
            return null;
        }
    }

    private static void submitInput(final String input,
                                    final ReplSession session,
                                    final AtomicReference<ReplAgentClient> agents,
                                    final Path outputDirectory,
                                    final ReplTerminal terminal) throws IOException {
        for (final var segment : TopLevelSnippets.split(input)) {
            final var snippet = segment.strip();
            if (!snippet.isEmpty()) {
                evaluateSubmission(snippet, session, agents, outputDirectory, terminal);
            }
        }
    }

    private static void evaluateSubmission(final String input,
                                           final ReplSession session,
                                           final AtomicReference<ReplAgentClient> agents,
                                           final Path outputDirectory,
                                           final ReplTerminal terminal) throws IOException {
        Zeron.beginReplSubmission();
        Zeron.setSuppressStageWarnings(true);
        final var submissionId = SUBMISSION_ID.incrementAndGet();
        final var className = "ZeronRepl" + submissionId;
        final var sourcePath = className + ".zn";
        final var firstToken = Scanner.from(input).scanWithDiagnostics().tokens().stream()
                .filter(token -> !token.type().isComment())
                .findFirst()
                .orElseThrow();
        if (firstToken.type() == TokenType.IMPORT) {
            rememberImports(input, sourcePath, session, outputDirectory, terminal);
            return;
        }
        if (firstToken.type() == TokenType.PACKAGE || firstToken.type() == TokenType.NAMESPACE) {
            terminal.err("The REPL session is one synthetic compilation unit; package and namespace "
                    + "declarations are not supported. Submit the declaration without them.");
            return;
        }
        if (isAnalysisDeclaration(firstToken.type())) {
            if (submitDeclaration(input, session, className, outputDirectory, terminal)) {
                final var stale = session.invalidateValues();
                final var agent = agents.get();
                if (agent != null) {
                    try {
                        agent.newGeneration();
                    } catch (final IOException exception) {
                        terminal.err("REPL execution is unavailable after the type change: "
                                + exception.getMessage() + " Run :reset.");
                        agents.set(null);
                        agent.close();
                    }
                }
                if (stale.isEmpty()) {
                    terminal.out("Session: type generation changed.");
                } else {
                    terminal.out("Session: " + String.join(", ", stale)
                            + " now stale after a type generation change.");
                }
            }
            return;
        }
        final var isDeclaration = firstToken.type() == TokenType.LET;
        final var declaredName = isDeclaration ? declarationName(input) : null;
        final var provider = declaredName == null ? null : session.provider(declaredName);
        final var values = session.activeValues();
        final var redefinition = provider != null && provider.kind == ReplSession.Kind.VALUE
                && values.contains(provider);
        final var excluded = provider != null && provider.kind != ReplSession.Kind.VALUE
                ? Set.of(declaredName)
                : Set.<String>of();
        final var parameters = values.stream()
                .map(value -> new ReplSubmission.Parameter(
                        value.names.getFirst(), value.type, value.mutable))
                .toList();
        final var submission = ReplSubmission.build(input, isDeclaration, redefinition, declaredName,
                List.of(session.activeImportsExcluding(excluded)),
                List.of(session.activeDeclarationsExcluding(excluded)), parameters, className,
                submissionId);
        Zeron.rememberSource(submission.sourcePath, submission.source);
        Zeron.rememberSource(submission.userSourcePath, submission.userSource());
        final var functionName = submission.functionName;
        final var parsed = Parser.of(Scanner.from(submission.source, submission.sourcePath)
                        .scanWithDiagnostics())
                .parseCompilationUnitWithDiagnostics(submission.sourcePath);
        if (reportStage(parsed.diagnostics(), submission, terminal)) return;

        final var compiler = CompilationService.forCompilationUnits(List.of(parsed.compilationUnit()),
                className, "", List.of(), true, List.of(), outputDirectory);
        final var resolution = compiler.resolveWithDiagnostics();
        if (reportStage(resolution.errors(), submission, terminal)) return;

        final Stmt.Var newBinding;
        if (isDeclaration) {
            final var function = parsed.compilationUnit().declarations().stream()
                    .filter(Stmt.Function.class::isInstance)
                    .map(Stmt.Function.class::cast)
                    .filter(candidate -> candidate.name().lexeme().equals(functionName))
                    .findFirst()
                    .orElseThrow(() -> new IllegalStateException(
                            "The generated REPL evaluation function was not found."));
            newBinding = function.body().stream()
                    .filter(Stmt.Var.class::isInstance)
                    .map(Stmt.Var.class::cast)
                    .filter(variable -> variable.name().lexeme().equals(declaredName))
                    .findFirst()
                    .orElseThrow(() -> new IllegalStateException("Parsed REPL declaration was not found."));
        } else {
            newBinding = null;
        }
        final TypeDescriptor newBindingType = newBinding == null ? null
                : newBinding.type() instanceof com.maruseron.zeron.domain.InferDescriptor
                    ? newBinding.initializer().getType()
                    : newBinding.type();
        final var compilation = compiler.compileWithDiagnostics();
        if (reportStage(compilation.diagnostics(), submission, terminal)) return;
        if (!compilation.successful()) return;
        reportStage(List.of(), submission, terminal);
        final var agent = agents.get();
        if (agent == null) {
            terminal.err("Execution is unavailable. Run :reset after fixing execution-agent startup.");
            return;
        }
        try {
            final var parameterNames = values.stream()
                    .map(value -> value.names.getFirst())
                    .toList();
            final var evaluation = agent.evaluate(className, functionName, parameterNames,
                    newBinding == null ? null : declaredName, terminal::out, terminal::err);
            if (newBinding != null) {
                final var value = session.stageValue(input, declaredName, newBindingType,
                        newBinding.mutability().isReassignable());
                final var commit = session.commitValue(value, resolution);
                if (!commit.stale().isEmpty()) {
                    terminal.out("Session: " + String.join(", ", commit.stale())
                            + " now stale after redefinition.");
                }
            } else if (evaluation.value() != null) {
                terminal.out(evaluation.value().render());
            }
        } catch (final ReplAgentClient.AgentException exception) {
            if (exception.interrupted() || exception.lost()) {
                final var stale = session.invalidateValues();
                terminal.err(exception.getMessage());
                if (!stale.isEmpty()) {
                    terminal.out("Session: " + String.join(", ", stale)
                            + " now stale after execution-agent state loss.");
                }
                recoverAgent(agents, outputDirectory, terminal);
            } else {
                terminal.err(exception.getMessage());
            }
        }
    }

    private static void recoverAgent(final AtomicReference<ReplAgentClient> agents,
                                     final Path outputDirectory,
                                     final ReplTerminal terminal) {
        final var previous = agents.getAndSet(null);
        if (previous != null) previous.close();
        agents.set(startAgent(outputDirectory, terminal));
    }

    private static boolean isAnalysisDeclaration(final TokenType type) {
        return switch (type) {
            case FN, CLASS, CONTRACT, TYPE, EFFECT, EXTERNAL, EXTENSION, PUBLIC, PRIVATE,
                    SEALED, WITNESS, DEFAULT, ANNOTATION, AT -> true;
            default -> false;
        };
    }

    private record DeclarationAnalysis(List<Diagnostic> diagnostics, boolean successful,
                                       boolean onlyUnknownSymbols, ResolutionResult resolution) {}

    private static boolean submitDeclaration(final String input,
                                             final ReplSession session,
                                             final String className,
                                             final Path outputDirectory,
                                             final ReplTerminal terminal) throws IOException {
        final var parsed = SubmissionParse.parse(input, "<repl>");
        final var names = parsed.units().stream()
                .flatMap(unit -> unit.declaredNames().stream())
                .distinct()
                .toList();
        if (names.isEmpty()) {
            terminal.err("A declaration submission must declare a name.");
            return false;
        }
        final var candidate = session.stageDeclaration(input, names);
        final var analysis = analyzeDeclarations(
                session.activeImportsExcluding(Set.copyOf(names)),
                session.trialSource(candidate), className + "Decl", outputDirectory);
        if (analysis.successful()) {
            final var commit = session.commitPending(analysis.resolution());
            if (!commit.stale().isEmpty()) {
                terminal.out("Session: " + String.join(", ", commit.stale())
                        + " now stale after redefinition.");
            }
            return definesType(input);
        }
        if (analysis.onlyUnknownSymbols()) {
            session.keepPending(candidate);
            final var unresolved = unresolvedNames(analysis.diagnostics());
            terminal.out("Snippet " + candidate.label() + " pending: unresolved name(s) "
                    + (unresolved.isEmpty() ? session.pendingNames() : unresolved)
                    + ". It will activate when they are declared.");
            return false;
        }
        session.reject(candidate);
        final var mapped = new ArrayList<ReplSubmission.MappedDiagnostic>();
        analysis.diagnostics().forEach(diagnostic -> mapped.add(
                new ReplSubmission.MappedDiagnostic(diagnostic, ReplSubmission.Origin.GENERATED)));
        ReplDiagnostics.print(mapped, warningsMode, terminal.color());
        return false;
    }

    private static boolean definesType(final String input) {
        return Scanner.from(input).scanWithDiagnostics().tokens().stream()
                .filter(token -> !token.type().isComment())
                .map(token -> token.type())
                .anyMatch(type -> switch (type) {
                    case CLASS, CONTRACT, TYPE, EFFECT, EXTERNAL -> true;
                    default -> false;
                });
    }

    private static DeclarationAnalysis analyzeDeclarations(final String imports,
                                                           final String declarations,
                                                           final String className,
                                                           final Path outputDirectory)
            throws IOException {
        final var sourcePath = className + ".zn";
        final var source = imports + declarations + "\nfn zeronReplDeclCheck(): Unit {\n}\n";
        Zeron.rememberSource(sourcePath, source);
        final var parsed = Parser.of(Scanner.from(source, sourcePath).scanWithDiagnostics())
                .parseCompilationUnitWithDiagnostics(sourcePath);
        if (!parsed.diagnostics().isEmpty()) {
            return analysis(parsed.diagnostics(), false, null);
        }
        final var compiler = CompilationService.forCompilationUnits(
                List.of(parsed.compilationUnit()), className, "", List.of(), true, List.of(),
                outputDirectory);
        final var resolution = compiler.resolveWithDiagnostics();
        if (!resolution.errors().isEmpty()) return analysis(resolution.errors(), false, resolution);
        final var compilation = compiler.compileWithDiagnostics();
        return analysis(compilation.diagnostics(), compilation.successful(), resolution);
    }

    private static String unresolvedNames(final List<Diagnostic> diagnostics) {
        final var names = new ArrayList<String>();
        for (final var diagnostic : diagnostics) {
            if (!diagnostic.code().value().equals("ZR2001")
                    && !diagnostic.message().startsWith("Unknown symbol")) continue;
            final var message = diagnostic.message();
            final var start = message.indexOf('\'');
            final var end = message.indexOf('\'', start + 1);
            if (start < 0 || end <= start) continue;
            final var name = message.substring(start + 1, end);
            if (!names.contains(name)) names.add(name);
        }
        return String.join(", ", names);
    }

    private static DeclarationAnalysis analysis(final List<Diagnostic> diagnostics,
                                                final boolean successful,
                                                final ResolutionResult resolution) {
        final var onlyUnknown = !diagnostics.isEmpty() && diagnostics.stream()
                .allMatch(diagnostic -> diagnostic.code().value().equals("ZR2001")
                        || diagnostic.message().startsWith("Unknown symbol"));
        return new DeclarationAnalysis(List.copyOf(diagnostics), successful, onlyUnknown, resolution);
    }

    private static boolean reportStage(final List<Diagnostic> errors,
                                       final ReplSubmission submission,
                                       final ReplTerminal terminal) {
        final var mapped = new ArrayList<ReplSubmission.MappedDiagnostic>();
        errors.forEach(diagnostic -> mapped.add(submission.map(diagnostic)));
        Zeron.warnings().forEach(diagnostic -> mapped.add(submission.map(diagnostic)));
        ReplDiagnostics.print(mapped, warningsMode, terminal.color());
        return errors.stream().anyMatch(diagnostic -> diagnostic.severity() == Severity.ERROR);
    }

    private static void setWarningsMode(final String command, final ReplTerminal terminal) {
        final var argument = command.substring(":warnings".length()).trim().toLowerCase(java.util.Locale.ROOT);
        if (argument.isEmpty()) {
            terminal.out("Warnings mode: " + warningsMode.name().toLowerCase(java.util.Locale.ROOT));
            return;
        }
        warningsMode = switch (argument) {
            case "user" -> ReplDiagnostics.Mode.USER;
            case "all" -> ReplDiagnostics.Mode.ALL;
            case "summary" -> ReplDiagnostics.Mode.SUMMARY;
            case "off" -> ReplDiagnostics.Mode.OFF;
            default -> {
                terminal.err("Unknown warnings mode: " + argument
                        + " (expected user, all, summary, or off)");
                yield warningsMode;
            }
        };
    }

    private static void rememberImports(final String input,
                                        final String sourcePath,
                                        final ReplSession session,
                                        final Path outputDirectory,
                                        final ReplTerminal terminal) throws IOException {
        Zeron.rememberSource(sourcePath, input);
        final var parsed = Parser.of(Scanner.from(input, sourcePath).scanWithDiagnostics())
                .parseCompilationUnitWithDiagnostics(sourcePath);
        Zeron.reportParseDiagnostics(parsed.diagnostics());
        if (Zeron.hadError) return;
        if (!parsed.compilationUnit().declarations().isEmpty()
                || parsed.compilationUnit().imports().isEmpty()) {
            terminal.err("An import submission may contain only import declarations.");
            return;
        }
        final var resolution = CompilationService.forCompilationUnits(List.of(parsed.compilationUnit()),
                sourcePath.replaceFirst("\\.zn$", ""), "", List.of(), true, List.of())
                .resolveWithDiagnostics();
        resolution.errors().forEach(Zeron::reportResolutionDiagnostic);
        if (!resolution.errors().isEmpty()) return;

        final var sources = TopLevelSnippets.split(input).stream()
                .map(String::strip)
                .filter(source -> !source.isEmpty())
                .toList();
        final var declarations = parsed.compilationUnit().imports();
        for (var index = 0; index < declarations.size() && index < sources.size(); index++) {
            final var source = sources.get(index);
            if (session.hasImport(source)) continue;
            final var candidate = session.stageImport(source, declarations.get(index).localName());
            final var commit = session.commitImport(candidate);
            if (!commit.stale().isEmpty()) {
                terminal.out("Session: " + String.join(", ", commit.stale())
                        + " now stale after import replacement.");
            }
        }
        retryPendingDeclarations(session, sourcePath.replaceFirst("\\.zn$", "") + "Decl",
                outputDirectory, terminal);
    }

    private static void retryPendingDeclarations(final ReplSession session,
                                                 final String className,
                                                 final Path outputDirectory,
                                                 final ReplTerminal terminal) throws IOException {
        if (!session.hasPendingDeclarations()) return;
        final var analysis = analyzeDeclarations(session.activeImports(),
                session.pendingTrialSource(), className, outputDirectory);
        if (!analysis.successful()) return;
        final var commit = session.commitPending(analysis.resolution());
        if (!commit.stale().isEmpty()) {
            terminal.out("Session: " + String.join(", ", commit.stale())
                    + " now stale after activation.");
        }
    }

    private static String declarationName(final String input) {
        final var tokens = Scanner.from(input).scanWithDiagnostics().tokens().stream()
                .filter(token -> !token.type().isComment()).toList();
        var tokenIndex = 1;
        if (tokens.get(tokenIndex).type() == TokenType.MUT) tokenIndex++;
        return tokens.get(tokenIndex).type() == TokenType.IDENTIFIER
                ? tokens.get(tokenIndex).lexeme()
                : null;
    }
}
