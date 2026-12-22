package com.example.bxml;

import java.util.List;

import org.w3c.dom.Element;

/**
 * Sorte ACSL de uma expressão B (eixo E6b): escalar, booleano, conjunto, relação, lista, par ou
 * registo — decidida num só lugar, pelo tipo B do nó ({@link BType}, lido do seu {@code typref} no
 * próprio documento) sobreposto pelos nomes que o contexto tipa como {@code \list}.
 *
 * <p>Em B uma sequência tem o mesmo tipo de uma relação ({@code POW(INTEGER*T)}); em ACSL ela é uma
 * {@code \list<T>} só quando o tradutor a declarou assim (variável tipada por {@code seq(T)}, ligador
 * local de {@link BxmlTranslateContext#withLocalSequenceTypes}) ou quando um operador de sequência a
 * produz ({@code front}, {@code ^}, {@code [a, b]}, ...). Qualquer outro operador sobre uma sequência
 * dá uma relação (a ponte {@code list_to_function} de {@link BxmlOperandShapes}). Um {@code Id} sem
 * declaração e de tipo {@code POW(INTEGER*T)} fica {@link #undecided()}: é conjunto para a escolha de
 * {@code equals}, mas não relação para a ponte {@code function_to_list}.
 *
 * <p>Uma lambda ({@code %}) fica {@link Kind#UNKNOWN}: a forma (sequência, mapa, termo de relação) é
 * escolhida pelo seu próprio tradutor (eixo E7).
 */
public record ExpressionSort(Kind kind, int listDepth, boolean undecided) {

    public enum Kind { SCALAR, BOOL, SET, RELATION, LIST, TUPLE, RECORD, UNKNOWN }

    static final ExpressionSort SCALAR = new ExpressionSort(Kind.SCALAR, 0, false);
    static final ExpressionSort BOOL = new ExpressionSort(Kind.BOOL, 0, false);
    static final ExpressionSort SET = new ExpressionSort(Kind.SET, 0, false);
    static final ExpressionSort RELATION = new ExpressionSort(Kind.RELATION, 0, false);
    static final ExpressionSort UNDECIDED_RELATION = new ExpressionSort(Kind.RELATION, 0, true);
    static final ExpressionSort TUPLE = new ExpressionSort(Kind.TUPLE, 0, false);
    static final ExpressionSort RECORD = new ExpressionSort(Kind.RECORD, 0, false);
    static final ExpressionSort UNKNOWN = new ExpressionSort(Kind.UNKNOWN, 0, false);

    static ExpressionSort list(int depth) {
        return depth <= 0 ? UNKNOWN : new ExpressionSort(Kind.LIST, depth, false);
    }

    /** Conjunto ou relação em ACSL ({@code Set<…>}, {@code Relation<…>}): igualdade por {@code equals}. */
    public boolean isSetLike() {
        return kind == Kind.SET || kind == Kind.RELATION;
    }

    /** Relação/função em ACSL e não uma {@code \list}: pede {@code function_to_list} numa posição de sequência. */
    public boolean isRelation() {
        return kind == Kind.RELATION && !undecided;
    }

    /** Lista em ACSL ({@code \list<…>}). */
    public boolean isList() {
        return kind == Kind.LIST;
    }

    /** Níveis de {@code \list}: 0 se não é lista. */
    public int sequenceDepth() {
        return kind == Kind.LIST ? listDepth : 0;
    }

    /** Termo não escalar (conjunto, relação, lista, par): já é lógico, sem conversão de valor C. */
    public boolean isNonScalar() {
        return kind == Kind.SET || kind == Kind.RELATION || kind == Kind.LIST || kind == Kind.TUPLE;
    }

    /**
     * Igualdade de {@code left} e {@code right} por {@code equals} (conjuntos/relações, extensional)
     * e não por {@code ==}: os dois lados têm sorte de conjunto.
     */
    public static boolean equalsBySort(Element left, Element right, BxmlTranslateContext ctx) {
        return of(left, ctx).isSetLike() && of(right, ctx).isSetLike();
    }

