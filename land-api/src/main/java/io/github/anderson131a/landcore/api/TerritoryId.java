package io.github.anderson131a.landcore.api;

/** Identifies a territory inside one space. */
public record TerritoryId(String value) implements Id {
    public TerritoryId {
        Ids.requireValid("territoryId", value);
    }
}
