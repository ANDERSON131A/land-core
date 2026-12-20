package io.github.anderson131a.landcore.memory;

import io.github.anderson131a.landcore.api.*;
import io.github.anderson131a.landcore.core.*;
import io.github.anderson131a.landcore.core.NegotiationEngine.*;
import io.github.anderson131a.landcore.core.PurchaseEngine.*;
import io.github.anderson131a.landcore.domain.Region;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static io.github.anderson131a.landcore.api.ResultCode.*;
import static io.github.anderson131a.landcore.core.NegotiationEngine.State.*;
import static io.github.anderson131a.landcore.core.PurchaseEngine.Decision.*;
import static org.junit.jupiter.api.Assertions.*;

class NegotiationTest {
    final Instant now = Instant.parse("2026-01-01T00:00:00Z");
    final MutableClock clock = new MutableClock(now);
    final MemoryStore store = new MemoryStore();
    final PurchaseEngine engine = new PurchaseEngine(store, clock, new SequentialIdSource(), Rules.defaults());
    final NegotiationEngine n = engine.negotiations(Policy.defaults());
    final SpaceId world = new SpaceId("valley");
    final ActorId me = new ActorId("me"), neighbor = new ActorId("Mika");
    final TerritoryId a = new TerritoryId("a"), b = new TerritoryId("b");
    final RequestId request = new RequestId("start");
    final Region corner = Region.rectangle(10, 0, 10, 0);
    final Policy early = new Policy("early", true, 5, EarlyMode.EARLY_VETO, 2, 24, true, true, 14);

    void setup(long age) {
        engine.seed(world, 0, Map.of(me, 5000L, neighbor, 5000L), List.of(
                Territory.full(a, me, 0, 0, 5, now.minusSeconds(age)),
                Territory.full(b, neighbor, 18, -1, 8, now.minus(Duration.ofDays(36)))));
        expand(me, a, 12);
    }

    void expand(ActorId actor, TerritoryId id, int radius) {
        var intent = Intent.expand(id, radius);
        var q = engine.preview(world, actor, intent).quote();
        assertEquals(COMMITTED, engine.confirm(world, actor, new RequestId("purchase-" + radius),
                intent, q.quoteId(), q.revision()).code());
    }

    Negotiation start() {
        var result = n.start(world, me, request, a, b);
        assertEquals(COMMITTED, result.code());
        return result.negotiation();
    }

    @Test void directGrantRevocationReplayAndIsolation() {
        setup(0);
        var expiry = now.plusSeconds(60);
        var grant = n.grant(world, neighbor, request, b, me, "BUILD", corner, expiry);
        assertEquals(COMMITTED, grant.code());
        assertEquals(ALLOW, engine.can(world, me, "BUILD", 10, 0));
        assertEquals(DENY, engine.can(world, me, "BUILD", 11, 0));
        assertEquals(DENY, engine.can(world, me, "DESTROY", 10, 0));
        assertEquals(NOT_AUTHORIZED, n.grant(world, me, request, b, new ActorId("third"), "BUILD", corner, expiry).code());
        assertEquals(NOT_AUTHORIZED, n.revoke(world, me, request, grant.grant().id()).code());
        assertNotEquals(COMMITTED, n.revoke(new SpaceId("elsewhere"), neighbor, request, grant.grant().id()).code());
        assertEquals(IDEMPOTENCY_CONFLICT, n.revoke(world, neighbor, request, grant.grant().id()).code());
        assertEquals(COMMITTED, n.revoke(world, neighbor, new RequestId("revoke"), grant.grant().id()).code());
        assertEquals(grant, n.grant(world, neighbor, request, b, me, "BUILD", corner, expiry));
        assertEquals(DENY, engine.can(world, me, "BUILD", 10, 0));
        assertEquals(IDEMPOTENCY_CONFLICT, n.start(world, me, new RequestId("purchase-12"), a, b).code());
    }

