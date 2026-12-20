package io.github.anderson131a.landcore.domain;

import java.util.*;

/** Mutable, single-writer index of owned regions keyed by territory within each world. */
public final class WorldIndex<K> {
    private static final int SIDE = 64;
    private static final int MAX_BUCKETS = 1024;
    private final Map<String, Space<K>> worlds = new HashMap<>();
    private final boolean bucketed;

    private static final class Space<K> {
        final Map<K, Region> owned = new HashMap<>();
        final Map<Cell, Set<K>> buckets = new HashMap<>();
        final Set<K> large = new HashSet<>();
    }

    public WorldIndex() { this(true); }
    private WorldIndex(boolean bucketed) { this.bucketed = bucketed; }
    public static <K> WorldIndex<K> linear() { return new WorldIndex<>(false); }

    // Empty means scan instead: sparse envelopes can span the entire coordinate range.
    private List<Cell> buckets(Box box) {
        if (!bucketed) return List.of();
        long left = Math.floorDiv(box.minX(), SIDE), right = Math.floorDiv(box.maxX(), SIDE);
        long top = Math.floorDiv(box.minZ(), SIDE), bottom = Math.floorDiv(box.maxZ(), SIDE);
        if (right - left + 1 > MAX_BUCKETS / (bottom - top + 1)) return List.of();
        var cells = new ArrayList<Cell>();
        for (long z = top; z <= bottom; z++) {
            for (long x = left; x <= right; x++) cells.add(new Cell(x, z));
        }
        return cells;
    }

    /** Replaces the entire footprint. Empty ownership removes the entry. */
    public void put(String world, K key, Region region) {
        Objects.requireNonNull(region);
        remove(world, key);
        if (region.isEmpty()) return;
        Space<K> space = worlds.computeIfAbsent(world, w -> new Space<>());
        space.owned.put(key, region);
        var cells = buckets(region.bounds().orElseThrow());
        if (cells.isEmpty()) space.large.add(key);
        for (Cell cell : cells) space.buckets.computeIfAbsent(cell, c -> new HashSet<>()).add(key);
    }

    public void remove(String world, K key) {
        Objects.requireNonNull(key);
        Space<K> space = worlds.get(Objects.requireNonNull(world));
        if (space == null) return;
        Region old = space.owned.remove(key);
        if (old == null) return;
        space.large.remove(key);
        for (Cell cell : buckets(old.bounds().orElseThrow())) {
            Set<K> keys = space.buckets.get(cell);
            keys.remove(key);
            if (keys.isEmpty()) space.buckets.remove(cell);
        }
        if (space.owned.isEmpty()) worlds.remove(world);
    }

    public Set<K> query(String world, long x, long z) {
        return query(world, Region.square(x, z, 0));
    }

    /** Exact hits, with false positives from holes and shared buckets removed. */
    public Set<K> query(String world, Region region) {
        Space<K> space = worlds.get(Objects.requireNonNull(world));
        if (region.isEmpty() || space == null) return Set.of();
        var cells = buckets(region.bounds().orElseThrow());
        var candidates = new HashSet<>(cells.isEmpty() ? space.owned.keySet() : space.large);
        for (Cell cell : cells) candidates.addAll(space.buckets.getOrDefault(cell, Set.of()));
        candidates.removeIf(key -> !space.owned.get(key).overlaps(region));
        return Set.copyOf(candidates);
    }
}
