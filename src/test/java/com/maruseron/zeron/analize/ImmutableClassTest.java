package com.maruseron.zeron.analize;

import com.maruseron.zeron.CompiledStandardLibraryFixture;
import com.maruseron.zeron.ZeronVersions;
import com.maruseron.zeron.ast.ParseResult;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.diagnostic.Diagnostic;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.domain.ZeronLibraryIndex;
import com.maruseron.zeron.scan.Scanner;
import org.junit.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/// ZEP-0260: checked immutable class declarations.
public final class ImmutableClassTest {
    @Test
    public void parsesCanonicalModifierOrderAndPreservesContextualIdentifiers() {
        final var declarations = parse("""
                public immutable class Point {
                    x: Int;
                    public constructor new;
                }
                public immutable data class Coordinate(x: Int, y: Int) {}
                public immutable once class Stream {
                    public constructor new;
                }
                public immutable scoped class View<T admits scoped> {
                    value: T;
                    private constructor new;
                }
                public immutable scoped once class OnceView<T admits scoped> {
                    value: T;
                    private constructor new;
                }
                class Holder {
                    immutable: Int;
                    public constructor new;
                }
                fn run(): Int {
                    let immutable = 1;
                    return immutable;
                }
                """);
        final var point = findClass(declarations, "Point");
        assertTrue(point.immutable());
        assertNotNull(point.immutableModifier());
        assertEquals("immutable", point.immutableModifier().lexeme());
        assertTrue(findClass(declarations, "Coordinate").immutable());
        assertTrue(findClass(declarations, "Coordinate").dataClass());
        assertTrue(findClass(declarations, "Stream").immutable());
        assertTrue(findClass(declarations, "Stream").onceConstructors());
        assertTrue(findClass(declarations, "View").immutable());
        assertTrue(findClass(declarations, "View").scopedConstructors());
        assertTrue(findClass(declarations, "OnceView").immutable());
        assertTrue(findClass(declarations, "OnceView").onceConstructors());
        assertTrue(findClass(declarations, "OnceView").scopedConstructors());
        assertFalse(findClass(declarations, "Holder").immutable());
    }

    @Test
    public void acceptsImmutableOrdinaryAndDataClassShapes() {
        assertNoResolutionErrors("""
                class Point {
                    x: Int;
                    y: Int;
                    public constructor new;
                }
                public immutable class Origin {
                    point: Point;
                    name: String;
                    public constructor new;
                }
                """);
        final var result = resolveWithStandardLibrary("""
                public immutable data class Coordinate(x: Int, y: Int) {}
                """);
        assertTrue(result.errors().toString(), result.errors().isEmpty());
    }

    @Test
    public void acceptsConditionalGenericsAndKeepsAdmissibilityDerived() {
        assertNoResolutionErrors("""
                fn freeze<T admits immutable>(value: T): T = value;
                public immutable class Box<T> {
                    value: T;
                    public constructor new;
                }
                public immutable class Bounded<T admits immutable> {
                    value: T;
                    public constructor new;
                }
                fn accepted(box: Box<Int>): Box<Int> = freeze(box);
                fn bounded(): Bounded<Int> = freeze(Bounded<Int>.new(1));
                """);
        assertResolutionErrorContaining("""
                fn freeze<T admits immutable>(value: T): T = value;
                public immutable class Box<T> {
                    value: T;
                    public constructor new;
                }
                class Mutable {
                    value: Int;
                    public constructor new;
                    public mut bump(): Unit = ();
                }
                fn rejected(box: Box<Mutable>): Box<Mutable> = freeze(box);
                """, "type argument 'Mutable' is not deeply immutable");
        assertResolutionErrorContaining("""
                public immutable class Bounded<T admits immutable> {
                    value: T;
                    public constructor new;
                }
                class Mutable {
                    value: Int;
                    public constructor new;
                    public mut bump(): Unit = ();
                }
                fn rejected(value: Mutable): Unit {
                    let box = Bounded<Mutable>.new(value);
                }
                """, "admits immutable type arguments only");
    }

    @Test
    public void acceptsOpenContractSurfaceWhileUpcastLosesFact() {
        assertNoResolutionErrors("""
                contract Shape {
                    area(): Int;
                }
                public immutable class Square is Shape {
                    side: Int;
                    public constructor new;
                    public area(): Int = this.side * this.side;
                }
                fn freeze<T admits immutable>(value: T): T = value;
                fn concrete(square: Square): Square = freeze(square);
                """);
        assertResolutionErrorContaining("""
                contract Shape {
                    area(): Int;
                }
                public immutable class Square is Shape {
                    side: Int;
                    public constructor new;
                    public area(): Int = this.side * this.side;
                }
                fn freeze<T admits immutable>(value: T): T = value;
                fn upcast(shape: Shape): Shape = freeze(shape);
                """, "open contract");
    }

