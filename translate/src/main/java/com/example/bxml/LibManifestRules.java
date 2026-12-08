package com.example.bxml;

import com.example.acsl.LibManifest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Os dados da biblioteca para o B2ACSLRules (eixo E8b), gerados do {@link LibManifest} por {@code
 * make lib-manifest}, para os dois lados lerem a mesma fonte:
 * <ul>
 *   <li>{@code transformations/LibManifest.atl}: library ATL com {@code libFileTable} (arquivo, chaves
 *       dos símbolos que declara e fecho de dependências) e {@code libSignatures} (as cópias {@code
 *       dlib_*} do arquivo ghost, nos tipos D*, como o {@link DummyGhostAxiomaticBuilder});</li>
 *   <li>{@code tools/src/b2acsl/LibGrafo.java}: includes e usos por arquivo, com que o {@code Projeto}
 *       ordena os includes como {@link LibManifest#includeOrder}.</li>
 * </ul>
 *
 * <p>A chave de um símbolo é o seu nome; a de uma sobrecarga ({@code equals} de conjunto e de tupla),
 * {@code nome:Tipo}, com a cabeça do tipo do primeiro parâmetro ({@code equals:Set}, {@code
 * first:list}); a constante de um nome sobrecarregado ({@code succ}) fica com o nome.
 */
public final class LibManifestRules {

    private static final String HEADER =
            "-- Gerado por make lib-manifest (B2ACSLPlugin: com.example.bxml.LibManifestRules) a partir da\n"
                    + "-- B2ACSLLib. Nao editar: rodar make lib-manifest no B2ACSLPlugin.\n";

    private LibManifestRules() {}

    /** A chave do símbolo de {@code d} (ver a classe). */
    public static String key(LibManifest m, LibManifest.Decl d) {
        if (m.overloads(d.name()).size() < 2 || d.params().isEmpty()) {
            return d.name();
        }
        String type = d.params().get(0).type().strip();
        int end = 0;
        while (end < type.length() && (Character.isLetterOrDigit(type.charAt(end)) || type.charAt(end) == '_'
                || type.charAt(end) == '\\')) {
            end++;
        }
        return d.name() + ":" + type.substring(0, end).replace("\\", "");
    }

    /** {@code transformations/LibManifest.atl}. */
    public static String atl(LibManifest m) {
        StringBuilder b = new StringBuilder(HEADER).append("library LibManifest;\n\n");
        b.append("-- Arquivos da biblioteca que declaram simbolos (fora dos legados), na ordem dos caminhos.\n")
                .append("--   f: arquivo   s: chaves dos simbolos declarados (sobrecarga: nome:Tipo do 1o parametro)\n")
                .append("--   d: arquivos de que depende, transitivamente (includes e usos resolvidos por tipo)\n")
                .append("helper def : libFileTable : Sequence(TupleType(f : String, s : Sequence(String), d : Sequence(String))) =\n")
                .append("\tSequence{\n");
        List<String> rows = new ArrayList<>();
        for (String file : apiFiles(m)) {
            Set<String> keys = new LinkedHashSet<>();
            for (LibManifest.Decl d : m.decls()) {
                if (d.file().equals(file) && d.kind().isSymbol()) keys.add(key(m, d));
            }
            if (keys.isEmpty()) continue; // só dependência de outros (axiomas, agregadores)
            Set<String> deps = new LinkedHashSet<>(m.fileClosure(file));
            deps.remove(file);
            rows.add("\t\tTuple{f = " + quote(file) + ", s = " + sequence(keys) + ",\n\t\t      d = " + sequence(deps) + "}");
        }
        b.append(String.join(",\n", rows)).append("\n\t};\n\n");

        b.append("-- Assinaturas das copias dlib_* do arquivo ghost, nos tipos D* (como o plugin).\n")
                .append("--   s: simbolo   k: 'predicate' ou 'logic'   tp: parametros de tipo   r: tipo de retorno\n")
                .append("--   ps: parametros {tipo, nome}   rd: reads ('' se nenhum)\n")
                .append("helper def : libSignatures : Sequence(TupleType(s : String, k : String, tp : Sequence(String), r : String,\n")
                .append("\t\tps : Sequence(Sequence(String)), rd : String)) =\n")
                .append("\tSequence{\n");
        rows.clear();
        for (String name : m.symbolNames()) {
            for (LibManifest.Decl d : m.overloads(name)) {
                List<String> ps = new ArrayList<>();
                for (LibManifest.Param p : d.params()) {
                    ps.add("Sequence{" + quote(GhostTypes.inText(p.type())) + ", " + quote(p.name()) + "}");
                }
                rows.add("\t\tTuple{s = " + quote(d.name()) + ", k = " + quote(d.kind().keyword)
                        + ", tp = " + (d.generics().isEmpty() ? "Sequence{}" : "Sequence{" + quote(String.join(",", d.generics())) + "}")
                        + ", r = " + quote(d.result() == null ? "" : GhostTypes.inText(d.result()))
                        + ",\n\t\t      ps = Sequence{" + String.join(", ", ps) + "}"
                        + ", rd = " + quote(String.join(", ", d.reads())) + "}");
            }
        }
        b.append(String.join(",\n", rows)).append("\n\t};\n");
        return b.toString();
    }

    /** {@code tools/src/b2acsl/LibGrafo.java}. */
    public static String java(LibManifest m) {
        StringBuilder b = new StringBuilder(HEADER.replace("-- ", "// ")).append("package b2acsl;\n\n")
                .append("import java.util.List;\nimport java.util.Map;\n\n")
                .append("/** O grafo de arquivos da B2ACSLLib (fora dos legados), para a ordem dos includes do Projeto. */\n")
                .append("final class LibGrafo {\n\n    private LibGrafo() {}\n\n")
                .append("    /** arquivo -> os arquivos que ele inclui */\n")
                .append("    static final Map<String, List<String>> INCLUI = Map.ofEntries(\n");
        List<String> includes = new ArrayList<>();
        List<String> uses = new ArrayList<>();
        for (String file : apiFiles(m)) {
            includes.add(entry(file, m.files().get(file).includes()));
            uses.add(entry(file, m.usedFiles(file)));
        }
        b.append(String.join(",\n", includes)).append(");\n\n")
                .append("    /** arquivo -> os arquivos das declaracoes que as suas usam (resolvidas por tipo) */\n")
                .append("    static final Map<String, List<String>> USA = Map.ofEntries(\n")
                .append(String.join(",\n", uses)).append(");\n}\n");
        return b.toString();
    }

    /** Uso: {@code LibManifestRules <raiz da B2ACSLLib> <pasta do B2ACSLRules>}. */
    public static void main(String[] args) throws IOException {
        if (args.length != 2) {
            System.err.println("uso: LibManifestRules <raiz da B2ACSLLib> <pasta do B2ACSLRules>");
            System.exit(2);
        }
        LibManifest m = LibManifest.scan(Path.of(args[0]));
        Path rules = Path.of(args[1]);
        Files.writeString(rules.resolve("transformations/LibManifest.atl"), atl(m), StandardCharsets.UTF_8);
        Files.writeString(rules.resolve("tools/src/b2acsl/LibGrafo.java"), java(m), StandardCharsets.UTF_8);
    }

    private static List<String> apiFiles(LibManifest m) {
        return m.files().values().stream().filter(f -> !f.legacy()).map(LibManifest.LibFile::path).sorted().toList();
    }

    private static String entry(String file, java.util.Collection<String> values) {
        List<String> q = values.stream().map(v -> "\"" + v + "\"").toList();
        return "            Map.entry(\"" + file + "\", List.of(" + String.join(", ", q) + "))";
    }

    private static String sequence(java.util.Collection<String> values) {
        List<String> q = values.stream().map(LibManifestRules::quote).toList();
        return "Sequence{" + String.join(", ", q) + "}";
    }

    private static String quote(String s) {
        return "'" + s.replace("\\", "\\\\").replace("'", "\\'") + "'";
    }
}
