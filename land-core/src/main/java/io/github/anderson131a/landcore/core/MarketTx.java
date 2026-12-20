package io.github.anderson131a.landcore.core;

import io.github.anderson131a.landcore.api.*;
import io.github.anderson131a.landcore.core.AuctionEngine.*;
import io.github.anderson131a.landcore.core.NegotiationEngine.*;
import io.github.anderson131a.landcore.core.PurchaseEngine.Rules;
import io.github.anderson131a.landcore.domain.Region;
import java.time.*;
import java.util.*;
import static io.github.anderson131a.landcore.api.ResultCode.*;
import static io.github.anderson131a.landcore.core.NegotiationEngine.State.*;

/** Money and auction changes staged in the same private transaction as grants and case decisions. */
final class MarketTx {
    private final NegotiationTx tx;
    final Map<ActorId, Long> balances;
    final Map<CaseId, MarketPolicy> policies;
    final Map<CaseId, Offer> offers;
    private final Map<AuctionId, Auction> auctions;
    private final Map<CaseId, AuctionId> lots;
    private final List<Posting> ledger;
    Auction changedLot;

    MarketTx(NegotiationTx tx) {
        this.tx = tx;
        var book = tx.original.negotiations().market();
        balances = new HashMap<>(tx.original.balances());
        policies = new HashMap<>(book.policies());
        offers = new HashMap<>(book.offers());
        auctions = new LinkedHashMap<>(book.auctions());
        lots = new HashMap<>(book.lots());
        ledger = new ArrayList<>(book.ledger());
    }

    MarketBook book() { return new MarketBook(policies, offers, auctions, lots, ledger); }
    MarketPolicy policy(Negotiation c) { return policies.getOrDefault(c.id(), MarketPolicy.defaults()); }
    Auction lot(Negotiation c) { return auctions.get(lots.get(c.id())); }
    boolean cancelled(Negotiation c) { return lot(c) != null && lot(c).status() == Status.CANCELLED; }

    ResultCode trade(Trade trade, Policy policy, Rules rules, MarketPolicy config) {
        return switch (trade) {
            case Proposal p -> propose(p, policy, rules, config);
            case Counter c -> negotiate(c.id(), c.version(), c.offerVersion(), c.price(), rules);
            case Consent c -> negotiate(c.id(), c.version(), c.offerVersion(), null, rules);
            case Order o -> bid(o, rules);
            case WithdrawBid w -> withdraw(w.id());
        };
    }

    private void post(Negotiation c, AuctionId lot, ActorId actor, long available, long held) {
        if (available == 0 && held == 0) return;
        long balance = Math.addExact(balances.getOrDefault(actor, 0L), available);
        if (balance < 0) throw new IllegalStateException("unsecured posting");
        balances.put(actor, balance);
        ledger.add(new Posting(tx.cause, c.id(), lot, actor, available, held, tx.now));
    }

    private boolean replace(Negotiation c, AuctionId lot, ActorId actor, long before, long after) {
        long delta = Math.subtractExact(after, before);
        if (delta > balances.getOrDefault(actor, 0L)) return false;
        post(c, lot, actor, -delta, delta);
        return true;
    }

    private ResultCode propose(Proposal p, Policy policy, Rules rules, MarketPolicy config) {
        if (p.price() < 0 || p.carry() && p.price() == 0) return INVALID_INPUT;
        if (p.price() > 0 && !config.bargaining() || p.carry() && !config.auctions()) return FEATURE_DISABLED;
        if (p.carry() && p.price() < config.floorPrice()) return BID_BELOW_FLOOR;
        var result = tx.start(p.intent(), policy, rules, config, p.verifiedScope());
        if (result != COMMITTED || p.price() == 0) return result;
        var c = tx.changed;
        if (c.state() == WAITING_ELIGIBILITY) return HOLD_TOO_SHORT;
        long held = Math.multiplyExact(c.requested().area(), p.price());
        if (!replace(c, null, c.applicant(), 0, held)) return INSUFFICIENT_FUNDS;
        offers.put(c.id(), new Offer(p.price(), 1, 0, c.applicant(), held,
                tx.now.plus(Duration.ofDays(config.offerTtlDays())), p.carry()));
        tx.marketEvent("OfferPlaced", c, held, c.applicant());
        return COMMITTED;
    }

