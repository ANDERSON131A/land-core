package io.github.anderson131a.landcore.testkit;

import io.github.anderson131a.landcore.api.ActorId;
import io.github.anderson131a.landcore.memory.MemoryStore;
import io.github.anderson131a.landcore.sqlite.SqliteStore;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static io.github.anderson131a.landcore.testkit.Simulation.*;
import static io.github.anderson131a.landcore.core.PurchaseEngine.Decision.*;
import static org.junit.jupiter.api.Assertions.*;

class MixedReplayTest {
    @Test void everyRoundPreservesNegotiatedRightsAndReleasesAllHolds() {
        for (int round = 1; round <= 3; round++) {
            for (boolean returns : new boolean[]{false, true}) {
                var store = new MemoryStore();
                var replay = new MixedReplay(store, MixedReplay.scenario(round, returns));
                while (replay.hasNext()) {
                    var frame = replay.step();
                    if (frame.step().kind() == MixedReplay.Kind.REJECT) assertEquals(0, frame.audit().held());
                    if (frame.step().kind() == MixedReplay.Kind.REVOKE) assertEquals(DENY, frame.helper());
                    if (frame.step().hour() == 178) assertEquals(returns ? DENY : ALLOW, frame.helper());
                    if (frame.step().hour() >= 48) assertEquals(round == 2 ? DENY : ALLOW, frame.negotiated());
                }
                var last = replay.current();
                assertEquals(returns ? "CANCELLED" : "SETTLED", last.auction());
                assertEquals(0, last.audit().held());
                long expected = returns ? (round == 2 ? 3852 : 4017) : new long[]{3819, 3852, 3921}[round - 1];
                assertEquals(expected, store.read(SPACE).balances().get(ME));
            }
        }
    }

    @Test void checkpointRejectsDifferentWorldAndScriptRejectsChangedBid(@TempDir Path dir) throws Exception {
        var script = MixedReplay.scenario(1, false);
        var replay = new MixedReplay(new MemoryStore(), script);
        replay.step();
        assertThrows(IllegalArgumentException.class, () -> MixedReplay.resume(new MemoryStore(), replay.checkpoint()));
        var file = dir.resolve("changed.json");
        MixedReplay.write(script, file);
        var data = JsonScenarios.parse(file);
        for (var step : data.get("steps")) {
            if (step.get("kind").asText().equals("BID"))
                ((com.fasterxml.jackson.databind.node.ObjectNode) step).put("price", 900);
        }
        java.nio.file.Files.writeString(file, data.toString());
        assertThrows(java.io.IOException.class, () -> MixedReplay.read(file));
    }

    @Test void settlementAndCancellationSurviveReopenWithIndependentGrants(@TempDir Path dir) throws Exception {
        for (boolean returns : new boolean[]{false, true}) {
            var script = MixedReplay.scenario(1, returns);
            var file = dir.resolve(returns + ".json");
            MixedReplay.write(script, file);
            assertEquals(script, MixedReplay.read(file));
            var memory = new MemoryStore();
            var reference = new MixedReplay(memory, script);
            var path = dir.resolve(returns + ".db");
            MixedReplay.Checkpoint saved;
            try (var db = new SqliteStore(path)) {
                var persistent = new MixedReplay(db, MixedReplay.read(file));
                while (reference.next().hour() <= 174) {
                    var frame = reference.step();
                    assertEquals(frame, persistent.step());
                    assertTrue(frame.audit().balanced());
                    assertEquals(memory.read(SPACE), db.read(SPACE));
                    switch (frame.step().kind()) {
                        case GRANT -> assertEquals(ALLOW, frame.helper());
                        case ACCEPT -> assertEquals(165, frame.audit().held());
                        case EXPAND -> {
                            assertEquals(1148, frame.audit().treasury());
                            assertEquals(ALLOW, frame.helper());
                            assertEquals(DENY, frame.outsideGrant());
                        }
                        case WITHDRAW -> assertEquals(0, frame.actorHeld());
                        default -> {}
                    }
                }
                saved = persistent.checkpoint();
            }
            try (var db = new SqliteStore(path)) {
                var resumed = MixedReplay.resume(db, saved);
                while (reference.hasNext()) {
                    var frame = reference.step();
                    assertEquals(frame, resumed.step());
                    assertTrue(frame.audit().balanced());
                    assertEquals(memory.read(SPACE), db.read(SPACE));
                    if (frame.step().hour() >= 180) assertEquals(DENY, frame.helper());
                }
                assertFalse(resumed.hasNext());
                assertThrows(IllegalStateException.class, resumed::step);
            }
            try (var db = new SqliteStore(path)) {
                var state = db.read(SPACE);
                assertEquals(memory.read(SPACE), state);
                assertEquals(returns ? 4017L : 3819L, state.balances().get(ME));
                assertEquals(returns ? 5000L : 5430L, state.balances().get(new ActorId("Mika")));
                var last = reference.current();
                assertEquals(0, last.audit().held());
                assertEquals(ALLOW, last.negotiated());
                assertEquals(returns ? DENY : ALLOW, last.auctionRight());
                assertEquals(returns ? "CANCELLED" : "SETTLED", last.auction());
            }
        }
    }

    @Test void restartWithOnlyScriptAndDatabaseDoesNotReapplyThePrefix(@TempDir Path dir) throws Exception {
        var file = dir.resolve("run.json");
        var path = dir.resolve("market.db");
        MixedReplay.write(MixedReplay.scenario(2, true), file);
        try (var db = new SqliteStore(path)) {
            var replay = new MixedReplay(db, MixedReplay.read(file));
            while (replay.next().kind() != MixedReplay.Kind.REVOKE) replay.step();
        }
        try (var db = new SqliteStore(path)) {
            var before = db.read(SPACE);
            assertThrows(IllegalArgumentException.class, () -> MixedReplay.recover(db, MixedReplay.scenario(1, true)));
            var replay = MixedReplay.recover(db, MixedReplay.read(file));
            assertEquals(before, db.read(SPACE));
            assertEquals(MixedReplay.Kind.REVOKE, replay.next().kind());
            assertEquals(ALLOW, replay.current().helper());
            assertEquals(DENY, replay.step().helper());
            while (replay.hasNext()) replay.step();
            assertEquals("CANCELLED", replay.current().auction());
            assertEquals(3852L, db.read(SPACE).balances().get(ME));
        }
        try (var db = new SqliteStore(path)) {
            var finished = MixedReplay.recover(db, MixedReplay.read(file));
            assertFalse(finished.hasNext());
            assertEquals(0, finished.current().audit().held());
        }
    }
}
