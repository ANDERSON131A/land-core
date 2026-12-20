package io.github.anderson131a.landcore.api;

import java.util.List;

/** Ordered point decisions from one world snapshot. A stale snapshot never authorizes an action. */
public record PermissionBatch<D>(long revision, boolean stale, List<D> decisions) {
    public record Point(long x, long z) {}

    public PermissionBatch {
        decisions = List.copyOf(decisions);
    }
}
