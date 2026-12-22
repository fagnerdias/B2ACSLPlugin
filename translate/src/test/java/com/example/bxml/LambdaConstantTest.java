package com.example.bxml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;
import org.xml.sax.InputSource;

/**
 * {@link LambdaConstant} (eixo E7c): constante definida por lambda de valor BOOL reconhecida em
 * qualquer conjuntor de PROPERTIES, ligadores tipados pelo B; codomínio não BOOL não é constante
 * lambda.
 */
class LambdaConstantTest {

    /**
     * {@code CC = %(xx, bb).(xx : NAT & bb : BOOL | bool(xx > 0 & bb = TRUE))} e
     * {@code DD = %xx.(xx : NAT | xx + 1)}, conjuntores de um {@code &}.
     */
    private static final String XML =
            "<Machine xmlns='https://www.atelierb.eu/Formats/bxml' name='M' type='abstraction'>"
                    + "<Abstract_Constants><Id value='CC' typref='4'/><Id value='DD' typref='5'/></Abstract_Constants>"
                    + "<Properties><Nary_Pred op='&amp;'>"
                    // CC = %(xx, bb).(xx : NAT & bb : BOOL | bool(xx > 0 & bb = TRUE))
                    + "<Exp_Comparison op='='><Id value='CC' typref='4'/>"
                    + "<Quantified_Exp type='%' typref='4'><Variables><Id value='xx' typref='1'/><Id value='bb' typref='3'/></Variables>"
                    + "<Pred><Nary_Pred op='&amp;'>"
                    + "<Exp_Comparison op=':'><Id value='xx' typref='1'/><Id value='NAT' typref='2'/></Exp_Comparison>"
                    + "<Exp_Comparison op=':'><Id value='bb' typref='3'/><Id value='BOOL' typref='6'/></Exp_Comparison>"
                    + "</Nary_Pred></Pred>"
                    + "<Body><Boolean_Exp typref='3'><Nary_Pred op='&amp;'>"
                    + "<Exp_Comparison op='&gt;i'><Id value='xx' typref='1'/><Integer_Literal value='0' typref='1'/></Exp_Comparison>"
                    + "<Exp_Comparison op='='><Id value='bb' typref='3'/><Boolean_Literal value='TRUE' typref='3'/></Exp_Comparison>"
                    + "</Nary_Pred></Boolean_Exp></Body></Quantified_Exp></Exp_Comparison>"
                    // DD = %xx.(xx : NAT | xx + 1)
                    + "<Exp_Comparison op='='><Id value='DD' typref='5'/>"
                    + "<Quantified_Exp type='%' typref='5'><Variables><Id value='xx' typref='1'/></Variables>"
                    + "<Pred><Exp_Comparison op=':'><Id value='xx' typref='1'/><Id value='NAT' typref='2'/></Exp_Comparison></Pred>"
                    + "<Body><Binary_Exp op='+i' typref='1'><Id value='xx' typref='1'/><Integer_Literal value='1' typref='1'/>"
                    + "</Binary_Exp></Body></Quantified_Exp></Exp_Comparison>"
                    + "</Nary_Pred></Properties>"
                    // CC(3 |-> TRUE)
                    + "<Exprs><Binary_Exp op='(' typref='3' id='app'><Id value='CC' typref='4'/>"
                    + "<Binary_Exp op='|-&gt;' typref='7'><Integer_Literal value='3' typref='1'/>"
                    + "<Boolean_Literal value='TRUE' typref='3'/></Binary_Exp></Binary_Exp></Exprs>"
                    + "<TypeInfos>"
                    + "<Type id='1'><Id value='INTEGER'/></Type>"
                    + "<Type id='2'><Unary_Exp op='POW'><Id value='INTEGER'/></Unary_Exp></Type>"
                    + "<Type id='3'><Id value='BOOL'/></Type>"
                    + "<Type id='4'><Unary_Exp op='POW'><Binary_Exp op='*'><Binary_Exp op='*'><Id value='INTEGER'/>"
                    + "<Id value='BOOL'/></Binary_Exp><Id value='BOOL'/></Binary_Exp></Unary_Exp></Type>"
                    + "<Type id='5'><Unary_Exp op='POW'><Binary_Exp op='*'><Id value='INTEGER'/><Id value='INTEGER'/>"
                    + "</Binary_Exp></Unary_Exp></Type>"
                    + "<Type id='6'><Unary_Exp op='POW'><Id value='BOOL'/></Unary_Exp></Type>"
                    + "<Type id='7'><Binary_Exp op='*'><Id value='INTEGER'/><Id value='BOOL'/></Binary_Exp></Type>"
                    + "</TypeInfos>"
                    + "</Machine>";

    private static Element machine() throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        return f.newDocumentBuilder()
                .parse(new InputSource(new ByteArrayInputStream(XML.getBytes(StandardCharsets.UTF_8))))
                .getDocumentElement();
    }

    private static BxmlTranslateContext ctx(Element m) {
        return BxmlTranslateContext.forMachine(m).withLambdaRegistry(new LambdaFunctionRegistry());
    }

    @Test
    void onlyTheBoolValuedLambdaInAnyConjunctIsALambdaConstant() throws Exception {
        Element m = machine();
        Map<String, LambdaConstant> lcs = LambdaConstant.of(m);
        assertEquals(List.of("CC"), List.copyOf(lcs.keySet()));
        assertEquals(List.of("xx", "bb"), lcs.get("CC").boundNames());
        assertTrue(ctx(m).multiArgLambdaConstantNames().contains("CC"));
        assertFalse(ctx(m).multiArgLambdaConstantNames().contains("DD"));
    }

    @Test
    void declarationIsTypedByTheBoundVariables() throws Exception {
        Element m = machine();
        BxmlTranslateContext ctx = ctx(m);
        LambdaConstant cc = LambdaConstant.of(m).get("CC");
        assertEquals("logic boolean CC(integer xx, boolean bb)", cc.declaration("CC", ctx, UnaryOperator.identity()));
        String block = BxmlConstantsAndProperties.formatAbstractConstantsBlock(m, ctx);
        assertTrue(block.contains("logic boolean CC(integer xx, boolean bb);"), block);
        assertFalse(block.contains("logic boolean DD"), block);
    }

    @Test
    void definitionAndApplication() throws Exception {
        Element m = machine();
        BxmlTranslateContext ctx = ctx(m);
        String props = BxmlConstantsAndProperties.formatPropertiesBlock(m, ctx);
        assertTrue(props.contains("\\forall integer xx, boolean bb; CC(xx, bb) <==> lambda_func01(xx, bb)"), props);
        // DD (codomínio inteiro): igualdade ponto a ponto, não <==>
        assertTrue(props.contains("function_apply(DD, xx)"), props);
        Element app = (Element) m.getElementsByTagNameNS("*", "Exprs").item(0).getFirstChild();
        assertEquals("CC(3, \\true)", BxmlExpressionToAcsl.translate(app, ctx));
    }
}
