package com.example;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * {@link GhostNameResolver} / {@link GhostSpecText}: um só mapa ghost → real, decidido pelas
 * declarações do {@code .ci} e pelas declarações LÓGICAS do merged code.
 */
class GhostNameResolverTest {

    private static final String CI =
            "        logic DSet<integer> dummy_Histograma__COR;\n"
                    + "        logic DSet<integer> dummy_M__ss;\n"
                    + "        logic DSet<integer> dummy_P__X;\n"
                    + "        logic integer dummy_Enum__jan;\n";

    private static final String MERGED =
            "typedef enum { Histograma__AZUL } Histograma__COR;\n"
                    + "/*@ axiomatic Histograma_sets { logic Set<integer> Histograma_COR; } */\n"
                    + "/*@ axiomatic M_variables { logic Set<integer> M__ss reads dummy_ghost_M__ss;\n"
                    + "      logic boolean f(integer x) reads P_X; } */\n";

    private final GhostNameResolver names = GhostNameResolver.from(CI, MERGED);

    @Test
    void qualifiedSetBecomesTheLogicSetNotTheCEnumTypedef() {
        assertEquals("Histograma_COR", names.realName("dummy_Histograma__COR"));
    }

    @Test
    void qualifiedVariableDeclaredAsLogicKeepsItsQualifiedName() {
        assertEquals("M__ss", names.realName("dummy_M__ss"));
        assertEquals("Enum__jan", names.realName("dummy_Enum__jan"));
        assertEquals("mes", names.realName("dummy_mes"));
        assertEquals("M__set_comprehension_1", names.realName("dummy_M__set_comprehension_1"));
    }

    @Test
    void aUseInAReadsClauseIsNotADeclaration() {
        assertEquals("X", names.realName("dummy_P__X"));
    }

    @Test
    void withoutMergedCodeAQualifiedSetIsItsBareName() {
        assertEquals("COR", GhostNameResolver.from(CI, null).realName("dummy_Histograma__COR"));
    }

    @Test
    void toRealRenamesWholeWordsAndGhostTypes() {
        assertEquals(
                "belongs(cc, Histograma_COR) && belongs(dd, Histograma__CORx) && Set<integer>",
                GhostSpecText.toReal(
                        "dummy_belongs(cc, dummy_Histograma__COR) && dummy_belongs(dd, dummy_Histograma__CORx)"
                                + " && DSet<integer>",
                        names));
    }
}
