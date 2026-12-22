package io.github.anderson131a.landcore.core;

import io.github.anderson131a.landcore.api.*;
import io.github.anderson131a.landcore.core.PurchaseStore.*;
import io.github.anderson131a.landcore.domain.Region;
import io.github.anderson131a.landcore.domain.WorldIndex;
import java.lang.ref.WeakReference;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import static io.github.anderson131a.landcore.api.ResultCode.*;

/** Trusted application entry point. Space and actor come from the host, not the quote. */
public final class PurchaseEngine {
    /** Empty bounds means no additional world border. */
    public record Rules(String version, long minRadius, long maxRadius, long pricePerCell,
                        boolean partialExpansion, boolean requireFullPurchasingPower,
                        long ttlSeconds, Optional<Region> bounds, Region reserved) {
        public Rules {
            Ids.requireValid("policy version", version);
            Objects.requireNonNull(bounds);
            Objects.requireNonNull(reserved);
            if (minRadius < 1 || maxRadius < minRadius || pricePerCell < 0 || ttlSeconds < 1) {
                throw new IllegalArgumentException("invalid purchase policy");
            }
            long side = Math.addExact(Math.multiplyExact(maxRadius, 2), 1);
            Math.multiplyExact(side, side);
        }

        public static Rules defaults() {
            return new Rules("baseline-1", 1, 128, 2, true, true, 120, Optional.empty(), Region.empty());
        }
    }

    /** Null territoryId denotes creation; expansion always uses the authoritative center. */
    public record Intent(TerritoryId territoryId, long x, long z, long radius) {
        public static Intent create(long x, long z, long radius) {
            return new Intent(null, x, z, radius);
        }

        public static Intent expand(TerritoryId id, long radius) {
            return new Intent(Objects.requireNonNull(id), 0, 0, radius);
        }
    }

    public record Conflict(TerritoryId targetId, Region region) {}

    public record Territory(TerritoryId id, ActorId owner, long x, long z, long radius,
                            Instant heldSince, long version, Region owned, List<Conflict> conflicts, Instant createdAt) {
        public Territory(TerritoryId id, ActorId owner, long x, long z, long radius, Instant heldSince,
                         long version, Region owned, List<Conflict> conflicts) {
            this(id, owner, x, z, radius, heldSince, version, owned, conflicts, heldSince);
        }

        public Territory {
            Objects.requireNonNull(id);
            Objects.requireNonNull(owner);
            Objects.requireNonNull(heldSince);
            conflicts = List.copyOf(conflicts);
            if (createdAt.isAfter(heldSince) || radius < 1 || version < 1 || owned.isEmpty()
                    || !owned.subtract(Region.square(x, z, radius)).isEmpty()) {
                throw new IllegalArgumentException("invalid territory");
            }
        }

        public static Territory full(TerritoryId id, ActorId owner, long x, long z, long radius, Instant since) {
            return new Territory(id, owner, x, z, radius, since, 1, Region.square(x, z, radius), List.of());
        }

        public Region target() {
            return Region.square(x, z, radius);
        }

        public Region frozen() {
            Region result = Region.empty();
            for (var conflict : conflicts) result = result.union(conflict.region());
            return result;
        }
    }

