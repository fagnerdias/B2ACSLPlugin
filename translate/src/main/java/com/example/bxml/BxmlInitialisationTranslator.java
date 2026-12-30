package com.example.bxml;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;


/**
 * Traduz a cláusula {@code <Initialisation>} (BXML 1.0) para contratos ACSL, usando funções da
 * biblioteca {@code ACSL_Lib} em resources (ex.: {@code empty}, {@code set_union}, {@code singleton}).
 *
 * <p>{@code <Initialisation>} contém exatamente uma substituição ({@code Sub}); em particular
 * {@code Assignement_Sub} representa {@code v := E}, e {@code Nary_Sub} com {@code op=";"} sequencia
 * substituições.
 *
 * @see <a href="https://www.atelierb.eu/wp-content/uploads/2023/10/bxml-1.0.html">BXML 1.0 — Initialisation</a>
 */
public final class BxmlInitialisationTranslator {

    private BxmlInitialisationTranslator() {}

    /**
     * Extrai {@code ensures} a partir do corpo de uma operação ({@code <Body>}), reutilizando a mesma tradução
     * de substituições que em {@code Initialisation}.
     */
    public static void appendEnsuresFromBody(Element body, List<String> ensures, BxmlTranslateContext ctx) {
        Element sub = BxmlDomUtils.firstSubChild(body);
        walkSubstitution(sub, ensures, ctx);
    }

    /**
     * @param machineEl elemento raiz {@code <Machine>}
     * @param additionalAssignTargets nomes para {@code assigns} (ex.: {@code NomeAbstrata__v} a partir
     *        de {@code Concrete_Variables} das máquinas de implementação fundidas)
     */
    public static InitialisationAcsl translate(
            Element machineEl, List<String> additionalAssignTargets, BxmlTranslateContext ctx) {
        return translate(machineEl, additionalAssignTargets, ctx, Map.of());
    }

    public static InitialisationAcsl translate(
            Element machineEl, List<String> additionalAssignTargets, BxmlTranslateContext ctx,
            Map<String, Long> knownIntegerConstants) {
        return translate(machineEl, additionalAssignTargets, ctx, knownIntegerConstants, List.of());
    }

    /**
     * @param mergedMachineElements cadeia de refinamentos/implementações — o {@code Initialisation}
     *        da implementação é preferido ao da abstrata, pois o código C deriva dela.
     */
    public static InitialisationAcsl translate(
            Element machineEl, List<String> additionalAssignTargets, BxmlTranslateContext ctx,
            Map<String, Long> knownIntegerConstants, List<Element> mergedMachineElements) {
        return translate(
                machineEl, additionalAssignTargets, ctx, knownIntegerConstants,
                mergedMachineElements, null);
    }

    /**
     * @param bxmlDirectory diretório das fontes {@code .bxml} — necessário para resolver o
     *        intervalo de conjuntos nomeados (deferred sets como {@code GOODS}) valorados em
     *        máquinas VISTAS (SEES), usado pela especificação de loop {@code ARRAY := DOMAIN * {V}}
     *        — ver {@link CartesianProductLoopSpecDetector#resolveNamedSetInterval(String, Element, BxmlTranslateContext, Path)}.
     */
    public static InitialisationAcsl translate(
            Element machineEl, List<String> additionalAssignTargets, BxmlTranslateContext ctx,
            Map<String, Long> knownIntegerConstants, List<Element> mergedMachineElements,
            Path bxmlDirectory) {
        String machineName = machineEl.getAttribute("name");

        InitSource src = selectInitialisationSource(machineEl, mergedMachineElements);

        // ensures: sempre da INITIALISATION da máquina ABSTRATA, nunca da implementação — regra do
        // prompt "contratos ACSL traduzidos literalmente" (2.1): a abstrata é a especificação; a da
        // implementação tipicamente só concretiza uma escolha B não-determinística (ex. "V :: S -->
        // T" virando "V := S*{c}"), que não é a especificação, só uma testemunha válida dela. Ao
        // contrário de loopSpecs/explicitLoops abaixo (que descrevem o LAÇO C real e por isso
        // continuam vindo de `src`, que prefere a implementação), o ensures nunca deve prometer um
        // valor mais específico do que a abstrata garante.
        List<String> ensures = new ArrayList<>();
        Element abstractInit = BxmlDomUtils.firstChildElement(machineEl, "Initialisation");
        if (abstractInit != null) {
            walkSubstitution(BxmlDomUtils.firstSubChild(abstractInit), ensures, ctx);
            if (ensures.stream().anyMatch(Unsupported::in)) {
                // como o B2ACSLRules: sem ensures da INITIALISATION, com WARNING
                TranslationWarnings.addUntranslated(
                        machineName + ": INITIALISATION not translated to ensures", ensures.toArray(new String[0]));
                ensures.clear();
            }
        }
        // Laços C da inicialização, numa só passada e numa só contagem: o açúcar
        // `ARRAY := DOMAIN*{VALUE}` (um laço for, dois no caso 2D) e os WHILE escritos à mão (com
        // INVARIANT/VARIANT). Os dois podem vir juntos (reverse_array: o array é zerado e depois
        // preenchido por um WHILE) — ver BxmlLoopTranslator#walkForWhileLoops.
        List<CartesianProductLoopSpecDetector.LoopInitSpec> loopSpecs = List.of();
        List<BxmlLoopTranslator.LoopContract> explicitLoops =
                (src.initSource() != null)
                        // A máquina ABSTRATA, como nas operações: qualifica no loop assigns as
                        // variáveis que ela declara (array -> ReverseArray__array[0 .. max_IDX]); a
                        // implementação vem de enclosingMachineElement da própria substituição.
                        ? BxmlLoopTranslator.translateLoopsFromSubstitution(
                                BxmlDomUtils.firstSubChild(src.initSource()), ctx, machineEl,
                                CalleeFrames.forRoot(machineName, bxmlDirectory), bxmlDirectory)
                        : List.of();

        String functionName = machineName + "__INITIALISATION";
        return new InitialisationAcsl(
                functionName, ensures, new ArrayList<>(additionalAssignTargets), false, List.of(), loopSpecs,
                explicitLoops, false);
    }

    private record InitSource(Element initSource, Element initOwnerMachine) {}

    /**
     * Fonte dos laços C da inicialização: a {@code INITIALISATION} da implementação fundida, de
     * onde sai a função C — {@code skip} ou ausente, a função C não tem laço nenhum. Só sem
     * implementação na cadeia (C escrito à mão, ex. cv_rel) vale a da abstrata.
     *
     * <p>Antes uma implementação com {@code skip} caía para a da abstrata, e um {@code ARRAY :=
     * D*{V}} dela virava laço C com {@code at loop} sobre {@code Raiz__ARRAY}, que não existe: o
     * estado vive numa máquina importada (P27 {@code Contas}/{@code Banco}, P29 {@code Painel}).
     */
    private static InitSource selectInitialisationSource(
            Element machineEl, List<Element> mergedMachineElements) {
        if (mergedMachineElements != null) {
            for (Element mel : mergedMachineElements) {
                if ("implementation".equals(mel.getAttribute("type"))) {
                    return new InitSource(BxmlDomUtils.firstChildElement(mel, "Initialisation"), mel);
                }
            }
        }
        return new InitSource(BxmlDomUtils.firstChildElement(machineEl, "Initialisation"), machineEl);
    }

    /**
     * Cláusulas {@code ensures} da inicialização para variáveis cujo LHS esteja em
     * {@code keepVariableNames} — tipicamente (a) variáveis SEM camada ghost (ex.: colapsadas na
     * implementação — ver {@link VariableStorageResolver#declaredOutsideRoot}) e
     * (b) variáveis COM camada ghost mas diretamente atribuídas na inicialização abstrata (ex.:
     * RobustFifo's {@code queue := []}): quando a máquina usa abstração ghost, o contrato real da
     * INITIALISATION descarta {@code translate(...).ensures()} por inteiro (fica só a garantia
     * ghost via {@code assert ghost__…}, ou, para variáveis ghost, só {@code ensures
     * dummy_ghost_v;}) — o que apagaria a especificação funcional de ambos os grupos. Variáveis
     * ghost já têm uma função lógica de topo própria ({@code logic … v reads dummy_ghost_v;} — ver
     * {@link MachineAxiomaticBlockFormatter}), então precisam da mesma promessa funcional direta
     * que as operações mantêm (ver {@code BxmlOperationsTranslator#translateOperations}, que junta
     * o ensures funcional do corpo ao {@code ensures dummy_ghost_v;}, nunca um no lugar do outro).
     *
     * <p>Ao contrário de {@link #translate}, usa sempre o {@code <Initialisation>} da máquina
     * ABSTRATA (nunca o da implementação): a implementação tipicamente REFINA uma escolha
     * não-determinística B ({@code v :: S --> T}) num valor concreto específico ({@code v := S*{c}}),
     * e {@code v := S*{c}} não é a especificação — é só UMA testemunha válida dela. O contrato real
     * deve continuar a prometer a ESPECIFICAÇÃO abstrata ({@code is_total_function(v, S, T)}), não
     * o valor concreto de uma implementação particular (que seria sobre-específico e
     * desnecessariamente mais difícil de provar).
     *
     * <p>Filtra a substituição da inicialização abstrata para produzir só as cláusulas cujo LHS
     * esteja em {@code keepVariableNames}, reutilizando os parsers de folha já existentes
     * ({@link #parseAssignementSub}/{@link #parseBecomesInSub}/{@link #parseBecomesSuchThatSub}).
     *
     * <p>Limitação aceite: só cobre folhas diretas de {@code ;}/{@code ||} no nível de topo —
     * {@code If_Sub}/{@code Select}/{@code ANY_Sub} no topo da inicialização não são filtrados
     * (produzem nada aqui, em vez de arriscar duplicar/perder {@code \old} incorretamente); não
     * ocorre em nenhum exemplo atual.
     */
    public static List<String> ensuresForNonGhostVariables(
            Element machineEl, BxmlTranslateContext ctx, Set<String> keepVariableNames) {
        if (keepVariableNames == null || keepVariableNames.isEmpty()) return List.of();
        Element initSource = BxmlDomUtils.firstChildElement(machineEl, "Initialisation");
        if (initSource == null) return List.of();
        Element sub = BxmlDomUtils.firstSubChild(initSource);
        if (sub == null) return List.of();
        Set<String> allLhsNames = new LinkedHashSet<>();
        collectAssignedLhsNames(sub, allLhsNames);
        List<String> out = new ArrayList<>();
        walkSubstitutionForVariables(sub, out, ctx, keepVariableNames, allLhsNames);
        // o WARNING da INITIALISATION sai de #translate, que percorre a mesma substituição
        return out.stream().anyMatch(Unsupported::in) ? List.of() : out;
    }

    private static void walkSubstitutionForVariables(
            Element sub,
            List<String> ensures,
            BxmlTranslateContext ctx,
            Set<String> keepNames,
            Set<String> oldNames) {
        if (sub == null) return;
        switch (sub.getLocalName()) {
            case "Assignement_Sub" -> {
                if (leafVariableNamesMatch(sub, keepNames)) {
                    parseAssignementSub(sub, ensures, ctx, oldNames);
                }
            }
            case "Becomes_In" -> {
                if (leafVariableNamesMatch(sub, keepNames)) {
                    parseBecomesInSub(sub, ensures, ctx, oldNames);
                }
            }
            case "Becomes_Such_That" -> {
                if (leafVariableNamesMatch(sub, keepNames)) {
                    parseBecomesSuchThatSub(sub, ensures, ctx, oldNames);
                }
            }
            case "Nary_Sub" -> {
                String op = sub.getAttribute("op");
                if (";".equals(op) || "||".equals(op)) {
                    NodeList children = sub.getChildNodes();
                    for (int i = 0; i < children.getLength(); i++) {
                        Node n = children.item(i);
                        if (n.getNodeType() != Node.ELEMENT_NODE) continue;
                        Element ch = (Element) n;
                        if ("Attr".equals(ch.getLocalName())) continue;
                        walkSubstitutionForVariables(ch, ensures, ctx, keepNames, oldNames);
                    }
                } else {
                    walkSubstitutionForVariables(BxmlDomUtils.firstSubChild(sub), ensures, ctx, keepNames, oldNames);
                }
            }
            case "Bloc_Sub" -> walkSubstitutionForVariables(BxmlDomUtils.firstSubChild(sub), ensures, ctx, keepNames, oldNames);
            default -> { /* If_Sub/Select/ANY_Sub/Skip: ver limitação no Javadoc de ensuresForNonGhostVariables */ }
        }
    }