    /** Sorte da expressão {@code exp} no contexto {@code ctx}. */
    public static ExpressionSort of(Element exp, BxmlTranslateContext ctx) {
        if (exp == null || ctx == null) {
            return UNKNOWN;
        }
        String op = exp.getAttribute("op").trim();
        List<Element> args = BxmlDomUtils.directExpChildren(exp);
        Element first = args.isEmpty() ? null : args.get(0);
        return switch (exp.getLocalName()) {
            case "Id" -> ofId(exp, ctx);
            case "EmptySeq" -> list(1);
            // lambda: termo de relação (mapa) ou \list (forma de sequência), decidido uma vez (E7b)
            case "Quantified_Exp" -> !"%".equals(exp.getAttribute("type").trim()) ? ofNodeType(exp, ctx)
                    : GeneralizedQuantifierTranslator.isMapModelLambda(exp, ctx) ? RELATION : list(1);
            case "Binary_Exp" -> ofBinary(exp, op, args, ctx);
            case "Unary_Exp" -> switch (op) {
                // front/tail/rev/conc viram as funções de \list da biblioteca
                case "front", "tail", "rev" -> list(Math.max(of(first, ctx).sequenceDepth(), 1));
                case "conc" -> list(Math.max(of(first, ctx).sequenceDepth() - 1, 1));
                case "first", "last" -> elementOf(exp, of(first, ctx), ctx);
                default -> ofNodeType(exp, ctx);
            };
            // extensão de sequência [a, b, ...]
            case "Nary_Exp" -> "[".equals(op) ? list(1 + of(first, ctx).sequenceDepth()) : ofNodeType(exp, ctx);
            default -> ofNodeType(exp, ctx);
        };
    }

    private static ExpressionSort ofBinary(Element exp, String op, List<Element> args, BxmlTranslateContext ctx) {
        Element first = args.isEmpty() ? null : args.get(0);
        if ("(".equals(op)) {
            return elementOf(exp, of(first, ctx), ctx);
        }
        // restrict_front/restrict_tail devolvem \list mesmo sobre uma relação (ponte
        // function_to_list); ^ e <- só existem entre sequências em B
        if (BxmlExpressionToAcsl.isSequenceAppendOp(op)
                || BxmlExpressionToAcsl.isSequenceConcatOp(op)
                || BxmlExpressionToAcsl.isSequenceRestrictFrontOp(op)
                || BxmlExpressionToAcsl.isSequenceRestrictTailOp(op)) {
            return list(Math.max(of(first, ctx).sequenceDepth(), 1));
        }
        if (BxmlExpressionToAcsl.isSequencePrependOp(op)) {
            return list(Math.max(args.size() > 1 ? of(args.get(1), ctx).sequenceDepth() : 0, 1));
        }
        return ofNodeType(exp, ctx);
    }

    /**
     * Elemento de {@code container} ({@code s(i)}, {@code first(s)}): o de uma lista de listas ainda
     * é uma lista (railmap: {@code size(v_rmc_testIds(cycle))}); senão a sorte do tipo B do nó.
     */
    private static ExpressionSort elementOf(Element exp, ExpressionSort container, BxmlTranslateContext ctx) {
        if (container.sequenceDepth() >= 2) {
            return list(container.sequenceDepth() - 1);
        }
        return ofNodeType(exp, ctx);
    }

    /**
     * Sorte de um {@code Id}: lista pela declaração do contexto (a máquina, a cadeia e os ligadores
     * locais, depois outra máquina); senão o tipo B do próprio {@code Id}, ou a declaração quando o
     * nó não tem {@code typref}.
     */
    private static ExpressionSort ofId(Element idEl, BxmlTranslateContext ctx) {
        String declared = declaredLogicType(idEl.getAttribute("value"), ctx);
        BType type = BxmlTypeRegistry.hasTypref(idEl) ? ctx.types().typeOf(idEl) : new BType.Unknown("sem typref");
        int depth = listDepthOf(declared);
        // a \list declarada só vale para um nó que pode ser sequência: um ligador homónimo de outro
        // tipo (x : INTEGER sob a variável x : seq(T)) tem a sorte do seu próprio tipo
        if (depth > 0 && (type instanceof BType.Unknown || isSequenceShaped(type))) {
            return list(depth);
        }
        if (!(type instanceof BType.Unknown)) {
            return ofType(type, declared == null);
        }
        return declared == null ? UNKNOWN : ofLogicType(declared);
    }

