package io.github.anderson131a.landcore.core;

import io.github.anderson131a.landcore.api.SpaceId;

/**
 * Monotonic per-space event sequence numbers. The authoritative side owns the
 * counters; sequences of different worlds never mix (docs/contracts.md).
 */
public interface Sequencer {

    /**
     * @param spaceId world to count for
     * @return the next sequence number, strictly greater than every previously
     *         returned value for the same space
     */
    long nextSequence(SpaceId spaceId);
}
