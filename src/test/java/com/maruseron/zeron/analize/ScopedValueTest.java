package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.ParseResult;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.compile.ZeronLibraryIndexBuilder;
import com.maruseron.zeron.domain.ZeronLibraryIndex;
import com.maruseron.zeron.scan.Scanner;

import org.junit.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class ScopedValueTest {
    @Test
    public void parsesScopedParametersAndReceiverMethods() {
        final var declarations = parse("""
                public class File {
                    public constructor new;
                    public scoped fn checksum(): Long = 0L;
                    public scoped fn view(): scoped Self = this;
                }
                fn inspect(file: scoped &File): Long = file.checksum();
                let sink: (scoped &File) -> Long = file -> file.checksum();
                """);

        final var file = (Stmt.ClassDecl) declarations.stream()
                .filter(Stmt.ClassDecl.class::isInstance)
                .findFirst()
                .orElseThrow();
        final var checksum = method(file, "checksum");
        final var view = method(file, "view");
        assertTrue(checksum.typeDescriptor().scopedReceiver());
        assertTrue(checksum.typeDescriptor().scopedResult() == false);
        assertTrue(view.typeDescriptor().scopedReceiver());
        assertTrue(view.typeDescriptor().scopedResult());
        assertTrue(checksum.typeDescriptor().scopedParameterFlags().isEmpty());
    }

    @Test
    public void acceptsSealedAliasesAndScopedCalls() {
        assertNoResolutionErrors("""
                class File {
                    public constructor new;
                    public scoped fn checksum(): Long = 0L;
                    public scoped fn view(): scoped Self = this;
                }
                fn inspect(file: scoped &File): Long {
                    let alias = file;
                    let view = file.view();
                    return alias.checksum() + view.checksum();
                }
                """);
    }

    @Test
    public void rejectsScopedLocalMutationAndUnscopedMemberUse() {
        assertResolutionError("""
                class File {
                    public constructor new;
                    public scoped fn checksum(): Long = 0L;
                    public size(): Long = 1;
                    public property length: Long;
                }
                fn inspect(file: scoped &File): Long {
                    var alias = file;
                    return alias.checksum();
                }
                """);
        assertResolutionError("""
                class File {
                    public constructor new;
                    public size(): Long = 1;
                }
                fn inspect(file: scoped &File): Long = file.size();
                """);
        assertResolutionError("""
                class File {
                    public constructor new;
                    public property length: Long;
                }
                fn inspect(file: scoped &File): Long = file.length;
                """);
    }

    @Test
    public void rejectsScopedEscapes() {
        assertResolutionError("""
                class File {
                    public constructor new;
                }
                fn leak(file: scoped &File): &File = file;
                """);
        assertResolutionError("""
                class File {
                    public constructor new;
                }
                fn pass(file: scoped &File): Unit {
                    consume(file);
                }
                fn consume(file: &File): Unit {}
                """);
        assertResolutionError("""
                class File {
                    public constructor new;
                    public size(): Long = 0L;
                    public scoped fn checksum(): Long = 0L;
                }
                let consume: (scoped &File) -> Long = file -> file.size();
                """);
        assertResolutionError("""
                class File {
                    public constructor new;
                    public scoped fn copy(): Self = this;
                }
                """);
    }

    @Test
    public void rejectsScopedResultsOutsideScopedMethods() {
        assertParseError("""
                class File {
                    public constructor new;
                    public view(): scoped Self = this;
                }
                """);
        assertParseError("""
                class File {
                    public constructor new;
                    public view(): scoped Option<Int> = null;
                }
                """);
    }

    @Test
    public void acceptsBranchJoinsThatShareOneOrigin() {
        assertNoResolutionErrors("""
                class File {
                    public constructor new;
                    public scoped fn checksum(): Long = 0L;
                }
                fn pick(file: scoped &File, first: Boolean): Long {
                    let chosen = if (first) then file else file;
                    return chosen.checksum();
                }
                fn choose(file: scoped &File, flag: Boolean): Long {
                    let chosen = match (flag) {
                        case true -> file;
                        case false -> file;
                    };
                    return chosen.checksum();
                }
                """);
    }

    @Test
    /// ZEP-0226: a cross-origin join is a local with a fresh token, and a mixed scoped/unscoped
    /// join promotes to the scoped origin. Both stay usable through a scoped member.
    public void joinsBranchOrigins() {
        assertNoResolutionErrors("""
                class File {
                    public constructor new;
                    public scoped fn checksum(): Long = 0L;
                }
                fn mix(left: scoped &File, right: scoped &File, first: Boolean): Long {
                    let chosen = if (first) then left else right;
                    return chosen.checksum();
                }
                """);
        assertNoResolutionErrors("""
                class File {
                    public constructor new;
                    public scoped fn checksum(): Long = 0L;
                }
                fn mix(left: scoped &File, right: scoped &File, flag: Boolean): Long {
                    let chosen = match (flag) {
                        case true -> left;
                        case false -> right;
                    };
                    return chosen.checksum();
                }
                """);
        assertNoResolutionErrors("""
                class File {
                    public constructor new;
                    public scoped fn checksum(): Long = 0L;
                }
                fn mix(file: scoped &File, other: &File, first: Boolean): Long {
                    let chosen = if (first) then file else other;
                    return chosen.checksum();
                }
                """);
    }

    @Test
    public void rejectsScopedEffectPayloads() {
        assertResolutionErrorContaining("""
                class File {
                    public constructor new;
                }
                effect Leak {
                    public property file: &File;
                }
                fn send(file: scoped &File): Unit performs Leak {
                    perform Leak.new(file);
                }
                """, "payload");
    }

    @Test
    public void rejectsCapturedScopedValuesInLambdas() {
        assertResolutionErrorContaining("""
                class File {
                    public constructor new;
                    public scoped fn checksum(): Long = 0L;
                }
                fn schedule(file: scoped &File): (Int) -> Long = value -> file.checksum();
                """, "captured by a lambda");
    }

    @Test
    public void acceptsLambdasThatDoNotCaptureScopedValues() {
        assertNoResolutionErrors("""
                class File {
                    public constructor new;
                    public scoped fn checksum(): Long = 0L;
                }
                fn schedule(): (Int) -> Long = value -> 1L;
                fn probe(): (scoped &File) -> Long = value -> value.checksum();
                """);
    }

    @Test
    public void acceptsScopedContractRequirementsDefaultsAndExtensions() {
        assertNoResolutionErrors("""
                contract Readable {
                    scoped fn checksum(): Long;
                    default scoped fn view(): scoped Self = this;
                    default description(): String = "readable";
                }
                class File is Readable {
                    public constructor new;
                    public scoped fn checksum(): Long = 0L;
                    public scoped fn view(): scoped Self = this;
                }
                extension File {
                    public scoped fn twice(): Long = this.checksum();
                }
                fn inspect(readable: scoped &Readable): Long = readable.checksum();
                """);
    }

    @Test
    public void acceptsStrengthenedScopedContractImplementations() {
        assertNoResolutionErrors("""
                contract Measurable {
                    area(): Long;
                }
                class File is Measurable {
                    public constructor new;
                    public scoped fn area(): Long = 0L;
                }
                """);
    }

    @Test
    public void rejectsWeakenedScopedContractImplementations() {
        assertResolutionError("""
                contract Readable {
                    scoped fn checksum(): Long;
                }
                class File is Readable {
                    public constructor new;
                    public checksum(): Long = 0L;
                }
                """);
    }

    @Test
    public void rejectsPlainSelfFromScopedContractDefaults() {
        assertResolutionErrorContaining("""
                contract Readable {
                    default scoped fn view(): Self = this;
                }
                """, "receiver-tied");
    }

    @Test
    public void rejectsReceiverTiedResultsThatDoNotComeFromThis() {
        assertResolutionErrorContaining("""
                class File {
                    public constructor new;
                }
                class Reader {
                    public constructor new;
                }
                extension File {
                    public scoped fn reader(): scoped &Reader = Reader.new();
                }
                """, "receiver-tied");
    }

    @Test
    public void rejectsScopedContractAndExtensionFormsOutsideTheSlice() {
        assertParseError("""
                contract Named {
                    scoped property name: String;
                }
                """);
        assertParseError("""
                contract Factory {
                    scoped static fn create(): Long;
                }
                """);
        assertNoResolutionErrors("""
                contract Box<T> {
                    scoped fn view(): Long;
                }
                """);
        assertNoResolutionErrors("""
                extension <T> Array<T> {
                    public scoped fn probe(): Long = 0L;
                }
                """);
        assertParseError("""
                class File {
                    public constructor new;
                }
                scoped extension File {
                    public fn size(): Long = 0L;
                }
                """);
    }

    @Test
    public void acceptsScopedReceiverBlocksAndSealsTheirReceiver() {
        assertNoResolutionErrors("""
                class File {
                    public constructor new;
                    public scoped fn size(): Long = 1L;
                }
                fn open<T>(file: &File, body: (scoped &File).() -> T): T = file.body();
                fn use(file: &File): Long = open(file) { size() };
                """);
        assertResolutionErrorContaining("""
                class File {
                    public constructor new;
                    public scoped fn size(): Long = 1L;
                }
                fn open<T>(file: &File, body: (scoped &File).() -> T): T = file.body();
                fn leak(file: &File): File = open(file) { this };
                """, "escapes through the return type");
        assertResolutionErrorContaining("""
                class File {
                    public constructor new;
                    public scoped fn size(): Long = 1L;
                    public plain(): Long = 0L;
                }
                fn open<T>(file: &File, body: (scoped &File).() -> T): T = file.body();
                fn use(file: &File): Long = open(file) { plain() };
                """, "Only 'scoped' members are callable on a scoped block receiver.");
        assertResolutionErrorContaining("""
                class File {
                    public constructor new;
                    public scoped fn size(): Long = 1L;
                }
                fn open<T>(file: &File, body: (scoped &File).() -> T): T = file.body();
                fn use(file: &File): Long {
                    let work: (scoped &File).() -> Long = () -> 1L;
                    return open(file, work);
                }
                """, "must be written inline at the call site");
        assertResolutionErrorContaining("""
                class File {
                    public constructor new;
                    public scoped fn size(): Long = 1L;
                }
                fn open<T>(file: &File, body: (scoped &File).() -> T): T = file.body();
                fn nested(file: &File): (() -> Long) = open(file) { () -> this.size() };
                """, "cannot be captured by a nested lambda");
    }

    @Test
    public void publishesReceiverMemberValuesAsScopedViews() {
        assertNoResolutionErrors("""
                class View {
                    public constructor new;
                }
                class Holder {
                    view: &View;
                    public constructor from(view: &View) = Holder.new(view);
                    public scoped fn peek(): scoped &View = this.view;
                }
                """);
        assertResolutionErrorContaining("""
                class View {
                    public constructor new;
                }
                fn makeView(): &View = View.new();
                class Holder {
                    view: &View;
                    public constructor from(view: &View) = Holder.new(view);
                    public scoped fn fresh(): scoped &View = makeView();
                }
                """, "must be derived from 'this'");
    }

    @Test
    public void libraryIndexRoundTripsScopedSignatureFlags() throws IOException {
        final var unit = parseWithDiagnostics("""
                package scoped;
                public class File {
                    public constructor new;
                    public scoped fn view(): scoped Self = this;
                }
                """).compilationUnit();
        final var index = ZeronLibraryIndexBuilder.fromCompilation(
                List.of(unit),
                _ -> "scoped",
                function -> function.typeDescriptor(),
                value -> value.type(),
                _ -> "scoped",
                "scoped",
                true);
        final var path = Path.of("target", "scoped-index-" + UUID.randomUUID() + ".bin");
        try {
            index.writeTo(path);
            final var loaded = ZeronLibraryIndex.readFrom(path);
            final var file = loaded.declarations().stream()
                    .filter(ZeronLibraryIndex.ClassExport.class::isInstance)
                    .map(ZeronLibraryIndex.ClassExport.class::cast)
                    .filter(exported -> exported.qualifiedName().equals("scoped.File"))
                    .findFirst()
                    .orElseThrow();
            final var view = file.methods().stream()
                    .filter(method -> method.name().equals("view"))
                    .findFirst()
                    .orElseThrow();
            assertTrue(view.signature().scopedReceiver());
            assertTrue(view.signature().scopedResult());
        } finally {
            Files.deleteIfExists(path);
        }
    }

    private static Stmt.Method method(final Stmt.ClassDecl declaration, final String name) {
        return declaration.methods().stream()
                .filter(method -> method.name().lexeme().equals(name))
                .findFirst()
                .orElseThrow();
    }

    private static void assertNoResolutionErrors(final String source) {
        final var result = new ResolutionService().resolveWithDiagnostics(parse(source));
        assertTrue(result.errors().toString(), result.errors().isEmpty());
    }

    private static void assertResolutionError(final String source) {
        final var result = new ResolutionService().resolveWithDiagnostics(parse(source));
        assertFalse(
                "Expected a resolution error for: " + source, result.errors().isEmpty());
    }

    private static void assertResolutionErrorContaining(final String source, final String fragment) {
        final var result = new ResolutionService().resolveWithDiagnostics(parse(source));
        final var messages = result.errors().toString();
        assertFalse(
                "Expected a resolution error for: " + source, result.errors().isEmpty());
        assertTrue("Expected an error containing '" + fragment + "' but got: " + messages, messages.contains(fragment));
    }

    private static void assertParseError(final String source) {
        final var result = parseWithDiagnostics(source);
        assertFalse(
                "Expected a parse error for: " + source, result.diagnostics().isEmpty());
    }

    private static ParseResult parseWithDiagnostics(final String source) {
        return Parser.of(Scanner.from(source).scanTokens()).parseCompilationUnitWithDiagnostics("test.zn");
    }

    private static List<Stmt> parse(final String source) {
        return parseWithDiagnostics(source).compilationUnit().declarations();
    }
}
