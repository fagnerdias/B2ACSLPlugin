package com.example.bxml;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.w3c.dom.Document;
import org.w3c.dom.Element;

/**
 * Estado de UMA chamada a {@code AcslGenerator#generateAcsl}: um {@link BxmlTypeRegistry} por
 * documento BXML (os ids de {@code typref} só valem dentro do ficheiro que os declara) e os
 * elementos {@code <Struct>} indexados pelos sentinelas {@code "struct:<n>"}.
 *
 * <p>Uma instância nova é criada e vinculada ({@link #bindForCurrentCall}) no início dessa chamada;
 * o pipeline processa máquinas sequencialmente, não há concorrência. Todo {@link BxmlTypeRegistry}
 * construído durante a chamada (em qualquer classe do pacote {@code bxml}) captura, no momento em
 * que é criado, a instância vinculada.
 *
 * <p>Antes guardava também os aliases achatados de relação ({@code Relation_Tuple_integer_integer_integer})
 * escritos num {@code <M>_tuple_types.acsl} por máquina; a mesma declaração saía em cada máquina que
 * tocava o tipo e a segunda era erro de sintaxe no {@code -acsl-import}. As relações saem agora na
 * forma genérica ({@link AcslTypes#relationType}).
 */
public final class AcslGenerationScope {

    /** Um {@link BxmlTypeRegistry} por documento BXML, no âmbito desta chamada (ver {@link BxmlTypeRegistry#ofNode}). */
    private final Map<Document, BxmlTypeRegistry> registriesByDocument = new IdentityHashMap<>();

    /** Elementos {@code <Struct>} indexados pelos sentinelas {@code "struct:<n>"} (ver {@link BxmlTypeRegistry#structSentinelOf}). */
    private final List<Element> structSentinels = new ArrayList<>();

    private static AcslGenerationScope current;

    public AcslGenerationScope() {}

    /**
     * Vincula {@code instance} como o âmbito ativo para a chamada em curso a {@code
     * AcslGenerator#generateAcsl}; chamado exclusivamente por {@code AcslGenerator} no início dessa
     * chamada.
     */
    public static void bindForCurrentCall(AcslGenerationScope instance) {
        current = instance;
    }

    /**
     * Âmbito ativo para a chamada em curso, ou um novo e descartável se nenhum foi vinculado ainda
     * (uso fora do pipeline principal do {@code AcslGenerator}).
     */
    static AcslGenerationScope current() {
        return current != null ? current : new AcslGenerationScope();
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
}
