package com.example.acsl;

import com.example.acsl.AcslLexer.ParseException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Reescreve as expressões dos {@code .acsl} gerados e do {@code ghost_operations.ci} na convenção
 * de parênteses de {@link AcslPrinter} (a do printer do rules). Só o corpo de cada cláusula,
 * definição, axioma ou lema muda; comentários, palavras-chave, cabeçalhos, listas {@code reads} e o
 * espaço antes do corpo ficam como estão. Um corpo que não se consegue ler fica intacto e vira
 * aviso.
 */
public final class AcslFileFormatter {

    /** Cláusulas cujo corpo é um termo ou predicado. */
    private static final Set<String> CLAUSES =
            Set.of("requires", "ensures", "assumes", "assert", "check", "decreases", "loop invariant", "loop variant");
    /** Cláusulas cujo corpo é uma lista de locais. */
    private static final Set<String> LOCATION_CLAUSES = Set.of("assigns", "loop assigns");
    private static final Pattern GHOST_CLAUSE =
            Pattern.compile("^(\\s*(?:/@|@)\\s*)(requires|ensures|assumes|assigns|decreases)(\\s+)(.*?)(;\\s*)$");

    private final List<String> warnings = new ArrayList<>();

    private AcslFileFormatter() {}

    /** Formata os {@code .acsl} do topo de {@code acslDir} (sem a biblioteca nem {@code b_pow.acsl}) e o ghost. */
    public static List<String> formatGenerated(Path acslDir, Path ghostCi) throws IOException {
        AcslFileFormatter f = new AcslFileFormatter();
        if (acslDir != null && Files.isDirectory(acslDir)) {
            List<Path> files;
            try (Stream<Path> s = Files.list(acslDir)) {
                files = s.filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".acsl"))
                        .filter(p -> !p.getFileName().toString().equals("b_pow.acsl"))
                        .sorted()
                        .toList();
            }
            for (Path p : files) {
                String text = Files.readString(p, StandardCharsets.UTF_8);
                String out = f.acsl(text, p.getFileName().toString());
                if (!out.equals(text)) Files.writeString(p, out, StandardCharsets.UTF_8);
            }
        }
        if (ghostCi != null && Files.isRegularFile(ghostCi)) {
            String text = Files.readString(ghostCi, StandardCharsets.UTF_8);
            String out = f.ghost(text, ghostCi.getFileName().toString());
            if (!out.equals(text)) Files.writeString(ghostCi, out, StandardCharsets.UTF_8);
        }
        return f.warnings;
    }

    /** Texto de um {@code .acsl}; os avisos vão para {@code warnings}. */
    public static String formatAcsl(String text, List<String> warnings) {
        AcslFileFormatter f = new AcslFileFormatter();
        String out = f.acsl(text, "<acsl>");
        warnings.addAll(f.warnings);
        return out;
    }

    /** Texto de um {@code ghost_operations.ci}; os avisos vão para {@code warnings}. */
    public static String formatGhost(String text, List<String> warnings) {
        AcslFileFormatter f = new AcslFileFormatter();
        String out = f.ghost(text, "<ghost>");
        warnings.addAll(f.warnings);
        return out;
    }

    // ---- .acsl --------------------------------------------------------------------------------

    private String acsl(String text, String where) {
        StringBuilder out = new StringBuilder(text.length());
        AcslStatements.walk(text, new AcslStatements.Visitor() {
            @Override
            public void text(int from, int to) {
                out.append(text, from, to);
            }

            @Override
            public void axiomaticOpen(String name, int from, int bodyFrom) {
                out.append(text, from, bodyFrom);
            }

            @Override
            public void axiomaticClose(int at) {
                out.append('}');
            }

            @Override
            public void label(int from, int to) {
                out.append(text, from, to);
            }

            @Override
            public void statement(int from, int to, boolean inAxiomatic) {
                out.append(AcslFileFormatter.this.statement(text.substring(from, to), inAxiomatic, where));
            }
        });
        return out.toString();
    }

    /** Um statement completo (com o ';' final, se houver). */
    private String statement(String st, boolean inAxiomatic, String where) {
        String trimmedEnd = st.endsWith(";") ? st.substring(0, st.length() - 1) : st;
        String semi = st.endsWith(";") ? ";" : "";
        String keyword = clauseKeyword(trimmedEnd);
        if (keyword != null) {
            int bodyStart = AcslStatements.skipWhitespace(trimmedEnd, keyword.length());
            String head = trimmedEnd.substring(0, bodyStart);
            String body = trimmedEnd.substring(bodyStart);
            String formatted = LOCATION_CLAUSES.contains(keyword) ? locations(body, where) : term(body, where, 0);
            return formatted == null ? st : head + formatted + semi;
        }
        String first = AcslStatements.wordAt(trimmedEnd, 0);
        if (first == null) return st;
        switch (first) {
            case "predicate", "logic" -> {
                int eq;
                try {
                    eq = AcslParser.header(stripComments(trimmedEnd)).bodyOffset();
                } catch (ParseException e) {
                    warn(where, trimmedEnd, e);
                    return st;
                }
                if (eq < 0 || hasComment(trimmedEnd)) return st;
                int bodyStart = AcslStatements.skipWhitespace(trimmedEnd, eq);
                int mode = first.equals("logic") ? 2 : (inAxiomatic ? 0 : 1);
                String formatted = term(trimmedEnd.substring(bodyStart), where, mode);
                return formatted == null ? st : trimmedEnd.substring(0, bodyStart) + formatted + semi;
            }
            case "axiom", "lemma", "admit", "check" -> {
                int colon = trimmedEnd.indexOf(':');
                if (colon < 0) return st;
                int bodyStart = AcslStatements.skipWhitespace(trimmedEnd, colon + 1);
                String formatted = term(trimmedEnd.substring(bodyStart), where, 0);
                return formatted == null ? st : trimmedEnd.substring(0, bodyStart) + formatted + semi;
            }
            default -> {
                return st;
            }
        }
    }

    /** Palavra-chave de cláusula no início ({@code loop invariant} conta como uma). */
    private static String clauseKeyword(String st) {
        String w = AcslStatements.wordAt(st, 0);
        if (w == null) return null;
        if (w.equals("loop")) {
            int j = AcslStatements.skipWhitespace(st, 4);
            String w2 = AcslStatements.wordAt(st, j);
            if (w2 == null) return null;
            String k = "loop " + w2;
            if (!CLAUSES.contains(k) && !LOCATION_CLAUSES.contains(k)) return null;
            // mantém o espaço original entre "loop" e a segunda palavra
            return st.substring(0, j + w2.length()).equals("loop " + w2) ? k : null;
        }
        return CLAUSES.contains(w) || LOCATION_CLAUSES.contains(w) ? w : null;
    }

    // ---- ghost_operations.ci ------------------------------------------------------------------

    private String ghost(String text, String where) {
        StringBuilder out = new StringBuilder(text.length());
        int i = 0;
        while (i < text.length()) {
            int open = text.indexOf("/*@", i);
            if (open < 0) {
                out.append(text, i, text.length());
                break;
            }
            int close = text.indexOf("*/", open + 3);
            if (close < 0) {
                out.append(text, i, text.length());
                break;
            }
            out.append(text, i, open + 3);
            String inner = text.substring(open + 3, close);
            if (inner.stripLeading().startsWith("ghost")) {
                out.append(ghostClauses(inner, where));
            } else {
                out.append(acsl(inner, where));
            }
            out.append("*/");
            i = close + 2;
        }
        return out.toString();
    }

    /** Linhas {@code @ ensures ...;} do contrato de uma função ghost. */
    private String ghostClauses(String block, String where) {
        String[] lines = block.split("\n", -1);
        StringBuilder out = new StringBuilder(block.length());
        for (int k = 0; k < lines.length; k++) {
            String line = lines[k];
            Matcher m = GHOST_CLAUSE.matcher(line);
            if (m.matches()) {
                String body = m.group(4);
                String formatted = m.group(2).equals("assigns") ? locations(body, where) : term(body, where, 0);
                if (formatted != null) {
                    line = m.group(1) + m.group(2) + m.group(3) + formatted + m.group(5);
                }
            }
            out.append(line);
            if (k < lines.length - 1) out.append('\n');
        }
        return out.toString();
    }

    // ---- corpos -------------------------------------------------------------------------------

    /**
     * Corpo reimpresso; {@code null} se não se consegue ler. {@code mode}: 0 cláusula/axioma/predicate
     * num axiomatic, 1 predicate fora de axiomatic, 2 corpo de logic.
     */
    private String term(String body, String where, int mode) {
        if (body.isBlank() || hasComment(body)) return null;
        try {
            Expr e = AcslParser.parse(body);
            return switch (mode) {
                case 1 -> AcslPrinter.printTopLevelPredicateBody(e);
                case 2 -> AcslPrinter.printLogicBody(e);
                default -> AcslPrinter.print(e);
            };
        } catch (ParseException | IndexOutOfBoundsException e) {
            warn(where, body, e);
            return null;
        }
    }

    /** {@code a, b[0 .. n], *(p + (0 .. 9))}: cada local reimpresso. */
    private String locations(String body, String where) {
        if (body.isBlank() || hasComment(body)) return null;
        List<String> parts = splitTopLevel(body);
        List<String> printed = new ArrayList<>();
        for (String part : parts) {
            String f = term(part.trim(), where, 0);
            if (f == null) return null;
            printed.add(f);
        }
        return String.join(", ", printed);
    }

    private void warn(String where, String text, Exception e) {
        String t = text.replaceAll("\\s+", " ").trim();
        warnings.add(where + ": " + e.getMessage() + " — " + (t.length() > 160 ? t.substring(0, 160) + "…" : t));
    }

    // ---- texto --------------------------------------------------------------------------------

    private static boolean hasComment(String s) {
        return s.contains("/*") || s.contains("//");
    }

    private static String stripComments(String s) {
        return s.replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("//[^\\n]*", "");
    }

    /** Partes separadas por ',' fora de parênteses, colchetes e chaves. */
    private static List<String> splitTopLevel(String s) {
        List<String> parts = new ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '(' || c == '[' || c == '{') depth++;
            else if (c == ')' || c == ']' || c == '}') depth--;
            else if (c == ',' && depth == 0) {
                parts.add(s.substring(start, i));
                start = i + 1;
            }
        }
        parts.add(s.substring(start));
        return parts;
    }
}
