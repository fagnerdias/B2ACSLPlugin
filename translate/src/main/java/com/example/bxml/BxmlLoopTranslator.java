package com.example.bxml;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Traduz loops {@code WHILE} do corpo de operações de implementação B para cláusulas ACSL
 * ({@code at loop N}, {@code loop invariant}, {@code loop assigns}, {@code loop variant}).
 */
public final class BxmlLoopTranslator {

    private BxmlLoopTranslator() {}

    /**
     * Anotação de um laço C. {@code preformatted}, quando não nulo, é o texto pronto dos blocos
     * {@code at loop N:} de um laço gerado por {@code ARRAY := DOMAIN * {VALUE}} (ver
     * {@link InitialisationAcsl#appendLoopInitSpec}); {@code span} é quantos laços C ele ocupa
     * (2 no caso 2D: externo e interno).
     */
    public record LoopContract(
            int index, List<String> invariant, String variant, List<String> assigns, String preformatted, int span) {
        public LoopContract {
            invariant = invariant == null ? List.of() : List.copyOf(invariant);
            assigns = assigns == null ? List.of() : List.copyOf(assigns);
            span = Math.max(1, span);
        }

        public LoopContract(int index, List<String> invariant, String variant, List<String> assigns) {
            this(index, invariant, variant, assigns, null, 1);
        }

        /** Número do próximo laço C depois deste. */
        public int nextIndex() {
            return index + span;
        }

        /** Mesma anotação com outro invariante e outro assigns; o texto pronto não se reescreve. */
        public LoopContract withInvariantAndAssigns(List<String> newInvariant, List<String> newAssigns) {
            if (preformatted != null) {
                return this;
            }
            return new LoopContract(index, newInvariant, variant, newAssigns, null, span);
        }
    }

    /** Número do próximo laço C, contando os laços já anotados (2D ocupa dois). */
    private static int nextLoopIndex(List<LoopContract> out) {
        return out.isEmpty() ? 1 : out.get(out.size() - 1).nextIndex();
    }

    /**
     * Procura a operação homónima na última máquina {@code implementation} da cadeia fundida.
     */
    public static Element findImplementationOperation(List<Element> mergedRefinementChain, String opName) {
        if (mergedRefinementChain == null || opName == null || opName.isBlank()) {
            return null;
        }
        for (int i = mergedRefinementChain.size() - 1; i >= 0; i--) {
            Element machine = mergedRefinementChain.get(i);
            if (!"implementation".equalsIgnoreCase(machine.getAttribute("type"))) {
                continue;
            }
            Element op = findOperationByName(machine, opName);
            if (op != null) {
                return op;
            }
        }
        return null;
    }

    /** Extrai os loops do {@code <Body>} de uma operação de implementação (ordem de descoberta). */
    public static List<LoopContract> translateLoopsFromImplementationOperation(
            Element implementationOperation, BxmlTranslateContext ctx) {
        return translateLoopsFromImplementationOperation(implementationOperation, ctx, null);
    }

    /**
     * @param abstractMachineEl máquina abstrata; quando fornecida, variáveis de máquina no
     *     {@code loop assigns} são qualificadas com {@code machineName__varName} (e fatia de array).
     */
    public static List<LoopContract> translateLoopsFromImplementationOperation(
            Element implementationOperation, BxmlTranslateContext ctx, Element abstractMachineEl) {
        return translateLoopsFromImplementationOperation(
                implementationOperation, ctx, abstractMachineEl, null);
    }

    /**
     * @param calleeFrames frames das chamadas da cadeia ({@link CalleeFrames}); inclui no {@code
     *     loop assigns} o que escrevem as operações chamadas dentro do corpo do laço, e no {@code
     *     loop invariant} os invariantes das máquinas importadas que elas alteram.
     */
    public static List<LoopContract> translateLoopsFromImplementationOperation(
            Element implementationOperation, BxmlTranslateContext ctx, Element abstractMachineEl,
            CalleeFrames calleeFrames) {
        return translateLoopsFromImplementationOperation(
                implementationOperation, ctx, abstractMachineEl, calleeFrames, null);
    }

    /**
     * @param bxmlDirectory diretório das fontes {@code .bxml} — necessário para resolver a fatia
     *     {@code [low .. high]} de um array no {@code loop assigns} quando o conjunto do seu domínio
     *     só está valorado numa máquina VISTA (SEES), não na própria implementação (ex.: {@code
     *     PERSON} valorado em {@code ContextI}, visto por {@code RegisterI}); sem isto, cai para
     *     {@code [..]} (equivalente para o WP, mas menos legível — ver {@link
     *     BxmlMachineVariables#qualifyLoopAssignTarget}).
     */
    public static List<LoopContract> translateLoopsFromImplementationOperation(
            Element implementationOperation, BxmlTranslateContext ctx, Element abstractMachineEl,
            CalleeFrames calleeFrames, Path bxmlDirectory) {
        if (implementationOperation == null || ctx == null) {
            return List.of();
        }
        Element body = BxmlDomUtils.firstChildElement(implementationOperation, "Body");
        if (body == null) {
            return List.of();
        }
        return translateLoopsFromSubstitution(body, ctx, abstractMachineEl, calleeFrames, bxmlDirectory);
    }

