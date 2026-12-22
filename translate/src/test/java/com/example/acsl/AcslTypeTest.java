package com.example.acsl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AcslTypeTest {

    private static final AcslType.Synonyms RELATION = name -> name.equals("Relation")
            ? new AcslType.Synonym("Relation", List.of("A", "B"), AcslType.parse("Set<Tuple<A,B> >", List.of("A", "B")))
            : null;

    @Test
    void canonicalPrint() {
        assertEquals("Set<Tuple<A,B> >", AcslType.parse("Set<Tuple<A, B>>", List.of("A", "B")).print());
        assertEquals("int *", AcslType.parse("int *", List.of()).print());
        assertEquals("unsigned int", AcslType.parse("unsigned  int", List.of()).print());
        assertEquals("\\list<integer>", AcslType.parse("\\list< integer >", List.of()).print());
    }

    @Test
    void unifyThroughSynonymsAndCIntegers() {
        AcslType pattern = AcslType.parse("Set<A>", List.of("A"));
        AcslType actual = AcslType.parse("Relation<integer,boolean>", List.of());
        Map<String, AcslType> s = AcslType.unify(pattern, actual, Map.of(), RELATION);
        assertEquals("Tuple<integer,boolean>", s.get("A").print());
        // valor C int onde se espera um genérico: vale como integer
        Map<String, AcslType> c = AcslType.unify(AcslType.parse("A", List.of("A")), AcslType.named("int"), Map.of(),
                AcslType.Synonyms.NONE);
        assertEquals("integer", c.get("A").print());
    }

    @Test
    void rigidGenericsAndMismatch() {
        AcslType tuple = AcslType.parse("Tuple<A,B>", List.of("A", "B"));
        AcslType list = AcslType.parse("\\list<A>", List.of("A"));
        AcslType actual = AcslType.parse("Tuple<X,Y>", List.of("X", "Y"));
        assertEquals(2, AcslType.unify(tuple, actual, Map.of(), AcslType.Synonyms.NONE).size());
        assertNull(AcslType.unify(list, actual, Map.of(), AcslType.Synonyms.NONE));
    }

    @Test
    void parserHeaders() {
        AcslParser.Proposition p = AcslParser.proposition("admit lemma frame{L1, L2}<A>: \\true");
        assertEquals("admit lemma", p.keyword());
        assertEquals(List.of("L1", "L2"), p.labels());
        assertEquals(List.of("A"), p.generics());
        AcslParser.TypeDeclaration t = AcslParser.typeDeclaration("type Relation<A,B> = Set<Tuple<A,B> >");
        assertEquals("Set<Tuple<A,B> >", t.definition());
        assertNull(AcslParser.typeDeclaration("type Set<A>").definition());
        AcslParser.Header h = AcslParser.header("logic integer f{L}<A>(A x) reads x");
        assertEquals(List.of("L"), h.labels());
        assertEquals(List.of("A"), h.generics());
    }
}
