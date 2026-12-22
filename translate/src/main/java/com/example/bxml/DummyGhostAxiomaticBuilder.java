package com.example.bxml;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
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

import com.example.B2AcslLibraryPaths;

/**
 * Gera o bloco comentado {@code axiomatic dummy_ghost} para {@code ghost_operations.ci} com base
 * nos símbolos da {@code B2ACSLLib} efetivamente referenciados nos contratos ghost (prefixo
 * {@code dummy_}), em vez de declarar um conjunto fixo de funções/tipos.
 */
final class DummyGhostAxiomaticBuilder {

    /** Símbolo da biblioteca no texto ghost: {@code dlib_<f>} (ver {@link GhostNamespace#prefixLibrary}). */
    private static final Pattern GHOST_LIB_SYMBOL =
            Pattern.compile("\\b" + GhostNamespace.LIB_PREFIX + "([A-Za-z][A-Za-z0-9_]*)\\b");


    /** Declarações da biblioteca (assinaturas das sobrecargas, constantes). */
    private final com.example.acsl.LibManifest lib;

    DummyGhostAxiomaticBuilder(com.example.acsl.LibManifest lib) {
        this.lib = lib;
    }

    String format(
            List<String> ghostEnsureLines,
            List<String> abstractVarNames,
            Map<String, String> varTypes,
            int maxSetComprehensionIndex,
            Element machineEl,
            BxmlTranslateContext ctx) {
        return format(
                ghostEnsureLines,
                abstractVarNames,
                varTypes,
                maxSetComprehensionIndex,
                machineEl,
                ctx,
                null);
    }

    String format(
            List<String> ghostEnsureLines,
            List<String> abstractVarNames,
            Map<String, String> varTypes,
            int maxSetComprehensionIndex,
            Element machineEl,
            BxmlTranslateContext ctx,
            Path bxmlDirectory) {
        return format(ghostEnsureLines, abstractVarNames, varTypes, maxSetComprehensionIndex,
                machineEl, ctx, bxmlDirectory, Map.of());
    }

    String format(
            List<String> ghostEnsureLines,
            List<String> abstractVarNames,
            Map<String, String> varTypes,
            int maxSetComprehensionIndex,
            Element machineEl,
            BxmlTranslateContext ctx,
            Path bxmlDirectory,
            Map<String, String> abstractConstDecls) {
        return format(
                ghostEnsureLines, abstractVarNames, varTypes, maxSetComprehensionIndex,
                machineEl, ctx, bxmlDirectory, abstractConstDecls, List.of(), null, null);
    }