    /** Only direct grants from an owning territory participate in permission checks. */
    public record Grant(GrantId id, TerritoryId territory, ActorId issuer, ActorId recipient,
                        String action, Region region, Instant startsAt, Instant expiresAt, Instant revokedAt) {
        public Grant(GrantId id, TerritoryId territory, ActorId issuer, ActorId recipient,
                     String action, Region region, Instant expiresAt) {
            this(id, territory, issuer, recipient, action, region, Instant.MIN, expiresAt, null);
        }

        public Grant {
            if (!startsAt.isBefore(expiresAt)) throw new IllegalArgumentException("invalid grant interval");
        }

        public boolean activeAt(Instant now) {
            return !now.isBefore(startsAt) && now.isBefore(expiresAt) && (revokedAt == null || now.isBefore(revokedAt));
        }
    }
    public enum Decision { ALLOW, DENY, UNCLAIMED }
    public record Quote(QuoteId quoteId, long revision, Instant expiresAt, String policyVersion,
                        Region target, Region delta, Region free, Region ownOverlap, List<Conflict> conflicts,
                        long purchasingPower, long purchaseCost) {
        public Quote {
            conflicts = List.copyOf(conflicts);
        }
        public long newCells() { return delta.area(); }
        public long purchasable() { return free.area(); }
        public long reserved() { return 0; }
    }
    public record Preview(ResultCode code, Quote quote) {}
    public record Event(String eventId, SpaceId spaceId, long sequence, TerritoryId aggregateId,
                        long aggregateVersion, Instant occurredAt, RequestId causationId,
                        String policyVersion, String type, Region region, long amount, TerritoryId targetId,
                        CaseId caseId, GrantId grantId, ActorId actorId) {
        public Event(String eventId, SpaceId spaceId, long sequence, TerritoryId aggregateId,
                     long aggregateVersion, Instant occurredAt, RequestId causationId,
                     String policyVersion, String type, Region region, long amount, TerritoryId targetId) {
            this(eventId, spaceId, sequence, aggregateId, aggregateVersion, occurredAt, causationId,
                    policyVersion, type, region, amount, targetId, null, null, null);
        }
        public int schemaVersion() { return 1; }
        public RequestId correlationId() { return causationId; }
    }
    public record Receipt(ResultCode code, RequestId requestId, long revision, Territory territory,
                          List<Event> events) {
        public Receipt {
            events = List.copyOf(events);
        }
    }

    /** Explicit opt-in for revalidating a completely free creation after an unrelated commit. */
    public enum RevisionMode { STRICT, RECHECK_FREE_CREATION }
    private record Issued(SpaceId space, ActorId actor, Intent intent, Rules rules, Quote quote, long available) {}
    private final RevisionMode revisionMode;
    private final PurchaseStore store;
    private final Clock clock;
    private final IdSource ids;
    private final Function<SpaceId, Rules> policies;
    // Transient capabilities only. Cache loss requires preview again, never a second debit.
    private final Map<QuoteId, Issued> quotes = Collections.synchronizedMap(new LinkedHashMap<>() {
        @Override protected boolean removeEldestEntry(Map.Entry<QuoteId, Issued> eldest) {
            return size() > 4096;
        }
    });

    public PurchaseEngine(PurchaseStore store, Clock clock, IdSource ids, Rules rules) {
        this(store, clock, ids, rules, RevisionMode.STRICT);
    }

    public PurchaseEngine(PurchaseStore store, Clock clock, IdSource ids, Rules rules, RevisionMode mode) {
        this(store, clock, ids, ignored -> rules, mode);
        Objects.requireNonNull(rules);
    }

    public PurchaseEngine(PurchaseStore store, Clock clock, IdSource ids, Function<SpaceId, Rules> policies) {
        this(store, clock, ids, policies, RevisionMode.STRICT);
    }

    public PurchaseEngine(PurchaseStore store, Clock clock, IdSource ids, Function<SpaceId, Rules> policies,
                          RevisionMode mode) {
        this.revisionMode = Objects.requireNonNull(mode);
        this.store = Objects.requireNonNull(store);
        this.clock = Objects.requireNonNull(clock);
        this.ids = Objects.requireNonNull(ids);
        this.policies = Objects.requireNonNull(policies);
    }

    /** Build a command handler sharing the same authority, world snapshots and sequence. */
    public NegotiationEngine negotiations(NegotiationEngine.Policy policy) {
        return new NegotiationEngine(store, clock, ids, policies, policy);
    }

    public NegotiationEngine negotiations(NegotiationEngine.Policy policy, AuctionEngine.MarketPolicy market) {
        return new NegotiationEngine(store, clock, ids, policies, policy, market);
    }

    /** Bootstrap a fresh world, never replace live rights or receipts. */
    public void seed(SpaceId space, long revision, Map<ActorId, Long> balances, List<Territory> territories) {
        seed(space, revision, balances, territories, List.of());
    }

