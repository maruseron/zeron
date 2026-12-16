package com.maruseron.zeron;

import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.NamespaceMembers;
import com.maruseron.zeron.ast.Stmt;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

final class TestRunner {
    private TestRunner() {}

    /// An expected-compilation-failure declaration. `fixture` is relative to a configured
    /// compile-failure root; `code` and `message` are optional assertions on the reported error.
    record CompileFailure(String fixture, String code, String message) {}

    record DiscoveredTest(String qualifiedName, boolean ignored, String ignoreReason,
                          CompileFailure compileFailure) {
        boolean isCompileFailure() {
            return compileFailure != null;
        }
    }

    static List<DiscoveredTest> discover(final List<CompilationUnit> units,
                                         final Set<String> testSourcePaths) {
        final var tests = new ArrayList<DiscoveredTest>();
        for (final var unit : units) {
            if (!testSourcePaths.contains(unit.sourcePath())) continue;
            for (final var member : NamespaceMembers.flatten(unit.declarations())) {
                if (!(member.declaration() instanceof Stmt.FunctionDeclaration function)) continue;
                final var annotations = member.annotations().stream()
                        .filter(TestRunner::isAnnotation)
                        .toList();
                final var test = annotations.stream()
                        .filter(annotation -> annotationName(annotation).equals("Test"))
                        .findFirst();
                final var compileFailure = annotations.stream()
                        .filter(annotation -> annotationName(annotation).equals("CompileFailure"))
                        .findFirst();
                if (test.isEmpty() && compileFailure.isEmpty()) continue;
                final var ignore = annotations.stream()
                        .filter(annotation -> annotationName(annotation).equals("Ignore"))
                        .findFirst();
                final var name = member.namespaceName() == null
                        ? qualified(memberPrefix(unit.packageName()), function.name().lexeme())
                        : qualified(qualified(unit.packageName(), member.namespaceName()),
                                function.name().lexeme());
                var reason = "";
                if (ignore.isPresent()) {
                    reason = stringArgument(ignore.get(), "reason");
                }
                tests.add(new DiscoveredTest(name, ignore.isPresent(), reason,
                        compileFailure.map(TestRunner::compileFailure).orElse(null)));
            }
        }
        tests.sort(Comparator.comparing(DiscoveredTest::qualifiedName));
        return List.copyOf(tests);
    }

    static List<DiscoveredTest> filter(final List<DiscoveredTest> tests, final String pattern) {
        if (pattern == null || pattern.isEmpty()) return tests;
        return tests.stream()
                .filter(test -> test.qualifiedName().contains(pattern))
                .toList();
    }

    private static final int GROUP_SIZE = 50;