    /**
     * @param mergedMachineElements refinamentos/implementações fundidos na abstrata
     * @param seesGraph/importsGraph grafos do projeto inteiro, para resolver constantes concretas e
     *     conjuntos diferidos vistos transitivamente (SEES∪IMPORTS) em {@link
     *     #appendSeenConcreteConstantDeclarations} — sem isto, uma constante só alcançável via
     *     IMPORTS ou via um segundo salto de SEES não gera {@code logic ... dummy_<NAME>;} e o
     *     front-end isolado do {@code .ci} rejeita com "unbound logic variable".
     */
    String format(
            List<String> ghostEnsureLines,
            List<String> abstractVarNames,
            Map<String, String> varTypes,
            int maxSetComprehensionIndex,
            Element machineEl,
            BxmlTranslateContext ctx,
            Path bxmlDirectory,
            Map<String, String> abstractConstDecls,
            List<Element> mergedMachineElements,
            BxmlSeesGraph seesGraph,
            BxmlImportsGraph importsGraph) {
        String ghostText = joinLines(ghostEnsureLines);
        List<BxmlSetsTranslator.EnumeratedSetInfo> enumeratedSets =
                machineEl == null
                        ? List.of()
                        : bxmlDirectory != null
                                ? BxmlSetsTranslator.listEnumeratedSetsWithSees(
                                        machineEl, mergedMachineElements, bxmlDirectory,
                                        seesGraph, importsGraph)
                                : BxmlSetsTranslator.listEnumeratedSets(machineEl);
        Set<String> libSymbols = collectGhostLibSymbols(ghostText);

        StringBuilder sb = new StringBuilder();
        sb.append("/*@\n");
        sb.append("    axiomatic dummy_ghost {\n\n");

        if (!libSymbols.isEmpty() || !enumeratedSets.isEmpty()) {
            appendBaseDummyTypes(sb);
        }

        // Predicados/funções da lib (ex. dlib_belongs) antes dos axiomas que os referenciam.
        appendDummyLibSignatures(sb, libSymbols);

        appendDummyEnumeratedSets(sb, enumeratedSets);

        for (String v : abstractVarNames) {
            String d = GhostTypes.of(varTypes.get(v));
            sb.append("        logic ").append(d).append(" dummy_").append(v).append(";\n\n");
        }

        appendDummyConcreteConstantDeclarations(sb, machineEl, ctx);
        appendDummyAbstractConstantDeclarations(sb, machineEl, ctx, abstractConstDecls, ghostText);

        appendSeenConcreteConstantDeclarations(
                sb, ghostText, machineEl, bxmlDirectory, mergedMachineElements, seesGraph, importsGraph);

        if (maxSetComprehensionIndex > 0) {
            String machineName = machineEl == null ? "" : machineEl.getAttribute("name");
            if (machineName == null) {
                machineName = "";
            } else {
                machineName = machineName.trim();
            }
            for (int k = 1; k <= maxSetComprehensionIndex; k++) {
                // Tipo do conjunto igual ao da declaração REAL (ex. DSet<DTuple<integer, integer> >
                // para {aa, bb | ...} — damas lado/frente); DSet<integer> fixo errava o de pares.
                String realSetType =
                        ctx != null && ctx.comprehensions() != null
                                ? ctx.comprehensions().setTypeForIndex(k)
                                : null;
                String ghostSetType =
                        GhostTypes.of(realSetType);
                sb.append("        logic ").append(ghostSetType).append(" dummy_")
                        .append(BxmlComprehensionRegistry.comprehensionSetName(machineName, k));
                // Aridade tem de bater com a declaração REAL (referenceName/formatAxiomaticBlock):
                // uma compreensão parametrizada (ex. set_comprehension_2(pp), RulerOfTheSeas's
                // InvestOnResources) referenciada em texto ghost como dummy_..._2(pp) contra uma
                // declaração de aridade zero aqui dava "too many arguments" — ver
                // BxmlComprehensionRegistry#freeVarsForIndex.
                if (ctx != null && ctx.comprehensions() != null) {
                    List<String>[] free = ctx.comprehensions().freeVarsForIndex(k, ctx);
                    if (!free[0].isEmpty()) {
                        sb.append("(");
                        for (int i = 0; i < free[0].size(); i++) {
                            if (i > 0) sb.append(", ");
                            sb.append(GhostTypes.of(free[1].get(i)))
                                    .append(" ")
                                    .append(free[0].get(i));
                        }
                        sb.append(")");
                    }
                }
                sb.append(";\n\n");
            }
        }


        sb.append("    }\n*/\n");

        // Abstract constants declared separately so the axiomatic survives post-processing
        // of merged_code.c (dummy_ghost is stripped, but this block is not).
        if (abstractConstDecls != null && !abstractConstDecls.isEmpty()) {
            String machineName = machineEl == null ? "" : machineEl.getAttribute("name");
            if (machineName == null) machineName = "";
            sb.append("/*@\n");
            sb.append("    axiomatic ").append(machineName.trim()).append("_ci_abstract_constants {\n\n");
            for (Map.Entry<String, String> e : abstractConstDecls.entrySet()) {
                sb.append("        ").append(e.getValue()).append(";\n\n");
            }
            sb.append("    }\n*/\n");
        }

        return sb.toString();
    }

    private static void appendBaseDummyTypes(StringBuilder sb) {
        sb.append("        type DSet<A>;\n\n");
        sb.append("        type DTuple<A, B>;\n\n");
        sb.append("        type DRelation<A, B> = DSet<DTuple<A, B> >;\n\n");
    }

    private void appendDummyLibSignatures(StringBuilder sb, Set<String> libSymbols) {
        for (String libSymbol : libSymbols) {
            String decl = loadDummySignature(libSymbol);
            if (decl != null && !decl.isBlank()) {
                sb.append("        ").append(decl).append("\n\n");
            }
        }
    }

    /**
     * Conjuntos enumerados B → {@code dummy_<Maquina>__<Conjunto>} e {@code dummy_<Maquina>__<Valor>}.
     */
    private void appendDummyEnumeratedSets(
            StringBuilder sb, List<BxmlSetsTranslator.EnumeratedSetInfo> enumeratedSets) {
        for (BxmlSetsTranslator.EnumeratedSetInfo set : enumeratedSets) {
            String dummySet = set.dummySetLogicName();
            sb.append("        logic DSet<integer> ").append(dummySet).append(";\n\n");
            // Só as declarações (como o rules): o axioma dos valores já está no .acsl real, e o
            // ghost é removido no merged_code.c.
            for (String v : set.valueNames()) {
                sb.append("        logic integer ").append(set.dummyValueLogicName(v)).append(";\n\n");
            }
        }
    }

    /** Símbolos da biblioteca ({@code dlib_<f>}) usados no texto ghost, na ordem de aparição. */
    private Set<String> collectGhostLibSymbols(String ghostText) {
        Set<String> out = new LinkedHashSet<>();
        if (ghostText == null || ghostText.isBlank()) {
            return out;
        }
        Matcher m = GHOST_LIB_SYMBOL.matcher(ghostText);
        while (m.find()) {
            if (!lib.overloads(m.group(1)).isEmpty()) {
                out.add(m.group(1));
            }
        }
        return out;
    }

