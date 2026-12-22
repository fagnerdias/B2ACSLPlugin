package com.example.bxml;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;


/**
 * Nomes do universo ghost ({@code ghost_operations.ci}) de uma máquina: um mapa direto nome → nome
 * ghost, aplicado numa só passada por identificador inteiro. Duas regras, cada uma com a sua
 * inversa fixa (tirar o prefixo, GhostNameResolver, no merged code): um símbolo do projeto tem
 * nome ghost {@code dummy_} + o nome real; um símbolo da biblioteca tem {@code dlib_} + o nome da
 * biblioteca ({@link #prefixLibrary}), de modo que uma variável B chamada {@code first} e a função
 * {@code first} da biblioteca nunca têm o mesmo nome ghost:
 *
 * <ul>
 *   <li>valor enumerado {@code v} / {@code M__v} → {@code dummy_M__v} (sem o {@code (integer)} que o
 *       contrato real põe na constante C de enumeração);
 *   <li>conjunto enumerado {@code S} / {@code M_S} → {@code dummy_M_S};
 *   <li>conjuntos da biblioteca {@code NAT}, {@code NAT1}, {@code INT}, {@code BOOL} → {@code dlib_X};
 *   <li>compreensão {@code M__set_comprehension_k} → {@code dummy_M__set_comprehension_k};
 *   <li>constante concreta {@code c} → {@code dummy_c}; variável abstrata {@code v} → {@code dummy_v}.
 * </ul>
 *
 * <p>O texto ghost é gerado com os nomes B; a qualificação dos símbolos repetidos ({@code
 * dummy_cnt} → {@code dummy_CntA_cnt}) é feita uma vez sobre a seção inteira pela tabela de símbolos
 * ({@link ProjectSymbolTable#qualifyGhostSection}), porque as declarações do axiomatic ghost são
 * tipadas pelo nome B. Substitui os passos encadeados ({@code prefixEnumValuesForGhost}, {@code
 * prefixEnumeratedSetsForGhost}, {@code prefixGlobalLogicSetsForGhost}, {@code
 * prefixSetComprehensionsForGhost}, {@code ghostDummyConcreteRefs}, {@code
 * prefixAbstractVarsForGhost}), que dependiam da ordem e de guardas {@code (?<!dummy_)}. Um
 * identificador logo depois de {@code \} (builtin: {@code \length}) nunca é um nome do mapa.
 */
public final class GhostNamespace {

    /** Prefixo ghost de um símbolo do projeto (variável, constante, conjunto, valor, helper). */
    public static final String PREFIX = "dummy_";
    /** Prefixo ghost de um símbolo da biblioteca (função, predicado ou constante de aridade 0). */
    public static final String LIB_PREFIX = "dlib_";
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    private static final Pattern COMPREHENSION = Pattern.compile("(?:\\w+__)?set_comprehension_\\d+");
    /** Constantes de aridade 0 da biblioteca (os conjuntos predefinidos de B). */
    /** Constantes da biblioteca ({@code NAT}, {@code BOOL}, {@code succ}): as do manifesto. */
    static final Set<String> LIB_CONSTANTS = com.example.acsl.LibManifest.load().constantNames();
    private static final String INTEGER_CAST = "(integer)";

    /** nome no texto → nome ghost. */
    private final Map<String, String> names;
    /** nomes ghost de valores enumerados: o {@code (integer)} logo antes sai junto. */
    private final Set<String> enumValueGhostNames;

    private GhostNamespace(Map<String, String> names, Set<String> enumValueGhostNames) {
        this.names = names;
        this.enumValueGhostNames = enumValueGhostNames;
    }

