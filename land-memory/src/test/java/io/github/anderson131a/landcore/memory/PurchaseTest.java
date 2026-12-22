package io.github.anderson131a.landcore.memory;

import io.github.anderson131a.landcore.api.*;
import io.github.anderson131a.landcore.core.PurchaseEngine;
import io.github.anderson131a.landcore.core.PurchaseStore;
import io.github.anderson131a.landcore.core.PurchaseEngine.*;
import io.github.anderson131a.landcore.domain.Region;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import static io.github.anderson131a.landcore.api.ResultCode.*;
import static io.github.anderson131a.landcore.core.PurchaseEngine.Decision.*;
import static org.junit.jupiter.api.Assertions.*;

class PurchaseTest {
    final MutableClock clock = new MutableClock(Instant.parse("2026-01-08T00:00:00Z"));
    final MemoryStore store = new MemoryStore();
    final PurchaseEngine engine = new PurchaseEngine(store, clock, new SequentialIdSource(), Rules.defaults());
    final SpaceId world = new SpaceId("valley");
    final ActorId me = new ActorId("me"), other = new ActorId("Mika");
    final TerritoryId source = new TerritoryId("T1");
    final Intent expand = Intent.expand(source, 12);
    final RequestId request = new RequestId("test-expand-01");

    @Test void alternatingSpacesRespectSnapshotIdentityEvenAtSameRevision() throws Exception {
        var second = new SpaceId("ridge");
        var before = Territory.full(source, me, -16, 0, 3, Instant.EPOCH);
        engine.seed(world, 0, Map.of(), List.of(before));
        // Both spaces can share one immutable snapshot, but spatial keys include the space.
        var snapshot = store.read(world);
        store.transact(second, ignored -> new PurchaseStore.Change<>(snapshot, null));
        assertEquals(List.of(before), engine.listInBounds(world, before.owned()));
        assertEquals(List.of(before), engine.listInBounds(second, before.owned()));

        var after = Territory.full(source, other, 16, 0, 3, Instant.EPOCH);
        var restored = new PurchaseStore.World(0, Map.of(), 0, Map.of(source, after),
                List.of(), Map.of(), List.of(), List.of());
        store.transact(world, ignored -> new PurchaseStore.Change<>(restored, null));
        try (var pool = Executors.newFixedThreadPool(4)) {
            var tasks = new ArrayList<Future<?>>();
            for (int i = 0; i < 4; i++) {
                tasks.add(pool.submit(() -> {
                    for (int j = 0; j < 100; j++) {
                        assertEquals(List.of(after), engine.listInBounds(world, after.owned()));
                        assertEquals(List.of(before), engine.listInBounds(second, before.owned()));
                        assertTrue(engine.listInBounds(world, before.owned()).isEmpty());
                        assertTrue(engine.listInBounds(second, after.owned()).isEmpty());
                    }
                }));
            }
            for (var task : tasks) task.get();
        }
    }

    @Test void recheckOnlyAllowsUnchangedFreeCreation() {
        var service = new PurchaseEngine(store, clock, new SequentialIdSource(), Rules.defaults(),
                RevisionMode.RECHECK_FREE_CREATION);
        service.seed(world, 0, Map.of(me, 5000L, other, 5000L), List.of());
        var first = Intent.create(0, 0, 5);
        var adjacent = Intent.create(11, 0, 5);
        var overlap = Intent.create(10, 0, 5);
        var far = Intent.create(60, 0, 5);
        var q = service.preview(world, me, first).quote();
        var adjacentQuote = service.preview(world, other, adjacent).quote();
        var collision = service.preview(world, other, overlap).quote();
        var sameWallet = service.preview(world, me, far).quote();
        assertEquals(COMMITTED, service.confirm(world, me, request, first, q.quoteId(), 0).code());
        assertEquals(STALE_REVISION, service.confirm(world, other, new RequestId("collision"),
                overlap, collision.quoteId(), 0).code());
        assertEquals(STALE_REVISION, service.confirm(world, me, new RequestId("wallet"),
                far, sameWallet.quoteId(), 0).code());
        assertEquals(STALE_REVISION, service.confirm(world, other, new RequestId("forged"),
                adjacent, adjacentQuote.quoteId(), 1).code());
        var receipt = service.confirm(world, other, request, adjacent, adjacentQuote.quoteId(), 0);
        assertEquals(COMMITTED, receipt.code());
        assertEquals(2, receipt.revision());
        assertEquals(receipt, service.confirm(world, other, request, adjacent, adjacentQuote.quoteId(), 0));
        assertEquals(484, service.treasury(world));
    }

