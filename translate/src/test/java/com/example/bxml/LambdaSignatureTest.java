package com.example.bxml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathFactory;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;
import org.xml.sax.InputSource;

/**
 * {@link LambdaSignature} e as formas da lambda (eixo E7b): tipos pelo {@code typref POW(D*R)},
 * nunca um {@code integer} fixo; {@code %} como operando é um termo de relação; o valor do corpo
 * segue a forma de {@code R}.
 */
class LambdaSignatureTest {

    private static final String BOOL_INT = "<Unary_Exp op='POW'><Binary_Exp op='*'><Id value='BOOL'/>"
            + "<Id value='INTEGER'/></Binary_Exp></Unary_Exp>";

    /**
     * {@code %b.(b : BOOL | 0)}, {@code dom(%x.(x : NAT | x + 1))},
     * {@code %x.(x : NAT | {x})}, {@code %xx.(xx : 1..3 | %yy.(yy : 1..2 | yy))} e
     * {@code SIGMA(ii).(ii : 1..nn | ss(ii))} com {@code ss : seq(INTEGER)}.
     */
    private static final String XML =
            "<Machine xmlns='https://www.atelierb.eu/Formats/bxml' name='M' type='abstraction'>"
                    + "<Exps>"
                    // %b.(b : BOOL | 0)
                    + "<Quantified_Exp type='%' typref='4' id='boolLambda'><Variables><Id value='b' typref='3'/></Variables>"
                    + "<Pred><Exp_Comparison op=':'><Id value='b' typref='3'/><Id value='BOOL' typref='5'/></Exp_Comparison></Pred>"
                    + "<Body><Integer_Literal value='0' typref='1'/></Body></Quantified_Exp>"
                    // dom(%x.(x : NAT | x + 1))
                    + "<Unary_Exp op='dom' typref='2' id='domLambda'>"
                    + "<Quantified_Exp type='%' typref='6'><Variables><Id value='x' typref='1'/></Variables>"
                    + "<Pred><Exp_Comparison op=':'><Id value='x' typref='1'/><Id value='NAT' typref='2'/></Exp_Comparison></Pred>"
                    + "<Body><Binary_Exp op='+i' typref='1'><Id value='x' typref='1'/><Integer_Literal value='1' typref='1'/>"
                    + "</Binary_Exp></Body></Quantified_Exp></Unary_Exp>"
                    // %x.(x : NAT | {x})
                    + "<Quantified_Exp type='%' typref='7' id='setLambda'><Variables><Id value='x' typref='1'/></Variables>"
                    + "<Pred><Exp_Comparison op=':'><Id value='x' typref='1'/><Id value='NAT' typref='2'/></Exp_Comparison></Pred>"
                    + "<Body><Nary_Exp op='{' typref='2'><Id value='x' typref='1'/></Nary_Exp></Body></Quantified_Exp>"
                    // %xx.(xx : 1..3 | %yy.(yy : 1..2 | yy))
                    + "<Quantified_Exp type='%' typref='8' id='seqOfSeq'><Variables><Id value='xx' typref='1'/></Variables>"
                    + "<Pred><Exp_Comparison op=':'><Id value='xx' typref='1'/>"
                    + "<Binary_Exp op='..' typref='2'><Integer_Literal value='1' typref='1'/><Integer_Literal value='3' typref='1'/>"
                    + "</Binary_Exp></Exp_Comparison></Pred>"
                    + "<Body><Quantified_Exp type='%' typref='6'><Variables><Id value='yy' typref='1'/></Variables>"
                    + "<Pred><Exp_Comparison op=':'><Id value='yy' typref='1'/>"
                    + "<Binary_Exp op='..' typref='2'><Integer_Literal value='1' typref='1'/><Integer_Literal value='2' typref='1'/>"
                    + "</Binary_Exp></Exp_Comparison></Pred>"
                    + "<Body><Id value='yy' typref='1'/></Body></Quantified_Exp></Body></Quantified_Exp>"
                    // SIGMA(ii).(ii : 1..nn | ss(ii))
                    + "<Quantified_Exp type='iSIGMA' typref='1' id='seqSigma'><Variables><Id value='ii' typref='1'/></Variables>"
                    + "<Pred><Exp_Comparison op=':'><Id value='ii' typref='1'/>"
                    + "<Binary_Exp op='..' typref='2'><Integer_Literal value='1' typref='1'/><Id value='nn' typref='1'/>"
                    + "</Binary_Exp></Exp_Comparison></Pred>"
                    + "<Body><Binary_Exp op='(' typref='1'><Id value='ss' typref='6'/><Id value='ii' typref='1'/></Binary_Exp>"
                    + "</Body></Quantified_Exp>"
                    + "</Exps>"
                    + "<TypeInfos>"
                    + "<Type id='1'><Id value='INTEGER'/></Type>"
                    + "<Type id='2'><Unary_Exp op='POW'><Id value='INTEGER'/></Unary_Exp></Type>"
                    + "<Type id='3'><Id value='BOOL'/></Type>"
                    + "<Type id='4'>" + BOOL_INT + "</Type>"
                    + "<Type id='5'><Unary_Exp op='POW'><Id value='BOOL'/></Unary_Exp></Type>"
                    + "<Type id='6'><Unary_Exp op='POW'><Binary_Exp op='*'><Id value='INTEGER'/><Id value='INTEGER'/>"
                    + "</Binary_Exp></Unary_Exp></Type>"
                    + "<Type id='7'><Unary_Exp op='POW'><Binary_Exp op='*'><Id value='INTEGER'/>"
                    + "<Unary_Exp op='POW'><Id value='INTEGER'/></Unary_Exp></Binary_Exp></Unary_Exp></Type>"
                    + "<Type id='8'><Unary_Exp op='POW'><Binary_Exp op='*'><Id value='INTEGER'/>"
                    + "<Unary_Exp op='POW'><Binary_Exp op='*'><Id value='INTEGER'/><Id value='INTEGER'/></Binary_Exp>"
                    + "</Unary_Exp></Binary_Exp></Unary_Exp></Type>"
                    + "</TypeInfos>"
                    + "</Machine>";