    private ResultCode negotiate(CaseId id, long version, long expectedOffer, Long counter, Rules rules) {
        var c = tx.cases.get(id);
        if (c == null) return INVALID_INPUT;
        if (!policy(c).bargaining()) return FEATURE_DISABLED;
        var actor = tx.key.actor();
        boolean payer = actor.equals(c.applicant());
        if (!payer && !actor.equals(c.respondent())) return NOT_AUTHORIZED;
        var old = offers.get(id);
        if (old == null || old.version() != expectedOffer || !tx.now.isBefore(old.expiresAt())) return OFFER_STALE;
        if (c.version() != version) return STALE_REVISION;
        if (c.state() != NOTICE && c.state() != AWAITING_REPLY && c.state() != COUNTERED) return INVALID_TRANSITION;
        if (actor.equals(old.proposer())) return NOT_AUTHORIZED;
        if (!tx.valid(c, rules)) return LOT_CHANGED;
        if (counter != null && counter <= 0) return INVALID_INPUT;
        if (counter != null && old.rounds() >= policy(c).maxRounds()) return INVALID_TRANSITION;
        long price = counter == null ? old.unitPrice() : counter;
        long amount = Math.multiplyExact(price, c.requested().area());
        // A seller's ask is not authorization to debit the buyer.
        long held = payer ? amount : old.held();
        if (!replace(c, null, c.applicant(), old.held(), held)) return INSUFFICIENT_FUNDS;
        if (counter != null) {
            offers.put(id, new Offer(price, Math.incrementExact(old.version()), Math.incrementExact(old.rounds()),
                    actor, held, old.expiresAt(), false));
            tx.save(c.move(COUNTERED, tx.now, null), "OfferReplaced");
        } else {
            offers.put(id, new Offer(price, old.version(), old.rounds(), old.proposer(), held, old.expiresAt(), false));
            if (tx.now.isBefore(c.noticeEndsAt())) tx.save(c.move(ACCEPTED_PENDING, tx.now, null), "NegotiationAccepted");
            else tx.activate(c);
        }
        return COMMITTED;
    }

    void release(Negotiation c) {
        var offer = offers.remove(c.id());
        if (offer == null) return;
        replace(c, null, c.applicant(), offer.held(), 0);
        tx.marketEvent("OfferReleased", c, offer.held(), c.applicant());
    }

    void payOffer(Negotiation c) {
        var offer = offers.remove(c.id());
        if (offer == null) return;
        long payment = Math.multiplyExact(offer.unitPrice(), c.requested().area());
        if (payment != offer.held()) throw new IllegalStateException("offer is not fully secured");
        post(c, null, c.applicant(), 0, -payment);
        post(c, null, c.respondent(), payment, 0);
        tx.marketEvent("OfferPaid", c, payment, c.respondent());
    }

    boolean overlaps(TerritoryId target, Region region, MarketPolicy config) {
        for (var lot : auctions.values()) {
            if (lot.status() == Status.SETTLED && lot.target().equals(target)
                    && lot.receipt().rows().stream().anyMatch(r -> r.scope().overlaps(region))) return true;
        }
        for (var c : tx.cases.values()) {
            if (c.state().terminal() || !c.target().equals(target) || !region.overlaps(c.requested())) continue;
            if (!config.auctions() && !policy(c).auctions()) continue;
            if (!config.equals(policy(c)) || !region.equals(c.requested()) || c.state() == AUCTION) return true;
        }
        return false;
    }

