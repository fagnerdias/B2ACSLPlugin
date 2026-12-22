package com.example;

/**
 * Nome real (do {@code merged_code.c}) de cada identificador {@code dummy_X} do universo ghost
 * ({@code ghost_operations.ci}) — uma só política para todo texto ghost que entra no merged code
 * (ver {@link GhostSpecText#toReal}).
 *
 * <p>É a inversa fixa das duas regras de nomes do ghost (GhostNamespace, no translate): um símbolo
 * do projeto é {@code dummy_} + o seu nome real — constantes e variáveis pelo nome lógico da tabela
 * de símbolos, conjuntos {@code dummy_M_S} (o conjunto lógico {@code M_S}, não o typedef {@code
 * M__S} do {@code enum} C), valores {@code dummy_M__v}, compreensões {@code
 * dummy_M__set_comprehension_k} —, e um símbolo da biblioteca é {@code dlib_} + o seu nome. Não há
 * tentativa entre candidatos nem consulta às declarações do merged code.
 */
public final class GhostNameResolver {

    static final String PREFIX = com.example.bxml.GhostNamespace.PREFIX;
    static final String LIB_PREFIX = com.example.bxml.GhostNamespace.LIB_PREFIX;

    private static final GhostNameResolver STANDARD = new GhostNameResolver();

    private GhostNameResolver() {}

    /** A regra de nomes do ghost (a única). */
    public static GhostNameResolver standard() {
        return STANDARD;
    }

    /**
     * O nome real de {@code dummyName} ({@code dummy_X} / {@code dlib_X} → {@code X}); um nome sem
     * prefixo volta igual.
     */
    public String realName(String dummyName) {
        if (dummyName == null) {
            return null;
        }
        if (dummyName.startsWith(PREFIX)) {
            return dummyName.substring(PREFIX.length());
        }
        if (dummyName.startsWith(LIB_PREFIX)) {
            return dummyName.substring(LIB_PREFIX.length());
        }
        return dummyName;
    }
}
