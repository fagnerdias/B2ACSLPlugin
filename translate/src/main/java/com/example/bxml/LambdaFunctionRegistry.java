package com.example.bxml;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Registo de funções lambda B ({@code % x.(P | E)}) extraídas durante a tradução BXML→ACSL.
 *
 * <p>Cada lambda é transformada numa declaração nomeada — {@code lambda_func01}, {@code
 * lambda_func02}, … (contador único, partilhado pelas três formas abaixo, na ordem de registo; uma
 * definição idêntica a uma já registada devolve o mesmo nome) —
 * recolhida num bloco {@code axiomatic lambda_functions { … }} inserido no {@code .acsl} gerado.
 * Nunca {@code \lambda} nativo do ACSL: este não compõe com o resto do sistema de tipos B2ACSL
 * baseado em ADTs ({@code Function<A,B>}, {@code \list}, …) — não pode ser passado a funções da lib
 * como {@code restrict_front}/{@code function_to_list}, que esperam esses ADTs, não uma função ACSL
 * nativa de primeira classe.
 *
 * <p>Três formas, conforme o domínio {@code D} de {@code % x.(x : D | E)}:
 * <ul>
 *   <li><b>predicate</b> — corpo booleano, {@code D} não-intervalo/múltiplas variáveis ligadas
 *       (modelo de mapa): {@code predicate nome(params) = corpo;}, ou declaração + axioma guardado
 *       se {@code D} não for {@code \true} trivial (função PARCIAL de B — indefinida fora de
 *       {@code D}).</li>
 *   <li><b>function</b> — como acima, mas corpo valorado: {@code logic tipo nome(params) = corpo;}.</li>
 *   <li><b>sequence builder</b> — {@code D = lo..hi} (uma só variável ligada, domínio intervalo
 *       literal): {@code D} é uma sequência B, modelada como função lógica RECURSIVA que constrói
 *       um {@code \list<T>} elemento a elemento via {@code \concat}, acompanhada de dois lemas-ponte
 *       ({@code _length}, {@code _nth}) sem os quais o WP não consegue relacionar a recursão com
 *       igualdade de listas.</li>
 * </ul>
 *
 * <p>Uma lambda em posição de operando (nem {@code V = %..}, nem {@code V := %..}) que não é
 * sequência é um <b>termo de relação</b>: {@code logic Relation<D,R> nome(livres);} com o axioma de
 * pertinência {@code belongs(couple(x, y), nome(livres)) <==> (P(x) && y == E(x))} (eixo E7b). Os
 * tipos das variáveis ligadas e do valor vêm do tipo B da lambda ({@link LambdaSignature}).
 *
 * <p>O registo é mutável e partilhado via {@link BxmlTranslateContext#lambdaRegistry()}.
 */
public final class LambdaFunctionRegistry implements HelperIdentity.Registry {

    /**
     * Definição de uma função lambda extraída.
     *
     * @param freeVarTypes tipo ACSL de cada entrada de {@code freeVarNames} (mesma ordem/tamanho);
     *     {@code null}/vazio em qualquer posição cai para {@code integer}.
     * @param body para predicate/function: o corpo completo; para sequence builder: o corpo com a
     *     variável ligada substituída pelo parâmetro de recursão {@code lo} (ex. {@code
     *     function_apply(array, (lo - 1))}).
     * @param returnType {@code null} ⇒ predicate; senão o tipo de retorno (function) ou o tipo do
     *     ELEMENTO {@code T} de {@code \list<T>} (sequence builder).
     * @param guard predicado de domínio B (predicate/function apenas) — {@code null}/{@code \true}
     *     ⇒ definição incondicional; senão declaração sem corpo + axioma guardado (função PARCIAL).
     * @param sequenceBuilder {@code true} ⇒ forma "sequence builder" (recursiva sobre {@code \list}).
     * @param bodyForLoPlusK sequence builder apenas: corpo com a variável ligada substituída por
     *     {@code (lo + k)}, usado no lema {@code _nth}.
     * @param boundVarTypes tipo ACSL de cada variável ligada ({@link LambdaSignature#boundTypes()})
     * @param relationType termo de relação apenas: o tipo da lambda ({@code Relation<D,R>});
     *     {@code null} nas outras formas
     * @param structuralRange termo de relação apenas: o valor compara-se por {@code equals}
     */
    public record LambdaEntry(
            String name,
            List<String> freeVarNames,
            List<String> freeVarTypes,
            List<String> boundVarNames,
            String body,
            String returnType,
            String guard,
            boolean sequenceBuilder,
            String bodyForLoPlusK,
            List<String> boundVarTypes,
            String relationType,
            boolean structuralRange) {}

    private int counter = 0;
    private final List<LambdaEntry> entries = new ArrayList<>();
    /**
     * Definição (entrada com nome vazio) → nome já dado. Um lambda traduzido duas vezes (ex. os dois
     * lados de {@code V = %…} e depois a forma pontual) ou repetido (invariante e colagem) reaproveita
     * a função em vez de gerar uma cópia morta com outro número.
     */
    private final Map<LambdaEntry, String> namesByDefinition = new HashMap<>();

    /** Definição registada → nome ({@link HelperIdentity}, eixo E7d). */
    @Override
    public java.util.Map<?, String> definitions() {
        return java.util.Collections.unmodifiableMap(namesByDefinition);
    }

    /**
     * Regista uma nova função lambda de corpo booleano (modelo de mapa) e retorna o nome gerado
     * ({@code lambda_funcNN}), declarada como {@code predicate}.
     *
     * @param freeVarNames  variáveis livres (parâmetros da operação referenciados no corpo/guarda)
     * @param freeVarTypes  tipo ACSL de cada uma (mesma ordem); {@code null} ⇒ {@code integer}
     * @param boundVarNames variáveis ligadas pelo operador {@code %}
     * @param bodyPredicate corpo já traduzido para ACSL (predicado)
     * @param guard ver {@link LambdaEntry#guard()}
     */
    public String register(
            List<String> freeVarNames, List<String> freeVarTypes, List<String> boundVarNames,
            List<String> boundVarTypes, String bodyPredicate, String guard) {
        return registerEntry(new LambdaEntry(
                "", freeVarNames, freeVarTypes, boundVarNames, bodyPredicate, null, guard, false, null,
                boundVarTypes, null, false));
    }

    /**
     * Regista uma nova função lambda de corpo valorado (modelo de mapa) e retorna o nome gerado
     * ({@code lambda_funcNN}), declarada como {@code logic returnType nome(...) = corpo;} (ou
     * declaração+axioma guardado se {@code guard} não for trivial).
     *
     * @param returnType tipo lógico ACSL do corpo (ex.: {@code integer})
     * @param guard ver {@link LambdaEntry#guard()}
     */
    public String registerFunction(
            List<String> freeVarNames, List<String> freeVarTypes, List<String> boundVarNames,
            List<String> boundVarTypes, String body, String returnType, String guard) {
        return registerEntry(new LambdaEntry(
                "", freeVarNames, freeVarTypes, boundVarNames, body, returnType, guard, false, null,
                boundVarTypes, null, false));
    }

    /**
     * Regista uma lambda como termo de relação ({@code logic relationType nome(livres);} + axioma de
     * pertinência) e retorna o nome gerado.
     *
     * @param rangeType tipo do valor; {@code null} ⇒ corpo predicado ({@code (y == \true) <==> Q})
     * @param structuralRange o valor compara-se por {@code equals} (conjunto, relação)
     */
    public String registerRelation(
            List<String> freeVarNames, List<String> freeVarTypes, List<String> boundVarNames,
            List<String> boundVarTypes, String relationType, String rangeType, boolean structuralRange,
            String body, String guard) {
        if (Unsupported.in(relationType) || Unsupported.in(rangeType)) {
            return Unsupported.propagate(relationType, rangeType);
        }
        return registerEntry(new LambdaEntry(
                "", freeVarNames, freeVarTypes, boundVarNames, body, rangeType, guard, false, null,
                boundVarTypes, relationType, structuralRange));
    }

    /**
     * Regista uma nova função lambda como "sequence builder" (domínio {@code lo..hi}, uma variável
     * ligada) — função lógica RECURSIVA que constrói {@code \list<elementType>} via {@code \concat},
     * mais os lemas-ponte {@code _length}/{@code _nth}. Retorna o nome gerado.
     *
     * @param freeVarNames  variáveis livres (ex.: {@code array})
     * @param freeVarTypes  tipo ACSL de cada uma (ex.: {@code Function_int_int})
     * @param elementType tipo do elemento da lista (tipo do corpo {@code E})
     * @param bodyForLo corpo com a variável ligada substituída por {@code lo}
     * @param bodyForLoPlusK corpo com a variável ligada substituída por {@code (lo + k)}
     */
    public String registerSequenceBuilder(
            List<String> freeVarNames, List<String> freeVarTypes, String elementType,
            String bodyForLo, String bodyForLoPlusK) {
        return registerEntry(new LambdaEntry(
                "", freeVarNames, freeVarTypes, List.of(), bodyForLo, elementType, null, true, bodyForLoPlusK,
                List.of(), null, false));
    }

    private String registerEntry(LambdaEntry d) {
        if (Unsupported.in(d.body()) || Unsupported.in(d.guard()) || Unsupported.in(d.bodyForLoPlusK())
                || Unsupported.in(d.returnType()) || d.boundVarTypes().stream().anyMatch(Unsupported::in)) {
            // definição sem tradução: nada é registado; o marcador no lugar do nome derruba a
            // unidade que chama a lambda (WARNING na montagem dela)
            return Unsupported.propagate(java.util.stream.Stream.concat(
                    java.util.stream.Stream.of(d.body(), d.guard(), d.bodyForLoPlusK(), d.returnType()),
                    d.boundVarTypes().stream()).toArray(String[]::new));
        }
        LambdaEntry definition =
                new LambdaEntry(
                        "",
                        List.copyOf(d.freeVarNames()),
                        d.freeVarTypes() == null ? List.of() : List.copyOf(d.freeVarTypes()),
                        List.copyOf(d.boundVarNames()),
                        d.body(),
                        d.returnType(),
                        d.guard(),
                        d.sequenceBuilder(),
                        d.bodyForLoPlusK(),
                        List.copyOf(d.boundVarTypes()),
                        d.relationType(),
                        d.structuralRange());
        String existing = namesByDefinition.get(definition);
        if (existing != null) {
            return existing;
        }
        counter++;
        String name = String.format("lambda_func%02d", counter);
        entries.add(
                new LambdaEntry(
                        name,
                        definition.freeVarNames(),
                        definition.freeVarTypes(),
                        definition.boundVarNames(),
                        definition.body(),
                        definition.returnType(),
                        definition.guard(),
                        definition.sequenceBuilder(),
                        definition.bodyForLoPlusK(),
                        definition.boundVarTypes(),
                        definition.relationType(),
                        definition.structuralRange()));
        namesByDefinition.put(definition, name);
        return name;
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    /** Nomes das funções registadas, na ordem. */
    public List<String> names() {
        return entries.stream().map(LambdaEntry::name).toList();
    }

    public int size() {
        return entries.size();
    }

    /**
     * Formata o bloco {@code axiomatic lambda_functions { … }} com todos os predicados registados.
     */
    public String formatAxiomaticBlock() {
        return formatAxiomaticBlockFrom(0);
    }

    /**
     * Formata o bloco incluindo apenas as entradas a partir de {@code fromIndex} (exclusive das
     * anteriores, já emitidas). Retorna {@code ""} se não houver entradas novas.
     */
    public String formatAxiomaticBlockFrom(int fromIndex) {
        List<LambdaEntry> slice = entries.subList(fromIndex, entries.size());
        if (slice.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        sb.append("axiomatic lambda_functions {\n");
        for (LambdaEntry e : slice) {
            if (e.sequenceBuilder()) {
                appendSequenceBuilder(sb, e);
                continue;
            }
            if (e.relationType() != null) {
                appendRelation(sb, e);
                continue;
            }
            boolean isFunction = e.returnType() != null && !e.returnType().isBlank();
            String kind = isFunction ? "logic " + e.returnType() + " " : "predicate ";
            List<String> argNames = new ArrayList<>(e.freeVarNames());
            argNames.addAll(e.boundVarNames());
            String paramList = String.join(", ", typedParams(e.freeVarNames(), e.freeVarTypes(), e.boundVarNames(), e.boundVarTypes()));
            String call = e.name() + "(" + String.join(", ", argNames) + ")";

            boolean hasGuard = e.guard() != null && !e.guard().isBlank()
                    && !"\\true".equals(e.guard().trim());
            if (hasGuard) {
                // % é PARCIAL: declara sem corpo e restringe só dentro do domínio (guarda) — fora
                // dele nome(...) fica sem valor definido, tal como em B.
                sb.append("  ").append(kind).append(e.name()).append("(").append(paramList).append(");\n");
                sb.append("  axiom ").append(e.name()).append("_def:\n");
                sb.append("    \\forall ").append(paramList).append(";\n");
                sb.append("      (").append(e.guard()).append(") ==> (")
                        .append(call).append(isFunction ? " == " : " <==> ").append(e.body()).append(");\n\n");
            } else {
                sb.append("  ").append(kind).append(call).append(" =\n    ").append(e.body()).append(";\n\n");
            }
        }
        sb.append("}\n");
        return sb.toString();
    }

    private static List<String> typedParams(
            List<String> freeVarNames, List<String> freeVarTypes, List<String> boundVarNames,
            List<String> boundVarTypes) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < freeVarNames.size(); i++) {
            out.add(freeVarType(freeVarTypes, i) + " " + freeVarNames.get(i));
        }
        for (int i = 0; i < boundVarNames.size(); i++) {
            out.add(boundVarTypes.get(i) + " " + boundVarNames.get(i));
        }
        return out;
    }

    /**
     * Termo de relação: {@code logic Relation<D,R> nome(livres);} e o axioma de pertinência
     * {@code \forall livres, ligadas, R y; belongs(couple(x, y), nome(livres)) <==> (P && y == E)}.
     * Mais de uma variável ligada: o ponto é o par achatado à esquerda, como o maplet de B.
     */
    private static void appendRelation(StringBuilder sb, LambdaEntry e) {
        List<String> typedFree = typedParams(e.freeVarNames(), e.freeVarTypes(), List.of(), List.of());
        String call = e.freeVarNames().isEmpty() ? e.name() : e.name() + "(" + String.join(", ", e.freeVarNames()) + ")";
        String decl = e.freeVarNames().isEmpty() ? e.name() : e.name() + "(" + String.join(", ", typedFree) + ")";
        java.util.Set<String> taken = new java.util.LinkedHashSet<>(e.freeVarNames());
        taken.addAll(e.boundVarNames());
        String y = taken.contains("y") ? HelperBuilder.freshName("y", taken) : "y";
        String point = null;
        for (String v : e.boundVarNames()) {
            point = point == null ? v : "couple(" + point + ", " + v + ")";
        }
        List<String> binders = new ArrayList<>(typedFree);
        binders.addAll(typedParams(List.of(), List.of(), e.boundVarNames(), e.boundVarTypes()));
        binders.add((e.returnType() == null ? "boolean" : e.returnType()) + " " + y);
        String value = e.returnType() == null
                ? "((" + y + " == \\true) <==> (" + e.body() + "))"
                : e.structuralRange() ? "equals(" + y + ", " + e.body() + ")" : "(" + y + " == " + e.body() + ")";
        boolean hasGuard = e.guard() != null && !e.guard().isBlank() && !"\\true".equals(e.guard().trim());
        sb.append("  logic ").append(e.relationType()).append(" ").append(decl).append(";\n");
        sb.append("  axiom ").append(e.name()).append("_def:\n");
        sb.append("    \\forall ").append(String.join(", ", binders)).append(";\n");
        sb.append("      belongs(couple(").append(point).append(", ").append(y).append("), ").append(call)
                .append(") <==> ").append(hasGuard ? "((" + e.guard() + ") && " + value + ")" : value)
                .append(";\n\n");
    }

    private static String freeVarType(List<String> freeVarTypes, int index) {
        if (freeVarTypes == null || index >= freeVarTypes.size()) return "integer";
        String t = freeVarTypes.get(index);
        return t == null || t.isBlank() ? "integer" : t;
    }

    /**
     * Emite a forma "sequence builder": função lógica recursiva {@code \list<T>} + lemas-ponte
     * {@code _length}/{@code _nth} — ver {@link #registerSequenceBuilder}.
     */
    private static void appendSequenceBuilder(StringBuilder sb, LambdaEntry e) {
        List<String> typedFree = typedParams(e.freeVarNames(), e.freeVarTypes(), List.of(), List.of());
        String freeParamsPrefix = typedFree.isEmpty() ? "" : String.join(", ", typedFree) + ", ";
        String freeArgsPrefix = e.freeVarNames().isEmpty() ? "" : String.join(", ", e.freeVarNames()) + ", ";
        String elementType = (e.returnType() == null || e.returnType().isBlank()) ? "integer" : e.returnType();
        String name = e.name();

        sb.append("  logic \\list<").append(elementType).append("> ").append(name)
                .append("(").append(freeParamsPrefix).append("integer lo, integer hi) =\n")
                .append("      lo > hi ? \\Nil\n")
                .append("              : \\concat([| ").append(e.body()).append(" |],\n")
                .append("                        ").append(name).append("(").append(freeArgsPrefix)
                .append("lo + 1, hi));\n\n");

        sb.append("  lemma ").append(name).append("_length:\n")
                .append("    \\forall ").append(freeParamsPrefix).append("integer lo, hi;\n")
                .append("      \\length(").append(name).append("(").append(freeArgsPrefix)
                .append("lo, hi)) == (hi < lo ? 0 : hi - lo + 1);\n\n");

        sb.append("  lemma ").append(name).append("_nth:\n")
                .append("    \\forall ").append(freeParamsPrefix).append("integer lo, hi, k;\n")
                .append("      0 <= k <= hi - lo ==>\n")
                .append("        \\nth(").append(name).append("(").append(freeArgsPrefix)
                .append("lo, hi), k) == ").append(e.bodyForLoPlusK()).append(";\n\n");
    }
}
