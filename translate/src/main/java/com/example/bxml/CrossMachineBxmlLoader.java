package com.example.bxml;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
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

    /**
     * Operações da máquina cujo corpo de implementação chama alguma operação de máquina importada
     * que usa {@code Becomes_In} (ex.: {@code measure_level} com {@code v :: S}).
     * Permite propagar {@code __fc_random_counter} para chamadores de uma máquina intermediária.
     */
    static Set<String> loadOperationNamesCallingRandOps(
            String machineName, Path bxmlDirectory) {
        // Carregar implementação
        Element implEl = BxmlSetsTranslator.findImplementationMachineElement(machineName, bxmlDirectory);
        if (implEl == null) return Set.of();

        // Operações rand das máquinas importadas pela implementação, IMPORTS transitivo: se X importa
        // Y e só Y (não X) tem Becomes_In direto, uma operação de X que só chama Y (sem Becomes_In
        // próprio) precisa entrar em randOpNames também — mesmo padrão recursivo com "visited" (contra
        // ciclos) já usado por loadConcreteAssignsForImportedMachine, nesta mesma classe.
        Set<String> randOpNames = new LinkedHashSet<>();
        Set<String> visited = new LinkedHashSet<>();
        for (String imported : BxmlSetsTranslator.listImportedMachineNames(implEl)) {
            collectRandOpNamesTransitively(imported, bxmlDirectory, randOpNames, visited);
        }
        if (randOpNames.isEmpty()) return Set.of();

        // Para cada operação da máquina abstrata, checar se a implementação chama alguma rand op
        Path abstractPath = BxmlComponentGraph.machineFile(bxmlDirectory, machineName);
        if (abstractPath == null || !Files.exists(abstractPath)) return Set.of();
        try {
            Element abstractEl = BxmlDocumentLoader.parseMachineElement(abstractPath);
            Set<String> result = new LinkedHashSet<>();
            NodeList ops = abstractEl.getElementsByTagNameNS("*", "Operations");
            if (ops.getLength() == 0) return Set.of();
            Element operationsEl = (Element) ops.item(0);
            NodeList children = operationsEl.getChildNodes();
            for (int i = 0; i < children.getLength(); i++) {
                Node n = children.item(i);
                if (n.getNodeType() != Node.ELEMENT_NODE) continue;
                Element op = (Element) n;
                if (!"Operation".equals(op.getLocalName())) continue;
                String opName = op.getAttribute("name");
                Element implOp = BxmlLoopTranslator.findImplementationOperation(
                        List.of(implEl), opName);
                if (implOp == null) continue;
                Element implBody = BxmlDomUtils.firstChildElement(implOp, "Body");
                if (implBody != null && elementCallsAnyOf(implBody, randOpNames)) {
                    result.add(opName);
                }
            }
            return result;
        } catch (Exception ignored) {
            return Set.of();
        }
    }

    /**
     * Acrescenta a {@code randOpNames} as operações com {@code Becomes_In} de {@code machineName} e
     * recursa nos IMPORTS da SUA PRÓPRIA implementação — {@code visited} evita repetir/ciclar (B não
     * permite ciclos de IMPORTS, mas não custa proteger).
     */
    private static void collectRandOpNamesTransitively(
            String machineName, Path bxmlDirectory, Set<String> randOpNames, Set<String> visited) {
        if (machineName == null || machineName.isBlank() || !visited.add(machineName.trim())) {
            return;
        }
        randOpNames.addAll(loadOperationNamesWithBecomesIn(machineName, bxmlDirectory));
        Element importedImplEl =
                BxmlSetsTranslator.findImplementationMachineElement(machineName, bxmlDirectory);
        if (importedImplEl == null) {
            return;
        }
        for (String next : BxmlSetsTranslator.listImportedMachineNames(importedImplEl)) {
            collectRandOpNamesTransitively(next, bxmlDirectory, randOpNames, visited);
        }
    }

    private static boolean elementCallsAnyOf(Element el, Set<String> opNames) {
        if (el == null) return false;
        if ("Operation_Call".equals(el.getLocalName())) {
            Element nameEl = BxmlDomUtils.firstChildElement(el, "Name");
            if (nameEl != null) {
                Element idEl = BxmlDomUtils.firstChildElement(nameEl, "Id");
                if (idEl != null) {
                    String v = idEl.getAttribute("value");
                    if (v != null && opNames.contains(v.trim())) return true;
                }
            }
        }
        NodeList nl = el.getChildNodes();
        for (int i = 0; i < nl.getLength(); i++) {
            Node n = nl.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            if (elementCallsAnyOf((Element) n, opNames)) return true;
        }
        return false;
    }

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

        // Implementação sem Concrete_Variables próprias (usa a variável abstrata diretamente, ex.
        // "array"/"array_i" — mesmo caso de anyImplementationUsesAbstractVariablesOnly): os alvos
        // vêm da declaração da ABSTRATA, e a fatia [low..high] (quando a variável é array/função
        // total) também é resolvida pelo invariante da ABSTRATA — a implementação não tem
        // <Invariant> ao nível da máquina (o único <Invariant> em array_i.bxml, p.ex., é o de um
        // loop dentro de <Operations>, não filho direto de <Machine>: firstChildElement não o acha).
        // SÓ se aplica quando a variável é mesmo array/C-backed: se a máquina precisa de ghost
        // abstraction (ex.: "contents" de Fifo, \list-valued sem storage C nenhum), "sem
        // Concrete_Variables" significa GHOST, não "reusa a abstrata como C global" — gerar
        // "Fifo__contents" aqui produz um alvo de assigns inexistente ("unbound logic variable" no
        // Frama-C); o alvo correto (bloco abaixo) já é "ghost_contents".
        if (result.isEmpty()
                && abstractEl != null
                && !BxmlMachineVariables.needsGhostAbstraction(abstractEl, chain)) {
            for (String v : BxmlMachineVariables.declaredVariableNames(abstractEl)) {
                String base = machineName + "__" + v;
                String ranged =
                        ConcreteAssignTargetResolver.implementationAssignTargetWithRange(
                                base, v, abstractEl, implCtx, bxmlDirectory);
                result.add(ranged == null ? base : ranged);
            }
        }

        if (abstractEl != null && BxmlMachineVariables.needsGhostAbstraction(abstractEl, chain)) {
            // Só as variáveis que ficam ghost: as colapsadas na implementação (mesmo nome, ex.
            // sum_now de Luhn_1 em Luhn_1_i) são globais C, já nos alvos acima, e não têm
            // ghost_<v> no ghost_operations.ci.
            java.util.Set<String> collapsed =
                    BxmlMachineVariables.collapsedIntoImplementationVariableNames(abstractEl, chain);
            for (String v : GhostOperationsCiGenerator.listAbstractVariableNames(abstractEl)) {
                if (collapsed.contains(v)) continue;
                // registo abstrato: um ghost_<v>__<campo> por campo (RecordVariableFields)
                for (String g : RecordVariableFields.expand(abstractEl, List.of(v))) result.add("ghost_" + g);
            }
        }

        for (String transitiveImport : BxmlSetsTranslator.listImportedMachineNames(implEl)) {
            result.addAll(
                    loadConcreteAssignsForImportedMachine(transitiveImport, bxmlDirectory, visited));
        }

        return result;
    }

    /**
     * Alvos de {@code assigns} de UMA operação {@code opName} da máquina importada {@code
     * machineName} (como o frame do rules): só os alvos da própria máquina cuja variável a operação
     * abstrata escreve, ou que um conjunto de topo do invariante da implementação liga a uma escrita,
     * mais, recursivamente, os das operações das máquinas importadas que a implementação da operação
     * chama. Um getter (estimated_lvl <-- get_estimated_level) não escreve nada; antes recebia todo o
     * estado da máquina (fuel_level, RobustFifo Fifo.input com PositionCounter__pos).
     */
    static List<String> loadConcreteAssignsForImportedOperation(
            String machineName, String opName, Path bxmlDirectory) {
        return new ArrayList<>(
                loadConcreteAssignsForImportedOperation(machineName, opName, bxmlDirectory, new java.util.HashSet<>()));
    }

    private static java.util.Set<String> loadConcreteAssignsForImportedOperation(
            String machineName, String opName, Path bxmlDirectory, java.util.Set<String> visited) {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        if (machineName == null || opName == null || !visited.add(machineName.trim() + "." + opName.trim())) {
            return out;
        }
        Element abstractEl = null;
        Path abstractPath = BxmlComponentGraph.machineFile(bxmlDirectory, machineName);
        if (abstractPath != null && Files.exists(abstractPath)) {
            try { abstractEl = BxmlDocumentLoader.parseMachineElement(abstractPath); } catch (Exception ignored) {}
        }
        Element implEl = BxmlSetsTranslator.findImplementationMachineElement(machineName, bxmlDirectory);
        if (abstractEl == null || implEl == null) {
            return out;
        }
        java.util.Set<String> written = new java.util.LinkedHashSet<>();
        Element absOp = operationNamed(abstractEl, opName);
        if (absOp != null) {
            Element body = BxmlDomUtils.firstChildElement(absOp, "Body");
            if (body != null) {
                GhostOperationsCiGenerator.collectAssignedAbstractVarsInBody(
                        body, BxmlMachineVariables.declaredVariableNames(abstractEl), written);
            }
        }
        java.util.Set<String> related = new java.util.LinkedHashSet<>(written);
        java.util.Set<String> implWritten = ConcreteAssignTargetResolver.implementationWrittenVariables(
                implEl, opName, BxmlConnectionAcsl.introducedStateVariableIds(implEl));
        if (implWritten != null) related.addAll(implWritten);
        java.util.Set<String> imports = new java.util.LinkedHashSet<>(BxmlSetsTranslator.listImportedMachineNames(implEl));
        for (String t : loadConcreteAssignsForImportedMachine(machineName, bxmlDirectory, new java.util.HashSet<>(imports))) {
            if (related.contains(assignTargetVariable(t, machineName))) out.add(t);
        }
        Element implOp = operationNamed(implEl, opName);
        if (implOp != null) {
            java.util.Set<String> called = new java.util.LinkedHashSet<>();
            collectCalledOperationNames(implOp, called);
            for (String callee : called) {
                for (String imported : imports) {
                    if (loadOperationNamesForMachine(imported, bxmlDirectory).contains(callee)) {
                        out.addAll(loadConcreteAssignsForImportedOperation(imported, callee, bxmlDirectory, visited));
                    }
                }
            }
        }
        return out;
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

    private static void collectCalledOperationNames(Element el, java.util.Set<String> out) {
        if ("Operation_Call".equals(el.getLocalName())) {
            Element nameEl = BxmlDomUtils.firstChildElement(el, "Name");
            Element idEl = nameEl == null ? null : BxmlDomUtils.firstChildElement(nameEl, "Id");
            if (idEl != null && !idEl.getAttribute("value").isBlank()) out.add(idEl.getAttribute("value").trim());
        }
        for (Node n = el.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element ch && !"Attr".equals(ch.getLocalName())) collectCalledOperationNames(ch, out);
        }
    }

    static List<String> loadOperationNamesForMachine(String machineName, Path bxmlDirectory) {
        Path path = BxmlComponentGraph.machineFile(bxmlDirectory, machineName);
        if (path == null || !Files.exists(path)) return List.of();
        try {
            Element machineEl = BxmlDocumentLoader.parseMachineElement(path);
            List<String> names = new ArrayList<>();
            NodeList ops = machineEl.getElementsByTagNameNS("*", "Operations");
            if (ops.getLength() == 0) return List.of();
            Element operationsEl = (Element) ops.item(0);
            NodeList children = operationsEl.getChildNodes();
            for (int i = 0; i < children.getLength(); i++) {
                Node n = children.item(i);
                if (n.getNodeType() != Node.ELEMENT_NODE) continue;
                Element ch = (Element) n;
                if ("Operation".equals(ch.getLocalName())) {
                    String name = ch.getAttribute("name");
                    if (name != null && !name.isBlank()) names.add(name.trim());
                }
            }
            return names;
        } catch (Exception ignored) {
            return List.of();
        }
    }
}
