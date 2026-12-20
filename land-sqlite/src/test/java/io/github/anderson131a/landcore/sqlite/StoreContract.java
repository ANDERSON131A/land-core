package io.github.anderson131a.landcore.sqlite;

import io.github.anderson131a.landcore.api.*;
import io.github.anderson131a.landcore.core.*;
import io.github.anderson131a.landcore.core.AuctionEngine.*;
import io.github.anderson131a.landcore.core.NegotiationEngine.*;
import io.github.anderson131a.landcore.core.PurchaseEngine.*;
import io.github.anderson131a.landcore.domain.Region;
import java.time.*;
import java.util.*;

/** Reusable black-box trace. Takes only portable ports, so the same trace can run on MemoryStore. */
public final class StoreContract {
    static final SpaceId SPACE = new SpaceId("valley");
    static final ActorId ME = new ActorId("me"), OWNER = new ActorId("owner"), RIVAL = new ActorId("rival");
    static final TerritoryId HOME = new TerritoryId("home"), EAST = new TerritoryId("east"), WEST = new TerritoryId("west");
    static final Instant T0 = Instant.parse("2026-01-01T00:00:00.123456789Z");
    static final Intent EXPAND = Intent.expand(HOME, 12);
    static final RequestId BUY = new RequestId("buy"), START = new RequestId("start"), BID = new RequestId("bid");
    static final Region SCOPE = Region.rectangle(-5, -5, -3, 5);
    final PurchaseStore store;
    final PurchaseEngine engine;
    final NegotiationEngine n;
    final AuctionEngine m;
    final Instant now;

    StoreContract(PurchaseStore store, IdSource ids, Instant now) {
        this.store = store;
        this.now = now;
        engine = new PurchaseEngine(store, Clock.fixed(now, ZoneOffset.UTC), ids, Rules.defaults());
        n = engine.negotiations(Policy.defaults(), MarketPolicy.showcase());
        m = n.market();
    }

    void seed() {
        engine.seed(SPACE, 17, Map.of(ME, 5000L, OWNER, 5000L, RIVAL, 5000L), List.of(
                Territory.full(HOME, ME, 0, 0, 5, Instant.EPOCH),
                Territory.full(EAST, OWNER, 18, -1, 8, Instant.EPOCH),
                Territory.full(WEST, RIVAL, -40, -40, 1, Instant.EPOCH)));
    }

    void begin() {
        seed();
        var quote = engine.preview(SPACE, ME, EXPAND).quote();
        require(engine.confirm(SPACE, ME, BUY, EXPAND, quote.quoteId(), 17).code());
        require(n.scheduler().observeThrough(SPACE, OWNER, new RequestId("seen"), 1,
                T0.minus(Duration.ofDays(15)), T0).code());
        require(m.start(SPACE, ME, START, HOME, EAST, 3, true).code());
        var offer = m.propose(SPACE, RIVAL, new RequestId("propose"), WEST, HOME, SCOPE, 3, false);
        require(offer.code());
        var id = offer.negotiation().id();
        require(m.counter(SPACE, ME, new RequestId("ask"), id, 1, 1, 8).code());
        require(m.counter(SPACE, RIVAL, new RequestId("counter"), id, 2, 2, 5).code());
        require(m.accept(SPACE, ME, new RequestId("accept"), id, 3, 3).code());
    }

    void advance() {
        var a = n.activity(SPACE, OWNER).orElseThrow();
        require(n.scheduler().observeThrough(SPACE, OWNER, new RequestId("seen-" + a.sequence()),
                a.sequence() + 1, a.observedThrough(), now).code());
        n.scheduler().processDue(SPACE);
    }

    AuctionId bid() {
        advance();
        var id = m.auctions(SPACE).getFirst().id();
        require(m.bid(SPACE, RIVAL, BID, id, WEST, 8, 21).code());
        require(m.bid(SPACE, ME, new RequestId("raise"), id, HOME, 9, 35).code());
        return id;
    }

    static void require(ResultCode code) {
        if (code != ResultCode.COMMITTED) throw new AssertionError(code);
    }

    public static PurchaseStore.World run(PurchaseStore store, IdSource ids) {
        new StoreContract(store, ids, T0).begin();
        var lot = new StoreContract(store, ids, T0.plus(Duration.ofDays(2))).bid();
        var end = new StoreContract(store, ids, T0.plus(Duration.ofDays(3)));
        end.advance();
        if (end.m.receipt(SPACE, lot).orElseThrow().ownerIncome() != 443 || end.m.total(SPACE) != 15000
                || end.engine.can(SPACE, RIVAL, "BUILD", -4, 0) != Decision.ALLOW
                || end.engine.can(SPACE, ME, "BUILD", 10, -9) != Decision.ALLOW) {
            throw new AssertionError("settlement differs from contract");
        }
        return store.read(SPACE);
    }
}
