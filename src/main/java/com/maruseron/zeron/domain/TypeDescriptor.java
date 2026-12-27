package com.maruseron.zeron.domain;

import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.util.*;

public sealed interface TypeDescriptor
        permits InferDescriptor, NeverDescriptor, UnitDescriptor,
                IntDescriptor, LongDescriptor, ByteDescriptor, FloatDescriptor, BooleanDescriptor, StringDescriptor,
                CharDescriptor,
            AnyDescriptor, NominalDescriptor, FunctionDescriptor, GenericDescriptor, ArrayDescriptor,
                ByteArrayDescriptor,
                NullableDescriptor, NullDescriptor, ReferenceDescriptor,
                TypeParameterDescriptor, AppliedConstructorDescriptor, TypeConstructorDescriptor,
                TypeProjectionDescriptor, CapturedTypeDescriptor, EffectRowDescriptor {

    // Contract
    String name();

    default TypeDescriptor toNullable() {
        if (this instanceof NullableDescriptor || this instanceof NullDescriptor) return this;
        return new NullableDescriptor(this);
    }

    default boolean isNullable() {
        return this instanceof NullableDescriptor;
    }

    /// Whether this type is a type parameter declared `T admits nullable`. Inside a generic body a value
    /// of that type may be null until flow analysis proves otherwise.
    default boolean isNullableTypeParameter() {
        return this instanceof TypeParameterDescriptor parameter && parameter.admitsNullableArguments();
    }

    // Overridable defaults
    default String descriptor() {
        final var modifierDescriptors = isNullable() ? "?" : "";
        return modifierDescriptors + ":" + name();
    }

    // General transforms
    default TypeDescriptor orElse(TypeDescriptor other) {
        return this instanceof InferDescriptor ? other : this;
    }

    // Checkers
    default boolean isDoubleWidth() {
        return false;
    }

    default boolean isWellFormed() {
        return !(this instanceof InferDescriptor); // && !(this instanceof TypeParameter tp && tp.isTypeParameter());
    }

    // Factories
    static TypeDescriptor of(String typeName) {
        return switch (typeName) {
            case "Never"   -> ofNever();
            case "Any"     -> ofAny();
            case "Infer"   -> ofInfer();
            case "Unit"    -> ofUnit();
            case "Int"     -> ofInt();
            case "Char"    -> ofChar();
            case "Long"    -> ofLong();
            case "Byte"    -> ofByte();
            case "Float"   -> ofFloat();
            case "Boolean" -> ofBoolean();
            case "String"  -> ofString();
            case "ByteArray" -> ofByteArray();
            default -> ofName(typeName);
        };
    }

    static NominalDescriptor ofName(String name) {
        return new NominalDescriptor(name);
    }

    static AnyDescriptor ofAny() {
        return AnyDescriptor.ANY;
    }

    static InferDescriptor ofInfer() {
        return InferDescriptor.INSTANCE;
    }

    static NeverDescriptor ofNever() {
        return NeverDescriptor.NEVER;
    }

    static NullDescriptor ofNull() {
        return NullDescriptor.NULL;
    }

    static UnitDescriptor ofUnit() {
        return UnitDescriptor.UNIT;
    }

    static IntDescriptor ofInt() {
        return IntDescriptor.INT;
    }

    static CharDescriptor ofChar() {
        return CharDescriptor.CHAR;
    }

    static LongDescriptor ofLong() {
        return LongDescriptor.LONG;
    }

    static ByteDescriptor ofByte() {
        return ByteDescriptor.BYTE;
    }

    static ByteArrayDescriptor ofByteArray() {
        return ByteArrayDescriptor.BYTE_ARRAY;
    }

    static FloatDescriptor ofFloat() {
        return FloatDescriptor.FLOAT;
    }

    static BooleanDescriptor ofBoolean() {
        return BooleanDescriptor.BOOLEAN;
    }

    static StringDescriptor ofString() {
        return StringDescriptor.STRING;
    }

    static GenericDescriptor genericOf(final NominalDescriptor baseType,
                                       final List<TypeDescriptor> typeParams) {
        return new GenericDescriptor(baseType, typeParams);
    }

    /// Builds the self application of a generic declaration. A type parameter with witness binders
    /// forwards its own binders so constructors and member receivers keep the declared indexes.
    static GenericDescriptor binderGenericOf(final NominalDescriptor baseType,
                                             final List<TypeParameterDescriptor> parameters) {
        final var arguments = new ArrayList<TypeDescriptor>(parameters.size());
        final var witnesses = new ArrayList<List<WitnessReference>>(parameters.size());
        var indexed = false;
        for (final var parameter : parameters) {
            arguments.add(parameter);
            final var binders = parameter.witnessBinders();
            if (binders.isEmpty()) {
                witnesses.add(List.of());
                continue;
            }
            final var references = new ArrayList<WitnessReference>(binders.size());
            for (int index = 0; index < binders.size(); index++) {
                final var binder = binders.get(index);
                references.add(WitnessReference.boundVariable(parameter, index, binder.name(),
                        binder.contract(), parameter));
                indexed = true;
            }
            witnesses.add(List.copyOf(references));
        }
        if (!indexed) return genericOf(baseType, arguments);
        return new GenericDescriptor(baseType, arguments, false, false, List.of(), List.of(), witnesses);
    }

    /// Creates a qualified container application in the canonical outer form (ZEP-0202).
    static GenericDescriptor qualifiedGenericOf(final NominalDescriptor baseType,
                                                final List<TypeDescriptor> typeParams,
                                                final boolean scoped, final boolean once) {
        return new GenericDescriptor(baseType, typeParams, scoped, once);
    }

    /// Creates a multi-parameter application that keeps one qualifier per type argument (ZEP-0237).
    /// The constructor still folds a single-parameter application into the canonical outer form.
    static GenericDescriptor qualifiedGenericOf(final NominalDescriptor baseType,
                                                final List<TypeDescriptor> typeParams,
                                                final boolean scoped, final boolean once,
                                                final List<Boolean> scopedPositions,
                                                final List<Boolean> oncePositions) {
        return new GenericDescriptor(baseType, typeParams, scoped, once,
                scopedPositions, oncePositions);
    }

    /// The canonical qualified container carried by this type, looking through `&` and `?`
    /// wrappers, or null when the type is not a qualified generic application.
    static GenericDescriptor qualifiedContainer(final TypeDescriptor type) {
        if (type == null) return null;
        var base = type;
        while (true) {
            if (base instanceof NullableDescriptor nullable) {
                base = nullable.baseType();
            } else if (base instanceof ReferenceDescriptor reference) {
                base = reference.baseType();
            } else {
                break;
            }
        }
        return base instanceof GenericDescriptor generic && generic.isQualified() ? generic : null;
    }

    static ArrayDescriptor arrayOf(final TypeDescriptor elementType) {
        return new ArrayDescriptor(elementType);
    }

    static GenericDescriptor genericOf(final NominalDescriptor baseType,
                                       final TypeDescriptor... typeParameters) {
        return genericOf(baseType, List.of(typeParameters));
    }

    static FunctionDescriptor functionOf(final String name,
                                         final TypeDescriptor returnType,
                                         final TypeDescriptor... parameterTypes) {
        return new FunctionDescriptor(name, returnType, List.of(parameterTypes));
    }

    static FunctionDescriptor genericFunctionOf(final String name,
                                                final TypeDescriptor returnType,
                                                final List<TypeDescriptor> parameterTypes,
                                                final List<TypeParameterDescriptor> typeParameters) {
        return new FunctionDescriptor(name, returnType, parameterTypes, typeParameters);
    }

    static FunctionDescriptor functionWithEffectsOf(final String name,
                                                    final TypeDescriptor returnType,
                                                    final List<TypeDescriptor> parameterTypes,
                                                    final List<TypeParameterDescriptor> typeParameters,
                                                    final List<TypeDescriptor> raisedEffects) {
        return new FunctionDescriptor(name, returnType, parameterTypes, typeParameters, raisedEffects);
    }

    static FunctionDescriptor receiverFunctionOf(final String name,
                                                 final TypeDescriptor receiverType,
                                                 final TypeDescriptor returnType,
                                                 final List<TypeDescriptor> parameterTypes,
                                                 final List<TypeParameterDescriptor> typeParameters,
                                                 final List<TypeDescriptor> raisedEffects) {
        return new FunctionDescriptor(name, receiverType, returnType, parameterTypes, typeParameters,
                raisedEffects, List.of(), false);
    }

    static FunctionDescriptor handlerOf(final TypeDescriptor returnType,
                                        final List<TypeDescriptor> handledEffects,
                                        final List<TypeDescriptor> raisedEffects) {
        return new FunctionDescriptor("", returnType, List.of(ofAny()), List.of(),
                raisedEffects, handledEffects).asHandler();
    }

    static FunctionDescriptor lambdaOf(final TypeDescriptor returnType,
                                       final TypeDescriptor parameterType) {
        return functionOf("", returnType, parameterType == null
                ? new TypeDescriptor[]{}
                : new TypeDescriptor[]{parameterType});
    }

    /// Whether a value of this static type carries enough ZEP-0015 identity to compare an exact
    /// applied pattern. Closed applications are describable; a type variable is only describable
    /// when it is reified. Erased views, projections, and function types are not.
    static boolean hasRuntimeDescriptorSource(final TypeDescriptor type) {
        return switch (type) {
            case TypeParameterDescriptor parameter -> parameter.isReified();
            case GenericDescriptor generic -> generic.typeParameters().stream()
                    .allMatch(TypeDescriptor::hasRuntimeDescriptorSource);
            case NullableDescriptor nullable -> hasRuntimeDescriptorSource(nullable.baseType());
            case ReferenceDescriptor reference -> hasRuntimeDescriptorSource(reference.baseType());
            case ArrayDescriptor array -> hasRuntimeDescriptorSource(array.elementType());
            case AnyDescriptor _, TypeProjectionDescriptor _, CapturedTypeDescriptor _,
                 FunctionDescriptor _, TypeConstructorDescriptor _, AppliedConstructorDescriptor _,
                 InferDescriptor _ -> false;
            default -> true;
        };
    }

    /// Whether this type contains no type variables or erased projections and can therefore be
    /// emitted as a constant runtime descriptor. A target that is not closed is still accepted
    /// only when it is statically identical to the source application.
    static boolean isClosedDescriptorType(final TypeDescriptor type) {
        return switch (type) {
            case TypeParameterDescriptor _, AnyDescriptor _, TypeProjectionDescriptor _,
                 CapturedTypeDescriptor _, FunctionDescriptor _, TypeConstructorDescriptor _,
                 AppliedConstructorDescriptor _, InferDescriptor _ -> false;
            case GenericDescriptor generic -> generic.typeParameters().stream()
                    .allMatch(TypeDescriptor::isClosedDescriptorType);
            case NullableDescriptor nullable -> isClosedDescriptorType(nullable.baseType());
            case ReferenceDescriptor reference -> isClosedDescriptorType(reference.baseType());
            case ArrayDescriptor array -> isClosedDescriptorType(array.elementType());
            default -> true;
        };
    }

    static ClassDesc toJavaClassDesc(final TypeDescriptor td) {
        return switch (td) {
            case InferDescriptor         _ ->
                    throw new IllegalArgumentException(
                            "Infer is not a valid concrete type");
            case NeverDescriptor         _ -> ConstantDescs.CD_void;
            case UnitDescriptor          _ -> ClassDesc.of("zeron.lang.Unit");
            case AnyDescriptor           _ -> ConstantDescs.CD_Object;
            case IntDescriptor           _ -> ConstantDescs.CD_int;
            case CharDescriptor          _ -> ConstantDescs.CD_int;
            case LongDescriptor          _ -> ConstantDescs.CD_long;
            case ByteDescriptor          _ -> ConstantDescs.CD_byte;
            case FloatDescriptor         _ -> ConstantDescs.CD_double;
            case BooleanDescriptor       _ -> ConstantDescs.CD_boolean;
            case StringDescriptor        _ -> ConstantDescs.CD_String;
            case NominalDescriptor      nd -> NewtypeRepresentations.isNewtype(nd.name())
                    ? toJavaClassDesc(NewtypeRepresentations.resolve(nd))
                    : ClassDesc.of(nd.name());
            case TypeParameterDescriptor _ -> ConstantDescs.CD_Object;
            case AppliedConstructorDescriptor _ -> ConstantDescs.CD_Object;
            case TypeConstructorDescriptor _ -> ConstantDescs.CD_Object;
            case FunctionDescriptor     fd -> ClassDesc.of(FunctionShapeNames.interfaceName(
                    fd.isHandler() ? functionOf("", fd.returnType(), ofAny())
                            : (FunctionDescriptor) TypeSubstitution.erase(fd)));
            case ArrayDescriptor         _ -> ConstantDescs.CD_Object.arrayType();
            case ByteArrayDescriptor     _ -> ClassDesc.ofDescriptor("[B");
            case ReferenceDescriptor    rd -> toJavaClassDesc(rd.baseType());
            case NullableDescriptor     nd -> switch (nd.baseType()) {
                case UnitDescriptor    _ -> ClassDesc.of("zeron.lang.Unit");
                case IntDescriptor     _ -> ConstantDescs.CD_Integer;
                case CharDescriptor    _ -> ConstantDescs.CD_Integer;
                case LongDescriptor    _ -> ConstantDescs.CD_Long;
                case ByteDescriptor    _ -> ClassDesc.of("java.lang.Byte");
                case FloatDescriptor   _ -> ConstantDescs.CD_Double;
                case BooleanDescriptor _ -> ConstantDescs.CD_Boolean;
                case NeverDescriptor   _ -> ConstantDescs.CD_Object;
                default -> toJavaClassDesc(nd.baseType());
            };
            case NullDescriptor _ -> ConstantDescs.CD_Object;
            case GenericDescriptor generic -> NewtypeRepresentations.isNewtype(generic.baseType().name())
                    ? toJavaClassDesc(NewtypeRepresentations.resolve(generic))
                    : StoredExistentialSupport.requiresHolder(generic)
                            ? ClassDesc.of(StoredExistentialSupport.holderClassName(
                                    StoredExistentialSupport.holderSlotCount(generic)))
                            : ClassDesc.of(generic.baseType().name());
            case TypeProjectionDescriptor projection -> toJavaClassDesc(projection.bound());
            case CapturedTypeDescriptor capture -> toJavaClassDesc(capture.upperBound());
            case EffectRowDescriptor _ ->
                    throw new IllegalArgumentException("An effect row is not a runtime value type.");
        };
    }

    /// Whether a source result of this type is emitted as the JVM `void` result. Only an exactly
    /// non-nullable `Unit` qualifies: `Unit?`, arrays, fields, generic and evidence slots, captured
    /// and projected types, and host object positions keep the reference (ZEP-0198).
    static boolean isVoidResult(final TypeDescriptor type) {
        return type instanceof UnitDescriptor;
    }

    /// The descriptor of a declaration or invocation result. This is the only place `Unit` maps to
    /// `void`; stored, erased, nullable, and host-object positions keep `toJavaClassDesc`.
    static ClassDesc toJavaResultClassDesc(final TypeDescriptor type) {
        return isVoidResult(type) ? ConstantDescs.CD_void : toJavaClassDesc(type);
    }

    static ClassDesc toJavaWrapper(final TypeDescriptor td) {
        return switch (td) {
            case InferDescriptor         _ ->
                    throw new IllegalArgumentException(
                            "Infer is not a valid concrete type");
            case NeverDescriptor         _ ->
                    throw new IllegalArgumentException(
                            "Illegal conversion: NeverDescriptor to java.constant.ClassDesc");
            case UnitDescriptor          _ -> ClassDesc.of("zeron.lang.Unit");
            case AnyDescriptor           _ -> ConstantDescs.CD_Object;
            case IntDescriptor           _ -> ConstantDescs.CD_Integer;
            case CharDescriptor          _ -> ConstantDescs.CD_Integer;
            case LongDescriptor          _ -> ConstantDescs.CD_Long;
            case ByteDescriptor          _ -> ClassDesc.of("java.lang.Byte");
            case FloatDescriptor         _ -> ConstantDescs.CD_Double;
            case BooleanDescriptor       _ -> ConstantDescs.CD_Boolean;
            case StringDescriptor        _ ->
                    throw new IllegalArgumentException(
                            "Illegal conversion: StringDescriptor to java.constant.ClassDesc");
            case NominalDescriptor nominal -> {
                if (NewtypeRepresentations.isNewtype(nominal.name())) {
                    yield toJavaWrapper(NewtypeRepresentations.resolve(nominal));
                }
                throw new IllegalArgumentException(
                        "Illegal conversion: NominalDescriptor to java.constant.ClassDesc");
            }
            case TypeParameterDescriptor _ -> ConstantDescs.CD_Object;
            case AppliedConstructorDescriptor _ -> ConstantDescs.CD_Object;
            case TypeConstructorDescriptor _ ->
                    throw new IllegalArgumentException("A type constructor is not a runtime value type.");
            case FunctionDescriptor      _ ->
                    throw new IllegalArgumentException(
                            "Illegal conversion: FunctionDescriptor to java.constant.ClassDesc");
            case ReferenceDescriptor    rd -> toJavaWrapper(rd.baseType());
            case ArrayDescriptor         _ -> ConstantDescs.CD_Object.arrayType();
            case ByteArrayDescriptor     _ -> ClassDesc.ofDescriptor("[B");
            case NullableDescriptor     nd -> toJavaClassDesc(nd);
            case NullDescriptor          _ -> ConstantDescs.CD_Object;
            case GenericDescriptor generic -> NewtypeRepresentations.isNewtype(generic.baseType().name())
                    ? toJavaWrapper(NewtypeRepresentations.resolve(generic))
                    : ClassDesc.of(generic.baseType().name());
            case TypeProjectionDescriptor projection -> toJavaWrapper(projection.bound());
            case CapturedTypeDescriptor capture -> toJavaWrapper(capture.upperBound());
            case EffectRowDescriptor _ ->
                    throw new IllegalArgumentException("An effect row is not a runtime value type.");
        };
    }
}
