package com.example.bxml;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Identidade dos helpers gerados (lambda, SIGMA/PI/MIN/MAX, UNION/INTER) entre o ghost e o lado real
 * (eixo E7d): dois helpers são o mesmo quando o registry os regista com a mesma definição (a chave de
 * deduplicação do próprio registry), não quando os textos coincidem depois de normalizados. O
 * pipeline instala uma por projeto; os registries de cada máquina real e de cada seção ghost
 * inscrevem-se ao serem criados, e {@link GhostHelperAlignment} pergunta, para cada helper ghost, o
 * nome real de mesma definição.
 */
public final class HelperIdentity {

    /** Um registry de helpers: definição registada (nome em branco) → nome atribuído. */
    public interface Registry {
        Map<?, String> definitions();
    }

    private static HelperIdentity current;

    /** Registries reais pela ordem de geração, com a máquina e o arquivo em que o bloco saiu. */
    private final List<Registry> real = new ArrayList<>();
    private final Map<Registry, String> machineOf = new IdentityHashMap<>();
    private final Map<Registry, Path> fileOf = new IdentityHashMap<>();
    /** Seção ghost (a máquina do cabeçalho) → os seus registries. */
    private final Map<String, List<Registry>> ghost = new LinkedHashMap<>();

    private HelperIdentity() {}

    public static void install() {
        current = new HelperIdentity();
    }

    public static void clear() {
        current = null;
    }

    static HelperIdentity current() {
        return current;
    }

    /** Um helper real: o arquivo {@code .acsl} em que está declarado e o seu nome. */
    record RealHelper(Path file, String name) {}

    /** Os registries da máquina real {@code machine} ({@code ctx} do seu {@code .acsl}). */
    public static void addReal(String machine, BxmlTranslateContext ctx) {
        addReal(machine, ctx.lambdaRegistry(), ctx.sigmaRegistry(), ctx.unionInterRegistry());
    }

    static void addReal(String machine, Registry... registries) {
        if (current == null) return;
        for (Registry r : registries) {
            if (r != null && !current.machineOf.containsKey(r)) {
                current.real.add(r);
                current.machineOf.put(r, machine);
            }
        }
    }

    /** O bloco de {@code registry} foi escrito em {@code file} (sem esta chamada, o bloco não saiu). */
    public static void written(Registry registry, Path file) {
        if (current != null && registry != null) current.fileOf.put(registry, file);
    }

    /** Os registries da seção de {@code machine} no {@code ghost_operations.ci}. */
    static void addGhost(String machine, BxmlTranslateContext ctx) {
        addGhost(machine, ctx.lambdaRegistry(), ctx.sigmaRegistry(), ctx.unionInterRegistry());
    }

    static void addGhost(String machine, Registry... registries) {
        if (current == null) return;
        List<Registry> to = current.ghost.computeIfAbsent(machine, k -> new ArrayList<>());
        for (Registry r : registries) {
            if (r != null && to.stream().noneMatch(x -> x == r)) to.add(r);
        }
    }

    /**
     * Nome ghost da seção de {@code machine} (o do registry ghost, sem o prefixo {@code ghost_}) → helpers
     * reais de mesma definição cujo bloco saiu num {@code .acsl}: primeiro o da própria máquina, depois
     * os outros pela ordem de geração. Cada seção numera os seus helpers (railmap: {@code lambda_func02}
     * em rmc_deplacement_2 e em rmc_entrees são helpers diferentes), e o mesmo nome real existe em várias
     * máquinas ({@code lambda_func01} em csp_stdLib_addr e em rmc_deplacement_1), por isso a identidade
     * é por seção e o helper real vem com o seu arquivo.
     */
    Map<String, List<RealHelper>> ghostToReal(String machine) {
        List<Registry> order = new ArrayList<>();
        real.stream().filter(r -> machine.equals(machineOf.get(r))).forEach(order::add);
        real.stream().filter(r -> !machine.equals(machineOf.get(r))).forEach(order::add);
        Map<String, List<RealHelper>> out = new LinkedHashMap<>();
        for (Registry g : ghost.getOrDefault(machine, List.of())) {
            for (Map.Entry<?, String> e : g.definitions().entrySet()) {
                List<RealHelper> found = new ArrayList<>();
                for (Registry r : order) {
                    String n = r.definitions().get(e.getKey());
                    Path f = fileOf.get(r);
                    if (n != null && f != null) found.add(new RealHelper(f, n));
                }
                if (!found.isEmpty()) out.putIfAbsent(e.getValue(), found);
            }
        }
        return out;
    }
}
