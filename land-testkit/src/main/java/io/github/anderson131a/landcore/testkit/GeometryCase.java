package io.github.anderson131a.landcore.testkit;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * One case of examples/scenarios/geometry.json: expand or create a square and
 * check the four expected numbers [newCells, conflictCells, freeCells, price].
 * {@code oldRadius} null means create.
 */
public record GeometryCase(
        String id,
        long centerX,
        long centerZ,
        Long oldRadius,
        long radius,
        List<Obstacle> obstacles,
        long newCells,
        long conflictCells,
        long freeCells,
        long price) {

    public GeometryCase {
        Objects.requireNonNull(id, "id");
        obstacles = List.copyOf(obstacles);
    }

    static GeometryCase parse(JsonNode node) {
        String id = JsonScenarios.require(node, "id").asText();
        JsonNode center = JsonScenarios.require(node, "center");
        if (center.size() != 2) {
            throw new IllegalArgumentException(id + ": center must be [x,z]");
        }
        JsonNode oldRadiusNode = JsonScenarios.require(node, "oldRadius");
        Long oldRadius = oldRadiusNode.isNull() ? null : oldRadiusNode.asLong();
        long radius = JsonScenarios.require(node, "radius").asLong();
        List<Obstacle> obstacles = new ArrayList<>();
        for (JsonNode obstacle : JsonScenarios.require(node, "obstacles")) {
            if (obstacle.size() != 4) {
                throw new IllegalArgumentException(id + ": obstacle must be [space,x,z,radius]");
            }
            obstacles.add(new Obstacle(
                    obstacle.get(0).asText(),
                    obstacle.get(1).asLong(),
                    obstacle.get(2).asLong(),
                    obstacle.get(3).asLong()));
        }
        JsonNode expected = JsonScenarios.require(node, "expected");
        if (expected.size() != 4) {
            throw new IllegalArgumentException(id + ": expected must have [new,conflict,free,price]");
        }
        return new GeometryCase(
                id,
                center.get(0).asLong(),
                center.get(1).asLong(),
                oldRadius,
                radius,
                obstacles,
                expected.get(0).asLong(),
                expected.get(1).asLong(),
                expected.get(2).asLong(),
                expected.get(3).asLong());
    }
}
