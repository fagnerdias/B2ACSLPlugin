package com.example.acsl;

import com.example.acsl.AcslLexer.ParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Tipo ACSL estruturado (eixo E8a): os tipos das declarações da biblioteca, dos ligadores e dos
 * parâmetros, lidos uma vez em árvore e impressos numa forma canônica ({@code Set<Tuple<A,B> >}).
 * {@link #unify} é a base da resolução de sobrecarga (includes, E8b) e da instanciação (E8c).
 */
public sealed interface AcslType {

    /** Construtor ou tipo base: {@code integer}, {@code Set<A>}, {@code \list<A>}, {@code unsigned int}. */
    record Named(String name, List<AcslType> args) implements AcslType {
        public Named {
            args = List.copyOf(args);
        }
    }

    /** Parâmetro genérico da declaração ({@code A}). */
    record Var(String name) implements AcslType {}

    /** Ponteiro C {@code T *}. */
    record Pointer(AcslType target) implements AcslType {}

    /** Tipos C inteiros: na lógica valem como {@code integer}. */
    Set<String> C_INTEGRAL = Set.of(
            "int", "unsigned int", "signed int", "unsigned", "char", "unsigned char", "signed char", "short",
            "unsigned short", "long", "unsigned long", "long long", "unsigned long long", "size_t", "int8_t",
            "int16_t", "int32_t", "int64_t", "uint8_t", "uint16_t", "uint32_t", "uint64_t", "_Bool");

    static AcslType named(String name, AcslType... args) {
        return new Named(name, List.of(args));
    }

    // ---- leitura ------------------------------------------------------------------------------

    /** Lê {@code text}; os nomes em {@code generics} são {@link Var}. */
    static AcslType parse(String text, Collection<String> generics) {
        Reader r = new Reader(text, generics);
        AcslType t = r.type();
        if (r.p < r.tokens.size()) {
            throw new ParseException("unexpected '" + r.tokens.get(r.p) + "' in type " + text);
        }
        return t;
    }

    /** Leitor de tipos: palavras (com {@code \}), {@code < > , *}; {@code >>} vale como dois {@code >}. */
    final class Reader {
        private final List<String> tokens = new ArrayList<>();
        private final Collection<String> generics;
        private int p;

        private Reader(String text, Collection<String> generics) {
            this.generics = generics;
            int i = 0;
            while (i < text.length()) {
                char c = text.charAt(i);
                if (Character.isWhitespace(c)) {
                    i++;
                } else if (c == '<' || c == '>' || c == ',' || c == '*') {
                    tokens.add(String.valueOf(c));
                    i++;
                } else if (c == '\\' || Character.isJavaIdentifierStart(c)) {
                    int j = i + 1;
                    while (j < text.length() && Character.isJavaIdentifierPart(text.charAt(j))) j++;
                    tokens.add(text.substring(i, j));
                    i = j;
                } else {
                    throw new ParseException("bad character '" + c + "' in type " + text);
                }
            }
        }

        private AcslType type() {
            if (p >= tokens.size()) throw new ParseException("missing type");
            StringBuilder name = new StringBuilder(tokens.get(p++));
            // tipos C de várias palavras: unsigned int, long long, signed char
            while (p < tokens.size() && isWord(tokens.get(p)) && isCWord(name.toString())) {
                name.append(' ').append(tokens.get(p++));
            }
            AcslType t;
            String n = name.toString();
            if (p < tokens.size() && tokens.get(p).equals("<")) {
                p++;
                List<AcslType> args = new ArrayList<>();
                while (true) {
                    args.add(type());
                    if (p >= tokens.size()) throw new ParseException("unterminated type arguments");
                    String sep = tokens.get(p++);
                    if (sep.equals(">")) break;
                    if (!sep.equals(",")) throw new ParseException("bad type arguments");
                }
                t = new Named(n, args);
            } else if (generics.contains(n)) {
                t = new Var(n);
            } else {
                t = new Named(n, List.of());
            }
            while (p < tokens.size() && tokens.get(p).equals("*")) {
                p++;
                t = new Pointer(t);
            }
            return t;
        }

        private static boolean isWord(String s) {
            return !s.isEmpty() && (s.charAt(0) == '\\' || Character.isJavaIdentifierStart(s.charAt(0)));
        }

        private static boolean isCWord(String prefix) {
            return Set.of("unsigned", "signed", "long", "short", "unsigned long", "signed long", "long long",
                    "unsigned short").contains(prefix);
        }
    }

    // ---- impressão ----------------------------------------------------------------------------

    /** Forma canônica (a da biblioteca e do rules): {@code Set<Tuple<integer,integer> >}, {@code int *}. */
    default String print() {
        if (this instanceof Var v) return v.name();
        if (this instanceof Pointer ptr) return ptr.target().print() + " *";
        Named n = (Named) this;
        if (n.args().isEmpty()) return n.name();
        StringBuilder b = new StringBuilder(n.name()).append('<');
        for (int i = 0; i < n.args().size(); i++) {
            if (i > 0) b.append(',');
            b.append(n.args().get(i).print());
        }
        if (b.charAt(b.length() - 1) == '>') b.append(' ');
        return b.append('>').toString();
    }

    // ---- operações ----------------------------------------------------------------------------

    default AcslType substitute(Map<String, AcslType> s) {
        return map(t -> t instanceof Var v && s.containsKey(v.name()) ? s.get(v.name()) : null);
    }

    /** Reescreve de baixo para cima: {@code f} devolve o substituto de um nó, ou {@code null} para mantê-lo. */
    default AcslType map(Function<AcslType, AcslType> f) {
        AcslType self = this;
        if (this instanceof Named n && !n.args().isEmpty()) {
            List<AcslType> args = new ArrayList<>();
            for (AcslType a : n.args()) args.add(a.map(f));
            self = new Named(n.name(), args);
        } else if (this instanceof Pointer ptr) {
            self = new Pointer(ptr.target().map(f));
        }
        AcslType r = f.apply(self);
        return r != null ? r : self;
    }

    default Set<String> vars() {
        Set<String> out = new LinkedHashSet<>();
        map(t -> {
            if (t instanceof Var v) out.add(v.name());
            return null;
        });
        return out;
    }

    default boolean isGround() {
        return vars().isEmpty();
    }

    /** {@code integer} para os tipos C inteiros (o valor C na lógica). */
    default AcslType logical() {
        return map(t -> t instanceof Named n && n.args().isEmpty() && C_INTEGRAL.contains(n.name())
                ? new Named("integer", List.of()) : null);
    }

    /**
     * Substituição que torna {@code pattern} (com {@link Var}s) igual a {@code actual}, depois de
     * expandir os sinônimos ({@code synonyms}: nome → declaração) e de ler os tipos C inteiros como
     * {@code integer}; {@code null} se não unificam. {@code actual == null} (tipo desconhecido)
     * unifica com qualquer coisa; um {@code real} esperado aceita um {@code integer} (promoção).
     */
    static Map<String, AcslType> unify(
            AcslType pattern, AcslType actual, Map<String, AcslType> subst, Synonyms synonyms) {
        Map<String, AcslType> s = new LinkedHashMap<>(subst);
        return unifyInto(pattern, actual, s, synonyms) ? s : null;
    }

    private static boolean unifyInto(AcslType pattern, AcslType actual, Map<String, AcslType> s, Synonyms syn) {
        if (actual == null || isUnknown(actual) || isUnknown(pattern)) return true;
        if (pattern instanceof Var v) {
            AcslType bound = s.get(v.name());
            AcslType a = syn.expand(actual.logical());
            if (bound == null) {
                s.put(v.name(), a);
                return true;
            }
            return syn.expand(bound).equals(a) || unifyInto(bound, a, s, syn);
        }
        if (pattern instanceof Pointer pp) {
            return actual instanceof Pointer ap && pp.target().equals(ap.target());
        }
        AcslType p = syn.expand(pattern);
        AcslType a = syn.expand(actual.logical());
        if (isUnknown(a) || isUnknown(p)) return true; // sinônimo de tipo desconhecido
        if (!(p instanceof Named pn) || !(a instanceof Named an)) {
            return p instanceof Var && unifyInto(p, a, s, syn);
        }
        if (pn.name().equals(an.name()) && pn.args().size() == an.args().size()) {
            for (int i = 0; i < pn.args().size(); i++) {
                if (!unifyInto(pn.args().get(i), an.args().get(i), s, syn)) return false;
            }
            return true;
        }
        return pn.args().isEmpty() && an.args().isEmpty() && pn.name().equals("real") && an.name().equals("integer");
    }

    /** O tipo desconhecido {@code ?} ({@link AcslTyping#UNKNOWN}). */
    private static boolean isUnknown(AcslType t) {
        return t instanceof Named n && n.name().equals("?") && n.args().isEmpty();
    }

    /** Sinônimos de tipo ({@code type R<A,B> = T;}): expansão até a forma sem sinônimo. */
    interface Synonyms {
        /** Declaração do sinônimo {@code name}, ou {@code null}. */
        Synonym of(String name);

        default AcslType expand(AcslType t) {
            return t.map(x -> {
                if (!(x instanceof Named n)) return null;
                Synonym d = of(n.name());
                if (d == null || d.generics().size() != n.args().size()) return null;
                Map<String, AcslType> s = new LinkedHashMap<>();
                for (int i = 0; i < d.generics().size(); i++) s.put(d.generics().get(i), n.args().get(i));
                return expand(d.definition().substitute(s));
            });
        }

        Synonyms NONE = name -> null;
    }

    /** {@code type name<generics> = definition;}. */
    record Synonym(String name, List<String> generics, AcslType definition) {}
}
