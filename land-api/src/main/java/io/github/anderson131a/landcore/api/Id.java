package io.github.anderson131a.landcore.api;

/**
 * Opaque identifier shared by all typed ids. Ids are short printable strings;
 * player renames never change identity (docs/architecture.md).
 */
public sealed interface Id
        permits ActorId, AuctionId, CaseId, GrantId, HoldId, QuoteId, RequestId, SpaceId, TerritoryId {

    /** @return the opaque identifier text, never blank and free of control characters. */
    String value();
}