    /**
     * O mapa da máquina de {@code ctx}: valores e conjuntos enumerados (próprios e visíveis), os
     * conjuntos da biblioteca, as constantes concretas e as variáveis abstratas dadas.
     */
    static GhostNamespace of(
            BxmlTranslateContext ctx,
            List<BxmlSetsTranslator.EnumeratedSetInfo> enumeratedSets,
            Set<String> concreteConstants,
            Set<String> abstractVars) {
        Map<String, String> names = new LinkedHashMap<>();
        Set<String> enumGhost = new java.util.HashSet<>();
        Map<String, String> enumRenames = ctx == null ? Map.of() : ctx.enumValueRenames();
        if (enumRenames != null) {
            List<Map.Entry<String, String>> entries = new ArrayList<>(enumRenames.entrySet());
            entries.sort((a, b) -> Integer.compare(length(b.getValue()), length(a.getValue())));
            for (Map.Entry<String, String> e : entries) {
                String bName = e.getKey();
                if (bName == null || bName.isBlank()) continue;
                String acsl = e.getValue();
                String ghost = PREFIX + (acsl != null && !acsl.isBlank() ? acsl : bName);
                if (acsl != null && !acsl.isBlank()) names.putIfAbsent(acsl, ghost);
                names.putIfAbsent(bName, ghost);
                enumGhost.add(ghost);
            }
        }
        if (enumeratedSets != null) {
            List<BxmlSetsTranslator.EnumeratedSetInfo> sorted = new ArrayList<>(enumeratedSets);
            sorted.sort((a, b) -> Integer.compare(length(b.setName()), length(a.setName())));
            for (BxmlSetsTranslator.EnumeratedSetInfo set : sorted) {
                if (set.setName() == null || set.setName().isBlank()) continue;
                String ghost = set.dummySetLogicName();
                names.putIfAbsent(set.setName(), ghost);
                names.putIfAbsent(BxmlSetsTranslator.enumeratedSetAcslName(set.machineName(), set.setName()), ghost);
            }
        }
        for (String s : LIB_CONSTANTS) names.putIfAbsent(s, LIB_PREFIX + s);
        if (concreteConstants != null) {
            for (String c : concreteConstants) names.putIfAbsent(c, PREFIX + c);
        }
        if (abstractVars != null) {
            for (String v : abstractVars) names.putIfAbsent(v, PREFIX + v);
        }
        return new GhostNamespace(names, enumGhost);
    }

    private static int length(String s) {
        return s == null ? 0 : s.length();
    }

    /** {@code text} com cada identificador do mapa (e cada compreensão) pelo seu nome ghost. */
    String apply(String text) {
        if (text == null || text.isEmpty()) return text;
        Matcher m = IDENTIFIER.matcher(text);
        StringBuilder out = new StringBuilder(text.length() + 16);
        int last = 0;
        while (m.find()) {
            int start = m.start();
            if (start > 0) {
                char before = text.charAt(start - 1);
                if (Character.isDigit(before) || before == '\\') continue;
            }
            String id = m.group();
            String ghost = names.get(id);
            if (ghost == null && !id.startsWith(PREFIX) && COMPREHENSION.matcher(id).matches()) ghost = PREFIX + id;
            if (ghost == null) continue;
            out.append(text, last, start);
            if (enumValueGhostNames.contains(ghost) && endsWith(out, INTEGER_CAST)) {
                out.setLength(out.length() - INTEGER_CAST.length());
            }
            out.append(ghost);
            last = m.end();
        }
        out.append(text, last, text.length());
        return out.toString();
    }

    /**
     * {@code text} com cada símbolo da biblioteca em posição de chamada ({@code first(…)}) e cada
     * constante de aridade 0 da biblioteca ({@code NAT}) por {@code dlib_} + o nome. Um parâmetro,
     * ligador, local ou variável com nome de símbolo da biblioteca ({@code id}, {@code first},
     * {@code length}) não está em posição de chamada e fica como está. Um identificador logo depois
     * de {@code \} (builtin) ou de {@code .} (campo) nunca é da biblioteca.
     */
    static String prefixLibrary(String text) {
        if (text == null || text.isEmpty()) return text;
        Set<String> functions = com.example.acsl.LibManifest.load().symbolNames();
        Matcher m = IDENTIFIER.matcher(text);
        StringBuilder out = new StringBuilder(text.length() + 16);
        int last = 0;
        while (m.find()) {
            int start = m.start();
            if (start > 0) {
                char before = text.charAt(start - 1);
                if (Character.isDigit(before) || before == '\\' || before == '.') continue;
            }
            String id = m.group();
            boolean library = LIB_CONSTANTS.contains(id) || (functions.contains(id) && callFollows(text, m.end()));
            if (!library) continue;
            out.append(text, last, start).append(LIB_PREFIX).append(id);
            last = m.end();
        }
        out.append(text, last, text.length());
        return out.toString();
    }

    private static boolean callFollows(String text, int from) {
        int i = from;
        while (i < text.length() && Character.isWhitespace(text.charAt(i))) i++;
        return i < text.length() && text.charAt(i) == '(';
    }

    private static boolean endsWith(StringBuilder sb, String suffix) {
        int n = sb.length(), k = suffix.length();
        return n >= k && sb.substring(n - k).equals(suffix);
    }
}
