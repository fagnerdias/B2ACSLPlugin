package com.example.bxml;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * Conversão de um valor C (parâmetro de entrada, saída ou local de uma operação) para o termo
 * lógico que um construtor genérico ({@code couple}, {@code singleton}, {@code [| |]}) espera —
 * decidida num só lugar pelo tipo B do nó, não pelo papel do identificador.
 *
 * <p>O tipo C de um parâmetro ({@code int32_t}, o {@code enum} de um conjunto diferido ou
 * enumerado, {@code bool}) nunca é o tipo lógico na instanciação genérica: {@code
 * couple(ii, ff)} com {@code ff} {@code bool} dá {@code Tuple<int32_t, _Bool>}, recusado contra
 * {@code Tuple<integer, boolean>}. Antes a decisão vinha do papel (as saídas BOOL ficavam isentas
 * de {@code (integer)}, as entradas e locais levavam sempre {@code (integer)}), e um parâmetro de
 * entrada BOOL saía {@code (integer)ff}: "invalid implicit conversion from integer to boolean"
 * (P27). Agora:
 *
 * <ul>
 *   <li>BOOL → {@code (x != 0)}, a forma que o próprio Frama-C imprime e a do ghost;
 *   <li>inteiro, enumerado ou conjunto diferido → {@code (integer)x};
 *   <li>não escalar, variável de estado ou constante → texto inalterado.
 * </ul>
 *
 * O papel só decide o texto ({@code x}, {@code *x}, {@code \old(x)}, {@code \at(x, L)}), que chega
 * pronto.
 */
final class CValueToLogic {

    private CValueToLogic() {}

    /** Conversão que um identificador pede num construtor lógico. */
    enum Kind {
        /** C {@code bool} → {@code boolean}: {@code (x != 0)}. */
        BOOL,
        /** C inteiro/{@code enum} → {@code integer}: {@code (integer)x}. */
        INTEGER,
        /** Já é termo lógico (estado, constante, não escalar, corpo de helper). */
        NONE
    }

    /** A conversão que o {@code Id} {@code id} pede, pelo seu tipo B e por ser valor C. */
    static Kind kindOf(Element id, BxmlTranslateContext ctx) {
        if (id == null || ctx == null || !"Id".equals(id.getLocalName())) {
            return Kind.NONE;
        }
        // corpo de helper (compreensão, SIGMA, lambda): o parâmetro já é lógico
        if (ctx.annotationScope().kind() == BxmlAnnotationScope.Kind.HELPER_BODY) {
            return Kind.NONE;
        }
        if (ExpressionSort.of(id, ctx).isNonScalar()) {
            return Kind.NONE;
        }
        if (!isCValue(id)) {
            return Kind.NONE;
        }
        return isBool(id, ctx) ? Kind.BOOL : Kind.INTEGER;
    }

    /**
     * {@code text} (a tradução de {@code id}) convertido para termo lógico segundo {@link #kindOf};
     * sem conversão dupla.
     */
    static String coerce(Element id, String text, BxmlTranslateContext ctx) {
        if (text == null) {
            return null;
        }
        Kind kind = kindOf(id, ctx);
        if (kind == Kind.NONE || isConverted(text)) {
            return text;
        }
        return kind == Kind.BOOL ? "(" + text + " != 0)" : "(integer)" + text;
    }

    /**
     * Um lado de uma igualdade de tipo B {@code BOOL}: o valor C ({@code bool}) vira o termo
     * {@code boolean} {@code (x != 0)}, como em {@link #coerce}; o termo lógico (estado, constante,
     * {@code function_apply}) e o literal ficam como estão. Assim {@code ok := TRUE} sai {@code
     * ((*ok != 0) == \true)} em qualquer posição do contrato, real ou ghost.
     */
    static String boolOperand(Element exp, String text, BxmlTranslateContext ctx) {
        return kindOf(exp, ctx) == Kind.BOOL ? coerce(exp, text, ctx) : text;
    }