    /** Shared eligibility predicate at admission and at settlement. */
    private boolean eligible(Negotiation c, ActorId actor, TerritoryId source) {
        if (source == null || c.respondent().equals(actor)) return false;
        var land = tx.original.territories().get(source);
        if (land == null || !land.owner().equals(actor) || tx.now.isBefore(land.heldSince()
                .plus(Duration.ofDays(c.policy().minHoldDays())))) return false;
        return tx.cases.values().stream().noneMatch(previous -> previous.state() == REJECTED
                && previous.applicant().equals(actor) && previous.respondent().equals(c.respondent())
                && previous.requested().overlaps(c.requested()));
    }

    private void save(Auction lot) {
        changedLot = lot;
        auctions.put(lot.id(), lot);
    }

    void open(Negotiation c) {
        var p = policy(c);
        var evidence = tx.activity.get(c.respondent());
        Instant offlineEnd = evidence.offlineSince().plus(Duration.ofDays(p.offlineDays()));
        Instant windowEnd = tx.now.plus(Duration.ofHours(p.windowHours()));
        Instant close = offlineEnd.isAfter(windowEnd) ? offlineEnd : windowEnd;
        Auction shared = null;
        for (var other : auctions.values()) {
            if (!other.target().equals(c.target()) || !other.region().overlaps(c.requested())) continue;
            if (other.status() == Status.OPEN) {
                if (!other.region().equals(c.requested()) || !other.closesAt().equals(close)) {
                    tx.end(c, INVALIDATED, "LotChanged");
                    return;
                }
                shared = other;
            }
            if (other.status() == Status.SETTLED && other.receipt().rows().stream()
                    .anyMatch(r -> r.scope().overlaps(c.requested()))) {
                tx.end(c, INVALIDATED, "LotChanged");
                return;
            }
        }
        if (!close.isBefore(c.expiresAt())) {
            tx.end(c, INVALIDATED, "LotChanged");
            return;
        }
        boolean existing = shared != null;
        if (!existing) {
            var id = new AuctionId(tx.ids.next("auction"));
            if (auctions.containsKey(id)) throw new IllegalStateException("duplicate auction id");
            shared = new Auction(id, c.id(), c.target(), c.respondent(), c.requested(), tx.now, close,
                    Status.OPEN, 1, 0, Map.of(), null);
            save(shared);
        }
        lots.put(c.id(), shared.id());
        tx.save(c.move(AUCTION, tx.now, null), existing ? "AuctionJoined" : "AuctionOpened");
        var offer = offers.get(c.id());
        if (offer != null && offer.carryToAuction() && eligible(c, c.applicant(), c.source())
                && !shared.bids().containsKey(c.applicant())) {
            offers.remove(c.id());
            // Move the commitment between references; available balance stays unchanged.
            post(c, null, c.applicant(), 0, -offer.held());
            post(c, shared.id(), c.applicant(), 0, offer.held());
            place(shared, c, c.applicant(), c.source(), offer.unitPrice(), c.requested().area());
        } else release(c);
    }

    private void place(Auction lot, Negotiation c, ActorId actor, TerritoryId source, long price, long quantity) {
        long sequence = Math.incrementExact(lot.lastSequence());
        var next = new LinkedHashMap<>(lot.bids());
        var bid = new Bid(tx.ids.next("bid"), actor, source, tx.original.territories().get(source).version(),
                price, quantity, sequence);
        var old = next.put(actor, bid);
        save(lot.update(Status.OPEN, sequence, next, null));
        tx.marketEvent(old == null ? "BidPlaced" : "BidReplaced", c, bid.held(), actor);
    }

    private boolean closed(Auction lot) {
        return lot == null || lot.status() != Status.OPEN || tx.now.isBefore(lot.openedAt())
                || !tx.now.isBefore(lot.closesAt());
    }

