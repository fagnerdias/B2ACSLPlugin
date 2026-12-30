package com.example;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.acsl.AcslParser;
import com.example.acsl.AcslStatements;
import com.example.acsl.LibManifest;
import java.util.Set;
import java.util.TreeSet;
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

    /** Um programa sem definições: só alcança os nomes que usa. */
    private static String filterLemmas(String lemmas, Set<String> allowed, Set<String> used) {
        return LemmaLibraryFilter.filterLemmas(lemmas, allowed, used, used);
    }

    @Test
    void keepsLemmasOfBareAndWrappedBlocksWhoseLibrarySymbolsAreAllowed() {
        String out = filterLemmas(
                LEMMAS, Set.of("inclusion", "set_union", "belongs", "singleton"), Set.of());
        assertTrue(out.contains("axiomatic bare_lemmas"), out);
        assertTrue(out.contains("inclusion_union_l"), out);
        assertTrue(out.contains("axiomatic wrapped_lemmas"), out);
        assertTrue(out.contains("inclusion_union_singleton"), out);
    }

    @Test
    void dropsLemmaWithACallOrBareConstantThatIsNotAllowed() {
        String out = filterLemmas(
                LEMMAS, Set.of("inclusion", "set_union", "belongs", "singleton"), Set.of());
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
        String out = filterLemmas(lemmas, Set.of("inclusion"), Set.of("inclusion"));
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
        String out = filterLemmas(
                lemmas, Set.of("belongs", "relation_ran", "array_to_function_int", "function_apply"), Set.of());
        assertFalse(out.contains("ran_array_charac"), out);
        assertTrue(out.contains("apply_at"), out);
    }

    @Test
    void keepsPlainLemmasAndLeavesOutCheckLemmas() {
        String lemmas = """
                axiomatic l {
                    lemma proved: \\forall Set<integer> s; inclusion(s, s);
                    admit lemma admitted: \\forall Set<integer> s; inclusion(s, s);
                    check lemma only_checked: \\forall Set<integer> s; inclusion(s, s);
                    lemma other_symbol: \\forall Set<integer> s; card(s) >= 0;
                }
                """;
        String out = filterLemmas(lemmas, Set.of("inclusion"), Set.of("inclusion"));
        assertTrue(out.contains("    lemma proved:"), out);
        assertTrue(out.contains("admit lemma admitted:"), out);
        assertFalse(out.contains("only_checked"), out);
        assertFalse(out.contains("other_symbol"), out);
    }

    @Test
    void proofStepsStayInTheLibrary() {
        String lemmas = """
                axiomatic l_proof_steps { lemma step: \\forall Set<integer> s; inclusion(s, s); }
                axiomatic l { lemma result: \\forall Set<integer> s; inclusion(s, s); }
                """;
        String out = filterLemmas(lemmas, Set.of("inclusion"), Set.of("inclusion"));
        assertTrue(out.contains("lemma result:"), out);
        assertFalse(out.contains("step:"), out);
        assertTrue(LemmaLibraryCheck.provableLemmas(lemmas).stream().anyMatch(l -> l.name().equals("step")));
    }

    @Test
    void plainLemmasOfABlockEnterOnlyWhenTheProgramUsesOneOfThem() {
        String lemmas = """
                axiomatic max {
                    lemma nonempty: \\forall Set<integer> s, integer x; belongs(x, s) ==> !equals(s, empty(s));
                    lemma unique: \\forall Set<integer> s, integer x; belongs(x, s) ==> x <= set_max(s);
                    admit lemma admitted: \\forall Set<integer> s; set_max(s) == set_max(s);
                }
                """;
        Set<String> declared = Set.of("belongs", "equals", "empty", "set_max");
        String used = filterLemmas(lemmas, declared, Set.of("belongs", "set_max"));
        assertTrue(used.contains("lemma nonempty:"), used);
        assertTrue(used.contains("lemma unique:"), used);
        String unused = filterLemmas(lemmas, declared, Set.of("belongs", "equals"));
        assertFalse(unused.contains("lemma nonempty:"), unused);
        assertFalse(unused.contains("lemma unique:"), unused);
        assertTrue(unused.contains("admit lemma admitted:"), unused);
    }

    @Test
    void programNamesComeFromTheAnnotationsOutsideAxiomatics() {
        Set<String> names = LemmaLibraryFilter.programAnnotationNames("""
                /*@ axiomatic lib { predicate p(integer x) = in_library(x); }
                    axiomatic other { axiom a: also_library(0); } */
                /*@ requires in_contract(n); // in_comment
                 */
                void f(int n) {
                    in_code(n);
                    //@ assert in_assert(n);
                }
                """);
        assertTrue(names.containsAll(Set.of("in_contract", "in_assert")), names.toString());
        for (String n : Set.of("in_library", "also_library", "in_code", "in_comment")) {
            assertFalse(names.contains(n), names.toString());
        }
    }

    /** O merged code de uma máquina cujo invariante esconde o array na definição de {@code vet}. */
    private static final String HIDDEN_ARRAY = """
            /*@ axiomatic lib { logic integer lib_fn(integer x) = in_library(x); } */
            /*@
            axiomatic Buffer_i_variables {
              logic Function_integer_integer  vet{L}=
                \\at(array_to_function_int(&(Buffer__vet[0]), (CAP - 0) + 1),L); // in_comment
              logic integer tam{L}= Buffer__tam;
              logic integer loop_a(integer x) = loop_b(x);
              logic integer loop_b(integer y) = loop_a(y);
              logic integer not_used = array_to_function_bool(p, 1);
            }
             */
            /*@ predicate Buffer_i_invariant_1{L}=
                  \\at(is_total_function(vet, interval_set(0, lib_fn(loop_a(CAP))), NAT),L);
             */
            /*@ ensures Buffer_i_invariant_1; */
            void f(void) {}
            """;
    private static final Set<String> HIDDEN_ARRAY_LIBRARY = Set.of(
            "lib_fn", "in_library", "is_total_function", "interval_set", "equals", "empty", "NAT",
            "array_to_function_int", "array_to_function_bool");

    private static Set<String> reachedInHiddenArray() {
        return LemmaLibraryFilter.namesReachedByDefinitions(
                HIDDEN_ARRAY, LemmaLibraryFilter.programAnnotationNames(HIDDEN_ARRAY), HIDDEN_ARRAY_LIBRARY);
    }

    @Test
    void reachedNamesFollowTheProgramDefinitionsOnly() {
        Set<String> reached = reachedInHiddenArray();
        assertTrue(reached.containsAll(Set.of("vet", "array_to_function_int", "Buffer__vet", "loop_b")), reached.toString());
        for (String n : Set.of("in_library", "array_to_function_bool", "Buffer__tam", "in_comment", "x", "y")) {
            assertFalse(reached.contains(n), n + " " + reached);
        }
    }

    /** O frame do array entra pela definição de {@code vet}; os outros lemas não seguem as definições. */
    @Test
    void onlyLemmasOverTwoStatesFollowTheProgramDefinitions() throws Exception {
        String library = LemmaLibraryFilter.readAcslLibLemmasText().orElseThrow() + """
                axiomatic one_state { lemma one_state{L}: \\forall int *a, integer n;
                    is_total_function(array_to_function_int(a, n), interval_set(0, n), NAT); }
                """;
        String out = LemmaLibraryFilter.filterLemmas(
                library, HIDDEN_ARRAY_LIBRARY, LemmaLibraryFilter.programAnnotationNames(HIDDEN_ARRAY), reachedInHiddenArray());
        assertTrue(out.contains(" lemma array_to_function_frame_eq{L1, L2}:"), out);
        assertFalse(out.contains("array_to_function_frame_eq_bool"), out);
        assertFalse(out.contains("one_state"), out);
    }

    /** Os lemas da biblioteca de que {@code max_array} precisa. */
    @Test
    void libraryLemmasOfMaximumAndArrayRangeReachTheMergedCode() throws Exception {
        String out = filterLemmas(
                LemmaLibraryFilter.readAcslLibLemmasText().orElseThrow(),
                Set.of("belongs", "equals", "empty", "set_max", "relation_ran", "array_to_function_int"),
                Set.of("belongs", "set_max", "relation_ran", "array_to_function_int"));
        assertTrue(out.contains("lemma nonempty_of_member:"), out);
        assertTrue(out.contains("lemma max_unique:"), out);
        assertTrue(out.contains("lemma ran_array_charac{L}:"), out);
    }

    /** O frame com {@code ==} de um array entra só para a função de leitura que o programa usa. */
    @Test
    void frameEqualityLemmaEntersOnlyForTheArrayFunctionInUse() throws Exception {
        String library = LemmaLibraryFilter.readAcslLibLemmasText().orElseThrow();
        java.util.Map<String, String> lemmaOf = java.util.Map.of(
                "array_to_function_int", "array_to_function_frame_eq",
                "array_to_function_bool", "array_to_function_frame_eq_bool",
                "array2d_to_relation_int", "array2d_to_relation_frame_eq_int",
                "array2d_to_relation_bool", "array2d_to_relation_frame_eq_bool");
        for (String used : lemmaOf.keySet()) {
            String out = filterLemmas(library, lemmaOf.keySet(), Set.of(used));
            for (String fn : lemmaOf.keySet()) {
                assertEquals(fn.equals(used), out.contains(" lemma " + lemmaOf.get(fn) + "{L1, L2}:"), used + "\n" + out);
            }
            assertFalse(out.contains("admit lemma " + lemmaOf.get(used) + "{"), out);
        }
    }

    /**
     * Um lema com um nome que a biblioteca não declara nunca entra, sem aviso (foi o caso de {@code
     * ran_array_charac}, com o antigo {@code ran}). {@code lambda_func01} é a função que o gerador cria
     * para um lambda, não um símbolo da biblioteca.
     */
    @Test
    void everyLibraryLemmaUsesOnlyDeclaredNames() throws Exception {
        String text = LemmaLibraryFilter.unwrapAnnotations(LemmaLibraryFilter.readAcslLibLemmasText().orElseThrow());
        Set<String> declared = LibManifest.load().symbolNames();
        Set<String> unknown = new TreeSet<>();
        AcslStatements.walk(text, new AcslStatements.Visitor() {
            @Override
            public void text(int from, int to) {}

            @Override
            public void axiomaticOpen(String name, int from, int bodyFrom) {}

            @Override
            public void axiomaticClose(int at) {}

            @Override
            public void label(int from, int to) {}

            @Override
            public void statement(int from, int to, boolean inAxiomatic) {
                String t = text.substring(from, to).replaceAll("//[^\n]*", " ").strip();
                t = t.substring(0, t.length() - 1);
                AcslParser.Proposition p = AcslParser.proposition(t);
                Set<String> used = AcslParser.parse(t.substring(p.bodyOffset())).freeTermNames();
                used.removeAll(p.labels());
                used.removeAll(declared);
                used.remove("Here");
                for (String n : used) unknown.add(p.name() + ": " + n);
            }
        });
        assertEquals(Set.of("lambda_func01_ext: lambda_func01", "lambda_func01_nth_direct: lambda_func01"), unknown);
    }
}
