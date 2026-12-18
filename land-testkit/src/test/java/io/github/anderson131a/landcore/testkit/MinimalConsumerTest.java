package io.github.anderson131a.landcore.testkit;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.anderson131a.landcore.api.SpaceId;
import io.github.anderson131a.landcore.api.TerritoryId;
import io.github.anderson131a.landcore.domain.PolicySnapshot;
import io.github.anderson131a.landcore.memory.MemorySequencer;
import io.github.anderson131a.landcore.memory.MutableClock;
import io.github.anderson131a.landcore.memory.SequentialIdSource;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The minimal consumer required by the P0 exit: a blank JVM loads the public
 * libraries, injects the memory adapters and reads domain data — without any
 * game, browser, network or real-time dependency (docs/testing.md I01).
 */
class MinimalConsumerTest {

    @Test
    void wiresMemoryAdaptersWithPublicTypes() {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-08T00:00:00Z"));
        SequentialIdSource ids = new SequentialIdSource();
        MemorySequencer sequences = new MemorySequencer();

        PolicySnapshot policy = PolicySnapshot.of("baseline-1", Map.of("territory.price_per_cell", "2"));
        SpaceId valley = new SpaceId(ids.next("space"));
        TerritoryId first = new TerritoryId(ids.next("territory"));

        assertEquals("baseline-1", policy.version());
        assertEquals("2", policy.value("territory.price_per_cell"));
        assertEquals("space-00000001", valley.value());
        assertEquals("territory-00000001", first.value());
        assertEquals(1, sequences.nextSequence(valley));
        assertEquals(Instant.parse("2026-01-08T00:00:00Z"), clock.instant());
    }
}