    /**
     * Um termo de tipo B {@code BOOL} como predicado (o lado esquerdo de {@code x = bool(P)}): o
     * valor C vira {@code (x != 0)}; o termo lógico {@code boolean}, {@code (t == \true)} — nunca
     * {@code t != 0}, que compara {@code boolean} com inteiro.
     */
    static String asPredicate(Element exp, String text, BxmlTranslateContext ctx) {
        return kindOf(exp, ctx) == Kind.BOOL ? coerce(exp, text, ctx) : "(" + text + " == \\true)";
    }

    /** Expressão de tipo B {@code BOOL} (pelo {@code typref} do nó, no documento dele). */
    static boolean isBool(Element exp, BxmlTranslateContext ctx) {
        return exp != null
                && ctx != null
                && BxmlTypeRegistry.hasTypref(exp)
                && "BOOL".equals(ctx.types().rawTypeOf(exp));
    }

    /**
     * Expressão-conjunto cujos elementos são {@code BOOL} (o codomínio {@code BOOL} de uma seta):
     * pelo tipo B do nó ({@code POW(BOOL)}); sem {@code typref}, o identificador {@code BOOL}.
     */
    static boolean isBoolSet(Element setExp, BxmlTypeRegistry types) {
        if (setExp == null) {
            return false;
        }
        if (types != null && BxmlTypeRegistry.hasTypref(setExp)) {
            return "POW(BOOL)".equals(types.rawTypeOf(setExp));
        }
        return "Id".equals(setExp.getLocalName()) && "BOOL".equals(setExp.getAttribute("value").trim());
    }

    /** Parâmetro de entrada, de saída ou local ({@code VAR_IN}) da operação que contém {@code id}. */
    static boolean isCValue(Element id) {
        return isCOutputParam(id) || isCParameterOrLocal(id);
    }

    /** Parâmetro de saída da operação que contém {@code id}. */
    static boolean isCOutputParam(Element id) {
        String name = id.getAttribute("value");
        for (Node p = id.getParentNode(); p != null && p.getNodeType() == Node.ELEMENT_NODE; p = p.getParentNode()) {
            Element e = (Element) p;
            if ("Operation".equals(e.getLocalName())) {
                return declaresId(BxmlDomUtils.firstChildElement(e, "Output_Parameters"), name);
            }
        }
        return false;
    }

    /** Parâmetro de entrada da operação ou local de um {@code VAR_IN} que contém {@code id}. */
    static boolean isCParameterOrLocal(Element id) {
        String name = id.getAttribute("value");
        for (Node p = id.getParentNode(); p != null && p.getNodeType() == Node.ELEMENT_NODE; p = p.getParentNode()) {
            Element e = (Element) p;
            String ln = e.getLocalName();
            if ("VAR_IN".equals(ln) && declaresId(BxmlDomUtils.firstChildElement(e, "Variables"), name)) {
                return true;
            }
            if ("Operation".equals(ln)) {
                return declaresId(BxmlDomUtils.firstChildElement(e, "Input_Parameters"), name);
            }
        }
        return false;
    }

    private static boolean declaresId(Element block, String name) {
        if (block == null || name == null) return false;
        for (Element e : BxmlDomUtils.directExpChildren(block)) {
            if ("Id".equals(e.getLocalName()) && name.equals(e.getAttribute("value"))) return true;
        }
        return false;
    }

    /** Texto que já passou por uma conversão ({@code (integer)x}, {@code (boolean)x}, {@code (x != 0)}). */
    private static boolean isConverted(String text) {
        String t = text.trim();
        return t.startsWith("(integer)")
                || t.startsWith("(boolean)")
                || (t.endsWith(" != 0)") && closingParenOfFirst(t) == t.length() - 1);
    }

    /** Índice do parêntese que fecha o {@code (} inicial de {@code t}; -1 se {@code t} não começa por {@code (}. */
    private static int closingParenOfFirst(String t) {
        if (!t.startsWith("(")) return -1;
        int depth = 0;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == '(') depth++;
            else if (c == ')' && --depth == 0) return i;
        }
        return -1;
    }
}
