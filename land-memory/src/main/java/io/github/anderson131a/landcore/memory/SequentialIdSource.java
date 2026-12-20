package io.github.anderson131a.landcore.memory;

import io.github.anderson131a.landcore.core.IdSource;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Per-kind sequential identifiers, deterministic across identical runs. The
 * format is {@code kind-00000001}; the text stays opaque for the core.
 */
public final class SequentialIdSource implements IdSource {

    private final ConcurrentMap<String, AtomicLong> counters = new ConcurrentHashMap<>();

    /** Copy counters while the simulation is paused, for an isolated replay branch. */
    public SequentialIdSource fork() {
        var result = new SequentialIdSource();
        counters.forEach((kind, value) -> result.counters.put(kind, new AtomicLong(value.get())));
        return result;
    }

    @Override
    public String next(String kind) {
        Objects.requireNonNull(kind, "kind");
        if (kind.isEmpty()) {
            throw new IllegalArgumentException("kind must not be empty");
        }
        long sequence = counters.computeIfAbsent(kind, key -> new AtomicLong()).updateAndGet(Math::incrementExact);
        return kind + "-" + String.format(java.util.Locale.ROOT, "%08d", sequence);
    }
}
