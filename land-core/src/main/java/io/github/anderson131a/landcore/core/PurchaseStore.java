package io.github.anderson131a.landcore.core;

import io.github.anderson131a.landcore.api.*;
import io.github.anderson131a.landcore.core.PurchaseEngine.*;
import java.util.*;
import java.util.function.Function;

/** A transaction serializes the entire space, including currently empty cells.
 * Publish only the returned snapshot; an exception leaves the original intact. */
public interface PurchaseStore {
    record Key(ActorId actor, RequestId request) {}
    record Command(Intent intent, QuoteId quote, long expectedRevision) {}
    record Saved(Command command, Receipt receipt) {}
    record Booking(Key key, TerritoryId territory, long amount) {}
    record World(long revision, Map<ActorId, Long> balances, long treasury,
                 Map<TerritoryId, Territory> territories, List<Grant> grants,
                 Map<Key, Saved> receipts, List<Booking> ledger, List<Event> events,
                 NegotiationEngine.Book negotiations, ExternalClaims.Registry external) {
        public World(long revision, Map<ActorId, Long> balances, long treasury,
                     Map<TerritoryId, Territory> territories, List<Grant> grants,
                     Map<Key, Saved> receipts, List<Booking> ledger, List<Event> events,
                     NegotiationEngine.Book negotiations) {
            this(revision, balances, treasury, territories, grants, receipts, ledger, events,
                    negotiations, ExternalClaims.Registry.empty());
        }
        public World(long revision, Map<ActorId, Long> balances, long treasury,
                     Map<TerritoryId, Territory> territories, List<Grant> grants,
                     Map<Key, Saved> receipts, List<Booking> ledger, List<Event> events) {
            this(revision, balances, treasury, territories, grants, receipts, ledger, events,
                    NegotiationEngine.Book.empty());
        }

        public World {
            Objects.requireNonNull(negotiations);
            Objects.requireNonNull(external);
            balances = Map.copyOf(balances);
            territories = Collections.unmodifiableMap(new LinkedHashMap<>(territories));
            grants = List.copyOf(grants);
            receipts = Map.copyOf(receipts);
            ledger = List.copyOf(ledger);
            events = List.copyOf(events);
        }

        public static World empty() {
            return new World(0, Map.of(), 0, Map.of(), List.of(), Map.of(), List.of(), List.of());
        }
    }
    record Change<T>(World next, T result) {}

    World read(SpaceId space);

    /** Exclusive, per-space cursor. A missing prefix or a restored older world requires a snapshot. */
    default EventPage readEvents(SpaceId space, long afterSequence, int limit) {
        if (afterSequence < 0 || limit < 1) throw new IllegalArgumentException("Invalid event cursor or limit");
        var history = read(space).events();
        var reset = new EventPage(List.of(), afterSequence, false, true);
        if (history.isEmpty()) return afterSequence == 0 ? new EventPage(List.of(), 0, false, false) : reset;
        long base = history.getFirst().sequence() - 1;
        long last = history.getLast().sequence();
        if (base < 0 || afterSequence < base || afterSequence > last || last - base != history.size()) return reset;
        int from = Math.toIntExact(afterSequence - base);
        int end = from + Math.min(limit, history.size() - from);
        long cursor = afterSequence;
        for (int i = from; i < end; i++) {
            var e = history.get(i);
            if (!space.equals(e.spaceId()) || e.sequence() != ++cursor) return reset;
        }
        return new EventPage(history.subList(from, end), cursor, end < history.size(), false);
    }

    <T> T transact(SpaceId space, Function<World, Change<T>> operation);
}
