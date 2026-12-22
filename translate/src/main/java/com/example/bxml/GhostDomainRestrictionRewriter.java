package com.example.bxml;

import java.util.Set;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Domínio e tamanho de um array C que representa uma função parcial B ({@code p : lo..hi +-> R} na
 * pré-condição): nome e chamada {@code array_to_function_*}, comprimento e último índice.
 */
final class GhostDomainRestrictionRewriter {

    private GhostDomainRestrictionRewriter() {}

    /**
     * Nome da função {@code array_to_function_*} correto para o codomínio da seta B pai de
     * {@code domain} (elemento retornado por {@link #partialFunctionDomainFromPreconditionInPred}):
     * {@code array_to_function_bool} para codomínio {@code BOOL}, senão {@code array_to_function_int}
     * — mesmo critério do lado real ({@code BxmlOperationsTranslator#arrowCodomainIsBool} /
     * {@code BxmlMachineVariables#arrowCodomainIsBool}). Sem isto o lado ghost emitia sempre o nome
     * sem sufixo {@code array_to_function}, que não existe na B2ACSLLib (só {@code
     * array_to_function_int}/{@code array_to_function_bool}), e o front-end isolado do {@code .ci}
     * rejeitava com "unbound logic function".
     */
    /**
     * {@code array_to_function_int((int*)(p), len)} / {@code array_to_function_bool((_Bool*)(p), len)}:
     * a mesma forma (com cast) do contrato real e do rules (Register: dlib_array_to_function_int(ee, n)
     * sem cast contava como significado diferente).
     */
    static String arrayToFunctionCall(String fnName, String pointer, String len) {
        String cast = fnName != null && fnName.endsWith("array_to_function_bool") ? "_Bool" : "int";
        return fnName + "((" + cast + "*)(" + pointer + "), " + len + ")";
    }

    static String arrayToFunctionNameForDomain(Element domain) {
        Node parent = domain == null ? null : domain.getParentNode();
        if (parent instanceof Element arrow) {
            Element codomain = BxmlExpressionToAcsl.twoDirectExpChildren(arrow)[1];
            if (codomain != null
                    && "Id".equals(codomain.getLocalName())
                    && "BOOL".equals(codomain.getAttribute("value"))) {
                return "array_to_function_bool";
            }
        }
        return "array_to_function_int";
    }

    static Element partialFunctionDomainFromPreconditionInPred(Element pred, String paramName) {
        if (pred == null) {
            return null;
        }
        String ln = pred.getLocalName();
        if ("Precondition".equals(ln)) {
            NodeList nl = pred.getChildNodes();
            for (int i = 0; i < nl.getLength(); i++) {
                Node n = nl.item(i);
                if (n.getNodeType() != Node.ELEMENT_NODE) continue;
                Element ch = (Element) n;
                if ("Attr".equals(ch.getLocalName())) continue;
                Element d = partialFunctionDomainFromPreconditionInPred(ch, paramName);
                if (d != null) {
                    return d;
                }
            }
            return null;
        }
        if ("Exp_Comparison".equals(ln)) {
            String op = BxmlDomUtils.normalizeColonLikeOp(pred.getAttribute("op"));
            if (":".equals(op)) {
                Element[] pair = BxmlExpressionToAcsl.twoDirectExpChildren(pred);
                if (pair[0] != null
                        && "Id".equals(pair[0].getLocalName())
                        && paramName.equals(pair[0].getAttribute("value").trim())
                        && pair[1] != null
                        && BxmlExpressionToAcsl.isFunctionArrowType(pair[1])) {
                    Element[] arrow = BxmlExpressionToAcsl.twoDirectExpChildren(pair[1]);
                    if (arrow[0] != null) {
                        return arrow[0];
                    }
                }
            }
            return null;
        }
        if ("Nary_Pred".equals(ln)) {
            NodeList nl = pred.getChildNodes();
            for (int i = 0; i < nl.getLength(); i++) {
                Node n = nl.item(i);
                if (n.getNodeType() != Node.ELEMENT_NODE) continue;
                Element ch = (Element) n;
                if ("Attr".equals(ch.getLocalName())) continue;
                Element d = partialFunctionDomainFromPreconditionInPred(ch, paramName);
                if (d != null) {
                    return d;
                }
            }
            return null;
        }
        if ("Unary_Pred".equals(ln)) {
            Element inner = GhostOperationsCiGenerator.firstPredChildElement(pred);
            return partialFunctionDomainFromPreconditionInPred(inner, paramName);
        }
        if ("Binary_Pred".equals(ln)) {
            Element[] pair = BxmlDomUtils.twoDirectPredChildren(pred);
            if (pair[0] != null) {
                Element d = partialFunctionDomainFromPreconditionInPred(pair[0], paramName);
                if (d != null) {
                    return d;
                }
            }
            if (pair[1] != null) {
                return partialFunctionDomainFromPreconditionInPred(pair[1], paramName);
            }
        }
        return null;
    }

