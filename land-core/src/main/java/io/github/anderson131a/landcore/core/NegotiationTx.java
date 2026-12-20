package io.github.anderson131a.landcore.core;

import io.github.anderson131a.landcore.api.*;
import io.github.anderson131a.landcore.core.AuctionEngine.*;
import io.github.anderson131a.landcore.core.NegotiationEngine.*;
import io.github.anderson131a.landcore.core.PurchaseEngine.*;
import io.github.anderson131a.landcore.core.PurchaseStore.*;
import io.github.anderson131a.landcore.domain.Region;
import java.time.*;
import java.util.*;
import static io.github.anderson131a.landcore.api.ResultCode.*;
import static io.github.anderson131a.landcore.core.NegotiationEngine.State.*;

/** Private working copy. Only a successful transaction publishes its events, grants and receipts. */
final class NegotiationTx {
    final World original;
    private final SpaceId space;
    final Key key;
    final Instant now;
    final IdSource ids;
    final Map<CaseId, Negotiation> cases;
    final Map<ActorId, Activity> activity;
    private final MarketTx market;
    private final Map<Key, Entry> receipts;
    private final List<Grant> grants;
    private final List<Event> events;
    Negotiation changed;
    private Grant permission;
    RequestId cause;

    NegotiationTx(World world, SpaceId space, Key key, Instant now, IdSource ids) {
        this.original = world;
        this.space = space;
        this.key = key;
        this.now = now;
        this.ids = ids;
        this.cause = key == null ? null : key.request();
        cases = new LinkedHashMap<>(world.negotiations().cases());
        activity = new HashMap<>(world.negotiations().activity());
        receipts = new HashMap<>(world.negotiations().receipts());
        grants = new ArrayList<>(world.grants());
        events = new ArrayList<>(world.events());
        market = new MarketTx(this);
    }

    World snapshot(long revision) {
        return new World(revision, market.balances, original.treasury(), original.territories(),
                grants, original.receipts(), original.ledger(), events, new Book(cases, activity, receipts, market.book()),
                original.external());
    }

    Change<Outcome> commit(Operation operation) {
        long revision = Math.incrementExact(original.revision());
        var outcome = new Outcome(COMMITTED, key.request(), revision, changed, permission,
                events.subList(original.events().size(), events.size()),
                changed == null ? null : market.offers.get(changed.id()), market.changedLot)
                .forReceipt(operation, key.actor());
        receipts.put(key, new Entry(operation, outcome));
        return new Change<>(snapshot(revision), outcome);
    }

    ResultCode apply(Operation operation, Policy policy, Rules rules, MarketPolicy config) {
        return switch (operation) {
            case Start s -> start(s, policy, rules, config, false);
            case Trade t -> market.trade(t, policy, rules, config);
            case Answer a -> answer(a, policy, rules);
            case Issue i -> direct(i, rules);
            case Revoke r -> revoke(r, rules);
            case Observation o -> observe(o, policy);
        };
    }

    private void emit(String type, String policy, TerritoryId territory, long version, Region region,
                      Negotiation c, GrantId grant) {
        long sequence = events.isEmpty() ? 1 : Math.incrementExact(events.getLast().sequence());
        events.add(new Event(ids.next("event"), space, sequence, territory, version, now, cause, policy,
                type, region, 0, c == null ? null : c.target(), c == null ? null : c.id(), grant,
                key == null ? null : key.actor()));
    }

    void marketEvent(String type, Negotiation c, long amount, ActorId actor) {
        long sequence = events.isEmpty() ? 1 : Math.incrementExact(events.getLast().sequence());
        events.add(new Event(ids.next("event"), space, sequence, c.source(), c.version(), now, cause,
                market.policy(c).version(), type, c.requested(), amount, c.target(), c.id(), null, actor));
    }

    void save(Negotiation c, String type) {
        cases.put(c.id(), c);
        changed = c;
        emit(type, c.policy().version(), c.source(), c.version(), c.requested(), c, null);
    }

    private static boolean permitted(Region region, Rules rules) {
        return region.intersect(rules.reserved()).isEmpty()
                && (rules.bounds().isEmpty() || region.subtract(rules.bounds().get()).isEmpty());
    }

