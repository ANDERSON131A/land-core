import io.github.anderson131a.landcore.domain.*;
import java.util.*;

/** Exploratory single-thread measurements, never a production SLA. Run against stagePortable. */
public class ExploreLoad {
    private static final String SPACE = "valley";
    private static final long SEED = 20261220;

    static String micros(long[] samples) {
        Arrays.sort(samples);
        return String.format(Locale.ROOT, "%.2f/%.2f/%.2f",
                samples[(samples.length - 1) / 2] / 1e3,
                samples[(int) Math.ceil(samples.length * .95) - 1] / 1e3,
                samples[(int) Math.ceil(samples.length * .99) - 1] / 1e3);
    }

    static void spatial(int size) {
        var random = new Random(SEED);
        var regions = new Region[size];
        var index = new WorldIndex<Integer>();
        long start = System.nanoTime();
        for (int i = 0; i < size; i++) {
            var region = Region.square((i % 1000 - 500) * 16L, (i / 1000 - 500) * 16L, 5);
            regions[i] = region;
            index.put(SPACE, i, region);
        }
        long buildMs = (System.nanoTime() - start) / 1_000_000;
        for (int radius : new int[]{0, 24}) {
            long[] fast = new long[5000], scan = new long[32];
            long hits = 0;
            for (int i = -1000; i < fast.length; i++) {
                var query = Region.square(random.nextInt(16000) - 8000,
                        random.nextInt(16 * (size / 1000)) - 8000, radius);
                long t = System.nanoTime();
                var found = index.query(SPACE, query);
                long elapsed = System.nanoTime() - t;
                if (i < 0) continue;
                fast[i] = elapsed;
                hits += found.size();
                if (i < scan.length) {
                    t = System.nanoTime();
                    var reference = new HashSet<Integer>();
                    for (int j = 0; j < size; j++) if (regions[j].overlaps(query)) reference.add(j);
                    scan[i] = System.nanoTime() - t;
                    if (!found.equals(reference)) throw new AssertionError("index mismatch at " + i);
                }
            }
            System.out.printf("n=%d buildMs=%d radius=%d hits=%d indexUs=%s scanUs=%s%n",
                    size, buildMs, radius, hits, micros(fast), micros(scan));
        }
    }

    static void auction(int size) {
        var random = new Random(SEED);
        var bids = new ArrayList<Allocation.Bid>();
        var lot = Region.rectangle(10, -9, 12, 7);
        for (int i = 1; i <= size; i++)
            bids.add(new Allocation.Bid("b" + i, 1 + random.nextInt(10), 1 + random.nextInt(12), i));
        long[] samples = new long[100];
        for (int i = -20; i < samples.length; i++) {
            long start = System.nanoTime();
            var result = Allocation.allocate(lot, bids);
            long elapsed = System.nanoTime() - start;
            if (i >= 0) samples[i] = elapsed;
            var assigned = Region.empty();
            long income = 0;
            for (var row : result.rows()) {
                if (row.paid() + row.refund() != row.bid().held() || row.refund() < 0
                        || assigned.overlaps(row.scope())) throw new AssertionError("invalid allocation");
                if (row.won() > 0) assigned = assigned.union(row.scope());
                income += row.paid();
            }
            if (income != result.income() || !assigned.subtract(lot).isEmpty()
                    || assigned.area() + result.unallocated() != lot.area()) throw new AssertionError("invalid totals");
        }
        System.out.println("bids=" + size + " allocateUs=" + micros(samples));
    }

    public static void main(String[] args) {
        System.out.println("JVM=" + Runtime.version() + " seed=" + SEED);
        for (int n : new int[]{10, 100, 1000, 10000}) auction(n);
        for (int n : new int[]{1000, 10000, 100000, 1000000}) spatial(n);
    }
}
