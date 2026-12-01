package com.example.bxml;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Resolve alvos de {@code assigns} de variáveis concretas ligadas a variáveis abstratas por
 * refinamento — inicialização, operação, e por-laço, incluindo a faixa de índice ({@code [low..high]})
 * quando a variável é array/função total. Extraído de {@code BxmlMachineVariables} (WMC=488, God-class
 * por WMC) por extract-class puro: nenhuma linha de lógica mudou, só o arquivo em que vive.
 */
public final class ConcreteAssignTargetResolver {

    private ConcreteAssignTargetResolver() {}

    /**
     * Alvos {@code Raiz__c} para {@code assigns} quando uma operação na abstrata altera variáveis em
     * {@code assignedAbstractNames}: propaga-se a ligação ao longo da cadeia fundida (refinamento →
     * implementação) e escolhem-se variáveis concretas cujo invariante referencia nomes já ligados.
     */
    public static List<String> listConcreteAssignTargetsForAbstractMutation(
            String rootAbstractMachineName,
            Element rootMachine,
            List<Element> mergedOrdered,
            Set<String> assignedAbstractNames,
            Map<String, String> gluing,
            BxmlTranslateContext ctx) {
        return listConcreteAssignTargetsForAbstractMutation(
                rootAbstractMachineName, rootMachine, mergedOrdered, assignedAbstractNames, gluing,
                ctx, null);
    }

    public static List<String> listConcreteAssignTargetsForAbstractMutation(
            String rootAbstractMachineName,
            Element rootMachine,
            List<Element> mergedOrdered,
            Set<String> assignedAbstractNames,
            Map<String, String> gluing,
            BxmlTranslateContext ctx,
            Path bxmlDirectory) {
        return listConcreteAssignTargetsForAbstractMutation(
                rootAbstractMachineName, rootMachine, mergedOrdered, assignedAbstractNames, gluing,
                ctx, bxmlDirectory, null);
    }

    /**
     * Como acima; com {@code opName}, as variáveis concretas da implementação são as que o corpo da
     * operação {@code opName} na implementação escreve (e as operações locais que ela chama), como o
     * frame do rules — sem ele (ou sem a operação na implementação), as citadas no invariante.
     */
    public static List<String> listConcreteAssignTargetsForAbstractMutation(
            String rootAbstractMachineName,
            Element rootMachine,
            List<Element> mergedOrdered,
            Set<String> assignedAbstractNames,
            Map<String, String> gluing,
            BxmlTranslateContext ctx,
            Path bxmlDirectory,
            String opName) {
        if (rootAbstractMachineName == null
                || rootAbstractMachineName.isBlank()
                || rootMachine == null
                || mergedOrdered == null
                || mergedOrdered.isEmpty()
                || assignedAbstractNames == null
                || assignedAbstractNames.isEmpty()) {
            return List.of();
        }
        Map<String, String> g = gluing == null ? Map.of() : gluing;
        Set<String> linked = new LinkedHashSet<>(assignedAbstractNames);
        Element prev = rootMachine;
        LinkedHashSet<String> targets = new LinkedHashSet<>();
        for (Element mel : mergedOrdered) {
            if (BxmlMachineVariables.isRefinementMachine(mel)) {
                for (String refined : BxmlConnectionAcsl.introducedStateVariableIds(mel)) {
                    Optional<String> abs =
                            BxmlConnectionAcsl.linkingAbstractVariableName(prev, mel, refined, g);
                    if (abs.isPresent() && linked.contains(abs.get())) {
                        linked.add(refined);
                    }
                }
                prev = mel;
            } else if (BxmlMachineVariables.isImplementationMachine(mel)) {
                List<String> introduced = BxmlConnectionAcsl.introducedStateVariableIds(mel);
                // As que a operação da implementação escreve (Biblioteca.addCopy não ganha mais
                // books_i, lunh acs_empile_num sum_now/sum_next); sem a operação, as do invariante.
                Set<String> related = implementationWrittenVariables(mel, opName, introduced);
                if (related == null) {
                    Set<String> invIds = BxmlConnectionAcsl.invariantReferencedIdentifiers(mel);
                    related = Collections.disjoint(invIds, linked) ? Set.of() : invIds;
                }
                if (!related.isEmpty()) {
                    for (String c : introduced) {
                        if (related.contains(c)) {
                            String base = rootAbstractMachineName.trim() + "__" + c;
                            String ranged =
                                    implementationAssignTargetWithRange(
                                            base, c, mel, ctx, bxmlDirectory);
                            targets.add(ranged == null ? base : ranged);
                        }
                    }
                }
                prev = mel;
            } else {
                prev = mel;
            }
        }
        return new ArrayList<>(targets);
    }

    /**
     * Alvos {@code Raiz__v} da implementação para variáveis abstratas atribuídas na operação (modo
     * directo, sem invariante na implementação).
     */
    public static List<String> listImplementationAssignTargetsForAbstractVariables(
            String abstractMachineName,
            List<Element> mergedMachineElements,
            Set<String> abstractVariableNames,
            BxmlTranslateContext ctx) {
        if (abstractMachineName == null
                || abstractMachineName.isBlank()
                || abstractVariableNames == null
                || abstractVariableNames.isEmpty()) {
            return List.of();
        }
        String prefix = abstractMachineName.trim() + "__";
        List<String> out = new ArrayList<>();
        for (String target :
                listImplementationAssignTargets(abstractMachineName, mergedMachineElements, ctx)) {
            if (target == null || !target.startsWith(prefix)) {
                continue;
            }
            String var = target.substring(prefix.length());
            int bracket = var.indexOf('[');
            if (bracket >= 0) {
                var = var.substring(0, bracket);
            }
            if (abstractVariableNames.contains(var)) {
                out.add(target);
            }
        }
        return out;
    }

