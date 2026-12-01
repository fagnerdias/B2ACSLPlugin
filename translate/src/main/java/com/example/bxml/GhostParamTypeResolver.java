package com.example.bxml;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Inferência de tipos C/ACSL para parâmetros e constantes ghost de {@link GhostOperationsCiGenerator}:
 * que tipo C um parâmetro/variável B ganha no protótipo {@code void op(...)} gerado, e o tipo
 * {@code logic} ACSL correspondente. Extraído de {@code GhostOperationsCiGenerator} (WMC=746, o
 * maior do projeto) por extract-class puro: nenhuma linha de lógica mudou, só o arquivo em que vive.
 */
final class GhostParamTypeResolver {

    private GhostParamTypeResolver() {}

    static Map<String, String> buildAbstractConstantDecls(
            Element machineEl,
            BxmlTranslateContext ctx,
            Map<String, List<String>> lambdaParams) {
        Map<String, String> result = new java.util.LinkedHashMap<>();
        Element block = BxmlDomUtils.firstChildElement(machineEl, "Abstract_Constants");
        if (block == null) return result;
        org.w3c.dom.NodeList ch = block.getChildNodes();
        for (int i = 0; i < ch.getLength(); i++) {
            org.w3c.dom.Node n = ch.item(i);
            if (n.getNodeType() != org.w3c.dom.Node.ELEMENT_NODE) continue;
            Element e = (Element) n;
            if ("Attr".equals(e.getLocalName()) || !"Id".equals(e.getLocalName())) continue;
            String name = e.getAttribute("value");
            if (name == null || name.isBlank()) continue;
            name = name.trim();
            List<String> params = lambdaParams.get(name);
            if (params != null && !params.isEmpty()) {
                String paramStr = params.stream()
                        .map(v -> "integer " + v)
                        .collect(java.util.stream.Collectors.joining(", "));
                result.put(name, "logic boolean " + name + "(" + paramStr + ")");
            } else {
                String tr = e.getAttribute("typref");
                int typref = (tr == null || tr.isBlank()) ? -1 : Integer.parseInt(tr.trim());
                String logicType = ctx.types().acslVariableLogicTypeFromTypref(typref);
                // Este bloco vive dentro de ghost_operations.ci (front-end isolado, sem os aliases
                // "type Relation<A,B> = ...;"/"type Function_X = ...;" de types.acsl nem os
                // ficheiros _tuple_types.acsl gerados só para o lado real) — um tipo achatado
                // legado (ex. "Relation_Tuple_integer_integer_Set_integer") fica sem tipo
                // declarado nenhum ("no such type"), ao contrário do bloco "dummy_ghost" logo
                // acima, que já usa DummyGhostAxiomaticBuilder#dummyAxiomaticLogicType para o
                // mesmo problema. O NOME da constante fica bare (não fica "dummy_"-prefixado, ver
                // comentário em DummyGhostAxiomaticBuilder#format sobre este bloco sobreviver ao
                // merged_code.c), só o TIPO precisa da forma D-prefixada/genérica local.
                result.put(name, "logic " + DummyGhostAxiomaticBuilder.dummyAxiomaticLogicType(logicType) + " " + name);
            }
        }
        return result;
    }

    /**
     * Como {@link #appendOutputParametersAsPointers(List, Element, boolean)}, com o tipo ENUM real
     * (ex. {@code RobustFifo__REPORT *}) quando aplicável — usado pelo {@code predicate ghost__<op>}
     * do bloco axiomático real (importado DEPOIS dos {@code .c}, onde o typedef já é visível).
     */
    static List<GhostOperationsCiGenerator.Param> appendOutputParametersAsPointers(
            List<GhostOperationsCiGenerator.Param> base, Element operation) {
        return appendOutputParametersAsPointers(base, operation, true);
    }