    static String generate(final List<DiscoveredTest> tests, final String targetName,
                           final boolean failFast) {
        final var ordinaryTests = tests.stream().filter(test -> !test.isCompileFailure()).toList();
        final var compileFailureCount = tests.size() - ordinaryTests.size();
        final var runnable = ordinaryTests.stream().anyMatch(test -> !test.ignored());
        final var source = new StringBuilder();
        source.append("package zeron.generated.test;\n\n");
        source.append("import zeron.io.println;\n");
        if (runnable) {
            source.append("import zeron.lang.Effect;\n");
            source.append("import zeron.test.TestFailure;\n");
            source.append("import java.lang.System;\n");
        }

        for (final var test : ordinaryTests) {
            if (test.ignored()) continue;
            source.append("import ").append(test.qualifiedName()).append(";\n");
        }
        if (!tests.isEmpty()) {
            source.append("import com.maruseron.zeron.runtime.test.TestRecordWriter;\n");
        }
        if (runnable) {
            source.append("\nfn reportTestFailure(name: String, message: String, millis: Long): Int = {\n");
            source.append("    TestRecordWriter.write(name, \"failed\", millis, message);\n");
            source.append("    println(\"test \" + name + \" ... FAILED (\" + millis.toString() + \" ms)\");\n");
            source.append("    if (not message.isEmpty()) {\n");
            source.append("        println(\"  \" + message);\n");
            source.append("    }\n");
            source.append("    yield 1;\n");
            source.append("};\n\n");
            source.append("fn reportUnexpectedEffect(name: String, millis: Long): Int = {\n");
            source.append("    TestRecordWriter.write(name, \"error\", millis, ")
                    .append("\"an unsupported effect escaped the test\");\n");
            source.append("    println(\"test \" + name + \" ... FAILED (\" + millis.toString() + \" ms)\");\n");
            source.append("    println(\"  an unsupported effect escaped the test\");\n");
            source.append("    yield 2;\n");
            source.append("};\n\n");
        }
        for (var index = 0; index < tests.size(); index++) {
            final var test = tests.get(index);
            if (test.isCompileFailure()) continue;
            if (test.ignored()) {
                appendSkipTestHelper(source, test, index);
            } else {
                appendRunTestHelper(source, test, index);
            }
        }
        final var groups = new ArrayList<List<Integer>>();
        var group = new ArrayList<Integer>();
        for (var index = 0; index < tests.size(); index++) {
            if (tests.get(index).isCompileFailure()) continue;
            group.add(index);
            if (group.size() == GROUP_SIZE) {
                groups.add(List.copyOf(group));
                group.clear();
            }
        }
        if (!group.isEmpty()) groups.add(List.copyOf(group));
        for (var groupIndex = 0; groupIndex < groups.size(); groupIndex++) {
            appendGroupHelper(source, tests, groups.get(groupIndex), groupIndex, failFast);
        }
        source.append("public fn main(): Int {\n");
        source.append("    let counts: &Array<Int> = [0, 0, 0, 0");
        if (failFast) source.append(", 0");
        source.append("];\n");
        source.append("    println(\"running ").append(ordinaryTests.size())
                .append(" tests in target '").append(escape(targetName)).append("'\");\n");
        if (compileFailureCount > 0) {
            source.append("    println(\"").append(compileFailureCount)
                    .append(" expected-compilation-failure tests run by the host\");\n");
        }
        if (tests.isEmpty()) {
            source.append("    println(\"no tests discovered\");\n");
        }
        for (var groupIndex = 0; groupIndex < groups.size(); groupIndex++) {
            source.append("    runZeronGroup").append(groupIndex).append("(counts);\n");
        }
        if (failFast) {
            source.append("    if (counts[4] != 0) println(\"stopped after the first failure\");\n");
        }
        source.append("    println(counts[0].toString() + \" passed, \" + counts[1].toString()")
                .append(" + \" failed, \" + counts[2].toString() + \" errors, \"")
                .append(" + counts[3].toString() + \" skipped\");\n");
        source.append("    return if (counts[1] + counts[2] > 0) then 1 else 0;\n");
        source.append("}\n");
        return source.toString();
    }

    private static void appendRunTestHelper(final StringBuilder source,
                                            final DiscoveredTest test,
                                            final int index) {
        final var name = escape(test.qualifiedName());
        source.append("fn runZeronTest").append(index).append("(): Int {\n");
        source.append("    let start = System.nanoTime();\n");
        source.append("    let mut result = 0;\n");
        source.append("    handle (").append(test.qualifiedName()).append("()) with {\n");
        source.append("        case TestFailure.message(message) -> result = reportTestFailure(\"")
                .append(name).append("\", message, (System.nanoTime() - start) / 1000000L);\n");
        source.append("        case Effect -> result = reportUnexpectedEffect(\"")
                .append(name).append("\", (System.nanoTime() - start) / 1000000L);\n");
        source.append("    };\n");
        source.append("    if (result == 0) {\n");
        source.append("        let elapsed = (System.nanoTime() - start) / 1000000L;\n");
        source.append("        TestRecordWriter.write(\"").append(name)
                .append("\", \"passed\", elapsed, \"\");\n");
        source.append("        println(\"test ").append(name)
                .append(" ... ok (\" + elapsed.toString() + \" ms)\");\n");
        source.append("    }\n");
        source.append("    return result;\n");
        source.append("}\n\n");
    }

