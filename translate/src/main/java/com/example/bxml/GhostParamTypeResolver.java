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
                String logicType = ctx.types().variableLogicTypeOf(e);
                // Este bloco vive dentro de ghost_operations.ci (front-end isolado, sem os aliases
                // "type Relation<A,B> = ...;"/"type Function_X = ...;" de types.acsl nem os
                // ficheiros _tuple_types.acsl gerados só para o lado real) — um tipo achatado
                // legado (ex. "Relation_Tuple_integer_integer_Set_integer") fica sem tipo
                // declarado nenhum ("no such type"), ao contrário do bloco "dummy_ghost" logo
                // acima, que usa a mesma conversão (GhostTypes) para o mesmo problema. O NOME da constante fica bare (não fica "dummy_"-prefixado, ver
                // comentário em DummyGhostAxiomaticBuilder#format sobre este bloco sobreviver ao
                // merged_code.c), só o TIPO precisa da forma D-prefixada/genérica local.
                result.put(name, "logic " + GhostTypes.of(logicType) + " " + name);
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
            String cType = cParamType(findAncestorMachine(operation), e, useConcreteEnumTypes);
            // saída: ponteiro para o tipo C; um array C já é o ponteiro
            String cPtrType = cType.endsWith("*") ? cType : cType + " *";
            out.add(new GhostOperationsCiGenerator.Param(cPtrType, sanitizeCIdent(name.trim())));
        }
        return out;
    }

    /**
     * Tipo C de um parâmetro de operação no mundo ghost, pelo tipo B do parâmetro (eixo E6e), o
     * mesmo do código C gerado: {@code BOOL} → {@code _Bool}; função/array {@code POW(D*R)} →
     * {@code _Bool *} ou {@code int *} pelo codomínio; conjunto ENUMERADO → o enum do C ({@code
     * <Raiz>__<S>}) quando {@code concreteEnums}, senão {@code int}; inteiro e conjunto diferido →
     * {@code int}. Sem tipo B, AVISO e {@link Unsupported}.
     *
     * @param concreteEnums {@code false} para o {@code void <op>(...)} de {@code ghost_operations.ci}:
     *     esse ficheiro é lido como front-end ISOLADO, antes de qualquer {@code .c}, e o typedef do
     *     enum (ex. {@code RobustFifo__REPORT}, só em {@code RobustFifo_i.c}) é desconhecido lá
     *     ("syntax error ... before or at token"). {@code true} para o {@code predicate ghost__<op>}
     *     do {@code .acsl}, importado depois dos {@code .c}: com {@code int} o Frama-C rejeita
     *     {@code assert ghost__op(ss)} ("invalid implicit conversion from enum to int", P03, P16).
     */
    static String cParamType(Element machine, Element paramId, boolean concreteEnums) {
        BType t = machine == null || !BxmlTypeRegistry.hasTypref(paramId)
                ? new BType.Unknown("parâmetro " + paramId.getAttribute("value") + " sem typref")
                : BxmlTypeRegistry.fromMachine(machine).typeOf(paramId);
        return switch (t) {
            case BType.Scalar sc when sc.kind() == BType.ScalarKind.BOOL -> "_Bool";
            case BType.Scalar sc when sc.kind() == BType.ScalarKind.INTEGER -> "int";
            case BType.Named n -> {
                String enumType = concreteEnums ? cEnumTypeName(machine, n.name()) : null;
                yield enumType != null ? enumType : "int";
            }
            case BType.Pow pow when pow.element() instanceof BType.Product pr ->
                    pr.right() instanceof BType.Scalar sc && sc.kind() == BType.ScalarKind.BOOL ? "_Bool *" : "int *";
            default -> {
                String why = t instanceof BType.Unknown u ? u.reason() : "parâmetro de tipo " + t;
                TranslationWarnings.add("AVISO: " + why + " sem tipo C de parâmetro ghost.");
                yield Unsupported.marker(why);
            }
        };
    }

    /**
     * Nome do typedef C de um conjunto ENUMERADO ({@code <Máquina>__<Conjunto>}, a máquina que o
     * declara: esta ou uma vista), ou {@code null} se {@code setName} não for um conjunto
     * enumerado visível de {@code machine}.
     */
    private static String cEnumTypeName(Element machine, String setName) {
        if (machine == null || setName == null || setName.isBlank()) return null;
        for (BxmlSetsTranslator.EnumeratedSetInfo info : BxmlSetsTranslator.listEnumeratedSets(machine)) {
            // dono = a raiz da cadeia (também para um conjunto declarado num refinamento)
            if (setName.equals(info.setName())) return info.machineName() + "__" + setName;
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
                String cType = cParamType(findAncestorMachine(operation), e, useConcreteEnumTypes);
                out.add(new GhostOperationsCiGenerator.Param(cType, sanitizeCIdent(name)));
            }
        }
        return out;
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

    /**
     * Tipo {@code logic} da âncora {@code dummy_ghost_<v>}: só aparece em {@code reads}, então é
     * sempre {@code integer}, qualquer que seja o tipo da variável.
     */
    static String ghostAnchorLogicType() {
        return "integer";
    }
}
