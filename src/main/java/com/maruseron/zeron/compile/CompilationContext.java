package com.maruseron.zeron.compile;

import com.maruseron.zeron.analize.ResolutionResult;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.NamespaceMembers;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.diagnostic.RunDiagnostics;
import com.maruseron.zeron.domain.Bind;
import com.maruseron.zeron.domain.FunctionBindingRegistry;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.FunctionShapeKey;
import com.maruseron.zeron.domain.FunctionShapeNames;
import com.maruseron.zeron.domain.SymbolTable;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.ZeronLibraryIndex;
import com.maruseron.zeron.scan.Token;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassHierarchyResolver;
import java.lang.classfile.Label;
import java.lang.constant.ClassDesc;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

final class CompilationContext {
    /// A `using` scope either holds per-resource locals (`resourceLocals`, static count) or an
    /// `Object[]` (`resources`, dynamic fallback).
    record ActiveUsing(Bind resources, Bind acquiredCount, List<Bind> resourceLocals) {}

    record ActiveIterator(Bind local, TypeDescriptor type) {}

    final ClassFile classFile;
    List<Stmt> topLevelDeclarations;
    final List<CompilationUnit> compilationUnits;
    final Path outputDirectory;
    final String mainClassName;
    final boolean includeBundledSourcesInIndex;
    final boolean libraryBuild;
    final List<ZeronLibraryIndex> libraries;
    final CompilationMetadata metadata;
    final List<Path> javaClassPathRoots;
    final FunctionBindingRegistry functionBindings;
    final CompilationOptions options;
    final RunDiagnostics runDiagnostics;
    final Map<Stmt, String> sourcePathsByDeclaration = new IdentityHashMap<>();
    private final Set<String> validatedNewtypeNames = new java.util.HashSet<>();
    private final Map<String, Set<ClassDesc>> validatedNewtypeNestsByOwner = new HashMap<>();
    private final Map<ClassDesc, ClassHierarchyResolver.ClassHierarchyInfo> generatedTypes = new HashMap<>();
    private final Map<FunctionShapeKey, Boolean> emittedShapes = new HashMap<>();

    ResolutionResult resolution;
    LambdaCompilationPlan lambdaPlan;
    InitializationPlanner.Plan initializationPlan =
            new InitializationPlanner.Plan(List.of(), java.util.Map.of(), java.util.Map.of(), List.of());
    String currentHolderName;
    SymbolTable<Stmt> symbols;
    TypeDescriptor lastEmittedType;
    TypeDescriptor currentReturnType;
    /// ZEP-0198: the last expression left no value because a lowered `Unit` declaration returned
    /// `void`. A converter materializes `Unit.INSTANCE`; a discarding statement does not pop.
    boolean lastEmittedVoid;
    /// The declaration currently being emitted has a `void` result, so its `return` statements emit
    /// `return_` instead of producing a `Unit` value.
    boolean currentResultIsVoid;
    /// Inside a generic effect's named constructor the hidden application descriptor is a local
    /// parameter; constructing the canonical payload forwards it unchanged.
    Token currentEffectDescriptorToken;
    String currentEffectDescriptorOwner;
    int localSlotOffset;
    boolean emittingLambdaImplementation;
    /// ZEP-0199: the class or holder that owns the lambda body currently being emitted. Access
    /// bridges compare a member's owner against this, not against the entry holder.
    String currentLambdaOwner;
    int loopTemporaryCount;
    int propertyTemporaryCount;
    final Deque<Label> loopExitLabels = new ArrayDeque<>();
    final Deque<Label> loopContinueLabels = new ArrayDeque<>();
    final Deque<Integer> loopUsingDepths = new ArrayDeque<>();
    final Deque<ActiveUsing> activeUsingScopes = new ArrayDeque<>();
    final java.util.Set<Integer> resourceDisposalArities = new java.util.TreeSet<>();
    final Deque<Integer> loopIteratorDepths = new ArrayDeque<>();
    final Deque<ActiveIterator> activeIterators = new ArrayDeque<>();

