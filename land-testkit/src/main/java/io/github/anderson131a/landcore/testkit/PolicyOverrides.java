package io.github.anderson131a.landcore.testkit;

import io.github.anderson131a.landcore.core.AuctionEngine.MarketPolicy;
import io.github.anderson131a.landcore.core.NegotiationEngine.Policy;
import io.github.anderson131a.landcore.core.PurchaseEngine.Rules;
import java.util.Objects;

/**
 * Optional per-sandbox policy overrides (D16 demos). Every field is nullable:
 * null keeps the scene default. Validation mirrors the engine's own record
 * constraints so a rejected override never reaches a world.
 */
public record PolicyOverrides(Long pricePerCell, Long maxRadius, Long minHoldDays, String earlyMode,
                              Long noticeDays, Long caretakerDays, Boolean bargaining, Boolean auction,
                              Long offlineDays, Long windowHours, Long floorPrice,
                              Boolean partialExpansion, Boolean requireFullPurchasingPower) {
    public PolicyOverrides {
        if (pricePerCell != null && (pricePerCell < 0 || pricePerCell > 10_000))
            throw new IllegalArgumentException("pricePerCell");
        if (maxRadius != null && (maxRadius < 2 || maxRadius > 128))
            throw new IllegalArgumentException("maxRadius");
        if (minHoldDays != null && (minHoldDays < 0 || minHoldDays > 365))
            throw new IllegalArgumentException("minHoldDays");
        if (earlyMode != null && !earlyMode.matches("STRICT|EARLY_VETO"))
            throw new IllegalArgumentException("earlyMode");
        if (noticeDays != null && (noticeDays < 0 || noticeDays > 90))
            throw new IllegalArgumentException("noticeDays");
        if (caretakerDays != null && (caretakerDays < 1 || caretakerDays > 365))
            throw new IllegalArgumentException("caretakerDays");
        if (offlineDays != null && (offlineDays < 1 || offlineDays > 365))
            throw new IllegalArgumentException("offlineDays");
        if (windowHours != null && (windowHours < 1 || windowHours > 336))
            throw new IllegalArgumentException("windowHours");
        if (floorPrice != null && (floorPrice < 1 || floorPrice > 10_000))
            throw new IllegalArgumentException("floorPrice");
    }

    public static PolicyOverrides none() {
        return new PolicyOverrides(null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    public boolean isEmpty() {
        return pricePerCell == null && maxRadius == null && minHoldDays == null && earlyMode == null
                && noticeDays == null && caretakerDays == null && bargaining == null && auction == null
                && offlineDays == null && windowHours == null && floorPrice == null
                && partialExpansion == null && requireFullPurchasingPower == null;
    }

    public Rules applyRules(Rules base) {
        Objects.requireNonNull(base);
        if (pricePerCell == null && maxRadius == null && partialExpansion == null && requireFullPurchasingPower == null)
            return base;
        return new Rules(base.version() + "-custom", base.minRadius(),
                or(maxRadius, base.maxRadius()),
                or(pricePerCell, base.pricePerCell()),
                or(partialExpansion, base.partialExpansion()),
                or(requireFullPurchasingPower, base.requireFullPurchasingPower()),
                base.ttlSeconds(), base.bounds(), base.reserved());
    }

    public Policy applyPolicy(Policy base) {
        Objects.requireNonNull(base);
        if (minHoldDays == null && earlyMode == null && noticeDays == null && caretakerDays == null) return base;
        return new Policy(base.version() + "-custom", base.enabled(),
                or(minHoldDays, base.minHoldDays()),
                earlyMode != null ? io.github.anderson131a.landcore.core.NegotiationEngine.EarlyMode.valueOf(earlyMode)
                        : base.earlyMode(),
                or(noticeDays, base.noticeDays()),
                base.cooldownHours(), base.mutualGrants(), base.allowCaretaker(),
                or(caretakerDays, base.caretakerDays()));
    }

    public MarketPolicy applyMarket(MarketPolicy base) {
        Objects.requireNonNull(base);
        if (bargaining == null && auction == null && offlineDays == null && windowHours == null && floorPrice == null)
            return base;
        return new MarketPolicy(base.version() + "-custom",
                or(bargaining, base.bargaining()),
                or(auction, base.auctions()),
                base.maxRounds(), base.offerTtlDays(),
                or(offlineDays, base.offlineDays()),
                or(windowHours, base.windowHours()),
                or(floorPrice, base.floorPrice()));
    }

    private static <T> T or(T override, T base) {
        return override != null ? override : base;
    }
}
