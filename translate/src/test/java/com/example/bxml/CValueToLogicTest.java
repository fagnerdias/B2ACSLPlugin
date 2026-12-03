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
                    + "<Abstract_Variables><Id value='vv' typref='1'/></Abstract_Variables>"
                    + "<Operations><Operation name='op'>"
                    + "<Output_Parameters><Id value='oo' typref='1'/><Id value='ok' typref='0'/></Output_Parameters>"
                    + "<Input_Parameters><Id value='ii' typref='1'/><Id value='ff' typref='0'/>"
                    + "<Id value='ss' typref='3'/></Input_Parameters>"
                    + "<Body><VAR_IN><Variables><Id value='ll' typref='0'/></Variables><Body>"
                    + "<Binary_Exp op='|-&gt;' typref='4'><Id value='ii' typref='1'/><Id value='ff' typref='0'/></Binary_Exp>"
                    + "<Id value='ss' typref='3'/><Id value='oo' typref='1'/><Id value='ok' typref='0'/>"
                    + "<Id value='ll' typref='0'/><Id value='vv' typref='1'/>"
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
}
