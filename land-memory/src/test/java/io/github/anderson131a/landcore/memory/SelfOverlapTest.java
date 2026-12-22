package io.github.anderson131a.landcore.memory;

import io.github.anderson131a.landcore.api.*;
import io.github.anderson131a.landcore.core.PurchaseEngine;
import io.github.anderson131a.landcore.core.PurchaseEngine.*;
import io.github.anderson131a.landcore.domain.Region;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static io.github.anderson131a.landcore.api.ResultCode.*;
import static io.github.anderson131a.landcore.core.PurchaseEngine.Decision.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * D13: overlapping one's own territories is allowed. Overlap cells are free,
 * excluded from the full purchasing-power threshold, and a confirmed square
 * that fully contains another own territory absorbs it — unless the absorbed
 * territory still has a non-terminal case or an active third-party grant (D05).
 */
class SelfOverlapTest {
    static final Instant EARLY = Instant.parse("2020-01-01T00:00:00Z");
    static final Instant LATE = Instant.parse("2025-06-01T00:00:00Z");
    static final Instant NOW = Instant.parse("2026-01-08T00:00:00Z");

    final MutableClock clock = new MutableClock(NOW);
    final MemoryStore store = new MemoryStore();
    final PurchaseEngine engine = new PurchaseEngine(store, clock, new SequentialIdSource(), Rules.defaults());
    final SpaceId world = new SpaceId("valley");
    final ActorId me = new ActorId("me"), friend = new ActorId("Sora");
    final TerritoryId home = new TerritoryId("T1"), patch = new TerritoryId("T2");

    /** home (0,0,r2) and patch (5,0,r2) with disjoint owned squares, both mine. */
    private void seed(long balance) {
        engine.seed(world, 0, Map.of(me, balance), List.of(
                Territory.full(home, me, 0, 0, 2, EARLY),
                Territory.full(patch, me, 5, 0, 2, LATE)));
    }

    @Test void ownOverlapCellsAreFreeAndExcludedFromThreshold() {
        seed(5000);
        var quote = engine.preview(world, me, Intent.expand(home, 4)).quote();
        // ring r2->r4 = 56 cells; patch owns x 3..4, z -2..2 inside the ring = 10 cells
        assertEquals(56, quote.newCells());
        assertEquals(10, quote.ownOverlap().area());
        assertEquals(46, quote.purchasable());
        assertEquals(92, quote.purchaseCost());
        assertEquals(92, quote.purchasingPower());
        assertEquals(AVAILABLE, engine.preview(world, me, Intent.expand(home, 4)).code());

        var poor = new PurchaseEngine(new MemoryStore(), clock, new SequentialIdSource(), Rules.defaults());
        poor.seed(world, 0, Map.of(me, 91L), List.of(
                Territory.full(home, me, 0, 0, 2, EARLY),
                Territory.full(patch, me, 5, 0, 2, LATE)));
        var q = poor.preview(world, me, Intent.expand(home, 4)).quote();
        assertEquals(92, q.purchasingPower());
        assertEquals(INSUFFICIENT_FUNDS, poor.confirm(world, me,
                new RequestId("short-1"), Intent.expand(home, 4), q.quoteId(), q.revision()).code());
    }

    @Test void expansionKeepsBothTerritoriesAndDisjointOwnership() {
        seed(5000);
        var quote = engine.preview(world, me, Intent.expand(home, 4)).quote();
        var receipt = engine.confirm(world, me, new RequestId("buy-1"), Intent.expand(home, 4),
                quote.quoteId(), quote.revision());
        assertEquals(COMMITTED, receipt.code());
        var merged = receipt.territory();
        assertEquals(71, merged.owned().area());
        assertEquals(EARLY, merged.heldSince());
        assertEquals(25, engine.territory(world, patch).orElseThrow().owned().area());
        assertEquals(2, engine.territories(world).size());
        assertTrue(merged.owned().intersect(engine.territory(world, patch).orElseThrow().owned()).isEmpty());
        assertEquals(4908, engine.available(world, me));
        assertEquals(ALLOW, engine.can(world, me, "BUILD", 5, 0));
        assertEquals(ALLOW, engine.can(world, me, "BUILD", 3, 0));
    }

