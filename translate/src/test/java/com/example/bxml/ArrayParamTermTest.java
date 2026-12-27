package com.example.bxml;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
 * Parâmetro de entrada array C ({@code p : lo..hi --> R} na pré-condição): num termo lógico o
 * {@code Id} dele sai {@code array_to_function_*((T*)(p), len)}, decidido no próprio {@code Id}
 * (eixo E6e), e não por regex sobre o texto já gerado. Com domínio produto {@code D1 * D2} (tabela
 * 2D, C {@code T p[][N]}): {@code array2d_to_relation_*((T*)(p), linhas, colunas)}.
 */
class ArrayParamTermTest {

    private static final String XML =
            "<Machine xmlns='https://www.atelierb.eu/Formats/bxml' name='M' type='abstraction'>"
                    + "<Operations><Operation name='op'>"
                    + "<Input_Parameters><Id value='tt' typref='4'/><Id value='bb' typref='5'/>"
                    + "<Id value='nn' typref='1'/><Id value='gg' typref='8'/><Id value='hh' typref='10'/></Input_Parameters>"
                    + "<Precondition><Nary_Pred op='&amp;'>"
                    + "<Exp_Comparison op=':'><Id value='tt' typref='4'/>"
                    + "<Binary_Exp op='--&gt;' typref='6'><Binary_Exp op='..' typref='2'>"
                    + "<Integer_Literal value='0' typref='1'/><Integer_Literal value='9' typref='1'/></Binary_Exp>"
                    + "<Id value='INTEGER' typref='2'/></Binary_Exp></Exp_Comparison>"
                    + "<Exp_Comparison op=':'><Id value='bb' typref='5'/>"
                    + "<Binary_Exp op='--&gt;' typref='7'><Binary_Exp op='..' typref='2'>"
                    + "<Integer_Literal value='0' typref='1'/><Integer_Literal value='4' typref='1'/></Binary_Exp>"
                    + "<Id value='BOOL' typref='3'/></Binary_Exp></Exp_Comparison>"
                    + "<Exp_Comparison op=':'><Id value='nn' typref='1'/><Id value='INTEGER' typref='2'/></Exp_Comparison>"
                    // gg : (0..4)*(0..2) --> BOOL (tabela 2D, C bool gg[][3])
                    + "<Exp_Comparison op=':'><Id value='gg' typref='8'/>"
                    + "<Binary_Exp op='--&gt;' typref='9'><Binary_Exp op='*s' typref='4'>"
                    + "<Binary_Exp op='..' typref='2'><Integer_Literal value='0' typref='1'/><Integer_Literal value='4' typref='1'/></Binary_Exp>" + "<Binary_Exp op='..' typref='2'><Integer_Literal value='0' typref='1'/><Integer_Literal value='2' typref='1'/></Binary_Exp></Binary_Exp>"
                    + "<Id value='BOOL' typref='3'/></Binary_Exp></Exp_Comparison>"
                    // hh : (0..1)*(0..1)*(0..1) --> INTEGER (3D: a biblioteca não lê)
                    + "<Exp_Comparison op=':'><Id value='hh' typref='10'/>"
                    + "<Binary_Exp op='--&gt;' typref='11'><Binary_Exp op='*s'><Binary_Exp op='*s' typref='4'>"
                    + "<Binary_Exp op='..' typref='2'><Integer_Literal value='0' typref='1'/><Integer_Literal value='1' typref='1'/></Binary_Exp>" + "<Binary_Exp op='..' typref='2'><Integer_Literal value='0' typref='1'/><Integer_Literal value='1' typref='1'/></Binary_Exp></Binary_Exp>"
                    + "<Binary_Exp op='..' typref='2'><Integer_Literal value='0' typref='1'/><Integer_Literal value='1' typref='1'/></Binary_Exp></Binary_Exp>"
                    + "<Id value='INTEGER' typref='2'/></Binary_Exp></Exp_Comparison>"
                    + "</Nary_Pred></Precondition>"
                    + "<Body><Skip/></Body>"
                    + "</Operation></Operations>"
                    + "<TypeInfos>"
                    + "<Type id='0'><Id value='BOOL'/></Type>"
                    + "<Type id='1'><Id value='INTEGER'/></Type>"
                    + "<Type id='2'><Unary_Exp op='POW'><Id value='INTEGER'/></Unary_Exp></Type>"
                    + "<Type id='3'><Unary_Exp op='POW'><Id value='BOOL'/></Unary_Exp></Type>"
                    + "<Type id='4'><Unary_Exp op='POW'><Binary_Exp op='*'><Id value='INTEGER'/>"
                    + "<Id value='INTEGER'/></Binary_Exp></Unary_Exp></Type>"
                    + "<Type id='5'><Unary_Exp op='POW'><Binary_Exp op='*'><Id value='INTEGER'/>"
                    + "<Id value='BOOL'/></Binary_Exp></Unary_Exp></Type>"
                    + "<Type id='6'><Unary_Exp op='POW'><Unary_Exp op='POW'><Binary_Exp op='*'>"
                    + "<Id value='INTEGER'/><Id value='INTEGER'/></Binary_Exp></Unary_Exp></Unary_Exp></Type>"
                    + "<Type id='7'><Unary_Exp op='POW'><Unary_Exp op='POW'><Binary_Exp op='*'>"
                    + "<Id value='INTEGER'/><Id value='BOOL'/></Binary_Exp></Unary_Exp></Unary_Exp></Type>"
                    + "<Type id='8'><Unary_Exp op='POW'><Binary_Exp op='*'><Binary_Exp op='*'><Id value='INTEGER'/>"
                    + "<Id value='INTEGER'/></Binary_Exp><Id value='BOOL'/></Binary_Exp></Unary_Exp></Type>"
                    + "<Type id='9'><Unary_Exp op='POW'><Unary_Exp op='POW'><Binary_Exp op='*'><Binary_Exp op='*'>"
                    + "<Id value='INTEGER'/><Id value='INTEGER'/></Binary_Exp><Id value='BOOL'/></Binary_Exp>"
                    + "</Unary_Exp></Unary_Exp></Type>"
                    + "<Type id='10'><Unary_Exp op='POW'><Binary_Exp op='*'><Binary_Exp op='*'><Binary_Exp op='*'>"
                    + "<Id value='INTEGER'/><Id value='INTEGER'/></Binary_Exp><Id value='INTEGER'/></Binary_Exp>"
                    + "<Id value='INTEGER'/></Binary_Exp></Unary_Exp></Type>"
                    + "<Type id='11'><Unary_Exp op='POW'><Unary_Exp op='POW'><Binary_Exp op='*'><Binary_Exp op='*'>"
                    + "<Binary_Exp op='*'><Id value='INTEGER'/><Id value='INTEGER'/></Binary_Exp><Id value='INTEGER'/>"
                    + "</Binary_Exp><Id value='INTEGER'/></Binary_Exp></Unary_Exp></Unary_Exp></Type>"
                    + "</TypeInfos>"
                    + "</Machine>";

