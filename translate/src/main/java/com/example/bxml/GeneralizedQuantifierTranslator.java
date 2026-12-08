package com.example.bxml;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Tradução de quantificadores generalizados B ({@code SIGMA}/{@code PI}/{@code MIN}/{@code MAX},
 * {@code UNION}/{@code INTER}) e lambdas ({@code sequence builder}/mapa) para ACSL. Extraído de
 * {@code BxmlExpressionToAcsl} (WMC=498) por extract-class puro: nenhuma linha de lógica mudou,
 * só o arquivo em que vive.
 */
final class GeneralizedQuantifierTranslator {

    private GeneralizedQuantifierTranslator() {}

    /**
     * B lambda {@code % x.(P | E)} → função lógica nomeada registada em {@link LambdaFunctionRegistry}.
     * Nunca {@code \lambda} nativo do ACSL (não compõe com o sistema de tipos B2ACSL baseado em ADTs).
     *
     * <p>Classifica o domínio {@code P} (ver {@link #intervalDomainBounds}) para escolher a forma:
     * <ul>
     *   <li>Uma só variável ligada com domínio {@code x : lo..hi} (intervalo literal) → {@code E} é
     *       o elemento de uma SEQUÊNCIA B — forma "sequence builder" ({@link
     *       #translateSequenceBuilderLambda}): função lógica recursiva sobre {@code \list}, com
     *       lemas-ponte {@code _length}/{@code _nth}.</li>
     *   <li>Caso contrário (múltiplas variáveis ligadas, ou domínio não é um intervalo literal) →
     *       modelo de MAPA ({@link #translateMapLambda}): função/predicado ponto-a-ponto, guardado
     *       pelo domínio quando este não é trivial.</li>
     * </ul>
     */
    static String translateQuantifiedExp(Element qe, BxmlTranslateContext ctx) {
        String type = qe.getAttribute("type");
        SigmaFunctionRegistry.Op generalizedOp = switch (type) {
            case "iSIGMA" -> SigmaFunctionRegistry.Op.SIGMA;
            case "iPI" -> SigmaFunctionRegistry.Op.PI;
            case "iMIN" -> SigmaFunctionRegistry.Op.MIN;
            case "iMAX" -> SigmaFunctionRegistry.Op.MAX;
            default -> null;
        };
        if (generalizedOp != null) {
            return translateGeneralizedQuantifiedExp(qe, generalizedOp, ctx);
        }
        UnionInterFunctionRegistry.Op setOp = switch (type) {
            case "UNION" -> UnionInterFunctionRegistry.Op.UNION;
            case "INTER" -> UnionInterFunctionRegistry.Op.INTER;
            default -> null;
        };
        if (setOp != null) {
            return translateUnionInterExp(qe, setOp, ctx);
        }
        if (!"%".equals(type)) {
            return Unsupported.marker("Quantified_Exp " + type);
        }
        return translateLambda(qe, false, ctx);
    }

    /**
     * Chamada pontual {@code lambda_funcNN(livres, x1, .., xn)} da lambda {@code qe} (forma de mapa),
     * com as variáveis ligadas livres: só para quem as liga ({@code \forall x; P ==> V(x) == ..},
     * constante lambda {@code \forall xs; C(xs) <==> ..}).
     */
    static String lambdaPointCall(Element qe, BxmlTranslateContext ctx) {
        return translateLambda(qe, true, ctx);
    }

    /**
     * {@code % x.(P | E)}: sequência ({@code \list}) quando {@link #isMapModelLambda} diz que não é
     * mapa; senão a chamada pontual ({@code pointCall}) ou o termo de relação (operando).
     */
    private static String translateLambda(Element qe, boolean pointCall, BxmlTranslateContext ctx) {

        // 1. Variáveis ligadas pelo %
        Element varsEl = BxmlExpressionToAcsl.childByLocalName(qe, "Variables");
        java.util.List<String> boundVarNames = new java.util.ArrayList<>();
        if (varsEl != null) {
            NodeList nl = varsEl.getChildNodes();
            for (int i = 0; i < nl.getLength(); i++) {
                Node n = nl.item(i);
                if (n.getNodeType() != Node.ELEMENT_NODE) continue;
                Element idEl = (Element) n;
                if ("Attr".equals(idEl.getLocalName()) || !"Id".equals(idEl.getLocalName())) continue;
                boundVarNames.add(idEl.getAttribute("value"));
            }
        }
        if (boundVarNames.isEmpty()) return Unsupported.marker("lambda sem variaveis");

        // 2. Guarda (domínio) do % — lado esquerdo do "|" em "% x.(P | E)". B trata % como função
        // PARCIAL: fora de P a lambda é indefinida, por isso a guarda tem de restringir a definição
        // gerada, não pode ser descartada.
        Element guardEl = BxmlExpressionToAcsl.childByLocalName(qe, "Pred");
        Element guardPred = guardEl != null ? BxmlExpressionToAcsl.firstExpChild(guardEl) : null;

        // 3. Corpo da lambda
        Element bodyEl = BxmlExpressionToAcsl.childByLocalName(qe, "Body");
        if (bodyEl == null) return Unsupported.marker("lambda sem corpo");
        Element bodyExp = BxmlExpressionToAcsl.firstExpChild(bodyEl);
        if (bodyExp == null) return Unsupported.marker("lambda sem corpo");

        // 4. Classificação: sequência (caso a/b) vs mapa (caso c) — ver javadoc. Domínio-intervalo
        // por si só não basta: se o alvo (Id do lado esquerdo de "Id = %...") tiver uma tipagem B
        // EXPLÍCITA não-sequência (ex. "-->"/"+->", não "seq"/"iseq"/"perm") em Properties/Invariant,
        // não é uma sequência B — usa-se o modelo de mapa mesmo assim (ver targetIsExplicitlySequenceTyped).
        String[] intervalBounds = boundVarNames.size() == 1
                ? intervalDomainBounds(guardPred, boundVarNames.get(0), ctx)
                : null;
        if (!pointCall && intervalBounds != null && useSequenceBuilder(qe, intervalBounds[0], ctx)) {
            return translateSequenceBuilderLambda(
                    qe, boundVarNames.get(0), intervalBounds[0], intervalBounds[1], bodyExp, guardPred, ctx);
        }
        return translateMapLambda(qe, boundVarNames, guardPred, bodyExp, pointCall, ctx);
    }

    /**
     * Nomes das variáveis ligadas de {@code quantifiedExp} (filho {@code Variables}), ignorando
     * nós {@code Attr}.
     */
    private static List<Element> lambdaBoundVarIdElements(Element quantifiedExp) {
        Element varsEl = BxmlExpressionToAcsl.childByLocalName(quantifiedExp, "Variables");
        List<Element> ids = new ArrayList<>();
        if (varsEl == null) return ids;
        NodeList nl = varsEl.getChildNodes();
        for (int i = 0; i < nl.getLength(); i++) {
            Node n = nl.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            Element idEl = (Element) n;
            if ("Attr".equals(idEl.getLocalName()) || !"Id".equals(idEl.getLocalName())) continue;
            ids.add(idEl);
        }
        return ids;
    }

    /**
     * Se {@code quantifiedExp} for o lado direito de uma igualdade {@code Id = %x.(...)} (ex.
     * PROPERTIES {@code const_sum = %xx.(...)}), procura no bloco de tipagem ancestral
     * ({@code Properties}/{@code Invariant}) uma predicate {@code Id : seq(...)/iseq(...)/perm(...)}
     * para o MESMO Id — se encontrar uma tipagem alternativa (ex. {@code -->}/{@code +->}) para o
     * mesmo Id, devolve {@code false} (não é sequência B: usar o modelo de mapa mesmo com
     * domínio-intervalo); se encontrar {@code seq}/{@code iseq}/{@code perm}, devolve {@code true};
     * se não encontrar NENHUMA tipagem explícita para o Id (ex. variável local não tipada, como o
     * {@code aseq} de RobustFifo dentro de {@code #aseq.(...)}), devolve {@code null} (sem
     * informação — mantém a heurística de domínio-intervalo já existente).
     */
    private static Boolean targetIsExplicitlySequenceTyped(Element quantifiedExp) {
        Node parent = quantifiedExp.getParentNode();
        if (!(parent instanceof Element parentEl)
                || !"Exp_Comparison".equals(parentEl.getLocalName())
                || !"=".equals(parentEl.getAttribute("op"))) {
            return null;
        }
        Element[] pair = BxmlExpressionToAcsl.twoDirectExpChildren(parentEl);
        if (pair[0] == null || pair[1] == null) return null;
        Element otherEl = pair[0] == quantifiedExp ? pair[1] : pair[0];
        if (!"Id".equals(otherEl.getLocalName())) return null;
        String targetName = otherEl.getAttribute("value");
        if (targetName == null || targetName.isBlank()) return null;

        Element typingScope = enclosingTypingScope(parentEl);
        if (typingScope == null) return null;
        return findExplicitTypingKind(typingScope, targetName);
    }

