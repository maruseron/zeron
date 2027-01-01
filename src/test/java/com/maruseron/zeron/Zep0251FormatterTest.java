package com.maruseron.zeron;

import com.maruseron.zeron.format.CanonicalStyle;
import com.maruseron.zeron.format.SourceFormatter;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class Zep0251FormatterTest {
    @Test
    public void formatterPreservesCanonicalEffectCaseGrouping() throws Exception {
        final var style = CanonicalStyle.load();
        final var source = """
                effect Ask<T> responds T {}
                effect Check {}
                public fn demo(value: Int): Int = match (value) {
                    case 0 -> 0;
                    case _ -> 1;
                    case performs Check if ready() -> 2;
                    case performs Ask<Int>, k -> k.resume(3);
                };
                """;
        final var result = SourceFormatter.format(source, "EffectMatch.zn", style);
        assertTrue(result.diagnostics().toString(), result.formattedSource().isPresent());
        final var formatted = result.formattedSource().orElseThrow();
        assertTrue(formatted, formatted.contains("case performs Ask<Int>, k ->"));
        assertTrue(formatted, formatted.indexOf("case 0 ->") < formatted.indexOf("case performs Check"));
        assertTrue(formatted, formatted.indexOf("case performs Check") < formatted.indexOf("case performs Ask<Int>"));
        final var repeated = SourceFormatter.format(formatted, "EffectMatch.zn", style);
        assertEquals(formatted, repeated.formattedSource().orElseThrow());
    }
}
