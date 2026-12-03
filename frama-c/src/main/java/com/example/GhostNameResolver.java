package com.example;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Nome real (do {@code merged_code.c}) de cada identificador {@code dummy_X} do universo ghost
 * ({@code ghost_operations.ci}) — uma só política para todo texto ghost que entra no merged code
 * (ver {@link GhostSpecText#toReal}).
 *
 * <p>Antes havia três: o ensures de um marcador ANY emendado cru e depois {@code replaceAll(
 * "\\bdummy_", "")} em tudo ({@code dummy_Histograma__COR} virava {@code Histograma__COR}, o
 * typedef do {@code enum} C, e não o conjunto lógico {@code Histograma_COR}: P25), e a escolha do
 * 623eacb só para os blocos ghost das operações, com {@code replace} sem limite de palavra, uma
 * regex de declaração que podia casar um uso num {@code reads} e uma variável qualificada {@code
 * dummy_M__v} tomada por conjunto.
 *
 * <p>Fontes: as declarações do {@code .ci} (que {@code dummy_X} é um conjunto {@code DSet}) e as
 * declarações LÓGICAS do merged code ({@code logic}/{@code predicate}); um typedef, um {@code enum}
 * ou uma global C nunca é candidato. Regra:
 *
 * <ul>
 *   <li>compreensão ({@code dummy_M__set_comprehension_k}) → {@code M__set_comprehension_k};
 *   <li>{@code dummy_M__x} cujo {@code M__x} é nome lógico declarado → {@code M__x} (variável ou
 *       valor qualificado);
 *   <li>conjunto {@code dummy_M__S} ({@code DSet} no {@code .ci}) → {@code M_S} ou {@code S}, o
 *       primeiro declarado; sem nenhum, {@code S};
 *   <li>o resto → sem o prefixo.
 * </ul>
 */
public final class GhostNameResolver {

    static final String PREFIX = "dummy_";

    /** {@code logic DSet<...> dummy_X;} no {@code .ci} (uma linha; o tipo pode ter genéricos aninhados). */
    private static final Pattern GHOST_SET_DECLARATION =
            Pattern.compile("\\blogic\\s+DSet<[^;\\n]*>\\s+(dummy_[A-Za-z0-9_]+)\\s*;");

    /**
     * Nome declarado por {@code logic <tipo> NOME} seguido de {@code ;}, {@code =}, {@code reads} ou
     * dos parâmetros (com genéricos opcionais {@code <A>}); numa só linha.
     */
    private static final Pattern LOGIC_DECLARATION =
            Pattern.compile(
                    "\\blogic\\s+[^;=(){}\\n]*?\\b([A-Za-z_]\\w*)\\s*(?:;|=|\\breads\\b|(?:<[^<>();\\n]*>)?\\s*\\()");

    private static final Pattern PREDICATE_DECLARATION = Pattern.compile("\\bpredicate\\s+([A-Za-z_]\\w*)");

    private final Set<String> ghostSetNames;
    private final Set<String> logicNames;
    private final boolean mergedCodeKnown;

    private GhostNameResolver(Set<String> ghostSetNames, Set<String> logicNames, boolean mergedCodeKnown) {
        this.ghostSetNames = ghostSetNames;
        this.logicNames = logicNames;
        this.mergedCodeKnown = mergedCodeKnown;
    }

    /**
     * @param ghostCiText texto de {@code ghost_operations.ci} (ou {@code null})
     * @param mergedCode texto do merged code com as declarações lógicas importadas; {@code null} fora
     *     do merge (varredura de símbolos da lib), em que um conjunto qualificado fica {@code S}
     */
    public static GhostNameResolver from(String ghostCiText, String mergedCode) {
        Set<String> sets = new HashSet<>();
        if (ghostCiText != null) {
            Matcher m = GHOST_SET_DECLARATION.matcher(ghostCiText);
            while (m.find()) {
                sets.add(m.group(1));
            }
        }
        Set<String> logic = new HashSet<>();
        if (mergedCode != null) {
            Matcher m = LOGIC_DECLARATION.matcher(mergedCode);
            while (m.find()) {
                logic.add(m.group(1));
            }
            Matcher p = PREDICATE_DECLARATION.matcher(mergedCode);
            while (p.find()) {
                logic.add(p.group(1));
            }
        }
        return new GhostNameResolver(sets, logic, mergedCode != null);
    }

    /** O nome real de {@code dummyName} ({@code dummy_X}); um nome sem o prefixo volta igual. */
    public String realName(String dummyName) {
        if (dummyName == null || !dummyName.startsWith(PREFIX)) {
            return dummyName;
        }
        String rest = dummyName.substring(PREFIX.length());
        int sep = rest.lastIndexOf("__");
        if (rest.contains("set_comprehension") || sep <= 0 || sep + 2 >= rest.length()) {
            return rest;
        }
        if (logicNames.contains(rest)) {
            return rest;
        }
        if (!ghostSetNames.contains(dummyName)) {
            return rest;
        }
        String bare = rest.substring(sep + 2);
        if (mergedCodeKnown) {
            for (String candidate : List.of(rest.substring(0, sep) + "_" + bare, bare)) {
                if (logicNames.contains(candidate)) {
                    return candidate;
                }
            }
        }
        return bare;
    }

    /** Nome declarado como lógico no merged code (para testes e diagnósticos). */
    boolean isLogicName(String name) {
        return logicNames.contains(name);
    }
}
