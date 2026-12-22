package com.example.bxml;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.w3c.dom.Element;

/**
 * Identidade das constantes e variáveis do projeto (eixo E5): cada nome declarado resolve para um
 * único símbolo {@code (dono, nome)}, e só símbolos realmente distintos com o mesmo nome ganham
 * nome qualificado. Montada uma vez por projeto, antes de gerar qualquer máquina, a partir do
 * grafo de componentes (E1) e da identidade de variável na cadeia (E3).
 *
 * <ol>
 *   <li><b>Cadeia:</b> um nome repetido de abstração para refinamento e implementação é o mesmo
 *       símbolo, da raiz.
 *   <li><b>Homonímia por instanciação:</b> uma constante ou variável abstrata da cadeia com o nome
 *       de uma constante ou variável de uma máquina que a cadeia instancia (IMPORTS, EXTENDS,
 *       INCLUDES, e o que esta inclui) é o símbolo dessa máquina, seguido transitivamente
 *       (railmap {@code C_captationMax}: {@code rmc_deplacement_i} importa {@code
 *       rmc_deplacement_cst}; lunh {@code sum_now}: {@code Luhn_i} importa {@code Luhn_1}). A
 *       raiz não o declara nem o rastreia na camada ghost.
 *   <li><b>Visibilidade:</b> um nome visto por SEES/USES ou de uma máquina instanciada aponta para
 *       o símbolo do dono; quem o vê só o referencia.
 *   <li><b>Símbolos distintos com o mesmo nome</b> (máquinas que não se veem, mas que entram no
 *       mesmo {@code -acsl-import}): todos os donos ficam {@code <Dono>_<nome>}, sem depender da
 *       ordem dos arquivos e sem a grafia do global C ({@code M__v}). Dois nomes gerados iguais
 *       param a geração.
 * </ol>
 *
 * <p>Um nome lógico que é palavra reservada do ACSL ou do C, ou tipo C padrão ({@link
 * AcslReservedWords}: {@code set}, {@code uint16_t}), ganha o sufixo {@code _b} (eixo E5e). Um
 * parâmetro, local ou ligador com um desses nomes não tem nome lógico próprio e sai num AVISO.
 *
 * <p>Conjuntos e valores enumerados não entram: já têm o prefixo da raiz (eixo ES). Colagem por
 * invariante entre nomes diferentes (P27 {@code ab = flag_a}) não é homonímia e continua ghost.
 */
public final class ProjectSymbolTable {

    /** Espécie do símbolo. */
    public enum Kind { CONSTANT, VARIABLE }

    /** Um símbolo: a raiz que o declara, o nome B e a espécie. */
    public record Symbol(String owner, String name, Kind kind) {}

    private static volatile ProjectSymbolTable current;
    /** Profundidade de {@link #suspendQualification}: o texto ghost é gerado com os nomes B. */
    private static final ThreadLocal<int[]> SUSPENDED = ThreadLocal.withInitial(() -> new int[1]);

    private final BxmlComponentGraph graph;
    /** Por raiz: nome declarado na cadeia → espécie e se é abstrato (candidato a homonímia). */
    private final Map<String, Map<String, Declared>> chainNames = new LinkedHashMap<>();
    /** Por raiz: raízes das máquinas visíveis (SEES/USES/instanciadas e as que estas incluem). */
    private final Map<String, List<String>> visible = new HashMap<>();
    /** Por raiz: raízes que a cadeia instancia (homonímia). */
    private final Map<String, List<String>> instantiatedRoots = new HashMap<>();
    private final Map<String, Symbol> homonymyMemo = new HashMap<>();
    private final Map<Symbol, String> logical = new LinkedHashMap<>();

    private record Declared(Kind kind, boolean isAbstract) {}

    /** Construções cujo {@code <Variables>} declara ligadores ou locais. */
    private static final Set<String> BINDERS = Set.of(
            "ANY_Sub", "VAR_IN", "LET_Sub", "Quantified_Pred", "Quantified_Exp", "Quantified_Set");

    private ProjectSymbolTable(BxmlComponentGraph graph, Path cDir) {
        this.graph = graph;
        for (String root : graph.roots()) {
            List<Element> layers = new ArrayList<>();
            Element rootEl = graph.machine(root);
            if (rootEl == null) continue;
            layers.add(rootEl);
            List<Element> chain;
            try {
                chain = graph.chainElements(root, cDir);
            } catch (IllegalStateException e) {
                chain = List.of();
            }
            layers.addAll(chain);
            warnReservedLocalNames(layers);
            chainNames.put(root, declaredNames(rootEl, chain, layers));
            visible.put(root, visibleRoots(layers));
            instantiatedRoots.put(root, instantiatedRootsBelow(layers));
        }
        assignLogicalNames();
    }

