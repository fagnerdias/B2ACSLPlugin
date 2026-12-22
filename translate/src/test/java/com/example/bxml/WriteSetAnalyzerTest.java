package com.example.bxml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * Conjunto de escrita (eixo E4): {@link WriteSetAnalyzer} acha o que uma substituição escreve
 * (lado esquerdo até o Id mais à esquerda, saídas de chamada, operação local) e {@link
 * CalleeFrames} o que uma chamada acrescenta ao frame, resolvendo a operação pela cadeia
 * ({@code OperationRef}) e não pelo nome: P32, duas importadas irmãs com {@code reset}.
 */
class WriteSetAnalyzerTest {

    @TempDir Path dir;

    private static final String NS = "https://www.atelierb.eu/Formats/bxml";

    private void machine(String name, String type, String body) throws Exception {
        Files.writeString(dir.resolve(name + ".bxml"),
                "<Machine xmlns='" + NS + "' name='" + name + "' type='" + type + "'>" + body + "</Machine>",
                StandardCharsets.UTF_8);
    }

    private static String imports(String... names) {
        StringBuilder sb = new StringBuilder("<Imports>");
        for (String n : names) sb.append("<Referenced_Machine><Name>").append(n).append("</Name></Referenced_Machine>");
        return sb.append("</Imports>").toString();
    }

    private static String concrete(String v) {
        return "<Concrete_Variables><Id value='" + v + "' typref='0'/></Concrete_Variables>";
    }

    private static String assign(String lhs) {
        return "<Assignement_Sub><Variables>" + lhs + "</Variables><Values><Integer_Literal value='0'/></Values></Assignement_Sub>";
    }

    private static String id(String v) {
        return "<Id value='" + v + "'/>";
    }

    private static String call(String op, String... outputs) {
        StringBuilder sb = new StringBuilder("<Operation_Call><Name>" + id(op) + "</Name>");
        if (outputs.length > 0) {
            sb.append("<Output_Parameters>");
            for (String o : outputs) sb.append(id(o));
            sb.append("</Output_Parameters>");
        }
        return sb.append("</Operation_Call>").toString();
    }

    private static String seq(String... subs) {
        return "<Nary_Sub op=';'>" + String.join("", subs) + "</Nary_Sub>";
    }

    private static String op(String name, String body) {
        return "<Operation name='" + name + "'><Body>" + body + "</Body></Operation>";
    }

    private static String ops(String section, String... operations) {
        return "<" + section + ">" + String.join("", operations) + "</" + section + ">";
    }

    private static String skip() {
        return "<Skip/>";
    }

    /**
     * P32: Total_i IMPORTS Base, CntA; Base_i IMPORTS CntB; CntA e CntB com {@code reset}; Total_i
     * tem a operação local {@code lop} (chama reset) e um WHILE que chama tick e lop. Mid_i promove
     * o reset de CntB (Mid.reset é skip na abstração), visto por Raiz2_i.
     */
    private void p32() throws Exception {
        for (String c : List.of("CntA", "CntB")) {
            machine(c, "abstraction", concrete("cnt")
                    + ops("Operations", op("reset", assign(id("cnt"))), op("tick", assign(id("cnt")))));
            machine(c + "_i", "implementation", "<Abstraction>" + c + "</Abstraction>"
                    + ops("Operations", op("reset", assign(id("cnt"))), op("tick", assign(id("cnt")))));
        }
        machine("Base", "abstraction", concrete("total")
                + ops("Operations", op("b_incr", assign(id("total"))), op("b_zerar", assign(id("total")))));
        machine("Base_i", "implementation", "<Abstraction>Base</Abstraction>" + imports("CntB")
                + ops("Operations", op("b_incr", seq(assign(id("total")), call("reset"))),
                        op("b_zerar", assign(id("total")))));
        machine("Total", "abstraction", ops("Operations", op("zerar", skip()), op("incr", skip()), op("passo", skip())));
        machine("Total_i", "implementation", "<Abstraction>Total</Abstraction>" + imports("Base", "CntA")
                + ops("Local_Operations", op("lop", skip()))
                + ops("Operations",
                        op("zerar", seq(call("b_zerar"), call("reset"))),
                        op("incr", call("b_incr")),
                        op("passo", "<While><Condition/><Body>" + seq(call("tick"), call("lop")) + "</Body></While>"),
                        op("lop", call("reset")),
                        op("nada", call("inexistente"))));
        machine("Mid", "abstraction", ops("Operations", op("reset", skip())));
        machine("Mid_i", "implementation", "<Abstraction>Mid</Abstraction>" + imports("CntB")
                + "<Promotes><Promoted_Operation>reset</Promoted_Operation></Promotes>");
        machine("Raiz2", "abstraction", ops("Operations", op("go", skip())));
        machine("Raiz2_i", "implementation", "<Abstraction>Raiz2</Abstraction>" + imports("Mid")
                + ops("Operations", op("go", call("reset"))));
    }

