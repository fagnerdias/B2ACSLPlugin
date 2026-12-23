package com.example.bxml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.example.bxml.ProjectSymbolTable.Kind;
import com.example.bxml.ProjectSymbolTable.Symbol;

/**
 * {@link ProjectSymbolTable}: o mesmo nome na cadeia é um símbolo; um nome abstrato da cadeia com
 * o nome de uma máquina instanciada é o símbolo dessa máquina (homonímia, transitiva); um nome
 * visto por {@code SEES} aponta para o dono; símbolos distintos com o mesmo nome qualificam todos
 * os donos, e um nome gerado repetido para a geração; um nome reservado ganha {@code _b}.
 */
class ProjectSymbolTableTest {

    @TempDir Path dir;

    private void machine(String name, String type, String body) throws Exception {
        Files.writeString(
                dir.resolve(name + ".bxml"),
                "<Machine xmlns='https://www.atelierb.eu/Formats/bxml' name='" + name + "' type='" + type + "'>"
                        + body + "</Machine>",
                StandardCharsets.UTF_8);
    }

    private static String ids(String section, String... names) {
        StringBuilder sb = new StringBuilder("<" + section + ">");
        for (String n : names) sb.append("<Id value='").append(n).append("' typref='0'/>");
        return sb.append("</").append(section).append(">").toString();
    }

    private static String refs(String clause, String... names) {
        StringBuilder sb = new StringBuilder("<" + clause + ">");
        for (String n : names) {
            sb.append("<Referenced_Machine><Name>").append(n).append("</Name></Referenced_Machine>");
        }
        return sb.append("</").append(clause).append(">").toString();
    }

    private ProjectSymbolTable table() {
        return ProjectSymbolTable.build(BxmlComponentGraph.forDirectory(dir), dir);
    }

    /** {@code CntA} e {@code CntB} declaram {@code cnt} e são importadas lado a lado por {@code Total_i}. */
    private void siblings() throws Exception {
        machine("CntA", "abstraction", ids("Concrete_Variables", "cnt"));
        machine("CntB", "abstraction", ids("Concrete_Variables", "cnt"));
        machine("Total", "abstraction", ids("Abstract_Variables", "soma"));
        machine("Total_i", "implementation", "<Abstraction>Total</Abstraction>" + refs("Imports", "CntA", "CntB"));
    }

    @Test
    void abstractNamesOfTheChainAreTheSymbolsOfTheImportedMachineTransitively() throws Exception {
        // P32: Total (limite, total abstratos) IMPORTS Base, que os declara concretos; a busca
        // para em Base (concreto) e não desce para Fundo, importada por Base_i.
        machine("Fundo", "abstraction", ids("Concrete_Variables", "fundo"));
        machine("Base", "abstraction", ids("Concrete_Constants", "limite") + ids("Concrete_Variables", "total"));
        machine("Base_i", "implementation", "<Abstraction>Base</Abstraction>" + refs("Imports", "Fundo"));
        machine("Total", "abstraction", ids("Abstract_Constants", "limite") + ids("Abstract_Variables", "total"));
        machine("Total_i", "implementation", "<Abstraction>Total</Abstraction>" + refs("Imports", "Base"));
        ProjectSymbolTable t = table();
        assertEquals(new Symbol("Base", "total", Kind.VARIABLE), t.resolve("Total", "total"));
        assertEquals(new Symbol("Base", "limite", Kind.CONSTANT), t.resolve("Total_i", "limite"));
        assertEquals(Set.of("limite", "total"), t.homonymousNames("Total"));
        assertEquals(Set.of(), t.homonymousNames("Base"));
        // um símbolo só: nada é qualificado
        assertEquals("total", t.logicalName("Total", "total"));
        assertTrue(t.qualifiedSymbols().isEmpty());
    }

