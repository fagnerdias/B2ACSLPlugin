package com.example.bxml;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Carrega dados de OUTRAS máquinas {@code .bxml} do projeto (não a que está a ser traduzida):
 * assigns concretos, operações com {@code Becomes_In}/{@code __fc_random_counter} propagado
 * transitivamente. Extraído de {@code BxmlMachineVariables} (WMC=588) por extract-class puro:
 * nenhuma linha de lógica mudou, só o arquivo em que vive.
 */
final class CrossMachineBxmlLoader {

    private CrossMachineBxmlLoader() {}

    /** Nomes das operações da máquina abstrata cujo corpo contém {@code Becomes_In} ({@code v :: S}). */
    static Set<String> loadOperationNamesWithBecomesIn(String machineName, Path bxmlDirectory) {
        Path path = BxmlComponentGraph.machineFile(bxmlDirectory, machineName);
        if (path == null || !Files.exists(path)) return Set.of();
        try {
            Element machineEl = BxmlDocumentLoader.parseMachineElement(path);
            Set<String> result = new LinkedHashSet<>();
            NodeList ops = machineEl.getElementsByTagNameNS("*", "Operations");
            if (ops.getLength() == 0) return Set.of();
            Element operationsEl = (Element) ops.item(0);
            NodeList children = operationsEl.getChildNodes();
            for (int i = 0; i < children.getLength(); i++) {
                Node n = children.item(i);
                if (n.getNodeType() != Node.ELEMENT_NODE) continue;
                Element op = (Element) n;
                if (!"Operation".equals(op.getLocalName())) continue;
                String opName = op.getAttribute("name");
                Element body = BxmlDomUtils.firstChildElement(op, "Body");
                if (body != null && elementContainsBecomesIn(body)) {
                    result.add(opName);
                }
            }
            return result;
        } catch (Exception ignored) {
            return Set.of();
        }
    }

    private static boolean elementContainsBecomesIn(Element el) {
        if (el == null) return false;
        if ("Becomes_In".equals(el.getLocalName())) return true;
        NodeList nl = el.getChildNodes();
        for (int i = 0; i < nl.getLength(); i++) {
            Node n = nl.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            if (elementContainsBecomesIn((Element) n)) return true;
        }
        return false;
    }

    static List<String> loadConcreteAssignsForImportedMachine(String machineName, Path bxmlDirectory) {
        return loadConcreteAssignsForImportedMachine(machineName, bxmlDirectory, new LinkedHashSet<>());
    }

    /**
     * @param visited nomes de máquina já expandidos nesta chamada (evita recursão infinita se o
     *        grafo de IMPORTS tiver um ciclo, o que B não permite mas não custa proteger contra).
     *        IMPORTS é transitivo: os alvos de {@code machineName} incluem também os de tudo que
     *        {@code machineName} importa (ex.: {@code array} importa {@code iter_services} — quem
     *        chama {@code array__set_array_value} de fora precisa do assigns de ambas).
     */
    private static List<String> loadConcreteAssignsForImportedMachine(
            String machineName, Path bxmlDirectory, Set<String> visited) {
        if (machineName == null || machineName.isBlank() || !visited.add(machineName.trim())) {
            return List.of();
        }
        Element abstractEl = null;
        Path abstractPath = BxmlComponentGraph.machineFile(bxmlDirectory, machineName);
        if (abstractPath != null && Files.exists(abstractPath)) {
            try { abstractEl = BxmlDocumentLoader.parseMachineElement(abstractPath); } catch (Exception ignored) {}
        }

        // Refinamentos intermediários + implementação: as CONCRETE_VARIABLES de um refinamento são
        // globais C da máquina importada quando a implementação não declara as suas (P06: Hash_r1
        // tam/ult/resumo_c, Hash_i sem variáveis). Só com a implementação, "mensagem" e
        // "resumo_abs" saíam como globais C (Hash__mensagem, unbound) em vez de ghost.
        List<Element> chain = BxmlSetsTranslator.findRefinementChainElements(machineName, bxmlDirectory);
        if (chain.isEmpty()) return List.of();
        Element implEl = chain.get(chain.size() - 1);

        // ctx da PRÓPRIA máquina importada (não null): implementationAssignTargetWithRange precisa
        // dele para resolver o domínio da variável concreta (array/função total) e gerar
        // "Raiz__v[..]" — com ctx null, cai sempre no alvo sem colchetes ("Raiz__v"), que o
        // Frama-C rejeita como "not an assignable left value" quando v é, de facto, um array.
        BxmlTranslateContext implCtx = BxmlTranslateContext.forMachine(implEl);
        List<String> result =
                new ArrayList<>(
                        ConcreteAssignTargetResolver.listImplementationAssignTargets(
                                machineName, chain, implCtx, bxmlDirectory));

        // Cada variável da abstrata pela tabela de identidade (VariableStorageResolver): C_OWN é o
        // global M__v (já nos alvos acima quando a implementação ou um refinamento a declara; senão,
        // a da própria abstrata, como "array" de array_i), GHOST é ghost_<v> ("contents" de Fifo,
        // \list sem armazenamento C; um ghost_<v>__<campo> por campo de registo). Antes era uma
        // decisão por máquina (needsGhostAbstraction), que perdia a CONCRETE da abstrata ao lado de
        // variáveis ghost ou da implementação.
        if (abstractEl != null) {
            Map<String, VariableStorageResolver.ChainVariable> table =
                    VariableStorageResolver.table(abstractEl, chain);
            // Homônima (ProjectSymbolTable): é o símbolo da máquina instanciada que a declara; o seu
            // armazenamento e o seu frame vêm do dono, pela recursão abaixo (safetyflasher:
            // csp_safetyFlasher_input.v_watchdogLiveness_clock é a de csp_cs0Lib).
            java.util.Set<String> homonymous = ProjectSymbolTable.homonymousNamesOf(abstractEl.getAttribute("name").trim());
            List<String> ghost = new ArrayList<>();
            for (String v : BxmlMachineVariables.declaredVariableNames(abstractEl)) {
                if (homonymous.contains(v)) continue;
                VariableStorageResolver.ChainVariable cv = table.get(v);
                if (cv == null) continue;
                if (cv.storage() == VariableStorageResolver.Storage.GHOST) {
                    ghost.addAll(RecordVariableFields.expand(abstractEl, List.of(v)));
                    continue;
                }
                String base = machineName + "__" + v;
                if (result.stream().anyMatch(t -> t.equals(base) || t.startsWith(base + "["))) continue;
                String ranged =
                        ConcreteAssignTargetResolver.implementationAssignTargetWithRange(
                                base, v, cv.declaringLayer(), implCtx, bxmlDirectory);
                result.add(ranged == null ? base : ranged);
            }
            for (String g : ghost) result.add("ghost_" + ProjectSymbolTable.logicalNameOrSelf(machineName, g));
        }

        for (String transitiveImport : BxmlSetsTranslator.listImportedMachineNames(implEl)) {
            result.addAll(
                    loadConcreteAssignsForImportedMachine(transitiveImport, bxmlDirectory, visited));
        }

        return result;
    }

