package com.maruseron.zeron.analize;

import com.maruseron.zeron.domain.ZeronLibraryIndex;

import java.util.List;
import java.util.function.Function;

/// Computes the pinned deep-immutability facts written into an API index (ZEP-0196). This is the
/// only bridge from the resolver's declaration view to the index schema; `domain` receives plain
/// records and never sees a resolution context.
public final class ImmutabilityFacts {
    private ImmutabilityFacts() {}

    /// @param libraries the compiled libraries this compilation was resolved against; references
    ///                  to their types become external requirements instead of flattened results
    public static Function<String, ZeronLibraryIndex.ImmutabilityFactExport> exporter(
            final ResolutionResult resolution, final List<ZeronLibraryIndex> libraries) {
        final var environment = TypeImmutability.Environment.of(resolution,
                ZeronLibraryIndex.immutabilityFactsOf(libraries),
                ZeronLibraryIndex.exportedNominalNamesOf(libraries));
        return qualifiedName -> TypeImmutability.exportFact(environment, qualifiedName);
    }
}
