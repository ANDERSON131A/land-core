package io.github.anderson131a.landcore.sqlite;

import io.github.anderson131a.landcore.core.PurchaseStore;
import io.github.anderson131a.landcore.memory.MemoryStore;
import io.github.anderson131a.landcore.memory.SequentialIdSource;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static io.github.anderson131a.landcore.sqlite.StoreContract.*;
import static org.junit.jupiter.api.Assertions.*;

public class CrashRecoveryTest {
    @TempDir Path dir;

    public static void main(String[] args) {
        try (var db = new SqliteStore(Path.of(args[0]))) {
            var flow = new StoreContract(db, db, T0);
            if (args[1].equals("before")) {
                // Lose the process inside the SQLite transaction after allocating an ID.
                db.transact(SPACE, world -> {
                    db.next("event");
                    Runtime.getRuntime().halt(71);
                    throw new AssertionError();
                });
            }
            flow.begin();
            Runtime.getRuntime().halt(72); // committed, nothing delivered yet
        }
    }

    private void crash(Path file, String phase, int exit) throws Exception {
        var java = Path.of(System.getProperty("java.home"), "bin", "java");
        var child = new ProcessBuilder(java.toString(), "--enable-native-access=ALL-UNNAMED",
                "-cp", System.getProperty("land.crash.classpath"), getClass().getName(),
                file.toString(), phase).inheritIO().start();
        try {
            assertTrue(child.waitFor(30, TimeUnit.SECONDS));
            assertEquals(exit, child.exitValue());
        } finally {
            if (child.isAlive()) child.destroyForcibly();
        }
    }

    @Test void abruptExitBeforeCommitAndBeforeDelivery() throws Exception {
        var file = dir.resolve("crash.db");
        crash(file, "before", 71);
        try (var db = new SqliteStore(file)) {
            assertEquals(PurchaseStore.World.empty(), db.read(SPACE));
        }
        crash(file, "after", 72);
        try (var db = new SqliteStore(file)) {
            var snapshot = db.read(SPACE);
            assertFalse(snapshot.events().isEmpty());
            assertEquals(snapshot.events().size(), db.deliver(SPACE, "audit", 1000, event ->
                    assertEquals(snapshot.events().get(Math.toIntExact(event.sequence() - 1)), event)));
            var saved = snapshot.receipts().get(new PurchaseStore.Key(ME, BUY));
            var mid = new StoreContract(db, db, T0.plus(Duration.ofDays(2)));
            assertEquals(saved.receipt(), mid.engine.confirm(SPACE, ME, BUY, EXPAND,
                    saved.command().quote(), saved.command().expectedRevision()));
            mid.bid();
            new StoreContract(db, db, T0.plus(Duration.ofDays(3))).advance();
            assertEquals(StoreContract.run(new MemoryStore(), new SequentialIdSource()), db.read(SPACE));
        }
    }
}
