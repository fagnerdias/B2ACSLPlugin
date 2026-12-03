package com.example.bxml;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Grafo {@code IMPORTS} do projeto B: qual máquina abstrata <em>importa</em> ({@code <Imports>}) quais
 * outras.
 *
 * <p>Visão de {@link BxmlComponentGraph#importsGraph()}: as arestas são as máquinas instanciadas
 * ({@code IMPORTS} ∪ {@code EXTENDS} ∪ {@code INCLUDES}) de toda a cadeia, atribuídas à máquina
 * abstrata raiz da cadeia {@code <Abstraction>}. Máquinas que só são alvo de
 * {@code IMPORTS} não são raízes de importação Frama-C ({@link #importedOnlyMachineNames}); a
 * especificação entra via {@code include "MaquinaImportada.acsl"} no {@code .acsl} da máquina que
 * importa.
 */
public final class BxmlImportsGraph {

    /** Par ordenado importer → imported (uma aresta por máquina referenciada em {@code IMPORTS}). */
    public record ImportsRelation(String importer, String imported) {}

    private final Map<String, List<String>> importerToImported;
    private final Map<String, List<String>> importedToImporters;

    private BxmlImportsGraph(
            Map<String, List<String>> importerToImported,
            Map<String, List<String>> importedToImporters) {
        this.importerToImported = Map.copyOf(importerToImported);
        this.importedToImporters = Map.copyOf(importedToImporters);
    }

    public static BxmlImportsGraph fromImporterToImported(Map<String, List<String>> importerToImported) {
        LinkedHashMap<String, List<String>> iti = new LinkedHashMap<>();
        LinkedHashMap<String, List<String>> ito = new LinkedHashMap<>();
        if (importerToImported != null) {
            for (Map.Entry<String, List<String>> e : importerToImported.entrySet()) {
                String importer = e.getKey();
                if (importer == null || importer.isBlank()) {
                    continue;
                }
                List<String> importedList = e.getValue() == null ? List.of() : e.getValue();
                if (importedList.isEmpty()) {
                    continue;
                }
                iti.put(importer, List.copyOf(importedList));
                for (String imported : importedList) {
                    if (imported == null || imported.isBlank()) {
                        continue;
                    }
                    ito.computeIfAbsent(imported.trim(), k -> new ArrayList<>()).add(importer);
                }
            }
        }
        iti.replaceAll((k, v) -> List.copyOf(v));
        ito.replaceAll((k, v) -> List.copyOf(v));
        return new BxmlImportsGraph(iti, ito);
    }

    private static BxmlImportsGraph empty() {
        return new BxmlImportsGraph(Map.of(), Map.of());
    }

    public List<ImportsRelation> relations() {
        List<ImportsRelation> out = new ArrayList<>();
        for (Map.Entry<String, List<String>> e : importerToImported.entrySet()) {
            for (String imported : e.getValue()) {
                out.add(new ImportsRelation(e.getKey(), imported));
            }
        }
        return List.copyOf(out);
    }

    public List<String> importedBy(String importer) {
        if (importer == null) {
            return List.of();
        }
        return importerToImported.getOrDefault(importer.trim(), List.of());
    }

    public boolean isReferencedByImports(String machineName) {
        return machineName != null && importedToImporters.containsKey(machineName.trim());
    }

    /** Máquinas que só são importadas (não são raiz de importação ACSL quando outra as inclui). */
    public Set<String> importedOnlyMachineNames() {
        return Set.copyOf(importedToImporters.keySet());
    }

    public Map<String, List<String>> importerToImportedMap() {
        return importerToImported;
    }
}
