package com.example;

import com.example.acsl.AcslParser;
import com.example.acsl.AcslStatements;
import com.example.acsl.AcslType;
import com.example.acsl.AcslTyping;
import com.example.acsl.Expr;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Instanciação da biblioteca polimórfica no {@code merged_code.c} (eixo E8c). O WP não aceita a
 * biblioteca genérica depois do round-trip do {@code -acsl-import} (o printer do Frama-C tira o
 * cast de {@code (integer)a[i]} e o re-parse infere {@code int} num genérico), então cada
 * declaração genérica usada é trocada pelas suas instâncias concretas, com o mesmo nome
 * (sobrecarga).
 *
 * <p>As instâncias saem das chamadas, por unificação, até o ponto fixo:
 *
 * <ol>
 *   <li>Raízes: todo texto não genérico (contratos, anotações de laço, blocos da máquina,
 *       declarações e axiomas concretos). Cada chamada é tipada pelas declarações do próprio
 *       merged code ({@link AcslTyping}); os nomes C valem pelo seu tipo C (globais, parâmetros e
 *       locais da função a que a anotação pertence). A substituição da assinatura que serve é uma
 *       instância pedida; o corpo de uma declaração instanciada pede as suas.
 *   <li>Axiomas genéricos: um axioma é instanciado com σ quando uma chamada dele que fixa todos os
 *       seus genéricos tem instância com σ. σ só usa tipos que aparecem na parte não genérica (os
 *       tipos pedidos no passo 1 e as suas componentes): isso garante o fim.
 *   <li>Lemas: só entram com as instâncias que já existem (nunca pedem novas).
 * </ol>
 *
 * Declaração genérica sem instância sai do texto; um bloco axiomatic que fica vazio sai inteiro.
 * Chamada que não se consegue instanciar (nenhuma assinatura serve, tipo indeterminado) é AVISO.
 *
 * <p>Por fim, cada uso fechado de um sinônimo de tipo genérico ({@code Relation<T1,T2>}, {@code
 * Function<T1,T2>}) vira um alias monomórfico ({@code Relation_T1_T2}) declarado no lugar do
 * sinônimo genérico: o WP prova bem menos com o sinônimo polimórfico (knockout: cv_rel 17 → 12, P10
 * 184 → 136 provados).
 */
final class LibInstantiator {

    /** Limite de instâncias: acima disto a instanciação não está terminando. */
    private static final int LIMIT = 50_000;

    private static final Pattern WORD = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    private static final Set<String> PREDICATE_CLAUSES = Set.of(
            "requires", "ensures", "assumes", "invariant", "assert", "decreases", "terminates", "variant",
            "exits", "breaks", "continues", "returns");
    private static final Set<String> CLAUSE_PREFIXES = Set.of("check", "admit", "loop");
    private static final Set<String> PROPOSITIONS = Set.of("axiom", "lemma", "admit lemma", "check lemma");
    private static final Set<String> BUILTIN_TYPES = Set.of("integer", "real", "boolean", "\\list", "float", "double");

    private LibInstantiator() {}

    /** O texto instanciado e os avisos. */
    record Result(String text, List<String> warnings) {}

    /** Instancia {@code mergedC} no lugar; avisos no stderr. */
    static void instantiate(Path mergedC) throws IOException {
        if (!Files.isRegularFile(mergedC)) return;
        Result r = instantiate(Files.readString(mergedC, StandardCharsets.UTF_8));
        for (String w : r.warnings()) System.err.println("AVISO: " + mergedC.getFileName() + ": " + w);
        Files.writeString(mergedC, r.text(), StandardCharsets.UTF_8);
    }

    static Result instantiate(String text) {
        Result r = new Run(text).run();
        List<String> warnings = new ArrayList<>(r.warnings());
        String flat = new Synonyms(r.text(), warnings).flatten();
        return new Result(flat, List.copyOf(warnings));
    }

    /** {@code LibInstantiator ENTRADA SAIDA}: instancia um merged code já escrito (reexecução manual). */
    public static void main(String[] args) throws IOException {
        Result r = instantiate(Files.readString(Path.of(args[0]), StandardCharsets.UTF_8));
        for (String w : r.warnings()) System.err.println("AVISO: " + w);
        Files.writeString(Path.of(args[1]), r.text(), StandardCharsets.UTF_8);
    }

    // ---- estrutura do texto -------------------------------------------------------------------

    /** Comentário de anotação: {@code [from, to)} inteiro, conteúdo em {@code [contentFrom, contentTo)}. */
    private record Region(int from, int to, int contentFrom, int contentTo) {}

    /** Statement de uma anotação: {@code [from, to)} absoluto (com o {@code ;}), texto sem comentários nem {@code ;}. */
    private record Stmt(Region region, int from, int to, String text) {}

    /** Declaração lógica, axioma ou lema. */
    private static final class Decl {
        final Stmt st;
        final String keyword;
        final String name;
        final List<String> generics;
        final List<String> paramNames = new ArrayList<>();
        final List<AcslType> params = new ArrayList<>();
        final AcslType result;
        final String body;
        final LinkedHashMap<String, Map<String, AcslType>> instances = new LinkedHashMap<>();
        List<AcslTyping.Resolution> calls;
        List<AcslType> shapes;

        Decl(Stmt st, String keyword, String name, List<String> generics, AcslType result, String body) {
            this.st = st;
            this.keyword = keyword;
            this.name = name;
            this.generics = generics;
            this.result = result;
            this.body = body;
        }

        boolean isGeneric() {
            return !generics.isEmpty();
        }

        boolean isLemma() {
            return keyword.endsWith("lemma");
        }

        boolean isProposition() {
            return PROPOSITIONS.contains(keyword);
        }
    }

    /** Raiz: corpo de cláusula, de declaração ou de axioma concreto, com o ambiente dos seus nomes. */
    private record Root(String where, String body, Map<String, AcslType> env) {}