    /** Sobe a partir de {@code e} até {@code Properties} ou {@code Invariant}, ou {@code null}. */
    private static Element enclosingTypingScope(Element e) {
        Node n = e.getParentNode();
        while (n instanceof Element el) {
            String ln = el.getLocalName();
            if ("Properties".equals(ln) || "Invariant".equals(ln)) return el;
            n = el.getParentNode();
        }
        return null;
    }

    /**
     * Varre {@code scope} por {@code Exp_Comparison op=':'} com {@code targetName} do lado
     * esquerdo, devolvendo se o tipo do lado direito é sequência ({@link
     * BxmlMachineVariables#isSequenceTypingOp}). {@code null} se {@code targetName} não for
     * tipado em nenhum lugar de {@code scope}.
     */
    private static Boolean findExplicitTypingKind(Node scope, String targetName) {
        if (scope.getNodeType() == Node.ELEMENT_NODE) {
            Element el = (Element) scope;
            if ("Exp_Comparison".equals(el.getLocalName()) && ":".equals(el.getAttribute("op"))) {
                Element[] pair = BxmlExpressionToAcsl.twoDirectExpChildren(el);
                if (pair[0] != null && pair[1] != null
                        && "Id".equals(pair[0].getLocalName())
                        && targetName.equals(pair[0].getAttribute("value"))) {
                    return BxmlMachineVariables.isSequenceTypingOp(pair[1]);
                }
            }
        }
        NodeList nl = scope.getChildNodes();
        for (int i = 0; i < nl.getLength(); i++) {
            Node child = nl.item(i);
            if (child.getNodeType() != Node.ELEMENT_NODE) continue;
            Boolean r = findExplicitTypingKind(child, targetName);
            if (r != null) return r;
        }
        return null;
    }

    /**
     * {@code true} se {@code lambdaEl} (Quantified_Exp type='%') NÃO for traduzido pelo modelo de
     * sequência — replica a condição de {@link #translateQuantifiedExp} para decidir se a
     * igualdade {@code V = %x.(...)} precisa do envolvimento pontual de {@link
     * #mapModelLambdaPointwiseEquality} (só o modelo de mapa produz uma função parametrizada por
     * x que precisa desse {@code \forall}; o modelo de sequência produz um {@code \list} já
     * correto sem envolvimento).
     */
    static boolean isMapModelLambda(Element lambdaEl, BxmlTranslateContext ctx) {
        List<Element> boundVarIds = lambdaBoundVarIdElements(lambdaEl);
        if (boundVarIds.size() != 1) return true;
        Element guardEl = BxmlExpressionToAcsl.childByLocalName(lambdaEl, "Pred");
        Element guardPred = guardEl != null ? BxmlExpressionToAcsl.firstExpChild(guardEl) : null;
        String[] intervalBounds =
                intervalDomainBounds(guardPred, boundVarIds.get(0).getAttribute("value"), ctx);
        if (intervalBounds == null) return true;
        return !useSequenceBuilder(lambdaEl, intervalBounds[0], ctx);
    }

    /**
     * Decide se uma lambda {@code %x.(x : lo..hi | E)} é uma sequência B ({@code \list}) ou uma
     * função (modelo de mapa), pelo tipo do ALVO — o outro lado de {@code V = %...} ou a variável
     * atribuída em {@code V := %...}:
     * <ol>
     *   <li>tipagem explícita do alvo em PROPERTIES/INVARIANT ({@code seq}/{@code iseq}/... ou não);
     *   <li>tipo lógico conhecido do alvo (desta máquina ou de outra): {@code \list} ou não;
     *   <li>alvo sem tipo conhecido (ex. {@code aseq} de {@code #aseq.(aseq = %ii.(ii : 1..n | ...))}):
     *       sequência só se {@code lo} for {@code 1}, porque o domínio de uma sequência B começa em 1
     *       ({@code list_to_function} da biblioteca também é 1-based);
     *   <li>sem alvo (lambda como argumento): sequência, como antes.
     * </ol>
     * Antes só o passo 1 existia, e uma atribuição como {@code array := %ii.(ii : 0..n | ii)} a uma
     * função saía como {@code \list}: "incompatible types \list<integer> and Function".
     */
    private static boolean useSequenceBuilder(Element lambdaEl, String lo, BxmlTranslateContext ctx) {
        String target = lambdaTargetName(lambdaEl);
        if (target == null) {
            return true;
        }
        Boolean explicit = targetIsExplicitlySequenceTyped(lambdaEl);
        if (explicit != null) {
            return explicit;
        }
        ExpressionSort declared = ExpressionSort.ofName(target, ctx);
        if (declared.kind() != ExpressionSort.Kind.UNKNOWN) {
            return declared.isList();
        }
        return lo != null && "1".equals(lo.trim());
    }

    /**
     * Nome do alvo de uma lambda: o {@code Id} do outro lado de {@code Id = %...}, ou a variável
     * na mesma posição de {@code Variables} quando a lambda é um valor de {@code Assignement_Sub};
     * {@code null} se não houver.
     */
    static String lambdaTargetName(Element lambdaEl) {
        Node parent = lambdaEl.getParentNode();
        if (!(parent instanceof Element parentEl)) {
            return null;
        }
        if ("Exp_Comparison".equals(parentEl.getLocalName()) && "=".equals(parentEl.getAttribute("op"))) {
            Element[] pair = BxmlExpressionToAcsl.twoDirectExpChildren(parentEl);
            if (pair[0] == null || pair[1] == null) return null;
            Element other = pair[0] == lambdaEl ? pair[1] : pair[0];
            return "Id".equals(other.getLocalName()) ? other.getAttribute("value").trim() : null;
        }
        if ("Values".equals(parentEl.getLocalName())
                && parentEl.getParentNode() instanceof Element assign
                && "Assignement_Sub".equals(assign.getLocalName())) {
            List<Element> values = BxmlDomUtils.directExpChildren(parentEl);
            int idx = values.indexOf(lambdaEl);
            Element vars = BxmlDomUtils.firstChildElement(assign, "Variables");
            if (idx < 0 || vars == null) return null;
            List<Element> lhs = BxmlDomUtils.directExpChildren(vars);
            if (idx >= lhs.size() || !"Id".equals(lhs.get(idx).getLocalName())) return null;
            return lhs.get(idx).getAttribute("value").trim();
        }
        return null;
    }

