package com.example.bxml;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.w3c.dom.Element;

/**
 * Marcador único de construção B sem tradução ACSL. A tradução continua (o texto é usado também
 * para nomes, impressões digitais e varreduras), mas a unidade que o contém — conjunção de
 * invariante, propriedade, conjunção da PRE, corpo da operação, invariante de laço, conjunção da
 * colagem — é omitida na montagem, com um WARNING ({@link TranslationWarnings}) que cita o símbolo B do marcador, como no
 * B2ACSLRules. Antes, marcadores como {@code /* TODO: Binary_Exp op='-->' *&#47;} iam para o ACSL
 * e quebravam o {@code -acsl-import} do projeto inteiro.
 *
 * <p>{@link #noRegistry} é outro marcador: o contexto de tradução não tem registo de funções (só
 * acontece nas traduções auxiliares de nomes/varreduras); não conta como "não traduzível", para a
 * numeração {@code M_invariant_k} ser a mesma em todos os contextos.
 */
public final class Unsupported {

    public static final String TAG = "B2ACSL-UNSUPPORTED";
    public static final String NO_REGISTRY_TAG = "B2ACSL-NOREG";

    /** Marcador mais interno: o de uma compreensão pode conter (já escapado) o do seu corpo. */
    private static final Pattern INNERMOST =
            Pattern.compile(TAG + ": ((?:(?!" + TAG + "|\\* ?/).)*)\\* ?/", Pattern.DOTALL);

    private static final int MAX_REASON = 80;

    private Unsupported() {}

    /** {@code /* B2ACSL-UNSUPPORTED: motivo *&#47;} */
    public static String marker(String reason) {
        return "/* " + TAG + ": " + clean(reason) + " */";
    }

    /** Marcador do elemento BXML {@code e}, com o símbolo B dele ({@link #symbol}). */
    static String of(Element e) {
        return marker(symbol(e));
    }

    /**
     * Os marcadores que {@code texts} contêm, para quem descarta o texto traduzido (corpo de lambda,
     * de SIGMA, ...) mas não o símbolo B que o impediu.
     */
    static String propagate(String... texts) {
        StringBuilder out = new StringBuilder();
        for (String reason : reasons(texts)) out.append(out.isEmpty() ? "" : " ").append(marker(reason));
        return out.toString();
    }

    /** {@code text} para dentro de um comentário ACSL, que não admite outro comentário: só o símbolo do marcador. */
    static String plain(String text) {
        return text.replace("/* " + TAG + ": ", "").replace("/*", "").replace("*/", "").trim();
    }

    /** Motivos (o símbolo B) dos marcadores de {@code texts}, sem repetição, na ordem do texto. */
    static Set<String> reasons(String... texts) {
        Set<String> out = new LinkedHashSet<>();
        for (String text : texts) {
            if (!in(text)) continue;
            Matcher m = INNERMOST.matcher(text);
            while (m.find()) {
                String r = m.group(1).replaceAll("\\s+", " ").trim();
                out.add(r.length() > MAX_REASON ? r.substring(0, MAX_REASON) + "..." : r);
            }
        }
        return out;
    }

    /**
     * Símbolo B de um elemento BXML: o operador, ou a palavra-chave da construção. Mesma tabela do
     * helper {@code bSymbol} do B2ACSLRules (BXML2ACSL.atl).
     */
    static String symbol(Element e) {
        for (String attr : new String[] {"op", "type"}) {
            if (!e.getAttribute(attr).isBlank()) return e.getAttribute(attr).trim();
        }
        return switch (e.getLocalName()) {
            case "Assert_Sub" -> "ASSERT";
            case "VAR_IN" -> "VAR";
            case "While" -> "WHILE";
            case "Witness" -> "WITNESS";
            case "Operation_Call" -> "operation call";
            case "Record" -> "rec";
            case "Struct" -> "struct";
            case "Record_Field_Access" -> "record field access";
            case "STRING_Literal" -> "string literal";
            case "Real_Literal" -> "real literal";
            case "Boolean_Exp" -> "bool";
            case "Quantified_Set" -> "set comprehension";
            default -> e.getLocalName();
        };
    }

    /** {@code /* B2ACSL-NOREG: motivo *&#47;} */
    public static String noRegistry(String reason) {
        return "/* " + NO_REGISTRY_TAG + ": " + clean(reason) + " */";
    }

    /** O texto traduzido tem uma construção sem tradução? */
    public static boolean in(String text) {
        return text != null && text.contains(TAG);
    }

    private static String clean(String reason) {
        return reason == null ? "" : reason.replace("*/", "* /").replace("/*", "/ *").trim();
    }
}