    public void seed(SpaceId space, long revision, Map<ActorId, Long> balances,
                     List<Territory> territories, List<Grant> grants) {
        if (revision < 0 || balances.values().stream().anyMatch(value -> value < 0)) {
            throw new IllegalArgumentException("negative revision or balance");
        }
        var byId = new LinkedHashMap<TerritoryId, Territory>();
        var bootstrap = new WorldIndex<TerritoryId>();
        for (var t : territories) {
            if (!bootstrap.query(space.value(), t.owned()).isEmpty()
                    || byId.put(t.id(), t) != null) throw new IllegalArgumentException("duplicate ownership");
            bootstrap.put(space.value(), t.id(), t.owned());
        }
        var grantIds = new HashSet<GrantId>();
        for (var grant : grants) {
            var owner = byId.get(grant.territory());
            if (owner == null || !owner.owner().equals(grant.issuer()) || !grantIds.add(grant.id())
                    || grant.id() == null || grant.recipient() == null || grant.expiresAt() == null
                    || !GRANTABLE.contains(grant.action()) || grant.region().isEmpty()
                    || !grant.region().subtract(owner.owned()).isEmpty()) {
                throw new IllegalArgumentException("invalid grant");
            }
        }
        store.transact(space, old -> {
            if (!old.equals(World.empty())) throw new IllegalStateException("world already initialized");
            return new Change<>(new World(revision, balances, 0, byId, grants, Map.of(), List.of(), List.of()), null);
        });
    }

    public ExternalClaims externalClaims() { return new ExternalClaims(store, clock, ids, policies); }

    public Preview preview(SpaceId space, ActorId actor, Intent intent) {
        if (space == null || actor == null || intent == null) return new Preview(INVALID_INPUT, null);
        var rules = policies.apply(space);
        try {
            var world = store.read(space);
            var result = calculate(space, world, actor, intent, rules, new QuoteId(ids.next("quote")),
                    clock.instant().plusSeconds(rules.ttlSeconds()));
            if (result.quote() != null) {
                quotes.put(result.quote().quoteId(), new Issued(space, actor, intent, rules, result.quote(),
                        world.balances().getOrDefault(actor, 0L)));
            }
            return result;
        } catch (ArithmeticException | DateTimeException overflow) {
            return new Preview(OVERFLOW, null);
        } catch (IllegalArgumentException invalidRegion) {
            return new Preview(INVALID_INPUT, null);
        }
    }

    private Preview calculate(SpaceId space, World world, ActorId actor, Intent intent, Rules rules, QuoteId id, Instant expiry) {
        long radius = intent.radius();
        if (radius < rules.minRadius() || radius > rules.maxRadius()) return new Preview(OUT_OF_BOUNDS, null);
        long x = intent.x(), z = intent.z();
        Region previous = Region.empty();
        if (intent.territoryId() != null) {
            var source = world.territories().get(intent.territoryId());
            if (source == null || !source.owner().equals(actor)) return new Preview(NOT_AUTHORIZED, null);
            if (x != 0 || z != 0 || radius <= source.radius()) return new Preview(INVALID_INPUT, null);
            x = source.x();
            z = source.z();
            previous = source.target();
        }
        var target = Region.square(x, z, radius);
        var delta = target.subtract(previous);
        if (rules.bounds().isPresent() && !target.subtract(rules.bounds().get()).isEmpty()) {
            return new Preview(OUT_OF_BOUNDS, null);
        }
        if (!delta.intersect(rules.reserved()).isEmpty()) return new Preview(CONFLICT_BLOCKED, null);
        var conflicts = new ArrayList<Conflict>();
        Region free = delta;
        Region ownOverlap = Region.empty();
        var spatial = index(space, world);
        if (!world.external().claims().isEmpty() && !spatial.external().query(space.value(), delta).isEmpty())
            return new Preview(CONFLICT_BLOCKED, null);
        var candidates = spatial.index().query(space.value(), delta);
        for (var candidate : candidates.stream().sorted(Comparator.comparing(TerritoryId::value)).toList()) {
            var t = world.territories().get(candidate);
            var overlap = delta.intersect(t.owned());
            if (overlap.isEmpty()) continue;
            if (actor.equals(t.owner())) {
                // D13: cells already owned through another own territory are free
                // and excluded from the purchasing-power threshold as well.
                ownOverlap = ownOverlap.union(overlap);
            } else {
                conflicts.add(new Conflict(t.id(), overlap));
                free = free.subtract(overlap);
            }
        }
        if (!ownOverlap.isEmpty()) free = free.subtract(ownOverlap);
        if (free.isEmpty()) return new Preview(NO_FREE_CELLS, null);
        if (!rules.partialExpansion() && !conflicts.isEmpty()) return new Preview(CONFLICT_BLOCKED, null);
        long cost = Math.multiplyExact(free.area(), rules.pricePerCell());
        long power = rules.requireFullPurchasingPower()
                ? Math.multiplyExact(delta.subtract(ownOverlap).area(), rules.pricePerCell()) : cost;
        return new Preview(conflicts.isEmpty() ? AVAILABLE : PARTIAL_AVAILABLE,
                new Quote(id, world.revision(), expiry, rules.version(), target, delta, free, ownOverlap,
                        conflicts, power, cost));
    }

