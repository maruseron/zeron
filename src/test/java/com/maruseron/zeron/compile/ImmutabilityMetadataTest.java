package com.maruseron.zeron.compile;

import com.maruseron.zeron.CompiledStandardLibraryFixture;

import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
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
import static org.junit.Assert.assertTrue;

/// Pinned deep-immutability facts across separate compilation (ZEP-0196 stage 4).
public final class ImmutabilityMetadataTest {
    @Test
    public void exportsFieldsAndTriStateFacts() throws Exception {
        final var output = outputDirectory("provider");
        try {
            final var unit = parse("Provider.zn", """
                    package immutability.provider;

                    public class Frozen {
                        public constructor new;
                    }

                    public class Bad {
                        view: &Frozen;
                        public constructor new;
                    }

                    public class Box<T> {
                        value: T;
                        public constructor new;
                    }

                    public class Defaults {
                        label: String = "default";
                        public constructor new;
                    }

                    public class Hidden {
                        view: &Frozen;
                        private constructor new;
                        public constructor from(view: &Frozen) = Hidden.new(view);
                    }
                    """);
            compile(List.of(unit), "immutability.provider.Provider", "immutability.provider",
                    List.of(), output);

            final var index = ZeronLibraryIndex.readFromDirectory(output);
            assertEquals(ZeronLibraryIndex.ImmutabilityState.IMMUTABLE,
                    classExport(index, "immutability.provider.Frozen").immutability().state());
            assertEquals(ZeronLibraryIndex.ImmutabilityState.NOT_IMMUTABLE,
                    classExport(index, "immutability.provider.Bad").immutability().state());

            final var box = classExport(index, "immutability.provider.Box");
            assertEquals(ZeronLibraryIndex.ImmutabilityState.CONDITIONAL,
                    box.immutability().state());
            final var requirement = box.immutability().requirements().getFirst();
            assertTrue(requirement instanceof ZeronLibraryIndex.ParameterRequirementExport);
            assertEquals(0, ((ZeronLibraryIndex.ParameterRequirementExport) requirement).index());

            // Initialized fields never appear in the canonical constructor signature.
            final var defaults = classExport(index, "immutability.provider.Defaults");
            assertTrue(defaults.fields().stream().anyMatch(field -> field.name().equals("label")));
            assertTrue(defaults.fields().stream().anyMatch(field -> field.name().equals("label")
                    && field.type() instanceof com.maruseron.zeron.domain.StringDescriptor));

            // A non-public canonical constructor no longer drops the field list or the
            // constructor parameters from the index.
            final var hidden = classExport(index, "immutability.provider.Hidden");
            assertFalse(hidden.canonicalConstructorPublic());
            assertEquals(1, hidden.canonicalConstructorParameters().size());
            assertTrue(hidden.fields().stream().anyMatch(field -> field.name().equals("view")));
            assertEquals(ZeronLibraryIndex.ImmutabilityState.NOT_IMMUTABLE,
                    hidden.immutability().state());
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void consumersUsePinnedFactsInsteadOfReDeriving() throws Exception {
        final var providerOutput = outputDirectory("consumer-provider");
        final var clientOutput = outputDirectory("consumer-client");
        final var rejectedOutput = outputDirectory("consumer-rejected");
        try {
            final var provider = parse("Provider.zn", """
                    package immutability.consumerprovider;

                    public class Frozen {
                        public constructor new;
                    }

                    public class Bad {
                        view: &Frozen;
                        public constructor new;
                    }

                    public class Box<T> {
                        value: T;
                        public constructor new;
                    }
                    """);
            compile(List.of(provider), "immutability.consumerprovider.Provider",
                    "immutability.consumerprovider", List.of(), providerOutput);
            final var index = ZeronLibraryIndex.readFromDirectory(providerOutput);

            final var accepted = parse("Client.zn", """
                    package immutability.client;
                    import immutability.consumerprovider.*;
                    fn freeze<T admits immutable>(value: T): T = value;
                    fn frozen(): Frozen = freeze(Frozen.new());
                    fn boxed(): Box<Int> = freeze(Box.new(1));
                    """);
            final var acceptedCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(accepted), "immutability.client.Client", "immutability.client",
                    List.of(index), false, List.of(), clientOutput);
            final var acceptedResult = acceptedCompiler.resolveWithDiagnostics();
            assertTrue(acceptedResult.errors().toString(), acceptedResult.errors().isEmpty());

            final var rejected = parse("Rejected.zn", """
                    package immutability.rejected;
                    import immutability.consumerprovider.*;
                    fn freeze<T admits immutable>(value: T): T = value;
                    fn bad(value: Bad): Bad = freeze(value);
                    fn badBox(value: Box<Bad>): Box<Bad> = freeze(value);
                    """);
            final var rejectedCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(rejected), "immutability.rejected.Rejected", "immutability.rejected",
                    List.of(index), false, List.of(), rejectedOutput);
            final var rejectedResult = rejectedCompiler.resolveWithDiagnostics();
            assertFalse("Expected pinned NOT_IMMUTABLE facts to reject the calls.",
                    rejectedResult.errors().isEmpty());
        } finally {
            deleteTree(providerOutput);
            deleteTree(clientOutput);
            deleteTree(rejectedOutput);
        }
    }

