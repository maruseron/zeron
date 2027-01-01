package com.maruseron.zeron.domain;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.jar.JarFile;

public record ZeronLibraryIndex(
        int standardLibraryApiVersion,
        List<ExportedDeclaration> declarations,
        List<FunctionShapeExport> shapes,
        List<ReceiverVariantExport> receiverVariants) {
    private static final int MAGIC = 0x5A415049;
    public static final int VERSION = ZeronVersions.API_INDEX_SCHEMA_VERSION;
    /// ZEP-0199 stages 3-4 add the exported function-shape table (`FunctionShapeExport`). Indexes
    /// from before this schema are rebuilt because a shape may or may not carry the `Object`
    /// super-interface and carries the provider's rendered class name.
    private static final int SCHEMA_WITH_FUNCTION_SHAPES = 27;
    /// Schema 28 also carries one qualifier byte per generic type argument, so a multi-parameter
    /// application such as `Map<scoped K, scoped V>` keeps its per-position origins across separate
    /// compilation instead of collapsing to the single outer flag (ZEP-0237 stage 6).
    private static final int SCHEMA_WITH_POSITION_QUALIFIERS = 28;
    /// Schema 31 adds the optional normalized predicate encoding to function exports (ZEP-0141).
    private static final int SCHEMA_WITH_PREDICATE_ENCODING = 31;
    /// Schema 32 adds optional per-parameter refinement encodings to function, extension, and
    /// method exports (ZEP-0144). Schema 31 stays readable with absent refinement metadata.
    private static final int SCHEMA_WITH_PARAMETER_REFINEMENTS = 32;
    /// Schema 33 adds one canonical flag per exported type-parameter bound (ZEP-0231). Older
    /// indexes have no flag and read every bound as ordinary.
    private static final int SCHEMA_WITH_CANONICAL_BOUNDS = 33;
    /// Schema 34 adds the canonical-constructor `once` result flag (ZEP-0252).
    private static final int SCHEMA_WITH_CONSTRUCTOR_ONCE = 34;
    /// Schema 35 adds receiver-context variant metadata: operation, receiver context, stable JVM
    /// name, required/supported slots, default flag, and default dependency slots (ZEP-0253).
    private static final int SCHEMA_WITH_RECEIVER_VARIANTS = 35;
    /// Schema 36 adds class-level `once` and `scoped` constructor guarantee flags (ZEP-0259).
    private static final int SCHEMA_WITH_CLASS_CONSTRUCTOR_MODES = 36;
    /// Schema 37 adds optional return-refinement encodings to function and method exports
    /// (ZEP-0256). Older indexes stay readable with no return-predicate facts.
    private static final int SCHEMA_WITH_RETURN_REFINEMENTS = 37;
    /// Schema 38 adds the checked `immutable` class declaration commitment flag (ZEP-0260).
    private static final int SCHEMA_WITH_CLASS_IMMUTABLE_COMMITMENT = 38;
    /// Schema 39 adds evidence-binder metadata to exported type parameters and applied witness
    /// references to generic applications (ZEP-0232). Older indexes have neither.
    private static final int SCHEMA_WITH_WITNESS_INDEXES = 39;
    private static final int LEGACY_VERSION_WITHOUT_FUNCTION_PARAMETER_NAMES = 9;
    private static final String LEGACY_API_INDEX_FILE_NAME =
            "api-v" + LEGACY_VERSION_WITHOUT_FUNCTION_PARAMETER_NAMES + ".bin";
    private static final String LEGACY_API_INDEX_JAR_ENTRY = "META-INF/zeron/" + LEGACY_API_INDEX_FILE_NAME;
    private static final Path LEGACY_API_INDEX_RELATIVE_PATH = Path.of("META-INF", "zeron", LEGACY_API_INDEX_FILE_NAME);
    private static final int MAX_ENTRIES = 1_000_000;
    private static final ThreadLocal<Integer> READ_VERSION = ThreadLocal.withInitial(() -> VERSION);

    public ZeronLibraryIndex {
        declarations = List.copyOf(declarations);
        shapes = List.copyOf(shapes);
        receiverVariants = List.copyOf(receiverVariants);
    }

    public ZeronLibraryIndex(final int standardLibraryApiVersion, final List<ExportedDeclaration> declarations) {
        this(standardLibraryApiVersion, declarations, List.of(), List.of());
    }

    public ZeronLibraryIndex(
            final int standardLibraryApiVersion,
            final List<ExportedDeclaration> declarations,
            final List<FunctionShapeExport> shapes) {
        this(standardLibraryApiVersion, declarations, shapes, List.of());
    }

    /// One receiver-context variant slot (ZEP-0253). Contract declarations export their variant
    /// keys, implementations export the slots they support, and generic callables export the
    /// slots they require. Defaults record their same-contract dependency slots so separate
    /// compilation can recompute the supported fixed point.
    private static final String REQUIRED_CALLABLE_MARKER = "#required-callable:";

    /// One required receiver-context method slot used by a generic callable's body. The slot
    /// table stores this identity in the record's `ownerName` so schema 35's receiver-variant
    /// encoding can carry generic-callable required slots without changing the wire format.
    public record RequiredCallableSlot(String qualifiedName, int parameterIndex, int boundIndex, int slotIndex) {}

    public static String requiredCallableOwnerName(
            final String qualifiedName, final int parameterIndex, final int boundIndex, final int slotIndex) {
        return qualifiedName + REQUIRED_CALLABLE_MARKER + parameterIndex + ":" + boundIndex + ":" + slotIndex;
    }

    public static RequiredCallableSlot parseRequiredCallableOwner(final String ownerName) {
        if (ownerName == null) return null;
        final var marker = ownerName.lastIndexOf(REQUIRED_CALLABLE_MARKER);
        if (marker < 0) return null;
        final var qualifiedName = ownerName.substring(0, marker);
        final var parts =
                ownerName.substring(marker + REQUIRED_CALLABLE_MARKER.length()).split(":");
        if (parts.length != 3) return null;
        try {
            final var parameterIndex = Integer.parseInt(parts[0]);
            final var boundIndex = Integer.parseInt(parts[1]);
            final var slotIndex = Integer.parseInt(parts[2]);
            if (parameterIndex < 0 || boundIndex < 0 || slotIndex < 0) return null;
            return new RequiredCallableSlot(qualifiedName, parameterIndex, boundIndex, slotIndex);
        } catch (final NumberFormatException ignored) {
            return null;
        }
    }

    public record ReceiverVariantExport(
            String ownerName,
            String contractName,
            String operationName,
            ReceiverContext receiverContext,
            String jvmName,
            boolean defaultMethod,
            boolean required,
            boolean supported,
            List<String> defaultDependencies) {
        public ReceiverVariantExport {
            Objects.requireNonNull(ownerName);
            Objects.requireNonNull(contractName);
            Objects.requireNonNull(operationName);
            Objects.requireNonNull(receiverContext);
            Objects.requireNonNull(jvmName);
            defaultDependencies = List.copyOf(defaultDependencies);
        }

        public ReceiverVariantExport(
                final String ownerName,
                final String contractName,
                final String operationName,
                final ReceiverContext receiverContext,
                final String jvmName,
                final boolean defaultMethod,
                final boolean required,
                final boolean supported) {
            this(
                    ownerName,
                    contractName,
                    operationName,
                    receiverContext,
                    jvmName,
                    defaultMethod,
                    required,
                    supported,
                    List.of());
        }
    }

    /// ZEP-0199 stages 3-4: one exported function-shape record. `name` is the rendered interface
    /// class name the provider emitted, and `objectSuperinterface` records whether the provider's
    /// typed shape already carries the `Object`-shaped super-interface and boxing bridge; a consumer
    /// that needs the erased form either upcasts or emits a local `Object` shape and adapter.
    public record FunctionShapeExport(String canonicalEncoding, String name, boolean objectSuperinterface) {
        public FunctionShapeExport {
            Objects.requireNonNull(canonicalEncoding);
            Objects.requireNonNull(name);
        }
    }

    public Map<String, String> documentationByQualifiedName() {
        final var documentation = new LinkedHashMap<String, String>();
        declarations.stream()
                .filter(DocumentationExport.class::isInstance)
                .map(DocumentationExport.class::cast)
                .forEach(entry -> documentation.put(entry.qualifiedName(), entry.markdown()));
        return Map.copyOf(documentation);
    }

    public sealed interface ExportedDeclaration
            permits NamespacedDeclaration,
                    ClassExport,
                    ContractExport,
                    SumExport,
                    ProductExport,
                    NewtypeExport,
                    WitnessExport,
                    ExternalClassExport,
                    DocumentationExport,
                    AnnotationDeclarationExport,
                    AnnotationApplicationExport,
                    ModelExport,
                    EffectAliasExport {
        String qualifiedName();
    }

    /// A public effect-row alias. The exported row is fully expanded, so consumers never resolve
    /// the alias definition lazily and an alias cycle cannot cross a library boundary.
    public record EffectAliasExport(String qualifiedName, List<TypeDescriptor> expansion)
            implements ExportedDeclaration {
        public EffectAliasExport {
            Objects.requireNonNull(qualifiedName);
            expansion = List.copyOf(expansion);
        }
    }

    public record DocumentationExport(String qualifiedName, String markdown) implements ExportedDeclaration {
        public DocumentationExport {
            Objects.requireNonNull(qualifiedName);
            Objects.requireNonNull(markdown);
            if (qualifiedName.isBlank()) throw new IllegalArgumentException("Documentation name must not be blank.");
        }
    }

    public record AnnotationDeclarationExport(
            String qualifiedName,
            boolean isPublic,
            List<AnnotationTarget> targets,
            List<AnnotationParameterExport> parameters)
            implements ExportedDeclaration {
        public AnnotationDeclarationExport {
            Objects.requireNonNull(qualifiedName);
            targets = List.copyOf(targets);
            parameters = List.copyOf(parameters);
        }
    }

    public record AnnotationParameterExport(String name, TypeDescriptor type, AnnotationConstant defaultValue) {
        public AnnotationParameterExport {
            Objects.requireNonNull(name);
            Objects.requireNonNull(type);
        }
    }

    public record AnnotationApplicationExport(
            String qualifiedName,
            String packageName,
            AnnotationTarget target,
            String targetName,
            String signature,
            int parameterIndex,
            String annotationQualifiedName,
            List<AnnotationArgumentExport> arguments)
            implements ExportedDeclaration {
        public AnnotationApplicationExport {
            Objects.requireNonNull(qualifiedName);
            Objects.requireNonNull(packageName);
            Objects.requireNonNull(target);
            Objects.requireNonNull(targetName);
            Objects.requireNonNull(annotationQualifiedName);
            arguments = List.copyOf(arguments);
            if (parameterIndex < -1) throw new IllegalArgumentException("Invalid parameter index.");
        }
    }

    public record AnnotationArgumentExport(String name, AnnotationConstant value) {
        public AnnotationArgumentExport {
            Objects.requireNonNull(name);
            Objects.requireNonNull(value);
        }
    }

    public sealed interface NamespacedDeclaration extends ExportedDeclaration
            permits FunctionExport, ExtensionExport, ValueExport {
        String namespaceName();

        String jvmOwner();
    }

    public record ValueExport(
            String qualifiedName,
            String jvmOwner,
            String initializationOwner,
            String namespaceName,
            TypeDescriptor type)
            implements NamespacedDeclaration {
        public ValueExport {
            Objects.requireNonNull(qualifiedName);
            Objects.requireNonNull(jvmOwner);
            Objects.requireNonNull(initializationOwner);
            Objects.requireNonNull(type);
        }
    }

    /// A `model` declaration: the value a model name denotes.
    ///
    /// The value itself is exported as a `ValueExport` whose type is the model's implementation
    /// class, which is exported alongside it as a `ClassExport`. This record preserves the
    /// declaration, so tools can report the mapping and changes to external names stay visible to
    /// consumers across compilations.
    public record ModelExport(
            String qualifiedName,
            String implementationClassName,
            TypeDescriptor targetType,
            ContractUseExport contract,
            List<ModelFieldExport> fields,
            List<ModelAssignmentExport> assignments)
            implements ExportedDeclaration {
        public ModelExport {
            Objects.requireNonNull(qualifiedName);
            Objects.requireNonNull(implementationClassName);
            Objects.requireNonNull(targetType);
            Objects.requireNonNull(contract);
            fields = List.copyOf(fields);
            assignments = List.copyOf(assignments);
        }
    }

    /// One property mapping of a model, keyed by the property's stable identity text.
    public record ModelFieldExport(
            String propertyId, String externalName, List<ModelFieldAnnotationExport> annotations) {
        public ModelFieldExport {
            Objects.requireNonNull(propertyId);
            Objects.requireNonNull(externalName);
            annotations = annotations == null ? List.of() : List.copyOf(annotations);
        }

        public ModelFieldExport(final String propertyId, final String externalName) {
            this(propertyId, externalName, List.of());
        }
    }

    /// One annotation written on a model's field-mapping clause.
    public record ModelFieldAnnotationExport(String annotationQualifiedName, List<AnnotationArgumentExport> arguments) {
        public ModelFieldAnnotationExport {
            Objects.requireNonNull(annotationQualifiedName);
            arguments = List.copyOf(arguments);
        }
    }

    /// One parent-contract property assignment of a model.
    public record ModelAssignmentExport(String propertyName, TypeDescriptor type) {
        public ModelAssignmentExport {
            Objects.requireNonNull(propertyName);
            Objects.requireNonNull(type);
        }
    }

    public record ExternalClassExport(
            String qualifiedName,
            String javaBinaryName,
            List<ExternalConstructorExport> constructors,
            List<ExternalMethodExport> methods,
            List<ExternalStaticPropertyExport> staticProperties)
            implements ExportedDeclaration {
        public ExternalClassExport {
            Objects.requireNonNull(qualifiedName);
            Objects.requireNonNull(javaBinaryName);
            constructors = List.copyOf(constructors);
            methods = List.copyOf(methods);
            staticProperties = List.copyOf(staticProperties);
            if (qualifiedName.isEmpty() || !qualifiedName.equals(javaBinaryName)) {
                throw new IllegalArgumentException(
                        "External class exports must use their Java binary name as the qualified name.");
            }
        }
    }

    public record ExternalConstructorExport(
            List<TypeDescriptor> parameterTypes, List<ExternalExceptionMappingExport> exceptionMappings) {
        public ExternalConstructorExport {
            parameterTypes = List.copyOf(parameterTypes);
            exceptionMappings = List.copyOf(exceptionMappings);
        }

        public ExternalConstructorExport(final List<TypeDescriptor> parameterTypes) {
            this(parameterTypes, List.of());
        }
    }

    public record ExternalMethodExport(
            FunctionDescriptor signature,
            boolean isStatic,
            boolean mutating,
            List<ExternalExceptionMappingExport> exceptionMappings) {
        public ExternalMethodExport {
            Objects.requireNonNull(signature);
            exceptionMappings = List.copyOf(exceptionMappings);
        }
    }

    public record ExternalExceptionMappingExport(String exceptionType, String effectType, String constructorName) {}

    public record ExternalStaticPropertyExport(String name, TypeDescriptor type) {
        public ExternalStaticPropertyExport {
            Objects.requireNonNull(name);
            Objects.requireNonNull(type);
        }
    }

    public record ExtensionExport(
            String qualifiedName,
            String jvmOwner,
            String namespaceName,
            TypeDescriptor receiverType,
            int receiverTypeParameterCount,
            FunctionDescriptor signature,
            boolean mutating,
            int minimumArity,
            boolean variadic,
            boolean property,
            List<String> parameterNames,
            List<String> parameterEncodings)
            implements NamespacedDeclaration {
        public ExtensionExport {
            Objects.requireNonNull(qualifiedName);
            Objects.requireNonNull(jvmOwner);
            Objects.requireNonNull(namespaceName);
            Objects.requireNonNull(receiverType);
            Objects.requireNonNull(signature);
            parameterNames = List.copyOf(parameterNames);
            parameterEncodings = alignedList(parameterEncodings);
            if (parameterEncodings != null
                    && !parameterEncodings.isEmpty()
                    && parameterEncodings.size() != signature.arity()) {
                throw new IllegalArgumentException("Extension parameter refinements must match its signature.");
            }
            if (!parameterNames.isEmpty() && parameterNames.size() != signature.arity()) {
                throw new IllegalArgumentException("Extension parameter names must match its signature.");
            }
            if (signature.parameters().isEmpty()
                    || receiverTypeParameterCount < 0
                    || receiverTypeParameterCount > signature.typeParameters().size()
                    || property && (mutating || signature.parameters().size() != 1 || minimumArity != 0 || variadic)) {
                throw new IllegalArgumentException("Invalid extension export.");
            }
            validateMinimumArity(
                    TypeDescriptor.functionOf(
                            signature.name(),
                            signature.returnType(),
                            signature
                                    .parameters()
                                    .subList(1, signature.parameters().size())
                                    .toArray(TypeDescriptor[]::new)),
                    minimumArity,
                    variadic);
        }

        public ExtensionExport(
                String qualifiedName,
                String jvmOwner,
                String namespaceName,
                TypeDescriptor receiverType,
                int receiverTypeParameterCount,
                FunctionDescriptor signature,
                boolean mutating,
                int minimumArity,
                boolean variadic,
                boolean property,
                List<String> parameterNames) {
            this(
                    qualifiedName,
                    jvmOwner,
                    namespaceName,
                    receiverType,
                    receiverTypeParameterCount,
                    signature,
                    mutating,
                    minimumArity,
                    variadic,
                    property,
                    parameterNames,
                    null);
        }

        public ExtensionExport(
                String qualifiedName,
                String jvmOwner,
                String namespaceName,
                TypeDescriptor receiverType,
                int receiverTypeParameterCount,
                FunctionDescriptor signature,
                boolean mutating,
                int minimumArity,
                boolean variadic) {
            this(
                    qualifiedName,
                    jvmOwner,
                    namespaceName,
                    receiverType,
                    receiverTypeParameterCount,
                    signature,
                    mutating,
                    minimumArity,
                    variadic,
                    false,
                    List.of());
        }

        public ExtensionExport(
                String qualifiedName,
                String jvmOwner,
                String namespaceName,
                TypeDescriptor receiverType,
                int receiverTypeParameterCount,
                FunctionDescriptor signature,
                boolean mutating,
                int minimumArity,
                boolean variadic,
                boolean property) {
            this(
                    qualifiedName,
                    jvmOwner,
                    namespaceName,
                    receiverType,
                    receiverTypeParameterCount,
                    signature,
                    mutating,
                    minimumArity,
                    variadic,
                    property,
                    List.of());
        }
    }

    public record FunctionExport(
            String qualifiedName,
            String jvmOwner,
            String namespaceName,
            FunctionDescriptor signature,
            int minimumArity,
            boolean variadic,
            List<String> parameterNames,
            String predicateEncoding,
            List<String> parameterEncodings,
            String returnEncoding)
            implements NamespacedDeclaration {
        public FunctionExport {
            Objects.requireNonNull(qualifiedName);
            Objects.requireNonNull(jvmOwner);
            Objects.requireNonNull(signature);
            parameterNames = List.copyOf(parameterNames);
            parameterEncodings = alignedList(parameterEncodings);
            if (parameterEncodings != null
                    && !parameterEncodings.isEmpty()
                    && parameterEncodings.size() != signature.arity()) {
                throw new IllegalArgumentException("Function parameter refinements must match its signature.");
            }
            if (!parameterNames.isEmpty() && parameterNames.size() != signature.arity()) {
                throw new IllegalArgumentException("Function parameter names must match its signature.");
            }
            if (predicateEncoding != null && predicateEncoding.isBlank()) predicateEncoding = null;
            if (returnEncoding != null && returnEncoding.isBlank()) returnEncoding = null;
            validateMinimumArity(signature, minimumArity, variadic);
        }

        public FunctionExport(
                String qualifiedName,
                String jvmOwner,
                String namespaceName,
                FunctionDescriptor signature,
                int minimumArity,
                boolean variadic,
                List<String> parameterNames,
                String predicateEncoding,
                List<String> parameterEncodings) {
            this(
                    qualifiedName,
                    jvmOwner,
                    namespaceName,
                    signature,
                    minimumArity,
                    variadic,
                    parameterNames,
                    predicateEncoding,
                    parameterEncodings,
                    null);
        }

        public FunctionExport(
                String qualifiedName,
                String jvmOwner,
                String namespaceName,
                FunctionDescriptor signature,
                int minimumArity,
                boolean variadic,
                List<String> parameterNames,
                String predicateEncoding) {
            this(
                    qualifiedName,
                    jvmOwner,
                    namespaceName,
                    signature,
                    minimumArity,
                    variadic,
                    parameterNames,
                    predicateEncoding,
                    null);
        }

        public FunctionExport(
                String qualifiedName,
                String jvmOwner,
                String namespaceName,
                FunctionDescriptor signature,
                int minimumArity,
                boolean variadic,
                List<String> parameterNames) {
            this(qualifiedName, jvmOwner, namespaceName, signature, minimumArity, variadic, parameterNames, null);
        }

        public FunctionExport(
                String qualifiedName,
                String jvmOwner,
                String namespaceName,
                FunctionDescriptor signature,
                int minimumArity,
                boolean variadic) {
            this(qualifiedName, jvmOwner, namespaceName, signature, minimumArity, variadic, List.of(), null);
        }

        public FunctionExport(
                String qualifiedName, String jvmOwner, String namespaceName, FunctionDescriptor signature) {
            this(qualifiedName, jvmOwner, namespaceName, signature, signature.arity(), false, List.of(), null);
        }

        public FunctionExport(
                String qualifiedName,
                String jvmOwner,
                String namespaceName,
                FunctionDescriptor signature,
                int minimumArity) {
            this(qualifiedName, jvmOwner, namespaceName, signature, minimumArity, false, List.of(), null);
        }
    }

    /// A declared field, including fields with initializers. `canonicalConstructorParameters` is
    /// not a substitute: initialized fields never appear there, and no field list is exported when
    /// the canonical constructor is not public.
    public record FieldExport(String name, TypeDescriptor type, boolean readOnly) {
        public FieldExport {
            Objects.requireNonNull(name);
            Objects.requireNonNull(type);
        }
    }

    public enum ImmutabilityState {
        IMMUTABLE,
        NOT_IMMUTABLE,
        CONDITIONAL
    }

    public sealed interface ImmutabilityRequirementExport
            permits ParameterRequirementExport, ExternalRequirementExport {}

    /// The declaration type parameter at `index` must be deeply immutable.
    public record ParameterRequirementExport(int index) implements ImmutabilityRequirementExport {
        public ParameterRequirementExport {
            if (index < 0) throw new IllegalArgumentException("Type-parameter index must be non-negative.");
        }
    }

    /// The referenced type, which is defined outside the declaring library, must be deeply
    /// immutable. Keeping the edge rather than a flattened result keeps a pinned fact correct when
    /// the dependency is later upgraded.
    public record ExternalRequirementExport(TypeDescriptor type) implements ImmutabilityRequirementExport {
        public ExternalRequirementExport {
            Objects.requireNonNull(type);
        }
    }

    public record ImmutabilityFactExport(ImmutabilityState state, List<ImmutabilityRequirementExport> requirements) {
        public static final ImmutabilityFactExport IMMUTABLE =
                new ImmutabilityFactExport(ImmutabilityState.IMMUTABLE, List.of());
        public static final ImmutabilityFactExport NOT_IMMUTABLE =
                new ImmutabilityFactExport(ImmutabilityState.NOT_IMMUTABLE, List.of());

        public ImmutabilityFactExport {
            Objects.requireNonNull(state);
            requirements = List.copyOf(requirements);
            if ((state == ImmutabilityState.CONDITIONAL) != !requirements.isEmpty()) {
                throw new IllegalArgumentException("Only a conditional immutability fact carries requirements.");
            }
        }

        public static ImmutabilityFactExport conditional(final List<ImmutabilityRequirementExport> requirements) {
            return requirements.isEmpty()
                    ? IMMUTABLE
                    : new ImmutabilityFactExport(ImmutabilityState.CONDITIONAL, requirements);
        }
    }

    public record ClassExport(
            String qualifiedName,
            List<TypeParameterDescriptor> typeParameters,
            List<ContractUseExport> contracts,
            List<TypeDescriptor> canonicalConstructorParameters,
            List<String> canonicalConstructorParameterNames,
            boolean canonicalConstructorPublic,
            boolean effect,
            List<NamedConstructorExport> namedConstructors,
            List<MethodExport> methods,
            List<PropertyExport> properties,
            List<PatternExport> patterns,
            List<LiteralSuffixExport> literalSuffixes,
            boolean dataClass,
            List<TypeDescriptor> canonicalConstructorEffects,
            TypeDescriptor responseType,
            List<FieldExport> fields,
            ImmutabilityFactExport immutability,
            boolean canonicalConstructorOnce,
            boolean onceConstructors,
            boolean scopedConstructors,
            boolean immutable)
            implements ExportedDeclaration {
        public ClassExport(
                String qualifiedName,
                List<TypeParameterDescriptor> typeParameters,
                List<ContractUseExport> contracts,
                List<TypeDescriptor> canonicalConstructorParameters,
                List<String> canonicalConstructorParameterNames,
                boolean canonicalConstructorPublic,
                boolean effect,
                List<NamedConstructorExport> namedConstructors,
                List<MethodExport> methods,
                List<PropertyExport> properties,
                List<PatternExport> patterns,
                List<LiteralSuffixExport> literalSuffixes,
                boolean dataClass,
                List<TypeDescriptor> canonicalConstructorEffects,
                TypeDescriptor responseType,
                List<FieldExport> fields,
                ImmutabilityFactExport immutability,
                boolean canonicalConstructorOnce) {
            this(
                    qualifiedName,
                    typeParameters,
                    contracts,
                    canonicalConstructorParameters,
                    canonicalConstructorParameterNames,
                    canonicalConstructorPublic,
                    effect,
                    namedConstructors,
                    methods,
                    properties,
                    patterns,
                    literalSuffixes,
                    dataClass,
                    canonicalConstructorEffects,
                    responseType,
                    fields,
                    immutability,
                    canonicalConstructorOnce,
                    false,
                    false,
                    false);
        }

        public ClassExport(
                String qualifiedName,
                List<TypeParameterDescriptor> typeParameters,
                List<ContractUseExport> contracts,
                List<TypeDescriptor> canonicalConstructorParameters,
                List<String> canonicalConstructorParameterNames,
                boolean canonicalConstructorPublic,
                boolean effect,
                List<NamedConstructorExport> namedConstructors,
                List<MethodExport> methods,
                List<PropertyExport> properties,
                List<PatternExport> patterns,
                List<LiteralSuffixExport> literalSuffixes,
                boolean dataClass,
                List<TypeDescriptor> canonicalConstructorEffects,
                TypeDescriptor responseType,
                List<FieldExport> fields,
                ImmutabilityFactExport immutability) {
            this(
                    qualifiedName,
                    typeParameters,
                    contracts,
                    canonicalConstructorParameters,
                    canonicalConstructorParameterNames,
                    canonicalConstructorPublic,
                    effect,
                    namedConstructors,
                    methods,
                    properties,
                    patterns,
                    literalSuffixes,
                    dataClass,
                    canonicalConstructorEffects,
                    responseType,
                    fields,
                    immutability,
                    false,
                    false,
                    false,
                    false);
        }

        public ClassExport {
            Objects.requireNonNull(qualifiedName);
            typeParameters = List.copyOf(typeParameters);
            contracts = List.copyOf(contracts);
            canonicalConstructorParameters = List.copyOf(canonicalConstructorParameters);
            canonicalConstructorParameterNames = List.copyOf(canonicalConstructorParameterNames);
            if (!canonicalConstructorParameterNames.isEmpty()
                    && canonicalConstructorParameterNames.size() != canonicalConstructorParameters.size()) {
                throw new IllegalArgumentException("Canonical constructor parameter names must match its signature.");
            }
            if (dataClass && canonicalConstructorParameterNames.size() != canonicalConstructorParameters.size()) {
                throw new IllegalArgumentException("Data-class component names must match its constructor signature.");
            }
            namedConstructors = List.copyOf(namedConstructors);
            methods = List.copyOf(methods);
            properties = List.copyOf(properties);
            patterns = List.copyOf(patterns);
            literalSuffixes = List.copyOf(literalSuffixes);
            canonicalConstructorEffects = List.copyOf(canonicalConstructorEffects);
            fields = List.copyOf(fields);
        }

        public ClassExport(
                String qualifiedName,
                List<TypeParameterDescriptor> typeParameters,
                List<ContractUseExport> contracts,
                List<TypeDescriptor> canonicalConstructorParameters,
                List<String> canonicalConstructorParameterNames,
                boolean canonicalConstructorPublic,
                boolean effect,
                List<NamedConstructorExport> namedConstructors,
                List<MethodExport> methods,
                List<PropertyExport> properties,
                List<PatternExport> patterns,
                List<LiteralSuffixExport> literalSuffixes,
                boolean dataClass,
                List<TypeDescriptor> canonicalConstructorEffects) {
            this(
                    qualifiedName,
                    typeParameters,
                    contracts,
                    canonicalConstructorParameters,
                    canonicalConstructorParameterNames,
                    canonicalConstructorPublic,
                    effect,
                    namedConstructors,
                    methods,
                    properties,
                    patterns,
                    literalSuffixes,
                    dataClass,
                    canonicalConstructorEffects,
                    null,
                    List.of(),
                    null);
        }

        public ClassExport(
                String qualifiedName,
                List<TypeParameterDescriptor> typeParameters,
                List<ContractUseExport> contracts,
                List<TypeDescriptor> canonicalConstructorParameters,
                List<String> canonicalConstructorParameterNames,
                boolean canonicalConstructorPublic,
                boolean effect,
                List<NamedConstructorExport> namedConstructors,
                List<MethodExport> methods,
                List<PropertyExport> properties,
                List<PatternExport> patterns,
                List<LiteralSuffixExport> literalSuffixes,
                boolean dataClass) {
            this(
                    qualifiedName,
                    typeParameters,
                    contracts,
                    canonicalConstructorParameters,
                    canonicalConstructorParameterNames,
                    canonicalConstructorPublic,
                    effect,
                    namedConstructors,
                    methods,
                    properties,
                    patterns,
                    literalSuffixes,
                    dataClass,
                    List.of(),
                    null,
                    List.of(),
                    null);
        }

        public ClassExport(
                String qualifiedName,
                List<TypeParameterDescriptor> typeParameters,
                List<ContractUseExport> contracts,
                List<TypeDescriptor> canonicalConstructorParameters,
                List<String> canonicalConstructorParameterNames,
                boolean canonicalConstructorPublic,
                boolean effect,
                List<NamedConstructorExport> namedConstructors,
                List<MethodExport> methods,
                List<PropertyExport> properties,
                List<PatternExport> patterns) {
            this(
                    qualifiedName,
                    typeParameters,
                    contracts,
                    canonicalConstructorParameters,
                    canonicalConstructorParameterNames,
                    canonicalConstructorPublic,
                    effect,
                    namedConstructors,
                    methods,
                    properties,
                    patterns,
                    List.of(),
                    false,
                    List.of(),
                    null,
                    List.of(),
                    null);
        }

        public ClassExport(
                String qualifiedName,
                List<TypeParameterDescriptor> typeParameters,
                List<ContractUseExport> contracts,
                List<TypeDescriptor> canonicalConstructorParameters,
                List<String> canonicalConstructorParameterNames,
                boolean canonicalConstructorPublic,
                boolean effect,
                List<NamedConstructorExport> namedConstructors,
                List<MethodExport> methods,
                List<PropertyExport> properties,
                List<PatternExport> patterns,
                List<LiteralSuffixExport> literalSuffixes) {
            this(
                    qualifiedName,
                    typeParameters,
                    contracts,
                    canonicalConstructorParameters,
                    canonicalConstructorParameterNames,
                    canonicalConstructorPublic,
                    effect,
                    namedConstructors,
                    methods,
                    properties,
                    patterns,
                    literalSuffixes,
                    false,
                    List.of(),
                    null,
                    List.of(),
                    null);
        }

        public ClassExport(
                String qualifiedName,
                List<TypeParameterDescriptor> typeParameters,
                List<ContractUseExport> contracts,
                List<TypeDescriptor> canonicalConstructorParameters,
                boolean canonicalConstructorPublic,
                boolean effect,
                List<NamedConstructorExport> namedConstructors,
                List<MethodExport> methods,
                List<PropertyExport> properties) {
            this(
                    qualifiedName,
                    typeParameters,
                    contracts,
                    canonicalConstructorParameters,
                    List.of(),
                    canonicalConstructorPublic,
                    effect,
                    namedConstructors,
                    methods,
                    properties,
                    List.of(),
                    List.of(),
                    false,
                    List.of(),
                    null,
                    List.of(),
                    null);
        }

        public ClassExport(
                String qualifiedName,
                List<TypeParameterDescriptor> typeParameters,
                List<ContractUseExport> contracts,
                List<TypeDescriptor> canonicalConstructorParameters,
                boolean canonicalConstructorPublic,
                boolean effect,
                List<NamedConstructorExport> namedConstructors,
                List<MethodExport> methods,
                List<PropertyExport> properties,
                List<PatternExport> patterns) {
            this(
                    qualifiedName,
                    typeParameters,
                    contracts,
                    canonicalConstructorParameters,
                    List.of(),
                    canonicalConstructorPublic,
                    effect,
                    namedConstructors,
                    methods,
                    properties,
                    patterns,
                    List.of(),
                    false,
                    List.of(),
                    null,
                    List.of(),
                    null);
        }
    }

    /// Where a suffix provider comes from. Built-in providers and library providers differ only in
    /// origin and visibility, not in resolution semantics.
    public enum LiteralSuffixOrigin {
        INTRINSIC,
        CLASS,
        NEWTYPE
    }

    public record LiteralSuffixExport(
            String name, LiteralSuffixOrigin origin, List<LiteralSuffixFactoryExport> factories) {
        public LiteralSuffixExport {
            Objects.requireNonNull(name);
            Objects.requireNonNull(origin);
            factories = List.copyOf(factories);
        }

        public LiteralSuffixExport(final String name, final List<LiteralSuffixFactoryExport> factories) {
            this(name, LiteralSuffixOrigin.CLASS, factories);
        }
    }

    /// One factory per literal category. `input` is null when the declaration omitted an explicit
    /// input form and the factory parameter type supplies the shipped scalar meaning.
    public record LiteralSuffixFactoryExport(
            LiteralSuffixCategory category, LiteralSuffixInput input, boolean signed, String constructorName) {
        public LiteralSuffixFactoryExport {
            Objects.requireNonNull(category);
            Objects.requireNonNull(constructorName);
        }

        public LiteralSuffixFactoryExport(
                final LiteralSuffixCategory category, final boolean stringInput, final String constructorName) {
            this(category, stringInput ? LiteralSuffixInput.TEXT : null, false, constructorName);
        }

        public boolean stringInput() {
            return input == LiteralSuffixInput.TEXT;
        }
    }

    public record ContractExport(
            String qualifiedName,
            List<TypeParameterDescriptor> typeParameters,
            List<ContractUseExport> requiredContracts,
            List<MethodExport> methods,
            List<PropertyExport> properties,
            boolean sealed,
            boolean higherKinded,
            List<ContractUseExport> permittedClasses,
            ImmutabilityFactExport immutability)
            implements ExportedDeclaration {
        public ContractExport {
            Objects.requireNonNull(qualifiedName);
            typeParameters = List.copyOf(typeParameters);
            requiredContracts = List.copyOf(requiredContracts);
            methods = List.copyOf(methods);
            properties = List.copyOf(properties);
            permittedClasses = List.copyOf(permittedClasses);
        }

        public ContractExport(
                String qualifiedName,
                List<TypeParameterDescriptor> typeParameters,
                List<MethodExport> methods,
                List<PropertyExport> properties) {
            this(qualifiedName, typeParameters, List.of(), methods, properties, false, false, List.of(), null);
        }

        public ContractExport(
                String qualifiedName,
                List<TypeParameterDescriptor> typeParameters,
                List<MethodExport> methods,
                List<PropertyExport> properties,
                boolean sealed,
                List<ContractUseExport> permittedClasses) {
            this(qualifiedName, typeParameters, List.of(), methods, properties, sealed, false, permittedClasses, null);
        }

        public ContractExport(
                String qualifiedName,
                List<TypeParameterDescriptor> typeParameters,
                List<ContractUseExport> requiredContracts,
                List<MethodExport> methods,
                List<PropertyExport> properties,
                boolean sealed,
                List<ContractUseExport> permittedClasses) {
            this(
                    qualifiedName,
                    typeParameters,
                    requiredContracts,
                    methods,
                    properties,
                    sealed,
                    false,
                    permittedClasses,
                    null);
        }
    }

    public record SumExport(
            String qualifiedName,
            List<TypeParameterDescriptor> typeParameters,
            List<SumCaseExport> cases,
            ImmutabilityFactExport immutability)
            implements ExportedDeclaration {
        public SumExport {
            Objects.requireNonNull(qualifiedName);
            typeParameters = List.copyOf(typeParameters);
            cases = List.copyOf(cases);
        }
    }

    public record SumCaseExport(
            String name, List<TypeParameterDescriptor> typeParameters, List<SumPayloadExport> payloads) {
        public SumCaseExport {
            Objects.requireNonNull(name);
            typeParameters = List.copyOf(typeParameters);
            payloads = List.copyOf(payloads);
        }

        public SumCaseExport(final String name, final List<SumPayloadExport> payloads) {
            this(name, List.of(), payloads);
        }
    }

    public record ProductExport(
            String qualifiedName,
            List<TypeParameterDescriptor> typeParameters,
            List<ProductComponentExport> components,
            ImmutabilityFactExport immutability)
            implements ExportedDeclaration {
        public ProductExport {
            Objects.requireNonNull(qualifiedName);
            typeParameters = List.copyOf(typeParameters);
            components = List.copyOf(components);
        }
    }

    public record ProductComponentExport(String name, TypeDescriptor type) {
        public ProductComponentExport {
            Objects.requireNonNull(name);
            Objects.requireNonNull(type);
        }
    }

    public record NewtypeExport(
            String qualifiedName,
            List<TypeParameterDescriptor> typeParameters,
            TypeDescriptor underlyingType,
            boolean validated,
            String predicateEncoding,
            ImmutabilityFactExport immutability)
            implements ExportedDeclaration {
        public NewtypeExport {
            Objects.requireNonNull(qualifiedName);
            Objects.requireNonNull(underlyingType);
            typeParameters = List.copyOf(typeParameters);
            if (predicateEncoding != null && predicateEncoding.isBlank()) predicateEncoding = null;
        }

        public NewtypeExport(
                final String qualifiedName,
                final List<TypeParameterDescriptor> typeParameters,
                final TypeDescriptor underlyingType,
                final boolean validated) {
            this(qualifiedName, typeParameters, underlyingType, validated, null, null);
        }

        public NewtypeExport(final String qualifiedName, final TypeDescriptor underlyingType, final boolean validated) {
            this(qualifiedName, List.of(), underlyingType, validated, null, null);
        }
    }

    public record SumPayloadExport(String name, TypeDescriptor type) {
        public SumPayloadExport {
            Objects.requireNonNull(name);
            Objects.requireNonNull(type);
        }
    }

    public record ContractUseExport(String qualifiedName, List<TypeDescriptor> typeArguments) {
        public ContractUseExport {
            Objects.requireNonNull(qualifiedName);
            typeArguments = List.copyOf(typeArguments);
        }
    }

    public record WitnessExport(
            String qualifiedName,
            List<TypeParameterDescriptor> typeParameters,
            TypeDescriptor contractType,
            TypeDescriptor targetType,
            List<WitnessMethodExport> methods,
            boolean derived,
            boolean higherKinded,
            List<WitnessRequirementExport> requirements,
            boolean defaultWitness)
            implements ExportedDeclaration {
        public WitnessExport {
            Objects.requireNonNull(qualifiedName);
            typeParameters = List.copyOf(typeParameters);
            Objects.requireNonNull(contractType);
            Objects.requireNonNull(targetType);
            methods = List.copyOf(methods);
            requirements = List.copyOf(requirements);
        }

        public WitnessExport(
                String qualifiedName,
                List<TypeParameterDescriptor> typeParameters,
                TypeDescriptor contractType,
                TypeDescriptor targetType,
                List<WitnessMethodExport> methods,
                boolean derived,
                boolean higherKinded,
                List<WitnessRequirementExport> requirements) {
            this(
                    qualifiedName,
                    typeParameters,
                    contractType,
                    targetType,
                    methods,
                    derived,
                    higherKinded,
                    requirements,
                    false);
        }

        public WitnessExport(
                String qualifiedName,
                List<TypeParameterDescriptor> typeParameters,
                TypeDescriptor contractType,
                TypeDescriptor targetType,
                List<WitnessMethodExport> methods) {
            this(qualifiedName, typeParameters, contractType, targetType, methods, false, false, List.of(), false);
        }

        public WitnessExport(
                String qualifiedName,
                List<TypeParameterDescriptor> typeParameters,
                TypeDescriptor contractType,
                TypeDescriptor targetType,
                List<WitnessMethodExport> methods,
                boolean derived,
                List<WitnessRequirementExport> requirements) {
            this(qualifiedName, typeParameters, contractType, targetType, methods, derived, false, requirements, false);
        }
    }

    public record WitnessRequirementExport(TypeDescriptor contractType, TypeDescriptor targetType) {
        public WitnessRequirementExport {
            Objects.requireNonNull(contractType);
            Objects.requireNonNull(targetType);
        }
    }

    public record WitnessMethodExport(
            String requirementName,
            String helperQualifiedName,
            String helperJvmOwner,
            String helperName,
            FunctionDescriptor methodSignature,
            FunctionDescriptor helperType,
            int minimumArity,
            int helperMinimumArity,
            boolean variadic,
            List<String> methodParameterNames,
            boolean isStatic) {
        public WitnessMethodExport {
            Objects.requireNonNull(requirementName);
            Objects.requireNonNull(helperQualifiedName);
            Objects.requireNonNull(helperJvmOwner);
            Objects.requireNonNull(helperName);
            Objects.requireNonNull(methodSignature);
            Objects.requireNonNull(helperType);
            methodParameterNames = List.copyOf(methodParameterNames);
            if (!methodParameterNames.isEmpty() && methodParameterNames.size() != methodSignature.arity()) {
                throw new IllegalArgumentException("Witness method parameter names must match its signature.");
            }
        }

        public WitnessMethodExport(
                String requirementName,
                String helperQualifiedName,
                String helperJvmOwner,
                String helperName,
                FunctionDescriptor methodSignature,
                FunctionDescriptor helperType,
                int minimumArity,
                int helperMinimumArity,
                boolean variadic) {
            this(
                    requirementName,
                    helperQualifiedName,
                    helperJvmOwner,
                    helperName,
                    methodSignature,
                    helperType,
                    minimumArity,
                    helperMinimumArity,
                    variadic,
                    List.of(),
                    false);
        }

        public WitnessMethodExport(
                String requirementName,
                String helperQualifiedName,
                String helperJvmOwner,
                String helperName,
                FunctionDescriptor methodSignature,
                FunctionDescriptor helperType,
                int minimumArity,
                int helperMinimumArity,
                boolean variadic,
                List<String> methodParameterNames) {
            this(
                    requirementName,
                    helperQualifiedName,
                    helperJvmOwner,
                    helperName,
                    methodSignature,
                    helperType,
                    minimumArity,
                    helperMinimumArity,
                    variadic,
                    methodParameterNames,
                    false);
        }
    }

    public record NamedConstructorExport(
            String name, FunctionDescriptor signature, boolean variadic, List<String> parameterNames) {
        public NamedConstructorExport {
            Objects.requireNonNull(name);
            Objects.requireNonNull(signature);
            parameterNames = List.copyOf(parameterNames);
            if (!parameterNames.isEmpty() && parameterNames.size() != signature.arity()) {
                throw new IllegalArgumentException("Constructor parameter names must match its signature.");
            }
            validateMinimumArity(signature, signature.arity() - (variadic ? 1 : 0), variadic);
        }

        public NamedConstructorExport(String name, FunctionDescriptor signature, boolean variadic) {
            this(name, signature, variadic, List.of());
        }

        public NamedConstructorExport(String name, FunctionDescriptor signature) {
            this(name, signature, false, List.of());
        }
    }

    public record MethodExport(
            String name,
            FunctionDescriptor signature,
            boolean mutating,
            boolean defaultMethod,
            int minimumArity,
            boolean variadic,
            List<String> parameterNames,
            boolean isStatic,
            List<String> parameterEncodings,
            String returnEncoding) {
        public MethodExport {
            Objects.requireNonNull(name);
            Objects.requireNonNull(signature);
            parameterNames = List.copyOf(parameterNames);
            parameterEncodings = alignedList(parameterEncodings);
            if (parameterEncodings != null
                    && !parameterEncodings.isEmpty()
                    && parameterEncodings.size() != signature.arity()) {
                throw new IllegalArgumentException("Method parameter refinements must match its signature.");
            }
            if (!parameterNames.isEmpty() && parameterNames.size() != signature.arity()) {
                throw new IllegalArgumentException("Method parameter names must match its signature.");
            }
            if (returnEncoding != null && returnEncoding.isBlank()) returnEncoding = null;
            validateMinimumArity(signature, minimumArity, variadic);
        }

        public MethodExport(
                String name,
                FunctionDescriptor signature,
                boolean mutating,
                boolean defaultMethod,
                int minimumArity,
                boolean variadic,
                List<String> parameterNames,
                boolean isStatic,
                List<String> parameterEncodings) {
            this(
                    name,
                    signature,
                    mutating,
                    defaultMethod,
                    minimumArity,
                    variadic,
                    parameterNames,
                    isStatic,
                    parameterEncodings,
                    null);
        }

        public MethodExport(
                String name,
                FunctionDescriptor signature,
                boolean mutating,
                boolean defaultMethod,
                int minimumArity,
                boolean variadic,
                List<String> parameterNames,
                boolean isStatic) {
            this(name, signature, mutating, defaultMethod, minimumArity, variadic, parameterNames, isStatic, null);
        }

        public MethodExport(
                String name,
                FunctionDescriptor signature,
                boolean mutating,
                boolean defaultMethod,
                int minimumArity,
                boolean variadic) {
            this(name, signature, mutating, defaultMethod, minimumArity, variadic, List.of(), false);
        }

        public MethodExport(
                String name,
                FunctionDescriptor signature,
                boolean mutating,
                boolean defaultMethod,
                int minimumArity,
                boolean variadic,
                List<String> parameterNames) {
            this(name, signature, mutating, defaultMethod, minimumArity, variadic, parameterNames, false);
        }

        public MethodExport(String name, FunctionDescriptor signature, boolean mutating) {
            this(name, signature, mutating, false, signature.arity(), false, List.of(), false);
        }

        public MethodExport(String name, FunctionDescriptor signature, boolean mutating, boolean defaultMethod) {
            this(name, signature, mutating, defaultMethod, signature.arity(), false, List.of(), false);
        }

        public MethodExport(
                String name, FunctionDescriptor signature, boolean mutating, boolean defaultMethod, int minimumArity) {
            this(name, signature, mutating, defaultMethod, minimumArity, false, List.of(), false);
        }
    }

    private static <T> List<T> alignedList(final List<T> values) {
        return values == null ? null : Collections.unmodifiableList(new ArrayList<>(values));
    }

    private static void validateMinimumArity(
            final FunctionDescriptor signature, final int minimumArity, final boolean variadic) {
        if (variadic
                && (signature.parameters().isEmpty()
                        || !(signature.parameters().getLast() instanceof ArrayDescriptor))) {
            throw new IllegalArgumentException("Variadic callable must end in an array parameter.");
        }
        final var fixedArity = signature.arity() - (variadic ? 1 : 0);
        if (minimumArity < 0 || minimumArity > fixedArity) {
            throw new IllegalArgumentException("Invalid minimum arity for exported callable.");
        }
    }

    public record PropertyExport(String name, TypeDescriptor type, boolean mutating, boolean borrow) {
        public PropertyExport(String name, TypeDescriptor type, boolean mutating) {
            this(name, type, mutating, false);
        }

        public PropertyExport {
            Objects.requireNonNull(name);
            Objects.requireNonNull(type);
        }
    }

    public record PatternExport(String name, List<PatternOutputExport> outputs, boolean refutable) {
        public PatternExport {
            Objects.requireNonNull(name);
            outputs = List.copyOf(outputs);
        }
    }

    public record PatternOutputExport(String name, TypeDescriptor type) {
        public PatternOutputExport {
            Objects.requireNonNull(name);
            Objects.requireNonNull(type);
        }
    }

    public void writeTo(final Path path) throws IOException {
        final var parent = path.getParent();
        if (parent != null) Files.createDirectories(parent);
        try (final var output = new DataOutputStream(Files.newOutputStream(path))) {
            output.writeInt(MAGIC);
            output.writeInt(VERSION);
            output.writeInt(standardLibraryApiVersion);
            output.writeInt(declarations.size());
            for (final var declaration : declarations) writeDeclaration(output, declaration);
            output.writeInt(shapes.size());
            for (final var shape : shapes) {
                output.writeUTF(shape.canonicalEncoding());
                output.writeUTF(shape.name());
                output.writeBoolean(shape.objectSuperinterface());
            }
            output.writeInt(receiverVariants.size());
            for (final var variant : receiverVariants) {
                output.writeUTF(variant.ownerName());
                output.writeUTF(variant.contractName());
                output.writeUTF(variant.operationName());
                output.writeByte(variant.receiverContext().ordinal());
                output.writeUTF(variant.jvmName());
                output.writeBoolean(variant.defaultMethod());
                output.writeBoolean(variant.required());
                output.writeBoolean(variant.supported());
                writeStrings(output, variant.defaultDependencies());
            }
        }
    }

    public static ZeronLibraryIndex readFrom(final Path path) throws IOException {
        try (final var input = new DataInputStream(Files.newInputStream(path))) {
            return readFrom(input);
        }
    }

    public static ZeronLibraryIndex readFromJar(final Path path) throws IOException {
        final var index = readJarIndex(path);
        validateStandardLibraryCompatibility(index);
        return index;
    }

    private static ZeronLibraryIndex readJarIndex(final Path path) throws IOException {
        try (final var jar = new JarFile(path.toFile())) {
            var indexEntry = jar.getJarEntry(ZeronVersions.API_INDEX_JAR_ENTRY);
            if (indexEntry == null || indexEntry.isDirectory()) {
                indexEntry = jar.getJarEntry(LEGACY_API_INDEX_JAR_ENTRY);
            }
            if (indexEntry == null || indexEntry.isDirectory()) {
                throw new IOException("Missing Zeron API index in library JAR: " + path);
            }
            try (final var input = new DataInputStream(jar.getInputStream(indexEntry))) {
                return readFrom(input);
            }
        }
    }

    private static ZeronLibraryIndex readFrom(final DataInputStream input) throws IOException {
        if (input.readInt() != MAGIC) throw new IOException("Not a Zeron library index.");
        final var version = input.readInt();
        if (version != VERSION
                && version != SCHEMA_WITH_CLASS_IMMUTABLE_COMMITMENT
                && version != SCHEMA_WITH_RETURN_REFINEMENTS
                && version != SCHEMA_WITH_CLASS_CONSTRUCTOR_MODES
                && version != SCHEMA_WITH_RECEIVER_VARIANTS
                && version != SCHEMA_WITH_CONSTRUCTOR_ONCE
                && version != SCHEMA_WITH_CANONICAL_BOUNDS
                && version != SCHEMA_WITH_PARAMETER_REFINEMENTS
                && version != SCHEMA_WITH_PREDICATE_ENCODING
                && version != LEGACY_VERSION_WITHOUT_FUNCTION_PARAMETER_NAMES) {
            throw new IOException("Unsupported Zeron library index version: " + version);
        }
        final var standardLibraryApiVersion = input.readInt();
        final var count = readCount(input);
        final var declarations = new ArrayList<ExportedDeclaration>(count);
        final var previousVersion = READ_VERSION.get();
        READ_VERSION.set(version);
        final var scopeIds = new ReadScopeIds();
        try {
            for (int i = 0; i < count; i++) declarations.add(readDeclaration(input, version, scopeIds));
        } finally {
            READ_VERSION.set(previousVersion);
        }
        final var shapes = new ArrayList<FunctionShapeExport>();
        if (version >= SCHEMA_WITH_FUNCTION_SHAPES) {
            final var shapeCount = readCount(input);
            for (int i = 0; i < shapeCount; i++) {
                shapes.add(new FunctionShapeExport(input.readUTF(), input.readUTF(), input.readBoolean()));
            }
        }
        final var receiverVariants = new ArrayList<ReceiverVariantExport>();
        if (version >= SCHEMA_WITH_RECEIVER_VARIANTS) {
            final var variantCount = readCount(input);
            final var contexts = ReceiverContext.values();
            for (int i = 0; i < variantCount; i++) {
                final var ownerName = input.readUTF();
                final var contractName = input.readUTF();
                final var operationName = input.readUTF();
                final var contextOrdinal = input.readUnsignedByte();
                if (contextOrdinal >= contexts.length) throw new IOException("Invalid receiver context.");
                final var jvmName = input.readUTF();
                final var defaultMethod = input.readBoolean();
                final var required = input.readBoolean();
                final var supported = input.readBoolean();
                final var dependencies = readStrings(input);
                receiverVariants.add(new ReceiverVariantExport(
                        ownerName,
                        contractName,
                        operationName,
                        contexts[contextOrdinal],
                        jvmName,
                        defaultMethod,
                        required,
                        supported,
                        dependencies));
            }
        }
        if (input.read() != -1) throw new IOException("Trailing data in Zeron library index.");
        if (version == LEGACY_VERSION_WITHOUT_FUNCTION_PARAMETER_NAMES) {
            rejectLegacyUnitExports(declarations);
        }
        return new ZeronLibraryIndex(standardLibraryApiVersion, declarations, shapes, receiverVariants);
    }

    public static ZeronLibraryIndex readFromDirectory(final Path root) throws IOException {
        if (!Files.isDirectory(root)) {
            throw new IOException("Zeron library root is not a class directory: " + root);
        }
        var indexPath = root.resolve(ZeronVersions.API_INDEX_RELATIVE_PATH);
        if (!Files.isRegularFile(indexPath)) {
            indexPath = root.resolve(LEGACY_API_INDEX_RELATIVE_PATH);
        }
        if (!Files.isRegularFile(indexPath)) {
            throw new IOException("Missing Zeron API index: " + indexPath);
        }
        final var index = readFrom(indexPath);
        validateStandardLibraryCompatibility(index);
        return index;
    }

    /// A schema-9 index predates the canonical `void` `Unit` ABI. The loader cannot carry a
    /// per-artifact result form through import, so a declaration that exports a `Unit` result is
    /// rejected instead of emitting a descriptor that disagrees with its provider (ZEP-0198 §5).
    static void rejectLegacyUnitExports(final List<ExportedDeclaration> declarations) throws IOException {
        for (final var declaration : declarations) {
            final var offender = legacyUnitExport(declaration);
            if (offender == null) continue;
            throw new IOException("Legacy Zeron API index version "
                    + LEGACY_VERSION_WITHOUT_FUNCTION_PARAMETER_NAMES
                    + " exports a `Unit` result for '" + offender
                    + "', which uses the old reference-returning ABI. Rebuild the library "
                    + "against schema " + VERSION + ".");
        }
    }

    /// The first `Unit`-exporting member of an older index declaration, or `null` when the
    /// declaration has no `Unit` result. A mutating property implies an exact-`Unit` setter.
    static String legacyUnitExport(final ExportedDeclaration declaration) {
        return switch (declaration) {
            case FunctionExport function when isUnitResult(function.signature()) -> function.qualifiedName();
            case ExtensionExport extension when isUnitResult(extension.signature()) -> extension.qualifiedName();
            case ContractExport contract ->
                contract.methods().stream()
                        .filter(method -> isUnitResult(method.signature()))
                        .findFirst()
                        .map(method -> contract.qualifiedName() + "." + method.name())
                        .orElseGet(() -> propertyUnitExport(contract.qualifiedName(), contract.properties()));
            case ClassExport type ->
                type.methods().stream()
                        .filter(method -> isUnitResult(method.signature()))
                        .findFirst()
                        .map(method -> type.qualifiedName() + "." + method.name())
                        .orElseGet(() -> propertyUnitExport(type.qualifiedName(), type.properties()));
            case WitnessExport witness ->
                witness.methods().stream()
                        .filter(method -> isUnitResult(method.methodSignature()) || isUnitResult(method.helperType()))
                        .findFirst()
                        .map(method -> witness.qualifiedName() + "." + method.requirementName())
                        .orElse(null);
            case ExternalClassExport external ->
                external.methods().stream()
                        .filter(method -> isUnitResult(method.signature()))
                        .findFirst()
                        .map(method -> external.qualifiedName() + "."
                                + method.signature().name())
                        .orElse(null);
            default -> null;
        };
    }

    private static String propertyUnitExport(final String owner, final List<PropertyExport> properties) {
        return properties.stream()
                .filter(PropertyExport::mutating)
                .findFirst()
                .map(property -> owner + "." + property.name())
                .orElse(null);
    }

    private static boolean isUnitResult(final FunctionDescriptor signature) {
        return signature.returnType() instanceof UnitDescriptor;
    }

    private static void validateStandardLibraryCompatibility(final ZeronLibraryIndex index) throws IOException {
        if (index.standardLibraryApiVersion() != StandardLibraryInfo.API_VERSION) {
            throw new IOException("Zeron library requires standard-library API version "
                    + index.standardLibraryApiVersion() + ", but this compiler provides version "
                    + StandardLibraryInfo.API_VERSION + ".");
        }
    }

    private static void writeDeclaration(final DataOutputStream output, final ExportedDeclaration declaration)
            throws IOException {
        switch (declaration) {
            case FunctionExport function -> {
                output.writeByte(1);
                output.writeUTF(function.qualifiedName());
                output.writeUTF(function.jvmOwner());
                writeOptionalString(output, function.namespaceName());
                writeFunction(output, function.signature(), new WriteContext());
                output.writeInt(function.minimumArity());
                output.writeBoolean(function.variadic());
                writeStrings(output, function.parameterNames());
                writeOptionalString(output, function.predicateEncoding());
                writeParameterEncodings(output, function.parameterEncodings());
                writeOptionalString(output, function.returnEncoding());
            }
            case ExtensionExport extension -> {
                output.writeByte(5);
                output.writeUTF(extension.qualifiedName());
                output.writeUTF(extension.jvmOwner());
                output.writeUTF(extension.namespaceName());
                final var context = new WriteContext();
                writeFunction(output, extension.signature(), context);
                writeType(output, extension.receiverType(), context);
                output.writeInt(extension.receiverTypeParameterCount());
                output.writeBoolean(extension.mutating());
                output.writeInt(extension.minimumArity());
                output.writeBoolean(extension.variadic());
                output.writeBoolean(extension.property());
                writeStrings(output, extension.parameterNames());
                writeParameterEncodings(output, extension.parameterEncodings());
            }
            case ModelExport model -> {
                output.writeByte(18);
                output.writeUTF(model.qualifiedName());
                output.writeUTF(model.implementationClassName());
                final var context = new WriteContext();
                output.writeUTF(model.contract().qualifiedName());
                output.writeInt(model.contract().typeArguments().size());
                for (final var type : model.contract().typeArguments()) writeType(output, type, context);
                writeType(output, model.targetType(), context);
                output.writeInt(model.fields().size());
                for (final var field : model.fields()) {
                    output.writeUTF(field.propertyId());
                    output.writeUTF(field.externalName());
                    output.writeInt(field.annotations().size());
                    for (final var annotation : field.annotations()) {
                        output.writeUTF(annotation.annotationQualifiedName());
                        output.writeInt(annotation.arguments().size());
                        for (final var argument : annotation.arguments()) {
                            output.writeUTF(argument.name());
                            writeAnnotationConstant(output, argument.value());
                        }
                    }
                }
                output.writeInt(model.assignments().size());
                for (final var assignment : model.assignments()) {
                    output.writeUTF(assignment.propertyName());
                    writeType(output, assignment.type(), context);
                }
            }
            case ValueExport value -> {
                output.writeByte(4);
                output.writeUTF(value.qualifiedName());
                output.writeUTF(value.jvmOwner());
                output.writeUTF(value.initializationOwner());
                writeOptionalString(output, value.namespaceName());
                writeType(output, value.type(), new WriteContext());
            }
            case ClassExport classExport -> {
                output.writeByte(2);
                output.writeUTF(classExport.qualifiedName());
                final var context = new WriteContext();
                writeTypeParameters(output, classExport.typeParameters(), context);
                output.writeInt(classExport.contracts().size());
                for (final var contract : classExport.contracts()) {
                    output.writeUTF(contract.qualifiedName());
                    output.writeInt(contract.typeArguments().size());
                    for (final var type : contract.typeArguments()) writeType(output, type, context);
                }
                output.writeBoolean(classExport.canonicalConstructorPublic());
                output.writeBoolean(classExport.canonicalConstructorOnce());
                output.writeBoolean(classExport.onceConstructors());
                output.writeBoolean(classExport.scopedConstructors());
                output.writeBoolean(classExport.immutable());
                output.writeBoolean(classExport.effect());
                output.writeInt(classExport.canonicalConstructorParameters().size());
                for (final var type : classExport.canonicalConstructorParameters()) writeType(output, type, context);
                writeStrings(output, classExport.canonicalConstructorParameterNames());
                output.writeInt(classExport.namedConstructors().size());
                for (final var constructor : classExport.namedConstructors()) {
                    output.writeUTF(constructor.name());
                    writeFunction(output, constructor.signature(), context);
                    output.writeBoolean(constructor.variadic());
                    writeStrings(output, constructor.parameterNames());
                }
                writeMethods(output, classExport.methods(), context);
                writeProperties(output, classExport.properties(), context);
                output.writeInt(classExport.patterns().size());
                for (final var pattern : classExport.patterns()) {
                    output.writeUTF(pattern.name());
                    output.writeBoolean(pattern.refutable());
                    output.writeInt(pattern.outputs().size());
                    for (final var outputParameter : pattern.outputs()) {
                        output.writeUTF(outputParameter.name());
                        writeType(output, outputParameter.type(), context);
                    }
                }
                output.writeInt(classExport.literalSuffixes().size());
                for (final var suffix : classExport.literalSuffixes()) {
                    output.writeUTF(suffix.name());
                    output.writeByte(suffix.origin().ordinal());
                    output.writeInt(suffix.factories().size());
                    for (final var factory : suffix.factories()) {
                        output.writeByte(factory.category().ordinal());
                        output.writeBoolean(factory.input() != null);
                        if (factory.input() != null)
                            output.writeByte(factory.input().ordinal());
                        output.writeBoolean(factory.signed());
                        output.writeUTF(factory.constructorName());
                    }
                }
                output.writeBoolean(classExport.dataClass());
                writeTypes(output, classExport.canonicalConstructorEffects(), context);
                output.writeBoolean(classExport.responseType() != null);
                if (classExport.responseType() != null) {
                    writeType(output, classExport.responseType(), context);
                }
                writeFields(output, classExport.fields(), context);
                writeImmutabilityFact(output, classExport.immutability(), context);
            }
            case EffectAliasExport alias -> {
                output.writeByte(19);
                output.writeUTF(alias.qualifiedName());
                writeTypes(output, alias.expansion(), new WriteContext());
            }
            case ContractExport contract -> {
                output.writeByte(3);
                output.writeUTF(contract.qualifiedName());
                final var context = new WriteContext();
                writeTypeParameters(output, contract.typeParameters(), context);
                output.writeInt(contract.requiredContracts().size());
                for (final var required : contract.requiredContracts()) {
                    output.writeUTF(required.qualifiedName());
                    output.writeInt(required.typeArguments().size());
                    for (final var type : required.typeArguments()) writeType(output, type, context);
                }
                writeMethods(output, contract.methods(), context);
                writeProperties(output, contract.properties(), context);
                output.writeBoolean(contract.sealed());
                output.writeBoolean(contract.higherKinded());
                output.writeInt(contract.permittedClasses().size());
                for (final var permitted : contract.permittedClasses()) {
                    output.writeUTF(permitted.qualifiedName());
                    output.writeInt(permitted.typeArguments().size());
                    for (final var type : permitted.typeArguments()) writeType(output, type, context);
                }
                writeImmutabilityFact(output, contract.immutability(), context);
            }
            case SumExport sum -> {
                output.writeByte(7);
                output.writeUTF(sum.qualifiedName());
                final var context = new WriteContext();
                writeTypeParameters(output, sum.typeParameters(), context);
                output.writeInt(sum.cases().size());
                for (final var sumCase : sum.cases()) {
                    output.writeUTF(sumCase.name());
                    writeTypeParameters(output, sumCase.typeParameters(), context);
                    output.writeInt(sumCase.payloads().size());
                    for (final var payload : sumCase.payloads()) {
                        output.writeUTF(payload.name());
                        writeType(output, payload.type(), context);
                    }
                }
                writeImmutabilityFact(output, sum.immutability(), context);
            }
            case ProductExport product -> {
                output.writeByte(8);
                output.writeUTF(product.qualifiedName());
                final var context = new WriteContext();
                writeTypeParameters(output, product.typeParameters(), context);
                output.writeInt(product.components().size());
                for (final var component : product.components()) {
                    output.writeUTF(component.name());
                    writeType(output, component.type(), context);
                }
                writeImmutabilityFact(output, product.immutability(), context);
            }
            case NewtypeExport newtype -> {
                output.writeByte(9);
                output.writeUTF(newtype.qualifiedName());
                final var context = new WriteContext();
                writeTypeParameters(output, newtype.typeParameters(), context);
                writeType(output, newtype.underlyingType(), context);
                output.writeBoolean(newtype.validated());
                output.writeUTF(newtype.predicateEncoding() == null ? "" : newtype.predicateEncoding());
                writeImmutabilityFact(output, newtype.immutability(), context);
            }
            case ExternalClassExport externalClass -> {
                output.writeByte(10);
                output.writeUTF(externalClass.qualifiedName());
                output.writeUTF(externalClass.javaBinaryName());
                final var context = new WriteContext();
                output.writeInt(externalClass.constructors().size());
                for (final var constructor : externalClass.constructors()) {
                    output.writeInt(constructor.parameterTypes().size());
                    for (final var type : constructor.parameterTypes()) writeType(output, type, context);
                    output.writeInt(constructor.exceptionMappings().size());
                    for (final var mapping : constructor.exceptionMappings()) {
                        output.writeUTF(mapping.exceptionType());
                        output.writeUTF(mapping.effectType());
                        output.writeUTF(mapping.constructorName());
                    }
                }
                output.writeInt(externalClass.methods().size());
                for (final var method : externalClass.methods()) {
                    writeFunction(output, method.signature(), context);
                    output.writeBoolean(method.isStatic());
                    output.writeBoolean(method.mutating());
                    output.writeInt(method.exceptionMappings().size());
                    for (final var mapping : method.exceptionMappings()) {
                        output.writeUTF(mapping.exceptionType());
                        output.writeUTF(mapping.effectType());
                        output.writeUTF(mapping.constructorName());
                    }
                }
                output.writeInt(externalClass.staticProperties().size());
                for (final var property : externalClass.staticProperties()) {
                    output.writeUTF(property.name());
                    writeType(output, property.type(), context);
                }
            }
            case WitnessExport witness -> {
                output.writeByte(6);
                output.writeUTF(witness.qualifiedName());
                final var context = new WriteContext();
                writeTypeParameters(output, witness.typeParameters(), context);
                writeType(output, witness.contractType(), context);
                writeType(output, witness.targetType(), context);
                output.writeInt(witness.methods().size());
                for (final var method : witness.methods()) {
                    output.writeUTF(method.requirementName());
                    output.writeUTF(method.helperQualifiedName());
                    output.writeUTF(method.helperJvmOwner());
                    output.writeUTF(method.helperName());
                    writeType(output, method.methodSignature(), context);
                    writeType(output, method.helperType(), context);
                    output.writeInt(method.minimumArity());
                    output.writeInt(method.helperMinimumArity());
                    output.writeBoolean(method.variadic());
                    writeStrings(output, method.methodParameterNames());
                    output.writeBoolean(method.isStatic());
                }
                output.writeBoolean(witness.derived());
                output.writeBoolean(witness.higherKinded());
                output.writeBoolean(witness.defaultWitness());
                output.writeInt(witness.requirements().size());
                for (final var requirement : witness.requirements()) {
                    writeType(output, requirement.contractType(), context);
                    writeType(output, requirement.targetType(), context);
                }
            }
            case DocumentationExport documentation -> {
                output.writeByte(15);
                output.writeUTF(documentation.qualifiedName());
                output.writeUTF(documentation.markdown());
            }
            case AnnotationDeclarationExport annotation -> {
                output.writeByte(16);
                output.writeUTF(annotation.qualifiedName());
                output.writeBoolean(annotation.isPublic());
                output.writeInt(annotation.targets().size());
                for (final var target : annotation.targets()) output.writeByte(target.ordinal());
                final var context = new WriteContext();
                output.writeInt(annotation.parameters().size());
                for (final var parameter : annotation.parameters()) {
                    output.writeUTF(parameter.name());
                    writeType(output, parameter.type(), context);
                    writeOptionalAnnotationConstant(output, parameter.defaultValue());
                }
            }
            case AnnotationApplicationExport annotation -> {
                output.writeByte(17);
                output.writeUTF(annotation.qualifiedName());
                output.writeUTF(annotation.packageName());
                output.writeByte(annotation.target().ordinal());
                output.writeUTF(annotation.targetName());
                writeOptionalString(output, annotation.signature());
                output.writeInt(annotation.parameterIndex());
                output.writeUTF(annotation.annotationQualifiedName());
                output.writeInt(annotation.arguments().size());
                for (final var argument : annotation.arguments()) {
                    output.writeUTF(argument.name());
                    writeAnnotationConstant(output, argument.value());
                }
            }
        }
    }

    private static ExportedDeclaration readDeclaration(
            final DataInputStream input, final int version, final ReadScopeIds scopeIds) throws IOException {
        return switch (input.readUnsignedByte()) {
            case 1 -> {
                final var qualifiedName = input.readUTF();
                final var jvmOwner = input.readUTF();
                final var namespaceName = readOptionalString(input);
                final var signature = readFunction(input, new ReadContext(scopeIds));
                final var minimumArity = input.readInt();
                final var variadic = input.readBoolean();
                final var parameterNames =
                        version >= SCHEMA_WITH_PREDICATE_ENCODING ? readStrings(input) : List.<String>of();
                final var predicateEncoding =
                        version >= SCHEMA_WITH_PREDICATE_ENCODING ? readOptionalString(input) : null;
                final var parameterEncodings =
                        version >= SCHEMA_WITH_PARAMETER_REFINEMENTS ? readParameterEncodings(input) : null;
                final var returnEncoding = version >= SCHEMA_WITH_RETURN_REFINEMENTS ? readOptionalString(input) : null;
                yield new FunctionExport(
                        qualifiedName,
                        jvmOwner,
                        namespaceName,
                        signature,
                        minimumArity,
                        variadic,
                        parameterNames,
                        predicateEncoding,
                        parameterEncodings,
                        returnEncoding);
            }
            case 15 -> new DocumentationExport(input.readUTF(), input.readUTF());
            case 16 -> {
                final var name = input.readUTF();
                final var isPublic = input.readBoolean();
                final var targets = new ArrayList<AnnotationTarget>();
                final var targetValues = AnnotationTarget.values();
                for (int i = 0, count = readCount(input); i < count; i++) {
                    final var ordinal = input.readUnsignedByte();
                    if (ordinal >= targetValues.length) throw new IOException("Invalid annotation target.");
                    targets.add(targetValues[ordinal]);
                }
                final var context = new ReadContext(scopeIds);
                final var parameters = new ArrayList<AnnotationParameterExport>();
                for (int i = 0, count = readCount(input); i < count; i++) {
                    final var parameterName = input.readUTF();
                    final var type = readType(input, context);
                    parameters.add(
                            new AnnotationParameterExport(parameterName, type, readOptionalAnnotationConstant(input)));
                }
                yield new AnnotationDeclarationExport(name, isPublic, targets, parameters);
            }
            case 17 -> {
                final var name = input.readUTF();
                final var packageName = input.readUTF();
                final var targetOrdinal = input.readUnsignedByte();
                final var targets = AnnotationTarget.values();
                if (targetOrdinal >= targets.length) throw new IOException("Invalid annotation target.");
                final var targetName = input.readUTF();
                final var signature = readOptionalString(input);
                final var parameterIndex = input.readInt();
                final var annotationName = input.readUTF();
                final var arguments = new ArrayList<AnnotationArgumentExport>();
                for (int i = 0, count = readCount(input); i < count; i++) {
                    arguments.add(new AnnotationArgumentExport(input.readUTF(), readAnnotationConstant(input)));
                }
                yield new AnnotationApplicationExport(
                        name,
                        packageName,
                        targets[targetOrdinal],
                        targetName,
                        signature,
                        parameterIndex,
                        annotationName,
                        arguments);
            }
            case 5 -> {
                final var name = input.readUTF();
                final var owner = input.readUTF();
                final var namespace = input.readUTF();
                final var context = new ReadContext(scopeIds);
                final var signature = readFunction(input, context);
                final var receiverType = readType(input, context);
                final var receiverTypeParameterCount = input.readInt();
                final var mutating = input.readBoolean();
                final var minimumArity = input.readInt();
                final var variadic = input.readBoolean();
                final var property = input.readBoolean();
                final var parameterNames = readStrings(input);
                final var parameterEncodings =
                        version >= SCHEMA_WITH_PARAMETER_REFINEMENTS ? readParameterEncodings(input) : null;
                yield new ExtensionExport(
                        name,
                        owner,
                        namespace,
                        receiverType,
                        receiverTypeParameterCount,
                        signature,
                        mutating,
                        minimumArity,
                        variadic,
                        property,
                        parameterNames,
                        parameterEncodings);
            }
            case 18 -> {
                final var name = input.readUTF();
                final var implementationClassName = input.readUTF();
                final var context = new ReadContext(scopeIds);
                final var contractName = input.readUTF();
                final var contractArguments = new ArrayList<TypeDescriptor>();
                for (int i = 0, count = readCount(input); i < count; i++) {
                    contractArguments.add(readType(input, context));
                }
                final var targetType = readType(input, context);
                final var fields = new ArrayList<ModelFieldExport>();
                for (int i = 0, count = readCount(input); i < count; i++) {
                    final var propertyId = input.readUTF();
                    final var externalName = input.readUTF();
                    final var annotations = new ArrayList<ModelFieldAnnotationExport>();
                    if (version >= 20) {
                        for (int a = 0, annotationCount = readCount(input); a < annotationCount; a++) {
                            final var annotationName = input.readUTF();
                            final var arguments = new ArrayList<AnnotationArgumentExport>();
                            for (int g = 0, argumentCount = readCount(input); g < argumentCount; g++) {
                                arguments.add(
                                        new AnnotationArgumentExport(input.readUTF(), readAnnotationConstant(input)));
                            }
                            annotations.add(new ModelFieldAnnotationExport(annotationName, arguments));
                        }
                    }
                    fields.add(new ModelFieldExport(propertyId, externalName, annotations));
                }
                final var assignments = new ArrayList<ModelAssignmentExport>();
                for (int i = 0, count = readCount(input); i < count; i++) {
                    assignments.add(new ModelAssignmentExport(input.readUTF(), readType(input, context)));
                }
                yield new ModelExport(
                        name,
                        implementationClassName,
                        targetType,
                        new ContractUseExport(contractName, contractArguments),
                        fields,
                        assignments);
            }
            case 4 ->
                new ValueExport(
                        input.readUTF(),
                        input.readUTF(),
                        input.readUTF(),
                        readOptionalString(input),
                        readType(input, new ReadContext(scopeIds)));
            case 2 -> {
                final var name = input.readUTF();
                final var context = new ReadContext(scopeIds);
                final var typeParameters = readTypeParameters(input, context);
                final var contracts = new ArrayList<ContractUseExport>();
                for (int i = 0, count = readCount(input); i < count; i++) {
                    final var contractName = input.readUTF();
                    final var arguments = new ArrayList<TypeDescriptor>();
                    for (int j = 0, argumentCount = readCount(input); j < argumentCount; j++) {
                        arguments.add(readType(input, context));
                    }
                    contracts.add(new ContractUseExport(contractName, arguments));
                }
                final var canonicalPublic = input.readBoolean();
                final var canonicalOnce = version >= SCHEMA_WITH_CONSTRUCTOR_ONCE && input.readBoolean();
                final var onceConstructors = version >= SCHEMA_WITH_CLASS_CONSTRUCTOR_MODES && input.readBoolean();
                final var scopedConstructors = version >= SCHEMA_WITH_CLASS_CONSTRUCTOR_MODES && input.readBoolean();
                final var immutable = version >= SCHEMA_WITH_CLASS_IMMUTABLE_COMMITMENT && input.readBoolean();
                final var effect = input.readBoolean();
                final var constructorParameters = new ArrayList<TypeDescriptor>();
                for (int i = 0, count = readCount(input); i < count; i++) {
                    constructorParameters.add(readType(input, context));
                }
                final var constructorParameterNames = readStrings(input);
                final var constructors = new ArrayList<NamedConstructorExport>();
                for (int i = 0, count = readCount(input); i < count; i++) {
                    final var constructorName = input.readUTF();
                    final var signature = readFunction(input, context);
                    final var variadic = input.readBoolean();
                    constructors.add(
                            new NamedConstructorExport(constructorName, signature, variadic, readStrings(input)));
                }
                final var methods = readMethods(input, context);
                final var properties = readProperties(input, context);
                final var patterns = new ArrayList<PatternExport>();
                final var patternCount = readCount(input);
                for (int i = 0; i < patternCount; i++) {
                    final var patternName = input.readUTF();
                    final var refutable = input.readBoolean();
                    final var outputCount = readCount(input);
                    final var outputs = new ArrayList<PatternOutputExport>();
                    for (int j = 0; j < outputCount; j++) {
                        outputs.add(new PatternOutputExport(input.readUTF(), readType(input, context)));
                    }
                    patterns.add(new PatternExport(patternName, outputs, refutable));
                }
                final var literalSuffixes = new ArrayList<LiteralSuffixExport>();
                for (int i = 0, count = readCount(input); i < count; i++) {
                    final var suffixName = input.readUTF();
                    final var originOrdinal = input.readUnsignedByte();
                    final var origins = LiteralSuffixOrigin.values();
                    if (originOrdinal >= origins.length) {
                        throw new IOException("Invalid literal suffix provider origin.");
                    }
                    final var factories = new ArrayList<LiteralSuffixFactoryExport>();
                    for (int j = 0, factoryCount = readCount(input); j < factoryCount; j++) {
                        final var categoryOrdinal = input.readUnsignedByte();
                        final var categories = LiteralSuffixCategory.values();
                        if (categoryOrdinal >= categories.length) {
                            throw new IOException("Invalid literal suffix category.");
                        }
                        final var hasInput = input.readBoolean();
                        final var inputs = LiteralSuffixInput.values();
                        final var inputForm = hasInput ? inputs[input.readUnsignedByte()] : null;
                        factories.add(new LiteralSuffixFactoryExport(
                                categories[categoryOrdinal], inputForm, input.readBoolean(), input.readUTF()));
                    }
                    literalSuffixes.add(new LiteralSuffixExport(suffixName, origins[originOrdinal], factories));
                }
                final var dataClass = input.readBoolean();
                final var constructorEffects = readTypes(input, context);
                final var responseType = version >= 17 && input.readBoolean() ? readType(input, context) : null;
                final var fields = version >= 22 ? readFields(input, context) : List.<FieldExport>of();
                final var immutability = version >= 22 ? readImmutabilityFact(input, context) : null;
                if (onceConstructors && !canonicalOnce) {
                    throw new IOException("Inconsistent API index: 'once class' '" + name
                            + "' canonical constructor must be 'once'.");
                }
                if (onceConstructors
                        && constructors.stream()
                                .anyMatch(
                                        constructor -> !constructor.signature().onceResult())) {
                    throw new IOException(
                            "Inconsistent API index: 'once class' '" + name + "' named constructor must be 'once'.");
                }
                yield new ClassExport(
                        name,
                        typeParameters,
                        contracts,
                        constructorParameters,
                        constructorParameterNames,
                        canonicalPublic,
                        effect,
                        constructors,
                        methods,
                        properties,
                        patterns,
                        literalSuffixes,
                        dataClass,
                        constructorEffects,
                        responseType,
                        fields,
                        immutability,
                        canonicalOnce,
                        onceConstructors,
                        scopedConstructors,
                        immutable);
            }
            case 19 -> {
                final var name = input.readUTF();
                yield new EffectAliasExport(name, readTypes(input, new ReadContext(scopeIds)));
            }
            case 3 -> {
                final var name = input.readUTF();
                final var context = new ReadContext(scopeIds);
                final var typeParameters = readTypeParameters(input, context);
                final var requiredContracts = new ArrayList<ContractUseExport>();
                for (int i = 0, count = readCount(input); i < count; i++) {
                    final var requiredName = input.readUTF();
                    final var arguments = new ArrayList<TypeDescriptor>();
                    for (int j = 0, argumentCount = readCount(input); j < argumentCount; j++) {
                        arguments.add(readType(input, context));
                    }
                    requiredContracts.add(new ContractUseExport(requiredName, arguments));
                }
                final var methods = readMethods(input, context);
                final var properties = readProperties(input, context);
                final var sealed = input.readBoolean();
                final var higherKinded = input.readBoolean();
                final var permitted = new ArrayList<ContractUseExport>();
                for (int i = 0, count = readCount(input); i < count; i++) {
                    final var permittedName = input.readUTF();
                    final var arguments = new ArrayList<TypeDescriptor>();
                    for (int j = 0, argumentCount = readCount(input); j < argumentCount; j++) {
                        arguments.add(readType(input, context));
                    }
                    permitted.add(new ContractUseExport(permittedName, arguments));
                }
                final var immutability = version >= 22 ? readImmutabilityFact(input, context) : null;
                yield new ContractExport(
                        name,
                        typeParameters,
                        requiredContracts,
                        methods,
                        properties,
                        sealed,
                        higherKinded,
                        permitted,
                        immutability);
            }
            case 7 -> {
                final var name = input.readUTF();
                final var context = new ReadContext(scopeIds);
                final var typeParameters = readTypeParameters(input, context);
                final var cases = new ArrayList<SumCaseExport>();
                for (int i = 0, count = readCount(input); i < count; i++) {
                    final var caseName = input.readUTF();
                    final var caseTypeParameters = READ_VERSION.get() >= 16
                            ? readTypeParameters(input, context)
                            : List.<TypeParameterDescriptor>of();
                    final var payloads = new ArrayList<SumPayloadExport>();
                    for (int j = 0, payloadCount = readCount(input); j < payloadCount; j++) {
                        payloads.add(new SumPayloadExport(input.readUTF(), readType(input, context)));
                    }
                    cases.add(new SumCaseExport(caseName, caseTypeParameters, payloads));
                }
                final var immutability = version >= 22 ? readImmutabilityFact(input, context) : null;
                yield new SumExport(name, typeParameters, cases, immutability);
            }
            case 8 -> {
                final var name = input.readUTF();
                final var context = new ReadContext(scopeIds);
                final var typeParameters = readTypeParameters(input, context);
                final var components = new ArrayList<ProductComponentExport>();
                for (int i = 0, count = readCount(input); i < count; i++) {
                    components.add(new ProductComponentExport(input.readUTF(), readType(input, context)));
                }
                final var immutability = version >= 22 ? readImmutabilityFact(input, context) : null;
                yield new ProductExport(name, typeParameters, components, immutability);
            }
            case 9 -> {
                final var name = input.readUTF();
                final var context = new ReadContext(scopeIds);
                final var typeParameters = READ_VERSION.get() >= 15
                        ? readTypeParameters(input, context)
                        : List.<TypeParameterDescriptor>of();
                final var underlying = readType(input, context);
                final var validated = input.readBoolean();
                final var predicate = READ_VERSION.get() >= 19 ? input.readUTF() : "";
                final var immutability = version >= 22 ? readImmutabilityFact(input, context) : null;
                yield new NewtypeExport(
                        name,
                        typeParameters,
                        underlying,
                        validated,
                        predicate.isEmpty() ? null : predicate,
                        immutability);
            }
            case 10 -> {
                final var name = input.readUTF();
                final var javaBinaryName = input.readUTF();
                final var context = new ReadContext(scopeIds);
                final var constructors = new ArrayList<ExternalConstructorExport>();
                for (int i = 0, count = readCount(input); i < count; i++) {
                    final var parameterTypes = new ArrayList<TypeDescriptor>();
                    for (int j = 0, parameterCount = readCount(input); j < parameterCount; j++) {
                        parameterTypes.add(readType(input, context));
                    }
                    final var exceptionMappings = new ArrayList<ExternalExceptionMappingExport>();
                    for (int j = 0, mappingCount = readCount(input); j < mappingCount; j++) {
                        exceptionMappings.add(
                                new ExternalExceptionMappingExport(input.readUTF(), input.readUTF(), input.readUTF()));
                    }
                    constructors.add(new ExternalConstructorExport(parameterTypes, exceptionMappings));
                }
                final var methods = new ArrayList<ExternalMethodExport>();
                for (int i = 0, count = readCount(input); i < count; i++) {
                    final var signature = readFunction(input, context);
                    final var isStatic = input.readBoolean();
                    final var mutating = input.readBoolean();
                    final var exceptionMappings = new ArrayList<ExternalExceptionMappingExport>();
                    for (int j = 0, mappingCount = readCount(input); j < mappingCount; j++) {
                        exceptionMappings.add(
                                new ExternalExceptionMappingExport(input.readUTF(), input.readUTF(), input.readUTF()));
                    }
                    methods.add(new ExternalMethodExport(signature, isStatic, mutating, exceptionMappings));
                }
                final var properties = new ArrayList<ExternalStaticPropertyExport>();
                for (int i = 0, count = readCount(input); i < count; i++) {
                    properties.add(new ExternalStaticPropertyExport(input.readUTF(), readType(input, context)));
                }
                yield new ExternalClassExport(name, javaBinaryName, constructors, methods, properties);
            }
            case 6 -> {
                final var name = input.readUTF();
                final var context = new ReadContext(scopeIds);
                final var typeParameters = readTypeParameters(input, context);
                final var contractType = readType(input, context);
                final var targetType = readType(input, context);
                final var methods = new ArrayList<WitnessMethodExport>();
                for (int i = 0, count = readCount(input); i < count; i++) {
                    methods.add(new WitnessMethodExport(
                            input.readUTF(),
                            input.readUTF(),
                            input.readUTF(),
                            input.readUTF(),
                            (FunctionDescriptor) readType(input, context),
                            (FunctionDescriptor) readType(input, context),
                            input.readInt(),
                            input.readInt(),
                            input.readBoolean(),
                            readStrings(input),
                            input.readBoolean()));
                }
                final var derived = input.readBoolean();
                final var higherKinded = input.readBoolean();
                final var defaultWitness = input.readBoolean();
                final var requirements = new ArrayList<WitnessRequirementExport>();
                for (int i = 0, count = readCount(input); i < count; i++) {
                    requirements.add(new WitnessRequirementExport(readType(input, context), readType(input, context)));
                }
                yield new WitnessExport(
                        name,
                        typeParameters,
                        contractType,
                        targetType,
                        methods,
                        derived,
                        higherKinded,
                        requirements,
                        defaultWitness);
            }
            default -> throw new IOException("Unknown declaration kind in Zeron library index.");
        };
    }

    private static void writeFields(
            final DataOutputStream output, final List<FieldExport> fields, final WriteContext context)
            throws IOException {
        output.writeInt(fields.size());
        for (final var field : fields) {
            output.writeUTF(field.name());
            writeType(output, field.type(), context);
            output.writeBoolean(field.readOnly());
        }
    }

    private static List<FieldExport> readFields(final DataInputStream input, final ReadContext context)
            throws IOException {
        final var fields = new ArrayList<FieldExport>();
        for (int i = 0, count = readCount(input); i < count; i++) {
            fields.add(new FieldExport(input.readUTF(), readType(input, context), input.readBoolean()));
        }
        return List.copyOf(fields);
    }

    private static void writeImmutabilityFact(
            final DataOutputStream output, final ImmutabilityFactExport fact, final WriteContext context)
            throws IOException {
        if (fact == null) {
            output.writeBoolean(false);
            return;
        }
        output.writeBoolean(true);
        output.writeInt(ZeronVersions.IMMUTABILITY_FACT_VERSION);
        output.writeByte(fact.state().ordinal());
        output.writeInt(fact.requirements().size());
        for (final var requirement : fact.requirements()) {
            switch (requirement) {
                case ParameterRequirementExport parameter -> {
                    output.writeByte(0);
                    output.writeInt(parameter.index());
                }
                case ExternalRequirementExport external -> {
                    output.writeByte(1);
                    writeType(output, external.type(), context);
                }
            }
        }
    }

    private static ImmutabilityFactExport readImmutabilityFact(final DataInputStream input, final ReadContext context)
            throws IOException {
        if (!input.readBoolean()) return null;
        final var factVersion = input.readInt();
        final var stateOrdinal = input.readUnsignedByte();
        final var states = ImmutabilityState.values();
        if (stateOrdinal >= states.length) throw new IOException("Invalid immutability state.");
        final var requirements = new ArrayList<ImmutabilityRequirementExport>();
        for (int i = 0, count = readCount(input); i < count; i++) {
            final var kind = input.readUnsignedByte();
            if (kind == 0) requirements.add(new ParameterRequirementExport(input.readInt()));
            else if (kind == 1) requirements.add(new ExternalRequirementExport(readType(input, context)));
            else throw new IOException("Invalid immutability requirement kind.");
        }
        if (factVersion != ZeronVersions.IMMUTABILITY_FACT_VERSION) return null;
        return new ImmutabilityFactExport(states[stateOrdinal], requirements);
    }

    /// Public nominal types this index defines. Consumers never derive these types from their
    /// reconstructed declarations; a missing fact reads as "not immutable".
    public java.util.Set<String> exportedNominalNames() {
        final var names = new java.util.LinkedHashSet<String>();
        for (final var declaration : declarations) {
            switch (declaration) {
                case ClassExport exported -> names.add(exported.qualifiedName());
                case ContractExport exported -> names.add(exported.qualifiedName());
                case SumExport exported -> names.add(exported.qualifiedName());
                case ProductExport exported -> names.add(exported.qualifiedName());
                case NewtypeExport exported -> names.add(exported.qualifiedName());
                default -> {}
            }
        }
        return java.util.Set.copyOf(names);
    }

    public static java.util.Set<String> exportedNominalNamesOf(final List<ZeronLibraryIndex> libraries) {
        final var names = new java.util.LinkedHashSet<String>();
        for (final var library : libraries) names.addAll(library.exportedNominalNames());
        return java.util.Set.copyOf(names);
    }

    /// Pinned deep-immutability facts from this index, keyed by qualified name. Absent facts stay
    /// absent: consumers treat them as "not immutable", never as an assertion.
    public Map<String, ImmutabilityFactExport> immutabilityFactsByQualifiedName() {
        final var facts = new LinkedHashMap<String, ImmutabilityFactExport>();
        for (final var declaration : declarations) {
            switch (declaration) {
                case ClassExport exported
                when exported.immutability() != null -> facts.put(exported.qualifiedName(), exported.immutability());
                case ContractExport exported
                when exported.immutability() != null -> facts.put(exported.qualifiedName(), exported.immutability());
                case SumExport exported
                when exported.immutability() != null -> facts.put(exported.qualifiedName(), exported.immutability());
                case ProductExport exported
                when exported.immutability() != null -> facts.put(exported.qualifiedName(), exported.immutability());
                case NewtypeExport exported
                when exported.immutability() != null -> facts.put(exported.qualifiedName(), exported.immutability());
                default -> {}
            }
        }
        return Map.copyOf(facts);
    }

    public static Map<String, ImmutabilityFactExport> immutabilityFactsOf(final List<ZeronLibraryIndex> libraries) {
        final var facts = new LinkedHashMap<String, ImmutabilityFactExport>();
        for (final var library : libraries) {
            facts.putAll(library.immutabilityFactsByQualifiedName());
        }
        return Map.copyOf(facts);
    }

    private static void writeMethods(
            final DataOutputStream output, final List<MethodExport> methods, final WriteContext context)
            throws IOException {
        output.writeInt(methods.size());
        for (final var method : methods) {
            output.writeUTF(method.name());
            output.writeBoolean(method.isStatic());
            output.writeBoolean(method.mutating());
            output.writeBoolean(method.defaultMethod());
            output.writeInt(method.minimumArity());
            output.writeBoolean(method.variadic());
            writeStrings(output, method.parameterNames());
            writeFunction(output, method.signature(), context);
            writeParameterEncodings(output, method.parameterEncodings());
            writeOptionalString(output, method.returnEncoding());
        }
    }

    private static List<MethodExport> readMethods(final DataInputStream input, final ReadContext context)
            throws IOException {
        final var methods = new ArrayList<MethodExport>();
        for (int i = 0, count = readCount(input); i < count; i++) {
            final var name = input.readUTF();
            final var isStatic = input.readBoolean();
            final var mutating = input.readBoolean();
            final var defaultMethod = input.readBoolean();
            final var minimumArity = input.readInt();
            final var variadic = input.readBoolean();
            final var parameterNames = readStrings(input);
            final var signature = readFunction(input, context);
            final var parameterEncodings =
                    READ_VERSION.get() >= SCHEMA_WITH_PARAMETER_REFINEMENTS ? readParameterEncodings(input) : null;
            final var returnEncoding =
                    READ_VERSION.get() >= SCHEMA_WITH_RETURN_REFINEMENTS ? readOptionalString(input) : null;
            methods.add(new MethodExport(
                    name,
                    signature,
                    mutating,
                    defaultMethod,
                    minimumArity,
                    variadic,
                    parameterNames,
                    isStatic,
                    parameterEncodings,
                    returnEncoding));
        }
        return methods;
    }

    private static void writeProperties(
            final DataOutputStream output, final List<PropertyExport> properties, final WriteContext context)
            throws IOException {
        output.writeInt(properties.size());
        for (final var property : properties) {
            output.writeUTF(property.name());
            output.writeBoolean(property.mutating());
            output.writeBoolean(property.borrow());
            writeType(output, property.type(), context);
        }
    }

    private static List<PropertyExport> readProperties(final DataInputStream input, final ReadContext context)
            throws IOException {
        final var properties = new ArrayList<PropertyExport>();
        for (int i = 0, count = readCount(input); i < count; i++) {
            final var name = input.readUTF();
            final var mutating = input.readBoolean();
            final var borrow = input.readBoolean();
            properties.add(new PropertyExport(name, readType(input, context), mutating, borrow));
        }
        return List.copyOf(properties);
    }

    private static void writeFunction(
            final DataOutputStream output, final FunctionDescriptor function, final WriteContext context)
            throws IOException {
        output.writeUTF(function.name());
        writeTypeParameters(output, function.typeParameters(), context);
        output.writeBoolean(function.receiverType() != null);
        if (function.receiverType() != null) writeType(output, function.receiverType(), context);
        writeType(output, function.returnType(), context);
        output.writeInt(function.parameters().size());
        for (final var parameter : function.parameters()) writeType(output, parameter, context);
        output.writeInt(function.raisedEffects().size());
        for (final var effect : function.raisedEffects()) writeType(output, effect, context);
        for (final var scoped : function.scopedParameterFlags()) output.writeBoolean(scoped);
        output.writeBoolean(function.scopedReceiver());
        output.writeBoolean(function.scopedResult());
        // ZEP-0236: one byte per parameter encodes the mode in the low bits and the `borrow once`
        // element-view marker in bit 4. The scoped flags stay separate because scoping is orthogonal.
        for (int i = 0; i < function.parameters().size(); i++) {
            final var encoded = function.parameterMode(i).ordinal() | (function.isBorrowOnceParameter(i) ? 0x10 : 0);
            output.writeByte(encoded);
        }
        output.writeBoolean(function.onceReceiver());
        output.writeBoolean(function.onceResult());
        output.writeBoolean(function.borrowReceiver());
    }

    private static FunctionDescriptor readFunction(final DataInputStream input, final ReadContext context)
            throws IOException {
        final var name = input.readUTF();
        final var typeParameters = readTypeParameters(input, context);
        final var receiverType = input.readBoolean() ? readType(input, context) : null;
        final var returnType = readType(input, context);
        final var parameters = new ArrayList<TypeDescriptor>();
        for (int i = 0, count = readCount(input); i < count; i++) parameters.add(readType(input, context));
        final var effects = new ArrayList<TypeDescriptor>();
        for (int i = 0, count = readCount(input); i < count; i++) effects.add(readType(input, context));
        final var scopedParameters = new ArrayList<Boolean>();
        for (int i = 0; i < parameters.size(); i++) scopedParameters.add(input.readBoolean());
        final var scopedReceiver = input.readBoolean();
        final var scopedResult = input.readBoolean();
        return readFunctionTail(
                input,
                name,
                receiverType,
                returnType,
                parameters,
                typeParameters,
                effects,
                scopedParameters,
                scopedReceiver,
                scopedResult);
    }

    /// Reads the mode bytes and receiver flags with a per-parameter mode enumeration.
    private static FunctionDescriptor readFunctionTail(
            final DataInputStream input,
            final String name,
            final TypeDescriptor receiverType,
            final TypeDescriptor returnType,
            final List<TypeDescriptor> parameters,
            final List<TypeParameterDescriptor> typeParameters,
            final List<TypeDescriptor> effects,
            final List<Boolean> scopedParameters,
            final boolean scopedReceiver,
            final boolean scopedResult)
            throws IOException {
        final var modes = new ArrayList<ParameterMode>();
        final var borrowOnce = new ArrayList<Boolean>();
        for (int i = 0; i < parameters.size(); i++) {
            final var encoded = input.readUnsignedByte();
            final var ordinal = encoded & 0x0F;
            modes.add(
                    ordinal < ParameterMode.values().length ? ParameterMode.values()[ordinal] : ParameterMode.ORDINARY);
            borrowOnce.add((encoded & 0x10) != 0);
        }
        final var onceParameters =
                modes.stream().map(mode -> mode == ParameterMode.ONCE).toList();
        final var onceReceiver = input.readBoolean();
        final var onceResult = input.readBoolean();
        final var borrowReceiver = input.readBoolean();
        final var function = receiverType == null
                ? TypeDescriptor.functionWithEffectsOf(name, returnType, parameters, typeParameters, effects)
                : TypeDescriptor.receiverFunctionOf(
                        name, receiverType, returnType, parameters, typeParameters, effects);
        return function.withScopedSignature(scopedParameters, scopedReceiver, scopedResult)
                .withAffinitySignature(onceParameters, onceReceiver, onceResult, borrowReceiver)
                .withParameterModes(modes, borrowOnce);
    }

    private static void writeTypeParameters(
            final DataOutputStream output, final List<TypeParameterDescriptor> parameters, final WriteContext context)
            throws IOException {
        output.writeInt(parameters.size());
        for (final var parameter : parameters) {
            output.writeUTF(parameter.name());
            output.writeInt(context.wireScope(parameter.scopeId()));
            output.writeBoolean(parameter.isHigherKinded());
            output.writeByte(parameter.variance().ordinal());
            output.writeBoolean(parameter.admitsNullableArguments());
            output.writeBoolean(parameter.isEffectKind());
            output.writeBoolean(parameter.isEffectRowKind());
            output.writeBoolean(parameter.admitsMutableArguments());
            output.writeBoolean(parameter.isReified());
            output.writeBoolean(parameter.admitsImmutableArguments());
            output.writeBoolean(parameter.isStoredExistential());
            output.writeBoolean(parameter.admitsScopedArguments());
            output.writeBoolean(parameter.admitsOnceArguments());
        }
        for (final var parameter : parameters) {
            output.writeInt(parameter.bounds().size());
            for (final var bound : parameter.bounds()) writeType(output, bound, context);
            for (int index = 0; index < parameter.bounds().size(); index++) {
                output.writeBoolean(parameter.isCanonicalBound(index));
            }
        }
        if (VERSION >= SCHEMA_WITH_WITNESS_INDEXES) {
            for (final var parameter : parameters) {
                output.writeInt(parameter.witnessBinders().size());
                for (final var binder : parameter.witnessBinders()) {
                    output.writeUTF(binder.name());
                    output.writeInt(binder.boundIndex());
                    output.writeBoolean(binder.isCanonical());
                    writeType(output, binder.contract(), context);
                }
            }
        }
    }

    private static List<TypeParameterDescriptor> readTypeParameters(
            final DataInputStream input, final ReadContext context) throws IOException {
        final var count = readCount(input);
        final var names = new ArrayList<String>(count);
        final var scopes = new ArrayList<Integer>(count);
        final var higherKinded = new ArrayList<Boolean>(count);
        final var variances = new ArrayList<TypeParameterDescriptor.Variance>(count);
        final var nullableArguments = new ArrayList<Boolean>(count);
        final var effectKinds = new ArrayList<Boolean>(count);
        final var effectRowKinds = new ArrayList<Boolean>(count);
        final var mutableArguments = new ArrayList<Boolean>(count);
        final var reified = new ArrayList<Boolean>(count);
        final var immutableArguments = new ArrayList<Boolean>(count);
        final var stored = new ArrayList<Boolean>(count);
        final var scopedArguments = new ArrayList<Boolean>(count);
        final var onceArguments = new ArrayList<Boolean>(count);
        final var parameters = new ArrayList<TypeParameterDescriptor>(count);
        for (int i = 0; i < count; i++) {
            names.add(input.readUTF());
            scopes.add(input.readInt());
            higherKinded.add(input.readBoolean());
            final var varianceOrdinal = input.readUnsignedByte();
            final var availableVariances = TypeParameterDescriptor.Variance.values();
            if (varianceOrdinal >= availableVariances.length) {
                throw new IOException("Invalid generic type-parameter variance.");
            }
            variances.add(availableVariances[varianceOrdinal]);
            nullableArguments.add(input.readBoolean());
            effectKinds.add(input.readBoolean());
            effectRowKinds.add(input.readBoolean());
            mutableArguments.add(input.readBoolean());
            reified.add(input.readBoolean());
            immutableArguments.add(input.readBoolean());
            stored.add(READ_VERSION.get() >= 14 && input.readBoolean());
            scopedArguments.add(READ_VERSION.get() >= 25 && input.readBoolean());
            onceArguments.add(READ_VERSION.get() >= 25 && input.readBoolean());
        }
        for (int i = 0; i < count; i++) {
            final var parameter = new TypeParameterDescriptor(
                    context.runtimeScope(scopes.get(i)),
                    names.get(i),
                    List.of(),
                    higherKinded.get(i),
                    variances.get(i),
                    nullableArguments.get(i),
                    effectKinds.get(i),
                    effectRowKinds.get(i),
                    mutableArguments.get(i),
                    reified.get(i));
            if (immutableArguments.get(i)
                    && !mutableArguments.get(i)
                    && !effectKinds.get(i)
                    && !effectRowKinds.get(i)) {
                parameter.markImmutableArguments();
            }
            if (stored.get(i)) parameter.markStoredExistential();
            if (scopedArguments.get(i)) parameter.markScopedArguments();
            if (onceArguments.get(i)) parameter.markOnceArguments();
            parameters.add(parameter);
            context.parameters.put(new WireTypeParameter(scopes.get(i), names.get(i)), parameter);
        }
        for (int i = 0; i < count; i++) {
            final var bounds = new ArrayList<TypeDescriptor>();
            for (int boundIndex = 0, boundCount = readCount(input); boundIndex < boundCount; boundIndex++) {
                bounds.add(readType(input, context));
            }
            final var canonicalFlags = new ArrayList<Boolean>();
            if (READ_VERSION.get() >= SCHEMA_WITH_CANONICAL_BOUNDS) {
                for (int boundIndex = 0; boundIndex < bounds.size(); boundIndex++) {
                    canonicalFlags.add(input.readBoolean());
                }
            }
            if (!bounds.isEmpty()) {
                final var old = parameters.get(i);
                final var parameter = new TypeParameterDescriptor(
                        old.scopeId(),
                        old.name(),
                        bounds,
                        old.isHigherKinded(),
                        old.variance(),
                        old.admitsNullableArguments(),
                        old.isEffectKind(),
                        old.isEffectRowKind(),
                        old.admitsMutableArguments(),
                        old.isReified());
                parameter.initializeCanonicalBounds(canonicalFlags);
                if (old.admitsImmutableArguments()) parameter.markImmutableArguments();
                if (old.isStoredExistential()) parameter.markStoredExistential();
                if (old.admitsScopedArguments()) parameter.markScopedArguments();
                if (old.admitsOnceArguments()) parameter.markOnceArguments();
                parameters.set(i, parameter);
                context.parameters.put(new WireTypeParameter(scopes.get(i), names.get(i)), parameter);
            }
        }
        if (READ_VERSION.get() >= SCHEMA_WITH_WITNESS_INDEXES) {
            for (int i = 0; i < count; i++) {
                final var binders = new ArrayList<WitnessBinder>();
                for (int binderIndex = 0, binderCount = readCount(input); binderIndex < binderCount; binderIndex++) {
                    final var binderName = input.readUTF();
                    final var boundIndex = input.readInt();
                    final var canonical = input.readBoolean();
                    final var contract = readType(input, context);
                    binders.add(new WitnessBinder(binderName, contract, canonical, boundIndex));
                }
                parameters.get(i).initializeWitnessBinders(binders);
            }
        }
        return List.copyOf(parameters);
    }

    private static void writeTypes(
            final DataOutputStream output, final List<TypeDescriptor> types, final WriteContext context)
            throws IOException {
        output.writeInt(types.size());
        for (final var type : types) writeType(output, type, context);
    }

    private static List<TypeDescriptor> readTypes(final DataInputStream input, final ReadContext context)
            throws IOException {
        final var types = new ArrayList<TypeDescriptor>();
        for (int i = 0, count = readCount(input); i < count; i++) {
            types.add(readType(input, context));
        }
        return List.copyOf(types);
    }

    private static void writeType(final DataOutputStream output, final TypeDescriptor type, final WriteContext context)
            throws IOException {
        switch (type) {
            case NeverDescriptor _ -> output.writeByte(1);
            case AnyDescriptor _ -> output.writeByte(2);
            case UnitDescriptor _ -> output.writeByte(3);
            case IntDescriptor _ -> output.writeByte(4);
            case FloatDescriptor _ -> output.writeByte(5);
            case BooleanDescriptor _ -> output.writeByte(6);
            case StringDescriptor _ -> output.writeByte(7);
            case ByteDescriptor _ -> output.writeByte(15);
            case ByteArrayDescriptor _ -> output.writeByte(16);
            case LongDescriptor _ -> output.writeByte(17);
            case CharDescriptor _ -> output.writeByte(20);
            case SelfDescriptor self -> {
                output.writeByte(25);
                output.writeUTF(self.name());
            }
            case NominalDescriptor nominal -> {
                output.writeByte(8);
                output.writeUTF(nominal.name());
            }
            case GenericDescriptor generic -> {
                // Arguments may be references to declaration type parameters. That is how an open
                // effect application such as `Yield<T>` survives separate compilation without an
                // extra wire kind; closed applications use the same encoding.
                output.writeByte(9);
                output.writeUTF(generic.baseType().name());
                output.writeBoolean(generic.isScoped());
                output.writeBoolean(generic.isOnce());
                final var arguments = generic.typeParameters();
                output.writeInt(arguments.size());
                // ZEP-0237 stage 6: one qualifier byte per argument. Bit 0 is `scoped`, bit 1 is
                // `once`. The canonical single-parameter form keeps its qualifier in the outer
                // booleans above and writes zeros here, so old and new programs compare equal.
                for (int i = 0; i < arguments.size(); i++) {
                    int qualifier = 0;
                    if (i < generic.scopedPositions().size()
                            && generic.scopedPositions().get(i)) {
                        qualifier |= 1;
                    }
                    if (i < generic.oncePositions().size()
                            && generic.oncePositions().get(i)) {
                        qualifier |= 2;
                    }
                    output.writeByte(qualifier);
                }
                for (final var argument : arguments) writeType(output, argument, context);
                if (VERSION >= SCHEMA_WITH_WITNESS_INDEXES) {
                    final var witnessLists = generic.witnessArguments();
                    output.writeInt(witnessLists.size());
                    for (final var position : witnessLists) {
                        output.writeInt(position.size());
                        for (final var witness : position) {
                            writeWitnessReference(output, witness, context);
                        }
                    }
                }
            }
            case TypeProjectionDescriptor projection -> {
                output.writeByte(21);
                output.writeByte(projection.kind().ordinal());
                writeType(output, projection.bound(), context);
            }
            case ArrayDescriptor array -> {
                output.writeByte(10);
                writeType(output, array.elementType(), context);
            }
            case NullableDescriptor nullable -> {
                output.writeByte(11);
                writeType(output, nullable.baseType(), context);
            }
            case ReferenceDescriptor reference -> {
                output.writeByte(12);
                writeType(output, reference.baseType(), context);
            }
            case TypeParameterDescriptor parameter -> {
                if (parameter.isStoredExistential()) {
                    output.writeByte(24);
                    output.writeUTF(parameter.name());
                    output.writeBoolean(parameter.admitsNullableArguments());
                    output.writeBoolean(parameter.admitsMutableArguments());
                    output.writeBoolean(parameter.isReified());
                    output.writeInt(parameter.bounds().size());
                    for (final var bound : parameter.bounds()) writeType(output, bound, context);
                    for (int index = 0; index < parameter.bounds().size(); index++) {
                        output.writeBoolean(parameter.isCanonicalBound(index));
                    }
                } else {
                    output.writeByte(13);
                    output.writeInt(context.wireScope(parameter.scopeId()));
                    output.writeUTF(parameter.name());
                }
            }
            case AppliedConstructorDescriptor applied -> {
                output.writeByte(18);
                output.writeInt(context.wireScope(applied.constructor().scopeId()));
                output.writeUTF(applied.constructor().name());
                writeType(output, applied.argument(), context);
            }
            case TypeConstructorDescriptor constructor -> {
                output.writeByte(19);
                output.writeUTF(constructor.baseType().name());
                output.writeInt(constructor.arguments().size());
                for (final var argument : constructor.arguments()) {
                    final var hole = argument instanceof InferDescriptor;
                    output.writeBoolean(hole);
                    if (!hole) writeType(output, argument, context);
                }
            }
            case FunctionDescriptor function -> {
                if (function.isHandler()) {
                    output.writeByte(22);
                    writeType(output, function.returnType(), context);
                    writeTypes(output, function.handledEffects(), context);
                    writeTypes(output, function.raisedEffects(), context);
                } else {
                    output.writeByte(14);
                    writeFunction(output, function, context);
                }
            }
            case EffectRowDescriptor row -> {
                output.writeByte(23);
                writeTypes(output, row.effects(), context);
                writeTypes(output, new ArrayList<TypeDescriptor>(row.variables()), context);
            }
            case InferDescriptor _, NullDescriptor _, CapturedTypeDescriptor _ ->
                throw new IOException("Internal types cannot be exported in a Zeron library index.");
        }
    }

    private static TypeDescriptor readType(final DataInputStream input, final ReadContext context) throws IOException {
        return switch (input.readUnsignedByte()) {
            case 1 -> TypeDescriptor.ofNever();
            case 2 -> TypeDescriptor.ofAny();
            case 3 -> TypeDescriptor.ofUnit();
            case 4 -> TypeDescriptor.ofInt();
            case 5 -> TypeDescriptor.ofFloat();
            case 6 -> TypeDescriptor.ofBoolean();
            case 7 -> TypeDescriptor.ofString();
            case 8 -> TypeDescriptor.ofName(input.readUTF());
            case 25 -> new SelfDescriptor(input.readUTF());
            case 9 -> {
                // Type-parameter references are resolved through ReadContext, so an open effect
                // application is rebound to the declaring parameter and an unbound reference is
                // rejected instead of being silently erased.
                final var base = TypeDescriptor.ofName(input.readUTF());
                final var scoped = READ_VERSION.get() >= 25 && input.readBoolean();
                final var once = READ_VERSION.get() >= 25 && input.readBoolean();
                final var count = readCount(input);
                final var scopedPositions = new ArrayList<Boolean>();
                final var oncePositions = new ArrayList<Boolean>();
                if (READ_VERSION.get() >= SCHEMA_WITH_POSITION_QUALIFIERS) {
                    for (int i = 0; i < count; i++) {
                        final var qualifier = input.readUnsignedByte();
                        scopedPositions.add((qualifier & 1) != 0);
                        oncePositions.add((qualifier & 2) != 0);
                    }
                }
                final var arguments = new ArrayList<TypeDescriptor>();
                for (int i = 0; i < count; i++) arguments.add(readType(input, context));
                final var resolved = TypeDescriptor.qualifiedGenericOf(
                        base, arguments, scoped, once, scopedPositions, oncePositions);
                if (READ_VERSION.get() >= SCHEMA_WITH_WITNESS_INDEXES) {
                    final var witnessLists = new ArrayList<List<WitnessReference>>();
                    for (int i = 0, positions = readCount(input); i < positions; i++) {
                        final var position = new ArrayList<WitnessReference>();
                        for (int j = 0, witnessCount = readCount(input); j < witnessCount; j++) {
                            position.add(readWitnessReference(input, context));
                        }
                        witnessLists.add(List.copyOf(position));
                    }
                    yield resolved.withWitnesses(witnessLists);
                }
                yield resolved;
            }
            case 10 -> TypeDescriptor.arrayOf(readType(input, context));
            case 11 -> readType(input, context).toNullable();
            case 12 -> new ReferenceDescriptor(readType(input, context));
            case 13 -> {
                final var scope = input.readInt();
                final var name = input.readUTF();
                final var parameter = context.parameters.get(new WireTypeParameter(scope, name));
                if (parameter == null) throw new IOException("Unbound type parameter in library index: " + name);
                yield parameter;
            }
            case 24 -> {
                final var name = input.readUTF();
                final var nullable = input.readBoolean();
                final var mutable = input.readBoolean();
                final var reified = input.readBoolean();
                final var bounds = new ArrayList<TypeDescriptor>();
                for (int i = 0, count = readCount(input); i < count; i++) {
                    bounds.add(readType(input, context));
                }
                final var canonicalFlags = new ArrayList<Boolean>();
                if (READ_VERSION.get() >= SCHEMA_WITH_CANONICAL_BOUNDS) {
                    for (int i = 0; i < bounds.size(); i++) canonicalFlags.add(input.readBoolean());
                }
                // Stored binders are declaration-local and are not part of an enclosing
                // type-parameter list. Derive a stable scope from the generated source name so
                // repeated exports and separate reads of the same position compare equal.
                final var parameter = new TypeParameterDescriptor(
                        name.hashCode(),
                        name,
                        bounds,
                        false,
                        TypeParameterDescriptor.Variance.INVARIANT,
                        nullable,
                        false,
                        false,
                        mutable,
                        reified);
                parameter.initializeCanonicalBounds(canonicalFlags);
                parameter.markStoredExistential();
                yield parameter;
            }
            case 14 -> readFunction(input, context);
            case 15 -> TypeDescriptor.ofByte();
            case 16 -> TypeDescriptor.ofByteArray();
            case 17 -> TypeDescriptor.ofLong();
            case 20 -> TypeDescriptor.ofChar();
            case 22 ->
                TypeDescriptor.handlerOf(
                        readType(input, context), readTypes(input, context), readTypes(input, context));
            case 18 -> {
                final var scope = input.readInt();
                final var name = input.readUTF();
                final var parameter = context.parameters.get(new WireTypeParameter(scope, name));
                if (parameter == null || !parameter.isHigherKinded()) {
                    throw new IOException("Unbound higher-kinded type parameter in library index: " + name);
                }
                yield new AppliedConstructorDescriptor(parameter, readType(input, context));
            }
            case 19 -> {
                final var base = TypeDescriptor.ofName(input.readUTF());
                final var arguments = new ArrayList<TypeDescriptor>();
                for (int i = 0, count = readCount(input); i < count; i++) {
                    arguments.add(input.readBoolean() ? TypeDescriptor.ofInfer() : readType(input, context));
                }
                yield new TypeConstructorDescriptor(base, arguments);
            }
            case 21 -> {
                final var kind = input.readUnsignedByte();
                final var kinds = TypeProjectionDescriptor.Kind.values();
                if (kind >= kinds.length) throw new IOException("Invalid type projection in library index.");
                yield new TypeProjectionDescriptor(kinds[kind], readType(input, context));
            }
            case 23 -> {
                final var fixed = readTypes(input, context);
                final var variables = new ArrayList<TypeParameterDescriptor>();
                for (final var variable : readTypes(input, context)) {
                    if (!(variable instanceof TypeParameterDescriptor parameter) || !parameter.isEffectRowKind()) {
                        throw new IOException("Invalid effect-row variable in library index.");
                    }
                    variables.add(parameter);
                }
                yield new EffectRowDescriptor(fixed, variables);
            }
            default -> throw new IOException("Unknown type kind in Zeron library index.");
        };
    }

    private static void writeWitnessReference(
            final DataOutputStream output, final WitnessReference witness, final WriteContext context)
            throws IOException {
        output.writeByte(witness.kind().ordinal());
        writeOptionalString(output, witness.sourceName());
        writeOptionalString(output, witness.kind() == WitnessReference.Kind.NAMED ? witness.stableKey() : null);
        if (witness.kind() == WitnessReference.Kind.VARIABLE) {
            final var owner = witness.variableOwner();
            if (owner == null) throw new IOException("A witness variable requires an owning type parameter.");
            output.writeInt(context.wireScope(owner.scopeId()));
            output.writeUTF(owner.name());
            output.writeInt(witness.binderIndex());
        }
        output.writeBoolean(witness.contract() != null);
        if (witness.contract() != null) writeType(output, witness.contract(), context);
        output.writeBoolean(witness.target() != null);
        if (witness.target() != null) writeType(output, witness.target(), context);
    }

    private static WitnessReference readWitnessReference(final DataInputStream input, final ReadContext context)
            throws IOException {
        final var kinds = WitnessReference.Kind.values();
        final var kindOrdinal = input.readUnsignedByte();
        if (kindOrdinal >= kinds.length) throw new IOException("Invalid witness reference kind in library index.");
        final var kind = kinds[kindOrdinal];
        final var sourceName = readOptionalString(input);
        final var stableKey = readOptionalString(input);
        TypeParameterDescriptor owner = null;
        var binderIndex = -1;
        if (kind == WitnessReference.Kind.VARIABLE) {
            final var scope = input.readInt();
            final var name = input.readUTF();
            owner = context.parameters.get(new WireTypeParameter(scope, name));
            if (owner == null) throw new IOException("Unbound witness owner in library index: " + name);
            binderIndex = input.readInt();
            if (binderIndex < 0 || binderIndex >= owner.witnessBinders().size()) {
                throw new IOException("Invalid witness binder index in library index.");
            }
        }
        final var contract = input.readBoolean() ? readType(input, context) : null;
        final var target = input.readBoolean() ? readType(input, context) : null;
        return switch (kind) {
            case NAMED -> WitnessReference.namedResolved(sourceName, stableKey, contract, target);
            case VARIABLE -> WitnessReference.boundVariable(owner, binderIndex, sourceName, contract, target);
            case CANONICAL -> WitnessReference.canonical(sourceName, contract, target);
        };
    }

    private static int readCount(final DataInputStream input) throws IOException {
        final var count = input.readInt();
        if (count < 0 || count > MAX_ENTRIES) throw new IOException("Invalid collection size in Zeron library index.");
        return count;
    }

    private static void writeOptionalString(final DataOutputStream output, final String value) throws IOException {
        output.writeBoolean(value != null);
        if (value != null) output.writeUTF(value);
    }

    private static String readOptionalString(final DataInputStream input) throws IOException {
        return input.readBoolean() ? input.readUTF() : null;
    }

    private static void writeStrings(final DataOutputStream output, final List<String> values) throws IOException {
        output.writeInt(values.size());
        for (final var value : values) output.writeUTF(value);
    }

    private static void writeOptionalAnnotationConstant(final DataOutputStream output, final AnnotationConstant value)
            throws IOException {
        output.writeBoolean(value != null);
        if (value != null) writeAnnotationConstant(output, value);
    }

    private static AnnotationConstant readOptionalAnnotationConstant(final DataInputStream input) throws IOException {
        return input.readBoolean() ? readAnnotationConstant(input) : null;
    }

    private static void writeAnnotationConstant(final DataOutputStream output, final AnnotationConstant value)
            throws IOException {
        switch (value) {
            case AnnotationConstant.StringValue string -> {
                output.writeByte(1);
                output.writeUTF(string.value());
            }
            case AnnotationConstant.BooleanValue bool -> {
                output.writeByte(2);
                output.writeBoolean(bool.value());
            }
            case AnnotationConstant.IntegerValue integer -> {
                output.writeByte(3);
                output.writeUTF(integer.value().toString());
            }
            case AnnotationConstant.DecimalValue decimal -> {
                output.writeByte(4);
                output.writeUTF(decimal.value().toString());
            }
            case AnnotationConstant.NullValue ignored -> output.writeByte(5);
            case AnnotationConstant.ArrayValue array -> {
                output.writeByte(6);
                output.writeInt(array.values().size());
                for (final var element : array.values()) writeAnnotationConstant(output, element);
            }
        }
    }

    private static AnnotationConstant readAnnotationConstant(final DataInputStream input) throws IOException {
        return switch (input.readUnsignedByte()) {
            case 1 -> new AnnotationConstant.StringValue(input.readUTF());
            case 2 -> new AnnotationConstant.BooleanValue(input.readBoolean());
            case 3 -> new AnnotationConstant.IntegerValue(new BigInteger(input.readUTF()));
            case 4 -> new AnnotationConstant.DecimalValue(new BigDecimal(input.readUTF()));
            case 5 -> new AnnotationConstant.NullValue();
            case 6 -> {
                final var values = new ArrayList<AnnotationConstant>();
                for (int i = 0, count = readCount(input); i < count; i++) {
                    values.add(readAnnotationConstant(input));
                }
                yield new AnnotationConstant.ArrayValue(values);
            }
            default -> throw new IOException("Unknown annotation constant kind.");
        };
    }

    private static List<String> readStrings(final DataInputStream input) throws IOException {
        final var values = new ArrayList<String>();
        for (int i = 0, count = readCount(input); i < count; i++) values.add(input.readUTF());
        return List.copyOf(values);
    }

    private static void writeParameterEncodings(final DataOutputStream output, final List<String> values)
            throws IOException {
        output.writeBoolean(values != null);
        if (values == null) return;
        output.writeInt(values.size());
        for (final var value : values) writeOptionalString(output, value);
    }

    private static List<String> readParameterEncodings(final DataInputStream input) throws IOException {
        if (!input.readBoolean()) return null;
        final var values = new ArrayList<String>();
        for (int i = 0, count = readCount(input); i < count; i++) {
            values.add(readOptionalString(input));
        }
        return values;
    }

    private record WireTypeParameter(int scope, String name) {}

    private static final class WriteContext {
        private final Map<Integer, Integer> scopes = new LinkedHashMap<>();

        int wireScope(final int scope) {
            return scopes.computeIfAbsent(scope, ignored -> scopes.size());
        }
    }

    private static final class ReadScopeIds {
        private int next = -1;

        int nextRuntimeScope() {
            return next--;
        }
    }

    private static final class ReadContext {
        private final Map<Integer, Integer> scopes = new HashMap<>();
        private final Map<WireTypeParameter, TypeParameterDescriptor> parameters = new HashMap<>();
        private final ReadScopeIds scopeIds;

        ReadContext(final ReadScopeIds scopeIds) {
            this.scopeIds = scopeIds;
        }

        int runtimeScope(final int wireScope) {
            return scopes.computeIfAbsent(wireScope, ignored -> scopeIds.nextRuntimeScope());
        }
    }
}
