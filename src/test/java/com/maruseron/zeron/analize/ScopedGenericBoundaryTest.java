package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.ParseResult;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.scan.Scanner;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/// The version-1 rejection boundary from ZEP-0162: scoped markers are declaration attributes, so
/// every generic, array, type-parameter, and host position rejects them with a targeted message.
public final class ScopedGenericBoundaryTest {
    @Test
    public void rejectsScopedTypesInTypeArgumentPositions() {
        // ZEP-0202: a qualified argument parses, and a declaration that did not opt in rejects it
        // during resolution. The first slice is a single-slot container, so the marker must be
        // admitted by the container's type parameter.
        assertResolutionErrorContaining("""
                class Box<T> {
                    public constructor new;
                }
                fn take(box: Box<scoped &File>): Unit = ();
                """, "does not admit a scoped type argument");
        assertResolutionErrorContaining("""
                class Box<T> {
                    public constructor new;
                }
                fn take(box: Box<Box<scoped &File>>): Unit = ();
                """, "does not admit a scoped type argument");
    }

    @Test
    public void rejectsScopedGenericInstantiations() {
        assertParseDiagnosticContaining("""
                class Box<T> {
                    public constructor new;
                }
                fn take(box: scoped Box<&File>): Unit = ();
                """, "scoped generic instantiation");
        assertParseDiagnosticContaining("""
                class Box<T> {
                    public constructor new;
                }
                fn take(box: scoped &Box<&File>): Unit = ();
                """, "scoped generic instantiation");
    }

    @Test
    public void rejectsScopedArrays() {
        assertParseDiagnosticContaining("""
                fn take(items: scoped Array<&File>): Unit = ();
                """, "scoped array");
        assertParseDiagnosticContaining("""
                fn take(items: scoped &Array<&File>): Unit = ();
                """, "scoped array");
    }

    @Test
    public void rejectsScopedTypeParameters() {
        assertParseDiagnosticContaining("""
                fn take<T>(value: scoped T): Unit = ();
                """, "scoped type parameter");
    }

    @Test
    public void rejectsScopedFunctionTypes() {
        assertParseDiagnosticContaining("""
                fn take(callback: scoped (Int) -> Int): Unit = ();
                """, "scoped function type");
        assertParseDiagnosticContaining("""
                class File {
                    public constructor new;
                    public scoped fn view(): scoped () -> &File = null;
                }
                """, "scoped function type");
    }

    @Test
    public void rejectsScopedTypesInHostSignatures() {
        assertParseDiagnosticContaining("""
                external fn apply(file: scoped &File): Unit;
                """, "external (host) signature");
        assertParseDiagnosticContaining("""
                external fn read(): scoped &File;
                """, "external (host) signature");
        assertParseDiagnosticContaining("""
                external class Loader = "example.Loader" {
                    public constructor new(file: scoped &File);
                }
                """, "external (host) signature");
    }

    @Test
    public void rejectsScopedMarkersOutsideDeclarationPositions() {
        assertParseDiagnosticContaining("""
                let value: scoped Int = 1;
                """, "only valid on a parameter, a receiver, or a scoped method result");
        assertParseDiagnosticContaining("""
                class File {
                    public constructor new;
                }
                fn view(): scoped &File = null;
                """, "only valid on a parameter, a receiver, or a scoped method result");
    }

    @Test
    public void keepsConcreteScopedParametersInsideGenericFunctions() {
        assertNoResolutionErrors("""
                class File {
                    public constructor new;
                    public scoped fn size(): Long = 1L;
                }
                fn open<T>(file: &File, body: (scoped &File).() -> T): T = file.body();
                fn inspect<T>(file: scoped &File, value: T): Long = file.size();
                fn use(file: &File): String = open(file) { "done" };
                """);
    }

    @Test
    public void keepsExistingGenericReceiverMethodRejections() {
        assertParseError("""
                class Box<T> {
                    public constructor new;
                    public scoped fn size(): Long = 0L;
                }
                """);
        assertParseError("""
                contract Box<T> {
                    scoped fn size(): Long;
                }
                """);
        assertParseError("""
                extension <T> Array<T> {
                    public scoped fn size(): Long = 0L;
                }
                """);
    }

    private static void assertResolutionErrorContaining(final String source, final String fragment) {
        final var result = new ResolutionService().resolveWithDiagnostics(
                parse(source).compilationUnit().declarations());
        final var messages = result.errors().toString();
        assertFalse("Expected a resolution error for: " + source, result.errors().isEmpty());
        assertTrue("Expected an error containing '" + fragment + "' but got: " + messages,
                messages.contains(fragment));
    }

    private static void assertNoResolutionErrors(final String source) {
        final var result = new ResolutionService().resolveWithDiagnostics(
                parse(source).compilationUnit().declarations());
        assertTrue(result.errors().toString(), result.errors().isEmpty());
    }

    private static void assertParseError(final String source) {
        assertFalse("Expected a parse error for: " + source, parse(source).diagnostics().isEmpty());
    }

    private static void assertParseDiagnosticContaining(final String source, final String fragment) {
        final var diagnostics = parse(source).diagnostics();
        assertFalse("Expected a parse diagnostic for: " + source, diagnostics.isEmpty());
        assertTrue("Expected a diagnostic containing '" + fragment + "' but got: " + diagnostics,
                diagnostics.stream().anyMatch(diagnostic -> diagnostic.message().contains(fragment)));
    }

    private static ParseResult parse(final String source) {
        return Parser.of(Scanner.from(source).scanTokens())
                .parseCompilationUnitWithDiagnostics("test.zn");
    }
}
