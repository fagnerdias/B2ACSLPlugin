package com.example.bxml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathFactory;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;
import org.xml.sax.InputSource;

/**
 * {@link HelperBuilder} (eixo E7a): variáveis livres capturadas na árvore, variável ligada trocada
 * pelo parâmetro do molde no próprio {@code Id} (não por regex sobre o texto) e parâmetros do molde
 * que não capturam uma variável livre de mesmo nome.
 */
class HelperBuilderTest {

    /**
     * {@code rr = SIGMA(ii).(ii : 1..nn | lo + ii)}, com {@code lo} e {@code nn} entradas, e
     * {@code !(ii).(ii : NAT => ii >= 0)} dentro de outro corpo (religa {@code ii}).
     */
    private static final String XML =
            "<Machine xmlns='https://www.atelierb.eu/Formats/bxml' name='M' type='abstraction'>"
                    + "<Operations><Operation name='op'>"
                    + "<Output_Parameters><Id value='rr' typref='1'/></Output_Parameters>"
                    + "<Input_Parameters><Id value='lo' typref='1'/><Id value='nn' typref='1'/></Input_Parameters>"
                    + "<Body><Assignement_Sub><Variables><Id value='rr' typref='1'/></Variables><Values>"
                    + "<Quantified_Exp type='iSIGMA' typref='1'><Variables><Id value='ii' typref='1'/></Variables>"
                    + "<Pred><Exp_Comparison op=':'><Id value='ii' typref='1'/>"
                    + "<Binary_Exp op='..' typref='2'><Integer_Literal value='1' typref='1'/>"
                    + "<Id value='nn' typref='1'/></Binary_Exp></Exp_Comparison></Pred>"
                    + "<Body><Binary_Exp op='+i' typref='1'><Id value='lo' typref='1'/><Id value='ii' typref='1'/>"
                    + "</Binary_Exp></Body></Quantified_Exp>"
                    + "</Values></Assignement_Sub></Body>"
                    + "</Operation></Operations>"
                    + "<Invariant><Quantified_Exp type='iSIGMA' typref='1'><Variables><Id value='ii' typref='1'/></Variables>"
                    + "<Pred><Quantified_Pred type='!'><Variables><Id value='ii' typref='1'/></Variables>"
                    + "<Body><Exp_Comparison op='&gt;=i'><Id value='ii' typref='1'/><Integer_Literal value='0' typref='1'/>"
                    + "</Exp_Comparison></Body></Quantified_Pred></Pred>"
                    + "<Body><Id value='ii' typref='1'/></Body></Quantified_Exp></Invariant>"
                    + "<TypeInfos>"
                    + "<Type id='1'><Id value='INTEGER'/></Type>"
                    + "<Type id='2'><Unary_Exp op='POW'><Id value='INTEGER'/></Unary_Exp></Type>"
                    + "</TypeInfos>"
                    + "</Machine>";

    private static Element machine() throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        return f.newDocumentBuilder()
                .parse(new InputSource(new ByteArrayInputStream(XML.getBytes(StandardCharsets.UTF_8))))
                .getDocumentElement();
    }

    private static Element node(Element m, String xpath) throws Exception {
        return (Element) XPathFactory.newInstance().newXPath().evaluate(xpath, m, XPathConstants.NODE);
    }

    private static Element sigma(Element m) throws Exception {
        return node(m, "//*[local-name()='Values']/*[local-name()='Quantified_Exp']");
    }

    @Test
    void freeVariableNamedLikeATemplateParameterGetsAnotherParameterName() throws Exception {
        Element m = machine();
        BxmlTranslateContext ctx = BxmlTranslateContext.forMachine(m);
        Element q = sigma(m);
        Element body = node(q, "*[local-name()='Body']/*");
        Element guard = node(q, "*[local-name()='Pred']/*");
        HelperBuilder.FreeVars fv = HelperBuilder.freeVariables(
                List.of("ii"), HelperBuilder.INTERVAL_TEMPLATE_NAMES, ctx, body, guard);
        assertEquals(List.of("lo", "nn"), fv.names());
        assertEquals(List.of("lo_1", "nn"), fv.params());
        // sem molde que use "lo" (lambda mapa): o próprio nome
        assertEquals(List.of("lo", "nn"),
                HelperBuilder.freeVariables(List.of("ii"), Set.of(), ctx, body, guard).params());
    }

    @Test
    void boundVariableIsTheTemplateParameterInTheTree() throws Exception {
        Element m = machine();
        BxmlTranslateContext ctx = BxmlTranslateContext.forMachine(m);
        Element q = sigma(m);
        Element body = node(q, "*[local-name()='Body']/*");
        HelperBuilder.FreeVars fv = HelperBuilder.freeVariables(
                List.of("ii"), HelperBuilder.INTERVAL_TEMPLATE_NAMES, ctx, body);
        HelperBuilder.IntervalBody ib =
                HelperBuilder.interval(body, List.of(), "ii", q, fv, Map.of(), true, ctx);
        assertEquals("(lo_1 + lo)", ib.lo());
        assertEquals("(lo_1 + hi)", ib.hi());
        assertEquals("(lo_1 + k)", ib.k());
        assertNull(ib.congrVar());
    }

    @Test
    void theGeneratedCallPassesTheFreeVariableByItsBName() throws Exception {
        Element m = machine();
        BxmlTranslateContext ctx = BxmlTranslateContext.forMachine(m)
                .withSigmaRegistry(new SigmaFunctionRegistry());
        String call = BxmlExpressionToAcsl.translate(sigma(m), ctx);
        // a guarda também é varrida: nn (limite) entra como parâmetro
        assertEquals("sigma_func01(lo, nn, 1, nn)", call);
        String block = ctx.sigmaRegistry().formatAxiomaticBlock();
        assertTrue(block.contains("logic integer sigma_func01(integer lo_1, integer nn, integer lo, integer hi)"), block);
        assertTrue(block.contains("((lo_1 + lo)) + (sigma_func01(lo_1, nn, lo + 1, hi))"), block);
    }

    @Test
    void aQuantifierInsideTheBodyRebindsTheName() throws Exception {
        Element m = machine();
        Element q = node(m, "//*[local-name()='Invariant']/*[local-name()='Quantified_Exp']");
        Element inner = node(q, ".//*[local-name()='Quantified_Pred']//*[local-name()='Exp_Comparison']/*[local-name()='Id']");
        Element outer = node(q, "*[local-name()='Body']/*[local-name()='Id']");
        HelperBuilder.Renames r = new HelperBuilder.Renames(q, Map.of("ii", "lo"));
        assertEquals("lo", r.of(outer));
        assertNull(r.of(inner));
        // fora do escopo: sem troca
        assertNull(new HelperBuilder.Renames(sigma(m), Map.of("ii", "lo")).of(outer));
    }

    @Test
    void domainParameterAvoidsTheDomOperator() throws Exception {
        Element m = machine();
        BxmlTranslateContext ctx = BxmlTranslateContext.forMachine(m);
        Element body = node(sigma(m), "*[local-name()='Body']/*");
        HelperBuilder.FreeVars fv = HelperBuilder.freeVariables(List.of("ii"), Set.of(), ctx, body);
        assertEquals("dom", HelperBuilder.domainParamName(body, fv));
        body.setAttribute("op", "dom");
        assertFalse("dom".equals(HelperBuilder.domainParamName(body, fv)));
    }
}
