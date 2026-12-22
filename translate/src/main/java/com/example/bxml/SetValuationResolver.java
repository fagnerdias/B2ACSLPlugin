package com.example.bxml;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * Valoração de conjuntos e limites de arrays, num só lugar (eixo E2).
 *
 * <p>Um conjunto nomeado {@code S} usado como domínio de um array (ou de um laço {@code S*{v}})
 * tem o seu intervalo decidido pela evidência do projeto:
 *
 * <ol>
 *   <li>o <em>dono</em> de {@code S} é o componente que o declara ({@code SETS}, ou uma constante
 *       conjunto), procurado na cadeia de quem usa e nas máquinas vistas e instanciadas, de forma
 *       transitiva — a cadeia inteira do dono (raiz, refinamentos e implementação) é o escopo da
 *       valoração;
 *   <li>um conjunto enumerado com {@code n} valores vale {@code 0 .. n-1} (o enum do C);
 *   <li>senão, {@code VALUES} ({@code S = lo..hi}) e {@code PROPERTIES} ({@code S = lo..hi}, {@code
 *       lo..hi = S}, {@code S = T}, seguido transitivamente) da cadeia do dono.
 * </ol>
 *
 * Sem valoração alcançável: AVISO e {@link Optional#empty()} — o chamador não inventa tamanho
 * (antes, {@code array_to_function_bool(…, 1)} no P05 e {@code (0, card(S)-1)} no rules).
 */
public final class SetValuationResolver {

    /** Conjuntos predefinidos do B: não são domínio de array C com tamanho próprio. */
    private static final Set<String> PREDEFINED =
            Set.of("NAT", "NAT1", "NATURAL", "NATURAL1", "INT", "INTEGER", "BOOL", "STRING", "REAL", "FLOAT");

    private SetValuationResolver() {}

    /** Intervalo ACSL {@code [low, high]}, já traduzido. */
    public record Interval(String low, String high) {
        /** {@code low .. high}, para {@code assigns X[faixa]}. */
        public String range() {
            return low + " .. " + high;
        }

        /** {@code (high - (low) + 1)}, o tamanho do array C. */
        public String cardinality() {
            return "(" + high + " - (" + low + ") + 1)";
        }
    }

    /**
     * Intervalo do domínio {@code domain}: um intervalo literal ({@code lo..hi}) ou o nome de um
     * conjunto ({@link #ofSet}).
     */
    public static Optional<Interval> of(
            Element domain, Element usingMachine, BxmlTranslateContext ctx, Path bxmlDirectory) {
        if (domain == null || ctx == null) return Optional.empty();
        if (BxmlExpressionToAcsl.isIntervalBinaryExp(domain)) {
            return literal(domain, ctx);
        }
        if ("Id".equals(domain.getLocalName())) {
            return ofSet(domain.getAttribute("value"), usingMachine, ctx, bxmlDirectory);
        }
        return Optional.empty();
    }

    /** Intervalo do conjunto {@code setName} visto de {@code usingMachine}; AVISO se não houver. */
    public static Optional<Interval> ofSet(
            String setName, Element usingMachine, BxmlTranslateContext ctx, Path bxmlDirectory) {
        if (setName == null || setName.isBlank() || usingMachine == null) return Optional.empty();
        if (PREDEFINED.contains(setName.trim())) return Optional.empty();
        Optional<Interval> out = resolve(setName.trim(), usingMachine, ctx, bxmlDirectory, new LinkedHashSet<>());
        if (out.isEmpty()) {
            TranslationWarnings.add("AVISO: " + usingMachine.getAttribute("name") + ": conjunto " + setName
                    + " sem valoração (VALUES/PROPERTIES) alcançável; tamanho e faixa do array não gerados");
        }
        return out;
    }

    private static Optional<Interval> literal(Element interval, BxmlTranslateContext ctx) {
        Element[] lr = BxmlExpressionToAcsl.twoDirectExpChildren(interval);
        if (lr[0] == null || lr[1] == null) return Optional.empty();
        String low = BxmlExpressionToAcsl.translate(lr[0], ctx).trim();
        String high = BxmlExpressionToAcsl.translate(lr[1], ctx).trim();
        if (low.isBlank() || high.isBlank() || Unsupported.in(low) || Unsupported.in(high)) return Optional.empty();
        return Optional.of(new Interval(low, high));
    }

    private static Optional<Interval> resolve(
            String setName, Element usingMachine, BxmlTranslateContext ctx, Path bxmlDirectory, Set<String> visiting) {
        if (!visiting.add(setName)) return Optional.empty();
        List<Element> ownerChain = ownerChain(setName, usingMachine, bxmlDirectory);
        if (ownerChain.isEmpty()) return Optional.empty();
        // enumerado: 0 .. n-1
        for (Element component : ownerChain) {
            Integer n = enumeratedSize(component, setName);
            if (n != null) return Optional.of(new Interval("0", String.valueOf(n - 1)));
        }
        // VALUES e PROPERTIES da cadeia do dono
        for (Element value : valuationsOf(setName, ownerChain)) {
            if (BxmlExpressionToAcsl.isIntervalBinaryExp(value)) {
                Optional<Interval> iv = literal(value, ctx);
                if (iv.isPresent()) return iv;
            } else if ("Id".equals(value.getLocalName())) {
                Optional<Interval> iv = resolve(value.getAttribute("value").trim(),
                        ownerChain.get(ownerChain.size() - 1), ctx, bxmlDirectory, visiting);
                if (iv.isPresent()) return iv;
            }
        }
        return Optional.empty();
    }

    /**
     * A cadeia ({@link BxmlComponentGraph#rootAndChainOf}) do componente que declara {@code
     * setName} como conjunto ou constante, procurado em largura a partir da cadeia de {@code
     * usingMachine} pelas cláusulas SEES/USES/IMPORTS/EXTENDS/INCLUDES. Vazia se nenhum declara.
     */
    static List<Element> ownerChain(String setName, Element usingMachine, Path bxmlDirectory) {
        BxmlComponentGraph graph = bxmlDirectory != null
                ? BxmlComponentGraph.forDirectory(bxmlDirectory)
                : BxmlComponentGraph.forElement(usingMachine);
        Deque<List<Element>> queue = new ArrayDeque<>();
        Set<String> seen = new LinkedHashSet<>();
        queue.add(BxmlComponentGraph.rootAndChainOf(usingMachine));
        while (!queue.isEmpty()) {
            List<Element> chain = queue.poll();
            if (chain.isEmpty() || !seen.add(chain.get(0).getAttribute("name"))) continue;
            for (Element component : chain) {
                if (declares(component, setName)) return chain;
            }
            for (Element component : chain) {
                List<String> refs = new ArrayList<>(BxmlComponentGraph.viewed(component));
                refs.addAll(BxmlComponentGraph.instantiated(component));
                for (String ref : refs) {
                    Element el = graph.machine(ref);
                    if (el != null) queue.add(BxmlComponentGraph.rootAndChainOf(el));
                }
            }
        }
        return List.of();
    }

    private static boolean declares(Element component, String name) {
        Element sets = BxmlDomUtils.firstChildElement(component, "Sets");
        if (sets != null) {
            for (Node n = sets.getFirstChild(); n != null; n = n.getNextSibling()) {
                if (n instanceof Element set && "Set".equals(set.getLocalName())) {
                    Element id = BxmlDomUtils.firstChildElement(set, "Id");
                    if (id != null && name.equals(id.getAttribute("value").trim())) return true;
                }
            }
        }
        for (String block : List.of("Concrete_Constants", "Abstract_Constants")) {
            Element b = BxmlDomUtils.firstChildElement(component, block);
            if (b == null) continue;
            for (Node n = b.getFirstChild(); n != null; n = n.getNextSibling()) {
                if (n instanceof Element id && "Id".equals(id.getLocalName())
                        && name.equals(id.getAttribute("value").trim())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static Integer enumeratedSize(Element component, String setName) {
        Element sets = BxmlDomUtils.firstChildElement(component, "Sets");
        if (sets == null) return null;
        for (Node n = sets.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (!(n instanceof Element set) || !"Set".equals(set.getLocalName())) continue;
            Element id = BxmlDomUtils.firstChildElement(set, "Id");
            if (id == null || !setName.equals(id.getAttribute("value").trim())) continue;
            Element values = BxmlDomUtils.firstChildElement(set, "Enumerated_Values");
            if (values == null) return null;
            int k = 0;
            for (Node v = values.getFirstChild(); v != null; v = v.getNextSibling()) {
                if (v instanceof Element ve && "Id".equals(ve.getLocalName())) k++;
            }
            return k == 0 ? null : k;
        }
        return null;
    }

    /**
     * As expressões que valoram {@code name} na cadeia: {@code VALUES name = E} e as igualdades de
     * {@code PROPERTIES} com {@code name} de um lado ({@code name = E} ou {@code E = name}), na ordem
     * da cadeia (implementação primeiro: é onde VALUES fica).
     */
    private static List<Element> valuationsOf(String name, List<Element> chain) {
        List<Element> out = new ArrayList<>();
        for (int i = chain.size() - 1; i >= 0; i--) {
            Element values = BxmlDomUtils.firstChildElement(chain.get(i), "Values");
            if (values == null) continue;
            for (Node n = values.getFirstChild(); n != null; n = n.getNextSibling()) {
                if (n instanceof Element v && "Valuation".equals(v.getLocalName())
                        && name.equals(v.getAttribute("ident").trim())) {
                    Element exp = BxmlDomUtils.firstNonAttrElementChild(v);
                    if (exp != null) out.add(exp);
                }
            }
        }
        for (Element component : chain) {
            Element props = BxmlDomUtils.firstChildElement(component, "Properties");
            if (props == null) continue;
            List<Element> conjuncts = new ArrayList<>();
            for (Element e : BxmlDomUtils.directExpChildren(props)) conjuncts(e, conjuncts);
            for (Element c : conjuncts) {
                if (!"Exp_Comparison".equals(c.getLocalName()) || !"=".equals(c.getAttribute("op"))) continue;
                Element[] pair = BxmlExpressionToAcsl.twoDirectExpChildren(c);
                if (pair[0] == null || pair[1] == null) continue;
                if (isId(pair[0], name)) out.add(pair[1]);
                else if (isId(pair[1], name)) out.add(pair[0]);
            }
        }
        return out;
    }

    private static boolean isId(Element e, String name) {
        return "Id".equals(e.getLocalName()) && name.equals(e.getAttribute("value").trim());
    }

    private static void conjuncts(Element pred, List<Element> out) {
        String tag = pred.getLocalName();
        if (("Nary_Pred".equals(tag) || "Binary_Pred".equals(tag)) && "&".equals(pred.getAttribute("op"))) {
            for (Element ch : BxmlDomUtils.directExpChildren(pred)) conjuncts(ch, out);
        } else {
            out.add(pred);
        }
    }
}
