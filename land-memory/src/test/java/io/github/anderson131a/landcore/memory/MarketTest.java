package io.github.anderson131a.landcore.memory;

import io.github.anderson131a.landcore.api.*;
import io.github.anderson131a.landcore.core.*;
import io.github.anderson131a.landcore.core.AuctionEngine.*;
import io.github.anderson131a.landcore.core.NegotiationEngine.*;
import io.github.anderson131a.landcore.core.PurchaseEngine.*;
import io.github.anderson131a.landcore.domain.Region;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import static io.github.anderson131a.landcore.api.ResultCode.*;
import static org.junit.jupiter.api.Assertions.*;

class MarketTest {
    final SpaceId world = new SpaceId("valley");
    final ActorId me = new ActorId("me"), owner = new ActorId("Mika"), kuro = new ActorId("Kuro"),
            rin = new ActorId("Rin"), yuki = new ActorId("Yuki"), nao = new ActorId("Nao");
    final Instant origin = Instant.parse("2026-01-01T00:00:00Z");
    final MutableClock clock = new MutableClock(origin.minus(Duration.ofDays(15)));
    final MemoryStore store = new MemoryStore();
    final SequentialIdSource ids = new SequentialIdSource();
    final PurchaseEngine engine = new PurchaseEngine(store, clock, ids, Rules.defaults());
    final NegotiationEngine n = engine.negotiations(Policy.defaults(), MarketPolicy.showcase());
    final AuctionEngine m = n.market();
    final Region west = Region.rectangle(-5, -5, -3, 5), east = Region.rectangle(10, -9, 12, 7);
    TerritoryId home;
    int sequence;

    RequestId req() { return new RequestId("request-" + ++sequence); }
    TerritoryId land(ActorId actor) { return new TerritoryId(actor.value()); }

    MarketTest() {
        var titles = new ArrayList<Territory>();
        titles.add(Territory.full(land(owner), owner, 18, -1, 8, Instant.EPOCH));
        int x = 50;
        for (var a : List.of(kuro, rin, yuki, nao)) {
            titles.add(Territory.full(land(a), a, x, 0, 1, Instant.EPOCH));
            x += 5;
        }
        engine.seed(world, 0, Map.of(me, 5000L, owner, 5000L, kuro, 5000L, rin, 5000L, yuki, 5000L, nao, 5000L), titles);
        n.scheduler().recordActivity(world, owner, req(), 1, Presence.OFFLINE);
        hour(0);
        home = buy(Intent.create(0, 0, 5)).id();
    }

    Territory buy(Intent intent) {
        var q = engine.preview(world, me, intent).quote();
        return engine.confirm(world, me, req(), intent, q.quoteId(), q.revision()).territory();
    }

    void hour(long h) {
        clock.setTo(origin.plus(Duration.ofHours(h)));
        var a = n.activity(world, owner).orElseThrow();
        if (a.presence() == Presence.OFFLINE) assertEquals(COMMITTED,
                n.scheduler().observeThrough(world, owner, req(), a.sequence() + 1, a.observedThrough(), clock.instant()).code());
        n.scheduler().processDue(world);
        assertEquals(30000, m.total(world));
    }

    void bargain() {
        assertEquals(4758, engine.available(world, me));
        var c = m.propose(world, kuro, req(), land(kuro), home, west, 3, false).negotiation();
        assertEquals(99, m.held(world, kuro));
        hour(6);
        assertEquals(COMMITTED, m.counter(world, me, req(), c.id(), 1, 1, 8).code());
        assertEquals(99, m.held(world, kuro));
        assertEquals(COMMITTED, m.counter(world, kuro, req(), c.id(), 2, 2, 5).code());
        assertEquals(165, m.held(world, kuro));
        hour(12);
        assertEquals(OFFER_STALE, m.accept(world, me, req(), c.id(), 3, 1).code());
        assertEquals(COMMITTED, m.accept(world, me, req(), c.id(), 3, 3).code());
        assertEquals(Decision.DENY, engine.can(world, kuro, "BUILD", -5, 0));
        hour(48);
        assertEquals(4923, engine.available(world, me));
        assertEquals(0, m.held(world, kuro));
        assertEquals(Decision.ALLOW, engine.can(world, kuro, "BUILD", -5, 0));
        assertEquals(Decision.DENY, engine.can(world, kuro, "BUILD", -2, 0));
    }