    @Test void strictDefaultRejectsEvenDistantWorldChange() {
        engine.seed(world, 0, Map.of(me, 5000L, other, 5000L), List.of());
        var first = Intent.create(0, 0, 5);
        var far = Intent.create(60, 0, 5);
        var q = engine.preview(world, me, first).quote();
        var prior = engine.preview(world, other, far).quote();
        assertEquals(COMMITTED, engine.confirm(world, me, request, first, q.quoteId(), 0).code());
        assertEquals(STALE_REVISION, engine.confirm(world, other, request, far, prior.quoteId(), 0).code());
    }

    Quote preview(long balance) {
        engine.seed(world, 17, Map.of(me, balance), List.of(
                Territory.full(source, me, 0, 0, 5, Instant.parse("2026-01-01T00:00:00Z")),
                Territory.full(new TerritoryId("T2"), other, 18, -1, 8, Instant.EPOCH)));
        var result = engine.preview(world, me, expand);
        assertEquals(PARTIAL_AVAILABLE, result.code());
        return result.quote();
    }

    Receipt confirm(Quote q) {
        return engine.confirm(world, me, request, expand, q.quoteId(), 17);
    }

    @Test void expansionContractAndReplay() {
        var q = preview(5000);
        assertEquals(504, q.newCells());
        assertEquals(453, q.purchasable());
        assertEquals(1008, q.purchasingPower());
        assertEquals(906, q.purchaseCost());
        assertEquals(5000, engine.available(world, me));
        assertEquals(17, engine.revision(world));
        assertTrue(engine.events(world).isEmpty());
        assertEquals(NOT_AUTHORIZED, engine.confirm(world, other, request, expand, q.quoteId(), 17).code());
        var result = confirm(q);
        assertEquals(COMMITTED, result.code());
        assertEquals(18, result.revision());
        assertEquals(574, result.territory().owned().area());
        assertEquals(51, result.territory().frozen().area());
        assertEquals(ALLOW, engine.can(world, me, "BUILD", 9, 0));
        assertEquals(DENY, engine.can(world, me, "BUILD", 10, 0));
        assertEquals(ALLOW, engine.can(world, other, "BUILD", 10, 0));
        var points = List.of(new PermissionBatch.Point(9, 0), new PermissionBatch.Point(10, 0));
        assertEquals(List.of(ALLOW, DENY), engine.canBatch(world, me, "BUILD", points, 18).decisions());
        var stale = engine.canBatch(world, me, "BUILD", points, 19);
        assertTrue(stale.stale());
        assertEquals(List.of(DENY, DENY), stale.decisions());
        assertEquals(UNCLAIMED, engine.can(new SpaceId("other"), me, "BUILD", 10, 0));
        assertEquals(336, engine.preview(world, me, Intent.expand(source, 15)).quote().newCells());
        clock.advance(Duration.ofDays(1));
        assertEquals(result, confirm(q));
        assertEquals(IDEMPOTENCY_CONFLICT, engine.confirm(world, me, request,
                Intent.expand(source, 13), q.quoteId(), 17).code());
        assertEquals(4094, engine.available(world, me));
        assertEquals(906, engine.treasury(world));
        assertEquals(List.of("TerritoryExpanded", "PurchaseBooked", "ConflictDetected"),
                engine.events(world).stream().map(Event::type).toList());
        assertEquals(List.of(1L, 2L, 3L), engine.events(world).stream().map(Event::sequence).toList());
    }

