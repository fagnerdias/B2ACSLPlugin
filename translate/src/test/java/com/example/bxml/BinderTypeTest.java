package com.example.bxml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

/**
 * Tipo de ligador ({@link BinderType}) e tipo de nome do contexto ({@link
 * BxmlTranslateContext.NameKind}), eixo E6c: um só resolvedor para todo ligador, BOOL como {@code
 * boolean}, tipo não escalar pela árvore do tipo, registro como AVISO; um ligador local tipado como
 * sequência é parâmetro de um helper, nunca um global lógico.
 */
class BinderTypeTest {

    private static final String TYPES = "<TypeInfos>"
            + "<Type id='0'><Id value='BOOL'/></Type>"
            + "<Type id='1'><Id value='INTEGER'/></Type>"
            + "<Type id='2'><Unary_Exp op='POW'><Id value='INTEGER'/></Unary_Exp></Type>"
            + "<Type id='4'><Unary_Exp op='POW'><Binary_Exp op='*'><Id value='INTEGER'/>"
            + "<Id value='INTEGER'/></Binary_Exp></Unary_Exp></Type>"
            + "<Type id='5'><Unary_Exp op='POW'><Unary_Exp op='POW'><Binary_Exp op='*'>"
            + "<Id value='INTEGER'/><Id value='INTEGER'/></Binary_Exp></Unary_Exp></Unary_Exp></Type>"
            + "<Type id='6'><Unary_Exp op='POW'><Unary_Exp op='POW'><Id value='INTEGER'/></Unary_Exp></Unary_Exp></Type>"
            + "<Type id='7'><Struct><Record_Item label='fld'><Id value='INTEGER'/></Record_Item></Struct></Type>"
            + "</TypeInfos>";

    private static Element machine(String body) throws Exception {
        String xml = "<Machine xmlns='https://www.atelierb.eu/Formats/bxml' name='M' type='abstraction'>"
                + "<Exprs>" + body + "</Exprs>" + TYPES + "</Machine>";
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        return f.newDocumentBuilder()
                .parse(new InputSource(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8))))
                .getDocumentElement();
    }

    private static Element first(Element machineEl) {
        NodeList ch = BxmlDomUtils.firstChildElement(machineEl, "Exprs").getChildNodes();
        for (int i = 0; i < ch.getLength(); i++) {
            if (ch.item(i).getNodeType() == Node.ELEMENT_NODE) return (Element) ch.item(i);
        }
        throw new IllegalStateException("sem expressão");
    }

    /** {@code !x.(x : T => x = x)} com {@code x} de typref {@code typref}. */
    private static String forall(String typref, String typing) throws Exception {
        String x = "<Id value='x' typref='" + typref + "'/>";
        Element m = machine("<Quantified_Pred type='!'><Variables>" + x + "</Variables><Body>"
                + "<Binary_Pred op='=&gt;'><Exp_Comparison op=':'>" + x + typing + "</Exp_Comparison>"
                + "<Exp_Comparison op='='>" + x + x + "</Exp_Comparison></Binary_Pred></Body></Quantified_Pred>");
        return BxmlPredicateToAcsl.translateConjunct(first(m), BxmlTranslateContext.forMachine(m));
    }

    @Test
    void boolBinderIsBooleanInAQuantifier() throws Exception {
        String q = forall("0", "<Id value='BOOL' typref='2'/>");
        assertTrue(q.startsWith("(\\forall boolean x;"), q);
    }

    @Test
    void nonScalarBindersFollowTheTypeTree() throws Exception {
        assertTrue(forall("2", "<Unary_Exp op='POW' typref='6'><Id value='INTEGER' typref='2'/></Unary_Exp>")
                .startsWith("(\\forall Set<integer> x;"));
        assertTrue(forall("4", "<Binary_Exp op='&lt;-&gt;' typref='5'><Id value='INTEGER' typref='2'/>"
                + "<Id value='INTEGER' typref='2'/></Binary_Exp>").startsWith("(\\forall Relation<integer,integer> x;"));
        assertTrue(forall("4", "<Unary_Exp op='seq' typref='5'><Id value='INTEGER' typref='2'/></Unary_Exp>")
                .startsWith("(\\forall \\list<integer> x;"));
    }

    @Test
    void recordBinderIsUnsupportedWithAWarning() throws Exception {
        TranslationWarnings.reset();
        Element m = machine("<Id value='r' typref='7'/>");
        String t = BinderType.of(first(m), null, BxmlTranslateContext.forMachine(m));
        assertTrue(Unsupported.in(t), t);
        assertTrue(TranslationWarnings.all().stream().anyMatch(w -> w.contains("ligador r de tipo registro")));
    }

    @Test
    void localSequenceBinderIsAHelperParameter() throws Exception {
        String ss = "<Id value='ss' typref='4'/>";
        Element m = machine("<Exp_Comparison op=':'>" + ss
                + "<Unary_Exp op='seq' typref='5'><Id value='INTEGER' typref='2'/></Unary_Exp></Exp_Comparison>");
        BxmlTranslateContext ctx = BxmlTranslateContext.forMachine(m)
                .withLocalSequenceTypes(first(m), List.of("ss"));
        assertEquals("\\list<integer>", ctx.variableLogicTypes().get("ss"));
        assertEquals(BxmlTranslateContext.NameKind.LOCAL, ctx.kindOf("ss"));
        assertFalse(ctx.helperGlobalLogicNames().contains("ss"), "parâmetro do helper, não global");
        assertTrue(ctx.isHelperParameter("ss"));
    }
}
