package com.example.bxml;

import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * Variáveis que uma substituição escreve (eixo E4), numa só caminhada: o lado esquerdo de
 * {@code :=}, {@code ::} e {@code :(..)} (até o Id mais à esquerda: {@code f(x) := y} escreve
 * {@code f}, {@code r'f := v} escreve {@code r}), as saídas de uma chamada {@code v <-- op(..)} e o
 * que escreve uma operação local chamada (pelo corpo em {@code LOCAL_OPERATIONS} da própria
 * máquina, com guarda de ciclo), dentro de qualquer construção ({@code ||}, {@code ;}, BEGIN, IF,
 * SELECT, CASE, CHOICE, ANY, LET, VAR, WHILE, ASSERT). Substitui as caminhadas separadas do ghost
 * (abstrata, sem chamadas) e da implementação (sem sobrescrita de função nem campo de registro).
 */
final class WriteSetAnalyzer {

    private WriteSetAnalyzer() {}

    /** Nomes de {@code candidates} escritos por {@code sub} (substituição ou elemento que a contém). */
    static Set<String> written(Element sub, Collection<String> candidates) {
        Set<String> out = new LinkedHashSet<>();
        if (sub == null || candidates == null || candidates.isEmpty()) return out;
        walk(sub, new HashSet<>(candidates), out, new HashSet<>());
        return out;
    }

    /** Nomes de {@code candidates} escritos pelo corpo da operação {@code operation}. */
    static Set<String> writtenByOperation(Element operation, Collection<String> candidates) {
        return written(operation == null ? null : BxmlDomUtils.firstChildElement(operation, "Body"), candidates);
    }

    /** Nomes de {@code candidates} escritos pela {@code INITIALISATION} de {@code machineEl}. */
    static Set<String> writtenByInitialisation(Element machineEl, Collection<String> candidates) {
        return written(machineEl == null ? null : BxmlDomUtils.firstChildElement(machineEl, "Initialisation"),
                candidates);
    }

    private static void walk(Element el, Set<String> candidates, Set<String> out, Set<String> visitedLocal) {
        switch (el.getLocalName()) {
            case "Assignement_Sub", "Becomes_In", "Becomes_Such_That" ->
                    addTargets(BxmlDomUtils.firstChildElement(el, "Variables"), candidates, out);
            case "Operation_Call" -> {
                addTargets(BxmlDomUtils.firstChildElement(el, "Output_Parameters"), candidates, out);
                String callee = calleeName(el);
                Element local = callee == null ? null : localOperation(el, callee);
                if (local != null && visitedLocal.add(callee)) walk(local, candidates, out, visitedLocal);
            }
            default -> { }
        }
        for (Node n = el.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element ch && !"Attr".equals(ch.getLocalName())) walk(ch, candidates, out, visitedLocal);
        }
    }

    private static void addTargets(Element list, Set<String> candidates, Set<String> out) {
        if (list == null) return;
        for (Element lhs : BxmlDomUtils.directExpChildren(list)) {
            String name = leftmostId(lhs);
            if (name != null && candidates.contains(name)) out.add(name);
        }
    }

    /** Id mais à esquerda de um alvo: {@code f(x)}, {@code r'f}, {@code (r'f)(x)} → {@code f}/{@code r}. */
    static String leftmostId(Element e) {
        if (e == null) return null;
        if ("Id".equals(e.getLocalName())) return e.getAttribute("value").trim();
        return leftmostId(BxmlDomUtils.firstNonAttrElementChild(e));
    }

    private static String calleeName(Element call) {
        Element nameEl = BxmlDomUtils.firstChildElement(call, "Name");
        Element id = nameEl == null ? null : BxmlDomUtils.firstChildElement(nameEl, "Id");
        if (id == null) return null;
        String n = id.getAttribute("value").trim();
        return n.isEmpty() ? null : n;
    }

    /**
     * Operação local {@code name} da máquina que contém {@code call}: a especificação em {@code
     * LOCAL_OPERATIONS}, ou o corpo em {@code OPERATIONS} quando a máquina declara operações locais
     * e só o corpo existe.
     */
    private static Element localOperation(Element call, String name) {
        Element machine = call.getOwnerDocument() == null ? null : call.getOwnerDocument().getDocumentElement();
        if (machine == null) return null;
        Element locals = BxmlDomUtils.firstChildElement(machine, "Local_Operations");
        if (locals == null) return null;
        Element spec = operationNamed(locals, name);
        return spec != null ? spec : operationNamed(BxmlDomUtils.firstChildElement(machine, "Operations"), name);
    }

    private static Element operationNamed(Element section, String name) {
        if (section == null) return null;
        for (Node n = section.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && "Operation".equals(e.getLocalName())
                    && name.equals(e.getAttribute("name").trim())) {
                return e;
            }
        }
        return null;
    }
}