    public Receipt confirm(SpaceId space, ActorId actor, RequestId request, Intent intent,
                           QuoteId quoteId, long expectedRevision) {
        if (space == null || actor == null || request == null || intent == null || quoteId == null) {
            return new Receipt(INVALID_INPUT, request, space == null ? 0 : revision(space), null, List.of());
        }
        var key = new Key(actor, request);
        var command = new Command(intent, quoteId, expectedRevision);
        return store.transact(space, world -> {
            if (world.negotiations().receipts().containsKey(key)) return reject(world, key, IDEMPOTENCY_CONFLICT);
            var saved = world.receipts().get(key);
            if (saved != null) {
                return saved.command().equals(command) ? new Change<>(world, saved.receipt())
                        : reject(world, key, IDEMPOTENCY_CONFLICT);
            }
            try {
                return confirmOnce(space, world, key, command);
            } catch (ArithmeticException overflow) {
                return reject(world, key, OVERFLOW);
            } catch (IllegalArgumentException invalidRegion) {
                return reject(world, key, INVALID_INPUT);
            }
        });
    }

    private Change<Receipt> reject(World world, Key key, ResultCode code) {
        return new Change<>(world, new Receipt(code, key.request(), world.revision(), null, List.of()));
    }

    private Change<Receipt> confirmOnce(SpaceId space, World world, Key key, Command command) {
        var issued = quotes.get(command.quote());
        if (issued == null) return reject(world, key, QUOTE_EXPIRED);
        if (!issued.space().equals(space) || !issued.actor().equals(key.actor())) {
            return reject(world, key, NOT_AUTHORIZED);
        }
        if (!issued.intent().equals(command.intent())) return reject(world, key, INVALID_INPUT);
        var q = issued.quote();
        var now = clock.instant();
        var rules = policies.apply(space);
        if (!now.isBefore(q.expiresAt())) return reject(world, key, QUOTE_EXPIRED);
        if (!rules.equals(issued.rules())) return reject(world, key, POLICY_CHANGED);
        if (command.expectedRevision() != q.revision()) return reject(world, key, STALE_REVISION);
        long balance = world.balances().getOrDefault(key.actor(), 0L);
        if (world.revision() != q.revision()) {
            if (revisionMode != RevisionMode.RECHECK_FREE_CREATION || world.revision() < q.revision()
                    || command.intent().territoryId() != null || !q.conflicts().isEmpty()
                    || issued.available() != balance) return reject(world, key, STALE_REVISION);
            // Compare every quoted field except the world revision, under the same write lock.
            q = new Quote(q.quoteId(), world.revision(), q.expiresAt(), q.policyVersion(), q.target(),
                    q.delta(), q.free(), q.ownOverlap(), q.conflicts(), q.purchasingPower(), q.purchaseCost());
        }
        var fresh = calculate(space, world, key.actor(), command.intent(), rules, q.quoteId(), q.expiresAt());
        if (!q.equals(fresh.quote())) {
            return reject(world, key, STALE_REVISION);
        }
        if (balance < q.purchasingPower()) return reject(world, key, INSUFFICIENT_FUNDS);

        var intent = command.intent();
        boolean create = intent.territoryId() == null;
        Territory next;
        if (create) {
            var id = new TerritoryId(ids.next("territory"));
            if (world.territories().containsKey(id)) return reject(world, key, CONCURRENT_WRITE);
            next = new Territory(id, key.actor(), intent.x(), intent.z(), intent.radius(), now, 1,
                    q.free(), q.conflicts());
        } else {
            var old = world.territories().get(intent.territoryId());
            var conflicts = new ArrayList<>(old.conflicts());
            conflicts.addAll(q.conflicts());
            next = new Territory(old.id(), old.owner(), old.x(), old.z(), intent.radius(), old.heldSince(),
                    Math.incrementExact(old.version()), old.owned().union(q.free()), conflicts, old.createdAt());
        }
        var territories = new LinkedHashMap<>(world.territories());
        var absorption = absorb(space, world, next, now, territories);
        territories = absorption.territories();
        final Territory settled = absorption.territory();
        territories.put(settled.id(), settled);

        long revision = Math.incrementExact(world.revision());
        var balances = new HashMap<>(world.balances());
        balances.put(key.actor(), Math.subtractExact(balance, q.purchaseCost()));
        long treasury = Math.addExact(world.treasury(), q.purchaseCost());
        var ledger = new ArrayList<>(world.ledger());
        ledger.add(new Booking(key, settled.id(), q.purchaseCost()));

        var events = new ArrayList<>(world.events());
        // Allocate sequence numbers inside the snapshot so an aborted write consumes none.
        class Outbox {
            void add(String type, Region region, long amount, TerritoryId target) {
                long sequence = events.isEmpty() ? 1 : Math.incrementExact(events.getLast().sequence());
                events.add(new Event(ids.next("event"), space, sequence, settled.id(), settled.version(), now,
                        key.request(), rules.version(), type, region, amount, target));
            }
        }
        var outbox = new Outbox();
        outbox.add(create ? "TerritoryCreated" : "TerritoryExpanded", q.free(), 0, null);
        outbox.add("PurchaseBooked", q.free(), q.purchaseCost(), null);
        for (var c : q.conflicts()) outbox.add("ConflictDetected", c.region(), 0, c.targetId());
        for (var id : absorption.absorbed()) {
            var absorbed = world.territories().get(id);
            outbox.add("TerritoryMerged", absorbed.target(), 0, id);
        }
        var updated = new World(revision, balances, treasury, territories, world.grants(),
                world.receipts(), ledger, events, world.negotiations(), world.external());
        updated = NegotiationEngine.invalidateChanged(updated, space, settled.id(), key, now, ids);
        var receipt = new Receipt(COMMITTED, key.request(), revision, settled,
                updated.events().subList(world.events().size(), updated.events().size()));
        var receipts = new HashMap<>(world.receipts());
        receipts.put(key, new Saved(command, receipt));
        return new Change<>(new World(revision, updated.balances(), treasury, territories, updated.grants(),
                receipts, ledger, updated.events(), updated.negotiations(), updated.external()), receipt);
    }

