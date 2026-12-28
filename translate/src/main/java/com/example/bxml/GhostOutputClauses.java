package com.example.bxml;

import com.example.acsl.AcslLexer;
import com.example.acsl.AcslParser;
import com.example.acsl.AcslPrinter;
import com.example.acsl.Expr;
import com.example.acsl.Expr.Kind;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Tira do {@code ensures} da função ghost o que fala das saídas da operação.
 *
 * <p>A função ghost é chamada no {@code return}, com as saídas já escritas pelo C, e só atribui o
 * estado ({@code assigns ghost_v}). Um {@code ensures} dela sobre {@code *saida} não é garantido por
 * ninguém: o WP o supõe, e a cláusula da saída do contrato real sai provada por hipótese mesmo com o
 * C errado. Para o ghost, a saída é uma <strong>entrada</strong>:
 *
 * <ul>
 *   <li><b>A.</b> cláusula que só fala de saídas: sai do ghost; o contrato real já a tem. Idem para a
 *       que lê o estado final mas não o define, quando outra cláusula o define (P10 {@code retirar});
 *   <li><b>B.</b> cláusula que mistura saída e estado ({@code ANY}, {@code CHOICE}): o que ela diz da
 *       saída vira {@code requires}, obrigação do C na chamada, e o {@code ensures} fica com o estado.
 *       A variável do {@code ANY} que a saída fixa ({@code *rr == xx}) é substituída por ela, e o
 *       estado final citado junto da saída, pela sua definição ({@code Todo == \old(Todo) - {..}}).
 * </ul>
 *
 * <p>O {@code requires} garante que há um estado final que satisfaz o {@code ensures} para os valores
 * que o C pôs nas saídas: do lado do estado só ficam igualdades {@code v == E}, com {@code E} lido no
 * estado inicial, que definem {@code v} para qualquer {@code E}. O que não tem essa forma não é
 * separado: a cláusula sai do ghost (supor menos nunca prova demais) e vai para {@link
 * Contract#notSeparated}, que o chamador transforma em WARNING.
 */
final class GhostOutputClauses {

    /** Cláusulas da função ghost depois da separação; {@code notSeparated} são as que saíram sem ela. */
    record Contract(List<String> requires, List<String> ensures, List<String> notSeparated) {}

    private static final String OLD = "\\old";
    private static final Set<String> GENERIC_CONSTRUCTORS = Set.of("couple", "singleton");

    /** O formato da cláusula não permite separar saída e estado. */
    private static final class NotSeparable extends RuntimeException {
        NotSeparable() {
            super(null, null, false, false);
        }
    }

    /** O que uma fórmula exige das saídas ({@code requires}) e o que garante do estado. */
    private record Split(List<Expr> requires, List<Expr> ensures) {}

    private final Set<String> outputs;
    private final Set<String> state;

    private GhostOutputClauses(Set<String> outputs, Set<String> state) {
        this.outputs = outputs;
        this.state = state;
    }

    /**
     * @param ensures cláusulas da função ghost, já no texto do {@code .ci}
     * @param outputs parâmetros de saída da operação
     * @param ghostState nomes lógicos das variáveis que a função ghost atribui ({@code dummy_v})
     * @param realStateWritten nomes lógicos das variáveis reais que a operação altera: no {@code
     *     return} o valor de entrada delas já não existe, e uma cláusula que as leia não é separada
     */
    static Contract separate(
            List<String> ensures,
            Collection<String> outputs,
            Collection<String> ghostState,
            Collection<String> realStateWritten) {
        if (ensures.isEmpty() || outputs.isEmpty()) {
            return new Contract(List.of(), ensures, List.of());
        }
        GhostOutputClauses g = new GhostOutputClauses(Set.copyOf(outputs), Set.copyOf(ghostState));
        List<Expr> parsed = new ArrayList<>();
        for (String e : ensures) {
            parsed.add(parse(e));
        }
        List<String> requires = new ArrayList<>();
        List<String> kept = new ArrayList<>();
        List<String> notSeparated = new ArrayList<>();
        for (int i = 0; i < ensures.size(); i++) {
            String text = ensures.get(i);
            Expr e = parsed.get(i);
            if (e == null ? !GhostStateClauses.mentionsAny(text, outputs) : !mentions(e, g.outputs)) {
                kept.add(text);
                continue;
            }
            if (e != null && (!mentions(e, g.state) || g.onlyReadsState(e, i, parsed))) {
                continue;
            }
            try {
                if (e == null || !disjoint(e.freeTermNames(), realStateWritten)) {
                    throw new NotSeparable();
                }
                Split s = g.split(e, Map.of());
                s.requires().forEach(r -> requires.add(AcslPrinter.print(r)));
                s.ensures().forEach(r -> kept.add(AcslPrinter.print(r)));
            } catch (NotSeparable ex) {
                notSeparated.add(text);
            }
        }
        return new Contract(requires, kept, notSeparated);
    }

    private static Expr parse(String clause) {
        try {
            return AcslParser.parse(clause);
        } catch (AcslLexer.ParseException ex) {
            return null;
        }
    }

    // ---- caso A -------------------------------------------------------------------------------

    /**
     * {@code true} se todas as variáveis de estado que a cláusula {@code i} cita no estado final são
     * definidas, sob a mesma guarda ou sem guarda, por uma cláusula que não fala de saídas (e por isso
     * fica no ghost): o estado já tem quem o dê, e esta só restringe a saída.
     */
    private boolean onlyReadsState(Expr clause, int i, List<Expr> clauses) {
        Set<String> guards = new LinkedHashSet<>();
        Expr body = clause;
        while (body.isBin("==>")) {
            guards.add(body.args.get(0).print());
            body = body.args.get(1);
        }
        Set<String> read = new LinkedHashSet<>();
        for (String v : state) {
            if (mentions(clause, Set.of(v))) {
                read.add(v);
            }
        }
        for (int k = 0; k < clauses.size(); k++) {
            Expr other = clauses.get(k);
            if (k == i || other == null || mentions(other, outputs)) {
                continue;
            }
            boolean sameGuards = true;
            while (other.isBin("==>")) {
                sameGuards &= guards.contains(other.args.get(0).print());
                other = other.args.get(1);
            }
            if (sameGuards) {
                for (Expr c : conjuncts(other)) {
                    String v = equalityTarget(c);
                    if (v != null && !mentions(c.args.get(1), state)) {
                        read.remove(v);
                    }
                }
            }
        }
        return read.isEmpty();
    }

    // ---- caso B -------------------------------------------------------------------------------

    /** Separa {@code e}; {@code defined} são as definições do estado final já conhecidas à volta. */
    private Split split(Expr e, Map<String, Expr> defined) {
        if (e.isBin("==>")) {
            Expr guard = e.args.get(0);
            requireNoFinalState(guard);
            Split s = split(e.args.get(1), defined);
            return new Split(
                    implied(withoutOld(guard), s.requires()), implied(guard, s.ensures()));
        }
        if (e.kind == Kind.LET) {
            requireNoFinalState(e.args.get(0));
            Split s = split(e.args.get(1), defined);
            return new Split(
                    let(e.op, withoutOld(e.args.get(0)), s.requires()), let(e.op, e.args.get(0), s.ensures()));
        }
        if (e.isBin("||") || e.kind == Kind.OR) {
            return splitDisjunction(e, defined);
        }
        if (e.kind == Kind.BINDER && e.op.equals("\\exists")) {
            return splitExists(e, defined);
        }
        return splitConjunction(conjuncts(e), defined);
    }

    /**
     * {@code CHOICE}: o C escolheu um ramo pela saída. Exige-se que a saída caiba em algum ramo; a
     * disjunção inteira fica no {@code ensures}, para o estado ser o do ramo que a saída escolheu.
     */
    private Split splitDisjunction(Expr e, Map<String, Expr> defined) {
        List<Expr> branches = new ArrayList<>();
        flatten(e, "||", Kind.OR, branches);
        List<Expr> required = new ArrayList<>();
        boolean always = false;
        for (Expr b : branches) {
            List<Expr> r = split(b, defined).requires();
            always |= r.isEmpty();
            if (!r.isEmpty()) {
                required.add(and(r));
            }
        }
        return new Split(always ? List.of() : List.of(join("||", required)), List.of(e));
    }

    private Split splitExists(Expr e, Map<String, Expr> defined) {
        List<Expr.Decl> binders = new ArrayList<>(e.decls);
        List<Expr> parts = conjuncts(e.args.get(0));
        for (Expr.Decl d : e.decls) {
            Expr fixed = null;
            Expr value = null;
            for (Expr c : parts) {
                value = valueFixedByOutput(c, d.name(), binders);
                if (value != null) {
                    fixed = c;
                    break;
                }
            }
            if (fixed == null) {
                continue;
            }
            List<Expr> rest = new ArrayList<>();
            for (Expr c : parts) {
                if (c != fixed) {
                    rest.add(substitute(c, d.name(), value, false));
                }
            }
            parts = rest;
            binders.remove(d);
        }
        Split s = splitConjunction(parts, defined);
        if (disjointFromBinders(binders, s.ensures())) {
            return new Split(exists(binders, s.requires()), s.ensures());
        }
        // a saída não fixa uma variável de que o estado depende: o ensures leva o \exists inteiro, com o
        // estado no fim (como o rules), para só dar os estados compatíveis com a saída
        List<Expr> whole = new ArrayList<>();
        for (Expr c : parts) {
            if (!s.ensures().contains(c) && !(isComposite(c) && mentions(c, state))) {
                whole.add(c);
            }
        }
        whole.addAll(s.ensures());
        return new Split(exists(binders, s.requires()), exists(binders, whole));
    }

    /** O valor da variável ligada {@code x} se {@code c} é {@code *saida == x} ({@code equals} num conjunto). */
    private Expr valueFixedByOutput(Expr c, String x, List<Expr.Decl> binders) {
        if (!isEquality(c)) {
            return null;
        }
        for (int side = 0; side < 2; side++) {
            Expr value = c.args.get(1 - side);
            if (c.args.get(side).isId(x)
                    && mentions(value, outputs)
                    && !mentions(value, state)
                    && disjointFromBinders(binders, List.of(value))) {
                return value;
            }
        }
        return null;
    }

    private Split splitConjunction(List<Expr> parts, Map<String, Expr> outer) {
        Map<String, Expr> defined = new LinkedHashMap<>(outer);
        List<Expr> definitions = new ArrayList<>();
        // v == E, com E no estado inicial depois de trocar as variáveis já definidas (Done == Done0 \/ Todo)
        for (boolean grew = true; grew; ) {
            grew = false;
            for (Expr c : parts) {
                String v = definitions.contains(c) ? null : equalityTarget(c);
                if (v == null) {
                    continue;
                }
                Expr value = atEntry(c.args.get(1), defined);
                if (mentions(value, state)) {
                    continue;
                }
                if (defined.put(v, value) != null) {
                    throw new NotSeparable();
                }
                definitions.add(c);
                grew = true;
            }
        }
        List<Expr> requires = new ArrayList<>();
        List<Expr> ensures = new ArrayList<>();
        for (Expr c : parts) {
            if (definitions.contains(c)) {
                ensures.add(c);
                continue;
            }
            Expr atEntry = atEntry(c, defined);
            if (!mentions(atEntry, state)) {
                requires.add(withoutOld(atEntry));
            } else if (isComposite(c)) {
                Split s = split(c, defined);
                requires.addAll(s.requires());
                ensures.addAll(s.ensures());
            } else {
                throw new NotSeparable();
            }
        }
        return new Split(requires, ensures);
    }

    /** {@code e} com o valor final de cada variável de {@code defined} trocado pela sua definição. */
    private static Expr atEntry(Expr e, Map<String, Expr> defined) {
        for (Map.Entry<String, Expr> d : defined.entrySet()) {
            e = substitute(e, d.getKey(), d.getValue(), true);
        }
        return e;
    }

    private static boolean isComposite(Expr e) {
        return e.isBin("==>") || e.isBin("||") || e.kind == Kind.OR || e.kind == Kind.LET
                || (e.kind == Kind.BINDER && e.op.equals("\\exists"));
    }

    // ---- formas ---------------------------------------------------------------------------------

    /** A variável de estado {@code v} se {@code c} é {@code v == E} ou {@code equals(v, E)}; senão {@code null}. */
    private String equalityTarget(Expr c) {
        if (!isEquality(c)) {
            return null;
        }
        Expr v = c.args.get(0);
        return v.kind == Kind.ID && state.contains(v.op) ? v.op : null;
    }

    private static boolean isEquality(Expr c) {
        return c.isBin("==") || (c.kind == Kind.CALL && libName(c.op).equals("equals") && c.args.size() == 2);
    }

    private static String libName(String name) {
        return name.startsWith("dlib_") ? name.substring("dlib_".length()) : name;
    }

    private void requireNoFinalState(Expr e) {
        if (mentions(e, state)) {
            throw new NotSeparable();
        }
    }

    private static List<Expr> conjuncts(Expr e) {
        List<Expr> out = new ArrayList<>();
        flatten(e, "&&", Kind.AND, out);
        return out;
    }

    private static void flatten(Expr e, String op, Kind nary, List<Expr> out) {
        if (e.isBin(op) || e.kind == nary) {
            e.args.forEach(a -> flatten(a, op, nary, out));
        } else {
            out.add(e);
        }
    }

    private static Expr and(List<Expr> parts) {
        return join("&&", parts);
    }

    private static Expr join(String op, List<Expr> parts) {
        return parts.stream().reduce((a, b) -> Expr.bin(op, a, b)).orElseThrow();
    }

    private static List<Expr> implied(Expr guard, List<Expr> parts) {
        return parts.isEmpty() ? parts : List.of(Expr.bin("==>", guard, and(parts)));
    }

    private static List<Expr> let(String name, Expr value, List<Expr> parts) {
        return parts.isEmpty() ? parts : List.of(Expr.let(name, value, and(parts)));
    }

    /** {@code \exists} das variáveis de {@code binders} que {@code parts} usa; sem nenhuma, só as partes. */
    private static List<Expr> exists(List<Expr.Decl> binders, List<Expr> parts) {
        List<Expr.Decl> used = binders.stream()
                .filter(d -> parts.stream().anyMatch(p -> p.freeTermNames().contains(d.name())))
                .toList();
        return used.isEmpty() ? parts : List.of(Expr.binder("\\exists", used, and(parts)));
    }

    private static Set<String> names(List<Expr.Decl> binders) {
        Set<String> out = new LinkedHashSet<>();
        binders.forEach(d -> out.add(d.name()));
        return out;
    }

    private static boolean disjointFromBinders(List<Expr.Decl> binders, List<Expr> parts) {
        return parts.stream().allMatch(p -> disjoint(p.freeTermNames(), names(binders)));
    }

    private static boolean disjoint(Collection<String> a, Collection<String> b) {
        return java.util.Collections.disjoint(a, b);
    }

    /** {@code true} se algum nome ocorre livre em {@code e} fora de {@code \old}. */
    private static boolean mentions(Expr e, Set<String> names) {
        return !disjoint(rebuild(e, x -> isOld(x) ? Expr.num("0") : null).freeTermNames(), names);
    }

    private static boolean isOld(Expr e) {
        return e.kind == Kind.CALL && e.op.equals(OLD) && e.args.size() == 1;
    }

    /** {@code \old(t)} vira {@code t}: na chamada ghost o estado abstrato ainda é o de entrada. */
    private static Expr withoutOld(Expr e) {
        return rebuild(e, x -> isOld(x) ? withoutOld(x.args.get(0)) : null);
    }

    /**
     * {@code e} com {@code value} no lugar do nome {@code name}. Dentro de um construtor genérico
     * ({@code couple}, {@code singleton}, {@code [| |]}) um valor C leva {@code (integer)}, como em
     * {@link CValueToLogic}. {@code finalState}: {@code name} é uma variável de estado, e só o uso
     * fora de {@code \old} é o valor final.
     */
    private static Expr substitute(Expr e, String name, Expr value, boolean finalState) {
        return rebuild(e, x -> {
            if (x.isId(name)) {
                return value;
            }
            if (finalState && isOld(x)) {
                return x;
            }
            if (x.kind == Kind.BINDER || x.kind == Kind.LET) {
                Set<String> bound = x.kind == Kind.LET ? Set.of(x.op) : names(x.decls);
                if (bound.contains(name)) {
                    return x;
                }
                if (!disjoint(bound, value.freeTermNames())) {
                    throw new NotSeparable();
                }
            }
            boolean generic = x.kind == Kind.LIST
                    || (x.kind == Kind.CALL && GENERIC_CONSTRUCTORS.contains(libName(x.op)));
            if (generic && value.kind == Kind.UN && value.op.equals("*") && x.args.stream().anyMatch(a -> a.isId(name))) {
                List<Expr> args = x.args.stream()
                        .map(a -> a.isId(name) ? Expr.cast("integer", value) : substitute(a, name, value, finalState))
                        .toList();
                return x.kind == Kind.LIST ? Expr.list(args) : Expr.call(x.op, args);
            }
            return null;
        });
    }

    /** Cópia de {@code e} em que {@code replace} troca um nó inteiro (ou {@code null} para descer nele). */
    private static Expr rebuild(Expr e, java.util.function.UnaryOperator<Expr> replace) {
        Expr r = replace.apply(e);
        if (r != null) {
            return r;
        }
        if (e.args.isEmpty()) {
            return e;
        }
        List<Expr> a = e.args.stream().map(x -> rebuild(x, replace)).toList();
        Expr out = switch (e.kind) {
            case CALL -> Expr.call(e.op, a);
            case BIN -> Expr.bin(e.op, a.get(0), a.get(1));
            case CHAIN -> Expr.chain(a, List.of(e.op.split(",")));
            case UN -> Expr.un(e.op, a.get(0));
            case TERNARY -> Expr.ternary(a.get(0), a.get(1), a.get(2));
            case BINDER -> Expr.binder(e.op, e.decls, a.get(0));
            case LET -> Expr.let(e.op, a.get(0), a.get(1));
            case INDEX -> Expr.index(a.get(0), a.get(1));
            case FIELD -> Expr.field(a.get(0), e.op);
            case CAST -> Expr.cast(e.op, a.get(0));
            case RANGE -> Expr.range(a.get(0), a.get(1));
            case LIST -> Expr.list(a);
            case AND -> Expr.and(a);
            case OR -> Expr.or(a);
            case ID, NUM, RAW, EMPTY -> e;
        };
        out.parenthesized = e.parenthesized;
        out.sourceText = e.sourceText;
        return out;
    }
}
