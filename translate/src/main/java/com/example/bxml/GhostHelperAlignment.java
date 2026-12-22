package com.example.bxml;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Helpers SIGMA/PI/MIN/MAX, lambda e UNION/INTER usados no {@code ghost_operations.ci} na forma do
 * rules: a chamada é {@code dummy_<nome real>(...)} e o {@code dummy_ghost} declara só a assinatura,
 * que no {@code merged_code.c} (sem o prefixo {@code dummy_}) é a função do {@code .acsl}.
 *
 * <p>O ghost é gerado antes do {@code .acsl} e o seu contexto tem registros próprios (outra
 * numeração), por isso o texto ghost trazia cópias locais {@code ghost_sigma_funcNN} com corpo e
 * axiomas (RulesOfTheSeas attackplayer), e uma cópia sem uso quando a operação ghost era descartada
 * (lunh). Este passo roda depois da geração dos {@code .acsl}: um helper {@code ghost_X} é o real
 * de mesma definição registada ({@link HelperIdentity}, eixo E7d; antes, o texto normalizado por
 * regex), que precisa de estar declarado num {@code .acsl}; esses passam a chamar o real.
 */
public final class GhostHelperAlignment {

    private static final Pattern GHOST_BLOCK =
            Pattern.compile("/\\*@\\n(axiomatic\\s+ghost_\\w+\\s*\\{\\n)(.*?)\\n\\}\\n\\*/\\n*", Pattern.DOTALL);
    private static final Pattern REAL_BLOCK =
            Pattern.compile(
                    "(?m)^axiomatic\\s+\\w*(?:lambda_functions|generalized_quantifier_functions"
                            + "|generalized_union_inter_functions)\\s*\\{\\n(.*?)\\n\\}",
                    Pattern.DOTALL);
    private static final Pattern UNIT_START =
            Pattern.compile("(?m)^\\s*(?:logic\\s+.+?|predicate)\\s+(\\w+)\\s*\\(");
    private static final String DUMMY_GHOST_END = "    }\n*/\n";

    private GhostHelperAlignment() {}

    /** Um helper: nome, texto completo (declaração + lemas/axiomas) e a assinatura. */
    private record Unit(String name, String text, String signature) {}

    public static void align(Path ghostCi) throws IOException {
        if (ghostCi == null || !Files.isRegularFile(ghostCi)) return;
        HelperIdentity identity = HelperIdentity.current();
        if (identity == null) return;
        String ghost = Files.readString(ghostCi, StandardCharsets.UTF_8);
        if (!ghost.contains("axiomatic ghost_")) return;

        // os helpers de cada .acsl em que um bloco real saiu (lido uma vez)
        Map<Path, Map<String, Unit>> realByFile = new LinkedHashMap<>();

        // nome ghost -> nome real, e as assinaturas dummy_ a declarar
        Map<String, String> rename = new LinkedHashMap<>();
        List<String> signatures = new ArrayList<>();
        StringBuilder out = new StringBuilder();
        Matcher m = GHOST_BLOCK.matcher(ghost);
        int prev = 0;
        String outsideBlocks = GHOST_BLOCK.matcher(ghost).replaceAll("");
        m = GHOST_BLOCK.matcher(ghost);
        while (m.find()) {
            out.append(ghost, prev, m.start());
            Map<String, List<HelperIdentity.RealHelper>> ghostToReal = identity.ghostToReal(sectionOf(ghost, m.start()));
            StringBuilder kept = new StringBuilder();
            for (Unit u : units(m.group(2))) {
                Unit real = null;
                String registered = u.name().startsWith("ghost_") ? u.name().substring("ghost_".length()) : u.name();
                for (HelperIdentity.RealHelper h : ghostToReal.getOrDefault(registered, List.of())) {
                    real = realUnits(realByFile, h.file()).get(h.name());
                    if (real != null) break;
                }
                boolean called = Pattern.compile("(?<!\\w)" + Pattern.quote(u.name()) + "\\s*\\(")
                        .matcher(outsideBlocks).find();
                if (real != null) {
                    rename.put(u.name(), real.name());
                    // a assinatura entra sempre; a poda tira a que nada chama
                    String sig = dummySignature(real);
                    if (sig != null && !signatures.contains(sig)) signatures.add(sig);
                } else if (called) {
                    kept.append(u.text()).append("\n\n");
                }
                // sem par real e sem chamada: cópia morta (lunh), sai
            }
            if (kept.length() > 0) {
                out.append("/*@\n").append(m.group(1)).append("  ").append(kept.toString().strip()).append("\n}\n*/\n\n");
            }
            prev = m.end();
        }
        out.append(ghost.substring(prev));
        String result = renameCalls(out.toString(), rename);
        result = insertSignatures(result, signatures);
        if (!result.equals(ghost)) {
            Files.writeString(ghostCi, result, StandardCharsets.UTF_8);
            GhostOperationsCiGenerator.pruneUnusedDummyDeclarations(ghostCi);
        }
    }

