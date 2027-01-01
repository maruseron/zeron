package com.maruseron.zeron.ast;

import com.maruseron.zeron.domain.AnnotationConstant;
import com.maruseron.zeron.domain.AnnotationTarget;
import com.maruseron.zeron.domain.ArrayDescriptor;
import com.maruseron.zeron.domain.BindingMutability;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.LiteralSuffixCategory;
import com.maruseron.zeron.domain.LiteralSuffixInput;
import com.maruseron.zeron.domain.ReferenceDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeParameterDescriptor;
import com.maruseron.zeron.scan.Token;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public sealed interface Stmt {
    String ANONYMOUS_CAPTURE_PREFIX = "$zeron$capture$";

    static boolean hasReceiverParameter(final List<Token> parameters) {
        return !parameters.isEmpty() && parameters.getFirst().lexeme().equals("this");
    }

    static String anonymousCaptureFieldName(final String sourceName) {
        return ANONYMOUS_CAPTURE_PREFIX + sourceName;
    }

    static boolean isAnonymousCaptureField(final Field field) {
        return field.name().lexeme().startsWith(ANONYMOUS_CAPTURE_PREFIX);
    }

    static String anonymousCaptureSourceName(final Field field) {
        return field.name().lexeme().substring(ANONYMOUS_CAPTURE_PREFIX.length());
    }

    static String propertyGetterName(final String name) {
        return "$zeron$get$" + name;
    }

    static String propertySetterName(final String name) {
        return "$zeron$set$" + name;
    }

    static String propertyBackingFieldName(final String name) {
        return "$zeron$property$" + name;
    }

    sealed interface Decl {}

    final class AnnotationParameter {
        private final Token name;
        private final TypeDescriptor type;
        private final Expr defaultValue;
        private AnnotationConstant resolvedDefault;

        public AnnotationParameter(final Token name, final TypeDescriptor type, final Expr defaultValue) {
            this.name = name;
            this.type = type;
            this.defaultValue = defaultValue;
        }

        public Token name() {
            return name;
        }

        public TypeDescriptor type() {
            return type;
        }

        public Expr defaultValue() {
            return defaultValue;
        }

        public AnnotationConstant resolvedDefault() {
            return resolvedDefault;
        }

        public void resolveDefault(final AnnotationConstant value) {
            resolvedDefault = value;
        }
    }

    record AnnotationArgument(Token name, Expr value) {}

    final class AnnotationApplication {
        private final Token name;
        private final List<AnnotationArgument> arguments;
        private final Token location;
        private String resolvedName;
        private List<ResolvedAnnotationArgument> resolvedArguments = List.of();

        public AnnotationApplication(final Token name, final List<AnnotationArgument> arguments, final Token location) {
            this.name = name;
            this.arguments = List.copyOf(arguments);
            this.location = location;
        }

        public Token name() {
            return name;
        }

        public List<AnnotationArgument> arguments() {
            return arguments;
        }

        public Token location() {
            return location;
        }

        public String resolvedName() {
            return resolvedName;
        }

        public List<ResolvedAnnotationArgument> resolvedArguments() {
            return resolvedArguments;
        }

        public void resolve(final String qualifiedName, final List<ResolvedAnnotationArgument> values) {
            resolvedName = qualifiedName;
            resolvedArguments = List.copyOf(values);
        }
    }

    record ResolvedAnnotationArgument(String name, AnnotationConstant value) {}

    record AnnotationSite(
            AnnotationTarget target,
            String targetName,
            String signature,
            int parameterIndex,
            boolean isPublic,
            List<AnnotationApplication> applications) {
        public AnnotationSite {
            applications = List.copyOf(applications);
            if (parameterIndex < -1) throw new IllegalArgumentException("Invalid parameter index.");
        }
    }

    record AnnotationDeclaration(
            Token name, List<AnnotationParameter> parameters, List<AnnotationTarget> targets, boolean isPublic)
            implements Stmt, Decl {
        public AnnotationDeclaration {
            parameters = List.copyOf(parameters);
            targets = List.copyOf(targets);
        }
    }

    record AnnotatedDeclaration(Stmt declaration, List<AnnotationApplication> annotations) implements Stmt {
        public AnnotatedDeclaration {
            annotations = List.copyOf(annotations);
        }
    }

    sealed interface FunctionDeclaration extends Stmt, Decl
            permits Function, ExternalFunction, ExtensionMethod, Method {
        Token name();

        List<Token> parameters();

        List<Expr> defaultValues();

        int minimumArity();

        boolean variadic();

        FunctionDescriptor typeDescriptor();

        boolean isPublic();

        /// ZEP-0144: one entry per declared parameter, aligned by position. A null list means the
        /// declaration came from a library index that predates parameter-predicate metadata. A null
        /// entry means that parameter has no refinement.
        default List<ParameterRefinement> parameterRefinements() {
            return List.of();
        }

        /// ZEP-0256: an optional result postcondition declared after an explicit return type. Source
        /// declarations carry the parsed expression; imported declarations carry only the closed
        /// normalized encoding.
        default ReturnRefinement returnRefinement() {
            return null;
        }
    }

    /// ZEP-0144: a single-expression parameter precondition. Source declarations carry the parsed
    /// expression; imported declarations carry only the closed normalized encoding.
    record ParameterRefinement(Token where, Expr predicate, String encoding) {}

    /// ZEP-0256: a single-expression result postcondition proved at every normal return.
    record ReturnRefinement(Token where, Expr predicate, String encoding) {}

    static <T> List<T> alignedList(final List<T> values) {
        return values == null ? null : Collections.unmodifiableList(new ArrayList<>(values));
    }

    record ExtensionMethod(
            Token name,
            List<Token> parameters,
            FunctionDescriptor typeDescriptor,
            boolean isPublic,
            boolean isMutating,
            List<Stmt> body,
            List<Expr> defaultValues,
            int minimumArity,
            boolean variadic,
            TypeDescriptor receiverType,
            List<TypeParameterDescriptor> receiverTypeParameters,
            List<TypeParameterDescriptor> methodTypeParameters,
            boolean property,
            List<ParameterRefinement> parameterRefinements)
            implements FunctionDeclaration {
        public ExtensionMethod {
            parameters = List.copyOf(parameters);
            body = List.copyOf(body);
            defaultValues = List.copyOf(defaultValues);
            receiverTypeParameters = List.copyOf(receiverTypeParameters);
            methodTypeParameters = List.copyOf(methodTypeParameters);
            parameterRefinements = Stmt.alignedList(parameterRefinements);
            Stmt.validateVariadic(parameters, typeDescriptor, variadic);
            final var fixedArity = Stmt.fixedArity(parameters, variadic);
            if (parameters.isEmpty()
                    || minimumArity < 1
                    || minimumArity > fixedArity
                    || defaultValues.size() > fixedArity - minimumArity
                    || property && (isMutating || parameters.size() != 1 || minimumArity != 1 || variadic)
                    || !(typeDescriptor.parameters().getFirst() instanceof ReferenceDescriptor reference
                                    ? reference.baseType()
                                    : typeDescriptor.parameters().getFirst())
                            .equals(receiverType)) {
                throw new IllegalArgumentException("Invalid extension method signature.");
            }
        }

        public ExtensionMethod(
                Token name,
                List<Token> parameters,
                FunctionDescriptor typeDescriptor,
                boolean isPublic,
                boolean isMutating,
                List<Stmt> body,
                List<Expr> defaultValues,
                int minimumArity,
                boolean variadic,
                TypeDescriptor receiverType,
                List<TypeParameterDescriptor> receiverTypeParameters,
                List<TypeParameterDescriptor> methodTypeParameters,
                boolean property) {
            this(
                    name,
                    parameters,
                    typeDescriptor,
                    isPublic,
                    isMutating,
                    body,
                    defaultValues,
                    minimumArity,
                    variadic,
                    receiverType,
                    receiverTypeParameters,
                    methodTypeParameters,
                    property,
                    List.of());
        }

        public ExtensionMethod(
                Token name,
                List<Token> parameters,
                FunctionDescriptor typeDescriptor,
                boolean isPublic,
                boolean isMutating,
                List<Stmt> body,
                List<Expr> defaultValues,
                int minimumArity,
                boolean variadic,
                TypeDescriptor receiverType,
                List<TypeParameterDescriptor> receiverTypeParameters,
                List<TypeParameterDescriptor> methodTypeParameters) {
            this(
                    name,
                    parameters,
                    typeDescriptor,
                    isPublic,
                    isMutating,
                    body,
                    defaultValues,
                    minimumArity,
                    variadic,
                    receiverType,
                    receiverTypeParameters,
                    methodTypeParameters,
                    false,
                    List.of());
        }

        public int minimumCallArity() {
            return minimumArity - 1;
        }

        public int fixedCallArity() {
            return Stmt.fixedArity(parameters, variadic) - 1;
        }
    }

    static int minimumArity(final List<Token> parameters, final List<Expr> defaultValues) {
        return parameters.size() - defaultValues.size();
    }

    static int fixedArity(final List<Token> parameters, final boolean variadic) {
        return parameters.size() - (variadic ? 1 : 0);
    }

    static void validateVariadic(
            final List<Token> parameters, final FunctionDescriptor typeDescriptor, final boolean variadic) {
        if (parameters.size() != typeDescriptor.arity()
                || variadic
                        && (parameters.isEmpty()
                                || !(typeDescriptor.parameters().getLast() instanceof ArrayDescriptor))) {
            throw new IllegalArgumentException("Invalid variadic parameter signature.");
        }
    }

    record Block(List<Stmt> statements) implements Stmt {}

    record Using(Token keyword, List<UsingResource> resources, List<Stmt> body) implements Stmt {
        public Using {
            resources = List.copyOf(resources);
            body = List.copyOf(body);
        }
    }

    final class UsingResource {
        private final Var declaration;
        private Expr.MemberCall disposerCall;

        public UsingResource(final Var declaration) {
            this.declaration = declaration;
        }

        public Var declaration() {
            return declaration;
        }

        public Expr.MemberCall disposerCall() {
            return disposerCall;
        }

        public void setDisposerCall(final Expr.MemberCall call) {
            disposerCall = call;
        }
    }

    record Namespace(Token name, List<Stmt> members) implements Stmt {
        public Namespace {
            members = List.copyOf(members);
        }
    }

    final class ContractUse {
        private Token name;
        private final List<TypeDescriptor> typeArguments;

        public ContractUse(final Token name, final List<TypeDescriptor> typeArguments) {
            this.name = name;
            this.typeArguments = List.copyOf(typeArguments);
        }

        public Token name() {
            return name;
        }

        public List<TypeDescriptor> typeArguments() {
            return typeArguments;
        }

        public void resolveName(final String qualifiedName) {
            name = new Token(name.type(), qualifiedName, name.literal(), name.span());
        }
    }

    record SumDecl(
            Token name,
            List<TypeParameterDescriptor> typeParameters,
            List<SumCase> cases,
            boolean isPublic,
            List<Token> derivedContracts)
            implements Stmt, Decl {
        public SumDecl {
            typeParameters = List.copyOf(typeParameters);
            cases = List.copyOf(cases);
            derivedContracts = List.copyOf(derivedContracts);
        }

        public SumDecl(
                final Token name,
                final List<TypeParameterDescriptor> typeParameters,
                final List<SumCase> cases,
                final boolean isPublic) {
            this(name, typeParameters, cases, isPublic, List.of());
        }

        public String generatedCaseName(final SumCase sumCase) {
            return name.lexeme() + "$$sum$" + sumCase.name().lexeme();
        }
    }

    record SumCase(Token name, List<TypeParameterDescriptor> typeParameters, List<SumPayload> payloads) {
        public SumCase {
            typeParameters = List.copyOf(typeParameters);
            payloads = List.copyOf(payloads);
        }

        public SumCase(final Token name, final List<SumPayload> payloads) {
            this(name, List.of(), payloads);
        }
    }

    record SumPayload(Token name, TypeDescriptor type) {}

    record ProductDecl(
            Token name,
            List<TypeParameterDescriptor> typeParameters,
            List<ProductComponent> components,
            boolean isPublic,
            List<Token> derivedContracts)
            implements Stmt, Decl {
        public ProductDecl {
            typeParameters = List.copyOf(typeParameters);
            components = List.copyOf(components);
            derivedContracts = List.copyOf(derivedContracts);
        }

        public ProductDecl(
                final Token name,
                final List<TypeParameterDescriptor> typeParameters,
                final List<ProductComponent> components,
                final boolean isPublic) {
            this(name, typeParameters, components, isPublic, List.of());
        }
    }

    record ProductComponent(Token name, TypeDescriptor type) {}

    /// A named, closed effect row. `members` holds the declared members as written; `expansion` is
    /// the resolved, de-duplicated, `Effect`-absorbed row. The declaration has no runtime identity
    /// and never participates in type identity beyond that expansion.
    final class EffectAliasDecl implements Stmt, Decl {
        private final Token name;
        private final List<TypeDescriptor> members;
        private final boolean isPublic;
        private List<TypeDescriptor> expansion = List.of();
        private boolean resolved;

        public EffectAliasDecl(final Token name, final List<TypeDescriptor> members, final boolean isPublic) {
            this.name = name;
            this.members = List.copyOf(members);
            this.isPublic = isPublic;
        }

        public Token name() {
            return name;
        }

        public List<TypeDescriptor> members() {
            return members;
        }

        public boolean isPublic() {
            return isPublic;
        }

        public List<TypeDescriptor> expansion() {
            return expansion;
        }

        public boolean isResolved() {
            return resolved;
        }

        public void setExpansion(final List<TypeDescriptor> expansion) {
            this.expansion = List.copyOf(expansion);
            this.resolved = true;
        }
    }

    record NewtypeDecl(
            Token name,
            List<TypeParameterDescriptor> typeParameters,
            TypeDescriptor underlyingType,
            Expr validator,
            boolean isPublic,
            List<Token> derivedContracts)
            implements Stmt, Decl {
        public NewtypeDecl {
            typeParameters = List.copyOf(typeParameters);
            derivedContracts = List.copyOf(derivedContracts);
        }

        public NewtypeDecl(
                final Token name,
                final TypeDescriptor underlyingType,
                final Expr validator,
                final boolean isPublic,
                final List<Token> derivedContracts) {
            this(name, List.of(), underlyingType, validator, isPublic, derivedContracts);
        }

        public NewtypeDecl(
                final Token name, final TypeDescriptor underlyingType, final Expr validator, final boolean isPublic) {
            this(name, List.of(), underlyingType, validator, isPublic, List.of());
        }
    }

    final class Witness implements Stmt, Decl {
        private final Token name;
        private final Token sourceName;
        private final boolean isPublic;
        private final boolean isDefault;
        private final List<TypeParameterDescriptor> typeParameters;
        private final TypeDescriptor contractType;
        private final TypeDescriptor targetType;
        private final List<WitnessMethod> methods;
        private final List<WitnessMethod> declaredMethods;
        private final boolean derived;
        private final boolean delegating;
        private final List<WitnessRequirement> requirements;
        private final boolean higherKinded;
        private final Token closingBrace;
        private String bundleName;

        public Witness(
                final Token name,
                final List<TypeParameterDescriptor> typeParameters,
                final TypeDescriptor contractType,
                final TypeDescriptor targetType,
                final List<WitnessMethod> methods,
                final boolean derived,
                final List<WitnessRequirement> requirements,
                final boolean higherKinded) {
            this(
                    name,
                    typeParameters,
                    contractType,
                    targetType,
                    methods,
                    derived,
                    requirements,
                    higherKinded,
                    null,
                    false);
        }

        public Witness(
                final Token name,
                final List<TypeParameterDescriptor> typeParameters,
                final TypeDescriptor contractType,
                final TypeDescriptor targetType,
                final List<WitnessMethod> methods,
                final boolean derived,
                final List<WitnessRequirement> requirements,
                final boolean higherKinded,
                final Token closingBrace) {
            this(
                    name,
                    typeParameters,
                    contractType,
                    targetType,
                    methods,
                    derived,
                    requirements,
                    higherKinded,
                    closingBrace,
                    false);
        }

        public Witness(
                final Token name,
                final List<TypeParameterDescriptor> typeParameters,
                final TypeDescriptor contractType,
                final TypeDescriptor targetType,
                final List<WitnessMethod> methods,
                final boolean derived,
                final List<WitnessRequirement> requirements,
                final boolean higherKinded,
                final Token closingBrace,
                final boolean delegating) {
            this(
                    name,
                    null,
                    false,
                    false,
                    typeParameters,
                    contractType,
                    targetType,
                    methods,
                    derived,
                    requirements,
                    higherKinded,
                    closingBrace,
                    delegating);
        }

        public Witness(
                final Token name,
                final Token sourceName,
                final boolean isPublic,
                final boolean isDefault,
                final List<TypeParameterDescriptor> typeParameters,
                final TypeDescriptor contractType,
                final TypeDescriptor targetType,
                final List<WitnessMethod> methods,
                final boolean derived,
                final List<WitnessRequirement> requirements,
                final boolean higherKinded,
                final Token closingBrace,
                final boolean delegating) {
            this.name = name;
            this.sourceName = sourceName;
            this.isPublic = isPublic;
            this.isDefault = isDefault;
            this.typeParameters = List.copyOf(typeParameters);
            this.contractType = contractType;
            this.targetType = targetType;
            this.methods = new ArrayList<>(methods);
            this.declaredMethods = List.copyOf(methods);
            this.derived = derived;
            this.delegating = delegating;
            this.requirements = List.copyOf(requirements);
            this.higherKinded = higherKinded;
            this.closingBrace = closingBrace;
        }

        public Witness(
                final Token name,
                final List<TypeParameterDescriptor> typeParameters,
                final TypeDescriptor contractType,
                final TypeDescriptor targetType,
                final List<WitnessMethod> methods) {
            this(name, typeParameters, contractType, targetType, methods, false, List.of(), false);
        }

        public Witness(
                final Token name,
                final List<TypeParameterDescriptor> typeParameters,
                final TypeDescriptor contractType,
                final TypeDescriptor targetType,
                final List<WitnessMethod> methods,
                final boolean derived,
                final List<WitnessRequirement> requirements) {
            this(name, typeParameters, contractType, targetType, methods, derived, requirements, false);
        }

        public Witness(
                Token name,
                List<TypeParameterDescriptor> typeParameters,
                TypeDescriptor contractType,
                TypeDescriptor targetType) {
            this(name, typeParameters, contractType, targetType, List.of());
        }

        /// The source name when one was declared, otherwise the declaration token. Anonymous
        /// declarations report the `witness` keyword here, as they always have.
        public Token name() {
            return sourceName == null ? name : sourceName;
        }
        /// The token that introduced the declaration: the `witness` keyword for source
        /// declarations, or a synthetic name for loaded witnesses.
        public Token declarationToken() {
            return name;
        }
        /// The declared witness name, or `null` when the witness is anonymous.
        public Token sourceName() {
            return sourceName;
        }
        /// A user-facing identity for diagnostics. Defaults are unnamed and are identified by
        /// their contract and target.
        public String displayName() {
            if (sourceName != null) return sourceName.lexeme();
            if (isDefault) return "default " + contractType.name() + " for " + targetType.name();
            return "anonymous witness";
        }

        public boolean isPublic() {
            return isPublic;
        }

        public boolean isDefault() {
            return isDefault;
        }

        public List<TypeParameterDescriptor> typeParameters() {
            return typeParameters;
        }

        public TypeDescriptor contractType() {
            return contractType;
        }

        public TypeDescriptor targetType() {
            return targetType;
        }

        public List<WitnessMethod> methods() {
            return List.copyOf(methods);
        }

        public boolean derived() {
            return derived;
        }

        public boolean delegating() {
            return delegating;
        }

        public List<WitnessRequirement> requirements() {
            return requirements;
        }

        public boolean higherKinded() {
            return higherKinded;
        }

        public Token closingBrace() {
            return closingBrace;
        }

        public String bundleName() {
            return bundleName;
        }

        public void setBundleName(final String bundleName) {
            this.bundleName = bundleName;
        }

        public void addMethod(final WitnessMethod method) {
            methods.add(method);
            NamespaceMembers.invalidateCache();
        }

        public void resetMethodsToDeclarations() {
            methods.clear();
            methods.addAll(declaredMethods);
            NamespaceMembers.invalidateCache();
        }
    }

    record WitnessRequirement(TypeDescriptor contractType, TypeDescriptor targetType) {}

    final class WitnessBundle implements Stmt, Decl {
        private final Token name;
        private final boolean isPublic;
        private final boolean isDefault;
        private final List<TypeParameterDescriptor> typeParameters;
        private final TypeDescriptor targetType;
        private final List<Witness> members;
        private final Token closingBrace;

        public WitnessBundle(
                final Token name,
                final boolean isPublic,
                final boolean isDefault,
                final List<TypeParameterDescriptor> typeParameters,
                final TypeDescriptor targetType,
                final List<Witness> members,
                final Token closingBrace) {
            this.name = name;
            this.isPublic = isPublic;
            this.isDefault = isDefault;
            this.typeParameters = List.copyOf(typeParameters);
            this.targetType = targetType;
            this.members = List.copyOf(members);
            this.closingBrace = closingBrace;
        }

        public Token name() {
            return name;
        }

        public boolean isPublic() {
            return isPublic;
        }

        public boolean isDefault() {
            return isDefault;
        }

        public List<TypeParameterDescriptor> typeParameters() {
            return typeParameters;
        }

        public TypeDescriptor targetType() {
            return targetType;
        }

        public List<Witness> members() {
            return members;
        }

        public Token closingBrace() {
            return closingBrace;
        }
    }

    record WitnessSelection(Token keyword, List<Token> providers, Stmt body) implements Stmt {
        public WitnessSelection {
            providers = List.copyOf(providers);
        }
    }

    record WitnessMethod(Token requirementName, Function methodSignature, Function implementation, boolean isStatic) {
        public WitnessMethod(
                final Token requirementName, final Function methodSignature, final Function implementation) {
            this(requirementName, methodSignature, implementation, false);
        }
    }

    record ClassDecl(
            Token name,
            List<TypeParameterDescriptor> typeParameters,
            List<ContractUse> contractUses,
            List<Field> fields,
            List<Property> properties,
            Constructor constructor,
            List<NamedConstructor> namedConstructors,
            List<Method> methods,
            List<Stmt.Function> staticFunctions,
            List<Pattern> patterns,
            boolean isPublic,
            boolean isEffect,
            List<Token> derivedContracts,
            List<Token> storedStateOrder,
            List<ContractUse> higherKindedContractUses,
            List<Witness> higherKindedImplementations,
            List<LiteralSuffix> literalSuffixes,
            boolean dataClass,
            List<ProductComponent> dataComponents,
            List<InitializerBlock> initializerBlocks,
            List<TypeDescriptor> declaredConstructorEffects,
            Token closingBrace,
            TypeDescriptor responseType,
            boolean onceConstructors,
            boolean scopedConstructors,
            Token immutableModifier)
            implements Stmt, Decl {
        public ClassDecl {
            patterns = List.copyOf(patterns);
            staticFunctions = List.copyOf(staticFunctions);
            derivedContracts = List.copyOf(derivedContracts);
            storedStateOrder = List.copyOf(storedStateOrder);
            higherKindedContractUses = List.copyOf(higherKindedContractUses);
            higherKindedImplementations = new java.util.ArrayList<>(higherKindedImplementations);
            literalSuffixes = List.copyOf(literalSuffixes);
            dataComponents = List.copyOf(dataComponents);
            initializerBlocks = List.copyOf(initializerBlocks);
            declaredConstructorEffects = List.copyOf(declaredConstructorEffects);
            if (!dataClass && (!dataComponents.isEmpty() || !initializerBlocks.isEmpty())) {
                throw new IllegalArgumentException("Only data classes may have components or initializer blocks.");
            }
        }

        public ClassDecl(
                Token name,
                List<TypeParameterDescriptor> typeParameters,
                List<ContractUse> contractUses,
                List<Field> fields,
                List<Property> properties,
                Constructor constructor,
                List<NamedConstructor> namedConstructors,
                List<Method> methods,
                List<Stmt.Function> staticFunctions,
                List<Pattern> patterns,
                boolean isPublic,
                boolean isEffect,
                List<Token> derivedContracts,
                List<Token> storedStateOrder,
                List<ContractUse> higherKindedContractUses,
                List<Witness> higherKindedImplementations,
                List<LiteralSuffix> literalSuffixes,
                boolean dataClass,
                List<ProductComponent> dataComponents,
                List<InitializerBlock> initializerBlocks,
                List<TypeDescriptor> declaredConstructorEffects,
                Token closingBrace,
                TypeDescriptor responseType) {
            this(
                    name,
                    typeParameters,
                    contractUses,
                    fields,
                    properties,
                    constructor,
                    namedConstructors,
                    methods,
                    staticFunctions,
                    patterns,
                    isPublic,
                    isEffect,
                    derivedContracts,
                    storedStateOrder,
                    higherKindedContractUses,
                    higherKindedImplementations,
                    literalSuffixes,
                    dataClass,
                    dataComponents,
                    initializerBlocks,
                    declaredConstructorEffects,
                    closingBrace,
                    responseType,
                    false,
                    false,
                    null);
        }

        public ClassDecl(
                Token name,
                List<TypeParameterDescriptor> typeParameters,
                List<ContractUse> contractUses,
                List<Field> fields,
                List<Property> properties,
                Constructor constructor,
                List<NamedConstructor> namedConstructors,
                List<Method> methods,
                List<Pattern> patterns,
                boolean isPublic,
                boolean isEffect,
                List<Token> derivedContracts,
                List<Token> storedStateOrder,
                List<ContractUse> higherKindedContractUses,
                List<Witness> higherKindedImplementations,
                List<LiteralSuffix> literalSuffixes,
                boolean dataClass,
                List<ProductComponent> dataComponents,
                List<InitializerBlock> initializerBlocks,
                List<TypeDescriptor> declaredConstructorEffects) {
            this(
                    name,
                    typeParameters,
                    contractUses,
                    fields,
                    properties,
                    constructor,
                    namedConstructors,
                    methods,
                    List.of(),
                    patterns,
                    isPublic,
                    isEffect,
                    derivedContracts,
                    storedStateOrder,
                    higherKindedContractUses,
                    higherKindedImplementations,
                    literalSuffixes,
                    dataClass,
                    dataComponents,
                    initializerBlocks,
                    declaredConstructorEffects,
                    null,
                    null);
        }

        public ClassDecl(
                Token name,
                List<TypeParameterDescriptor> typeParameters,
                List<ContractUse> contractUses,
                List<Field> fields,
                List<Property> properties,
                Constructor constructor,
                List<NamedConstructor> namedConstructors,
                List<Method> methods,
                List<Pattern> patterns,
                boolean isPublic,
                boolean isEffect,
                List<Token> derivedContracts,
                List<Token> storedStateOrder,
                List<ContractUse> higherKindedContractUses,
                List<Witness> higherKindedImplementations,
                List<LiteralSuffix> literalSuffixes,
                boolean dataClass,
                List<ProductComponent> dataComponents,
                List<InitializerBlock> initializerBlocks,
                List<TypeDescriptor> declaredConstructorEffects,
                Token closingBrace) {
            this(
                    name,
                    typeParameters,
                    contractUses,
                    fields,
                    properties,
                    constructor,
                    namedConstructors,
                    methods,
                    List.of(),
                    patterns,
                    isPublic,
                    isEffect,
                    derivedContracts,
                    storedStateOrder,
                    higherKindedContractUses,
                    higherKindedImplementations,
                    literalSuffixes,
                    dataClass,
                    dataComponents,
                    initializerBlocks,
                    declaredConstructorEffects,
                    closingBrace,
                    null);
        }

        public ClassDecl(
                Token name,
                List<TypeParameterDescriptor> typeParameters,
                List<ContractUse> contractUses,
                List<Field> fields,
                List<Property> properties,
                Constructor constructor,
                List<NamedConstructor> namedConstructors,
                List<Method> methods,
                List<Pattern> patterns,
                boolean isPublic,
                boolean isEffect,
                List<Token> derivedContracts,
                List<Token> storedStateOrder,
                List<ContractUse> higherKindedContractUses,
                List<Witness> higherKindedImplementations,
                List<LiteralSuffix> literalSuffixes,
                boolean dataClass,
                List<ProductComponent> dataComponents,
                List<InitializerBlock> initializerBlocks) {
            this(
                    name,
                    typeParameters,
                    contractUses,
                    fields,
                    properties,
                    constructor,
                    namedConstructors,
                    methods,
                    patterns,
                    isPublic,
                    isEffect,
                    derivedContracts,
                    storedStateOrder,
                    higherKindedContractUses,
                    higherKindedImplementations,
                    literalSuffixes,
                    dataClass,
                    dataComponents,
                    initializerBlocks,
                    List.of());
        }

        public ClassDecl(
                Token name,
                List<TypeParameterDescriptor> typeParameters,
                List<ContractUse> contractUses,
                List<Field> fields,
                List<Property> properties,
                Constructor constructor,
                List<NamedConstructor> namedConstructors,
                List<Method> methods,
                List<Pattern> patterns,
                boolean isPublic,
                boolean isEffect,
                List<Token> derivedContracts,
                List<Token> storedStateOrder,
                List<ContractUse> higherKindedContractUses,
                List<Witness> higherKindedImplementations,
                List<LiteralSuffix> literalSuffixes) {
            this(
                    name,
                    typeParameters,
                    contractUses,
                    fields,
                    properties,
                    constructor,
                    namedConstructors,
                    methods,
                    patterns,
                    isPublic,
                    isEffect,
                    derivedContracts,
                    storedStateOrder,
                    higherKindedContractUses,
                    higherKindedImplementations,
                    literalSuffixes,
                    false,
                    List.of(),
                    List.of());
        }

        public ClassDecl(
                Token name,
                List<TypeParameterDescriptor> typeParameters,
                List<ContractUse> contractUses,
                List<Field> fields,
                List<Property> properties,
                Constructor constructor,
                List<NamedConstructor> namedConstructors,
                List<Method> methods,
                List<Pattern> patterns,
                boolean isPublic,
                boolean isEffect,
                List<Token> derivedContracts,
                List<Token> storedStateOrder,
                List<ContractUse> higherKindedContractUses,
                List<Witness> higherKindedImplementations) {
            this(
                    name,
                    typeParameters,
                    contractUses,
                    fields,
                    properties,
                    constructor,
                    namedConstructors,
                    methods,
                    patterns,
                    isPublic,
                    isEffect,
                    derivedContracts,
                    storedStateOrder,
                    higherKindedContractUses,
                    higherKindedImplementations,
                    List.of());
        }

        public ClassDecl(
                Token name,
                List<TypeParameterDescriptor> typeParameters,
                List<ContractUse> contractUses,
                List<Field> fields,
                List<Property> properties,
                Constructor constructor,
                List<NamedConstructor> namedConstructors,
                List<Method> methods,
                List<Pattern> patterns,
                boolean isPublic,
                boolean isEffect,
                List<Token> derivedContracts,
                List<Token> storedStateOrder) {
            this(
                    name,
                    typeParameters,
                    contractUses,
                    fields,
                    properties,
                    constructor,
                    namedConstructors,
                    methods,
                    patterns,
                    isPublic,
                    isEffect,
                    derivedContracts,
                    storedStateOrder,
                    List.of(),
                    List.of());
        }

        public ClassDecl(
                Token name,
                List<TypeParameterDescriptor> typeParameters,
                List<ContractUse> contractUses,
                List<Field> fields,
                List<Property> properties,
                Constructor constructor,
                List<NamedConstructor> namedConstructors,
                List<Method> methods,
                List<Pattern> patterns,
                boolean isPublic,
                boolean isEffect) {
            this(
                    name,
                    typeParameters,
                    contractUses,
                    fields,
                    properties,
                    constructor,
                    namedConstructors,
                    methods,
                    patterns,
                    isPublic,
                    isEffect,
                    List.of(),
                    List.of());
        }

        public ClassDecl(
                Token name,
                List<TypeParameterDescriptor> typeParameters,
                List<ContractUse> contractUses,
                List<Field> fields,
                List<Property> properties,
                Constructor constructor,
                List<NamedConstructor> namedConstructors,
                List<Method> methods,
                List<Pattern> patterns,
                boolean isPublic,
                boolean isEffect,
                List<Token> derivedContracts) {
            this(
                    name,
                    typeParameters,
                    contractUses,
                    fields,
                    properties,
                    constructor,
                    namedConstructors,
                    methods,
                    patterns,
                    isPublic,
                    isEffect,
                    derivedContracts,
                    List.of());
        }

        public ClassDecl(
                Token name,
                List<TypeParameterDescriptor> typeParameters,
                List<ContractUse> contractUses,
                List<Field> fields,
                List<Property> properties,
                Constructor constructor,
                List<NamedConstructor> namedConstructors,
                List<Method> methods,
                boolean isPublic,
                boolean isEffect) {
            this(
                    name,
                    typeParameters,
                    contractUses,
                    fields,
                    properties,
                    constructor,
                    namedConstructors,
                    methods,
                    List.of(),
                    isPublic,
                    isEffect);
        }

        public ClassDecl(
                Token name,
                List<TypeParameterDescriptor> typeParameters,
                List<ContractUse> contractUses,
                List<Field> fields,
                List<Property> properties,
                Constructor constructor,
                List<NamedConstructor> namedConstructors,
                List<Method> methods,
                boolean isPublic) {
            this(
                    name,
                    typeParameters,
                    contractUses,
                    fields,
                    properties,
                    constructor,
                    namedConstructors,
                    methods,
                    List.of(),
                    isPublic,
                    false);
        }

        public ClassDecl(
                Token name,
                List<TypeParameterDescriptor> typeParameters,
                List<ContractUse> contractUses,
                List<Field> fields,
                Constructor constructor,
                List<NamedConstructor> namedConstructors,
                List<Method> methods,
                boolean isPublic) {
            this(
                    name,
                    typeParameters,
                    contractUses,
                    fields,
                    List.of(),
                    constructor,
                    namedConstructors,
                    methods,
                    List.of(),
                    isPublic,
                    false);
        }

        public void addHigherKindedImplementation(final Witness witness) {
            higherKindedImplementations.add(witness);
            NamespaceMembers.invalidateCache();
        }

        public List<Token> contractNames() {
            return java.util.stream.Stream.concat(contractUses.stream(), higherKindedContractUses.stream())
                    .map(ContractUse::name)
                    .toList();
        }

        public boolean immutable() {
            return immutableModifier != null;
        }

        public boolean canonicalConstructorOnceResult() {
            return !dataClass && !isEffect && (onceConstructors || (constructor != null && constructor.onceResult()));
        }

        public List<TypeDescriptor> canonicalConstructorTypes() {
            if (dataClass)
                return dataComponents.stream().map(ProductComponent::type).toList();
            final var types = new java.util.ArrayList<TypeDescriptor>();
            fields.stream()
                    .filter(field -> field.initializer() == null)
                    .map(Field::type)
                    .forEach(types::add);
            properties.stream()
                    .filter(Property::canonicalConstructorParameter)
                    .map(Property::type)
                    .forEach(types::add);
            return List.copyOf(types);
        }

        public List<Field> dataComponentFields() {
            return dataComponents.stream()
                    .map(component -> new Field(component.name(), component.type()))
                    .toList();
        }

        public boolean isDataComponent(final String name) {
            return dataClass
                    && dataComponents.stream()
                            .anyMatch(component -> component.name().lexeme().equals(name));
        }

        public List<TypeDescriptor> constructorEffects() {
            return java.util.stream.Stream.concat(
                            initializerBlocks.stream().flatMap(block -> block.raisedEffects().stream()),
                            declaredConstructorEffects.stream())
                    .distinct()
                    .toList();
        }
    }

    record InitializerBlock(List<TypeDescriptor> raisedEffects, List<Stmt> body) {
        public InitializerBlock {
            raisedEffects = List.copyOf(raisedEffects);
            body = List.copyOf(body);
        }
    }

    record LiteralSuffix(Token name, List<LiteralSuffixFactory> factories) {
        public LiteralSuffix {
            factories = List.copyOf(factories);
        }
    }

    /// `input` is null when the declaration omits an explicit input form; the factory parameter
    /// type then supplies the shipped scalar meaning.
    record LiteralSuffixFactory(
            LiteralSuffixCategory category, LiteralSuffixInput input, boolean signed, Token constructorName) {
        public LiteralSuffixFactory(
                final LiteralSuffixCategory category, final boolean stringInput, final Token constructorName) {
            this(category, stringInput ? LiteralSuffixInput.TEXT : null, false, constructorName);
        }

        /// The shipped `string` marker is the spelling of the `text` input form.
        public boolean stringInput() {
            return input == LiteralSuffixInput.TEXT;
        }
    }

    record Field(Token name, TypeDescriptor type, Expr initializer, boolean readOnly) {
        public Field(final Token name, final TypeDescriptor type) {
            this(name, type, null, false);
        }

        public Field(final Token name, final TypeDescriptor type, final Expr initializer) {
            this(name, type, initializer, false);
        }
    }

    record Constructor(Token name, boolean isPublic, boolean onceResult, boolean implicit) {
        public Constructor(final Token name, final boolean isPublic) {
            this(name, isPublic, false, false);
        }

        public Constructor(final Token name, final boolean isPublic, final boolean onceResult) {
            this(name, isPublic, onceResult, false);
        }
    }

    record NamedConstructor(
            Token name,
            List<Token> parameters,
            FunctionDescriptor typeDescriptor,
            boolean isPublic,
            List<Stmt> body,
            boolean variadic) {
        public NamedConstructor {
            parameters = List.copyOf(parameters);
            body = List.copyOf(body);
            Stmt.validateVariadic(parameters, typeDescriptor, variadic);
        }

        public NamedConstructor(
                Token name,
                List<Token> parameters,
                FunctionDescriptor typeDescriptor,
                boolean isPublic,
                List<Stmt> body) {
            this(name, parameters, typeDescriptor, isPublic, body, false);
        }
    }

    record Method(
            Token name,
            List<Token> parameters,
            FunctionDescriptor typeDescriptor,
            boolean isPublic,
            boolean isMutating,
            List<Stmt> body,
            List<Expr> defaultValues,
            int minimumArity,
            boolean variadic,
            List<ParameterRefinement> parameterRefinements,
            ReturnRefinement returnRefinement)
            implements FunctionDeclaration {
        public Method {
            parameters = List.copyOf(parameters);
            body = List.copyOf(body);
            defaultValues = List.copyOf(defaultValues);
            parameterRefinements = Stmt.alignedList(parameterRefinements);
            Stmt.validateVariadic(parameters, typeDescriptor, variadic);
            final var fixedArity = Stmt.fixedArity(parameters, variadic);
            if (minimumArity < 0 || minimumArity > fixedArity || defaultValues.size() > fixedArity - minimumArity) {
                throw new IllegalArgumentException("Invalid method minimum arity.");
            }
        }

        public Method(
                Token name,
                List<Token> parameters,
                FunctionDescriptor typeDescriptor,
                boolean isPublic,
                boolean isMutating,
                List<Stmt> body,
                List<Expr> defaultValues,
                int minimumArity,
                boolean variadic,
                List<ParameterRefinement> parameterRefinements) {
            this(
                    name,
                    parameters,
                    typeDescriptor,
                    isPublic,
                    isMutating,
                    body,
                    defaultValues,
                    minimumArity,
                    variadic,
                    parameterRefinements,
                    null);
        }

        public Method(
                Token name,
                List<Token> parameters,
                FunctionDescriptor typeDescriptor,
                boolean isPublic,
                boolean isMutating,
                List<Stmt> body,
                List<Expr> defaultValues,
                int minimumArity,
                boolean variadic) {
            this(
                    name,
                    parameters,
                    typeDescriptor,
                    isPublic,
                    isMutating,
                    body,
                    defaultValues,
                    minimumArity,
                    variadic,
                    List.of());
        }

        public Method(
                Token name,
                List<Token> parameters,
                FunctionDescriptor typeDescriptor,
                boolean isPublic,
                boolean isMutating,
                List<Stmt> body) {
            this(name, parameters, typeDescriptor, isPublic, isMutating, body, List.of(), parameters.size(), false);
        }

        public Method(
                Token name,
                List<Token> parameters,
                FunctionDescriptor typeDescriptor,
                boolean isPublic,
                boolean isMutating,
                List<Stmt> body,
                List<Expr> defaultValues) {
            this(
                    name,
                    parameters,
                    typeDescriptor,
                    isPublic,
                    isMutating,
                    body,
                    defaultValues,
                    Stmt.minimumArity(parameters, defaultValues),
                    false);
        }

        public Method(
                Token name,
                List<Token> parameters,
                FunctionDescriptor typeDescriptor,
                boolean isPublic,
                boolean isMutating,
                List<Stmt> body,
                List<Expr> defaultValues,
                int minimumArity) {
            this(name, parameters, typeDescriptor, isPublic, isMutating, body, defaultValues, minimumArity, false);
        }
    }

    record Pattern(
            Token name,
            List<PatternOutput> outputs,
            Expr condition,
            List<Stmt> body,
            boolean isPublic,
            boolean refutable) {
        public Pattern {
            outputs = List.copyOf(outputs);
            body = List.copyOf(body);
        }

        public Pattern(Token name, List<PatternOutput> outputs, Expr condition, List<Stmt> body, boolean isPublic) {
            this(name, outputs, condition, body, isPublic, condition != null);
        }

        public static String helperName(final String patternName) {
            return "$zeron$pattern$" + patternName;
        }

        /// Typed extractor helper emitted alongside the legacy `Object[]` helper. Same-compilation
        /// callers use it; separately compiled callers keep calling `helperName`.
        public static String typedHelperName(final String patternName) {
            return helperName(patternName) + "$typed";
        }

        public static String resultClassName(final String ownerName, final String patternName) {
            return ownerName + "$zeron$pattern$" + patternName + "$result";
        }

        public static String resultFieldName(final int index) {
            return "value$" + index;
        }
    }

    record PatternOutput(Token name, TypeDescriptor type) {}

    record ContractDecl(
            Token name,
            List<TypeParameterDescriptor> typeParameters,
            List<ContractUse> requiredContracts,
            List<ContractMethod> methods,
            List<ContractProperty> properties,
            boolean isPublic,
            boolean isSealed,
            boolean higherKinded,
            List<ContractUse> permittedClasses)
            implements Stmt, Decl {
        public ContractDecl {
            requiredContracts = List.copyOf(requiredContracts);
            permittedClasses = List.copyOf(permittedClasses);
        }
    }

    record ContractMethod(
            Token name,
            List<Token> parameters,
            FunctionDescriptor typeDescriptor,
            boolean isMutating,
            boolean isDefault,
            List<Stmt> body,
            List<Expr> defaultValues,
            int minimumArity,
            boolean variadic,
            boolean isStatic) {
        public ContractMethod {
            parameters = List.copyOf(parameters);
            body = List.copyOf(body);
            defaultValues = List.copyOf(defaultValues);
            Stmt.validateVariadic(parameters, typeDescriptor, variadic);
            final var fixedArity = Stmt.fixedArity(parameters, variadic);
            if (minimumArity < 0 || minimumArity > fixedArity || defaultValues.size() > fixedArity - minimumArity) {
                throw new IllegalArgumentException("Invalid contract-method minimum arity.");
            }
        }

        public ContractMethod(
                Token name, List<Token> parameters, FunctionDescriptor typeDescriptor, boolean isMutating) {
            this(
                    name,
                    parameters,
                    typeDescriptor,
                    isMutating,
                    false,
                    List.of(),
                    List.of(),
                    parameters.size(),
                    false,
                    false);
        }

        public ContractMethod(
                Token name,
                List<Token> parameters,
                FunctionDescriptor typeDescriptor,
                boolean isMutating,
                boolean isDefault,
                List<Stmt> body,
                List<Expr> defaultValues,
                int minimumArity,
                boolean variadic) {
            this(
                    name,
                    parameters,
                    typeDescriptor,
                    isMutating,
                    isDefault,
                    body,
                    defaultValues,
                    minimumArity,
                    variadic,
                    false);
        }

        public ContractMethod(
                Token name,
                List<Token> parameters,
                FunctionDescriptor typeDescriptor,
                boolean isMutating,
                boolean isDefault,
                List<Stmt> body) {
            this(
                    name,
                    parameters,
                    typeDescriptor,
                    isMutating,
                    isDefault,
                    body,
                    List.of(),
                    parameters.size(),
                    false,
                    false);
        }

        public ContractMethod(
                Token name,
                List<Token> parameters,
                FunctionDescriptor typeDescriptor,
                boolean isMutating,
                boolean isDefault,
                List<Stmt> body,
                List<Expr> defaultValues) {
            this(
                    name,
                    parameters,
                    typeDescriptor,
                    isMutating,
                    isDefault,
                    body,
                    defaultValues,
                    Stmt.minimumArity(parameters, defaultValues),
                    false,
                    false);
        }

        public ContractMethod(
                Token name,
                List<Token> parameters,
                FunctionDescriptor typeDescriptor,
                boolean isMutating,
                boolean isDefault,
                List<Stmt> body,
                List<Expr> defaultValues,
                int minimumArity) {
            this(name, parameters, typeDescriptor, isMutating, isDefault, body, defaultValues, minimumArity, false);
        }
    }

    record ContractProperty(Token name, TypeDescriptor type, boolean isMutating, boolean borrowReceiver) {
        public ContractProperty(Token name, TypeDescriptor type, boolean isMutating) {
            this(name, type, isMutating, false);
        }
    }

    record Property(
            Token name,
            TypeDescriptor type,
            Expr initializer,
            boolean isPublic,
            boolean isMutating,
            List<Stmt> getterBody,
            Token setterParameter,
            List<Stmt> setterBody,
            boolean canonicalConstructorParameter,
            boolean borrowReceiver) {
        public Property(
                Token name,
                TypeDescriptor type,
                Expr initializer,
                boolean isPublic,
                boolean isMutating,
                List<Stmt> getterBody,
                Token setterParameter,
                List<Stmt> setterBody) {
            this(
                    name,
                    type,
                    initializer,
                    isPublic,
                    isMutating,
                    getterBody,
                    setterParameter,
                    setterBody,
                    initializer == null && getterBody == null && setterBody == null,
                    false);
        }

        public Property(
                Token name,
                TypeDescriptor type,
                Expr initializer,
                boolean isPublic,
                boolean isMutating,
                List<Stmt> getterBody,
                Token setterParameter,
                List<Stmt> setterBody,
                boolean canonicalConstructorParameter) {
            this(
                    name,
                    type,
                    initializer,
                    isPublic,
                    isMutating,
                    getterBody,
                    setterParameter,
                    setterBody,
                    canonicalConstructorParameter,
                    false);
        }

        public boolean isCustom() {
            return getterBody != null || setterBody != null;
        }
    }

    record Break(Token keyword) implements Stmt {}

    record Continue(Token keyword) implements Stmt {}

    record Expression(Expr expression) implements Stmt {}

    record For(Token iterationBind, Token in, Expr iterable, Stmt body) implements Stmt {}

    record Function(
            Token name,
            List<Token> parameters,
            FunctionDescriptor typeDescriptor,
            List<Stmt> body,
            boolean isPublic,
            List<Expr> defaultValues,
            int minimumArity,
            boolean variadic,
            boolean predicate,
            String predicateEncoding,
            List<ParameterRefinement> parameterRefinements,
            ReturnRefinement returnRefinement)
            implements FunctionDeclaration {
        public Function {
            parameters = List.copyOf(parameters);
            body = List.copyOf(body);
            defaultValues = List.copyOf(defaultValues);
            parameterRefinements = Stmt.alignedList(parameterRefinements);
            Stmt.validateVariadic(parameters, typeDescriptor, variadic);
            final var fixedArity = Stmt.fixedArity(parameters, variadic);
            if (minimumArity < 0 || minimumArity > fixedArity || defaultValues.size() > fixedArity - minimumArity) {
                throw new IllegalArgumentException("Invalid function minimum arity.");
            }
            if (predicate && predicateEncoding != null && predicateEncoding.isBlank()) {
                throw new IllegalArgumentException("Predicate encoding must not be blank.");
            }
        }

        public Function(
                Token name,
                List<Token> parameters,
                FunctionDescriptor typeDescriptor,
                List<Stmt> body,
                boolean isPublic,
                List<Expr> defaultValues,
                int minimumArity,
                boolean variadic,
                boolean predicate,
                String predicateEncoding,
                List<ParameterRefinement> parameterRefinements) {
            this(
                    name,
                    parameters,
                    typeDescriptor,
                    body,
                    isPublic,
                    defaultValues,
                    minimumArity,
                    variadic,
                    predicate,
                    predicateEncoding,
                    parameterRefinements,
                    null);
        }

        public Function(
                Token name,
                List<Token> parameters,
                FunctionDescriptor typeDescriptor,
                List<Stmt> body,
                boolean isPublic) {
            this(name, parameters, typeDescriptor, body, isPublic, List.of(), parameters.size(), false, false, null);
        }

        public Function(
                Token name,
                List<Token> parameters,
                FunctionDescriptor typeDescriptor,
                List<Stmt> body,
                boolean isPublic,
                List<Expr> defaultValues) {
            this(
                    name,
                    parameters,
                    typeDescriptor,
                    body,
                    isPublic,
                    defaultValues,
                    Stmt.minimumArity(parameters, defaultValues),
                    false,
                    false,
                    null);
        }

        public Function(
                Token name,
                List<Token> parameters,
                FunctionDescriptor typeDescriptor,
                List<Stmt> body,
                boolean isPublic,
                List<Expr> defaultValues,
                int minimumArity) {
            this(name, parameters, typeDescriptor, body, isPublic, defaultValues, minimumArity, false, false, null);
        }

        public Function(
                Token name,
                List<Token> parameters,
                FunctionDescriptor typeDescriptor,
                List<Stmt> body,
                boolean isPublic,
                List<Expr> defaultValues,
                int minimumArity,
                boolean variadic) {
            this(name, parameters, typeDescriptor, body, isPublic, defaultValues, minimumArity, variadic, false, null);
        }

        public Function(
                Token name,
                List<Token> parameters,
                FunctionDescriptor typeDescriptor,
                List<Stmt> body,
                boolean isPublic,
                List<Expr> defaultValues,
                int minimumArity,
                boolean variadic,
                boolean predicate) {
            this(
                    name,
                    parameters,
                    typeDescriptor,
                    body,
                    isPublic,
                    defaultValues,
                    minimumArity,
                    variadic,
                    predicate,
                    null,
                    List.of());
        }

        public Function(
                Token name,
                List<Token> parameters,
                FunctionDescriptor typeDescriptor,
                List<Stmt> body,
                boolean isPublic,
                List<Expr> defaultValues,
                int minimumArity,
                boolean variadic,
                boolean predicate,
                String predicateEncoding) {
            this(
                    name,
                    parameters,
                    typeDescriptor,
                    body,
                    isPublic,
                    defaultValues,
                    minimumArity,
                    variadic,
                    predicate,
                    predicateEncoding,
                    List.of());
        }
    }

    record ExternalFunction(
            Token name,
            List<Token> parameters,
            FunctionDescriptor typeDescriptor,
            boolean isPublic,
            List<Expr> defaultValues,
            int minimumArity,
            boolean variadic,
            List<ExternalExceptionMapping> exceptionMappings)
            implements FunctionDeclaration {
        public ExternalFunction {
            parameters = List.copyOf(parameters);
            defaultValues = List.copyOf(defaultValues);
            exceptionMappings = List.copyOf(exceptionMappings);
            Stmt.validateVariadic(parameters, typeDescriptor, variadic);
            final var fixedArity = Stmt.fixedArity(parameters, variadic);
            if (minimumArity < 0 || minimumArity > fixedArity || defaultValues.size() > fixedArity - minimumArity) {
                throw new IllegalArgumentException("Invalid external-function minimum arity.");
            }
        }

        public ExternalFunction(
                Token name, List<Token> parameters, FunctionDescriptor typeDescriptor, boolean isPublic) {
            this(name, parameters, typeDescriptor, isPublic, List.of(), parameters.size(), false, List.of());
        }

        public ExternalFunction(
                Token name,
                List<Token> parameters,
                FunctionDescriptor typeDescriptor,
                boolean isPublic,
                List<Expr> defaultValues) {
            this(
                    name,
                    parameters,
                    typeDescriptor,
                    isPublic,
                    defaultValues,
                    Stmt.minimumArity(parameters, defaultValues),
                    false,
                    List.of());
        }

        public ExternalFunction(
                Token name,
                List<Token> parameters,
                FunctionDescriptor typeDescriptor,
                boolean isPublic,
                List<Expr> defaultValues,
                int minimumArity) {
            this(name, parameters, typeDescriptor, isPublic, defaultValues, minimumArity, false, List.of());
        }
    }

    record ExternalClass(
            Token name,
            String javaBinaryName,
            boolean isPublic,
            List<ExternalConstructor> constructors,
            List<ExternalMethod> methods,
            List<ExternalStaticProperty> staticProperties)
            implements Stmt, Decl {
        public ExternalClass {
            constructors = List.copyOf(constructors);
            methods = List.copyOf(methods);
            staticProperties = List.copyOf(staticProperties);
        }
    }

    record ExternalConstructor(
            Token name,
            List<Token> parameters,
            List<TypeDescriptor> parameterTypes,
            boolean isPublic,
            List<ExternalExceptionMapping> exceptionMappings) {
        public ExternalConstructor {
            parameters = List.copyOf(parameters);
            parameterTypes = List.copyOf(parameterTypes);
            exceptionMappings = List.copyOf(exceptionMappings);
            if (parameters.size() != parameterTypes.size()) {
                throw new IllegalArgumentException("External constructor parameter names and types must align.");
            }
        }

        public ExternalConstructor(
                Token name, List<Token> parameters, List<TypeDescriptor> parameterTypes, boolean isPublic) {
            this(name, parameters, parameterTypes, isPublic, List.of());
        }
    }

    record ExternalMethod(
            Token name,
            List<Token> parameters,
            FunctionDescriptor typeDescriptor,
            boolean isPublic,
            boolean isStatic,
            boolean isMutating,
            List<Expr> defaultValues,
            List<ExternalExceptionMapping> exceptionMappings) {
        public ExternalMethod {
            parameters = List.copyOf(parameters);
            defaultValues = List.copyOf(defaultValues);
            exceptionMappings = List.copyOf(exceptionMappings);
        }

        public ExternalMethod(
                Token name,
                List<Token> parameters,
                FunctionDescriptor typeDescriptor,
                boolean isPublic,
                boolean isMutating) {
            this(name, parameters, typeDescriptor, isPublic, false, isMutating, List.of(), List.of());
        }
    }

    record ExternalExceptionMapping(
            TypeDescriptor javaExceptionType, TypeDescriptor effectType, Token constructorName) {}

    record ExternalStaticProperty(Token name, TypeDescriptor type, boolean isPublic) {}

    record If(Token paren, Expr condition, Stmt thenBranch, Stmt elseBranch) implements Stmt {}

    record Return(Expr value, Token location) implements Stmt {}

    record Var(Token name, TypeDescriptor type, Expr initializer, BindingMutability mutability, boolean isPublic)
            implements Stmt, Decl {
        public Var(
                final Token name,
                final TypeDescriptor type,
                final Expr initializer,
                final BindingMutability mutability) {
            this(name, type, initializer, mutability, false);
        }
    }

    record While(Token keyword, Expr condition, Stmt body) implements Stmt {}
}
