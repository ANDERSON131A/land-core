package io.github.anderson131a.landcore.memory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.anderson131a.landcore.api.SpaceId;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class MemoryAdaptersTest {

    @Test
    void clockStandsStillUntilMoved() {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-08T00:00:00Z"));
        assertEquals(Instant.parse("2026-01-08T00:00:00Z"), clock.instant());
        clock.advance(Duration.ofDays(5));
        assertEquals(Instant.parse("2026-01-13T00:00:00Z"), clock.instant());
        clock.setTo(Instant.parse("2026-02-01T12:00:00Z"));
        assertEquals(Instant.parse("2026-02-01T12:00:00Z"), clock.instant());
    }

    @Test
    void clockNeverMovesBackwards() {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-08T00:00:00Z"));
        assertThrows(IllegalArgumentException.class,
                () -> clock.advance(Duration.ofDays(-1)));
        assertThrows(IllegalArgumentException.class,
                () -> clock.setTo(Instant.parse("2026-01-07T00:00:00Z")));
        assertEquals(Instant.parse("2026-01-08T00:00:00Z"), clock.instant());
    }

    @Test
    void idsAreDeterministicAndNeverRepeat() {
        SequentialIdSource first = new SequentialIdSource();
        SequentialIdSource second = new SequentialIdSource();
        assertEquals(first.next("territory"), second.next("territory"));
        assertEquals(first.next("territory"), second.next("territory"));
        assertNotEquals(first.next("territory"), first.next("territory"));
        assertEquals("space-00000001", new SequentialIdSource().next("space"));
        assertThrows(NullPointerException.class, () -> first.next(null));
        assertThrows(IllegalArgumentException.class, () -> first.next(""));
    }

    @Test
    void sequencesAreMonotonicAndIsolatedPerSpace() {
        MemorySequencer sequencer = new MemorySequencer();
        SpaceId valley = new SpaceId("valley");
        SpaceId desert = new SpaceId("desert");
        assertEquals(1, sequencer.nextSequence(valley));
        assertEquals(2, sequencer.nextSequence(valley));
        assertEquals(1, sequencer.nextSequence(desert));
        assertEquals(3, sequencer.nextSequence(valley));
        assertThrows(NullPointerException.class, () -> sequencer.nextSequence(null));
    }
}
