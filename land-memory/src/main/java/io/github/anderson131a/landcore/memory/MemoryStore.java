package io.github.anderson131a.landcore.memory;

import io.github.anderson131a.landcore.api.SpaceId;
import io.github.anderson131a.landcore.core.PurchaseStore;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/** Readers take one immutable snapshot; writers serialize per world. */
public final class MemoryStore implements PurchaseStore {
    private static final class Slot {
        volatile World current = World.empty();
    }

    private final ConcurrentHashMap<SpaceId, Slot> spaces = new ConcurrentHashMap<>();

    /** Isolated branch of a single immutable world; replay writes never touch the live slot. */
    public MemoryStore fork(SpaceId space) {
        var result = new MemoryStore();
        var slot = new Slot();
        slot.current = read(space);
        result.spaces.put(space, slot);
        return result;
    }

    @Override
    public World read(SpaceId space) {
        var slot = spaces.get(space);
        return slot == null ? World.empty() : slot.current;
    }

    @Override
    public <T> T transact(SpaceId space, Function<World, Change<T>> operation) {
        var slot = spaces.computeIfAbsent(space, ignored -> new Slot());
        synchronized (slot) {
            var change = operation.apply(slot.current);
            slot.current = Objects.requireNonNull(change.next());
            return change.result();
        }
    }
}