    AuctionId open() {
        hour(120);
        assertEquals(574, buy(Intent.expand(home, 12)).owned().area());
        var result = m.start(world, me, req(), home, land(owner), 3, true);
        assertEquals(COMMITTED, result.code());
        assertEquals(153, m.held(world, me));
        hour(168);
        var lot = m.auctions(world).getFirst();
        assertEquals(east, lot.region());
        assertEquals(origin.plus(Duration.ofHours(192)), lot.closesAt());
        return lot.id();
    }

    @Test void orderReceiptsOnlyRetainTheCallersBidAndReplayAfterWithdrawal() {
        var lot = open();
        var request = req();
        var first = m.bid(world, rin, request, lot, land(rin), 6, 10);
        assertEquals(COMMITTED, first.code());
        assertEquals(Set.of(rin), first.auction().bids().keySet());
        var replacement = m.bid(world, rin, req(), lot, land(rin), 7, 12);
        assertEquals(Set.of(rin), replacement.auction().bids().keySet());
        assertEquals(84, replacement.auction().bids().get(rin).held());
        assertEquals(Set.of(me, rin), m.auction(world, lot).orElseThrow().bids().keySet());
        assertTrue(m.withdrawBid(world, rin, req(), lot).auction().bids().isEmpty());
        assertEquals(first, m.bid(world, rin, request, lot, land(rin), 6, 10));
        assertEquals(0, m.held(world, rin));
        assertEquals(Set.of(me), m.auction(world, lot).orElseThrow().bids().keySet());
    }

    @Test void replayThroughSettlementAndRepeat() {
        bargain();
        var id = open();
        assertEquals(3864, engine.available(world, me));
        var actors = List.of(rin, yuki, nao, me, nao, rin, yuki, me);
        int[][] steps = {{170,4,21,30},{170,5,18,12},{170,2,24,12},{174,6,30,30},
                {178,7,19,30},{182,8,21,11},{186,8,18,0},{190,9,22,22}};
        for (int i = 0; i < steps.length; i++) {
            var a = actors.get(i);
            var step = steps[i];
            hour(step[0]);
            var request = req();
            var source = a.equals(me) ? home : land(a);
            var result = m.bid(world, a, request, id, source, step[1], step[2]);
            assertEquals(COMMITTED, result.code());
            assertEquals(result, m.bid(world, a, request, id, source, step[1], step[2]));
            assertEquals(step[3], m.standing(world, id).stream().filter(r -> r.actor().equals(me)).findFirst().orElseThrow().won());
        }
        hour(192);
        var saved = store.read(world);
        var receipt = m.receipt(world, id).orElseThrow();
        assertEquals(receipt, m.settle(world, id));
        assertSame(saved, store.read(world));
        assertEquals(430, receipt.ownerIncome());
        assertEquals(3819, engine.available(world, me));
        assertEquals(5430, engine.available(world, owner));
        assertEquals(213, receipt.rows().stream().mapToLong(Row::refund).sum());
        assertEquals(22, engine.grants(world, me).getFirst().region().area());
        assertEquals(Decision.ALLOW, engine.can(world, kuro, "BUILD", -5, 0));
        assertEquals(Decision.DENY, engine.can(world, me, "OPEN_CONTAINER", 10, -9));
        assertEquals(0, m.held(world, me));
        assertEquals(30000, m.total(world));
    }

    void order(AuctionId id, ActorId a, long price, long quantity) {
        assertEquals(COMMITTED, m.bid(world, a, req(), id, a.equals(me) ? home : land(a), price, quantity).code());
        assertEquals(30000, m.total(world));
    }

    void verify(AuctionId id, long income, long left, List<ActorId> actors, long[][] expected) {
        hour(192);
        var result = m.receipt(world, id).orElseThrow();
        assertEquals(income, result.ownerIncome());
        assertEquals(5000 + income, engine.available(world, owner));
        assertEquals(left, result.unallocated());
        assertEquals(actors, result.rows().stream().map(Row::actor).toList());
        var allocated = Region.empty();
        for (int i = 0; i < expected.length; i++) {
            var row = result.rows().get(i);
            assertArrayEquals(expected[i], new long[]{row.won(), row.paid(), row.refund()});
            assertFalse(allocated.overlaps(row.scope()));
            allocated = allocated.union(row.scope());
            assertEquals(0, m.held(world, row.actor()));
        }
        assertEquals(east.area() - left, allocated.area());
        assertEquals(0, m.ledger(world).stream().mapToLong(p -> p.availableDelta() + p.heldDelta()).sum());
        assertEquals(1, engine.events(world).stream().filter(e -> e.type().equals("AuctionSettled")).count());
    }

