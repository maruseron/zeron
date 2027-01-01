package com.maruseron.zeron;

import com.maruseron.zeron.format.CanonicalStyle;
import com.maruseron.zeron.format.SourceFormatter;

import org.junit.Test;

import static org.junit.Assert.assertTrue;

public final class ReturnRefinementFormatterTest {
    @Test
    public void preservesReturnRefinementBeforePerforms() throws Exception {
        final var source = """
                fn clamp(value: Int, low: Int, high: Int where low <= high): Int where low <= it and it <= high = value;
                fn guarded(value: Int): Int where it >= 0 performs Failure = value;
                """;
        final var result = SourceFormatter.format(source, "return-refinement.zn", CanonicalStyle.load());
        assertTrue(result.diagnostics().toString(), result.formattedSource().isPresent());
        final var formatted = result.formattedSource().orElseThrow();
        assertTrue(formatted, formatted.contains("where low <= it and it <= high"));
        assertTrue(formatted, formatted.contains("where it >= 0 performs Failure"));
    }
}
