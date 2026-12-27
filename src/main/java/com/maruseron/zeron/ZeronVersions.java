package com.maruseron.zeron;

import java.nio.file.Path;

public final class ZeronVersions {
    /// Schema 27 is the ZEP-0199 shape ABI: the index carries a function-shape table recording the
    /// provider's rendered shape class name (stage 4) and whether each emitted typed shape has the
    /// `Object`-shaped super-interface and boxing bridge (stage 3). Both stages ship in the same
    /// unreleased cycle, so they share one bump. Schema 26 was the ZEP-0198 canonical `void` result
    /// ABI. Schema 25 adds the
    /// ZEP-0202 container-admissibility encoding: `admits scoped` / `admits once` on type parameters
    /// plus the qualified-container flags on generic applications. Schema 24 added the ZEP-0222
    /// affinity flags. Alpha has no legacy readers: compiled libraries are rebuilt together.
    // Version 29: per-parameter modes replace the parallel once-flag list (ZEP-0236). A parameter
    // mode byte also carries the `borrow once` bit, and older readers would misread the encoding.
    // Version 30: property exports record the `borrow` property mode (ZEP-0227). The standard
    // library API version 30 adds the ZEP-0143 IntRange metadata surface and half-open constructor
    // on top of the ZEP-0238 view/refinement and ZEP-0197 one-shot stream surface.
    // Version 32: function, extension, and method exports carry optional per-parameter refinement
    // encodings (ZEP-0144). Schema 31 stays readable with absent refinement metadata.
    // Version 33: exported type-parameter bounds carry a per-bound `canonical` qualifier flag
    // (ZEP-0231). Older indexes read every bound as ordinary.
    // Standard-library API version 31 adds the List.of and Set.of companion factories (ZEP-0229).
    // Standard-library API version 32 adopts canonical bounds on the capturing collections and
    // removes HashMap.fromOperations (ZEP-0231).
    // Standard-library API version 33 adds wall-clock Timestamp and WallClock (ZEP-0248).
    // Version 34: class exports record whether the canonical constructor is a `once` constructor
    // (ZEP-0252). Named-constructor signatures already carry their `once` result flag.
    // Standard-library API version 34 adds filesystem metadata, mutation, temporary paths,
    // symlink helpers, binary whole-file I/O, and writer modes (ZEP-0249), plus subprocess
    // commands, process handles, process failures, environment snapshots, and argument access
    // (ZEP-0250).
    // Version 35: receiver-context variant metadata records operation, receiver context, stable
    // JVM name, required/supported slots, and default dependency slots (ZEP-0253).
    // Version 36: class exports record class-level `once` and `scoped` constructor guarantee flags
    // alongside effective per-constructor `once` flags (ZEP-0259).
    // Version 37: function and method exports record optional return-refinement encodings
    // (ZEP-0256); older indexes read with no postcondition metadata.
    // Version 38: class exports record the checked `immutable` declaration commitment flag
    // (ZEP-0260); older indexes read the commitment as absent while keeping derived facts.
    // Standard-library API version 35 adopts evidence-indexed type parameters on the hash-based and
    // sorted collections, their views, and same-witness operations (ZEP-0233).
    public static final int API_INDEX_SCHEMA_VERSION = 39;
    public static final int STANDARD_LIBRARY_API_VERSION = 35;
    /// Semantics version for pinned deep-immutability facts (ZEP-0196). Bump whenever the intrinsic
    /// classification table or a derivation rule changes in a way that alters a fact for an
    /// unchanged declaration. Consumers treat facts from another version as absent.
    public static final int IMMUTABILITY_FACT_VERSION = 1;
    public static final String API_INDEX_FILE_NAME = "api-v" + API_INDEX_SCHEMA_VERSION + ".bin";
    public static final String API_INDEX_JAR_ENTRY = "META-INF/zeron/" + API_INDEX_FILE_NAME;
    public static final Path API_INDEX_RELATIVE_PATH =
            Path.of("META-INF", "zeron", API_INDEX_FILE_NAME);

    private ZeronVersions() {}
}
