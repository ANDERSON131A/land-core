package io.github.anderson131a.landcore.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PolicySnapshotTest {

    private PolicySnapshot baseline() {
        return PolicySnapshot.of("baseline-1", Map.of(
                "territory.price_per_cell", "2",
                "negotiation.min_hold_days", "5"));
    }

    @Test
    void digestIsStableUnderInsertionOrder() {
        Map<String, String> forward = new HashMap<>();
        forward.put("a.key", "1");
        forward.put("b.key", "2");
        forward.put("c.key", "3");
        Map<String, String> reversed = new HashMap<>();
        reversed.put("c.key", "3");
        reversed.put("b.key", "2");
        reversed.put("a.key", "1");
        assertEquals(PolicySnapshot.of("v", forward).digest(), PolicySnapshot.of("v", reversed).digest());
        assertEquals(PolicySnapshot.of("v", forward), PolicySnapshot.of("v", reversed));
    }

    @Test
    void digestChangesWithContent() {
        PolicySnapshot snapshot = baseline();
        PolicySnapshot changed = PolicySnapshot.of("baseline-1", Map.of(
                "territory.price_per_cell", "3",
                "negotiation.min_hold_days", "5"));
        assertNotEquals(snapshot.digest(), changed.digest());
        assertNotEquals(snapshot, changed);
    }

    @Test
    void callerMutationsDoNotAffectTheSnapshot() {
        Map<String, String> mutable = new HashMap<>();
        mutable.put("territory.price_per_cell", "2");
        PolicySnapshot snapshot = PolicySnapshot.of("baseline-1", mutable);
        mutable.put("territory.price_per_cell", "999");
        assertEquals("2", snapshot.value("territory.price_per_cell"));
        assertThrows(UnsupportedOperationException.class, () -> snapshot.entries().clear());
        assertNull(snapshot.value("missing.key"));
    }

    @Test
    void rejectsBlankOrControlText() {
        assertThrows(IllegalArgumentException.class, () -> PolicySnapshot.of("", Map.of()));
        assertThrows(NullPointerException.class, () -> PolicySnapshot.of(null, Map.of()));
        assertThrows(IllegalArgumentException.class,
                () -> PolicySnapshot.of("v", Map.of("k\n", "v")));
        Map<String, String> withNullValue = new HashMap<>();
        withNullValue.put("k", null);
        assertThrows(NullPointerException.class, () -> PolicySnapshot.of("v", withNullValue));
        assertThrows(IllegalArgumentException.class,
                () -> PolicySnapshot.of("v".repeat(65), Map.of()));
    }
}