    /**
     * Alvos {@code Raiz__v} para {@code assigns} na inicialização quando a implementação fundida não
     * declara variáveis e reutiliza o estado da abstração ligado ao C ({@code logic v = Raiz__v;}).
     */
    public static List<String> listLinkedConcreteAssignTargetsForInitialisation(
            String abstractMachineName,
            Element abstractMachineEl,
            List<Element> mergedMachineElements) {
        return listLinkedConcreteAssignTargetsForInitialisation(
                abstractMachineName, abstractMachineEl, mergedMachineElements, null);
    }

    public static List<String> listLinkedConcreteAssignTargetsForInitialisation(
            String abstractMachineName,
            Element abstractMachineEl,
            List<Element> mergedMachineElements,
            BxmlTranslateContext ctx) {
        return listLinkedConcreteAssignTargetsForInitialisation(
                abstractMachineName, abstractMachineEl, mergedMachineElements, ctx, Map.of());
    }

    public static List<String> listLinkedConcreteAssignTargetsForInitialisation(
            String abstractMachineName,
            Element abstractMachineEl,
            List<Element> mergedMachineElements,
            BxmlTranslateContext ctx,
            Map<String, String> varRhsOverrides) {
        // Duas formas de a máquina abstrata ligar as suas variáveis diretamente ao C, sem camada
        // ghost: uma implementação separada que replica exatamente as variáveis abstratas
        // (anyImplementationUsesAbstractVariablesOnly), OU a máquina abstrata não ter NENHUMA
        // implementação e ligar o seu próprio array C sozinha (abstractMachineIsSelfContainedArrayBacked,
        // ex.: cv_rel, sem _i.bxml separado). Faltava o segundo caso aqui: sem ele,
        // cv_rel__INITIALISATION (que escreve cv_rel__fmap[0..2]) ficava sem nenhum assigns
        // target, caindo no fallback "assigns \nothing" de InitialisationAcsl — contrato UNSOUND
        // (a função escreve memória global que a assinatura diz não escrever).
        if (abstractMachineName == null
                || abstractMachineName.isBlank()
                || abstractMachineEl == null
                || !(BxmlMachineVariables.anyImplementationUsesAbstractVariablesOnly(
                                abstractMachineEl, mergedMachineElements)
                        || BxmlMachineVariables.abstractMachineIsSelfContainedArrayBacked(
                                abstractMachineEl, mergedMachineElements))) {
            return List.of();
        }
        Set<String> declared = BxmlMachineVariables.declaredVariableNames(abstractMachineEl);
        Set<String> assigned =
                GhostContractPredicates.variablesAssignedInInitialisation(
                        abstractMachineEl, declared);
        if (assigned.isEmpty()) {
            return List.of();
        }
        // Skip vars whose C name comes from an imported machine (covered by importedAssigns)
        if (varRhsOverrides != null && !varRhsOverrides.isEmpty()) {
            Set<String> filtered = new LinkedHashSet<>();
            for (String v : assigned) {
                if (v != null && !varRhsOverrides.containsKey(v.trim())) filtered.add(v);
            }
            assigned = filtered;
        }
        if (assigned.isEmpty()) return List.of();
        if (ctx == null) {
            return linkedConcreteAssignTargetsForVariableNames(abstractMachineName, assigned);
        }
        String prefix = abstractMachineName.trim() + "__";
        List<String> out = new ArrayList<>();
        for (String v : assigned) {
            if (v == null || v.isBlank()) continue;
            String base = prefix + v.trim();
            String ranged = implementationAssignTargetWithRange(base, v.trim(), abstractMachineEl, ctx);
            out.add(ranged == null ? base : ranged);
        }
        return out;
    }

    /**
     * Alvos {@code Raiz__v} para {@code assigns} numa operação quando a implementação fundida não
     * declara variáveis e a operação altera variáveis da abstração ligadas ao C.
     */
    public static List<String> listLinkedConcreteAssignTargetsForOperation(
            String abstractMachineName,
            Element abstractMachineEl,
            List<Element> mergedMachineElements,
            Set<String> assignedVariableNames) {
        return listLinkedConcreteAssignTargetsForOperation(
                abstractMachineName, abstractMachineEl, mergedMachineElements, assignedVariableNames, null);
    }

