import io.github.anderson131a.landcore.core.PurchaseStore;
import io.github.anderson131a.landcore.sqlite.SqliteStore;
import java.nio.file.*;
import java.util.*;

/** MixedLoad with real SQLite commits, followed by an offline subscriber catching up. */
public class SqliteLoad {
    private static void run(int threads, int ms) throws Exception {
        var dir = Files.createTempDirectory("land-sqlite-load-");
        var file = dir.resolve("load.db");
        try {
            PurchaseStore.World before;
            try (var db = new SqliteStore(file)) {
                MixedLoad.run(threads, ms, db, db);
                before = db.read(MixedLoad.SPACE);
            }
            var expected = before.events();
            if (expected.isEmpty()) throw new AssertionError("No committed events");
            long start = System.nanoTime();
            try (var db = new SqliteStore(file)) {
                if (!before.equals(db.read(MixedLoad.SPACE))) throw new AssertionError("State changed on restart");
                long restored = System.nanoTime();
                int[] delivered = {0};
                while (db.deliver(MixedLoad.SPACE, "catch-up", 32, event -> {
                    if (!expected.get(delivered[0]++).equals(event)) throw new AssertionError("Out of order");
                }) > 0) {
                    if (delivered[0] > expected.size()) throw new AssertionError("Repeated delivery");
                }
                if (delivered[0] != expected.size()) throw new AssertionError("Delivery gap");
                System.out.printf(Locale.ROOT, "bytes=%d reopenCheckMs=%.2f backlog=%d drainMs=%.2f%n",
                        Files.size(file), (restored - start) / 1e6, delivered[0], (System.nanoTime() - restored) / 1e6);
            }
            try (var db = new SqliteStore(file)) {
                db.deliver(MixedLoad.SPACE, "catch-up", 1, e -> { throw new AssertionError("Lost cursor"); });
            }
        } finally {
            Files.deleteIfExists(file);
            Files.deleteIfExists(dir);
        }
    }

    public static void main(String[] args) throws Exception {
        System.out.println("SQLite mode=" + MixedLoad.MODE);
        run(4, 700);
        for (int threads : new int[]{1, 4, 8})
            for (int i = 0; i < 3; i++) run(threads, 1000);
    }
}
