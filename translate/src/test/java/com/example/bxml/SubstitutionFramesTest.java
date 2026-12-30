package com.example.bxml;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.example.acsl.AcslFileFormatter;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;
import org.xml.sax.InputSource;

/**
 * Valor inicial e frames nas substituições: {@code x:(P)} em paralelo, {@code SELECT} e {@code CHOICE}
 * dizem o que cada variável vale, também a que o ramo não altera. {@code xx}, {@code yy} são inteiras
 * e {@code ss} é um conjunto.
 */
class SubstitutionFramesTest {

    private static final String TYPES = "<TypeInfos><Type id='1'><Id value='INTEGER'/></Type>"
            + "<Type id='2'><Unary_Exp op='POW'><Id value='INTEGER'/></Unary_Exp></Type></TypeInfos>";

    private static final String XX = id("xx");
    private static final String YY = id("yy");
    private static final String OO = id("oo");
    private static final String ZERO = num(0);
    private static final String ONE = num(1);

    private static String id(String name) {
        return "<Id value='" + name + "' typref='" + ("ss".equals(name) ? 2 : 1) + "'/>";
    }

    private static String num(int n) {
        return "<Integer_Literal value='" + n + "' typref='1'/>";
    }

    private static String plusOne(String e) {
        return "<Binary_Exp op='+i' typref='1'>" + e + ONE + "</Binary_Exp>";
    }

    private static String cmp(String a, String op, String b) {
        return "<Exp_Comparison op='" + op + "'>" + a + b + "</Exp_Comparison>";
    }

    private static String assign(String v, String e) {
        return "<Assignement_Sub><Variables>" + v + "</Variables><Values>" + e + "</Values></Assignement_Sub>";
    }

    private static String such(String vars, String pred) {
        return "<Becomes_Such_That><Variables>" + vars + "</Variables><Pred>" + pred + "</Pred></Becomes_Such_That>";
    }

    private static String nary(String op, String... subs) {
        return "<Nary_Sub op='" + op + "'>" + String.join("", subs) + "</Nary_Sub>";
    }

    private static String ifThen(String cond, String then) {
        return "<If_Sub><Condition>" + cond + "</Condition><Then>" + then + "</Then></If_Sub>";
    }

    private static String when(String cond, String then) {
        return "<When><Condition>" + cond + "</Condition><Then>" + then + "</Then></When>";
    }

    private static String select(String whens, String otherwise) {
        return "<Select><When_Clauses>" + whens + "</When_Clauses>"
                + (otherwise == null ? "" : "<Else>" + otherwise + "</Else>") + "</Select>";
    }

    private static final String EMPTY_SS = assign(id("ss"), "<EmptySet typref='2'/>");

