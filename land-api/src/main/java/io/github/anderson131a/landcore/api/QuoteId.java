package io.github.anderson131a.landcore.api;

/** Identifies a quote issued by a preview; confirmations must carry it back. */
public record QuoteId(String value) implements Id {
    public QuoteId {
        Ids.requireValid("quoteId", value);
    }
}
