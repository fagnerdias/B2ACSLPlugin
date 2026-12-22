package com.example.bxml;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.w3c.dom.Element;

/**
 * Identidade e armazenamento das variáveis de uma cadeia {@code raiz → refinamentos →
 * implementação} — a única decisão sobre "que variável é esta, onde vive e quem a declara" (eixos V
 * e E3).
 *
 * <ul>
 *   <li><b>Identidade:</b> o mesmo nome ao longo da cadeia é a mesma variável (regra do B: um
 *       refinamento que redeclara {@code v} fala da {@code v} da abstração). Traduz-se uma vez só,
 *       nunca com sufixo {@code _r}/{@code _i}.
 *   <li>{@link Storage#C_OWN}: alguma camada a declara CONCRETE ({@code CONCRETE_VARIABLES} da
 *       raiz ou de um refinamento, ou uma variável da implementação, que só tem concretas): o
 *       gerador C faz o global {@code Raiz__v}. É declarada pela PRIMEIRA camada que a torna
 *       concreta (é onde o B2ACSLRules a declara: {@code contagem} abstrata em {@code Semaforo} e
 *       concreta em {@code Semaforo_r1} sai em {@code Semaforo_r1_variables}).
 *   <li>{@link Storage#GHOST}: o resto — variável abstrata refinada por colagem com variáveis de
 *       outra camada ({@link BxmlConnectionAcsl}) ou de uma máquina importada: o estado real é de
 *       outra variável, e ligá-la a um nome C tornaria a colagem uma tautologia (Mult {@code nn},
 *       P27 {@code ab}). Declarada pela primeira camada que a declara.
 * </ul>
 *
 * <p>Uma raiz sem cadeia cujo {@code .c} existe ({@code cv_rel_i.c}, que inclui {@code cv_rel.h})
 * é a sua própria implementação ({@link #rootIsItsOwnImplementation}).
 */
public final class VariableStorageResolver {

    private VariableStorageResolver() {}

    /** Onde vive o estado de uma variável. */
    public enum Storage {
        /** Global C do próprio componente. */
        C_OWN,
        /** Sem armazenamento C próprio: camada ghost. */
        GHOST
    }

    /** Uma variável da cadeia: armazenamento e a única camada que a declara. */
    public record ChainVariable(String name, Storage storage, Element declaringLayer) {}

    /**
     * Tabela de identidade das variáveis de {@code [root] + chain}, na ordem da primeira
     * declaração. {@code chain} é a cadeia de {@link BxmlComponentGraph#chainOf} (sem a raiz).
     */
    public static Map<String, ChainVariable> table(Element root, List<Element> chain) {
        List<Element> layers = layers(root, chain);
        Map<String, Element> firstDeclaring = new LinkedHashMap<>();
        Map<String, Element> firstConcrete = new LinkedHashMap<>();
        for (Element layer : layers) {
            for (String v : BxmlMachineVariables.declaredVariableNames(layer)) {
                firstDeclaring.putIfAbsent(v, layer);
            }
            for (String v : concreteVariableNames(layer)) {
                firstConcrete.putIfAbsent(v, layer);
            }
        }
        Map<String, ChainVariable> out = new LinkedHashMap<>();
        for (Map.Entry<String, Element> e : firstDeclaring.entrySet()) {
            Element concreteAt = firstConcrete.get(e.getKey());
            out.put(e.getKey(), concreteAt != null
                    ? new ChainVariable(e.getKey(), Storage.C_OWN, concreteAt)
                    : new ChainVariable(e.getKey(), Storage.GHOST, e.getValue()));
        }
        return out;
    }

    /**
     * Armazenamento de cada variável declarada pela raiz {@code abstractMachineEl}, na ordem de
     * declaração.
     */
    public static Map<String, Storage> resolve(Element abstractMachineEl, List<Element> chain) {
        Map<String, Storage> out = new LinkedHashMap<>();
        if (abstractMachineEl == null) {
            return out;
        }
        Map<String, ChainVariable> table = table(abstractMachineEl, chain);
        for (String v : BxmlMachineVariables.declaredVariableNames(abstractMachineEl)) {
            ChainVariable cv = table.get(v);
            out.put(v, cv == null ? Storage.GHOST : cv.storage());
        }
        return out;
    }

    /**
     * Variáveis da raiz que ela não declara: as que um refinamento ou a implementação torna
     * concretas com o mesmo nome ({@code limit} em {@code Customer} e {@code Customer_i}; {@code
     * contagem} em {@code Semaforo} e {@code Semaforo_r1}: a camada que as concretiza as liga ao
     * C), e as que são o símbolo de uma máquina instanciada ({@link #homonymousNames}: o dono as
     * declara e guarda o estado).
     */
    public static Set<String> declaredOutsideRoot(Element root, List<Element> chain) {
        Set<String> out = new LinkedHashSet<>();
        if (root == null) {
            return out;
        }
        Set<String> homonymous = homonymousNames(root);
        Map<String, ChainVariable> table = chain == null || chain.isEmpty() ? Map.of() : table(root, chain);
        for (String v : BxmlMachineVariables.declaredVariableNames(root)) {
            ChainVariable cv = table.get(v);
            if (homonymous.contains(v) || (cv != null && cv.declaringLayer() != root)) out.add(v);
        }
        return out;
    }