    /**
     * Acrescenta os {@code Output_Parameters} como ponteiros C ({@code int *<name>}, ou o tipo ENUM
     * real quando {@code useConcreteEnumTypes} e o parâmetro é de um conjunto ENUMERADO) à lista de
     * parâmetros (na ordem de declaração no BXML); usado por contratos ghost derivados de
     * {@code ANY_Sub} (e respetivo {@code predicate ghost__<op>}).
     *
     * @param useConcreteEnumTypes {@code false} para o {@code void <op>(...)} dummy dentro de {@code
     *     ghost_operations.ci}: esse ficheiro é analisado pelo Frama-C como front-end ISOLADO, ANTES
     *     de qualquer {@code .c} (ver {@link GhostOperationsCiGenerator#write}) — um typedef de enum como {@code
     *     RobustFifo__REPORT}, só definido dentro de {@code RobustFifo_i.c}, é literalmente
     *     desconhecido nesse ponto, e usá-lo aqui produz {@code syntax error ... before or at token:
     *     RobustFifo__REPORT} no pré-processamento do {@code .ci}. {@code true} para o {@code
     *     predicate ghost__<op>(...)} do bloco axiomático real (emitido no {@code .acsl}, importado
     *     DEPOIS de todos os {@code .c} — aí o typedef já é visível, e usar {@code int *} geraria
     *     "invalid implicit conversion" no local de chamada real ({@code assert ghost__op(…, rr)}).
     */
    static List<GhostOperationsCiGenerator.Param> appendOutputParametersAsPointers(
            List<GhostOperationsCiGenerator.Param> base, Element operation, boolean useConcreteEnumTypes) {
        List<GhostOperationsCiGenerator.Param> out = new ArrayList<>(base);
        if (operation == null) return out;
        Element outEl = BxmlDomUtils.firstChildElement(operation, "Output_Parameters");
        if (outEl == null) return out;
        NodeList ch = outEl.getChildNodes();
        for (int i = 0; i < ch.getLength(); i++) {
            Node n = ch.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            Element e = (Element) n;
            if ("Attr".equals(e.getLocalName())) continue;
            if (!"Id".equals(e.getLocalName())) continue;
            String name = e.getAttribute("value");
            if (name == null || name.isBlank()) continue;
            String cPtrType = cPointerTypeFromTypref(findAncestorMachine(operation), e);
            if (!useConcreteEnumTypes && !"int *".equals(cPtrType) && !"_Bool *".equals(cPtrType)) {
                cPtrType = "int *";
            }
            out.add(new GhostOperationsCiGenerator.Param(cPtrType, sanitizeCIdent(name.trim())));
        }
        return out;
    }

    /**
     * Tipo ponteiro C para um parâmetro de saída a partir do seu {@code typref}: BOOL → {@code _Bool *};
     * qualquer outro escalar/conjunto → {@code int *}.
     */
    private static String cPointerTypeFromTypref(Element machine, Element paramId) {
        if (machine == null) return "int *";
        String tr = paramId.getAttribute("typref");
        if (tr == null || tr.isBlank()) return "int *";
        try {
            int id = Integer.parseInt(tr.trim());
            BxmlTypeRegistry types = BxmlTypeRegistry.fromMachine(machine);
            String raw = types.getRawType(id);
            String rawTrim = raw == null ? "" : raw.trim();
            if ("BOOL".equals(rawTrim)) {
                return "_Bool *";
            }
            // Conjunto ENUMERADO (ex.: "REPORT" em RobustFifo.bxml, com Enumerated_Values
            // ok/failed): o C real gerado tipa o parâmetro como "<Machine>__<Set> *" (ex.
            // "RobustFifo__REPORT *"), um enum de verdade — não "int *". Sem isto, "predicate
            // ghost__op(..., int *rr)" não casa com o protótipo C real usado no local de chamada
            // ("at return: assert ghost__op(..., rr);"), e o Frama-C rejeita com "invalid implicit
            // conversion from '<Machine>__<Set> *' to 'int *'". Conjuntos DIFERIDOS (sem
            // Enumerated_Values, ex. Fifo_ctx__ELEM) não entram aqui — mapeiam para {@code int}
            // simples no C gerado, compatível com o "int *" por omissão.
            String enumType = cEnumTypeName(machine, rawTrim);
            if (enumType != null) {
                return enumType + " *";
            }
        } catch (NumberFormatException ignored) {}
        return "int *";
    }

