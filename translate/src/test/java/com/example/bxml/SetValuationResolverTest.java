package com.example.bxml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Element;

/**
 * {@link SetValuationResolver}: o intervalo de um conjunto vem da cadeia do dono (VALUES na
 * implementação, PROPERTIES nas duas orientações, transitivo), de máquinas importadas/vistas, ou do
 * número de valores de um enumerado; sem valoração, AVISO e vazio (nunca tamanho 1).
 */
class SetValuationResolverTest {

    @TempDir Path dir;

    private static final String NS = "xmlns='https://www.atelierb.eu/Formats/bxml'";

    private void machine(String name, String type, String body) throws Exception {
        Files.writeString(dir.resolve(name + ".bxml"),
                "<Machine " + NS + " name='" + name + "' type='" + type + "'>" + body + "</Machine>",
                StandardCharsets.UTF_8);
    }

    private static String sets(String... names) {
        StringBuilder sb = new StringBuilder("<Sets>");
        for (String n : names) sb.append("<Set><Id value='").append(n).append("'/></Set>");
        return sb.append("</Sets>").toString();
    }

    private static String interval(String lo, String hi) {
        return "<Binary_Exp op='..'><Integer_Literal value='" + lo + "'/><Integer_Literal value='" + hi + "'/></Binary_Exp>";
    }

    private Element el(String name) throws Exception {
        return BxmlDocumentLoader.parseMachineElement(dir.resolve(name + ".bxml"));
    }

    private Optional<SetValuationResolver.Interval> of(String set, String using) throws Exception {
        Element m = el(using);
        return SetValuationResolver.ofSet(set, m, BxmlTranslateContext.forMachine(m), dir);
    }

    /** P05: VAGA diferido na raiz, valorado na implementação (antes: tamanho 1). */
    @Test
    void deferredSetValuedInTheImplementationOfTheRoot() throws Exception {
        machine("Vagas", "abstraction", sets("VAGA"));
        machine("Vagas_r1", "refinement", "<Abstraction>Vagas</Abstraction>");
        machine("Vagas_i", "implementation", "<Abstraction>Vagas_r1</Abstraction>"
                + "<Values><Valuation ident='VAGA'>" + interval("0", "19") + "</Valuation></Values>");
        assertEquals(Optional.of(new SetValuationResolver.Interval("0", "19")), of("VAGA", "Vagas_r1"));
        assertEquals("(19 - (0) + 1)", of("VAGA", "Vagas").orElseThrow().cardinality());
    }

    /** Conjunto de uma máquina importada, valorado na implementação dela. */
    @Test
    void setOfAnImportedMachine() throws Exception {
        machine("Goods", "abstraction", sets("GOODS"));
        machine("Goods_i", "implementation", "<Abstraction>Goods</Abstraction>"
                + "<Values><Valuation ident='GOODS'>" + interval("1", "8") + "</Valuation></Values>");
        machine("Shop", "abstraction", "");
        machine("Shop_i", "implementation", "<Abstraction>Shop</Abstraction>"
                + "<Imports><Referenced_Machine><Name>Goods</Name></Referenced_Machine></Imports>");
        assertEquals("1 .. 8", of("GOODS", "Shop_i").orElseThrow().range());
    }

    /** S = T e T = 0..9 em PROPERTIES; também 0..9 = T. */
    @Test
    void propertiesChainBothOrientations() throws Exception {
        machine("C", "abstraction", "<Concrete_Constants><Id value='T'/><Id value='U'/></Concrete_Constants>"
                + sets("S")
                + "<Properties><Nary_Pred op='&amp;'>"
                + "<Exp_Comparison op='='><Id value='S'/><Id value='T'/></Exp_Comparison>"
                + "<Exp_Comparison op='='>" + interval("0", "9") + "<Id value='T'/></Exp_Comparison>"
                + "</Nary_Pred></Properties>");
        assertEquals(Optional.of(new SetValuationResolver.Interval("0", "9")), of("S", "C"));
    }

    /** Enumerado com 3 valores: 0 .. 2. */
    @Test
    void enumeratedSetIsZeroToNMinusOne() throws Exception {
        machine("E", "abstraction", "<Sets><Set><Id value='COR'/><Enumerated_Values>"
                + "<Id value='R'/><Id value='G'/><Id value='B'/></Enumerated_Values></Set></Sets>");
        machine("E_r1", "refinement", "<Abstraction>E</Abstraction>");
        assertEquals("0 .. 2", of("COR", "E_r1").orElseThrow().range());
    }

    /** Diferido sem valoração: vazio e AVISO. */
    @Test
    void unvaluedSetGivesWarningAndNothing() throws Exception {
        machine("D", "abstraction", sets("X"));
        TranslationWarnings.reset();
        assertTrue(of("X", "D").isEmpty());
        assertTrue(TranslationWarnings.all().stream().anyMatch(w -> w.contains("conjunto X")), TranslationWarnings.all().toString());
    }
}
