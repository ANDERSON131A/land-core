import io.github.anderson131a.landcore.api.*;
import io.github.anderson131a.landcore.core.*;
import io.github.anderson131a.landcore.core.PurchaseEngine.*;
import io.github.anderson131a.landcore.sqlite.SqliteStore;
import java.lang.management.ManagementFactory;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Real elapsed time. The rule clock stays fixed; only the load generator uses real time. */
public class LiveRecovery {
    static final SpaceId SPACE = new SpaceId("live");
    static final ActorId BUYER = new ActorId("buyer");
    static final Map<ActorId, Long> OPENING = Map.of(BUYER, 100_000_000L);
    static final long SECOND = 1_000_000_000L;

    static void buy(PurchaseEngine engine, int i) {
        var intent = Intent.create(8L * i, -8, 1);
        var quote = engine.preview(SPACE, BUYER, intent).quote();
        var receipt = engine.confirm(SPACE, BUYER, new RequestId("create-" + i), intent,
                quote.quoteId(), quote.revision());
        if (receipt.code() != ResultCode.COMMITTED || receipt.revision() != i + 1L)
            throw new AssertionError("Lost commit " + i);
    }

    static void run(Path file, int seconds) throws Exception {
        var received = new ArrayList<Event>();
        var reads = new AtomicLong();
        var commits = new AtomicInteger();
        var stopped = new AtomicBoolean();
        int burst = Math.min(seconds / 2, 30);
        int delay = burst / 3;
        long start = System.nanoTime();
        try (var db = new SqliteStore(file)) {
            var engine = new PurchaseEngine(db, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), db, Rules.defaults());
            engine.seed(SPACE, 0, OPENING, List.of());
            var pool = Executors.newScheduledThreadPool(3);
            var writer = pool.submit(() -> {
                while (!stopped.get() && System.nanoTime() - start < burst * SECOND) {
                    buy(engine, commits.get());
                    commits.incrementAndGet();
                }
            });
            var steady = pool.scheduleWithFixedDelay(() -> {
                if (!writer.isDone()) return;
                buy(engine, commits.get());
                commits.incrementAndGet();
            }, burst * 1000L, 500, TimeUnit.MILLISECONDS);
            var reader = pool.scheduleWithFixedDelay(() -> {
                int n = commits.get();
                if (n == 0) return;
                var decision = engine.can(SPACE, BUYER, "BUILD", (reads.get() % n) * 8, -8);
                if (decision != Decision.ALLOW) throw new AssertionError("Missing title");
                reads.incrementAndGet();
            }, 0, 10, TimeUnit.MILLISECONDS);
            long caught = -1, nextReport = 0;
            int caughtAt = 0;
            try {
                long resume = start + delay * SECOND;
                while (System.nanoTime() - start < seconds * SECOND) {
                    if (writer.isDone()) writer.get();
                    if (reader.isDone()) reader.get();
                    if (steady.isDone()) steady.get();
                    long now = System.nanoTime();
                    if (now >= resume) {
                        int count = db.deliver(SPACE, "observer", 32, event -> {
                            if (event.sequence() != received.size() + 1L) throw new AssertionError("Event gap");
                            received.add(event);
                        });
                        if (caught < 0 && !received.isEmpty() && received.size() == engine.events(SPACE).size()) {
                            caught = System.nanoTime() - resume;
                            caughtAt = commits.get();
                            System.out.printf("caughtUpMs=%d atCommit=%d%n", caught / 1_000_000, caughtAt);
                        }
                        if (count == 32) continue;
                    }
                    if (now >= nextReport) {
                        nextReport = now + (now < resume ? delay : 30) * SECOND;
                        System.out.printf("t=%ds commits=%d reads=%d backlog=%d heapMiB=%d bytes=%d%n",
                                (now - start) / SECOND, commits.get(), reads.get(),
                                engine.events(SPACE).size() - received.size(),
                                ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed() >> 20, Files.size(file));
                    }
                    // Pace only the subscriber, never simulate offline days with real sleep.
                    TimeUnit.MILLISECONDS.sleep(25);
                }
            } finally {
                stopped.set(true);
                pool.shutdown();
                if (!pool.awaitTermination(30, TimeUnit.SECONDS)) throw new AssertionError("Workers stuck");
            }
            writer.get();
            for (var task : List.of(reader, steady)) if (!task.isCancelled()) task.get();
            if (caught < 0 || caught >= (burst - delay) * SECOND || commits.get() <= caughtAt)
                throw new AssertionError("Subscriber did not recover during the burst");
        }
        try (var db = new SqliteStore(file)) {
            while (db.deliver(SPACE, "observer", 32, received::add) > 0) { /* final drain */ }
            var world = db.read(SPACE);
            if (!world.events().equals(received) || received.size() != commits.get() * 2
                    || world.territories().size() != commits.get() || world.treasury() != commits.get() * 18L
                    || !Reconciliation.audit(world, OPENING).balanced()) throw new AssertionError("Recovery mismatch");
            System.out.printf("OK seconds=%d commits=%d reads=%d events=%d bytes=%d%n",
                    seconds, commits.get(), reads.get(), received.size(), Files.size(file));
        }
    }

    public static void main(String[] args) throws Exception {
        int seconds = Integer.parseInt(args[0]);
        if (seconds < 12) throw new IllegalArgumentException("Minimum 12 seconds");
        var file = Files.createTempFile("land-soak-", ".db");
        try { run(file, seconds); }
        finally { Files.deleteIfExists(file); }
    }
}
