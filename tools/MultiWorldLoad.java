import io.github.anderson131a.landcore.api.*;
import io.github.anderson131a.landcore.core.PurchaseEngine;
import io.github.anderson131a.landcore.core.PurchaseEngine.*;
import io.github.anderson131a.landcore.memory.*;
import java.time.Instant;
import java.util.*;

/** Alternate identical coordinates with opposite permissions on two stable snapshots. */
public class MultiWorldLoad {
    public static void main(String[] args) {
        var engine = new PurchaseEngine(new MemoryStore(), new MutableClock(Instant.EPOCH),
                new SequentialIdSource(), Rules.defaults());
        var spaces = List.of(new SpaceId("north"), new SpaceId("south"));
        var actor = new ActorId("north-owner");
        int size = 2_000;
        for (var space : spaces) {
            var owner = new ActorId(space.value() + "-owner");
            var land = new ArrayList<Territory>();
            for (int i = 0; i < size; i++) {
                land.add(Territory.full(new TerritoryId("t-" + i), owner, i * 16L, 0, 3, Instant.EPOCH));
            }
            engine.seed(space, 0, Map.of(), land);
        }
        var random = new Random(20261220);
        var samples = new long[4_000];
        long x = 0;
        for (int i = -1_000; i < samples.length; i++) {
            if ((i & 1) == 0) x = random.nextInt(size) * 16L;
            var space = spaces.get(i & 1);
            long start = System.nanoTime();
            var decision = engine.can(space, actor, "DESTROY", x, 0);
            long elapsed = System.nanoTime() - start;
            if (decision != ((i & 1) == 0 ? Decision.ALLOW : Decision.DENY))
                throw new AssertionError(space + " x=" + x + " decision=" + decision);
            if (i >= 0) samples[i] = elapsed;
        }
        Arrays.sort(samples);
        System.out.printf(Locale.ROOT, "perSpace=%d checks=%d totalMs=%.3f p50/p95/p99 us=%.2f/%.2f/%.2f%n",
                size, samples.length, Arrays.stream(samples).sum() / 1e6,
                samples[samples.length / 2 - 1] / 1e3, samples[samples.length * 95 / 100 - 1] / 1e3,
                samples[samples.length * 99 / 100 - 1] / 1e3);
    }
}
