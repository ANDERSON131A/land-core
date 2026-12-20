package io.github.anderson131a.landcore.testkit;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.anderson131a.landcore.api.*;
import io.github.anderson131a.landcore.core.AuctionEngine;
import io.github.anderson131a.landcore.core.NegotiationEngine.*;
import io.github.anderson131a.landcore.core.PurchaseEngine.Intent;
import io.github.anderson131a.landcore.core.PurchaseStore;
import io.github.anderson131a.landcore.domain.Region;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.temporal.ChronoUnit;
import java.util.*;
import static io.github.anderson131a.landcore.testkit.Simulation.*;

/** Replay drives public commands at absolute times. Only the input steps are read from the fixture. */
public final class MarketReplay {
    record Order(ActorId actor, long price, long quantity) {}
    private static final ActorId KURO = new ActorId("Kuro");
    private static final ActorId MIKA = new ActorId("Mika");
    public static final long SELLER_ASK = 8;
    private static final List<List<Order>> ROUNDS = loadOrders();
    private final Simulation sim;
    private final AuctionEngine market;
    private final List<Order> orders;
    private final int round;
    private int stage;
    private boolean answered;

    public MarketReplay(Simulation sim, int round) {
        this.sim = sim;
        this.round = round;
        this.market = sim.negotiations.market();
        orders = ROUNDS.get((round - 1) % ROUNDS.size());
    }

    record Snapshot(Simulation.Checkpoint game, int round, int stage, boolean answered) {}
    Snapshot snapshot() { return new Snapshot(sim.checkpoint(), round, stage, answered); }
    MarketReplay(PurchaseStore store, Snapshot snapshot) {
        this(new Simulation(store, snapshot.game()), snapshot.round());
        stage = snapshot.stage();
        answered = snapshot.answered();
    }