    @Test void requiresFullPower() {
        assertEquals(INSUFFICIENT_FUNDS, confirm(preview(950)).code());
        assertEquals(950, engine.available(world, me));
        assertTrue(engine.events(world).isEmpty());
    }

    @Test void expiryBoundary() {
        var q = preview(5000);
        clock.advance(Duration.ofSeconds(120));
        assertEquals(QUOTE_EXPIRED, confirm(q).code());
        assertEquals(17, engine.revision(world));
    }

    @Test void policyAndIntentCannotBeSubstituted() {
        preview(950);
        var policy = new AtomicReference<>(Rules.defaults());
        var service = new PurchaseEngine(store, clock, new SequentialIdSource(), space -> policy.get());
        var q = service.preview(world, me, expand).quote();
        assertEquals(INVALID_INPUT, service.confirm(world, me, request,
                Intent.expand(source, 13), q.quoteId(), 17).code());
        policy.set(new Rules("strict", 1, 128, 2, false, true, 120, Optional.empty(), Region.empty()));
        assertEquals(POLICY_CHANGED, service.confirm(world, me, request, expand, q.quoteId(), 17).code());
        assertEquals(CONFLICT_BLOCKED, service.preview(world, me, expand).code());
        policy.set(new Rules("net", 1, 128, 2, true, false, 120, Optional.empty(), Region.empty()));
        var net = service.preview(world, me, expand).quote();
        assertEquals(COMMITTED, service.confirm(world, me, request, expand, net.quoteId(), 17).code());
        assertEquals(44, service.available(world, me));
    }

    @Test void grantDoesNotConveyTitleOrOtherActions() {
        var title = Territory.full(source, other, -3, -3, 1, Instant.EPOCH);
        var grant = new Grant(new GrantId("g"), source, other, me, "BUILD",
                Region.rectangle(-4, -4, -4, -4), clock.instant().plusSeconds(1));
        engine.seed(world, 1, Map.of(), List.of(title), List.of(grant));
        assertEquals(List.of(grant), engine.grants(world, me));
        assertEquals(ALLOW, engine.can(world, me, "BUILD", -4, -4));
        assertEquals(DENY, engine.can(world, me, "DESTROY", -4, -4));
        assertEquals(DENY, engine.can(world, me, "BUILD", -3, -4));
        assertEquals(DENY, engine.can(world, other, "UNKNOWN", -4, -4));
        assertEquals(NOT_AUTHORIZED, engine.preview(world, me, expand).code());
        clock.advance(Duration.ofSeconds(1));
        assertEquals(DENY, engine.can(world, me, "BUILD", -4, -4));
        assertTrue(engine.grants(world, me).isEmpty());
        assertEquals(title, engine.territory(world, source).orElseThrow());
    }

    @Test void checkedGeometryPricesAndReservedAreas() {
        var rules = new Rules("limits", 1, 10, Long.MAX_VALUE, true, true, 1,
                Optional.of(Region.square(0, 0, 10)), Region.square(-5, -5, 1));
        var service = new PurchaseEngine(store, clock, new SequentialIdSource(), rules);
        assertEquals(OVERFLOW, service.preview(world, me, Intent.create(0, 0, 1)).code());
        assertEquals(OVERFLOW, service.preview(world, me, Intent.create(Long.MIN_VALUE, 0, 1)).code());
        assertEquals(OUT_OF_BOUNDS, service.preview(world, me, Intent.create(10, 0, 1)).code());
        assertEquals(CONFLICT_BLOCKED, service.preview(world, me, Intent.create(-3, -3, 1)).code());
        assertEquals(DENY, service.can(world, me, "BUILD", -5, -5));
        assertEquals(UNCLAIMED, service.can(world, me, "BUILD", -3, -3));
    }

