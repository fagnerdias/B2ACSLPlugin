package com.example.bxml;

import java.util.Map;
import java.util.Set;

import org.w3c.dom.Element;

/**
 * Forma ACSL de uma expressão B ({@code \list} vs relação/função vs conjunto) e coerção de um
 * operando para a forma que a posição do operador espera — num só lugar.
 *
 * <p>Uma sequência B é, como tipo, o mesmo {@code POW(INTEGER*T)} de uma relação; em ACSL é uma
 * {@code \list<T>}, que nenhuma função relacional da biblioteca aceita. Cada operador relacional
 * aplicado a uma sequência precisa de {@code list_to_function(s)}, e cada operador de sequência
 * aplicado a uma função (vetor 1..n de uma implementação, composição {@code ;}) precisa de
 * {@code function_to_list(f)}. Antes, essa coerção era escrita à mão em seis operadores
 * ({@code =}, {@code :}, {@code /:}, {@code card}, {@code size}, {@code ran}), e todos os outros
 * ({@code ~}, {@code dom}, {@code <|}, {@code ;}, {@code <+}, {@code r[S]}, as setas, ...) saíam
 * com a {@code \list} crua (P25: {@code relation_inverse(dados)} com {@code dados : seq(COR)}).
 * Agora cada operador declara, na tabela {@link #UNARY}/{@link #BINARY}, que forma cada posição
 * espera, e {@link #coerce} aplica a ponte.
 */
public final class BxmlOperandShapes {

    private BxmlOperandShapes() {}

    /** Forma que uma posição de operando espera. */
    public enum Position {
        /** Relação/função ({@code Relation<A,B>}, {@code Set<Tuple<A,B> >}): uma {@code \list} ganha {@code list_to_function}. */
        RELATION,
        /** Sequência ({@code \list<T>}): uma relação/função declarada ganha {@code function_to_list}. */
        LIST,
        /** Sem coerção (escalar, conjunto de elementos, número de iterações, ...). */
        ANY
    }

    private static final Position[] REL = {Position.RELATION};
    private static final Position[] LST = {Position.LIST};

    /**
     * Operadores unários com posição de forma. Os de {@link #LIST_NATIVE_UNARY} ({@code dom},
     * {@code card}, {@code size}, {@code ran}) têm uma tradução própria sobre uma lista, sem coerção.
     */
    private static final Map<String, Position[]> UNARY = Map.ofEntries(
            Map.entry("~", REL),
            Map.entry("closure", REL),
            Map.entry("closure1", REL),
            Map.entry("fnc", REL),
            Map.entry("rel", REL),
            Map.entry("front", LST),
            Map.entry("tail", LST),
            Map.entry("rev", LST),
            // size/first/last de uma relação (vetor 1..n) passam pela lista; sobre uma sequência,
            // size tem a forma direta de LIST_NATIVE_UNARY
            Map.entry("size", LST),
            Map.entry("first", LST),
            Map.entry("last", LST));

    /** Operadores binários com posição de forma, por operando (esquerdo, direito). */
    private static final Map<String, Position[]> BINARY = Map.ofEntries(
            Map.entry(";", new Position[] {Position.RELATION, Position.RELATION}),
            Map.entry("<+", new Position[] {Position.RELATION, Position.RELATION}),
            Map.entry("<|", new Position[] {Position.ANY, Position.RELATION}),
            Map.entry("|>", new Position[] {Position.RELATION, Position.ANY}),
            Map.entry("<<|", new Position[] {Position.ANY, Position.RELATION}),
            Map.entry("|>>", new Position[] {Position.RELATION, Position.ANY}),
            Map.entry("[", new Position[] {Position.RELATION, Position.ANY}),
            Map.entry("><", new Position[] {Position.RELATION, Position.RELATION}),
            Map.entry("||", new Position[] {Position.RELATION, Position.RELATION}),
            Map.entry("iterate", new Position[] {Position.RELATION, Position.ANY}),
            // conjunto de pares: união/interseção/diferença de uma sequência com outro conjunto
            Map.entry("\\/", new Position[] {Position.RELATION, Position.RELATION}),
            Map.entry("/\\", new Position[] {Position.RELATION, Position.RELATION}),
            Map.entry("-s", new Position[] {Position.RELATION, Position.RELATION}),
            Map.entry("/|\\", new Position[] {Position.LIST, Position.ANY}),
            Map.entry("\\|/", new Position[] {Position.LIST, Position.ANY}),
            Map.entry("^", new Position[] {Position.LIST, Position.LIST}),
            Map.entry("<-", new Position[] {Position.LIST, Position.ANY}),
            Map.entry("->", new Position[] {Position.ANY, Position.LIST}));

