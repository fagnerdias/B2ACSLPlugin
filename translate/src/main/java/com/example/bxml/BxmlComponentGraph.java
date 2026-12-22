package com.example.bxml;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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

    /**
     * Componente: nome, tipo ({@code abstraction}/{@code refinement}/{@code implementation}),
     * abstração (ou {@code null}), ficheiro {@code .bxml} e arestas por cláusula.
     */
    private record Component(
            String name, String type, String abstraction, Path file, Map<Link, List<String>> links) {}

    /** Operação {@code operation} declarada pelo componente {@code machine}. */
    public record OperationRef(String machine, String operation, boolean local) {}

    private final Map<String, Component> components;
    private final Path directory;

    private BxmlComponentGraph(Map<String, Component> components, Path directory) {
        this.components = components;
        this.directory = directory;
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
        Element machine = machineElement(dir, machineName);
        if (machine == null) {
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

    /** Pasta do documento de {@code el} ({@code null} se desconhecida). */
    public static Path directoryOfElement(Element el) {
        return el == null ? null : directoryOf(el, null);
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

    private static final Map<Path, Map.Entry<List<String>, BxmlComponentGraph>> CACHE =
            new ConcurrentHashMap<>();

    /** Igual a {@link #forDirectory}: mantido para os chamadores existentes. */
    public static BxmlComponentGraph fromBxmlDirectory(Path bxmlDirectory) {
        return forDirectory(bxmlDirectory);
    }

    /**
     * O grafo de {@code bxmlDirectory}: todos os {@code .bxml} da pasta e das subpastas (a mesma
     * busca de {@code B2ACSLPipeline.findBxmlFiles}), indexados pelo atributo {@code name} do
     * documento, não pelo nome do ficheiro. Lido uma vez e reaproveitado enquanto a data da pasta
     * não muda (ficheiro novo ou removido), como o cache de documentos de {@link
     * BxmlDocumentLoader}.
     */
    public static BxmlComponentGraph forDirectory(Path bxmlDirectory) {
        if (bxmlDirectory == null || !Files.isDirectory(bxmlDirectory)) {
            return new BxmlComponentGraph(new LinkedHashMap<>(), bxmlDirectory);
        }
        Path key = bxmlDirectory.toAbsolutePath().normalize();
        List<String> signature;
        try {
            signature = List.of(String.valueOf(Files.getLastModifiedTime(key).toMillis()));
        } catch (Exception e) {
            signature = List.of();
        }
        Map.Entry<List<String>, BxmlComponentGraph> cached = CACHE.get(key);
        if (cached != null && cached.getKey().equals(signature)) {
            return cached.getValue();
        }
        BxmlComponentGraph graph = read(key, bxmlFiles(key));
        CACHE.put(key, Map.entry(signature, graph));
        return graph;
    }

    private static List<Path> bxmlFiles(Path dir) {
        try (var stream = Files.walk(dir)) {
            return stream.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase().endsWith(".bxml"))
                    .sorted()
                    .toList();
        } catch (Exception e) {
            return List.of();
        }
    }

    private static BxmlComponentGraph read(Path dir, List<Path> files) {
        Map<String, Component> components = new LinkedHashMap<>();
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
                String type = root.getAttribute("type") == null ? "" : root.getAttribute("type").trim();
                Component previous = components.putIfAbsent(
                        name.trim(), new Component(name.trim(), type, abstraction, f, links));
                if (previous != null) {
                    TranslationWarnings.add("AVISO: o componente " + name.trim() + " aparece em "
                            + previous.file() + " e em " + f + "; usado o primeiro.");
                }
            } catch (Exception ignored) {
                // ficheiro inválido
            }
        }
        return new BxmlComponentGraph(components, dir);
    }

    // ---------------------------------------------------------------- componentes

    /** Os componentes do projeto, pela ordem dos ficheiros. */
    public Set<String> componentNames() {
        return Collections.unmodifiableSet(components.keySet());
    }

    public boolean contains(String name) {
        return name != null && components.containsKey(name);
    }

    /** O ficheiro {@code .bxml} do componente {@code name}, ou {@code null}. */
    public Path fileOf(String name) {
        Component c = name == null ? null : components.get(name);
        return c == null ? null : c.file();
    }

    /** O tipo BXML ({@code abstraction}, {@code refinement}, {@code implementation}) ou {@code ""}. */
    public String typeOf(String name) {
        Component c = name == null ? null : components.get(name);
        return c == null ? "" : c.type();
    }

    /** O nome em {@code <Abstraction>} de {@code name}, ou {@code null}. */
    public String abstractionOf(String name) {
        Component c = name == null ? null : components.get(name);
        return c == null ? null : c.abstraction();
    }

    /** O elemento {@code <Machine>} do componente {@code name}, ou {@code null}. */
    public Element machine(String name) {
        Path f = fileOf(name);
        if (f == null) return null;
        try {
            return BxmlDocumentLoader.parseMachineElement(f);
        } catch (Exception e) {
            return null;
        }
    }

    /** {@link #machine} de {@code name} no grafo de {@code bxmlDirectory}. */
    public static Element machineElement(Path bxmlDirectory, String name) {
        return forDirectory(bxmlDirectory).machine(name);
    }

    /** {@link #fileOf} de {@code name} no grafo de {@code bxmlDirectory}. */
    public static Path machineFile(Path bxmlDirectory, String name) {
        return forDirectory(bxmlDirectory).fileOf(name);
    }

    /** A pasta do C gerado pelo Atelier B para a pasta {@code bdp}: {@code <bdp>/../lang/c}. */
    public static Path defaultCDir(Path bdp) {
        if (bdp == null) return null;
        Path abs = bdp.toAbsolutePath().normalize();
        Path parent = abs.getParent();
        return parent == null ? null : parent.resolve("lang").resolve("c");
    }

    /**
     * O grafo do projeto cujo C gerado está em {@code cDir}: a pasta {@code bdp} ao lado de {@code
     * lang} (inverso de {@link #defaultCDir}). Grafo vazio se não existir.
     */
    public static BxmlComponentGraph forCDir(Path cDir) {
        if (cDir == null) return forDirectory(null);
        Path abs = cDir.toAbsolutePath().normalize();
        Path lang = abs.getParent();
        Path project = lang == null ? null : lang.getParent();
        return forDirectory(project == null ? null : project.resolve("bdp"));
    }

    /** O grafo da pasta do documento de {@code el} (vazio se desconhecida). */
    public static BxmlComponentGraph forElement(Element el) {
        return forDirectory(el == null ? null : directoryOf(el, null));
    }

    /**
     * A raiz abstrata de {@code el} e a cadeia escolhida dela ({@link #chainOf}): {@code [raiz,
     * refinamentos…, folha]}. É o escopo dos {@code SETS}: um conjunto declarado num refinamento ou na
     * implementação pertence à raiz (o C do Atelier B o nomeia {@code <Raiz>__<S>}). Só {@code [el]}
     * quando o documento não vem de uma pasta conhecida; sem a raiz ou com a escolha da folha
     * indecidível, {@code [raiz]}.
     */
    public static List<Element> rootAndChainOf(Element el) {
        if (el == null) return List.of();
        Path dir = directoryOf(el, null);
        if (dir == null) return List.of(el);
        BxmlComponentGraph graph = forDirectory(dir);
        String name = el.getAttribute("name").trim();
        if (!graph.contains(name)) return List.of(el);
        String root = graph.rootOf(name);
        Element rootEl = graph.machine(root);
        if (rootEl == null) return List.of(el);
        List<Element> out = new ArrayList<>();
        out.add(rootEl);
        out.addAll(graph.chainOfQuietlyElements(root));
        return out;
    }

    private List<Element> chainOfQuietlyElements(String root) {
        List<Element> out = new ArrayList<>();
        for (String n : chainOfQuietly(root)) {
            Element e = machine(n);
            if (e != null) out.add(e);
        }
        return out;
    }

    // ---------------------------------------------------------------- cadeia

    /**
     * As folhas da árvore de refinamento de {@code root}: os componentes da árvore que nenhum outro
     * refina. Sem refinamento, a própria raiz.
     */
    public List<String> leavesOf(String root) {
        Set<String> refined = new LinkedHashSet<>();
        List<String> tree = new ArrayList<>();
        for (Component c : components.values()) {
            if (c.abstraction() != null) refined.add(c.abstraction());
            if (root != null && root.equals(rootOf(c.name()))) tree.add(c.name());
        }
        List<String> leaves = new ArrayList<>();
        for (String n : tree) {
            if (!refined.contains(n)) leaves.add(n);
        }
        return leaves;
    }

    /**
     * A folha escolhida para {@code root}, pela mesma regra do {@code B2Acsl.escolherImplementacao}
     * do B2ACSLRules: a única folha, ou a única folha com {@code <folha>.c} em {@code cDir}.
     *
     * @throws IllegalStateException se houver mais de uma folha e não um único {@code .c}
     */
    public String selectedLeaf(String root, Path cDir) {
        List<String> leaves = leavesOf(root);
        if (leaves.isEmpty()) {
            return root;
        }
        if (leaves.size() == 1) {
            return leaves.get(0);
        }
        List<String> withC = new ArrayList<>();
        for (String leaf : leaves) {
            if (cDir != null && Files.isRegularFile(cDir.resolve(leaf + ".c"))) withC.add(leaf);
        }
        if (withC.size() == 1) {
            return withC.get(0);
        }
        throw new IllegalStateException(root + " tem mais de uma implementacao " + leaves
                + " e nao ha um unico <implementacao>.c em " + cDir);
    }

    /**
     * A cadeia de {@code root} abaixo dela: os refinamentos, de cima para baixo, e por último a
     * folha escolhida ({@link #selectedLeaf}), seguindo {@code <Abstraction>} da folha para cima.
     * Vazia quando a raiz não tem refinamento.
     */
    public List<String> chainOf(String root, Path cDir) {
        String leaf = selectedLeaf(root, cDir);
        List<String> chain = new ArrayList<>();
        String cur = leaf;
        Set<String> seen = new LinkedHashSet<>();
        while (cur != null && !cur.equals(root) && seen.add(cur)) {
            chain.add(0, cur);
            cur = abstractionOf(cur);
        }
        return List.copyOf(chain);
    }

    /** {@link #chainOf}, como ficheiros. */
    public List<Path> chainPaths(String root, Path cDir) {
        List<Path> out = new ArrayList<>();
        for (String n : chainOf(root, cDir)) {
            out.add(fileOf(n));
        }
        return out;
    }

    /** {@link #chainOf}, como elementos {@code <Machine>}. */
    public List<Element> chainElements(String root, Path cDir) {
        List<Element> out = new ArrayList<>();
        for (String n : chainOf(root, cDir)) {
            Element el = machine(n);
            if (el != null) out.add(el);
        }
        return out;
    }

    /** A cadeia de {@code root} com a pasta C padrão ({@link #defaultCDir}). */
    public List<Element> chainElements(String root) {
        return chainElements(root, defaultCDir(directory));
    }

    /** A implementação escolhida de {@code root} (folha do tipo implementação), ou {@code null}. */
    public String implementationOf(String root, Path cDir) {
        String leaf = selectedLeaf(root, cDir);
        return "implementation".equalsIgnoreCase(typeOf(leaf)) ? leaf : null;
    }

    /** {@link #implementationOf} com a pasta C padrão. */
    public String implementationOf(String root) {
        return implementationOf(root, defaultCDir(directory));
    }

    /** As raízes abstratas do projeto (componentes sem {@code <Abstraction>}), pela ordem. */
    public List<String> roots() {
        List<String> out = new ArrayList<>();
        for (Component c : components.values()) {
            if (c.abstraction() == null) out.add(c.name());
        }
        return out;
    }

    /**
     * A raiz abstrata cujo componente gerou o ficheiro C {@code cFile} (o Atelier B nomeia o
     * {@code .c} pela implementação e o {@code .h} pela abstração: {@code ContextI.c} →
     * {@code Context}). Vazio se o nome do ficheiro não for um componente do projeto.
     */
    public Optional<String> rootOfCFile(Path cFile) {
        if (cFile == null || cFile.getFileName() == null) return Optional.empty();
        String file = cFile.getFileName().toString();
        int dot = file.lastIndexOf('.');
        String stem = dot > 0 ? file.substring(0, dot) : file;
        if (contains(stem)) return Optional.of(rootOf(stem));
        // .c sem componente de mesmo nome (escrito à mão, ou de uma implementação sem .bxml, como
        // cv_rel_i.c e measure_bs.c): o #include "<M>.h" do próprio ficheiro diz que máquina implementa
        for (String header : includedHeaders(cFile)) {
            if (contains(header)) return Optional.of(rootOf(header));
        }
        return Optional.empty();
    }

    private static final Pattern INCLUDE = Pattern.compile("^\\s*#\\s*include\\s+\"([^\"/]+)\\.h\"");

    /** Nomes (sem {@code .h}) dos cabeçalhos locais incluídos por {@code cFile}, na ordem. */
    private static List<String> includedHeaders(Path cFile) {
        List<String> out = new ArrayList<>();
        if (!Files.isRegularFile(cFile)) return out;
        try {
            for (String line : Files.readAllLines(cFile, java.nio.charset.StandardCharsets.ISO_8859_1)) {
                Matcher m = INCLUDE.matcher(line);
                if (m.find()) out.add(m.group(1));
            }
        } catch (java.io.IOException e) {
            return out;
        }
        return out;
    }

    /** Mapa ficheiro C → raiz abstrata, para os ficheiros de {@code cFiles} que são componentes. */
    public Map<Path, String> rootByCFile(List<Path> cFiles) {
        Map<Path, String> out = new LinkedHashMap<>();
        if (cFiles == null) return out;
        for (Path f : cFiles) {
            rootOfCFile(f).ifPresent(r -> out.put(f, r));
        }
        return out;
    }

    // ---------------------------------------------------------------- operações

    private static List<String> operationNames(Element machine, String clause) {
        List<String> out = new ArrayList<>();
        Element ops = machine == null ? null : BxmlDomUtils.firstChildElement(machine, clause);
        if (ops == null) return out;
        for (Node n = ops.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n.getNodeType() == Node.ELEMENT_NODE && "Operation".equals(n.getLocalName())) {
                String name = ((Element) n).getAttribute("name");
                if (!name.isBlank()) out.add(name.trim());
            }
        }
        return out;
    }

    /**
     * A máquina que declara a operação {@code op} oferecida por {@code machineName}: a própria, se
     * {@code op} está nas suas {@code OPERATIONS}; senão a que ela promove ({@code PROMOTES} de uma
     * instanciada, em qualquer componente da sua cadeia) ou estende. {@code null} se não oferece.
     */
    public String declaringMachine(String machineName, String op) {
        return declaringMachine(machineName, op, new LinkedHashSet<>());
    }

    private String declaringMachine(String machineName, String op, Set<String> visiting) {
        if (machineName == null || op == null || !visiting.add(machineName)) return null;
        if (operationNames(machine(machineName), "Operations").contains(op)) {
            return machineName;
        }
        List<String> layers = new ArrayList<>();
        layers.add(machineName);
        layers.addAll(chainOfQuietly(machineName));
        for (String layer : layers) {
            Component c = components.get(layer);
            if (c == null) continue;
            boolean promotes = promotesClause(machine(layer)).contains(op);
            List<String> candidates = new ArrayList<>(c.links().get(Link.EXTENDS));
            if (promotes) {
                candidates.addAll(c.links().get(Link.IMPORTS));
                candidates.addAll(c.links().get(Link.INCLUDES));
            }
            for (String m : candidates) {
                String d = declaringMachine(m, op, visiting);
                if (d != null) return d;
            }
        }
        return null;
    }

    private List<String> chainOfQuietly(String root) {
        try {
            return chainOf(root, defaultCDir(directory));
        } catch (IllegalStateException e) {
            return List.of();
        }
    }

    /**
     * A operação que uma chamada {@code op} feita na cadeia de {@code root} invoca: primeiro as
     * {@code LOCAL_OPERATIONS} da implementação; depois as operações oferecidas ({@link
     * #declaringMachine}) pelas máquinas que a cadeia instancia ({@code IMPORTS}/{@code
     * EXTENDS}/{@code INCLUDES}); por último as das máquinas vistas (operações de consulta). Duas
     * instanciadas que oferecem a mesma operação dão AVISO (vale a primeira, na ordem das cláusulas).
     * O nome pode vir prefixado pela instância ({@code x.op}).
     */
    public Optional<OperationRef> resolveCall(String root, String op) {
        if (root == null || op == null || op.isBlank()) return Optional.empty();
        String bare = op.contains(".") ? op.substring(op.lastIndexOf('.') + 1) : op;
        List<String> layers = new ArrayList<>();
        layers.add(root);
        layers.addAll(chainOfQuietly(root));
        for (int i = layers.size() - 1; i >= 0; i--) {
            if (operationNames(machine(layers.get(i)), "Local_Operations").contains(bare)) {
                return Optional.of(new OperationRef(layers.get(i), bare, true));
            }
        }
        for (List<Link> kind : List.of(INSTANTIATING, VIEWING)) {
            LinkedHashSet<String> targets = new LinkedHashSet<>();
            for (String layer : layers) {
                Component c = components.get(layer);
                if (c == null) continue;
                for (Link link : kind) targets.addAll(c.links().get(link));
            }
            List<String> declaring = new ArrayList<>();
            for (String m : targets) {
                String d = declaringMachine(m, bare);
                if (d != null && !declaring.contains(d)) declaring.add(d);
            }
            if (declaring.size() > 1) {
                TranslationWarnings.add("AVISO: a chamada " + op + " em " + root
                        + " é oferecida por mais de uma máquina " + declaring + "; usada " + declaring.get(0) + ".");
            }
            if (!declaring.isEmpty()) {
                return Optional.of(new OperationRef(declaring.get(0), bare, false));
            }
        }
        return Optional.empty();
    }

    /** O elemento {@code <Operation>} de {@code ref}, ou {@code null}. */
    public Element operation(OperationRef ref) {
        if (ref == null) return null;
        Element m = machine(ref.machine());
        Element ops = m == null ? null
                : BxmlDomUtils.firstChildElement(m, ref.local() ? "Local_Operations" : "Operations");
        if (ops == null) return null;
        for (Node n = ops.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n.getNodeType() == Node.ELEMENT_NODE && "Operation".equals(n.getLocalName())
                    && ref.operation().equals(((Element) n).getAttribute("name"))) {
                return (Element) n;
            }
        }
        return null;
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