    /**
     * Comprimento ACSL do array C que representa {@code domain} (domínio de uma função/relação B
     * total sobre um intervalo, ex. {@code array_to_function_int(p, len)}). {@code domain} pode ser
     * um domínio COMPOSTO (produto cartesiano de N&gt;=2 intervalos, ex. {@code (0..maximum)*(0..
     * outro)} — uma "matriz" B, sem tipo array nativo) — o array C continua achatado em UMA única
     * dimensão (mesma convenção já usada por {@link #arrayToFunctionNameForDomain} e pelo caminho
     * baseado em laço, ver {@code BxmlOperationsTranslator#extractFunctionTypedOutputBounds}), então
     * o comprimento total é o PRODUTO das cardinalidades de cada fator, recursivamente (associa à
     * esquerda, como o próprio B), não colchetes aninhados {@code p[0..N][0..M]}.
     */
    static String arrayLengthAcslFromDomain(
            Element domain, BxmlTranslateContext ctx, Set<String> concreteConstantNames) {
        String raw = rawArrayLengthExprFromDomain(domain, ctx);
        return raw == null ? null : GhostOperationsCiGenerator.ghostDummyConcreteRefs(raw, concreteConstantNames);
    }

    /**
     * Ultimo indice do array C que representa {@code domain} (para {@code \valid(p + (0 .. i))}
     * e {@code assigns *(p + (0 .. i))}): {@code high} para {@code 0..high}, e o comprimento
     * ({@link #arrayLengthAcslFromDomain}) menos 1 nos demais casos.
     */
    static String arrayLastIndexAcslFromDomain(Element domain, BxmlTranslateContext ctx) {
        if (domain != null && ctx != null
                && (BxmlExpressionToAcsl.isIntervalBinaryExp(domain) || "Id".equals(domain.getLocalName()))) {
            // intervalo literal ou conjunto nomeado (SetValuationResolver)
            java.util.Optional<SetValuationResolver.Interval> iv =
                    SetValuationResolver.of(domain, BxmlDomUtils.enclosingMachine(domain), ctx, null);
            if (iv.isPresent()) {
                String low = iv.get().low();
                String high = iv.get().high();
                return "0".equals(low) ? high : "(" + high + " - (" + low + "))";
            }
            return null;
        }
        String len = rawArrayLengthExprFromDomain(domain, ctx);
        return len == null ? null : "(" + len + " - 1)";
    }

    private static String rawArrayLengthExprFromDomain(Element domain, BxmlTranslateContext ctx) {
        if (domain == null || ctx == null) {
            return null;
        }
        if (BxmlExpressionToAcsl.isIntervalBinaryExp(domain) || "Id".equals(domain.getLocalName())) {
            // cardinalidade de low..high, inclusive para low = 0: array_to_function_int(a, n)
            // cobre [0, n), entao 0..maximum tem maximum + 1 elementos (devolver so "high" deixava
            // o ensures de Registro.elements impossivel). Conjunto nomeado: SetValuationResolver.
            return SetValuationResolver.of(domain, BxmlDomUtils.enclosingMachine(domain), ctx, null)
                    .map(SetValuationResolver.Interval::cardinality)
                    .orElse(null);
        }
        if ("Binary_Exp".equals(domain.getLocalName())
                && BxmlExpressionToAcsl.isCartesianProduct(domain.getAttribute("op"))) {
            Element[] factors = BxmlExpressionToAcsl.twoDirectExpChildren(domain);
            String left = rawArrayLengthExprFromDomain(factors[0], ctx);
            String right = rawArrayLengthExprFromDomain(factors[1], ctx);
            if (left == null || right == null) {
                return null;
            }
            return "(" + left + ") * (" + right + ")";
        }
        return null;
    }
}
