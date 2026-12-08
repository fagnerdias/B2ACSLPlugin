package com.example.acsl;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Tipos dos termos ACSL e resolução de sobrecarga por unificação (eixo E8a). Uma chamada
 * {@code f(a1, ..)} resolve para as declarações de {@code f} cuja assinatura unifica com os tipos dos
 * argumentos ({@link AcslType#unify}); sem tipo conhecido para um argumento, todas as de mesma
 * aridade ficam (conservador). Os genéricos da declaração que contém o termo são rígidos (só
 * unificam com um genérico da assinatura); um genérico da assinatura que nenhum argumento fixa sai
 * como {@link #UNKNOWN}.
 */
public final class AcslTyping {

    /** Tipo ainda não conhecido: unifica com qualquer tipo. */
    public static final AcslType UNKNOWN = new AcslType.Named("?", List.of());

    private static final AcslType INTEGER = AcslType.named("integer");
    private static final AcslType REAL = AcslType.named("real");
    private static final AcslType BOOLEAN = AcslType.named("boolean");

    /** Assinatura de uma função/predicado lógico ({@code result} nulo = predicado). */
    public record Signature(String name, List<String> generics, List<AcslType> params, AcslType result, Object origin) {}

    /** As assinaturas conhecidas por nome e os sinônimos de tipo. */
    public interface Symbols {
        List<Signature> overloads(String name);

        AcslType.Synonyms synonyms();
    }

    /**
     * Uma chamada (ou constante) de um nome declarado: as assinaturas que servem (vazio = nenhuma serve)
     * e a substituição de cada uma.
     */
    public record Resolution(Expr call, List<Signature> candidates, List<Map<String, AcslType>> substitutions) {}

    private final Symbols symbols;
    private final Collection<String> rigid;
    private final List<Resolution> resolutions = new ArrayList<>();

    private AcslTyping(Symbols symbols, Collection<String> rigid) {
        this.symbols = symbols;
        this.rigid = rigid;
    }

    /**
     * Resolve as chamadas de {@code e} (genéricos rígidos {@code generics}, variáveis livres com os
     * tipos de {@code env}); devolve as resoluções na ordem em que aparecem.
     */
    public static List<Resolution> resolve(Expr e, Map<String, AcslType> env, Collection<String> generics, Symbols symbols) {
        AcslTyping t = new AcslTyping(symbols, generics);
        t.infer(e, new HashMap<>(env));
        return t.resolutions;
    }

    /** Tipo de {@code e}; {@link #UNKNOWN} quando não se sabe. */
    public static AcslType typeOf(Expr e, Map<String, AcslType> env, Collection<String> generics, Symbols symbols) {
        return new AcslTyping(symbols, generics).infer(e, new HashMap<>(env));
    }

    private AcslType infer(Expr e, Map<String, AcslType> env) {
        switch (e.kind) {
            case ID -> {
                if (e.op.equals("\\true") || e.op.equals("\\false")) return BOOLEAN;
                if (e.op.equals("\\result")) return env.getOrDefault("\\result", UNKNOWN);
                if (e.op.startsWith("\\")) return UNKNOWN;
                AcslType bound = env.get(e.op);
                if (bound != null) return bound;
                return call(e, List.of(), env);
            }
            case NUM -> {
                return e.op.matches("[0-9]*\\.[0-9]*([eE][-+]?[0-9]+)?") ? REAL : INTEGER;
            }
            case CALL -> {
                if (e.op.startsWith("\\")) return builtin(e, env);
                return call(e, e.args, env);
            }
            case BIN -> {
                AcslType l = infer(e.args.get(0), env);
                AcslType r = infer(e.args.get(1), env);
                // aritmética de ponteiro: *(a + i) é o elemento de a
                if (l instanceof AcslType.Pointer && (e.op.equals("+") || e.op.equals("-"))) return l;
                if (r instanceof AcslType.Pointer && e.op.equals("+")) return r;
                // l1 ^ l2 entre listas é a concatenação
                if (e.op.equals("^") && (isList(l) || isList(r))) return isList(l) && !isUnknownList(l) ? l : r;
                return switch (e.op) {
                    case "+", "-", "*", "/", "%" -> REAL.equals(l) || REAL.equals(r) ? REAL : INTEGER;
                    case "<<", ">>", "&", "|", "^" -> INTEGER;
                    default -> BOOLEAN;
                };
            }
            case CHAIN, AND, OR -> {
                for (Expr a : e.args) infer(a, env);
                return BOOLEAN;
            }
            case UN -> {
                AcslType x = infer(e.args.get(0), env);
                return switch (e.op) {
                    case "!" -> BOOLEAN;
                    case "-", "+" -> x;
                    case "~" -> INTEGER;
                    case "*" -> x instanceof AcslType.Pointer p ? p.target() : UNKNOWN;
                    default -> UNKNOWN;
                };
            }
            case TERNARY -> {
                infer(e.args.get(0), env);
                AcslType a = infer(e.args.get(1), env);
                AcslType b = infer(e.args.get(2), env);
                return UNKNOWN.equals(a) ? b : a;
            }
            case BINDER -> {
                Map<String, AcslType> inner = new HashMap<>(env);
                for (Expr.Decl d : e.decls) inner.put(d.name(), type(d.type()));
                infer(e.args.get(0), inner);
                return e.op.equals("\\lambda") ? UNKNOWN : BOOLEAN;
            }
            case LET -> {
                AcslType v = infer(e.args.get(0), env);
                Map<String, AcslType> inner = new HashMap<>(env);
                inner.put(e.op, v);
                return infer(e.args.get(1), inner);
            }
            case INDEX -> {
                AcslType a = infer(e.args.get(0), env);
                infer(e.args.get(1), env);
                return a instanceof AcslType.Pointer p ? p.target() : UNKNOWN;
            }
            case CAST -> {
                infer(e.args.get(0), env);
                return type(e.op);
            }
            case LIST -> {
                AcslType elem = UNKNOWN;
                for (Expr a : e.args) {
                    AcslType t = infer(a, env);
                    if (UNKNOWN.equals(elem)) elem = t;
                }
                return AcslType.named("\\list", elem.logical());
            }
            case FIELD, RANGE -> {
                for (Expr a : e.args) infer(a, env);
                return UNKNOWN;
            }
            default -> {
                return UNKNOWN;
            }
        }
    }

    private AcslType builtin(Expr e, Map<String, AcslType> env) {
        List<AcslType> args = new ArrayList<>();
        for (Expr a : e.args) args.add(infer(a, env));
        AcslType first = args.isEmpty() ? UNKNOWN : args.get(0);
        return switch (e.op) {
            case "\\length", "\\abs", "\\numof" -> INTEGER;
            case "\\nth" -> first instanceof AcslType.Named n && n.name().equals("\\list") && n.args().size() == 1
                    ? n.args().get(0) : UNKNOWN;
            case "\\concat", "\\old", "\\at", "\\max", "\\min", "\\repeat" -> first;
            // \Cons(h, t): a lista t, ou a lista dos elementos do tipo de h
            case "\\Cons" -> args.size() == 2 && isList(args.get(1)) && !isUnknownList(args.get(1))
                    ? args.get(1) : AcslType.named("\\list", first.logical());
            default -> UNKNOWN;
        };
    }

    /** {@code name(args)} (ou constante, sem {@code args}) pelas assinaturas que unificam. */
    private AcslType call(Expr e, List<Expr> argExprs, Map<String, AcslType> env) {
        List<AcslType> args = new ArrayList<>();
        for (Expr a : argExprs) args.add(rigidOrUnknown(infer(a, env)));
        List<Signature> fits = new ArrayList<>();
        List<Map<String, AcslType>> substs = new ArrayList<>();
        List<Signature> overloads = symbols.overloads(e.op);
        for (Signature s : overloads) {
            if (s.params().size() != args.size()) continue;
            Map<String, AcslType> subst = new LinkedHashMap<>();
            for (int i = 0; i < args.size() && subst != null; i++) {
                subst = AcslType.unify(s.params().get(i), args.get(i), subst, symbols.synonyms());
            }
            if (subst != null) {
                fits.add(s);
                substs.add(subst);
            }
        }
        // nenhuma assinatura serve (aridade ou tipos): resolução vazia, para quem a lê avisar
        resolutions.add(new Resolution(e, List.copyOf(fits), List.copyOf(substs)));
        if (fits.isEmpty()) return UNKNOWN;
        if (fits.size() > 1) return UNKNOWN;
        Signature s = fits.get(0);
        if (s.result() == null) return BOOLEAN;
        Map<String, AcslType> subst = new LinkedHashMap<>(substs.get(0));
        for (String g : s.generics()) subst.putIfAbsent(g, UNKNOWN);
        return s.result().substitute(subst);
    }

    private static boolean isList(AcslType t) {
        return t instanceof AcslType.Named n && n.name().equals("\\list") && n.args().size() == 1;
    }

    /** {@code [| |]}: lista de elemento ainda desconhecido. */
    private static boolean isUnknownList(AcslType t) {
        return isList(t) && UNKNOWN.equals(((AcslType.Named) t).args().get(0));
    }

    /** Genérico que não é da declaração atual (resto de uma assinatura) vale como desconhecido. */
    private AcslType rigidOrUnknown(AcslType t) {
        return t.map(x -> x instanceof AcslType.Var v && !rigid.contains(v.name()) ? UNKNOWN : null);
    }

    private AcslType type(String text) {
        try {
            return AcslType.parse(text, rigid);
        } catch (RuntimeException ex) {
            return UNKNOWN;
        }
    }
}
