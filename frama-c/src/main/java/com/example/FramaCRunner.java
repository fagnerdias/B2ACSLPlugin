package com.example;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.example.bxml.BxmlImportsGraph;
import com.example.bxml.BxmlSeesGraph;
import com.example.bxml.GhostOperationsCiGenerator;
import com.example.ui.FormalVerificationReportDialog;
import com.example.ui.PreVerificationErrorDialog;
import com.example.ui.VerificationProgressDialog;
import com.example.ui.VerificationReportData;
import com.example.analysis.LoopUnrollLevelEstimator;
import com.example.ui.WpOptionsDialog.WpOptions;

/**
 * Invocação do Frama-C ({@code -acsl-import} + {@code -wp}), com retry de auto-cura para colisões
 * de palavra reservada e execução opcional por-operação. Extraído de {@code B2ACSLPipeline}
 * (WMC=607) por extract-class puro: nenhuma linha de lógica mudou, só o arquivo em que vive.
 *
 * <p>Classe {@code public} (ao contrário do resto deste pacote, pensado só para uso interno entre
 * módulos Maven do mesmo reactor) especificamente para expor {@link #verify} como entry point
 * reutilizável por chamadores verdadeiramente externos (fora deste pacote/reactor) — ver o jar
 * standalone produzido por {@code frama-c/pom.xml} (classifier {@code all}).
 */
public final class FramaCRunner {

    private FramaCRunner() {}

    /**
     * Saída gerada pelo Frama-C {@code -print} no mesmo diretório — não é ficheiro-fonte. Movida
     * para cá (de {@code B2ACSLPipeline}) no split em módulos Maven: era a única referência real
     * (não-javadoc) de um módulo {@code frama-c} a um módulo {@code cli}, o que quebraria o grafo
     * de dependências acíclico entre módulos.
     */
    public static final String MERGED_CODE_FILE_NAME = "merged_code.c";

    private static final String FRAMA_C = "frama-c";

    /** Linha {@code [wp] N goals scheduled} — nº de provas que o WP agendou para a função corrente. */
    private static final Pattern WP_GOALS_SCHEDULED_LINE =
            Pattern.compile("^\\[wp\\]\\s+(\\d+)\\s+goals?\\s+scheduled\\s*$");

    private static final Pattern ACSL_OPERATION_CONTRACT_FUNCTION =
            Pattern.compile("(?m)^\\s*function\\s+([A-Za-z_]\\w*)\\s*:");

    /**
     * A raiz abstrata do componente que gerou {@code cFile}, pelo grafo de componentes da pasta
     * {@code bdp} do projeto ({@link BxmlComponentGraph#forCDir}): o Atelier B nomeia o {@code .c}
     * pela implementação ({@code ContextI.c}, {@code Foo_i.c}) e o {@code .acsl} sai com o nome da
     * raiz. Sem componente com esse nome, o próprio nome do ficheiro.
     */
    private static String abstractMachineNameFromCFile(Path cFile, Path cDir) {
        String base = cFile.getFileName().toString();
        if (base.endsWith(".c")) {
            base = base.substring(0, base.length() - 2);
        }
        return com.example.bxml.BxmlComponentGraph.forCDir(cDir).rootOfCFile(cFile).orElse(base);
    }

    /**
     * Ordena {@code cFiles} pela mesma ordem topológica (dependências antes de quem as usa) de
     * {@code acslImportFiles}, em vez da ordem alfabética de {@link #findCFiles}. Máquinas sem
     * posição conhecida em {@code acslImportFiles} mantêm a ordem relativa original (sort estável).
     */
    private static List<Path> orderCFilesByAcslImportOrder(
            List<Path> cFiles, List<Path> acslImportFiles, Path cDir) {
        Map<String, Integer> rank = new HashMap<>();
        for (int i = 0; i < acslImportFiles.size(); i++) {
            String fileName = acslImportFiles.get(i).getFileName().toString();
            if (fileName.endsWith(".acsl")) {
                rank.putIfAbsent(fileName.substring(0, fileName.length() - ".acsl".length()), i);
            }
        }
        List<Path> ordered = new ArrayList<>(cFiles);
        ordered.sort(
                Comparator.comparingInt(
                        (Path p) -> rank.getOrDefault(abstractMachineNameFromCFile(p, cDir), Integer.MAX_VALUE)));
        return ordered;
    }

    /**
     * Palavras que o próprio B2ACSL usa estruturalmente no formato intermédio {@code function X:
     * contract: requires …; ensures …;} passado ao {@code -acsl-import} (e nos blocos {@code
     * axiomatic}/{@code ghost} gerados), MAIS os tipos genéricos fundamentais da B2ACSLLib
     * ({@code Set}/{@code Tuple}/{@code Relation}/{@code Function} de {@code types.acsl} e os
     * equivalentes {@code D}-prefixados do universo ghost isolado). Se o token reportado como erro
     * de sintaxe for um destes, a colisão não é curável por renomeação simples: renomear uma
     * palavra estrutural quebraria o próprio formato intermédio, e renomear um tipo da lib nunca
     * corrige nada (o erro real é outro — ex. a gramática restrita de {@code \exists}/{@code
     * \forall} dentro do bloco {@code function X: contract:} só aceita tipos escalares embutidos,
     * nunca um identificador de tipo definido pelo utilizador, genérico ou não) — só produz
     * ficheiros corrompidos após as 5 tentativas (ex.: {@code Function_b_b_b_b_b}), mascarando a
     * mensagem de erro original do Frama-C que apontava a causa real.
     */
    private static final Set<String> PROTECTED_ACSL_STRUCTURAL_WORDS =
            Set.of(
                    "requires", "ensures", "assigns", "contract", "function", "at", "assert",
                    "ghost", "loop", "invariant", "variant", "axiom", "axiomatic", "predicate",
                    "logic", "type", "include", "behavior", "reads", "admit", "lemma", "assumes",
                    "return",
                    "Set", "Tuple", "Relation", "Function", "DSet", "DTuple", "DRelation");

