package com.example;

import com.example.acsl.AcslParser;
import com.example.acsl.AcslStatements;
import com.example.acsl.Expr;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Ordem do {@code merged_code.c} pelo grafo de dependência (eixo E8d).
 *
 * <p>Os nós são os pedaços do arquivo depois do preâmbulo ({@code #include}, comentários):
 * <ul>
 *   <li>blocos lógicos globais ({@code axiomatic}, {@code logic}, {@code predicate}, {@code type},
 *       {@code lemma}, {@code axiom}), que podem mudar de lugar;
 *   <li>unidades C (declaração ou função, com o contrato e as anotações que levam; um bloco
 *       {@code ghost} de topo é uma unidade), que ficam na ordem em que o Frama-C as imprimiu.
 * </ul>
 * Uma aresta liga quem declara um nome a quem o refere. Os nomes referidos vêm da árvore do termo,
 * sem os parâmetros, ligadores ({@code \forall}, {@code \let}...), genéricos e rótulos. Um nome
 * lógico pode ter várias declarações (sobrecarga), e todas contam; um nome C conta a partir da
 * primeira declaração, que é onde o C passa a conhecê-lo. A ordem é topológica: cada bloco que
 * declara algo vem logo que as suas dependências permitem, na ordem original entre os que estão
 * prontos; os blocos só de axiomas ou lemas, de que nada depende, vão para o fim, na ordem original.
 * Um ciclo é um erro que lista os membros, e o arquivo fica como está.
 */
final class MergedCodeOrderer {

    private static final Pattern WORD = Pattern.compile("(?<![\\\\\\w])[A-Za-z_]\\w*");
    private static final Set<String> MOVABLE =
            Set.of("axiomatic", "logic", "predicate", "type", "lemma", "axiom", "admit", "check", "inductive");
    private static final Set<String> CLAUSE_WORDS = Set.of(
            "requires", "ensures", "assigns", "assumes", "loop", "invariant", "variant", "assert", "check",
            "admit", "decreases", "terminates", "frees", "allocates", "exits", "returns", "breaks",
            "continues", "reads", "writes", "complete", "disjoint", "behaviors", "ghost");

    private MergedCodeOrderer() {}

    record Result(String text, List<String> errors) {}

    static void order(Path mergedC) throws IOException {
        if (!Files.isRegularFile(mergedC)) return;
        String text = Files.readString(mergedC, StandardCharsets.UTF_8);
        Result r = order(text);
        for (String e : r.errors()) System.err.println("[B2ACSL] ERRO: merged_code.c: " + e);
        if (!r.text().equals(text)) Files.writeString(mergedC, r.text(), StandardCharsets.UTF_8);
    }

    static Result order(String text) {
        int start = preambleEnd(text);
        List<Piece> pieces = new Splitter(text, start).split();
        for (Piece p : pieces) p.read(text);
        List<Piece> sorted = sort(pieces);
        if (sorted == null) {
            Set<Piece> placed = new HashSet<>(topologicalPrefix(pieces));
            List<String> members = new ArrayList<>();
            for (Piece p : pieces) if (!placed.contains(p)) members.add(p.label(text));
            return new Result(text, List.of("ciclo na ordem das declarações: " + String.join("; ", members)));
        }
        StringBuilder out = new StringBuilder(text.length()).append(text, 0, start);
        for (Piece p : sorted) {
            out.append(text, p.from, p.to);
            if (p.to > p.from && text.charAt(p.to - 1) != '\n' && p != sorted.get(sorted.size() - 1)) out.append('\n');
        }
        return new Result(out.toString(), List.of());
    }

    // ---- pedaços ------------------------------------------------------------------------------

    /** Pedaço {@code [from, to)} do arquivo: bloco lógico (móvel) ou unidade C (fixa). */
    private static final class Piece {
        final int from;
        final int to;
        /** A anotação de um bloco lógico ou {@code ghost} de topo (o resto do pedaço é espaço e comentário). */
        final int regionFrom;
        final int regionTo;
        final boolean movable;
        final boolean ghost;
        final int index;
        final Set<String> declares = new LinkedHashSet<>();
        final Set<String> references = new LinkedHashSet<>();

        Piece(int from, int to, int regionFrom, int regionTo, boolean movable, boolean ghost, int index) {
            this.from = from;
            this.to = to;
            this.regionFrom = regionFrom;
            this.regionTo = regionTo;
            this.movable = movable;
            this.ghost = ghost;
            this.index = index;
        }

        void read(String text) {
            if (movable) {
                readBlock(content(text.substring(regionFrom, regionTo)));
            } else if (ghost) {
                readGhost(content(text.substring(regionFrom, regionTo)));
            } else {
                readC(text.substring(from, to));
            }
            references.removeAll(declares);
        }

        void readBlock(String content) {
            for (String st : statementTexts(content)) declaration(st, declares, references);
        }

        /** Bloco {@code ghost} de topo: o C de dentro declara; as anotações {@code /@ ... @/} referem. */
        void readGhost(String content) {
            String body = content.replaceFirst("^\\s*ghost\\b", "");
            StringBuilder code = new StringBuilder(body);
            Matcher m = Pattern.compile("/@(.*?)@/", Pattern.DOTALL).matcher(body);
            while (m.find()) {
                clauses(m.group(1), references);
                for (int i = m.start(); i < m.end(); i++) code.setCharAt(i, ' ');
            }
            cDeclarations(code.toString(), declares);
        }

        /** Unidade C: declara pelo código; refere pelas anotações (contrato, laços, asserções). */
        void readC(String s) {
            char[] code = s.toCharArray();
            int i = 0;
            while (i < s.length()) {
                char ch = s.charAt(i);
                if (ch == '"' || ch == '\'') {
                    int end = skipLiteral(s, i);
                    blank(code, i + 1, end - 1);
                    i = end;
                } else if (s.startsWith("/*", i) || s.startsWith("//", i)) {
                    boolean line = s.startsWith("//", i);
                    int end = line ? lineEnd(s, i) : commentEnd(s, i);
                    if (s.startsWith("@", i + 2)) {
                        String c = s.substring(i + 3, line ? end : Math.max(i + 3, end - 2));
                        if (!c.stripLeading().startsWith("ghost")) clauses(c, references);
                    }
                    blank(code, i, end);
                    i = end;
                } else {
                    i++;
                }
            }
            cDeclarations(new String(code), declares);
        }

        String label(String text) {
            String s = movable ? content(text.substring(regionFrom, regionTo)).strip() : text.substring(from, to).strip();
            s = s.replaceAll("\\s+", " ");
            return s.length() > 70 ? s.substring(0, 70) + "..." : s;
        }
    }

    /** Conteúdo de uma anotação {@code /*@ ... *&#47;} ou {@code //@ ...}. */
    private static String content(String region) {
        if (region.startsWith("/*@")) return region.substring(3, region.endsWith("*/") ? region.length() - 2 : region.length());
        if (region.startsWith("//@")) return region.substring(3);
        return region;
    }

    // ---- divisão do arquivo -------------------------------------------------------------------

    /** Fim do preâmbulo: linhas em branco, de pré-processador e comentários comuns do início. */
    private static int preambleEnd(String text) {
        int i = 0;
        int n = text.length();
        while (i < n) {
            int j = i;
            while (j < n && Character.isWhitespace(text.charAt(j))) j++;
            if (j >= n) return n;
            if (text.charAt(j) == '#') {
                i = lineEnd(text, j);
            } else if (text.startsWith("/*", j) && !text.startsWith("/*@", j)) {
                i = commentEnd(text, j);
            } else if (text.startsWith("//", j) && !text.startsWith("//@", j)) {
                i = lineEnd(text, j);
            } else {
                return lineStart(text, j, i);
            }
            i = afterLine(text, i);
        }
        return n;
    }

    private static final class Splitter {
        final String text;
        final int n;
        final List<Piece> pieces = new ArrayList<>();
        int unitFrom;
        int brace;
        int paren;
        int firstBrace = -1;
        /** A unidade em curso só tem espaço e comentários comuns. */
        boolean blankSoFar = true;

        Splitter(String text, int start) {
            this.text = text;
            this.n = text.length();
            this.unitFrom = start;
        }

        List<Piece> split() {
            int i = unitFrom;
            while (i < n) {
                char ch = text.charAt(i);
                if (ch == '"' || ch == '\'') {
                    blankSoFar = false;
                    i = skipLiteral(text, i);
                } else if (text.startsWith("/*@", i) || text.startsWith("//@", i)) {
                    boolean line = text.startsWith("//@", i);
                    int end = line ? lineEnd(text, i) : commentEnd(text, i);
                    if (brace == 0 && paren == 0) {
                        String c = text.substring(i + 3, line ? end : Math.max(i + 3, end - 2));
                        String first = firstWord(c);
                        if (blankSoFar && isMovable(first, c)) {
                            close(afterLine(text, end), i, end, true, false);
                        } else if ("ghost".equals(first) && blankSoFar) {
                            close(afterLine(text, end), i, end, false, true);
                        } else {
                            blankSoFar = false;
                        }
                    }
                    i = end;
                } else if (text.startsWith("/*", i)) {
                    i = commentEnd(text, i);
                } else if (text.startsWith("//", i)) {
                    i = lineEnd(text, i);
                } else if (ch == '#' && brace == 0 && paren == 0 && blankSoFar && atLineStart(i)) {
                    i = lineEnd(text, i);
                    blankSoFar = false;
                    close(afterLine(text, i));
                } else {
                    if (!Character.isWhitespace(ch)) blankSoFar = false;
                    i = code(ch, i);
                }
            }
            if (unitFrom < n) pieces.add(new Piece(unitFrom, n, -1, -1, false, false, pieces.size()));
            return pieces;
        }

        /** Avança um caractere de código C, fechando a unidade no {@code ;} ou {@code }} de topo. */
        int code(char ch, int i) {
            switch (ch) {
                case '(' -> paren++;
                case ')' -> paren--;
                case '{' -> {
                    if (brace == 0 && paren == 0 && firstBrace < 0) firstBrace = i;
                    brace++;
                }
                case '}' -> {
                    brace--;
                    if (brace == 0 && paren == 0 && isFunctionBody()) {
                        close(afterLine(text, i + 1));
                        return i + 1;
                    }
                }
                case ';' -> {
                    if (brace == 0 && paren == 0) {
                        close(afterLine(text, i + 1));
                        return i + 1;
                    }
                }
                default -> {}
            }
            return i + 1;
        }

        /** O {@code {}} de topo da unidade abre o corpo de uma função (o cabeçalho acaba em {@code )}). */
        boolean isFunctionBody() {
            if (firstBrace < 0) return false;
            int j = firstBrace - 1;
            while (j >= unitFrom && Character.isWhitespace(text.charAt(j))) j--;
            return j >= unitFrom && text.charAt(j) == ')';
        }

        void close(int to) {
            close(to, -1, -1, false, false);
        }

        void close(int to, int regionFrom, int regionTo, boolean movable, boolean ghost) {
            pieces.add(new Piece(unitFrom, to, regionFrom, regionTo, movable, ghost, pieces.size()));
            unitFrom = to;
            firstBrace = -1;
            blankSoFar = true;
        }

        boolean atLineStart(int i) {
            int j = i - 1;
            while (j >= 0 && (text.charAt(j) == ' ' || text.charAt(j) == '\t')) j--;
            return j < 0 || text.charAt(j) == '\n';
        }
    }

    private static boolean isMovable(String first, String content) {
        if (first == null || !MOVABLE.contains(first)) return false;
        if (first.equals("type")) return !"invariant".equals(secondWord(content));
        if (first.equals("admit") || first.equals("check")) return "lemma".equals(secondWord(content));
        return true;
    }

    // ---- ordenação ----------------------------------------------------------------------------

    /** Os pedaços em ordem topológica, ou {@code null} se houver ciclo. */
    private static List<Piece> sort(List<Piece> pieces) {
        List<Piece> out = topologicalPrefix(pieces);
        return out.size() == pieces.size() ? out : null;
    }

    private static List<Piece> topologicalPrefix(List<Piece> pieces) {
        Map<String, List<Piece>> declarers = new HashMap<>();
        for (Piece p : pieces) {
            for (String name : p.declares) {
                List<Piece> ds = declarers.computeIfAbsent(name, k -> new ArrayList<>());
                // nome C: a primeira declaração basta; nome lógico: todas (sobrecarga)
                if (p.movable || ds.stream().allMatch(d -> d.movable)) ds.add(p);
            }
        }
        Map<Piece, Set<Piece>> users = new HashMap<>();
        Map<Piece, Integer> pending = new HashMap<>();
        for (Piece p : pieces) pending.put(p, 0);
        Piece previousFixed = null;
        for (Piece p : pieces) {
            Set<Piece> deps = new LinkedHashSet<>();
            for (String name : p.references) deps.addAll(declarers.getOrDefault(name, List.of()));
            if (!p.movable) {
                if (previousFixed != null) deps.add(previousFixed);
                previousFixed = p;
            }
            deps.remove(p);
            for (Piece d : deps) {
                if (users.computeIfAbsent(d, k -> new LinkedHashSet<>()).add(p)) pending.merge(p, 1, Integer::sum);
            }
        }
        PriorityQueue<Piece> readyBlocks = new PriorityQueue<>((a, b) -> Integer.compare(a.index, b.index));
        List<Piece> fixed = new ArrayList<>();
        List<Piece> propositions = new ArrayList<>();
        for (Piece p : pieces) {
            if (isProposition(p)) propositions.add(p);
            else if (p.movable && pending.get(p) == 0) readyBlocks.add(p);
            if (!p.movable) fixed.add(p);
        }
        List<Piece> out = new ArrayList<>();
        int nextFixed = 0;
        while (true) {
            Piece next;
            if (!readyBlocks.isEmpty()) {
                next = readyBlocks.poll();
            } else if (nextFixed < fixed.size() && pending.get(fixed.get(nextFixed)) == 0) {
                next = fixed.get(nextFixed++);
            } else {
                break;
            }
            out.add(next);
            for (Piece u : users.getOrDefault(next, Set.of())) {
                if (pending.merge(u, -1, Integer::sum) == 0 && u.movable && !isProposition(u)) readyBlocks.add(u);
            }
        }
        // axiomas e lemas não declaram nada: ninguém depende deles, vão para o fim
        if (out.size() + propositions.size() == pieces.size()) out.addAll(propositions);
        return out;
    }

    /** Bloco só de axiomas ou lemas. */
    private static boolean isProposition(Piece p) {
        return p.movable && p.declares.isEmpty();
    }

    // ---- nomes declarados e referidos ---------------------------------------------------------

    /** Statements de {@code content}, sem comentários nem o {@code ;} final. */
    private static List<String> statementTexts(String content) {
        List<String> out = new ArrayList<>();
        for (AcslStatements.Statement st : AcslStatements.statements(content)) {
            String t = stripComments(st.text()).strip();
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }

    /** Declaração lógica, axioma ou lema: o nome que declara e os nomes livres que refere. */
    private static void declaration(String t, Set<String> declares, Set<String> references) {
        String first = firstWord(t);
        Set<String> bound = new HashSet<>();
        Set<String> refs = new LinkedHashSet<>();
        try {
            switch (first == null ? "" : first) {
                case "type" -> {
                    AcslParser.TypeDeclaration td = AcslParser.typeDeclaration(t);
                    declares.add(td.name());
                    bound.addAll(td.generics());
                    if (td.definition() != null) words(td.definition(), refs);
                }
                case "logic", "predicate" -> {
                    AcslParser.Header h = AcslParser.header(t);
                    declares.add(h.name());
                    bound.addAll(h.generics());
                    bound.addAll(h.labels());
                    if (h.type() != null) words(h.type(), refs);
                    Set<String> params = new HashSet<>();
                    for (Expr.Decl p : h.params()) {
                        words(p.type(), refs);
                        params.add(p.name());
                    }
                    for (String r : h.reads()) term(r, params, refs);
                    if (h.bodyOffset() >= 0) term(t.substring(h.bodyOffset()), params, refs);
                }
                case "axiom", "lemma", "admit", "check" -> {
                    AcslParser.Proposition p = AcslParser.proposition(t);
                    bound.addAll(p.generics());
                    bound.addAll(p.labels());
                    term(t.substring(p.bodyOffset()), Set.of(), refs);
                }
                default -> {
                    if ("inductive".equals(first) && secondWord(t) != null) declares.add(secondWord(t));
                    words(t, refs);
                }
            }
        } catch (RuntimeException ex) {
            String name = fallbackDeclaredName(t, first);
            if (name != null) declares.add(name);
            words(t, refs);
        }
        refs.removeAll(bound);
        references.addAll(refs);
    }

    /** Cláusulas de contrato ou de laço: os nomes livres de cada termo. */
    private static void clauses(String content, Set<String> references) {
        // as linhas de uma anotação dentro de código ghost começam por '@'
        for (String t : statementTexts(content.replaceAll("(?m)^(\\s*)@", "$1 "))) {
            String rest = t;
            String w;
            while ((w = firstWord(rest)) != null && CLAUSE_WORDS.contains(w)) {
                rest = rest.substring(rest.indexOf(w) + w.length()).strip();
            }
            term(rest, Set.of(), references);
        }
    }

    /** Nomes livres do termo {@code t} (pela árvore; pelas palavras se não analisar). */
    private static void term(String t, Set<String> bound, Set<String> out) {
        String s = t.strip();
        if (s.endsWith(";")) s = s.substring(0, s.length() - 1);
        if (s.isBlank()) return;
        try {
            Set<String> free = AcslParser.parse(s).freeNames();
            free.removeAll(bound);
            out.addAll(free);
        } catch (RuntimeException ex) {
            Set<String> ws = new LinkedHashSet<>();
            words(s, ws);
            ws.removeAll(bound);
            out.addAll(ws);
        }
    }

    /**
     * Nomes que uma unidade C declara: o nome da função, cada declarador de topo (o identificador
     * antes de {@code [}, {@code =} ou da lista de parâmetros), as etiquetas e os enumeradores.
     */
    private static void cDeclarations(String code, Set<String> out) {
        Matcher tag = Pattern.compile("\\b(?:struct|union|enum)\\s+([A-Za-z_]\\w*)").matcher(code);
        while (tag.find()) out.add(tag.group(1));
        Matcher en = Pattern.compile("\\benum\\b[^{;]*\\{([^}]*)}").matcher(code);
        while (en.find()) {
            for (String item : en.group(1).split(",")) {
                Matcher w = WORD.matcher(item);
                if (w.find()) out.add(w.group());
            }
        }
        // nível de topo: sem corpos {...}; a função acaba no corpo, a declaração no ';'
        StringBuilder top = new StringBuilder();
        int depth = 0;
        boolean body = false;
        for (int i = 0; i < code.length(); i++) {
            char ch = code.charAt(i);
            if (ch == '{') {
                if (depth == 0 && top.toString().strip().endsWith(")")) body = true;
                depth++;
            } else if (ch == '}') {
                depth--;
            } else if (depth == 0) {
                top.append(ch);
            }
            if (body && depth == 0 && ch == '}') break;
        }
        String head = top.toString().strip();
        if (head.endsWith(";")) head = head.substring(0, head.length() - 1);
        for (String declarator : topLevelCommaSplit(head)) {
            String d = declarator;
            int eq = indexAtDepth0(d, '=');
            if (eq >= 0) d = d.substring(0, eq);
            Matcher fp = Pattern.compile("\\(\\s*\\*+\\s*([A-Za-z_]\\w*)\\s*\\)").matcher(d);
            String name = null;
            if (fp.find()) {
                name = fp.group(1);
            } else {
                int paren = indexAtDepth0(d, '(');
                int bracket = d.indexOf('[');
                int cut = paren >= 0 ? paren : bracket >= 0 ? bracket : d.length();
                Matcher w = WORD.matcher(d.substring(0, cut));
                while (w.find()) name = w.group();
            }
            if (name != null) out.add(name);
        }
    }

    private static List<String> topLevelCommaSplit(String s) {
        List<String> out = new ArrayList<>();
        int depth = 0;
        int from = 0;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '(' || ch == '[') depth++;
            else if (ch == ')' || ch == ']') depth--;
            else if (ch == ',' && depth == 0) {
                out.add(s.substring(from, i));
                from = i + 1;
            }
        }
        out.add(s.substring(from));
        return out;
    }

    private static int indexAtDepth0(String s, char target) {
        int depth = 0;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == target && depth == 0) return i;
            if (ch == '(' || ch == '[') depth++;
            else if (ch == ')' || ch == ']') depth--;
        }
        return -1;
    }

    /** Nome de uma declaração que o parser não lê: o identificador antes de {@code (}, {@code =}, {@code ;}... */
    private static String fallbackDeclaredName(String t, String first) {
        if (first == null || !(first.equals("logic") || first.equals("predicate") || first.equals("type"))) return null;
        if (!first.equals("logic")) return secondWord(t);
        String rest = t.substring(5);
        Matcher m = Pattern.compile("([A-Za-z_]\\w*)\\s*(?:[({<=;]|reads\\b)").matcher(rest);
        while (m.find()) {
            if (angleDepth(rest, m.start()) == 0 && !m.group(1).equals("reads")) return m.group(1);
        }
        return null;
    }

    private static int angleDepth(String s, int at) {
        int depth = 0;
        for (int i = 0; i < at; i++) {
            if (s.charAt(i) == '<') depth++;
            else if (s.charAt(i) == '>') depth--;
        }
        return depth;
    }

    // ---- texto --------------------------------------------------------------------------------

    private static void words(String s, Set<String> out) {
        if (s == null) return;
        Matcher m = WORD.matcher(s);
        while (m.find()) out.add(m.group());
    }

    private static String firstWord(String s) {
        Matcher m = Pattern.compile("^\\s*([A-Za-z_]\\w*)").matcher(s);
        return m.find() ? m.group(1) : null;
    }

    private static String secondWord(String s) {
        Matcher m = Pattern.compile("^\\s*[A-Za-z_]\\w*\\s+([A-Za-z_]\\w*)").matcher(s);
        return m.find() ? m.group(1) : null;
    }

    private static String stripComments(String s) {
        return s.replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("//[^\n]*", " ");
    }

    private static int skipLiteral(String t, int i) {
        char q = t.charAt(i);
        int j = i + 1;
        while (j < t.length() && t.charAt(j) != q) {
            if (t.charAt(j) == '\\') j++;
            j++;
        }
        return Math.min(t.length(), j + 1);
    }

    private static int commentEnd(String t, int i) {
        int end = t.indexOf("*/", i + 2);
        return end < 0 ? t.length() : end + 2;
    }

    private static int lineEnd(String t, int i) {
        int end = t.indexOf('\n', i);
        return end < 0 ? t.length() : end;
    }

    /** Depois de {@code i}: o resto da linha se for só espaço, e a quebra de linha. */
    private static int afterLine(String t, int i) {
        int j = i;
        while (j < t.length() && (t.charAt(j) == ' ' || t.charAt(j) == '\t' || t.charAt(j) == '\r')) j++;
        if (j < t.length() && t.charAt(j) == '\n') return j + 1;
        return i;
    }

    private static int lineStart(String t, int j, int floor) {
        int k = j;
        while (k > floor && t.charAt(k - 1) != '\n') k--;
        return k;
    }

    private static void blank(char[] c, int from, int to) {
        for (int i = Math.max(0, from); i < Math.min(c.length, to); i++) if (c[i] != '\n') c[i] = ' ';
    }
}
