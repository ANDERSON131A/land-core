package io.github.anderson131a.landcore.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.anderson131a.landcore.api.*;
import io.github.anderson131a.landcore.core.PurchaseEngine;
import io.github.anderson131a.landcore.core.PurchaseEngine.*;
import io.github.anderson131a.landcore.domain.Region;
import io.github.anderson131a.landcore.memory.MemoryStore;
import io.github.anderson131a.landcore.core.NegotiationEngine.*;
import io.github.anderson131a.landcore.testkit.Simulation;
import io.github.anderson131a.landcore.testkit.MarketReplay;
import io.github.anderson131a.landcore.testkit.PolicyOverrides;
import static io.github.anderson131a.landcore.testkit.Simulation.*;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;

final class Sandbox {
    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;
    private final String id;
    private final String scenario;
    private final String program;
    private final int round;
    private int stage;
    private final Simulation sim;
    private final MarketReplay replay;
    private final Rules rules;
    private final PurchaseEngine engine;
    private record Pending(Intent intent, long revision) {}
    private final LinkedHashMap<QuoteId, Pending> pending = new LinkedHashMap<>();
    // Keep the original command available for engine replay even after preview eviction.
    private final Map<QuoteId, Pending> committed = new LinkedHashMap<>();

    Sandbox(String id, String scenario, String program, int round, PolicyOverrides overrides) {
        this.id = id;
        if (round < 1 || !java.util.Set.of("manual", "classic", "demo", "full", "auction").contains(program))
            throw new IllegalArgumentException("program");
        this.program = program;
        this.round = round;
        boolean marketTour = program.equals("full") || program.equals("auction");
        if (!marketTour && scenario.equals("replay")) throw new IllegalArgumentException("scenario");
        if (program.equals("demo") && !java.util.Set.of("east", "empty", "veto", "away", "invite").contains(scenario))
            throw new IllegalArgumentException("scenario");
        this.scenario = marketTour ? "replay" : program.equals("classic") ? "empty" : scenario;
        sim = new Simulation(new MemoryStore(), this.scenario, program.equals("manual"), overrides);
        replay = marketTour ? new MarketReplay(sim, round) : null;
        if (program.equals("auction")) {
            stage = 5;
            replay.playTo(stage);
        }
        engine = sim.engine;
        rules = sim.rules;
    }

    ObjectNode advance(JsonNode body) {
        if (program.equals("manual")) {
            if (body.has("event")) {
                if (!scenario.equals("auction") || !"ownerReturn".equals(Api.text(body, "event")))
                    throw new IllegalArgumentException("event");
                sim.ownerReturns();
            } else sim.advanceTo(Api.number(body, "hour"));
        } else if (replay != null) {
            int next = Math.toIntExact(Api.number(body, "stage"));
            replay.playTo(next);
            stage = next;
        } else {
            long next = Api.number(body, "stage");
            if (next == stage) return state();
            if (next != stage + 1) throw new IllegalArgumentException("stage");
            if (program.equals("classic")) sim.classic(stage + 1, round);
            else sim.demonstrate(stage + 1, scenario);
            stage++;
        }
        return state();
    }

    ObjectNode state() {
        var result = JSON.objectNode().put("id", id).put("revision", engine.revision(SPACE))
                .put("balance", engine.available(SPACE, ME)).put("minRadius", rules.minRadius())
                .put("maxRadius", rules.maxRadius()).put("pricePerCell", rules.pricePerCell());
        result.put("hour", sim.hour()).put("now", sim.now().toString()).put("scenario", scenario)
                .put("program", program).put("stage", stage).put("round", round)
                .put("minHoldDays", sim.policy.minHoldDays()).put("noticeDays", sim.policy.noticeDays())
                .put("earlyMode", sim.policy.earlyMode().name()).put("caretakerDays", sim.policy.caretakerDays())
                .put("auctionEnabled", sim.marketPolicy.auctions())
                .put("partialExpansion", rules.partialExpansion())
                .put("requireFullPurchasingPower", rules.requireFullPurchasingPower());
        result.put("eventCount", events(0).size());
        result.set("lands", map(Map.of()));
        result.put("bargaining", sim.bargaining).put("held", sim.negotiations.market().held(SPACE, ME));
        result.set("auctions", standings());
        if (replay != null && stage == 2) result.put("sellerAsk", MarketReplay.SELLER_ASK);
        var cases = result.putArray("cases");
        for (var c : sim.negotiations.inbox(SPACE, ME)) cases.add(caseView(c, true));
        for (var c : sim.negotiations.outbox(SPACE, ME)) cases.add(caseView(c, false));
        return result;
    }

