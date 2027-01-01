package com.maruseron.zeron;

import com.maruseron.zeron.analize.ResolutionResult;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.ast.StandardLibrary;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.ast.SubmissionCompleteness;
import com.maruseron.zeron.ast.SubmissionParse;
import com.maruseron.zeron.ast.TopLevelSnippets;
import com.maruseron.zeron.compile.CompilationService;
import com.maruseron.zeron.diagnostic.Diagnostic;
import com.maruseron.zeron.diagnostic.RunDiagnostics;
import com.maruseron.zeron.diagnostic.Severity;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.project.ProjectStandardLibraryResolver;
import com.maruseron.zeron.project.StandardLibraryMode;
import com.maruseron.zeron.project.StandardLibrarySetup;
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

    static final int SCRIPT_ERROR_EXIT_CODE = 2;

    static void runPrompt() throws IOException {
        runSession(ReplTerminal.open());
    }

    static int runScript(final Path transcript) throws IOException {
        final List<String> source;
        try {
            source = Files.readAllLines(transcript, java.nio.charset.StandardCharsets.UTF_8);
        } catch (final IOException exception) {
            System.err.println("error: Unable to read REPL transcript " + transcript + ": " + exception.getMessage());
            return SCRIPT_ERROR_EXIT_CODE;
        }
        final var parsed = Transcript.parse(source);
        if (parsed.error() != null) {
            System.err.println("error: " + parsed.error());
            return SCRIPT_ERROR_EXIT_CODE;
        }
        final Outcome outcome;
        try (final var terminal = new ScriptReplTerminal(parsed.lines())) {
            outcome = runSession(terminal);
        }
        if (outcome.agentStartupFailed()) return SCRIPT_ERROR_EXIT_CODE;
        return outcome.failed() ? 1 : 0;
    }

    private record Outcome(boolean failed, boolean agentStartupFailed) {}

    private static Outcome runSession(final ReplTerminal terminal) throws IOException {
        warningsMode = ReplDiagnostics.Mode.USER;
        final var outputDirectory = Paths.get("dist");
        Files.createDirectories(outputDirectory);
        final var standardLibrary =
                ProjectStandardLibraryResolver.resolve(StandardLibraryMode.DEFAULT, List.of(), Zeron::debug);
        final var session = new ReplSession();
        final var agents = new AtomicReference<ReplAgentClient>();
        var failed = false;
        var agentStartupFailed = false;
        try (terminal) {
            final var initialAgent = startAgent(outputDirectory, terminal, standardLibrary.libraryRoots());
            agents.set(initialAgent);
            if (initialAgent == null) agentStartupFailed = true;
            terminal.setCompletionProvider(line -> completions(line, session, standardLibrary));
            terminal.onInterrupt(() -> {
                final var agent = agents.get();
                if (agent != null) agent.requestInterrupt();
            });
            final var submission = new StringBuilder();
            for (; ; ) {
                final var line = terminal.readLine(submission.isEmpty() ? "> " : "... ");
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
                        terminal.out("Enter an expression to evaluate.\n"
                                + "Commands:\n"
                                + "  :type/:t <expr>                 Show an expression's type\n"
                                + "  :info/:i <name>                 Show binding or scratch details\n"
                                + "  :kind/:k <type>                 Show a type constructor's kind\n"
                                + "  :list                           List session snippets and values\n"
                                + "  :drop <snippet|group|name|$n>   Drop a snippet, group, name, or scratch\n"
                                + "  :warnings [user|all|summary|off] Set warning presentation\n"
                                + "  :reset                          Clear the session\n"
                                + "  :help                           Show this help\n"
                                + "  :quit                           Exit the REPL");
                        continue;
                    }
                    if (command.equals(":reset")) {
                        session.reset();
                        final var previous = agents.getAndSet(null);
                        if (previous != null) previous.close();
                        final var resetAgent = startAgent(outputDirectory, terminal, standardLibrary.libraryRoots());
                        agents.set(resetAgent);
                        if (resetAgent == null) {
                            agentStartupFailed = true;
                        } else {
                            terminal.out("Session reset.");
                        }
                        continue;
                    }
                    if (command.equals(":warnings") || command.startsWith(":warnings ")) {
                        setWarningsMode(command, terminal);
                        continue;
                    }
                    if (command.equals(":type")
                            || command.startsWith(":type ")
                            || command.equals(":t")
                            || command.startsWith(":t ")) {
                        showType(commandArgument(command), session, outputDirectory, standardLibrary, terminal);
                        continue;
                    }
                    if (command.equals(":info")
                            || command.startsWith(":info ")
                            || command.equals(":i")
                            || command.startsWith(":i ")) {
                        showInfo(commandArgument(command), session, terminal);
                        continue;
                    }
                    if (command.equals(":kind")
                            || command.startsWith(":kind ")
                            || command.equals(":k")
                            || command.startsWith(":k ")) {
                        showKind(commandArgument(command), session, terminal);
                        continue;
                    }
                    if (command.equals(":list")) {
                        showList(session, terminal);
                        continue;
                    }
                    if (command.equals(":drop") || command.startsWith(":drop ")) {
                        dropSnippet(commandArgument(command), session, terminal);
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
                if (!expression.isEmpty()
                        && !submitInput(expression, session, agents, outputDirectory, standardLibrary, terminal)) {
                    failed = true;
                }
            }
        } finally {
            final var agent = agents.getAndSet(null);
            if (agent != null) agent.close();
        }
        return new Outcome(failed, agentStartupFailed);
    }

    private static ReplAgentClient startAgent(
            final Path outputDirectory, final ReplTerminal terminal, final List<Path> runtimeLibraryRoots) {
        try {
            return ReplAgentClient.start(outputDirectory, runtimeLibraryRoots);
        } catch (final IOException exception) {
            terminal.err("REPL execution is unavailable: " + exception.getMessage()
                    + " Run :reset after fixing the execution-agent startup.");
            return null;
        }
    }

    private static boolean submitInput(
            final String input,
            final ReplSession session,
            final AtomicReference<ReplAgentClient> agents,
            final Path outputDirectory,
            final StandardLibrarySetup standardLibrary,
            final ReplTerminal terminal)
            throws IOException {
        var succeeded = true;
        for (final var segment : TopLevelSnippets.split(input)) {
            final var snippet = segment.strip();
            if (!snippet.isEmpty()) {
                succeeded &= evaluateSubmission(snippet, session, agents, outputDirectory, standardLibrary, terminal);
            }
        }
        return succeeded;
    }

    private static boolean evaluateSubmission(
            final String input,
            final ReplSession session,
            final AtomicReference<ReplAgentClient> agents,
            final Path outputDirectory,
            final StandardLibrarySetup standardLibrary,
            final ReplTerminal terminal)
            throws IOException {
        Zeron.beginReplSubmission();
        Zeron.setSuppressStageWarnings(true);
        final var runDiagnostics = new RunDiagnostics();
        final var submissionId = SUBMISSION_ID.incrementAndGet();
        final var className = "ZeronRepl" + submissionId;
        final var sourcePath = className + ".zn";
        final var firstToken = Scanner.from(input).scanWithDiagnostics().tokens().stream()
                .filter(token -> !token.type().isComment())
                .findFirst()
                .orElseThrow();
        if (firstToken.type() == TokenType.IMPORT) {
            return rememberImports(input, sourcePath, session, outputDirectory, standardLibrary, terminal);
        }
        if (firstToken.type() == TokenType.PACKAGE || firstToken.type() == TokenType.NAMESPACE) {
            terminal.err("The REPL session is one synthetic compilation unit; package and namespace "
                    + "declarations are not supported. Submit the declaration without them.");
            return false;
        }
        if (isAnalysisDeclaration(firstToken.type())) {
            if (!validateScratchReferences(input, session, terminal, false)) return false;
            final var outcome =
                    submitDeclaration(input, session, className, outputDirectory, standardLibrary, terminal);
            if (outcome == DeclarationOutcome.ACCEPTED_TYPE_CHANGE) {
                final var stale = new ArrayList<>(session.invalidateValues());
                stale.addAll(session.invalidateScratches());
                final var agent = agents.get();
                if (agent != null) {
                    try {
                        agent.newGeneration();
                    } catch (final IOException exception) {
                        terminal.err("REPL execution is unavailable after the type change: " + exception.getMessage()
                                + " Run :reset.");
                        agents.set(null);
                        agent.close();
                    }
                }
                if (stale.isEmpty()) {
                    terminal.out("Session: type generation changed.");
                } else {
                    terminal.out("Session: " + String.join(", ", stale) + " now stale after a type generation change.");
                }
            }
            return outcome != DeclarationOutcome.REJECTED;
        }
        final var isDeclaration = firstToken.type() == TokenType.LET;
        if (!validateScratchReferences(input, session, terminal, true)) return false;
        final var executionInput = rewriteScratchReferences(input);
        final var declaredName = isDeclaration ? declarationName(executionInput) : null;
        final var provider = declaredName == null ? null : session.provider(declaredName);
        final var redefinition = provider != null
                && provider.kind == ReplSession.Kind.VALUE
                && session.activeValues().contains(provider);
        final var excluded =
                provider != null && provider.kind != ReplSession.Kind.VALUE ? Set.of(declaredName) : Set.<String>of();
        final var parameters = evaluationParameters(session);
        final var submission = ReplSubmission.build(
                executionInput,
                isDeclaration,
                redefinition,
                declaredName,
                List.of(session.activeImportsExcluding(excluded)),
                List.of(session.activeDeclarationsExcluding(excluded)),
                parameters,
                className,
                submissionId);
        Zeron.rememberSource(submission.sourcePath, submission.source);
        Zeron.rememberSource(submission.userSourcePath, submission.userSource());
        final var functionName = submission.functionName;
        final var parsed = Parser.of(
                        Scanner.from(submission.source, submission.sourcePath).scanWithDiagnostics(), runDiagnostics)
                .parseCompilationUnitWithDiagnostics(submission.sourcePath);
        if (reportStage(parsed.diagnostics(), submission, runDiagnostics, terminal)) return false;

        final var compiler = CompilationService.forCompilationUnits(
                List.of(parsed.compilationUnit()),
                className,
                "",
                standardLibrary.libraries(),
                standardLibrary.bundleStandardLibrarySources(),
                List.of(),
                outputDirectory,
                runDiagnostics);
        final var resolution = compiler.resolveWithDiagnostics();
        if (reportStage(resolution.errors(), submission, runDiagnostics, terminal)) return false;

        final var function = parsed.compilationUnit().declarations().stream()
                .filter(Stmt.Function.class::isInstance)
                .map(Stmt.Function.class::cast)
                .filter(candidate -> candidate.name().lexeme().equals(functionName))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("The generated REPL evaluation function was not found."));
        final Stmt.Var newBinding = isDeclaration ? findVariable(function, declaredName) : null;
        final var resultVariable = isDeclaration ? null : findVariable(function, submission.resultName);
        final TypeDescriptor newBindingType = variableType(newBinding);
        final TypeDescriptor resultType = variableType(resultVariable);
        final var compilation = compiler.compileWithDiagnostics();
        if (reportStage(compilation.diagnostics(), submission, runDiagnostics, terminal)) {
            return false;
        }
        if (!compilation.successful()) return false;
        reportStage(List.of(), submission, runDiagnostics, terminal);
        final var agent = agents.get();
        if (agent == null) {
            terminal.err("Execution is unavailable. Run :reset after fixing execution-agent startup.");
            return false;
        }
        try {
            final var parameterNames =
                    parameters.stream().map(ReplSubmission.Parameter::name).toList();
            final var eligibleResult = !isDeclaration
                    && resultType != null
                    && !(resultType instanceof com.maruseron.zeron.domain.UnitDescriptor);
            final var scratchNumber = session.nextScratchNumber();
            final var scratchName = "_" + scratchNumber;
            final var aliases = eligibleResult
                    ? (session.hasValue("it") ? List.of(scratchName) : List.of(scratchName, "it"))
                    : List.<String>of();
            final var evaluation = agent.evaluate(
                    className,
                    functionName,
                    parameterNames,
                    newBinding == null ? null : declaredName,
                    aliases,
                    terminal::out,
                    terminal::err);
            if (newBinding != null) {
                final var value = session.stageValue(
                        executionInput,
                        declaredName,
                        newBindingType,
                        newBinding.mutability().isReassignable());
                final var commit = session.commitValue(value, resolution);
                if (!commit.stale().isEmpty()) {
                    terminal.out("Session: " + String.join(", ", commit.stale()) + " now stale after redefinition.");
                }
            } else if (evaluation.value() != null) {
                if (eligibleResult) {
                    final var scratch = session.commitScratch(scratchNumber, resultType);
                    terminal.out(scratch.label() + ": "
                            + com.maruseron.zeron.domain.TypeFormatter.format(resultType)
                            + " = " + evaluation.value().render());
                } else if (!(resultType instanceof com.maruseron.zeron.domain.UnitDescriptor)) {
                    terminal.out(evaluation.value().render());
                }
            }
            return true;
        } catch (final ReplAgentClient.AgentException exception) {
            if (exception.interrupted() || exception.lost()) {
                final var stale = new ArrayList<>(session.invalidateValues());
                stale.addAll(session.invalidateScratches());
                terminal.err(exception.getMessage());
                if (!stale.isEmpty()) {
                    terminal.out(
                            "Session: " + String.join(", ", stale) + " now stale after execution-agent state loss.");
                }
                recoverAgent(agents, outputDirectory, standardLibrary.libraryRoots(), terminal);
            } else {
                terminal.err(exception.getMessage());
            }
            return false;
        }
    }

    private static void recoverAgent(
            final AtomicReference<ReplAgentClient> agents,
            final Path outputDirectory,
            final List<Path> runtimeLibraryRoots,
            final ReplTerminal terminal) {
        final var previous = agents.getAndSet(null);
        if (previous != null) previous.close();
        agents.set(startAgent(outputDirectory, terminal, runtimeLibraryRoots));
    }

    private static boolean isAnalysisDeclaration(final TokenType type) {
        return switch (type) {
            case FN,
                    CLASS,
                    CONTRACT,
                    TYPE,
                    EFFECT,
                    EXTERNAL,
                    EXTENSION,
                    PUBLIC,
                    PRIVATE,
                    SEALED,
                    WITNESS,
                    DEFAULT,
                    ANNOTATION,
                    AT -> true;
            default -> false;
        };
    }

    private record DeclarationAnalysis(
            List<Diagnostic> diagnostics,
            boolean successful,
            boolean onlyUnknownSymbols,
            ResolutionResult resolution) {}

    private enum DeclarationOutcome {
        ACCEPTED,
        ACCEPTED_TYPE_CHANGE,
        PENDING,
        REJECTED
    }

    private static DeclarationOutcome submitDeclaration(
            final String input,
            final ReplSession session,
            final String className,
            final Path outputDirectory,
            final StandardLibrarySetup standardLibrary,
            final ReplTerminal terminal)
            throws IOException {
        final var parsed = SubmissionParse.parse(input, "<repl>");
        final var names = parsed.units().stream()
                .flatMap(unit -> unit.declaredNames().stream())
                .distinct()
                .toList();
        if (names.isEmpty()) {
            terminal.err("A declaration submission must declare a name.");
            return DeclarationOutcome.REJECTED;
        }
        final var replacesDeclaration = names.stream()
                .map(session::provider)
                .anyMatch(provider -> provider != null && provider.kind == ReplSession.Kind.DECLARATION);
        final var changesRuntimeTypes = definesType(input) && replacesDeclaration;
        final var candidate = session.stageDeclaration(input, names);
        final var analysis = analyzeDeclarations(
                session.activeImportsExcluding(Set.copyOf(names)),
                session.trialSource(candidate),
                className + "Decl",
                outputDirectory,
                standardLibrary);
        if (analysis.successful()) {
            final var commit = session.commitPending(analysis.resolution());
            if (!commit.stale().isEmpty()) {
                terminal.out("Session: " + String.join(", ", commit.stale()) + " now stale after redefinition.");
            }
            return changesRuntimeTypes ? DeclarationOutcome.ACCEPTED_TYPE_CHANGE : DeclarationOutcome.ACCEPTED;
        }
        if (analysis.onlyUnknownSymbols()) {
            session.keepPending(candidate);
            final var unresolved = unresolvedNames(analysis.diagnostics());
            terminal.out("Snippet " + candidate.label() + " pending: unresolved name(s) "
                    + (unresolved.isEmpty() ? session.pendingNames() : unresolved)
                    + ". It will activate when they are declared.");
            return DeclarationOutcome.PENDING;
        }
        session.reject(candidate);
        final var mapped = new ArrayList<ReplSubmission.MappedDiagnostic>();
        analysis.diagnostics()
                .forEach(diagnostic ->
                        mapped.add(new ReplSubmission.MappedDiagnostic(diagnostic, ReplSubmission.Origin.GENERATED)));
        ReplDiagnostics.print(mapped, warningsMode, terminal.color());
        return DeclarationOutcome.REJECTED;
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

    private static DeclarationAnalysis analyzeDeclarations(
            final String imports,
            final String declarations,
            final String className,
            final Path outputDirectory,
            final StandardLibrarySetup standardLibrary)
            throws IOException {
        final var sourcePath = className + ".zn";
        final var source = imports + declarations + "\nfn zeronReplDeclCheck(): Unit {\n}\n";
        Zeron.rememberSource(sourcePath, source);
        final var runDiagnostics = new RunDiagnostics();
        final var parsed = Parser.of(Scanner.from(source, sourcePath).scanWithDiagnostics(), runDiagnostics)
                .parseCompilationUnitWithDiagnostics(sourcePath);
        if (!parsed.diagnostics().isEmpty()) {
            return analysis(parsed.diagnostics(), false, null);
        }
        final var compiler = CompilationService.forCompilationUnits(
                List.of(parsed.compilationUnit()),
                className,
                "",
                standardLibrary.libraries(),
                standardLibrary.bundleStandardLibrarySources(),
                List.of(),
                outputDirectory,
                runDiagnostics);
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

    private static DeclarationAnalysis analysis(
            final List<Diagnostic> diagnostics, final boolean successful, final ResolutionResult resolution) {
        final var onlyUnknown = !diagnostics.isEmpty()
                && diagnostics.stream()
                        .allMatch(diagnostic -> diagnostic.code().value().equals("ZR2001")
                                || diagnostic.message().startsWith("Unknown symbol"));
        return new DeclarationAnalysis(List.copyOf(diagnostics), successful, onlyUnknown, resolution);
    }

    private static boolean reportStage(
            final List<Diagnostic> errors,
            final ReplSubmission submission,
            final RunDiagnostics runDiagnostics,
            final ReplTerminal terminal) {
        final var mapped = new ArrayList<ReplSubmission.MappedDiagnostic>();
        errors.forEach(diagnostic -> mapped.add(submission.map(diagnostic)));
        runDiagnostics.warnings().forEach(diagnostic -> mapped.add(submission.map(diagnostic)));
        ReplDiagnostics.print(mapped, warningsMode, terminal.color());
        return errors.stream().anyMatch(diagnostic -> diagnostic.severity() == Severity.ERROR);
    }

    static List<String> completions(final String line, final ReplSession session) {
        return completions(line, session, new StandardLibrarySetup(true, List.of(), List.of()));
    }

    private static List<String> completions(
            final String line, final ReplSession session, final StandardLibrarySetup standardLibrary) {
        final var trimmed = line.stripLeading();
        if (trimmed.startsWith(":")) {
            if (trimmed.startsWith(":drop ")) {
                final var prefix = trimmed.substring(":drop ".length()).trim();
                if (prefix.contains(" ")) return List.of();
                final var candidates = new java.util.LinkedHashSet<String>();
                for (final var snippet : session.allSnippets()) {
                    if (snippet.state != ReplSession.State.ACTIVE
                            && snippet.state != ReplSession.State.UNRESOLVED
                            && snippet.state != ReplSession.State.STALE) continue;
                    candidates.add(snippet.label());
                    candidates.add(snippet.groupLabel());
                }
                candidates.addAll(session.activeNames());
                for (final var scratch : session.allScratches()) {
                    if (scratch.state != ReplSession.State.DROPPED) candidates.add(scratch.label());
                }
                return candidates.stream()
                        .filter(candidate -> candidate.startsWith(prefix))
                        .toList();
            }
            if (trimmed.contains(" ")) return List.of();
            final var commands = List.of(
                    ":help",
                    ":quit",
                    ":q",
                    ":type",
                    ":t",
                    ":info",
                    ":i",
                    ":kind",
                    ":k",
                    ":warnings",
                    ":list",
                    ":drop",
                    ":reset");
            return commands.stream()
                    .filter(command -> command.startsWith(trimmed))
                    .toList();
        }
        var end = line.length();
        var start = end;
        while (start > 0) {
            final var character = line.charAt(start - 1);
            if (Character.isLetterOrDigit(character) || character == '_' || character == '$') start--;
            else break;
        }
        final var prefix = line.substring(start, end);
        if (start > 0 && line.charAt(start - 1) == '.') {
            var receiverEnd = start - 1;
            var receiverStart = receiverEnd;
            while (receiverStart > 0) {
                final var character = line.charAt(receiverStart - 1);
                if (Character.isLetterOrDigit(character) || character == '_' || character == '$') {
                    receiverStart--;
                } else {
                    break;
                }
            }
            final var receiver = receiverStart == receiverEnd
                    ? line.substring(0, receiverEnd).strip()
                    : line.substring(receiverStart, receiverEnd);
            return memberCompletions(receiver, prefix, session, standardLibrary);
        }
        final var candidates = new java.util.LinkedHashSet<String>();
        candidates.addAll(session.activeNames());
        for (final var scratch : session.activeScratches()) candidates.add(scratch.label());
        if (!session.hasValue("it") && session.latestScratch() != null) candidates.add("it");
        candidates.addAll(List.of(
                "fn",
                "let",
                "type",
                "class",
                "contract",
                "import",
                "match",
                "if",
                "for",
                "while",
                "return",
                "true",
                "false",
                "null"));
        return candidates.stream()
                .filter(candidate -> candidate.startsWith(prefix))
                .toList();
    }

    private static List<String> memberCompletions(
            final String receiver,
            final String prefix,
            final ReplSession session,
            final StandardLibrarySetup standardLibrary) {
        TypeDescriptor type = null;
        if (receiver.startsWith("$")) {
            try {
                final var scratch = session.scratch(Integer.parseInt(receiver.substring(1)));
                type = scratch == null ? null : scratch.type;
            } catch (final NumberFormatException exception) {
                return List.of();
            }
        } else if (receiver.equals("it") && !session.hasValue("it")) {
            final var scratch = session.latestScratch();
            type = scratch == null ? null : scratch.type;
        } else {
            final var snippet = session.provider(receiver);
            type = snippet == null ? null : snippet.type;
        }
        if (type == null && !receiver.isBlank()) {
            type = expressionType(receiver, session, standardLibrary);
        }
        if (type == null) return List.of();
        final var typeName = nominalTypeName(type);
        if (typeName == null) return List.of();
        final var members = new java.util.LinkedHashSet<String>();
        addTypeMembers(typeName, session, members, new java.util.LinkedHashSet<>());
        return members.stream().filter(member -> member.startsWith(prefix)).toList();
    }

    private static void addTypeMembers(
            final String typeName,
            final ReplSession session,
            final java.util.Set<String> members,
            final java.util.Set<String> visited) {
        if (!visited.add(typeName)) return;
        final var simpleName = typeName.substring(typeName.lastIndexOf('.') + 1);
        final var declarations = new ArrayList<Stmt>();
        for (final var snippet : session.allSnippets()) {
            if (snippet.kind != ReplSession.Kind.DECLARATION) continue;
            if (snippet.state != ReplSession.State.ACTIVE && snippet.state != ReplSession.State.STALE) continue;
            if (snippet.names.stream()
                    .noneMatch(name -> name.equals(typeName)
                            || name.substring(name.lastIndexOf('.') + 1).equals(simpleName))) continue;
            final var parsed = Parser.of(
                            Scanner.from(snippet.source, "<repl-complete>").scanWithDiagnostics())
                    .parseCompilationUnitWithDiagnostics("<repl-complete>");
            parsed.compilationUnit().declarations().stream()
                    .map(Repl::unwrapDeclaration)
                    .forEach(declarations::add);
        }
        for (final var unit : StandardLibrary.bundledUnits()) {
            for (final var declaration : unit.declarations()) {
                final var unwrapped = unwrapDeclaration(declaration);
                if (declarationNamed(unwrapped, simpleName)) declarations.add(unwrapped);
            }
        }
        for (final var declaration : declarations) {
            if (!declarationNamed(declaration, simpleName)) continue;
            addMembers(declaration, members);
            switch (declaration) {
                case Stmt.ClassDecl classDecl ->
                    classDecl
                            .contractUses()
                            .forEach(use -> addTypeMembers(use.name().lexeme(), session, members, visited));
                case Stmt.ContractDecl contract ->
                    contract.requiredContracts()
                            .forEach(use -> addTypeMembers(use.name().lexeme(), session, members, visited));
                default -> {}
            }
        }
    }

    private static TypeDescriptor expressionType(
            final String expression, final ReplSession session, final StandardLibrarySetup standardLibrary) {
        Zeron.beginReplSubmission();
        Zeron.setSuppressStageWarnings(true);
        final var submissionId = SUBMISSION_ID.incrementAndGet();
        final var className = "ZeronReplComplete" + submissionId;
        final var rewritten = rewriteScratchReferences(expression);
        final var submission = ReplSubmission.build(
                rewritten,
                false,
                false,
                null,
                List.of(session.activeImports()),
                List.of(session.activeDeclarations()),
                evaluationParameters(session),
                className,
                submissionId);
        Zeron.rememberSource(submission.sourcePath, submission.source);
        Zeron.rememberSource(submission.userSourcePath, submission.userSource());
        final var parsed = Parser.of(
                        Scanner.from(submission.source, submission.sourcePath).scanWithDiagnostics())
                .parseCompilationUnitWithDiagnostics(submission.sourcePath);
        if (!parsed.diagnostics().isEmpty()) return null;
        final var compiler = CompilationService.forCompilationUnits(
                List.of(parsed.compilationUnit()),
                className,
                "",
                standardLibrary.libraries(),
                standardLibrary.bundleStandardLibrarySources(),
                List.of(),
                Path.of("dist"));
        final var resolution = compiler.resolveWithDiagnostics();
        if (!resolution.errors().isEmpty()) return null;
        final var function = parsed.compilationUnit().declarations().stream()
                .filter(Stmt.Function.class::isInstance)
                .map(Stmt.Function.class::cast)
                .filter(candidate -> candidate.name().lexeme().equals(submission.functionName))
                .findFirst()
                .orElse(null);
        return function == null ? null : variableType(findVariable(function, submission.resultName));
    }

    private static void addMembers(final Stmt declaration, final java.util.Set<String> members) {
        switch (unwrapDeclaration(declaration)) {
            case Stmt.ClassDecl classDecl -> {
                classDecl.fields().forEach(field -> members.add(field.name().lexeme()));
                classDecl
                        .properties()
                        .forEach(property -> members.add(property.name().lexeme()));
                classDecl.methods().forEach(method -> members.add(method.name().lexeme()));
                classDecl
                        .staticFunctions()
                        .forEach(method -> members.add(method.name().lexeme()));
            }
            case Stmt.ProductDecl product ->
                product.components()
                        .forEach(component -> members.add(component.name().lexeme()));
            case Stmt.ContractDecl contract -> {
                contract.methods().forEach(method -> members.add(method.name().lexeme()));
                contract.properties()
                        .forEach(property -> members.add(property.name().lexeme()));
            }
            case Stmt.SumDecl sum ->
                sum.cases().forEach(sumCase -> members.add(sumCase.name().lexeme()));
            default -> {}
        }
    }

    private static boolean declarationNamed(final Stmt declaration, final String name) {
        return switch (unwrapDeclaration(declaration)) {
            case Stmt.ClassDecl value -> matchesTypeName(value.name().lexeme(), name);
            case Stmt.ContractDecl value -> matchesTypeName(value.name().lexeme(), name);
            case Stmt.ProductDecl value -> matchesTypeName(value.name().lexeme(), name);
            case Stmt.SumDecl value -> matchesTypeName(value.name().lexeme(), name);
            case Stmt.NewtypeDecl value -> matchesTypeName(value.name().lexeme(), name);
            default -> false;
        };
    }

    private static boolean matchesTypeName(final String declaredName, final String requestedName) {
        return declaredName.equals(requestedName)
                || declaredName.substring(declaredName.lastIndexOf('.') + 1).equals(requestedName);
    }

    private static Stmt unwrapDeclaration(final Stmt declaration) {
        return declaration instanceof Stmt.AnnotatedDeclaration annotated
                ? unwrapDeclaration(annotated.declaration())
                : declaration;
    }

    private static String nominalTypeName(final TypeDescriptor type) {
        return switch (type) {
            case com.maruseron.zeron.domain.NominalDescriptor nominal -> nominal.name();
            case com.maruseron.zeron.domain.GenericDescriptor generic ->
                generic.baseType().name();
            case com.maruseron.zeron.domain.AppliedConstructorDescriptor applied ->
                applied.constructor().name();
            case com.maruseron.zeron.domain.NullableDescriptor nullable -> nominalTypeName(nullable.baseType());
            case com.maruseron.zeron.domain.ReferenceDescriptor reference -> nominalTypeName(reference.baseType());
            default -> null;
        };
    }

    private static String commandArgument(final String command) {
        final var space = command.indexOf(' ');
        return space < 0 ? "" : command.substring(space + 1).strip();
    }

    private static void showType(
            final String argument,
            final ReplSession session,
            final Path outputDirectory,
            final StandardLibrarySetup standardLibrary,
            final ReplTerminal terminal)
            throws IOException {
        if (argument.isEmpty()) {
            terminal.err("Usage: :type <expression>");
            return;
        }
        if (!validateScratchReferences(argument, session, terminal, true)) return;
        Zeron.beginReplSubmission();
        Zeron.setSuppressStageWarnings(true);
        final var runDiagnostics = new RunDiagnostics();
        final var submissionId = SUBMISSION_ID.incrementAndGet();
        final var className = "ZeronReplType" + submissionId;
        final var expression = rewriteScratchReferences(argument);
        final var submission = ReplSubmission.build(
                expression,
                false,
                false,
                null,
                List.of(session.activeImports()),
                List.of(session.activeDeclarations()),
                evaluationParameters(session),
                className,
                submissionId);
        Zeron.rememberSource(submission.sourcePath, submission.source);
        Zeron.rememberSource(submission.userSourcePath, submission.userSource());
        final var parsed = Parser.of(
                        Scanner.from(submission.source, submission.sourcePath).scanWithDiagnostics(), runDiagnostics)
                .parseCompilationUnitWithDiagnostics(submission.sourcePath);
        if (reportStage(parsed.diagnostics(), submission, runDiagnostics, terminal)) return;
        final var compiler = CompilationService.forCompilationUnits(
                List.of(parsed.compilationUnit()),
                className,
                "",
                standardLibrary.libraries(),
                standardLibrary.bundleStandardLibrarySources(),
                List.of(),
                outputDirectory,
                runDiagnostics);
        final var resolution = compiler.resolveWithDiagnostics();
        if (reportStage(resolution.errors(), submission, runDiagnostics, terminal)) return;
        final var function = parsed.compilationUnit().declarations().stream()
                .filter(Stmt.Function.class::isInstance)
                .map(Stmt.Function.class::cast)
                .filter(candidate -> candidate.name().lexeme().equals(submission.functionName))
                .findFirst()
                .orElseThrow();
        final var resultType = variableType(findVariable(function, submission.resultName));
        terminal.out("Type: " + com.maruseron.zeron.domain.TypeFormatter.format(resultType));
    }

    private static void showInfo(final String name, final ReplSession session, final ReplTerminal terminal) {
        if (name.isEmpty()) {
            terminal.err("Usage: :info <name>");
            return;
        }
        if (name.startsWith("$")) {
            final int number;
            try {
                number = Integer.parseInt(name.substring(1));
            } catch (final NumberFormatException exception) {
                terminal.err("Unknown name: " + name);
                return;
            }
            final var scratch = session.scratch(number);
            if (scratch == null) {
                terminal.err("Unknown name: " + name);
                return;
            }
            terminal.out("kind: scratch\norigin: " + scratch.label()
                    + "\nstate: " + scratch.state.name().toLowerCase(java.util.Locale.ROOT)
                    + "\ntype: " + com.maruseron.zeron.domain.TypeFormatter.format(scratch.type));
            return;
        }
        final var snippet = session.provider(name);
        if (snippet == null) {
            terminal.err("Unknown name: " + name);
            return;
        }
        terminal.out("kind: " + snippet.kind.name().toLowerCase(java.util.Locale.ROOT)
                + "\nname: " + String.join(", ", snippet.names)
                + "\norigin: " + snippet.label()
                + "\nstate: " + snippet.state.name().toLowerCase(java.util.Locale.ROOT));
        if (snippet.kind == ReplSession.Kind.VALUE) {
            terminal.out("type: " + com.maruseron.zeron.domain.TypeFormatter.format(snippet.type) + "\nmutable: "
                    + snippet.mutable);
        } else {
            terminal.out("signature:\n" + snippet.source);
        }
    }

    private static void showKind(final String argument, final ReplSession session, final ReplTerminal terminal) {
        final var typeName = argument.contains("<")
                ? argument.substring(0, argument.indexOf('<')).strip()
                : argument.strip();
        if (typeName.isEmpty()) {
            terminal.err("Usage: :kind <type constructor>");
            return;
        }
        final var snippet = session.provider(typeName);
        java.util.List<com.maruseron.zeron.domain.TypeParameterDescriptor> parameters = null;
        if (snippet != null && snippet.kind == ReplSession.Kind.DECLARATION) {
            final var parsed = Parser.of(
                            Scanner.from(snippet.source, "<repl-kind>").scanWithDiagnostics())
                    .parseCompilationUnitWithDiagnostics("<repl-kind>");
            parameters = parsed.compilationUnit().declarations().stream()
                    .map(Repl::typeParametersOf)
                    .filter(java.util.Objects::nonNull)
                    .findFirst()
                    .orElse(null);
        }
        if (parameters == null) {
            final var simpleName = typeName.substring(typeName.lastIndexOf('.') + 1);
            for (final var unit : StandardLibrary.bundledUnits()) {
                for (final var declaration : unit.declarations()) {
                    if (!declarationNamed(declaration, simpleName)) continue;
                    parameters = typeParametersOf(declaration);
                    if (parameters != null) break;
                }
                if (parameters != null) break;
            }
        }
        if (parameters == null) {
            terminal.err("Unknown type constructor: " + typeName);
            return;
        }
        final var kind = new StringBuilder();
        for (final var parameter : parameters) {
            if (!kind.isEmpty()) kind.append(" -> ");
            kind.append(parameter.isHigherKinded() ? "(Type -> Type)" : "Type");
        }
        if (!kind.isEmpty()) kind.append(" -> ");
        kind.append("Type");
        terminal.out(typeName + ": " + kind);
    }

    private static java.util.List<com.maruseron.zeron.domain.TypeParameterDescriptor> typeParametersOf(
            final Stmt declaration) {
        return switch (declaration) {
            case Stmt.ClassDecl value -> value.typeParameters();
            case Stmt.ContractDecl value -> value.typeParameters();
            case Stmt.ProductDecl value -> value.typeParameters();
            case Stmt.SumDecl value -> value.typeParameters();
            case Stmt.NewtypeDecl value -> value.typeParameters();
            default -> null;
        };
    }

    private static void showList(final ReplSession session, final ReplTerminal terminal) {
        for (final var snippet : session.allSnippets()) {
            terminal.out(snippet.label() + "  "
                    + snippet.groupLabel() + "  "
                    + snippet.state.name().toLowerCase(java.util.Locale.ROOT) + "  "
                    + snippet.kind.name().toLowerCase(java.util.Locale.ROOT) + "  "
                    + String.join(",", snippet.names) + "  "
                    + preview(snippet.source)
                    + (snippet.dependencies.isEmpty() ? "" : "  deps: " + String.join(",", snippet.dependencies)));
        }
        for (final var scratch : session.allScratches()) {
            terminal.out(scratch.label() + "  "
                    + scratch.state.name().toLowerCase(java.util.Locale.ROOT)
                    + "  scratch  " + com.maruseron.zeron.domain.TypeFormatter.format(scratch.type));
        }
    }

    private static String preview(final String source) {
        final var preview = source.replace('\n', ' ').strip();
        return preview.length() <= 60 ? preview : preview.substring(0, 57) + "...";
    }

    private static void dropSnippet(final String reference, final ReplSession session, final ReplTerminal terminal) {
        if (reference.isEmpty()) {
            terminal.err("Usage: :drop <snippet|group|name|$n>");
            return;
        }
        final var result = session.drop(reference);
        if (result.error() != null) {
            terminal.err(result.error());
            return;
        }
        terminal.out("Dropped " + result.label() + ".");
        if (!result.stale().isEmpty()) {
            terminal.out("Session: " + String.join(", ", result.stale()) + " now unresolved after the drop.");
        }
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
                terminal.err("Unknown warnings mode: " + argument + " (expected user, all, summary, or off)");
                yield warningsMode;
            }
        };
    }

    private static boolean rememberImports(
            final String input,
            final String sourcePath,
            final ReplSession session,
            final Path outputDirectory,
            final StandardLibrarySetup standardLibrary,
            final ReplTerminal terminal)
            throws IOException {
        Zeron.rememberSource(sourcePath, input);
        final var parsed = Parser.of(Scanner.from(input, sourcePath).scanWithDiagnostics())
                .parseCompilationUnitWithDiagnostics(sourcePath);
        Zeron.reportParseDiagnostics(parsed.diagnostics());
        if (Zeron.hadError) return false;
        if (!parsed.compilationUnit().declarations().isEmpty()
                || parsed.compilationUnit().imports().isEmpty()) {
            terminal.err("An import submission may contain only import declarations.");
            return false;
        }
        final var resolution = CompilationService.forCompilationUnits(
                        List.of(parsed.compilationUnit()),
                        sourcePath.replaceFirst("\\.zn$", ""),
                        "",
                        standardLibrary.libraries(),
                        standardLibrary.bundleStandardLibrarySources(),
                        List.of())
                .resolveWithDiagnostics();
        resolution.errors().forEach(Zeron::reportResolutionDiagnostic);
        if (!resolution.errors().isEmpty()) return false;

        final var sources = TopLevelSnippets.split(input).stream()
                .map(String::strip)
                .filter(source -> !source.isEmpty())
                .toList();
        final var declarations = parsed.compilationUnit().imports();
        for (var index = 0; index < declarations.size() && index < sources.size(); index++) {
            final var source = sources.get(index);
            if (session.hasImport(source)) continue;
            final var candidate =
                    session.stageImport(source, declarations.get(index).localName());
            final var commit = session.commitImport(candidate);
            if (!commit.stale().isEmpty()) {
                terminal.out("Session: " + String.join(", ", commit.stale()) + " now stale after import replacement.");
            }
        }
        retryPendingDeclarations(
                session, sourcePath.replaceFirst("\\.zn$", "") + "Decl", outputDirectory, standardLibrary, terminal);
        return true;
    }

    private static void retryPendingDeclarations(
            final ReplSession session,
            final String className,
            final Path outputDirectory,
            final StandardLibrarySetup standardLibrary,
            final ReplTerminal terminal)
            throws IOException {
        if (!session.hasPendingDeclarations()) return;
        final var analysis = analyzeDeclarations(
                session.activeImports(), session.pendingTrialSource(), className, outputDirectory, standardLibrary);
        if (!analysis.successful()) return;
        final var commit = session.commitPending(analysis.resolution());
        if (!commit.stale().isEmpty()) {
            terminal.out("Session: " + String.join(", ", commit.stale()) + " now stale after activation.");
        }
    }

    private static List<ReplSubmission.Parameter> evaluationParameters(final ReplSession session) {
        final var parameters = new ArrayList<ReplSubmission.Parameter>();
        for (final var value : session.activeValues()) {
            parameters.add(new ReplSubmission.Parameter(value.names.getFirst(), value.type, value.mutable));
        }
        for (final var scratch : session.activeScratches()) {
            parameters.add(new ReplSubmission.Parameter(scratch.parameterName(), scratch.type, false));
        }
        if (!session.hasValue("it")) {
            final var latest = session.latestScratch();
            if (latest != null) {
                parameters.add(new ReplSubmission.Parameter("it", latest.type, false));
            }
        }
        return parameters;
    }

    /// Rewrites `$n` to a legal identifier of the same length so generated source and diagnostic
    /// columns keep their original positions. Strings and comments are left untouched.
    private static String rewriteScratchReferences(final String input) {
        final var output = new StringBuilder(input);
        var state = 0;
        for (var index = 0; index < output.length(); index++) {
            final var character = output.charAt(index);
            if (state == 0) {
                if (character == '"') state = 1;
                else if (character == '\'') state = 2;
                else if (character == '/' && index + 1 < output.length() && output.charAt(index + 1) == '/') state = 3;
                else if (character == '/' && index + 1 < output.length() && output.charAt(index + 1) == '*') state = 4;
                else if (character == '$'
                        && index + 1 < output.length()
                        && Character.isDigit(output.charAt(index + 1))) {
                    output.setCharAt(index, '_');
                }
            } else if (state == 1 || state == 2) {
                if (character == '\\') index++;
                else if (state == 1 && character == '"') state = 0;
                else if (state == 2 && character == '\'') state = 0;
            } else if (state == 3) {
                if (character == '\n') state = 0;
            } else if (state == 4
                    && character == '*'
                    && index + 1 < output.length()
                    && output.charAt(index + 1) == '/') {
                state = 0;
                index++;
            }
        }
        return output.toString();
    }

    private record ScratchReference(int start, int end, String numberText) {}

    private record SourceRange(int start, int end) {}

    private static boolean validateScratchReferences(
            final String input, final ReplSession session, final ReplTerminal terminal, final boolean allowTopLevel) {
        final var references = scratchReferences(input);
        if (references.isEmpty()) return true;
        if (!allowTopLevel) {
            terminal.err("Scratch references are only allowed in immediately evaluated top-level "
                    + "expressions, let initializers, and :type arguments.");
            return false;
        }
        final var nestedBodies = nestedBodies(input);
        if (references.stream()
                .anyMatch(reference -> nestedBodies.stream()
                        .anyMatch(body -> reference.start() >= body.start() && reference.start() < body.end()))) {
            terminal.err("Scratch references are not allowed inside nested function, lambda, "
                    + "class-member, or contract-member bodies.");
            return false;
        }
        for (final var reference : references) {
            final int number;
            try {
                number = Integer.parseInt(reference.numberText());
            } catch (final NumberFormatException exception) {
                terminal.err("Invalid scratch reference: " + input.substring(reference.start(), reference.end()));
                return false;
            }
            final var scratch = session.scratch(number);
            if (scratch == null || scratch.state != ReplSession.State.ACTIVE) {
                terminal.err("Unknown or stale scratch reference: $" + number);
                return false;
            }
        }
        return true;
    }

    private static List<ScratchReference> scratchReferences(final String input) {
        final var references = new ArrayList<ScratchReference>();
        var state = 0;
        for (var index = 0; index < input.length(); index++) {
            final var character = input.charAt(index);
            if (state == 0) {
                if (character == '"') state = 1;
                else if (character == '\'') state = 2;
                else if (character == '/' && index + 1 < input.length() && input.charAt(index + 1) == '/') state = 3;
                else if (character == '/' && index + 1 < input.length() && input.charAt(index + 1) == '*') state = 4;
                else if (character == '$' && index + 1 < input.length() && Character.isDigit(input.charAt(index + 1))) {
                    var end = index + 1;
                    while (end < input.length() && Character.isDigit(input.charAt(end))) end++;
                    references.add(new ScratchReference(index, end, input.substring(index + 1, end)));
                    index = end - 1;
                }
            } else if (state == 1 || state == 2) {
                if (character == '\\') index++;
                else if (state == 1 && character == '"') state = 0;
                else if (state == 2 && character == '\'') state = 0;
            } else if (state == 3) {
                if (character == '\n') state = 0;
            } else if (state == 4 && character == '*' && index + 1 < input.length() && input.charAt(index + 1) == '/') {
                state = 0;
                index++;
            }
        }
        return List.copyOf(references);
    }

    private static List<SourceRange> nestedBodies(final String input) {
        final var tokens = Scanner.from(input).scanWithDiagnostics().tokens();
        final var depths = delimiterDepths(tokens);
        final var isLetDeclaration = tokens.stream()
                .filter(token -> token.type() != TokenType.EOF && !token.type().isComment())
                .findFirst()
                .map(token -> token.type() == TokenType.LET)
                .orElse(false);
        final var initializerOffset = isLetDeclaration ? topLevelInitializerOffset(tokens, depths) : -1;
        final var bodies = new ArrayList<SourceRange>();
        for (var index = 0; index < tokens.size(); index++) {
            final var arrow = tokens.get(index);
            if (arrow.type() != TokenType.ARROW
                    || initializerOffset >= 0 && arrow.span().start().offset() < initializerOffset) continue;
            final var next = nextSignificantToken(tokens, index + 1);
            if (next < 0) continue;
            final var depth = depths[index];
            final var bodyStart = arrow.span().end().offset();
            if (tokens.get(next).type() == TokenType.LEFT_BRACE) {
                final var close = matchingBrace(tokens, next);
                if (close >= 0) {
                    bodies.add(new SourceRange(
                            bodyStart, tokens.get(close).span().end().offset()));
                }
                continue;
            }
            bodies.add(expressionBodyRange(input, tokens, depths, next, depth, bodyStart));
        }
        for (var index = 0; index < tokens.size(); index++) {
            final var token = tokens.get(index);
            if (token.type() == TokenType.FN) {
                final var depth = depths[index];
                for (var bodyToken = index + 1; bodyToken < tokens.size(); bodyToken++) {
                    final var candidate = tokens.get(bodyToken);
                    if (depths[bodyToken] != depth) continue;
                    if (candidate.type() == TokenType.LEFT_BRACE) {
                        final var close = matchingBrace(tokens, bodyToken);
                        if (close >= 0) {
                            bodies.add(new SourceRange(
                                    candidate.span().start().offset(),
                                    tokens.get(close).span().end().offset()));
                        }
                        break;
                    }
                    if (candidate.type() == TokenType.EQUAL) {
                        final var start = candidate.span().end().offset();
                        bodies.add(expressionBodyRange(input, tokens, depths, bodyToken + 1, depth, start));
                        break;
                    }
                    if (candidate.type() == TokenType.SEMICOLON) break;
                }
            } else if (token.type() == TokenType.OBJECT) {
                final var depth = depths[index];
                for (var bodyToken = index + 1; bodyToken < tokens.size(); bodyToken++) {
                    if (tokens.get(bodyToken).type() != TokenType.LEFT_BRACE || depths[bodyToken] != depth) continue;
                    final var close = matchingBrace(tokens, bodyToken);
                    if (close >= 0) {
                        bodies.add(new SourceRange(
                                tokens.get(bodyToken).span().start().offset(),
                                tokens.get(close).span().end().offset()));
                    }
                    break;
                }
            }
        }
        return bodies;
    }

    private static SourceRange expressionBodyRange(
            final String input,
            final List<com.maruseron.zeron.scan.Token> tokens,
            final int[] depths,
            final int startToken,
            final int depth,
            final int startOffset) {
        var end = input.length();
        for (var bodyToken = startToken; bodyToken < tokens.size(); bodyToken++) {
            final var token = tokens.get(bodyToken);
            if ((token.type() == TokenType.COMMA
                            || token.type() == TokenType.SEMICOLON
                            || isClosingDelimiter(token.type()))
                    && depths[bodyToken] == depth) {
                end = token.span().start().offset();
                break;
            }
        }
        return new SourceRange(startOffset, end);
    }

    private static int topLevelInitializerOffset(
            final List<com.maruseron.zeron.scan.Token> tokens, final int[] depths) {
        for (var index = 0; index < tokens.size(); index++) {
            final var token = tokens.get(index);
            if (depths[index] == 0 && token.type() == TokenType.EQUAL) {
                return token.span().end().offset();
            }
        }
        return -1;
    }

    private static int[] delimiterDepths(final List<com.maruseron.zeron.scan.Token> tokens) {
        final var depths = new int[tokens.size()];
        var depth = 0;
        for (var index = 0; index < tokens.size(); index++) {
            depths[index] = depth;
            switch (tokens.get(index).type()) {
                case LEFT_PAREN, LEFT_BRACE, LEFT_BRACKET -> depth++;
                case RIGHT_PAREN, RIGHT_BRACE, RIGHT_BRACKET -> depth = Math.max(0, depth - 1);
                default -> {}
            }
        }
        return depths;
    }

    private static int nextSignificantToken(final List<com.maruseron.zeron.scan.Token> tokens, final int start) {
        for (var index = start; index < tokens.size(); index++) {
            final var type = tokens.get(index).type();
            if (type != TokenType.EOF && !type.isComment()) return index;
        }
        return -1;
    }

    private static int matchingBrace(final List<com.maruseron.zeron.scan.Token> tokens, final int openIndex) {
        var depth = 0;
        for (var index = openIndex; index < tokens.size(); index++) {
            if (tokens.get(index).type() == TokenType.LEFT_BRACE) depth++;
            else if (tokens.get(index).type() == TokenType.RIGHT_BRACE && --depth == 0) return index;
        }
        return -1;
    }

    private static boolean isClosingDelimiter(final TokenType type) {
        return type == TokenType.RIGHT_PAREN || type == TokenType.RIGHT_BRACE || type == TokenType.RIGHT_BRACKET;
    }

    private static Stmt.Var findVariable(final Stmt.Function function, final String name) {
        if (name == null) return null;
        return function.body().stream()
                .filter(Stmt.Var.class::isInstance)
                .map(Stmt.Var.class::cast)
                .filter(variable -> variable.name().lexeme().equals(name))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Parsed REPL variable was not found: " + name));
    }

    private static TypeDescriptor variableType(final Stmt.Var variable) {
        if (variable == null) return null;
        return variable.type() instanceof com.maruseron.zeron.domain.InferDescriptor
                ? variable.initializer().getType()
                : variable.type();
    }

    private static String declarationName(final String input) {
        final var tokens = Scanner.from(input).scanWithDiagnostics().tokens().stream()
                .filter(token -> !token.type().isComment())
                .toList();
        var tokenIndex = 1;
        if (tokens.get(tokenIndex).type() == TokenType.MUT) tokenIndex++;
        return tokens.get(tokenIndex).type() == TokenType.IDENTIFIER
                ? tokens.get(tokenIndex).lexeme()
                : null;
    }

    private record Block(int line, List<String> lines) {}

    /// Parses the `--script` transcript format. `>` starts a submission, `...` continues one, `#`
    /// is a comment, and other lines are expected output that only the test harness compares.
    private record Transcript(List<String> lines, String error) {
        static Transcript parse(final List<String> source) {
            final var blocks = new ArrayList<Block>();
            for (var index = 0; index < source.size(); index++) {
                final var line = source.get(index);
                if (line.startsWith(">")) {
                    blocks.add(new Block(index + 1, new ArrayList<>()));
                    blocks.getLast().lines().add(stripMarker(line, ">"));
                } else if (line.startsWith("...")) {
                    if (blocks.isEmpty()) {
                        return new Transcript(
                                List.of(), "line " + (index + 1) + ": continuation line has no preceding '>' input.");
                    }
                    blocks.getLast().lines().add(stripMarker(line, "..."));
                }
            }
            final var lines = new ArrayList<String>();
            for (final var block : blocks) {
                final var text = String.join("\n", block.lines());
                final var input = text.strip();
                if (input.isEmpty()) continue;
                if (!input.startsWith(":")
                        && SubmissionParse.parse(text, "<repl-script>").completeness()
                                == SubmissionCompleteness.INCOMPLETE) {
                    return new Transcript(
                            List.of(),
                            "line " + block.line() + ": incomplete input at the end of a transcript submission.");
                }
                lines.addAll(block.lines());
            }
            return new Transcript(List.copyOf(lines), null);
        }

        private static String stripMarker(final String line, final String marker) {
            final var rest = line.substring(marker.length());
            return rest.startsWith(" ") ? rest.substring(1) : rest;
        }
    }
}
