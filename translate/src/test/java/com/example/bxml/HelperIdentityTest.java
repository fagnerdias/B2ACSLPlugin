package com.example.bxml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HelperIdentityTest {

    /** Registry de teste: definição → nome, como a chave de deduplicação dos registries reais. */
    private record Fake(Map<String, String> definitions) implements HelperIdentity.Registry {}

    @BeforeEach
    void install() {
        HelperIdentity.install();
    }

    @AfterEach
    void clear() {
        HelperIdentity.clear();
    }

    @Test
    void sameGhostNameInTwoSectionsIsTwoHelpers() {
        // railmap: as duas seções chamam lambda_func02 a helpers de definições diferentes
        Fake ghostA = new Fake(Map.of("defA", "lambda_func02"));
        Fake ghostB = new Fake(Map.of("defB", "lambda_func02"));
        Fake realA = new Fake(Map.of("defA", "lambda_func02"));
        Fake realB = new Fake(Map.of("defB", "lambda_func02"));
        HelperIdentity.addGhost("A", ghostA);
        HelperIdentity.addGhost("B", ghostB);
        HelperIdentity.addReal("A", realA);
        HelperIdentity.addReal("B", realB);
        HelperIdentity.written(realA, Path.of("A_lambda_functions.acsl"));
        HelperIdentity.written(realB, Path.of("B_lambda_functions.acsl"));

        HelperIdentity id = HelperIdentity.current();
        assertEquals(List.of(new HelperIdentity.RealHelper(Path.of("A_lambda_functions.acsl"), "lambda_func02")),
                id.ghostToReal("A").get("lambda_func02"));
        assertEquals(List.of(new HelperIdentity.RealHelper(Path.of("B_lambda_functions.acsl"), "lambda_func02")),
                id.ghostToReal("B").get("lambda_func02"));
    }

    @Test
    void ownMachineFirstAndUnwrittenBlocksSkipped() {
        Fake ghost = new Fake(Map.of("def", "sigma_func01"));
        Fake other = new Fake(Map.of("def", "sigma_func03"));
        Fake own = new Fake(Map.of("def", "sigma_func01"));
        Fake pruned = new Fake(Map.of("def", "sigma_func02"));
        HelperIdentity.addGhost("M", ghost);
        HelperIdentity.addReal("O", other);
        HelperIdentity.addReal("P", pruned);
        HelperIdentity.addReal("M", own);
        HelperIdentity.written(other, Path.of("O_sigma_functions.acsl"));
        HelperIdentity.written(own, Path.of("M_sigma_functions.acsl"));

        assertEquals(
                List.of(new HelperIdentity.RealHelper(Path.of("M_sigma_functions.acsl"), "sigma_func01"),
                        new HelperIdentity.RealHelper(Path.of("O_sigma_functions.acsl"), "sigma_func03")),
                HelperIdentity.current().ghostToReal("M").get("sigma_func01"));
    }

    @Test
    void noRealWithSameDefinition() {
        HelperIdentity.addGhost("M", new Fake(Map.of("def", "lambda_func01")));
        Fake real = new Fake(Map.of("other", "lambda_func01"));
        HelperIdentity.addReal("M", real);
        HelperIdentity.written(real, Path.of("M.acsl"));
        assertFalse(HelperIdentity.current().ghostToReal("M").containsKey("lambda_func01"));
    }
}
