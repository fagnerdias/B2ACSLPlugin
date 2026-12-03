package com.example.bxml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Element;

/**
 * {@link BxmlComponentGraph}: {@code EXTENDS} e {@code INCLUDES} instanciam como {@code IMPORTS}
 * (ordem do {@code -acsl-import}, P30 {@code Relogio} antes de {@code Loja}), {@code USES} é
 * leitura como {@code SEES}, e as operações promovidas são {@code PROMOTES} ∪ as operações das
 * máquinas estendidas, decididas pela implementação.
 */
class BxmlComponentGraphTest {

    @TempDir Path dir;

    private static String refs(String clause, String... names) {
        StringBuilder sb = new StringBuilder("<" + clause + ">");
        for (String n : names) {
            sb.append("<Referenced_Machine><Name>").append(n).append("</Name></Referenced_Machine>");
        }
        return sb.append("</").append(clause).append(">").toString();
    }

    private static String ops(String... names) {
        StringBuilder sb = new StringBuilder("<Operations>");
        for (String n : names) {
            sb.append("<Operation name='").append(n).append("'/>");
        }
        return sb.append("</Operations>").toString();
    }

    private void machine(String name, String type, String body) throws Exception {
        Files.writeString(
                dir.resolve(name + ".bxml"),
                "<Machine xmlns='https://www.atelierb.eu/Formats/bxml' name='" + name + "' type='" + type + "'>"
                        + body + "</Machine>",
                StandardCharsets.UTF_8);
    }

    /** P30: {@code Loja_i IMPORTS Estoque EXTENDS Relogio PROMOTES quantidade}. */
    private void p30() throws Exception {
        machine("Relogio", "abstraction", ops("avancar", "hora_atual"));
        machine("Estoque", "abstraction", ops("quantidade", "acrescentar"));
        machine("Loja", "abstraction", ops("avancar", "hora_atual", "quantidade", "repor"));
        machine("Loja_r1", "refinement", "<Abstraction>Loja</Abstraction>"
                + ops("avancar", "hora_atual", "quantidade", "repor"));
        machine("Loja_i", "implementation", "<Abstraction>Loja_r1</Abstraction>"
                + refs("Extends", "Relogio") + refs("Imports", "Estoque")
                + "<Promotes><Promoted_Operation>quantidade</Promoted_Operation></Promotes>"
                + ops("repor"));
    }

    private Element el(String name) throws Exception {
        return BxmlDocumentLoader.parseMachineElement(dir.resolve(name + ".bxml"));
    }

    @Test
    void extendsInstantiatesLikeImportsAndOrdersTheImport() throws Exception {
        p30();
        BxmlComponentGraph g = BxmlComponentGraph.fromBxmlDirectory(dir);
        assertEquals("Loja", g.rootOf("Loja_i"));
        assertEquals(List.of("Estoque", "Relogio"), g.importsGraph().importedBy("Loja"));
        assertTrue(g.importsGraph().importedOnlyMachineNames().containsAll(Set.of("Estoque", "Relogio")));
        List<String> deps = BxmlSetsTranslator.transitiveDependencyMachineNames("Loja", g.seesGraph(), g.importsGraph());
        assertTrue(deps.contains("Relogio") && deps.contains("Estoque"), deps.toString());
    }

    @Test
    void promotedOperationsArePromotesAndEveryOperationOfAnExtendedMachine() throws Exception {
        p30();
        Set<String> promoted = BxmlComponentGraph.promotedOperationNames(
                List.of(el("Loja_r1"), el("Loja_i")), dir);
        assertEquals(Set.of("quantidade", "avancar", "hora_atual"), promoted);
    }

    @Test
    void extendedMachineOffersItsOwnPromotionsAndExtensions() throws Exception {
        machine("Base", "abstraction", ops("bset"));
        machine("Mid", "abstraction", refs("Extends", "Base") + ops("pick"));
        machine("Top", "abstraction", ops("pick", "bset", "own"));
        machine("Top_i", "implementation", "<Abstraction>Top</Abstraction>" + refs("Extends", "Mid") + ops("own"));
        assertEquals(Set.of("pick", "bset"),
                BxmlComponentGraph.promotedOperationNames(List.of(el("Top_i")), dir));
    }

    @Test
    void onlyTheImplementationDecidesWhenThereIsOne() throws Exception {
        machine("Base", "abstraction", ops("bset"));
        machine("Top", "abstraction", refs("Extends", "Base") + ops("pick"));
        machine("Top_r", "refinement", "<Abstraction>Top</Abstraction>" + refs("Extends", "Base") + ops("pick"));
        machine("Top_i", "implementation", "<Abstraction>Top_r</Abstraction>" + refs("Imports", "Base") + ops("pick"));
        assertEquals(Set.of(), BxmlComponentGraph.promotedOperationNames(List.of(el("Top_r"), el("Top_i")), dir));
        // sem implementação na cadeia, a abstração/refinamento decide
        assertEquals(Set.of("bset"), BxmlComponentGraph.promotedOperationNames(List.of(el("Top_r")), dir));
    }

    @Test
    void includesInstantiatesAndUsesIsAViewingLink() throws Exception {
        machine("Tipos", "abstraction", "");
        machine("Shared", "abstraction", "");
        machine("Painel", "abstraction", refs("Includes", "Tipos") + refs("Uses", "Shared"));
        BxmlComponentGraph g = BxmlComponentGraph.fromBxmlDirectory(dir);
        assertEquals(List.of("Tipos"), g.importsGraph().importedBy("Painel"));
        assertEquals(List.of("Shared"), g.seesGraph().seenBy("Painel"));
        assertEquals(List.of("Tipos"), BxmlSetsTranslator.listImportedMachineNames(el("Painel")));
        assertEquals(List.of("Shared"), BxmlSetsTranslator.listReferencedMachineNames(el("Painel")));
    }
}
