package com.example.bxml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;
import org.xml.sax.InputSource;

/**
 * Construção sem tradução dentro de {@code seq(D)} ou de {@code {x | P}}: chega a quem monta a
 * unidade como marcador com o símbolo B, e nunca vira outro conjunto nem entra no axioma gerado.
 */
class UntranslatedPartsTest {

    private static final String TYPES = "<TypeInfos><Type id='1'><Id value='INTEGER'/></Type>"
            + "<Type id='2'><Unary_Exp op='POW'><Id value='INTEGER'/></Unary_Exp></Type>"
            + "<Type id='4'><Unary_Exp op='POW'><Binary_Exp op='*'><Id value='INTEGER'/><Id value='INTEGER'/>"
            + "</Binary_Exp></Unary_Exp></Type></TypeInfos>";

    private static Element machine(String predicate) throws Exception {
        String xml = "<Machine xmlns='https://www.atelierb.eu/Formats/bxml' name='M' type='abstraction'>"
                + "<Invariant>" + predicate + "</Invariant>" + TYPES + "</Machine>";
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        return f.newDocumentBuilder()
                .parse(new InputSource(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8))))
                .getDocumentElement();
    }

    private static String translate(Element m) {
        return BxmlPredicateToAcsl.translateInvariantContent(
                BxmlDomUtils.firstChildElement(m, "Invariant"), BxmlTranslateContext.forMachine(m));
    }

    private static String seqOf(String domain) throws Exception {
        return translate(machine("<Exp_Comparison op=':'><Id value='ss' typref='4'/><Unary_Exp op='seq'>" + domain
                + "</Unary_Exp></Exp_Comparison>"));
    }

    private static final String ONE = "<Integer_Literal value='1' typref='1'/>";

    @Test
    void untranslatedSequenceDomainIsNotNat() throws Exception {
        String t = seqOf("<Binary_Exp op='zz' typref='2'>" + ONE + ONE + "</Binary_Exp>");
        assertEquals(Set.of("zz"), Unsupported.reasons(t), t);
        assertEquals(Set.of("iseq"), Unsupported.reasons(seqOf("<Unary_Exp op='iseq'><Id value='NAT' typref='2'/></Unary_Exp>")));
    }

    @Test
    void setExpressionAsSequenceDomainIsTranslated() throws Exception {
        String t = seqOf("<Nary_Exp op='{' typref='2'>" + ONE + "</Nary_Exp>");
        assertFalse(Unsupported.in(t), t);
        assertTrue(t.contains("seq(singleton("), t);
    }

    @Test
    void untranslatedComprehensionIsNotDeclared() throws Exception {
        String x = "<Id value='xx' typref='1'/>";
        Element m = machine("<Exp_Comparison op='='><Id value='ss' typref='2'/><Quantified_Set typref='2'><Variables>" + x
                + "</Variables><Body><Exp_Comparison op='zz'>" + x + ONE + "</Exp_Comparison></Body></Quantified_Set>"
                + "</Exp_Comparison>");
        BxmlTranslateContext ctx = BxmlTranslateContext.forMachine(m);
        assertEquals(Set.of("zz"), Unsupported.reasons(translate(m)), translate(m));
        assertEquals("", BxmlComprehensionRegistry.fromMachine(m).formatAxiomaticBlock("M", ctx));
    }

    @Test
    void commentTextHasNoNestedComment() {
        String t = Unsupported.plain("SIGMA(jj).(" + Unsupported.marker("zz") + " | jj)");
        assertEquals("SIGMA(jj).(zz  | jj)", t);
    }
}
