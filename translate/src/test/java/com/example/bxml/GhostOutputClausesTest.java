package com.example.bxml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** O {@code ensures} da função ghost não garante o valor das saídas ({@link GhostOutputClauses}). */
class GhostOutputClausesTest {

    private static final List<String> NOTHING = List.of();

    private static GhostOutputClauses.Contract separate(
            List<String> outputs, List<String> state, String... ensures) {
        return GhostOutputClauses.separate(List.of(ensures), outputs, state, NOTHING);
    }

    private static void assertContract(
            GhostOutputClauses.Contract c, List<String> requires, List<String> ensures) {
        assertEquals(requires, c.requires());
        assertEquals(ensures, c.ensures());
        assertEquals(NOTHING, c.notSeparated());
    }

    // ---- caso A

    @Test
    void clauseAboutTheOutputAloneLeavesTheGhost() {
        assertContract(
                separate(List.of("rr"), List.of("dummy_ultimo"),
                        "*rr == (aa + bb)", "dummy_ultimo == (aa + bb)"),
                NOTHING, List.of("dummy_ultimo == (aa + bb)"));
    }

    @Test
    void outputUnderAGuardOnTheInitialStateLeavesTheGhost() {
        String frame = "dlib_belongs(vaga, \\old(dummy_ocupadas)) ==> dlib_equals(dummy_ocupadas, \\old(dummy_ocupadas))";
        assertContract(
                separate(List.of("ok"), List.of("dummy_ocupadas"),
                        "dlib_belongs(vaga, \\old(dummy_ocupadas)) ==> ((*ok != 0) == \\false)", frame),
                NOTHING, List.of(frame));
    }

    /** P10 retirar: a cláusula de vv lê pilha sem \old, mas quem define pilha é a outra. */
    @Test
    void outputClauseThatOnlyReadsTheFinalStateLeavesTheGhost() {
        assertContract(
                separate(List.of("vv"), List.of("dummy_pilha"),
                        "dlib_belongs(*vv, dlib_INT) && dlib_belongs(dlib_couple(\\length(dummy_pilha), (integer)*vv),"
                                + " dlib_list_to_function(dummy_pilha))",
                        "dummy_pilha == dlib_front(\\old(dummy_pilha))"),
                NOTHING, List.of("dummy_pilha == dlib_front(\\old(dummy_pilha))"));
    }

    // ---- caso B

    /** P13 alocar: *rr fixa xx. */
    @Test
    void outputThatFixesTheChoiceReplacesTheBoundVariable() {
        assertContract(
                separate(List.of("ok", "rr"), List.of("dummy_livres"),
                        "!dlib_equals(\\old(dummy_livres), dlib_empty(dlib_INT)) ==> (\\exists integer xx;"
                                + " dlib_belongs(xx, \\old(dummy_livres)) && ((*ok != 0) == \\true) && (*rr == xx)"
                                + " && dlib_equals(dummy_livres,"
                                + " dlib_set_difference(\\old(dummy_livres), dlib_singleton(xx))))"),
                List.of("!dlib_equals(dummy_livres, dlib_empty(dlib_INT)) ==>"
                        + " dlib_belongs(*rr, dummy_livres) && ((*ok != 0) == \\true)"),
                List.of("!dlib_equals(\\old(dummy_livres), dlib_empty(dlib_INT)) ==>"
                        + " dlib_equals(dummy_livres,"
                        + " dlib_set_difference(\\old(dummy_livres), dlib_singleton((integer)*rr)))"));
    }

