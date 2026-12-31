package com.maruseron.zeron.analize;

import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.NamespaceMembers;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.diagnostic.RunDiagnostics;
import com.maruseron.zeron.domain.FunctionBindingRegistry;
import com.maruseron.zeron.domain.JavaClassPath;
import com.maruseron.zeron.domain.NewtypeRepresentations;
import com.maruseron.zeron.domain.ResolutionError;
import com.maruseron.zeron.domain.ZeronLibraryIndex;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class ResolutionService {
    private final String packageName;
    private final List<Path> javaClassPathRoots;
    private final FunctionBindingRegistry functionBindings;
    private final Map<String, ZeronLibraryIndex.ImmutabilityFactExport> libraryImmutabilityFacts;
    private final java.util.Set<String> libraryTypes;
    private final Map<String, List<ZeronLibraryIndex.RequiredCallableSlot>> libraryRequiredCallableSlots;

    public ResolutionService() {
        this("", List.of(), FunctionBindingRegistry.standard());
    }

    public ResolutionService(final String packageName) {
        this(packageName, List.of(), FunctionBindingRegistry.standard());
    }

    public ResolutionService(final String packageName, final List<Path> javaClassPathRoots) {
        this(packageName, javaClassPathRoots, FunctionBindingRegistry.standard());
    }

    public ResolutionService(
            final String packageName,
            final List<Path> javaClassPathRoots,
            final FunctionBindingRegistry functionBindings) {
        this(packageName, javaClassPathRoots, functionBindings, List.of());
    }

    /// @param libraries the compiled libraries being resolved against (ZEP-0196); their pinned
    ///                  facts are authoritative and their public types are never re-derived
    public ResolutionService(
            final String packageName,
            final List<Path> javaClassPathRoots,
            final FunctionBindingRegistry functionBindings,
            final List<ZeronLibraryIndex> libraries) {
        this.packageName = packageName == null ? "" : packageName;
        this.javaClassPathRoots = List.copyOf(javaClassPathRoots);
        this.functionBindings =
                FunctionBindingRegistry.standard().withBindings(Objects.requireNonNull(functionBindings));
        this.libraryImmutabilityFacts = ZeronLibraryIndex.immutabilityFactsOf(libraries);
        this.libraryTypes = ZeronLibraryIndex.exportedNominalNamesOf(libraries);
        final var requiredCallableSlots = new LinkedHashMap<String, List<ZeronLibraryIndex.RequiredCallableSlot>>();
        for (final var library : libraries) {
            for (final var variant : library.receiverVariants()) {
                final var slot = ZeronLibraryIndex.parseRequiredCallableOwner(variant.ownerName());
                if (slot == null || !variant.required() || variant.supported()) continue;
                requiredCallableSlots
                        .computeIfAbsent(slot.qualifiedName(), _ -> new ArrayList<>())
                        .add(slot);
            }
        }
        this.libraryRequiredCallableSlots = requiredCallableSlots.entrySet().stream()
                .collect(java.util.stream.Collectors.toUnmodifiableMap(
                        Map.Entry::getKey, entry -> List.copyOf(entry.getValue())));
    }

    public ResolutionResult resolve(final List<Stmt> statements) {
        return resolveUnits(List.of(new CompilationUnit(null, packageName, statements)));
    }

    public ResolutionResult resolveUnits(final List<CompilationUnit> units) {
        final var result = resolveUnitsWithDiagnostics(units);
        if (!result.errors().isEmpty())
            throw ResolutionError.fromDiagnostic(result.errors().getFirst());
        return result;
    }

    public ResolutionResult resolveWithDiagnostics(final List<Stmt> statements) {
        return resolveUnitsWithDiagnostics(List.of(new CompilationUnit(null, packageName, statements)));
    }

    public ResolutionResult resolveUnitsWithDiagnostics(final List<CompilationUnit> units) {
        return resolveUnitsWithDiagnostics(units, new RunDiagnostics());
    }

    /// Resolves `units` using the caller's per-run diagnostics handle. Callers that parse before
    /// resolving pass the same handle so parser lints, warnings, and denied lint errors belong to
    /// this run and not to a global channel.
    public ResolutionResult resolveUnitsWithDiagnostics(
            final List<CompilationUnit> units, final RunDiagnostics diagnostics) {
        final var context = new ResolutionContext(
                packageName,
                new JavaClassPath(javaClassPathRoots),
                functionBindings,
                libraryImmutabilityFacts,
                libraryTypes,
                diagnostics);
        applyLibraryRequiredCallableSlots(context, units);
        // Resolution registers every newtype declared by, or imported into, this compilation.
        // Clear stale representations so independent compilations in the same JVM cannot resolve
        // unrelated declarations through a previously compiled newtype of the same name.
        NewtypeRepresentations.reset();
        return Resolver.resolveUnits(context, units);
    }

    private void applyLibraryRequiredCallableSlots(final ResolutionContext context, final List<CompilationUnit> units) {
        if (libraryRequiredCallableSlots.isEmpty()) return;
        for (final var unit : units) {
            if (!unit.metadataOnly()) continue;
            for (final var member : NamespaceMembers.flatten(unit.declarations())) {
                if (!(member.declaration() instanceof Stmt.FunctionDeclaration function)) continue;
                final var qualifiedName = member.namespaceName() == null
                        ? qualify(unit.packageName(), function.name().lexeme())
                        : NamespaceMembers.qualifiedName(
                                unit.packageName(),
                                member.namespaceName(),
                                function.name().lexeme());
                final var slots = libraryRequiredCallableSlots.get(qualifiedName);
                if (slots == null) continue;
                final var typeParameters = function.typeDescriptor().typeParameters();
                for (final var slot : slots) {
                    if (slot.parameterIndex() >= typeParameters.size()) continue;
                    final var parameter = typeParameters.get(slot.parameterIndex());
                    if (slot.boundIndex() >= parameter.bounds().size()) continue;
                    context.requiredContractMethodSlots
                            .computeIfAbsent(parameter, _ -> new java.util.LinkedHashSet<>())
                            .add(ReceiverVariants.evidenceSlotKey(slot.boundIndex(), slot.slotIndex()));
                }
            }
        }
    }

    private static String qualify(final String packageName, final String name) {
        return packageName == null || packageName.isEmpty() ? name : packageName + "." + name;
    }
}