    /**
     * {@code V := %x.(G | E)} quando a lambda é uma função (modelo de mapa): a forma pontual
     * inline {@code (\forall x; (G) ==> function_apply(V, x) == E) && (\forall x; belongs(x,
     * dom(V)) <==> (G))}, sem função lógica auxiliar. Inline porque o corpo pode ler o próprio
     * {@code V} (ex. {@code array := %ii.(... | array(max_IDX - ii))}), que no lado direito é o
     * PRÉ-estado: {@code rhsCtx} traz {@code V} em {@link BxmlAnnotationScope#preStateNames()} e
     * sai {@code \old(V)}; dentro de um axioma global isso seria impossível. {@code null} se a
     * lambda não tiver esta forma (corpo booleano, ou sequência).
     */
    /**
     * {@code V := W <+ %z.(Q | E)} na forma pontual, com o pré-estado já resolvido (V no pós-estado,
     * W/Q/E lidos com {@code rhsCtx}, que traz V em {@code preStateNames}):
     * <pre>
     *   (\forall T z; (Q ==> V(z) == E) && (!(Q) ==> V(z) == W(z)))
     *   && (\forall T z; belongs(z, dom(V)) <==> (belongs(z, dom(W)) || (Q)))
     * </pre>
     * Montada aqui para não passar pelo pós-passe textual {@code wrapLhsVarsInRhsWithOld}, que corta
     * no primeiro {@code " == "} e envolvia em {@code \old} também o {@code V(z)} da segunda
     * implicação — o ramo "fora da lambda" virava a tautologia {@code \old(V)(z) == \old(V)(z)} e a
     * especificação perdia que V não muda ali. {@code null} se a forma não for esta (uma variável
     * ligada, guarda e corpo presentes).
     */
    static String overwriteLambdaAssignmentPointwise(
            Element varEl, Element rhsEl, BxmlTranslateContext lhsCtx, BxmlTranslateContext rhsCtx) {
        if (varEl == null || rhsEl == null || !"Binary_Exp".equals(rhsEl.getLocalName())
                || !"<+".equals(rhsEl.getAttribute("op"))) {
            return null;
        }
        Element[] pair = BxmlExpressionToAcsl.twoDirectExpChildren(rhsEl);
        Element lambda = pair[1];
        if (pair[0] == null || lambda == null || !"Quantified_Exp".equals(lambda.getLocalName())
                || !"%".equals(lambda.getAttribute("type"))) {
            return null;
        }
        List<Element> boundVarIds = lambdaBoundVarIdElements(lambda);
        if (boundVarIds.size() != 1) return null;
        Element guardEl = BxmlExpressionToAcsl.childByLocalName(lambda, "Pred");
        Element guardPred = guardEl != null ? BxmlExpressionToAcsl.firstExpChild(guardEl) : null;
        Element bodyEl = BxmlExpressionToAcsl.childByLocalName(lambda, "Body");
        Element bodyExp = bodyEl != null ? BxmlExpressionToAcsl.firstExpChild(bodyEl) : null;
        if (guardPred == null || bodyExp == null || "Boolean_Exp".equals(bodyExp.getLocalName())) {
            return null;
        }
        Element zEl = boundVarIds.get(0);
        String z = zEl.getAttribute("value");
        String decl = BinderType.of(zEl, guardPred, lhsCtx) + " " + z;
        String v = BxmlExpressionToAcsl.translate(varEl, lhsCtx);
        String w = BxmlExpressionToAcsl.translate(pair[0], rhsCtx);
        String q = BxmlPredicateToAcsl.translatePropertyPred(guardPred, rhsCtx);
        String e = BxmlExpressionToAcsl.translate(bodyExp, rhsCtx);
        String vz = "function_apply(" + v + ", " + z + ")";
        String wz = "function_apply(" + w + ", " + z + ")";
        boolean setValued = ExpressionSort.of(bodyExp, rhsCtx).isSetLike();
        String inLambda = setValued ? "equals(" + vz + ", " + e + ")" : "(" + vz + " == " + e + ")";
        String outside = setValued ? "equals(" + vz + ", " + wz + ")" : "(" + vz + " == " + wz + ")";
        return "(\\forall " + decl + "; ((" + q + ") ==> " + inLambda + ") && (!(" + q + ") ==> " + outside
                + ")) && (\\forall " + decl + "; belongs(" + z + ", dom(" + v + ")) <==> (belongs(" + z
                + ", dom(" + w + ")) || (" + q + ")))";
    }

    static String lambdaAssignmentPointwise(
            Element varEl, Element lambdaEl, BxmlTranslateContext lhsCtx, BxmlTranslateContext rhsCtx) {
        if (varEl == null || lambdaEl == null
                || !"Quantified_Exp".equals(lambdaEl.getLocalName()) || !"%".equals(lambdaEl.getAttribute("type"))) {
            return null;
        }
        List<Element> boundVarIds = lambdaBoundVarIdElements(lambdaEl);
        if (boundVarIds.isEmpty()) return null;
        Element bodyEl = BxmlExpressionToAcsl.childByLocalName(lambdaEl, "Body");
        Element bodyExp = bodyEl != null ? BxmlExpressionToAcsl.firstExpChild(bodyEl) : null;
        if (bodyExp == null) {
            return null;
        }
        // Corpo bool(Q) (Biblioteca copiesQuery: cc := %cc.(cc : COPY | bool(cc : copyOf~[{bb}]))):
        // (V(x) == \true) <==> Q, a forma do invariante de laço; "V(x) == (Q ? \true : \false)"
        // seria rejeitado pelo Frama-C com Q um predicado da biblioteca (belongs, equals...).
        Element boolPred = "Boolean_Exp".equals(bodyExp.getLocalName())
                ? BxmlExpressionToAcsl.firstExpChild(bodyExp)
                : null;
        if ("Boolean_Exp".equals(bodyExp.getLocalName()) && boolPred == null) {
            return null;
        }
        if (!isMapModelLambda(lambdaEl, lhsCtx)) {
            return null;
        }
        Element guardEl = BxmlExpressionToAcsl.childByLocalName(lambdaEl, "Pred");
        Element guardPred = guardEl != null ? BxmlExpressionToAcsl.firstExpChild(guardEl) : null;

        // Variável ligada com o nome do alvo (%cc com saída cc) vira cc_l, como no rules; na guarda
        // e no corpo ela não é o alvo, então não é lida no pré-estado (rhsCtx marca o alvo).
        Set<String> targetNames = new HashSet<>();
        HelperBuilder.collectIdValues(varEl, targetNames, Set.of(), null);
        Set<String> boundNames = new HashSet<>();
        Map<String, String> renames = new HashMap<>();
        List<String> boundVarDecls = new ArrayList<>();
        String point = null;
        for (Element boundIdEl : boundVarIds) {
            String boundVar = boundIdEl.getAttribute("value");
            boundNames.add(boundVar);
            String name = targetNames.contains(boundVar) ? boundVar + "_l" : boundVar;
            if (!name.equals(boundVar)) {
                renames.put(boundVar, name);
            }
            boundVarDecls.add(BinderType.of(boundIdEl, guardPred, lhsCtx) + " " + name);
            point = point == null ? name : "couple(" + point + ", " + name + ")";
        }
        Set<String> pre = new LinkedHashSet<>(rhsCtx.annotationScope().preStateNames());
        pre.removeAll(boundNames);
        BxmlTranslateContext innerCtx = rhsCtx.withAnnotationScope(new BxmlAnnotationScope(
                        rhsCtx.annotationScope().kind(), rhsCtx.annotationScope().outputParams(), pre))
                .withRenames(new HelperBuilder.Renames(lambdaEl, renames));
        String decls = String.join(", ", boundVarDecls);
        String v = BxmlExpressionToAcsl.translate(varEl, lhsCtx);
        String guard = guardPred != null
                ? BxmlPredicateToAcsl.translatePropertyPred(guardPred, innerCtx)
                : "\\true";
        String value;
        if (boolPred != null) {
            String q = BxmlPredicateToAcsl.translatePropertyPred(boolPred, innerCtx);
            value = "((function_apply(" + v + ", " + point + ") == \\true) <==> (" + q + "))";
        } else {
            String body = LambdaSignature.valueOf(
                    lambdaEl, bodyExp, BxmlExpressionToAcsl.translate(bodyExp, innerCtx), innerCtx);
            value = LambdaSignature.rangeIsSet(lambdaEl, innerCtx)
                    ? "equals(function_apply(" + v + ", " + point + "), " + body + ")"
                    : "(function_apply(" + v + ", " + point + ") == " + body + ")";
        }
        return "(\\forall " + decls + "; (" + guard + ") ==> " + value + ") && (\\forall " + decls
                + "; belongs(" + point + ", dom(" + v + ")) <==> (" + guard + "))";
    }