    /**
     * Alvos de {@code assigns} que UMA operação {@code opName} da máquina instanciada {@code
     * machineName} escreve no estado da própria máquina (como o frame do rules): os alvos cuja
     * variável a operação abstrata escreve, ou que a implementação da operação escreve. Um getter
     * (estimated_lvl <-- get_estimated_level) não escreve nada; antes recebia todo o estado da
     * máquina (fuel_level, RobustFifo Fifo.input com PositionCounter__pos). O que escrevem as
     * operações que ela chama, ou a que ela promove, vem de {@link CalleeFrames}.
     */
    static List<String> loadConcreteAssignsForImportedOperation(
            String machineName, String opName, Path bxmlDirectory) {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        if (machineName == null || opName == null) return new ArrayList<>(out);
        Element abstractEl = null;
        Path abstractPath = BxmlComponentGraph.machineFile(bxmlDirectory, machineName);
        if (abstractPath != null && Files.exists(abstractPath)) {
            try { abstractEl = BxmlDocumentLoader.parseMachineElement(abstractPath); } catch (Exception ignored) {}
        }
        Element implEl = BxmlSetsTranslator.findImplementationMachineElement(machineName, bxmlDirectory);
        if (abstractEl == null || implEl == null) {
            return new ArrayList<>(out);
        }
        java.util.Set<String> written = new java.util.LinkedHashSet<>();
        Element absOp = operationNamed(abstractEl, opName);
        if (absOp != null) {
            Element body = BxmlDomUtils.firstChildElement(absOp, "Body");
            if (body != null) {
                written.addAll(WriteSetAnalyzer.written(body, BxmlMachineVariables.declaredVariableNames(abstractEl)));
            }
        }
        java.util.Set<String> related = new java.util.LinkedHashSet<>(written);
        java.util.Set<String> implWritten = ConcreteAssignTargetResolver.implementationWrittenVariables(
                implEl, opName, BxmlConnectionAcsl.introducedStateVariableIds(implEl));
        if (implWritten != null) related.addAll(implWritten);
        // os alvos ghost levam o nome lógico (ProjectSymbolTable): CntA_cnt para cnt
        for (String v : List.copyOf(related)) related.add(ProjectSymbolTable.logicalNameOrSelf(machineName, v));
        java.util.Set<String> imports = new java.util.LinkedHashSet<>(BxmlSetsTranslator.listImportedMachineNames(implEl));
        for (String t : loadConcreteAssignsForImportedMachine(machineName, bxmlDirectory, new java.util.HashSet<>(imports))) {
            if (related.contains(assignTargetVariable(t, machineName))) out.add(t);
        }
        return new ArrayList<>(out);
    }

    /** Variável de um alvo de assigns: {@code M__v[0 .. n]} / {@code ghost_v} / {@code *p} → {@code v}. */
    private static String assignTargetVariable(String target, String machineName) {
        String t = target.trim();
        int bracket = t.indexOf('[');
        if (bracket >= 0) t = t.substring(0, bracket).trim();
        if (t.startsWith("ghost_")) t = t.substring("ghost_".length());
        String prefix = machineName + "__";
        if (t.startsWith(prefix)) t = t.substring(prefix.length());
        return t;
    }

    private static Element operationNamed(Element machineEl, String opName) {
        NodeList ops = machineEl.getElementsByTagNameNS("*", "Operation");
        for (int i = 0; i < ops.getLength(); i++) {
            Element op = (Element) ops.item(i);
            if (opName.equals(op.getAttribute("name").trim())) return op;
        }
        return null;
    }
}
