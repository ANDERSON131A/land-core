package io.github.anderson131a.landcore.api;

/** Identifies a build grant issued by a holder to another actor. */
public record GrantId(String value) implements Id {
    public GrantId {
        Ids.requireValid("grantId", value);
    }
}
