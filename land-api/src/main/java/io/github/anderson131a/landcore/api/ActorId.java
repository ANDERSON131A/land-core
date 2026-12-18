package io.github.anderson131a.landcore.api;

/** Identifies a player or system actor. Opaque; display names are not identity. */
public record ActorId(String value) implements Id {
    public ActorId {
        Ids.requireValid("actorId", value);
    }
}