    /** Instância pedida (para processar o corpo e disparar axiomas). */
    private record Inst(Decl decl, Map<String, AcslType> sigma) {}

    /** Chamada de um axioma/lema que fixa todos os seus genéricos: {@code patterns} = σ da assinatura em termos deles. */
    private record Trigger(Decl prop, Map<String, AcslType> patterns) {}

    // ---- execução -----------------------------------------------------------------------------

    private static final class Run {
        final String text;
        final Set<String> warnings = new LinkedHashSet<>();
        final List<Region> regions = new ArrayList<>();
        final List<Stmt> stmts = new ArrayList<>();
        final Map<String, List<AcslTyping.Signature>> overloads = new HashMap<>();
        final Map<String, AcslType.Synonym> synonyms = new HashMap<>();
        final Map<Stmt, Decl> declOf = new HashMap<>();
        final List<Decl> generic = new ArrayList<>();
        final List<Decl> lemmas = new ArrayList<>();
        final List<Root> roots = new ArrayList<>();
        final Set<String> kept = new LinkedHashSet<>();
        final Set<String> genericNames = new LinkedHashSet<>();
        final Deque<Inst> work = new ArrayDeque<>();
        final List<Inst> all = new ArrayList<>();
        final Set<Decl> droppedLemmas = new LinkedHashSet<>();
        boolean phase1 = true;
        CScopes c;

        final AcslType.Synonyms syn = name -> synonyms.get(name);
        final AcslTyping.Symbols symbols = new AcslTyping.Symbols() {
            @Override
            public List<AcslTyping.Signature> overloads(String name) {
                return overloads.getOrDefault(name, List.of());
            }

            @Override
            public AcslType.Synonyms synonyms() {
                return syn;
            }
        };

        Run(String text) {
            this.text = text;
        }

        Result run() {
            findRegions();
            c = CScopes.of(text, regions);
            for (Region r : regions) readStatements(r);
            for (Stmt s : stmts) classify(s);
            for (Decl d : generic) if (!d.isProposition()) genericNames.add(d.name);
            if (generic.isEmpty()) return new Result(text, List.copyOf(warnings));
            // 1. raízes e corpos das declarações pedidas
            for (Root r : roots) {
                List<AcslTyping.Resolution> rs = resolve(r.where(), r.body(), r.env(), List.of());
                requests(rs, Map.of(), r.where());
            }
            drain();
            phase1 = false;
            // 2. axiomas genéricos, disparados pelas instâncias (tipos limitados a kept)
            Map<Decl, List<Trigger>> axiomTriggers = triggers(false);
            Deque<Inst> events = new ArrayDeque<>(all);
            while (!events.isEmpty()) {
                Inst ev = events.poll();
                int before = all.size();
                for (Trigger t : axiomTriggers.getOrDefault(ev.decl(), List.of())) {
                    Map<String, AcslType> b = match(t, ev.sigma());
                    if (b == null || !shapesKept(t.prop(), b)) continue;
                    if (t.prop().instances.putIfAbsent(key(t.prop(), b), b) == null) {
                        requests(calls(t.prop()), b, t.prop().name);
                    }
                }
                drain();
                // toda instância nova (do axioma e dos corpos) dispara os axiomas também
                events.addAll(all.subList(before, all.size()));
            }
            // 3. lemas: só com as instâncias que existem
            Map<Decl, List<Trigger>> lemmaTriggers = triggers(true);
            for (Decl l : lemmas) {
                if (!l.isGeneric()) {
                    if (!satisfied(calls(l), Map.of())) droppedLemmas.add(l);
                    continue;
                }
                for (Map.Entry<Decl, List<Trigger>> e : lemmaTriggers.entrySet()) {
                    for (Trigger t : e.getValue()) {
                        if (t.prop() != l) continue;
                        for (Map<String, AcslType> sigma : List.copyOf(e.getKey().instances.values())) {
                            Map<String, AcslType> b = match(t, sigma);
                            if (b == null || !shapesKept(l, b) || l.instances.containsKey(key(l, b))) continue;
                            if (satisfied(calls(l), b)) l.instances.put(key(l, b), b);
                        }
                    }
                }
            }
            return new Result(render(), List.copyOf(warnings));
        }

        // ---- leitura --------------------------------------------------------------------------

        void findRegions() {
            int i = 0;
            int n = text.length();
            while (i < n) {
                char ch = text.charAt(i);
                if (ch == '"' || ch == '\'') {
                    i = skipLiteral(text, i);
                } else if (text.startsWith("/*", i)) {
                    int end = text.indexOf("*/", i + 2);
                    end = end < 0 ? n : end + 2;
                    if (text.startsWith("/*@", i)) regions.add(new Region(i, end, i + 3, Math.max(i + 3, end - 2)));
                    i = end;
                } else if (text.startsWith("//", i)) {
                    int end = text.indexOf('\n', i);
                    end = end < 0 ? n : end;
                    if (text.startsWith("//@", i)) regions.add(new Region(i, end, i + 3, end));
                    i = end;
                } else {
                    i++;
                }
            }
        }

        void readStatements(Region r) {
            String content = text.substring(r.contentFrom(), r.contentTo());
            AcslStatements.walk(content, new AcslStatements.Visitor() {
                @Override
                public void text(int from, int to) {}

                @Override
                public void axiomaticOpen(String name, int from, int bodyFrom) {}

                @Override
                public void axiomaticClose(int at) {}

                @Override
                public void label(int from, int to) {}

                @Override
                public void statement(int from, int to, boolean inAxiomatic) {
                    String t = stripComments(content.substring(from, to)).strip();
                    if (t.endsWith(";")) t = t.substring(0, t.length() - 1).strip();
                    if (!t.isEmpty()) stmts.add(new Stmt(r, r.contentFrom() + from, r.contentFrom() + to, t));
                }
            });
        }

