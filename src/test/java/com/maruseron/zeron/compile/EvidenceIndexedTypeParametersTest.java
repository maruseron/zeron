package com.maruseron.zeron.compile;

import com.maruseron.zeron.CompiledStandardLibraryFixture;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.domain.ResolutionError;
import com.maruseron.zeron.domain.ScopeIdAllocator;
import com.maruseron.zeron.domain.TypeFormatter;
import com.maruseron.zeron.domain.ZeronLibraryIndex;
import com.maruseron.zeron.scan.Scanner;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class EvidenceIndexedTypeParametersTest {
    @Test
    public void parsesAndFormatsWitnessBindersAndApplications() {
        final var parsed = parseCompilationUnit("Main.zn", """
                package indexed.format;
                public contract Tag<T> {
                    tag(): String;
                }
                public class Box<T with w: Tag<T>> {
                    value: T;
                    public constructor new;
                    public label(): String = this.value.tag();
                }
                public fn check<U with w: Tag<U>>(box: &Box<U with w>): String = box.label();
                """);
        final var box = parsed.declarations().stream()
                .filter(Stmt.ClassDecl.class::isInstance)
                .map(Stmt.ClassDecl.class::cast)
                .filter(candidate -> candidate.name().lexeme().endsWith("Box"))
                .findFirst()
                .orElseThrow();
        final var parameter = box.typeParameters().getFirst();
        assertEquals(1, parameter.witnessBinders().size());
        assertEquals("w", parameter.witnessBinders().getFirst().name());
        assertEquals(
                "Tag<T>",
                TypeFormatter.format(parameter.witnessBinders().getFirst().contract())
                        .replaceFirst("^.*\\.", ""));
        final var check = parsed.declarations().stream()
                .filter(Stmt.Function.class::isInstance)
                .map(Stmt.Function.class::cast)
                .filter(candidate -> candidate.name().lexeme().endsWith("check"))
                .findFirst()
                .orElseThrow();
        assertTrue(TypeFormatter.format(check.typeDescriptor()).contains("with w:"));
    }

    @Test
    public void explicitWitnessConstructorUsesTheNamedWitnessAtRuntime() throws Exception {
        final var packageName = "indexed.explicit" + suffix();
        final var unit = parse("Main.zn", """
                package %s;
                public contract Tag<T> {
                    tag(): String;
                }
                public class Key {
                    value: String;
                    public constructor new;
                    public constructor of(value: String) = Key.new(value);
                }
                public class Box<T with w: Tag<T>> {
                    value: T;
                    public constructor new;
                    public label(): String = this.value.tag();
                }
                witness ci: Tag<Key> for Key {
                    fn tag(): String = "ci";
                }
                default witness Tag<Key> for Key {
                    fn tag(): String = "canonical";
                }
                public fn run(): String {
                    let box = Box<Key with ci>.new(Key.of("value"));
                    return box.label();
                }
                """.formatted(packageName));
        assertEquals("ci", runStatic(unit, packageName, "Main", "run"));
    }

    @Test
    public void omittedWitnessDefaultsToCanonicalEvidence() throws Exception {
        final var packageName = "indexed.default" + suffix();
        final var unit = parse("Main.zn", """
                package %s;
                public contract Tag<T> {
                    tag(): String;
                }
                public class Key {
                    value: String;
                    public constructor new;
                    public constructor of(value: String) = Key.new(value);
                }
                public class Box<T with w: Tag<T>> {
                    value: T;
                    public constructor new;
                    public label(): String = this.value.tag();
                }
                default witness Tag<Key> for Key {
                    fn tag(): String = "canonical";
                }
                public fn run(): String {
                    let box = Box<Key>.new(Key.of("value"));
                    return box.label();
                }
                """.formatted(packageName));
        assertEquals("canonical", runStatic(unit, packageName, "Main", "run"));
    }

    @Test
    public void distinctWitnessesProduceDistinctTypes() {
        final var packageName = "indexed.distinct" + suffix();
        final var unit = parse("Main.zn", """
                package %s;
                public contract Tag<T> {
                    tag(): String;
                }
                public class Box<T with w: Tag<T>> {
                    value: T;
                    public constructor new;
                }
                witness first: Tag<String> for String {
                    fn tag(): String = "first";
                }
                witness second: Tag<String> for String {
                    fn tag(): String = "second";
                }
                public fn accept(box: Box<String with first>): Unit = ();
                public fn run(): Unit {
                    accept(Box<String with second>.new("value"));
                }
                """.formatted(packageName));
        final var error = resolutionError(unit, packageName + ".Main", packageName);
        assertTrue(error.getMessage(), error.getMessage().contains("Expected"));
    }

    @Test
    public void rejectsUseSiteContractAndOrdinaryWitnessArgument() {
        final var qualified = parseDiagnostics("Bad1.zn", """
                package indexed.badform;
                public contract Tag<T> { tag(): String; }
                public class Box<T with w: Tag<T>> {
                    value: T;
                    public constructor new;
                }
                public fn bad(): Unit {
                    let box = Box<String with ci: Tag<String>>.new("x");
                }
                """);
        assertTrue(
                qualified.toString(),
                qualified.stream().anyMatch(message -> message.contains("does not repeat a contract")));

        final var badArgument = parse("Bad2.zn", """
                package indexed.badarg;
                public contract Tag<T> { tag(): String; }
                public class Box<T with w: Tag<T>> {
                    value: T;
                    public constructor new;
                }
                public fn bad(value: Box<String, Int>): Unit = ();
                """);
        final var listError = resolutionError(badArgument, "indexed.badarg.Main", "indexed.badarg");
        assertTrue(listError.getMessage(), listError.getMessage().contains("argument"));
    }

    @Test
    public void rejectsCovariantWildcardAndPartialWitnessForms() {
        final var covariant = parseDiagnostics("Covariant.zn", """
                package indexed.covariant;
                public contract Tag<T> { tag(): String; }
                public class Box<out T with w: Tag<T>> {
                    value: T;
                    public constructor new;
                }
                """);
        assertTrue(covariant.toString(), covariant.stream().anyMatch(message -> message.contains("invariant")));

        final var wildcard = parseDiagnostics("Wildcard.zn", """
                package indexed.wildcard;
                public contract Tag<T> { tag(): String; }
                public class Box<T with w: Tag<T>> {
                    value: T;
                    public constructor new;
                }
                witness first: Tag<String> for String { fn tag(): String = "first"; }
                public fn bad(box: Box<_ with first>): Unit = ();
                """);
        assertTrue(wildcard.toString(), wildcard.stream().anyMatch(message -> message.contains("wildcard")));
    }

    @Test
    public void genericFunctionKeepsTheCallersWitnessAtRuntime() throws Exception {
        final var packageName = "indexed.generic" + suffix();
        final var unit = parse("Main.zn", """
                package %s;
                public contract Tag<T> {
                    tag(): String;
                }
                public class Key {
                    value: String;
                    public constructor new;
                    public constructor of(value: String) = Key.new(value);
                }
                public class Box<T with w: Tag<T>> {
                    value: T;
                    public constructor new;
                    public label(): String = this.value.tag();
                }
                witness ci: Tag<Key> for Key {
                    fn tag(): String = "ci";
                }
                default witness Tag<Key> for Key {
                    fn tag(): String = "canonical";
                }
                public fn label<K with w: Tag<K>>(box: &Box<K with w>): String = box.label();
                public fn forward<U with wu: Tag<U>>(box: &Box<U with wu>): String = label(box);
                public fn run(): String {
                    let named = Box<Key with ci>.new(Key.of("named"));
                    let canonical = Box<Key>.new(Key.of("canonical"));
                    return label(named) + ":" + label(canonical) + ":" + forward(named);
                }
                """.formatted(packageName));
        assertEquals("ci:canonical:ci", runStatic(unit, packageName, "Main", "run"));
    }

    @Test
    public void canonicalBinderForwardsToArbitraryBinder() throws Exception {
        final var packageName = "indexed.canonicalforward" + suffix();
        final var unit = parse("Main.zn", """
                package %s;
                public contract Tag<T> {
                    tag(): String;
                }
                public class Key {
                    value: String;
                    public constructor new;
                    public constructor of(value: String) = Key.new(value);
                }
                public class Box<T with w: Tag<T>> {
                    value: T;
                    public constructor new;
                    public label(): String = this.value.tag();
                }
                default witness Tag<Key> for Key {
                    fn tag(): String = "canonical";
                }
                public fn putAny<K with kh: Tag<K>>(box: &Box<K with kh>): String = box.label();
                public fn putCanonical<K with kc: canonical Tag<K>>(box: &Box<K with kc>): String =
                        putAny(box);
                public fn run(): String = putCanonical(Box<Key>.new(Key.of("value")));
                """.formatted(packageName));
        assertEquals("canonical", runStatic(unit, packageName, "Main", "run"));
    }

    @Test
    public void arbitraryBinderCannotForwardToCanonicalBinder() {
        final var unit = parse("CanonicalBind.zn", """
                package indexed.canonicalbind;
                public contract Tag<T> { tag(): String; }
                public class Box<T with w: canonical Tag<T>> {
                    value: T;
                    public constructor new;
                }
                public fn bad<K with kh: Tag<K>>(box: &Box<K with kh>): Unit = ();
                """);
        final var error = resolutionError(unit, "indexed.canonicalbind.Main", "indexed.canonicalbind");
        assertTrue(error.getMessage(), error.getMessage().contains("cannot forward to canonical binder"));
    }

    @Test
    public void multipleBindersRequireAllWitnessesInOrder() {
        final var partial = parse("Partial.zn", """
                package indexed.partial;
                public contract Tag<T> { tag(): String; }
                public class PairBox<T with first: Tag<T> with second: Tag<T>> {
                    value: T;
                    public constructor new;
                }
                public fn bad(value: PairBox<String with ci>): Unit = ();
                """);
        final var error = resolutionError(partial, "indexed.partial.Main", "indexed.partial");
        assertTrue(error.getMessage(), error.getMessage().contains("partial witness list"));
    }

    @Test
    public void separateCompilationPreservesBindersAndAppliedWitnessKeys() throws Exception {
        final var suffix = suffix();
        final var libraryPackage = "indexedlib" + suffix;
        final var clientPackage = "indexedclient" + suffix;
        final var libraryRoot = newOutputDirectory();
        final var library = parse("Library.zn", """
                package %s;
                public contract Tag<T> {
                    tag(): String;
                }
                public class Key {
                    value: String;
                    public constructor new;
                    public constructor of(value: String) = Key.new(value);
                }
                public class Box<T with w: Tag<T>> {
                    value: T;
                    public constructor new;
                    public label(): String = this.value.tag();
                }
                public witness ci: Tag<Key> for Key {
                    fn tag(): String = "ci";
                }
                default witness Tag<Key> for Key {
                    fn tag(): String = "canonical";
                }
                public fn label<K with w: Tag<K>>(box: &Box<K with w>): String = box.label();
                """.formatted(libraryPackage));
        final var client = parse("Main.zn", """
                package %s;
                import %s.Box;
                import %s.Key;
                import %s.label;
                import witness %s.ci;
                public fn accept(box: &Box<Key with ci>): String = box.label();
                public fn run(): String {
                    let named = label(Box<Key with ci>.new(Key.of("named")));
                    let canonical = label(Box<Key>.new(Key.of("canonical")));
                    return accept(Box<Key with ci>.new(Key.of("accepted"))) + ":" + named + ":" + canonical;
                }
                """.formatted(
                        clientPackage, libraryPackage, libraryPackage, libraryPackage, libraryPackage));
        try {
            deleteTree(Path.of("dist"));
            final var libraryCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(library), libraryPackage + ".Library", libraryPackage);
            libraryCompiler.resolve();
            libraryCompiler.compile();
            copyTree(Path.of("dist"), libraryRoot);
            final var libraryIndex = ZeronLibraryIndex.readFromDirectory(libraryRoot);
            final var exportedLabel = libraryIndex.declarations().stream()
                    .filter(ZeronLibraryIndex.FunctionExport.class::isInstance)
                    .map(ZeronLibraryIndex.FunctionExport.class::cast)
                    .filter(function -> function.qualifiedName().equals(libraryPackage + ".label"))
                    .findFirst()
                    .orElseThrow();
            assertEquals(
                    1,
                    exportedLabel
                            .signature()
                            .typeParameters()
                            .getFirst()
                            .witnessBinders()
                            .size());
            assertEquals(
                    "w",
                    exportedLabel
                            .signature()
                            .typeParameters()
                            .getFirst()
                            .witnessBinders()
                            .getFirst()
                            .name());
            final var parameter =
                    (com.maruseron.zeron.domain.GenericDescriptor) ((com.maruseron.zeron.domain.ReferenceDescriptor)
                                    exportedLabel.signature().parameters().getFirst())
                            .baseType();
            assertEquals(
                    com.maruseron.zeron.domain.WitnessReference.Kind.VARIABLE,
                    parameter.witnessesFor(0).getFirst().kind());

            deleteTree(Path.of("dist"));
            final var clientCompiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(client), clientPackage + ".Main", clientPackage, List.of(libraryIndex));
            clientCompiler.resolve();
            clientCompiler.compile();
            final var clientIndex = ZeronLibraryIndex.readFromDirectory(Path.of("dist"));
            final var exportedAccept = clientIndex.declarations().stream()
                    .filter(ZeronLibraryIndex.FunctionExport.class::isInstance)
                    .map(ZeronLibraryIndex.FunctionExport.class::cast)
                    .filter(function -> function.qualifiedName().equals(clientPackage + ".accept"))
                    .findFirst()
                    .orElseThrow();
            final var acceptParameter =
                    (com.maruseron.zeron.domain.GenericDescriptor) ((com.maruseron.zeron.domain.ReferenceDescriptor)
                                    exportedAccept.signature().parameters().getFirst())
                            .baseType();
            assertEquals("ci", acceptParameter.witnessesFor(0).getFirst().sourceName());
            assertEquals(
                    com.maruseron.zeron.domain.WitnessReference.Kind.NAMED,
                    acceptParameter.witnessesFor(0).getFirst().kind());
            try (final var loader = CompiledStandardLibraryFixture.classLoader(Path.of("dist"), libraryRoot)) {
                assertEquals(
                        "ci:ci:canonical",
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
    public void omittedWitnessFailsWithoutCanonicalEvidence() {
        final var unit = parse("NoCanonical.zn", """
                package indexed.nocanonical;
                public contract Tag<T> { tag(): String; }
                public class Key {
                    value: String;
                    public constructor new;
                    public constructor of(value: String) = Key.new(value);
                }
                public class Box<T with w: Tag<T>> {
                    value: T;
                    public constructor new;
                }
                witness ci: Tag<Key> for Key { fn tag(): String = "ci"; }
                public fn bad(): Box<Key> = Box<Key>.new(Key.of("x"));
                """);
        final var error = resolutionError(unit, "indexed.nocanonical.Main", "indexed.nocanonical");
        assertTrue(error.getMessage(), error.getMessage().contains("canonical"));
    }

    @Test
    public void explicitCallTypeArgumentsChooseAndDefaultWitnesses() throws Exception {
        final var packageName = "indexed.explicitcall" + suffix();
        final var unit = parse("Main.zn", """
                package %s;
                public contract Tag<T> { tag(): String; }
                public class Key {
                    value: String;
                    public constructor new;
                    public constructor of(value: String) = Key.new(value);
                }
                public class Box<T with w: Tag<T>> {
                    value: T;
                    public constructor new;
                    public label(): String = this.value.tag();
                }
                witness ci: Tag<Key> for Key { fn tag(): String = "ci"; }
                default witness Tag<Key> for Key { fn tag(): String = "canonical"; }
                public fn label<K with w: Tag<K>>(box: &Box<K with w>): String = box.label();
                public fn run(): String {
                    let named = label<Key with ci>(Box<Key with ci>.new(Key.of("a")));
                    let canonical = label<Key>(Box<Key>.new(Key.of("b")));
                    return named + ":" + canonical;
                }
                """.formatted(packageName));
        assertEquals("ci:canonical", runStatic(unit, packageName, "Main", "run"));
    }

    @Test
    public void forgetfulUpcastLosesIndexAndPreservesRuntimeWitness() throws Exception {
        final var packageName = "indexed.upcast" + suffix();
        final var unit = parse("Main.zn", """
                package %s;
                public contract Tag<T> { tag(): String; }
                public contract Labeled<T> { label(): String; }
                public class Key {
                    value: String;
                    public constructor new;
                    public constructor of(value: String) = Key.new(value);
                }
                public class Box<T with w: Tag<T>> is Labeled<T> {
                    value: T;
                    public constructor new;
                    public label(): String = this.value.tag();
                }
                witness ci: Tag<Key> for Key { fn tag(): String = "ci"; }
                public fn run(): String {
                    let precise = Box<Key with ci>.new(Key.of("x"));
                    let abstracted: Labeled<Key> = precise;
                    return abstracted.label();
                }
                """.formatted(packageName));
        assertEquals("ci", runStatic(unit, packageName, "Main", "run"));
    }

    @Test
    public void runtimeTypeTestsAndCastsRejectWitnessIndexes() {
        final var tested = parse("Test.zn", """
                package indexed.typetest;
                public contract Tag<T> { tag(): String; }
                public class Key { public constructor new; }
                public class Box<T with w: Tag<T>> {
                    value: T;
                    public constructor new;
                }
                witness ci: Tag<Key> for Key { fn tag(): String = "ci"; }
                public fn bad(value: Any): Boolean = value is Box<Key with ci>;
                """);
        final var testError = resolutionError(tested, "indexed.typetest.Main", "indexed.typetest");
        assertTrue(testError.getMessage(), testError.getMessage().contains("cannot distinguish witness indexes"));

        final var cast = parse("Cast.zn", """
                package indexed.typecast;
                public contract Tag<T> { tag(): String; }
                public class Key { public constructor new; }
                public class Box<T with w: Tag<T>> {
                    value: T;
                    public constructor new;
                }
                witness ci: Tag<Key> for Key { fn tag(): String = "ci"; }
                public fn bad(value: Any): Box<Key with ci>? = value as? Box<Key with ci>;
                """);
        final var castError = resolutionError(cast, "indexed.typecast.Main", "indexed.typecast");
        assertTrue(castError.getMessage(), castError.getMessage().contains("cannot distinguish witness indexes"));
    }

    @Test
    public void prerequisiteContractIsNotProjectedFromBinder() {
        final var unit = parse("Prerequisite.zn", """
                package indexed.prerequisite;
                public contract Base<T> { base(): String; }
                public contract Tag<T> requires Base<T> { tag(): String; }
                public class Key { public constructor new; }
                public class Box<T with w: Base<T>> {
                    value: T;
                    public constructor new;
                }
                default witness Base<Key> for Key { fn base(): String = "base"; }
                witness ci: Tag<Key> for Key { fn tag(): String = "ci"; }
                public fn bad<K with kh: Tag<K>>(box: &Box<K with kh>): Unit = ();
                """);
        final var error = resolutionError(unit, "indexed.prerequisite.Main", "indexed.prerequisite");
        assertTrue(error.getMessage(), error.getMessage().contains("expects"));
    }

    @Test
    public void rejectsRedundantOrdinaryBoundForBinderContract() {
        final var diagnostics = parseDiagnostics("Redundant.zn", """
                package indexed.redundant;
                public contract Tag<T> { tag(): String; }
                public class Box<T: Tag<T> with w: Tag<T>> {
                    value: T;
                    public constructor new;
                }
                """);
        assertTrue(
                diagnostics.toString(),
                diagnostics.stream().anyMatch(message -> message.contains("already repeated as an ordinary bound")));
    }

    @Test
    public void hktApplicationUsesTheCanonicalIndex() throws Exception {
        final var packageName = "indexed.hkt" + suffix();
        final var unit = parse("Main.zn", """
                package %s;
                public contract Tag<T> { tag(): String; }
                public class Key {
                    value: String;
                    public constructor new;
                    public constructor of(value: String) = Key.new(value);
                }
                public class Box<T with w: Tag<T>> {
                    value: T;
                    public constructor new;
                    public label(): String = this.value.tag();
                }
                default witness Tag<Key> for Key { fn tag(): String = "canonical"; }
                public fn identity<F<_>>(value: F<Key>): F<Key> = value;
                public fn run(): String =
                        identity<Box<_>>(Box<Key>.new(Key.of("value"))).label();
                """.formatted(packageName));
        assertEquals("canonical", runStatic(unit, packageName, "Main", "run"));
    }

    @Test
    public void hktApplicationFailsWithoutCanonicalEvidence() {
        final var unit = parse("HktMissing.zn", """
                package indexed.hktmissing;
                public contract Tag<T> { tag(): String; }
                public class Key {
                    value: String;
                    public constructor new;
                    public constructor of(value: String) = Key.new(value);
                }
                public class Box<T with w: Tag<T>> {
                    value: T;
                    public constructor new;
                    public label(): String = this.value.tag();
                }
                witness ci: Tag<Key> for Key { fn tag(): String = "ci"; }
                public fn identity<F<_>>(value: F<Key>): F<Key> = value;
                public fn run(): String =
                        identity<Box<_>>(Box<Key with ci>.new(Key.of("value"))).label();
                """);
        final var error = resolutionError(unit, "indexed.hktmissing.Main", "indexed.hktmissing");
        assertTrue(error.getMessage(), error.getMessage().contains("canonical"));
    }

    @Test
    public void alphaRenamingAndCanonicalIndexesCompareEqual() {
        final var contract = new com.maruseron.zeron.domain.NominalDescriptor("Tag");
        final var key = new com.maruseron.zeron.domain.NominalDescriptor("Key");
        final var scopeIds = new ScopeIdAllocator();
        final var leftParameter = new com.maruseron.zeron.domain.TypeParameterDescriptor(
                scopeIds.nextTypeParameterScopeId(), "K", List.of());
        leftParameter.initializeWitnessBinders(
                List.of(new com.maruseron.zeron.domain.WitnessBinder("kh", contract, false, 0)));
        final var rightParameter = new com.maruseron.zeron.domain.TypeParameterDescriptor(
                scopeIds.nextTypeParameterScopeId(), "U", List.of());
        rightParameter.initializeWitnessBinders(
                List.of(new com.maruseron.zeron.domain.WitnessBinder("ku", contract, false, 0)));
        final var leftRef = com.maruseron.zeron.domain.WitnessReference.boundVariable(
                leftParameter, 0, "kh", contract, leftParameter);
        final var rightRef = com.maruseron.zeron.domain.WitnessReference.boundVariable(
                rightParameter, 0, "ku", contract, rightParameter);
        final var left = new com.maruseron.zeron.domain.GenericDescriptor(
                new com.maruseron.zeron.domain.NominalDescriptor("Box"),
                List.of(leftParameter),
                false,
                false,
                List.of(),
                List.of(),
                List.of(List.of(leftRef)));
        final var right = new com.maruseron.zeron.domain.GenericDescriptor(
                new com.maruseron.zeron.domain.NominalDescriptor("Box"),
                List.of(rightParameter),
                false,
                false,
                List.of(),
                List.of(),
                List.of(List.of(rightRef)));
        final var renamed = com.maruseron.zeron.domain.TypeSubstitution.substitute(
                right, java.util.Map.of(rightParameter, leftParameter));
        assertEquals(left, renamed);

        final var canonicalLeft = new com.maruseron.zeron.domain.GenericDescriptor(
                new com.maruseron.zeron.domain.NominalDescriptor("Box"),
                List.of(key),
                false,
                false,
                List.of(),
                List.of(),
                List.of(List.of(com.maruseron.zeron.domain.WitnessReference.canonical("first", contract, key))));
        final var canonicalRight = new com.maruseron.zeron.domain.GenericDescriptor(
                new com.maruseron.zeron.domain.NominalDescriptor("Box"),
                List.of(key),
                false,
                false,
                List.of(),
                List.of(),
                List.of(List.of(com.maruseron.zeron.domain.WitnessReference.canonical("second", contract, key))));
        assertEquals(canonicalLeft, canonicalRight);
        assertEquals(canonicalLeft.hashCode(), canonicalRight.hashCode());
        assertTrue(!leftRef.equals(com.maruseron.zeron.domain.WitnessReference.boundVariable(
                leftParameter, 1, "kh", contract, leftParameter)));
    }

    @Test
    public void nestedWitnessAttachesToTheCompletePrecedingArgument() {
        final var unit = parseCompilationUnit("Nested.zn", """
                package indexed.nested;
                public contract Tag<T> { tag(): String; }
                public class Inner<T> { public constructor new; }
                public class Outer<A, B> { public constructor new; }
                public fn innerWitness(value: Outer<Inner<String with ci>, Int>): Unit = ();
                public fn outerWitness(value: Outer<Inner<String> with cj, Int>): Unit = ();
                """);
        final var functions = unit.declarations().stream()
                .filter(Stmt.Function.class::isInstance)
                .map(Stmt.Function.class::cast)
                .toList();
        final var inner = (com.maruseron.zeron.domain.GenericDescriptor) functions
                .getFirst()
                .typeDescriptor()
                .parameters()
                .getFirst()
                .getClass()
                .cast(functions.getFirst().typeDescriptor().parameters().getFirst());
        final var innerArgument = (com.maruseron.zeron.domain.GenericDescriptor)
                inner.typeParameters().getFirst();
        assertEquals(1, innerArgument.witnessArguments().size());
        assertEquals("ci", innerArgument.witnessesFor(0).getFirst().sourceName());
        assertTrue(inner.witnessArguments().isEmpty());
        final var outer = (com.maruseron.zeron.domain.GenericDescriptor)
                functions.getLast().typeDescriptor().parameters().getFirst();
        assertEquals("cj", outer.witnessesFor(0).getFirst().sourceName());
        assertTrue(((com.maruseron.zeron.domain.GenericDescriptor)
                        outer.typeParameters().getFirst())
                .witnessArguments()
                .isEmpty());
    }

    private static com.maruseron.zeron.domain.TypeDescriptor boxType(final Stmt.ClassDecl declaration) {
        return com.maruseron.zeron.domain.TypeDescriptor.genericOf(
                com.maruseron.zeron.domain.TypeDescriptor.ofName("Box"),
                new java.util.ArrayList<com.maruseron.zeron.domain.TypeDescriptor>(declaration.typeParameters()));
    }

    private static CompilationUnit parse(final String path, final String source) {
        return Parser.of(Scanner.from(source, path).scanTokens()).parseCompilationUnit(path);
    }

    private static CompilationUnit parseCompilationUnit(final String path, final String source) {
        final var parsed = Parser.of(Scanner.from(source, path).scanTokens()).parseCompilationUnitWithDiagnostics(path);
        if (!parsed.diagnostics().isEmpty()) {
            throw new AssertionError(parsed.diagnostics().toString());
        }
        return parsed.compilationUnit();
    }

    private static List<String> parseDiagnostics(final String path, final String source) {
        final var parsed = Parser.of(Scanner.from(source, path).scanTokens()).parseCompilationUnitWithDiagnostics(path);
        final var messages = new ArrayList<String>();
        parsed.diagnostics().forEach(diagnostic -> messages.add(diagnostic.message()));
        return messages;
    }

    private static ResolutionError resolutionError(
            final CompilationUnit unit, final String mainClass, final String packageName) {
        final var output = newOutputDirectory();
        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(unit), mainClass, packageName, List.of(), true, List.of(), output);
            return assertThrows(ResolutionError.class, compiler::resolve);
        } finally {
            deleteTree(output);
        }
    }

    private static Object runStatic(
            final CompilationUnit unit, final String packageName, final String className, final String methodName)
            throws Exception {
        final var output = newOutputDirectory();
        try {
            final var compiler = CompiledStandardLibraryFixture.forCompilationUnits(
                    List.of(unit), packageName + "." + className, packageName, List.of(), true, List.of(), output);
            compiler.resolve();
            compiler.compile();
            try (final var loader = CompiledStandardLibraryFixture.urlClassLoader(
                    new java.net.URL[] {output.toUri().toURL()},
                    EvidenceIndexedTypeParametersTest.class.getClassLoader())) {
                return loader.loadClass(packageName + "." + className)
                        .getMethod(methodName)
                        .invoke(null);
            }
        } finally {
            deleteTree(output);
        }
    }

    private static Path newOutputDirectory() {
        try {
            return Files.createTempDirectory(Path.of("target"), "zeron-indexed-output-");
        } catch (final Exception error) {
            throw new RuntimeException(error);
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

    private static void deleteTree(final Path root) {
        if (root == null || !Files.exists(root)) return;
        try (var paths = Files.walk(root)) {
            for (final var path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (final Exception error) {
            throw new RuntimeException(error);
        }
    }

    private static String suffix() {
        return UUID.randomUUID().toString().replace("-", "");
    }
}