    private static boolean leafVariableNamesMatch(Element leafSub, Set<String> keepNames) {
        Element vars = BxmlDomUtils.firstChildElement(leafSub, "Variables");
        if (vars == null) return false;
        for (Element id : BxmlDomUtils.directExpChildren(vars)) {
            if (!"Id".equals(id.getLocalName())) continue;
            String v = id.getAttribute("value");
            if (v != null && keepNames.contains(v.trim())) return true;
        }
        return false;
    }

    private static void walkSubstitution(Element sub, List<String> ensures, BxmlTranslateContext ctx) {
        walkSubstitution(sub, ensures, ctx, Set.of());
    }

    /**
     * @param oldNames nomes de variáveis atribuídas em qualquer ramo da substituição paralela
     *        ({@code ||}) que engloba {@code sub} (pode ser vazio fora de {@code ||}) — RHS e
     *        condições de {@code If_Sub}/{@code Select} aninhados também precisam de {@code \old}
     *        nessas variáveis, não só as atribuições diretas de {@code ||}.
     */
    private static void walkSubstitution(
            Element sub, List<String> ensures, BxmlTranslateContext ctx, Set<String> oldNames) {
        if (sub == null) return;
        String ln = sub.getLocalName();
        switch (ln) {
            case "Assignement_Sub" -> parseAssignementSub(sub, ensures, ctx, oldNames);
            case "Nary_Sub" -> {
                String op = sub.getAttribute("op");
                if (";".equals(op)) {
                    List<Element> children = subChildren(sub);
                    if (!trySequentialComposition(children, ensures, ctx, oldNames)) {
                        for (Element ch : children) {
                            walkSubstitution(ch, ensures, ctx, oldNames);
                        }
                    }
                } else if ("||".equals(op)) {
                    // simultâneo: um ensures conjuntivo
                    parseSimultaneous(sub, ensures, ctx, oldNames);
                } else if ("CHOICE".equals(op)) {
                    parseChoiceAsDisjunctiveEnsures(sub, ensures, ctx, oldNames);
                } else {
                    ensures.add(Unsupported.marker(op));
                }
            }
            case "Skip" -> { /* nada */ }
            case "Bloc_Sub" -> walkSubstitution(BxmlDomUtils.firstSubChild(sub), ensures, ctx, oldNames);
            case "ANY_Sub" -> {
                String t = translateAnySubAsExists(sub, ctx, oldNames);
                ensures.add(t.isBlank() ? Unsupported.marker("ANY") : t);
            }
            case "LET_Sub" -> ensures.add(translateLetSubAsExists(sub, ctx, oldNames));
            case "Becomes_In" -> parseBecomesInSub(sub, ensures, ctx, oldNames);
            case "Becomes_Such_That" -> parseBecomesSuchThatSub(sub, ensures, ctx, oldNames);
            case "Select" -> parseSelectAsConditionalEnsures(sub, ensures, ctx, oldNames);
            case "If_Sub" -> parseIfSubAsConditionalEnsures(sub, ensures, ctx, oldNames);
            case "Case_Sub" -> parseCaseSubAsConditionalEnsures(sub, ensures, ctx, oldNames);
            case "Operation_Call" -> parseOperationCall(sub, ensures, ctx, oldNames);
            // ASSERT, VAR, WHILE, …: sem tradução para ensures. O marcador faz a
            // montagem omitir o corpo inteiro com WARNING (como o B2ACSLRules), em vez de descartar
            // só esta parte em silêncio.
            default -> ensures.add(Unsupported.of(sub));
        }
    }

    /** Filhos diretos de uma substituição composta ({@code Nary_Sub}), ignorando {@code <Attr>}. */
    private static List<Element> subChildren(Element sub) {
        List<Element> out = new ArrayList<>();
        NodeList nl = sub.getChildNodes();
        for (int i = 0; i < nl.getLength(); i++) {
            Node n = nl.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            Element ch = (Element) n;
            if ("Attr".equals(ch.getLocalName())) continue;
            out.add(ch);
        }
        return out;
    }

    /**
     * Valor simbólico de uma variável de estado em algum ponto de uma composição sequencial: ou o
     * texto ACSL literal do seu valor corrente ({@link #literal}, usado tal-qual, incluindo o caso
     * base {@code \old(v)}), ou o merge {@code cond ? then : else} de um {@code If_Sub} ({@link
     * #cond}/{@link #thenVal}/{@link #elseVal}).
     */
    private record SeqVal(String literal, String cond, SeqVal thenVal, SeqVal elseVal) {
        static SeqVal of(String literal) {
            return new SeqVal(literal, null, null, null);
        }

        static SeqVal cond(String cond, SeqVal thenVal, SeqVal elseVal) {
            return new SeqVal(null, cond, thenVal, elseVal);
        }

        boolean isCond() {
            return cond != null;
        }
    }

    /** Texto ACSL do valor corrente (ternário aninhado se {@code isCond()}), para substituição em RHS/condições posteriores. */
    private static String renderSeqVal(SeqVal v) {
        if (!v.isCond()) {
            return v.literal();
        }
        // Parênteses em volta do ternário INTEIRO: isto é substituído inline no texto de outra
        // condição/RHS (ver substituteSequentialState), e "?:" tem precedência menor que "=="/"&&"
        // em ACSL — sem o parêntese extra, "cond ? a : b == 1" lê como "cond ? a : (b == 1)" em vez
        // de "(cond ? a : b) == 1".
        return "((" + v.cond() + ") ? (" + renderSeqVal(v.thenVal()) + ") : (" + renderSeqVal(v.elseVal()) + "))";
    }

    private static SeqVal sigmaLookup(String v, Map<String, SeqVal> sigma) {
        SeqVal sv = sigma.get(v);
        return sv != null ? sv : SeqVal.of("\\old(" + v + ")");
    }

    /**
     * Substitui, em {@code text}, cada ocorrência de uma variável rastreada pelo seu valor corrente:
     * {@code sigma.get(v)} renderizado se {@code v} já foi atribuído antes deste ponto da sequência,
     * ou {@code \old(v)} se {@code v} só foi atribuída por um ramo irmão de uma {@code ||} que
     * engloba a sequência ({@code oldNames}). Generaliza {@link #applyOldWrapping} (que só sabia
     * envolver com {@code \old(...)} incondicional) para o caso em que o "pré-estado" relevante de
     * {@code v} já reflete efeitos de comandos anteriores da MESMA sequência {@code ;}.
     */
    private static String substituteSequentialState(String text, Map<String, SeqVal> sigma, Set<String> oldNames) {
        if (text == null) return null;
        Set<String> names = new LinkedHashSet<>(oldNames);
        names.addAll(sigma.keySet());
        if (names.isEmpty()) return text;
        List<String> sorted = new ArrayList<>(names);
        sorted.sort((a, b) -> Integer.compare(b.length(), a.length()));
        String out = text;
        for (String v : sorted) {
            String replacement = sigma.containsKey(v) ? renderSeqVal(sigma.get(v)) : ("\\old(" + v + ")");
            Matcher m = Pattern.compile("\\b" + Pattern.quote(v) + "\\b").matcher(out);
            StringBuffer sb = new StringBuffer();
            while (m.find()) {
                m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
            }
            m.appendTail(sb);
            out = sb.toString();
        }
        return out;
    }

    /**
     * Tenta tratar uma composição sequencial {@code Nary_Sub op=";"} com estado simbólico (σ) em vez
     * do caminho antigo (cada filho tratado de forma totalmente independente, que gera {@code
     * ensures} falsos/contraditórios quando dois filhos escrevem a mesma variável — ver documento de
     * especificação "correção da composição sequencial"). Só ativa o caminho novo quando: (1) há
     * pelo menos 2 filhos, (2) pelo menos duas delas escrevem alguma variável em comum (sem
     * sobreposição, o caminho antigo já produz o resultado correto — ativar aqui só mudaria o texto
     * gerado sem necessidade, arriscando regressão à toa) e (3) {@link #evaluateSequentialEffects}
     * consegue avaliar TODOS os filhos sem encontrar uma construção não suportada (laço, {@code
     * Select}/{@code CHOICE}/{@code ANY_Sub}/{@code Becomes_In}/{@code Becomes_Such_That}, ou uma
     * forma de atribuição cujo "valor" não é isolável como texto simples — ver {@link
     * #evaluateAssignementSubValues}). Fora disso devolve {@code false} e quem chama mantém o
     * caminho antigo, byte-a-byte idêntico ao de antes desta correção.
     */
    private static boolean trySequentialComposition(
            List<Element> children, List<String> ensures, BxmlTranslateContext ctx, Set<String> oldNames) {
        if (children.size() < 2) return false;

        List<Set<String>> written = new ArrayList<>();
        for (Element ch : children) {
            Set<String> w = new LinkedHashSet<>();
            collectAssignedLhsNames(ch, w);
            written.add(w);
        }
        boolean overlap = false;
        outer:
        for (int i = 0; i < written.size(); i++) {
            for (int j = i + 1; j < written.size(); j++) {
                if (!java.util.Collections.disjoint(written.get(i), written.get(j))) {
                    overlap = true;
                    break outer;
                }
            }
        }
        if (!overlap) return false;

        Map<String, SeqVal> sigma = new LinkedHashMap<>();
        for (Element ch : children) {
            if (!evaluateSequentialEffects(ch, sigma, oldNames, ctx)) {
                return false;
            }
        }
        for (Map.Entry<String, SeqVal> e : sigma.entrySet()) {
            emitSequentialCases(e.getKey(), e.getValue(), ensures, ctx);
        }
        return true;
    }

    /**
     * Avalia o efeito de {@code sub} sobre o estado simbólico {@code sigma} (mutado em memória,
     * σ: variável → expressão ACSL do seu valor corrente), percorrendo a composição da esquerda
     * para a direita. Devolve {@code false} (sem mutar {@code sigma} de forma incompleta/inválida —
     * o chamador descarta o resultado inteiro nesse caso) assim que encontra algo fora do
     * subconjunto suportado: {@code Skip}, {@code Assignement_Sub} (cuja "forma" seja isolável como
     * {@code nome == valor}/{@code equals(nome, valor)} simples), {@code If_Sub}, {@code Bloc_Sub} e
     * {@code Nary_Sub} com {@code op=";"} ou {@code op="||"}.
     */
    private static boolean evaluateSequentialEffects(
            Element sub, Map<String, SeqVal> sigma, Set<String> oldNames, BxmlTranslateContext ctx) {
        if (sub == null) return true;
        return switch (sub.getLocalName()) {
            case "Skip" -> true;
            case "Assignement_Sub" -> evaluateAssignementSubValues(sub, sigma, oldNames, ctx);
            case "If_Sub" -> evaluateIfSubValues(sub, sigma, oldNames, ctx);
            case "Bloc_Sub" -> evaluateSequentialEffects(BxmlDomUtils.firstSubChild(sub), sigma, oldNames, ctx);
            case "Nary_Sub" -> evaluateNarySubValues(sub, sigma, oldNames, ctx);
            default -> false;
        };
    }

    private static boolean evaluateNarySubValues(
            Element sub, Map<String, SeqVal> sigma, Set<String> oldNames, BxmlTranslateContext ctx) {
        String op = sub.getAttribute("op");
        List<Element> children = subChildren(sub);
        if (";".equals(op)) {
            for (Element ch : children) {
                if (!evaluateSequentialEffects(ch, sigma, oldNames, ctx)) return false;
            }
            return true;
        }
        if ("||".equals(op)) {
            Map<String, SeqVal> base = new LinkedHashMap<>(sigma);
            for (Element ch : children) {
                Map<String, SeqVal> branch = new LinkedHashMap<>(base);
                if (!evaluateSequentialEffects(ch, branch, oldNames, ctx)) return false;
                for (Map.Entry<String, SeqVal> e : branch.entrySet()) {
                    if (!base.containsKey(e.getKey()) || base.get(e.getKey()) != e.getValue()) {
                        sigma.put(e.getKey(), e.getValue());
                    }
                }
            }
            return true;
        }
        return false;
    }

