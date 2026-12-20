package io.github.anderson131a.landcore.core;

import io.github.anderson131a.landcore.api.*;
import io.github.anderson131a.landcore.core.NegotiationEngine.*;
import io.github.anderson131a.landcore.domain.Allocation;
import io.github.anderson131a.landcore.domain.Region;
import java.time.*;
import java.util.*;

/** Market commands share negotiation authorization, replay keys and world transactions. */
public final class AuctionEngine {
    public record MarketPolicy(String version, boolean bargaining, boolean auctions, int maxRounds,
                               long offerTtlDays, long offlineDays, long windowHours, long floorPrice) {
        public MarketPolicy {
            Ids.requireValid("market policy", version);
            if (maxRounds < 1 || offerTtlDays < 1 || offlineDays < 1 || windowHours < 1 || floorPrice < 1) {
                throw new IllegalArgumentException("invalid market policy");
            }
            Duration.ofDays(offerTtlDays);
            Duration.ofDays(offlineDays);
            Duration.ofHours(windowHours);
        }
        public static MarketPolicy defaults() {
            return new MarketPolicy("baseline-1", false, false, 10, 7, 14, 48, 1);
        }
        public static MarketPolicy showcase() {
            return new MarketPolicy("showcase-1", true, true, 10, 7, 14, 24, 1);
        }
    }

    public enum Status { OPEN, SETTLED, CANCELLED }
    public record Offer(long unitPrice, long version, int rounds, ActorId proposer, long held,
                        Instant expiresAt, boolean carryToAuction) {}
    public record Bid(String id, ActorId actor, TerritoryId source, long sourceVersion, long unitPrice,
                      long quantity, long sequence) {
        public long held() { return Math.multiplyExact(unitPrice, quantity); }
    }
    public record Row(ActorId actor, long unitPrice, long quantity, long sequence, long held, long won,
                      long paid, long refund, long offset, Region scope) {}
    public record Settlement(AuctionId id, List<Row> rows, long ownerIncome, long unallocated, Instant settledAt) {
        public Settlement { rows = List.copyOf(rows); }
    }
    public record Auction(AuctionId id, CaseId caseId, TerritoryId target, ActorId owner, Region region,
                          Instant openedAt, Instant closesAt, Status status, long version, long lastSequence,
                          Map<ActorId, Bid> bids, Settlement receipt) {
        public Auction { bids = Collections.unmodifiableMap(new LinkedHashMap<>(bids)); }

        Auction update(Status next, long sequence, Map<ActorId, Bid> active, Settlement result) {
            return new Auction(id, caseId, target, owner, region, openedAt, closesAt, next,
                    Math.incrementExact(version), sequence, active, result);
        }
    }
    /** Each posting moves money between an actor's available and held accounts or pays the owner. */
    public record Posting(RequestId cause, CaseId caseId, AuctionId auctionId, ActorId actor,
                          long availableDelta, long heldDelta, Instant at) {}

    public record MarketBook(Map<CaseId, MarketPolicy> policies, Map<CaseId, Offer> offers,
                             Map<AuctionId, Auction> auctions, Map<CaseId, AuctionId> lots,
                             List<Posting> ledger) {
        public MarketBook {
            policies = Map.copyOf(policies);
            offers = Map.copyOf(offers);
            auctions = Collections.unmodifiableMap(new LinkedHashMap<>(auctions));
            lots = Map.copyOf(lots);
            ledger = List.copyOf(ledger);
        }
        static MarketBook empty() { return new MarketBook(Map.of(), Map.of(), Map.of(), Map.of(), List.of()); }
    }

    sealed interface Trade extends Operation permits Proposal, Counter, Consent, Order, WithdrawBid {}
    record Proposal(Start intent, boolean verifiedScope, long price, boolean carry) implements Trade {}
    record Counter(CaseId id, long version, long offerVersion, long price) implements Trade {}
    record Consent(CaseId id, long version, long offerVersion) implements Trade {}
    record Order(AuctionId id, TerritoryId source, long price, long quantity) implements Trade {}
    record WithdrawBid(AuctionId id) implements Trade {}

    private final NegotiationEngine engine;
    private final PurchaseStore store;

    AuctionEngine(NegotiationEngine engine, PurchaseStore store) {
        this.engine = engine;
        this.store = store;
    }

    public Outcome start(SpaceId space, ActorId actor, RequestId request, TerritoryId source, TerritoryId target,
                         long unitPrice, boolean carryToAuction) {
        var intent = new Start(source, target, true, Region.empty(), Region.empty(), Instant.MAX);
        return engine.execute(space, actor, request, new Proposal(intent, false, unitPrice, carryToAuction));
    }

