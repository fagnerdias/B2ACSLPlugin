package com.example.bxml;

/**
 * Nomes do contrato ghost de uma operação, num só lugar e qualificados pela raiz abstrata:
 *
 * <ul>
 *   <li>slug {@code <Raiz>__<op>} (o mesmo nome da função C que o Atelier B gera, caixa preservada;
 *       a inicialização é {@code <Raiz>__INITIALISATION});
 *   <li>função ghost {@code ghost_<Raiz>__<op>} (em {@code ghost_operations.ci});
 *   <li>predicado {@code ghost__<Raiz>__<op>} (declarado no {@code .acsl} para o {@code
 *       -acsl-import} aceitar {@code assert ghost__<Raiz>__<op>(…)}, que o pós-processamento do
 *       {@code merged_code.c} troca pela chamada {@code ghost ghost_<Raiz>__<op>(…)}).
 * </ul>
 *
 * <p>Antes o nome era só a operação em minúsculas ({@code ghost__add}, função {@code add}): duas
 * máquinas com a mesma operação (railmap {@code setprev}) davam duas funções ghost iguais, e uma
 * operação chamada {@code printf}/{@code exit}/{@code main} (P08) dava uma função ghost com o nome
 * de uma função C.
 */
public final class GhostNames {

    public static final String FUNCTION_PREFIX = "ghost_";
    public static final String PREDICATE_PREFIX = "ghost__";
    public static final String INITIALISATION = "INITIALISATION";

    private GhostNames() {}

    /** {@code <Raiz>__<op>}, com {@code -} trocado por {@code _}. */
    public static String slug(String root, String operation) {
        String op = operation == null || operation.isBlank() ? "operation" : operation.trim().replace('-', '_');
        if (INITIALISATION.equalsIgnoreCase(op)) op = INITIALISATION;
        String r = root == null ? "" : root.trim().replace('-', '_');
        return r.isEmpty() ? op : r + "__" + op;
    }

    public static String initialisationSlug(String root) {
        return slug(root, INITIALISATION);
    }

    /** Função ghost {@code ghost_<slug>}. */
    public static String function(String slug) {
        return FUNCTION_PREFIX + slug;
    }

    /** Predicado {@code ghost__<slug>}. */
    public static String predicate(String slug) {
        return PREDICATE_PREFIX + slug;
    }

    /** O slug de uma função ghost ({@code ghost_<slug>}), ou {@code null} se não tiver o prefixo. */
    public static String slugOfFunction(String ghostFunction) {
        if (ghostFunction == null || !ghostFunction.startsWith(FUNCTION_PREFIX)
                || ghostFunction.startsWith(PREDICATE_PREFIX)) {
            return null;
        }
        return ghostFunction.substring(FUNCTION_PREFIX.length());
    }

    public static boolean isInitialisationSlug(String slug) {
        return slug != null && slug.endsWith("__" + INITIALISATION);
    }
}
