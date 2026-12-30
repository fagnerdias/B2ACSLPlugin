package com.example;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class LemmaLibraryCheckTest {

    private static final String LIBRARY = """
            axiomatic bare {
                admit lemma admitted: \\forall integer x; x == x;
                lemma first: // comment
                  \\forall integer x; x <= x;
            }
            /*@ axiomatic wrapped {
                lemma second{L}: \\forall int *a; \\at(*a, L) == \\at(*a, L);
            } */
            """;

    @Test
    void onlyThePlainLemmasAreProvedAndTheSeedHasOnePredicatePerLemma() {
        List<LemmaLibraryCheck.Lemma> lemmas = LemmaLibraryCheck.provableLemmas(LIBRARY);
        assertEquals(List.of("first", "second"), lemmas.stream().map(LemmaLibraryCheck.Lemma::name).toList());
        assertEquals(List.of("bare", "wrapped"), lemmas.stream().map(LemmaLibraryCheck.Lemma::axiomatic).toList());
        String seed = LemmaLibraryCheck.seedSpec(lemmas);
        assertTrue(seed.contains("predicate seed_first =\n    \\forall integer x; x <= x;"), seed);
        assertTrue(seed.contains("predicate seed_second{L} ="), seed);
        assertFalse(seed.contains("admitted"), seed);
    }

    @Test
    void genericLemmaIsRejectedInsteadOfBeingLeftUnproved() {
        assertThrows(IllegalArgumentException.class, () -> LemmaLibraryCheck.provableLemmas(
                "axiomatic g { lemma refl<A>: \\forall Set<A> s; equals(s, s); }"));
    }

    @Test
    void successNeedsOneProvedGoalPerLemma() {
        assertTrue(LemmaLibraryCheck.allProved("[wp] Proved goals:   15 / 15", 15));
        assertFalse(LemmaLibraryCheck.allProved("[wp] Proved goals:   14 / 15", 15));
        assertFalse(LemmaLibraryCheck.allProved("[wp] Proved goals:   14 / 14", 15));
        assertFalse(LemmaLibraryCheck.allProved("[wp] No goal generated", 15));
    }
}
