package com.example.bxml;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

import org.w3c.dom.Element;

/**
 * Constante B definida por uma lambda de valor BOOL, {@code C = %(x1,..,xn).(P | E)} com o
 * codomínio BOOL pelo {@code typref} da lambda, num conjuntor qualquer de {@code PROPERTIES} (eixo
 * E7c). Declarada {@code logic boolean C(T1 x1, ..)}, com o tipo B de cada ligador
 * ({@link BinderType}); aplicada como chamada direta {@code C(a, b)}; definida por
 * {@code \forall T1 x1, ..; C(x1, ..) <==> lambda_funcNN(x1, ..)}. Uma decisão só para o lado real e
 * o ghost. Com outro codomínio a constante é uma relação comum (igualdade ponto a ponto).
 *
 * @param name nome B da constante
 * @param lambda a lambda que a define
 */
record LambdaConstant(String name, Element lambda) {

    /** As constantes abstratas de {@code machineEl} definidas por lambda de valor BOOL, pela ordem de PROPERTIES. */
    static Map<String, LambdaConstant> of(Element machineEl) {
        Map<String, LambdaConstant> out = new LinkedHashMap<>();
        if (machineEl == null) return out;
        Element props = BxmlDomUtils.firstChildElement(machineEl, "Properties");
        if (props == null) return out;
        Set<String> constants = BxmlConstantsAndProperties.abstractConstantNames(machineEl);
        BxmlTypeRegistry types = BxmlTypeRegistry.fromMachine(machineEl);
        for (Element top : BxmlDomUtils.directExpChildren(props)) {
            for (Element c : BxmlPredicateToAcsl.conjunctsOf(top)) {
                LambdaConstant lc = definedBy(c, constants, types);
                if (lc != null) out.putIfAbsent(lc.name(), lc);
            }
        }
        return out;
    }

    /** {@code C = %..} com {@code C} em {@code constants} e codomínio BOOL; {@code null} senão. */
    private static LambdaConstant definedBy(Element conjunct, Set<String> constants, BxmlTypeRegistry types) {
        if (!"Exp_Comparison".equals(conjunct.getLocalName()) || !"=".equals(conjunct.getAttribute("op").trim())) {
            return null;
        }
        Element[] pair = BxmlExpressionToAcsl.twoDirectExpChildren(conjunct);
        if (pair[0] == null || pair[1] == null || !"Id".equals(pair[0].getLocalName())) return null;
        String name = pair[0].getAttribute("value").trim();
        Element lambda = pair[1];
        if (!constants.contains(name)
                || !"Quantified_Exp".equals(lambda.getLocalName())
                || !"%".equals(lambda.getAttribute("type").trim())
                || GeneralizedQuantifierTranslator.lambdaBoundVarIdElements(lambda).isEmpty()) {
            return null;
        }
        return LambdaSignature.rangeIsBool(lambda, types) ? new LambdaConstant(name, lambda) : null;
    }

    List<Element> boundIds() {
        return GeneralizedQuantifierTranslator.lambdaBoundVarIdElements(lambda);
    }

    List<String> boundNames() {
        List<String> out = new ArrayList<>();
        for (Element id : boundIds()) out.add(id.getAttribute("value").trim());
        return out;
    }

    /** {@code T1 x1, T2 x2}: os ligadores com o seu tipo ({@code typeMap}: ex. a forma ghost). */
    String typedParams(BxmlTranslateContext ctx, UnaryOperator<String> typeMap) {
        Element guardEl = BxmlExpressionToAcsl.childByLocalName(lambda, "Pred");
        Element guard = guardEl != null ? BxmlExpressionToAcsl.firstExpChild(guardEl) : null;
        List<String> out = new ArrayList<>();
        for (Element id : boundIds()) {
            out.add(typeMap.apply(BinderType.of(id, guard, ctx)) + " " + id.getAttribute("value").trim());
        }
        return String.join(", ", out);
    }

    /** {@code logic boolean C(T1 x1, ..)} (sem o {@code ;}). */
    String declaration(String declaredName, BxmlTranslateContext ctx, UnaryOperator<String> typeMap) {
        return "logic boolean " + declaredName + "(" + typedParams(ctx, typeMap) + ")";
    }

    /** {@code \forall T1 x1, ..; C(x1, ..) <==> lambda_funcNN(x1, ..)}: a propriedade {@code C = %..}. */
    String definition(BxmlTranslateContext ctx) {
        String call = GeneralizedQuantifierTranslator.lambdaPointCall(lambda, ctx);
        return "\\forall " + typedParams(ctx, UnaryOperator.identity()) + "; "
                + BxmlExpressionToAcsl.translateBNamedConstant(name) + "(" + String.join(", ", boundNames())
                + ") <==> " + call;
    }
}