        void classify(Stmt s) {
            String t = s.text();
            String first = firstWord(t);
            if (first == null) return;
            try {
                switch (first) {
                    case "type" -> {
                        AcslParser.TypeDeclaration td = AcslParser.typeDeclaration(t);
                        if (td.definition() != null) {
                            synonyms.put(td.name(), new AcslType.Synonym(td.name(), td.generics(),
                                    AcslType.parse(td.definition(), td.generics())));
                        }
                        return;
                    }
                    case "logic", "predicate" -> {
                        logicDecl(s, AcslParser.header(t));
                        return;
                    }
                    case "axiom", "lemma", "admit", "check" -> {
                        if (proposition(s)) return;
                    }
                    default -> {}
                }
            } catch (RuntimeException ex) {
                if (mentionsGeneric(t)) warn("declaração não analisa (" + ex.getMessage() + "): " + abbreviate(t));
                return;
            }
            clause(s);
        }

        void logicDecl(Stmt s, AcslParser.Header h) {
            AcslType result = h.type() == null ? null : AcslType.parse(h.type(), h.generics());
            String body = h.bodyOffset() >= 0 ? s.text().substring(h.bodyOffset()) : null;
            Decl d = new Decl(s, h.keyword(), h.name(), List.copyOf(h.generics()), result, body);
            for (Expr.Decl p : h.params()) {
                d.paramNames.add(p.name());
                d.params.add(AcslType.parse(p.type(), h.generics()));
            }
            declOf.put(s, d);
            overloads.computeIfAbsent(d.name, k -> new ArrayList<>())
                    .add(new AcslTyping.Signature(d.name, d.generics, d.params, d.result, d));
            if (d.isGeneric()) {
                generic.add(d);
                return;
            }
            for (AcslType p : d.params) keep(p);
            if (result != null) keep(result);
            if (body != null) {
                Map<String, AcslType> env = new LinkedHashMap<>(c.globals());
                for (int i = 0; i < d.params.size(); i++) env.put(d.paramNames.get(i), d.params.get(i));
                roots.add(new Root(d.name, body, env));
            }
        }

        /** {@code false} se não é axioma/lema (então é cláusula: {@code admit P;}, {@code check P;}). */
        boolean proposition(Stmt s) {
            AcslParser.Proposition p;
            try {
                p = AcslParser.proposition(s.text());
            } catch (RuntimeException ex) {
                return false;
            }
            Decl d = new Decl(s, p.keyword(), p.name(), List.copyOf(p.generics()), null, s.text().substring(p.bodyOffset()));
            declOf.put(s, d);
            if (d.isLemma()) {
                lemmas.add(d);
                if (d.isGeneric()) generic.add(d);
            } else if (d.isGeneric()) {
                generic.add(d);
            } else {
                roots.add(new Root(d.name, d.body, new LinkedHashMap<>(c.globals())));
            }
            return true;
        }

        /** Cláusula com predicado ou termo: {@code requires}, {@code loop invariant}, {@code assert}… */
        void clause(Stmt s) {
            String t = s.text();
            int i = 0;
            while (true) {
                Matcher m = WORD.matcher(t);
                if (!m.find(i) || m.start() != skipSpace(t, i)) return;
                String w = m.group();
                if (w.equals("behavior") || w.equals("for")) {
                    int colon = t.indexOf(':', m.end());
                    if (colon < 0) return;
                    i = colon + 1;
                } else if (CLAUSE_PREFIXES.contains(w)) {
                    i = m.end();
                } else if (PREDICATE_CLAUSES.contains(w)) {
                    String body = t.substring(m.end()).strip();
                    if (!body.isEmpty()) roots.add(new Root(abbreviate(t), body, c.envAt(s.from())));
                    return;
                } else {
                    return;
                }
            }
        }

        // ---- tipagem e pedidos ----------------------------------------------------------------

        List<AcslTyping.Resolution> resolve(String where, String body, Map<String, AcslType> env, List<String> generics) {
            try {
                return AcslTyping.resolve(AcslParser.parse(body), env, generics, symbols);
            } catch (RuntimeException ex) {
                if (mentionsGeneric(body)) warn(where + ": não analisa (" + ex.getMessage() + "): " + abbreviate(body));
                return List.of();
            }
        }

        /** Chamadas do corpo de uma declaração genérica ou proposição, com os genéricos rígidos. */
        List<AcslTyping.Resolution> calls(Decl d) {
            if (d.calls == null) {
                Map<String, AcslType> env = new LinkedHashMap<>();
                for (int i = 0; i < d.params.size(); i++) env.put(d.paramNames.get(i), d.params.get(i));
                if (!d.isGeneric() && d.isLemma()) env.putAll(c.globals());
                d.calls = d.body == null ? List.of() : resolve(d.name, d.body, env, d.generics);
            }
            return d.calls;
        }

        void requests(List<AcslTyping.Resolution> rs, Map<String, AcslType> outer, String where) {
            for (AcslTyping.Resolution r : rs) {
                List<AcslTyping.Signature> cands = r.candidates();
                if (cands.isEmpty()) {
                    if (genericNames.contains(r.call().op)) {
                        warn(where + ": nenhuma declaração de " + r.call().op + " serve para " + abbreviate(r.call().print()));
                    }
                    continue;
                }
                boolean anyGeneric = false;
                int made = 0;
                for (int i = 0; i < cands.size(); i++) {
                    AcslTyping.Signature s = cands.get(i);
                    if (s.generics().isEmpty()) continue;
                    anyGeneric = true;
                    Map<String, AcslType> sigma = ground(s, r.substitutions().get(i), outer);
                    if (sigma == null) continue;
                    request((Decl) s.origin(), sigma);
                    made++;
                }
                if (anyGeneric && made == 0) {
                    warn(where + ": instância de " + r.call().op + " indeterminada em " + abbreviate(r.call().print()));
                }
            }
        }