    /**
     * Nome do typedef C de um conjunto ENUMERADO ({@code <Máquina>__<Conjunto>}, a máquina que o
     * declara: esta ou uma vista), ou {@code null} se {@code setName} não for um conjunto
     * enumerado visível de {@code machine}.
     */
    private static String cEnumTypeName(Element machine, String setName) {
        if (machine == null || setName == null || setName.isBlank()) return null;
        if (BxmlSetsTranslator.buildEnumeratedSetNames(machine).contains(setName)) {
            String machineName = machine.getAttribute("name");
            return machineName == null || machineName.isBlank() ? null : machineName.trim() + "__" + setName;
        }
        java.nio.file.Path dir = null;
        String uri = machine.getOwnerDocument() == null ? null : machine.getOwnerDocument().getDocumentURI();
        try {
            dir = uri == null || uri.isBlank() ? null : java.nio.file.Path.of(java.net.URI.create(uri)).getParent();
        } catch (Exception ignored) {
            dir = null;
        }
        if (dir == null) return null;
        for (BxmlSetsTranslator.EnumeratedSetInfo info : BxmlSetsTranslator.listEnumeratedSetsWithSees(machine, dir)) {
            if (setName.equals(info.setName()) && info.machineName() != null && !info.machineName().isBlank()) {
                return info.machineName().trim() + "__" + setName;
            }
        }
        return null;
    }

