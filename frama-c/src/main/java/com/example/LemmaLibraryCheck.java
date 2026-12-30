package com.example;

import com.example.acsl.AcslParser;
import com.example.acsl.AcslStatements;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Prova com o WP os {@code lemma} de {@code lemmas.acsl} ({@code make check-lemmas}). No {@code
 * merged_code.c} de um projeto eles são hipóteses que ninguém prova: {@code -wp-fct} só gera as metas
 * da função.
 *
 * <p>Cada lema é provado a partir dos axiomas da biblioteca e dos {@code lemma} anteriores do
 * arquivo. Os {@code admit lemma} ficam de fora do texto: alguns repetem o enunciado de um {@code
 * lemma} ({@code interval_remove_min} e {@code interval_remove_lower}) e a prova seria vazia. Os blocos
 * {@code *_proof_steps} só existem aqui: são passos de prova que o {@link LemmaLibraryFilter} não leva
 * para os projetos.
 */
public final class LemmaLibraryCheck {

    private LemmaLibraryCheck() {}

    /** Um {@code lemma} da biblioteca, já sem comentários. */
    record Lemma(String axiomatic, String name, String text) {}

    /**
     * {@code LemmaLibraryCheck DIR [opções do WP...]}: grava {@code DIR/library_lemmas.c}, corre {@code
     * frama-c -wp -wp-prop=@lemma} sobre ele e sai com 0 só se todos os lemas foram provados.
     */
    public static void main(String[] args) throws IOException, InterruptedException {
        if (args.length == 0) {
            System.err.println("usage: LemmaLibraryCheck DIR [frama-c WP options...]");
            System.exit(2);
        }
        Path dir = Files.createDirectories(Path.of(args[0]).toAbsolutePath().normalize());
        String library = LemmaLibraryFilter.readAcslLibLemmasText()
                .orElseThrow(() -> new IOException("lemmas.acsl not found"));
        List<Lemma> lemmas = provableLemmas(library);
        Path merged = writeMergedCode(dir, lemmas);
        List<String> command = new ArrayList<>(List.of("frama-c", "-wp", merged.getFileName().toString(),
                "-wp-prop=@lemma"));
        command.addAll(List.of(args).subList(1, args.length));
        System.out.println(lemmas.size() + " lemma(s) to prove: " + String.join(" ", command));
        Process p = new ProcessBuilder(command).directory(dir.toFile()).redirectErrorStream(true).start();
        String output = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int exit = p.waitFor();
        System.out.print(output);
        System.exit(exit != 0 ? exit : allProved(output, lemmas.size()) ? 0 : 1);
    }

    /** Os {@code lemma} (não os {@code admit lemma}) da biblioteca, na ordem do arquivo. */
    static List<Lemma> provableLemmas(String library) {
        String text = LemmaLibraryFilter.unwrapAnnotations(library);
        List<Lemma> out = new ArrayList<>();
        String[] block = {null};
        AcslStatements.walk(text, new AcslStatements.Visitor() {
            @Override
            public void text(int from, int to) {}

            @Override
            public void axiomaticOpen(String name, int from, int bodyFrom) {
                block[0] = name;
            }

            @Override
            public void axiomaticClose(int at) {}

            @Override
            public void label(int from, int to) {}

            @Override
            public void statement(int from, int to, boolean inAxiomatic) {
                String t = text.substring(from, to)
                        .replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("//[^\n]*", " ").strip();
                if (!inAxiomatic || !t.startsWith("lemma")) return;
                AcslParser.Proposition p = AcslParser.proposition(t);
                if (!p.generics().isEmpty()) {
                    throw new IllegalArgumentException("generic lemma is not supported by check-lemmas"
                            + " (state it for a concrete type or admit it): " + p.name());
                }
                out.add(new Lemma(block[0], p.name(), t));
            }
        });
        return out;
    }

