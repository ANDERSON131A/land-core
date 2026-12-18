package io.github.anderson131a.landcore.memory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Test clock: starts at a fixed instant and moves only when a test moves it.
 * Real sleeps are never used to validate day-based rules (AGENTS.md); hosts
 * inject this clock (or their own) instead of reading system time in rules.
 */
public final class MutableClock extends Clock {

    private final AtomicReference<Instant> now;

    /** Creates a clock standing still at {@code start}. */
    public MutableClock(Instant start) {
        this.now = new AtomicReference<>(Objects.requireNonNull(start, "start"));
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    /**
     * UTC is the only zone this clock offers; core rules compare instants and
     * never format local dates.
     */
    @Override
    public Clock withZone(ZoneId zone) {
        Objects.requireNonNull(zone, "zone");
        return this;
    }

    @Override
    public Instant instant() {
        return now.get();
    }

    /**
     * Moves the clock forward.
     *
     * @throws IllegalArgumentException if the step is not strictly positive
     */
    public void advance(Duration step) {
        Objects.requireNonNull(step, "step");
        if (step.isNegative() || step.isZero()) {
            throw new IllegalArgumentException("step must be strictly positive");
        }
        now.updateAndGet(current -> current.plus(step));
    }

    /**
     * Jumps to {@code next}.
     *
     * @throws IllegalArgumentException if {@code next} is before the current instant
     */
    public void setTo(Instant next) {
        Objects.requireNonNull(next, "next");
        now.updateAndGet(current -> {
            if (next.isBefore(current)) {
                throw new IllegalArgumentException("clock must not move backwards: " + next + " < " + current);
            }
            return next;
        });
    }
}