    /** Os helpers declarados nos blocos de {@code file} (vazio se o arquivo não existe). */
    private static Map<String, Unit> realUnits(Map<Path, Map<String, Unit>> cache, Path file) throws IOException {
        Map<String, Unit> units = cache.get(file);
        if (units == null) {
            units = new LinkedHashMap<>();
            if (Files.isRegularFile(file)) {
                Matcher b = REAL_BLOCK.matcher(Files.readString(file, StandardCharsets.UTF_8));
                while (b.find()) {
                    for (Unit u : units(b.group(1))) units.putIfAbsent(u.name(), u);
                }
            }
            cache.put(file, units);
        }
        return units;
    }

    /** A máquina da seção ghost que contém a posição {@code at} (o cabeçalho anterior). */
    private static String sectionOf(String ghost, int at) {
        int h = ghost.lastIndexOf(GhostOperationsCiGenerator.SECTION_HEADER, at);
        if (h < 0) return "";
        int from = h + GhostOperationsCiGenerator.SECTION_HEADER.length();
        int end = ghost.indexOf(" */", from);
        return end < 0 ? "" : ghost.substring(from, end);
    }

    /** Divide o corpo de um bloco em helpers: de cada {@code logic/predicate f(} até o próximo. */
    private static List<Unit> units(String body) {
        List<Unit> out = new ArrayList<>();
        Matcher u = UNIT_START.matcher(body);
        List<int[]> starts = new ArrayList<>();
        List<String> names = new ArrayList<>();
        while (u.find()) {
            starts.add(new int[] {u.start(), u.end()});
            names.add(u.group(1));
        }
        for (int i = 0; i < starts.size(); i++) {
            int from = starts.get(i)[0];
            int to = i + 1 < starts.size() ? starts.get(i + 1)[0] : body.length();
            String text = body.substring(from, to).strip();
            out.add(new Unit(names.get(i), text, declarationHead(body, starts.get(i)[1])
                    .map(h -> body.substring(from, h).strip()).orElse(null)));
        }
        return out;
    }

    /** Fim ({@code )} correspondente) da lista de parâmetros que começa em {@code openEnd}. */
    private static java.util.Optional<Integer> declarationHead(String s, int openEnd) {
        int depth = 0;
        for (int i = openEnd; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '(') depth++;
            else if (c == ')') {
                if (depth == 0) return java.util.Optional.of(i + 1);
                depth--;
            }
        }
        return java.util.Optional.empty();
    }

    /** {@code logic T dummy_f(DTipo p, ...);} a partir da declaração real. */
    private static String dummySignature(Unit real) {
        String head = real.signature();
        if (head == null) return null;
        head = head.replaceFirst("(?<!\\w)" + Pattern.quote(real.name()) + "\\s*\\(", "dummy_" + real.name() + "(");
        return GhostTypes.inText(head).replaceAll("\\s+", " ") + ";";
    }

    /** Duas fases (marcador) para não trocar 01↔02 ao renomear. */
    private static String renameCalls(String text, Map<String, String> rename) {
        String s = text;
        int i = 0;
        Map<String, String> marks = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : rename.entrySet()) {
            String mark = "@@GHOSTHELPER" + (i++) + "@@";
            s = s.replaceAll("(?<!\\w)" + Pattern.quote(e.getKey()) + "(?=\\s*\\()", Matcher.quoteReplacement(mark));
            marks.put(mark, "dummy_" + e.getValue());
        }
        for (Map.Entry<String, String> e : marks.entrySet()) {
            s = s.replace(e.getKey(), e.getValue());
        }
        return s;
    }

    /** Acrescenta as assinaturas no fim do primeiro {@code axiomatic dummy_ghost}. */
    private static String insertSignatures(String text, List<String> signatures) {
        List<String> sigs = signatures.stream().filter(java.util.Objects::nonNull).toList();
        if (sigs.isEmpty()) return text;
        int a = text.indexOf("axiomatic dummy_ghost {");
        int f = a < 0 ? -1 : text.indexOf(DUMMY_GHOST_END, a);
        if (f < 0) return text;
        StringBuilder b = new StringBuilder();
        for (String sig : sigs) b.append("        ").append(sig).append("\n\n");
        return text.substring(0, f) + b + text.substring(f);
    }
}
