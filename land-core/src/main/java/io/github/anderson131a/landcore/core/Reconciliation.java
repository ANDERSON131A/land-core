package io.github.anderson131a.landcore.core;

import io.github.anderson131a.landcore.api.ActorId;
import io.github.anderson131a.landcore.core.PurchaseStore.World;
import java.util.*;

/** Read-only audit against an independently retained opening balance per actor. */
public final class Reconciliation {
    private Reconciliation() {}

    public record Difference(ActorId actor, long expectedAvailable, long available,
                             long expectedHeld, long held) {}
    public record Report(long revision, long opening, long available, long held,
                         long booked, long treasury, List<Difference> discrepancies) {
        public Report { discrepancies = List.copyOf(discrepancies); }
        public boolean balanced() {
            return discrepancies.isEmpty() && treasury == booked
                    && opening == Math.addExact(treasury, Math.addExact(available, held));
        }
    }

    private static long total(Map<ActorId, Long> values) {
        return values.values().stream().reduce(0L, Math::addExact);
    }

    public static Report audit(World world, Map<ActorId, Long> opening) {
        var expected = new HashMap<>(Map.copyOf(opening));
        if (expected.values().stream().anyMatch(v -> v < 0)) throw new IllegalArgumentException("Negative opening");
        long initial = total(expected);
        long booked = 0;
        for (var purchase : world.ledger()) {
            booked = Math.addExact(booked, purchase.amount());
            expected.merge(purchase.key().actor(), Math.negateExact(purchase.amount()), Math::addExact);
        }
        var book = world.negotiations();
        var ledgerHolds = new HashMap<ActorId, Long>();
        for (var line : book.market().ledger()) {
            expected.merge(line.actor(), line.availableDelta(), Math::addExact);
            ledgerHolds.merge(line.actor(), line.heldDelta(), Math::addExact);
        }
        // Recount outstanding obligations independently of ledger deltas.
        var actualHolds = new HashMap<ActorId, Long>();
        book.market().offers().forEach((id, offer) ->
                actualHolds.merge(book.cases().get(id).applicant(), offer.held(), Math::addExact));
        for (var lot : book.market().auctions().values()) {
            if (lot.status() == AuctionEngine.Status.OPEN)
                for (var bid : lot.bids().values()) actualHolds.merge(bid.actor(), bid.held(), Math::addExact);
        }
        var actors = new TreeSet<>(Comparator.comparing(ActorId::value));
        actors.addAll(expected.keySet());
        actors.addAll(world.balances().keySet());
        actors.addAll(actualHolds.keySet());
        var differences = new ArrayList<Difference>();
        for (var actor : actors) {
            long a = world.balances().getOrDefault(actor, 0L), h = actualHolds.getOrDefault(actor, 0L);
            long ea = expected.getOrDefault(actor, 0L), eh = ledgerHolds.getOrDefault(actor, 0L);
            if (a != ea || h != eh || a < 0 || h < 0) differences.add(new Difference(actor, ea, a, eh, h));
        }
        return new Report(world.revision(), initial, total(world.balances()), total(actualHolds),
                booked, world.treasury(), differences);
    }
}
