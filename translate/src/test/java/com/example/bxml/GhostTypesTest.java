package com.example.bxml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * {@link GhostTypes}: o tipo do universo ghost isolado a partir do tipo real, num só lugar — D-tipos
 * em toda profundidade, alias de relação pelo par que o gerou, sem tipo por omissão.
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
    void registeredRelationAliasExpandsByItsPair() {
        TupleCodomainTypeRegistry.registerPair("Relation_ghost_types_test", "integer", "Tuple<integer,integer>");
        assertEquals("DRelation<integer, DTuple<integer, integer> >", GhostTypes.of("Relation_ghost_types_test"));
    }

    @Test
    void unknownAliasOrEmptyTypeIsUnsupportedWithWarning() {
        TranslationWarnings.reset();
        assertTrue(Unsupported.in(GhostTypes.of("Function_never_registered")));
        assertTrue(Unsupported.in(GhostTypes.of(null)));
        assertTrue(TranslationWarnings.all().stream().anyMatch(w -> w.contains("Function_never_registered")));
    }
}
