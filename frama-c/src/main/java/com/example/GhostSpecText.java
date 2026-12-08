package com.example;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Texto do universo ghost ({@code ghost_operations.ci}) convertido para o do {@code merged_code.c}
 * — a mesma conversão para o ensures emendado de um marcador ANY, para a limpeza global do merged
 * code e para os blocos ghost colocados acima das funções.
 */
public final class GhostSpecText {

    private GhostSpecText() {}

    private static final Pattern DUMMY_IDENTIFIER = Pattern.compile("\\b(?:dummy|dlib)_[A-Za-z0-9_]+\\b");

    /**
     * Cada {@code dummy_X}/{@code dlib_X} (palavra inteira) pelo nome real de {@code names}, e {@code DSet<}/{@code
     * DTuple<}/{@code DRelation<} pelos tipos reais: o bloco {@code axiomatic dummy_ghost} que
     * declara os D-prefixados não entra no merged code, os reais vêm de {@code types.acsl}.
     */
    public static String toReal(String text, GhostNameResolver names) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        Matcher m = DUMMY_IDENTIFIER.matcher(text);
        StringBuilder sb = new StringBuilder(text.length());
        while (m.find()) {
            m.appendReplacement(sb, Matcher.quoteReplacement(names.realName(m.group())));
        }
        m.appendTail(sb);
        return sb.toString()
                .replaceAll("\\bDSet<", "Set<")
                .replaceAll("\\bDTuple<", "Tuple<")
                .replaceAll("\\bDRelation<", "Relation<");
    }

    /**
     * Comparações com {@code \true}/{@code \false} dos blocos ghost de operação em 0/1, alinhadas a
     * {@code _Bool} (só para esses blocos, não para o merged code inteiro).
     */
    static String normalizeIntegerBoolComparisons(String ghostText) {
        if (ghostText == null || ghostText.isEmpty()) {
            return ghostText;
        }
        return ghostText
                .replaceAll("==\\s*\\\\false\\b", "== 0")
                .replaceAll("==\\s*\\\\true\\b", "== 1")
                .replaceAll("!=\\s*\\\\false\\b", "!= 0")
                .replaceAll("!=\\s*\\\\true\\b", "!= 1");
    }
}