    private static void appendSkipTestHelper(final StringBuilder source,
                                             final DiscoveredTest test,
                                             final int index) {
        final var name = escape(test.qualifiedName());
        source.append("fn skipZeronTest").append(index).append("(): Unit {\n");
        source.append("    TestRecordWriter.write(\"").append(name)
                .append("\", \"skipped\", 0L, \"").append(escape(test.ignoreReason()))
                .append("\");\n");
        source.append("    println(\"test ").append(name).append(" ... skipped");
        if (!test.ignoreReason().isEmpty()) {
            source.append(": ").append(escape(test.ignoreReason()));
        }
        source.append("\");\n");
        source.append("}\n\n");
    }

    private static void appendGroupHelper(final StringBuilder source,
                                          final List<DiscoveredTest> tests,
                                          final List<Integer> indices,
                                          final int groupIndex,
                                          final boolean failFast) {
        source.append("fn runZeronGroup").append(groupIndex)
                .append("(counts: &Array<Int>): Unit {\n");
        for (final var testIndex : indices) {
            final var test = tests.get(testIndex);
            if (test.ignored()) {
                source.append("    skipZeronTest").append(testIndex).append("();\n");
                source.append("    counts[3] = counts[3] + 1;\n");
                continue;
            }
            if (failFast) {
                source.append("    if (counts[4] == 0) {\n");
                appendRunnableInvocation(source, testIndex, "        ", true);
                source.append("    }\n");
            } else {
                appendRunnableInvocation(source, testIndex, "    ", false);
            }
        }
        source.append("}\n\n");
    }

    private static void appendRunnableInvocation(final StringBuilder source,
                                                 final int testIndex,
                                                 final String indent,
                                                 final boolean failFast) {
        source.append(indent).append("let status").append(testIndex)
                .append(" = runZeronTest").append(testIndex).append("();\n");
        source.append(indent).append("if (status").append(testIndex).append(" == 0) {\n");
        source.append(indent).append("    counts[0] = counts[0] + 1;\n");
        source.append(indent).append("} else {\n");
        source.append(indent).append("    if (status").append(testIndex).append(" == 2) {\n");
        source.append(indent).append("        counts[2] = counts[2] + 1;\n");
        source.append(indent).append("    } else {\n");
        source.append(indent).append("        counts[1] = counts[1] + 1;\n");
        source.append(indent).append("    }\n");
        if (failFast) {
            source.append(indent).append("    counts[4] = 1;\n");
        }
        source.append(indent).append("}\n");
    }

    private static CompileFailure compileFailure(final Stmt.AnnotationApplication annotation) {
        return new CompileFailure(stringArgument(annotation, "fixture"),
                stringArgument(annotation, "code"), stringArgument(annotation, "message"));
    }

    private static String stringArgument(final Stmt.AnnotationApplication annotation,
                                         final String name) {
        var position = 0;
        for (final var argument : annotation.arguments()) {
            final var argumentName = argument.name() == null ? null : argument.name().lexeme();
            final var matches = argumentName == null
                    ? position == 0 && (name.equals("fixture") || name.equals("reason"))
                    : argumentName.equals(name);
            if (argumentName == null) position++;
            if (!matches) continue;
            if (argument.value() instanceof Expr.Literal literal && literal.value instanceof String text) {
                return text;
            }
            return "";
        }
        return "";
    }

    private static boolean isAnnotation(final Stmt.AnnotationApplication annotation) {
        final var name = annotationName(annotation);
        return name.equals("Test") || name.equals("Ignore") || name.equals("CompileFailure");
    }

    private static String annotationName(final Stmt.AnnotationApplication annotation) {
        final var resolved = annotation.resolvedName();
        final var name = resolved == null ? annotation.name().lexeme() : resolved;
        final var separator = name.lastIndexOf('.');
        return separator < 0 ? name : name.substring(separator + 1);
    }

    private static String memberPrefix(final String packageName) {
        return packageName == null ? "" : packageName;
    }

    private static String qualified(final String prefix, final String name) {
        return prefix == null || prefix.isEmpty() ? name : prefix + "." + name;
    }

    private static String escape(final String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
