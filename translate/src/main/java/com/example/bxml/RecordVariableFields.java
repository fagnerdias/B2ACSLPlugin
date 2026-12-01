package com.example.bxml;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Variáveis de registo B ({@code v : struct(f1 : T1, f2 : T2)}) vistas campo a campo.
 *
 * <p>ACSL não tem termo struct-valorado lógico, então um registo vira um espelho escalar por
 * campo, {@code v__f} (a mesma convenção de {@code r'f} em {@link BxmlExpressionToAcsl}). Para uma
 * variável concreta isso já existia ({@code logic integer rv__fld1 = cv_rec__rv.fld1;}). Para uma
 * variável ABSTRATA, cujo valor vive na camada ghost, cada campo ganha o seu gêmeo ghost: {@code
 * ghost int ghost_pos__px;}, {@code logic integer pos__px reads dummy_ghost_pos__px;} e {@code
 * dummy_pos__px} no {@code ghost_operations.ci} (P16 EstadoComposto: {@code pos}, {@code alvo}).
 */
public final class RecordVariableFields {

    private RecordVariableFields() {}

    /**
     * Rótulo → tipo {@code logic} dos campos de {@code var}, quando {@code machineEl} a declara
     * (ABSTRACT ou CONCRETE_VARIABLES) com tipo registo; vazio senão.
     */
    static Map<String, String> fieldTypes(Element machineEl, String var) {
        Map<String, String> out = new LinkedHashMap<>();
        if (machineEl == null || var == null) return out;
        Element decl = declaringId(machineEl, var);
        if (decl == null) return out;
        String typref = decl.getAttribute("typref");
        if (typref == null || typref.isBlank()) return out;
        BxmlTypeRegistry types = BxmlTypeRegistry.fromMachine(machineEl);
        Element structEl;
        try {
            structEl = types.structTypeElement(Integer.parseInt(typref.trim()));
        } catch (NumberFormatException e) {
            return out;
        }
        if (structEl == null) return out;
        NodeList children = structEl.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node n = children.item(i);
            if (!(n instanceof Element item) || !"Record_Item".equals(item.getLocalName())) continue;
            String label = item.getAttribute("label");
            Element fieldTypeEl = BxmlDomUtils.firstNonAttrElementChild(item);
            if (label == null || label.isBlank() || fieldTypeEl == null) continue;
            out.put(label, types.fieldTypeToAcslLogicType(fieldTypeEl));
        }
        return out;
    }

    /** Os nomes, com cada variável de registo de {@code machineEl} trocada pelos seus {@code v__campo}. */
    public static List<String> expand(Element machineEl, Collection<String> names) {
        List<String> out = new ArrayList<>();
        if (names == null) return out;
        for (String v : names) {
            Map<String, String> fields = fieldTypes(machineEl, v);
            if (fields.isEmpty()) {
                out.add(v);
            } else {
                for (String label : fields.keySet()) out.add(v + "__" + label);
            }
        }
        return out;
    }

    /** {@code v__campo} → tipo {@code logic} dos campos das variáveis de registo em {@code names}. */
    static Map<String, String> fieldLogicTypes(Element machineEl, Collection<String> names) {
        Map<String, String> out = new LinkedHashMap<>();
        if (names == null) return out;
        for (String v : names) {
            for (Map.Entry<String, String> f : fieldTypes(machineEl, v).entrySet()) {
                out.put(v + "__" + f.getKey(), f.getValue());
            }
        }
        return out;
    }

    private static Element declaringId(Element machineEl, String var) {
        for (String section : new String[] {"Abstract_Variables", "Concrete_Variables"}) {
            Element block = BxmlDomUtils.firstChildElement(machineEl, section);
            if (block == null) continue;
            for (Node n = block.getFirstChild(); n != null; n = n.getNextSibling()) {
                if (n instanceof Element e
                        && "Id".equals(e.getLocalName())
                        && var.equals(e.getAttribute("value").trim())) {
                    return e;
                }
            }
        }
        return null;
    }
}
