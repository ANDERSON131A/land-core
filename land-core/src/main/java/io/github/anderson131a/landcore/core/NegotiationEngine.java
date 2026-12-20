package io.github.anderson131a.landcore.core;

import io.github.anderson131a.landcore.api.*;
import io.github.anderson131a.landcore.core.AuctionEngine.*;
import io.github.anderson131a.landcore.core.PurchaseEngine.*;
import io.github.anderson131a.landcore.core.PurchaseStore.*;
import io.github.anderson131a.landcore.domain.Region;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import static io.github.anderson131a.landcore.api.ResultCode.*;
import static io.github.anderson131a.landcore.core.NegotiationEngine.State.*;

/** Negotiations, direct permissions and trusted time processing on the purchase store. */
public final class NegotiationEngine {
    public enum EarlyMode { STRICT, EARLY_VETO }
    public enum Presence { ONLINE, OFFLINE, UNKNOWN }
    public enum State {
        WAITING_ELIGIBILITY, NOTICE, ACCEPTED_PENDING, AWAITING_REPLY, PROTECTED, CARETAKER,
        COUNTERED, AUCTION, SETTLED, ACTIVE, REJECTED, WITHDRAWN, INVALIDATED;

        public boolean terminal() {
            return this == SETTLED || this == ACTIVE || this == REJECTED || this == WITHDRAWN || this == INVALIDATED;
        }
    }

    public record Policy(String version, boolean enabled, long minHoldDays, EarlyMode earlyMode,
                         long noticeDays, long cooldownHours, boolean mutualGrants,
                         boolean allowCaretaker, long caretakerDays) {
        public Policy {
            Ids.requireValid("policy", version);
            Objects.requireNonNull(earlyMode);
            if (minHoldDays < 0 || noticeDays < 0 || cooldownHours < 0 || caretakerDays < 1) {
                throw new IllegalArgumentException("invalid negotiation durations");
            }
            Duration.ofDays(minHoldDays);
            Duration.ofDays(noticeDays);
            Duration.ofHours(cooldownHours);
            Duration.ofDays(caretakerDays);
        }

        public static Policy defaults() {
            return new Policy("baseline-1", true, 5, EarlyMode.STRICT, 2, 24, true, true, 14);
        }
    }

    public record Activity(long sequence, Presence presence, Instant recordedAt, Instant offlineSince,
                           Instant observedThrough) {
        public Activity(long sequence, Presence presence, Instant recordedAt, Instant offlineSince) {
            this(sequence, presence, recordedAt, offlineSince, recordedAt);
        }
        public boolean covers(Instant instant) {
            return presence == Presence.OFFLINE && offlineSince != null && !instant.isBefore(offlineSince)
                    && !instant.isAfter(observedThrough);
        }
    }
    public record Negotiation(CaseId id, TerritoryId source, TerritoryId target, ActorId applicant,
                              ActorId respondent, Region requested, Region offered, Instant expiresAt,
                              long sourceVersion, long targetVersion, Policy policy, Instant eligibleAt,
                              Instant noticeEndsAt, boolean vetoEligible, State state, long version,
                              Instant changedAt, GrantId caretakerGrant) {
        Negotiation move(State next, Instant at, GrantId repair) {
            var deadline = state == WAITING_ELIGIBILITY && next == NOTICE
                    ? at.plus(Duration.ofDays(policy.noticeDays())) : noticeEndsAt;
            return new Negotiation(id, source, target, applicant, respondent, requested, offered, expiresAt,
                    sourceVersion, targetVersion, policy, eligibleAt, deadline, vetoEligible, next,
                    Math.incrementExact(version), at, repair);
        }
    }

    public record Outcome(ResultCode code, RequestId requestId, long revision, Negotiation negotiation,
                          Grant grant, List<Event> events, Offer offer, Auction auction) {
        public Outcome(ResultCode code, RequestId requestId, long revision, Negotiation negotiation,
                       Grant grant, List<Event> events) {
            this(code, requestId, revision, negotiation, grant, events, null, null);
        }
        public Outcome { events = List.copyOf(events); }

        // A historical order receipt needs only the caller's bid. Keep the authoritative
        // book on the live auction, not a full copy in every old request.
        Outcome forReceipt(Operation operation, ActorId actor) {
            if (auction == null || !(operation instanceof Order || operation instanceof WithdrawBid)) return this;
            var own = auction.bids().get(actor);
            if (auction.bids().size() == (own == null ? 0 : 1)) return this;
            var view = new Auction(auction.id(), auction.caseId(), auction.target(), auction.owner(),
                    auction.region(), auction.openedAt(), auction.closesAt(), auction.status(),
                    auction.version(), auction.lastSequence(), own == null ? Map.of() : Map.of(actor, own),
                    auction.receipt());
            return new Outcome(code, requestId, revision, negotiation, grant, events, offer, view);
        }
    }

