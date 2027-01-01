package com.maruseron.zeron;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ThrowTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreeScanner;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import javax.lang.model.element.Modifier;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

import static org.junit.Assert.assertTrue;

public final class ArchitectureBoundariesTest {
    private static final Path MAIN_SOURCES = TestPaths.projectFile("src", "main", "java");
    private static final Path BASELINE =
            TestPaths.projectFile("src", "test", "fixtures", "architecture", "legacy-baseline.txt");
    private static final String PROJECT_PACKAGE = "com.maruseron.zeron";
    private static final String PROJECT_PACKAGE_PREFIX = PROJECT_PACKAGE + ".";
    private static final Set<String> PHASE_LAYERS =
            Set.of("diagnostic", "scan", "domain", "ast", "verify", "analize", "compile", "api", "lsp");
    private static final Map<String, Set<String>> ALLOWED_LAYERS = Map.of(
            "diagnostic", Set.of("diagnostic"),
            "scan", Set.of("diagnostic", "scan"),
            "domain", Set.of("diagnostic", "scan", "domain"),
            "ast", Set.of("diagnostic", "scan", "domain", "ast"),
            "verify", Set.of("diagnostic", "scan", "domain", "ast", "verify"),
            "analize", Set.of("diagnostic", "scan", "domain", "ast", "verify", "analize"),
            "compile", Set.of("diagnostic", "scan", "domain", "ast", "verify", "compile"),
            "api", Set.of("diagnostic", "scan", "domain", "ast", "verify", "analize", "compile", "api"),
            "lsp", Set.of("diagnostic", "scan", "domain", "ast", "verify", "analize", "compile", "api", "lsp"));
    private static final Set<String> PUBLIC_RESOLUTION_TYPES = Set.of("ResolutionService", "ResolutionResult");
    /// Reviewed cache exceptions: the explanation cache is pure and immutable-keyed; the namespace
    /// cache is synchronized and invalidated when its AST inputs change; the newtype registry is
    /// retained as profiled semantic lookup state pending a broader ownership migration.
    private static final Set<String> REVIEWED_STATIC_STATE_EXCEPTIONS = Set.of(
            "static-state|com/maruseron/zeron/diagnostic/DiagnosticExplanations.java|CACHE",
            "static-state|com/maruseron/zeron/ast/NamespaceMembers.java|FLATTEN_CACHE",
            "static-state|com/maruseron/zeron/ast/NamespaceMembers.java|FLATTEN_QUEUE",
            "static-state|com/maruseron/zeron/domain/NewtypeRepresentations.java|REPRESENTATIONS");

    private static final Set<String> VIOLATIONS = new TreeSet<>();

