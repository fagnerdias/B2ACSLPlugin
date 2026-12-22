package com.example.bxml;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tipo do universo ghost isolado ({@code ghost_operations.ci}, lido sem {@code types.acsl}) a
 * partir do tipo ACSL real, num só lugar (eixo E6e):
 * <ul>
 *   <li>{@code Set}/{@code Tuple}/{@code Relation}/{@code Function} viram {@code DSet}/{@code
 *       DTuple}/{@code DRelation} em toda profundidade ({@code Function<A,B>} é sinónimo de
 *       {@code Relation<A,B>});</li>
 *   <li>escalares, {@code \list<..>} e parâmetros de tipo ficam como estão.</li>
 * </ul>
 * A inversa exata é {@code GhostSpecText.toReal} ({@code DSet}/{@code DTuple}/{@code DRelation} →
 * {@code Set}/{@code Tuple}/{@code Relation}). Um tipo vazio é AVISO e {@link Unsupported}, nunca um
 * tipo por omissão.
 */
final class GhostTypes {

    private GhostTypes() {}

    private static final Pattern GENERIC_HEAD =
            Pattern.compile("(?<![\\w\\\\])(Set|Tuple|Relation|Function)(?=\\s*<)");

    /** O tipo ghost de um tipo real ({@code logic T x}, parâmetro, ligador). */
    static String of(String realType) {
        if (realType == null || realType.isBlank()) {
            return unsupported("tipo lógico vazio");
        }
        return inText(realType.trim());
    }

    /** Cada tipo dentro de um texto ACSL (assinatura, {@code ensures}, ligadores) no universo ghost. */
    static String inText(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        Matcher head = GENERIC_HEAD.matcher(text);
        StringBuilder out = new StringBuilder(text.length());
        while (head.find()) {
            head.appendReplacement(out, "Function".equals(head.group(1)) ? "DRelation" : "D" + head.group(1));
        }
        head.appendTail(out);
        return out.toString();
    }

    private static String unsupported(String what) {
        TranslationWarnings.add("AVISO: " + what + " no universo ghost.");
        return Unsupported.marker(what);
    }
}