    /** {@code POW(INTEGER*T)}: o tipo B de uma sequência (e de uma relação de domínio inteiro). */
    private static boolean isSequenceShaped(BType type) {
        return type instanceof BType.Pow p
                && p.element() instanceof BType.Product prod
                && prod.left() instanceof BType.Scalar l
                && l.kind() == BType.ScalarKind.INTEGER;
    }

    /** Sorte pelo tipo B do nó; um operador nunca é uma {@code \list} sem ser de sequência. */
    private static ExpressionSort ofNodeType(Element exp, BxmlTranslateContext ctx) {
        if (!BxmlTypeRegistry.hasTypref(exp)) {
            return UNKNOWN;
        }
        BType type = ctx.types().typeOf(exp);
        return type instanceof BType.Unknown ? UNKNOWN : ofType(type, false);
    }

    /**
     * Sorte do tipo B {@code type}. Com {@code undeclared}, um {@code POW(INTEGER*T)} pode ser uma
     * sequência que nenhuma declaração tipou: fica {@link #undecided()}.
     */
    static ExpressionSort ofType(BType type, boolean undeclared) {
        return switch (type) {
            case BType.Scalar s -> s.kind() == BType.ScalarKind.BOOL ? BOOL : SCALAR;
            case BType.Named n -> SCALAR;
            case BType.Product p -> TUPLE;
            case BType.Struct s -> RECORD;
            case BType.Pow p when p.element() instanceof BType.Product prod -> undeclared
                            && prod.left() instanceof BType.Scalar l
                            && l.kind() == BType.ScalarKind.INTEGER
                    ? UNDECIDED_RELATION
                    : RELATION;
            case BType.Pow p -> SET;
            case BType.Unknown u -> UNKNOWN;
        };
    }

    /**
     * Sorte de um nome declarado no contexto, quando não há o nó BXML (só o nome resolvido, ex.: a
     * moldura de uma variável num ramo). {@link Kind#UNKNOWN} se o nome não está declarado.
     */
    public static ExpressionSort ofName(String name, BxmlTranslateContext ctx) {
        if (name == null || ctx == null) {
            return UNKNOWN;
        }
        String declared = declaredLogicType(name, ctx);
        return declared == null ? UNKNOWN : ofLogicType(declared);
    }

    /** Tipo lógico declarado de {@code name}: a máquina, a cadeia e os ligadores locais; depois outra máquina. */
    private static String declaredLogicType(String name, BxmlTranslateContext ctx) {
        String t = ctx.variableLogicTypes().get(name);
        if (t == null || t.isBlank()) {
            t = ctx.crossMachineVariableLogicTypes().get(name);
        }
        return t == null || t.isBlank() ? null : t;
    }

    /**
     * Sorte de um tipo lógico que o próprio tradutor declarou ({@link AcslTypes#logicType}, as
     * {@code \list} de {@code seq(T)}, os sentinelas de registo) — a leitura inversa de uma só
     * impressora.
     */
    static ExpressionSort ofLogicType(String logicType) {
        if (logicType == null || logicType.isBlank()) {
            return UNKNOWN;
        }
        String t = logicType.replace(" ", "");
        int depth = listDepthOf(t);
        if (depth > 0) return list(depth);
        if (t.startsWith("Set<Tuple<") || t.startsWith("Relation") || t.startsWith("Function")) return RELATION;
        if (t.startsWith("Set<")) return SET;
        if (t.startsWith("Tuple<")) return TUPLE;
        if (t.startsWith("struct")) return RECORD;
        if ("boolean".equals(t)) return BOOL;
        return SCALAR;
    }

    private static int listDepthOf(String logicType) {
        if (logicType == null) return 0;
        String rest = logicType.replace(" ", "");
        int depth = 0;
        while (rest.startsWith("\\list<")) {
            depth++;
            rest = rest.substring("\\list<".length());
        }
        return depth;
    }
}