    public static List<String> listLinkedConcreteAssignTargetsForOperation(
            String abstractMachineName,
            Element abstractMachineEl,
            List<Element> mergedMachineElements,
            Set<String> assignedVariableNames,
            BxmlTranslateContext ctx) {
        // Ver o mesmo OR em listLinkedConcreteAssignTargetsForInitialisation: sem
        // abstractMachineIsSelfContainedArrayBacked aqui, uma operação (ex. cv_rel__upd, que
        // escreve cv_rel__fmap[ii]) de uma máquina abstrata sem implementação separada ficava sem
        // assigns target, caindo em "assigns \nothing" — contrato UNSOUND.
        if (abstractMachineName == null
                || abstractMachineName.isBlank()
                || abstractMachineEl == null
                || assignedVariableNames == null
                || assignedVariableNames.isEmpty()
                || !(BxmlMachineVariables.anyImplementationUsesAbstractVariablesOnly(
                                abstractMachineEl, mergedMachineElements)
                        || BxmlMachineVariables.abstractMachineIsSelfContainedArrayBacked(
                                abstractMachineEl, mergedMachineElements))) {
            return List.of();
        }
        Set<String> declared = BxmlMachineVariables.declaredVariableNames(abstractMachineEl);
        Set<String> filtered = new LinkedHashSet<>();
        for (String v : assignedVariableNames) {
            if (v != null && declared.contains(v.trim())) {
                filtered.add(v.trim());
            }
        }
        if (ctx == null) {
            return linkedConcreteAssignTargetsForVariableNames(abstractMachineName, filtered);
        }
        String prefix = abstractMachineName.trim() + "__";
        List<String> out = new ArrayList<>();
        for (String v : filtered) {
            String base = prefix + v;
            String ranged = implementationAssignTargetWithRange(base, v, abstractMachineEl, ctx);
            out.add(ranged == null ? base : ranged);
        }
        return out;
    }

    /**
     * Como {@link #listLinkedConcreteAssignTargetsForOperation(String, Element, List, Set, BxmlTranslateContext)},
     * mas omite variáveis cujo estado C real provém de máquina importada (já cobertas por
     * {@code importedOpAssigns}), conforme indicado pelo mapa {@code varRhsOverrides}.
     */
    public static List<String> listLinkedConcreteAssignTargetsForOperation(
            String abstractMachineName,
            Element abstractMachineEl,
            List<Element> mergedMachineElements,
            Set<String> assignedVariableNames,
            BxmlTranslateContext ctx,
            Map<String, String> varRhsOverrides) {
        if (varRhsOverrides == null || varRhsOverrides.isEmpty()) {
            return listLinkedConcreteAssignTargetsForOperation(
                    abstractMachineName, abstractMachineEl, mergedMachineElements,
                    assignedVariableNames, ctx);
        }
        if (abstractMachineName == null
                || abstractMachineName.isBlank()
                || abstractMachineEl == null
                || assignedVariableNames == null
                || assignedVariableNames.isEmpty()
                || !(BxmlMachineVariables.anyImplementationUsesAbstractVariablesOnly(
                                abstractMachineEl, mergedMachineElements)
                        || BxmlMachineVariables.abstractMachineIsSelfContainedArrayBacked(
                                abstractMachineEl, mergedMachineElements))) {
            return List.of();
        }
        Set<String> declared = BxmlMachineVariables.declaredVariableNames(abstractMachineEl);
        Set<String> filtered = new LinkedHashSet<>();
        for (String v : assignedVariableNames) {
            if (v != null && declared.contains(v.trim()) && !varRhsOverrides.containsKey(v.trim())) {
                filtered.add(v.trim());
            }
        }
        if (filtered.isEmpty()) return List.of();
        if (ctx == null) {
            return linkedConcreteAssignTargetsForVariableNames(abstractMachineName, filtered);
        }
        String prefix = abstractMachineName.trim() + "__";
        List<String> out = new ArrayList<>();
        for (String v : filtered) {
            String base = prefix + v;
            String ranged = implementationAssignTargetWithRange(base, v, abstractMachineEl, ctx);
            out.add(ranged == null ? base : ranged);
        }
        return out;
    }

    private static List<String> linkedConcreteAssignTargetsForVariableNames(
            String abstractMachineName, Set<String> variableNames) {
        if (abstractMachineName == null
                || abstractMachineName.isBlank()
                || variableNames == null
                || variableNames.isEmpty()) {
            return List.of();
        }
        String prefix = abstractMachineName.trim() + "__";
        List<String> out = new ArrayList<>();
        for (String v : variableNames) {
            if (v != null && !v.isBlank()) {
                out.add(prefix + v.trim());
            }
        }
        return out;
    }

    /**
     * Alvos {@code assigns} da inicialização: variáveis concretas da implementação fundida, ou
     * {@code Raiz__v} para variáveis da abstração atribuídas na init quando a implementação não
     * declara estado próprio.
     */
    public static List<String> listInitialisationAssignTargets(
            String abstractMachineName,
            Element abstractMachineEl,
            List<Element> mergedMachineElements,
            BxmlTranslateContext ctx) {
        return listInitialisationAssignTargets(
                abstractMachineName, abstractMachineEl, mergedMachineElements, ctx, Map.of());
    }

    public static List<String> listInitialisationAssignTargets(
            String abstractMachineName,
            Element abstractMachineEl,
            List<Element> mergedMachineElements,
            BxmlTranslateContext ctx,
            Map<String, String> varRhsOverrides) {
        return listInitialisationAssignTargets(
                abstractMachineName, abstractMachineEl, mergedMachineElements, ctx, varRhsOverrides,
                null);
    }