    /**
     * Se {@code guardPred} for exactamente {@code boundVarName : lo..hi} ({@code Exp_Comparison
     * op=':'} com o lado direito um {@code Binary_Exp op='..'} literal), devolve {@code [lo, hi]}
     * já traduzidos para ACSL; senão {@code null} (domínio não é um intervalo simples — cai no
     * modelo de mapa). {@code lo} pode ser {@code 1} (caso "a" da classificação, sequência B
     * padrão) ou outro valor (caso "b", sequência reindexada).
     */
    private static String[] intervalDomainBounds(
            Element guardPred, String boundVarName, BxmlTranslateContext ctx) {
        Element[] bounds = intervalDomainBoundElements(guardPred, boundVarName);
        if (bounds == null) {
            return null;
        }
        String lo = BxmlExpressionToAcsl.translate(bounds[0], ctx);
        String hi = BxmlExpressionToAcsl.translate(bounds[1], ctx);
        if (lo == null || lo.isBlank() || hi == null || hi.isBlank()) {
            return null;
        }
        return new String[] {lo.trim(), hi.trim()};
    }

    /** Os limites {@code [lo, hi]} (nós BXML) de {@code boundVarName : lo..hi}, ou {@code null}. */
    private static Element[] intervalDomainBoundElements(Element guardPred, String boundVarName) {
        if (guardPred == null || !"Exp_Comparison".equals(guardPred.getLocalName())) {
            return null;
        }
        if (!":".equals(guardPred.getAttribute("op"))) {
            return null;
        }
        Element[] pair = BxmlExpressionToAcsl.twoDirectExpChildren(guardPred);
        if (pair[0] == null || pair[1] == null) {
            return null;
        }
        if (!"Id".equals(pair[0].getLocalName()) || !boundVarName.equals(pair[0].getAttribute("value"))) {
            return null;
        }
        Element domain = pair[1];
        if (!BxmlExpressionToAcsl.isIntervalBinaryExp(domain)) {
            return null;
        }
        Element[] bounds = BxmlExpressionToAcsl.twoDirectExpChildren(domain);
        if (bounds[0] == null || bounds[1] == null) {
            return null;
        }
        return bounds;
    }

    // ══════════════ SIGMA / PI / MIN / MAX (Quantified_Exp type='iSIGMA'/'iPI'/'iMIN'/'iMAX') ══════════════

    private static String opBSyntax(SigmaFunctionRegistry.Op op) {
        return switch (op) {
            case SIGMA -> "SIGMA";
            case PI -> "PI";
            case MIN -> "MIN";
            case MAX -> "MAX";
        };
    }

    /** Classificação do domínio {@code D} de {@code OP(z).(z : D | E)} — ver {@link #classifyDomain}. */
    private enum DomainKind { INTERVAL, SET }

    /** {@code filter}: conjuntos da guarda além do intervalo (entram no corpo da função gerada). */
    private record DomainClassification(
            DomainKind kind, String lo, String hi, java.util.List<Element> filter, String domainExprText) {}

    /**
     * B {@code SIGMA/PI/MIN/MAX(z).(P | E)} → função lógica nomeada registada em {@link
     * SigmaFunctionRegistry}. Classifica {@code P} (ver {@link #classifyDomain}) para escolher entre
     * recursão em intervalo (com filtro opcional) e axiomatização sobre conjunto qualquer; duas
     * variáveis ligadas geram um par de funções aninhadas (ver {@link
     * #translateNestedGeneralizedSum}).
     */
    private static String translateGeneralizedQuantifiedExp(
            Element qe, SigmaFunctionRegistry.Op op, BxmlTranslateContext ctx) {
        Element varsEl = BxmlExpressionToAcsl.childByLocalName(qe, "Variables");
        java.util.List<String> boundVarNames = new java.util.ArrayList<>();
        java.util.List<Element> boundVarTyprefs = new java.util.ArrayList<>();
        if (varsEl != null) {
            NodeList nl = varsEl.getChildNodes();
            for (int i = 0; i < nl.getLength(); i++) {
                Node n = nl.item(i);
                if (n.getNodeType() != Node.ELEMENT_NODE) continue;
                Element idEl = (Element) n;
                if (!"Id".equals(idEl.getLocalName())) continue;
                boundVarNames.add(idEl.getAttribute("value"));
                boundVarTyprefs.add(idEl);
            }
        }
        if (boundVarNames.isEmpty()) {
            return Unsupported.marker(opBSyntax(op) + " sem variaveis ligadas");
        }

        Element guardEl = BxmlExpressionToAcsl.childByLocalName(qe, "Pred");
        Element guardPred = guardEl != null ? BxmlExpressionToAcsl.firstExpChild(guardEl) : null;

        Element bodyEl = BxmlExpressionToAcsl.childByLocalName(qe, "Body");
        if (bodyEl == null) return Unsupported.marker(opBSyntax(op) + " sem corpo");
        Element bodyExp = BxmlExpressionToAcsl.firstExpChild(bodyEl);
        if (bodyExp == null) return Unsupported.marker(opBSyntax(op) + " sem corpo");

        SigmaFunctionRegistry registry = ctx.sigmaRegistry();
        if (registry == null) {
            return Unsupported.noRegistry(opBSyntax(op));
        }

        if (boundVarNames.size() > 2) {
            return Unsupported.marker(opBSyntax(op) + " com mais de 2 variaveis ligadas");
        }
        if (boundVarNames.size() == 2) {
            return translateNestedGeneralizedSum(
                    qe, op, boundVarNames.get(0), boundVarNames.get(1), guardPred, bodyExp, ctx, registry);
        }

        String boundVarName = boundVarNames.get(0);
        DomainClassification dc = classifyDomain(guardPred, boundVarName, ctx);
        if (dc == null) {
            return Unsupported.marker("dominio de " + opBSyntax(op) + "(" + boundVarName + ")");
        }
        String sourceComment = describeGeneralizedSum(op, boundVarName, guardPred, bodyExp, ctx);
        if (dc.kind() == DomainKind.SET) {
            return registerSetDomainSum(
                    qe, op, boundVarName, boundVarTyprefs.get(0), dc, bodyExp, sourceComment, ctx, registry);
        }
        return registerIntervalDomainSum(qe, op, boundVarName, dc, bodyExp, guardPred, sourceComment, ctx, registry);
    }

    /** Comentário {@code OP(z).(P | E)} (reconstruído do BXML) citando a construção B de origem. */
    private static String describeGeneralizedSum(
            SigmaFunctionRegistry.Op op, String boundVarNames, Element guardPred, Element bodyExp,
            BxmlTranslateContext ctx) {
        String predText;
        try {
            predText = guardPred != null ? BxmlPredicateToAcsl.translatePropertyPred(guardPred, ctx) : "?";
        } catch (RuntimeException ex) {
            predText = "?";
        }
        String bodyText;
        try {
            bodyText = BxmlExpressionToAcsl.translate(bodyExp, ctx);
        } catch (RuntimeException ex) {
            bodyText = "?";
        }
        return opBSyntax(op) + "(" + boundVarNames + ").(" + predText + " | " + bodyText + ")";
    }

    /** Predicados conjuntados por {@code Nary_Pred op='&'}, ou {@code [pred]} se não for uma conjunção. */
    private static java.util.List<Element> conjunctsOf(Element pred) {
        java.util.List<Element> out = new java.util.ArrayList<>();
        if (pred == null) return out;
        if ("Nary_Pred".equals(pred.getLocalName()) && "&".equals(pred.getAttribute("op"))) {
            NodeList nl = pred.getChildNodes();
            for (int i = 0; i < nl.getLength(); i++) {
                Node n = nl.item(i);
                if (n.getNodeType() != Node.ELEMENT_NODE) continue;
                Element e = (Element) n;
                if ("Attr".equals(e.getLocalName())) continue;
                out.add(e);
            }
            return out;
        }
        out.add(pred);
        return out;
    }

