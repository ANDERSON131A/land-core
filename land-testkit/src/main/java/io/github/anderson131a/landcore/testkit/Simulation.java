package io.github.anderson131a.landcore.testkit;

import io.github.anderson131a.landcore.api.*;
import io.github.anderson131a.landcore.core.AuctionEngine.MarketPolicy;
import io.github.anderson131a.landcore.core.NegotiationEngine;
import io.github.anderson131a.landcore.core.NegotiationEngine.*;
import io.github.anderson131a.landcore.core.PurchaseEngine;
import io.github.anderson131a.landcore.core.PurchaseEngine.*;
import io.github.anderson131a.landcore.core.PurchaseStore;
import io.github.anderson131a.landcore.domain.Region;
import io.github.anderson131a.landcore.memory.MutableClock;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import static io.github.anderson131a.landcore.testkit.ScriptedPlayer.Trait.*;

/** One deterministic, isolated Market game. Advance on the host's serialized command loop. */
public final class Simulation {
    public static final SpaceId SPACE = new SpaceId("valley");
    public static final ActorId ME = new ActorId("me");
    private static final Instant START = Instant.parse("2026-01-01T08:00:00Z");
    private final MutableClock clock;
    private final SeededRandom random;
    private long sequence;
    private boolean paused;
    private final boolean ambient;
    private final String scene;
    private final PurchaseStore store;
    public final boolean bargaining;
    final boolean lab;
    public final MarketPolicy marketPolicy;
    private final List<ScriptedPlayer> players;
    public final PurchaseEngine engine;
    public final NegotiationEngine negotiations;
    public final Policy policy;
    public final Rules rules;

    /** SplitMix64: unlike java.util.Random the whole state is one capturable long. */
    static final class SeededRandom {
        private long state;

        SeededRandom(long state) {
            this.state = state;
        }

        long nextLong() {
            state += 0x9E3779B97F4A7C15L;
            long z = state;
            z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
            z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
            return z ^ (z >>> 31);
        }

        int index(int bound) {
            return Math.floorMod(nextLong(), bound);
        }

        double probability() {
            return (nextLong() >>> 11) * 0x1.0p-53;
        }

        long state() {
            return state;
        }
    }

    public Simulation(PurchaseStore store, String scene, boolean ambient) {
        this(store, scene, ambient, null, PolicyOverrides.none());
    }

    /** Same game with policy overrides applied on top of the scene defaults. */
    public Simulation(PurchaseStore store, String scene, boolean ambient, PolicyOverrides overrides) {
        this(store, scene, ambient, null, overrides == null ? PolicyOverrides.none() : overrides);
    }

    /** Snapshot of a paused game; restoring it replays the same future from the same store state. */
    record Checkpoint(PurchaseStore.World world, Instant time, long sequence, Rules rules, Policy policy,
                      MarketPolicy marketPolicy, String scene, boolean ambient, long rng) {}

    Checkpoint checkpoint() {
        return new Checkpoint(store.read(SPACE), now(), sequence, rules, policy,
                bargaining ? MarketPolicy.showcase() : MarketPolicy.defaults(),
                scene, ambient, random.state());
    }

    Simulation(PurchaseStore store, Checkpoint checkpoint) {
        this(store, checkpoint.scene(), checkpoint.ambient(), Objects.requireNonNull(checkpoint), PolicyOverrides.none());
    }

