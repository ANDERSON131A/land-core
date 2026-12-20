package io.github.anderson131a.landcore.testkit;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.anderson131a.landcore.api.*;
import io.github.anderson131a.landcore.core.PurchaseEngine;
import io.github.anderson131a.landcore.core.PurchaseStore.Key;
import io.github.anderson131a.landcore.memory.MemoryStore;
import io.github.anderson131a.landcore.memory.MutableClock;
import io.github.anderson131a.landcore.memory.SequentialIdSource;
import io.github.anderson131a.landcore.sqlite.SqliteStore;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static io.github.anderson131a.landcore.testkit.PurchaseReplay.*;
import static org.junit.jupiter.api.Assertions.*;

class PurchaseReplayTest {
    private final JsonNode fixture = JsonScenarios.parse(Examples.dir().resolve("contracts/expand.json"));
    private final JsonNode given = fixture.required("given");
    private final JsonNode context = fixture.required("context");
    private final String actor = context.required("actorId").asText();
    private final String request = fixture.required("confirm").required("requestId").asText();
    private final String quote = fixture.required("confirm").required("quoteId").asText();
    private final long radius = fixture.required("intent").required("radius").longValue();
    private final String source = given.required("source").required("id").asText();

    private Plot plot(JsonNode row) {
        return new Plot(row.required("id").asText(), row.required("ownerId").asText(),
                row.required("center").get(0).longValue(), row.required("center").get(1).longValue(),
                row.required("radius").longValue(), row.path("heldSince").asText(context.get("clock").asText()));
    }

    private Tape tape(int variant) {
        var neighbor = plot(given.required("neighbor"));
        var steps = new ArrayList<Step>();
        steps.add(Step.preview(0, actor, quote, source, radius));
        var confirm = Step.confirm(0, actor, quote, request, source, radius);
        if (variant == 0 || variant == 1) steps.add(confirm);
        if (variant == 4) {
            steps.add(Step.preview(0, neighbor.owner(), "other", neighbor.id(), neighbor.radius() + 1));
            steps.add(Step.confirm(0, neighbor.owner(), "other", "neighbor", neighbor.id(), neighbor.radius() + 1));
        }
        long ttl = Duration.between(Instant.parse(context.get("clock").asText()),
                Instant.parse(fixture.get("preview").get("expiresAt").asText())).getSeconds();
        steps.add(Step.confirm(variant == 3 ? ttl : 0, actor, quote, request, source, variant == 1 ? 13 : radius));
        return new Tape(1, given.get("policyVersion").asText(), context.get("spaceId").asText(),
                context.get("clock").asText(), given.get("revision").longValue(),
                Map.of(actor, variant == 2 ? 950L : given.get("available").longValue(), neighbor.owner(), 5000L),
                List.of(plot(given.required("source")), neighbor), steps);
    }

    @Test void expansionAndAllMutationBranchesMatchAcrossStores(@TempDir Path dir) throws Exception {
        var mutations = fixture.required("mutations");
        assertEquals(5, mutations.size());
        for (int variant = -1; variant < mutations.size(); variant++) {
            var script = tape(variant);
            var memory = new MemoryStore();
            var results = run(script, memory);
            var target = variant < 0 ? fixture.required("after") : mutations.get(variant);
            var last = results.getLast();
            var expected = ResultCode.valueOf(target.required("code").asText());
            if (expected != last.code()) {
                var folder = Files.createDirectories(Path.of("build", "reproducers"));
                var artifact = folder.resolve("expand-" + UUID.randomUUID() + ".json");
                capture(script, expected, artifact);
                fail(target + " actual " + last + ", replay: " + artifact.toAbsolutePath());
            }
            assertEquals(fixture.get("preview").get("code").asText(), results.getFirst().code().name());
            if (variant >= 0) {
                assertEquals(target.required("newEvents").intValue(), last.newEvents());
                assertEquals(0, last.debit());
                assertFalse(last.changed());
            }
            if (variant == -1 || variant == 0 || variant == 1) {
                var after = fixture.get("after");
                assertEquals(after.get("revision").longValue(), last.revision());
                assertEquals(after.get("available").longValue(), last.available());
                var state = memory.read(new SpaceId(script.space()));
                var land = state.territories().get(new TerritoryId(source));
                assertEquals(after.get("owned").longValue(), land.owned().area());
                assertEquals(after.get("frozen").longValue(), land.target().subtract(land.owned()).area());
                assertEquals(after.get("events").size(), state.events().size());
                for (int i = 0; i < state.events().size(); i++)
                    assertEquals(after.get("events").get(i).asText(), state.events().get(i).type());
            }
            var file = dir.resolve("case-" + variant + ".db");
            try (var db = new SqliteStore(file)) {
                assertEquals(results, run(script, db));
            }
            try (var db = new SqliteStore(file)) {
                var space = new SpaceId(script.space());
                assertEquals(memory.read(space), db.read(space));
                if (variant == 0 || variant == 1) {
                    var key = new Key(new ActorId(actor), new RequestId(request));
                    var saved = memory.read(space).receipts().get(key);
                    var original = saved.command();
                    var engine = new PurchaseEngine(db, new MutableClock(Instant.parse(script.start()).plusSeconds(3600)),
                            new SequentialIdSource(), PurchaseEngine.Rules.defaults());
                    var receipt = engine.confirm(space, key.actor(), key.request(), original.intent(),
                            original.quote(), original.expectedRevision());
                    assertEquals(saved.receipt(), receipt);
                    assertEquals(memory.read(space), db.read(space));
                }
            }
        }
    }

    @Test void failureKeepsQuoteAndRetryButDropsUnrelatedPreview(@TempDir Path dir) throws Exception {
        var script = tape(1);
        var steps = new ArrayList<>(script.steps());
        steps.addFirst(Step.preview(0, actor, "unused", source, 7));
        var noisy = script.withSteps(steps);
        var file = dir.resolve("retry.json");
        var failure = capture(noisy, ResultCode.COMMITTED, file);
        assertEquals(script.steps(), failure.reduced());
        assertEquals(ResultCode.IDEMPOTENCY_CONFLICT, failure.actual().code());
        assertEquals(failure, reproduce(file));
        assertThrows(IllegalArgumentException.class, () -> capture(noisy, failure.actual().code(), file));
        var invalid = new ArrayList<>(failure.reduced());
        invalid.addFirst(Step.preview(0, actor, "invented", source, 8));
        assertThrows(IllegalArgumentException.class, () -> new Failure(noisy, failure.expected(), failure.actual(), invalid));
    }

    @Test void creationAndExpiredQuoteCanShareOneOrderedTape(@TempDir Path dir) throws Exception {
        var script = tape(3);
        var steps = new ArrayList<>(script.steps());
        steps.add(1, new Step(1, actor, "create", null, null, -40, -30, 1));
        steps.add(2, new Step(1, actor, "create", "buy", null, -40, -30, 1));
        var mixed = script.withSteps(steps);
        var results = run(mixed, new MemoryStore());
        assertEquals(18, results.get(2).debit());
        assertEquals(2, results.get(2).newEvents());
        assertEquals(ResultCode.QUOTE_EXPIRED, results.getLast().code());
        assertFalse(results.getLast().changed());
        var file = dir.resolve("expiry.json");
        var failure = capture(mixed, ResultCode.STALE_REVISION, file);
        assertEquals(steps, failure.reduced());
        assertEquals(failure, reproduce(file));
        try (var db = new SqliteStore(dir.resolve("mixed.db"))) {
            assertEquals(results, run(mixed, db));
        }
    }
}