    ArrayNode standings() {
        var lots = JSON.arrayNode();
        var market = sim.negotiations.market();
        for (var lot : market.auctions(SPACE)) {
            var item = lots.addObject().put("id", lot.id().value()).put("caseId", lot.caseId().value())
                    .put("owner", lot.owner().value()).put("status", lot.status().name())
                    .put("area", lot.region().area()).put("closesAt", lot.closesAt().toString());
            item.set("region", rectangles(lot.region()));
            var receipt = lot.receipt();
            if (receipt != null) item.put("ownerIncome", receipt.ownerIncome())
                    .put("unallocated", receipt.unallocated()).put("settledAt", receipt.settledAt().toString());
            var rows = item.putArray("rows");
            for (var row : market.standing(SPACE, lot.id())) {
                var entry = rows.addObject().put("actor", row.actor().value()).put("mine", row.actor().equals(ME))
                        .put("unitPrice", row.unitPrice()).put("quantity", row.quantity())
                        .put("sequence", row.sequence()).put("won", row.won()).put("paid", row.paid());
                if (row.actor().equals(ME) || replay != null)
                    entry.put("held", row.held()).put("refund", row.refund());
                entry.set("scope", rectangles(row.scope()));
            }
        }
        return lots;
    }

    private ObjectNode caseView(Negotiation c, boolean incoming) {
        var node = JSON.objectNode().put("id", c.id().value()).put("version", c.version())
                .put("source", c.source().value()).put("target", c.target().value())
                .put("incoming", incoming).put("person", (incoming ? c.applicant() : c.respondent()).value())
                .put("state", c.state().name()).put("area", c.requested().area())
                .put("vetoEligible", c.vetoEligible());
        node.set("requested", rectangles(c.requested()));
        node.set("offered", rectangles(c.offered()));
        var offer = sim.negotiations.market().offer(SPACE, c.id()).orElse(null);
        if (offer != null) {
            var details = node.putObject("offer").put("unitPrice", offer.unitPrice()).put("version", offer.version())
                    .put("rounds", offer.rounds()).put("proposer", offer.proposer().value())
                    .put("expiresAt", offer.expiresAt().toString()).put("carryToAuction", offer.carryToAuction());
            if (!incoming || replay != null) details.put("held", offer.held());
        }
        var actions = node.putArray("actions");
        if (!c.state().terminal() && c.state() != State.AUCTION) {
            if (offer != null && (c.state() == State.NOTICE || c.state() == State.COUNTERED
                    || c.state() == State.AWAITING_REPLY)) {
                if (!offer.proposer().equals(ME)) actions.add("accept").add("counter");
            }
            if (!incoming) {
                if (c.state() == State.WAITING_ELIGIBILITY && !sim.now().isBefore(c.eligibleAt()))
                    actions.add("confirmEligibility");
                actions.add("withdraw");
            } else {
                if (offer == null && (c.state() == State.NOTICE || c.state() == State.AWAITING_REPLY)) actions.add("accept");
                actions.add("reject");
                if (c.vetoEligible()) actions.add("veto");
            }
        }
        if (c.eligibleAt() != null) node.put("eligibleAt", c.eligibleAt().toString());
        if (c.noticeEndsAt() != null) node.put("noticeEndsAt", c.noticeEndsAt().toString());
        return node;
    }