    public static List<String> listInitialisationAssignTargets(
            String abstractMachineName,
            Element abstractMachineEl,
            List<Element> mergedMachineElements,
            BxmlTranslateContext ctx,
            Map<String, String> varRhsOverrides,
            Path bxmlDirectory) {
        List<String> fromImpl =
                listImplementationAssignTargets(
                        abstractMachineName, mergedMachineElements, ctx, bxmlDirectory);
        List<String> base =
                !fromImpl.isEmpty()
                        ? fromImpl
                        : listLinkedConcreteAssignTargetsForInitialisation(
                                abstractMachineName, abstractMachineEl, mergedMachineElements, ctx,
                                varRhsOverrides == null ? Map.of() : varRhsOverrides);
        // CONCRETE_VARIABLES da própria abstração atribuídas na inicialização: são sempre globais
        // C (Raiz__v), mesmo quando a implementação declara variáveis próprias (JogoDados: semente)
        // ou há camada ghost (cv_subst: sq) — antes ficavam fora do assigns.
        Set<String> own = new LinkedHashSet<>(GhostOperationsCiGenerator.listConcreteVariableNames(abstractMachineEl));
        if (varRhsOverrides != null) own.removeAll(varRhsOverrides.keySet());
        Set<String> assignedOwn = GhostContractPredicates.variablesAssignedInInitialisation(abstractMachineEl, own);
        return mergeAssignTargets(
                base,
                ownConcreteAssignTargets(abstractMachineName, abstractMachineEl, assignedOwn, ctx, bxmlDirectory));
    }

    /**
     * Alvos {@code Raiz__v} (com fatia {@code [lo .. hi]} se array) das variáveis {@code names},
     * CONCRETE_VARIABLES de {@code ownerMachineEl}: são sempre variáveis globais C.
     */
    public static List<String> ownConcreteAssignTargets(
            String rootAbstractMachineName, Element ownerMachineEl, Set<String> names,
            BxmlTranslateContext ctx, Path bxmlDirectory) {
        List<String> out = new ArrayList<>();
        if (rootAbstractMachineName == null || rootAbstractMachineName.isBlank() || names == null) {
            return out;
        }
        for (String v : names) {
            if (v == null || v.isBlank()) continue;
            String base = rootAbstractMachineName.trim() + "__" + v.trim();
            String ranged = implementationAssignTargetWithRange(base, v.trim(), ownerMachineEl, ctx, bxmlDirectory);
            out.add(ranged == null ? base : ranged);
        }
        return out;
    }

    /** {@code existing} seguido dos alvos de {@code extra} cuja variável ({@code X__v}, sem a fatia) ainda não está lá. */
    public static List<String> mergeAssignTargets(List<String> existing, List<String> extra) {
        if (extra == null || extra.isEmpty()) return existing;
        Map<String, String> byBase = new java.util.LinkedHashMap<>();
        for (String e : existing) byBase.putIfAbsent(assignTargetBase(e), e);
        for (String x : extra) byBase.putIfAbsent(assignTargetBase(x), x);
        return new ArrayList<>(byBase.values());
    }

    private static String assignTargetBase(String target) {
        int i = target.indexOf('[');
        return (i < 0 ? target : target.substring(0, i)).trim();
    }

    public static List<String> listImplementationAssignTargets(
            String abstractMachineName, List<Element> mergedMachineElements) {
        return listImplementationAssignTargets(abstractMachineName, mergedMachineElements, null);
    }

    /**
     * Como {@link #listImplementationAssignTargets(String, List)}, mas quando a variável concreta
     * é array (domínio de função total com intervalo), gera alvo com fatia ACSL:
     * {@code Raiz__v[low .. high]}.
     */
    public static List<String> listImplementationAssignTargets(
            String abstractMachineName,
            List<Element> mergedMachineElements,
            BxmlTranslateContext ctx) {
        return listImplementationAssignTargets(abstractMachineName, mergedMachineElements, ctx, null);
    }

    public static List<String> listImplementationAssignTargets(
            String abstractMachineName,
            List<Element> mergedMachineElements,
            BxmlTranslateContext ctx,
            Path bxmlDirectory) {
        if (abstractMachineName == null || abstractMachineName.isBlank()) return List.of();
        List<String> out = new ArrayList<>();
        for (Element mel : mergedMachineElements) {
            // CONCRETE_VARIABLES de um refinamento são herdadas pela implementação (P01_Contador:
            // contagem de Contador_r1 -> Contador__contagem): também são alvos, com a faixa do
            // invariante do refinamento que as declara.
            if (!BxmlMachineVariables.isImplementationMachine(mel)
                    && !BxmlMachineVariables.isRefinementMachine(mel)) continue;
            Element concrete = BxmlDomUtils.firstChildElement(mel, "Concrete_Variables");
            if (concrete == null) continue;
            NodeList ch = concrete.getChildNodes();
            for (int i = 0; i < ch.getLength(); i++) {
                Node n = ch.item(i);
                if (n.getNodeType() != Node.ELEMENT_NODE) continue;
                Element e = (Element) n;
                if ("Attr".equals(e.getLocalName())) continue;
                if (!"Id".equals(e.getLocalName())) continue;
                String v = e.getAttribute("value");
                if (v != null && !v.isBlank()) {
                    String base = abstractMachineName + "__" + v;
                    String ranged =
                            implementationAssignTargetWithRange(base, v, mel, ctx, bxmlDirectory);
                    out.add(ranged == null ? base : ranged);
                }
            }
        }
        return out;
    }

    /**
     * Qualifica um nome de variável para uso em {@code loop assigns}: se for uma variável declarada
     * na máquina abstrata, retorna {@code machineName__varName} (com {@code [range]} para arrays);
     * caso contrário (variável local {@code VAR_IN} ou parâmetro de saída), retorna o nome como-está.
     */
    public static String qualifyLoopAssignTarget(
            String varName, String machineName, Element abstractMachineEl, BxmlTranslateContext ctx) {
        return qualifyLoopAssignTarget(varName, machineName, abstractMachineEl, ctx, null);
    }

