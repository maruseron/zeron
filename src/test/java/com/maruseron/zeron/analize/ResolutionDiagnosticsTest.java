package com.maruseron.zeron.analize;

import com.maruseron.zeron.CompiledStandardLibraryFixture;

import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.compile.CompilationService;
import com.maruseron.zeron.diagnostic.DiagnosticHelp;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.scan.Scanner;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class ResolutionDiagnosticsTest {
    @Test
    public void reportsSelfRecursiveIntrinsicHelperOutsideTheStandardLibrary() {
        final var unit = Parser.of(Scanner.from("""
                fn allocateArray<T admits nullable + mutable>(size: Int): &Array<T> = allocateArray<T>(size);
                """).scanTokens()).parseCompilationUnit("src/collectionbuilders.zn");

        final var result = new ResolutionService().resolveUnitsWithDiagnostics(List.of(unit));

        assertEquals(1, result.errors().size());
        final var error = result.errors().getFirst();
        assertEquals("ZR2028", error.code().toString());
        assertTrue(error.message().contains("only calls itself"));
        assertTrue(error.message().contains("standard-library intrinsic"));
        assertEquals(List.of(new DiagnosticHelp(
                        "Allocate arrays with 'zeron.internal.generateArray(size, initializer)' "
                                + "or use a collection type such as 'ArrayList<T>'.")),
                error.helps());
    }

    @Test
    public void acceptsIntrinsicDeclarationInItsStandardLibraryPackage() {
        final var unit = Parser.of(Scanner.from("""
                package zeron.collections;

                fn allocateArray<T admits nullable + mutable>(size: Int): &Array<T> = allocateArray<T>(size);
                """).scanTokens()).parseCompilationUnit("zeron/collections/array_list.zn");

        final var result = new ResolutionService().resolveUnitsWithDiagnostics(List.of(unit));

        assertTrue(result.errors().isEmpty());
    }

    @Test
    public void acceptsIntrinsicSimpleNameForAnOrdinaryFunction() {
        final var unit = Parser.of(Scanner.from("""
                fn unwrapSome(value: Int): Int = value;
                """).scanTokens()).parseCompilationUnit("src/main.zn");

        final var result = new ResolutionService().resolveUnitsWithDiagnostics(List.of(unit));

        assertTrue(result.errors().isEmpty());
    }

    @Test
    public void reportsNullableMemberCallsWithAnActionableDiagnostic() {
        final var unit = Parser.of(Scanner.from("""
                class Widget {
                    public read(): Int = 1;
                }
                fn invalid(value: Widget?): Int = value.read();
                fn safe(value: Widget?): Int? = value?.read();
                """).scanTokens()).parseCompilationUnit("src/main.zn");

        final var result = new ResolutionService().resolveUnitsWithDiagnostics(List.of(unit));

        assertEquals(1, result.errors().size());
        assertEquals("ZR2013", result.errors().getFirst().code().toString());
        assertTrue(result.errors().getFirst().message().contains("nullable receiver"));
        assertTrue(result.errors().getFirst().message().contains("safe navigation"));
    }

    @Test
    public void reportsIndependentErrorsAfterAnInvalidImportWithoutReportingItsCascade() {
        final var unit = Parser.of(Scanner.from("""
                import zeron.lang.missing as unavailable;
                fn dependsOnUnavailableImport() {
                    unavailable();
                }
                fn wrong() {
                    let res = null;
                }
                """).scanTokens()).parseCompilationUnit(null);

        final var result = new ResolutionService().resolveUnitsWithDiagnostics(
                List.of(unit));

        assertEquals(2, result.errors().size());
        assertTrue(result.errors().get(0).message().contains("Unknown import target"));
        assertTrue(result.errors().get(1).message().contains("Cannot infer a type from a null value"));
        assertEquals("ZR2023", result.errors().get(1).code().toString());
        assertEquals(List.of(new DiagnosticHelp("Add an explicit nullable type annotation.")),
                result.errors().get(1).helps());
    }

    @Test
    public void collectsIndependentErrorsAndRestoresScopesBeforeContinuing() {
        final var statements = Parser.of(Scanner.from("""
                fn broken(): Int {
                    {
                        let hidden = 1;
                        return "wrong";
                    }
                }
                fn alsoBroken(): Int {
                    let bad: Int = "wrong";
                    return 2;
                }
                fn valid(): Int {
                    let local = 3;
                    return local;
                }
                """).scanTokens()).parse();
        final var hidden = ((Stmt.Var) ((Stmt.Block) ((Stmt.Function) statements.getFirst())
                .body().getFirst()).statements().getFirst()).name();
        final var validFunction = (Stmt.Function) statements.get(2);

        final var result = new ResolutionService().resolveWithDiagnostics(statements);

        assertEquals(2, result.errors().size());
        assertFalse(result.globalSymbolTable().containsSymbol(hidden));
        assertTrue(result.globalSymbolTable().containsFunction(validFunction.name()));
        assertEquals(TypeDescriptor.ofInt(),
                ((FunctionDescriptor) result.globalSymbolTable().getFunction(validFunction.name()).type())
                        .returnType());
    }

    @Test
    public void associatesDiagnosticsWithTheirCompilationUnitSourcePaths() {
        final var first = Parser.of(Scanner.from(
                "import zeron.lang.missingFirst as unavailableFirst;").scanTokens())
                .parseCompilationUnit("src/first.zn");
        final var second = Parser.of(Scanner.from(
                "import zeron.lang.missingSecond as unavailableSecond;").scanTokens())
                .parseCompilationUnit("src/second.zn");

        final var result = new ResolutionService().resolveUnitsWithDiagnostics(List.of(first, second));

        assertEquals(2, result.errors().size());
        assertEquals("src/first.zn", result.errors().get(0).primarySpan().sourcePath());
        assertEquals("src/second.zn", result.errors().get(1).primarySpan().sourcePath());
        assertEquals("ZR2003", result.errors().get(0).code().toString());
    }

    @Test
    public void locatesReturnTypeMismatchAtReturnedExpression() {
        final var source = "fn wrong(): Int = \"bad\";";
        final var unit = Parser.of(Scanner.from(source, "src/main.zn").scanTokens())
                .parseCompilationUnit("src/main.zn");

        final var result = new ResolutionService().resolveUnitsWithDiagnostics(List.of(unit));

        assertEquals(1, result.errors().size());
        assertEquals("src/main.zn", result.errors().getFirst().primarySpan().sourcePath());
        assertEquals(1, result.errors().getFirst().primarySpan().start().line());
        assertEquals(source.indexOf("\"bad\"") + 1,
                (int) result.errors().getFirst().primarySpan().start().column());
    }

    @Test
    public void locatesArraySlotMutationAtTheAssignmentOperator() {
        final var source = """
                fn fill(values: Array<Int>): Unit {
                    values[0] = 1;
                }
                """;
        final var unit = Parser.of(Scanner.from(source, "src/main.zn").scanTokens())
                .parseCompilationUnit("src/main.zn");

        final var result = new ResolutionService().resolveUnitsWithDiagnostics(List.of(unit));

        assertEquals(1, result.errors().size());
        assertEquals("ZR2012", result.errors().getFirst().code().toString());
        assertEquals(2, result.errors().getFirst().primarySpan().start().line());
        assertEquals(source.lines().toList().get(1).indexOf('=') + 1,
                (int) result.errors().getFirst().primarySpan().start().column());
    }

    @Test
    public void reportsUnresolvedStandaloneLambdaInsteadOfPassingItToCompilation() {
        final var source = "let f = x -> x + x;";
        final var unit = Parser.of(Scanner.from(source, "src/main.zn").scanTokens())
                .parseCompilationUnit("src/main.zn");

        final var result = new ResolutionService().resolveUnitsWithDiagnostics(List.of(unit));

        assertEquals(1, result.errors().size());
        assertEquals("Cannot infer the lambda's function type.", result.errors().getFirst().message());
        assertEquals("src/main.zn", result.errors().getFirst().primarySpan().sourcePath());
        assertEquals("ZR2023", result.errors().getFirst().code().toString());
        assertEquals(List.of(new DiagnosticHelp(
                        "Add an explicit function type annotation to the binding.")),
                result.errors().getFirst().helps());
    }

    @Test
    public void reportsGenericInferenceSeparatelyFromGeneralTypeInference() {
        final var unit = Parser.of(Scanner.from("""
                fn deferred<T>(): T? = null;
                fn useDeferred(): Unit {
                    let value = deferred();
                }
                """).scanTokens()).parseCompilationUnit("generic-inference.zn");

        final var result = new ResolutionService().resolveUnitsWithDiagnostics(List.of(unit));

        assertEquals(1, result.errors().size());
        assertEquals("ZR2022", result.errors().getFirst().code().toString());
        assertTrue(result.errors().getFirst().message().contains("Cannot infer type parameter"));
    }

    @Test
    public void formatsTypesInMissingWitnessDiagnostics() {
        final var unit = Parser.of(Scanner.from("""
                class Box<T> {}
                fn stringify(value: Box<Int>): String = "value=" + value;
                fn equal(left: Box<Int>, right: Box<Int>): Boolean = left == right;
                """).scanTokens()).parseCompilationUnit("witness-diagnostics.zn");
        final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                List.of(unit), "WitnessDiagnostics", "");

        final var messages = compiler.resolveWithDiagnostics().errors().stream()
                .map(error -> error.message())
                .toList();

        assertTrue(messages.contains("No Display witness is in scope for 'Box<Int>'."));
        assertTrue(messages.contains("No Eq witness is in scope for 'Box<Int>'."));
    }

    @Test
    public void distinguishesInvalidIterationSourceFromInvalidCollectionSink() {
        final var unit = Parser.of(Scanner.from("""
                fn badIterable(): Unit {
                    for (let item in 42) { }
                }
                fn badSink(): Unit {
                    let values = for item in [1] collect item into 0;
                }
                """).scanTokens()).parseCompilationUnit("iteration-protocols.zn");

        final var result = new ResolutionService().resolveUnitsWithDiagnostics(List.of(unit));

        assertEquals(2, result.errors().size());
        assertEquals("ZR2020", result.errors().get(0).code().toString());
        assertEquals("ZR2021", result.errors().get(1).code().toString());
    }

    @Test
    public void explainsHowToFixAnUnknownFunctionCall() {
        final var unit = Parser.of(Scanner.from("fn run(): Unit = append(1);", "src/main.zn").scanTokens())
                .parseCompilationUnit("src/main.zn");

        final var result = new ResolutionService().resolveUnitsWithDiagnostics(List.of(unit));

        assertEquals(1, result.errors().size());
        assertEquals("Unknown function 'append' in the current scope.",
                result.errors().getFirst().message());
        assertEquals(List.of(new DiagnosticHelp(
                        "Declare this function or import it from the package that provides it.")),
                result.errors().getFirst().helps());
    }

    @Test
    public void rejectsNumericSuffixesThatWereNotExplicitlyImported() {
        final var unit = Parser.of(Scanner.from("""
                class Meter {
                    value: String;
                    public constructor fromText(value: String) = Meter.new(value);
                    suffix m {
                        integer: string fromText;
                    }
                }
                fn run(): Unit {
                    let value = 5m;
                }
                """, "src/main.zn").scanTokens()).parseCompilationUnit("src/main.zn");

        final var result = new ResolutionService().resolveUnitsWithDiagnostics(List.of(unit));

        assertEquals(1, result.errors().size());
        assertEquals("Unknown or unimported numeric literal suffix 'm'.",
                result.errors().getFirst().message());
    }

    @Test
    public void routesSplitDeclarationDiagnosticsToTheirDedicatedCodes() {
        assertReportsCode("let value: Int;", "ZR2034");
        assertReportsCode("""
                public data class Point(x: Int, y: Int) deriving Eq {}
                """, "ZR2033");
        assertReportsCode("""
                contract Sized {
                    size(): Int;
                }
                class Empty is Sized {}
                """, "ZR2032");
        assertReportsCode("""
                class Ordinary {}
                fn bad(handler: Int ~> {Ordinary}): Int = 1;
                """, "ZR2029");
        assertReportsCode("fn same<T>(left: T, right: T): Boolean = left == right;", "ZR2031");
        assertReportsCode("""
                fn label(value: Int): String = match (value) {
                    case 1.5 -> "decimal";
                    case _ -> "other";
                };
                """, "ZR2042");
    }

    private static void assertReportsCode(final String source, final String code) {
        final var unit = Parser.of(Scanner.from(source, "src/main.zn").scanTokens())
                .parseCompilationUnit("src/main.zn");

        final var result = new ResolutionService().resolveUnitsWithDiagnostics(List.of(unit));

        assertTrue(source + " -> " + result.errors(), result.errors().stream()
                .anyMatch(error -> error.code().toString().equals(code)));
    }
}