    /** Casa {@code [acsl-import] ficheiro:linha: User Error: [Syntax error] <token>.} no output do Frama-C. */
    private static final Pattern ACSL_IMPORT_SYNTAX_ERROR_TOKEN =
            Pattern.compile("\\[acsl-import\\][^\\n]*\\[Syntax error\\]\\s*([A-Za-z_]\\w*)\\s*\\.");

    private static String extractAcslImportSyntaxErrorToken(String framaCOutput) {
        if (framaCOutput == null) {
            return null;
        }
        Matcher m = ACSL_IMPORT_SYNTAX_ERROR_TOKEN.matcher(framaCOutput);
        return m.find() ? m.group(1) : null;
    }

    /**
     * Renomeia (fronteira de palavra, sufixo {@code _b}) todas as ocorrências de {@code badToken}
     * nos {@code .acsl} importados e no {@code ghost_operations.ci} — identificador B (variável,
     * parâmetro, …) que colide com uma palavra reservada do ACSL (ex.: {@code set}).
     */
    private static void renameReservedWordCollision(List<Path> acslImportFiles, Path ghostCi, String badToken)
            throws IOException {
        Pattern wordPattern =
                Pattern.compile("(?<![A-Za-z0-9_])" + Pattern.quote(badToken) + "(?![A-Za-z0-9_])");
        String replacement = badToken + "_b";
        List<Path> targets = new ArrayList<>(acslImportFiles);
        if (ghostCi != null && Files.isRegularFile(ghostCi)) {
            targets.add(ghostCi);
        }
        for (Path p : targets) {
            if (p == null || !Files.isRegularFile(p)) {
                continue;
            }
            String text = Files.readString(p, StandardCharsets.UTF_8);
            String renamed = wordPattern.matcher(text).replaceAll(Matcher.quoteReplacement(replacement));
            if (!renamed.equals(text)) {
                Files.writeString(p, renamed, StandardCharsets.UTF_8);
            }
        }
    }

    /**
     * Igual a {@link #renameReservedWordCollision}, mas restrito ao texto dentro de blocos {@code
     * /*@ ... *&#47;} de {@code mergedCode} — nunca ao C "puro" fora deles. Necessário porque
     * {@code badToken} pode coincidir com um tipo C legítimo já usado, sem relação com a colisão,
     * nas partes não-ACSL do próprio {@code mergedCode} (ex.: {@code uint16_t} do {@code stdint.h}
     * colidindo com um conjunto B do mesmo nome): um rename cego no ficheiro inteiro reescreveria
     * também essas declarações C reais, quebrando a compilação. Ver {@link
     * #renameReservedWordCollision} para o motivo de existir esta 2ª passada.
     */
    private static void renameReservedWordCollisionInAcslCommentsOnly(Path mergedCode, String badToken)
            throws IOException {
        if (mergedCode == null || !Files.isRegularFile(mergedCode)) {
            return;
        }
        Pattern wordPattern =
                Pattern.compile("(?<![A-Za-z0-9_])" + Pattern.quote(badToken) + "(?![A-Za-z0-9_])");
        String replacement = badToken + "_b";
        String text = Files.readString(mergedCode, StandardCharsets.UTF_8);
        List<AcsCommentSpan> spans = AcslCommentSpanScanner.findAllAcsCommentSpans(text);
        if (spans.isEmpty()) {
            return;
        }
        StringBuilder rebuilt = new StringBuilder(text.length());
        int last = 0;
        boolean changed = false;
        for (AcsCommentSpan span : spans) {
            rebuilt.append(text, last, span.start);
            String renamedSpan =
                    wordPattern.matcher(span.text).replaceAll(Matcher.quoteReplacement(replacement));
            if (!renamedSpan.equals(span.text)) {
                changed = true;
            }
            rebuilt.append(renamedSpan);
            last = span.end;
        }
        rebuilt.append(text, last, text.length());
        if (changed) {
            Files.writeString(mergedCode, rebuilt.toString(), StandardCharsets.UTF_8);
        }
    }

    /**
     * Ordem de {@code -acsl-import} que {@link #runFramaC} usa, exposta para chamadores que
     * verificam {@code .acsl} gerados por outra ferramenta a partir da mesma entrada BXML (ex.: o
     * módulo {@code comparator}), para que os dois lados sejam importados na MESMA ordem.
     */
    public static List<Path> orderAcslFilesForImport(
            List<Path> cFiles,
            Path acslDir,
            BxmlSeesGraph seesGraph,
            BxmlImportsGraph importsGraph,
            List<Path> topLevelAcslFiles,
            List<Path> allAcslFiles)
            throws IOException {
        return resolveAcslImportForAllCFiles(
                cFiles, acslDir, seesGraph, importsGraph, topLevelAcslFiles, allAcslFiles);
    }

    /**
     * {@code .acsl} para {@code -acsl-import} numa única invocação Frama-C: raízes SEES quando
     * existem; senão união (ordem estável) dos ficheiros resolvidos por cada {@code .c}.
     */
    private static List<Path> resolveAcslImportForAllCFiles(
            List<Path> cFiles,
            Path acslDir,
            BxmlSeesGraph seesGraph,
            BxmlImportsGraph importsGraph,
            List<Path> topLevelAcslFiles,
            List<Path> allAcslFiles)
            throws IOException {
        if (topLevelAcslFiles != null && !topLevelAcslFiles.isEmpty()) {
            LinkedHashSet<Path> ordered = new LinkedHashSet<>();
            for (Path rootAcsl : topLevelAcslFiles) {
                if (rootAcsl == null || !Files.isRegularFile(rootAcsl)) {
                    continue;
                }
                String fileName = rootAcsl.getFileName().toString();
                if (!fileName.endsWith(".acsl")) {
                    ordered.add(rootAcsl);
                    continue;
                }
                String rootName = fileName.substring(0, fileName.length() - ".acsl".length());
                for (String dep :
                        com.example.bxml.BxmlSetsTranslator.transitiveDependencyMachineNames(
                                rootName, seesGraph, importsGraph)) {
                    Path depAcsl = acslDir.resolve(dep + ".acsl");
                    if (Files.isRegularFile(depAcsl)) {
                        ordered.add(depAcsl);
                    }
                }
                ordered.add(rootAcsl);
            }
            if (!ordered.isEmpty()) {
                return List.copyOf(ordered);
            }
        }
        LinkedHashSet<Path> ordered = new LinkedHashSet<>();
        for (Path cFile : cFiles) {
            ordered.addAll(
                    resolveAcslImportForCFile(
                            cFile,
                            acslDir,
                            seesGraph,
                            importsGraph,
                            topLevelAcslFiles,
                            allAcslFiles));
        }
        return List.copyOf(ordered);
    }