    ArrayNode events(long after) {
        var result = JSON.arrayNode();
        for (var e : engine.events(SPACE)) {
            if (e.sequence() <= after || e.type().equals("ActivityRecorded")) continue;
            if (e.caseId() != null) {
                var c = sim.negotiations.find(SPACE, e.caseId()).orElseThrow();
                if (!ME.equals(c.applicant()) && (!ME.equals(c.respondent()) || c.noticeEndsAt() == null)) continue;
            }
            var event = result.addObject().put("sequence", e.sequence()).put("type", e.type())
                    .put("area", e.region() == null ? 0 : e.region().area()).put("amount", e.amount())
                    .put("time", e.occurredAt().toString());
            if (e.aggregateId() != null) event.put("territoryId", e.aggregateId().value());
            if (e.caseId() != null) event.put("caseId", e.caseId().value());
        }
        return result;
    }

    private static ArrayNode rectangles(Region region) {
        var result = JSON.arrayNode();
        for (var r : region.rectangles()) {
            result.addObject().put("x", r.minX()).put("z", r.minZ())
                    .put("w", r.maxX() - r.minX() + 1).put("h", r.maxZ() - r.minZ() + 1);
        }
        return result;
    }

    ArrayNode map(Map<String, Long> params) {
        var bounds = Region.rectangle(params.getOrDefault("minX", -61L), params.getOrDefault("minZ", -40L),
                params.getOrDefault("maxX", 61L), params.getOrDefault("maxZ", 40L));
        var result = JSON.arrayNode();
        for (var t : engine.territories(SPACE)) {
            if (!t.target().overlaps(bounds)) continue;
            var layer = result.addObject().put("id", t.id().value()).put("owner", t.owner().value())
                    .put("mine", t.owner().equals(ME)).put("x", t.x()).put("z", t.z()).put("r", t.radius())
                    .put("area", t.owned().area()).put("days", ChronoUnit.DAYS.between(t.heldSince(), sim.now()));
            sim.negotiations.activity(SPACE, t.owner()).ifPresent(a -> layer.put("presence", a.presence().name()));
            var scriptedTrait = sim.trait(t.owner());
            if (scriptedTrait != null) layer.put("trait", scriptedTrait);
            var conflicts = layer.putArray("conflicts");
            var unresolved = new LinkedHashMap<TerritoryId, Region>();
            for (var conflict : t.conflicts()) unresolved.merge(conflict.targetId(), conflict.region(), Region::union);
            for (var c : sim.negotiations.outbox(SPACE, ME)) {
                if (c.source().equals(t.id()) && c.state() != State.INVALIDATED)
                    unresolved.computeIfPresent(c.target(), (key, region) -> region.subtract(c.requested()));
            }
            for (var entry : unresolved.entrySet()) {
                if (entry.getValue().isEmpty()) continue;
                var target = engine.territory(SPACE, entry.getKey()).orElseThrow();
                var item = conflicts.addObject().put("target", target.id().value()).put("person", target.owner().value())
                        .put("area", entry.getValue().area());
                item.set("region", rectangles(entry.getValue()));
            }
            layer.put("nextRadius", Math.min(rules.maxRadius(), t.radius() + 1))
                    .put("atLimit", t.radius() >= rules.maxRadius());
            layer.set("target", rectangles(t.target()).get(0));
            layer.set("owned", rectangles(t.owned().intersect(bounds)));
            layer.set("frozen", rectangles(t.frozen().intersect(bounds)));
        }
        return result;
    }

