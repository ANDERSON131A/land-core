package io.github.anderson131a.landcore.testkit;

import io.github.anderson131a.landcore.api.*;
import io.github.anderson131a.landcore.core.NegotiationEngine.*;
import io.github.anderson131a.landcore.core.PurchaseEngine.*;
import java.time.temporal.ChronoUnit;
import static io.github.anderson131a.landcore.testkit.Simulation.*;

/** Synthetic actors use exactly the same commands as the interactive client. */
record ScriptedPlayer(ActorId actor, Trait trait) {
    enum Trait { KIND, FIRM, AWAY }

    TerritoryId home() { return new TerritoryId("initial-" + actor.value()); }

    void reply(Simulation sim) {
        if (trait == Trait.AWAY) return;
        var n = sim.negotiations;
        for (var c : n.inbox(SPACE, actor)) {
            if (trait == Trait.FIRM && c.vetoEligible() && c.state() == State.NOTICE) {
                n.veto(SPACE, actor, sim.request(), c.id(), c.version());
            } else if (c.state() == State.AWAITING_REPLY &&
                    !sim.now().isBefore(c.noticeEndsAt().plus(6, ChronoUnit.HOURS))) {
                if (trait == Trait.KIND) n.accept(SPACE, actor, sim.request(), c.id(), c.version());
                else n.reject(SPACE, actor, sim.request(), c.id(), c.version());
            }
        }
    }

    void grow(Simulation sim) {
        var t = sim.engine.territory(SPACE, home()).orElseThrow();
        if (t.radius() >= 13) return;
        var intent = Intent.expand(t.id(), t.radius() + 1);
        var p = sim.engine.preview(SPACE, actor, intent);
        if (p.code() == ResultCode.AVAILABLE) {
            sim.engine.confirm(SPACE, actor, sim.request(), intent, p.quote().quoteId(), p.quote().revision());
        }
    }

    boolean propose(Simulation sim) {
        var source = sim.engine.territory(SPACE, home()).orElseThrow();
        for (var t : sim.engine.territories(SPACE)) {
            if (!t.owner().equals(ME)) continue;
            if (sim.negotiations.outbox(SPACE, actor).stream().anyMatch(c -> c.target().equals(t.id()))) continue;
            // Only a real, paid expansion can create a conflict. Take the first
            // radius at which the engine reports an intersection with this owner.
            for (long radius = source.radius() + 1; radius <= sim.rules.maxRadius(); radius++) {
                var intent = Intent.expand(home(), radius);
                var q = sim.engine.preview(SPACE, actor, intent).quote();
                if (q == null || q.conflicts().stream().noneMatch(c -> c.targetId().equals(t.id()))) continue;
                var receipt = sim.engine.confirm(SPACE, actor, sim.request(), intent, q.quoteId(), q.revision());
                if (receipt.code() != ResultCode.COMMITTED) break;
                return sim.negotiations.start(SPACE, actor, sim.request(), home(), t.id()).code() == ResultCode.COMMITTED;
            }
        }
        return false;
    }
}
