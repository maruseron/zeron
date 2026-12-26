package com.maruseron.zeron.domain;

import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class FunctionBindingRegistry {
    public sealed interface JvmTarget permits StaticMethod, InstanceMethod,
            StaticFieldInstanceMethod, IntrinsicBinding {}

    public record IntrinsicBinding(IntrinsicId id) implements JvmTarget {
        public IntrinsicBinding {
            Objects.requireNonNull(id);
        }
    }

    public record StaticMethod(ClassDesc owner,
                               String methodName,
                               MethodTypeDesc descriptor) implements JvmTarget {
        public StaticMethod {
            Objects.requireNonNull(owner);
            Objects.requireNonNull(methodName);
            Objects.requireNonNull(descriptor);
        }
    }

    public record InstanceMethod(ClassDesc owner,
                                 String methodName,
                                 MethodTypeDesc descriptor) implements JvmTarget {
        public InstanceMethod {
            Objects.requireNonNull(owner);
            Objects.requireNonNull(methodName);
            Objects.requireNonNull(descriptor);
        }
    }

    public record StaticFieldInstanceMethod(ClassDesc fieldOwner,
                                             String fieldName,
                                             ClassDesc fieldType,
                                             ClassDesc methodOwner,
                                             String methodName,
                                             MethodTypeDesc methodDescriptor) implements JvmTarget {
        public StaticFieldInstanceMethod {
            Objects.requireNonNull(fieldOwner);
            Objects.requireNonNull(fieldName);
            Objects.requireNonNull(fieldType);
            Objects.requireNonNull(methodOwner);
            Objects.requireNonNull(methodName);
            Objects.requireNonNull(methodDescriptor);
            if (!fieldType.equals(methodOwner)) {
                throw new IllegalArgumentException("Static field type must match the instance method owner.");
            }
        }
    }

    public record Binding(FunctionDescriptor signature, JvmTarget target,
                          List<JavaCallTarget.ExceptionMapping> exceptionMappings) {
        public Binding {
            Objects.requireNonNull(signature);
            Objects.requireNonNull(target);
            exceptionMappings = List.copyOf(exceptionMappings);
        }

        public Binding(final FunctionDescriptor signature, final JvmTarget target) {
            this(signature, target, List.of());
        }

        public Binding withExceptionMappings(
                final List<JavaCallTarget.ExceptionMapping> mappings) {
            return new Binding(signature, target, mappings);
        }
    }

    private static final FunctionBindingRegistry STANDARD = createStandard();

    private final Map<String, Binding> bindings;

    private FunctionBindingRegistry(final Map<String, Binding> bindings) {
        this.bindings = Map.copyOf(new LinkedHashMap<>(bindings));
    }

    public static FunctionBindingRegistry standard() {
        return STANDARD;
    }

    public static FunctionBindingRegistry of(final Map<String, Binding> bindings) {
        return new FunctionBindingRegistry(bindings);
    }

    public FunctionBindingRegistry withBinding(final String qualifiedName, final Binding binding) {
        final var updated = new LinkedHashMap<>(bindings);
        if (updated.putIfAbsent(Objects.requireNonNull(qualifiedName), Objects.requireNonNull(binding)) != null) {
            throw new IllegalArgumentException("Duplicate function binding: " + qualifiedName);
        }
        return new FunctionBindingRegistry(updated);
    }

    public FunctionBindingRegistry withBindings(final FunctionBindingRegistry additionalBindings) {
        final var updated = new LinkedHashMap<>(bindings);
        additionalBindings.bindings.forEach((name, binding) -> {
            final var existing = updated.putIfAbsent(name, binding);
            if (existing != null && !existing.equals(binding)) {
                throw new IllegalArgumentException("Conflicting function binding: " + name);
            }
        });
        return new FunctionBindingRegistry(updated);
    }

    public Binding find(final String qualifiedName) {
        return bindings.get(qualifiedName);
    }

    private static FunctionBindingRegistry createStandard() {
        final var numericConversion = TypeDescriptor.functionOf("intToFloat",
                TypeDescriptor.ofFloat(), TypeDescriptor.ofInt());
        final var intToLongConversion = TypeDescriptor.functionOf("intToLong",
                TypeDescriptor.ofLong(), TypeDescriptor.ofInt());
        final var longToIntConversion = TypeDescriptor.functionOf("longToInt",
                TypeDescriptor.genericOf(TypeDescriptor.ofName("zeron.lang.Option"), TypeDescriptor.ofInt()),
                TypeDescriptor.ofLong());
        final var intToByteConversion = TypeDescriptor.functionOf("intToByte",
                TypeDescriptor.ofByte(), TypeDescriptor.ofInt());
        final var byteToIntConversion = TypeDescriptor.functionOf("byteToInt",
                TypeDescriptor.ofInt(), TypeDescriptor.ofByte());
        final var stringGetBytes = TypeDescriptor.functionOf("stringGetBytes",
                TypeDescriptor.ofByteArray(), TypeDescriptor.ofString().toNullable(),
                new NullableDescriptor(new ReferenceDescriptor(
                        TypeDescriptor.ofName("java.nio.charset.Charset"))));
        final var codingExceptionConversion = TypeDescriptor.functionOf(
                "characterCodingExceptionAsIOException",
                TypeDescriptor.ofName("java.io.IOException"),
                TypeDescriptor.ofName("java.nio.charset.CharacterCodingException"));
        final var indexingFailure = TypeDescriptor.functionOf("raiseIndexingFailure",
                TypeDescriptor.ofBoolean(), TypeDescriptor.ofString());
        final var collectionModified = TypeDescriptor.functionOf("raiseCollectionModified",
                TypeDescriptor.ofBoolean());
        final var collectorFinished = TypeDescriptor.functionOf("raiseCollectorFinished",
                TypeDescriptor.ofBoolean());
        final var checkedNumericConversion = TypeDescriptor.functionOf("floatToInt",
                TypeDescriptor.genericOf(TypeDescriptor.ofName("zeron.lang.Option"), TypeDescriptor.ofInt()),
                TypeDescriptor.ofFloat());
        final var bigInteger = new ReferenceDescriptor(TypeDescriptor.ofName("java.math.BigInteger"));
        final var bigIntegerFromInt = TypeDescriptor.functionOf(
                "bigIntegerFromInt", bigInteger, TypeDescriptor.ofInt());
        final var bigIntegerFromLong = TypeDescriptor.functionOf(
                "bigIntegerFromLong", bigInteger, TypeDescriptor.ofLong());
        final var bigIntegerAdd = TypeDescriptor.functionOf("bigIntegerAdd",
                bigInteger, bigInteger, bigInteger);
        final var bigIntegerSubtract = TypeDescriptor.functionOf("bigIntegerSubtract",
                bigInteger, bigInteger, bigInteger);
        final var bigIntegerMultiply = TypeDescriptor.functionOf("bigIntegerMultiply",
                bigInteger, bigInteger, bigInteger);
        final var bigIntegerDivide = TypeDescriptor.functionOf("bigIntegerDivide",
                bigInteger, bigInteger, bigInteger);
        final var bigIntegerRemainder = TypeDescriptor.functionOf("bigIntegerRemainder",
                bigInteger, bigInteger, bigInteger);
        final var bigIntegerFloorDivide = TypeDescriptor.functionOf("bigIntegerFloorDivide",
                bigInteger, bigInteger, bigInteger);
        final var bigIntegerFloorRemainder = TypeDescriptor.functionOf("bigIntegerFloorRemainder",
                bigInteger, bigInteger, bigInteger);
        final var bigIntegerNegate = TypeDescriptor.functionOf("bigIntegerNegate", bigInteger, bigInteger);
        final var bigIntegerAbs = TypeDescriptor.functionOf("bigIntegerAbs", bigInteger, bigInteger);
        final var bigIntegerSignum = TypeDescriptor.functionOf("bigIntegerSignum", bigInteger, bigInteger);
        final var bigIntegerToIntExact = TypeDescriptor.functionOf(
                "bigIntegerToIntExact", TypeDescriptor.ofInt(), bigInteger);
        final var bigIntegerToLongExact = TypeDescriptor.functionOf(
                "bigIntegerToLongExact", TypeDescriptor.ofLong(), bigInteger);
        final var bigIntegerToFloat = TypeDescriptor.functionOf(
                "bigIntegerToFloat", TypeDescriptor.ofFloat(), bigInteger);
        final var bigIntegerToString = TypeDescriptor.functionOf(
                "bigIntegerToString", TypeDescriptor.ofString(), bigInteger);
        final var bigIntegerEquals = TypeDescriptor.functionOf(
                "bigIntegerEquals", TypeDescriptor.ofBoolean(), bigInteger, bigInteger);
        final var bigIntegerCompare = TypeDescriptor.functionOf(
                "bigIntegerCompare", TypeDescriptor.ofInt(), bigInteger, bigInteger);
        final var bigIntegerHash = TypeDescriptor.functionOf(
                "bigIntegerHash", TypeDescriptor.ofLong(), bigInteger);
        final var rationalValue = new ReferenceDescriptor(
                TypeDescriptor.ofName("com.maruseron.zeron.runtime.RationalValue"));
        final var rationalFromLiteralText = TypeDescriptor.functionOf(
                "rationalFromLiteralText", rationalValue, TypeDescriptor.ofString());
        final var rationalAdd = TypeDescriptor.functionOf(
                "rationalAdd", rationalValue, rationalValue, rationalValue);
        final var rationalSubtract = TypeDescriptor.functionOf(
                "rationalSubtract", rationalValue, rationalValue, rationalValue);
        final var rationalMultiply = TypeDescriptor.functionOf(
                "rationalMultiply", rationalValue, rationalValue, rationalValue);
        final var rationalDivide = TypeDescriptor.functionOf(
                "rationalDivide", rationalValue, rationalValue, rationalValue);
        final var rationalNegate = TypeDescriptor.functionOf(
                "rationalNegate", rationalValue, rationalValue);
        final var rationalAbs = TypeDescriptor.functionOf("rationalAbs", rationalValue, rationalValue);
        final var rationalSignum = TypeDescriptor.functionOf("rationalSignum", rationalValue, rationalValue);
        final var rationalReciprocal = TypeDescriptor.functionOf(
                "rationalReciprocal", rationalValue, rationalValue);
        final var rationalNumerator = TypeDescriptor.functionOf(
                "rationalNumerator", TypeDescriptor.ofString(), rationalValue);
        final var rationalDenominator = TypeDescriptor.functionOf(
                "rationalDenominator", TypeDescriptor.ofString(), rationalValue);
        final var rationalToFloat = TypeDescriptor.functionOf(
                "rationalToFloat", TypeDescriptor.ofFloat(), rationalValue);
        final var rationalEquals = TypeDescriptor.functionOf(
                "rationalEquals", TypeDescriptor.ofBoolean(), rationalValue, rationalValue);
        final var rationalCompare = TypeDescriptor.functionOf(
                "rationalCompare", TypeDescriptor.ofInt(), rationalValue, rationalValue);
        final var rationalHash = TypeDescriptor.functionOf(
                "rationalHash", TypeDescriptor.ofLong(), rationalValue);
        final var rationalToString = TypeDescriptor.functionOf(
                "rationalToString", TypeDescriptor.ofString(), rationalValue);
        final var string = TypeDescriptor.ofString().toNullable();
        final var stringSearch = TypeDescriptor.functionOf("stringIndexOf",
                TypeDescriptor.ofInt(), string, string);
        final var stringLastSearch = TypeDescriptor.functionOf("stringLastIndexOf",
                TypeDescriptor.ofInt(), string, string);
        final var stringStartsWith = TypeDescriptor.functionOf("stringStartsWith",
                TypeDescriptor.ofBoolean(), string, string);
        final var stringEndsWith = TypeDescriptor.functionOf("stringEndsWith",
                TypeDescriptor.ofBoolean(), string, string);
        final var compareStrings = TypeDescriptor.functionOf("compareStrings", TypeDescriptor.ofInt(),
                string, string);
        final var stringLength = TypeDescriptor.functionOf("stringLength", TypeDescriptor.ofInt(), string);
        final var stringIsEmpty = TypeDescriptor.functionOf("stringIsEmpty", TypeDescriptor.ofBoolean(), string);
        final var stringSubstring = TypeDescriptor.functionOf("stringSubstring",
                string, string, TypeDescriptor.ofInt(), TypeDescriptor.ofInt());
        final var stringClass = ClassDesc.of("java.lang.String");
        final var stringCodePointLength = TypeDescriptor.functionOf("stringCodePointLength",
                TypeDescriptor.ofInt(), string);
        final var stringCodePointAt = TypeDescriptor.functionOf("stringCodePointAt",
                TypeDescriptor.ofInt(), string, TypeDescriptor.ofInt());
        final var stringSubstringByCodePoints = TypeDescriptor.functionOf("stringSubstringByCodePoints",
                string, string, TypeDescriptor.ofInt(), TypeDescriptor.ofInt());
        final var stringIndexOfCodePoint = TypeDescriptor.functionOf("stringIndexOfCodePoint",
                TypeDescriptor.ofInt(), string, TypeDescriptor.ofChar());
        final var stringFirstMalformedOffset = TypeDescriptor.functionOf("stringFirstMalformedOffset",
                TypeDescriptor.ofInt(), string);
        final var stringCodePointAtOffset = TypeDescriptor.functionOf("stringCodePointAtOffset",
                TypeDescriptor.ofChar(), string, TypeDescriptor.ofInt());
        final var stringCodePointWidthAtOffset = TypeDescriptor.functionOf("stringCodePointWidthAtOffset",
                TypeDescriptor.ofInt(), string, TypeDescriptor.ofInt());
        final var stringUnicode = ClassDesc.of("zeron.runtime.StringUnicode");
        final var stringCharCodePointAt = TypeDescriptor.functionOf("stringCharCodePointAt",
                TypeDescriptor.ofInt(), string, TypeDescriptor.ofInt());
        final var stringToLowerCase = TypeDescriptor.functionOf("stringToLowerCase",
                TypeDescriptor.ofString(), string);
        final var stringToUpperCase = TypeDescriptor.functionOf("stringToUpperCase",
                TypeDescriptor.ofString(), string);
        final var stringTrim = TypeDescriptor.functionOf("stringTrim",
                TypeDescriptor.ofString(), string);
        final var stringTrimStart = TypeDescriptor.functionOf("stringTrimStart",
                TypeDescriptor.ofString(), string);
        final var stringTrimEnd = TypeDescriptor.functionOf("stringTrimEnd",
                TypeDescriptor.ofString(), string);
        final var stringIsBlank = TypeDescriptor.functionOf("stringIsBlank",
                TypeDescriptor.ofBoolean(), string);
        final var stringReplace = TypeDescriptor.functionOf("stringReplace",
                TypeDescriptor.ofString(), string, string, string);
        final var stringSplit = TypeDescriptor.functionOf("stringSplit",
                TypeDescriptor.arrayOf(TypeDescriptor.ofString()), string, string);
        final var stringSplitWhitespace = TypeDescriptor.functionOf("stringSplitWhitespace",
                TypeDescriptor.arrayOf(TypeDescriptor.ofString()), string);
        final var stringRegexErrorMessage = TypeDescriptor.functionOf("stringRegexErrorMessage",
                string, string);
        final var stringSplitRegex = TypeDescriptor.functionOf("stringSplitRegex",
                TypeDescriptor.arrayOf(TypeDescriptor.ofString()), string, string);
        final var stringLines = TypeDescriptor.functionOf("stringLines",
                TypeDescriptor.arrayOf(TypeDescriptor.ofString()), string);
        final var stringIsDecimalInt = TypeDescriptor.functionOf("stringIsDecimalInt",
                TypeDescriptor.ofBoolean(), string);
        final var stringToInt = TypeDescriptor.functionOf("stringToInt",
                TypeDescriptor.ofInt(), string);
        final var stringIsDecimalFloat = TypeDescriptor.functionOf("stringIsDecimalFloat",
                TypeDescriptor.ofBoolean(), string);
        final var stringToFloat = TypeDescriptor.functionOf("stringToFloat",
                TypeDescriptor.ofFloat(), string);
        final var compareFloats = TypeDescriptor.functionOf("compareFloats", TypeDescriptor.ofInt(),
                TypeDescriptor.ofFloat(), TypeDescriptor.ofFloat());
        final var charToInt = TypeDescriptor.functionOf("charToInt",
                TypeDescriptor.ofInt(), TypeDescriptor.ofChar());
        final var intToChar = TypeDescriptor.functionOf("intToChar",
                TypeDescriptor.ofChar(), TypeDescriptor.ofInt());
        final var charToString = TypeDescriptor.functionOf("charToString",
                TypeDescriptor.ofString(), TypeDescriptor.ofChar());
        final var stringArray = TypeDescriptor.arrayOf(TypeDescriptor.ofString());
        final var httpSupport = ClassDesc.of("zeron.runtime.HttpSupport");
        final var httpString = TypeDescriptor.ofString().toNullable();
        final var httpNonNullString = TypeDescriptor.ofString();
        final var httpObject = TypeDescriptor.ofAny().toNullable();
        final var httpClient = TypeDescriptor.ofAny();
        final var httpResponse = httpObject;
        final var httpIOException = TypeDescriptor.ofName("java.io.IOException");
        return new FunctionBindingRegistry(Map.ofEntries(
                Map.entry("zeron.lang.intToFloat",
                        new Binding(numericConversion, new IntrinsicBinding(IntrinsicId.INT_TO_FLOAT))),
                Map.entry("zeron.lang.intToLong",
                        new Binding(intToLongConversion, new IntrinsicBinding(IntrinsicId.INT_TO_LONG))),
                Map.entry("zeron.lang.longToInt",
                        new Binding(longToIntConversion, new IntrinsicBinding(IntrinsicId.LONG_TO_INT_OPTION))),
                Map.entry("zeron.lang.intToByteUnchecked",
                        new Binding(intToByteConversion, new IntrinsicBinding(IntrinsicId.INT_TO_BYTE))),
                Map.entry("zeron.lang.byteToInt",
                        new Binding(byteToIntConversion, new IntrinsicBinding(IntrinsicId.BYTE_TO_INT))),
                Map.entry("zeron.io.text.stringGetBytes",
                        new Binding(stringGetBytes, new InstanceMethod(ClassDesc.of("java.lang.String"),
                                "getBytes", MethodTypeDesc.of(ClassDesc.ofDescriptor("[B"),
                                        ClassDesc.of("java.nio.charset.Charset"))))),
                Map.entry("zeron.io.characterCodingExceptionAsIOException",
                        new Binding(codingExceptionConversion, new IntrinsicBinding(
                                IntrinsicId.CHARACTER_CODING_EXCEPTION_TO_IO_EXCEPTION))),
                Map.entry("zeron.lang.raiseIndexingFailure",
                        new Binding(indexingFailure, new StaticMethod(
                                ClassDesc.of("com.maruseron.zeron.runtime.IndexingSupport"),
                                "fail", MethodTypeDesc.of(ConstantDescs.CD_boolean,
                                        ConstantDescs.CD_String)))),
                Map.entry("zeron.collections.raiseCollectionModified",
                        new Binding(collectionModified, new StaticMethod(
                                ClassDesc.of("com.maruseron.zeron.runtime.CollectionSupport"),
                                "fail", MethodTypeDesc.of(ConstantDescs.CD_boolean)))),
                Map.entry("zeron.collections.raiseCollectorFinished",
                        new Binding(collectorFinished, new StaticMethod(
                                ClassDesc.of("com.maruseron.zeron.runtime.CollectorSupport"),
                                "fail", MethodTypeDesc.of(ConstantDescs.CD_boolean)))),
                Map.entry("zeron.lang.raiseCollectorFinished",
                        new Binding(collectorFinished, new StaticMethod(
                                ClassDesc.of("com.maruseron.zeron.runtime.CollectorSupport"),
                                "fail", MethodTypeDesc.of(ConstantDescs.CD_boolean)))),
                Map.entry("zeron.lang.floatToInt",
                        new Binding(checkedNumericConversion,
                                new IntrinsicBinding(IntrinsicId.FLOAT_TO_INT_OPTION))),
                Map.entry("zeron.numeric.bigIntegerFromLiteralText",
                        intrinsicBinding(TypeDescriptor.functionOf("bigIntegerFromLiteralText",
                                bigInteger, TypeDescriptor.ofString()),
                                IntrinsicId.BIG_INTEGER_FROM_LITERAL_TEXT)),
                Map.entry("zeron.numeric.bigIntegerFromInt",
                        new Binding(bigIntegerFromInt, new StaticMethod(
                                ClassDesc.of("com.maruseron.zeron.runtime.NumericSupport"),
                                "fromInt", MethodTypeDesc.of(ClassDesc.of("java.math.BigInteger"),
                                        ConstantDescs.CD_int)))),
                Map.entry("zeron.numeric.bigIntegerFromLong",
                        new Binding(bigIntegerFromLong, new StaticMethod(
                                ClassDesc.of("com.maruseron.zeron.runtime.NumericSupport"),
                                "fromLong", MethodTypeDesc.of(ClassDesc.of("java.math.BigInteger"),
                                        ConstantDescs.CD_long)))),
                Map.entry("zeron.numeric.bigIntegerAdd",
                        new Binding(bigIntegerAdd, new InstanceMethod(ClassDesc.of("java.math.BigInteger"), "add",
                                MethodTypeDesc.of(ClassDesc.of("java.math.BigInteger"),
                                        ClassDesc.of("java.math.BigInteger"))))),
                Map.entry("zeron.numeric.bigIntegerSubtract",
                        new Binding(bigIntegerSubtract, new InstanceMethod(ClassDesc.of("java.math.BigInteger"),
                                "subtract", MethodTypeDesc.of(ClassDesc.of("java.math.BigInteger"),
                                        ClassDesc.of("java.math.BigInteger"))))),
                Map.entry("zeron.numeric.bigIntegerMultiply",
                        new Binding(bigIntegerMultiply,
                                new InstanceMethod(ClassDesc.of("java.math.BigInteger"), "multiply",
                                        MethodTypeDesc.of(ClassDesc.of("java.math.BigInteger"),
                                                ClassDesc.of("java.math.BigInteger"))))),
                Map.entry("zeron.numeric.bigIntegerDivide",
                        new Binding(bigIntegerDivide, new InstanceMethod(ClassDesc.of("java.math.BigInteger"),
                                "divide", MethodTypeDesc.of(ClassDesc.of("java.math.BigInteger"),
                                        ClassDesc.of("java.math.BigInteger"))))),
                Map.entry("zeron.numeric.bigIntegerRemainder",
                        new Binding(bigIntegerRemainder, new InstanceMethod(ClassDesc.of("java.math.BigInteger"),
                                "remainder", MethodTypeDesc.of(ClassDesc.of("java.math.BigInteger"),
                                        ClassDesc.of("java.math.BigInteger"))))),
                Map.entry("zeron.numeric.bigIntegerFloorDivide",
                        new Binding(bigIntegerFloorDivide, new StaticMethod(
                                ClassDesc.of("com.maruseron.zeron.runtime.NumericSupport"),
                                "floorDivide", MethodTypeDesc.of(ClassDesc.of("java.math.BigInteger"),
                                        ClassDesc.of("java.math.BigInteger"),
                                        ClassDesc.of("java.math.BigInteger"))))),
                Map.entry("zeron.numeric.bigIntegerFloorRemainder",
                        new Binding(bigIntegerFloorRemainder, new StaticMethod(
                                ClassDesc.of("com.maruseron.zeron.runtime.NumericSupport"),
                                "floorRemainder", MethodTypeDesc.of(ClassDesc.of("java.math.BigInteger"),
                                        ClassDesc.of("java.math.BigInteger"),
                                        ClassDesc.of("java.math.BigInteger"))))),
                Map.entry("zeron.numeric.bigIntegerNegate",
                        new Binding(bigIntegerNegate,
                                new InstanceMethod(ClassDesc.of("java.math.BigInteger"), "negate",
                                        MethodTypeDesc.of(ClassDesc.of("java.math.BigInteger"))))),
                Map.entry("zeron.numeric.bigIntegerAbs",
                        new Binding(bigIntegerAbs, new InstanceMethod(ClassDesc.of("java.math.BigInteger"),
                                "abs", MethodTypeDesc.of(ClassDesc.of("java.math.BigInteger"))))),
                Map.entry("zeron.numeric.bigIntegerSignum",
                        new Binding(bigIntegerSignum, new StaticMethod(
                                ClassDesc.of("com.maruseron.zeron.runtime.NumericSupport"), "signum",
                                MethodTypeDesc.of(ClassDesc.of("java.math.BigInteger"),
                                        ClassDesc.of("java.math.BigInteger"))))),
                Map.entry("zeron.numeric.bigIntegerToIntExact",
                        new Binding(bigIntegerToIntExact, new InstanceMethod(ClassDesc.of("java.math.BigInteger"),
                                "intValueExact", MethodTypeDesc.of(ConstantDescs.CD_int)))),
                Map.entry("zeron.numeric.bigIntegerToLongExact",
                        new Binding(bigIntegerToLongExact, new InstanceMethod(ClassDesc.of("java.math.BigInteger"),
                                "longValueExact", MethodTypeDesc.of(ConstantDescs.CD_long)))),
                Map.entry("zeron.numeric.bigIntegerToFloat",
                        new Binding(bigIntegerToFloat, new InstanceMethod(ClassDesc.of("java.math.BigInteger"),
                                "doubleValue", MethodTypeDesc.of(ConstantDescs.CD_double)))),
                Map.entry("zeron.numeric.bigIntegerToString",
                        new Binding(bigIntegerToString,
                                new InstanceMethod(ClassDesc.of("java.math.BigInteger"), "toString",
                                        MethodTypeDesc.of(ConstantDescs.CD_String)))),
                Map.entry("zeron.numeric.bigIntegerEquals",
                        new Binding(bigIntegerEquals, new StaticMethod(
                                ClassDesc.of("com.maruseron.zeron.runtime.NumericSupport"),
                                "bigIntegerEquals", MethodTypeDesc.of(ConstantDescs.CD_boolean,
                                        ClassDesc.of("java.math.BigInteger"),
                                        ClassDesc.of("java.math.BigInteger"))))),
                Map.entry("zeron.numeric.bigIntegerCompare",
                        new Binding(bigIntegerCompare, new StaticMethod(
                                ClassDesc.of("com.maruseron.zeron.runtime.NumericSupport"),
                                "bigIntegerCompare", MethodTypeDesc.of(ConstantDescs.CD_int,
                                        ClassDesc.of("java.math.BigInteger"),
                                        ClassDesc.of("java.math.BigInteger"))))),
                Map.entry("zeron.numeric.bigIntegerHash",
                        new Binding(bigIntegerHash, new StaticMethod(
                                ClassDesc.of("com.maruseron.zeron.runtime.NumericSupport"),
                                "bigIntegerHash", MethodTypeDesc.of(ConstantDescs.CD_long,
                                        ClassDesc.of("java.math.BigInteger"))))),
                Map.entry("zeron.numeric.rationalFromLiteralText",
                        new Binding(rationalFromLiteralText, new StaticMethod(
                                ClassDesc.of("com.maruseron.zeron.runtime.RationalValue"),
                                "fromLiteralText", MethodTypeDesc.of(
                                        ClassDesc.of("com.maruseron.zeron.runtime.RationalValue"),
                                        ConstantDescs.CD_String)))),
                Map.entry("zeron.numeric.rationalAdd",
                        new Binding(rationalAdd, new InstanceMethod(
                                ClassDesc.of("com.maruseron.zeron.runtime.RationalValue"), "add",
                                MethodTypeDesc.of(ClassDesc.of("com.maruseron.zeron.runtime.RationalValue"),
                                        ClassDesc.of("com.maruseron.zeron.runtime.RationalValue"))))),
                Map.entry("zeron.numeric.rationalSubtract",
                        new Binding(rationalSubtract, new InstanceMethod(
                                ClassDesc.of("com.maruseron.zeron.runtime.RationalValue"), "subtract",
                                MethodTypeDesc.of(ClassDesc.of("com.maruseron.zeron.runtime.RationalValue"),
                                        ClassDesc.of("com.maruseron.zeron.runtime.RationalValue"))))),
                Map.entry("zeron.numeric.rationalMultiply",
                        new Binding(rationalMultiply, new InstanceMethod(
                                ClassDesc.of("com.maruseron.zeron.runtime.RationalValue"), "multiply",
                                MethodTypeDesc.of(ClassDesc.of("com.maruseron.zeron.runtime.RationalValue"),
                                        ClassDesc.of("com.maruseron.zeron.runtime.RationalValue"))))),
                Map.entry("zeron.numeric.rationalDivide",
                        new Binding(rationalDivide, new InstanceMethod(
                                ClassDesc.of("com.maruseron.zeron.runtime.RationalValue"), "divide",
                                MethodTypeDesc.of(ClassDesc.of("com.maruseron.zeron.runtime.RationalValue"),
                                        ClassDesc.of("com.maruseron.zeron.runtime.RationalValue"))))),
                Map.entry("zeron.numeric.rationalNegate",
                        new Binding(rationalNegate, new InstanceMethod(
                                ClassDesc.of("com.maruseron.zeron.runtime.RationalValue"), "negate",
                                MethodTypeDesc.of(ClassDesc.of("com.maruseron.zeron.runtime.RationalValue"))))),
                Map.entry("zeron.numeric.rationalAbs",
                        new Binding(rationalAbs, new InstanceMethod(
                                ClassDesc.of("com.maruseron.zeron.runtime.RationalValue"), "abs",
                                MethodTypeDesc.of(ClassDesc.of("com.maruseron.zeron.runtime.RationalValue"))))),
                Map.entry("zeron.numeric.rationalSignum",
                        new Binding(rationalSignum, new InstanceMethod(
                                ClassDesc.of("com.maruseron.zeron.runtime.RationalValue"), "signum",
                                MethodTypeDesc.of(ClassDesc.of("com.maruseron.zeron.runtime.RationalValue"))))),
                Map.entry("zeron.numeric.rationalReciprocal",
                        new Binding(rationalReciprocal, new InstanceMethod(
                                ClassDesc.of("com.maruseron.zeron.runtime.RationalValue"), "reciprocal",
                                MethodTypeDesc.of(ClassDesc.of("com.maruseron.zeron.runtime.RationalValue"))))),
                Map.entry("zeron.numeric.rationalNumerator",
                        new Binding(rationalNumerator, new InstanceMethod(
                                ClassDesc.of("com.maruseron.zeron.runtime.RationalValue"), "numeratorText",
                                MethodTypeDesc.of(ConstantDescs.CD_String)))),
                Map.entry("zeron.numeric.rationalDenominator",
                        new Binding(rationalDenominator, new InstanceMethod(
                                ClassDesc.of("com.maruseron.zeron.runtime.RationalValue"), "denominatorText",
                                MethodTypeDesc.of(ConstantDescs.CD_String)))),
                Map.entry("zeron.numeric.rationalToFloat",
                        new Binding(rationalToFloat, new InstanceMethod(
                                ClassDesc.of("com.maruseron.zeron.runtime.RationalValue"), "toDouble",
                                MethodTypeDesc.of(ConstantDescs.CD_double)))),
                Map.entry("zeron.numeric.rationalEquals",
                        new Binding(rationalEquals, new InstanceMethod(
                                ClassDesc.of("com.maruseron.zeron.runtime.RationalValue"), "equalTo",
                                MethodTypeDesc.of(ConstantDescs.CD_boolean,
                                        ClassDesc.of("com.maruseron.zeron.runtime.RationalValue"))))),
                Map.entry("zeron.numeric.rationalCompare",
                        new Binding(rationalCompare, new InstanceMethod(
                                ClassDesc.of("com.maruseron.zeron.runtime.RationalValue"), "compareTo",
                                MethodTypeDesc.of(ConstantDescs.CD_int,
                                        ClassDesc.of("com.maruseron.zeron.runtime.RationalValue"))))),
                Map.entry("zeron.numeric.rationalHash",
                        new Binding(rationalHash, new InstanceMethod(
                                ClassDesc.of("com.maruseron.zeron.runtime.RationalValue"), "hashValue",
                                MethodTypeDesc.of(ConstantDescs.CD_long)))),
                Map.entry("zeron.numeric.rationalToString",
                        new Binding(rationalToString, new InstanceMethod(
                                ClassDesc.of("com.maruseron.zeron.runtime.RationalValue"), "displayText",
                                MethodTypeDesc.of(ConstantDescs.CD_String)))),
                Map.entry("zeron.lang.compareFloats",
                        new Binding(compareFloats, new StaticMethod(ClassDesc.of("java.lang.Double"),
                                "compare", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_double,
                                        ConstantDescs.CD_double)))),
                Map.entry("zeron.lang.compareStrings",
                        new Binding(compareStrings, new InstanceMethod(stringClass, "compareTo",
                                MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_String)))),
                Map.entry("zeron.lang.stringLength",
                        new Binding(stringLength, new InstanceMethod(stringClass, "length",
                                MethodTypeDesc.of(ConstantDescs.CD_int)))),
                Map.entry("zeron.lang.stringIsEmpty",
                        new Binding(stringIsEmpty, new InstanceMethod(stringClass, "isEmpty",
                                MethodTypeDesc.of(ConstantDescs.CD_boolean)))),
                Map.entry("zeron.lang.stringIndexOf",
                        new Binding(stringSearch, new InstanceMethod(stringClass, "indexOf",
                                MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_String)))),
                Map.entry("zeron.lang.stringLastIndexOf",
                        new Binding(stringLastSearch, new InstanceMethod(stringClass, "lastIndexOf",
                                MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_String)))),
                Map.entry("zeron.lang.stringStartsWith",
                        new Binding(stringStartsWith, new InstanceMethod(stringClass, "startsWith",
                                MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_String)))),
                Map.entry("zeron.lang.stringEndsWith",
                        new Binding(stringEndsWith, new InstanceMethod(stringClass, "endsWith",
                                MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_String)))),
                Map.entry("zeron.lang.stringSubstring",
                        new Binding(stringSubstring, new InstanceMethod(stringClass, "substring",
                                MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_int,
                                        ConstantDescs.CD_int)))),
                Map.entry("zeron.lang.stringCodePointLength",
                        intrinsicBinding(stringCodePointLength, IntrinsicId.STRING_CODE_POINT_LENGTH)),
                Map.entry("zeron.lang.stringCodePointAt",
                        intrinsicBinding(stringCodePointAt, IntrinsicId.STRING_CODE_POINT_AT)),
                Map.entry("zeron.lang.stringSubstringByCodePoints",
                        intrinsicBinding(stringSubstringByCodePoints,
                                IntrinsicId.STRING_SUBSTRING_BY_CODE_POINTS)),
                Map.entry("zeron.lang.stringIndexOfCodePoint",
                        intrinsicBinding(stringIndexOfCodePoint, IntrinsicId.STRING_INDEX_OF_CODE_POINT)),
                Map.entry("zeron.lang.stringFirstMalformedOffset",
                        intrinsicBinding(stringFirstMalformedOffset, IntrinsicId.STRING_FIRST_MALFORMED_OFFSET)),
                Map.entry("zeron.lang.stringCodePointAtOffset",
                        intrinsicBinding(stringCodePointAtOffset, IntrinsicId.STRING_CODE_POINT_AT_OFFSET)),
                Map.entry("zeron.lang.stringCodePointWidthAtOffset",
                        intrinsicBinding(stringCodePointWidthAtOffset,
                                IntrinsicId.STRING_CODE_POINT_WIDTH_AT_OFFSET)),
                Map.entry("zeron.lang.charToInt",
                        intrinsicBinding(charToInt, IntrinsicId.CHAR_TO_INT)),
                Map.entry("zeron.lang.intToChar",
                        intrinsicBinding(intToChar, IntrinsicId.INT_TO_CHAR)),
                Map.entry("zeron.lang.charToString",
                        intrinsicBinding(charToString, IntrinsicId.CHAR_TO_STRING)),
                Map.entry("zeron.lang.stringCharCodePointAt",
                        staticBinding(stringCharCodePointAt, stringUnicode, "charCodePointAt")),
                Map.entry("zeron.lang.stringToLowerCase",
                        staticBinding(stringToLowerCase, stringUnicode, "toLowerCase")),
                Map.entry("zeron.lang.stringToUpperCase",
                        staticBinding(stringToUpperCase, stringUnicode, "toUpperCase")),
                Map.entry("zeron.lang.stringTrim",
                        staticBinding(stringTrim, stringUnicode, "trim")),
                Map.entry("zeron.lang.stringTrimStart",
                        staticBinding(stringTrimStart, stringUnicode, "trimStart")),
                Map.entry("zeron.lang.stringTrimEnd",
                        staticBinding(stringTrimEnd, stringUnicode, "trimEnd")),
                Map.entry("zeron.lang.stringIsBlank",
                        staticBinding(stringIsBlank, stringUnicode, "isBlank")),
                Map.entry("zeron.lang.stringReplace",
                        staticBinding(stringReplace, stringUnicode, "replace")),
                Map.entry("zeron.lang.stringSplit",
                        staticBinding(stringSplit, stringUnicode, "split")),
                Map.entry("zeron.lang.stringSplitWhitespace",
                        staticBinding(stringSplitWhitespace, stringUnicode, "splitWhitespace")),
                Map.entry("zeron.lang.stringRegexErrorMessage",
                        staticBinding(stringRegexErrorMessage, stringUnicode, "regexErrorMessage")),
                Map.entry("zeron.lang.stringSplitRegex",
                        staticBinding(stringSplitRegex, stringUnicode, "splitRegex")),
                Map.entry("zeron.lang.stringLines",
                        staticBinding(stringLines, stringUnicode, "lines")),
                Map.entry("zeron.lang.stringIsDecimalInt",
                        staticBinding(stringIsDecimalInt, stringUnicode, "isDecimalInt")),
                Map.entry("zeron.lang.stringToInt",
                        staticBinding(stringToInt, stringUnicode, "parseInt")),
                Map.entry("zeron.lang.stringIsDecimalFloat",
                        staticBinding(stringIsDecimalFloat, stringUnicode, "isDecimalFloat")),
                Map.entry("zeron.lang.stringToFloat",
                        staticBinding(stringToFloat, stringUnicode, "parseFloat")),
                Map.entry("zeron.net.httpValidateUri",
                        httpBinding(httpSupport, "validateUri", TypeDescriptor.ofInt(),
                                httpString)),
                Map.entry("zeron.net.httpValidateMethod",
                        httpBinding(httpSupport, "validateMethod", TypeDescriptor.ofBoolean(),
                                httpString)),
                Map.entry("zeron.net.httpValidateHeader",
                        httpBinding(httpSupport, "validateHeader", TypeDescriptor.ofInt(),
                                httpString, httpString)),
                Map.entry("zeron.net.httpValidateResponseHeaderPairs",
                        httpBinding(httpSupport, "validateResponseHeaderPairs", TypeDescriptor.ofBoolean(),
                                stringArray)),
                Map.entry("zeron.net.httpEmptyHeaders",
                        httpBinding(httpSupport, "emptyHeaders", stringArray)),
                Map.entry("zeron.net.httpAppendHeader",
                        httpBinding(httpSupport, "appendHeader", stringArray,
                                stringArray, httpString, httpString)),
                Map.entry("zeron.net.httpCopyHeaderPairs",
                        httpBinding(httpSupport, "copyHeaderPairs", stringArray, stringArray)),
                Map.entry("zeron.net.httpHeaderValues",
                        httpBinding(httpSupport, "headerValues", stringArray,
                                stringArray, httpString)),
                Map.entry("zeron.net.httpCreateClient",
                        httpBinding(httpSupport, "createClient", httpClient, TypeDescriptor.ofLong())),
                Map.entry("zeron.net.httpSend",
                        httpBinding(httpSupport, "send", httpResponse, httpObject,
                                httpString, httpString, stringArray,
                                TypeDescriptor.ofByteArray().toNullable(), TypeDescriptor.ofLong(),
                                TypeDescriptor.ofLong())),
                Map.entry("zeron.net.httpSendSucceeded",
                        httpBinding(httpSupport, "sendSucceeded", TypeDescriptor.ofBoolean(), httpResponse)),
                Map.entry("zeron.net.httpSendFailureKind",
                        httpBinding(httpSupport, "sendFailureKind", httpNonNullString, httpResponse)),
                Map.entry("zeron.net.httpSendFailureMessage",
                        httpBinding(httpSupport, "sendFailureMessage", httpNonNullString, httpResponse)),
                Map.entry("zeron.net.httpSendFailureCause",
                        httpBinding(httpSupport, "sendFailureCause", TypeDescriptor.ofAny().toNullable(),
                                httpResponse)),
                Map.entry("zeron.net.httpSendResponse",
                        httpBinding(httpSupport, "sendResponse", httpResponse, httpResponse)),
                Map.entry("zeron.net.httpIsResponseHandle",
                        httpBinding(httpSupport, "isResponseHandle", TypeDescriptor.ofBoolean(), httpResponse)),
                Map.entry("zeron.net.httpResponseStatus",
                        httpBinding(httpSupport, "responseStatus", TypeDescriptor.ofInt(), httpResponse)),
                Map.entry("zeron.net.httpResponseVersion",
                        httpBinding(httpSupport, "responseVersion", httpNonNullString, httpResponse)),
                Map.entry("zeron.net.httpResponseHeaders",
                        httpBinding(httpSupport, "responseHeaders", stringArray, httpResponse)),
                Map.entry("zeron.net.httpResponseRead",
                        httpBinding(httpSupport, "responseRead", TypeDescriptor.ofInt(), httpResponse,
                                new ReferenceDescriptor(TypeDescriptor.ofByteArray()),
                                TypeDescriptor.ofInt(), TypeDescriptor.ofInt())),
                Map.entry("zeron.net.httpResponseReadFailure",
                        httpBinding(httpSupport, "responseReadFailure", httpIOException, httpResponse)),
                Map.entry("zeron.net.httpResponseDispose",
                        httpBinding(httpSupport, "responseDispose", httpIOException.toNullable(), httpResponse)),
                Map.entry("zeron.net.httpClientDispose",
                        httpBinding(httpSupport, "clientDispose", TypeDescriptor.ofBoolean(), httpObject))));
    }

    private static Binding intrinsicBinding(final FunctionDescriptor signature, final IntrinsicId id) {
        return new Binding(signature, new IntrinsicBinding(id));
    }

    private static Binding staticBinding(final FunctionDescriptor signature,
                                         final ClassDesc owner,
                                         final String methodName) {
        final var parameterClasses = signature.parameters().stream()
                .map(TypeDescriptor::toJavaClassDesc)
                .toArray(ClassDesc[]::new);
        return new Binding(signature, new StaticMethod(owner, methodName,
                MethodTypeDesc.of(TypeDescriptor.toJavaClassDesc(signature.returnType()),
                        parameterClasses)));
    }

    private static Binding httpBinding(final ClassDesc owner,
                                       final String methodName,
                                       final TypeDescriptor returnType,
                                       final TypeDescriptor... parameterTypes) {
        final var parameterClasses = Arrays.stream(parameterTypes)
                .map(TypeDescriptor::toJavaClassDesc)
                .toArray(ClassDesc[]::new);
        final var signature = TypeDescriptor.functionOf(methodName, returnType, parameterTypes);
        return new Binding(signature, new StaticMethod(owner, methodName,
                MethodTypeDesc.of(TypeDescriptor.toJavaClassDesc(returnType), parameterClasses)));
    }

}