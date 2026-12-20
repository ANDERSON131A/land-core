package io.github.anderson131a.landcore.domain;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static io.github.anderson131a.landcore.domain.Allocation.*;

class AllocationTest {
    @Test void A01TiesAndZeroWinner() {
        var lot = Region.rectangle(10, -9, 12, 7);
        var result = allocate(lot, List.of(new Bid("Yuki", 8, 18, 8), new Bid("Rin", 8, 21, 7),
                new Bid("Nao", 7, 19, 6), new Bid("me", 9, 22, 9)));
        assertEquals(430, result.income());
        assertEquals(List.of(22L, 21L, 8L, 0L), result.rows().stream().map(Row::won).toList());
        assertTrue(result.rows().get(0).scope().contains(10, -2));
        assertTrue(result.rows().get(1).scope().contains(11, -2));
        assertTrue(result.rows().get(2).scope().contains(12, 7));
        assertEquals(133, result.rows().getLast().refund());
        assertEquals(213, result.rows().stream().mapToLong(Row::refund).sum());
    }

    @Test void rowOrderAcrossHolesAndVeryLargeRanges() {
        var lot = Region.square(-2, -3, 4).subtract(Region.square(-2, -3, 2));
        var cells = new ArrayList<Cell>();
        lot.forEach(cells::add);
        for (int start = 0; start <= cells.size(); start++) {
            for (int end = start; end <= cells.size(); end++) {
                var actual = new ArrayList<Cell>();
                lot.slice(start, end).forEach(actual::add);
                assertEquals(cells.subList(start, end), actual);
            }
        }
        var huge = Region.rectangle(0, Long.MIN_VALUE, 0, Long.MIN_VALUE + 4_000_000_000L);
        assertEquals(3_000_000_000L, huge.slice(1, 3_000_000_001L).area());
        assertThrows(ArithmeticException.class, () -> allocate(lot, List.of(new Bid("a", Long.MAX_VALUE, 2, 1))));
        assertEquals("a", allocate(lot, List.of(new Bid("b", 1, 1, 1),
                new Bid("a", 1, 1, 1))).rows().getFirst().bid().id());
    }
}
