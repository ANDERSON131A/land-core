package io.github.anderson131a.landcore.core;

import io.github.anderson131a.landcore.api.*;
import io.github.anderson131a.landcore.core.PurchaseEngine.Event;
import io.github.anderson131a.landcore.core.PurchaseEngine.Rules;
import io.github.anderson131a.landcore.core.PurchaseStore.Change;
import io.github.anderson131a.landcore.core.PurchaseStore.World;
import io.github.anderson131a.landcore.domain.*;
import java.time.Clock;
import java.util.*;
import java.util.function.Function;
import static io.github.anderson131a.landcore.api.ResultCode.*;

/** Trusted host only. Replaces a complete read-only protection layer, never native titles. */
public final class ExternalClaims {
    private static final Set<String> PHYSICAL = Set.of("BUILD", "REPAIR", "DESTROY", "OPEN_CONTAINER");
    public record Permit(ActorId actor, String action) {
        public Permit {
            Objects.requireNonNull(actor);
            if (!PHYSICAL.contains(action)) throw new IllegalArgumentException("Unsupported external action");
        }
    }
    public record Claim(String sourceId, Box bounds, ActorId owner, List<Permit> exceptions) {
        public Claim {
            Ids.requireValid("sourceId", sourceId);
            Objects.requireNonNull(bounds);
            Objects.requireNonNull(owner);
            exceptions = List.copyOf(exceptions);
        }
        Region region() {
            return Region.rectangle(bounds.minX(), bounds.minZ(), bounds.maxX(), bounds.maxZ());
        }
        boolean allows(ActorId actor, String action) {
            return PHYSICAL.contains(action) && (owner.equals(actor) || exceptions.contains(new Permit(actor, action)));
        }
    }
    public enum ProblemKind {
        UNKNOWN_ACTOR, DUPLICATE_SOURCE, EXTERNAL_OVERLAP, LOCAL_OVERLAP, RESERVED, OUTSIDE_WORLD, OVERFLOW
    }
    public record Problem(ProblemKind kind, String sourceId, String detail) {}
    public record Preview(SpaceId space, long revision, Rules rules, List<Claim> before, List<Claim> after,
                          Set<ActorId> known, List<Problem> problems) {
        public Preview {
            before = List.copyOf(before);
            after = List.copyOf(after);
            known = Set.copyOf(known);
            problems = List.copyOf(problems);
        }
    }
    public record Receipt(ResultCode code, long revision) {}
    public record Saved(long expectedRevision, List<Claim> after, Receipt receipt) {
        public Saved { after = List.copyOf(after); }
    }
    public record Registry(Map<String, Claim> claims, Map<RequestId, Saved> receipts) {
        public Registry {
            claims = Collections.unmodifiableMap(new LinkedHashMap<>(claims));
            receipts = Map.copyOf(receipts);
        }
        public static Registry empty() { return new Registry(Map.of(), Map.of()); }
    }

    private final PurchaseStore store;
    private final Clock clock;
    private final IdSource ids;
    private final Function<SpaceId, Rules> policies;

    ExternalClaims(PurchaseStore store, Clock clock, IdSource ids, Function<SpaceId, Rules> policies) {
        this.store = store;
        this.clock = clock;
        this.ids = ids;
        this.policies = policies;
    }

    public List<Claim> current(SpaceId space) {
        return List.copyOf(store.read(space).external().claims().values());
    }

    public Preview preview(SpaceId space, List<Claim> source, Set<ActorId> known) {
        var world = store.read(space);
        var rules = policies.apply(space);
        var claims = List.copyOf(source);
        var identities = Set.copyOf(known);
        return new Preview(space, world.revision(), rules, List.copyOf(world.external().claims().values()),
                claims, identities, validate(space, world, rules, claims, identities));
    }

    private static List<Problem> validate(SpaceId space, World world, Rules rules, List<Claim> claims,
                                          Set<ActorId> known) {
        var problems = new ArrayList<Problem>();
        var sources = new HashSet<String>();
        var local = new WorldIndex<TerritoryId>();
        var incoming = new WorldIndex<Integer>();
        world.territories().forEach((id, t) -> local.put(space.value(), id, t.owned()));
        for (int i = 0; i < claims.size(); i++) {
            var claim = claims.get(i);
            String id = claim.sourceId();
            if (!sources.add(id)) problems.add(new Problem(ProblemKind.DUPLICATE_SOURCE, id, id));
            var actors = new LinkedHashSet<ActorId>();
            actors.add(claim.owner());
            claim.exceptions().forEach(p -> actors.add(p.actor()));
            for (var actor : actors) if (!known.contains(actor))
                problems.add(new Problem(ProblemKind.UNKNOWN_ACTOR, id, actor.value()));
            Region area;
            try { area = claim.region(); }
            catch (ArithmeticException overflow) {
                problems.add(new Problem(ProblemKind.OVERFLOW, id, "area"));
                continue;
            }
            if (rules.reserved().overlaps(area)) problems.add(new Problem(ProblemKind.RESERVED, id, "reserved"));
            if (rules.bounds().isPresent() && rules.bounds().get().intersect(area).area() != area.area())
                problems.add(new Problem(ProblemKind.OUTSIDE_WORLD, id, space.value()));
            local.query(space.value(), area).stream().map(TerritoryId::value).sorted()
                    .forEach(t -> problems.add(new Problem(ProblemKind.LOCAL_OVERLAP, id, t)));
            incoming.query(space.value(), area).stream().sorted()
                    .forEach(j -> problems.add(new Problem(ProblemKind.EXTERNAL_OVERLAP, id, claims.get(j).sourceId())));
            incoming.put(space.value(), i, area);
        }
        return List.copyOf(problems);
    }

    public Receipt apply(RequestId request, Preview preview) {
        Objects.requireNonNull(request);
        var space = preview.space();
        return store.transact(space, world -> {
            var prior = world.external().receipts().get(request);
            if (prior != null) return new Change<>(world, prior.expectedRevision() == preview.revision()
                    && prior.after().equals(preview.after()) ? prior.receipt() : new Receipt(IDEMPOTENCY_CONFLICT, world.revision()));
            if (preview.revision() != world.revision() || !preview.before().equals(List.copyOf(world.external().claims().values())))
                return new Change<>(world, new Receipt(STALE_REVISION, world.revision()));
            var rules = policies.apply(space);
            if (!rules.equals(preview.rules())) return new Change<>(world, new Receipt(POLICY_CHANGED, world.revision()));
            if (!preview.problems().isEmpty() || !validate(space, world, rules, preview.after(), preview.known()).isEmpty())
                return new Change<>(world, new Receipt(CONFLICT_BLOCKED, world.revision()));
            long revision = Math.incrementExact(world.revision());
            var receipt = new Receipt(COMMITTED, revision);
            var saved = new HashMap<>(world.external().receipts());
            saved.put(request, new Saved(preview.revision(), preview.after(), receipt));
            var claims = new LinkedHashMap<String, Claim>();
            preview.after().forEach(c -> claims.put(c.sourceId(), c));
            var events = new ArrayList<>(world.events());
            long sequence = events.isEmpty() ? 1 : Math.incrementExact(events.getLast().sequence());
            events.add(new Event(ids.next("event"), space, sequence, null, revision, clock.instant(), request,
                    rules.version(), "ExternalProtectionReplaced", Region.empty(), 0, null));
            var next = new World(revision, world.balances(), world.treasury(), world.territories(),
                    world.grants(), world.receipts(), world.ledger(), events, world.negotiations(),
                    new Registry(claims, saved));
            return new Change<>(next, receipt);
        });
    }
}