    /**
     * Como acima, mas com {@code bxmlDirectory}: quando o domínio do array é um conjunto nomeado
     * valorado só numa máquina VISTA (SEES) — ex. {@code PERSON} valorado em {@code ContextI}, visto
     * por {@code RegisterI} — resolve o intervalo exato ({@code low .. high}) em vez de cair para
     * {@code [..]} (correto para WP, mas menos legível que a faixa explícita já usada no {@code
     * assigns} da função).
     */
    public static String qualifyLoopAssignTarget(
            String varName, String machineName, Element abstractMachineEl, BxmlTranslateContext ctx,
            Path bxmlDirectory) {
        return qualifyLoopAssignTarget(varName, machineName, abstractMachineEl, null, ctx, bxmlDirectory);
    }

    /**
     * Como acima, mas também recebe a máquina de IMPLEMENTAÇÃO real ({@link
     * BxmlMachineVariables#enclosingMachineElement}) — necessária para variáveis concretas {@code _i}
     * (ex. {@code player_islands_i}), declaradas SÓ na implementação (a sua {@code Concrete_Variables}
     * própria), nunca em {@code abstractMachineEl}. Sem isto, {@code
     * BxmlMachineVariables.declaredVariableNames(abstractMachineEl)}
     * nunca as contém e o nome sai NÃO-qualificado (sem prefixo {@code machineName__}, sem faixa) —
     * o Frama-C tolera isso (impreciso) para arrays 1D, mas rejeita de vez para 2D genuíno ("not an
     * assignable left value"). {@code implementationMachineEl} também substitui
     * {@code abstractMachineEl} como fonte da faixa ({@link #implementationAssignTargetWithRange}
     * procura o tipo {@code -->} no {@code Invariant} PRÓPRIO do elemento recebido — só a
     * implementação declara o tipo das suas próprias variáveis concretas).
     */
    public static String qualifyLoopAssignTarget(
            String varName, String machineName, Element abstractMachineEl, Element implementationMachineEl,
            BxmlTranslateContext ctx, Path bxmlDirectory) {
        if (varName == null || varName.isBlank() || machineName == null || abstractMachineEl == null) {
            return varName;
        }
        boolean declaredAbstract = BxmlMachineVariables.declaredVariableNames(abstractMachineEl).contains(varName);
        boolean declaredConcrete =
                implementationMachineEl != null
                        && BxmlMachineVariables.declaredVariableNames(implementationMachineEl).contains(varName);
        if (!declaredAbstract && !declaredConcrete) {
            // CONCRETE_VARIABLE herdada de um refinamento intermediário (P19: tab_c de
            // OrdenacaoInsercao_r1, escrita no laço da implementação): Raiz__v com a faixa do
            // invariante do refinamento que a declara.
            Element declarer = BxmlMachineVariables.refinementDeclaringConcreteVariable(
                    implementationMachineEl, varName, bxmlDirectory);
            if (declarer == null) {
                return varName;
            }
            String inheritedBase = machineName.trim() + "__" + varName;
            String inheritedRanged =
                    implementationAssignTargetWithRange(inheritedBase, varName, declarer, ctx, bxmlDirectory);
            return inheritedRanged != null ? inheritedRanged : inheritedBase;
        }
        String base = machineName.trim() + "__" + varName;
        // Tenta a implementação PRIMEIRO (variáveis concretas só-_i, ex. player_islands_i, cujo
        // tipo -->  só existe no Invariant da implementação), mas cai para a abstrata se não achar
        // — variáveis COLAPSADAS (mesmo nome abstrata/concreta, sem Concrete_Variables própria, ex.
        // filling_array's "Array") têm o seu tipo --> SÓ no Invariant abstrato; preferir SEMPRE a
        // implementação (uma versão anterior deste fix fazia isso) as deixava sem faixa nenhuma
        // (implementationAssignTargetWithRange retornava null por não achar Array no Invariant da
        // implementação) — "loop assigns array__Array" sem "[0..NN]", que o Frama-C rejeita para
        // arrays reais ("not an assignable left value"). Descoberto ao rodar filling_array pela
        // primeira vez nesta sessão (regressão real do fix de player_islands_i/RulerOfTheSeas).
        String ranged = implementationMachineEl != null
                ? implementationAssignTargetWithRange(base, varName, implementationMachineEl, ctx, bxmlDirectory)
                : null;
        if (ranged == null) {
            ranged = implementationAssignTargetWithRange(base, varName, abstractMachineEl, ctx, bxmlDirectory);
        }
        return ranged != null ? ranged : base;
    }

    private static String implementationAssignTargetWithRange(
            String baseTarget, String varName, Element implMachineEl, BxmlTranslateContext ctx) {
        return implementationAssignTargetWithRange(baseTarget, varName, implMachineEl, ctx, null);
    }

