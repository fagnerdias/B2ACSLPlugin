package com.example.bxml;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.w3c.dom.Element;

/**
 * Onde vive o estado de cada variável da abstração raiz de um componente — decidido por variável,
 * pela evidência de armazenamento C que a própria cadeia dá, não por um teste booleano sobre a
 * máquina inteira.
 *
 * <ul>
 *   <li>{@link Storage#C_OWN}: a cadeia do componente declara a variável CONCRETE — nas {@code
 *       CONCRETE_VARIABLES} da abstração (herdadas pela implementação; o gerador C faz o global
 *       {@code Raiz__v}) ou nas {@code Concrete_Variables} da implementação com o mesmo nome
 *       (colapsada, ver {@link BxmlMachineVariables#collapsedIntoImplementationVariableNames});
 *   <li>{@link Storage#GHOST}: todo o resto — variável abstrata refinada por colagem, seja com uma
 *       variável de outra camada da cadeia (ligação de {@link BxmlConnectionAcsl}), seja com uma
 *       variável de máquina importada, a um ou dois saltos: o estado real é da importada, e ligá-la
 *       ao nome C dela tornaria a colagem uma tautologia (Mult {@code nn}).
 * </ul>
 *
 * <p>Antes a decisão era um gate por máquina ("array-backed OU zero imports", mais as exceções de
 * invariante trivial, de nome importado e de representação herdada de um refinamento): qualquer
 * {@code -->} contava como array-backed e passava por cima de {@code IMPORTS}, e a variável
 * abstrata colada a uma importada era ligada ao nome C cru dela ({@code ab = Armazem__flag_a},
 * {@code contas = Banco__contas}, {@code Painel}, {@code csp_safetyFlasher_input}: P27, P29). Nos
 * outros 24 componentes em que o gate valia, todas as variáveis eram CONCRETE da abstração — o
 * que esta classe decide diretamente. A forma ({@code array_to_function} ou escalar) continua
 * decidida por {@code -->} em {@link MachineAxiomaticBlockFormatter}, só para variáveis C_OWN.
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

    /**
     * Armazenamento de cada variável declarada pela abstração {@code abstractMachineEl}, na ordem
     * de declaração.
     */
    public static Map<String, Storage> resolve(Element abstractMachineEl, List<Element> chain) {
        Map<String, Storage> out = new LinkedHashMap<>();
        if (abstractMachineEl == null) {
            return out;
        }
        Set<String> concrete = Set.copyOf(GhostOperationsCiGenerator.listConcreteVariableNames(abstractMachineEl));
        Set<String> collapsed = BxmlMachineVariables.collapsedIntoImplementationVariableNames(abstractMachineEl, chain);
        for (String v : BxmlMachineVariables.declaredVariableNames(abstractMachineEl)) {
            out.put(v, concrete.contains(v) || collapsed.contains(v) ? Storage.C_OWN : Storage.GHOST);
        }
        return out;
    }

    /**
     * A implementação não declara estado próprio e todo o estado da abstração é C_OWN: as
     * variáveis da abstração ficam ligadas aos globais {@code Raiz__v} do C, sem camada ghost.
     */
    public static boolean abstractionStateIsTheImplementationState(Element abstractMachineEl, List<Element> chain) {
        if (abstractMachineEl == null || chain == null || chain.isEmpty()) {
            return false;
        }
        Map<String, Storage> storage = resolve(abstractMachineEl, chain);
        if (storage.isEmpty() || storage.containsValue(Storage.GHOST)) {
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
}
