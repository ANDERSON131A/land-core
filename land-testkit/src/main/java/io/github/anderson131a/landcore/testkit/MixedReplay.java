package io.github.anderson131a.landcore.testkit;

import com.fasterxml.jackson.databind.*;
import io.github.anderson131a.landcore.api.*;
import io.github.anderson131a.landcore.core.PurchaseEngine.*;
import io.github.anderson131a.landcore.core.PurchaseStore;
import io.github.anderson131a.landcore.core.Reconciliation;
import io.github.anderson131a.landcore.domain.Region;
import io.github.anderson131a.landcore.memory.MemoryStore;
import java.io.IOException;
import java.nio.file.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import static io.github.anderson131a.landcore.testkit.Simulation.*;
import static io.github.anderson131a.landcore.testkit.MixedReplay.Kind.*;

/** Single-step, deterministic replay of the three showcase rounds with overlapping obligations. */
public final class MixedReplay {
    private static final ActorId HELPER = new ActorId("Rin");
    private static final ActorId NEIGHBOR = new ActorId("Kuro");
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT);

    public enum Kind { BUY, PROPOSE, GRANT, COUNTER, ACCEPT, REJECT, ADVANCE, EXPAND, OFFER,
                       BID, WITHDRAW, REVOKE, RETURN }
    public record Step(int hour, Kind kind, String actor, long price, long quantity) {}
    public record Script(int format, int round, boolean ownerReturns, List<Step> steps) {
        public Script {
            steps = List.copyOf(steps);
            if (format != 1 || !steps.equals(plan(round, ownerReturns)))
                throw new IllegalArgumentException("Unsupported mixed scenario or changed fixture");
        }
    }
    public record Frame(Step step, Reconciliation.Report audit, long actorHeld, Decision helper,
                        Decision outsideGrant, Decision negotiated, Decision auctionRight, String auction) {}

    /** Paired with the corresponding store snapshot. Never serialize a live engine or connection. */
    public static final class Checkpoint {
        private final Script script;
        private final Simulation.Checkpoint game;
        private final Map<ActorId, Long> opening;
        private final int cursor;
        private final GrantId grant;

        private Checkpoint(MixedReplay replay) {
            script = replay.script;
            game = replay.sim.checkpoint();
            opening = replay.opening;
            cursor = replay.cursor;
            grant = replay.grant;
        }
    }

    private static Step action(int hour, Kind kind, String actor) {
        return new Step(hour, kind, actor, 0, 0);
    }

    private static List<Step> plan(int round, boolean returns) {
        var bids = MarketReplay.steps(round);
        var steps = new ArrayList<Step>();
        steps.add(action(0, BUY, ME.value()));
        steps.add(new Step(0, PROPOSE, NEIGHBOR.value(), 3, 33));
        steps.add(action(1, GRANT, ME.value()));
        steps.add(new Step(6, COUNTER, ME.value(), MarketReplay.SELLER_ASK, 33));
        steps.add(new Step(6, COUNTER, NEIGHBOR.value(), 5, 33));
        steps.add(action(12, round % 2 == 1 ? ACCEPT : REJECT, ME.value()));
        steps.add(action(48, ADVANCE, "clock"));
        steps.add(action(120, EXPAND, ME.value()));
        var opening = MarketReplay.openingBid(round);
        steps.add(new Step(120, OFFER, opening.actor().value(), opening.price(), opening.quantity()));
        steps.add(action(168, ADVANCE, "clock"));
        // Withdraw an initial order before the same bidder replaces it later in the fixture.
        String bidder = bids.get(2).actor();
        for (var bid : bids) {
            if (bid.hour() == 174) steps.add(action(171, WITHDRAW, bidder));
            if (bid.hour() == 178 && returns) steps.add(action(177, REVOKE, ME.value()));
            if (bid.hour() == 182) steps.add(action(180, ADVANCE, "clock"));
            steps.add(new Step(bid.hour(), BID, bid.actor(), bid.price(), bid.quantity()));
        }
        if (returns) steps.add(action(191, RETURN, "Mika"));
        steps.add(action(192, ADVANCE, "clock"));
        return List.copyOf(steps);
    }

    public static Script scenario(int round, boolean returns) {
        return new Script(1, round, returns, plan(round, returns));
    }

    public static void write(Script script, Path file) throws IOException {
        Files.write(file, JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(script), StandardOpenOption.CREATE_NEW);
    }

    public static Script read(Path file) throws IOException {
        return JSON.treeToValue(JsonScenarios.parse(file), Script.class);
    }

    /** Generate a locally replayable set of scripts and per-step accounting reports. */
    public static void main(String[] args) throws IOException {
        if (args.length != 1) throw new IllegalArgumentException("Expected report directory");
        var directory = Files.createDirectories(Path.of(args[0]));
        for (int round = 1; round <= 3; round++) {
            for (boolean returns : new boolean[]{false, true}) {
                var name = "A0" + round + (returns ? "-return" : "-settle");
                var path = directory.resolve(name + ".json");
                write(scenario(round, returns), path);
                var replay = new MixedReplay(new MemoryStore(), read(path));
                var frames = new ArrayList<Frame>();
                while (replay.hasNext()) frames.add(replay.step());
                Files.write(directory.resolve(name + "-frames.json"),
                        JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(frames), StandardOpenOption.CREATE_NEW);
                var last = frames.getLast();
                System.out.printf("%s steps=%d auction=%s held=%d treasury=%d%n",
                        name, frames.size(), last.auction(), last.audit().held(), last.audit().treasury());
            }
        }
    }

    private final PurchaseStore store;
    private final Simulation sim;
    private final MarketReplay market;
    private final Script script;
    private final Map<ActorId, Long> opening;
    private int cursor;
    private GrantId grant;

    public MixedReplay(PurchaseStore store, Script script) {
        this.store = store;
        this.script = Objects.requireNonNull(script);
        sim = new Simulation(store, "replay", false);
        opening = Map.copyOf(store.read(SPACE).balances());
        market = new MarketReplay(sim, script.round());
    }

    private MixedReplay(PurchaseStore store, Checkpoint checkpoint) {
        this.store = store;
        script = checkpoint.script;
        sim = new Simulation(store, checkpoint.game);
        opening = checkpoint.opening;
        market = new MarketReplay(sim, script.round());
        cursor = checkpoint.cursor;
        grant = checkpoint.grant;
    }

    public Checkpoint checkpoint() { return new Checkpoint(this); }
    Simulation.Checkpoint simulationSnapshot() { return sim.checkpoint(); }
    Map<ActorId, Long> openingBalances() { return opening; }
    public static MixedReplay resume(PurchaseStore store, Checkpoint saved) { return new MixedReplay(store, saved); }

    /** Rebuild volatile clock, IDs and grant references without reissuing commands to the durable store. */
    public static MixedReplay recover(PurchaseStore store, Script script) {
        var persisted = store.read(SPACE);
        var scratch = new MemoryStore();
        var candidate = new MixedReplay(scratch, script);
        while (!scratch.read(SPACE).equals(persisted)) {
            if (!candidate.hasNext()) throw new IllegalArgumentException("No matching mixed replay boundary");
            candidate.step();
        }
        return resume(store, candidate.checkpoint());
    }

    public boolean hasNext() { return cursor < script.steps().size(); }
    public Step next() {
        if (!hasNext()) throw new IllegalStateException("End of mixed replay");
        return script.steps().get(cursor);
    }

    /** Advance the trusted virtual clock, execute one action, then reconcile against opening funds. */
    public Frame step() {
        var step = next();
        sim.advanceTo(step.hour());
        var actor = new ActorId(step.actor());
        var negotiations = sim.negotiations;
        var auctions = negotiations.market();
        switch (step.kind()) {
            case BUY -> MarketReplay.purchase(sim, Intent.create(0, 0, 5));
            case PROPOSE -> MarketReplay.incoming(sim);
            case GRANT -> {
                var outcome = negotiations.grant(SPACE, actor, sim.request(), sim.mine().id(), HELPER, "BUILD",
                        Region.rectangle(1, 1, 2, 2), sim.now().plus(180 - step.hour(), ChronoUnit.HOURS));
                MarketReplay.requireSuccess(outcome);
                grant = outcome.grant().id();
            }
            case COUNTER -> market.counter(actor, step.price());
            case ACCEPT, REJECT -> market.acceptOrReject();
            case EXPAND -> MarketReplay.purchase(sim, Intent.expand(sim.mine().id(), 12));
            case OFFER -> MarketReplay.startOffer(sim, step.price(), true);
            case BID -> MarketReplay.bid(sim, new MarketReplay.Order(actor, step.price(), step.quantity()));
            case WITHDRAW -> MarketReplay.requireSuccess(auctions.withdrawBid(SPACE, actor, sim.request(),
                    auctions.auctions(SPACE).getFirst().id()));
            case REVOKE -> MarketReplay.requireSuccess(negotiations.revoke(SPACE, actor, sim.request(), grant));
            case RETURN -> sim.ownerReturns();
            case ADVANCE -> { /* Due work was processed by advanceTo. */ }
        }
        cursor++;
        var result = current();
        if (!result.audit().balanced()) throw new IllegalStateException("Unbalanced at " + cursor + ": " + result);
        return result;
    }

    public Frame current() {
        if (cursor == 0) throw new IllegalStateException("Replay not started");
        var step = script.steps().get(cursor - 1);
        var market = sim.negotiations.market();
        var lots = market.auctions(SPACE);
        return new Frame(step, Reconciliation.audit(store.read(SPACE), opening),
                market.held(SPACE, new ActorId(step.actor())),
                sim.engine.can(SPACE, HELPER, "BUILD", 1, 1),
                sim.engine.can(SPACE, HELPER, "BUILD", 6, 1),
                sim.engine.can(SPACE, NEIGHBOR, "BUILD", -4, 0),
                sim.engine.can(SPACE, ME, "BUILD", 10, -2),
                lots.isEmpty() ? "NONE" : lots.getFirst().status().name());
    }
}