    /**
     * Como {@link #translateLoopsFromImplementationOperation}, mas a partir de qualquer raiz de
     * substituição já resolvida (ex.: o {@code <Initialisation>} de uma máquina, que não tem o
     * wrapper {@code <Body>} de uma {@code <Operation>}) — usado para {@code WHILE} explícitos
     * dentro da inicialização (com {@code INVARIANT}/{@code VARIANT} escritos pelo usuário em B),
     * que antes só eram reconhecidos dentro de corpos de operação.
     */
    public static List<LoopContract> translateLoopsFromSubstitution(
            Element substitutionRoot, BxmlTranslateContext ctx, Element abstractMachineEl,
            CalleeFrames calleeFrames) {
        return translateLoopsFromSubstitution(
                substitutionRoot, ctx, abstractMachineEl, calleeFrames, null);
    }

    /** Como acima, com {@code bxmlDirectory} — ver {@link #translateLoopsFromImplementationOperation}. */
    public static List<LoopContract> translateLoopsFromSubstitution(
            Element substitutionRoot, BxmlTranslateContext ctx, Element abstractMachineEl,
            CalleeFrames calleeFrames, Path bxmlDirectory) {
        if (substitutionRoot == null || ctx == null) {
            return List.of();
        }
        // Máquina de implementação real (não abstractMachineEl) — só ela declara as suas próprias
        // Concrete_Variables (ex. player_islands_i), usada em qualifyLoopAssignTarget para
        // qualificar variáveis _i que a máquina abstrata nunca vê. Ver
        // BxmlMachineVariables#enclosingMachineElement.
        Element implementationMachineEl = BxmlMachineVariables.enclosingMachineElement(substitutionRoot);
        List<LoopContract> loops = new ArrayList<>();
        walkForWhileLoops(
                substitutionRoot, ctx, abstractMachineEl, implementationMachineEl, loops, calleeFrames,
                bxmlDirectory);
        return List.copyOf(loops);
    }

