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
 * Sorte ACSL de uma expressão ({@link ExpressionSort}, eixo E6b): pelo tipo B do nó, com os nomes
 * que o contexto tipa como {@code \list} por cima; a escolha {@code equals}/{@code ==} e as pontes
 * lista/relação saem dela.
 */
class ExpressionSortTest {

    private static final String SS = "<Id value='ss' typref='4'/>";
    private static final String RR = "<Id value='rr' typref='4'/>";
    private static final String TT = "<Id value='tt' typref='8'/>";
    private static final String SX = "<Id value='sx' typref='2'/>";
    private static final String AB = "<Id value='ab' typref='7'/>";
    private static final String ONE = "<Integer_Literal value='1' typref='1'/>";

    /**
     * {@code ss : seq(INTEGER) & rr : INTEGER <-> INTEGER & tt : seq(seq(INTEGER)) & sx <: INTEGER
     * & ab : A <-> A}; expressões em {@code <Exprs>}.
     */
    private static Element machine(String exprs) throws Exception {
        String xml =
                "<Machine xmlns='https://www.atelierb.eu/Formats/bxml' name='M' type='abstraction'>"
                        + "<Sets><Set><Id value='A' typref='6'/></Set></Sets>"
                        + "<Abstract_Variables>" + SS + RR + TT + SX + AB + "</Abstract_Variables>"
                        + "<Invariant><Nary_Pred op='&amp;'>"
                        + "<Exp_Comparison op=':'>" + SS
                        + "<Unary_Exp op='seq' typref='5'><Id value='INTEGER' typref='2'/></Unary_Exp>"
                        + "</Exp_Comparison>"
                        + "<Exp_Comparison op=':'>" + RR
                        + "<Binary_Exp op='&lt;-&gt;' typref='5'><Id value='INTEGER' typref='2'/>"
                        + "<Id value='INTEGER' typref='2'/></Binary_Exp>"
                        + "</Exp_Comparison>"
                        + "<Exp_Comparison op=':'>" + TT
                        + "<Unary_Exp op='seq' typref='9'><Unary_Exp op='seq' typref='5'>"
                        + "<Id value='INTEGER' typref='2'/></Unary_Exp></Unary_Exp>"
                        + "</Exp_Comparison>"
                        + "<Exp_Comparison op='&lt;:'>" + SX + "<Id value='INTEGER' typref='2'/></Exp_Comparison>"
                        + "<Exp_Comparison op=':'>" + AB
                        + "<Binary_Exp op='&lt;-&gt;' typref='11'><Id value='A' typref='6'/>"
                        + "<Id value='A' typref='6'/></Binary_Exp>"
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
                        + "<Type id='6'><Unary_Exp op='POW'><Id value='A'/></Unary_Exp></Type>"
                        + "<Type id='7'><Unary_Exp op='POW'><Binary_Exp op='*'><Id value='A'/>"
                        + "<Id value='A'/></Binary_Exp></Unary_Exp></Type>"
                        + "<Type id='8'><Unary_Exp op='POW'><Binary_Exp op='*'><Id value='INTEGER'/>"
                        + "<Unary_Exp op='POW'><Binary_Exp op='*'><Id value='INTEGER'/><Id value='INTEGER'/>"
                        + "</Binary_Exp></Unary_Exp></Binary_Exp></Unary_Exp></Type>"
                        + "<Type id='9'><Unary_Exp op='POW'><Unary_Exp op='POW'><Binary_Exp op='*'>"
                        + "<Id value='INTEGER'/><Unary_Exp op='POW'><Binary_Exp op='*'><Id value='INTEGER'/>"
                        + "<Id value='INTEGER'/></Binary_Exp></Unary_Exp></Binary_Exp></Unary_Exp></Unary_Exp></Type>"
                        + "<Type id='10'><Binary_Exp op='*'><Id value='INTEGER'/><Id value='INTEGER'/></Binary_Exp></Type>"
                        + "<Type id='11'><Unary_Exp op='POW'><Unary_Exp op='POW'><Binary_Exp op='*'><Id value='A'/>"
                        + "<Id value='A'/></Binary_Exp></Unary_Exp></Unary_Exp></Type>"
                        + "<Type id='12'><Id value='A'/></Type>"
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

    private static ExpressionSort sort(String xml) throws Exception {
        Element m = machine(xml);
        return ExpressionSort.of(firstExpr(m), BxmlTranslateContext.forMachine(m));
    }

    private static String pred(String xml) throws Exception {
        Element m = machine(xml);
        return BxmlPredicateToAcsl.translateConjunct(firstExpr(m), BxmlTranslateContext.forMachine(m));
    }

    @Test
    void declaredNamesFollowTheContextListTyping() throws Exception {
        assertEquals(ExpressionSort.list(1), sort(SS));
        assertEquals(ExpressionSort.list(2), sort(TT));
        assertEquals(ExpressionSort.RELATION, sort(RR));
        assertEquals(ExpressionSort.SET, sort(SX));
        assertEquals(ExpressionSort.RELATION, sort(AB));
    }

    @Test
    void undeclaredIntegerDomainRelationIsUndecided() throws Exception {
        ExpressionSort uu = sort("<Id value='uu' typref='4'/>");
        assertTrue(uu.isSetLike(), "conjunto para equals");
        assertFalse(uu.isRelation(), "pode ser uma sequência: sem function_to_list");
        ExpressionSort ua = sort("<Id value='ua' typref='7'/>");
        assertTrue(ua.isRelation(), "domínio A não é de sequência");
    }

    @Test
    void scalarsTuplesAndLambdas() throws Exception {
        assertEquals(ExpressionSort.SCALAR, sort(ONE));
        assertEquals(ExpressionSort.BOOL, sort("<Boolean_Literal value='TRUE' typref='0'/>"));
        assertEquals(ExpressionSort.SCALAR, sort("<Id value='a1' typref='12'/>"));
        assertEquals(ExpressionSort.TUPLE, sort("<Binary_Exp op='|-&gt;' typref='10'>" + ONE + ONE + "</Binary_Exp>"));
        // lambda (E7b): termo de relação na forma de mapa, \list na forma de sequência (intervalo 1..n)
        assertEquals(ExpressionSort.RELATION, sort("<Quantified_Exp type='%' typref='4'><Variables>"
                + "<Id value='x' typref='1'/></Variables><Pred/><Body>" + ONE + "</Body></Quantified_Exp>"));
        assertEquals(ExpressionSort.list(1), sort("<Quantified_Exp type='%' typref='4'><Variables>"
                + "<Id value='x' typref='1'/></Variables><Pred><Exp_Comparison op=':'><Id value='x' typref='1'/>"
                + "<Binary_Exp op='..' typref='2'>" + ONE + "<Integer_Literal value='3' typref='1'/></Binary_Exp>"
                + "</Exp_Comparison></Pred><Body>" + ONE + "</Body></Quantified_Exp>"));
    }

    @Test
    void sequenceOperatorsAndElementsOfListsOfLists() throws Exception {
        assertEquals(ExpressionSort.list(1), sort("<Unary_Exp op='front' typref='4'>" + SS + "</Unary_Exp>"));
        assertEquals(ExpressionSort.list(1), sort("<Binary_Exp op='(' typref='4'>" + TT + ONE + "</Binary_Exp>"));
        assertEquals(ExpressionSort.SCALAR, sort("<Binary_Exp op='(' typref='1'>" + SS + ONE + "</Binary_Exp>"));
        assertEquals(ExpressionSort.list(1), sort("<EmptySeq typref='4'/>"));
        // qualquer outro operador sobre uma sequência dá uma relação (ponte list_to_function)
        assertEquals(ExpressionSort.RELATION, sort("<Unary_Exp op='~' typref='4'>" + SS + "</Unary_Exp>"));
    }

    @Test
    void imageInverseAndSetValuedApplicationCompareWithEquals() throws Exception {
        assertEquals("equals(relation_ran(domain_restriction(rr, sx)), sx)",
                pred("<Exp_Comparison op='='><Binary_Exp op='[' typref='2'>" + RR + SX + "</Binary_Exp>"
                        + SX + "</Exp_Comparison>"));
        assertEquals("equals(relation_inverse(rr), rr)",
                pred("<Exp_Comparison op='='><Unary_Exp op='~' typref='4'>" + RR + "</Unary_Exp>"
                        + RR + "</Exp_Comparison>"));
        assertEquals("(ss == ss)", pred("<Exp_Comparison op='='>" + SS + SS + "</Exp_Comparison>"));
    }

    @Test
    void relationOperatorResultIsBridgedIntoAListPosition() throws Exception {
        Element m = machine("<Unary_Exp op='front' typref='4'><Binary_Exp op='&lt;+' typref='4'>" + SS + RR
                + "</Binary_Exp></Unary_Exp>");
        String t = BxmlExpressionToAcsl.translate(firstExpr(m), BxmlTranslateContext.forMachine(m));
        assertTrue(t.startsWith("front(function_to_list("), t);
    }

    @Test
    void sizeOfARelationGoesThroughTheList() throws Exception {
        Element m = machine("<Unary_Exp op='size' typref='1'>" + RR + "</Unary_Exp>");
        assertEquals("\\length(function_to_list(rr))",
                BxmlExpressionToAcsl.translate(firstExpr(m), BxmlTranslateContext.forMachine(m)));
        m = machine("<Unary_Exp op='size' typref='1'>" + SS + "</Unary_Exp>");
        assertEquals("\\length(ss)", BxmlExpressionToAcsl.translate(firstExpr(m), BxmlTranslateContext.forMachine(m)));
    }

    @Test
    void namesWithoutNodeUseTheDeclaredType() throws Exception {
        Element m = machine(ONE);
        BxmlTranslateContext ctx = BxmlTranslateContext.forMachine(m);
        assertTrue(ExpressionSort.ofName("rr", ctx).isSetLike());
        assertTrue(ExpressionSort.ofName("ss", ctx).isList());
        assertEquals(ExpressionSort.UNKNOWN, ExpressionSort.ofName("nope", ctx));
    }
}