    /** Tipo enum C de um parâmetro de entrada de conjunto ENUMERADO, ou {@code null}. */
    private static String cEnumTypeFromTypref(Element machine, Element paramId) {
        if (machine == null) return null;
        String tr = paramId.getAttribute("typref");
        if (tr == null || tr.isBlank()) return null;
        try {
            String raw = BxmlTypeRegistry.fromMachine(machine).getRawType(Integer.parseInt(tr.trim()));
            return raw == null ? null : cEnumTypeName(machine, raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static List<GhostOperationsCiGenerator.Param> listInputParameters(Element operation) {
        return listInputParameters(operation, false);
    }

    /**
     * Parâmetros de entrada da operação. Com {@code useConcreteEnumTypes}, um parâmetro de
     * conjunto ENUMERADO sai com o tipo enum do C ({@code LogicaBooleana__SENSOR ss}), como as
     * saídas em {@link #appendOutputParametersAsPointers(List, Element, boolean)}: o {@code
     * predicate ghost__op} do {@code .acsl} é importado depois dos {@code .c}, e com {@code int} o
     * Frama-C rejeita {@code assert ghost__op(ss)} ("invalid implicit conversion from enum to
     * int", P03 ativar_sensor, P16 mudar_modo). O {@code void op(int ss)} do {@code .ci}, lido
     * isolado, continua com {@code int} (lá o typedef não existe; a chamada C converte).
     */
    static List<GhostOperationsCiGenerator.Param> listInputParameters(
            Element operation, boolean useConcreteEnumTypes) {
        List<GhostOperationsCiGenerator.Param> out = new ArrayList<>();
        Element in = BxmlDomUtils.firstChildElement(operation, "Input_Parameters");
        if (in == null) return out;
        NodeList ch = in.getChildNodes();
        for (int i = 0; i < ch.getLength(); i++) {
            Node n = ch.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            Element e = (Element) n;
            if ("Attr".equals(e.getLocalName())) continue;
            if ("Id".equals(e.getLocalName())) {
                String name = e.getAttribute("value");
                if (name == null || name.isBlank()) continue;
                String cType = useConcreteEnumTypes
                        ? cEnumTypeFromTypref(findAncestorMachine(operation), e)
                        : null;
                if (cType == null || cType.isBlank()) {
                    cType = ghostParamTypeFromPrecondition(operation, name.trim());
                }
                if (cType == null || cType.isBlank()) {
                    cType = cGhostParamTypeFromTypref(operation, e);
                }
                out.add(new GhostOperationsCiGenerator.Param(cType, sanitizeCIdent(name)));
            }
        }
        return out;
    }

    /**
     * Tipo C do parâmetro ghost a partir do {@code Precondition} (ex. {@code ee : NAT} →
     * {@code int}; {@code xx : S --> T} → {@code int *}; relação {@code POW(A*B)} → {@code int *}).
     * Nos {@code ensures}, escalares {@code int} são convertidos para {@code integer} via cast.
     */
    private static String ghostParamTypeFromPrecondition(Element operation, String paramName) {
        Element pre = BxmlDomUtils.firstChildElement(operation, "Precondition");
        if (pre == null) {
            return null;
        }
        return findMembershipTypeForParam(pre, paramName);
    }

    private static String findMembershipTypeForParam(Element pred, String paramName) {
        if (pred == null) {
            return null;
        }
        String ln = pred.getLocalName();
        if ("Precondition".equals(ln)) {
            NodeList nl = pred.getChildNodes();
            for (int i = 0; i < nl.getLength(); i++) {
                Node n = nl.item(i);
                if (n.getNodeType() != Node.ELEMENT_NODE) continue;
                Element ch = (Element) n;
                if ("Attr".equals(ch.getLocalName())) continue;
                String t = findMembershipTypeForParam(ch, paramName);
                if (t != null && !t.isBlank()) {
                    return t;
                }
            }
            return null;
        }
        if ("Exp_Comparison".equals(ln)) {
            String op = BxmlDomUtils.normalizeColonLikeOp(pred.getAttribute("op"));
            if (":".equals(op)) {
                Element[] pair = BxmlExpressionToAcsl.twoDirectExpChildren(pred);
                if (pair[0] != null
                        && "Id".equals(pair[0].getLocalName())
                        && paramName.equals(pair[0].getAttribute("value").trim())
                        && pair[1] != null) {
                    return cGhostParamTypeFromMembershipRhs(pair[1]);
                }
            }
            return null;
        }
        if ("Nary_Pred".equals(ln)) {
            NodeList nl = pred.getChildNodes();
            for (int i = 0; i < nl.getLength(); i++) {
                Node n = nl.item(i);
                if (n.getNodeType() != Node.ELEMENT_NODE) continue;
                Element ch = (Element) n;
                if ("Attr".equals(ch.getLocalName())) continue;
                String t = findMembershipTypeForParam(ch, paramName);
                if (t != null && !t.isBlank()) {
                    return t;
                }
            }
            return null;
        }
        if ("Unary_Pred".equals(ln)) {
            Element inner = GhostOperationsCiGenerator.firstPredChildElement(pred);
            return findMembershipTypeForParam(inner, paramName);
        }
        if ("Binary_Pred".equals(ln)) {
            Element[] pair = BxmlDomUtils.twoDirectPredChildren(pred);
            if (pair[0] != null) {
                String t = findMembershipTypeForParam(pair[0], paramName);
                if (t != null && !t.isBlank()) {
                    return t;
                }
            }
            if (pair[1] != null) {
                return findMembershipTypeForParam(pair[1], paramName);
            }
        }
        return null;
    }

    /**
     * Lado direito de {@code v : RHS} no precondition → tipo ACSL do parâmetro em
     * {@code ghost_operations.ci} (sem tipos lógicos como {@code Relation_*}).
     */
    private static String cGhostParamTypeFromMembershipRhs(Element rhs) {
        if (rhs == null) {
            return null;
        }
        if ("Id".equals(rhs.getLocalName())) {
            String v = rhs.getAttribute("value");
            if (v == null) {
                v = "";
            }
            return switch (v.trim()) {
                case "NAT", "INTEGER", "INT" -> "int";
                case "BOOL" -> "int";
                default -> null;
            };
        }
        if (BxmlExpressionToAcsl.isFunctionArrowType(rhs)) {
            return "int *";
        }
        if ("Unary_Exp".equals(rhs.getLocalName()) && "POW".equals(rhs.getAttribute("op"))) {
            Element inner = BxmlDomUtils.firstNonAttrElementChild(rhs);
            if (inner != null
                    && "Binary_Exp".equals(inner.getLocalName())
                    && "*".equals(trimOp(inner.getAttribute("op")))) {
                return "int *";
            }
        }
        return null;
    }

    private static String trimOp(String op) {
        return op == null ? "" : op.trim();
    }

    /** Fallback a partir de {@code typref} + {@code TypeInfos}: relações → {@code integer *}. */
    private static String cGhostParamTypeFromTypref(Element operation, Element paramId) {
        Element machine = findAncestorMachine(operation);
        if (machine == null) {
            return "int";
        }
        String tr = paramId.getAttribute("typref");
        if (tr == null || tr.isBlank()) {
            return "int";
        }
        try {
            int id = Integer.parseInt(tr.trim());
            BxmlTypeRegistry types = BxmlTypeRegistry.fromMachine(machine);
            String acsl = types.acslVariableLogicTypeFromTypref(id);
            if (acsl != null && acsl.startsWith("Relation_")) {
                return "int *";
            }
        } catch (NumberFormatException ignored) {
            // fall through
        }
        return "int";
    }

    static Element findAncestorMachine(Element el) {
        Node n = el;
        while (n != null) {
            if (n.getNodeType() == Node.ELEMENT_NODE) {
                Element e = (Element) n;
                if ("Machine".equals(e.getLocalName())) {
                    return e;
                }
            }
            n = n.getParentNode();
        }
        return null;
    }

    /**
     * Declaração de parâmetro C em {@code ghost_operations.ci}: {@code int *xx} (sem espaço entre
     * {@code *} e o identificador); escalares mantêm espaço ({@code int ee}).
     */
    static String formatCParameterDecl(String type, String name) {
        if (type == null || type.isBlank()) {
            return name;
        }
        String t = type.trim();
        if (t.endsWith("*")) {
            return t + name;
        }
        return t + " " + name;
    }

    static String sanitizeCIdent(String name) {
        return name.replace('-', '_');
    }

    static String sanitizeGhostFunctionName(String opName) {
        if (opName == null || opName.isBlank()) return "operation";
        if ("INITIALISATION".equalsIgnoreCase(opName)) return "initialisation";
        return opName.replace('-', '_').toLowerCase();
    }

    /** Tipo C para {@code //@ ghost T ghost_<v>;} alinhado ao {@code logic} da máquina. */
    static String ghostCTypeFromLogicType(String logicType) {
        if (logicType == null || logicType.isBlank()) {
            return "int";
        }
        return switch (logicType.trim()) {
            case "boolean" -> "_Bool";
            case "real" -> "double";
            default -> "int";
        };
    }

    /** Tipo {@code logic} ACSL para {@code dummy_ghost_<v>} / variáveis ghost. */
    static String ghostLogicTypeFromInferred(String logicType) {
        if (logicType == null || logicType.isBlank()) {
            return "integer";
        }
        String t = logicType.trim();
        if ("boolean".equals(t) || "integer".equals(t) || "real".equals(t) || "int".equals(t)) {
            return t.equals("int") ? "integer" : t.equals("boolean") ? "integer" : t;
        }
        if (t.startsWith("\\list") || t.startsWith("Set<")) {
            return "integer";
        }
        return "integer";
    }
}
