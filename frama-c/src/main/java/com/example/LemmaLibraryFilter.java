package com.example;

import com.example.acsl.AcslParser;
import com.example.acsl.AcslStatements;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Lemas da biblioteca no {@code merged_code.c}: anexa os {@code admit lemma} de {@code lemmas.acsl}
 * cujos símbolos (pelo manifesto) estão todos declarados nos arquivos incluídos.
 */
final class LemmaLibraryFilter {

    private LemmaLibraryFilter() {}

    /** Lemas admitidos da B2ACSLLib (anexados ao fim do merge Frama-C). */
    private static final String ACSL_LIB_LEMMAS_RESOURCE = B2AcslLibraryPaths.classpathResource("lemmas.acsl");

    /**
     * Anexa ao fim de {@code merged_code.c} os lemas de {@code lemmas.acsl} que só usam símbolos de
     * {@code allowedLibSymbols}.
     *
     * @param allowedLibSymbols símbolos declarados pelos arquivos incluídos (ex.: {@code belongs},
     *     {@code ran}); vazio → não anexa
     */
    static void appendLemmasAcslLibToMergedEnd(Path mergedC, Set<String> allowedLibSymbols)
            throws IOException {
        if (allowedLibSymbols == null || allowedLibSymbols.isEmpty()) {
            return;
        }
        Optional<String> lemmas = readAcslLibLemmasText();
        if (lemmas.isEmpty() || lemmas.get().isBlank()) {
            return;
        }
        String filtered = filterLemmasByAllowedLibSymbols(lemmas.get(), allowedLibSymbols);
        if (filtered.isBlank()) {
            return;
        }
        String existing = Files.readString(mergedC, StandardCharsets.UTF_8);
        String sep = existing.endsWith("\n") ? "" : "\n";
        Files.writeString(mergedC, existing + sep + filtered, StandardCharsets.UTF_8);
    }

    /**
     * Mantém de cada bloco {@code axiomatic} de {@code lemmas.acsl} os lemas que só usam símbolos
     * de {@code allowed}. Os símbolos de um lema são os nomes livres do seu corpo usados como termo
     * (pela árvore, sem os ligadores, os tipos e os rótulos): chamadas e constantes ({@code BOOL},
     * {@code NAT}). Um nome que nenhum arquivo incluído declara (o {@code ran} dos arquivos
     * legados) tira o lema. Cada bloco que fica sai num {@code /*@ axiomatic X { ... } *&#47;}
     * próprio.
     */
    static String filterLemmasByAllowedLibSymbols(String lemmasFile, Set<String> allowed) {
        String lemmasFileText = unwrapAnnotations(lemmasFile);
        StringBuilder result = new StringBuilder();
        List<String> kept = new ArrayList<>();
        String[] block = {null};
        AcslStatements.walk(lemmasFileText, new AcslStatements.Visitor() {
            @Override
            public void text(int from, int to) {}

            @Override
            public void axiomaticOpen(String name, int from, int bodyFrom) {
                block[0] = name;
                kept.clear();
            }

            @Override
            public void axiomaticClose(int at) {
                if (!kept.isEmpty()) {
                    result.append("/*@\n")
                            .append("axiomatic ").append(block[0]).append(" {\n\n    ")
                            .append(String.join("\n\n    ", kept))
                            .append("\n\n}\n */\n");
                }
                block[0] = null;
            }

            @Override
            public void label(int from, int to) {}

            @Override
            public void statement(int from, int to, boolean inAxiomatic) {
                String t = lemmasFileText.substring(from, to).strip();
                if (inAxiomatic && t.startsWith("admit") && usesOnly(t, allowed)) kept.add(t);
            }
        });
        return result.toString();
    }

    /**
     * {@code lemmas.acsl} tem blocos soltos e blocos dentro de {@code /*@ ... *&#47;}: os
     * delimitadores viram espaço (mesmas posições), para o caminhante ver todos os blocos.
     */
    private static String unwrapAnnotations(String text) {
        StringBuilder b = new StringBuilder(text);
        int i = text.indexOf("/*@");
        while (i >= 0) {
            int end = text.indexOf("*/", i + 3);
            if (end < 0) break;
            b.replace(i, i + 3, "   ");
            b.replace(end, end + 2, "  ");
            i = text.indexOf("/*@", end + 2);
        }
        return b.toString();
    }

    /** Rótulos predefinidos do ACSL ({@code \\at(x, Here)}). */
    private static final Set<String> BUILTIN_LABELS =
            Set.of("Here", "Old", "Pre", "Post", "LoopEntry", "LoopCurrent", "Init");

    /** Os nomes que o lema usa como termo estão todos em {@code allowed}. */
    private static boolean usesOnly(String lemma, Set<String> allowed) {
        String text = lemma.replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("//[^\n]*", " ").strip();
        if (text.endsWith(";")) text = text.substring(0, text.length() - 1);
        try {
            AcslParser.Proposition p = AcslParser.proposition(text);
            Set<String> used = AcslParser.parse(text.substring(p.bodyOffset())).freeTermNames();
            used.removeAll(p.labels());
            used.removeAll(BUILTIN_LABELS);
            return allowed.containsAll(used);
        } catch (RuntimeException ex) {
            System.err.println("[B2ACSL] AVISO: lema da biblioteca não analisa, fica de fora ("
                    + ex.getMessage() + "): " + text.lines().findFirst().orElse(text));
            return false;
        }
    }

    private static Optional<String> readAcslLibLemmasText() throws IOException {
        try (InputStream in = LemmaLibraryFilter.class.getResourceAsStream(ACSL_LIB_LEMMAS_RESOURCE)) {
            if (in != null) {
                return Optional.of(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        Path dev = B2AcslLibraryPaths.devRoot().resolve("lemmas.acsl");
        if (Files.isRegularFile(dev)) {
            return Optional.of(Files.readString(dev, StandardCharsets.UTF_8));
        }
        return Optional.empty();
    }
}