    /**
     * As assinaturas dummy de {@code libSymbol}: uma por sobrecarga do manifesto ({@code
     * becomes_element_of} de 3 argumentos genérico e de 2 com {@code integer}; o ghost pode usar
     * qualquer uma), na forma de uma linha de {@link com.example.acsl.LibManifest.Decl#signature},
     * com os tipos D e o prefixo {@code dlib_}.
     */
    private String loadDummySignature(String libSymbol) {
        List<String> decls = new ArrayList<>();
        for (com.example.acsl.LibManifest.Decl d : lib.overloads(libSymbol)) {
            String rewritten = rewriteSignatureForDummy(d.signature(), libSymbol);
            if (!decls.contains(rewritten)) decls.add(rewritten);
        }
        if (decls.isEmpty()) {
            return null;
        }
        return String.join("\n\n        ", decls);
    }

    private static String rewriteSignatureForDummy(String signature, String libSymbol) {
        String kind;
        String rest;
        if (signature.startsWith("predicate ")) {
            kind = "predicate ";
            rest = signature.substring("predicate ".length());
        } else if (signature.startsWith("logic ")) {
            kind = "logic ";
            rest = signature.substring("logic ".length());
        } else {
            kind = "";
            rest = signature;
        }

        // o nome declarado (antes de "(" ou de "<A,B>("): o tipo de retorno pode vir antes dele
        rest = rest.replaceFirst(
                "(?<![\\w\\\\.])" + Pattern.quote(libSymbol) + "(?=\\s*(?:<[^()]*>)?\\s*\\()",
                GhostNamespace.LIB_PREFIX + libSymbol);
        rest = GhostTypes.inText(rest);
        rest = prefixLibCallsInSignature(rest);
        return kind + rest;
    }

    /** Ver {@link GhostNamespace#prefixLibrary}: só as chamadas e as constantes de aridade 0. */
    static String prefixLibCallsInSignature(String sig) {
        return GhostNamespace.prefixLibrary(sig);
    }


    /**
     * Para cada constante concreta das máquinas em {@code SEES} que apareça como identificador bare
     * (sem prefixo {@code dummy_}) no texto ghost, emite {@code logic <tipo> dummy_<NAME>;} no bloco
     * axiomatic — o tipo vem do PRÓPRIO {@code typref} da máquina vista (ver {@link
     * BxmlSetsTranslator#listSeenMachineConcreteConstantLogicTypes}), não hardcoded a {@code
     * integer}: uma constante Set-tipada (ex. {@code Context}'s {@code SEAT = 0..MAX_SEAT}) precisa
     * de {@code DSet<integer>}, senão o front-end isolado rejeita com "incompatible types" quando
     * comparada a outro {@code DSet<integer>} num ensures ghost (ex. {@code dummy_equals(dummy_v,
     * dummy_SEAT)}). Estas constantes são declaradas nos ficheiros {@code .acsl} das máquinas vistas
     * (carregados via {@code -acsl-import}), pelo que não são abstraídas com {@code dummy_}.
     */
    private static void appendSeenConcreteConstantDeclarations(
            StringBuilder sb, String ghostText, Element machineEl, Path bxmlDirectory,
            List<Element> mergedMachineElements, BxmlSeesGraph seesGraph,
            BxmlImportsGraph importsGraph) {
        if (ghostText == null || ghostText.isBlank() || machineEl == null || bxmlDirectory == null) {
            return;
        }
        Map<String, String> seenConstantLogicTypes =
                BxmlSetsTranslator.listSeenMachineConcreteConstantLogicTypes(
                        machineEl, mergedMachineElements, bxmlDirectory, seesGraph, importsGraph);
        for (Map.Entry<String, String> entry : seenConstantLogicTypes.entrySet()) {
            String name = entry.getKey();
            // ghostDummyConcreteRefs already replaced bare <NAME> with dummy_<NAME>
            Pattern pat =
                    Pattern.compile(
                            "(?<![A-Za-z0-9_])dummy_" + Pattern.quote(name) + "(?![A-Za-z0-9_])");
            if (pat.matcher(ghostText).find()) {
                sb.append("        logic ")
                        .append(GhostTypes.of(entry.getValue()))
                        .append(" dummy_")
                        .append(name)
                        .append(";\n\n");
            }
        }
        // Conjuntos diferidos vistos (ex. Goods_GOODS, declarado em SETS na máquina vista) — o
        // mesmo tratamento acima, mas com o tipo lógico DSet<integer> (não escalar).
        List<String> seenDeferredSets =
                BxmlSetsTranslator.listSeenMachineDeferredSetQualifiedNames(
                        machineEl, mergedMachineElements, bxmlDirectory, seesGraph, importsGraph);
        for (String name : seenDeferredSets) {
            Pattern pat =
                    Pattern.compile(
                            "(?<![A-Za-z0-9_])dummy_" + Pattern.quote(name) + "(?![A-Za-z0-9_])");
            if (pat.matcher(ghostText).find()) {
                sb.append("        logic DSet<integer> dummy_").append(name).append(";\n\n");
            }
        }
        // Conjuntos diferidos da PRÓPRIA máquina (ex. RulerOfTheSeas_ISLAND, já qualificados por
        // ctx.enumeratedSetRenames() antes do texto chegar aqui — ver buildEnumeratedSetRenamesWithSees,
        // que apesar do nome também funde buildDeferredSetRenames): mesmo tratamento, sem o qual o
        // front-end isolado rejeita com "unbound logic variable" (a referência já vem prefixada
        // dummy_ por ghostDummyConcreteRefs, mas nunca é DECLARADA).
        for (String name : BxmlSetsTranslator.buildDeferredSetRenames(machineEl).values()) {
            Pattern pat =
                    Pattern.compile(
                            "(?<![A-Za-z0-9_])dummy_" + Pattern.quote(name) + "(?![A-Za-z0-9_])");
            if (pat.matcher(ghostText).find()) {
                sb.append("        logic DSet<integer> dummy_").append(name).append(";\n\n");
            }
        }
    }

