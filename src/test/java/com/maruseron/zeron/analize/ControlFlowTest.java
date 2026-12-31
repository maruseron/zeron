package com.maruseron.zeron.analize;

import com.maruseron.zeron.CompiledStandardLibraryFixture;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.domain.ResolutionError;
import com.maruseron.zeron.scan.Scanner;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class ControlFlowTest {
    @Test
    public void compilesWhileUntilLoopAndNestedBreak() throws Exception {
        final var className =
                "ControlFlowGenerated" + UUID.randomUUID().toString().replace("-", "");
        final var classFile = Path.of("dist", className + ".class");
        final var statements = parse("""
                fn whileOnce(): Int {
                    let mut count = 0;
                    while (count < 1) {
                        count += 1;
                    }
                    return count;
                }
                fn untilOnce(): Int {
                    let mut count = 0;
                    until (count == 3) {
                        count += 1;
                    }
                    return count;
                }
                fn nestedBreak(): Int {
                    let mut count = 0;
                    loop {
                        count += 1;
                        loop {
                            count += 10;
                            break;
                        }
                        break;
                    }
                    return count;
                }
                fn zeroPasses(): Int {
                    let mut count = 0;
                    while (false) {
                        count += 1;
                    }
                    return count;
                }
                """);

        try {
            final var compiler = CompiledStandardLibraryFixture.compilationService(statements, className);
            compiler.resolve();
            compiler.compile();

            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                final var generated = loader.loadClass(className);
                assertEquals(1, generated.getMethod("whileOnce").invoke(null));
                assertEquals(3, generated.getMethod("untilOnce").invoke(null));
                assertEquals(11, generated.getMethod("nestedBreak").invoke(null));
                assertEquals(0, generated.getMethod("zeroPasses").invoke(null));
            }
        } finally {
            Files.deleteIfExists(classFile);
        }
    }

    @Test
    public void compilesForOverArraysAndInclusiveIntegerRanges() throws Exception {
        final var className = "ForLoopGenerated" + UUID.randomUUID().toString().replace("-", "");
        final var classFile = Path.of("dist", className + ".class");
        final var statements = parse("""
                fn arraySum(): Int {
                    let values: Array<Int> = [2, 3, 5];
                    let mut total = 0;
                    for (let value in values) {
                        total += value;
                    }
                    return total;
                }
                fn floatSum(): Float {
                    let values: Array<Float> = [1.5, 2.5];
                    let mut total = 0.0;
                    for (let value in values) {
                        total += value;
                    }
                    return total;
                }
                fn ascendingSum(): Int {
                    let mut total = 0;
                    for (let value in 1..3) {
                        total += value;
                    }
                    return total;
                }
                fn descendingSum(): Int {
                    let mut total = 0;
                    for (let value in 3..1) {
                        total += value;
                    }
                    return total;
                }
                fn singletonSum(): Int {
                    let mut total = 0;
                    for (let value in 7..7) {
                        total += value;
                    }
                    return total;
                }
                fn storedRangeSum(): Int {
                    let values = 1..3;
                    let mut total = 0;
                    for (let value in values) {
                        total += value;
                    }
                    return total;
                }
                fn variableEndpointSum(start: Int, end: Int): Int {
                    let mut total = 0;
                    for (let value in start..end) {
                        total += value;
                    }
                    return total;
                }
                fn valuesRangeSum(values: Array<Int>): Int {
                    let mut total = 0;
                    for (let index in 0..values.length - 1) {
                        total += values[index];
                    }
                    return total;
                }
                fn computedEndpointSum(offset: Int, count: Int): Int {
                    let mut total = 0;
                    for (let value in offset..offset + count - 1) {
                        total += value;
                    }
                    return total;
                }
                fn parenthesizedRangeSum(start: Int, end: Int): Int {
                    let mut total = 0;
                    for (let value in (start .. end)) {
                        total += value;
                    }
                    return total;
                }
                fn reassignedRangeSum(limit: Int): Int {
                    let mut range = 1..limit;
                    range = 0..limit;
                    let mut total = 0;
                    for (let value in range) {
                        total += value;
                    }
                    return total;
                }
                fn maxEndpointCount(): Int {
                    let mut count = 0;
                    for (let value in 2147483646..2147483647) {
                        count += 1;
                    }
                    return count;
                }
                fn breaksFor(): Int {
                    let mut total = 0;
                    for (let value in 1..5) {
                        if (value == 3) break;
                        total += value;
                    }
                    return total;
                }
                """);

        try {
            final var compiler = CompiledStandardLibraryFixture.compilationService(statements, className);
            compiler.resolve();
            compiler.compile();

            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                final var generated = loader.loadClass(className);
                assertEquals(10, generated.getMethod("arraySum").invoke(null));
                assertEquals(4.0, generated.getMethod("floatSum").invoke(null));
                assertEquals(6, generated.getMethod("ascendingSum").invoke(null));
                assertEquals(6, generated.getMethod("descendingSum").invoke(null));
                assertEquals(7, generated.getMethod("singletonSum").invoke(null));
                assertEquals(6, generated.getMethod("storedRangeSum").invoke(null));
                assertEquals(
                        6,
                        generated
                                .getMethod("variableEndpointSum", int.class, int.class)
                                .invoke(null, 1, 3));
                assertEquals(
                        14,
                        generated
                                .getMethod("variableEndpointSum", int.class, int.class)
                                .invoke(null, 2, 5));
                assertEquals(
                        9,
                        generated
                                .getMethod("computedEndpointSum", int.class, int.class)
                                .invoke(null, 2, 3));
                assertEquals(
                        10,
                        generated
                                .getMethod("parenthesizedRangeSum", int.class, int.class)
                                .invoke(null, 1, 4));
                assertEquals(
                        6, generated.getMethod("reassignedRangeSum", int.class).invoke(null, 3));
                final var valuesRangeSum = java.util.Arrays.stream(generated.getMethods())
                        .filter(method -> method.getName().equals("valuesRangeSum"))
                        .filter(method -> method.getParameterCount() == 1)
                        .findFirst()
                        .orElseThrow();
                final var rangeValues = java.lang.reflect.Array.newInstance(
                        valuesRangeSum.getParameterTypes()[0].getComponentType(), 3);
                java.lang.reflect.Array.set(rangeValues, 0, 2);
                java.lang.reflect.Array.set(rangeValues, 1, 3);
                java.lang.reflect.Array.set(rangeValues, 2, 5);
                assertEquals(10, valuesRangeSum.invoke(null, rangeValues));
                assertEquals(2, generated.getMethod("maxEndpointCount").invoke(null));
                assertEquals(3, generated.getMethod("breaksFor").invoke(null));
            }
        } finally {
            Files.deleteIfExists(classFile);
        }
    }

    @Test
    public void rejectsNonIterableForSources() {
        assertThrows(
                ResolutionError.class,
                () -> new ResolutionService().resolve(parse("fn invalid() { for (let value in 1) {} }")));
    }

    @Test
    public void resolvesForOverAUserDefinedIterable() {
        final var source = parseUnit("""
                import zeron.collections.Step;
                class CounterIterator is zeron.collections.Iterator<Int> {
                    index: Int;
                    public constructor new;
                    public scoped mut next(): Step<Int> {
                        if (this.index >= 3) return Step<Int>.Done();
                        let value = this.index;
                        this.index = this.index + 1;
                        return Step.Yield(value);
                    }
                }
                class Counter is zeron.collections.Iterable<Int> {
                    public constructor new;
                    public iterator(): &zeron.collections.Iterator<Int> = CounterIterator.new(0);
                }
                fn sum(): Int {
                    let mut result = 0;
                    for (let value in Counter.new()) {
                        result += value;
                    }
                    return result;
                }
                """);

        CompiledStandardLibraryFixture.resolveUnits(List.of(source));
    }

    @Test
    public void rejectsSameNamedLocalIterableProtocol() {
        final var source = parse("""
                contract Iterator<T> {
                    next(): T;
                }
                contract Iterable<T> {
                    iterator(): &Iterator<T>;
                }
                class CounterIterator is Iterator<Int> {
                    public constructor new;
                    public next(): Int = 0;
                }
                class Counter is Iterable<Int> {
                    public constructor new;
                    public iterator(): &Iterator<Int> = CounterIterator.new();
                }
                fn invalid(): Unit {
                    for (let value in Counter.new()) {}
                }
                """);
        assertThrows(ResolutionError.class, () -> new ResolutionService().resolve(source));
    }

    @Test
    public void compilesForUserDefinedIterableWithBreakContinueAndSingleEvaluation() throws Exception {
        final var className =
                "IterableForGenerated" + UUID.randomUUID().toString().replace("-", "");
        final var classFile = Path.of("dist", className + ".class");
        final var declarations = parseUnit("""
                import zeron.collections.Step;
                class CounterIterator is zeron.collections.Iterator<Int> {
                    index: Int;
                    public constructor new;
                    public scoped mut next(): Step<Int> {
                        if (this.index >= 5) return Step<Int>.Done();
                        let value = this.index;
                        this.index = this.index + 1;
                        return Step.Yield(value);
                    }
                }
                class Counter is zeron.collections.Iterable<Int> {
                    public constructor new;
                    public iterator(): &zeron.collections.Iterator<Int> = CounterIterator.new(0);
                }
                class SingleIterator<T admits scoped> is zeron.collections.Iterator<T> {
                    value: T;
                    ready: Boolean;
                    public constructor new;
                    public scoped mut next(): Step<T> {
                        if (not this.ready) return Step<T>.Done();
                        this.ready = false;
                        return Step.Yield(this.value);
                    }
                }
                class Single<T> is zeron.collections.Iterable<T> {
                    value: T;
                    public constructor new;
                    public iterator(): &zeron.collections.Iterator<T> =
                        SingleIterator<T>.new(this.value, true);
                }
                let mut sourceCalls = 0;
                fn makeCounter(): zeron.collections.Iterable<Int> {
                    sourceCalls += 1;
                    return Counter.new();
                }
                fn sum(): Int {
                    let mut result = 0;
                    for (let value in makeCounter()) {
                        if (value == 1) continue;
                        if (value == 4) break;
                        result += value;
                    }
                    return result;
                }
                fn genericSum(): Int {
                    let mut result = 0;
                    for (let value in Single<Int>.new(7)) {
                        result += value;
                    }
                    return result;
                }
                fn getSourceCalls(): Int = sourceCalls;
                """);

        try {
            final var compiler =
                    CompiledStandardLibraryFixture.forCompilationUnits(List.of(declarations), className, "");
            compiler.resolve();
            compiler.compile();

            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                final var generated = loader.loadClass(className);
                assertEquals(5, generated.getMethod("sum").invoke(null));
                assertEquals(7, generated.getMethod("genericSum").invoke(null));
                assertEquals(1, generated.getMethod("getSourceCalls").invoke(null));
            }
        } finally {
            Files.deleteIfExists(classFile);
        }
    }

    @Test
    public void rejectsBreakAcrossLambdaBoundary() {
        final var statements = parse("""
                fn invalid() {
                    loop {
                        let action = () -> { break; };
                        break;
                    }
                }
                """);

        assertThrows(ResolutionError.class, () -> new ResolutionService().resolve(statements));
    }

    @Test
    public void valuelessReturnsAreUnitAndRejectNonUnitFunctions() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var className = "ValuelessReturnGenerated" + suffix;
        final var unitReturnerName = "UnitReturner" + suffix;
        final var classFile = Path.of("dist", className + ".class");
        final var statements = parse("""
                fn earlyReturn(): Unit {
                    return;
                }
                class %s {
                    public constructor new;
                    public stop(): Unit {
                        return;
                    }
                }
                fn methodReturn(): Unit {
                    let value = %s.new();
                    value.stop();
                    return;
                }
                """.formatted(unitReturnerName, unitReturnerName));

        try {
            final var compiler = CompiledStandardLibraryFixture.compilationService(statements, className);
            compiler.resolve();
            compiler.compile();

            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                final var generated = loader.loadClass(className);
                assertEquals(
                        "void",
                        generated.getMethod("earlyReturn").getReturnType().getName());
                assertEquals(
                        "void",
                        generated.getMethod("methodReturn").getReturnType().getName());
                assertNull(generated.getMethod("earlyReturn").invoke(null));
                assertNull(generated.getMethod("methodReturn").invoke(null));
            }
        } finally {
            Files.deleteIfExists(classFile);
            Files.deleteIfExists(Path.of("dist", unitReturnerName + ".class"));
        }

        assertThrows(ResolutionError.class, () -> new ResolutionService().resolve(parse("""
                fn invalid(): Int {
                    return;
                }
                """)));
    }

    @Test
    public void rejectsNonUnitBodiesThatCanFallOffTheEnd() {
        final var result = new ResolutionService().resolveWithDiagnostics(parse("""
                class Widget {
                    public constructor new;
                    public value(): Int {
                        let local = 1;
                    }
                }
                contract Broken {
                    default value(): Int {
                        let local = 1;
                    }
                }
                extension Int {
                    public fn broken(): Int {
                        let local = 1;
                    }
                }
                fn missing(): Int {
                    let local = 1;
                }
                fn conditional(value: Int): Int {
                    if (value > 0) return value;
                }
                fn valid(value: Int): Int {
                    if (value > 0) return value;
                    return 0;
                }
                fn validLoop(): Int {
                    loop {
                    }
                }
                fn unitFallThrough() {
                    let local = 1;
                }
                """));

        assertEquals(5, result.errors().size());
        assertTrue(
                result.errors().toString(),
                result.errors().stream()
                        .allMatch(error -> error.code().toString().equals("ZR2011")));
    }

    @Test
    public void allowsNonUnitBodiesThatEndInANonReturningExpression() {
        final var result = new ResolutionService().resolveWithDiagnostics(parse("""
                effect Failure {}
                fn fails(): Int performs Failure {
                    perform Failure.new();
                }
                fn callsFails(): Int performs Failure = fails();
                fn failsFromBothBranches(flag: Boolean): Int performs Failure {
                    if (flag) perform Failure.new();
                    else perform Failure.new();
                }
                """));

        assertTrue(result.errors().toString(), result.errors().isEmpty());
    }

    @Test
    public void continueTargetsTheCorrectPointForEachLoopKind() throws Exception {
        final var className = "ContinueGenerated" + UUID.randomUUID().toString().replace("-", "");
        final var classFile = Path.of("dist", className + ".class");
        final var statements = parse("""
                fn whileContinue(): Int {
                    let mut index = 0;
                    let mut total = 0;
                    while (index < 5) {
                        index += 1;
                        if (index == 3) continue;
                        total += index;
                    }
                    return total;
                }
                fn untilContinue(): Int {
                    let mut index = 0;
                    let mut total = 0;
                    until (index == 4) {
                        index += 1;
                        if (index == 2) continue;
                        total += index;
                    }
                    return total;
                }
                fn loopContinue(): Int {
                    let mut index = 0;
                    loop {
                        index += 1;
                        if (index < 3) continue;
                        break;
                    }
                    return index;
                }
                fn rangeContinue(): Int {
                    let mut total = 0;
                    for (let value in 1..5) {
                        if (value == 3) continue;
                        total += value;
                    }
                    return total;
                }
                fn arrayContinue(): Int {
                    let values: Array<Int> = [1, 2, 3, 4];
                    let mut total = 0;
                    for (let value in values) {
                        if (value == 2) continue;
                        total += value;
                    }
                    return total;
                }
                fn nestedContinue(): Int {
                    let mut total = 0;
                    for (let outer in 1..2) {
                        for (let inner in 1..3) {
                            if (inner == 2) continue;
                            total += outer * 10 + inner;
                        }
                    }
                    return total;
                }
                """);

        try {
            final var compiler = CompiledStandardLibraryFixture.compilationService(statements, className);
            compiler.resolve();
            compiler.compile();

            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                final var generated = loader.loadClass(className);
                assertEquals(12, generated.getMethod("whileContinue").invoke(null));
                assertEquals(8, generated.getMethod("untilContinue").invoke(null));
                assertEquals(3, generated.getMethod("loopContinue").invoke(null));
                assertEquals(12, generated.getMethod("rangeContinue").invoke(null));
                assertEquals(8, generated.getMethod("arrayContinue").invoke(null));
                assertEquals(68, generated.getMethod("nestedContinue").invoke(null));
            }
        } finally {
            Files.deleteIfExists(classFile);
        }
    }

    @Test
    public void rejectsContinueAcrossLambdaBoundary() {
        final var statements = parse("""
                fn invalid() {
                    loop {
                        let action = () -> { continue; };
                        break;
                    }
                }
                """);

        assertThrows(ResolutionError.class, () -> new ResolutionService().resolve(statements));
    }

    private static List<Stmt> parse(final String source) {
        return Parser.of(Scanner.from(source).scanTokens()).parse();
    }

    private static CompilationUnit parseUnit(final String source) {
        return Parser.of(Scanner.from(source).scanTokens()).parseCompilationUnit("ControlFlowTest.zn");
    }
}
