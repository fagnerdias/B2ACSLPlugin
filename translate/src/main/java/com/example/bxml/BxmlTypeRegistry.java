package com.example.bxml;

import java.util.HashMap;
import java.util.Map;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Constrói o mapa {@code typref} → descrição de tipo a partir de {@code <TypeInfos>} (BXML 1.0).
 *
 * @see <a href="https://www.atelierb.eu/wp-content/uploads/2023/10/bxml-1.0.html">BXML 1.0</a>
 */
public final class BxmlTypeRegistry {

    private final Map<Integer, String> idToDisplay = new HashMap<>();

    /** O tipo de cada {@code typref}, pela árvore de {@code <TypeInfos>} (ver {@link BType}). */
    private final Map<Integer, BType> idToType = new HashMap<>();

    /** Ver {@link #structTypeElement(int)}. */
    private final Map<Integer, Element> structTypeElements = new HashMap<>();

    /**
     * Âmbito da chamada a {@code AcslGenerator#generateAcsl} em curso (registos por documento e
     * sentinelas de struct), capturado no momento da construção (ver {@link
     * AcslGenerationScope#bindForCurrentCall}).
     */
    private final AcslGenerationScope scope;

    /**
     * Documento BXML (um por ficheiro) cujo {@code <TypeInfos>} preencheu este registo. Os ids de
     * {@code typref} só valem dentro do ficheiro que os declara: o mesmo id é outro tipo noutro
     * ficheiro (P25: id 9 = {@code COR} em Histograma_i, {@code POW(POW(COR*INT))} em Histograma).
     * Ver {@link #ofNode}.
     */
    private Document ownerDocument;

    private BxmlTypeRegistry(AcslGenerationScope scope) {
        this.scope = scope;
    }

    public static BxmlTypeRegistry fromMachine(Element machineEl) {
        return fromMachine(machineEl, AcslGenerationScope.current());
    }

    private static BxmlTypeRegistry fromMachine(Element machineEl, AcslGenerationScope scope) {
        BxmlTypeRegistry r = new BxmlTypeRegistry(scope);
        r.ownerDocument = machineEl.getOwnerDocument();
        NodeList typeInfos = machineEl.getElementsByTagNameNS("*", "TypeInfos");
        if (typeInfos.getLength() == 0) return r;
        Element ti = (Element) typeInfos.item(0);
        NodeList types = ti.getElementsByTagNameNS("*", "Type");
        for (int i = 0; i < types.getLength(); i++) {
            Element t = (Element) types.item(i);
            String idStr = t.getAttribute("id");
            if (idStr.isBlank()) continue;
            int id = Integer.parseInt(idStr.trim());
            Element bareStruct = BxmlDomUtils.firstNonAttrElementChild(t);
            BType type = BType.parse(bareStruct);
            r.idToType.put(id, type);
            r.idToDisplay.put(id, type.raw());
            if (bareStruct != null && "Struct".equals(bareStruct.getLocalName())) {
                r.structTypeElements.put(id, bareStruct);
            }
        }
        return r;
    }

    /**
     * Registo de tipos do ficheiro BXML dono de {@code node}: este próprio registo quando o nó é do
     * mesmo documento, senão o do documento do nó (um por documento e por chamada de {@code
     * AcslGenerator#generateAcsl}, ver {@link AcslGenerationScope#registryForDocument}).
     * Um nó da implementação traduzido com o contexto da abstração (laços das operações e da
     * INITIALISATION, LOCAL_OPERATIONS, cadeia de refinamento) tem assim o tipo do seu próprio
     * ficheiro, nunca o de um id homónimo de outro. Documento sem {@code <TypeInfos>} (ou nó
     * avulso) fica com este registo.
     */
    public BxmlTypeRegistry ofNode(Node node) {
        if (node == null) return this;
        Document d = node.getNodeType() == Node.DOCUMENT_NODE ? (Document) node : node.getOwnerDocument();
        if (d == null || d == ownerDocument || d.getDocumentElement() == null) return this;
        BxmlTypeRegistry r = scope.registryForDocument(
                d, doc -> fromMachine(doc.getDocumentElement(), scope));
        return r.idToDisplay.isEmpty() ? this : r;
    }

