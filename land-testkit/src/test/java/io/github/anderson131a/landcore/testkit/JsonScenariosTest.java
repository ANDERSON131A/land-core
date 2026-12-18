package io.github.anderson131a.landcore.testkit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

class JsonScenariosTest {

    private static final String DUPLICATE_KEYS = """
            {"space":"valley","space":"other","unitPrice":1,"cases":[]}
            """;

    @Test
    void rejectsDuplicateKeysLikeCheckPlan() {
        assertThrows(IllegalArgumentException.class, () -> JsonScenarios.parseString(DUPLICATE_KEYS));
    }

    @Test
    void requiresDeclaredFields() {
        JsonNode node = JsonScenarios.parseString("""
                {"unitPrice":2}
                """);
        assertThrows(IllegalArgumentException.class, () -> JsonScenarios.require(node, "space"));
        assertEquals(2, JsonScenarios.require(node, "unitPrice").asLong());
    }
}