    private static Element findOperationByName(Element machineEl, String opName) {
        NodeList ops = machineEl.getElementsByTagNameNS("*", "Operations");
        if (ops.getLength() == 0) {
            return null;
        }
        Element operationsEl = (Element) ops.item(0);
        NodeList children = operationsEl.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node n = children.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) {
                continue;
            }
            Element child = (Element) n;
            if ("Operation".equals(child.getLocalName()) && opName.equals(child.getAttribute("name"))) {
                return child;
            }
        }
        return null;
    }

    private static void walkForWhileLoops(
            Element sub, BxmlTranslateContext ctx, Element abstractMachineEl,
            Element implementationMachineEl, List<LoopContract> out,
            CalleeFrames calleeFrames, Path bxmlDirectory) {
        if (sub == null) {
            return;
        }
        // ARRAY := DOMAIN * {VALUE}: o gerador C escreve um laço for (dois no caso 2D). Entra na
        // mesma contagem dos WHILE, na ordem do corpo, porque o -acsl-import pareia "at loop N" com
        // o N-ésimo laço C da função.
        if ("Assignement_Sub".equals(sub.getLocalName())) {
            Element owner = implementationMachineEl != null ? implementationMachineEl : abstractMachineEl;
            CartesianProductLoopSpecDetector.LoopInitSpec spec =
                    CartesianProductLoopSpecDetector.cartesianProductLoopSpecFromAssignment(
                            sub, owner, ctx, bxmlDirectory);
            if (spec != null) {
                int index = nextLoopIndex(out);
                StringBuilder text = new StringBuilder();
                int next = InitialisationAcsl.appendLoopInitSpec(text, spec, index);
                out.add(new LoopContract(index, List.of(), "", List.of(), text.toString(), next - index));
            }
            return;
        }
        if ("While".equals(sub.getLocalName())) {
            out.add(translateWhile(
                    sub, ctx, abstractMachineEl, implementationMachineEl, nextLoopIndex(out),
                    calleeFrames, bxmlDirectory));
            walkForWhileLoops(
                    BxmlDomUtils.firstChildElement(sub, "Body"), ctx, abstractMachineEl, implementationMachineEl, out,
                    calleeFrames, bxmlDirectory);
            return;
        }
        NodeList nl = sub.getChildNodes();
        for (int i = 0; i < nl.getLength(); i++) {
            Node n = nl.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) {
                continue;
            }
            Element ch = (Element) n;
            if ("Attr".equals(ch.getLocalName())) {
                continue;
            }
            walkForWhileLoops(
                    ch, ctx, abstractMachineEl, implementationMachineEl, out, calleeFrames,
                    bxmlDirectory);
        }
    }

    private static LoopContract translateWhile(
            Element whileEl, BxmlTranslateContext ctx, Element abstractMachineEl,
            Element implementationMachineEl, int index, CalleeFrames calleeFrames,
            Path bxmlDirectory) {
        // Anotação de laço: x$0 é \at(x, Pre), não \old(x), que o ACSL proíbe aqui.
        BxmlTranslateContext loopCtx = ctx.withScopeKind(BxmlAnnotationScope.Kind.LOOP);
        Element invEl = BxmlDomUtils.firstChildElement(whileEl, "Invariant");
        List<String> invariant = List.of();
        if (invEl != null) {
            invariant = BxmlPredicateToAcsl.translateInvariantConjuncts(invEl, loopCtx).stream()
                    .map(String::trim)
                    .toList();
        }

        Element varEl = BxmlDomUtils.firstChildElement(whileEl, "Variant");
        String variant = "";
        if (varEl != null) {
            Element exp = firstExpressionChild(varEl);
            if (exp != null) {
                variant = BxmlExpressionToAcsl.translate(exp, loopCtx).trim();
                if (Unsupported.in(variant)) {
                    TranslationWarnings.addUntranslated(
                            BxmlPredicateToAcsl.loopWarning(whileEl, "variant", exp), variant);
                    variant = "";
                }
            }
        }

        LinkedHashSet<String> assigns = new LinkedHashSet<>();
        Element body = BxmlDomUtils.firstChildElement(whileEl, "Body");
        collectLoopAssigns(
                body, ctx, abstractMachineEl, implementationMachineEl, assigns, calleeFrames, Set.of(),
                bxmlDirectory);

        if (calleeFrames != null) {
            // depois dos do usuário: o invariante das máquinas importadas que o corpo altera
            List<String> kept = new ArrayList<>(invariant);
            kept.addAll(calleeFrames.invariantsKeptBy(body));
            invariant = kept;
        }

        return new LoopContract(index, invariant, variant, List.copyOf(assigns));
    }

    private static void collectLoopAssigns(
            Element sub, BxmlTranslateContext ctx, Element abstractMachineEl,
            Element implementationMachineEl, Set<String> out, CalleeFrames calleeFrames,
            Set<String> localVars, Path bxmlDirectory) {
        if (sub == null) {
            return;
        }
        if ("Assignement_Sub".equals(sub.getLocalName())
                || "Becomes_In".equals(sub.getLocalName())
                || "Becomes_Such_That".equals(sub.getLocalName())) {
            collectAssignmentLhsTargets(
                    sub, ctx, abstractMachineEl, implementationMachineEl, out, localVars, bxmlDirectory);
            return;
        }
        if ("VAR_IN".equals(sub.getLocalName())) {
            collectVarInBlockAssigns(
                    sub, ctx, abstractMachineEl, implementationMachineEl, out, calleeFrames, localVars,
                    bxmlDirectory);
            return;
        }
        if ("Operation_Call".equals(sub.getLocalName())) {
            collectOperationCallAssigns(
                    sub, ctx, abstractMachineEl, implementationMachineEl, out, calleeFrames, localVars,
                    bxmlDirectory);
            return;
        }
        collectLoopAssignsFromChildren(
                sub, ctx, abstractMachineEl, implementationMachineEl, out, calleeFrames, localVars,
                bxmlDirectory);
    }

    private static void collectAssignmentLhsTargets(
            Element sub, BxmlTranslateContext ctx, Element abstractMachineEl,
            Element implementationMachineEl, Set<String> out, Set<String> localVars, Path bxmlDirectory) {
        // x := .., f(i) := .., r'f := .., (r'f)(i) := ..: escreve o Id mais à esquerda
        Element vars = BxmlDomUtils.firstChildElement(sub, "Variables");
        if (vars == null) return;
        for (Element lhs : BxmlDomUtils.directExpChildren(vars)) {
            String name = WriteSetAnalyzer.leftmostId(lhs);
            if (name != null && !name.isEmpty() && !localVars.contains(name)) {
                out.add(qualify(name, ctx, abstractMachineEl, implementationMachineEl, bxmlDirectory));
            }
        }
    }

    private static void collectVarInBlockAssigns(
            Element sub, BxmlTranslateContext ctx, Element abstractMachineEl,
            Element implementationMachineEl, Set<String> out, CalleeFrames calleeFrames,
            Set<String> localVars, Path bxmlDirectory) {
        // Variáveis declaradas em VAR_IN são locais ao bloco; não devem aparecer em loop assigns.
        Set<String> innerLocals = new java.util.LinkedHashSet<>(localVars);
        Element declaredVars = BxmlDomUtils.firstChildElement(sub, "Variables");
        if (declaredVars != null) {
            for (Element id : BxmlDomUtils.directExpChildren(declaredVars)) {
                if ("Id".equals(id.getLocalName())) {
                    String name = id.getAttribute("value");
                    if (name != null && !name.isBlank()) innerLocals.add(name.trim());
                }
            }
        }
        Element innerBody = BxmlDomUtils.firstChildElement(sub, "Body");
        if (innerBody != null) {
            collectLoopAssigns(
                    innerBody, ctx, abstractMachineEl, implementationMachineEl, out, calleeFrames,
                    innerLocals, bxmlDirectory);
        }
    }

    private static void collectOperationCallAssigns(
            Element sub, BxmlTranslateContext ctx, Element abstractMachineEl,
            Element implementationMachineEl, Set<String> out, CalleeFrames calleeFrames,
            Set<String> localVars, Path bxmlDirectory) {
        // Parâmetros de saída: variáveis locais C, saídas da operação (*p) ou estado (M__v).
        Element outParams = BxmlDomUtils.firstChildElement(sub, "Output_Parameters");
        if (outParams != null) {
            for (Element id : BxmlDomUtils.directExpChildren(outParams)) {
                String name = WriteSetAnalyzer.leftmostId(id);
                if (name != null && !name.isEmpty() && !localVars.contains(name)) {
                    out.add(qualify(name, ctx, abstractMachineEl, implementationMachineEl, bxmlDirectory));
                }
            }
        }
        if (calleeFrames == null) return;
        // o que a operação chamada escreve: estado de máquina importada (Body__loopnn para
        // body(rr,ii,&ii)) e, numa operação local, também o estado da própria implementação
        for (String v : calleeFrames.localStateWrites(sub)) {
            if (!localVars.contains(v)) {
                out.add(qualify(v, ctx, abstractMachineEl, implementationMachineEl, bxmlDirectory));
            }
        }
        out.addAll(calleeFrames.of(sub));
    }

    private static void collectLoopAssignsFromChildren(
            Element sub, BxmlTranslateContext ctx, Element abstractMachineEl,
            Element implementationMachineEl, Set<String> out, CalleeFrames calleeFrames,
            Set<String> localVars, Path bxmlDirectory) {
        NodeList nl = sub.getChildNodes();
        for (int i = 0; i < nl.getLength(); i++) {
            Node n = nl.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) {
                continue;
            }
            Element ch = (Element) n;
            if ("Attr".equals(ch.getLocalName())) {
                continue;
            }
            collectLoopAssigns(
                    ch, ctx, abstractMachineEl, implementationMachineEl, out, calleeFrames, localVars,
                    bxmlDirectory);
        }
    }

    /**
     * Um parâmetro de saída da operação é um ponteiro em C: o laço altera {@code *p}, não {@code p}
     * (ver {@link BxmlAnnotationScope#outputParams()}). Outros nomes ficam como estão.
     */
    private static String outputParamTarget(String name, BxmlTranslateContext ctx) {
        if (ctx != null && ctx.annotationScope().outputParams().contains(name)) {
            return "*" + name;
        }
        return name;
    }

    /**
     * Qualifica o nome de uma variável assignada no loop: variáveis de máquina recebem prefixo
     * {@code machineName__} (e fatia de array se aplicável); variáveis locais ficam como-estão.
     */
    private static String qualify(
            String varName, BxmlTranslateContext ctx, Element abstractMachineEl,
            Element implementationMachineEl, Path bxmlDirectory) {
        if (ctx != null && ctx.annotationScope().outputParams().contains(varName)) {
            return outputParamTarget(varName, ctx);
        }
        if (ctx == null || abstractMachineEl == null) {
            return varName;
        }
        return ConcreteAssignTargetResolver.qualifyLoopAssignTarget(
                varName, ctx.machineName(), abstractMachineEl, implementationMachineEl, ctx, bxmlDirectory);
    }

    private static Element firstExpressionChild(Element parent) {
        NodeList nl = parent.getChildNodes();
        for (int i = 0; i < nl.getLength(); i++) {
            Node n = nl.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) {
                continue;
            }
            Element e = (Element) n;
            if ("Attr".equals(e.getLocalName())) {
                continue;
            }
            return e;
        }
        return null;
    }

}
