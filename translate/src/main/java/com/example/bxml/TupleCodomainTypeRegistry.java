package com.example.bxml;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.w3c.dom.Document;
import org.w3c.dom.Element;

/**
 * Tipos {@code Relation<domínio, TuplaAninhada>} de codomínio-tupla (B {@code v : Dom +-> (A*B*...)},
 * N&gt;=2 elementos, quaisquer tipos escalares — não só inteiros) descobertos durante a tradução de
 * UMA máquina, para os quais não há (nem pode haver, combinatoriamente) um alias pré-declarado em
 * {@code types.acsl} (ver {@link BxmlTypeRegistry#powCartesianProductToAcslRelationType}).
 *
 * <p>{@code -acsl-import} não aceita instanciação genérica inline ({@code Relation<A,B>} com tipos
 * concretos) num ficheiro de TOPO — só funciona dentro de um ficheiro alcançado via {@code include}
 * (confirmado empiricamente). Por isso estes tipos são escritos num {@code .acsl} próprio da
 * máquina que os precisa e incluídos localmente por ela (ver {@link AcslGenerator#generateAcsl}),
 * em vez de exigir um alias estático pré-existente para CADA combinação de tipos/aridade possível.
 *
 * <p>Estado de instância, âmbito de UMA chamada a {@code AcslGenerator#generateAcsl}: uma instância
 * nova é criada e vinculada (ver {@link #bindForCurrentCall}) no início dessa chamada, e lida (e
 * limpa) uma única vez no fim, via {@link #snapshotAndClear()} — o pipeline processa máquinas
 * sequencialmente, não há concorrência. Todo {@link BxmlTypeRegistry} construído durante essa
 * chamada (em qualquer classe do pacote {@code bxml}) captura, no momento em que é criado, a
 * instância vinculada por {@link #bindForCurrentCall} — reproduzindo exatamente o âmbito que antes
 * era dado por um {@code Map} estático único, mas agora sobre um objeto instanciável.
 */
public final class TupleCodomainTypeRegistry {

    private final Map<String, String> needed = new LinkedHashMap<>();

    /** Um {@link BxmlTypeRegistry} por documento BXML, no âmbito desta chamada (ver {@link BxmlTypeRegistry#ofNode}). */
    private final Map<Document, BxmlTypeRegistry> registriesByDocument = new IdentityHashMap<>();

    /** Elementos {@code <Struct>} indexados pelos sentinelas {@code "struct:<n>"} (ver {@link BxmlTypeRegistry#structSentinelOf}). */
    private final List<Element> structSentinels = new ArrayList<>();

    private static TupleCodomainTypeRegistry current;

    public TupleCodomainTypeRegistry() {}

    /**
     * Vincula {@code instance} como o registo ativo para a chamada em curso a {@code
     * AcslGenerator#generateAcsl}; chamado exclusivamente por {@code AcslGenerator} no início dessa
     * chamada (substitui o antigo {@code clear()} estático: em vez de esvaziar um mapa partilhado,
     * troca a instância ativa por uma nova e vazia).
     */
    public static void bindForCurrentCall(TupleCodomainTypeRegistry instance) {
        current = instance;
    }

    /**
     * Registo ativo para a chamada em curso, ou um registo novo e descartável se nenhum foi
     * vinculado ainda (uso fora do pipeline principal do {@code AcslGenerator}).
     */
    static TupleCodomainTypeRegistry current() {
        return current != null ? current : new TupleCodomainTypeRegistry();
    }

    BxmlTypeRegistry registryForDocument(Document doc, Function<Document, BxmlTypeRegistry> build) {
        BxmlTypeRegistry r = registriesByDocument.get(doc);
        if (r == null) {
            r = build.apply(doc);
            registriesByDocument.put(doc, r);
        }
        return r;
    }

    String structSentinel(Element structEl) {
        int i = structSentinels.indexOf(structEl);
        if (i < 0) {
            structSentinels.add(structEl);
            i = structSentinels.size() - 1;
        }
        return "struct:" + i;
    }

    Element structOfSentinel(String sentinel) {
        if (sentinel == null || !sentinel.startsWith("struct:")) return null;
        try {
            int i = Integer.parseInt(sentinel.substring("struct:".length()).trim());
            return i >= 0 && i < structSentinels.size() ? structSentinels.get(i) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * @param name nome achatado (ver {@link BxmlTypeRegistry#flattenGenericTypeExprToIdentifier})
     * @param setTupleDefinition ex.: {@code "Set<Tuple<integer, Tuple<boolean,integer>> >"}
     */
    void register(String name, String setTupleDefinition) {
        needed.putIfAbsent(name, setTupleDefinition);
    }

    /**
     * Domínio e codomínio ACSL de cada alias de relação já gerado (ver {@link #pairOf}). Vale para o
     * processo todo, não por chamada: o nome achatado é a notação prefixa da árvore do tipo, com
     * aridades fixas ({@code Relation}/{@code Tuple} 2, {@code Set} 1), então dois pares diferentes
     * nunca têm o mesmo nome; e o ghost é gerado fora da chamada que registou o alias.
     */
    private static final Map<String, List<String>> PAIRS = new java.util.concurrent.ConcurrentHashMap<>();

    /** Guarda o domínio e o codomínio do alias {@code name} (os tipos de que ele foi gerado). */
    static void registerPair(String name, String domainType, String codomainType) {
        PAIRS.putIfAbsent(name, List.of(domainType, codomainType));
    }

    /**
     * Domínio e codomínio ACSL do alias {@code name}, para o ghost montar {@code DRelation<..>} pelos
     * tipos e não decodificando o nome achatado; {@code null} se nenhum alias com esse nome foi gerado.
     */
    static List<String> pairOf(String name) {
        return name == null ? null : PAIRS.get(name.trim());
    }

    /** Definição {@code Set<Tuple<...> >} do nome achatado {@code name}, ou {@code null} se não registado. */
    String definitionOf(String name) {
        return name == null ? null : needed.get(name.trim());
    }

    public Map<String, String> snapshotAndClear() {
        // Ordem de registo preservada: Map.copyOf itera numa ordem que muda de uma JVM para outra,
        // e o ficheiro <M>_tuple_types.acsl saía com as linhas trocadas entre execuções.
        Map<String, String> copy = Collections.unmodifiableMap(new LinkedHashMap<>(needed));
        needed.clear();
        return copy;
    }
}
