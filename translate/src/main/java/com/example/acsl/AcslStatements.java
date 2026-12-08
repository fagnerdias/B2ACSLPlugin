package com.example.acsl;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Caminhante de um arquivo ACSL (eixo E8a): divide o texto em espaço/comentário, blocos
 * {@code axiomatic N { ... }}, rótulos ({@code function F:}) e statements terminados por {@code ;}.
 * O {@link AcslFileFormatter} reimprime cada pedaço; o {@link LibManifest} lê as declarações da
 * biblioteca com a mesma divisão.
 */
public final class AcslStatements {

    private static final Set<String> BINDERS = Set.of("forall", "exists", "lambda", "let");
    private static final Pattern WORD = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    private AcslStatements() {}

    /** Os pedaços de {@code text}, pela ordem. Posições são índices em {@code text}. */
    public interface Visitor {
        /** Espaço, comentário, ou texto que não começa por palavra (copiado como está). */
        void text(int from, int to);

        /** {@code axiomatic N {}: de {@code from} até depois do {@code {} ({@code bodyFrom}). */
        void axiomaticOpen(String name, int from, int bodyFrom);

        /** O {@code }} que fecha o bloco aberto por último. */
        void axiomaticClose(int at);

        /** Rótulo {@code function F:}, {@code contract:}, {@code at loop 1:}, até o {@code :}. */
        void label(int from, int to);

        /** Um statement completo (com o {@code ;} final, se houver). */
        void statement(int from, int to, boolean inAxiomatic);
    }

    public static void walk(String text, Visitor v) {
        region(text, 0, text.length(), false, v);
    }