    ObjectNode preview(JsonNode body) {
        long radius = Api.number(body, "radius");
        Intent intent = body.has("territoryId")
                ? Intent.expand(new TerritoryId(Api.text(body, "territoryId")), radius)
                : Intent.create(Api.number(body, "x"), Api.number(body, "z"), radius);
        var preview = engine.preview(SPACE, ME, intent);
        var result = JSON.objectNode().put("code", preview.code().name());
        var q = preview.quote();
        if (q == null) return result;
        pending.put(q.quoteId(), new Pending(intent, q.revision()));
        if (pending.size() > 4096) pending.pollFirstEntry();
        result.put("quoteId", q.quoteId().value()).put("revision", q.revision())
                .put("newCells", q.newCells()).put("purchasable", q.purchasable())
                .put("purchaseCost", q.purchaseCost()).put("purchasingPower", q.purchasingPower())
                .put("expiresAt", q.expiresAt().toString());
        var frozen = q.delta().subtract(q.free()).subtract(q.ownOverlap());
        result.put("frozen", frozen.area());
        result.set("conflicts", rectangles(frozen));
        result.put("ownOverlap", q.ownOverlap().area());
        result.set("ownRects", rectangles(q.ownOverlap()));
        result.set("target", rectangles(q.target()).get(0));
        return result;
    }

    ObjectNode command(JsonNode body) {
        if (!program.equals("manual")) throw new IllegalArgumentException("program");
        String type = body.has("type") ? Api.text(body, "type") : "confirm";
        if (type.equals("confirm")) return confirm(body);
        var request = new RequestId(Api.text(body, "requestId"));
        var n = sim.negotiations;
        var m = n.market();
        Outcome outcome;
        if (type.equals("start")) {
            var source = new TerritoryId(Api.text(body, "source"));
            var target = new TerritoryId(Api.text(body, "target"));
            if (body.has("carryToAuction") && !body.path("carryToAuction").isBoolean())
                throw new IllegalArgumentException("carryToAuction");
            outcome = body.has("unitPrice") ? m.start(SPACE, ME, request, source, target,
                    Api.number(body, "unitPrice"), body.path("carryToAuction").asBoolean(false))
                    : n.start(SPACE, ME, request, source, target);
        } else if (type.equals("bid") || type.equals("withdrawBid")) {
            var id = new AuctionId(Api.text(body, "auctionId"));
            outcome = type.equals("bid") ? m.bid(SPACE, ME, request, id, new TerritoryId(Api.text(body, "source")),
                    Api.number(body, "unitPrice"), Api.number(body, "quantity")) : m.withdrawBid(SPACE, ME, request, id);
        } else {
            var key = new CaseId(Api.text(body, "caseId"));
            long version = Api.number(body, "version");
            outcome = switch (type) {
                case "accept" -> body.has("offerVersion")
                        ? m.accept(SPACE, ME, request, key, version, Api.number(body, "offerVersion"))
                        : n.accept(SPACE, ME, request, key, version);
                case "counter" -> m.counter(SPACE, ME, request, key, version,
                        Api.number(body, "offerVersion"), Api.number(body, "unitPrice"));
                case "reject" -> n.reject(SPACE, ME, request, key, version);
                case "veto" -> n.veto(SPACE, ME, request, key, version);
                case "withdraw" -> n.withdraw(SPACE, ME, request, key, version);
                case "confirmEligibility" -> n.confirmEligibility(SPACE, ME, request, key, version);
                default -> throw new IllegalArgumentException("type");
            };
        }
        var result = state().put("code", outcome.code().name()).put("requestId", request.value());
        if (outcome.negotiation() != null) result.put("caseId", outcome.negotiation().id().value());
        return result;
    }

    private ObjectNode confirm(JsonNode body) {
        var request = new RequestId(Api.text(body, "requestId"));
        var key = new QuoteId(Api.text(body, "quoteId"));
        var command = pending.getOrDefault(key, committed.get(key));
        if (command == null) return JSON.objectNode().put("code", "QUOTE_EXPIRED");
        var receipt = engine.confirm(SPACE, ME, request, command.intent(), key, command.revision());
        var result = state().put("code", receipt.code().name()).put("requestId", receipt.requestId().value())
                .put("receiptRevision", receipt.revision());
        if (receipt.territory() != null) {
            committed.put(key, command);
            pending.remove(key);
            result.put("territoryId", receipt.territory().id().value())
                    .put("owned", receipt.territory().owned().area());
        }
        return result;
    }
}