    private static Element machine() throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        return f.newDocumentBuilder()
                .parse(new InputSource(new ByteArrayInputStream(XML.getBytes(StandardCharsets.UTF_8))))
                .getDocumentElement();
    }

    /** O {@code Id} {@code name} usado na pré-condição (lado esquerdo do {@code :}). */
    private static Element use(Element m, String name) throws Exception {
        return (Element) XPathFactory.newInstance().newXPath().evaluate(
                "//*[local-name()='Precondition']//*[local-name()='Exp_Comparison']/*[local-name()='Id' and @value='"
                        + name + "']",
                m, XPathConstants.NODE);
    }

    private static Element operation(Element m) throws Exception {
        return (Element) XPathFactory.newInstance().newXPath().evaluate(
                "//*[local-name()='Operation']", m, XPathConstants.NODE);
    }

    @Test
    void lengthAndCodomainComeFromThePrecondition() throws Exception {
        Element m = machine();
        BxmlTranslateContext ctx = BxmlTranslateContext.forMachine(m);
        Map<String, BxmlOperationsTranslator.ArrayFunctionParamInfo> arrays =
                BxmlOperationsTranslator.inferArrayFunctionParamLengths(operation(m), ctx);
        assertEquals(java.util.Set.of("tt", "bb", "gg"), arrays.keySet());
        assertEquals("array_to_function_int((int*)(tt), " + arrays.get("tt").dimensionLengths().get(0) + ")",
                arrays.get("tt").wrap("tt"));
        assertEquals("array_to_function_bool((_Bool*)(bb), " + arrays.get("bb").dimensionLengths().get(0) + ")",
                arrays.get("bb").wrap("bb"));
    }

    @Test
    void aTwoDimensionalInputIsReadByArray2dToRelation() throws Exception {
        Element m = machine();
        TranslationWarnings.reset();
        Map<String, BxmlOperationsTranslator.ArrayFunctionParamInfo> arrays =
                BxmlOperationsTranslator.inferArrayFunctionParamLengths(operation(m), BxmlTranslateContext.forMachine(m));
        BxmlOperationsTranslator.ArrayFunctionParamInfo gg = arrays.get("gg");
        // linhas = 0..4 (o mesmo comprimento do bb de uma dimensão), colunas = 0..2
        assertEquals(2, gg.dimensionLengths().size());
        assertEquals(arrays.get("bb").dimensionLengths().get(0), gg.dimensionLengths().get(0));
        assertEquals("array2d_to_relation_bool((_Bool*)(gg), " + gg.dimensionLengths().get(0) + ", "
                + gg.dimensionLengths().get(1) + ")", gg.wrap("gg"));
        // na chamada ghost: o C passa _Bool (*)[3], o predicado declara _Bool *
        assertEquals("(_Bool*)(gg)", gg.pointerCast("gg"));
        // 3 dimensões: sem leitura na biblioteca, WARNING e o parâmetro fica cru
        assertEquals(null, arrays.get("hh"));
        assertTrue(TranslationWarnings.all().stream().anyMatch(w -> w.contains("hh") && w.contains("3 dimensions")));
    }

    @Test
    void theIdOfAnArrayInputIsTheFunction() throws Exception {
        Element m = machine();
        BxmlTranslateContext base = BxmlTranslateContext.forMachine(m);
        BxmlTranslateContext ctx =
                base.withArrayParams(BxmlOperationsTranslator.inferArrayFunctionParamLengths(operation(m), base));
        String tt = ctx.arrayParams().get("tt").wrap("tt");
        assertEquals(tt, BxmlExpressionToAcsl.translate(use(m, "tt"), ctx));
        // escalar: sem troca
        assertEquals("nn", BxmlExpressionToAcsl.translate(use(m, "nn"), ctx));
        // sem o mapa (outra operação): o ponteiro
        assertEquals("tt", BxmlExpressionToAcsl.translate(use(m, "tt"), base));
        // argumento de helper no ponto de chamada: a mesma função
        assertEquals(tt, ctx.helperArg("tt"));
    }

    @Test
    void insideAHelperBodyTheParameterIsAlreadyLogical() throws Exception {
        Element m = machine();
        BxmlTranslateContext base = BxmlTranslateContext.forMachine(m);
        BxmlTranslateContext helper =
                base.withArrayParams(BxmlOperationsTranslator.inferArrayFunctionParamLengths(operation(m), base))
                        .withScopeKind(BxmlAnnotationScope.Kind.HELPER_BODY);
        assertEquals("tt", BxmlExpressionToAcsl.translate(use(m, "tt"), helper));
        assertEquals("tt", helper.helperArg("tt"));
    }

    /** Os vetores de entrada são legíveis e separados do que a operação escreve, e não entre si. */
    @Test
    void inputArraysAreReadableAndSeparatedFromWhatTheOperationWrites() throws Exception {
        Element m = machine();
        Map<String, BxmlOperationsTranslator.ArrayFunctionParamInfo> arrays =
                BxmlOperationsTranslator.inferArrayFunctionParamLengths(operation(m), BxmlTranslateContext.forMachine(m));
        assertEquals(
                List.of(
                        "\\valid_read(tt + (0 .. 9))",
                        "\\valid_read(bb + (0 .. 4))",
                        "\\valid_read(&gg[0 .. 4][0 .. 2])",
                        "\\separated(rr, tt + (0 .. 9))",
                        "\\separated(oo + (0 .. 7), tt + (0 .. 9))",
                        "\\separated(tt + (0 .. 9), M__arr + (0 .. 3))",
                        "\\separated(rr, bb + (0 .. 4))",
                        "\\separated(oo + (0 .. 7), bb + (0 .. 4))",
                        "\\separated(bb + (0 .. 4), M__arr + (0 .. 3))",
                        "\\separated(rr, &gg[0 .. 4][0 .. 2])",
                        "\\separated(oo + (0 .. 7), &gg[0 .. 4][0 .. 2])",
                        "\\separated(&gg[0 .. 4][0 .. 2], M__arr + (0 .. 3))"),
                BxmlOperationsTranslator.inputArrayMemoryRequires(
                        operation(m), arrays, List.of("rr", "oo"), Map.of("oo", "7"),
                        List.of("*rr", "M__arr[0 .. 3]")));
    }

    @Test
    void anOperationWithoutInputArraysGetsNoMemoryClause() throws Exception {
        assertEquals(
                List.of(),
                BxmlOperationsTranslator.inputArrayMemoryRequires(
                        operation(machine()), Map.of(), List.of("rr"), Map.of(), List.of("M__arr[0 .. 3]")));
    }

    @Test
    void writtenGlobalsAreBlocksAndTheRestOfTheFrameIsLeftOut() {
        assertEquals(
                List.of("M__arr + (0 .. 3)", "&M__tab[0 .. 3][0 .. n]", "&M__count"),
                ConcreteAssignTargetResolver.toWrittenGlobalBlocks(List.of(
                        "*rr", "M__arr[0 .. 3]", "M__tab[0 .. 3][0 .. n]", "M__count", "M__unknown[..]",
                        "ghost_M__v", "__fc_random_counter")));
    }
}