    /**
     * Tradução direta de um unário sobre uma sequência (sem passar pela relação), como o
     * B2ACSLRules: {@code dom(s)} → {@code interval_set(1, \length(s))}, {@code card(s)} e {@code
     * size(s)} → {@code \length(s)}, {@code ran(s)} → {@code sequence_ran(s)}.
     */
    private static final Map<String, String> LIST_NATIVE_UNARY = Map.of(
            "dom", "interval_set(1, \\length(%s))",
            "card", "\\length(%s)",
            "size", "\\length(%s)",
            "ran", "sequence_ran(%s)");

    /**
     * A tradução direta de {@code op(operand)} quando {@code operand} é uma sequência e {@code op}
     * tem uma ({@link #LIST_NATIVE_UNARY}); {@code null} caso contrário.
     */
    public static String listNativeUnary(String op, Element operand, String translated, BxmlTranslateContext ctx) {
        String form = LIST_NATIVE_UNARY.get(normalizeOp(op));
        return form != null && ExpressionSort.of(operand, ctx).isList() ? form.formatted(translated) : null;
    }

    /** Posição do único operando de um {@code Unary_Exp op}; {@link Position#ANY} se o operador não tem forma. */
    public static Position unaryPosition(String op) {
        Position[] p = UNARY.get(normalizeOp(op));
        return p == null ? Position.ANY : p[0];
    }

    /** Posição do operando {@code index} (0 ou 1) de um {@code Binary_Exp op}. */
    public static Position binaryPosition(String op, int index) {
        Position[] p = BINARY.get(normalizeOp(op));
        return p == null || index < 0 || index >= p.length ? Position.ANY : p[index];
    }

    /**
     * {@code translated} (a tradução de {@code operand}) na forma que {@code position} espera:
     * {@code list_to_function(..)} para uma {@code \list} em posição de relação, {@code
     * function_to_list(..)} para uma relação/função declarada em posição de sequência.
     */
    public static String coerce(Element operand, String translated, Position position, BxmlTranslateContext ctx) {
        if (translated == null || position == null || position == Position.ANY) return translated;
        ExpressionSort sort = ExpressionSort.of(operand, ctx);
        if (position == Position.RELATION && sort.isList()) {
            return "list_to_function(" + translated + ")";
        }
        if (position == Position.LIST && sort.isRelation()) {
            return "function_to_list(" + translated + ")";
        }
        return translated;
    }

    /** {@link #coerce} para uma posição de relação. */
    public static String asRelation(Element operand, String translated, BxmlTranslateContext ctx) {
        return coerce(operand, translated, Position.RELATION, ctx);
    }

    /**
     * Igualdade de uma sequência com uma relação/conjunto de pares ({@code L = R}, {@code L := R}):
     * {@code equals(list_to_function(L), R)}, na ordem do B (o lado sequência é coagido no lugar;
     * quem separa os lados do texto, como o {@code \\old} do lado direito de uma atribuição, conta
     * com o primeiro argumento ser o lado esquerdo). {@code null} quando não é esse o caso (as duas
     * sequências, ou nenhuma, comparam-se como antes).
     */
    public static String listRelationEquality(Element leftEl, Element rightEl, BxmlTranslateContext ctx) {
        if (!isListRelationPair(leftEl, rightEl, ctx) && !isListRelationPair(rightEl, leftEl, ctx)) return null;
        return listRelationEquality(
                leftEl,
                BxmlExpressionToAcsl.translate(leftEl, ctx),
                rightEl,
                BxmlExpressionToAcsl.translate(rightEl, ctx),
                ctx);
    }

    /** Como {@link #listRelationEquality(Element, Element, BxmlTranslateContext)}, com os lados já traduzidos. */
    public static String listRelationEquality(
            Element leftEl, String left, Element rightEl, String right, BxmlTranslateContext ctx) {
        if (!isListRelationPair(leftEl, rightEl, ctx) && !isListRelationPair(rightEl, leftEl, ctx)) return null;
        return "equals(" + asRelation(leftEl, left, ctx) + ", " + asRelation(rightEl, right, ctx) + ")";
    }

    /** {@code list} é uma sequência e {@code other} uma relação ou conjunto (não sequência). */
    private static boolean isListRelationPair(Element list, Element other, BxmlTranslateContext ctx) {
        return ExpressionSort.of(list, ctx).isList() && ExpressionSort.of(other, ctx).isSetLike();
    }

    private static String normalizeOp(String op) {
        if (op == null) return "";
        String o = op.trim();
        return switch (o) {
            case "&lt;+" -> "<+";
            case "&lt;|" -> "<|";
            case "|&gt;" -> "|>";
            case "&lt;&lt;|" -> "<<|";
            case "|&gt;&gt;" -> "|>>";
            case "&gt;&lt;" -> "><";
            case "&lt;-" -> "<-";
            case "-&gt;" -> "->";
            default -> o;
        };
    }
}
