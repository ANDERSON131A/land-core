package io.github.anderson131a.landcore.sqlite;

import io.github.anderson131a.landcore.api.*;
import io.github.anderson131a.landcore.core.*;
import io.github.anderson131a.landcore.core.ExternalClaims.*;
import io.github.anderson131a.landcore.core.PurchaseEngine.*;
import io.github.anderson131a.landcore.domain.Box;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ExternalPersistenceTest {
    private static final SpaceId SPACE = new SpaceId("valley");
    private static final ActorId ALICE = new ActorId("alice"), BOB = new ActorId("bob");
    private static PurchaseEngine engine(SqliteStore db) {
        return new PurchaseEngine(db, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), db, Rules.defaults());
    }

    @Test void readsSnapshotWrittenByOriginalV1Jar() {
        // Previous binary: revision 7, Alice owns (-2,3) radius 2 with 5,000 available.
        var data = Base64.getDecoder().decode("TEMAAQEBAAAAAAAAAAcBAAAAAQEBAAVhbGljZQEAAAAAAAATiAEAAAAAAAAAAAEAAAABAQEAA29sZAEBAQADb2xkAQEABWFsaWNlAf/////////+AQAAAAAAAAADAQAAAAAAAAACAQAAAAAAAAAAAAAAAAEAAAAAAAAAAQEAAAAB//////////wAAAAAAAAAAQAAAAAAAAAAAAAAAAAAAAUBAAAAAAEAAAAAAAAAAAAAAAABAAAAAAEAAAAAAQAAAAABAAAAAAEBAAAAAAEAAAAAAQAAAAABAQAAAAABAAAAAAEAAAAAAQAAAAABAAAAAA==");
        var world = WorldCodec.decode(data);
        assertEquals(7, world.revision());
        assertEquals(5000L, world.balances().get(ALICE));
        assertEquals(Territory.full(new TerritoryId("old"), ALICE, -2, 3, 2, Instant.EPOCH),
                world.territories().get(new TerritoryId("old")));
        assertEquals(Registry.empty(), world.external());
        assertEquals(world, WorldCodec.decode(WorldCodec.encode(world)));
    }

    @Test void importSurvivesOtherWritesAndCanBeUndoneAfterReopen(@TempDir Path dir) {
        var file = dir.resolve("protection.db");
        var source = new Claim("original-9", new Box(5, 7, 10, 8), ALICE, List.of(new Permit(BOB, "BUILD")));
        var known = Set.of(ALICE, BOB);
        ExternalClaims.Preview plan;
        try (var db = new SqliteStore(file)) {
            var engine = engine(db);
            engine.seed(SPACE, 0, Map.of(BOB, 5000L), List.of());
            var imports = engine.externalClaims();
            plan = imports.preview(SPACE, List.of(source), known);
            assertEquals(ResultCode.COMMITTED, imports.apply(new RequestId("load"), plan).code());
            var intent = Intent.create(-5, -5, 1);
            var q = engine.preview(SPACE, BOB, intent).quote();
            assertEquals(ResultCode.COMMITTED, engine.confirm(SPACE, BOB, new RequestId("buy"), intent,
                    q.quoteId(), q.revision()).code());
            var scheduler = engine.negotiations(NegotiationEngine.Policy.defaults()).scheduler();
            assertEquals(ResultCode.COMMITTED, scheduler.recordActivity(SPACE, BOB, new RequestId("online"),
                    1, NegotiationEngine.Presence.ONLINE).code());
        }
        try (var db = new SqliteStore(file)) {
            var engine = engine(db);
            var imports = engine.externalClaims();
            assertEquals(List.of(source), imports.current(SPACE));
            assertEquals(1, imports.apply(new RequestId("load"), plan).revision());
            assertEquals(Decision.ALLOW, engine.can(SPACE, BOB, "BUILD", 5, 7));
            assertEquals(Decision.DENY, engine.can(SPACE, BOB, "DESTROY", 5, 7));
            assertEquals(ResultCode.COMMITTED, imports.apply(new RequestId("undo"),
                    imports.preview(SPACE, plan.before(), known)).code());
            assertEquals(Decision.UNCLAIMED, engine.can(SPACE, BOB, "BUILD", 5, 7));
            assertEquals(Decision.ALLOW, engine.can(SPACE, BOB, "BUILD", -5, -5));
        }
    }
}