    /**
     * {@code z : S} com {@code S} um conjunto qualquer NÃO intervalo (caso (c)/(b) de §1) — {@code
     * null} se {@code c} não for dessa forma.
     */
    private static String membershipSetExpr(Element c, String boundVarName, BxmlTranslateContext ctx) {
        if (c == null || !"Exp_Comparison".equals(c.getLocalName()) || !":".equals(c.getAttribute("op"))) {
            return null;
        }
        Element[] pair = BxmlExpressionToAcsl.twoDirectExpChildren(c);
        if (pair[0] == null || pair[1] == null) return null;
        if (!"Id".equals(pair[0].getLocalName()) || !boundVarName.equals(pair[0].getAttribute("value"))) {
            return null;
        }
        if (BxmlExpressionToAcsl.isIntervalBinaryExp(pair[1])) return null;
        return BxmlExpressionToAcsl.translate(pair[1], ctx);
    }

    /**
     * Classifica o domínio {@code P} de {@code OP(z).(P | E)} — ver §1 da especificação:
     * <ul>
     *   <li>(a) {@code z : lo..hi} → {@link DomainKind#INTERVAL}, sem filtro.</li>
     *   <li>(b) {@code z : lo..hi & Q(z)} (ou {@code z:lo..hi & z:S}) → {@link DomainKind#INTERVAL},
     *       filtro = conjunção dos restantes conjuntos traduzida normalmente.</li>
     *   <li>(c) {@code z : S} (conjunto qualquer, ou interseção de vários {@code z:S_i}) → {@link
     *       DomainKind#SET}.</li>
     * </ul>
     * {@code null} se nenhuma forma reconhecida se aplicar (não improvisa — cai em TODO no chamador).
     */
    private static DomainClassification classifyDomain(
            Element guardPred, String boundVarName, BxmlTranslateContext ctx) {
        java.util.List<Element> conjuncts = conjunctsOf(guardPred);

        int intervalIdx = -1;
        String lo = null;
        String hi = null;
        for (int i = 0; i < conjuncts.size(); i++) {
            String[] bounds = intervalDomainBounds(conjuncts.get(i), boundVarName, ctx);
            if (bounds != null) {
                intervalIdx = i;
                lo = bounds[0];
                hi = bounds[1];
                break;
            }
        }
        if (intervalIdx >= 0) {
            java.util.List<Element> rest = new java.util.ArrayList<>(conjuncts);
            rest.remove(intervalIdx);
            // o filtro entra no CORPO da função gerada (HelperBuilder#interval), não no ponto de chamada
            return new DomainClassification(DomainKind.INTERVAL, lo, hi, java.util.List.copyOf(rest), null);
        }

        int setIdx = -1;
        String setExpr = null;
        for (int i = 0; i < conjuncts.size(); i++) {
            String s = membershipSetExpr(conjuncts.get(i), boundVarName, ctx);
            if (s != null) {
                setIdx = i;
                setExpr = s;
                break;
            }
        }
        if (setIdx < 0) return null;
        java.util.List<Element> rest = new java.util.ArrayList<>(conjuncts);
        rest.remove(setIdx);
        for (Element r : rest) {
            String extra = membershipSetExpr(r, boundVarName, ctx);
            if (extra == null) {
                // Conjunto extra não é 'z:S_i' — forma não coberta por §1; não improvisa.
                return null;
            }
            setExpr = "set_intersection(" + setExpr + ", " + extra + ")";
        }
        return new DomainClassification(DomainKind.SET, null, null, java.util.List.of(), setExpr);
    }



    /**
     * Argumentos livres de uma chamada a uma função gerada, com vírgula final ({@code ""} se não
     * houver): cada parâmetro na forma do escopo do chamador — o pré-estado para {@code x__0}
     * ({@code \old(x)} ou {@code \at(x, Pre)}) e {@code *p} para uma saída (ver {@link
     * BxmlAnnotationScope#helperArg}).
     */
    private static String callFreeArgs(java.util.List<String> freeVarNames, BxmlTranslateContext ctx) {
        return freeVarNames.isEmpty() ? "" : ctx.helperArgs(freeVarNames) + ", ";
    }

    /** §2/§2b: domínio-intervalo — recursão (SIGMA/PI) ou declaração+axiomas guardados (MIN/MAX). */
    private static String registerIntervalDomainSum(
            Element qe, SigmaFunctionRegistry.Op op, String boundVarName, DomainClassification dc, Element bodyExp,
            Element guardPred, String sourceComment, BxmlTranslateContext ctx, SigmaFunctionRegistry registry) {
        HelperBuilder.FreeVars fv = HelperBuilder.freeVariables(
                java.util.List.of(boundVarName), HelperBuilder.INTERVAL_TEMPLATE_NAMES, ctx, bodyExp, guardPred);
        HelperBuilder.IntervalBody body =
                HelperBuilder.interval(bodyExp, dc.filter(), boundVarName, qe, fv, java.util.Map.of(), true, ctx);
        String name = registry.registerInterval(op, fv.params(), fv.types(), sourceComment, body);
        return name + "(" + callFreeArgs(fv.names(), ctx) + dc.lo() + ", " + dc.hi() + ")";
    }

    /** §3: domínio-conjunto qualquer — axiomatização estrutural sobre {@code empty}/{@code singleton+union}. */
    private static String registerSetDomainSum(
            Element qe, SigmaFunctionRegistry.Op op, String boundVarName, Element boundVarTypref,
            DomainClassification dc, Element bodyExp, String sourceComment, BxmlTranslateContext ctx,
            SigmaFunctionRegistry registry) {
        // NÃO escanear a guarda aqui: para DomainKind.SET, classifyDomain exige que TODOS os
        // conjuntos da guarda sejam da forma "z:S_i" (senão devolve null, cai em TODO) — logo a
        // guarda inteira já foi consumida em dc.domainExprText() (o argumento "dom" passado no
        // call site), sem sobrar nenhum filtro que entre no CORPO da função gerada. Incluí-la
        // capturava o próprio identificador do domínio (ex.: FAM em "ss:FAM") como um parâmetro
        // livre espúrio — duplicado com o "dom" já passado (inter_func01(FAM, FAM), "incompatible
        // types" no Frama-C).
        HelperBuilder.FreeVars fv = HelperBuilder.freeVariables(
                java.util.List.of(boundVarName), HelperBuilder.SET_TEMPLATE_NAMES, ctx, bodyExp);
        String bodyForX = HelperBuilder.expressionAt(bodyExp, boundVarName, "x", qe, fv, java.util.Map.of(), ctx);

        // tipo do ligador (BinderType): um conjunto B diferido (ex. ISLAND) é 'integer'
        String boundVarType = BinderType.of(boundVarTypref, ctx.types());

        String name = registry.registerSet(
                op, fv.params(), fv.types(), sourceComment, boundVarType, bodyForX, dc.domainExprText(),
                HelperBuilder.domainParamName(bodyExp, fv));
        return name + "(" + callFreeArgs(fv.names(), ctx) + dc.domainExprText() + ")";
    }

