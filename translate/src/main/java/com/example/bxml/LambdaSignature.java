package com.example.bxml;

import java.util.ArrayList;
import java.util.List;

import org.w3c.dom.Element;

/**
 * Assinatura de uma lambda B {@code %(x1,..,xn).(P | E)} pelo seu tipo {@code POW(D*R)} (eixo E7b):
 * o tipo de cada variável ligada ({@link BinderType}, com o predicado de tipagem da guarda) e o do
 * valor {@code R}, nunca um {@code integer} fixo.
 *
 * @param boundTypes tipo ACSL de cada variável ligada, na ordem
 * @param rangeType tipo ACSL de {@code R}; {@code null} quando o corpo é um predicado
 *     ({@code bool(Q)}), que sai como {@code predicate}
 */
record LambdaSignature(List<String> boundTypes, String rangeType) {

    static LambdaSignature of(
            Element lambda, List<Element> boundIds, Element guardPred, Element bodyExp, BxmlTranslateContext ctx) {
        List<String> bound = new ArrayList<>();
        for (Element id : boundIds) {
            bound.add(BinderType.of(id, guardPred, ctx));
        }
        boolean predicate = bodyExp != null && "Boolean_Exp".equals(bodyExp.getLocalName());
        return new LambdaSignature(List.copyOf(bound), predicate ? null : rangeOf(lambda, ctx));
    }

    /**
     * Tipo ACSL da lambda inteira ({@code Relation<D,R>}), do seu {@code typref}: só o termo de
     * relação o pede (traduzir o tipo regista os aliases de tupla que ele usa).
     */
    static String relationTypeOf(Element lambda, BxmlTranslateContext ctx) {
        return BxmlTypeRegistry.hasTypref(lambda)
                ? ctx.types().expandTupleCodomainAlias(ctx.types().variableLogicTypeOf(lambda))
                : unsupported("lambda sem tipo B");
    }

    /** Tipo ACSL de {@code R} em {@code POW(D*R)}, o tipo da lambda {@code lambda}. */
    static String rangeOf(Element lambda, BxmlTranslateContext ctx) {
        if (!BxmlTypeRegistry.hasTypref(lambda)) {
            return unsupported("lambda sem tipo B");
        }
        BType range = rangeBType(lambda, ctx);
        if (range != null) {
            return ctx.types().ofNode(lambda).logicTypeOf(range);
        }
        return unsupported("lambda de tipo " + ctx.types().ofNode(lambda).typeOf(lambda));
    }

    /** {@code R} é um conjunto (de pares ou não): o valor compara-se com {@code equals}. */
    static boolean rangeIsSet(Element lambda, BxmlTranslateContext ctx) {
        return rangeBType(lambda, ctx) instanceof BType.Pow;
    }

    /**
     * O valor do corpo {@code bodyExp} (já traduzido em {@code text}) na forma de {@code R}: um
     * corpo sequência ({@code \list}, ex. outra lambda de intervalo) num {@code R} conjunto de pares
     * sai como a sua relação, como o tipo da lambda diz.
     */
    static String valueOf(Element lambda, Element bodyExp, String text, BxmlTranslateContext ctx) {
        return rangeIsSet(lambda, ctx) ? BxmlOperandShapes.asRelation(bodyExp, text, ctx) : text;
    }

    /** {@code R} é BOOL: a lambda é um predicado (constante lambda, {@link LambdaConstant}). */
    static boolean rangeIsBool(Element lambda, BxmlTypeRegistry types) {
        return rangeBType(lambda, types) instanceof BType.Scalar s && s.kind() == BType.ScalarKind.BOOL;
    }

    private static BType rangeBType(Element lambda, BxmlTranslateContext ctx) {
        return rangeBType(lambda, ctx.types().ofNode(lambda));
    }

    private static BType rangeBType(Element lambda, BxmlTypeRegistry types) {
        if (!BxmlTypeRegistry.hasTypref(lambda)) return null;
        return types.typeOf(lambda) instanceof BType.Pow pow && pow.element() instanceof BType.Product pr
                ? pr.right()
                : null;
    }

    private static String unsupported(String what) {
        TranslationWarnings.add("AVISO: " + what + " sem assinatura ACSL.");
        return Unsupported.marker(what);
    }
}