    /**
     * {@code .acsl} para {@code -acsl-import}: o da máquina do {@code .c}, se existir; senão raízes
     * SEES/IMPORTS ({@code topLevelAcslFiles}).
     */
    private static List<Path> resolveAcslImportForCFile(
            Path cFile,
            Path acslDir,
            BxmlSeesGraph seesGraph,
            BxmlImportsGraph importsGraph,
            List<Path> topLevelAcslFiles,
            List<Path> allAcslFiles)
            throws IOException {
        String machine = abstractMachineNameFromCFile(cFile, acslDir);
        Path own = acslDir.resolve(machine + ".acsl");
        if (Files.isRegularFile(own)) {
            if (isDependencyOnlyMachine(machine, seesGraph, importsGraph)) {
                Optional<Path> libSidecar =
                        AcslGenerator.writeLibIncludesSidecarForSeenMachine(machine, acslDir);
                if (libSidecar.isPresent()) {
                    return List.of(libSidecar.get(), own);
                }
            }
            return List.of(own);
        }
        if (topLevelAcslFiles != null && !topLevelAcslFiles.isEmpty()) {
            return topLevelAcslFiles;
        }
        return allAcslFiles == null ? List.of() : allAcslFiles;
    }

    private static boolean isDependencyOnlyMachine(
            String machine, BxmlSeesGraph seesGraph, BxmlImportsGraph importsGraph) {
        return (seesGraph != null && seesGraph.isReferencedBySees(machine))
                || (importsGraph != null && importsGraph.isReferencedByImports(machine));
    }

    /**
     * Cadeia ordenada de pós-processamento de {@code merged_code.c}, entre o {@code -acsl-import}
     * do Frama-C e a invocação do {@code -wp}. Substitui 16 statements sequenciais soltos por uma
     * lista nomeada e explícita (ver {@link MergedCodePostProcessingStage}/{@link
     * MergedCodeContext}) — reorganização pura: a MESMA sequência de métodos, na MESMA ordem, com
     * os MESMOS argumentos, apenas iterada em vez de escrita statement a statement.
     *
     * <ol>
     *   <li>Troca marcadores \exists/\forall não-escalares (ver AnySubMarkerSpec) pelo ensures da
     *       função ghost gêmea correspondente, lido diretamente de ghost_operations.ci — ANTES da
     *       remoção do prefixo dummy_ (item 4), para que a MESMA limpeza global (dummy_ -> real,
     *       incl. DRelation&lt;A,B&gt; -> Relation&lt;A,B&gt;) trate esta cópia recém-inserida no
     *       mesmo passo, sem duplicar aqui a tradução.
     *   <li>Remove saída não-C inicial do próprio -acsl-import.
     *   <li>-&gt; 9. Limpeza/transformação de construções ghost (ver {@link GhostMergedCodeCleanup}
     *       para o porquê de viverem numa classe dedicada).
     *   <li>Anexa lemas da biblioteca ACSL permitidos ao fim do ficheiro.
     *   <li>Fase A do plano de padronização de ordem de axiomáticas: reorganiza o conteúdo ACSL
     *       seguro de mover em 3 regiões contíguas (TIPO, ASSINATURA+MISTO, AXIOMA), substituindo
     *       por classificação de CONTEÚDO a heurística de NOME que os passes antigos usavam. Blocos
     *       ligados a memória (NOME{L}= ou "reads GLOBAL;") e tudo que os referencia
     *       transitivamente ficam de fora, exatamente onde já estão (ver
     *       AxiomaticTierSorter#computeTransitivelyAnchoredExclusions). Fase B do plano: os passes
     *       antigos que este passe único substitui — MergedCodeStructuralPlacement#
     *       moveNewTypesAxiomaticBlockAfterPreamble/#moveTupleCodomainAxiomaticBlocksAfterNewTypes,
     *       LibAxiomaticBlockReorderer#reorderLibAxiomaticBlocksPerAcslLibIncludesOrder (8
     *       sub-passes) e LemmaLibraryFilter#ensureSequenceListToFunctionDeclBeforeFirstUse — foram
     *       retirados daqui após validação (suite completa de 17 exemplos sem regressão, ver
     *       plans/execute-o-projeto-cv-sets-squishy-patterson.md). MemoryDependentBlockReorderer
     *       (item 16) mantém-se: ortogonal, trata blocos {L}= entre si e face aos seus globais C,
     *       fora do âmbito deste sort.
     *   <li>-&gt; 15. Monomorphização/renomeação/normalização de blocos {@code axiomatic}
     *       genéricos para tipos concretos da especificação.
     *   <li>Última etapa: várias transformações acima (ex. item 9,
     *       placeGhostOperationSpecsAboveFunctions) fazem a SUA PRÓPRIA remoção do prefixo
     *       "dummy_" ao inserir texto lido diretamente de ghost_operations.ci — mas nenhuma
     *       reintroduz uma palavra reservada já curada por {@link #renameReservedWordCollision}: a
     *       reaplicação dessa cura (self-healing de colisão com palavra reservada) acontece em
     *       {@link #runFramaC}, DEPOIS desta cadeia, não como uma etapa dela.
     * </ol>
     */
    private static final List<MergedCodePostProcessingStage> MERGED_CODE_POST_PROCESSING_STAGES =
            List.of(
                    ctx ->
                            GhostMergedCodeCleanup.spliceAnySubMarkerSpecsFromGhostCi(
                                    ctx.mergedC(), ctx.ghostCi(), ctx.ghostNames()),
                    ctx -> MergedCodeStructuralPlacement.stripLeadingFramaCNonCOutput(ctx.mergedC()),
                    ctx -> GhostMergedCodeCleanup.removeGhostPatternAxiomaticBlocks(ctx.mergedC()),
                    ctx -> GhostMergedCodeCleanup.stripDummyPrefixFromMergedCode(ctx.mergedC(), ctx.ghostNames()),
                    ctx ->
                            GhostMergedCodeCleanup.insertGhostVariableDeclarationsFromGhostCi(
                                    ctx.mergedC(), ctx.ghostCi()),
                    ctx -> GhostMergedCodeCleanup.replaceAssertGhostWithGhostKeyword(ctx.mergedC()),
                    ctx -> GhostMergedCodeCleanup.replaceEnsuresGhostVarWithAssignsInMerged(ctx.mergedC()),
                    ctx -> GhostMergedCodeCleanup.addParenthesesToVoidGhostCalls(ctx.mergedC()),
                    ctx ->
                            GhostMergedCodeCleanup.placeGhostOperationSpecsAboveFunctions(
                                    ctx.mergedC(), ctx.ghostCi(), ctx.ghostNames()),
                    ctx -> GhostMergedCodeCleanup.liftPureGhostEnsuresToOperationContracts(ctx.mergedC()),
                    ctx ->
                            LemmaLibraryFilter.appendLemmasAcslLibToMergedEnd(
                                    ctx.mergedC(), ctx.allowedLibSymbolsForLemmas()),
                    ctx -> AxiomaticTierSorter.sortIntoThreeTiers(ctx.mergedC()),
                    ctx ->
                            SpecificationAxiomaticInstantiator.monomorphizeGenericAcslBlocks(
                                    ctx.mergedC(), ctx.specificationUsedTypes()),
                    ctx ->
                            SpecificationAxiomaticInstantiator.renameParameterizedTypesToConcrete(
                                    ctx.mergedC(), ctx.specificationUsedTypes()),
                    ctx ->
                            SpecificationAxiomaticInstantiator.normalizeLegacyMachineTypeIdentifiers(
                                    ctx.mergedC()),
                    ctx ->
                            MemoryDependentBlockReorderer.moveMemoryDependentVariableBlocksAfterTheirGlobals(
                                    ctx.mergedC()));

