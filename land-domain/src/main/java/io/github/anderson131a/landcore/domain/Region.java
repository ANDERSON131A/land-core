package io.github.anderson131a.landcore.domain;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/** Immutable canonical row runs, vertically coalesced while their x endpoints agree. */
public final class Region implements Iterable<Cell> {
    public static final int MAX_FRAGMENTS = 4096;
    private static final Region EMPTY = new Region(List.of());
    private final List<Rectangle> parts;
    private final long area;
    private final Box bounds;

    public record Rectangle(long minX, long minZ, long maxX, long maxZ) {
        public Rectangle {
            if (minX > maxX || minZ > maxZ) throw new IllegalArgumentException("inverted rectangle");
        }

        public long area() {
            return Math.multiplyExact(Math.incrementExact(Math.subtractExact(maxX, minX)),
                    Math.incrementExact(Math.subtractExact(maxZ, minZ)));
        }

        Box box() { return new Box(minX, minZ, maxX, maxZ); }
    }

    private Region(List<Rectangle> rectangles) {
        parts = List.copyOf(rectangles);
        long total = 0;
        Box envelope = null;
        for (Rectangle r : parts) {
            total = Math.addExact(total, r.area());
            envelope = envelope == null ? r.box() : envelope.enclosing(r.box());
        }
        area = total;
        bounds = envelope;
    }

    public static Region empty() { return EMPTY; }

    public static Region rectangle(long minX, long minZ, long maxX, long maxZ) {
        return new Region(List.of(new Rectangle(minX, minZ, maxX, maxZ)));
    }

    public static Region square(long x, long z, long radius) {
        if (radius < 0) throw new IllegalArgumentException("negative radius");
        return rectangle(Math.subtractExact(x, radius), Math.subtractExact(z, radius),
                Math.addExact(x, radius), Math.addExact(z, radius));
    }

    public List<Rectangle> rectangles() { return parts; }
    public Optional<Box> bounds() { return Optional.ofNullable(bounds); }
    public long area() { return area; }
    public boolean isEmpty() { return parts.isEmpty(); }

    public boolean contains(long x, long z) {
        for (Rectangle r : parts) {
            if (r.minZ > z) break;
            if (z <= r.maxZ && x >= r.minX && x <= r.maxX) return true;
        }
        return false;
    }

    public boolean overlaps(Region other) {
        if (isEmpty() || other.isEmpty() || !bounds.overlaps(other.bounds)) return false;
        for (Rectangle a : parts) {
            for (Rectangle b : other.parts) {
                if (b.minZ > a.maxZ) break;
                if (b.maxZ >= a.minZ && b.minX <= a.maxX && b.maxX >= a.minX) return true;
            }
        }
        return false;
    }

    public Region union(Region other) { return combine(other, mask -> mask != 0); }
    public Region intersect(Region other) { return combine(other, mask -> mask == 3); }
    public Region subtract(Region other) { return combine(other, mask -> mask == 1); }

    /** Half-open z-major rank interval. Work depends on fragmentation, not number of cells. */
    public Region slice(long start, long end) {
        if (start < 0 || start > end || end > area) throw new IllegalArgumentException("invalid slice");
        if (start == end) return EMPTY;
        return prefix(end).subtract(prefix(start));
    }

    private long through(long z) {
        long count = 0;
        for (var r : parts) {
            if (r.minZ > z) break;
            // Each summand is a subset of this checked, disjoint region.
            count += (Math.min(z, r.maxZ) - r.minZ + 1) * (r.maxX - r.minX + 1);
        }
        return count;
    }

    private Region prefix(long count) {
        if (count == 0) return EMPTY;
        if (count == area) return this;
        long low = parts.getFirst().minZ, high = parts.stream().mapToLong(Rectangle::maxZ).max().orElseThrow();
        while (low < high) {
            long mid = (low & high) + ((low ^ high) >> 1);
            if (through(mid) < count) low = mid + 1;
            else high = mid;
        }
        var clipped = new ArrayList<Rectangle>();
        var row = new ArrayList<Rectangle>();
        for (var r : parts) {
            if (r.minZ > low) break;
            if (r.minZ < low) clipped.add(new Rectangle(r.minX, r.minZ, r.maxX, Math.min(low - 1, r.maxZ)));
            if (r.maxZ >= low) row.add(r);
        }
        row.sort(Comparator.comparingLong(Rectangle::minX));
        long remaining = count - (low == Long.MIN_VALUE ? 0 : through(low - 1));
        for (var r : row) {
            long take = Math.min(remaining, r.maxX - r.minX + 1);
            clipped.add(new Rectangle(r.minX, low, r.minX + (take - 1), low));
            remaining -= take;
            if (remaining == 0) break;
        }
        // slice's subtraction canonicalizes this internal disjoint representation.
        return new Region(clipped);
    }