    static String implementationAssignTargetWithRange(
            String baseTarget,
            String varName,
            Element implMachineEl,
            BxmlTranslateContext ctx,
            Path bxmlDirectory) {
        if (baseTarget == null || varName == null || implMachineEl == null || ctx == null) {
            return null;
        }
        Element arrow = BxmlMachineVariables.concreteVariableFunctionArrowElement(implMachineEl, varName);
        if (arrow == null) {
            return null;
        }
        Element domain = BxmlExpressionToAcsl.twoDirectExpChildren(arrow)[0];
        if (BxmlMachineVariables.isCompoundProductExp(domain)) {
            // Domínio composto (matriz característica 2D, ex. player_islands_i : PLAYER*ISLAND -->
            // BOOL, ver implementationRhsTotalFunctionFromArray) — "assigns X[..];" é sintaxe de UMA
            // dimensão só; para um array C genuinamente 2D o kernel rejeita com "not an assignable
            // left value" (não infere a segunda dimensão implicitamente). Resolve a faixa de CADA
            // fator separadamente (mesmo resolvedor 1D abaixo, reaproveitado por dimensão) — só cai
            // para "[..][..]" (faixa não especificada, correto mas menos preciso para o WP) quando
            // algum dos dois fatores não tem faixa conhecida (ex. conjunto diferido sem valoração
            // alcançável).
            Element[] factors = BxmlExpressionToAcsl.twoDirectExpChildren(domain);
            String range1 = rangeForDomainElement(factors[0], implMachineEl, ctx, bxmlDirectory);
            String range2 = rangeForDomainElement(factors[1], implMachineEl, ctx, bxmlDirectory);
            if (range1 == null || range1.isBlank() || range2 == null || range2.isBlank()) {
                return baseTarget + "[..][..]";
            }
            return baseTarget + "[" + range1 + "][" + range2 + "]";
        }
        String range = rangeForDomainElement(domain, implMachineEl, ctx, bxmlDirectory);
        if (range == null || range.isBlank()) {
            return baseTarget + "[..]";
        }
        return baseTarget + "[" + range + "]";
    }

    /**
     * Faixa ACSL ({@code "low .. high"}) de UM domínio de array — intervalo literal ({@code
     * Binary_Exp op='..'}), ou conjunto nomeado ({@code Id}) resolvido via {@code <Values>} da
     * implementação (ou, se ausente, das máquinas VISTAS — {@code GOODS} valorado em {@code
     * Goods_i} mas visto por {@code Price_i}, mesmo problema/solução de {@link
     * BxmlMachineVariables#lookupSetCardinalityFromValues}). Reaproveitado tanto para o domínio
     * INTEIRO de um {@code -->} escalar quanto para CADA fator, separadamente, de um domínio
     * composto {@code A*B --> C} (matriz característica 2D, ver {@link
     * #implementationAssignTargetWithRange}).
     */
    private static String rangeForDomainElement(
            Element domain, Element implMachineEl, BxmlTranslateContext ctx, Path bxmlDirectory) {
        if (domain == null || ctx == null) {
            return null;
        }
        if (BxmlExpressionToAcsl.isIntervalBinaryExp(domain)) {
            Element[] lr = BxmlExpressionToAcsl.twoDirectExpChildren(domain);
            if (lr[0] == null || lr[1] == null) {
                return null;
            }
            String low = BxmlExpressionToAcsl.translate(lr[0], ctx).trim();
            String high = BxmlExpressionToAcsl.translate(lr[1], ctx).trim();
            if (low.isBlank() || high.isBlank()) {
                return null;
            }
            return low + " .. " + high;
        }
        if (!"Id".equals(domain.getLocalName()) || implMachineEl == null) {
            return null;
        }
        String setName = domain.getAttribute("value");
        if (setName == null || setName.isBlank()) return null;

        String local = rangeFromOwnValues(setName, implMachineEl, ctx);
        if (local != null) {
            return local;
        }
        if (bxmlDirectory != null) {
            for (String seenName : BxmlSetsTranslator.listReferencedMachineNames(implMachineEl)) {
                Element seenEl = BxmlSetsTranslator.findImplementationMachineElement(seenName, bxmlDirectory);
                if (seenEl == null) continue;
                String found = rangeFromOwnValues(setName, seenEl, ctx);
                if (found != null) return found;
            }
        }
        // Conjunto ENUMERADO (P04 fechado : MES --> BOOL, P16 falha_v : FALHA --> BOOL): o enum C
        // vai de 0 a n-1. Antes "[..]", e \separated(bb, X + (..)).
        Integer n = BxmlMachineVariables.enumeratedSetSize(setName, implMachineEl, bxmlDirectory);
        return n == null ? null : "0 .. " + (n - 1);
    }

    private static String rangeFromOwnValues(String setName, Element machineEl, BxmlTranslateContext ctx) {
        Element valuesEl = BxmlDomUtils.firstChildElement(machineEl, "Values");
        if (valuesEl == null) return null;

        // Procura <Valuation ident='setName'>
        NodeList nl = valuesEl.getChildNodes();
        for (int i = 0; i < nl.getLength(); i++) {
            org.w3c.dom.Node n = nl.item(i);
            if (n.getNodeType() != org.w3c.dom.Node.ELEMENT_NODE) continue;
            Element valEl = (Element) n;
            if (!"Valuation".equals(valEl.getLocalName())) continue;
            if (!setName.equals(valEl.getAttribute("ident"))) continue;

            // Pega o primeiro filho não-Attr (a expressão de valor)
            NodeList children = valEl.getChildNodes();
            for (int j = 0; j < children.getLength(); j++) {
                org.w3c.dom.Node cn = children.item(j);
                if (cn.getNodeType() != org.w3c.dom.Node.ELEMENT_NODE) continue;
                Element valExpr = (Element) cn;
                if ("Attr".equals(valExpr.getLocalName())) continue;
                if (!BxmlExpressionToAcsl.isIntervalBinaryExp(valExpr)) return null;
                Element[] lr = BxmlExpressionToAcsl.twoDirectExpChildren(valExpr);
                if (lr[0] == null || lr[1] == null) return null;
                String low = BxmlExpressionToAcsl.translate(lr[0], ctx).trim();
                String high = BxmlExpressionToAcsl.translate(lr[1], ctx).trim();
                if (low.isBlank() || high.isBlank()) return null;
                return low + " .. " + high;
            }
        }
        return null;
    }

