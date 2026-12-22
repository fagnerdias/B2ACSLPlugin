package com.example.bxml;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathFactory;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;
import org.xml.sax.InputSource;

/**
 * {@link CValueToLogic}: a conversão de um valor C para termo lógico decidida pelo tipo B do nó —
 * BOOL → {@code (x != 0)}, inteiro/enumerado → {@code (integer)x} — para entrada, saída e local,
 * e nenhuma para variável de estado.
 */
class CValueToLogicTest {

    private static final String XML =
            "<Machine xmlns='https://www.atelierb.eu/Formats/bxml' name='M' type='abstraction'>"
                    + "<Abstract_Variables><Id value='vv' typref='1'/><Id value='bb' typref='0'/></Abstract_Variables>"
                    + "<Operations><Operation name='op'>"
                    + "<Output_Parameters><Id value='oo' typref='1'/><Id value='ok' typref='0'/></Output_Parameters>"
                    + "<Input_Parameters><Id value='ii' typref='1'/><Id value='ff' typref='0'/>"
                    + "<Id value='ss' typref='3'/></Input_Parameters>"
                    + "<Body><VAR_IN><Variables><Id value='ll' typref='0'/></Variables><Body>"
                    + "<Binary_Exp op='|-&gt;' typref='4'><Id value='ii' typref='1'/><Id value='ff' typref='0'/></Binary_Exp>"
                    + "<Id value='ss' typref='3'/><Id value='oo' typref='1'/><Id value='ok' typref='0'/>"
                    + "<Id value='ll' typref='0'/><Id value='vv' typref='1'/><Id value='bb' typref='0'/>"
                    + "<Boolean_Literal value='TRUE' typref='0'/>"
                    + "<Boolean_Exp typref='0'><Exp_Comparison op='&gt;i'><Id value='vv' typref='1'/>"
                    + "<Integer_Literal value='0' typref='1'/></Exp_Comparison></Boolean_Exp>"
                    + "</Body></VAR_IN></Body>"
                    + "</Operation></Operations>"
                    + "<TypeInfos>"
                    + "<Type id='0'><Id value='BOOL'/></Type>"
                    + "<Type id='1'><Id value='INTEGER'/></Type>"
                    + "<Type id='3'><Id value='S'/></Type>"
                    + "<Type id='4'><Binary_Exp op='*'><Id value='INTEGER'/><Id value='BOOL'/></Binary_Exp></Type>"
                    + "</TypeInfos>"
                    + "</Machine>";

    private static Element machine() throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        return f.newDocumentBuilder()
                .parse(new InputSource(new ByteArrayInputStream(XML.getBytes(StandardCharsets.UTF_8))))
                .getDocumentElement();
    }

    /** O {@code Id} {@code name} dentro do corpo do {@code VAR_IN} (o uso, não a declaração). */
    private static Element use(Element m, String name) throws Exception {
        return (Element) XPathFactory.newInstance().newXPath().evaluate(
                "//*[local-name()='VAR_IN']/*[local-name()='Body']/*[local-name()='Id' and @value='" + name + "']",
                m, XPathConstants.NODE);
    }

    @Test
    void decisionComesFromTheBTypeForEveryRole() throws Exception {
        Element m = machine();
        BxmlTranslateContext ctx = BxmlTranslateContext.forMachine(m);
        assertEquals("(integer)ss", CValueToLogic.coerce(use(m, "ss"), "ss", ctx));
        assertEquals("(integer)*oo", CValueToLogic.coerce(use(m, "oo"), "*oo", ctx));
        assertEquals("(*ok != 0)", CValueToLogic.coerce(use(m, "ok"), "*ok", ctx));
        assertEquals("(ll != 0)", CValueToLogic.coerce(use(m, "ll"), "ll", ctx));
        assertEquals("vv", CValueToLogic.coerce(use(m, "vv"), "vv", ctx));
    }

    @Test
    void noDoubleConversion() throws Exception {
        Element m = machine();
        BxmlTranslateContext ctx = BxmlTranslateContext.forMachine(m);
        assertEquals("(integer)*oo", CValueToLogic.coerce(use(m, "oo"), "(integer)*oo", ctx));
        assertEquals("(ll != 0)", CValueToLogic.coerce(use(m, "ll"), "(ll != 0)", ctx));
    }

    @Test
    void boolInputInsideACoupleIsABooleanTerm() throws Exception {
        Element m = machine();
        Element maplet = (Element) XPathFactory.newInstance().newXPath().evaluate(
                "//*[local-name()='Binary_Exp']", m, XPathConstants.NODE);
        assertEquals("couple((integer)ii, (ff != 0))",
                BxmlExpressionToAcsl.translate(maplet, BxmlTranslateContext.forMachine(m)));
    }

    private static Element first(Element m, String localName) throws Exception {
        return (Element) XPathFactory.newInstance().newXPath().evaluate(
                "//*[local-name()='VAR_IN']/*[local-name()='Body']/*[local-name()='" + localName + "']",
                m, XPathConstants.NODE);
    }

    /** BOOL como predicado: valor C {@code (x != 0)}, termo lógico {@code (t == \true)} — nunca {@code t != 0}. */
    @Test
    void boolAsPredicateByWhatTheTermIs() throws Exception {
        Element m = machine();
        BxmlTranslateContext ctx = BxmlTranslateContext.forMachine(m);
        assertEquals("(*ok != 0)", CValueToLogic.asPredicate(use(m, "ok"), "*ok", ctx));
        assertEquals("(ll != 0)", CValueToLogic.asPredicate(use(m, "ll"), "ll", ctx));
        assertEquals("(bb == \\true)", CValueToLogic.asPredicate(use(m, "bb"), "bb", ctx));
        assertEquals("bb", CValueToLogic.boolOperand(use(m, "bb"), "bb", ctx));
    }

    /**
     * A igualdade BOOL num só lugar: {@code x = bool(P)} → {@code (pred(x) <==> P)}; valor C →
     * {@code ((x != 0) == E)}; termo lógico = literal fica para o {@code ==} geral.
     */
    @Test
    void boolEqualityDecidedOnce() throws Exception {
        Element m = machine();
        BxmlTranslateContext ctx = BxmlTranslateContext.forMachine(m);
        Element lit = first(m, "Boolean_Literal");
        Element boolExp = first(m, "Boolean_Exp");
        assertEquals("((ok != 0) == \\true)", BxmlExpressionToAcsl.formatBoolEquality(use(m, "ok"), lit, ctx));
        assertEquals("((ok != 0) <==> (vv > 0))",
                BxmlExpressionToAcsl.formatBoolEquality(use(m, "ok"), boolExp, ctx));
        assertEquals("((bb == \\true) <==> (vv > 0))",
                BxmlExpressionToAcsl.formatBoolEquality(boolExp, use(m, "bb"), ctx));
        assertEquals(null, BxmlExpressionToAcsl.formatBoolEquality(use(m, "bb"), lit, ctx));
    }
}
