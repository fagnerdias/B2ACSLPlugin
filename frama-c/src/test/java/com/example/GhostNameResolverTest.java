package com.example;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * {@link GhostNameResolver} / {@link GhostSpecText}: a inversa fixa das regras de nomes do ghost
 * ({@code dummy_} + nome real do projeto, {@code dlib_} + nome da biblioteca), sem candidatos.
 */
class GhostNameResolverTest {

    private final GhostNameResolver names = GhostNameResolver.standard();

    @Test
    void setIsTheLogicSetNotTheCEnumTypedef() {
        assertEquals("Histograma_COR", names.realName("dummy_Histograma_COR"));
    }

    @Test
    void everyGhostSymbolIsItsRealNameWithThePrefix() {
        assertEquals("M__ss", names.realName("dummy_M__ss"));
        assertEquals("Enum__jan", names.realName("dummy_Enum__jan"));
        assertEquals("mes", names.realName("dummy_mes"));
        assertEquals("CntA_cnt", names.realName("dummy_CntA_cnt"));
        assertEquals("M__set_comprehension_1", names.realName("dummy_M__set_comprehension_1"));
        assertEquals("belongs", names.realName("dlib_belongs"));
        assertEquals("NAT", names.realName("dlib_NAT"));
        assertEquals("first", names.realName("dummy_first"));
        assertEquals("semPrefixo", names.realName("semPrefixo"));
    }

    @Test
    void toRealRenamesWholeWordsAndGhostTypes() {
        assertEquals(
                "belongs(cc, Histograma_COR) && belongs(dd, Histograma_CORx) && Set<integer>",
                GhostSpecText.toReal(
                        "dlib_belongs(cc, dummy_Histograma_COR) && dlib_belongs(dd, dummy_Histograma_CORx)"
                                + " && DSet<integer>",
                        names));
    }
}
