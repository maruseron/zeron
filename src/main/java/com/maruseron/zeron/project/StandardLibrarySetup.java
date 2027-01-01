package com.maruseron.zeron.project;

import com.maruseron.zeron.domain.ZeronLibraryIndex;

import java.nio.file.Path;
import java.util.List;

/// Resolved standard-library sources and indexes used by a compilation or project analysis.
public record StandardLibrarySetup(
        boolean bundleStandardLibrarySources, List<Path> libraryRoots, List<ZeronLibraryIndex> libraries) {
    public StandardLibrarySetup {
        libraryRoots = List.copyOf(libraryRoots);
        libraries = List.copyOf(libraries);
    }
}