    private static void runMergedCodePostProcessingStages(MergedCodeContext ctx) throws IOException {
        for (MergedCodePostProcessingStage stage : MERGED_CODE_POST_PROCESSING_STAGES) {
            stage.apply(ctx);
        }
    }

    static int runFramaC(
            List<Path> topLevelAcslFiles,
            List<Path> allAcslFiles,
            Path acslDir,
            BxmlSeesGraph seesGraph,
            BxmlImportsGraph importsGraph,
            List<Path> cFiles,
            Path cDir,
            List<String> specificationUsedTypes,
            WpOptions wpOptions,
            String projectName)
            throws IOException, InterruptedException {
        if (cFiles.isEmpty()) return 0;
        // Resolve a ORDEM de .acsl a partir do grafo SEES/IMPORTS do BXML — a ÚNICA parte deste
        // método que depende desse grafo. Os 3 passos finais (acsl-import → pós-processamento de
        // merged_code.c → WP) vivem em #verify, que não sabe nada de BXML/SEES/IMPORTS e aceita a
        // lista de ficheiros já na ordem certa — entry point reutilizável fora do pipeline B2ACSL
        // completo (ex.: reexecutar só estes 3 passos depois de editar um .acsl à mão, sem refazer
        // a tradução BXML→ACSL inteira; ou outra ferramenta que já tem os seus próprios .acsl/.c).
        List<Path> acslImportFiles =
                resolveAcslImportForAllCFiles(
                        cFiles,
                        acslDir,
                        seesGraph,
                        importsGraph,
                        topLevelAcslFiles,
                        allAcslFiles);
        Path ghostCi = GhostOperationsCiGenerator.targetPath(cDir);
        return verify(acslImportFiles, ghostCi, cFiles, cDir, specificationUsedTypes, wpOptions, projectName);
    }