    /** D13 absorption result: the surviving territory, the ids it absorbed, and the updated map. */
    private record Absorption(Territory territory, List<TerritoryId> absorbed,
                              LinkedHashMap<TerritoryId, Territory> territories) {}

    /**
     * Absorbs same-owner territories whose target square lies fully inside {@code next}
     * (containment includes concentric and identical squares). Per the D05 tentative rule,
     * a merge is skipped while the absorbed territory still has a non-terminal case or an
     * active third-party grant; the purchase itself stays valid and both territories coexist.
     * Merging keeps the earliest heldSince/createdAt: it is not an ownership change.
     */
    private Absorption absorb(SpaceId space, World world, Territory next, Instant now,
                              LinkedHashMap<TerritoryId, Territory> territories) {
        var absorbed = new ArrayList<TerritoryId>();
        var candidates = index(space, world).index().query(space.value(), next.target());
        for (var id : candidates.stream().sorted(Comparator.comparing(TerritoryId::value)).toList()) {
            if (id.equals(next.id())) continue;
            var other = territories.get(id);
            if (other == null || !other.owner().equals(next.owner())) continue;
            if (!other.target().subtract(next.target()).isEmpty()) continue;
            boolean pending = world.negotiations().cases().values().stream().anyMatch(c ->
                    (c.source().equals(other.id()) || c.target().equals(other.id())) && !c.state().terminal());
            boolean granted = world.grants().stream()
                    .anyMatch(g -> g.territory().equals(other.id()) && g.activeAt(now));
            if (pending || granted) continue;
            var conflicts = new ArrayList<>(next.conflicts());
            conflicts.addAll(other.conflicts());
            next = new Territory(next.id(), next.owner(), next.x(), next.z(), next.radius(),
                    other.heldSince().isBefore(next.heldSince()) ? other.heldSince() : next.heldSince(),
                    Math.incrementExact(next.version()),
                    next.owned().union(other.owned()), conflicts,
                    other.createdAt().isBefore(next.createdAt()) ? other.createdAt() : next.createdAt());
            territories.remove(other.id());
            absorbed.add(other.id());
        }
        return new Absorption(next, List.copyOf(absorbed), territories);
    }

