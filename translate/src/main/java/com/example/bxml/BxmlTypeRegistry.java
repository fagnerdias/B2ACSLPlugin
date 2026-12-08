package com.example.bxml;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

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

    /**
     * Nome achatado (ver {@link #flattenGenericTypeExprToIdentifier}) para uma relação de domínio
     * escalar e codomínio tupla de N&gt;=2 elementos, qualquer mistura de inteiro/booleano,
     * aninhada à esquerda: grupo 1 = domínio, grupo 2 = os {@code "_Tuple"} (contagem = N-1), grupo
     * 3 = os N tipos-folha em ordem. {@code Tuple} maiúsculo garante que nunca colide com o padrão
     * legado {@code Relation_X_Y} (só aceita segmentos minúsculos). Partilhado por
     * {@link DummyGhostAxiomaticBuilder} (mesmo pacote) e {@code
     * com.example.SpecificationAxiomaticInstantiator} (pacote diferente — referência pública) para
     * reconhecer o mesmo nome na direção inversa (nome → par de tipos).
     */
    public static final Pattern TUPLE_CODOMAIN_RELATION_NAME = Pattern.compile(
            "^(?:Relation|Function)_(integer|boolean)((?:_Tuple)+)((?:_(?:integer|boolean))+)$");

    /**
     * Espelho de {@link #TUPLE_CODOMAIN_RELATION_NAME} para o caso oposto: domínio composto (tupla
     * de N&gt;=2 elementos, qualquer mistura de inteiro/booleano) + codomínio escalar — ex. {@code
     * "Relation_Tuple_integer_integer_boolean"} para a matriz característica {@code PLAYER*ISLAND
     * --> BOOL}. Grupo 1 = os {@code "Tuple_"} (contagem = N-1), grupo 2 = os N tipos-folha do
     * domínio em ordem (cada um com {@code "_"} à direita), grupo 3 = o tipo escalar do codomínio.
     * {@code Tuple} logo após {@code Relation_}/{@code Function_} (sem nenhum escalar antes) é o que
     * distingue este caso do de {@link #TUPLE_CODOMAIN_RELATION_NAME} (que exige um escalar
     * IMEDIATAMENTE após o prefixo) — mutuamente exclusivos por construção, nunca ambos batem na
     * mesma string. Ver {@link AcslTypes#relationType}.
     */
    public static final Pattern TUPLE_DOMAIN_RELATION_NAME = Pattern.compile(
            "^(?:Relation|Function)_((?:Tuple_)+)((?:(?:integer|boolean)_)+)(integer|boolean)$");

    /**
     * Como {@link #TUPLE_DOMAIN_RELATION_NAME}, mas para o codomínio NÃO escalar {@code POW(X)} (ex.
     * {@code "Relation_Tuple_integer_integer_Set_integer"} para {@code (INTEGER*NATURAL) -->
     * POW(INTEGER)}, como {@code C_contrainteDeplacementReel} em railmap): domínio composto (tupla
     * de N&gt;=2 elementos) + codomínio {@code Set<escalar>}. Grupo 1 = os {@code "Tuple_"} do
     * domínio, grupo 2 = os N tipos-folha do domínio (cada um com {@code "_"} à direita), grupo 3 =
     * o tipo-elemento do {@code Set} do codomínio. {@code TUPLE_DOMAIN_RELATION_NAME} NUNCA bate
     * nesta string (o seu grupo final tem de ser um escalar bare, nunca {@code Set_<escalar>}), por
     * isso ambos os padrões continuam mutuamente exclusivos por construção.
     */
    public static final Pattern TUPLE_DOMAIN_SET_CODOMAIN_RELATION_NAME = Pattern.compile(
            "^(?:Relation|Function)_((?:Tuple_)+)((?:(?:integer|boolean)_)+)Set_(integer|boolean)$");

    private final Map<Integer, String> idToDisplay = new HashMap<>();

    /** O tipo de cada {@code typref}, pela árvore de {@code <TypeInfos>} (ver {@link BType}). */
    private final Map<Integer, BType> idToType = new HashMap<>();

    /** Ver {@link #structTypeElement(int)}. */
    private final Map<Integer, Element> structTypeElements = new HashMap<>();

    /**
     * Registo de tipos de codomínio/domínio-tupla descobertos ao resolver tipos desta instância
     * (ver {@link #powCartesianProductToAcslRelationType}) — captura, no momento da construção, a
     * instância vinculada por {@link TupleCodomainTypeRegistry#bindForCurrentCall} para a chamada
     * a {@code AcslGenerator#generateAcsl} em curso.
     */
    private final TupleCodomainTypeRegistry tupleCodomainTypes;

    /**
     * Documento BXML (um por ficheiro) cujo {@code <TypeInfos>} preencheu este registo. Os ids de
     * {@code typref} só valem dentro do ficheiro que os declara: o mesmo id é outro tipo noutro
     * ficheiro (P25: id 9 = {@code COR} em Histograma_i, {@code POW(POW(COR*INT))} em Histograma).
     * Ver {@link #ofNode}.
     */
    private Document ownerDocument;

    private BxmlTypeRegistry(TupleCodomainTypeRegistry tupleCodomainTypes) {
        this.tupleCodomainTypes = tupleCodomainTypes;
    }

    public static BxmlTypeRegistry fromMachine(Element machineEl) {
        return fromMachine(machineEl, TupleCodomainTypeRegistry.current());
    }

    private static BxmlTypeRegistry fromMachine(Element machineEl, TupleCodomainTypeRegistry tuples) {
        BxmlTypeRegistry r = new BxmlTypeRegistry(tuples);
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
     * AcslGenerator#generateAcsl}, ver {@link TupleCodomainTypeRegistry#registryForDocument}).
     * Um nó da implementação traduzido com o contexto da abstração (laços das operações e da
     * INITIALISATION, LOCAL_OPERATIONS, cadeia de refinamento) tem assim o tipo do seu próprio
     * ficheiro, nunca o de um id homónimo de outro. Documento sem {@code <TypeInfos>} (ou nó
     * avulso) fica com este registo.
     */
    public BxmlTypeRegistry ofNode(Node node) {
        if (node == null) return this;
        Document d = node.getNodeType() == Node.DOCUMENT_NODE ? (Document) node : node.getOwnerDocument();
        if (d == null || d == ownerDocument || d.getDocumentElement() == null) return this;
        BxmlTypeRegistry r = tupleCodomainTypes.registryForDocument(
                d, doc -> fromMachine(doc.getDocumentElement(), tupleCodomainTypes));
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
        if (t < 0) return new BType.Unknown("sem typref");
        BType type = ofNode(node).idToType.get(t);
        return type == null ? new BType.Unknown("typref " + t + " sem TypeInfos") : type;
    }

    /** Tipo B cru do {@code typref} de {@code node}, resolvido no ficheiro do nó; {@code "UNKNOWN"} sem typref. */
    public String rawTypeOf(Element node) {
        int t = typrefOf(node);
        return t < 0 ? "UNKNOWN" : ofNode(node).getRawType(t);
    }

    /** {@link #acslVariableLogicTypeFromTypref} do {@code typref} de {@code node}, no ficheiro do nó. */
    public String variableLogicTypeOf(Element node) {
        int t = typrefOf(node);
        return t < 0 ? "integer" : ofNode(node).acslVariableLogicTypeFromTypref(t);
    }

    /** {@link #acslLogicTypeForValueTypref} do {@code typref} de {@code node}, no ficheiro do nó. */
    public String valueLogicTypeOf(Element node) {
        int t = typrefOf(node);
        return t < 0 ? "integer" : ofNode(node).acslLogicTypeForValueTypref(t);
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
        return st == null ? "struct" : tupleCodomainTypes.structSentinel(st);
    }

    /** Elemento {@code <Struct>} de um sentinela de {@link #structSentinelOf}; {@code null} se desconhecido. */
    public Element structOfSentinel(String sentinel) {
        return tupleCodomainTypes.structOfSentinel(sentinel);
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
        return AcslTypes.logicType(BType.parse(fieldTypeEl), this::registerCartesianRelationType);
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
        return AcslTypes.logicType(type == null ? new BType.Unknown("typref " + typref + " sem TypeInfos") : type,
                this::registerCartesianRelationType);
    }

    /** Relação de {@code left} em {@code right} ({@link AcslTypes#relationType}), com os aliases desta máquina. */
    public String relationType(BType left, BType right) {
        return AcslTypes.relationType(left, right, this::registerCartesianRelationType);
    }

    /**
     * Forma genérica ({@code Set<Tuple<...> >}, com {@code > >} separados) de um nome achatado
     * registado por esta máquina ({@code Relation_integer_Set_integer}), ou {@code type} inalterado.
     * Um nome achatado não serve de binder num {@code \forall} de axioma nem é reconhecido pelo
     * universo ghost isolado; a forma genérica serve aos dois (o ghost troca Set/Tuple por DSet/DTuple).
     */
    public String expandTupleCodomainAlias(String type) {
        if (type == null) return null;
        String def = tupleCodomainTypes.definitionOf(type);
        return def == null ? type : BxmlComprehensionRegistry.normalizeTypeSpacing(def);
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
     * Regista {@code domainType}/{@code codomainType} (já resolvidos para ACSL, ex. {@code
     * Tuple<integer,integer>}/{@code boolean}) como um par {@code Relation_X}/{@code Function_X} em
     * {@link TupleCodomainTypeRegistry}, devolvendo o nome achatado de {@code Relation_X}, para
     * qualquer relação que não seja uma das instanciações genéricas de {@code types.acsl} ({@link
     * AcslTypes#relationType}).
     *
     * <p>Visibilidade de pacote: também usado por {@link
     * BxmlMachineVariables#sequenceDomainRelationTypeIfAny} para registar o tipo {@code Relation<...>}
     * de uma constante {@code V : (seq(D) --> R)} cujo domínio já foi resolvido à parte (via {@link
     * BxmlMachineVariables#acslListTypeForSequenceUnary}, não pelo caminho normal de {@code
     * powCartesianProductToAcslRelationType} — esse não sabe reconhecer domínio-sequência dentro do
     * POW aninhado do typref cru B). Confirmado empiricamente (teste isolado com frama-c
     * -acsl-import) que {@code \list<A>} aninhado dentro de {@code Tuple<...>} PARSEIA bem desde que
     * o alias fique num ficheiro alcançado via {@code include} (nunca inline no ficheiro de topo) —
     * exatamente o que este método já faz.
     */
    String registerCartesianRelationType(String domainType, String codomainType) {
        String genericTypeExpr = "Relation<" + domainType + ", " + codomainType + ">";
        String flatName = flattenGenericTypeExprToIdentifier(genericTypeExpr);
        String definition =
                spaceOutAdjacentClosingAngleBrackets(
                        "Set<Tuple<" + domainType + ", " + codomainType + "> >");
        tupleCodomainTypes.register(flatName, definition);
        TupleCodomainTypeRegistry.registerPair(flatName, domainType, codomainType);
        // Function_X declarado com a MESMA definição concreta (Set<Tuple<...>>), não como
        // "= Relation_X" (sinónimo cruzado): confirmado empiricamente que o Frama-C reordena
        // declarações "type A = B;"/"type B = ...;" de forma NÃO DETERMINÍSTICA entre execuções do
        // MESMO binário com o MESMO input (mesmo dentro de um único axiomatic block, mesmo com
        // Relation_X sempre escrito antes de Function_X no ficheiro-fonte) — quando Function_X
        // acaba impresso/processado antes de Relation_X estar resolvido, function_apply(<variável
        // Relation_X>, ...) falha com "no such predicate or logic function" apesar da sobrecarga
        // declarada usar Function_X (que É sinónimo de Relation_X). Duas declarações
        // INDEPENDENTES, cada uma expandindo diretamente para Set<Tuple<...>> sem referenciar a
        // outra, não têm essa dependência de ordem — nenhuma precisa que a outra já esteja
        // resolvida.
        String functionFlatName = "Function_" + flatName.substring("Relation_".length());
        tupleCodomainTypes.register(functionFlatName, definition);
        TupleCodomainTypeRegistry.registerPair(functionFlatName, domainType, codomainType);
        return flatName;
    }

    /**
     * Insere um espaço entre {@code ">"} adjacentes (ex.: {@code "integer>>"} →
     * {@code "integer> >"}) — o lexer do Frama-C tokeniza {@code ">>"} como um único operador
     * (shift), não como dois fechos de genérico consecutivos, o mesmo problema clássico de C++
     * antes de C++11. {@code types.acsl} já evita isto manualmente (ex.: {@code "Set<Tuple<A,B>
     * >"}), mas o aninhamento à esquerda de N&gt;=3 tipos-tupla PRODUZ ">>" adjacentes onde o
     * fecho do {@code Tuple} interno encontra o fecho do {@code Set} externo — usa lookahead
     * (não consome o {@code ">"} seguinte) para lidar corretamente com 3+ fechos consecutivos
     * numa só passagem.
     */
    private static String spaceOutAdjacentClosingAngleBrackets(String typeExpr) {
        return typeExpr.replaceAll(">(?=>)", "> ");
    }

    /**
     * Achata uma expressão de tipo genérico concreto (ex.: {@code "Relation<integer,
     * Tuple<Tuple<integer,integer>,integer>>"}) para um identificador ACSL válido (ex.: {@code
     * "Relation_integer_Tuple_Tuple_integer_integer_integer"}). Tem de replicar byte-a-byte o
     * algoritmo de {@code SpecificationAxiomaticInstantiator#typeToIdentifier} (achata {@code <},
     * {@code >}, vírgula e espaço para {@code "_"}, colapsa repetições, remove {@code "_"} final) —
     * a monomorphização (fase separada, sobre {@code merged_code.c}) usa aquele algoritmo para
     * nomear o MESMO par de tipos de forma independente; um nome que não bata dá "no such type" no
     * Frama-C mesmo com {@code -acsl-import} já tendo aceitado a declaração original.
     */
    static String flattenGenericTypeExprToIdentifier(String genericTypeExpr) {
        String s = genericTypeExpr;
        s = s.replaceAll("[<>]", "_");
        s = s.replaceAll("[^A-Za-z0-9_]", "_");
        s = s.replaceAll("_+", "_");
        s = s.replaceAll("_$", "");
        return s;
    }

    /** Tipo em lógica ACSL para valores (ex.: {@code \forall integer x}). */
    String acslLogicTypeForValueTypref(int typref) {
        if (typref < 0) return "integer";
        return acslElementTypeName(getRawType(typref));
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
