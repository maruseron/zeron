package com.maruseron.zeron.project;

import com.maruseron.zeron.diagnostic.Diagnostic;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.diagnostic.Severity;
import com.maruseron.zeron.diagnostic.SourcePosition;
import com.maruseron.zeron.diagnostic.SourceSpan;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.TreeSet;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

/// Compiles project-local Java source roots with the in-process JDK compiler and derives the
/// effective Java classpath that project builds, tests, and runtime launches consume.
public final class ProjectJavaCompiler {
    private static final String GENERATED_DIRECTORY = "java";

    private ProjectJavaCompiler() {}

    /// Run-specific callbacks for compiler diagnostics and source-line registration.
    public interface Host {
        /// Reports a Java compilation diagnostic to the current compilation run.
        void reportCompilationDiagnostic(Diagnostic diagnostic);

        /// Registers source text so the run's renderer can show the diagnostic context.
        void rememberSource(String sourcePath, String source);
    }

    public static Path generatedClassDirectory(final Path targetOutputDirectory) {
        return targetOutputDirectory
                .resolve(GENERATED_DIRECTORY)
                .toAbsolutePath()
                .normalize();
    }

    public static List<Path> effectiveJavaClassPath(
            final Path targetOutputDirectory, final List<Path> configuredRoots) {
        final var entries = new ArrayList<Path>();
        final var generated = generatedClassDirectory(targetOutputDirectory);
        if (Files.isDirectory(generated)) entries.add(generated);
        for (final var root : configuredRoots) {
            entries.add(root.toAbsolutePath().normalize());
        }
        return List.copyOf(entries);
    }