        void request(Decl d, Map<String, AcslType> sigma) {
            String k = key(d, sigma);
            if (d.instances.containsKey(k)) return;
            d.instances.put(k, sigma);
            if (phase1) {
                for (AcslType t : sigma.values()) keep(t);
                for (AcslType p : d.params) keep(p.substitute(sigma));
                if (d.result != null) keep(d.result.substitute(sigma));
            }
            Inst inst = new Inst(d, sigma);
            work.add(inst);
            all.add(inst);
            if (all.size() > LIMIT) {
                throw new IllegalStateException("instanciação da biblioteca não termina (mais de " + LIMIT
                        + " instâncias; última: " + d.name + " " + k + ")");
            }
        }

        void drain() {
            while (!work.isEmpty()) {
                Inst w = work.poll();
                requests(calls(w.decl()), w.sigma(), w.decl().name);
            }
        }

        /** σ de {@code s} em tipos fechados (sinônimos expandidos), ou {@code null} se algum genérico fica aberto. */
        Map<String, AcslType> ground(AcslTyping.Signature s, Map<String, AcslType> subst, Map<String, AcslType> outer) {
            Map<String, AcslType> out = new LinkedHashMap<>();
            for (String g : s.generics()) {
                AcslType t = subst.get(g);
                if (t == null) return null;
                t = syn.expand(t.substitute(outer).logical());
                if (!t.isGround() || hasUnknown(t)) return null;
                out.put(g, t);
            }
            return out;
        }

        /** Gatilhos dos axiomas ({@code lemmas = false}) ou dos lemas genéricos, por declaração chamada. */
        Map<Decl, List<Trigger>> triggers(boolean lemmasOnly) {
            Map<Decl, List<Trigger>> out = new LinkedHashMap<>();
            for (Decl p : generic) {
                if (!p.isProposition() || p.isLemma() != lemmasOnly) continue;
                boolean any = false;
                for (AcslTyping.Resolution r : calls(p)) {
                    if (r.candidates().size() != 1 || r.candidates().get(0).generics().isEmpty()) continue;
                    AcslTyping.Signature s = r.candidates().get(0);
                    Map<String, AcslType> patterns = r.substitutions().get(0);
                    Set<String> covered = new LinkedHashSet<>();
                    boolean unknown = false;
                    for (String g : s.generics()) {
                        AcslType t = patterns.get(g);
                        if (t == null || hasUnknown(t)) {
                            unknown = true;
                            break;
                        }
                        covered.addAll(t.vars());
                    }
                    if (unknown || !covered.containsAll(p.generics)) continue;
                    out.computeIfAbsent((Decl) s.origin(), k -> new ArrayList<>()).add(new Trigger(p, patterns));
                    any = true;
                }
                if (!any && !lemmasOnly) {
                    warn(p.name + ": nenhuma chamada fixa todos os genéricos " + p.generics + "; axioma nunca instanciado");
                }
            }
            return out;
        }

        /** Genéricos da proposição de {@code t} que tornam a chamada igual à instância {@code sigma}. */
        Map<String, AcslType> match(Trigger t, Map<String, AcslType> sigma) {
            Map<String, AcslType> b = new LinkedHashMap<>();
            for (Map.Entry<String, AcslType> e : t.patterns().entrySet()) {
                AcslType actual = sigma.get(e.getKey());
                if (actual == null) return null;
                b = AcslType.unify(e.getValue(), actual, b, syn);
                if (b == null) return null;
            }
            for (String g : t.prop().generics) {
                AcslType v = b.get(g);
                if (v == null) return null;
                v = syn.expand(v);
                if (!v.isGround() || hasUnknown(v)) return null;
                b.put(g, v);
            }
            Map<String, AcslType> out = new LinkedHashMap<>();
            for (String g : t.prop().generics) out.put(g, b.get(g));
            return out;
        }

        /** Toda chamada genérica de {@code rs} (com {@code outer}) já tem instância. */
        boolean satisfied(List<AcslTyping.Resolution> rs, Map<String, AcslType> outer) {
            for (AcslTyping.Resolution r : rs) {
                List<AcslTyping.Signature> cands = r.candidates();
                if (cands.isEmpty()) {
                    if (genericNames.contains(r.call().op)) return false;
                    continue;
                }
                if (cands.stream().allMatch(s -> s.generics().isEmpty())) continue;
                if (cands.size() != 1) return false;
                Map<String, AcslType> sigma = ground(cands.get(0), r.substitutions().get(0), outer);
                Decl d = (Decl) cands.get(0).origin();
                if (sigma == null || !d.instances.containsKey(key(d, sigma))) return false;
            }
            return true;
        }

        void keep(AcslType t) {
            AcslType e = syn.expand(t.logical());
            if (!e.isGround() || hasUnknown(e) || e instanceof AcslType.Pointer) return;
            if (!kept.add(print(e))) return;
            if (e instanceof AcslType.Named n) for (AcslType a : n.args()) keep(a);
        }

        /**
         * Toda tipo que a instância de {@code p} com {@code b} menciona (ligadores, parâmetros e
         * resultados das chamadas) é tipo da especificação ou componente de um: o universo de tipos é
         * finito, então a instanciação termina, e um axioma não introduz tipo que a especificação não usa.
         */
        boolean shapesKept(Decl p, Map<String, AcslType> b) {
            for (AcslType t : b.values()) if (!kept.contains(print(t))) return false;
            for (AcslType t : shapes(p)) {
                AcslType g = syn.expand(t.substitute(b).logical());
                if (!g.isGround() || hasUnknown(g) || g instanceof AcslType.Pointer) continue;
                if (!kept.contains(print(g))) return false;
            }
            return true;
        }

