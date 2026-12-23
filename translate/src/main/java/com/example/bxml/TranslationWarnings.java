package com.example.bxml;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * Avisos da tradução, em inglês: cada unidade omitida por conter uma construção sem tradução
 * ({@link Unsupported}), com o símbolo B dela. Mesmo texto do B2ACSLRules (ex. {@code C: invariant
 * not translated (line N): closure1}), para o comparador pôr lado a lado. Sem repetição (a mesma unidade é traduzida mais de uma vez:
 * nomes, varreduras). Zerado no início de cada geração ({@link #reset}); impresso no fim como
 * {@code WARNING: <mensagem>}.
 */
public final class TranslationWarnings {

    /** Mensagem → símbolos B sem tradução (vazio quando a mensagem não é de {@link #addUntranslated}). */
    private static final Map<String, Set<String>> MESSAGES = new LinkedHashMap<>();

    private TranslationWarnings() {}

    public static synchronized void reset() {
        MESSAGES.clear();
    }

    public static synchronized void add(String message) {
        if (message != null && !message.isBlank()) MESSAGES.computeIfAbsent(message, k -> new LinkedHashSet<>());
    }

    /**
     * Unidade {@code unit} omitida: os símbolos B vêm dos marcadores de {@code translated} (o texto
     * traduzido que ficou de fora). A mesma unidade traduzida de novo só acrescenta símbolos.
     */
    static synchronized void addUntranslated(String unit, String... translated) {
        MESSAGES.computeIfAbsent(unit, k -> new LinkedHashSet<>()).addAll(Unsupported.reasons(translated));
    }

    public static synchronized List<String> all() {
        List<String> out = new ArrayList<>();
        MESSAGES.forEach((m, symbols) -> out.add(symbols.isEmpty() ? m : m + ": " + String.join(", ", symbols)));
        return out;
    }

    /** Linha do elemento no fonte B ({@code <Attr><Pos l=...>}), ou do ancestral mais próximo que a tenha. */
    public static String line(Element el) {
        for (Node n = el; n instanceof Element e; n = n.getParentNode()) {
            Element attr = BxmlDomUtils.firstChildElement(e, "Attr");
            Element pos = attr == null ? null : BxmlDomUtils.firstChildElement(attr, "Pos");
            if (pos != null && !pos.getAttribute("l").isBlank()) {
                return pos.getAttribute("l").trim();
            }
        }
        return "?";
    }

    /** Nome do componente B (atributo {@code name} da raiz {@code <Machine>}) que contém o elemento. */
    public static String component(Element el) {
        Element root = el.getOwnerDocument() == null ? null : el.getOwnerDocument().getDocumentElement();
        return root == null ? "?" : root.getAttribute("name");
    }
}