    /// Compiles every `.java` file under the configured roots into the target's generated Java
    /// directory. Returns true for an empty configuration or a no-op root, and false after
    /// reporting Java compiler errors.
    public static boolean compile(
            final List<Path> sourceRoots,
            final List<Path> configuredClassPathRoots,
            final Path targetOutputDirectory,
            final Host host)
            throws IOException {
        Objects.requireNonNull(host, "host");
        if (sourceRoots.isEmpty()) return true;
        final var sources = discoverSources(sourceRoots);
        if (sources.isEmpty()) return true;
        final var generatedDirectory = generatedClassDirectory(targetOutputDirectory);
        Files.createDirectories(generatedDirectory);
        final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            host.reportCompilationDiagnostic(new Diagnostic(
                    DiagnosticCatalog.JAVA_COMPILATION_ERROR.code(),
                    Severity.ERROR,
                    "Java source compilation failed: the running JDK does not provide a Java compiler.",
                    SourceSpan.line(null, 1),
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of()));
            return false;
        }
        final var diagnostics = new DiagnosticCollector<JavaFileObject>();
        boolean succeeded;
        try (final StandardJavaFileManager fileManager =
                compiler.getStandardFileManager(diagnostics, Locale.ROOT, StandardCharsets.UTF_8)) {
            final var options = new ArrayList<String>();
            options.add("-d");
            options.add(generatedDirectory.toString());
            options.add("-proc:none");
            final var classPath = new ArrayList<Path>();
            for (final var root : configuredClassPathRoots) {
                classPath.add(root.toAbsolutePath().normalize());
            }
            final var normalizedSources = sources.stream()
                    .map(source -> source.toAbsolutePath().normalize())
                    .toList();
            options.add("-classpath");
            options.add(classPath.isEmpty() ? generatedDirectory.toString() : joinPaths(classPath));
            final var units = fileManager.getJavaFileObjectsFromPaths(normalizedSources);
            try {
                final var task = compiler.getTask(null, fileManager, diagnostics, options, null, units);
                succeeded = Boolean.TRUE.equals(task.call());
            } catch (final RuntimeException exception) {
                host.reportCompilationDiagnostic(new Diagnostic(
                        DiagnosticCatalog.JAVA_COMPILATION_ERROR.code(),
                        Severity.ERROR,
                        "Java source compilation failed: " + messageOf(exception),
                        SourceSpan.line(null, 1),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of()));
                return false;
            }
        }
        var reportedError = false;
        for (final var diagnostic : diagnostics.getDiagnostics()) {
            if (diagnostic.getKind() != javax.tools.Diagnostic.Kind.ERROR) continue;
            reportedError = true;
            reportJavaError(diagnostic, host);
        }
        if (!succeeded && !reportedError) {
            host.reportCompilationDiagnostic(new Diagnostic(
                    DiagnosticCatalog.JAVA_COMPILATION_ERROR.code(),
                    Severity.ERROR,
                    "Java source compilation failed.",
                    SourceSpan.line(null, 1),
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of()));
            return false;
        }
        return succeeded && !reportedError;
    }

    private static List<Path> discoverSources(final List<Path> roots) throws IOException {
        final var sources =
                new TreeSet<Path>(Comparator.comparing(path -> path.toString().replace('\\', '/')));
        for (final var root : roots) {
            try (final var paths = Files.walk(root)) {
                paths.filter(Files::isRegularFile)
                        .filter(path -> path.getFileName().toString().endsWith(".java"))
                        .map(path -> path.toAbsolutePath().normalize())
                        .forEach(sources::add);
            }
        }
        return List.copyOf(sources);
    }

    private static void reportJavaError(
            final javax.tools.Diagnostic<? extends JavaFileObject> diagnostic, final Host host) {
        final var sourcePath = sourcePath(diagnostic.getSource());
        final var source = sourcePath == null ? null : readSource(sourcePath);
        final var pathText = sourcePath == null ? null : sourcePath.toString();
        final var line = diagnostic.getLineNumber() > 0 ? (int) diagnostic.getLineNumber() : 1;
        final var column = diagnostic.getColumnNumber() > 0 ? (int) diagnostic.getColumnNumber() : 1;
        final var startOffset = source == null ? 0 : offsetAt(source, line, column);
        var endOffset = diagnostic.getEndPosition() >= 0 && source != null
                ? (int) Math.min(diagnostic.getEndPosition(), source.length())
                : -1;
        if (source == null) endOffset = Math.max(0, startOffset + 1);
        if (endOffset < startOffset)
            endOffset = Math.min(source == null ? Integer.MAX_VALUE : source.length(), startOffset + 1);
        final var start = new SourcePosition(line, column, startOffset);
        final var end =
                source == null ? new SourcePosition(line, column, endOffset) : positionAtOffset(source, endOffset);
        if (pathText != null && source != null) host.rememberSource(pathText, source);
        var message = diagnostic.getMessage(Locale.ROOT);
        if (message == null || message.isBlank()) message = "Java source compilation error.";
        host.reportCompilationDiagnostic(new Diagnostic(
                DiagnosticCatalog.JAVA_COMPILATION_ERROR.code(),
                Severity.ERROR,
                message,
                new SourceSpan(pathText, start, end),
                List.of(),
                List.of(),
                List.of(),
                List.of()));
    }

    private static Path sourcePath(final JavaFileObject source) {
        if (source == null) return null;
        try {
            final URI uri = source.toUri();
            if (uri != null && "file".equalsIgnoreCase(uri.getScheme())) {
                return Path.of(uri).toAbsolutePath().normalize();
            }
        } catch (final RuntimeException _) {
        }
        try {
            return Path.of(source.getName()).toAbsolutePath().normalize();
        } catch (final RuntimeException _) {
            return null;
        }
    }

    private static String readSource(final Path path) {
        try {
            return Files.readString(path, StandardCharsets.UTF_8);
        } catch (final IOException _) {
            return null;
        }
    }

    private static int offsetAt(final String source, final int line, final int column) {
        var currentLine = 1;
        var offset = 0;
        while (currentLine < line && offset < source.length()) {
            if (source.charAt(offset) == '\n') currentLine++;
            offset++;
        }
        var remaining = Math.max(0, column - 1);
        while (remaining > 0
                && offset < source.length()
                && source.charAt(offset) != '\n'
                && source.charAt(offset) != '\r') {
            offset++;
            remaining--;
        }
        return offset;
    }

    private static SourcePosition positionAtOffset(final String source, final int rawOffset) {
        final var offset = Math.max(0, Math.min(rawOffset, source.length()));
        var line = 1;
        var lineStart = 0;
        for (var index = 0; index < offset; index++) {
            if (source.charAt(index) == '\n') {
                line++;
                lineStart = index + 1;
            }
        }
        return new SourcePosition(line, offset - lineStart + 1, offset);
    }

    private static String joinPaths(final List<Path> paths) {
        final var joined = new StringBuilder();
        for (final var path : paths) {
            if (!joined.isEmpty()) joined.append(File.pathSeparator);
            joined.append(path.toString());
        }
        return joined.toString();
    }

    private static String messageOf(final Throwable throwable) {
        final var message = throwable.getMessage();
        return message == null || message.isBlank() ? throwable.getClass().getSimpleName() : message;
    }
}
