package com.example.acsl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * Manifesto da biblioteca B2ACSLLib (eixo E8a): cada declaração ({@code type}, {@code logic},
 * {@code predicate}, {@code axiom}, {@code lemma}, {@code admit lemma}) com genéricos, rótulos,
 * parâmetros, resultado, arquivo e bloco axiomatic, e as declarações que ela usa, resolvidas por tipo
 * ({@link AcslTyping}: {@code ran(f)} com {@code f : Relation<A,B>} é o {@code ran} de relação, não o de
 * lista). Gravado em {@code b2acsl/lib_manifest.json} por {@code make lib-manifest}; {@code
 * LibManifestTest} falha se o gravado não bater com a biblioteca.
 *
 * <p>Arquivos legados ou de teste da biblioteca ({@link #LEGACY}) entram no manifesto marcados e não
 * declaram símbolos: as suas declarações repetem as de outros arquivos com outra forma.
 */
public final class LibManifest {

    public static final String RESOURCE = "/b2acsl/lib_manifest.json";

    /** Arquivos da biblioteca que não fazem parte da sua API (versões antigas e testes). */
    static final Set<String> LEGACY = Set.of(
            "old_sequence.acsl",
            "sequence_test.acsl",
            "types_lemmas.acsl",
            "sequence_functions/mapping_functions.acsl");

    public enum Kind {
        TYPE("type"), LOGIC("logic"), PREDICATE("predicate"), AXIOM("axiom"), LEMMA("lemma"), ADMIT_LEMMA("admit lemma");

        public final String keyword;

        Kind(String keyword) {
            this.keyword = keyword;
        }

        static Kind of(String keyword) {
            for (Kind k : values()) if (k.keyword.equals(keyword)) return k;
            throw new IllegalArgumentException(keyword);
        }

        public boolean isSymbol() {
            return this == LOGIC || this == PREDICATE;
        }

        public boolean isProposition() {
            return this == AXIOM || this == LEMMA || this == ADMIT_LEMMA;
        }
    }

    public record Param(String type, String name) {}

    /**
     * Uma declaração. {@code id} = {@code arquivo#n} (n-ésima do arquivo); {@code result} = tipo de
     * retorno de {@code logic}, ou definição de {@code type} (nulo se abstrato); {@code reads} = a
     * cláusula {@code reads}; {@code defined} = tem corpo ({@code = ...}); {@code uses} = ids das
     * declarações usadas.
     */
    public record Decl(
            String id,
            Kind kind,
            String name,
            List<String> generics,
            List<String> labels,
            List<Param> params,
            String result,
            List<String> reads,
            boolean defined,
            String file,
            String axiomatic,
            List<String> uses) {

        /**
         * A declaração sem corpo, numa linha: {@code logic R f<A,B>(T1 p1, T2 p2) reads l;} ou
         * {@code predicate p<A>(T x);} (só para {@code logic}/{@code predicate}).
         */
        public String signature() {
            StringBuilder b = new StringBuilder(kind.keyword).append(' ');
            if (kind == Kind.LOGIC) b.append(result).append(' ');
            b.append(name);
            if (!labels.isEmpty()) b.append('{').append(String.join(",", labels)).append('}');
            if (!generics.isEmpty()) b.append('<').append(String.join(",", generics)).append('>');
            if (!params.isEmpty()) {
                b.append('(');
                for (int i = 0; i < params.size(); i++) {
                    if (i > 0) b.append(", ");
                    b.append(params.get(i).type()).append(' ').append(params.get(i).name());
                }
                b.append(')');
            }
            if (!reads.isEmpty()) b.append(" reads ").append(String.join(", ", reads));
            return b.append(';').toString();
        }
    }

    /** Um arquivo: includes explícitos (caminhos relativos à raiz) e se é legado. */
    public record LibFile(String path, List<String> includes, boolean legacy) {}

    private final Map<String, LibFile> files;
    private final List<Decl> decls;
    private final List<String> warnings;
    private final Map<String, Decl> byId = new LinkedHashMap<>();
    private final Map<String, List<Decl>> symbolsByName = new LinkedHashMap<>();

    private LibManifest(Map<String, LibFile> files, List<Decl> decls, List<String> warnings) {
        this.files = files;
        this.decls = decls;
        this.warnings = warnings;
        for (Decl d : decls) {
            byId.put(d.id(), d);
            if ((d.kind().isSymbol() || d.kind() == Kind.TYPE) && !files.get(d.file()).legacy()) {
                symbolsByName.computeIfAbsent(d.name(), k -> new ArrayList<>()).add(d);
            }
        }
    }

    public Map<String, LibFile> files() {
        return files;
    }

    public List<Decl> decls() {
        return decls;
    }

    /** Avisos da leitura (statement não reconhecido, corpo que não analisa, tipo não declarado). */
    public List<String> warnings() {
        return warnings;
    }

    public Decl decl(String id) {
        return byId.get(id);
    }

    /** Declarações {@code logic}/{@code predicate} de {@code name} (as sobrecargas), fora dos legados. */
    public List<Decl> overloads(String name) {
        return symbolsByName.getOrDefault(name, List.of()).stream().filter(d -> d.kind().isSymbol()).toList();
    }

    /** Nomes de {@code logic}/{@code predicate} da biblioteca (fora dos legados). */
    public Set<String> symbolNames() {
        Set<String> out = new LinkedHashSet<>();
        for (Map.Entry<String, List<Decl>> e : symbolsByName.entrySet()) {
            if (e.getValue().stream().anyMatch(d -> d.kind().isSymbol())) out.add(e.getKey());
        }
        return out;
    }

    /** Constantes da biblioteca: {@code logic} sem parâmetros ({@code NAT}, {@code BOOL}, {@code succ}). */
    public Set<String> constantNames() {
        Set<String> out = new LinkedHashSet<>();
        for (String n : symbolNames()) {
            if (overloads(n).stream().anyMatch(d -> d.kind() == Kind.LOGIC && d.params().isEmpty())) out.add(n);
        }
        return out;
    }

    /** Arquivos que declaram as sobrecargas de {@code name} (fora dos legados), na ordem dos caminhos. */
    public List<String> filesOf(String name) {
        Set<String> out = new LinkedHashSet<>();
        for (Decl d : overloads(name)) out.add(d.file());
        return List.copyOf(out);
    }

    private Map<String, Set<String>> fileDependencies;

    /**
     * Arquivos de que {@code file} depende: os {@code include} explícitos e os arquivos das declarações
     * que as suas usam (resolvidas por tipo), fora dos legados.
     */
    public Set<String> fileDependencies(String file) {
        if (fileDependencies == null) {
            Map<String, Set<String>> deps = new LinkedHashMap<>();
            for (LibFile f : files.values()) deps.put(f.path(), new LinkedHashSet<>(f.includes()));
            for (Decl d : decls) {
                for (String u : d.uses()) {
                    Decl target = byId.get(u);
                    if (target != null && !target.file().equals(d.file()) && !files.get(target.file()).legacy()) {
                        deps.get(d.file()).add(target.file());
                    }
                }
            }
            fileDependencies = deps;
        }
        return fileDependencies.getOrDefault(file, Set.of());
    }

    /** {@code file} e tudo de que depende, transitivamente (busca em largura). */
    public Set<String> fileClosure(String file) {
        Set<String> seen = new LinkedHashSet<>();
        java.util.ArrayDeque<String> queue = new java.util.ArrayDeque<>(List.of(file));
        while (!queue.isEmpty()) {
            String f = queue.removeFirst();
            if (!files.containsKey(f) || !seen.add(f)) continue;
            queue.addAll(fileDependencies(f));
        }
        return seen;
    }

    /** {@code file} e os arquivos que ele inclui, transitivamente (os que a cópia {@code import/} precisa). */
    public Set<String> includeClosure(String file) {
        Set<String> seen = new LinkedHashSet<>();
        java.util.ArrayDeque<String> queue = new java.util.ArrayDeque<>(List.of(file));
        while (!queue.isEmpty()) {
            String f = queue.removeFirst();
            if (!files.containsKey(f) || !seen.add(f)) continue;
            queue.addAll(files.get(f).includes());
        }
        return seen;
    }

    /** Arquivos de que as declarações de {@code file} usam algo (sem includes), fora dele e dos legados. */
    public Set<String> usedFiles(String file) {
        Set<String> out = new LinkedHashSet<>();
        for (Decl d : decls) {
            if (!d.file().equals(file)) continue;
            for (String u : d.uses()) {
                Decl t = byId.get(u);
                if (t != null && !t.file().equals(file) && !files.get(t.file()).legacy()) out.add(t.file());
            }
        }
        return out;
    }

    /**
     * Os {@code include} de uma especificação que precisa de {@code closure}: os arquivos que nenhum
     * outro do fecho inclui (os {@code *_axioms} entram pelo {@code include} do arquivo de funções),
     * cada um depois dos arquivos que as suas declarações e as dos arquivos que ele inclui usam;
     * empate pela ordem dos caminhos. Ciclo: {@link IllegalStateException} com os membros.
     */
    public List<String> includeOrder(Set<String> closure) {
        Set<String> included = new LinkedHashSet<>();
        for (String f : closure) {
            if (files.containsKey(f)) {
                for (String i : files.get(f).includes()) if (closure.contains(i) && !i.equals(f)) included.add(i);
            }
        }
        List<String> emitted = closure.stream().filter(f -> files.containsKey(f) && !included.contains(f)).sorted().toList();
        Map<String, Set<String>> owners = new LinkedHashMap<>();
        Map<String, Set<String>> bundle = new LinkedHashMap<>();
        for (String e : emitted) {
            Set<String> b = includeClosure(e);
            b.retainAll(closure);
            b.add(e);
            bundle.put(e, b);
            for (String x : b) owners.computeIfAbsent(x, k -> new LinkedHashSet<>()).add(e);
        }
        Map<String, Set<String>> deps = new LinkedHashMap<>();
        for (String e : emitted) {
            Set<String> d = new LinkedHashSet<>();
            for (String x : bundle.get(e)) {
                for (String y : usedFiles(x)) d.addAll(owners.getOrDefault(y, Set.of()));
            }
            d.remove(e);
            deps.put(e, d);
        }
        return topological(emitted, deps);
    }

    /**
     * Todos os arquivos da API (fora dos legados) na ordem de declaração: cada um depois dos que as
     * suas declarações usam e dos que o incluem; empate pela ordem dos caminhos.
     */
    public List<String> declarationOrder() {
        List<String> all = files.values().stream().filter(f -> !f.legacy()).map(LibFile::path).sorted().toList();
        Map<String, Set<String>> deps = new LinkedHashMap<>();
        for (String f : all) deps.put(f, new LinkedHashSet<>(usedFiles(f)));
        for (String f : all) {
            for (String i : files.get(f).includes()) {
                if (deps.containsKey(i) && !i.equals(f)) deps.get(i).add(f);
            }
        }
        return topological(all, deps);
    }

    /** Nomes dos blocos {@code axiomatic} da API, na {@link #declarationOrder}. */
    public List<String> axiomaticOrder() {
        List<String> out = new ArrayList<>();
        for (String f : declarationOrder()) {
            for (Decl d : decls) {
                if (d.file().equals(f) && d.axiomatic() != null && !out.contains(d.axiomatic())) out.add(d.axiomatic());
            }
        }
        return out;
    }

    /** Ordem topológica de {@code nodes} ({@code deps}: nó → os que vêm antes), empate pela ordem dos caminhos. */
    private static List<String> topological(List<String> nodes, Map<String, Set<String>> deps) {
        Map<String, Integer> pending = new LinkedHashMap<>();
        Map<String, List<String>> users = new LinkedHashMap<>();
        for (String n : nodes) {
            Set<String> d = new LinkedHashSet<>(deps.getOrDefault(n, Set.of()));
            d.retainAll(nodes);
            d.remove(n);
            pending.put(n, d.size());
            for (String x : d) users.computeIfAbsent(x, k -> new ArrayList<>()).add(n);
        }
        java.util.PriorityQueue<String> ready = new java.util.PriorityQueue<>();
        for (String n : nodes) if (pending.get(n) == 0) ready.add(n);
        List<String> out = new ArrayList<>();
        while (!ready.isEmpty()) {
            String n = ready.poll();
            out.add(n);
            for (String u : users.getOrDefault(n, List.of())) {
                if (pending.merge(u, -1, Integer::sum) == 0) ready.add(u);
            }
        }
        if (out.size() < nodes.size()) {
            List<String> cycle = nodes.stream().filter(n -> !out.contains(n)).toList();
            throw new IllegalStateException("ciclo de dependência entre arquivos da biblioteca: " + cycle);
        }
        return out;
    }

    /** As assinaturas e sinônimos para {@link AcslTyping}. */
    public AcslTyping.Symbols typingSymbols() {
        Map<String, AcslType.Synonym> synonyms = new LinkedHashMap<>();
        for (List<Decl> ds : symbolsByName.values()) {
            for (Decl d : ds) {
                if (d.kind() == Kind.TYPE && d.result() != null) {
                    synonyms.putIfAbsent(d.name(), new AcslType.Synonym(
                            d.name(), d.generics(), AcslType.parse(d.result(), d.generics())));
                }
            }
        }
        Map<String, List<AcslTyping.Signature>> signatures = new LinkedHashMap<>();
        return new AcslTyping.Symbols() {
            @Override
            public List<AcslTyping.Signature> overloads(String name) {
                return signatures.computeIfAbsent(name, n -> LibManifest.this.overloads(n).stream()
                        .map(LibManifest::signature).toList());
            }

            @Override
            public AcslType.Synonyms synonyms() {
                return synonyms::get;
            }
        };
    }

    /** Assinatura tipada de uma declaração {@code logic}/{@code predicate} ({@code origin} = o id). */
    public static AcslTyping.Signature signature(Decl d) {
        List<AcslType> params = new ArrayList<>();
        for (Param p : d.params()) params.add(AcslType.parse(p.type(), d.generics()));
        AcslType result = d.kind() == Kind.LOGIC ? AcslType.parse(d.result(), d.generics()) : null;
        return new AcslTyping.Signature(d.name(), d.generics(), params, result, d.id());
    }

    // ---- leitura da biblioteca ----------------------------------------------------------------

    /** Lê todos os {@code .acsl} sob {@code root}. */
    public static LibManifest scan(Path root) throws IOException {
        Map<String, String> texts = new TreeMap<>();
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : walk.filter(x -> x.toString().endsWith(".acsl")).toList()) {
                texts.put(root.relativize(p).toString().replace('\\', '/'), Files.readString(p, StandardCharsets.UTF_8));
            }
        }
        return scan(texts);
    }

    /**
     * {@code texts}: caminho relativo → conteúdo. Um arquivo que declara com um tipo não declarado
     * (function_functions/array_to_function.acsl: {@code Function_integer_boolean}) fica fora da API,
     * como os legados: as suas declarações não resolvem chamadas.
     */
    static LibManifest scan(Map<String, String> texts) {
        LibManifest first = scan(texts, Set.of());
        Set<String> broken = new LinkedHashSet<>();
        for (String w : first.warnings()) {
            if (w.contains(": tipo não declarado ")) broken.add(w.substring(0, w.indexOf(": tipo não declarado ")));
        }
        return broken.isEmpty() ? first : scan(texts, broken);
    }

    private static LibManifest scan(Map<String, String> texts, Set<String> broken) {
        List<String> warnings = new ArrayList<>();
        Map<String, LibFile> files = new LinkedHashMap<>();
        List<Decl> raw = new ArrayList<>();
        Map<String, String> bodies = new LinkedHashMap<>();
        for (Map.Entry<String, String> f : new TreeMap<>(texts).entrySet()) {
            String path = f.getKey();
            List<String> includes = new ArrayList<>();
            int n = 0;
            for (AcslStatements.Statement st : AcslStatements.statements(f.getValue())) {
                String text = stripComments(st.text()).strip();
                if (text.isEmpty()) continue;
                String first = AcslStatements.wordAt(text, 0);
                String id = path + "#" + n;
                try {
                    if ("include".equals(first)) {
                        includes.add(includePath(path, text));
                        continue;
                    }
                    if ("type".equals(first)) {
                        AcslParser.TypeDeclaration t = AcslParser.typeDeclaration(text);
                        raw.add(new Decl(id, Kind.TYPE, t.name(), t.generics(), List.of(), List.of(),
                                t.definition() == null ? null : canonical(t.definition(), t.generics()), List.of(),
                                t.definition() != null, path, st.axiomatic(), List.of()));
                    } else if ("logic".equals(first) || "predicate".equals(first)) {
                        AcslParser.Header h = AcslParser.header(text);
                        List<Param> params = new ArrayList<>();
                        for (Expr.Decl p : h.params()) params.add(new Param(canonical(p.type(), h.generics()), p.name()));
                        raw.add(new Decl(id, Kind.of(h.keyword()), h.name(), h.generics(), h.labels(), params,
                                h.type() == null ? null : canonical(h.type(), h.generics()), h.reads(),
                                h.bodyOffset() >= 0, path, st.axiomatic(), List.of()));
                        if (h.bodyOffset() >= 0) bodies.put(id, text.substring(h.bodyOffset()));
                    } else if ("axiom".equals(first) || "lemma".equals(first) || "admit".equals(first)) {
                        AcslParser.Proposition pr = AcslParser.proposition(text);
                        raw.add(new Decl(id, Kind.of(pr.keyword()), pr.name(), pr.generics(), pr.labels(), List.of(),
                                null, List.of(), true, path, st.axiomatic(), List.of()));
                        bodies.put(id, text.substring(pr.bodyOffset()));
                    } else {
                        warnings.add(path + ": statement não reconhecido: " + abbreviate(text));
                        continue;
                    }
                    n++;
                } catch (RuntimeException e) {
                    warnings.add(path + ": " + e.getMessage() + ": " + abbreviate(text));
                }
            }
            files.put(path, new LibFile(path, includes, LEGACY.contains(path) || broken.contains(path)));
        }
        for (String b : broken) warnings.add(b + ": fora da API (declara com tipo não declarado)");
        LibManifest bare = new LibManifest(files, raw, warnings);
        AcslTyping.Symbols symbols = bare.typingSymbols();
        List<Decl> withUses = new ArrayList<>();
        for (Decl d : raw) withUses.add(withUses(d, bodies.get(d.id()), bare, symbols, warnings));
        return new LibManifest(files, withUses, warnings);
    }

    /** {@code d} com as declarações que usa: tipos da assinatura e, no corpo, chamadas e tipos. */
    private static Decl withUses(Decl d, String body, LibManifest m, AcslTyping.Symbols symbols, List<String> warnings) {
        Set<String> uses = new LinkedHashSet<>();
        for (Param p : d.params()) typeUses(p.type(), d.generics(), m, uses, d, warnings);
        if (d.result() != null) typeUses(d.result(), d.generics(), m, uses, d, warnings);
        if (body != null && !m.files().get(d.file()).legacy()) {
            try {
                Expr e = AcslParser.parse(body);
                collectTypeUses(e, d, m, uses, warnings);
                Map<String, AcslType> env = new LinkedHashMap<>();
                for (Param p : d.params()) env.put(p.name(), AcslType.parse(p.type(), d.generics()));
                for (AcslTyping.Resolution r : AcslTyping.resolve(e, env, d.generics(), symbols)) {
                    if (r.candidates().isEmpty() && !symbols.overloads(r.call().op).isEmpty()) {
                        warnings.add(d.file() + ": em " + d.name() + ", nenhuma declaração de " + r.call().op
                                + " serve para " + abbreviate(r.call().print()));
                    }
                    for (AcslTyping.Signature s : r.candidates()) uses.add((String) s.origin());
                }
            } catch (RuntimeException ex) {
                warnings.add(d.file() + ": corpo de " + d.name() + " não analisa (" + ex.getMessage() + ")");
            }
        }
        uses.remove(d.id());
        return new Decl(d.id(), d.kind(), d.name(), d.generics(), d.labels(), d.params(), d.result(), d.reads(),
                d.defined(), d.file(), d.axiomatic(), List.copyOf(uses));
    }

    private static void collectTypeUses(Expr e, Decl d, LibManifest m, Set<String> uses, List<String> warnings) {
        if (e.kind == Expr.Kind.BINDER) {
            for (Expr.Decl b : e.decls) typeUses(b.type(), d.generics(), m, uses, d, warnings);
        } else if (e.kind == Expr.Kind.CAST) {
            typeUses(e.op, d.generics(), m, uses, d, warnings);
        }
        for (Expr a : e.args) collectTypeUses(a, d, m, uses, warnings);
    }

    /** Os {@code type} da biblioteca nomeados em {@code type}; nome desconhecido fora dos builtins: aviso. */
    private static void typeUses(String type, List<String> generics, LibManifest m, Set<String> uses, Decl d,
            List<String> warnings) {
        AcslType t;
        try {
            t = AcslType.parse(type, generics);
        } catch (RuntimeException ex) {
            warnings.add(d.file() + ": tipo '" + type + "' de " + d.name() + " não analisa");
            return;
        }
        t.map(x -> {
            if (x instanceof AcslType.Named n && !isBuiltinType(n.name())) {
                List<Decl> ts = m.symbolsByName.getOrDefault(n.name(), List.of()).stream()
                        .filter(k -> k.kind() == Kind.TYPE).toList();
                if (ts.isEmpty() && !m.files().get(d.file()).legacy()) {
                    warnings.add(d.file() + ": tipo não declarado '" + n.name() + "' em " + d.name());
                }
                for (Decl k : ts) uses.add(k.id());
            }
            return null;
        });
    }

    private static boolean isBuiltinType(String name) {
        return Set.of("integer", "real", "boolean", "\\list", "void").contains(name)
                || AcslType.C_INTEGRAL.contains(name)
                || Set.of("float", "double").contains(name);
    }

    private static String canonical(String type, List<String> generics) {
        return AcslType.parse(type, generics).print();
    }

    private static String includePath(String from, String statement) {
        int q1 = statement.indexOf('"');
        int q2 = statement.lastIndexOf('"');
        if (q1 < 0 || q2 <= q1) throw new IllegalArgumentException("include sem caminho");
        Path base = Path.of(from).getParent();
        Path target = (base == null ? Path.of("") : base).resolve(statement.substring(q1 + 1, q2)).normalize();
        return target.toString().replace('\\', '/');
    }

    private static String stripComments(String s) {
        return s.replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("//[^\\n]*", "");
    }

    private static String abbreviate(String s) {
        String one = s.replaceAll("\\s+", " ");
        return one.length() > 80 ? one.substring(0, 80) + "…" : one;
    }

    // ---- JSON ---------------------------------------------------------------------------------

    private static volatile LibManifest loaded;

    /** O manifesto gravado no classpath ({@link #RESOURCE}). */
    public static LibManifest load() {
        LibManifest m = loaded;
        if (m != null) return m;
        synchronized (LibManifest.class) {
            if (loaded == null) {
                try (InputStream in = LibManifest.class.getResourceAsStream(RESOURCE)) {
                    if (in == null) throw new IllegalStateException("recurso " + RESOURCE + " ausente (make lib-manifest)");
                    loaded = fromJson(new String(in.readAllBytes(), StandardCharsets.UTF_8));
                } catch (IOException e) {
                    throw new IllegalStateException("recurso " + RESOURCE + " ilegível", e);
                }
            }
            return loaded;
        }
    }

    public String toJson() {
        ObjectMapper om = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
        ObjectNode root = om.createObjectNode();
        ObjectNode fs = root.putObject("files");
        for (LibFile f : files.values()) {
            ObjectNode o = fs.putObject(f.path());
            strings(o.putArray("includes"), f.includes());
            if (f.legacy()) o.put("legacy", true);
        }
        ArrayNode ds = root.putArray("declarations");
        for (Decl d : decls) {
            ObjectNode o = ds.addObject();
            o.put("id", d.id());
            o.put("kind", d.kind().keyword);
            o.put("name", d.name());
            if (!d.generics().isEmpty()) strings(o.putArray("generics"), d.generics());
            if (!d.labels().isEmpty()) strings(o.putArray("labels"), d.labels());
            if (!d.params().isEmpty()) {
                ArrayNode ps = o.putArray("params");
                for (Param p : d.params()) ps.addObject().put("type", p.type()).put("name", p.name());
            }
            if (d.result() != null) o.put("result", d.result());
            if (!d.reads().isEmpty()) strings(o.putArray("reads"), d.reads());
            if (d.defined()) o.put("defined", true);
            if (d.axiomatic() != null) o.put("axiomatic", d.axiomatic());
            if (!d.uses().isEmpty()) strings(o.putArray("uses"), d.uses());
        }
        strings(root.putArray("warnings"), warnings);
        try {
            return om.writeValueAsString(root) + "\n";
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public static LibManifest fromJson(String json) throws IOException {
        JsonNode root = new ObjectMapper().readTree(json);
        Map<String, LibFile> files = new LinkedHashMap<>();
        root.path("files").fields().forEachRemaining(e -> files.put(e.getKey(), new LibFile(
                e.getKey(), strings(e.getValue().path("includes")), e.getValue().path("legacy").asBoolean(false))));
        List<Decl> decls = new ArrayList<>();
        for (JsonNode o : root.path("declarations")) {
            List<Param> params = new ArrayList<>();
            for (JsonNode p : o.path("params")) params.add(new Param(p.path("type").asText(), p.path("name").asText()));
            String id = o.path("id").asText();
            decls.add(new Decl(id, Kind.of(o.path("kind").asText()), o.path("name").asText(),
                    strings(o.path("generics")), strings(o.path("labels")), params,
                    o.hasNonNull("result") ? o.path("result").asText() : null, strings(o.path("reads")),
                    o.path("defined").asBoolean(false),
                    id.substring(0, id.lastIndexOf('#')), o.hasNonNull("axiomatic") ? o.path("axiomatic").asText() : null,
                    strings(o.path("uses"))));
        }
        return new LibManifest(files, decls, strings(root.path("warnings")));
    }

    private static void strings(ArrayNode into, Collection<String> values) {
        for (String v : values) into.add(v);
    }

    private static List<String> strings(JsonNode array) {
        List<String> out = new ArrayList<>();
        for (JsonNode x : array) out.add(x.asText());
        return out;
    }

    /** {@code LibManifest RAIZ_DA_LIB SAIDA.json}: grava o manifesto (alvo {@code make lib-manifest}). */
    public static void main(String[] args) throws IOException {
        if (args.length != 2) {
            System.err.println("uso: LibManifest RAIZ_DA_LIB SAIDA.json");
            System.exit(2);
        }
        LibManifest m = scan(Path.of(args[0]));
        Files.writeString(Path.of(args[1]), m.toJson(), StandardCharsets.UTF_8);
        for (String w : m.warnings()) System.err.println("[lib-manifest] AVISO: " + w);
        System.err.println("[lib-manifest] " + m.decls().size() + " declarações em " + m.files().size() + " arquivos");
    }
}
