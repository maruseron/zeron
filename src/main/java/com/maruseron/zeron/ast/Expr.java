package com.maruseron.zeron.ast;

import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.IterationProtocol;
import com.maruseron.zeron.domain.JavaCallTarget;
import com.maruseron.zeron.domain.JavaFieldTarget;
import com.maruseron.zeron.domain.JavaSamTarget;
import com.maruseron.zeron.domain.NewtypeValidation;
import com.maruseron.zeron.domain.ResolvedIntrinsicOperation;
import com.maruseron.zeron.domain.SinkProtocol;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeParameterDescriptor;
import com.maruseron.zeron.domain.WitnessReference;
import com.maruseron.zeron.scan.SuffixableNumber;
import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.scan.TokenType;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public sealed interface Expr {

    enum EvidenceHandleKind {
        STATIC,
        INTERFACE_STATIC,
        VIRTUAL,
        INTERFACE
    }

    record EvidenceArgument(
            TypeParameterDescriptor parameter,
            int boundIndex,
            int constructorIndex,
            String ownerName,
            String constructorName,
            FunctionDescriptor signature,
            Token forwardToken,
            boolean instanceMethod,
            EvidenceHandleKind handleKind,
            List<EvidenceArgument> prerequisiteEvidence) {
        public EvidenceArgument {
            prerequisiteEvidence = List.copyOf(prerequisiteEvidence);
        }

        public EvidenceArgument(
                final TypeParameterDescriptor parameter,
                final int boundIndex,
                final int constructorIndex,
                final String ownerName,
                final String constructorName,
                final FunctionDescriptor signature,
                final Token forwardToken,
                final boolean instanceMethod,
                final EvidenceHandleKind handleKind) {
            this(
                    parameter,
                    boundIndex,
                    constructorIndex,
                    ownerName,
                    constructorName,
                    signature,
                    forwardToken,
                    instanceMethod,
                    handleKind,
                    List.of());
        }

        public EvidenceArgument(
                final TypeParameterDescriptor parameter,
                final int boundIndex,
                final int constructorIndex,
                final String ownerName,
                final String constructorName,
                final FunctionDescriptor signature,
                final Token forwardToken) {
            this(
                    parameter,
                    boundIndex,
                    constructorIndex,
                    ownerName,
                    constructorName,
                    signature,
                    forwardToken,
                    false,
                    EvidenceHandleKind.STATIC);
        }

        public EvidenceArgument(
                final TypeParameterDescriptor parameter,
                final int boundIndex,
                final int constructorIndex,
                final String ownerName,
                final String constructorName,
                final FunctionDescriptor signature,
                final Token forwardToken,
                final boolean instanceMethod) {
            this(
                    parameter,
                    boundIndex,
                    constructorIndex,
                    ownerName,
                    constructorName,
                    signature,
                    forwardToken,
                    instanceMethod,
                    EvidenceHandleKind.STATIC);
        }
    }

    static Token evidenceToken(
            final TypeParameterDescriptor parameter, final int boundIndex, final int constructorIndex) {
        final var source = parameter.evidenceParameter();
        return new Token(
                TokenType.IDENTIFIER,
                "$zeron$evidence$" + source.scopeId() + "$" + source.name() + "$" + boundIndex + "$" + constructorIndex,
                null,
                -1);
    }

    static Token reifiedToken(final TypeParameterDescriptor parameter) {
        final var source = parameter.reifiedParameter();
        return new Token(TokenType.IDENTIFIER, "$zeron$reified$" + source.scopeId() + "$" + source.name(), null, -1);
    }

    static Token methodEvidenceToken(
            final TypeParameterDescriptor parameter, final int boundIndex, final int methodIndex) {
        final var source = parameter.evidenceParameter();
        return new Token(
                TokenType.IDENTIFIER,
                "$zeron$evidence$" + source.scopeId() + "$" + source.name() + "$" + boundIndex + "$method$"
                        + methodIndex,
                null,
                -1);
    }

    TypeDescriptor getType();

    void setType(final TypeDescriptor type);

    final class AnonymousObject implements Expr {
        private final Token keyword;
        private final List<Stmt.ContractUse> contracts;
        private Stmt.ClassDecl declaration;
        private List<Expr> initializers;
        private TypeDescriptor type = TypeDescriptor.ofInfer();
        private String generatedClassName;
        private boolean declarationResolved;

        public AnonymousObject(
                final Token keyword,
                final List<Stmt.ContractUse> contracts,
                final Stmt.ClassDecl declaration,
                final List<Expr> initializers) {
            this.keyword = keyword;
            this.contracts = List.copyOf(contracts);
            this.declaration = declaration;
            this.initializers = List.copyOf(initializers);
        }

        public Token keyword() {
            return keyword;
        }

        public List<Stmt.ContractUse> contracts() {
            return contracts;
        }

        public Stmt.ClassDecl declaration() {
            return declaration;
        }

        public void setDeclaration(final Stmt.ClassDecl declaration) {
            this.declaration = declaration;
        }

        public List<Expr> initializers() {
            return initializers;
        }

        public void setInitializers(final List<Expr> initializers) {
            this.initializers = List.copyOf(initializers);
        }

        public String generatedClassName() {
            return generatedClassName;
        }

        public void setGeneratedClassName(final String name) {
            generatedClassName = name;
        }

        public boolean declarationResolved() {
            return declarationResolved;
        }

        public void markDeclarationResolved() {
            declarationResolved = true;
        }

        @Override
        public TypeDescriptor getType() {
            return type;
        }

        @Override
        public void setType(final TypeDescriptor type) {
            this.type = type;
        }
    }

    final class MemberCall implements Expr {
        public final Expr receiver;
        public final Token name;
        public final Token paren;
        public List<Expr> arguments;
        public final List<TypeDescriptor> explicitTypeArguments;
        private List<TypeDescriptor> explicitOwnerTypeArguments = List.of();
        private List<List<WitnessReference>> explicitOwnerTypeArgumentWitnesses = List.of();
        private List<List<WitnessReference>> explicitTypeArgumentWitnesses = List.of();
        private final boolean safeNavigation;
        private TypeDescriptor type;
        private FunctionDescriptor resolvedDescriptor;
        private Stmt.Method resolvedSourceMethod;
        private Stmt.ContractMethod resolvedContractMethod;
        private Stmt.ExtensionMethod resolvedExtensionMethod;
        private Call namespaceCall;
        private Property functionProperty;
        private Token receiverFunctionSymbol;
        private String resolvedClassName;
        private boolean sumCaseFactory;
        private boolean internalNewtypeConstructor;
        private NewtypeValidation newtypeValidation = NewtypeValidation.NONE;
        private String resolvedOwnerName;
        private String resolvedJvmMethodName;
        private boolean receiverRequiresCast;
        private JavaCallTarget javaCallTarget;
        private TypeDescriptor variadicElementType;
        private int variadicFixedArity = -1;
        private Token witnessEvidenceToken;
        private FunctionDescriptor witnessFactoryType;
        private boolean witnessEvidenceIsMethod;
        private boolean witnessEvidenceHasReceiver = true;
        private String witnessMethodOwner;
        private String witnessMethodName;
        private FunctionDescriptor witnessMethodType;
        private boolean witnessMethodHasReceiver = true;
        private TypeDescriptor requiredContractType;
        private TypeDescriptor typeLevelConstructor;
        private boolean witnessDispatched;
        private List<EvidenceArgument> evidenceArguments = List.of();
        private List<TypeDescriptor> reifiedArguments = List.of();
        private int spreadArgumentIndex = -1;
        private Token spreadToken;
        private List<Token> witnessSelection = List.of();
        private boolean resumeCall;
        private boolean continuationResume;
        private boolean continuationCancel;
        private boolean continuationIsDone;

        public MemberCall(
                Expr receiver,
                Token name,
                Token paren,
                List<Expr> arguments,
                List<TypeDescriptor> explicitTypeArguments,
                TypeDescriptor type) {
            this(receiver, name, paren, arguments, explicitTypeArguments, type, false);
        }

        public MemberCall(
                Expr receiver,
                Token name,
                Token paren,
                List<Expr> arguments,
                List<TypeDescriptor> explicitTypeArguments,
                TypeDescriptor type,
                boolean safeNavigation) {
            this.receiver = receiver;
            this.name = name;
            this.paren = paren;
            this.arguments = new ArrayList<>(arguments);
            this.explicitTypeArguments = List.copyOf(explicitTypeArguments);
            this.type = type;
            this.safeNavigation = safeNavigation;
        }

        public TypeDescriptor getType() {
            return type;
        }

        public void setType(TypeDescriptor type) {
            this.type = type;
        }

        public void appendArgument(final Expr argument) {
            arguments.add(argument);
        }

        public boolean safeNavigation() {
            return safeNavigation;
        }

        public List<TypeDescriptor> explicitOwnerTypeArguments() {
            return explicitOwnerTypeArguments;
        }

        public void setExplicitOwnerTypeArguments(final List<TypeDescriptor> typeArguments) {
            explicitOwnerTypeArguments = List.copyOf(typeArguments);
        }

        public List<List<WitnessReference>> explicitOwnerTypeArgumentWitnesses() {
            return explicitOwnerTypeArgumentWitnesses;
        }

        public void setExplicitOwnerTypeArgumentWitnesses(final List<List<WitnessReference>> witnesses) {
            explicitOwnerTypeArgumentWitnesses = witnesses == null ? List.of() : List.copyOf(witnesses);
        }

        public List<List<WitnessReference>> explicitTypeArgumentWitnesses() {
            return explicitTypeArgumentWitnesses;
        }

        public void setExplicitTypeArgumentWitnesses(final List<List<WitnessReference>> witnesses) {
            explicitTypeArgumentWitnesses = witnesses == null ? List.of() : List.copyOf(witnesses);
        }

        public FunctionDescriptor resolvedDescriptor() {
            return resolvedDescriptor;
        }

        public void setResolvedDescriptor(FunctionDescriptor descriptor) {
            resolvedDescriptor = descriptor;
        }

        public Stmt.Method resolvedSourceMethod() {
            return resolvedSourceMethod;
        }

        public void setResolvedSourceMethod(final Stmt.Method method) {
            resolvedSourceMethod = method;
        }

        public Stmt.ContractMethod resolvedContractMethod() {
            return resolvedContractMethod;
        }

        public void setResolvedContractMethod(final Stmt.ContractMethod method) {
            resolvedContractMethod = method;
        }

        public Stmt.ExtensionMethod resolvedExtensionMethod() {
            return resolvedExtensionMethod;
        }

        public void setResolvedExtensionMethod(final Stmt.ExtensionMethod method) {
            resolvedExtensionMethod = method;
        }

        public Call namespaceCall() {
            return namespaceCall;
        }

        public void setNamespaceCall(final Call call) {
            namespaceCall = call;
        }

        public Property functionProperty() {
            return functionProperty;
        }

        public void setFunctionProperty(final Property property) {
            functionProperty = property;
        }

        public Token receiverFunctionSymbol() {
            return receiverFunctionSymbol;
        }

        public void setReceiverFunctionSymbol(final Token token) {
            receiverFunctionSymbol = token;
        }

        public String resolvedClassName() {
            return resolvedClassName;
        }

        public void setResolvedClassName(String className) {
            resolvedClassName = className;
        }

        public boolean sumCaseFactory() {
            return sumCaseFactory;
        }

        public void setSumCaseFactory(final boolean value) {
            sumCaseFactory = value;
        }

        public boolean internalNewtypeConstructor() {
            return internalNewtypeConstructor;
        }

        public void setInternalNewtypeConstructor(final boolean value) {
            internalNewtypeConstructor = value;
        }

        public NewtypeValidation newtypeValidation() {
            return newtypeValidation;
        }

        public void setNewtypeValidation(final NewtypeValidation value) {
            newtypeValidation = value;
        }

        public String resolvedOwnerName() {
            return resolvedOwnerName;
        }

        public void setResolvedOwnerName(String name) {
            resolvedOwnerName = name;
        }

        public String resolvedJvmMethodName() {
            return resolvedJvmMethodName;
        }

        public void setResolvedJvmMethodName(String name) {
            resolvedJvmMethodName = name;
        }

        public boolean receiverRequiresCast() {
            return receiverRequiresCast;
        }

        public void setReceiverRequiresCast(boolean value) {
            receiverRequiresCast = value;
        }

        public JavaCallTarget javaCallTarget() {
            return javaCallTarget;
        }

        public void setJavaCallTarget(final JavaCallTarget target) {
            javaCallTarget = target;
        }

        public TypeDescriptor variadicElementType() {
            return variadicElementType;
        }

        public int variadicFixedArity() {
            return variadicFixedArity;
        }

        public void setVariadic(final TypeDescriptor elementType, final int fixedArity) {
            variadicElementType = elementType;
            variadicFixedArity = fixedArity;
        }

        public Token witnessEvidenceToken() {
            return witnessEvidenceToken;
        }

        public FunctionDescriptor witnessFactoryType() {
            return witnessFactoryType;
        }

        public boolean witnessEvidenceIsMethod() {
            return witnessEvidenceIsMethod;
        }

        public boolean witnessEvidenceHasReceiver() {
            return witnessEvidenceHasReceiver;
        }

        public void setWitnessEvidence(final Token token, final FunctionDescriptor factoryType) {
            witnessEvidenceToken = token;
            witnessFactoryType = factoryType;
            witnessEvidenceIsMethod = false;
            witnessEvidenceHasReceiver = false;
        }

        public void setWitnessMethodEvidence(final Token token, final FunctionDescriptor methodType) {
            setWitnessMethodEvidence(token, methodType, true);
        }

        public void setWitnessMethodEvidence(
                final Token token, final FunctionDescriptor methodType, final boolean hasReceiver) {
            witnessEvidenceToken = token;
            witnessFactoryType = methodType;
            witnessEvidenceIsMethod = true;
            witnessEvidenceHasReceiver = hasReceiver;
        }

        public String witnessMethodOwner() {
            return witnessMethodOwner;
        }

        public String witnessMethodName() {
            return witnessMethodName;
        }

        public FunctionDescriptor witnessMethodType() {
            return witnessMethodType;
        }

        public boolean witnessMethodHasReceiver() {
            return witnessMethodHasReceiver;
        }

        public TypeDescriptor requiredContractType() {
            return requiredContractType;
        }

        public void setRequiredContractType(final TypeDescriptor contractType) {
            requiredContractType = contractType;
        }
        /// The constructor pattern a compiler-lowered type-level call was written for, such as
        /// `Result<_, String>` in `do<Result<_, String>>`. Used to fix a witness's type arguments.
        public TypeDescriptor typeLevelConstructor() {
            return typeLevelConstructor;
        }

        public void setTypeLevelConstructor(final TypeDescriptor constructor) {
            typeLevelConstructor = constructor;
        }

        public boolean witnessDispatched() {
            return witnessDispatched;
        }

        public void setWitnessDispatched(final boolean value) {
            witnessDispatched = value;
        }

        public void setWitnessMethod(final String owner, final String methodName, final FunctionDescriptor methodType) {
            setWitnessMethod(owner, methodName, methodType, true);
        }

        public void setWitnessMethod(
                final String owner,
                final String methodName,
                final FunctionDescriptor methodType,
                final boolean hasReceiver) {
            witnessMethodOwner = owner;
            witnessMethodName = methodName;
            witnessMethodType = methodType;
            witnessMethodHasReceiver = hasReceiver;
        }

        public List<EvidenceArgument> evidenceArguments() {
            return evidenceArguments;
        }

        public void setEvidenceArguments(final List<EvidenceArgument> arguments) {
            evidenceArguments = List.copyOf(arguments);
        }

        public List<TypeDescriptor> reifiedArguments() {
            return reifiedArguments;
        }

        public void setReifiedArguments(final List<TypeDescriptor> arguments) {
            reifiedArguments = List.copyOf(arguments);
        }

        public List<Token> witnessSelection() {
            return witnessSelection;
        }

        public void setWitnessSelection(final List<Token> selection) {
            witnessSelection = List.copyOf(selection);
        }
        /// Marks `k.resume(value)`. A level-2 tail resume lowers to the value itself; a level-3
        /// resume lowers to a `zeron.runtime.Cont.resume` call.
        public boolean resumeCall() {
            return resumeCall;
        }

        public void setResumeCall(final boolean value) {
            resumeCall = value;
        }
        /// Whether this resume call targets a level-3 `Cont` instead of a tail-only token.
        public boolean continuationResume() {
            return continuationResume;
        }

        public void setContinuationResume(final boolean value) {
            continuationResume = value;
        }
        /// Whether this call is `k.cancel()` on a level-3 continuation.
        public boolean continuationCancel() {
            return continuationCancel;
        }

        public void setContinuationCancel(final boolean value) {
            continuationCancel = value;
        }
        /// Whether this call is `k.isDone()` on a level-3 continuation.
        public boolean continuationIsDone() {
            return continuationIsDone;
        }

        public void setContinuationIsDone(final boolean value) {
            continuationIsDone = value;
        }

        public int spreadArgumentIndex() {
            return spreadArgumentIndex;
        }

        public Token spreadToken() {
            return spreadToken;
        }

        public void setSpreadArgument(final int index, final Token token) {
            spreadArgumentIndex = index;
            spreadToken = token;
        }

        @Override
        public String toString() {
            return "MemberCall[" + receiver + "." + name + "]";
        }
    }

    final class Property implements Expr {
        public final Expr receiver;
        public final Token name;
        private final boolean safeNavigation;
        private TypeDescriptor type;
        private ResolvedIntrinsicOperation intrinsicOperation;
        private String resolvedOwnerName;
        private boolean resolvedAsProperty;
        private boolean stableMember;
        private boolean borrowReceiverProperty;
        private int sumPayloadIndex = -1;
        private JavaFieldTarget javaFieldTarget;
        private Token namespaceValueSymbol;
        private Stmt.Var namespaceValueDeclaration;
        private MemberCall extensionCall;

        public Property(Expr receiver, Token name, TypeDescriptor type) {
            this(receiver, name, type, false);
        }

        public Property(Expr receiver, Token name, TypeDescriptor type, boolean safeNavigation) {
            this.receiver = receiver;
            this.name = name;
            this.type = type;
            this.safeNavigation = safeNavigation;
        }

        public TypeDescriptor getType() {
            return type;
        }

        public void setType(TypeDescriptor type) {
            this.type = type;
        }

        public boolean safeNavigation() {
            return safeNavigation;
        }

        public ResolvedIntrinsicOperation intrinsicOperation() {
            return intrinsicOperation;
        }

        public void setIntrinsicOperation(ResolvedIntrinsicOperation operation) {
            intrinsicOperation = operation;
        }

        public String resolvedOwnerName() {
            return resolvedOwnerName;
        }

        public void setResolvedOwnerName(final String ownerName) {
            resolvedOwnerName = ownerName;
        }

        public boolean resolvedAsProperty() {
            return resolvedAsProperty;
        }

        public void setResolvedAsProperty(final boolean value) {
            resolvedAsProperty = value;
        }

        public boolean stableMember() {
            return stableMember;
        }

        public void setStableMember(final boolean value) {
            stableMember = value;
        }

        public boolean borrowReceiverProperty() {
            return borrowReceiverProperty;
        }

        public void setBorrowReceiverProperty(final boolean value) {
            borrowReceiverProperty = value;
        }

        public int sumPayloadIndex() {
            return sumPayloadIndex;
        }

        public void setSumPayloadIndex(final int index) {
            sumPayloadIndex = index;
        }

        public JavaFieldTarget javaFieldTarget() {
            return javaFieldTarget;
        }

        public void setJavaFieldTarget(final JavaFieldTarget target) {
            javaFieldTarget = target;
        }

        public Token namespaceValueSymbol() {
            return namespaceValueSymbol;
        }

        public Stmt.Var namespaceValueDeclaration() {
            return namespaceValueDeclaration;
        }

        public void setNamespaceValue(final Token symbol, final Stmt.Var declaration) {
            namespaceValueSymbol = symbol;
            namespaceValueDeclaration = declaration;
        }

        public MemberCall extensionCall() {
            return extensionCall;
        }

        public void setExtensionCall(final MemberCall call) {
            extensionCall = call;
        }
    }

    final class PropertyAssignment implements Expr {
        public final Property property;
        public final Expr value;
        private TypeDescriptor type;

        public PropertyAssignment(Property property, Expr value, TypeDescriptor type) {
            this.property = property;
            this.value = value;
            this.type = type;
        }

        public TypeDescriptor getType() {
            return type;
        }

        public void setType(TypeDescriptor type) {
            this.type = type;
        }
    }

    /// The kind of callable selected by a `Type::name` reference when no property matches.
    public enum CallableReferenceKind {
        METHOD,
        STATIC,
        CONSTRUCTOR
    }

    /// A statically resolved property or callable reference written `Type::name`.
    final class PropertyReference implements Expr {
        public final Token operator;
        public final Token propertyName;
        private TypeDescriptor ownerType;
        private TypeDescriptor type;
        private String declaringTypeName;
        private String identity;
        private Token propertyToken;
        private Lambda reader;
        private Lambda writer;
        private TypeDescriptor codeModelType;
        private CallableReferenceKind callableKind;
        private Lambda callable;
        private Token callableToken;
        private List<TypeDescriptor> explicitTypeArguments = List.of();
        private boolean resolved;
        private boolean converted;

        public PropertyReference(final Token operator, final TypeDescriptor ownerType, final Token propertyName) {
            this.operator = operator;
            this.ownerType = ownerType;
            this.propertyName = propertyName;
            this.type = TypeDescriptor.ofInfer();
        }

        @Override
        public TypeDescriptor getType() {
            return type;
        }

        @Override
        public void setType(final TypeDescriptor type) {
            this.type = type;
        }

        public TypeDescriptor ownerType() {
            return ownerType;
        }

        public void setOwnerType(final TypeDescriptor ownerType) {
            this.ownerType = ownerType;
        }

        public String declaringTypeName() {
            return declaringTypeName;
        }

        public void setDeclaringTypeName(final String declaringTypeName) {
            this.declaringTypeName = declaringTypeName;
        }

        public String identity() {
            return identity;
        }

        public void setIdentity(final String identity) {
            this.identity = identity;
        }

        public Token propertyToken() {
            return propertyToken;
        }

        public void setPropertyToken(final Token propertyToken) {
            this.propertyToken = propertyToken;
        }

        public Lambda reader() {
            return reader;
        }

        public void setReader(final Lambda reader) {
            this.reader = reader;
        }

        public Lambda writer() {
            return writer;
        }

        public void setWriter(final Lambda writer) {
            this.writer = writer;
        }

        public TypeDescriptor codeModelType() {
            return codeModelType;
        }

        public void setCodeModelType(final TypeDescriptor codeModelType) {
            this.codeModelType = codeModelType;
        }

        public boolean resolved() {
            return resolved;
        }

        public void markResolved() {
            resolved = true;
        }

        public boolean converted() {
            return converted;
        }

        public void markConverted() {
            converted = true;
        }

        public CallableReferenceKind callableKind() {
            return callableKind;
        }

        public void setCallableKind(final CallableReferenceKind callableKind) {
            this.callableKind = callableKind;
        }

        public boolean isCallableReference() {
            return callableKind != null;
        }

        public Lambda callable() {
            return callable;
        }

        public void setCallable(final Lambda callable) {
            this.callable = callable;
        }

        public Token callableToken() {
            return callableToken;
        }

        public void setCallableToken(final Token callableToken) {
            this.callableToken = callableToken;
        }

        public List<TypeDescriptor> explicitTypeArguments() {
            return explicitTypeArguments;
        }

        public void setExplicitTypeArguments(final List<TypeDescriptor> explicitTypeArguments) {
            this.explicitTypeArguments = List.copyOf(explicitTypeArguments);
        }
    }

    /// The identity of a property declaration, without building a `PropertyRef`.
    ///
    /// A reference also carries a reader function, which only source-level references need.
    /// Compiler-generated descriptors identify mapped properties by identity alone, so they emit
    /// the id directly; this expression is not writable in source.
    final class PropertyIdReference implements Expr {
        public final String owner;
        public final Token propertyName;
        private TypeDescriptor type;

        public PropertyIdReference(final String owner, final Token propertyName, final TypeDescriptor type) {
            this.owner = owner;
            this.propertyName = propertyName;
            this.type = type;
        }

        @Override
        public TypeDescriptor getType() {
            return type;
        }

        @Override
        public void setType(final TypeDescriptor type) {
            this.type = type;
        }
    }

    final class PropertyCompoundAssignment implements Expr {
        public final Property property;
        public final Token operator;
        public final Expr value;
        private TypeDescriptor type;
        private Binary resolvedOperation;

        public PropertyCompoundAssignment(Property property, Token operator, Expr value) {
            this.property = property;
            this.operator = operator;
            this.value = value;
            this.type = TypeDescriptor.ofUnit();
        }

        public TypeDescriptor getType() {
            return type;
        }

        public void setType(TypeDescriptor type) {
            this.type = type;
        }

        public Binary resolvedOperation() {
            return resolvedOperation;
        }

        public void setResolvedOperation(final Binary operation) {
            resolvedOperation = operation;
        }
    }

    final class Assignment implements Expr {
        public final Token name;
        public final Expr value;
        private TypeDescriptor type;
        private Token resolvedSymbolToken;
        private String dataFieldOwner;
        private TypeDescriptor dataFieldType;
        private PropertyAssignment implicitPropertyAssignment;

        public Assignment(Token name, Expr value, TypeDescriptor type) {
            this.name = name;
            this.value = value;
            this.type = type;
        }

        public TypeDescriptor getType() {
            return type;
        }

        public void setType(TypeDescriptor type) {
            this.type = type;
        }

        public Token resolvedSymbolToken() {
            return resolvedSymbolToken == null ? name : resolvedSymbolToken;
        }

        public void setResolvedSymbolToken(final Token token) {
            resolvedSymbolToken = token;
        }

        public String dataFieldOwner() {
            return dataFieldOwner;
        }

        public TypeDescriptor dataFieldType() {
            return dataFieldType;
        }

        public void setDataFieldTarget(final String owner, final TypeDescriptor fieldType) {
            dataFieldOwner = owner;
            dataFieldType = fieldType;
        }

        public PropertyAssignment implicitPropertyAssignment() {
            return implicitPropertyAssignment;
        }

        public void setImplicitPropertyAssignment(final PropertyAssignment assignment) {
            implicitPropertyAssignment = assignment;
        }

        public boolean equals(Object obj) {
            if (obj == this) return true;
            if (!(obj instanceof Assignment that)) return false;
            return Objects.equals(this.name, that.name)
                    && Objects.equals(this.value, that.value)
                    && Objects.equals(this.type, that.type);
        }

        public int hashCode() {
            return Objects.hash(name, value, type);
        }

        public String toString() {
            return "Assignment[" + "name=" + name + ", " + "value=" + value + ", " + "type=" + type + ']';
        }
    }

    final class CoalesceAssignment implements Expr {
        public final Token name;
        public final Expr value;
        private TypeDescriptor type;

        public CoalesceAssignment(final Token name, final Expr value) {
            this.name = name;
            this.value = value;
            this.type = TypeDescriptor.ofInfer();
        }

        public TypeDescriptor getType() {
            return type;
        }

        public void setType(final TypeDescriptor resolvedType) {
            type = resolvedType;
        }
    }

    final class ArrayLiteral implements Expr {
        public final List<Expr> elements;
        public final Token openBracket;
        private TypeDescriptor type;
        private ResolvedIntrinsicOperation intrinsicOperation;
        private MemberCall aggregateCall;

        public ArrayLiteral(List<Expr> elements, TypeDescriptor type) {
            this(elements, type, new Token(TokenType.LEFT_BRACKET, "[", null, 1));
        }

        public ArrayLiteral(List<Expr> elements, TypeDescriptor type, Token openBracket) {
            this.elements = List.copyOf(elements);
            this.type = type;
            this.openBracket = openBracket;
        }

        public TypeDescriptor getType() {
            return type;
        }

        public void setType(TypeDescriptor type) {
            this.type = type;
        }

        public ResolvedIntrinsicOperation intrinsicOperation() {
            return intrinsicOperation;
        }

        public void setIntrinsicOperation(ResolvedIntrinsicOperation operation) {
            intrinsicOperation = operation;
        }

        public MemberCall aggregateCall() {
            return aggregateCall;
        }

        public void setAggregateCall(MemberCall call) {
            aggregateCall = call;
        }
    }

    final class Index implements Expr {
        public final Expr array;
        public final Expr index;
        private TypeDescriptor type;
        private ResolvedIntrinsicOperation intrinsicOperation;
        /// The resolved `Index.fetch` call for a capability receiver, or null for intrinsic arrays.
        private MemberCall resolvedCall;

        public Index(Expr array, Expr index, TypeDescriptor type) {
            this.array = array;
            this.index = index;
            this.type = type;
        }

        public TypeDescriptor getType() {
            return type;
        }

        public void setType(TypeDescriptor type) {
            this.type = type;
        }

        public ResolvedIntrinsicOperation intrinsicOperation() {
            return intrinsicOperation;
        }

        public void setIntrinsicOperation(ResolvedIntrinsicOperation operation) {
            intrinsicOperation = operation;
        }

        public MemberCall resolvedCall() {
            return resolvedCall;
        }

        public void setResolvedCall(MemberCall call) {
            resolvedCall = call;
        }
    }

    final class IndexAssignment implements Expr {
        public final Expr array;
        public final Expr index;
        public final Expr value;
        public final Token operator;
        private TypeDescriptor type;
        private ResolvedIntrinsicOperation intrinsicOperation;
        /// The resolved `MutableIndex.set` call for a capability receiver, or null for arrays.
        private MemberCall resolvedCall;

        public IndexAssignment(Expr array, Expr index, Expr value, Token operator, TypeDescriptor type) {
            this.array = array;
            this.index = index;
            this.value = value;
            this.operator = operator;
            this.type = type;
        }

        public TypeDescriptor getType() {
            return type;
        }

        public void setType(TypeDescriptor type) {
            this.type = type;
        }

        public ResolvedIntrinsicOperation intrinsicOperation() {
            return intrinsicOperation;
        }

        public void setIntrinsicOperation(ResolvedIntrinsicOperation operation) {
            intrinsicOperation = operation;
        }

        public MemberCall resolvedCall() {
            return resolvedCall;
        }

        public void setResolvedCall(MemberCall call) {
            resolvedCall = call;
        }
    }

    final class Binary implements Expr {
        public final Expr left;
        public final Token operator;
        public final Expr right;
        private TypeDescriptor type;
        private MemberCall displayCall;
        private MemberCall comparisonCall;
        private MemberCall operatorCall;
        private EvidenceArgument synthesizedEqualityEvidence;
        private String containerEqualityOwner;
        private EvidenceArgument containerEqualityEvidence;
        private boolean builtInStringification;
        private boolean nullableStringification;

        public Binary(Expr left, Token operator, Expr right, TypeDescriptor type) {
            this.left = left;
            this.operator = operator;
            this.right = right;
            this.type = type;
        }

        public TypeDescriptor getType() {
            return type;
        }

        public MemberCall displayCall() {
            return displayCall;
        }

        public void setDisplayCall(final MemberCall call) {
            displayCall = call;
        }

        public MemberCall comparisonCall() {
            return comparisonCall;
        }

        public void setComparisonCall(final MemberCall call) {
            comparisonCall = call;
        }

        public MemberCall operatorCall() {
            return operatorCall;
        }

        public void setOperatorCall(final MemberCall call) {
            operatorCall = call;
        }

        public EvidenceArgument synthesizedEqualityEvidence() {
            return synthesizedEqualityEvidence;
        }

        public void setSynthesizedEqualityEvidence(final EvidenceArgument evidence) {
            synthesizedEqualityEvidence = evidence;
        }
        /// ZEP-0224 container equality: the owner class carries a generated element-wise helper and
        /// the element `Eq<T>` evidence is the only prerequisite.
        public boolean hasContainerEquality() {
            return containerEqualityOwner != null;
        }

        public String containerEqualityOwner() {
            return containerEqualityOwner;
        }

        public EvidenceArgument containerEqualityEvidence() {
            return containerEqualityEvidence;
        }

        public void setContainerEquality(final String owner, final EvidenceArgument evidence) {
            containerEqualityOwner = owner;
            containerEqualityEvidence = evidence;
        }

        public boolean builtInStringification() {
            return builtInStringification;
        }

        public void setBuiltInStringification(final boolean value) {
            builtInStringification = value;
        }

        public boolean nullableStringification() {
            return nullableStringification;
        }

        public void setNullableStringification(final boolean value) {
            nullableStringification = value;
        }

        public void setType(TypeDescriptor type) {
            this.type = type;
        }

        public boolean equals(Object obj) {
            if (obj == this) return true;
            if (!(obj instanceof Binary that)) return false;
            return Objects.equals(this.left, that.left)
                    && Objects.equals(this.operator, that.operator)
                    && Objects.equals(this.right, that.right)
                    && Objects.equals(this.type, that.type);
        }

        public int hashCode() {
            return Objects.hash(left, operator, right, type);
        }

        public String toString() {
            return "Binary[" + "left="
                    + left + ", " + "operator="
                    + operator + ", " + "right="
                    + right + ", " + "type="
                    + type + ']';
        }
    }

    final class TypeTest implements Expr {
        public final Expr value;
        public final Token operator;
        public final TypeDescriptor targetType;
        public final boolean nullTest;
        private final List<TypeParameterDescriptor> openingBinders;
        private boolean openingPatternTotal;
        private TypeDescriptor type = TypeDescriptor.ofBoolean();
        private TypeDescriptor resolvedTargetType;
        private boolean exactDescriptorTest;

        public TypeTest(final Expr value, final Token operator, final TypeDescriptor targetType) {
            this(value, operator, targetType, false, List.of());
        }

        public TypeTest(
                final Expr value,
                final Token operator,
                final TypeDescriptor targetType,
                final List<TypeParameterDescriptor> openingBinders) {
            this(value, operator, targetType, false, openingBinders);
        }

        public TypeTest(final Expr value, final Token operator) {
            this(value, operator, TypeDescriptor.ofNull(), true, List.of());
        }

        private TypeTest(
                final Expr value,
                final Token operator,
                final TypeDescriptor targetType,
                final boolean nullTest,
                final List<TypeParameterDescriptor> openingBinders) {
            this.value = value;
            this.operator = operator;
            this.targetType = targetType;
            this.nullTest = nullTest;
            this.openingBinders = List.copyOf(openingBinders);
        }

        public List<TypeParameterDescriptor> openingBinders() {
            return openingBinders;
        }

        public boolean isOpeningPattern() {
            return !openingBinders.isEmpty();
        }

        public boolean openingPatternTotal() {
            return openingPatternTotal;
        }

        public void setOpeningPatternTotal(final boolean total) {
            openingPatternTotal = total;
        }

        public TypeDescriptor getType() {
            return type;
        }

        public void setType(final TypeDescriptor type) {
            this.type = type;
        }

        public TypeDescriptor resolvedTargetType() {
            return resolvedTargetType == null ? targetType : resolvedTargetType;
        }

        public void setResolvedTargetType(final TypeDescriptor resolvedTargetType) {
            this.resolvedTargetType = resolvedTargetType;
        }

        public boolean isExactDescriptorTest() {
            return exactDescriptorTest;
        }

        public void setExactDescriptorTest(final boolean exactDescriptorTest) {
            this.exactDescriptorTest = exactDescriptorTest;
        }
    }

    final class SumCaseTest implements Expr {
        public final Expr value;
        public final Token operator;
        public final MatchPattern pattern;
        private TypeDescriptor type = TypeDescriptor.ofBoolean();
        private TypeDescriptor resolvedCaseType;
        private List<TypeDescriptor> payloadTypes = List.of();

        public SumCaseTest(final Expr value, final Token operator, final MatchPattern pattern) {
            this.value = value;
            this.operator = operator;
            this.pattern = pattern;
        }

        public TypeDescriptor getType() {
            return type;
        }

        public void setType(final TypeDescriptor type) {
            this.type = type;
        }

        public TypeDescriptor resolvedCaseType() {
            return resolvedCaseType;
        }

        public void setResolvedCaseType(final TypeDescriptor type) {
            resolvedCaseType = type;
        }

        public List<TypeDescriptor> payloadTypes() {
            return payloadTypes;
        }

        public void setPayloadTypes(final List<TypeDescriptor> types) {
            payloadTypes = List.copyOf(types);
        }
    }

    final class Cast implements Expr {
        public final Expr value;
        public final Token operator;
        public final TypeDescriptor targetType;
        public final boolean safe;
        private TypeDescriptor type;

        public Cast(final Expr value, final Token operator, final TypeDescriptor targetType, final boolean safe) {
            this.value = value;
            this.operator = operator;
            this.targetType = targetType;
            this.safe = safe;
        }

        public TypeDescriptor getType() {
            return type;
        }

        public void setType(final TypeDescriptor type) {
            this.type = type;
        }
    }

    final class MatchPattern {
        private final Token keyword;
        private final TypeDescriptor type;
        private final Token extractor;
        private final List<MatchPattern> arguments;
        private final Token binding;
        private final Token alias;
        private final boolean wildcard;
        private final List<MatchPattern> alternatives;
        private final Expr.Literal literal;
        private boolean productPattern;
        private final List<TypeParameterDescriptor> caseParameters;
        private final boolean aggregatePattern;
        private final Token restBinding;
        private TypeDescriptor restBindingType;
        private Stmt.Pattern declaration;
        private TypeDescriptor resolvedType;
        private TypeDescriptor declaredPatternType;
        private TypeDescriptor resolvedPatternType;
        private boolean legacyProperty;
        private boolean sumCase;

        public MatchPattern(
                final Token keyword,
                final TypeDescriptor type,
                final Token extractor,
                final List<MatchPattern> arguments,
                final Token binding,
                final Token alias,
                final boolean wildcard,
                final List<MatchPattern> alternatives) {
            this(keyword, type, extractor, arguments, binding, alias, wildcard, alternatives, null, false);
        }

        public MatchPattern(
                final Token keyword,
                final TypeDescriptor type,
                final Token extractor,
                final List<MatchPattern> arguments,
                final Token binding,
                final Token alias,
                final boolean wildcard,
                final List<MatchPattern> alternatives,
                final Expr.Literal literal,
                final boolean productPattern) {
            this(
                    keyword,
                    type,
                    extractor,
                    arguments,
                    binding,
                    alias,
                    wildcard,
                    alternatives,
                    literal,
                    productPattern,
                    List.of());
        }

        public MatchPattern(
                final Token keyword,
                final TypeDescriptor type,
                final Token extractor,
                final List<MatchPattern> arguments,
                final Token binding,
                final Token alias,
                final boolean wildcard,
                final List<MatchPattern> alternatives,
                final Expr.Literal literal,
                final boolean productPattern,
                final List<TypeParameterDescriptor> caseParameters) {
            this(
                    keyword,
                    type,
                    extractor,
                    arguments,
                    binding,
                    alias,
                    wildcard,
                    alternatives,
                    literal,
                    productPattern,
                    caseParameters,
                    false,
                    null);
        }

        public MatchPattern(
                final Token keyword,
                final TypeDescriptor type,
                final Token extractor,
                final List<MatchPattern> arguments,
                final Token binding,
                final Token alias,
                final boolean wildcard,
                final List<MatchPattern> alternatives,
                final Expr.Literal literal,
                final boolean productPattern,
                final List<TypeParameterDescriptor> caseParameters,
                final boolean aggregatePattern,
                final Token restBinding) {
            this.keyword = keyword;
            this.type = type;
            this.extractor = extractor;
            this.arguments = List.copyOf(arguments);
            this.binding = binding;
            this.alias = alias;
            this.wildcard = wildcard;
            this.alternatives = List.copyOf(alternatives);
            this.literal = literal;
            this.productPattern = productPattern;
            this.caseParameters = List.copyOf(caseParameters);
            this.aggregatePattern = aggregatePattern;
            this.restBinding = restBinding;
        }

        public Token keyword() {
            return keyword;
        }

        public TypeDescriptor type() {
            return type;
        }

        public Token extractor() {
            return extractor;
        }

        public List<MatchPattern> arguments() {
            return arguments;
        }

        public Token binding() {
            return binding;
        }

        public Token alias() {
            return alias;
        }

        public boolean wildcard() {
            return wildcard;
        }

        public List<MatchPattern> alternatives() {
            return alternatives;
        }

        public Expr.Literal literal() {
            return literal;
        }

        public boolean productPattern() {
            return productPattern;
        }

        public List<TypeParameterDescriptor> caseParameters() {
            return caseParameters;
        }

        public boolean aggregatePattern() {
            return aggregatePattern;
        }

        public Token restBinding() {
            return restBinding;
        }

        public TypeDescriptor restBindingType() {
            return restBindingType;
        }

        public Stmt.Pattern declaration() {
            return declaration;
        }

        public TypeDescriptor resolvedType() {
            return resolvedType;
        }

        public TypeDescriptor declaredPatternType() {
            return declaredPatternType;
        }

        public TypeDescriptor resolvedPatternType() {
            return resolvedPatternType;
        }

        public boolean legacyProperty() {
            return legacyProperty;
        }

        public boolean sumCase() {
            return sumCase;
        }

        public List<Token> bindingNames() {
            if (!alternatives.isEmpty()) return alternatives.getFirst().bindingNames();
            final var names = new java.util.ArrayList<Token>();
            if (binding != null) names.add(binding);
            if (alias != null) names.add(alias);
            if (restBinding != null) names.add(restBinding);
            for (final var argument : arguments) names.addAll(argument.bindingNames());
            return List.copyOf(names);
        }

        public void resolve(
                final Stmt.Pattern declaration, final TypeDescriptor resolvedType, final boolean legacyProperty) {
            this.declaration = declaration;
            this.resolvedType = resolvedType;
            this.legacyProperty = legacyProperty;
        }

        public void setResolvedPatternTypes(final TypeDescriptor declaredType, final TypeDescriptor resolvedType) {
            this.declaredPatternType = declaredType;
            this.resolvedPatternType = resolvedType;
        }

        public void markSumCase() {
            sumCase = true;
        }

        public void markProductPattern() {
            productPattern = true;
        }

        public void setRestBindingType(final TypeDescriptor type) {
            restBindingType = type;
        }

        public MatchPattern withAlias(final Token newAlias) {
            if (!alternatives.isEmpty()) {
                final var updated = alternatives.stream()
                        .map(alternative -> alternative.withAlias(newAlias))
                        .toList();
                return new MatchPattern(
                        keyword,
                        null,
                        null,
                        List.of(),
                        null,
                        null,
                        false,
                        updated,
                        null,
                        false,
                        List.of(),
                        aggregatePattern,
                        restBinding);
            }
            return new MatchPattern(
                    keyword,
                    type,
                    extractor,
                    arguments,
                    binding,
                    newAlias,
                    wildcard,
                    List.of(),
                    literal,
                    productPattern,
                    caseParameters,
                    aggregatePattern,
                    restBinding);
        }
    }

    final class MatchArm {
        private final Token keyword;
        private final MatchPattern pattern;
        private final Expr guard;
        private final Expr expression;

        public MatchArm(Token keyword, MatchPattern pattern, Expr guard, Expr expression) {
            this.keyword = keyword;
            this.pattern = pattern;
            this.guard = guard;
            this.expression = expression;
        }

        public Token keyword() {
            return keyword;
        }

        public MatchPattern pattern() {
            return pattern;
        }

        public TypeDescriptor patternType() {
            return pattern.type();
        }

        public Token alias() {
            return pattern.alias();
        }

        public Token namedPattern() {
            return pattern.extractor();
        }

        public Token binding() {
            if (pattern.arguments().size() != 1) return null;
            final var argument = pattern.arguments().getFirst();
            return argument.binding() != null ? argument.binding() : null;
        }

        public boolean wildcard() {
            return pattern.wildcard();
        }

        public TypeDescriptor declaredPatternType() {
            return pattern.declaredPatternType();
        }

        public TypeDescriptor resolvedPatternType() {
            return pattern.resolvedPatternType();
        }

        public void setResolvedPatternTypes(final TypeDescriptor declaredType, final TypeDescriptor resolvedType) {
            pattern.setResolvedPatternTypes(declaredType, resolvedType);
        }

        public Expr guard() {
            return guard;
        }

        public Expr expression() {
            return expression;
        }
    }

    final class Match implements Expr {
        public final Token keyword;
        public final Expr scrutinee;
        public final List<MatchArm> arms;
        /// ZEP-0251 effect cases, in source order after all value cases.
        public final List<HandleArm> effectArms;
        private Expr frameHandler;
        private TypeDescriptor type = TypeDescriptor.ofInfer();

        public Match(final Token keyword, final Expr scrutinee, final List<MatchArm> arms) {
            this(keyword, scrutinee, arms, List.of());
        }

        public Match(
                final Token keyword,
                final Expr scrutinee,
                final List<MatchArm> arms,
                final List<HandleArm> effectArms) {
            this.keyword = keyword;
            this.scrutinee = scrutinee;
            this.arms = List.copyOf(arms);
            this.effectArms = List.copyOf(effectArms);
        }

        public TypeDescriptor getType() {
            return type;
        }

        public void setType(final TypeDescriptor resolvedType) {
            type = resolvedType;
        }
        /// The synthesized resuming handler installed while the scrutinee runs.
        public Expr frameHandler() {
            return frameHandler;
        }

        public void setFrameHandler(final Expr handler) {
            frameHandler = handler;
        }
    }

    final class Raise implements Expr {
        public final Token keyword;
        public final Expr effect;
        private TypeDescriptor type = TypeDescriptor.ofNever();

        public Raise(final Token keyword, final Expr effect) {
            this.keyword = keyword;
            this.effect = effect;
        }

        public TypeDescriptor getType() {
            return type;
        }

        public void setType(final TypeDescriptor type) {
            this.type = type;
        }
    }

    final class Unsafe implements Expr {
        public final Token keyword;
        public final Expr expression;
        private TypeDescriptor type = TypeDescriptor.ofInfer();

        public Unsafe(final Token keyword, final Expr expression) {
            this.keyword = keyword;
            this.expression = expression;
        }

        @Override
        public TypeDescriptor getType() {
            return type;
        }

        @Override
        public void setType(final TypeDescriptor type) {
            this.type = type;
        }
    }

    final class HandleArm {
        private final Token keyword;
        private final TypeDescriptor effectType;
        private final MatchPattern pattern;
        private final Expr guard;
        private final Expr expression;
        private final Token suppressedBinding;
        private final Token resumeBinding;
        private TypeDescriptor resolvedEffectType;
        private TypeDescriptor resumeTokenType;
        private boolean tailTransfer;
        private Expr tailResumeArgument;

        public HandleArm(
                final Token keyword,
                final TypeDescriptor effectType,
                final MatchPattern pattern,
                final Expr guard,
                final Expr expression) {
            this(keyword, effectType, pattern, guard, null, null, expression);
        }

        public HandleArm(
                final Token keyword,
                final TypeDescriptor effectType,
                final MatchPattern pattern,
                final Expr guard,
                final Token suppressedBinding,
                final Expr expression) {
            this(keyword, effectType, pattern, guard, suppressedBinding, null, expression);
        }

        public HandleArm(
                final Token keyword,
                final TypeDescriptor effectType,
                final MatchPattern pattern,
                final Expr guard,
                final Token suppressedBinding,
                final Token resumeBinding,
                final Expr expression) {
            this.keyword = keyword;
            this.effectType = effectType;
            this.pattern = pattern;
            this.guard = guard;
            this.suppressedBinding = suppressedBinding;
            this.resumeBinding = resumeBinding;
            this.expression = expression;
        }

        public Token keyword() {
            return keyword;
        }

        public TypeDescriptor effectType() {
            return effectType;
        }

        public MatchPattern pattern() {
            return pattern;
        }

        public Expr guard() {
            return guard;
        }

        public Token suppressedBinding() {
            return suppressedBinding;
        }

        public Token resumeBinding() {
            return resumeBinding;
        }

        public Expr expression() {
            return expression;
        }

        public TypeDescriptor resolvedEffectType() {
            return resolvedEffectType;
        }

        public void setResolvedEffectType(final TypeDescriptor type) {
            resolvedEffectType = type;
        }
        /// The type of this arm's continuation binding: `zeron.runtime.Cont<Response, T>`.
        /// Null for an abortive arm or when the effect declares no response type.
        public TypeDescriptor resumeTokenType() {
            return resumeTokenType;
        }

        public void setResumeTokenType(final TypeDescriptor type) {
            resumeTokenType = type;
        }

        /// Whether this level-3 arm is a resolved tail `k.resume(value)`, so the runtime can
        /// discard the case frame and drive the continuation from its own loop.
        public boolean tailTransfer() {
            return tailTransfer;
        }

        public void setTailTransfer(final boolean value) {
            tailTransfer = value;
        }

        /// The resolved response expression of a tail-transfer arm, or null.
        public Expr tailResumeArgument() {
            return tailResumeArgument;
        }

        public void setTailResumeArgument(final Expr argument) {
            tailResumeArgument = argument;
        }
    }

    final class Handle implements Expr {
        public final Token keyword;
        public final Expr expression;
        public final List<HandleArm> arms;
        public final Expr handler;
        private Expr frameHandler;
        private Expr level3Body;
        private TypeDescriptor type = TypeDescriptor.ofInfer();

        public Handle(final Token keyword, final Expr expression, final List<HandleArm> arms) {
            this(keyword, expression, arms, null);
        }

        public Handle(final Token keyword, final Expr expression, final List<HandleArm> arms, final Expr handler) {
            this.keyword = keyword;
            this.expression = expression;
            this.arms = List.copyOf(arms);
            this.handler = handler;
        }

        public TypeDescriptor getType() {
            return type;
        }

        public void setType(final TypeDescriptor type) {
            this.type = type;
        }
        /// The synthesized resuming handler installed while the protected expression runs.
        public Expr frameHandler() {
            return frameHandler;
        }

        public void setFrameHandler(final Expr handler) {
            frameHandler = handler;
        }
        /// For a level-3 handle, the synthesized `() -> T` body that runs in the provider session.
        public Expr level3Body() {
            return level3Body;
        }

        public void setLevel3Body(final Expr body) {
            level3Body = body;
        }
    }

    final class HandlerDispatch implements Expr {
        public final Token keyword;
        public final Token carrier;
        public final List<HandleArm> arms;
        private final Token continuationToken;
        private final boolean payloadOnly;
        private TypeDescriptor type = TypeDescriptor.ofInfer();

        public HandlerDispatch(final Token keyword, final Token carrier, final List<HandleArm> arms) {
            this(keyword, carrier, arms, null, false);
        }

        public HandlerDispatch(
                final Token keyword, final Token carrier, final List<HandleArm> arms, final Token continuationToken) {
            this(keyword, carrier, arms, continuationToken, false);
        }

        public HandlerDispatch(
                final Token keyword,
                final Token carrier,
                final List<HandleArm> arms,
                final Token continuationToken,
                final boolean payloadOnly) {
            this.keyword = keyword;
            this.carrier = carrier;
            this.arms = List.copyOf(arms);
            this.continuationToken = continuationToken;
            this.payloadOnly = payloadOnly;
        }

        /// The lambda parameter carrying the level-3 `Cont`, or null for a level-2 dispatch.
        public Token continuationToken() {
            return continuationToken;
        }

        /// Whether the carrier parameter is the effect payload itself (level 3) instead of a
        /// `RaisedEffect` (level 2).
        public boolean payloadOnly() {
            return payloadOnly;
        }

        public TypeDescriptor getType() {
            return type;
        }

        public void setType(final TypeDescriptor type) {
            this.type = type;
        }
    }

    final class HandlerLiteral implements Expr {
        public final Token keyword;
        public final List<HandleArm> arms;
        public final Lambda implementation;
        private TypeDescriptor type = TypeDescriptor.ofInfer();

        public HandlerLiteral(final Token keyword, final List<HandleArm> arms, final Lambda implementation) {
            this.keyword = keyword;
            this.arms = List.copyOf(arms);
            this.implementation = implementation;
        }

        public TypeDescriptor getType() {
            return type;
        }

        public void setType(final TypeDescriptor type) {
            this.type = type;
            implementation.setType(type);
        }
    }

    /// A `model Name is Contract<...> { ... }` declaration.
    ///
    /// A model declaration binds its name to a single value, so it is a `Stmt.Var` whose
    /// initializer is this descriptor, in the same way a named handler declaration binds a
    /// handler. Resolution synthesizes the singleton class implementing the parent contract and
    /// holding the mappings; the clauses stay here so diagnostics point at the declaration.
    final class ModelLiteral implements Expr {
        public final Token keyword;
        public final Token name;
        public final Stmt.ContractUse contract;
        public final List<Mapping> mappings;
        public final List<Assignment> assignments;
        private TypeDescriptor type = TypeDescriptor.ofInfer();
        private TypeDescriptor targetType = TypeDescriptor.ofInfer();
        private List<ResolvedMapping> resolvedMappings = List.of();
        private String generatedClassName;
        private Stmt.ClassDecl declaration;
        private boolean declarationResolved;

        public ModelLiteral(
                final Token keyword,
                final Token name,
                final Stmt.ContractUse contract,
                final List<Mapping> mappings,
                final List<Assignment> assignments) {
            this.keyword = keyword;
            this.name = name;
            this.contract = contract;
            this.mappings = List.copyOf(mappings);
            this.assignments = List.copyOf(assignments);
        }

        /// Maps a property of the target type to its name in the external representation.
        /// Clause annotations are metadata; they do not change the mapping.
        public record Mapping(Token property, Token externalName, List<Stmt.AnnotationApplication> annotations) {
            public Mapping {
                annotations = List.copyOf(annotations);
            }
        }

        /// Assigns a constant to a property of the model's parent contract.
        public record Assignment(Token property, Expr value) {}

        /// A mapping after resolution: the property's stable identity, its external name, and
        /// the annotations written on the clause.
        public record ResolvedMapping(
                String propertyId, String externalName, List<Stmt.AnnotationApplication> annotations) {
            public ResolvedMapping {
                annotations = List.copyOf(annotations);
            }
        }

        public TypeDescriptor targetType() {
            return targetType;
        }

        public void setTargetType(final TypeDescriptor value) {
            targetType = value;
        }

        public List<ResolvedMapping> resolvedMappings() {
            return resolvedMappings;
        }

        public void setResolvedMappings(final List<ResolvedMapping> value) {
            resolvedMappings = List.copyOf(value);
        }

        public String generatedClassName() {
            return generatedClassName;
        }

        public void setGeneratedClassName(final String className) {
            generatedClassName = className;
        }

        public Stmt.ClassDecl declaration() {
            return declaration;
        }

        public void setDeclaration(final Stmt.ClassDecl value) {
            declaration = value;
        }

        public boolean declarationResolved() {
            return declarationResolved;
        }

        public void markDeclarationResolved() {
            declarationResolved = true;
        }

        @Override
        public TypeDescriptor getType() {
            return type;
        }

        @Override
        public void setType(final TypeDescriptor type) {
            this.type = type;
        }
    }

    final class Call implements Expr {
        public final Token callee;
        public final Token paren;
        public List<Expr> arguments;
        public final List<TypeDescriptor> explicitTypeArguments;
        private TypeDescriptor type;
        private FunctionDescriptor genericFunctionType;
        private FunctionDescriptor specializedFunctionType;
        private String resolvedFunctionName;
        private Stmt.FunctionDeclaration resolvedFunctionDeclaration;
        private Token resolvedSymbolToken;
        private TypeDescriptor resolvedCalleeType;
        private boolean resolvedGlobalCallee;
        private MemberCall implicitMemberCall;
        private ResolvedIntrinsicOperation intrinsicOperation;
        private TypeDescriptor variadicElementType;
        private int variadicFixedArity = -1;
        private List<EvidenceArgument> evidenceArguments = List.of();
        private List<TypeDescriptor> reifiedArguments = List.of();
        private int spreadArgumentIndex = -1;
        private Token spreadToken;
        private List<Token> witnessSelection = List.of();
        private List<List<WitnessReference>> explicitTypeArgumentWitnesses = List.of();

        public List<List<WitnessReference>> explicitTypeArgumentWitnesses() {
            return explicitTypeArgumentWitnesses;
        }

        public void setExplicitTypeArgumentWitnesses(final List<List<WitnessReference>> witnesses) {
            explicitTypeArgumentWitnesses = witnesses == null ? List.of() : List.copyOf(witnesses);
        }

        public Call(
                Token callee,
                Token paren,
                List<Expr> arguments,
                List<TypeDescriptor> explicitTypeArguments,
                TypeDescriptor type) {
            this.callee = callee;
            this.paren = paren;
            this.arguments = new ArrayList<>(arguments);
            this.explicitTypeArguments = List.copyOf(explicitTypeArguments);
            this.type = type;
        }

        public TypeDescriptor getType() {
            return type;
        }

        public void setType(TypeDescriptor type) {
            this.type = type;
        }

        public void appendArgument(final Expr argument) {
            arguments.add(argument);
        }

        public FunctionDescriptor genericFunctionType() {
            return genericFunctionType;
        }

        public FunctionDescriptor specializedFunctionType() {
            return specializedFunctionType;
        }

        public void setSpecializedFunctionType(final FunctionDescriptor functionType) {
            specializedFunctionType = functionType;
        }

        public String resolvedFunctionName() {
            return resolvedFunctionName;
        }

        public void setResolvedFunctionName(final String name) {
            resolvedFunctionName = name;
        }

        public Stmt.FunctionDeclaration resolvedFunctionDeclaration() {
            return resolvedFunctionDeclaration;
        }

        public void setResolvedFunctionDeclaration(final Stmt.FunctionDeclaration declaration) {
            resolvedFunctionDeclaration = declaration;
        }

        public Token resolvedSymbolToken() {
            return resolvedSymbolToken == null ? callee : resolvedSymbolToken;
        }

        public void setResolvedSymbolToken(final Token token) {
            resolvedSymbolToken = token;
        }

        public TypeDescriptor resolvedCalleeType() {
            return resolvedCalleeType;
        }

        public void setResolvedCalleeType(final TypeDescriptor type) {
            resolvedCalleeType = type;
        }
        /// Records that the callee resolved to a top-level declaration, so lambda capture analysis
        /// does not mistake a same-named local from another unit for a captured value.
        public boolean resolvedGlobalCallee() {
            return resolvedGlobalCallee;
        }

        public void setResolvedGlobalCallee(final boolean global) {
            resolvedGlobalCallee = global;
        }

        public MemberCall implicitMemberCall() {
            return implicitMemberCall;
        }

        public void setImplicitMemberCall(final MemberCall call) {
            implicitMemberCall = call;
        }

        public ResolvedIntrinsicOperation intrinsicOperation() {
            return intrinsicOperation;
        }

        public void setIntrinsicOperation(final ResolvedIntrinsicOperation operation) {
            intrinsicOperation = operation;
        }

        public TypeDescriptor variadicElementType() {
            return variadicElementType;
        }

        public int variadicFixedArity() {
            return variadicFixedArity;
        }

        public void setVariadic(final TypeDescriptor elementType, final int fixedArity) {
            variadicElementType = elementType;
            variadicFixedArity = fixedArity;
        }

        public List<EvidenceArgument> evidenceArguments() {
            return evidenceArguments;
        }

        public void setEvidenceArguments(final List<EvidenceArgument> arguments) {
            evidenceArguments = List.copyOf(arguments);
        }

        public List<TypeDescriptor> reifiedArguments() {
            return reifiedArguments;
        }

        public void setReifiedArguments(final List<TypeDescriptor> arguments) {
            reifiedArguments = List.copyOf(arguments);
        }

        public List<Token> witnessSelection() {
            return witnessSelection;
        }

        public void setWitnessSelection(final List<Token> selection) {
            witnessSelection = List.copyOf(selection);
        }

        public int spreadArgumentIndex() {
            return spreadArgumentIndex;
        }

        public Token spreadToken() {
            return spreadToken;
        }

        public void setSpreadArgument(final int index, final Token token) {
            spreadArgumentIndex = index;
            spreadToken = token;
        }

        public void setGenericFunctionType(final FunctionDescriptor functionType) {
            this.genericFunctionType = functionType;
        }

        public boolean equals(Object obj) {
            if (obj == this) return true;
            if (!(obj instanceof Call that)) return false;
            return Objects.equals(this.callee, that.callee)
                    && Objects.equals(this.paren, that.paren)
                    && Objects.equals(this.arguments, that.arguments)
                    && Objects.equals(this.type, that.type);
        }

        public int hashCode() {
            return Objects.hash(callee, paren, arguments, type);
        }

        public String toString() {
            return "Call[" + "callee="
                    + callee + ", " + "paren="
                    + paren + ", " + "arguments="
                    + arguments + ", " + "type="
                    + type + ']';
        }
    }

    final class Invoke implements Expr {
        public final Expr callee;
        public final Token calleeEnd;
        public final Token paren;
        public final boolean safe;
        public List<Expr> arguments;
        private TypeDescriptor type;
        private FunctionDescriptor resolvedDescriptor;
        private FunctionDescriptor genericFunctionType;
        private FunctionDescriptor specializedFunctionType;
        private List<EvidenceArgument> evidenceArguments = List.of();
        private List<TypeDescriptor> reifiedArguments = List.of();

        public Invoke(
                final Expr callee,
                final Token calleeEnd,
                final Token paren,
                final List<Expr> arguments,
                final TypeDescriptor type,
                final boolean safe) {
            this.callee = callee;
            this.calleeEnd = calleeEnd;
            this.paren = paren;
            this.arguments = new ArrayList<>(arguments);
            this.type = type;
            this.safe = safe;
        }

        public TypeDescriptor getType() {
            return type;
        }

        public void setType(final TypeDescriptor type) {
            this.type = type;
        }

        public void appendArgument(final Expr argument) {
            arguments.add(argument);
        }

        public FunctionDescriptor resolvedDescriptor() {
            return resolvedDescriptor;
        }

        public void setResolvedDescriptor(final FunctionDescriptor descriptor) {
            resolvedDescriptor = descriptor;
        }

        public FunctionDescriptor genericFunctionType() {
            return genericFunctionType;
        }

        public void setGenericFunctionType(final FunctionDescriptor functionType) {
            genericFunctionType = functionType;
        }

        public FunctionDescriptor specializedFunctionType() {
            return specializedFunctionType;
        }

        public void setSpecializedFunctionType(final FunctionDescriptor functionType) {
            specializedFunctionType = functionType;
        }

        public List<EvidenceArgument> evidenceArguments() {
            return evidenceArguments;
        }

        public void setEvidenceArguments(final List<EvidenceArgument> arguments) {
            evidenceArguments = List.copyOf(arguments);
        }

        public List<TypeDescriptor> reifiedArguments() {
            return reifiedArguments;
        }

        public void setReifiedArguments(final List<TypeDescriptor> arguments) {
            reifiedArguments = List.copyOf(arguments);
        }

        public boolean equals(final Object obj) {
            if (obj == this) return true;
            if (!(obj instanceof Invoke that)) return false;
            return Objects.equals(this.callee, that.callee)
                    && Objects.equals(this.calleeEnd, that.calleeEnd)
                    && Objects.equals(this.paren, that.paren)
                    && this.safe == that.safe
                    && Objects.equals(this.arguments, that.arguments)
                    && Objects.equals(this.type, that.type);
        }

        public int hashCode() {
            return Objects.hash(callee, calleeEnd, paren, safe, arguments, type);
        }

        public String toString() {
            return "Invoke[" + "callee=" + callee + ", " + "calleeEnd=" + calleeEnd + ", "
                    + "paren=" + paren + ", " + "safe=" + safe + ", "
                    + "arguments=" + arguments + ", " + "type=" + type + ']';
        }
    }

    /// A `...expression` argument that expands an array or `Iterable` into a variadic tail.
    final class Spread implements Expr {
        public final Token ellipsis;
        public final Expr expression;
        private TypeDescriptor type;

        public Spread(final Token ellipsis, final Expr expression) {
            this.ellipsis = ellipsis;
            this.expression = expression;
        }

        @Override
        public TypeDescriptor getType() {
            return type;
        }

        @Override
        public void setType(final TypeDescriptor type) {
            this.type = type;
        }
    }

    /// A brace-delimited expression block whose value is introduced by one final `yield`.
    final class ValueBlock implements Expr {
        public final Token openingBrace;
        public final List<Stmt> statements;
        public final Expr value;
        public final Token yieldKeyword;
        private TypeDescriptor type;

        public ValueBlock(
                final Token openingBrace, final List<Stmt> statements, final Expr value, final Token yieldKeyword) {
            this.openingBrace = openingBrace;
            this.statements = List.copyOf(statements);
            this.value = value;
            this.yieldKeyword = yieldKeyword;
        }

        @Override
        public TypeDescriptor getType() {
            return type;
        }

        @Override
        public void setType(final TypeDescriptor type) {
            this.type = type;
        }
    }

    final class Grouping implements Expr {
        public final Token paren;
        public final Expr expression;
        private TypeDescriptor type;

        public Grouping(Token paren, Expr expression, TypeDescriptor type) {
            this.paren = paren;
            this.expression = expression;
            this.type = type;
        }

        public TypeDescriptor getType() {
            return type;
        }

        public void setType(TypeDescriptor type) {
            this.type = type;
        }

        public boolean equals(Object obj) {
            if (obj == this) return true;
            if (!(obj instanceof Grouping that)) return false;
            return Objects.equals(this.paren, that.paren)
                    && Objects.equals(this.expression, that.expression)
                    && Objects.equals(this.type, that.type);
        }

        public int hashCode() {
            return Objects.hash(paren, expression, type);
        }

        public String toString() {
            return "Grouping[" + "paren=" + paren + ", " + "expression=" + expression + ", " + "type=" + type + ']';
        }
    }

    final class If implements Expr {
        public final Token paren;
        public final Expr condition;
        public final Expr thenExpr;
        public final Expr elseExpr;
        private TypeDescriptor type;

        public If(Token paren, Expr condition, Expr thenExpr, Expr elseExpr, TypeDescriptor type) {
            this.paren = paren;
            this.condition = condition;
            this.thenExpr = thenExpr;
            this.elseExpr = elseExpr;
            this.type = type;
        }

        public TypeDescriptor getType() {
            return type;
        }

        public void setType(TypeDescriptor type) {
            this.type = type;
        }

        public boolean equals(Object obj) {
            if (obj == this) return true;
            if (!(obj instanceof If that)) return false;
            return Objects.equals(this.paren, that.paren)
                    && Objects.equals(this.condition, that.condition)
                    && Objects.equals(this.thenExpr, that.thenExpr)
                    && Objects.equals(this.elseExpr, that.elseExpr)
                    && Objects.equals(this.type, that.type);
        }

        public int hashCode() {
            return Objects.hash(paren, condition, thenExpr, elseExpr, type);
        }

        public String toString() {
            return "If[" + "paren="
                    + paren + ", " + "condition="
                    + condition + ", " + "thenExpr="
                    + thenExpr + ", " + "elseExpr="
                    + elseExpr + ", " + "type="
                    + type + ']';
        }
    }

    sealed interface PipelineStage
            permits PipelineStage.Map,
                    PipelineStage.FlatMap,
                    PipelineStage.Filter,
                    PipelineStage.Drop,
                    PipelineStage.Take,
                    PipelineStage.DropWhile,
                    PipelineStage.TakeWhile,
                    PipelineStage.Collect {
        public Token keyword();

        public Expr expression();

        public TypeDescriptor type();

        public static final class Map implements PipelineStage {
            private final Token keyword;
            private final Token binding;
            private final boolean wildcard;
            private final Expr expression;

            private TypeDescriptor type;
            private Lambda lambda;

            public Map(Token keyword, Token binding, boolean wildcard, Expr expression) {
                this.keyword = keyword;
                this.binding = binding;
                this.wildcard = wildcard;
                this.expression = expression;
            }

            public Token keyword() {
                return keyword;
            }

            public Token binding() {
                return binding;
            }

            public boolean wildcard() {
                return wildcard;
            }

            public Expr expression() {
                return expression;
            }

            public TypeDescriptor type() {
                return type;
            }

            public Lambda lambda() {
                return lambda;
            }

            public void setType(TypeDescriptor type) {
                this.type = type;
            }

            public void setLambda(Lambda lambda) {
                this.lambda = lambda;
            }
        }

        public static final class FlatMap implements PipelineStage {
            private final Token keyword;
            private final Token binding;
            private final boolean wildcard;
            private final Expr expression;

            private TypeDescriptor type;
            private Lambda lambda;

            public FlatMap(Token keyword, Token binding, boolean wildcard, Expr expression) {
                this.keyword = keyword;
                this.binding = binding;
                this.wildcard = wildcard;
                this.expression = expression;
            }

            public Token keyword() {
                return keyword;
            }

            public Token binding() {
                return binding;
            }

            public boolean wildcard() {
                return wildcard;
            }

            public Expr expression() {
                return expression;
            }

            public TypeDescriptor type() {
                return type;
            }

            public Lambda lambda() {
                return lambda;
            }

            public void setType(TypeDescriptor type) {
                this.type = type;
            }

            public void setLambda(Lambda lambda) {
                this.lambda = lambda;
            }
        }

        public static final class Filter implements PipelineStage {
            private final Token keyword;
            private final Token binding;
            private final boolean wildcard;
            private final Expr expression;

            private TypeDescriptor type = TypeDescriptor.ofBoolean();
            private Lambda lambda;

            public Filter(Token keyword, Token binding, boolean wildcard, Expr expression) {
                this.keyword = keyword;
                this.binding = binding;
                this.wildcard = wildcard;
                this.expression = expression;
            }

            public Token keyword() {
                return keyword;
            }

            public Token binding() {
                return binding;
            }

            public boolean wildcard() {
                return wildcard;
            }

            public Expr expression() {
                return expression;
            }

            public TypeDescriptor type() {
                return type;
            }

            public Lambda lambda() {
                return lambda;
            }

            public void setType(TypeDescriptor type) {
                this.type = type;
            }

            public void setLambda(Lambda lambda) {
                this.lambda = lambda;
            }
        }

        public static final class Drop implements PipelineStage {
            private final Token keyword;
            private final Expr expression;

            private TypeDescriptor type;

            public Drop(Token keyword, Expr expression) {
                this.keyword = keyword;
                this.expression = expression;
            }

            public Token keyword() {
                return keyword;
            }

            public Expr expression() {
                return expression;
            }

            public TypeDescriptor type() {
                return type;
            }

            public void setType(TypeDescriptor type) {
                this.type = type;
            }
        }

        public static final class Take implements PipelineStage {
            private final Token keyword;
            private final Expr expression;

            private TypeDescriptor type;

            public Take(Token keyword, Expr expression) {
                this.keyword = keyword;
                this.expression = expression;
            }

            public Token keyword() {
                return keyword;
            }

            public Expr expression() {
                return expression;
            }

            public TypeDescriptor type() {
                return type;
            }

            public void setType(TypeDescriptor type) {
                this.type = type;
            }
        }

        public static final class DropWhile implements PipelineStage {
            private final Token keyword;
            private final Token binding;
            private final boolean wildcard;
            private final Expr expression;

            private TypeDescriptor type = TypeDescriptor.ofBoolean();
            private Lambda lambda;

            public DropWhile(Token keyword, Token binding, boolean wildcard, Expr expression) {
                this.keyword = keyword;
                this.binding = binding;
                this.wildcard = wildcard;
                this.expression = expression;
            }

            public Token keyword() {
                return keyword;
            }

            public Token binding() {
                return binding;
            }

            public boolean wildcard() {
                return wildcard;
            }

            public Expr expression() {
                return expression;
            }

            public TypeDescriptor type() {
                return type;
            }

            public Lambda lambda() {
                return lambda;
            }

            public void setType(TypeDescriptor type) {
                this.type = type;
            }

            public void setLambda(Lambda lambda) {
                this.lambda = lambda;
            }
        }

        public static final class TakeWhile implements PipelineStage {
            private final Token keyword;
            private final Token binding;
            private final boolean wildcard;
            private final Expr expression;

            private TypeDescriptor type = TypeDescriptor.ofBoolean();
            private Lambda lambda;

            public TakeWhile(Token keyword, Token binding, boolean wildcard, Expr expression) {
                this.keyword = keyword;
                this.binding = binding;
                this.wildcard = wildcard;
                this.expression = expression;
            }

            public Token keyword() {
                return keyword;
            }

            public Token binding() {
                return binding;
            }

            public boolean wildcard() {
                return wildcard;
            }

            public Expr expression() {
                return expression;
            }

            public TypeDescriptor type() {
                return type;
            }

            public Lambda lambda() {
                return lambda;
            }

            public void setType(TypeDescriptor type) {
                this.type = type;
            }

            public void setLambda(Lambda lambda) {
                this.lambda = lambda;
            }
        }

        public static final class Collect implements PipelineStage {
            private final Token keyword;
            private final Expr expression;

            private TypeDescriptor type;

            public Collect(Token keyword, Expr expression) {
                this.keyword = keyword;
                this.expression = expression;
            }

            public Token keyword() {
                return keyword;
            }

            public Expr expression() {
                return expression;
            }

            public TypeDescriptor type() {
                return type;
            }

            public void setType(TypeDescriptor type) {
                this.type = type;
            }
        }
    }

    sealed interface PipelineClause permits PipelineClause.Generator, PipelineClause.Let, PipelineClause.Guard {
        Token keyword();

        record Generator(Token keyword, Token binding, Expr source) implements PipelineClause {}

        record Let(Token keyword, Token binding, Expr expression) implements PipelineClause {}

        record Guard(Token keyword, Expr condition) implements PipelineClause {}
    }

    sealed interface PipelineResult permits PipelineResult.Yield, PipelineResult.Collect {
        Token keyword();

        record Yield(Token keyword, Expr expression) implements PipelineResult {}

        record Collect(Token keyword, Expr expression, Token into, Expr sink) implements PipelineResult {}
    }

    /// A `do` expression. The parser lowers the clause chain to witness-dispatched `flatMap`/`map`
    /// calls and keeps the original keyword and optional declared constructor for diagnostics.
    /// An explicit `yield` maps its value through `pure`; a final monad-valued expression uses
    /// `flatMap` so it is returned without an extra monadic layer.
    final class Do implements Expr {
        public final Token keyword;
        private final TypeDescriptor constructorType;
        private final Expr lowered;
        private boolean comprehensionShape;
        private TypeDescriptor type = TypeDescriptor.ofInfer();

        public Do(final Token keyword, final TypeDescriptor constructorType, final Expr lowered) {
            this.keyword = keyword;
            this.constructorType = constructorType;
            this.lowered = lowered;
        }

        /// The declared constructor of a `do<C<_>>` block, or `null` when it is inferred.
        public TypeDescriptor constructorType() {
            return constructorType;
        }

        /// The lowered `flatMap`/`map` chain that implements this block.
        public Expr lowered() {
            return lowered;
        }

        /// Whether the block has a direct for-expression shape: at least one bind, a `yield`
        /// result, and no leading local statements before the first bind.
        public boolean comprehensionShape() {
            return comprehensionShape;
        }

        public void setComprehensionShape(final boolean shape) {
            comprehensionShape = shape;
        }

        public TypeDescriptor getType() {
            return type;
        }

        public void setType(final TypeDescriptor resolvedType) {
            type = resolvedType;
        }
    }

    /// A `lhs .> stage` application or one of its mapping, filtering, and binding counterparts.
    /// The stage is either a placeholder expression or a unary function; lowering produces the
    /// ordinary lambda application or witness-dispatched member call.
    final class Pipe implements Expr {
        public final Token operator;
        public final Expr source;
        public final Expr stage;
        public final boolean placeholder;
        private Expr lowered;
        private TypeDescriptor type = TypeDescriptor.ofInfer();

        public Pipe(final Token operator, final Expr source, final Expr stage, final boolean placeholder) {
            this.operator = operator;
            this.source = source;
            this.stage = stage;
            this.placeholder = placeholder;
        }

        public Expr lowered() {
            return lowered;
        }

        public void setLowered(final Expr expression) {
            lowered = expression;
        }

        public TypeDescriptor getType() {
            return type;
        }

        public void setType(final TypeDescriptor resolvedType) {
            type = resolvedType;
        }
    }

    final class Pipeline implements Expr {
        public final Token keyword;
        public final Expr source;
        public final List<PipelineStage> stages;
        public final boolean isTerminal;
        private final List<PipelineClause> clauses;
        private final PipelineResult result;
        private Expr loweredExpression;
        private final boolean comprehension;

        private TypeDescriptor type = TypeDescriptor.ofInfer();
        private TypeDescriptor sourceElementType = TypeDescriptor.ofInfer();

        private IterationProtocol iterationProtocol;
        private SinkProtocol sinkProtocol;

        public Pipeline(
                final Token keyword, final Expr source, final List<PipelineStage> stages, final boolean isTerminal) {
            this.keyword = keyword;
            this.source = source;
            this.stages = List.copyOf(stages);
            this.isTerminal = isTerminal;
            this.clauses = List.of();
            this.result = null;
            this.comprehension = false;
        }

        public Pipeline(final Token keyword, final List<PipelineClause> clauses, final PipelineResult result) {
            this.keyword = keyword;
            this.clauses = List.copyOf(clauses);
            this.result = result;
            this.source = ((PipelineClause.Generator) clauses.getFirst()).source();
            this.stages = List.of();
            this.isTerminal = result instanceof PipelineResult.Collect;
            this.comprehension = true;
        }

        public TypeDescriptor getType() {
            return type;
        }

        public void setType(final TypeDescriptor resolvedType) {
            type = resolvedType;
        }

        public List<PipelineClause> clauses() {
            return clauses;
        }

        public PipelineResult result() {
            return result;
        }

        public boolean isComprehension() {
            return comprehension;
        }

        public Expr loweredExpression() {
            return loweredExpression;
        }

        public void setLoweredExpression(final Expr expression) {
            loweredExpression = expression;
        }

        public TypeDescriptor sourceElementType() {
            return sourceElementType;
        }

        public void setSourceElementType(final TypeDescriptor elementType) {
            sourceElementType = elementType;
        }

        public IterationProtocol getIterationProtocol() {
            return iterationProtocol;
        }

        public void setIterationProtocol(IterationProtocol iterationProtocol) {
            this.iterationProtocol = iterationProtocol;
        }

        public SinkProtocol getSinkProtocol() {
            return sinkProtocol;
        }

        public void setSinkProtocol(SinkProtocol sinkProtocol) {
            this.sinkProtocol = sinkProtocol;
        }
    }

    final class Lambda implements Expr {
        public final Token arrow;
        public final List<Token> params;
        private final List<TypeDescriptor> parameterTypes;
        public final List<Stmt> body;
        private final Token implicitParameter;
        private final List<TypeParameterDescriptor> typeParameters;
        private TypeDescriptor type;
        private TypeDescriptor codeModelType;
        private Token receiverSymbolToken;
        private JavaSamTarget javaSamTarget;

        public Lambda(Token arrow, List<Token> params, List<Stmt> body, TypeDescriptor type) {
            this(
                    arrow,
                    params,
                    params == null
                            ? List.of()
                            : params.stream()
                                    .<TypeDescriptor>map(_ -> TypeDescriptor.ofInfer())
                                    .toList(),
                    body,
                    type,
                    null);
        }

        public Lambda(
                Token arrow,
                List<Token> params,
                List<TypeDescriptor> parameterTypes,
                List<Stmt> body,
                TypeDescriptor type) {
            this(arrow, params, parameterTypes, body, type, null);
        }

        public Lambda(
                Token arrow,
                List<Token> params,
                List<TypeDescriptor> parameterTypes,
                List<Stmt> body,
                TypeDescriptor type,
                Token implicitParameter) {
            this(arrow, params, parameterTypes, body, type, implicitParameter, List.of());
        }

        public Lambda(
                Token arrow,
                List<Token> params,
                List<TypeDescriptor> parameterTypes,
                List<Stmt> body,
                TypeDescriptor type,
                Token implicitParameter,
                List<TypeParameterDescriptor> typeParameters) {
            this.arrow = arrow;
            this.params = params == null ? List.of() : params;
            this.parameterTypes = List.copyOf(parameterTypes);
            this.body = body;
            this.type = type;
            this.implicitParameter = implicitParameter;
            this.typeParameters = List.copyOf(typeParameters);
        }

        public List<TypeDescriptor> parameterTypes() {
            return parameterTypes;
        }

        public List<TypeParameterDescriptor> typeParameters() {
            return typeParameters;
        }

        public Token implicitParameter() {
            return implicitParameter;
        }

        public Token receiverSymbolToken() {
            return receiverSymbolToken;
        }

        public void setReceiverSymbolToken(final Token token) {
            receiverSymbolToken = token;
        }

        public TypeDescriptor codeModelType() {
            return codeModelType;
        }

        public void setCodeModelType(final TypeDescriptor value) {
            codeModelType = value;
        }

        public JavaSamTarget javaSamTarget() {
            return javaSamTarget;
        }

        public void setJavaSamTarget(final JavaSamTarget target) {
            javaSamTarget = target;
        }

        public List<Token> parameterTokens() {
            return implicitParameter != null
                            && type instanceof com.maruseron.zeron.domain.FunctionDescriptor function
                            && function.arity() == 1
                    ? List.of(implicitParameter)
                    : params;
        }

        public List<Token> parameterTokens(final int expectedArity) {
            if (implicitParameter == null) return params;
            return expectedArity == 1 ? List.of(implicitParameter) : List.of();
        }

        public TypeDescriptor getType() {
            return type;
        }

        public void setType(TypeDescriptor type) {
            this.type = type;
        }

        public boolean equals(Object obj) {
            if (obj == this) return true;
            if (!(obj instanceof Lambda that)) return false;
            return Objects.equals(this.arrow, that.arrow)
                    && Objects.equals(this.params, that.params)
                    && Objects.equals(this.body, that.body)
                    && Objects.equals(this.implicitParameter, that.implicitParameter)
                    && Objects.equals(this.typeParameters, that.typeParameters)
                    && Objects.equals(this.type, that.type);
        }

        public int hashCode() {
            return Objects.hash(arrow, params, body, implicitParameter, typeParameters, type);
        }

        public String toString() {
            return "Lambda[" + "arrow="
                    + arrow + ", " + "params="
                    + params + ", " + "body="
                    + body + ", " + "type="
                    + type + ']';
        }
    }

    final class SuffixedLiteral implements Expr {
        private final Token number;
        private final Token suffix;
        private final SuffixableNumber info;
        private TypeDescriptor type = TypeDescriptor.ofInfer();
        private MemberCall factoryCall;

        public SuffixedLiteral(final Token number, final Token suffix, final SuffixableNumber info) {
            this.number = number;
            this.suffix = suffix;
            this.info = info;
        }

        public Token number() {
            return number;
        }

        public Token suffix() {
            return suffix;
        }

        public SuffixableNumber info() {
            return info;
        }

        public MemberCall factoryCall() {
            return factoryCall;
        }

        public void setFactoryCall(final MemberCall factoryCall) {
            this.factoryCall = factoryCall;
        }

        @Override
        public TypeDescriptor getType() {
            return type;
        }

        @Override
        public void setType(final TypeDescriptor type) {
            this.type = type;
        }
    }

    final class Literal implements Expr {
        public final Object value;
        private TypeDescriptor type;
        private final BigInteger exactInteger;
        private final BigDecimal exactDecimal;
        private final Token numericToken;
        private MemberCall numericConversionCall;
        private BigInteger foldedSignedInteger;

        public Literal(Object value, TypeDescriptor type) {
            this(value, type, null, null, null);
        }

        public Literal(
                Object value,
                TypeDescriptor type,
                final BigInteger exactInteger,
                final BigDecimal exactDecimal,
                final Token numericToken) {
            this.value = value;
            this.type = type;
            this.exactInteger = exactInteger;
            this.exactDecimal = exactDecimal;
            this.numericToken = numericToken;
        }

        public BigInteger exactInteger() {
            return exactInteger;
        }

        public BigDecimal exactDecimal() {
            return exactDecimal;
        }

        public Token numericToken() {
            return numericToken;
        }

        /// The signed value a directly negated literal denotes when its positive magnitude does not
        /// fit the target but its negation does. Resolution, verification and emission then see one
        /// value instead of a literal load followed by a second negation.
        public BigInteger foldedSignedInteger() {
            return foldedSignedInteger == null ? exactInteger : foldedSignedInteger;
        }

        public void foldSignedInteger(final BigInteger value) {
            foldedSignedInteger = value;
        }

        public MemberCall numericConversionCall() {
            return numericConversionCall;
        }

        public void setNumericConversionCall(final MemberCall call) {
            numericConversionCall = call;
        }

        public TypeDescriptor getType() {
            return type;
        }

        public void setType(TypeDescriptor type) {
            this.type = type;
        }

        public boolean equals(Object obj) {
            if (obj == this) return true;
            if (!(obj instanceof Literal that)) return false;
            return Objects.equals(this.value, that.value) && Objects.equals(this.type, that.type);
        }

        public int hashCode() {
            return Objects.hash(value, type);
        }

        public String toString() {
            return "Literal[" + "value=" + value + ", " + "type=" + type + ']';
        }
    }

    final class Logical implements Expr {
        public final Expr left;
        public final Token operator;
        public final Expr right;
        private TypeDescriptor type = TypeDescriptor.ofBoolean();

        public Logical(Expr left, Token operator, Expr right) {
            this.left = left;
            this.operator = operator;
            this.right = right;
        }

        public TypeDescriptor getType() {
            return type;
        }

        public void setType(TypeDescriptor type) {
            this.type = type;
        }

        public boolean equals(Object obj) {
            if (obj == this) return true;
            if (!(obj instanceof Logical that)) return false;
            return Objects.equals(this.left, that.left)
                    && Objects.equals(this.operator, that.operator)
                    && Objects.equals(this.right, that.right);
        }

        public int hashCode() {
            return Objects.hash(left, operator, right);
        }

        public String toString() {
            return "Logical[" + "left=" + left + ", " + "operator=" + operator + ", " + "right=" + right + ']';
        }
    }

    final class Coalesce implements Expr {
        public final Expr left;
        public final Token operator;
        public final Expr right;
        private TypeDescriptor leftNonNullType;
        private TypeDescriptor type;

        public Coalesce(final Expr left, final Token operator, final Expr right) {
            this.left = left;
            this.operator = operator;
            this.right = right;
            this.leftNonNullType = TypeDescriptor.ofInfer();
            this.type = TypeDescriptor.ofInfer();
        }

        public TypeDescriptor leftNonNullType() {
            return leftNonNullType;
        }

        public void setLeftNonNullType(final TypeDescriptor resolvedType) {
            leftNonNullType = resolvedType;
        }

        public TypeDescriptor getType() {
            return type;
        }

        public void setType(final TypeDescriptor resolvedType) {
            type = resolvedType;
        }
    }

    final class Unary implements Expr {
        public final Token operator;
        public final Expr right;
        private TypeDescriptor type;
        private MemberCall operatorCall;
        /// A signed suffix factory received the sign in its value, so the unary minus must not be
        /// applied a second time during emission.
        private boolean signFolded;

        public Unary(Token operator, Expr right, TypeDescriptor type) {
            this.operator = operator;
            this.right = right;
            this.type = type;
        }

        public TypeDescriptor getType() {
            return type;
        }

        public void setType(TypeDescriptor type) {
            this.type = type;
        }

        public MemberCall operatorCall() {
            return operatorCall;
        }

        public void setOperatorCall(final MemberCall call) {
            operatorCall = call;
        }

        public boolean signFolded() {
            return signFolded;
        }

        public void markSignFolded() {
            signFolded = true;
        }

        public boolean equals(Object obj) {
            if (obj == this) return true;
            if (!(obj instanceof Unary that)) return false;
            return Objects.equals(this.operator, that.operator)
                    && Objects.equals(this.right, that.right)
                    && Objects.equals(this.type, that.type);
        }

        public int hashCode() {
            return Objects.hash(operator, right, type);
        }

        public String toString() {
            return "Unary[" + "operator=" + operator + ", " + "right=" + right + ", " + "type=" + type + ']';
        }
    }

    final class Variable implements Expr {
        public final Token name;
        public final List<TypeDescriptor> explicitFunctionTypeArguments;
        private TypeDescriptor type;
        private String resolvedFunctionName;
        private Stmt.FunctionDeclaration resolvedFunctionDeclaration;
        private FunctionDescriptor sourceFunctionType;
        private FunctionDescriptor specializedFunctionType;
        private List<EvidenceArgument> evidenceArguments = List.of();
        private List<TypeDescriptor> reifiedArguments = List.of();
        private FunctionDescriptor storedFunctionType;
        private Token resolvedSymbolToken;
        private Stmt.Var resolvedValueDeclaration;
        private Expr implicitFieldReceiver;
        private String implicitFieldOwner;
        private TypeDescriptor implicitFieldType;
        private boolean implicitFieldReadOnly;
        private Expr implicitPropertyReceiver;
        private String implicitPropertyOwner;
        private TypeDescriptor implicitPropertyType;
        private boolean implicitPropertyReadOnly;
        private JavaSamTarget javaSamTarget;

        public Variable(Token name, TypeDescriptor type) {
            this(name, type, List.of());
        }

        public Variable(Token name, TypeDescriptor type, List<TypeDescriptor> explicitFunctionTypeArguments) {
            this.name = name;
            this.type = type;
            this.explicitFunctionTypeArguments = List.copyOf(explicitFunctionTypeArguments);
        }

        public TypeDescriptor getType() {
            return type;
        }

        public void setType(TypeDescriptor type) {
            this.type = type;
        }

        public String resolvedFunctionName() {
            return resolvedFunctionName;
        }

        public void setResolvedFunctionName(final String name) {
            resolvedFunctionName = name;
        }

        public Stmt.FunctionDeclaration resolvedFunctionDeclaration() {
            return resolvedFunctionDeclaration;
        }

        public void setResolvedFunctionDeclaration(final Stmt.FunctionDeclaration declaration) {
            resolvedFunctionDeclaration = declaration;
        }

        public FunctionDescriptor sourceFunctionType() {
            return sourceFunctionType;
        }

        public void setSourceFunctionType(final FunctionDescriptor type) {
            sourceFunctionType = type;
        }

        public FunctionDescriptor specializedFunctionType() {
            return specializedFunctionType;
        }

        public void setSpecializedFunctionType(final FunctionDescriptor type) {
            specializedFunctionType = type;
        }

        public List<EvidenceArgument> evidenceArguments() {
            return evidenceArguments;
        }

        public void setEvidenceArguments(final List<EvidenceArgument> arguments) {
            evidenceArguments = List.copyOf(arguments);
        }

        public List<TypeDescriptor> reifiedArguments() {
            return reifiedArguments;
        }

        public void setReifiedArguments(final List<TypeDescriptor> arguments) {
            reifiedArguments = List.copyOf(arguments);
        }

        public FunctionDescriptor storedFunctionType() {
            return storedFunctionType;
        }

        public void setStoredFunctionType(final FunctionDescriptor type) {
            storedFunctionType = type;
        }

        public JavaSamTarget javaSamTarget() {
            return javaSamTarget;
        }

        public void setJavaSamTarget(final JavaSamTarget target) {
            javaSamTarget = target;
        }

        public Token resolvedSymbolToken() {
            return resolvedSymbolToken == null ? name : resolvedSymbolToken;
        }

        public void setResolvedSymbolToken(final Token token) {
            resolvedSymbolToken = token;
        }

        public void setResolvedValue(final Token symbolToken, final Stmt.Var declaration) {
            resolvedSymbolToken = symbolToken;
            resolvedValueDeclaration = declaration;
        }

        public Stmt.Var resolvedValueDeclaration() {
            return resolvedValueDeclaration;
        }

        public Expr implicitFieldReceiver() {
            return implicitFieldReceiver;
        }

        public String implicitFieldOwner() {
            return implicitFieldOwner;
        }

        public TypeDescriptor implicitFieldType() {
            return implicitFieldType;
        }

        public boolean implicitFieldReadOnly() {
            return implicitFieldReadOnly;
        }

        public void setImplicitFieldRead(
                final Expr receiver, final String owner, final TypeDescriptor fieldType, final boolean readOnly) {
            implicitFieldReceiver = receiver;
            implicitFieldOwner = owner;
            implicitFieldType = fieldType;
            implicitFieldReadOnly = readOnly;
        }

        public Expr implicitPropertyReceiver() {
            return implicitPropertyReceiver;
        }

        public String implicitPropertyOwner() {
            return implicitPropertyOwner;
        }

        public TypeDescriptor implicitPropertyType() {
            return implicitPropertyType;
        }

        public boolean implicitPropertyReadOnly() {
            return implicitPropertyReadOnly;
        }

        public void setImplicitPropertyRead(
                final Expr receiver, final String owner, final TypeDescriptor propertyType, final boolean readOnly) {
            implicitPropertyReceiver = receiver;
            implicitPropertyOwner = owner;
            implicitPropertyType = propertyType;
            implicitPropertyReadOnly = readOnly;
        }

        public boolean equals(Object obj) {
            if (obj == this) return true;
            if (!(obj instanceof Variable that)) return false;
            return Objects.equals(this.name, that.name) && Objects.equals(this.type, that.type);
        }

        public int hashCode() {
            return Objects.hash(name, type);
        }

        public String toString() {
            return "Variable[" + "name=" + name + ", " + "type=" + type + ']';
        }
    }
}