    private Element body(String machine, String op) throws Exception {
        Element m = BxmlDocumentLoader.parseMachineElement(dir.resolve(machine + ".bxml"));
        NodeList list = m.getElementsByTagNameNS(NS, "Operation");
        Element found = null;
        for (int i = 0; i < list.getLength(); i++) {
            Element e = (Element) list.item(i);
            // a última com o nome: o corpo em OPERATIONS vem depois da declaração em LOCAL_OPERATIONS
            if (op.equals(e.getAttribute("name"))) found = e;
        }
        return BxmlDomUtils.firstChildElement(found, "Body");
    }

    @Test
    void sameNamedOperationsOfSiblingImportsKeepSeparateFrames() throws Exception {
        p32();
        CalleeFrames frames = CalleeFrames.forRoot("Total", dir);
        List<String> zerar = frames.ofCallsIn(body("Total_i", "zerar"));
        assertTrue(zerar.contains("Base__total"), zerar.toString());
        assertTrue(zerar.contains("CntA__cnt"), zerar.toString());
        assertFalse(zerar.contains("CntB__cnt"), "reset de Total_i é o de CntA: " + zerar);
    }

    @Test
    void calleeFrameIncludesWhatItsImplementationCalls() throws Exception {
        p32();
        List<String> incr = CalleeFrames.forRoot("Total", dir).ofCallsIn(body("Total_i", "incr"));
        // b_incr de Base escreve total e, pela implementação, o reset de CntB
        assertTrue(incr.containsAll(List.of("Base__total", "CntB__cnt")), incr.toString());
        assertFalse(incr.contains("CntA__cnt"), incr.toString());
    }

    @Test
    void localOperationCallingAnImportedOneCarriesItsFrameAlsoInsideALoop() throws Exception {
        p32();
        CalleeFrames frames = CalleeFrames.forRoot("Total", dir);
        List<String> passo = frames.ofCallsIn(body("Total_i", "passo"));
        assertEquals(List.of("CntA__cnt"), passo);
    }

    @Test
    void promotedOperationTakesTheFrameOfThePromotedOne() throws Exception {
        p32();
        List<String> go = CalleeFrames.forRoot("Raiz2", dir).ofCallsIn(body("Raiz2_i", "go"));
        assertEquals(List.of("CntB__cnt"), go);
    }

    @Test
    void unresolvedCallWarnsAndAddsNothing() throws Exception {
        p32();
        TranslationWarnings.reset();
        assertEquals(List.of(), CalleeFrames.forRoot("Total", dir).ofCallsIn(body("Total_i", "nada")));
        assertTrue(TranslationWarnings.all().stream().anyMatch(w -> w.contains("inexistente")),
                TranslationWarnings.all().toString());
    }

    @Test
    void leftSideIsTheLeftmostIdAndCallOutputsAndLocalOperationsAreWrites() throws Exception {
        p32();
        String recordField = "<Record_Field_Access>" + id("r") + id("f") + "</Record_Field_Access>";
        String override = "<Binary_Exp op='('>" + id("g") + id("x") + "</Binary_Exp>";
        machine("W", "abstraction", ops("Operations",
                op("w", "<While><Condition/><Body>" + seq(assign(recordField), assign(override), call("q", "out"))
                        + "</Body></While>")));
        Set<String> written = WriteSetAnalyzer.written(body("W", "w"), Set.of("r", "g", "out", "f", "x", "q"));
        assertEquals(Set.of("r", "g", "out"), written);
        // a operação local escreve pelo corpo dela: lop chama reset, sem estado próprio de Total
        assertEquals(Set.of(), CalleeFrames.forRoot("Total", dir).localStateWrites(
                (Element) body("Total_i", "passo").getElementsByTagNameNS(NS, "Operation_Call").item(1)));
    }
}