    @Test void strictBoundaryRequiresExplicitConfirmation() {
        setup(431999);
        var c = start();
        assertEquals(WAITING_ELIGIBILITY, c.state());
        assertTrue(n.inbox(world, neighbor).isEmpty());
        assertEquals(HOLD_TOO_SHORT, n.confirmEligibility(world, me, new RequestId("early"), c.id(), 1).code());
        clock.advance(Duration.ofSeconds(1));
        assertEquals(0, n.scheduler().processDue(world));
        var opened = n.confirmEligibility(world, me, new RequestId("confirm"), c.id(), 1).negotiation();
        assertEquals(NOTICE, opened.state());
        assertEquals(List.of(opened), n.inbox(world, neighbor));
        assertEquals(List.of(opened), n.outbox(world, me));
        assertEquals(DUPLICATE_CASE, n.start(world, me, new RequestId("again"), a, b).code());
    }

    @Test void acceptanceAtNoticeBoundaryExactlyOnce() {
        setup(432000);
        var c = start();
        assertEquals(NOTICE, c.state());
        assertEquals(51, c.requested().area());
        var result = n.accept(world, neighbor, request, c.id(), 1);
        assertEquals(ACCEPTED_PENDING, result.negotiation().state());
        clock.advance(Duration.ofSeconds(172799));
        assertEquals(0, n.scheduler().processDue(world));
        assertEquals(DENY, engine.can(world, me, "BUILD", 10, 0));
        clock.advance(Duration.ofSeconds(1));
        assertEquals(1, n.scheduler().processDue(world));
        assertEquals(0, n.scheduler().processDue(world));
        assertEquals(result, n.accept(world, neighbor, request, c.id(), 1));
        assertEquals(ACTIVE, n.find(world, c.id()).orElseThrow().state());
        assertEquals(1, engine.grants(world, me).size());
        assertEquals(ALLOW, engine.can(world, me, "BUILD", 10, 0));
        assertEquals(ALLOW, engine.can(world, neighbor, "BUILD", 10, 0));
        assertEquals(DENY, engine.can(world, me, "OPEN_CONTAINER", 10, 0));
        assertEquals(574, engine.territory(world, a).orElseThrow().owned().area());
        assertEquals(4094, engine.available(world, me));
    }

    @Test void earlyVetoPrecedesDueAndBlocksSpam() {
        setup(1);
        var service = engine.negotiations(early);
        var c = service.start(world, me, request, a, b).negotiation();
        assertTrue(c.vetoEligible());
        var pending = service.accept(world, neighbor, request, c.id(), 1).negotiation();
        clock.advance(Duration.ofDays(2));
        var veto = n.veto(world, neighbor, new RequestId("veto"), c.id(), pending.version());
        assertEquals(REJECTED, veto.negotiation().state());
        assertEquals(0, n.scheduler().processDue(world));
        assertEquals(COOLDOWN, n.start(world, me, new RequestId("retry"), a, b).code());
        assertTrue(engine.grants(world, me).isEmpty());
    }

    @Test void reverseMutualOnlyExplicitCellsUntilExpiry() {
        setup(432000);
        expand(neighbor, b, 10);
        var scope = Region.rectangle(9, 0, 9, 0);
        var c = n.start(world, neighbor, request, b, a, scope, corner, now.plusSeconds(172801)).negotiation();
        assertEquals(List.of(c), n.inbox(world, me));
        clock.advance(Duration.ofDays(2));
        n.scheduler().processDue(world);
        assertEquals(STALE_REVISION, n.accept(world, me, new RequestId("stale"), c.id(), 1).code());
        assertEquals(ACTIVE, n.accept(world, me, new RequestId("yes"), c.id(), 2).negotiation().state());
        assertEquals(ALLOW, engine.can(world, neighbor, "BUILD", 9, 0));
        assertEquals(ALLOW, engine.can(world, me, "BUILD", 10, 0));
        assertEquals(DENY, engine.can(world, me, "BUILD", 11, 0));
        clock.advance(Duration.ofSeconds(1));
        assertEquals(DENY, engine.can(world, neighbor, "BUILD", 9, 0));
        assertEquals(DENY, engine.can(world, me, "BUILD", 10, 0));
    }

