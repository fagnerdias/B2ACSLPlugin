package com.example.bxml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * {@link GhostTypes}: o tipo do universo ghost isolado a partir do tipo real, num só lugar — D-tipos
 * em toda profundidade, sem tipo por omissão.
 */
class GhostTypesTest {

    @Test
    void genericHeadsBecomeDTypesAtEveryDepth() {
        assertEquals("DSet<DTuple<integer, integer> >", GhostTypes.of("Set<Tuple<integer, integer> >"));
        assertEquals("DSet<DSet<integer> >", GhostTypes.of("Set<Set<integer> >"));
        assertEquals("DRelation<integer,integer>", GhostTypes.of("Relation<integer,integer>"));
        // Function<A,B> é sinónimo de Relation<A,B>
        assertEquals("DRelation<integer,boolean>", GhostTypes.of("Function<integer,boolean>"));
        assertEquals("\\list<DSet<integer> >", GhostTypes.of("\\list<Set<integer> >"));
        assertEquals("integer", GhostTypes.of("integer"));
        assertEquals("boolean", GhostTypes.of("boolean"));
    }

    @Test
    void alreadyGhostTypesAndSignaturesAreConvertedOnce() {
        assertEquals("DSet<integer>", GhostTypes.of("DSet<integer>"));
        assertEquals("logic DSet<A> dlib_f<A>(DSet<A> s, DRelation<A,B> r)",
                GhostTypes.inText("logic Set<A> dlib_f<A>(Set<A> s, Relation<A,B> r)"));
    }

    @Test
    void tableRelationBecomesDRelationOfDTuple() {
        // tabela 2D (common_subsequence: best : (0..R)*(0..C) --> NAT), na forma genérica
        assertEquals("DRelation<DTuple<integer,integer>,integer>",
                GhostTypes.of("Function<Tuple<integer,integer>,integer>"));
        assertEquals("DRelation<integer,DSet<integer> >", GhostTypes.of("Relation<integer,Set<integer> >"));
    }

    @Test
    void emptyTypeIsUnsupportedWithWarning() {
        TranslationWarnings.reset();
        assertTrue(Unsupported.in(GhostTypes.of(null)));
        assertTrue(Unsupported.in(GhostTypes.of(" ")));
        assertTrue(TranslationWarnings.all().stream().anyMatch(w -> w.contains("tipo lógico vazio")));
    }
}