    /**
     * §4: duas variáveis ligadas — gera uma função interna (indexada pelo valor corrente da externa,
     * parâmetro extra {@code x}) e uma externa que a chama, ambas via {@link
     * #registerIntervalDomainSum}-like recursão em {@link SigmaFunctionRegistry#registerInterval}.
     * Suporta apenas a forma mais simples: ambas as variáveis com domínio {@code lo..hi} literal, sem
     * filtro adicional (os limites da interna podem referenciar a externa) — qualquer outra forma cai
     * em TODO, não é improvisada.
     */
    private static String translateNestedGeneralizedSum(
            Element qe, SigmaFunctionRegistry.Op op, String outerVar, String innerVar, Element guardPred,
            Element bodyExp, BxmlTranslateContext ctx, SigmaFunctionRegistry registry) {
        java.util.List<Element> conjuncts = conjunctsOf(guardPred);
        String[] outerBounds = null;
        Element[] innerBounds = null;
        java.util.List<Element> rest = new java.util.ArrayList<>();
        for (Element c : conjuncts) {
            if (outerBounds == null) {
                String[] b = intervalDomainBounds(c, outerVar, ctx);
                if (b != null) {
                    outerBounds = b;
                    continue;
                }
            }
            if (innerBounds == null) {
                Element[] b = intervalDomainBoundElements(c, innerVar);
                if (b != null) {
                    innerBounds = b;
                    continue;
                }
            }
            rest.add(c);
        }
        if (outerBounds == null || innerBounds == null || !rest.isEmpty()) {
            return Unsupported.marker("domínio de " + opBSyntax(op) + "(" + outerVar + "," + innerVar
                    + ") não reconhecido — suportado apenas '" + outerVar + ":lo..hi & " + innerVar
                    + ":lo..hi' (sem filtro extra)");
        }

        HelperBuilder.FreeVars fv = HelperBuilder.freeVariables(
                java.util.List.of(outerVar, innerVar), HelperBuilder.INTERVAL_TEMPLATE_NAMES, ctx, bodyExp,
                guardPred);
        // dentro do corpo da função externa: os próprios nomes de parâmetro
        String freeArgs = fv.params().isEmpty() ? "" : String.join(", ", fv.params()) + ", ";

        // Interna: parâmetro extra "x" representa o valor corrente da variável externa.
        java.util.List<String> innerFreeNames = new java.util.ArrayList<>(fv.params());
        innerFreeNames.add("x");
        java.util.List<String> innerFreeTypes = new java.util.ArrayList<>(fv.types());
        innerFreeTypes.add("integer");
        HelperBuilder.IntervalBody innerBody = HelperBuilder.interval(
                bodyExp, java.util.List.of(), innerVar, qe, fv, java.util.Map.of(outerVar, "x"), false, ctx);
        String innerComment = opBSyntax(op) + "(" + innerVar + ") interno de "
                + describeGeneralizedSum(op, outerVar + "," + innerVar, guardPred, bodyExp, ctx);
        String innerName = registry.registerInterval(op, innerFreeNames, innerFreeTypes, innerComment, innerBody);

        // Externa: o corpo chama a interna com os limites dela (que podem ler a externa) no ponto
        String[] outerAt = new String[4];
        String[] points = {"lo", "hi", "k", "m"};
        for (int i = 0; i < points.length; i++) {
            java.util.Map<String, String> at = java.util.Map.of(outerVar, points[i]);
            BxmlTranslateContext body = HelperBuilder.bodyContext(ctx, qe, fv, at);
            outerAt[i] = innerName + "(" + freeArgs + points[i] + ", "
                    + BxmlExpressionToAcsl.translate(innerBounds[0], body) + ", "
                    + BxmlExpressionToAcsl.translate(innerBounds[1], body) + ")";
        }
        HelperBuilder.IntervalBody outerBody = new HelperBuilder.IntervalBody(
                outerAt[0], outerAt[1], outerAt[2], outerAt[3], null, null, null, null, null, null, null);
        String outerComment = describeGeneralizedSum(op, outerVar + "," + innerVar, guardPred, bodyExp, ctx);
        String outerName = registry.registerInterval(op, fv.params(), fv.types(), outerComment, outerBody);
        return outerName + "(" + callFreeArgs(fv.names(), ctx) + outerBounds[0] + ", " + outerBounds[1] + ")";
    }

    // ══════════════ UNION / INTER (Quantified_Exp type='UNION'/'INTER') ══════════════

    private static String unionInterOpName(UnionInterFunctionRegistry.Op op) {
        return op == UnionInterFunctionRegistry.Op.UNION ? "UNION" : "INTER";
    }

    /**
     * B {@code UNION/INTER(z).(P | E)} → função lógica nomeada registada em {@link
     * UnionInterFunctionRegistry}. {@code E} tem de ser set-valued (verificado aqui); classifica o
     * domínio {@code P} reusando {@link #classifyDomain} (mesma lógica de {@code
     * translateGeneralizedQuantifiedExp}) para escolher entre recursão em intervalo e
     * axiomatização sobre conjunto qualquer.
     */
    private static String translateUnionInterExp(
            Element qe, UnionInterFunctionRegistry.Op op, BxmlTranslateContext ctx) {
        Element varsEl = BxmlExpressionToAcsl.childByLocalName(qe, "Variables");
        java.util.List<String> boundVarNames = new java.util.ArrayList<>();
        java.util.List<Element> boundVarTyprefs = new java.util.ArrayList<>();
        if (varsEl != null) {
            NodeList nl = varsEl.getChildNodes();
            for (int i = 0; i < nl.getLength(); i++) {
                Node n = nl.item(i);
                if (n.getNodeType() != Node.ELEMENT_NODE) continue;
                Element idEl = (Element) n;
                if (!"Id".equals(idEl.getLocalName())) continue;
                boundVarNames.add(idEl.getAttribute("value"));
                boundVarTyprefs.add(idEl);
            }
        }
        if (boundVarNames.isEmpty()) {
            return Unsupported.marker(unionInterOpName(op) + " sem variaveis ligadas");
        }

        Element guardEl = BxmlExpressionToAcsl.childByLocalName(qe, "Pred");
        Element guardPred = guardEl != null ? BxmlExpressionToAcsl.firstExpChild(guardEl) : null;

        Element bodyEl = BxmlExpressionToAcsl.childByLocalName(qe, "Body");
        if (bodyEl == null) return Unsupported.marker(unionInterOpName(op) + " sem corpo");
        Element bodyExp = BxmlExpressionToAcsl.firstExpChild(bodyEl);
        if (bodyExp == null) return Unsupported.marker(unionInterOpName(op) + " sem corpo");

        // pelo TIPO do corpo (ex.: player_islands(pp) : Set<integer>, via player_islands :
        // Relation<integer, Set<integer>>): um conjunto de elementos, não de pares
        if (!isUnionInterBodySetValued(bodyExp, ctx)) {
            return Unsupported.marker("" + unionInterOpName(op)
                    + " com corpo não set-valued — construção B mal tipada, não improvisado");
        }

        UnionInterFunctionRegistry registry = ctx.unionInterRegistry();
        if (registry == null) {
            return Unsupported.noRegistry(unionInterOpName(op));
        }

        if (boundVarNames.size() > 1) {
            return Unsupported.marker("" + unionInterOpName(op)
                    + " com mais de 1 variável ligada não suportado");
        }

        String boundVarName = boundVarNames.get(0);
        DomainClassification dc = classifyDomain(guardPred, boundVarName, ctx);
        if (dc == null) {
            return Unsupported.marker("domínio de " + unionInterOpName(op) + "(" + boundVarName
                    + ") não reconhecido");
        }
        String elementType = elementTypeOfSetValuedExp(bodyExp, ctx);
        String sourceComment = describeUnionInter(op, boundVarName, guardPred, bodyExp, ctx);

        if (dc.kind() == DomainKind.SET) {
            return registerUnionInterSetDomain(
                    qe, op, boundVarName, boundVarTyprefs.get(0), dc, bodyExp, elementType,
                    sourceComment, ctx, registry);
        }
        return registerUnionInterIntervalDomain(
                qe, op, boundVarName, dc, bodyExp, guardPred, elementType, sourceComment, ctx, registry);
    }

    /** Comentário {@code OP(z).(P | E)} citando a construção B de origem — ver {@link #describeGeneralizedSum}. */
    private static String describeUnionInter(
            UnionInterFunctionRegistry.Op op, String boundVarNames, Element guardPred, Element bodyExp,
            BxmlTranslateContext ctx) {
        String predText;
        try {
            predText = guardPred != null ? BxmlPredicateToAcsl.translatePropertyPred(guardPred, ctx) : "?";
        } catch (RuntimeException ex) {
            predText = "?";
        }
        String bodyText;
        try {
            bodyText = BxmlExpressionToAcsl.translate(bodyExp, ctx);
        } catch (RuntimeException ex) {
            bodyText = "?";
        }
        return unionInterOpName(op) + "(" + boundVarNames + ").(" + predText + " | " + bodyText + ")";
    }