    /**
     * Avalia uma atribuição como uma atualização de σ (não como uma cláusula {@code ensures}
     * diretamente — a emissão final acontece uma única vez por variável, ao fim de toda a
     * sequência, via {@link #emitSequentialCases}). Reusa {@link BxmlExpressionToAcsl#formatEquality}
     * (mesma tradução usada por {@link #parseAssignementSub}) e depois EXTRAI o nome/valor; se o
     * resultado não tiver exatamente a forma {@code nomeEsperado == valor} ou {@code
     * equals(nomeEsperado, valor)} — casos especiais de {@code formatEquality} como literal de
     * registo, sobreposição com lambda cru, ou coerção lista/relação não têm essa forma — devolve
     * {@code false} em vez de arriscar uma leitura errada do "valor" desta variável.
     */
    private static boolean evaluateAssignementSubValues(
            Element assign, Map<String, SeqVal> sigma, Set<String> oldNames, BxmlTranslateContext ctx) {
        Element vars = BxmlDomUtils.firstChildElement(assign, "Variables");
        Element vals = BxmlDomUtils.firstChildElement(assign, "Values");
        if (vars == null || vals == null) return true;
        List<Element> lhs = BxmlDomUtils.directExpChildren(vars);
        List<Element> rhs = BxmlDomUtils.directExpChildren(vals);
        int n = Math.min(lhs.size(), rhs.size());
        for (int i = 0; i < n; i++) {
            Element lhsEl = lhs.get(i);
            Element rhsEl = rhs.get(i);
            String expectedName;
            if ("Id".equals(lhsEl.getLocalName())) {
                String v = lhsEl.getAttribute("value");
                if (v == null || v.isBlank()) return false;
                // nome lógico (ProjectSymbolTable): é o que formatEquality escreve no lado esquerdo
                expectedName = BxmlExpressionToAcsl.translateBNamedConstant(ctx.logicalName(v.trim()));
            } else {
                expectedName = functionOverrideTargetName(lhsEl);
                if (expectedName == null) return false;
                expectedName = ctx.logicalName(expectedName);
            }
            String eq = BxmlExpressionToAcsl.formatEquality(lhsEl, rhsEl, ctx);
            String[] parts = splitEqualityParts(eq);
            if (parts == null || !expectedName.equals(parts[0].trim())) {
                return false;
            }
            String valueExpr = substituteSequentialState(parts[1], sigma, acslNames(oldNames, ctx));
            sigma.put(expectedName, SeqVal.of(valueExpr));
        }
        return true;
    }

    /**
     * Como {@link #wrapLhsVarsInRhsWithOld} separa {@code ensure} em {@code lhsPart}/{@code rhsPart}
     * — mas devolvendo o NOME NU (sem o prefixo {@code equals(}) no caso {@code equals(l, r)}, para
     * comparação direta com o nome já conhecido da variável atribuída.
     */
    private static String[] splitEqualityParts(String ensure) {
        if (ensure == null) return null;
        int eqIdx = ensure.indexOf(" == ");
        if (eqIdx >= 0) {
            return new String[] {ensure.substring(0, eqIdx), ensure.substring(eqIdx + 4)};
        }
        if (ensure.startsWith("equals(") && ensure.endsWith(")")) {
            int comma = topLevelCommaIndex(ensure, 7);
            if (comma >= 0) {
                return new String[] {ensure.substring(7, comma), ensure.substring(comma + 1, ensure.length() - 1)};
            }
        }
        return null;
    }

    /**
     * Avalia um {@code If_Sub} como uma atualização de σ: a condição é lida no σ de ENTRADA (pré-
     * estado relativo a este ponto da sequência — que já reflete efeitos de comandos anteriores,
     * ao contrário do {@code \old(...)} incondicional do caminho antigo), cada ramo é avaliado a
     * partir de uma CÓPIA desse σ, e para cada variável tocada por pelo menos um ramo o novo valor é
     * o merge {@code cond ? valor_then : valor_else} (colapsado para um valor só se ambos os ramos
     * derem exatamente o mesmo texto — ramo ausente ou que não toca a variável usa o valor de
     * ENTRADA, não {@code \old(v)} incondicional).
     */
    private static boolean evaluateIfSubValues(
            Element ifSub, Map<String, SeqVal> sigma, Set<String> oldNames, BxmlTranslateContext ctx) {
        Element condEl = BxmlDomUtils.firstChildElement(ifSub, "Condition");
        Element thenEl = BxmlDomUtils.firstChildElement(ifSub, "Then");
        if (condEl == null || thenEl == null) return false;

        Element thenSub = BxmlDomUtils.firstSubChild(thenEl);
        Element elseEl = BxmlDomUtils.firstChildElement(ifSub, "Else");
        Element elseSub = elseEl != null ? BxmlDomUtils.firstSubChild(elseEl) : null;

        String cond = BxmlPredicateToAcsl.translateBodyPredicate(condEl, ctx);
        if (cond == null || cond.isBlank()) return false;
        cond = substituteSequentialState(cond, sigma, acslNames(oldNames, ctx));

        Map<String, SeqVal> thenSigma = new LinkedHashMap<>(sigma);
        if (!evaluateSequentialEffects(thenSub, thenSigma, oldNames, ctx)) return false;
        Map<String, SeqVal> elseSigma = new LinkedHashMap<>(sigma);
        if (elseSub != null && !evaluateSequentialEffects(elseSub, elseSigma, oldNames, ctx)) return false;

        Set<String> written = new LinkedHashSet<>();
        collectAssignedLhsNames(thenSub, written);
        collectAssignedLhsNames(elseSub, written);
        for (String bv : written) {
            String v = ctx.logicalName(bv);
            SeqVal thenVal = thenSigma.containsKey(v) ? thenSigma.get(v) : sigmaLookup(v, sigma);
            SeqVal elseVal = elseSigma.containsKey(v) ? elseSigma.get(v) : sigmaLookup(v, sigma);
            if (renderSeqVal(thenVal).equals(renderSeqVal(elseVal))) {
                sigma.put(v, thenVal);
            } else {
                sigma.put(v, SeqVal.cond(cond, thenVal, elseVal));
            }
        }
        return true;
    }

    /**
     * Achata o valor simbólico final de {@code varName} numa lista de casos {@code (guardas, valor)}
     * mutuamente exclusivos e exaustivos, e emite uma cláusula {@code ensures} por caso — a última
     * atribuição (textualmente) a uma variável já reflete TODOS os comandos anteriores da sequência
     * que a tocam, ao contrário do caminho antigo (uma cláusula por comando, incluindo cláusulas de
     * "moldura" que ficam falsas quando um comando posterior sobrescreve a variável).
     */
    private static void emitSequentialCases(
            String varName, SeqVal val, List<String> ensures, BxmlTranslateContext ctx) {
        if (!val.isCond() && ("\\old(" + varName + ")").equals(val.literal())) {
            return;
        }
        // varName é o nome lógico (chave de sigma); o tipo é guardado pelo nome B
        boolean setValued = ExpressionSort.ofName(varName, ctx).isSetLike()
                || (ctx != null && ctx.variableLogicTypes().keySet().stream()
                        .anyMatch(b -> !b.equals(varName) && varName.equals(ctx.logicalName(b))
                                && ExpressionSort.ofName(b, ctx).isSetLike()));
        List<Map.Entry<List<String>, String>> cases = new ArrayList<>();
        flattenSeqValCases(val, new ArrayList<>(), cases);
        for (Map.Entry<List<String>, String> c : cases) {
            String eq = setValued
                    ? "equals(" + varName + ", " + c.getValue() + ")"
                    : varName + " == " + c.getValue();
            List<String> guards = c.getKey();
            ensures.add(guards.isEmpty() ? eq : "(" + String.join(" && ", guards) + ") ==> (" + eq + ")");
        }
    }

    private static void flattenSeqValCases(
            SeqVal val, List<String> guards, List<Map.Entry<List<String>, String>> out) {
        if (!val.isCond()) {
            out.add(Map.entry(List.copyOf(guards), val.literal()));
            return;
        }
        // Cada guarda é isolada entre parênteses: val.cond() pode conter "||" (ou outro operador de
        // precedência menor que "&&") e a lista inteira é depois unida com " && " por
        // emitSequentialCases — sem isto, "A || B" como guarda viraria "... && A || B && ..." e o
        // "||" escaparia da conjunção pretendida.
        guards.add("(" + val.cond() + ")");
        flattenSeqValCases(val.thenVal(), guards, out);
        guards.remove(guards.size() - 1);
        guards.add("!(" + val.cond() + ")");
        flattenSeqValCases(val.elseVal(), guards, out);
        guards.remove(guards.size() - 1);
    }

    /**
     * Procura {@code ANY_Sub} no topo de um {@code <Body>} (atravessando {@code Bloc_Sub}); útil para o
     * gerador de operações ghost decidir se a operação tem contrato ghost derivado de {@code ANY_Sub}.
     */
    public static Element findTopLevelAnySub(Element body) {
        if (body == null) return null;
        Element sub = BxmlDomUtils.firstSubChild(body);
        while (sub != null && "Bloc_Sub".equals(sub.getLocalName())) {
            sub = BxmlDomUtils.firstSubChild(sub);
        }
        if (sub != null && "ANY_Sub".equals(sub.getLocalName())) {
            return sub;
        }
        return null;
    }

    /**
     * {@code ANY v WHERE P THEN Q} → {@code \exists T v; P && (tradução de Q)} (uma única cláusula).
     *
     * <p>{@code ANY} escolhe UM valor válido (não "para todo"), e o estado resultante reflete essa
     * escolha — {@code \exists} com conjunção é a tradução fiel; {@code \forall ==>} (forma anterior)
     * era logicamente mais fraco e escondia o mesmo problema descrito abaixo.
     *
     * <p>Quando uma variável de {@code ANY} é definida por uma igualdade no {@code WHERE} (ex.
     * {@code new_Todo = Todo - {chosen}}) e usada como único RHS de uma atribuição direta no
     * {@code THEN} (ex. {@code Todo := new_Todo}), essa variável é eliminada do quantificador: a
     * igualdade do {@code WHERE} não é emitida, a atribuição correspondente traduz a expressão
     * definidora diretamente, e as demais referências à variável auxiliar (se houver) são
     * substituídas pelo nome da variável real (pós-estado) — evita um existencial supérfluo quando
     * ele é só um alias para o novo valor de outra variável, e usa o nome mais natural (a própria
     * variável de estado) nas cláusulas seguintes.
     *
     * <p>Referências no {@code WHERE} a variáveis atribuídas no {@code THEN} são pré-estado (B
     * avalia a guarda antes da substituição) — por isso levam {@code \old(...)}, o que a tradução
     * anterior não fazia.
     *
     * <p>A tradução das atribuições em {@code Then} reusa {@link #walkSubstitution} (mesmas regras
     * que {@code Initialisation} / corpos de operação).
     */
    /**
     * Análise de aliases de um {@code ANY_Sub}: quais variáveis ligadas ({@code WHERE aux = expr})
     * são alias PURO de uma variável REAL, via {@code real := aux} direto no {@code THEN} —
     * extraído de {@link #translateAnySubAsExists} (que consome {@code eliminated()} para omitir
     * binders desnecessários do {@code \exists} gerado) para também ser reutilizado por {@link
     * BxmlComprehensionRegistry}: uma compreensão referenciando o alias diretamente (ex. {@code ih}
     * em {@code ih(ii)}, dentro de {@code {ii|ii:player_islands(pp) & ih(ii)<=0}} em
     * RulerOfTheSeas's {@code InvestOnResources}) precisa ver a variável REAL ({@code
     * island_happiness}) como sua livre — não o alias, transitório e sem sentido fora do escopo do
     * próprio {@code ANY} (nem findável como uma variável de máquina, o que rejeitava o registo da
     * compreensão por tipo de binder não-simples).
     */
    record AnySubAliasInfo(
            List<Element> varIds,
            Set<String> anyVarNames,
            List<Element> guardConjuncts,
            List<Element> thenSubs,
            Map<String, Element> definingExpr,
            Map<String, Element> definingConjunct,
            Map<String, String> aliasRealName,
            Map<String, Element> aliasAssign,
            Set<String> eliminated) {

        /** {@code aux -> real} só para as variáveis efetivamente eliminadas (ver {@link #eliminated}). */
        Map<String, String> eliminatedAliasToRealNames() {
            Map<String, String> out = new LinkedHashMap<>();
            for (String alias : eliminated) {
                out.put(alias, aliasRealName.get(alias));
            }
            return out;
        }
    }