    private static Element machine() throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        return f.newDocumentBuilder()
                .parse(new InputSource(new ByteArrayInputStream(XML.getBytes(StandardCharsets.UTF_8))))
                .getDocumentElement();
    }

    private static Element byId(Element m, String id) throws Exception {
        return (Element) XPathFactory.newInstance().newXPath()
                .evaluate("//*[@id='" + id + "']", m, XPathConstants.NODE);
    }

    private static Element child(Element e, String name) {
        return BxmlExpressionToAcsl.firstExpChild(BxmlExpressionToAcsl.childByLocalName(e, name));
    }

    private static BxmlTranslateContext ctx(Element m) {
        return BxmlTranslateContext.forMachine(m)
                .withLambdaRegistry(new LambdaFunctionRegistry())
                .withSigmaRegistry(new SigmaFunctionRegistry());
    }

    @Test
    void boolBoundVariableIsTypedByItsBType() throws Exception {
        Element m = machine();
        BxmlTranslateContext ctx = ctx(m);
        Element lambda = byId(m, "boolLambda");
        Element bound = (Element) lambda.getElementsByTagNameNS("*", "Id").item(0);
        LambdaSignature sig =
                LambdaSignature.of(lambda, List.of(bound), child(lambda, "Pred"), child(lambda, "Body"), ctx);
        assertEquals(List.of("boolean"), sig.boundTypes());
        assertEquals("integer", sig.rangeType());
        assertFalse(LambdaSignature.rangeIsSet(lambda, ctx));
        // como operando: termo de relação com o ligador boolean
        assertEquals("lambda_func01", BxmlExpressionToAcsl.translate(lambda, ctx));
        String block = ctx.lambdaRegistry().formatAxiomaticBlock();
        assertTrue(block.contains("\\forall boolean b, integer y;"), block);
        assertFalse(block.contains("integer b"), block);
    }

    @Test
    void lambdaUnderDomIsARelationTerm() throws Exception {
        Element m = machine();
        BxmlTranslateContext ctx = ctx(m);
        assertEquals("dom(lambda_func01)", BxmlExpressionToAcsl.translate(byId(m, "domLambda"), ctx));
        String block = ctx.lambdaRegistry().formatAxiomaticBlock();
        // nenhuma variável livre: termo sem parênteses, pertinência no axioma
        assertTrue(block.contains("> lambda_func01;"), block);
        assertTrue(block.contains("belongs(couple(x, y), lambda_func01) <==>"), block);
        assertTrue(block.contains("(y == (x + 1))"), block);
    }

    @Test
    void setValuedRangeComparesWithEquals() throws Exception {
        Element m = machine();
        BxmlTranslateContext ctx = ctx(m);
        Element lambda = byId(m, "setLambda");
        assertTrue(LambdaSignature.rangeIsSet(lambda, ctx));
        assertEquals("Set<integer>", LambdaSignature.rangeOf(lambda, ctx));
        BxmlExpressionToAcsl.translate(lambda, ctx);
        String block = ctx.lambdaRegistry().formatAxiomaticBlock();
        assertTrue(block.contains("Set<integer> y;"), block);
        assertTrue(block.contains("equals(y, "), block);
    }

    @Test
    void sequenceBodyInARelationRangeIsCoercedToItsRelation() throws Exception {
        Element m = machine();
        BxmlTranslateContext ctx = ctx(m);
        Element lambda = byId(m, "seqOfSeq");
        assertTrue(ExpressionSort.of(lambda, ctx).isList());
        BxmlExpressionToAcsl.translate(lambda, ctx);
        String block = ctx.lambdaRegistry().formatAxiomaticBlock();
        // elementos: a relação de cada sequência interna, como o typref POW(INTEGER*POW(INTEGER*INTEGER)) diz
        assertTrue(block.contains("\\list<Relation<integer,integer>>"), block);
        assertTrue(block.contains("[| list_to_function(lambda_func01("), block);
    }

    @Test
    void sequenceParameterInsideSigmaIsAListParameter() throws Exception {
        Element m = machine();
        BxmlTranslateContext ctx = ctx(m).toBuilder()
                .variableLogicTypes(Map.of("ss", "\\list<integer>", "nn", "integer"))
                .kinds(List.of("ss", "nn"), BxmlTranslateContext.NameKind.LOCAL)
                .build();
        String call = BxmlExpressionToAcsl.translate(byId(m, "seqSigma"), ctx);
        assertTrue(call.startsWith("sigma_func01(ss, nn, "), call);
        String block = ctx.sigmaRegistry().formatAxiomaticBlock();
        assertTrue(block.contains("\\list<integer> ss"), block);
        assertTrue(block.contains("\\nth(ss, "), block);
        // uma sequência não é função de B aplicada: sem lema de congruência
        assertFalse(block.contains("_congr"), block);
    }
}