    /**
     * Entry point reutilizável para os passos {@code acsl-import} → pós-processamento de {@code
     * merged_code.c} → {@code -wp}, a partir de ficheiros JÁ GERADOS — sem nenhuma dependência do
     * grafo SEES/IMPORTS do BXML (ao contrário de {@link #runFramaC}, que resolve a ORDEM de {@code
     * acslFiles} a partir desse grafo antes de delegar para aqui). Pensado para chamadores externos
     * (outra ferramenta, um teste isolado, uma reexecução manual depois de editar um {@code .acsl}
     * à mão) que já sabem a ordem de dependência correta dos seus próprios ficheiros e só querem os
     * 3 passos finais do pipeline B2ACSL, sem a tradução BXML→ACSL completa.
     *
     * @param acslFiles ficheiros {@code .acsl} para {@code -acsl-import} E para a varredura de
     *     lemas da biblioteca ACSL — NA ORDEM de dependência correta (quem vem primeiro é visto por
     *     quem vem depois; o {@code -acsl-import} do Frama-C partilha um namespace global entre
     *     todos os ficheiros desta lista, tal como entre esta lista e {@code cFiles})
     * @param ghostCi {@code ghost_operations.ci} (contratos ghost, front-end isolado), ou {@code
     *     null}/inexistente se não houver
     * @param cFiles ficheiros {@code .c} (implementações reais), na MESMA ordem topológica de
     *     {@code acslFiles}
     * @param cDir diretório de trabalho — onde {@code merged_code.c} é escrito e onde o {@code -wp}
     *     corre
     * @param specificationUsedTypes tipos genéricos usados na especificação (para a
     *     monomorphização de blocos {@code axiomatic} genéricos em {@code merged_code.c})
     * @param wpOptions opções de {@code -wp} (prover, timeouts por-goal e por-função, etc.)
     * @param projectName nome do projeto, só para os relatórios/diálogos de progresso
     * @return código de saída: {@code 0} sucesso, {@code 4} sem {@code .acsl} para importar, {@code
     *     5} timeout no próprio {@code -acsl-import}, {@code 6} timeout no {@code -wp}, outro valor
     *     = exit code genuíno do {@code -acsl-import}/{@code -wp} que falhou
     */
    public static int verify(
            List<Path> acslFiles,
            Path ghostCi,
            List<Path> cFiles,
            Path cDir,
            List<String> specificationUsedTypes,
            WpOptions wpOptions,
            String projectName)
            throws IOException, InterruptedException {
        return verifyWithReport(
                        acslFiles,
                        ghostCi,
                        cFiles,
                        cDir,
                        specificationUsedTypes,
                        wpOptions,
                        projectName,
                        true)
                .exitCode();
    }

    /** Em que ponto {@link #verifyWithReport} terminou. */
    public enum VerificationStatus {
        COMPLETED,
        NO_C_FILES,
        NO_ACSL_FILES,
        IMPORT_TIMEOUT,
        IMPORT_ERROR,
        WP_TIMEOUT,
        WP_ERROR
    }

    /**
     * Resultado estruturado de {@link #verifyWithReport}: o mesmo {@code exitCode} de {@link
     * #verify}, mais as contagens de goals já interpretadas (total e por função).
     *
     * @param importOutput saída do {@code -acsl-import} quando ele falhou ({@code ""} caso
     *     contrário)
     */
    public record VerificationOutcome(
            int exitCode,
            VerificationStatus status,
            VerificationReportData report,
            long elapsedMs,
            Path mergedCode,
            String importOutput) {}

    /**
     * Resultado de {@link #buildMergedCode}: {@code status} é {@link VerificationStatus#COMPLETED}
     * quando {@code merged_code.c} foi gerado e pós-processado; senão um de {@code NO_C_FILES},
     * {@code NO_ACSL_FILES}, {@code IMPORT_TIMEOUT} ou {@code IMPORT_ERROR}, com o mesmo {@code
     * exitCode} que {@link #verify} devolveria.
     *
     * @param importCommand linha de comando do {@code -acsl-import} ({@code ""} se não chegou a correr)
     * @param importOutput saída do {@code -acsl-import} quando ele falhou ({@code ""} caso contrário)
     */
    public record MergeOutcome(
            int exitCode,
            VerificationStatus status,
            Path mergedCode,
            String importCommand,
            String importOutput) {}