    CompilationContext(
            final List<CompilationUnit> units,
            final String mainClassName,
            final List<ZeronLibraryIndex> libraries,
            final Path outputDirectory,
            final boolean includeBundledSourcesInIndex,
            final boolean libraryBuild,
            final List<Path> javaClassPathRoots,
            final FunctionBindingRegistry functionBindings,
            final CompilationOptions options,
            final RunDiagnostics runDiagnostics) {
        compilationUnits = List.copyOf(units);
        this.libraries = List.copyOf(libraries);
        classFile = ClassFile.of(
                ClassFile.ClassHierarchyResolverOption.of(sourceTypeResolver(compilationUnits, generatedTypes)));
        this.outputDirectory = outputDirectory;
        this.includeBundledSourcesInIndex = includeBundledSourcesInIndex;
        this.libraryBuild = libraryBuild;
        this.javaClassPathRoots = List.copyOf(javaClassPathRoots);
        this.functionBindings = Objects.requireNonNull(functionBindings);
        this.options = Objects.requireNonNull(options);
        this.runDiagnostics = Objects.requireNonNull(runDiagnostics);
        metadata = new CompilationMetadata(compilationUnits, this.libraries, mainClassName);
        indexValidatedNewtypes();
        topLevelDeclarations = compilationUnits.stream()
                .filter(unit -> !unit.metadataOnly())
                .flatMap(unit -> NamespaceMembers.flatten(unit.declarations()).stream())
                .map(NamespaceMembers.Member::declaration)
                .toList();
        for (final var unit : compilationUnits) {
            for (final var member : NamespaceMembers.flatten(unit.declarations())) {
                sourcePathsByDeclaration.put(member.declaration(), unit.sourcePath());
            }
        }
        this.mainClassName = mainClassName;
    }

    private void indexValidatedNewtypes() {
        for (final var unit : compilationUnits) {
            for (final var member : NamespaceMembers.flatten(unit.declarations())) {
                if (!(member.declaration() instanceof Stmt.NewtypeDecl newtype) || newtype.validator() == null)
                    continue;
                final var typeName = newtype.name().lexeme();
                validatedNewtypeNames.add(typeName);
                final var namespaceName = typeName.substring(typeName.lastIndexOf('.') + 1);
                final var owner = CompilationMetadata.namespaceOwner(unit.packageName(), namespaceName);
                validatedNewtypeNestsByOwner
                        .computeIfAbsent(owner, _ -> new LinkedHashSet<>())
                        .add(ClassDesc.of(typeName));
            }
        }
    }

    boolean isValidatedNewtype(final String typeName) {
        return validatedNewtypeNames.contains(typeName);
    }

    List<ClassDesc> validatedNewtypeNestMembers(final String namespaceOwner) {
        final var members = validatedNewtypeNestsByOwner.get(namespaceOwner);
        return members == null ? List.of() : List.copyOf(members);
    }

    private static ClassHierarchyResolver sourceTypeResolver(
            final List<CompilationUnit> units,
            final Map<ClassDesc, ClassHierarchyResolver.ClassHierarchyInfo> generatedTypes) {
        final var sourceTypes = new HashMap<ClassDesc, ClassHierarchyResolver.ClassHierarchyInfo>();
        for (final var unit : units) {
            for (final var member : NamespaceMembers.flatten(unit.declarations())) {
                final var declaration = member.declaration();
                if (declaration instanceof Stmt.ClassDecl classDeclaration) {
                    sourceTypes.put(
                            ClassDesc.of(classDeclaration.name().lexeme()),
                            ClassHierarchyResolver.ClassHierarchyInfo.ofClass(ClassDesc.of("java.lang.Object")));
                } else if (declaration instanceof Stmt.ContractDecl contractDeclaration) {
                    sourceTypes.put(
                            ClassDesc.of(contractDeclaration.name().lexeme()),
                            ClassHierarchyResolver.ClassHierarchyInfo.ofInterface());
                } else if (declaration instanceof Stmt.SumDecl sumDeclaration) {
                    sourceTypes.put(
                            ClassDesc.of(sumDeclaration.name().lexeme()),
                            ClassHierarchyResolver.ClassHierarchyInfo.ofInterface());
                    for (final var sumCase : sumDeclaration.cases()) {
                        sourceTypes.put(
                                ClassDesc.of(sumDeclaration.generatedCaseName(sumCase)),
                                ClassHierarchyResolver.ClassHierarchyInfo.ofClass(ClassDesc.of("java.lang.Object")));
                    }
                } else if (declaration instanceof Stmt.ProductDecl productDeclaration) {
                    sourceTypes.put(
                            ClassDesc.of(productDeclaration.name().lexeme()),
                            ClassHierarchyResolver.ClassHierarchyInfo.ofClass(ClassDesc.of("java.lang.Object")));
                } else if (declaration instanceof Stmt.NewtypeDecl newtypeDeclaration) {
                    sourceTypes.put(
                            ClassDesc.of(newtypeDeclaration.name().lexeme()),
                            ClassHierarchyResolver.ClassHierarchyInfo.ofClass(ClassDesc.of("java.lang.Object")));
                }
            }
        }
        sourceTypes.put(
                ClassDesc.of("zeron.runtime.RaisedEffect"),
                ClassHierarchyResolver.ClassHierarchyInfo.ofClass(ClassDesc.of("java.lang.RuntimeException")));
        sourceTypes.put(
                ClassDesc.of("zeron.lang.Unit"),
                ClassHierarchyResolver.ClassHierarchyInfo.ofClass(ClassDesc.of("java.lang.Object")));
        final var fallback = ClassHierarchyResolver.defaultResolver();
        return resolver -> {
            final var sourceType = sourceTypes.get(resolver);
            if (sourceType != null) return sourceType;
            final var generatedType = generatedTypes.get(resolver);
            return generatedType != null ? generatedType : fallback.getClassInfo(resolver);
        };
    }

