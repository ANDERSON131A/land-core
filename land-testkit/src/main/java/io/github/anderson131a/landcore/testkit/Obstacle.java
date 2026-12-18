package io.github.anderson131a.landcore.testkit;

import java.util.Objects;

/** One obstacle territory of a geometry case: {@code [space, x, z, radius]}. */
public record Obstacle(String space, long centerX, long centerZ, long radius) {

    public Obstacle {
        Objects.requireNonNull(space, "space");
    }
}
