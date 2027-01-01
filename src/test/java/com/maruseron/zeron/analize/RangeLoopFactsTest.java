package com.maruseron.zeron.analize;

import com.maruseron.zeron.CompiledStandardLibraryFixture;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.domain.NewtypeValidation;
import com.maruseron.zeron.domain.ZeronVersions;
import com.maruseron.zeron.scan.Scanner;
import com.maruseron.zeron.scan.Token;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class RangeLoopFactsTest {
    @Test
    public void provesRangeFactsAndLeavesDynamicInclusiveRangesUnproven() throws Exception {
        final var programName = "RangeFacts" + UUID.randomUUID().toString().replace("-", "");
        final var unit = parse("""
                public newtype Positive = Int where value > 0;
                fn touch(values: Array<Int>): Int = values.length;
                fn halfOpen(values: Array<Int>): Int {
                    let mut total = 0;
                    for (let i in 0..<values.length) {
                        total += Positive.new(i + 1);
                    }
                    return total;
                }
                fn guardedInclusive(values: Array<Int>): Int {
                    let mut total = 0;
                    if (values.length > 0) {
                        for (let i in 0..values.length - 1) {
                            total += Positive.new(i + 1);
                        }
                    }
                    return total;
                }
                fn localReassigned(values: Array<Int>): Int {
                    let mut range = 0..<values.length;
                    let mut total = 0;
                    for (let i in range) {
                        range = 5..<6;
                        total += touch(values);
                        total += Positive.new(i + 1);
                    }
                    return total;
                }
                fn copied(values: Array<Int>): Int {
                    let range = 0..<values.length;
                    let copy = range;
                    let ignored = touch(values);
                    let mut total = 0;
                    for (let i in copy) {
                        total += Positive.new(i + 1);
                    }
                    return total + ignored;
                }
                fn descending(): Int {
                    let mut total = 0;
                    for (let i in 5..1) {
                        total += Positive.new(i);
                    }
                    return total;
                }
                fn dynamicInclusive(values: Array<Int>): Int {
                    let mut total = 0;
                    for (let i in 0..values.length - 1) {
                        total += Positive.new(i + 1);
                    }
                    return total;
                }
                fn strictIndex(values: Array<Int>): Int {
                    let mut total = 0;
                    for (let i in 0..<values.length) {
                        total += values[i];
                    }
                    return total;
                }
                """);
        final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                List.of(unit), programName, "", List.of(), true, List.of(), Path.of("dist"));
        final var resolution = compiler.resolveWithDiagnostics();
        assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());
        try {
            compiler.compile();
            assertEquals(NewtypeValidation.ELIDED, validation(unit, "halfOpen"));
            assertEquals(NewtypeValidation.ELIDED, validation(unit, "guardedInclusive"));
            assertEquals(NewtypeValidation.ELIDED, validation(unit, "localReassigned"));
            assertEquals(NewtypeValidation.ELIDED, validation(unit, "copied"));
            assertEquals(NewtypeValidation.ELIDED, validation(unit, "descending"));
            assertEquals(NewtypeValidation.REQUIRED, validation(unit, "dynamicInclusive"));
            final var halfOpenLoop = loopBind(unit, "halfOpen");
            assertTrue(
                    resolution.loopRangeDetail(halfOpenLoop),
                    resolution.loopRangeDetail(halfOpenLoop).contains("range: 0 <= i < values.length"));
            final var localLoop = loopBind(unit, "localReassigned");
            assertTrue(
                    resolution.loopRangeDetail(localLoop),
                    resolution.loopRangeDetail(localLoop).contains("range.start <= i < range.end"));
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                final var generated = loader.loadClass(programName);
                assertEquals(3, generated.getMethod("halfOpen", Object[].class).invoke(null, (Object)
                        new Object[] {1, 2}));
                assertEquals(
                        7,
                        generated.getMethod("localReassigned", Object[].class).invoke(null, (Object)
                                new Object[] {1, 2}));
                assertEquals(5, generated.getMethod("copied", Object[].class).invoke(null, (Object)
                        new Object[] {1, 2}));
                assertEquals(15, generated.getMethod("descending").invoke(null));
                assertEquals(
                        6, generated.getMethod("strictIndex", Object[].class).invoke(null, (Object)
                                new Object[] {1, 2, 3}));
                assertEquals(
                        3,
                        generated.getMethod("dynamicInclusive", Object[].class).invoke(null, (Object)
                                new Object[] {1, 2}));
            }
        } finally {
            deleteTree(Path.of("dist"));
        }
        assertEquals(35, ZeronVersions.STANDARD_LIBRARY_API_VERSION);
    }

    @Test
    public void recognizesOnlyTheNominalIntRangeType() throws Exception {
        final var programName = "FakeRangeFacts" + UUID.randomUUID().toString().replace("-", "");
        try {
            final var unit = parse("""
                import zeron.collections.Iterable;
                import zeron.collections.Iterator;
                import zeron.ranges.IntRange;
                public newtype Positive = Int where value > 0;
                public class FakeRange is Iterable<Int> {
                    public property start: Int;
                    public property end: Int;
                    public constructor new;
                    public iterator(): &Iterator<Int> =
                        IntRange.ascending(this.start, this.end).iterator();
                }
                fn fake(range: FakeRange): Int {
                    let mut total = 0;
                    for (let i in range) {
                        total += Positive.new(i);
                    }
                    return total;
                }
                """);
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(unit), programName, "", List.of(), true, List.of(), Path.of("dist"));
            final var resolution = compiler.resolveWithDiagnostics();
            assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());
            compiler.compile();
            final var function = unit.declarations().stream()
                    .filter(Stmt.Function.class::isInstance)
                    .map(Stmt.Function.class::cast)
                    .filter(candidate -> candidate.name().lexeme().equals("fake"))
                    .findFirst()
                    .orElseThrow();
            final var calls = new ArrayList<Expr.MemberCall>();
            for (final var statement : function.body()) walk(statement, calls);
            assertEquals(1, calls.size());
            assertEquals(NewtypeValidation.REQUIRED, calls.getFirst().newtypeValidation());
            final var bind = loopBind(unit, "fake");
            assertTrue(
                    resolution.loopRangeDetail(bind),
                    resolution.loopRangeDetail(bind).contains("does not resolve to zeron.ranges.IntRange"));
        } finally {
            deleteTree(Path.of("dist"));
        }
    }

    private static NewtypeValidation validation(final CompilationUnit unit, final String functionName) {
        final var function = unit.declarations().stream()
                .filter(Stmt.Function.class::isInstance)
                .map(Stmt.Function.class::cast)
                .filter(candidate -> candidate.name().lexeme().equals(functionName))
                .findFirst()
                .orElseThrow();
        final var calls = new ArrayList<Expr.MemberCall>();
        for (final var statement : function.body()) walk(statement, calls);
        assertEquals(functionName, 1, calls.size());
        return calls.getFirst().newtypeValidation();
    }

    private static Token loopBind(final CompilationUnit unit, final String functionName) {
        final var function = unit.declarations().stream()
                .filter(Stmt.Function.class::isInstance)
                .map(Stmt.Function.class::cast)
                .filter(candidate -> candidate.name().lexeme().equals(functionName))
                .findFirst()
                .orElseThrow();
        for (final var statement : function.body()) {
            final var found = findLoop(statement);
            if (found != null) return found;
        }
        return null;
    }

    private static Token findLoop(final Stmt statement) {
        return switch (statement) {
            case Stmt.Block block -> {
                for (final var child : block.statements()) {
                    final var found = findLoop(child);
                    if (found != null) yield found;
                }
                yield null;
            }
            case Stmt.For loop -> loop.iterationBind();
            case Stmt.If branching -> {
                final var found = findLoop(branching.thenBranch());
                yield found != null ? found : branching.elseBranch() == null ? null : findLoop(branching.elseBranch());
            }
            default -> null;
        };
    }

    private static void walk(final Stmt statement, final List<Expr.MemberCall> calls) {
        switch (statement) {
            case Stmt.Block block -> {
                for (final var child : block.statements()) walk(child, calls);
            }
            case Stmt.For loop -> {
                walkExpr(loop.iterable(), calls);
                walk(loop.body(), calls);
            }
            case Stmt.If branching -> {
                walkExpr(branching.condition(), calls);
                walk(branching.thenBranch(), calls);
                if (branching.elseBranch() != null) walk(branching.elseBranch(), calls);
            }
            case Stmt.Expression expression -> walkExpr(expression.expression(), calls);
            case Stmt.Return ret -> {
                if (ret.value() != null) walkExpr(ret.value(), calls);
            }
            case Stmt.Var variable -> {
                if (variable.initializer() != null) walkExpr(variable.initializer(), calls);
            }
            default -> {}
        }
    }

    private static void walkExpr(final Expr expression, final List<Expr.MemberCall> calls) {
        if (expression == null) return;
        switch (expression) {
            case Expr.MemberCall call -> {
                if (call.name.lexeme().equals("new")) calls.add(call);
                walkExpr(call.receiver, calls);
                for (final var argument : call.arguments) walkExpr(argument, calls);
            }
            case Expr.Grouping grouping -> walkExpr(grouping.expression, calls);
            case Expr.Binary binary -> {
                walkExpr(binary.left, calls);
                walkExpr(binary.right, calls);
            }
            case Expr.Unary unary -> walkExpr(unary.right, calls);
            case Expr.Assignment assignment -> walkExpr(assignment.value, calls);
            case Expr.Index index -> {
                walkExpr(index.array, calls);
                walkExpr(index.index, calls);
            }
            default -> {}
        }
    }

    private static CompilationUnit parse(final String source) {
        return Parser.of(Scanner.from(source, "range-facts.zn").scanTokens()).parseCompilationUnit("range-facts.zn");
    }

    private static void deleteTree(final Path root) throws Exception {
        if (!Files.exists(root)) return;
        try (final var paths = Files.walk(root)) {
            for (final var path :
                    paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }
}