        /** Tipos (sobre os genéricos de {@code p}) dos ligadores e das chamadas de uma proposição. */
        List<AcslType> shapes(Decl p) {
            if (p.shapes == null) {
                List<AcslType> out = new ArrayList<>();
                for (AcslTyping.Resolution r : calls(p)) {
                    if (r.candidates().size() != 1) continue;
                    AcslTyping.Signature s = r.candidates().get(0);
                    Map<String, AcslType> full = new LinkedHashMap<>(r.substitutions().get(0));
                    for (String g : s.generics()) full.putIfAbsent(g, AcslTyping.UNKNOWN);
                    for (AcslType pt : s.params()) out.add(pt.substitute(full));
                    if (s.result() != null) out.add(s.result().substitute(full));
                }
                try {
                    binderTypes(AcslParser.parse(p.body), p.generics, out);
                } catch (RuntimeException ignored) {
                    // corpo que não analisa: sem chamadas também (calls vazio), nunca instanciado
                }
                p.shapes = out;
            }
            return p.shapes;
        }

        void binderTypes(Expr e, List<String> generics, List<AcslType> out) {
            if (e.kind == Expr.Kind.BINDER) {
                for (Expr.Decl d : e.decls) {
                    try {
                        out.add(AcslType.parse(d.type(), generics));
                    } catch (RuntimeException ignored) {
                        // tipo que não lê: não limita
                    }
                }
            }
            for (Expr a : e.args) binderTypes(a, generics, out);
        }

        boolean mentionsGeneric(String t) {
            Matcher m = WORD.matcher(t);
            while (m.find()) if (genericNames.contains(m.group())) return true;
            return false;
        }

        void warn(String w) {
            warnings.add(w);
        }

        // ---- escrita --------------------------------------------------------------------------

        String render() {
            StringBuilder out = new StringBuilder();
            int pos = 0;
            int si = 0;
            for (Region r : regions) {
                StringBuilder content = new StringBuilder();
                int cpos = r.contentFrom();
                boolean changed = false;
                while (si < stmts.size() && stmts.get(si).region() == r) {
                    Stmt s = stmts.get(si++);
                    Decl d = declOf.get(s);
                    String replacement = null;
                    if (d != null && d.isGeneric()) {
                        replacement = instancesText(d);
                    } else if (d != null && droppedLemmas.contains(d)) {
                        replacement = "";
                    }
                    if (replacement == null) continue;
                    content.append(text, cpos, s.from()).append(replacement);
                    cpos = s.to();
                    changed = true;
                }
                if (!changed) continue;
                content.append(text, cpos, r.contentTo());
                out.append(text, pos, r.from());
                String inner = content.toString();
                if (inner.isBlank() || inner.strip().matches("axiomatic\\s+\\w+\\s*\\{\\s*\\}")) {
                    // bloco esvaziado: sai com a quebra de linha que o seguia
                    pos = r.to() < text.length() && text.charAt(r.to()) == '\n' ? r.to() + 1 : r.to();
                    continue;
                }
                out.append(text, r.from(), r.contentFrom()).append(inner).append(text, r.contentTo(), r.to());
                pos = r.to();
            }
            out.append(text, pos, text.length());
            return out.toString();
        }

        String instancesText(Decl d) {
            if (d.instances.isEmpty()) return "";
            String raw = text.substring(d.st.from(), d.st.to());
            boolean suffix = d.isProposition() && d.instances.size() > 1;
            List<String> parts = new ArrayList<>();
            for (Map<String, AcslType> sigma : d.instances.values()) parts.add(instanceText(d, raw, sigma, suffix));
            return String.join("\n" + indentOf(d.st.from()), parts);
        }

        String indentOf(int at) {
            int ls = text.lastIndexOf('\n', at - 1) + 1;
            int i = ls;
            while (i < at && (text.charAt(i) == ' ' || text.charAt(i) == '\t')) i++;
            return text.substring(ls, i);
        }

        String instanceText(Decl d, String raw, Map<String, AcslType> sigma, boolean suffix) {
            String t = raw;
            Matcher m = Pattern.compile("\\b" + Pattern.quote(d.name) + "\\s*(\\{[^}]*\\}\\s*)?<").matcher(t);
            if (m.find()) {
                int open = m.end() - 1;
                int close = matchingAngle(t, open);
                if (close > open) {
                    int nameEnd = m.start() + d.name.length();
                    String between = t.substring(nameEnd, open);
                    t = t.substring(0, nameEnd) + (suffix ? "_" + suffix(d, sigma) : "") + between + t.substring(close + 1);
                }
            }
            for (String g : d.generics) {
                t = t.replaceAll("(?<![\\w\\\\])" + Pattern.quote(g) + "(?!\\w)", Matcher.quoteReplacement(print(sigma.get(g))));
            }
            String prev;
            do {
                prev = t;
                t = t.replace(">>", "> >");
            } while (!t.equals(prev));
            return t;
        }

        String suffix(Decl d, Map<String, AcslType> sigma) {
            List<String> parts = new ArrayList<>();
            for (String g : d.generics) parts.add(identifier(print(sigma.get(g))));
            return String.join("_", parts);
        }
    }

    // ---- sinônimos genéricos achatados --------------------------------------------------------

    /**
     * Troca os usos fechados dos sinônimos de tipo genéricos ({@code type R<A,B> = D;}) por aliases
     * monomórficos {@code R_T1_T2} (nome pelos argumentos, de dentro para fora), declarados, em ordem
     * de dependência, no lugar do último sinônimo genérico; os sinônimos genéricos sem uso restante
     * saem. Um alias que já tem declaração no texto (tipos de tupla da máquina) não é redeclarado.
     */
    private static final class Synonyms {
        final String text;
        final List<String> warnings;
        final Map<String, AcslType.Synonym> generic = new LinkedHashMap<>();
        final Map<String, int[]> genericSpans = new LinkedHashMap<>();
        final Set<String> declared = new LinkedHashSet<>();
        final Map<String, String> aliases = new LinkedHashMap<>();

