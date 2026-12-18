package io.github.anderson131a.landcore.api;

/** Identifies a world. The same coordinates in different spaces are unrelated. */
public record SpaceId(String value) implements Id {
    public SpaceId {
        Ids.requireValid("spaceId", value);
    }
}
