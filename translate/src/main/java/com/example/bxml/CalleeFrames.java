package com.example.bxml;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

import com.example.bxml.BxmlComponentGraph.OperationRef;

/**
 * O que uma chamada {@code v <-- op(..)} acrescenta ao {@code assigns} de quem a faz (eixo E4): a
 * operação chamada é resolvida pela cadeia da raiz ({@link BxmlComponentGraph#resolveCall}) e não
 * pelo nome solto, então duas máquinas importadas com uma operação de mesmo nome deixam de somar os
 * frames uma da outra.
 * <ul>
 *   <li>operação de máquina instanciada ou vista: os alvos concretos que ela escreve ({@link
 *       CrossMachineBxmlLoader#loadConcreteAssignsForImportedOperation}), {@code
 *       __fc_random_counter} quando ela usa {@code ::}, e o frame do que a implementação dela
 *       chama ou, se a implementação a promove, o da operação promovida;</li>
 *   <li>operação local: o frame das chamadas do seu corpo de implementação, recursivamente (as
 *       variáveis da própria implementação que ela escreve vêm de {@link #localStateWrites}).</li>
 * </ul>
 * Uma chamada que não se resolve gera WARNING e não acrescenta nada.
 */
public final class CalleeFrames {

    private static final String RANDOM_COUNTER = "__fc_random_counter";
    private static final CalleeFrames NONE = new CalleeFrames(null, null, null);

    private final String root;
    private final Path bxmlDirectory;
    private final BxmlComponentGraph graph;
    private final Map<OperationRef, List<String>> memo = new HashMap<>();
    private final Map<String, Set<String>> randomOps = new HashMap<>();
    private Set<String> stateNames;
    private BxmlImportsGraph importsGraph;

    private CalleeFrames(String root, Path bxmlDirectory, BxmlComponentGraph graph) {
        this.root = root;
        this.bxmlDirectory = bxmlDirectory;
        this.graph = graph;
    }

    /** Sem projeto: nenhuma chamada acrescenta alvos. */
    public static CalleeFrames none() {
        return NONE;
    }

    /** Frames das chamadas feitas na cadeia da abstração {@code root}. */
    public static CalleeFrames forRoot(String root, Path bxmlDirectory) {
        if (root == null || root.isBlank() || bxmlDirectory == null) return NONE;
        return new CalleeFrames(root.trim(), bxmlDirectory, BxmlComponentGraph.fromBxmlDirectory(bxmlDirectory));
    }

    /** Alvos que a chamada {@code call} acrescenta (sem as saídas, que são do chamador). */
    public List<String> of(Element call) {
        OperationRef ref = resolve(call);
        return ref == null ? List.of() : randomLast(frame(ref, new HashSet<>()));
    }

