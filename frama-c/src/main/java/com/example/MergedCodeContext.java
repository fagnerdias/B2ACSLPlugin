package com.example;

import java.nio.file.Path;
import java.util.Set;

/**
 * Dados que variam por etapa da cadeia de pós-processamento de {@code merged_code.c} (ver {@link
 * MergedCodePostProcessingStage} e a lista ordenada em {@code FramaCRunner}): o próprio ficheiro
 * fundido, o {@code ghost_operations.ci} de onde algumas etapas leem texto ghost bruto e os
 * símbolos de biblioteca ACSL cujos lemas podem ser anexados ao fim do ficheiro. Nem toda etapa
 * usa todos os campos — cada uma lê só os que precisa. {@code ghostNames} é o mapa único de nomes
 * ghost → reais ({@link GhostNameResolver}), construído uma vez a partir do {@code .ci} e das
 * declarações lógicas do merged code recém-importado.
 */
record MergedCodeContext(
        Path mergedC,
        Path ghostCi,
        Set<String> allowedLibSymbolsForLemmas,
        GhostNameResolver ghostNames) {}
