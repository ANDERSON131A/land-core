package io.github.anderson131a.landcore.testkit;

import static org.junit.jupiter.api.Assertions.*;

import io.github.anderson131a.landcore.domain.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class GeometryEngineTest {
    @Test
    void crossingStripesRejectExcessFragmentsWithoutTruncation() {
        Region vertical = Region.empty(), horizontal = Region.empty();
        for (int i = 0; i < 130; i += 2) {
            vertical = vertical.union(Region.rectangle(i, 0, i, 129));
            horizontal = horizontal.union(Region.rectangle(0, i, 129, i));
        }
        Region columns = vertical, rows = horizontal;
        assertThrows(IllegalArgumentException.class, () -> columns.intersect(rows));
        assertEquals(65 * 130, columns.area());
    }

    @Test
    void checkedInCases() {
        var scenario = GeometryScenario.load(Examples.dir().resolve("scenarios/geometry.json"));
        for (var c : scenario.cases()) {
            Region old = c.oldRadius() == null ? Region.empty()
                    : Region.square(c.centerX(), c.centerZ(), c.oldRadius());
            Region added = Region.square(c.centerX(), c.centerZ(), c.radius()).subtract(old);
            var index = new WorldIndex<Region>();
            for (var o : c.obstacles()) {
                Region owned = Region.square(o.centerX(), o.centerZ(), o.radius());
                index.put(o.space(), owned, owned);
            }
            Region conflict = Region.empty();
            for (Region owned : index.query(scenario.space(), added)) {
                conflict = conflict.union(added.intersect(owned));
            }
            long free = added.subtract(conflict).area();
            assertEquals(List.of(c.newCells(), c.conflictCells(), c.freeCells(), c.price()),
                    List.of(added.area(), conflict.area(), free, Math.multiplyExact(free, scenario.unitPrice())), c.id());
        }
    }

    @Test
    void randomOperationsMatchGlobalRowOrderAndMembership() {
        Random random = new Random(131);
        for (int trial = 0; trial < 100; trial++) {
            Region region = Region.empty();
            Set<Cell> cells = new TreeSet<>(Comparator.comparingLong(Cell::z).thenComparingLong(Cell::x));
            for (int step = 0; step < 20; step++) {
                int x = random.nextInt(-8, 9), z = random.nextInt(-8, 9);
                int right = x + random.nextInt(7), bottom = z + random.nextInt(7);
                Region box = Region.rectangle(x, z, right, bottom);
                Set<Cell> points = new HashSet<>();
                for (int i = x; i <= right; i++) {
                    for (int j = z; j <= bottom; j++) points.add(new Cell(i, j));
                }
                String trace = "seed=131 trial=" + trial + " step=" + step + " " + region.rectangles() + box.rectangles();
                assertEquals(region.union(box), box.union(region), trace);
                assertEquals(region.area(), region.subtract(box).area() + region.intersect(box).area(), trace);
                switch (random.nextInt(3)) {
                    case 0 -> { cells.addAll(points); region = region.union(box); }
                    case 1 -> { cells.removeAll(points); region = region.subtract(box); }
                    default -> { cells.retainAll(points); region = region.intersect(box); }
                }
                assertEquals(cells.size(), region.area(), trace);
                assertIterableEquals(cells, region, trace);
                assertEquals(cells.contains(new Cell(x, z)), region.contains(x, z), trace);
            }
        }
    }

    @Test
    void bucketedMatchesLinearAfterReplacementAndRemoval() {
        Random random = new Random(314);
        var index = new WorldIndex<Integer>();
        WorldIndex<Integer> linear = WorldIndex.linear();
        for (int i = 0; i < 1000; i++) {
            String world = "w" + random.nextInt(2);
            int key = random.nextInt(50);
            int x = random.nextInt(-200, 201), z = random.nextInt(-200, 201);
            Region owned = Region.square(x, z, 45).subtract(Region.square(x, z, 12));
            for (var target : List.of(index, linear)) {
                if (i % 5 == 0) target.remove(world, key);
                else target.put(world, key, owned);
            }
            var query = Region.square(x + 32, z - 40, 28);
            assertEquals(linear.query(world, query), index.query(world, query), "seed=314 step=" + i);
            assertEquals(linear.query(world, x, z), index.query(world, x, z));
            assertFalse(index.query(world, x, z).contains(key));
        }
    }

    @Test
    void checkedExtremesAndCanonicalContent() {
        long max = Long.MAX_VALUE;
        Region ends = Region.square(max, max, 0).union(Region.square(Long.MIN_VALUE, Long.MIN_VALUE, 0));
        assertEquals(2, ends.area());
        assertEquals(1, ends.subtract(Region.square(max, max, 0)).area());
        var index = new WorldIndex<Integer>();
        index.put("a", 1, ends);
        assertEquals(Set.of(1), index.query("a", max, max));
        assertTrue(index.query("a", 0, 0).isEmpty());
        assertThrows(ArithmeticException.class, () -> Region.square(max, 0, 1));
        assertThrows(ArithmeticException.class, () -> Region.square(0, 0, 2_000_000_000));
        assertThrows(ArithmeticException.class, () -> Region.rectangle(1, 0, max, 0).union(Region.square(0, 2, 0)));
        assertThrows(IllegalArgumentException.class, () -> Region.square(0, 0, -1));
        Region joined = Region.rectangle(-1, -1, 0, 1).union(Region.rectangle(1, -1, 1, 1));
        assertEquals(Region.square(0, 0, 1).digest(), joined.digest());
    }
}
