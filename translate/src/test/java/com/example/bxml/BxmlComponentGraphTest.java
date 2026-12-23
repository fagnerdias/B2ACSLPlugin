package com.example.bxml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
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

    // ---------------------------------------------------------------- E1: cadeia e operação

    /** Seats: duas implementações da mesma abstração; vale a única com {@code <folha>.c}. */
    @Test
    void leafWithGeneratedCIsSelectedAmongTwoImplementations() throws Exception {
        Path bdp = Files.createDirectories(dir.resolve("p").resolve("bdp"));
        Path cDir = Files.createDirectories(dir.resolve("p").resolve("lang").resolve("c"));
        Files.writeString(bdp.resolve("Seats.bxml"),
                "<Machine xmlns='https://www.atelierb.eu/Formats/bxml' name='Seats' type='abstraction'/>");
        Files.writeString(bdp.resolve("Seats_i.bxml"),
                "<Machine xmlns='https://www.atelierb.eu/Formats/bxml' name='Seats_i' type='implementation'>"
                        + "<Abstraction>Seats</Abstraction></Machine>");
        Files.writeString(bdp.resolve("Seats_i_2.bxml"),
                "<Machine xmlns='https://www.atelierb.eu/Formats/bxml' name='Seats_i_2' type='implementation'>"
                        + "<Abstraction>Seats</Abstraction></Machine>");
        BxmlComponentGraph g = BxmlComponentGraph.forDirectory(bdp);
        assertEquals(List.of("Seats_i", "Seats_i_2"), g.leavesOf("Seats"));
        assertThrows(IllegalStateException.class, () -> g.chainOf("Seats", cDir));
        Files.writeString(cDir.resolve("Seats_i_2.c"), "");
        assertEquals(List.of("Seats_i_2"), g.chainOf("Seats", cDir));
        assertEquals(cDir, BxmlComponentGraph.defaultCDir(bdp));
    }

    /** Ramo morto: {@code A_r2} refina {@code A_r1} mas a implementação refina {@code A_r1} também. */
    @Test
    void chainFollowsAbstractionFromTheSelectedLeafSkippingDeadBranches() throws Exception {
        machine("A", "abstraction", "");
        machine("A_r1", "refinement", "<Abstraction>A</Abstraction>");
        machine("A_r2", "refinement", "<Abstraction>A_r1</Abstraction>");
        machine("A_i", "implementation", "<Abstraction>A_r1</Abstraction>");
        Path cDir = Files.createDirectories(dir.resolve("c"));
        Files.writeString(cDir.resolve("A_i.c"), "");
        BxmlComponentGraph g = BxmlComponentGraph.forDirectory(dir);
        assertEquals(List.of("A_r1", "A_i"), g.chainOf("A", cDir));
        assertEquals("A_i", g.implementationOf("A", cDir));
    }

    /** BirthdayRegister: o {@code .c} leva o nome da implementação ({@code ContextI}), não {@code _i}. */
    @Test
    void cFileMapsToTheRootOfItsComponent() throws Exception {
        machine("Context", "abstraction", "");
        machine("ContextI", "implementation", "<Abstraction>Context</Abstraction>");
        BxmlComponentGraph g = BxmlComponentGraph.forDirectory(dir);
        assertEquals(java.util.Optional.of("Context"), g.rootOfCFile(Path.of("x/ContextI.c")));
        assertEquals(java.util.Optional.empty(), g.rootOfCFile(Path.of("x/main.c")));
    }

    /** cv_rel: {@code cv_rel_i.c} sem componente {@code cv_rel_i}: o {@code #include "cv_rel.h"} decide. */
    @Test
    void cFileWithoutComponentMapsByItsIncludedHeader() throws Exception {
        machine("cv_rel", "abstraction", "");
        java.nio.file.Path c = dir.resolve("cv_rel_i.c");
        java.nio.file.Files.writeString(c, "#include <stdint.h>\n#include \"cv_rel.h\"\nint x;\n");
        java.nio.file.Path other = dir.resolve("util.c");
        java.nio.file.Files.writeString(other, "#include \"util.h\"\n");
        BxmlComponentGraph g = BxmlComponentGraph.forDirectory(dir);
        assertEquals(java.util.Optional.of("cv_rel"), g.rootOfCFile(c));
        assertEquals(java.util.Optional.empty(), g.rootOfCFile(other));
    }

    /** Duas importadas com uma operação {@code reset} cada: a chamada resolve para a primeira, com WARNING. */
    @Test
    void callResolvesLocalFirstThenInstantiatedWithWarningOnAmbiguity() throws Exception {
        machine("C1", "abstraction", ops("reset", "inc"));
        machine("C2", "abstraction", ops("reset", "dec"));
        machine("M", "abstraction", ops("run"));
        machine("M_i", "implementation", "<Abstraction>M</Abstraction>" + refs("Imports", "C1", "C2")
                + ops("run") + "<Local_Operations><Operation name='aux'/></Local_Operations>");
        BxmlComponentGraph g = BxmlComponentGraph.forDirectory(dir);
        TranslationWarnings.reset();
        assertEquals(new BxmlComponentGraph.OperationRef("M_i", "aux", true), g.resolveCall("M", "aux").orElseThrow());
        assertEquals("C2", g.resolveCall("M", "dec").orElseThrow().machine());
        assertEquals("C1", g.resolveCall("M", "reset").orElseThrow().machine());
        assertTrue(TranslationWarnings.all().stream().anyMatch(w -> w.contains("reset")), TranslationWarnings.all().toString());
        assertTrue(g.resolveCall("M", "nada").isEmpty());
    }

    /** Operação promovida por uma abstração ({@code INCLUDES}/{@code PROMOTES}) resolve para quem a declara. */
    @Test
    void promotedAndExtendedOperationsResolveToTheirDeclaringMachine() throws Exception {
        p30();
        // Painel INCLUDES Relogio PROMOTES avancar: a operação é declarada por Relogio
        machine("Painel", "abstraction", refs("Includes", "Relogio")
                + "<Promotes><Promoted_Operation>avancar</Promoted_Operation></Promotes>" + ops("mostrar"));
        machine("Cliente", "abstraction", ops("comprar"));
        machine("Cliente_i", "implementation", "<Abstraction>Cliente</Abstraction>" + refs("Imports", "Loja", "Painel"));
        BxmlComponentGraph g = BxmlComponentGraph.forDirectory(dir);
        assertEquals("Loja", g.declaringMachine("Loja", "repor"));
        // a interface abstrata de Loja declara avancar (o EXTENDS é da implementação)
        assertEquals("Loja", g.declaringMachine("Loja", "avancar"));
        assertEquals("Relogio", g.declaringMachine("Painel", "avancar"));
        assertEquals("Painel", g.resolveCall("Cliente", "mostrar").orElseThrow().machine());
    }
}