    /** next_iter: elt é a escolha, flag depende do estado final. */
    @Test
    void finalStateReadByAnOutputIsReplacedByItsDefinition() {
        assertContract(
                separate(List.of("flag", "elt"), List.of("dummy_Todo", "dummy_Done"),
                        "\\exists integer chosen; dlib_belongs(chosen, \\old(dummy_Todo))"
                                + " && dlib_equals(dummy_Todo, dlib_set_difference(\\old(dummy_Todo), dlib_singleton(chosen)))"
                                + " && dlib_equals(dummy_Done, dlib_set_union(\\old(dummy_Done), dlib_singleton(chosen)))"
                                + " && ((*flag != 0) <==> !dlib_equals(dummy_Todo, dlib_empty(dlib_INT)))"
                                + " && (*elt == chosen)"),
                List.of("dlib_belongs(*elt, dummy_Todo)", "(*flag != 0) <==>"
                        + " !dlib_equals(dlib_set_difference(dummy_Todo, dlib_singleton((integer)*elt)), dlib_empty(dlib_INT))"),
                List.of("dlib_equals(dummy_Todo, dlib_set_difference(\\old(dummy_Todo), dlib_singleton((integer)*elt)))",
                        "dlib_equals(dummy_Done, dlib_set_union(\\old(dummy_Done), dlib_singleton((integer)*elt)))"));
    }

    @Test
    void definitionThatReadsAnotherFinalValueIsStillADefinition() {
        assertContract(
                separate(List.of("oo"), List.of("dummy_s", "dummy_t"),
                        "\\exists integer x; (x > 0) && (dummy_t == dummy_s + 1) && (dummy_s == x) && (*oo == x)"),
                List.of("*oo > 0"),
                List.of("dummy_t == (dummy_s + 1)", "dummy_s == *oo"));
    }

    /** P12 inserir: a disjunção fica no ensures; a saída tem de caber num ramo. */
    @Test
    void choiceRequiresTheOutputOfSomeBranch() {
        String clause = "!p(kk) ==> (dlib_equals(dummy_dic, f(\\old(dummy_dic))) && ((*ok != 0) == \\true)"
                + " || ((*ok != 0) == \\false) && dlib_equals(dummy_dic, \\old(dummy_dic)))";
        GhostOutputClauses.Contract c = separate(List.of("ok"), List.of("dummy_dic"), clause);
        assertEquals(List.of("!p(kk) ==> ((*ok != 0) == \\true) || ((*ok != 0) == \\false)"), c.requires());
        assertEquals(1, c.ensures().size());
        assertTrue(c.ensures().get(0).contains("dlib_equals(dummy_dic, f(\\old(dummy_dic)))"), c.toString());
        assertTrue(c.ensures().get(0).contains("dlib_equals(dummy_dic, \\old(dummy_dic))"), c.toString());
        assertEquals(NOTHING, c.notSeparated());
    }

    /** Um ramo sem condição sobre a saída aceita qualquer valor dela: nada a exigir. */
    @Test
    void choiceWithABranchFreeOfOutputsRequiresNothing() {
        GhostOutputClauses.Contract c = separate(List.of("ok"), List.of("dummy_s"),
                "((dummy_s == 1) && (*ok == 1)) || (dummy_s == 2)");
        assertEquals(NOTHING, c.requires());
        assertEquals(1, c.ensures().size());
    }

    /** ANY xx, yy: a saída fixa xx; yy continua ligada, na exigência e no estado. */
    @Test
    void choiceTheOutputDoesNotFixStaysBound() {
        assertContract(
                separate(List.of("oo"), List.of("dummy_s"),
                        "\\exists integer xx, integer yy; dlib_belongs(xx, S) && dlib_belongs(yy, T)"
                                + " && (dummy_s == yy) && (*oo == xx)"),
                List.of("\\exists integer yy; dlib_belongs(*oo, S) && dlib_belongs(yy, T)"),
                List.of("\\exists integer yy; dlib_belongs(*oo, S) && dlib_belongs(yy, T) && (dummy_s == yy)"));
    }

    /** A saída é função da escolha, sem fixá-la: o ensures só dá os estados compatíveis com ela. */
    @Test
    void outputThatOnlyRestrictsTheChoiceStaysLinkedToTheState() {
        assertContract(
                separate(List.of("oo"), List.of("dummy_s"),
                        "\\exists integer xx; dlib_belongs(xx, S) && (*oo == xx % 2) && (dummy_s == xx)"),
                List.of("\\exists integer xx; dlib_belongs(xx, S) && (*oo == (xx % 2))"),
                List.of("\\exists integer xx; dlib_belongs(xx, S) && (*oo == (xx % 2)) && (dummy_s == xx)"));
    }

