package io.github.anderson131a.landcore.testkit;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.anderson131a.landcore.api.ActorId;
import io.github.anderson131a.landcore.core.PurchaseEngine.Decision;
import io.github.anderson131a.landcore.memory.MemoryStore;
import io.github.anderson131a.landcore.sqlite.SqliteStore;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import static io.github.anderson131a.landcore.testkit.Simulation.*;
import static io.github.anderson131a.landcore.testkit.MarketFailure.Metric.*;
import static org.junit.jupiter.api.Assertions.*;

class MarketReplayTest {
    private final MemoryStore store = new MemoryStore();
    private final Simulation sim = new Simulation(store, "replay", false);
    private final MarketReplay replay = new MarketReplay(sim, 1);
    private final ActorId kuro = new ActorId("Kuro");
    private final ActorId mika = new ActorId("Mika");

    @Test void failureBundleReplaysAndContainsOnlyNecessaryOrders(@TempDir Path dir) throws Exception {
        var file = dir.resolve("repro.json");
        // Simulate a stale expected income, without editing the reference fixture.
        var trace = MarketFailure.capture(1, 429, file);
        assertEquals(430, trace.actual());
        assertTrue(trace.orders().size() < 8);
        assertEquals(trace, MarketFailure.reproduce(file));
        for (int i = 0; i < trace.orders().size(); i++) {
            var reduced = new java.util.ArrayList<>(trace.orders());
            reduced.remove(i);
            assertNotEquals(trace.actual(), MarketFailure.income(1, reduced));
        }
        assertThrows(IllegalArgumentException.class, () -> MarketFailure.capture(1, 430, file));
    }

    @Test void personalReproducersKeepSubjectAndFinalBid(@TempDir Path dir) throws Exception {
        var expected = java.util.Map.of(RANK, 3L, WON, 8L, PAID, 64L, REFUND, 80L,
                BALANCE, 4936L, ROW_COUNT, 4L, UNALLOCATED, 0L);
        for (var entry : expected.entrySet()) {
            var metric = entry.getKey();
            var file = dir.resolve(metric + ".json");
            String actor = metric == ROW_COUNT || metric == UNALLOCATED ? null : "Yuki";
            var trace = MarketFailure.capture(1, metric, actor, entry.getValue() + 1, file);
            assertEquals(entry.getValue(), trace.actual(), metric.name());
            assertEquals(trace, MarketFailure.reproduce(file));
            if (actor != null) assertTrue(trace.orders().contains(new MarketFailure.Step(186, actor, 8, 18)));
        }
        var loser = MarketFailure.capture(1, WON, "Nao", 1, dir.resolve("loser.json"));
        assertEquals(0, loser.actual());
        assertTrue(loser.orders().contains(new MarketFailure.Step(178, "Nao", 7, 19)));
        assertThrows(IllegalArgumentException.class,
                () -> MarketFailure.capture(1, WON, "unknown", 0, dir.resolve("invalid.json")));
    }

    @Test void legacyIncomeAndInvalidPersonalTraces(@TempDir Path dir) throws Exception {
        var json = new ObjectMapper();
        var file = dir.resolve("legacy.json");
        var trace = MarketFailure.capture(1, 0, file);
        com.fasterxml.jackson.databind.node.ObjectNode object = json.valueToTree(trace);
        object.remove(java.util.List.of("metric", "actor"));
        object.put("format", 1);
        json.writeValue(file.toFile(), object);
        assertEquals(430, MarketFailure.reproduce(file).actual());
        var personal = dir.resolve("personal.json");
        MarketFailure.capture(1, REFUND, "Yuki", 79, personal);
        var data = (com.fasterxml.jackson.databind.node.ObjectNode) json.readTree(personal.toFile());
        data.remove("expected");
        json.writeValue(personal.toFile(), data);
        assertThrows(IllegalArgumentException.class, () -> MarketFailure.reproduce(personal));
        data.put("expected", 79);
        data.put("actual", 81);
        json.writeValue(personal.toFile(), data);
        assertThrows(IllegalStateException.class, () -> MarketFailure.reproduce(personal));
        data.put("actual", 80);
        data.putArray("orders");
        json.writeValue(personal.toFile(), data);
        assertThrows(IllegalArgumentException.class, () -> MarketFailure.reproduce(personal));
    }

    @Test void eightDaysThroughRealCommands() {
        var market = sim.negotiations.market();
        var engine = sim.engine;
        long supply = market.total(SPACE);
        replay.playTo(1);
        assertEquals(4758, engine.available(SPACE, ME));
        assertEquals(99, market.held(SPACE, kuro));
        replay.playTo(2);
        assertEquals(6, sim.hour());
        assertEquals(165, market.held(SPACE, kuro));
        replay.acceptOrReject();
        assertEquals(12, sim.hour());
        assertEquals(4758, engine.available(SPACE, ME));
        assertEquals(Decision.DENY, engine.can(SPACE, kuro, "BUILD", -4, 0));
        replay.playTo(3);
        assertEquals(48, sim.hour());
        assertEquals(4923, engine.available(SPACE, ME));
        assertEquals(Decision.ALLOW, engine.can(SPACE, kuro, "BUILD", -4, 0));
        replay.playTo(4);
        assertEquals(120, sim.hour());
        replay.playTo(5);
        assertEquals(168, sim.hour());
        assertEquals(3864, engine.available(SPACE, ME));
        assertEquals(153, market.held(SPACE, ME));
        assertEquals(Decision.ALLOW, engine.can(SPACE, kuro, "BUILD", -4, 0));
        var lot = market.auctions(SPACE).getFirst();
        assertEquals(51, lot.region().area());
        for (int stage = 6; stage <= 11; stage++) {
            replay.playTo(stage);
            var me = market.standing(SPACE, lot.id()).stream().filter(r -> r.actor().equals(ME)).findFirst().orElseThrow();
            assertEquals(new int[]{12,30,30,11,0,22}[stage-6], me.won());
            assertEquals(supply, market.total(SPACE));
        }
        replay.playTo(15);
        assertEquals(192, sim.hour());
        assertEquals(3819, engine.available(SPACE, ME));
        assertEquals(574, sim.mine().owned().area());
        assertEquals(5430, engine.available(SPACE, mika));
        assertEquals(Decision.ALLOW, engine.can(SPACE, ME, "BUILD", 10, -2));
        assertEquals(Decision.DENY, engine.can(SPACE, ME, "BUILD", 11, -2));
        assertEquals(supply, market.total(SPACE));
        var receipt = market.receipt(SPACE, lot.id()).orElseThrow();
        var events = engine.events(SPACE);
        var grants = engine.grants(SPACE, ME);
        assertEquals(receipt, market.settle(SPACE, lot.id()));
        assertEquals(events, engine.events(SPACE));
        assertEquals(grants, engine.grants(SPACE, ME));
    }