    private ResultCode direct(Issue i, Rules rules) {
        if (i.territory() == null || i.recipient() == null || i.action() == null || i.scope() == null
                || i.scope().isEmpty() || i.expiresAt() == null || !now.isBefore(i.expiresAt())) return INVALID_INPUT;
        var t = original.territories().get(i.territory());
        if (t == null || !key.actor().equals(t.owner()) || key.actor().equals(i.recipient())
                || !PurchaseEngine.GRANTABLE.contains(i.action()) || !i.scope().subtract(t.owned()).isEmpty()
                || !permitted(i.scope(), rules)) return NOT_AUTHORIZED;
        issue(t, i.recipient(), i.action(), i.scope(), i.expiresAt(), null, rules.version());
        return COMMITTED;
    }

    GrantId issue(Territory t, ActorId recipient, String action, Region region, Instant expiry,
                          Negotiation c, String policy) {
        var id = new GrantId(ids.next("grant"));
        if (grants.stream().anyMatch(g -> g.id().equals(id))) throw new IllegalStateException("duplicate grant id");
        permission = new Grant(id, t.id(), t.owner(), recipient, action, region, now, expiry, null);
        grants.add(permission);
        emit("GrantIssued", policy, t.id(), t.version(), region, c, id);
        return id;
    }

    private void cancel(GrantId id, Negotiation c, String policy) {
        for (int index = 0; index < grants.size(); index++) {
            var g = grants.get(index);
            if (!g.id().equals(id) || g.revokedAt() != null) continue;
            permission = new Grant(id, g.territory(), g.issuer(), g.recipient(), g.action(), g.region(),
                    g.startsAt(), g.expiresAt(), now);
            grants.set(index, permission);
            var t = original.territories().get(g.territory());
            emit("GrantRevoked", policy, g.territory(), t == null ? 0 : t.version(), g.region(), c, id);
            return;
        }
    }

    private ResultCode revoke(Revoke r, Rules rules) {
        if (r.id() == null) return INVALID_INPUT;
        for (var g : grants) {
            if (!g.id().equals(r.id())) continue;
            var t = original.territories().get(g.territory());
            if (t == null || !key.actor().equals(g.issuer()) || !key.actor().equals(t.owner())) return NOT_AUTHORIZED;
            if (!g.activeAt(now)) return INVALID_TRANSITION;
            for (var c : cases.values()) {
                if (r.id().equals(c.caretakerGrant())) {
                    end(c, REJECTED, "NegotiationRejected");
                    return COMMITTED;
                }
            }
            cancel(g.id(), null, rules.version());
            return COMMITTED;
        }
        return NOT_AUTHORIZED;
    }

    private boolean canAfford(ActorId actor, Region scope, Rules rules) {
        return original.balances().getOrDefault(actor, 0L) >= Math.multiplyExact(scope.area(), rules.pricePerCell());
    }