    private record Run(long left, long right) {}
    private record Edge(Run run, int bit) {}

    // Each operand is internally disjoint. Crossing an edge toggles its membership bit.
    // Missing closing edges at Long.MAX_VALUE mean "through the last possible cell".
    private void edges(TreeMap<Long, List<Edge>> events, int bit) {
        for (Rectangle r : parts) {
            Edge edge = new Edge(new Run(r.minX, r.maxX), bit);
            events.computeIfAbsent(r.minZ, k -> new ArrayList<>()).add(edge);
            if (r.maxZ != Long.MAX_VALUE) events.computeIfAbsent(r.maxZ + 1, k -> new ArrayList<>()).add(edge);
        }
    }

    private static void toggle(TreeMap<Long, Integer> changes, long x, int bit) {
        int next = changes.getOrDefault(x, 0) ^ bit;
        if (next == 0) changes.remove(x);
        else changes.put(x, next);
    }

    private Region combine(Region other, java.util.function.IntPredicate selected) {
        var events = new TreeMap<Long, List<Edge>>();
        edges(events, 1);
        other.edges(events, 2);
        var changes = new TreeMap<Long, Integer>();
        var result = new ArrayList<Rectangle>();
        Map<Run, Integer> previous = Map.of();
        for (var row : events.entrySet()) {
            long z = row.getKey();
            Long next = events.higherKey(z);
            long bottom = next == null ? Long.MAX_VALUE : next - 1;
            for (Edge edge : row.getValue()) {
                toggle(changes, edge.run.left, edge.bit);
                if (edge.run.right != Long.MAX_VALUE) toggle(changes, edge.run.right + 1, edge.bit);
            }
            var current = new HashMap<Run, Integer>();
            int mask = 0;
            long start = 0;
            for (var change : changes.entrySet()) {
                boolean before = selected.test(mask);
                mask ^= change.getValue();
                boolean after = selected.test(mask);
                if (!before && after) start = change.getKey();
                if (before && !after) current.put(new Run(start, change.getKey() - 1), 0);
            }
            if (selected.test(mask)) current.put(new Run(start, Long.MAX_VALUE), 0);
            for (var entry : current.entrySet()) {
                Run run = entry.getKey();
                int index = previous.getOrDefault(run, result.size());
                if (index == MAX_FRAGMENTS) throw new IllegalArgumentException("region fragment limit exceeded");
                if (index == result.size()) result.add(new Rectangle(run.left, z, run.right, bottom));
                else result.set(index, new Rectangle(run.left, result.get(index).minZ, run.right, bottom));
                entry.setValue(index);
            }
            previous = current;
        }
        result.sort(Comparator.comparingLong(Rectangle::minZ).thenComparingLong(Rectangle::minX));
        return new Region(result);
    }

    /** SHA-256 over canonical big-endian inclusive coordinate tuples. */
    public String digest() {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            ByteBuffer tuple = ByteBuffer.allocate(4 * Long.BYTES);
            for (Rectangle r : parts) {
                tuple.clear().putLong(r.minX).putLong(r.minZ).putLong(r.maxX).putLong(r.maxZ);
                digest.update(tuple.array());
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override public boolean equals(Object obj) { return obj instanceof Region r && parts.equals(r.parts); }
    @Override public int hashCode() { return parts.hashCode(); }

    /** Lazy global z-major order, including across holes and disconnected pieces. */
    @Override public Iterator<Cell> iterator() {
        record Row(Rectangle part, long z) {}
        var rows = new PriorityQueue<>(Comparator.comparingLong(Row::z).thenComparingLong(r -> r.part.minX));
        for (Rectangle r : parts) rows.add(new Row(r, r.minZ));
        return new Iterator<>() {
            long x = rows.isEmpty() ? 0 : rows.element().part.minX;
            public boolean hasNext() { return !rows.isEmpty(); }
            public Cell next() {
                Row row = rows.element();
                Cell cell = new Cell(x, row.z);
                if (x < row.part.maxX) x++;
                else {
                    rows.remove();
                    if (row.z < row.part.maxZ) rows.add(new Row(row.part, row.z + 1));
                    if (!rows.isEmpty()) x = rows.element().part.minX;
                }
                return cell;
            }
        };
    }
}