    /** Typed command fingerprints keep replay independent of the current case or grant state. */
    public sealed interface Operation permits Start, Answer, Issue, Revoke, Observation, Trade {}
    record Start(TerritoryId source, TerritoryId target, boolean allNew, Region requested, Region offered,
                 Instant expiresAt) implements Operation {}
    enum Action { ACCEPT, REJECT, VETO, WITHDRAW, CONFIRM }
    record Answer(CaseId id, long version, Action action) implements Operation {}
    record Issue(TerritoryId territory, ActorId recipient, String action, Region scope,
                 Instant expiresAt) implements Operation {}
    record Revoke(GrantId id) implements Operation {}
    record Observation(long sequence, Presence presence, Instant from, Instant through) implements Operation {}
    public record Entry(Operation operation, Outcome outcome) {}
    public record Book(Map<CaseId, Negotiation> cases, Map<ActorId, Activity> activity, Map<Key, Entry> receipts,
                       MarketBook market) {
        public Book(Map<CaseId, Negotiation> cases, Map<ActorId, Activity> activity, Map<Key, Entry> receipts) {
            this(cases, activity, receipts, MarketBook.empty());
        }
        public Book {
            cases = Collections.unmodifiableMap(new LinkedHashMap<>(cases));
            activity = Map.copyOf(activity);
            receipts = Map.copyOf(receipts);
        }
        static Book empty() { return new Book(Map.of(), Map.of(), Map.of()); }
    }

    private final PurchaseStore store;
    private final Clock clock;
    private final IdSource ids;
    private final Function<SpaceId, Rules> rules;
    private final Policy policy;
    private final MarketPolicy marketPolicy;

    NegotiationEngine(PurchaseStore store, Clock clock, IdSource ids, Function<SpaceId, Rules> rules, Policy policy) {
        this(store, clock, ids, rules, policy, MarketPolicy.defaults());
    }

    NegotiationEngine(PurchaseStore store, Clock clock, IdSource ids, Function<SpaceId, Rules> rules,
                      Policy policy, MarketPolicy marketPolicy) {
        this.store = store;
        this.clock = clock;
        this.ids = ids;
        this.rules = rules;
        this.policy = Objects.requireNonNull(policy);
        this.marketPolicy = Objects.requireNonNull(marketPolicy);
        if (!policy.enabled() && (marketPolicy.auctions() || marketPolicy.bargaining())
                || marketPolicy.bargaining() && policy.noticeDays() > marketPolicy.offerTtlDays()) {
            throw new IllegalArgumentException("incompatible negotiation and market policies");
        }
    }

    public AuctionEngine market() { return new AuctionEngine(this, store); }

    public List<Negotiation> inbox(SpaceId space, ActorId actor) {
        return store.read(space).negotiations().cases().values().stream()
                .filter(c -> c.respondent().equals(actor) && c.noticeEndsAt() != null).toList();
    }
    public List<Negotiation> outbox(SpaceId space, ActorId actor) {
        return store.read(space).negotiations().cases().values().stream()
                .filter(c -> c.applicant().equals(actor)).toList();
    }
    public Optional<Negotiation> find(SpaceId space, CaseId id) {
        return Optional.ofNullable(store.read(space).negotiations().cases().get(id));
    }
    public Optional<Activity> activity(SpaceId space, ActorId actor) {
        return Optional.ofNullable(store.read(space).negotiations().activity().get(actor));
    }

