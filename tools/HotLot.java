import io.github.anderson131a.landcore.api.*;
import io.github.anderson131a.landcore.core.*;
import io.github.anderson131a.landcore.core.PurchaseEngine.*;
import io.github.anderson131a.landcore.domain.Region;
import io.github.anderson131a.landcore.memory.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

/** Same-world concurrent bids, replacements, retries and competing settlement calls. */
public class HotLot {
    static final SpaceId SPACE = new SpaceId("hot");
    static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
    static final ActorId OWNER = new ActorId("seller");
    static final TerritoryId TARGET = new TerritoryId("east");
    static ActorId actor(int n) { return new ActorId("player-" + n); }
    static TerritoryId home(int n) { return new TerritoryId("home-" + n); }
    static RequestId req(String id) { return new RequestId(id); }
    static void check(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }

    static void run(int size) throws Exception {
        var store = new MemoryStore();
        var clock = new MutableClock(START);
        var engine = new PurchaseEngine(store, clock, new SequentialIdSource(), Rules.defaults());
        var opening = new HashMap<ActorId, Long>();
        opening.put(OWNER, 5000L);
        var territories = new ArrayList<Territory>();
        territories.add(Territory.full(TARGET, OWNER, 18, -1, 8, Instant.EPOCH));
        for (int i = 0; i < size; i++) {
            opening.put(actor(i), 5000L);
            territories.add(Territory.full(home(i), actor(i), i == 0 ? 0 : 50 + 16L * i, 0, 5, Instant.EPOCH));
        }
        engine.seed(SPACE, 0, opening, territories);
        var n = engine.negotiations(NegotiationEngine.Policy.defaults(), AuctionEngine.MarketPolicy.showcase());
        var m = n.market();
        var scheduler = n.scheduler();
        var intent = Intent.expand(home(0), 12);
        var q = engine.preview(SPACE, actor(0), intent).quote();
        check(engine.confirm(SPACE, actor(0), req("buy"), intent, q.quoteId(), q.revision()).code()
                == ResultCode.COMMITTED, "purchase");
        check(m.start(SPACE, actor(0), req("offer"), home(0), TARGET, 3, true).code()
                == ResultCode.COMMITTED, "start");
        clock.advance(Duration.ofDays(2));
        check(scheduler.observeThrough(SPACE, OWNER, req("offline"), 1, START.minus(Duration.ofDays(15)),
                clock.instant()).code() == ResultCode.COMMITTED, "evidence");
        scheduler.processDue(SPACE);
        var lot = m.auctions(SPACE).getFirst();
        var times = new long[2 * size];
        try (var pool = Executors.newFixedThreadPool(8)) {
            var gate = new CountDownLatch(1);
            var workers = new ArrayList<Future<?>>();
            for (int index = 0; index < size; index++) {
                int i = index;
                workers.add(pool.submit(() -> {
                    gate.await();
                    for (int phase = 0; phase < 2; phase++) {
                        var request = req("order-" + i + "-" + phase);
                        long price = 4 + i % 7 + phase;
                        long start = System.nanoTime();
                        var result = m.bid(SPACE, actor(i), request, lot.id(), home(i), price, 3);
                        times[2 * i + phase] = System.nanoTime() - start;
                        check(result.code() == ResultCode.COMMITTED, "bid " + result.code());
                        if (phase == 1) check(result.equals(m.bid(SPACE, actor(i), request, lot.id(),
                                home(i), price, 3)), "receipt replay");
                    }
                    return null;
                }));
            }
            long start = System.nanoTime();
            gate.countDown();
            for (var worker : workers) worker.get();
            long ordersMs = (System.nanoTime() - start) / 1_000_000;
            check(m.auction(SPACE, lot.id()).orElseThrow().bids().size() == size, "duplicate bid");
            check(Reconciliation.audit(store.read(SPACE), opening).balanced(), "holds");
            clock.setTo(lot.closesAt());
            check(scheduler.observeThrough(SPACE, OWNER, req("still-away"), 2, lot.openedAt(),
                    clock.instant()).code() == ResultCode.COMMITTED, "close evidence");
            check(m.bid(SPACE, actor(0), req("late"), lot.id(), home(0), 100, 1).code()
                    == ResultCode.AUCTION_CLOSED, "late bid accepted");
            var closeGate = new CyclicBarrier(8);
            var closing = new ArrayList<Future<AuctionEngine.Settlement>>();
            long close = System.nanoTime();
            for (int i = 0; i < 8; i++) closing.add(pool.submit(() -> {
                closeGate.await();
                return m.settle(SPACE, lot.id());
            }));
            var receipt = closing.getFirst().get();
            for (var call : closing) check(receipt != null && receipt.equals(call.get()), "competing settlements");
            long closeUs = (System.nanoTime() - close) / 1000;
            var report = Reconciliation.audit(store.read(SPACE), opening);
            check(report.balanced() && report.held() == 0, "post-settlement balances");
            check(engine.available(SPACE, OWNER) == 5000 + receipt.ownerIncome(), "seller credited twice");
            var union = Region.empty();
            long income = 0;
            check(receipt.rows().size() == size, "missing participant");
            for (var row : receipt.rows()) {
                check(!union.overlaps(row.scope()) && row.paid() + row.refund() == row.held(), "row");
                if (row.won() > 0) union = union.union(row.scope());
                income += row.paid();
            }
            check(income == receipt.ownerIncome() && union.subtract(lot.region()).isEmpty()
                    && union.area() + receipt.unallocated() == 51, "lot");
            Arrays.sort(times);
            System.out.printf(Locale.ROOT, "bidders=%d ordersMs=%d bidUs=%.1f/%.1f/%.1f closeUs=%d income=%d%n",
                    size, ordersMs, times[size]/1e3, times[(int)(size*1.90)]/1e3,
                    times[(int)(size*1.98)]/1e3, closeUs, income);
        }
    }

    static void fragmented() {
        var x = Region.empty();
        var z = Region.empty();
        for (int i = 0; i < 128; i += 2) {
            x = x.union(Region.rectangle(i, 0, i, 126));
            z = z.union(Region.rectangle(0, i, 126, i));
        }
        var grid = x.intersect(z);
        check(grid.rectangles().size() == Region.MAX_FRAGMENTS && grid.area() == 4096, "grid");
        var sample = new long[100];
        for (int i = -20; i < sample.length; i++) {
            long start = System.nanoTime();
            var left = grid.subtract(Region.rectangle(64, 0, 126, 126));
            long elapsed = System.nanoTime() - start;
            check(left.area() == 2048 && left.equals(grid.intersect(Region.rectangle(0, 0, 63, 126))), "difference");
            if (i >= 0) sample[i] = elapsed;
        }
        try {
            grid.union(Region.square(128, 128, 0));
            throw new AssertionError("fragment ceiling ignored");
        } catch (IllegalArgumentException expected) {
            check(grid.area() == 4096 && expected.getMessage().contains("fragment"), "fragment failure");
        }
        Arrays.sort(sample);
        System.out.printf(Locale.ROOT, "fragments=4096 differenceUs=%.1f/%.1f/%.1f%n",
                sample[49]/1e3, sample[94]/1e3, sample[98]/1e3);
    }

    public static void main(String[] args) throws Exception {
        fragmented();
        for (int size : new int[]{10, 100, 1000}) run(size);
        if (Arrays.asList(args).contains("--large")) run(10000);
    }
}
