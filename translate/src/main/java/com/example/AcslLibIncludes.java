package com.example;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.example.acsl.LibManifest;
import com.example.acsl.LibUsage;

/**
 * Detecta símbolos da {@code B2ACSLLib} no texto ACSL gerado e produz linhas {@code include "..."}
 * para os ficheiros correspondentes. Toda a resolução de dependências é feita exclusivamente a
 * partir do manifesto da biblioteca ({@link com.example.acsl.LibManifest}, {@code
 * b2acsl/lib_manifest.json}, gravado por {@code make lib-manifest}).
 *
 * <p>Entram os arquivos das declarações que o texto usa ({@link LibUsage}: chamadas de símbolos, com a
 * sobrecarga resolvida por aridade e tipo, e constantes soltas como {@code NAT} ou {@code succ}) e o
 * seu fecho no grafo de arquivos do manifesto: includes explícitos e os arquivos das declarações que
 * as suas usam, resolvidas por tipo ({@code is_partial_function} usa o {@code ran} de relação;
 * {@code disjoint}, o {@code equals} de conjunto).
 *
 * <p>Propriedades opcionais (JVM / {@code META-INF/b2acsl.properties}, lidas via {@link
 * B2AcslConfig}):
 * <ul>
 *   <li>{@code b2acsl.acslLibIncludeBase} — caminho até à pasta que contém {@code set_functions/}.</li>
 *   <li>{@code b2acsl.acslLibIncludeMiddle} — segmento opcional (ex. {@code import}).</li>
 *   <li>{@code b2acsl.acslLibSourceDir} — raiz no disco com o mesmo layout que {@code B2ACSLLib}.</li>
 * </ul>
 *
 * <p>A pasta de saída persistente (antes {@code b2acsl.targetAcslDir}, default {@code
 * target/b2acsl-acsl}) já não é uma property — é o parâmetro {@code Path targetAcslDir} explícito
 * de {@link #copyReferencedLibraryFiles(String, Path, Path)} e suas sobrecargas.
 *
 * <p>O bloco {@code include} inserido na especificação lista os arquivos do fecho que nenhum outro do
 * fecho inclui (os {@code *_axioms/} entram pelo {@code include} do arquivo de funções na cópia
 * {@code import/}), em ordem topológica ({@link LibManifest#includeOrder}).
 */
public final class AcslLibIncludes {

    private AcslLibIncludes() {}

    private static final Pattern INCLUDE_IN_LIB =
            Pattern.compile("include\\s+\"([^\"]+)\"\\s*;", Pattern.MULTILINE);

    /** {@code types.acsl} — tipos base {@code Set}, {@code Tuple}, {@code Relation}, {@code Function}. */
    private static final String TYPES_LIB_REL = "types.acsl";

    public static String formatIncludeBlock(String acslText) {
        return formatIncludeBlock(acslText, null);
    }

    /**
     * Como {@link #formatIncludeBlock(String)}, mas concatena {@code extraTextForSymbolScan} só para
     * detetar símbolos da biblioteca (includes e {@link #copyReferencedLibraryFiles}); esse texto
     * não entra no ficheiro gerado.
     */
    public static String formatIncludeBlock(String acslText, String extraTextForSymbolScan) {
        return formatIncludeBlock(acslText, extraTextForSymbolScan, null);
    }

    /**
     * Como {@link #formatIncludeBlock(String, String)}, fundindo caminhos relativos da
     * {@code B2ACSLLib} vindos de máquinas {@code SEES} (sem duplicar linhas {@code include}).
     */
    public static String formatIncludeBlock(
            String acslText, String extraTextForSymbolScan, java.util.Collection<String> additionalLibRelPaths) {
        List<String> lines = collectIncludeLines(acslText, extraTextForSymbolScan, additionalLibRelPaths);
        if (lines.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String line : lines) {
            sb.append(line).append('\n');
        }
        sb.append('\n');
        return sb.toString();
    }

    private static final Pattern FIRST_AXIOMATIC_OR_FUNCTION =
            Pattern.compile("(?m)^\\s*(axiomatic|function)\\s+");