    public Outcome grant(SpaceId space, ActorId actor, RequestId request, TerritoryId territory,
                         ActorId recipient, String action, Region scope, Instant expiresAt) {
        return execute(space, actor, request, new Issue(territory, recipient, action, scope, expiresAt));
    }
    public Outcome revoke(SpaceId space, ActorId actor, RequestId request, GrantId grant) {
        return execute(space, actor, request, new Revoke(grant));
    }
    public Outcome start(SpaceId space, ActorId actor, RequestId request, TerritoryId source, TerritoryId target) {
        return execute(space, actor, request, new Start(source, target, true, Region.empty(), Region.empty(), Instant.MAX));
    }
    public Outcome start(SpaceId space, ActorId actor, RequestId request, TerritoryId source, TerritoryId target,
                         Region requested, Region offered, Instant expiresAt) {
        return execute(space, actor, request, new Start(source, target, false, requested, offered, expiresAt));
    }
    public Outcome accept(SpaceId space, ActorId actor, RequestId request, CaseId id, long version) {
        return execute(space, actor, request, new Answer(id, version, Action.ACCEPT));
    }
    public Outcome reject(SpaceId space, ActorId actor, RequestId request, CaseId id, long version) {
        return execute(space, actor, request, new Answer(id, version, Action.REJECT));
    }
    public Outcome veto(SpaceId space, ActorId actor, RequestId request, CaseId id, long version) {
        return execute(space, actor, request, new Answer(id, version, Action.VETO));
    }
    public Outcome withdraw(SpaceId space, ActorId actor, RequestId request, CaseId id, long version) {
        return execute(space, actor, request, new Answer(id, version, Action.WITHDRAW));
    }
    public Outcome confirmEligibility(SpaceId space, ActorId actor, RequestId request, CaseId id, long version) {
        return execute(space, actor, request, new Answer(id, version, Action.CONFIRM));
    }

    private static Change<Outcome> failure(World world, RequestId request, ResultCode code) {
        return new Change<>(world, new Outcome(code, request, world.revision(), null, null, List.of()));
    }

    Outcome execute(SpaceId space, ActorId actor, RequestId request, Operation operation) {
        if (space == null || actor == null || request == null) {
            return new Outcome(INVALID_INPUT, request, space == null ? 0 : store.read(space).revision(),
                    null, null, List.of());
        }
        var key = new Key(actor, request);
        return store.transact(space, world -> {
            var saved = world.negotiations().receipts().get(key);
            if (saved != null) return saved.operation().equals(operation)
                    ? new Change<>(world, saved.outcome().forReceipt(operation, actor))
                    : failure(world, request, IDEMPOTENCY_CONFLICT);
            if (world.receipts().containsKey(key)) return failure(world, request, IDEMPOTENCY_CONFLICT);
            try {
                var tx = new NegotiationTx(world, space, key, clock.instant(), ids);
                var result = tx.apply(operation, policy, rules.apply(space), marketPolicy);
                if (result != COMMITTED) return failure(world, request, result);
                return tx.commit(operation);
            } catch (DateTimeException | ArithmeticException ex) {
                return failure(world, request, OVERFLOW);
            } catch (IllegalArgumentException ex) {
                return failure(world, request, INVALID_INPUT);
            }
        });
    }

    /** Only the trusted host should expose this capability to its activity feed and timer. */
    public Scheduler scheduler() { return new Scheduler(); }

    public final class Scheduler {
        private Scheduler() {}

        public Outcome recordActivity(SpaceId space, ActorId subject, RequestId request, long sequence, Presence presence) {
            return execute(space, subject, request, new Observation(sequence, presence, null, null));
        }

        /** Attest an uninterrupted offline interval, never infer coverage from clock movement. */
        public Outcome observeThrough(SpaceId space, ActorId subject, RequestId request, long sequence,
                                      Instant from, Instant through) {
            if (from == null || through == null) return new Outcome(INVALID_INPUT, request,
                    space == null ? 0 : store.read(space).revision(), null, null, List.of());
            return execute(space, subject, request, new Observation(sequence, Presence.OFFLINE, from, through));
        }

        /** Drain after same-tick user decisions and activity. No client-provided timestamp. */
        public int processDue(SpaceId space) {
            return store.transact(space, world -> {
                var tx = new NegotiationTx(world, space, null, clock.instant(), ids);
                int count = tx.drain(rules.apply(space));
                return new Change<>(count == 0 ? world : tx.snapshot(Math.incrementExact(world.revision())), count);
            });
        }
    }

    /** Called inside the purchase commit, before publishing a changed territory version. */
    static World invalidateChanged(World world, SpaceId space, TerritoryId changed, Key key, Instant now, IdSource ids) {
        if (world.negotiations().cases().isEmpty()) return world;
        var tx = new NegotiationTx(world, space, key, now, ids);
        tx.invalidateChanged(changed);
        return tx.snapshot(world.revision());
    }
}
