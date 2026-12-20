package io.github.anderson131a.landcore.domain;

import java.util.*;

/** Pay-as-bid allocation of already eligible, fully secured bids. */
public final class Allocation {
    private Allocation() {}

    public record Bid(String id, long unitPrice, long quantity, long sequence) {
        public Bid {
            if (id == null || id.isBlank() || unitPrice < 1 || quantity < 1 || sequence < 1) {
                throw new IllegalArgumentException("invalid bid");
            }
        }
        public long held() { return Math.multiplyExact(unitPrice, quantity); }
    }
    public record Row(Bid bid, long offset, Region scope, long paid, long refund) {
        public long won() { return scope.area(); }
    }
    public record Result(List<Row> rows, long income, long unallocated) {
        public Result { rows = List.copyOf(rows); }
    }

    public static Result allocate(Region lot, Collection<Bid> bids) {
        var sorted = new ArrayList<>(bids);
        sorted.sort(Comparator.comparingLong(Bid::unitPrice).reversed()
                .thenComparingLong(Bid::sequence).thenComparing(Bid::id));
        var unique = new HashSet<String>();
        var rows = new ArrayList<Row>();
        long offset = 0, income = 0;
        for (var bid : sorted) {
            if (!unique.add(bid.id()) || bid.quantity() > lot.area()) throw new IllegalArgumentException("invalid lot bid");
            long won = Math.min(lot.area() - offset, bid.quantity());
            long paid = Math.multiplyExact(won, bid.unitPrice());
            income = Math.addExact(income, paid);
            rows.add(new Row(bid, offset, lot.slice(offset, offset + won), paid, bid.held() - paid));
            offset += won;
        }
        return new Result(rows, income, lot.area() - offset);
    }
}
