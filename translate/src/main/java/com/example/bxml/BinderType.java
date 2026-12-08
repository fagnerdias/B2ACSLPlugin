package com.example.bxml;

import java.util.List;

import org.w3c.dom.Element;

/**
 * Tipo ACSL de um ligador (eixo E6c): a variável de um {@code \forall}/{@code \exists}, de um
 * {@code ANY}, de um {@code LET}, de uma lambda, de uma compreensão ou de um SIGMA/PI — uma só
 * regra para todos.
 *
 * <ol>
 *   <li>{@code x : seq(T)} no predicado que tipa o ligador → {@code \list<T>} (a sorte que o corpo
 *       dá ao nome, ver {@link BxmlTranslateContext#withLocalSequenceTypes});
 *   <li>senão o tipo B do próprio {@code Id} ({@link BType}, no documento dele) pela impressora
 *       única ({@link AcslTypes#logicType}): {@code BOOL} → {@code boolean}, conjunto → {@code
 *       Set<..>}, relação → {@code Relation<..>} (um alias achatado volta à forma genérica, a única
 *       que serve de ligador num axioma e no universo ghost isolado);
 *   <li>um tipo que não serve de ligador (registro, tipo sem forma ACSL) → {@link Unsupported}, com
 *       AVISO — nunca {@code integer}.
 * </ol>
 *
 * <p>Antes eram cinco regras: {@code valueLogicTypeOf} (todo tipo não escalar virava {@code
 * integer}), {@code quantifiedBinderType} (BOOL do ∀/∃ virava {@code integer}), {@code
 * acslQuantifierLogicTypeForAnyVariable} (a seta {@code v : A --> B} lida pela sintaxe, com as duas
 * pontas viradas {@code INTEGER}) e o renome {@code Relation} → {@code Function}.
 */
final class BinderType {

    private BinderType() {}

    /**
     * Tipo do ligador {@code id}; {@code typingPred} é o predicado que o tipa (guarda do ANY, da
     * lambda, da compreensão; corpo do ∀/∃), ou {@code null}.
     */
    static String of(Element id, Element typingPred, BxmlTranslateContext ctx) {
        if (id == null || ctx == null) {
            return unsupported("ligador sem Id");
        }
        String name = id.getAttribute("value").trim();
        if (typingPred != null) {
            String sequence = BxmlMachineVariables.sequenceTypedNames(typingPred, List.of(name), ctx.types()).get(name);
            if (sequence != null) {
                return sequence;
            }
        }
        return of(id, ctx.types());
    }

    /** Tipo do ligador {@code id} só pelo seu tipo B (sem predicado que o tipe como sequência). */
    static String of(Element id, BxmlTypeRegistry types) {
        String name = id.getAttribute("value").trim();
        if (!BxmlTypeRegistry.hasTypref(id)) {
            return unsupported("ligador " + name + " sem tipo B");
        }
        BType type = types.typeOf(id);
        if (type instanceof BType.Struct) {
            return unsupported("ligador " + name + " de tipo registro");
        }
        String t = types.expandTupleCodomainAlias(types.variableLogicTypeOf(id));
        if (Unsupported.in(t)) {
            return t;
        }
        if (!BxmlComprehensionRegistry.isBinderSafeType(t)) {
            return unsupported("ligador " + name + " de tipo " + t);
        }
        return t;
    }

    private static String unsupported(String what) {
        TranslationWarnings.add("AVISO: " + what + " sem tipo ACSL de ligador.");
        return Unsupported.marker(what);
    }
}