    /**
     * Caminhos relativos na {@code B2ACSLLib} declarados no preâmbulo ({@code include "import/…"}),
     * excluindo {@code include "OutraMaquina.acsl"}.
     */
    public static List<String> parseLibIncludeRelativePathsFromPreamble(String acslText) {
        if (acslText == null || acslText.isBlank()) {
            return List.of();
        }
        int preambleEnd = acslText.length();
        Matcher cut = FIRST_AXIOMATIC_OR_FUNCTION.matcher(acslText);
        if (cut.find()) {
            preambleEnd = cut.start();
        }
        String preamble = acslText.substring(0, preambleEnd);
        LinkedHashSet<String> out = new LinkedHashSet<>();
        Matcher m = INCLUDE_IN_LIB.matcher(preamble);
        while (m.find()) {
            String includePath = m.group(1).replace('\\', '/').trim();
            if (includePath.isEmpty()) {
                continue;
            }
            if (isOtherMachineAcslInclude(includePath)) {
                continue;
            }
            String rel = includePathToLibRelativePath(includePath);
            if (!rel.isBlank()) {
                out.add(rel);
            }
        }
        return List.copyOf(out);
    }

    /** {@code MaquinaVista.acsl} no mesmo diretório — não é include da biblioteca. */
    private static boolean isOtherMachineAcslInclude(String includePath) {
        String p = includePath.replace('\\', '/');
        int slash = p.lastIndexOf('/');
        String base = slash >= 0 ? p.substring(slash + 1) : p;
        return base.endsWith(".acsl")
                && slash < 0
                && !TYPES_LIB_REL.equals(p)
                && !p.equals("types.acsl");
    }

    /** {@code import/set_functions/belongs.acsl} → {@code set_functions/belongs.acsl}. */
    private static String includePathToLibRelativePath(String includePath) {
        String p = includePath.replace('\\', '/');
        B2AcslConfig cfg = B2AcslConfig.fromSystemProperties();
        String middle = cfg.acslLibIncludeMiddle();
        String base = cfg.acslLibIncludeBase();
        if (!middle.isEmpty()) {
            String midPrefix = middle.endsWith("/") ? middle : middle + "/";
            if (p.startsWith(midPrefix)) {
                p = p.substring(midPrefix.length());
            }
        }
        if (!base.isEmpty()) {
            String basePrefix = base.endsWith("/") ? base : base + "/";
            if (p.startsWith(basePrefix)) {
                p = p.substring(basePrefix.length());
            }
            if (!middle.isEmpty()) {
                String midPrefix = middle.endsWith("/") ? middle : middle + "/";
                if (p.startsWith(midPrefix)) {
                    p = p.substring(midPrefix.length());
                }
            }
        }
        return p;
    }

    /**
     * Remove linhas {@code include "import/…"} / {@code include "…/…/*.acsl"} do preâmbulo,
     * mantendo comentários iniciais e o corpo ({@code axiomatic}, {@code function}, …).
     */
    public static String removeLibIncludesFromPreamble(String acslText) {
        if (acslText == null || acslText.isBlank()) {
            return acslText == null ? "" : acslText;
        }
        Matcher cut = FIRST_AXIOMATIC_OR_FUNCTION.matcher(acslText);
        int bodyStart = cut.find() ? cut.start() : acslText.length();
        String header = acslText.substring(0, bodyStart);
        String body = acslText.substring(bodyStart);
        StringBuilder keptHeader = new StringBuilder();
        for (String line : header.split("\n", -1)) {
            String trimmed = line.trim();
            if (trimmed.startsWith("include \"")) {
                String path = trimmed.substring("include \"".length());
                int end = path.indexOf('"');
                if (end >= 0) {
                    path = path.substring(0, end);
                }
                if (!isOtherMachineAcslInclude(path)) {
                    continue;
                }
            }
            keptHeader.append(line).append('\n');
        }
        String h = keptHeader.toString();
        if (!h.isBlank() && !h.endsWith("\n\n")) {
            if (!h.endsWith("\n")) {
                h = h + "\n";
            }
            h = h + "\n";
        }
        return h + body;
    }

    /** Corpo ACSL após o bloco de {@code include} do preâmbulo (para varredura de símbolos). */
    public static String acslBodyAfterPreambleIncludes(String acslText) {
        if (acslText == null || acslText.isBlank()) {
            return "";
        }
        Matcher cut = FIRST_AXIOMATIC_OR_FUNCTION.matcher(acslText);
        if (cut.find()) {
            return acslText.substring(cut.start());
        }
        return acslText;
    }

    /** Os arquivos da biblioteca de que o texto (mais {@code extraTextForSymbolScan}) precisa. */
    public static Set<String> transitiveLibRelativePathsForScan(String acslText, String extraTextForSymbolScan) {
        return libClosure(scanText(acslText, extraTextForSymbolScan), null);
    }