    // ---- o que não se separa

    @Test
    void stateGivenByAnArbitraryPredicateIsNotSeparated() {
        String clause = "dlib_belongs(dummy_s, S) && (*oo == dummy_s + 1)";
        GhostOutputClauses.Contract c = separate(List.of("oo"), List.of("dummy_s"), clause);
        assertEquals(List.of(clause), c.notSeparated());
        assertEquals(NOTHING, c.requires());
        assertEquals(NOTHING, c.ensures());
    }

    @Test
    void clauseThatReadsARealVariableTheOperationChangesIsNotSeparated() {
        String clause = "\\exists integer x; (*oo == x) && (dummy_s == \\old(dummy_c) + x)";
        GhostOutputClauses.Contract c = GhostOutputClauses.separate(
                List.of(clause), List.of("oo"), List.of("dummy_s"), List.of("dummy_c"));
        assertEquals(List.of(clause), c.notSeparated());
    }

    // ---- operação sem saída

    @Test
    void operationWithoutOutputsKeepsItsText() {
        List<String> ensures = List.of("(\\exists integer xx; ((dummy_s)==(xx)))", "texto que nao se le ((");
        assertEquals(ensures, GhostOutputClauses.separate(ensures, NOTHING, List.of("dummy_s"), NOTHING).ensures());
    }

    @Test
    void clauseWithoutOutputsKeepsItsText() {
        String odd = "((dummy_s)==(\\old( dummy_s )+1))";
        assertContract(separate(List.of("oo"), List.of("dummy_s"), odd, "*oo == 1"), NOTHING, List.of(odd));
    }

    // ---- o .ci da máquina

    @TempDir Path dir;

    @BeforeEach
    void resetWarnings() {
        TranslationWarnings.reset();
    }

    private static String id(String v) {
        return "<Id value='" + v + "' typref='1'/>";
    }

    private static String set(String v) {
        return "<Id value='" + v + "' typref='2'/>";
    }

    private static String assign(String target, String value) {
        return "<Assignement_Sub><Variables>" + target + "</Variables><Values>" + value + "</Values></Assignement_Sub>";
    }

    private static String parallel(String... subs) {
        return "<Nary_Sub op='||'>" + String.join("", subs) + "</Nary_Sub>";
    }

    private static String in(String x, String s) {
        return "<Exp_Comparison op=':'>" + x + s + "</Exp_Comparison>";
    }

    private static String any(String variable, String predicate, String then) {
        return "<ANY_Sub><Variables>" + variable + "</Variables><Pred>" + predicate + "</Pred><Then>" + then
                + "</Then></ANY_Sub>";
    }

    private static String op(String name, String output, String body) {
        return "<Operation name='" + name + "'>"
                + (output.isEmpty() ? "" : "<Output_Parameters>" + output + "</Output_Parameters>")
                + "<Body>" + body + "</Body></Operation>";
    }

    /** O {@code ghost_operations.ci} de uma máquina M com VARIABLES ss (conjunto) e nn (inteiro). */
    private String ghostCi(String... operations) throws Exception {
        String minus = "<Binary_Exp op='-s' typref='2'>" + set("ss") + "<Nary_Exp op='{' typref='2'>" + id("xx")
                + "</Nary_Exp></Binary_Exp>";
        String text = "<Machine xmlns='https://www.atelierb.eu/Formats/bxml' name='M' type='abstraction'>"
                + "<Abstract_Variables>" + set("ss") + id("nn") + "</Abstract_Variables>"
                + "<Initialisation>" + assign(id("nn"), "<Integer_Literal value='0' typref='1'/>") + "</Initialisation>"
                + "<Operations>" + String.join("", operations).replace("MINUS", minus) + "</Operations>"
                + "<TypeInfos><Type id='1'><Id value='INTEGER'/></Type>"
                + "<Type id='2'><Unary_Exp op='POW'><Id value='INTEGER'/></Unary_Exp></Type></TypeInfos></Machine>";
        Path bxml = Files.writeString(dir.resolve("M.bxml"), text, StandardCharsets.UTF_8);
        org.w3c.dom.Element machine = BxmlDocumentLoader.parseMachineElement(bxml);
        Path out = Files.createDirectories(dir.resolve("c"));
        GhostOperationsCiGenerator.write(out, machine, Map.of(), dir);
        return Files.readString(GhostOperationsCiGenerator.targetPath(out));
    }