    /** {@code null} se {@code anySub} não tiver a forma esperada ({@code Variables}/{@code Pred}/{@code Then}). */
    static AnySubAliasInfo analyzeAnySubAliases(Element anySub) {
        if (anySub == null) return null;
        Element vars = BxmlDomUtils.firstChildElement(anySub, "Variables");
        Element predEl = BxmlDomUtils.firstChildElement(anySub, "Pred");
        Element thenEl = BxmlDomUtils.firstChildElement(anySub, "Then");
        if (vars == null || predEl == null || thenEl == null) {
            return null;
        }
        List<Element> varIds = new ArrayList<>();
        for (Element e : BxmlDomUtils.directExpChildren(vars)) {
            if ("Id".equals(e.getLocalName())) varIds.add(e);
        }
        if (varIds.isEmpty()) {
            return null;
        }
        Set<String> anyVarNames = new LinkedHashSet<>();
        for (Element vid : varIds) {
            String n = vid.getAttribute("value");
            if (n != null && !n.isBlank()) anyVarNames.add(n.trim());
        }

        List<Element> guardConjuncts = topLevelConjuncts(BxmlDomUtils.firstSubChild(predEl));
        Element thenSub = BxmlDomUtils.firstSubChild(thenEl);
        List<Element> thenSubs = topLevelParallelSubs(thenSub);

        // auxVar -> (expressão definidora, conjunto do WHERE que a declara) para "auxVar = expr".
        Map<String, Element> definingExpr = new LinkedHashMap<>();
        Map<String, Element> definingConjunct = new LinkedHashMap<>();
        for (Element c : guardConjuncts) {
            if (!"Exp_Comparison".equals(c.getLocalName()) || !"=".equals(c.getAttribute("op"))) {
                continue;
            }
            Element[] pair = BxmlExpressionToAcsl.twoDirectExpChildren(c);
            if (pair[0] == null || pair[1] == null) continue;
            String lhsName = soleIdName(pair[0]);
            String rhsName = soleIdName(pair[1]);
            if (lhsName != null && anyVarNames.contains(lhsName) && !definingExpr.containsKey(lhsName)) {
                definingExpr.put(lhsName, pair[1]);
                definingConjunct.put(lhsName, c);
            } else if (rhsName != null && anyVarNames.contains(rhsName) && !definingExpr.containsKey(rhsName)) {
                definingExpr.put(rhsName, pair[0]);
                definingConjunct.put(rhsName, c);
            }
        }

        // auxVar -> nome da variável real atribuída via "real := auxVar" (alias direto) no THEN.
        Map<String, String> aliasRealName = new LinkedHashMap<>();
        Map<String, Element> aliasAssign = new LinkedHashMap<>();
        for (Element s : thenSubs) {
            if (!"Assignement_Sub".equals(s.getLocalName())) continue;
            Element lhsEl = BxmlDomUtils.firstChildElement(s, "Variables");
            Element rhsEl = BxmlDomUtils.firstChildElement(s, "Values");
            if (lhsEl == null || rhsEl == null) continue;
            List<Element> lhsIds = BxmlDomUtils.directExpChildren(lhsEl);
            List<Element> rhsVals = BxmlDomUtils.directExpChildren(rhsEl);
            if (lhsIds.size() != 1 || rhsVals.size() != 1 || !"Id".equals(lhsIds.get(0).getLocalName())) {
                continue;
            }
            String auxName = soleIdName(rhsVals.get(0));
            if (auxName == null || !definingExpr.containsKey(auxName) || aliasRealName.containsKey(auxName)) {
                continue;
            }
            String realName = lhsIds.get(0).getAttribute("value").trim();
            if (realName.isBlank()) continue;
            aliasRealName.put(auxName, realName);
            aliasAssign.put(auxName, s);
        }

        Set<String> eliminated = new LinkedHashSet<>(definingExpr.keySet());
        eliminated.retainAll(aliasRealName.keySet());

        return new AnySubAliasInfo(
                varIds, anyVarNames, guardConjuncts, thenSubs, definingExpr, definingConjunct,
                aliasRealName, aliasAssign, eliminated);
    }

    public static String translateAnySubAsExists(Element anySub, BxmlTranslateContext ctx) {
        return translateAnySubAsExists(anySub, ctx, Set.of());
    }

    /**
     * @param outerOldNames variáveis atribuídas pelo {@code ||} que contém este ANY: o guarda e os
     *     lados direitos do ANY também as leem no pré-estado.
     */
    static String translateAnySubAsExists(
            Element anySub, BxmlTranslateContext ctx, Set<String> outerOldNames) {
        if (anySub == null) return "";
        AnySubAliasInfo info = analyzeAnySubAliases(anySub);
        if (info == null) return "";
        Element predEl = BxmlDomUtils.firstChildElement(anySub, "Pred");
        Element thenSub = BxmlDomUtils.firstSubChild(BxmlDomUtils.firstChildElement(anySub, "Then"));
        List<Element> varIds = info.varIds();
        List<Element> guardConjuncts = info.guardConjuncts();
        List<Element> thenSubs = info.thenSubs();
        Map<String, Element> definingExpr = info.definingExpr();
        Map<String, Element> definingConjunct = info.definingConjunct();
        Map<String, String> aliasRealName = info.aliasRealName();
        Map<String, Element> aliasAssign = info.aliasAssign();
        Set<String> eliminated = info.eliminated();
        // x : seq(T) no WHERE: o ligador é uma \list<T> na guarda e no THEN (BxmlOperandShapes)
        List<String> anyVarNames = new ArrayList<>();
        for (Element vid : varIds) {
            anyVarNames.add(vid.getAttribute("value").trim());
        }
        ctx = ctx.withLocalSequenceTypes(predEl == null ? null : BxmlDomUtils.firstPredChild(predEl), anyVarNames);

        // NÃO retorna cedo se binders ficar vazio: um ANY cuja(s) ÚNICA(S) variável(is) ligada(s)
        // é/são eliminada(s) (ex.: "ANY ih WHERE ih = island_happiness <+ %ii.(...) THEN
        // island_happiness := ih || ... END", RulerOfTheSeas's InvestOnResources/InvestOnHappiness)
        // ainda tem conteúdo genuíno a traduzir — a própria atribuição-alias vira
        // "island_happiness == <+ expressão>" dentro de thenParts abaixo (ver o ramo
        // "auxHere != null"), mais quaisquer OUTRAS atribuições paralelas no mesmo THEN. Retornar
        // "" aqui (como uma versão anterior fazia, para evitar o "\exists ;" sintaticamente inválido
        // de binders vazio) descartava esse conteúdo inteiro: o chamador
        // (GhostOperationsCiGenerator#buildGhostOperations) trata "" como "nada a traduzir" e
        // SILENCIOSAMENTE pula a operação toda — sem erro, sem log — daí InvestOnResources/
        // InvestOnHappiness nunca ganharem operação ghost nenhuma em ghost_operations.ci, apesar de
        // claramente mutarem várias variáveis abstratas. AttackPlayer nunca expôs isto porque as
        // suas próprias variáveis ligadas do ANY (attacker_happiness/victim_happiness, via SIGMA) só
        // aparecem em COMPARAÇÕES no THEN, nunca como alvo de "realVar := auxVar", logo nunca são
        // "eliminadas" e sempre sobra pelo menos um binder. Ver o retorno no fim desta função:
        // omite só o PREFIXO "\exists binders;" quando binders está vazio, preservando
        // guardText/thenText.
        List<String> binders = new ArrayList<>();
        for (Element vid : varIds) {
            String vn = vid.getAttribute("value").trim();
            if (vn.isBlank() || eliminated.contains(vn)) {
                continue;
            }
            String ty = BinderType.of(vid, predEl == null ? null : BxmlDomUtils.firstPredChild(predEl), ctx);
            binders.add(ty + " " + vn);
        }

        Set<String> assignedRealNames = new LinkedHashSet<>();
        collectAssignedLhsNames(thenSub, assignedRealNames);
        if (outerOldNames != null) {
            assignedRealNames.addAll(outerOldNames);
        }

        List<String> guardParts = new ArrayList<>();
        for (Element c : guardConjuncts) {
            if (eliminated.stream().anyMatch(v -> c == definingConjunct.get(v))) {
                continue;
            }
            String t = BxmlPredicateToAcsl.translatePropertyPred(c, ctx).trim();
            if (t.isBlank()) continue;
            t = applyOldWrapping(t, acslNames(assignedRealNames, ctx));
            t = renameEliminatedAuxVars(t, eliminated, aliasRealName);
            guardParts.add(t);
        }

        List<String> thenParts = new ArrayList<>();
        for (Element s : thenSubs) {
            String auxHere = null;
            for (String aux : eliminated) {
                if (aliasAssign.get(aux) == s) {
                    auxHere = aux;
                    break;
                }
            }
            if (auxHere != null) {
                // "realVar := auxVar" com auxVar eliminada -> "realVar := <expressão definidora>".
                // Só o RHS (a expressão definidora) é pré-estado; o LHS é a própria variável real
                // sendo definida (pós-estado) e não pode levar \old — por isso wrapLhsVarsInRhsWithOld
                // (que separa LHS/RHS) em vez de applyOldWrapping (que embrulharia os dois lados).
                Element realIdEl = BxmlDomUtils.directExpChildren(BxmlDomUtils.firstChildElement(s, "Variables")).get(0);
                // V := W <+ %z.(..): forma pontual já com o pré-estado resolvido (o pós-passe
                // textual estragaria a segunda implicação — ver overwriteLambdaAssignmentPointwise)
                String pointwise = GeneralizedQuantifierTranslator.overwriteLambdaAssignmentPointwise(
                        realIdEl, definingExpr.get(auxHere), ctx, ctx.plusPreStateNames(assignedRealNames));
                if (pointwise != null) {
                    thenParts.add(renameEliminatedAuxVars(pointwise, eliminated, aliasRealName));
                    continue;
                }
                String eq = BxmlExpressionToAcsl.formatEquality(realIdEl, definingExpr.get(auxHere), ctx);
                thenParts.add(wrapLhsVarsInRhsWithOld(eq, acslNames(assignedRealNames, ctx)));
                continue;
            }
            List<String> tmp = new ArrayList<>();
            walkSubstitution(s, tmp, ctx, assignedRealNames);
            for (String t : tmp) {
                thenParts.add(renameEliminatedAuxVars(t, eliminated, aliasRealName));
            }
        }

        // Cada parte (guarda ou then) pode já ser uma implicação inteira "(cond) ==> (concl)" (ex.:
        // vinda de parseIfSubAsConditionalEnsures, quando o THEN do ANY tem um If_Sub com ambos os
        // ramos). Em ACSL "&&" liga mais forte que "==>": sem parênteses à VOLTA de CADA implicação
        // completa antes do join, "A ==> B && C ==> D" (2 implicações concatenadas) analisa como
        // "(A && B) ==> (C ==> D)... " (associação errada, à direita) em vez de "(A==>B) && (C==>D)"
        // — corrompendo silenciosamente o significado (sem erro de parse) sempre que o THEN do ANY
        // tiver mais de uma cláusula condicional (ex.: If_Sub com Then E Else).
        String guardText =
                guardParts.isEmpty() ? "\\true" : String.join(" && ", parenthesizeEach(guardParts));
        String thenText =
                thenParts.isEmpty() ? "\\true" : String.join(" && ", parenthesizeEach(thenParts));
        if (binders.isEmpty()) {
            // Todas as variáveis do ANY foram eliminadas como alias puro — nada resta para
            // quantificar existencialmente, "\exists ;" seria sintaxe ACSL inválida. O conteúdo
            // (guarda + corpo, já com os aliases substituídos pela variável real) é uma conjunção
            // comum, não mais existencial.
            return guardText + " && " + thenText;
        }
        return "\\exists " + String.join(", ", binders) + "; " + guardText + " && " + thenText;
    }

    /**
     * {@code LET x, y BE x = E & y = F IN S END} → {@code \\exists T x, T y; (x == E) && (y == F)
     * && post(S)}, como o B2ACSLRules. Os valores e o corpo leem o pré-estado ({@code \\old}) das
     * variáveis que o corpo atribui; um LET aninhado gera um {@code \\exists} dentro do outro.
     */
    private static String translateLetSubAsExists(
            Element letSub, BxmlTranslateContext ctx, Set<String> outerOldNames) {
        Element varsEl = BxmlDomUtils.firstChildElement(letSub, "Variables");
        Element valuesEl = BxmlDomUtils.firstChildElement(letSub, "Values");
        Element thenEl = BxmlDomUtils.firstChildElement(letSub, "Then");
        Element thenSub = thenEl == null ? null : BxmlDomUtils.firstSubChild(thenEl);
        if (varsEl == null || valuesEl == null || thenSub == null) {
            return Unsupported.marker("LET");
        }
        Map<String, Element> idByName = new LinkedHashMap<>();
        for (Element id : BxmlDomUtils.directExpChildren(varsEl)) {
            if ("Id".equals(id.getLocalName())) {
                idByName.put(id.getAttribute("value").trim(), id);
            }
        }
        Set<String> assignedRealNames = new LinkedHashSet<>();
        collectAssignedLhsNames(thenSub, assignedRealNames);
        if (outerOldNames != null) {
            assignedRealNames.addAll(outerOldNames);
        }
        List<String> binders = new ArrayList<>();
        for (Map.Entry<String, Element> e : idByName.entrySet()) {
            binders.add(BinderType.of(e.getValue(), null, ctx)
                    + " " + e.getKey());
        }
        List<String> parts = new ArrayList<>();
        for (Node n = valuesEl.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (!(n instanceof Element val) || !"Valuation".equals(val.getLocalName())) continue;
            Element idEl = idByName.get(val.getAttribute("ident").trim());
            List<Element> exps = BxmlDomUtils.directExpChildren(val);
            if (idEl == null || exps.isEmpty()) {
                return Unsupported.marker("LET");
            }
            String eq = BxmlExpressionToAcsl.formatEquality(idEl, exps.get(0), ctx);
            parts.add(assignedRealNames.isEmpty() ? eq : applyOldWrapping(eq, acslNames(assignedRealNames, ctx)));
        }
        List<String> thenParts = new ArrayList<>();
        walkSubstitution(thenSub, thenParts, ctx, assignedRealNames);
        parts.addAll(thenParts);
        String body = parts.isEmpty() ? "\\true" : String.join(" && ", parenthesizeEach(parts));
        return binders.isEmpty() ? body : "\\exists " + String.join(", ", binders) + "; " + body;
    }

