package com.example.bxml;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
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
     * Instanciação genérica default de {@code Relation<A,B>} ({@code integer,integer}) — resolvida
     * diretamente via {@code type Relation<A,B> = Set<Tuple<A,B> >;} em {@code types.acsl}, sem
     * depender de um alias achatado {@code Relation_int_int} estático (que não existe nessa forma).
     */
    private static final String RELATION_INT_INT = "Relation<integer,integer>";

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
     * mesma string. Ver {@link #compoundDomainCartesianProductToAcslRelationType}.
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
            r.idToDisplay.put(id, typeToString(t));
            Element bareStruct = BxmlDomUtils.firstNonAttrElementChild(t);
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
        if (fieldTypeEl == null) return "integer";
        return rawBTypeToAcslVariableLogicType(bxmlTypeExprToString(fieldTypeEl));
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
     * <p>Ex.: {@code POW(INTEGER)} → {@code Set<integer>}; {@code POW(INTEGER*INTEGER)} (produto
     * sob {@code POW}, ex. sequência como relação) → {@code Relation_int_int}; {@code INTEGER} →
     * {@code integer}.
     */
    String acslVariableLogicTypeFromTypref(int typref) {
        if (typref < 0) return "integer";
        return rawBTypeToAcslVariableLogicType(getRawType(typref));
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
     * Converte o texto de tipo B (de {@link #getRawType}) num tipo de lógica ACSL para variáveis.
     */
    public String rawBTypeToAcslVariableLogicType(String raw) {
        if (raw == null || raw.isBlank() || "UNKNOWN".equals(raw)) return "integer";
        String r = raw.trim();
        // Sentinela de tipo registo (ver bxmlTypeExprToString/Struct): não é um tipo ACSL de facto
        // ("struct" não existe como tal em ACSL — ACSL não suporta literais de struct agregados),
        // só um marcador para MachineAxiomaticBlockFormatter decidir emitir espelhos logic
        // POR-CAMPO em vez de um único "logic struct rv = ...;" inválido.
        if ("STRUCT".equals(r)) {
            return "struct";
        }
        if (isScalarBTypeName(r)) {
            return acslElementTypeNameStatic(r);
        }
        if (r.startsWith("POW(") && r.endsWith(")")) {
            String inner = r.substring(4, r.length() - 1).trim();
            if (inner.contains("*")) {
                return powCartesianProductToAcslRelationType(inner);
            }
            if (inner.startsWith("POW(")) {
                return wrapSetType(rawBTypeToAcslVariableLogicType(inner));
            }
            return "Set<" + acslElementTypeNameStatic(inner) + ">";
        }
        // Produto fora de POW: a variável é um par/n-upla (pos : (1..TAM) * (1..TAM)) →
        // Tuple<A, B> (n-upla aninhada à esquerda, como o B), como o B2ACSLRules. Antes caía em
        // integer e "pos == couple(1, 1)" não importava.
        List<String> productParts = splitTopLevelProduct(r);
        if (productParts.size() > 1) {
            String acc = rawBTypeToAcslVariableLogicType(productParts.get(0));
            for (int i = 1; i < productParts.size(); i++) {
                String next = rawBTypeToAcslVariableLogicType(productParts.get(i));
                acc = "Tuple<" + acc + ", " + next + (next.endsWith(">") ? " " : "") + ">";
            }
            return acc;
        }
        return "integer";
    }

    /** Partes de {@code A*B*C} separadas nos {@code *} fora de parênteses. */
    private static List<String> splitTopLevelProduct(String r) {
        List<String> parts = new ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int i = 0; i < r.length(); i++) {
            char c = r.charAt(i);
            if (c == '(') depth++;
            else if (c == ')') depth--;
            else if (c == '*' && depth == 0) {
                parts.add(r.substring(start, i).trim());
                start = i + 1;
            }
        }
        parts.add(r.substring(start).trim());
        return parts;
    }

    /**
     * Produto cartesiano B sob {@code POW} (ex.: {@code INTEGER*INTEGER}) → tipo relação na
     * ACSL_Lib ({@code Relation_int_int}, {@code Relation_int_bool}, …), não {@code \list}.
     *
     * <p>{@code innerProduct} vem de {@link #bxmlTypeExprToString} achatado (sem parênteses) — para
     * um codomínio tupla de N&gt;=2 elementos (ex.: {@code PERSON +-> (DAY*MONTH*YEAR)}, B associa
     * produtos à esquerda: {@code (DAY*MONTH)*YEAR}), {@code innerProduct} chega como
     * {@code "PERSON*DAY*MONTH*YEAR"} (achatado, 4 partes) — não como 2. Antes desta função existir
     * só se olhava para a PRIMEIRA parte (domínio) e o RESTO inteiro como uma única string "rhs"
     * (que nunca batia com {@code INTEGER}/{@code BOOL}, caindo sempre no default {@code
     * Relation_int_int} — tipo errado, silencioso: WP só rejeitava mais tarde, num ponto de uso,
     * com "incompatible types").
     *
     * <p>Para os 3 pares escalar-escalar mais comuns ({@code int_int}/{@code int_bool}/{@code
     * bool_int}) usa a instanciação genérica {@code Relation<A,B>} já declarada em {@code
     * types.acsl} ({@code type Relation<A,B> = Set<Tuple<A,B> >;}) — não um alias achatado
     * {@code Relation_X_Y} estático, que não existe em {@code types.acsl} e falharia no
     * {@code -acsl-import} com "no such type" (evita gerar um ficheiro extra por máquina para o caso
     * mais frequente). Para QUALQUER outra combinação —
     * {@code bool_bool}, ou um codomínio tupla de N&gt;=2 elementos com qualquer mistura de
     * inteiro/booleano — não há como pré-declarar todas as combinações possíveis (explosão
     * combinatória: 2^N tipos de codomínio × 2 tipos de domínio × N aridades), então regista o tipo
     * em {@link TupleCodomainTypeRegistry} para ser escrito num {@code .acsl} próprio da máquina e
     * incluído localmente por ela (ver {@link AcslGenerator#generateAcsl}) — {@code -acsl-import}
     * só aceita instanciação genérica concreta ({@code Relation<integer, Tuple<...>>}) dentro de um
     * ficheiro alcançado via {@code include}, nunca inline num ficheiro de topo (confirmado
     * empiricamente).
     */
    /**
     * Tipo ACSL de uma parte do produto cartesiano flattened (ver {@link
     * #powCartesianProductToAcslRelationType}): {@code POW(X)} (ex.: domínio/codomínio ele próprio
     * um conjunto, como em {@code PLAYER --> POW(ISLAND)}) → {@code Set<...>} recursivo; senão
     * escalar via {@link #acslElementTypeNameStatic}. Sem isto, uma parte {@code POW(X)} caía como
     * string opaca em {@code acslElementTypeNameStatic} (nunca bate INTEGER/INT/NAT/BOOL) e resolvia
     * silenciosamente para {@code integer} — {@code Relation_int_int} errado em vez de {@code
     * Relation<integer, Set<integer>>}, só rejeitado tarde por WP com "incompatible types".
     */
    private static String resolveCartesianPartType(String part) {
        if (part != null && part.startsWith("POW(") && part.endsWith(")")) {
            String inner = part.substring(4, part.length() - 1).trim();
            return wrapSetType(resolveCartesianPartType(inner));
        }
        return acslElementTypeNameStatic(part);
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

    public String powCartesianProductToAcslRelationType(String innerProduct) {
        if (innerProduct == null || !innerProduct.contains("*")) {
            return RELATION_INT_INT;
        }
        String trimmed = innerProduct.trim();
        if (trimmed.startsWith("(")) {
            return compoundDomainCartesianProductToAcslRelationType(trimmed);
        }
        java.util.List<String> parts = new java.util.ArrayList<>();
        for (String p : innerProduct.split("\\*")) {
            String t = p.trim();
            if (!t.isEmpty()) parts.add(t);
        }
        if (parts.size() < 2) {
            return RELATION_INT_INT;
        }
        java.util.List<String> acslTypes = new java.util.ArrayList<>();
        for (String part : parts) {
            acslTypes.add(resolveCartesianPartType(part));
        }

        if (parts.size() == 2) {
            String le = acslTypes.get(0);
            String re = acslTypes.get(1);
            if ("integer".equals(le) && "integer".equals(re)) {
                return RELATION_INT_INT;
            }
            if ("integer".equals(le) && "boolean".equals(re)) {
                return "Relation<integer,boolean>";
            }
            if ("boolean".equals(le) && "integer".equals(re)) {
                return "Relation<boolean,integer>";
            }
            // boolean_boolean: não pré-declarado — cai no caminho genérico abaixo em vez do
            // default errado antigo.
        }

        // Domínio escalar + codomínio tupla de N>=2 elementos (aqui N = parts.size()-1), B associa
        // à esquerda: Tuple<Tuple<...,tipoN-1>,tipoN> — qualquer mistura de integer/boolean.
        String domainType = acslTypes.get(0);
        String codomainType = acslTypes.get(1);
        for (int i = 2; i < acslTypes.size(); i++) {
            codomainType = "Tuple<" + codomainType + "," + acslTypes.get(i) + ">";
        }
        return registerCartesianRelationType(domainType, codomainType);
    }

    /**
     * Domínio composto entre parênteses (marcado por {@link #bxmlTypeExprToString} apenas no split
     * de topo quando o filho ESQUERDO já é ele próprio um produto — ex. {@code
     * "(PLAYER*ISLAND)*BOOL"} para a matriz característica {@code PLAYER*ISLAND --> BOOL}) →
     * {@code Relation<Tuple<...>, ...>}, o oposto estrutural do caso tratado acima (domínio escalar
     * + codomínio tupla, ex. {@code PERSON +-> (DAY*MONTH*YEAR)}). Sem este marcador as duas formas
     * achatavam para a MESMA string (ex. {@code "PLAYER*ISLAND*BOOL"}) e o caminho acima assumia
     * sempre a segunda forma — ver memória {@code project_union_inter_generalized_quantifiers}.
     */
    private String compoundDomainCartesianProductToAcslRelationType(String innerProduct) {
        int depth = 0;
        int closeIdx = -1;
        for (int i = 0; i < innerProduct.length(); i++) {
            char c = innerProduct.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
                if (depth == 0) {
                    closeIdx = i;
                    break;
                }
            }
        }
        if (closeIdx < 0
                || closeIdx + 2 > innerProduct.length()
                || innerProduct.charAt(closeIdx + 1) != '*') {
            return RELATION_INT_INT;
        }
        String domainInner = innerProduct.substring(1, closeIdx).trim();
        String codomainInner = innerProduct.substring(closeIdx + 2).trim();
        String domainType = leftNestedTupleType(domainInner);
        String codomainType = leftNestedTupleType(codomainInner);
        if (domainType == null || codomainType == null) {
            return RELATION_INT_INT;
        }
        return registerCartesianRelationType(domainType, codomainType);
    }

    /**
     * {@code "A*B*C"} (achatado, sem parênteses) → {@code Tuple<Tuple<tipoA,tipoB>,tipoC>} aninhado
     * à esquerda (mesma associação B); uma única parte → o próprio tipo resolvido (escalar ou
     * {@code Set<...>} via {@link #resolveCartesianPartType}).
     */
    private static String leftNestedTupleType(String flatProduct) {
        java.util.List<String> parts = new java.util.ArrayList<>();
        for (String p : flatProduct.split("\\*")) {
            String t = p.trim();
            if (!t.isEmpty()) parts.add(t);
        }
        if (parts.isEmpty()) return null;
        String type = resolveCartesianPartType(parts.get(0));
        for (int i = 1; i < parts.size(); i++) {
            type = "Tuple<" + type + "," + resolveCartesianPartType(parts.get(i)) + ">";
        }
        return type;
    }

    /**
     * Regista {@code domainType}/{@code codomainType} (já resolvidos para ACSL, ex. {@code
     * Tuple<integer,integer>}/{@code boolean}) como um par {@code Relation_X}/{@code Function_X} em
     * {@link TupleCodomainTypeRegistry}, devolvendo o nome achatado de {@code Relation_X}. Partilhado
     * pelos dois caminhos (domínio escalar+codomínio tupla, e domínio composto — ver {@link
     * #compoundDomainCartesianProductToAcslRelationType}) — a forma de registo/nomeação não depende
     * de qual dos dois lados é o composto.
     */
    /**
     * Visibilidade de pacote: também usado por {@link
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

    private static boolean isScalarBTypeName(String r) {
        return switch (r) {
            case "INTEGER", "INT", "NAT", "BOOL" -> true;
            default -> false;
        };
    }

    private static String acslElementTypeNameStatic(String bName) {
        if (bName == null || bName.isBlank()) return "integer";
        return switch (bName) {
            case "INTEGER", "INT", "NAT" -> "integer";
            case "BOOL" -> "boolean";
            default -> "integer"; // conjuntos deferidos B (ex.: BOOK, COPY) → integer
        };
    }

    /** Tipo em lógica ACSL para valores (ex.: {@code \forall integer x}). */
    String acslLogicTypeForValueTypref(int typref) {
        if (typref < 0) return "integer";
        return acslElementTypeName(getRawType(typref));
    }

    /**
     * Tipo de elemento ACSL para {@code Set<...>}/{@code \forall}. Alinhado a {@link
     * #acslElementTypeNameStatic}: conjuntos B diferidos/enumerados (ex.: {@code ISLAND}, {@code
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

    private static String typeToString(Element typeEl) {
        NodeList children = typeEl.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node n = children.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            Element child = (Element) n;
            if ("Attr".equals(child.getLocalName())) continue;
            return bxmlTypeExprToString(child);
        }
        return "UNKNOWN";
    }

    /** Árvore de tipo B em string (ex.: {@code POW(INTEGER*INTEGER)}, {@code POW(POW(INTEGER))}). */
    private static String bxmlTypeExprToString(Element e) {
        return bxmlTypeExprToString(e, true);
    }

    /**
     * {@code topLevelProduct} distingue o split de topo (domínio×codomínio de um {@code A --> B},
     * ex. {@code POW(A*B)}) de qualquer {@code *} aninhado ENCONTRADO DENTRO de um dos dois lados
     * (ex. um codomínio tupla {@code (DAY*MONTH)*YEAR} de {@code PERSON +-> (DAY*MONTH*YEAR)}).
     * B associa produtos não-parentizados à ESQUERDA, então tanto {@code (A*B)-->C} (domínio
     * composto, ex. {@code PLAYER*ISLAND --> BOOL}) como {@code A-->(B*C)} (codomínio composto,
     * ex. {@code PERSON +-> (DAY*MONTH*YEAR)}) achatam para a MESMA string sem marcação alguma
     * ({@code "A*B*C"}) — apesar de terem formas AST diferentes (filho esquerdo composto vs filho
     * direito composto). Sem distinguir, {@link #powCartesianProductToAcslRelationType} assumia
     * sempre a segunda forma (domínio escalar), dando um tipo errado para a primeira (ex.
     * {@code player_islands_i}, uma matriz característica {@code PLAYER*ISLAND --> BOOL}). Corrigido
     * parentizando o filho ESQUERDO apenas quando (a) estamos no split de TOPO e (b) esse filho é
     * ele próprio um produto — nunca nos splits recursivos internos (senão contaminaria também o
     * caso já-correto do codomínio-tupla, cujo próprio filho esquerdo interno também é composto por
     * associatividade à esquerda). Produz no máx. 1 nível de parênteses (nunca aninhados): a
     * recursão do lado esquerdo já usa {@code topLevelProduct=false}, então mesmo um domínio composto
     * de aridade N&gt;=3 (ex. {@code (A*B)*C --> D}) achata o seu próprio interior sem parênteses
     * antes de ser envolvido UMA vez pelo nível de topo (ex. {@code "(A*B*C)*D"}).
     */
    private static String bxmlTypeExprToString(Element e, boolean topLevelProduct) {
        String ln = e.getLocalName();
        if ("Id".equals(ln)) {
            return e.getAttribute("value");
        }
        // Tipo registo B ("struct(fld1: T1, fld2: T2, ...)"): sem forma ACSL própria (ver
        // rawBTypeToAcslVariableLogicType), só um marcador para o chamador decidir tratamento
        // especial (espelhos logic por-campo em vez de um tipo ACSL único).
        if ("Struct".equals(ln)) {
            return "STRUCT";
        }
        if ("Unary_Exp".equals(ln) && "POW".equals(e.getAttribute("op"))) {
            Element inner = BxmlDomUtils.firstNonAttrElementChild(e);
            return "POW(" + bxmlTypeExprToString(inner, topLevelProduct) + ")";
        }
        if ("Binary_Exp".equals(ln) && "*".equals(e.getAttribute("op"))) {
            Element[] pair = twoNonAttrElementChildren(e);
            if (pair[0] != null && pair[1] != null) {
                String left = bxmlTypeExprToString(pair[0], false);
                String right = bxmlTypeExprToString(pair[1], false);
                boolean leftIsCompound =
                        "Binary_Exp".equals(pair[0].getLocalName())
                                && "*".equals(pair[0].getAttribute("op"));
                if (topLevelProduct && leftIsCompound) {
                    left = "(" + left + ")";
                }
                return left + "*" + right;
            }
        }
        return "UNKNOWN";
    }

    private static Element[] twoNonAttrElementChildren(Element parent) {
        Element[] out = new Element[2];
        int k = 0;
        NodeList nl = parent.getChildNodes();
        for (int i = 0; i < nl.getLength(); i++) {
            Node n = nl.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            Element el = (Element) n;
            if ("Attr".equals(el.getLocalName())) continue;
            out[k++] = el;
            if (k == 2) break;
        }
        return out;
    }
}
