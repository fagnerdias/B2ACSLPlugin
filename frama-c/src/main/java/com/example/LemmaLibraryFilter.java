package com.example;

import com.example.acsl.AcslParser;
import com.example.acsl.AcslStatements;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Lemas da biblioteca no {@code merged_code.c}: anexa os {@code lemma} e {@code admit lemma} de
 * {@code lemmas.acsl} cujos símbolos (pelo manifesto) estão todos declarados nos arquivos incluídos.
 * Os {@code lemma} só entram se o programa usa o assunto do bloco ({@link #filterLemmas}): cada
 * hipótese a mais gasta tempo dos provadores, e os lemas sem uso fizeram metas perto do limite
 * passarem do tempo.
 * O WP usa um {@code lemma} como hipótese sem o provar quando corre com {@code -wp-fct}: quem prova
 * os da biblioteca é o {@link LemmaLibraryCheck} ({@code make check-lemmas}).
 */
final class LemmaLibraryFilter {

    private LemmaLibraryFilter() {}

    /** Lemas da B2ACSLLib (anexados ao fim do merge Frama-C). */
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
        String existing = Files.readString(mergedC, StandardCharsets.UTF_8);
        String filtered = filterLemmas(lemmas.get(), allowedLibSymbols, programAnnotationNames(existing));
        if (filtered.isBlank()) {
            return;
        }
        String sep = existing.endsWith("\n") ? "" : "\n";
        Files.writeString(mergedC, existing + sep + filtered, StandardCharsets.UTF_8);
    }

    /**
     * Mantém de cada bloco {@code axiomatic} de {@code lemmas.acsl} os lemas que só usam símbolos
     * de {@code allowed}. Os símbolos de um lema são os nomes livres do seu corpo usados como termo
     * (pela árvore, sem os ligadores, os tipos e os rótulos): chamadas e constantes ({@code BOOL},
     * {@code NAT}). Um nome que nenhum arquivo incluído declara (o {@code ran} dos arquivos
     * legados) tira o lema.
     *
     * <p>Os {@code lemma} de um bloco só ficam se pelo menos um deles usa apenas nomes de {@code
     * usedByProgram}: {@code max_unique} (contrato com {@code set_max}) traz {@code
     * nonempty_of_member}, de que precisa. Os {@code admit lemma} não têm essa condição.
     *
     * <p>Cada bloco que fica sai num {@code /*@ axiomatic X { ... } *&#47;}
     * próprio.
     */
    static String filterLemmas(String lemmasFile, Set<String> allowed, Set<String> usedByProgram) {
        String lemmasFileText = unwrapAnnotations(lemmasFile);
        StringBuilder result = new StringBuilder();
        List<String> kept = new ArrayList<>();
        List<String> keptPlain = new ArrayList<>();
        String[] block = {null};
        boolean[] blockUsed = {false};
        AcslStatements.walk(lemmasFileText, new AcslStatements.Visitor() {
            @Override
            public void text(int from, int to) {}

            @Override
            public void axiomaticOpen(String name, int from, int bodyFrom) {
                block[0] = name;
                kept.clear();
                keptPlain.clear();
                blockUsed[0] = false;
            }

            @Override
            public void axiomaticClose(int at) {
                if (!blockUsed[0]) kept.removeAll(keptPlain);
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
                if (!inAxiomatic || block[0].endsWith(PROOF_STEPS_SUFFIX) || !isLemma(t)) return;
                Optional<Set<String>> names = namesUsed(t);
                if (names.isEmpty() || !allowed.containsAll(names.get())) return;
                kept.add(t);
                if (!t.startsWith("admit")) {
                    keptPlain.add(t);
                    blockUsed[0] |= usedByProgram.containsAll(names.get());
                }
            }
        });
        return result.toString();
    }

    /**
     * {@code lemmas.acsl} tem blocos soltos e blocos dentro de {@code /*@ ... *&#47;}: os
     * delimitadores viram espaço (mesmas posições), para o caminhante ver todos os blocos.
     */
    static String unwrapAnnotations(String text) {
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

    /**
     * Sufixo dos blocos com passos de prova: o {@link LemmaLibraryCheck} prova-os e usa-os para provar
     * os lemas seguintes, mas nos projetos só atrapalhariam os provadores.
     */
    private static final String PROOF_STEPS_SUFFIX = "_proof_steps";

    private static final java.util.regex.Pattern LEMMA =
            java.util.regex.Pattern.compile("^(?:admit\\s+)?lemma\\b");

    /**
     * {@code lemma} ou {@code admit lemma}. Um {@code check lemma} fica de fora: o WP não o usa como
     * hipótese.
     */
    private static boolean isLemma(String statement) {
        return LEMMA.matcher(statement).find();
    }

    /** Rótulos predefinidos do ACSL ({@code \\at(x, Here)}). */
    private static final Set<String> BUILTIN_LABELS =
            Set.of("Here", "Old", "Pre", "Post", "LoopEntry", "LoopCurrent", "Init");

    private static final java.util.regex.Pattern ANNOTATION =
            java.util.regex.Pattern.compile("(?s)/\\*@(.*?)\\*/|//@([^\n]*)");
    private static final java.util.regex.Pattern AXIOMATIC_OPEN =
            java.util.regex.Pattern.compile("\\baxiomatic\\s+\\w+\\s*\\{");
    private static final java.util.regex.Pattern NAME = java.util.regex.Pattern.compile("\\b[A-Za-z_]\\w*");

    /**
     * Os nomes das anotações do programa em {@code mergedC}: contratos, laços, asserções e código
     * ghost, sem os blocos {@code axiomatic} (a biblioteca e as definições geradas).
     */
    static Set<String> programAnnotationNames(String mergedC) {
        Set<String> names = new HashSet<>();
        var annotations = ANNOTATION.matcher(mergedC);
        while (annotations.find()) {
            String text = annotations.group(1) != null ? annotations.group(1) : annotations.group(2);
            var m = NAME.matcher(withoutAxiomatics(text.replaceAll("//[^\n]*", " ")));
            while (m.find()) names.add(m.group());
        }
        return names;
    }

    private static String withoutAxiomatics(String annotation) {
        StringBuilder out = new StringBuilder();
        int from = 0;
        var open = AXIOMATIC_OPEN.matcher(annotation);
        while (open.find(from)) {
            out.append(annotation, from, open.start()).append(' ');
            int depth = 1;
            int i = open.end();
            for (; i < annotation.length() && depth > 0; i++) {
                char c = annotation.charAt(i);
                if (c == '{') depth++;
                else if (c == '}') depth--;
            }
            from = i;
        }
        return out.append(annotation, from, annotation.length()).toString();
    }

    /** Os nomes que o lema usa como termo; vazio (com aviso) se o lema não se deixa ler. */
    private static Optional<Set<String>> namesUsed(String lemma) {
        String text = lemma.replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("//[^\n]*", " ").strip();
        if (text.endsWith(";")) text = text.substring(0, text.length() - 1);
        try {
            AcslParser.Proposition p = AcslParser.proposition(text);
            Set<String> used = AcslParser.parse(text.substring(p.bodyOffset())).freeTermNames();
            used.removeAll(p.labels());
            used.removeAll(BUILTIN_LABELS);
            return Optional.of(used);
        } catch (RuntimeException ex) {
            System.err.println("[B2ACSL] WARNING: library lemma does not parse, left out ("
                    + ex.getMessage() + "): " + text.lines().findFirst().orElse(text));
            return Optional.empty();
        }
    }

    static Optional<String> readAcslLibLemmasText() throws IOException {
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
