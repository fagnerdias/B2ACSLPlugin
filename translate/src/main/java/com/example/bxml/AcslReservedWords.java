package com.example.bxml;

import java.util.Set;

/**
 * Nomes que um identificador B não pode ter no texto lido pelo {@code -acsl-import} (eixo E5e): as
 * palavras-chave do C, que o parser do ACSL do Frama-C reserva sempre; os tipos lógicos do ACSL
 * ({@code integer}, {@code real}, {@code boolean}); {@code set}, rejeitado pelo {@code
 * -acsl-import} (Customer_estr); e os tipos C padrão que os {@code .c} gerados veem por {@code
 * <stdint.h>}/{@code <stddef.h>} (um nome de {@code typedef} é um token de tipo: a constante B
 * {@code uint16_t} do safetyflasher era "[Syntax error] uint16_t"). As palavras de cláusula do ACSL
 * ({@code requires}, {@code ensures}, {@code check}, ...) só são palavras-chave no início de uma
 * cláusula e servem de identificador (parâmetro {@code check} do xor_integrity), então não entram.
 * A tabela de símbolos dá a um nome reservado o sufixo {@code _b}, no lado real e no ghost.
 */
final class AcslReservedWords {

    private AcslReservedWords() {}

    static final String SUFFIX = "_b";

    private static final Set<String> WORDS = Set.of(
            // C
            "auto", "break", "case", "char", "const", "continue", "default", "do", "double",
            "else", "enum", "extern", "float", "for", "goto", "if", "inline", "int", "long",
            "register", "restrict", "return", "short", "signed", "sizeof", "static", "struct",
            "switch", "typedef", "union", "unsigned", "void", "volatile", "while", "_Bool",
            // tipos lógicos do ACSL e set (-acsl-import)
            "integer", "real", "boolean", "set",
            // <stdint.h>, <stddef.h>
            "int8_t", "int16_t", "int32_t", "int64_t", "uint8_t", "uint16_t", "uint32_t",
            "uint64_t", "int_least8_t", "int_least16_t", "int_least32_t", "int_least64_t",
            "uint_least8_t", "uint_least16_t", "uint_least32_t", "uint_least64_t", "int_fast8_t",
            "int_fast16_t", "int_fast32_t", "int_fast64_t", "uint_fast8_t", "uint_fast16_t",
            "uint_fast32_t", "uint_fast64_t", "intptr_t", "uintptr_t", "intmax_t", "uintmax_t",
            "size_t", "ptrdiff_t", "wchar_t");

    static boolean contains(String name) {
        return name != null && WORDS.contains(name);
    }

    /** {@code name}, ou {@code name_b} quando é reservado. */
    static String safe(String name) {
        return contains(name) ? name + SUFFIX : name;
    }
}
