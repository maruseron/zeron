package com.maruseron.zeron.analize;

import com.maruseron.zeron.CompiledStandardLibraryFixture;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.domain.ResolutionError;
import com.maruseron.zeron.domain.ZeronLibraryIndex;
import com.maruseron.zeron.scan.Scanner;

import org.junit.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class ContractDerivationTest {
    @Test
    public void derivesEqAndHashableForProductsClassesSumsAndNewtypes() throws Exception {
        final var programName =
                "DerivationProgram" + UUID.randomUUID().toString().replace("-", "");
        final var source = """
                import zeron.lang.Eq;
                import zeron.lang.Hashable;
                public type Pair deriving Hashable = (left: Int, right: String);
                public class Record deriving Eq, Hashable {
                    first: Int;
                    second: String;
                }
                public class Node deriving Eq, Hashable {
                    value: Int;
                    next: Node?;
                }
                public type Choice deriving Hashable = Empty | Value(value: Int);
                public type Coordinates deriving Hashable = (left: Int, right: Int);
                public type CasePayload deriving Hashable = Left(value: Int) | Right(value: Int);
                public newtype UserId deriving Eq, Hashable = Int;
                fn same<T: Eq<T> admits mutable>(left: T, right: T): Boolean = left.eq(right);
                fn hash<T: Hashable<T> admits mutable>(value: T): Long = value.hash();
                fn equalRecords(): Boolean =
                    same(Record.new(7, "seven"), Record.new(7, "seven"));
                fn unequalRecords(): Boolean =
                    same(Record.new(7, "seven"), Record.new(8, "seven"));
                fn recordHash(): Long = hash(Record.new(7, "seven"));
                fn sameRecordHash(): Boolean =
                    hash(Record.new(7, "seven")) == hash(Record.new(7, "seven"));
                fn sameNodes(): Boolean =
                    same(Node.new(7, Node.new(8, null)), Node.new(7, Node.new(8, null)));
                fn nodeHash(): Long = hash(Node.new(7, Node.new(8, null)));
                fn pairHash(): Long = hash(Pair.new(7, "seven"));
                fn emptyHash(): Long = hash(Choice.Empty());
                fn valueHash(): Long = hash(Choice.Value(7));
                fn idHash(): Long = hash(UserId.new(7));
                fn coordinateOrder(): Boolean =
                    hash(Coordinates.new(7, 8)) != hash(Coordinates.new(8, 7));
                fn sumCaseSeeds(): Boolean =
                    hash(CasePayload.Left(7)) != hash(CasePayload.Right(7));
                """;
        final var compiler = CompiledStandardLibraryFixture.compilationService(parse(source), programName);
        try {
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                final var program = loader.loadClass(programName);
                assertTrue((Boolean) program.getMethod("equalRecords").invoke(null));
                assertFalse((Boolean) program.getMethod("unequalRecords").invoke(null));
                assertTrue((Long) program.getMethod("recordHash").invoke(null) != 0L);
                assertTrue((Boolean) program.getMethod("sameRecordHash").invoke(null));
                assertTrue((Boolean) program.getMethod("sameNodes").invoke(null));
                assertTrue((Long) program.getMethod("nodeHash").invoke(null) != 0L);
                assertTrue((Long) program.getMethod("pairHash").invoke(null) != 0L);
                assertTrue((Long) program.getMethod("emptyHash").invoke(null) != 0L);
                assertTrue((Long) program.getMethod("valueHash").invoke(null) != 0L);
                assertTrue((Long) program.getMethod("idHash").invoke(null) != 0L);
                assertTrue((Boolean) program.getMethod("coordinateOrder").invoke(null));
                assertTrue((Boolean) program.getMethod("sumCaseSeeds").invoke(null));
            }
        } finally {
            for (final var generated : List.of(
                    programName + ".class",
                    "Pair.class",
                    "Record.class",
                    "Node.class",
                    "Choice.class",
                    "Choice$$sum$Empty.class",
                    "Choice$$sum$Value.class",
                    "Coordinates.class",
                    "CasePayload.class",
                    "CasePayload$$sum$Left.class",
                    "CasePayload$$sum$Right.class",
                    "UserId.class")) {
                Files.deleteIfExists(Path.of("dist", generated));
            }
        }
    }

    @Test
    public void rejectsRedundantOrInconsistentDerivationRequests() {
        assertThrows(ResolutionError.class, () -> new ResolutionService().resolve(parse("""
                type Pair deriving Eq = (left: Int, right: Int);
                """)));
        assertThrows(ResolutionError.class, () -> new ResolutionService().resolve(parse("""
                class Record deriving Hashable {
                    value: Int;
                }
                """)));
        assertThrows(ResolutionError.class, () -> new ResolutionService().resolve(parse("""
                import zeron.lang.Eq;
                class Record is Eq deriving Eq {
                    public eq(other: Record): Boolean = true;
                }
                """)));
    }

    @Test
    public void exportsGenericNewtypeDerivationWithItsTypeParameters() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "genericderivationlib" + suffix;
        final var libraryOutput = Files.createTempDirectory(Path.of("target"), "generic-derived-library-");
        final var clientOutput = Files.createTempDirectory(Path.of("target"), "generic-derived-client-");
        try {
            final var library = parseUnit("library/Box.zn", """
                    package %s;
                    import zeron.lang.Eq as DerivableEq;
                    public newtype Box<T> deriving DerivableEq = T;
                    """.formatted(libraryPackage));
            final var libraryCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(library),
                    libraryPackage + ".Library",
                    libraryPackage,
                    List.of(),
                    true,
                    List.of(),
                    libraryOutput);
            libraryCompiler.resolve();
            libraryCompiler.compile();
            final var index = ZeronLibraryIndex.readFrom(
                    libraryOutput.resolve(com.maruseron.zeron.domain.ZeronVersions.API_INDEX_RELATIVE_PATH));
            final var derivedEq = index.declarations().stream()
                    .filter(ZeronLibraryIndex.WitnessExport.class::isInstance)
                    .map(ZeronLibraryIndex.WitnessExport.class::cast)
                    .filter(witness ->
                            witness.derived() && witness.contractType().name().equals("zeron.lang.Eq"))
                    .findFirst()
                    .orElseThrow();
            assertEquals(1, derivedEq.typeParameters().size());
            assertTrue(
                    derivedEq.targetType().toString(),
                    derivedEq.targetType() instanceof com.maruseron.zeron.domain.GenericDescriptor);

            final var client = parseUnit("client/Main.zn", """
                    package client;
                    import %s.Box;
                    import zeron.lang.Eq;
                    fn same<T: Eq<T> admits mutable>(left: T, right: T): Boolean = left.eq(right);
                    fn result(): Boolean = same(Box<Int>.new(7), Box<Int>.new(7));
                    """.formatted(libraryPackage));
            final var clientCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(client), "client.Main", "client", List.of(index), true, List.of(), clientOutput);
            clientCompiler.resolve();
            clientCompiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {
                        clientOutput.toUri().toURL(), libraryOutput.toUri().toURL()
                    },
                    getClass().getClassLoader())) {
                assertTrue((Boolean)
                        loader.loadClass("client.Main").getMethod("result").invoke(null));
            }
        } finally {
            deleteTree(clientOutput);
            deleteTree(libraryOutput);
        }
    }

    @Test
    public void resolvesQualifiedAndAliasedDerivingContracts() throws Exception {
        final var programName =
                "DerivedNameProgram" + UUID.randomUUID().toString().replace("-", "");
        final var source = """
                import zeron.lang.Eq as Same;
                import zeron.lang.Hashable;
                public newtype UserId deriving Same = Int;
                public newtype Meter deriving zeron.lang.Eq = Int;
                public data class Record(value: Int) deriving zeron.lang.Hashable {}
                fn idsEqual(): Boolean = UserId.new(7) == UserId.new(7);
                fn metersEqual(): Boolean = Meter.new(1) == Meter.new(1);
                """;
        final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                List.of(parseUnit("ContractDerivationTest.zn", source)), programName, "");
        try {
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                final var program = loader.loadClass(programName);
                assertTrue((Boolean) program.getMethod("idsEqual").invoke(null));
                assertTrue((Boolean) program.getMethod("metersEqual").invoke(null));
            }
        } finally {
            Files.deleteIfExists(Path.of("dist", programName + ".class"));
            Files.deleteIfExists(Path.of("dist", "UserId.class"));
            Files.deleteIfExists(Path.of("dist", "Meter.class"));
            Files.deleteIfExists(Path.of("dist", "Record.class"));
        }
    }

    @Test
    public void exportsOpaqueGenericRequirementsForSeparateCompilation() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "derivationlib" + suffix;
        final var libraryOutput = Files.createTempDirectory(Path.of("target"), "derived-library-");
        final var clientOutput = Files.createTempDirectory(Path.of("target"), "derived-client-");
        try {
            final var library = parseUnit("library/Box.zn", """
                        package %s;
                        import zeron.lang.Eq;
                        import zeron.lang.Hashable;
                        public class Box<T> deriving Eq, Hashable {
                            value: T;
                        }
                        """.formatted(libraryPackage));
            final var libraryCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(library),
                    libraryPackage + ".Library",
                    libraryPackage,
                    List.of(),
                    true,
                    List.of(),
                    libraryOutput);
            libraryCompiler.resolve();
            libraryCompiler.compile();
            final var index = ZeronLibraryIndex.readFrom(
                    libraryOutput.resolve(com.maruseron.zeron.domain.ZeronVersions.API_INDEX_RELATIVE_PATH));
            final var derivedHash = index.declarations().stream()
                    .filter(ZeronLibraryIndex.WitnessExport.class::isInstance)
                    .map(ZeronLibraryIndex.WitnessExport.class::cast)
                    .filter(witness ->
                            witness.derived() && witness.contractType().name().equals("zeron.lang.Hashable"))
                    .findFirst()
                    .orElseThrow();
            assertTrue(derivedHash.requirements().stream()
                    .anyMatch(requirement -> requirement.contractType().name().equals("zeron.lang.Hashable")));

            final var client = parseUnit("client/Main.zn", """
                        package client;
                        import %s.Box;
                        import zeron.lang.Hashable;
                        fn hashBox<T: Hashable<T> admits mutable>(value: T): Long = value.hash();
                        fn result(): Long = hashBox(Box<Int>.new(17));
                        """.formatted(libraryPackage));
            final var clientCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(client), "client.Main", "client", List.of(index), true, List.of(), clientOutput);
            clientCompiler.resolve();
            clientCompiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {
                        clientOutput.toUri().toURL(), libraryOutput.toUri().toURL()
                    },
                    getClass().getClassLoader())) {
                assertTrue((Long) loader.loadClass("client.Main")
                                .getMethod("result")
                                .invoke(null)
                        != 0L);
            }
        } finally {
            deleteTree(clientOutput);
            deleteTree(libraryOutput);
        }
    }

    private static List<com.maruseron.zeron.ast.Stmt> parse(final String source) {
        return Parser.of(Scanner.from(source, "ContractDerivationTest.zn").scanTokens())
                .parse();
    }

    private static CompilationUnit parseUnit(final String sourcePath, final String source) {
        return Parser.of(Scanner.from(source, sourcePath).scanTokens()).parseCompilationUnit(sourcePath);
    }

    private static void deleteTree(final Path root) throws IOException {
        if (!Files.exists(root)) return;
        try (var paths = Files.walk(root)) {
            for (final var path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }
}
