package com.maruseron.zeron.analize;

import com.maruseron.zeron.scan.Scanner;
import com.maruseron.zeron.verify.Formula;
import com.maruseron.zeron.verify.Formulas;
import com.maruseron.zeron.verify.ScalarType;
import com.maruseron.zeron.verify.Term;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/// Call-boundary fact invalidation (ZEP-0195): heap observations are dropped, while binding-value
/// facts and fixed-length observations survive because a call cannot reassign a caller local.
public final class FactInvalidationTest {
    @Test
    public void dropsHeapObservationsAndKeepsBindingValueFacts() {
        final var root = Scanner.from("items", "test.zn").scanTokens().getFirst();
        final var state = new FlowState();
        final var rootPath = new Term.Path(root, List.of(), ScalarType.INT);
        final var memberPath = new Term.Path(root, List.of("size"), ScalarType.INT);
        final var constant = new Term.Constant(ScalarType.INT, 5);
        final var rootFact = Formulas.atom(Formula.CompareOperator.LESS_EQUAL, rootPath, constant);
        final var memberFact = Formulas.atom(Formula.CompareOperator.LESS_EQUAL, memberPath, constant);
        final var lengthFact = Formulas.atom(Formula.CompareOperator.EQUAL,
                new Term.Length(rootPath), constant);
        state.addScalarFact(rootFact);
        state.addScalarFact(memberFact);
        state.addScalarFact(lengthFact);
        state.put(FlowPath.of(root), new FlowFact(true, null));
        state.put(FlowPath.of(root).member("size"), new FlowFact(false, null));

        state.invalidateHeapObservations();

        assertNotNull("root nullness is a binding-value fact", state.get(FlowPath.of(root)));
        assertNull("a member observation is not preserved", state.get(FlowPath.of(root).member("size")));
        assertEquals(state.scalarFacts().toString(), 2, state.scalarFacts().size());
        assertTrue(state.scalarFacts().toString(),
                state.scalarFacts().contains(Formulas.normalize(rootFact)));
        assertTrue(state.scalarFacts().toString(),
                state.scalarFacts().contains(Formulas.normalize(lengthFact)));
    }
}
