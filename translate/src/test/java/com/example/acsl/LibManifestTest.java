package com.example.acsl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.B2AcslLibraryPaths;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class LibManifestTest {

    /** O manifesto gravado é o da biblioteca: senão, {@code make lib-manifest}. */
    @Test
    void recordedManifestMatchesLibrary() throws IOException {
        String recorded;
        try (InputStream in = LibManifest.class.getResourceAsStream(LibManifest.RESOURCE)) {
            recorded = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        String scanned = LibManifest.scan(B2AcslLibraryPaths.devRoot()).toJson();
        assertEquals(scanned, recorded, "lib_manifest.json desatualizado: rodar make lib-manifest");
    }

    @Test
    void overloadsResolvedByType() {
        LibManifest m = LibManifest.load();
        // ran(f), f : Relation<A,B> → ran de relação (não o de lista)
        assertTrue(fileUses(m, "function_functions/is_partial.acsl", "is_partial_function")
                .contains("relation_functions/range.acsl"));
        assertTrue(!fileUses(m, "function_functions/is_partial.acsl", "is_partial_function")
                .contains("sequence_functions/range.acsl"));
        // equals(s, t), s : Set<A> → equals de conjunto (não o de tupla)
        Set<String> disjoint = fileUses(m, "set_functions/disjoint.acsl", "disjoint");
        assertTrue(disjoint.contains("set_functions/equals.acsl"));
        assertTrue(!disjoint.contains("tuple_functions/equals.acsl"));
    }

    @Test
    void constantsAndSignatures() {
        LibManifest m = LibManifest.load();
        assertEquals(Set.of("NAT", "NAT1", "INT", "BOOL", "succ", "pred"), m.constantNames());
        assertEquals("logic Set<A> dom<A,B>(Relation<A,B> r);", m.overloads("dom").get(0).signature());
        assertEquals("logic Function<integer,integer> array_to_function_int(int * a, integer n) reads a[0..n-1];",
                m.overloads("array_to_function_int").get(0).signature());
        List<String> becomes = m.filesOf("becomes_element_of");
        assertEquals(2, becomes.size());
    }

    @Test
    void legacyAndBrokenFilesDeclareNothing() {
        LibManifest m = LibManifest.load();
        assertTrue(m.files().get("old_sequence.acsl").legacy());
        assertTrue(m.files().get("function_functions/array_to_function.acsl").legacy());
        assertEquals(List.of("function_functions/array_to_function_int.acsl"), m.filesOf("array_to_function_int"));
    }

    @Test
    void scanOfSmallLibrary() {
        LibManifest m = LibManifest.scan(Map.of(
                "types.acsl", "axiomatic new_types { type Set<A>; type Tuple<A,B>;\n"
                        + " type Relation<A,B> = Set<Tuple<A,B>>; }",
                "f.acsl", "axiomatic F {\n  predicate p<A>(Set<A> s);\n"
                        + "  axiom ax{L}<A>: \\forall Relation<A,A> r; p(r);\n}\ninclude \"types.acsl\";"));
        LibManifest.Decl ax = m.decls().stream().filter(d -> d.name().equals("ax")).findFirst().orElseThrow();
        assertEquals(LibManifest.Kind.AXIOM, ax.kind());
        assertEquals(List.of("L"), ax.labels());
        assertEquals(List.of("A"), ax.generics());
        // p(r) com r : Relation<A,A> = Set<Tuple<A,A>> unifica com p<A>(Set<A>)
        assertTrue(ax.uses().stream().anyMatch(u -> m.decl(u).name().equals("p")));
        assertEquals(List.of("types.acsl"), m.files().get("f.acsl").includes());
        assertEquals(List.of(), m.warnings());
    }

    private static Set<String> fileUses(LibManifest m, String file, String name) {
        return m.decls().stream()
                .filter(d -> d.file().equals(file) && d.name().equals(name))
                .flatMap(d -> d.uses().stream())
                .map(u -> m.decl(u).file())
                .collect(Collectors.toSet());
    }
}
