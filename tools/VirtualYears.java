import io.github.anderson131a.landcore.api.*;
import io.github.anderson131a.landcore.core.*;
import io.github.anderson131a.landcore.core.PurchaseEngine.*;
import io.github.anderson131a.landcore.memory.*;
import java.time.*;
import java.util.*;

/** Accelerated calendar probe; no sleeping and no wall clock used by rules. */
public class VirtualYears {
    public static void main(String[] args) {
        var space = new SpaceId("calendar");
        var start = LocalDate.of(2020, 1, 1);
        var clock = new MutableClock(start.atStartOfDay().toInstant(ZoneOffset.UTC));
        var store = new MemoryStore();
        var engine = new PurchaseEngine(store, clock, new SequentialIdSource(), Rules.defaults());
        var n = engine.negotiations(NegotiationEngine.Policy.defaults());
        var actors = new ArrayList<ActorId>();
        var land = new ArrayList<Territory>();
        for (int i = 0; i < 100_000; i++) {
            var actor = new ActorId("a-" + i);
            actors.add(actor);
            land.add(Territory.full(new TerritoryId("t-" + i), actor, i * 16L, 0, 3, Instant.EPOCH));
        }
        engine.seed(space, 0, Map.of(), land);
        var random = new Random(20261220);
        long begin = System.nanoTime();
        int operations = 0;
        for (int year = 0; year < 10; year++) {
            var end = start.plusYears(year + 1).atStartOfDay().toInstant(ZoneOffset.UTC);
            var title = land.get(year);
            var guest = actors.get(year + 1);
            var grant = n.grant(space, title.owner(), new RequestId("grant-" + year),
                    title.id(), guest, "BUILD", title.owned(), end);
            if (grant.code() != ResultCode.COMMITTED) throw new AssertionError(grant.code());
            long seconds = Duration.between(clock.instant(), end).toSeconds();
            var epoch = clock.instant();
            for (int i = 0; i < 1_000_000; i++) {
                if (i % 1000 == 0) {
                    clock.setTo(epoch.plusSeconds(seconds * i / 1_000_000));
                    if (engine.can(space, guest, "BUILD", title.x(), 0) != Decision.ALLOW)
                        throw new AssertionError("grant missing");
                }
                int target = random.nextInt(actors.size());
                int actor = i % 2 == 0 ? target : (target + 2) % actors.size();
                var expected = target == actor ? Decision.ALLOW : Decision.DENY;
                if (engine.can(space, actors.get(actor), "DESTROY", target * 16L, 0) != expected)
                    throw new AssertionError("permission drift at " + operations);
                operations++;
            }
            clock.setTo(end);
            if (engine.can(space, guest, "BUILD", title.x(), 0) != Decision.DENY)
                throw new AssertionError("stale grant after expiration");
            if (!Reconciliation.audit(store.read(space), Map.of()).balanced()
                    || engine.revision(space) != year + 1) throw new AssertionError("state drift");
            System.out.printf(Locale.ROOT, "year=%d checks=%d elapsedMs=%d%n", year + 1, operations,
                    (System.nanoTime() - begin) / 1_000_000);
        }
    }
}
