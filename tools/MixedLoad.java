import io.github.anderson131a.landcore.api.*;
import io.github.anderson131a.landcore.core.*;
import io.github.anderson131a.landcore.core.PurchaseEngine.*;
import io.github.anderson131a.landcore.memory.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.LongStream;

/** Fixed-duration, shared-world contention probe. Not part of the regular build. */
public class MixedLoad {
    static final SpaceId SPACE = new SpaceId("load");
    static final ActorId OWNER = new ActorId("owner");
    static final int INITIAL = 1000;
    static final long SEED = 20261220;
    static final RevisionMode MODE = RevisionMode.valueOf(System.getProperty("land.revision", "STRICT"));
    static final class Sample {
        final LongStream.Builder times = LongStream.builder();
        int commits, stale;
    }

    static Sample exercise(PurchaseEngine engine, int worker, int threads,
                           CyclicBarrier barrier, AtomicLong start, long duration) throws Exception {
        var rng = new Random(SEED + worker);
        var actor = new ActorId("buyer-" + worker);
        var sample = new Sample();
        barrier.await();
        long batch = 0;
        do {
            for (int i = 0; i < 45; i++) {
                int target = rng.nextInt(INITIAL);
                long t = System.nanoTime();
                var decision = engine.can(SPACE, actor, "BUILD", target * 16L, 0);
                sample.times.add(System.nanoTime() - t);
                if (decision != Decision.DENY) throw new AssertionError("owner protection lost");
            }
            long id = batch++ * threads + worker;
            var intent = Intent.create(id * 16, 128, 3);
            Quote quote = null;
            for (int i = 0; i < 4; i++) {
                long t = System.nanoTime();
                var preview = engine.preview(SPACE, actor, intent);
                sample.times.add(System.nanoTime() - t);
                if (preview.code() != ResultCode.AVAILABLE) throw new AssertionError(preview.code());
                quote = preview.quote();
            }
            long t = System.nanoTime();
            var receipt = engine.confirm(SPACE, actor, new RequestId("buy-" + id), intent,
                    quote.quoteId(), quote.revision());
            sample.times.add(System.nanoTime() - t);
            switch (receipt.code()) {
                case COMMITTED -> sample.commits++;
                case STALE_REVISION -> sample.stale++;
                default -> throw new AssertionError(receipt.code());
            }
        } while (System.nanoTime() - start.get() < duration);
        return sample;
    }

    static void run(int threads, int ms) throws Exception {
        run(threads, ms, new MemoryStore(), new SequentialIdSource());
    }

    static void run(int threads, int ms, PurchaseStore store, IdSource ids) throws Exception {
        var engine = new PurchaseEngine(store, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), ids, Rules.defaults(), MODE);
        var opening = new HashMap<ActorId, Long>();
        for (int i = 0; i < threads; i++) opening.put(new ActorId("buyer-" + i), 100_000_000L);
        var initial = new ArrayList<Territory>();
        for (int i = 0; i < INITIAL; i++)
            initial.add(Territory.full(new TerritoryId("t-" + i), OWNER, 16L * i, 0, 3, Instant.EPOCH));
        engine.seed(SPACE, 0, opening, initial);
        var start = new AtomicLong();
        var barrier = new CyclicBarrier(threads, () -> start.set(System.nanoTime()));
        var samples = new ArrayList<Sample>();
        try (var pool = Executors.newFixedThreadPool(threads)) {
            var tasks = new ArrayList<Future<Sample>>();
            for (int i = 0; i < threads; i++) {
                int worker = i;
                tasks.add(pool.submit(() -> exercise(engine, worker, threads, barrier, start, ms * 1_000_000L)));
            }
            for (var task : tasks) samples.add(task.get());
        }
        long elapsed = System.nanoTime() - start.get();
        var world = store.read(SPACE);
        int commits = samples.stream().mapToInt(s -> s.commits).sum();
        int stale = samples.stream().mapToInt(s -> s.stale).sum();
        if (MODE == RevisionMode.RECHECK_FREE_CREATION && stale != 0)
            throw new AssertionError("Unrelated writes invalidated a free creation");
        if (!Reconciliation.audit(world, opening).balanced() || world.revision() != commits
                || world.territories().size() != INITIAL + commits || world.treasury() != commits * 98L
                || world.receipts().size() != commits) throw new AssertionError("ledger drift");
        var positions = new HashSet<String>();
        for (var territory : world.territories().values()) {
            if (territory.x() % 16 != 0 || (territory.z() != 0 && territory.z() != 128)
                    || territory.radius() != 3 || territory.owned().area() != 49
                    || !positions.add(territory.x() + ":" + territory.z())) throw new AssertionError("overlap");
        }
        var times = samples.stream().flatMapToLong(s -> s.times.build()).sorted().toArray();
        System.out.printf(Locale.ROOT, "threads=%d ms=%d ops/s=%.0f p50/95/99_us=%.2f/%.2f/%.2f committed=%d stale=%d%n",
                threads, ms, times.length * 1e9 / elapsed, times[times.length/2]/1e3,
                times[(int)(times.length*.95)]/1e3, times[(int)(times.length*.99)]/1e3, commits, stale);
    }

    public static void main(String[] args) throws Exception {
        System.out.println("mode=" + MODE);
        run(4, 700);
        for (int threads : new int[]{1, 4, 8})
            for (int round = 0; round < 3; round++) run(threads, 1000);
    }
}