    /**
     * Símbolos da biblioteca conhecidos cujo ficheiro definidor está no fecho transitivo calculado
     * por {@link #transitiveLibRelativePathsForScan} (o primeiro arquivo das suas sobrecargas, no
     * manifesto).
     */
    public static Set<String> allowedLibSymbolsForTransitiveIncludes(
            String acslText, String extraTextForSymbolScan) {
        Set<String> paths = transitiveLibRelativePathsForScan(acslText, extraTextForSymbolScan);
        if (paths.isEmpty()) {
            return Set.of();
        }
        com.example.acsl.LibManifest m = com.example.acsl.LibManifest.load();
        Set<String> out = new LinkedHashSet<>();
        for (String sym : m.symbolNames()) {
            List<String> defs = m.filesOf(sym);
            if (!defs.isEmpty() && paths.contains(defs.get(0))) {
                out.add(sym);
            }
        }
        return out;
    }

    /** Nomes dos blocos {@code axiomatic} da biblioteca, na ordem de declaração do manifesto. */
    public static List<String> orderedLibFunctionAxiomaticNames() {
        return LibManifest.load().axiomaticOrder();
    }

    /**
     * Apaga a pasta da biblioteca espelhada ({@code import/} por defeito) sob o diretório de saída
     * dos {@code .acsl}, para sincronização completa antes de nova cópia na mesma execução.
     */
    public static void resetLibraryBundleUnderOutput(Path outputDirectory) throws IOException {
        deleteLibraryBundleRecursive(libraryBundleRootUnderOutput(outputDirectory));
    }

