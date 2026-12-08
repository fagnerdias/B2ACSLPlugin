package com.example.bxml;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.xml.sax.InputSource;

/**
 * {@link GhostNamespace}: o nome ghost é {@code dummy_} + o nome real (projeto) ou {@code dlib_} +
 * o nome (biblioteca), numa só passada por identificador inteiro — sem reprefixar, sem tocar
 * builtins, e o {@code (integer)} do valor enumerado sai junto.
 */
class GhostNamespaceTest {

    private static GhostNamespace ns() throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        var m = f.newDocumentBuilder()
                .parse(new InputSource(new ByteArrayInputStream(
                        "<Machine xmlns='https://www.atelierb.eu/Formats/bxml' name='M' type='abstraction'/>"
                                .getBytes(StandardCharsets.UTF_8))))
                .getDocumentElement();
        BxmlTranslateContext ctx = BxmlTranslateContext.forMachine(m)
                .withEnumRenames(Map.of("verde", "M__verde"));
        return GhostNamespace.of(
                ctx,
                List.of(new BxmlSetsTranslator.EnumeratedSetInfo("M", "COR", List.of("verde"))),
                Set.of("kmax"),
                Set.of("length", "cnt"));
    }

    @Test
    void everySymbolGetsThePrefixOnce() throws Exception {
        assertEquals(
                "belongs(dummy_M__verde, dummy_M_COR) && dummy_cnt <= dummy_kmax && belongs(dummy_cnt, dlib_NAT)",
                ns().apply("belongs((integer)M__verde, M_COR) && cnt <= kmax && belongs(dummy_cnt, NAT)"));
    }

    @Test
    void bNamesOfValuesAndSetsAreMappedToo() throws Exception {
        assertEquals("belongs(dummy_M__verde, dummy_M_COR)", ns().apply("belongs(verde, COR)"));
    }

    @Test
    void builtinsPartsOfIdentifiersAndComprehensionsAreHandled() throws Exception {
        assertEquals(
                "\\length(dummy_length) + cnt2 + x.dummy_cnt + dummy_M__set_comprehension_3 + dummy_M__set_comprehension_4",
                ns().apply("\\length(length) + cnt2 + x.cnt + M__set_comprehension_3 + dummy_M__set_comprehension_4"));
    }

    @Test
    void librarySymbolsOnlyInCallPositionOrAsArityZeroConstants() {
        assertEquals(
                "\\forall integer first; dlib_belongs(first, dlib_NAT) ==> dlib_first(dummy_s) == x.first"
                        + " && \\length(id) == dlib_card (dlib_INT) && dlib_first(dlib_first(s))",
                GhostNamespace.prefixLibrary(
                        "\\forall integer first; belongs(first, NAT) ==> first(dummy_s) == x.first"
                                + " && \\length(id) == card (INT) && dlib_first(first(s))"));
    }
}
