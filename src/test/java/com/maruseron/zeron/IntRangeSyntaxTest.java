package com.maruseron.zeron;

import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.format.CanonicalStyle;
import com.maruseron.zeron.format.SourceFormatter;
import com.maruseron.zeron.scan.Scanner;
import com.maruseron.zeron.scan.TokenType;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public final class IntRangeSyntaxTest {
    @Test
    public void scansHalfOpenRangeByLongestMatch() {
        final var tokens = Scanner.from("0..<n 0..n 0...n", "half-open.zn").scanTokens();
        assertEquals(TokenType.INT, tokens.get(0).type());
        assertEquals(TokenType.DOT_DOT_LT, tokens.get(1).type());
        assertEquals(TokenType.IDENTIFIER, tokens.get(2).type());
        final var dotRange = tokens.stream()
                .filter(token -> token.type() == TokenType.DOT_DOT)
                .toList();
        assertEquals(1, dotRange.size());
        final var ellipsis = tokens.stream()
                .filter(token -> token.type() == TokenType.ELLIPSIS)
                .toList();
        assertEquals(1, ellipsis.size());
    }

    @Test
    public void halfOpenRangeKeepsLowestPrecedenceAndRightAssociativity() {
        final var unit = Parser.of(Scanner.from("fn main() { let range = 0..<n - 1; }", "half-open.zn")
                        .scanTokens())
                .parseCompilationUnit("half-open.zn");
        final var function = (Stmt.Function) unit.declarations().getFirst();
        final var variable = (Stmt.Var) function.body().getFirst();
        final var call = (Expr.MemberCall) variable.initializer();
        assertEquals("halfOpen", call.name.lexeme());
        assertEquals("zeron.ranges.IntRange", ((Expr.Variable) call.receiver).name.lexeme());
        final var end = (Expr.Binary) call.arguments.get(1);
        assertEquals(TokenType.MINUS, end.operator.type());
        assertNotNull(end.left);
    }

    @Test
    public void formatterKeepsHalfOpenRangeCompact() throws Exception {
        final var style = CanonicalStyle.load();
        final var source = "fn main(){for(let i in 0 ..< values.length-1){consume(i);}}";
        final var formatted = SourceFormatter.format(source, "half-open.zn", style)
                .formattedSource()
                .orElseThrow();
        assertTrue(formatted, formatted.contains("0..<values.length - 1"));
        assertEquals(
                formatted,
                SourceFormatter.format(formatted, "half-open.zn", style)
                        .formattedSource()
                        .orElseThrow());
    }
}