    public long revision(SpaceId space) { return store.read(space).revision(); }
    public long treasury(SpaceId space) { return store.read(space).treasury(); }
    public long available(SpaceId space, ActorId actor) { return store.read(space).balances().getOrDefault(actor, 0L); }
    public List<Event> events(SpaceId space) { return store.read(space).events(); }
    public record EventPage(List<Event> events, long nextSequence, boolean hasMore, boolean snapshotRequired) {
        public EventPage { events = List.copyOf(events); }
    }

    /** Trusted host only; filter private events before sending to players. */
    public EventPage readEvents(SpaceId space, long afterSequence, int limit) {
        return store.readEvents(space, afterSequence, limit);
    }
    public List<Territory> territories(SpaceId space) { return List.copyOf(store.read(space).territories().values()); }
    public Optional<Territory> territory(SpaceId space, TerritoryId id) {
        return Optional.ofNullable(store.read(space).territories().get(id));
    }

    static final Set<String> GRANTABLE = Set.of("BUILD", "REPAIR");
    private static final Set<String> ACTIONS = Set.of("BUILD", "REPAIR", "DESTROY", "OPEN_CONTAINER", "MANAGE", "TRANSFER");

    private static List<Grant> active(World world, ActorId actor, Instant now) {
        return world.grants().stream().filter(g -> g.recipient().equals(actor) && g.activeAt(now))
                .filter(g -> {
                    var t = world.territories().get(g.territory());
                    if (t == null || !t.owner().equals(g.issuer())) return false;
                    if ("REPAIR".equals(g.action()) && world.negotiations().cases().values().stream()
                            .anyMatch(c -> g.id().equals(c.caretakerGrant()))) {
                        var evidence = world.negotiations().activity().get(g.issuer());
                        return evidence != null && evidence.covers(now);
                    }
                    return true;
                }).toList();
    }

    public List<Grant> grants(SpaceId space, ActorId actor) {
        return active(store.read(space), actor, clock.instant());
    }

    // Cache indexes for recent immutable snapshots by space. Never cache an
    // authorization result: time or observation evidence may expire without a write.
    // A dormant space must not pin an obsolete snapshot and its entire transaction history.
    private record Indexed(SpaceId space, WeakReference<World> world, WorldIndex<TerritoryId> index,
                           WorldIndex<String> external) {}
    private static final int MAX_INDEXED_SPACES = 8;
    private final LinkedHashMap<SpaceId, Indexed> indexes = new LinkedHashMap<>(16, 0.75f, true);
    private volatile Indexed lastIndex;

