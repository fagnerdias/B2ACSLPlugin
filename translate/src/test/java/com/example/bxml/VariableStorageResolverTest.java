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
 * {@link VariableStorageResolver}: o estado de uma variável é do C do componente só quando a
 * cadeia a declara CONCRETE (abstração ou mesmo nome na implementação); colada a uma variável de
 * máquina importada (P27 {@code ab = flag_a}) é ghost, com ou sem {@code -->}.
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
}