    ResultCode start(Start s, Policy policy, Rules rules, MarketPolicy config, boolean verified) {
        if (!policy.enabled()) return FEATURE_DISABLED;
        if (s.source() == null || s.target() == null || s.offered() == null || s.expiresAt() == null) return INVALID_INPUT;
        var source = original.territories().get(s.source());
        var target = original.territories().get(s.target());
        if (source == null || target == null || !source.owner().equals(key.actor())
                || target.owner().equals(key.actor())) return NOT_AUTHORIZED;
        if (!s.offered().isEmpty() && !policy.mutualGrants()) return FEATURE_DISABLED;
        if (!s.offered().subtract(source.owned()).isEmpty() || !permitted(s.offered(), rules)) return NOT_AUTHORIZED;

        Region conflict = Region.empty();
        for (var part : source.conflicts()) {
            if (part.targetId().equals(target.id())) conflict = conflict.union(part.region());
        }
        conflict = verified ? target.owned() : conflict.intersect(target.owned()).intersect(source.target());
        if (conflict.isEmpty()) return CONFLICT_BLOCKED;
        if (!s.allNew() && (s.requested() == null || s.requested().isEmpty()
                || !s.requested().subtract(conflict).isEmpty())) {
            return INVALID_INPUT;
        }
        Region scope = s.allNew() ? conflict : s.requested();
        for (var prior : cases.values()) {
            if (!prior.applicant().equals(source.owner()) || !prior.respondent().equals(target.owner())) continue;
            if ((prior.state() == REJECTED || prior.state() == WITHDRAWN)
                    && now.isBefore(prior.changedAt().plus(Duration.ofHours(prior.policy().cooldownHours())))) {
                return COOLDOWN;
            }
            if (!prior.source().equals(s.source()) || !prior.target().equals(s.target())) continue;
            if (!prior.state().terminal()) return DUPLICATE_CASE;
            // A later strip never reopens a decision about the previous strip.
            if (s.allNew() && prior.state() != INVALIDATED) scope = scope.subtract(prior.requested());
        }
        for (var g : grants) {
            if (g.territory().equals(s.target()) && g.recipient().equals(key.actor())
                    && g.action().equals("BUILD") && g.activeAt(now)) {
                if (!s.allNew() && !scope.intersect(g.region()).isEmpty()) return DUPLICATE_CASE;
                scope = scope.subtract(g.region());
            }
        }
        if (scope.isEmpty()) return DUPLICATE_CASE;
        if (market.overlaps(s.target(), scope, config)) return LOT_CHANGED;
        if (!permitted(scope, rules)) return NOT_AUTHORIZED;
        if (!canAfford(key.actor(), scope, rules)) return INSUFFICIENT_FUNDS;
        var eligible = source.heldSince().plus(Duration.ofDays(policy.minHoldDays()));
        boolean early = now.isBefore(eligible);
        boolean waiting = early && policy.earlyMode() == EarlyMode.STRICT;
        var deadline = (waiting ? eligible : now).plus(Duration.ofDays(policy.noticeDays()));
        if (!deadline.isBefore(s.expiresAt())) return INVALID_INPUT;
        var id = new CaseId(ids.next("case"));
        if (cases.containsKey(id)) return CONCURRENT_WRITE;
        var c = new Negotiation(id, source.id(), target.id(), source.owner(), target.owner(), scope, s.offered(),
                s.expiresAt(), source.version(), target.version(), policy, eligible, waiting ? null : deadline,
                early && !waiting && target.createdAt().isBefore(source.createdAt()),
                waiting ? WAITING_ELIGIBILITY : NOTICE, 1, now, null);
        market.policies.put(id, config);
        if (waiting) save(c, "EligibilityPending");
        else open(c);
        return COMMITTED;
    }

    private void open(Negotiation c) {
        boolean notified = cases.values().stream().anyMatch(other -> other.applicant().equals(c.applicant())
                && other.respondent().equals(c.respondent()) && other.noticeEndsAt() != null
                && !other.state().terminal());
        save(c, "NegotiationOpened");
        if (!notified) emit("InboxNotified", c.policy().version(), c.source(), c.version(), c.requested(), c, null);
    }

    boolean valid(Negotiation c, Rules rules) {
        var source = original.territories().get(c.source());
        var target = original.territories().get(c.target());
        return source != null && target != null && source.version() == c.sourceVersion()
                && target.version() == c.targetVersion() && source.owner().equals(c.applicant())
                && target.owner().equals(c.respondent()) && now.isBefore(c.expiresAt())
                && c.requested().subtract(target.owned()).isEmpty() && c.offered().subtract(source.owned()).isEmpty()
                && permitted(c.requested(), rules) && permitted(c.offered(), rules);
    }