    private Simulation(PurchaseStore store, String scene, boolean ambient, Checkpoint checkpoint,
                       PolicyOverrides overrides) {
        this.store = store;
        this.scene = scene;
        bargaining = Set.of("offer", "incoming", "auction", "replay").contains(scene)
                || Boolean.TRUE.equals(overrides.bargaining());
        lab = Set.of("offer", "incoming", "auction").contains(scene);
        this.ambient = ambient && !bargaining;
        random = new SeededRandom(checkpoint != null ? checkpoint.rng() : 808);
        boolean showcase = scene.equals("replay");
        boolean offline = showcase || scene.equals("auction");
        clock = new MutableClock(checkpoint != null ? checkpoint.time() : START.minus(offline ? 15 : 4, ChronoUnit.DAYS));
        rules = checkpoint != null ? checkpoint.rules() : overrides.applyRules(new Rules(showcase ? "showcase-1" : "market-1",
                1, showcase ? 128 : 24, 2, true, true, 120, Optional.of(Region.rectangle(-61, -40, 61, 40)), Region.empty()));
        boolean veto = scene.equals("veto");
        var trait = switch (scene) {
            case "away", "auction", "replay" -> AWAY;
            case "veto" -> FIRM;
            case "east", "normal", "invite", "empty", "offer", "incoming" -> KIND;
            default -> throw new IllegalArgumentException("scene");
        };
        players = List.of(new ScriptedPlayer(new ActorId("Mika"), trait),
                new ScriptedPlayer(new ActorId("Kuro"), FIRM), new ScriptedPlayer(new ActorId("Sora"), AWAY));
        engine = new PurchaseEngine(store, clock, kind -> kind + "-" + ++sequence, rules);
        policy = checkpoint != null ? checkpoint.policy()
                : overrides.applyPolicy(veto ? new Policy("market-veto", true, 5, EarlyMode.EARLY_VETO, 2, 24, true, true, 14)
                : showcase ? new Policy("showcase-1", true, 5, EarlyMode.STRICT, 2, 24, true, true, 14)
                : Policy.defaults());
        marketPolicy = checkpoint != null ? checkpoint.marketPolicy()
                : overrides.applyMarket(bargaining ? MarketPolicy.showcase() : MarketPolicy.defaults());
        if (checkpoint != null) {
            if (!store.read(SPACE).equals(checkpoint.world())) throw new IllegalArgumentException("wrong replay fork");
            sequence = checkpoint.sequence();
            negotiations = engine.negotiations(policy, marketPolicy);
            return;
        }
        negotiations = engine.negotiations(policy, marketPolicy);
        var lands = new ArrayList<Territory>();
        lands.add(plot("Mika", 18, -1, 8, 36));
        lands.add(plot("Kuro", -24, -10, 7, 22));
        lands.add(plot("Sora", -21, 14, 7, 51));
        if (!scene.equals("empty") && !showcase) lands.add(plot(ME.value(), 0, 0, 5, veto ? 1 : 7));
        if (offline) {
            lands.add(plot("Rin", -55, -35, 2, 12));
            lands.add(plot("Yuki", 55, -35, 2, 12));
            lands.add(plot("Nao", 55, 35, 2, 12));
        }
        var balances = new LinkedHashMap<ActorId, Long>();
        balances.put(ME, 5000L);
        lands.forEach(t -> balances.put(t.owner(), 5000L));
        engine.seed(SPACE, 0, balances, lands);
        for (var p : players) if (p.trait() == AWAY) activity(p, Presence.OFFLINE);
        clock.advance(Duration.between(now(), START));
        observeOffline();
        for (var p : players) if (p.trait() != AWAY) activity(p, Presence.ONLINE);
        if (scene.equals("invite")) players.getFirst().propose(this);
        if (lab) MarketReplay.openLab(this, scene);
    }

    private static Territory plot(String owner, long x, long z, long radius, int days) {
        return Territory.full(new TerritoryId("initial-" + owner), new ActorId(owner), x, z, radius,
                START.minus(days, ChronoUnit.DAYS));
    }

    RequestId request() { return new RequestId("script-" + ++sequence); }
    public Instant now() { return clock.instant(); }
    public long hour() { return ChronoUnit.HOURS.between(START, now()); }

    /** Scripted trait of a seeded actor, e.g. KIND; null for anyone else. Presentation only. */
    public String trait(ActorId actor) {
        return players.stream().filter(p -> p.actor().equals(actor))
                .map(p -> p.trait().name()).findFirst().orElse(null);
    }

    /** Trusted scenario action, not a user-selected actor or timestamp. */
    public void ownerReturns() {
        if (!scene.equals("auction") && !scene.equals("replay")) throw new IllegalArgumentException("scenario");
        if (negotiations.activity(SPACE, players.getFirst().actor()).orElseThrow().presence() == Presence.OFFLINE)
            activity(players.getFirst(), Presence.ONLINE);
        negotiations.scheduler().processDue(SPACE);
    }

    private void activity(ScriptedPlayer player, Presence presence) {
        long next = negotiations.activity(SPACE, player.actor()).map(a -> a.sequence() + 1L).orElse(1L);
        negotiations.scheduler().recordActivity(SPACE, player.actor(), request(), next, presence);
    }

    /** This simulation observes its scripted actors continuously, including the seeded prehistory. */
    private void observeOffline() {
        for (var p : players) {
            var a = negotiations.activity(SPACE, p.actor()).orElse(null);
            if (a == null || a.presence() != Presence.OFFLINE || !a.observedThrough().isBefore(now())) continue;
            var result = negotiations.scheduler().observeThrough(SPACE, p.actor(), request(),
                    a.sequence() + 1, a.observedThrough(), now());
            if (result.code() != ResultCode.COMMITTED) throw new IllegalStateException(result.code().name());
        }
    }

    private boolean involved(ScriptedPlayer p) {
        // Avoid incidental growth invalidating a pending case, including a private eligibility wait.
        return negotiations.outbox(SPACE, ME).stream().anyMatch(c -> c.respondent().equals(p.actor()) && !c.state().terminal())
                || negotiations.outbox(SPACE, p.actor()).stream().anyMatch(c -> !c.state().terminal());
    }