    /**
     * Nomes da cadeia de {@code root} que são símbolo de uma máquina que a cadeia instancia
     * (homonímia, {@link ProjectSymbolTable}): nem a raiz nem as suas camadas os declaram.
     */
    public static Set<String> homonymousNames(Element root) {
        return root == null ? Set.of() : ProjectSymbolTable.homonymousNamesOf(root.getAttribute("name").trim());
    }

    /** Variáveis declaradas pela raiz que são dela (sem as homônimas de máquinas instanciadas). */
    public static Set<String> ownVariableNames(Element root) {
        Set<String> out = new LinkedHashSet<>(BxmlMachineVariables.declaredVariableNames(root));
        out.removeAll(homonymousNames(root));
        return out;
    }

    /** A raiz tem variáveis e nenhuma é declarada por ela (bloco da raiz vazio). */
    public static boolean allRootVariablesDeclaredOutsideRoot(Element root, List<Element> chain) {
        if (root == null) return false;
        Set<String> declared = BxmlMachineVariables.declaredVariableNames(root);
        return !declared.isEmpty() && declaredOutsideRoot(root, chain).containsAll(declared);
    }

    /**
     * A raiz tem estado próprio ({@link #ownVariableNames}) e todo ele vive no C (nenhuma variável
     * GHOST): não há camada ghost.
     */
    public static boolean rootStateIsConcrete(Element root, List<Element> chain) {
        Map<String, Storage> storage = resolve(root, chain);
        storage.keySet().removeAll(homonymousNames(root));
        return !storage.isEmpty() && !storage.containsValue(Storage.GHOST);
    }

    /**
     * Nomes de {@code ownNames} (variáveis que a camada {@code layer} declara) que outra camada da
     * cadeia declara, ou que são símbolo de uma máquina instanciada ({@link #homonymousNames}):
     * {@code layer} não os redeclara.
     */
    public static Set<String> declaredElsewhere(
            Element layer, Set<String> ownNames, Element root, List<Element> chain) {
        Set<String> out = new LinkedHashSet<>();
        Map<String, ChainVariable> table = table(root, chain);
        Set<String> homonymous = homonymousNames(root);
        for (String v : ownNames) {
            ChainVariable cv = table.get(v);
            if (homonymous.contains(v) || (cv != null && cv.declaringLayer() != layer)) out.add(v);
        }
        return out;
    }

    /**
     * A implementação não declara estado próprio e todo o estado da raiz é C_OWN: as variáveis da
     * raiz ficam ligadas aos globais {@code Raiz__v} do C pelo bloco da raiz.
     */
    public static boolean abstractionStateIsTheImplementationState(Element abstractMachineEl, List<Element> chain) {
        if (abstractMachineEl == null || chain == null || chain.isEmpty()) {
            return false;
        }
        if (!rootStateIsConcrete(abstractMachineEl, chain)) {
            return false;
        }
        for (Element mel : chain) {
            if (BxmlMachineVariables.isImplementationMachine(mel)
                    && BxmlMachineVariables.declaredVariableNames(mel).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Raiz sem cadeia (sem refinamento nem implementação em BXML) com estado concreto e um {@code
     * .c} que a implementa ({@link BxmlComponentGraph#rootOfCFile}: {@code cv_rel_i.c} inclui
     * {@code cv_rel.h}): ela própria liga as suas variáveis ao C.
     */
    public static boolean rootIsItsOwnImplementation(Element root, List<Element> chain) {
        if (root == null || (chain != null && !chain.isEmpty())) return false;
        if (!rootStateIsConcrete(root, List.of())) return false;
        return hasCFile(root);
    }

    private static boolean hasCFile(Element root) {
        String name = root.getAttribute("name").trim();
        Path dir = BxmlComponentGraph.directoryOfElement(root);
        if (dir == null || name.isEmpty()) return false;
        Path cDir = BxmlComponentGraph.defaultCDir(dir);
        if (cDir == null || !Files.isDirectory(cDir)) return false;
        BxmlComponentGraph graph = BxmlComponentGraph.forDirectory(dir);
        try (Stream<Path> files = Files.list(cDir)) {
            return files.filter(p -> p.getFileName().toString().endsWith(".c"))
                    .filter(p -> !"merged_code.c".equals(p.getFileName().toString()))
                    .anyMatch(p -> graph.rootOfCFile(p).map(name::equals).orElse(false));
        } catch (java.io.IOException e) {
            return false;
        }
    }

    private static List<Element> layers(Element root, List<Element> chain) {
        List<Element> layers = new ArrayList<>();
        if (root != null) layers.add(root);
        if (chain != null) {
            for (Element e : chain) {
                if (e != null && e != root) layers.add(e);
            }
        }
        return layers;
    }

    /** Variáveis CONCRETE da camada: {@code Concrete_Variables} (a implementação só tem estas). */
    private static Set<String> concreteVariableNames(Element layer) {
        Set<String> out = new LinkedHashSet<>(GhostOperationsCiGenerator.listConcreteVariableNames(layer));
        if (BxmlMachineVariables.isImplementationMachine(layer)) {
            out.addAll(BxmlMachineVariables.declaredVariableNames(layer));
        }
        return out;
    }
}