    @Test void conflictsAndOwnOverlapCombineInOneQuote() {
        var mika = new ActorId("Mika");
        engine.seed(world, 0, Map.of(me, 5000L, mika, 100L), List.of(
                Territory.full(home, me, 0, 0, 5, EARLY),
                Territory.full(patch, me, -10, -2, 3, LATE),
                Territory.full(new TerritoryId("T3"), mika, 18, -1, 8, EARLY)));
        var quote = engine.preview(world, me, Intent.expand(home, 12)).quote();
        assertEquals(504, quote.newCells());
        assertEquals(1, quote.conflicts().size());
        assertEquals(51, quote.conflicts().getFirst().region().area());
        assertEquals(42, quote.ownOverlap().area());
        assertEquals(411, quote.purchasable());
        assertEquals(822, quote.purchaseCost());
        assertEquals(924, quote.purchasingPower());
        assertEquals(PARTIAL_AVAILABLE, engine.preview(world, me, Intent.expand(home, 12)).code());
        var receipt = engine.confirm(world, me, new RequestId("buy-2"), Intent.expand(home, 12),
                quote.quoteId(), quote.revision());
        assertEquals(COMMITTED, receipt.code());
        assertEquals(4178, engine.available(world, me));
        assertEquals(532, receipt.territory().owned().area());
        assertEquals(51, receipt.territory().frozen().area());
        assertEquals(3, engine.territories(world).size());
    }

    @Test void containmentAbsorbsAllOwnTerritoriesAtOnce() {
        var rich = new PurchaseEngine(new MemoryStore(), clock, new SequentialIdSource(), Rules.defaults());
        rich.seed(world, 0, Map.of(me, 1150L), List.of(
                Territory.full(home, me, 0, 0, 2, EARLY),
                Territory.full(patch, me, 10, 10, 2, LATE)));
        var intent = Intent.create(4, 4, 12);
        var quote = rich.preview(world, me, intent).quote();
        assertEquals(625, quote.newCells());
        assertEquals(50, quote.ownOverlap().area());
        assertEquals(575, quote.purchasable());
        assertEquals(1150, quote.purchaseCost());
        var receipt = rich.confirm(world, me, new RequestId("merge-1"), intent, quote.quoteId(), quote.revision());
        assertEquals(COMMITTED, receipt.code());
        var merged = receipt.territory();
        assertEquals(625, merged.owned().area());
        assertEquals(EARLY, merged.heldSince());
        assertEquals(EARLY, merged.createdAt());
        assertEquals(3, merged.version());
        assertEquals(1, rich.territories(world).size());
        assertTrue(rich.territory(world, home).isEmpty());
        assertTrue(rich.territory(world, patch).isEmpty());
        assertEquals(0, rich.available(world, me));
        assertEquals(1150, rich.treasury(world));
        assertEquals(ALLOW, rich.can(world, me, "BUILD", 10, 10));
        var types = rich.events(world).stream().map(Event::type).toList();
        assertEquals(2, types.stream().filter("TerritoryMerged"::equals).count());
        assertEquals(List.of(home.value(), patch.value()), rich.events(world).stream()
                .filter(e -> e.type().equals("TerritoryMerged")).map(e -> e.targetId().value()).toList());
    }

    @Test void mergeIsSkippedWhileAbsorbedTerritoryHasActiveGrant() {
        var grant = new Grant(new GrantId("G1"), patch, me, friend, "BUILD",
                Region.square(10, 10, 2), Instant.parse("2027-01-01T00:00:00Z"));
        var guarded = new PurchaseEngine(new MemoryStore(), clock, new SequentialIdSource(), Rules.defaults());
        guarded.seed(world, 0, Map.of(me, 1150L), List.of(
                Territory.full(home, me, 0, 0, 2, EARLY),
                Territory.full(patch, me, 10, 10, 2, LATE)), List.of(grant));
        var intent = Intent.create(4, 4, 12);
        var quote = guarded.preview(world, me, intent).quote();
        assertEquals(575, quote.purchasable());
        var receipt = guarded.confirm(world, me, new RequestId("skip-1"), intent, quote.quoteId(), quote.revision());
        assertEquals(COMMITTED, receipt.code());
        assertEquals(600, receipt.territory().owned().area());
        assertEquals(2, guarded.territories(world).size());
        assertTrue(guarded.territory(world, patch).isPresent());
        assertTrue(guarded.territory(world, home).isEmpty());
        assertEquals(ALLOW, guarded.can(world, friend, "BUILD", 10, 10));

        var expired = new Grant(new GrantId("G1"), patch, me, friend, "BUILD",
                Region.square(10, 10, 2), Instant.parse("2025-01-01T00:00:00Z"));
        var free = new PurchaseEngine(new MemoryStore(), clock, new SequentialIdSource(), Rules.defaults());
        free.seed(world, 0, Map.of(me, 1150L), List.of(
                Territory.full(home, me, 0, 0, 2, EARLY),
                Territory.full(patch, me, 10, 10, 2, LATE)), List.of(expired));
        var quote2 = free.preview(world, me, intent).quote();
        var receipt2 = free.confirm(world, me, new RequestId("skip-2"), intent, quote2.quoteId(), quote2.revision());
        assertEquals(COMMITTED, receipt2.code());
        assertEquals(625, receipt2.territory().owned().area());
        assertEquals(1, free.territories(world).size());
    }
}
