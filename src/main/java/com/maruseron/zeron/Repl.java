package com.maruseron.zeron;

import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.ast.SubmissionCompleteness;
import com.maruseron.zeron.ast.SubmissionParse;
import com.maruseron.zeron.compile.CompilationService;
import com.maruseron.zeron.diagnostic.Diagnostic;
import com.maruseron.zeron.diagnostic.Severity;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.scan.Scanner;
import com.maruseron.zeron.scan.TokenType;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;


final class Repl {
    private static final AtomicInteger SUBMISSION_ID = new AtomicInteger();
    private static ReplDiagnostics.Mode warningsMode = ReplDiagnostics.Mode.USER;

    private record Binding(String name, TypeDescriptor type, boolean mutable, Object value) {}

    private Repl() {}

    static void runPrompt() throws IOException {
        warningsMode = ReplDiagnostics.Mode.USER;
        final var outputDirectory = Paths.get("dist");
        Files.createDirectories(outputDirectory);
        final var outputUrl = outputDirectory.toAbsolutePath().normalize().toUri().toURL();
        final var bindings = new LinkedHashMap<String, Binding>();
        final var imports = new ArrayList<String>();
        try (final var terminal = ReplTerminal.open();
             final var classLoader = new URLClassLoader(new java.net.URL[]{outputUrl},
                     Zeron.class.getClassLoader())) {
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
                        terminal.out("Enter an expression to evaluate. Use :quit to exit and :help for help. "
                                + "Use :warnings [user|all|summary|off] to control warning output.");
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
                    evaluateSubmission(expression, imports, bindings, classLoader, outputDirectory,
                            terminal);
                }
            }
        }
    }

    private static void evaluateSubmission(final String input,
                                           final List<String> imports,
                                           final LinkedHashMap<String, Binding> bindings,
                                           final URLClassLoader classLoader,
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
            rememberImports(input, sourcePath, imports, terminal);
            return;
        }
        final var isDeclaration = firstToken.type() == TokenType.LET;
        final var declaredName = isDeclaration ? declarationName(input) : null;
        if (declaredName != null && bindings.containsKey(declaredName)) {
            terminal.err("REPL binding '" + declaredName + "' is already declared.");
            return;
        }
        final var parameters = bindings.values().stream()
                .map(binding -> new ReplSubmission.Parameter(
                        binding.name(), binding.type(), binding.mutable()))
                .toList();
        final var submission = ReplSubmission.build(input, isDeclaration, declaredName,
                imports, parameters, className, submissionId);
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
            final var function = (Stmt.Function) parsed.compilationUnit().declarations().getFirst();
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
        try {
            final var arguments = bindings.values().stream().map(Binding::value).toArray();
            final var result = Class.forName(className, true, classLoader)
                    .getMethod(functionName, parameterClasses(bindings.values(), classLoader))
                    .invoke(null, arguments);
            if (!(result instanceof Object[] values) || values.length != bindings.size() + 1
                    + (newBinding == null ? 0 : 1)) {
                throw new IOException("REPL generated an invalid binding state result.");
            }
            var index = 1;
            for (final var binding : List.copyOf(bindings.values())) {
                bindings.put(binding.name(), new Binding(binding.name(), binding.type(),
                        binding.mutable(), values[index++]));
            }
            if (newBinding != null) {
                final var binding = new Binding(declaredName, newBindingType,
                        newBinding.mutability().isReassignable(), values[index]);
                bindings.put(declaredName, binding);
            } else {
                terminal.out(String.valueOf(values[0]));
            }
        } catch (final InvocationTargetException exception) {
            final var cause = exception.getCause();
            terminal.err("REPL evaluation failed: "
                    + (cause == null ? exception.getMessage() : cause.toString()));
        } catch (final ReflectiveOperationException exception) {
            throw new IOException("Could not invoke the compiled REPL expression.", exception);
        }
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
                                        final List<String> imports,
                                        final ReplTerminal terminal) {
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
        if (!imports.contains(input.strip())) imports.add(input.strip());
    }

    private static Class<?>[] parameterClasses(final java.util.Collection<Binding> bindings,
                                               final ClassLoader classLoader) throws IOException {
        final var parameterTypes = new ArrayList<Class<?>>();
        try {
            for (final var binding : bindings) {
                parameterTypes.add(classForDescriptor(binding.type(), classLoader));
            }
        } catch (final ClassNotFoundException exception) {
            throw new IOException("Could not resolve a persistent REPL binding type.", exception);
        }
        return parameterTypes.toArray(Class<?>[]::new);
    }

    private static Class<?> classForDescriptor(final TypeDescriptor type,
                                               final ClassLoader classLoader) throws ClassNotFoundException {
        final var descriptor = TypeDescriptor.toJavaClassDesc(type).descriptorString();
        return switch (descriptor) {
            case "I" -> int.class;
            case "D" -> double.class;
            case "Z" -> boolean.class;
            default -> Class.forName(descriptor.startsWith("L")
                    ? descriptor.substring(1, descriptor.length() - 1).replace('/', '.')
                    : descriptor.replace('/', '.'), false, classLoader);
        };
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
