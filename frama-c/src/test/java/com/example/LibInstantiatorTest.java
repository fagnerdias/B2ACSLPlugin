package com.example;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class LibInstantiatorTest {

    private static final String TYPES = """
            /*@
            axiomatic new_types {
              type Set<A>;
              type Tuple<A, B>;
              type Relation<A, B> = Set<Tuple<A, B> > ;
            }
             */
            /*@
            axiomatic set_belongs {
              predicate belongs<A>(A xx, Set<A>  ss) ;
            }
             */
            /*@
            axiomatic tuple_couple {
              logic Tuple<A, B> couple<A, B>(A x, B y) ;
            }
             */
            """;

    private static int count(String text, String regex) {
        Matcher m = Pattern.compile(regex).matcher(text);
        int n = 0;
        while (m.find()) n++;
        return n;
    }

    @Test
    void directProductWithDifferentTypesInstantiatesDeclarationAxiomAndCallees() {
        String text = TYPES + """
                /*@
                axiomatic Relation_direct_product {
                  logic Relation<A, Tuple<B, C> > direct_product<A, B, C>(Relation<A, B> r1, Relation<A, C> r2) ;
                }
                 */
                /*@
                axiomatic Relation_direct_product_axioms {
                  axiom direct_product_def<A, B, C>:
                    \\forall Relation<A, B> r1, Relation<A, C> r2, A x, B y, C z;
                      belongs(couple(x, couple(y, z)), direct_product(r1, r2)) <==>
                      belongs(couple(x, y), r1) && belongs(couple(x, z), r2);
                }
                 */
                /*@
                axiomatic M_constants {
                  logic Relation<integer, integer> f;
                  logic Relation<integer, Set<integer> > g;
                }
                 */
                /*@ predicate M_inv = direct_product(f, g) == direct_product(f, g);
                 */
                """;
        LibInstantiator.Result r = LibInstantiator.instantiate(text);
        assertEquals(java.util.List.of(), r.warnings());
        String out = r.text();
        assertEquals(0, count(out, "\\w<[A-Z](, [A-Z])*>\\s*[(:]"), out); // nenhuma declaração genérica
        assertEquals(1, count(out, "logic \\S+ direct_product\\("), out);
        assertTrue(out.contains("direct_product(Relation_integer_integer r1, Relation_integer_Set_integer r2)"), out);
        assertTrue(out.contains("axiom direct_product_def:"), out);
        // belongs/couple das três tuplas que o axioma menciona
        assertEquals(3, count(out, "predicate belongs\\("), out);
        assertTrue(out.contains("predicate belongs(Tuple<integer, Tuple<integer, Set<integer> > > xx"), out);
        assertTrue(out.contains("type Relation_integer_integer = Set<Tuple<integer, integer> > ;"), out);
        assertFalse(out.contains("type Relation<A, B>"), out);
    }

    /** {@code set_extensionality} da biblioteca: uma instância por {@code Set<...>} usado, depois de {@code equals}. */
    @Test
    void setExtensionalityIsInstantiatedForEachSetTypeAfterEquals() throws Exception {
        String axioms = new String(LibInstantiatorTest.class
                .getResourceAsStream(B2AcslLibraryPaths.classpathResource("set_axioms/equals_axioms.acsl"))
                .readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        Matcher m = Pattern.compile("axiom set_extensionality<A>:[^;]*;[^;]*;").matcher(axioms);
        assertTrue(m.find(), axioms);
        String text = TYPES + """
                /*@
                axiomatic set_equals {
                  predicate equals<A>(Set<A> ss, Set<A> tt) = \\forall A x; belongs(x,ss) <==> belongs(x,tt);
                }
                 */
                """ + "/*@\naxiomatic set_equals_axioms {\n  " + m.group() + "\n}\n */\n" + """
                /*@
                axiomatic M_constants {
                  logic Set<integer> s;
                  logic Relation<integer, boolean> f;
                }
                 */
                /*@ predicate M_inv = equals(s, s) && equals(f, f);
                 */
                """;
        LibInstantiator.Result r = LibInstantiator.instantiate(text);
        assertEquals(java.util.List.of(), r.warnings());
        String out = r.text();
        assertEquals(2, count(out, "axiom set_extensionality\\w*:"), out);
        assertEquals(2, count(out, "equals\\(s, t\\) ==> s == t;"), out);
        assertTrue(out.indexOf("axiom set_extensionality") > out.lastIndexOf("predicate equals("), out);
    }

    @Test
    void nestedProductKeepsTheTreeOfTheType() {
        String text = TYPES + """
                /*@
                axiomatic M_constants {
                  logic Set<integer> s;
                  logic Set<Tuple<Tuple<integer, Set<integer> >, integer> > h;
                }
                 */
                /*@ predicate M_inv = belongs(couple(couple(1, s), 2), h);
                 */
                """;
        LibInstantiator.Result r = LibInstantiator.instantiate(text);
        String out = r.text();
        assertTrue(out.contains("predicate belongs(Tuple<Tuple<integer, Set<integer> >, integer> xx"), out);
        assertTrue(out.contains("logic Tuple<Tuple<integer, Set<integer> >, integer> couple(Tuple<integer, Set<integer> > x, integer y)"), out);
        assertTrue(out.contains("logic Tuple<integer, Set<integer> > couple(integer x, Set<integer> y)"), out);
        assertEquals(1, count(out, "predicate belongs\\("), out);
    }

    @Test
    void closureAxiomPullsTheDefinitionOfItsCallees() {
        String text = TYPES + """
                /*@
                axiomatic set_inclusion {
                  predicate inclusion<A>(Set<A>  ss, Set<A>  tt) =
                    \\forall A xx; belongs(xx, ss) ==> belongs(xx, tt);
                }
                 */
                /*@
                axiomatic relation_closure {
                  logic Relation<A, A> closure<A>(Relation<A, A> r) ;
                }
                 */
                /*@
                axiomatic relation_closure_axioms {
                  axiom closure_def<A>:
                    \\forall Relation<A, A> r; inclusion(r, closure(r));
                }
                 */
                /*@
                axiomatic M_constants {
                  logic Relation<integer, integer> r0;
                }
                 */
                /*@ predicate M_inv = closure(r0) == r0;
                 */
                """;
        String out = LibInstantiator.instantiate(text).text();
        assertTrue(out.contains("closure(Relation_integer_integer r)"), out);
        assertTrue(out.contains("axiom closure_def:"), out);
        // o axioma pede inclusion<Tuple<integer, integer>>, cujo corpo pede belongs da tupla
        assertTrue(out.contains("predicate inclusion(Set<Tuple<integer, integer> >  ss"), out);
        assertTrue(out.contains("predicate belongs(Tuple<integer, integer> xx"), out);
    }

    @Test
    void axiomTriggeredByAnInstanceThatAnotherAxiomCreated() {
        String text = TYPES + """
                /*@
                axiomatic sequence_is_seq_of {
                  predicate is_seq_of<A>(\\list<A>  l, Set<A>  s) ;
                }
                 */
                /*@
                axiomatic sequence_seq {
                  logic Set<\\list<A> > seq<A>(Set<A>  d) ;
                }
                 */
                /*@
                axiomatic sequence_seq_axioms {
                  axiom seq_def<A>:
                    \\forall Set<A>  d, \\list<A>  l; belongs(l, seq(d)) <==> is_seq_of(l, d);
                }
                 */
                /*@
                axiomatic sequence_is_seq_of_axioms {
                  axiom is_seq_of_nil<A>:
                    \\forall Set<A>  s, \\list<A>  l; l == [| |] ==> is_seq_of(l, s);
                }
                 */
                /*@
                axiomatic M_constants {
                  logic Set<integer> INT;
                  logic \\list<integer> pilha;
                }
                 */
                /*@ predicate M_inv = belongs(pilha, seq(INT));
                 */
                """;
        String out = LibInstantiator.instantiate(text).text();
        assertTrue(out.contains("predicate is_seq_of(\\list<integer>  l, Set<integer>  s)"), out);
        assertTrue(out.contains("axiom is_seq_of_nil:"), out);
    }

    @Test
    void admittedLemmaEntersOnlyWithInstancesThatExist() {
        String text = TYPES + """
                /*@
                axiomatic set_card {
                  logic integer card<A>(Set<A>  ss) ;
                }
                 */
                /*@
                axiomatic M_constants {
                  logic Set<integer> S;
                }
                 */
                /*@ predicate M_inv = belongs(1, S);
                 */
                /*@
                axiomatic lemmas {
                  admit lemma belongs_self<A>: \\forall A x, Set<A> s; belongs(x, s) ==> belongs(x, s);
                  admit lemma card_nonneg<A>: \\forall Set<A> s; card(s) >= 0;
                }
                 */
                """;
        String out = LibInstantiator.instantiate(text).text();
        assertTrue(out.contains("admit lemma belongs_self:"), out);
        assertFalse(out.contains("card_nonneg"), out);
        assertFalse(out.contains("card("), out);
    }

    @Test
    void listConcatenationIsAList() {
        String text = TYPES + """
                /*@
                axiomatic sequence_front {
                  logic \\list<A> front<A>(\\list<A> l) ;
                }
                 */
                /*@
                axiomatic M_constants {
                  logic \\list<integer> l0;
                }
                 */
                /*@ predicate M_inv = front([| 1 |] ^ l0) == l0;
                 */
                """;
        LibInstantiator.Result r = LibInstantiator.instantiate(text);
        assertEquals(java.util.List.of(), r.warnings());
        assertTrue(r.text().contains("logic \\list<integer> front(\\list<integer> l)"), r.text());
    }

    @Test
    void cNamesAreTypedByTheirFunctionAndPointerArithmetic() {
        String text = TYPES + """
                /*@
                axiomatic M_constants {
                  logic Set<integer> S;
                }
                 */
                /*@ requires belongs(couple(x, *(a + 1)), \\empty_rel);
                    ensures belongs(\\result, S); */
                int32_t f(int32_t x, int32_t *a);
                """;
        LibInstantiator.Result r = LibInstantiator.instantiate(text.replace("\\empty_rel", "R"));
        String out = r.text();
        assertTrue(out.contains("predicate belongs(integer xx"), out);
        assertTrue(out.contains("logic Tuple<integer, integer> couple(integer x, integer y)"), out);
    }

    @Test
    void axiomOverConsIsInstantiatedForTheListType() {
        String text = TYPES + """
                /*@
                axiomatic sequence_ran {
                  logic Set<A> sequence_ran<A>(\\list<A> l) ;
                }
                 */
                /*@
                axiomatic sequence_ran_axioms {
                  axiom ran_cons<A>:
                    \\forall A h, \\list<A> t; belongs(h, sequence_ran(\\Cons(h, t)));
                }
                 */
                /*@
                axiomatic M_constants {
                  logic \\list<integer> l0;
                }
                 */
                /*@ predicate M_inv = belongs(1, sequence_ran(l0));
                 */
                """;
        LibInstantiator.Result r = LibInstantiator.instantiate(text);
        assertEquals(java.util.List.of(), r.warnings());
        assertTrue(r.text().contains("\\forall integer h, \\list<integer> t; belongs(h, sequence_ran(\\Cons(h, t)))"),
                r.text());
    }
}