    void observe() {
        var a = n.activity(world, neighbor).orElseThrow();
        assertEquals(COMMITTED, n.scheduler().observeThrough(world, neighbor,
                new RequestId("obs-" + a.sequence()), a.sequence() + 1, a.observedThrough(), clock.instant()).code());
    }

    @Test void downtimeIsNotOfflineEvidence() {
        setup(432000);
        var c = start();
        var scheduler = n.scheduler();
        scheduler.recordActivity(world, neighbor, request, 1, Presence.OFFLINE);
        clock.advance(Duration.ofDays(120));
        scheduler.processDue(world);
        assertEquals(PROTECTED, n.find(world, c.id()).orElseThrow().state());
        assertEquals(INVALID_INPUT, scheduler.observeThrough(world, neighbor, new RequestId("future"), 2,
                now, clock.instant().plusSeconds(1)).code());
        scheduler.observeThrough(world, neighbor, new RequestId("resume"), 2, clock.instant(), clock.instant());
        assertEquals(clock.instant(), n.activity(world, neighbor).orElseThrow().offlineSince());
        scheduler.processDue(world);
        assertTrue(engine.grants(world, me).isEmpty());
        clock.advance(Duration.ofDays(14));
        observe();
        scheduler.processDue(world);
        assertEquals(ALLOW, engine.can(world, me, "REPAIR", 10, 0));
        clock.advance(Duration.ofDays(7));
        assertEquals(DENY, engine.can(world, me, "REPAIR", 10, 0));
    }

    @Test void continuousOfflineAndImmediateReturn() {
        setup(432000);
        var c = start();
        var scheduler = n.scheduler();
        scheduler.recordActivity(world, neighbor, request, 1, Presence.OFFLINE);
        clock.advance(Duration.ofSeconds(1209599));
        observe();
        scheduler.processDue(world);
        assertEquals(PROTECTED, n.find(world, c.id()).orElseThrow().state());
        clock.advance(Duration.ofSeconds(1));
        observe();
        scheduler.processDue(world);
        assertEquals(CARETAKER, n.find(world, c.id()).orElseThrow().state());
        assertEquals(ALLOW, engine.can(world, me, "REPAIR", 10, 0));
        assertEquals(DENY, engine.can(world, me, "BUILD", 10, 0));
        scheduler.recordActivity(world, neighbor, new RequestId("return"), 4, Presence.ONLINE);
        assertEquals(DENY, engine.can(world, me, "REPAIR", 10, 0));
        assertEquals(AWAITING_REPLY, n.find(world, c.id()).orElseThrow().state());
        assertEquals(STALE_REVISION, scheduler.recordActivity(world, neighbor,
                new RequestId("stale"), 1, Presence.OFFLINE).code());
    }

    @Test void unknownPresenceNeverAuthorizes() {
        setup(432000);
        var c = start();
        clock.advance(Duration.ofDays(90));
        n.scheduler().processDue(world);
        assertEquals(AWAITING_REPLY, n.find(world, c.id()).orElseThrow().state());
        assertTrue(engine.grants(world, me).isEmpty());
    }

    @Test void currentHoldingAgeIsIndependentOfCreationAndPreviousOwnership() {
        var old = now.minus(Duration.ofDays(100));
        var transferred = new Territory(a, me, 0, 0, 5, now, 2, Region.square(0, 0, 5), List.of(), old);
        engine.seed(world, 0, Map.of(me, 5000L), List.of(transferred, Territory.full(b, neighbor, 18, -1, 8, old)));
        expand(me, a, 12);
        assertEquals(old, engine.territory(world, a).orElseThrow().createdAt());
        var c = start();
        assertEquals(WAITING_ELIGIBILITY, c.state());
        assertEquals(now.plus(Duration.ofDays(5)), c.eligibleAt());
        assertEquals(WITHDRAWN, n.withdraw(world, me, new RequestId("withdraw"), c.id(), 1).negotiation().state());
        clock.advance(Duration.ofDays(1));
        var next = engine.negotiations(early).start(world, me, new RequestId("retry"), a, b,
                corner, Region.empty(), Instant.MAX).negotiation();
        assertFalse(next.vetoEligible());
        assertEquals(NOT_AUTHORIZED, n.veto(world, neighbor, request, next.id(), 1).code());
        assertEquals(REJECTED, n.reject(world, neighbor, request, next.id(), 1).negotiation().state());
    }

