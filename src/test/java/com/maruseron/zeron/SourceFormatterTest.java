package com.maruseron.zeron;

import com.maruseron.zeron.format.CanonicalStyle;
import com.maruseron.zeron.format.SourceFormatter;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class SourceFormatterTest {
    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void formatsDeclarationsAndPreservesCommentsAndSumCaseAlignment() throws Exception {
        final var style = CanonicalStyle.load();
        final var source = """
                import zeta.value.Value;
                import alpha.value.Flag;
                // retained
                public type Choice=Text(value:String)|Flag(value:Boolean);
                public fn main(){let value=1;}
                """;

        final var result = SourceFormatter.format(source, "FormatterTest.zn", style);

        assertTrue(result.diagnostics().toString(), result.formattedSource().isPresent());
        final var formatted = result.formattedSource().orElseThrow();
        assertTrue(formatted.indexOf("import alpha.value.Flag;") < formatted.indexOf("import zeta.value.Value;"));
        assertTrue(formatted.contains("import alpha.value.Flag;\n\nimport zeta.value.Value;"));
        assertTrue(formatted.contains("// retained"));
        assertTrue(formatted.contains("public type Choice =\n      Text(value: String)\n    | Flag(value: Boolean);"));
        assertTrue(formatted.contains("public fn main() {\n    let value = 1;\n}"));
        final var repeated = SourceFormatter.format(formatted, "FormatterTest.zn", style);
        assertEquals(formatted, repeated.formattedSource().orElseThrow());
    }

    @Test
    public void formatsOnceConstructorQualifiers() throws Exception {
        final var style = CanonicalStyle.load();
        final var source = """
                class Stream{value:Int;public once constructor new;public once constructor of(value:Int)=Stream.new(value);}
                """;

        final var result = SourceFormatter.format(source, "QualifiedConstructor.zn", style);

        assertTrue(result.diagnostics().toString(), result.formattedSource().isPresent());
        final var formatted = result.formattedSource().orElseThrow();
        assertTrue(formatted, formatted.contains("public once constructor new;"));
        assertTrue(formatted, formatted.contains("public once constructor of(value: Int) = Stream.new(value);"));
        final var repeated = SourceFormatter.format(formatted, "QualifiedConstructor.zn", style);
        assertEquals(formatted, repeated.formattedSource().orElseThrow());
    }

    @Test
    public void preservesAdmissibilityMarkersAndQualifiedTypeArguments() throws Exception {
        final var style = CanonicalStyle.load();
        final var source = """
                class Box<T admits scoped+once>{value:T;
                public constructor new;public get():T=this.value;
                public borrow fn isEmpty():Boolean=false;}
                fn take(box:Box<scoped Int>):Unit=();
                fn alsoTake(box:Box<once Int>):Unit=();
                """;

        final var result = SourceFormatter.format(source, "QualifiedBox.zn", style);

        assertTrue(result.diagnostics().toString(), result.formattedSource().isPresent());
        final var formatted = result.formattedSource().orElseThrow();
        assertTrue(formatted, formatted.contains("T admits scoped + once"));
        assertTrue(formatted, formatted.contains("Box<scoped Int>"));
        assertTrue(formatted, formatted.contains("Box<once Int>"));
        final var repeated = SourceFormatter.format(formatted, "QualifiedBox.zn", style);
        assertEquals(formatted, repeated.formattedSource().orElseThrow());
    }

    @Test
    public void formatsDelegatingWitnessDeclarations() throws Exception {
        final var source = """
                contract Render<T>{label():String;}
                class Box{public constructor new;public label():String="box";}
                delegating witness Render<Box> for Box{}
                """;

        final var formatted = SourceFormatter.format(source, "DelegatingWitness.zn", CanonicalStyle.load())
                .formattedSource()
                .orElseThrow();

        assertTrue(formatted, formatted.contains("delegating witness Render<Box> for Box"));
        assertEquals(
                formatted,
                SourceFormatter.format(formatted, "DelegatingWitness.zn", CanonicalStyle.load())
                        .formattedSource()
                        .orElseThrow());
    }

    @Test
    public void preservesDocumentationCommentsBeforeDeclarations() throws Exception {
        final var source = "/// API summary\n/// More detail\npublic fn run(): Unit {}\n";
        final var formatted = SourceFormatter.format(source, "Documented.zn", CanonicalStyle.load())
                .formattedSource()
                .orElseThrow();

        assertTrue(formatted.contains("/// API summary\n/// More detail\npublic fn run(): Unit"));
        assertEquals(
                formatted,
                SourceFormatter.format(formatted, "Documented.zn", CanonicalStyle.load())
                        .formattedSource()
                        .orElseThrow());
    }

    @Test
    public void preservesDetectedLineEndingsAndDoesNotFormatInvalidSource() throws Exception {
        final var style = CanonicalStyle.load();
        final var source = "fn main(){\r\nlet value=1;\r\n}\r\n";
        final var formatted = SourceFormatter.format(source, "LineEndings.zn", style)
                .formattedSource()
                .orElseThrow();
        assertTrue(formatted.contains("\r\n"));
        assertFalse(formatted.replace("\r\n", "").contains("\n"));

        final var invalid = SourceFormatter.format("fn main( {", "Invalid.zn", style);
        assertTrue(invalid.formattedSource().isEmpty());
        assertFalse(invalid.diagnostics().isEmpty());
    }

    @Test
    public void preservesNumericSeparatorsAndRadixLiteralSpelling() throws Exception {
        final var style = CanonicalStyle.load();
        final var source = "fn main(){let decimal=1_000;let hex=0xFF_FF;let fraction=3.141_592;}";

        final var formatted = SourceFormatter.format(source, "NumericLiterals.zn", style)
                .formattedSource()
                .orElseThrow();

        assertTrue(formatted.contains("1_000"));
        assertTrue(formatted.contains("0xFF_FF"));
        assertTrue(formatted.contains("3.141_592"));
        assertEquals(
                formatted,
                SourceFormatter.format(formatted, "NumericLiterals.zn", style)
                        .formattedSource()
                        .orElseThrow());
    }

    @Test
    public void keepsCustomNumericSuffixesAdjacent() throws Exception {
        final var style = CanonicalStyle.load();
        final var source = "fn main(){let scaled=3.5m;}";

        final var formatted = SourceFormatter.format(source, "SuffixedLiteral.zn", style)
                .formattedSource()
                .orElseThrow();

        assertTrue(formatted.contains("3.5m"));
        assertEquals(
                formatted,
                SourceFormatter.format(formatted, "SuffixedLiteral.zn", style)
                        .formattedSource()
                        .orElseThrow());
    }

    @Test
    public void formatsCustomSuffixDeclarationsCanonically() throws Exception {
        final var style = CanonicalStyle.load();
        final var source = "public class BigInteger{suffix n{integer:string fromLiteralText;}}";

        final var formatted = SourceFormatter.format(source, "BigInteger.zn", style)
                .formattedSource()
                .orElseThrow();

        assertEquals("""
                public class BigInteger {
                    suffix n {
                        integer: string fromLiteralText;
                    }
                }
                """, formatted);
        assertEquals(
                formatted,
                SourceFormatter.format(formatted, "BigInteger.zn", style)
                        .formattedSource()
                        .orElseThrow());
    }

    @Test
    public void formatsNamedAndFirstClassHandlerSyntax() throws Exception {
        final var style = CanonicalStyle.load();
        final var source = """
                public handler Named{case Failure.message(_)->"";}
                fn apply(value:String~>{Failure}):String=handle(perform Failure.new())with value;
                fn inline(value:String):String=handle(perform Failure.new())with handler{case Failure.message(_)->value;};
                """;

        final var result = SourceFormatter.format(source, "Handler.zn", style);
        assertTrue(result.diagnostics().toString(), result.formattedSource().isPresent());
        final var formatted = result.formattedSource().orElseThrow();

        assertTrue(formatted, formatted.contains("public handler Named {"));
        assertTrue(formatted, formatted.contains("String ~> {Failure}"));
        assertTrue(formatted, formatted.contains(") with value;"));
        assertTrue(formatted, formatted.contains("with handler {"));
        assertTrue(formatted, formatted.contains("case Failure.message(_) -> value;"));
        assertTrue(formatted, formatted.contains("fn inline(value: String): String ="));
        assertEquals(
                formatted,
                SourceFormatter.format(formatted, "Handler.zn", style)
                        .formattedSource()
                        .orElseThrow());
    }

    @Test
    public void formatsEffectRowAliasDeclarationsIdempotently() throws Exception {
        final var style = CanonicalStyle.load();
        final var source = "public effect alias FileErrors={FileNotFound,PermissionDenied};\n"
                + "fn read():String performs FileErrors=perform FileNotFound.new();\n";

        final var result = SourceFormatter.format(source, "Alias.zn", style);
        assertTrue(result.diagnostics().toString(), result.formattedSource().isPresent());
        final var formatted = result.formattedSource().orElseThrow();

        assertTrue(formatted, formatted.contains("public effect alias FileErrors ="));
        assertTrue(formatted, formatted.contains("FileNotFound"));
        assertTrue(formatted, formatted.contains("PermissionDenied"));
        assertEquals(
                formatted,
                SourceFormatter.format(formatted, "Alias.zn", style)
                        .formattedSource()
                        .orElseThrow());
    }

    @Test
    public void normalizesMultilineCommentLineEndingsToTheFileConvention() throws Exception {
        final var style = CanonicalStyle.load();
        final var source = "fn main(){/* first\r\nsecond */let value=1;}\n";

        final var formatted = SourceFormatter.format(source, "CommentLines.zn", style)
                .formattedSource()
                .orElseThrow();

        assertFalse(formatted.contains("\r\r\n"));
        assertFalse(formatted.replace("\r\n", "").contains("\n"));
        assertTrue(formatted.contains("/* first\r\nsecond */"));
    }

    @Test
    public void keepsTrailingCommentsAttachedAndDoesNotReorderCommentedImports() throws Exception {
        final var style = CanonicalStyle.load();
        final var source = """
                import zeta.value.Value;
                // keep import order around comments
                import alpha.value.Flag;
                fn main(){let value=1;} // trailing
                fn next(){}
                """;

        final var formatted = SourceFormatter.format(source, "CommentOrder.zn", style)
                .formattedSource()
                .orElseThrow();

        assertTrue(formatted.indexOf("import zeta.value.Value;")
                < formatted.indexOf("// keep import order around comments"));
        assertTrue(formatted.indexOf("// keep import order around comments")
                < formatted.indexOf("import alpha.value.Flag;"));
        assertTrue(formatted.contains("} // trailing\n\nfn next()"));
    }

    @Test
    public void doesNotReorderImportsWhenLocalNamesCollide() throws Exception {
        final var style = CanonicalStyle.load();
        final var source = """
                import zeta.value.Value as Shared;
                import alpha.value.Flag as Shared;
                fn main(){}
                """;

        final var formatted = SourceFormatter.format(source, "AliasedImports.zn", style)
                .formattedSource()
                .orElseThrow();

        assertTrue(formatted.indexOf("import zeta.value.Value as Shared;")
                < formatted.indexOf("import alpha.value.Flag as Shared;"));
    }

    @Test
    public void appliesFunctionBreakPriorityAndPreservesOperatorSpacing() throws Exception {
        final var style = CanonicalStyle.load();
        final var source = """
                fn longName(firstParameter: String, secondParameter: String, thirdParameter: String): Boolean = firstParameter < secondParameter and secondParameter != thirdParameter and thirdParameter == firstParameter;
                """;

        final var formatted = SourceFormatter.format(source, "Wrapped.zn", style)
                .formattedSource()
                .orElseThrow();

        assertTrue(formatted.contains("): Boolean =\n"));
        assertTrue(formatted.contains("firstParameter"));
        assertTrue(formatted.contains("< secondParameter"));
        assertFalse(formatted.contains("firstParameter<secondParameter"));
        final var longLines = formatted
                .lines()
                .filter(line -> line.length() > style.maximumLineLength())
                .toList();
        assertTrue(longLines.stream().map(String::length).toList().toString(), longLines.isEmpty());
        assertEquals(
                formatted,
                SourceFormatter.format(formatted, "Wrapped.zn", style)
                        .formattedSource()
                        .orElseThrow());
    }

    @Test
    public void wrapsFunctionParametersOnlyWhenTheHeaderExceedsWidth() throws Exception {
        final var style = CanonicalStyle.load();
        final var source = """
                fn longName(firstParameterName: VeryLongTypeName, secondParameterName: AnotherVeryLongTypeName, thirdParameterName: YetAnotherLongTypeName): Boolean = true;
                """;

        final var formatted = SourceFormatter.format(source, "Parameters.zn", style)
                .formattedSource()
                .orElseThrow();

        assertTrue(formatted.contains("fn longName(\n"));
        assertTrue(formatted.contains("    firstParameterName: VeryLongTypeName,"));
        assertTrue(formatted.contains("): Boolean = true;"));
        assertEquals(
                formatted,
                SourceFormatter.format(formatted, "Parameters.zn", style)
                        .formattedSource()
                        .orElseThrow());
    }

    @Test
    public void formatsThrowsClausesAndDoesNotWrapShortMethodCalls() throws Exception {
        final var style = CanonicalStyle.load();
        final var source = """
                public external class BufferedWriter = "java.io.BufferedWriter" {
                    public mut write(value: String, offset: Int, length: Int): Unit throws java.io.IOException -> IoFailure::fromIOException;
                }
                class Calls {
                    public value(): Int = answer(1, 2);
                }
                """;

        final var formatted = SourceFormatter.format(source, "Declarations.zn", style)
                .formattedSource()
                .orElseThrow();

        assertTrue(formatted, formatted.contains("throws java.io.IOException -> IoFailure::fromIOException;"));
        assertTrue(formatted.contains("= answer(1, 2);"));
        assertTrue(formatted.lines().allMatch(line -> line.length() <= style.maximumLineLength()));
        assertEquals(
                formatted,
                SourceFormatter.format(formatted, "Declarations.zn", style)
                        .formattedSource()
                        .orElseThrow());
    }

    @Test
    public void preservesKeywordParenthesisSpacingAndAlignsMatchArms() throws Exception {
        final var style = CanonicalStyle.load();
        final var source = """
                effect Trouble {}
                fn negate(value: Boolean): Boolean = not(value);
                fn handled(): Int = handle(1) with {
                    case Trouble -> 1;
                };
                fn choose(value: Boolean): Int =
                    match(value) {
                        case true -> handle(1) with {
                            case Trouble -> not(false);
                        };
                        case false -> 0;
                    };
                """;

        final var result = SourceFormatter.format(source, "MatchLayout.zn", style);
        assertTrue(result.diagnostics().toString(), result.formattedSource().isPresent());
        final var formatted = result.formattedSource().orElseThrow();

        assertTrue(formatted, formatted.contains("= not (value);"));
        assertTrue(formatted, formatted.contains("= handle (1) with {"));
        assertTrue(formatted, formatted.contains("case true -> handle (1) with {"));
        assertTrue(
                formatted,
                formatted.contains(
                        "case true -> handle (1) with {\n            case Trouble -> not (false);\n        };\n        case false -> 0;"));
        assertEquals(
                formatted,
                SourceFormatter.format(formatted, "MatchLayout.zn", style)
                        .formattedSource()
                        .orElseThrow());
    }

    @Test
    public void keepsUnaryMinusAttachedToItsOperand() throws Exception {
        final var style = CanonicalStyle.load();
        final var source = """
                fn negative(): Int = -1;
                fn returnNegative(): Int {
                    return -1;
                }
                fn subtract(value: Int): Int = value - 1;
                fn compareNegative(value: Int): Boolean = value == -1;
                fn multiplyNegative(): Int = 2 * -1;
                """;

        final var result = SourceFormatter.format(source, "UnaryMinus.zn", style);
        assertTrue(result.diagnostics().toString(), result.formattedSource().isPresent());
        final var formatted = result.formattedSource().orElseThrow();

        assertTrue(formatted, formatted.contains("= -1;"));
        assertTrue(formatted, formatted.contains("return -1;"));
        assertTrue(formatted, formatted.contains("value - 1;"));
        assertTrue(formatted, formatted.contains("value == -1;"));
        assertTrue(formatted, formatted.contains("2 * -1;"));
        assertFalse(formatted, formatted.contains("= - 1"));
        assertFalse(formatted, formatted.contains("== - 1"));
        assertFalse(formatted, formatted.contains("* - 1"));
        assertFalse(formatted, formatted.contains("return - 1"));
        assertEquals(
                formatted,
                SourceFormatter.format(formatted, "UnaryMinus.zn", style)
                        .formattedSource()
                        .orElseThrow());
    }

    @Test
    public void formatsUnsafeHostAccessAsAPrefixExpression() throws Exception {
        final var style = CanonicalStyle.load();
        final var source = "fn value(): Int = unsafe(host.length());";

        final var result = SourceFormatter.format(source, "Unsafe.zn", style);
        assertTrue(result.diagnostics().toString(), result.formattedSource().isPresent());
        final var formatted = result.formattedSource().orElseThrow();

        assertTrue(formatted, formatted.contains("= unsafe (host.length());"));
        assertEquals(
                formatted,
                SourceFormatter.format(formatted, "Unsafe.zn", style)
                        .formattedSource()
                        .orElseThrow());
    }

    @Test
    public void keepsExternalDeclarationsCompactAndBreaksBeforeEffectsBeforeParameters() throws Exception {
        final var style = new CanonicalStyle(4, 56, true);
        final var source = """
                external fn invoke(first: Int, second: Int): Unit;
                external fn reset(): Unit;
                public external class Native = "Native" {
                    public first(): Unit;
                    public second(): Unit;
                    public invoke(first: Int, second: Int): Unit throws java.io.IOException -> IoFailure::fromIOException;
                }
                """;

        final var result = SourceFormatter.format(source, "ExternalDeclarations.zn", style);
        assertTrue(result.diagnostics().toString(), result.formattedSource().isPresent());
        final var formatted = result.formattedSource().orElseThrow();

        assertTrue(
                formatted,
                formatted.contains("external fn invoke(first: Int, second: Int): Unit;\nexternal fn reset(): Unit;"));
        assertTrue(formatted, formatted.contains("external fn reset(): Unit;\n\npublic external class Native"));
        assertTrue(formatted, formatted.contains("public first(): Unit;\n    public second(): Unit;"));
        assertTrue(
                formatted,
                formatted.contains(
                        "public invoke(first: Int, second: Int): Unit\n        throws java.io.IOException -> IoFailure::fromIOException;"));
        assertEquals(
                formatted,
                SourceFormatter.format(formatted, "ExternalDeclarations.zn", style)
                        .formattedSource()
                        .orElseThrow());
    }

    @Test
    public void formatsLongReturnTypesAndGenericClauseFollowers() throws Exception {
        final var style = CanonicalStyle.load();
        final var source = """
                public contract Hashable<T> requires Eq<T> {
                    hash(): Long;
                }
                public contract Monad<F<_>> requires Applicative<F> {
                    flatMap<A, B>(this: F<A>, transform: (A) -> F<B>): F<B>;
                }
                class Derived is Comparable<Derived> deriving Eq {
                    value: Pair<Int, String>?;
                    public substringByCodePointsStrict(start: Int, end: Int): Result<Option<String>, UnicodeError> {}
                }
                public contract Reader {
                    read(buffer: &Pair<Int, String>...): Option<Int> performs IoFailure;
                }
                """;

        final var result = SourceFormatter.format(source, "GenericFollowers.zn", style);
        assertTrue(result.diagnostics().toString(), result.formattedSource().isPresent());
        final var formatted = result.formattedSource().orElseThrow();

        assertTrue(formatted, formatted.contains("contract Hashable<T> requires Eq<T> {"));
        assertTrue(formatted, formatted.contains("contract Monad<F<_>> requires Applicative<F> {"));
        assertTrue(formatted, formatted.contains("class Derived is Comparable<Derived> deriving Eq {"));
        assertTrue(formatted, formatted.contains("Pair<Int, String>?;"));
        assertTrue(formatted, formatted.contains("&Pair<Int, String>..."));
        assertTrue(formatted, formatted.contains("Option<Int> performs IoFailure;"));
        assertTrue(formatted.lines().allMatch(line -> line.length() <= style.maximumLineLength()));
        assertEquals(
                formatted,
                SourceFormatter.format(formatted, "GenericFollowers.zn", style)
                        .formattedSource()
                        .orElseThrow());
    }

    @Test
    public void wrapsLongDeclarationClausesUnderTheirKeywords() throws Exception {
        final var style = CanonicalStyle.load();
        final var source = """
                public class LongList<T admits mutable> is Iterable<T>, Sink<T>, RandomAccess<T>, Sequenced<T>, Reversible<LongList<_>>, Foldable<LongList<_>>, Collector<LongList<_>> {
                }
                public sealed contract LongContract<T> requires FirstRequirement<T> + SecondRequirement<T> + ThirdRequirement<T> permits FirstPermittedClass, SecondPermittedClass {
                }
                public type LongChoice deriving FirstDerivedImplementation, SecondDerivedImplementation, ThirdDerivedImplementation, FourthDerivedImplementation = Value(value: Int) | Empty;
                """;

        final var result = SourceFormatter.format(source, "LongClauses.zn", style);
        assertTrue(result.diagnostics().toString(), result.formattedSource().isPresent());
        final var formatted = result.formattedSource().orElseThrow();

        assertTrue(
                formatted,
                formatted.contains("public class LongList<T admits mutable>\n"
                        + "    is Iterable<T>,\n"
                        + "       Sink<T>,\n"
                        + "       RandomAccess<T>,\n"
                        + "       Sequenced<T>,\n"
                        + "       Reversible<LongList<_>>,\n"
                        + "       Foldable<LongList<_>>,\n"
                        + "       Collector<LongList<_>> {"));
        assertTrue(
                formatted,
                formatted.contains("public sealed contract LongContract<T>\n"
                        + "    requires FirstRequirement<T> +\n"
                        + "             SecondRequirement<T> +\n"
                        + "             ThirdRequirement<T>\n"
                        + "    permits FirstPermittedClass,\n"
                        + "            SecondPermittedClass {"));
        assertTrue(
                formatted,
                formatted.contains("public type LongChoice\n"
                        + "    deriving FirstDerivedImplementation,\n"
                        + "             SecondDerivedImplementation,\n"
                        + "             ThirdDerivedImplementation,\n"
                        + "             FourthDerivedImplementation ="));
        assertTrue(formatted.lines().allMatch(line -> line.length() <= style.maximumLineLength()));
        assertEquals(
                formatted,
                SourceFormatter.format(formatted, "LongClauses.zn", style)
                        .formattedSource()
                        .orElseThrow());
    }

    @Test
    public void formatsGenericDeclarationBlocksAndSeparatesTheirMembers() throws Exception {
        final var style = CanonicalStyle.load();
        final var source = """
                class ArrayBox<T: Hashable<T>> is Foldable<ArrayBox<_>> {
                    value: String?;
                    count: Int;
                    implementation Foldable<ArrayBox<_>> {
                        fn foldLeft<A, B>(this: ArrayBox<A>, initial: B, combine: (B, A) -> B): B = this.combine(initial, combine);
                        fn fold<A, B>(this: ArrayBox<A>, initial: B, combine: (B, A) -> B): B = this.combine(initial, combine);
                    }
                }
                public extension<T> Array<T> {
                    public fn first(): T = this[0];
                }
                witness Eq<Int> for Int {
                    fn eq(other: Int): Boolean = true;
                }
                """;

        final var formatted = SourceFormatter.format(source, "GenericBlocks.zn", style)
                .formattedSource()
                .orElseThrow();

        assertTrue(formatted, formatted.contains("class ArrayBox<T: Hashable<T>> is Foldable<ArrayBox<_>> {"));
        assertTrue(formatted, formatted.contains("value: String?;"));
        assertTrue(formatted, formatted.contains("value: String?;\n    count: Int;"));
        assertTrue(formatted, formatted.contains("count: Int;\n\n    implementation Foldable<ArrayBox<_>> {"));
        assertTrue(formatted, formatted.contains("implementation Foldable<ArrayBox<_>> {"));
        assertTrue(formatted, formatted.contains("public extension<T> Array<T> {"));
        assertTrue(formatted, formatted.contains("witness Eq<Int> for Int {"));
        assertTrue(formatted.contains("this.combine(initial, combine)"));
        assertFalse(formatted.contains("Hashable <"));
        assertFalse(formatted.contains("ArrayBox <"));
        assertEquals(
                formatted,
                SourceFormatter.format(formatted, "GenericBlocks.zn", style)
                        .formattedSource()
                        .orElseThrow());
    }

    @Test
    public void formatsDelegatingHigherKindedImplementationBlocks() throws Exception {
        final var style = CanonicalStyle.load();
        final var source = """
                contract Mapper<F<_>> {
                    map<A admits mutable, B admits mutable>(this: F<A>, transform: (A) -> B): F<B>;
                }
                class Box<T admits mutable> is Mapper<Box<_>> {
                    public property value: T;
                    public constructor new;
                    public map<R admits mutable>(transform: (T) -> R): Box<R> =
                        Box<R>.new(transform(this.value));
                    delegating implementation Mapper<Box<_>> {}
                }
                """;

        final var formatted = SourceFormatter.format(source, "DelegatingImplementation.zn", style)
                .formattedSource()
                .orElseThrow();

        assertTrue(formatted, formatted.contains("    delegating implementation Mapper<Box<_>> {\n    }\n}"));
        assertFalse(formatted, formatted.contains("delegating\nimplementation"));
        assertEquals(
                formatted,
                SourceFormatter.format(formatted, "DelegatingImplementation.zn", style)
                        .formattedSource()
                        .orElseThrow());
    }

    @Test
    public void formatsDataClassInitializerBlocksAsClassMembers() throws Exception {
        final var style = CanonicalStyle.load();
        final var source = """
                data class Point(x:Int,y:Int){magnitude:Float;Point performs Failure{magnitude=1.0;}public value():Int=x;}
                """;

        final var formatted = SourceFormatter.format(source, "DataClassFormatter.zn", style)
                .formattedSource()
                .orElseThrow();

        assertTrue(formatted, formatted.contains("data class Point(x: Int, y: Int) {"));
        assertTrue(
                formatted,
                formatted.contains(
                        "    Point performs Failure {\n        magnitude = 1.0;\n    }\n\n    public value()"));
        assertEquals(
                formatted,
                SourceFormatter.format(formatted, "DataClassFormatter.zn", style)
                        .formattedSource()
                        .orElseThrow());
    }

    @Test
    public void doesNotBreakGenericTypeArgumentsInsideWrappedCalls() throws Exception {
        final var style = new CanonicalStyle(4, 50, true);
        final var source = "fn process(): Unit = outer(inner<Pair<Int, String>>(value), fallback);";

        final var formatted = SourceFormatter.format(source, "GenericCall.zn", style)
                .formattedSource()
                .orElseThrow();

        assertTrue(formatted.contains("Pair<Int, String>"));
        assertFalse(formatted.contains("Pair<Int,\n"));
        assertEquals(
                formatted,
                SourceFormatter.format(formatted, "GenericCall.zn", style)
                        .formattedSource()
                        .orElseThrow());
    }

    @Test
    public void formatsRepresentativeSourcesAsParseableIdempotentSource() throws Exception {
        final var style = CanonicalStyle.load();
        final var paths = List.of(
                TestPaths.projectFile("src", "main", "resources", "stdlib", "java", "io", "BufferedWriter.zn"),
                TestPaths.projectFile("src", "main", "resources", "stdlib", "zeron", "math", "math.zn"),
                TestPaths.projectFile("src", "main", "resources", "stdlib", "zeron", "collections", "array.zn"),
                TestPaths.projectFile(
                        "src", "main", "resources", "stdlib", "zeron", "collections", "array_iterator.zn"),
                TestPaths.projectFile("src", "main", "resources", "stdlib", "zeron", "collections", "iterable.zn"),
                TestPaths.projectFile("src", "main", "resources", "stdlib", "zeron", "collections", "list.zn"),
                TestPaths.projectFile("src", "main", "resources", "stdlib", "zeron", "collections", "map.zn"),
                TestPaths.projectFile("src", "main", "resources", "stdlib", "zeron", "lang", "option.zn"),
                TestPaths.projectFile("src", "main", "resources", "stdlib", "zeron", "lang", "result.zn"),
                TestPaths.projectFile("sample_programs", "query_engine", "src", "query", "value", "value.zn"));
        for (final var path : paths) {
            final var source = Files.readString(path, StandardCharsets.UTF_8);
            final var formatted = SourceFormatter.format(source, path.toString(), style);
            System.out.println(formatted);
            assertTrue(
                    path + ": " + formatted.diagnostics(),
                    formatted.formattedSource().isPresent());
            final var output = formatted.formattedSource().orElseThrow();
            assertTrue(
                    path + ": source line exceeds the canonical width",
                    output.lines().allMatch(line -> line.length() <= style.maximumLineLength()));
            if (path.getFileName().toString().equals("iterable.zn")) {
                assertTrue(
                        path + ": " + output,
                        output.replaceAll("\\s+", " ")
                                .contains("public contract Iterable<T admits mutable + scoped> {"));
                assertTrue(output.contains("iterator(): &Iterator<T>;"));
                assertTrue(output.contains("scoped fn iterator(): scoped & Iterator<T>;"));
                assertTrue(output.contains("default stream(): once Stream<T> = Stream.from(this);"));
                assertTrue(output.contains("for (let element in this) consumer(element);"));
            }
            if (path.getFileName().toString().equals("result.zn")) {
                assertTrue(
                        path + ": wrapped an expression that fits the canonical width",
                        output.contains("case Result.Ok(f) -> Result<B, E>.Ok(" + "f(value));"));
            }
            final var repeated = SourceFormatter.format(output, path.toString(), style);
            assertTrue(
                    path + ": " + repeated.diagnostics(),
                    repeated.formattedSource().isPresent());
            assertEquals(path.toString(), output, repeated.formattedSource().orElseThrow());
        }
    }

    @Test
    public void checkModeIsNonMutatingAndFormattingIsIdempotent() throws Exception {
        final var path = temporaryFolder.getRoot().toPath().resolve("Main.zn");
        final var source = "fn main(){let value=1;}";
        Files.writeString(path, source, StandardCharsets.UTF_8);

        final var previousOut = System.out;
        final var output = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(output, true, StandardCharsets.UTF_8));
            assertEquals(1, Zeron.runCli("fmt", "--check", path.toString()));
            assertEquals(source, Files.readString(path, StandardCharsets.UTF_8));
            assertTrue(output.toString(StandardCharsets.UTF_8).contains("would reformat:"));
        } finally {
            System.setOut(previousOut);
        }

        assertEquals(0, Zeron.runCli("fmt", path.toString()));
        final var formatted = Files.readString(path, StandardCharsets.UTF_8);
        assertFalse(source.equals(formatted));
        assertEquals(0, Zeron.runCli("fmt", "--check", path.toString()));
    }

    @Test
    public void continuesFormattingAfterAnInvalidSelectedFile() throws Exception {
        final var root = temporaryFolder.getRoot().toPath();
        final var valid = root.resolve("A.zn");
        final var invalid = root.resolve("B.zn");
        final var invalidSource = "fn broken( {";
        Files.writeString(valid, "fn main(){let value=1;}", StandardCharsets.UTF_8);
        Files.writeString(invalid, invalidSource, StandardCharsets.UTF_8);

        assertEquals(65, Zeron.runCli("fmt", root.toString()));

        assertTrue(Files.readString(valid, StandardCharsets.UTF_8).contains("fn main() {"));
        assertEquals(invalidSource, Files.readString(invalid, StandardCharsets.UTF_8));
    }

    @Test
    public void formatsIntegerRangesWithExpressionEndpointsWithoutSpaces() throws Exception {
        final var style = CanonicalStyle.load();
        final var source = """
                fn visits(values:Array<Int>,start:Int,end:Int){
                    for(let index in 0 .. values.length-1){println(values[index].toString());}
                    let range=start..end;
                    consume(-1 .. end + 1);
                    for(let value in (start .. end)){println(value.toString());}
                }
                """;

        final var formatted = SourceFormatter.format(source, "RangeFormatting.zn", style)
                .formattedSource()
                .orElseThrow();

        assertTrue(formatted, formatted.contains("for (let index in 0..values.length - 1) {"));
        assertTrue(formatted, formatted.contains("let range = start..end;"));
        assertTrue(formatted, formatted.contains("consume(-1..end + 1);"));
        assertTrue(formatted, formatted.contains("for (let value in (start..end)) {"));
        assertEquals(
                formatted,
                SourceFormatter.format(formatted, "RangeFormatting.zn", style)
                        .formattedSource()
                        .orElseThrow());
    }

    @Test
    public void formatsDoGuardClausesIdempotently() throws Exception {
        final var style = CanonicalStyle.load();
        final var source = """
                fn guarded(values:Array<Int>):Int=do{
                    let value<-values;
                    if(value>0);
                    if(value<100);
                    let doubled=value*2;
                    yield doubled;
                };
                """;

        final var formatted = SourceFormatter.format(source, "DoGuardFormatting.zn", style)
                .formattedSource()
                .orElseThrow();

        assertTrue(formatted, formatted.contains("if (value > 0);"));
        assertTrue(formatted, formatted.contains("if (value < 100);"));
        assertEquals(
                formatted,
                SourceFormatter.format(formatted, "DoGuardFormatting.zn", style)
                        .formattedSource()
                        .orElseThrow());
    }

    @Test
    public void bindsAnnotationsToTheirNamesAndArguments() throws Exception {
        final var style = CanonicalStyle.load();
        final var source = """
                package annotations;
                import zeron.test.CompileFailure;
                import zeron.test.Ignore;
                import zeron.test.Test;

                @Test
                public fn plain(): Unit {
                }

                @Test
                @Ignore(reason="not ready")
                public fn ignored(): Unit {
                }

                @CompileFailure(fixture="broken.zn",code="ZR0001")
                public fn compileFailure(): Unit {
                }

                class Box {
                    @Marker public constructor new;
                    @Marker public run(@Marker value: String): Unit {}
                    @Marker internalId: String;
                }
                """;

        final var formatted = SourceFormatter.format(source, "Annotations.zn", style)
                .formattedSource()
                .orElseThrow();

        assertTrue(formatted, formatted.contains("@Test public fn plain(): Unit"));
        assertTrue(formatted, formatted.contains("@Test @Ignore(reason = \"not ready\") public fn ignored(): Unit"));
        assertTrue(
                formatted,
                formatted.contains(
                        "@CompileFailure(fixture = \"broken.zn\", code = \"ZR0001\") public fn compileFailure(): Unit"));
        assertTrue(formatted, formatted.contains("@Marker public constructor new;"));
        assertTrue(formatted, formatted.contains("@Marker public run(@Marker value: String): Unit"));
        assertTrue(formatted, formatted.contains("@Marker internalId: String;"));
        assertFalse(formatted, formatted.contains("@ "));
        assertEquals(
                formatted,
                SourceFormatter.format(formatted, "Annotations.zn", style)
                        .formattedSource()
                        .orElseThrow());
    }

    @Test
    public void keepsASpaceBeforeArrayLiteralsButNotBeforeIndexes() throws Exception {
        final var style = CanonicalStyle.load();
        final var source = """
                fn take(values:Array<Int>){println(values.toString());}
                fn main(){
                    let first=[1,2];
                    take([3,4]);
                    take(if(true) then first else [5,6]);
                    let second=first[0];
                    let call=total()[1];
                }
                """;

        final var formatted = SourceFormatter.format(source, "ArraySpacing.zn", style)
                .formattedSource()
                .orElseThrow();

        assertTrue(formatted, formatted.contains("let first = [1, 2];"));
        assertTrue(formatted, formatted.contains("take([3, 4]);"));
        assertTrue(formatted, formatted.contains("else [5, 6]"));
        assertTrue(formatted, formatted.contains("let second = first[0];"));
        assertTrue(formatted, formatted.contains("total()[1]"));
        assertEquals(
                formatted,
                SourceFormatter.format(formatted, "ArraySpacing.zn", style)
                        .formattedSource()
                        .orElseThrow());
    }

    @Test
    public void formatsCanonicalBoundQualifiers() throws Exception {
        final var style = CanonicalStyle.load();
        final var source = "public fn hash<K:canonical Hashable<K> + Display>(key:K):Long=1L;";

        final var formatted = SourceFormatter.format(source, "Canonical.zn", style)
                .formattedSource()
                .orElseThrow();

        assertTrue(formatted, formatted.contains("K: canonical Hashable<K> + Display"));
        assertEquals(
                formatted,
                SourceFormatter.format(formatted, "Canonical.zn", style)
                        .formattedSource()
                        .orElseThrow());
    }

    @Test
    public void omitsRedundantOnceConstructorQualifiersInsideOnceClasses() throws Exception {
        final var style = CanonicalStyle.load();
        final var source = """
                public once class Stream {
                    public once constructor new;
                    public once constructor of(value: Int) = Stream.new();
                    public once fn drain(): Unit = ();
                }
                public scoped once class OnceView<T admits scoped> {
                    source: FrozenList<T>;
                    private once constructor new;
                    public once constructor from(source: FrozenList<scoped T>) = OnceView<T>.new(source);
                }
                public scoped class MixedView<T admits scoped> {
                    source: FrozenList<T>;
                    private constructor new;
                    public once constructor onceFrom(source: FrozenList<scoped T>) = MixedView<T>.new(source);
                }
                """;

        final var result = SourceFormatter.format(source, "ClassGuarantees.zn", style);
        assertTrue(result.diagnostics().toString(), result.formattedSource().isPresent());
        final var formatted = result.formattedSource().orElseThrow();

        assertTrue(formatted, formatted.contains("public once class Stream {"));
        assertTrue(formatted, formatted.contains("    public constructor new;"));
        assertTrue(formatted, formatted.contains("    public constructor of(value: Int) = Stream.new();"));
        assertTrue(formatted, formatted.contains("    public once fn drain(): Unit ="));
        assertTrue(formatted, formatted.contains("public scoped once class OnceView<T admits scoped> {"));
        assertTrue(formatted, formatted.contains("    private constructor new;"));
        assertTrue(
                formatted,
                formatted.contains(
                        "    public constructor from(source: FrozenList<scoped T>) = OnceView<T>.new(source);"));
        assertTrue(
                formatted,
                formatted.contains(
                        "    public once constructor onceFrom(source: FrozenList<scoped T>) = MixedView<T>.new(source);"));
        assertEquals(
                formatted,
                SourceFormatter.format(formatted, "ClassGuarantees.zn", style)
                        .formattedSource()
                        .orElseThrow());
    }

    @Test
    public void formatsImmutableClassModifierInCanonicalOrder() throws Exception {
        final var style = CanonicalStyle.load();
        final var source = "public immutable once class Stream { public constructor new; }\n"
                + "public immutable data class Point(x: Int, y: Int) {}\n";

        final var result = SourceFormatter.format(source, "ImmutableClasses.zn", style);
        assertTrue(result.diagnostics().toString(), result.formattedSource().isPresent());
        final var formatted = result.formattedSource().orElseThrow();
        assertTrue(formatted, formatted.contains("public immutable once class Stream {"));
        assertTrue(formatted, formatted.contains("public immutable data class Point(x: Int, y: Int) {"));
        assertEquals(
                formatted,
                SourceFormatter.format(formatted, "ImmutableClasses.zn", style)
                        .formattedSource()
                        .orElseThrow());
    }
}
