package com.example.bxml;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.example.AcslGenerator;
import com.example.model.Machine;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Invariantes das máquinas importadas no {@code loop invariant} ({@link
 * CalleeFrames#invariantsKeptBy}): só os das que o corpo do laço altera, e das que elas importam.
 */
class CalleeFramesInvariantsTest {

    private static final Pattern LOOP_INVARIANT = Pattern.compile("loop invariant\\s+\\((.*)\\);");

    @TempDir Path dir;

    private static String refs(String clause, String... names) {
        StringBuilder sb = new StringBuilder("<" + clause + ">");
        for (String n : names) {
            sb.append("<Referenced_Machine><Name>").append(n).append("</Name></Referenced_Machine>");
        }
        return sb.append("</").append(clause).append(">").toString();
    }

    private static String id(String v) {
        return "<Id value='" + v + "' typref='1'/>";
    }

    private static String assign(String target, String value) {
        return "<Assignement_Sub><Variables>" + id(target) + "</Variables><Values>" + value
                + "</Values></Assignement_Sub>";
    }

    private static String zero(String v) {
        return assign(v, "<Integer_Literal value='0' typref='1'/>");
    }

    private static String call(String op) {
        return "<Operation_Call><Name>" + id(op) + "</Name></Operation_Call>";
    }

    private static String query(String op, String out) {
        return "<Operation_Call><Name>" + id(op) + "</Name><Output_Parameters>" + id(out)
                + "</Output_Parameters></Operation_Call>";
    }

    /** WHILE ii &lt;= 0 DO body INVARIANT ii : NAT VARIANT ii END. */
    private static String loop(String body) {
        return "<While><Condition><Exp_Comparison op='&lt;='>" + id("ii")
                + "<Integer_Literal value='0' typref='1'/></Exp_Comparison></Condition>"
                + "<Body><Nary_Sub op=';'>" + body + zero("ii") + "</Nary_Sub></Body>"
                + "<Invariant><Exp_Comparison op=':'>" + id("ii") + "<Id value='NAT' typref='2'/></Exp_Comparison>"
                + "</Invariant><Variant>" + id("ii") + "</Variant></While>";
    }

    private static String state(String v) {
        return "<Concrete_Variables>" + id(v) + "</Concrete_Variables><Invariant><Exp_Comparison op=':'>" + id(v)
                + "<Id value='NAT' typref='2'/></Exp_Comparison></Invariant>"
                + "<Initialisation>" + zero(v) + "</Initialisation>";
    }

    private static String op(String name, String body) {
        return "<Operation name='" + name + "'><Body>" + body + "</Body></Operation>";
    }

    private void machine(String name, String type, String body) throws Exception {
        Files.writeString(dir.resolve(name + ".bxml"),
                "<Machine xmlns='https://www.atelierb.eu/Formats/bxml' name='" + name + "' type='" + type + "'>"
                        + body
                        + "<TypeInfos><Type id='1'><Id value='INTEGER'/></Type>"
                        + "<Type id='2'><Unary_Exp op='POW'><Id value='INTEGER'/></Unary_Exp></Type></TypeInfos>"
                        + "</Machine>",
                StandardCharsets.UTF_8);
    }

    /** Máquina {@code n} com a variável {@code vn}, {@code set_n} (escreve) e {@code get_n} (consulta). */
    private void dependency(String n, String implementationLinks) throws Exception {
        String v = "v" + n.toLowerCase();
        String ops = "<Operations>" + op("set_" + n, zero(v))
                + "<Operation name='get_" + n + "'><Output_Parameters>" + id("rr") + "</Output_Parameters><Body>"
                + assign("rr", id(v)) + "</Body></Operation></Operations>";
        machine(n, "abstraction", state(v) + ops);
        machine(n + "_i", "implementation", "<Abstraction>" + n + "</Abstraction>" + implementationLinks
                + "<Initialisation>" + zero(v) + "</Initialisation>" + ops);
    }

    private String generate(String links, String initialisation, String run, String localOperations)
            throws Exception {
        machine("M", "abstraction", state("vm") + "<Operations>" + op("run", zero("vm")) + "</Operations>");
        machine("M_i", "implementation", "<Abstraction>M</Abstraction>" + links
                + "<Initialisation>" + initialisation + "</Initialisation>"
                + (localOperations.isEmpty() ? ""
                        : "<Local_Operations>" + op("aux", zero("vm")) + "</Local_Operations>")
                + "<Operations>" + op("run", run) + localOperations + "</Operations>");
        BxmlComponentGraph g = BxmlComponentGraph.fromBxmlDirectory(dir);
        Path out = Files.createDirectories(dir.resolve("out"));
        return Files.readString(AcslGenerator.generateAcsl(new Machine("M"), dir.resolve("M.bxml"), out,
                List.of(dir.resolve("M_i.bxml")), Map.of(), Set.of(), g.seesGraph(), g.importsGraph())
                .orElseThrow());
    }

    /** Os loop invariant da função, na ordem do texto. */
    private static List<String> loopInvariants(String acsl, String function) {
        int start = acsl.indexOf("function " + function + ":");
        int end = acsl.indexOf("function ", start + 1);
        Matcher m = LOOP_INVARIANT.matcher(acsl.substring(start, end < 0 ? acsl.length() : end));
        return m.results().map(r -> r.group(1).trim()).toList();
    }

    private void assertRunLoop(String links, String body, String... inherited) throws Exception {
        assertLoop(generate(links, zero("vm"), loop(body), ""), "M__run", inherited);
    }

    private static void assertLoop(String acsl, String function, String... inherited) {
        List<String> expected = new java.util.ArrayList<>(List.of("belongs(ii, NAT)"));
        expected.addAll(List.of(inherited));
        assertEquals(expected, loopInvariants(acsl, function), acsl);
    }

    @Test
    void loopThatChangesAnImportedMachineKeepsItsInvariants() throws Exception {
        dependency("A", "");
        assertRunLoop(refs("Imports", "A"), call("set_A"), "A_invariant");
    }

    @Test
    void onlyTheMachinesTheLoopChangesInTheOrderOfTheRequires() throws Exception {
        dependency("A", "");
        dependency("B", "");
        dependency("C", "");
        assertRunLoop(refs("Imports", "A", "B", "C"), call("set_C") + query("get_B", "vm") + call("set_A"),
                "A_invariant", "C_invariant");
    }

    @Test
    void queriesChangeNothing() throws Exception {
        dependency("A", "");
        assertRunLoop(refs("Imports", "A"), query("get_A", "vm"));
    }

    @Test
    void importsOfTheChangedMachineAreIncluded() throws Exception {
        dependency("B", "");
        dependency("A", refs("Imports", "B"));
        assertRunLoop(refs("Imports", "A"), call("set_A"), "A_invariant", "B_invariant");
    }

    /** set_B não garante o invariante de A, que importa B: só entra o que a operação chamada garante. */
    @Test
    void importersOfTheChangedMachineAreNot() throws Exception {
        dependency("B", "");
        dependency("A", refs("Imports", "B"));
        assertRunLoop(refs("Imports", "A", "B"), call("set_B"), "B_invariant");
    }

    @Test
    void callsMadeByALocalOperationCount() throws Exception {
        dependency("A", "");
        String acsl = generate(refs("Imports", "A"), zero("vm"), loop(call("aux")), op("aux", call("set_A")));
        assertLoop(acsl, "M__run", "A_invariant");
    }

    @Test
    void seenMachineIsOnlyRead() throws Exception {
        dependency("S", "");
        assertRunLoop(refs("Sees", "S"), query("get_S", "vm"));
    }

    @Test
    void loopOfTheInitialisation() throws Exception {
        dependency("A", "");
        String acsl = generate(refs("Imports", "A"), loop(call("set_A")), zero("vm"), "");
        assertLoop(acsl, "M__INITIALISATION", "A_invariant");
    }

    @Test
    void loopWithoutCallsKeepsOnlyTheInvariantWrittenInB() throws Exception {
        dependency("A", "");
        assertRunLoop(refs("Imports", "A"), zero("vm"));
    }
}