    private ResultCode bid(Order o, Rules rules) {
        var lot = auctions.get(o.id());
        if (closed(lot)) return AUCTION_CLOSED;
        var c = tx.cases.get(lot.caseId());
        if (!tx.valid(c, rules)) return LOT_CHANGED;
        if (o.quantity() < 1 || o.quantity() > lot.region().area() || o.price() < 0) return INVALID_INPUT;
        if (o.price() < policy(c).floorPrice()) return BID_BELOW_FLOOR;
        var actor = tx.key.actor();
        if (!eligible(c, actor, o.source())) return NOT_AUTHORIZED;
        long amount = Math.multiplyExact(o.price(), o.quantity());
        var old = lot.bids().get(actor);
        if (!replace(c, lot.id(), actor, old == null ? 0 : old.held(), amount)) return INSUFFICIENT_FUNDS;
        place(lot, c, actor, o.source(), o.price(), o.quantity());
        return COMMITTED;
    }

    private ResultCode withdraw(AuctionId id) {
        var lot = auctions.get(id);
        if (closed(lot)) return AUCTION_CLOSED;
        var old = lot.bids().get(tx.key.actor());
        if (old == null) return INVALID_TRANSITION;
        remove(lot, old);
        return COMMITTED;
    }

    private void remove(Auction lot, Bid bid) {
        var c = tx.cases.get(lot.caseId());
        var next = new LinkedHashMap<>(lot.bids());
        next.remove(bid.actor());
        replace(c, lot.id(), bid.actor(), bid.held(), 0);
        save(lot.update(Status.OPEN, lot.lastSequence(), next, null));
        tx.marketEvent("BidWithdrawn", c, bid.held(), bid.actor());
    }

    void invalidateBidder(TerritoryId source) {
        for (var lot : auctions.values()) {
            if (lot.status() != Status.OPEN) continue;
            for (var bid : lot.bids().values()) {
                if (source.equals(bid.source())) remove(auctions.get(lot.id()), bid);
            }
        }
    }

    private List<Negotiation> participants(Auction lot) {
        return tx.cases.values().stream().filter(c -> lot.id().equals(lots.get(c.id())) && c.state() == AUCTION).toList();
    }

    void cancel(Negotiation c) {
        var lot = lot(c);
        if (lot == null || lot.status() != Status.OPEN) return;
        for (var bid : lot.bids().values()) replace(c, lot.id(), bid.actor(), bid.held(), 0);
        save(lot.update(Status.CANCELLED, lot.lastSequence(), Map.of(), null));
        tx.marketEvent("AuctionCancelled", c, 0, c.respondent());
        for (var other : participants(lot)) {
            if (!other.id().equals(c.id())) tx.save(other.move(AWAITING_REPLY, tx.now, null), "ProtectionEnded");
        }
    }

    void settle(Negotiation c, Rules rules) {
        var lot = lot(c);
        var participants = participants(lot);
        if (participants.stream().anyMatch(p -> !tx.valid(p, rules))) {
            tx.end(c, INVALIDATED, "LotChanged");
            return;
        }
        for (var bid : lot.bids().values()) {
            if (!eligible(c, bid.actor(), bid.source())
                    || tx.original.territories().get(bid.source()).version() != bid.sourceVersion()) {
                remove(auctions.get(lot.id()), bid);
            }
        }
        var current = auctions.get(lot.id());
        var result = AuctionEngine.allocate(current, tx.now);
        for (var row : result.rows()) {
            post(c, lot.id(), row.actor(), row.refund(), -row.held());
            if (row.won() > 0) {
                tx.issue(tx.original.territories().get(lot.target()), row.actor(), "BUILD", row.scope(),
                        c.expiresAt(), c, policy(c).version());
            }
            tx.marketEvent("BidSettled", c, row.paid(), row.actor());
        }
        post(c, lot.id(), lot.owner(), result.ownerIncome(), 0);
        save(current.update(Status.SETTLED, current.lastSequence(), current.bids(), result));
        for (var participant : participants) tx.save(participant.move(SETTLED, tx.now, null), "NegotiationSettled");
        tx.marketEvent("AuctionSettled", c, result.ownerIncome(), lot.owner());
    }
}