    /**
     * Os {@code ensures} do corpo {@code body} de uma operação com a saída {@code oo}, já com os
     * parênteses do formatador, como saem no contrato.
     */
    private static List<String> ensures(String body) throws Exception {
        String xml = "<Machine xmlns='https://www.atelierb.eu/Formats/bxml' name='M' type='abstraction'>"
                + "<Abstract_Variables>" + XX + YY + id("ss") + "</Abstract_Variables><Operations>"
                + "<Operation name='op'><Output_Parameters>" + OO + "</Output_Parameters><Body>" + body
                + "</Body></Operation></Operations>" + TYPES + "</Machine>";
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        Element m = f.newDocumentBuilder()
                .parse(new InputSource(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8))))
                .getDocumentElement();
        Element op = BxmlDomUtils.firstChildElement(BxmlDomUtils.firstChildElement(m, "Operations"), "Operation");
        List<String> out = new ArrayList<>();
        BxmlInitialisationTranslator.appendEnsuresFromBody(
                BxmlDomUtils.firstChildElement(op, "Body"), out, BxmlTranslateContext.forMachine(m));
        return out.stream().map(SubstitutionFramesTest::format).toList();
    }

    private static String format(String clause) {
        String text = AcslFileFormatter.formatAcsl(
                "function op:\ncontract:\n    ensures " + clause + ";\n", new ArrayList<>());
        return text.substring(text.indexOf("ensures") + 7, text.lastIndexOf(';')).trim().replaceAll("\\s+", " ");
    }

    // ---- x:(P)

    @Test
    void suchThatReadsTheInitialValueOfWhatChangesInParallel() throws Exception {
        assertEquals(List.of("yy == (\\old(xx) + 1)", "xx == 0"),
                ensures(nary("||", such(YY, cmp(YY, "=", plusOne(XX))), assign(XX, ZERO))));
    }

    @Test
    void suchThatOfAnOutputReadsTheInitialState() throws Exception {
        assertEquals(List.of("oo > \\old(xx)", "xx == 0"),
                ensures(nary("||", such(OO, cmp(OO, ">", XX)), assign(XX, ZERO))));
    }

    @Test
    void suchThatKeepsTheFinalValueOfItsOwnVariables() throws Exception {
        assertEquals(List.of("yy == (xx + 1)", "equals(ss, empty(INT))"),
                ensures(nary("||", such(XX + YY, cmp(YY, "=", plusOne(XX))), EMPTY_SS)));
        assertEquals(List.of("yy == (xx + 1)"), ensures(such(YY, cmp(YY, "=", plusOne(XX)))));
    }

    /** {@code yy$0} já é o valor inicial: um só {@code \old}. */
    @Test
    void initialValueOfTheOwnVariableIsNotWrappedTwice() throws Exception {
        String yy0 = "<Id value='yy' suffix='0' typref='1'/>";
        assertEquals(List.of("yy == (\\old(yy) + 1)", "xx == 0"),
                ensures(nary("||", such(YY, cmp(YY, "=", plusOne(yy0))), assign(XX, ZERO))));
    }

    @Test
    void suchThatInsideAConditionalStillReadsTheInitialState() throws Exception {
        assertEquals(List.of("(\\old(xx) > 0) ==> (yy > \\old(xx))", "!(\\old(xx) > 0) ==> (yy == \\old(yy))", "xx == 0"),
                ensures(nary("||", ifThen(cmp(XX, ">", ZERO), such(YY, cmp(YY, ">", XX))), assign(XX, ZERO))));
    }

    // ---- SELECT

    @Test
    void elseSkipKeepsTheState() throws Exception {
        assertEquals(List.of("(\\old(xx) > 0) ==> (xx == 0)", "!(\\old(xx) > 0) ==> (xx == \\old(xx))"),
                ensures(select(when(cmp(XX, ">", ZERO), assign(XX, ZERO)), "<Skip/>")));
    }

    @Test
    void eachBranchKeepsWhatOnlyAnotherOneChanges() throws Exception {
        assertEquals(List.of(
                        "(oo > 0) ==> (xx == 0)",
                        "(oo > 1) && !(oo > 0) ==> equals(ss, empty(INT))",
                        "(oo > 0) ==> equals(ss, \\old(ss))",
                        "(oo > 1) && !(oo > 0) ==> (xx == \\old(xx))"),
                ensures(select(when(cmp(OO, ">", ZERO), assign(XX, ZERO)) + when(cmp(OO, ">", ONE), EMPTY_SS), null)));
    }

    /** Uma saída não tem valor anterior; com as mesmas variáveis em todos os ramos, nenhum frame. */
    @Test
    void outputsAndSymmetricBranchesHaveNoFrame() throws Exception {
        assertEquals(List.of("(xx > 0) ==> (oo == 1)"),
                ensures(select(when(cmp(XX, ">", ZERO), assign(OO, ONE)), "<Skip/>")));
        assertEquals(List.of("(yy > 0) ==> (xx == 0)", "!(yy > 0) ==> (xx == 1)"),
                ensures(select(when(cmp(YY, ">", ZERO), assign(XX, ZERO)), assign(XX, ONE))));
    }

    @Test
    void aBranchReadsTheInitialValueOfWhatAnotherOneChanges() throws Exception {
        assertEquals(List.of("(\\old(xx) > 0) ==> (yy == \\old(xx))", "!(\\old(xx) > 0) ==> (xx == 0)",
                        "(\\old(xx) > 0) ==> (xx == \\old(xx))", "!(\\old(xx) > 0) ==> (yy == \\old(yy))"),
                ensures(select(when(cmp(XX, ">", ZERO), assign(YY, XX)), assign(XX, ZERO))));
        assertEquals(List.of("(yy == \\old(xx)) && (xx == \\old(xx)) || (xx == 0) && (yy == \\old(yy))"),
                ensures(nary("CHOICE", assign(YY, XX), assign(XX, ZERO))));
    }

    // ---- CHOICE

    @Test
    void eachChoiceKeepsWhatItDoesNotChange() throws Exception {
        assertEquals(List.of("(yy == 0) && (xx == \\old(xx)) || (xx == 0) && (yy == \\old(yy))"),
                ensures(nary("CHOICE", assign(YY, ZERO), assign(XX, ZERO))));
    }

    /** Sem o ramo {@code skip}, o contrato exigiria {@code xx == 0}. */
    @Test
    void skipIsAChoiceThatKeepsTheState() throws Exception {
        assertEquals(List.of("(xx == 0) || (xx == \\old(xx))"),
                ensures(nary("CHOICE", assign(XX, ZERO), "<Skip/>")));
        assertEquals(List.of("(oo == 0) || \\true"), ensures(nary("CHOICE", assign(OO, ZERO), "<Skip/>")));
    }

    @Test
    void choiceWithTheSameVariablesHasNoFrame() throws Exception {
        assertEquals(List.of("(xx == 0) || (xx == 1)"),
                ensures(nary("CHOICE", assign(XX, ZERO), assign(XX, ONE))));
    }

    /** A implicação do IF fica entre parênteses: {@code &&} e {@code ||} ligam mais que {@code ==>}. */
    @Test
    void conditionalInsideAChoiceIsParenthesized() throws Exception {
        assertEquals(List.of("((yy > 0) ==> (xx == 0)) && (!(yy > 0) ==> (xx == \\old(xx))) || (xx == 1)"),
                ensures(nary("CHOICE", ifThen(cmp(YY, ">", ZERO), assign(XX, ZERO)), assign(XX, ONE))));
    }

    // ---- succ, pred

    @Test
    void appliedSuccessorIsTheLibraryFunction() throws Exception {
        assertEquals(List.of("xx == succ(\\old(xx))", "yy == pred(\\old(yy))"),
                ensures(nary("||",
                        assign(XX, "<Unary_Exp op='succ' typref='1'>" + XX + "</Unary_Exp>"),
                        assign(YY, "<Unary_Exp op='pred' typref='1'>" + YY + "</Unary_Exp>"))));
    }
}
