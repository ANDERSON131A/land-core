package io.github.anderson131a.landcore.api;

/** Identifies one negotiation case; one case belongs to exactly one pair of territories. */
public record CaseId(String value) implements Id {
    public CaseId {
        Ids.requireValid("caseId", value);
    }
}
