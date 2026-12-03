package com.example.bxml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

/**
 * Coerção sequência ↔ relação por assinatura de operador ({@link BxmlOperandShapes}): uma
 * variável {@code ss : seq(INTEGER)} entra como relação ({@code list_to_function}) em toda posição
 * relacional, uma relação {@code rr : INTEGER <-> INTEGER} nunca é coagida, e os ligadores locais
 * tipados por {@code seq(T)} contam como sequência.
 */
class BxmlOperandShapesTest {

    private static final String SS = "<Id value='ss' typref='4'/>";
    private static final String RR = "<Id value='rr' typref='4'/>";
    private static final String RANGE =
            "<Binary_Exp op='..' typref='2'><Integer_Literal value='1' typref='1'/>"
                    + "<Integer_Literal value='2' typref='1'/></Binary_Exp>";

    /** Máquina com {@code ss : seq(INTEGER) & rr : INTEGER <-> INTEGER}; expressões em {@code <Exprs>}. */
    private static Element machine(String exprs) throws Exception {
        String xml =
                "<Machine xmlns='https://www.atelierb.eu/Formats/bxml' name='M' type='abstraction'>"
                        + "<Abstract_Variables>" + SS + RR + "</Abstract_Variables>"
                        + "<Invariant><Nary_Pred op='&amp;'>"
                        + "<Exp_Comparison op=':'>" + SS
                        + "<Unary_Exp op='seq' typref='5'><Id value='INTEGER' typref='2'/></Unary_Exp>"
                        + "</Exp_Comparison>"
                        + "<Exp_Comparison op=':'>" + RR
                        + "<Binary_Exp op='&lt;-&gt;' typref='5'><Id value='INTEGER' typref='2'/>"
                        + "<Id value='INTEGER' typref='2'/></Binary_Exp>"
                        + "</Exp_Comparison>"
                        + "</Nary_Pred></Invariant>"
                        + "<Exprs>" + exprs + "</Exprs>"
                        + "<TypeInfos>"
                        + "<Type id='0'><Id value='BOOL'/></Type>"
                        + "<Type id='1'><Id value='INTEGER'/></Type>"
                        + "<Type id='2'><Unary_Exp op='POW'><Id value='INTEGER'/></Unary_Exp></Type>"
                        + "<Type id='4'><Unary_Exp op='POW'><Binary_Exp op='*'><Id value='INTEGER'/>"
                        + "<Id value='INTEGER'/></Binary_Exp></Unary_Exp></Type>"
                        + "<Type id='5'><Unary_Exp op='POW'><Unary_Exp op='POW'><Binary_Exp op='*'>"
                        + "<Id value='INTEGER'/><Id value='INTEGER'/></Binary_Exp></Unary_Exp></Unary_Exp></Type>"
                        + "</TypeInfos>"
                        + "</Machine>";
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        return f.newDocumentBuilder()
                .parse(new InputSource(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8))))
                .getDocumentElement();
    }

    private static Element firstExpr(Element machineEl) {
        Element exprs = BxmlDomUtils.firstChildElement(machineEl, "Exprs");
        NodeList ch = exprs.getChildNodes();
        for (int i = 0; i < ch.getLength(); i++) {
            if (ch.item(i).getNodeType() == Node.ELEMENT_NODE) return (Element) ch.item(i);
        }
        throw new IllegalStateException("sem expressão");
    }

    private static String exp(String xml) throws Exception {
        Element m = machine(xml);
        return BxmlExpressionToAcsl.translate(firstExpr(m), BxmlTranslateContext.forMachine(m));
    }

    private static String pred(String xml) throws Exception {
        Element m = machine(xml);
        return BxmlPredicateToAcsl.translateConjunct(firstExpr(m), BxmlTranslateContext.forMachine(m));
    }

    @Test
    void sequenceUnderRelationalUnaryOperatorsIsCoerced() throws Exception {
        assertTrue(exp("<Unary_Exp op='~' typref='4'>" + SS + "</Unary_Exp>")
                .contains("(list_to_function(ss))"));
        assertTrue(exp("<Unary_Exp op='closure' typref='4'>" + SS + "</Unary_Exp>")
                .contains("closure(list_to_function(ss))"));
    }

    @Test
    void sequenceUnderRelationalBinaryOperatorsIsCoerced() throws Exception {
        assertTrue(exp("<Binary_Exp op='&lt;|' typref='4'>" + RANGE + SS + "</Binary_Exp>")
                .contains("list_to_function(ss)"));
        String comp = exp("<Binary_Exp op=';' typref='4'>" + SS + RR + "</Binary_Exp>");
        assertTrue(comp.contains("list_to_function(ss)"), comp);
        assertFalse(comp.contains("list_to_function(rr)"), comp);
        assertTrue(exp("<Binary_Exp op='[' typref='2'>" + SS + RANGE + "</Binary_Exp>")
                .contains("list_to_function(ss)"));
    }

    @Test
    void sequenceUnaryOperatorsWithADirectListForm() throws Exception {
        assertEquals("interval_set(1, \\length(ss))", exp("<Unary_Exp op='dom' typref='2'>" + SS + "</Unary_Exp>"));
        assertEquals("\\length(ss)", exp("<Unary_Exp op='card' typref='1'>" + SS + "</Unary_Exp>"));
        assertEquals("sequence_ran(ss)", exp("<Unary_Exp op='ran' typref='2'>" + SS + "</Unary_Exp>"));
        assertEquals("relation_ran(rr)", exp("<Unary_Exp op='ran' typref='2'>" + RR + "</Unary_Exp>"));
    }

    @Test
    void relationIsNeverCoercedAndSequenceOperatorsKeepTheList() throws Exception {
        assertEquals(-1, exp("<Unary_Exp op='dom' typref='2'>" + RR + "</Unary_Exp>").indexOf("list_to_function"));
        assertEquals(-1, exp("<Unary_Exp op='front' typref='4'>" + SS + "</Unary_Exp>").indexOf("list_to_function"));
    }

    @Test
    void equalityAndMembershipBetweenSequenceAndRelation() throws Exception {
        String eq = pred("<Exp_Comparison op='='>" + SS + RR + "</Exp_Comparison>");
        // ordem do B: o lado sequência é coagido no lugar (o \\old de uma atribuição vai no 2.º argumento)
        assertEquals("equals(list_to_function(ss), rr)", eq);
        assertEquals("equals(rr, list_to_function(ss))", pred("<Exp_Comparison op='='>" + RR + SS + "</Exp_Comparison>"));
        String neq = pred("<Exp_Comparison op='/='>" + SS + RR + "</Exp_Comparison>");
        assertEquals("!equals(list_to_function(ss), rr)", neq);
        String incl = pred("<Exp_Comparison op='&lt;:'>" + SS + RR + "</Exp_Comparison>");
        assertTrue(incl.contains("list_to_function(ss)") && !incl.contains("list_to_function(rr)"), incl);
    }

    @Test
    void locallyBoundSequenceCountsAsList() throws Exception {
        String xx = "<Id value='xx' typref='4'/>";
        String q =
                pred("<Quantified_Pred type='!'><Variables>" + xx + "</Variables><Body>"
                        + "<Binary_Pred op='=&gt;'>"
                        + "<Exp_Comparison op=':'>" + xx
                        + "<Unary_Exp op='seq' typref='5'><Id value='INTEGER' typref='2'/></Unary_Exp>"
                        + "</Exp_Comparison>"
                        + "<Exp_Comparison op='='>"
                        + "<Unary_Exp op='dom' typref='2'>" + xx + "</Unary_Exp>" + RANGE
                        + "</Exp_Comparison>"
                        + "</Binary_Pred></Body></Quantified_Pred>");
        assertTrue(q.contains("\\list<integer> xx"), q);
        assertTrue(q.contains("interval_set(1, \\length(xx))"), q);
    }
}
