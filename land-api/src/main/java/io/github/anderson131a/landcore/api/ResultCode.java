package io.github.anderson131a.landcore.api;

/**
 * Result codes of the application contract v1 (docs/contracts.md). Success and
 * preview codes carry data; every other code is a rejection with a concrete
 * reason and never mutates state.
 */
public enum ResultCode {

    /** Preview succeeded without conflicts; no purchase has been made. */
    AVAILABLE(false),

    /** Command committed exactly once; the returned data is the final receipt. */
    COMMITTED(false),

    /** Preview succeeded; part of the target area is claimed by others (quote still returned). */
    PARTIAL_AVAILABLE(false),

    /** Malformed command; fix the input, never shrink the land silently. */
    INVALID_INPUT(false),

    /** Amount, coordinate or area arithmetic would overflow a 64-bit integer. */
    OVERFLOW(false),

    /** Coordinates or areas leave the world bounds or the allowed range. */
    OUT_OF_BOUNDS(false),

    /** The actor lacks the right for this action; re-read permissions before retrying. */
    NOT_AUTHORIZED(false),

    /** The ownership changed since the caller last read it. */
    OWNER_CHANGED(false),

    /** The quote was not confirmed before its expiry; preview again. */
    QUOTE_EXPIRED(false),

    /** The territory revision changed since the quote was issued; preview again. */
    STALE_REVISION(false),

    /** The policy version changed since the case or quote was created. */
    POLICY_CHANGED(false),

    /** The requested part is frozen by an unresolved conflict. */
    CONFLICT_BLOCKED(false),

    /** No free cells remain for this request. */
    NO_FREE_CELLS(false),

    /** The request would overlap the actor's own territory in a disallowed way. */
    SELF_OVERLAP(false),

    /** Available funds plus acceptable holds do not cover the required threshold. */
    INSUFFICIENT_FUNDS(false),

    /** The requested hold exceeds the allowed share of the funds. */
    HOLD_TOO_LARGE(false),

    /** The hold would expire before the deadline it must cover. */
    HOLD_TOO_SHORT(false),

    /** A case for the same pair of territories is already open. */
    DUPLICATE_CASE(false),

    /** The actor is inside a cooldown after a rejected or withdrawn request. */
    COOLDOWN(false),

    /** The feature is disabled by the deployment policy. */
    FEATURE_DISABLED(false),

    /** The state transition is not allowed from the current status. */
    INVALID_TRANSITION(false),

    /** The referenced offer version no longer matches the current one. */
    OFFER_STALE(false),

    /** The bid is below the lot floor price. */
    BID_BELOW_FLOOR(false),

    /** The auction is already closed for new or changed bids. */
    AUCTION_CLOSED(false),

    /** The lot changed since the bid or query was prepared. */
    LOT_CHANGED(false),

    /** Same request id but different content; never resend automatically. */
    IDEMPOTENCY_CONFLICT(false),

    /** Concurrent write detected; retry in a bounded way with the original request id. */
    CONCURRENT_WRITE(true),

    /** Transient infrastructure failure; retry in a bounded way, checking the previous result first. */
    TEMPORARY_FAILURE(true),

    /** Unknown external payment outcome; freeze the payment and reconcile, never retry with a new id. */
    PAYMENT_UNKNOWN(false);

    private final boolean retryable;

    ResultCode(boolean retryable) {
        this.retryable = retryable;
    }

    /**
     * @return whether the caller may retry the same request in a bounded way
     *         with the original request id, after checking the previous result
     */
    public boolean retryable() {
        return retryable;
    }
}
