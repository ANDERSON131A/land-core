package io.github.anderson131a.landcore.testkit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.UncheckedIOException;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Loads the checked-in fixture and pins two reference numbers from the README
 * example (radius 5 to 12: 504 new cells, 51 frozen, 453 purchasable, 906 cost).
 * Running the cases against the engine starts at P1; this only proves the
 * loader parses the spec data into typed values.
 */
class GeometryScenarioTest {

    private static GeometryScenario loadFixture() {
        return GeometryScenario.load(Examples.dir().resolve("scenarios").resolve("geometry.json"));
    }

    @Test
    void loadsAllEightCases() {
        GeometryScenario scenario = loadFixture();
        assertEquals("valley", scenario.space());
        assertEquals(2, scenario.unitPrice());
        assertEquals(8, scenario.cases().size());
        for (int i = 0; i < scenario.cases().size(); i++) {
            assertEquals(String.format("G%02d", i + 1), scenario.cases().get(i).id());
        }
    }

    @Test
    void parsesCreateAndExpandCases() {
        GeometryScenario scenario = loadFixture();
        GeometryCase g01 = scenario.cases().get(0);
        assertNull(g01.oldRadius());
        assertEquals(0, g01.centerX());
        assertEquals(1, g01.radius());
        assertEquals(List.of(), g01.obstacles());
        assertEquals(9, g01.newCells());
        assertEquals(0, g01.conflictCells());
        assertEquals(9, g01.freeCells());
        assertEquals(18, g01.price());

        GeometryCase g02 = scenario.cases().get(1);
        assertEquals(5, g02.oldRadius());
        assertEquals(12, g02.radius());
        assertEquals(List.of(new Obstacle("valley", 18, -1, 8)), g02.obstacles());
        assertEquals(504, g02.newCells());
        assertEquals(51, g02.conflictCells());
        assertEquals(453, g02.freeCells());
        assertEquals(906, g02.price());
    }

    @Test
    void rejectsMalformedFixtures() {
        JsonNode malformed = JsonScenarios.parseString("""
                {"space":"s","unitPrice":1,"cases":[{"id":"X","center":[0],"oldRadius":null,
                "radius":1,"obstacles":[],"expected":[1,0,1,2]}]}
                """);
        assertThrows(IllegalArgumentException.class,
                () -> GeometryCase.parse(malformed.get("cases").get(0)));
        assertThrows(UncheckedIOException.class,
                () -> GeometryScenario.load(Examples.dir().resolve("scenarios").resolve("missing.json")));
    }
}