    private static List<String> parenthesizeEach(List<String> parts) {
        List<String> out = new ArrayList<>(parts.size());
        for (String p : parts) {
            out.add("(" + p + ")");
        }
        return out;
    }

    private static String soleIdName(Element e) {
        return e != null && "Id".equals(e.getLocalName()) ? e.getAttribute("value").trim() : null;
    }

    /** Filhos diretos de um {@code Nary_Pred op='&'}, ou {@code [predRoot]} se não for uma conjunção. */
    private static List<Element> topLevelConjuncts(Element predRoot) {
        List<Element> out = new ArrayList<>();
        if (predRoot == null) return out;
        if ("Nary_Pred".equals(predRoot.getLocalName()) && "&".equals(predRoot.getAttribute("op"))) {
            out.addAll(BxmlDomUtils.directExpChildren(predRoot));
        } else {
            out.add(predRoot);
        }
        return out;
    }

    /** Filhos diretos de um {@code Nary_Sub op='||'}, ou {@code [thenSub]} se não for paralela. */
    private static List<Element> topLevelParallelSubs(Element thenSub) {
        List<Element> out = new ArrayList<>();
        if (thenSub == null) return out;
        if ("Nary_Sub".equals(thenSub.getLocalName()) && "||".equals(thenSub.getAttribute("op"))) {
            out.addAll(BxmlDomUtils.directExpChildren(thenSub));
        } else {
            out.add(thenSub);
        }
        return out;
    }

    /**
     * Troca (fronteira de palavra) cada variável eliminada pelo nome da variável real
     * correspondente. Visibilidade de pacote: também usada por {@code
     * BxmlComprehensionRegistry#appendComprehensionAxiom} para substituir, no CORPO da própria
     * compreensão (ex. {@code ih(ii)} -> {@code function_apply(island_happiness,ii)}), o mesmo
     * alias que {@code freeVarsForComprehension} já exclui da sua lista de parâmetros livres — sem
     * isto o corpo ainda referenciaria {@code ih} cru, sem declaração nenhuma no axioma gerado
     * ("unbound logic variable").
     */
    static String renameEliminatedAuxVars(
            String text, Set<String> eliminated, Map<String, String> aliasRealName) {
        String out = text;
        for (String aux : eliminated) {
            String real = aliasRealName.get(aux);
            if (real == null) continue;
            out =
                    out.replaceAll(
                            "(?<![A-Za-z0-9_])" + Pattern.quote(aux) + "(?![A-Za-z0-9_])",
                            Matcher.quoteReplacement(real));
        }
        return out;
    }

    private static void parseSimultaneous(
            Element narySub, List<String> ensures, BxmlTranslateContext ctx, Set<String> outerOldNames) {
        NodeList children = narySub.getChildNodes();

        // Em substituição paralela (||), todas as RHS — e as condições/ramos de If_Sub/Select
        // aninhados, mesmo dentro de Then/Else — usam o pré-estado de TODAS as variáveis
        // atribuídas em qualquer ramo deste grupo (não só as de Assignement_Sub diretos).
        Set<String> allLhsNames = new LinkedHashSet<>(outerOldNames);
        for (int i = 0; i < children.getLength(); i++) {
            Node n = children.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            Element ch = (Element) n;
            if ("Attr".equals(ch.getLocalName())) continue;
            collectAssignedLhsNames(ch, allLhsNames);
        }

        for (int i = 0; i < children.getLength(); i++) {
            Node n = children.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            Element ch = (Element) n;
            if ("Attr".equals(ch.getLocalName())) continue;
            if ("Assignement_Sub".equals(ch.getLocalName())) {
                parseAssignementSub(ch, ensures, ctx, allLhsNames);
            } else if ("Becomes_In".equals(ch.getLocalName())) {
                parseBecomesInSub(ch, ensures, ctx, allLhsNames);
            } else if ("Becomes_Such_That".equals(ch.getLocalName())) {
                parseBecomesSuchThatSub(ch, ensures, ctx, allLhsNames);
            } else if ("If_Sub".equals(ch.getLocalName())) {
                parseIfSubAsConditionalEnsures(ch, ensures, ctx, allLhsNames);
            } else if ("Select".equals(ch.getLocalName())) {
                parseSelectAsConditionalEnsures(ch, ensures, ctx, allLhsNames);
            } else if ("Operation_Call".equals(ch.getLocalName())) {
                parseOperationCall(ch, ensures, ctx, allLhsNames);
            } else {
                // ANY, BEGIN, CHOICE, ... como operando de ||: mesmo caminho do topo, com o
                // pré-estado do grupo inteiro (antes eram descartados sem aviso).
                walkSubstitution(ch, ensures, ctx, allLhsNames);
            }
        }
    }

    /**
     * {@code pp <-- op(a)}: a saída definida pela operação chamada ({@code pp == E[a/x]}, ver
     * {@link OperationCallOutputSpecs}); o lado direito lê o pré-estado das variáveis atribuídas.
     */
    private static void parseOperationCall(
            Element call, List<String> ensures, BxmlTranslateContext ctx, Set<String> oldNames) {
        List<String> clauses = OperationCallOutputSpecs.outputClauses(call, ctx);
        for (String c : clauses) {
            ensures.add(oldNames == null || oldNames.isEmpty() ? c : wrapLhsVarsInRhsWithOld(c, acslNames(oldNames, ctx)));
        }
        Element outs = BxmlDomUtils.firstChildElement(call, "Output_Parameters");
        if (clauses.isEmpty() && outs != null && !BxmlDomUtils.directExpChildren(outs).isEmpty()) {
            // como o B2ACSLRules: a chamada não entra no ensures (o resto do corpo sim), com WARNING
            String opName = "?";
            for (Node n = call.getParentNode(); n instanceof Element e; n = n.getParentNode()) {
                if ("Operation".equals(e.getLocalName())) {
                    opName = e.getAttribute("name");
                    break;
                }
                if ("Initialisation".equals(e.getLocalName())) {
                    opName = "INITIALISATION";
                    break;
                }
            }
            Element nameEl = BxmlDomUtils.firstChildElement(call, "Name");
            Element nameId = nameEl == null ? null : BxmlDomUtils.firstChildElement(nameEl, "Id");
            String callee = nameId == null ? "?" : nameId.getAttribute("value").trim();
            TranslationWarnings.add(TranslationWarnings.component(call) + "." + opName + ": call to "
                    + callee + " omitted from ensures (line " + TranslationWarnings.line(call) + ")");
        }
    }

    /**
     * B {@code CHOICE S1 OR ... OR Sn END} (6.6 B Language Reference Manual):
     * {@code [CHOICE S1 OR...OR Sn END]P ⇔ [S1]P ∧...∧[Sn]P}. Ao contrário de {@code If_Sub}/
     * {@code Select} (guardados por uma condição B observável, logo cada ramo pode virar uma
     * implicação separada — ver {@link #parseIfSubAsConditionalEnsures}), CHOICE não tem
     * nenhuma condição: a implementação é livre de escolher QUALQUER ramo, e nada no contrato
     * distingue qual foi. Múltiplas cláusulas {@code ensures} separadas seriam conjuntivas
     * (afirmariam TODOS os ramos simultaneamente — falso, só um corre), por isso aqui é sempre
     * UMA única cláusula: a DISJUNÇÃO do que cada ramo estabelece (cada ramo traduzido
     * recursivamente via {@link #walkSubstitution}, as suas próprias cláusulas juntas em "&&" —
     * tudo o que esse ramo por si só garante — e os ramos juntos em "||"). Cada ramo diz também que
     * fica igual a variável de estado que só outro ramo altera ({@link #branchFrames}); um ramo
     * {@code skip} é só isso.
     */
    private static void parseChoiceAsDisjunctiveEnsures(
            Element narySub, List<String> ensures, BxmlTranslateContext ctx, Set<String> oldNames) {
        List<Element> branches = subChildren(narySub);
        List<List<String>> frames = branchFrames(narySub, branches, ctx);
        // cada ramo lê o pré-estado, também do que só outro ramo altera
        Set<String> branchOldNames = new LinkedHashSet<>(oldNames);
        for (Element b : branches) collectAssignedLhsNames(b, branchOldNames);
        List<String> branchClauses = new ArrayList<>();
        for (int i = 0; i < branches.size(); i++) {
            List<String> parts = new ArrayList<>();
            walkSubstitution(branches.get(i), parts, ctx, branchOldNames);
            parts.addAll(frames.get(i));
            List<String> clauses = parenthesizeLooseClauses(parts);
            branchClauses.add(
                    clauses.isEmpty() ? "\\true"
                            : clauses.size() == 1 ? clauses.get(0) : "(" + String.join(" && ", clauses) + ")");
        }
        if (branchClauses.isEmpty()) return;
        ensures.add(
                branchClauses.size() == 1
                        ? branchClauses.get(0)
                        : "(" + String.join(" || ", branchClauses) + ")");
    }

    /** Entre parênteses as cláusulas que {@code &&} e {@code ||} partiriam: implicação, disjunção, quantificador. */
    private static List<String> parenthesizeLooseClauses(List<String> parts) {
        return parts.stream().map(p -> LOOSE_CLAUSE.matcher(p).find() ? "(" + p + ")" : p).toList();
    }

    private static final Pattern LOOSE_CLAUSE =
            Pattern.compile("==>|\\|\\||\\\\(?:exists|forall|let)\\b");

    /**
     * Para cada ramo de {@code sub} (CHOICE, SELECT), as igualdades {@code v == \old(v)} das variáveis
     * de estado que outro ramo altera e este não. Sem elas, o contrato aceita uma implementação que
     * muda {@code v} nesse ramo. Saída não tem valor anterior: não entra.
     */
    private static List<List<String>> branchFrames(Element sub, List<Element> branches, BxmlTranslateContext ctx) {
        Set<String> all = new LinkedHashSet<>();
        for (Element b : branches) collectAssignedLhsNames(b, all);
        all.removeAll(enclosingOutputs(sub));
        List<List<String>> out = new ArrayList<>();
        for (Element b : branches) {
            Set<String> mine = new LinkedHashSet<>();
            collectAssignedLhsNames(b, mine);
            out.add(all.stream().filter(v -> !mine.contains(v)).map(v -> frameEquality(v, ctx)).toList());
        }
        return out;
    }

    private static List<String> enclosingOutputs(Element sub) {
        for (Node n = sub; n instanceof Element e; n = n.getParentNode()) {
            if ("Operation".equals(e.getLocalName())) return GhostContractPredicates.listOutputParameterNames(e);
        }
        return List.of();
    }

    /**
     * Recolhe recursivamente os nomes de variáveis atribuídas em toda a árvore de substituição
     * (LHS de {@code Assignement_Sub}, {@code Variables} de {@code Becomes_Such_That}/{@code
     * Becomes_In}), incluindo dentro de ramos {@code Then}/{@code Else}/{@code When} — para que uma
     * {@code ||} que engloba um {@code If_Sub}/{@code Select} saiba de TODAS as variáveis
     * simultaneamente atribuídas, mesmo as só atribuídas num dos ramos condicionais.
     *
     * <p>Pacote-visível (não {@code private}): também reusado por
     * {@link BxmlOperationsTranslator#translateLocalOperations} para o {@code assigns} de
     * LOCAL_OPERATIONS (ex. cv_struct's {@code lclear}) — mesma derivação de nomes atribuídos, sem
     * duplicar a lógica.
     */
    static void collectAssignedLhsNames(Element sub, Set<String> out) {
        if (sub == null) return;
        switch (sub.getLocalName()) {
            case "Assignement_Sub", "Becomes_Such_That", "Becomes_In" ->
                    collectAssignmentLhsNamesForSub(sub, out);
            case "Nary_Sub", "Bloc_Sub" -> collectChildSubAssignedLhsNames(sub, out);
            case "If_Sub" -> collectIfSubAssignedLhsNames(sub, out);
            case "Select" -> collectSelectAssignedLhsNames(sub, out);
            // as saídas reais de pp <-- op(a) também são escritas
            case "Operation_Call" -> {
                Element outs = BxmlDomUtils.firstChildElement(sub, "Output_Parameters");
                if (outs != null) {
                    for (Element o : BxmlDomUtils.directExpChildren(outs)) {
                        if ("Id".equals(o.getLocalName()) && !o.getAttribute("value").isBlank()) {
                            out.add(o.getAttribute("value").trim());
                        }
                    }
                }
            }
            // as variáveis atribuídas no THEN de um ANY também são escritas pela substituição (as
            // ligadas do ANY nunca são atribuídas): sem isto, o pré-estado de um || ou do próprio
            // guarda do ANY não as conhece (RulerOfTheSeas NextTurn/AttackPlayer saíam sem \old)
            case "ANY_Sub" -> {
                Element then = BxmlDomUtils.firstChildElement(sub, "Then");
                if (then != null) {
                    collectAssignedLhsNames(BxmlDomUtils.firstSubChild(then), out);
                }
            }
            case "Skip" -> { /* nada a coletar */ }
            // LET, CASE, ASSERT, VAR, WHILE, …: desce nos filhos — o corpo pode ficar sem ensures
            // (sem tradução), mas o que ele atribui continua no frame (\old, assigns).
            default -> {
                for (org.w3c.dom.Node n = sub.getFirstChild(); n != null; n = n.getNextSibling()) {
                    if (n instanceof Element child && !"Attr".equals(child.getLocalName())) {
                        collectAssignedLhsNames(child, out);
                    }
                }
            }
        }
    }

