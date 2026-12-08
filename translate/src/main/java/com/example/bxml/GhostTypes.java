package com.example.bxml;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tipo do universo ghost isolado ({@code ghost_operations.ci}, lido sem {@code types.acsl}) a
 * partir do tipo ACSL real, num só lugar (eixo E6e):
 * <ul>
 *   <li>{@code Set}/{@code Tuple}/{@code Relation}/{@code Function} viram {@code DSet}/{@code
 *       DTuple}/{@code DRelation} em toda profundidade ({@code Function<A,B>} é sinónimo de
 *       {@code Relation<A,B>});</li>
 *   <li>um alias de relação gerado pela tradução ({@link TupleCodomainTypeRegistry}) vira {@code
 *       DRelation} pelo par de tipos de que foi gerado, sem decodificar o nome achatado;</li>
 *   <li>escalares, {@code \list<..>} e parâmetros de tipo ficam como estão.</li>
 * </ul>
 * A inversa exata é {@code GhostSpecText.toReal} ({@code DSet}/{@code DTuple}/{@code DRelation} →
 * {@code Set}/{@code Tuple}/{@code Relation}; o alias volta como a instância genérica igual a ele).
 * Um nome achatado de que nenhum tipo foi gerado, ou um tipo vazio, é AVISO e {@link Unsupported},
 * nunca um tipo por omissão.
 */
final class GhostTypes {

    private GhostTypes() {}

    private static final Pattern GENERIC_HEAD =
            Pattern.compile("(?<![\\w\\\\])(Set|Tuple|Relation|Function)(?=\\s*<)");
    private static final Pattern FLAT_RELATION_NAME =
            Pattern.compile("(?<![\\w\\\\])(?:Relation|Function)_\\w+");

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
        Matcher flat = FLAT_RELATION_NAME.matcher(text);
        StringBuilder expanded = new StringBuilder(text.length());
        while (flat.find()) {
            flat.appendReplacement(expanded, Matcher.quoteReplacement(flatAlias(flat.group())));
        }
        flat.appendTail(expanded);
        Matcher head = GENERIC_HEAD.matcher(expanded);
        StringBuilder out = new StringBuilder(expanded.length());
        while (head.find()) {
            head.appendReplacement(out, "Function".equals(head.group(1)) ? "DRelation" : "D" + head.group(1));
        }
        head.appendTail(out);
        return out.toString();
    }

    /** Alias de relação gerado → {@code DRelation<A, B >} pelos tipos que o geraram. */
    private static String flatAlias(String name) {
        List<String> pair = TupleCodomainTypeRegistry.pairOf(name);
        if (pair == null) {
            return unsupported("alias " + name + " sem tipo registado");
        }
        return ("DRelation<" + part(pair.get(0)) + ", " + part(pair.get(1)) + " >").replaceAll(">(?=>)", "> ");
    }

    /** Parte de uma relação: D-tipos em toda profundidade, vírgulas seguidas de um espaço. */
    private static String part(String acslType) {
        return BxmlComprehensionRegistry.normalizeTypeSpacing(inText(acslType.trim()).replaceAll(",\\s*", ", "));
    }

    private static String unsupported(String what) {
        TranslationWarnings.add("AVISO: " + what + " no universo ghost.");
        return Unsupported.marker(what);
    }
}
