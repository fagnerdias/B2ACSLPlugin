package com.example.bxml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

/** O WARNING de uma unidade omitida cita o símbolo B que a impediu. */
class UnsupportedTest {

    @Test
    void reasonsKeepOrderWithoutRepetition() {
        String text = "belongs(x, " + Unsupported.marker("closure1") + ") && " + Unsupported.marker("iseq")
                + Unsupported.marker("closure1");
        assertEquals(List.of("closure1", "iseq"), List.copyOf(Unsupported.reasons(text, null, "x")));
    }

    @Test
    void nestedMarkerGivesTheInnerSymbol() {
        String body = "x > " + Unsupported.marker("iseq");
        assertEquals(Set.of("iseq"), Unsupported.reasons(Unsupported.marker("set comprehension { x | " + body + " }")));
    }

    @Test
    void multiplicationIsASymbolToo() {
        assertEquals(Set.of("*", "<->"), Unsupported.reasons(Unsupported.marker("*"), Unsupported.marker("<->")));
    }

    @Test
    void propagateKeepsTheSymbolsOfDiscardedText() {
        String out = Unsupported.propagate("a " + Unsupported.marker("-->"), null, "b " + Unsupported.marker("iseq"));
        assertTrue(Unsupported.in(out));
        assertEquals(List.of("-->", "iseq"), List.copyOf(Unsupported.reasons(out)));
    }

    @Test
    void sameUnitListedOnceWithAllItsSymbols() {
        TranslationWarnings.reset();
        TranslationWarnings.addUntranslated("C: invariant not translated (line 3)", Unsupported.marker("-->"));
        TranslationWarnings.addUntranslated("C: invariant not translated (line 3)", Unsupported.marker("iseq"));
        assertEquals(List.of("C: invariant not translated (line 3): -->, iseq"), TranslationWarnings.all());
        TranslationWarnings.reset();
    }
}
