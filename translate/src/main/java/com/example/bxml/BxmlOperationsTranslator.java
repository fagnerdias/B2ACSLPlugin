package com.example.bxml;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Traduz {@code <Operations>} (lista de {@code <Operation name="...">}) para especificações ACSL.
 * As operações referenciam funções da {@code ACSL_Lib} via {@link BxmlExpressionToAcsl}.
 *
 * <p>Uma {@code Operation} contém opcionalmente {@code Input_Parameters}, {@code Output_Parameters}
 * (cada saída vira {@code assigns *nome}, {@code requires \valid(nome)} e o correspondente {@code ensures} usa {@code *nome} à esquerda de {@code ==}),
 * {@code Precondition} (predicado) e obrigatoriamente {@code Body} (substituição).
 *
 * @see <a href="https://www.atelierb.eu/wp-content/uploads/2023/10/bxml-1.0.html">BXML 1.0 — Operation</a>
 */
public final class BxmlOperationsTranslator {

    private BxmlOperationsTranslator() {}

    /**
     * Lista esboços de contratos por operação (nome B → nome função {@code Machine__op}).
     *
     * @param invariantPredicateNames nomes ACSL dos predicados de {@code <Invariant>} (ex.: {@code M_invariant}),
     *        repetidos em cada operação como {@code requires} e {@code ensures}
     */
    public static List<OperationAcsl> translateOperations(
            Element machineEl,
            BxmlTranslateContext ctx,
            List<String> invariantPredicateNames) {
        return translateOperations(
                machineEl, ctx, invariantPredicateNames, null, null, null, null, null);
    }

    /**
     * @param abstractVariableNames se não nulo, operações que atribuem a estas variáveis recebem
     *        {@code at return: assert ghost__<op>(p1, …);} no contrato (parâmetros de entrada) e, nesse caso,
     *        removem-se os {@code ensures} vindos do {@code Body} — mantêm-se só os que repetem o
     *        invariante (nomes em {@code invariantPredicateNames}).
     */
    public static List<OperationAcsl> translateOperations(
            Element machineEl,
            BxmlTranslateContext ctx,
            List<String> invariantPredicateNames,
            Set<String> abstractVariableNames) {
        return translateOperations(
                machineEl, ctx, invariantPredicateNames, abstractVariableNames, null, null, null, null);
    }

    /**
     * @param libScanGhostOperationBodies se não nulo, acrescenta os {@code ensures} do {@code Body}
     *        das operações ghost (antes de os retirar do contrato) para deteção de includes da
     *        ACSL_Lib ({@link com.example.AcslLibIncludes}).
     */
    public static List<OperationAcsl> translateOperations(
            Element machineEl,
            BxmlTranslateContext ctx,
            List<String> invariantPredicateNames,
            Set<String> abstractVariableNames,
            StringBuilder libScanGhostOperationBodies) {
        return translateOperations(
                machineEl,
                ctx,
                invariantPredicateNames,
                abstractVariableNames,
                libScanGhostOperationBodies,
                null,
                null,
                null);
    }

    /**
     * @param rootAbstractMachineName nome da máquina abstrata raiz do {@code .acsl} (ex. {@code SetTest})
     * @param mergedRefinementChain máquinas fundidas na ordem do pipeline (refinamentos + implementações)
     * @param gluing substituições de invariantes
     */
    public static List<OperationAcsl> translateOperations(
            Element machineEl,
            BxmlTranslateContext ctx,
            List<String> invariantPredicateNames,
            Set<String> abstractVariableNames,
            StringBuilder libScanGhostOperationBodies,
            String rootAbstractMachineName,
            List<Element> mergedRefinementChain,
            Map<String, String> gluing) {
        boolean useGhost =
                mergedRefinementChain == null
                        || mergedRefinementChain.isEmpty()
                        || BxmlMachineVariables.needsGhostAbstraction(
                                machineEl, mergedRefinementChain);
        return translateOperations(
                machineEl,
                ctx,
                invariantPredicateNames,
                abstractVariableNames,
                libScanGhostOperationBodies,
                rootAbstractMachineName,
                mergedRefinementChain,
                gluing,
                useGhost,
                null);
    }

    public static List<OperationAcsl> translateOperations(
            Element machineEl,
            BxmlTranslateContext ctx,
            List<String> invariantPredicateNames,
            Set<String> abstractVariableNames,
            StringBuilder libScanGhostOperationBodies,
            String rootAbstractMachineName,
            List<Element> mergedRefinementChain,
            Map<String, String> gluing,
            boolean useGhostAbstraction) {
        return translateOperations(
                machineEl,
                ctx,
                invariantPredicateNames,
                abstractVariableNames,
                libScanGhostOperationBodies,
                rootAbstractMachineName,
                mergedRefinementChain,
                gluing,
                useGhostAbstraction,
                null);
    }

    /**
     * @param useGhostAbstraction {@code false} quando a implementação usa as mesmas variáveis C
     *        ({@link BxmlMachineVariables#usesDirectImplementationVariables}): contratos com
     *        {@code ensures} do corpo e sem {@code assert ghost__…}
     * @param importedOpAssigns mapa de nome-local-de-operação → targets {@code assigns} da máquina
     *        importada; quando não nulo, propaga assigns de {@code Operation_Call} na implementação
     */
    public static List<OperationAcsl> translateOperations(
            Element machineEl,
            BxmlTranslateContext ctx,
            List<String> invariantPredicateNames,
            Set<String> abstractVariableNames,
            StringBuilder libScanGhostOperationBodies,
            String rootAbstractMachineName,
            List<Element> mergedRefinementChain,
            Map<String, String> gluing,
            boolean useGhostAbstraction,
            Map<String, List<String>> importedOpAssigns) {
        return translateOperations(machineEl, ctx, invariantPredicateNames, abstractVariableNames,
                libScanGhostOperationBodies, rootAbstractMachineName, mergedRefinementChain,
                gluing, useGhostAbstraction, importedOpAssigns, List.of());
    }

    /**
     * @param requiresOnlyPredicateNames predicados de invariante de máquinas importadas —
     *        adicionados apenas ao {@code requires}, não ao {@code ensures}.
     */
    public static List<OperationAcsl> translateOperations(
            Element machineEl,
            BxmlTranslateContext ctx,
            List<String> invariantPredicateNames,
            Set<String> abstractVariableNames,
            StringBuilder libScanGhostOperationBodies,
            String rootAbstractMachineName,
            List<Element> mergedRefinementChain,
            Map<String, String> gluing,
            boolean useGhostAbstraction,
            Map<String, List<String>> importedOpAssigns,
            List<String> requiresOnlyPredicateNames) {
        return translateOperations(machineEl, ctx, invariantPredicateNames, abstractVariableNames,
                libScanGhostOperationBodies, rootAbstractMachineName, mergedRefinementChain,
                gluing, useGhostAbstraction, importedOpAssigns, requiresOnlyPredicateNames,
                Map.of());
    }

    public static List<OperationAcsl> translateOperations(
            Element machineEl,
            BxmlTranslateContext ctx,
            List<String> invariantPredicateNames,
            Set<String> abstractVariableNames,
            StringBuilder libScanGhostOperationBodies,
            String rootAbstractMachineName,
            List<Element> mergedRefinementChain,
            Map<String, String> gluing,
            boolean useGhostAbstraction,
            Map<String, List<String>> importedOpAssigns,
            List<String> requiresOnlyPredicateNames,
            Map<String, String> varRhsOverrides) {
        return translateOperations(machineEl, ctx, invariantPredicateNames, abstractVariableNames,
                libScanGhostOperationBodies, rootAbstractMachineName, mergedRefinementChain,
                gluing, useGhostAbstraction, importedOpAssigns, requiresOnlyPredicateNames,
                varRhsOverrides, null);
    }

    /**
     * @param bxmlDirectory diretório das fontes {@code .bxml} — necessário para resolver a fatia
     *        {@code [low .. high]} dos {@code assigns} de conjuntos nomeados (deferred sets como
     *        {@code GOODS}) valorados em máquinas VISTAS (SEES), não na própria implementação — ver
     *        {@link BxmlMachineVariables#listConcreteAssignTargetsForAbstractMutation}.
     */
    public static List<OperationAcsl> translateOperations(
            Element machineEl,
            BxmlTranslateContext ctx,
            List<String> invariantPredicateNames,
            Set<String> abstractVariableNames,
            StringBuilder libScanGhostOperationBodies,
            String rootAbstractMachineName,
            List<Element> mergedRefinementChain,
            Map<String, String> gluing,
            boolean useGhostAbstraction,
            Map<String, List<String>> importedOpAssigns,
            List<String> requiresOnlyPredicateNames,
            Map<String, String> varRhsOverrides,
            Path bxmlDirectory) {
        return translateOperations(machineEl, ctx, invariantPredicateNames, abstractVariableNames,
                libScanGhostOperationBodies, rootAbstractMachineName, mergedRefinementChain,
                gluing, useGhostAbstraction, importedOpAssigns, requiresOnlyPredicateNames,
                varRhsOverrides, bxmlDirectory, List.of());
    }

    /**
     * @param arraySeparationMachineNames nomes de máquinas transitivamente {@code IMPORTS}/{@code
     *        SEES}/{@code USES} desta máquina (tipicamente a união de {@code
     *        listImportedMachineNamesTransitive} + {@code listSeenMachineNamesTransitive} do
     *        chamador) — usados para {@code requires \separated(saída, Array + (low .. high));} de
     *        cada parâmetro de saída (ponteiro C) contra cada variável array-backed alcançável,
     *        própria ou dessas máquinas. Ver {@link
     *        ConcreteAssignTargetResolver#listArraySeparationTargets}.
     */
    public static List<OperationAcsl> translateOperations(
            Element machineEl,
            BxmlTranslateContext ctx,
            List<String> invariantPredicateNames,
            Set<String> abstractVariableNames,
            StringBuilder libScanGhostOperationBodies,
            String rootAbstractMachineName,
            List<Element> mergedRefinementChain,
            Map<String, String> gluing,
            boolean useGhostAbstraction,
            Map<String, List<String>> importedOpAssigns,
            List<String> requiresOnlyPredicateNames,
            Map<String, String> varRhsOverrides,
            Path bxmlDirectory,
            List<String> arraySeparationMachineNames) {
        return translateOperations(machineEl, ctx, invariantPredicateNames, abstractVariableNames,
                libScanGhostOperationBodies, rootAbstractMachineName, mergedRefinementChain,
                gluing, useGhostAbstraction, importedOpAssigns, requiresOnlyPredicateNames,
                varRhsOverrides, bxmlDirectory, arraySeparationMachineNames, Set.of());
    }