    @Test
    void homonymyFollowsAnAbstractNameDownThroughSeveralInstantiations() throws Exception {
        // lunh: Luhn (num abstrato) IMPORTS Luhn_1 (num abstrato) IMPORTS Luhn_2 (num concreto)
        machine("Luhn_2", "abstraction", ids("Concrete_Variables", "num"));
        machine("Luhn_1", "abstraction", ids("Abstract_Variables", "num"));
        machine("Luhn_1_i", "implementation", "<Abstraction>Luhn_1</Abstraction>" + refs("Imports", "Luhn_2"));
        machine("Luhn", "abstraction", ids("Abstract_Variables", "num"));
        machine("Luhn_i", "implementation", "<Abstraction>Luhn</Abstraction>" + refs("Imports", "Luhn_1"));
        ProjectSymbolTable t = table();
        assertEquals(new Symbol("Luhn_2", "num", Kind.VARIABLE), t.resolve("Luhn", "num"));
        assertEquals(new Symbol("Luhn_2", "num", Kind.VARIABLE), t.resolve("Luhn_1", "num"));
    }

    @Test
    void concreteNameOfTheRootIsNotHomonymous() throws Exception {
        machine("Base", "abstraction", ids("Concrete_Variables", "total"));
        machine("Total", "abstraction", ids("Concrete_Variables", "total"));
        machine("Total_i", "implementation", "<Abstraction>Total</Abstraction>" + refs("Imports", "Base"));
        ProjectSymbolTable t = table();
        assertEquals(new Symbol("Total", "total", Kind.VARIABLE), t.resolve("Total", "total"));
        assertEquals("Total_total", t.logicalName("Total", "total"));
        assertEquals("Base_total", t.logicalName("Base", "total"));
    }

    @Test
    void seenNameResolvesToItsOwnerAndIsNotRedeclared() throws Exception {
        machine("Ctx", "abstraction", ids("Concrete_Constants", "kmax"));
        machine("Usa", "abstraction", refs("Sees", "Ctx") + ids("Concrete_Variables", "vv"));
        ProjectSymbolTable t = table();
        assertEquals(new Symbol("Ctx", "kmax", Kind.CONSTANT), t.resolve("Usa", "kmax"));
        assertEquals("kmax", t.logicalName("Usa", "kmax"));
        assertNull(t.resolve("Usa", "naoExiste"));
    }

    @Test
    void distinctSymbolsWithTheSameNameQualifyEveryOwner() throws Exception {
        siblings();
        ProjectSymbolTable t = table();
        assertEquals("CntA_cnt", t.logicalName("CntA", "cnt"));
        assertEquals("CntB_cnt", t.logicalName("CntB", "cnt"));
        assertEquals(Set.of("CntA_cnt", "CntB_cnt"), t.qualifiedSymbols().keySet());
        assertEquals("soma", t.logicalName("Total", "soma"));
    }

    @Test
    void generatedNameThatCollidesWithADeclaredNameStopsTheGeneration() throws Exception {
        siblings();
        machine("Outra", "abstraction", ids("Concrete_Variables", "CntA_cnt"));
        assertThrows(IllegalStateException.class, this::table);
    }

    @Test
    void reservedNamesGetTheSuffixAndParametersWithReservedNamesAreWarned() throws Exception {
        // Customer_estr: variável set; safetyflasher: constante uint16_t (typedef de stdint.h)
        machine("Tipos", "abstraction", ids("Concrete_Constants", "uint16_t"));
        machine("Conj", "abstraction", refs("Sees", "Tipos") + ids("Abstract_Variables", "set")
                + "<Operations><Operation name='op'>" + ids("Input_Parameters", "int") + "</Operation></Operations>");
        TranslationWarnings.reset();
        ProjectSymbolTable t = table();
        assertEquals("set_b", t.logicalName("Conj", "set"));
        assertEquals("uint16_t_b", t.logicalName("Conj", "uint16_t"));
        assertTrue(TranslationWarnings.all().stream().anyMatch(w -> w.startsWith("int (parameter")),
                TranslationWarnings.all().toString());
    }
}
