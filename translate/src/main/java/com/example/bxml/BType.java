package com.example.bxml;

import java.util.ArrayList;
import java.util.List;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * Tipo B estruturado (eixo E6), lido uma vez da árvore de {@code <TypeInfos>} e não de um texto
 * achatado: o produto guarda a sua árvore binária ({@code (A*B)*C} e {@code A*(B*C)} são
 * diferentes) e um {@code POW} dentro de um produto ({@code A --> POW(B*C)}) não se perde num
 * {@code split("*")}.
 */
public sealed interface BType {

    /** Tipos máximos predefinidos do B. */
    enum ScalarKind { INTEGER, BOOL, STRING, REAL, FLOAT }

    record Scalar(ScalarKind kind) implements BType {}

    /** Conjunto diferido ou enumerado (no ACSL, modelado por {@code integer}). */
    record Named(String name) implements BType {}

    record Pow(BType element) implements BType {}

    /** Produto binário, na árvore do BXML. */
    record Product(BType left, BType right) implements BType {}

    record Field(String label, BType type) {}

    /** Registo {@code struct(l1 : T1, ...)}; {@code element} é o {@code <Struct>} do BXML. */
    record Struct(List<Field> fields, Element element) implements BType {}

    /** Forma que o tradutor não conhece, com o motivo. */
    record Unknown(String reason) implements BType {}

    BType INTEGER = new Scalar(ScalarKind.INTEGER);
    BType BOOL = new Scalar(ScalarKind.BOOL);

    /** Uma expressão de tipo do BXML ({@code Id}, {@code Unary_Exp POW}, {@code Binary_Exp *}, {@code Struct}). */
    static BType parse(Element e) {
        if (e == null) return new Unknown("sem tipo");
        switch (e.getLocalName()) {
            case "Id" -> {
                return named(e.getAttribute("value").trim());
            }
            case "Struct" -> {
                List<Field> fields = new ArrayList<>();
                for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
                    if (n instanceof Element item && "Record_Item".equals(item.getLocalName())) {
                        fields.add(new Field(item.getAttribute("label"),
                                parse(BxmlDomUtils.firstNonAttrElementChild(item))));
                    }
                }
                return new Struct(List.copyOf(fields), e);
            }
            case "Unary_Exp" -> {
                if ("POW".equals(e.getAttribute("op"))) return new Pow(parse(BxmlDomUtils.firstNonAttrElementChild(e)));
            }
            case "Binary_Exp" -> {
                if ("*".equals(e.getAttribute("op"))) {
                    List<Element> pair = BxmlDomUtils.directExpChildren(e);
                    if (pair.size() == 2) return new Product(parse(pair.get(0)), parse(pair.get(1)));
                }
            }
            default -> { }
        }
        return new Unknown(e.getLocalName() + (e.hasAttribute("op") ? " " + e.getAttribute("op") : ""));
    }

    /** O tipo máximo de nome {@code name}: escalar predefinido ou conjunto nomeado. */
    static BType named(String name) {
        return switch (name) {
            case "INTEGER" -> INTEGER;
            case "BOOL" -> BOOL;
            case "STRING" -> new Scalar(ScalarKind.STRING);
            case "REAL" -> new Scalar(ScalarKind.REAL);
            case "FLOAT" -> new Scalar(ScalarKind.FLOAT);
            default -> new Named(name);
        };
    }

    /**
     * Texto B do tipo, como o {@code <TypeInfos>} se lê ({@code POW(INTEGER*BOOL)}): o produto de
     * topo de um {@code POW} (ou de fora dele) põe entre parênteses o lado esquerdo composto
     * ({@code (A*B)*C}); os produtos internos não levam parênteses. É o formato que os chamadores
     * que comparam texto ainda leem.
     */
    default String raw() {
        return raw(this, true);
    }

    private static String raw(BType t, boolean topLevelProduct) {
        return switch (t) {
            case Scalar s -> s.kind().name();
            case Named n -> n.name();
            case Struct s -> "STRUCT";
            case Pow p -> "POW(" + raw(p.element(), topLevelProduct) + ")";
            case Product p -> {
                String left = raw(p.left(), false);
                if (topLevelProduct && p.left() instanceof Product) left = "(" + left + ")";
                yield left + "*" + raw(p.right(), false);
            }
            case Unknown u -> "UNKNOWN";
        };
    }

    /** Escalar ou conjunto nomeado (um valor atômico no ACSL). */
    default boolean isAtomic() {
        return this instanceof Scalar || this instanceof Named;
    }
}