    private static void verifyMetric(Simulation game, int round, MarketFailure.Metric metric,
                                     String actor, long expected) throws Exception {
        var receipt = game.negotiations.market().auctions(SPACE).getFirst().receipt();
        long actual = MarketFailure.measure(receipt, game, metric, actor);
        if (expected == actual) return;
        var failures = java.nio.file.Files.createDirectories(Path.of("build", "reproducers"));
        var artifact = failures.resolve(metric + "-" + round + "-" + java.util.UUID.randomUUID() + ".json");
        var trace = MarketFailure.capture(round, metric, actor, expected, artifact);
        assertEquals(actual, trace.actual(), "Replay diverged from live result");
        fail(metric + " " + actor + ": expected " + expected + ", actual " + actual + ", replay: " + artifact.toAbsolutePath());
    }

    @Test void allThreeRoundsMatchAuctionFixtures() throws Exception {
        var cases = new ObjectMapper().readTree(Examples.dir().resolve("scenarios/auction.json").toFile()).get("cases");
        for (int i = 0; i < 3; i++) {
            var game = new Simulation(new MemoryStore(), "replay", false);
            new MarketReplay(game, i + 1).playTo(15);
            var fixture = cases.get(i);
            verifyMetric(game, i + 1, BALANCE, ME.value(), new long[]{3819, 3852, 3921}[i]);
            verifyMetric(game, i + 1, OWNER_INCOME, null, fixture.required("ownerIncome").longValue());
            verifyMetric(game, i + 1, UNALLOCATED, null, fixture.required("unallocated").longValue());
            verifyMetric(game, i + 1, ROW_COUNT, null, fixture.required("expected").size());
            int rank = 0;
            for (var expected : fixture.get("expected")) {
                var actor = expected.get(0).textValue();
                verifyMetric(game, i + 1, RANK, actor, ++rank);
                verifyMetric(game, i + 1, WON, actor, expected.get(1).longValue());
                verifyMetric(game, i + 1, PAID, actor, expected.get(2).longValue());
                verifyMetric(game, i + 1, REFUND, actor, expected.get(3).longValue());
            }
        }
    }

    @Test void returnAt191CancelsAndRefundsWithoutReversingPriorGrant() {
        replay.playTo(11);
        sim.advanceTo(191);
        sim.ownerReturns();
        sim.advanceTo(192);
        var market = sim.negotiations.market();
        assertEquals("CANCELLED", market.auctions(SPACE).getFirst().status().name());
        assertEquals(4017, sim.engine.available(SPACE, ME));
        assertEquals(5000, sim.engine.available(SPACE, mika));
        assertEquals(0, market.held(SPACE, ME));
        assertEquals(Decision.ALLOW, sim.engine.can(SPACE, kuro, "BUILD", -4, 0));
        assertEquals(Decision.DENY, sim.engine.can(SPACE, ME, "BUILD", 10, -2));
    }

    @Test void restoreAt186PreservesPendingBidsEvidenceSequencesAndSettlement() {
        replay.playTo(10);
        assertEquals(186, sim.hour());
        var snapshot = replay.snapshot();
        var fork = store.fork(SPACE);
        replay.playTo(15);
        var restored = new MarketReplay(fork, snapshot);
        restored.playTo(15);
        assertEquals(replay.snapshot(), restored.snapshot());
    }

    @Test void sqliteMatchesMemoryAtEachStageAndAcrossReopen(@TempDir Path dir) {
        for (int round = 1; round <= 3; round++) {
            var file = dir.resolve("round-" + round + ".db");
            var reference = new MarketReplay(new Simulation(new MemoryStore(), "replay", false), round);
            MarketReplay.Snapshot checkpoint;
            try (var db = new SqliteStore(file)) {
                var disk = new MarketReplay(new Simulation(db, "replay", false), round);
                for (int stage = 1; stage <= 10; stage++) {
                    reference.playTo(stage);
                    disk.playTo(stage);
                    assertEquals(reference.snapshot(), disk.snapshot(), "stage " + stage);
                }
                checkpoint = disk.snapshot();
            }
            try (var reopened = new SqliteStore(file)) {
                var resumed = new MarketReplay(reopened, checkpoint);
                for (int stage = 11; stage <= 15; stage++) {
                    reference.playTo(stage);
                    resumed.playTo(stage);
                    assertEquals(reference.snapshot(), resumed.snapshot(), "stage " + stage);
                }
            }
            try (var reopened = new SqliteStore(file)) {
                assertEquals(reference.snapshot().game().world(), reopened.read(SPACE));
            }
        }
    }
}