    /**
     * Converte alvos de {@code assigns} array-backed ({@code "Nome[low .. high]"}) para a forma
     * usada por {@code \separated} ({@code "Nome + (low .. high)"}); descarta alvos sem colchetes
     * (variáveis escalares/{@code ghost_*}, sem sentido de endereço-de-vetor para {@code
     * \separated}).
     *
     * <p>Movido de {@code BxmlMachineVariables} (junto com {@link #listArraySeparationTargets})
     * para quebrar o acoplamento circular entre as duas classes: {@code BxmlMachineVariables}
     * chamava de volta para {@code ConcreteAssignTargetResolver.listImplementationAssignTargets}
     * a partir do antigo {@code listArraySeparationTargets}, enquanto {@code
     * ConcreteAssignTargetResolver} já dependia fortemente de {@code BxmlMachineVariables} (várias
     * chamadas a {@code isImplementationMachine}/{@code declaredVariableNames}/…) — a direção
     * natural é {@code ConcreteAssignTargetResolver} depender de {@code BxmlMachineVariables}
     * (variável-inferência de nível mais baixo), nunca o contrário. Extract-class puro: nenhuma
     * linha de lógica mudou, só o arquivo em que vive.
     */
    public static List<String> toSeparatedPointerRanges(List<String> assignTargets) {
        if (assignTargets == null || assignTargets.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String t : assignTargets) {
            if (t == null) continue;
            int open = t.indexOf('[');
            int close = t.lastIndexOf(']');
            if (open < 0 || close < open) continue;
            String name = t.substring(0, open).trim();
            if (name.isEmpty()) continue;
            // Array 2D+ (ex. "Nome[..][..]", matriz característica genuína — ver
            // implementationAssignTargetWithRange): "Nome + (range)" só faz sentido para UM par
            // de colchetes — extrair "entre o primeiro '[' e o último ']'" para 2+ pares dava
            // "..][.." (colchetes internos sobreviviam dentro do "range", "[Syntax error] ]").
            // Uma primeira tentativa usava o nome NU (\separated(p, Nome)) assumindo que isso
            // denotasse o objeto inteiro — Frama-C rejeita: "there is no implicit conversion
            // between a C array and a pointer" (\separated exige algo pointer-like, ao contrário
            // de "assigns Nome[..]", que é sintaxe de localização, não uma chamada de predicado).
            // "&Nome[0][0] + (0 .. rows*cols-1)" resolveria, mas exigiria threading das dimensões
            // concretas até aqui (perdidas: o alvo já chega como "[..][..]" genérico, sem
            // rows/cols) — sem isso, omite-se a cláusula para este alvo em vez de emitir ACSL
            // inválido; o modelo de memória "typed" do WP continua a assumir a separação
            // implicitamente (ver javadoc de listArraySeparationTargets), só perde a documentação
            // explícita que esta função dá aos casos 1D.
            int firstClose = t.indexOf(']');
            if (firstClose >= 0 && firstClose != close) {
                continue;
            }
            String range = t.substring(open + 1, close).trim();
            if (range.isEmpty()) continue;
            out.add(name + " + (" + range + ")");
        }
        return List.copyOf(out);
    }

