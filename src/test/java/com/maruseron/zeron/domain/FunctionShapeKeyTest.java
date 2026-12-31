package com.maruseron.zeron.domain;

import com.maruseron.zeron.analize.ResolutionService;
import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.scan.Scanner;

import org.junit.Test;

import java.lang.constant.MethodTypeDesc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class FunctionShapeKeyTest {
    @Test
    public void ignoresFunctionNamesAndIsStable() {
        final var first = function("first", TypeDescriptor.ofInt(), TypeDescriptor.ofString());
        final var second = function("second", TypeDescriptor.ofInt(), TypeDescriptor.ofString());

        assertEquals(FunctionShapeKey.of(first), FunctionShapeKey.of(second));
        assertEquals(FunctionShapeNames.interfaceName(first), FunctionShapeNames.interfaceName(second));
        assertTrue(FunctionShapeNames.interfaceName(first).startsWith("zeron.runtime.Lambda$V3$1$String$To$Int$"));
        assertTrue(FunctionShapeNames.interfaceName(first)
                .matches("zeron\\.runtime\\.Lambda\\$V3\\$1\\$String\\$To\\$Int\\$[0-9a-f]{16}"));
        assertTrue(FunctionShapeKey.of(first).canonicalEncoding().startsWith("zeron-function-shape-v3;"));
    }

    @Test
    public void versionsTheRenderedNameSeparatelyFromTheCanonicalEncoding() {
        final var function = function("a", TypeDescriptor.ofInt(), TypeDescriptor.ofString());

        assertEquals("zeron-function-shape-v3", FunctionShapeKey.CANONICAL_ENCODING_VERSION);
        assertEquals("V3", FunctionShapeNames.NAME_FORMAT_VERSION);
        assertTrue(FunctionShapeNames.interfaceName(function)
                .startsWith("zeron.runtime.Lambda$" + FunctionShapeNames.NAME_FORMAT_VERSION + "$"));
        assertTrue(FunctionShapeKey.of(function)
                .canonicalEncoding()
                .startsWith(FunctionShapeKey.CANONICAL_ENCODING_VERSION + ";"));
    }

    @Test
    public void keepsTheReadablePartOfTheShapeNameBounded() {
        final var parameters = new TypeDescriptor[24];
        for (var index = 0; index < parameters.length; index++) {
            parameters[index] = TypeDescriptor.ofName("example.AVeryLongParameterTypeName" + index);
        }
        final var key = FunctionShapeKey.of(function("wide", TypeDescriptor.ofUnit(), parameters));
        final var name = FunctionShapeNames.interfaceName(key);

        assertTrue(
                "Readable signatures are bounded: " + name,
                key.readableSignature().length() <= 64);
        assertTrue("The name keeps its version prefix: " + name, name.startsWith("zeron.runtime.Lambda$V3$"));
        assertTrue(
                "The name keeps a 16-hex content prefix: " + name,
                name.matches("zeron\\.runtime\\.Lambda\\$V3\\$.*\\$[0-9a-f]{16}"));
    }

    @Test
    public void distinguishesHiddenSlotsFromOrdinaryShapes() {
        final var ordinary = function("ordinary", TypeDescriptor.ofString(), TypeDescriptor.ofInt());
        final var evidence = function("evidence", TypeDescriptor.ofString(), TypeDescriptor.ofInt())
                .withHiddenSlots(1, 0);
        final var twoDescriptors = function("descriptors", TypeDescriptor.ofString(), TypeDescriptor.ofInt())
                .withHiddenSlots(0, 2);

        assertNotEquals(FunctionShapeKey.of(ordinary), FunctionShapeKey.of(evidence));
        assertNotEquals(FunctionShapeKey.of(evidence), FunctionShapeKey.of(twoDescriptors));
        assertTrue(FunctionShapeKey.of(evidence).canonicalEncoding().startsWith("zeron-function-shape-v3-e1-d0;"));
        assertNotEquals(FunctionShapeNames.interfaceName(ordinary), FunctionShapeNames.interfaceName(evidence));
    }

    @Test
    public void distinguishesParameterOrderAndReturnType() {
        final var intThenString =
                function("a", TypeDescriptor.ofBoolean(), TypeDescriptor.ofInt(), TypeDescriptor.ofString());
        final var stringThenInt =
                function("b", TypeDescriptor.ofBoolean(), TypeDescriptor.ofString(), TypeDescriptor.ofInt());
        final var differentReturn =
                function("c", TypeDescriptor.ofString(), TypeDescriptor.ofInt(), TypeDescriptor.ofString());

        assertNotEquals(FunctionShapeKey.of(intThenString), FunctionShapeKey.of(stringThenInt));
        assertNotEquals(FunctionShapeKey.of(intThenString), FunctionShapeKey.of(differentReturn));
    }

    @Test
    public void distinguishesCharFromIntDespiteSharedJvmRepresentation() {
        final var intFunction = function("asInt", TypeDescriptor.ofInt(), TypeDescriptor.ofInt());
        final var charFunction = function("asChar", TypeDescriptor.ofChar(), TypeDescriptor.ofChar());

        assertNotEquals(FunctionShapeKey.of(intFunction), FunctionShapeKey.of(charFunction));
        assertEquals(
                TypeDescriptor.toJavaClassDesc(TypeDescriptor.ofInt()),
                TypeDescriptor.toJavaClassDesc(TypeDescriptor.ofChar()));
    }

    @Test
    public void distinguishesNullableReferenceEvenWhenJvmAbiIsErased() {
        final var nonNullable = function("a", TypeDescriptor.ofInt(), TypeDescriptor.ofString());
        final var nullable =
                function("b", TypeDescriptor.ofInt(), TypeDescriptor.ofString().toNullable());

        assertNotEquals(FunctionShapeKey.of(nonNullable), FunctionShapeKey.of(nullable));
        assertNotEquals(FunctionShapeNames.interfaceName(nonNullable), FunctionShapeNames.interfaceName(nullable));
        assertEquals(methodType(nonNullable), methodType(nullable));
    }

    @Test
    public void distinguishesNullablePrimitiveAndItsBoxedJvmAbi() {
        final var nonNullable = function("a", TypeDescriptor.ofInt(), TypeDescriptor.ofInt());
        final var nullable =
                function("b", TypeDescriptor.ofInt(), TypeDescriptor.ofInt().toNullable());

        assertNotEquals(FunctionShapeKey.of(nonNullable), FunctionShapeKey.of(nullable));
        assertNotEquals(methodType(nonNullable), methodType(nullable));
    }

    @Test
    public void recursivelyDistinguishesNestedAndGenericTypes() {
        final var nestedA = function("innerA", TypeDescriptor.ofInt(), TypeDescriptor.ofInt());
        final var nestedB = function("innerB", TypeDescriptor.ofFloat(), TypeDescriptor.ofInt());
        final var outerA = function("outerA", nestedA, TypeDescriptor.ofString());
        final var outerB = function("outerB", nestedB, TypeDescriptor.ofString());
        final var listOfInt = TypeDescriptor.genericOf(TypeDescriptor.ofName("List"), TypeDescriptor.ofInt());
        final var listOfString = TypeDescriptor.genericOf(TypeDescriptor.ofName("List"), TypeDescriptor.ofString());

        assertNotEquals(FunctionShapeKey.of(outerA), FunctionShapeKey.of(outerB));
        assertNotEquals(
                FunctionShapeKey.of(function("listA", TypeDescriptor.ofUnit(), listOfInt)),
                FunctionShapeKey.of(function("listB", TypeDescriptor.ofUnit(), listOfString)));
    }

    @Test
    public void distinguishesNominalIdentity() {
        final var alpha = function("alpha", TypeDescriptor.ofUnit(), TypeDescriptor.ofName("alpha.Widget"));
        final var beta = function("beta", TypeDescriptor.ofUnit(), TypeDescriptor.ofName("beta.Widget"));

        assertNotEquals(FunctionShapeKey.of(alpha), FunctionShapeKey.of(beta));
    }

    @Test
    public void distinguishesReceiverShapeFromExplicitReceiverParameterShape() {
        final var receiver = TypeDescriptor.ofName("example.Scope");
        final var receiverFunction = TypeDescriptor.receiverFunctionOf(
                "",
                receiver,
                TypeDescriptor.ofInt(),
                java.util.List.of(TypeDescriptor.ofString()),
                java.util.List.of(),
                java.util.List.of());
        final var ordinaryFunction = function("ordinary", TypeDescriptor.ofInt(), receiver, TypeDescriptor.ofString());

        assertNotEquals(FunctionShapeKey.of(receiverFunction), FunctionShapeKey.of(ordinaryFunction));
        assertNotEquals(
                FunctionShapeNames.interfaceName(receiverFunction), FunctionShapeNames.interfaceName(ordinaryFunction));
        assertEquals(methodType(receiverFunction), methodType(ordinaryFunction));
    }

    @Test
    public void distinguishesAnyFromNominalTypeWithSameName() {
        final var any = function("any", TypeDescriptor.ofAny(), TypeDescriptor.ofAny());
        final var nominal = function("nominal", TypeDescriptor.ofName("Any"), TypeDescriptor.ofName("Any"));

        assertNotEquals(FunctionShapeKey.of(any), FunctionShapeKey.of(nominal));
    }

    @Test
    public void resolvesStandaloneLambdaTypeOnOriginalNode() {
        final var resolver = new ResolutionService();
        final var statements =
                Parser.of(Scanner.from("let f = x -> x + 1;").scanTokens()).parse();
        final var result = resolver.resolve(statements);

        final var declaration = (Stmt.Var) statements.getFirst();
        final var lambda = (Expr.Lambda) declaration.initializer();
        final var expected = TypeDescriptor.functionOf("", TypeDescriptor.ofInt(), TypeDescriptor.ofInt());

        assertEquals(expected, lambda.getType());
        assertEquals(
                expected,
                result.globalSymbolTable().getSymbol(declaration.name()).type());
    }

    @Test
    public void resolvesMultiParameterLambdaTypeOnOriginalNode() {
        final var resolver = new ResolutionService();
        final var statements = Parser.of(
                        Scanner.from("let pair = (left, right) -> 42;").scanTokens())
                .parse();
        final var result = resolver.resolve(statements);

        final var declaration = (Stmt.Var) statements.getFirst();
        final var lambda = (Expr.Lambda) declaration.initializer();
        final var generalized = (FunctionDescriptor) lambda.getType();

        assertTrue(generalized.isGeneric());
        assertEquals(TypeDescriptor.ofInt(), generalized.returnType());
        assertEquals(2, generalized.arity());
        assertEquals(2, generalized.typeParameters().size());
        assertEquals(
                generalized.typeParameters().get(0), generalized.parameters().get(0));
        assertEquals(
                generalized.typeParameters().get(1), generalized.parameters().get(1));
        assertEquals(
                generalized,
                result.globalSymbolTable().getSymbol(declaration.name()).type());
    }

    @Test
    public void resolvesMultiParameterLambdaBindingAfterCallContext() {
        final var resolver = new ResolutionService();
        final var statements = Parser.of(
                        Scanner.from("let pair = (left, right) -> left + right; let total = pair(3, 7);")
                                .scanTokens())
                .parse();
        final var result = resolver.resolve(statements);

        final var declaration = (Stmt.Var) statements.getFirst();
        final var lambda = (Expr.Lambda) declaration.initializer();
        final var expected =
                TypeDescriptor.functionOf("", TypeDescriptor.ofInt(), TypeDescriptor.ofInt(), TypeDescriptor.ofInt());

        assertEquals(expected, lambda.getType());
        assertEquals(
                expected,
                result.globalSymbolTable().getSymbol(declaration.name()).type());
        assertEquals(2, ((FunctionDescriptor) lambda.getType()).arity());
    }

    @Test
    public void allowsImmutableCaptureInLambda() {
        final var resolver = new ResolutionService();
        final var statements = Parser.of(
                        Scanner.from("let base = 3; let add = () -> base + 1;").scanTokens())
                .parse();

        resolver.resolve(statements);

        final var declaration = (Stmt.Var) statements.get(1);
        final var lambda = (Expr.Lambda) declaration.initializer();
        assertEquals(TypeDescriptor.functionOf("", TypeDescriptor.ofInt()), lambda.getType());
    }

    @Test
    public void rejectsMutableCaptureInLambda() {
        final var resolver = new ResolutionService();
        final var statements = Parser.of(Scanner.from("let mut count = 3; let add = () -> count + 1;")
                        .scanTokens())
                .parse();

        assertThrows(ResolutionError.class, () -> resolver.resolve(statements));
    }

    @Test
    public void rejectsUnresolvedTypes() {
        final var unresolved = function("unresolved", TypeDescriptor.ofInfer(), TypeDescriptor.ofInt());

        assertThrows(IllegalArgumentException.class, () -> FunctionShapeKey.of(unresolved));
    }

    private static FunctionDescriptor function(
            final String name, final TypeDescriptor returnType, final TypeDescriptor... parameterTypes) {
        return TypeDescriptor.functionOf(name, returnType, parameterTypes);
    }

    private static MethodTypeDesc methodType(final FunctionDescriptor functionType) {
        final var parameters = functionType.invocationParameters().stream()
                .map(TypeDescriptor::toJavaClassDesc)
                .toList();
        return MethodTypeDesc.of(TypeDescriptor.toJavaClassDesc(functionType.returnType()), parameters);
    }
}
