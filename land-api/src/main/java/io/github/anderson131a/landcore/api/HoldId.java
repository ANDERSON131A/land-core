package io.github.anderson131a.landcore.api;

/** Identifies one fund hold; one commitment has at most one active hold. */
public record HoldId(String value) implements Id {
    public HoldId {
        Ids.requireValid("holdId", value);
    }
}