    @Test void twoNeighborsDecideSeparatelyAndExpansionOnlyOffersNewStrip() {
        var third = new ActorId("third");
        var west = new TerritoryId("west");
        engine.seed(world, 0, Map.of(me, 5000L), List.of(
                Territory.full(a, me, 0, 0, 1, now.minusSeconds(1)),
                Territory.full(b, neighbor, 4, 0, 1, Instant.EPOCH),
                Territory.full(west, third, -4, 0, 1, Instant.EPOCH)));
        expand(me, a, 4);
        var service = engine.negotiations(early);
        var eastCase = service.start(world, me, request, a, b).negotiation();
        var westCase = service.start(world, me, new RequestId("west"), a, west).negotiation();
        assertEquals(6, eastCase.requested().area());
        assertEquals(6, westCase.requested().area());
        assertEquals(REJECTED, service.veto(world, neighbor, request, eastCase.id(), 1).negotiation().state());
        service.accept(world, third, request, westCase.id(), 1);
        clock.advance(Duration.ofDays(2));
        service.scheduler().processDue(world);
        assertEquals(DENY, engine.can(world, me, "BUILD", 4, 0));
        assertEquals(ALLOW, engine.can(world, me, "BUILD", -4, 0));
        expand(me, a, 5);
        var strip = service.start(world, me, new RequestId("strip"), a, b).negotiation();
        assertEquals(Region.rectangle(5, -1, 5, 1), strip.requested());
        assertEquals(ALLOW, engine.can(world, me, "BUILD", -4, 0));
    }

    @Test void newTerritoryVersionInvalidatesPendingApprovalInSameCommit() {
        setup(432000);
        var c = start();
        n.accept(world, neighbor, request, c.id(), 1);
        expand(me, a, 15);
        assertEquals(INVALIDATED, n.find(world, c.id()).orElseThrow().state());
        assertEquals("NegotiationInvalidated", engine.events(world).getLast().type());
        clock.advance(Duration.ofDays(3));
        assertEquals(0, n.scheduler().processDue(world));
        assertTrue(engine.grants(world, me).isEmpty());
        assertEquals(c, start());
        assertEquals(IDEMPOTENCY_CONFLICT, engine.confirm(world, me, request, Intent.expand(a, 16),
                new QuoteId("not-a-quote"), 0).code());
    }

    @Test void sameTickReturnAndEvidenceGapNeverProducePrematureCaretaking() {
        setup(432000);
        var c = start();
        var scheduler = n.scheduler();
        scheduler.recordActivity(world, neighbor, request, 1, Presence.OFFLINE);
        clock.advance(Duration.ofDays(14));
        scheduler.recordActivity(world, neighbor, new RequestId("back"), 2, Presence.ONLINE);
        scheduler.processDue(world);
        assertEquals(AWAITING_REPLY, n.find(world, c.id()).orElseThrow().state());
        assertFalse(engine.events(world).stream().anyMatch(e -> e.type().equals("CaretakerStarted")));
        scheduler.recordActivity(world, neighbor, new RequestId("off"), 3, Presence.OFFLINE);
        clock.advance(Duration.ofDays(15));
        scheduler.recordActivity(world, neighbor, new RequestId("gap"), 5, Presence.OFFLINE);
        scheduler.processDue(world);
        assertEquals(PROTECTED, n.find(world, c.id()).orElseThrow().state());
        clock.advance(Duration.ofDays(14));
        observe();
        scheduler.processDue(world);
        assertEquals(CARETAKER, n.find(world, c.id()).orElseThrow().state());
        scheduler.recordActivity(world, neighbor, new RequestId("lost"), 7, Presence.UNKNOWN);
        assertTrue(engine.grants(world, me).isEmpty());
    }