    /**
     * {@code true} se a sorte de {@code exp} ({@link ExpressionSort}) for um conjunto de elementos
     * ({@code Set<...>}, não relação): cobre também uma aplicação funcional cujo CODOMÍNIO é um
     * conjunto (ex.: {@code player_islands(pp)}), o caso mais comum de corpo de {@code UNION}/{@code
     * INTER}.
     */
    private static boolean isUnionInterBodySetValued(Element exp, BxmlTranslateContext ctx) {
        return ExpressionSort.of(exp, ctx).kind() == ExpressionSort.Kind.SET;
    }

    /**
     * Tipo ACSL do elemento de uma expressão set-valued (o {@code T} de {@code Set<T>}), a partir do
     * seu próprio {@code typref} (representa {@code POW(X)}) — {@link
     * BxmlTypeRegistry#acslVariableLogicTypeFromTypref} já resolve {@code POW(X)} para {@code
     * Set<...>}; extrai-se aqui só o elemento.
     */
    private static String elementTypeOfSetValuedExp(Element exp, BxmlTranslateContext ctx) {
        String full = BxmlTypeRegistry.hasTypref(exp) ? ctx.types().variableLogicTypeOf(exp) : "Set<integer>";
        if (full.startsWith("Set<") && full.endsWith(">")) {
            return full.substring(4, full.length() - 1).trim();
        }
        return "integer";
    }

    /**
     * Nome B cru do elemento de uma expressão set-valued (ex. {@code ISLAND}, não {@code integer}) —
     * para procurar um universo tipado {@code U_T} em {@link BxmlTranslateContext#enumeratedSetRenames()}
     * (só tem entradas para conjuntos diferidos/enumerados da máquina, nunca para {@code INTEGER}/
     * {@code NAT}/{@code BOOL} — por isso a procura falha "naturalmente" para tipos sem universo finito).
     */
    private static String rawElementNameOfSetValuedExp(Element exp, BxmlTranslateContext ctx) {
        return ctx.types().setElementTypeNameOf(exp);
    }

    /** §2/§2b/§3/§3b: domínio-intervalo. */
    private static String registerUnionInterIntervalDomain(
            Element qe, UnionInterFunctionRegistry.Op op, String boundVarName, DomainClassification dc,
            Element bodyExp, Element guardPred, String elementType, String sourceComment,
            BxmlTranslateContext ctx, UnionInterFunctionRegistry registry) {
        HelperBuilder.FreeVars fv = HelperBuilder.freeVariables(
                java.util.List.of(boundVarName), HelperBuilder.INTERVAL_TEMPLATE_NAMES, ctx, bodyExp, guardPred);

        boolean hasUniverse = false;
        String universeExpr = null;
        if (op == UnionInterFunctionRegistry.Op.INTER) {
            String rawElem = rawElementNameOfSetValuedExp(bodyExp, ctx);
            String qualified = rawElem != null ? ctx.enumeratedSetRenames().get(rawElem) : null;
            if (qualified != null) {
                hasUniverse = true;
                universeExpr = qualified;
            }
        }

        // INTER sem universo tipado E com filtro: UnionInterFunctionRegistry#appendIntervalEntry
        // (chamado bem mais tarde, ao formatar o bloco axiomático a partir dos Entry acumulados) não
        // gera declaração nenhuma para este caso — só um comentário TODO (ver §3b). Se
        // registerInterval fosse chamado mesmo assim, o nome alocado (ex. interNN) já ficaria
        // embutido AQUI na expressão ACSL antes dessa decisão, produzindo uma referência pendurada
        // a um símbolo nunca declarado ("unbound logic function" no -acsl-import, sem pista da causa
        // real). Verificar a MESMA condição aqui, antes de alocar o nome, evita o símbolo pendurado —
        // troca por um TODO visível, igual ao resto deste ficheiro para formas não suportadas.
        if (op == UnionInterFunctionRegistry.Op.INTER && !hasUniverse && !dc.filter().isEmpty()) {
            return Unsupported.marker("INTER com filtro e sem universo tipado — não suportado (ver "
                    + "UnionInterFunctionRegistry#appendIntervalEntry §3b)");
        }
        HelperBuilder.IntervalBody body =
                HelperBuilder.interval(bodyExp, dc.filter(), boundVarName, qe, fv, java.util.Map.of(), true, ctx);
        String name = registry.registerInterval(
                op, fv.params(), fv.types(), sourceComment, elementType, body, hasUniverse, universeExpr);
        return name + "(" + callFreeArgs(fv.names(), ctx) + dc.lo() + ", " + dc.hi() + ")";
    }

    /** §4: domínio-conjunto qualquer. */
    private static String registerUnionInterSetDomain(
            Element qe, UnionInterFunctionRegistry.Op op, String boundVarName, Element boundVarTypref,
            DomainClassification dc, Element bodyExp, String elementType, String sourceComment,
            BxmlTranslateContext ctx, UnionInterFunctionRegistry registry) {
        // NÃO escanear a guarda — mesmo motivo de registerSetDomainSum (SIGMA)
        HelperBuilder.FreeVars fv = HelperBuilder.freeVariables(
                java.util.List.of(boundVarName), HelperBuilder.SET_TEMPLATE_NAMES, ctx, bodyExp);
        String bodyForX = HelperBuilder.expressionAt(bodyExp, boundVarName, "x", qe, fv, java.util.Map.of(), ctx);

        // Tipo do elemento do DOMÍNIO (não de E) — para \forall x/Set<T> dom da axiomatização §4:
        // o tipo do ligador (BinderType), como no SIGMA (registerSetDomainSum).
        String boundVarType = BinderType.of(boundVarTypref, ctx.types());

        String name = registry.registerSet(
                op, fv.params(), fv.types(), sourceComment, elementType, boundVarType, bodyForX,
                dc.domainExprText(), HelperBuilder.domainParamName(bodyExp, fv));
        return name + "(" + callFreeArgs(fv.names(), ctx) + dc.domainExprText() + ")";
    }

    /**
     * Forma "sequence builder": {@code % x.(x : lo..hi | E)} → função lógica recursiva sobre
     * {@code \list}, registada em {@link LambdaFunctionRegistry#registerSequenceBuilder}. Ver
     * {@link #translateQuantifiedExp}. Variáveis livres: as do corpo e da guarda (que contém lo/hi,
     * ex. card(array)); a função gerada é pura e genérica (sem reads de variável global), logo uma
     * variável de outra máquina entra como parâmetro tipado explícito.
     */
    private static String translateSequenceBuilderLambda(
            Element qe, String boundVarName, String loExpr, String hiExpr, Element bodyExp, Element guardPred,
            BxmlTranslateContext ctx) {
        HelperBuilder.FreeVars fv = HelperBuilder.freeVariables(
                java.util.List.of(boundVarName), HelperBuilder.SEQUENCE_TEMPLATE_NAMES, ctx, bodyExp, guardPred);
        String bodyForLo = LambdaSignature.valueOf(qe, bodyExp,
                HelperBuilder.expressionAt(bodyExp, boundVarName, "lo", qe, fv, java.util.Map.of(), ctx), ctx);
        String bodyForLoPlusK = LambdaSignature.valueOf(qe, bodyExp,
                HelperBuilder.expressionAt(bodyExp, boundVarName, "(lo + k)", qe, fv, java.util.Map.of(), ctx), ctx);

        LambdaFunctionRegistry registry = ctx.lambdaRegistry();
        if (registry == null) {
            return Unsupported.noRegistry("lambda sequencia");
        }
        String name = registry.registerSequenceBuilder(
                fv.params(), fv.types(), LambdaSignature.rangeOf(qe, ctx), bodyForLo, bodyForLoPlusK);
        return name + "(" + callFreeArgs(fv.names(), ctx) + loExpr + ", " + hiExpr + ")";
    }