    private static void deleteLibraryBundleRecursive(Path bundleRoot) throws IOException {
        if (bundleRoot == null || !Files.exists(bundleRoot)) {
            return;
        }
        try (var stream = Files.walk(bundleRoot)) {
            for (Path p : stream.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }

    /**
     * Copia a biblioteca referenciada (fecho transitivo de {@code include}) para
     * {@code generatedAcslFile.getParent()/…} e espelha em {@code targetAcslDir}
     * (ver {@link #resolveTargetAcslStagingRoot(Path)}).
     */
    public static void copyReferencedLibraryFiles(String acslText, Path generatedAcslFile, Path targetAcslDir)
            throws IOException {
        copyReferencedLibraryFiles(acslText, generatedAcslFile, null, null, targetAcslDir);
    }

    /**
     * @param extraTextForSymbolScan texto extra só para descobrir ficheiros da lib a copiar
     */
    public static void copyReferencedLibraryFiles(
            String acslText, Path generatedAcslFile, String extraTextForSymbolScan, Path targetAcslDir)
            throws IOException {
        copyReferencedLibraryFiles(acslText, generatedAcslFile, extraTextForSymbolScan, null, targetAcslDir);
    }

    /**
     * Copia para {@code import/} o fecho transitivo dos ficheiros declarados no preâmbulo do
     * {@code .acsl} gerado (e suplementos de varredura), alinhado com {@link #formatIncludeBlock}.
     *
     * @param additionalLibRelPaths caminhos relativos extra (ex. de máquinas {@code SEES}/{@code IMPORTS})
     * @param targetAcslDir raiz de staging persistente (tipicamente o {@code lang/c} resolvido pelo
     *     pipeline para o projeto em curso); {@code null} cai no default {@code target/b2acsl-acsl}
     */
    public static void copyReferencedLibraryFiles(
            String acslText,
            Path generatedAcslFile,
            String extraTextForSymbolScan,
            java.util.Collection<String> additionalLibRelPaths,
            Path targetAcslDir)
            throws IOException {
        Set<String> toCopy =
                collectLibRelativePathsToMaterialize(
                        acslText, extraTextForSymbolScan, additionalLibRelPaths);
        if (toCopy.isEmpty()) {
            return;
        }

        Path diskRoot = resolveAcslLibRootOnDisk();
        if (toCopy.stream().noneMatch(rel -> libFileExists(diskRoot, rel.replace('\\', '/')))) {
            return;
        }

        Path outParent = generatedAcslFile.toAbsolutePath().getParent().normalize();
        Path bundleOut = libraryBundleRootUnderOutput(outParent);
        Path targetRoot = resolveTargetAcslStagingRoot(targetAcslDir);
        Path bundleTarget = libraryBundleRootUnderOutput(targetRoot);
        boolean sameBundle =
                bundleOut.toAbsolutePath().normalize().equals(bundleTarget.toAbsolutePath().normalize());

        for (String rel : toCopy) {
            String n = rel.replace('\\', '/');
            if (!libFileExists(diskRoot, n)) {
                continue;
            }
            materializeLibFile(n, bundleOut.resolve(n), diskRoot);
            if (!sameBundle) {
                materializeLibFile(n, bundleTarget.resolve(n), diskRoot);
            }
        }

        if (!outParent.toAbsolutePath().normalize().equals(targetRoot.toAbsolutePath().normalize())) {
            Files.createDirectories(targetRoot);
            Path specDest = targetRoot.resolve(generatedAcslFile.getFileName());
            copyFileWithCpPreferred(generatedAcslFile, specDest);
        }
    }

    /**
     * Os arquivos da biblioteca a materializar em {@code import/}: o fecho dos includes do preâmbulo do
     * {@code .acsl}, das declarações usadas no texto e dos caminhos dados. O fecho já segue os
     * {@code include} internos (os {@code *_axioms/} vêm com o arquivo de funções que os inclui).
     */
    private static Set<String> collectLibRelativePathsToMaterialize(
            String acslText,
            String extraTextForSymbolScan,
            java.util.Collection<String> additionalLibRelPaths) {
        List<String> seeds = new ArrayList<>(parseLibIncludeRelativePathsFromPreamble(acslText));
        if (additionalLibRelPaths != null) seeds.addAll(additionalLibRelPaths);
        return libClosure(scanText(acslText, extraTextForSymbolScan), seeds);
    }

    static List<String> collectIncludeLines(String acslText) {
        return collectIncludeLines(acslText, null);
    }

    static List<String> collectIncludeLines(String acslText, String extraTextForSymbolScan) {
        return collectIncludeLines(acslText, extraTextForSymbolScan, null);
    }

    /**
     * As linhas {@code include} da especificação: o fecho dos arquivos de que o texto e os caminhos
     * dados precisam, sem os arquivos que outro do fecho já inclui, em ordem topológica ({@link
     * LibManifest#includeOrder}).
     */
    static List<String> collectIncludeLines(
            String acslText,
            String extraTextForSymbolScan,
            java.util.Collection<String> additionalLibRelPaths) {
        Set<String> closure = libClosure(scanText(acslText, extraTextForSymbolScan), additionalLibRelPaths);
        if (closure.isEmpty()) {
            return List.of();
        }
        B2AcslConfig cfg = B2AcslConfig.fromSystemProperties();
        String base = cfg.acslLibIncludeBase();
        String middle = cfg.acslLibIncludeMiddle();
        List<String> lines = new ArrayList<>();
        for (String rel : LibManifest.load().includeOrder(closure)) {
            lines.add(buildIncludeLine(base, middle, rel));
        }
        return lines;
    }

    private static String scanText(String acslText, String extraTextForSymbolScan) {
        String scan = acslText == null ? "" : acslText;
        if (extraTextForSymbolScan != null && !extraTextForSymbolScan.isBlank()) {
            scan = scan + "\n" + extraTextForSymbolScan;
        }
        return scan;
    }

    /**
     * O fecho, no grafo de arquivos do manifesto, dos arquivos das declarações da biblioteca usadas em
     * {@code text} ({@link LibUsage}: sobrecarga resolvida por aridade e tipo) e dos arquivos {@code
     * seedFiles}. Semente que não é arquivo da biblioteca: AVISO.
     */
    private static Set<String> libClosure(String text, java.util.Collection<String> seedFiles) {
        LibManifest m = LibManifest.load();
        Set<String> files = new LinkedHashSet<>();
        for (String id : LibUsage.declarations(text, m)) {
            files.addAll(m.fileClosure(m.decl(id).file()));
        }
        if (seedFiles != null) {
            for (String seed : seedFiles) {
                if (seed == null || seed.isBlank()) continue;
                String rel = seed.replace('\\', '/').trim();
                if (!m.files().containsKey(rel)) {
                    System.err.println("[B2ACSL] AVISO: include \"" + rel + "\" não é arquivo da B2ACSLLib; ignorado.");
                    continue;
                }
                files.addAll(m.fileClosure(rel));
            }
        }
        return files;
    }

    private static boolean libFileExists(Path diskRoot, String rel) {
        if (diskRoot != null && Files.isRegularFile(diskRoot.resolve(rel))) {
            return true;
        }
        return openClasspathAcslLib(rel) != null;
    }

    private static InputStream openClasspathAcslLib(String rel) {
        String slash = B2AcslLibraryPaths.classpathResource(rel);
        InputStream in = AcslLibIncludes.class.getResourceAsStream(slash);
        if (in != null) return in;
        ClassLoader tccl = Thread.currentThread().getContextClassLoader();
        if (tccl != null) {
            in = tccl.getResourceAsStream(B2AcslLibraryPaths.classpathResourceStreamName(rel));
            if (in != null) return in;
        }
        return ClassLoader.getSystemResourceAsStream(B2AcslLibraryPaths.classpathResourceStreamName(rel));
    }

    private static void materializeLibFile(String rel, Path dest, Path diskRoot) throws IOException {
        Files.createDirectories(dest.getParent());
        Path srcDisk = diskRoot != null ? diskRoot.resolve(rel) : null;
        if (srcDisk != null && Files.isRegularFile(srcDisk)) {
            runCp(srcDisk, dest);
            return;
        }
        try (InputStream in = openClasspathAcslLib(rel)) {
            if (in == null) {
                System.err.println("[B2ACSL] B2ACSLLib em falta no classpath: " + rel);
                return;
            }
            Files.copy(in, dest, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void copyFileWithCpPreferred(Path src, Path dest) throws IOException {
        Files.createDirectories(dest.getParent());
        if (Files.isRegularFile(src)) {
            runCp(src.toAbsolutePath(), dest.toAbsolutePath());
        } else {
            Files.copy(src, dest, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void runCp(Path absoluteSrc, Path absoluteDest) throws IOException {
        ProcessBuilder pb =
                new ProcessBuilder(
                        "cp",
                        absoluteSrc.toString(),
                        absoluteDest.toString());
        pb.redirectError(ProcessBuilder.Redirect.PIPE);
        pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        Process proc = pb.start();
        try {
            boolean finished = proc.waitFor(60, TimeUnit.SECONDS);
            if (!finished) {
                proc.destroyForcibly();
                throw new IOException("cp: timeout");
            }
            if (proc.exitValue() != 0) {
                String err = new String(proc.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
                throw new IOException("cp falhou (" + proc.exitValue() + "): " + err.trim());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("cp interrompido", e);
        }
    }

    static Path libraryBundleRootUnderOutput(Path outputDirectory) {
        Path out = outputDirectory.toAbsolutePath().normalize();
        String middle = B2AcslConfig.fromSystemProperties().acslLibIncludeMiddle();
        if (middle.isBlank()) {
            return out;
        }
        if (middle.contains("..") || Path.of(middle).isAbsolute()) {
            return out.resolve("import");
        }
        return out.resolve(middle);
    }

    private static Path resolveAcslLibRootOnDisk() {
        String p = B2AcslConfig.fromSystemProperties().acslLibSourceDir();
        if (!p.isBlank()) {
            Path x = Path.of(p).toAbsolutePath().normalize();
            if (Files.isDirectory(x.resolve("set_functions"))) {
                return x;
            }
        }
        Path dev = B2AcslLibraryPaths.devRoot();
        if (Files.isDirectory(dev.resolve("set_functions"))) {
            return dev;
        }
        return null;
    }

    /**
     * Raiz de staging para a cópia persistente do bundle da lib. {@code targetAcslDir} chega
     * explicitamente do chamador (thread-safe, sem estado partilhado) — antes era lido de uma
     * property JVM ({@code b2acsl.targetAcslDir}) escrita dinamicamente por {@code
     * B2ACSLPipeline#run} a cada chamada; {@code null} aqui cai no mesmo default de sempre
     * ({@code target/b2acsl-acsl} relativo a {@code user.dir}).
     */
    private static Path resolveTargetAcslStagingRoot(Path targetAcslDir) {
        if (targetAcslDir != null) {
            return targetAcslDir.toAbsolutePath().normalize();
        }
        Path base = Path.of("target/b2acsl-acsl");
        base = Path.of(System.getProperty("user.dir", ".")).resolve(base);
        return base.toAbsolutePath().normalize();
    }

    static String buildIncludeLine(String base, String middle, String relativePath) {
        String rel = relativePath.replace('\\', '/');
        StringBuilder path = new StringBuilder();
        if (!base.isEmpty()) {
            String b = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
            path.append(b);
        }
        if (!middle.isEmpty()) {
            if (path.length() > 0) path.append('/');
            path.append(middle);
        }
        if (!rel.isEmpty()) {
            if (path.length() > 0) path.append('/');
            path.append(rel);
        }
        return "include \"" + path + "\";";
    }
}