    /**
     * @param collapsedVariableNames variáveis abstratas com o mesmo nome na implementação
     *        (array-backed, sem camada ghost — ver {@code BxmlMachineVariables#collapsedIntoImplementationVariableNames});
     *        já excluídas de {@code abstractVariableNames} pelo chamador (não devem disparar
     *        {@code ghostSlug}/{@code dummyGhostEnsureVarNames}), mas uma operação que as atribui
     *        (ex.: açúcar de sobrescrita {@code array(ii) := vv}) ainda precisa de um {@code assigns}
     *        concreto — resolvido aqui pela mesma ligação de refinamento usada para
     *        {@code abstractVariableNames}.
     */
    public static List<OperationAcsl> translateOperations(
            Element machineEl,
            BxmlTranslateContext ctx,
            List<String> invariantPredicateNames,
            Set<String> abstractVariableNames,
            StringBuilder libScanGhostOperationBodies,
            String rootAbstractMachineName,
            List<Element> mergedRefinementChain,
            Map<String, String> gluing,
            boolean useGhostAbstraction,
            Map<String, List<String>> importedOpAssigns,
            List<String> requiresOnlyPredicateNames,
            Map<String, String> varRhsOverrides,
            Path bxmlDirectory,
            List<String> arraySeparationMachineNames,
            Set<String> collapsedVariableNames) {
        String machineName = machineEl.getAttribute("name");
        List<OperationAcsl> out = new ArrayList<>();
        List<String> separationArrayTargets =
                ConcreteAssignTargetResolver.listArraySeparationTargets(
                        machineName, machineEl, mergedRefinementChain, ctx, arraySeparationMachineNames,
                        bxmlDirectory);

        NodeList ops = machineEl.getElementsByTagNameNS("*", "Operations");
        if (ops.getLength() == 0) return out;
        Element operationsEl = (Element) ops.item(0);

        Set<String> promotedOpNames = listPromotedOperationNames(mergedRefinementChain);
        Set<String> declaredSetNamesForParams = BxmlSetsTranslator.declaredSetNames(machineEl);

        NodeList children = operationsEl.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node n = children.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            Element child = (Element) n;
            if (!"Operation".equals(child.getLocalName())) continue;

            String opName = child.getAttribute("name");

            // Operações promovidas viram macro #define no header C — sem função C real.
            if (promotedOpNames.contains(opName)) continue;
            String funcName = machineName + "__" + sanitize(opName);

            Element pre = BxmlDomUtils.firstChildElement(child, "Precondition");
            // Por-operação, não por máquina inteira: nomes de parâmetro colidem entre operações
            // diferentes com papéis diferentes (ex.: Biblioteca's "cc" é escalar COPY em addBook
            // mas array de saída em copiesQuery) — ver javadoc de
            // BxmlMachineVariables#deferredSetTypedOperationParameterNames.
            BxmlTranslateContext opCtx =
                    ctx.withDeferredSetTypedParameterNames(
                                    BxmlMachineVariables.deferredSetTypedOperationParameterNames(
                                            pre, declaredSetNamesForParams))
                            // pp : seq(T) no PRE: o parâmetro é uma \list<T> (BxmlOperandShapes)
                            .withLocalSequenceTypes(
                                    pre == null ? null : BxmlDomUtils.firstPredChild(pre),
                                    inputParameterBNames(child));
            List<String> outputParams = parseOutputParameterNames(child);
            Map<String, ArrayFunctionParamInfo> arrayParamLens = inferArrayFunctionParamLengths(child, opCtx);

            OperationRequiresResult requiresResult =
                    buildRequiresForOperation(
                            child, pre, opCtx, invariantPredicateNames, requiresOnlyPredicateNames,
                            outputParams, arrayParamLens, separationArrayTargets);
            List<String> requires = requiresResult.requires();
            Set<String> funcTypedOutputs = requiresResult.funcTypedOutputs();

            Element body = BxmlDomUtils.firstChildElement(child, "Body");
            OperationEnsuresResult ensuresResult =
                    buildEnsuresForOperation(
                            child, opCtx, body, outputParams, funcTypedOutputs, invariantPredicateNames);
            List<String> ensures = ensuresResult.ensures();
            List<String> bodyEnsuresOnly = ensuresResult.bodyEnsuresOnly();

            GhostSlugInfo ghostInfo =
                    computeGhostSlugInfo(child, opName, useGhostAbstraction, abstractVariableNames);
            String ghostSlug = ghostInfo.ghostSlug();
            // ANY sem tradução que não altera variável abstrata: sem contrato ghost (nem a função no
            // ghost_operations.ci, ver GhostOperationsCiGenerator), como o B2ACSLRules. Antes ficava
            // "assert ghost__op" virando chamada a uma função ghost que não chegava ao merged_code.c
            // (damas: visao_adversario).
            if (ensuresResult.bodyUnsupported() && !ghostInfo.assignsAbstract()) {
                ghostSlug = "";
            }
            boolean assignsAbstract = ghostInfo.assignsAbstract();
            List<String> ghostBehaviorArgs = ghostInfo.ghostBehaviorArgs();

            appendLibScanGhostOperationBodies(libScanGhostOperationBodies, ghostSlug, bodyEnsuresOnly);
            // ensures mantém o conteúdo funcional do corpo (bodyEnsuresOnly, já acrescentado acima)
            // MESMO quando a operação também ganha um predicado ghost — quem chama esta função só
            // vê o contrato real (o "at return: assert ghost__…" é interno ao corpo), então sem
            // isto o chamador só sabia do invariante genérico, não do que a operação de facto faz.
            // Usa abstractVariableNames (já filtrado pelo chamador, sem as variáveis colapsadas na
            // implementação — ver BxmlMachineVariables#collapsedIntoImplementationVariableNames),
            // não a lista COMPLETA de variáveis abstratas: uma variável colapsada não tem
            // dummy_ghost_<v> declarado (não há camada ghost paralela para ela), então referenciá-la
            // aqui geraria "unbound logic variable" no Frama-C.
            // Só as variáveis que a operação escreve (como o rules): marcar todas as do modelo
            // dizia que a operação também mexia nas que ela não toca (Biblioteca.addCopy: books).
            List<String> dummyGhostEnsureVars =
                    useGhostAbstraction && assignsAbstract && abstractVariableNames != null
                            ? new ArrayList<>(RecordVariableFields.expand(machineEl,
                                    GhostContractPredicates.assignedAbstractVariablesInOperation(
                                            child, new LinkedHashSet<>(abstractVariableNames))))
                            : List.of();

            List<String> connectionConcreteAssigns =
                    resolveConnectionConcreteAssigns(
                            child, opCtx, assignsAbstract, abstractVariableNames, collapsedVariableNames,
                            rootAbstractMachineName, machineEl, mergedRefinementChain, gluing,
                            useGhostAbstraction, varRhsOverrides, bxmlDirectory);

            // Nos laços, uma saída escalar é lida e escrita através do ponteiro C: o contexto leva
            // as saídas para que invariant, variant e loop assigns usem *p (BxmlAnnotationScope).
            // As saídas tipadas como função (arrays C) seguem o caminho próprio de
            // finalizeFunctionTypedOutputHandling abaixo, que espera o nome cru.
            List<String> scalarOutputParams = new ArrayList<>(outputParams);
            scalarOutputParams.removeAll(funcTypedOutputs);
            ImplementationLoopsResult implResult =
                    resolveImplementationLoops(
                            opName, opCtx.withOutputParams(scalarOutputParams), machineEl, mergedRefinementChain,
                            importedOpAssigns, bxmlDirectory);
            Element implOp = implResult.implOp();
            List<BxmlLoopTranslator.LoopContract> loops = implResult.loops();

            connectionConcreteAssigns =
                    mergeCalledOperationAssigns(connectionConcreteAssigns, importedOpAssigns, implOp);
            connectionConcreteAssigns =
                    addOwnConcreteVariableAssigns(
                            connectionConcreteAssigns, child, implOp, rootAbstractMachineName, machineEl,
                            mergedRefinementChain, opCtx, varRhsOverrides, bxmlDirectory);

            // Becomes_In (v :: S) compila para rand() → Frama-C exige __fc_random_counter no assigns.
            // Apenas o corpo da implementação é compilado para C; a abstrata pode ter Becomes_In
            // como especificação não-determinística sem que rand() apareça no código gerado.
            connectionConcreteAssigns = addRandomCounterAssignIfNeeded(connectionConcreteAssigns, implOp, body);

            loops = rewriteEnsuresAndLoopsForArrayBackedParams(ensures, arrayParamLens, loops);
            // Intervalo do domínio de cada saída array-backed (ex.: cc -> "MAX_COPY", de
            // "loop variant (MAX_COPY - ii) + 1"), derivado ANTES da reescrita do assigns do
            // laço para funcTypedOutputs (que já consome este mesmo padrão por laço).
            FunctionTypedOutputHandling functionTypedHandling =
                    finalizeFunctionTypedOutputHandling(
                            child, opCtx, requires, loops, funcTypedOutputs, outputParams,
                            separationArrayTargets);
            Map<String, String> functionTypedOutputBounds = functionTypedHandling.functionTypedOutputBounds();
            loops = functionTypedHandling.loops();
            rewriteEnsuresForFunctionTypedOutputs(
                    ensures, funcTypedOutputs, functionTypedOutputBounds, boolArrayOutputNames(child, opCtx), funcName);

            boolean skipBody = resolveSkipBody(body, implOp);

            out.add(
                    new OperationAcsl(
                            funcName,
                            requires,
                            ensures,
                            outputParams,
                            funcTypedOutputs,
                            functionTypedOutputBounds,
                            ghostSlug,
                            ghostBehaviorArgs,
                            dummyGhostEnsureVars,
                            connectionConcreteAssigns,
                            loops,
                            skipBody,
                            ghostCallAtEntry(
                                    child, body, bodyEnsuresOnly, ghostSlug, abstractVariableNames,
                                    collapsedVariableNames, outputParams)));
        }
        return out;
    }

    /**
     * Traduz {@code LOCAL_OPERATIONS} de uma implementação B0 (ex. cv_struct_i's {@code lclear}) para
     * contratos ACSL — funções auxiliares privadas, chamadas só por outras operações da MESMA
     * implementação (nunca promovidas, sem contraparte na máquina abstrata/refinamento). Muito mais
     * simples que {@link #translateOperations}: sem PRE próprio além do invariante da máquina, sem
     * parâmetros de entrada/saída, sem abstração ghost (operam diretamente sobre as variáveis
     * concretas já resolvidas desta mesma máquina — não há "abstrata" para ligar).
     *
     * <p>BXML duplica cada operação local: {@code <Local_Operations>} tem a DECLARAÇÃO — nome,
     * parâmetros, {@code <Precondition>} e {@code <Body>} com a ESPECIFICAÇÃO B da operação — e a
     * {@code <Operations>} irmã tem o corpo REAL (o texto B0 que o C gerado efetivamente executa,
     * usado só para a VERIFICAÇÃO, nunca como fonte de cláusulas — regra do prompt "contratos ACSL
     * traduzidos literalmente"). O contrato (requires/ensures/assigns) vem inteiramente da
     * declaração em {@code <Local_Operations>}, nunca do corpo real: traduzir o corpo real (como
     * esta função fazia antes) gera uma cláusula por caminho de {@code IF} enumerado, em vez da
     * especificação declarada (ex.: {@code update_bistables} em {@code logic_i.imp} tinha 48
     * {@code ensures} vindos do corpo, contra as 2 que a especificação
     * {@code C_CSS_V2 :: NAT || EIT_C_CSS :: NAT} pede).
     *
     * @param implementationMachineEl elemento fundido {@code type="implementation"} com o
     *        {@code <Local_Operations>} (ex. cv_struct_i)
     * @param rootAbstractMachineName nome da máquina abstrata raiz do {@code .acsl} (ex.
     *        {@code cv_struct}, NÃO {@code cv_struct_i}) — prefixo real dos globais/funções C
     *        (mesma convenção de {@link #translateOperations}, ver {@code machineName + "__" + …}
     *        abaixo); usar o nome da própria {@code implementationMachineEl} geraria
     *        {@code cv_struct_i__lclear}/{@code assigns cv_struct_i__sv}, que não existem no C
     *        gerado (o global real é {@code cv_struct__sv}).
     * @param invariantPredicateNames nomes ACSL do(s) predicado(s) de invariante desta máquina,
     *        repetidos em requires/ensures — mesma convenção de {@link #translateOperations}
     */
    public static List<OperationAcsl> translateLocalOperations(
            Element implementationMachineEl,
            String rootAbstractMachineName,
            BxmlTranslateContext ctx,
            List<String> invariantPredicateNames) {
        return translateLocalOperations(
                implementationMachineEl, rootAbstractMachineName, ctx, invariantPredicateNames, List.of());
    }

    /**
     * Como acima; {@code importedInvariantPredicateNames} (invariantes das máquinas importadas e
     * vistas) entram nos requires, como nas operações da máquina e no rules (cv_struct lclear:
     * requires cv_base_invariant).
     */
    public static List<OperationAcsl> translateLocalOperations(
            Element implementationMachineEl,
            String rootAbstractMachineName,
            BxmlTranslateContext ctx,
            List<String> invariantPredicateNames,
            List<String> importedInvariantPredicateNames) {
        List<OperationAcsl> out = new ArrayList<>();
        if (implementationMachineEl == null) return out;
        Element localOpsEl = BxmlDomUtils.firstChildElement(implementationMachineEl, "Local_Operations");
        Element operationsEl = BxmlDomUtils.firstChildElement(implementationMachineEl, "Operations");
        if (localOpsEl == null || operationsEl == null) return out;
        String machineName = rootAbstractMachineName;

        for (String opName : listOperationNames(localOpsEl)) {
            Element declOp = findOperationByName(localOpsEl, opName);
            if (declOp == null) continue;
            // Guarda defensiva: a <Operations> irmã (corpo real, usado só para a verificação do
            // WP, nunca como fonte de cláusula) deve existir — não é mais lida aqui, mas a sua
            // ausência indicaria BXML malformado.
            if (findOperationByName(operationsEl, opName) == null) continue;
            Element body = BxmlDomUtils.firstChildElement(declOp, "Body");
            if (body == null) continue;

            // Parâmetros de entrada/saída (ex.: TestLocalOperation's "ss <-- sum_op(xx) = ...") —
            // ao contrário do caso "sem parâmetros" original desta função (ex. cv_struct's
            // lclear), um parâmetro de SAÍDA é um ponteiro C, não uma variável concreta desta
            // máquina: precisa de \valid/dereferenciamento "*", nunca do prefixo machineName__.
            List<String> outputParams = parseOutputParameterNames(declOp);
            Set<String> outputParamSet = new LinkedHashSet<>(outputParams);

            List<String> ensures = new ArrayList<>();
            BxmlInitialisationTranslator.appendEnsuresFromBody(body, ensures, ctx);
            dropBodyEnsuresIfUnsupported(ensures, declOp);
            applyStarPrefixToEnsures(ensures, outputParams);

            Set<String> assignedLhs = new LinkedHashSet<>();
            BxmlInitialisationTranslator.collectAssignedLhsNames(
                    BxmlDomUtils.firstSubChild(body), assignedLhs);
            List<String> connectionConcreteAssigns = new ArrayList<>();
            for (String v : assignedLhs) {
                connectionConcreteAssigns.add(
                        outputParamSet.contains(v) ? "*" + v : machineName + "__" + v);
            }

            List<String> requires = new ArrayList<>(invariantPredicateNames);
            if (importedInvariantPredicateNames != null) {
                for (String inv : importedInvariantPredicateNames) {
                    if (!requires.contains(inv)) requires.add(inv);
                }
            }
            Element pre = BxmlDomUtils.firstChildElement(declOp, "Precondition");
            if (pre != null) {
                requires.addAll(BxmlPredicateToAcsl.translatePredicateBlock(pre, ctx));
            }
            for (String p : outputParams) {
                requires.add("\\valid(" + p + ")");
            }
            List<String> fullEnsures = new ArrayList<>(ensures);
            fullEnsures.addAll(invariantPredicateNames);

            out.add(
                    new OperationAcsl(
                            machineName + "__" + sanitize(opName),
                            requires,
                            fullEnsures,
                            List.of(),
                            null,
                            List.of(),
                            List.of(),
                            connectionConcreteAssigns));
        }
        return out;
    }

    private static List<String> listOperationNames(Element operationsEl) {
        List<String> names = new ArrayList<>();
        NodeList children = operationsEl.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node n = children.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            Element e = (Element) n;
            if ("Operation".equals(e.getLocalName())) {
                names.add(e.getAttribute("name"));
            }
        }
        return names;
    }

    private static Element findOperationByName(Element operationsEl, String name) {
        NodeList children = operationsEl.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node n = children.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            Element e = (Element) n;
            if ("Operation".equals(e.getLocalName()) && name.equals(e.getAttribute("name"))) {
                return e;
            }
        }
        return null;
    }

    private record OperationRequiresResult(List<String> requires, Set<String> funcTypedOutputs) {}

    private record OperationEnsuresResult(
            List<String> ensures, List<String> bodyEnsuresOnly, boolean bodyUnsupported) {}

    private record GhostSlugInfo(
            String ghostSlug, boolean assignsAbstract, List<String> ghostBehaviorArgs) {}

    private record ImplementationLoopsResult(
            Element implOp, List<BxmlLoopTranslator.LoopContract> loops) {}

    private record FunctionTypedOutputHandling(
            Map<String, String> functionTypedOutputBounds,
            List<BxmlLoopTranslator.LoopContract> loops) {}

    private static OperationRequiresResult buildRequiresForOperation(
            Element child,
            Element pre,
            BxmlTranslateContext opCtx,
            List<String> invariantPredicateNames,
            List<String> requiresOnlyPredicateNames,
            List<String> outputParams,
            Map<String, ArrayFunctionParamInfo> arrayParamLens,
            List<String> separationArrayTargets) {
        List<String> requires = new ArrayList<>();
        for (String inv : invariantPredicateNames) {
            requires.add(inv);
        }
        if (requiresOnlyPredicateNames != null) {
            requires.addAll(requiresOnlyPredicateNames);
        }
        if (pre != null) {
            requires.addAll(BxmlPredicateToAcsl.translatePredicateBlock(pre, opCtx));
            rewriteAcslListForArrayBackedParams(requires, arrayParamLens);
            rewriteRequiresForOutputParameters(requires, outputParams);
        }

        Set<String> funcTypedOutputs = functionTypedOutputParamNames(child, opCtx);
        for (String p : outputParams) {
            // Saídas array-backed (função/relação B) têm o \valid deferido: precisa do
            // intervalo do domínio (ex.: "0 .. MAX_COPY"), só conhecido após o laço da
            // implementação ser traduzido (ver functionTypedOutputBounds mais abaixo).
            // \valid(p) sozinho só cobre *p; sem o intervalo, o Frama-C aceita o assigns
            // p[..] mas o WP não tem base para validar p[1..N-1].
            if (!funcTypedOutputs.contains(p)) {
                requires.add("\\valid(" + p + ")");
            }
        }
        // Parâmetros de saída são ponteiros C — em memória, podem em princípio apontar para
        // qualquer região global do programa. \separated torna explícita a não-aliasing que o
        // modelo de memória "typed" do WP já assume implicitamente (ver aviso "Memory model
        // hypotheses" do Frama-C), tanto contra cada variável array-backed alcançável (própria
        // máquina + IMPORTS/SEES/USES transitivos, já resolvidos pelo chamador em
        // separationArrayTargets) quanto, com múltiplas saídas, entre si.
        List<String> scalarOutputParams = new ArrayList<>();
        for (String p : outputParams) {
            if (!funcTypedOutputs.contains(p)) {
                scalarOutputParams.add(p);
            }
        }
        if (!separationArrayTargets.isEmpty()) {
            for (String p : scalarOutputParams) {
                for (String arrayTarget : separationArrayTargets) {
                    requires.add("\\separated(" + p + ", " + arrayTarget + ")");
                }
            }
        }
        for (int a = 0; a < scalarOutputParams.size(); a++) {
            for (int b = a + 1; b < scalarOutputParams.size(); b++) {
                requires.add(
                        "\\separated(" + scalarOutputParams.get(a) + ", " + scalarOutputParams.get(b) + ")");
            }
        }
        return new OperationRequiresResult(requires, funcTypedOutputs);
    }

    /**
     * Corpo com construção sem tradução ({@link Unsupported}): como o B2ACSLRules, nenhum ensures do
     * corpo (o assigns e o invariante ficam), com AVISO.
     */
    static boolean dropBodyEnsuresIfUnsupported(List<String> ensures, Element op) {
        if (ensures.stream().anyMatch(Unsupported::in)) {
            ensures.clear();
            TranslationWarnings.add(TranslationWarnings.component(op) + "." + op.getAttribute("name")
                    + ": corpo nao traduzido para ensures (linha " + TranslationWarnings.line(op) + ")");
            return true;
        }
        return false;
    }

    private static OperationEnsuresResult buildEnsuresForOperation(
            Element child,
            BxmlTranslateContext opCtx,
            Element body,
            List<String> outputParams,
            Set<String> funcTypedOutputs,
            List<String> invariantPredicateNames) {
        List<String> ensures = new ArrayList<>();
        boolean bodyUnsupported = false;
        if (body != null) {
            BxmlInitialisationTranslator.appendEnsuresFromBody(body, ensures, opCtx);
            bodyUnsupported = dropBodyEnsuresIfUnsupported(ensures, child);
        }
        // Saída do tipo função (array C) não vira *p: o ensures dela é reescrito com
        // array_to_function_* depois que o limite do array é conhecido (ver
        // rewriteEnsuresForFunctionTypedOutputs em translateOperations).
        List<String> scalarOutputs = new ArrayList<>(outputParams);
        scalarOutputs.removeAll(funcTypedOutputs);
        applyStarPrefixToEnsures(ensures, scalarOutputs);
        // Antes de rewriteEnsuresBoolOutputEquality (que só troca o LHS "*p" por "(integer)(*p !=
        // 0)"): "*p == (pred ? \true : \false)" pode ter um predicado da lib (ex.: equals(...))
        // na condição do ternário, que o Frama-C rejeita ("symbol X is a predicate, not a
        // function") — precisa virar bicondicional ANTES, enquanto o LHS ainda é "*p" (o regex
        // desta função exige esse formato). Mesma correção já usada no lado ghost; só nunca
        // apareceu aqui porque este ensures era descartado do contrato real (ver abaixo).
        // rewriteIntegerTernaryPredicateConditionForGhost cobre a forma irmã (ternário INTEIRO,
        // não booleano — ex. "v := v <+ %z.(...)" via formatOverwriteWithLambdaAssignment,
        // mesmo erro do kernel "symbol X is a predicate, not a function" quando a guarda B
        // testa pertença a uma variável de máquina em vez de um conjunto literal).
        for (int ei = 0; ei < ensures.size(); ei++) {
            String e = GhostOperationsCiGenerator.rewriteBoolOutputPredicateTernary(ensures.get(ei));
            e = GhostOperationsCiGenerator.rewriteIntegerTernaryPredicateConditionForGhost(e);
            ensures.set(ei, e);
        }
        rewriteEnsuresBoolOutputEquality(ensures, outputParams, child, opCtx);
        removeEnsuresForFunctionTypedOutputs(ensures, funcTypedOutputs);
        // Captura ANTES da substituição por marcador (abaixo): bodyEnsuresOnly alimenta a
        // varredura de símbolos da lib para o lado ghost (appendLibScanGhostOperationBodies) — o
        // ghost já reconstrói a sua própria versão (dummy_-prefixada) desta mesma cláusula a
        // partir do MESMO nó AST, então perder os símbolos crus aqui não afeta a resolução ghost,
        // mas preservar o texto original evita qualquer regressão nessa varredura auxiliar.
        List<String> bodyEnsuresOnly = new ArrayList<>(ensures);
        replaceNonScalarQuantifiedClausesWithMarkers(ensures, child);
        for (String inv : invariantPredicateNames) {
            ensures.add(inv);
        }
        return new OperationEnsuresResult(ensures, bodyEnsuresOnly, bodyUnsupported);
    }

    /**
     * O mini-DSL {@code function X: contract:} do {@code .acsl} raiz não aceita um tipo definido
     * pelo utilizador (ex.: {@code Function<A,B>}) como binder de {@code \exists}/{@code \forall}
     * — só {@code integer}/{@code boolean}/{@code real} (confirmado empiricamente; ver {@link
     * com.example.AnySubMarkerSpec}). Uma cláusula {@code ensures} assim (produzida por um {@code
     * ANY_Sub} quantificando sobre uma variável função/relação, ex. {@code examples/Register}'s
     * {@code elements}) é substituída por uma chamada a um predicado nulário marcador; o texto
     * real é transportado via {@code ghost_operations.ci} (ver {@code
     * GhostOperationsCiGenerator}'s {@code GhostOp.realAnySubSpecForMarker}) e trocado de volta em
     * {@code merged_code.c} por {@code B2ACSLPipeline#resolveAnySubSpecMarkers}, ANTES do {@code
     * -wp}. A declaração trivial do marcador é emitida por {@code
     * AcslGenerator#appendPreambleAndConstantsBlocks} (varre {@code state.operations}/{@code
     * state.init} por ocorrências do padrão, sem precisar de nenhum registo partilhado novo).
     */
    private static void replaceNonScalarQuantifiedClausesWithMarkers(
            List<String> ensures, Element operation) {
        if (ensures.isEmpty() || operation == null) {
            return;
        }
        String opSlug = GhostContractPredicates.ghostOperationSlug(operation.getAttribute("name"));
        for (int i = 0; i < ensures.size(); i++) {
            String e = ensures.get(i);
            if (com.example.AnySubMarkerSpec.isNonScalarQuantifiedClause(e)) {
                ensures.set(i, com.example.AnySubMarkerSpec.markerCall(opSlug));
            }
        }
    }

    /**
     * A chamada ghost vai para o início da função quando o ghost lê o valor de entrada de uma
     * variável real (concreta da abstração ou colapsada) que a própria operação altera — no
     * {@code return} o C já a alterou. Mesmo critério do ghost_operations.ci: as cláusulas
     * consideradas são as que o ghost mantém ({@link GhostStateClauses}). Corpo com ANY fica no
     * {@code return}, como antes.
     */
    private static boolean ghostCallAtEntry(
            Element abstractOp,
            Element body,
            List<String> bodyEnsuresOnly,
            String ghostSlug,
            Set<String> abstractVariableNames,
            Set<String> collapsedVariableNames,
            List<String> outputParams) {
        if (ghostSlug == null || ghostSlug.isBlank() || body == null || abstractVariableNames == null
                || GhostContractPredicates.operationBodyHasAnySub(abstractOp)) {
            return false;
        }
        Element machine = abstractOp.getOwnerDocument().getDocumentElement();
        Set<String> realStateVariables = new LinkedHashSet<>(BxmlMachineVariables.declaredVariableNames(machine));
        if (collapsedVariableNames != null) {
            realStateVariables.addAll(collapsedVariableNames);
        }
        realStateVariables.removeAll(abstractVariableNames);
        if (realStateVariables.isEmpty()) {
            return false;
        }
        Set<String> realStateAssigned = new LinkedHashSet<>();
        GhostOperationsCiGenerator.collectAssignedAbstractVarsInBody(body, realStateVariables, realStateAssigned);
        Set<String> ghostAssigned = new LinkedHashSet<>();
        GhostOperationsCiGenerator.collectAssignedAbstractVarsInBody(body, abstractVariableNames, ghostAssigned);
        List<String> kept =
                GhostStateClauses.withoutRealStateOnlyClauses(bodyEnsuresOnly, ghostAssigned, realStateVariables);
        return GhostStateClauses.callAtEntry(
                kept, realStateAssigned, outputParams != null && !outputParams.isEmpty());
    }

    private static GhostSlugInfo computeGhostSlugInfo(
            Element child,
            String opName,
            boolean useGhostAbstraction,
            Set<String> abstractVariableNames) {
        List<String> inputParamNames = parseInputParameterNames(child);
        String ghostSlug = "";
        boolean assignsAbstract =
                abstractVariableNames != null
                        && !abstractVariableNames.isEmpty()
                        && GhostContractPredicates.operationAssignsAbstract(
                                child, abstractVariableNames);
        boolean bodyHasAnySub = GhostContractPredicates.operationBodyHasAnySub(child);
        // Só quando a operação escreve variável abstrata (como o rules): um ANY que só lê (damas
        // posicao, Register elements) ganhava função ghost e "assert ghost__op", que o merged_code.c
        // virava um ensures repetido.
        if (useGhostAbstraction && assignsAbstract) {
            ghostSlug = GhostContractPredicates.ghostOperationSlug(opName);
        }
        List<String> ghostBehaviorArgs = new ArrayList<>(inputParamNames);
        if (bodyHasAnySub || assignsAbstract) {
            ghostBehaviorArgs.addAll(GhostContractPredicates.listOutputParameterNames(child));
        }
        return new GhostSlugInfo(ghostSlug, assignsAbstract, ghostBehaviorArgs);
    }

    private static void appendLibScanGhostOperationBodies(
            StringBuilder libScanGhostOperationBodies, String ghostSlug, List<String> bodyEnsuresOnly) {
        if (libScanGhostOperationBodies != null && !ghostSlug.isBlank()) {
            for (String line : bodyEnsuresOnly) {
                if (line != null && !line.isBlank()) {
                    libScanGhostOperationBodies.append(line).append('\n');
                }
            }
        }
    }

    private static List<String> resolveConnectionConcreteAssigns(
            Element child,
            BxmlTranslateContext opCtx,
            boolean assignsAbstract,
            Set<String> abstractVariableNames,
            Set<String> collapsedVariableNames,
            String rootAbstractMachineName,
            Element machineEl,
            List<Element> mergedRefinementChain,
            Map<String, String> gluing,
            boolean useGhostAbstraction,
            Map<String, String> varRhsOverrides,
            Path bxmlDirectory) {
        List<String> connectionConcreteAssigns = List.of();
        // mergedRefinementChain vazio normalmente significa "nada a ligar" (sem refinamento nem
        // implementação) — MAS uma máquina abstrata self-contained array-backed (ex.: cv_rel, sem
        // _i.bxml separado) também tem cadeia vazia e MESMO ASSIM liga o seu próprio array C
        // diretamente; sem esta exceção, uma operação que atribui essa variável (ex.:
        // cv_rel__upd escrevendo cv_rel__fmap[ii]) nunca alcançava
        // listLinkedConcreteAssignTargetsForOperation mais abaixo, ficando com "assigns \nothing"
        // — contrato UNSOUND (mesma classe de bug já corrigida para a INITIALISATION).
        boolean selfContainedArrayBacked =
                machineEl != null
                        && BxmlMachineVariables.abstractMachineIsSelfContainedArrayBacked(
                                machineEl, mergedRefinementChain);
        if (rootAbstractMachineName == null
                || rootAbstractMachineName.isBlank()
                || mergedRefinementChain == null
                || (mergedRefinementChain.isEmpty() && !selfContainedArrayBacked)) {
            return connectionConcreteAssigns;
        }
        Set<String> assignedAbs = new LinkedHashSet<>();
        if (assignsAbstract) {
            assignedAbs.addAll(
                    GhostContractPredicates.assignedAbstractVariablesInOperation(
                            child, abstractVariableNames));
        }
        // Variáveis colapsadas (mesmo nome abstrata/implementação, array-backed sem ghost twin) não
        // entram em abstractVariableNames/assignsAbstract (ver javadoc de collapsedVariableNames no
        // translateOperations acima) mas ainda precisam de assigns concreto quando a operação as
        // atribui — mesma resolução por ligação de refinamento, união separada para não acionar
        // ghostSlug/dummyGhostEnsureVarNames (que continuam a olhar só para assignsAbstract).
        if (collapsedVariableNames != null && !collapsedVariableNames.isEmpty()) {
            assignedAbs.addAll(
                    GhostContractPredicates.assignedAbstractVariablesInOperation(
                            child, collapsedVariableNames));
        }
        // Mesma lacuna do OR acima (selfContainedArrayBacked), um nível mais fundo: uma variável
        // CONCRETE_VARIABLES declarada diretamente na máquina self-contained (ex.: cv_rel__fmap)
        // nunca é "abstrata" nem "colapsada" (não há duas declarações, machine1/machine2, para
        // colapsar) — é uma TERCEIRA categoria, nunca antes precisa porque só cv_rel a exercita.
        // Sem isto, mesmo com o OR do guard acima a deixar chegar até aqui, assignedAbs continuava
        // vazio (nem assignsAbstract nem collapsedVariableNames sabem de "fmap") e caía no mesmo
        // "assigns \nothing" que se queria evitar.
        if (selfContainedArrayBacked) {
            assignedAbs.addAll(
                    GhostContractPredicates.assignedAbstractVariablesInOperation(
                            child, BxmlMachineVariables.declaredVariableNames(machineEl)));
        }
        if (assignedAbs.isEmpty()) {
            return connectionConcreteAssigns;
        }
        connectionConcreteAssigns =
                ConcreteAssignTargetResolver.listConcreteAssignTargetsForAbstractMutation(
                        rootAbstractMachineName,
                        machineEl,
                        mergedRefinementChain,
                        assignedAbs,
                        gluing,
                        opCtx,
                        bxmlDirectory,
                        child.getAttribute("name"));
        if (connectionConcreteAssigns.isEmpty() && !useGhostAbstraction) {
            connectionConcreteAssigns =
                    ConcreteAssignTargetResolver.listImplementationAssignTargetsForAbstractVariables(
                            rootAbstractMachineName,
                            mergedRefinementChain,
                            assignedAbs,
                            opCtx);
        }
        if (connectionConcreteAssigns.isEmpty() && !useGhostAbstraction) {
            connectionConcreteAssigns =
                    ConcreteAssignTargetResolver.listLinkedConcreteAssignTargetsForOperation(
                            rootAbstractMachineName,
                            machineEl,
                            mergedRefinementChain,
                            assignedAbs,
                            opCtx,
                            varRhsOverrides);
        }
        return connectionConcreteAssigns;
    }

    private static ImplementationLoopsResult resolveImplementationLoops(
            String opName,
            BxmlTranslateContext opCtx,
            Element machineEl,
            List<Element> mergedRefinementChain,
            Map<String, List<String>> importedOpAssigns,
            Path bxmlDirectory) {
        List<BxmlLoopTranslator.LoopContract> loops = List.of();
        Element implOp = null;
        if (mergedRefinementChain != null && !mergedRefinementChain.isEmpty()) {
            implOp = BxmlLoopTranslator.findImplementationOperation(mergedRefinementChain, opName);
            if (implOp != null) {
                loops = BxmlLoopTranslator.translateLoopsFromImplementationOperation(
                        implOp, opCtx, machineEl, importedOpAssigns, bxmlDirectory);
            }
        }
        return new ImplementationLoopsResult(implOp, loops);
    }

    private static List<String> mergeCalledOperationAssigns(
            List<String> connectionConcreteAssigns,
            Map<String, List<String>> importedOpAssigns,
            Element implOp) {
        if (importedOpAssigns != null && !importedOpAssigns.isEmpty() && implOp != null) {
            List<String> calledAssigns = collectAssignsFromOperationCalls(implOp, importedOpAssigns);
            if (!calledAssigns.isEmpty()) {
                LinkedHashSet<String> merged = new LinkedHashSet<>(connectionConcreteAssigns);
                merged.addAll(calledAssigns);
                return new ArrayList<>(merged);
            }
        }
        return connectionConcreteAssigns;
    }

    /**
     * Variáveis concretas que a operação escreve e que nenhum outro caminho do assigns cobre:
     * as CONCRETE_VARIABLES da abstração atribuídas pela operação abstrata, e as da implementação
     * atribuídas pela operação da implementação (JogoDados.lancar: semente). Ambas são globais C
     * {@code Raiz__v}; sem elas, o assigns saía {@code \\nothing} ou incompleto.
     */
    private static List<String> addOwnConcreteVariableAssigns(
            List<String> current, Element absOp, Element implOp, String rootAbstractMachineName,
            Element machineEl, List<Element> mergedRefinementChain, BxmlTranslateContext ctx,
            Map<String, String> varRhsOverrides, Path bxmlDirectory) {
        if (rootAbstractMachineName == null || rootAbstractMachineName.isBlank() || machineEl == null) {
            return current;
        }
        List<String> extra = new ArrayList<>();
        Set<String> own = new LinkedHashSet<>(GhostOperationsCiGenerator.listConcreteVariableNames(machineEl));
        if (varRhsOverrides != null) own.removeAll(varRhsOverrides.keySet());
        extra.addAll(ConcreteAssignTargetResolver.ownConcreteAssignTargets(
                rootAbstractMachineName, machineEl,
                GhostContractPredicates.assignedAbstractVariablesInOperation(absOp, own), ctx, bxmlDirectory));
        if (implOp != null && mergedRefinementChain != null) {
            for (Element mel : mergedRefinementChain) {
                // A implementação escreve também as CONCRETE_VARIABLES herdadas de um refinamento
                // (P01_Contador: Contador_i escreve contagem, declarada em Contador_r1).
                if (!BxmlMachineVariables.isImplementationMachine(mel)
                        && !BxmlMachineVariables.isRefinementMachine(mel)) continue;
                Set<String> implVars = new LinkedHashSet<>(GhostOperationsCiGenerator.listConcreteVariableNames(mel));
                extra.addAll(ConcreteAssignTargetResolver.ownConcreteAssignTargets(
                        rootAbstractMachineName, mel,
                        GhostContractPredicates.assignedAbstractVariablesInOperation(implOp, implVars),
                        ctx, bxmlDirectory));
            }
        }
        return ConcreteAssignTargetResolver.mergeAssignTargets(current, extra);
    }

    private static List<String> addRandomCounterAssignIfNeeded(
            List<String> connectionConcreteAssigns, Element implOp, Element body) {
        boolean hasBecomesIn = implOp != null
                ? bodyHasBecomesIn(BxmlDomUtils.firstChildElement(implOp, "Body"))
                : bodyHasBecomesIn(body);
        if (hasBecomesIn) {
            LinkedHashSet<String> withRandom = new LinkedHashSet<>(connectionConcreteAssigns);
            withRandom.add("__fc_random_counter");
            return new ArrayList<>(withRandom);
        }
        return connectionConcreteAssigns;
    }

    private static List<BxmlLoopTranslator.LoopContract> rewriteEnsuresAndLoopsForArrayBackedParams(
            List<String> ensures,
            Map<String, ArrayFunctionParamInfo> arrayParamLens,
            List<BxmlLoopTranslator.LoopContract> loops) {
        rewriteAcslListForArrayBackedParams(ensures, arrayParamLens);
        if (!arrayParamLens.isEmpty() && !loops.isEmpty()) {
            List<BxmlLoopTranslator.LoopContract> rewrittenLoops = new ArrayList<>();
            for (BxmlLoopTranslator.LoopContract lc : loops) {
                List<String> inv = lc.invariant().stream()
                        .map(s -> rewriteAcslStringForArrayBackedParams(s, arrayParamLens))
                        .toList();
                rewrittenLoops.add(lc.withInvariantAndAssigns(inv, lc.assigns()));
            }
            return rewrittenLoops;
        }
        return loops;
    }

    private static FunctionTypedOutputHandling finalizeFunctionTypedOutputHandling(
            Element operation,
            BxmlTranslateContext ctx,
            List<String> requires,
            List<BxmlLoopTranslator.LoopContract> loops,
            Set<String> funcTypedOutputs,
            List<String> outputParams,
            List<String> separationArrayTargets) {
        Map<String, String> functionTypedOutputBounds =
                new LinkedHashMap<>(extractFunctionTypedOutputBounds(loops, funcTypedOutputs));
        // Saída array-backed atribuída via ANY_Sub direto (ex.: "ee <-- elements = ANY xx WHERE
        // xx:(0..maximum) --> NAT & ... THEN ee := xx END", examples/Register) — sem laço na
        // implementação (o corpo é uma atribuição/memmove de bloco inteiro), o caminho acima
        // nunca preenche o limite, e o requires/assigns cai no "p[..]" genérico (\valid(p) só
        // cobre *p; assigns p[..] é "faixa não especificada", não 0..bound — bem menos preciso do
        // que o WP consegue usar). Reaproveita a MESMA resolução de domínio/comprimento já usada
        // do lado ghost (ver GhostNamespacePrefixer#wrapOutputArraysInEquals).
        for (Map.Entry<String, String> e :
                resolveAnySubFunctionTypedOutputBounds(operation, ctx, funcTypedOutputs).entrySet()) {
            functionTypedOutputBounds.putIfAbsent(e.getKey(), e.getValue());
        }
        for (String p : outputParams) {
            if (!funcTypedOutputs.contains(p)) {
                continue;
            }
            String bound = functionTypedOutputBounds.get(p);
            requires.add(
                    bound != null
                            ? "\\valid(" + p + " + (0 .. " + bound + "))"
                            : "\\valid(" + p + ")");
            // Saída array: a faixa inteira separada dos arrays globais da máquina e das importadas,
            // como as saídas escalares em buildRequiresForOperation.
            if (bound != null && separationArrayTargets != null) {
                for (String target : separationArrayTargets) {
                    requires.add("\\separated(" + p + " + (0 .. " + bound + "), " + target + ")");
                }
            }
        }
        if (!funcTypedOutputs.isEmpty() && !loops.isEmpty()) {
            loops = rewriteLoopsForFunctionTypedOutputs(
                    loops, funcTypedOutputs, functionTypedOutputBounds, boolArrayOutputNames(operation, ctx));
        }
        return new FunctionTypedOutputHandling(functionTypedOutputBounds, loops);
    }

    /**
     * Limite (comprimento do array C) para cada saída array-backed atribuída diretamente por um
     * {@code ANY_Sub} de topo (ex.: {@code THEN ee := xx END}, sem laço na implementação): {@code
     * xx} tem de estar tipado no {@code WHERE} como função/relação total sobre um intervalo (ou
     * produto cartesiano de intervalos — ver {@link
     * GhostDomainRestrictionRewriter#arrayLengthAcslFromDomain}, já generalizado para domínios
     * compostos/N-dimensionais), e {@code ee} tem de aparecer comparado a {@code xx} via {@code
     * equals(ee, xx)}/{@code equals(xx, ee)} no texto {@code \exists} já traduzido — mesmo par
     * (domínio, saída) que {@code GhostNamespacePrefixer#wrapOutputArraysInEquals} já identifica
     * do lado ghost (aqui reaproveitado para o lado real, sem prefixo {@code dummy_}).
     */
    private static Map<String, String> resolveAnySubFunctionTypedOutputBounds(
            Element operation, BxmlTranslateContext ctx, Set<String> funcTypedOutputs) {
        Map<String, String> out = new LinkedHashMap<>();
        if (operation == null || ctx == null || funcTypedOutputs.isEmpty()) {
            return out;
        }
        Element body = BxmlDomUtils.firstChildElement(operation, "Body");
        Element anySub = body == null ? null : BxmlInitialisationTranslator.findTopLevelAnySub(body);
        if (anySub == null) {
            return out;
        }
        Element vars = BxmlDomUtils.firstChildElement(anySub, "Variables");
        Element predWrapper = BxmlDomUtils.firstChildElement(anySub, "Pred");
        Element predRoot = predWrapper != null ? BxmlDomUtils.firstSubChild(predWrapper) : null;
        if (vars == null || predRoot == null) {
            return out;
        }
        String existsForm = BxmlInitialisationTranslator.translateAnySubAsExists(anySub, ctx);
        if (existsForm == null || existsForm.isBlank()) {
            return out;
        }
        for (Element v : BxmlDomUtils.directExpChildren(vars)) {
            if (!"Id".equals(v.getLocalName())) continue;
            String qName = v.getAttribute("value");
            if (qName == null || qName.isBlank()) continue;
            qName = qName.trim();
            Element domain =
                    GhostDomainRestrictionRewriter.partialFunctionDomainFromPreconditionInPred(
                            predRoot, qName);
            if (domain == null) continue;
            // ultimo indice (o limite do \valid/assigns), nao o comprimento
            String len = GhostDomainRestrictionRewriter.arrayLastIndexAcslFromDomain(domain, ctx);
            if (len == null || len.isBlank()) continue;
            for (String p : funcTypedOutputs) {
                if (out.containsKey(p)) continue;
                if (existsForm.matches(
                                "(?s).*\\bequals\\(\\s*" + Pattern.quote(p) + "\\s*,\\s*" + Pattern.quote(qName)
                                        + "\\s*\\).*")
                        || existsForm.matches(
                                "(?s).*\\bequals\\(\\s*" + Pattern.quote(qName) + "\\s*,\\s*" + Pattern.quote(p)
                                        + "\\s*\\).*")) {
                    out.put(p, len);
                }
            }
        }
        return out;
    }

    private static boolean resolveSkipBody(Element body, Element implOp) {
        boolean skipBody = isBodyPureSkip(body);
        // Se a abstrata tem Skip mas a implementação tem corpo real (ex.: Operation_Call),
        // gerar contrato completo em vez do esqueleto requires \true / ensures \true.
        if (skipBody && implOp != null) {
            Element implBody = BxmlDomUtils.firstChildElement(implOp, "Body");
            if (implBody != null && !isBodyPureSkip(implBody)) {
                skipBody = false;
            }
        }
        return skipBody;
    }

    /** Nomes de operações promovidas via {@code <Promotes>} em qualquer elemento da cadeia de refinamento. */
    private static Set<String> listPromotedOperationNames(List<Element> chain) {
        Set<String> out = new HashSet<>();
        if (chain == null || chain.isEmpty()) return out;
        for (Element el : chain) {
            NodeList promotes = el.getElementsByTagNameNS("*", "Promotes");
            for (int p = 0; p < promotes.getLength(); p++) {
                NodeList promoted = ((Element) promotes.item(p))
                        .getElementsByTagNameNS("*", "Promoted_Operation");
                for (int q = 0; q < promoted.getLength(); q++) {
                    String name = promoted.item(q).getTextContent();
                    if (name != null && !name.isBlank()) out.add(name.trim());
                }
            }
        }
        return out;
    }

    /** Nomes B dos {@code Id} em {@code Input_Parameters} (ordem do BXML). */
    private static List<String> inputParameterBNames(Element operation) {
        List<String> names = new ArrayList<>();
        Element inEl = BxmlDomUtils.firstChildElement(operation, "Input_Parameters");
        if (inEl == null) return names;
        for (Element e : BxmlDomUtils.directExpChildren(inEl)) {
            if ("Id".equals(e.getLocalName()) && !e.getAttribute("value").isBlank()) {
                names.add(e.getAttribute("value").trim());
            }
        }
        return names;
    }

    /** Nomes dos {@code Id} em {@code Input_Parameters} (ordem do BXML), identificadores C-sanitizados. */
    private static List<String> parseInputParameterNames(Element operation) {
        Element inEl = BxmlDomUtils.firstChildElement(operation, "Input_Parameters");
        if (inEl == null) return List.of();
        List<String> names = new ArrayList<>();
        NodeList ch = inEl.getChildNodes();
        for (int i = 0; i < ch.getLength(); i++) {
            Node n = ch.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            Element e = (Element) n;
            if ("Attr".equals(e.getLocalName())) continue;
            if ("Id".equals(e.getLocalName())) {
                String v = e.getAttribute("value");
                if (v != null && !v.isBlank()) names.add(sanitize(v.trim()));
            }
        }
        return names;
    }

    /** Nomes dos {@code Id} em {@code Output_Parameters} (ordem do BXML). */
    private static List<String> parseOutputParameterNames(Element operation) {
        Element outEl = BxmlDomUtils.firstChildElement(operation, "Output_Parameters");
        if (outEl == null) return List.of();
        List<String> names = new ArrayList<>();
        NodeList ch = outEl.getChildNodes();
        for (int i = 0; i < ch.getLength(); i++) {
            Node n = ch.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            Element e = (Element) n;
            if ("Attr".equals(e.getLocalName())) continue;
            if ("Id".equals(e.getLocalName())) {
                String v = e.getAttribute("value");
                if (!v.isBlank()) names.add(v);
            }
        }
        return names;
    }

    private static void applyStarPrefixToEnsures(List<String> ensures, List<String> outputParams) {
        if (outputParams.isEmpty()) return;
        Set<String> out = new HashSet<>(outputParams);
        for (int i = 0; i < ensures.size(); i++) {
            String s = ensures.get(i);
            int eq = s.indexOf(" == ");
            // Forma simples v == E (Assignement_Sub): a LHS é exatamente um parâmetro de saída
            boolean handled = false;
            if (eq >= 0) {
                String lhs = s.substring(0, eq).trim();
                if (out.contains(lhs) && !lhs.startsWith("*")) {
                    ensures.set(i, "*" + lhs + " == " + s.substring(eq + 4));
                    handled = true;
                }
            }
            if (!handled) {
                // Predicado geral (Becomes_Such_That): substitui toda ocorrência word-boundary do parâmetro
                for (String param : out) {
                    s = s.replaceAll(
                            "(?<![\\w*])" + java.util.regex.Pattern.quote(param) + "(?!\\w)",
                            "*" + param);
                }
                ensures.set(i, s);
            }
        }
    }

    /**
     * Saída C {@code bool}/{@code _Bool} vs variável lógica {@code integer} (0/1): evita mistura bool/int no WP.
     */
    private static void rewriteEnsuresBoolOutputEquality(
            List<String> ensures, List<String> outputParams, Element operation, BxmlTranslateContext ctx) {
        if (ensures == null || ensures.isEmpty() || outputParams == null || outputParams.isEmpty()) {
            return;
        }
        Set<String> boolOut = boolOutputParameterNames(operation, ctx);
        if (boolOut.isEmpty()) {
            return;
        }
        for (int i = 0; i < ensures.size(); i++) {
            String s = ensures.get(i);
            if (s == null || s.isBlank()) {
                continue;
            }
            int eq = s.indexOf(" == ");
            if (eq < 0) {
                continue;
            }
            String lhs = s.substring(0, eq).trim();
            if (!lhs.startsWith("*")) {
                continue;
            }
            String param = lhs.substring(1).trim();
            if (!boolOut.contains(param)) {
                continue;
            }
            String rhs = s.substring(eq + 4).trim();
            ensures.set(i, "(integer)(*" + param + " != 0) == " + rhs);
        }
    }

    private static Set<String> functionTypedOutputParamNames(Element operation, BxmlTranslateContext ctx) {
        Set<String> out = new HashSet<>();
        Element outEl = BxmlDomUtils.firstChildElement(operation, "Output_Parameters");
        if (outEl == null || ctx == null) return out;
        NodeList ch = outEl.getChildNodes();
        for (int i = 0; i < ch.getLength(); i++) {
            Node n = ch.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            Element e = (Element) n;
            if (!"Id".equals(e.getLocalName())) continue;
            String name = e.getAttribute("value");
            if (name == null || name.isBlank()) continue;
            String trAttr = e.getAttribute("typref");
            if (trAttr == null || trAttr.isBlank()) continue;
            try {
                String rawType = ctx.types().rawTypeOf(e);
                // POW(X*Y) representa uma função ou relação B → output é array em C
                if (rawType != null && rawType.startsWith("POW(") && rawType.contains("*")) {
                    out.add(name.trim());
                }
            } catch (NumberFormatException ignored) {
                // skip
            }
        }
        return out;
    }

    private static void removeEnsuresForFunctionTypedOutputs(
            List<String> ensures, Set<String> funcTypedOutputs) {
        if (ensures == null || ensures.isEmpty() || funcTypedOutputs == null || funcTypedOutputs.isEmpty()) {
            return;
        }
        ensures.removeIf(e -> {
            if (e == null) return false;
            int eq = e.indexOf(" == ");
            if (eq < 0) return false;
            String lhs = e.substring(0, eq).trim();
            // *p == E ou p == E (a saída do tipo função não recebe mais o * em applyStarPrefixToEnsures)
            return funcTypedOutputs.contains(lhs.startsWith("*") ? lhs.substring(1).trim() : lhs);
        });
    }

    /**
     * Ensures que cita uma saída do tipo função (array C): com o limite conhecido, {@code
     * function_apply(p, X)} e {@code dom(p)} viram {@code array_to_function_*((T*)(p), n)}, como no
     * invariante de laço (Biblioteca copiesQuery: cc := %cc.(cc : COPY | bool(...))). Sem limite,
     * ou se p ainda aparecer cru, a cláusula sai (como antes) com AVISO.
     */
    private static void rewriteEnsuresForFunctionTypedOutputs(
            List<String> ensures, Set<String> funcTypedOutputs, Map<String, String> bounds,
            Set<String> boolArrayOutputs, String funcName) {
        if (ensures == null || ensures.isEmpty() || funcTypedOutputs == null || funcTypedOutputs.isEmpty()) {
            return;
        }
        for (int i = 0; i < ensures.size(); i++) {
            String e = ensures.get(i);
            Set<String> cited = new LinkedHashSet<>();
            for (String p : funcTypedOutputs) {
                if (Pattern.compile("(?<![\\w*])" + Pattern.quote(p) + "(?!\\w)").matcher(e).find()) {
                    cited.add(p);
                }
            }
            if (cited.isEmpty()) continue;
            boolean bounded = cited.stream().allMatch(p -> bounds != null && bounds.get(p) != null
                    && !bounds.get(p).isBlank());
            String w = bounded ? wrapArrayOutputFunctionApply(e, cited, bounds, boolArrayOutputs) : e;
            String rest = w;
            for (String p : cited) {
                rest = rest.replace("(" + p + "), (", "(#), (");
            }
            String unwrapped = rest;
            boolean raw = cited.stream().anyMatch(p ->
                    Pattern.compile("(?<![\\w*])" + Pattern.quote(p) + "(?!\\w)").matcher(unwrapped).find());
            if (!bounded || raw) {
                System.err.println("[B2ACSL] AVISO: " + funcName + ": ensures sobre a saida array "
                        + cited + " nao traduzido" + (bounded ? "" : " (limite do array desconhecido)"));
                ensures.remove(i);
                i--;
            } else {
                ensures.set(i, w);
            }
        }
    }

    private static List<BxmlLoopTranslator.LoopContract> rewriteLoopsForFunctionTypedOutputs(
            List<BxmlLoopTranslator.LoopContract> loops,
            Set<String> funcTypedOutputs,
            Map<String, String> bounds,
            Set<String> boolArrayOutputs) {
        List<BxmlLoopTranslator.LoopContract> result = new ArrayList<>();
        for (BxmlLoopTranslator.LoopContract lc : loops) {
            List<String> inv = lc.invariant().stream()
                    .map(s -> wrapArrayOutputFunctionApply(s, funcTypedOutputs, bounds, boolArrayOutputs))
                    .toList();
            String upperBound = extractLoopUpperBound(lc.variant(), lc.assigns(), funcTypedOutputs);
            List<String> newAssigns = new ArrayList<>();
            for (String a : lc.assigns()) {
                if (funcTypedOutputs.contains(a)) {
                    if (upperBound != null) {
                        newAssigns.add(a + "[0.." + upperBound + "]");
                    } else {
                        newAssigns.add(a + "[..]");
                    }
                } else {
                    newAssigns.add(a);
                }
            }
            result.add(lc.withInvariantAndAssigns(inv, newAssigns));
        }
        return List.copyOf(result);
    }

    /**
     * Para cada saída array-backed atribuída num laço, o limite superior do seu domínio (mesma
     * extração usada por {@link #rewriteLoopsForFunctionTypedOutputs}), usado para o {@code
     * requires \valid(p + (0 .. bound))} e o {@code assigns *(p + (0 .. bound))} ao nível da função
     * — sem isto, {@code \valid(p)}/{@code p[..]} só garantem {@code *p} e o Frama-C pode reduzir o
     * {@code assigns} ao reimprimir o merge, deixando {@code p[1..N-1]} sem cobertura de validade.
     */
    private static Map<String, String> extractFunctionTypedOutputBounds(
            List<BxmlLoopTranslator.LoopContract> loops, Set<String> funcTypedOutputs) {
        Map<String, String> out = new LinkedHashMap<>();
        if (loops == null || loops.isEmpty() || funcTypedOutputs == null || funcTypedOutputs.isEmpty()) {
            return out;
        }
        for (BxmlLoopTranslator.LoopContract lc : loops) {
            String upperBound = extractLoopUpperBound(lc.variant(), lc.assigns(), funcTypedOutputs);
            if (upperBound == null) {
                continue;
            }
            for (String a : lc.assigns()) {
                if (funcTypedOutputs.contains(a)) {
                    out.putIfAbsent(a, upperBound);
                }
            }
        }
        return out;
    }

    /**
     * Tenta extrair o limite superior do loop a partir da expressão do variante.
     * Para variantes da forma {@code (UPPER - counter + 1)} ou {@code (UPPER - counter)},
     * retorna {@code UPPER} como string ACSL.
     */
    private static String extractLoopUpperBound(String variant, List<String> assigns,
            Set<String> funcTypedOutputs) {
        if (variant == null || variant.isBlank()) return null;
        // Loop counter: assign that is not a function-typed output
        String counter = assigns.stream()
                .filter(a -> !funcTypedOutputs.contains(a))
                .findFirst()
                .orElse(null);
        if (counter == null) return null;
        // Match pattern: WORD - counter (anywhere in the variant)
        Pattern p = Pattern.compile("(\\w+)\\s*-\\s*" + Pattern.quote(counter));
        Matcher m = p.matcher(variant);
        if (m.find()) return m.group(1);
        return null;
    }

    /**
     * {@code function_apply(p, X)} de uma saída array no invariante de laço: com o limite conhecido,
     * {@code function_apply(array_to_function_bool((_Bool*)(p), (N - (0) + 1)), X)}, a forma das
     * entradas array e do rules (Biblioteca copiesQuery: antes {@code cc[jj] != 0}); sem limite, a
     * indexação direta de {@link #rewriteArrayOutputFunctionApply}.
     */
    private static String wrapArrayOutputFunctionApply(
            String s, Set<String> params, Map<String, String> bounds, Set<String> boolArrayOutputs) {
        if (s == null || s.isBlank() || params == null || params.isEmpty()) return s;
        for (String p : params) {
            String bound = bounds == null ? null : bounds.get(p);
            if (bound == null || bound.isBlank()) {
                s = rewriteArrayOutputFunctionApply(s, Set.of(p));
                continue;
            }
            boolean bool = boolArrayOutputs != null && boolArrayOutputs.contains(p);
            String fn = bool ? "array_to_function_bool" : "array_to_function_int";
            String wrapped = fn + "((" + (bool ? "_Bool" : "int") + "*)(" + p + "), (" + bound + " - (0) + 1))";
            s = s.replaceAll(
                    "function_apply\\(" + Pattern.quote(p) + "\\s*,",
                    Matcher.quoteReplacement("function_apply(" + wrapped + ","));
            s = s.replaceAll(
                    "dom\\(" + Pattern.quote(p) + "\\)",
                    Matcher.quoteReplacement("dom(" + wrapped + ")"));
        }
        return s;
    }

    /** Saídas array de booleanos ({@code POW(..*BOOL)}): array_to_function_bool. */
    private static Set<String> boolArrayOutputNames(Element operation, BxmlTranslateContext ctx) {
        Set<String> out = new HashSet<>();
        Element outEl = BxmlDomUtils.firstChildElement(operation, "Output_Parameters");
        if (outEl == null || ctx == null) return out;
        for (Node n = outEl.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (!(n instanceof Element e) || !"Id".equals(e.getLocalName())) continue;
            String tr = e.getAttribute("typref");
            if (tr == null || tr.isBlank()) continue;
            try {
                String raw = ctx.types().rawTypeOf(e);
                if (raw != null && raw.startsWith("POW(") && raw.replace(" ", "").endsWith("*BOOL)")) {
                    out.add(e.getAttribute("value").trim());
                }
            } catch (NumberFormatException ignored) {
                // typref não numérico: não é array de booleanos conhecido
            }
        }
        return out;
    }

    private static String rewriteArrayOutputFunctionApply(String s, Set<String> params) {
        if (s == null || s.isBlank() || params == null || params.isEmpty()) return s;
        for (String p : params) {
            String q = Pattern.quote(p);
            // function_apply(p, X) == \true  →  p[X] != 0
            s = s.replaceAll("function_apply\\(" + q + ",\\s*([^)]+)\\)\\s*==\\s*\\\\true",
                    p + "[$1] != 0");
            // function_apply(p, X) == \false  →  p[X] == 0
            s = s.replaceAll("function_apply\\(" + q + ",\\s*([^)]+)\\)\\s*==\\s*\\\\false",
                    p + "[$1] == 0");
            // remaining function_apply(p, X)  →  p[X]
            s = s.replaceAll("function_apply\\(" + q + ",\\s*([^)]+)\\)", p + "[$1]");
        }
        return s;
    }

    private static Set<String> boolOutputParameterNames(Element operation, BxmlTranslateContext ctx) {
        Set<String> out = new HashSet<>();
        Element outEl = BxmlDomUtils.firstChildElement(operation, "Output_Parameters");
        if (outEl == null || ctx == null) {
            return out;
        }
        NodeList ch = outEl.getChildNodes();
        for (int i = 0; i < ch.getLength(); i++) {
            Node n = ch.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) {
                continue;
            }
            Element e = (Element) n;
            if (!"Id".equals(e.getLocalName())) {
                continue;
            }
            String name = e.getAttribute("value");
            if (name == null || name.isBlank()) {
                continue;
            }
            String trAttr = e.getAttribute("typref");
            if (trAttr.isBlank()) {
                continue;
            }
            try {
                if ("BOOL".equals(ctx.types().rawTypeOf(e))) {
                    out.add(name.trim());
                }
            } catch (NumberFormatException ignored) {
                // skip
            }
        }
        return out;
    }

    private static String sanitize(String name) {
        return name.replace('-', '_');
    }

    private static boolean isBodyPureSkip(Element body) {
        if (body == null) return false;
        Element sub = firstNonAttrChild(body);
        while (sub != null && "Bloc_Sub".equals(sub.getLocalName())) {
            sub = firstNonAttrChild(sub);
        }
        return sub != null && "Skip".equals(sub.getLocalName());
    }

    private static Element firstNonAttrChild(Element parent) {
        if (parent == null) return null;
        NodeList nl = parent.getChildNodes();
        for (int i = 0; i < nl.getLength(); i++) {
            Node n = nl.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            Element e = (Element) n;
            if (!"Attr".equals(e.getLocalName())) return e;
        }
        return null;
    }

    private static List<String> collectAssignsFromOperationCalls(
            Element implOp, Map<String, List<String>> importedOpAssigns) {
        Element body = BxmlDomUtils.firstChildElement(implOp, "Body");
        if (body == null) return List.of();
        Set<String> calledOps = new LinkedHashSet<>();
        collectOperationCallNames(body, calledOps);
        List<String> result = new ArrayList<>();
        for (String opName : calledOps) {
            List<String> assigns = importedOpAssigns.get(opName);
            if (assigns != null) result.addAll(assigns);
        }
        return result;
    }

    private static void collectOperationCallNames(Element sub, Set<String> out) {
        if (sub == null) return;
        if ("Operation_Call".equals(sub.getLocalName())) {
            Element nameEl = BxmlDomUtils.firstChildElement(sub, "Name");
            if (nameEl != null) {
                Element idEl = BxmlDomUtils.firstChildElement(nameEl, "Id");
                if (idEl != null) {
                    String v = idEl.getAttribute("value");
                    if (v != null && !v.isBlank()) out.add(v.trim());
                }
            }
            return;
        }
        NodeList nl = sub.getChildNodes();
        for (int i = 0; i < nl.getLength(); i++) {
            Node n = nl.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            Element ch = (Element) n;
            if (!"Attr".equals(ch.getLocalName())) collectOperationCallNames(ch, out);
        }
    }

    /** Verifica recursivamente se {@code el} contém algum {@code Becomes_In} (B: {@code v :: S}). */
    private static boolean bodyHasBecomesIn(Element el) {
        if (el == null) return false;
        if ("Becomes_In".equals(el.getLocalName())) return true;
        NodeList nl = el.getChildNodes();
        for (int i = 0; i < nl.getLength(); i++) {
            Node n = nl.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            if (bodyHasBecomesIn((Element) n)) return true;
        }
        return false;
    }

    /**
     * Parâmetros de saída em C são ponteiros: {@code ret : S} no B traduz-se para
     * {@code belongs(*ret, BOOL)} ou {@code belongs((integer)*ret, S)} nos {@code requires}.
     *
     * <p>SEM âncoras {@code ^}/{@code $} (ao contrário da versão anterior): uma precondição B com
     * vários conjuntos {@code &} (ex.: {@code get_stdlib_CRC16Polynom3D65}'s 7 conjuntos, incluindo
     * {@code po : uint16_t}) chega aqui como UMA ÚNICA string {@code requires} (ver {@link
     * BxmlPredicateToAcsl#translatePredicateBlock}, que junta a árvore inteira com {@code &&} —
     * distinto de {@code translateInvariantConjuncts}, que achataria em entradas separadas). Uma
     * âncora exigia que a string INTEIRA fosse só {@code belongs(param, S)}; com {@code po : uint16_t}
     * embutido no MEIO de uma string maior, o {@code matches()} nunca disparava e {@code po} ficava
     * sem desreferenciar — "incompatible types integer and uint16_t *" no {@code -acsl-import}
     * (parâmetros de saída simples, com precondição de 1 conjunto só, já funcionavam antes).
     * {@code [^()]+} (não {@code [^)]+}) evita consumir um {@code (} de outra chamada adjacente na
     * mesma string (ex. {@code is_total_function(array_to_function_int(...), ...)}) — se o 2º
     * argumento tiver parênteses próprios, esta ocorrência simplesmente não casa (degrada para "não
     * reescreve", nunca para uma reescrita errada).
     */
    private static final Pattern REQUIRES_BELONGS =
            Pattern.compile(
                    "belongs\\s*\\(\\s*(?:\\(integer\\)\\s*)?([A-Za-z_]\\w*)\\s*,\\s*([^()]+?)\\s*\\)");

    private static void rewriteRequiresForOutputParameters(
            List<String> requires, List<String> outputParams) {
        if (requires == null || requires.isEmpty() || outputParams == null || outputParams.isEmpty()) {
            return;
        }
        Set<String> out = new HashSet<>(outputParams);
        for (int i = 0; i < requires.size(); i++) {
            String req = requires.get(i);
            if (req == null || req.isBlank()) {
                continue;
            }
            Matcher m = REQUIRES_BELONGS.matcher(req);
            StringBuilder rewritten = new StringBuilder();
            boolean changed = false;
            while (m.find()) {
                String var = m.group(1).trim();
                String set = m.group(2).trim();
                if (!out.contains(var)) {
                    continue;
                }
                changed = true;
                // *p sem cast (int, enum ou _Bool): no belongs o Frama-C promove o valor C, como
                // no rules
                m.appendReplacement(
                        rewritten, Matcher.quoteReplacement("belongs(*" + var + ", " + set + ")"));
            }
            if (!changed) {
                continue;
            }
            m.appendTail(rewritten);
            requires.set(i, rewritten.toString());
        }
    }

    /**
     * Comprimento e tipo do codomínio de um parâmetro array-backed ({@code xx : A --> B} na
     * precondição): {@code array_to_function_bool} quando {@code B} é {@code BOOL}, senão
     * {@code array_to_function_int}.
     */
    /**
     * Visibilidade de pacote: também usada por {@link BxmlSetsTranslator#collectMachineTextForIncludeScan}
     * para reproduzir a mesma reescrita {@code array_to_function_*(...)} na varredura de símbolos de
     * includes quando o {@code .acsl} real da máquina dependente ainda não foi gerado.
     */
    record ArrayFunctionParamInfo(String lengthExpr, boolean boolCodomain) {
        String functionName() {
            return boolCodomain ? "array_to_function_bool" : "array_to_function_int";
        }

        /**
         * {@code array_to_function_int}/{@code _bool} exigem exatamente {@code int *}/{@code _Bool *}
         * (ver assinatura em {@code function_functions/array_to_function_int.acsl}/{@code _bool.acsl})
         * — um parâmetro C de outro tipo inteiro (ex.: {@code uint8_t *p_trame}, domínio B
         * {@code uint8_t}) precisa deste cast explícito, senão o {@code -acsl-import} rejeita com
         * "invalid implicit conversion from 'uint8_t *' to 'int *'". Mesmo cast já usado (sem este
         * bug) no caminho de VARIÁVEIS concretas array-backed (ver {@code MachineAxiomaticBlockFormatter},
         * ex. {@code array_to_function_int((int*)(Customer__limit), ...)}) — faltava só aqui, no
         * caminho de PARÂMETROS de operação.
         */
        String castType() {
            return boolCodomain ? "_Bool" : "int";
        }
    }

    /**
     * Em operações cuja entrada concreta é array/pointer representando função total em B
     * ({@code xx : A --> B}), reescreve chamadas de contrato que esperam {@code Function_int_int}
     * para usar {@code array_to_function_int(xx, len)}/{@code array_to_function_bool(xx, len)}.
     */
    /**
     * Reescreve em {@code strings} todas as ocorrências de parâmetros array-backed ({@code param}
     * como palavra isolada) para {@code array_to_function_int(param, len)}/{@code
     * array_to_function_bool(param, len)}. Não re-envolve se já está dentro de {@code
     * array_to_function_int(}/{@code array_to_function_bool(}.
     */
    static void rewriteAcslListForArrayBackedParams(
            List<String> strings, Map<String, ArrayFunctionParamInfo> infoByParam) {
        if (strings == null || strings.isEmpty() || infoByParam == null || infoByParam.isEmpty()) {
            return;
        }
        for (int i = 0; i < strings.size(); i++) {
            strings.set(i, rewriteAcslStringForArrayBackedParams(strings.get(i), infoByParam));
        }
    }

    static String rewriteAcslStringForArrayBackedParams(
            String s, Map<String, ArrayFunctionParamInfo> infoByParam) {
        if (s == null || s.isBlank() || infoByParam == null || infoByParam.isEmpty()) return s;
        for (Map.Entry<String, ArrayFunctionParamInfo> e : infoByParam.entrySet()) {
            String p = e.getKey();
            ArrayFunctionParamInfo info = e.getValue();
            String fn = info.functionName();
            // Substitui ocorrências isoladas de p que não estejam já dentro de array_to_function_*(
            // Cast (int*)/(_Bool*) explícito: p pode ser um tipo inteiro C mais estreito que "int"
            // (ex.: uint8_t *p_trame, domínio B uint8_t) — sem o cast, "invalid implicit conversion
            // from 'uint8_t *' to 'int *'" no -acsl-import (mesmo cast já usado no caminho de
            // variáveis concretas array-backed, ver ArrayFunctionParamInfo#castType).
            s = s.replaceAll(
                    "(?<!array_to_function_int\\()(?<!array_to_function_bool\\()\\b" + Pattern.quote(p) + "\\b",
                    fn + "((" + info.castType() + "*)(" + p + "), " + info.lengthExpr() + ")");
        }
        return s;
    }

    static Map<String, ArrayFunctionParamInfo> inferArrayFunctionParamLengths(
            Element operation, BxmlTranslateContext ctx) {
        Map<String, ArrayFunctionParamInfo> out = new LinkedHashMap<>();
        Element pre = BxmlDomUtils.firstChildElement(operation, "Precondition");
        if (pre == null) {
            return out;
        }
        collectArrayFunctionParamLengths(pre, ctx, out);
        return out;
    }

    private static void collectArrayFunctionParamLengths(
            Element pred, BxmlTranslateContext ctx, Map<String, ArrayFunctionParamInfo> out) {
        if (pred == null || ctx == null) {
            return;
        }
        String ln = pred.getLocalName();
        if ("Exp_Comparison".equals(ln)) {
            String op = pred.getAttribute("op");
            if (":".equals(op == null ? "" : op.trim())) {
                Element[] pair = BxmlExpressionToAcsl.twoDirectExpChildren(pred);
                if (pair[0] != null
                        && "Id".equals(pair[0].getLocalName())
                        && pair[1] != null
                        && BxmlExpressionToAcsl.isFunctionArrowType(pair[1])) {
                    String p = pair[0].getAttribute("value");
                    String len = arrayDomainCardinalityAcsl(pair[1], ctx);
                    if (p != null && !p.isBlank() && len != null && !len.isBlank()) {
                        out.put(p.trim(), new ArrayFunctionParamInfo(len, arrowCodomainIsBool(pair[1])));
                    }
                }
            }
        }
        NodeList nl = pred.getChildNodes();
        for (int i = 0; i < nl.getLength(); i++) {
            Node n = nl.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            Element ch = (Element) n;
            if ("Attr".equals(ch.getLocalName())) continue;
            collectArrayFunctionParamLengths(ch, ctx, out);
        }
    }

    /** Verdadeiro se o codomínio da seta {@code -->} for {@code BOOL}. */
    private static boolean arrowCodomainIsBool(Element arrowEl) {
        if (arrowEl == null) return false;
        Element[] domRng = BxmlExpressionToAcsl.twoDirectExpChildren(arrowEl);
        if (domRng[1] == null) return false;
        Element codomain = domRng[1];
        return "Id".equals(codomain.getLocalName()) && "BOOL".equals(codomain.getAttribute("value"));
    }

    private static String arrayDomainCardinalityAcsl(Element arrowEl, BxmlTranslateContext ctx) {
        Element[] domRng = BxmlExpressionToAcsl.twoDirectExpChildren(arrowEl);
        if (domRng[0] == null) {
            return null;
        }
        Element domain = domRng[0];
        if (!BxmlExpressionToAcsl.isIntervalBinaryExp(domain)) {
            return null;
        }
        Element[] lr = BxmlExpressionToAcsl.twoDirectExpChildren(domain);
        if (lr[0] == null || lr[1] == null) {
            return null;
        }
        String low = BxmlExpressionToAcsl.translate(lr[0], ctx).trim();
        String high = BxmlExpressionToAcsl.translate(lr[1], ctx).trim();
        if (low.isBlank() || high.isBlank()) {
            return null;
        }
        return "(" + high + " - (" + low + ") + 1)";
    }

    public record OperationAcsl(
            String functionName,
            List<String> requires,
            List<String> ensures,
            /** Parâmetros de saída B (sem {@code *}); viram {@code assigns *nome}. */
            List<String> outputParameters,
            /** Subconjunto de {@code outputParameters} cujo tipo B é função/relação (POW(X*Y)); viram {@code assigns nome[..]}. */
            Set<String> functionTypedOutputParameters,
            /**
             * Para cada nome em {@code functionTypedOutputParameters} com limite superior conhecido
             * (derivado do laço da implementação, ex. {@code "MAX_COPY"}), o {@code requires}/{@code
             * assigns} usa {@code p + (0 .. bound)} em vez de {@code \valid(p)}/{@code p[..]} — que só
             * cobrem {@code *p} e podem ser reduzidos pelo Frama-C ao reimprimir o merge.
             */
            Map<String, String> functionTypedOutputBounds,
            /** Vazio se a operação for pura face às variáveis abstratas; senão slug para {@code ghost__<slug>(…)}. */
            String ghostBehaviorSlug,
            /** Nomes dos parâmetros de entrada para o {@code assert ghost__…}; ordem do BXML. */
            List<String> ghostBehaviorInputNames,
            /**
             * Sufixos {@code v} para {@code ensures dummy_ghost_<v>;} (operações não puras ghost); vazio se pura.
             */
            List<String> dummyGhostEnsureVarNames,
            /**
             * {@code assigns Raiz__v} para variáveis concretas ligadas por refinamento quando a operação
             * ghost altera a abstrata (omitidas se já redundantes).
             */
            List<String> connectionConcreteAssigns,
            List<BxmlLoopTranslator.LoopContract> loops,
            /** Verdadeiro quando o corpo da operação é somente {@code skip}. */
            boolean skipBody,
            /**
             * Chamada ghost no início da função ({@code at 1:}) em vez do {@code return}: o ghost lê o
             * valor de entrada de uma variável real que o C altera (ver {@link GhostStateClauses}).
             */
            boolean ghostCallAtEntry) {

        public OperationAcsl {
            functionTypedOutputParameters =
                    functionTypedOutputParameters == null ? Set.of() : Set.copyOf(functionTypedOutputParameters);
            functionTypedOutputBounds =
                    functionTypedOutputBounds == null ? Map.of() : Map.copyOf(functionTypedOutputBounds);
            dummyGhostEnsureVarNames =
                    dummyGhostEnsureVarNames == null ? List.of() : List.copyOf(dummyGhostEnsureVarNames);
            connectionConcreteAssigns =
                    connectionConcreteAssigns == null ? List.of() : List.copyOf(connectionConcreteAssigns);
            loops = loops == null ? List.of() : List.copyOf(loops);
        }

        public OperationAcsl(
                String functionName,
                List<String> requires,
                List<String> ensures,
                List<String> outputParameters,
                String ghostBehaviorSlug,
                List<String> ghostBehaviorInputNames,
                List<String> dummyGhostEnsureVarNames,
                List<String> connectionConcreteAssigns) {
            this(
                    functionName,
                    requires,
                    ensures,
                    outputParameters,
                    Set.of(),
                    Map.of(),
                    ghostBehaviorSlug,
                    ghostBehaviorInputNames,
                    dummyGhostEnsureVarNames,
                    connectionConcreteAssigns,
                    List.of(),
                    false,
                    false);
        }

        /** Mesmo esquema que {@link com.example.bxml.InitialisationAcsl#toContractText()}. */
        public String toContractSketch() {
            // PRE ... THEN skip END também tem contrato completo (tipagem da PRE, invariantes,
            // assigns \nothing), como no rules; antes saía só "requires \true; ensures \true;" e
            // sem assigns o chamador perdia o frame (safetyflasher printDebugMessage, flash).
            StringBuilder sb = new StringBuilder();
            sb.append("function ").append(functionName).append(":\n");
            sb.append("contract:    \n");
            for (String r : requires) {
                sb.append("    requires  ").append(r).append(";\n");
            }
            for (String e : ensures) {
                sb.append("    ensures  ").append(e).append(";\n");
            }
            for (String v : dummyGhostEnsureVarNames) {
                sb.append("    ensures  dummy_ghost_").append(v).append(";\n");
            }
            if (ensures.isEmpty() && dummyGhostEnsureVarNames.isEmpty()) {
                sb.append("    ensures \\true;\n");
            }
            boolean hasAssigns = false;
            for (String p : outputParameters) {
                if (functionTypedOutputParameters.contains(p)) {
                    String bound = functionTypedOutputBounds.get(p);
                    if (bound != null) {
                        sb.append("    assigns *(").append(p).append(" + (0 .. ").append(bound).append("));\n");
                    } else {
                        sb.append("    assigns ").append(p).append("[..];\n");
                    }
                } else {
                    sb.append("    assigns *").append(p).append(";\n");
                }
                hasAssigns = true;
            }
            LinkedHashSet<String> connectionEmitted = new LinkedHashSet<>();
            for (String ca : connectionConcreteAssigns) {
                if (ca == null || ca.isBlank()) {
                    continue;
                }
                if (!connectionEmitted.add(ca)) {
                    continue;
                }
                String clause = "assigns " + ca + ";";
                if (sb.indexOf(clause) >= 0) {
                    continue;
                }
                sb.append("    assigns ").append(ca).append(";\n");
                hasAssigns = true;
            }
            if (!hasAssigns) {
                sb.append("    assigns \\nothing;\n");
            }
            if (ghostBehaviorSlug != null && !ghostBehaviorSlug.isBlank()) {
                sb.append(ghostCallAtEntry ? "    at 1: assert ghost__" : "    at return: assert ghost__")
                        .append(ghostBehaviorSlug);
                if (ghostBehaviorInputNames != null && !ghostBehaviorInputNames.isEmpty()) {
                    sb.append("(").append(String.join(", ", ghostBehaviorInputNames)).append(")");
                }
                sb.append(";\n");
            }
            for (BxmlLoopTranslator.LoopContract loop : loops) {
                if (loop.preformatted() != null) {
                    sb.append(loop.preformatted());
                    continue;
                }
                sb.append("    at loop ").append(loop.index()).append(":\n");
                for (String conjunct : loop.invariant()) {
                    if (conjunct != null && !conjunct.isBlank()) {
                        sb.append("        loop invariant (").append(conjunct).append(");\n");
                    }
                }
                if (!loop.assigns().isEmpty()) {
                    sb.append("        loop assigns ").append(String.join(", ", loop.assigns())).append(";\n");
                }
                if (loop.variant() != null && !loop.variant().isBlank()) {
                    sb.append("        loop variant (").append(loop.variant()).append(");\n");
                }
            }
            return sb.toString();
        }
    }
}