    /**
     * Primeira metade de {@link #verifyWithReport}: {@code -acsl-import} (com a auto-cura de
     * palavras reservadas) + a cadeia de pós-processamento de {@code merged_code.c}, sem correr o
     * WP e sem abrir nenhuma janela — para chamadores (ex.: a GUI) que geram a especificação e só
     * verificam depois. {@link #verifyWithReport} chama este método e mantém o diálogo de erro.
     */
    public static MergeOutcome buildMergedCode(
            List<Path> acslFiles,
            Path ghostCi,
            List<Path> cFiles,
            Path cDir,
            List<String> specificationUsedTypes)
            throws IOException, InterruptedException {
        Path mergedCode = cDir.resolve(MERGED_CODE_FILE_NAME);
        if (cFiles == null || cFiles.isEmpty()) {
            return new MergeOutcome(0, VerificationStatus.NO_C_FILES, mergedCode, "", "");
        }
        if (acslFiles == null || acslFiles.isEmpty()) {
            System.err.println("[B2ACSL] Nenhum .acsl para importar.");
            return new MergeOutcome(4, VerificationStatus.NO_ACSL_FILES, mergedCode, "", "");
        }
        List<Path> acslImportFiles = List.copyOf(acslFiles);

        StringBuilder specScanForLemmas = new StringBuilder();
        for (Path ap : acslImportFiles) {
            if (ap != null && Files.isRegularFile(ap)) {
                specScanForLemmas.append(Files.readString(ap, StandardCharsets.UTF_8)).append('\n');
            }
        }
        String ghostCiText =
                ghostCi != null && Files.isRegularFile(ghostCi)
                        ? Files.readString(ghostCi, StandardCharsets.UTF_8)
                        : "";
        AcslLibraryResolver libraryResolver = new DefaultAcslLibraryResolver();
        Set<String> allowedLibSymbolsForLemmas =
                libraryResolver.allowedLibSymbolsForTransitiveIncludes(
                        specScanForLemmas.toString(), ghostCiText);

        // frama-c -acsl-import="f1,f2,…" [ghost_operations.ci] <c>… -print -no-unicode
        // O ghost_operations.ci vem antes dos .c: declarações do dummy_ghost (ex.: IS_VALID) são
        // processadas primeiro; o -acsl-import do .acsl aceita redeclarações com perfil idêntico.
        List<String> importCmd = new ArrayList<>();
        importCmd.add(FRAMA_C);
        String acslImportList =
                acslImportFiles.stream().map(Path::toString).collect(java.util.stream.Collectors.joining(","));
        importCmd.add("-acsl-import=" + acslImportList);
        if (ghostCi != null && Files.isRegularFile(ghostCi)) {
            importCmd.add(ghostCi.toString());
        }
        // Ordena os .c pela MESMA ordem topológica (dependências antes de quem as usa) do
        // -acsl-import, em vez da ordem dada por cFiles: senão, os globais C de uma máquina
        // "vista"/"importada" (ex.: main_fuel) podem acabar impressos DEPOIS da função de outra
        // máquina que a usa (ex.: entry_point), e nenhum reordenamento de comentários ACSL
        // (MemoryDependentBlockReorderer.moveMemoryDependentVariableBlocksAfterTheirGlobals) resolve isso — a própria função C
        // já está na ordem errada.
        for (Path cFile : orderCFilesByAcslImportOrder(cFiles, acslImportFiles, cDir)) {
            importCmd.add(cFile.toString());
        }
        importCmd.add("-print");
        importCmd.add("-no-unicode");
        System.out.println("[B2ACSL] Frama-C acsl-import: " + String.join(" ", importCmd));

        // Alguns identificadores B (ex.: uma variável abstrata chamada "set") coincidem com
        // palavras reservadas do ACSL — o -acsl-import falha com "[Syntax error] <token>.". Em vez
        // de manter uma lista estática (sempre incompleta) de palavras reservadas, deteta-se o
        // token exato reportado pelo próprio Frama-C, renomeia-se (sufixo "_b") em todos os .acsl
        // importados e no ghost_operations.ci, e tenta-se de novo — self-healing, sem risco de
        // adivinhar mal a lista. Só NÃO se tenta curar se o token colidir for uma das palavras
        // estruturais que o próprio B2ACSL usa (requires/ensures/logic/…): renomeá-las corromperia
        // o formato intermédio que o -acsl-import espera.
        int importExitCode = -1;
        // Tokens curados nesta ronda (ex.: "set"): ghost_operations.ci normalmente só tem a forma
        // "dummy_set" (não colide), mas stripDummyPrefixFromMergedCode remove o prefixo "dummy_"
        // DEPOIS do -acsl-import já ter passado, reintroduzindo a mesma palavra reservada de forma
        // crua em merged_code.c — o -wp (invocação Frama-C separada) volta a rejeitá-la, só que com
        // uma mensagem que já não nomeia o token ("unexpected token ','"). Por isso lembra-se aqui
        // cada token curado para reaplicar a mesma renomeação já feita nos .acsl, depois do strip.
        Set<String> healedReservedWords = new LinkedHashSet<>();
        String importOutput = "";
        for (int attempt = 0; attempt < 5; attempt++) {
            ProcessBuilder importPb = new ProcessBuilder(importCmd);
            importPb.directory(cDir.toFile());
            importPb.redirectOutput(mergedCode.toFile());
            importPb.redirectError(ProcessBuilder.Redirect.INHERIT);

            Process pImport = importPb.start();
            boolean importOk = pImport.waitFor(120, TimeUnit.SECONDS);
            if (!importOk) {
                pImport.destroyForcibly();
                return new MergeOutcome(
                        5, VerificationStatus.IMPORT_TIMEOUT, mergedCode, String.join(" ", importCmd), "");
            }
            importExitCode = pImport.exitValue();
            if (importExitCode == 0) {
                break;
            }
            importOutput =
                    Files.isRegularFile(mergedCode)
                            ? Files.readString(mergedCode, StandardCharsets.UTF_8)
                            : "";
            String badToken = extractAcslImportSyntaxErrorToken(importOutput);
            if (badToken == null || PROTECTED_ACSL_STRUCTURAL_WORDS.contains(badToken)) {
                return new MergeOutcome(
                        importExitCode, VerificationStatus.IMPORT_ERROR, mergedCode,
                        String.join(" ", importCmd), importOutput);
            }
            System.out.println(
                    "[B2ACSL] '"
                            + badToken
                            + "' colide com palavra reservada do ACSL; renomeando para '"
                            + badToken
                            + "_b' em todos os .acsl importados e tentando novamente...");
            renameReservedWordCollision(acslImportFiles, ghostCi, badToken);
            healedReservedWords.add(badToken);
        }
        if (importExitCode != 0) {
            return new MergeOutcome(
                    importExitCode, VerificationStatus.IMPORT_ERROR, mergedCode,
                    String.join(" ", importCmd), importOutput);
        }

        // Cadeia ordenada de pós-processamento de merged_code.c — ver
        // MERGED_CODE_POST_PROCESSING_STAGES para a lista nomeada e comentada de cada etapa.
        GhostNameResolver ghostNames =
                GhostNameResolver.from(
                        ghostCi != null && Files.isRegularFile(ghostCi)
                                ? Files.readString(ghostCi, StandardCharsets.UTF_8)
                                : null,
                        Files.readString(mergedCode, StandardCharsets.UTF_8));
        runMergedCodePostProcessingStages(
                new MergedCodeContext(
                        mergedCode, ghostCi, specificationUsedTypes, allowedLibSymbolsForLemmas, ghostNames));
        // Última etapa: várias transformações da cadeia acima (ex.
        // placeGhostOperationSpecsAboveFunctions) fazem a SUA PRÓPRIA remoção do prefixo "dummy_"
        // ao inserir texto lido diretamente de ghost_operations.ci, reintroduzindo tarde uma
        // palavra reservada do ACSL (ex. "dummy_set" → "set") já curada mais cedo no .acsl fonte.
        // Reaplica-se aqui, no fim, para cobrir qualquer reintrodução independentemente de qual
        // passo a causou.
        for (String healed : healedReservedWords) {
            renameReservedWordCollisionInAcslCommentsOnly(mergedCode, healed);
        }
        return new MergeOutcome(0, VerificationStatus.COMPLETED, mergedCode, String.join(" ", importCmd), "");
    }

