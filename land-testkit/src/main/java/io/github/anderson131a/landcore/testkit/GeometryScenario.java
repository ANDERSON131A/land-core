package io.github.anderson131a.landcore.testkit;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Parsed form of examples/scenarios/geometry.json. The loader only converts
 * data into typed fixtures; running the cases is the engine's job (P1).
 */
public record GeometryScenario(String space, long unitPrice, List<GeometryCase> cases) {

    public GeometryScenario {
        Objects.requireNonNull(space, "space");
        cases = List.copyOf(cases);
    }

    /** Loads and validates the geometry fixture at {@code file}. */
    public static GeometryScenario load(Path file) {
        JsonNode root = JsonScenarios.parse(file);
        String space = JsonScenarios.require(root, "space").asText();
        long unitPrice = JsonScenarios.require(root, "unitPrice").asLong();
        List<GeometryCase> cases = new ArrayList<>();
        for (JsonNode node : JsonScenarios.require(root, "cases")) {
            cases.add(GeometryCase.parse(node));
        }
        return new GeometryScenario(space, unitPrice, cases);
    }
}
