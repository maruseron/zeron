package com.maruseron.zeron.analize;

import com.maruseron.zeron.CompiledStandardLibraryFixture;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.compile.ZeronLibraryIndexBuilder;
import com.maruseron.zeron.domain.LiteralSuffixInput;
import com.maruseron.zeron.domain.ZeronLibraryIndex;
import com.maruseron.zeron.scan.Scanner;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class NumericSuffixProviderTest {
    private static final String LIBRARY_BODY = """
            import zeron.numeric.Integer;
            public class Measure {
                public property text: String;
                public constructor fromText(value: String) = Measure.new(value);
                public constructor fromInt32(value: Int) = Measure.new(value.toString());
                public constructor fromInt64(value: Long) = Measure.new(value.toString());
                public constructor fromExact(value: Integer) = Measure.new(value.toString());
                suffix deg {
                    integer: signed text fromText;
                }
                suffix narrow {
                    integer: int32 fromInt32;
                }
                suffix wide {
                    integer: signed int64 fromInt64;
                }
                suffix exactm {
                    integer: exact fromExact;
                }
            }
            """;

    @Test
    public void signedTextAndSignedBoundedInputsReceiveTheSignBeforeRangeChecking() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "suffixprovider" + suffix;
        final var clientPackage = libraryPackage + ".client";
        final var output = Files.createTempDirectory(Path.of("target"), "zeron-suffix-provider-");
        final var library = parseUnit("Library.zn", """
                package %s;
                %s
                """.formatted(libraryPackage, LIBRARY_BODY));
        final var client =
                parseUnit("Main.zn", """
                package %s;
                import suffix %s.Measure.deg;
                import suffix %s.Measure.wide;
                import suffix %s.Measure.exactm;
                public class Checks {
                    public constructor new;
                    public negativeText(): String = (-42deg).text;
                    public minimumLong(): String = (-9223372036854775808wide).text;
                    public exact(): String = (9223372036854775808exactm).text;
                }
                """.formatted(clientPackage, libraryPackage, libraryPackage, libraryPackage));
        final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                List.of(library, client), clientPackage + ".Main", clientPackage, List.of(), true, List.of(), output);
        final var resolution = compiler.resolveWithDiagnostics();
        assertTrue(resolution.errors().toString(), resolution.errors().isEmpty());
        final var compilation = compiler.compileWithDiagnostics();
        assertTrue(compilation.diagnostics().toString(), compilation.successful());
        try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                new java.net.URL[] {output.toUri().toURL()}, getClass().getClassLoader())) {
            final var checks =
                    loader.loadClass(clientPackage + ".Checks").getConstructor().newInstance();
            assertEquals("-42", checks.getClass().getMethod("negativeText").invoke(checks));
            assertEquals(
                    "-9223372036854775808",
                    checks.getClass().getMethod("minimumLong").invoke(checks));
            assertEquals(
                    "9223372036854775808", checks.getClass().getMethod("exact").invoke(checks));
        }
    }

    @Test
    public void boundedInputFormsRejectOutOfRangeMagnitudes() {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "suffixbounds" + suffix;
        final var clientPackage = libraryPackage + ".client";
        final var library = parseUnit("Library.zn", """
                package %s;
                %s
                """.formatted(libraryPackage, LIBRARY_BODY));
        for (final var expression :
                List.of("2147483648narrow", "-2147483648narrow", "-2147483649narrow", "9223372036854775808wide")) {
            final var client =
                    parseUnit("Main.zn", """
                    package %s;
                    import suffix %s.Measure.narrow;
                    import suffix %s.Measure.wide;
                    fn bad(): Int = %s.text.length();
                    """.formatted(clientPackage, libraryPackage, libraryPackage, expression));
            final var resolution = CompiledStandardLibraryFixture.forCompilationUnits(
                            List.of(library, client), clientPackage + ".Main", clientPackage)
                    .resolveWithDiagnostics();
            assertFalse(expression, resolution.errors().isEmpty());
            assertEquals(
                    expression, "ZR1004", resolution.errors().getFirst().code().toString());
        }
    }

    @Test
    public void exportedSuffixRecordsCarryOriginInputFormAndSignMode() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var packageName = "suffixindex" + suffix;
        final var unit = parseUnit("Library.zn", """
                package %s;
                %s
                """.formatted(packageName, LIBRARY_BODY));
        final var index = ZeronLibraryIndexBuilder.fromCompilation(
                List.of(unit),
                ignored -> packageName + ".Extensions",
                function -> function.typeDescriptor(),
                variable -> variable.type(),
                ignored -> packageName + ".Values",
                packageName + ".Init",
                true);
        final var path = Path.of("target", "suffix-provider-" + UUID.randomUUID() + ".bin");
        try {
            index.writeTo(path);
            final var read = ZeronLibraryIndex.readFrom(path);
            final var measure = read.declarations().stream()
                    .filter(ZeronLibraryIndex.ClassExport.class::isInstance)
                    .map(ZeronLibraryIndex.ClassExport.class::cast)
                    .filter(export -> export.qualifiedName().equals(packageName + ".Measure"))
                    .findFirst()
                    .orElseThrow();
            final var wide = measure.literalSuffixes().stream()
                    .filter(export -> export.name().equals("wide"))
                    .findFirst()
                    .orElseThrow();
            assertEquals(ZeronLibraryIndex.LiteralSuffixOrigin.CLASS, wide.origin());
            final var factory = wide.factories().getFirst();
            assertEquals(LiteralSuffixInput.INT64, factory.input());
            assertTrue(factory.signed());
            assertEquals("fromInt64", factory.constructorName());
        } finally {
            Files.deleteIfExists(path);
        }
    }

    private static CompilationUnit parseUnit(final String name, final String source) {
        return Parser.of(Scanner.from(source, name).scanWithDiagnostics()).parseCompilationUnit(name);
    }
}
