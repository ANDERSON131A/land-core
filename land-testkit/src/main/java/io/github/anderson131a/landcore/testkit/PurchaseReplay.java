package io.github.anderson131a.landcore.testkit;

import com.fasterxml.jackson.databind.*;
import io.github.anderson131a.landcore.api.*;
import io.github.anderson131a.landcore.core.PurchaseEngine;
import io.github.anderson131a.landcore.core.PurchaseEngine.*;
import io.github.anderson131a.landcore.core.PurchaseStore;
import io.github.anderson131a.landcore.memory.*;
import java.io.IOException;
import java.nio.file.*;
import java.time.*;
import java.util.*;

/** Deterministic purchase scripts. Quote aliases refer to actual previews in the same run. */
public final class PurchaseReplay {
    private PurchaseReplay() {}
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT);

    public record Plot(String id, String owner, long x, long z, long radius, String since) {
        Territory seed() {
            return Territory.full(new TerritoryId(id), new ActorId(owner), x, z, radius, Instant.parse(since));
        }
    }

    /** Null request means preview. Null territory means creation at x,z. Time is absolute from start. */
    public record Step(long second, String actor, String quote, String request, String territory,
                       long x, long z, long radius) {
        public Step {
            if (second < 0 || quote == null || quote.isBlank() || actor == null || actor.isBlank())
                throw new IllegalArgumentException("Invalid purchase step");
        }

        public static Step preview(long second, String actor, String quote, String territory, long radius) {
            return new Step(second, actor, quote, null, territory, 0, 0, radius);
        }

        public static Step confirm(long second, String actor, String quote, String request, String territory, long radius) {
            return new Step(second, actor, quote, Objects.requireNonNull(request), territory, 0, 0, radius);
        }
    }

    public record Tape(int format, String policy, String space, String start, long revision,
                       Map<String, Long> balances, List<Plot> plots, List<Step> steps) {
        public Tape {
            if (format != 1 || !Rules.defaults().version().equals(policy) || steps.isEmpty())
                throw new IllegalArgumentException("Unsupported or empty purchase tape");
            balances = Map.copyOf(balances);
            plots = List.copyOf(plots);
            steps = List.copyOf(steps);
        }

        public Tape withSteps(List<Step> replacement) {
            return new Tape(format, policy, space, start, revision, balances, plots, replacement);
        }
    }

    public record Observation(ResultCode code, long revision, long available, long debit, int newEvents,
                              boolean changed) {}
    public record Failure(Tape original, ResultCode expected, Observation actual, List<Step> reduced) {
        public Failure {
            reduced = List.copyOf(reduced);
            if (expected == null || actual.code() == null || expected == actual.code() || reduced.isEmpty()
                    || !reduced.getLast().equals(original.steps().getLast()))
                throw new IllegalArgumentException("Invalid purchase failure");
            var source = original.steps().iterator();
            for (var step : reduced) {
                while (true) {
                    if (!source.hasNext()) throw new IllegalArgumentException("Not a purchase subsequence");
                    if (source.next().equals(step)) break;
                }
            }
        }
    }

    private static final class MissingQuote extends IllegalArgumentException {
        MissingQuote(String alias) { super("No successful preview: " + alias); }
    }

    /** The caller supplies an empty space and retains ownership of the store. */
    public static List<Observation> run(Tape tape, PurchaseStore store) {
        var space = new SpaceId(tape.space());
        var clock = new MutableClock(Instant.parse(tape.start()));
        var engine = new PurchaseEngine(store, clock, new SequentialIdSource(), Rules.defaults());
        var balances = new HashMap<ActorId, Long>();
        tape.balances().forEach((id, amount) -> balances.put(new ActorId(id), amount));
        engine.seed(space, tape.revision(), balances, tape.plots().stream().map(Plot::seed).toList());
        var quotes = new HashMap<String, Quote>();
        var results = new ArrayList<Observation>();
        long now = 0;
        for (var step : tape.steps()) {
            if (step.second() < now) throw new IllegalArgumentException("Out-of-order purchase step");
            if (step.second() > now) clock.advance(Duration.ofSeconds(step.second() - now));
            now = step.second();
            var actor = new ActorId(step.actor());
            var intent = new Intent(step.territory() == null ? null : new TerritoryId(step.territory()),
                    step.x(), step.z(), step.radius());
            var before = store.read(space);
            ResultCode code;
            if (step.request() == null) {
                if (quotes.containsKey(step.quote())) throw new IllegalArgumentException("Duplicate quote alias");
                var preview = engine.preview(space, actor, intent);
                quotes.put(step.quote(), preview.quote());
                code = preview.code();
            } else {
                var quote = quotes.get(step.quote());
                if (quote == null) throw new MissingQuote(step.quote());
                code = engine.confirm(space, actor, new RequestId(step.request()), intent,
                        quote.quoteId(), quote.revision()).code();
            }
            var after = store.read(space);
            long available = after.balances().getOrDefault(actor, 0L);
            results.add(new Observation(code, after.revision(), available,
                    Math.subtractExact(before.balances().getOrDefault(actor, 0L), available),
                    after.events().size() - before.events().size(), !before.equals(after)));
        }
        return List.copyOf(results);
    }

    private static Observation last(Tape tape) {
        return run(tape, new MemoryStore()).getLast();
    }

    /** Minimize a final result-code mismatch while preserving the full observed accounting delta. */
    public static Failure capture(Tape tape, ResultCode expected, Path file) throws IOException {
        var actual = last(tape);
        if (actual.code() == expected) throw new IllegalArgumentException("No purchase mismatch");
        var steps = new ArrayList<>(tape.steps());
        for (int i = 0; i < steps.size() - 1;) {
            var removed = steps.remove(i);
            try {
                if (last(tape.withSteps(steps)).equals(actual)) {
                    i = 0;
                    continue;
                }
            } catch (MissingQuote dependency) {
                // Removing an issuing preview cannot be used to reproduce a transaction failure.
            }
            steps.add(i++, removed);
        }
        var failure = new Failure(tape, expected, actual, steps);
        Files.write(file, JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(failure), StandardOpenOption.CREATE_NEW);
        return failure;
    }

    /** Verify both the original script and its reduced witness in independent stores. */
    public static Failure reproduce(Path file) throws IOException {
        var failure = JSON.treeToValue(JsonScenarios.parse(file), Failure.class);
        if (!last(failure.original()).equals(failure.actual())
                || !last(failure.original().withSteps(failure.reduced())).equals(failure.actual()))
            throw new IllegalStateException("Purchase failure no longer reproduced");
        return failure;
    }
}