    private Indexed index(SpaceId space, World world) {
        var cached = lastIndex;
        if (cached != null && cached.world().refersTo(world) && cached.space().equals(space)) return cached;
        return lookupIndex(space, world);
    }

    // Serialize LRU updates and build once per miss. Only publish fully built indexes.
    private synchronized Indexed lookupIndex(SpaceId space, World world) {
        var cached = indexes.get(space);
        if (cached == null || !cached.world().refersTo(world)) {
            cached = buildIndex(space, world);
            indexes.put(space, cached);
            if (indexes.size() > MAX_INDEXED_SPACES) indexes.pollFirstEntry();
        }
        lastIndex = cached;
        return cached;
    }

    private static Indexed buildIndex(SpaceId space, World world) {
        var index = new WorldIndex<TerritoryId>();
        world.territories().forEach((id, territory) -> index.put(space.value(), id, territory.owned()));
        var external = new WorldIndex<String>();
        world.external().claims().forEach((id, claim) -> external.put(space.value(), id, claim.region()));
        return new Indexed(space, new WeakReference<>(world), index, external);
    }

    public List<Territory> listInBounds(SpaceId space, Region bounds) {
        var world = store.read(space);
        return index(space, world).index().query(space.value(), bounds).stream()
                .sorted(Comparator.comparing(TerritoryId::value)).map(world.territories()::get).toList();
    }

    /** Exact external intersections, ordered by source ID, from one immutable snapshot. */
    public List<ExternalClaims.Claim> externalInBounds(SpaceId space, Region bounds) {
        var world = store.read(space);
        return index(space, world).external().query(space.value(), bounds).stream()
                .sorted().map(world.external().claims()::get).toList();
    }

    public Decision can(SpaceId space, ActorId actor, String action, long x, long z) {
        if (space == null) return Decision.DENY;
        var world = store.read(space);
        return decide(space, world, policies.apply(space), active(world, actor, clock.instant()), actor, action, x, z);
    }

    public PermissionBatch<Decision> canBatch(SpaceId space, ActorId actor, String action,
                                               List<PermissionBatch.Point> points, long minimumRevision) {
        var world = store.read(space);
        if (world.revision() < minimumRevision) {
            return new PermissionBatch<>(world.revision(), true, Collections.nCopies(points.size(), Decision.DENY));
        }
        var rules = policies.apply(space);
        var grants = active(world, actor, clock.instant());
        return new PermissionBatch<>(world.revision(), false, points.stream().map(p ->
                decide(space, world, rules, grants, actor, action, p.x(), p.z())).toList());
    }

    private Decision decide(SpaceId space, World world, Rules rules, List<Grant> grants, ActorId actor, String action, long x, long z) {
        if (actor == null || action == null || !ACTIONS.contains(action)) return Decision.DENY;
        if (rules.reserved().contains(x, z) || rules.bounds().isPresent() && !rules.bounds().get().contains(x, z)) {
            return Decision.DENY;
        }
        var spatial = index(space, world);
        if (!world.external().claims().isEmpty()) {
            var hits = spatial.external().query(space.value(), x, z);
            if (hits.size() > 1) return Decision.DENY;
            for (var id : hits) return world.external().claims().get(id).allows(actor, action) ? Decision.ALLOW : Decision.DENY;
        }
        for (var id : spatial.index().query(space.value(), x, z)) {
            var t = world.territories().get(id);
            if (actor.equals(t.owner())) return Decision.ALLOW;
            if (GRANTABLE.contains(action) && grants.stream().anyMatch(g ->
                    g.territory().equals(t.id()) && g.action().equals(action) && g.region().contains(x, z))) {
                return Decision.ALLOW;
            }
            return Decision.DENY;
        }
        return Decision.UNCLAIMED;
    }
}