    private static List<List<Order>> loadOrders() {
        try (var in = MarketReplay.class.getResourceAsStream("/scenarios/auction.json")) {
            var rounds = new ArrayList<List<Order>>();
            for (var scenario : new ObjectMapper().readTree(in).required("cases")) {
                if (!Set.of("A01", "A02", "A03").contains(scenario.required("id").asText())) continue;
                var orders = new ArrayList<Order>();
                for (var row : scenario.required("steps")) {
                    orders.add(new Order(new ActorId(row.get(1).textValue()), row.get(2).longValue(), row.get(3).longValue()));
                }
                rounds.add(List.copyOf(orders));
            }
            return List.copyOf(rounds);
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    static TerritoryId source(Simulation sim, ActorId actor) {
        return sim.engine.territories(SPACE).stream().filter(t -> t.owner().equals(actor)).findFirst().orElseThrow().id();
    }

    static void requireSuccess(Outcome result) {
        if (result.code() != ResultCode.COMMITTED) throw new IllegalStateException("scenario: " + result.code());
    }

    static void purchase(Simulation sim, Intent intent) {
        var p = sim.engine.preview(SPACE, ME, intent);
        if (p.quote() == null) throw new IllegalStateException("preview: " + p.code());
        var q = p.quote();
        var receipt = sim.engine.confirm(SPACE, ME, sim.request(), intent, q.quoteId(), q.revision());
        if (receipt.code() != ResultCode.COMMITTED) throw new IllegalStateException("purchase: " + receipt.code());
    }

    static void incoming(Simulation sim) {
        requireSuccess(sim.negotiations.market().propose(SPACE, KURO, sim.request(), source(sim, KURO),
                sim.mine().id(), Region.rectangle(-5, -5, -3, 5), 3, false));
    }

    private static void expand(Simulation sim, long price, boolean carry) {
        purchase(sim, Intent.expand(sim.mine().id(), 12));
        startOffer(sim, price, carry);
    }

    static void startOffer(Simulation sim, long price, boolean carry) {
        requireSuccess(sim.negotiations.market().start(SPACE, ME, sim.request(), sim.mine().id(),
                source(sim, MIKA), price, carry));
    }

    static Order openingBid(int round) {
        if (round < 1 || round > ROUNDS.size()) throw new IllegalArgumentException("round");
        return ROUNDS.get(round - 1).getFirst();
    }

    static List<MarketFailure.Step> steps(int round) {
        if (round < 1 || round > ROUNDS.size()) throw new IllegalArgumentException("round");
        var orders = ROUNDS.get(round - 1);
        var steps = new ArrayList<MarketFailure.Step>();
        for (int i = 1; i < orders.size(); i++) {
            var order = orders.get(i);
            steps.add(new MarketFailure.Step(i <= 3 ? 170 : 174 + 4 * (i - 4),
                    order.actor().value(), order.price(), order.quantity()));
        }
        return List.copyOf(steps);
    }

    static void bid(Simulation sim, Order order) {
        var m = sim.negotiations.market();
        var id = m.auctions(SPACE).getFirst().id();
        requireSuccess(m.bid(SPACE, order.actor(), sim.request(), id, source(sim, order.actor()),
                order.price(), order.quantity()));
    }

    void counter(ActorId actor, long price) {
        var c = sim.negotiations.inbox(SPACE, ME).getFirst();
        var offer = market.offer(SPACE, c.id()).orElseThrow();
        requireSuccess(market.counter(SPACE, actor, sim.request(), c.id(), c.version(), offer.version(), price));
    }

    void acceptOrReject() {
        if (answered) return;
        sim.advanceTo(12);
        var c = sim.negotiations.inbox(SPACE, ME).getFirst();
        var offer = market.offer(SPACE, c.id()).orElseThrow();
        requireSuccess(round % 2 == 1
                ? market.accept(SPACE, ME, sim.request(), c.id(), c.version(), offer.version())
                : sim.negotiations.reject(SPACE, ME, sim.request(), c.id(), c.version()));
        answered = true;
    }

    /** Skipping to the auction still runs the complete purchase and negotiation prefix. */
    public void playTo(int target) {
        if (target < stage || target > 15) throw new IllegalArgumentException("stage");
        while (stage < target) {
            int next = stage + 1;
            switch (next) {
                case 1 -> { purchase(sim, Intent.create(0, 0, 5)); incoming(sim); }
                case 2 -> { sim.advanceTo(6); counter(ME, SELLER_ASK); counter(KURO, 5); }
                case 3 -> { acceptOrReject(); sim.advanceTo(48); }
                case 4 -> sim.advanceTo(120);
                case 5 -> { expand(sim, orders.getFirst().price(), true); sim.advanceTo(168); }
                case 6 -> {
                    sim.advanceTo(170);
                    for (var order : orders.subList(1, 4)) bid(sim, order);
                }
                case 7, 8, 9, 10, 11 -> {
                    sim.advanceTo(174 + (next - 7) * 4L);
                    bid(sim, orders.get(next - 3));
                }
                case 12 -> sim.advanceTo(192);
                default -> { /* Reveal another row of the same receipt. */ }
            }
            stage = next;
        }
    }

    static void openLab(Simulation sim, String scene) {
        switch (scene) {
            case "incoming" -> incoming(sim);
            case "offer" -> expand(sim, 3, false);
            case "auction" -> {
                expand(sim, 3, true);
                sim.advanceTo(48);
                bid(sim, new Order(new ActorId("Rin"), 6, 21));
                bid(sim, new Order(new ActorId("Yuki"), 3, 23));
            }
            default -> throw new IllegalArgumentException("lab");
        }
    }

    static void labReply(Simulation sim) {
        var n = sim.negotiations;
        var m = n.market();
        var cases = new ArrayList<>(n.inbox(SPACE, ME));
        cases.addAll(n.outbox(SPACE, ME));
        for (var c : cases) {
            if (c.state() != State.NOTICE && c.state() != State.COUNTERED && c.state() != State.AWAITING_REPLY) continue;
            var offer = m.offer(SPACE, c.id()).orElse(null);
            if (offer == null || !offer.proposer().equals(ME)
                    || sim.now().isBefore(c.changedAt().plus(6, ChronoUnit.HOURS))) continue;
            boolean selling = c.respondent().equals(ME);
            var npc = selling ? c.applicant() : c.respondent();
            var activity = n.activity(SPACE, npc).orElseThrow();
            if (activity.presence() != Presence.ONLINE) continue;
            if (selling ? offer.unitPrice() <= 5 : offer.unitPrice() >= 5)
                m.accept(SPACE, npc, sim.request(), c.id(), c.version(), offer.version());
            else m.counter(SPACE, npc, sim.request(), c.id(), c.version(), offer.version(), 5);
        }
    }
}