        Synonyms(String text, List<String> warnings) {
            this.text = text;
            this.warnings = warnings;
        }

        String flatten() {
            List<Region> regions = new ArrayList<>();
            Run scan = new Run(text);
            scan.findRegions();
            regions.addAll(scan.regions);
            for (Region r : regions) scan.readStatements(r);
            for (Stmt st : scan.stmts) {
                if (!"type".equals(firstWord(st.text()))) continue;
                try {
                    AcslParser.TypeDeclaration td = AcslParser.typeDeclaration(st.text());
                    if (!td.generics().isEmpty() && td.definition() != null) {
                        generic.put(td.name(), new AcslType.Synonym(td.name(), td.generics(),
                                AcslType.parse(td.definition(), td.generics())));
                        genericSpans.put(td.name(), new int[] {st.from(), st.to()});
                    } else {
                        declared.add(td.name());
                    }
                } catch (RuntimeException ex) {
                    warnings.add("declaração de tipo não analisa (" + ex.getMessage() + "): " + abbreviate(st.text()));
                }
            }
            if (generic.isEmpty()) return text;
            Pattern use = Pattern.compile("(?<![\\w\\\\])(" + String.join("|", generic.keySet()) + ")\\s*<");
            StringBuilder out = new StringBuilder();
            int pos = 0;
            boolean remaining = false;
            for (Region r : regions) {
                int from = r.contentFrom();
                int to = r.contentTo();
                out.append(text, pos, from);
                // os sinônimos genéricos ficam como estão (saem ou ficam no fim)
                int cursor = from;
                for (int[] span : sortedSpans()) {
                    if (span[0] < from || span[1] > to) continue;
                    out.append(replaceUses(text.substring(cursor, span[0]), use));
                    out.append(text, span[0], span[1]);
                    cursor = span[1];
                }
                String rest = replaceUses(text.substring(cursor, to), use);
                out.append(rest);
                pos = to;
            }
            out.append(text, pos, text.length());
            String flat = out.toString();
            // usos que sobraram (com genéricos): os sinônimos genéricos ficam
            String withoutDecls = flat;
            for (Map.Entry<String, int[]> e : genericSpans.entrySet()) {
                withoutDecls = withoutDecls.replace(text.substring(e.getValue()[0], e.getValue()[1]), "");
            }
            remaining = use.matcher(withoutDecls).find();
            return placeAliases(flat, remaining);
        }

        List<int[]> sortedSpans() {
            List<int[]> spans = new ArrayList<>(genericSpans.values());
            spans.sort((a, b) -> Integer.compare(a[0], b[0]));
            return spans;
        }

        /** Usos fechados de {@code use} em {@code s}, de dentro para fora. */
        String replaceUses(String s, Pattern use) {
            String cur = s;
            while (true) {
                Matcher m = use.matcher(cur);
                int bestStart = -1;
                int bestOpen = -1;
                while (m.find()) {
                    bestStart = m.start();
                    bestOpen = m.end() - 1;
                }
                if (bestStart < 0) return cur;
                // o último uso que abre é o mais interno (ou o último à direita)
                int close = matchingAngle(cur, bestOpen);
                if (close < 0) return cur;
                String typeText = cur.substring(bestStart, close + 1);
                String alias = alias(typeText);
                if (alias == null) {
                    // uso com genérico (resto de declaração genérica): fica, e o resto também
                    return replaceUses(cur.substring(0, bestStart), use) + cur.substring(bestStart);
                }
                cur = cur.substring(0, bestStart) + alias + cur.substring(close + 1);
            }
        }

        /** Nome do alias de {@code typeText} (registrado com a sua definição), ou {@code null} se não é fechado. */
        String alias(String typeText) {
            AcslType t;
            try {
                t = AcslType.parse(typeText, List.of());
            } catch (RuntimeException ex) {
                return null;
            }
            if (!(t instanceof AcslType.Named n)) return null;
            AcslType.Synonym g = generic.get(n.name());
            if (g == null || g.generics().size() != n.args().size()) return null;
            Map<String, AcslType> s = new LinkedHashMap<>();
            List<String> parts = new ArrayList<>();
            for (int i = 0; i < n.args().size(); i++) {
                AcslType a = n.args().get(i);
                if (isTypeVariable(a)) return null;
                s.put(g.generics().get(i), a);
                parts.add(identifier(print(a)));
            }
            String name = n.name() + "_" + String.join("_", parts);
            if (!aliases.containsKey(name)) {
                aliases.put(name, null);
                String def = print(g.definition().substitute(s));
                Pattern use = Pattern.compile("(?<![\\w\\\\])(" + String.join("|", generic.keySet()) + ")\\s*<");
                aliases.put(name, replaceUses(def, use));
            }
            return name;
        }

        /** Tem variável de tipo (folha que não é tipo declarado no texto, do ACSL ou do C). */
        boolean isTypeVariable(AcslType a) {
            boolean[] v = {false};
            a.map(x -> {
                if (x instanceof AcslType.Named n && n.args().isEmpty() && !declared.contains(n.name())
                        && !BUILTIN_TYPES.contains(n.name()) && !AcslType.C_INTEGRAL.contains(n.name())
                        && !aliases.containsKey(n.name())) {
                    v[0] = true;
                }
                return null;
            });
            return v[0];
        }

        /** Declara os aliases (em ordem de dependência) no lugar do último sinônimo genérico. */
        String placeAliases(String flat, boolean keepGeneric) {
            List<String> order = new ArrayList<>();
            Set<String> seen = new LinkedHashSet<>();
            for (String a : aliases.keySet()) visit(a, seen, order);
            String indent = "  ";
            StringBuilder decls = new StringBuilder();
            for (String a : order) {
                if (declared.contains(a)) continue;
                if (decls.length() > 0) decls.append('\n').append(indent);
                decls.append("type ").append(a).append(" = ").append(aliases.get(a)).append(" ;");
            }
            StringBuilder out = new StringBuilder(flat);
            List<int[]> mapped = mapSpans(flat, sortedSpans());
            for (int i = mapped.size() - 1; i >= 0; i--) {
                int[] sp = mapped.get(i);
                boolean isLast = i == mapped.size() - 1;
                String keep = keepGeneric ? out.substring(sp[0], sp[1]) : "";
                String repl = isLast ? (keep.isEmpty() ? decls.toString() : keep + "\n" + indent + decls) : keep;
                out.replace(sp[0], sp[1], repl);
            }
            return out.toString();
        }