    @Test void disabledFeaturesAndPinnedCasePolicy() {
        setup(432000);
        var off = engine.negotiations(new Policy("off", false, 5, EarlyMode.STRICT, 2, 24, false, false, 14));
        var limited = engine.negotiations(new Policy("limited", true, 5, EarlyMode.STRICT, 2, 24, false, false, 14));
        assertEquals(FEATURE_DISABLED, off.start(world, me, request, a, b).code());
        assertEquals(FEATURE_DISABLED, limited.start(world, me, request, a, b,
                corner, Region.square(0, 0, 1), Instant.MAX).code());
        assertEquals(NOT_AUTHORIZED, n.start(world, me, request, a, b, corner, corner, Instant.MAX).code());
        var c = limited.start(world, me, request, a, b).negotiation();
        n.scheduler().recordActivity(world, neighbor, request, 1, Presence.OFFLINE);
        clock.advance(Duration.ofDays(90));
        observe();
        n.scheduler().processDue(world);
        assertEquals(PROTECTED, n.find(world, c.id()).orElseThrow().state());
        assertTrue(engine.grants(world, me).isEmpty());
    }

    @Test void explicitScopesCannotWidenOrShrinkAndPowerIsRecheckedAfterPurchase() {
        engine.seed(world, 0, Map.of(me, 1008L), List.of(
                Territory.full(a, me, 0, 0, 5, Instant.EPOCH),
                Territory.full(b, neighbor, 18, -1, 8, Instant.EPOCH)));
        expand(me, a, 12);
        assertEquals(INVALID_INPUT, n.start(world, me, request, a, b, null, Region.empty(), Instant.MAX).code());
        assertEquals(NOT_AUTHORIZED, n.grant(world, neighbor, request, b, me, "MANAGE", corner, Instant.MAX).code());
        assertEquals(NOT_AUTHORIZED, n.grant(world, neighbor, request, b, me, "BUILD",
                Region.rectangle(9, 0, 10, 0), Instant.MAX).code());
        assertEquals(COMMITTED, n.grant(world, neighbor, request, b, me, "BUILD", corner, Instant.MAX).code());
        var region = Region.rectangle(10, 0, 11, 0);
        assertEquals(DUPLICATE_CASE, n.start(world, me, request, a, b, region, Region.empty(), Instant.MAX).code());
        var next = Intent.create(-30, -30, 1);
        var q = engine.preview(world, me, next).quote();
        engine.confirm(world, me, new RequestId("spend"), next, q.quoteId(), q.revision());
        assertEquals(84, engine.available(world, me));
        assertEquals(INSUFFICIENT_FUNDS, n.start(world, me, request, a, b).code());
        assertTrue(n.inbox(world, neighbor).isEmpty());
    }

    @Test void multipleTerritoriesOneRespondentGetOneNotificationAndSharedCooldown() {
        var west = new TerritoryId("west");
        engine.seed(world, 0, Map.of(me, 5000L), List.of(
                Territory.full(a, me, 0, 0, 1, Instant.EPOCH),
                Territory.full(b, neighbor, 4, 0, 1, Instant.EPOCH),
                Territory.full(west, neighbor, -4, 0, 1, Instant.EPOCH)));
        expand(me, a, 4);
        var c = start();
        var second = n.start(world, me, new RequestId("west"), a, west).negotiation();
        assertEquals(2, n.inbox(world, neighbor).size());
        assertEquals(1, engine.events(world).stream().filter(e -> e.type().equals("InboxNotified")).count());
        n.reject(world, neighbor, request, c.id(), c.version());
        assertEquals(COMMITTED, n.withdraw(world, me, new RequestId("withdraw"), second.id(), 1).code());
        assertEquals(COOLDOWN, n.start(world, me, new RequestId("retry"), a, west).code());
    }
}
