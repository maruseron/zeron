package com.maruseron.zeron.analize;

import com.maruseron.zeron.CompiledStandardLibraryFixture;
import com.maruseron.zeron.api.PublicMemberCatalog;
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
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class ClassPatternStabilizationTest {
    @Test
    public void nestedClassPatternsCannotMakeACaseTotal() {
        final var source = """
                sealed contract Tree permits Node, Leaf {}
                class Node is Tree {
                    tail: Tree;
                    public constructor new;
                    public pattern uncons(rest: Tree) { rest = this.tail; }
                }
                class Leaf is Tree {
                    public constructor new;
                    public pattern uncons() { }
                }
                fn bad(tree: Tree): Int = match (tree) {
                    case Node.uncons(Node.uncons(_)) -> 1;
                    case Leaf.uncons() -> 2;
                };
                """;
        final var error = assertThrows(ResolutionError.class, () -> new ResolutionService().resolve(parse(source)));
        assertTrue(error.getMessage(), error.getMessage().contains("Non-exhaustive"));
        new ResolutionService()
                .resolve(parse(
                        source.replace("case Leaf.uncons() -> 2;", "case Leaf.uncons() -> 2;\n    case _ -> 0;")));
    }

    @Test
    public void appliedIdentityIsRefutableUnlessStaticallyIdentical() {
        final var error = assertThrows(ResolutionError.class, () -> new ResolutionService().resolve(parse("""
                class AppliedBox<T> {
                    public property value: T;
                    public constructor new;
                    public pattern unbox(out: T) { out = this.value; }
                }
                fn bad<reified T>(box: AppliedBox<T>): Int = match (box) {
                    case AppliedBox<Int>.unbox(value) -> 1;
                };
                """)));
        assertTrue(error.getMessage(), error.getMessage().contains("Non-exhaustive"));
        // A statically identical application is total for the scrutinee.
        new ResolutionService().resolve(parse("""
                class ExactBox<T> {
                    public property value: T;
                    public constructor new;
                    public pattern unbox(out: T) { out = this.value; }
                }
                fn total(box: ExactBox<Int>): Int = match (box) {
                    case ExactBox<Int>.unbox(value) -> value;
                };
                """));
    }

    @Test
    public void directNonGenericClassRootRequiresAPublicPatternAndTotality() {
        // A refutable named pattern cannot cover the root without a fallback.
        assertThrows(ResolutionError.class, () -> new ResolutionService().resolve(parse("""
                class OnlyPositive {
                    public property value: Int;
                    public constructor new;
                    public pattern positive(result: Int) when this.value > 0 { result = this.value; }
                }
                fn bad(box: OnlyPositive): Int = match (box) {
                    case OnlyPositive.positive(value) -> value;
                };
                """)));
        // A class without any public pattern keeps the literal-root behavior.
        assertThrows(ResolutionError.class, () -> new ResolutionService().resolve(parse("""
                class PlainBox {
                    public property value: Int;
                    public constructor new;
                }
                fn bad(box: PlainBox): Int = match (box) {
                    case PlainBox(0) -> 0;
                };
                """)));
    }

    @Test
    public void directClassRootRunsWhenTotal() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "directRoot" + suffix;
        final var className = packageName + ".PatternBox";
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-direct-root-");
        final var unit = Parser.of(
                        Scanner.from("""
                package %s;
                public class PatternBox {
                    public property value: Int;
                    public constructor new;
                    public pattern unbox(result: Int) { result = this.value; }
                }
                fn classify(box: PatternBox): Int = match (box) {
                    case PatternBox.unbox(value) -> value;
                };
                fn run(): Int = classify(PatternBox.new(42));
                """.formatted(packageName), "Main.zn").scanTokens())
                .parseCompilationUnit("Main.zn");
        final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                List.of(unit), packageName + ".Main", packageName, List.of(), true, List.of(), output);
        final var resolution = compiler.resolveWithDiagnostics();
        assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());
        final var compilation = compiler.compileWithDiagnostics();
        assertTrue(compilation.diagnostics().toString(), compilation.successful());
        try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                new java.net.URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
            final var main = loader.loadClass(packageName + ".Main");
            assertEquals(42, main.getMethod("run").invoke(null));
            assertTrue(loader.loadClass(className) != null);
        }
    }

    @Test
    public void publicPatternsAppearInMemberDiscoveryWithoutPrivateOnes() {
        final var unit = Parser.of(Scanner.from("""
                public class Widget {
                    public property size: Int;
                    public constructor new;
                    public pattern split(left: Int, right: Int) {
                        left = 0;
                        right = this.size;
                    }
                    private pattern hidden(value: Int) { value = this.size; }
                }
                """, "Widget.zn").scanTokens()).parseCompilationUnit("Widget.zn");
        final var resolution = new ResolutionService().resolveUnitsWithDiagnostics(List.of(unit));
        assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());
        final var catalog = PublicMemberCatalog.fromSource(resolution);
        final var view = catalog.findType("Widget").orElseThrow();
        final var patterns = view.directMembers().stream()
                .filter(member -> member.kind() == PublicMemberCatalog.MemberKind.PATTERN)
                .toList();
        assertEquals(1, patterns.size());
        assertEquals("split", patterns.getFirst().name());
        assertEquals("pattern:(Int,Int)", patterns.getFirst().canonicalSignature());
        assertEquals(2, patterns.getFirst().parameters().size());
        assertTrue(patterns.getFirst().signature().isEmpty());
        assertTrue(patterns.getFirst().returnType().isEmpty());
    }

    private static List<Stmt> parse(final String source) {
        return Parser.of(
                        Scanner.from(source, "ClassPatternStabilizationTest.zn").scanTokens())
                .parse();
    }
}