        /** Posições das declarações genéricas no texto achatado (procuradas pelo texto original, na ordem). */
        List<int[]> mapSpans(String flat, List<int[]> spans) {
            List<int[]> out = new ArrayList<>();
            int from = 0;
            for (int[] sp : spans) {
                String decl = text.substring(sp[0], sp[1]);
                int at = flat.indexOf(decl, from);
                if (at < 0) throw new IllegalStateException("sinônimo genérico perdido: " + abbreviate(decl));
                out.add(new int[] {at, at + decl.length()});
                from = at + decl.length();
            }
            return out;
        }

        void visit(String a, Set<String> seen, List<String> order) {
            if (!seen.add(a)) return;
            String def = aliases.get(a);
            Matcher m = WORD.matcher(def == null ? "" : def);
            while (m.find()) if (aliases.containsKey(m.group()) && !m.group().equals(a)) visit(m.group(), seen, order);
            order.add(a);
        }
    }

    // ---- C: tipos dos nomes por escopo --------------------------------------------------------

    /**
     * Tipos dos nomes C do merged code: globais, e por função os parâmetros, os locais e o tipo de
     * {@code \result}. Uma anotação dentro do corpo de uma função, ou imediatamente antes do seu
     * cabeçalho (contrato), vê os nomes dela; as outras só os globais. Inteiros C (e enum, e
     * typedef de inteiro) ficam com o tipo C ({@link AcslType#logical} os lê como {@code integer});
     * struct e o resto, desconhecidos.
     */
    record CScopes(Map<String, AcslType> globals, List<Function> functions) {

        record Function(int headerFrom, int bodyFrom, int bodyTo, Map<String, AcslType> names) {}

        private static final Pattern TYPEDEF = Pattern.compile("(?m)^\\s*typedef\\s+([^;{}]+?)\\s+(\\w+)\\s*;");
        private static final Pattern HEADER = Pattern.compile(
                "(?m)^[ \\t]*((?:(?:static|extern|inline|const)\\s+)*[A-Za-z_][\\w \\t]*?[\\s*]+)(\\w+)\\s*\\(([^()]*)\\)\\s*(;|\\{)");
        private static final Pattern DECL = Pattern.compile(
                "(?m)^[ \\t]*((?:(?:static|extern|const|volatile|register)\\s+)*(?:(?:unsigned|signed|long|short|struct|enum|union)\\s+)*[A-Za-z_]\\w*)\\s*(\\**)\\s*([A-Za-z_]\\w*)\\s*((?:\\[[^\\]]*\\])*)\\s*(?:=[^;]*)?;");
        private static final Set<String> NOT_TYPES = Set.of(
                "return", "goto", "break", "continue", "case", "default", "else", "do", "sizeof", "typedef", "if",
                "while", "for", "switch");

        static CScopes of(String text, List<Region> regions) {
            char[] c = text.toCharArray();
            for (Region r : regions) for (int i = r.from(); i < r.to(); i++) if (c[i] != '\n') c[i] = ' ';
            blankComments(c);
            String code = new String(c);
            Map<String, String> typedefs = new HashMap<>();
            Matcher td = TYPEDEF.matcher(code);
            while (td.find()) typedefs.put(td.group(2), td.group(1).strip());
            List<Function> functions = new ArrayList<>();
            List<int[]> bodies = new ArrayList<>();
            Matcher h = HEADER.matcher(code);
            while (h.find()) {
                String ret = h.group(1).strip();
                if (NOT_TYPES.contains(firstWordOf(ret)) || ret.startsWith("typedef")) continue;
                Map<String, AcslType> names = new LinkedHashMap<>();
                for (String p : h.group(3).split(",")) {
                    Matcher pm = Pattern.compile("^\\s*(.*?)\\s*(\\**)\\s*(\\w+)\\s*((?:\\[[^\\]]*\\])*)\\s*$").matcher(p);
                    if (!pm.matches() || pm.group(1).isBlank()) continue;
                    names.put(pm.group(3), cType(pm.group(1), pm.group(2).length() + count(pm.group(4), '['), typedefs));
                }
                String retStars = ret.replaceAll("[^*]", "");
                AcslType rt = cType(ret.replace("*", " ").strip(), retStars.length(), typedefs);
                if (!ret.replace("*", "").strip().equals("void")) names.put("\\result", rt);
                int bodyFrom = -1;
                int bodyTo = -1;
                if (h.group(4).equals("{")) {
                    bodyFrom = h.end() - 1;
                    bodyTo = matchingBrace(code, bodyFrom);
                    if (bodyTo < 0) bodyTo = code.length();
                    Matcher dm = DECL.matcher(code.substring(bodyFrom + 1, bodyTo));
                    while (dm.find()) {
                        if (NOT_TYPES.contains(firstWordOf(dm.group(1)))) continue;
                        names.putIfAbsent(dm.group(3), cType(dm.group(1), dm.group(2).length() + count(dm.group(4), '['), typedefs));
                    }
                    bodies.add(new int[] {bodyFrom, bodyTo});
                }
                functions.add(new Function(h.start(), bodyFrom, bodyTo, names));
            }
            // globais: declarações fora de corpos de função
            char[] g = code.toCharArray();
            for (int[] b : bodies) for (int i = b[0]; i <= Math.min(b[1], g.length - 1); i++) if (g[i] != '\n') g[i] = ' ';
            Map<String, AcslType> globals = new LinkedHashMap<>();
            Matcher dm = DECL.matcher(new String(g));
            while (dm.find()) {
                if (NOT_TYPES.contains(firstWordOf(dm.group(1)))) continue;
                globals.putIfAbsent(dm.group(3), cType(dm.group(1), dm.group(2).length() + count(dm.group(4), '['), typedefs));
            }
            return new CScopes(globals, functions);
        }