    @Test
    public void acceptsStaticMembersAndFreshComputedMutableResults() {
        assertNoResolutionErrors("""
                public immutable class Settings {
                    value: Int;
                    public constructor new;
                    public property values: Array<Int> {
                        get = [1, 2, 3];
                    }
                    public static fn defaults(): Array<Int> = [1, 2, 3];
                }
                """);
    }

    @Test
    public void rejectsRefutationsAtModifierWithRelatedCauseLocations() {
        assertCheckedImmutableError("""
                public immutable class Bad {
                    values: Array<Int>;
                    public constructor new;
                }
                """, "field 'values'", 1, 8);
        assertCheckedImmutableError("""
                public immutable class Bad {
                    public constructor new;
                    public mut bump(): Unit = ();
                }
                """, "member 'bump' is mutating", 1, 8);
        assertCheckedImmutableError("""
                public immutable class Bad {
                    public constructor new;
                    public mut property value: Int {
                        get = 1;
                        set(next) = ();
                    }
                }
                """, "property 'value' is writable", 1, 8);
        assertCheckedImmutableError("""
                public immutable class Bad {
                    public constructor new;
                    public view(): &Self = this;
                }
                """, "member 'view' exposes a mutable view", 1, 8);
        assertCheckedImmutableDiagnostic(
                resolveWithStandardLibrary("""
                        public immutable data class Bad(value: Array<Int>) {}
                        """),
                "component 'value'", 1, 8);
    }

    @Test
    public void rejectsDuplicateMisplacedAndUnsupportedModifierTargets() {
        assertParseError("public immutable immutable class Bad {}");
        assertParseError("public immutable once immutable class Bad {}");
        assertParseError("public once immutable class Bad {}");
        assertParseError("public scoped immutable class Bad {}");
        assertParseError("public immutable effect Failure {}");
        assertParseError("public immutable external class Thing = \"java.lang.Object\" {}");
        assertParseError("public immutable newtype Positive = Int;");
        assertParseError("public immutable contract Marker { f(): Int; }");
        assertParseError("public immutable type Pair = (a: Int, b: Int);");
        assertParseError("public immutable type Choice = First | Second;");
    }

    @Test
    public void indexRecordsOnlyCommitmentFlagAndKeepsDerivedFacts() throws IOException {
        assertEquals(38, ZeronVersions.API_INDEX_SCHEMA_VERSION);
        final var plain = parseWithDiagnostics("""
                package commitments;
                public class Point {
                    x: Int;
                    public constructor new;
                }
                public class Box<T> {
                    value: T;
                    public constructor new;
                }
                """);
        final var checked = parseWithDiagnostics("""
                package commitments;
                public immutable class Point {
                    x: Int;
                    public constructor new;
                }
                public immutable class Box<T> {
                    value: T;
                    public constructor new;
                }
                """);
        assertTrue(plain.diagnostics().toString(), plain.diagnostics().isEmpty());
        assertTrue(checked.diagnostics().toString(), checked.diagnostics().isEmpty());
        final var plainIndex = index(plain);
        final var checkedIndex = index(checked);
        final var plainPoint = findExport(plainIndex, "commitments.Point");
        final var checkedPoint = findExport(checkedIndex, "commitments.Point");
        assertFalse(plainPoint.immutable());
        assertTrue(checkedPoint.immutable());
        assertEquals(plainPoint.immutability(), checkedPoint.immutability());
        assertEquals(ZeronLibraryIndex.ImmutabilityState.IMMUTABLE,
                checkedPoint.immutability().state());
        final var plainBox = findExport(plainIndex, "commitments.Box");
        final var checkedBox = findExport(checkedIndex, "commitments.Box");
        assertFalse(plainBox.immutable());
        assertTrue(checkedBox.immutable());
        assertEquals(plainBox.immutability(), checkedBox.immutability());
        assertEquals(ZeronLibraryIndex.ImmutabilityState.CONDITIONAL,
                checkedBox.immutability().state());
        assertEquals(1, checkedBox.immutability().requirements().size());

        final var path = Path.of("target", "immutable-class-index-" + UUID.randomUUID() + ".bin");
        try {
            checkedIndex.writeTo(path);
            final var loaded = ZeronLibraryIndex.readFrom(path);
            assertTrue(findExport(loaded, "commitments.Point").immutable());
            assertTrue(findExport(loaded, "commitments.Box").immutable());
            assertEquals(checkedBox.immutability(), findExport(loaded, "commitments.Box").immutability());
        } finally {
            Files.deleteIfExists(path);
        }
    }

    @Test
    public void classWithoutModifierKeepsExistingDerivedBehavior() {
        assertNoResolutionErrors("""
                fn freeze<T admits immutable>(value: T): T = value;
                public class Point {
                    x: Int;
                    y: Int;
                    public constructor new;
                }
                fn use(): Point = freeze(Point.new(1, 2));
                """);
    }