    /**
     * A especificação que pede ao importador e ao {@link LibInstantiator} tudo o que os lemas usam: um
     * predicado por lema, com o mesmo corpo. Lema não pede instância da biblioteca; predicado pede.
     */
    static String seedSpec(List<Lemma> lemmas) {
        StringBuilder b = new StringBuilder("axiomatic library_lemmas_seed {\n");
        for (Lemma l : lemmas) {
            String t = l.text().substring(0, l.text().length() - 1);
            AcslParser.Proposition p = AcslParser.proposition(t);
            String labels = p.labels().isEmpty() ? "" : "{" + String.join(", ", p.labels()) + "}";
            b.append("  predicate seed_").append(l.name()).append(labels).append(" =\n    ")
                    .append(t.substring(p.bodyOffset()).strip()).append(";\n");
        }
        return b.append("}\n").toString();
    }

    private static Path writeMergedCode(Path dir, List<Lemma> lemmas) throws IOException, InterruptedException {
        String seed = seedSpec(lemmas);
        // Dois arquivos: o importador só reconhece Set<...> num ligador se o tipo vem de um arquivo anterior.
        Path includes = dir.resolve("library_lemmas_includes.acsl");
        Path spec = dir.resolve("library_lemmas_seed.acsl");
        AcslLibIncludes.resetLibraryBundleUnderOutput(dir);
        Files.writeString(includes, AcslLibIncludes.formatIncludeBlock(seed) + "\n", StandardCharsets.UTF_8);
        Files.writeString(spec, seed, StandardCharsets.UTF_8);
        AcslLibIncludes.copyReferencedLibraryFiles(seed, includes, dir);
        Path c = dir.resolve("library_lemmas_main.c");
        Files.writeString(c, "void library_lemmas(void) {}\n", StandardCharsets.UTF_8);

        Path merged = dir.resolve("library_lemmas.c");
        Process p = new ProcessBuilder("frama-c", "-acsl-import=" + includes + "," + spec, c.toString(), "-print", "-no-unicode")
                .directory(dir.toFile())
                .redirectOutput(merged.toFile())
                .redirectError(ProcessBuilder.Redirect.INHERIT)
                .start();
        if (!p.waitFor(120, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            throw new IOException("frama-c -acsl-import timed out");
        }
        if (p.exitValue() != 0) {
            throw new IOException("frama-c -acsl-import failed:\n" + Files.readString(merged, StandardCharsets.UTF_8));
        }
        MergedCodeStructuralPlacement.stripLeadingFramaCNonCOutput(merged);
        Files.writeString(merged, "\n" + lemmaBlocks(lemmas), StandardCharsets.UTF_8,
                java.nio.file.StandardOpenOption.APPEND);
        LibInstantiator.instantiate(merged);
        MergedCodeOrderer.order(merged);
        return merged;
    }

    private static String lemmaBlocks(List<Lemma> lemmas) {
        StringBuilder b = new StringBuilder();
        String open = null;
        for (Lemma l : lemmas) {
            if (!l.axiomatic().equals(open)) {
                if (open != null) b.append("}\n*/\n");
                b.append("/*@\naxiomatic ").append(l.axiomatic()).append(" {\n");
                open = l.axiomatic();
            }
            b.append("    ").append(l.text()).append("\n");
        }
        if (open != null) b.append("}\n*/\n");
        return b.toString();
    }

    private static final java.util.regex.Pattern PROVED =
            java.util.regex.Pattern.compile("Proved goals:\\s*(\\d+)\\s*/\\s*(\\d+)");

    /** Uma meta por lema, todas provadas: um lema que se perdeu no caminho também é falha. */
    static boolean allProved(String wpOutput, int lemmas) {
        java.util.regex.Matcher m = PROVED.matcher(wpOutput);
        return m.find() && m.group(1).equals(m.group(2)) && Integer.parseInt(m.group(2)) == lemmas;
    }
}
