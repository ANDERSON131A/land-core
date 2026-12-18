package io.github.anderson131a.landcore.api;

/** Identifies one auction session over a single lot. */
public record AuctionId(String value) implements Id {
    public AuctionId {
        Ids.requireValid("auctionId", value);
    }
}
