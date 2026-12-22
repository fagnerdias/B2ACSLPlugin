package com.example.bxml;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Construtor único das funções lógicas geradas para os construtores B que ligam variáveis (lambda
 * {@code %}, {@code SIGMA}/{@code PI}/{@code MIN}/{@code MAX}, {@code UNION}/{@code INTER},
 * compreensão): as variáveis livres são capturadas uma vez, na árvore e respeitando o escopo, e a
 * variável ligada é trocada pelo parâmetro do molde também na árvore ({@link Renames}, lido por
 * {@link BxmlExpressionToAcsl#translate} no próprio {@code Id}), nunca por substituição sobre o texto
 * já gerado (eixo E7a). Os registries ({@link SigmaFunctionRegistry}, {@link
 * UnionInterFunctionRegistry}, {@link LambdaFunctionRegistry}) ficam só com os moldes de axioma.
 *
 * <p>Os parâmetros fixos dos moldes ({@code lo}, {@code hi}, {@code k}, {@code x}, {@code dom}…)
 * não capturam nada: uma variável livre com o mesmo nome entra com outro nome de parâmetro
 * ({@link FreeVars#params()}), uma constante lida pelo nome que coincide com um deles passa a ser
 * parâmetro, e o {@code dom} do molde de conjunto muda de nome quando o corpo usa o operador
 * {@code dom}.
 */
final class HelperBuilder {

    private HelperBuilder() {}

    /** Nomes B que nunca são variáveis livres (conjuntos primitivos, literais, limites). */
    static final Set<String> B_NON_PARAM_IDS = Set.of(
            "NAT", "NAT1", "INTEGER", "INT", "NATURAL", "NATURAL1", "BOOL", "REAL", "STRING",
            "TRUE", "FALSE", "MAXINT", "MININT");

    /** Parâmetros dos moldes de intervalo de {@link SigmaFunctionRegistry}/{@link UnionInterFunctionRegistry}. */
    static final Set<String> INTERVAL_TEMPLATE_NAMES = Set.of("lo", "hi", "m", "k", "bound", "x");

    /** Parâmetros dos moldes de domínio-conjunto. */
    static final Set<String> SET_TEMPLATE_NAMES = Set.of("dom", "witness", "resultWitness", "x", "s", "t");

    /** Parâmetros do molde de sequência de {@link LambdaFunctionRegistry}. */
    static final Set<String> SEQUENCE_TEMPLATE_NAMES = Set.of("lo", "hi", "k");

    /**
     * Troca de nomes dentro do corpo de um helper: o {@code Id} B {@code n} (não pré-estado) que está
     * dentro de {@code scope} sem outro quantificador pelo meio que o religue sai como
     * {@code names.get(n)}. Assim a variável ligada vira o parâmetro do molde ({@code lo},
     * {@code (lo + k)}, {@code x}) e uma variável livre renomeada vira o seu parâmetro.
     */
    record Renames(Element scope, Map<String, String> names) {
        static final Renames NONE = new Renames(null, Map.of());

        Renames {
            names = names == null ? Map.of() : Map.copyOf(names);
        }

        /** Novo nome do {@code Id} {@code id}, ou {@code null} se não é trocado. */
        String of(Element id) {
            if (names.isEmpty() || scope == null || "0".equals(id.getAttribute("suffix"))) {
                return null;
            }
            String name = id.getAttribute("value");
            String to = names.get(name);
            return to != null && inScope(id, name) ? to : null;
        }

        /** Novo nome do argumento {@code name} de uma chamada feita dentro do corpo, ou {@code null}. */
        String byName(String name) {
            return names.get(name);
        }

        private boolean inScope(Element id, String name) {
            for (Node p = id.getParentNode(); p instanceof Element e; p = p.getParentNode()) {
                if (e == scope) {
                    return true;
                }
                if (isBinder(e) && boundVariableNamesOf(e).contains(name)) {
                    return false;
                }
            }
            return false;
        }
    }

    /**
     * Variáveis livres de um helper.
     *
     * @param names nomes B, na ordem dos parâmetros (argumentos no ponto de chamada)
     * @param params nome de cada uma como parâmetro da definição (igual ao B salvo colisão com o molde)
     * @param types tipo ACSL de cada uma
     */
    record FreeVars(List<String> names, List<String> params, List<String> types) {

        /** Renomeações das variáveis cujo parâmetro difere do nome B. */
        Map<String, String> paramRenames() {
            Map<String, String> out = new LinkedHashMap<>();
            for (int i = 0; i < names.size(); i++) {
                if (!names.get(i).equals(params.get(i))) {
                    out.put(names.get(i), params.get(i));
                }
            }
            return out;
        }

        /** Tipo do parâmetro {@code param}, ou {@code null}. */
        String typeOfParam(String param) {
            int i = params.indexOf(param);
            return i < 0 ? null : types.get(i);
        }
    }

    /**
     * Variáveis livres das raízes {@code roots}: os {@code Id} não ligados nas próprias raízes nem em
     * {@code bound}, menos as constantes e os conjuntos lidos pelo nome global (constantes da máquina,
     * conjuntos declarados, globais das máquinas vistas, valores enumerados) — salvo uma constante cujo
     * nome lógico coincide com um parâmetro de {@code templateNames}, que entra como parâmetro.
     */
    static FreeVars freeVariables(
            Collection<String> bound, Collection<String> templateNames, BxmlTranslateContext ctx,
            Element... roots) {
        LinkedHashSet<String> allIds = new LinkedHashSet<>();
        Map<String, Element> idTyprefs = new HashMap<>();
        for (Element root : roots) {
            if (root != null) collectIdValues(root, allIds, Set.of(), idTyprefs);
        }
        allIds.removeAll(bound);
        List<String> names = new ArrayList<>();
        for (String id : allIds) {
            if (isGlobal(id, ctx) && !templateNames.contains(ctx.logicalName(id))) continue;
            names.add(id);
        }
        Set<String> taken = new LinkedHashSet<>(allIds);
        taken.addAll(templateNames);
        taken.addAll(bound);
        List<String> params = new ArrayList<>();
        List<String> types = new ArrayList<>();
        for (String v : names) {
            params.add(templateNames.contains(v) ? freshName(v, taken) : v);
            types.add(resolveFreeVarType(v, ctx, idTyprefs));
        }
        return new FreeVars(List.copyOf(names), List.copyOf(params), List.copyOf(types));
    }

    private static boolean isGlobal(String id, BxmlTranslateContext ctx) {
        return ctx.helperGlobalLogicNames().contains(id)
                || ctx.declaredSetNames().contains(id)
                // constantes/conjuntos de máquinas vistas e valores enumerados: globais lógicos lidos
                // pelo nome (railmap: e_OPPOSITION virava parâmetro de sigma_func01)
                || ctx.seenGlobalLogicNames().contains(id)
                || ctx.enumValueRenames().containsKey(id)
                || B_NON_PARAM_IDS.contains(id);
    }

    /** {@code base_1}, {@code base_2}… o primeiro que não está em {@code taken} (e passa a estar). */
    static String freshName(String base, Set<String> taken) {
        for (int i = 1; ; i++) {
            String n = base + "_" + i;
            if (taken.add(n)) {
                return n;
            }
        }
    }

    /**
     * Nome do parâmetro {@code dom} do molde de domínio-conjunto: {@code dom}, ou outro quando o corpo
     * usa o operador B {@code dom} (a função da biblioteca ficaria escondida pelo parâmetro).
     */
    static String domainParamName(Element bodyExp, FreeVars fv) {
        if (!usesOperator(bodyExp, "dom")) {
            return "dom";
        }
        Set<String> taken = new LinkedHashSet<>(fv.params());
        collectIdValues(bodyExp, taken, Set.of(), null);
        taken.addAll(SET_TEMPLATE_NAMES);
        return freshName("dom", taken);
    }

    private static boolean usesOperator(Element e, String op) {
        if (e == null) return false;
        if (op.equals(e.getAttribute("op"))) return true;
        for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element c && usesOperator(c, op)) return true;
        }
        return false;
    }

    /**
     * Contexto do corpo de um helper ligado por {@code scope}: escopo de corpo de helper, com as trocas
     * {@code renames} (variável ligada → parâmetro do molde, mais as das variáveis livres de
     * {@code fv} que mudam de nome).
     */
    static BxmlTranslateContext bodyContext(
            BxmlTranslateContext ctx, Element scope, FreeVars fv, Map<String, String> renames) {
        Map<String, String> all = new LinkedHashMap<>(fv == null ? Map.of() : fv.paramRenames());
        all.putAll(renames);
        return ctx.forHelperBody().withRenames(new Renames(scope, all));
    }

    /**
     * Corpo de um molde de intervalo ({@code SIGMA}/{@code PI}/{@code MIN}/{@code MAX},
     * {@code UNION}/{@code INTER}) em cada ponto que o molde usa, cada um traduzido da árvore com a
     * variável ligada trocada pelo parâmetro.
     *
     * @param lo corpo em {@code lo}
     * @param hi corpo em {@code hi} (lema {@code _peel_last})
     * @param k corpo em {@code k} (lemas de cota e de congruência)
     * @param m corpo em {@code m}
     * @param filterLo filtro em {@code lo}; {@code null} sem filtro
     * @param filterHi filtro em {@code hi}
     * @param filterK filtro em {@code k}
     * @param congrVar parâmetro livre {@code f} quando o corpo é {@code f(..)} com {@code f} livre
     *     (lema {@code _congr}); {@code null} senão
     * @param congrType tipo de {@code congrVar}
     * @param congr1 corpo em {@code k} com {@code congrVar} trocado por {@code congrVar1}
     * @param congr2 idem, {@code congrVar2}
     */
    record IntervalBody(
            String lo, String hi, String k, String m,
            String filterLo, String filterHi, String filterK,
            String congrVar, String congrType, String congr1, String congr2) {

        boolean unsupported() {
            return Unsupported.in(lo) || Unsupported.in(hi) || Unsupported.in(k) || Unsupported.in(m)
                    || Unsupported.in(filterLo) || Unsupported.in(filterHi) || Unsupported.in(filterK)
                    || Unsupported.in(congr1) || Unsupported.in(congr2) || Unsupported.in(congrType);
        }
    }

    /**
     * {@link IntervalBody} de {@code bodyExp} (com o filtro {@code filter}, conjuntos já traduzidos à
     * parte), variável ligada {@code boundVar} de {@code scope}; {@code extra} são outras trocas fixas
     * (a variável externa de um quantificador duplo vira {@code x}); {@code withCongruence} liga a
     * deteção do lema {@code _congr}.
     */
    static IntervalBody interval(
            Element bodyExp, List<Element> filter, String boundVar, Element scope, FreeVars fv,
            Map<String, String> extra, boolean withCongruence, BxmlTranslateContext ctx) {
        String lo = expressionAt(bodyExp, boundVar, "lo", scope, fv, extra, ctx);
        String hi = expressionAt(bodyExp, boundVar, "hi", scope, fv, extra, ctx);
        String k = expressionAt(bodyExp, boundVar, "k", scope, fv, extra, ctx);
        String m = expressionAt(bodyExp, boundVar, "m", scope, fv, extra, ctx);
        String fLo = filterAt(filter, boundVar, "lo", scope, fv, extra, ctx);
        String fHi = filterAt(filter, boundVar, "hi", scope, fv, extra, ctx);
        String fK = filterAt(filter, boundVar, "k", scope, fv, extra, ctx);
        String congrVar = null;
        String congrType = null;
        String congr1 = null;
        String congr2 = null;
        String applied = withCongruence ? appliedFreeVariable(bodyExp, fv, ctx) : null;
        if (applied != null) {
            congrVar = fv.params().get(fv.names().indexOf(applied));
            congrType = fv.typeOfParam(congrVar);
            Map<String, String> r1 = new LinkedHashMap<>(extra);
            r1.put(applied, congrVar + "1");
            Map<String, String> r2 = new LinkedHashMap<>(extra);
            r2.put(applied, congrVar + "2");
            congr1 = expressionAt(bodyExp, boundVar, "k", scope, fv, r1, ctx);
            congr2 = expressionAt(bodyExp, boundVar, "k", scope, fv, r2, ctx);
        }
        return new IntervalBody(lo, hi, k, m, fLo, fHi, fK, congrVar, congrType, congr1, congr2);
    }

    /** {@code bodyExp} traduzida com a variável ligada {@code boundVar} trocada por {@code at}. */
    static String expressionAt(
            Element bodyExp, String boundVar, String at, Element scope, FreeVars fv,
            Map<String, String> extra, BxmlTranslateContext ctx) {
        Map<String, String> r = new LinkedHashMap<>(extra);
        r.put(boundVar, at);
        return BxmlExpressionToAcsl.translate(bodyExp, bodyContext(ctx, scope, fv, r));
    }

    private static String filterAt(
            List<Element> filter, String boundVar, String at, Element scope, FreeVars fv,
            Map<String, String> extra, BxmlTranslateContext ctx) {
        if (filter == null || filter.isEmpty()) return null;
        Map<String, String> r = new LinkedHashMap<>(extra);
        r.put(boundVar, at);
        BxmlTranslateContext body = bodyContext(ctx, scope, fv, r);
        List<String> parts = new ArrayList<>();
        for (Element c : filter) parts.add(BxmlPredicateToAcsl.translatePropertyPred(c, body));
        return String.join(" && ", parts);
    }

    /**
     * Variável livre {@code f} (nome B) quando {@code bodyExp} é a aplicação {@code f(..)} de uma
     * variável livre do helper que é relação ({@code function_apply}; uma sequência sai
     * {@code \nth}, sem lema); {@code null} senão.
     */
    private static String appliedFreeVariable(Element bodyExp, FreeVars fv, BxmlTranslateContext ctx) {
        if (bodyExp == null || !"Binary_Exp".equals(bodyExp.getLocalName())
                || !"(".equals(bodyExp.getAttribute("op").trim())) {
            return null;
        }
        Element f = BxmlExpressionToAcsl.twoDirectExpChildren(bodyExp)[0];
        if (f == null || !"Id".equals(f.getLocalName()) || "0".equals(f.getAttribute("suffix"))) {
            return null;
        }
        String name = f.getAttribute("value");
        return fv.names().contains(name) && !ExpressionSort.of(f, ctx).isList() ? name : null;
    }

    // ───────────────────────── captura na árvore ─────────────────────────

    private static boolean isBinder(Element e) {
        String ln = e.getLocalName();
        return "Quantified_Exp".equals(ln) || "Quantified_Pred".equals(ln) || "Quantified_Set".equals(ln);
    }

    /**
     * Recolhe os {@code value} dos {@code Id} de {@code e} que não estão ligados por um quantificador
     * dentro da própria subárvore (SIGMA/PI/MIN/MAX/UNION/INTER/{@code %}/{@code !}/{@code #}/
     * compreensão); regista o {@code typref} da 1ª ocorrência de cada um em {@code typrefsOut}. O
     * pré-estado {@code x$0} é a variável livre {@code x__0}.
     */
    static void collectIdValues(
            Element e, Set<String> out, Set<String> locallyBound, Map<String, Element> typrefsOut) {
        Set<String> childScope = locallyBound;
        if (isBinder(e)) {
            Set<String> own = boundVariableNamesOf(e);
            if (!own.isEmpty()) {
                childScope = new LinkedHashSet<>(locallyBound);
                childScope.addAll(own);
            }
        }
        if ("Id".equals(e.getLocalName())) {
            String v = e.getAttribute("value");
            if (v != null && !v.isBlank() && !childScope.contains(v.trim())) {
                String key = "0".equals(e.getAttribute("suffix"))
                        ? v.trim() + BxmlAnnotationScope.PRE_STATE_PARAM_SUFFIX
                        : v.trim();
                out.add(key);
                if (typrefsOut != null && !typrefsOut.containsKey(key) && BxmlTypeRegistry.hasTypref(e)) {
                    typrefsOut.put(key, e);
                }
            }
        }
        NodeList nl = e.getChildNodes();
        for (int i = 0; i < nl.getLength(); i++) {
            Node n = nl.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            collectIdValues((Element) n, out, childScope, typrefsOut);
        }
    }

    /** Nomes ligados por um quantificador (o seu filho {@code Variables}). */
    static Set<String> boundVariableNamesOf(Element quantifierEl) {
        Element varsEl = BxmlExpressionToAcsl.childByLocalName(quantifierEl, "Variables");
        if (varsEl == null) return Set.of();
        Set<String> names = new LinkedHashSet<>();
        NodeList nl = varsEl.getChildNodes();
        for (int i = 0; i < nl.getLength(); i++) {
            Node n = nl.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            Element idEl = (Element) n;
            if (!"Id".equals(idEl.getLocalName())) continue;
            String v = idEl.getAttribute("value");
            if (v != null && !v.isBlank()) names.add(v.trim());
        }
        return names;
    }

    /**
     * Tipo ACSL da variável livre {@code v}: (1) estado da própria máquina, (2) estado de outra
     * máquina (SEES/IMPORTS), (3) {@code typref} do próprio {@code Id} (variável ligada por um
     * quantificador envolvente, conjunto só visto); {@code integer} só se nenhuma resolver.
     */
    private static String resolveFreeVarType(String v, BxmlTranslateContext ctx, Map<String, Element> typrefs) {
        String suffix = BxmlAnnotationScope.PRE_STATE_PARAM_SUFFIX;
        String t = ctx.variableLogicTypes().get(v);
        if ((t == null || t.isBlank()) && v.endsWith(suffix)) {
            String base = v.substring(0, v.length() - suffix.length());
            t = ctx.variableLogicTypes().get(base);
            if (t == null || t.isBlank()) t = ctx.crossMachineVariableLogicTypes().get(base);
        }
        if (t == null || t.isBlank()) t = ctx.crossMachineVariableLogicTypes().get(v);
        if ((t == null || t.isBlank()) && typrefs != null && typrefs.containsKey(v)) {
            t = ctx.types().variableLogicTypeOf(typrefs.get(v));
        }
        if (t == null || t.isBlank()) return "integer";
        String base = v.endsWith(suffix) ? v.substring(0, v.length() - suffix.length()) : v;
        if (ctx.isHelperParameter(base) || ctx.crossMachineVariableNames().contains(base)) {
            // parâmetro de estado: binder do axioma — forma genérica, não o nome achatado
            t = ctx.types().expandTupleCodomainAlias(t);
        }
        return t;
    }
}
