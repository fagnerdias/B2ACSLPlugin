package com.example.bxml;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Modelo único da composição de um projeto B: cada componente com a sua abstração ({@code
 * <Abstraction>}) e as arestas tipadas das cláusulas {@code IMPORTS}, {@code EXTENDS}, {@code
 * INCLUDES}, {@code SEES} e {@code USES}, mais as operações promovidas.
 *
 * <p>Antes só {@code IMPORTS} e {@code SEES} eram lidos (cada um no seu grafo, com o seu leitor) e
 * {@code PROMOTES} só para pular operações: uma implementação {@code EXTENDS Relogio} não punha
 * {@code Relogio} na ordem do {@code -acsl-import} (o {@code .acsl} da importadora usava as
 * variáveis dela antes de declaradas: P30 {@code minutos}) e as operações que o {@code EXTENDS}
 * promove saíam com contrato sem função C. Agora a decisão vem das cláusulas, num só lugar:
 *
 * <ul>
 *   <li>máquinas <em>instanciadas</em> ({@link #instantiated}) = {@code IMPORTS} ∪ {@code EXTENDS} ∪
 *       {@code INCLUDES}: o componente é dono do estado e da inicialização delas (invariante como
 *       hipótese, {@code assigns} das operações chamadas, ordem de importação);
 *   <li>máquinas <em>vistas</em> ({@link #viewed}) = {@code SEES} ∪ {@code USES}: só leitura;
 *   <li>operações promovidas ({@link #promotedOperationNames}) = {@code PROMOTES} ∪ todas as
 *       operações das máquinas em {@code EXTENDS}, decididas pela implementação (é dela que sai o
 *       C: uma promovida vira {@code #define} ou a função da máquina estendida, nunca função
 *       própria).
 * </ul>
 *
 * {@link #importsGraph()} e {@link #seesGraph()} são as visões que os consumidores já usavam, com
 * as mesmas semânticas: instanciadas de toda a cadeia atribuídas à raiz abstrata; vistas só das
 * abstrações.
 */
public final class BxmlComponentGraph {

    /** Cláusula de composição (o nome do elemento BXML). */
    public enum Link {
        IMPORTS("Imports"),
        EXTENDS("Extends"),
        INCLUDES("Includes"),
        SEES("Sees"),
        USES("Uses");

        private final String clause;

        Link(String clause) {
            this.clause = clause;
        }
    }

    private static final List<Link> INSTANTIATING = List.of(Link.IMPORTS, Link.EXTENDS, Link.INCLUDES);
    private static final List<Link> VIEWING = List.of(Link.SEES, Link.USES);

    /** Componente: nome, abstração (ou {@code null}) e arestas por cláusula. */
    private record Component(String name, String abstraction, Map<Link, List<String>> links) {}

    private final Map<String, Component> components;

    private BxmlComponentGraph(Map<String, Component> components) {
        this.components = components;
    }

    // ---------------------------------------------------------------- leitura das cláusulas

    /** Máquinas em {@code <clause>/<Referenced_Machine>/<Name>} de {@code machineEl}, na ordem do BXML. */
    public static List<String> references(Element machineEl, Link link) {
        Element clause = machineEl == null ? null : BxmlDomUtils.firstChildElement(machineEl, link.clause);
        if (clause == null) {
            return List.of();
        }
        List<String> names = new ArrayList<>();
        for (Node n = clause.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n.getNodeType() != Node.ELEMENT_NODE || !"Referenced_Machine".equals(n.getLocalName())) {
                continue;
            }
            Element nameEl = BxmlDomUtils.firstChildElement((Element) n, "Name");
            String name = nameEl == null ? null : nameEl.getTextContent();
            if (name != null && !name.isBlank()) {
                names.add(name.trim());
            }
        }
        return List.copyOf(names);
    }

    /** {@code IMPORTS} ∪ {@code EXTENDS} ∪ {@code INCLUDES} de {@code machineEl}, sem repetir. */
    public static List<String> instantiated(Element machineEl) {
        return union(machineEl, INSTANTIATING);
    }

    /** {@code SEES} ∪ {@code USES} de {@code machineEl}, sem repetir. */
    public static List<String> viewed(Element machineEl) {
        return union(machineEl, VIEWING);
    }

    private static List<String> union(Element machineEl, List<Link> links) {
        LinkedHashSet<String> names = new LinkedHashSet<>();
        for (Link link : links) {
            names.addAll(references(machineEl, link));
        }
        return List.copyOf(names);
    }

    /** Nomes em {@code <Promotes>/<Promoted_Operation>} de {@code machineEl}. */
    static List<String> promotesClause(Element machineEl) {
        Element promotes = machineEl == null ? null : BxmlDomUtils.firstChildElement(machineEl, "Promotes");
        if (promotes == null) {
            return List.of();
        }
        List<String> names = new ArrayList<>();
        NodeList promoted = promotes.getElementsByTagNameNS("*", "Promoted_Operation");
        for (int i = 0; i < promoted.getLength(); i++) {
            String name = promoted.item(i).getTextContent();
            if (name != null && !name.isBlank()) {
                names.add(name.trim());
            }
        }
        return names;
    }

    // ---------------------------------------------------------------- operações promovidas

    /**
     * Operações que a cadeia {@code chain} promove: {@code PROMOTES} ∪ todas as operações das
     * máquinas em {@code EXTENDS}. Quando a cadeia tem implementação, só ela decide (é dela que sai
     * o C); sem implementação, qualquer elemento da cadeia.
     *
     * @param bxmlDirectory pasta dos {@code .bxml}, de onde vêm as operações das máquinas estendidas
     */
    public static Set<String> promotedOperationNames(List<Element> chain, Path bxmlDirectory) {
        Set<String> out = new LinkedHashSet<>();
        if (chain == null || chain.isEmpty()) {
            return out;
        }
        List<Element> deciding = new ArrayList<>();
        for (Element el : chain) {
            if (el != null && "implementation".equals(el.getAttribute("type"))) {
                deciding.add(el);
            }
        }
        if (deciding.isEmpty()) {
            deciding.addAll(chain);
        }
        for (Element el : deciding) {
            if (el == null) continue;
            out.addAll(promotesClause(el));
            for (String extended : references(el, Link.EXTENDS)) {
                out.addAll(operationsOf(extended, directoryOf(el, bxmlDirectory), new LinkedHashSet<>()));
            }
        }
        return out;
    }

    /**
     * Operações que a máquina {@code machineName} oferece a quem a instancia: as suas {@code
     * OPERATIONS}, as que ela promove e, recursivamente, as das máquinas que ela estende.
     */
    private static Set<String> operationsOf(String machineName, Path dir, Set<String> visiting) {
        Set<String> out = new LinkedHashSet<>();
        if (dir == null || machineName == null || !visiting.add(machineName)) {
            return out;
        }
        Path bxml = dir.resolve(machineName + ".bxml");
        if (!Files.isRegularFile(bxml)) {
            return out;
        }
        Element machine;
        try {
            machine = BxmlDocumentLoader.parseMachineElement(bxml);
        } catch (Exception e) {
            return out;
        }
        Element operations = BxmlDomUtils.firstChildElement(machine, "Operations");
        if (operations != null) {
            for (Node n = operations.getFirstChild(); n != null; n = n.getNextSibling()) {
                if (n.getNodeType() == Node.ELEMENT_NODE && "Operation".equals(n.getLocalName())) {
                    String name = ((Element) n).getAttribute("name");
                    if (!name.isBlank()) out.add(name.trim());
                }
            }
        }
        out.addAll(promotesClause(machine));
        for (String extended : references(machine, Link.EXTENDS)) {
            out.addAll(operationsOf(extended, dir, visiting));
        }
        return out;
    }

    /** {@code bxmlDirectory}, ou a pasta do documento de {@code el}. */
    private static Path directoryOf(Element el, Path bxmlDirectory) {
        if (bxmlDirectory != null) {
            return bxmlDirectory;
        }
        String uri = el.getOwnerDocument() == null ? null : el.getOwnerDocument().getDocumentURI();
        if (uri == null || uri.isBlank()) {
            return null;
        }
        try {
            return Path.of(java.net.URI.create(uri)).getParent();
        } catch (Exception e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- grafo do projeto

    /** Lê todos os {@code .bxml} de {@code bxmlDirectory} (um ficheiro inválido é ignorado). */
    public static BxmlComponentGraph fromBxmlDirectory(Path bxmlDirectory) {
        Map<String, Component> components = new LinkedHashMap<>();
        if (bxmlDirectory == null || !Files.isDirectory(bxmlDirectory)) {
            return new BxmlComponentGraph(components);
        }
        List<Path> files;
        try (var stream = Files.list(bxmlDirectory)) {
            files = stream.filter(p -> p.getFileName().toString().endsWith(".bxml")).sorted().toList();
        } catch (Exception e) {
            return new BxmlComponentGraph(components);
        }
        for (Path f : files) {
            try {
                Element root = BxmlDocumentLoader.parseMachineElement(f);
                String name = root.getAttribute("name");
                if (name == null || name.isBlank()) continue;
                Map<Link, List<String>> links = new EnumMap<>(Link.class);
                for (Link link : Link.values()) {
                    links.put(link, references(root, link));
                }
                Element abs = BxmlDomUtils.firstChildElement(root, "Abstraction");
                String abstraction = abs == null || abs.getTextContent().isBlank() ? null : abs.getTextContent().trim();
                components.put(name.trim(), new Component(name.trim(), abstraction, links));
            } catch (Exception ignored) {
                // ficheiro inválido
            }
        }
        return new BxmlComponentGraph(components);
    }

    /** A abstração raiz da cadeia {@code <Abstraction>} de {@code name}. */
    public String rootOf(String name) {
        String current = name;
        for (int guard = 0; guard < 256; guard++) {
            Component c = components.get(current);
            if (c == null || c.abstraction() == null) {
                return current;
            }
            current = c.abstraction();
        }
        return current;
    }

    /** Componente → abstração, para os refinamentos e implementações. */
    public Map<String, String> abstractionParents() {
        Map<String, String> out = new LinkedHashMap<>();
        for (Component c : components.values()) {
            if (c.abstraction() != null) out.put(c.name(), c.abstraction());
        }
        return out;
    }

    /** Arestas instanciadoras de toda a cadeia, atribuídas à raiz abstrata. */
    public BxmlImportsGraph importsGraph() {
        Map<String, List<String>> importerToImported = new LinkedHashMap<>();
        for (Component c : components.values()) {
            LinkedHashSet<String> targets = new LinkedHashSet<>();
            for (Link link : INSTANTIATING) {
                targets.addAll(c.links().get(link));
            }
            if (targets.isEmpty()) continue;
            String root = rootOf(c.name());
            LinkedHashSet<String> merged = new LinkedHashSet<>(importerToImported.getOrDefault(root, List.of()));
            merged.addAll(targets);
            importerToImported.put(root, List.copyOf(merged));
        }
        return BxmlImportsGraph.fromImporterToImported(importerToImported);
    }

    /** Arestas de leitura ({@code SEES} ∪ {@code USES}) das abstrações. */
    public BxmlSeesGraph seesGraph() {
        Map<String, List<String>> viewerToSeen = new LinkedHashMap<>();
        for (Component c : components.values()) {
            if (c.abstraction() != null) continue;
            LinkedHashSet<String> targets = new LinkedHashSet<>();
            for (Link link : VIEWING) {
                targets.addAll(c.links().get(link));
            }
            if (!targets.isEmpty()) viewerToSeen.put(c.name(), List.copyOf(targets));
        }
        return BxmlSeesGraph.fromViewerToSeen(viewerToSeen);
    }
}