    /** Monta a tabela do projeto de {@code graph} ({@code cDir} escolhe a implementação). */
    public static ProjectSymbolTable build(BxmlComponentGraph graph, Path cDir) {
        return new ProjectSymbolTable(graph, cDir);
    }

    /** Tabela do projeto em geração (instalada pelo pipeline), ou {@code null}. */
    public static ProjectSymbolTable current() {
        return current;
    }

    public static void install(ProjectSymbolTable table) {
        current = table;
    }

    public static void clear() {
        current = null;
    }

    /**
     * Nome lógico de {@code name} visto pelo componente {@code component} na tabela instalada; o
     * próprio nome quando não há tabela ou o nome não é constante/variável visível do projeto
     * (parâmetro, ligador, local, símbolo da biblioteca).
     */
    public static String logicalNameOrSelf(String component, String name) {
        ProjectSymbolTable t = current;
        if (t == null || SUSPENDED.get()[0] > 0 || component == null || component.isBlank() || name == null) return name;
        String n = t.logicalName(component, name);
        return n == null ? name : n;
    }

    /**
     * Suspende a qualificação dos nomes nesta thread até {@link #resumeQualification}: a seção
     * ghost de uma máquina é montada com os nomes B (os passos de prefixo dummy_ comparam nomes B)
     * e qualificada no fim por {@link #qualifyGhostSection}.
     */
    public static void suspendQualification() {
        SUSPENDED.get()[0]++;
    }

    public static void resumeQualification() {
        SUSPENDED.get()[0]--;
    }

