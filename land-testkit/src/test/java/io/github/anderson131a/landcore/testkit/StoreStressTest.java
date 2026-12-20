package io.github.anderson131a.landcore.testkit;

import io.github.anderson131a.landcore.core.AuctionEngine.Status;
import io.github.anderson131a.landcore.core.PurchaseEngine.Event;
import io.github.anderson131a.landcore.core.PurchaseStore;
import io.github.anderson131a.landcore.core.Reconciliation;
import io.github.anderson131a.landcore.memory.MemoryStore;
import io.github.anderson131a.landcore.sqlite.SqliteStore;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static io.github.anderson131a.landcore.testkit.Simulation.SPACE;
import static org.junit.jupiter.api.Assertions.*;

class StoreStressTest {
    private static final String SUBSCRIBER = "cross-store";
    private long orders, delivered, repeated;

    @Test void randomOrdersReopenAndRetryTerminalWrite(@TempDir Path directory) throws Exception {
        int rounds = Integer.parseInt(System.getProperty("stress.rounds", "6"));
        long first = Long.parseLong(System.getProperty("stress.seed", "808"));
        assertTrue(rounds > 0);
        var oracle = new MixedStress();
        var prefixes = new HashMap<Integer, Path>();
        int cancelled = 0;
        for (int i = 0; i < rounds; i++) {
            long seed = Math.addExact(first, i);
            int round = Math.floorMod(seed, 3) + 1;
            if ((seed & 1) != 0) cancelled++;
            var path = directory.resolve("trial-" + seed + ".db");
            try {
                assertNull(oracle.check(seed, MixedStress.generate(seed), null));
                if (!prefixes.containsKey(round)) {
                    var prefix = directory.resolve("prefix-" + round + ".db");
                    try (var db = new SqliteStore(prefix)) { openAuction(db, round); }
                    prefixes.put(round, prefix);
                }
                Files.copy(prefixes.get(round), path);
                exercise(path, seed, round);
                Files.delete(path);
            } catch (Exception | AssertionError failure) {
                throw new AssertionError("Reproduce with -Pseed=" + seed + " -Prounds=1", failure);
            }
        }
        System.out.printf("seed=%d rounds=%d orders=%d settled=%d cancelled=%d rollbacks=%d events=%d ackFailures=%d repeated=%d%n",
                first, rounds, orders, rounds - cancelled, cancelled, rounds, delivered, rounds, repeated);
    }

    private static MixedReplay openAuction(PurchaseStore store, int round) {
        var replay = new MixedReplay(store, MixedReplay.scenario(round, false));
        while (replay.next().hour() <= 168) replay.step();
        return replay;
    }

