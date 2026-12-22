package com.example.bxml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;
import org.xml.sax.InputSource;

import com.example.bxml.VariableStorageResolver.Storage;

/**
 * {@link VariableStorageResolver}: o mesmo nome na cadeia é a mesma variável; o estado é do C do
 * componente quando alguma camada a declara CONCRETE (abstração, refinamento ou implementação), e
 * ela é declarada pela primeira camada que a torna concreta; colada a uma variável de máquina
 * importada (P27 {@code ab = flag_a}) é ghost, com ou sem {@code -->}.
 */
class VariableStorageResolverTest {

    private static Element machine(String name, String type, String body) throws Exception {
        String xml = "<Machine xmlns='https://www.atelierb.eu/Formats/bxml' name='" + name + "' type='" + type + "'>"
                + body + "</Machine>";
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        return f.newDocumentBuilder()
                .parse(new InputSource(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8))))
                .getDocumentElement();
    }

    private static String vars(String section, String... names) {
        StringBuilder sb = new StringBuilder("<" + section + ">");
        for (String n : names) sb.append("<Id value='").append(n).append("' typref='0'/>");
        return sb.append("</").append(section).append(">").toString();
    }

    /** {@code v : 0..N --> BOOL} no invariante. */
    private static String arrowInvariant(String... names) {
        StringBuilder sb = new StringBuilder("<Invariant><Nary_Pred op='&amp;'>");
        for (String n : names) {
            sb.append("<Exp_Comparison op=':'><Id value='").append(n).append("'/>")
              .append("<Binary_Exp op='--&gt;'><Binary_Exp op='..'><Integer_Literal value='0'/>")
              .append("<Integer_Literal value='3'/></Binary_Exp><Id value='BOOL'/></Binary_Exp></Exp_Comparison>");
        }
        return sb.append("</Nary_Pred></Invariant>").toString();
    }

    private static final String IMPORTS_ARMAZEM =
            "<Imports><Referenced_Machine><Name>Armazem</Name></Referenced_Machine></Imports>";

    @Test
    void abstractVariableGluedToAnImportedMachineIsGhostEvenWhenArrowTyped() throws Exception {
        Element contas = machine("Contas", "abstraction", vars("Abstract_Variables", "ab") + arrowInvariant("ab"));
        Element contasI = machine("Contas_i", "implementation", "<Abstraction>Contas</Abstraction>" + IMPORTS_ARMAZEM
                + "<Invariant><Exp_Comparison op='='><Id value='ab'/><Id value='flag_a'/></Exp_Comparison></Invariant>");
        assertEquals(Map.of("ab", Storage.GHOST), VariableStorageResolver.resolve(contas, List.of(contasI)));
        assertFalse(VariableStorageResolver.abstractionStateIsTheImplementationState(contas, List.of(contasI)));
        assertTrue(BxmlMachineVariables.needsGhostAbstraction(contas, List.of(contasI)));
    }

    @Test
    void abstractionConcreteVariablesAreTheImplementationStateWithOrWithoutImports() throws Exception {
        Element armazem = machine("Armazem", "abstraction", vars("Concrete_Variables", "flag_a") + arrowInvariant("flag_a"));
        Element armazemI = machine("Armazem_i", "implementation", "<Abstraction>Armazem</Abstraction>" + IMPORTS_ARMAZEM);
        assertEquals(Map.of("flag_a", Storage.C_OWN), VariableStorageResolver.resolve(armazem, List.of(armazemI)));
        assertTrue(VariableStorageResolver.abstractionStateIsTheImplementationState(armazem, List.of(armazemI)));
        assertFalse(BxmlMachineVariables.needsGhostAbstraction(armazem, List.of(armazemI)));
    }

    @Test
    void sameNameImplementationVariableIsCOwnAndMixedStateKeepsGhost() throws Exception {
        Element m = machine("M", "abstraction", vars("Abstract_Variables", "limit", "aa") + vars("Concrete_Variables", "cc"));
        Element mi = machine("M_i", "implementation", "<Abstraction>M</Abstraction>" + vars("Concrete_Variables", "limit"));
        Map<String, Storage> storage = VariableStorageResolver.resolve(m, List.of(mi));
        assertEquals(Storage.C_OWN, storage.get("limit"));
        assertEquals(Storage.C_OWN, storage.get("cc"));
        assertEquals(Storage.GHOST, storage.get("aa"));
        // a implementação declara estado próprio: não é "o estado da abstração é o da implementação"
        assertFalse(VariableStorageResolver.abstractionStateIsTheImplementationState(m, List.of(mi)));
    }

    @Test
    void refinementRepresentationLeavesTheAbstractVariableGhost() throws Exception {
        Element c = machine("Contador", "abstraction", vars("Abstract_Variables", "valor"));
        Element r = machine("Contador_r1", "refinement", "<Abstraction>Contador</Abstraction>" + vars("Concrete_Variables", "contagem"));
        Element i = machine("Contador_i", "implementation", "<Abstraction>Contador_r1</Abstraction>");
        assertEquals(Map.of("valor", Storage.GHOST), VariableStorageResolver.resolve(c, List.of(r, i)));
        assertFalse(VariableStorageResolver.abstractionStateIsTheImplementationState(c, List.of(r, i)));
    }

    /** P31: {@code contagem} abstrata na raiz e CONCRETE no refinamento: C_OWN, declarada pelo refinamento. */
    @Test
    void abstractAtRootConcreteInARefinementIsCOwnDeclaredByTheRefinement() throws Exception {
        Element s0 = machine("Semaforo", "abstraction", vars("Abstract_Variables", "contagem"));
        Element r1 = machine("Semaforo_r1", "refinement", "<Abstraction>Semaforo</Abstraction>"
                + vars("Concrete_Variables", "contagem", "fase"));
        Element i = machine("Semaforo_i", "implementation", "<Abstraction>Semaforo_r1</Abstraction>"
                + vars("Concrete_Variables", "modo"));
        Map<String, VariableStorageResolver.ChainVariable> t = VariableStorageResolver.table(s0, List.of(r1, i));
        assertEquals(Storage.C_OWN, t.get("contagem").storage());
        assertTrue(t.get("contagem").declaringLayer() == r1);
        assertTrue(t.get("modo").declaringLayer() == i);
        assertEquals(java.util.Set.of("contagem"), VariableStorageResolver.declaredOutsideRoot(s0, List.of(r1, i)));
        assertTrue(VariableStorageResolver.allRootVariablesDeclaredOutsideRoot(s0, List.of(r1, i)));
        // todo o estado da raiz é C: sem camada ghost
        assertFalse(BxmlMachineVariables.needsGhostAbstraction(s0, List.of(r1, i)));
        // o refinamento não redeclara contagem; a implementação não redeclara nada
        assertEquals(java.util.Set.of(), VariableStorageResolver.declaredElsewhere(
                r1, java.util.Set.of("contagem", "fase"), s0, List.of(r1, i)));
    }

    /** Abstrata num refinamento e concreta com o mesmo nome na implementação: a mesma variável, da implementação. */
    @Test
    void refinementVariableRedeclaredByTheImplementationIsOneVariable() throws Exception {
        Element a = machine("A", "abstraction", vars("Abstract_Variables", "x"));
        Element r = machine("A_r", "refinement", "<Abstraction>A</Abstraction>" + vars("Abstract_Variables", "x", "y"));
        Element i = machine("A_i", "implementation", "<Abstraction>A_r</Abstraction>" + vars("Concrete_Variables", "y"));
        Map<String, VariableStorageResolver.ChainVariable> t = VariableStorageResolver.table(a, List.of(r, i));
        assertEquals(2, t.size());
        assertEquals(Storage.GHOST, t.get("x").storage());
        assertTrue(t.get("x").declaringLayer() == a);
        assertEquals(Storage.C_OWN, t.get("y").storage());
        assertTrue(t.get("y").declaringLayer() == i);
        assertEquals(java.util.Set.of("x", "y"), VariableStorageResolver.declaredElsewhere(
                r, java.util.Set.of("x", "y"), a, List.of(r, i)));
    }

    /** Máquina básica sem cadeia: CONCRETE é C_OWN (o .h gerado declara o global), abstrata é GHOST. */
    @Test
    void chainlessMachineConcreteVariablesAreCOwn() throws Exception {
        Element b = machine("Reg", "abstraction", vars("Abstract_Variables", "hist") + vars("Concrete_Variables", "PORTE"));
        Map<String, Storage> st = VariableStorageResolver.resolve(b, List.of());
        assertEquals(Storage.GHOST, st.get("hist"));
        assertEquals(Storage.C_OWN, st.get("PORTE"));
        assertTrue(BxmlMachineVariables.needsGhostAbstraction(b, List.of()));
        // sem documento numa pasta: sem .c que a implemente
        assertFalse(VariableStorageResolver.rootIsItsOwnImplementation(b, List.of()));
    }
}
