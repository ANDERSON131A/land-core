package io.github.anderson131a.landcore.memory;

import io.github.anderson131a.landcore.api.*;
import io.github.anderson131a.landcore.core.*;
import io.github.anderson131a.landcore.core.ExternalClaims.*;
import io.github.anderson131a.landcore.core.PurchaseEngine.*;
import io.github.anderson131a.landcore.domain.Box;
import io.github.anderson131a.landcore.domain.Region;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import static io.github.anderson131a.landcore.api.ResultCode.*;
import static io.github.anderson131a.landcore.core.PurchaseEngine.Decision.*;
import static org.junit.jupiter.api.Assertions.*;

class ExternalClaimsTest {
    final MemoryStore store = new MemoryStore();
    final PurchaseEngine engine = new PurchaseEngine(store, new MutableClock(Instant.EPOCH),
            new SequentialIdSource(), Rules.defaults(), RevisionMode.RECHECK_FREE_CREATION);
    final ExternalClaims imports = engine.externalClaims();
    final SpaceId space = new SpaceId("valley");
    final ActorId owner = new ActorId("owner"), guest = new ActorId("guest");
    final Set<ActorId> known = Set.of(owner, guest);
    final Claim old = new Claim("legacy:17", new Box(-9, -2, -3, 0), owner,
            List.of(new Permit(guest, "BUILD")));
    final RequestId request = new RequestId("import-1");

    @Test void mapQueryIncludesTouchingEdgesAndRefreshesAfterReplacement() {
        var other = new Claim("a", new Box(-1, 0, 1, 1), guest, List.of());
        var view = Region.square(-2, 1, 1);
        assertEquals(COMMITTED, imports.apply(request, imports.preview(space, List.of(old, other), known)).code());
        assertEquals(List.of(other, old), engine.externalInBounds(space, view));
        assertTrue(engine.externalInBounds(space, Region.square(-2, 0, 0)).isEmpty());
        assertTrue(engine.externalInBounds(new SpaceId("other"), view).isEmpty());
        assertEquals(COMMITTED, imports.apply(new RequestId("replace"),
                imports.preview(space, List.of(other), known)).code());
        assertEquals(List.of(other), engine.externalInBounds(space, view));
    }

    @Test void unknownGuestAndUnrepresentableAreaNeverActivate() {
        var enormous = new Claim("overflow", new Box(Long.MIN_VALUE, 0, Long.MAX_VALUE, 0), owner, List.of());
        var plan = imports.preview(space, List.of(old, enormous), Set.of(owner));
        assertEquals(List.of(new Problem(ProblemKind.UNKNOWN_ACTOR, old.sourceId(), guest.value()),
                new Problem(ProblemKind.OVERFLOW, "overflow", "area")), plan.problems());
        assertEquals(CONFLICT_BLOCKED, imports.apply(request, plan).code());
        assertThrows(IllegalArgumentException.class, () -> new Permit(guest, "TRANSFER"));
        assertTrue(imports.current(space).isEmpty());
    }

    @Test void nativePurchaseBetweenPreviewAndActivationWins() {
        engine.seed(space, 0, Map.of(guest, 5000L), List.of());
        var plan = imports.preview(space, List.of(old), known);
        var intent = Intent.create(-5, -1, 1);
        var quote = engine.preview(space, guest, intent).quote();
        assertEquals(COMMITTED, engine.confirm(space, guest, new RequestId("buy"), intent,
                quote.quoteId(), quote.revision()).code());
        assertEquals(STALE_REVISION, imports.apply(request, plan).code());
        assertEquals(CONFLICT_BLOCKED, imports.apply(request, imports.preview(space, List.of(old), known)).code());
        assertEquals(DENY, engine.can(space, owner, "BUILD", -5, -1));
    }

    @Test void previewIsReadOnlyAndListsEveryBlockingCondition() {
        engine.seed(space, 7, Map.of(), List.of(Territory.full(new TerritoryId("local"), guest,
                -1, 0, 1, Instant.EPOCH)));
        var bad = new Claim("legacy:18", new Box(-3, 0, -2, 0), new ActorId("missing"), List.of());
        var preview = imports.preview(space, List.of(old, bad, old), Set.of(owner));
        assertTrue(preview.problems().stream().anyMatch(p -> p.kind() == ProblemKind.UNKNOWN_ACTOR));
        assertTrue(preview.problems().stream().anyMatch(p -> p.kind() == ProblemKind.LOCAL_OVERLAP));
        assertTrue(preview.problems().stream().anyMatch(p -> p.kind() == ProblemKind.EXTERNAL_OVERLAP));
        assertTrue(preview.problems().stream().anyMatch(p -> p.kind() == ProblemKind.DUPLICATE_SOURCE));
        assertEquals(CONFLICT_BLOCKED, imports.apply(request, preview).code());
        assertEquals(7, engine.revision(space));
        assertTrue(engine.events(space).isEmpty());
        assertEquals(UNCLAIMED, engine.can(space, guest, "BUILD", -9, -2));
    }

    @Test void exactRectangleIsNotATitleAndCanBeRolledBack() {
        engine.seed(space, 0, Map.of(guest, 5000L), List.of());
        var intent = Intent.create(-10, -2, 1);
        var q = engine.preview(space, guest, intent).quote();
        var source = new ArrayList<>(List.of(old));
        var preview = imports.preview(space, source, known);
        source.clear();
        assertTrue(preview.problems().isEmpty());
        assertEquals(UNCLAIMED, engine.can(space, guest, "BUILD", -9, -2));
        var result = imports.apply(request, preview);
        assertEquals(COMMITTED, result.code());
        assertEquals(result, imports.apply(request, preview));
        assertEquals(STALE_REVISION, imports.apply(new RequestId("stale"), preview).code());
        assertEquals(List.of(old), imports.current(space));
        assertEquals(ALLOW, engine.can(space, guest, "BUILD", -9, -2));
        assertEquals(DENY, engine.can(space, guest, "OPEN_CONTAINER", -3, 0));
        assertEquals(ALLOW, engine.can(space, owner, "OPEN_CONTAINER", -3, 0));
        assertEquals(DENY, engine.can(space, owner, "TRANSFER", -3, 0));
        assertEquals(UNCLAIMED, engine.can(space, guest, "BUILD", -3, 1));
        assertEquals(UNCLAIMED, engine.can(new SpaceId("other"), guest, "BUILD", -3, 0));
        assertEquals(CONFLICT_BLOCKED, engine.preview(space, guest, intent).code());
        assertEquals(STALE_REVISION, engine.confirm(space, guest, new RequestId("buy"), intent,
                q.quoteId(), q.revision()).code());
        assertEquals(5000, engine.available(space, guest));
        assertTrue(engine.territories(space).isEmpty());
        var undo = imports.preview(space, preview.before(), known);
        assertEquals(IDEMPOTENCY_CONFLICT, imports.apply(request, undo).code());
        assertEquals(COMMITTED, imports.apply(new RequestId("undo"), undo).code());
        assertEquals(AVAILABLE, engine.preview(space, guest, intent).code());
        assertEquals(2, engine.events(space).size());
        assertEquals(result, imports.apply(request, preview));
        assertTrue(imports.current(space).isEmpty());
    }
}