    private static ZeronLibraryIndex index(final ParseResult parsed) {
        final var unit = parsed.compilationUnit();
        return ZeronLibraryIndex.fromCompilation(List.of(unit),
                _ -> "commitments", function -> function.typeDescriptor(),
                value -> value.type(), _ -> "commitments", "commitments", true,
                name -> switch (name) {
                    case "commitments.Point" ->
                            ZeronLibraryIndex.ImmutabilityFactExport.IMMUTABLE;
                    case "commitments.Box" -> ZeronLibraryIndex.ImmutabilityFactExport.conditional(
                            List.of(new ZeronLibraryIndex.ParameterRequirementExport(0)));
                    default -> null;
                });
    }

    private static ZeronLibraryIndex.ClassExport findExport(final ZeronLibraryIndex index,
                                                             final String name) {
        return index.declarations().stream()
                .filter(ZeronLibraryIndex.ClassExport.class::isInstance)
                .map(ZeronLibraryIndex.ClassExport.class::cast)
                .filter(exported -> exported.qualifiedName().equals(name))
                .findFirst().orElseThrow();
    }

    private static void assertCheckedImmutableError(final String source,
                                                    final String expectedCause,
                                                    final int line,
                                                    final int column) {
        final var parsed = parseWithDiagnostics(source);
        assertTrue(parsed.diagnostics().toString(), parsed.diagnostics().isEmpty());
        assertCheckedImmutableDiagnostic(new ResolutionService().resolveUnitsWithDiagnostics(
                List.of(parsed.compilationUnit())), expectedCause, line, column);
    }

    private static void assertCheckedImmutableDiagnostic(final ResolutionResult result,
                                                         final String expectedCause,
                                                         final int line,
                                                         final int column) {
        final var diagnostic = result.errors().stream()
                .filter(error -> error.code().equals(
                        DiagnosticCatalog.CHECKED_IMMUTABILITY_NOT_SATISFIED.code()))
                .findFirst().orElseThrow(() -> new AssertionError(result.errors().toString()));
        assertEquals(line, diagnostic.primarySpan().start().line());
        assertEquals(column, diagnostic.primarySpan().start().column().intValue());
        assertTrue("Expected related label for '" + expectedCause + "' in " + diagnostic.labels(),
                diagnostic.labels().stream().anyMatch(label -> label.message().contains(expectedCause)));
        assertTrue(diagnostic.message(), diagnostic.message().contains("does not satisfy deep immutability"));
    }

    private static ResolutionResult resolveWithStandardLibrary(final String source) {
        final var parsed = parseWithDiagnostics(source);
        assertTrue(parsed.diagnostics().toString(), parsed.diagnostics().isEmpty());
        return CompiledStandardLibraryFixture.compilationService(
                parsed.compilationUnit().declarations(), "ImmutableClassProgram")
                .resolveWithDiagnostics();
    }

    private static Stmt.ClassDecl findClass(final List<Stmt> declarations, final String name) {
        return declarations.stream()
                .filter(Stmt.ClassDecl.class::isInstance)
                .map(Stmt.ClassDecl.class::cast)
                .filter(declaration -> declaration.name().lexeme().equals(name))
                .findFirst().orElseThrow();
    }

    private static List<Stmt> parse(final String source) {
        final var parsed = parseWithDiagnostics(source);
        assertTrue(parsed.diagnostics().toString(), parsed.diagnostics().isEmpty());
        return parsed.compilationUnit().declarations();
    }

    private static ParseResult parseWithDiagnostics(final String source) {
        return Parser.of(Scanner.from(source, "Test.zn").scanWithDiagnostics())
                .parseCompilationUnitWithDiagnostics("Test.zn");
    }

    private static void assertParseError(final String source) {
        final var parsed = parseWithDiagnostics(source);
        assertFalse("Expected parse error for:\n" + source, parsed.diagnostics().isEmpty());
    }

    private static void assertNoResolutionErrors(final String source) {
        final var parsed = parseWithDiagnostics(source);
        assertTrue(parsed.diagnostics().toString(), parsed.diagnostics().isEmpty());
        final var result = new ResolutionService().resolveUnitsWithDiagnostics(
                List.of(parsed.compilationUnit()));
        assertTrue(result.errors().toString(), result.errors().isEmpty());
    }

    private static void assertResolutionErrorContaining(final String source, final String expected) {
        final var parsed = parseWithDiagnostics(source);
        assertTrue(parsed.diagnostics().toString(), parsed.diagnostics().isEmpty());
        final var result = new ResolutionService().resolveUnitsWithDiagnostics(
                List.of(parsed.compilationUnit()));
        assertTrue("Expected error containing '" + expected + "' but got: " + result.errors(),
                result.errors().stream().anyMatch(error -> error.message().contains(expected)));
    }
}