    /** Atributo {@code typref} de {@code node}, ou {@code -1} se ausente/inválido. */
    public static int typrefOf(Element node) {
        if (node == null) return -1;
        String tr = node.getAttribute("typref");
        if (tr == null || tr.isBlank()) return -1;
        try {
            return Integer.parseInt(tr.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** {@code true} se {@code node} tem um {@code typref} legível. */
    public static boolean hasTypref(Element node) {
        return typrefOf(node) >= 0;
    }

    /** Tipo B do {@code typref} de {@code node}, resolvido no ficheiro do nó; {@link BType.Unknown} sem typref. */
    public BType typeOf(Element node) {
        int t = typrefOf(node);
        if (t < 0) return new BType.Unknown("no typref");
        BType type = ofNode(node).idToType.get(t);
        return type == null ? new BType.Unknown("typref " + t + " without TypeInfos") : type;
    }

    /** Tipo B cru do {@code typref} de {@code node}, resolvido no ficheiro do nó; {@code "UNKNOWN"} sem typref. */
    public String rawTypeOf(Element node) {
        int t = typrefOf(node);
        return t < 0 ? "UNKNOWN" : ofNode(node).getRawType(t);
    }

    /** {@link #acslVariableLogicTypeFromTypref} do {@code typref} de {@code node}, no ficheiro do nó. */
    public String variableLogicTypeOf(Element node) {
        int t = typrefOf(node);
        return t < 0
                ? AcslTypes.logicType(new BType.Unknown("node without typref"))
                : ofNode(node).acslVariableLogicTypeFromTypref(t);
    }

    /** {@link #structTypeElement} do {@code typref} de {@code node}, no ficheiro do nó. */
    public Element structTypeOf(Element node) {
        int t = typrefOf(node);
        return t < 0 ? null : ofNode(node).structTypeElement(t);
    }

    /** {@link #elementTypeNameForSetTypref} do {@code typref} de {@code node}, no ficheiro do nó; {@code null} sem typref. */
    public String setElementTypeNameOf(Element node) {
        int t = typrefOf(node);
        return t < 0 ? null : ofNode(node).elementTypeNameForSetTypref(t);
    }

    /**
     * Sentinela {@code "struct:<n>"} de uma variável tipada por registo (ver {@link
     * BxmlMachineVariables#inferVariableLogicTypes}): guarda o elemento {@code <Struct>} do
     * ficheiro do nó, para ser lido por {@link #structOfSentinel} com qualquer contexto.
     */
    public String structSentinelOf(Element node) {
        Element st = structTypeOf(node);
        return st == null ? "struct" : scope.structSentinel(st);
    }

    /** Elemento {@code <Struct>} de um sentinela de {@link #structSentinelOf}; {@code null} se desconhecido. */
    public Element structOfSentinel(String sentinel) {
        return scope.structOfSentinel(sentinel);
    }

    /**
     * Elemento {@code <Struct>} (campos {@code Record_Item}) do tipo B registo puro (não
     * {@code POW(struct(...))}) de {@code typref} — usado para gerar os espelhos {@code logic}
     * por-campo de uma variável tipada por registo ({@code rv : struct(fld1: 0..9, fld2: BOOL)}),
     * já que ACSL não suporta literais de struct agregados (confirmado empiricamente: "unsupported
     * aggregated field construct"). {@code null} se {@code typref} não for um tipo registo.
     */
    Element structTypeElement(int typref) {
        return structTypeElements.get(typref);
    }

    /**
     * Tipo ACSL {@code logic} (ex. {@code integer}, {@code boolean}) de um campo de registo B, a
     * partir do elemento de tipo do próprio {@code Record_Item} (ex. {@code <Id value='INTEGER'/>},
     * {@code <Binary_Exp op='..'>}), reaproveitando a mesma conversão usada para variáveis escalares.
     */
    public String fieldTypeToAcslLogicType(Element fieldTypeEl) {
        return AcslTypes.logicType(BType.parse(fieldTypeEl));
    }

    /**
     * Elemento de tipo de um conjunto vazio / expressão, ex.: {@code POW(INTEGER)} → usado para {@code empty(...)}.
     */
    String elementTypeNameForSetTypref(int typref) {
        String full = idToDisplay.getOrDefault(typref, "UNKNOWN");
        // POW(T) → T
        if (full.startsWith("POW(") && full.endsWith(")")) {
            String inner = full.substring(4, full.length() - 1).trim();
            // testemunha de tipo de empty(...): o mesmo conjunto da lib que o B2ACSLRules usa
            if ("INTEGER".equals(inner)) return "INT";
            return inner;
        }
        return full;
    }

    String getRawType(int typref) {
        return idToDisplay.getOrDefault(typref, "UNKNOWN");
    }

    /**
     * Tipo ACSL para declarações {@code logic} de variáveis B (a partir de {@code typref} em
     * {@code Abstract_Variables} / {@code Concrete_Variables}).
     *
     * <p>Pela árvore do tipo ({@link AcslTypes#logicType}): {@code POW(INTEGER)} → {@code
     * Set<integer>}; {@code POW(INTEGER*INTEGER)} → {@code Relation<integer,integer>}; {@code
     * INTEGER} → {@code integer}.
     */
    String acslVariableLogicTypeFromTypref(int typref) {
        if (typref < 0) return "integer";
        BType type = idToType.get(typref);
        return AcslTypes.logicType(type == null ? new BType.Unknown("typref " + typref + " without TypeInfos") : type);
    }

    /** Tipo lógico ACSL de {@code t} ({@link AcslTypes#logicType}). */
    public String logicTypeOf(BType t) {
        return AcslTypes.logicType(t);
    }

    /** Relação de {@code left} em {@code right} ({@link AcslTypes#relationType}). */
    public String relationType(BType left, BType right) {
        return AcslTypes.relationType(left, right);
    }

    /**
     * {@code Set<inner>}, com espaço antes do {@code >} de fecho quando {@code inner} já termina em
     * {@code >} (ex.: {@code Set<Set<integer>>} → {@code Set<Set<integer> >}) — sem o espaço, o
     * lexer ACSL do Frama-C lê {@code >>} como um único token e aborta o parse com
     * {@code [Syntax error] >>.} (mesmo motivo pelo qual {@code types.acsl} já escreve
     * {@code Set< Set<A> >} à mão).
     */
    public static String wrapSetType(String inner) {
        String i = inner == null ? "" : inner;
        return i.endsWith(">") ? "Set<" + i + " >" : "Set<" + i + ">";
    }

    /**
     * Tipo de elemento ACSL para {@code Set<...>}/{@code \forall}. Alinhado a {@link
     * AcslTypes#logicType}: conjuntos B diferidos/enumerados (ex.: {@code ISLAND}, {@code
     * BOOK}) nunca ganham um tipo ACSL próprio declarado neste codebase — são sempre modelados como
     * {@code Set<integer>} (ver {@code axiomatic <Machine>_sets}), por isso o default tem de cair em
     * {@code "integer"}, não {@code bName.toLowerCase()} (que produzia um tipo nunca declarado, ex.
     * {@code Set<island>}, rejeitado como "unexpected token"/"unbound" pelo Frama-C).
     */
    public String acslElementTypeName(String bName) {
        if (bName == null || bName.isBlank()) return "integer";
        return switch (bName) {
            case "INTEGER", "INT", "NAT" -> "integer";
            case "BOOL" -> "boolean";
            default -> "integer";
        };
    }
}
