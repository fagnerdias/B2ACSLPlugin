package com.example.acsl;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * As declarações da biblioteca que um texto ACSL gerado usa (eixo E8b): cada tipo ({@code Set}), cada chamada {@code f(..)} de
 * um símbolo do {@link LibManifest} e cada constante ({@code NAT}, {@code succ}) solta. A sobrecarga
 * é resolvida pela aridade e, quando ainda sobra mais de uma ({@code first} de tupla ou de lista,
 * {@code equals} de conjunto ou de tupla), pelos tipos ({@link AcslTyping}) dentro do statement que
 * contém a chamada. Sem essa evidência para todas as ocorrências de um nome, ficam todas as
 * sobrecargas de mesma aridade (conservador).
 */
public final class LibUsage {

    private static final Set<String> CLAUSES = Set.of(
            "requires", "ensures", "assigns", "assert", "invariant", "decreases", "terminates", "exits",
            "breaks", "continues", "returns", "check", "admit", "variant", "frees", "allocates", "reads");

    private static final Pattern GHOST_CONTRACT_OPEN = Pattern.compile("\\bghost(\\s*)/@");

    private LibUsage() {}

    /** Ids das declarações da biblioteca usadas em {@code text}. */
    public static Set<String> declarations(String text, LibManifest m) {
        Set<String> out = new LinkedHashSet<>();
        if (text == null || text.isBlank()) return out;
        String view = annotationView(text);
        Map<String, List<Set<String>>> typed = typedCalls(view, m);
        for (LibManifest.Decl d : m.decls()) {
            if (d.kind() == LibManifest.Kind.TYPE && !m.files().get(d.file()).legacy()
                    && Pattern.compile("(?<![\\w\\\\.])" + Pattern.quote(d.name()) + "(?!\\w)").matcher(view).find()) {
                out.add(d.id());
            }
        }
        for (String name : m.symbolNames()) {
            List<LibManifest.Decl> overloads = m.overloads(name);
            boolean constant = overloads.stream().anyMatch(d -> d.params().isEmpty());
            Matcher occ = Pattern.compile("(?<![\\w\\\\.])" + Pattern.quote(name) + "(?!\\w)").matcher(view);
            int calls = 0;
            Set<Integer> arities = new LinkedHashSet<>();
            while (occ.find()) {
                int open = skipSpaces(view, occ.end());
                if (open < view.length() && view.charAt(open) == '(') {
                    calls++;
                    arities.add(arity(view, open));
                } else if (constant) {
                    for (LibManifest.Decl d : overloads) if (d.params().isEmpty()) out.add(d.id());
                }
            }
            if (calls == 0) continue;
            for (int arity : arities) {
                List<LibManifest.Decl> fit = overloads.stream().filter(d -> d.params().size() == arity).toList();
                if (fit.isEmpty()) fit = overloads.stream().filter(d -> !d.params().isEmpty()).toList();
                List<Set<String>> resolved = typed.getOrDefault(name, List.of());
                if (fit.size() > 1 && resolved.size() == calls && resolved.stream().noneMatch(Set::isEmpty)) {
                    // todas as ocorrências tipadas: só as sobrecargas que serviram
                    for (Set<String> ids : resolved) {
                        for (String id : ids) {
                            if (fit.stream().anyMatch(d -> d.id().equals(id))) out.add(id);
                        }
                    }
                } else {
                    for (LibManifest.Decl d : fit) out.add(d.id());
                }
            }
        }
        return out;
    }

