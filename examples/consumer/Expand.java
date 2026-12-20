import io.github.anderson131a.landcore.api.*;
import io.github.anderson131a.landcore.core.PurchaseEngine;
import io.github.anderson131a.landcore.core.PurchaseEngine.*;
import io.github.anderson131a.landcore.memory.MemoryStore;
import io.github.anderson131a.landcore.memory.MutableClock;
import io.github.anderson131a.landcore.memory.SequentialIdSource;
import java.time.Instant;
import java.util.*;

/** External consumer: inputs and expectations are supplied by expand.json. */
public class Expand {
    private static final Map<String, String> data = new HashMap<>();

    static String get(String key) { return Objects.requireNonNull(data.get(key), key); }
    static int number(String key) { return Integer.parseInt(get(key)); }
    static void expect(String key, Object actual) {
        if (!get(key).equals(String.valueOf(actual)))
            throw new AssertionError(key + ": expected " + get(key) + ", got " + actual);
    }
    static Territory territory(String name) {
        String p = "given." + name + ".";
        return Territory.full(new TerritoryId(get(p + "id")), new ActorId(get(p + "ownerId")),
            number(p + "center.0"), number(p + "center.1"), number(p + "radius"),
            Instant.parse(data.getOrDefault(p + "heldSince", Instant.EPOCH.toString())));
    }
    public static void main(String[] args) {
        for (int i = 0; i < args.length; i += 2) data.put(args[i], args[i+1]);
        var clock = new MutableClock(Instant.parse(get("context.clock")));
        var engine = new PurchaseEngine(new MemoryStore(), clock, new SequentialIdSource(), Rules.defaults());
        var space = new SpaceId(get("context.spaceId"));
        var actor = new ActorId(get("context.actorId"));
        engine.seed(space, number("given.revision"), Map.of(actor, (long) number("given.available")),
            List.of(territory("source"), territory("neighbor")));
        var intent = Intent.expand(new TerritoryId(get("intent.territoryId")), number("intent.radius"));
        var preview = engine.preview(space, actor, intent);
        expect("preview.code", preview.code());
        var q = preview.quote();
        expect("preview.newCells", q.newCells());
        expect("preview.purchasable", q.purchasable());
        expect("preview.purchaseCost", q.purchaseCost());
        expect("preview.purchasingPower", q.purchasingPower());
        expect("preview.expiresAt", q.expiresAt());
        expect("given.available", engine.available(space, actor));
        var request = new RequestId(get("confirm.requestId"));
        var receipt = engine.confirm(space, actor, request, intent, q.quoteId(), number("confirm.expectedRevision"));
        expect("after.code", receipt.code());
        expect("after.revision", receipt.revision());
        expect("after.owned", receipt.territory().owned().area());
        expect("after.frozen", receipt.territory().frozen().area());
        if (!receipt.equals(engine.confirm(space, actor, request, intent, q.quoteId(), q.revision())))
            throw new AssertionError("Receipt changed on replay");
        expect("after.available", engine.available(space, actor));
        var events = engine.events(space);
        var page = engine.readEvents(space, 0, 2);
        var tail = engine.readEvents(space, page.nextSequence(), 2);
        if (!page.hasMore() || tail.hasMore() || page.snapshotRequired() || tail.snapshotRequired()
                || !java.util.stream.Stream.concat(page.events().stream(), tail.events().stream()).toList().equals(events))
            throw new AssertionError("Event pages differ from the original stream");
        for (int i = 0; i < events.size(); i++) expect("after.events." + i, events.get(i).type());
        if (data.containsKey("after.events." + events.size())) throw new AssertionError("Missing event");
        for (int i = 0; data.containsKey("after.queries." + i + ".actorId"); i++) {
            String p = "after.queries." + i + ".";
            expect(p + "result", engine.can(space, new ActorId(get(p+"actorId")), get(p+"action"),
                number(p+"point.0"), number(p+"point.1")));
        }
        System.out.println("OK standalone expand.json consumer (java.base only)");
    }
}
