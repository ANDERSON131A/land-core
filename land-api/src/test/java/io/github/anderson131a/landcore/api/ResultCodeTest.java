package io.github.anderson131a.landcore.api;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import org.junit.jupiter.api.Test;

/**
 * Pins the contract v1 code surface (docs/contracts.md). The test documents the
 * spec; if a code is removed or renamed, this test fails and the docs must be
 * reviewed together with the change.
 */
class ResultCodeTest {

    private static final EnumSet<ResultCode> CONTRACT_CODES = EnumSet.of(
            ResultCode.AVAILABLE,
            ResultCode.COMMITTED,
            ResultCode.PARTIAL_AVAILABLE,
            ResultCode.INVALID_INPUT,
            ResultCode.OVERFLOW,
            ResultCode.OUT_OF_BOUNDS,
            ResultCode.NOT_AUTHORIZED,
            ResultCode.OWNER_CHANGED,
            ResultCode.QUOTE_EXPIRED,
            ResultCode.STALE_REVISION,
            ResultCode.POLICY_CHANGED,
            ResultCode.CONFLICT_BLOCKED,
            ResultCode.NO_FREE_CELLS,
            ResultCode.SELF_OVERLAP,
            ResultCode.INSUFFICIENT_FUNDS,
            ResultCode.HOLD_TOO_LARGE,
            ResultCode.HOLD_TOO_SHORT,
            ResultCode.DUPLICATE_CASE,
            ResultCode.COOLDOWN,
            ResultCode.FEATURE_DISABLED,
            ResultCode.INVALID_TRANSITION,
            ResultCode.OFFER_STALE,
            ResultCode.BID_BELOW_FLOOR,
            ResultCode.AUCTION_CLOSED,
            ResultCode.LOT_CHANGED,
            ResultCode.IDEMPOTENCY_CONFLICT,
            ResultCode.CONCURRENT_WRITE,
            ResultCode.TEMPORARY_FAILURE,
            ResultCode.PAYMENT_UNKNOWN);

    @Test
    void enumCoversTheContractSurfaceExactly() {
        assertTrue(EnumSet.allOf(ResultCode.class).equals(CONTRACT_CODES),
                "ResultCode diverges from docs/contracts.md; update code and docs together");
    }

    @Test
    void onlyBoundedRetriesAreRetryable() {
        assertTrue(ResultCode.CONCURRENT_WRITE.retryable());
        assertTrue(ResultCode.TEMPORARY_FAILURE.retryable());
        for (ResultCode code : CONTRACT_CODES) {
            if (code != ResultCode.CONCURRENT_WRITE && code != ResultCode.TEMPORARY_FAILURE) {
                assertFalse(code.retryable(), code + " must not invite automatic retries");
            }
        }
    }
}
