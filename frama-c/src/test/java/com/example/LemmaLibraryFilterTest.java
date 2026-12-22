package com.example;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import org.junit.jupiter.api.Test;

class LemmaLibraryFilterTest {

    private static final String LEMMAS = """
            axiomatic bare_lemmas {
                admit lemma inclusion_union_l<A>:
                    \\forall Set<A> s, t; inclusion(s, set_union(s, t));

                admit lemma inclusion_in_BOOL:
                    \\forall Set<boolean> s; inclusion(s, BOOL);
            }

             /*@
            axiomatic wrapped_lemmas {
                admit lemma inclusion_union_singleton<A>:
                  \\forall Set<A> s, t, A x;
                    inclusion(s, t) && belongs(x, t) ==>
                    inclusion(set_union(s, singleton(x)), t);

                admit lemma card_of_union<A>:
                  \\forall Set<A> s, t; card(set_union(s, t)) <= card(s) + card(t);
            }
             */
            """;

    @Test
    void keepsLemmasOfBareAndWrappedBlocksWhoseLibrarySymbolsAreAllowed() {
        String out = LemmaLibraryFilter.filterLemmasByAllowedLibSymbols(
                LEMMAS, Set.of("inclusion", "set_union", "belongs", "singleton"));
        assertTrue(out.contains("axiomatic bare_lemmas"), out);
        assertTrue(out.contains("inclusion_union_l"), out);
        assertTrue(out.contains("axiomatic wrapped_lemmas"), out);
        assertTrue(out.contains("inclusion_union_singleton"), out);
    }

    @Test
    void dropsLemmaWithACallOrBareConstantThatIsNotAllowed() {
        String out = LemmaLibraryFilter.filterLemmasByAllowedLibSymbols(
                LEMMAS, Set.of("inclusion", "set_union", "belongs", "singleton"));
        assertFalse(out.contains("inclusion_in_BOOL"), out);
        assertFalse(out.contains("card_of_union"), out);
    }

    @Test
    void boundVariableWithTheNameOfALibrarySymbolIsNotAUse() {
        String lemmas = """
                axiomatic l {
                    admit lemma first_is_bound:
                        \\forall Set<integer> first; inclusion(first, first);
                }
                """;
        String out = LemmaLibraryFilter.filterLemmasByAllowedLibSymbols(lemmas, Set.of("inclusion"));
        assertTrue(out.contains("first_is_bound"), out);
    }

    @Test
    void nameThatNoIncludedFileDeclaresDropsTheLemmaAndLabelsAreNotNames() {
        String lemmas = """
                axiomatic ran_array {
                    admit lemma ran_array_charac{L}:
                        \\forall int *a, integer n, integer y;
                          n >= 0 ==>
                          (belongs(y, ran(array_to_function_int(a, n))) <==>
                           (\\exists integer k; 0 <= k < n && \\at(*(a+k), L) == y));

                    admit lemma apply_at{L}:
                        \\forall int *a, integer n, integer k;
                          0 <= k < n ==> function_apply(array_to_function_int(a, n), k) == \\at(*(a+k), L);
                }
                """;
        String out = LemmaLibraryFilter.filterLemmasByAllowedLibSymbols(
                lemmas, Set.of("belongs", "relation_ran", "array_to_function_int", "function_apply"));
        assertFalse(out.contains("ran_array_charac"), out);
        assertTrue(out.contains("apply_at"), out);
    }
}
