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
    // Version 28: `out` on an `admits scoped` parameter gives the variance flag its container
    // covariance meaning (ZEP-0225), and generic applications carry one qualifier byte per type
    // argument so multi-parameter positions survive separate compilation (ZEP-0237 stage 6). Older
    // readers would misread either addition, so both share the schema bump.
    public static final int API_INDEX_SCHEMA_VERSION = 28;
    public static final int STANDARD_LIBRARY_API_VERSION = 27;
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