    @Test void failedEventCreationCannotPublishPartialState() {
        preview(5000);
        var before = store.read(world);
        var ids = new SequentialIdSource();
        var service = new PurchaseEngine(store, clock, kind -> {
            if (kind.equals("event")) throw new IllegalStateException("injected failure");
            return ids.next(kind);
        }, Rules.defaults());
        var q = service.preview(world, me, expand).quote();
        assertThrows(IllegalStateException.class,
                () -> service.confirm(world, me, request, expand, q.quoteId(), 17));
        assertSame(before, store.read(world));
    }

    @Test void collisionGroupsOnlyNewCellsAndPreservesPriorHoles() {
        var first = confirm(preview(5000)).territory();
        var intent = Intent.expand(source, 15);
        var quote = engine.preview(world, me, intent).quote();
        assertEquals(51, quote.conflicts().getFirst().region().area());
        assertTrue(quote.delta().intersect(first.frozen()).isEmpty());
        var result = engine.confirm(world, me, new RequestId("again"), intent, quote.quoteId(), 18);
        assertEquals(102, result.territory().frozen().area());
        assertEquals(859, result.territory().owned().area());
        assertEquals(first.heldSince(), result.territory().heldSince());
        assertEquals(3, result.territory().version());
        // D13: creating inside one's own territory is allowed but there is nothing
        // left to buy — every cell is an own-overlap cell, so no quote is issued.
        assertEquals(NO_FREE_CELLS, engine.preview(world, me, Intent.create(0, 0, 1)).code());
        assertEquals(NO_FREE_CELLS, engine.preview(world, me, Intent.create(18, 0, 1)).code());
    }

    @Test void concurrentCornerCollision() throws Exception {
        for (var mode : RevisionMode.values()) {
            concurrentCornerCollision(new PurchaseEngine(new MemoryStore(), clock, new SequentialIdSource(),
                    Rules.defaults(), mode));
        }
    }

    private void concurrentCornerCollision(PurchaseEngine engine) throws Exception {
        engine.seed(world, 0, Map.of(me, 50L, other, 50L), List.of());
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var results = new ArrayList<Future<ResultCode>>();
            for (var actor : List.of(me, other)) {
                long center = actor.equals(me) ? -1 : 1;
                var intent = Intent.create(center, center, 1);
                var quote = engine.preview(world, actor, intent).quote();
                results.add(pool.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    return engine.confirm(world, actor, request, intent, quote.quoteId(), 0).code();
                }));
            }
            assertEquals(Set.of(COMMITTED, STALE_REVISION), Set.of(results.get(0).get(), results.get(1).get()));
        }
        assertEquals(18, engine.treasury(world));
        assertEquals(1, engine.territories(world).size());
    }

    @Test void eventPagesResumeAndDetectMissingHistory() {
        var receipt = confirm(preview(5000));
        var first = engine.readEvents(world, 0, 2);
        assertEquals(receipt.events().subList(0, 2), first.events());
        assertEquals(2, first.nextSequence());
        assertTrue(first.hasMore());
        var last = engine.readEvents(world, first.nextSequence(), Integer.MAX_VALUE);
        assertEquals(receipt.events().subList(2, 3), last.events());
        assertFalse(last.hasMore());
        assertFalse(engine.readEvents(world, 3, 1).snapshotRequired());
        assertTrue(engine.readEvents(world, 4, 1).snapshotRequired());
        assertTrue(engine.readEvents(new SpaceId("unrelated"), 0, 1).events().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> engine.readEvents(world, -1, 1));
        assertThrows(IllegalArgumentException.class, () -> engine.readEvents(world, 0, 0));
        store.transact(world, w -> new PurchaseStore.Change<>(
                new PurchaseStore.World(w.revision(), w.balances(),
                        w.treasury(), w.territories(), w.grants(), w.receipts(), w.ledger(),
                        w.events().subList(1, 3), w.negotiations()), null));
        assertTrue(engine.readEvents(world, 0, 1).snapshotRequired());
        assertEquals(2, engine.readEvents(world, 1, 1).events().getFirst().sequence());
    }
}