    /**
     * {@code logic <D-tipo> dummy_<C>;} para as ABSTRACT_CONSTANTS que o texto ghost usa e que não
     * estão no bloco de constantes que sobrevive ao merged_code.c ({@code abstractConstDecls}, só as
     * definidas por lambda): o ghost as escreve como {@code dummy_<C>} (como as concretas), e no
     * merged_code.c o prefixo sai e fica a declaração real do .acsl.
     */
    private static void appendDummyAbstractConstantDeclarations(
            StringBuilder sb, Element machineEl, BxmlTranslateContext ctx,
            Map<String, String> abstractConstDecls, String ghostText) {
        if (machineEl == null || ctx == null) {
            return;
        }
        for (String name : GhostOperationsCiGenerator.nonLambdaAbstractConstantNames(machineEl)) {
            if (abstractConstDecls != null && abstractConstDecls.containsKey(name)) continue;
            if (ghostText == null || !Pattern.compile("\\bdummy_" + Pattern.quote(name) + "\\b").matcher(ghostText).find()) {
                continue;
            }
            String logicType = ctx.variableLogicTypes().get(name);
            if (logicType == null) {
                logicType = "integer";
                Element id = abstractConstantId(machineEl, name);
                if (BxmlTypeRegistry.hasTypref(id)) {
                    String t = ctx.types().variableLogicTypeOf(id);
                    if (t != null && !t.isBlank()) logicType = t;
                }
            }
            sb.append("        logic ").append(GhostTypes.of(logicType))
                    .append(" dummy_").append(name).append(";\n\n");
        }
    }

    private static Element abstractConstantId(Element machineEl, String name) {
        Element block = BxmlDomUtils.firstChildElement(machineEl, "Abstract_Constants");
        if (block == null) return null;
        for (Node n = block.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && "Id".equals(e.getLocalName()) && name.equals(e.getAttribute("value").trim())) {
                return e;
            }
        }
        return null;
    }

    private static void appendDummyConcreteConstantDeclarations(
            StringBuilder sb, Element machineEl, BxmlTranslateContext ctx) {
        if (machineEl == null || ctx == null) {
            return;
        }
        Element block = BxmlDomUtils.firstChildElement(machineEl, "Concrete_Constants");
        if (block == null) {
            return;
        }
        NodeList ch = block.getChildNodes();
        for (int i = 0; i < ch.getLength(); i++) {
            Node n = ch.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            Element e = (Element) n;
            if ("Attr".equals(e.getLocalName())) continue;
            if (!"Id".equals(e.getLocalName())) continue;
            String name = e.getAttribute("value");
            if (name == null || name.isBlank()) continue;
            // tipo ghost da constante pelo tipo real (Set<..> -> DSet<..>): o .ci é lido isolado
            String logicType = BxmlTypeRegistry.hasTypref(e) ? ctx.types().variableLogicTypeOf(e) : null;
            sb.append("        logic ").append(GhostTypes.of(logicType)).append(" dummy_").append(name.trim()).append(";\n\n");
        }
    }

    private static String joinLines(List<String> lines) {
        if (lines == null || lines.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (String line : lines) {
            if (line != null && !line.isBlank()) {
                if (!sb.isEmpty()) sb.append('\n');
                sb.append(line);
            }
        }
        return sb.toString();
    }

}
