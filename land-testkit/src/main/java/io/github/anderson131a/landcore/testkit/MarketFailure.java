package io.github.anderson131a.landcore.testkit;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.anderson131a.landcore.api.ActorId;
import io.github.anderson131a.landcore.core.AuctionEngine.Settlement;
import io.github.anderson131a.landcore.memory.MemoryStore;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import static io.github.anderson131a.landcore.testkit.Simulation.SPACE;

/** Reproducers for settlement assertions against the synthetic auction fixture. */
public final class MarketFailure {
    private MarketFailure() {}
    private static final ObjectMapper JSON = new ObjectMapper();

    public record Step(int hour, String actor, long price, long quantity) {}
    public enum Metric {
        OWNER_INCOME, UNALLOCATED, ROW_COUNT, BALANCE, RANK, WON, PAID, REFUND;

        private boolean personal() {
            return switch (this) {
                case OWNER_INCOME, UNALLOCATED, ROW_COUNT -> false;
                default -> true;
            };
        }
    }

    public record Trace(int format, int round, String policy, long expected, long actual, List<Step> orders,
                        Metric metric, String actor) {
        public Trace {
            orders = List.copyOf(orders);
            if (format == 1 && metric == null) metric = Metric.OWNER_INCOME;
            if (format != 1 && format != 2 || format == 1 && metric != Metric.OWNER_INCOME
                    || metric == null || metric.personal() != (actor != null) || actual == expected)
                throw new IllegalArgumentException("Invalid trace");
        }

        public Trace(int format, int round, String policy, long expected, long actual, List<Step> orders) {
            this(format, round, policy, expected, actual, orders, Metric.OWNER_INCOME, null);
        }
    }

    // Rank zero means absent. A missing row must never be mistaken for a losing bid with zero won.
    static long measure(Settlement receipt, Simulation sim, Metric metric, String actor) {
        return switch (metric) {
            case OWNER_INCOME -> receipt.ownerIncome();
            case UNALLOCATED -> receipt.unallocated();
            case ROW_COUNT -> receipt.rows().size();
            case BALANCE -> sim.engine.available(SPACE, new ActorId(actor));
            case RANK, WON, PAID, REFUND -> {
                int rank = 0;
                for (var row : receipt.rows()) {
                    rank++;
                    if (!row.actor().value().equals(actor)) continue;
                    yield switch (metric) {
                        case RANK -> rank;
                        case WON -> row.won();
                        case PAID -> row.paid();
                        case REFUND -> row.refund();
                        default -> throw new AssertionError(metric);
                    };
                }
                if (metric != Metric.RANK) throw new IllegalStateException("Missing bidder: " + actor);
                yield 0;
            }
        };
    }

    // Hold the purchase/negotiation prefix fixed. Each trial has independent clocks,
    // receipts and IDs; advancing to the original hours preserves same-second ordering.
    private static final class Prefix {
        final MemoryStore store = new MemoryStore();
        final Simulation.Checkpoint checkpoint;

        Prefix(int round) {
            var sim = new Simulation(store, "replay", false);
            new MarketReplay(sim, round).playTo(5);
            checkpoint = sim.checkpoint();
        }

        long run(List<Step> orders, Metric metric, String actor) {
            var sim = new Simulation(store.fork(SPACE), checkpoint);
            for (var step : orders) {
                sim.advanceTo(step.hour());
                MarketReplay.bid(sim, new MarketReplay.Order(new ActorId(step.actor()), step.price(), step.quantity()));
            }
            sim.advanceTo(192);
            return measure(sim.negotiations.market().auctions(SPACE).getFirst().receipt(), sim, metric, actor);
        }
    }

    static long income(int round, List<Step> steps) { return new Prefix(round).run(steps, Metric.OWNER_INCOME, null); }

    private static Step finalBid(List<Step> orders, Metric metric, String actor) {
        if (metric == null || metric.personal() != (actor != null)) throw new IllegalArgumentException("Invalid subject");
        if (actor == null) return null;
        return orders.reversed().stream().filter(s -> s.actor().equals(actor)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown fixture bidder: " + actor));
    }

    /** Retain the exact observed income, not just any mismatch. Result is one-deletion minimal. */
    public static Trace capture(int round, long expected, Path file) throws IOException {
        return capture(round, Metric.OWNER_INCOME, null, expected, file);
    }

    /** Keep the subject's final bid fixed so a different order cannot stand in for the failure. */
    public static Trace capture(int round, Metric metric, String actor, long expected, Path file) throws IOException {
        var steps = new ArrayList<>(MarketReplay.steps(round));
        var fixed = finalBid(steps, metric, actor);
        var prefix = new Prefix(round);
        long actual = prefix.run(steps, metric, actor);
        if (actual == expected) throw new IllegalArgumentException("No mismatch: " + metric);
        for (int i = 0; i < steps.size();) {
            if (steps.get(i).equals(fixed)) { i++; continue; }
            var removed = steps.remove(i);
            if (prefix.run(steps, metric, actor) == actual) i = 0;
            else steps.add(i++, removed);
        }
        var trace = new Trace(2, round, prefix.checkpoint.marketPolicy().version(), expected, actual, steps, metric, actor);
        Files.write(file, JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(trace), StandardOpenOption.CREATE_NEW);
        return trace;
    }

    public static Trace reproduce(Path file) throws IOException {
        var input = JSON.readTree(file.toFile());
        for (var field : List.of("format", "round", "expected", "actual")) {
            var value = input.required(field);
            if (!value.isIntegralNumber() || !value.canConvertToLong())
                throw new IllegalArgumentException("Invalid trace field: " + field);
        }
        var trace = JSON.treeToValue(input, Trace.class);
        var all = MarketReplay.steps(trace.round());
        var fixed = finalBid(all, trace.metric(), trace.actor());
        if (fixed != null && !trace.orders().contains(fixed)) throw new IllegalArgumentException("Missing final bid");
        var original = all.iterator();
        for (var step : trace.orders()) {
            while (true) {
                if (!original.hasNext()) throw new IllegalArgumentException("Not a fixture subsequence");
                if (original.next().equals(step)) break;
            }
        }
        var prefix = new Prefix(trace.round());
        if (!prefix.checkpoint.marketPolicy().version().equals(trace.policy()))
            throw new IllegalArgumentException("Different market policy");
        if (prefix.run(all, trace.metric(), trace.actor()) != trace.actual())
            throw new IllegalStateException("Original fixture no longer reproduces the failure");
        long result = prefix.run(trace.orders(), trace.metric(), trace.actor());
        if (result != trace.actual()) throw new IllegalStateException("Failure no longer reproduced: " + result);
        return trace;
    }
}