    /**
     * Forma "mapa": {@code % x.(P | E)} com domínio não-intervalo, ou múltiplas variáveis ligadas.
     * {@code pointCall}: função/predicado ponto-a-ponto ({@link LambdaFunctionRegistry#register}/{@link
     * LambdaFunctionRegistry#registerFunction}) com as variáveis ligadas como últimos parâmetros;
     * senão o termo de relação ({@link LambdaFunctionRegistry#registerRelation}). Tipos pela
     * assinatura B da lambda ({@link LambdaSignature}).
     */
    private static String translateMapLambda(
            Element qe, java.util.List<String> boundVarNames, Element guardPred, Element bodyExp,
            boolean pointCall, BxmlTranslateContext ctx) {
        boolean isBooleanBody = "Boolean_Exp".equals(bodyExp.getLocalName());
        Element bodyRoot = bodyExp; // elemento cuja sub-árvore é o corpo
        if (isBooleanBody) {
            bodyRoot = BxmlExpressionToAcsl.firstExpChild(bodyExp);
            if (bodyRoot == null) return Unsupported.marker("lambda sem corpo");
        }

        // Variáveis livres: as do corpo e da guarda (ex.: card(array) na guarda). Variáveis de
        // estado (desta máquina ou de outra) viram parâmetro, como nos demais helpers: o axioma _def
        // não tem rótulo e valeria para todo estado de memória.
        HelperBuilder.FreeVars fv =
                HelperBuilder.freeVariables(boundVarNames, java.util.Set.of(), ctx, bodyRoot, guardPred);
        // as variáveis ligadas são os últimos parâmetros, pelo próprio nome B
        java.util.Map<String, String> self = new java.util.LinkedHashMap<>();
        for (String v : boundVarNames) self.put(v, v);
        BxmlTranslateContext body = HelperBuilder.bodyContext(ctx, qe, fv, self);
        String guardStr = guardPred != null ? BxmlPredicateToAcsl.translatePropertyPred(guardPred, body) : null;
        String bodyStr = isBooleanBody
                ? BxmlPredicateToAcsl.translatePropertyPred(bodyRoot, body)
                : LambdaSignature.valueOf(qe, bodyExp, BxmlExpressionToAcsl.translate(bodyExp, body), ctx);
        LambdaSignature sig = LambdaSignature.of(qe, lambdaBoundVarIdElements(qe), guardPred, bodyExp, ctx);

        LambdaFunctionRegistry registry = ctx.lambdaRegistry();
        if (registry == null) {
            return Unsupported.noRegistry("lambda");
        }
        if (!pointCall) {
            boolean structural = !isBooleanBody && LambdaSignature.rangeIsSet(qe, ctx);
            String name = registry.registerRelation(
                    fv.params(), fv.types(), boundVarNames, sig.boundTypes(), LambdaSignature.relationTypeOf(qe, ctx),
                    sig.rangeType(), structural, bodyStr, guardStr);
            return fv.names().isEmpty() ? name : name + "(" + ctx.helperArgs(fv.names()) + ")";
        }
        String name = isBooleanBody
                ? registry.register(fv.params(), fv.types(), boundVarNames, sig.boundTypes(), bodyStr, guardStr)
                : registry.registerFunction(
                        fv.params(), fv.types(), boundVarNames, sig.boundTypes(), bodyStr, sig.rangeType(), guardStr);
        return name + "(" + callFreeArgs(fv.names(), ctx) + String.join(", ", boundVarNames) + ")";
    }





    /**
     * {@code V = %x.(x:D | E)} traduzido pelo MODELO DE MAPA (ver {@link #translateMapLambda} /
     * {@link #isMapModelLambda}) — tanto corpo valorado-em-conjunto ({@code E = {y|Q}}) quanto
     * corpo escalar (ex. {@code E} inteiro). Uma igualdade nua {@code V == lambda_funcNN(x)} não
     * faz sentido: {@code V} é a RELAÇÃO/FUNÇÃO INTEIRA, {@code lambda_funcNN(x)} é só o valor NUM
     * ponto {@code x} (que fica livre, sem nada que o ligue) — a relação correta é pontual,
     * restrita ao domínio {@code D}: {@code \forall Tx x; D ==> equals(function_apply(V,x),
     * lambda_funcNN(x))} (corpo valorado-em-conjunto) ou {@code \forall Tx x; D ==>
     * function_apply(V,x) == lambda_funcNN(x)} (corpo escalar). Com N&gt;1 variáveis ligadas (ex.
     * {@code add_uint32 = %(x1,x2).(x1:D1 & x2:D2 | x1+x2)}), o argumento de {@code
     * function_apply} é o par ACHATADO À ESQUERDA {@code couple(x1, x2)} (mesma convenção de
     * {@code GhostNamespacePrefixer#uncurryAbstractConstantApplications}), com um {@code \forall}
     * por cada variável — sem isto ({@code function_apply(V, x1, x2)} ou pior, nenhum envolvimento
     * nenhum) x1/x2 ficavam LIVRES na comparação nua {@code V == lambda_funcNN(...)}, "unbound
     * logic variable x1" no {@code -acsl-import} (só descoberto ao corrigir a tipagem de variável
     * livre de {@link #resolveFreeVarType} deixar de mascarar este erro com "incompatible types"
     * mais cedo no mesmo ficheiro). Devolve {@code null} se {@code lambdaEl} não tiver esta forma,
     * se o corpo for booleano (predicado, tratado à parte — ver {@link BxmlConstantsAndProperties}),
     * ou se a classificação escolher o modelo de sequência (ver {@link #isMapModelLambda}) — nesse
     * caso o chamador cai no caminho genérico ({@code \list}, já correto sem este envolvimento).
     */
    static String setValuedMapLambdaPointwiseEquality(
            Element varEl, Element lambdaEl, BxmlTranslateContext ctx) {
        if (!"Quantified_Exp".equals(lambdaEl.getLocalName()) || !"%".equals(lambdaEl.getAttribute("type"))) {
            return null;
        }
        List<Element> boundVarIds = lambdaBoundVarIdElements(lambdaEl);
        if (boundVarIds.isEmpty()) return null;
        Element bodyEl = BxmlExpressionToAcsl.childByLocalName(lambdaEl, "Body");
        Element bodyExp = bodyEl != null ? BxmlExpressionToAcsl.firstExpChild(bodyEl) : null;
        if (bodyExp == null || "Boolean_Exp".equals(bodyExp.getLocalName())) {
            return null;
        }
        if (!isMapModelLambda(lambdaEl, ctx)) {
            return null; // modelo de sequência escolhido — \list, sem necessidade de envolvimento
        }
        boolean isSetValuedBody = LambdaSignature.rangeIsSet(lambdaEl, ctx);

        Element guardEl = BxmlExpressionToAcsl.childByLocalName(lambdaEl, "Pred");
        Element guardPred = guardEl != null ? BxmlExpressionToAcsl.firstExpChild(guardEl) : null;

        List<String> boundVarDecls = new ArrayList<>();
        String appliedArg = null;
        for (Element boundIdEl : boundVarIds) {
            String boundVar = boundIdEl.getAttribute("value");
            String acslT = BinderType.of(boundIdEl, guardPred, ctx);
            boundVarDecls.add(acslT + " " + boundVar);
            appliedArg = appliedArg == null ? boundVar : "couple(" + appliedArg + ", " + boundVar + ")";
        }

        String varStr = BxmlExpressionToAcsl.translate(varEl, ctx);
        // BxmlExpressionToAcsl.translate() regista o lambda em ctx.lambdaRegistry() e devolve a chamada já correta
        // (ex. "lambda_func01(pp)") — reaproveita translateMapLambda em vez de duplicar a lógica.
        String lambdaCall = lambdaPointCall(lambdaEl, ctx);
        String guardStr = guardPred != null ? BxmlPredicateToAcsl.translatePropertyPred(guardPred, ctx) : "\\true";

        String pointwiseComparison = isSetValuedBody
                ? "equals(function_apply(" + varStr + ", " + appliedArg + "), " + lambdaCall + ")"
                : "(function_apply(" + varStr + ", " + appliedArg + ") == " + lambdaCall + ")";
        String decls = String.join(", ", boundVarDecls);
        // B: V = %x.(G | E) também fixa o domínio, dom(V) = {x | G} (como lambdaAssignmentPointwise).
        return "(\\forall " + decls + "; (" + guardStr + ") ==> " + pointwiseComparison + ") && (\\forall "
                + decls + "; belongs(" + appliedArg + ", dom(" + varStr + ")) <==> (" + guardStr + "))";
    }














}
