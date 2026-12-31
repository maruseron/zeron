package com.maruseron.zeron.analize;

import com.maruseron.zeron.CompiledStandardLibraryFixture;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.domain.ResolutionError;
import com.maruseron.zeron.domain.ZeronLibraryIndex;
import com.maruseron.zeron.scan.Scanner;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class SumTypeTest {
    @Test
    public void constructsMatchesAndSharesNullarySingletons() throws Exception {
        final var programName = "SumProgram" + UUID.randomUUID().toString().replace("-", "");
        final var someName = "Choice$$sum$Some";
        final var emptyName = "Choice$$sum$Empty";
        final var source = """
                type Choice<T> = Some(value: T) | Empty;
                fn payload(): Int = match (Choice.Some(42)) {
                    case Choice.Some(value) -> value;
                    case Choice.Empty() -> 0;
                };
                fn empty(): Choice<Int> = Choice.Empty();
                fn sameEmpty(): Boolean = Choice<Int>.Empty() === Choice<Int>.Empty();
                """;
        final var compiler = CompiledStandardLibraryFixture.compilationService(parse(source), programName);
        try {
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                final var program = loader.loadClass(programName);
                assertEquals(42, program.getMethod("payload").invoke(null));
                assertEquals(true, program.getMethod("sameEmpty").invoke(null));
                final var singleton = loader.loadClass(emptyName).getDeclaredField("$zeron$singleton");
                singleton.setAccessible(true);
                assertSame(program.getMethod("empty").invoke(null), singleton.get(null));
            }
        } finally {
            Files.deleteIfExists(Path.of("dist", programName + ".class"));
            Files.deleteIfExists(Path.of("dist", "Choice.class"));
            Files.deleteIfExists(Path.of("dist", someName + ".class"));
            Files.deleteIfExists(Path.of("dist", emptyName + ".class"));
        }
    }

    @Test
    public void matchesLiteralsAndProductPatternsInsideSumPayloads() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var programName = "NestedPattern" + suffix;
        final var sumName = "MaybePattern" + suffix;
        final var productName = "PointPattern" + suffix;
        final var source = """
                public type %s<T> = Some(value: T) | Empty;
                public type %s = (x: Int, y: Int);
                fn classify(value: %s<Int>): Int = match (value) {
                    case Some(1) -> 1;
                    case Some(_) -> 2;
                    case Empty() -> 0;
                };
                fn classifyPoint(value: %s<%s>): Int = match (value) {
                    case Some(%s(0, _)) -> 10;
                    case Some(%s(_, _)) -> 20;
                    case Empty() -> 0;
                };
                fn one(): %s<Int> = %s.Some(1);
                fn other(): %s<Int> = %s.Some(7);
                fn origin(): %s<%s> = %s.Some(%s.new(0, 5));
                fn point(): %s<%s> = %s.Some(%s.new(3, 5));
                """.formatted(
                        sumName,
                        productName,
                        sumName,
                        sumName,
                        productName,
                        productName,
                        productName,
                        sumName,
                        sumName,
                        sumName,
                        sumName,
                        sumName,
                        productName,
                        sumName,
                        productName,
                        sumName,
                        productName,
                        sumName,
                        productName);
        final var compiler = CompiledStandardLibraryFixture.compilationService(parse(source), programName);
        try {
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                final var program = loader.loadClass(programName);
                final var maybe = loader.loadClass(sumName);
                assertEquals(
                        1,
                        program.getMethod("classify", maybe)
                                .invoke(null, program.getMethod("one").invoke(null)));
                assertEquals(
                        2,
                        program.getMethod("classify", maybe)
                                .invoke(null, program.getMethod("other").invoke(null)));
                assertEquals(
                        10,
                        program.getMethod("classifyPoint", maybe)
                                .invoke(null, program.getMethod("origin").invoke(null)));
                assertEquals(
                        20,
                        program.getMethod("classifyPoint", maybe)
                                .invoke(null, program.getMethod("point").invoke(null)));
            }
        } finally {
            Files.deleteIfExists(Path.of("dist", programName + ".class"));
            Files.deleteIfExists(Path.of("dist", sumName + ".class"));
            Files.deleteIfExists(Path.of("dist", sumName + "$$sum$Some.class"));
            Files.deleteIfExists(Path.of("dist", sumName + "$$sum$Empty.class"));
            Files.deleteIfExists(Path.of("dist", productName + ".class"));
        }
    }

    @Test
    public void comparesGenericRecursiveSumsStructurally() throws Exception {
        final var programName = "SumEquality" + UUID.randomUUID().toString().replace("-", "");
        final var source = """
                import zeron.lang.Eq;
                type Tree<T> = Branch(value: T, next: Tree<T>?) | Empty;
                fn same<T: Eq<T>>(left: Tree<T>, right: Tree<T>): Boolean = left == right;
                fn empty(): Tree<Int> = Tree.Empty();
                fn branch(value: Int, next: Tree<Int>?): Tree<Int> = Tree.Branch(value, next);
                fn equalTrees(): Boolean = same(branch(1, empty()), branch(1, empty()));
                fn differentValues(): Boolean = same(branch(1, null), branch(2, null));
                fn differentCases(): Boolean = same(empty(), branch(1, null));
                fn equalNullTails(): Boolean = same(branch(1, null), branch(1, null));
                """;
        final var compiler = CompiledStandardLibraryFixture.compilationService(parse(source), programName);
        try {
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                final var program = loader.loadClass(programName);
                assertTrue((Boolean) program.getMethod("equalTrees").invoke(null));
                assertFalse((Boolean) program.getMethod("differentValues").invoke(null));
                assertFalse((Boolean) program.getMethod("differentCases").invoke(null));
                assertTrue((Boolean) program.getMethod("equalNullTails").invoke(null));
            }

        } finally {
            Files.deleteIfExists(Path.of("dist", programName + ".class"));
            Files.deleteIfExists(Path.of("dist", "Tree.class"));
            Files.deleteIfExists(Path.of("dist", "Tree$$sum$Branch.class"));
            Files.deleteIfExists(Path.of("dist", "Tree$$sum$Empty.class"));
        }
    }

    @Test
    public void comparesDirectRecursiveSumPayloadsStructurally() throws Exception {
        final var programName =
                "DirectRecursiveSumEquality" + UUID.randomUUID().toString().replace("-", "");
        final var source = """
                import zeron.lang.Eq;
                type List<T> = Nil | Cons(head: T, tail: List<T>);
                fn same<T: Eq<T>>(left: List<T>, right: List<T>): Boolean = left == right;
                fn nil(): List<Int> = List.Nil();
                fn cons(head: Int, tail: List<Int>): List<Int> = List.Cons(head, tail);
                fn equalLists(): Boolean = same(cons(1, nil()), cons(1, nil()));
                fn differentTails(): Boolean = same(cons(1, nil()), cons(1, cons(2, nil())));
                """;
        final var compiler = CompiledStandardLibraryFixture.compilationService(parse(source), programName);
        try {
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                final var program = loader.loadClass(programName);
                assertTrue((Boolean) program.getMethod("equalLists").invoke(null));
                assertFalse((Boolean) program.getMethod("differentTails").invoke(null));
            }
        } finally {
            Files.deleteIfExists(Path.of("dist", programName + ".class"));
            Files.deleteIfExists(Path.of("dist", "List.class"));
            Files.deleteIfExists(Path.of("dist", "List$$sum$Cons.class"));
            Files.deleteIfExists(Path.of("dist", "List$$sum$Nil.class"));
        }
    }

    @Test
    public void comparesSumValuesAgainstWrittenCaseConstructors() throws Exception {
        final var programName =
                "SumConstructorEquality" + UUID.randomUUID().toString().replace("-", "");
        final var source = """
                type Kind = First | Second | Third;
                fn first(): Kind = Kind.First();
                fn second(): Kind = Kind.Second();
                fn isSecond(kind: Kind): Boolean = kind == Kind.Second();
                fn differentCases(): Boolean = Kind.First() == Kind.Second();
                """;
        final var compiler = CompiledStandardLibraryFixture.compilationService(parse(source), programName);
        try {
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                final var program = loader.loadClass(programName);
                final var kind = loader.loadClass("Kind");
                assertFalse((Boolean) program.getMethod("isSecond", kind)
                        .invoke(null, program.getMethod("first").invoke(null)));
                assertTrue((Boolean) program.getMethod("isSecond", kind)
                        .invoke(null, program.getMethod("second").invoke(null)));
                assertFalse((Boolean) program.getMethod("differentCases").invoke(null));
            }
        } finally {
            Files.deleteIfExists(Path.of("dist", programName + ".class"));
            Files.deleteIfExists(Path.of("dist", "Kind.class"));
            for (final var caseName : List.of("First", "Second", "Third")) {
                Files.deleteIfExists(Path.of("dist", "Kind$$sum$" + caseName + ".class"));
            }
        }
    }

    @Test
    public void initializesPrimitiveMatchesPayloadBindingsWithZero() throws Exception {
        final var programName =
                "PrimitivePayloadMatch" + UUID.randomUUID().toString().replace("-", "");
        final var tokenType = "PrimitiveToken" + UUID.randomUUID().toString().replace("-", "");
        final var source = """
                public type %s = Letter(value: Char) | Octet(value: Byte) | Empty;
                fn letter(value: Char): %s = %s.Letter(value);
                fn octet(value: Byte): %s = %s.Octet(value);
                fn letterCode(token: %s): Int =
                    if (token matches %s.Letter(c)) then c.toInt() else -1;
                fn octetCode(token: %s): Int =
                    if (token matches %s.Octet(b)) then b.toInt() else -1;
                """.formatted(
                tokenType, tokenType, tokenType, tokenType, tokenType, tokenType, tokenType, tokenType, tokenType);
        final var compiler = CompiledStandardLibraryFixture.compilationService(parse(source), programName);
        try {
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                final var program = loader.loadClass(programName);
                final var token = loader.loadClass(tokenType);
                final var letter = program.getMethod("letter", int.class).invoke(null, 65);
                final var octet = program.getMethod("octet", byte.class).invoke(null, (byte) 7);
                assertEquals(65, program.getMethod("letterCode", token).invoke(null, letter));
                assertEquals(7, program.getMethod("octetCode", token).invoke(null, octet));
            }
        } finally {
            Files.deleteIfExists(Path.of("dist", programName + ".class"));
            Files.deleteIfExists(Path.of("dist", tokenType + ".class"));
            for (final var caseName : List.of("Letter", "Octet", "Empty")) {
                Files.deleteIfExists(Path.of("dist", tokenType + "$$sum$" + caseName + ".class"));
            }
        }
    }

    @Test
    public void retainsSumEqualityAcrossCompiledLibraryBoundaries() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "sumlib" + suffix;
        final var appPackage = "sumapp" + suffix;
        final var libraryOutput = Files.createTempDirectory(Path.of("target"), "zeron-sum-library-");
        final var appOutput = Files.createTempDirectory(Path.of("target"), "zeron-sum-client-");
        final var libraryUnit = parse("Library.zn", """
                package %s;
                public type Maybe<T> = Value(value: T) | Empty;
                """.formatted(libraryPackage));
        try {
            final var libraryCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(libraryUnit),
                    libraryPackage + ".Library",
                    libraryPackage,
                    List.of(),
                    true,
                    List.of(),
                    libraryOutput);
            libraryCompiler.resolve();
            libraryCompiler.compile();
            final var index = ZeronLibraryIndex.readFromDirectory(libraryOutput);

            final var appUnit = parse("Main.zn", """
                    package %s;
                    import %s.Maybe;
                    import zeron.lang.Eq;
                    fn same<T: Eq<T>>(left: Maybe<T>, right: Maybe<T>): Boolean = left == right;
                    fn value(value: Int): Maybe<Int> = Maybe.Value(value);
                    fn equal(): Boolean = same(value(7), value(7));
                    """.formatted(appPackage, libraryPackage));
            final var appCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(appUnit), appPackage + ".Main", appPackage, List.of(index), true, List.of(), appOutput);
            appCompiler.resolve();
            appCompiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {
                        appOutput.toUri().toURL(), libraryOutput.toUri().toURL()
                    },
                    getClass().getClassLoader())) {
                assertTrue((Boolean) loader.loadClass(appPackage + ".Main")
                        .getMethod("equal")
                        .invoke(null));
            }
        } finally {
            deleteTree(appOutput);
            deleteTree(libraryOutput);
        }
    }

    @Test
    public void requiresPayloadEvidenceAndRejectsSumEqualityWitnesses() {
        assertThrows(
                ResolutionError.class,
                () -> CompiledStandardLibraryFixture.compilationService(parse("""
                type Box<T> = Boxed(value: T);
                fn invalid<T>(left: Box<T>, right: Box<T>): Boolean = left == right;
                """), "MissingSumEq")
                        .resolve());
        assertThrows(
                ResolutionError.class,
                () -> CompiledStandardLibraryFixture.compilationService(parse("""
                import zeron.lang.Eq;
                type Marker = Red | Blue;
                witness Eq<Marker> for Marker {
                    fn eq(other: Marker): Boolean = true;
                }
                """), "OverriddenSumEq")
                        .resolve());
    }

    @Test
    public void matchesSumCasesByUnqualifiedName() throws Exception {
        final var programName = "ShortSumMatch" + UUID.randomUUID().toString().replace("-", "");
        final var source = """
                type Choice<T> = Some(value: T) | Empty;
                fn payload(choice: Choice<Int>): Int = match (choice) {
                    case Some(value) -> value;
                    case Empty() -> 0;
                };
                fn makeChoice(): Choice<Int> = Choice.Some(42);
                fn makeEmpty(): Choice<Int> = Choice<Int>.Empty();
                """;
        final var compiler = CompiledStandardLibraryFixture.compilationService(parse(source), programName);
        try {
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                final var program = loader.loadClass(programName);
                final var choice = program.getMethod("makeChoice").invoke(null);
                final var empty = program.getMethod("makeEmpty").invoke(null);
                final var choiceType = loader.loadClass("Choice");
                assertEquals(42, program.getMethod("payload", choiceType).invoke(null, choice));
                assertEquals(0, program.getMethod("payload", choiceType).invoke(null, empty));
            }
        } finally {
            Files.deleteIfExists(Path.of("dist", programName + ".class"));
            Files.deleteIfExists(Path.of("dist", "Choice.class"));
            Files.deleteIfExists(Path.of("dist", "Choice$$sum$Some.class"));
            Files.deleteIfExists(Path.of("dist", "Choice$$sum$Empty.class"));
        }
    }

    @Test
    public void resolvesNamespaceFunctionsAlongsideSumConstructors() throws Exception {
        final var programName = "SumNamespace" + UUID.randomUUID().toString().replace("-", "");
        final var source = """
                type Choice = Some(value: Int) | Empty;
                namespace Choice {
                    fn make(value: Int): Choice = Choice.Some(value);
                }
                fn result(): Int = match (Choice.make(42)) {
                    case Some(value) -> value;
                    case Empty() -> 0;
                };
                """;
        final var compiler = CompiledStandardLibraryFixture.compilationService(parse(source), programName);
        try {
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                assertEquals(
                        42, loader.loadClass(programName).getMethod("result").invoke(null));
            }
        } finally {
            Files.deleteIfExists(Path.of("dist", programName + ".class"));
            Files.deleteIfExists(Path.of("dist", "Choice.class"));
            Files.deleteIfExists(Path.of("dist", "Choice$$sum$Some.class"));
            Files.deleteIfExists(Path.of("dist", "Choice$$sum$Empty.class"));
            Files.deleteIfExists(Path.of("dist", "$zeron$Namespace$Choice.class"));
        }
    }

    @Test
    public void rejectsNamespaceFunctionsThatCollideWithSumCases() {
        final var error = assertThrows(ResolutionError.class, () -> new ResolutionService().resolve(parse("""
                type Choice = Some(value: Int) | Empty;
                namespace Choice {
                    fn Some(value: Int): Choice = Choice.Empty();
                }
                fn invalid(): Choice = Choice.Some(42);
                """)));

        assertEquals(
                "Ambiguous name: both a sum case constructor and namespace function are declared.", error.getMessage());
    }

    @Test
    public void rejectsNonExhaustiveAndMalformedSumPatterns() {
        assertThrows(ResolutionError.class, () -> new ResolutionService().resolve(parse("""
                type Choice = First | Second;
                fn invalid(): Int = match (Choice.First()) {
                    case Choice.First() -> 1;
                };
                """)));
        assertThrows(ResolutionError.class, () -> new ResolutionService().resolve(parse("""
                type Choice = Pair(left: Int, right: Int);
                fn invalid(): Int = match (Choice.Pair(1, 2)) {
                    case Choice.Pair(value) -> value;
                };
                """)));
    }

    @Test
    public void refinesSumCasesAndBindsPayloadsInSuccessfulMatches() throws Exception {
        final var programName = "SumRefinement" + UUID.randomUUID().toString().replace("-", "");
        final var source = """
                type Choice<T> = Some(value: T) | Empty;
                fn makeChoice(): Choice<Int> = Choice.Some(42);
                fn byType(choice: Choice<Int>): Int =
                    if (choice is Choice.Some) then choice.value else 0;
                fn byMatch(choice: Choice<Int>): Int =
                    if (choice matches Choice.Some(value)) then value else 0;
                fn byStatement(choice: Choice<Int>): Int {
                    if (choice matches Choice.Some(value)) { return value; }
                    return 0;
                }
                fn byWhile(choice: Choice<Int>): Int {
                    while (choice matches Choice.Some(value)) {
                        return value;
                    }
                    return 0;
                }
                """;
        final var compiler = CompiledStandardLibraryFixture.compilationService(parse(source), programName);
        try {
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                final var program = loader.loadClass(programName);
                final var choice = program.getMethod("makeChoice").invoke(null);
                assertEquals(
                        42,
                        program.getMethod("byType", loader.loadClass("Choice")).invoke(null, choice));
                assertEquals(
                        42,
                        program.getMethod("byMatch", loader.loadClass("Choice")).invoke(null, choice));
                assertEquals(
                        42,
                        program.getMethod("byStatement", loader.loadClass("Choice"))
                                .invoke(null, choice));
                assertEquals(
                        42,
                        program.getMethod("byWhile", loader.loadClass("Choice")).invoke(null, choice));
            }
        } finally {
            Files.deleteIfExists(Path.of("dist", programName + ".class"));
            Files.deleteIfExists(Path.of("dist", "Choice.class"));
            Files.deleteIfExists(Path.of("dist", "Choice$$sum$Some.class"));
            Files.deleteIfExists(Path.of("dist", "Choice$$sum$Empty.class"));
        }
    }

    @Test
    public void refinesNegativeSumCaseTestsThroughGroupingAndNot() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var programName = "NegativeSumFlow" + suffix;
        final var optionType = "OptionFlow" + suffix;
        final var choiceType = "ChoiceFlow" + suffix;
        final var source = """
                public type %s<T> = Some(value: T) | None;
                public type %s<T> = First | Second | Third(value: T);
                fn some(): %s<Int> = %s.Some(42);
                fn third(): %s<Int> = %s.Third(17);
                fn afterNegative(option: %s<Int>): Int {
                    if (option matches %s.None()) { return 0; }
                    return option.value;
                }
                fn grouped(option: %s<Int>): Int =
                    if ((option matches %s.None())) then 0 else option.value;
                fn negated(option: %s<Int>): Int =
                    if (not (option matches %s.None())) then option.value else 0;
                fn negatedPayload(option: %s<Int>): Int =
                    if (not (option matches %s.Some(value))) then 0 else value;
                fn multi(choice: %s<Int>): Int {
                    if (choice matches %s.First()) { return 1; }
                    if (choice matches %s.Second()) { return 2; }
                    return choice.value;
                }
                """.formatted(
                        optionType,
                        choiceType,
                        optionType,
                        optionType,
                        choiceType,
                        choiceType,
                        optionType,
                        optionType,
                        optionType,
                        optionType,
                        optionType,
                        optionType,
                        optionType,
                        optionType,
                        choiceType,
                        choiceType,
                        choiceType);
        final var compiler = CompiledStandardLibraryFixture.compilationService(parse(source), programName);
        try {
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                final var program = loader.loadClass(programName);
                final var option = program.getMethod("some").invoke(null);
                final var choice = program.getMethod("third").invoke(null);
                assertEquals(
                        42,
                        program.getMethod("afterNegative", loader.loadClass(optionType))
                                .invoke(null, option));
                assertEquals(
                        42,
                        program.getMethod("grouped", loader.loadClass(optionType))
                                .invoke(null, option));
                assertEquals(
                        42,
                        program.getMethod("negated", loader.loadClass(optionType))
                                .invoke(null, option));
                assertEquals(
                        42,
                        program.getMethod("negatedPayload", loader.loadClass(optionType))
                                .invoke(null, option));
                assertEquals(
                        17,
                        program.getMethod("multi", loader.loadClass(choiceType)).invoke(null, choice));
            }
        } finally {
            Files.deleteIfExists(Path.of("dist", programName + ".class"));
            for (final var sumType : List.of(optionType, choiceType)) {
                Files.deleteIfExists(Path.of("dist", sumType + ".class"));
                Files.deleteIfExists(Path.of("dist", sumType + "$$sum$Some.class"));
                Files.deleteIfExists(Path.of("dist", sumType + "$$sum$None.class"));
                Files.deleteIfExists(Path.of("dist", sumType + "$$sum$First.class"));
                Files.deleteIfExists(Path.of("dist", sumType + "$$sum$Second.class"));
                Files.deleteIfExists(Path.of("dist", sumType + "$$sum$Third.class"));
            }
        }
    }

    @Test
    public void negativeFlowRefinementDoesNotApplyToIsTestsOrNullableSums() {
        assertThrows(ResolutionError.class, () -> new ResolutionService().resolve(parse("""
                type Option = Some(value: Int) | None;
                fn invalid(option: Option): Int {
                    if (option is Option.None) { return 0; }
                    return option.value;
                }
                """)));
        assertThrows(ResolutionError.class, () -> new ResolutionService().resolve(parse("""
                type Option = Some(value: Int) | None;
                fn invalid(option: Option?): Int {
                    if (option matches Option.None()) { return 0; }
                    return option.value;
                }
                """)));
        assertThrows(ResolutionError.class, () -> new ResolutionService().resolve(parse("""
                type Option = Some(value: Int) | None;
                fn invalid(initial: Option): Int {
                    let mut option = initial;
                    if (option matches Option.None()) {
                        option = Option.None();
                    }
                    return option.value;
                }
                """)));
    }

    @Test
    public void rejectsSumPayloadReadsWithoutCaseRefinement() {
        assertThrows(ResolutionError.class, () -> new ResolutionService().resolve(parse("""
                type Choice = Some(value: Int) | Empty;
                fn invalid(choice: Choice): Int = choice.value;
                """)));
    }

    @Test
    public void supportsMatchesBindingsInChainedConditions() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var programName = "ChainedMatch" + suffix;
        final var choiceType = "ChainedChoice" + suffix;
        final var source = """
                public type %s = Some(value: Int) | Other(value: Int) | Empty;
                fn some(value: Int): %s = %s.Some(value);
                fn other(value: Int): %s = %s.Other(value);
                fn empty(): %s = %s.Empty();
                fn chained(choice: %s): Int =
                    if (choice matches %s.Some(value) and value > 0) then value else 0;
                fn alternatively(choice: %s): Int =
                    if (choice matches %s.Some(value) or choice matches %s.Other(value))
                    then value else 0;
                """.formatted(
                        choiceType,
                        choiceType,
                        choiceType,
                        choiceType,
                        choiceType,
                        choiceType,
                        choiceType,
                        choiceType,
                        choiceType,
                        choiceType,
                        choiceType,
                        choiceType);
        final var compiler = CompiledStandardLibraryFixture.compilationService(parse(source), programName);
        try {
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                final var program = loader.loadClass(programName);
                final var choice = loader.loadClass(choiceType);
                assertEquals(
                        42,
                        program.getMethod("chained", choice)
                                .invoke(
                                        null,
                                        program.getMethod("some", int.class).invoke(null, 42)));
                assertEquals(
                        0,
                        program.getMethod("chained", choice)
                                .invoke(
                                        null,
                                        program.getMethod("some", int.class).invoke(null, 0)));
                assertEquals(
                        7,
                        program.getMethod("alternatively", choice)
                                .invoke(
                                        null,
                                        program.getMethod("other", int.class).invoke(null, 7)));
                assertEquals(
                        0,
                        program.getMethod("alternatively", choice)
                                .invoke(null, program.getMethod("empty").invoke(null)));
            }
        } finally {
            Files.deleteIfExists(Path.of("dist", programName + ".class"));
            Files.deleteIfExists(Path.of("dist", choiceType + ".class"));
            for (final var caseName : List.of("Some", "Other", "Empty")) {
                Files.deleteIfExists(Path.of("dist", choiceType + "$$sum$" + caseName + ".class"));
            }
        }
        assertThrows(ResolutionError.class, () -> new ResolutionService().resolve(parse("""
                type Choice = Some(value: Int) | Empty;
                fn invalid(choice: Choice): Int =
                    if (choice matches Choice.Some(value)) then 1 else value;
                """)));
        assertThrows(ResolutionError.class, () -> new ResolutionService().resolve(parse("""
                type Choice = Some(value: Int) | Empty;
                fn invalid(choice: Choice): Int =
                    if (choice matches Choice.Some(value) or choice matches Choice.Empty())
                    then value else 0;
                """)));
    }

    @Test
    public void refinesStableMemberPathsAndReadsImplicitProperties() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var programName = "StableMemberFlow" + suffix;
        final var holderType = "Holder" + suffix;
        final var treeType = "Tree" + suffix;
        final var source = """
                public type %s = Leaf(value: Int) | Branch(next: %s?);
                public class %s {
                    public property tree: %s?;
                    public constructor new;
                    public leafValue(): Int =
                        if (tree matches %s.Leaf(value)) then tree.value else 0;
                }
                fn makeHolder(tree: %s?): %s = %s.new(tree);
                fn makeLeaf(value: Int): %s = %s.Leaf(value);
                fn read(holder: %s): Int =
                    if (holder.tree matches %s.Leaf(value)) then holder.tree.value else 0;
                fn isLeaf(holder: %s): Boolean =
                    if (holder.tree is %s.Leaf) then holder.tree.value > 0 else false;
                fn implicit(holder: %s): Int = holder.leafValue();
                """.formatted(
                        treeType,
                        treeType,
                        holderType,
                        treeType,
                        treeType,
                        treeType,
                        holderType,
                        holderType,
                        treeType,
                        treeType,
                        holderType,
                        treeType,
                        holderType,
                        treeType,
                        holderType);
        final var compiler = CompiledStandardLibraryFixture.compilationService(parse(source), programName);
        try {
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                final var program = loader.loadClass(programName);
                final var holder = loader.loadClass(holderType);
                final var tree = loader.loadClass(treeType);
                final var leaf = program.getMethod("makeLeaf", int.class).invoke(null, 42);
                final var instance = program.getMethod("makeHolder", tree).invoke(null, leaf);
                assertEquals(42, program.getMethod("read", holder).invoke(null, instance));
                assertEquals(true, program.getMethod("isLeaf", holder).invoke(null, instance));
                assertEquals(42, program.getMethod("implicit", holder).invoke(null, instance));
            }
        } finally {
            for (final var name : List.of(programName, holderType, treeType)) {
                Files.deleteIfExists(Path.of("dist", name + ".class"));
            }
            for (final var caseName : List.of("Leaf", "Branch")) {
                Files.deleteIfExists(Path.of("dist", treeType + "$$sum$" + caseName + ".class"));
            }
        }
        assertThrows(ResolutionError.class, () -> new ResolutionService().resolve(parse("""
                type FlowWriteTree = Leaf(value: Int) | Branch;
                class FlowWriteHolder {
                    public property tree: FlowWriteTree?;
                    public constructor new;
                }
                fn invalid(holder: FlowWriteHolder): Int {
                    let mut current = holder;
                    if (current.tree is FlowWriteTree.Leaf) {
                        current = FlowWriteHolder.new(null);
                        return current.tree.value;
                    }
                    return 0;
                }
                """)));
    }

    @Test
    public void doesNotRefineThroughCustomOrMutableMembers() {
        assertThrows(ResolutionError.class, () -> new ResolutionService().resolve(parse("""
                class Custom {
                    raw: Int;
                    public constructor new;
                    public property value: Any? {
                        get = if (this.raw > 0) then this.raw else null;
                    }
                }
                fn invalid(custom: Custom): Int =
                    if (custom.value is Int) then custom.value + 1 else 0;
                """)));
        assertThrows(ResolutionError.class, () -> new ResolutionService().resolve(parse("""
                class Mutable {
                    public mut property value: Any?;
                    public constructor new;
                }
                fn invalid(mutable: Mutable): Int =
                    if (mutable.value is Int) then mutable.value + 1 else 0;
                """)));
    }

    @Test
    public void supportsExtensionsAndWitnessesTargetingGenericSums() throws Exception {
        final var programName = "SumEvidence" + UUID.randomUUID().toString().replace("-", "");
        final var source = """
                type Choice<T> = Just(value: T) | Nothing;
                extension<T> Choice<T> {
                    public fn hasValue(): Boolean = this is Choice.Just;
                    public fn valueOr(fallback: T): T =
                        if (this is Choice.Just) then this.value else fallback;
                }
                contract Label {
                    label(): String;
                }
                witness<T> Label for Choice<T> {
                    fn label(): String = match (this) {
                        case Choice.Just(_) -> "just";
                        case Choice.Nothing() -> "nothing";
                    };
                }
                fn throughBound<T: Label admits mutable>(value: T): String = value.label();
                fn run(): String =
                    if (Choice.Just(42).hasValue())
                    then throughBound(Choice.Just(42))
                    else "missing";
                fn fallback(): Int = Choice<Int>.Nothing().valueOr(7);
                """;
        final var unit = Parser.of(Scanner.from(source, programName + ".zn").scanTokens())
                .parseCompilationUnit(programName + ".zn");
        final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(List.of(unit), programName, "");
        try {
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                final var program = loader.loadClass(programName);
                assertEquals("just", program.getMethod("run").invoke(null));
                assertEquals(7, program.getMethod("fallback").invoke(null));
            }
        } finally {
            Files.deleteIfExists(Path.of("dist", programName + ".class"));
            Files.deleteIfExists(Path.of("dist", "Choice.class"));
            Files.deleteIfExists(Path.of("dist", "Choice$$sum$Just.class"));
            Files.deleteIfExists(Path.of("dist", "Choice$$sum$Nothing.class"));
            Files.deleteIfExists(Path.of("dist", "Label.class"));
            Files.deleteIfExists(Path.of("dist", "$zeron$Namespace$Choice.class"));
        }
    }

    @Test
    public void reportsUnknownStarImportedPatternTypeWithoutInventingItsPackage() {
        final var importedUnit = Parser.of(Scanner.from("""
                package imported;
                public class Available {
                    public constructor new;
                }
                """).scanTokens()).parseCompilationUnit(null);
        final var unit = Parser.of(Scanner.from("""
                package client;
                import imported.*;
                type Choice = Selected | Empty;
                fn invalid(): String = match (Choice.Selected()) {
                    case Missing.Empty() -> "missing";
                    case Choice.Selected() -> "selected";
                };
                """).scanTokens()).parseCompilationUnit(null);
        final var error = assertThrows(
                ResolutionError.class, () -> new ResolutionService().resolveUnits(List.of(importedUnit, unit)));

        assertEquals("Unknown type 'Missing'.", error.getMessage());
    }

    @Test
    public void roundTripsCaseLocalParametersAndBoundsThroughLibraryMetadata() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "caselib" + suffix;
        final var appPackage = "caseapp" + suffix;
        final var libraryOutput = Files.createTempDirectory(Path.of("target"), "zeron-case-library-");
        final var appOutput = Files.createTempDirectory(Path.of("target"), "zeron-case-client-");
        final var libraryUnit = parse("Library.zn", """
                package %s;
                import zeron.lang.Comparable;
                public type IO<A admits mutable> = Pure(value: A) | Bind<B admits mutable>(source: IO<A>, transform: (A) -> IO<B>);
                public type Sorted<A: Comparable<A>> = Empty | Cons(head: A, tail: Sorted<A>);
                """.formatted(libraryPackage));
        try {
            final var libraryCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(libraryUnit),
                    libraryPackage + ".Library",
                    libraryPackage,
                    List.of(),
                    true,
                    List.of(),
                    libraryOutput);
            libraryCompiler.resolve();
            libraryCompiler.compile();
            final var index = ZeronLibraryIndex.readFromDirectory(libraryOutput);
            final var io = (ZeronLibraryIndex.SumExport) index.declarations().stream()
                    .filter(declaration -> declaration instanceof ZeronLibraryIndex.SumExport sum
                            && sum.qualifiedName().equals(libraryPackage + ".IO"))
                    .findFirst()
                    .orElseThrow();
            final var bind = io.cases().stream()
                    .filter(sumCase -> sumCase.name().equals("Bind"))
                    .findFirst()
                    .orElseThrow();
            assertEquals(1, bind.typeParameters().size());
            assertEquals("B", bind.typeParameters().getFirst().name());
            assertTrue(bind.typeParameters().getFirst().admitsMutableArguments());
            final var sorted = (ZeronLibraryIndex.SumExport) index.declarations().stream()
                    .filter(declaration -> declaration instanceof ZeronLibraryIndex.SumExport sum
                            && sum.qualifiedName().equals(libraryPackage + ".Sorted"))
                    .findFirst()
                    .orElseThrow();
            assertFalse(sorted.typeParameters().getFirst().bounds().isEmpty());

            final var appUnit = parse("Main.zn", """
                    package %s;
                    import %s.IO;
                    import %s.Sorted;
                    fn inc(x: Int): IO<Int> = IO.Pure(x + 1);
                    fn make(): IO<Int> = IO.Bind<Int>(IO.Pure(1), inc);
                    fn read(io: IO<Int>): Int = match (io) {
                        case IO.Pure(value) -> value;
                        case Bind<let B>(source, transform) -> 1;
                    };
                    fn result(): Int = read(make());
                    fn sorted(): Sorted<Int> = Sorted.Cons(1, Sorted.Empty());
                    """.formatted(appPackage, libraryPackage, libraryPackage));
            final var appCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(appUnit), appPackage + ".Main", appPackage, List.of(index), true, List.of(), appOutput);
            appCompiler.resolve();
            appCompiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {
                        appOutput.toUri().toURL(), libraryOutput.toUri().toURL()
                    },
                    getClass().getClassLoader())) {
                assertEquals(
                        1,
                        loader.loadClass(appPackage + ".Main")
                                .getMethod("result")
                                .invoke(null));
            }
        } finally {
            deleteTree(appOutput);
            deleteTree(libraryOutput);
        }
    }

    @Test
    public void resolvesCrossLibrarySumCaseTestsThroughImports() throws Exception {
        final var suffix = UUID.randomUUID().toString().replace("-", "");
        final var libraryPackage = "caselookuplib" + suffix;
        final var appPackage = "caselookupapp" + suffix;
        final var libraryOutput = Files.createTempDirectory(Path.of("target"), "zeron-case-lookup-library-");
        final var appOutput = Files.createTempDirectory(Path.of("target"), "zeron-case-lookup-client-");
        final var libraryUnit = parse("Library.zn", """
                package %s;
                public type Box = Full | Empty;
                """.formatted(libraryPackage));
        try {
            final var libraryCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(libraryUnit),
                    libraryPackage + ".Library",
                    libraryPackage,
                    List.of(),
                    true,
                    List.of(),
                    libraryOutput);
            libraryCompiler.resolve();
            libraryCompiler.compile();
            final var index = ZeronLibraryIndex.readFromDirectory(libraryOutput);
            final var appUnit = parse("Main.zn", """
                    package %s;
                    import %s.Box;
                    fn make(): Box = Box.Full();
                    fn result(): Boolean = make() is Box.Full;
                    """.formatted(appPackage, libraryPackage));
            final var appCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(appUnit), appPackage + ".Main", appPackage, List.of(index), true, List.of(), appOutput);
            appCompiler.resolve();
            appCompiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {
                        appOutput.toUri().toURL(), libraryOutput.toUri().toURL()
                    },
                    getClass().getClassLoader())) {
                assertEquals(
                        true,
                        loader.loadClass(appPackage + ".Main")
                                .getMethod("result")
                                .invoke(null));
            }
        } finally {
            deleteTree(appOutput);
            deleteTree(libraryOutput);
        }
    }

    @Test
    public void rejectsPublicSumsWithNonPublicPayloadTypes() {
        final var error = assertThrows(ResolutionError.class, () -> new ResolutionService().resolve(parse("""
                class Secret {}
                public type Leaky = Full(value: Secret);
                """)));
        assertTrue(error.getMessage(), error.getMessage().contains("non-public payload type"));
    }

    @Test
    public void supportsBoundedSumParametersAndCaseLocalParameters() throws Exception {
        final var programName = "BoundedSum" + UUID.randomUUID().toString().replace("-", "");
        final var source = """
                import zeron.lang.Comparable;
                type Sorted<A: Comparable<A>> = Empty | Cons(head: A, tail: Sorted<A>);
                type Tagged<A> = Value(value: A) | Tag<B>(value: B);
                type IO<A> = Pure(value: A) | Bind<B>(source: IO<A>, transform: (A) -> IO<B>);
                fn sorted(): Sorted<Int> = Sorted.Cons(1, Sorted.Empty());
                fn bound<A: Comparable<A>>(value: A): Sorted<A> = Sorted.Cons(value, Sorted.Empty());
                fn tagged(): Tagged<Int> = Tagged.Tag<Int>(42);
                fn read(tagged: Tagged<Int>): Int = match (tagged) {
                    case Tagged.Value(value) -> value;
                    case Tagged.Tag<let B>(value) -> 1;
                };
                fn result(): Int = read(tagged());
                fn inc(x: Int): IO<Int> = IO.Pure(x + 1);
                fn bind(): IO<Int> {
                    let source: IO<Int> = IO.Pure(1);
                    return IO.Bind<Int>(source, inc);
                }
                fn readIO(io: IO<Int>): Int = match (io) {
                    case IO.Pure(value) -> value;
                    case IO.Bind<let B>(source, transform) -> 1;
                };
                fn ioResult(): Int = readIO(bind());
                """;
        final var compiler = CompiledStandardLibraryFixture.compilationService(parse(source), programName);
        try {
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                assertEquals(
                        1, loader.loadClass(programName).getMethod("result").invoke(null));
                assertEquals(
                        1, loader.loadClass(programName).getMethod("ioResult").invoke(null));
            }
        } finally {
            Files.deleteIfExists(Path.of("dist", programName + ".class"));
            Files.deleteIfExists(Path.of("dist", "Sorted.class"));
            Files.deleteIfExists(Path.of("dist", "Sorted$$sum$Empty.class"));
            Files.deleteIfExists(Path.of("dist", "Sorted$$sum$Cons.class"));
            Files.deleteIfExists(Path.of("dist", "Tagged.class"));
            Files.deleteIfExists(Path.of("dist", "Tagged$$sum$Value.class"));
            Files.deleteIfExists(Path.of("dist", "Tagged$$sum$Tag.class"));
            Files.deleteIfExists(Path.of("dist", "IO.class"));
            Files.deleteIfExists(Path.of("dist", "IO$$sum$Pure.class"));
            Files.deleteIfExists(Path.of("dist", "IO$$sum$Bind.class"));
        }
    }

    @Test
    public void restrictsUnqualifiedCaseConstructionToMatchArms() {
        assertThrows(ResolutionError.class, () -> new ResolutionService().resolve(parse("""
                type Choice = Some(value: Int) | Empty;
                fn invalid(): Choice = Some(42);
                """)));
        assertThrows(ResolutionError.class, () -> new ResolutionService().resolve(parse("""
                type Choice = Some(value: Int) | Empty;
                fn invalid(): Choice = Empty();
                """)));
        assertThrows(ResolutionError.class, () -> new ResolutionService().resolve(parse("""
                type Choice = Some(value: Int) | Empty;
                fn wraps(choice: Choice): Choice = pass(Some(1));
                fn pass(choice: Choice): Choice = choice;
                """)));
    }

    @Test
    public void permitsUnqualifiedCaseConstructionInsideMatchArms() throws Exception {
        final var programName = "ArmConstruction" + UUID.randomUUID().toString().replace("-", "");
        final var source = """
                type Choice = Some(value: Int) | Empty;
                fn shift(choice: Choice): Choice = match (choice) {
                    case Some(value) -> Some(value + 1);
                    case Empty() -> Some(0);
                };
                fn read(choice: Choice): Int = match (choice) {
                    case Some(value) -> value;
                    case Empty() -> -1;
                };
                fn result(): Int = read(shift(Choice.Some(41)));
                """;
        final var compiler = CompiledStandardLibraryFixture.compilationService(parse(source), programName);
        try {
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {Path.of("dist").toUri().toURL()},
                    getClass().getClassLoader())) {
                assertEquals(
                        42, loader.loadClass(programName).getMethod("result").invoke(null));
            }
        } finally {
            Files.deleteIfExists(Path.of("dist", programName + ".class"));
            Files.deleteIfExists(Path.of("dist", "Choice.class"));
            Files.deleteIfExists(Path.of("dist", "Choice$$sum$Some.class"));
            Files.deleteIfExists(Path.of("dist", "Choice$$sum$Empty.class"));
        }
    }

    private static List<Stmt> parse(final String source) {
        return Parser.of(Scanner.from(source).scanTokens()).parse();
    }

    private static CompilationUnit parse(final String sourcePath, final String source) {
        return Parser.of(Scanner.from(source, sourcePath).scanTokens()).parseCompilationUnit(sourcePath);
    }

    private static void deleteTree(final Path path) throws Exception {
        if (!Files.exists(path)) return;
        try (var paths = Files.walk(path)) {
            for (final var entry : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(entry);
            }
        }
    }
}
