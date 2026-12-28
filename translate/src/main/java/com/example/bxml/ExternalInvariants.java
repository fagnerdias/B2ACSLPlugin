package com.example.bxml;

import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Nomes dos predicados de invariante das outras máquinas de que uma raiz depende.
 *
 * <p>{@code imported}: máquinas instanciadas pela raiz (fecho transitivo de IMPORTS/EXTENDS/INCLUDES).
 * O estado delas é parte do estado da raiz, que o altera chamando as operações delas: o invariante é
 * {@code requires} e {@code ensures} de cada operação, e {@code ensures} da INITIALISATION, que chama
 * a inicialização delas.
 *
 * <p>{@code seenOnly}: máquinas apenas vistas (SEES/USES). É leitura: só {@code requires}. Uma máquina
 * importada e vista conta como importada.
 */
public record ExternalInvariants(List<String> imported, List<String> seenOnly) {

    public static final ExternalInvariants NONE = new ExternalInvariants(List.of(), List.of());

    public ExternalInvariants {
        Set<String> importedNames = new LinkedHashSet<>(imported);
        Set<String> seenNames = new LinkedHashSet<>(seenOnly);
        seenNames.removeAll(importedNames);
        imported = List.copyOf(importedNames);
        seenOnly = List.copyOf(seenNames);
    }

    /** Os invariantes das máquinas dadas, na ordem delas e, em cada uma, da abstração à implementação. */
    public static ExternalInvariants of(
            List<String> importedMachineNames, List<String> seenMachineNames, Path bxmlDirectory) {
        return new ExternalInvariants(
                BxmlInvariantTranslator.listMachineInvariantPredicateNames(importedMachineNames, bxmlDirectory),
                BxmlInvariantTranslator.listMachineInvariantPredicateNames(seenMachineNames, bxmlDirectory));
    }

    /** {@code own}, depois as importadas, depois as só vistas; sem repetição. */
    public List<String> requiresAfter(List<String> own) {
        Set<String> names = new LinkedHashSet<>(own);
        names.addAll(imported);
        names.addAll(seenOnly);
        return List.copyOf(names);
    }

    /** {@code own}, depois as importadas; sem repetição. */
    public List<String> ensuresAfter(List<String> own) {
        Set<String> names = new LinkedHashSet<>(own);
        names.addAll(imported);
        return List.copyOf(names);
    }
}