    /**
     * Igual a {@link #verify}, mas devolve o relatório estruturado em vez de só o código de saída.
     *
     * @param showReportDialog {@code false} não mostra o relatório final (janela ou, sem display,
     *     resumo + log WP completo reimpresso no console) — para chamadores que consomem o {@link
     *     VerificationOutcome} diretamente
     */
    public static VerificationOutcome verifyWithReport(
            List<Path> acslFiles,
            Path ghostCi,
            List<Path> cFiles,
            Path cDir,
            List<String> specificationUsedTypes,
            WpOptions wpOptions,
            String projectName,
            boolean showReportDialog)
            throws IOException, InterruptedException {
        VerificationReportData reportData = new VerificationReportData();
        long wpStartNanos = System.nanoTime();
        MergeOutcome merge = buildMergedCode(acslFiles, ghostCi, cFiles, cDir, specificationUsedTypes);
        Path mergedCode = merge.mergedCode();
        if (merge.status() == VerificationStatus.IMPORT_ERROR) {
            PreVerificationErrorDialog.show(
                    projectName, "Frama-C -acsl-import", merge.importCommand(), merge.importOutput());
        }
        if (merge.status() != VerificationStatus.COMPLETED) {
            return outcome(
                    merge.exitCode(), merge.status(), reportData, wpStartNanos, mergedCode,
                    merge.importOutput());
        }
        List<Path> acslImportFiles = List.copyOf(acslFiles);

        String cSourcesLabel =
                cFiles.stream().map(p -> p.getFileName().toString()).reduce((a, b) -> a + ", " + b).orElse("");



        List<String> operationFunctionNames =
                wpOptions.verifyPerOperation()
                        ? resolveOperationFunctionNamesForWp(acslImportFiles)
                        : List.of();
        if (wpOptions.verifyPerOperation() && !operationFunctionNames.isEmpty()) {
            System.out.println(
                    "[B2ACSL] Per-operation WP enabled; functions: " + operationFunctionNames);
        }

        List<String> wpFunctionsToRun;
        if (operationFunctionNames.isEmpty()) {
            // List.of(null) throws NPE by contract; a single whole-file WP run is requested
            // with a null function name (buildWpCommand omits -wp-fct in that case).
            wpFunctionsToRun = new ArrayList<>();
            wpFunctionsToRun.add(null);
        } else {
            wpFunctionsToRun = operationFunctionNames;
        }
        List<String> wpSourceNames = new ArrayList<>();
        for (String functionName : wpFunctionsToRun) {
            wpSourceNames.add(wpSourceName(mergedCode, functionName, cSourcesLabel));
        }
        VerificationProgressDialog progress = VerificationProgressDialog.show(projectName, wpSourceNames);

        int failingExitCode = 0;
        for (String functionName : wpFunctionsToRun) {
            List<String> wpCmd =
                    buildWpCommand(mergedCode, wpOptions, functionName, cSourcesLabel);
            ProcessBuilder wpPb = new ProcessBuilder(wpCmd);
            wpPb.directory(cDir.toFile());
            wpPb.redirectErrorStream(true);

            String sourceName = wpSourceName(mergedCode, functionName, cSourcesLabel);
            progress.markRunning(sourceName);
            progress.appendLogHeader(sourceName);

            ProcessResult wpResult =
                    runProcessWithCapturedOutput(
                            wpPb,
                            wpOptions.functionTimeoutSeconds(),
                            TimeUnit.SECONDS,
                            line -> {
                                progress.appendLogLine(line);
                                Matcher scheduled = WP_GOALS_SCHEDULED_LINE.matcher(line);
                                if (scheduled.matches()) {
                                    progress.markGoalsScheduled(
                                            sourceName, Integer.parseInt(scheduled.group(1)));
                                }
                            });
            reportData.absorbOutput(wpResult.output(), sourceName);
            if (!wpResult.completed()) {
                reportData.addTimeout(
                        "Timeout while executing WP"
                                + (functionName == null ? "" : " for function " + functionName)
                                + " (" + wpOptions.functionTimeoutSeconds() + "s limit).");
                progress.markCompleted(
                        sourceName,
                        VerificationProgressDialog.Status.TIMEOUT,
                        0,
                        0,
                        "timed out (" + wpOptions.functionTimeoutSeconds() + "s)");
                progress.finish(false);
                showVerificationReport(
                        projectName, mergedCode.getFileName().toString(), wpStartNanos, reportData, progress,
                        showReportDialog);
                return outcome(6, VerificationStatus.WP_TIMEOUT, reportData, wpStartNanos, mergedCode, "");
            }
            if (wpResult.exitCode() != 0) {
                reportData.addFailure(
                        "WP returned exit code "
                                + wpResult.exitCode()
                                + (functionName == null ? "" : " for function " + functionName)
                                + ".");
                if (failingExitCode == 0) {
                    failingExitCode = wpResult.exitCode();
                }
                progress.markCompleted(
                        sourceName,
                        VerificationProgressDialog.Status.FAILED,
                        0,
                        0,
                        "WP exit code " + wpResult.exitCode());
            } else {
                markCompletedFromSummary(progress, reportData, sourceName);
            }
        }
        if (failingExitCode != 0) {
            progress.finish(false);
            showVerificationReport(
                    projectName, mergedCode.getFileName().toString(), wpStartNanos, reportData, progress,
                    showReportDialog);
            return outcome(
                    failingExitCode, VerificationStatus.WP_ERROR, reportData, wpStartNanos, mergedCode, "");
        }
        progress.finish(true);
        showVerificationReport(
                projectName, mergedCode.getFileName().toString(), wpStartNanos, reportData, progress,
                showReportDialog);
        return outcome(0, VerificationStatus.COMPLETED, reportData, wpStartNanos, mergedCode, "");
    }

    private static VerificationOutcome outcome(
            int exitCode,
            VerificationStatus status,
            VerificationReportData reportData,
            long startNanos,
            Path mergedCode,
            String importOutput) {
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
        return new VerificationOutcome(exitCode, status, reportData, elapsedMs, mergedCode, importOutput);
    }

    private static String wpSourceName(Path mergedCode, String functionName, String cSourcesLabel) {
        return functionName == null
                ? mergedCode.getFileName().toString() + " (" + cSourcesLabel + ")"
                : functionName + " (" + mergedCode.getFileName().toString() + ")";
    }