    /** União de {@link #of} sobre as chamadas contidas em {@code sub}. */
    public List<String> ofCallsIn(Element sub) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        forEachCall(sub, call -> out.addAll(of(call)));
        return randomLast(out);
    }

    /** {@code __fc_random_counter} no fim, como no frame do rules. */
    private static List<String> randomLast(java.util.Collection<String> frame) {
        List<String> out = new java.util.ArrayList<>(frame);
        if (out.remove(RANDOM_COUNTER)) out.add(RANDOM_COUNTER);
        return List.copyOf(out);
    }

    /**
     * Variáveis de estado da cadeia da raiz escritas pela operação local que {@code call} chama
     * (pelo corpo de implementação dela); vazio se a chamada não é de operação local.
     */
    public Set<String> localStateWrites(Element call) {
        OperationRef ref = resolve(call);
        if (ref == null || !ref.local()) return Set.of();
        return WriteSetAnalyzer.written(localBody(ref), chainStateNames());
    }

    /**
     * Invariantes que valem a cada volta de um laço de corpo {@code sub}: os das máquinas importadas
     * cujo estado as chamadas do corpo escrevem, e os das que elas importam, na ordem dos {@code
     * requires}. O estado de uma máquina importada só muda pelas operações dela, e cada uma preserva
     * esses invariantes (são {@code ensures} dela, ver {@link ExternalInvariants}); sem eles no {@code
     * loop invariant}, o {@code loop assigns} apaga o que se sabia desse estado. Ficam de fora os
     * invariantes da própria máquina, que o corpo do laço pode quebrar entre duas chamadas, e os das
     * máquinas só consultadas, que o laço não altera.
     */
    public List<String> invariantsKeptBy(Element sub) {
        if (graph == null) return List.of();
        Set<String> written = new HashSet<>();
        forEachCall(sub, call -> addWrittenMachines(resolve(call), written, new HashSet<>()));
        if (written.isEmpty()) return List.of();
        return BxmlInvariantTranslator.listMachineInvariantPredicateNames(
                importedMachines().stream().filter(written::contains).toList(), bxmlDirectory);
    }

    /** Se {@code ref} escreve estado: a máquina dela e as que ela importa; operação local, as do corpo dela. */
    private void addWrittenMachines(OperationRef ref, Set<String> out, Set<OperationRef> visiting) {
        if (ref == null || !visiting.add(ref)) return;
        if (ref.local()) {
            forEachCall(localBody(ref), call -> addWrittenMachines(resolve(call), out, visiting));
        } else if (frame(ref, new HashSet<>()).stream().anyMatch(target -> !RANDOM_COUNTER.equals(target))) {
            addWithImports(ref.machine(), out);
        }
    }

    private void addWithImports(String machine, Set<String> out) {
        if (!out.add(machine)) return;
        for (String imported : importsGraph().importedBy(machine)) {
            addWithImports(imported, out);
        }
    }

    /** As máquinas que a cadeia da raiz importa (fecho transitivo), na ordem dos {@code requires}. */
    private List<String> importedMachines() {
        List<Element> chain;
        try {
            chain = graph.chainElements(root);
        } catch (IllegalStateException noLeaf) {
            chain = List.of();
        }
        return BxmlSetsTranslator.listImportedMachineNamesTransitive(graph.machine(root), chain, importsGraph());
    }

    private BxmlImportsGraph importsGraph() {
        if (importsGraph == null) importsGraph = graph.importsGraph();
        return importsGraph;
    }

    private OperationRef resolve(Element call) {
        return resolve(root, call);
    }

    /** A operação que {@code call}, feita na cadeia de {@code caller}, invoca; WARNING se nenhuma. */
    private OperationRef resolve(String caller, Element call) {
        if (graph == null || call == null) return null;
        String name = calleeName(call);
        if (name == null) return null;
        Optional<OperationRef> ref = graph.resolveCall(caller, name);
        if (ref.isEmpty()) {
            TranslationWarnings.add("call to " + name + " in " + caller
                    + " matches no local, instantiated or seen operation;"
                    + " the assigns clause omits what it writes");
            return null;
        }
        return ref.get();
    }

    /**
     * Frame de {@code ref}: o estado da própria máquina que a operação escreve, {@code
     * __fc_random_counter} se ela usa {@code ::}, e o frame do que a implementação dela chama; uma
     * operação promovida pela implementação (sem corpo próprio) leva o frame da que ela promove
     * (railmap: rmc_set_etatCroisillonRef de rmc_deplacement_1 é a de rmc_deplacement_2).
     */
    private List<String> frame(OperationRef ref, Set<OperationRef> visiting) {
        List<String> cached = memo.get(ref);
        if (cached != null) return cached;
        if (!visiting.add(ref)) return List.of();
        LinkedHashSet<String> out = new LinkedHashSet<>();
        if (ref.local()) {
            forEachCall(localBody(ref), call -> {
                OperationRef inner = resolve(root, call);
                if (inner != null) out.addAll(frame(inner, visiting));
            });
        } else {
            out.addAll(CrossMachineBxmlLoader.loadConcreteAssignsForImportedOperation(
                    ref.machine(), ref.operation(), bxmlDirectory));
            if (randomOps(ref.machine()).contains(ref.operation())) out.add(RANDOM_COUNTER);
            Element implOp = implementationOperation(ref);
            if (implOp != null) {
                forEachCall(BxmlDomUtils.firstChildElement(implOp, "Body"), call -> {
                    OperationRef inner = resolve(ref.machine(), call);
                    if (inner != null) out.addAll(frame(inner, visiting));
                });
            } else if (promoted(ref)) {
                graph.resolveCall(ref.machine(), ref.operation())
                        .filter(inner -> !inner.local() && !inner.machine().equals(ref.machine()))
                        .ifPresent(inner -> out.addAll(frame(inner, visiting)));
            }
        }
        List<String> result = List.copyOf(out);
        memo.put(ref, result);
        return result;
    }

    /** Operações de {@code machine} cujo corpo abstrato usa {@code ::} (o C chama rand()). */
    private Set<String> randomOps(String machine) {
        return randomOps.computeIfAbsent(machine,
                m -> CrossMachineBxmlLoader.loadOperationNamesWithBecomesIn(m, bxmlDirectory));
    }

    /** A operação {@code ref} na implementação escolhida da sua máquina, ou {@code null}. */
    private Element implementationOperation(OperationRef ref) {
        String impl;
        try {
            impl = graph.implementationOf(ref.machine());
        } catch (IllegalStateException noLeaf) {
            return null;
        }
        Element machine = impl == null ? null : graph.machine(impl);
        return operationIn(machine == null ? null : BxmlDomUtils.firstChildElement(machine, "Operations"),
                ref.operation());
    }

    /** A cadeia da máquina de {@code ref} promove a operação ({@code PROMOTES} ou {@code EXTENDS}). */
    private boolean promoted(OperationRef ref) {
        try {
            return BxmlComponentGraph.promotedOperationNames(graph.chainElements(ref.machine()), bxmlDirectory)
                    .contains(ref.operation());
        } catch (IllegalStateException noLeaf) {
            return false;
        }
    }

    /** O corpo de implementação da operação local (em {@code OPERATIONS}), senão a especificação. */
    private Element localBody(OperationRef ref) {
        Element machine = graph.machine(ref.machine());
        Element impl = operationIn(machine == null ? null : BxmlDomUtils.firstChildElement(machine, "Operations"),
                ref.operation());
        Element op = impl != null ? impl : graph.operation(ref);
        return op == null ? null : BxmlDomUtils.firstChildElement(op, "Body");
    }

    /** Variáveis declaradas na raiz e na sua cadeia (vazio sem projeto). */
    Set<String> chainStateNames() {
        if (graph == null) return Set.of();
        if (stateNames == null) {
            Set<String> names = new LinkedHashSet<>(BxmlMachineVariables.declaredVariableNames(graph.machine(root)));
            try {
                for (Element layer : graph.chainElements(root)) {
                    names.addAll(BxmlMachineVariables.declaredVariableNames(layer));
                }
            } catch (IllegalStateException noLeaf) {
                // sem implementação escolhida: só a raiz
            }
            stateNames = names;
        }
        return stateNames;
    }

    private static Element operationIn(Element section, String name) {
        if (section == null) return null;
        for (Node n = section.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && "Operation".equals(e.getLocalName())
                    && name.equals(e.getAttribute("name").trim())) {
                return e;
            }
        }
        return null;
    }

    private static void forEachCall(Element el, Consumer<Element> action) {
        if (el == null) return;
        if ("Operation_Call".equals(el.getLocalName())) action.accept(el);
        for (Node n = el.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element ch && !"Attr".equals(ch.getLocalName())) forEachCall(ch, action);
        }
    }

    private static String calleeName(Element call) {
        Element nameEl = BxmlDomUtils.firstChildElement(call, "Name");
        Element id = nameEl == null ? null : BxmlDomUtils.firstChildElement(nameEl, "Id");
        if (id == null) return null;
        String n = id.getAttribute("value").trim();
        return n.isEmpty() ? null : n;
    }
}