    /**
     * Alvos array ({@code "Nome + (low .. high)"}) para {@code requires \separated(saída, alvo);}
     * de parâmetros de saída (ponteiros C): variáveis array-backed da PRÓPRIA máquina mais as de
     * todas as máquinas transitivamente {@code IMPORTS}/{@code SEES}/{@code USES} ({@code
     * relatedMachineNames} — já resolvido pelo chamador, tipicamente a união de {@link
     * com.example.bxml.BxmlSetsTranslator#listImportedMachineNamesTransitive} e {@link
     * com.example.bxml.BxmlSetsTranslator#listSeenMachineNamesTransitive}). Um parâmetro de saída
     * pode, em C, apontar para qualquer região de memória global do programa — sem separação
     * explícita destas, o modelo de memória "typed" do WP assume-a implicitamente (ver aviso
     * "Memory model hypotheses" do Frama-C); tornar isto explícito no contrato documenta a hipótese
     * e permite ao chamador (e ao próprio WP) verificá-la.
     */
    public static List<String> listArraySeparationTargets(
            String machineName,
            Element abstractMachineEl,
            List<Element> mergedMachineElements,
            BxmlTranslateContext ctx,
            Collection<String> relatedMachineNames,
            Path bxmlDirectory) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        // Arrays declarados em CONCRETE_VARIABLES da abstração ou de um refinamento (a implementação
        // não os redeclara: PartitionArray, DutchFlag, cv_rel sem _i) — também são memória global
        // da própria máquina. Só os tipados por função total (implementationAssignTargetWithRange
        // devolve null para os demais).
        List<Element> nonImplementations = new ArrayList<>();
        if (abstractMachineEl != null) {
            nonImplementations.add(abstractMachineEl);
        }
        if (mergedMachineElements != null) {
            for (Element mel : mergedMachineElements) {
                if (!BxmlMachineVariables.isImplementationMachine(mel)) {
                    nonImplementations.add(mel);
                }
            }
        }
        List<String> declaredArrays = new ArrayList<>();
        for (Element mel : nonImplementations) {
            Element concrete = BxmlDomUtils.firstChildElement(mel, "Concrete_Variables");
            if (concrete == null) continue;
            NodeList ch = concrete.getChildNodes();
            for (int i = 0; i < ch.getLength(); i++) {
                if (ch.item(i).getNodeType() != Node.ELEMENT_NODE) continue;
                Element id = (Element) ch.item(i);
                if (!"Id".equals(id.getLocalName())) continue;
                String v = id.getAttribute("value");
                if (v == null || v.isBlank()) continue;
                String ranged =
                        implementationAssignTargetWithRange(machineName + "__" + v, v, mel, ctx, bxmlDirectory);
                if (ranged != null && !ranged.endsWith("[..]")) {
                    declaredArrays.add(ranged);
                }
            }
        }
        out.addAll(toSeparatedPointerRanges(declaredArrays));
        out.addAll(
                toSeparatedPointerRanges(
                        listImplementationAssignTargets(
                                machineName, mergedMachineElements, ctx, bxmlDirectory)));
        if (relatedMachineNames != null && !relatedMachineNames.isEmpty() && bxmlDirectory != null) {
            out.addAll(
                    toSeparatedPointerRanges(
                            BxmlMachineVariables.listImportedMachineConcreteAssigns(
                                    new ArrayList<>(relatedMachineNames), bxmlDirectory)));
        }
        return List.copyOf(out);
    }
    /**
     * Variáveis de {@code candidates} escritas pelo corpo da operação {@code opName} da
     * implementação {@code implEl} (atribuição, {@code ::}, {@code :(..)}, também dentro de laços e
     * de operações locais chamadas), ou {@code null} se a implementação não define a operação.
     */
    public static Set<String> implementationWrittenVariables(
            Element implEl, String opName, java.util.Collection<String> candidates) {
        if (implEl == null || opName == null || opName.isBlank()) return null;
        Element op = operationNamed(implEl, "Operations", opName.trim());
        if (op == null) return null;
        Set<String> out = new LinkedHashSet<>();
        collectWritten(implEl, op, new LinkedHashSet<>(candidates), out, new java.util.HashSet<>());
        return out;
    }

    private static Element operationNamed(Element machineEl, String section, String opName) {
        Element ops = BxmlDomUtils.firstChildElement(machineEl, section);
        if (ops == null) return null;
        for (org.w3c.dom.Node n = ops.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && "Operation".equals(e.getLocalName())
                    && opName.equals(e.getAttribute("name").trim())) {
                return e;
            }
        }
        return null;
    }

    private static void collectWritten(
            Element implEl, Element el, Set<String> candidates, Set<String> out, Set<String> visitedLocalOps) {
        String ln = el.getLocalName();
        if ("Assignement_Sub".equals(ln) || "Becomes_In".equals(ln) || "Becomes_Such_That".equals(ln)) {
            Element vars = BxmlDomUtils.firstChildElement(el, "Variables");
            if (vars != null) {
                for (org.w3c.dom.Node n = vars.getFirstChild(); n != null; n = n.getNextSibling()) {
                    if (n instanceof Element v) {
                        String name = leftmostIdValue(v);
                        if (name != null && candidates.contains(name)) out.add(name);
                    }
                }
            }
        } else if ("Operation_Call".equals(ln)) {
            // v <-- op(..): as saídas da chamada também escrevem estado (airlock actualize_pressure)
            Element outs = BxmlDomUtils.firstChildElement(el, "Output_Parameters");
            if (outs != null) {
                for (org.w3c.dom.Node n = outs.getFirstChild(); n != null; n = n.getNextSibling()) {
                    if (n instanceof Element v && !"Attr".equals(v.getLocalName())) {
                        String name = leftmostIdValue(v);
                        if (name != null && candidates.contains(name)) out.add(name);
                    }
                }
            }
            Element nameEl = BxmlDomUtils.firstChildElement(el, "Name");
            Element idEl = nameEl == null ? null : BxmlDomUtils.firstChildElement(nameEl, "Id");
            String callee = idEl == null ? null : idEl.getAttribute("value").trim();
            if (callee != null && visitedLocalOps.add(callee)) {
                Element local = operationNamed(implEl, "Local_Operations", callee);
                if (local == null) local = localOperationImplementation(implEl, callee);
                if (local != null) collectWritten(implEl, local, candidates, out, visitedLocalOps);
            }
        }
        for (org.w3c.dom.Node n = el.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element ch && !"Attr".equals(ch.getLocalName())) {
                collectWritten(implEl, ch, candidates, out, visitedLocalOps);
            }
        }
    }

    /** Corpo de uma operação local na seção Operations da implementação (B0: definida lá). */
    private static Element localOperationImplementation(Element implEl, String name) {
        Element locals = BxmlDomUtils.firstChildElement(implEl, "Local_Operations");
        if (locals == null) return null;
        return operationNamed(implEl, "Operations", name);
    }

    private static String leftmostIdValue(Element e) {
        if ("Id".equals(e.getLocalName())) return e.getAttribute("value").trim();
        for (org.w3c.dom.Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element ch && !"Attr".equals(ch.getLocalName())) return leftmostIdValue(ch);
        }
        return null;
    }
}
