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
     * Operadores unários com posição de forma. {@code card}, {@code size} e {@code ran} têm uma
     * tradução própria para listas ({@code \length}, {@code sequence_ran}) em vez de coerção — ver
     * {@code BxmlExpressionToAcsl#translateUnary}.
     */
    private static final Map<String, Position[]> UNARY = Map.ofEntries(
            Map.entry("~", REL),
            Map.entry("dom", REL),
            Map.entry("closure", REL),
            Map.entry("closure1", REL),
            Map.entry("fnc", REL),
            Map.entry("rel", REL),
            Map.entry("front", LST),
            Map.entry("tail", LST),
            Map.entry("rev", LST));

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
        if (position == Position.RELATION && isListValued(operand, ctx)) {
            return "list_to_function(" + translated + ")";
        }
        if (position == Position.LIST && isRelationOrFunctionValued(operand, ctx)) {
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
     * {@code equals(R, list_to_function(L))}. {@code null} quando não é esse o caso (as duas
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
        if (isListRelationPair(leftEl, rightEl, ctx)) {
            return "equals(" + right + ", list_to_function(" + left + "))";
        }
        if (isListRelationPair(rightEl, leftEl, ctx)) {
            return "equals(" + left + ", list_to_function(" + right + "))";
        }
        return null;
    }

    /** {@code list} é uma sequência e {@code other} uma relação ou conjunto (não sequência). */
    private static boolean isListRelationPair(Element list, Element other, BxmlTranslateContext ctx) {
        return isListValued(list, ctx)
                && !isListValued(other, ctx)
                && (isRelationOrFunctionValued(other, ctx) || BxmlExpressionToAcsl.isSetValued(other, ctx));
    }

    /**
     * Expressão cuja sorte em ACSL é lista ({@code \\list<…>}) — para {@code Unary_Exp size} →
     * {@code \\length(expr)} (invariantes, pré/pós-condições, etc.).
     */
    public static boolean isListValued(Element exp, BxmlTranslateContext ctx) {
        if (exp == null || ctx == null) {
            return false;
        }
        String ln = exp.getLocalName();
        return switch (ln) {
            case "Id" -> isListValuedId(exp, ctx);
            case "EmptySeq" -> true;
            case "Binary_Exp" -> {
                String bOp = exp.getAttribute("op");
                // restrict_front/restrict_tail devolvem \list mesmo sobre uma relação (ponte
                // function_to_list); ^ só existe entre sequências em B
                yield BxmlExpressionToAcsl.isSequenceAppendOp(bOp)
                        || BxmlExpressionToAcsl.isSequencePrependOp(bOp)
                        || BxmlExpressionToAcsl.isSequenceConcatOp(bOp)
                        || BxmlExpressionToAcsl.isSequenceRestrictFrontOp(bOp)
                        || BxmlExpressionToAcsl.isSequenceRestrictTailOp(bOp);
            }
            // front/tail/rev/conc viram as funções de \list da biblioteca (caso default de translateUnary)
            case "Unary_Exp" -> Set.of("front", "tail", "rev", "conc").contains(exp.getAttribute("op").trim());
            // extensão de sequência [a, b, ...]
            case "Nary_Exp" -> "[".equals(exp.getAttribute("op").trim());
            default -> false;
        };
    }

    /**
     * Como {@link #isListValued}; mantido como o ponto de entrada da aplicação {@code f(x)}, que o
     * consulta para TODA função. Um {@code Id} só conta pelo tipo lógico conhecido (desta máquina,
     * da cadeia, de outra máquina ou de um ligador local), sem consultar o {@code typref}: a
     * conversão do {@code typref} de uma relação com domínio tupla registra um tipo de tupla para
     * a máquina como efeito colateral.
     */
    static boolean isKnownListValued(Element exp, BxmlTranslateContext ctx) {
        return isListValued(exp, ctx);
    }

    /**
     * Um {@code Id} é lista só pelo tipo lógico conhecido: {@code ctx.variableLogicTypes()} (a
     * máquina, a cadeia de refinamento e os ligadores locais tipados por {@code seq(T)}, ver
     * {@link BxmlTranslateContext#withLocalSequenceTypes}) ou {@code
     * ctx.crossMachineVariableLogicTypes()}. Não há fallback por {@code typref}: uma sequência B
     * tem o tipo bruto de uma relação ({@code POW(INTEGER*T)}), que nunca dá {@code \list}.
     */
    private static boolean isListValuedId(Element idEl, BxmlTranslateContext ctx) {
        String name = idEl.getAttribute("value");
        String t = ctx.variableLogicTypes().get(name);
        if (t == null) {
            // Variável de OUTRA máquina (ex.: "contents" de Fifo, referenciada num invariante de
            // colagem de RobustFifo): variableLogicTypes() só cobre a própria máquina + cadeia de
            // refinamento; sem este fallback, uma \list cross-machine nunca era reconhecida e o "="
            // gerava list_to_function(...) ao contrário, produzindo "incompatible types" no Frama-C.
            t = ctx.crossMachineVariableLogicTypes().get(name);
        }
        return t != null && t.startsWith("\\list");
    }

    /**
     * Valor relação/função parcial em ACSL ({@code Relation_*}, {@code Function_*}) ou restrição de
     * domínio B {@code <|} — para igualdade com {@code \\list} via {@code list_to_function}.
     */
    public static boolean isRelationOrFunctionValued(Element exp, BxmlTranslateContext ctx) {
        if (exp == null || ctx == null) {
            return false;
        }
        String ln = exp.getLocalName();
        return switch (ln) {
            case "Id" -> isRelationOrFunctionValuedId(exp, ctx);
            case "Binary_Exp" -> {
                String bOp = exp.getAttribute("op");
                // ";" (relation_composition) produz uma Relation/Function tal como "<|"
                // (domain_restriction): "(pred ; p_trame) /|\ n" precisa de function_to_list(...)
                // antes de restrict_front (esse só aceita \list<A>).
                yield BxmlExpressionToAcsl.isDomainRestrictionOp(bOp)
                        || ";".equals(bOp == null ? "" : bOp.trim())
                        || BxmlExpressionToAcsl.isParallelProductOp(bOp);
            }
            default -> false;
        };
    }

    private static boolean isRelationLikeVariableType(String t) {
        if (t == null || t.isBlank()) {
            return false;
        }
        return t.startsWith("Relation_") || t.startsWith("Function_");
    }

    /**
     * Como {@link #isRelationLikeVariableType}, aceitando também os tipos genéricos de hoje
     * ({@code Relation<A,B>}, {@code Function<A,B>}, {@code Set<Tuple<A,B> >}). Só para o tipo
     * DECLARADO da variável: sem isto, "sq : (1..3) --> 0..255" não era vista como relação e
     * "sq := [1, 2, 3]" saía "sq == [| 1, 2, 3 |]" (tipos incompatíveis). O tipo inferido pelo
     * typref não pode usá-lo: uma sequência B tem typref POW(INTEGER*INTEGER), que dá Relation<…>
     * (ex. o \\let aseq de RobustFifo, uma \\list).
     */
    private static boolean isRelationLikeDeclaredType(String t) {
        if (t == null || t.isBlank()) {
            return false;
        }
        String s = t.trim();
        return isRelationLikeVariableType(s)
                || s.startsWith("Relation<") || s.startsWith("Function<")
                || s.replace(" ", "").startsWith("Set<Tuple<");
    }

    private static boolean isRelationOrFunctionValuedId(Element idEl, BxmlTranslateContext ctx) {
        String name = idEl.getAttribute("value");
        String t = ctx.variableLogicTypes().get(name);
        if (t == null) {
            // Variável de OUTRA máquina — ver comentário análogo em isListValuedId.
            t = ctx.crossMachineVariableLogicTypes().get(name);
        }
        // t != null é uma resposta AUTORITATIVA — sem isto, uma variável \list<...> conhecida
        // (ex.: "queue : seq(ELEM)") caía no fallback por typref, que via o tipo B cru
        // POW(INTEGER*INTEGER) (a codificação de "seq" em B) e classificava erradamente "queue"
        // como relação — acionando o wrap list_to_function(...) errado em "queue == queue <- ee".
        if (t != null) {
            return isRelationLikeDeclaredType(t);
        }
        if (!BxmlTypeRegistry.hasTypref(idEl)) {
            return false;
        }
        return isRelationLikeVariableType(ctx.types().variableLogicTypeOf(idEl));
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
