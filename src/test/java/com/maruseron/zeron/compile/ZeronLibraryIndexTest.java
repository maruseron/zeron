package com.maruseron.zeron.compile;

import com.maruseron.zeron.CompiledStandardLibraryFixture;
import com.maruseron.zeron.analize.ResolutionService;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.ast.StandardLibrary;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.domain.AnnotationTarget;
import com.maruseron.zeron.domain.ArrayDescriptor;
import com.maruseron.zeron.domain.ResolutionError;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.ZeronLibraryIndex;
import com.maruseron.zeron.domain.ZeronLibraryJar;
import com.maruseron.zeron.domain.ZeronVersions;
import com.maruseron.zeron.scan.Scanner;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class ZeronLibraryIndexTest {
    @Test
    public void preservesAdtAnnotationTargetsAcrossLibraryIndexes() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "adtannotationlibrary" + suffix;
        final var libraryOutput = Files.createTempDirectory(Path.of("target"), "zeron-adt-annotation-library-");
        final var library = parse("Library.zn", """
                package %s;
                public annotation Meta(value: String) on PRODUCT, PRODUCT_COMPONENT,
                    SUM, SUM_CASE, NEWTYPE;
                @Meta("product")
                public type Pair = (@Meta("left") left: Int, @Meta("right") right: Int);
                @Meta("sum")
                public type Choice = @Meta("none") None | @Meta("some") Some(value: Int);
                @Meta("identifier")
                public newtype Id = Int;
                """.formatted(libraryPackage));
        try {
            deleteTree(Path.of("dist"));
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(library),
                    libraryPackage + ".Library",
                    libraryPackage,
                    List.of(),
                    true,
                    List.of(),
                    libraryOutput);
            compiler.resolve();
            compiler.compile();

            final var index = ZeronLibraryIndex.readFromDirectory(libraryOutput);
            final var applications = index.declarations().stream()
                    .filter(ZeronLibraryIndex.AnnotationApplicationExport.class::isInstance)
                    .map(ZeronLibraryIndex.AnnotationApplicationExport.class::cast)
                    .toList();
            assertTrue(applications.stream()
                    .anyMatch(application -> application.target() == AnnotationTarget.PRODUCT
                            && application.targetName().endsWith(".Pair")));
            assertTrue(applications.stream()
                    .anyMatch(application -> application.target() == AnnotationTarget.PRODUCT_COMPONENT
                            && application.targetName().endsWith(".Pair.left")));
            assertTrue(applications.stream()
                    .anyMatch(application -> application.target() == AnnotationTarget.SUM
                            && application.targetName().endsWith(".Choice")));
            assertTrue(applications.stream()
                    .anyMatch(application -> application.target() == AnnotationTarget.SUM_CASE
                            && application.targetName().endsWith(".Choice.Some")));
            assertTrue(applications.stream()
                    .anyMatch(application -> application.target() == AnnotationTarget.NEWTYPE
                            && application.targetName().endsWith(".Id")));

            final var indexedUnits = ZeronLibraryIndexBuilder.toCompilationUnits(index, "library");
            assertTrue(indexedUnits.stream()
                    .flatMap(unit -> unit.annotationSites().stream())
                    .anyMatch(site -> site.target() == AnnotationTarget.PRODUCT_COMPONENT));
            assertTrue(indexedUnits.stream()
                    .flatMap(unit -> unit.annotationSites().stream())
                    .anyMatch(site -> site.target() == AnnotationTarget.SUM_CASE));
        } finally {
            deleteTree(Path.of("dist"));
            deleteTree(libraryOutput);
        }
    }

    @Test
    public void preservesAnnotationDefinitionsAndApplicationsAcrossLibraryIndexes() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "annotationlibrary" + suffix;
        final var clientPackage = "annotationclient" + suffix;
        final var libraryOutput = Files.createTempDirectory(Path.of("target"), "zeron-annotation-library-");
        final var clientOutput = Files.createTempDirectory(Path.of("target"), "zeron-annotation-client-");
        final var library = parse("Library.zn", """
                package %s;
                public annotation Label(value: String, attempts: Int = 2)
                    on CLASS, FUNCTION, METHOD, PARAMETER;
                @Label("library", attempts = 3)
                public fn api(): Unit {}
                @Label("entity")
                public class Entity {
                    @Label("operation")
                    public run(@Label("input") value: String): Unit {}
                }
                """.formatted(libraryPackage));
        final var client = parse("Main.zn", """
                package %s;
                import %s.Label;
                @Label("client")
                public fn api(): Unit {}
                """.formatted(clientPackage, libraryPackage));
        try {
            deleteTree(Path.of("dist"));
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

            final var index = ZeronLibraryIndex.readFromDirectory(libraryOutput);
            final var annotationDefinition = index.declarations().stream()
                    .filter(ZeronLibraryIndex.AnnotationDeclarationExport.class::isInstance)
                    .map(ZeronLibraryIndex.AnnotationDeclarationExport.class::cast)
                    .findFirst()
                    .orElseThrow();
            assertEquals(libraryPackage + ".Label", annotationDefinition.qualifiedName());
            assertEquals(2, annotationDefinition.parameters().size());
            final var libraryApplication = index.declarations().stream()
                    .filter(ZeronLibraryIndex.AnnotationApplicationExport.class::isInstance)
                    .map(ZeronLibraryIndex.AnnotationApplicationExport.class::cast)
                    .filter(application -> application.targetName().endsWith(".api"))
                    .findFirst()
                    .orElseThrow();
            assertEquals(libraryPackage + ".Label", libraryApplication.annotationQualifiedName());
            assertEquals(
                    "library",
                    ((com.maruseron.zeron.domain.AnnotationConstant.StringValue)
                                    libraryApplication.arguments().getFirst().value())
                            .value());

            final var indexedUnits = ZeronLibraryIndexBuilder.toCompilationUnits(index, "library");
            assertTrue(indexedUnits.stream()
                    .anyMatch(unit ->
                            unit.declarations().stream().anyMatch(Stmt.AnnotationDeclaration.class::isInstance)));
            assertTrue(indexedUnits.stream()
                    .flatMap(unit -> unit.annotationSites().stream())
                    .anyMatch(site -> site.applications().stream()
                            .anyMatch(application ->
                                    libraryPackage.concat(".Label").equals(application.resolvedName()))));
            assertTrue(indexedUnits.stream()
                    .flatMap(unit -> unit.annotationSites().stream())
                    .anyMatch(site -> site.target() == AnnotationTarget.PARAMETER
                            && site.targetName().endsWith(".Entity.run")));

            deleteTree(Path.of("dist"));
            final var clientCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(client),
                    clientPackage + ".Main",
                    clientPackage,
                    List.of(index),
                    true,
                    List.of(),
                    clientOutput);
            clientCompiler.resolve();
            clientCompiler.compile();
        } finally {
            deleteTree(Path.of("dist"));
            deleteTree(clientOutput);
            deleteTree(libraryOutput);
        }
    }

    @Test
    public void preservesPublicDocumentationInLibraryIndexAndOmitsPrivateDocumentation() throws Exception {
        final var packageName = "documentation" + UUID.randomUUID().toString().replace("-", "");
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-doc-library-");
        final var unit = parse("Library.zn", """
                package %s;
                /// Public API summary.
                /// Additional details.
                public fn documented(value: Int): Int = value;
                /// Internal note.
                fn privateFunction(): Unit {}
                /// Pair documentation.
                public type Pair = (
                    /// Left component documentation.
                    left: Int,
                    right: Int
                );
                /// Status documentation.
                public type Status = Ready
                /// Busy case documentation.
                | Busy;
                /// Namespace documentation.
                namespace Tools {
                    /// Tool documentation.
                    public fn run(): Unit {}
                }
                /// Service documentation.
                public class Service {
                    /// Starts the service.
                    public start(): Unit {}
                }
                /// Runnable contract documentation.
                public contract Runnable {
                    /// Runs the operation.
                    run(): Unit;
                }
                public extension Int {
                    /// Returns the fixed value.
                    public fn documented(): Int = 1;
                }
                """.formatted(packageName));
        try {
            assertEquals(
                    "Public API summary.\nAdditional details.",
                    unit.documentation()
                            .get(
                                    unit.declarations().getFirst() instanceof Stmt.Function function
                                            ? function.name()
                                            : null));
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(unit), packageName + ".Library", packageName, List.of(), true, List.of(), output);
            compiler.resolve();
            compiler.compile();

            final var index = ZeronLibraryIndex.readFromDirectory(output);
            assertEquals(
                    "Public API summary.\nAdditional details.",
                    index.documentationByQualifiedName().get(packageName + ".documented"));
            assertFalse(index.documentationByQualifiedName().containsKey(packageName + ".privateFunction"));
            assertEquals(
                    "Left component documentation.",
                    index.documentationByQualifiedName().get(packageName + ".Pair.left"));
            assertEquals(
                    "Busy case documentation.",
                    index.documentationByQualifiedName().get(packageName + ".Status.Busy"));
            assertEquals(
                    "Namespace documentation.",
                    index.documentationByQualifiedName().get(packageName + ".Tools"));
            assertEquals(
                    "Tool documentation.", index.documentationByQualifiedName().get(packageName + ".Tools.run"));
            assertEquals(
                    "Starts the service.", index.documentationByQualifiedName().get(packageName + ".Service.start"));
            assertEquals(
                    "Runs the operation.", index.documentationByQualifiedName().get(packageName + ".Runnable.run"));
            assertEquals(
                    "Returns the fixed value.",
                    index.documentationByQualifiedName().get(packageName + ".Int.documented"));
            final var indexedUnits = ZeronLibraryIndexBuilder.toCompilationUnits(index, "library");
            assertTrue(indexedUnits.stream()
                    .anyMatch(indexedUnit ->
                            indexedUnit.documentation().containsValue("Public API summary.\nAdditional details.")));
        } finally {
            deleteTree(output);
            deleteTree(Path.of("dist"));
        }
    }

    @Test
    public void preservesGenericAdmissibilityMarkersInLibraryIndexes() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "markerlibrary" + suffix;
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-marker-library-");
        final var unit = parse("Library.zn", """
                package %s;
                public effect Failure {}
                public fn nullable<T admits nullable>(value: T): T = value;
                public fn raised<E admits effect>(value: E): E performs E = value;
                public fn mutable<T admits mutable>(value: T): T = value;
                """.formatted(packageName));
        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(unit), packageName + ".Library", packageName, List.of(), true, List.of(), output);
            compiler.resolve();
            compiler.compile();

            final var index = ZeronLibraryIndex.readFromDirectory(output);
            final var functions = index.declarations().stream()
                    .filter(ZeronLibraryIndex.FunctionExport.class::isInstance)
                    .map(ZeronLibraryIndex.FunctionExport.class::cast)
                    .toList();
            final var nullable = functions.stream()
                    .filter(function -> function.qualifiedName().equals(packageName + ".nullable"))
                    .findFirst()
                    .orElseThrow()
                    .signature()
                    .typeParameters()
                    .getFirst();
            final var effect = functions.stream()
                    .filter(function -> function.qualifiedName().equals(packageName + ".raised"))
                    .findFirst()
                    .orElseThrow()
                    .signature()
                    .typeParameters()
                    .getFirst();
            final var mutable = functions.stream()
                    .filter(function -> function.qualifiedName().equals(packageName + ".mutable"))
                    .findFirst()
                    .orElseThrow()
                    .signature()
                    .typeParameters()
                    .getFirst();
            assertTrue(nullable.admitsNullableArguments());
            assertFalse(nullable.isEffectKind());
            assertFalse(effect.admitsNullableArguments());
            assertTrue(effect.isEffectKind());
            assertFalse(mutable.admitsNullableArguments());
            assertFalse(mutable.isEffectKind());
            assertTrue(mutable.admitsMutableArguments());
        } finally {
            deleteTree(output);
        }
    }

    @Test
    public void separatelyCompiledClientUsesPublicSumFromLibraryIndex() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "sumlibrary" + suffix;
        final var clientPackage = "sumclient" + suffix;
        final var libraryRoot = Files.createTempDirectory(Path.of("target"), "zeron-sum-library-");
        final var library = parse("Library.zn", """
                package %s;
                public type Choice<T> = Some(value: T) | Empty;
                """.formatted(libraryPackage));
        final var client = parse("Main.zn", """
                package %s;
                import %s.*;
                fn run(): Int = match (Choice.Some(42)) {
                    case Choice.Some(value) -> value;
                    case Choice.Empty() -> 0;
                };
                """.formatted(clientPackage, libraryPackage));
        try {
            deleteTree(Path.of("dist"));
            final var libraryCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(library), libraryPackage + ".Library", libraryPackage);
            libraryCompiler.resolve();
            libraryCompiler.compile();
            copyTree(Path.of("dist"), libraryRoot);
            final var libraryIndex = ZeronLibraryIndex.readFromDirectory(libraryRoot);
            assertTrue(libraryIndex.declarations().stream().anyMatch(ZeronLibraryIndex.SumExport.class::isInstance));

            deleteTree(Path.of("dist"));
            final var clientCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(client), clientPackage + ".Main", clientPackage, List.of(libraryIndex));
            clientCompiler.resolve();
            clientCompiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.classLoader(Path.of("dist"), libraryRoot)) {
                assertEquals(
                        42,
                        loader.loadClass(clientPackage + ".Main")
                                .getMethod("run")
                                .invoke(null));
            }
        } finally {
            deleteTree(Path.of("dist"));
            deleteTree(libraryRoot);
        }
    }

    @Test
    public void separatelyCompiledClientUsesImportedClassNumericLiteralSuffix() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "suffixlibrary" + suffix;
        final var clientPackage = "suffixclient" + suffix;
        final var libraryOutput = Files.createTempDirectory(Path.of("target"), "zeron-suffix-library-");
        final var clientOutput = Files.createTempDirectory(Path.of("target"), "zeron-suffix-client-");
        final var library = parse("Library.zn", """
                package %s;
                public class Meter {
                    public property value: Float;
                    public constructor ofFloat(value: Float) = Meter.new(value);
                    suffix m {
                        decimal: ofFloat;
                    }
                }
                public class LiteralText {
                    public property value: String;
                    public constructor fromLiteralText(value: String) = LiteralText.new(value);
                    suffix n {
                        integer: string fromLiteralText;
                    }
                }
                """.formatted(libraryPackage));
        final var client = parse("Main.zn", """
                package %s;
                import suffix %s.Meter.m as mm;
                import suffix %s.LiteralText.n;
                fn value(): Float = 6.7mm.value;
                fn large(): String = 9223372036854775808n.value;
                fn radix(): String = 0xFF_FFn.value;
                """.formatted(clientPackage, libraryPackage, libraryPackage));

        try {
            final var libraryCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(library),
                    libraryPackage + ".Library",
                    libraryPackage,
                    List.of(),
                    false,
                    List.of(),
                    libraryOutput);
            libraryCompiler.resolve();
            libraryCompiler.compile();
            final var libraryIndex = ZeronLibraryIndex.readFromDirectory(libraryOutput);
            final var exported = libraryIndex.declarations().stream()
                    .filter(ZeronLibraryIndex.ClassExport.class::isInstance)
                    .map(ZeronLibraryIndex.ClassExport.class::cast)
                    .filter(declaration -> declaration.qualifiedName().equals(libraryPackage + ".Meter"))
                    .findFirst()
                    .orElseThrow();
            assertEquals("m", exported.literalSuffixes().getFirst().name());
            assertEquals(
                    "ofFloat",
                    exported.literalSuffixes().getFirst().factories().getFirst().constructorName());

            final var clientCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(client),
                    clientPackage + ".Main",
                    clientPackage,
                    List.of(libraryIndex),
                    false,
                    List.of(),
                    clientOutput);
            clientCompiler.resolve();
            clientCompiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.classLoader(clientOutput, libraryOutput)) {
                assertEquals(
                        6.7,
                        loader.loadClass(clientPackage + ".Main")
                                .getMethod("value")
                                .invoke(null));
                final var program = loader.loadClass(clientPackage + ".Main");
                assertEquals("9223372036854775808", program.getMethod("large").invoke(null));
                assertEquals("0xFF_FF", program.getMethod("radix").invoke(null));
            }
        } finally {
            deleteTree(clientOutput);
            deleteTree(libraryOutput);
        }
    }

    @Test
    public void separatelyCompiledClientUsesPublicProductAndItsEquality() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "productlibrary" + suffix;
        final var clientPackage = "productclient" + suffix;
        final var libraryRoot = Files.createTempDirectory(Path.of("target"), "zeron-product-library-");
        final var library = parse("Library.zn", """
                package %s;
                public type Pair<A, B> = (left: A, right: B);
                """.formatted(libraryPackage));
        final var client = parse("Main.zn", """
                package %s;
                import %s.Pair;
                fn right(): String = Pair<Int, String>.new(42, "answer").right;
                fn equal(): Boolean =
                    Pair<Int, Int>.new(7, 9) == Pair<Int, Int>.new(7, 9);
                """.formatted(clientPackage, libraryPackage));
        try {
            deleteTree(Path.of("dist"));
            final var libraryCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(library), libraryPackage + ".Library", libraryPackage);
            libraryCompiler.resolve();
            libraryCompiler.compile();
            copyTree(Path.of("dist"), libraryRoot);
            final var libraryIndex = ZeronLibraryIndex.readFromDirectory(libraryRoot);
            final var product = libraryIndex.declarations().stream()
                    .filter(ZeronLibraryIndex.ProductExport.class::isInstance)
                    .map(ZeronLibraryIndex.ProductExport.class::cast)
                    .findFirst()
                    .orElseThrow();
            assertEquals(
                    List.of("left", "right"),
                    product.components().stream()
                            .map(ZeronLibraryIndex.ProductComponentExport::name)
                            .toList());

            deleteTree(Path.of("dist"));
            final var clientCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(client), clientPackage + ".Main", clientPackage, List.of(libraryIndex));
            clientCompiler.resolve();
            clientCompiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.classLoader(Path.of("dist"), libraryRoot)) {
                final var program = loader.loadClass(clientPackage + ".Main");
                assertEquals("answer", program.getMethod("right").invoke(null));
                assertEquals(true, program.getMethod("equal").invoke(null));
            }
        } finally {
            deleteTree(Path.of("dist"));
            deleteTree(libraryRoot);
        }
    }

    @Test
    public void separatelyCompiledClientUsesDelegatedWitnessMethodFromLibraryIndex() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "displaylibrary" + suffix;
        final var clientPackage = "displayclient" + suffix;
        final var libraryRoot = Files.createTempDirectory(Path.of("target"), "zeron-display-library-");
        final var library = parse("Library.zn", """
                package %s;
                public contract Display {
                    toString(): String;
                }
                public class Box {
                    public constructor new;
                    public toString(): String = "from library";
                }
                delegating witness Display for Box {}
                """.formatted(libraryPackage));
        final var client = parse("Main.zn", """
                package %s;
                import %s.*;
                fn stringify<T: Display admits mutable>(value: T): String = value.toString();
                fn run(): String = stringify(Box.new());
                """.formatted(clientPackage, libraryPackage));
        try {
            deleteTree(Path.of("dist"));
            final var libraryCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(library), libraryPackage + ".Library", libraryPackage, List.of(), false);
            libraryCompiler.resolve();
            libraryCompiler.compile();
            copyTree(Path.of("dist"), libraryRoot);
            final var libraryIndex = ZeronLibraryIndex.readFromDirectory(libraryRoot);
            final var witness = libraryIndex.declarations().stream()
                    .filter(ZeronLibraryIndex.WitnessExport.class::isInstance)
                    .map(ZeronLibraryIndex.WitnessExport.class::cast)
                    .findFirst()
                    .orElseThrow();
            assertEquals("toString", witness.methods().getFirst().requirementName());
            assertTrue(witness.methods().getFirst().helperJvmOwner().contains(libraryPackage));

            deleteTree(Path.of("dist"));
            final var clientCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(client), clientPackage + ".Main", clientPackage, List.of(libraryIndex), false);
            clientCompiler.resolve();
            clientCompiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.classLoader(Path.of("dist"), libraryRoot)) {
                assertEquals(
                        "from library",
                        loader.loadClass(clientPackage + ".Main")
                                .getMethod("run")
                                .invoke(null));
            }
        } finally {
            deleteTree(Path.of("dist"));
            deleteTree(libraryRoot);
        }
    }

    @Test
    public void separatelyCompiledClientUsesNumericOperatorWitnessFromLibraryIndex() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "numericlibrary" + suffix;
        final var clientPackage = "numericclient" + suffix;
        final var libraryRoot = Files.createTempDirectory(Path.of("target"), "zeron-numeric-library-");
        final var library = parse("Library.zn", """
                package %s;
                import zeron.lang.Additive;
                import zeron.lang.Multiplicative;
                import zeron.lang.Negatable;
                import zeron.lang.Subtractive;
                import zeron.numeric.Integer;
                import zeron.numeric.Numeric;
                public class Vector {
                    public property value: Int;
                    public constructor new;
                }
                witness Additive<Vector> for Vector {
                    fn add(other: Vector): Vector = Vector.new(this.value + other.value);
                }
                witness Subtractive<Vector> for Vector {
                    fn subtract(other: Vector): Vector = Vector.new(this.value - other.value);
                }
                witness Multiplicative<Vector> for Vector {
                    fn multiply(other: Vector): Vector = Vector.new(this.value * other.value);
                }
                witness Negatable<Vector> for Vector {
                    fn negate(): Vector = Vector.new(-this.value);
                }
                witness Numeric<Vector> for Vector {
                    fn abs(): Vector = Vector.new(this.value.abs());
                    fn signum(): Vector = Vector.new(this.value.signum());
                    static fn fromInteger(value: Integer): Vector = Vector.new(value.toIntExact());
                }
                """.formatted(libraryPackage));
        final var client = parse("Main.zn", """
                package %s;
                import %s.*;
                import zeron.numeric.Numeric;
                fn subtract<T: Numeric<T> admits mutable>(left: T, right: T): T = left - right;
                fn run(): Int = subtract(Vector.new(5), Vector.new(2)).value;
                """.formatted(clientPackage, libraryPackage));
        try {
            deleteTree(Path.of("dist"));
            final var libraryCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(library), libraryPackage + ".Library", libraryPackage);
            libraryCompiler.resolve();
            libraryCompiler.compile();
            copyTree(Path.of("dist"), libraryRoot);
            final var libraryIndex = ZeronLibraryIndex.readFromDirectory(libraryRoot);
            assertTrue(libraryIndex.declarations().stream()
                    .filter(ZeronLibraryIndex.WitnessExport.class::isInstance)
                    .map(ZeronLibraryIndex.WitnessExport.class::cast)
                    .anyMatch(witness -> witness.contractType().name().equals("zeron.numeric.Numeric")));

            deleteTree(Path.of("dist"));
            final var clientCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(client), clientPackage + ".Main", clientPackage, List.of(libraryIndex));
            clientCompiler.resolve();
            clientCompiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.classLoader(Path.of("dist"), libraryRoot)) {
                assertEquals(
                        3,
                        loader.loadClass(clientPackage + ".Main")
                                .getMethod("run")
                                .invoke(null));
            }
        } finally {
            deleteTree(Path.of("dist"));
            deleteTree(libraryRoot);
        }
    }

    @Test
    public void separatelyCompiledClientUsesDefaultWitnessWithoutImportingTargetType() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "defaultwitnesslibrary" + suffix;
        final var clientPackage = "defaultwitnessclient" + suffix;
        final var libraryRoot = Files.createTempDirectory(Path.of("target"), "zeron-default-witness-library-");
        final var library = parse("Library.zn", """
                package %s;
                public contract Label<T> {
                    label(): String;
                }
                public class Box {
                    public constructor new;
                }
                default witness Label<Box> for Box {
                    fn label(): String = "box";
                }
                public fn box(): Box = Box.new();
                """.formatted(libraryPackage));
        final var client = parse("Main.zn", """
                package %s;
                import %s.Label;
                import %s.box;
                fn labelOf<T: Label<T>>(value: T): String = value.label();
                fn run(): String = labelOf(box());
                """.formatted(clientPackage, libraryPackage, libraryPackage));
        try {
            deleteTree(Path.of("dist"));
            final var libraryCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(library), libraryPackage + ".Library", libraryPackage);
            libraryCompiler.resolve();
            libraryCompiler.compile();
            copyTree(Path.of("dist"), libraryRoot);
            final var libraryIndex = ZeronLibraryIndex.readFromDirectory(libraryRoot);

            deleteTree(Path.of("dist"));
            final var clientCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(client), clientPackage + ".Main", clientPackage, List.of(libraryIndex));
            clientCompiler.resolve();
            clientCompiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.classLoader(Path.of("dist"), libraryRoot)) {
                assertEquals(
                        "box",
                        loader.loadClass(clientPackage + ".Main")
                                .getMethod("run")
                                .invoke(null));
            }
        } finally {
            deleteTree(Path.of("dist"));
            deleteTree(libraryRoot);
        }
    }

    @Test
    public void separatelyCompiledClientUsesClassDeclaredHktImplementationFromLibraryIndex() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "hktlibrary" + suffix;
        final var clientPackage = "hktclient" + suffix;
        final var libraryRoot = Files.createTempDirectory(Path.of("target"), "zeron-hkt-library-");
        final var library = parse("Library.zn", """
                package %s;
                import zeron.control.Functor;
                public class Box<T admits mutable> is Functor<Box<_>> {
                    public property value: T;
                    implementation Functor<Box<_>> {
                        fn map<A, B>(this: Box<A>, transform: (A) -> B): Box<B> =
                            Box.new(transform(this.value));
                    }
                }
                """.formatted(libraryPackage));
        final var client = parse("Main.zn", """
                package %s;
                import %s.Box;
                import zeron.control.Functor;
                fn mapValue<F<_>: Functor<F>, A, B>(
                    source: F<A>, transform: (A) -> B
                ): F<B> = source.map(transform);
                fn run(): Int {
                    let mapped = mapValue<Box<_>, Int, Int>(Box.new(41), value -> value + 1);
                    return mapped.value;
                }
                """.formatted(clientPackage, libraryPackage));
        try {
            deleteTree(Path.of("dist"));
            final var libraryCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(library), libraryPackage + ".Library", libraryPackage);
            libraryCompiler.resolve();
            libraryCompiler.compile();
            copyTree(Path.of("dist"), libraryRoot);
            final var libraryIndex = ZeronLibraryIndex.readFromDirectory(libraryRoot);
            final var hktWitness = libraryIndex.declarations().stream()
                    .filter(ZeronLibraryIndex.WitnessExport.class::isInstance)
                    .map(ZeronLibraryIndex.WitnessExport.class::cast)
                    .filter(witness -> witness.higherKinded()
                            && witness.targetType().name().equals(libraryPackage + ".Box"))
                    .findFirst()
                    .orElseThrow();
            assertEquals(
                    List.of("this", "transform"),
                    hktWitness.methods().getFirst().methodParameterNames());
            assertTrue(hktWitness.defaultWitness());
            assertEquals(
                    libraryPackage + ".Box", hktWitness.methods().getFirst().helperJvmOwner());

            deleteTree(Path.of("dist"));
            final var clientCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(client), clientPackage + ".Main", clientPackage, List.of(libraryIndex));
            clientCompiler.resolve();
            clientCompiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.classLoader(Path.of("dist"), libraryRoot)) {
                assertEquals(
                        42,
                        loader.loadClass(clientPackage + ".Main")
                                .getMethod("run")
                                .invoke(null));
            }
        } finally {
            deleteTree(Path.of("dist"));
            deleteTree(libraryRoot);
        }
    }

    @Test
    public void separatelyCompiledClientUsesClassHktImplementationWithoutImportingOwnerType() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "hkttravellibrary" + suffix;
        final var clientPackage = "hkttravelclient" + suffix;
        final var libraryRoot = Files.createTempDirectory(Path.of("target"), "zeron-hkt-travel-library-");
        final var library = parse("Library.zn", """
                package %s;
                import zeron.control.Functor;
                public class Box<T admits mutable> is Functor<Box<_>> {
                    public property value: T;
                    public constructor new;
                    implementation Functor<Box<_>> {
                        fn map<A, B>(this: Box<A>, transform: (A) -> B): Box<B> =
                            Box.new(transform(this.value));
                    }
                }
                public fn box(value: Int): Box<Int> = Box<Int>.new(value);
                """.formatted(libraryPackage));
        final var client = parse("Main.zn", """
                package %s;
                import %s.box;
                fn run(): Int = box(41).map(value -> value + 1).value;
                """.formatted(clientPackage, libraryPackage));
        try {
            deleteTree(Path.of("dist"));
            final var libraryCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(library), libraryPackage + ".Library", libraryPackage);
            libraryCompiler.resolve();
            libraryCompiler.compile();
            copyTree(Path.of("dist"), libraryRoot);
            final var libraryIndex = ZeronLibraryIndex.readFromDirectory(libraryRoot);

            deleteTree(Path.of("dist"));
            final var clientCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(client), clientPackage + ".Main", clientPackage, List.of(libraryIndex));
            clientCompiler.resolve();
            clientCompiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.classLoader(Path.of("dist"), libraryRoot)) {
                assertEquals(
                        42,
                        loader.loadClass(clientPackage + ".Main")
                                .getMethod("run")
                                .invoke(null));
            }
        } finally {
            deleteTree(Path.of("dist"));
            deleteTree(libraryRoot);
        }
    }

    @Test
    public void separatelyCompiledClientUsesHktDefaultFromLibraryArtifact() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "hktdefaultlib" + suffix;
        final var clientPackage = "hktdefaultclient" + suffix;
        final var libraryRoot = Files.createTempDirectory(Path.of("target"), "zeron-hkt-default-library-");
        final var library = parse("Library.zn", """
                package %s;
                public contract Foldable<F<_>> {
                    foldLeft<A admits mutable, B admits mutable>(
                        this: F<A>, initial: B, combine: (B, A) -> B
                    ): B;
                    default count<A admits mutable>(this: F<A>): Int =
                        this.foldLeft(0, (count, _) -> count + 1);
                }
                public class Box<T admits mutable> is Foldable<Box<_>> {
                    public property value: T;
                    public constructor new;
                    implementation Foldable<Box<_>> {
                        fn foldLeft<A admits mutable, B admits mutable>(
                            this: Box<A>, initial: B, combine: (B, A) -> B
                        ): B = combine(initial, this.value);
                    }
                }
                """.formatted(libraryPackage));
        final var client = parse("Main.zn", """
                package %s;
                import %s.Box;
                import %s.Foldable;
                fn countItems<F<_>: Foldable<F>, A admits mutable>(source: F<A>): Int =
                    source.count();
                fn run(): Int = countItems<Box<_>, Int>(Box<Int>.new(42));
                """.formatted(clientPackage, libraryPackage, libraryPackage));
        try {
            deleteTree(Path.of("dist"));
            final var libraryCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(library), libraryPackage + ".Library", libraryPackage);
            libraryCompiler.resolve();
            libraryCompiler.compile();
            copyTree(Path.of("dist"), libraryRoot);
            final var libraryIndex = ZeronLibraryIndex.readFromDirectory(libraryRoot);

            deleteTree(Path.of("dist"));
            final var clientCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(client), clientPackage + ".Main", clientPackage, List.of(libraryIndex));
            clientCompiler.resolve();
            clientCompiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.classLoader(Path.of("dist"), libraryRoot)) {
                assertEquals(
                        1,
                        loader.loadClass(clientPackage + ".Main")
                                .getMethod("run")
                                .invoke(null));
            }
        } finally {
            deleteTree(Path.of("dist"));
            deleteTree(libraryRoot);
        }
    }

    @Test
    public void separatelyCompiledClientResolvesWitnessPrerequisiteEvidence() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "prereqlibrary" + suffix;
        final var clientPackage = "prereqclient" + suffix;
        final var libraryRoot = Files.createTempDirectory(Path.of("target"), "zeron-prereq-library-");
        final var library = parse("Library.zn", """
                package %s;
                public contract Named {
                    name(): String;
                }
                public class Label is Named {
                    public property value: String;
                    public constructor new;
                    public name(): String = this.value;
                }
                public class Box<T admits mutable> {
                    public property value: T;
                    public constructor new;
                }
                witness<T: Named admits mutable> zeron.lang.Display for Box<T> {
                    fn toString(): String = this.value.name();
                }
                public fn render<T: zeron.lang.Display admits mutable>(value: T): String = "value=" + value;
                """.formatted(libraryPackage));
        final var client = parse("Main.zn", """
                package %s;
                import %s.*;
                fn run(): String = render(Box<Label>.new(Label.new("library")));
                """.formatted(clientPackage, libraryPackage));
        try {
            deleteTree(Path.of("dist"));
            final var libraryCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(library), libraryPackage + ".Library", libraryPackage);
            libraryCompiler.resolve();
            libraryCompiler.compile();
            copyTree(Path.of("dist"), libraryRoot);
            final var libraryIndex = ZeronLibraryIndex.readFromDirectory(libraryRoot);
            final var witness = libraryIndex.declarations().stream()
                    .filter(ZeronLibraryIndex.WitnessExport.class::isInstance)
                    .map(ZeronLibraryIndex.WitnessExport.class::cast)
                    .findFirst()
                    .orElseThrow();
            assertEquals(
                    List.of(libraryPackage + ".Named"),
                    witness.typeParameters().getFirst().bounds().stream()
                            .map(TypeDescriptor::name)
                            .toList());

            deleteTree(Path.of("dist"));
            final var clientCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(client), clientPackage + ".Main", clientPackage, List.of(libraryIndex));
            clientCompiler.resolve();
            clientCompiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.classLoader(Path.of("dist"), libraryRoot)) {
                assertEquals(
                        "value=library",
                        loader.loadClass(clientPackage + ".Main")
                                .getMethod("run")
                                .invoke(null));
            }
        } finally {
            deleteTree(Path.of("dist"));
            deleteTree(libraryRoot);
        }
    }

    @Test
    public void compiledLibraryMetadataPreservesSealedContractPermits() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "sealedlibrary" + suffix;
        final var entryName = "SealedLibraryMain" + suffix;
        final var entry = parse("app/Main.zn", """
                package app;
                fn answer(): Int = 42;
                """);
        final var library = parse("library/Sealed.zn", """
                package %s;
                public sealed contract Outcome<T> permits Success<T>, Failure<T> {
                    read(): T;
                }
                public class Success<T> is Outcome<T> {
                    payload: T;
                    public constructor new;
                    public read(): T = this.payload;
                }
                public class Failure<T> is Outcome<T> {
                    payload: T;
                    public constructor new;
                    public read(): T = this.payload;
                }
                """.formatted(libraryPackage));
        final var indexPath = Path.of("dist").resolve(ZeronVersions.API_INDEX_RELATIVE_PATH);

        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(entry, library), "app." + entryName, "app");
            compiler.resolve();
            compiler.compile();

            final var index = ZeronLibraryIndex.readFrom(indexPath);
            final var outcome = index.declarations().stream()
                    .filter(ZeronLibraryIndex.ContractExport.class::isInstance)
                    .map(ZeronLibraryIndex.ContractExport.class::cast)
                    .filter(contract -> contract.qualifiedName().equals(libraryPackage + ".Outcome"))
                    .findFirst()
                    .orElseThrow();
            assertTrue(outcome.sealed());
            assertEquals(
                    List.of(libraryPackage + ".Success", libraryPackage + ".Failure"),
                    outcome.permittedClasses().stream()
                            .map(ZeronLibraryIndex.ContractUseExport::qualifiedName)
                            .toList());
            assertEquals(
                    outcome.typeParameters().getFirst(),
                    outcome.permittedClasses().getFirst().typeArguments().getFirst());

            final var consumer = parse("library/Intruder.zn", """
                    package %s;
                    public class Intruder<T> is Outcome<T> {
                        payload: T;
                        public constructor new;
                        public read(): T = this.payload;
                    }
                    """.formatted(libraryPackage));
            final var units = new java.util.ArrayList<>(List.of(consumer));
            units.addAll(ZeronLibraryIndexBuilder.toCompilationUnits(index, "sealed-api"));
            assertThrows(ResolutionError.class, () -> new ResolutionService().resolveUnits(units));
        } finally {
            deleteTree(Path.of("dist"));
        }
    }

    @Test
    public void compiledLibraryMetadataPreservesAppliedContractRequirements() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "composedlibrary" + suffix;
        final var entry = parse("app/Main.zn", """
                package app;
                fn answer(): Int = 42;
                """);
        final var library = parse("library/Composed.zn", """
                package %s;
                public contract Source<T> {
                    values(): Array<T>;
                }
                public contract Mapped<U> requires Source<Array<U>> {}
                """.formatted(libraryPackage));
        final var indexPath = Path.of("dist").resolve(ZeronVersions.API_INDEX_RELATIVE_PATH);

        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(entry, library), "app.ComposedLibraryMain" + suffix, "app");
            compiler.resolve();
            compiler.compile();

            final var index = ZeronLibraryIndex.readFrom(indexPath);
            final var mapped = index.declarations().stream()
                    .filter(ZeronLibraryIndex.ContractExport.class::isInstance)
                    .map(ZeronLibraryIndex.ContractExport.class::cast)
                    .filter(contract -> contract.qualifiedName().equals(libraryPackage + ".Mapped"))
                    .findFirst()
                    .orElseThrow();
            assertEquals(1, mapped.requiredContracts().size());
            final var requirement = mapped.requiredContracts().getFirst();
            assertEquals(libraryPackage + ".Source", requirement.qualifiedName());
            assertTrue(requirement.typeArguments().getFirst() instanceof ArrayDescriptor);

            final var reconstructed = ZeronLibraryIndexBuilder.toCompilationUnits(index, "composed-api").stream()
                    .flatMap(unit -> unit.declarations().stream())
                    .filter(Stmt.ContractDecl.class::isInstance)
                    .map(Stmt.ContractDecl.class::cast)
                    .filter(contract -> contract.name().lexeme().equals(libraryPackage + ".Mapped"))
                    .findFirst()
                    .orElseThrow();
            assertEquals(1, reconstructed.requiredContracts().size());
            assertEquals(
                    libraryPackage + ".Source",
                    reconstructed.requiredContracts().getFirst().name().lexeme());
            assertTrue(
                    reconstructed.requiredContracts().getFirst().typeArguments().getFirst() instanceof ArrayDescriptor);
        } finally {
            deleteTree(Path.of("dist"));
        }
    }

    @Test
    public void compiledLibraryEnforcesSealedPermitsInSeparateConsumerCompilation() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "sealedartifact" + suffix;
        final var appPackage = "sealedclient" + suffix;
        final var libraryRoot = Files.createTempDirectory(Path.of("target"), "zeron-sealed-library-");
        final var indexPath = libraryRoot.resolve(ZeronVersions.API_INDEX_RELATIVE_PATH);
        final var library = parse("Outcome.zn", """
                package %s;
                public sealed contract Outcome<T> permits Success<T>, Failure<T> {
                    read(): T;
                }
                public class Success<T> is Outcome<T> {
                    payload: T;
                    public constructor new;
                    public pattern extract(item: T) {
                        item = this.payload;
                    }
                    public property value: T {
                        get = this.payload;
                    }
                    public read(): T = this.payload;
                }
                public class Failure<T> is Outcome<T> {
                    payload: T;
                    public constructor new;
                    public property reason: T {
                        get = this.payload;
                    }
                    public read(): T = this.payload;
                }
                """.formatted(libraryPackage));
        final var client = parse("Main.zn", """
                package %s;
                import %s.Outcome;
                import %s.Success;
                fn result(): Int {
                    let outcome: Outcome<Int> = Success<Int>.new(42);
                    return outcome.read();
                }
                """.formatted(appPackage, libraryPackage, libraryPackage));

        try {
            deleteTree(Path.of("dist"));
            final var libraryCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(library), libraryPackage + ".LibraryBuilder", libraryPackage);
            libraryCompiler.resolve();
            libraryCompiler.compile();
            copyTree(Path.of("dist", libraryPackage), libraryRoot.resolve(libraryPackage));
            Files.createDirectories(indexPath.getParent());
            Files.copy(Path.of("dist").resolve(ZeronVersions.API_INDEX_RELATIVE_PATH), indexPath);

            final var libraryIndex = ZeronLibraryIndex.readFrom(indexPath);
            final var exportedSuccess = libraryIndex.declarations().stream()
                    .filter(ZeronLibraryIndex.ClassExport.class::isInstance)
                    .map(ZeronLibraryIndex.ClassExport.class::cast)
                    .filter(export -> export.qualifiedName().equals(libraryPackage + ".Success"))
                    .findFirst()
                    .orElseThrow();
            assertEquals("extract", exportedSuccess.patterns().getFirst().name());
            assertEquals(
                    exportedSuccess.typeParameters().getFirst(),
                    exportedSuccess.patterns().getFirst().outputs().getFirst().type());

            final var compiledLibrary = ZeronLibraryIndex.readFromDirectory(libraryRoot);
            deleteTree(Path.of("dist"));
            final var clientCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(client), appPackage + ".Main", appPackage, List.of(compiledLibrary));
            clientCompiler.resolve();
            clientCompiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.classLoader(Path.of("dist"), libraryRoot)) {
                assertEquals(
                        42,
                        loader.loadClass(appPackage + ".Main")
                                .getMethod("result")
                                .invoke(null));
            }

            final var matchClient =
                    parse("Match.zn", """
                    package %s;
                    import %s.Outcome;
                    import %s.Success;
                    import %s.Failure;
                    fn result(): Int {
                        let value: Outcome<Int> = Success<Int>.new(42);
                        return match (value) {
                            case Success<Int>.extract(item) if item > 0 -> item;
                            case Success<Int>.extract(_) -> 0;
                            case Failure<Int>.reason(_) -> -1;
                        };
                    }
                    """.formatted(appPackage, libraryPackage, libraryPackage, libraryPackage));
            final var matchCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(matchClient), appPackage + ".Match", appPackage, List.of(compiledLibrary));
            matchCompiler.resolve();
            matchCompiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.classLoader(Path.of("dist"), libraryRoot)) {
                assertEquals(
                        42,
                        loader.loadClass(appPackage + ".Match")
                                .getMethod("result")
                                .invoke(null));
            }

            final var incompleteClient =
                    parse("Incomplete.zn", """
                    package %s;
                    import %s.Outcome;
                    import %s.Success;
                    fn result(value: Outcome<Int>): Int = match (value) {
                        case Success<Int> -> 42;
                    };
                    """.formatted(appPackage, libraryPackage, libraryPackage));
            final var incompleteCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(incompleteClient), appPackage + ".Incomplete", appPackage, List.of(compiledLibrary));
            assertThrows(ResolutionError.class, incompleteCompiler::resolve);

            final var intruder = parse("Intruder.zn", """
                    package %s;
                    public class Intruder<T> is Outcome<T> {
                        payload: T;
                        public constructor new;
                        public read(): T = this.payload;
                    }
                    """.formatted(libraryPackage));
            final var invalidCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(intruder), libraryPackage + ".IntruderMain", libraryPackage, List.of(compiledLibrary));
            assertThrows(ResolutionError.class, invalidCompiler::resolve);
        } finally {
            deleteTree(Path.of("dist"));
            deleteTree(libraryRoot);
        }
    }

    @Test
    public void variadicCallableMetadataSurvivesSeparateLibraryCompilation() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var contractPackage = "variadicapi" + suffix;
        final var implementationPackage = "variadicimpl" + suffix;
        final var appPackage = "variadicclient" + suffix;
        final var contractRoot = Files.createTempDirectory(Path.of("target"), "zeron-variadic-api-");
        final var implementationRoot = Files.createTempDirectory(Path.of("target"), "zeron-variadic-impl-");
        final var contract = parse("Metric.zn", """
                package %s;
                public contract Metric {
                    measure(prefix: Int = 4, values: Int...): Int;
                }
                """.formatted(contractPackage));
        final var implementation = parse("Counter.zn", """
                package %s;
                import %s.Metric;
                public fn size(prefix: Int = 5, values: Int...): Int = prefix + values.length;
                public class Counter is Metric {
                    values: Array<Int>;
                    public constructor of(values: Int...) = Counter.new(values);
                    public constructor withPrefix(prefix: Int, values: Int...) {
                        let result = Counter.new(values);
                        return result;
                    }
                    public measure(prefix: Int, values: Int...): Int =
                        this.values.length + prefix + values.length;
                }
                """.formatted(implementationPackage, contractPackage));
        final var app = parse(
                "Main.zn", """
                package %s;
                import %s.Metric;
                import %s.Counter;
                import %s.size;
                fn fromFunction(): Int = size();
                fn fromFunctionMany(): Int = size(8, 1, 2);
                fn fromClassDefault(): Int = Counter.of().measure();
                fn fromNamed(): Int = Counter.of(1, 2, 3).measure(8, 9);
                fn fromNamedPrefix(): Int = Counter.withPrefix(0, 1, 2).measure(8, 9);
                fn fromContract(metric: Metric): Int = metric.measure(8, 1, 2);
                fn makeCounter(): Metric = Counter.of();
                """.formatted(appPackage, contractPackage, implementationPackage, implementationPackage));

        try {
            deleteTree(Path.of("dist"));
            final var contractCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(contract), contractPackage + ".Builder", contractPackage);
            contractCompiler.resolve();
            contractCompiler.compile();
            copyTree(Path.of("dist", contractPackage), contractRoot.resolve(contractPackage));
            final var contractIndexPath = contractRoot.resolve(ZeronVersions.API_INDEX_RELATIVE_PATH);
            Files.createDirectories(contractIndexPath.getParent());
            Files.copy(Path.of("dist").resolve(ZeronVersions.API_INDEX_RELATIVE_PATH), contractIndexPath);
            final var contractIndex = ZeronLibraryIndex.readFromDirectory(contractRoot);
            final var exportedMetric = contractIndex.declarations().stream()
                    .filter(ZeronLibraryIndex.ContractExport.class::isInstance)
                    .map(ZeronLibraryIndex.ContractExport.class::cast)
                    .filter(export -> export.qualifiedName().equals(contractPackage + ".Metric"))
                    .findFirst()
                    .orElseThrow();
            assertTrue(exportedMetric.methods().getFirst().variadic());
            assertEquals("measure", exportedMetric.methods().getFirst().name());
            assertTrue(exportedMetric.methods().getFirst().variadic());
            deleteTree(Path.of("dist"));

            final var implementationCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(implementation),
                    implementationPackage + ".Builder",
                    implementationPackage,
                    List.of(contractIndex));
            implementationCompiler.resolve();
            implementationCompiler.compile();
            copyTree(Path.of("dist", implementationPackage), implementationRoot.resolve(implementationPackage));
            final var implementationIndexPath = implementationRoot.resolve(ZeronVersions.API_INDEX_RELATIVE_PATH);
            Files.createDirectories(implementationIndexPath.getParent());
            Files.copy(Path.of("dist").resolve(ZeronVersions.API_INDEX_RELATIVE_PATH), implementationIndexPath);
            final var implementationIndex = ZeronLibraryIndex.readFromDirectory(implementationRoot);

            final var function = implementationIndex.declarations().stream()
                    .filter(ZeronLibraryIndex.FunctionExport.class::isInstance)
                    .map(ZeronLibraryIndex.FunctionExport.class::cast)
                    .filter(export -> export.qualifiedName().equals(implementationPackage + ".size"))
                    .findFirst()
                    .orElseThrow();
            assertTrue(function.variadic());
            assertEquals(0, function.minimumArity());
            final var exportedCounter = implementationIndex.declarations().stream()
                    .filter(ZeronLibraryIndex.ClassExport.class::isInstance)
                    .map(ZeronLibraryIndex.ClassExport.class::cast)
                    .filter(export -> export.qualifiedName().equals(implementationPackage + ".Counter"))
                    .findFirst()
                    .orElseThrow();
            assertTrue(exportedCounter.methods().getFirst().variadic());
            assertTrue(exportedCounter.namedConstructors().stream()
                    .allMatch(ZeronLibraryIndex.NamedConstructorExport::variadic));

            deleteTree(Path.of("dist"));
            final var clientCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(app), appPackage + ".Main", appPackage, List.of(contractIndex, implementationIndex));
            clientCompiler.resolve();
            clientCompiler.compile();
            try (final var loader =
                    CompiledStandardLibraryFixture.classLoader(Path.of("dist"), contractRoot, implementationRoot)) {
                final var main = loader.loadClass(appPackage + ".Main");
                assertEquals(5, main.getMethod("fromFunction").invoke(null));
                assertEquals(10, main.getMethod("fromFunctionMany").invoke(null));
                assertEquals(4, main.getMethod("fromClassDefault").invoke(null));
                assertEquals(12, main.getMethod("fromNamed").invoke(null));
                assertEquals(11, main.getMethod("fromNamedPrefix").invoke(null));
                final var metric = loader.loadClass(contractPackage + ".Metric");
                assertEquals(
                        10,
                        main.getMethod("fromContract", metric)
                                .invoke(null, main.getMethod("makeCounter").invoke(null)));
            }
        } finally {
            deleteTree(Path.of("dist"));
            deleteTree(contractRoot);
            deleteTree(implementationRoot);
        }
    }

    @Test
    public void readsJarIndexesAndRejectsMissingOrIncompatibleMetadata() throws Exception {
        final var temporaryRoot = Files.createTempDirectory(Path.of("target"), "zeron-library-jar-index-");
        final var indexPath = temporaryRoot.resolve("api.bin");
        final var validJar = temporaryRoot.resolve("valid.jar");
        final var wrongSchemaJar = temporaryRoot.resolve("wrong-schema.jar");
        final var wrongStandardLibraryJar = temporaryRoot.resolve("wrong-stdlib.jar");
        final var missingIndexJar = temporaryRoot.resolve("missing-index.jar");

        try {
            new ZeronLibraryIndex(StandardLibrary.API_VERSION, List.of()).writeTo(indexPath);
            writeJarWithIndex(validJar, Files.readAllBytes(indexPath));
            assertEquals(
                    StandardLibrary.API_VERSION,
                    ZeronLibraryIndex.readFromJar(validJar).standardLibraryApiVersion());

            final var incompatibleSchema = Files.readAllBytes(indexPath);
            java.nio.ByteBuffer.wrap(incompatibleSchema).putInt(Integer.BYTES, ZeronLibraryIndex.VERSION + 1);
            writeJarWithIndex(wrongSchemaJar, incompatibleSchema);
            assertThrows(IOException.class, () -> ZeronLibraryIndex.readFromJar(wrongSchemaJar));

            new ZeronLibraryIndex(StandardLibrary.API_VERSION + 1, List.of()).writeTo(indexPath);
            writeJarWithIndex(wrongStandardLibraryJar, Files.readAllBytes(indexPath));
            assertThrows(IOException.class, () -> ZeronLibraryIndex.readFromJar(wrongStandardLibraryJar));

            try (final var output = new JarOutputStream(Files.newOutputStream(missingIndexJar))) {
                output.putNextEntry(new JarEntry("unrelated.txt"));
                output.write(new byte[] {1});
                output.closeEntry();
            }
            assertThrows(IOException.class, () -> ZeronLibraryIndex.readFromJar(missingIndexJar));
        } finally {
            deleteTree(temporaryRoot);
        }
    }

    @Test
    public void writesAndReadsPublicZeronApiMetadataAlongsideCompiledClasses() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "library" + suffix;
        final var appPackage = "app" + suffix;
        final var entryName = "LibraryIndexMain" + suffix;
        final var indexPath = Path.of("dist").resolve(ZeronVersions.API_INDEX_RELATIVE_PATH);
        final var mainPath = Path.of("dist", appPackage, entryName + ".class");
        final var boxPath = Path.of("dist", libraryPackage, "Box.class");
        final var contractPath = Path.of("dist", libraryPackage, "Echo.class");
        final var namedPath = Path.of("dist", libraryPackage, "Named.class");
        final var holderContractPath = Path.of("dist", libraryPackage, "Holder.class");
        final var stringHolderPath = Path.of("dist", libraryPackage, "StringHolder.class");
        var functionHolderPath = (Path) null;
        final var entry = parse("app/Main.zn", """
                package %s;
                fn result(): Int = 42;
                """.formatted(appPackage));
        final var library = parse("library/Api.zn", """
                package %s;
                public contract Echo<T> {
                    property tag: Int;
                    echo(value: T): T;
                    copy<U>(value: U): U;
                    select<U>(ignored: U): T;
                }
                public contract Named {
                    name(): String;
                    default label(): String = this.name();
                }
                public class Box<T> is Echo<T> {
                    value: T;
                    mirror: T = value;
                    public property tag: Int = 7;
                    public property echoValue: T = value;
                    public constructor new;
                    public read(): T = this.mirror;
                    public mut write(value: T): Unit { this.value = value; }
                    public echo(value: T): T = value;
                    public copy<V>(value: V): V = value;
                    public select<V>(ignored: V): T = this.value;
                }
                public contract Holder<T> {
                    mut property value: T;
                }
                public class StringHolder is Holder<String> {
                    public mut property value: String;
                }
                public fn identity<T>(value: T): T = value;
                public fn display<T: Named>(value: T): String = value.name();
                fn hidden(): Int = 0;
                """.formatted(libraryPackage));

        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(entry, library), appPackage + "." + entryName, appPackage);
            compiler.resolve();
            compiler.compile();

            final var index = ZeronLibraryIndex.readFrom(indexPath);
            assertEquals(StandardLibrary.API_VERSION, index.standardLibraryApiVersion());
            final var identity = index.declarations().stream()
                    .filter(ZeronLibraryIndex.FunctionExport.class::isInstance)
                    .map(ZeronLibraryIndex.FunctionExport.class::cast)
                    .filter(function -> function.qualifiedName().equals(libraryPackage + ".identity"))
                    .findFirst()
                    .orElseThrow();
            functionHolderPath = Path.of("dist", identity.jvmOwner().replace('.', '/') + ".class");
            assertTrue(identity.jvmOwner().startsWith(libraryPackage + ".$File$Api$"));
            assertTrue(identity.signature().isGeneric());
            assertEquals(1, identity.signature().typeParameters().size());
            assertEquals(
                    identity.signature().typeParameters().getFirst(),
                    identity.signature().parameters().getFirst());
            assertEquals(
                    identity.signature().parameters().getFirst(),
                    identity.signature().returnType());
            final var display = index.declarations().stream()
                    .filter(ZeronLibraryIndex.FunctionExport.class::isInstance)
                    .map(ZeronLibraryIndex.FunctionExport.class::cast)
                    .filter(function -> function.qualifiedName().equals(libraryPackage + ".display"))
                    .findFirst()
                    .orElseThrow();
            assertEquals(
                    libraryPackage + ".Named",
                    display.signature().typeParameters().getFirst().bound().name());

            final var box = index.declarations().stream()
                    .filter(ZeronLibraryIndex.ClassExport.class::isInstance)
                    .map(ZeronLibraryIndex.ClassExport.class::cast)
                    .filter(type -> type.qualifiedName().equals(libraryPackage + ".Box"))
                    .findFirst()
                    .orElseThrow();
            assertTrue(box.canonicalConstructorPublic());
            assertEquals(1, box.canonicalConstructorParameters().size());
            assertEquals(
                    box.typeParameters().getFirst(),
                    box.canonicalConstructorParameters().getFirst());
            assertEquals(libraryPackage + ".Echo", box.contracts().getFirst().qualifiedName());
            assertTrue(box.methods().stream().anyMatch(method -> method.name().equals("read")));
            assertTrue(box.properties().stream()
                    .anyMatch(property -> property.name().equals("tag") && !property.mutating()));
            assertEquals(
                    box.typeParameters().getFirst(),
                    box.properties().stream()
                            .filter(property -> property.name().equals("echoValue"))
                            .findFirst()
                            .orElseThrow()
                            .type());
            assertTrue(box.methods().stream().anyMatch(method -> method.name().equals("write") && method.mutating()));
            final var copy = box.methods().stream()
                    .filter(method -> method.name().equals("copy"))
                    .findFirst()
                    .orElseThrow();
            assertEquals(1, copy.signature().typeParameters().size());
            assertEquals(
                    copy.signature().typeParameters().getFirst(),
                    copy.signature().parameters().getFirst());
            assertEquals(
                    copy.signature().parameters().getFirst(), copy.signature().returnType());
            final var select = box.methods().stream()
                    .filter(method -> method.name().equals("select"))
                    .findFirst()
                    .orElseThrow();
            assertEquals(
                    select.signature().typeParameters().getFirst(),
                    select.signature().parameters().getFirst());
            assertEquals(box.typeParameters().getFirst(), select.signature().returnType());

            final var echo = index.declarations().stream()
                    .filter(ZeronLibraryIndex.ContractExport.class::isInstance)
                    .map(ZeronLibraryIndex.ContractExport.class::cast)
                    .filter(type -> type.qualifiedName().equals(libraryPackage + ".Echo"))
                    .findFirst()
                    .orElseThrow();
            assertEquals(3, echo.methods().size());
            assertTrue(echo.properties().stream()
                    .anyMatch(property -> property.name().equals("tag")));
            final var contractSelect = echo.methods().stream()
                    .filter(method -> method.name().equals("select"))
                    .findFirst()
                    .orElseThrow();
            assertEquals(
                    contractSelect.signature().typeParameters().getFirst(),
                    contractSelect.signature().parameters().getFirst());
            assertEquals(
                    echo.typeParameters().getFirst(), contractSelect.signature().returnType());
            final var named = index.declarations().stream()
                    .filter(ZeronLibraryIndex.ContractExport.class::isInstance)
                    .map(ZeronLibraryIndex.ContractExport.class::cast)
                    .filter(type -> type.qualifiedName().equals(libraryPackage + ".Named"))
                    .findFirst()
                    .orElseThrow();
            assertTrue(named.methods().stream()
                    .anyMatch(method -> method.name().equals("label") && method.defaultMethod()));
            assertFalse(index.declarations().stream()
                    .anyMatch(declaration -> declaration.qualifiedName().equals(libraryPackage + ".hidden")));
            assertFalse(index.declarations().stream()
                    .anyMatch(declaration -> declaration.qualifiedName().startsWith("zeron.")));
            assertTrue(Files.exists(indexPath));
        } finally {
            Files.deleteIfExists(indexPath);
            Files.deleteIfExists(mainPath);
            Files.deleteIfExists(boxPath);
            Files.deleteIfExists(contractPath);
            Files.deleteIfExists(namedPath);
            Files.deleteIfExists(holderContractPath);
            Files.deleteIfExists(stringHolderPath);
            if (functionHolderPath != null) Files.deleteIfExists(functionHolderPath);
        }
    }

    @Test
    public void roundTripsMultipleFunctionBoundsAndUsesThemFromACompiledLibrary() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "multiboundlib" + suffix;
        final var appPackage = "multiboundapp" + suffix;
        final var library = parse("Library.zn", """
                package %s;
                public contract Named { name(): String; }
                public contract Encodable { encode(): String; }
                public contract Renderer {
                    render<T: Named + Encodable admits mutable>(value: T): String;
                }
                public class Item is Named, Encodable {
                    label: String;
                    public constructor new;
                    public name(): String = this.label;
                    public encode(): String = "[" + this.label + "]";
                }
                public class LibraryRenderer is Renderer {
                    public constructor new;
                    public render<T: Named + Encodable admits mutable>(value: T): String =
                        value.name() + value.encode();
                }
                public fn describe<T: Named + Encodable admits mutable>(value: T): String =
                    value.name() + value.encode();
                """.formatted(libraryPackage));
        final var client =
                parse("Client.zn", """
                package %s;
                import %s.Item;
                import %s.LibraryRenderer;
                import %s.describe;
                fn result(): String {
                    let item = Item.new("library");
                    return describe(item) + LibraryRenderer.new().render(item);
                }
                """.formatted(appPackage, libraryPackage, libraryPackage, libraryPackage));
        final var indexPath = Path.of("dist").resolve(ZeronVersions.API_INDEX_RELATIVE_PATH);

        try {
            deleteTree(Path.of("dist"));
            final var libraryCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(library), libraryPackage + ".Builder", libraryPackage);
            libraryCompiler.resolve();
            libraryCompiler.compile();

            final var index = ZeronLibraryIndex.readFrom(indexPath);
            final var describe = index.declarations().stream()
                    .filter(ZeronLibraryIndex.FunctionExport.class::isInstance)
                    .map(ZeronLibraryIndex.FunctionExport.class::cast)
                    .filter(function -> function.qualifiedName().equals(libraryPackage + ".describe"))
                    .findFirst()
                    .orElseThrow();
            assertEquals(
                    List.of(libraryPackage + ".Named", libraryPackage + ".Encodable"),
                    describe.signature().typeParameters().getFirst().bounds().stream()
                            .map(bound -> bound.name())
                            .toList());
            final var renderer = index.declarations().stream()
                    .filter(ZeronLibraryIndex.ContractExport.class::isInstance)
                    .map(ZeronLibraryIndex.ContractExport.class::cast)
                    .filter(contract -> contract.qualifiedName().equals(libraryPackage + ".Renderer"))
                    .findFirst()
                    .orElseThrow();
            assertEquals(
                    List.of(libraryPackage + ".Named", libraryPackage + ".Encodable"),
                    renderer.methods().getFirst().signature().typeParameters().getFirst().bounds().stream()
                            .map(bound -> bound.name())
                            .toList());
            final var libraryRenderer = index.declarations().stream()
                    .filter(ZeronLibraryIndex.ClassExport.class::isInstance)
                    .map(ZeronLibraryIndex.ClassExport.class::cast)
                    .filter(type -> type.qualifiedName().equals(libraryPackage + ".LibraryRenderer"))
                    .findFirst()
                    .orElseThrow();
            assertEquals(
                    List.of(libraryPackage + ".Named", libraryPackage + ".Encodable"),
                    libraryRenderer.methods().getFirst().signature().typeParameters().getFirst().bounds().stream()
                            .map(bound -> bound.name())
                            .toList());

            final var clientCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(client), appPackage + ".Client", appPackage, List.of(index));
            clientCompiler.resolve();
            clientCompiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.classLoader(Path.of("dist"))) {
                assertEquals(
                        "library[library]library[library]",
                        loader.loadClass(appPackage + ".Client")
                                .getMethod("result")
                                .invoke(null));
            }
        } finally {
            deleteTree(Path.of("dist"));
        }
    }

    @Test
    public void resolvesUniqueFunctionsFromSeparatelyCompiledLibraries() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "overloadlibrary" + suffix;
        final var appPackage = "overloadclient" + suffix;
        final var libraryOneRoot = Files.createTempDirectory(Path.of("target"), "zeron-overload-one-");
        final var libraryTwoRoot = Files.createTempDirectory(Path.of("target"), "zeron-overload-two-");
        final var clientMainName = appPackage + ".OverloadConsumer" + suffix;
        final var libraryOneIndexPath = libraryOneRoot.resolve(ZeronVersions.API_INDEX_RELATIVE_PATH);
        final var libraryTwoIndexPath = libraryTwoRoot.resolve(ZeronVersions.API_INDEX_RELATIVE_PATH);
        try {
            for (int libraryNumber = 1; libraryNumber <= 2; libraryNumber++) {
                deleteTree(Path.of("dist"));
                final var libraryEntry = libraryPackage + ".LibraryEntry" + libraryNumber + suffix;
                final var functionUnit = parse(
                        "Library" + libraryNumber + ".zn",
                        libraryNumber == 1 ? """
                                            package %s;
                                            public fn selectInt(value: Int): String = "integer";
                                            """.formatted(libraryPackage) : """
                                            package %s;
                                            public fn selectString(value: String): String = "string";
                                            """.formatted(libraryPackage));
                final var libraryCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                        List.of(functionUnit), libraryEntry, libraryPackage);
                libraryCompiler.resolve();
                libraryCompiler.compile();
                final var libraryRoot = libraryNumber == 1 ? libraryOneRoot : libraryTwoRoot;
                copyTree(Path.of("dist", libraryPackage), libraryRoot.resolve(libraryPackage));
                final var targetIndex = libraryNumber == 1 ? libraryOneIndexPath : libraryTwoIndexPath;
                Files.createDirectories(targetIndex.getParent());
                Files.copy(Path.of("dist").resolve(ZeronVersions.API_INDEX_RELATIVE_PATH), targetIndex);
            }
            final var firstIndex = ZeronLibraryIndex.readFromDirectory(libraryOneRoot);
            final var secondIndex = ZeronLibraryIndex.readFromDirectory(libraryTwoRoot);
            deleteTree(Path.of("dist"));
            final var client = parse("OverloadClient.zn", """
                            package %s;
                            import %s.selectInt as selectInt;
                            import %s.selectString as selectString;
                            fn intResult(): String = selectInt(1);
                            fn stringResult(): String = selectString("text");
                            """.formatted(appPackage, libraryPackage, libraryPackage));
            final var consumer = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(client), clientMainName, appPackage, List.of(firstIndex, secondIndex));
            consumer.resolve();
            consumer.compile();
            try (final var loader =
                    CompiledStandardLibraryFixture.classLoader(Path.of("dist"), libraryOneRoot, libraryTwoRoot)) {
                final var generated = loader.loadClass(clientMainName);
                assertEquals("integer", generated.getMethod("intResult").invoke(null));
                assertEquals("string", generated.getMethod("stringResult").invoke(null));
            }
        } finally {
            deleteTree(Path.of("dist"));
            deleteTree(libraryOneRoot);
            deleteTree(libraryTwoRoot);
        }
    }

    @Test
    public void rejectsLibraryIndexesBuiltAgainstAnotherStandardLibraryVersion() throws Exception {
        final var libraryRoot = Files.createTempDirectory(Path.of("target"), "zeron-incompatible-library-");
        final var indexPath = libraryRoot.resolve(ZeronVersions.API_INDEX_RELATIVE_PATH);
        try {
            new ZeronLibraryIndex(StandardLibrary.API_VERSION + 1, List.of()).writeTo(indexPath);
            assertThrows(IOException.class, () -> ZeronLibraryIndex.readFromDirectory(libraryRoot));
        } finally {
            deleteTree(libraryRoot);
        }
    }

    @Test
    public void bundledStandardLibraryDeclarationsCannotBeOverridden() {
        final var override = parse("Override.zn", """
                                package zeron.collections;
                                public contract Iterable<T> {
                                        iterator(): T;
                                }
                                """);
        final var compiler =
                CompiledStandardLibraryFixture.forCompilationUnits(List.of(override), "Override", "zeron.collections");
        assertThrows(ResolutionError.class, compiler::resolve);
    }

    @Test
    public void compilesConsumerAgainstLibraryDirectoryWithoutLibrarySources() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "compiledlib" + suffix;
        final var appPackage = "libraryclient" + suffix;
        final var libraryMainName = libraryPackage + ".LibraryBuilder" + suffix;
        final var clientMainName = appPackage + ".LibraryConsumer" + suffix;
        final var libraryRoot = Files.createTempDirectory(Path.of("target"), "zeron-library-classes-");
        final var libraryIndexPath = libraryRoot.resolve(ZeronVersions.API_INDEX_RELATIVE_PATH);
        final var libraryUnit = parse("library/Api.zn", """
                                package %s;
                                public contract Echo<T> {
                                        property tag: Int;
                                        echo(value: T): T;
                                        copy<U>(value: U): U;
                                        select<U>(ignored: U): T;
                                }
                                public class Box<T> is Echo<T> {
                                        value: T;
                                        public property tag: Int = 7;
                                        public property echoValue: T = value;
                                        public constructor new;
                                        public read(): T = this.value;
                                        public echo(value: T): T = value;
                                        public copy<V>(value: V): V = value;
                                        public select<V>(ignored: V): T = this.value;
                                }
                                public contract Holder<T> {
                                        mut property value: T;
                                }
                                public contract Named {
                                        name(): String;
                                        default label(): String = this.name();
                                }
                                public class StringHolder is Holder<String> {
                                        public mut property value: String;
                                }
                                public fn identity<T>(value: T): T = value;
                                """.formatted(libraryPackage));

        try {
            deleteTree(Path.of("dist"));
            final var libraryCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(libraryUnit), libraryMainName, libraryPackage);
            libraryCompiler.resolve();
            libraryCompiler.compile();

            copyTree(Path.of("dist", libraryPackage), libraryRoot.resolve(libraryPackage));
            Files.createDirectories(libraryIndexPath.getParent());
            Files.copy(Path.of("dist").resolve(ZeronVersions.API_INDEX_RELATIVE_PATH), libraryIndexPath);
            final var library = ZeronLibraryIndex.readFromDirectory(libraryRoot);

            deleteTree(Path.of("dist"));
            final var client = parse("LibraryConsumer.zn", """
                                        package %s;
                                        import %s.Box as LibraryBox;
                                        import %s.Echo as Echo;
                                        import %s.Holder as Holder;
                                        import %s.Named as Named;
                                        import %s.StringHolder as StringHolder;
                                        import %s.identity as identity;
                                        class ClientName is Named {
                                                public constructor new;
                                                public name(): String = "library default";
                                        }
                                        fn result(): Int {
                                                let box = LibraryBox<Int>.new(identity<Int>(55));
                                                let echo: Echo<Int> = box;
                                                return echo.copy(echo.select("ignored"));
                                        }
                                        fn propertyResult(): Int = LibraryBox<Int>.new(12).tag;
                                        fn genericPropertyResult(): Int = LibraryBox<Int>.new(14).echoValue;
                                        fn contractPropertyResult(value: Echo<Int>): Int = value.tag;
                                        fn genericContractPropertyResult(): String {
                                                let holder: &Holder<String> = StringHolder.new("one");
                                                holder.value = "two";
                                                return holder.value;
                                        }
                                        fn libraryDefaultMethodResult(): String {
                                                let named: Named = ClientName.new();
                                                return named.label();
                                        }
                                                """.formatted(
                            appPackage,
                            libraryPackage,
                            libraryPackage,
                            libraryPackage,
                            libraryPackage,
                            libraryPackage,
                            libraryPackage));
            final var clientCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(client), clientMainName, appPackage, List.of(library));
            clientCompiler.resolve();
            clientCompiler.compile();

            try (final var loader = CompiledStandardLibraryFixture.classLoader(Path.of("dist"), libraryRoot)) {
                assertEquals(
                        55, loader.loadClass(clientMainName).getMethod("result").invoke(null));
                assertEquals(
                        7,
                        loader.loadClass(clientMainName)
                                .getMethod("propertyResult")
                                .invoke(null));
                assertEquals(
                        14,
                        loader.loadClass(clientMainName)
                                .getMethod("genericPropertyResult")
                                .invoke(null));
                final var boxClass = loader.loadClass(libraryPackage + ".Box");
                final var box = boxClass.getConstructor(Object.class).newInstance(13);
                assertEquals(
                        7,
                        loader.loadClass(clientMainName)
                                .getMethod("contractPropertyResult", loader.loadClass(libraryPackage + ".Echo"))
                                .invoke(null, box));
                assertEquals(
                        "two",
                        loader.loadClass(clientMainName)
                                .getMethod("genericContractPropertyResult")
                                .invoke(null));
                assertEquals(
                        "library default",
                        loader.loadClass(clientMainName)
                                .getMethod("libraryDefaultMethodResult")
                                .invoke(null));
            }
        } finally {
            deleteTree(Path.of("dist"));
            deleteTree(libraryRoot);
        }
    }

    @Test
    public void publicTopLevelLibraryValuesInitializeLazilyOnFirstRead() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "valueprovider" + suffix;
        final var appPackage = "valueconsumer" + suffix;
        final var libraryMainName = libraryPackage + ".LibraryEntry";
        final var clientMainName = appPackage + ".LibraryConsumer";
        final var libraryRoot = Files.createTempDirectory(Path.of("target"), "zeron-value-library-");
        final var libraryJar = Path.of("target", "zeron-value-library-" + suffix + ".jar");
        final var entry = parse("Entry.zn", """
                                package %s;
                                fn placeholder(): Int = 0;
                                """.formatted(libraryPackage));
        final var values = parse("Values.zn", """
                                package %s;
                                import java.lang.System;
                                let mut counter = 0;
                                fn initializeAnswer(): Int {
                                    counter += 1;
                                    System.out?.println("library initialized");
                                    return 42;
                                }
                                public let answer = initializeAnswer();
                                """.formatted(libraryPackage));

        try {
            deleteTree(Path.of("dist"));
            final var libraryCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(entry, values), libraryMainName, libraryPackage);
            libraryCompiler.resolve();
            libraryCompiler.compile();

            final var indexPath = Path.of("dist").resolve(ZeronVersions.API_INDEX_RELATIVE_PATH);
            final var index = ZeronLibraryIndex.readFrom(indexPath);
            final var exportedValue = index.declarations().stream()
                    .filter(ZeronLibraryIndex.ValueExport.class::isInstance)
                    .map(ZeronLibraryIndex.ValueExport.class::cast)
                    .filter(value -> value.qualifiedName().equals(libraryPackage + ".answer"))
                    .findFirst()
                    .orElseThrow();
            assertNull(exportedValue.namespaceName());
            assertEquals(libraryMainName, exportedValue.initializationOwner());

            copyTree(Path.of("dist"), libraryRoot);
            ZeronLibraryJar.write(libraryRoot, libraryJar);
            final var jarIndex = ZeronLibraryIndex.readFromJar(libraryJar);
            deleteTree(Path.of("dist"));
            final var client = parse("Consumer.zn", """
                                        package %s;
                                        import %s.answer as importedAnswer;
                                        import %s.*;
                                        fn untouched(): Int = 7;
                                        fn result(): Int = importedAnswer;
                                        fn starResult(): Int = answer;
                                        """.formatted(appPackage, libraryPackage, libraryPackage));
            final var clientCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(client), clientMainName, appPackage, List.of(jarIndex));
            clientCompiler.resolve();
            clientCompiler.compile();

            final var originalOutput = System.out;
            final var capturedOutput = new ByteArrayOutputStream();
            try (final var redirectedOutput = new PrintStream(capturedOutput)) {
                System.setOut(redirectedOutput);
                try (final var loader = CompiledStandardLibraryFixture.classLoader(Path.of("dist"), libraryJar)) {
                    final var consumer = loader.loadClass(clientMainName);
                    assertEquals(7, consumer.getMethod("untouched").invoke(null));
                    assertEquals("", capturedOutput.toString());
                    assertEquals(42, consumer.getMethod("result").invoke(null));
                    assertEquals("library initialized" + System.lineSeparator(), capturedOutput.toString());
                    assertEquals(42, consumer.getMethod("result").invoke(null));
                    assertEquals(42, consumer.getMethod("starResult").invoke(null));
                    assertEquals("library initialized" + System.lineSeparator(), capturedOutput.toString());
                }
            } finally {
                System.setOut(originalOutput);
            }
        } finally {
            deleteTree(Path.of("dist"));
            deleteTree(libraryRoot);
            Files.deleteIfExists(libraryJar);
        }
    }

    @Test
    public void separatelyCompiledClientUsesEffectMembersAndContractConformanceFromLibraryIndex() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "nominaleffectlib" + suffix;
        final var clientPackage = "nominaleffectclient" + suffix;
        final var libraryRoot = Files.createTempDirectory(Path.of("target"), "zeron-nominal-effect-library-");
        final var library = parse("Library.zn", """
                package %s;
                public contract Retryable {
                    retryDelay(): Int;
                }
                public effect RetryFailure is Retryable {
                    public property message: String;
                    property attempts: Int;
                    public constructor ofMessage(message: String) = RetryFailure.new(message, 2);
                    public retryDelay(): Int = this.attempts;
                }
                public fn fail(): Int performs RetryFailure = perform RetryFailure.ofMessage("library");
                """.formatted(libraryPackage));
        final var client =
                parse("Main.zn", """
                package %s;
                import %s.RetryFailure;
                import %s.Retryable;
                import %s.fail;
                fn delay(): Int = handle (fail()) with {
                    case RetryFailure as failure -> failure.retryDelay();
                };
                fn retryDelay<T: Retryable>(value: T): Int = value.retryDelay();
                fn delayThroughBound(): Int = handle (perform RetryFailure.ofMessage("bound")) with {
                    case RetryFailure as failure -> retryDelay(failure);
                };
                fn namedPayload(): String = handle (perform RetryFailure.ofMessage("named")) with {
                    case RetryFailure as failure -> failure.message;
                };
                """.formatted(clientPackage, libraryPackage, libraryPackage, libraryPackage));
        try {
            deleteTree(Path.of("dist"));
            final var libraryCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(library), libraryPackage + ".Library", libraryPackage);
            libraryCompiler.resolve();
            libraryCompiler.compile();
            copyTree(Path.of("dist"), libraryRoot);
            final var libraryIndex = ZeronLibraryIndex.readFromDirectory(libraryRoot);
            final var exported = libraryIndex.declarations().stream()
                    .filter(ZeronLibraryIndex.ClassExport.class::isInstance)
                    .map(ZeronLibraryIndex.ClassExport.class::cast)
                    .filter(export -> export.qualifiedName().equals(libraryPackage + ".RetryFailure"))
                    .findFirst()
                    .orElseThrow();
            assertTrue(exported.effect());
            assertEquals(
                    List.of(libraryPackage + ".Retryable"),
                    exported.contracts().stream()
                            .map(ZeronLibraryIndex.ContractUseExport::qualifiedName)
                            .toList());
            assertTrue(
                    exported.methods().stream().anyMatch(method -> method.name().equals("retryDelay")));
            assertTrue(exported.namedConstructors().stream()
                    .anyMatch(constructor -> constructor.name().equals("ofMessage")));

            final var reconstructed = ZeronLibraryIndexBuilder.toCompilationUnits(libraryIndex, "effect-api").stream()
                    .flatMap(unit -> unit.declarations().stream())
                    .filter(Stmt.ClassDecl.class::isInstance)
                    .map(Stmt.ClassDecl.class::cast)
                    .filter(declaration -> declaration.name().lexeme().equals(libraryPackage + ".RetryFailure"))
                    .findFirst()
                    .orElseThrow();
            assertTrue(reconstructed.isEffect());
            assertTrue(reconstructed.contractUses().stream()
                    .anyMatch(use -> use.name().lexeme().equals(libraryPackage + ".Retryable")));

            deleteTree(Path.of("dist"));
            final var clientCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(client), clientPackage + ".Main", clientPackage, List.of(libraryIndex));
            clientCompiler.resolve();
            clientCompiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.classLoader(Path.of("dist"), libraryRoot)) {
                final var program = loader.loadClass(clientPackage + ".Main");
                assertEquals(2, program.getMethod("delay").invoke(null));
                assertEquals(2, program.getMethod("delayThroughBound").invoke(null));
                assertEquals("named", program.getMethod("namedPayload").invoke(null));
            }

            final var contractRaised =
                    parse("InvalidRaises.zn", """
                    package %s;
                    import %s.Retryable;
                    import %s.fail;
                    fn invalid(): Unit performs Retryable = fail();
                    """.formatted(clientPackage, libraryPackage, libraryPackage));
            final var invalidRaisesCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(contractRaised), clientPackage + ".InvalidRaises", clientPackage, List.of(libraryIndex));
            assertThrows(ResolutionError.class, invalidRaisesCompiler::resolve);

            final var contractHandled =
                    parse("InvalidHandler.zn", """
                    package %s;
                    import %s.Retryable;
                    import %s.fail;
                    fn invalid(): Int = handle (fail()) with {
                        case Retryable -> 1;
                    };
                    """.formatted(clientPackage, libraryPackage, libraryPackage));
            final var invalidHandlerCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(contractHandled), clientPackage + ".InvalidHandler", clientPackage, List.of(libraryIndex));
            assertThrows(ResolutionError.class, invalidHandlerCompiler::resolve);
        } finally {
            deleteTree(Path.of("dist"));
            deleteTree(libraryRoot);
        }
    }

    private static void copyTree(final Path source, final Path target) throws Exception {
        try (final var paths = Files.walk(source)) {
            for (final var path : paths.toList()) {
                final var destination = target.resolve(source.relativize(path));
                if (Files.isDirectory(path)) Files.createDirectories(destination);
                else Files.copy(path, destination);
            }
        }
    }

    private static void writeJarWithIndex(final Path jarPath, final byte[] indexBytes) throws IOException {
        try (final var output = new JarOutputStream(Files.newOutputStream(jarPath))) {
            output.putNextEntry(new JarEntry(ZeronVersions.API_INDEX_JAR_ENTRY));
            output.write(indexBytes);
            output.closeEntry();
        }
    }

    private static void deleteTree(final Path path) throws Exception {
        if (!Files.exists(path)) return;
        try (final var paths = Files.walk(path)) {
            for (final var file :
                    paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(file);
            }
        }
    }

    private static CompilationUnit parse(final String sourcePath, final String source) {
        return Parser.of(Scanner.from(source).scanTokens()).parseCompilationUnit(sourcePath);
    }
}