    private static void collectAssignmentLhsNamesForSub(Element sub, Set<String> out) {
        Element vars = BxmlDomUtils.firstChildElement(sub, "Variables");
        if (vars == null) return;
        for (Element l : BxmlDomUtils.directExpChildren(vars)) {
            if ("Id".equals(l.getLocalName())) {
                String v = l.getAttribute("value");
                if (v != null && !v.isBlank()) {
                    out.add(BxmlExpressionToAcsl.translateBNamedConstant(v.trim()));
                }
            } else {
                String fname = functionOverrideTargetName(l);
                if (fname != null) {
                    out.add(fname);
                }
            }
        }
    }

    private static void collectChildSubAssignedLhsNames(Element sub, Set<String> out) {
        NodeList nl = sub.getChildNodes();
        for (int i = 0; i < nl.getLength(); i++) {
            Node n = nl.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            Element ch = (Element) n;
            if ("Attr".equals(ch.getLocalName())) continue;
            collectAssignedLhsNames(ch, out);
        }
    }

    private static void collectIfSubAssignedLhsNames(Element sub, Set<String> out) {
        Element thenEl = BxmlDomUtils.firstChildElement(sub, "Then");
        if (thenEl != null) collectAssignedLhsNames(BxmlDomUtils.firstSubChild(thenEl), out);
        Element elseEl = BxmlDomUtils.firstChildElement(sub, "Else");
        if (elseEl != null) collectAssignedLhsNames(BxmlDomUtils.firstSubChild(elseEl), out);
    }

    private static void collectSelectAssignedLhsNames(Element sub, Set<String> out) {
        Element whenClauses = BxmlDomUtils.firstChildElement(sub, "When_Clauses");
        if (whenClauses != null) {
            NodeList nl = whenClauses.getChildNodes();
            for (int i = 0; i < nl.getLength(); i++) {
                Node n = nl.item(i);
                if (n.getNodeType() != Node.ELEMENT_NODE) continue;
                Element when = (Element) n;
                if (!"When".equals(when.getLocalName())) continue;
                Element thenEl = BxmlDomUtils.firstChildElement(when, "Then");
                if (thenEl != null) collectAssignedLhsNames(BxmlDomUtils.firstSubChild(thenEl), out);
            }
        }
        Element elseEl = BxmlDomUtils.firstChildElement(sub, "Else");
        if (elseEl != null) collectAssignedLhsNames(BxmlDomUtils.firstSubChild(elseEl), out);
    }

    /**
     * {@code IF cond THEN body [ELSE body] END} → cláusulas {@code ensures} condicionais:
     * {@code (cond) ==> (efeito_then)} e, se existir {@code Else},
     * {@code !(cond) ==> (efeito_else)}.
     *
     * @param oldNames variáveis atribuídas simultaneamente noutro ramo da {@code ||} que engloba
     *        este {@code If_Sub} (vazio fora de {@code ||}) — a condição e os efeitos herdam o
     *        mesmo pré-estado para essas variáveis.
     */
    private static void parseIfSubAsConditionalEnsures(
            Element ifSub, List<String> ensures, BxmlTranslateContext ctx, Set<String> oldNames) {
        Element condEl = BxmlDomUtils.firstChildElement(ifSub, "Condition");
        Element thenEl = BxmlDomUtils.firstChildElement(ifSub, "Then");
        if (condEl == null || thenEl == null) return;

        Element thenSub = BxmlDomUtils.firstSubChild(thenEl);
        Element elseEl = BxmlDomUtils.firstChildElement(ifSub, "Else");
        Element elseSub = elseEl != null ? BxmlDomUtils.firstSubChild(elseEl) : null;

        Set<String> thenAssigned = new LinkedHashSet<>();
        collectAssignedLhsNames(thenSub, thenAssigned);
        Set<String> elseAssigned = new LinkedHashSet<>();
        collectAssignedLhsNames(elseSub, elseAssigned);

        // B avalia a condição no PRÉ-estado, antes de qualquer efeito deste If_Sub — variáveis que
        // este próprio If atribui (em qualquer ramo) precisam de \old() na condição, mesmo FORA de
        // uma substituição paralela (||) que engloba (oldNames herdado só cobre atribuições de
        // ramos IRMÃOS da ||; aqui cobre as atribuições PRÓPRIAS deste If, sempre necessárias —
        // sem isto, "IF counter < max THEN counter := counter+1 END" gerava "counter < max ==> …"
        // com "counter" cru, que em ensures por omissão lê o PÓS-estado, não o valor testado).
        Set<String> condOldNames = new LinkedHashSet<>(oldNames);
        condOldNames.addAll(thenAssigned);
        condOldNames.addAll(elseAssigned);

        String cond = BxmlPredicateToAcsl.translateBodyPredicate(condEl, ctx);
        if (cond == null || cond.isBlank()) {
            ensures.add(Unsupported.marker("IF condition"));
            return;
        }
        if (!condOldNames.isEmpty()) {
            cond = applyOldWrapping(cond, acslNames(condOldNames, ctx));
        }

        emitConditionalEnsures(
                cond, thenSub, thenAssigned,
                out -> walkSubstitution(elseSub, out, ctx, oldNames), elseAssigned,
                ensures, ctx, oldNames);
    }

    /**
     * Núcleo comum do IF e do CASE: {@code (cond) ==> (e)} para cada ensures do ramo "então",
     * {@code !(cond) ==> (e)} para cada ensures do "senão" (produzido por {@code elseProducer},
     * depois do "então", na ordem do fonte) e os frames das variáveis atribuídas só num dos lados.
     */
    private static void emitConditionalEnsures(
            String cond, Element thenSub, Set<String> thenAssigned,
            java.util.function.Consumer<List<String>> elseProducer, Set<String> elseAssigned,
            List<String> ensures, BxmlTranslateContext ctx, Set<String> oldNames) {
        List<String> thenEnsures = new ArrayList<>();
        walkSubstitution(thenSub, thenEnsures, ctx, oldNames);
        for (String e : thenEnsures) {
            ensures.add("(" + cond + ") ==> (" + e + ")");
        }

        List<String> elseEnsures = new ArrayList<>();
        elseProducer.accept(elseEnsures);
        for (String e : elseEnsures) {
            ensures.add("!(" + cond + ") ==> (" + e + ")");
        }

        appendFrameEnsuresForAsymmetricBranches(thenAssigned, elseAssigned, cond, ensures, ctx);
    }

    /**
     * {@code CASE E OF EITHER v1 THEN S1 OR v2, v3 THEN S2 … ELSE S END END} com a estrutura do IF
     * equivalente {@code IF E = v1 THEN S1 ELSIF E = v2 or E = v3 THEN S2 … ELSE S END} (sem ELSE:
     * {@code ELSE skip}), como o B2ACSLRules. A condição de cada escolha é traduzida como a de um
     * IF (o predicado {@code E = v} é montado com cópias de E e dos valores) e lê o pré-estado das
     * variáveis que algum ramo do CASE atribui.
     */
    private static void parseCaseSubAsConditionalEnsures(
            Element caseSub, List<String> ensures, BxmlTranslateContext ctx, Set<String> oldNames) {
        Element valueEl = BxmlDomUtils.firstChildElement(caseSub, "Value");
        List<Element> caseExps = valueEl == null ? List.of() : BxmlDomUtils.directExpChildren(valueEl);
        Element choicesEl = BxmlDomUtils.firstChildElement(caseSub, "Choices");
        List<Element> choices = new ArrayList<>();
        if (choicesEl != null) {
            for (Node n = choicesEl.getFirstChild(); n != null; n = n.getNextSibling()) {
                if (n instanceof Element c && "Choice".equals(c.getLocalName())) choices.add(c);
            }
        }
        Element elseEl = BxmlDomUtils.firstChildElement(caseSub, "Else");
        Element elseSub = elseEl == null ? null : BxmlDomUtils.firstSubChild(elseEl);
        if (caseExps.isEmpty() || choices.isEmpty()) {
            ensures.add(Unsupported.marker("CASE"));
            return;
        }
        Set<String> condOldNames = new LinkedHashSet<>(oldNames);
        for (Element c : choices) {
            collectAssignedLhsNames(caseChoiceThen(c), condOldNames);
        }
        collectAssignedLhsNames(elseSub, condOldNames);
        emitCaseChain(caseExps.get(0), choices, 0, elseSub, condOldNames, ensures, ctx, oldNames);
    }

