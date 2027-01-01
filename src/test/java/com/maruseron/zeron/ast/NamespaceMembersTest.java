package com.maruseron.zeron.ast;

import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.scan.TokenType;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;

public final class NamespaceMembersTest {
    @Test
    public void addingHigherKindedImplementationInvalidatesFlattenedMembers() {
        final var className = token("Container");
        final var declaration = new Stmt.ClassDecl(
                className, List.of(), List.of(), List.of(), (Stmt.Constructor) null, List.of(), List.of(), false);
        final var declarations = List.<Stmt>of(declaration);

        final var before = NamespaceMembers.flatten(declarations);
        declaration.addHigherKindedImplementation(new Stmt.Witness(
                token("ContainerWitness"),
                List.of(),
                TypeDescriptor.ofName("Contract"),
                TypeDescriptor.ofName("Target")));
        final var after = NamespaceMembers.flatten(declarations);

        assertEquals(1, before.size());
        assertEquals(2, after.size());
        assertNotSame(before, after);
    }

    private static Token token(final String name) {
        return new Token(TokenType.IDENTIFIER, name, null, 1);
    }
}