    /** Host-verified incoming intent, e.g. a previously approved scope in a replay snapshot. */
    public Outcome propose(SpaceId space, ActorId actor, RequestId request, TerritoryId source, TerritoryId target,
                           Region requested, long unitPrice, boolean carryToAuction) {
        var intent = new Start(source, target, false, requested, Region.empty(), Instant.MAX);
        return engine.execute(space, actor, request, new Proposal(intent, true, unitPrice, carryToAuction));
    }
    public Outcome counter(SpaceId space, ActorId actor, RequestId request, CaseId id, long expectedVersion,
                           long offerVersion, long unitPrice) {
        return engine.execute(space, actor, request, new Counter(id, expectedVersion, offerVersion, unitPrice));
    }
    public Outcome accept(SpaceId space, ActorId actor, RequestId request, CaseId id, long expectedVersion,
                          long offerVersion) {
        return engine.execute(space, actor, request, new Consent(id, expectedVersion, offerVersion));
    }
    public Outcome bid(SpaceId space, ActorId actor, RequestId request, AuctionId id, TerritoryId source,
                       long unitPrice, long quantity) {
        return engine.execute(space, actor, request, new Order(id, source, unitPrice, quantity));
    }
    public Outcome withdrawBid(SpaceId space, ActorId actor, RequestId request, AuctionId id) {
        return engine.execute(space, actor, request, new WithdrawBid(id));
    }

    private MarketBook book(SpaceId space) { return store.read(space).negotiations().market(); }
    public Optional<Offer> offer(SpaceId space, CaseId id) { return Optional.ofNullable(book(space).offers().get(id)); }
    public List<Auction> auctions(SpaceId space) { return List.copyOf(book(space).auctions().values()); }
    public Optional<Auction> auction(SpaceId space, AuctionId id) {
        return Optional.ofNullable(book(space).auctions().get(id));
    }
    public List<Posting> ledger(SpaceId space) { return book(space).ledger(); }
    public Optional<Settlement> receipt(SpaceId space, AuctionId id) {
        return auction(space, id).map(Auction::receipt);
    }
    public Settlement settle(SpaceId space, AuctionId id) {
        var lot = auction(space, id).orElse(null);
        if (lot == null || lot.status() == Status.CANCELLED) return null;
        if (lot.receipt() == null) engine.scheduler().processDue(space);
        return receipt(space, id).orElse(null);
    }
    public List<Row> standing(SpaceId space, AuctionId id) {
        var lot = auction(space, id).orElseThrow();
        return lot.receipt() != null ? lot.receipt().rows() : allocate(lot, lot.openedAt()).rows();
    }

    static Settlement allocate(Auction lot, Instant now) {
        var byId = new HashMap<String, Bid>();
        var input = new ArrayList<Allocation.Bid>();
        for (var b : lot.bids().values()) {
            byId.put(b.id(), b);
            input.add(new Allocation.Bid(b.id(), b.unitPrice(), b.quantity(), b.sequence()));
        }
        var result = Allocation.allocate(lot.region(), input);
        var rows = result.rows().stream().map(r -> {
            var b = byId.get(r.bid().id());
            return new Row(b.actor(), b.unitPrice(), b.quantity(), b.sequence(), b.held(), r.won(), r.paid(),
                    r.refund(), r.offset(), r.scope());
        }).toList();
        return new Settlement(lot.id(), rows, result.income(), result.unallocated(), now);
    }

    private static long held(Book book, ActorId actor) {
        long sum = 0;
        for (var entry : book.market().offers().entrySet()) {
            if (actor == null || book.cases().get(entry.getKey()).applicant().equals(actor)) {
                sum = Math.addExact(sum, entry.getValue().held());
            }
        }
        for (var lot : book.market().auctions().values()) {
            if (lot.status() != Status.OPEN) continue;
            for (var b : lot.bids().values()) {
                if (actor == null || b.actor().equals(actor)) sum = Math.addExact(sum, b.held());
            }
        }
        return sum;
    }

    public long held(SpaceId space, ActorId actor) {
        return held(store.read(space).negotiations(), Objects.requireNonNull(actor));
    }
    public long total(SpaceId space) {
        var world = store.read(space);
        long sum = Math.addExact(world.treasury(), held(world.negotiations(), null));
        for (long available : world.balances().values()) sum = Math.addExact(sum, available);
        return sum;
    }
}
