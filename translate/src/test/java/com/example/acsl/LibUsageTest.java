package com.example.acsl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class LibUsageTest {

    private static final LibManifest LIB = LibManifest.load();

    private static Set<String> files(String text) {
        Set<String> out = new LinkedHashSet<>();
        for (String id : LibUsage.declarations(text, LIB)) out.add(LIB.decl(id).file());
        return out;
    }

    @Test
    void overloadResolvedByTypeOfTheCall() {
        // first(t), t : Tuple → o first de tupla, não o de sequência
        Set<String> tuple = files("/*@ logic integer f(Tuple<integer,integer> t) = first(t); */");
        assertTrue(tuple.contains("tuple_functions/accessors.acsl"));
        assertFalse(tuple.contains("sequence_functions/first.acsl"));
        // equals(a, b), a : Set → o equals de conjunto
        Set<String> set = files("/*@ predicate p(Set<integer> a, Set<integer> b) = equals(a, b); */");
        assertTrue(set.contains("set_functions/equals.acsl"));
        assertFalse(set.contains("tuple_functions/equals.acsl"));
    }

    @Test
    void untypedCallKeepsEveryOverloadOfItsArity() {
        // statement que não analisa: as duas sobrecargas de aridade 1
        Set<String> f = files("/*@ requires first(x) ==> ; */");
        assertTrue(f.contains("tuple_functions/accessors.acsl"));
        assertTrue(f.contains("sequence_functions/first.acsl"));
    }

    /** O {@code requires} que abre o contrato de uma função ghost é lido (e tipado) como as outras cláusulas. */
    @Test
    void firstClauseOfAGhostContractIsRead() {
        Set<String> f = files("/*@ axiomatic V { logic Set<integer> ss; } */\n/*@ ghost\n"
                + "  /@ requires equals(ss, singleton((integer)*rr));\n  @ assigns ghost_ss;\n    @/\n"
                + "  void ghost_M__op(int *rr);\n*/");
        assertTrue(f.contains("set_functions/equals.acsl"));
        assertFalse(f.contains("tuple_functions/equals.acsl"));
    }

    @Test
    void commentsAndStringsAreNotUses() {
        // o comentário de cabeçalho não engole o resto; include "…/succ.acsl" não é uso de succ
        String text = "/* gerado */\ninclude \"import/relation_functions/succ.acsl\";\n"
                + "/*@ predicate p(Set<integer> a, Set<integer> b) = equals(a, b); */ // first(x)";
        Set<String> f = files(text);
        assertTrue(f.contains("set_functions/equals.acsl"));
        assertFalse(f.contains("tuple_functions/equals.acsl"));
        assertFalse(f.contains("relation_functions/succ.acsl"));
        assertFalse(f.contains("sequence_functions/first.acsl"));
    }

    @Test
    void typeAliasesDecideByEvidenceOrStayUnknown() {
        // sinônimo declarado no texto: expandido; alias de outro arquivo gerado: desconhecido, a
        // sobrecarga fica pelo outro argumento (conjunto)
        String declared = "/*@ axiomatic T { type R_int = Set<Tuple<integer,integer> >; logic R_int ff; }\n"
                + "  requires equals(ff, ff); */";
        String alias = "/*@ axiomatic V { logic Relation_integer_Set_integer ff; }\n"
                + "  requires equals(ff, singleton(couple(0, singleton(1)))); */";
        for (String text : List.of(declared, alias)) {
            Set<String> f = files(text);
            assertTrue(f.contains("set_functions/equals.acsl"), text);
            assertFalse(f.contains("tuple_functions/equals.acsl"), text);
        }
    }

    @Test
    void bareConstantsAndBuiltinsAreTold() {
        assertTrue(files("/*@ requires belongs(x, NAT); */").contains("set_functions/variables.acsl"));
        assertTrue(files("/*@ requires belongs(couple(n, n+1), succ); */").contains("relation_functions/succ.acsl"));
        // \length é o da lista do ACSL, não o length da biblioteca; s.first é campo
        Set<String> builtin = files("/*@ requires \\length(l) > 0 && s.first == 1; */");
        assertFalse(builtin.contains("sequence_functions/length.acsl"));
        assertFalse(builtin.contains("sequence_functions/first.acsl"));
    }

    @Test
    void includeOrderIsTopologicalAndOmitsIncludedFiles() {
        Set<String> closure = new LinkedHashSet<>();
        for (String f : files("/*@ predicate p(Relation<integer,integer> r) = is_partial_function(r, NAT, NAT); */")) {
            closure.addAll(LIB.fileClosure(f));
        }
        List<String> order = LIB.includeOrder(closure);
        assertEquals("types.acsl", order.get(0));
        assertTrue(order.indexOf("set_functions/belongs.acsl") < order.indexOf("function_functions/is_partial.acsl"));
        assertTrue(order.indexOf("relation_functions/range.acsl") < order.indexOf("function_functions/is_partial.acsl"));
        assertTrue(order.stream().noneMatch(f -> f.contains("_axioms/")), order.toString());
    }

    @Test
    void cycleBetweenFilesIsAnError() {
        LibManifest m = LibManifest.scan(Map.of(
                "types.acsl", "axiomatic new_types { type Set<A>; }",
                "a.acsl", "axiomatic A { predicate a<X>(Set<X> s) = b(s); }\ninclude \"types.acsl\";",
                "b.acsl", "axiomatic B { predicate b<X>(Set<X> s) = a(s); }\ninclude \"types.acsl\";"));
        assertThrows(IllegalStateException.class,
                () -> m.includeOrder(new LinkedHashSet<>(List.of("types.acsl", "a.acsl", "b.acsl"))));
    }
}
