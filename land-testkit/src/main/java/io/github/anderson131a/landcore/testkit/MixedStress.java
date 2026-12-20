package io.github.anderson131a.landcore.testkit;

import com.fasterxml.jackson.databind.*;
import io.github.anderson131a.landcore.api.*;
import io.github.anderson131a.landcore.core.AuctionEngine.Status;
import io.github.anderson131a.landcore.core.NegotiationEngine.Outcome;
import io.github.anderson131a.landcore.core.PurchaseEngine.Decision;
import io.github.anderson131a.landcore.core.Reconciliation;
import io.github.anderson131a.landcore.memory.MemoryStore;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import static io.github.anderson131a.landcore.api.ResultCode.*;
import static io.github.anderson131a.landcore.testkit.Simulation.*;

/** Seeded auction suffixes on independent forks of the mixed purchase/negotiation/grant prefix. */
public final class MixedStress {
    private static final List<String> PLAYERS = List.of("me", "Rin", "Yuki", "Nao");
    // Enumerate the fixture directly in z/x order, independently of Region.slice.
    private static final List<PermissionBatch.Point> CELLS = java.util.stream.IntStream.range(0, 51)
            .mapToObj(i -> new PermissionBatch.Point(10 + i % 3, -9 + i / 3)).toList();
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT);
    private final Map<Integer, Prefix> prefixes = new HashMap<>();

    public record Order(int index, int hour, String actor, int price, int quantity) {
        long cost() { return Math.multiplyExact((long) price, quantity); }
    }
    public record Difference(int index, String subject, String field, String expected, String actual) {}
    public record Trace(int format, long seed, Long expectedIncome, List<Order> original,
                        List<Order> reduced, Difference failure) {
        public Trace {
            original = List.copyOf(original);
            reduced = List.copyOf(reduced);
            Objects.requireNonNull(failure);
        }
    }
    public record Stats(long orders, long settled, long cancelled, long rejected, long withdrawn, long replaced,
                        long partial, long tiedOrders) {}
    private static final class Counts {
        long orders, settled, cancelled, rejected, withdrawn, replaced, partial, tiedOrders;
        Stats snapshot() {
            return new Stats(orders, settled, cancelled, rejected, withdrawn, replaced, partial, tiedOrders);
        }
    }

    private static final class Prefix {
        final MemoryStore store = new MemoryStore();
        final Simulation.Checkpoint snapshot;
        final Map<ActorId, Long> opening;

        Prefix(int round) {
            var replay = new MixedReplay(store, MixedReplay.scenario(round, false));
            opening = store.read(SPACE).balances();
            while (replay.next().hour() <= 168) replay.step();
            snapshot = replay.simulationSnapshot();
        }
    }

    // Zero quantity denotes withdrawal. Include deliberately unaffordable and below-floor replacements.
    static List<Order> generate(long seed) {
        var rng = new Random(seed);
        var orders = new ArrayList<Order>();
        int count = 12 + rng.nextInt(21);
        for (int i = 0; i < count; i++) {
            var actor = PLAYERS.get(rng.nextInt(PLAYERS.size()));
            int kind = rng.nextInt(10);
            int price = kind < 3 ? 0 : kind == 3 ? 5001 : 1 + rng.nextInt(8);
            int quantity = kind < 2 ? 0 : 1 + rng.nextInt(51);
            orders.add(new Order(i, 169 + i * 22 / count, actor, price, quantity));
        }
        return List.copyOf(orders);
    }

    private static final class Mismatch extends RuntimeException {
        final Difference difference;
        Mismatch(Difference difference) { this.difference = difference; }
    }

    private static void compare(int at, String who, String field, Object expected, Object actual) {
        if (!Objects.equals(expected, actual))
            throw new Mismatch(new Difference(at, who, field, String.valueOf(expected), String.valueOf(actual)));
    }

    // This reference book uses insertion order and a stable sort, not the production allocator.
    private static final class Model {
        final LinkedHashMap<String, Order> active = new LinkedHashMap<>();
        final Map<String, Long> funds = new TreeMap<>();
        final Counts counts;
        final boolean accepted;

        Model(int round, Counts counts) {
            this.counts = counts;
            accepted = round != 2;
            for (var player : PLAYERS) funds.put(player, 5000L);
            funds.put("me", 5000L - 242 - 906 + (accepted ? 165 : 0));
            active.put("me", new Order(-1, 168, "me", 3, 51));
        }

        ResultCode apply(Order order) {
            counts.orders++;
            if (order.quantity() == 0) {
                if (active.remove(order.actor()) == null) return INVALID_TRANSITION;
                counts.withdrawn++;
            } else {
                if (order.price() < 1) return BID_BELOW_FLOOR;
                if (order.cost() > funds.get(order.actor())) return INSUFFICIENT_FUNDS;
                if (active.remove(order.actor()) != null) counts.replaced++;
                if (active.values().stream().anyMatch(bid -> bid.price() == order.price())) counts.tiedOrders++;
                active.put(order.actor(), order);
            }
            return COMMITTED;
        }

        void verify(Simulation sim, int at, Status status, Long expectedIncome) {
            var market = sim.negotiations.market();
            var lot = market.auctions(SPACE).getFirst();
            compare(at, "lot", "status", status, lot.status());
            var ranked = new ArrayList<>(active.values());
            ranked.sort(Comparator.comparingInt(Order::price).reversed());
            if (status == Status.CANCELLED) ranked.clear();
            var rows = market.standing(SPACE, lot.id());
            compare(at, "lot", "rows", ranked.size(), rows.size());
            long income = 0, remaining = CELLS.size();
            var winners = new String[CELLS.size()];
            var debits = new HashMap<String, Long>();
            for (int i = 0; i < ranked.size(); i++) {
                var bid = ranked.get(i);
                var row = rows.get(i);
                var who = bid.actor();
                long won = Math.min(remaining, bid.quantity());
                long paid = Math.multiplyExact(won, bid.price());
                compare(at, who, "rank-" + i, who, row.actor().value());
                compare(at, who, "price", (long) bid.price(), row.unitPrice());
                compare(at, who, "quantity", (long) bid.quantity(), row.quantity());
                compare(at, who, "won", won, row.won());
                compare(at, who, "paid", paid, row.paid());
                compare(at, who, "refund", bid.cost() - paid, row.refund());
                int offset = CELLS.size() - Math.toIntExact(remaining);
                compare(at, who, "offset", (long) offset, row.offset());
                compare(at, who, "scopeArea", won, row.scope().area());
                if (status == Status.SETTLED) {
                    for (int j = offset; j < offset + won; j++) {
                        var cell = CELLS.get(j);
                        compare(at, who, "scope-" + j, true, row.scope().contains(cell.x(), cell.z()));
                        winners[j] = who;
                    }
                }
                if (status == Status.SETTLED && won > 0 && won < bid.quantity()) counts.partial++;
                debits.put(who, status == Status.OPEN ? bid.cost() : paid);
                income = Math.addExact(income, paid);
                remaining -= won;
            }
            for (var who : PLAYERS) {
                var actor = new ActorId(who);
                long debit = debits.getOrDefault(who, 0L);
                compare(at, who, "held", status == Status.OPEN ? debit : 0L, market.held(SPACE, actor));
                compare(at, who, "available", funds.get(who) - debit, sim.engine.available(SPACE, actor));
            }
            if (status == Status.SETTLED) {
                compare(at, "lot", "receipt", true, lot.receipt() != null);
                compare(at, "lot", "unallocated", remaining, lot.receipt().unallocated());
                compare(at, "Mika", "income", income, lot.receipt().ownerIncome());
                if (expectedIncome != null) compare(at, "Mika", "fixtureIncome", expectedIncome, lot.receipt().ownerIncome());
            } else compare(at, "lot", "receipt", false, lot.receipt() != null);
            compare(at, "Mika", "available", 5000L + (status == Status.SETTLED ? income : 0),
                    sim.engine.available(SPACE, new ActorId("Mika")));
            compare(at, "Rin", "temporaryGrant", sim.hour() < 180 ? Decision.ALLOW : Decision.DENY,
                    sim.engine.can(SPACE, new ActorId("Rin"), "BUILD", 1, 1));
            compare(at, "Kuro", "negotiatedGrant", accepted ? Decision.ALLOW : Decision.DENY,
                    sim.engine.can(SPACE, new ActorId("Kuro"), "BUILD", -4, 0));
            if (status != Status.OPEN) verifyPermissions(sim, at, winners);
        }

        private void verifyPermissions(Simulation sim, int at, String[] winners) {
            for (var who : List.of("me", "Rin", "Yuki", "Nao", "Mika")) {
                var actor = new ActorId(who);
                for (var action : List.of("BUILD", "DESTROY", "OPEN_CONTAINER")) {
                    var decisions = sim.engine.canBatch(SPACE, actor, action, CELLS, 0).decisions();
                    for (int j = 0; j < CELLS.size(); j++) {
                        boolean allowed = who.equals("Mika") || action.equals("BUILD") && who.equals(winners[j]);
                        var expected = allowed ? Decision.ALLOW : Decision.DENY;
                        if (decisions.get(j) != expected)
                            compare(at, who, action + "-" + CELLS.get(j), expected, decisions.get(j));
                    }
                }
            }
        }
    }

    static Outcome execute(Simulation sim, Order order) {
        var market = sim.negotiations.market();
        var id = market.auctions(SPACE).getFirst().id();
        var actor = new ActorId(order.actor());
        return order.quantity() == 0 ? market.withdrawBid(SPACE, actor, sim.request(), id)
                : market.bid(SPACE, actor, sim.request(), id, MarketReplay.source(sim, actor),
                        order.price(), order.quantity());
    }

    Difference check(long seed, List<Order> orders, Long expectedIncome) {
        return check(seed, orders, expectedIncome, new Counts());
    }

    private Difference check(long seed, List<Order> orders, Long expectedIncome, Counts counts) {
        int round = Math.floorMod(seed, 3) + 1;
        boolean returns = (seed & 1) != 0;
        var prefix = prefixes.computeIfAbsent(round, Prefix::new);
        var store = prefix.store.fork(SPACE);
        var sim = new Simulation(store, prefix.snapshot);
        var model = new Model(round, counts);
        try {
            model.verify(sim, -1, Status.OPEN, null);
            for (var order : orders) {
                sim.advanceTo(order.hour());
                var before = store.read(SPACE);
                var result = execute(sim, order);
                var expected = model.apply(order);
                compare(order.index(), order.actor(), "code", expected, result.code());
                var after = store.read(SPACE);
                if (expected != COMMITTED) {
                    counts.rejected++;
                    compare(order.index(), order.actor(), "unchanged", true, before.equals(after));
                }
                model.verify(sim, order.index(), Status.OPEN, null);
                compare(order.index(), "ledger", "balanced", true, Reconciliation.audit(after, prefix.opening).balanced());
            }
            if (returns) {
                sim.advanceTo(191);
                sim.ownerReturns();
                counts.cancelled++;
            } else counts.settled++;
            sim.advanceTo(192);
            model.verify(sim, -2, returns ? Status.CANCELLED : Status.SETTLED, expectedIncome);
            compare(-2, "ledger", "balanced", true, Reconciliation.audit(store.read(SPACE), prefix.opening).balanced());
            return null;
        } catch (Mismatch mismatch) {
            return mismatch.difference;
        }
    }

    private Trace capture(long seed, Long expectedIncome, Difference failure, Path file) throws IOException {
        var original = generate(seed);
        var reduced = new ArrayList<>(original);
        for (int i = 0; i < reduced.size();) {
            var removed = reduced.remove(i);
            if (failure.equals(check(seed, reduced, expectedIncome))) i = 0;
            else reduced.add(i++, removed);
        }
        var trace = new Trace(1, seed, expectedIncome, original, reduced, failure);
        Files.write(file, JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(trace), StandardOpenOption.CREATE_NEW);
        return trace;
    }

    /** Optional historical owner-income assertion, in addition to the independent allocation checks. */
    public Trace captureIncome(long seed, long expected, Path file) throws IOException {
        if ((seed & 1) != 0) throw new IllegalArgumentException("Cancelled auction");
        var failure = check(seed, generate(seed), expected);
        if (failure == null) throw new IllegalArgumentException("No discrepancy");
        return capture(seed, expected, failure, file);
    }

    public Trace reproduce(Path file) throws IOException {
        var trace = JSON.treeToValue(JsonScenarios.parse(file), Trace.class);
        if (trace.format() != 1 || !generate(trace.seed()).equals(trace.original())
                || trace.expectedIncome() != null && (trace.seed() & 1) != 0)
            throw new IllegalArgumentException("Different generator or seed");
        int previous = -1;
        for (var order : trace.reduced()) {
            if (order.index() <= previous || order.index() >= trace.original().size()
                    || !trace.original().get(order.index()).equals(order)) throw new IllegalArgumentException("Invalid reduction");
            previous = order.index();
        }
        for (var sequence : List.of(trace.original(), trace.reduced()))
            if (!trace.failure().equals(check(trace.seed(), sequence, trace.expectedIncome())))
                throw new IllegalStateException("Failure no longer reproduced");
        return trace;
    }

    public Stats run(long seed, int rounds, Path directory) throws IOException {
        if (rounds < 1) throw new IllegalArgumentException("rounds");
        var counts = new Counts();
        for (int i = 0; i < rounds; i++) {
            long current = Math.addExact(seed, i);
            var failure = check(current, generate(current), null, counts);
            if (failure == null) continue;
            var file = Files.createDirectories(directory).resolve("mixed-" + current + "-" + UUID.randomUUID() + ".json");
            capture(current, null, failure, file);
            throw new IllegalStateException(failure + " replay: " + file);
        }
        return counts.snapshot();
    }

    public static void main(String[] args) throws IOException {
        if (args.length == 1) {
            var trace = new MixedStress().reproduce(Path.of(args[0]));
            System.out.printf("Reproduced seed=%d orders=%d reduced=%d %s%n",
                    trace.seed(), trace.original().size(), trace.reduced().size(), trace.failure());
            return;
        }
        long seed = Long.parseLong(args[0]);
        int rounds = Integer.parseInt(args[1]);
        var stats = new MixedStress().run(seed, rounds, Path.of(args[2]));
        System.out.printf("seed=%d rounds=%d %s%n", seed, rounds, stats);
    }
}