    private void tickWithEvidence() {
        clock.advance(Duration.ofHours(1));
        observeOffline();
    }

    /** Stop immediately before the scheduler write so recovery tests can isolate its transaction. */
    void advanceReplayHourBeforeDue() {
        if (!scene.equals("replay")) throw new IllegalStateException("Only deterministic replays");
        tickWithEvidence();
    }

    /** Stop the clock: advanceTo refuses while paused; step() still works for single-stepping. */
    public void pause() {
        paused = true;
    }

    public void resume() {
        paused = false;
    }

    public boolean paused() {
        return paused;
    }

    public void advanceTo(long hour) {
        if (paused) throw new IllegalStateException("paused");
        if (hour < hour() || hour > hour() + 744) throw new IllegalArgumentException("hour");
        while (hour() < hour) tickHour();
    }

    /** Single-step: exactly one virtual hour of due work and scripted actions, allowed while paused. */
    public void step() {
        tickHour();
    }

    private void tickHour() {
        tickWithEvidence();
        if (ambient && hour() % 12 == 0) {
            var p = players.get(random.index(players.size()));
            if (p.trait() != AWAY) {
                var status = negotiations.activity(SPACE, p.actor()).orElseThrow().presence();
                if (status == Presence.OFFLINE) activity(p, Presence.ONLINE);
                else if (!involved(p)) {
                    if (random.probability() < .55) p.grow(this);
                    else activity(p, Presence.OFFLINE);
                }
            }
            var neighbor = players.get(random.index(2));
            if (neighbor.trait() != AWAY && !involved(neighbor) &&
                    negotiations.activity(SPACE, neighbor.actor()).orElseThrow().presence() == Presence.ONLINE)
                neighbor.propose(this);
        }
        if (bargaining && !scene.equals("replay")) MarketReplay.labReply(this);
        if (!bargaining) for (var p : players) {
            if (p.trait() != AWAY && negotiations.activity(SPACE, p.actor()).orElseThrow().presence() == Presence.OFFLINE
                    && !negotiations.inbox(SPACE, p.actor()).isEmpty()) activity(p, Presence.ONLINE);
            p.reply(this);
        }
        negotiations.scheduler().processDue(SPACE);
    }

    private void buy(Intent intent) {
        var q = engine.preview(SPACE, ME, intent).quote();
        var result = engine.confirm(SPACE, ME, request(), intent, q.quoteId(), q.revision());
        if (result.code() != ResultCode.COMMITTED) throw new IllegalStateException(result.code().name());
        for (var conflict : q.conflicts()) {
            negotiations.start(SPACE, ME, request(), result.territory().id(), conflict.targetId());
        }
    }

    public Territory mine() {
        return engine.territories(SPACE).stream().filter(t -> t.owner().equals(ME)).findFirst().orElseThrow();
    }

    private void respond(ScriptedPlayer actor, boolean accept) {
        var c = negotiations.inbox(SPACE, ME).stream().filter(i -> i.applicant().equals(actor.actor()))
                .findFirst().orElseThrow();
        if (accept) negotiations.accept(SPACE, ME, request(), c.id(), c.version());
        else negotiations.reject(SPACE, ME, request(), c.id(), c.version());
    }

    /** The eight classic TV frames; stage zero is the initial selection. */
    public void classic(int stage, int round) {
        switch (stage) {
            case 1 -> { buy(Intent.create(0, 0, 5)); players.getFirst().propose(this); }
            case 2 -> { advanceTo(12); respond(players.getFirst(), round % 2 == 1); }
            case 3 -> { advanceTo(60); players.get(1).propose(this); }
            case 4 -> { advanceTo(72); respond(players.get(1), round % 2 == 0); }
            case 5 -> advanceTo(120);
            case 6 -> buy(Intent.expand(mine().id(), 12));
            case 7 -> advanceTo(174);
            default -> throw new IllegalArgumentException("stage");
        }
    }

    public void demonstrate(int stage, String scene) {
        switch (stage) {
            case 1 -> {
                if (scene.equals("invite")) respond(players.getFirst(), true);
                else buy(scene.equals("empty") ? Intent.create(0, 0, 12) : Intent.expand(mine().id(), 12));
            }
            case 2 -> {
                advanceTo(scene.equals("empty") ? 120 : 48);
                for (var c : negotiations.outbox(SPACE, ME)) {
                    if (c.state() == State.WAITING_ELIGIBILITY)
                        negotiations.confirmEligibility(SPACE, ME, request(), c.id(), c.version());
                }
            }
            case 3 -> advanceTo(switch (scene) { case "away" -> 240; case "empty" -> 174; default -> 54; });
            default -> throw new IllegalArgumentException("stage");
        }
    }
}