    /**
     * Por nome de símbolo da biblioteca: as sobrecargas que serviram em cada chamada tipada (as dos
     * statements que analisam: cláusulas de contrato, {@code logic}/{@code predicate}, axiomas).
     */
    private static Map<String, List<Set<String>>> typedCalls(String view, LibManifest m) {
        List<String[]> bodies = new ArrayList<>();
        Map<String, AcslTyping.Signature> generated = new LinkedHashMap<>();
        Map<String, AcslType.Synonym> generatedTypes = new LinkedHashMap<>();
        Set<String> abstractTypes = new LinkedHashSet<>();
        for (AcslStatements.Statement st : AcslStatements.statements(view)) {
            String s = st.text().strip();
            String first = AcslStatements.wordAt(s, 0);
            if (first == null) continue;
            try {
                if (first.equals("type")) {
                    AcslParser.TypeDeclaration t = AcslParser.typeDeclaration(s);
                    if (t.definition() == null) abstractTypes.add(t.name());
                    else generatedTypes.put(t.name(), new AcslType.Synonym(t.name(), t.generics(), AcslType.parse(t.definition(), t.generics())));
                } else if (first.equals("logic") || first.equals("predicate")) {
                    AcslParser.Header h = AcslParser.header(s);
                    List<AcslType> params = new ArrayList<>();
                    for (Expr.Decl p : h.params()) params.add(AcslType.parse(p.type(), h.generics()));
                    AcslType result = h.type() == null ? null : AcslType.parse(h.type(), h.generics());
                    if (!m.symbolNames().contains(h.name())) {
                        generated.put(h.name(), new AcslTyping.Signature(h.name(), h.generics(), params, result, null));
                    }
                    if (h.bodyOffset() >= 0) {
                        StringBuilder env = new StringBuilder();
                        for (Expr.Decl p : h.params()) env.append(p.type()).append(' ').append(p.name()).append(';');
                        bodies.add(new String[] {s.substring(h.bodyOffset()), env.toString(), String.join(",", h.generics())});
                    }
                } else if (first.equals("axiom") || first.equals("lemma") || (first.equals("admit") && s.contains(":"))) {
                    AcslParser.Proposition p = AcslParser.proposition(s);
                    bodies.add(new String[] {s.substring(p.bodyOffset()), "", String.join(",", p.generics())});
                } else {
                    String keyword = first.equals("loop") ? AcslStatements.wordAt(s, AcslStatements.skipWhitespace(s, 4)) : first;
                    if (keyword != null && CLAUSES.contains(keyword)) {
                        int at = s.indexOf(keyword) + keyword.length();
                        if (!keyword.equals("assigns") && !keyword.equals("reads")) bodies.add(new String[] {s.substring(at), "", ""});
                    }
                }
            } catch (RuntimeException ignored) {
                // statement que não analisa: as suas chamadas ficam sem tipo (conservador)
            }
        }
        AcslTyping.Symbols lib = m.typingSymbols();
        AcslTyping.Symbols symbols = new AcslTyping.Symbols() {
            @Override
            public List<AcslTyping.Signature> overloads(String name) {
                AcslTyping.Signature g = generated.get(name);
                return g != null ? List.of(g) : lib.overloads(name);
            }

            @Override
            public AcslType.Synonyms synonyms() {
                AcslType.Synonyms libTypes = lib.synonyms();
                Set<String> known = knownTypes(m);
                return name -> {
                    AcslType.Synonym g = generatedTypes.get(name);
                    if (g != null) return g;
                    AcslType.Synonym l = libTypes.of(name);
                    if (l != null || abstractTypes.contains(name) || known.contains(name)) return l;
                    // tipo sem declaração no texto nem na biblioteca (alias de outro arquivo gerado):
                    // desconhecido, a sobrecarga fica pelos outros argumentos
                    return new AcslType.Synonym(name, List.of(), AcslTyping.UNKNOWN);
                };
            }
        };
        Map<String, List<Set<String>>> out = new LinkedHashMap<>();
        for (String[] b : bodies) {
            try {
                Expr e = AcslParser.parse(b[0]);
                List<String> generics = b[2].isEmpty() ? List.of() : List.of(b[2].split(","));
                Map<String, AcslType> env = new LinkedHashMap<>();
                for (String decl : b[1].split(";")) {
                    if (decl.isBlank()) continue;
                    int sp = decl.lastIndexOf(' ');
                    env.put(decl.substring(sp + 1), AcslType.parse(decl.substring(0, sp), generics));
                }
                for (AcslTyping.Resolution r : AcslTyping.resolve(e, env, generics, symbols)) {
                    if (r.call().kind != Expr.Kind.CALL || !m.symbolNames().contains(r.call().op)) continue;
                    Set<String> ids = new LinkedHashSet<>();
                    for (AcslTyping.Signature s : r.candidates()) if (s.origin() != null) ids.add((String) s.origin());
                    out.computeIfAbsent(r.call().op, k -> new ArrayList<>()).add(ids);
                }
            } catch (RuntimeException ignored) {
                // corpo que não analisa: as chamadas dele não contam como tipadas
            }
        }
        return out;
    }