    @Test void A02HighLastBid() {
        var id = open();
        order(id, yuki, 4, 21);
        order(id, nao, 5, 18);
        order(id, rin, 2, 24);
        order(id, me, 6, 30);
        order(id, rin, 7, 19);
        order(id, yuki, 8, 21);
        order(id, nao, 8, 18);
        order(id, rin, 10, 27);
        verify(id, 462, 0, List.of(rin, yuki, nao, me),
                new long[][]{{27,270,0},{21,168,0},{3,24,120},{0,0,180}});
    }

    @Test void A03EqualPricesUseReplacementSequence() {
        var id = open();
        order(id, nao, 4, 21);
        order(id, rin, 5, 18);
        order(id, yuki, 2, 24);
        order(id, me, 6, 30);
        order(id, yuki, 7, 19);
        order(id, nao, 8, 21);
        order(id, rin, 8, 18);
        order(id, me, 8, 30);
        verify(id, 408, 0, List.of(nao, rin, me, yuki),
                new long[][]{{21,168,0},{18,144,0},{12,96,144},{0,0,133}});
    }

    AuctionId noCarry() {
        hour(120);
        buy(Intent.expand(home, 12));
        m.start(world, me, req(), home, land(owner), 3, false);
        hour(168);
        assertEquals(0, m.held(world, me));
        return m.auctions(world).getFirst().id();
    }

    @Test void A04PartialFill() {
        var id = noCarry();
        order(id, rin, 6, 10);
        order(id, me, 4, 7);
        verify(id, 88, 34, List.of(rin, me), new long[][]{{10,60,0},{7,28,0}});
        assertEquals(Decision.DENY, engine.can(world, me, "BUILD", 12, 7));
    }

    @Test void A05WithdrawRefund() {
        var id = open();
        order(id, rin, 6, 21);
        long before = engine.available(world, me);
        var request = req();
        assertEquals(COMMITTED, m.withdrawBid(world, me, request, id).code());
        assertEquals(COMMITTED, m.withdrawBid(world, me, request, id).code());
        assertEquals(before + 153, engine.available(world, me));
        verify(id, 126, 30, List.of(rin), new long[][]{{21,126,0}});
    }

    @Test void A06NoBids() {
        verify(noCarry(), 0, 51, List.of(), new long[0][]);
        assertTrue(engine.grants(world, me).isEmpty());
    }

    @Test void rejectedChangesPreserveHoldsAndPriority() {
        var id = open();
        order(id, rin, 6, 21);
        var snapshot = store.read(world);
        assertEquals(INSUFFICIENT_FUNDS, m.bid(world, rin, req(), id, land(rin), 100, 51).code());
        assertEquals(OVERFLOW, m.bid(world, rin, req(), id, land(rin), Long.MAX_VALUE, 2).code());
        assertEquals(BID_BELOW_FLOOR, m.bid(world, rin, req(), id, land(rin), 0, 2).code());
        assertEquals(INVALID_INPUT, m.bid(world, rin, req(), id, land(rin), 1, -2).code());
        assertEquals(INVALID_INPUT, m.bid(world, rin, req(), id, land(rin), 1, 52).code());
        assertEquals(NOT_AUTHORIZED, m.bid(world, owner, req(), id, land(owner), 1, 2).code());
        assertEquals(NOT_AUTHORIZED, m.bid(world, yuki, req(), id, land(rin), 1, 2).code());
        assertSame(snapshot, store.read(world));
        assertEquals(126, m.held(world, rin));
        order(id, rin, 100, 50);
        assertEquals(0, engine.available(world, rin));
        clock.advance(Duration.ofDays(1));
        assertEquals(AUCTION_CLOSED, m.withdrawBid(world, rin, req(), id).code());
    }

    @Test void ownerReturnAt191CancelsAndRefundsEveryone() {
        bargain();
        var id = open();
        order(id, rin, 6, 21);
        hour(191);
        n.scheduler().recordActivity(world, owner, req(), n.activity(world, owner).orElseThrow().sequence() + 1,
                Presence.ONLINE);
        hour(192);
        assertEquals(Status.CANCELLED, m.auction(world, id).orElseThrow().status());
        assertNull(m.settle(world, id));
        assertEquals(4017, engine.available(world, me));
        assertEquals(5000, engine.available(world, rin));
        assertEquals(5000, engine.available(world, owner));
        assertEquals(Decision.ALLOW, engine.can(world, kuro, "BUILD", -4, -4));
        assertTrue(engine.grants(world, me).isEmpty());
    }