    void registerGeneratedInterface(final String name) {
        generatedTypes.put(ClassDesc.of(name), ClassHierarchyResolver.ClassHierarchyInfo.ofInterface());
    }

    void registerGeneratedClass(final String name) {
        generatedTypes.put(
                ClassDesc.of(name),
                ClassHierarchyResolver.ClassHierarchyInfo.ofClass(ClassDesc.of("java.lang.Object")));
    }

    void recordEmittedShape(final FunctionShapeKey key, final boolean objectBridge) {
        emittedShapes.put(key, objectBridge);
    }

    Map<FunctionShapeKey, Boolean> emittedShapes() {
        return Map.copyOf(emittedShapes);
    }

    void ensureFunctionShape(final FunctionShapeKey key, final FunctionDescriptor erasedType) {
        final var name = FunctionShapeNames.interfaceName(key);
        if (generatedTypes.containsKey(ClassDesc.of(name))) return;
        registerGeneratedInterface(name);
        final var objectBridge = lambdaPlan != null && lambdaPlan.objectBridgeFor(key);
        try {
            RuntimeSupportEmitter.emitFunctionShape(outputDirectory, key, erasedType, objectBridge);
        } catch (final IOException failure) {
            throw new IllegalStateException("Could not emit function shape " + name, failure);
        }
        recordEmittedShape(key, objectBridge);
    }

    void refreshResolvedDeclarations() {
        final var declarations = new java.util.ArrayList<Stmt>();
        for (var unitIndex = 0; unitIndex < compilationUnits.size(); unitIndex++) {
            final var unit = compilationUnits.get(unitIndex);
            if (unit.metadataOnly()) continue;
            for (final var member : NamespaceMembers.flatten(unit.declarations())) {
                declarations.add(member.declaration());
                sourcePathsByDeclaration.put(member.declaration(), unit.sourcePath());
            }
        }
        topLevelDeclarations = List.copyOf(declarations);
        metadata.indexResolvedFunctions(compilationUnits, mainClassName, resolution);
    }

    String sourcePath(final Stmt declaration) {
        return sourcePathsByDeclaration.get(declaration);
    }

    String sourcePath(final Token token) {
        for (final var declaration : topLevelDeclarations) {
            if (declarationName(declaration) == token) return sourcePath(declaration);
        }
        return null;
    }

    private static Token declarationName(final Stmt declaration) {
        return switch (declaration) {
            case Stmt.ClassDecl classDeclaration -> classDeclaration.name();
            case Stmt.ContractDecl contractDeclaration -> contractDeclaration.name();
            case Stmt.FunctionDeclaration function -> function.name();
            case Stmt.Var variable -> variable.name();
            default -> null;
        };
    }
}