    private static void region(String text, int from, int to, boolean inAxiomatic, Visitor v) {
        int i = from;
        while (i < to) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c)) {
                int j = i;
                while (j < to && Character.isWhitespace(text.charAt(j))) j++;
                v.text(i, j);
                i = j;
                continue;
            }
            if (text.startsWith("/*", i)) {
                int end = text.indexOf("*/", i + 2);
                end = end < 0 || end + 2 > to ? to : end + 2;
                v.text(i, end);
                i = end;
                continue;
            }
            if (text.startsWith("//", i)) {
                int end = text.indexOf('\n', i);
                end = end < 0 || end > to ? to : end;
                v.text(i, end);
                i = end;
                continue;
            }
            String word = wordAt(text, i);
            if (word == null) {
                int end = Math.min(statementEnd(text, i), to);
                v.text(i, end);
                i = end;
                continue;
            }
            switch (word) {
                case "axiomatic" -> {
                    int open = text.indexOf('{', i);
                    int close = open < 0 ? -1 : matchingBrace(text, open);
                    if (open < 0 || close < 0 || close >= to) {
                        v.text(i, to);
                        return;
                    }
                    String name = wordAt(text, skipWhitespace(text, i + "axiomatic".length()));
                    v.axiomaticOpen(name == null ? "" : name, i, open + 1);
                    region(text, open + 1, close, true, v);
                    v.axiomaticClose(close);
                    i = close + 1;
                }
                case "function", "contract", "at", "behavior" -> {
                    int colon = labelColon(text, i, to);
                    v.label(i, colon);
                    i = colon;
                }
                default -> {
                    int end = Math.min(statementEnd(text, i), to);
                    v.statement(i, end, inAxiomatic);
                    i = end;
                }
            }
        }
    }

    /** Um statement lido por {@link #statements}: texto sem o {@code ;}, bloco axiomatic e posição. */
    public record Statement(String text, String axiomatic, int start) {}

    /** Os statements de {@code text} (sem comentários entre eles), com o bloco em que estão. */
    public static List<Statement> statements(String text) {
        List<Statement> out = new ArrayList<>();
        String[] axiomatic = {null};
        walk(text, new Visitor() {
            @Override
            public void text(int from, int to) {}

            @Override
            public void axiomaticOpen(String name, int from, int bodyFrom) {
                axiomatic[0] = name;
            }

            @Override
            public void axiomaticClose(int at) {
                axiomatic[0] = null;
            }

            @Override
            public void label(int from, int to) {}

            @Override
            public void statement(int from, int to, boolean inAxiomatic) {
                String st = text.substring(from, to).strip();
                if (st.endsWith(";")) st = st.substring(0, st.length() - 1).strip();
                out.add(new Statement(st, axiomatic[0], from));
            }
        });
        return out;
    }

    // ---- texto --------------------------------------------------------------------------------

    static String wordAt(String s, int i) {
        Matcher m = WORD.matcher(s);
        m.region(i, s.length());
        return m.lookingAt() ? m.group() : null;
    }

    static int skipWhitespace(String s, int i) {
        while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
        return i;
    }

    /** Fim (depois do ':') de um rótulo {@code function F:}, {@code at loop 1:}, {@code contract:}. */
    static int labelColon(String text, int from, int to) {
        int colon = text.indexOf(':', from);
        int eol = text.indexOf('\n', from);
        if (colon < 0 || colon >= to || (eol >= 0 && eol < colon)) {
            return eol < 0 || eol > to ? to : eol;
        }
        return colon + 1;
    }

    /**
     * Fim (exclusivo) do statement que começa em {@code from}: depois do primeiro {@code ;} fora de
     * parênteses que não fecha a lista de um {@code \forall}/{@code \exists}/{@code \let}, ou depois
     * de um bloco {@code {...}} de topo; comentários e strings são saltados.
     */
    static int statementEnd(String text, int from) {
        int parens = 0;
        int braces = 0;
        int pendingBinders = 0;
        int n = text.length();
        int i = from;
        while (i < n) {
            char c = text.charAt(i);
            if (c == '"') {
                i = skipString(text, i);
                continue;
            }
            if (text.startsWith("/*", i)) {
                int end = text.indexOf("*/", i + 2);
                i = end < 0 ? n : end + 2;
                continue;
            }
            if (text.startsWith("//", i)) {
                int end = text.indexOf('\n', i);
                i = end < 0 ? n : end;
                continue;
            }
            switch (c) {
                case '(', '[' -> parens++;
                case ')', ']' -> parens = Math.max(0, parens - 1);
                case '{' -> {
                    int label = parens == 0 && braces == 0 ? labelBinderEnd(text, i) : -1;
                    if (label > 0) {
                        i = label;
                        continue;
                    }
                    braces++;
                }
                case '}' -> {
                    braces = Math.max(0, braces - 1);
                    if (braces == 0 && parens == 0) {
                        int j = skipWhitespace(text, i + 1);
                        return j < n && text.charAt(j) == ';' ? j + 1 : i + 1;
                    }
                }
                case '\\' -> {
                    int j = i + 1;
                    while (j < n && Character.isLetter(text.charAt(j))) j++;
                    if (parens == 0 && braces == 0 && BINDERS.contains(text.substring(i + 1, j))) {
                        pendingBinders++;
                    }
                    i = j;
                    continue;
                }
                case ';' -> {
                    if (parens == 0 && braces == 0) {
                        if (pendingBinders == 0) return i + 1;
                        pendingBinders--;
                    }
                }
                default -> {
                    // caractere comum
                }
            }
            i++;
        }
        return n;
    }

    private static final Pattern LABEL_BINDER = Pattern.compile("\\{\\s*\\w+(\\s*,\\s*\\w+)*\\s*\\}\\s*[:(<=]");

    /**
     * Fim do {@code {L1, L2}} de rótulos de uma declaração ({@code axiom f{L}:}, {@code logic T f{L}(..)})
     * que começa em {@code open}, ou -1: não é um bloco de topo e não termina o statement.
     */
    private static int labelBinderEnd(String text, int open) {
        Matcher m = LABEL_BINDER.matcher(text);
        m.region(open, text.length());
        if (!m.lookingAt()) return -1;
        return text.indexOf('}', open) + 1;
    }

    private static int skipString(String text, int i) {
        int j = i + 1;
        while (j < text.length() && text.charAt(j) != '"') {
            j += text.charAt(j) == '\\' ? 2 : 1;
        }
        return Math.min(j + 1, text.length());
    }

    static int matchingBrace(String text, int open) {
        int depth = 0;
        for (int i = open; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"') {
                i = skipString(text, i) - 1;
            } else if (text.startsWith("/*", i)) {
                int end = text.indexOf("*/", i + 2);
                if (end < 0) return -1;
                i = end + 1;
            } else if (text.startsWith("//", i)) {
                int end = text.indexOf('\n', i);
                if (end < 0) return -1;
                i = end;
            } else if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) return i;
            }
        }
        return -1;
    }
}