    /**
     * Seção ghost do componente {@code component} com os nomes qualificados: {@code dummy_v},
     * {@code ghost_v} e {@code dummy_ghost_v} de um símbolo visível cujo nome lógico não é o nome
     * B passam a {@code dummy_<lógico>}, etc. (o mesmo nome do lado real).
     */
    public static String qualifyGhostSection(String component, String text) {
        ProjectSymbolTable t = current;
        if (t == null || text == null) return text;
        Map<String, String> renames = t.renamesVisibleFrom(component);
        if (renames.isEmpty()) return text;
        String alternatives = renames.keySet().stream()
                .sorted(java.util.Comparator.comparing(String::length).reversed())
                .map(java.util.regex.Pattern::quote)
                .reduce((a, b) -> a + "|" + b).orElseThrow();
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?<![A-Za-z0-9_])(dummy_ghost_|dummy_|ghost_)(" + alternatives + ")(?![A-Za-z0-9_])")
                .matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(m.group(1) + renames.get(m.group(2))));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** Nomes visíveis a {@code component} cujo nome lógico difere do nome B. */
    public Map<String, String> renamesVisibleFrom(String component) {
        Map<String, String> out = new LinkedHashMap<>();
        if (component == null || !graph.contains(component)) return out;
        String root = graph.rootOf(component);
        List<String> scope = new ArrayList<>();
        scope.add(root);
        scope.addAll(visible.getOrDefault(root, List.of()));
        for (String r : scope) {
            for (String n : chainNames.getOrDefault(r, Map.of()).keySet()) {
                String l = logicalName(component, n);
                if (l != null && !l.equals(n)) out.putIfAbsent(n, l);
            }
        }
        return out;
    }

    /** {@link #logicalNameOrSelf} de cada nome de {@code names}, na mesma ordem. */
    public static List<String> logicalNamesOrSelf(String component, List<String> names) {
        List<String> out = new ArrayList<>(names.size());
        for (String n : names) out.add(logicalNameOrSelf(component, n));
        return out;
    }

    /**
     * Nome com que o componente {@code component} declara {@code name}: o nome lógico, ou {@code
     * null} quando {@code name} é símbolo de outra máquina (homônimo de uma instanciada) e o
     * componente não o declara. Sem tabela, o próprio nome.
     */
    public static String declarationNameOrSelf(String component, String name) {
        ProjectSymbolTable t = current;
        if (t == null || component == null || name == null || !t.graph.contains(component)) return name;
        Symbol s = t.resolve(component, name);
        if (s == null) return name;
        return s.owner().equals(t.graph.rootOf(component)) ? t.logicalName(s) : null;
    }

    /** Nomes da cadeia de {@code root} que são símbolo de outra máquina (homonímia). */
    public static Set<String> homonymousNamesOf(String root) {
        ProjectSymbolTable t = current;
        return t == null ? Set.of() : t.homonymousNames(root);
    }

    // ---------------------------------------------------------------- consulta

    /** Símbolo de {@code name} visto por {@code component} ({@code null} se não é do projeto). */
    public Symbol resolve(String component, String name) {
        if (component == null || name == null || !graph.contains(component)) return null;
        String root = graph.rootOf(component);
        Map<String, Declared> own = chainNames.getOrDefault(root, Map.of());
        if (own.containsKey(name)) return target(root, name);
        for (String v : visible.getOrDefault(root, List.of())) {
            if (chainNames.getOrDefault(v, Map.of()).containsKey(name)) return target(v, name);
        }
        return null;
    }

    /** Nome lógico de {@code name} visto por {@code component} ({@code null} se não é do projeto). */
    public String logicalName(String component, String name) {
        Symbol s = resolve(component, name);
        return s == null ? null : logical.getOrDefault(s, s.name());
    }

    /** Nome lógico do símbolo {@code s}. */
    public String logicalName(Symbol s) {
        return logical.getOrDefault(s, s.name());
    }

    /** Nomes declarados pela cadeia de {@code root} que são símbolo de outra máquina. */
    public Set<String> homonymousNames(String root) {
        Set<String> out = new LinkedHashSet<>();
        for (String n : chainNames.getOrDefault(root, Map.of()).keySet()) {
            Symbol s = target(root, n);
            if (!s.owner().equals(root)) out.add(n);
        }
        return out;
    }

    /** Símbolos com nome qualificado, por nome lógico (para o log e os testes). */
    public Map<String, Symbol> qualifiedSymbols() {
        Map<String, Symbol> out = new LinkedHashMap<>();
        logical.forEach((s, n) -> {
            if (!n.equals(s.name())) out.put(n, s);
        });
        return out;
    }

    // ---------------------------------------------------------------- construção

    /**
     * Símbolo de {@code name}, declarado pela cadeia de {@code root}: o da máquina instanciada de
     * mesmo nome quando é abstrato na cadeia (homonímia, transitiva), senão {@code (root, name)}.
     */
    private Symbol target(String root, String name) {
        String key = root + "\u0000" + name;
        Symbol memo = homonymyMemo.get(key);
        if (memo != null) return memo;
        homonymyMemo.put(key, new Symbol(root, name, chainNames.get(root).get(name).kind())); // guarda de ciclo
        Declared d = chainNames.get(root).get(name);
        Symbol out = new Symbol(root, name, d.kind());
        if (d.isAbstract()) {
            for (String m : instantiatedRoots.getOrDefault(root, List.of())) {
                if (!m.equals(root) && chainNames.getOrDefault(m, Map.of()).containsKey(name)) {
                    out = target(m, name);
                    break;
                }
            }
        }
        homonymyMemo.put(key, out);
        return out;
    }

    /**
     * Nomes lógicos: nome B, ou {@code <Dono>_<nome>} para todos os donos de um nome repetido; com
     * o sufixo {@code _b} quando o resultado é reservado ({@link AcslReservedWords}).
     */
    private void assignLogicalNames() {
        Map<String, List<Symbol>> byName = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, Declared>> e : chainNames.entrySet()) {
            for (String n : e.getValue().keySet()) {
                Symbol s = target(e.getKey(), n);
                if (s.owner().equals(e.getKey())) {
                    byName.computeIfAbsent(n, k -> new ArrayList<>()).add(s);
                }
            }
        }
        Map<String, Symbol> taken = new HashMap<>();
        for (Map.Entry<String, List<Symbol>> e : byName.entrySet()) {
            boolean qualify = e.getValue().size() > 1;
            for (Symbol s : e.getValue()) {
                String n = AcslReservedWords.safe(qualify ? s.owner() + "_" + s.name() : s.name());
                logical.put(s, n);
            }
            if (qualify) {
                List<String> owners = e.getValue().stream().map(Symbol::owner).toList();
                TranslationWarnings.add(e.getKey() + " é declarado por máquinas que não se veem "
                        + owners + "; nomes lógicos qualificados " + owners.stream()
                                .map(o -> o + "_" + e.getKey()).toList());
            }
        }
        for (Map.Entry<Symbol, String> e : logical.entrySet()) {
            Symbol previous = taken.putIfAbsent(e.getValue(), e.getKey());
            if (previous != null) {
                throw new IllegalStateException("nome lógico " + e.getValue() + " gerado para "
                        + previous.owner() + "." + previous.name() + " e para "
                        + e.getKey().owner() + "." + e.getKey().name());
            }
        }
    }

    /**
     * AVISO para cada parâmetro de operação, local ({@code VAR}, {@code LET}) ou ligador ({@code
     * ANY}, quantificador, compreensão, lambda) de {@code layers} com nome reservado: só constantes
     * e variáveis têm nome lógico, e o C e o contrato precisam do mesmo nome de parâmetro.
     */
    private static void warnReservedLocalNames(List<Element> layers) {
        for (Element layer : layers) {
            Set<String> seen = new LinkedHashSet<>();
            for (String tag : List.of("Input_Parameters", "Output_Parameters", "Variables")) {
                org.w3c.dom.NodeList lists = layer.getElementsByTagNameNS("*", tag);
                for (int i = 0; i < lists.getLength(); i++) {
                    Element list = (Element) lists.item(i);
                    // Variables de :=, ::, :() são as variáveis atribuídas, não ligadores
                    if ("Variables".equals(tag) && !BINDERS.contains(((Element) list.getParentNode()).getLocalName())) {
                        continue;
                    }
                    for (Element id : BxmlDomUtils.directExpChildren(list)) {
                        String n = id.getAttribute("value");
                        if ("Id".equals(id.getLocalName()) && AcslReservedWords.contains(n) && seen.add(n)) {
                            TranslationWarnings.add(n + " (parâmetro, local ou ligador de "
                                    + layer.getAttribute("name") + ") é palavra reservada do ACSL ou do C;"
                                    + " o -acsl-import não aceita esse nome");
                        }
                    }
                }
            }
        }
    }

    /**
     * Constantes e variáveis declaradas por {@code layers} (a raiz e a cadeia). Abstrata: constante
     * só em {@code Abstract_Constants}, ou variável sem camada que a torne concreta (E3).
     */
    private static Map<String, Declared> declaredNames(Element root, List<Element> chain, List<Element> layers) {
        Map<String, Declared> out = new LinkedHashMap<>();
        Set<String> concreteConstants = new LinkedHashSet<>();
        Set<String> abstractConstants = new LinkedHashSet<>();
        for (Element layer : layers) {
            concreteConstants.addAll(BxmlConstantsAndProperties.concreteConstantNames(layer));
            abstractConstants.addAll(BxmlConstantsAndProperties.abstractConstantNames(layer));
        }
        for (String c : abstractConstants) {
            out.put(c, new Declared(Kind.CONSTANT, !concreteConstants.contains(c)));
        }
        for (String c : concreteConstants) {
            out.putIfAbsent(c, new Declared(Kind.CONSTANT, false));
        }
        for (VariableStorageResolver.ChainVariable v : VariableStorageResolver.table(root, chain).values()) {
            out.putIfAbsent(v.name(), new Declared(Kind.VARIABLE,
                    v.storage() == VariableStorageResolver.Storage.GHOST));
        }
        return Collections.unmodifiableMap(out);
    }

    /** Raízes que as camadas instanciam, com o que estas incluem/estendem, transitivamente. */
    private List<String> instantiatedRootsBelow(List<Element> layers) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (Element layer : layers) {
            for (String m : BxmlComponentGraph.instantiated(layer)) {
                addWithIncluded(graph.rootOf(m), out);
            }
        }
        return List.copyOf(out);
    }

    /** Raízes visíveis às camadas: vistas e instanciadas, com o que estas incluem/estendem. */
    private List<String> visibleRoots(List<Element> layers) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (Element layer : layers) {
            for (String m : BxmlComponentGraph.instantiated(layer)) {
                addWithIncluded(graph.rootOf(m), out);
            }
            for (String m : BxmlComponentGraph.viewed(layer)) {
                addWithIncluded(graph.rootOf(m), out);
            }
        }
        return List.copyOf(out);
    }

    /** {@code root} e, transitivamente, as máquinas que a raiz inclui ou estende. */
    private void addWithIncluded(String root, Set<String> out) {
        if (root == null || !out.add(root)) return;
        Element el = graph.machine(root);
        if (el == null) return;
        for (String m : BxmlComponentGraph.references(el, BxmlComponentGraph.Link.INCLUDES)) {
            addWithIncluded(graph.rootOf(m), out);
        }
        for (String m : BxmlComponentGraph.references(el, BxmlComponentGraph.Link.EXTENDS)) {
            addWithIncluded(graph.rootOf(m), out);
        }
    }
}
