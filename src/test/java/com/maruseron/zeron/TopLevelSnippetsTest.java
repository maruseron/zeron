package com.maruseron.zeron;

import com.maruseron.zeron.ast.TopLevelSnippets;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;

public final class TopLevelSnippetsTest {
    @Test
    public void splitsOnlyDepthZeroSemicolons() {
        assertEquals(List.of("fn f(): Unit { let x = 1; let y = 2; };", " f()"),
                TopLevelSnippets.split("fn f(): Unit { let x = 1; let y = 2; }; f()"));
        assertEquals(List.of("let text = \"a;b\";", " text"),
                TopLevelSnippets.split("let text = \"a;b\"; text"));
        assertEquals(List.of("a;", " b;", " c"), TopLevelSnippets.split("a; b; c"));
    }
}
