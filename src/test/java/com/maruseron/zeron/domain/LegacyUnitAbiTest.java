package com.maruseron.zeron.domain;

import org.junit.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

/// ZEP-0198 stage 8: a schema-9 index used the old reference-returning `Unit` ABI. The loader
/// cannot carry per-artifact ABI provenance through import, so a `Unit`-exporting declaration is
/// rejected instead of emitting a `void` descriptor that disagrees with its provider.
public final class LegacyUnitAbiTest {
    @Test
    public void rejectsLegacyUnitExports() {
        final var unitFunction = new ZeronLibraryIndex.FunctionExport(
                "legacy.ignore", "legacy/Main", null,
                TypeDescriptor.functionOf("ignore", TypeDescriptor.ofUnit(), TypeDescriptor.ofInt()));

        assertEquals("legacy.ignore", ZeronLibraryIndex.legacyUnitExport(unitFunction));
        assertThrows(IOException.class,
                () -> ZeronLibraryIndex.rejectLegacyUnitExports(List.of(unitFunction)));
    }

    @Test
    public void acceptsLegacyNonUnitExports() throws IOException {
        final var intFunction = new ZeronLibraryIndex.FunctionExport(
                "legacy.count", "legacy/Main", null,
                TypeDescriptor.functionOf("count", TypeDescriptor.ofInt(), TypeDescriptor.ofInt()));

        assertNull(ZeronLibraryIndex.legacyUnitExport(intFunction));
        ZeronLibraryIndex.rejectLegacyUnitExports(List.of(intFunction));
    }
}