    private void exercise(Path path, long seed, int round) throws Exception {
        var memory = new MemoryStore();
        var replay = openAuction(memory, round);
        var initial = replay.simulationSnapshot();
        var reference = new Simulation(memory, initial);
        var inputs = MixedStress.generate(seed);
        var received = new ArrayList<Event>();
        boolean returns = (seed & 1) != 0;
        var opening = replay.openingBalances();
        Simulation.Checkpoint saved = initial;
        // Reopen at a seed-dependent order boundary and continue with the disk simulation's own state.
        int split = 1 + Math.floorMod(seed, inputs.size() - 1);
        for (var batch : List.of(inputs.subList(0, split), inputs.subList(split, inputs.size()))) {
            try (var db = new SqliteStore(path)) {
                var disk = new Simulation(db, saved);
                for (var order : batch) {
                    reference.advanceTo(order.hour());
                    disk.advanceTo(order.hour());
                    assertEquals(MixedStress.execute(reference, order), MixedStress.execute(disk, order), order.toString());
                    assertEquals(reference.checkpoint(), disk.checkpoint(), order.toString());
                    assertTrue(Reconciliation.audit(db.read(SPACE), opening).balanced());
                    orders++;
                }
                saved = disk.checkpoint();
                db.deliver(SPACE, SUBSCRIBER, 7, received::add);
            }
        }

        try (var db = new SqliteStore(path)) {
            var disk = new Simulation(db, saved);
            prepare(reference, returns);
            prepare(disk, returns);
            saved = disk.checkpoint();
            assertEquals(reference.checkpoint(), saved);
            assertEquals(Status.OPEN, status(disk));
            drain(db, received);
            assertEquals(saved.world().events(), received);
            finish(reference, returns);
            assertEquals(returns ? Status.CANCELLED : Status.SETTLED, status(reference));
            trigger(path, "worlds", true);
            var failure = assertThrows(IllegalStateException.class, () -> finish(disk, returns));
            assertInstanceOf(SQLException.class, failure.getCause());
            assertTrue(failure.getCause().getMessage().contains("injected terminal failure"));
            assertEquals(saved.world(), db.read(SPACE));
            assertEquals(0, db.deliver(SPACE, SUBSCRIBER, 7, received::add));
        }
        trigger(path, "worlds", false);
        var unconfirmed = new ArrayList<Event>();
        try (var db = new SqliteStore(path)) {
            var retry = new Simulation(db, saved);
            finish(retry, returns);
            assertEquals(reference.checkpoint(), retry.checkpoint());
            assertTrue(Reconciliation.audit(db.read(SPACE), opening).balanced());
            trigger(path, "delivery", true);
            var failure = assertThrows(IllegalStateException.class,
                    () -> db.deliver(SPACE, SUBSCRIBER, 3, unconfirmed::add));
            assertInstanceOf(SQLException.class, failure.getCause());
            assertTrue(failure.getCause().getMessage().contains("injected terminal failure"));
            assertFalse(unconfirmed.isEmpty());
            assertEquals(memory.read(SPACE), db.read(SPACE));
        }
        trigger(path, "delivery", false);
        try (var db = new SqliteStore(path)) {
            assertEquals(memory.read(SPACE), db.read(SPACE));
            var replayed = new ArrayList<Event>();
            assertEquals(unconfirmed.size(), db.deliver(SPACE, SUBSCRIBER, 3, replayed::add));
            assertEquals(unconfirmed, replayed);
            repeated += replayed.size();
            received.addAll(unconfirmed);
            received.addAll(replayed);
            drain(db, received);
            var unique = new LinkedHashMap<String, Event>();
            for (var event : received) {
                var prior = unique.putIfAbsent(event.eventId(), event);
                if (prior != null) assertEquals(prior, event);
            }
            assertEquals(replayed.size(), received.size() - unique.size());
            assertEquals(memory.read(SPACE).events(), List.copyOf(unique.values()));
            assertEquals(0, db.deliver(SPACE, SUBSCRIBER, 7, received::add));
            delivered += unique.size();
        }
    }

    private static void prepare(Simulation sim, boolean returns) {
        sim.advanceTo(191);
        if (!returns) sim.advanceReplayHourBeforeDue();
    }

    private static void finish(Simulation sim, boolean returns) {
        if (returns) sim.ownerReturns();
        else sim.negotiations.scheduler().processDue(SPACE);
    }

    private static Status status(Simulation sim) {
        return sim.negotiations.market().auctions(SPACE).getFirst().status();
    }

    private static void trigger(Path path, String table, boolean install) throws SQLException {
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + path.toAbsolutePath());
             var statement = connection.createStatement()) {
            statement.execute(install ? """
                    CREATE TRIGGER abort_terminal AFTER UPDATE ON %s
                    BEGIN SELECT RAISE(ABORT, 'injected terminal failure'); END
                    """.formatted(table) : "DROP TRIGGER abort_terminal");
        }
    }

    private static void drain(SqliteStore db, List<Event> received) {
        while (db.deliver(SPACE, SUBSCRIBER, 32, received::add) > 0) { /* next page */ }
    }
}