        /** Nomes vistos por uma anotação em {@code at}. */
        Map<String, AcslType> envAt(int at) {
            Map<String, AcslType> env = new LinkedHashMap<>(globals);
            Function owner = null;
            for (Function f : functions) {
                if (f.bodyFrom() >= 0 && f.bodyFrom() < at && at < f.bodyTo()) {
                    owner = f;
                    break;
                }
            }
            if (owner == null) {
                for (Function f : functions) {
                    if (f.headerFrom() >= at && (owner == null || f.headerFrom() < owner.headerFrom())) owner = f;
                }
            }
            if (owner != null) env.putAll(owner.names());
            return env;
        }

        private static AcslType cType(String base, int indirections, Map<String, String> typedefs) {
            String b = base.replaceAll("\\b(static|extern|const|volatile|register|inline)\\b", " ").replaceAll("\\s+", " ").strip();
            for (int guard = 0; guard < 10 && typedefs.containsKey(b); guard++) b = typedefs.get(b).replaceAll("\\s+", " ").strip();
            AcslType t;
            if (AcslType.C_INTEGRAL.contains(b) || b.startsWith("enum ") || b.equals("bool")) {
                t = AcslType.named("int");
            } else {
                t = AcslTyping.UNKNOWN;
            }
            for (int i = 0; i < indirections; i++) t = new AcslType.Pointer(t);
            return t;
        }

        private static void blankComments(char[] c) {
            int i = 0;
            while (i < c.length - 1) {
                if (c[i] == '"' || c[i] == '\'') {
                    i = skipLiteral(new String(c, i, Math.min(c.length - i, 4096)), 0) + i;
                } else if (c[i] == '/' && c[i + 1] == '*') {
                    int j = i;
                    while (j < c.length - 1 && !(c[j] == '*' && c[j + 1] == '/')) {
                        if (c[j] != '\n') c[j] = ' ';
                        j++;
                    }
                    if (j < c.length - 1) {
                        c[j] = ' ';
                        c[j + 1] = ' ';
                    }
                    i = j + 2;
                } else if (c[i] == '/' && c[i + 1] == '/') {
                    while (i < c.length && c[i] != '\n') c[i++] = ' ';
                } else if (c[i] == '#') {
                    // diretiva de pré-processador
                    while (i < c.length && c[i] != '\n') c[i++] = ' ';
                } else {
                    i++;
                }
            }
        }
    }

    // ---- utilitários --------------------------------------------------------------------------

    static String print(AcslType t) {
        if (t instanceof AcslType.Var v) return v.name();
        if (t instanceof AcslType.Pointer p) return print(p.target()) + " *";
        AcslType.Named n = (AcslType.Named) t;
        if (n.args().isEmpty()) return n.name();
        StringBuilder b = new StringBuilder(n.name()).append('<');
        for (int i = 0; i < n.args().size(); i++) {
            if (i > 0) b.append(", ");
            b.append(print(n.args().get(i)));
        }
        if (b.charAt(b.length() - 1) == '>') b.append(' ');
        return b.append('>').toString();
    }

    private static String identifier(String type) {
        return type.replace("\\list", "list").replace("\\", "").replaceAll("[<>]", "_")
                .replaceAll("[^A-Za-z0-9_]", "_").replaceAll("_+", "_").replaceAll("_$", "");
    }

    private static String key(Decl d, Map<String, AcslType> sigma) {
        List<String> parts = new ArrayList<>();
        for (String g : d.generics) parts.add(print(sigma.get(g)));
        return String.join(" | ", parts);
    }

    private static boolean hasUnknown(AcslType t) {
        boolean[] found = {false};
        t.map(x -> {
            if (x instanceof AcslType.Named n && n.name().equals("?")) found[0] = true;
            return null;
        });
        return found[0];
    }

    private static String firstWord(String t) {
        Matcher m = WORD.matcher(t);
        return m.lookingAt() ? m.group() : null;
    }

    private static String firstWordOf(String t) {
        String w = firstWord(t.strip());
        return w == null ? "" : w;
    }

    private static int skipSpace(String t, int i) {
        while (i < t.length() && Character.isWhitespace(t.charAt(i))) i++;
        return i;
    }

    private static int count(String s, char ch) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) == ch) n++;
        return n;
    }

    private static int skipLiteral(String t, int i) {
        char q = t.charAt(i);
        int j = i + 1;
        while (j < t.length() && t.charAt(j) != q && t.charAt(j) != '\n') {
            if (t.charAt(j) == '\\') j++;
            j++;
        }
        return Math.min(j + 1, t.length());
    }

    private static int matchingAngle(String t, int open) {
        int depth = 0;
        for (int i = open; i < t.length(); i++) {
            if (t.charAt(i) == '<') depth++;
            else if (t.charAt(i) == '>' && --depth == 0) return i;
        }
        return -1;
    }

    private static int matchingBrace(String t, int open) {
        int depth = 0;
        for (int i = open; i < t.length(); i++) {
            if (t.charAt(i) == '{') depth++;
            else if (t.charAt(i) == '}' && --depth == 0) return i;
        }
        return -1;
    }

    private static String stripComments(String s) {
        return s.replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("//[^\\n]*", "");
    }

    private static String abbreviate(String s) {
        String one = s.replaceAll("\\s+", " ").strip();
        return one.length() > 100 ? one.substring(0, 100) + "…" : one;
    }
}
