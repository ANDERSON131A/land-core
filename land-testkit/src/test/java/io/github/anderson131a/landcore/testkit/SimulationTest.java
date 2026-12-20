package io.github.anderson131a.landcore.testkit;

import io.github.anderson131a.landcore.memory.MemoryStore;
import org.junit.jupiter.api.Test;
import static io.github.anderson131a.landcore.testkit.Simulation.*;
import static org.junit.jupiter.api.Assertions.*;

class SimulationTest {
    @Test void hourlyAndBatchStepsProduceIdenticalEvents() {
        var batch = new Simulation(new MemoryStore(), "east", true);
        var hourly = new Simulation(new MemoryStore(), "east", true);
        batch.advanceTo(72);
        for (int i = 1; i <= 72; i++) hourly.advanceTo(i);
        assertEquals(batch.engine.events(SPACE), hourly.engine.events(SPACE));
        assertFalse(batch.negotiations.inbox(SPACE, ME).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> batch.advanceTo(71));
    }

    @Test void pauseGatesAdvanceAndStepTicksExactlyOneHour() {
        var game = new Simulation(new MemoryStore(), "east", true);
        game.advanceTo(10);
        game.pause();
        assertTrue(game.paused());
        assertThrows(IllegalStateException.class, () -> game.advanceTo(15));
        game.step();
        assertEquals(11, game.hour());
        game.resume();
        game.advanceTo(15);
        assertEquals(15, game.hour());
        assertFalse(game.paused());
    }

    @Test void checkpointRestoresMidAmbientSceneDeterministically() {
        var reference = new Simulation(new MemoryStore(), "east", true);
        var resumedStore = new MemoryStore();
        var resumed = new Simulation(resumedStore, "east", true);
        reference.advanceTo(50);
        resumed.advanceTo(50);
        var checkpoint = reference.checkpoint();
        assertEquals(checkpoint.world(), resumed.checkpoint().world());
        resumed = new Simulation(resumedStore, checkpoint);
        reference.advanceTo(120);
        resumed.advanceTo(120);
        assertEquals(reference.checkpoint(), resumed.checkpoint());
        assertEquals(reference.engine.events(SPACE), resumed.engine.events(SPACE));
        assertEquals(reference.engine.available(SPACE, ME), resumed.engine.available(SPACE, ME));
    }

    @Test void classicUsesRealPurchasesAndTwoIncomingCases() {
        var game = new Simulation(new MemoryStore(), "empty", false);
        for (int i = 1; i <= 7; i++) game.classic(i, 1);
        var mine = game.engine.territories(SPACE).stream().filter(t -> t.owner().equals(ME)).findFirst().orElseThrow();
        assertEquals(5000, game.engine.available(SPACE, ME) + 2 * mine.owned().area());
        assertEquals(2, game.negotiations.inbox(SPACE, ME).size());
        var outgoing = game.negotiations.outbox(SPACE, ME);
        assertTrue(outgoing.stream().anyMatch(c -> c.respondent().value().equals("Mika") && c.state().name().equals("ACTIVE")));
        assertTrue(outgoing.stream().anyMatch(c -> c.respondent().value().equals("Kuro") && c.state().name().equals("REJECTED")));
        assertEquals("ALLOW", game.engine.can(SPACE, ME, "BUILD", 10, 0).name());
    }
}