    @Test void staleEvidenceCannotOpenOrSettleAndRecoveryStartsNewWindow() {
        hour(120);
        buy(Intent.expand(home, 12));
        n.start(world, me, req(), home, land(owner));
        clock.advance(Duration.ofDays(80));
        n.scheduler().processDue(world);
        assertTrue(m.auctions(world).isEmpty());
        var a = n.activity(world, owner).orElseThrow();
        n.scheduler().observeThrough(world, owner, req(), a.sequence() + 1, clock.instant(), clock.instant());
        n.scheduler().processDue(world);
        var lot = m.auctions(world).getFirst();
        assertEquals(clock.instant().plus(Duration.ofDays(14)), lot.closesAt());
        order(lot.id(), rin, 6, 21);
        clock.advance(Duration.ofDays(60));
        assertNull(m.settle(world, lot.id()));
        assertEquals(5000, engine.available(world, owner));
        assertTrue(engine.grants(world, rin).isEmpty());
        n.scheduler().observeThrough(world, owner, req(), a.sequence() + 2, clock.instant(), clock.instant());
        assertEquals(Status.CANCELLED, m.auction(world, lot.id()).orElseThrow().status());
        assertEquals(5000, engine.available(world, rin));
        assertEquals(30000, m.total(world));
    }

    @Test void failedSettlementLeavesOriginalSnapshotRetryable() {
        var id = open();
        order(id, rin, 6, 21);
        clock.advance(Duration.ofDays(1));
        var a = n.activity(world, owner).orElseThrow();
        n.scheduler().observeThrough(world, owner, req(), a.sequence() + 1, a.observedThrough(), clock.instant());
        var snapshot = store.read(world);
        var fail = new PurchaseEngine(store, clock, kind -> {
            if (kind.equals("grant")) throw new IllegalStateException("injected after debit");
            return ids.next(kind);
        }, Rules.defaults()).negotiations(Policy.defaults(), MarketPolicy.showcase());
        assertThrows(IllegalStateException.class, () -> fail.market().settle(world, id));
        assertSame(snapshot, store.read(world));
        assertEquals(153, m.held(world, me));
        assertEquals(126, m.held(world, rin));
        assertEquals(216, m.settle(world, id).ownerIncome());
        assertEquals(30000, m.total(world));
    }

    @Test void resumeAt186ProducesIdenticalEventsBalancesAndReceipt() {
        bargain();
        var id = open();
        hour(170);
        order(id, rin, 4, 21);
        order(id, yuki, 5, 18);
        order(id, nao, 2, 24);
        hour(174);
        order(id, me, 6, 30);
        hour(178);
        order(id, nao, 7, 19);
        hour(182);
        order(id, rin, 8, 21);
        hour(186);
        order(id, yuki, 8, 18);
        var branch = store.fork(world);
        var time = new MutableClock(clock.instant());
        var restored = new PurchaseEngine(branch, time, ids.fork(), Rules.defaults())
                .negotiations(Policy.defaults(), MarketPolicy.showcase());
        int checkpoint = sequence;
        hour(190);
        order(id, me, 9, 22);
        hour(192);
        assertTrue(restored.market().receipt(world, id).isEmpty());
        sequence = checkpoint;
        for (int h : List.of(190, 192)) {
            time.setTo(origin.plus(Duration.ofHours(h)));
            var a = restored.activity(world, owner).orElseThrow();
            restored.scheduler().observeThrough(world, owner, req(), a.sequence() + 1, a.observedThrough(), time.instant());
            restored.scheduler().processDue(world);
            if (h == 190) restored.market().bid(world, me, req(), id, home, 9, 22);
        }
        assertEquals(store.read(world), branch.read(world));
    }