    private ResultCode answer(Answer answer, Policy policy, Rules rules) {
        var c = cases.get(answer.id());
        if (c == null) return INVALID_INPUT;
        boolean applicant = answer.action() == Action.CONFIRM || answer.action() == Action.WITHDRAW;
        if (!key.actor().equals(applicant ? c.applicant() : c.respondent())) return NOT_AUTHORIZED;
        if (c.version() != answer.version()) return STALE_REVISION;
        if (c.state().terminal()) return INVALID_TRANSITION;
        if (answer.action() == Action.ACCEPT && market.offers.containsKey(c.id())) return OFFER_STALE;
        // Once a lot is shared, a participant may only withdraw their own bid.
        if (c.state() == AUCTION) return INVALID_TRANSITION;
        if (!valid(c, rules)) {
            end(c, INVALIDATED, "NegotiationInvalidated");
            return COMMITTED;
        }
        if (answer.action() == Action.WITHDRAW) {
            end(c, WITHDRAWN, "NegotiationWithdrawn");
            return COMMITTED;
        }
        if (answer.action() == Action.CONFIRM) {
            if (!policy.enabled()) return FEATURE_DISABLED;
            if (c.state() != WAITING_ELIGIBILITY) return INVALID_TRANSITION;
            if (now.isBefore(c.eligibleAt())) return HOLD_TOO_SHORT;
            if (!canAfford(c.applicant(), c.requested(), rules)) return INSUFFICIENT_FUNDS;
            var opened = c.move(NOTICE, now, null);
            if (!opened.noticeEndsAt().isBefore(c.expiresAt())) return INVALID_TRANSITION;
            open(opened);
            return COMMITTED;
        }
        if (c.state() == WAITING_ELIGIBILITY) return INVALID_TRANSITION;
        if (answer.action() == Action.VETO && !c.vetoEligible()) return NOT_AUTHORIZED;
        if (answer.action() == Action.REJECT || answer.action() == Action.VETO) {
            end(c, REJECTED, answer.action() == Action.VETO ? "NegotiationVetoed" : "NegotiationRejected");
        } else {
            if (c.state() == ACCEPTED_PENDING) return INVALID_TRANSITION;
            if (now.isBefore(c.noticeEndsAt())) save(c.move(ACCEPTED_PENDING, now, null), "NegotiationAccepted");
            else activate(c);
        }
        return COMMITTED;
    }

    void end(Negotiation c, State state, String type) {
        if (c.state() == AUCTION) market.cancel(c);
        if (state != ACTIVE) market.release(c);
        if (c.caretakerGrant() != null) cancel(c.caretakerGrant(), c, c.policy().version());
        save(c.move(state, now, null), type);
    }

    void activate(Negotiation c) {
        market.payOffer(c);
        end(c, ACTIVE, "NegotiationActivated");
        issue(original.territories().get(c.target()), c.applicant(), "BUILD", c.requested(), c.expiresAt(),
                changed, c.policy().version());
        if (!c.offered().isEmpty()) {
            issue(original.territories().get(c.source()), c.respondent(), "BUILD", c.offered(), c.expiresAt(),
                    changed, c.policy().version());
        }
    }

    void invalidateChanged(TerritoryId territory) {
        for (var c : cases.values()) {
            if (!c.state().terminal() && (c.source().equals(territory) || c.target().equals(territory))) {
                end(c, INVALIDATED, "NegotiationInvalidated");
            }
        }
        market.invalidateBidder(territory);
    }

    private ResultCode observe(Observation o, Policy policy) {
        if (o.sequence() < 0 || o.presence() == null) return INVALID_INPUT;
        var prior = activity.get(key.actor());
        if (prior != null && o.sequence() <= prior.sequence()) return STALE_REVISION;
        Instant from = o.from() == null ? now : o.from();
        Instant through = o.through() == null ? now : o.through();
        if (from.isAfter(through) || through.isAfter(now)) return INVALID_INPUT;
        if (prior != null && from.isBefore(prior.observedThrough())) return STALE_REVISION;
        boolean gap = prior != null && Math.incrementExact(prior.sequence()) != o.sequence();
        boolean continuous = prior != null && prior.observedThrough().equals(from) && !gap
                && prior.presence() == Presence.OFFLINE && o.presence() == Presence.OFFLINE;
        Instant since = o.presence() != Presence.OFFLINE ? null : continuous ? prior.offlineSince() : gap ? through : from;
        activity.put(key.actor(), new Activity(o.sequence(), o.presence(), now, since, through));
        emit("ActivityRecorded", policy.version(), null, o.sequence(), Region.empty(), null, null);
        if (!continuous) {
            for (var c : cases.values()) {
                if (c.respondent().equals(key.actor()) && (c.state() == CARETAKER || c.state() == PROTECTED
                        || c.state() == AUCTION)) {
                    end(c, AWAITING_REPLY, "ProtectionEnded");
                }
            }
        }
        return COMMITTED;
    }

    private record Job(Instant due, Negotiation negotiation, State next) {}