    /** Tipos com declaração fora do texto: o desconhecido ({@code ?}), os da biblioteca (fora dos legados), os base do ACSL e os do C. */
    private static Set<String> knownTypes(LibManifest m) {
        Set<String> k = new LinkedHashSet<>(List.of("?", "integer", "real", "boolean", "\\list", "float", "double", "void"));
        k.addAll(AcslType.C_INTEGRAL);
        for (LibManifest.Decl d : m.decls()) {
            if (d.kind() == LibManifest.Kind.TYPE && !m.files().get(d.file()).legacy()) k.add(d.name());
        }
        return k;
    }

    /**
     * O texto só com o conteúdo das anotações: comentários comuns ({@code /* *}{@code /}, {@code //}) e
     * literais de texto ({@code include "set_functions/succ.acsl"}) em branco por inteiro, delimitadores de anotação ({@code /*@}, {@code //@}, {@code *}{@code /}, o
     * {@code @} no início de linha) em branco; as quebras de linha ficam. O {@code ghost /@} que abre o
     * contrato de uma função ghost também: a primeira cláusula dele (um {@code requires}) é lida como as outras.
     */
    static String annotationView(String text) {
        char[] v = text.toCharArray();
        int i = 0;
        while (i < v.length) {
            if (text.startsWith("/*@", i) || text.startsWith("//@", i)) {
                blank(v, i, i + 3);
                i += 3;
            } else if (text.startsWith("/*", i)) {
                int end = text.indexOf("*/", i + 2);
                end = end < 0 ? v.length : end + 2;
                blank(v, i, end);
                i = end;
            } else if (text.startsWith("//", i)) {
                int end = text.indexOf('\n', i);
                end = end < 0 ? v.length : end;
                blank(v, i, end);
                i = end;
            } else if (text.startsWith("*/", i)) {
                blank(v, i, i + 2);
                i += 2;
            } else if (v[i] == '"') {
                int end = i + 1;
                while (end < v.length && v[end] != '"' && v[end] != '\n') end += v[end] == '\\' ? 2 : 1;
                end = Math.min(end + 1, v.length);
                blank(v, i, end);
                i = end;
            } else {
                i++;
            }
        }
        return GHOST_CONTRACT_OPEN.matcher(new String(v)).replaceAll("     $1  ").replaceAll("(?m)^(\\s*)@", "$1 ");
    }

    private static void blank(char[] v, int from, int to) {
        for (int k = from; k < to && k < v.length; k++) if (v[k] != '\n') v[k] = ' ';
    }

    /** Número de argumentos da chamada cujo {@code (} está em {@code open} (vírgulas de topo + 1). */
    private static int arity(String text, int open) {
        int depth = 0;
        int commas = 0;
        boolean any = false;
        for (int i = open; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '(' || c == '[' || c == '{') depth++;
            else if (c == ')' || c == ']' || c == '}') {
                depth--;
                if (depth == 0) return any ? commas + 1 : 0;
            } else if (depth == 1) {
                if (c == ',') commas++;
                else if (!Character.isWhitespace(c)) any = true;
            }
        }
        return any ? commas + 1 : 0;
    }

    private static int skipSpaces(String s, int i) {
        while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
        return i;
    }
}