    @BeforeClass
    public static void scanSourceTree() throws IOException {
        final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            throw new AssertionError("Architecture checks require a JDK compiler.");
        }
        final List<Path> sources;
        try (final Stream<Path> walk = Files.walk(MAIN_SOURCES)) {
            sources = walk.filter(path -> path.toString().endsWith(".java"))
                    .sorted()
                    .toList();
        }
        final var diagnostics = new DiagnosticCollector<JavaFileObject>();
        try (final StandardJavaFileManager fileManager =
                compiler.getStandardFileManager(diagnostics, null, StandardCharsets.UTF_8)) {
            final Iterable<? extends JavaFileObject> fileObjects = fileManager.getJavaFileObjectsFromPaths(sources);
            final JavacTask task = (JavacTask) compiler.getTask(
                    null, fileManager, diagnostics, List.of("-proc:none", "--release", "25"), null, fileObjects);
            for (final CompilationUnitTree unit : task.parse()) {
                scanCompilationUnit(unit);
            }
        }
        final List<String> errors = new ArrayList<>();
        for (final Diagnostic<? extends JavaFileObject> diagnostic : diagnostics.getDiagnostics()) {
            if (diagnostic.getKind() == Diagnostic.Kind.ERROR) {
                errors.add(diagnostic.toString());
            }
        }
        assertTrue("Architecture source scan failed to parse: " + errors, errors.isEmpty());
    }

    @Test
    public void architectureDoesNotAddLegacyViolations() throws IOException {
        final Set<String> baseline = readBaseline();
        final Set<String> newViolations = new TreeSet<>(VIOLATIONS);
        newViolations.removeAll(baseline);
        final Set<String> staleBaseline = new TreeSet<>(baseline);
        staleBaseline.removeAll(VIOLATIONS);

        assertTrue(
                "New architecture violations found. Fix them or update "
                        + BASELINE.getFileName()
                        + " only after review:\n  "
                        + String.join("\n  ", newViolations),
                newViolations.isEmpty());
        assertTrue(
                "The architecture baseline contains fixed or obsolete entries. Remove them to ratchet:\n  "
                        + String.join("\n  ", staleBaseline),
                staleBaseline.isEmpty());
    }

    private static void scanCompilationUnit(final CompilationUnitTree unit) {
        final String relativePath = relativePath(unit);
        final String packageName =
                unit.getPackageName() == null ? "" : unit.getPackageName().toString();
        final String sourceLayer = layerOf(packageName);
        if (packageName.equals(PROJECT_PACKAGE)) {
            VIOLATIONS.add("root-file|" + relativePath);
        }
        for (final ImportTree importTree : unit.getImports()) {
            checkImport(relativePath, sourceLayer, importTree);
        }
        if (PHASE_LAYERS.contains(sourceLayer)) {
            checkPhaseState(relativePath, unit);
            checkPhaseOutput(relativePath, sourceLayer, unit);
        }
        checkBareThrows(relativePath, unit);
    }

    private static void checkImport(final String relativePath, final String sourceLayer, final ImportTree importTree) {
        if ("root".equals(sourceLayer) || "runtime".equals(sourceLayer) || "other".equals(sourceLayer)) {
            return;
        }
        final String qualified = normalizedImport(importTree);
        if (!qualified.startsWith(PROJECT_PACKAGE_PREFIX)) {
            return;
        }
        final String targetLayer = layerOf(qualified);
        if ("other".equals(targetLayer)) {
            return;
        }
        final boolean allowed;
        if ("compile".equals(sourceLayer) && "analize".equals(targetLayer)) {
            allowed = isPublicResolutionImport(qualified);
        } else {
            allowed = ALLOWED_LAYERS.getOrDefault(sourceLayer, Set.of()).contains(targetLayer);
        }
        if (!allowed) {
            VIOLATIONS.add("import|" + relativePath + "|" + qualified);
        }
    }

    private static String normalizedImport(final ImportTree importTree) {
        String qualified = importTree.getQualifiedIdentifier().toString();
        if (importTree.isStatic()) {
            final int lastDot = qualified.lastIndexOf('.');
            if (lastDot > 0) {
                final String lastSegment = qualified.substring(lastDot + 1);
                if (!lastSegment.isEmpty() && Character.isLowerCase(lastSegment.charAt(0))) {
                    qualified = qualified.substring(0, lastDot);
                }
            }
        }
        return qualified;
    }

    private static boolean isPublicResolutionImport(final String qualified) {
        final String prefix = PROJECT_PACKAGE_PREFIX + "analize.";
        if (!qualified.startsWith(prefix)) {
            return false;
        }
        final String remainder = qualified.substring(prefix.length());
        final int dot = remainder.indexOf('.');
        final String topLevelType = dot < 0 ? remainder : remainder.substring(0, dot);
        return PUBLIC_RESOLUTION_TYPES.contains(topLevelType);
    }

    private static void checkPhaseState(final String relativePath, final CompilationUnitTree unit) {
        unit.accept(
                new TreeScanner<Void, Void>() {
                    @Override
                    public Void visitClass(final ClassTree node, final Void unused) {
                        for (final Tree member : node.getMembers()) {
                            if (member instanceof VariableTree variable) {
                                checkStaticField(relativePath, variable);
                            }
                        }
                        return super.visitClass(node, unused);
                    }
                },
                null);
    }

    private static void checkStaticField(final String relativePath, final VariableTree field) {
        final Set<Modifier> flags = field.getModifiers().getFlags();
        if (!flags.contains(Modifier.STATIC)) {
            return;
        }
        if (!flags.contains(Modifier.FINAL)) {
            recordStaticStateViolation(relativePath, field.getName().toString());
            return;
        }
        if (field.getInitializer() instanceof NewClassTree
                && isMutableContainerType(field.getType().toString())) {
            recordStaticStateViolation(relativePath, field.getName().toString());
        }
    }

    private static void recordStaticStateViolation(final String relativePath, final String fieldName) {
        final String violation = "static-state|" + relativePath + "|" + fieldName;
        if (!REVIEWED_STATIC_STATE_EXCEPTIONS.contains(violation)) {
            VIOLATIONS.add(violation);
        }
    }

    private static boolean isMutableContainerType(final String typeName) {
        final int generic = typeName.indexOf('<');
        String rawName = generic < 0 ? typeName : typeName.substring(0, generic);
        final int packageSeparator = rawName.lastIndexOf('.');
        if (packageSeparator >= 0) {
            rawName = rawName.substring(packageSeparator + 1);
        }
        if (rawName.equals("StringBuilder") || rawName.equals("StringBuffer")) {
            return true;
        }
        if (rawName.startsWith("Atomic")) {
            return true;
        }
        return rawName.endsWith("Map")
                || rawName.endsWith("List")
                || rawName.endsWith("Set")
                || rawName.endsWith("Queue")
                || rawName.endsWith("Deque")
                || rawName.endsWith("Collection");
    }

    private static void checkPhaseOutput(
            final String relativePath, final String sourceLayer, final CompilationUnitTree unit) {
        unit.accept(
                new TreeScanner<Void, Void>() {
                    @Override
                    public Void visitMemberSelect(final MemberSelectTree node, final Void unused) {
                        if (node.getExpression() instanceof IdentifierTree identifier
                                && identifier.getName().contentEquals("System")) {
                            final String member = node.getIdentifier().toString();
                            final boolean allowedLspStderr = "lsp".equals(sourceLayer) && member.equals("err");
                            // The language server uses stdout only as the JSON-RPC protocol transport.
                            final boolean allowedLspProtocolTransport = "lsp".equals(sourceLayer)
                                    && relativePath.equals("com/maruseron/zeron/lsp/LspServer.java")
                                    && member.equals("out");
                            if ((member.equals("out") || member.equals("err") || member.equals("exit"))
                                    && !allowedLspStderr
                                    && !allowedLspProtocolTransport) {
                                VIOLATIONS.add("output|" + relativePath + "|System." + member);
                            }
                        }
                        return super.visitMemberSelect(node, unused);
                    }
                },
                null);
    }

    private static void checkBareThrows(final String relativePath, final CompilationUnitTree unit) {
        unit.accept(
                new TreeScanner<Void, Void>() {
                    @Override
                    public Void visitThrow(final ThrowTree node, final Void unused) {
                        final ExpressionTree expression = node.getExpression();
                        if (expression instanceof NewClassTree created
                                && created.getArguments().isEmpty()) {
                            final String exceptionName =
                                    simpleName(created.getIdentifier().toString());
                            if (exceptionName.equals("IllegalArgumentException")
                                    || exceptionName.equals("IllegalStateException")) {
                                VIOLATIONS.add("bare-throw|" + relativePath + "|" + exceptionName);
                            }
                        }
                        return super.visitThrow(node, unused);
                    }
                },
                null);
    }

    private static String simpleName(final String qualifiedName) {
        final int dot = qualifiedName.lastIndexOf('.');
        return dot < 0 ? qualifiedName : qualifiedName.substring(dot + 1);
    }

    private static String layerOf(final String qualifiedName) {
        if (qualifiedName.equals(PROJECT_PACKAGE)) {
            return "root";
        }
        if (!qualifiedName.startsWith(PROJECT_PACKAGE_PREFIX)) {
            return "other";
        }
        final String remainder = qualifiedName.substring(PROJECT_PACKAGE_PREFIX.length());
        final int dot = remainder.indexOf('.');
        final String first = dot < 0 ? remainder : remainder.substring(0, dot);
        if (PHASE_LAYERS.contains(first)) {
            return first;
        }
        if (first.equals("runtime")) {
            return "runtime";
        }
        if (!first.isEmpty() && Character.isUpperCase(first.charAt(0))) {
            return "root";
        }
        return "other";
    }

    private static String relativePath(final CompilationUnitTree unit) {
        try {
            final Path path =
                    Path.of(unit.getSourceFile().toUri()).toAbsolutePath().normalize();
            return MAIN_SOURCES
                    .toAbsolutePath()
                    .normalize()
                    .relativize(path)
                    .toString()
                    .replace('\\', '/');
        } catch (final IllegalArgumentException exception) {
            throw new AssertionError(
                    "Cannot resolve source path for " + unit.getSourceFile().getName(), exception);
        }
    }

    private static Set<String> readBaseline() throws IOException {
        final Set<String> baseline = new TreeSet<>();
        if (!Files.exists(BASELINE)) {
            return baseline;
        }
        for (final String line : Files.readAllLines(BASELINE, StandardCharsets.UTF_8)) {
            final String trimmed = line.trim();
            if (!trimmed.isEmpty() && !trimmed.startsWith("#")) {
                baseline.add(trimmed);
            }
        }
        return baseline;
    }
}