    private Job next(Negotiation c, Rules rules) {
        if (c.state().terminal()) return null;
        if (!valid(c, rules)) return new Job(now.isBefore(c.expiresAt()) ? now : c.expiresAt(), c, INVALIDATED);
        var evidence = activity.get(c.respondent());
        boolean offline = evidence != null && evidence.offlineSince() != null;
        if (c.state() == CARETAKER && (!offline || !evidence.covers(now))) {
            return new Job(now, c, PROTECTED);
        }
        if (c.state() == AUCTION) {
            var lot = market.lot(c);
            return lot.caseId().equals(c.id()) && !now.isBefore(lot.closesAt()) && offline && evidence.covers(now)
                    ? new Job(lot.closesAt(), c, SETTLED) : null;
        }
        var offer = market.offers.get(c.id());
        if (offer != null && c.state() != ACCEPTED_PENDING && !now.isBefore(offer.expiresAt())) {
            return new Job(offer.expiresAt(), c, offline && c.state() != COUNTERED ? PROTECTED : INVALIDATED);
        }
        if (c.noticeEndsAt() == null || now.isBefore(c.noticeEndsAt())) return null;
        if (c.state() == ACCEPTED_PENDING) return new Job(c.noticeEndsAt(), c, ACTIVE);
        if (c.state() == NOTICE) return new Job(c.noticeEndsAt(), c, offline ? PROTECTED : AWAITING_REPLY);
        if (c.state() == AWAITING_REPLY && offline && !market.cancelled(c)) return new Job(evidence.recordedAt(), c, PROTECTED);
        if (c.state() == PROTECTED && market.policy(c).auctions()) {
            return offline && evidence.covers(now) && !now.isBefore(c.eligibleAt())
                    ? new Job(c.noticeEndsAt(), c, AUCTION) : null;
        }
        if (c.state() == PROTECTED && offline && evidence.covers(now) && c.policy().allowCaretaker()) {
            var age = Duration.between(evidence.offlineSince(), evidence.observedThrough());
            var threshold = Duration.ofDays(c.policy().caretakerDays());
            if (age.compareTo(threshold) >= 0) {
                var due = evidence.offlineSince().plus(threshold);
                return new Job(due.isBefore(c.noticeEndsAt()) ? c.noticeEndsAt() : due, c, CARETAKER);
            }
        }
        return null;
    }

    /** One job per nonterminal case/version. Advancing the case consumes the job atomically. */
    int drain(Rules rules) {
        var queue = new PriorityQueue<>(Comparator.comparing(Job::due)
                .thenComparing(j -> j.negotiation().id().value()).thenComparingLong(j -> j.negotiation().version()));
        for (var c : cases.values()) {
            var job = next(c, rules);
            if (job != null) queue.add(job);
        }
        int count = 0;
        while (!queue.isEmpty()) {
            var job = queue.remove();
            var c = job.negotiation();
            if (cases.get(c.id()).version() != c.version()) continue;
            cause = new RequestId(ids.next("due"));
            switch (job.next()) {
                case INVALIDATED -> end(c, INVALIDATED, "NegotiationInvalidated");
                case ACTIVE -> activate(c);
                case PROTECTED -> {
                    var offer = market.offers.get(c.id());
                    if (!market.policy(c).auctions() || offer != null && !now.isBefore(offer.expiresAt())) {
                        market.release(c);
                    }
                    if (c.state() == CARETAKER) end(c, PROTECTED, "CaretakerSuspended");
                    else save(c.move(PROTECTED, now, null), "ProtectionStarted");
                }
                case AUCTION -> market.open(c);
                case SETTLED -> market.settle(c, rules);
                case AWAITING_REPLY -> save(c.move(AWAITING_REPLY, now, null), "NoticeEnded");
                case CARETAKER -> {
                    var repair = issue(original.territories().get(c.target()), c.applicant(), "REPAIR",
                            c.requested(), c.expiresAt(), c, c.policy().version());
                    save(c.move(CARETAKER, now, repair), "CaretakerStarted");
                }
                default -> throw new IllegalStateException("unexpected due transition");
            }
            count = Math.incrementExact(count);
            var followUp = next(changed, rules);
            if (followUp != null) queue.add(followUp);
        }
        return count;
    }
}
