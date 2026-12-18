package io.github.anderson131a.landcore.memory;

import io.github.anderson131a.landcore.api.SpaceId;
import io.github.anderson131a.landcore.core.Sequencer;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicLong;

/** In-memory per-space sequence counters, starting at 1. */
public final class MemorySequencer implements Sequencer {

    private final ConcurrentMap<SpaceId, AtomicLong> counters = new ConcurrentHashMap<>();

    @Override
    public long nextSequence(SpaceId spaceId) {
        Objects.requireNonNull(spaceId, "spaceId");
        return counters.computeIfAbsent(spaceId, space -> new AtomicLong()).incrementAndGet();
    }
}