    @Test void twoConcurrentLotsCannotOverdrawOneWallet() throws Exception {
        hour(120);
        var split = Region.rectangle(10, -9, 12, -1);
        m.propose(world, kuro, req(), land(kuro), land(owner), split, 0, false);
        m.propose(world, nao, req(), land(nao), land(owner), east.subtract(split), 0, false);
        hour(168);
        assertEquals(2, m.auctions(world).size());
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var futures = new ArrayList<Future<ResultCode>>();
            for (var lot : m.auctions(world)) {
                var request = req();
                futures.add(pool.submit(() -> {
                    barrier.await(5, TimeUnit.SECONDS);
                    return m.bid(world, rin, request, lot.id(), land(rin), 200, 20).code();
                }));
            }
            assertEquals(Set.of(COMMITTED, INSUFFICIENT_FUNDS), Set.of(futures.get(0).get(), futures.get(1).get()));
        }
        assertEquals(1000, engine.available(world, rin));
        assertEquals(4000, m.held(world, rin));
        hour(192);
        assertEquals(9000, engine.available(world, owner));
        assertEquals(0, m.held(world, rin));
    }

    @Test void ownerAskRequiresPayerConsentAndCannotBypassRoundLimit() {
        var service = engine.negotiations(Policy.defaults(),
                new MarketPolicy("one", true, false, 1, 7, 14, 24, 1)).market();
        var c = service.propose(world, kuro, req(), land(kuro), home, west, 3, false).negotiation();
        service.counter(world, me, req(), c.id(), 1, 1, 8);
        assertEquals(99, service.held(world, kuro));
        assertEquals(INVALID_TRANSITION, service.counter(world, kuro, req(), c.id(), 2, 2, 5).code());
        assertEquals(COMMITTED, service.accept(world, kuro, req(), c.id(), 2, 2).code());
        assertEquals(264, service.held(world, kuro));
        hour(48);
        assertEquals(5022, engine.available(world, me));
        assertEquals(0, service.held(world, kuro));
    }

    @Test void sellerCannotDebitAndRejectedOrWithdrawnOffersRefund() {
        var c = m.propose(world, kuro, req(), land(kuro), home, west, 3, false).negotiation();
        assertEquals(COMMITTED, m.counter(world, me, req(), c.id(), 1, 1, 1000).code());
        assertEquals(INSUFFICIENT_FUNDS, m.accept(world, kuro, req(), c.id(), 2, 2).code());
        assertEquals(99, m.held(world, kuro));
        assertEquals(OFFER_STALE, n.accept(world, me, req(), c.id(), 2).code());
        n.reject(world, me, req(), c.id(), 2);
        assertEquals(5000, engine.available(world, kuro));
        var other = m.propose(world, rin, req(), land(rin), home, west, 5, false).negotiation();
        n.withdraw(world, rin, req(), other.id(), 1);
        assertEquals(5000, engine.available(world, rin));
        assertEquals(30000, m.total(world));
    }

    @Test void expiryAndTerritoryInvalidationReleaseHolds() {
        var c = m.propose(world, kuro, req(), land(kuro), home, west, 3, false).negotiation();
        hour(6);
        m.counter(world, me, req(), c.id(), 1, 1, 8);
        hour(168);
        assertEquals(State.INVALIDATED, n.find(world, c.id()).orElseThrow().state());
        assertEquals(5000, engine.available(world, kuro));
        m.propose(world, rin, req(), land(rin), home, west, 5, false);
        assertEquals(165, m.held(world, rin));
        buy(Intent.expand(home, 12));
        assertEquals(5000, engine.available(world, rin));
        assertEquals(30000, m.total(world));
    }

    @Test void sameLotIsSharedAndPartialOverlapFailsClosed() {
        hour(120);
        buy(Intent.expand(home, 12));
        m.start(world, me, req(), home, land(owner), 3, true);
        assertEquals(LOT_CHANGED, m.propose(world, rin, req(), land(rin), land(owner),
                Region.rectangle(10, 0, 11, 0), 6, true).code());
        assertEquals(COMMITTED, m.propose(world, rin, req(), land(rin), land(owner), east, 6, true).code());
        hour(168);
        assertEquals(1, m.auctions(world).size());
        var lot = m.auctions(world).getFirst();
        assertEquals(2, lot.bids().size());
        verify(lot.id(), 306, 0, List.of(rin, me), new long[][]{{51,306,0},{0,0,153}});
        assertEquals(LOT_CHANGED, m.propose(world, yuki, req(), land(yuki), land(owner), east, 7, true).code());
    }

    @Test void allFourPolicyCombinations() {
        for (boolean bargaining : List.of(false, true)) {
            for (boolean auctions : List.of(false, true)) {
                var f = new MarketTest();
                var service = f.engine.negotiations(Policy.defaults(),
                        new MarketPolicy("test", bargaining, auctions, 2, 7, 14, 24, 1));
                f.hour(120);
                f.buy(Intent.expand(f.home, 12));
                var market = service.market();
                if (!bargaining) assertEquals(FEATURE_DISABLED, market.start(world, me, f.req(), f.home,
                        land(owner), 3, false).code());
                var result = market.start(world, me, f.req(), f.home, land(owner), bargaining ? 3 : 0, false);
                assertEquals(COMMITTED, result.code());
                f.hour(168);
                assertEquals(0, market.held(world, me));
                assertEquals(auctions ? State.AUCTION : State.CARETAKER,
                        service.find(world, result.negotiation().id()).orElseThrow().state());
                assertEquals(auctions ? Decision.DENY : Decision.ALLOW, f.engine.can(world, me, "REPAIR", 10, 0));
                assertEquals(Decision.DENY, f.engine.can(world, me, "BUILD", 10, 0));
            }
        }
    }
}