    private static void emitCaseChain(
            Element caseExp, List<Element> choices, int i, Element elseSub, Set<String> condOldNames,
            List<String> ensures, BxmlTranslateContext ctx, Set<String> oldNames) {
        Element choice = choices.get(i);
        Element thenSub = caseChoiceThen(choice);
        // OR v2, v3 THEN …: um <Value> por valor da escolha
        List<Element> values = new ArrayList<>();
        for (Node n = choice.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element v && "Value".equals(v.getLocalName())) {
                values.addAll(BxmlDomUtils.directExpChildren(v));
            }
        }
        String cond =
                values.isEmpty()
                        ? ""
                        : BxmlPredicateToAcsl.translateBodyPredicate(caseChoiceCondition(caseExp, values), ctx);
        if (cond == null || cond.isBlank()) {
            ensures.add(Unsupported.marker("CASE condition"));
            return;
        }
        if (!condOldNames.isEmpty()) {
            cond = applyOldWrapping(cond, acslNames(condOldNames, ctx));
        }
        Set<String> thenAssigned = new LinkedHashSet<>();
        collectAssignedLhsNames(thenSub, thenAssigned);
        Set<String> restAssigned = new LinkedHashSet<>();
        for (int k = i + 1; k < choices.size(); k++) {
            collectAssignedLhsNames(caseChoiceThen(choices.get(k)), restAssigned);
        }
        collectAssignedLhsNames(elseSub, restAssigned);
        emitConditionalEnsures(
                cond, thenSub, thenAssigned,
                out -> {
                    if (i + 1 < choices.size()) {
                        emitCaseChain(caseExp, choices, i + 1, elseSub, condOldNames, out, ctx, oldNames);
                    } else {
                        walkSubstitution(elseSub, out, ctx, oldNames);
                    }
                },
                restAssigned, ensures, ctx, oldNames);
    }


    private static Element caseChoiceThen(Element choice) {
        Element thenEl = BxmlDomUtils.firstChildElement(choice, "Then");
        return thenEl == null ? null : BxmlDomUtils.firstSubChild(thenEl);
    }

    /**
     * {@code <Condition>} com o predicado {@code E = v} (um valor) ou {@code E = v1 or E = v2 …},
     * montado com cópias dos nós de E e dos valores (fora da árvore do documento).
     */
    private static Element caseChoiceCondition(Element caseExp, List<Element> values) {
        org.w3c.dom.Document doc = caseExp.getOwnerDocument();
        String ns = caseExp.getNamespaceURI();
        Element cond = doc.createElementNS(ns, "Condition");
        List<Element> comparisons = new ArrayList<>();
        for (Element v : values) {
            Element cmp = doc.createElementNS(ns, "Exp_Comparison");
            cmp.setAttribute("op", "=");
            cmp.appendChild(caseExp.cloneNode(true));
            cmp.appendChild(v.cloneNode(true));
            comparisons.add(cmp);
        }
        if (comparisons.size() == 1) {
            cond.appendChild(comparisons.get(0));
        } else {
            Element or = doc.createElementNS(ns, "Nary_Pred");
            or.setAttribute("op", "or");
            for (Element cmp : comparisons) or.appendChild(cmp);
            cond.appendChild(or);
        }
        return cond;
    }

    /**
     * Uma variável atribuída SÓ num dos ramos (o outro é {@code skip}, implícito — {@code IF cond
     * THEN ... END} sem {@code ELSE} — ou explícito, ou simplesmente não a toca) fica INALTERADA
     * nesse ramo, mas sem uma cláusula {@code ensures} explícita o WP não tem garantia nenhuma
     * sobre o valor pós-estado dela quando o ramo oposto é tomado — cai para {@code \\at(v,
     * Post) == \\at(v, Post)} (trivial) em vez de {@code v == \\old(v)}. Adiciona a "cláusula de
     * frame" que falta em qualquer um dos lados.
     */
    private static void appendFrameEnsuresForAsymmetricBranches(
            Set<String> thenAssigned, Set<String> elseAssigned, String cond, List<String> ensures,
            BxmlTranslateContext ctx) {
        for (String v : thenAssigned) {
            if (!elseAssigned.contains(v)) {
                ensures.add("!(" + cond + ") ==> (" + frameEquality(v, ctx) + ")");
            }
        }
        for (String v : elseAssigned) {
            if (!thenAssigned.contains(v)) {
                ensures.add("(" + cond + ") ==> (" + frameEquality(v, ctx) + ")");
            }
        }
    }

    /** {@code v == \\old(v)} (escalar) ou {@code equals(v, \\old(v))} (conjunto/relação/função). */
    private static String frameEquality(String varName, BxmlTranslateContext ctx) {
        String n = ctx.logicalName(varName);
        if (ExpressionSort.ofName(varName, ctx).isSetLike()) {
            return "equals(" + n + ", \\old(" + n + "))";
        }
        return n + " == \\old(" + n + ")";
    }

    /**
     * {@code SELECT cond1 THEN body1 WHEN cond2 THEN body2 … [ELSE body] END} → cláusulas
     * {@code ensures} sequenciais: o i-ésimo {@code WHEN} só dispara se os anteriores falharam.
     * Depois dos efeitos, cada ramo diz o que não altera ({@link #branchFrames}), também o {@code
     * ELSE skip}. Sem {@code ELSE}, nada é dito para quando nenhuma guarda vale (em B a operação não
     * pode então ser chamada).
     *
     * @param oldNames variáveis atribuídas simultaneamente noutro ramo da {@code ||} que engloba
     *        este {@code Select} (vazio fora de {@code ||}).
     */
    private static void parseSelectAsConditionalEnsures(
            Element select, List<String> ensures, BxmlTranslateContext ctx, Set<String> oldNames) {
        Element whenClauses = BxmlDomUtils.firstChildElement(select, "When_Clauses");
        List<Element> condEls = new ArrayList<>();
        List<Element> thenSubs = new ArrayList<>();
        if (whenClauses != null) {
            NodeList children = whenClauses.getChildNodes();
            for (int i = 0; i < children.getLength(); i++) {
                Node n = children.item(i);
                if (n.getNodeType() != Node.ELEMENT_NODE) continue;
                Element when = (Element) n;
                if (!"When".equals(when.getLocalName())) continue;

                Element condEl = BxmlDomUtils.firstChildElement(when, "Condition");
                Element thenEl = BxmlDomUtils.firstChildElement(when, "Then");
                if (condEl == null || thenEl == null) continue;
                condEls.add(condEl);
                thenSubs.add(BxmlDomUtils.firstSubChild(thenEl));
            }
        }
        Element elseEl = BxmlDomUtils.firstChildElement(select, "Else");
        Element elseSub = elseEl != null ? BxmlDomUtils.firstSubChild(elseEl) : null;

        // Todas as guardas WHEN (e o ELSE, implicitamente "não nenhuma das anteriores") avaliam no
        // MESMO pré-estado, antes de qualquer efeito deste Select — variáveis atribuídas por
        // QUALQUER ramo (não só o que efetivamente disparar) precisam de \old() em TODAS as
        // condições, mesmo fora de uma substituição paralela (||) que engloba — mesmo motivo do
        // fix em parseIfSubAsConditionalEnsures.
        Set<String> condOldNames = new LinkedHashSet<>(oldNames);
        for (Element thenSub : thenSubs) {
            collectAssignedLhsNames(thenSub, condOldNames);
        }
        collectAssignedLhsNames(elseSub, condOldNames);

        List<Element> branches = new ArrayList<>(thenSubs);
        if (elseEl != null) branches.add(elseSub);
        List<List<String>> frames = branchFrames(select, branches, ctx);

        List<String> whenConds = new ArrayList<>();
        List<List<String>> whenEffects = new ArrayList<>();
        List<List<String>> whenFrames = new ArrayList<>();
        for (int i = 0; i < condEls.size(); i++) {
            String cond = BxmlPredicateToAcsl.translateBodyPredicate(condEls.get(i), ctx);
            if (cond == null || cond.isBlank()) {
                ensures.add(Unsupported.marker("WHEN condition"));
                continue;
            }
            if (!condOldNames.isEmpty()) {
                cond = applyOldWrapping(cond, acslNames(condOldNames, ctx));
            }

            List<String> branchEnsures = new ArrayList<>();
            walkSubstitution(thenSubs.get(i), branchEnsures, ctx, condOldNames);
            whenConds.add(cond);
            whenEffects.add(branchEnsures);
            whenFrames.add(frames.get(i));
        }

        List<String> frameEnsures = new ArrayList<>();
        List<String> priorConds = new ArrayList<>();
        for (int i = 0; i < whenConds.size(); i++) {
            String effectiveCond = selectWhenCondition(whenConds.get(i), priorConds);
            for (String e : whenEffects.get(i)) {
                ensures.add("(" + effectiveCond + ") ==> (" + e + ")");
            }
            for (String e : whenFrames.get(i)) {
                frameEnsures.add("(" + effectiveCond + ") ==> (" + e + ")");
            }
            priorConds.add(whenConds.get(i));
        }

        if (elseEl != null) {
            List<String> elseEnsures = new ArrayList<>();
            walkSubstitution(elseSub, elseEnsures, ctx, condOldNames);
            String elseCond = selectElseCondition(whenConds);
            for (String e : elseEnsures) {
                ensures.add("(" + elseCond + ") ==> (" + e + ")");
            }
            for (String e : frames.get(thenSubs.size())) {
                frameEnsures.add("(" + elseCond + ") ==> (" + e + ")");
            }
        }
        ensures.addAll(frameEnsures);
    }

    /** {@code Ci && !(C1) && … && !(C(i-1))}. */
    private static String selectWhenCondition(String cond, List<String> priorConds) {
        if (priorConds.isEmpty()) {
            return cond;
        }
        StringBuilder sb = new StringBuilder("(").append(cond).append(")");
        for (String prior : priorConds) {
            sb.append(" && !(").append(prior).append(")");
        }
        return sb.toString();
    }

    /** {@code !(C1 || C2 || … || Cn)}; {@code \\true} se não houver ramos {@code WHEN}. */
    private static String selectElseCondition(List<String> whenConds) {
        if (whenConds.isEmpty()) {
            return "\\true";
        }
        if (whenConds.size() == 1) {
            return "!(" + whenConds.get(0) + ")";
        }
        StringBuilder sb = new StringBuilder("!(");
        for (int i = 0; i < whenConds.size(); i++) {
            if (i > 0) {
                sb.append(" || ");
            }
            sb.append("(").append(whenConds.get(i)).append(")");
        }
        sb.append(")");
        return sb.toString();
    }

    /**
     * {@code Becomes_Such_That} (B: {@code v1,…,vn : (P)}) → {@code ensures P}. Em {@code P}, só
     * {@code v1,…,vn} têm o valor final ({@code vi$0} já sai {@code \old(vi)}); as outras variáveis
     * alteradas em paralelo ({@code oldNames}) são lidas no pré-estado e ficam com {@code \old}, como
     * no lado direito de uma atribuição ({@code vv :(vv > xx) || xx := 0} → {@code vv > \old(xx)}).
     */
    private static void parseBecomesSuchThatSub(
            Element becomesSuch, List<String> ensures, BxmlTranslateContext ctx, Set<String> oldNames) {
        Element predEl = BxmlDomUtils.firstChildElement(becomesSuch, "Pred");
        if (predEl == null) {
            return;
        }
        String p = BxmlPredicateToAcsl.translateInvariantContent(predEl, ctx);
        if (p == null || p.isBlank()) {
            return;
        }
        Set<String> preStateNames = new LinkedHashSet<>(oldNames);
        Set<String> own = new LinkedHashSet<>();
        collectAssignedLhsNames(becomesSuch, own);
        preStateNames.removeAll(own);
        ensures.add(applyOldWrappingWithRecordFields(p.trim(), acslNames(preStateNames, ctx)));
    }

    /**
     * {@code Becomes_In} (B: {@code v :: E}) → {@code belongs(v, E)} para cada variável em
     * {@code Variables} (pós-estado da operação / inicialização).
     */
    /**
     * {@code x :: S} → {@code belongs(x, S)} (ver {@link #becomesInMembershipEnsure}).
     * {@code x1, …, xn :: S} → {@code belongs(couple(couple(x1, x2), …), S)}: pelo Manual de
     * Referência do B (§6.12), S é um conjunto de n-uplas e {@code x1 |-> … |-> xn : S}. Com mais
     * de uma variável e S seta ou tipagem (FIN…), não há tradução (marcador, como no B2ACSLRules).
     * S é lido no pré-estado: as variáveis atribuídas (estas e as de {@code oldNames}) ficam com
     * {@code \\old} dentro de S (ex. {@code dado1, dado2, posicao :: {… | … posicao …}}).
     */
    private static void parseBecomesInSub(
            Element becomesIn, List<String> ensures, BxmlTranslateContext ctx, Set<String> oldNames) {
        Element vars = BxmlDomUtils.firstChildElement(becomesIn, "Variables");
        Element value = BxmlDomUtils.firstChildElement(becomesIn, "Value");
        if (vars == null || value == null) {
            return;
        }
        Element setExp = null;
        for (Element valExp : BxmlDomUtils.directExpChildren(value)) {
            setExp = valExp;
            break;
        }
        if (setExp == null) {
            return;
        }
        Set<String> preStateNames = new LinkedHashSet<>(oldNames == null ? Set.of() : oldNames);
        collectAssignedLhsNames(becomesIn, preStateNames);
        List<String> varTexts = new ArrayList<>();
        List<Element> varEls = new ArrayList<>();
        for (Element varExp : BxmlDomUtils.directExpChildren(vars)) {
            String v = BxmlExpressionToAcsl.translate(varExp, ctx);
            if (v != null && !v.isBlank()) {
                varTexts.add(v);
                varEls.add(varExp);
            }
        }
        if (varTexts.isEmpty()) {
            return;
        }
        if (varTexts.size() == 1) {
            String part = becomesInMembershipEnsure(varTexts.get(0), setExp, ctx, preStateNames);
            if (part != null && !part.isBlank()) {
                ensures.add(part);
            }
            return;
        }
        if (BxmlExpressionToAcsl.isFunctionArrowType(setExp)
                || BxmlExpressionToAcsl.isTotalSurjectionArrowType(setExp)
                || BxmlPredicateToAcsl.isFinTypingExp(setExp)) {
            ensures.add(Unsupported.marker(":: of several variables with an arrow or typing set"));
            return;
        }
        // valor C (saída *p, local) dentro do couple: termo lógico pelo tipo B (CValueToLogic), senão
        // o Frama-C recusa "invalid cast from Tuple<int32_t, int32_t> to Tuple<integer, integer>"
        List<String> terms = new ArrayList<>();
        for (int k = 0; k < varTexts.size(); k++) {
            terms.add(CValueToLogic.coerce(varEls.get(k), varTexts.get(k), ctx));
        }
        String element = terms.get(0);
        for (int k = 1; k < terms.size(); k++) {
            element = "couple(" + element + ", " + terms.get(k) + ")";
        }
        String setExprText = BxmlExpressionToAcsl.translate(setExp, ctx);
        if (setExprText == null || setExprText.isBlank()) {
            return;
        }
        ensures.add("belongs(" + element + ", " + applyOldWrapping(setExprText, acslNames(preStateNames, ctx)) + ")");
    }

    /**
     * {@code v :: S} — traduz o operador B {@code ::} (Becomes_In) para o predicado da B2ACSLLib
     * {@code becomes_element_of}, que tem duas sobrecargas conforme o tipo de {@code v}:
     * <ul>
     *   <li>{@code S} é o tipo função total B ({@code S --> T} / {@code S -->> T}): {@code v} é
     *       função — usa {@code becomes_element_of(v, dom, rng)}
     *       ({@code function_functions/becomes_element_of.acsl}); {@code -->} não existe como
     *       operador ACSL, então traduzir literalmente (como o tradutor genérico de expressões
     *       faria) produz sintaxe inválida. {@code -->>} (sobrejeção total) acrescenta
     *       {@code is_surjective(v, rng)}.</li>
     *   <li>{@code S} é uma expressão de conjunto literal: {@code v} é elemento simples — usa
     *       {@code belongs(v, S)} diretamente, em vez de {@code becomes_element_of(v, S)}: a
     *       sobrecarga de conjunto simples de {@code becomes_element_of}
     *       ({@code set_functions/becomes_element_of.acsl}) é DEFINIDA como
     *       {@code predicate becomes_element_of(integer x, Set<integer> e) = belongs(x, e);} — são
     *       equivalentes para o WP, e {@code belongs} é o nome pedido pela tradução literal da
     *       especificação B (prompt "contratos ACSL traduzidos literalmente", regra 3.1: {@code x
     *       :: S} vira {@code belongs(x, S)}).</li>
     * </ul>
     * Espelha {@code GhostOperationsCiGenerator#ghostMembershipEnsure} para o universo NÃO-ghost —
     * a mesma lacuna que aquele método já resolvia do lado ghost nunca tinha sido replicada aqui.
     */
    private static String becomesInMembershipEnsure(
            String v, Element setExp, BxmlTranslateContext ctx, Set<String> preStateNames) {
        if (BxmlExpressionToAcsl.isFunctionArrowType(setExp)
                || BxmlExpressionToAcsl.isTotalSurjectionArrowType(setExp)) {
            Element[] domRng = BxmlExpressionToAcsl.twoDirectExpChildren(setExp);
            if (domRng[0] == null || domRng[1] == null) return null;
            String domainSet = applyOldWrapping(
                    BxmlExpressionToAcsl.intervalOrSetComprehensionRef(domRng[0], ctx), acslNames(preStateNames, ctx));
            String rangeSet = applyOldWrapping(BxmlExpressionToAcsl.translate(domRng[1], ctx), acslNames(preStateNames, ctx));
            String base = "becomes_element_of(" + v + ", " + domainSet + ", " + rangeSet + ")";
            if (BxmlExpressionToAcsl.isTotalSurjectionArrowType(setExp)) {
                return base + " && is_surjective(" + v + ", " + rangeSet + ")";
            }
            return base;
        }
        if (BxmlPredicateToAcsl.isFinTypingExp(setExp)) {
            // v :: FIN(S) / FIN1(S): mesmo predicado de tipagem de v : FIN(S) (FIN não é um
            // conjunto da B2ACSLLib, então belongs(v, FIN(S)) não importaria).
            return BxmlPredicateToAcsl.finMembership(v, setExp, false, ctx);
        }
        String setExprText = BxmlExpressionToAcsl.translate(setExp, ctx);
        if (setExprText == null || setExprText.isBlank()) return null;
        return "belongs(" + v + ", " + applyOldWrapping(setExprText, acslNames(preStateNames, ctx)) + ")";
    }

    /**
     * @param extraLhsVarNames nomes adicionais de variáveis sendo atribuídas simultaneamente
     *        (substituição paralela {@code ||}) — também precisam de {@code \old} nas RHS.
     */
    private static void parseAssignementSub(
            Element assign, List<String> ensures, BxmlTranslateContext ctx,
            Set<String> extraLhsVarNames) {
        Element vars = BxmlDomUtils.firstChildElement(assign, "Variables");
        Element vals = BxmlDomUtils.firstChildElement(assign, "Values");
        if (vars == null || vals == null) return;
        List<Element> lhs = BxmlDomUtils.directExpChildren(vars);
        List<Element> rhs = BxmlDomUtils.directExpChildren(vals);

        // Nomes das variáveis LHS desta atribuição (em ACSL) — a RHS as usa em pré-estado.
        Set<String> lhsNames = new LinkedHashSet<>();
        for (Element l : lhs) {
            if ("Id".equals(l.getLocalName())) {
                String v = l.getAttribute("value");
                if (v != null && !v.isBlank()) {
                    lhsNames.add(BxmlExpressionToAcsl.translateBNamedConstant(v.trim()));
                }
            } else {
                String fname = functionOverrideTargetName(l);
                if (fname != null) {
                    lhsNames.add(fname);
                }
            }
        }
        lhsNames.addAll(extraLhsVarNames);

        // B: o lado direito lê o pré-estado. A forma pontual de uma lambda é montada direto com
        // esse escopo (\old dentro do \forall), em vez do texto pós-processado abaixo.
        Set<String> lhsBNames = new LinkedHashSet<>();
        for (Element l : lhs) {
            if ("Id".equals(l.getLocalName()) && !l.getAttribute("value").isBlank()) {
                lhsBNames.add(l.getAttribute("value").trim());
            }
        }
        lhsBNames.addAll(extraLhsVarNames);
        BxmlTranslateContext rhsCtx = ctx.plusPreStateNames(lhsBNames);

        int n = Math.min(lhs.size(), rhs.size());
        for (int i = 0; i < n; i++) {
            String pointwise =
                    GeneralizedQuantifierTranslator.lambdaAssignmentPointwise(lhs.get(i), rhs.get(i), ctx, rhsCtx);
            if (pointwise == null) {
                pointwise = GeneralizedQuantifierTranslator.overwriteLambdaAssignmentPointwise(
                        lhs.get(i), rhs.get(i), ctx, rhsCtx);
            }
            if (pointwise != null) {
                ensures.add(pointwise);
                continue;
            }
            String e = BxmlExpressionToAcsl.formatEquality(lhs.get(i), rhs.get(i), ctx);
            if (!lhsNames.isEmpty()) {
                e = wrapLhsVarsInRhsWithOld(e, acslNames(lhsNames, ctx));
            }
            ensures.add(e);
        }
    }

    /**
     * Nome da função sendo sobrescrita num LHS de açúcar de atribuição {@code f(x) := y} (BXML
     * {@code Binary_Exp op="("} cujo primeiro filho é o {@code Id} de {@code f}) — usado para
     * incluir {@code f} no conjunto de nomes LHS que precisam de {@code \old(...)} no RHS
     * (ver {@link BxmlExpressionToAcsl#formatEquality}, que traduz esta forma para {@code
     * equals(f, overwrite(f, singleton(couple(x, y))))}). {@code null} se {@code exp} não tiver
     * esta forma.
     */
    private static String functionOverrideTargetName(Element exp) {
        if (exp == null || !"Binary_Exp".equals(exp.getLocalName())) {
            return null;
        }
        if (!"(".equals(exp.getAttribute("op").trim())) {
            return null;
        }
        List<Element> children = BxmlDomUtils.directExpChildren(exp);
        if (children.isEmpty()) {
            return null;
        }
        Element f = children.get(0);
        if (!"Id".equals(f.getLocalName())) {
            return null;
        }
        String v = f.getAttribute("value");
        if (v == null || v.isBlank()) {
            return null;
        }
        return BxmlExpressionToAcsl.translateBNamedConstant(v.trim());
    }

    /**
     * Reescreve a RHS de um ensures ({@code l == r} ou {@code equals(l, r)}) substituindo
     * ocorrências de variáveis LHS por {@code \old(v)}, pois em ACSL a RHS usa o pré-estado.
     */
    private static String wrapLhsVarsInRhsWithOld(String ensure, Set<String> lhsVarNames) {
        String recordFieldwise = wrapRecordFieldwiseRhsWithOld(ensure, lhsVarNames);
        if (recordFieldwise != null) {
            return recordFieldwise;
        }
        int eqIdx = ensure.indexOf(" == ");
        if (eqIdx >= 0) {
            String lhsPart = ensure.substring(0, eqIdx);
            String rhsPart = ensure.substring(eqIdx + 4);
            return lhsPart + " == " + applyOldWrapping(rhsPart, lhsVarNames);
        }
        if (ensure.startsWith("equals(")) {
            int comma = topLevelCommaIndex(ensure, 7);
            if (comma >= 0) {
                String lhsPart = ensure.substring(0, comma);
                String rhsPart = ensure.substring(comma + 1, ensure.length() - 1);
                return lhsPart + ", " + applyOldWrapping(rhsPart, lhsVarNames) + ")";
            }
        }
        return ensure;
    }

    /**
     * Atribuição de registo campo a campo ({@code (pos__px == alvo__px) && (pos__py == alvo__py)},
     * ver {@code BxmlExpressionToAcsl#formatRecordVariableEquality}/{@code
     * formatRecordLiteralAssignment}): {@code \old} em cada lado direito, inclusive nos campos
     * {@code v__g} das variáveis atribuídas ({@code pos := rec(px : pos'py, py : pos'px)} →
     * {@code pos__px == \old(pos__py) && pos__py == \old(pos__px)}). O caminho geral corta no
     * primeiro {@code " == "} e não reconhece {@code pos__py} como leitura de {@code pos}. {@code
     * null} se {@code ensure} não for uma conjunção dessas.
     */
    private static String wrapRecordFieldwiseRhsWithOld(String ensure, Set<String> lhsVarNames) {
        if (ensure == null || lhsVarNames == null || lhsVarNames.isEmpty()) return null;
        List<String> parts = splitTopLevelConjuncts(ensure.trim());
        List<String> out = new ArrayList<>();
        for (String part : parts) {
            String p = part.trim();
            boolean parenthesized = p.startsWith("(") && p.endsWith(")") && matchingClose(p, 0) == p.length() - 1;
            String inner = parenthesized ? p.substring(1, p.length() - 1).trim() : p;
            int eq = inner.indexOf(" == ");
            if (eq < 0) return null;
            String lhs = inner.substring(0, eq).trim();
            int sep = lhs.indexOf("__");
            if (sep <= 0 || !lhs.matches("[A-Za-z_][A-Za-z0-9_]*") || !lhsVarNames.contains(lhs.substring(0, sep))) {
                return null;
            }
            String rhs = applyOldWrappingWithRecordFields(inner.substring(eq + 4), lhsVarNames);
            String clause = lhs + " == " + rhs;
            out.add(parenthesized ? "(" + clause + ")" : clause);
        }
        return out.isEmpty() ? null : String.join(" && ", out);
    }

    /** Como {@link #applyOldWrapping}, mas {@code v__campo} também conta como leitura de {@code v}. */
    private static String applyOldWrappingWithRecordFields(String expr, Set<String> varNames) {
        List<String> sorted = new ArrayList<>(varNames);
        sorted.sort((a, b) -> Integer.compare(b.length(), a.length()));
        String out = expr;
        for (String v : sorted) {
            Matcher m = Pattern.compile("(?<![A-Za-z0-9_\\\\])" + Pattern.quote(v) + "(?:__[A-Za-z0-9_]+)?(?![A-Za-z0-9_])").matcher(out);
            StringBuilder sb = new StringBuilder();
            while (m.find()) {
                m.appendReplacement(sb, Matcher.quoteReplacement("\\old(" + m.group() + ")"));
            }
            m.appendTail(sb);
            out = sb.toString();
        }
        return out;
    }

    private static List<String> splitTopLevelConjuncts(String s) {
        List<String> parts = new ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '(') depth++;
            else if (c == ')') depth--;
            else if (depth == 0 && s.startsWith(" && ", i)) {
                parts.add(s.substring(start, i));
                start = i + 4;
                i += 3;
            }
        }
        parts.add(s.substring(start));
        return parts;
    }

    private static int matchingClose(String s, int open) {
        int depth = 0;
        for (int i = open; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '(') depth++;
            else if (c == ')' && --depth == 0) return i;
        }
        return -1;
    }

    /**
     * Nomes ACSL de {@code names} para o {@code \old}: os nomes B e os nomes lógicos da tabela de
     * símbolos ({@code cnt} e {@code CntA_cnt}, ver {@link BxmlTranslateContext#logicalName}), pois o
     * texto já traduzido traz o nome lógico.
     */
    private static Set<String> acslNames(Set<String> names, BxmlTranslateContext ctx) {
        if (names == null || names.isEmpty() || ctx == null) return names;
        Set<String> out = new LinkedHashSet<>(names);
        for (String n : names) out.add(ctx.logicalName(n));
        return out;
    }

    private static String applyOldWrapping(String expr, Set<String> varNames) {
        List<String> sorted = new ArrayList<>(varNames);
        sorted.sort((a, b) -> Integer.compare(b.length(), a.length()));
        String out = expr;
        for (String v : sorted) {
            Matcher m = Pattern.compile("\\b" + Pattern.quote(v) + "\\b").matcher(out);
            StringBuffer sb = new StringBuffer();
            while (m.find()) {
                m.appendReplacement(sb, Matcher.quoteReplacement("\\old(" + v + ")"));
            }
            m.appendTail(sb);
            out = sb.toString();
        }
        return out;
    }

    private static int topLevelCommaIndex(String s, int start) {
        int depth = 0;
        for (int i = start; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '(') depth++;
            else if (c == ')') { if (depth == 0) return -1; depth--; }
            else if (c == ',' && depth == 0) return i;
        }
        return -1;
    }

}