    /** O bloco ghost da função {@code name}, sem espaços repetidos. */
    private static String block(String ci, String name) {
        int end = ci.indexOf("void " + name + "(");
        assertTrue(end > 0, ci);
        return ci.substring(ci.lastIndexOf("/*@ ghost", end), end).replaceAll("\\s+", " ");
    }

    @Test
    void ghostFunctionOfAnAnyWithOutput() throws Exception {
        String ghost = block(ghostCi(op("take", id("rr"),
                any(id("xx"), in(id("xx"), set("ss")),
                        parallel(assign(set("ss"), "MINUS"), assign(id("rr"), id("xx")))))), "ghost_M__take");
        assertTrue(ghost.contains("/@ requires dlib_belongs(*rr, dummy_ss); @ assigns ghost_ss; @ ensures"), ghost);
        assertTrue(ghost.contains("dlib_singleton((integer)*rr)"), ghost);
        assertFalse(ghost.contains("\\exists"), ghost);
        assertEquals(List.of(), TranslationWarnings.all());
    }

    @Test
    void ghostFunctionWithoutOutputKeepsItsExists() throws Exception {
        String ghost = block(ghostCi(op("drop", "",
                any(id("xx"), in(id("xx"), set("ss")), assign(set("ss"), "MINUS")))), "ghost_M__drop");
        assertTrue(ghost.startsWith("/*@ ghost /@ assigns ghost_ss; @ ensures"), ghost);
        assertTrue(ghost.contains("\\exists integer xx;"), ghost);
        assertFalse(ghost.contains("requires"), ghost);
    }

    /** ANY sobre um conjunto: o contrato real recebe a cláusula inteira pela função gêmea. */
    @Test
    void markerTwinKeepsTheWholeClause() throws Exception {
        String sub = "<Exp_Comparison op='&lt;:'>" + set("tt") + set("ss") + "</Exp_Comparison>";
        String ci = ghostCi(op("some", id("rr"),
                any(set("tt"), sub, parallel(assign(set("ss"), set("tt")),
                        assign(id("rr"), "<Unary_Exp op='card' typref='1'>" + set("tt") + "</Unary_Exp>")))));
        String twin = block(ci, com.example.AnySubMarkerSpec.markerPredicateName("M__some"));
        assertTrue(twin.contains("assigns \\nothing"), twin);
        assertTrue(twin.contains("*rr =="), twin);
        assertFalse(twin.contains("requires"), twin);
        String ghost = block(ci, "ghost_M__some");
        assertTrue(ghost.contains("/@ requires"), ghost);
    }

    @Test
    void outputAndStateThatCannotBeSeparatedGiveAWarning() throws Exception {
        String ghost = block(ghostCi(op("odd", id("rr"),
                "<Becomes_Such_That><Variables>" + id("nn") + id("rr") + "</Variables><Pred>"
                        + "<Exp_Comparison op='&gt;'>" + id("nn") + id("rr") + "</Exp_Comparison>"
                        + "</Pred></Becomes_Such_That>")), "ghost_M__odd");
        assertEquals("/*@ ghost /@ assigns ghost_nn; @/ ", ghost);
        assertEquals(1, TranslationWarnings.all().size(), TranslationWarnings.all().toString());
        assertTrue(TranslationWarnings.all().get(0)
                .startsWith("M.odd: output and state not separated in the ghost function"));
    }
}