    /**
     * Classifica o resultado de uma função/operação já absorvida em {@code reportData} (WP
     * terminou com exit code 0) e atualiza a janela de progresso de acordo com as contagens de
     * goals provados/total daquela fonte especificamente.
     */
    private static void markCompletedFromSummary(
            VerificationProgressDialog progress, VerificationReportData reportData, String sourceName) {
        VerificationReportData.FunctionSummary summary =
                reportData.functionSummaries().stream()
                        .filter(s -> s.functionName().equals(sourceName))
                        .findFirst()
                        .orElse(null);
        if (summary == null || summary.totalGoals() == 0) {
            progress.markCompleted(sourceName, VerificationProgressDialog.Status.PROVED, 0, 0, "no goals");
            return;
        }
        int proved = summary.provedGoals();
        int total = summary.totalGoals();
        VerificationProgressDialog.Status status;
        if (proved >= total) {
            status = VerificationProgressDialog.Status.PROVED;
        } else if (summary.timeouts() > 0 && summary.failures() == 0) {
            status = VerificationProgressDialog.Status.TIMEOUT;
        } else if (proved > 0) {
            status = VerificationProgressDialog.Status.PARTIAL;
        } else {
            status = VerificationProgressDialog.Status.FAILED;
        }
        progress.markCompleted(sourceName, status, proved, total, null);
    }

    public static List<String> buildWpCommand(
            Path mergedCode, WpOptions wpOptions, String functionName, String cSourcesLabel) throws IOException {
        List<String> wpCmd = new ArrayList<>();
        wpCmd.add(FRAMA_C);
        if (wpOptions.loopSimplification()) {
            int ulevel = LoopUnrollLevelEstimator.computeUlevel(mergedCode);
            System.out.println(
                    "[B2ACSL] Loop simplification: -ulevel "
                            + ulevel
                            + " (max loop size + 1 in "
                            + mergedCode.getFileName()
                            + ")");
            wpCmd.add("-ulevel");
            wpCmd.add(Integer.toString(ulevel));
            wpCmd.add(mergedCode.getFileName().toString());
            wpCmd.add("-then");
        }
        wpCmd.add("-wp");
        wpCmd.add(mergedCode.getFileName().toString());
        if (functionName != null && !functionName.isBlank()) {
            wpCmd.add("-wp-fct");
            wpCmd.add(functionName);
        }
        wpCmd.add("-wp-prover");
        wpCmd.add(wpOptions.proversArgument());
        if (wpOptions.smokeTests()) {
            wpCmd.add("-wp-smoke-tests");
        }
        if (wpOptions.counterExamples()) {
            wpCmd.add("-wp-counter-examples");
        }
        wpCmd.add("-wp-rte");
        if (wpOptions.splitGoals()) {
            wpCmd.add("-wp-split");
        }
        wpCmd.add("-wp-timeout");
        wpCmd.add(Integer.toString(wpOptions.timeoutSeconds()));
        wpCmd.add(wpOptions.outputFlag());
        System.out.println(
                "[B2ACSL] Frama-C WP"
                        + (functionName == null ? "" : " (" + functionName + ")")
                        + ": "
                        + String.join(" ", wpCmd)
                        + " // sources: "
                        + cSourcesLabel);
        return wpCmd;
    }

    public static List<String> resolveOperationFunctionNamesForWp(List<Path> acslImportFiles)
            throws IOException {
        if (acslImportFiles == null || acslImportFiles.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> orderedFunctions = new LinkedHashSet<>();
        for (Path acslFile : acslImportFiles) {
            if (acslFile == null || !Files.isRegularFile(acslFile)) {
                continue;
            }
            String acslText = Files.readString(acslFile, StandardCharsets.UTF_8);
            Matcher fnMatcher = ACSL_OPERATION_CONTRACT_FUNCTION.matcher(acslText);
            while (fnMatcher.find()) {
                String functionName = fnMatcher.group(1);
                if (functionName == null || functionName.isBlank()) {
                    continue;
                }
                orderedFunctions.add(functionName);
            }
        }
        return List.copyOf(orderedFunctions);
    }

    private record ProcessResult(boolean completed, int exitCode, String output) {}

    private static ProcessResult runProcessWithCapturedOutput(
            ProcessBuilder processBuilder, long timeout, TimeUnit timeoutUnit, Consumer<String> lineConsumer)
            throws IOException, InterruptedException {
        Process process = processBuilder.start();
        StringBuilder output = new StringBuilder();

        Thread reader =
                new Thread(
                        () -> {
                            try (BufferedReader br =
                                    new BufferedReader(
                                            new InputStreamReader(
                                                    process.getInputStream(), StandardCharsets.UTF_8))) {
                                String line;
                                while ((line = br.readLine()) != null) {
                                    output.append(line).append('\n');
                                    System.out.println(line);
                                    if (lineConsumer != null) {
                                        lineConsumer.accept(line);
                                    }
                                }
                            } catch (IOException e) {
                                output.append("[B2ACSL] Falha ao ler saida do processo: ")
                                        .append(e.getMessage())
                                        .append('\n');
                            }
                        },
                        "b2acsl-process-output-reader");
        reader.setDaemon(true);
        reader.start();

        boolean completed = process.waitFor(timeout, timeoutUnit);
        if (!completed) {
            process.destroyForcibly();
        }

        reader.join(2000);
        int exitCode = completed ? process.exitValue() : -1;
        return new ProcessResult(completed, exitCode, output.toString());
    }

    private static void showVerificationReport(
            String projectName,
            String analyzedFileName,
            long startNanos,
            VerificationReportData reportData,
            VerificationProgressDialog progress,
            boolean showReportDialog) {
        progress.close();
        if (!showReportDialog) {
            return;
        }
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
        FormalVerificationReportDialog.show(projectName, analyzedFileName, elapsedMs, reportData);
    }
}
