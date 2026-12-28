package com.example.bxml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.AcslGenerator;
import com.example.model.Machine;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Invariantes das outras máquinas no contrato ({@link ExternalInvariants}): os das importadas são
 * requires e ensures; os das só vistas, requires; a INITIALISATION só tem ensures.
 */
class ExternalInvariantsTest {

    private static final Pattern CONTRACT =
            Pattern.compile("function (\\w+):\\s*contract:(.*?)(?=\\n\\s*function \\w+:|\\z)", Pattern.DOTALL);
    private static final Pattern CLAUSE =
            Pattern.compile("\\b(requires|ensures)\\s+(\\w+_invariant(?:_\\d+)?)\\s*;");

    @TempDir Path dir;

    private static String refs(String clause, String... names) {
        StringBuilder sb = new StringBuilder("<" + clause + ">");
        for (String n : names) {
            sb.append("<Referenced_Machine><Name>").append(n).append("</Name></Referenced_Machine>");
        }
        return sb.append("</").append(clause).append(">").toString();
    }

    private static String assign(String v) {
        return "<Assignement_Sub><Variables><Id value='" + v + "' typref='1'/></Variables>"
                + "<Values><Integer_Literal value='0' typref='1'/></Values></Assignement_Sub>";
    }

    /** VARIABLES v, INVARIANT v : NAT, INITIALISATION v := 0. */
    private static String state(String v, String clause) {
        return "<" + clause + "><Id value='" + v + "' typref='1'/></" + clause + ">"
                + "<Invariant><Exp_Comparison op=':'><Id value='" + v + "' typref='1'/>"
                + "<Id value='NAT' typref='2'/></Exp_Comparison></Invariant>"
                + "<Initialisation>" + assign(v) + "</Initialisation>";
    }

    private static String op(String clause, String name, String v) {
        return "<" + clause + "><Operation name='" + name + "'><Body>" + assign(v) + "</Body></Operation></"
                + clause + ">";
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

    private void dependency(String name, String links) throws Exception {
        machine(name, "abstraction", links + state("v" + name.toLowerCase(), "Concrete_Variables"));
    }

    /** M refinada por M_i, que tem {@code links} e a operação local {@code aux}. */
    private void root(String links) throws Exception {
        machine("M", "abstraction", state("vm", "Concrete_Variables") + op("Operations", "run", "vm"));
        machine("M_i", "implementation", "<Abstraction>M</Abstraction>" + links
                + "<Initialisation>" + assign("vm") + "</Initialisation>"
                + op("Local_Operations", "aux", "vm")
                + "<Operations><Operation name='run'><Body>" + assign("vm") + "</Body></Operation>"
                + "<Operation name='aux'><Body>" + assign("vm") + "</Body></Operation></Operations>");
    }

    private String generate() throws Exception {
        BxmlComponentGraph g = BxmlComponentGraph.fromBxmlDirectory(dir);
        Path bxml = dir.resolve("M.bxml");
        Path out = Files.createDirectories(dir.resolve("out"));
        return Files.readString(AcslGenerator.generateAcsl(new Machine("M"), bxml, out,
                List.of(dir.resolve("M_i.bxml")), Map.of(), Set.of(), g.seesGraph(), g.importsGraph())
                .orElseThrow());
    }

    /** Função → cláusulas de invariante na ordem do texto ("requires X", "ensures X"). */
    private static Map<String, List<String>> invariantClauses(String acsl) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        Matcher f = CONTRACT.matcher(acsl);
        while (f.find()) {
            List<String> clauses = new ArrayList<>();
            Matcher c = CLAUSE.matcher(f.group(2));
            while (c.find()) {
                clauses.add(c.group(1) + " " + c.group(2).replaceAll("_invariant(_\\d+)?$", ""));
            }
            out.put(f.group(1), clauses);
        }
        return out;
    }

    private void assertContracts(List<String> operation, List<String> initialisation) throws Exception {
        String acsl = generate();
        Map<String, List<String>> c = invariantClauses(acsl);
        assertEquals(operation, c.get("M__run"), acsl);
        assertEquals(operation, c.get("M__aux"), acsl);
        assertEquals(initialisation, c.get("M__INITIALISATION"), acsl);
    }

    private static List<String> list(String... s) {
        return Arrays.asList(s);
    }

    @Test
    void importedInvariantsAreRequiredAndEnsured() throws Exception {
        dependency("A", "");
        root(refs("Imports", "A"));
        assertContracts(
                list("requires M", "requires A", "ensures M", "ensures A"), list("ensures M", "ensures A"));
    }

    @Test
    void seenOnlyInvariantsAreOnlyRequired() throws Exception {
        dependency("S", "");
        root(refs("Sees", "S"));
        assertContracts(list("requires M", "requires S", "ensures M"), list("ensures M"));
    }

    @Test
    void importedAndSeenCountsAsImportedWithoutRepetition() throws Exception {
        dependency("S", "");
        dependency("A", refs("Sees", "S"));
        root(refs("Sees", "S") + refs("Imports", "A", "S"));
        assertContracts(
                list("requires M", "requires A", "requires S", "ensures M", "ensures A", "ensures S"),
                list("ensures M", "ensures A", "ensures S"));
    }

    @Test
    void importsAreTransitiveAndComeBeforeSeenMachines() throws Exception {
        dependency("S", "");
        dependency("B", "");
        dependency("A", "");
        machine("A_i", "implementation", "<Abstraction>A</Abstraction>" + refs("Imports", "B"));
        root(refs("Sees", "S") + refs("Imports", "A"));
        assertContracts(
                list("requires M", "requires A", "requires B", "requires S", "ensures M", "ensures A", "ensures B"),
                list("ensures M", "ensures A", "ensures B"));
    }

    @Test
    void machineWithoutDependenciesKeepsOnlyItsOwnInvariants() throws Exception {
        root("");
        assertContracts(list("requires M", "ensures M"), list("ensures M"));
    }

    @Test
    void namesAreNotRepeatedAndKeepTheirOrder() {
        ExternalInvariants e = new ExternalInvariants(list("A", "B", "A"), list("B", "S", "S"));
        assertEquals(list("A", "B"), e.imported());
        assertEquals(list("S"), e.seenOnly());
        assertEquals(list("M", "A", "B", "S"), e.requiresAfter(list("M")));
        assertEquals(list("M", "A", "B"), e.ensuresAfter(list("M")));
        assertEquals(list("B", "A"), e.ensuresAfter(list("B")));
        assertTrue(ExternalInvariants.NONE.ensuresAfter(list()).isEmpty());
    }
}
