package com.example.bxml;

import java.util.Map;
import java.util.function.BinaryOperator;

/**
 * Tipos ACSL de um {@link BType} (eixo E6), num só lugar e pela árvore do tipo:
 * <ul>
 *   <li>{@link #logicType}: o tipo {@code logic} de uma variável ou constante ({@code integer},
 *       {@code boolean}, {@code Set<..>}, {@code Relation<..>}, {@code Tuple<A, B>});</li>
 *   <li>{@link #witness}: o valor testemunha de {@code empty(..)} ({@code INT}, {@code
 *       singleton(..)}, {@code cartesian_product(.., ..)}).</li>
 * </ul>
 * Conjunto diferido ou enumerado é {@code integer}; registo é o sentinela {@code struct} (espelhos
 * por campo). Uma relação que não é das três instanciações genéricas de {@code types.acsl} ({@code
 * Relation<integer,integer>}, {@code <integer,boolean>}, {@code <boolean,integer>}) é registada
 * pelo {@code registrar} como alias próprio da máquina.
 */
public final class AcslTypes {

    private AcslTypes() {}

    /**
     * Tipo {@code logic} de {@code t}; {@code registrar(domínio, codomínio)} devolve o nome do alias
     * de uma relação não genérica.
     */
    public static String logicType(BType t, BinaryOperator<String> registrar) {
        return switch (t) {
            case BType.Scalar s -> scalar(s);
            case BType.Named n -> "integer";
            case BType.Struct s -> "struct";
            case BType.Pow p -> switch (p.element()) {
                case BType.Product pr -> relationType(pr.left(), pr.right(), registrar);
                case BType.Pow inner -> BxmlTypeRegistry.wrapSetType(logicType(inner, registrar));
                default -> "Set<" + part(p.element()) + ">";
            };
            case BType.Product p -> {
                String next = logicType(p.right(), registrar);
                yield "Tuple<" + logicType(p.left(), registrar) + ", " + next + (next.endsWith(">") ? " " : "") + ">";
            }
            case BType.Unknown u -> unsupported(u);
        };
    }

    /**
     * Relação de {@code left} em {@code right}: sempre a instanciação genérica de {@code types.acsl}
     * ({@code type Relation<A,B> = Set<Tuple<A,B> >;}), qualquer que seja o par — {@code
     * Relation<Tuple<integer,integer>,integer>} para uma tabela 2D, {@code
     * Relation<integer,Set<integer> >}, {@code Relation<boolean,boolean>}. Um alias achatado por
     * máquina ({@code Relation_Tuple_integer_integer_integer} num {@code <M>_tuple_types.acsl}) era
     * declarado por CADA máquina que tocava o tipo, e a segunda declaração do mesmo nome era erro de
     * sintaxe no {@code -acsl-import} (common_subsequence: CommonSubsequence e Systeme_, que a
     * importa). A forma genérica é a do rules e é achatada uma só vez pelo {@code LibInstantiator}
     * no {@code merged_code.c}; {@code >} adjacentes saem separados ({@code >>} é um token de shift).
     */
    public static String relationType(BType left, BType right, BinaryOperator<String> registrar) {
        String l = part(left);
        String r = part(right);
        return ("Relation<" + l + "," + r + ">").replaceAll(">(?=>)", "> ");
    }

    /** Tipo de uma parte de relação: {@code Tuple<A,B>} e {@code Set<..>} sem espaço após a vírgula. */
    static String part(BType t) {
        return switch (t) {
            case BType.Scalar s -> scalar(s);
            case BType.Pow p -> BxmlTypeRegistry.wrapSetType(part(p.element()));
            case BType.Product p -> "Tuple<" + part(p.left()) + "," + part(p.right()) + ">";
            // conjunto nomeado; registo dentro de uma relação não tem forma própria
            case BType.Named n -> "integer";
            case BType.Struct s -> "integer";
            case BType.Unknown u -> unsupported(u);
        };
    }

    /**
     * Testemunha de tipo para {@code empty(..)}: {@code INTEGER} é o {@code INT} da biblioteca,
     * {@code BOOL} o {@code BOOL}, um conjunto nomeado o seu nome lógico ({@code renames}), o
     * produto {@code cartesian_product} e o conjunto de conjuntos {@code singleton}.
     */
    public static String witness(BType t, Map<String, String> renames) {
        return switch (t) {
            case BType.Scalar s -> s.kind() == BType.ScalarKind.INTEGER ? "INT" : s.kind().name();
            case BType.Named n -> renames.getOrDefault(n.name(), n.name());
            case BType.Pow p -> "singleton(" + witness(p.element(), renames) + ")";
            case BType.Product p -> "cartesian_product(" + witness(p.left(), renames) + ", "
                    + witness(p.right(), renames) + ")";
            case BType.Struct s -> unsupported(new BType.Unknown("registro como testemunha de empty"));
            case BType.Unknown u -> unsupported(u);
        };
    }

    private static String scalar(BType.Scalar s) {
        return switch (s.kind()) {
            case INTEGER -> "integer";
            case BOOL -> "boolean";
            default -> unsupported(new BType.Unknown("tipo " + s.kind()));
        };
    }

    private static String unsupported(BType.Unknown u) {
        TranslationWarnings.add("AVISO: tipo B sem forma ACSL (" + u.reason() + ").");
        return Unsupported.marker("tipo " + u.reason());
    }
}