    @Test
    public void crossLibraryReferencesStayAsExternalRequirements() throws Exception {
        final var providerOutput = outputDirectory("edge-provider");
        final var holderOutput = outputDirectory("edge-holder");
        final var clientOutput = outputDirectory("edge-client");
        try {
            final var provider = parse("Provider.zn", """
                    package immutability.edgeprovider;
                    public class Frozen {
                        public constructor new;
                    }
                    """);
            compile(List.of(provider), "immutability.edgeprovider.Provider",
                    "immutability.edgeprovider", List.of(), providerOutput);
            final var providerIndex = ZeronLibraryIndex.readFromDirectory(providerOutput);

            final var holder = parse("Holder.zn", """
                    package immutability.edgeholder;
                    import immutability.edgeprovider.*;
                    public class Holder {
                        value: Frozen;
                        public constructor new;
                    }
                    """);
            compile(List.of(holder), "immutability.edgeholder.HolderApp",
                    "immutability.edgeholder", List.of(providerIndex), holderOutput);
            final var holderIndex = ZeronLibraryIndex.readFromDirectory(holderOutput);

            final var exportedHolder = classExport(holderIndex, "immutability.edgeholder.Holder");
            assertEquals(ZeronLibraryIndex.ImmutabilityState.CONDITIONAL,
                    exportedHolder.immutability().state());
            assertTrue(exportedHolder.immutability().requirements().getFirst()
                    instanceof ZeronLibraryIndex.ExternalRequirementExport);

            final var client = parse("Client.zn", """
                    package immutability.edgeclient;
                    import immutability.edgeholder.*;
                    import immutability.edgeprovider.*;
                    fn freeze<T admits immutable>(value: T): T = value;
                    fn holder(value: Holder): Holder = freeze(value);
                    """);
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(client), "immutability.edgeclient.Client", "immutability.edgeclient",
                    List.of(holderIndex, providerIndex), false, List.of(), clientOutput);
            final var result = compiler.resolveWithDiagnostics();
            assertTrue(result.errors().toString(), result.errors().isEmpty());
        } finally {
            deleteTree(providerOutput);
            deleteTree(holderOutput);
            deleteTree(clientOutput);
        }
    }

    @Test
    public void checkedImmutableCommitmentRoundTripsAndKeepsDerivedFacts() throws Exception {
        final var providerOutput = outputDirectory("checked-provider");
        final var clientOutput = outputDirectory("checked-client");
        final var rejectedOutput = outputDirectory("checked-rejected");
        try {
            final var provider = parse("Provider.zn", """
                    package immutability.checkedprovider;
                    public class Plain {
                        x: Int;
                        public constructor new;
                    }
                    public immutable class Checked {
                        x: Int;
                        public constructor new;
                    }
                    public class PlainBox<T> {
                        value: T;
                        public constructor new;
                    }
                    public immutable class Box<T> {
                        value: T;
                        public constructor new;
                    }
                    public class Mutable {
                        public constructor new;
                        public mut bump(): Unit = ();
                    }
                    """);
            compile(List.of(provider), "immutability.checkedprovider.Provider",
                    "immutability.checkedprovider", List.of(), providerOutput);
            final var index = ZeronLibraryIndex.readFromDirectory(providerOutput);

            final var plain = classExport(index, "immutability.checkedprovider.Plain");
            final var checked = classExport(index, "immutability.checkedprovider.Checked");
            assertFalse(plain.immutable());
            assertTrue(checked.immutable());
            assertEquals(plain.immutability(), checked.immutability());
            assertEquals(ZeronLibraryIndex.ImmutabilityState.IMMUTABLE,
                    checked.immutability().state());

            final var plainBox = classExport(index, "immutability.checkedprovider.PlainBox");
            final var box = classExport(index, "immutability.checkedprovider.Box");
            assertFalse(plainBox.immutable());
            assertTrue(box.immutable());
            assertEquals(plainBox.immutability(), box.immutability());
            assertEquals(ZeronLibraryIndex.ImmutabilityState.CONDITIONAL,
                    box.immutability().state());
            assertEquals(1, box.immutability().requirements().size());

            final var accepted = parse("Client.zn", """
                    package immutability.checkedclient;
                    import immutability.checkedprovider.*;
                    fn freeze<T admits immutable>(value: T): T = value;
                    fn accepted(checked: Checked, plain: Plain): Unit {
                        let a = freeze(checked);
                        let b = freeze(plain);
                        let c = freeze(Box<Int>.new(1));
                        let d = freeze(PlainBox<Int>.new(1));
                    }
                    """);
            final var acceptedCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(accepted), "immutability.checkedclient.Client", "immutability.checkedclient",
                    List.of(index), false, List.of(), clientOutput);
            final var acceptedResult = acceptedCompiler.resolveWithDiagnostics();
            assertTrue(acceptedResult.errors().toString(), acceptedResult.errors().isEmpty());

            final var rejected = parse("Rejected.zn", """
                    package immutability.checkedrejected;
                    import immutability.checkedprovider.*;
                    fn freeze<T admits immutable>(value: T): T = value;
                    fn bad(box: Box<Mutable>): Box<Mutable> = freeze(box);
                    """);
            final var rejectedCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(rejected), "immutability.checkedrejected.Rejected",
                    "immutability.checkedrejected", List.of(index), false, List.of(), rejectedOutput);
            final var rejectedResult = rejectedCompiler.resolveWithDiagnostics();
            assertFalse("Expected the conditional derived fact to reject Box<Mutable>.",
                    rejectedResult.errors().isEmpty());
        } finally {
            deleteTree(providerOutput);
            deleteTree(clientOutput);
            deleteTree(rejectedOutput);
        }
    }

    @Test
    public void addingImmutableModifierDoesNotChangeGeneratedClassBytes() throws Exception {
        final var plainOutput = outputDirectory("descriptor-plain");
        final var checkedOutput = outputDirectory("descriptor-checked");
        try {
            final var plain = parse("Point.zn", """
                    package immutability.descriptor;
                    public class Point {
                        x: Int;
                        public constructor new;
                    }
                    """);
            final var checked = parse("Point.zn", """
                    package immutability.descriptor;
                    public immutable class Point {
                        x: Int;
                        public constructor new;
                    }
                    """);
            compile(List.of(plain), "immutability.descriptor.DescriptorApp",
                    "immutability.descriptor", List.of(), plainOutput);
            compile(List.of(checked), "immutability.descriptor.DescriptorApp",
                    "immutability.descriptor", List.of(), checkedOutput);

            final var plainClasses = classBytes(plainOutput);
            final var checkedClasses = classBytes(checkedOutput);
            assertEquals(plainClasses.keySet(), checkedClasses.keySet());
            for (final var entry : plainClasses.entrySet()) {
                assertTrue("Generated class bytes changed for " + entry.getKey(),
                        java.util.Arrays.equals(entry.getValue(), checkedClasses.get(entry.getKey())));
            }
        } finally {
            deleteTree(plainOutput);
            deleteTree(checkedOutput);
        }
    }

    private static java.util.Map<String, byte[]> classBytes(final Path root) throws IOException {
        final var classes = new java.util.TreeMap<String, byte[]>();
        try (final var paths = Files.walk(root)) {
            for (final var path : paths.filter(Files::isRegularFile).toList()) {
                final var name = root.relativize(path).toString().replace('\\', '/');
                if (name.endsWith(".class")) classes.put(name, Files.readAllBytes(path));
            }
        }
        return classes;
    }

    private static void compile(final List<CompilationUnit> units, final String mainClassName,
                                final String packageName,
                                final List<ZeronLibraryIndex> libraries,
                                final Path output) throws IOException {
        final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(units, mainClassName, packageName,
                libraries, false, List.of(), output);
        compiler.resolve();
        compiler.compile();
    }

    private static ZeronLibraryIndex.ClassExport classExport(final ZeronLibraryIndex index,
                                                             final String qualifiedName) {
        return index.declarations().stream()
                .filter(ZeronLibraryIndex.ClassExport.class::isInstance)
                .map(ZeronLibraryIndex.ClassExport.class::cast)
                .filter(exported -> exported.qualifiedName().equals(qualifiedName))
                .findFirst().orElseThrow();
    }

    private static CompilationUnit parse(final String file, final String source) {
        final var parsed = Parser.of(Scanner.from(source).scanTokens())
                .parseCompilationUnitWithDiagnostics(file);
        if (!parsed.diagnostics().isEmpty()) {
            throw new AssertionError(parsed.diagnostics().toString());
        }
        return parsed.compilationUnit();
    }

    private static Path outputDirectory(final String prefix) throws IOException {
        return Files.createTempDirectory(Path.of("target"),
                "zeron-immutability-" + prefix + "-" + UUID.randomUUID() + "-");
    }

    private static void deleteTree(final Path root) throws IOException {
        if (!Files.exists(root)) return;
        try (final var paths = Files.walk(root)) {
            for (final var path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }
}
